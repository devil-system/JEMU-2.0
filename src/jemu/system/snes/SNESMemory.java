/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Super Nintendo.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.snes;

import jemu.core.device.memory.*;
import java.io.*;

public class SNESMemory extends Memory {
    private final transient SNESBoardBus boardBus = new SNESBoardBus();

    public SNESBoardBus getBoardBus() {
        return boardBus;
    }

    private int boardCartRead(int chip, int value) {
        if (value >= 0) boardBus.transfer(chip, false, 0);
        return value;
    }

    private boolean boardSa1Write(boolean accepted) {
        if (accepted) boardBus.transfer(SNESBoardBus.SA1, true, 0);
        return accepted;
    }

    private int boardHdmaRead(int address) {
        int value = readByte(address);
        boardBus.transfer(SNESBoardBus.HDMA_A, false, 0);
        return value;
    }

    protected SNES snes;
    protected byte[] wram = new byte[0x20000];
    protected byte[] rom;
    protected int romSize;
    protected int romMask;
    protected byte[] sram;
    protected int sramSize;
    protected int sramMask;
    protected String sramFilePath = null;
    protected boolean sramDirty = false;
    protected int sramSaveCounter = 0;
    protected static final int SRAM_SAVE_INTERVAL = 1000;

    protected int mappingType = SNESCartridge.MAP_LOROM;

    protected SuperFXBackend superfx = null;
    protected boolean hasSuperFX = false;
    protected int superfxRamSize = 0;
    protected DSP1 dsp1 = null;
    protected boolean hasDSP1 = false;
    protected SDD1 sdd1 = null;
    protected boolean hasSDD1 = false;
    protected SA1 sa1 = null;
    protected boolean hasSA1 = false;

    protected int[][] dmaRegs = new int[8][16];

    // HDMA per-channel state
    protected int[] hdmaTableAddr = new int[8];
    protected int[] hdmaLineCounter = new int[8];
    protected int[] hdmaIndirectAddr = new int[8];
    protected boolean[] hdmaDoTransfer = new boolean[8];
    protected boolean[] hdmaTerminated = new boolean[8];
    protected boolean[] hdmaRepeat = new boolean[8];
    protected int[] hdmaLinesLeft = new int[8];

    protected int openBus = 0;
    protected boolean joyStrobed = false;

    protected static final int[] HDMA_MODE_BYTE_COUNTS = {1, 2, 2, 4, 4, 4, 2, 4};

    public SNESMemory(SNES snes) {
        super("SNES Memory", 0x1000000);
        this.snes = snes;
        sram = new byte[0x80000];
        sramSize = 0;
        sramMask = 0;
    }

    public void loadCartridge(SNESCartridge cart) {
        unloadCartridge();
        rom = cart.getROM();
        romSize = rom.length;
        romMask = computeMask(romSize);
        mappingType = cart.getMappingType();
        sramSize = cart.getRAMSize();
        if (sramSize > 0) {
            sram = new byte[sramSize];
            sramMask = computeMask(sramSize);
        } else {
            sramMask = 0;
        }
        initCoprocessors(cart);
        System.out.println("Memory configured for " + cart.getMappingName());
        System.out.printf("  ROM  size: $%X (%d KB)%n", romSize, romSize / 1024);
        System.out.printf("  ROM  mask: $%X%n", romMask);
        System.out.printf("  SRAM size: $%X (%d KB)%n", sramSize, sramSize / 1024);
        System.out.printf("  SRAM mask: $%X%n", sramMask);
        setupSRAMFile(cart);
        debugPrintVectors();
    }

    /**
     * Disconnect all cartridge-owned devices before installing another ROM. A coprocessor owns bus
     * state and private RAM, so merely changing the mapper is not sufficient when switching, for
     * example, from SuperFX to an ordinary LoROM game or a DSP cartridge.
     */
    public void unloadCartridge() {
        flushSRAM();

        if (superfx != null) {
            superfx.reset();
        }
        if (dsp1 != null) {
            dsp1.reset();
        }
        if (sdd1 != null) {
            sdd1.reset();
        }
        if (sa1 != null) {
            sa1.reset();
        }

        superfx = null;
        hasSuperFX = false;
        superfxRamSize = 0;
        dsp1 = null;
        hasDSP1 = false;
        sdd1 = null;
        hasSDD1 = false;
        sa1 = null;
        hasSA1 = false;

        rom = null;
        romSize = 0;
        romMask = 0;
        mappingType = SNESCartridge.MAP_LOROM;
        sram = new byte[0];
        sramSize = 0;
        sramMask = 0;
        sramFilePath = null;
        sramDirty = false;
        sramSaveCounter = 0;
        openBus = 0;
    }

    private static int computeMask(int size) {
        if (size <= 0) {
            return 0;
        }
        int m = 1;
        while (m < size) {
            m <<= 1;
        }
        return m - 1;
    }

    protected static int mirrorAddr(int address, int size) {
        if (size == 0) {
            return 0;
        }
        int base = 0;
        int mask = 1 << 30;
        while (address >= size) {
            while ((address & mask) == 0) {
                mask >>= 1;
            }
            address -= mask;
            if (size > mask) {
                size -= mask;
                base += mask;
            }
            mask >>= 1;
        }
        return base + address;
    }

    protected void initCoprocessors(SNESCartridge cart) {
        int chipset = cart.getChipset();
        int coprocessor = (chipset >> 4) & 0x0F;
        if (coprocessor == 0x01) {
            hasSuperFX = true;
            superfxRamSize = cart.getCoprocessorRAMSize();
            if (superfxRamSize <= 0) {
                superfxRamSize = 65536;
            }
            initialiseSuperFX();
            System.out.println("  SuperFX coprocessor detected!");
            System.out.printf("  SuperFX Game Pak RAM: %d KB%n", superfxRamSize / 1024);
        } else {
            hasSuperFX = false;
            superfx = null;
            superfxRamSize = 0;
        }
        if (cart.hasDSP1()) {
            hasDSP1 = true;
            // Cartridge type $05 is the DSP-1B board used by Mario Kart.
            dsp1 = new DSP1(snes, (cart.getChipset() & 0x0F) == 0x05);
            System.out.println("  DSP-1 coprocessor detected!");
        } else {
            hasDSP1 = false;
            dsp1 = null;
        }
        if (coprocessor == 0x04 || mappingType == SNESCartridge.MAP_SDD1) {
            hasSDD1 = true;
            sdd1 = new SDD1(snes, this);
            sdd1.setROM(rom, romSize);
            System.out.println("  SDD-1 decompression chip detected!");
        } else {
            hasSDD1 = false;
            sdd1 = null;
        }
        if (mappingType == SNESCartridge.MAP_SA1 || coprocessor == 0x03) {
            hasSA1 = true;
            sa1 = new SA1(this);
            System.out.println("  SA-1 coprocessor detected (dual 65C816 + MMC)");
        } else {
            hasSA1 = false;
            sa1 = null;
        }
    }

