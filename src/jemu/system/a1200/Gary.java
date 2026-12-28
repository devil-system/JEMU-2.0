/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Gary hardware component for Amiga 1200.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a1200;

import jemu.core.device.memory.Memory;

public final class Gary extends Memory {

    private static final int DEBUG_DMA_WRITE_WATCH_START =
            Integer.getInteger("jemu.amiga500.dmaWriteWatchStart", -1);
    private static final int DEBUG_DMA_WRITE_WATCH_END =
            Integer.getInteger("jemu.amiga500.dmaWriteWatchEnd", -1);

    public static final int ADDRESS_SPACE = 0x1000000;
    private static final int FAST_AUTOCONFIG_BANK = 0xE80000;
    private static final int FAST_AUTOCONFIG_MASK = 0xFF0000;

    public static final int MAX_CHIP_RAM = 7;
    public static final int MAX_SLOW_RAM = 7;
    public static final int MAX_FAST_RAM = 4;

    public static final int MIN_CHIP_RAM = 0;
    public static final int DEFAULT_CHIP_RAM = 1;
    public static final int DEFAULT_SLOW_RAM = 0;
    public static final int DEFAULT_FAST_RAM = 0;

    public static final int[] CHIP_RAM = {
        256 * 1024,
        512 * 1024,
        768 * 1024,
        1024 * 1024,
        1280 * 1024,
        1536 * 1024,
        1792 * 1024,
        2048 * 1024
    };

    public static final int[] SLOW_RAM = {
        0, 256 * 1024, 512 * 1024, 768 * 1024, 1024 * 1024, 1280 * 1024, 1536 * 1024, 1792 * 1024
    };

    public static final int[] FAST_RAM = {0, 1024 * 1024, 2048 * 1024, 4096 * 1024, 8192 * 1024};

    private static final int MAX_HARDFILES = 2;

    private final Amiga1200 amiga;
    private final AmigaMemoryMap mem = new AmigaMemoryMap();
    private byte[] fastRam = new byte[0];
    private int fastBase = 0;
    private boolean fastConfigured = true;
    private boolean overlay = true;
    private boolean diagDone = false;
    private final AmigaRTC rtc;
    private final HardfileImage[] hardfiles = new HardfileImage[MAX_HARDFILES];
    private final HardDriveActivity[] hardDriveActivity = {
        new HardDriveActivity(0), new HardDriveActivity(1)
    };

    HardDriveActivity getHardDriveActivity(int unit) {
        return hardfiles[unit] == null ? null : hardDriveActivity[unit];
    }

    void pulseHardDrive(int unit) {
        if (hardfiles[unit] != null) hardDriveActivity[unit].pulse();
    }

    void finishHardDriveFrame() {
        for (HardDriveActivity drive : hardDriveActivity) drive.frame();
    }

    private final GayleIde ide = new GayleIde(this);

    void ideInterrupt() {
        amiga.getChipset().requestInterrupt(Agnus.INT_PORTS);
    }

    void tickIde() {
        ide.tick();
    }

    public Gary(Amiga1200 amiga) {
        super("Amiga 500 Gary", ADDRESS_SPACE);
        this.amiga = amiga;
        rtc = new AmigaRTC(true);
    }

    public void configureRam(int chip, int slow, int fast) {
        mem.setChipSize(align64K(Math.max(CHIP_RAM[MIN_CHIP_RAM], chip)));
        mem.setSlowSize(align64K(Math.max(0, slow)));
        fastRam = new byte[alignFastRam(fast)];
        resetFastAutoconfig();
    }

    public void setKickstart(byte[] rom) {
        mem.loadKickstart(rom);
    }

    public HardfileImage[] getHardfiles() {
        return hardfiles;
    }

    public void mountHardfile(int slot, HardfileImage img) {
        if (slot < 0 || slot >= MAX_HARDFILES)
            throw new IllegalArgumentException("Invalid IDE unit");
        for (int i = 0; i < hardfiles.length; i++) {
            if (i != slot
                    && hardfiles[i] != null
                    && hardfiles[i].getPath().equalsIgnoreCase(img.getPath())) {
                img.close();
                throw new IllegalArgumentException("This HDF is already mounted");
            }
        }
        if (hardfiles[slot] != null) hardfiles[slot].close();
        hardfiles[slot] = img;
        img.setIdeUnit(slot);
        hardDriveActivity[slot].clear();
        amiga.driveIndicatorsChanged();
        ide.reset();
        System.out.printf("[GARY] HD%d mounted: %s%n", slot, img);
    }

