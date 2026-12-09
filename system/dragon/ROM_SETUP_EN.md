# Tandy / Dragon / VTech systems (dragon) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Dragon 32 | `system/dragon/rom/` | `DRAGON32.ROM` |
| Dragon 64 | `system/dragon/rom/` | `DRAGON64_1.ROM` + `DRAGON64_2.ROM` OR combined 32 KiB `DRAGON64.ROM` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Tandy / Radio Shack, Microsoft, Dragon Data / Eurohard, VTech / Dick Smith and component authors as applicable.

No general redistribution grant was verified for these original BASIC, system, disk and font images. Emulator licenses and disassemblies are not treated as grants from the original firmware authors.

## Evidence / further information

- https://www.mamedev.org/legal.html
- https://github.com/6809/dragonlib
- https://www.vz200.org/

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `8000.BIN` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `C000.BIN` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `DRAGON32.ROM` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `DRAGON64.ROM` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `DRAGON641.ROM` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `DRAGON64_1.ROM` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `DRAGON64_2.ROM` | 16384 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
