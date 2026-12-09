Memotech MTX500 / MTX512 for JEMU
================================
Package: jemu.system.mtx
Computer menu: Memotech -> MTX500 (32 KB) or MTX512 (64 KB).
Both profiles share system/mtx/file, but have distinct physical RAM sizes.

Implemented: 4MHz Z80, 8K OS and two paged 8K BASIC/assembler ROMs,
banked RAM, common upper 16K RAM, ROM and CP/M memory map selection,
PAL TMS9929A video with 16K VRAM and sprites, Z80 CTC, SN76489A audio,
8x10 keyboard matrix and MTX cassette playback. No ROM patches or LOAD trap.
VDP interrupt feeds CTC channel 0; channels 1/2 receive CPU/13 pulses;
cassette edges feed channel 3. Z80 acknowledges the CTC vector and RETI
releases its interrupt service state. Audio uses chip clock/16 dividers
and a separate 44.1kHz host sample clock.

ROMs: rom/os.rom, rom/basic.rom, rom/assem.rom (8192 bytes each).
Original, unpatched UK ROM bytes extracted from MEMU's byte listings.
The tape and keyboard patches guarded by ROM_PATCH_* were excluded.
SHA1 hashes agree with MAME's UK OS/BASIC/ASSEM ROM set:
OS    3804503a58f0bcdea96bb6488833782ebd03976d
BASIC c49782a82a7f068c1195cd967882ba9edd546eaf
ASSEM d1882c4ea61a68b1715bd634ded5603e18a99c5f

Loading: choose a .mtx file with Load or Extras -> Insert MTX cassette.
At Ready, type LOAD "" and press Enter. The original ROM controls the
cassette motor automatically. No separate Play switch is needed.
Expect normal tape loading times, often 30-90 seconds. Then the program
may start automatically or require RUN. Extras offers rewind and eject.
Reset before switching programs. Insert/reinsert the tape after reset,
or rewind it, to restore its starting position.

Keyboard uses the MTX physical layout with an English country setting.
Letters/numbers, Shift, Ctrl, Enter, Escape, Backspace and F1-F8 map directly.
UK MTX punctuation: Shift+2 = double quote, Shift+semicolon = plus,
Shift+minus = equals, quote = colon, Shift+quote = asterisk.
Cursor keys map to the MTX cursor keypad switches (also right joystick).
Host NumPad: 5 up, 1 left, 3 right, decimal or 0 down, 2 Home/fire,
7 Page, 8 EOL, 9 Break, 4 Tab, 6 Del, keypad Enter = CLS.
This is the original MTX keypad arrangement, not a PC-style numeric layout.
Centronics output is captured under Extras -> View printer output.

Verified with native ROM execution: both profiles boot to Ready, keyboard
PRINT 2+2 produces 4, RAM banking and ROM protection, CTC timer interrupt/
acknowledge/RETI, keyboard high/low reads, sound latch/strobe and output.
All five supplied MTX files load through the original ROM cassette routine.
Demo 1/2/3 execute and show their Enter prompts. ROM Demo loads to Ready
and starts its graphics demo after RUN.
Toado reaches its title and gameplay on the 32K MTX500.
See system/mtx/file/PROGRAMME-LADEN.txt for individual instructions.

Limits: no SDX/FDX floppy controller, CP/M disks, DART/network, HRX/80-column
display, ROM expansion card or tape recording yet. CP/M RAM mapping is
implemented, but a complete CP/M disk system is not. VDP uses JEMU's shared
TMS9918A renderer; exact VRAM bus-access timing is not modelled.

References:
https://github.com/mamedev/mame/blob/master/src/mame/memotech/mtx.cpp
https://github.com/mamedev/mame/blob/master/src/mame/memotech/mtx_m.cpp
https://github.com/Memotech-Bill/MEMU
https://memotech-bill.github.io/MEMU/
