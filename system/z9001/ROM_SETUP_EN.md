# Robotron systems (z9001) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Robotron Z9001 | `system/z9001/rom/` | `os11.bin` + `basic86.bin` + `z9001font.bin` |
| Robotron KC85/1 | `system/z9001/rom/` | `os12.bin` + `basic86.bin` + `z9001font.bin` |
| Robotron KC87 | `system/z9001/rom/` | `os13.bin` + `basic86.bin` + `kc87font.bin` |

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
| `basic86.bin` | 10240 | Not bundled | Permission not verified; excluded from public release |
| `kc87font.bin` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `os11.bin` | 4096 | Not bundled | Permission not verified; excluded from public release |
| `os12.bin` | 4096 | Not bundled | Permission not verified; excluded from public release |
| `os13.bin` | 4096 | Not bundled | Permission not verified; excluded from public release |
| `z9001font.bin` | 4096 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
