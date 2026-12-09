# Commodore 8-bit (pet) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Commodore PET, BASIC 1 | `system/pet/rom/` | `901439-09.rom` + `901439-05.rom` + `901439-02.rom` + `901439-06.rom` + `901439-03.rom` + `901439-04.rom` + `901439-07.rom` + `charRom1.rom` |
| Commodore PET, BASIC 2 | `system/pet/rom/` | `901465-01.rom` + `901465-02.rom` + `901447-24.rom` + `901465-03.rom` + `charRom1.rom` + `charRom2.rom` |
| Commodore PET, BASIC 4 | `system/pet/rom/` | `901465-23.rom` + `901465-20.rom` + `901465-21.rom` + `901447-29.rom` + `901465-22.rom` + `charRom.rom` |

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
| `901439-02.rom` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `901439-03.rom` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `901439-04.rom` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `901439-05.rom` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `901439-06.rom` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `901439-07.rom` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `901439-09.rom` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `901447-24.rom` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `901447-29.rom` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `901465-01.rom` | 4096 | Not bundled | Permission not verified; excluded from public release |
| `901465-02.rom` | 4096 | Not bundled | Permission not verified; excluded from public release |
| `901465-03.rom` | 4096 | Not bundled | Permission not verified; excluded from public release |
| `901465-20.rom` | 4096 | Not bundled | Permission not verified; excluded from public release |
| `901465-21.rom` | 4096 | Not bundled | Permission not verified; excluded from public release |
| `901465-22.rom` | 4096 | Not bundled | Permission not verified; excluded from public release |
| `901465-23.rom` | 4096 | Not bundled | Permission not verified; excluded from public release |
| `901474-01.rom` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `901474-02.rom` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `charRom.rom` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `charRom1.rom` | 1024 | Not bundled | Permission not verified; excluded from public release |
| `charRom2.rom` | 1024 | Not bundled | Permission not verified; excluded from public release |
| `charRomAlt1.rom` | 1024 | Not bundled | Permission not verified; excluded from public release |
| `charRomAlt2.rom` | 1024 | Not bundled | Permission not verified; excluded from public release |
| `charRomJa1.rom` | 1024 | Not bundled | Permission not verified; excluded from public release |
| `charRomJa2.rom` | 1024 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
