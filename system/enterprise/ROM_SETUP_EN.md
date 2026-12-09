# Enterprise computers (enterprise) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| Enterprise 64 / 128 | `system/enterprise/rom/` | `exos24uk.rom` + `basic21.rom`; disk interface: `exdos14isdos10uk.rom` (default choices) |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** Intelligent Software / Enterprise and independent extension-ROM authors.

The inventory mixes original EXOS/BASIC, community updates and third-party applications. No per-image grant was verified for the exact files. Public availability of the emulator ROM pack is not treated as a blanket license for all 68 resources.

## Evidence / further information

- https://www.mamedev.org/legal.html
- https://github.com/istvan-v/ep128emu

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `asmon15.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `basic20.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `basic21.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `brd.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `cpc464.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `cpc6128.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `cpc664.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `cpc_amsdos.rom` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `cyrus.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `edcw.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `ep-plus.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `epd17l12.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `epd17z12.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `epd19hft.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `epd19uk.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `epdos_z.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `epfileio.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `esb.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `esp.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `exdos10.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `exdos13.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `exdos13isdos10esp.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `exdos13isdos10hun.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `exdos14isdos10uk-brd.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `exdos14isdos10uk-esp.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `exdos14isdos10uk-hfont.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `exdos14isdos10uk.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `exos20.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `exos21.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `exos22.rom` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `exos23.rom` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `exos232esp.rom` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `exos232hun.rom` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `exos232uk.rom` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `exos24brd.rom` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `exos24es.rom` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `exos24hu.rom` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `exos24uk.rom` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `fenas12.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `forth.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `genmon.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `heass10hfont.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `heass10uk.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `heassekn.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `hun.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `ide.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `ide12.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `iview.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `lisp.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `pascal11.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `pascal12.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `pasians.rom` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `paszians.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `sdext05.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `tpt.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `zt18ekn.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `zt18hfnt.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `zt18hun.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `zt18uk.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `zt19ekn.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `zt19hfnt.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `zt19hun.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `zt19uk.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `zx128.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `zx41.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `zx41uk.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `zx48.rom` | 16384 | Included | Original Amstrad/Sinclair firmware; redistribution permission, copyright retained |
| `zx48gw03.rom` | 16384 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
