# Atari 8-bit / Lynx (axl) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Atari 800XL family | `system/axl/rom/` | `ATARIXL.ROM` + `ATARIBAS.ROM` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Atari and original firmware authors.

Historical Xformer bundling permissions are not assumed transferable to all Atari images in JEMU. No grant covering the exact files was verified. Original ROMs remain withheld; the Atari Lynx implementation can use its existing fallback without an original boot ROM.

## Evidence / further information

- https://github.com/atari800/atari800/blob/master/DOC/INSTALL
- https://www.mamedev.org/legal.html

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `5200.ROM` | 2048 | Not bundled | Permission not verified; excluded from public release |
| `ATARIBAS.ROM` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `ATARIBAS1.ROM` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `ATARIOSA.ROM` | 10240 | Not bundled | Permission not verified; excluded from public release |
| `ATARIOSB.ROM` | 10240 | Not bundled | Permission not verified; excluded from public release |
| `ATARIXL.ROM` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `ATARIXL1.ROM` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `_axl1.txt` | 106067 | Not bundled | Permission not verified; excluded from public release |
| `_axl2.txt` | 50507 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
