/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements NES mapper 128 cartridge mapping and bank selection.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes.mapper;

import jemu.system.nes.NES;
import jemu.system.nes.NESMapper;

/** NES Mapper 128 - Debug Version */
public class NESMapper128 extends NESMapper {

    private int prgBank;
    private int[] chrBanks = new int[8];
    private int prgBankCount;
    private int chrBankCount;

    private static final int PRG_BANK_SIZE = 16384;
    private static final int CHR_BANK_SIZE = 1024;

    // Debug
    private int writeCount = 0;
    private boolean debugEnabled = true;

    public NESMapper128(NES nes) {
        super(nes);
    }

    @Override
    protected void onCartridgeLoaded() {
        prgBankCount = prgROMSize / PRG_BANK_SIZE;
        chrBankCount = chrROMSize / CHR_BANK_SIZE;

        System.out.println("=== Mapper 128 Debug ===");
        System.out.println("PRG-ROM: " + prgROMSize + " bytes (" + prgBankCount + " x 16KB banks)");
        System.out.println("CHR-ROM: " + chrROMSize + " bytes (" + chrBankCount + " x 1KB banks)");
        System.out.println("Has CHR-RAM: " + hasCHRRAM);
        System.out.println("========================");

        reset();
    }

    @Override
    public void reset() {
        prgBank = 0;
        for (int i = 0; i < 8; i++) {
            chrBanks[i] = i;
        }
        writeCount = 0;

        // Zeige erste Bytes des PRG-ROM (Reset Vector)
        if (prgROM != null && prgROMSize > 0) {
            // Reset Vector bei $FFFC-$FFFD (letzte Bank)
            int lastBankStart = (prgBankCount - 1) * PRG_BANK_SIZE;
            int resetLo = prgROM[lastBankStart + 0x3FFC] & 0xFF;
            int resetHi = prgROM[lastBankStart + 0x3FFD] & 0xFF;
            int resetVector = (resetHi << 8) | resetLo;
            System.out.println("Reset Vector: $" + Integer.toHexString(resetVector).toUpperCase());

            // NMI Vector
            int nmiLo = prgROM[lastBankStart + 0x3FFA] & 0xFF;
            int nmiHi = prgROM[lastBankStart + 0x3FFB] & 0xFF;
            int nmiVector = (nmiHi << 8) | nmiLo;
            System.out.println("NMI Vector: $" + Integer.toHexString(nmiVector).toUpperCase());

            // IRQ Vector
            int irqLo = prgROM[lastBankStart + 0x3FFE] & 0xFF;
            int irqHi = prgROM[lastBankStart + 0x3FFF] & 0xFF;
            int irqVector = (irqHi << 8) | irqLo;
            System.out.println("IRQ Vector: $" + Integer.toHexString(irqVector).toUpperCase());
        }
    }

    @Override
    public int readCPU(int address) {
        if (address >= 0x6000 && address < 0x8000) {
            if (prgRAM != null) {
                return prgRAM[address & 0x1FFF] & 0xFF;
            }
            return 0xFF; // Open bus
        }

        if (address >= 0x8000) {
            int offset;

            if (address < 0xC000) {
                offset = (prgBank * PRG_BANK_SIZE) + (address & 0x3FFF);
            } else {
                offset = ((prgBankCount - 1) * PRG_BANK_SIZE) + (address & 0x3FFF);
            }

            if (offset < prgROMSize) {
                return prgROM[offset] & 0xFF;
            }
            return 0xFF;
        }

        return 0;
    }

    @Override
    public void writeCPU(int address, int value) {
        if (address >= 0x6000 && address < 0x8000) {
            if (prgRAM != null) {
                prgRAM[address & 0x1FFF] = (byte) value;
            }
            return;
        }

        if (address >= 0x8000) {
            writeCount++;

            // Erste 50 Writes loggen
            if (debugEnabled && writeCount <= 50) {
                System.out.printf(
                        "Write #%d: $%04X = $%02X (%d)%n", writeCount, address, value, value);
            }
            if (writeCount == 50) {
                System.out.println("... (weitere Writes unterdrückt)");
                debugEnabled = false;
            }

            // Einfachstes Banking: Jeder Write zu $8000+ setzt PRG Bank
            prgBank = value % prgBankCount;
        }
    }

    @Override
    public int readCHR(int address) {
        address &= 0x1FFF;

        if (hasCHRRAM) {
            return chrRAM[address % chrRAM.length] & 0xFF;
        }

        if (chrROM == null || chrROMSize == 0) return 0;

        int bankIndex = (address >> 10) & 0x07;
        int bank = chrBanks[bankIndex] % chrBankCount;
        int offset = (bank * CHR_BANK_SIZE) + (address & 0x3FF);

        return chrROM[offset % chrROMSize] & 0xFF;
    }

    @Override
    public void writeCHR(int address, int value) {
        if (hasCHRRAM && chrRAM != null) {
            chrRAM[address & (chrRAM.length - 1)] = (byte) value;
        }
    }
}
