# Cartridge consoles without separate boot firmware (atari2600) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

This is a support/legacy folder. Use the actual model and destination listed in ../../ROM_LIST_EN.md; an empty folder is not a request for a BIOS.

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Game authors retain rights to their cartridge images.

No separate original system BIOS is required by these JEMU models. Game/cartridge files are not included; absence of a BIOS requirement does not license games.

## Evidence / further information

- https://www.mamedev.org/legal.html

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| No firmware in preparation inventory | — | — | Check model instructions above |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
