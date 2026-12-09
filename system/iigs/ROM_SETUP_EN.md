# IIGS — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Apple IIgs | `system/iigs/rom/` | `Rom03gd` OR `APPLE2GS.ROM2` OR `xgs.rom` OR `APPLE2GS.ROM`; disk controller: `DISK2.ROM` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Original manufacturers and component authors; present-day ownership not established by this review.

No file-specific redistribution permission was verified for the proprietary images in this folder. They remain withheld; an emulator/source-code license does not license separate ROM dumps.

## Evidence / further information

- https://www.mamedev.org/legal.html

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `APPLE2GS.ROM` | 262144 | Not bundled | Permission not verified; excluded from public release |
| `APPLE2GS.ROM2` | 262144 | Not bundled | Permission not verified; excluded from public release |
| `DISK2.ROM` | 256 | Not bundled | Permission not verified; excluded from public release |
| `ROM01.ROM` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `ROM03.ROM` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `Rom03gd` | 262144 | Not bundled | Permission not verified; excluded from public release |
| `xgs.rom` | 131072 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
