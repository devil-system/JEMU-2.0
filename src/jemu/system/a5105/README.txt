# Robotron KC A5105 (BIC)

Select Robotron / KC A5105 (BIC) in Computer. The machine boots RBASIC 2.01.
Mount DSK images using Program or Load. FILES lists the mounted disk.
Example from archiv.zip: RUN"BICBENCH.BAS"

Extras / Slot 3 RAM mapper: disabled, 128 KB, 256 KB, 512 KB, 1 MB,
2 MB or 4 MB. This optional expansion is independent of the built-in
64 KB in slot 2. Primary slots use port A8; four 16 KB mapper windows
use FC-FF. Unimplemented register bits read high. Settings persist in INI.

Joystick 1: numeric keypad 8/2/4/6, fire 0 and decimal point.
Display: 640 x 500, with doubled source scanlines. Text and graphics
use the U82720 GDC and VIS, including programmable character RAM.
Disk controller: existing JEMU uPD765, two double-sided drive objects;
the current Program/Load action mounts drive 0. DSK, 800 KB raw images
and AnaDisk dumps (also gzip compressed) are accepted by the loader.

Initial validation: RBASIC boot, PRINT 2+2, FILES on original and archive
media, SCREEN 5 graphics drawing, BICBench loading/running, and mapper
bank isolation/aliasing/reset across every supported capacity.
Not yet a complete hardware implementation: cassette, printer, V24 data,
USB, networking, GIDE and save states are not implemented. The GDC port
retains limitations of the reference, including incomplete drawing commands.
Audio and individual applications still need broader compatibility testing.

Reference-derived sources: GDC82720.java, VIS.java, Z80CTC.java,
Z80CTCListener.java, Z80PIO.java, Z80PIOPortListener.java and
Z80InterruptSource.java, adapted from JKCEMU 0.9.9.1 by Jens Mueller.
Original copyright headers are retained. These files are licensed under
GNU GPL version 3; see JKCEMU-LICENSE.txt. Local reference source:
I:/_codex/_ref/jkcemu-src-0.9.9.1 . ROMs were supplied locally from its
src/rom/a5105 directory. The software archive remains separate from JEMU.jar.

SymbOS BIC test (supplied disk.zip and symbos-fat.img):
Extras / Create SCPX disk from ZIP creates an 800 KB SCPX data disk.
Names must be unique SCPX 8.3 names; directory or capacity overflow is
rejected. The ZIP and any existing output image are never overwritten.
The generated SymbOS-SCPX.dsk contains SYM, SYM.COM, SYMIDE and SYMIDE.COM.
This is a data disk for RBASIC, not a bootable SCPX system disk.
1. Extras / Slot 3 RAM mapper: select 512 KB, then boot RBASIC.
2. Insert SymbOS-SCPX.dsk, press Reset, then enter BLOAD"SYM",R .
3. At the loader prompt insert symbos-fat.img in drive A and press Space.
The supplied 720 KB FAT12 image is recognized as 80x2x9x512 raw sectors.
This sequence has reached the SymbOS BIC 4.1 desktop in the headless probe;
application compatibility still needs broader testing.

MSX mouse on the DSE X7 interface:
Extras / MSX mouse (X7 / PIO 60h), enabled by default and saved in INI.
An additional Z80 PIO exposes data A at 60h, data B at 61h, control A/B at
62h/63h. Configure A with CFh then direction mask 3Fh (mode 3).
A0-A3 provide X-high/X-low/Y-high/Y-low nibbles; A4/A5 are independent
active-low left/right buttons; A6 is the host strobe. An alternate zero
scan and a 1.5 ms emulated-time resynchronization are implemented.
Protocol behavior was cross-checked against:
https://github.com/openMSX/openMSX/blob/master/src/input/Mouse.cc

Click the display to capture; the capture click is consumed. Hold the
middle mouse button for one second to release without a keyboard shortcut.
Opening a menu or losing focus releases capture and both guest buttons.
Host movement scales to the normal doubled 320x250 graphical viewport.

Validation covers signed packets, large movement remainder, timeout,
independent buttons, PIO mode/mask/strobe behavior, reset, capture, display
scaling, and middle-button release. The supplied BIC SymbOS preview boots
with keyboard pointer control and has not yet polled the new mouse PIO in
these tests. Selecting the appropriate driver inside SymbOS still needs
verification; no SymbOS image/configuration was modified for this feature.

RBASIC disk geometry note: when returning from the 720 KB FAT image to the
800 KB SCPX loader disk, insert SCPX first and then Reset before BLOAD.
A restart regression reproduces the old geometry error without this reset
and successfully loads SYM with the correct sequence.
