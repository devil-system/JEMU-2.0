# Robotron Z9001 / KC 85/1 / KC 87

Select a model under Robotron in Computer. This is the Robotron family;
KC 85/2, /3, /4 from Muehlhausen use different hardware and are not included.

Z9001: OS 1.1; KC 85/1: OS 1.2; KC 87: OS 1.3 and built-in HC-BASIC 1986.
Default RAM: 16 KB. Extras offers 32 KB and 48 KB via expansion modules,
colour/monochrome display, and an optional BASIC 1986 ROM module for the
older models. Options are saved per model in the existing INI machinery.

Type BASIC at the OS prompt, then press Enter. After MEMORY END ? press
Enter again to use available RAM. Example: PRINT 123+456.

Keyboard: arrows, Enter, Space, Backspace, Insert/Delete; F1 LIST, F2 RUN,
F3 STOP, F4 PAUSE, F5 CONT, F6 CR/LN, F7 COLOR, F8 GRAPHIC.
Host alphabetic input is mapped to the KC normal uppercase alphabet.
Multiple held keys and releasing focus are handled by the keyboard matrix.

Load native .kcc or KC-TAP machine-code programs using Program/Load.
The header supplies load and optional execution addresses. Required RAM
must be enabled in Extras before loading. Tokenized BASIC cassette files
and real-time tape waveform playback are not yet supported. Reset returns to the monitor.

Hardware: U880/Z80 2.4576 MHz, CTC 80h-87h with channel 2->3 connection,
system PIO 88h-8Fh, keyboard PIO 90h-97h, daisy-chain interrupts/RETI,
16/32/48 KB RAM, monitor ROM F000h-FFFFh, optional BASIC C000h-E7FFh,
colour RAM E800h-EBFFh and character RAM EC00h-EFFFh. 40x24 characters
(or 40x20 with ninth spacer line), 8x8 fonts, font bank switch on BBh,
colour attributes and 200 ms blink. Video-RAM contention follows the
reference's visible-half-line window. CTC channel 0 and system PIO bit 7
feed the mono speaker. Native 320x192 display is shown at 2x scale.

Not implemented: separate graphics modules/KRT, programmable font, 80-column
extension, 64 KB banking, floppy/GIDE, printer, network/USB, joystick,
external tape audio and save states. These models are an initial base-machine
implementation, not a port of every peripheral supported by JKCEMU.

Hardware mappings, keyboard tables and rendering behavior adapted from
JKCEMU 0.9.9.1, Z9001.java, (c) 2008-2023 Jens Mueller, GNU GPL version 3.
See JKCEMU-LICENSE.txt. Existing reference-derived CTC/PIO classes are reused
from jemu.system.a5105, with their original copyright notices intact.
ROM/font files supplied locally in the reference's src/rom/z9001 directory.
JEMU's Z80, device/UI infrastructure and sound output are used directly.
