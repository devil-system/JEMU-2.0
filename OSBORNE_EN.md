# Osborne 1 in JEMU

Select **Computer → Osborne → Osborne 1**. This model uses the original 52-column, 24-row display, not an aftermarket 80-column upgrade. The monochrome CRT is presented in gray, with separate normal/bright intensities. The native image is 416 × 240 pixels and defaults to 2× scaling.

## Firmware

Install these files beside JEMU.jar:

| File | Folder | Size | SHA-1 |
|---|---|---:|---|
| `OCC1_v144.BIN` | `system/osborne/rom/` | 4096 | `ee6a9cc9be3ddc5949d3379351c1d58a175ce9ac` |
| `OCC1_char.BIN` | `system/osborne/rom/` | 2048 | `b04459d377a70abc9155a5486003cb795342c801` |

Alternatively select your files in **Settings → ROM selector…**. Firmware is external to the JAR. The monitor ROM alone does not include CP/M or BASIC; those load from disk. ROM and historical application redistribution rights are separate from JEMU's license.

## Booting CP/M

1. Insert `O1CPMS.imd` into drive **A:** using the disk/drive menu.
2. Reset the computer and press **Enter** at the monitor.
3. This particular system disk automatically opens Osborne HELP. Press **Escape** to reach `A>`.
4. Type `DIR` to list the disk.

Both drives support individual insertion and ejection. To use BASIC, insert `O1BASIC.imd` into **B:**, then enter:

```
B:
DIR
MBASIC
```

A small BASIC example:

```
10 PRINT 123+456
20 END
RUN
SAVE "TEST"
NEW
LOAD "TEST"
RUN
SYSTEM
```

Guest writes update the mounted image. Use copies for experiments. Do not mount the same writable image in two emulator instances. WordStar is `WS` on `O1WSMM.imd`; SuperCalc is `SC` on `O1SCALC.imd`. Use `B:` first so application overlays are found. These applications use an 80/128-column workspace; horizontal window movement is handled by the original firmware/application, rather than shrinking text.

**F12** sends the original monitor RESET/NMI function. JEMU's Reset button performs a complete machine reset. Arrow keys, Shift, Ctrl, Escape and the numeric keypad are mapped to the original keyboard matrix. Caps Lock toggles the machine's alphabet lock.

Example startup:

```
java -jar JEMU.jar --system OSBORNE1 --disk "system/osborne/file/O1CPMS.imd" --boot CPM
```

## Hardware and compatibility

Implemented: Z80 at 3.9936 MHz; 64 KiB main RAM; 4 KiB one-bit attribute RAM; original ROM/I/O banking including opcode-fetch and interrupt-acknowledge flip-flops; MC6821 video/control and IEEE interface registers; MC6850 serial registers; keyboard matrix; underline/brightness/scrolling; vertical-blank interrupts; speaker; two independent single-sided drives and MB8877-compatible controller with FM/MFM byte timing. IMD, CPC DSK and common 40-track raw geometries are accepted. Read/write sectors, read address and sector-backed read/write track operations are implemented.

Verified with the original BIOS: CP/M 2.2 boot and directory reads on A/B, Microsoft BASIC execution, SAVE and LOAD after remounting, WordStar main menu and SuperCalc startup. This is not a claim that every CP/M program or protection scheme has been tested. Flux timing, weak sectors, arbitrary track layouts, external IEEE instruments/printers, and physical serial/modem connections are not fully emulated. The serial port currently exposes a Java byte-injection/transmit API; IEEE output is locally captured. IMD contains sector data, not a magnetic flux capture.

## Sources and media provenance

- [Osborne 1 technical manual](https://www.esocop.org/docs/Osborne1TechnicalManual.pdf)
- [MAME Osborne board reference](https://github.com/mamedev/mame/blob/master/src/mame/osborne/osborne1.cpp), Wilbert Pol / Vas Crabb, BSD-3-Clause
- [Brett Hallen's Osborne archive](https://github.com/BrettHallen/Osborne_1), firmware and HFE captures; disk captures originally preserved by Dave Dunfield

For local testing, the five single-density HFE captures were decoded to IMD with original sector payloads preserved. All 400 sector IDs and data CRCs per disk were verified. HFE containers themselves are not directly mounted by this implementation.

## Kurzstart (Deutsch)

**Osborne → Osborne 1** wählen, `O1CPMS.imd` in A: einlegen, Reset und **Enter**. In der automatisch gestarteten Hilfe **Esc** drücken. Bei `A>` funktioniert `DIR`. Für BASIC `O1BASIC.imd` in B: einlegen, `B:` und danach `MBASIC` eingeben. Diskettenänderungen werden in das eingelegte Image geschrieben; zum Experimentieren Kopien verwenden. ROMs und Disketten liegen in der Testinstallation unter `system/osborne/rom/` und `system/osborne/file/`.
