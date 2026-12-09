# Risc PC 700 preview

Select **Acorn / Risc PC 700 (RISC OS 3.71)** in the Computer menu.
The separate build is `JEMU_RiscPC_test.jar`; `Build_RiscPC.ps1` rebuilds it
without replacing the base JAR.

Implemented: ARM710 at 40 MHz, ARMv3 26/32-bit modes and exception banking,
CP15 and section/page MMU, 32 MiB DRAM, 2 MiB VRAM, IOMD timers and interrupts,
VIDC20 framebuffer/palette/cursor, PS/2 keyboard and quadrature mouse.
The original RISC OS 3.71 ROM boots directly to its colour Desktop (MODE 12).
Extras can disable Desktop autoboot for the next reset. CMOS survives reset
within the machine instance. Click the display to capture the mouse; hold the
middle button for one second to release it.

This is a separate machine: the ARM2/A3000 and GBA ARM7TDMI cores are unchanged.
Extras provides HDD0, CD-ROM and two floppy drives with activity LEDs and eject.
HDD media uses native IDE CHS geometry from the ADFS disc record. CD data uses
ATAPI (ISO or BIN/CUE). Floppies support 800/1600 KB ADFS and common DOS raw
images through the SuperIO 765 and IOMD byte-DMA/FIQ path.

Media writes use persistent working copies under `system/riscpc/state/hdd/` and
`system/riscpc/state/floppy/`. Existing A3000 `.jemu-cow` HDD changes are included
on first import. Original images remain untouched; re-importing the same source
reuses the working copy. Floppy changes are saved on eject or normal disposal.

Audible system sound is not implemented yet. Sound DMA currently supplies the
handshake used by the ROM self-test.
There is no host filesystem shortcut or fabricated Desktop.

The local `RISC_ROMS/37Boot/!Boot` folder is suitable for RISC OS 3.70+ and can
provide additional disk-based boot resources. It is not currently installed.
Keep original archives to preserve RISC OS file
types and metadata when preparing a future disk image.

The local ROM371 passes the ROM's 32-bit additive checksum. The supplied ROM370
does not, so only the unmodified ROM371 is packaged. Neither source ROM is
patched to bypass its self-test.

Validation: `RiscPCCoreTest` checks banking/SPSR/IRQ return, MMU access
permissions and PS/2 wire delay. `RiscPCDesktopTest` boots the original ROM
through cold start and reset and saves framebuffer screenshots; both finish
with zero MMU aborts. `RiscPCPackageSmoke` checks the packaged model/ROM/debugger.
`RiscPCATATest` covers native geometry, sector reads/writes and ATAPI data/mode
commands. `RiscPCFloppyTest` checks FIQ byte transfers and persistent writes.

References (hardware behaviour and native OS startup):
- https://github.com/riscoscloverleaf/rpcemu
- https://github.com/barryc-ro/RiscOS_371
- https://www.riscos.com/ftp_space/370/files/

Performance update: ARM710 dispatches IOMD ticks every 20 clocks; memory and
VIDC20 use direct array fast paths. Video output now follows native VIDC20
dimensions (including 640x256, 640x480 and 800x600), with EDT window resizing
and automatic downscaling disabled. Original ZIP retained in jemu_update.zip;
pre-merge Java sources are backed up in build/pre-user-update/src/.

MODE 12 retains a native 640x256 framebuffer and uses SCALE_1X2 for a
640x512 display. The 640x480 and 800x600 profiles retain SCALE_1.
