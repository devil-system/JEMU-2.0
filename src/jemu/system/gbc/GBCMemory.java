/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps Game Boy CPU memory, cartridge banks, DMA and hardware registers.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gbc;

import jemu.core.cpu.LR35902;
import jemu.core.device.memory.Memory;

/** GBC Memory mit SGB-Unterstützung. Die SGB-Kommunikation läuft über den Joypad-Port (REG_P1). */
public class GBCMemory extends Memory {

    public static final int INT_VBLANK = 0x01;
    public static final int INT_LCD = 0x02;
    public static final int INT_TIMER = 0x04;
    public static final int INT_SERIAL = 0x08;
    public static final int INT_JOYPAD = 0x10;

    public static final int REG_P1 = 0xFF00;
    public static final int REG_SB = 0xFF01;
    public static final int REG_SC = 0xFF02;
    public static final int REG_DIV = 0xFF04;
    public static final int REG_TIMA = 0xFF05;
    public static final int REG_TMA = 0xFF06;
    public static final int REG_TAC = 0xFF07;
    public static final int REG_IF = 0xFF0F;
    public static final int REG_LCDC = 0xFF40;
    public static final int REG_STAT = 0xFF41;
    public static final int REG_SCY = 0xFF42;
    public static final int REG_SCX = 0xFF43;
    public static final int REG_LY = 0xFF44;
    public static final int REG_LYC = 0xFF45;
    public static final int REG_DMA = 0xFF46;
    public static final int REG_BGP = 0xFF47;
    public static final int REG_OBP0 = 0xFF48;
    public static final int REG_OBP1 = 0xFF49;
    public static final int REG_WY = 0xFF4A;
    public static final int REG_WX = 0xFF4B;
    public static final int REG_KEY1 = 0xFF4D;
    public static final int REG_VBK = 0xFF4F;
    public static final int REG_BOOT = 0xFF50;
    public static final int REG_HDMA1 = 0xFF51;
    public static final int REG_HDMA2 = 0xFF52;
    public static final int REG_HDMA3 = 0xFF53;
    public static final int REG_HDMA4 = 0xFF54;
    public static final int REG_HDMA5 = 0xFF55;
    public static final int REG_BGPI = 0xFF68;
    public static final int REG_BGPD = 0xFF69;
    public static final int REG_OBPI = 0xFF6A;
    public static final int REG_OBPD = 0xFF6B;
    public static final int REG_SVBK = 0xFF70;
    public static final int REG_IE = 0xFFFF;

    protected static final int HDMA_BLOCK_CYCLES_NORMAL = 32;

    protected byte[] wram = new byte[0x8000];
    protected byte[] hram = new byte[0x7F];
    protected byte[] oam = new byte[0xA0];
    protected byte[] ioReg = new byte[0x80];

    protected int wramBank = 1;
    protected int intFlag = 0xE1;
    protected int intEnable = 0x00;

    protected LR35902 cpu;
    protected GBCPPU ppu;
    protected GBCAPU apu;
    protected GBCTimer timer;
    protected GBCJoypad joypad;
    protected GBCCartridge cartridge;
    protected GBC gbc;
    protected GBCSgb sgb = null; // NEU

    protected int hdmaSrc = 0;
    protected int hdmaDst = 0;
    protected int hdmaLen = 0;
    protected boolean hdmaActive = false;

    protected boolean speedSwitchPending = false;
    protected boolean doubleSpeed = false;

    protected byte[] rom = null;
    protected boolean bootRomEnabled = false;
    protected boolean bootRomIsCGB = false;

    // =========================================================================
    // Konstruktor
    // =========================================================================

    public GBCMemory() {
        super("GBC Memory", 0x10000);
    }

    // =========================================================================
    // Setter
    // =========================================================================

    public void setCPU(LR35902 cpu) {
        this.cpu = cpu;
    }

    public void setPPU(GBCPPU ppu) {
        this.ppu = ppu;
    }

