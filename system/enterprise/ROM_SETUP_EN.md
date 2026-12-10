# Enterprise computers (enterprise) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Enterprise 64 / 128 | `system/enterprise/rom/` | `exos24uk.rom` + `basic21.rom`; disk interface: `exdos14isdos10uk.rom` (default choices) |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Intelligent Software / Enterprise and independent extension-ROM authors.

The inventory mixes original EXOS/BASIC, community updates and third-party applications. No per-image grant was verified for the exact files. Public availability of the emulator ROM pack is not treated as a blanket license for all 68 resources.

## Evidence / further information

- https://www.mamedev.org/legal.html
- https://github.com/istvan-v/ep128emu

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `cpc_amsdos.rom` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `zx48.rom` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |

SHA-256 reference hashes are in ../../ROM-manifest.json.
