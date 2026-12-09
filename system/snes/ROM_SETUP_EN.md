# Nintendo systems (snes) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Super Nintendo | `system/snes/rom/` | No general system BIOS; some cartridges use enhancement-chip firmware (below) |
| SNES DSP-1 / DSP-1B | `system/snes/rom/` | `DSP1 (World) (Enhancement Chip).bin` / `DSP1 B (World) (Enhancement Chip).bin`; current core has compatibility HLE if absent |
| SNES Satellaview | `system/snes/rom/` | `BS-X.bin` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Nintendo and individual enhancement-chip / firmware authors.

Original firmware and enhancement-chip dumps remain withheld; no redistribution permission was verified. Built-in emulator HLE behavior is code, not a license to bundle the corresponding original ROM.

## Evidence / further information

- https://www.mamedev.org/legal.html
- https://docs.libretro.com/library/

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `BS-X.bin` | 1048576 | Not bundled | Permission not verified; excluded from public release |
| `DSP1 (World) (Enhancement Chip).bin` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `DSP1 B (World) (Enhancement Chip).bin` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `DSP2 (World) (Enhancement Chip).bin` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `DSP4 (World) (Enhancement Chip).bin` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `Satellaview BS-X (Japan) (Rev AB).sfc` | 1048576 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