    public void unmountHardfile(int slot) {
        if (slot < 0 || slot >= MAX_HARDFILES) return;
        if (hardfiles[slot] != null) {
            System.out.printf("[GARY] HD%d unmounted: %s%n", slot, hardfiles[slot].getFileName());
            hardfiles[slot].close();
            hardfiles[slot] = null;
            hardDriveActivity[slot].clear();
            amiga.driveIndicatorsChanged();
            ide.reset();
        }
    }

    public boolean isOverlay() {
        return overlay;
    }

    boolean isCpuChipRamAddress(int address) {
        int addr = address & 0x00FFFFFF;
        int firstChipAddress = overlay ? 0x00080000 : 0;
        return addr >= firstChipAddress && addr < mem.chipSize();
    }

    public byte[] getChipRam() {
        return mem.chipRam();
    }

    public byte[] getBootRom() {
        return mem.bootRom();
    }

    public int getChipRamSize() {
        return mem.chipSize();
    }

    /**
     * Custom-chip DMA bypasses Gary's CPU-visible overlay and always targets physical chip RAM. The
     * mask intentionally mirrors the configured chip-RAM bank size, as Agnus does in hardware.
     */
    int readChipDmaWord(int addr) {
        int mask = mem.chipSize() - 1;
        int index = (addr & 0x001FFFFE) & mask;
        byte[] ram = mem.chipRam();
        return ((ram[index] & 0xFF) << 8) | (ram[(index + 1) & mask] & 0xFF);
    }

    void writeChipDmaWord(int addr, int value) {
        int mask = mem.chipSize() - 1;
        int index = (addr & 0x001FFFFE) & mask;
        if (DEBUG_DMA_WRITE_WATCH_START >= 0
                && DEBUG_DMA_WRITE_WATCH_END >= 0
                && index >= DEBUG_DMA_WRITE_WATCH_START
                && index <= DEBUG_DMA_WRITE_WATCH_END) {
            System.out.printf("[DMA-W] dst=$%06x value=$%04x%n", index, value & 0xFFFF);
        }
        byte[] ram = mem.chipRam();
        ram[index] = (byte) (value >>> 8);
        ram[(index + 1) & mask] = (byte) value;
    }

    public int getSlowRamSize() {
        return mem.slowSize();
    }

    public int getFastRamSize() {
        return fastRam.length;
    }

    public int getFastRamBase() {
        return fastConfigured ? fastBase : 0;
    }

    public void setOverlay(boolean ov) {
        if (this.overlay != ov) {
            this.overlay = ov;
            mem.setOverlay(ov);
            diagDone = true;
        }
    }

    @Override
    public void reset() {
        overlay = true;
        diagDone = false;
        resetFastAutoconfig();
        mem.setOverlay(true);
        rtc.reset();
        ide.reset();
        for (HardDriveActivity drive : hardDriveActivity) drive.clear();
    }

    private static boolean isCIA(int addr) {
        int bank = (addr >>> 20) & 0xF;
        return bank == 0xA || bank == 0xB;
    }

    private static boolean isChipRegs(int addr) {
        return (addr & 0xFFF000) == 0xDFF000;
    }

    private static boolean isFastAutoconfig(int addr) {
        return (addr & FAST_AUTOCONFIG_MASK) == FAST_AUTOCONFIG_BANK;
    }

    private static int align64K(int bytes) {
        return Math.max(0, bytes) & ~0xFFFF;
    }

    private static int alignFastRam(int bytes) {
        int aligned = align64K(Math.min(Math.max(0, bytes), FAST_RAM[FAST_RAM.length - 1]));
        if (aligned == 0) {
            return 0;
        }
        int pages = aligned >>> 16;
        int power = 1;
        while (power < pages) {
            power <<= 1;
        }
        if (power > 128) {
            power = 128;
        }
        return power << 16;
    }