    /** Ensures reset/vector reads never observe a Super-FX flag without its chip. */
    protected SuperFXBackend initialiseSuperFX() {
        if (!hasSuperFX) {
            return null;
        }
        if (superfx == null) {
            superfx = new SuperFX(snes, this);
            superfx.setROM(rom, romSize);
            superfx.setRAMSize(superfxRamSize > 0 ? superfxRamSize : 65536);
            System.out.println("  SuperFX backend: jgenesis Java port");
        }
        return superfx;
    }

    protected void setupSRAMFile(SNESCartridge cart) {
        if (sramSize == 0) {
            sramFilePath = null;
            System.out.println("  SRAM: None (no battery save)");
            return;
        }
        String romFilename = cart.getFilename();
        if (romFilename != null && !romFilename.isEmpty()) {
            int dot = romFilename.lastIndexOf('.');
            sramFilePath = (dot > 0 ? romFilename.substring(0, dot) : romFilename) + ".srm";
        } else {
            String title = sanitizeFilename(cart.getTitle().trim());
            if (title.isEmpty()) {
                title = "unknown";
            }
            sramFilePath = title + ".srm";
        }
        System.out.println("  SRAM file: " + sramFilePath);
        loadSRAMFromFile();
        sramDirty = false;
        sramSaveCounter = 0;
    }

    protected String sanitizeFilename(String name) {
        StringBuilder sb = new StringBuilder();
        for (char c : name.toCharArray()) {
            sb.append("/\\:*?\"<>|".indexOf(c) >= 0 ? '_' : c);
        }
        return sb.toString();
    }

    protected void loadSRAMFromFile() {
        if (sramFilePath == null || sramSize == 0) {
            return;
        }
        File file = new File(sramFilePath);
        if (!file.exists()) {
            System.out.println("  SRAM: No save file found - starting fresh");
            return;
        }
        try (FileInputStream fis = new FileInputStream(file)) {
            int n = fis.read(sram, 0, sramSize);
            System.out.printf("  SRAM: Loaded %d bytes from %s%n", n, file.getName());
            for (int i = Math.max(0, n); i < sramSize; i++) {
                sram[i] = 0;
            }
        } catch (IOException e) {
            System.out.println("  SRAM: Error loading save file: " + e.getMessage());
        }
    }

    public void saveSRAMToFile() {
        if (sramFilePath == null || sramSize == 0 || !sramDirty) {
            return;
        }
        try (FileOutputStream fos = new FileOutputStream(sramFilePath)) {
            fos.write(sram, 0, sramSize);
            fos.flush();
            sramDirty = false;
            System.out.printf(
                    "SRAM: Saved %d bytes to %s%n", sramSize, new File(sramFilePath).getName());
        } catch (IOException e) {
            System.out.println("SRAM: Error saving: " + e.getMessage());
        }
    }

    public void onVBlank() {
        if (!sramDirty || sramSize == 0) {
            return;
        }
        if (++sramSaveCounter >= SRAM_SAVE_INTERVAL) {
            sramSaveCounter = 0;
            saveSRAMToFile();
        }
    }

    public void flushSRAM() {
        if (sramDirty) {
            saveSRAMToFile();
        }
    }

    @Override
    public void reset() {
        for (int i = 0; i < wram.length; i++) {
            wram[i] = (byte) 0x55;
        }
        for (int i = 0; i < 0x2000; i++) {
            wram[i] = 0;
        }
        for (int ch = 0; ch < 8; ch++) {
            dmaRegs[ch][0] = 0xFF;
            dmaRegs[ch][1] = 0xFF;
            dmaRegs[ch][2] = 0xFF;
            dmaRegs[ch][3] = 0xFF;
            dmaRegs[ch][4] = 0xFF;
            dmaRegs[ch][5] = 0xFF;
            dmaRegs[ch][6] = 0xFF;
            dmaRegs[ch][7] = 0xFF;
            dmaRegs[ch][8] = 0xFF;
            dmaRegs[ch][9] = 0xFF;
            for (int r = 10; r < 16; r++) {
                dmaRegs[ch][r] = 0xFF;
            }

            hdmaTableAddr[ch] = 0xFFFFFF;
            hdmaLineCounter[ch] = 0x7F;
            hdmaIndirectAddr[ch] = 0;
            hdmaDoTransfer[ch] = false;
            hdmaTerminated[ch] = true;
            hdmaRepeat[ch] = false;
            hdmaLinesLeft[ch] = 0x7F;
        }
        joyStrobed = false;
        openBus = 0;
        if (superfx != null) {
            superfx.reset();
        }
        if (dsp1 != null) {
            dsp1.reset();
        }
        if (sdd1 != null) {
            sdd1.reset();
        }
        if (sa1 != null) {
            sa1.reset();
        }
    }

    public SuperFXBackend getSuperFX() {
        return initialiseSuperFX();
    }

    public boolean hasSuperFX() {
        return hasSuperFX;
    }

    public boolean hasDSP1() {
        return hasDSP1;
    }

    public void tickDSP1(int masterCycles) {
        if (dsp1 != null) dsp1.tick(masterCycles);
    }

    public SDD1 getSDD1() {
        return sdd1;
    }

    public boolean hasSDD1() {
        return hasSDD1;
    }

    public boolean hasSA1() {
        return hasSA1;
    }

    public void tickSA1(int masterCycles) {
        if (sa1 != null) sa1.tick(masterCycles);
    }

    public boolean sa1Irq() {
        return sa1 != null && sa1.snesIrq();
    }

