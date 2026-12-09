# Atari Jaguar (jaguar) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Atari Jaguar | `system/jaguar/rom/` | `jagboot.rom` + `jagwave.rom` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Atari original boot ROM and waveform data; independent emulator authors have separate code licenses.

Hasbro's open-platform announcement allows unlicensed development, but no clear file-specific copyright grant for these exact boot/waveform dumps was verified. Platform patents/development rights are not assumed to license every binary image.

## Evidence / further information

- https://www.atariage.com/Jaguar/faq/?SystemID=JAGUAR
- https://www.mamedev.org/legal.html

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `README.txt` | 508 | Not bundled | Permission not verified; excluded from public release |
| `jagboot.rom` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `jagboot_m.rom` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `jagwave.rom` | 4096 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
