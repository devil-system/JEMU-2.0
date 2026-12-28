/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps NES CPU memory, cartridge banks and hardware registers.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes;

import jemu.core.device.memory.*;

/** NES Memory Map - CORRECTED VERSION */
public class NESMemory extends Memory {

    protected byte[] ram = new byte[0x0800];
    protected NESPPU ppu;
    protected NESAPU apu;
    protected NESController controller;
    protected NESMapper mapper;
    protected Ricoh2A03 cpu;

    protected int ppuLatch = 0;

    // Debug
    protected boolean debug = false;

    public NESMemory() {
        super("NES Memory", 0x10000);
    }

    public void setPPU(NESPPU ppu) {
        this.ppu = ppu;
    }

    public void setAPU(NESAPU apu) {
        this.apu = apu;
    }

    public void setController(NESController controller) {
        this.controller = controller;
    }

    public void setMapper(NESMapper mapper) {
        this.mapper = mapper;
    }

    public void setCPU(Ricoh2A03 cpu) {
        this.cpu = cpu;
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    @Override
    public void reset() {
        // NES RAM power-on pattern
        for (int i = 0; i < ram.length; i++) {
            ram[i] = (byte) 0x00;
        }
        ppuLatch = 0;
    }

    @Override
    public int readByte(int address) {
        address &= 0xFFFF;

        // RAM ($0000-$1FFF) - mirrored every $0800
        if (address < 0x2000) {
            return ram[address & 0x07FF] & 0xFF;
        }

        // PPU Registers ($2000-$3FFF) - mirrored every 8 bytes
        if (address < 0x4000) {
            int reg = address & 0x07;
            return readPPURegister(reg);
        }

        // APU and I/O ($4000-$401F)
        if (address < 0x4020) {
            return readIORegister(address);
        }

        // Cartridge space ($4020-$FFFF)
        if (mapper != null) {
            return mapper.readCPU(address);
        }

        return 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        // RAM ($0000-$1FFF)
        if (address < 0x2000) {
            ram[address & 0x07FF] = (byte) value;
            return value;
        }

        // PPU Registers ($2000-$3FFF)
        if (address < 0x4000) {
            int reg = address & 0x07;
            writePPURegister(reg, value);
            return value;
        }

        // APU and I/O ($4000-$401F)
        if (address < 0x4020) {
            writeIORegister(address, value);
            return value;
        }

        // Cartridge space ($4020-$FFFF)
        if (mapper != null) {
            mapper.writeCPU(address, value);
        }

        return value;
    }

    protected int readPPURegister(int reg) {
        int result;

        switch (reg) {
            case 0: // PPUCTRL - write only
            case 1: // PPUMASK - write only
                result = ppuLatch;
                break;

            case 2: // PPUSTATUS
                result = ppu.readStatus();
                // Low 5 bits from latch
                result = (result & 0xE0) | (ppuLatch & 0x1F);
                ppuLatch = result;
                break;

            case 3: // OAMADDR - write only
                result = ppuLatch;
                break;

            case 4: // OAMDATA
                result = ppu.readOAMData();
                ppuLatch = result;
                break;

            case 5: // PPUSCROLL - write only
            case 6: // PPUADDR - write only
                result = ppuLatch;
                break;

            case 7: // PPUDATA
                result = ppu.readData();
                ppuLatch = result;
                break;

            default:
                result = ppuLatch;
                break;
        }

        return result;
    }

    protected void writePPURegister(int reg, int value) {
        ppuLatch = value;

        switch (reg) {
            case 0: // PPUCTRL
                ppu.writeControl(value);
                break;
            case 1: // PPUMASK
                ppu.writeMask(value);
                break;
            case 2: // PPUSTATUS - read only, but latch is written
                break;
            case 3: // OAMADDR
                ppu.writeOAMAddr(value);
                break;
            case 4: // OAMDATA
                ppu.writeOAMData(value);
                break;
            case 5: // PPUSCROLL
                ppu.writeScroll(value);
                break;
            case 6: // PPUADDR
                ppu.writeAddr(value);
                break;
            case 7: // PPUDATA
                ppu.writeData(value);
                break;
        }
    }

    protected int readIORegister(int address) {
        switch (address) {
            case 0x4015: // APU Status
                return apu.readStatus();

            case 0x4016: // Controller 1
                return controller.read(0) | 0x40;

            case 0x4017: // Controller 2
                return controller.read(1) | 0x40;

            default:
                // Open bus
                return 0x00;
        }
    }

    protected void writeIORegister(int address, int value) {
        switch (address) {
                // Pulse 1
            case 0x4000:
                apu.writePulse1(0, value);
                break;
            case 0x4001:
                apu.writePulse1(1, value);
                break;
            case 0x4002:
                apu.writePulse1(2, value);
                break;
            case 0x4003:
                apu.writePulse1(3, value);
                break;

                // Pulse 2
            case 0x4004:
                apu.writePulse2(0, value);
                break;
            case 0x4005:
                apu.writePulse2(1, value);
                break;
            case 0x4006:
                apu.writePulse2(2, value);
                break;
            case 0x4007:
                apu.writePulse2(3, value);
                break;

                // Triangle
            case 0x4008:
                apu.writeTriangle(0, value);
                break;
            case 0x4009:
                break; // Unused
            case 0x400A:
                apu.writeTriangle(2, value);
                break;
            case 0x400B:
                apu.writeTriangle(3, value);
                break;

                // Noise
            case 0x400C:
                apu.writeNoise(0, value);
                break;
            case 0x400D:
                break; // Unused
            case 0x400E:
                apu.writeNoise(2, value);
                break;
            case 0x400F:
                apu.writeNoise(3, value);
                break;

                // DMC
            case 0x4010:
                apu.writeDMC(0, value);
                break;
            case 0x4011:
                apu.writeDMC(1, value);
                break;
            case 0x4012:
                apu.writeDMC(2, value);
                break;
            case 0x4013:
                apu.writeDMC(3, value);
                break;

                // OAM DMA
            case 0x4014:
                performOAMDMA(value);
                break;

                // APU Status
            case 0x4015:
                apu.writeStatus(value);
                break;

                // Controller strobe
            case 0x4016:
                controller.write(value);
                break;

                // APU Frame Counter
            case 0x4017:
                apu.writeFrameCounter(value);
                break;
        }
    }

    /** OAM DMA - copies 256 bytes from CPU memory to OAM Takes 513 or 514 CPU cycles */
    protected void performOAMDMA(int page) {
        int srcAddr = (page & 0xFF) << 8;
        byte[] oam = ppu.getOAM();

        // Copy 256 bytes to OAM
        for (int i = 0; i < 256; i++) {
            int data = readByte(srcAddr + i);
            oam[i] = (byte) data;
        }

        // OAM DMA takes 513 cycles (514 if on odd cycle)
        if (cpu != null) {
            // 513 base cycles + 1 extra if starting on odd cycle
            int dmaCycles = 513;
            if ((cpu.getCycles() & 1) == 1) {
                dmaCycles = 514;
            }
            cpu.addCycles(dmaCycles);
        }
    }

    public byte[] getRAM() {
        return ram;
    }
}
