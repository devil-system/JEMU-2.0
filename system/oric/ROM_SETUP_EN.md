# Oric systems (oric) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Oric-1 | `system/oric/rom/` | `basic10.rom`; disk interface: `microdis.rom` (also accepts `microdisc.rom`) |
| Oric Atmos | `system/oric/rom/` | `basic11.rom`; disk interface: `microdis.rom` (also accepts `microdisc.rom`) |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Tangerine / Oric, Tansoft and individual disk-interface authors.

The Oric archive explicitly states that a free download is not necessarily freeware. No transferable permission for these exact BASIC/Microdisc dumps was verified; they remain withheld.

## Evidence / further information

- https://www.oric.org/faq/
- https://osdk.org/

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `basic10.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `basic11.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `microdis.rom` | 8192 | Not bundled | Permission not verified; excluded from public release |
| `test108k.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
