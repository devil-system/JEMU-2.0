# Commodore 8-bit (plus4) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Commodore C16 | `system/plus4/rom/` | `BASIC.ROM` + `KERNAL.ROM` |
| Commodore Plus/4 | `system/plus4/rom/` | `BASIC.ROM` + `KERNALP4.ROM` + `3PLUS1.ROM` |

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
| `1541.ROM` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `3PLUS1.ROM` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `BASIC.ROM` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `KERNAL.ROM` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `KERNALP4.ROM` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `kernal` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `kernal.005` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `kernal.232` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `kernal.364` | 16384 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
