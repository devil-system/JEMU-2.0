# Osborne 1 — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Osborne 1 | `system/osborne/rom/` | `OCC1_v144.BIN` (4096 bytes) + `OCC1_char.BIN` (2048 bytes); CP/M loads from disk. See [guide](../../OSBORNE_EN.md). |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Osborne Computer Corporation monitor/character firmware and separately licensed disk software authors.

Firmware and historical application disks are not bundled because no applicable redistribution permission was verified for the complete sets. CP/M redistribution terms do not cover the Osborne BIOS/help/utilities, Microsoft BASIC, WordStar or SuperCalc.

## Evidence / further information


## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `README.txt` | 89 | Not bundled | Permission not verified; excluded from public release |

SHA-256 reference hashes are in ../../ROM-manifest.json.
