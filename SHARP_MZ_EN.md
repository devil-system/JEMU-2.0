# Sharp MZ-700 and MZ-800 (local development build)

Select **Sharp > MZ-700** or **Sharp > MZ-800** in the Computer menu.
Startup follows the original monitor ROM. BASIC is not built into ROM and is
not loaded automatically.

## Firmware

Paths are relative to JEMU.jar:

| Model | Folder | Required files |
|---|---|---|
| MZ-700 | system/mz700/rom/ | 1z-013a.rom (4096 bytes), mz700fon.int (4096 bytes) |
| MZ-800 | system/mz800/rom/ | mz800.rom (16384 bytes) |

Matching external ROMs can also be selected through the ROM selector.
Original Sharp firmware is not included in the public ROM set or inside JEMU.jar.

## Cassette loading

Place programs in system/mz700/file/ or system/mz800/file/.
Open File > Cassette controls... and choose Insert... to select an MZF/MZT
or PCM WAV file. MZF data is converted into
cassette pulses which the original ROM reads, including headers and checksums.
Insertion arms virtual PLAY with the motor initially stopped. On the MZ-700,
enter L and press Return. On the MZ-800, press C at the startup selection.
The original ROM starts and stops the motor automatically through the 8255: a
rising PC3 edge toggles the motor flip-flop and PC4 reports whether it is running.
A constant PC3 level is not a continuous motor-enable signal.
Manual Pause disengages PLAY and inhibits automatic motor pulses until Play is
selected again. Reset stops the motor; inserting another tape starts at position
zero, ready for the next software load request.
Press M there to enter the monitor instead.
Pause, rewind and eject are available in the common cassette window. Quick load is an optional
machine-code shortcut; it does not replace the original cassette path.

The local test installation contains MZ-700 S-BASIC 1Z-013B and MZ-800
BASIC 1Z-016A as separate cassette files. The MZ-800 file is
`system/mz800/file/1Z-016A.mzf`; only six trailing CP/M EOF padding bytes
were removed from the archived MZF (the header and program are unchanged). It remains separate from the emulator and its ROM.

## Implemented and validation scope

Shared Z80 execution, banked RAM/ROM, keyboard matrix, legacy character video,
8253 timers and beeper, cassette input, and MZ-800 GDG graphics registers,
SN76489 audio, printer PIO and RAM disk ports are present. Extras exposes
16/32 KB video RAM, printer output, warp and an optional floppy interface.

Validated: both original monitors boot; MZ-800 keyboard selection enters its
monitor; MZ-700 S-BASIC reaches Ready and executes a typed PRINT command;
ROM/RAM overlay and basic GDG read/write/XOR checks pass; the original MZ-700
ROM loads and executes a generated machine-code cassette through normal pulses.

This is an initial implementation, not a claim of full software compatibility.
MZ-800 native BASIC/graphics software, advanced GDG scrolling and the floppy
interface still need broader real-software tests. The floppy adapter currently
accepts raw sector images with supported geometries, not arbitrary disk-image
containers. Quick Disk, tape recording and model-specific savestates are not
implemented.

## References

- https://github.com/mamedev/mame/blob/master/src/mame/sharp/mz700.cpp
- https://github.com/mkoeppe/mz800em
- https://www.8bity.cz/files/Sharp/Sharp_MZ-700_Owners_Manual_First_Edition_OCR.pdf
- https://www.8bity.cz/files/Sharp/Sharp_MZ-800_Owners_Manual_OCR.pdf

Motor control reference: https://www.idealine.info/sharpmz/mz-800/download/sysprog800.pdf
