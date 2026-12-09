# Mattel / Radofin systems (intellivision) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Intellivision | `system/intellivision/rom/` | `exec.bin` + `grom.bin`; ECS: `ecs.bin`; Intellivoice: `sp0256-012.bin` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Mattel, Radofin, Microsoft and General Instrument / Microchip according to the particular component.

System, BASIC, graphics and speech data have distinct authors. No applicable public redistribution grant was verified. A GPL emulator core does not relicense separate original EXEC/GROM or speech ROMs.

## Evidence / further information

- https://docs.libretro.com/library/freeintv/
- https://github.com/GmEsoft/SP0256_CTS256A-AL2

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `cmudict.dict` | 3618488 | Not bundled | Permission not verified; excluded from public release |
| `ecs.bin` | 24576 | Not bundled | Permission not verified; excluded from public release |
| `exec.bin` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `grom.bin` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `sp0256-012.bin` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `sp0256-al2.bin` | 2048 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
