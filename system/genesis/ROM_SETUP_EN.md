# Sega systems (genesis) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Sega Mega Drive / Genesis | `system/genesis/rom/` | `bios_MD.bin` for the current cartridge-loading path |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Sega original system/TMSS firmware.

No firmware redistribution grant was verified for these exact BIOS images. Open-source Sega emulators do not automatically make Sega firmware redistributable.

## Evidence / further information

- https://www.mamedev.org/legal.html
- https://github.com/RetroPie/RetroPie-Docs/blob/master/docs/Mega-Drive-Genesis.md

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `32X_G_BIOS.BIN` | 256 | Not bundled | Permission not verified; excluded from public release |
| `32X_M_BIOS.BIN` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `32X_S_BIOS.BIN` | 1024 | Not bundled | Permission not verified; excluded from public release |
| `Genesis_OS_ROM.bin` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `bios_MD.bin` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `eu_mcd1_9210.bin` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `jp_mcd1_9112.bin` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `us_scd1_9210.bin` | 131072 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