    private void resetFastAutoconfig() {
        fastBase = 0;
        fastConfigured = fastRam.length == 0;
    }

    private boolean isFastRam(int addr) {
        return fastConfigured
                && fastBase != 0
                && fastRam.length > 0
                && addr >= fastBase
                && addr < fastBase + fastRam.length
                && addr < 0xA00000;
    }

    private static int encNibble(int value) {
        return (~((value & 0x0F) << 4) | 0x0F) & 0xFF;
    }

    private int fastSizeBits() {
        switch (fastRam.length >>> 16) {
            case 1:
                return 1;
            case 2:
                return 2;
            case 4:
                return 3;
            case 8:
                return 4;
            case 16:
                return 5;
            case 32:
                return 6;
            case 64:
                return 7;
            case 128:
                return 0;
            default:
                return 1;
        }
    }

    private int readFastAutoconfigByte(int addr) {
        if (fastRam.length == 0 || fastConfigured) {
            return 0xFF;
        }
        int off = addr & 0xFFFF;
        if ((off & 1) != 0) {
            return 0xFF;
        }
        switch (off) {
            case 0x00:
            case 0x02:
                {
                    int res = 0xE0 | fastSizeBits();
                    return off == 0 ? (res & 0xF0) : ((res << 4) & 0xF0);
                }
            case 0x04:
                return encNibble(5);
            case 0x06:
                return encNibble(1);
            case 0x08:
            case 0x0A:
                return encNibble(0);
            case 0x0C:
            case 0x0E:
                return encNibble(0);
            case 0x10:
                return encNibble(0);
            case 0x12:
                return encNibble(2);
            case 0x14:
                return encNibble(0x0D);
            case 0x16:
                return encNibble(0x0B);
            case 0x18:
            case 0x1A:
            case 0x1C:
            case 0x1E:
            case 0x20:
            case 0x22:
            case 0x24:
                return encNibble(0);
            case 0x26:
                return encNibble(1);
            case 0x28:
            case 0x2A:
            case 0x2C:
            case 0x2E:
                return encNibble(0);
            case 0x40:
            case 0x42:
                return 0x00;
            default:
                return 0xFF;
        }
    }

    private void writeFastAutoconfigByte(int addr, int val) {
        if (fastRam.length == 0 || fastConfigured) {
            return;
        }
        int off = addr & 0xFFFF;
        val &= 0xFF;
        switch (off) {
            case 0x48:
                fastBase = (val & 0xF0) << 16;
                fastConfigured = true;
                break;
            case 0x4A:
                fastBase |= (val & 0xF0) << 12;
                break;
            case 0x4C:
                fastBase = 0;
                fastConfigured = true;
                break;
        }
    }

    private void writeFastAutoconfigWord(int addr, int val) {
        if (fastRam.length == 0 || fastConfigured) {
            return;
        }
        switch (addr & 0xFFFF) {
            case 0x48:
                fastBase = (((val >>> 8) & 0xFF) << 16);
                fastConfigured = true;
                break;
            case 0x4C:
                fastBase = 0;
                fastConfigured = true;
                break;
            default:
                writeFastAutoconfigByte(addr, (val >>> 8) & 0xFF);
                writeFastAutoconfigByte(addr + 1, val & 0xFF);
                break;
        }
    }

    public int readWord(int addr) {
        addr &= 0xFFFFFE;
        if (GayleIde.mapped(addr)) return ide.readWord(addr);
        if (isFastAutoconfig(addr)) {
            return (readFastAutoconfigByte(addr) << 8) | readFastAutoconfigByte(addr + 1);
        }
        if (isFastRam(addr)) {
            int off = addr - fastBase;
            return ((fastRam[off] & 0xFF) << 8) | (fastRam[off + 1] & 0xFF);
        }
        if (isChipRegs(addr)) {
            return amiga.getChipset().readWord(addr);
        }
        if (isCIA(addr)) {
            return amiga.readCIAWord(addr);
        }
        if (AmigaRTC.isRtcAddress(addr)) {
            return rtc.readWord(addr);
        }
        return ((mem.readByte(addr) & 0xFF) << 8) | (mem.readByte((addr + 1) & 0xFFFFFF) & 0xFF);
    }

