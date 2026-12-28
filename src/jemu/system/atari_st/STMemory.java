/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Atari ST.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// STMemory.java - komplett überarbeitet
package jemu.system.atari_st;

import jemu.core.device.memory.*;
import jemu.core.device.sound.AY_3_8910;

public class STMemory extends Memory {

    public static final int RAM_512K = 512 * 1024;
    public static final int RAM_1M = 1024 * 1024;
    public static final int RAM_2M = 2048 * 1024;
    public static final int RAM_4M = 4096 * 1024;

    protected byte[] ram;
    protected byte[] rom;
    protected byte[] cartridge;
    protected int ramSize;
    protected int romBase;
    protected int romSize;
    protected int resetSSP;
    protected int resetPC;
    protected boolean hasPatchedResetVectors;

    protected STShifter shifter;
    protected MFP68901 mfp;
    protected AY_3_8910 ym;
    protected WD1772 fdc;
    protected ACIA6850 ikbdAcia;
    protected ACIA6850 midiAcia;
    protected STBlitter blitter;
    protected STKeyboard keyboard;

    protected int mmuConfig = 0;
    protected int dmaMode = 0;
    protected int dmaSectorCount = 0;
    protected int dmaAddress = 0;
    protected int dmaStatus = 0x01;
    protected int psgSelectedRegister = 0;

    // ROM-Overlay: true = ROM liegt bei 0x000000 (Boot-Zustand)
    // Wird durch Schreiben von Bit 0 = 0 ins MMU-Register deaktiviert
    protected boolean romOverlay = true;

    public STMemory(int ramSize) {
        super("ST Memory", 0x1000000);
        this.ramSize = ramSize;
        this.ram = new byte[ramSize];
    }

    public void setTOS(byte[] tosData) {
        this.rom = tosData;
        this.romSize = tosData.length;
        this.romBase = detectROMBase(tosData);

        System.out.println(
                "TOS ROM mapped at $"
                        + String.format("%06X", romBase)
                        + ", size="
                        + romSize
                        + " bytes");
        boolean hasTOSHeader = hasTOSHeader(tosData);
        System.out.println("TOS Header-Format erkannt: " + hasTOSHeader);

        if (hasTOSHeader) {
            resetSSP = ramSize - 2;
            resetPC = readLong(tosData, 4);
            if ((resetPC & 0x00FF0000) != (romBase & 0x00FF0000)) {
                resetPC = (romBase + 2 + (byte) tosData[1]) & 0x00FFFFFF;
            }
            hasPatchedResetVectors = true;
            installResetVectors();
            System.out.println(
                    "TOS Header: Setze Reset-SSP=$"
                            + String.format("%08X", resetSSP)
                            + " Reset-PC=$"
                            + String.format("%08X", resetPC));
        } else {
            hasPatchedResetVectors = false;
            if (tosData.length >= 8) {
                for (int i = 0; i < 8; i++) {
                    ram[i] = tosData[i];
                }

                int ssp = readLong(tosData, 0);
                int pc = readLong(tosData, 4);
                System.out.println(
                        "TOS Reset-Vektoren: SSP=$"
                                + String.format("%08X", ssp)
                                + " PC=$"
                                + String.format("%08X", pc));
            }
        }

        romOverlay = true;
    }

    private boolean hasTOSHeader(byte[] tosData) {
        if (tosData.length < 8 || (tosData[0] & 0xFF) != 0x60) {
            return false;
        }
        int pc = readLong(tosData, 4) & 0x00FFFFFF;
        int pcBase = pc & 0x00FF0000;
        return pcBase == 0x00FC0000 || pcBase == 0x00E00000;
    }

