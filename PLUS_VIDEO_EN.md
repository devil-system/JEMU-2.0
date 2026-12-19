# CPC / Plus / GX4000 video player and converter

Select a CPC, CPC Plus or GX4000, then **Tools → CPC / Plus / GX4000 Video...**.
Choosing a source displays an automatic cropped MODE 0 thumbnail. **Preview selection**
prepares and plays the selected time range without writing an output file. Use the
slider to inspect individual frames; frame number and time appear below the image.
Changing source/start/length refreshes the thumbnail. Picture settings update the
currently viewed timestamp rather than resetting to the beginning.

Open a video CPR/JMV for preview, or select an MP4/video, an FFmpeg executable
(`ffmpeg` on PATH also works), start, duration and an output path. Choose CPR
or M4 folder, click **Convert video**, then **Run in emulator**. Audio is omitted.

## Frame rate and cropping

Choose **5, 6, 7 or 8 FPS** in the frame-rate selector. Every source is sampled by
timestamp at the selected rate, preserving its original duration.
For example, 24 FPS at the default 8 FPS supplies one frame out of every three. Other rates and variable
frame rates are sampled by timestamp; slow sources may repeat frames. There is
no motion interpolation. Images are scaled to cover 320 x 200, maintaining aspect
ratio, and **centre-cropped** to 320 x 200. No letterbox padding is added. The result
is horizontally resampled to **160 x 200 MODE 0 pixels**; each logical pixel appears
two pixels wide in the 320 x 200 preview. Portrait/widescreen sources lose edges.

Plus output selects 16 colours from the Plus 12-bit palette; classic CPC output
selects 16 from its 27-colour palette. Ordered dithering
is optional. Palette interval controls maximum frames between palette updates;
scene changes may update earlier. Stable palette matching improves compression
and reduces flicker. Optional final hold is one second. Playback loops; reset exits.

## Picture controls

Brightness (-100 to +100%), saturation (0 to 200%) and contrast (0 to 200%) are
adjustable with sliders. Neutral values are 0 / 100 / 100; **Reset picture** restores
them. Adjustments happen before palette selection and encoding, so both preview and
export use the same picture. Moving a slider refreshes the source thumbnail after
release. There is no colour-adjustment work on the emulated CPC during playback.

## CPR

A standalone RIFF/AMS! cartridge contains the native Z80 player and all frames.
It works without FFmpeg on the target. Maximum 240 frames (30 seconds at 8 FPS, 48 seconds at 5 FPS) in the tool;
the **512 KiB cartridge capacity usually limits duration sooner**. There is no fixed
70-80 frame limit: compression depends on content. When the next frame cannot fit, conversion stops automatically and saves a valid
CPR containing all preceding frames. The editor shows the included frame count and
actual duration. The 240-frame tool limit also finishes normally.

### Lossless packing improvements

The unused tail of the boot bank is also available for frame data. Frames are
placed into the tightest available ROM-bank gap, rather than always
appending to the latest bank. Frame playback order remains chronological. Commands
for an unchanged trailing region are omitted; the native decoder already leaves
that destination region intact. Retained commands and the Plus decoder are unchanged.
There is no quality reduction or more expensive decompression. In the 72-frame Lee
test this reduces 23 banks to 20 (about 13% less bank storage), with identical screens/palettes and effectively
unchanged native guest-cycle playback time. Repeating that sequence fills the CPR
with 117 rather than 107 frames. Savings depend on image content.

## M4 folder

Choose an output folder, either new or existing. Output contains `PLAYER.BIN`, `VIDEO.JMV` and `README.txt`.
When the folder already exists, confirm replacement: only `PLAYER.BIN`,
`VIDEO.JMV` and `README.txt` are replaced. Other files and subfolders are kept.
The new export is completed in a temporary folder first; cancellation or conversion
failure leaves the previous export intact. Failed installation restores the previous
files where possible and retains backup files if restoration itself fails. If this
folder is currently mounted for playback in JEMU, the machine is stopped and M4 file
handles are released immediately before installation; use **Run in emulator** again
after export.

