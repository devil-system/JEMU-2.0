# Amstrad CPC / Plus (gx4000) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Amstrad GX4000 | `system/gx4000/rom/` | Load a game cartridge; `SYSTEM.CPR` is retained as a system resource |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Amstrad plc and Locomotive Software; third-party game and extension authors retain their own rights.

Original CPC system firmware is retained under the documented Amstrad/Locomotive permissions, with unchanged notices and acknowledgement. At the maintainer's explicit request, the complete Plus system cartridge, including Burnin' Rubber, is also supplied. Its game is copyright 1990 Ocean Software and is not open source or public domain. No independent general redistribution grant for the game has been verified; the Amstrad firmware permission is not asserted to cover it. Other third-party games and M4 firmware are not included by this exception.

## Evidence / further information

- https://raw.githubusercontent.com/maziac/DeZog/main/documentation/amstrad-rom-permissions.txt
- https://cpc-emu.org/docu_e.html
- https://www.spinpoint.org/

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `SYSTEM.CPR` | 131156 | Included | Maintainer-requested complete Plus system cartridge; Amstrad/Locomotive firmware and separately copyrighted Ocean game; no independent game redistribution grant verified |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
