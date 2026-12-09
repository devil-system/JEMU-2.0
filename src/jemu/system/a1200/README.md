# jemu.system.a1200 — Commodore Amiga 1200

Target machine: **68EC020 @ 14.187580 MHz (PAL), AGA ("Lisa" + "Alice"),
2 MB Chip RAM, Kickstart 3.1 (512 KB at $FC0000), full 32-bit addressing.**

This package is being built as a **separate port**. `jemu.system.a500` is a
hard constraint and is *never* modified. Because the A500 chipset classes
(Agnus, Denise, Paula, CIA8520, AmigaChipset, Gary, ...) are tightly bound to
the concrete type `Amiga500` and call each other across the whole package,
the A1200 cannot reuse them without touching `a500` — so it gets its own
copy/port whose root type is `Amiga1200`.

## Current state (Milestone 1+ — DONE, green)

- `Amiga1200Cpu` — the 68EC020, implemented as `jemu.core.cpu.MC68020` with a
  full 32-bit view (the CPU core is complete and regression-tested
  separately: BF*, PACK/UNPK, 32-bit MUL/DIV, CAS/CAS2, CHK2/CMP2, MOVES,
  TRAPcc, M-bit stacks, format-$0 exception frames, RTE).
- `A1200Bus` — 32-bit A1200 memory bus: 2 MB Chip RAM, 512 KB Kickstart at
  $FC0000, ROM-overlay to the bottom 512 KB after reset.
- `Amiga1200` — `Computer` system shell; loads Kickstart 3.1 from
  `a1200/rom`; implements the `Computer` contract (video stubs for now).
- `Amiga1200CoreTest` — reset/overlay/Chip-RAM/Kickstart checks.
- `Amiga1200CpuIntegrationTest` — runs 68020-only instructions
  (MULU.L-64, PACK, BFEXTU, CAS.W) end-to-end over the A1200 bus.

Run the self tests with:
```
java jemu.system.a1200.Amiga1200CoreTest
java jemu.system.a1200.Amiga1200CpuIntegrationTest
```

## Milestone 2 — Chipset / device port (NOT started)

This is the large, **atomic** step: port the A500 device layer into this
package rebased on `Amiga1200`, so video/audio/input become available.
Because every device references the parent and its siblings, the port must
land as one coherent unit (copy + rename `Amiga500` -> `Amiga1200` + change
the package), then the CPU is rewired from the 68000-specific core to
`Amiga1200Cpu` (the 68020 equivalent of the A500 `AmigaCpu` bus bridge).

Files to port from `jemu.system.a500` (unmodified there):
`AmigaChipset`, `Agnus`, `Denise`, `Paula`, `CIA8520`, `Gary`, `AmigaRenderer`,
plus the input/floppy/save-state companions. The 68000-only `Amiga500MC68000`
is **not** ported — `Amiga1200Cpu` (extends `MC68020`) replaces it.

Note: an AGA A1200 Kickstart 3.1 can only fully boot once Lisa/Alice are in;
until then the A1200 is not registered in the system list / has no video.

## Milestone 3 — AGA specifics

- "Lisa": 256-colour/HAM8 modes, extra colour regs, AGA bitplane fetch.
- "Alice": 2 MB Chip DMA window, 32-bit-ish display DMA, AGA copper.
- Register the A1200 in `jemu.core.device.Computer.COMPUTERS` once video works.
