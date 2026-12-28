/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Game Boy Advance.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gba;

import jemu.core.cpu.ARM7TDMI;
import jemu.core.device.memory.Memory;
import java.util.Arrays;

public class GBAMemory extends Memory {

    public static final int INT_VBLANK = 0x0001;
    public static final int INT_HBLANK = 0x0002;
    public static final int INT_VCCOUNT = 0x0004;
    public static final int INT_TIMER0 = 0x0008;
    public static final int INT_TIMER1 = 0x0010;
    public static final int INT_TIMER2 = 0x0020;
    public static final int INT_TIMER3 = 0x0040;
    public static final int INT_SERIAL = 0x0080;
    public static final int INT_DMA0 = 0x0100;
    public static final int INT_DMA1 = 0x0200;
    public static final int INT_DMA2 = 0x0400;
    public static final int INT_DMA3 = 0x0800;
    public static final int INT_KEYPAD = 0x1000;
    public static final int INT_GAMEPAK = 0x2000;

    private static final int BIOS_SIZE = 0x4000; // 16KB
    private static final int EWRAM_SIZE = 0x40000; // 256KB
    private static final int IWRAM_SIZE = 0x8000; // 32KB
    private static final int PALRAM_SIZE = 0x400; // 1KB
    private static final int VRAM_SIZE = 0x18000; // 96KB
    private static final int OAM_SIZE = 0x400; // 1KB
    private static final int SRAM_SIZE = 0x10000; // 64KB

    protected byte[] bios = new byte[BIOS_SIZE];
    protected byte[] ewram = new byte[EWRAM_SIZE];
    protected byte[] iwram = new byte[IWRAM_SIZE];
    protected byte[] palram = new byte[PALRAM_SIZE];
    protected byte[] vram = new byte[VRAM_SIZE];
    protected byte[] oam = new byte[OAM_SIZE];
    protected byte[] sram = new byte[SRAM_SIZE];
    protected byte[] rom = new byte[0];

    protected GBAIORegisters io;
    protected db.BackupType backupType = db.BackupType.BACKUP_NONE;
    protected GBABackup backup;

    protected ARM7TDMI cpu;
    protected GBAPPU ppu;
    protected GBAAPU apu;
    protected GBATimer timer;
    protected GBAJoypad joypad;
    protected GBADMA dma;
    protected GBA gba;

    protected int postFlag = 0;
    protected int romMask = 0x01FFFFFF;

    // Last BIOS read value for protection (reference: lastBIOSREAD)
    protected int lastBIOSRead = 0;

    public GBAMemory() {
        super("GBA Memory", 0x10000000);
        io = new GBAIORegisters(this);
        backup = new GBABackup();
    }

    public void setCPU(ARM7TDMI cpu) {
        this.cpu = cpu;
    }

    public void setPPU(GBAPPU ppu) {
        this.ppu = ppu;
    }

    public void setAPU(GBAAPU apu) {
        this.apu = apu;
    }

    public void setTimer(GBATimer t) {
        this.timer = t;
    }

    public void setJoypad(GBAJoypad jp) {
        this.joypad = jp;
    }

    public void setDMA(GBADMA dma) {
        this.dma = dma;
    }

    public void setGBA(GBA gba) {
        this.gba = gba;
    }

    private void flushPPUForGraphicsWrite() {
        if (ppu != null) {
            ppu.flushForStateChange();
        }
    }

    public void setPostFlag(int v) {
        this.postFlag = v;
        io.postflg = v;
    }

    public void setBios(byte[] data) {
        Arrays.fill(bios, (byte) 0);
        int len = Math.min(data.length, BIOS_SIZE);
        System.arraycopy(data, 0, bios, 0, len);
    }

    public void setROM(byte[] data) {
        this.rom = (data != null) ? data : new byte[0];
        if (rom.length > 0) {
            int size = 1;
            while (size < rom.length) size <<= 1;
            romMask = size - 1;
            if (romMask > 0x01FFFFFF) romMask = 0x01FFFFFF;
        } else {
            romMask = 0x01FFFFFF;
        }
    }

