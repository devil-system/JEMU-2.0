# Classic CPC snapshots

The classic CPC core handles CTRL+F5 directly and saves an uncompressed `.sna` snapshot. The emulator stops at an
instruction boundary, copies CPU registers, Gate Array/palette, CRTC, PPI,
AY registers and every installed physical RAM bank, then resumes if it was
running. Only after this capture does the native save dialog open. Cancelling
the dialog discards the capture; the filename gains `.sna` if necessary.

RAM size is automatic: stock CPC 464/664 use 64 KiB, CPC 6128 uses 128 KiB.
The current RAM implementation also supports up to 576 KiB of installed RAM.
Dense layouts use SNA v2 (256-byte header plus RAM); sparse expansion layouts
use SNA v3 MEM chunks. Loading restores the saved RAM layout and handles the
16-bit memory-size field. The format stores the hardware registers supported
by the existing classic CPC loader; it does not preserve disk-controller,
tape transport or exact sound/raster phase. CPC Plus is a separate core.

Regression entry point: `jemu.system.cpc.CPCSnapshotRegressionTest`.

## Rolling bug recording

CTRL+F9 starts a fresh in-memory recording. Every second CRTC VSync triggers one SNA,
captured just after the current Z80 instruction finishes so the CPU state
is reloadable. This is independent of rendering, frame skipping and warp.
A fixed ring buffer retains only the most recent 20 frames (about 0.8 seconds
at 50 Hz). Enter stops the recording and opens a ZIP save dialog. The ZIP is
built before the dialog opens and contains `frame_01.sna` through
`frame_20.sna`, oldest first. Stopping early exports the available frames;
stopping before the second VSync reports that no frames exist. Cancelling
discards the recording. A new CTRL+F9 starts afresh. The game keeps running.

The hotkeys and dialog belong to CPC.java; GateArray.java supplies the actual
VSync-start signal. JEMU.java and other system cores need no changes.