    public int getOpenBus() {
        return openBus;
    }

    public byte[] getSRAM() {
        return sram;
    }

    public int getSRAMSize() {
        return sramSize;
    }

    public boolean isSRAMDirty() {
        return sramDirty;
    }

    @Override
    public int readByte(int address) {
        int bank = (address >> 16) & 0xFF;
        int offset = address & 0xFFFF;
        if (bank == 0x7E) {
            openBus = wram[offset] & 0xFF;
            return openBus;
        }
        if (bank == 0x7F) {
            openBus = wram[0x10000 + offset] & 0xFF;
            return openBus;
        }
        int value;
        if (hasSA1) {
            value = readByteSA1(bank, offset);
        } else if (hasSuperFX) {
            value =
                    initialiseSuperFX() != null
                            ? readByteSuperFX(bank, offset)
                            : readByteStandard(bank, offset);
        } else if (hasDSP1) {
            value = readByteDSP1(bank, offset);
        } else if (hasSDD1) {
            value = readByteSDD1(bank, offset);
        } else {
            value = readByteStandard(bank, offset);
        }
        openBus = value;
        return value;
    }

    @Override
    public int writeByte(int address, int value) {
        int bank = (address >> 16) & 0xFF;
        int offset = address & 0xFFFF;
        value &= 0xFF;
        openBus = value;
        if (bank == 0x7E) {
            wram[offset] = (byte) value;
            return value;
        }
        if (bank == 0x7F) {
            wram[0x10000 + offset] = (byte) value;
            return value;
        }
        if (hasSA1) {
            return writeByteSA1(bank, offset, value);
        } else if (hasSuperFX) {
            return initialiseSuperFX() != null
                    ? writeByteSuperFX(bank, offset, value)
                    : writeByteStandard(bank, offset, value);
        } else if (hasDSP1) {
            return writeByteDSP1(bank, offset, value);
        } else if (hasSDD1) {
            return writeByteSDD1(bank, offset, value);
        } else {
            return writeByteStandard(bank, offset, value);
        }
    }

    protected int readByteStandard(int bank, int offset) {
        if (bank <= 0x3F || (bank >= 0x80 && bank <= 0xBF)) {
            return readSystemArea(bank, offset);
        }
        if (bank >= 0x40 && bank <= 0x7D) {
            if ((mappingType == SNESCartridge.MAP_LOROM || mappingType == SNESCartridge.MAP_EXLOROM)
                    && bank >= 0x70
                    && offset < 0x8000
                    && sramSize > 0) {
                int addr = ((bank - 0x70) * 0x8000 + offset) & sramMask;
                return sram[addr] & 0xFF;
            }
            return readROM(bank, offset);
        }
        if (bank >= 0xC0) {
            return readROM(bank, offset);
        }
        return openBus;
    }

    protected int writeByteStandard(int bank, int offset, int value) {
        if (bank <= 0x3F || (bank >= 0x80 && bank <= 0xBF)) {
            return writeSystemArea(bank, offset, value);
        }
        if ((mappingType == SNESCartridge.MAP_LOROM || mappingType == SNESCartridge.MAP_EXLOROM)
                && bank >= 0x70
                && bank <= 0x7D
                && offset < 0x8000
                && sramSize > 0) {
            sram[((bank - 0x70) * 0x8000 + offset) & sramMask] = (byte) value;
            sramDirty = true;
        }
        return value;
    }

    /**
     * DSP-1B HiROM ports used by Super Mario Kart. The port is mirrored in banks $00-$0F and
     * $80-$8F; all other accesses retain ordinary HiROM behaviour. Data must be checked before the
     * generic system area.
     */
    protected int readByteDSP1(int bank, int offset) {
        if (isDSP1PortBank(bank)) {
            if (offset >= 0x6000 && offset <= 0x6FFF) {
                return boardCartRead(SNESBoardBus.DSP1, dsp1.readData());
            }
            if (offset >= 0x7000 && offset <= 0x7FFF) {
                return boardCartRead(SNESBoardBus.DSP1, dsp1.readStatus());
            }
        }
        return readByteStandard(bank, offset);
    }

    protected int readByteSA1(int bank, int offset) {
        int value = boardCartRead(SNESBoardBus.SA1, sa1.snesRead(bank, offset));
        return value >= 0 ? value : readByteStandard(bank, offset);
    }

    protected int writeByteSA1(int bank, int offset, int value) {
        return boardSa1Write(sa1.snesWrite(bank, offset, value))
                ? value
                : writeByteStandard(bank, offset, value);
    }

    protected int writeByteDSP1(int bank, int offset, int value) {
        if (isDSP1PortBank(bank) && offset >= 0x6000 && offset <= 0x6FFF) {
            {
                dsp1.writeData(value);
                boardBus.transfer(SNESBoardBus.DSP1, true, 0);
            }
            return value;
        }
        return writeByteStandard(bank, offset, value);
    }

    private static boolean isDSP1PortBank(int bank) {
        // DSP-1 HiROM exposes its two ports only in the first 16 banks of
        // each HiROM half.  Banks $10-$1F contain normal cartridge mapping.
        return (bank >= 0x00 && bank <= 0x0F) || (bank >= 0x80 && bank <= 0x8F);
    }

    protected int readByteSDD1(int bank, int offset) {
        if (bank <= 0x3F || (bank >= 0x80 && bank <= 0xBF)) {
            if (offset >= 0x4800 && offset <= 0x4807) {
                return boardCartRead(SNESBoardBus.SDD1, sdd1.readRegister(offset));
            }
            return readSystemArea(bank, offset);
        }
        // On an S-DD1 board only banks $70-$73 expose battery RAM.  The
        // otherwise normal-looking $40-$7D area is not a LoROM mirror.
        if (bank >= 0x70 && bank <= 0x73 && sramSize > 0) {
            return sram[((bank << 16) | offset) & sramMask] & 0xFF;
        }
        if (bank >= 0x40 && bank <= 0x7D) {
            return openBus;
        }
        if (bank >= 0xC0) {
            return boardCartRead(SNESBoardBus.SDD1, sdd1.readROM(bank, offset));
        }
        return openBus;
    }