    public void setBackupType(db.BackupType type) {
        this.backupType = type;
        backup.setType(type);
    }

    @Override
    public void reset() {
        Arrays.fill(ewram, (byte) 0);
        Arrays.fill(iwram, (byte) 0);
        Arrays.fill(palram, (byte) 0);
        Arrays.fill(vram, (byte) 0);
        Arrays.fill(oam, (byte) 0);
        lastBIOSRead = 0;
        io.reset();
        backup.reset();
    }

    public void requestInterrupt(int bits) {
        io.requestInterrupt(bits);
        if (cpu != null && cpu.isHalted()) {
            if ((io.ie & io.ifl) != 0) {
                cpu.setHalted(false);
            }
        }
    }

    // ==================== BYTE READ ====================

    @Override
    public int readByte(int address) {
        int addr = address & 0x0FFFFFFF;
        int region = addr >>> 24;
        switch (region) {
            case 0x00: // BIOS
                if (addr < BIOS_SIZE) {
                    // BIOS protection: only readable when PC is in BIOS
                    if (canReadBIOS(addr)) {
                        int val = bios[addr] & 0xFF;
                        // Update lastBIOSRead with the full 32-bit aligned word
                        int aligned = addr & ~3;
                        lastBIOSRead =
                                (bios[aligned] & 0xFF)
                                        | ((bios[aligned + 1] & 0xFF) << 8)
                                        | ((bios[aligned + 2] & 0xFF) << 16)
                                        | ((bios[aligned + 3] & 0xFF) << 24);
                        return val;
                    } else {
                        // Return last read value, byte-selected
                        return (lastBIOSRead >> ((addr & 3) << 3)) & 0xFF;
                    }
                }
                return openBusByte(addr);

            case 0x02: // EWRAM
                return ewram[addr & (EWRAM_SIZE - 1)] & 0xFF;

            case 0x03: // IWRAM
                return iwram[addr & (IWRAM_SIZE - 1)] & 0xFF;

            case 0x04: // IO Registers
                if ((addr & 0xFFFF) < 0x400) {
                    return io.readByte(addr & 0x3FF);
                }
                return openBusByte(addr);

            case 0x05: // Palette RAM
                return palram[addr & (PALRAM_SIZE - 1)] & 0xFF;

            case 0x06: // VRAM
                return vram[mapVRAM(addr)] & 0xFF;

            case 0x07: // OAM
                return oam[addr & (OAM_SIZE - 1)] & 0xFF;

            case 0x08:
            case 0x09: // ROM Wait State 0
            case 0x0A:
            case 0x0B: // ROM Wait State 1
            case 0x0C: // ROM Wait State 2 (lower)
                return readROM(addr);

            case 0x0D: // ROM Wait State 2 (upper) / EEPROM
                if (isEEPROMAddress(address)) {
                    return backup.readEEPROM8();
                }
                return readROM(addr);

            case 0x0E:
            case 0x0F: // SRAM/Flash
                return backup.read(addr & 0xFFFF);

            default:
                return openBusByte(addr);
        }
    }

    // ==================== BYTE WRITE ====================

