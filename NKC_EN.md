# NDR-Klein-Computer (Z80 / GDP64K)

Select **Computer > NDR > NDR-Klein-Computer (Z80 / GDP64K)**.
This is the Z80 configuration of the modular NKC, not the 68000 version.

## Installed configuration

- Z80CPU at 4 MHz; ROA64 with 32 KB ROM and 32 KB RAM.
- GDP64K: 512 x 256 monochrome graphics, four pages, EF9366 vectors and characters.
- KEY ASCII keyboard, IOE input switches/output latches and CENT text printer capture.
- Optional SOUND board: AY-3-8910/12 at 2 MHz, ports 50h/51h.
- CAS decoded-byte cassette interface at CAh/CBh, with playback controls and output recording.

The release includes these firmware files in `system/nkc/rom/`:

| File | Size | Address | Firmware |
| --- | ---: | --- | --- |
| gp20.rom | 8192 | 0000h | RDK Grundprogramm 2.0 |
| gosi11.rom | 8192 | 2000h | GOSI 1.1 |
| basic13.rom | 8192 | 4000h | BASIC 1.3 |
| ezass20.rom | 8192 | 6000h | Assembler/debugger 2.0 |

Firmware can also be selected through Settings > ROM settings/profiles.
The original monitor starts after reset. F12 resets the machine.

## Display size

The display follows JEMU's CPC convention. The large view keeps all 512 x 256
GDP pixels and doubles scanline height (scale 1 x 2), giving 512 x 512 host pixels.
The small view is 256 x 256 at scale 1 x 1; each pair of horizontal GDP pixels
is combined so thin strokes remain visible. There is no smoothing or interpolation.
This changes the host presentation, not the GDP hardware resolution or video RAM.

## BASIC

Choose **Extras > Start BASIC (4000h)**, then press **Shift+C** at the cold/warm prompt (no Enter).
Type `PRINT 1+1` and press Enter; the answer is 2.
The NKC is case-sensitive: use uppercase BASIC commands.
`CALL 0` returns to the Grundprogramm.

To load `HELLO.BAS` or `GUESS.BAS`, first enter BASIC, then use Load to select the file.
JEMU types the listing through the NKC KEY interface. Wait until it finishes, then type `RUN`.
HELLO prints squares; GUESS is a number-guessing game. Ctrl+C interrupts BASIC.
This source transfer is a convenience; it does not replace the original BASIC interpreter.

## Machine-code tests and Pong

The release test files are in `system/nkc/file/`; their sources are also in `examples/nkc/`:

| File | Test | Controls |
| --- | --- | --- |
| PONG.HEX | Small new Z80 Pong game with GDP graphics and AY effects | W/S or Up/Down; ESC returns to monitor |
| GDPTEST.HEX | Four graphics pages, vectors and text | ESC returns to monitor |
| SOUNDTEST.HEX | AY melody/tone test | ESC silences sound and returns |

Load a HEX file with JEMU's Load button. These files contain an entry record and start automatically.
The matching ASM sources and `NKC_COMMON.INC` are included for experimentation with JEMU's Z80 assembler.
Only RAM addresses 8000h-FFFFh are accepted; Intel HEX checksums are checked before memory is changed.
Raw BIN files load at 8800h by default. Change the address under Extras if needed, then select **Run loaded RAM program**.
Use a reset between unrelated programs if the previous program has changed the monitor's workspace.

## Original CAS example: Blume

The original `cassample.dat` is available from the upstream NKCEmu resources folder; it is not included in this package. Save it as `Blume.dat` if desired.

1. Reset to the Grundprogramm and insert `Blume.dat` using Load or File > Cassette controls.
2. Type `W`, Enter, then `1`, Enter to load the next cassette record.
3. Wait for `OK M=Men`, then press `M` (no Enter).
4. Type `2`, Enter; at `starten Adr:` enter `8844`, Enter.
5. The original flower example is drawn. Its named entry is BLUME at 8844h, not the leaf subroutine at 8800h.

## Other ROMs and devices

Extras provides direct entry to GOSI at 2000h and the assembler/debugger at 6000h.
IOE input switches can be set in Extras; output latch values can be inspected there too.
CENT output is captured as text. CAS output bytes can be saved using **Save CAS output recording**.
The common cassette dialog supports Play, Pause, Rewind and Eject.

## Current limits

This is a usable initial Z80 configuration, not every NKC module. Floppy/BANKBOOT,
68000 boards, physical printer hardware and light-pen input are not implemented.
GDP busy timing and the 6850 serial transfer timing are approximate; cassette images are decoded bytes,
not WAV audio or a full analogue cassette/modem simulation. The initial display is monochrome green.

Original firmware and Blume are separate historical software, obtained from
[Nightwulf/NKCEmu](https://github.com/Nightwulf/NKCEmu). Redistribution of the four ROMs with JEMU
has been confirmed by the maintainer; original copyright remains in force. Blume is not bundled.
The JAR contains no NKC ROM images.
Pong and the GDP/SOUND/BASIC tests were written for this implementation.
See `licenses/NKC-NOTICE.txt` for implementation references and credits.
