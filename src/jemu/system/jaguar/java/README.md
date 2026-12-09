# Jaguar Java port -- bring-up build, 2026-12-06

The Jaguar runtime executes entirely in the JVM. No EXE, JNI, native library,
child process or OS/architecture check is involved. `JaguarProcess` retains its
historical class name/API but is now an ordinary in-process Java core session.
The Virtual Jaguar C/C++ tree under native/jaguar is a development reference.
Its test oracles are not shipped or invoked by the Java runtime.

Implemented: JEMU 68000 adapter, GPU/DSP ISA and two register banks, delayed
branches and flag-bank retirement, local RAM and GPU mirror, interrupts, TOM
bitmap/scaled/branch/GPU/stop object lists, CLUT/CRY/RGB scanout, scalar blitter
address generators and LFU, JERRY timers/SSI/DAC, controller/keypad, EEPROM,
legacy GameDrive bank probe and page mapping, JavaSound frontend and snapshots.

This is NOT compatibility parity with the previous native backend yet:

- Blitter Z-buffer and bit-comparator paths need further porting. Gouraud and
  source shading are validated for BIOS 16-bit paths; wider cases remain.
  Phrase-level clipping at the left edge differs in some OP cases.
- GameDrive SPI/GDBIOS/SD services are not ported, only legacy direct banking and
  the page/write-enable backdoor. No CD-ROM, link or second controller.
- Retail cartridges now boot through the extracted Series-K ROM. ABS/COF
  executable loading is still not implemented.
- Video uses NTSC setup and active-width cropping up to 352x240; wider
  high-resolution/interlace behavior needs broader validation.
- All 64 instruction slots are decoded for both RISC types, but this is an
  instruction interpreter, not a fully cycle-exact hardware pipeline/bus model.

Confirmed visually: Outrun reaches the driving demo with audio; Towers II reaches
its first dungeon after character selection; Doom boots with image/audio. Towers
entry is exercised for 1,200 fields and a saved dungeon state replays input,
image and audio exactly. This is not a claim that every game is playable.

The Towers entry crash came from a zero-inner-count blit treated as 65,536
pixels. The reference terminates at the first counter underflow (one phrase
write in this case). The oversized copy wrapped into exception vectors and
interrupt code. The boundary regression compares all 2 MB of RAM to the native
oracle. RISC external unaligned loads now also match the reference cases.

A core fault writes a separate cartridge-named `.crash.jgs` and `jaguar-java.log`.
It does not replace the ordinary quick-save. Ctrl+F5 remains available after a
core fault; the already corrupted snapshot is diagnostic, not repaired gameplay.

Checks:

- 8,192 fixed-seed GPU/DSP reference cases: both banks, PC, flags, division,
  matrix pointer, local loads/stores. Native shift-by-32 C undefined behavior is
  excluded from the oracle and checked separately against the documented range.
- 240 non-clipped OP scanlines across 1/2/4/8/16/32-bit data, scaling, reflection,
  transparency/RMW and source writeback; a real Outrun object-list scanline too.
- Actual controller MMIO, endian/mirrors, EEPROM clocks/write/read, IRQ latch/ack,
  GameDrive writable bank15 snapshot, self-JR fast-forward and shift32 tests.
- Outrun snapshot replay in a fresh core: 120 fields with identical image, PCM and
  68000 PC. Corrupt restores are refused. Ctrl+F5/F9 tests pass without dialogs.

New snapshots have a JGJ1/version1 payload inside the existing checked .jgs
container. They include RAM, CPU/RISC state, devices, clocks, frame preview and
all16MB of GameDrive SDRAM when fitted. Native-backend snapshots are rejected
with an explanatory message. User files are never migrated or deleted.

Outrun headless benchmark, JDK8, 1200 warm-up +600 measured VSyncs:
RAM accessor baseline46.19 VSync/s; direct GPU/DSP RAM66.81 VSync/s (8.981s,
111.2% of60.054). Not a guarantee for other scenes/hosts; no UI timing included.

Build from the project root: `python build/jaguar/build_java.py` (JDK8+ on PATH or
JAVA_HOME). Produces JEMU-Jaguar-Java.jar without the Jaguar executable resource.
The shared68000 adds only instruction-boundary state accessors; the rest of the
project is not rebuilt. Keep the prior JAR for native-state/reference testing.

Ported algorithms/tables retain GPL-3.0-or-later notices and upstream attribution.
See native/jaguar/vendor/LICENSE for the license text and original source.