    protected int writeByteSDD1(int bank, int offset, int value) {
        if (bank <= 0x3F || (bank >= 0x80 && bank <= 0xBF)) {
            if (offset >= 0x4800 && offset <= 0x4807) {
                {
                    sdd1.writeRegister(offset, value);
                    boardBus.transfer(SNESBoardBus.SDD1, true, 0);
                }
                return value;
            }
            return writeSystemArea(bank, offset, value);
        }
        if (bank >= 0x70 && bank <= 0x73 && sramSize > 0) {
            sram[((bank << 16) | offset) & sramMask] = (byte) value;
            sramDirty = true;
        }
        return value;
    }

    protected int readSystemArea(int bank, int offset) {
        if (offset < 0x2000) {
            return wram[offset] & 0xFF;
        }
        if (offset >= 0x2100 && offset <= 0x21FF) {
            return snes.readRegister(offset);
        }
        if (offset == 0x4016 || offset == 0x4017) {
            return readJoypadOld(offset);
        }
        if (offset >= 0x4200 && offset <= 0x421F) {
            return snes.readRegister(offset);
        }
        if (offset >= 0x4300 && offset <= 0x437F) {
            return readDMARegister(offset);
        }
        if (offset >= 0x6000 && offset < 0x8000) {
            return readSRAM(bank, offset);
        }
        if (offset >= 0x8000) {
            return readROM(bank, offset);
        }
        return openBus;
    }

    protected int writeSystemArea(int bank, int offset, int value) {
        if (offset < 0x2000) {
            wram[offset] = (byte) value;
            return value;
        }
        if (offset >= 0x2100 && offset <= 0x21FF) {
            snes.writeRegister(offset, value);
            return value;
        }
        if (offset == 0x4016) {
            writeJoypadOld(value);
            return value;
        }
        if (offset >= 0x4200 && offset <= 0x421F) {
            snes.writeRegister(offset, value);
            return value;
        }
        if (offset >= 0x4300 && offset <= 0x437F) {
            writeDMARegister(offset, value);
            return value;
        }
        if (offset >= 0x6000 && offset < 0x8000) {
            writeSRAM(bank, offset, value);
            return value;
        }
        return value;
    }

    protected int readByteSuperFX(int bank, int offset) {
        if (bank <= 0x3F || (bank >= 0x80 && bank <= 0xBF)) {
            int eb = bank & 0x3F;
            if (offset < 0x2000) {
                return wram[offset] & 0xFF;
            }
            if (offset >= 0x2100 && offset <= 0x21FF) {
                return snes.readRegister(offset);
            }
            if ((offset >= 0x3000 && offset <= 0x30FF) || (offset >= 0x3300 && offset <= 0x34FF)) {
                return boardCartRead(SNESBoardBus.SUPERFX, superfx.readRegister(offset));
            }
            if (offset >= 0x3100 && offset <= 0x32FF) {
                int value = boardCartRead(SNESBoardBus.SUPERFX, superfx.readCodeCache(offset));
                return value >= 0 ? value : openBus;
            }
            if (offset == 0x4016 || offset == 0x4017) {
                return readJoypadOld(offset);
            }
            if (offset >= 0x4200 && offset <= 0x421F) {
                return snes.readRegister(offset);
            }
            if (offset >= 0x4300 && offset <= 0x437F) {
                return readDMARegister(offset);
            }
            if (offset >= 0x6000 && offset < 0x8000) {
                int value =
                        boardCartRead(SNESBoardBus.SUPERFX, superfx.cpuReadRAM(offset - 0x6000));
                return value >= 0 ? value : openBus;
            }
            if (offset >= 0x8000) {
                int romAddr = (eb << 15) | (offset & 0x7FFF);
                int value = boardCartRead(SNESBoardBus.SUPERFX, superfx.cpuReadROM(romAddr));
                return value >= 0 ? value : openBus;
            }
            return openBus;
        }
        if (bank >= 0x40 && bank <= 0x5F) {
            int romAddr = ((bank - 0x40) << 16) | offset;
            int value = boardCartRead(SNESBoardBus.SUPERFX, superfx.cpuReadROM(romAddr));
            return value >= 0 ? value : openBus;
        }
        if ((bank >= 0x70 && bank <= 0x71) || (bank >= 0xF0 && bank <= 0xF1)) {
            int value = boardCartRead(SNESBoardBus.SUPERFX, superfx.cpuReadRAM(offset));
            return value >= 0 ? value : openBus;
        }
        if (bank >= 0xC0 && bank <= 0xDF) {
            int romAddr = ((bank - 0xC0) << 16) | offset;
            int value = boardCartRead(SNESBoardBus.SUPERFX, superfx.cpuReadROM(romAddr));
            return value >= 0 ? value : openBus;
        }
        return openBus;
    }

    protected int writeByteSuperFX(int bank, int offset, int value) {
        if (bank <= 0x3F || (bank >= 0x80 && bank <= 0xBF)) {
            if (offset < 0x2000) {
                wram[offset] = (byte) value;
                return value;
            }
            if (offset >= 0x2100 && offset <= 0x21FF) {
                snes.writeRegister(offset, value);
                return value;
            }
            if ((offset >= 0x3000 && offset <= 0x30FF) || (offset >= 0x3300 && offset <= 0x34FF)) {
                {
                    superfx.writeRegister(offset, value);
                    boardBus.transfer(SNESBoardBus.SUPERFX, true, 0);
                }
                return value;
            }
            if (offset >= 0x3100 && offset <= 0x32FF) {
                {
                    superfx.writeCodeCache(offset, value);
                    boardBus.transfer(SNESBoardBus.SUPERFX, true, 0);
                }
                return value;
            }
            if (offset == 0x4016) {
                writeJoypadOld(value);
                return value;
            }
            if (offset >= 0x4200 && offset <= 0x421F) {
                snes.writeRegister(offset, value);
                return value;
            }
            if (offset >= 0x4300 && offset <= 0x437F) {
                writeDMARegister(offset, value);
                return value;
            }
            if (offset >= 0x6000 && offset < 0x8000) {
                {
                    superfx.cpuWriteRAM(offset - 0x6000, value);
                    boardBus.transfer(SNESBoardBus.SUPERFX, true, 0);
                }
                return value;
            }
            return value;
        }
        if ((bank >= 0x70 && bank <= 0x71) || (bank >= 0xF0 && bank <= 0xF1)) {
            {
                superfx.cpuWriteRAM(offset, value);
                boardBus.transfer(SNESBoardBus.SUPERFX, true, 0);
            }
            return value;
        }
        return value;
    }

