# Memotech MTX (mtx) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Memotech MTX500 / MTX512 | `system/mtx/rom/` | `os.rom` + `basic.rom` + `assem.rom` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Memotech / firmware authors; current rights chain not established.

MEMU sources contain byte listings of original ROMs. MEMU's own Unlicense is not treated as a relicensing of Memotech firmware. No separate publisher grant for these exact dumps was verified.

## Evidence / further information

- https://memotech-bill.github.io/MEMU/
- https://github.com/Memotech-Bill/MEMU/blob/main/src/memu/LICENSE.txt

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `assem.rom` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `basic.rom` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `os.rom` | 8192 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