    private int readLong(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24)
                | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }

    private void installResetVectors() {
        if (hasPatchedResetVectors) {
            writeVectorLong(0, resetSSP);
            writeVectorLong(4, resetPC);
        } else if (rom != null && rom.length >= 8) {
            for (int i = 0; i < 8; i++) {
                ram[i] = rom[i];
            }
        }
    }

    private void writeVectorLong(int address, int value) {
        ram[address] = (byte) ((value >> 24) & 0xFF);
        ram[address + 1] = (byte) ((value >> 16) & 0xFF);
        ram[address + 2] = (byte) ((value >> 8) & 0xFF);
        ram[address + 3] = (byte) (value & 0xFF);
    }

    private int detectROMBase(byte[] tosData) {
        if (tosData.length >= 8) {
            int pc =
                    ((tosData[4] & 0xFF) << 24)
                            | ((tosData[5] & 0xFF) << 16)
                            | ((tosData[6] & 0xFF) << 8)
                            | (tosData[7] & 0xFF);
            int base = pc & 0xFF0000;
            if (base == 0xFC0000 || base == 0xE00000) {
                return base;
            }
        }
        // TOS 1.x liegt bei 0xFC0000 (192KB), TOS 2.x+ bei 0xE00000
        return (tosData.length <= 192 * 1024) ? 0xFC0000 : 0xE00000;
    }

    public void setCartridge(byte[] data) {
        this.cartridge = data;
    }

    public void setShifter(STShifter s) {
        this.shifter = s;
    }

    public void setMFP(MFP68901 m) {
        this.mfp = m;
    }

    public void setYM(AY_3_8910 y) {
        this.ym = y;
    }

    public void setFDC(WD1772 f) {
        this.fdc = f;
    }

    public void setIKBDAcia(ACIA6850 a) {
        this.ikbdAcia = a;
    }

    public void setMidiAcia(ACIA6850 a) {
        this.midiAcia = a;
    }

    public void setBlitter(STBlitter b) {
        this.blitter = b;
    }

    public void setKeyboard(STKeyboard k) {
        this.keyboard = k;
    }

    @Override
    public void reset() {
        mmuConfig = 0;
        dmaMode = 0;
        dmaSectorCount = 0;
        dmaStatus = 0x01;
        psgSelectedRegister = 0;
        romOverlay = true;

        installResetVectors();
    }

    public byte[] getRAM() {
        return ram;
    }

    public byte[] getROM() {
        return rom;
    }

    public int getRAMSize() {
        return ramSize;
    }

    @Override
    public int readByte(int address) {
        address &= 0xFFFFFF;
        if (romOverlay && rom != null) {
            if (address >= romBase && address < romBase + romSize) {
                return rom[address - romBase] & 0xFF;
            }
            if (romBase == 0xFC0000 && address >= 0xE00000 && address < 0xE00000 + romSize) {
                return rom[address - 0xE00000] & 0xFF;
            }
            if (address < 0x400) {
                return ram[address] & 0xFF;
            }
            if (address < romSize) {
                return rom[address] & 0xFF;
            }
            if (address < ramSize) {
                return ram[address] & 0xFF;
            }
            if (cartridge != null && address >= 0xFA0000 && address < 0xFC0000) {
                int offset = address - 0xFA0000;
                if (offset < cartridge.length) {
                    return cartridge[offset] & 0xFF;
                }
                return 0xFF;
            }
            if (address >= 0xFF8000) {
                return readIO(address);
            }
            return 0xFF;
        }

        // Normaler Betrieb
        if (address < ramSize) {
            return ram[address] & 0xFF;
        }
        if (address < 0x400000) {
            return 0xFF;
        }
        if (cartridge != null && address >= 0xFA0000 && address < 0xFC0000) {
            int offset = address - 0xFA0000;
            if (offset < cartridge.length) {
                return cartridge[offset] & 0xFF;
            }
            return 0xFF;
        }
        if (rom != null && address >= romBase && address < romBase + romSize) {
            return rom[address - romBase] & 0xFF;
        }
        if (rom != null
                && romBase == 0xFC0000
                && address >= 0xE00000
                && address < 0xE00000 + romSize) {
            return rom[address - 0xE00000] & 0xFF;
        }
        if (address >= 0xFF8000) {
            return readIO(address);
        }
        return 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFFFF;
        value &= 0xFF;

        if (address < ramSize) {
            ram[address] = (byte) value;
            return value;
        }

        if (address >= 0xFF8000) {
            writeIO(address, value);
        }

        return value;
    }

    protected boolean debugFDC = false;
    protected boolean debugACIA = false;
    protected boolean debugMFP = false;

    protected int readIO(int address) {

        if (debugFDC && address >= 0xFF8600 && address <= 0xFF860F) {
            int val = readDMA(address);
            System.out.println(
                    "FDC READ  $"
                            + String.format("%06X", address)
                            + " = $"
                            + String.format("%02X", val));
            return val;
        }

        if (debugACIA && address >= 0xFFFC00 && address <= 0xFFFC07) {
            int val = (address <= 0xFFFC03) ? readKeyboardACIA(address) : readMidiACIA(address);
            System.out.println(
                    "ACIA READ $"
                            + String.format("%06X", address)
                            + " = $"
                            + String.format("%02X", val));
            return val;
        }
        if (address == 0xFF8001) {
            return mmuConfig & 0x0F;
        }

        if (address >= 0xFF8200 && address <= 0xFF820F) {
            return shifter.readRegister(address);
        }
        if (address >= 0xFF8240 && address <= 0xFF825F) {
            return shifter.readPalette(address);
        }
        if (address >= 0xFF8260 && address <= 0xFF8261) {
            return shifter.readResolution(address);
        }

        if (address >= 0xFF8600 && address <= 0xFF860F) {
            return readDMA(address);
        }

        if (address >= 0xFF8800 && address <= 0xFF8803) {
            return readPSG(address);
        }

        if (address >= 0xFF8A00 && address <= 0xFF8A3F) {
            return blitter.readRegister(address);
        }

        if (address >= 0xFFFA00 && address <= 0xFFFA3F) {
            return mfp.readRegister(address);
        }

        if (address >= 0xFFFC00 && address <= 0xFFFC03) {
            return readKeyboardACIA(address);
        }
        if (address >= 0xFFFC04 && address <= 0xFFFC07) {
            return readMidiACIA(address);
        }

        return 0xFF;
    }

    protected void writeIO(int address, int value) {
        if (address == 0xFF8001) {
            mmuConfig = value & 0x0F;
            // ROM-Overlay wird deaktiviert sobald in das MMU-Register
            // geschrieben wird (erstes Schreiben nach Reset durch TOS)
            if (romOverlay) {
                romOverlay = false;
                System.out.println(
                        "ROM Overlay deaktiviert bei PC-Zugriff"
                                + " (MMU Write: $"
                                + String.format("%02X", value)
                                + ")");
            }
            return;
        }

        if (address >= 0xFF8200 && address <= 0xFF820F) {
            shifter.writeRegister(address, value);
            return;
        }
        if (address >= 0xFF8240 && address <= 0xFF825F) {
            shifter.writePalette(address, value);
            return;
        }
        if (address >= 0xFF8260 && address <= 0xFF8261) {
            shifter.writeResolution(address, value);
            return;
        }
        if (address >= 0xFF8600 && address <= 0xFF860F) {
            writeDMA(address, value);
            return;
        }
        if (address >= 0xFF8800 && address <= 0xFF8803) {
            writePSG(address, value);
            return;
        }
        if (address >= 0xFF8A00 && address <= 0xFF8A3F) {
            blitter.writeRegister(address, value);
            return;
        }
        if (address >= 0xFFFA00 && address <= 0xFFFA3F) {
            mfp.writeRegister(address, value);
            return;
        }
        if (address >= 0xFFFC00 && address <= 0xFFFC03) {
            writeKeyboardACIA(address, value);
            return;
        }
        if (address >= 0xFFFC04 && address <= 0xFFFC07) {
            writeMidiACIA(address, value);
            return;
        }
    }

    // ACIA, PSG, DMA - unverändert
    protected int readKeyboardACIA(int address) {
        switch (address) {
            case 0xFFFC00:
            case 0xFFFC01:
                return ikbdAcia.readStatus();
            case 0xFFFC02:
            case 0xFFFC03:
                return ikbdAcia.readData();
            default:
                return 0xFF;
        }
    }

    protected void writeKeyboardACIA(int address, int value) {
        switch (address) {
            case 0xFFFC00:
            case 0xFFFC01:
                ikbdAcia.writeControl(value);
                break;
            case 0xFFFC02:
            case 0xFFFC03:
                ikbdAcia.writeData(value);
                if (keyboard != null) {
                    keyboard.receiveFromCPU(value);
                }
                break;
        }
    }

    protected int readMidiACIA(int address) {
        switch (address) {
            case 0xFFFC04:
            case 0xFFFC05:
                return midiAcia.readStatus();
            case 0xFFFC06:
            case 0xFFFC07:
                return midiAcia.readData();
            default:
                return 0xFF;
        }
    }

    protected void writeMidiACIA(int address, int value) {
        switch (address) {
            case 0xFFFC04:
            case 0xFFFC05:
                midiAcia.writeControl(value);
                break;
            case 0xFFFC06:
            case 0xFFFC07:
                midiAcia.writeData(value);
                break;
        }
    }

    protected int readPSG(int address) {
        switch (address) {
            case 0xFF8800:
                return ym.readRegister(psgSelectedRegister);
            default:
                return 0xFF;
        }
    }

    protected void writePSG(int address, int value) {
        switch (address) {
            case 0xFF8800:
                psgSelectedRegister = value & 0x0F;
                ym.setSelectedRegister(psgSelectedRegister);
                break;
            case 0xFF8802:
                ym.writeRegister(value);
                if (psgSelectedRegister == 14) {
                    handlePSGPortA(value);
                }
                break;
        }
    }

    protected void handlePSGPortA(int value) {
        if (fdc != null) {
            fdc.setDriveSelect(value);
        }
    }

    protected int readDMA(int address) {
        switch (address) {
            case 0xFF8604:
                return 0x00;
            case 0xFF8605:
                if ((dmaMode & 0x10) == 0) {
                    int reg = (dmaMode >> 1) & 0x03;
                    return fdc.readRegister(reg) & 0xFF;
                }
                return dmaSectorCount & 0xFF;
            case 0xFF8606:
                return (dmaStatus >> 8) & 0xFF;
            case 0xFF8607:
                return dmaStatus & 0xFF;
            case 0xFF8609:
                return (dmaAddress >> 16) & 0xFF;
            case 0xFF860B:
                return (dmaAddress >> 8) & 0xFF;
            case 0xFF860D:
                return dmaAddress & 0xFF;
            default:
                return 0xFF;
        }
    }

    protected void writeDMA(int address, int value) {
        switch (address) {
            case 0xFF8604:
                break;
            case 0xFF8605:
                if ((dmaMode & 0x10) == 0) {
                    int reg = (dmaMode >> 1) & 0x03;
                    fdc.writeRegister(reg, value);
                } else {
                    dmaSectorCount = value & 0xFF;
                }
                break;
            case 0xFF8606:
                dmaMode = (dmaMode & 0x00FF) | ((value & 0xFF) << 8);
                break;
            case 0xFF8607:
                dmaMode = (dmaMode & 0xFF00) | (value & 0xFF);
                break;
            case 0xFF8609:
                dmaAddress = (dmaAddress & 0x00FFFF) | ((value & 0x3F) << 16);
                break;
            case 0xFF860B:
                dmaAddress = (dmaAddress & 0xFF00FF) | ((value & 0xFF) << 8);
                break;
            case 0xFF860D:
                dmaAddress = (dmaAddress & 0xFFFF00) | (value & 0xFE);
                break;
        }
    }

    public void dmaTransferByte(int data) {
        if (dmaAddress < ramSize) {
            ram[dmaAddress] = (byte) (data & 0xFF);
        }
        dmaAddress = (dmaAddress + 1) & 0xFFFFFF;
    }

    public int dmaReadByte() {
        int data = 0;
        if (dmaAddress < ramSize) {
            data = ram[dmaAddress] & 0xFF;
        }
        dmaAddress = (dmaAddress + 1) & 0xFFFFFF;
        return data;
    }

    public int getDMASectorCount() {
        return dmaSectorCount & 0xFF;
    }

    public void setDMASectorCount(int count) {
        dmaSectorCount = count & 0xFF;
    }

    public void setDMAStatus(int status) {
        dmaStatus = status & 0xFFFF;
    }

    public int getDMAAddress() {
        return dmaAddress;
    }

    public void setDMAAddress(int addr) {
        dmaAddress = addr & 0xFFFFFF;
    }

    public int readWord(int address) {
        return (readByte(address) << 8) | readByte(address + 1);
    }

    public void writeWord(int address, int value) {
        writeByte(address, (value >> 8) & 0xFF);
        writeByte(address + 1, value & 0xFF);
    }

    public int readLong(int address) {
        return (readWord(address) << 16) | (readWord(address + 2) & 0xFFFF);
    }

    public void writeLong(int address, int value) {
        writeWord(address, (value >> 16) & 0xFFFF);
        writeWord(address + 2, value & 0xFFFF);
    }

    @Override
    public int readByte(int address, Object config) {
        return readByte(address);
    }
}