    protected int readROM(int bank, int offset) {
        if (rom == null || romSize == 0) {
            return openBus;
        }
        int romAddr = calculateROMAddress(bank, offset);
        if (romAddr < 0) {
            return openBus;
        }
        romAddr = mirrorAddr(romAddr, romSize);
        if (romAddr >= 0 && romAddr < romSize) {
            return rom[romAddr] & 0xFF;
        }
        return openBus;
    }

    protected int calculateROMAddress(int bank, int offset) {
        switch (mappingType) {
            case SNESCartridge.MAP_LOROM:
                return calculateLoROM(bank, offset);
            case SNESCartridge.MAP_HIROM:
                return calculateHiROM(bank, offset);
            case SNESCartridge.MAP_EXHIROM:
                return calculateExHiROM(bank, offset);
            case SNESCartridge.MAP_EXLOROM:
                return calculateExLoROM(bank, offset);
            case SNESCartridge.MAP_SA1:
                return calculateHiROM(bank, offset);
            case SNESCartridge.MAP_SDD1:
                return calculateSDD1ROM(bank, offset);
            default:
                return calculateLoROM(bank, offset);
        }
    }

    protected int calculateLoROM(int bank, int offset) {
        int eb = bank & 0x7F;
        if (offset >= 0x8000) {
            return eb * 0x8000 + (offset & 0x7FFF);
        }
        if (eb >= 0x40 && eb <= 0x6F) {
            return (eb - 0x40) * 0x10000 + offset;
        }
        return -1;
    }

    protected int calculateHiROM(int bank, int offset) {
        if (bank >= 0xC0) {
            return (bank - 0xC0) * 0x10000 + offset;
        }
        if (bank >= 0x80 && bank <= 0xBF) {
            if (offset >= 0x8000) {
                return (bank - 0x80) * 0x10000 + offset;
            }
            return -1;
        }
        if (bank >= 0x40 && bank <= 0x7D) {
            return (bank - 0x40) * 0x10000 + offset;
        }
        if (bank <= 0x3F && offset >= 0x8000) {
            return bank * 0x10000 + offset;
        }
        return -1;
    }

    protected int calculateExHiROM(int bank, int offset) {
        if (bank >= 0xC0) {
            return (bank - 0xC0) * 0x10000 + offset;
        }
        if (bank >= 0x80 && bank <= 0xBF) {
            if (offset >= 0x8000) {
                return (bank - 0x80) * 0x10000 + offset;
            }
            return -1;
        }
        if (bank >= 0x40 && bank <= 0x7D) {
            return 0x400000 + (bank - 0x40) * 0x10000 + offset;
        }
        if (bank <= 0x3F) {
            if (offset >= 0x8000) {
                return 0x400000 + bank * 0x10000 + offset;
            }
            return -1;
        }
        return -1;
    }

    protected int calculateExLoROM(int bank, int offset) {
        boolean upper = (bank & 0x80) == 0;

        if (offset >= 0x8000) {
            int addr = (bank & 0x7F) * 0x8000 + (offset & 0x7FFF);
            return upper ? addr + 0x400000 : addr;
        }
        if (bank >= 0x40 && bank <= 0x6F) {
            int addr = (bank - 0x40) * 0x10000 + offset;
            return upper ? addr + 0x400000 : addr;
        }
        if (bank >= 0xC0) {
            int addr = (bank - 0xC0) * 0x10000 + offset;
            return upper ? addr + 0x400000 : addr;
        }
        return -1;
    }

    protected int calculateExLoROMOld(int bank, int offset) {
        boolean upper = (bank & 0x80) != 0;
        int eb = bank & 0x7F;
        if (offset >= 0x8000) {
            int addr = eb * 0x8000 + (offset & 0x7FFF);
            return upper ? addr + 0x400000 : addr;
        }
        if (eb >= 0x40 && eb <= 0x6F) {
            int addr = (eb - 0x40) * 0x10000 + offset;
            return upper ? addr + 0x400000 : addr;
        }
        return -1;
    }

    protected int calculateSDD1ROM(int bank, int offset) {
        if (bank >= 0xC0) {
            if (sdd1 != null) {
                return sdd1.mapBankToROM(bank, offset);
            }
            return (bank - 0xC0) * 0x10000 + offset;
        }
        return calculateLoROM(bank, offset);
    }

    protected int readSRAM(int bank, int offset) {
        if (sramSize == 0) {
            return openBus;
        }
        int eb = bank & 0x7F;
        int a;
        switch (mappingType) {
            case SNESCartridge.MAP_LOROM:
            case SNESCartridge.MAP_EXLOROM:
            case SNESCartridge.MAP_SDD1:
                if (eb >= 0x70 && eb <= 0x7D && offset < 0x8000) {
                    a = (eb - 0x70) * 0x8000 + offset;
                } else if (offset >= 0x6000 && offset < 0x8000) {
                    a = (eb & 0x0F) * 0x2000 + (offset - 0x6000);
                } else {
                    return openBus;
                }
                break;
            case SNESCartridge.MAP_HIROM:
            case SNESCartridge.MAP_EXHIROM:
                if (eb >= 0x20 && eb <= 0x3F && offset >= 0x6000 && offset < 0x8000) {
                    a = (eb - 0x20) * 0x2000 + (offset - 0x6000);
                } else if (eb <= 0x1F && offset >= 0x6000 && offset < 0x8000) {
                    a = eb * 0x2000 + (offset - 0x6000);
                } else {
                    return openBus;
                }
                break;
            default:
                return openBus;
        }
        return sram[a & sramMask] & 0xFF;
    }

