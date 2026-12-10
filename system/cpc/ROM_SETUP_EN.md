# Amstrad CPC / Plus (cpc) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Amstrad CPC 464 | `system/cpc/rom/` | `OS464.ROM` + `BASIC464.ROM`; `AMSDOS.ROM` for disk interface |
| Amstrad CPC 664 | `system/cpc/rom/` | `OS664.ROM` + `BASIC664.ROM` + `AMSDOS.ROM` |
| Amstrad CPC 6128 | `system/cpc/rom/` | `CPCLOW.ROM` + `CPCBASIC.ROM` + `AMSDOS.ROM` |
| CPC / Plus Amstrad SSA-1 | `system/cpc/rom/` | `sp0256-al2.bin` (2,048 bytes) — included chip data; no CPC extension ROM required |
| CPC / Plus DK'tronics Speech | `system/cpc/rom/` | `sp0256-al2.bin` (2,048 bytes) + `DKSPEECH.ROM` (16,384 bytes) — included; driver is selected automatically in ROM slot 5 |
| CPCDOS | `system/cpc/rom/` | `CPCDOS.ROM` — included |
| CPC M4 | `system/cpc/rom/` | `M4ROM.ROM`; `M4FIRM.BIN` / `ESPFIRM.BIN` are separate firmware resources, not CPC system ROMs |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Amstrad plc and Locomotive Software; third-party game and extension authors retain their own rights.

Original CPC system firmware is retained under the documented Amstrad/Locomotive permissions, with unchanged notices and acknowledgement. At the maintainer's explicit request, the complete Plus system cartridge, including Burnin' Rubber, is also supplied. Its game is copyright 1990 Ocean Software and is not open source or public domain. No independent general redistribution grant for the game has been verified; the Amstrad firmware permission is not asserted to cover it. Other third-party games and M4 firmware are not included by this exception.

Speech firmware update, 10 December 2026: the applicable SP0256 speech ROMs and CPC DK'tronics ROM are included at the maintainer's explicit request. This is a separate inclusion decision, not a transfer of firmware rights or an extension of the emulator source license. See ../../licenses/SPEECH-ROM-NOTICE.txt.
## Evidence / further information

- https://raw.githubusercontent.com/maziac/DeZog/main/documentation/amstrad-rom-permissions.txt
- https://cpc-emu.org/docu_e.html
- https://www.spinpoint.org/

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `AMSDOS.ROM` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `BASIC464.ROM` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `BASIC664.ROM` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `CPCBASIC.ROM` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `CPCDOS.ROM` | 1223 | Included | JEMU/Devil-System CPCDOS project component |
| `CPCLOW.ROM` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `DKSPEECH.ROM` | 16384 | Included | Maintainer-authorized speech firmware inclusion (10 December 2026); Dk'tronics Speech ROM 1.1; original rights retained; no independent redistribution grant verified |
| `OS464.ROM` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `OS664.ROM` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `sp0256-al2.bin` | 2048 | Included | Maintainer-authorized speech firmware inclusion (10 December 2026); General Instrument SP0256 internal speech ROM data; original rights retained; no independent redistribution grant verified |

SHA-256 reference hashes are in ../../ROM-manifest.json.
