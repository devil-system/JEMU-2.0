# Acorn A3000 Ã¢â‚¬â€œ experimental first bring-up

This is an initial ARM2/MEMC/IOC/VIDC implementation, not an accurate or complete Archimedes emulator.

## Running

Run `JEMU_Archimedes.jar` from the JEMU directory, choose a UI in the launcher,
then choose Acorn / A3000 (experimental). The normal JEMU.jar is unchanged.
The default ROM is RISC OS 2.00 (512 KB). It reaches the Supervisor prompt;
type `desktop` followed by Return to start the desktop.

Floppies: load a raw `.adf`, `.adl` or `.img` through the program selector or
Load menu. The built-in drive profile supports 800 KB ADFS D/E and the legacy
160/320/640 KB ADFS and 360/720 KB DOS raw geometries. Recognition is by geometry,
not filename extension; large `.adf` hard-disk images are rejected before loading.
Two drive objects supply the existing GUI activity LEDs; the initial RISC OS CMOS
configuration advertises one fitted drive. Sector writes modify an in-memory
image only; automatic host-image persistence and full formatting are not supported.

Lemmings test: a copy of the user-provided disk is under
`system/archimedes/file/Lemmings.adf`. At the supervisor prompt enter:
```
adfs
drive 0
run !Lemmings.!Run
```
Click the left mouse button to continue past the publisher logo. The automated
serial-input test reaches the animated main menu; complete gameplay is not verified.
The supplied `archiehdd.adf` (420441600 bytes) contains an ADFS disk record and
requires a future hard-disk controller. Its original file was not modified.

ROMs supplied locally by the user were copied unchanged from RISC_ROMS/1. Major:
- ROM200 -> jemu/system/archimedes/rom/riscos200.rom (SHA-256 b2658bb1d30ea0d5e322dca2895ec969d9a28695f96726da119e08fb3aa068d3)
- ROM311 -> jemu/system/archimedes/rom/riscos311.rom (SHA-256 e916a0b84a2c8d96d43731ec9a02c9dff31312c95bca725b2b60e7eb3bfe7384)
The same copies are project resources under src/jemu/system/archimedes/rom/.
RISC OS 3.11 now boots to Supervisor and Desktop with the ARM2 user-transfer and banked LDM writeback fixes.
An external system/archimedes/rom/riscos.rom overrides the default ROM.

## Implemented

- Separate ARMv2 interpreter: 26-bit combined PC/PSR, integer instructions,
  shifts, multiply, branches, transfers, banked registers, IRQ/FIQ, SWI and abort entries.
- MEMC address decoder, boot ROM overlay, address-encoded DMA/control/CAM writes,
  4 MB RAM, logical page translation and basic protection.
- IOC interrupt masks/acknowledgements, timers, flyback input and keyboard serial registers.
- WD1772 via the existing controller, isolated 1024-byte write-length correction,
  active-low drive/head latches, FIQ DRQ/INTRQ, IOC word write byte lane 16..23.
- VIDC time-multiplexed logarithmic sound slots, seven-position stereo, sample
  integration to PCM16/44.1 kHz and MEMC double-buffer sound IRQ handshakes.
  Normal RISC OS SOUND command produces nonzero captured audio. Lemmings music
  has not been verified.
- Keyboard reset/ID and two-byte acknowledged key transactions. Buffered relative
  mouse packets and buttons (mouse positioning is preliminary).
- I2C CMOS byte storage and repeated-start reads (no host persistence/calendar clock).
- Initial VIDC frame renderer, 1/2/4/8-bit unpacking, palettes, low-resolution line
  doubling, DMA wrap and preliminary hardware cursor.
- JEMU display/input lifecycle, reset/resync and basic register/disassembly debugger support.

## Verified

- ARM2Test: 120,000 arithmetic oracle cases; PC pipeline/status semantics, shifts,
  unaligned loads, IRQ/SWI/abort, FIQ banks, original-bank writeback on LDM return.
