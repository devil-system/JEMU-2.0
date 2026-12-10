# PC 486 (pc486) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| PC 486, default video configuration | `system/pc486/rom/` | `sis496-1.awa` + `video/86c764x1.bin` + `video/ibm_ega.bin` (keep the `video/` subfolder) |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** AMI, Award, Phoenix, motherboard/video vendors and other firmware authors as applicable.

No redistribution license was verified for the installed proprietary motherboard and video BIOS dumps. These are not SeaBIOS/VGABIOS builds merely because they run in an open-source emulator. NVRAM/backups and artwork in the historical inventory are not required firmware.

## Evidence / further information

- https://www.mamedev.org/legal.html
- https://www.seabios.org/

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| No firmware in preparation inventory | — | — | Check model instructions above |

SHA-256 reference hashes are in ../../ROM-manifest.json.
