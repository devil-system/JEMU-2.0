# Display and DMA regression guards

## Biing text raster modulo snapshot

The 64-bit Hires text split changes BPLxMOD from 336 to 72: 44 fetched words
plus 72 bytes must advance 160 bytes, not 424. The compact scheduler can leave
the final wide-fetch modulo pending at line end. Resolve it against live
registers before Denise temporarily swaps in its older line snapshot.
Amiga1200ModuloSnapshotTest protects this ordering. Existing earlier hardware
modulo latches must remain unchanged. The serializer phase below is a separate
correction; do not change DMA stride to compensate for a horizontal offset.

## Biing 64-bit Hires horizontal origin (slots 1 and 2)

The intro captions use FMODE=$0003, the eight-plane game uses $0007; both
select 64-bit bitplane fetches with DDF=$38/$d8. The previous 16-bit Hires
serializer phase put source pixel zero at host x=50 rather than x=64. This
clipped 14 pixels from the left and exposed following bitmap data on the right.
`Denise.hiresPipeline` maps this wide-fetch span to phase 16 (host x=64).
This is a bounded line-renderer compatibility mapping, not proof of a
cycle-exact AGA pipeline; other spans and 32-bit fetches are unchanged.
Do not move DIW, sprites, pointers, modulo or interlace to fix this origin.

Muted replays with disposable HDD copies: slot_2 after 250 fields has no
right-edge wrap strip, and slot_1 with Enter after 1000 fields has centered
"Es war eine Zeit der Angst..." text. `BiingStateProbe` accepts
`-Djemu.probe.noinput=true` for passive slot_2 replay. Interlace artifacts in
that saved game state remain outside this fix, as requested by the user.
`Amiga1200HiresFetchGeometryTest` guards both FMODE values and preservation of
the old 16-bit CLI/Workbench and SHRES phases. ModuloSnapshot and FieldParity
tests also pass; full Workbench/SHRES boots were not rerun for this change.

## Lisa identification / Biing palette

A1200 DENISEID/LISAID ($DFF07C) must return $00F8, matching WinUAE's
DENISEID() for A1200 AGA. BINT tests repeated reads with intervening COLOR16
writes and an odd-byte read at $DFF07D. Returning zero rejects the chipset,
leaving a five-plane/32-colour setup while the AGA configuration loads
256-colour assets. The palette copy then starts 96 bytes before the file end
instead of 768, yielding pink as colour zero. Amiga1200LisaIdTest protects the
identification path; do not compensate for this with palette index shifts.

## Biing intro / serial latch (slot 1)

BINT writes zero to CIA-A SDR ($BFEC01), then skips on a nonzero SDR value.
CIA8520.write(12) must update the keyboard-backed read latch as well as regs[12].
Previously the read path returned the last key byte despite the clear, so both
intro parts immediately exited. This matches WinUAE CIA ReadCIAReg/WriteCIAReg
case 12: SDR is a writable latch. CPU writes must not generate a keyboard input
interrupt; a subsequently received key replaces the value normally.
Amiga1200SerialLatchTest protects these semantics and the four-floppy preset.

BiingStateProbe with -Djemu.probe.enter=true loads slot_1, releases the saved
hotkey modifiers and presses/releases Enter. Use matching HDF copies: state
files do not contain HDD filesystem contents. With the fix the space intro
continues and shows its narrative text. The separate pink-palette issue was
traced to Lisa identification above; CPU timing accuracy has not been changed.

## Field parity

Amiga1200FieldParityTest guards writable VPOSW.LOF, LOF toggling only with LACE,
and the renderer observing parity writes after frame start. Do not toggle LOF
unconditionally in nonlace or ignore VPOSW: software uses it to establish its
interlaced bitplane phase. This does not implement variable field lengths.

Before changing Hires fetch length or serializer phase, check both:

- `wbench_3.1.adf`, Kickstart 3.1: boot to desktop. Text must stay aligned
  across rows; scrollbar is on the right. Observed modulo -8, effective
  44-word fetch, 80-byte stride.
