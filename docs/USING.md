# Using Zedex

Where the buttons are. What each feature *is* lives in the
[README](../README.md); this is the tour of the controls — the bar across the
top of the machine, the ☰ sheet behind it, what the indicators mean, and the
one part of the app that needs setting up before it works.

- [The quick bar](#the-quick-bar)
- [The bar over a game's details](#the-bar-over-a-games-details)
- [The menu sheet](#the-menu-sheet)
- [Settings](#settings)
- [The indicators](#the-indicators)
- [Controller hotkeys](#controller-hotkeys)
- [Setting up the memory card](#setting-up-the-memory-card)

# The quick bar

A strip of icons across the top of the window, either way up. It fades after
three seconds — **tap the picture to bring it back**.

*Settings › Display › Hide controls when idle* does the same for the joystick
and the keyboard button, after 3, 5 or 10 seconds without a touch. The first
tap only brings them back, so it never fires or moves anything by accident.

<a href="screenshots/quick_bar.jpg"><img src="screenshots/quick_bar.jpg" width="400" alt="The quick bar with a group open"></a>

Six of the icons are *groups*: they open a short list of words underneath
rather than doing anything themselves, and tapping the same icon again puts the
list away. The rest act at once.

Rows that would be a lie are not drawn at all rather than greyed. *Stop
recording* is only there while something is recording, *Quick load* only once
there is something to load, the keyboard and indicator rows are gone in
fullscreen because fullscreen puts both away whatever the row promised, and
*Turbo* appears only on the machines that have it.

## <img src="icons/folder.svg" width="20" align="top"> Files…

| | | |
| --- | --- | --- |
| <img src="icons/folder.svg" width="16"> | **Open file…** | the picker, starting in your content folder |
| <img src="icons/file.svg" width="16"> | *the file's name* | the last ten, newest first, under a line |

An entry you opened from inside a zip comes back as the entry, not the archive.
A file whose grant has since gone — moved, deleted, or handed over for one
launch only — drops off the list instead of sitting there failing.

## <img src="icons/bookmark.svg" width="20" align="top"> States…

| | | |
| --- | --- | --- |
| <img src="icons/save.svg" width="16"> | **Save state…** | the grid of cards, each showing the screen it holds |
| <img src="icons/load.svg" width="16"> | **Load state…** | the same grid, to load from |
| <img src="icons/save.svg" width="16"> | **Quick save** | under a line, named after whatever is running, so every game keeps its own |
| <img src="icons/load.svg" width="16"> | **Quick load** | only once that game has a quick save |
| <img src="icons/save.svg" width="16"> | **Save game settings** | under a line, and only for a game the store can name. See [below](#settings-for-one-game) |
| <img src="icons/trash.svg" width="16"> | **Forget game settings** | only when it has some |

### Settings for one game

Set things up the way one game wants them, then *Save game settings*.
They come back whenever it is opened, and your usual ones return when you open
something else.

What is kept is the machine and its speeds, tape loading, the sound — volumes,
stereo, the speech unit and the sound boxes — and the joystick, keys, keyboard
and mouse. The picture is not.

While a game has settings of its own, anything you change goes to that game and
lasts until you leave it; save again to keep it. To change something for every
game, do it with another one loaded.

A game whose machine or add-ons differ opens twice, the second time with them in
place. A snapshot decides for itself whether the speech unit is plugged in.

## <img src="icons/chip.svg" width="20" align="top"> Machine…

| | | |
| --- | --- | --- |
| <img src="icons/pause.svg" width="16"> | **Pause** / **Resume** | says which way round it is |
| <img src="icons/swap.svg" width="16"> | **Change machine now…** | whatever is loaded reopens on the new one |
| <img src="icons/reset.svg" width="16"> | **Reset** | asks first |
| <img src="icons/bolt.svg" width="16"> | **NMI** | the magic button. No confirmation — half of what it is for is pressing it at a particular moment |
| <img src="icons/turbo.svg" width="16"> | **Turbo: on — 7 MHz** | the Pentagons and the Scorpion only. Takes effect between one frame and the next |
| <img src="icons/fast_forward.svg" width="16"> | **Speed: 100%** | under a line. Says the speed now and opens the list — 25 to 500% — and a line to type your own, 10 to 1000, for a recording that plays a little slow. The same setting as *Settings › Machine*, and the controller's speed hotkeys step through it from wherever it is |
| <img src="icons/tape.svg" width="16"> | **Fast loading: Turbo** | off, safe or turbo, for watching one particular loader at its own pace and putting it back afterwards. Takes effect at once |

## <img src="icons/camera.svg" width="20" align="top"> Capture…

| | | |
| --- | --- | --- |
| <img src="icons/camera.svg" width="16"> | **Save screenshot** | a PNG, named after whatever is running |
| <img src="icons/record.svg" width="16"> | **Record a GIF** | |
| <img src="icons/film.svg" width="16"> | **Record an MP4** | |
| <img src="icons/stop.svg" width="16"> | **Stop recording** | in place of the two above, while one is running |
| <img src="icons/folder.svg" width="16"> | **Open captures folder** | under a line. All three go to `Pictures/Zedex`, which is what puts them in your gallery |

## <img src="icons/controls.svg" width="20" align="top"> Controls…

The joystick, the keyboard and the mouse, without leaving the game.

| | | |
| --- | --- | --- |
| <img src="icons/joystick.svg" width="16"> | **Show** / **Hide joystick** | |
| <img src="icons/keyboard.svg" width="16"> | **Show** / **Hide keyboard** | not in fullscreen, which puts it away regardless |
| <img src="icons/joystick.svg" width="16"> | **Joystick: Kempston** | under a line. Which of the Spectrum's interfaces the pad comes out as — or its keys |
| <img src="icons/bookmark.svg" width="16"> | **Keys: QAOPM** | the key profile, when the pad is sending keys |
| <img src="icons/keyboard.svg" width="16"> | **Keyboard: 128K** | which of the five skins is drawn |
| <img src="icons/mouse.svg" width="16"> | **Mouse: on** / **off** | the Kempston mouse |

The last four say what is set now and open the full list; the bar has no room
for eight joystick interfaces. ☰ *Controls…* reaches the same lists, and the
controller hotkeys besides. Two settings that used to be in *Settings › Controls*
alone are there too: *Hide when idle* under *Joystick…* and *Keyboard size*
under *Keyboard…*.

## <img src="icons/display.svg" width="20" align="top"> Display…

| | | |
| --- | --- | --- |
| <img src="icons/scanlines.svg" width="16"> | **Enable** / **Disable scanlines** | |
| <img src="icons/crt.svg" width="16"> | **Enable** / **Disable CRT** | curvature, shadow mask and glow. Independent of scanlines — either, both or neither |
| <img src="icons/signal.svg" width="16"> | **Video: RGB** | steps through RGB, composite and RF |
| <img src="icons/border.svg" width="16"> | **Border: full** | steps through full, slim and cropped |
| <img src="icons/indicators.svg" width="16"> | **Show** / **Hide indicators** | under a line. Not in fullscreen |

Scanlines and CRT are two rows here and one choice of four in *Settings ›
Display*, because turning scanlines off to read something is a decision of the
moment.

## The three that act at once

| | | |
| --- | --- | --- |
| <img src="icons/fast_forward.svg" width="16"> | **Fast forward — hold** | 500% unless you change it (*Settings › Machine*, or the *Fast forward* row under *Machine…*), silent, and only while held |
| <img src="icons/fullscreen.svg" width="16"> | **Fullscreen** | nothing but the picture and your thumbs |
| <img src="icons/info.svg" width="16"> | **Game details** | the game's page. Not shown for a game the store cannot name — a tape from a file manager, or an entry inside a zip |
| <img src="icons/menu.svg" width="16"> | **Menu** | ☰, below |

# The bar over a game's details

The details page borrows the same strip, so the bar wears a second face: over
the machine it is everything above, and over the details it is only what means
something there.

| | | |
| --- | --- | --- |
| <img src="icons/chip.svg" width="16"> | **Machine** | back to the game |
| <img src="icons/manual.svg" width="16"> | **Manual** | only when that game has one — three icons rather than four greyed ones |
| <img src="icons/close.svg" width="16"> | **Library** | closes the game |
| <img src="icons/menu.svg" width="16"> | **Menu** | ☰ |

# The menu sheet

**☰** at the right-hand end of the bar. It is the long form: everything the bar
carries, plus the three pages there was no room for — cheats, music, and the
tape deck with the drives.

Same rule as the bar — a row with nothing behind it is not drawn. *Library* and
*Online browser* need somewhere to go, *Open recent…* needs a recent file, and
*Music…* appears only for a game somebody has ripped the tunes out of.

| | | |
| --- | --- | --- |
| <img src="icons/library.svg" width="16"> | **Library** | your games. It is a separate task from the machine, so this is the only way across — Back here opens ☰ instead |
| <img src="icons/catalogue.svg" width="16"> | **Online browser** | the archives, when one is switched on |
| <img src="icons/folder.svg" width="16"> | **Open file…** | |
| <img src="icons/file.svg" width="16"> | **Open recent…** | the same last ten the bar's Files group has |
| <img src="icons/chip.svg" width="16"> | **Machine…** | the same page the bar's Machine group opens |
| <img src="icons/bookmark.svg" width="16"> | **States…** | the same page the bar's States group opens |
| <img src="icons/poke.svg" width="16"> | **Pokes…** | [below](#pokes) |
| <img src="icons/music.svg" width="16"> | **Music…** | [below](#music) |
| <img src="icons/tape.svg" width="16"> | **Media…** | [below](#media) |
| <img src="icons/camera.svg" width="16"> | **Capture…** | the same page the bar's Capture group opens |
| <img src="icons/controls.svg" width="16"> | **Controls…** | *Joystick…*, *Keyboard…* and *Mouse…* — the full lists behind the bar's own Controls group — plus *[Controller hotkeys…](#controller-hotkeys)* |
| <img src="icons/settings.svg" width="16"> | **Settings…** | |
| <img src="icons/info.svg" width="16"> | **About Zedex** | |
| <img src="icons/quit.svg" width="16"> | **Quit** | warns about unsaved disks first |

**Back** never exits: it leaves fullscreen, or goes up a menu page, or opens ☰.

## Pokes…

Cheats for whatever is loaded, then your own.

| | | |
| --- | --- | --- |
| | ***Cheats for …*** | the built-in database's, matched on the file's own fingerprint. Ones that take a number ask for it |
| | ***Cheats found by scraping*** | in its place, when the database has never heard of the file |
| <img src="icons/poke.svg" width="16"> | **Search the cheat database…** | for a game that loaded under a different name |
| <img src="icons/info.svg" width="16"> | **Look it up at The Tipshop…** | a web search, where the database came from |
| <img src="icons/poke.svg" width="16"> | **Find a cheat…** | for a game nobody has published one for — [below](#find-a-cheat) |
| <img src="icons/poke.svg" width="16"> | **Poke once…** | fire an address and value now, without keeping it |
| <img src="icons/plus.svg" width="16"> | **Add a poke…** | keep one. Decimal, or hex after `0x`, `$` or `#` |
| | ***Stored*** | your own, each with a <img src="icons/trash.svg" width="14"> to forget it |

The database answers first and a scrape only tops it up, because the built-in
match is on the file itself and a scraped one is on whichever entry the scrape
settled on.

### Find a cheat…

Search the machine's memory for the number you want to change:

1. Type how many lives you have, and **Search**.
2. Play on and lose one. Come back and search for the new number.
3. Repeat until ten or fewer places are left, and they are listed.

If a search finds nothing, the game may count from zero or keep the number in
some other form. Start with **I don't know the number** instead, and after each
change say **It went down**, **It went up** or **It hasn't changed**.

Pick a place and give it a value. **Set it once** writes it and lets the game
carry on counting; **Hold it there** puts it back on every frame, so it never
runs out. Either can be saved, and turns up under *Stored*. Whatever is held is
listed at the top of *Pokes…*, where a tap lets it go; so does a reset or
loading a state.

It finds numbers kept in a single byte, up to 255, so not most scores.

## Music…

Only for a game whose AY tunes somebody has ripped out and a scrape has
fetched. One row per tune; **Stop the music** appears while one is playing.

Playing a tune pauses the machine and puts it back exactly where it was
afterwards — mid-level, mid-jump.

## Media…

The tape deck, every drive the machine has, and the memory card slot, in three
sections.

**Tape**

| | | |
| --- | --- | --- |
| <img src="icons/folder.svg" width="16"> | **Load a tape…** | |
| <img src="icons/play.svg" width="16"> | **Play** / **Stop** | stop keeps the position, so playing again carries on |
| <img src="icons/rewind.svg" width="16"> | **Rewind to the start** | the first block; there is no winding |
| <img src="icons/tape.svg" width="16"> | **Blocks…** | what is on the tape, block by block |
| <img src="icons/record.svg" width="16"> | **Record** / **Stop recording** | captures what the machine sends to the tape, for a game that saves through its own routine rather than the ROM's (Level 9's later adventures, such as *The Price of Magik*), so *Save tape…* alone would miss it; stopping adds it to the tape, and *Save tape…* writes it out |
| <img src="icons/save.svg" width="16"> | **Save tape…** | the machine writes to its tape as well as reading from it — a BASIC `SAVE "name"` appends, and this is what puts it on disk; a tape holding a recording, or anything else a `.tap` cannot carry, is always written as a `.tzx` |
| <img src="icons/plus.svg" width="16"> | **New tape** | |

Everything but *Load a tape…*, *Record* and *New tape* needs a tape in
the deck — *Record* works onto an empty one, which is how a recording
usually starts. While a recording runs, *Stop recording* is the only
tape row there is: nothing else may touch the tape it is about to
write to.

To load a recorded save back into a game that is already running, turn
off *Autoload media* (Settings → Tape) first, so opening the `.tzx`
puts it in the deck without resetting the machine, then use the game's
own restore command.

**Drives**

One row per drive the machine actually has — so four on a Beta-equipped
Pentagon, two on a +3, and a *no drives* note on a 48K. Each says what is in it
and opens:

| | | |
| --- | --- | --- |
| <img src="icons/folder.svg" width="16"> | **Load disk…** | |
| <img src="icons/plus.svg" width="16"> | **New disk** | asks first if there is already one in the drive |
| <img src="icons/save.svg" width="16"> | **Save over …** | back over the file it came from, when it came from one |
| <img src="icons/save.svg" width="16"> | **Save as…** | a copy |
| <img src="icons/eject.svg" width="16"> | **Eject** | |

**Memory card**

| | | |
| --- | --- | --- |
| <img src="icons/folder.svg" width="16"> | **Insert card…** / **Change card…** | |
| <img src="icons/save.svg" width="16"> | **Write changes now** | they are written once a second anyway, and whenever the app is paused |
| <img src="icons/eject.svg" width="16"> | **Eject card** | |

The section says so when there is no firmware yet, or when the DivMMC
interface is off — a card can go in before either and will be waiting.
[Setting it up](#setting-up-the-memory-card) is at the foot of this page.

# Settings

Seven tabs — Machine, Tape, Display, Controls, Sound, Library, App. The first
five are the Spectrum; the last two are Zedex: the library and its folder, then
language, folders, formats, updates.

Everything that persists is there, exactly once. ☰ and the bar are shortcuts to
the same settings, never a second copy of them.

# The indicators

Tape, disk, memory card, AY, keyboard, joystick, mouse. Blue reads, amber
writes; the AY is three bars, one per channel. **A lit joystick lamp with a
dead stick means the game wants a different interface.**

Fullscreen gives the picture their strip back and keeps one of them: the disk,
where the strip itself would be — under the picture upright, beside it sideways
— for as long as a drive is turning and not a moment longer. It is the lamp
that answers "is it safe to close this yet". Turning the indicators off in
*Settings › Display* turns that off too.

A +3 disk image can hold a sector that was already unreadable on the real disk,
and some loaders retry one for ever. After twenty failures in a row the app says
which sector it is and offers **Ignore error**, which passes it as good until the
disk is taken out. What loads is whatever the image has, damage included, so the
program may still crash; a better dump is the real cure.

# Controller hotkeys

One button is the hotkey, and every action is that button and another, so
nothing is taken from the game. The hotkey is **Select** by default and can be
any button, or None, in which case bindings fire on their own. Twenty-two
actions to bind; nine out of the box:

| Action | Button |
| --- | --- |
| Pause or resume | Select + B |
| Quit the app | Select + Start |
| Quick save | Select + R1 |
| Quick load | Select + L1 |
| Fast forward | Select + R2, while held |
| Fullscreen | Select + X |
| Show or hide the keyboard | Select + Y |
| Next key profile | Select + R3 |
| Next joystick type | Select + L3 |

Rebind in ☰ *Controls… › Controller hotkeys…*: tap a row, press the button.

In the library a pad drives everything: the stick moves, **A** plays, **B**
goes up, **Y** favourites, **L1/R1** change tab, **L2/R2** page, **X**
searches and **Select** opens View, Sort and Filter.

## Remapping the machine's controls

That same screen has a row above the hotkey list for each of the eight
controls — Left, Right, Up, Down, Fire, and the three key buttons. Tap one
and press a button, or push a stick or hat, and that becomes the binding:
captured rather than chosen, since pads disagree about what their own
buttons are called — and a push binds as readily as a press, which is the
only way in for a pad whose D-pad arrives as a stick or hat axis rather than
four keys.

A capture takes its binding off whatever else held it, in the same redraw:
bind Fire to B and Button 1 — B's old row — goes blank at once, not on the
next visit.

Each controller keeps its own mapping. A second pad gets its own eight rows,
untouched by whatever the first was given; a picker to choose between them
only appears once there is more than one to choose from. *Reset this pad*
drops every capture and returns to the defaults underneath.

# Setting up the memory card

A DivMMC with esxDOS on it. Two things are yours to bring:

1. **Firmware.** `ESXMMC.BIN`, the 8K DivMMC build, from
   [esxdos.org](http://www.esxdos.org/). *Settings › Machine › DivMMC
   firmware*.
2. **A card image.** ☰ *Media… › Insert card…*. An `.hdf`, or a raw image such
   as a MiSTer `.vhd`, which gets an HDF header written for it. It needs
   esxDOS's own `BIN` and `SYS` folders on it.

Switch on *DivMMC interface* in the same place; the machine resets. Then `.ls`
lists the card, `.` commands are esxDOS's, and ☰ *Machine… › NMI* opens its
file browser. Changes are written back once a second and whenever the app is
paused.
