/* android_state.c: what the UI thread is allowed to read

   Fuse's core is single threaded and none of it may be touched from the UI
   thread - but the menus have to show which machine is running and what is in
   which drive. So the emulation thread copies what the UI needs into plain
   arrays once a frame, behind a mutex, and the UI thread reads those.

   Its own file because it is a different job from the queue that
   android_bridge.c is named for: that one carries intentions in, this one
   carries facts out. Everything here either fills the snapshot or reads it;
   anything that asks Fuse to *do* something stays with the queue.

   The machine table is built during Fuse's initialisation and never changes
   afterwards, so it is copied once. The current machine and the drives are
   refreshed every frame, because Fuse can change them without being asked -
   falling back to 48K when a machine's ROMs are missing, for instance.
*/

#include "config.h"

#include <jni.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "android_internals.h"

#include "machine.h"
#include "rzx.h"
#include "settings.h"
#include "tape.h"
#include "ui/uimedia.h"
#include "peripherals/disk/disk.h"
#include "peripherals/disk/fdd.h"

#define MAX_MACHINES 32

typedef struct machine_entry {
  char id[ 32 ];			/* Fuse's command line id, e.g. "128" */
  char name[ 64 ];			/* human readable */
} machine_entry;

static pthread_mutex_t machine_mutex = PTHREAD_MUTEX_INITIALIZER;
static machine_entry machine_list[ MAX_MACHINES ];
static int machine_list_count;
static int machine_list_current = -1;
static int machine_turbo_capable;
static int tape_on_machine;
static int tape_running;
static int tape_record_on;		/* Fuse's tape_recording, for the menu */
static int tape_needs_tzx;		/* a .tap write would drop blocks */

/* How far through an RZX playback the machine is, in frames.
 *
 * Fuse keeps no count of its own - libspectrum knows where it is, behind an
 * opaque struct - but publishing runs from ui_event(), which Fuse calls once
 * per emulated frame and straight after rzx_frame() has consumed that frame's
 * input. So counting calls while rzx_playback is set counts frames played, at
 * any emulation speed. The total is every input block's frame count added up
 * once, when playback starts. A file that skips frames on its own (Fuse's SPIN
 * compatibility) makes this approximate, which a bar can afford.
 *
 * A playback starting is told apart by the file changing under it, or by the
 * bridge saying it opened something: Fuse can start a second recording without
 * the flag ever going down between them, and the new one may be allocated
 * where the old one was freed. */
static libspectrum_rzx *rzx_counted;
static long rzx_frames_played;
static long rzx_frames_total;
static int rzx_playing;			/* 0: nothing playing */
static long rzx_frame_rate_milli;	/* frames a second, times 1000 */

/* Set by the bridge when it opens a file, which may be a new recording. */
int androidstate_rzx_changed;

/* The tape's blocks, for the browser.
 *
 * Rebuilt only when something about them changes - the count, or which one is
 * current, or a command that touches the tape has run - because formatting a
 * long tape's descriptions is not work to do fifty times a second for a dialog
 * nobody has opened. Capped: a TZX can carry thousands of pulse blocks, and a
 * list nobody can scroll is no more use than a shorter one.
 */
#define MAX_TAPE_BLOCKS 128

static char tape_blocks[ MAX_TAPE_BLOCKS ][ 128 ];
static int tape_block_count;
static int tape_block_current = -1;

/* Set by the bridge when it runs anything that can change the tape, since two
   different tapes can have the same number of blocks and both be at the start. */
int androidstate_tape_changed;

/* Counting and formatting both walk the same list; which one this is doing
   depends on whether there is room left to write into. */
typedef struct block_walk {
  int count;
  int format;
} block_walk;

