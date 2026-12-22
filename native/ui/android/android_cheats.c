/* android_cheats.c: finding a cheat, and holding one

   Two things the poke command cannot do. A search needs a copy of the whole
   of RAM, every bank and not just the ones paged in; and what it finds has to
   be written back to the bank it was found in, once or on every frame.

   Fuse has a poke finder of its own and it is not used. It looks at RAM pages
   0 to ram.valid_pages - 1, and a 48K machine has three of them that are
   numbered 5, 2 and 0 - so everything from 16384 to 32767, where a good many
   games keep their variables, is never searched. It also has no "has not
   changed", which is the question that thins a list out fastest.

   Reading and writing both happen on the emulation thread, between frames. */

#include "config.h"

#include <jni.h>
#include <pthread.h>
#include <string.h>
#include <time.h>

#include "libspectrum.h"

#include "android_internals.h"

#include "machine.h"
#include "memory_pages.h"
#include "module.h"
#include "spectrum.h"

#define BANK_SIZE 0x4000

/* How long the caller waits for a copy. The emulation thread comes round every
   frame, or every quarter of a second when paused with nothing to draw into. */
#define COPY_TIMEOUT_SECONDS 2

/* Far more than anybody holds at once; past it the oldest gives way. */
#define MAX_HELD 64

typedef struct held_byte {
  int where;			/* bank * BANK_SIZE + offset */
  libspectrum_byte value;
} held_byte;

/* Guards the holds: written here, read by the UI thread for the menu. */
static pthread_mutex_t held_mutex = PTHREAD_MUTEX_INITIALIZER;
static held_byte held[ MAX_HELD ];
static int held_count;

/* The copy. One caller at a time; `copy_wanted' is the request and is cleared
   by the emulation thread once the buffer is filled. */
static pthread_mutex_t caller_mutex = PTHREAD_MUTEX_INITIALIZER;
static pthread_mutex_t copy_mutex = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t copy_done = PTHREAD_COND_INITIALIZER;
static int copy_wanted;
static int copy_banks;
static jbyte copy[ SPECTRUM_RAM_PAGES * ( BANK_SIZE + 1 ) ];

/* --- which banks the machine has --------------------------------------- */

/* Machines with paging number theirs from nought. The rest have what is in
   the address space, whatever it is numbered. */
static int
bank_in_use( int bank )
{
  int i;

  if( machine_current->ram.valid_pages >= 8 )
    return bank < machine_current->ram.valid_pages;

  for( i = 0; i < MEMORY_PAGES_IN_64K; i++ )
    if( memory_map_read[ i ].page ==
        memory_map_ram[ bank * MEMORY_PAGES_IN_16K +
                        i % MEMORY_PAGES_IN_16K ].page )
      return 1;

  return 0;
}

/* --- writing ----------------------------------------------------------- */

static void
write_byte( int where, libspectrum_byte value )
{
  int bank = where / BANK_SIZE, offset = where % BANK_SIZE;
  int page = offset >> MEMORY_PAGE_SIZE_LOGARITHM;
  int slot;

  if( bank < 0 || bank >= SPECTRUM_RAM_PAGES ) return;
  if( RAM[ bank ][ offset ] == value ) return;

  /* Through the address space where it is there, so that a byte of the screen
     is redrawn. */
  for( slot = 0; slot < 4; slot++ ) {
    memory_page *mapping =
      &memory_map_write[ slot * MEMORY_PAGES_IN_16K + page ];

    if( mapping->writable &&
        mapping->page ==
          memory_map_ram[ bank * MEMORY_PAGES_IN_16K + page ].page ) {
      writebyte_internal( slot * BANK_SIZE + offset, value );
      return;
    }
  }

  RAM[ bank ][ offset ] = value;
}

void
androidcheats_poke( int where, int value )
{
  if( value >= 0 && value <= 0xff ) write_byte( where, value );
}

/* --- holding ----------------------------------------------------------- */

