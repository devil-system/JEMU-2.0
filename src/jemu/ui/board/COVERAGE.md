# Board connection audit

Source inspection, 2026-11-06. This is not a claim of complete hardware tracing.

Update: W65C816 byte memory paths now emit CPU telemetry (also used by Apple
IIGS). SNES has a separate ARAM node, with APU/SPC RAM reads/writes and S-DSP
sample/echo reads/writes. IPL ROM and I/O are not counted as ARAM. PPU memory, DMA/HDMA origins and mapped cartridge interfaces are now instrumented; see README.md for units and limits.
Logical component inventory and live transfer instrumentation are separate.

Acorn update: ARM2 and ARM710 instruction/data paths are observed directly,
including ARM710's separate fetch bus. Archimedes IOC/VIDC and Risc PC
IOMD/VIDC20 register accesses are observed. Video/audio source reads include
direct-array fast paths and physical-byte fallback paths, counted as emulator
reads rather than electrical DMA cycles. Storage-device protocols and MEMC/
CP15 configuration are not separately traced. BBC/Electron now also have direct 6502 CPU, VIA/ULA, CRTC and SN76489 register coverage.

| System | Instrumented paths | Remaining gaps |
| --- | --- | --- |
| C64 | Bank-aware CPU targets; VIC RAM/character fetches | VIC color-latch reads; separate drive CPU/VIA/IEC traffic |
| C128 | Separate 8502/Z80 CPU memory/port observers; VIC fetches; VDC registers/private VRAM | Bank-aware MMIO target attribution; separate drive/IEC traffic |
| CPC | Common CPU/ports; PPI to AY; Gate Array memory fetches | Keyboard path through AY; separate disk-media traffic |
| CPC Plus | CPU/ports, PPI, actual ASIC cached video RAM reads | Separate sprite RAM and DMA-engine attribution |
| Enterprise | Common CPU/ports; NICK memory reads/writes; DAVE register accesses | Internal DAVE activity; separate disk-media and input-device paths |
| SAM Coupe | Common CPU/ports, decoded ASIC/FDC attempts, actual SAA register writes and ASIC video RAM reads | Internal SAA activity; keyboard/mouse paths |
| Amiga | Custom-register group; Gary chip-DMA words where Gary is used | Separate Agnus/Copper/Blitter/Denise/Paula origins; A1200 bus coverage must be checked independently |
| Atari ST | Shifter registers/palette/resolution and video RAM reads; AY; MFP; WD1772; Blitter registers and RAM bytes | Disk/audio DMA RAM traffic; ACIA/IKBD and disk-media paths |
| SNES | CPU; PPU registers and VRAM/CGRAM/OAM; APU/SPC and DSP ARAM; DMA/HDMA; mapped Super FX/SA-1/DSP-1/S-DD1 interfaces | Internal coprocessor execution/local memory and cycle-exact hardware fetches are not represented |
| N64 | CPU direct fetch/data paths; PI/SI DMA directions; SP DMA byte counts; VI RDRAM byte reads; RSP local instruction/data bytes; RDP RDRAM/SP accesses; completed AI buffers | RDP TMEM/local hidden metadata; PIF command target attribution |
| MSX | Common CPU API; VDP ports; actual AY registers; keyboard and slot-selection ports | Internal VRAM rendering and sound activity; disk/media paths; MSX2-specific decoding |
| Other systems | Generic CPU/port routing plus the family-specific hooks listed below | Internal transfers and optional peripherals are not universally traced |

Generic CPU-to-chip lines are logical candidates, not evidence that every
access reaches a hook. The inventory is capped and does not recursively expose
all nested hardware. Some direct hooks use I/O BUS because their caller can be
CPU or DMA; the source is deliberately not guessed. Counters measure accesses,
not audio amplitude or electrical bus cycles. A sounding oscillator may have
no new register writes.

## Additional family hooks

- CPU direct paths: MC6502, CP1610, LR35902 interrupt-register accesses,
  ARM7TDMI GBA memory fast paths, I486Base and R4300i. Events count original
  bus API calls, not normalized bytes or electrical cycles.
- Shared register devices: SN76489, PPI8255, VIA6522, R6522, Basic6845,
  WD1770 and UPD765A. GenesisPSG's independent override is included.
- NES PPU/APU, Game Boy APU, MSX TMS9918 and MSX2 VDP (including legacy
  V9938), TI99 VDP, SMS/Game Gear and SG1000 VDP register interfaces.
