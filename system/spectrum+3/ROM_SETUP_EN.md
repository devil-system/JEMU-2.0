# Sinclair / Amstrad ZX Spectrum (spectrum+3) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Sinclair Spectrum +3 | `system/spectrum+3/rom/` | `PLUS3_0.ROM` + `PLUS3_1.ROM` + `PLUS3_2.ROM` + `PLUS3_3.ROM` OR combined `PLUS3.ROM` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Sinclair Research / Amstrad for original 48K/128K/+ system code; separate interface authors.

Original 48K/128K/+ system images are included without charging for the ROMs and with copyright retained. Interface 1/2 is explicitly outside the Amstrad grant; IF1-2.ROM has been withheld. Games and third-party interfaces require separate permission.

## Evidence / further information

- https://raw.githubusercontent.com/maziac/DeZog/main/documentation/amstrad-rom-permissions.txt

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `IF1-2.ROM` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `PLUS3_0.ROM` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `PLUS3_1.ROM` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `PLUS3_2.ROM` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `PLUS3_3.ROM` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
