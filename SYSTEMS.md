# Emulated systems

JEMU 2.0 provides computer, console and handheld emulation through a common Java application. The default machine is **Amstrad CPC 6128 Plus**.

**Registry snapshot: 13 December 2026.** There are **150 registered profiles**, of which **108 are visible in the standard system menu**, across **31 manufacturer/platform groups**. Profiles include RAM, drive-count, region and presentation variants; these numbers are **not counts of distinct physical machines**. The entries use 66 registered implementation classes.

All entries below describe the current project implementation. A selectable machine or an implemented device is not a guarantee of complete compatibility, cycle accuracy or full peripheral support. Explicit development and preview limitations are retained.

## Find a system

- [Acorn](#acorn)
- [Amstrad](#amstrad)
- [Apple](#apple)
- [Atari](#atari)
- [Camputers](#camputers)
- [Commodore](#commodore)
- [Dick Smith](#dick-smith)
- [Dragon Data Ltd.](#dragon-data-ltd)
- [Enterprise](#enterprise)
- [ICE Felix](#ice-felix)
- [Jupiter Cantab](#jupiter-cantab)
- [Mattel](#mattel)
- [Memotech](#memotech)
- [MGT](#mgt)
- [MSX](#msx)
- [NDR](#ndr)
- [Nintendo](#nintendo)
- [Oric](#oric)
- [Osborne](#osborne)
- [Patisonic](#patisonic)
- [PC](#pc)
- [Radio-Shack](#radio-shack)
- [Robotron](#robotron)
- [Sega](#sega)
- [Sharp](#sharp)
- [Sinclair](#sinclair)
- [SNK](#snk)
- [Sorin Cismas](#sorin-cismas)
- [Tatung](#tatung)
- [Texas Instruments](#texas-instruments)
- [Thomson](#thomson)

## Before starting

- Select a machine from **Computer**. Model-dependent hardware settings are under **Extras**.
- Keep `JEMU.jar` and `system/` together. Firmware is loaded externally; games, boot disks and HDD images are separate.
- Use the [ROM quick list](ROM_LIST_EN.md), [installation guide](ROM_SETUP_EN.txt) and the per-system guides linked below.
- Where startup reports a missing/unreadable ROM, the display gives installation information. Install the matching files, then select the system again. Some older machine loaders still have their own error paths.
- The current Neo Geo Pocket integration needs a native library; the public package supplies Windows x86-64. The existence of Java sources does not remove that platform requirement.

## Reading the list

Each manufacturer section groups profiles by implementation. **Menu models** are visible selections. **Additional registered profiles** are hidden/legacy variants; their identifiers are documented for completeness and should not be assumed to have separate menu entries. CPU, memory and peripheral options may also be available within a model without a separate profile.

## Acorn

### A3000

ARM2 with MEMC, IOC and VIDC; keyboard/mouse, framebuffer, sound and floppy-controller paths.

| Menu model | Profile ID |
|---|---|
| A3000 | `ARCHIMEDES` |

**Implementation notes:** Experimental. The project documents native RISC OS Supervisor/Desktop startup. ADFS floppy images are supported; large hard-disk ADF images are not interchangeable with floppy ADFs.

[ROM installation](system/archimedes/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/archimedes/Archimedes.java)

### Risc PC 700 (RISC OS 3.71)

ARM710, MMU/CP15, IOMD and VIDC20; 32 MiB DRAM and 2 MiB VRAM; IDE, ATAPI and floppy paths.

| Menu model | Profile ID |
|---|---|
| Risc PC 700 (RISC OS 3.71) | `RISCPC` |

**Implementation notes:** Preview. RISC OS 3.71 Desktop startup is documented. Disk changes use persistent working copies. Audible system sound is not yet implemented.

[ROM installation](system/riscpc/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/riscpc/RiscPC.java)

### BBC Model B

BBC Model B core with 6502 CPU, video, keyboard, sound and disk support.

| Menu model | Profile ID |
|---|---|
| BBC Model B | `BBC-B` |

**Implementation notes:** BBC system software and media must match this model; this entry does not imply Master-series support.

[ROM installation](system/bbc/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/bbc/BBC.java)

### Atom

1 MHz 6502 with the MC6847 text/semigraphics and eight bitmap modes, 8255 keyboard/cassette interface, one-bit speaker, 6522 VIA and an optional 8271 disc pack. Native ATM programs, BASIC listings, UEF/CSW/WAV cassette playback and SSD disks are supported.

| Model | Profile |
|---|---|
| Atom | `ATOM` |

**Options:** RAM configurations, colour board, two disc-pack drives, cassette transport and printer output. [Controls, loading and tested scope](system/atom/README.md).

**Limits:** No AtoMMC/RAMROM/Econet, cassette recording or full-machine savestates. Original system ROMs and games are not bundled. Arbitrary copy-protected software is not exhaustively verified.

### Electron

Acorn Electron core with 6502 CPU, ULA-based display and keyboard/audio paths.

| Menu model | Profile ID |
|---|---|
| Electron | `ELECTRON` |

**Implementation notes:** Separate machine from the BBC Micro; Electron ROMs and software are required.

[ROM installation](system/electron/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/electron/Electron.java)

## Amstrad

### NC100 / NC200

Portable Z80 computers with banked memory, native LCD output, original firmware/BBC BASIC,
two-channel sound, RTC and persistent battery RAM. PCMCIA SRAM cards up to 1 MB are supported;
NC200 adds raw 720 KB floppy images. Official SymbOS NC card images are bundled with permission.
Serial mouse input and pixel-rendered F1-F4 controls are available. Peripheral compatibility
remains under development.

| Menu model | Profile ID |
|---|---|
| NC 100 Notepad | `NC100` |
| NC 200 Notebook | `NC200` |

[Guide](AMSTRAD_NC_EN.md)

### 464 Plus / 6128 Plus / GX4000

Z80-based CPC hardware with CRTC/Gate Array display, AY sound, keyboard, cassette and floppy paths; Plus/GX4000 profiles add ASIC graphics and cartridge support.

| Menu model | Profile ID |
|---|---|
| 464 Plus | `464PLUS` |
| 6128 Plus | `6128PLUS` |
| GX4000 | `GX4000` |

**Additional registered profiles:** 464 Plus (128K expansion) (`464PLUS128`); GX4000 (128K expansion) (`GX4000128`).


**Implementation notes:** The default profile is 6128PLUS. Model variants cover CRTC selection, DDI-1 and selected RAM expansions. Additional hardware options are summarized below.

[ROM installation](system/cpc/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/cpc/CPCPlus.java)

### CPC 464 / CPC 6128 / CPC 664

Z80-based CPC hardware with CRTC/Gate Array display, AY sound, keyboard, cassette and floppy paths; Plus/GX4000 profiles add ASIC graphics and cartridge support.

| Menu model | Profile ID |
|---|---|
| CPC 464 | `CPC464` |
| CPC 6128 | `CPC6128` |
| CPC 664 | `CPC664` |

**Additional registered profiles:** CPC 464 (CRTC 0) (`CPC464CRTC0`); CPC 464 (DDI-1) (`CPC464A`); CPC 464 (DDI-1, CRTC 0) (`CPC464ACRTC0`); CPC 6128 (CRTC 0) (`CPC6128CRTC0`); CPC 664 (CRTC 0) (`CPC664CRTC0`).


**Implementation notes:** The default profile is 6128PLUS. Model variants cover CRTC selection, DDI-1 and selected RAM expansions. Additional hardware options are summarized below.

[ROM installation](system/cpc/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/cpc/CPC.java)

### PCW 8256 / PCW 8512 / PCW 9512

Z80-based PCW/Joyce with banked memory, monochrome display, keyboard, bootstrap and floppy-controller paths.

| Menu model | Profile ID |
|---|---|
| PCW 8256 | `PCW8256` |
| PCW 8512 | `PCW8512` |
| PCW 9512 | `PCW9512` |

**Implementation notes:** Requires a bootable system disk as well as applicable controller resources. Optional PCW Plus colour video and DK’Tronics AY/joystick are available.

[ROM installation](system/pcw/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/pcw/PCW.java)

### PCW 16

PcW16/Anne core with Z80, banked DRAM/flash, roller-RAM display, keyboard, beeper, RTC and floppy-controller paths.

| Menu model | Profile ID |
|---|---|
| PCW 16 | `PCW16` |

**Implementation notes:** A distinct machine from the earlier PCW range. Requires its own flash/system firmware; compatibility is still under development.

[ROM installation](system/pcw16/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/pcw16/PCW16.java)

## Apple

### IIe

Apple IIe CPU, memory, display, keyboard and Disk II paths.

| Menu model | Profile ID |
|---|---|
| IIe | `IIE` |

**Additional registered profiles:** IIe + Drive II (`IIEDRIVE`).


**Implementation notes:** The additional Drive II configuration is a registered non-menu profile. Apple IIe and Apple IIGS are separate implementations.

[ROM installation](system/iie/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/iie/AppleIIe.java)

### II GS

Separate Apple IIGS implementation with its own CPU, display, sound and storage devices.

| Menu model | Profile ID |
|---|---|
| II GS | `IIGS` |

**Implementation notes:** Selectable in the current registry, despite an older inactive-section comment in the source. Full software compatibility is not established by registration.

[ROM installation](system/iigs/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/iigs/AppleIIGS.java)

## Atari

### Lynx I (development)

Java handheld core with 65SC02, Mikey/Suzy devices, cartridge loading, display and sound paths.

| Menu model | Profile ID |
|---|---|
| Lynx I (development) | `ATARILYNX` |

**Implementation notes:** Explicitly marked development in the menu. Distinct from the Camputers Lynx computers.

[ROM installation](system/atarilynx/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/atarilynx/AtariLynx.java)

### Jaguar (development)

In-process Java Jaguar hardware core; 68000, GPU/DSP, video/object/blitter and audio paths. Cartridge and GameDrive options are exposed.

| Menu model | Profile ID |
|---|---|
| Jaguar (development) | `JAGUAR` |

**Implementation notes:** Development. Compatibility and host performance vary by game. The active frontend uses the Java implementation, rather than requiring the old Windows helper executable.

[ROM installation](system/jaguar/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/jaguar/Jaguar.java)

### 2600

Atari VCS/2600 CPU, TIA video/audio, RIOT and cartridge paths.

| Menu model | Profile ID |
|---|---|
| 2600 | `ATARI2600` |

**Implementation notes:** Cartridge compatibility depends on supported mapper/bankswitch behaviour.

[ROM installation](system/atari2600/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/atari2600/Atari2600.java)

### 800XL

Atari 800XL implementation with CPU, ANTIC/GTIA display, POKEY sound and peripheral paths.

| Menu model | Profile ID |
|---|---|
| 800XL | `AXL` |

**Implementation notes:** This profile identifies the 800XL; it is not a blanket claim of support for every Atari 8-bit model.

[ROM installation](system/axl/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/axl/Atari800XL.java)

### ST

Atari ST with 68000, ST video, YM/AY-family sound and floppy support.

| Menu model | Profile ID |
|---|---|
| ST | `AST` |

**Implementation notes:** Uses an external TOS image. The reviewed EmuTOS replacement is included in the public package; it does not guarantee compatibility with all TOS-specific software.

[ROM installation](system/atari_st/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/atari_st/AtariST.java)

## Camputers

### Lynx 48K / Lynx 96K / Lynx 128K

Camputers Lynx 48K/96K and a distinct 128K architecture; Z80, banked memory, colour display, keyboard, audio and storage paths.

| Menu model | Profile ID |
|---|---|
| Lynx 48K | `LYNX48` |
| Lynx 96K | `LYNX96` |
| Lynx 128K | `LYNX128` |

**Implementation notes:** The 128K profile has its own architecture/timing. Optional video-snow behaviour is exposed. These are computers, not the Atari handheld.

[ROM installation](system/lynx/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/lynx/Lynx.java)

## Commodore

### 128D

Commodore 128D with C128/C64 memory and CPU modes, VIC/VDC display paths, sound and drive support.

| Menu model | Profile ID |
|---|---|
| 128D | `C128D` |

**Additional registered profiles:** 128D (80) (`C128D80`).


**Implementation notes:** A separate 80-column profile is registered. Firmware includes more than the C64 ROM set.

[ROM installation](system/c128/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/c128/C128D.java)

### 64 / SX64

Commodore C64 and SX-64 profiles with 6510-family CPU, VIC-II, SID, CIA and drive paths.

| Menu model | Profile ID |
|---|---|
| 64 | `C64` |
| SX64 | `SX64` |

**Implementation notes:** SX-64 selects its own KERNAL. Original Commodore system and drive ROMs must be installed separately in the public release.

[ROM installation](system/c64/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/c64/C64.java)

### Amiga 500

Shared Amiga hardware tree with model-specific CPU/chipset profiles, Copper/Blitter, Paula audio, floppy/HDD support, host-folder access and save states.

| Menu model | Profile ID |
|---|---|
| Amiga 500 | `AMIGA` |

**Additional registered profiles:** Amiga 500 (2 FDD) (`AMIGA2`); Amiga 500 (4 FDD) (`AMIGA4`).


**Implementation notes:** A500/A600 use 68000 profiles; A1200 offers 68020 plus development 68030/68040 options. Optional acceleration is host-dependent. See the Amiga notes below.

[ROM installation](system/amiga/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/amiga/Amiga500.java)

### Amiga 600

Shared Amiga hardware tree with model-specific CPU/chipset profiles, Copper/Blitter, Paula audio, floppy/HDD support, host-folder access and save states.

| Menu model | Profile ID |
|---|---|
| Amiga 600 | `AMIGA600` |

**Additional registered profiles:** Amiga 600 (2 FDD) (`AMIGA600TWO`); Amiga 600 (4 FDD) (`AMIGA600FOUR`).


**Implementation notes:** A500/A600 use 68000 profiles; A1200 offers 68020 plus development 68030/68040 options. Optional acceleration is host-dependent. See the Amiga notes below.

[ROM installation](system/amiga/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/amiga/Amiga600.java)

### Amiga 1200

Shared Amiga hardware tree with model-specific CPU/chipset profiles, Copper/Blitter, Paula audio, floppy/HDD support, host-folder access and save states.

| Menu model | Profile ID |
|---|---|
| Amiga 1200 | `AMIGA1200` |

**Additional registered profiles:** Amiga 1200 (2 FDD) (`AMIGA1200TWO`); Amiga 1200 (4 FDD) (`AMIGA1200FOUR`).


**Implementation notes:** A500/A600 use 68000 profiles; A1200 offers 68020 plus development 68030/68040 options. Optional acceleration is host-dependent. See the Amiga notes below.

[ROM installation](system/amiga/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/amiga/Amiga1200.java)

### Amiga 1200 - 68040 (legacy profile)

Shared Amiga hardware tree with model-specific CPU/chipset profiles, Copper/Blitter, Paula audio, floppy/HDD support, host-folder access and save states.

| Menu model | Profile ID |
|---|---|

**Additional registered profiles:** Amiga 1200 - 68040 (legacy profile) (`AMIGA1200040`).


**Implementation notes:** A500/A600 use 68000 profiles; A1200 offers 68020 plus development 68030/68040 options. Optional acceleration is host-dependent. See the Amiga notes below.

[ROM installation](system/amiga/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/amiga/Amiga1200_040.java)

### C16 / Plus 4

Commodore C16 and Plus/4 with TED-based display/sound and their model-specific memory/firmware.

| Menu model | Profile ID |
|---|---|
| C16 | `C16` |
| Plus 4 | `PLUS4` |

**Implementation notes:** C16 and Plus/4 are distinct profiles, not VIC-II/SID-based C64 variants.

[ROM installation](system/plus4/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/plus4/Plus4.java)

### PET

Commodore PET with 6502, text display, keyboard and peripheral paths.

| Menu model | Profile ID |
|---|---|
| PET | `PETV232K` |

**Additional registered profiles:** PET V2 16k (`PETV216K`); PET V2 8k (`PETV28K`); PET V4 32k (`PETV432K`).


**Implementation notes:** Registered profiles cover V2 8/16/32K and V4 32K; only the V2 32K entry is visible by default.

[ROM installation](system/pet/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/pet/PET.java)

### VIC-20

Commodore VIC-20 with 6502, VIC display/sound and peripheral paths.

| Menu model | Profile ID |
|---|---|
| VIC-20 | `VIC20` |

**Additional registered profiles:** VIC-20 16k (`VIC20E16K`); VIC-20 24k (`VIC20E24K`); VIC-20 32k (`VIC20E32K`); VIC-20 35k (`VIC20E35K`); VIC-20 3k (`VIC20E3K`); VIC-20 8k (`VIC20E8K`).


**Implementation notes:** Expansion profiles specify added RAM (3, 8, 16, 24, 32 or 35K), not the total address space.

[ROM installation](system/vic20/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/vic20/VIC20.java)

### CBM-II

| Model | Profile |
|---|---|
| CBM 610 (128K) | `CBM610` |
| CBM 620 (256K) | `CBM620` |
| CBM 710 (128K) | `CBM710` |
| CBM 720 (256K) | `CBM720` |
| CBM 510 / P500 | `P500` |

6509 banked CPU, original BASIC/KERNAL, keyboard, TPI/CIA, SID and selectable Low-Level IEEE drive emulation / Direct IEEE file service. CRTC 80-column low/high-profile models and PAL P500 VIC-II graphics. D64/D80/D82 and PRG loading; persistent image writes. See [CBM-II guide and limitations](CBM2_EN.md).

## Dick Smith

### VZ-200 / VZ-300

Dick Smith/VTech VZ-200 and VZ-300 with Z80, video, keyboard, sound and optional floppy-controller profiles.

| Menu model | Profile ID |
|---|---|
| VZ-200 | `VZ200` |
| VZ-300 | `VZ300` |

**Additional registered profiles:** VZ-200 + FDC (`VZ200FDC`); VZ-300 + FDC (`VZ300FDC`).


**Implementation notes:** Video-snow behaviour can be selected in Extras. FDC variants are registered but not shown as separate default menu items.

[ROM installation](system/vz/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/vz/VZ.java)

## Dragon Data Ltd.

### Dragon 32 / Dragon 64

Dragon 32 and Dragon 64 with MC6809, MC6847-compatible video, PIAs, keyboard and sound. Dragon 64 adds ROM selection and RAM mapping.

| Menu model | Profile ID |
|---|---|
| Dragon 32 | `DRAGON32` |
| Dragon 64 | `DRAGON64` |

**Implementation notes:** Missing/invalid firmware now produces installation help. Both models were tested to BASIC OK with privately supplied ROMs. Dragon 64 accepts split banks or a combined image.

[ROM installation](system/dragon/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/dragon/Dragon.java)

## Enterprise

### Enterprise

Enterprise 64/128 with Z80, NICK video, DAVE memory/sound/keyboard and FDC profiles.

| Menu model | Profile ID |
|---|---|
| Enterprise | `EP128` |

**Additional registered profiles:** Enterprise 64 (`EP64`); Enterprise 64 (FDC) (`EP64FDC`); Enterprise 128 (FDC) (`EP128FDC`).


**Implementation notes:** RAM options extend from 64K to 4 MiB; drive count is configurable. The standard visible entry is EP128.

[ROM installation](system/enterprise/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/enterprise/Enterprise.java)

## ICE Felix

### HC-85

ICE Felix HC-85 Romanian computer with Z80 and Spectrum-compatible display/input architecture.

| Menu model | Profile ID |
|---|---|
| HC-85 | `HC85` |

**Implementation notes:** Requires the HC-85 firmware; its menu entry is separate from Sinclair Spectrum.

[ROM installation](system/hc85/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/hc85/HC85.java)

## Jupiter Cantab

### Jupiter Ace

Jupiter Ace with Z80, Forth, programmable character display, beeper, TAP cassette and ACE snapshot paths.

| Menu model | Profile ID |
|---|---|
| Jupiter Ace | `ACE` |

**Implementation notes:** Selectable 3/19/35/51K RAM. Boots to a cursor, not a BASIC banner. No tape recording, disk interface or external AY yet.

[ROM installation](system/ace/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/ace/Ace.java)

## Mattel

### Aquarius

Mattel Aquarius with Z80, character/graphics display, keyboard and sound/peripheral paths.

| Menu model | Profile ID |
|---|---|
| Aquarius | `AQUARIUS` |

**Implementation notes:** A home-computer profile, separate from Mattel Intellivision.

[ROM installation](system/aquarius/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/aquarius/Aquarius.java)

### Intellivision

Mattel Intellivision console with its CPU, STIC graphics, sound/controller and cartridge paths; Intellivoice component support.

| Menu model | Profile ID |
|---|---|
| Intellivision | `INTELLIVISION` |

**Implementation notes:** Optional speech resources have separate firmware requirements. Cartridge compatibility is not uniform.

[ROM installation](system/intellivision/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/intellivision/Intellivision.java)

## Memotech

### MTX500 (32 KB) / MTX512 (64 KB)

Memotech MTX500/512 with Z80, banked RAM, TMS9929A video, CTC, SN76489A audio and cassette playback.

| Menu model | Profile ID |
|---|---|
| MTX500 (32 KB) | `MTX500` |
| MTX512 (64 KB) | `MTX512` |

**Implementation notes:** 32K/64K model RAM; original-ROM MTX tape loading. No SDX/FDX disk system, HRX/80-column display or tape recording yet.

[ROM installation](system/mtx/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/mtx/MTX.java)

## MGT

### SAM Coupé

SAM Coupé with Z80B, banked memory, four ASIC screen modes, SAA1099 sound and floppy-controller paths; optional VoiceBox speech.

| Menu model | Profile ID |
|---|---|
| SAM Coupé | `SAMCOUPE` |

**Implementation notes:** The system ROM is included under its documented permission. Speech needs its own optional SP0256-AL2 resource. Older source-header comments predate the implemented sound/floppy paths.

[ROM installation](system/samcoupe/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/samcoupe/SamCoupe.java)

## MSX

### MSX 1

MSX1 implementation with Z80, TMS9918-family display, PSG and cartridge/peripheral paths.

| Menu model | Profile ID |
|---|---|
| MSX 1 | `MSX` |

**Implementation notes:** MSX is a platform profile rather than a claim of emulating every manufacturer’s motherboard.

[ROM installation](system/msx/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/msx/MSX.java)

### MSX 2 (512K mapper) / MSX 2+ (512K mapper)

MSX2/MSX2+ implementations with expanded video and banked mapper memory.

| Menu model | Profile ID |
|---|---|
| MSX 2 (512K mapper) | `MSX2` |
| MSX 2+ (512K mapper) | `MSX2P` |

**Additional registered profiles:** MSX 2 (128K mapper) (`MSX2128`); MSX 2 (256K mapper) (`MSX2256`); MSX 2 (1MB mapper) (`MSX21M`); MSX 2 (2MB mapper) (`MSX22M`); MSX 2 (4MB mapper) (`MSX24M`).


**Implementation notes:** Registered mapper sizes are 128K, 256K, 512K, 1, 2 and 4 MiB; the visible MSX2 and MSX2+ entries use 512K mapper profiles.

[ROM installation](system/msx2/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/msx2/MSX2.java)

## NDR

### NDR-Klein-Computer (Z80 / GDP64K)

Z80 at 4 MHz, 32 KB ROM + 32 KB RAM, GDP64K four-page 512 x 256 monochrome graphics, KEY keyboard, CAS cassette stream, IOE, CENT and optional AY SOUND. Original Grundprogramm, BASIC, GOSI and assembler/debugger ROMs are included externally.

| Menu model | Profile ID |
|---|---|
| NDR-Klein-Computer (Z80 / GDP64K) | `NKCZ80` |

**Implementation notes:** Initial Z80 configuration; GDP/serial timing is approximate. No 68000, floppy/BANKBOOT or light pen. New Pong, graphics and sound tests are included.

[NKC guide](NKC_EN.md) · [Screenshots](screenshots/nkc/README.md) · [Machine source](src/jemu/system/nkc/NKC.java)

## Nintendo

### Famicom Disk-System / NES (PAL) / NES (USA)

NES/Famicom CPU, PPU, audio, cartridge and disk-system paths.

| Menu model | Profile ID |
|---|---|
| Famicom Disk-System | `FAMICOM` |
| NES (PAL) | `NESPAL` |
| NES (USA) | `NESNTSC` |

**Implementation notes:** NES PAL/NTSC, Famicom Disk System and Sharp Twin-Famicom entries share this implementation. Disk-system firmware is separate from cartridge media.

[ROM installation](system/nes/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/nes/NES.java)

### Gameboy Advance / Gameboy Advance (HD)

Game Boy Advance core with CPU, graphics, audio, input and cartridge paths.

| Menu model | Profile ID |
|---|---|
| Gameboy Advance | `GBASM` |
| Gameboy Advance (HD) | `GBA` |

**Implementation notes:** Two visible presentation profiles are registered: GBASM (normal) and GBA (HD). They are not two different physical handheld generations.

[ROM installation](system/gba/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/gba/GBA.java)

### Gameboy Classic / Gameboy Color / Gameboy Super

Shared Game Boy-family implementation with Classic, Color and Super Game Boy profiles.

| Menu model | Profile ID |
|---|---|
| Gameboy Classic | `GB` |
| Gameboy Color | `GBC` |
| Gameboy Super | `SGB` |

**Implementation notes:** Profile selection changes the emulated mode. Super Game Boy here denotes the available JEMU profile, not a claim that the entire SNES host is emulated around it.

[ROM installation](system/gb/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/gbc/GBC.java)

### Super Nintendo / Super Nintendo (Lo-Res)

Super Nintendo core with CPU, PPU, sound and cartridge paths.

| Menu model | Profile ID |
|---|---|
| Super Nintendo | `SNESNTSC` |
| Super Nintendo (Lo-Res) | `SNESNTSCLOW` |

**Additional registered profiles:** SNES (PAL) (`SNESPAL`); SNES (PAL)(Lo-Res) (`SNESPALLOW`).


**Implementation notes:** NTSC/PAL and low-resolution output profiles are registered. Extra-chip and title compatibility must be assessed individually.

[ROM installation](system/snes/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/snes/SNES.java)

### N64

Nintendo 64 core with CPU, graphics/audio, controller and cartridge paths.

| Menu model | Profile ID |
|---|---|
| N64 | `N64` |

**Implementation notes:** Experimental; do not infer general commercial-game compatibility from the presence of the menu entry.

[ROM installation](system/n64/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/n64/N64.java)

## Oric

### Oric Atmos / Oric-1 (BASIC 1.0)

Oric-1 and Atmos with 6502-family CPU, ULA display, AY sound and peripheral paths.

| Menu model | Profile ID |
|---|---|
| Oric Atmos | `ORIC` |
| Oric-1 (BASIC 1.0) | `ORIC1` |

**Implementation notes:** Oric-1 selects BASIC 1.0; Atmos uses its own firmware.

[ROM installation](system/oric/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/oric/Oric.java)

## Osborne

| Profile | Model | Implementation |
|---|---|---|
| `OSBORNE1` | Osborne 1 | Original 52×24 text, Z80, ROM/RAM banking, video attributes/scrolling, keyboard, speaker, two FM/MFM floppy drives, PIA/ACIA registers. CP/M boots from disk. |

CP/M 2.2, Microsoft BASIC execution and SAVE/LOAD, WordStar main menu and SuperCalc startup have been tested. External IEEE/serial hardware and flux-level protection are not fully emulated. See the [guide](OSBORNE_EN.md).

## Patisonic

### Aleste 520 EX

Patisonic Aleste 520 EX implementation with its machine-specific memory, display, sound and peripheral paths.

| Menu model | Profile ID |
|---|---|
| Aleste 520 EX | `A520EX` |

**Implementation notes:** Uses its own firmware set; do not substitute a normal CPC ROM set.

[ROM installation](system/a520ex/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/a520ex/Aleste520EX.java)

## PC

### 386DX / OPTi 495 preview

`PC38633`: 386DX/33 with an external 387, AMI BIOS and basic OPTi 495 board
configuration. Shares the PC device cores, with model-specific CPU features,
AMI CMOS and keyboard-controller A20 handling. Original firmware is external.
See [PC386_EN.md](PC386_EN.md) for tested operation and preview limitations.


### 486 (SiS 496)

486 PC with SiS 496 platform, BIOS, EGA/VGA/S3 video paths, disk controllers, PIT/PIC/DMA and Sound Blaster/InterWave options.

| Menu model | Profile ID |
|---|---|
| 486 (SiS 496) | `PC48633` |

**Additional registered profiles:** 486SX/20 (SiS 496) (`PC48620`); 486DX/25 (SiS 496) (`PC48625`); 486DX/40 (SiS 496) (`PC48640`); 486DX2/50 (SiS 496) (`PC48650`); 486DX2/66 (SiS 496) (`PC48666`).


**Implementation notes:** CPU clock, hardware and performance options are configurable. DOS/Windows software requires suitable boot media, BIOS and video BIOS. VESA support depends on configuration and implementation.

[ROM installation](system/pc486/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/pc486/PC486.java)

## Radio-Shack

### TRS-80

Radio Shack TRS-80 implementation with Z80, monochrome display, keyboard and storage paths.

| Menu model | Profile ID |
|---|---|
| TRS-80 | `TRS80` |

**Implementation notes:** This is the registered TRS-80 profile, not an umbrella for all machines sold under the TRS-80 name.

[ROM installation](system/trs80/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/trs80/TRS80.java)

### Color Computer 1 / Color Computer 2 / Color Computer 3

Tandy Color Computer 1/2/3 with MC6809, MC6847/GIME display, PIAs, DAC audio, cassette and floppy paths.

| Menu model | Profile ID |
|---|---|
| Color Computer 1 | `COCO1` |
| Color Computer 2 | `COCO2` |
| Color Computer 3 | `COCO3` |

**Implementation notes:** CoCo 3 has its own enhanced video/memory paths. Disk BASIC is an additional ROM resource.

[ROM installation](system/coco/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/coco/Coco.java)

## Robotron

### Z9001 / KC 85/1 / KC 87

Robotron Z9001, KC 85/1 and KC 87 with U880/Z80-family CPU, character display, keyboard and peripheral paths.

| Menu model | Profile ID |
|---|---|
| Z9001 | `Z9001` |
| KC 85/1 | `KC85_1` |
| KC 87 | `KC87` |

**Implementation notes:** KC 85/1 belongs to the Z9001 family; this does not add the unrelated modular KC 85/2–5 family.

[ROM installation](system/z9001/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/z9001/Z9001.java)

### KC A5105 (BIC)

Robotron A5105/BIC with U880/Z80-family CPU, graphics controller, keyboard, sound and floppy/peripheral paths.

| Menu model | Profile ID |
|---|---|
| KC A5105 (BIC) | `A5105` |

**Implementation notes:** A separate implementation from Z9001/KC 87, with its own firmware and disk requirements.

[ROM installation](system/a5105/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/a5105/A5105.java)

## Sega

### Game Gear / Master System (PAL) / Master System (USA)

Sega Master System and Game Gear with Z80, VDP, sound, controller and cartridge paths.

| Menu model | Profile ID |
|---|---|
| Game Gear | `SEGAGEAR` |
| Master System (PAL) | `SEGAMASTER` |
| Master System (USA) | `SEGAMASTERNTSC` |

**Implementation notes:** Master System has PAL/USA entries; Game Gear uses the handheld configuration.

[ROM installation](system/sega/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/sega/SMS.java)

### Genesis / Mega-Drive / Genesis / Mega-Drive (NTSC) / Genesis / Mega-Drive (PAL)

Sega Genesis/Mega Drive with 68000, Z80, VDP, sound, controllers and cartridge paths.

| Menu model | Profile ID |
|---|---|
| Genesis / Mega-Drive | `GENESIS` |
| Genesis / Mega-Drive (NTSC) | `GENESISNTSC` |
| Genesis / Mega-Drive (PAL) | `GENESISPAL` |

**Implementation notes:** Automatic/default, NTSC and PAL profiles are registered. This list does not imply Sega CD or 32X support.

[ROM installation](system/genesis/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/genesis/Genesis.java)

### SG-1000

Sega SG-1000 with Z80, TMS9918-family video, SN76489-family sound and cartridges.

| Menu model | Profile ID |
|---|---|
| SG-1000 | `SG1000` |

**Implementation notes:** Separate from the later Master System VDP profile.

[ROM installation](system/sg1000/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/sg1000/SG1000.java)

## Sharp

### MZ-700 / MZ-800

Original monitor boot, Z80, keyboard, cassette transport and sound; MZ-800 includes the initial GDG and floppy implementation. BASIC is loaded from cassette, not installed as a replacement boot ROM. Original firmware is installed separately.

| Menu model | Profile ID |
|---|---|
| MZ-700 | `MZ700` |
| MZ-800 | `MZ800` |

**Implementation notes:** Initial compatibility; QuickDisk is not implemented and broader MZ-800 graphics/floppy compatibility remains under development.

[Sharp guide](SHARP_MZ_EN.md) · [MZ-700 screenshots](screenshots/mz700/README.md) · [MZ-800 screenshots](screenshots/mz800/README.md) · [Machine source](src/jemu/system/mz/MZ.java)

### Twin-Famicom

NES/Famicom CPU, PPU, audio, cartridge and disk-system paths.

| Menu model | Profile ID |
|---|---|
| Twin-Famicom | `SHARPFAMICOM` |

**Implementation notes:** NES PAL/NTSC, Famicom Disk System and Sharp Twin-Famicom entries share this implementation. Disk-system firmware is separate from cartridge media.

[ROM installation](system/nes/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/nes/NES.java)

## Sinclair

### ZX Spectrum 128K / ZX Spectrum +3

ZX Spectrum 128K and +3 with banked memory, ULA video, AY sound and model-specific peripheral paths.

| Menu model | Profile ID |
|---|---|
| ZX Spectrum 128K | `SPECTRUM128` |
| ZX Spectrum +3 | `SPECTRUM128+3` |

**Implementation notes:** +3 requires its matching firmware and disk configuration. The visible registry does not contain a separate +2 menu entry.

[ROM installation](system/spectrum128k/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/spectrum128k/Spectrum128k.java)

### ZX Spectrum Next

ZX Spectrum Next with Z80N, NextReg/MMU, ULA, Layer 2, tilemap/sprites, Copper/DMA, SD and expanded PSG/DAC audio.

| Menu model | Profile ID |
|---|---|
| ZX Spectrum Next | `SPECTRUMNEXT` |

**Implementation notes:** Initial implementation. Direct NEX loading and directory-backed esxDOS are supported; full Next compatibility is not claimed. Firmware/SD boot uses separate resources.

[ROM installation](system/next/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/next/SpectrumNext.java)

### ZX Spectrum 48K

ZX Spectrum 48K with Z80, ULA video, keyboard, beeper and software-loading paths.

| Menu model | Profile ID |
|---|---|
| ZX Spectrum 48K | `SPECTRUM48` |

**Implementation notes:** Separate from the 128K/+3 and Next implementations.

[ROM installation](system/spectrum/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/spectrum/Spectrum.java)

### ZX80 / ZX81

Sinclair ZX80/ZX81 profiles with Z80, monochrome character display, keyboard and software-loading paths.

| Menu model | Profile ID |
|---|---|
| ZX80 | `ZX80` |
| ZX81 | `ZX81` |

**Implementation notes:** The public release supplies the reviewed Open80/Open81 firmware replacements; original-ROM-specific behaviour can differ.

[ROM installation](system/zx/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/zx/ZX.java)

## SNK

### Neo Geo Pocket / Neo Geo Pocket Color

Neo Geo Pocket and Pocket Color frontend using the NgpCraft core through JNI; cartridge, input, video and audio paths.

| Menu model | Profile ID |
|---|---|
| Neo Geo Pocket | `NGP` |
| Neo Geo Pocket Color | `NGPC` |

**Implementation notes:** The supplied native library targets Windows x86-64. Other hosts need a compatible native build. External original BIOS files or the supplied HLE fallback can be used.

[ROM installation](system/ngp/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/ngp/NeoGeoPocket.java)

## Sorin Cismas

### Turbo Spectrum

Sorin CismaÈ™ Turbo Spectrum with Z80 and its machine-specific startup/memory/video behaviour.

| Menu model | Profile ID |
|---|---|
| Turbo Spectrum | `TURBOSPECTRUM` |

**Implementation notes:** The package is named cobra2 for historical reasons; the user-facing machine is Turbo Spectrum, not an ordinary CoBra configuration.

[ROM installation](system/cobra2/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/cobra2/Cobra2.java)

## Tatung

### Einstein TC-01

Tatung Einstein TC-01 with Z80, TMS9129-family video, AY sound, CTC/PIO, WD1770 disk controller, keyboard and joystick paths.

| Menu model | Profile ID |
|---|---|
| Einstein TC-01 | `EINSTEIN` |

**Implementation notes:** Floppy boot, XtalDOS, BBC BASIC and Xtal BASIC are documented. No Einstein 256/V9938, Speculator or additional PIPE-card emulation.

[ROM installation](system/einstein/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/einstein/Einstein.java)

## Texas Instruments

### TI-99/4A / TI-99/4A (F18A) / TI-99/4A (Extended BASIC) / TI-99/4A (Editor/Assembler)

TI-99/4A with TMS9900, CRU, TMS9918-family video and sound/input paths; F18A, Extended BASIC and Editor/Assembler profiles.

| Menu model | Profile ID |
|---|---|
| TI-99/4A | `TI99` |
| TI-99/4A (F18A) | `TI99F18A` |
| TI-99/4A (Extended BASIC) | `TI99XB` |
| TI-99/4A (Editor/Assembler) | `TI99EA` |

**Implementation notes:** The additional profiles have distinct graphics or software/firmware requirements; the base TI-99 ROM set alone may not supply every option.

[ROM installation](system/ti99/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/ti99/TI99.java)

## Thomson

### TO-8

Thomson TO-8 implementation with MC6809, banked memory, colour video, keyboard and storage/peripheral paths.

| Menu model | Profile ID |
|---|---|
| TO-8 | `TO8` |

**Implementation notes:** Use matching TO-8 firmware and software; this entry does not imply every Thomson MO/TO model.

[ROM installation](system/to8/ROM_SETUP_EN.md) · [Machine source](src/jemu/system/to8/TO8.java)

## Configurable hardware highlights

### Amstrad CPC, Plus and GX4000

- Classic CPC models and Plus/GX4000 ASIC/cartridge profiles share the CPC expansion framework.
- Extras exposes M4 directory/raw-SD storage, CPCDOS storage, V9990 display options, SYMBiFACE II mouse/RTC, printer and DigiBlaster/AmDrum options. Availability depends on the selected model and configured resources.
- Optional M4 networking supports IPv4 TCP clients and servers, DNS, and a JEMU UDP extension. See [M4 networking](M4_NETWORK_EN.md) for the API, enablement and tested scope; the M4 web administration interface is not implemented.
- The Plus ASIC provides hardware sprites, enhanced palette and DMA audio facilities. These are emulated hardware features, not a guarantee that every title has been validated.
- The supplied Plus system cartridge starts the normal cartridge software; use F1 / emulated keypad-1 to select BASIC.

### Amstrad PCW

- PCW 8256/8512/9512 provide optional **PCW Plus colour video** and **DK’Tronics AY sound/joystick**.
- PCW Plus is its own expansion implementation; it is not a V9990 compatibility mode.
- PcW16 is a separate architecture and has separate firmware requirements.

### Amiga

- A500, A600 and A1200 use the shared `jemu.system.amiga` hardware tree. Older `a500`/`a1200` source directories are not additional menu models.
- A1200 CPU selection offers **68020**, **68030 (development; no external FPU)** and **68040 (development; integrated FPU)**. The hidden 68040 profile is retained for legacy configuration compatibility.
- Chip/Slow/Fast RAM and drive-count options are model-dependent. Extended 4/8 MiB Chip RAM configurations overlap the Zorro-II Fast RAM range; JEMU adjusts the available Fast RAM configuration accordingly.
- HOST: provides direct read-only access to a selected host directory through the supplied Amiga-side driver. It does not replace the Amiga boot disk or HDD.
- Kickstart files are shared under `system/amiga/rom/`; A500/A600/A1200 media and state folders remain model-specific. Official encrypted Cloanto ROMs require the matching user-supplied `rom.key`.

### PC 486

- Registered clock profiles cover **20, 25, 33, 40, 50 and 66 MHz**. The normal visible profile is `PC48633`; hardware/clock choices can be configured through the options.
- Video, Sound Blaster and InterWave settings depend on the selected hardware configuration and firmware.
- BIOS, video BIOS and a bootable guest operating system are separate requirements. A matching CPU clock does not imply identical performance or timing to another emulator.

## Complete profile index

<details>
<summary>Show all 137 profile IDs, including hidden variants</summary>

| Manufacturer/platform | Model description | Profile ID | Standard menu |
|---|---|---|---|
| Acorn | A3000 | `ARCHIMEDES` | Yes |
| Acorn | BBC Model B | `BBC-B` | Yes |
| Acorn | Electron | `ELECTRON` | Yes |
| Acorn | Risc PC 700 (RISC OS 3.71) | `RISCPC` | Yes |
| Amstrad | NC 100 Notepad | `NC100` | Yes |
| Amstrad | NC 200 Notebook | `NC200` | Yes |
| Amstrad | 464 Plus | `464PLUS` | Yes |
| Amstrad | 464 Plus (128K expansion) | `464PLUS128` | No — registered variant |
| Amstrad | 6128 Plus | `6128PLUS` | Yes |
| Amstrad | CPC 464 | `CPC464` | Yes |
| Amstrad | CPC 464 (DDI-1) | `CPC464A` | No — registered variant |
| Amstrad | CPC 464 (DDI-1, CRTC 0) | `CPC464ACRTC0` | No — registered variant |
| Amstrad | CPC 464 (CRTC 0) | `CPC464CRTC0` | No — registered variant |
| Amstrad | CPC 6128 | `CPC6128` | Yes |
| Amstrad | CPC 6128 (CRTC 0) | `CPC6128CRTC0` | No — registered variant |
| Amstrad | CPC 664 | `CPC664` | Yes |
| Amstrad | CPC 664 (CRTC 0) | `CPC664CRTC0` | No — registered variant |
| Amstrad | GX4000 | `GX4000` | Yes |
| Amstrad | GX4000 (128K expansion) | `GX4000128` | No — registered variant |
| Amstrad | PCW 16 | `PCW16` | Yes |
| Amstrad | PCW 8256 | `PCW8256` | Yes |
| Amstrad | PCW 8512 | `PCW8512` | Yes |
| Amstrad | PCW 9512 | `PCW9512` | Yes |
| Apple | IIe | `IIE` | Yes |
| Apple | IIe + Drive II | `IIEDRIVE` | No — registered variant |
| Apple | II GS | `IIGS` | Yes |
| Atari | ST | `AST` | Yes |
| Atari | 2600 | `ATARI2600` | Yes |
| Atari | Lynx I (development) | `ATARILYNX` | Yes |
| Atari | 800XL | `AXL` | Yes |
| Atari | Jaguar (development) | `JAGUAR` | Yes |
| Camputers | Lynx 128K | `LYNX128` | Yes |
| Camputers | Lynx 48K | `LYNX48` | Yes |
| Camputers | Lynx 96K | `LYNX96` | Yes |
| Commodore | Amiga 500 | `AMIGA` | Yes |
| Commodore | Amiga 1200 | `AMIGA1200` | Yes |
| Commodore | Amiga 1200 - 68040 (legacy profile) | `AMIGA1200040` | No — registered variant |
| Commodore | Amiga 1200 (4 FDD) | `AMIGA1200FOUR` | No — registered variant |
| Commodore | Amiga 1200 (2 FDD) | `AMIGA1200TWO` | No — registered variant |
| Commodore | Amiga 500 (2 FDD) | `AMIGA2` | No — registered variant |
| Commodore | Amiga 500 (4 FDD) | `AMIGA4` | No — registered variant |
| Commodore | Amiga 600 | `AMIGA600` | Yes |
| Commodore | Amiga 600 (4 FDD) | `AMIGA600FOUR` | No — registered variant |
| Commodore | Amiga 600 (2 FDD) | `AMIGA600TWO` | No — registered variant |
| Commodore | 128D | `C128D` | Yes |
| Commodore | 128D (80) | `C128D80` | No — registered variant |
| Commodore | C16 | `C16` | Yes |
| Commodore | 64 | `C64` | Yes |
| Commodore | PET V2 16k | `PETV216K` | No — registered variant |
| Commodore | PET | `PETV232K` | Yes |
| Commodore | PET V2 8k | `PETV28K` | No — registered variant |
| Commodore | PET V4 32k | `PETV432K` | No — registered variant |
| Commodore | Plus 4 | `PLUS4` | Yes |
| Commodore | SX64 | `SX64` | Yes |
| Commodore | VIC-20 | `VIC20` | Yes |
| Commodore | VIC-20 16k | `VIC20E16K` | No — registered variant |
| Commodore | VIC-20 24k | `VIC20E24K` | No — registered variant |
| Commodore | VIC-20 32k | `VIC20E32K` | No — registered variant |
| Commodore | VIC-20 35k | `VIC20E35K` | No — registered variant |
| Commodore | VIC-20 3k | `VIC20E3K` | No — registered variant |
| Commodore | VIC-20 8k | `VIC20E8K` | No — registered variant |
| Dick Smith | VZ-200 | `VZ200` | Yes |
| Dick Smith | VZ-200 + FDC | `VZ200FDC` | No — registered variant |
| Dick Smith | VZ-300 | `VZ300` | Yes |
| Dick Smith | VZ-300 + FDC | `VZ300FDC` | No — registered variant |
| Dragon Data Ltd. | Dragon 32 | `DRAGON32` | Yes |
| Dragon Data Ltd. | Dragon 64 | `DRAGON64` | Yes |
| Enterprise | Enterprise | `EP128` | Yes |
| Enterprise | Enterprise 128 (FDC) | `EP128FDC` | No — registered variant |
| Enterprise | Enterprise 64 | `EP64` | No — registered variant |
| Enterprise | Enterprise 64 (FDC) | `EP64FDC` | No — registered variant |
| ICE Felix | HC-85 | `HC85` | Yes |
| Jupiter Cantab | Jupiter Ace | `ACE` | Yes |
| Mattel | Aquarius | `AQUARIUS` | Yes |
| Mattel | Intellivision | `INTELLIVISION` | Yes |
| Memotech | MTX500 (32 KB) | `MTX500` | Yes |
| Memotech | MTX512 (64 KB) | `MTX512` | Yes |
| MGT | SAM Coupé | `SAMCOUPE` | Yes |
| MSX | MSX 1 | `MSX` | Yes |
| MSX | MSX 2 (512K mapper) | `MSX2` | Yes |
| MSX | MSX 2 (128K mapper) | `MSX2128` | No — registered variant |
| MSX | MSX 2 (1MB mapper) | `MSX21M` | No — registered variant |
| MSX | MSX 2 (256K mapper) | `MSX2256` | No — registered variant |
| MSX | MSX 2 (2MB mapper) | `MSX22M` | No — registered variant |
| MSX | MSX 2 (4MB mapper) | `MSX24M` | No — registered variant |
| MSX | MSX 2+ (512K mapper) | `MSX2P` | Yes |
| NDR | NDR-Klein-Computer (Z80 / GDP64K) | `NKCZ80` | Yes |
| Nintendo | Famicom Disk-System | `FAMICOM` | Yes |
| Nintendo | Gameboy Classic | `GB` | Yes |
| Nintendo | Gameboy Advance (HD) | `GBA` | Yes |
| Nintendo | Gameboy Advance | `GBASM` | Yes |
| Nintendo | Gameboy Color | `GBC` | Yes |
| Nintendo | N64 | `N64` | Yes |
| Nintendo | NES (USA) | `NESNTSC` | Yes |
| Nintendo | NES (PAL) | `NESPAL` | Yes |
| Nintendo | Gameboy Super | `SGB` | Yes |
| Nintendo | Super Nintendo | `SNESNTSC` | Yes |
| Nintendo | Super Nintendo (Lo-Res) | `SNESNTSCLOW` | Yes |
| Nintendo | SNES (PAL) | `SNESPAL` | No — registered variant |
| Nintendo | SNES (PAL)(Lo-Res) | `SNESPALLOW` | No — registered variant |
| Oric | Oric Atmos | `ORIC` | Yes |
| Osborne | Osborne 1 | `OSBORNE1` | Yes |
| Oric | Oric-1 (BASIC 1.0) | `ORIC1` | Yes |
| Patisonic | Aleste 520 EX | `A520EX` | Yes |
| PC | 486SX/20 (SiS 496) | `PC48620` | No — registered variant |
| PC | 486DX/25 (SiS 496) | `PC48625` | No — registered variant |
| PC | 386DX/33 + 387 (OPTi 495, preview) | `PC38633` | Yes |
| PC | 486 (SiS 496) | `PC48633` | Yes |
| PC | 486DX/40 (SiS 496) | `PC48640` | No — registered variant |
| PC | 486DX2/50 (SiS 496) | `PC48650` | No — registered variant |
| PC | 486DX2/66 (SiS 496) | `PC48666` | No — registered variant |
| Radio-Shack | Color Computer 1 | `COCO1` | Yes |
| Radio-Shack | Color Computer 2 | `COCO2` | Yes |
| Radio-Shack | Color Computer 3 | `COCO3` | Yes |
| Radio-Shack | TRS-80 | `TRS80` | Yes |
| Robotron | KC A5105 (BIC) | `A5105` | Yes |
| Robotron | KC 85/1 | `KC85_1` | Yes |
| Robotron | KC 87 | `KC87` | Yes |
| Robotron | Z9001 | `Z9001` | Yes |
| Sega | Genesis / Mega-Drive | `GENESIS` | Yes |
| Sega | Genesis / Mega-Drive (NTSC) | `GENESISNTSC` | Yes |
| Sega | Genesis / Mega-Drive (PAL) | `GENESISPAL` | Yes |
| Sega | Game Gear | `SEGAGEAR` | Yes |
| Sega | Master System (PAL) | `SEGAMASTER` | Yes |
| Sega | Master System (USA) | `SEGAMASTERNTSC` | Yes |
| Sega | SG-1000 | `SG1000` | Yes |
| Sharp | MZ-700 | `MZ700` | Yes |
| Sharp | MZ-800 | `MZ800` | Yes |
| Sharp | Twin-Famicom | `SHARPFAMICOM` | Yes |
| Sinclair | ZX Spectrum 128K | `SPECTRUM128` | Yes |
| Sinclair | ZX Spectrum +3 | `SPECTRUM128+3` | Yes |
| Sinclair | ZX Spectrum 48K | `SPECTRUM48` | Yes |
| Sinclair | ZX Spectrum Next | `SPECTRUMNEXT` | Yes |
| Sinclair | ZX80 | `ZX80` | Yes |
| Sinclair | ZX81 | `ZX81` | Yes |
| SNK | Neo Geo Pocket | `NGP` | Yes |
| SNK | Neo Geo Pocket Color | `NGPC` | Yes |
| Sorin Cismas | Turbo Spectrum | `TURBOSPECTRUM` | Yes |
| Tatung | Einstein TC-01 | `EINSTEIN` | Yes |
| Texas Instruments | TI-99/4A | `TI99` | Yes |
| Texas Instruments | TI-99/4A (Editor/Assembler) | `TI99EA` | Yes |
| Texas Instruments | TI-99/4A (F18A) | `TI99F18A` | Yes |
| Texas Instruments | TI-99/4A (Extended BASIC) | `TI99XB` | Yes |
| Thomson | TO-8 | `TO8` | Yes |

</details>

## Scope and maintenance

This list was checked against [`Computer.COMPUTERS`](src/jemu/core/device/Computer.java), the selected machine entry points, [`MachineExtras`](src/jemu/ui/MachineExtras.java), and available machine documentation. Source comments may describe older implementation stages; current device wiring and visible options take precedence. No new full-system compatibility testing was performed for this documentation update.

Please report issues with the exact profile ID, firmware revision, Java/OS version and reproduction steps. Do not upload proprietary firmware, games, disk/HDD images or keys. See the [README](README.md) for running JEMU and reporting problems.
