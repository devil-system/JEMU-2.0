# Acorn Atom — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Acorn Atom | `system/atom/rom/` | `abasic.rom` + `afloat.rom` + `akernel.rom` (4096 bytes each); optional `dosrom.rom` (4096 bytes) for the disc pack; optional `utility.rom` (4096 bytes) |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Acorn Computers / successors; current rights chain not established by this review.

No applicable redistribution grant for the original Atom BASIC, floating-point, kernel or DOS firmware was verified. Availability in another emulator repository is not a transferable license. These firmware images are not bundled.

The MC6847 character-generator bitmap used by the renderer is derived from GPL-licensed Atomulator code, rather than distributed as an original Atom system ROM. See ATOMULATOR-LICENSE.txt.
## Evidence / further information

- https://github.com/mattgodbolt/jsbeeb/tree/main/public/roms/atom
- https://github.com/hoglet67/Atomulator
- https://www.mamedev.org/legal.html

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `abasic.rom` | 4096 | Not bundled | Permission not verified; excluded from public release |
| `afloat.rom` | 4096 | Not bundled | Permission not verified; excluded from public release |
| `akernel.rom` | 4096 | Not bundled | Permission not verified; excluded from public release |
| `dosrom.rom` | 4096 | Not bundled | Permission not verified; excluded from public release |

SHA-256 reference hashes are in ../../ROM-manifest.json.
