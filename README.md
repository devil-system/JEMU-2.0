# JEMU 2.0

A Java platform for emulating classic computers and consoles, developed by **Markus Hohmann / Devil-System** and based on [Richard Wilson's original JEMU](https://sourceforge.net/projects/jemu/).

**Initial public preview:** system compatibility varies. Several machines and expansion devices are still experimental. This release is not a claim that every supported title or hardware configuration has been verified.

**Latest update: [2.0.8](https://github.com/devil-system/JEMU-2.0/releases/tag/v2.0.8)**
corrects Game Boy Color palette timing used by Tomb Raider and improves shared
386/486 VM86 interrupt returns and I/O permission checks. See the [changelog](CHANGELOG.md)
and [Windows 3.1 Enhanced Mode notes](PC386_EN.md#windows-31-enhanced-mode).

## Run

1. Download the **portable ZIP package** from [Releases](https://github.com/devil-system/JEMU-2.0/releases).
2. Extract the complete archive to a writable directory. Keep `JEMU.jar` and `system/` together.
3. Use **Start_JEMU.bat** on Windows or `sh start_jemu.sh` on Linux/macOS. Java 8 or newer is required.
4. The default computer is **Amstrad CPC 6128 Plus**. On the system cartridge, press F1 / emulated keypad-1 for BASIC.

Alternatively, run `java -jar JEMU.jar`. The original firmware for many other machines must be installed separately. The current native Neo Geo Pocket library is supplied for Windows x86-64; other platforms need a suitable native build.

## Amstrad NC100 / NC200

NC100 and NC200 provide original firmware/BBC BASIC, RTC, persistent battery RAM,
PCMCIA SRAM cards and two-channel sound. NC200 also supports raw 720 KB floppy images.
Colored F1-F4 controls and their pointer are rendered below the LCD in the pixel buffer.
The LCD and controls share mouse capture; middle click releases it.
See the [NC guide](AMSTRAD_NC_EN.md) for keys, storage and starting the bundled SymbOS NC images.
The official NC100/NC200 card images and readme are included with permission from Prodatron.

## Commodore CBM-II

CBM 610/620, 710/720 and CBM 510 / P500 are now selectable, with the banked
6509 CPU, original BASIC/KERNAL, keyboard, CRTC or VIC-II display and SID sound.
PET and CBM-II offer Low-Level IEEE drive emulation or Direct IEEE file service.
The CBM-II 2031 includes a documented provisional handshake workaround.
See the [CBM-II guide](CBM2_EN.md), [IEEE drive guide](IEEE_DRIVES_EN.md) and
[screenshot galleries](screenshots/README.md). Original firmware is installed separately.

## Osborne 1

Original 52-column display, Z80, banked RAM, keyboard, speaker and two floppy drives.
Verified with CP/M 2.2, Microsoft BASIC disk SAVE/LOAD, WordStar and SuperCalc startup.
Firmware and historical application media are supplied separately.
See the [Osborne guide](OSBORNE_EN.md) and [screenshots](screenshots/osborne/README.md).

## Command-line startup

Select a system, theme and media directly, for example:

```text
java -jar JEMU.jar --system CPC6128 --theme retro-dark --disk "Demo.dsk" --boot DISC
```

Use `--help` or see the [command-line and drive-selection guide](COMMAND_LINE_EN.md).

## System and expansion ROM selection

Use **Settings → ROM selector…** to choose firmware without renaming or copying it.
Create any number of named ROM profiles per machine, duplicate or rename them,
and switch profiles for the next start or restart immediately. Custom ROMs also
work when the default firmware folders contain no ROM files.
CPC offers Lower ROM and Upper ROM 0–15. Other models expose their system, BIOS
and expansion firmware. Save for next start, Save & restart, single-entry defaults
and whole-system **Reset to default** are available. Game cartridges are separate;
ROM-less systems do not show the selector. See the [ROM selector guide](ROM_SELECTOR_EN.md).

## BASIC Workbench and interface styles

Choose **Retro-Dark**, **Retro Bright**, **Terminal** or **Classic** on first startup.
JEMU remembers your choice. Use **Settings → Select Theme…** to change it:
**Restart** applies it now, **Next start** saves it for later, and **Cancel**
keeps your previous choice.
The Retro variants share a compact layout with horizontal drive indicators and
aligned display switches. Retro Bright uses a beige computer-style shell.
Retro-Dark and Terminal give auxiliary tools and dialogs a dark style while
preserving the main menu appearance.

Open **Settings → CRT settings…** for an animated preview and individual controls for
scanlines, RGB mask, afterglow, brightness, contrast, blur, bloom and curvature.
**Save** stores monitor preferences for all systems; **Cancel** restores the
previous display without writing settings. Natural, Soft and Sharp presets and
Reset defaults are available. The default afterglow is shorter and decays with
elapsed time, independently of CRT frame skipping. VHS/tape artifacts are a
separate optional effect and are disabled by default.

For **C64/SX-64 and CPC/Plus**, open **Extras → BASIC Workbench…**. It provides
syntax highlighting, direct tokenized RAM transfer, reading programs back,
RUN/Stop, scalar variables, token bytes, program history and C64 PETSCII editing.
The workbench docks to the right of JEMU without moving the emulator window.
Optional loopback TCP/JSON control is available on port 65021, read-only by default.

Transfer programs at the BASIC Ready prompt. This first version has no automatic
live synchronization, array inspector or automatic BASIC error breakpoints.
VIC-20, PET and C16/Plus/4 adapters are not yet enabled.
See the [workbench guide and remote protocol](BASIC_WORKBENCH.md).

## CPC timing, speech and networking update (2.0.1)

- CPC CRTC/Gate Array timing, display-enable and fetch-pipeline fixes for demanding demos; FDC transfer timing and mechanical sound corrections.
- Faster warp mode, per-system last-medium restoration and eject support; snapshots are not restored automatically.
- Amstrad SSA-1 and DK'tronics speech for CPC/Plus, with independent volume and optional tempo/pitch adjustment. [Speech guide](CPC_SPEECH_EN.md).
- M4 IPv4 TCP client/server networking, DNS and a JEMU UDP extension. [Networking guide](M4_NETWORK_EN.md).
- External SP0256-AL2, SP0256-012 and DK'tronics speech firmware included at the maintainer's request; [firmware notice](licenses/SPEECH-ROM-NOTICE.txt).

## Emulated systems

See the [detailed system catalogue](SYSTEMS.md) for all computers, consoles and handhelds, model variants, configurable hardware and implementation limitations.

## Screenshots

Browse the [screenshot gallery by system](screenshots/README.md), including boot screens, games and demos captured in JEMU.

## ROM installation and copyright

- [Quick list: system → folder → filenames](ROM_LIST_EN.md)
- [Detailed installation guide](ROM_SETUP_EN.txt), including official Cloanto ROM filenames and `rom.key`
- [Per-system instructions and rights review](ROM_REVIEW_EN.md)
- [Firmware redistribution notes](ROM_RIGHTS_EN.txt)

All firmware is **external to the JAR**. Only approved exact firmware images are included. Additional verified free images include **EmuTOS 1.0**, **Open80**, **Open81** and the **SAM Coupe system ROM**. Their source directories and license notices accompany the release.

Original Amiga/Commodore ROMs, proprietary PC/video BIOS images, personal media and Cloanto keys are not distributed. A freely redistributable ROM can still be copyrighted: its original notices and license conditions remain in force.

AROS is an open-source Amiga replacement, but JEMU does not yet support its separate extension-ROM mapping as a tested fallback. It is documented, not advertised as a working built-in replacement.

## Applet-free desktop application

JEMU runs as a standalone desktop application without the removed Java Applet
API. Classic is a Swing panel; Retro and Terminal no longer create dummy
applets. Java 8 and Java 26 startup and BASIC workbench checks have passed.

For integrations, create systems with `Computer.createComputer("CPC6128")`
or a model constructor such as `new C64("C64")`. The old Applet constructor
argument has been removed. Files are loaded locally, with packaged resources
as a fallback; ROMs remain external.

## Sources and builds

Project Java files use a uniform JEMU 2.0 header with a short purpose description,
four-space indentation and LF line endings. See the [Java source style guide](SOURCE_STYLE_EN.md)
for the editor settings, description catalog and reproducible formatter/check command.
Original notices and third-party library formatting are preserved. The initial
cleanup was verified by comparing all 1,857 compiled emulator classes without
debug metadata; executable bytecode is unchanged.

Java source and resources are under `src/`. NGP JNI source and its CMake recipe are under `native/ngp/`. `firmware_sources/` contains the preferred source for the newly supplied GPL firmware; these archives do not install game media.

This initial snapshot retains the application's existing **incremental build** arrangement: `tools/build_external_release.py` uses the supplied `JEMU.jar` as a bootstrap/classpath while compiling the release loader/UI changes and packaging a new ROM-free JAR. It is not yet a reproducible clean build of every system from an empty classpath. Source and build integration can be improved in subsequent releases.

From the repository root, with Python 3 and a Java 8-compatible JDK:

```text
python tools/build_external_release.py --output build/release --jdk "path/to/jdk"
```

The packager bundles only firmware available in this checkout and permitted by the redistribution policy. It does not download missing proprietary images.

## License and credits

JEMU 2.0 contributions are GPL-3.0-or-later; existing component notices and licenses remain attached. See [LICENSE](LICENSE), [component notes](LICENSE-NOTICE.md), `licenses/`, and the corresponding source-file headers. Firmware permissions are separate from the emulator's code license.

Credits include Richard Wilson (original JEMU), Markus Hohmann / Devil-System, and the upstream authors identified in each component, including Virtual Jaguar, JKCEMU, zx_go and NgpCraft. Original author credits have been retained.

## Report problems

Please include the machine model, JEMU version, Java version, operating system, settings and reproduction steps. Screenshots or logs are helpful. **Do not attach ROMs, games, disk/HDD images, keys, credentials or other private files.**

## 6502 / 6510 assembler

**Tools → 6502 Assembler…** provides an integrated Java assembler for C64,
PET, VIC-20, C16, Plus 4, C128's 8502 and other supported NMOS 6502 targets.
It includes official and undocumented opcodes, ACME-oriented source syntax,
macros, conditional assembly, loops, pseudo-PC, zero-page optimization,
configurable include paths, raw/PRG export, listings and symbols.
See [6502 assembler instructions](ASSEMBLER_6502_EN.md).

## Z80 assembler guide

**Tools → Z80 Assembler…** provides source editing, assembly, RAM transfer and
raw binary export on supported Z80 machines. See the detailed
[Z80 assembler instructions](ASSEMBLER_Z80_EN.md) for instruction syntax,
macros, expressions, loops, includes, relocation, CPC execution and limitations.

## New in 2.0.6

- NDR-Klein-Computer Z80/GDP64K with external original ROMs, BASIC, GOSI, assembler/debugger and AY sound; [guide and test programs](NKC_EN.md).
- Initial Sharp MZ-700/MZ-800 models; [setup and BASIC loading](SHARP_MZ_EN.md). Sharp firmware is installed separately.
- [Common cassette controls](CASSETTE_EN.md) across supported tape-equipped systems, including automatic Sharp tape motor control.
- Source and JAR cleanup removes obsolete backups and unused diagnostics; required runtime resources and component licenses remain included.

## Current emulation and tools update

- Optional [386DX/33 + 387 preview](PC386_EN.md), with external AMI firmware,
  CMOS/IDE setup and expanded protected-mode coverage. Compatibility remains
  experimental; see the guide for limitations and the shared 486 improvements.
- [CPC / Plus / GX4000 video creator](PLUS_VIDEO_EN.md), with preview, picture
  controls, CPR and M4 output, scanline/monochrome options, and V9990 bitmap and
  pattern modes. FFmpeg is an external requirement for video input conversion.
- PC startup, CPU hot paths, N64 rendering, frame/CRT processing and PC audio
  worker improvements retain emulated clocks and device ordering.
- Plus raster-interrupt edge timing and same-scanline reassertion corrected;
  checked with unmodified cartridges. Rare compatibility issues remain.