    protected void writeSRAM(int bank, int offset, int value) {
        if (sramSize == 0) {
            return;
        }
        int eb = bank & 0x7F;
        int a;
        switch (mappingType) {
            case SNESCartridge.MAP_LOROM:
            case SNESCartridge.MAP_EXLOROM:
            case SNESCartridge.MAP_SDD1:
                if (eb >= 0x70 && eb <= 0x7D && offset < 0x8000) {
                    a = (eb - 0x70) * 0x8000 + offset;
                } else if (offset >= 0x6000 && offset < 0x8000) {
                    a = (eb & 0x0F) * 0x2000 + (offset - 0x6000);
                } else {
                    return;
                }
                break;
            case SNESCartridge.MAP_HIROM:
            case SNESCartridge.MAP_EXHIROM:
                if (eb >= 0x20 && eb <= 0x3F && offset >= 0x6000 && offset < 0x8000) {
                    a = (eb - 0x20) * 0x2000 + (offset - 0x6000);
                } else if (eb <= 0x1F && offset >= 0x6000 && offset < 0x8000) {
                    a = eb * 0x2000 + (offset - 0x6000);
                } else {
                    return;
                }
                break;
            default:
                return;
        }
        sram[a & sramMask] = (byte) value;
        sramDirty = true;
    }

    public int readWRAM(int address) {
        return wram[address & 0x1FFFF] & 0xFF;
    }

    public void writeWRAM(int address, int value) {
        wram[address & 0x1FFFF] = (byte) (value & 0xFF);
    }

    protected int readJoypadOld(int address) {
        SNESController ctrl = snes.getController();
        if (address == 0x4016) {
            return ctrl.readSerial(0) | (openBus & 0xFC);
        }
        if (address == 0x4017) {
            return ctrl.readSerial(1) | (openBus & 0xE0) | 0x1C;
        }
        return openBus;
    }

    protected void writeJoypadOld(int value) {
        boolean strobe = (value & 1) != 0;
        snes.getController().setStrobe(strobe);
        joyStrobed = strobe;
    }

    public int readDMARegister(int address) {
        int ch = (address >> 4) & 0x07;
        int reg = address & 0x0F;
        // A2A/NTRL are live HDMA registers, not the static $43x shadow.
        // This is observable by software and matches JGenesis' CPU register
        // implementation.
        if (reg == 0x08) return hdmaTableAddr[ch] & 0xFF;
        if (reg == 0x09) return (hdmaTableAddr[ch] >>> 8) & 0xFF;
        if (reg == 0x0A) return hdmaLineCounter[ch] & 0xFF;
        return reg < 16 ? dmaRegs[ch][reg] : openBus;
    }

    public void writeDMARegister(int address, int value) {
        int ch = (address >> 4) & 0x07;
        int reg = address & 0x0F;
        if (reg < 16) {
            dmaRegs[ch][reg] = value & 0xFF;
            if (reg == 0x05 || reg == 0x06) {
                int indirect = dmaRegs[ch][5] | (dmaRegs[ch][6] << 8);
                hdmaIndirectAddr[ch] = (dmaRegs[ch][7] << 16) | indirect;
            } else if (reg == 0x07) {
                hdmaIndirectAddr[ch] = ((value & 0xFF) << 16) | (hdmaIndirectAddr[ch] & 0xFFFF);
            } else if (reg == 0x04) {
                // A1B is also the bank of a direct HDMA table. A2A ($4308/9)
                // is only a 16-bit current pointer; it must not retain a
                // stale bank from a previous frame or cartridge state.
                hdmaTableAddr[ch] = ((value & 0xFF) << 16) | (hdmaTableAddr[ch] & 0xFFFF);
            } else if (reg == 0x08) {
                hdmaTableAddr[ch] =
                        (dmaRegs[ch][4] << 16) | (hdmaTableAddr[ch] & 0xFF00) | (value & 0xFF);
            } else if (reg == 0x09) {
                hdmaTableAddr[ch] =
                        (dmaRegs[ch][4] << 16)
                                | (hdmaTableAddr[ch] & 0x00FF)
                                | ((value & 0xFF) << 8);
            } else if (reg == 0x0A) {
                hdmaLineCounter[ch] = value & 0xFF;
                hdmaRepeat[ch] = (value & 0x80) == 0;
                hdmaLinesLeft[ch] = (value & 0x7F) == 0 ? 128 : (value & 0x7F);
                // NTRL is the live channel-active state. JGenesis tests this
                // register directly; a stale Java-only termination flag must
                // not keep a software-rearmed channel disabled.
                hdmaTerminated[ch] = value == 0;
            }
        }
    }

    protected static final int[][] DMA_PATTERNS = {
        {0}, {0, 1}, {0, 0}, {0, 0, 1, 1}, {0, 1, 2, 3}, {0, 1, 0, 1}, {0, 0}, {0, 0, 1, 1},
    };

