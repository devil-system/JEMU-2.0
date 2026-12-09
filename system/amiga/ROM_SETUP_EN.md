# Commodore Amiga / AROS review (amiga) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Amiga 500 | `system/amiga/rom/` | `kick13.rom` OR official `amiga-os-130.rom` |
| Amiga 600 | `system/amiga/rom/` | `kick205.rom` OR official `amiga-os-205-a600.rom` |
| Amiga 1200, including 68030 / 68040 | `system/amiga/rom/` | `kick30.rom` OR official `amiga-os-300-a1200.rom` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Commodore / Amiga original ROMs and their licensed publishers; AROS Development Team for independent AROS code.

Original Kickstart images remain withheld. Owning an Amiga Forever installation enables licensed personal use under its terms, not inclusion of its ROMs or key in a public GitHub repository. AROS has an independent open-source license, but its additional ROM mapping is not currently supported as a tested fallback.


### Cloanto / Amiga Forever

All active models share system/amiga/rom/. Encoded AMIROMTYPE1 images need your own rom.key beside the chosen ROM. Official amiga-os-130.rom, amiga-os-205-a600.rom and amiga-os-300-a1200.rom filenames work without renaming. Raw kick*.rom names take precedence if both exist. No key is supplied or written into a release.

### AROS free alternative

AROS Development Team, AROS Public License 1.1 (MPL-derived), plus any licenses attached to individual components. Redistribution requires retaining notices and meeting source-availability obligations; open source does not mean public domain.
The classic m68k-amiga target is relevant to A500/A600/A1200, unlike x86/ARM AROS builds. Typical emulator ROM sets contain a main 512K image at F80000 and a separate 512K extension at E00000. JEMU currently uses that E00000 window as a mirror of the main Kickstart and does not load a separate extension. Merely renaming an AROS main ROM to kick13.rom/kick30.rom is therefore not a supported installation method.
AROS is reviewed as license-permitted in principle, but not included as a working automatic fallback. No new compatibility claim is made for games, demos or disk drivers.
License: https://aros.sourceforge.io/license.html
Project/source: https://github.com/aros-development-team/AROS
ROM layout reference: https://dirkwhoffmann.github.io/vAmiga/docs/References/Configuration/Roms.html

## Evidence / further information

- https://www.c64forever.com/kb/13-122
- https://www.amigaforever.com/kb/16-128
- https://aros.sourceforge.io/license.html
- https://github.com/aros-development-team/AROS

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `16V8-25.BIN` | 2398 | Not bundled | Permission not verified; excluded from public release |
| `KS13.rom` | 262144 | Not bundled | Permission not verified; excluded from public release |
| `Kickstart 1.3 (34.5) (A500-A2500-A3000-CDTV) (Commodore-Cloanto) (1987) [h].rom` | 262144 | Not bundled | Permission not verified; excluded from public release |
| `Kickstart 1.3 (34.5) (A500-A2500-A3000-CDTV) (Guardian 1.2) (Commodore-Transactor) (1988) [h].rom` | 262144 | Not bundled | Permission not verified; excluded from public release |
| `Protar500HD_ROM.bin` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `V1_05_01.BIN` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `V1_05_02.BIN` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `kick13.rom` | 262144 | Not bundled | Permission not verified; excluded from public release |
| `kick14.rom` | 262144 | Not bundled | Permission not verified; excluded from public release |
| `kick20.rom` | 524288 | Not bundled | Permission not verified; excluded from public release |
| `kick205.rom` | 524288 | Not bundled | Permission not verified; excluded from public release |
| `kick30.rom` | 524288 | Not bundled | Permission not verified; excluded from public release |
| `kick31-a500.rom` | 524288 | Not bundled | Permission not verified; excluded from public release |
| `kick31.rom` | 524288 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