    public void setAPU(GBCAPU apu) {
        this.apu = apu;
    }

    public void setTimer(GBCTimer timer) {
        this.timer = timer;
    }

    public void setJoypad(GBCJoypad jp) {
        this.joypad = jp;
    }

    public void setCartridge(GBCCartridge c) {
        this.cartridge = c;
    }

    public void setGBC(GBC g) {
        this.gbc = g;
    }

    public void setSGB(GBCSgb sgb) {
        this.sgb = sgb;
    } // NEU

    // =========================================================================
    // Reset
    // =========================================================================

    @Override
    public void reset() {
        for (int i = 0; i < wram.length; i++) wram[i] = 0;
        for (int i = 0; i < hram.length; i++) hram[i] = 0;
        for (int i = 0; i < oam.length; i++) oam[i] = 0;
        for (int i = 0; i < ioReg.length; i++) ioReg[i] = 0;

        intFlag = 0xE1;
        intEnable = 0x00;
        wramBank = 1;
        hdmaSrc = 0;
        hdmaDst = 0;
        hdmaLen = 0;
        hdmaActive = false;
        speedSwitchPending = false;
        doubleSpeed = false;
        bootRomEnabled = (rom != null && rom.length > 0);
        bootRomIsCGB = (rom != null && rom.length > 0x100);
        ioReg[0x50] = (byte) (bootRomEnabled ? 0x00 : 0x01);
    }

    public void setBootRomIODefaults() {
        for (int i = 0; i < ioReg.length; i++) ioReg[i] = 0;
        ioReg[0x00] = (byte) 0xCF;
        ioReg[0x50] = (byte) 0x00;
        intFlag = 0xE0;
        intEnable = 0x00;
        wramBank = 1;
    }

    // =========================================================================
    // Interrupt-Handling
    // =========================================================================

    public void requestInterrupt(int bit) {
        intFlag = (intFlag | bit) | 0xE0;
    }

    public void clearIF(int bit) {
        intFlag = (intFlag & ~bit) | 0xE0;
    }

    public int getIF() {
        return intFlag & 0xFF;
    }

    public int getIE() {
        return intEnable & 0xFF;
    }

    // =========================================================================
    // LCD-Zugriffsprüfungen
    // =========================================================================

    protected boolean isLCDOn() {
        return ppu != null && (ppu.getLCDC() & 0x80) != 0;
    }

    protected boolean cpuCanAccessVRAM() {
        if (!isLCDOn()) return true;
        return ppu.getMode() != 3;
    }

    protected boolean cpuCanAccessOAM() {
        if (!isLCDOn()) return true;
        int mode = ppu.getMode();
        return mode != 2 && mode != 3;
    }

    protected boolean cpuCanAccessCGBPalette() {
        if (!isLCDOn()) return true;
        return ppu.getMode() != 3;
    }

    // =========================================================================
    // DMA-Hilfsmethoden
    // =========================================================================

    protected int dmaCycles(int normalCycles) {
        return doubleSpeed ? (normalCycles << 1) : normalCycles;
    }

    protected void stallCPU(int normalCycles) {
        if (cpu != null) cpu.stallCycles(dmaCycles(normalCycles));
    }

    // =========================================================================
    // Boot-ROM / Cartridge-Lesen
    // =========================================================================

    protected int readBootOrCartROM(int address) {
        if (bootRomEnabled && rom != null) {
            if (address < 0x0100 && address < rom.length) {
                return rom[address] & 0xFF;
            }
            if (bootRomIsCGB && address >= 0x0200 && address < 0x0900 && address < rom.length) {
                return rom[address] & 0xFF;
            }
        }
        return cartridge != null ? cartridge.readROM(address) : 0xFF;
    }

    public void setRom(byte[] rom) {
        loadRom(rom);
    }

    public void loadRom(byte[] rom) {
        this.rom = rom;
        bootRomEnabled = (rom != null && rom.length > 0);
        bootRomIsCGB = (rom != null && rom.length > 0x100);
        ioReg[0x50] = (byte) (bootRomEnabled ? 0x00 : 0x01);
    }

