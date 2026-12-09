# Turbo Spectrum (cobra2) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Turbo Spectrum | `system/cobra2/rom/` | `ts_boot.bin` + `ts_spectrum.bin` — included |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** The Cismas Foundation (2022), MIT boot firmware; Sinclair/Amstrad original Spectrum ROM.

ts_boot.bin is included with its MIT notice. ts_spectrum.bin matches the permitted ZX48 ROM. The hardware is Turbo Spectrum, not an actual CoBra 2.

## Evidence / further information

- https://cobrasov.org/download/
- https://raw.githubusercontent.com/maziac/DeZog/main/documentation/amstrad-rom-permissions.txt

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `LICENSE.txt` | 1119 | Included | The Cismas Foundation MIT notice / permitted original ZX48 ROM |
| `README.txt` | 270 | Included | The Cismas Foundation MIT notice / permitted original ZX48 ROM |
| `ts_boot.bin` | 16384 | Included | The Cismas Foundation MIT notice / permitted original ZX48 ROM |
| `ts_spectrum.bin` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