    /**
     * General-purpose DMA (triggered by $420B write).
     *
     * <p>Timing per snes9x S9xDoDMA: - 1 SLOW_ONE_CYCLE (8 master clocks) overhead at start - Per
     * byte: 1 SLOW_ONE_CYCLE (8 master clocks) with event processing
     */
    public void performDMA(int enableMask) {
        snes.inDMA = true;

        // Initial overhead
        snes.dmaCycle(SNES.CPU_SLOW_DIVIDER);

        for (int ch = 0; ch < 8; ch++) {
            if ((enableMask & (1 << ch)) == 0) {
                continue;
            }

            int control = dmaRegs[ch][0];
            int destReg = dmaRegs[ch][1];
            int srcAddr = dmaRegs[ch][2] | (dmaRegs[ch][3] << 8);
            int srcBank = dmaRegs[ch][4];
            int size = dmaRegs[ch][5] | (dmaRegs[ch][6] << 8);
            boolean direction = (control & 0x80) != 0;
            boolean fixedAddr = (control & 0x08) != 0;
            int increment = (control & 0x10) != 0 ? -1 : 1;
            int mode = control & 0x07;
            int[] pattern = DMA_PATTERNS[mode];
            int bAddrBase = 0x2100 + destReg;

            if (hasSA1 && !direction) {
                sa1.notifySnesDmaStart((srcBank << 16) | srcAddr);
            }

            if (size == 0) {
                size = 0x10000;
            }

            boolean sdd1Intercept = false;
            if (hasSDD1 && !direction) {
                sdd1.dmaBegin(ch, srcBank, srcAddr, size);
                sdd1Intercept = sdd1.isDMAIntercepted(ch);
            }

            // Per-channel: 1 SLOW_ONE_CYCLE overhead
            snes.dmaCycle(SNES.CPU_SLOW_DIVIDER);

            for (int i = 0; i < size; i++) {
                int bAddr = (bAddrBase + pattern[i % pattern.length]) & 0xFFFF;
                int aAddr = (srcBank << 16) | srcAddr;

                if (!direction) {
                    int val =
                            sdd1Intercept
                                    ? boardCartRead(SNESBoardBus.SDD1, sdd1.dmaRead(ch))
                                    : readByte(aAddr);
                    snes.writeRegister(bAddr, val);
                    boardBus.transfer(SNESBoardBus.DMA_A, false, 0);
                    boardBus.transfer(SNESBoardBus.DMA_B, true, bAddr);
                } else {
                    int val = snes.readRegister(bAddr);
                    writeByte(aAddr, val);
                    boardBus.transfer(SNESBoardBus.DMA_B, false, bAddr);
                    boardBus.transfer(SNESBoardBus.DMA_A, true, 0);
                }

                if (!fixedAddr) {
                    srcAddr = (srcAddr + increment) & 0xFFFF;
                }

                // Per-byte timing with event processing
                snes.dmaCycle(SNES.CPU_SLOW_DIVIDER);

                // HDMA has priority over general DMA, but it does not cancel
                // the in-progress general DMA channel.  The old code broke
                // out here, silently truncating uploads whenever an HBlank
                // boundary happened to fall in the transfer.  SuperFX games
                // use these uploads for their generated bitmap tiles, so the
                // result was persistent rectangular holes in 3D scenes.
                // Match JGenesis: service the HDMA event (done by dmaCycle)
                // and then resume GPDMA with its live A-address/counter.
                if ((snes.hdmaRanInDMA & (1 << ch)) != 0) {
                    snes.hdmaRanInDMA = 0;
                    continue;
                }
                snes.hdmaRanInDMA = 0;
            }

            if (sdd1Intercept) {
                sdd1.dmaEnd(ch);
            }
            if (hasSA1 && !direction) {
                sa1.notifySnesDmaEnd();
            }

            dmaRegs[ch][2] = srcAddr & 0xFF;
            dmaRegs[ch][3] = (srcAddr >> 8) & 0xFF;
            dmaRegs[ch][5] = 0;
            dmaRegs[ch][6] = 0;
        }

        snes.inDMA = false;
    }

    private int hdmaNextAddr(int addr24) {
        return (addr24 & 0xFF0000) | ((addr24 + 1) & 0xFFFF);
    }

    /**
     * Read one byte from the HDMA table and advance the table pointer. Each read costs
     * SLOW_ONE_CYCLE.
     */
    private int hdmaTableReadByte(int ch) {
        int val = boardHdmaRead(hdmaTableAddr[ch]);
        hdmaTableAddr[ch] = hdmaNextAddr(hdmaTableAddr[ch]);
        return val;
    }

    /**
     * Read the HDMA line counter byte for a channel. Matches snes9x HDMAReadLineCount.
     *
     * <p>Returns false if the channel should terminate (line count == 0).
     */
    private boolean hdmaReadLineCount(int ch) {
        int line = boardHdmaRead((dmaRegs[ch][4] << 16) | (hdmaTableAddr[ch] & 0xFFFF));
        snes.dmaCycle(SNES.CPU_SLOW_DIVIDER);
        hdmaLineCounter[ch] = line;

        switch (line) {
            case 0:
                hdmaRepeat[ch] = false;
                hdmaLinesLeft[ch] = 128;

                if ((dmaRegs[ch][0] & 0x40) != 0) {
                    // Indirect: read 2 bytes for indirect address even on termination
                    hdmaTableAddr[ch] = hdmaNextAddr(hdmaTableAddr[ch]);
                    snes.dmaCycle(SNES.CPU_SLOW_DIVIDER * 2);
                    int lo = boardHdmaRead(hdmaTableAddr[ch]);
                    hdmaTableAddr[ch] = hdmaNextAddr(hdmaTableAddr[ch]);
                    int hi = boardHdmaRead(hdmaTableAddr[ch]);
                    int iBank = dmaRegs[ch][7];
                    hdmaIndirectAddr[ch] = (iBank << 16) | (hi << 8) | lo;
                }

                hdmaTableAddr[ch] = hdmaNextAddr(hdmaTableAddr[ch]);
                return false;
            case 0x80:
                // Match the hardware/JGenesis decrement rule: $80 becomes
                // $7F after the first line, therefore it transfers once and
                // then holds its value for the remaining 127 scanlines.
                hdmaRepeat[ch] = true;
                hdmaLinesLeft[ch] = 128;
                break;
            default:
                hdmaRepeat[ch] = (line & 0x80) == 0;
                hdmaLinesLeft[ch] = line & 0x7F;
                break;
        }

        hdmaTableAddr[ch] = hdmaNextAddr(hdmaTableAddr[ch]);
        hdmaDoTransfer[ch] = true;

        if ((dmaRegs[ch][0] & 0x40) != 0) {
            // Indirect addressing: read 2-byte indirect pointer
            snes.dmaCycle(SNES.CPU_SLOW_DIVIDER * 2);
            int lo = boardHdmaRead(hdmaTableAddr[ch]);
            hdmaTableAddr[ch] = hdmaNextAddr(hdmaTableAddr[ch]);
            int hi = boardHdmaRead(hdmaTableAddr[ch]);
            hdmaTableAddr[ch] = hdmaNextAddr(hdmaTableAddr[ch]);
            int iBank = dmaRegs[ch][7];
            hdmaIndirectAddr[ch] = (iBank << 16) | (hi << 8) | lo;
            dmaRegs[ch][5] = lo;
            dmaRegs[ch][6] = hi;
        }

        return true;
    }

    /** Initialize HDMA at the start of each frame (scanline 0). Matches snes9x S9xStartHDMA. */
    public void initHDMA(int enableMask) {
        snes.inHDMA = true;

        snes.hdmaEndedMask = 0;

        // Sync overhead
        if (enableMask != 0) {
            snes.dmaCycle(SNES.DMA_CPU_SYNC);
        }

        for (int ch = 0; ch < 8; ch++) {
            if ((enableMask & (1 << ch)) != 0) {
                // Initialize table address from AAddress
                hdmaTableAddr[ch] =
                        (dmaRegs[ch][4] << 16) | (dmaRegs[ch][2] | (dmaRegs[ch][3] << 8));

                if (!hdmaReadLineCount(ch)) {
                    // Channel terminated immediately
                    hdmaTerminated[ch] = true;
                    snes.markHDMAEnded(1 << ch);
                } else {
                    hdmaTerminated[ch] = false;
                }
            } else {
                hdmaDoTransfer[ch] = false;
                hdmaTerminated[ch] = true;
            }
        }

        snes.inHDMA = false;
        if (snes.inDMA) {
            snes.hdmaRanInDMA = enableMask;
        }
    }