static void
count_block( libspectrum_tape_block *block, void *user_data )
{
  block_walk *walk = user_data;

  if( walk->format && walk->count < MAX_TAPE_BLOCKS ) {
    char type[ 64 ], details[ 96 ];
    char *found = NULL;

    type[0] = details[0] = '\0';
    libspectrum_tape_block_description( type, sizeof( type ), block );

    /* 1.10 allocates the text instead of filling our buffer, and does not
       bound it; take what fits and give the rest back. */
    if( !tape_block_details( &found, block ) && found ) {
      snprintf( details, sizeof( details ), "%s", found );
      libspectrum_free( found );
    }

    if( details[0] ) {
      snprintf( tape_blocks[ walk->count ], sizeof( tape_blocks[0] ),
                "%d. %s: %s", walk->count + 1, type, details );
    } else {
      snprintf( tape_blocks[ walk->count ], sizeof( tape_blocks[0] ),
                "%d. %s", walk->count + 1, type );
    }
  }

  walk->count++;
}

/* Whether saving the tape as a .tap would lose anything.
 *
 * libspectrum's .tap writer writes ROM, TURBO and PURE_DATA blocks, steps
 * over the metadata ones without a word, and skips every other block type
 * with a message (tap.c:149-199). What it skips includes RLE_PULSE - which
 * is what Fuse's recorder produces (tape_record_stop() in tape.c), so a
 * recorded tape looks perfectly ordinary in the browser and the *Save
 * tape…* page, and writing it out as a .tap answered with a 0-byte file:
 * measured. The page can only warn by asking first, and asking means
 * walking everything the tape holds. Deliberately not capped like the
 * browser's list below: what fits in MAX_TAPE_BLOCKS says nothing about a
 * block at position two hundred.
 */
typedef struct {
  int needs_tzx;
} tzx_walk;

static void
check_block( libspectrum_tape_block *block, void *user_data )
{
  tzx_walk *walk = user_data;

  switch( libspectrum_tape_block_type( block ) ) {

  case LIBSPECTRUM_TAPE_BLOCK_ROM:
  case LIBSPECTRUM_TAPE_BLOCK_TURBO:
  case LIBSPECTRUM_TAPE_BLOCK_PURE_DATA:
    /* What a .tap carries. */
    return;

  case LIBSPECTRUM_TAPE_BLOCK_GROUP_START:
  case LIBSPECTRUM_TAPE_BLOCK_GROUP_END:
  case LIBSPECTRUM_TAPE_BLOCK_STOP48:
  case LIBSPECTRUM_TAPE_BLOCK_COMMENT:
  case LIBSPECTRUM_TAPE_BLOCK_MESSAGE:
  case LIBSPECTRUM_TAPE_BLOCK_ARCHIVE_INFO:
  case LIBSPECTRUM_TAPE_BLOCK_HARDWARE:
  case LIBSPECTRUM_TAPE_BLOCK_CUSTOM:
  case LIBSPECTRUM_TAPE_BLOCK_CONCAT:
    /* Skipped, but silently: nothing they hold survives either way, and
       nothing the tape needs to do depends on them. */
    return;

  default:
    walk->needs_tzx = 1;
  }
}

static void
publish_tape_needs_tzx( void )
{
  tzx_walk walk = { 0 };

  tape_needs_tzx = 0;
  if( tape_on_machine ) {
    tape_foreach( check_block, &walk );
    tape_needs_tzx = walk.needs_tzx;
  }
}

static void
publish_tape_blocks( void )
{
  block_walk walk = { 0, 0 };
  int current = tape_get_current_block();

  if( !tape_on_machine ) {
    tape_block_count = 0;
    tape_block_current = -1;
    androidstate_tape_changed = 0;
    return;
  }

  tape_foreach( count_block, &walk );

  if( walk.count != tape_block_count || current != tape_block_current
      || androidstate_tape_changed ) {
    walk.count = 0;
    walk.format = 1;
    tape_foreach( count_block, &walk );

    tape_block_count = walk.count;
    tape_block_current = current;
    androidstate_tape_changed = 0;
  }
}

/* Drives with a disk in them, refreshed every pump for the UI thread.
   MAX_CONTROLLERS and MAX_DRIVES_PER_CONTROLLER are in android_internals.h,
   since the disk lamp walks the same controllers. */
#define MAX_DRIVES 16

