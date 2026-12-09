# Romanian HC-85 (hc85) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Romanian HC-85 | `system/hc85/rom/` | `HC85.ROM` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** ICE Felix / original modifications and Sinclair-derived firmware.

The Amstrad permission for the original ZX48 image is not assumed to license every independently modified clone ROM. No separate grant for the exact HC85.ROM was verified.

## Evidence / further information

- https://raw.githubusercontent.com/maziac/DeZog/main/documentation/amstrad-rom-permissions.txt
- https://www.mamedev.org/legal.html

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `HC85.ROM` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `README.txt` | 302 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
