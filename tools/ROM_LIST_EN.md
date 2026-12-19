# JEMU — ROM quick list

**Which files go where?** All folders below are relative to the directory containing **JEMU.jar**. Create a folder if it does not exist. Preserve filename case, especially on Linux.

Use **Settings → ROM selector…** to select system/expansion ROMs from other locations
without renaming them. **Reset to default** restores the lookup below. See
[ROM selector instructions](../ROM_SELECTOR_EN.md).

**`+` means install all listed files. `OR` means choose one matching alternative.** This is the normal system ROM list, not the historical archive inventory. Games, disks and HDD images are separate.

## Computers

| System | Destination folder | ROM files |
|---|---|---|
| PC 386DX / OPTi 495 preview | `system/pc386/rom/` | `opt495sx.ami` (65536 bytes); shared 486 VGA ROM. See [386 guide](PC386_EN.md). |
| Commodore CBM 610/620/710/720, P500 | `system/cbm2/rom/` | Model-specific BASIC + KERNAL + character ROM; see [CBM-II guide](CBM2_EN.md). |
| Osborne 1 | `system/osborne/rom/` | `OCC1_v144.BIN` (4096 bytes) + `OCC1_char.BIN` (2048 bytes); CP/M loads from disk. See [guide](OSBORNE_EN.md). |
| NDR-Klein-Computer Z80 | `system/nkc/rom/` | Included: `gp20.rom` + `gosi11.rom` + `basic13.rom` + `ezass20.rom` (8192 bytes each) |
| Sharp MZ-700 | `system/mz700/rom/` | `1z-013a.rom` + `mz700fon.int` (4096 bytes each); BASIC is loaded from cassette |
| Sharp MZ-800 | `system/mz800/rom/` | `mz800.rom` (16384 bytes); BASIC is loaded from cassette |
| Acorn Atom | `system/atom/rom/` | `abasic.rom` + `afloat.rom` + `akernel.rom` (4096 bytes each); optional `dosrom.rom` (4096 bytes) for the disc pack; optional `utility.rom` (4096 bytes) |
| Amstrad NC100 | `system/nc100/rom/` | Included: `nc100.rom` (262144 bytes); built-in BBC BASIC |
| Amstrad NC200 | `system/nc200/rom/` | Included: `nc200.rom` (524288 bytes); built-in BBC BASIC |
| Amstrad CPC 464 | `system/cpc/rom/` | `OS464.ROM` + `BASIC464.ROM`; `AMSDOS.ROM` for disk interface |
| Amstrad CPC 664 | `system/cpc/rom/` | `OS664.ROM` + `BASIC664.ROM` + `AMSDOS.ROM` |
| Amstrad CPC 6128 | `system/cpc/rom/` | `CPCLOW.ROM` + `CPCBASIC.ROM` + `AMSDOS.ROM` |
| Amstrad 464 / 6128 Plus | `system/plus/rom/` | `SYSTEM.CPR` — included; 6128 Plus is the default computer |
| Amstrad GX4000 | `system/gx4000/rom/` | Load a game cartridge; `SYSTEM.CPR` is retained as a system resource |
| Amstrad PCW 8256 / 8512 | `system/pcw/rom/` | `40027.ic801` + `40026.ic701`; also provide a bootable system disk |
| Amstrad PCW 9512 | `system/pcw9512/rom/` | `40027.ic801` + `40103.ic109`; also provide a bootable system disk |
| Amstrad PCW 16 | `system/pcw16/rom/` | `pcw045.sys` |
| Sinclair Spectrum 48K | `system/spectrum/rom/` | `ZX48.ROM` |
| Sinclair Spectrum 128K / +2 | `system/spectrum128k/rom/` | `ZX128_0.ROM` + `ZX128_1.ROM` OR combined `ZX128.ROM` |
| Sinclair Spectrum +3 | `system/spectrum+3/rom/` | `PLUS3_0.ROM` + `PLUS3_1.ROM` + `PLUS3_2.ROM` + `PLUS3_3.ROM` OR combined `PLUS3.ROM` |
| Spectrum Next | `system/next/rom/` | `enNextZX.rom` + `tbblue_loader.rom` + `enNxtmmc.rom` |
| Sinclair ZX80 | `system/zx80/rom/` | `ZX80.ROM` — included as GPL Open80 |
| Sinclair ZX81 | `system/zx81/rom/` | `ZX81.ROM` — included as GPL Open81 |
| Romanian HC-85 | `system/hc85/rom/` | `HC85.ROM` |
| Turbo Spectrum | `system/cobra2/rom/` | `ts_boot.bin` + `ts_spectrum.bin` — included |
| Amiga 500 | `system/amiga/rom/` | `kick13.rom` OR official `amiga-os-130.rom` |
| Amiga 600 | `system/amiga/rom/` | `kick205.rom` OR official `amiga-os-205-a600.rom` |
| Amiga 1200, including 68030 / 68040 | `system/amiga/rom/` | `kick30.rom` OR official `amiga-os-300-a1200.rom` |
| PC 486, default video configuration | `system/pc486/rom/` | `sis496-1.awa` + `video/86c764x1.bin` + `video/ibm_ega.bin` (keep the `video/` subfolder) |
| Commodore C64 | `system/c64/rom/` | `BASIC.ROM` + `KERNAL.ROM` + `CHAR.ROM` + `FLOPPY.ROM` for its drive |
| Commodore SX-64 | `system/c64/rom/` | `BASIC.ROM` + `KERNALSX64.ROM` + `CHAR.ROM` + `FLOPPY.ROM` |
| Commodore C128D | `system/c128/rom/` | `basiclo.rom` + `basichi.rom` + `kernal.rom` + `chargen.rom` + `basic64.rom` + `kernal64.rom`; drive: `dos1571.rom` |
| Commodore VIC-20 | `system/vic20/rom/` | `BASIC.ROM` + `KERNAL.ROM` + `CHAR.ROM`; drive: `1541.ROM` |
| Commodore C16 | `system/plus4/rom/` | `BASIC.ROM` + `KERNAL.ROM` |
| Commodore Plus/4 | `system/plus4/rom/` | `BASIC.ROM` + `KERNALP4.ROM` + `3PLUS1.ROM` |
| Commodore PET, BASIC 1 | `system/pet/rom/` | `901439-09.rom` + `901439-05.rom` + `901439-02.rom` + `901439-06.rom` + `901439-03.rom` + `901439-04.rom` + `901439-07.rom` + `charRom1.rom` |
| Commodore PET, BASIC 2 | `system/pet/rom/` | `901465-01.rom` + `901465-02.rom` + `901447-24.rom` + `901465-03.rom` + `charRom1.rom` + `charRom2.rom` |
| Commodore PET, BASIC 4 | `system/pet/rom/` | `901465-23.rom` + `901465-20.rom` + `901465-21.rom` + `901447-29.rom` + `901465-22.rom` + `charRom.rom` |
| Atari 800XL family | `system/axl/rom/` | `ATARIXL.ROM` + `ATARIBAS.ROM` |
| Atari ST | `system/atari_st/rom/` | `emutos.img` — included free replacement, selected when no original TOS is installed; optional original `TOS100UK.IMG` / `TOS.ROM` |
| Acorn BBC Model B | `system/bbc/rom/` | `os12.rom` + `basic2.rom` + `wdfs.rom` + `SAA5050.fnt` |
| Acorn Electron | `system/electron/rom/` | `os100.rom` + `Basic2.rom`; expansion ROMs listed below |
| Acorn Archimedes A3000 | `system/archimedes/rom/` | `riscos200.rom` OR `riscos311.rom` matching the selected RISC OS; current loader also reads `ultimatecdrom.rom` |
| Acorn Risc PC | `system/riscpc/rom/` | `riscos371.rom` |
| Apple IIe | `system/iie/rom/` | `APPLE2E.ROM` + `APPLE2E.CHR`; disk controller: `system/iiedrive/rom/DISK2.ROM` |
| Apple IIgs | `system/iigs/rom/` | `Rom03gd` OR `APPLE2GS.ROM2` OR `xgs.rom` OR `APPLE2GS.ROM`; disk controller: `DISK2.ROM` |
| MSX | `system/msx/rom/` | `MSX.ROM`; disk interface: `DISK.ROM` |
| MSX2 | `system/msx2/rom/` | `MSX2.ROM` + `MSX2EXT_PAL.bios` (OR `MSX2EXT.ROM`); disk interface: `DISK.ROM` |
| MSX2+ | `system/msx2/rom/` | `MSX2P_PAL.bios` (OR `MSX2P.ROM`) + `MSX2PEXT_PAL.bios` (OR `MSX2PEXT.ROM`) + `KanjiBasic2PLogo_PAL.bios` (OR `MSX2PLOGO.ROM`); disk interface: `DISK.ROM` |
| TI-99/4A | `system/ti99/rom/` | `994AROM.BIN` + `994AGROM.BIN` |
| Tatung Einstein | `system/einstein/rom/` | `mos121.i023` |
| Jupiter Ace | `system/ace/rom/` | `ace.rom` |
| Memotech MTX500 / MTX512 | `system/mtx/rom/` | `os.rom` + `basic.rom` + `assem.rom` |
| Camputers Lynx 48 | `system/lynx/rom/` | `lynx48-1.ic46` + `lynx48-2.ic45` |
| Camputers Lynx 96 | `system/lynx/rom/` | `lynx9646.ic46` + `lynx9645.ic45` + `lynx9644.ic44` + `dosrom.rom` |
| Camputers Lynx 128 | `system/lynx/rom/` | `lynx128-1.ic1` + `lynx128-2.ic2` + `lynx128-3.ic3` + `dosrom.rom` |
| Oric-1 | `system/oric/rom/` | `basic10.rom`; disk interface: `microdis.rom` (also accepts `microdisc.rom`) |
| Oric Atmos | `system/oric/rom/` | `basic11.rom`; disk interface: `microdis.rom` (also accepts `microdisc.rom`) |
| Enterprise 64 / 128 | `system/enterprise/rom/` | `exos24uk.rom` + `basic21.rom`; disk interface: `exdos14isdos10uk.rom` (default choices) |
| SAM Coupe | `system/samcoupe/rom/` | `samcoupe.rom` — included; optional speech: `sp0256-al2.bin`; SAMDOS boot support: `samdos2.sbt` |
| Mattel Aquarius | `system/aquarius/rom/` | `aquarius.rom`; character ROM: `chars.rom` |
| Tandy TRS-80 Model I | `system/trs80/rom/` | `LEVEL2.ROM` |
| Tandy TRS-80 Model III | `system/trs80/rom/` | `MODEL3.ROM` |
| Tandy Color Computer 1 | `system/coco/rom/` | `EXTBAS10.ROM` + `BAS10.ROM`; disk BASIC: `DISK11.ROM` |
| Tandy Color Computer 2 | `system/coco/rom/` | `EXTBAS11.ROM` + `BAS11.ROM`; disk BASIC: `DISK11.ROM` |
| Tandy Color Computer 3 | `system/coco/rom/` | `COCO3.ROM`; disk BASIC: `DISK11.ROM` |
| Dragon 32 | `system/dragon/rom/` | `DRAGON32.ROM` |
| Dragon 64 | `system/dragon/rom/` | `DRAGON64_1.ROM` + `DRAGON64_2.ROM` OR combined 32 KiB `DRAGON64.ROM` |
| VZ200 | `system/vz/rom/` | `VZBAS12.ROM` + `VZ200.FNT`; disk interface: `VZDOS.ROM` |
| VZ300 | `system/vz/rom/` | `VZBAS20.ROM` + `VZ200.FNT`; disk interface: `VZDOS.ROM` |
| Thomson TO8 | `system/to8/rom/` | `B512_B0.ROM` + `B512_B1.ROM` + `BASIC1.ROM` + `FICHIER.ROM` + `TO8MON1.ROM` + `TO8MON2.ROM` |
| Robotron A5105 | `system/a5105/rom/` | `k1505_0000.bin` + `k5651_4000.bin` |
| Robotron Z9001 | `system/z9001/rom/` | `os11.bin` + `basic86.bin` + `z9001font.bin` |
| Robotron KC85/1 | `system/z9001/rom/` | `os12.bin` + `basic86.bin` + `z9001font.bin` |
| Robotron KC87 | `system/z9001/rom/` | `os13.bin` + `basic86.bin` + `kc87font.bin` |
| Aleste 520EX | `system/a520ex/rom/` | `cpc6128.rom` + `cpc6128u.rom` + `bdos.rom` + `AMSDOS.ROM` |

