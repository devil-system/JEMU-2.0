# NDR-Klein-Computer (Z80 / GDP64K) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| NDR-Klein-Computer Z80 | `system/nkc/rom/` | Included: `gp20.rom` + `gosi11.rom` + `basic13.rom` + `ezass20.rom` (8192 bytes each) |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Original NKC firmware: Rolf-Dieter Klein and other original authors.

Redistribution with JEMU has been confirmed by the maintainer. These four original NKC firmware images are bundled externally; they retain their original copyright and are separate from the JEMU source-code license.

## Evidence / further information

- https://github.com/Nightwulf/NKCEmu
- https://www.ndr-nkc.de/compo/z80/roms.htm

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `basic13.rom` | 8192 | Included | NKC firmware; redistribution with JEMU confirmed by the maintainer; original copyright retained |
| `ezass20.rom` | 8192 | Included | NKC firmware; redistribution with JEMU confirmed by the maintainer; original copyright retained |
| `gosi11.rom` | 8192 | Included | NKC firmware; redistribution with JEMU confirmed by the maintainer; original copyright retained |
| `gp20.rom` | 8192 | Included | NKC firmware; redistribution with JEMU confirmed by the maintainer; original copyright retained |

SHA-256 reference hashes are in ../../ROM-manifest.json.
