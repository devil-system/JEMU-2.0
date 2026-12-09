# Acorn computers (electron) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Acorn Electron | `system/electron/rom/` | `os100.rom` + `Basic2.rom`; expansion ROMs listed below |
| Acorn Electron expansions | `system/electron/rom/` | `acp_dfs_2_20.rom`, `pres_ap2_v1_23.rom`, `plus3_adfs.rom`, according to enabled hardware |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Acorn Computers, BASIC authors and third-party filesystem/expansion authors.

No grant covering the exact historical ROM revisions was verified. Modern Apache-licensed RISC OS 5 sources do not automatically relicense older RISC OS 2/3 binaries, BBC MOS/BASIC, character ROMs or proprietary expansion ROMs.

## Evidence / further information

- https://www.riscosopen.org/content/downloads
- https://chrisacorns.computinghistory.org.uk/docs/Acorn/Tech/Acorn_RISCOS_EULC.pdf

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `Basic2.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `ROM-SOURCES.txt` | 587 | Not bundled | Permission not verified; excluded from public release |
| `acp_dfs_2_20.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `os100.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `plus3_adfs.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `pres_ap2_v1_23.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
