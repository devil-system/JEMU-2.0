/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Gary hardware component for Amiga.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import jemu.core.device.memory.Memory;

public final class Gary extends Memory implements jemu.core.device.VideoBusActivity.Source {
    private final transient jemu.core.device.VideoBusActivity boardDma =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return boardDma;
    }

    private static final int DEBUG_DMA_WRITE_WATCH_START =
            Integer.getInteger("jemu.amiga500.dmaWriteWatchStart", -1);
    private static final int DEBUG_DMA_WRITE_WATCH_END =
            Integer.getInteger("jemu.amiga500.dmaWriteWatchEnd", -1);

    public static final int ADDRESS_SPACE = 0x1000000;
    private static final int FAST_AUTOCONFIG_BANK = 0xE80000;
    private static final int FAST_AUTOCONFIG_MASK = 0xFF0000;
    private static final int HDF_AUTOCONFIG_SIZE = 0x10000;
    private static final int HDF_DIAGAREA = 0x2000;
    private static final int HDF_DIAGPOINT = 0x01E0;
    private static final int HDF_BOOTPOINT = 0x01F0;

    public static final int MAX_CHIP_RAM = 7;
    public static final int MAX_SLOW_RAM = 7;
    public static final int MAX_FAST_RAM = 4; // Existing model default remains 8 MiB.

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

    public static final int[] FAST_RAM = {
        0,
        1024 * 1024,
        2048 * 1024,
        4096 * 1024,
        8192 * 1024,
        16384 * 1024,
        32768 * 1024,
        65536 * 1024
    };

    private static final int MAX_HARDFILES = 2;

    private final AmigaMachine amiga;
    private final AmigaMemoryMap mem = new AmigaMemoryMap();
    private byte[] fastRam = new byte[0];
    private int fastBase = 0;
    private boolean fastConfigured = true;
    private boolean overlay = true;
    private boolean diagDone = false;
    private boolean extendedChipRegistered;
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

    final HardDriveSound hardDriveSound = new HardDriveSound();

    void hardDriveAccess(int unit, long lba, int sectors) {
        HardfileImage disk = hardfiles[unit];
        if (disk == null) return;
        pulseHardDrive(unit);
        hardDriveSound.access(unit, lba, sectors, disk.getHeads() * disk.getSectorsPerTrack());
    }

    void finishHardDriveFrame() {
        for (HardDriveActivity drive : hardDriveActivity) drive.frame();
        hardDriveSound.frame(
                hardfiles[0] != null,
                hardfiles[1] != null,
                amiga.getAmigaModel() == AmigaModel.A500);
    }

    private final GayleIde ide = new GayleIde(this);
    // A 68000 MOVE.L is issued by the CPU core as two ordered 16-bit writes.
    // Keep the first half of the native HDF trap until its low word arrives.
    private int hdfNativeHigh;
    private boolean hdfNativeHighPending;
    /*
     * KS 1.3 does not scan arbitrary expansion ROM address space for
     * residents.  A500 hardfiles therefore need a proper Zorro-II card:
     * AutoConfig assigns this 64 KiB board an address, then its DiagArea
     * inserts the HDF device residents into Exec's ResModules list.
     */
    private final byte[] hdfAutoconfig = new byte[0x100];
    private final byte[] hdfExpansionRom = new byte[HDF_AUTOCONFIG_SIZE];
    private int hdfAutoconfigBase;
    private boolean hdfAutoconfigConfigured;
    private int hdfAutoconfigReads;
    private int hdfAutoconfigWrites;

    void ideInterrupt() {
        amiga.getChipset().requestInterrupt(Agnus.INT_PORTS);
    }

    void tickIde() {
        ide.tick();
    }

    public Gary(AmigaMachine amiga) {
        super("Amiga 500 Gary", ADDRESS_SPACE);
        this.amiga = amiga;
        rtc = new AmigaRTC(true);
    }

    public void configureRam(int chip, int slow, int fast) {
        mem.setChipSize(align64K(Math.max(CHIP_RAM[MIN_CHIP_RAM], chip)));
        mem.setSlowSize(align64K(Math.max(0, slow)));
        fastRam =
                new byte
                        [alignFastRam(
                                mem.chipSize() > 0x200000
                                        ? 0
                                        : amiga.getAmigaModel().hasAga()
                                                ? fast
                                                : Math.min(fast, 8 * 1024 * 1024))];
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
        hardDriveSound.reset(slot);
        amiga.driveIndicatorsChanged();
        ide.reset();
        resetHdfAutoconfig();
        System.out.printf("[GARY] HD%d mounted: %s%n", slot, img);
    }

    public void unmountHardfile(int slot) {
        if (slot < 0 || slot >= MAX_HARDFILES) return;
        if (hardfiles[slot] != null) {
            System.out.printf("[GARY] HD%d unmounted: %s%n", slot, hardfiles[slot].getFileName());
            hardfiles[slot].close();
            hardfiles[slot] = null;
            hardDriveActivity[slot].clear();
            hardDriveSound.reset(slot);
            amiga.driveIndicatorsChanged();
            ide.reset();
            resetHdfAutoconfig();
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
        boardDma.transfer(1);
        int mask = mem.chipSize() - 1;
        int index = (addr & 0x007FFFFE) & mask;
        byte[] ram = mem.chipRam();
        return ((ram[index] & 0xFF) << 8) | (ram[(index + 1) & mask] & 0xFF);
    }

    void writeChipDmaWord(int addr, int value) {
        boardDma.transfer(-1);
        int mask = mem.chipSize() - 1;
        int index = (addr & 0x007FFFFE) & mask;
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

    int getChipDmaAddressMask() {
        return (mem.chipSize() - 1) & 0x007FFFFE;
    }

    /**
     * Extend Exec's initial CHIP pool at expansion discovery, as UAE does. The real chipset stops
     * at 2 MB; mapped RAM alone is invisible to Exec. Validate the complete free list before
     * changing any guest structure.
     */
    private void registerExtendedChipRam() {
        if (extendedChipRegistered || overlay || mem.chipSize() <= 0x200000) return;
        byte[] ram = mem.chipRam();
        int size = mem.chipSize(), exec = chipLong(ram, 4);
        if (!chipRange(exec, 400, size)) return;
        int header = chipLong(ram, exec + 322);
        for (int guard = 0; guard < 64 && chipRange(header, 32, size); guard++) {
            int successor = chipLong(ram, header);
            if (successor == 0) return;
            int lower = chipLong(ram, header + 20), upper = chipLong(ram, header + 24);
            int attrs = ((ram[header + 14] & 255) << 8) | (ram[header + 15] & 255);
            if ((lower & ~0xffff) == 0 && (attrs & 0x8002) == 2) {
                if (upper == size) {
                    extendedChipRegistered = true;
                    return;
                }
                if (upper != 0x200000) return;
                int first = chipLong(ram, header + 16), last = 0, chunk = first, total = 0;
                for (int n = 0; chunk != 0; n++) {
                    if (n >= 65536 || !chipRange(chunk, 8, upper) || chunk < lower || chunk <= last)
                        return;
                    int bytes = chipLong(ram, chunk + 4), next = chipLong(ram, chunk);
                    if (bytes < 8
                            || bytes > upper - chunk
                            || (bytes & 7) != 0
                            || next != 0 && next < chunk + bytes) return;
                    total += bytes;
                    last = chunk;
                    chunk = next;
                }
                if (total != chipLong(ram, header + 28)) return;
                int added = size - upper;
                if (last != 0 && last + chipLong(ram, last + 4) == upper)
                    chipPutLong(ram, last + 4, size - last);
                else {
                    chipPutLong(ram, upper, 0);
                    chipPutLong(ram, upper + 4, added);
                    chipPutLong(ram, last == 0 ? header + 16 : last, upper);
                }
                chipPutLong(ram, header + 24, size);
                chipPutLong(ram, header + 28, total + added);
                extendedChipRegistered = true;
                return;
            }
            header = successor;
        }
    }

    private static boolean chipRange(int address, int bytes, int size) {
        return address >= 0 && (address & 1) == 0 && address <= size - bytes;
    }

    private static int chipLong(byte[] b, int at) {
        return (b[at] & 255) << 24
                | (b[at + 1] & 255) << 16
                | (b[at + 2] & 255) << 8
                | b[at + 3] & 255;
    }

    private static void chipPutLong(byte[] b, int at, int v) {
        b[at] = (byte) (v >>> 24);
        b[at + 1] = (byte) (v >>> 16);
        b[at + 2] = (byte) (v >>> 8);
        b[at + 3] = (byte) v;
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
        AmigaHostDirectory.get(amiga).reset();
        overlay = true;
        diagDone = false;
        extendedChipRegistered = false;
        resetFastAutoconfig();
        resetHdfAutoconfig();
        mem.setOverlay(true);
        rtc.reset();
        ide.reset();
        hdfNativeHighPending = false;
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

    private boolean hasZorroHardfileCard() {
        // The synthetic expansion card models the A500-side controller.  The
        // A600/A1200 use their existing Gayle IDE path instead.
        return amiga.getAmigaModel() == AmigaModel.A500
                && (hardfiles[0] != null || hardfiles[1] != null);
    }

    private boolean isHdfAutoconfig(int addr) {
        return hasZorroHardfileCard() && !hdfAutoconfigConfigured && isFastAutoconfig(addr);
    }

    private boolean isHdfExpansionRom(int addr) {
        return hasZorroHardfileCard()
                && hdfAutoconfigConfigured
                && hdfAutoconfigBase != 0
                && addr >= hdfAutoconfigBase
                && addr < hdfAutoconfigBase + HDF_AUTOCONFIG_SIZE;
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
        if (power > 1024) {
            power = 1024;
        }
        return power << 16;
    }

    private void resetFastAutoconfig() {
        fastBase = 0;
        fastConfigured = fastRam.length == 0;
    }

    private void resetHdfAutoconfig() {
        hdfAutoconfigBase = 0;
        hdfAutoconfigConfigured = false;
        hdfAutoconfigReads = 0;
        hdfAutoconfigWrites = 0;
        java.util.Arrays.fill(hdfAutoconfig, (byte) 0xFF);
        java.util.Arrays.fill(hdfExpansionRom, (byte) 0xFF);
        if (!hasZorroHardfileCard()) {
            return;
        }

        // This is the same nibbled AutoConfig bus format used by real Zorro
        // II cards (and WinUAE's expamem_write()).  $d1 is Zorro II ($c0),
        // 64 KiB ($01), with a valid diagnostic ROM vector ($10).
        putHdfAutoconfig(0x00, 0xD1);
        putHdfAutoconfig(0x04, 0x52);
        putHdfAutoconfig(0x08, 0x40); // ERFF_NOSHUTUP, like WinUAE's FS board
        putHdfAutoconfig(0x10, 0x4A);
        putHdfAutoconfig(0x14, 0x45);
        putHdfAutoconfig(0x18, 0x00);
        putHdfAutoconfig(0x1C, 0x00);
        putHdfAutoconfig(0x20, 0x00);
        putHdfAutoconfig(0x24, 0x01);
        putHdfAutoconfig(0x28, 0x20);
        putHdfAutoconfig(0x2C, 0x00);
        putHdfAutoconfig(0x40, 0x00);

        int d = HDF_DIAGAREA;
        putRomWord(d, 0x9000); // da_Config, da_Flags
        putRomWord(d + 2, 0x0240); // includes complete BootPoint and DOS name
        putRomWord(d + 4, HDF_DIAGPOINT);
        putRomWord(d + 6, HDF_BOOTPOINT);
        putRomWord(d + 8, 0x000E); // board name offset
        hdfExpansionRom[d + 14] = 'J';
        hdfExpansionRom[d + 15] = 'E';
        hdfExpansionRom[d + 16] = 'M';
        hdfExpansionRom[d + 17] = 'U';
        hdfExpansionRom[d + 18] = 0;
        putRomWord(d + 10, 0);
        putRomWord(d + 12, 0);

        // DiagEntry: MOVE.L #$00020001,$00f40000 / RTS.  The native handler
        // safely adds uaehf.device and scsi.device to Exec's resident list.
        int entry = d + HDF_DIAGPOINT;
        putRomWord(entry, 0x23FC);
        putRomLong(entry + 2, 0x00020001);
        putRomLong(entry + 6, 0x00F40000);
        putRomWord(entry + 10, 0x4E75);
        // BootEntry used by expansion.library after all ConfigTime
        // diagnostics.  Initializing the dos.library resident is what makes
        // DOS consume the MountList containing our RDB BootNodes on KS 1.3.
        int boot = d + HDF_BOOTPOINT;
        int dosName = d + 0x0220;
        putRomWord(boot, 0x23FC); // native BootPoint marker
        putRomLong(boot + 2, 0x00020003);
        putRomLong(boot + 6, 0x00F40000);
        putRomWord(boot + 10, 0x43FA); // lea dosName(pc),a1
        putRomWord(boot + 12, dosName - (boot + 12)); // PC is extension-word address
        putRomWord(boot + 14, 0x4EAE); // jsr -96(a6), FindResident
        putRomWord(boot + 16, 0xFFA0);
        putRomWord(boot + 18, 0x2040); // move.l d0,a0
        putRomWord(boot + 20, 0x2028); // move.l 22(a0),d0
        putRomWord(boot + 22, 0x0016);
        putRomWord(boot + 24, 0x2040); // move.l d0,a0
        putRomWord(boot + 26, 0x4E90); // jsr (a0)
        putRomWord(boot + 28, 0x4E75); // rts
        putRomString(dosName, "dos.library");
    }

    private void putHdfAutoconfig(int addr, int value) {
        int off = addr & 0xFF;
        boolean direct = off == 0 || off == 2 || off == 0x40 || off == 0x42;
        int hi = value & 0xF0;
        int lo = (value & 0x0F) << 4;
        hdfAutoconfig[off] = (byte) (direct ? hi : ~hi);
        hdfAutoconfig[(off + 2) & 0xFF] = (byte) (direct ? lo : ~lo);
    }

    private void putRomWord(int off, int value) {
        hdfExpansionRom[off] = (byte) (value >>> 8);
        hdfExpansionRom[off + 1] = (byte) value;
    }

    private void putRomLong(int off, int value) {
        putRomWord(off, value >>> 16);
        putRomWord(off + 2, value);
    }

    private void putRomString(int off, String value) {
        for (int i = 0; i < value.length(); i++) {
            hdfExpansionRom[off + i] = (byte) value.charAt(i);
        }
        hdfExpansionRom[off + value.length()] = 0;
    }

    private int readHdfAutoconfigByte(int addr) {
        hdfAutoconfigReads++;
        return hdfAutoconfig[addr & 0xFF] & 0xFF;
    }

    private void writeHdfAutoconfigByte(int addr, int val) {
        hdfAutoconfigWrites++;
        int off = addr & 0xFFFF;
        if (off == 0x48) {
            // Unlike the read-side nibble encoding, AutoConfig writes carry
            // the complete Zorro-II high address byte (for example $e9 ->
            // board base $e90000).
            hdfAutoconfigBase = (val & 0xFF) << 16;
            hdfAutoconfigConfigured = true;
        } else if (off == 0x4C) {
            hdfAutoconfigBase = 0;
            hdfAutoconfigConfigured = true;
        }
    }

    String getHdfAutoconfigDebugState() {
        return String.format(
                "Z2-HDF present=%s configured=%s base=$%06x reads=%d writes=%d",
                hasZorroHardfileCard(),
                hdfAutoconfigConfigured,
                hdfAutoconfigBase,
                hdfAutoconfigReads,
                hdfAutoconfigWrites);
    }

    private boolean isFastRam(int addr) {
        return fastConfigured
                && fastBase != 0
                && fastRam.length > 0
                && addr >= fastBase
                && addr < fastBase + fastRam.length
                && (fastRam.length > 8 * 1024 * 1024 || addr < 0xA00000);
    }

    private static int encNibble(int value) {
        return (~((value & 0x0F) << 4) | 0x0F) & 0xFF;
    }

    private int fastSizeBits() {
        if (fastRam.length > 8 * 1024 * 1024) {
            return Integer.numberOfTrailingZeros(fastRam.length) - 24;
        }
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
        registerExtendedChipRam();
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
                    int res = (fastRam.length > 8 * 1024 * 1024 ? 0xA0 : 0xE0) | fastSizeBits();
                    return off == 0 ? (res & 0xF0) : ((res << 4) & 0xF0);
                }
            case 0x04:
                return encNibble(5);
            case 0x06:
                return encNibble(1);
            case 0x08:
                return encNibble(fastRam.length > 8 * 1024 * 1024 ? 0xB : 0);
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
            case 0x44:
                if (fastRam.length > 8 * 1024 * 1024) {
                    fastBase = (val & 0xFFFF) << 16;
                    fastConfigured = true;
                }
                break;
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
        if (fastRam.length > 8 * 1024 * 1024 && isFastRam(addr) && isFastRam(addr + 1)) {
            int off = addr - fastBase;
            return ((fastRam[off] & 255) << 8) | (fastRam[off + 1] & 255);
        }
        addr &= 0xFFFFFE;
        if (GayleIde.mapped(addr)) return ide.readWord(addr);
        if (isHdfAutoconfig(addr)) {
            return (readHdfAutoconfigByte(addr) << 8) | readHdfAutoconfigByte(addr + 1);
        }
        if (isFastAutoconfig(addr)) {
            return (readFastAutoconfigByte(addr) << 8) | readFastAutoconfigByte(addr + 1);
        }
        if (isHdfExpansionRom(addr)) {
            int off = addr - hdfAutoconfigBase;
            return ((hdfExpansionRom[off] & 0xFF) << 8) | (hdfExpansionRom[off + 1] & 0xFF);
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
        if (fastRam.length > 8 * 1024 * 1024 && isFastRam(addr) && isFastRam(addr + 1)) {
            int off = addr - fastBase;
            fastRam[off] = (byte) (val >>> 8);
            fastRam[off + 1] = (byte) val;
            return;
        }
        addr &= 0xFFFFFE;
        val &= 0xFFFF;
        // The resident uaehf/scsi device uses MOVE.L #command,$F40000 to
        // cross from its 68k vector into the Java HDF implementation.  CPU
        // write32 deliberately decomposes this into writeWord($F40000) and
        // writeWord($F40002), so intercepting writeLong alone left KS 1.3
        // hard disks entirely inert.
        if (addr == 0xF40000) {
            hdfNativeHigh = val;
            hdfNativeHighPending = true;
            return;
        }
        if (addr == 0xF40002 && hdfNativeHighPending) {
            hdfNativeHighPending = false;
            amiga.handleHdfNative((hdfNativeHigh << 16) | val);
            return;
        }
        if (GayleIde.mapped(addr)) {
            ide.writeWord(addr, val);
            return;
        }
        if (isHdfAutoconfig(addr)) {
            writeHdfAutoconfigByte(addr, val >>> 8);
            writeHdfAutoconfigByte(addr + 1, val);
            return;
        }
        if (isFastAutoconfig(addr)) {
            writeFastAutoconfigWord(addr, val);
            return;
        }
        if (isHdfExpansionRom(addr)) {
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
        if (fastRam.length > 8 * 1024 * 1024 && isFastRam(addr) && isFastRam(addr + 3)) {
            int off = addr - fastBase;
            return ((fastRam[off] & 255) << 24)
                    | ((fastRam[off + 1] & 255) << 16)
                    | ((fastRam[off + 2] & 255) << 8)
                    | (fastRam[off + 3] & 255);
        }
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
        if (fastRam.length > 8 * 1024 * 1024 && isFastRam(addr) && isFastRam(addr + 3)) {
            int off = addr - fastBase;
            fastRam[off] = (byte) (val >>> 24);
            fastRam[off + 1] = (byte) (val >>> 16);
            fastRam[off + 2] = (byte) (val >>> 8);
            fastRam[off + 3] = (byte) val;
            return;
        }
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
        if (fastRam.length > 8 * 1024 * 1024 && isFastRam(addr))
            return fastRam[addr - fastBase] & 255;
        addr &= 0xFFFFFF;
        if (GayleIde.mapped(addr)) return ide.readByte(addr);
        if (isHdfAutoconfig(addr)) {
            return readHdfAutoconfigByte(addr);
        }
        if (isFastAutoconfig(addr)) {
            return readFastAutoconfigByte(addr);
        }
        if (isHdfExpansionRom(addr)) {
            return hdfExpansionRom[addr - hdfAutoconfigBase] & 0xFF;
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
        if (fastRam.length > 8 * 1024 * 1024 && isFastRam(addr)) {
            fastRam[addr - fastBase] = (byte) val;
            return val & 255;
        }
        addr &= 0xFFFFFF;
        val &= 0xFF;
        if (GayleIde.mapped(addr)) {
            ide.writeByte(addr, val);
            return val;
        }
        if (isHdfAutoconfig(addr)) {
            writeHdfAutoconfigByte(addr, val);
            return val;
        }
        if (isFastAutoconfig(addr)) {
            writeFastAutoconfigByte(addr, val);
            return val;
        }
        if (isHdfExpansionRom(addr)) {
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