    public void writeWord(int addr, int val) {
        addr &= 0xFFFFFE;
        val &= 0xFFFF;
        if (GayleIde.mapped(addr)) {
            ide.writeWord(addr, val);
            return;
        }
        if (isFastAutoconfig(addr)) {
            writeFastAutoconfigWord(addr, val);
            return;
        }
        if (isFastRam(addr)) {
            int off = addr - fastBase;
            fastRam[off] = (byte) (val >>> 8);
            fastRam[off + 1] = (byte) val;
            return;
        }
        if (isChipRegs(addr)) {
            amiga.getChipset().writeWord(addr, val);
            return;
        }
        if (isCIA(addr)) {
            amiga.writeCIAWord(addr, val);
            return;
        }
        if (AmigaRTC.isRtcAddress(addr)) {
            rtc.writeWord(addr, val);
            return;
        }
        mem.writeByte(addr, (val >>> 8) & 0xFF);
        mem.writeByte((addr + 1) & 0xFFFFFF, val & 0xFF);
    }

    public void tickRtc(long cycles) {
        rtc.tick(cycles);
        ide.tick();
    }

    public AmigaRTC getRtc() {
        return rtc;
    }

    public int readLong(int addr) {
        addr &= 0xFFFFFE;
        if (isFastRam(addr) && isFastRam(addr + 2)) {
            int off = addr - fastBase;
            return ((fastRam[off] & 0xFF) << 24)
                    | ((fastRam[off + 1] & 0xFF) << 16)
                    | ((fastRam[off + 2] & 0xFF) << 8)
                    | (fastRam[off + 3] & 0xFF);
        }
        return (readWord(addr) << 16) | (readWord(addr + 2) & 0xFFFF);
    }

    public void writeLong(int addr, int val) {
        if ((addr & 0xFFFFFF) == 0xF40000) {
            amiga.handleHdfNative(val);
            return;
        }
        addr &= 0xFFFFFE;
        if (isFastRam(addr) && isFastRam(addr + 2)) {
            int off = addr - fastBase;
            fastRam[off] = (byte) (val >>> 24);
            fastRam[off + 1] = (byte) (val >>> 16);
            fastRam[off + 2] = (byte) (val >>> 8);
            fastRam[off + 3] = (byte) val;
            return;
        }
        writeWord(addr, (val >>> 16) & 0xFFFF);
        writeWord(addr + 2, val & 0xFFFF);
    }

    @Override
    public int readByte(int addr) {
        addr &= 0xFFFFFF;
        if (GayleIde.mapped(addr)) return ide.readByte(addr);
        if (isFastAutoconfig(addr)) {
            return readFastAutoconfigByte(addr);
        }
        if (isFastRam(addr)) {
            return fastRam[addr - fastBase] & 0xFF;
        }
        if (isChipRegs(addr)) {
            return amiga.getChipset().readByte(addr);
        }
        if (isCIA(addr)) {
            return amiga.readCIA(addr);
        }
        if (AmigaRTC.isRtcAddress(addr)) {
            return rtc.readByte(addr);
        }
        return mem.readByte(addr);
    }

    @Override
    public int writeByte(int addr, int val) {
        addr &= 0xFFFFFF;
        val &= 0xFF;
        if (GayleIde.mapped(addr)) {
            ide.writeByte(addr, val);
            return val;
        }
        if (isFastAutoconfig(addr)) {
            writeFastAutoconfigByte(addr, val);
            return val;
        }
        if (isFastRam(addr)) {
            fastRam[addr - fastBase] = (byte) val;
            return val;
        }
        if (isChipRegs(addr)) {
            amiga.getChipset().writeByte(addr, val);
            return val;
        }
        if (isCIA(addr)) {
            amiga.writeCIA(addr, val);
            return val;
        }
        if (AmigaRTC.isRtcAddress(addr)) {
            rtc.writeByte(addr, val);
            return val;
        }
        mem.writeByte(addr, val);
        return val;
    }
}
