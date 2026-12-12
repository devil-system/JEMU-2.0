# Commodore CBM-II in JEMU

Choose **Computer -> Commodore -> CBM 610 / 620 / 710 / 720**, or **CBM 510 / P500**.
The 6509 executes original firmware with separate execution and indirect-data banks.

## Models and display

| Profile | Program/data RAM | Display |
|---|---|---|
| `CBM610` | 128 KiB | 80 columns, native 640 x 200, displayed 640 x 400 at 1 x 2 scale |
| `CBM620` | 256 KiB | Same low-profile display |
| `CBM710` | 128 KiB | High-profile 80-column display, native 640 x 350 |
| `CBM720` | 256 KiB | Same high-profile display |
| `P500` | 64 KiB plus 64 KiB VIC bank 0 | PAL VIC-II color display, default 2x scale |

Business models run at nominal 2 MHz; P500 uses PAL VIC timing. The original
power-on RAM test takes several emulated seconds. Warp shortens the wait.
A program selecting 40 columns on a business model occupies half the original
80-column width; it does not automatically stretch to fill the screen.

## Firmware installation

Install user-supplied firmware in `system/cbm2/rom/` beside JEMU.jar, or select
its components through **Settings -> ROM selector**. Firmware is external to the JAR.

| Model | BASIC (16384 bytes) | KERNAL (8192 bytes) | Characters (4096 bytes) |
|---|---|---|---|
| 610 | `basic-901242+3-04a.bin` | `kernal-901244-04a.bin` | `chargen-901237-01.bin` |
| 620 | `basic-901240+1-03.bin` | Same | Same |
| 710 | `basic-901242+3-04a.bin` | Same | `chargen-901232-01.bin` |
| 720 | `basic-901240+1-03.bin` | Same | Same high-profile character ROM |
| P500 | `basic-901235+6-02.bin` | `kernal-901234-02.bin` | `chargen-901225-01.bin` |

Original Commodore firmware and third-party applications have separate rights;
no redistribution permission is asserted here. Obtain compatible images separately.

## Disks and loading

Use **File -> Disk drives** to insert D64, D80 or D82 media. The parallel drive is
device 8. Choose Low-Level or Direct IEEE in **Settings -> IEEE drive emulation**.
Low-Level needs the additional external drive ROMs listed in [IEEE_DRIVES_EN.md](IEEE_DRIVES_EN.md).
Direct IEEE uses a file service and does not execute drive firmware.

```basic
LOAD"$",8
LIST
LOAD"START.PRG",8
RUN
```

For BASIC programs use `,8`; `,8,1` preserves the file's stored load address.
After changing disks, use an explicit filename or `LOAD"0:*",8`; original drive
DOS can interpret bare `"*"` as the previously loaded file. Disk writes persist,
so use copies when testing. The two mechanisms of an 8050/8250 are units 0 and 1
on the same IEEE device; see the drive guide for selection and Eject.

## Implemented and tested

- Banked 6509, two MOS 6525 TPIs, MOS 6526 CIA, 6581 SID and MOS 6551 serial byte API.
- CRTC register-driven timing and 80-column rendering on business models;
  P500 shares VIC-II graphics with its own matrix/graphics memory selection.
- Host character keyboard mapping retains the original hardware matrix.
- All five firmware configurations boot and execute BASIC arithmetic.
- BASIC Tetris, Space Chase loading, BInvaders and P500 Wizard starter have been tested.
- Low-Level drive firmware execution, directory, LOAD and SAVE/reload checks;
  compatibility varies by media and drive. See the [drive guide](IEEE_DRIVES_EN.md).

### Provisional 2031 compatibility timing

CBM-II Low-Level 2031 qualifies the computer's NRFD-ready input for 64 host clocks
after ATN assertion (32 microseconds at 2 MHz). This is an empirical transition
workaround for a lost TALK command, not a verified circuit delay. The source
explicitly marks it as temporary. Direct IEEE, PET and 8050/8250 do not use it.
Repeated directory reads, BInvaders chained loading, rapid RUN retries and
model/mode/reset transitions pass the current regression tests.

Full cycle accuracy, mechanical fidelity and compatibility with every program
are not claimed. Tape transport, external peripherals, unusual DOS/REL/block
commands, CRTC raster tricks and P500 PHI bus interactions need further work.

## References and attribution

- [VICE CBM-II documentation](https://vice-emu.sourceforge.io/vice_7.html)
- [VICE source](https://sourceforge.net/p/vice-emu/code/HEAD/tree/): CBM-II,
  6509 and TPI references, GPL-2.0-or-later; work by the VICE team including
  Andre Fachat and Andreas Boose.
- [Original CBM-II manuals](https://www.zimmers.net/anonftp/pub/cbm/b/)
- 8050/GCR implementation references: MAME, BSD-3-Clause; see [C8050-MAME-BSD.txt](C8050-MAME-BSD.txt).