typedef struct drive_entry {
  int controller;
  int drive;
  int loaded;
  int dirty;
  char name[ 48 ];
  char disk[ 96 ];			/* what is in it, if anything */
} drive_entry;

static drive_entry drive_list[ MAX_DRIVES ];
static int drive_list_count;

/* The DivMMC: whether Fuse has the interface, and the card in it. One name
   rather than a list because Fuse's own divmmc.c emulates one slot - "for now,
   we emulate only one card", as it says. */
static int card_interface;
static char card_file[ 96 ];

static void
publish_rzx_progress( void )
{
  if( !rzx_playback || !rzx ) {
    androidstate_rzx_changed = 0;
    rzx_counted = NULL;
    rzx_playing = 0;
    return;
  }

  rzx_playing = 1;

  /* An RZX frame is one interrupt, so its length is the machine's: 50.08 a
     second on a 48K, a little different on the others. Asked every frame
     because it is a divide and a machine change can alter it. */
  if( machine_current && machine_current->timings.tstates_per_frame ) {
    rzx_frame_rate_milli =
      (long)( machine_current->timings.processor_speed * 1000UL /
              machine_current->timings.tstates_per_frame );
  }

  if( rzx != rzx_counted || androidstate_rzx_changed ) {
    libspectrum_rzx_iterator it;

    androidstate_rzx_changed = 0;
    rzx_counted = rzx;
    rzx_frames_played = 0;
    rzx_frames_total = 0;

    for( it = libspectrum_rzx_iterator_begin( rzx ); it;
         it = libspectrum_rzx_iterator_next( it ) ) {
      if( libspectrum_rzx_iterator_get_type( it ) ==
          LIBSPECTRUM_RZX_INPUT_BLOCK )
        rzx_frames_total += libspectrum_rzx_iterator_get_frames( it );
    }
  } else {
    rzx_frames_played++;
  }

  if( rzx_frames_played > rzx_frames_total ) rzx_frames_played = rzx_frames_total;
}

/* For the bridge, on the emulation thread, which is where both are written. */
int
androidstate_rzx_playing( void )
{
  return rzx_playing;
}

long
androidstate_rzx_played( void )
{
  return rzx_frames_played;
}

/* Copies everything the UI thread may read. Called once a frame from the
   pump, on the emulation thread. */
void
androidstate_publish( void )
{
  int i;

  pthread_mutex_lock( &machine_mutex );

  if( !machine_list_count && machine_count ) {
    machine_list_count = machine_count < MAX_MACHINES ? machine_count
                                                      : MAX_MACHINES;
    for( i = 0; i < machine_list_count; i++ ) {
      const char *id = machine_types[i]->id;
      const char *name = libspectrum_machine_name( machine_types[i]->machine );

      snprintf( machine_list[i].id, sizeof( machine_list[i].id ), "%s",
                id ? id : "" );
      snprintf( machine_list[i].name, sizeof( machine_list[i].name ), "%s",
                name ? name : "?" );
    }
  }

  tape_on_machine = tape_present();
  tape_running = tape_is_playing();
  tape_record_on = tape_recording;
  publish_rzx_progress();
  publish_tape_needs_tzx();
  publish_tape_blocks();

  drive_list_count = 0;
  for( i = 0; i < MAX_CONTROLLERS && drive_list_count < MAX_DRIVES; i++ ) {
    int which;

    for( which = 0; which < MAX_DRIVES_PER_CONTROLLER &&
                    drive_list_count < MAX_DRIVES; which++ ) {
      ui_media_drive_info_t *found = ui_media_drive_find( i, which );
      drive_entry *entry = &drive_list[ drive_list_count ];
      const char *file;

      /* Every drive the running machine actually has, empty or not. Fuse
         knows which interfaces are present - a +3 has no Beta drives, a
         Pentagon no +3 ones - so ask rather than listing them all. */
      if( !found || !found->fdd ) continue;
      if( found->is_available && !found->is_available() ) continue;

      entry->controller = i;
      entry->drive = which;
      entry->loaded = found->fdd->loaded;
      entry->dirty = found->fdd->disk.dirty;

      snprintf( entry->name, sizeof( entry->name ), "%s",
                found->name ? found->name : "Disk" );

      file = found->fdd->loaded ? found->fdd->disk.filename : NULL;
      if( file ) {
        const char *base = strrchr( file, '/' );
        snprintf( entry->disk, sizeof( entry->disk ), "%s",
                  base ? base + 1 : file );
      } else if( found->fdd->loaded ) {
        /* A disk made here has no file behind it yet, but it is still in
           the drive and still worth saving. */
        snprintf( entry->disk, sizeof( entry->disk ), "%s", "Blank disk" );
      } else {
        entry->disk[0] = '\0';
      }

      drive_list_count++;
    }
  }

  card_interface = settings_current.divmmc_enabled;
  if( settings_current.divmmc_file ) {
    const char *base = strrchr( settings_current.divmmc_file, '/' );
    snprintf( card_file, sizeof( card_file ), "%s",
              base ? base + 1 : settings_current.divmmc_file );
  } else {
    card_file[0] = '\0';
  }

  /* Whether this machine could have a 7MHz turbo, which is not whether one is
     switched on: the quick bar offers the row only where there is something to
     offer, and the answer belongs to Fuse rather than to a list of machine
     names kept on the Java side that could drift from it. */
  machine_turbo_capable = machine_can_turbo();

  machine_list_current = -1;
  if( machine_current ) {
    for( i = 0; i < machine_list_count; i++ ) {
      if( machine_types[i]->machine == machine_current->machine ) {
        machine_list_current = i;
        break;
      }
    }
  }

  pthread_mutex_unlock( &machine_mutex );
}


