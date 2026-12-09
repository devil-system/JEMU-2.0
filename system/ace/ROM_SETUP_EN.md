# Jupiter Ace (ace) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Jupiter Ace | `system/ace/rom/` | `ace.rom` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Jupiter Cantab / successor rights claimants; current rights chain unresolved in this review.

The archive contains a historical informal 1998 reply encouraging one emulator. Its software-permissions page warns that site permissions are generally non-transferable. This was not treated as a blanket firmware redistribution grant for JEMU.

## Evidence / further information

- https://www.jupiter-ace.co.uk/roms.html
- https://www.jupiter-ace.co.uk/index_permissions.html

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `ace.rom` | 8192 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
