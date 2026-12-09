# JEMU Nintendo 64 core

Clean-room, pure-Java N64 core integrated into JEMU. No copyrighted IPL3/PIF ROM or game is included.

## Implemented

- JEMU registration as **Nintendo → Nintendo 64**
- `.z64`, `.v64`, `.n64` and `.rom` loading with automatic byte-order normalisation
- 8 MiB RDRAM; cartridge, SP DMEM/IMEM and PIF RAM mapping
- VR4300 interpreter:
  - common 32/64-bit MIPS III integer and branch instructions
  - delay slots, HI/LO multiply/divide operations, LL/SC
  - COP0 register access, Count, external interrupt entry and ERET
  - COP1 register transfer, scalar single/double arithmetic, conversion, comparisons and branches
  - JEMU breakpoint/step support
- N64 MMIO and interrupt controller:
  - MI interrupt/mask handling
  - VI, AI, PI, SI, SP and DP register blocks
  - PI cartridge-to-RDRAM DMA
  - SI PIF DMA and SP memory DMA
- Joybus controller protocol:
  - controller identification and input polling
  - Controller Pak read/write and CRC
- Keyboard controller mapping:
  - D-pad: cursor keys
  - A/B/Z: `X`, `C`, `Z`
  - Start: Enter
  - L/R: `A`, `S`
  - C buttons: `I`, `J`, `K`, `L`
  - analogue stick: `T`, `F`, `G`, `H`
- VI scan-out for RGBA5551 and RGBA8888 framebuffers
- RSP execution core:
  - scalar MIPS instruction set, delay slots, COP0 register access and BREAK/interrupt handling
  - SP status/PC registers and cooperative CPU/RSP scheduling
  - vector register transfers and the common multiply, accumulate, add/subtract, compare and logic operations
  - byte/short/long/double/quad vector memory transfers
- CIC detection for 6101/6102, 6103, 6105 and 6106 boot code, including PIF seed state
- VR4300 unaligned LDL/LDR/LWL/LWR and SDL/SDR/SWL/SWR operations
- Expanded software RDP command processor:
  - variable-length RDP command DMA
  - color/texture image, scissor, tile and tile-size state
  - TMEM transfers through Load Block, Load Tile and Load TLUT
  - RGBA16/RGBA32, intensity and intensity-alpha nearest-neighbour sampling
  - clamp, mask, mirror and shift texture coordinates
  - textured rectangles, flipped textured rectangles and edge-equation triangle spans
  - fill and primitive-color raster output
- Cartridge save media:
  - SRAM bus mapping and bidirectional PI DMA
  - 4K/16K-style EEPROM Joybus reads/writes
  - automatic `.sra` and `.eep` load/save persistence
- Dependency-free tests for ROM formats, endian memory, CPU integer/COP1 execution, RSP execution/interrupts, bidirectional PI/SI DMA, Joybus, SRAM, RDP fills, textures and triangle spans

## Important boot/rendering corrections

- Corrected the previously reversed SP DMA directions (`SP_RD_LEN` is RDRAM → SP, `SP_WR_LEN` is SP → RDRAM). This prevented graphics microcode and task data from reaching the RSP and was a concrete cause of non-booting games and corrupted output.
- Added multi-row SP DMA length/count/skip handling and register progression.
- VI source height now comes from `V_START` and `Y_SCALE` rather than scanning a hard-coded 480 source lines beyond typical 240-line framebuffers.
- VI active area, horizontal scale, RDRAM bounds, black blanking and live `VI_CURRENT` scanline behavior are handled.
- `VI_CURRENT` writes now acknowledge the VI interrupt without corrupting the current scanline.
- Added SYSCALL/BREAK exception entry, CACHE-as-coherent-no-op and unsupported-opcode diagnostics.

Run with `-Djemu.n64.debug=true` to print a status line every 60 frames containing VR4300 PC, VI state, RSP state, MI interrupts and the last unsupported CPU instruction.

## Accuracy milestone: virtual memory and triangle attributes

- Added a 32-entry VR4300 TLB with ASIDs, global entries, variable page masks, valid/dirty checks and mapped virtual-address translation.
- Implemented `TLBR`, `TLBWI`, `TLBWR` and `TLBP`, including Random/Wired behavior.
- Added TLB refill, invalid and modification exceptions with BadVAddr, Context, EntryHi, Cause, EPC and refill/general vectors.
- Corrected branch-likely behavior, including annulled delay slots for integer, REGIMM and COP1 branches.
- Expanded RDP triangles with interpolated RGBA shade coefficients, texture-coordinate derivatives, primitive/texture modulation, Z-image setup and approximate depth compare/update.
- Added automated TLB translation coverage to the Java-8 core tests.

