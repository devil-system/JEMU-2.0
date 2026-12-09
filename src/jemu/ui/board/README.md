# Optional Board 3D

Second main tab in both debugger interfaces. All board labels are English.
Drag to rotate, wheel to zoom, click for details, double-click or Reset view
to restore the camera. There is no removal button.
The Mnemonic-inspired view uses a navy PCB grid, readable screen-aligned labels,
contact pins, luminous traces and per-package read/write activity bars. The
whole package lights blue for reads, red for writes and purple for both.

## Coverage

SNES now has separate VRAM, CGRAM, OAM, DMA and HDMA nodes. PPU array accesses
are counted at their actual implementation sites (VRAM/CGRAM words and OAM
bytes; resets excluded). These are implementation accesses, including cached
renderer reads and read-modify-write operations, not cycle-exact hardware fetches.
DMA/HDMA paths distinguish A-bus memory and B-bus targets (PPU, APU, WRAM,
other I/O); HDMA table/indirect-address reads are included. Nested HDMA does
not change DMA attribution because events are emitted at individual calls.
Optional Super FX, SA-1, DSP-1 and S-DD1 nodes count actual mapped cartridge
interface calls, including S-DD1 decompressed DMA bytes; fallback reads are
excluded. They stay idle when absent and report cartridge presence in details.
Internal coprocessor instruction execution/local memory is not inferred from
these interface counters. SNESBoardBus subscriptions exist only while visible.
SNESBoardPathsTest exercises these routes; SNESBoardRenderParity compares
eight PPU modes and memory/DMA results with the previous jar.

Amiga custom-register accesses are counted at AmigaChipset (aggregate chip
group, not separate Agnus/Denise/Paula DMA). Atari ST counts Shifter register,
palette and resolution accesses and the actual shared AY sound core. SNES
counts PPU register accesses and CPU-side APU communication ports. These
direct hooks use I/O BUS as their source: CPU, Copper and DMA origins are not
distinguished. Internal audio synthesis and complete video/DMA traffic are
not covered. RegisterBusActivity is an optional UI-independent observer helper.

C64 has a custom layout with bank-aware CPU accesses and separate VIC reads.
Other systems get their own logical layout from the actual machine's hardware
objects, including devices not registered in getDevices(). The inventory is
created only when the board is opened (up to 24 components). These layouts
are not physical PCB reconstructions.

CPC includes Gate Array, CRTC, PPI, PSG and FDC with mapped port targets.
Video memory transfers are separately observed for CPC Gate Array (two bytes
per fetch), Enterprise NICK (reads and writes), and C128 VIC-II (reads).
These links terminate at the logical MEMORY / BANKS node; C128 video ROM/RAM
are not split. Optional VideoBusActivity observers detach with the tab.
Hooks in GateArray/EnterpriseNick depend only on the UI-independent core helper;
they can remain when the board package is removed.
CPC PSG register reads/writes are observed separately at CPCPSG and shown on
PPI -> PSG, including indirect PPI control-line writes. Observers detach with
the hidden tab and ignore calls outside the emulation thread. A sustained
tone need not cause register traffic; these indicators are not audio meters.
MSX routes VDP, PSG, keyboard reads and slot selection to their exposed targets.
Core chips in CPC, Enterprise, SAM, MSX and C128 are ordered by family rather
than Java field declaration order; additional devices follow the core chipset.
Enterprise decodes NICK, DAVE and FDC port attempts. SAM decodes ASIC,
SAA1099, FDC and speech ports. C128 and other systems show their own
components and sampled status. Generic counters cover the common Processor
memory/port API only: CPU-specific direct paths, DMA and internal chip-to-chip
traffic are not automatically instrumented. Idle does NOT prove no activity.

N64 has a dedicated logical RCP layout. PI and SI DMA transfers and completed
AI buffers drive measured links. PI directions are counted separately even
when both occur between refreshes. These count transfers, not bytes. CPU,
RSP, RDP and VI accesses are not instrumented. Opening the tab establishes a
fresh counter baseline; hidden activity is not replayed. Diagnostic DMA
counters remain in N64Memory when the optional board package is removed.

MEMORY / BANKS is a logical CPU address-space target; RAM, ROM and MMIO are
not separated in generic models. I/O BUS collects unknown routed ports.
Uninstrumented connections stay dim. C64 retains its more detailed mapping.
Read = blue, write = red, both = purple. Counters update every 50 ms. Moving
marks illustrate aggregate direction, not individual bus cycles. Live state
is not an atomic snapshot. Active telemetry consumes host CPU time but does
not add emulated cycles. Debugger reads and stepping outside the emulation
thread are excluded.

## Lifecycle

Only a selected, showing board in a non-minimized window polls or subscribes.
Tab changes, hiding/minimizing/closing the window, panel removal and system
changes detach observers. Restoring the view subscribes again. Multiple
debuggers have independent subscriptions. Active CPU changes rebuild the model.
No device registers are read through destructive I/O methods for status display.

## Remove from the project

- Disable with -Djemu.debugger.board=false.
- Remove the entire jemu.ui.board source package AND compiled classes from the
  JAR. The optional reflection blocks in both debuggers can remain or be removed.
  Perform a clean build to avoid stale classes. Build scripts include the
  package only when it exists.
- Small UI-independent telemetry hooks in C64, VICII and Processor, and routing
  metadata getters in DeviceMapping, may remain inert without observers.
  For complete source removal, remove the marked observer fields/methods and
  their boardAccess/boardPort calls. No memory wrapper is installed.

## Tests

tools/BoardSystemsTest.java checks actual CPC, Enterprise, SAM, C128 and N64
inventories and Z80 memory/port routing. BoardVisibilityTest.java checks actual
Swing tab/window/minimization lifecycle. BoardTrafficTest.java checks C64
banking, VIC reads and multiple observers. BoardViewSmokeTest.java checks
rendering, picking, English controls and the hidden-panel guard. These are
targeted tests, not exhaustive compatibility testing of every machine.