- ArchimedesHardwareTest: ROM overlay, MEMC low address bits, page permissions,
  IOC timer, keyboard/mouse ACK, I2C repeated-start CMOS readback, palette.
- ArchimedesBootProbe: actual user-supplied RISC OS 2 ROM, 30 million steps;
  desktop command entered via serial keyboard with separate down/up timing;
  desktop raster checked and captured in build/archimedes/boot.png.
- ArchimedesIntegrationTest: packaged ROM loading, display, reset, resync,
  debugger and input lifecycle/disposal. Packaged test JAR boot probe also passes.

## Still incomplete

Hard-disk controller, complete floppy formatting/persistence, saved CMOS/RTC calendar, snapshots,
cycle-accurate CPU/memory/DMA timing, full MEMC DRAM address permutation/OS protection,
all abort/writeback/unpredictable-instruction edge cases and general video modes.
RISC OS 3.11 boots with the 311 build. Desktop rendering is a first bring-up, not a
compatibility claim for games/applications. No filesystem or ROM patches are used
for the boot test; the desktop command is ordinary emulated keyboard input.

## References

ArcEm: https://github.com/ArcEm-emu/ArcEm
Local checkout: references/ArcEm, revision b682d4b5c9e1bd01138d46859adc1738e7eaf94a.
Arculator hardware/CPU reference files are under build/archimedes/reference:
https://github.com/sarah-walker-pcem/arculator
The new Java implementation is separate from the GBA ARM7TDMI core.

Packaging starts with the current production JAR and adds only new ARM2/Archimedes
classes/resources plus the Computer registration. Existing PC, Next, UI and other
CPU entries remain byte-identical. Tests are not bundled.

## Floppy/sound follow-up verification

- ArchimedesFloppyTest: sector 0, side selection, full 1024-byte read/write,
  caller buffer preservation, FIQ DRQ/INTRQ/acknowledgement, activity LED timeout,
  and IOC word write byte lane.
- ArchimedesSoundTest: log decode sign/monotonicity, panning, sample/byte rates,
  buffer handshake, reset silence and time-slot regression (one-channel samples
  interleaved over all eight physical slots must not cancel).
- ArchimedesDiskBootTest: actual RISC OS command input, disk catalogue, Lemmings
  boot to main menu, and real Sound command captured to PCM. The game file is
  loaded from disk through FIQ/controller reads, not copied into guest memory.
