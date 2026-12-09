# Neo Geo Pocket / Color (ngp) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Neo Geo Pocket / Color | `system/ngp/rom/` | `bios_hle.bin` — included replacement; optional original `ngp_bios.bin` / `ngpc_bios.bin` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** tixul (2026) for the MIT HLE replacement; SNK for original BIOS images.

The bundled bios_hle.bin is replacement code under MIT, with the full notice preserved. This does not grant redistribution rights for original SNK ngp_bios.bin/ngpc_bios.bin dumps.

License: ../../licenses/NGP-HLE-MIT.txt. The HLE replacement is used if no original BIOS is installed.
## Evidence / further information

- https://github.com/Tixul/Ngpcraft_emulator

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `bios_hle.bin` | 65536 | Included | Replacement HLE BIOS, tixul MIT; see licenses/NGP-HLE-MIT.txt |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
