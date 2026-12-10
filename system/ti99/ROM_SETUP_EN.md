# Texas Instruments TI-99/4A (ti99) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| TI-99/4A | `system/ti99/rom/` | `994AROM.BIN` + `994AGROM.BIN` |
| TI-99 Extended BASIC | `system/ti99/rom/` | `XBC.BIN` + `XBG.BIN` |
| TI-99 Editor/Assembler | `system/ti99/rom/` | `EAG.BIN` |
| TI-99 disk / speech | `system/ti99/rom/` | `DISK.BIN` / `SPCHROM.BIN` for the corresponding device |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Texas Instruments and individual cartridge/peripheral authors.

Classic99 explicitly distributes named TI programs under its own TI license. Its manual does not establish a transferable general grant for JEMU. All current original TI images remain withheld; the JS99er emulator GPL does not independently license TI dumps.

Primary license reference inspected: Classic99 Manual, page 3 (Copyrights).
## Evidence / further information

- https://github.com/tursilion/classic99
- https://github.com/tursilion/classic99/blob/main/dist/Classic99%20Manual.pdf

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| No firmware in preparation inventory | — | — | Check model instructions above |

SHA-256 reference hashes are in ../../ROM-manifest.json.