## Consoles and handhelds

| System | Destination folder | ROM files / when needed |
|---|---|---|
| Atari Jaguar | `system/jaguar/rom/` | `jagboot.rom` + `jagwave.rom` |
| Atari Lynx | `system/atarilynx/rom/` | Optional `lynxboot.img`; current implementation has a fallback |
| Neo Geo Pocket / Color | `system/ngp/rom/` | `bios_hle.bin` — included replacement; optional original `ngp_bios.bin` / `ngpc_bios.bin` |
| Sega Mega Drive / Genesis | `system/genesis/rom/` | `bios_MD.bin` for the current cartridge-loading path |
| Sega Master System | `system/sms/rom/` | Optional `SMS.ROM` |
| Sega Game Gear | `system/gamegear/rom/` | Optional `GG.ROM` |
| Sega SG-1000 | — | No separate system BIOS needed |
| NES / Famicom cartridge games | — | No separate system BIOS needed |
| Famicom Disk System / Sharp Twin Famicom | `system/famicom/rom/` | `disksys.rom` / `sharp.rom`, matching the selected model |
| Game Boy | `system/gb/rom/` | `dmg_boot.bin` for original boot-ROM startup |
| Game Boy Color | `system/gbc/rom/` | `cgb_boot.bin` for original boot-ROM startup |
| Game Boy Advance | `system/gba/rom/` | `gba_bios.bin` |
| Nintendo 64 | `system/n64/rom/` | Optional `pif_ntsc.bin` / `pif_pal.bin` matching region; otherwise PIF HLE |
| Super Nintendo | `system/snes/rom/` | No general system BIOS; some cartridges use enhancement-chip firmware (below) |
| Intellivision | `system/intellivision/rom/` | `exec.bin` + `grom.bin`; ECS: `ecs.bin`; Intellivoice: `sp0256-012.bin` |