## Compatibility status

This milestone can execute CPU-driven N64/homebrew code, run initial RSP microcode, communicate with Controller 1, move cartridge/PIF/SP/save data through DMA, service hardware interrupts, persist SRAM/EEPROM, write framebuffers directly, rasterize basic triangle spans and draw TMEM-backed texture rectangles. Retail IPL3 variants are detected and receive their CIC seed state.

Retail compatibility is still incomplete. The new RSP is an interpreter foundation, but graphics microcodes also require exact vector edge behaviour and the complete RDP triangle/texture/blender pipeline. Remaining major work includes:

1. Complete RSP reciprocal, clipping and packed-vector edge cases plus microcode conformance tests
2. Exact RDP combiner, perspective correction, coverage, Z compression and blender behavior
3. Address-error, overflow, coprocessor-unusable and precise delay-slot exception metadata
4. AI sample scheduling/output
5. FlashRAM persistence and save-type database
6. Game-specific CIC boot-state validation and broader timing tests

## Build and test

The supplied archive has one unrelated pre-existing missing class referenced by `LauncherDialog.java` (`jemu.ui_retro.RetroJEMU`). To validate all available sources plus the N64 core:

```sh
find jemu -name '*.java' ! -path 'jemu/ui/LauncherDialog.java' > sources.txt
javac -source 8 -target 8 -encoding UTF-8 -d classes @sources.txt
java -cp classes jemu.system.n64.N64CoreTest
```

Expected output:

```text
N64CoreTest: all tests passed
```

## October 2026 review

The current fixes preserve Java 8 and the software rendering path:

- Texture rectangles keep their original S/T anchor after scissor clipping,
  including flipped rectangles. Derivative fractions accumulate before conversion
  to S10.5; truncating each step previously distorted small/negative increments.
- Implemented RSP SRV (all address/element alignments). Standalone VRCP/VRSQ
  ignore pending high-half input; only VRCPL/VRSQL consume it.
- VR4300 JALR captures its source before writing an aliased destination register.
- Disabling automatic frame skipping immediately clears a pending skipped frame.
- Reset and ROM replacement stop CPU execution before changing shared hardware;
  save flushing on disposal likewise occurs after stopping execution.
- RSP instruction words are mirrored as ints. Byte writes, CPU stores, wrapped
  IMEM DMA and reset refresh this mirror; DMEM transfers leave it unchanged.
- Aligned LQV/SQV transfer complete short lanes; NOP/vector execution bypasses
  unused scalar operand decoding.
- RDP coverage evaluation allocates no temporary per-pixel arrays. Fully covered
  interiors have an exact shortcut, including shade/Z interpolation. RGBA5551
  decoding uses lookup tables.
- VI reconstructs edges from a decoded colour/coverage halo shared across adjacent
  pixels. Non-AA modes decode directly to the output source. This preserves the
  old pixels (96 differential frames across formats, AA modes and memory bounds).

Validation: `N64CoreTest` and `N64RegressionTest`; the latter covers clipped and
flipped rectangles, fractional increments, aliased JALR, SRV alignments, divider
state, IMEM coherence and randomized coverage masks. The old VI test fixture
placed its six neighbours at the wrong sample positions; those positions are
corrected without weakening the colour assertion.

Build with `./Build_N64.ps1`, producing `JEMU_N64_test.jar`. By default it uses
`JEMU_RiscPC_test.jar` if available, retaining the latest Risc PC work; otherwise
it uses `JEMU.jar`. Both source archives remain unchanged. Test with:

```
java -Djava.awt.headless=true -cp "build/n64/classes;JEMU_N64_test.jar" jemu.system.n64.N64CoreTest
java -Djava.awt.headless=true -cp "build/n64/classes;JEMU_N64_test.jar" jemu.system.n64.N64RegressionTest
```

Diagnostic tools under `tools/` include a deterministic scene probe (fresh ROM
copies so saves cannot influence before/after comparisons), a VI benchmark and
VI differential test. Measurements are host/workload dependent: the 1500-frame
VI fixture took 4.599 s before and 3.743 s after on this host, with identical
hash 727aef7fd1f98cc1. This is a scanout benchmark, not an overall FPS claim.
Retail start-sequence comparisons use Super Mario 64, Mario Kart 64 and Xena;
these are not full-game compatibility certification.