- Atari 2600 TIA/RIOT; Atari XL ANTIC/GTIA/POKEY/PIA; VIC-20 VIC6560;
  Oric VIA/disk; Apple II Disk II; Apple IIGS DOC/ADB/IWM/SmartPort/Disk II;
  Intellivision STIC/Intellivoice; Mega Drive VDP/controllers/PSG;
  CoCo PIA and A5105 GDC/VIS register interfaces.
- Register/video observer sources are discovered by interface as well as
  device type/name, including directly owned memory-bus components.

All registered variants receive the generic model, but this does NOT mean
all of their internal DMA, rendering, storage-media and coprocessor paths
have been connected. Remaining specific gaps above are still open.

Validation: all 123 registered variants pass structural construction and
attach/detach checks. Twelve real chip API tests cover event directions,
thread filtering and detach; CPU tests cover direct values/counts and the
6502 timing regressions. These are not full boot/gameplay tests.

## DMA continuation

- GBA: register accesses and actual 16-/32-bit DMA memory-bus transfers,
  including sound FIFO bursts. The memory link is the mapped bus: FIFO writes
  are included there, not claimed as physical RAM writes. CPU counters remain
  separate. Counts are bytes rather than API calls.
- Atari ST: Blitter register accesses, source/destination RAM reads and RAM
  writes. Out-of-range accesses returning zero do not count as RAM transfers.
- Spectrum Next: DMA register stream and actual RAM transfers, in immediate
  and prescaled paths. I/O transfers are excluded from the RAM link.
- N64: SP DMA in both directions, including row count, stride and IMEM/DMEM
  selection. RSP-to-RDRAM counts writes; RDRAM-to-RSP counts reads. Counts are
  bytes, unlike the existing PI/SI completed-transfer counters.

Validation: BoardDmaTest triggers real operations through registers, checks
results and byte counts, confirms CPU separation and hidden-board detach.
BoardN64Test checks SP bank/stride copies and both directions. BoardDmaParity
produces identical RAM hashes and CPU cycles with the old and new production
classes (-5803966559276228084 / 0,24,0). The ST result intentionally preserves
its existing source-pipeline behavior; this work changes observation only.

## Video-memory continuation

C128 VDC8563 now observes port accesses, private VRAM reads/writes and display
snapshot reads. A dedicated VDC VIDEO RAM node prevents attribution to the
C128 CPU RAM. Counts reflect implementation accesses, not electrical cycles;
copying RAM into the display snapshot is not a second bus transfer.

N64 VI now observes 16-/32-bit framebuffer reads and the extra RGBA32 coverage
byte reads. The VI-to-RDRAM link excludes hidden RDP coverage metadata, cache
reads, clears and invalid/out-of-bounds fetches. Skipped frames do not create
synthetic activity. RDP rendering and internal RSP execution remain open.

BoardVideoMemoryTest exercises VDC block copy/readback and N64 scanout in four
16-/32-bit AA/divot configurations, observer detach, and C128 board rendering.
The baseline and instrumented builds produce identical combined hashes:
1147775895. Existing DMA and visibility tests also pass.

## N64 RCP continuation

RSP local instruction fetches count four bytes per executed instruction;
scalar DMEM and vector load/store operations count transferred bytes, including
aligned vector fast paths. A separate SP IMEM / DMEM node distinguishes local
memory from RDRAM DMA. Diagnostic captures and register getters do not emit
memory events.

RDP direct RDRAM command, texture, framebuffer and depth reads/writes are now
observed at the actual access paths. Commands fetched from SP memory use a
separate RDP-to-SP link. Non-RDRAM fallback accesses are not counted as RDRAM.
TMEM/cache accesses and hidden coverage/depth metadata remain uninstrumented.
Counts describe implementation bytes, not electrical bus cycles.

BoardRcpTest runs a six-instruction scalar/vector program and real fill commands
from RDRAM and SP memory. It checks output, read/write counts and detach. The
baseline and instrumented build agree: hash -743493128970388563, RSP PC 24,
register value 4660. Existing SP DMA and board visibility tests still pass.

## Multiple-processor continuation

SystemBoardModel now attaches to each discovered secondary Processor, with
separate memory and I/O links and per-processor PC/cycle details. A secondary
CPU is no longer drawn as a peripheral accessed by the primary CPU. Generic
memory links represent the mapped memory bus (RAM, ROM and MMIO combined).

The C128 uses the actual 8502 as primary board CPU and shows its Z80 separately;
the software dispatcher is not displayed as hardware. The 6502 core is correctly
labelled MOS 8502 for this machine. Mega Drive's secondary sound Z80 now has its
own bus activity as well. No CPU execution/timing implementation was modified.

BoardSecondaryCpuTest exercises actual bus reads/writes on both C128 cores and
the Genesis Z80, thread filtering, detach and repeated start. Existing system,
VDC/VI rendering-parity and visibility tests pass.