    @Override
    public int writeByte(int address, int value) {
        int addr = address & 0x0FFFFFFF;
        int region = addr >>> 24;
        int v = value & 0xFF;
        switch (region) {
            case 0x00: // BIOS - read only
                break;

            case 0x02: // EWRAM
                ewram[addr & (EWRAM_SIZE - 1)] = (byte) v;
                break;

            case 0x03: // IWRAM
                iwram[addr & (IWRAM_SIZE - 1)] = (byte) v;
                break;

            case 0x04: // IO Registers
                if ((addr & 0xFFFF) < 0x400) {
                    io.writeByte(addr & 0x3FF, v);
                }
                break;

            case 0x05:
                {
                    // Palette RAM: 8-bit writes duplicate the byte to both halves of the halfword
                    // Reference: writePalette16(1022 & e, Math.imul(255 & r, 257))
                    flushPPUForGraphicsWrite();
                    int a = addr & (PALRAM_SIZE - 1) & ~1;
                    palram[a] = (byte) v;
                    palram[a | 1] = (byte) v;
                    break;
                }

            case 0x06:
                {
                    // VRAM: 8-bit writes are special
                    // Reference: writeVRAM8Preliminary
                    // - Writes to BG area duplicate byte to halfword
                    // - Writes to OBJ area (>= 0x10000 in modes 0-2, >= 0x14000 in modes 3-5) are
                    // ignored
                    int bgMode = (ppu != null) ? ppu.getBGMode() : 0;
                    int objBoundary = (bgMode >= 3) ? 0x14000 : 0x10000;
                    int vAddr = mapVRAM(addr);

                    if (vAddr < objBoundary) {
                        flushPPUForGraphicsWrite();
                        int aligned = vAddr & ~1;
                        vram[aligned] = (byte) v;
                        vram[aligned | 1] = (byte) v;
                    }
                    // Writes to OBJ VRAM area via 8-bit are ignored
                    break;
                }

            case 0x07: // OAM - 8-bit writes are ignored
                // Reference: writeVRAM8Preliminary default case = OAMAccess (no write)
                break;

            case 0x08:
            case 0x09:
            case 0x0A:
            case 0x0B:
            case 0x0C:
                // ROM writes go to cartridge (GPIO, etc.)
                if (backup != null) {
                    // Some cartridges have GPIO at ROM addresses
                }
                break;

            case 0x0D:
                if (isEEPROMAddress(address)) {
                    backup.writeEEPROM8(v);
                }
                break;

            case 0x0E:
            case 0x0F: // SRAM/Flash
                backup.write(addr & 0xFFFF, v);
                break;
        }
        return v;
    }

    // ==================== 16-BIT ACCESS ====================

    public int readShort(int address) {
        // EEPROM check
        if (isEEPROMAddress(address)) {
            return backup.readEEPROM16() & 1;
        }

        int addr = address & 0x0FFFFFFF;
        int region = addr >>> 24;

        // SRAM: 16-bit reads return the byte mirrored
        // Reference: readSRAM16 = readSRAM(65534 & e) * 257
        if (region == 0x0E || region == 0x0F) {
            int sramByte = backup.read(addr & 0xFFFE);
            return (sramByte & 0xFF) * 0x0101; // duplicate byte
        }

        if (region == 0x00 && addr >= BIOS_SIZE) {
            return openBusShort(addr);
        }

        if (region == 0x04) {
            if ((addr & 0xFFFF) < 0x400) {
                return io.readShort(addr & 0x3FF);
            }
            return openBusShort(addr);
        }

        int a = address & ~1; // force halfword alignment
        return (readByte(a) & 0xFF) | ((readByte(a + 1) & 0xFF) << 8);
    }

    public void writeShort(int address, int value) {
        // EEPROM check
        if (isEEPROMAddress(address)) {
            backup.writeEEPROM16(value & 1);
            return;
        }

        int addr = address & 0x0FFFFFFF;
        int region = addr >>> 24;

        // SRAM: 16-bit writes write a byte selected by address bit 1
        // Reference: writeSRAM16 = writeSRAM(65534 & e, r >> ((2 & e) << 3) & 255)
        if (region == 0x0E || region == 0x0F) {
            int sramAddr = addr & 0xFFFE;
            int sramByte = (value >> ((addr & 2) << 3)) & 0xFF;
            backup.write(sramAddr & 0xFFFF, sramByte);
            return;
        }

        switch (region) {
            case 0x04:
                if ((addr & 0xFFFF) < 0x400) {
                    io.writeShort(addr & 0x3FF, value);
                }
                return;
            case 0x05:
                writePalRAM16(addr, value);
                return;
            case 0x06:
                writeVRAM16(addr, value);
                return;
            case 0x07:
                writeOAM16(addr, value);
                return;
        }

        int a = address & ~1;
        writeByte(a, value & 0xFF);
        writeByte(a + 1, (value >> 8) & 0xFF);
    }