static void
free_strings( char **values, int count )
{
  int i;

  if( !values ) return;
  for( i = 0; i < count; i++ ) free( values[i] );
  free( values );
}

/* Builds a String[] out of copies this file made under the lock.
 *
 * Called with machine_mutex *not* held, on purpose. Every accessor below used
 * to allocate its Java objects inside the lock, which meant a GC triggered by
 * a NewStringUTF on the UI thread stalled the emulation thread on the same
 * mutex - and the emulation thread is the one that has to hand a frame to the
 * sound card on time. Not a deadlock, just the kind of pause that is heard
 * rather than seen. The snapshot under the lock is a few pointer copies; the
 * allocation happens after it.
 *
 * A null element is left null rather than abandoning the array: the caller
 * gets a String[] with a hole in it, which Java can see and reason about,
 * where a null array says only that something went wrong.
 */
static jobjectArray
strings_from( JNIEnv *env, char **values, int count )
{
  jclass string_class = (*env)->FindClass( env, "java/lang/String" );
  jobjectArray result;
  int i;

  if( !string_class ) return NULL;

  result = (*env)->NewObjectArray( env, count, string_class, NULL );
  (*env)->DeleteLocalRef( env, string_class );

  if( !result ) return NULL;

  for( i = 0; i < count; i++ ) {
    jstring value;

    if( !values[i] ) continue;

    value = androidtext_to_java( env, values[i] );
    if( !value ) continue;          /* out of memory: leave the hole */

    (*env)->SetObjectArrayElement( env, result, i, value );
    (*env)->DeleteLocalRef( env, value );
  }

  return result;
}

/* Builds a String[] from the machine snapshot; `names' picks which column. */
static jobjectArray
machine_strings( JNIEnv *env, int names )
{
  jobjectArray result;
  char **values;
  int i, count;

  pthread_mutex_lock( &machine_mutex );

  count = machine_list_count;
  values = count ? calloc( count, sizeof( char* ) ) : NULL;

  /* strdup and not the pointer: machine_list's buffers are static, so they
     cannot dangle, but they are rewritten in place when the list is rebuilt -
     and reading one while that happens gives half of each name. A copy is the
     only way the lock actually covers what it is being held for. */
  for( i = 0; values && i < count; i++ )
    values[i] = strdup( names ? machine_list[i].name : machine_list[i].id );

  pthread_mutex_unlock( &machine_mutex );

  if( count && !values ) return NULL;

  result = strings_from( env, values, count );
  free_strings( values, count );

  return result;
}