Remaining limits: approximate RDP timing/depth/blending/VI pipeline, incomplete
vector memory/opcode corner cases and incomplete precise VR4300 exceptions.
CPU and RSP remain interpreters. GPU acceleration requires an RDP renderer, not
merely displaying the completed framebuffer through OpenGL. LWJGL 3 supports
Java 8, with lwjgl3-awt available for Swing/AWT integration; no new native
library dependency is introduced by this update.

Implementation references consulted (behaviour, no wholesale code port):
- https://github.com/ata4/angrylion-rdp-plus/tree/master/src/core/n64video
- https://github.com/ares-emulator/ares/blob/master/ares/n64/rsp/interpreter-vpu.cpp
- https://www.lwjgl.org/guide
- https://github.com/LWJGLX/lwjgl3-awt

A later Mario Kart 64 race comparison (2,500,000,194 emulated cycles,
1,333 VI frames, 953,283 RDP commands) retained framebuffer hash
9c13d400f4673341 and PC 80000594. The timed second half took 21.538 s
before versus 20.155 s after (about 7% higher throughput, 58.01 vs
61.99 emulated MHz). This remains below the nominal 93.75 MHz target;
it is not an all-game or sustained real-time performance claim.

## N64-only threaded audio output

`N64SoundPlayer` now extends `SoundPlayer` directly. The emulation thread
batches signed, little-endian PCM16 stereo into a bounded ring; only the
`N64 PCM output` worker calls `SourceDataLine.write`. No shared JavaSound,
Amiga, PC, CPC or other system audio classes were changed.

- 256-frame staging blocks; 8192-frame queue; 1024-frame start/recovery prefill.
- A full queue discards the oldest complete frames rather than waiting on the
  host device. Queue size and latency therefore cannot grow indefinitely.
- An empty host buffer returns to prefill; old sample fragments are not replayed.
- Reset/stop discard partial/queued samples and post a generation change. The
  worker flushes the native line before output from the new generation.
- Closing the line releases a blocked native write, then the worker is joined.
- Device unavailability/failure leaves emulation running without audio output.

Pacing now uses monotonic host time and actual emulated frame/cycle progress,
including batched idle cycles. Host playback positions and audio update counts
are not the CPU master clock. Disabling audio therefore no longer implicitly
removes the speed limiter. Under load, at most one consecutive VI presentation
is skipped. No per-frame audio flush is used to catch up. Normal host PCM
content and guest AI DMA/IRQ timing are retained; no time stretching is applied.
A CPU too slow to generate samples in real time can still underrun.

`N64SoundPlayerTest` covers blocked-device isolation, bounded overflow,
partial native writes, exact PCM16 byte order, guest AI output, reset epochs,
stop/restart, underflow prefill, disposal during a blocked write, unavailable
hardware, long-session pacing and bounded frame skipping. Ten repeated runs
passed. `N64CoreTest` and `N64RegressionTest` also pass.

Native quiet-output smoke: 44100 frames, zero drops/underruns, worker terminated.
Identical 30-frame pacing smoke with silence: audio disabled 0.498 s; audio
enabled 0.507 s; 22049 generated samples in each, zero drops/underruns.
These are output/pacing checks, not retail-game FPS measurements.

JavaSound blocking/lifecycle reference:
https://docs.oracle.com/javase/8/docs/api/javax/sound/sampled/SourceDataLine.html

## REGIMM decoder correction

Opcode 1 now distinguishes its eight branch forms from the immediate traps
TGEI/TGEIU/TLTI/TLTIU/TEQI/TNEI (rt=8,9,10,11,12,14). A true trap raises
Cause.ExcCode 13; a false trap falls through without creating a delay slot.
Unsigned comparisons still sign-extend the immediate to the 64-bit GPR width.
Reserved selectors, including 13 and 15, raise Reserved Instruction (10).
Existing branch, branch-likely and link behaviour is retained.

The regression reproduced the old bug before correction. It covers 400 cases:
300 signed/unsigned immediate-trap comparisons, 80 legitimate branches,
18 reserved selectors and two traps within an existing branch delay slot.
The latter also check Cause.BD/EPC and preservation of a pending branch target.
Reference: https://github.com/ares-emulator/ares/blob/master/ares/n64/cpu/interpreter.cpp
