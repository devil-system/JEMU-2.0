Jupiter Ace for JEMU (jemu.system.ace)
====================================
Select Jupiter Cantab -> Jupiter Ace in the Computer menu.
Original 8K Forth ROM, Z80 at 3.25MHz, 32x24 characters, programmable
128-character font, inverse video, black/white raster display, beeper.
Raster: 208 CPU clocks/line, 312 lines/frame (about 50.08Hz).

Default RAM: 19KB (3KB onboard + 16KB expansion).
Extras -> RAM size: 3, 19, 35 or 51KB. Changing RAM resets the machine.
The three onboard 1KB banks have separate hardware address mirrors;
character RAM is write-only to the CPU, not ordinary Spectrum screen RAM.

The Ace boots to a blank screen with a white cursor. This is normal!
Try: 2 3 + .  [Enter]     Result: 5 OK
Or:  : DOUBLE 2 * ; [Enter]   then 21 DOUBLE . [Enter]
The ROM supplies Forth, not BASIC. Words are case insensitive.

Keyboard: letters/numbers/Enter/Space map to the Ace keys.
Shift = Caps Shift; Ctrl or Alt = Symbol Shift. Right Shift also uses
Caps Shift (use Ctrl for Symbol Shift). Punctuation uses the Ace layout:
Ctrl+K = +, Ctrl+J = -, Ctrl+B = *, Ctrl+V = /,
Ctrl+Z = :, Ctrl+O = ;, Ctrl+L = =, Ctrl+P = double quote.
Period and comma have direct host-key shortcuts.
Backspace = Shift+0; Escape = Shift+Space; cursor keys use Shift+5/8/6/7.
Hold the modifier slightly before the letter, as with the real keyboard.

Cassettes: Load or Extras -> Insert Ace tape / snapshot.
Ace TAP is NOT Spectrum TAP. Inserting a tape leaves playback stopped.
Type LOAD filename (dictionary) or 0 0 BLOAD filename (binary), Enter,
then Extras -> Play cassette. Loading uses genuine cassette pulses and
the original ROM; allow the normal tape loading time. Extras also offers
rewind and eject. Existing checksums are passed to the ROM unchanged.
ACE compressed snapshots restore memory and Z80 register state; they
are checked for truncation and the standard register header.

Tested: native ROM boot, Forth arithmetic and definitions through keyboard,
memory aliases/ROM protection/RAM expansion, raster output, beeper output,
reset, and binary TAP playback through the original ROM BLOAD routine.

Current limits: no tape recording, WAV input, external AY, speech, printer,
disk interface, colour board, or 96K expansion. Video RAM bus contention
is not yet cycle-accurate. Nonstandard ACE snapshot headers are rejected.
Snapshot loading changes the active RAM size without saving that setting.

ROM source and permission statement:
https://www.jupiter-ace.co.uk/roms.html
https://www.jupiter-ace.co.uk/downloads/jupiter_ace_rom.zip
The archive records Boldfield's permission for emulator ROM use (1998).
This is not a claim that the ROM is public domain.
Hardware/ROM reference:
https://www.jupiter-ace.co.uk/prog_memorymap.html
https://www.jupiter-ace.co.uk/romlisting.html
https://www.jupiter-ace.co.uk/faq_ace_tap_format.html
https://www.jupiter-ace.co.uk/doc_AceTapeFormat.html
MAME driver: src/mame/cantab/jupace.cpp (BSD-3-Clause).
Tape pulse timing: src/lib/formats/ace_tap.cpp (see NOTICE.txt).