JNIEXPORT jobjectArray JNICALL
Java_dev_ldlab_zedex_FuseNative_machineNames( JNIEnv *env, jclass class )
{
  return machine_strings( env, 1 );
}

JNIEXPORT jobjectArray JNICALL
Java_dev_ldlab_zedex_FuseNative_machineIds( JNIEnv *env, jclass class )
{
  return machine_strings( env, 0 );
}

JNIEXPORT jboolean JNICALL
Java_dev_ldlab_zedex_FuseNative_hasTape( JNIEnv *env, jclass class )
{
  jboolean present;

  pthread_mutex_lock( &machine_mutex );
  present = tape_on_machine ? JNI_TRUE : JNI_FALSE;
  pthread_mutex_unlock( &machine_mutex );

  return present;
}

/* The tape's blocks as the browser lists them, and which one is current. */
JNIEXPORT jobjectArray JNICALL
Java_dev_ldlab_zedex_FuseNative_tapeBlocks( JNIEnv *env, jclass class )
{
  jobjectArray result;
  char **values;
  int i, count;

  pthread_mutex_lock( &machine_mutex );

  count = tape_block_count;
  values = count ? calloc( count, sizeof( char* ) ) : NULL;

  for( i = 0; values && i < count; i++ )
    values[i] = tape_blocks[i] ? strdup( tape_blocks[i] ) : NULL;

  pthread_mutex_unlock( &machine_mutex );

  if( count && !values ) return NULL;

  result = strings_from( env, values, count );
  free_strings( values, count );

  return result;
}

JNIEXPORT jint JNICALL
Java_dev_ldlab_zedex_FuseNative_tapeBlock( JNIEnv *env, jclass class )
{
  jint current;

  pthread_mutex_lock( &machine_mutex );
  current = tape_block_current;
  pthread_mutex_unlock( &machine_mutex );

  return current;
}

/* Whether the deck is running, for a menu that has to say Play or Stop. */
JNIEXPORT jboolean JNICALL
Java_dev_ldlab_zedex_FuseNative_tapePlaying( JNIEnv *env, jclass class )
{
  jboolean playing;

  pthread_mutex_lock( &machine_mutex );
  playing = tape_running ? JNI_TRUE : JNI_FALSE;
  pthread_mutex_unlock( &machine_mutex );

  return playing;
}

/* Whether a recording is in progress, for a menu that has to say Record or
   Stop. Fuse's own flag, copied once a frame like everything else the UI
   thread reads, so it lags a start or a stop by up to a frame. */
JNIEXPORT jboolean JNICALL
Java_dev_ldlab_zedex_FuseNative_tapeRecording( JNIEnv *env, jclass class )
{
  jboolean recording;

  pthread_mutex_lock( &machine_mutex );
  recording = tape_record_on ? JNI_TRUE : JNI_FALSE;
  pthread_mutex_unlock( &machine_mutex );

  return recording;
}

/* Whether writing the tape out as a .tap would drop blocks - see
   tape_needs_tzx. The *Save tape…* page forces the name to .tzx when this
   says yes, because the alternative is a file with pieces of the tape
   missing, or an empty one. */
JNIEXPORT jboolean JNICALL
Java_dev_ldlab_zedex_FuseNative_tapeNeedsTzx( JNIEnv *env, jclass class )
{
  jboolean needs;

  pthread_mutex_lock( &machine_mutex );
  needs = tape_needs_tzx ? JNI_TRUE : JNI_FALSE;
  pthread_mutex_unlock( &machine_mutex );

  return needs;
}

/* Controller in the high byte, drive in the low one. */
JNIEXPORT jintArray JNICALL
Java_dev_ldlab_zedex_FuseNative_driveIds( JNIEnv *env, jclass class )
{
  jintArray result;
  jint ids[ MAX_DRIVES ];
  int i;

  pthread_mutex_lock( &machine_mutex );

  for( i = 0; i < drive_list_count; i++ )
    ids[i] = ( drive_list[i].controller << 8 ) | drive_list[i].drive;

  result = (*env)->NewIntArray( env, drive_list_count );
  if( result )
    (*env)->SetIntArrayRegion( env, result, 0, drive_list_count, ids );

  pthread_mutex_unlock( &machine_mutex );

  return result;
}