- Blank800K.adf downloaded from
  https://www.flaxcottage.com/RISCOS/adfs/Archimedes_Blank_800K.zip
  (https://www.flaxcottage.com/RISCOS/Default.asp).
- Sound command parameter reference:
  https://www.riscos.com/support/developers/prm/sound.html
- Build_Archimedes.ps1 performs an isolated build/patch and preserves JEMU.jar.

## Mouse capture build

JEMU_Archimedes_Mouse.jar adds click-to-capture relative mouse input. The host
pointer is hidden/recentred while captured. Ctrl+middle click releases it;
ordinary middle click remains available for the RISC OS menu. Host menus, focus
loss, reset and disposal release host capture and pending guest buttons/keys;
returning focus restores prior capture. No palette/raster changes are included
in this build: the Lemmings colour investigation is deferred at the user's request.

ArchimedesMouseTest uses synthetic AWT events and a fake host pointer on the EDT:
click/recentre, serial relative movement and no warp echo, middle/menu release,
Ctrl-middle, focus/menu recovery, resize and listener cleanup. Native Robot
capture is not exercised by this headless test.


## RISC OS 3.11 build

JEMU_Archimedes_311.jar includes the raster and mouse changes. Load the supplied
riscos311.rom through Load, or copy it to system/archimedes/rom/riscos.rom
to override the bundled RISC OS 2 default. No ROM patch is applied.
The initial monochrome Desktop follows the empty CMOS defaults. Use
`configure wimpmode 12` then `desktop` for the tested colour Desktop.
Video timing still assumes 50 Hz with a fixed 640x512 output.


## Integrated ROM configurations

The regular JEMU.jar lists Acorn A3000 without an experimental suffix.
Extras > ROM configuration offers RISC OS 2.00 and RISC OS 3.11 from the
bundled resources. Switching resets the machine and remembers the selection
under EXTRAS_ARCHIMEDES_ROM. The old riscos.rom filename override no longer
controls startup; no file copying is needed.

New CMOS instances now default to the values written by Configure WimpMode 12, so Desktop starts in colour without the configuration command.

Extras also provides Autoboot to Desktop, independently saved for each ROM
(default enabled). It sets the CMOS configured language to the Desktop ROM module (3 for RISC OS 2, 10 for RISC OS 3.11), equivalent to
Configure Language; disabling selects Supervisor (0). Changing it resets
the machine. RISC OS 3.11 defaults to the colour WimpMode 12.


## Hard disc

Extras > Mount hard-disc image mounts a raw ADFS hard disc as drive 4.
The remembered path is restored at startup. Mount/eject resets the machine
and updates the CMOS HardDiscs count. The desktop shows the volume name
(e.g. IDEDisc4 for the supplied archiehdd.adf); this is the image's name,
not a claim that the emulated controller is IDE.

The HD63463/ST506 interface uses IOC IRQ B bit 3 and medium-speed bank 5,
16-bit parameter/data words and 256-byte DMA blocks. Geometry comes from
the disc record at 0xDC0. The supplied 420441600-byte image was tested with
RISC OS 2 and 3.11, including catalogue and Desktop; 3.11 SAVE/LOAD/DELETE
roundtrip was checked against 256 independent test bytes.

Original images are opened read-only. Writes persist in <image>.jemu-cow
(an append-only sector overlay); keep that file beside its matching image.
Controller formatting and cycle-exact ST506 timing are not implemented.

Register protocol references: ArcEm arch/hdc63463.c and Arculator src/st506.c.


## CD-ROM

RISC OS 3.11 supports the HCCS Ultimate CD-ROM podule/Mitsumi FX001D interface.
Extras > Mount CD-ROM image accepts ISO (2048-byte sectors), BIN (MODE1/2352),
and a single-file/single-track MODE1/2048 or MODE1/2352 CUE. Select the CUE
for Simon the Sorcerer (UK). The image is read-only and the remembered path
is restored on startup. Extras > Eject CD-ROM removes the disc.
A CD LED is available in the classic, Retro and Terminal UIs, with a short
hold after data reads. The interface ROM supplies real CDFS modules;
RISC OS 2 is not supported by this ROM.

Disc reads stream from the file, with the Mode 1 16-byte raw-sector header
removed for 2048-byte data transfers. Multi-track/Mode 2/CD-DA audio are not
implemented. Unsupported CUE layouts are rejected. Guest eject is supported.

Tested with the supplied SIMONCD image: real ROM boot loads CDFS, catalogue
shows FULLVSN, !README and !STS_CDDEM, and the desktop has a CD icon.
Protocol reference: Arculator podules/ultimatecdrom/src/{ultimatecdrom,mitsumi}.c.


Mouse release: hold the middle button still for one second. Any real pointer
movement cancels release for that press, preserving RISC OS menu dragging.
Robot recentring echoes do not count as movement. A normal click captures
the mouse again. Short middle clicks reach the guest immediately; release
sends the matching guest button-up. Ctrl+middle remains an alternative.


## Joystick

Extras > Joystick (RTFM) selects Disabled (default), Numpad port 1 or port 2.
This is a digital RTFM interface in IOC bank 2, matching the port bit wiring
documented by Arculator src/joystick.c. Games must support that interface.
It does not add the A3010 built-in ports or the analogue User/Analogue podule.

Numpad 8/2/4/6 are directions, 7/9/1/3 diagonals, and 0 or 5 fire.
NumLock-off keypad navigation is accepted; ordinary cursor keys remain
keyboard keys. Active joystick keys do not also enter the guest keyboard.
Overlapping direction keys remain held independently; focus loss, reset,
port change and disabling return the stick to neutral. The setting is saved.
This is keyboard joystick emulation; native USB controller input is not included.
