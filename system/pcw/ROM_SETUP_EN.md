# Amstrad PCW (pcw) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Amstrad PCW 8256 / 8512 | `system/pcw/rom/` | `40027.ic801` + `40026.ic701`; also provide a bootable system disk |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Amstrad original bootstrap/printer-controller firmware; Locomotive, Digital Research and application authors for separate software.

Original small controller/bootstrap resources are retained under the historical Amstrad firmware permission. This is not a license for LocoScript or arbitrary boot disks; disk images remain withheld.

## Evidence / further information

- https://raw.githubusercontent.com/maziac/DeZog/main/documentation/amstrad-rom-permissions.txt
- https://simon.mooli.org.uk/LXF/Amstrad/Amstrad.html

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `40026.ic701` | 1024 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `40027.ic801` | 1024 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `40103.ic109` | 8192 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `BOOT.ROM` | 275 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `Disco1_LocoScript_v1.0_EN.dsk` | 194864 | Not bundled | Permission not verified; excluded from public release |
| `Disco2_CPM_Plus_v1.1_EN.dsk` | 194864 | Not bundled | Permission not verified; excluded from public release |
| `bootfile.emj` | 27001 | Not bundled | Permission not verified; excluded from public release |
| `pcw8256.txt` | 24 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `pcw9512.txt` | 24 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `pcw_8x_boot1.dsk` | 194864 | Not bundled | Permission not verified; excluded from public release |
| `pcw_8x_boot2.dsk` | 194864 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
