# ZX Spectrum Next (next) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Spectrum Next | `system/next/rom/` | `enNextZX.rom` + `tbblue_loader.rom` + `enNxtmmc.rom` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Garry Lancaster, Fabio Belavenuto and Victor Trucco for GPL loader code; Sinclair/Amstrad/Sky and other authors for system ROM components.

The loader is GPL-3.0-or-later, distinct from proprietary NextZXOS ROMs. A firmware source tree was found, but a version-matched build/provenance for this exact historical loader binary has not been established; the loader remains withheld pending that match. NextZXOS and Multiface images remain withheld separately.

This is a conditional source-provenance hold, not a claim that GPL firmware cannot be redistributed.
## Evidence / further information

- https://gitlab.com/thesmog358/tbblue/-/tree/master/src/firmware
- https://www.specnext.com/latestdistro/

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `GPL-3.0.txt` | 35852 | Not bundled | Permission not verified; excluded from public release |
| `enNextMf.rom` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `enNextZX.rom` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `enNxtmmc.rom` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `tbblue_loader-NOTICE.md` | 2426 | Not bundled | Permission not verified; excluded from public release |
| `tbblue_loader.rom` | 8192 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
