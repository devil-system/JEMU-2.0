# Aleste 520EX (a520ex) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Aleste 520EX | `system/a520ex/rom/` | `cpc6128.rom` + `cpc6128u.rom` + `bdos.rom` + `AMSDOS.ROM` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Original CPC firmware authors and Aleste / third-party extension authors.

Any byte-identical permitted Amstrad firmware is already included by its approved hash. No independent blanket permission for BDOS, SYM-ROMs or other Aleste modifications was verified.

## Evidence / further information

- https://raw.githubusercontent.com/maziac/DeZog/main/documentation/amstrad-rom-permissions.txt
- https://www.mamedev.org/legal.html

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `#readme.txt` | 1573 | Not bundled | Permission not verified; excluded from public release |
| `AMSDOS.ROM` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `bdos.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `cpc6128.rom` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `cpc6128u.rom` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `sym-romA.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `sym-romB.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `sym-romC.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `sym-romD.rom` | 10496 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