    public boolean isBootRomEnabled() {
        return bootRomEnabled;
    }

    // =========================================================================
    // Speicher-Lesen
    // =========================================================================

    @Override
    public int readByte(int address) {
        address &= 0xFFFF;

        if (address < 0x8000) return readBootOrCartROM(address);
        if (address < 0xA000) {
            if (!cpuCanAccessVRAM()) return 0xFF;
            return ppu != null ? ppu.readVRAM(address - 0x8000) : 0xFF;
        }
        if (address < 0xC000) return cartridge != null ? cartridge.readRAM(address - 0xA000) : 0xFF;
        if (address < 0xD000) return wram[address - 0xC000] & 0xFF;
        if (address < 0xE000) {
            int off = (wramBank * 0x1000) + (address - 0xD000);
            return wram[off & 0x7FFF] & 0xFF;
        }
        if (address < 0xFE00) return readByte(address - 0x2000);
        if (address < 0xFEA0) {
            if (!cpuCanAccessOAM()) return 0xFF;
            return oam[address - 0xFE00] & 0xFF;
        }
        if (address < 0xFF00) return 0xFF;
        if (address < 0xFF80) return readIO(address);
        if (address < 0xFFFF) return hram[address - 0xFF80] & 0xFF;
        return intEnable & 0xFF;
    }