Copy the two binary files to the same M4 directory, select it, then use
`RUN"PLAYER.BIN"`. PLAYER.BIN has an AMSDOS header: load/entry &5000, payload 16 KiB.
**Run in emulator** mounts this output folder and starts the same player; this
replaces the current M4 folder for that session and requires an installed M4 ROM.
Choose **M4 folder (CPC Plus)** for the 4096-colour Plus palette, or
**M4 folder (classic CPC)** for an original CPC 464 / 664 / 6128. Classic output uses
16 pens chosen from the normal 27 colours and a separate player with only gate-array
palette writes, without ASIC unlock or ASIC palette RAM accesses. It works in 64 KiB
RAM; M4 is required. Native playback has been tested on all three classic CPC models
in JEMU. Physical hardware and SD-card latency still need testing. Use CPR for a
standalone GX4000. A Plus-palette stream cannot be played on an original CPC: re-export
using the classic output option. The preview uses the selected machine palette.

M4 removes the cartridge-size ceiling. The GUI supports up to 10 minutes / 4800
frames. Conversion writes the stream incrementally; preview uses host memory.
Native playback uses two 16 KiB screen buffers, a 16 KiB packed-frame buffer and
a 2 KiB M4 read-ahead cache, without preloading the clip into expanded RAM.
It uses standard FE00/FC00 packet ports, the response pointer at FF02 and
OPEN/CLOSE/READ2, with no emulator-only transfer calls. See the
[M4 developer documentation](http://www.spinpoint.org/cpc/m4info.txt).

## Playback speed and limitations

The 5-8 FPS selector controls **encoding/source sampling and the editor preview**.
The native CPC/Plus/GX4000 player runs **as fast as loading and decoding permit**,
with no delay based on the encoded FPS. A finished frame is swapped at the next
VSYNC edge so that frames remain visible and screen tearing is avoided. If selected,
the separate one-second final hold still applies when the clip ends.

A clip sampled at 5 FPS can therefore play faster than its original timeline when
the CPC processes more than five frames per second. Every encoded frame is shown;
frames are not discarded to increase speed. Actual throughput depends on image
content, CPU decoding and M4/SD transfer latency. JEMU does not model every physical
SD-card latency. Real hardware still needs testing.

New exports include this unrestricted native player. Existing CPR files must be
re-exported to change their embedded player. For an existing M4 export, replacing
its matching Plus/classic `PLAYER.BIN` is sufficient; `VIDEO.JMV` is unchanged.

## Format reference

Frames reconstruct alternating 16 KiB CPC screen buffers. Byte offsets are
`(y & 7)*2048 + (y >> 3)*80 + xByte`. Invisible padding is zeroed.
Command top bits: 00 retain destination, 01 copy previous buffer, 10 literal,
11 overlapping backward copy. Low six bits are length; zero adds a length byte.
Extended zero terminates a frame. Length 1-255. Backward distance below 128 takes
one byte; otherwise two, with high-byte flag removed. Palettes are 16 little-endian
12-bit GRB words.

JEMU CPR bank 0 metadata: &0400 `JPCV`, version 1, mode 0, width 160, height 200;
&0408 frame count word, &040A timing byte, &040B final hold VSYNC count, &040C frame
table pointer, &040E palette pointer, &0410 palette count word. Timing metadata 0/1/2/3 means
8/7/6/5 encoded FPS; values 6 and above describe legacy 300 Hz interrupt intervals.
The new native player ignores this metadata; the editor uses it for previews. Table entries:
bank byte, ROM address word, palette byte (255 retains palette). Decimal `cb00` to
`cb31` chunks contain 16 KiB banks; frames do not cross banks.

M4 header (16 bytes): `JPMV`, version 1, mode 0, width 160, height 200, frame count
word, timing byte (0/1/2/3 = 8/7/6/5 FPS), final hold byte, palette-mode byte (0 Plus, 1 classic CPC), three reserved bytes. Each frame has a packed
length word, 32 palette bytes and packed commands. In classic mode the 16 palette words contain
gate-array hardware colour numbers (0-31), not Plus GRB values. Packed length must not exceed
16350, keeping the complete record in one 16 KiB RAM buffer. Player source is
assembled by JEMU's Java Z80 assembler during export.

The reader also recognises the analysed Lee video cartridge. Games are rejected as
video files. Lee.cpr and its extracted frames are not bundled with this tool.

## Run the saved video

**Run in emulator** loads the last saved/opened CPR into the active Plus/GX4000
and starts it even if the machine was paused. A source-video preview does not
replace this saved run target; hover over the button to see its filename. M4 output
starts the exported native player and stream in the selected M4 folder instead.

Lower rates reduce frames to read/decode per second and can improve M4 pacing.
Re-export existing videos after choosing a different source-sampling rate; changing
the selector does not alter frames in an already saved CPR or M4 stream.

## Optional scanlines and M4-specific optimization

Enable **Alternate rows (100 lines)** to encode only even-numbered video rows.
Odd rows stay black, giving visible scanlines. The display stays 320 x 200 / MODE 0
160 x 200; no CRTC timing tricks, line doubling or resolution changes are used.
Picture controls, palette selection and preview use the same setting as export.
This option works for CPR and both M4 targets. Re-encode to change an existing clip.

The M4 native player has a RAM-resident token dispatch table, direct short-copy LDI
blocks and an unrolled M4 response-buffer transfer. The frame format is unchanged,
so an existing VIDEO.JMV can use the faster matching PLAYER.BIN without re-encoding.
The large decoder belongs to M4 output; the compact CPR decoder remains unchanged.
It still uses standard M4 packet ports and fits a 64 KiB CPC working set.

On the first 20 frames of the supplied existing clip, measured guest cycles fell
from 1,168,652 to 971,076 per frame: about 3.42 -> 4.12 FPS, or 20% more throughput,
with identical screen/palette output. A separately re-encoded four-second excerpt
at 5 source FPS measured 3.93 FPS full detail vs 7.15 FPS with alternate rows;
its stream shrank from 192,489 to 98,281 bytes. These are content-dependent emulator
measurements, not guarantees for every clip or physical SD card.

## Keep the preview position while adjusting the picture

Brightness, saturation, contrast, dithering, palette and scanline changes pause the
preview at the current position. Only that source frame is decoded for the immediate
picture update, so inspecting a point ten seconds into a long selection does not
require waiting for the whole selection to be processed again. The timeline and
current time stay in place. Scrubbing after a change also fetches the newly selected
frame with the current settings.

**Play / Pause** or **Preview selection** then rebuilds the selected preview with the
new settings and resumes from that same point. FPS changes preserve the source time
and map it to the corresponding new frame index. Selecting another source or
changing the selection start/length starts a fresh preview. The last saved video
remains the separate **Run in emulator** target.

## Source duration

Selecting an MP4/video automatically reads its duration and fills **Length (s)**
with the source length, including fractional seconds. The selection starts at zero
for a newly loaded source; start and length can then be edited manually. Duration
probing uses FFprobe beside the selected FFmpeg executable (or on PATH), with a
FFmpeg metadata fallback for installations containing only FFmpeg. Unknown duration
leaves the manually editable length available. Source length is not the cartridge
capacity: CPR still ends when full or at 240 frames; M4/preview currently stop at
4800 frames (10 minutes at 8 FPS, 16 minutes at 5 FPS).

## Black & white video

Enable **Black & white** for grayscale preview and export. Plus/GX4000 output uses
a fixed palette containing all **16 Plus grayscale levels**, rather than a colour
palette with saturation reduced. CPR and Plus M4 use the same palette and picture.
Classic CPC M4 uses its **3 hardware grayscale levels**. Dithering, brightness,
contrast and optional alternate-row scanlines remain available.

The toggle updates the currently viewed timestamp and can be switched back to
colour. Conversion to luminance happens on the host before encoding, so playback
needs no additional grayscale processing. Re-export existing videos to apply it.

## Optional V9990 output (M4)

Select **V9990 + M4 (256 x 212)** or **V9990 + M4 (512 x 212)** in
Output. This requires a CPC/Plus with M4 and a PowerGraph-compatible V9990
interface. It is not a standalone GX4000 cartridge. Both modes use 16 colours
chosen from the V9990 RGB555 palette (32,768 colours), with palette updates per
frame. Black & white selects 16 grayscale levels. Picture controls, dithering,
source-frame sampling at 5–8 FPS and alternate-row scanlines remain available.

The source is centre-cropped to a common 4:3 view before conversion to the native
256/512-column raster. The editor displays it at 4:3; extracted PNGs retain native
pixel dimensions. Higher horizontal resolution does not change the composition.

Export creates PLAYER.BIN, VIDEO.JMV and README.txt in the selected M4 folder.
Keep them together, mount the folder, enable V9990 output and use
`RUN"PLAYER.BIN"`. **Run in emulator** mounts M4, enables V9990 and starts the
player automatically. Re-exporting replaces these generated files. Reset to exit.

Playback is a real Z80 program: it streams compressed strips through the M4
interface, writes V9990 VRAM through its I/O ports, clears hidden pages with the
VDP blitter and swaps VRAM pages at VDP vertical blank. It does not play host-side
video. No texture scaler or emulated CPU acceleration is required. Encoding FPS
controls source sampling; playback runs as fast as transfers and decoding allow,
with a vertical-blank page swap. 512-column output transfers twice as many pixels
and can be substantially slower; 5–8 FPS is not guaranteed. Scanlines can reduce
transfer work. Blitter operation duration on a physical board may differ from the
emulated VDP. The player has been verified in JEMU, not on physical hardware.

V9990 register/mode reference:
[Yamaha V9990 application manual](https://map.grauw.nl/resources/video/yamaha_v9990.pdf).

### V9990 stream format

V9990 VIDEO.JMV uses magic `JPV9`, separate from classic CPC/Plus `JPMV` streams.
The 16-byte header stores version (byte 4: 1 for RLE, 2 for mixed raw/RLE), mode (5: B1=0/B3=1),
width (6–7, little endian), frame count (8–9), encoded FPS code (10: 8/7/6/5),
final hold in 50 Hz ticks (11), height (12–13, 212), depth (14, 4), reserved (15).
Each frame contains 48 palette bytes (16 RGB triplets, channels 0–31), a strip
count and compressed strips. Each strip has a little-endian stored length,
a decoded length and its bytes. In version 2, bit 15 of the stored length marks a
raw strip; the remaining 15 bits must equal its decoded length. Raw strips contain
packed pixels directly. Otherwise the strip uses the RLE tokens below. Version 1
does not accept the raw flag. Decoded strips are at most 8192 bytes and together
form packed, high-nibble-first row-major pixels. Tokens 0–127 copy the following
(token+1) literal bytes; tokens 128–255 repeat the following byte
((token & 127)+1) times. Zero runs can skip VRAM writes after clearing the hidden
page. The reader validates lengths, palette channels and the complete frame size.

### V9990 playback buffering and speed

The visible VRAM page remains on screen while the Z80 streams the next image to
its hidden page. A 2 KiB M4 response cache feeds the decoder directly, without
copying entire compressed strips into CPC RAM first. Literal bursts split at cache
boundaries. The blitter starts clearing the hidden page while its palette/header
is read; the player waits for CE before writing pixels. Only a completed image
and its palette are presented at vertical blank. This smooths presentation without
pretending that the Z80 or M4 have an asynchronous DMA transfer engine.

The encoder favours longer literal bursts over tiny RLE commands. This preserves
every pixel and palette entry, at the cost of larger files. Version 1 RLE streams
remain readable. New exports use version 2, choosing raw or RLE transfer separately
for each strip according to estimated guest CPU cost. Older V9990 streams still play, but must be re-exported
or losslessly repacked to obtain the encoding speed benefit; replacing PLAYER.BIN
alone gives only the decoder improvement.

A silent native-player test at the normal 4 MHz CPC clock, using the first 24
frames of *On A One-Way Track* and excluding initial startup, measured:

| Raster | Initial | First RLE optimization | Current mixed transfer | Current with alternate rows black |
| --- | ---: | ---: | ---: | ---: |
| 256 x 212 | 1.07 frames/s | 4.55 frames/s | 5.56 frames/s | 7.14 frames/s |
| 512 x 212 | 0.58 frames/s | 2.38 frames/s | 2.78 frames/s | 4.17 frames/s |

These are completed video images per emulated second, not JEMU's 50 Hz display
refresh counter. The 512-column sample was encoded from the same source opening.
Results depend on image content; physical M4 latency and VDP command duration may
reduce real-hardware speed. No image/palette changes occur in the full-resolution
repack. The complete 1,176-frame 256-column sample grew from 26,303,738 to
31,753,146 bytes after the first optimization and 31,976,599 bytes with mixed
transfer (about 0.7% more than the first optimization). Scanlines are a separate
optional picture change.

`tools/PlusVideoV9990Test.java` checks host packing, native assembly, grayscale,
export and scanlines. `tools/PlusVideoV9990PlaybackTest.java` runs an actual Z80
player against the emulated M4/VDP and compares every output pixel and palette.
Its arguments are `VIDEO.JMV [loop-count [M4-read-chunk-size]]`; fixtures require
CPC/Plus ROMs in the test working directory. Alternate chunk sizes exercise token
and literal boundaries. It silences the test machine without changing host volume.

For raw strips, the native player sends complete 256-byte bursts in cache-sized
batches and uses exact tails at strip/cache boundaries. This avoids RLE dispatch
and per-token accounting for detailed image regions. Compressible regions and
scanlines retain RLE, including skipped zero runs after the blitter clear. Both
paths keep the existing VRAM double buffer and vertical-blank presentation.
There is no image quantization or palette change in this optimization.

Always keep the generated player with its stream: older version-1 players cannot
read version-2 raw strips. The current player reads both versions. Re-export or
losslessly repack to use the new transfer mode; replacing only PLAYER.BIN keeps
the old encoding's speed. `tools/PlusVideoV9990MixedTest.java` generates mixed
raw/RLE fixtures and checks exact roundtrips and rejected malformed headers. Pass
its fixture files to the native playback test to exercise both paths across cache
boundaries and repeated playback loops.


## P1 pattern video over M4

Choose **V9990 P1 Patterns + M4 (256 x 212)** in the Video Creator.
This produces `VIDEO.JMV` and its matching `PLAYER.BIN` for a CPC or CPC Plus
with M4 and a PowerGraph-compatible V9990. Run the generated player as usual,
or use **Run in Emulator**. A standalone GX4000 requires additional hardware
for M4 playback. The existing 256- and 512-column bitmap targets remain available.
The saved stream opens in the editor with the exact decoded pixels and palette.

The P1 encoder splits each frame into 8 x 8 tiles and maintains a persistent
4,096-tile VRAM dictionary. Identical tiles can be reused at different positions
and across frames. Tiles needed by the displayed frame stay protected while the
next frame is uploaded. Two name-table pages switch during vertical blank.
The palette switches with the page. A changed palette can recolor cached tiles.

Only new tile data and changed name-table ranges are transferred. The encoder
compares sparse updates with larger contiguous writes, then chooses raw bursts
or run-length encoding for each packet using an estimate of Z80 transfer cost.
The player performs native M4 reads and real V9990 port writes. Tile matching and
compression happen during conversion on the host. P1 does not require the CPC
to search a dictionary or decompress a general-purpose archive.

This compression preserves the quantized 16-colour source frames exactly.
It introduces no additional tile approximation. Logos, still images and repeated
backgrounds can compress particularly well. Camera movement, changing dithering
and noisy footage often generate new tiles and can make P1 slightly larger or
slower than bitmap output. A longer palette interval and disabling dithering may
increase reuse, but also change the source picture. Preview these choices first.

A 24-frame still-image fixture occupied 25,877 bytes in P1 versus 652,840 bytes
with the bitmap writer (about 96% less). A moving real-video fixture occupied
665,832 versus 652,840 bytes. Native-player tests measured about 4.54 completed
frames per emulated second on that moving fixture. These are sample results,
not a guaranteed playback rate. P1 has been checked in JEMU on CPC 6128 and
CPC 6128 Plus; physical hardware has not yet been tested.

P1 uses JPV9 version 3. Keep the generated player and stream together. The bitmap
player supports versions 1 and 2, while the P1 player uses version 3. Re-export
when changing output modes. Source sampling remains 5 to 8 fps and playback runs
as fast as the hardware allows, up to the display refresh rate.

`tools/PlusVideoV9990PatternTest.java` generates fixtures for dictionary eviction,
zero tiles, repeated images and scrolling-style changes, then checks lossless
roundtrips. An optional first argument points to an existing 256-column V9990
stream for real-image and still-image comparisons. Run it in a scratch directory.
The native playback test also accepts version-3 streams and checks rendered pixels
and palettes over repeated loops, including small M4 response chunks and VRAM
initialized with nonzero bytes.

The layout follows the [Yamaha V9990 application manual](https://map.grauw.nl/resources/video/yamaha_v9990.pdf),
sections 10.1.9 through 10.1.12. This implementation currently uses P1 at 256 x 212;
512-column P2 pattern output is not included.
