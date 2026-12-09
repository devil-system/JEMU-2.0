# Spectrum Next in JEMU

Native Java machine: `jemu.system.next.SpectrumNext`, selector key
`SPECTRUMNEXT`. This is an initial implementation, not a claim of complete
Next core compatibility.

## Direct NEX launch

1. Select Sinclair / ZX Spectrum Next and apply the model selection.
2. Open a `.nex` with JEMU's file-open command (or select it in Program).
3. Keep the executable's companion directories beside it. In particular,
   Aliens Neoplasma requires the original `data` directory beside its NEX.

Direct NEX launch validates the entire header/bank stream before resetting the
machine. It bypasses the SD firmware boot and enables a directory-backed esxDOS
API, rooted at the executable's directory. Missing files return real errors;
they are not substituted with empty buffers. Host writes, if requested by guest
software, are confined to that mounted directory.

Aliens Neoplasma EN was exercised through title, scrolling briefing, main menu
and a rendered playable room using genuine Z80 execution. This is a boot/render
check, not a complete playthrough. Rendering and additional Next software still
need compatibility work.

## ROM/SD start

ROM resources live in `jemu/system/next/rom` inside JEMU.jar, with source copies
in this directory's `rom` folder. Only Next ROMs were added:

- `tbblue_loader.rom`: from zx_go's bundled FPGA loader;
- `enNextZX.rom`, `enNxtmmc.rom`, `enNextMf.rom`: official 24.11 distribution.

The default SD image is `system/next/next-sd.img`, separate from the ROMs.
`Extras / Next SD card image...` selects another `.img` and resets the machine.
Sector writes update the selected image, not its source distribution ZIP.

`tools/build_next_sd.py` creates a 256 MiB FAT16/VFAT image from the official
distribution ZIP and refuses to overwrite an existing image. The tested cold
boot reads TBBLUE.FW and reaches the original video calibration test card.
The firmware boot through the NextZXOS welcome screen and browser has also been verified with a private SD-image copy.

## Implemented paths and limits

- Z80N subclass, eight 8K MMU slots, legacy paging, 1792K application SRAM plus
  separate ROM/divMMC/configuration storage, four CPU clock divisors.
- NextReg ports and opcodes, ULA, Layer 2, LoRes, tilemap, sprite pattern/attribute
  upload, palettes, clipping, basic Copper and DMA, SD SPI and DS1307 I2C RTC.
- Direct-load esxDOS open/close/read/write/seek/position/file-status and cwd.
  The actual NextZXOS API uses IX for buffers; F_FSTAT returns the file size
  at offsets 7..10. These details matter for Aliens' variable-size data files.

Audio now includes three independent Next PSGs with AY/YM curves, noise and
32-step envelopes, TurboSound chip selection/readback, ABC/ACB and per-chip mono
and output gates. Four unsigned DACs support the gated Soundrive/Covox/SpecDrum
ports and NextReg 2C/2D/2E mirrors, including Copper writes. PCM16 output and
box integration preserve low-volume voices. The zxnDMA prescaler paces DAC
transfers independently of CPU turbo, with burst/continuous operation, repeat,
stop and byte-count/status readback. Legacy Z80 snapshot AY registers are
imported into PSG 0. The classic Spectrum AY implementation is unchanged.

Remaining work includes UART/CTC, exact DMA bus/arbitration timing, extended sprite
groups, layer blending and exact raster timing. The logical canvas is currently
320x256; 640-wide modes are sampled down rather than rendered at full width.
Unsupported esxDOS calls return an error. NEX V1.3 is rejected explicitly.
External Pi I2S audio is absent (reads return zero); chip mode ZXN-8950 currently
uses the YM curve. Dedicated tests are tools/NextSoundTest.java and
tools/NextDmaAudioTest.java. Use a fresh JVM after replacing JEMU.jar.

## Building and porting to older JEMU sources

Run `Build_Next.ps1` from the JEMU root to rebuild/update the current JAR.
The regular `build_jemu_tools.sh` also includes the Next sources and ROMs.

For another JEMU source tree, transfer **all** Java files in this package and
the ROM resources together. In `Computer.java`, add:

```java
new ComputerDescriptor("SPECTRUMNEXT", "Sinclair", "ZX Spectrum Next",
    "jemu.system.next.SpectrumNext", true),
```

Also allow `.nex` in the file extension list. The Extras SD image chooser is
an additional integration in `MachineExtras.java`; direct NEX loading does not
depend on that chooser. Existing classic Z80 implementations are not modified.

Tests: `tools/NextHardwareTest.java` (bus/CPU/palette/sprite/SD),
`tools/NextProbe.java` (real NEX execution), `tools/NextBootProbe.java` (ROM/SD).

## References / notices

Reference implementation: https://github.com/conorarmstrong/zx_go
Pinned source revision is recorded in `build/next/reference-revision.txt`.
MIT notice: `LICENSE-zx_go.txt`. FPGA loader provenance and GPL notice are in
`rom/tbblue_loader-NOTICE.md` and `rom/GPL-3.0.txt`.

Official distribution used:
https://www.specnext.com/distro/24.11/sn-complete-24.11.zip
NextZXOS API documentation: `nextzxos_api.pdf` / esxDOS F_FSTAT ($A1).

The Next PCM16 output uses fixed +12 dB gain after sample integration, with a
continuous soft knee above 24576 to bound dense mixes without PCM overflow.
