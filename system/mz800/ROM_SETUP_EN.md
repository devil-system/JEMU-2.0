# Sharp MZ-800 — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Sharp MZ-800 | `system/mz800/rom/` | `mz800.rom` (16384 bytes); BASIC is loaded from cassette |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Sharp Corporation / original firmware authors.

No redistribution permission verified; original firmware is not bundled.

## Evidence / further information

- https://github.com/mamedev/mame/blob/master/src/mame/sharp/mz700.cpp

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `mz800.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |

SHA-256 reference hashes are in ../../ROM-manifest.json.
