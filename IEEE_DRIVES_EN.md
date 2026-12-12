# Commodore IEEE-488 drives

PET and CBM-II now offer **Settings â†’ IEEE drive emulation**:

- **Low-Level (drive CPU)** runs original drive firmware, a separate 6502 and VIA chips for the 2031. The 8050/8250 run both the DOS 6502 and controller 6504, RIOT/MIOT, VIA, shared RAM and GCR bit stream.
- **Direct IEEE (file service)** uses the previous faster file-level implementation. It does not execute drive firmware.

The selection is saved and shared between PET and CBM-II. Changing it resets the computer. C64/C128/VIC-20 serial IEC drives retain their existing implementation; this menu applies to the parallel IEEE systems.

## Firmware

The drive firmware remains external. Put these files under **system/cbm2/rom/** beside JEMU.jar, or select replacements in the PET/CBM-II **Settings â†’ ROM selector**. PET and CBM-II share this drive firmware directory.

| Image | Selected hardware | Required files |
|---|---|---|
| D64 or a temporary PRG disk | Commodore 2031 | `dos2031-901484-03+05.bin` (16384 bytes) |
| D80 | Commodore 8050 | `dos1001-901887+8-01.bin` (16384), `901869-01.bin` (1024), `901467-01.bin` (2048) |
| D82 | Commodore 8250 | Same DOS, controller and GCR ROMs as above |

The combined DOS file contains the 901887/901888 pair. `901869-01.bin` is the MPI controller version and `901467-01.bin` is the GCR lookup ROM. Direct mode does not need drive firmware. Firmware is not part of JEMU's source license; no redistribution permission is asserted here. Archive: https://www.zimmers.net/anonftp/pub/cbm/firmware/drives/old/

## Use

Insert an image through **File â†’ Disk drives**. The drive is IEEE device **8**. An 8050/8250 has two mechanisms, numbered **0** and **1**, both on device 8; they are not device 8 and 9. Insert the same image format into each mechanism. Each has an Eject action.

```basic
LOAD"$",8
LIST
LOAD"HELLO",8
RUN
SAVE"SAVED",8
```

After changing disks, use `LOAD"0:*",8` to load the first matching file on the new disk, or give its exact name. Bare `LOAD"*",8` can refer to the last loaded file in original Commodore DOS; it is not guaranteed to start a different disk's first program. See https://www.c64-wiki.com/wiki/LOAD .

On an 8050/8250, specify `0:` or `1:` before the filename to select a mechanism, for example `LOAD"1:HELLO",8`. Writes change the mounted image. Use a copy when experimenting. After inserting a D64, allow about two emulated seconds for the media-change sensor sequence before issuing LOAD. Low-level transfers take original drive time.

PET's standalone PRG/BASIC import remains separate from disk drive emulation. If its direct-import option is disabled, import creates a temporary D64 to load with `LOAD"*",8`. CBM-II PRGs are similarly placed on a temporary disk. These temporary disks live in memory.

## Validation and limits

- PET BASIC 2 and 4: directory, LOAD, RUN, SAVE, clearing RAM and loading the saved D64 program again.
- PET BASIC 4 with an 8050: directory, program load and SAVE/reload through original DOS/controller firmware on a D80 copy.
- CBM-II: Tetris on a 2031, and multi-file D80 reads through the 8050.
- 8250 side selection and reading a test file on the second side checked. A full two-sided disk format/BAM and write regression is still outstanding; D82 support is not claimed exhaustively tested.
- VIA input latches and held GCR write output corrected in the shared hardware cores. C64 display/audio regression remains approximately 50 FPS on the development host.

D64/D80/D82 are sector images. They cannot preserve all flux-level protection or weak-bit behavior. Drive RAM upload commands execute on the emulated processors; there is no KERNAL file trap in Low-Level mode.

8050 board/GCR and disk-layout references: MAME `c8050.cpp`, `c8050fdc.cpp`, `d80_dsk.cpp`, by Curt Coder, BSD-3-Clause; see C8050-MAME-BSD.txt. Hardware cross-checks also used VICE's IEEE drive sources.

### Provisional CBM-II 2031 workaround

The normal JAR includes an empirical 64-host-clock NRFD qualification after ATN assertion for the CBM-II Low-Level 2031. It prevents the observed lost-TALK-command race in the tested loaders. It is explicitly marked as temporary in the source and is not a proven circuit delay. Direct IEEE, PET and 8050/8250 do not use this host-read workaround.