## Hidden-panel performance audit

BoardIdleTest checked C64, C128, CPC, SNES, N64 and GBA: construction does not
attach observers, stop removes all discovered CPU/register/video/custom-bus
observers, and repeated open/close does not leak subscriptions. Swing lifecycle
tests confirm no polling and a stopped timer for unselected tabs, hidden windows,
minimized frames and disposal. BoardView has no independent animation timer.

Repeated stop on C64/N64 models is now idempotent without rebuilding listener
arrays. BoardTelemetry.ENABLED uses the existing -Djemu.debugger.board=false
startup setting in the CPU, shared chip buses and custom C64/VIC/CPC/SNES hooks,
not just the UI. Its startup-constant guard permits JIT elimination of disabled
observation code. The flag must be set before startup; it is not a live toggle.

With the board available but hidden, a volatile empty-observer check still
remains at instrumented access points. Absolute zero overhead is NOT claimed.
A warmed-up mixed CPU/video/register/SNES microbenchmark (5 million iterations)
allocated zero bytes and emitted zero callbacks in both modes. One local run
measured 2.80 ns/iteration hidden versus 1.58 ns fully disabled. These are micro-
benchmark observations, not a guarantee about emulator FPS or other systems.

## Sound-interface continuation

Shared YM2612 (including Mega Drive's subclass), Enterprise DAVE and SAM SAA1099
now emit actual register access events. SAM accesses discarded during ASIC
startup do not produce SAA events. Address and data/register writes are counted
at their real entry points without counting writeData twice.

GBA APU PSG, wave-upload, master-enable, status and FIFO interfaces are observed.
A separate SOUND FIFO A / B node counts accepted bytes and timer-driven consumed
bytes. Dropped full-FIFO writes, empty reads and reset zeroing are excluded.
These counters show real access activity, not output volume or oscillator ticks.

Register/thread-filter/detach tests pass for YM2612 and DAVE; the SAM integration
test waits until ASIC startup has elapsed. BoardSoundFifoTest checks full/empty
FIFO behavior, resets and detach. All new hooks use the existing startup-disable
guard and observer lifecycle. Sound generation behavior is unchanged.

## Disk-image continuation

WD1770, UPD765A, Atari ST WD1772 and SAM FDC now expose a separate media bus.
The generic board discovers these sources and creates controller-to-media
links, not CPU-to-media links. Controllers with multiple drives aggregate
activity; SAM has separate controllers and thus separate media nodes.

Reads count non-null sector buffers returned from the image API. Writes count
bytes submitted through that API, not confirmed host-file writes (the existing
API returns void). UPD765 write-buffer preparation also reads the image and is
counted accordingly. ID scans, motor rotation, format/track-level operations,
host-file persistence and individual-drive attribution are not universally
traced. C64/C128 1541/1571 IEC and drive-CPU paths are still separate open work.

BoardMediaTest exercises sector transfers against disposable in-memory images
for CPC, Enterprise, Atari ST and SAM. It checks data, 512-byte read/write counts,
media links and detach. System topology/rendering and idle-observer tests pass.
The new helper uses BoardTelemetry.ENABLED, preserving the complete-disable
setting and allocating no per-transfer event objects.

## 1541 / 1571 drive processors
C64 and C128 now attach separate drive CPU observers while the board is visible. Drive-local RAM, ROM reads, VIA1 and VIA2 accesses are routed separately; 1571 WD1770 and CIA registers have their own routes. Register mirrors count as accesses. Debugger-thread reads are filtered and all drive observers detach on stop. IEC line transitions, GCR media operations and fast-serial transfers remain uninstrumented. BoardDriveTest verifies real CPU reads/writes, routing and lifecycle; both existing IEC timing regressions pass.

### IEC output signals and rotating GCR stream
C1541/C1571 now expose an optional DriveBoardActivity observer. Host ATN/CLOCK/DATA output edges and drive CLOCK/DATA output edges are counted separately at updateIEC; these are output-state transitions, not decoded bytes or resolved open-collector line transitions. No polling via the UI, no baseline tracking without listeners. Opening/reopening establishes a fresh baseline. Fast serial SRQ remains open.
GCR reads count actual track cells (including sync markers); writes count only bytes placed in the track buffer, excluding write-protected attempts. They are separate from disk-image sector telemetry and do not certify persistence. 1571 MFM media transfers remain open.
Board footprints/projection now accommodate added drive components. DriveBoardActivityTest covers both drives with telemetry enabled/disabled; BoardDriveTest covers model routing and detach; IEC timing and BoardViewSmokeTest pass. The smoke test now checks the startup-only disable flag in separate JVMs.