## JavaSound frontend correction

The original synchronous SourceDataLine.write could add25-30ms per field in
Towers II, beyond the core's17ms, reproducing a19-22VSync/s frontend average
and explaining why headless measurements were misleading for normal use.
Only host audio delivery now runs on a daemon worker, with a four-field bounded
queue. Emulated CPU/GPU/DSP and audio clocks remain on the emulation thread.
The worker writes only currently available driver-buffer space, polling at1ms
when full. Producer writes never wait on the driver; overload discards the
oldest queued field rather than accumulating seconds of lag. Reset/load flush
queued audio and change its generation. Closing the line releases a pending
write. A badly lagging frame pacer also no longer inserts a fresh sleep.

Real visible Display +JavaSound test, Towers II first600fields:51.4VSync/s
average, core16.93ms, host audio enqueue0.01ms, display1.60ms, pacing0.90ms.
This is not a claim of full60VSync/s in every scene. The previous66.8Outrun
number measured the headless core in another game, not this frontend path.
JaguarAudioTest checks a deliberately blocked sink, queue bounds, flush,
PCM ownership/endian/order and close; Outrun state replay remains exact.

## Doom performance and audio (2026-12-06)

Local RISC RAM loads/stores use fixed-width big-endian accesses; MOVEI literals
are fetched directly from local instruction memory. A NOP branch-delay slot
avoids recursive dispatch without changing retirement, instruction or cycle
counts. Recognized MOVEI/LOAD/OR/JR/NOP polling loops can advance whole iterations
within the current scheduler budget. Only ordinary local/DRAM reads qualify;
MMIO is excluded. A constant-store prefix qualifies only if the local word
already equals the constant and is outside the loop code. Pattern bytes are
validated on every use, so self-modifying code needs no cache invalidation.
No CPU/device timeslice is enlarged and no emulated clocks are skipped.

The host JavaSound line now starts after approximately 80 ms of PCM prefill;
a drained line is stopped and refilled before restart. The line capacity is
32 KiB and the host queue remains bounded to four fields. This smooths host
jitter but cannot compensate indefinitely when the emulator runs below real
time. Reset/load flush both queued audio and the playback prefill state.

Validation includes scalar/optimized snapshots and PCM/image comparison, loop
entry/budget boundaries, the 8,192 RISC oracle cases, JavaSound prefill and
underrun recovery, plus the existing dungeon-entry/save and audio worker tests.

The Jaguar frontend now keeps the full 352x240 core image and copies pixels
without resampling, including savestate previews. `getDisplayScale` supplies
2x2, producing a 704x480 image at the default window size. The OP scanout still
maps hardware horizontal timing to this fixed 352-column capture surface.

## Power Drive pacing and short RISC waits

The frontend uses the SourceDataLine played-frame position as its pacing clock,
with a bounded 100 ms PCM lead. Wall-clock pacing is the fallback without a
working audio clock. A stalled driver cannot hold the core indefinitely. No
GPU/DSP/device clocks are changed and the producer never waits in a driver write.

Two further local/DRAM polling forms are collapsed only within the existing
scheduler budget: LOAD/CMPQ-zero/JR-EQ/NOP, and CMP/MOVEFA/JR-EQ/ADDQT. The latter
updates its loop counter exactly, including overflow; both comparisons and the
alternate-bank value must already agree. MMIO polling is excluded. Dedicated
scalar-equivalence tests cover entry points, exit values and short budgets.

Measured from the same first-race Power Drive state (300 fields, real JavaSound
and Display): previous build 10.6 VSync/s, 92.56 ms core/field; optimized build
29.4 VSync/s, 32.22 ms core/field. This remains below real time during racing;
audio pacing does not remove that CPU cost. Startup sequence reaches ~59 VSync/s
without recorded underruns/dropped packets. Logs live under build/jaguar/
(power-race-before.txt, power-race-after.txt, power-fastwait.txt).

## GPU object release correction

GPU-object handling now matches the native OP path: any write to OBF releases
the OP, including a zero value. The former value-bit polling incorrectly spun
up to 16,384 extra GPU cycles after an ISR had already returned. The release
wait is now bounded to 4,000 cycles in steps of 16 and requires IRQ3 enabled,
as in the native reference. A zero/one release test executes the following STOP
object in both Java and native tests. Existing snapshot layout is unchanged.