## Common add-ons

| Add-on | Destination folder | Additional files |
|---|---|---|
| CPC / Plus Amstrad SSA-1 | `system/cpc/rom/` | `sp0256-al2.bin` (2,048 bytes) — included chip data; no CPC extension ROM required |
| CPC / Plus DK'tronics Speech | `system/cpc/rom/` | `sp0256-al2.bin` (2,048 bytes) + `DKSPEECH.ROM` (16,384 bytes) — included; driver is selected automatically in ROM slot 5 |
| SAM Coupe VoiceBox | `system/samcoupe/rom/` | `sp0256-al2.bin` (2,048 bytes) — included optional speech-chip data |
| Intellivision Intellivoice / AL2 tool | `system/intellivision/rom/` | `sp0256-012.bin` + `sp0256-al2.bin` (2,048 bytes each) — included speech-chip data; EXEC/GROM are separate |
| CPCDOS | `system/cpc/rom/` | `CPCDOS.ROM` — included |
| CPC M4 | `system/cpc/rom/` | `M4ROM.ROM`; `M4FIRM.BIN` / `ESPFIRM.BIN` are separate firmware resources, not CPC system ROMs |
| Spectrum Interface 1 | Model's Spectrum ROM folder | `IF1-2.ROM` (e.g. `system/spectrum128k/rom/`) |
| TI-99 Extended BASIC | `system/ti99/rom/` | `XBC.BIN` + `XBG.BIN` |
| TI-99 Editor/Assembler | `system/ti99/rom/` | `EAG.BIN` |
| TI-99 disk / speech | `system/ti99/rom/` | `DISK.BIN` / `SPCHROM.BIN` for the corresponding device |
| Acorn Electron expansions | `system/electron/rom/` | `acp_dfs_2_20.rom`, `pres_ap2_v1_23.rom`, `plus3_adfs.rom`, according to enabled hardware |
| SNES DSP-1 / DSP-1B | `system/snes/rom/` | `DSP1 (World) (Enhancement Chip).bin` / `DSP1 B (World) (Enhancement Chip).bin`; current core has compatibility HLE if absent |
| SNES Satellaview | `system/snes/rom/` | `BS-X.bin` |

## Important notes

- **Cloanto:** encrypted Amiga ROMs also need your own **`rom.key` in `system/amiga/rom/`**, beside the ROMs. Raw ROMs do not need a key. Existing `kick*.rom` filenames have priority over their official Cloanto aliases.
- All Amiga models share **`system/amiga/rom/`**, even though games and states use `amiga500`, `amiga600` and `amiga1200` folders.
- Original CPC/Plus and Spectrum system firmware, Turbo Spectrum firmware and NGP HLE are supplied where approved; third-party extensions may still need files. For the exact included/not-bundled status, see **ROM_SETUP_EN.txt**.
- The current PC VGA implementation also loads the **IBM EGA ROM**. Install all three files in the PC row, even when using VGA.
- For image sizes, alternative revisions, installation steps and errors, see **ROM_SETUP_EN.txt**. This list describes JEMU's current filename conventions; it does not imply every historical ROM in the archive is required.
