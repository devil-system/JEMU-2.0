Turbo Spectrum - JEMU profile

Display name: Turbo Spectrum. Machine key: TURBOSPECTRUM.
Menu brand: Sorin Cismas. Java package: jemu.system.cobra2 (requested path).
The designer's site/PDF also uses "CoBra-2"; the UI uses Turbo Spectrum.

Boot: original 16K EEPROM, with animated logo. Press Enter (or another key
except T/S) to unpack and start Spectrum BASIC. P enters PRINT as a token.
T and S run the original firmware's experimental cassette modes; Space returns.
Media directory: system/cobra2/file. TAP instant loading works in Spectrum mode.
48K .sna/.z80 snapshots select Spectrum mode and use ts_spectrum.bin as BASIC.
No floppy interface, CP/M or invented clock-boost mode is installed.

Implemented from TS specification revision 1.0, 15 October 2022:
- 3.5 MHz Z80, 64K physical DRAM and 16K boot EEPROM.
- EEPROM/64K DRAM/Spectrum memory maps. A15 inverted outside Spectrum mode.
- Even OUT writes the latch; ANY IN clocks EEPROM/SM. Spectrum mode is locked
  until reset. Lower 16K write protection in EEPROM and Spectrum modes.
- Alternate video/CPU DRAM slots: read waits on occupied phase, no write waits.
- 56 x 4 clocks/line, 320 lines/frame: 71680 clocks, 48.828125 Hz.
- Video always reads physical DRAM 4000/5800 regardless of CPU mapping.
- INT pulse V=255, H=16..23 (32 clocks) per Figures20/22. The text says 191,
  inconsistent with the waveforms/gates. Figure22 is used.
- Attribute FLASH uses the /8 frame divider; black remains black in bright mode.
- Keyboard, beeper, border and cassette register; odd input is unconnected FF.

Validation: real boot animation/IM2, byte-exact BASIC unpacking versus supplied
binary, PRINT1 pixels, latch boundaries, RAM mapping/write protection, reset,
71680-clock frames, DRAM WAIT cases, TAP block and snapshot execution.
Shared Spectrum and HC85 smoke tests are also run after changing the factories.

Remaining limits: analog tape input is the inherited simplified Spectrum model,
so original T/S loading is not claimed complete; sub-character video pipeline
and analog RGB delays are not simulated. Extended CoBra sixth keyboard column
is not mapped yet; the Spectrum-compatible keys are available.

Sources (developer documentation, no external emulator code copied):
https://cobrasov.org/Download/TS_Spec.pdf
https://cobrasov.org/download/
Firmware: ts_boot.bin and ts_spectrum.bin from the same download page.
Firmware license notice: roms/LICENSE.txt. Original upstream assembler and PDF
are preserved in references/cobra2/.