    /**
     * Perform HDMA transfers for the current scanline. Matches snes9x S9xDoHDMA.
     *
     * <p>The transfer loop: 1. For each active channel, if DoTransfer, write bytes per mode 2.
     * After writing, advance addresses 3. Decrement line counter 4. If line counter hits 0, read
     * next table entry 5. Otherwise set DoTransfer = !Repeat
     */
    public void performHDMA(int scanline, int activeMask) {
        snes.inHDMA = true;
        snes.hdmaRanInDMA = snes.inDMA ? activeMask : 0;

        // Sync overhead
        snes.dmaCycle(SNES.DMA_CPU_SYNC);

        for (int ch = 0; ch < 8; ch++) {
            if ((activeMask & (1 << ch)) == 0) {
                continue;
            }
            // A channel which reached a zero table entry remains inactive
            // until $420C is reinitialised.  The software-visible NTRL byte
            // can retain its last non-zero value, so it cannot by itself
            // reactivate the channel.  writeDMARegister() clears this flag
            // when software explicitly writes a new non-zero $43xA value.
            if (hdmaTerminated[ch] || hdmaLineCounter[ch] == 0) {
                continue;
            }

            int control = dmaRegs[ch][0];
            int destReg = dmaRegs[ch][1];
            boolean indirect = (control & 0x40) != 0;
            boolean direction = (control & 0x80) != 0;
            int mode = control & 0x07;
            int[] pattern = DMA_PATTERNS[mode];
            int bBase = 0x2100 + destReg;

            // Determine source/dest address
            int dataAddr;
            if (indirect) {
                dataAddr = hdmaIndirectAddr[ch];
            } else {
                // A2A is 16-bit. Direct HDMA always reads it through A1B,
                // exactly as in JGenesis' hdma_copy_unit().
                dataAddr = (dmaRegs[ch][4] << 16) | (hdmaTableAddr[ch] & 0xFFFF);
            }

            // Perform transfer if DoTransfer is set
            if (hdmaDoTransfer[ch]) {
                for (int p = 0; p < pattern.length; p++) {
                    int bAddr = (bBase + pattern[p]) & 0xFFFF;

                    if (!direction) {
                        int val = boardHdmaRead(dataAddr);
                        snes.writeRegister(bAddr, val);
                        boardBus.transfer(SNESBoardBus.HDMA_B, true, bAddr);
                    } else {
                        int val = snes.readRegister(bAddr);
                        writeByte(dataAddr, val);
                        boardBus.transfer(SNESBoardBus.HDMA_B, false, bAddr);
                        boardBus.transfer(SNESBoardBus.HDMA_A, true, 0);
                    }

                    dataAddr = (dataAddr & 0xFF0000) | ((dataAddr + 1) & 0xFFFF);
                    snes.dmaCycle(SNES.CPU_SLOW_DIVIDER);
                }
            }
        }

        // Second pass: update addresses, counters, read next entries
        for (int ch = 0; ch < 8; ch++) {
            if ((activeMask & (1 << ch)) == 0) {
                continue;
            }
            if (hdmaTerminated[ch] || hdmaLineCounter[ch] == 0) {
                continue;
            }

            int control = dmaRegs[ch][0];
            boolean indirect = (control & 0x40) != 0;
            int mode = control & 0x07;
            int byteCount = HDMA_MODE_BYTE_COUNTS[mode];

            // Advance address pointers by number of bytes transferred
            if (hdmaDoTransfer[ch]) {
                if (indirect) {
                    hdmaIndirectAddr[ch] =
                            (hdmaIndirectAddr[ch] & 0xFF0000)
                                    | ((hdmaIndirectAddr[ch] + byteCount) & 0xFFFF);
                } else {
                    hdmaTableAddr[ch] =
                            (hdmaTableAddr[ch] & 0xFF0000)
                                    | ((hdmaTableAddr[ch] + byteCount) & 0xFFFF);
                }
            }

            // Hardware keeps the full NTRL byte live.  Its top bit controls
            // whether the following scanline transfers; the low seven bits
            // select when a new table entry is loaded.
            hdmaLineCounter[ch] = (hdmaLineCounter[ch] - 1) & 0xFF;

            // Set DoTransfer for next line
            hdmaDoTransfer[ch] = !hdmaRepeat[ch];

            // Decrement line counter
            if (--hdmaLinesLeft[ch] == 0) {
                // Read next line count entry
                if (!hdmaReadLineCount(ch)) {
                    // Channel terminated
                    hdmaTerminated[ch] = true;
                    activeMask &= ~(1 << ch);
                    snes.markHDMAEnded(1 << ch);
                    hdmaDoTransfer[ch] = false;
                }
            } else {
                // Still more lines in this entry
                snes.dmaCycle(SNES.CPU_SLOW_DIVIDER);
            }
        }

        snes.inHDMA = false;
    }

    protected void debugPrintVectors() {
        System.out.println("  Interrupt vectors:");
        int reset = readByte(0x00FFFC) | (readByte(0x00FFFD) << 8);
        int nmi = readByte(0x00FFEA) | (readByte(0x00FFEB) << 8);
        int irq = readByte(0x00FFEE) | (readByte(0x00FFEF) << 8);
        System.out.printf("    RESET: $%04X%n", reset);
        System.out.printf("    NMI:   $%04X%n", nmi);
        System.out.printf("    IRQ:   $%04X%n", irq);
        if (hasSuperFX && romSize > 0x7FFD) {
            int rv = (rom[0x7FFC] & 0xFF) | ((rom[0x7FFD] & 0xFF) << 8);
            System.out.printf("  SuperFX ROM[$7FFC] (LoROM RESET): $%04X%n", rv);
        }
    }
}
