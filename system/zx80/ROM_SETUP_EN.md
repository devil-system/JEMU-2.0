# Sinclair ZX / Open80 / Open81 (zx80) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Sinclair ZX80 | `system/zx80/rom/` | `ZX80.ROM` — included as GPL Open80 |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Nine Tiles Networks Ltd.; Open80 copyright 1979, Open81 copyright 1981.

The provided images exactly match the GPL-2.0-or-later firmware in sz81 2.1.7. Corresponding assembly source, build instructions and GPL text are supplied. This is an independent GPL grant, not the Amstrad Spectrum permission.

Sources: ../../firmware_sources/open80-open81-source/. License: ../../licenses/Open80-Open81-GPL-2.0.txt.
## Evidence / further information

- https://sz81.sourceforge.net/
- https://andrewowen.net/blog/reusing-code-reverse-engineering-and-collaboration/

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `ZX80.ROM` | 4096 | Included | Open80 GPL-2.0-or-later, Nine Tiles Networks; exact sz81 image matched; corresponding source and license supplied |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
