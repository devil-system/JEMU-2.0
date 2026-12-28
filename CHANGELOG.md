# Changelog

## 2.0.8

### Game Boy / Game Boy Color / Super Game Boy

- Correct LY readback during the last VBlank scanline: LY becomes zero at dot 4,
  while the PPU remains in VBlank until the scanline ends. Frame length remains
  70,224 PPU dots.
- Fix Tomb Raider's corrupted startup graphics and language-selection screen.
  Its scanline palette updates now start at the expected point in VBlank.
- Add 48 firmware-free regression checks for LY, STAT interrupts and frame timing
  across GB, GBC and SGB. Tomb Raider was also tested into gameplay using a local cartridge.

### PC 386 / 486

- Read the complete protected-mode-to-VM86 IRETD frame before committing CPU state,
  keeping returns restartable if a trailing stack read faults.
- Reject VM86 return addresses above FFFFh with a general-protection fault instead
  of silently truncating the instruction pointer.
- Restore IRETD's resume flag and model-specific high flags while preserving VM86
  IOPL/VM restrictions. AC/ID remain unavailable on the 386.
- Accept a valid 32-bit TSS whose linear base is zero.
- Check the I/O bitmap terminator for word/dword accesses spanning port FFFFh,
  instead of wrapping the permission check to port zero.
- Add 36 firmware-free monitor-style regression checks covering both CPU models.
  Existing arithmetic, paging, debug, TR6/TR7, selector, instruction-decoder and
  BIOS/CMOS/state tests also pass.

Windows 3.1 was cold-booted into Enhanced Mode on the 386DX/33 and 486/50 profiles.
Validation included WINVER, save/load-state, opening COMMAND.COM, executing VER,
and returning to Program Manager. These are compatibility corrections; no
guest clock increase or general performance improvement is claimed.

Download the complete portable package and keep its system directories beside
JEMU.jar. Java 8 or newer is required. Firmware installation requirements are
unchanged. No additional firmware or commercial game/Windows media is included.
