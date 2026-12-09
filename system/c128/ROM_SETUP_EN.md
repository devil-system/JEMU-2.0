# Commodore 8-bit (c128) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Commodore C128D | `system/c128/rom/` | `basiclo.rom` + `basichi.rom` + `kernal.rom` + `chargen.rom` + `basic64.rom` + `kernal64.rom`; drive: `dos1571.rom` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Commodore / Amiga original system, character and drive ROM code; historical BASIC and third-party contributors.

Original CBM firmware remains withheld. The publisher's current policy requires a license for CBM 8-bit ROMs, including C64 and PET. C64 Forever licensing is not a general permission for JEMU to redistribute the files. A separate open replacement would need its own license and compatibility test.

## Evidence / further information

- https://www.c64forever.com/kb/13-122

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `1541.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `1571.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `1571b.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `1571cr-rom.318047-01.bin` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `DD3-1571.ROM` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `ai-image-realistic-1779043764198-0.png` | 787 | Not bundled | Permission not verified; excluded from public release |
| `basic64.rom` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `basichi.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `basiclo.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `chargen.rom` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `dos1571.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `floppy.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `kernal.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `kernal64.rom` | 8192 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