    // ==================== 32-BIT ACCESS ====================

    public int readInt(int address) {
        if (isEEPROMAddress(address)) {
            return backup.readEEPROM32();
        }

        int addr = address & 0x0FFFFFFF;
        int region = addr >>> 24;

        // SRAM: 32-bit reads return the byte mirrored to all 4 bytes
        // Reference: readSRAM32 = readSRAM(65532 & e) * 16843009
        if (region == 0x0E || region == 0x0F) {
            int sramByte = backup.read(addr & 0xFFFC);
            return (sramByte & 0xFF) * 0x01010101;
        }

        if (region == 0x00 && addr >= BIOS_SIZE) {
            return openBusInt();
        }

        if (region == 0x04) {
            if ((addr & 0xFFFF) < 0x400) {
                return io.readInt(addr & 0x3FF);
            }
            return openBusInt();
        }

        int a = address & ~3;
        return (readByte(a) & 0xFF)
                | ((readByte(a + 1) & 0xFF) << 8)
                | ((readByte(a + 2) & 0xFF) << 16)
                | ((readByte(a + 3) & 0xFF) << 24);
    }

    public void writeInt(int address, int value) {
        if (isEEPROMAddress(address)) {
            backup.writeEEPROM32(value);
            return;
        }

        int addr = address & 0x0FFFFFFF;
        int region = addr >>> 24;

        // SRAM: 32-bit writes write only the lowest byte
        // Reference: writeSRAM32 = writeSRAM(65532 & e, 255 & r)
        if (region == 0x0E || region == 0x0F) {
            backup.write(addr & 0xFFFC & 0xFFFF, value & 0xFF);
            return;
        }

        switch (region) {
            case 0x04:
                if ((addr & 0xFFFF) < 0x400) {
                    io.writeInt(addr & 0x3FF, value);
                }
                return;
            case 0x05:
                writePalRAM16(addr, value);
                writePalRAM16(addr + 2, value >> 16);
                return;
            case 0x06:
                writeVRAM16(addr, value);
                writeVRAM16(addr + 2, value >> 16);
                return;
            case 0x07:
                writeOAM16(addr, value);
                writeOAM16(addr + 2, value >> 16);
                return;
        }

        int a = address & ~3;
        writeByte(a, value & 0xFF);
        writeByte(a + 1, (value >> 8) & 0xFF);
        writeByte(a + 2, (value >> 16) & 0xFF);
        writeByte(a + 3, (value >> 24) & 0xFF);
    }

    // ==================== BACKUP TYPE HELPERS ====================

    private boolean isEEPROMBackup() {
        return backupType == db.BackupType.BACKUP_EEPROM_4K
                || backupType == db.BackupType.BACKUP_EEPROM_64K;
    }

    private boolean isEEPROMAddress(int address) {
        if (!isEEPROMBackup()) return false;
        int addr = address & 0x0FFFFFFF;
        int region = addr >>> 24;
        if (region != 0x0D) return false;
        int offset = addr & 0x01FFFFFF;
        int eepromStart = (rom.length > 0x01000000) ? Math.max(rom.length, 0x01FFFF00) : 0x01000000;
        return offset >= eepromStart;
    }

    // ==================== VRAM DIRECT ACCESS (for PPU) ====================

    public int readVRAM8(int addr) {
        return vram[mapVRAM(addr)] & 0xFF;
    }

    public int readVRAM16(int addr) {
        int a = mapVRAM(addr & ~1);
        // Bounds check for safety
        if (a + 1 >= vram.length) return 0;
        return (vram[a] & 0xFF) | ((vram[a + 1] & 0xFF) << 8);
    }

