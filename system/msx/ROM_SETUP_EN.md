# MSX computers (msx) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| MSX | `system/msx/rom/` | `MSX.ROM`; disk interface: `DISK.ROM` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Microsoft, ASCII and individual hardware/firmware publishers.

Original BIOS, BASIC, disk, logo and Kanji images can have different owners. No applicable grant for the exact current binaries was verified. An open BIOS alternative is a separate component and has not been substituted or compatibility-tested here.

## Evidence / further information

- https://www.mamedev.org/legal.html
- https://www.msx.org/wiki/MSX-DOS

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `DISK.ROM` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `MSX.ROM` | 32768 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
