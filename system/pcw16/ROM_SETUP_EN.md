# Amstrad PcW16 (pcw16) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Amstrad PCW 16 | `system/pcw16/rom/` | `pcw045.sys` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Amstrad, Creative Technology / Rosanne component authors.

No sufficiently specific redistribution permission for the combined pcw045.sys flash image was verified. The CPC/Spectrum grant is not treated as a blanket license for every third-party application embedded in a PCW16 image.

## Evidence / further information

- https://raw.githubusercontent.com/maziac/DeZog/main/documentation/amstrad-rom-permissions.txt

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `pcw045.sys` | 524288 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
