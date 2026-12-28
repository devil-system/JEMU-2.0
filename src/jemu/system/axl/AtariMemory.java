/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Atari XL/XE.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.axl;

import jemu.core.device.memory.Memory;

public class AtariMemory extends Memory {

    protected Atari800XL atari;
    protected byte[] ram = new byte[0x10000];

    protected byte[] osRom;
    protected byte[] selfTestRom;
    protected byte[] fpRom;
    protected byte[] basicRom;

    protected int portB = 0xFD;

    public AtariMemory(Atari800XL atari) {
        super("Atari 800XL Memory", 0x10000);
        this.atari = atari;
    }

    public void loadOsRom(byte[] data) {
        if (data == null || data.length != 0x4000) {
            throw new RuntimeException("ATARIXL.ROM must be exactly 16384 bytes");
        }
        osRom = new byte[0x1000];
        System.arraycopy(data, 0x0000, osRom, 0, 0x1000);

        selfTestRom = new byte[0x0800];
        System.arraycopy(data, 0x1000, selfTestRom, 0, 0x0800);

        fpRom = new byte[0x2800];
        System.arraycopy(data, 0x1800, fpRom, 0, 0x2800);
    }

    public void loadBasicRom(byte[] data) {
        if (data == null || data.length != 0x2000) {
            throw new RuntimeException("ATARIBAS.ROM must be exactly 8192 bytes");
        }
        basicRom = new byte[0x2000];
        System.arraycopy(data, 0, basicRom, 0, 0x2000);
    }

    @Override
    public void reset() {}

    public void hardReset() {
        java.util.Arrays.fill(ram, (byte) 0);
        portB = 0xFD;
        ram[PIA.IO_PORTB] = (byte) portB;
        ram[PIA.IO_PORTA] = (byte) 0xFF;
        ram[PIA.IO_PACTL] = 0x3C;
        ram[PIA.IO_PBCTL] = 0x3C;
        ram[POKEY.IO_IRQST] = (byte) 0xFF;
        ram[POKEY.IO_SKSTAT] = (byte) 0xFF;
    }

    public void writePortB(int value) {
        portB = (value & 0x83) | 0x7C;
        ram[PIA.IO_PORTB] = (byte) portB;
    }

    @Override
    public int readByte(int address) {
        address &= 0xFFFF;

        if (address >= 0xD000 && address <= 0xD7FF) {
            return readIO(address);
        }

        if ((portB & 0x01) != 0) {
            if (address >= 0xC000 && address <= 0xCFFF && osRom != null) {
                return osRom[address - 0xC000] & 0xFF;
            }
            if (address >= 0xD800 && address <= 0xFFFF && fpRom != null) {
                return fpRom[address - 0xD800] & 0xFF;
            }
            if ((portB & 0x80) == 0
                    && address >= 0x5000
                    && address <= 0x57FF
                    && selfTestRom != null) {
                return selfTestRom[address - 0x5000] & 0xFF;
            }
        }

        if ((portB & 0x02) == 0 && address >= 0xA000 && address <= 0xBFFF && basicRom != null) {
            return basicRom[address - 0xA000] & 0xFF;
        }

        return ram[address] & 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        if (address >= 0xD000 && address <= 0xD7FF) {
            writeIO(address, value);
            // FIX: Hier nicht mehr blind ram[address] = value setzen!
            // Das zerstört Read-Only Register (wie IRQST, SKSTAT), wenn die CPU
            // in Write-Only Register (wie IRQEN, SKCTL) schreibt.
            return value;
        }

        ram[address] = (byte) value;
        return value;
    }

    protected int readIO(int address) {
        if (address >= 0xD000 && address <= 0xD0FF)
            return atari.getGTIA().readRegister(address & 0x1F);
        if (address >= 0xD200 && address <= 0xD2FF)
            return atari.getPOKEY().readRegister(address & 0x0F);
        if (address >= 0xD300 && address <= 0xD3FF)
            return atari.getPIA().readRegister(address & 0x03);
        if (address >= 0xD400 && address <= 0xD4FF)
            return atari.getANTIC().readRegister(address & 0x0F);
        return 0xFF;
    }

    protected void writeIO(int address, int value) {
        if (address >= 0xD000 && address <= 0xD0FF)
            atari.getGTIA().writeRegister(address & 0x1F, value);
        else if (address >= 0xD200 && address <= 0xD2FF)
            atari.getPOKEY().writeRegister(address & 0x0F, value);
        else if (address >= 0xD300 && address <= 0xD3FF)
            atari.getPIA().writeRegister(address & 0x03, value);
        else if (address >= 0xD400 && address <= 0xD4FF)
            atari.getANTIC().writeRegister(address & 0x0F, value);
    }

    public byte[] getRam() {
        return ram;
    }

    public int getPortB() {
        return portB;
    }

    public void writeRamDirect(int addr, int value) {
        ram[addr & 0xFFFF] = (byte) (value & 0xFF);
    }
}
