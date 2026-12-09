ICE Felix HC-85 - standard BASIC configuration

Machine key: HC85; menu: ICE Felix / HC-85.
Class: jemu.system.hc85.HC85
Firmware: jemu/system/hc85/roms/HC85.ROM (bundled resource).
Media directory: system/hc85/file/.

Uses the existing 3.5 MHz Spectrum 48K CPU, video memory layout, keyboard,
beeper and TAP/snapshot support. Unassigned odd ports return FF rather than
Spectrum floating-bus video data, matching MAME's spectrum_clone profile.
No Interface 1, disk drive or 128K modification is included.
Keyboard uses Spectrum token entry: P inserts PRINT; Enter runs the command.

Validated with the original ROM: boot banner, PRINT 1 pixels, keyboard matrix,
interrupt/video frames, ROM write protection, upper RAM, TAP block and reset.
The inherited Spectrum video core has no cycle-accurate memory contention;
real-time tape pulse loading is incomplete. This is an initial working profile,
not a claim of full hardware/timing accuracy. TAP instant loading is available.
The ROM tape load routine matches ZX48 at 0556..0605.

Hardware/ROM archive: https://www.z80-romania.ro/HC_85-54
Reference configuration (consulted, no MAME code copied):
https://github.com/mamedev/mame/blob/master/src/mame/sinclair/spectrum.cpp
ROM provenance and hashes: roms/README.txt.
