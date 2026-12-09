# Camputers Lynx (lynx) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Camputers Lynx 48 | `system/lynx/rom/` | `lynx48-1.ic46` + `lynx48-2.ic45` |
| Camputers Lynx 96 | `system/lynx/rom/` | `lynx9646.ic46` + `lynx9645.ic45` + `lynx9644.ic44` + `dosrom.rom` |
| Camputers Lynx 128 | `system/lynx/rom/` | `lynx128-1.ic1` + `lynx128-2.ic2` + `lynx128-3.ic3` + `dosrom.rom` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Camputers and original firmware authors.

The reference FPGA project explicitly distinguishes its GPL core from author-owned preservation ROMs. No transferable firmware grant was verified; preservation availability alone is insufficient for this public bundle.

## Evidence / further information

- https://github.com/Kyp069/lynx
- https://docs.mamedev.org/initialsetup/mameintro.html

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `dosrom.rom` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `lynx128-1.ic1` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `lynx128-2.ic2` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `lynx128-3.ic3` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `lynx48-1.ic46` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `lynx48-2.ic45` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `lynx9644.ic44` | 4096 | Not bundled | Permission not verified; excluded from public release |
| `lynx9645.ic45` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `lynx9646.ic46` | 8192 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
