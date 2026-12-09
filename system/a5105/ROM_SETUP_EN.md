# Robotron systems (a5105) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Robotron A5105 | `system/a5105/rom/` | `k1505_0000.bin` + `k5651_4000.bin` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** VEB Messelektronik Dresden / original firmware authors; current rights ownership unresolved.

JKCEMU's README explicitly excludes ROM and disk contents from the emulator software GPL. No separate grant for these original firmware dumps was verified; they remain withheld.

## Evidence / further information

- https://github.com/lipro-pkgs/jkcemu/blob/master/README.txt

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `k1505_0000.bin` | 40960 | Not bundled | Permission not verified; excluded from public release |
| `k5651_4000.bin` | 16384 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
