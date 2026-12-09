Tatung Einstein TC-01 for JEMU

Class/package: jemu.system.einstein.Einstein
Machine key EINSTEIN; menu Tatung / Einstein TC-01.
ROMs: jemu/system/einstein/rom; default MOS1.21 (8K, mirrored within16K).
64K RAM, ROM read overlay over0000..7FFF, writes underneath, read/write port24
switches overlay. Optional8K/16K ROM socket4000..7FFF accepts .rom/.bin files.

Hardware: Z80 4MHz; PAL TMS9129 using shared TMS9918A renderer,16K VRAM;
AY-3-8910 2MHz; WD1770; Z80CTC and PIO; ADC0844 joystick conversion; 8251.
IRQ priority keyboard / CTC / ADC / PIO / fire, with mask, IM2 and RETI handling.
TC01 VDP interrupt is not connected to the CPU. CTC0..2 external2MHz input,
CTC2 output clocks CTC3. Video uses10.738635MHz/2 pipeline clock.
Keyboard uses real8x8 matrix plus GRAPH/CTRL/SHIFT lines. Pause or Alt is BREAK,
F1..F8 are F0..F7, F9 GRAPH. Numpad8/2/4/6 = analogue joystick1,0/5/dot fire.

Disk support: four drives (0/1 single-sided3 inch,2/3 double-sided external),
standard/extended DSK plus200K raw TC01 sector images, drive/side selection,
seek/restore/index pulses, sector read/write incl512-byte transfers, read address
with CRC, read track, write-track format, DRQ pacing/timeouts, force interrupt
and write protection. Guest changes persist to the mounted file as extended DSK.
Use Extras to insert/eject/protect any drive. Boot0 schedules actual Ctrl-Break
keys on CPU time, without bypassing the MOS or directly loading disk contents.

Boot the system master using Extras / Boot drive0; DOS commands BBCBASIC and
XBAS run the supplied languages. DIR waits for a key at the end on this disk.
Files and source links are in system/einstein/file/README.txt.

PIO Centronics output is captured and can be viewed through Extras. 8251 has a
register-level disconnected RS232 endpoint with byte input/output APIs; physical
serial cable/host routing and bit-level synchronous serial timing are not added.
ADC channels emulate digital joystick positions, not a physical analogue device.
No80-column board, Einstein256/V9938, Speculator or additional PIPE cards yet.
Sector-image track reconstruction does not reproduce flux/protection anomalies;
CRC-error/deleted-data metadata from unusual protected DSKs is not fully modelled.

Tests: actual MOS boot and Ctrl-Break FDC boot to XtalDOS1.31, DIR, BBCBASIC2.31,
PRINT2+2=4, Xtal BASIC4.2, Chuckie Egg title; AY PCM variation; ROM/RAM/socket;
keyboard and CTC IM2/RETI plus IRQ masking; PIO printer, UART data/status, ADC;
WD1770 full sector/ID/track reads, persistence, protect, lost DRQ, force interrupt,
format and drive/side selection. Test artifacts: build/einstein/.

References consulted (new machine/glue implementation, not a MAME code port):
Tatung TC01 Hardware Manual, TatungBytes MOS documentation and original ROMs.
https://www.tatungbytes.co.uk/books-and-manuals
https://www.tatungbytes.co.uk/modules/mos-s09-the-monitor
https://github.com/mamedev/mame/blob/master/src/mame/tatung/einstein.cpp
MAME was used to cross-check register/keyboard/IRQ wiring and firmware hashes.
Shared CTC/PIO are the existing JKCEMU-derived JEMU a5105 components; their
copyright/license notice remains in jemu/system/a5105/JKCEMU-LICENSE.txt.
