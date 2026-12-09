# SAM Coupe (samcoupe) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| SAM Coupe | `system/samcoupe/rom/` | `samcoupe.rom` — included; optional speech: `sp0256-al2.bin`; SAMDOS boot support: `samdos2.sbt` |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Andrew J. A. Wright / Miles Gordon Technology for the system ROM; separate SAMDOS and speech-chip authors.

The system ROM is included under Andrew Wright's express 16 April 2008 free-redistribution grant. The 3.1 image differs from the official 3.0 image only in the documented version byte and plc/PLC lettering. This grant does not cover SAMDOS or General Instrument speech data. JEMU now treats absent optional speech firmware as optional.

System-ROM notice: ../../licenses/SAM-ROM.txt. The accompanying source directory is a reference for ROM30; its README documents the four-byte 3.1 variant.
## Evidence / further information

- https://www.worldofsam.org/products/rom
- https://www.worldofsam.org/copyrights/andy-wright
- https://github.com/simonowen/samrom

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `samcoupe.rom` | 32768 | Included | Andrew Wright free redistribution grant 2008-04-16; ROM 3.1 variant verified against documented four-byte difference from ROM30 |
| `samdos2.sbt` | 10000 | Not bundled | Permission not verified; excluded from public release |
| `sp0256-al2.bin` | 2048 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
