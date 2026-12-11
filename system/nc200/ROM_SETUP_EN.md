# Amstrad NC200 — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Amstrad NC200 | `system/nc200/rom/` | Included: `nc200.rom` (524288 bytes); built-in BBC BASIC |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Amstrad plc / original firmware authors, including BBC BASIC by R. T. Russell.

Original Amstrad firmware included externally under the redistribution permission confirmed by the maintainer. Original copyright is retained; firmware is separate from the JEMU source license.

## Evidence / further information

- https://oldwiki.cpcwiki.eu/index.php/NC_Series

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `nc200.rom` | 524288 | Included | Original Amstrad NC firmware; redistribution permission confirmed by the maintainer, copyright retained |

SHA-256 reference hashes are in ../../ROM-manifest.json.
