# Amstrad NC100 and NC200

Select **Computer → Amstrad → NC 100 Notepad / NC 200 Notebook**.
Both machines boot their original firmware, including the built-in BBC BASIC.
This is an initial implementation; compatibility with all software and peripherals is not guaranteed.

## Hardware

| Feature | NC100 | NC200 |
|---|---|---|
| Z80 clock | 4.606 MHz | 4.606 MHz |
| Internal RAM | 64 KB | 128 KB |
| Firmware | 256 KB | 512 KB |
| LCD | 480 × 64 | 480 × 128 |
| RTC | TC8521 | MC146818 |
| Storage | PCMCIA SRAM | PCMCIA SRAM and 720 KB floppy |

The LCD is rendered at its native resolution and doubled in the large display setting.
Both models have two programmable sound channels and banked ROM/RAM/card memory.

## Keys and BASIC

| NC key / function | Host key or menu |
|---|---|
| Function | Left Alt or F1 |
| Symbol | Right Alt / AltGr or F7 |
| Menu | Right Ctrl or F8 |
| Power | End |
| Reset | F12 |
| Yellow / Function | F1 |
| Red / Left | F2 or Left arrow |
| Green / Right | F3 or Right arrow |
| Blue / Down | F4 or Down arrow |
| Open BBC BASIC | Function+B, or Extras → BBC BASIC |
| Boot a prepared SRAM card | Function+X, or Extras → Boot memory card |
| NC200 games | Function+G, or Extras → Games |

The NC keyboard is a UK layout. CAPS starts enabled in the original firmware.
In BASIC, try `PRINT 1 + 1`. A text `.bas` or `.txt` listing can be loaded through
JEMU's Load action after opening BASIC; it is typed through the keyboard matrix.
Allow the transfer to finish, then enter `RUN`. Extras → Stop text transfer cancels it.
`examples/nc/HELLO.BAS` in the public package is a small example.

## PCMCIA storage (the real NC interface)

These machines use SRAM PC cards, rather than a built-in SD-card controller.
Extras → PCMCIA SRAM card provides insert, create, information, write protection,
save and eject. Images use `.card` or `.sram` (raw `.bin` is also accepted).
Sizes must be multiples of 16 KB, up to 1 MB. Blank cards still need initialization
by the software using them; creating one does not install an operating system.

Card writes are retained in the image. Dirty cards are flushed periodically,
on eject and on normal shutdown. Use a writable copy for SymbOS: it also uses the
card for additional RAM. The remembered card is restored on the next launch.

## SymbOS 4.0

The [official NC package](https://www.symbos.org/download.htm) contains
`nc100.card` and `nc200.card`. Extract the image matching the selected machine,
insert it using Extras → PCMCIA SRAM card → Insert card image, and select
Extras → Boot memory card (Function+X).

The official, unmodified NC images are bundled with permission from Prodatron:

| Selected model | Included card |
|---|---|
| NC100 | `system/nc100/file/SymbOS.card` |
| NC200 | `system/nc200/file/SymbOS.card` |

Insert the matching image through Extras > PCMCIA SRAM card > Insert card image,
then choose Extras > Boot memory card (Function+X). Keep the image writable.
The original `SymbOS-readme.txt` is beside each image; see also
[distribution notice](licenses/SYMBOS-NC-NOTICE.txt).

The NC100 shows only a shallow part of the virtual desktop because its LCD has 64 rows.
The Extras → Microsoft serial mouse option supplies Microsoft-protocol mouse packets
through the NC UART. Host motion is coalesced before encoding to avoid an event backlog;
button transitions remain ordered and fractional motion is retained at different display scales.
Click inside the emulator display to capture the mouse (the capture click is not
sent to the guest). The host pointer is hidden and recentered for unlimited relative
movement. Press the middle mouse button to release it. Losing focus, resetting,
disabling the serial mouse or switching machines also releases capture.

Four retro-style colored controls beneath the LCD show these shortcuts and can be clicked. They are drawn into the same pixel buffer as the LCD, without additional Java components.
LCD and colored controls share one capture area. Move down beyond the LCD to use
the controls; an emulator-drawn cyan pointer appears over the strip and the native
OS pointer stays hidden. Moving back up resumes relative guest movement. The pointer
remains confined to the combined area until middle click or focus loss releases it.
Only a click inside the LCD starts capture; clicks on color controls do not. The physical LCD remains 480 x 64 / 128 pixels; the emulator adds 22 pixel rows underneath for the controls, doubled along with the LCD.

SymbOS is separate freeware, by Prodatron/SymbiosiS and contributors.
The NC port uses the SRAM card; NC floppy support in SymbOS itself is separate
from the emulator's floppy emulation.

## RTC and battery-backed memory

**Extras → RTC follows PC clock** is enabled by default. This supplies the current
local PC date/time and protects it against firmware clock initialization. In this
mode guest clock-setting writes do not change the supplied time. This also avoids
a date/time reset during a fresh NC200 firmware boot.

Disable that option to use the writable hardware-style clock registers and set
the date/time inside NC software. Extras → Set RTC from PC clock performs a one-off
synchronization. The clock uses real elapsed time, independent of Warp, frame rate
or emulation speed, and continues across application restarts.

Internal RAM and RTC register data are stored under `system/<model>/save/nvram.bin`.
`rtc-offset.txt` retains the manually selected clock's difference from host time.
Close JEMU normally so the latest changes are saved. These files are personal data,
and are not part of a portable release.

## NC200 floppy

Load or mount a **raw 720 KB image**, exactly 737280 bytes: 80 cylinders, two sides,
nine 512-byte sectors per track. `.img` and `.dsk` are accepted; a CPC DSK container
is a different format and is not accepted. The standard drive selection/eject UI
applies to NC200 drive A. Supply your own formatted 720 KB image.
Sector reads and writes are implemented; formatting tracks is not implemented.

## ROMs and current limits

Firmware remains outside the JAR:

| Model | Path | Size |
|---|---|---|
| NC100 | `system/nc100/rom/nc100.rom` | 262144 bytes |
| NC200 | `system/nc200/rom/nc200.rom` | 524288 bytes |

Settings → ROM selector supports alternative matching firmware and profiles.
Original Amstrad firmware copyright remains with its owners; see the ROM notices.
Implementation references and attribution are in `licenses/NC-NOTICE.txt`.

The UART supports queued byte input, transmit capture and the serial mouse;
physical RS232 line timing and every 8251 feature are not complete. Printer bytes
are captured internally, without a printer backend. SRAM attribute/CIS memory,
RTC alarm wake-up/periodic interrupt behavior and full electrical power management
are not complete. Native NC savestate files are not implemented yet; retained
battery RAM and SRAM-card files provide normal persistent storage.