void
androidcheats_hold( int where, int value )
{
  int i;

  if( where < 0 || where >= SPECTRUM_RAM_PAGES * BANK_SIZE ) return;

  pthread_mutex_lock( &held_mutex );

  for( i = 0; i < held_count && held[ i ].where != where; i++ );

  /* Out first, whether it is being let go or changed. */
  if( i < held_count ) {
    held_count--;
    memmove( &held[ i ], &held[ i + 1 ],
             ( held_count - i ) * sizeof( held[ 0 ] ) );
  }

  if( value >= 0 && value <= 0xff ) {
    if( held_count == MAX_HELD ) {
      held_count--;
      memmove( &held[ 0 ], &held[ 1 ], held_count * sizeof( held[ 0 ] ) );
    }
    held[ held_count ].where = where;
    held[ held_count ].value = value;
    held_count++;
  }

  pthread_mutex_unlock( &held_mutex );

  /* Now, and not at the next frame: a paused machine does not have one. */
  androidcheats_poke( where, value );
}

static void
let_go_of_everything( void )
{
  pthread_mutex_lock( &held_mutex );
  held_count = 0;
  pthread_mutex_unlock( &held_mutex );
}

/* What was held belongs to the program that was in memory. After a reset or a
   snapshot there is another one there, and the same address is some other
   byte of it. */
static void
cheats_reset( int hard_reset )
{
  let_go_of_everything();
}

static void
cheats_from_snapshot( libspectrum_snap *snap )
{
  let_go_of_everything();
}

static module_info_t cheats_module_info = {

  /* .reset = */ cheats_reset,
  /* .romcs = */ NULL,
  /* .snapshot_enabled = */ NULL,
  /* .snapshot_from = */ cheats_from_snapshot,
  /* .snapshot_to = */ NULL,

};

/* --- once a frame ------------------------------------------------------ */

void
androidcheats_frame( void )
{
  static int registered;
  int i;

  if( !registered ) {
    module_register( &cheats_module_info );
    registered = 1;
  }

  if( !machine_current ) return;

  /* Only this thread writes the list, so it can read it without the lock. */
  for( i = 0; i < held_count; i++ )
    write_byte( held[ i ].where, held[ i ].value );
}

void
androidcheats_serve_copy( void )
{
  int bank;

  pthread_mutex_lock( &copy_mutex );

  if( copy_wanted && machine_current ) {
    copy_banks = 0;

    for( bank = 0; bank < SPECTRUM_RAM_PAGES; bank++ ) {
      jbyte *to = &copy[ copy_banks * ( BANK_SIZE + 1 ) ];

      if( !bank_in_use( bank ) ) continue;

      to[ 0 ] = bank;
      memcpy( to + 1, RAM[ bank ], BANK_SIZE );
      copy_banks++;
    }

    copy_wanted = 0;
    pthread_cond_signal( &copy_done );
  }

  pthread_mutex_unlock( &copy_mutex );
}

/* --- what Java asks for ------------------------------------------------ */

JNIEXPORT jbyteArray JNICALL
Java_dev_ldlab_zedex_FuseNative_copyRam( JNIEnv *env, jclass class )
{
  jbyteArray answer = NULL;
  struct timespec until;
  int error = 0;

  clock_gettime( CLOCK_REALTIME, &until );
  until.tv_sec += COPY_TIMEOUT_SECONDS;

  pthread_mutex_lock( &caller_mutex );
  pthread_mutex_lock( &copy_mutex );

  copy_wanted = 1;
  while( copy_wanted && !error )
    error = pthread_cond_timedwait( &copy_done, &copy_mutex, &until );

  if( !copy_wanted ) {
    jsize length = copy_banks * ( BANK_SIZE + 1 );

    answer = (*env)->NewByteArray( env, length );
    if( answer )
      (*env)->SetByteArrayRegion( env, answer, 0, length, copy );
  }
  copy_wanted = 0;

  pthread_mutex_unlock( &copy_mutex );
  pthread_mutex_unlock( &caller_mutex );

  return answer;
}

/* Every hold as a pair: where, then what. */
JNIEXPORT jintArray JNICALL
Java_dev_ldlab_zedex_FuseNative_heldBytes( JNIEnv *env, jclass class )
{
  jint pairs[ MAX_HELD * 2 ];
  jintArray answer;
  int i, count;

  pthread_mutex_lock( &held_mutex );
  count = held_count;
  for( i = 0; i < count; i++ ) {
    pairs[ i * 2 ] = held[ i ].where;
    pairs[ i * 2 + 1 ] = held[ i ].value;
  }
  pthread_mutex_unlock( &held_mutex );

  answer = (*env)->NewIntArray( env, count * 2 );
  if( answer ) (*env)->SetIntArrayRegion( env, answer, 0, count * 2, pairs );

  return answer;
}