- `workbench-311_pal_high_res_laced.hdf`: same 44 words, modulo +72,
  160-byte stride (skip the other field's 80-byte row). The terminal-block
  compatibility workaround must also select the matching serializer phase.
  Only apply the +72 case with BPLCON0.LACE set. Headless 1500-frame boot
  reproduced and removed horizontal tearing; normal Hires disk counterchecked.
- `kp-cracktro2026.adf`: inspect the AmigaDOS CLI before the demo. Same
  DDF $38/$d8, modulo -4, effective 42-word fetch, 80-byte stride.
- Kickstart insert-disk screen: no blue line below disk, gradients aligned.

`Agnus.usesCompletedWorkbenchHiresBlock` is an empirical compatibility
workaround, NOT an established hardware rule: real fetch sequencing must
not be inferred from modulo. Preserve these visual outcomes when replacing
it with a more accurate sequencer. `Amiga1200HiresFetchGeometryTest` guards
the current outcomes, but is not proof of cycle accuracy.

SuperHires fetch capacity must not be clipped at 80 words (visible width).
The $38/$d8 FMODE=0 span fetches 84 words including overscan. Buffer capacity
is now 128 words. `workbench-311_pal_super_high_res_laced.hdf` boots with
BPLCON0=$2346, modulo +152 and 320-byte per-field stride. Captures at
1500/1501/1502 fields no longer wrap horizontally after matching the serializer
phase to complete fetch units. `Denise.superHiresPipeline` narrowly maps the
$38/$d8 FMODE=0 span to this phase; this remains a line-renderer compatibility
mapping, not proof of cycle-accurate pipeline timing. Other spans/FMODEs retain
their previous phase. Output is still downsampled to host Hires (fine detail
is lost). Non-laced SuperHires stride is unit-tested, not visually verified.

Disk DMA: `Amiga1200DiskDmaSyncTest` guards arming DMA between adjacent $4489
words. Do not clear the live sync detector in startDiskDma. BIGTIME previously
received a sector shifted by one word, causing a horizontal corruption band.

AGA fixes and counterchecks:

- `BIGTIME1.adf`, loader around frames 500-1100: white background, grey logo,
  RED progress bar. The sprite uses COLOR19=$f00000 after separate high/low
  nibble writes. Never use the raw last 12-bit write as its final colour.
- A banked COLOR00 write (e.g. bank 1 = COLOR32) must not alter the border.
- `kp-cracktro2026.adf`, part 2 around frame 4500: scroller is readable.
  DDFSTOP=$e0 is limited to $d8 unless BEAMCON0 or SHRES/UHRES disables the
  hardware boundary. Its modulo +4 gives 48 bytes per line, not 50.
- `Amiga1200ExtendedBlitterTest` checks BLTSIZV/H and BLTCON0L against actual
  chip-RAM writes, including rectangles wider than the OCS size register.

Use `AgaVisualProbe <disk> <last frame> <interval> [first frame]` for muted
disk-boot captures. Geometry unit checks alone cannot detect all regressions.

## Deus Ex Machina / shared HAM8 SuperHires path (slot 5)

The active `jemu.system.amiga` renderer must update HAM on every source pixel,
including odd SHRES pixels discarded when downsampling to the Hires framebuffer.
Skipping them before decoding loses retained colour components. The same latch
rule applies before the visible display window. Non-HAM SHRES still samples
only even source pixels.

The compact line DMA count also omitted a final 64-bit block for HAM8 SHRES.
With DDF $38/$c8, FMODE $400f and zero modulo, 76 words advance only 152 bytes,
while the source rows occupy 160 bytes. `calculateLineFetchWords` now includes
one terminal wide block only for 64-bit HAM8 SHRES. This is a bounded correction
for the line-at-once model, not a complete cycle-exact Alice sequencer. Existing
Workbench/CLI, ordinary SHRES and all lores/hires mappings are unchanged.

`jemu.system.amiga.AmigaAgaHamShresTest` checks discarded-pixel colour continuity,
row stride and unrelated modes. Geometry/modulo guards were also run against
the active shared classes. Read-only replay of `system/a1200/state/slot_5.a5s`
through 1100 fields produces coherent intro images and the title/credits strip.

## Deus Ex Machina / BSCAN2 HAM8 Hires (slot 6)

The shared Alice core now implements FMODE.BSCAN2 ($4000). At each plane-group
DMA deadline, select BPL1MOD for all planes when VPOS has DIWSTRT's parity,
otherwise BPL2MOD. Keep separate group deadline latches even though both select
the same register. Without BSCAN2 (or on OCS), preserve odd/even plane selection.
Reference: local WinUAE `custom.cpp`, `getbplmod` / `bitplane_rga_ptmod`.

The bounded HAM8 wide terminal-block correction also applies to Hires: slot 6
uses $38/$b8, FMODE $400f and modulos -80/0. Fetching 40 words (80 bytes) then
alternating -80/0 repeats whole source rows. Previously 36 words plus per-plane
modulos separated the colour planes and destroyed the image. Non-HAM Hires,
lores, and existing Workbench/CLI mappings are unchanged.

`AmigaAgaScanDoubleTest` checks all eight DMA pointers/data over repeated rows,
both DIW parities, preserved deadline latches and OCS/ordinary AGA isolation.
Read-only slot 6 replay through 800 fields shows a coherent moving landscape;
slot 5 intro and HAM/geometry/modulo guards also pass.
## Packed single-playfield pixels and inactive input replay

Denise decodes eight single-playfield colour indices per block. The scanline-local
cache is invalidated on plane-count or fine-scroll changes; palette and HAM latch
processing remains per pixel, including discarded SHRES pixels. Dual playfields
and guest DMA/CPU timing are unchanged. AmigaBitplanePackingTest compares 20,000
random groups with the existing per-bit reader and exercises mid-block Copper
changes. HAM, BSCAN2, OCS sprite and scroll/state guards pass against JEMU.jar.

AmigaInputReplay uses a volatile idle-state check before entering its synchronized
active path. Recording/playback keeps original event cycles and ordering, checked
by AmigaInputReplayTest. No guest cycles are skipped by this optimization.

Warm unthrottled 600-field slot 6 probes (200 warm-up fields) measured 87.67 ->
94.43 fields/s at 1x and 68.60 -> 78.73 at 2x on this host. CPU end states and
final image hashes matched. Six slot 5 captures through field 150 were pixel-exact.
These are host throughput measurements, not guaranteed displayed FPS gains.
## Alien 2 / interlaced HAM8 SHRES (slots 7 and 8)

The previous bounded wide-HAM DMA correction unconditionally appended four
words. Alien 2 programs BPLCON0=$0a55, FMODE=$000f, DDF=$38/$d0 and
BPL1MOD/BPL2MOD=160. The compact count is already 80 words. Appending another
64-bit block consumed 168 bytes per row; adding modulo produced a 328-byte
stride instead of 320, progressively skewing every subsequent source row.

Complete only an incomplete pair of 64-bit blocks in this bounded HAM8 path.
$38/$c8 SHRES still completes 76 to 80 words, $38/$b8 Hires still completes
36 to 40; $38/$d0 stays at 80. Other resolution/fetch-mode guards are retained.
This remains a compatibility correction for the line-at-once DMA model.

AmigaAgaHamInterlaceTest checks 80 words, all eight pointers, complete row ends
and both interlaced source offsets across four lines. HAM SHRES, BSCAN2, packing,
OCS sprites and scroll/state tests pass. Slot 7 replayed through 400 fields and
slot 8 directly through 50 fields give coherent Alien/SCOOPEX artwork. Deus Ex
Machina slots 5/6 are pixel-identical before/after at fields 25 and 50.
The packaged JAR reproduces the corrected slot 8 captures. User HDDs were mounted
read-only, and user save states were not modified.


### Alien 2 colour investigation (2026-12-05, still open)

The wide-row correction above fixes geometry only. User supplied the exact
320x240 reference `system/a1200/alien2pc-3.png`; the remaining dark/green
SCOOPEX picture is incorrect and must not be reported as fixed.

Slot 8 has HAM8/SHRES/lace BPLCON0=$0a55, FMODE=$000f, DDF=$38/$d0,
modulo160 and plane pointers $31a60 + n*$14000. Its first two source planes
are byte-identical (81920 bytes each). Planes 2..7 match intact source data
in Fast RAM. The complete original image is still at $64b2cc (Fast RAM base
$200000), with 64-entry RGB palette at $6eb2cc. Its eight planes match the
Chip RAM planes except planes0/1. Reconstructing HAM8 from this intact source
produces the expected natural-coloured image (audit `source-ham8.png`).
The raw serialized Chip RAM from slot8 and post-restore Chip RAM are SHA256
identical: d0d09066a0fd281489734cc6145895b59ecbc5b7ce78301d0e2a604c5e207b28.
This excludes new corruption introduced merely by restoring this snapshot.
Slot7 already contains the same damaged photo planes; following it cannot
observe the first bad write.

Private HDD boot tests now use the full Alien2.bat, including fadeout and all
four parts (user launches it from Workbench with execute). User confirmed a
fresh reset before making slots7/8. Originals are mounted read-only. Workbench
startup copies and all diagnostic states/captures are under build/alien2-aga.
The private boot's allocation differs: hunk1=$2564a8, hunk5=$254998,
hunk7=$315f0; do not assume the user's absolute code addresses in traces.
`entry-all/pre-main.a5s` captures a repeatable point immediately before the
unpacked main program starts, with undamaged image planes.

Earlier direct-Part1 tests and coarse captures are not sufficient to certify
this transition. No colour repair or guest-memory substitution is packaged.
Provisional Z3 RAM edits in Gary/MachineExtras remain unverified and unshipped.

Additional user report: Jaguar XJ220 on A500 occasionally tears landscape
or unexpectedly returns to the menu during a race. Treat as a separate
regression until a common CPU/DMA/memory cause is demonstrated; no replay
state or fix for Jaguar has been obtained in this investigation.


Follow-up evidence from the full script:
- `entry-all/pre-main.a5s` is frame1284 of the private boot. Replaying it for
  2000 fields reproduces the same dark/green photo as the user's states.
  `main-complete/frame-2000.png` is the reproduced failure. Thus the failure
  is not specific to a pre-existing user save state or to a direct-Part1 start.
- Main flow reaches the embedded picture module at relative field1754 and
  its display initializer at field1848. The first HAM register setup in the
  complete boot is frame3133 (`entry-all/first-ham.a5s`).
- Initial image planes0/1 are distinct. CPU chunky-to-planar rendering writes
  the reused two buffers at $315f0/$455f0 before the picture transition in
  this allocation. Whether a restore/copy is omitted or a wrong destination
  is selected is not yet resolved. Do not repair guest memory as a workaround.
- Original Part1.exe from scene.org archive matches the HDD extraction:
  SHA256 cc722fe77a19c64ac533f76d47aec985a97b3ae1c4fffe9369067393ab6bfed0.
  Archive source: https://files.scene.org/get/mirrors/amigascne/Groups/S/Scoopex/Scoopex-Alien2.lha
- AmigaRamIsolationTest passed against the release JAR on A500 and A1200:
  100000 byte/word/long RAM writes and readbacks, exhaustive comparison of
  Chip/Fast/Slow arrays, then10000 DMA transfers including Chip RAM wrap.
  Test uses 2MB Chip, 8MB configured Z2 Fast and 1.5MB Slow to avoid reserved
  Gayle I/O at $DAxxxx. This does not exclude instruction/timing-dependent bugs.
  An exploratory1.75MB Slow test encountered the existing $DAxxxx I/O mapping;
  that configuration cannot be treated as an uninterrupted RAM range.
- The user also reports sporadic A500 Jaguar XJ220 landscape tearing and
  returns to menu. No link to this deterministic Alien2 failure is proven.
No additional production classes have been patched into JEMU.jar during this
colour investigation; only the earlier Agnus geometry correction is released.

### Alien2: CPU-dependent picture path, 68040 development model (2026-12-05)

The user's WinUAE comparison subsequently showed the same dark/green photo under
68020/68030 and the correct photo with 68040. The configurations also changed CPU
multiplier (4 to 8). JEMU's separate AMIGA1200040 profile is identified by actual
Kickstart instruction probes; Exec AttnFlags selects Alien2's existing 040 path.
A fresh full-script boot renders the ALIEN II intro, the SCOOPEX photo correctly
and following scenes. No image-data or Exec-flag patch was used. Markus confirmed
the corrected photo in the initial test build.

The black screen was a long unpack phase, not a confirmed hang: the first visible
intro appears after roughly 1300 PAL fields (~26 simulated seconds) at 2x; 1x takes
longer. Host time can exceed simulated time. Markus's host stutters at sustained
2x during rendering and he returns to 1x after loading.

The 040 test JAR is separate from JEMU.jar. Revision 2 adds FPU and MMU register/
state handling and basic 040 exception frames. It remains DEVELOPMENT, not a
completed 68040. Outstanding limitations and verification are recorded in
build/68040/STATUS.md. The unvalidated large-RAM Gary prototype is excluded.

Revision 3 adds BUSY FPU resume, deferred/nonmaskable exception handling, datatype
frames, split-transfer/MOVE16/MOVEM fault metadata and exact bounded FPU fast paths.
The fast path matches the general arithmetic in 144000 bit/flag comparisons and
does not change simulated time or precision. Guest Workbench 68040.library tests
execute FINT and FCOS through the real FPSP; FCOS(1) matches the complete 80-bit
reference 3ffe:8a51407d:a8345c92. Read-only fresh Alien2 replay still shows the
correct photo in build/68040/complex-check/frame-3300.png. IO retry side effects,
full WBT/GRS and timing/trace accuracy remain open; the model stays development.
# 2026-12-05: unified A1200 CPU selection / 68030

The normal A1200 now selects 68020/68030/68040 through Extras / CPU; changing
CPU hard-resets and persists the selection. Old 040 machine keys still load as
hidden aliases. State folders and validation remain CPU-specific. See
`build/68030/STATUS.md` for implemented PMMU behavior, test results and material
remaining 030 cache/pipeline/access-continuation accuracy work. Real read-only
Workbench 3.1 boot identifies 030 without FPU (AttnFlags=0007).