    // =========================================================================
    // Speicher-Schreiben
    // =========================================================================

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        if (address < 0x8000) {
            if (cartridge != null) cartridge.writeROM(address, value);
            return value;
        }
        if (address < 0xA000) {
            if (cpuCanAccessVRAM() && ppu != null) ppu.writeVRAM(address - 0x8000, value);
            return value;
        }
        if (address < 0xC000) {
            if (cartridge != null) cartridge.writeRAM(address - 0xA000, value);
            return value;
        }
        if (address < 0xD000) {
            wram[address - 0xC000] = (byte) value;
            return value;
        }
        if (address < 0xE000) {
            int off = (wramBank * 0x1000) + (address - 0xD000);
            wram[off & 0x7FFF] = (byte) value;
            return value;
        }
        if (address < 0xFE00) {
            writeByte(address - 0x2000, value);
            return value;
        }
        if (address < 0xFEA0) {
            if (cpuCanAccessOAM()) oam[address - 0xFE00] = (byte) value;
            return value;
        }
        if (address < 0xFF00) return value;
        if (address < 0xFF80) {
            writeIO(address, value);
            return value;
        }
        if (address < 0xFFFF) {
            hram[address - 0xFF80] = (byte) value;
            return value;
        }
        intEnable = value & 0xFF;
        return value;
    }

    // =========================================================================
    // DMA-Lesen (ohne VRAM-Zugriffsprüfungen)
    // =========================================================================

    protected int readByteDMA(int address) {
        address &= 0xFFFF;
        if (address < 0x8000) return readBootOrCartROM(address);
        if (address < 0xA000) return ppu != null ? ppu.readVRAM(address - 0x8000) : 0xFF;
        if (address < 0xC000) return cartridge != null ? cartridge.readRAM(address - 0xA000) : 0xFF;
        if (address < 0xD000) return wram[address - 0xC000] & 0xFF;
        if (address < 0xE000) {
            int off = (wramBank * 0x1000) + (address - 0xD000);
            return wram[off & 0x7FFF] & 0xFF;
        }
        if (address < 0xFE00) return readByteDMA(address - 0x2000);
        if (address < 0xFEA0) return oam[address - 0xFE00] & 0xFF;
        if (address < 0xFF00) return 0xFF;
        if (address < 0xFF80) return readIO(address);
        if (address < 0xFFFF) return hram[address - 0xFF80] & 0xFF;
        return intEnable & 0xFF;
    }

    // =========================================================================
    // I/O Lesen
    // =========================================================================

    protected int readIO(int address) {
        switch (address) {
            case REG_BOOT:
                return bootRomEnabled ? 0x00 : 0x01;
            case REG_P1:
                return joypad != null ? joypad.read() : 0xCF;
            case REG_SB:
                return 0xFF;
            case REG_SC:
                return ioReg[0x02] | 0x7E;
            case REG_DIV:
                return timer != null ? timer.getDIV() : 0;
            case REG_TIMA:
                return timer != null ? timer.getTIMA() : 0;
            case REG_TMA:
                return timer != null ? timer.getTMA() : 0;
            case REG_TAC:
                return timer != null ? timer.getTAC() : 0xF8;
            case REG_IF:
                return intFlag & 0xFF;

            case 0xFF10:
            case 0xFF11:
            case 0xFF12:
            case 0xFF13:
            case 0xFF14:
            case 0xFF16:
            case 0xFF17:
            case 0xFF18:
            case 0xFF19:
            case 0xFF1A:
            case 0xFF1B:
            case 0xFF1C:
            case 0xFF1D:
            case 0xFF1E:
            case 0xFF20:
            case 0xFF21:
            case 0xFF22:
            case 0xFF23:
            case 0xFF24:
            case 0xFF25:
            case 0xFF26:
            case 0xFF30:
            case 0xFF31:
            case 0xFF32:
            case 0xFF33:
            case 0xFF34:
            case 0xFF35:
            case 0xFF36:
            case 0xFF37:
            case 0xFF38:
            case 0xFF39:
            case 0xFF3A:
            case 0xFF3B:
            case 0xFF3C:
            case 0xFF3D:
            case 0xFF3E:
            case 0xFF3F:
                return apu != null ? apu.readReg(address) : 0xFF;

            case REG_LCDC:
                return ppu != null ? ppu.getLCDC() : 0x91;
            case REG_STAT:
                return ppu != null ? ppu.getSTAT() : 0x85;
            case REG_SCY:
                return ppu != null ? ppu.getSCY() : 0;
            case REG_SCX:
                return ppu != null ? ppu.getSCX() : 0;
            case REG_LY:
                return ppu != null ? ppu.getLY() : 0;
            case REG_LYC:
                return ppu != null ? ppu.getLYC() : 0;
            case REG_DMA:
                return ioReg[0x46] & 0xFF;
            case REG_BGP:
                return ppu != null ? ppu.getBGP() : 0xFC;
            case REG_OBP0:
                return ppu != null ? ppu.getOBP0() : 0xFF;
            case REG_OBP1:
                return ppu != null ? ppu.getOBP1() : 0xFF;
            case REG_WY:
                return ppu != null ? ppu.getWY() : 0;
            case REG_WX:
                return ppu != null ? ppu.getWX() : 0;

            case REG_KEY1:
                return (doubleSpeed ? 0x80 : 0x00) | (speedSwitchPending ? 0x01 : 0x00) | 0x7E;

            case REG_VBK:
                return ppu != null ? (ppu.getVRAMBank() | 0xFE) : 0xFF;

            case REG_HDMA1:
                return ioReg[0x51] & 0xFF;
            case REG_HDMA2:
                return ioReg[0x52] & 0xF0;
            case REG_HDMA3:
                return ioReg[0x53] & 0x1F;
            case REG_HDMA4:
                return ioReg[0x54] & 0xF0;
            case REG_HDMA5:
                return hdmaActive ? (ioReg[0x55] & 0x7F) : 0xFF;

            case REG_BGPI:
                return ppu != null ? ppu.getBGPI() : 0;
            case REG_BGPD:
                if (!cpuCanAccessCGBPalette()) return 0xFF;
                return ppu != null ? ppu.readBGPD() : 0xFF;
            case REG_OBPI:
                return ppu != null ? ppu.getOBPI() : 0;
            case REG_OBPD:
                if (!cpuCanAccessCGBPalette()) return 0xFF;
                return ppu != null ? ppu.readOBPD() : 0xFF;

            case REG_SVBK:
                return (wramBank & 0x07) | 0xF8;

            default:
                return ioReg[address & 0x7F] & 0xFF;
        }
    }

    // =========================================================================
    // I/O Schreiben
    // =========================================================================

    protected void writeIO(int address, int value) {
        ioReg[address & 0x7F] = (byte) value;

        switch (address) {
            case REG_BOOT:
                if (bootRomEnabled && value != 0) {
                    bootRomEnabled = false;
                    ioReg[0x50] = (byte) 0x01;
                }
                break;

            case REG_P1:
                // SGB: Das Schreiben in P1 überträgt Bits an den SGB
                // Dies passiert bereits in joypad.write() via sgb.doBitTransfer()
                if (joypad != null) joypad.write(value);
                break;

            case REG_SB:
                break;
            case REG_SC:
                break;
            case REG_DIV:
                if (timer != null) timer.resetDIV();
                break;
            case REG_TIMA:
                if (timer != null) timer.setTIMA(value);
                break;
            case REG_TMA:
                if (timer != null) timer.setTMA(value);
                break;
            case REG_TAC:
                if (timer != null) timer.setTAC(value);
                break;

            case REG_IF:
                intFlag = (value & 0x1F) | 0xE0;
                break;

            case 0xFF10:
            case 0xFF11:
            case 0xFF12:
            case 0xFF13:
            case 0xFF14:
            case 0xFF16:
            case 0xFF17:
            case 0xFF18:
            case 0xFF19:
            case 0xFF1A:
            case 0xFF1B:
            case 0xFF1C:
            case 0xFF1D:
            case 0xFF1E:
            case 0xFF20:
            case 0xFF21:
            case 0xFF22:
            case 0xFF23:
            case 0xFF24:
            case 0xFF25:
            case 0xFF26:
            case 0xFF30:
            case 0xFF31:
            case 0xFF32:
            case 0xFF33:
            case 0xFF34:
            case 0xFF35:
            case 0xFF36:
            case 0xFF37:
            case 0xFF38:
            case 0xFF39:
            case 0xFF3A:
            case 0xFF3B:
            case 0xFF3C:
            case 0xFF3D:
            case 0xFF3E:
            case 0xFF3F:
                if (apu != null) apu.writeReg(address, value);
                break;

            case REG_LCDC:
                if (ppu != null) ppu.setLCDC(value);
                break;
            case REG_STAT:
                if (ppu != null) ppu.setSTAT(value);
                break;
            case REG_SCY:
                if (ppu != null) ppu.setSCY(value);
                break;
            case REG_SCX:
                if (ppu != null) ppu.setSCX(value);
                break;
            case REG_LY:
                break;
            case REG_LYC:
                if (ppu != null) ppu.setLYC(value);
                break;
            case REG_DMA:
                performOAMDMA(value);
                break;
            case REG_BGP:
                if (ppu != null) ppu.setBGP(value);
                break;
            case REG_OBP0:
                if (ppu != null) ppu.setOBP0(value);
                break;
            case REG_OBP1:
                if (ppu != null) ppu.setOBP1(value);
                break;
            case REG_WY:
                if (ppu != null) ppu.setWY(value);
                break;
            case REG_WX:
                if (ppu != null) ppu.setWX(value);
                break;

            case REG_KEY1:
                speedSwitchPending = (value & 0x01) != 0;
                break;

            case REG_VBK:
                if (ppu != null) ppu.setVRAMBank(value & 0x01);
                break;

            case REG_HDMA1:
                hdmaSrc = (hdmaSrc & 0x00F0) | ((value & 0xFF) << 8);
                break;
            case REG_HDMA2:
                hdmaSrc = (hdmaSrc & 0xFF00) | (value & 0xF0);
                break;
            case REG_HDMA3:
                hdmaDst = (hdmaDst & 0x00F0) | ((value & 0x1F) << 8);
                break;
            case REG_HDMA4:
                hdmaDst = (hdmaDst & 0x1F00) | (value & 0xF0);
                break;
            case REG_HDMA5:
                startHDMA(value);
                break;

            case REG_BGPI:
                if (ppu != null) ppu.setBGPI(value);
                break;
            case REG_BGPD:
                if (cpuCanAccessCGBPalette() && ppu != null) ppu.writeBGPD(value);
                break;
            case REG_OBPI:
                if (ppu != null) ppu.setOBPI(value);
                break;
            case REG_OBPD:
                if (cpuCanAccessCGBPalette() && ppu != null) ppu.writeOBPD(value);
                break;

            case REG_SVBK:
                wramBank = value & 0x07;
                if (wramBank == 0) wramBank = 1;
                break;

            default:
                break;
        }
    }

    // =========================================================================
    // OAM-DMA
    // =========================================================================

    protected void performOAMDMA(int page) {
        int src = (page & 0xFF) << 8;
        for (int i = 0; i < 0xA0; i++) {
            oam[i] = (byte) readByteDMA(src + i);
        }
    }

    // =========================================================================
    // HDMA
    // =========================================================================

    protected void transferHDMABlock() {
        int src = hdmaSrc & 0xFFF0;
        int dst = 0x8000 | (hdmaDst & 0x1FF0);
        for (int i = 0; i < 0x10; i++) {
            int data = readByteDMA(src + i);
            if (ppu != null) ppu.writeVRAM((dst + i) - 0x8000, data);
        }
        hdmaSrc = (hdmaSrc + 0x10) & 0xFFFF;
        hdmaDst = (hdmaDst + 0x10) & 0x1FF0;
    }

    protected void startHDMA(int value) {
        if (hdmaActive && (value & 0x80) == 0) {
            hdmaActive = false;
            ioReg[0x55] = (byte) (0x80 | ((hdmaLen / 0x10 - 1) & 0x7F));
            return;
        }
        int length = ((value & 0x7F) + 1) * 0x10;
        boolean reqHBlank = (value & 0x80) != 0;
        boolean hblankMode = reqHBlank && isLCDOn();

        if (!hblankMode) {
            int blocks = length >> 4;
            for (int i = 0; i < blocks; i++) transferHDMABlock();
            hdmaLen = 0;
            hdmaActive = false;
            ioReg[0x55] = (byte) 0xFF;
            stallCPU(blocks * HDMA_BLOCK_CYCLES_NORMAL);
        } else {
            hdmaLen = length;
            hdmaActive = true;
            ioReg[0x55] = (byte) ((length / 0x10 - 1) & 0x7F);
        }
    }

    public void doHBlankDMA() {
        if (!hdmaActive || hdmaLen <= 0) return;
        transferHDMABlock();
        hdmaLen -= 0x10;
        stallCPU(HDMA_BLOCK_CYCLES_NORMAL);
        if (hdmaLen <= 0) {
            hdmaActive = false;
            ioReg[0x55] = (byte) 0xFF;
        } else {
            ioReg[0x55] = (byte) ((hdmaLen / 0x10 - 1) & 0x7F);
        }
    }

    // =========================================================================
    // Speed Switch
    // =========================================================================

    public void executeSpeedSwitch() {
        if (speedSwitchPending) {
            doubleSpeed = !doubleSpeed;
            speedSwitchPending = false;
            if (gbc != null) gbc.performSpeedSwitch();
        }
    }

    public boolean isSpeedSwitchPending() {
        return speedSwitchPending;
    }

    public boolean isDoubleSpeed() {
        return doubleSpeed;
    }

    // =========================================================================
    // Getter
    // =========================================================================

    public byte[] getOAM() {
        return oam;
    }

    public byte[] getWRAM() {
        return wram;
    }

    public byte[] getHRAM() {
        return hram;
    }

    public int getWRAMBank() {
        return wramBank;
    }

    public boolean isHDMAActive() {
        return hdmaActive;
    }
}
