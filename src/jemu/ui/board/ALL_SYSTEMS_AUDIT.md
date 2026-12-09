# All registered systems: Board integration audit

123 variants / 50 machine classes. Structural checks passed: construction,
component state/labels, link endpoints and repeated observer attach/detach.
These checks do not certify complete hardware tracing or boot/gameplay.

The inventory now also discovers register/video source interfaces directly.
Real-access tests and currently instrumented paths are documented in COVERAGE.md.
Hardware created only during initialise() or cartridge insertion needs a live audit.

| Variant | Machine class | Chips | Links | Structural result |
| --- | --- | ---: | ---: | --- |
| ARCHIMEDES | jemu.system.archimedes.Archimedes | 10 | 11 | PASS |
| RISCPC | jemu.system.riscpc.RiscPC | 9 | 10 | PASS |
| BBC-B | jemu.system.bbc.BBC | 11 | 10 | PASS |
| ELECTRON | jemu.system.electron.Electron | 8 | 7 | PASS |
| 464PLUS | jemu.system.cpc.CPCPlus | 10 | 10 | PASS |
| 464PLUS128 | jemu.system.cpc.CPCPlus | 10 | 10 | PASS |
| 6128PLUS | jemu.system.cpc.CPCPlus | 10 | 10 | PASS |
| CPC464 | jemu.system.cpc.CPC | 10 | 10 | PASS |
| CPC464CRTC0 | jemu.system.cpc.CPC | 10 | 10 | PASS |
| CPC464A | jemu.system.cpc.CPC | 10 | 10 | PASS |
| CPC464ACRTC0 | jemu.system.cpc.CPC | 10 | 10 | PASS |
| CPC6128 | jemu.system.cpc.CPC | 10 | 10 | PASS |
| CPC6128CRTC0 | jemu.system.cpc.CPC | 10 | 10 | PASS |
| CPC664 | jemu.system.cpc.CPC | 10 | 10 | PASS |
| CPC664CRTC0 | jemu.system.cpc.CPC | 10 | 10 | PASS |
| GX4000 | jemu.system.cpc.CPCPlus | 9 | 9 | PASS |
| GX4000128 | jemu.system.cpc.CPCPlus | 9 | 9 | PASS |
| PCW8256 | jemu.system.pcw.PCW | 7 | 6 | PASS |
| PCW8512 | jemu.system.pcw.PCW | 7 | 6 | PASS |
| PCW9512 | jemu.system.pcw.PCW | 7 | 6 | PASS |
| PCW16 | jemu.system.pcw16.PCW16 | 7 | 6 | PASS |
| IIE | jemu.system.iie.AppleIIe | 6 | 5 | PASS |
| IIEDRIVE | jemu.system.iie.AppleIIe | 6 | 5 | PASS |
| ATARI2600 | jemu.system.atari2600.Atari2600 | 5 | 4 | PASS |
| AXL | jemu.system.axl.Atari800XL | 8 | 7 | PASS |
| AST | jemu.system.atari_st.AtariST | 11 | 11 | PASS |
| C128D | jemu.system.c128.C128D | 12 | 12 | PASS |
| C128D80 | jemu.system.c128.C128D | 12 | 12 | PASS |
| C64 | jemu.system.c64.C64 | 12 | 12 | PASS |
| AMIGA | jemu.system.amiga.Amiga500 | 11 | 10 | PASS |
| AMIGA2 | jemu.system.amiga.Amiga500 | 11 | 10 | PASS |
| AMIGA4 | jemu.system.amiga.Amiga500 | 11 | 10 | PASS |
| AMIGA600 | jemu.system.amiga.Amiga600 | 11 | 10 | PASS |
| AMIGA600TWO | jemu.system.amiga.Amiga600 | 11 | 10 | PASS |
| AMIGA600FOUR | jemu.system.amiga.Amiga600 | 11 | 10 | PASS |
| AMIGA1200 | jemu.system.amiga.Amiga1200 | 11 | 10 | PASS |
| AMIGA1200TWO | jemu.system.amiga.Amiga1200 | 11 | 10 | PASS |
| AMIGA1200FOUR | jemu.system.amiga.Amiga1200 | 11 | 10 | PASS |
| C16 | jemu.system.plus4.Plus4 | 5 | 4 | PASS |
| PETV216K | jemu.system.pet.PET | 6 | 5 | PASS |
| PETV232K | jemu.system.pet.PET | 6 | 5 | PASS |
| PETV28K | jemu.system.pet.PET | 6 | 5 | PASS |
| PETV432K | jemu.system.pet.PET | 6 | 5 | PASS |
| PLUS4 | jemu.system.plus4.Plus4 | 5 | 4 | PASS |
| SX64 | jemu.system.c64.C64 | 12 | 12 | PASS |
| VIC20 | jemu.system.vic20.VIC20 | 8 | 7 | PASS |
| VIC20E16K | jemu.system.vic20.VIC20 | 8 | 7 | PASS |
| VIC20E24K | jemu.system.vic20.VIC20 | 8 | 7 | PASS |
| VIC20E32K | jemu.system.vic20.VIC20 | 8 | 7 | PASS |
| VIC20E35K | jemu.system.vic20.VIC20 | 8 | 7 | PASS |
| VIC20E3K | jemu.system.vic20.VIC20 | 8 | 7 | PASS |
| VIC20E8K | jemu.system.vic20.VIC20 | 8 | 7 | PASS |
| VZ200 | jemu.system.vz.VZ | 6 | 5 | PASS |
| VZ200FDC | jemu.system.vz.VZ | 6 | 5 | PASS |
| VZ300 | jemu.system.vz.VZ | 6 | 5 | PASS |
| VZ300FDC | jemu.system.vz.VZ | 6 | 5 | PASS |
| DRAGON32 | jemu.system.dragon.Dragon | 11 | 10 | PASS |
| DRAGON64 | jemu.system.dragon.Dragon | 11 | 10 | PASS |
| EP64 | jemu.system.enterprise.Enterprise | 7 | 7 | PASS |
| EP128 | jemu.system.enterprise.Enterprise | 7 | 7 | PASS |
| EP64FDC | jemu.system.enterprise.Enterprise | 7 | 7 | PASS |
| EP128FDC | jemu.system.enterprise.Enterprise | 7 | 7 | PASS |
| SAMCOUPE | jemu.system.samcoupe.SamCoupe | 10 | 10 | PASS |
| AQUARIUS | jemu.system.aquarius.Aquarius | 5 | 4 | PASS |
| INTELLIVISION | jemu.system.intellivision.Intellivision | 6 | 5 | PASS |
| MSX | jemu.system.msx.MSX | 6 | 5 | PASS |
| MSX2128 | jemu.system.msx2.MSX2 | 8 | 7 | PASS |
| MSX2256 | jemu.system.msx2.MSX2 | 8 | 7 | PASS |
| MSX2 | jemu.system.msx2.MSX2 | 8 | 7 | PASS |
| MSX2P | jemu.system.msx2.MSX2 | 8 | 7 | PASS |
| MSX21M | jemu.system.msx2.MSX2 | 8 | 7 | PASS |
| MSX22M | jemu.system.msx2.MSX2 | 8 | 7 | PASS |
| MSX24M | jemu.system.msx2.MSX2 | 8 | 7 | PASS |
| PC48620 | jemu.system.pc486.PC486 | 22 | 21 | PASS |
| PC48625 | jemu.system.pc486.PC486 | 22 | 21 | PASS |
| PC48633 | jemu.system.pc486.PC486 | 22 | 21 | PASS |
| PC48640 | jemu.system.pc486.PC486 | 22 | 21 | PASS |
| PC48650 | jemu.system.pc486.PC486 | 22 | 21 | PASS |
| PC48666 | jemu.system.pc486.PC486 | 22 | 21 | PASS |
| FAMICOM | jemu.system.nes.NES | 5 | 4 | PASS |
| GBASM | jemu.system.gba.GBA | 7 | 6 | PASS |
| GBA | jemu.system.gba.GBA | 7 | 6 | PASS |
| GB | jemu.system.gbc.GBC | 6 | 5 | PASS |
| GBC | jemu.system.gbc.GBC | 6 | 5 | PASS |
| SGB | jemu.system.gbc.GBC | 6 | 5 | PASS |
| NESPAL | jemu.system.nes.NES | 5 | 4 | PASS |
| NESNTSC | jemu.system.nes.NES | 5 | 4 | PASS |
| SNESNTSC | jemu.system.snes.SNES | 16 | 22 | PASS |
| SNESNTSCLOW | jemu.system.snes.SNES | 16 | 22 | PASS |
| N64 | jemu.system.n64.N64 | 10 | 14 | PASS |
| ORIC | jemu.system.oric.Oric | 8 | 7 | PASS |
| ORIC1 | jemu.system.oric.Oric | 8 | 7 | PASS |
| A520EX | jemu.system.a520ex.Aleste520EX | 10 | 9 | PASS |
| Z9001 | jemu.system.z9001.Z9001 | 4 | 3 | PASS |
| KC85_1 | jemu.system.z9001.Z9001 | 4 | 3 | PASS |
| KC87 | jemu.system.z9001.Z9001 | 4 | 3 | PASS |
| A5105 | jemu.system.a5105.A5105 | 11 | 10 | PASS |
| TRS80 | jemu.system.trs80.TRS80 | 5 | 4 | PASS |
| COCO1 | jemu.system.coco.Coco | 8 | 7 | PASS |
| COCO2 | jemu.system.coco.Coco | 8 | 7 | PASS |
| COCO3 | jemu.system.coco.Coco | 8 | 7 | PASS |
| SEGAGEAR | jemu.system.sega.SMS | 6 | 5 | PASS |
| GENESIS | jemu.system.genesis.Genesis | 10 | 9 | PASS |
| GENESISNTSC | jemu.system.genesis.Genesis | 10 | 9 | PASS |
| GENESISPAL | jemu.system.genesis.Genesis | 10 | 9 | PASS |
| SEGAMASTER | jemu.system.sega.SMS | 6 | 5 | PASS |
| SEGAMASTERNTSC | jemu.system.sega.SMS | 6 | 5 | PASS |
| SG1000 | jemu.system.sg1000.SG1000 | 6 | 5 | PASS |
| SHARPFAMICOM | jemu.system.nes.NES | 5 | 4 | PASS |
| SPECTRUM128 | jemu.system.spectrum128k.Spectrum128k | 6 | 5 | PASS |
| SPECTRUMNEXT | jemu.system.next.SpectrumNext | 9 | 8 | PASS |
| SPECTRUM48 | jemu.system.spectrum.Spectrum | 5 | 4 | PASS |
| SPECTRUM128+3 | jemu.system.spectrum128k.Spectrum128k | 7 | 6 | PASS |
| ZX80 | jemu.system.zx.ZX | 5 | 4 | PASS |
| ZX81 | jemu.system.zx.ZX | 5 | 4 | PASS |
| TI99 | jemu.system.ti99.TI99 | 8 | 7 | PASS |
| TI99F18A | jemu.system.ti99.TI99 | 8 | 7 | PASS |
| TI99XB | jemu.system.ti99.TI99 | 8 | 7 | PASS |
| TI99EA | jemu.system.ti99.TI99 | 8 | 7 | PASS |
| TO8 | jemu.system.to8.TO8 | 7 | 6 | PASS |
| IIGS | jemu.system.iigs.AppleIIGS | 10 | 9 | PASS |
| SNESPAL | jemu.system.snes.SNES | 16 | 22 | PASS |
| SNESPALLOW | jemu.system.snes.SNES | 16 | 22 | PASS |

Internal rendering, coprocessor execution, disk-media protocols and DMA origins are not universally covered. See COVERAGE.md for the remaining gaps.
