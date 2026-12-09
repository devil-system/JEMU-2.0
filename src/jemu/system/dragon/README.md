# Dragon 32/64

This package adds the Dragon 32 and Dragon 64 system core without changing
`Computer.java`. The caller can register the classes in its own
`ComputerDescriptor` table.

## ROM resources

Provide a legally obtained system ROM on the class path at:

- `jemu/system/dragon/rom/DRAGON32.ROM` (or `DRAGON32.BIN` / `DRAGON.ROM`)
- `jemu/system/dragon/rom/DRAGON64.ROM` (or `DRAGON64.BIN`; the Dragon 32
  image is accepted as a fallback)

The loader accepts the usual 16 KiB Dragon 32 image and a 32 KiB Dragon 64
image. No ROM is bundled in this source tree.

## Architecture

- `Dragon` reuses JEMU's MC6809, MC6847-compatible video, PIA and sound
  devices, with Dragon PAL timing (50 Hz / 312 lines).
- `DragonKeyboard` implements the Dragon PA0-PA6 / PB0-PB7 matrix.
- `DragonMemory` implements the Dragon 32 map and Dragon 64 PB2 ROM-select,
  SAM page-1 and SAM map-type RAM mapping.

The reference used for the Dragon-specific wiring and memory behavior is
`https://github.com/eyalabraham/dragon` together with the Dragon hardware
memory-map references.
