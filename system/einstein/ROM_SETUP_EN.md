# Tatung Einstein (einstein) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Tatung Einstein | `system/einstein/rom/` | `mos121.i023` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Tatung (UK) original MOS firmware.

The original MOS images are available from the specialist archive, but no explicit general redistribution grant for JEMU was found. Kept private; emulator software licensing is separate.

## Evidence / further information

- https://www.tatungbytes.co.uk/downloads/einstein-system-rom-mame
- https://www.tatungbytes.co.uk/guides/albert-einstein-emulator-windows

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `README.txt` | 319 | Not bundled | Permission not verified; excluded from public release |
| `mos12.i023` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `mos121.i023` | 8192 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