    public void writeVRAM8(int addr, int val) {
        flushPPUForGraphicsWrite();
        int a = mapVRAM(addr);
        if (a < vram.length) {
            vram[a] = (byte) val;
        }
    }

    public void writeVRAM16(int addr, int val) {
        flushPPUForGraphicsWrite();
        int a = mapVRAM(addr & ~1);
        if (a + 1 >= vram.length) return;
        vram[a] = (byte) (val & 0xFF);
        vram[a + 1] = (byte) ((val >> 8) & 0xFF);
    }

    public int readPalRAM16(int addr) {
        int a = (addr & ~1) & (PALRAM_SIZE - 1);
        return (palram[a] & 0xFF) | ((palram[a + 1] & 0xFF) << 8);
    }

    public void writePalRAM16(int addr, int val) {
        flushPPUForGraphicsWrite();
        int a = (addr & ~1) & (PALRAM_SIZE - 1);
        palram[a] = (byte) (val & 0xFF);
        palram[a + 1] = (byte) ((val >> 8) & 0xFF);
    }

    public int readOAM16(int addr) {
        int a = (addr & ~1) & (OAM_SIZE - 1);
        return (oam[a] & 0xFF) | ((oam[a + 1] & 0xFF) << 8);
    }

    public void writeOAM16(int addr, int val) {
        flushPPUForGraphicsWrite();
        int a = (addr & ~1) & (OAM_SIZE - 1);
        oam[a] = (byte) (val & 0xFF);
        oam[a + 1] = (byte) ((val >> 8) & 0xFF);
    }

    // ==================== ROM ACCESS ====================

    protected int readROM(int address) {
        int offset = (address & 0x01FFFFFF) & romMask;
        if (offset >= rom.length) {
            return openBusByte(address);
        }
        return rom[offset] & 0xFF;
    }

    private boolean canReadBIOS(int addr) {
        if (addr >= BIOS_SIZE) {
            return false;
        }
        if (cpu == null) {
            return true;
        }
        int pc = cpu.getProgramCounter() & 0x0FFFFFFF;
        int rawPc = cpu.getRawPC() & 0x0FFFFFFF;
        return pc < BIOS_SIZE || rawPc < BIOS_SIZE;
    }

    protected int openBusInt() {
        return (cpu != null) ? cpu.getCurrentFetchValue() : 0;
    }

    protected int openBusShort(int address) {
        return (openBusInt() >> ((address & 2) << 3)) & 0xFFFF;
    }

    protected int openBusByte(int address) {
        return (openBusInt() >> ((address & 3) << 3)) & 0xFF;
    }

    // ==================== VRAM ADDRESS MAPPING ====================

    /**
     * Map VRAM address. VRAM is 96KB (0x18000). Address bits 0-16 are used (0x1FFFF = 128KB). The
     * upper 32KB (0x10000-0x17FFF) mirrors into 0x10000-0x17FFF. The range 0x18000-0x1FFFF mirrors
     * back to 0x10000-0x17FFF.
     */
    protected int mapVRAM(int address) {
        int off = address & 0x1FFFF;
        if (off >= 0x18000) {
            off = 0x10000 + (off & 0x7FFF);
        }
        return off;
    }

    // ==================== ACCESSORS ====================

    public byte[] getOAM() {
        return oam;
    }

    public byte[] getPalRAM() {
        return palram;
    }

    public byte[] getVRAM() {
        return vram;
    }

    public byte[] getEWRAM() {
        return ewram;
    }

    public byte[] getIWRAM() {
        return iwram;
    }

    public byte[] getSRAM() {
        return sram;
    }

    public byte[] getROM() {
        return rom;
    }

    public GBABackup getBackup() {
        return backup;
    }

    public db.BackupType getBackupType() {
        return backupType;
    }

    public GBAIORegisters getIO() {
        return io;
    }

    public GBA getGBA() {
        return gba;
    }

    public int getIE() {
        return io.ie;
    }

    public int getIF() {
        return io.ifl;
    }

    public int getIME() {
        return io.ime;
    }
}
