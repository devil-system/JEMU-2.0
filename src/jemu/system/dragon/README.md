# Dragon 32/64

Dragon 32 and Dragon 64 are selectable from the Computer menu.

## ROM resources

Copy legally obtained, extracted ROM files beside JEMU.jar into:

- `system/dragon/rom/DRAGON32.ROM` (or `DRAGON32.BIN` / `DRAGON.ROM`)
- `system/dragon/rom/DRAGON64.ROM` (or `DRAGON64.BIN`; the Dragon 32
  image is accepted as a fallback)

Dragon 32 requires a 16 KiB image. Dragon 64 accepts a combined 32 KiB
`DRAGON64.ROM` or the two 16 KiB files `DRAGON64_1.ROM` and
`DRAGON64_2.ROM`. A single 16 KiB bank permits only 32K-mode startup.
Missing or invalid ROMs show installation help in the emulator display.
See `system/dragon/ROM_SETUP_EN.md` for details. Original ROMs are not bundled;
`system_copyrighted` is deliberately not searched by the emulator.

## Architecture

- `Dragon` reuses JEMU's MC6809, MC6847-compatible video, PIA and sound
  devices, with Dragon PAL timing (50 Hz / 312 lines).
- `DragonKeyboard` implements the Dragon PA0-PA6 / PB0-PB7 matrix.
- `DragonMemory` implements the Dragon 32 map and Dragon 64 PB2 ROM-select,
  SAM page-1 and SAM map-type RAM mapping.

The reference used for the Dragon-specific wiring and memory behavior is
`https://github.com/eyalabraham/dragon` together with the Dragon hardware
memory-map references.
