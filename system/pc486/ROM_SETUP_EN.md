# PC 486 (pc486) — ROM installation and copyright

## Installation

All paths are relative to the folder containing JEMU.jar.

| Model / component | Destination | Files |
|---|---|---|
| PC 486, default video configuration | `system/pc486/rom/` | `sis496-1.awa` + `video/86c764x1.bin` + `video/ibm_ega.bin` (keep the `video/` subfolder) |

1. Close JEMU and obtain a matching image you are entitled to use.
2. Extract raw ROM bytes from the download, then copy to the exact destination above; preserve filename case.
3. Keep nested subfolders. ROMs do not belong inside JEMU.jar or src/.
4. Restart JEMU and select the corresponding model. Games and boot/system disks are separate from ROM firmware.
5. If it does not boot, check filename, selected revision and byte size in the inventory below. See ../../ROM_SETUP_EN.txt for troubleshooting.

## Copyright and redistribution assessment

**Historical attribution:** AMI, Award, Phoenix, motherboard/video vendors and other firmware authors as applicable.

No redistribution license was verified for the installed proprietary motherboard and video BIOS dumps. These are not SeaBIOS/VGABIOS builds merely because they run in an open-source emulator. NVRAM/backups and artwork in the historical inventory are not required firmware.

## Evidence / further information

- https://www.mamedev.org/legal.html
- https://www.seabios.org/

## Reference inventory

Base requirements are given above. This inventory also contains optional extensions, alternate revisions and historical auxiliary files; it is not an instruction to install everything.

| Relative file in rom/ | Bytes | Release status | Basis |
|---|---:|---|---|
| `486-AA008851.BIN` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `486-AB-PB4.BIN` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `486pi.bin` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `BIOS.MEM` | 256 | Not bundled | Permission not verified; excluded from public release |
| `G486IP.BIN` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `LS486E RevC.BIN` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `Micrografx Picture Publisher 8 Bild (neu).ppf` | 119808 | Not bundled | Permission not verified; excluded from public release |
| `PCI-I-486SP3G_0306.001 (Beta).bin` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `SIS401-2.AMI` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `SIS471A1.PHO` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `SIS471BE.AMI` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `SISBIOS.ROM` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `ali1429g.amw` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `ami486.bin` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `bios.bin` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `opt495s.awa` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `sis496-1.awa` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `sis496.nvr` | 128 | Not bundled | Permission not verified; excluded from public release |
| `sis496.nvr.bak` | 128 | Not bundled | Permission not verified; excluded from public release |
| `tf486v10.BIN` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `tg486g.bin` | 262144 | Not bundled | Permission not verified; excluded from public release |
| `tg486gp.bin` | 131072 | Not bundled | Permission not verified; excluded from public release |
| `video/86c375_5.bin` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/86c732p.bin` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/86c764x1.bin` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/86c775_2.bin` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `video/86c864p.bin` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `video/BIOS.BIN` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `video/Diamond Stealth VRAM BIOS v2.31 U14.BIN` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/S3924AMI.BIN` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/TRIO64 (Ver. 1.5-07) [VGA] (S3 Incorporated).bin` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/VBIOS.BIN` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/bahamas64.bin` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/elsaw20004m - Kopie.bin` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `video/elsaw20004m.BIN` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000/ET4000.BIN` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000/ET4000_V8_06.BIN` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000/Tseng_Labs_VGA-4000_BIOS_V1.1.bin` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000/Tseng_Labs_VGA-4000_BIOS_V1.21.bin` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000/et4000_kasan16.bin` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000/kasan_ksc5601.rom` | 524288 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000/tg_ksc5601.rom` | 524288 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000/tgkorvga.bin` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000w32/ET4000W32VLB_bios_MX27C512.BIN` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000w32/ET4KW32I.VBI` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000w32/ET4K_W32.BIN` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000w32/Hercules Dynamite VL Pro v8.00 c 1993 Hercules.bin` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000w32/HerculesDynamite_E4000_w32p_ICS5341.BIN` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000w32/VideoMagic-BioS-HXIRTW32PWSRL.BIN` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000w32/boot1.rom` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000w32/cardex.vbi` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000w32/et4000w32.bin` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000w32/et4000w32isa.BIN` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000w32/et4000w32pcardex.BIN` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000w32/tseng.u41.bin` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/et4000w32/tsenget4000w32ppci.BIN` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/ibm_ega.bin` | 16384 | Not bundled | Permission not verified; excluded from public release |
| `video/ibm_vga.bin` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/s3_764.bin` | 32768 | Not bundled | Permission not verified; excluded from public release |
| `video/s3_764.bin.other` | 65536 | Not bundled | Permission not verified; excluded from public release |
| `video/s3virge.bin` | 32768 | Not bundled | Permission not verified; excluded from public release |

The private system_copyrighted directory is never a ROM search path and must not be published. SHA-256 reference hashes are in ../../ROM-manifest.json.
