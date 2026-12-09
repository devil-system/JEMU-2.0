# Thomson TO8 (to8) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Thomson TO8 | `system/to8/rom/` | `B512_B0.ROM` + `B512_B1.ROM` + `BASIC1.ROM` + `FICHIER.ROM` + `TO8MON1.ROM` + `TO8MON2.ROM` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Thomson and Microsoft / original firmware authors.

Original monitor, BASIC and disk firmware remain withheld: no applicable publisher grant for these exact images was verified. Freely downloadable emulator source does not establish a license for its ROM package.

## Evidence / further information

- https://teoemulator.sourceforge.net/docs/teo_win_en.htm
- https://www.mamedev.org/legal.html

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `B512_B0.ROM` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `B512_B1.ROM` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `BASIC1.ROM` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `FICHIER.ROM` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `TO8MON1.ROM` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `TO8MON2.ROM` | 8192 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