From the same first-race Power Drive state (300 fields with real audio/display),
this correction improves the preceding 29.4 VSync/s / 32.22 ms core result to
57.9 VSync/s / 8.53 ms core, with zero recorded audio underruns/dropped packets.
The earlier unoptimized Java build measured 10.6 VSync/s / 92.56 ms core.
This is a hardware-handshake correction, not a reduction in requested CPU speed.

## Embedded firmware and active viewport

The Series-K and Model-M 128 KiB boot ROMs and the 4 KiB JERRY wavetable were
extracted from the original Windows helper; each full array was located in the
EXE and compared byte-for-byte to the vendor sources. Runtime defaults to the
Series-K ROM, reset PC $E00008, rather than HLE cartridge entry. Resources are
packaged under jemu/system/jaguar/roms and mirrored in system/jaguar/rom. The
immutable BIOS/wavetable are mapped for both fresh boots and restored snapshots.
The state payload layout remains version 1; firmware is a fixed runtime resource.

Horizontal registers encode bit 10 as the second HP+1 half-line, not as 1024
extra clocks. Active width is (linear(HDE)-linear(HDB))/PWIDTH. AvP programs
HDB=$CB, HDE=$680, HP=844, PWIDTH=4: 320 pixels. A programmed $658 HDE yields
310. The tested Power Drive mode programs 346. These ordinary widths are
exported without resampling; the frontend resizes its native surface and retains
2x2 integer scale. No final RGB conversion/copy is done for discarded columns.
The hardware OP line buffer is retained so off-screen DMA/IRQ behavior is not
removed. Legacy high-resolution paths wider than 352 remain sampled to the
existing maximum surface and still require separate high-resolution work.

## BIOS 3D surface/Gouraud correction

The BIOS polygon blits use GOURD|PATDSEL ($00011008). B_I0-B_I3 writes now update
the correct pattern integer and source-fraction bytes; B_Z aliases use their
corresponding integer/fraction mirrors. The six 64-bit F-bus registers swap their
longword halves on writes. Register-fed pixel mode uses channel zero regardless
of destination X, whereas phrase mode selects the lane by X. Gouraud output
includes per-lane 24-bit fractional intensity, bounded intensity increments,
and independently advancing packed colour nibbles. These computed lanes remain
local to a blit, matching reference register readback. The previously black BIOS
3D ATARI surfaces are visible again. 112 input-sequence oracle cases compare all
2 MB of RAM and the source/pattern register bytes with the native blitter.

## Textured BIOS cube and fractional-step gating

The text/logo fix alone did not repair the later cube. Its texture draws now
include SRCSHADE intensity adjustment, checked against 19 captured native blits.
The actual disappearing-texture cause was the clear blit: UPDA1 applied a stale
fractional step even with UPDA1F clear, drifting out of the 128x128 destination
into the adjacent texture allocation. Integer and fractional update gates are
now separate. Phrase alignment also preserves the fractional X coordinate.
The native register mirrors (A1_FLAGS -> A1_PIXEL and A2_MASK -> A2_PIXEL), idle
status $805 and count-latch readback are matched. Eighteen reference cases cover
A1 step gating, adjacent RAM guards and pointer/readback; 112 Gouraud cases
remain passing. A boot regression specifically checks many nonblack textured
pixels/colours in the cube region, not merely the already-working ATARI logo.

## Transparency and bounded DRAM fill fast path

DCOMPEN source transparency now inhibits zero pixels even with a nonzero pattern
colour key. It compares the unshaded source, so a darkening operation cannot
turn an opaque pixel into a transparent one, or change which source matches its
colour key. The 8-bit phrase shade path updates the low byte of each 16-bit lane;
pixel mode uses the scalar low byte. Thirty-two native reference cases cover
8/16-bit pixels, source/destination compare, background writes and shading.

Pure repeating-byte PATD fills can use Arrays.fill only after all rows have
been checked as contiguous normal DRAM. MMIO, wrapping/mirror boundaries,
clipping, fraction updates and other command modes fall back to scalar execution.
Address and register progression stay identical to the scalar implementation;
270 tests compare RAM, GPU local RAM and registers across optimized/fallback
cases. Pitch and Gouraud scratch arrays are reused, and disabled trace-property
lookups are removed from the per-blit hot path. The deterministic 320x240 clear
benchmark measured 1.343 ms before vs 0.024 ms after; this is a fill microbenchmark,
not an equivalent whole-emulator speedup.