/* "name", then the disk in it or "" if empty, then "1" or "0" for modified,
   three entries per drive. One call rather than three keeps the list
   consistent. */
JNIEXPORT jobjectArray JNICALL
Java_dev_ldlab_zedex_FuseNative_driveDetails( JNIEnv *env, jclass class )
{
  jobjectArray result;
  char **values;
  int i, count;

  pthread_mutex_lock( &machine_mutex );

  /* Three per drive: name, what is in it, and whether that has been written
     to. Flat rather than nested because a String[] needs no class lookup per
     row, and Java pulls them apart three at a time. */
  count = drive_list_count * 3;
  values = count ? calloc( count, sizeof( char* ) ) : NULL;

  for( i = 0; values && i < drive_list_count; i++ ) {
    values[i * 3]     = strdup( drive_list[i].name );
    values[i * 3 + 1] = strdup( drive_list[i].disk );
    values[i * 3 + 2] = strdup( drive_list[i].dirty ? "1" : "0" );
  }

  pthread_mutex_unlock( &machine_mutex );

  if( count && !values ) return NULL;

  result = strings_from( env, values, count );
  free_strings( values, count );

  return result;
}

/* The card in the DivMMC, or "" for an empty slot. The interface being out
   is a third state, and the menu wants to tell them apart: a card with no
   interface to read it is worth saying something about. */
JNIEXPORT jstring JNICALL
Java_dev_ldlab_zedex_FuseNative_cardName( JNIEnv *env, jclass class )
{
  jstring name;

  pthread_mutex_lock( &machine_mutex );
  name = androidtext_to_java( env, card_file );
  pthread_mutex_unlock( &machine_mutex );

  return name;
}

JNIEXPORT jboolean JNICALL
Java_dev_ldlab_zedex_FuseNative_hasDivmmc( JNIEnv *env, jclass class )
{
  jboolean present;

  pthread_mutex_lock( &machine_mutex );
  present = card_interface ? JNI_TRUE : JNI_FALSE;
  pthread_mutex_unlock( &machine_mutex );

  return present;
}

JNIEXPORT jboolean JNICALL
Java_dev_ldlab_zedex_FuseNative_canTurbo( JNIEnv *env, jclass class )
{
  jboolean can;

  pthread_mutex_lock( &machine_mutex );
  can = machine_turbo_capable ? JNI_TRUE : JNI_FALSE;
  pthread_mutex_unlock( &machine_mutex );

  return can;
}

/* Where an RZX playback has got: { frames played, frames in all, frames a
   second times 1000 }, or null when none is playing. From the once-a-frame
   snapshot; see rzx_frames_played. */
JNIEXPORT jintArray JNICALL
Java_dev_ldlab_zedex_FuseNative_rzxFrames( JNIEnv *env, jclass class )
{
  jint values[ 3 ];
  int playing;
  jintArray array;

  pthread_mutex_lock( &machine_mutex );
  playing = rzx_playing;
  values[ 0 ] = (jint)rzx_frames_played;
  values[ 1 ] = (jint)rzx_frames_total;
  values[ 2 ] = (jint)rzx_frame_rate_milli;
  pthread_mutex_unlock( &machine_mutex );

  if( !playing ) return NULL;

  array = (*env)->NewIntArray( env, 3 );
  if( array ) (*env)->SetIntArrayRegion( env, array, 0, 3, values );
  return array;
}

JNIEXPORT jint JNICALL
Java_dev_ldlab_zedex_FuseNative_currentMachine( JNIEnv *env, jclass class )
{
  jint current;

  pthread_mutex_lock( &machine_mutex );
  current = machine_list_current;
  pthread_mutex_unlock( &machine_mutex );

  return current;
}
