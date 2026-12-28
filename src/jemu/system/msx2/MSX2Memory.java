/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MSX2 Memory system with slot architecture, RAM mapper, and disk BIOS hooks.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

import jemu.core.device.memory.*;
import jemu.core.device.storage.floppy.WD2793;

/**
 * MSX2 Memory system with slot architecture, RAM mapper, and disk BIOS hooks.
 *
 * <p>Slot layout: Slot 0-0: Main BIOS (32KB, pages 0-3) Slot 1-0: Cartridge slot 1 Slot 2-0:
 * Cartridge slot 2 Slot 3-0: (unused / expansion) Slot 3-1: Extended BIOS (pages 0-1) + Disk ROM
 * (pages 2-3) Slot 3-2: RAM (memory-mapped) Slot 3-3: (unused)
 *
 * <p>Disk BIOS patching: The disk ROM jump table entries are patched with ED FE nn / C9 sequences.
 * When the Z80 encounters ED FE, it triggers a CPU extension hook that performs the disk operation
 * at high level using the WD2793's LBA API.
 */
public class MSX2Memory extends DynamicMemory {

    protected static final int PAGE_SIZE = 0x2000; // 8KB
    protected static final int PAGE_16K = 0x4000;

    public static final int TYPE_64K = 64;
    public static final int TYPE_128K = 128;
    public static final int TYPE_256K = 256;
    public static final int TYPE_512K = 512;
    public static final int TYPE_1024K = 1024;
    public static final int TYPE_2048K = 2048;
    public static final int TYPE_4096K = 4096;
    public static final int DEFAULT_RAM_SIZE = TYPE_512K;

    // Slot memory: [primarySlot][secondarySlot][8KB page index] -> 8KB array
    public byte[][][][] slotMem = new byte[4][4][8][];
    public byte[] NOT_CONNECTED;

    // Currently active memory pages
    protected byte[][] activeRead = new byte[8][];
    protected boolean[] enWrite = new boolean[4]; // per 16KB page

    // Slot selection state
    protected int[] psl = new int[4]; // primary slot per 16KB page
    protected int[] ssl = new int[4]; // secondary slot per 16KB page
    public int pslReg = 0;
    public int[] sslReg = new int[4];
    protected boolean[] isExpanded = {false, false, false, true};

    // RAM mapper
    protected byte[][] ramPages8k;
    protected int[] ramMapper = new int[4];
    protected int ramMask;
    protected int ramPages16k;
    protected int ramSizeKB;

    // Cartridges
    protected MSXCartridge[] cartridges = new MSXCartridge[2];
    protected boolean[] cartridgePresent = new boolean[2];

    // FDC
    protected WD2793 fdc = null;
    protected boolean hasDiskROM = false;
    protected int diskSubslot = 1;
    protected int fdcSide = 0, fdcDrive = 0;
    protected boolean fdcMotor = false;

    // CPU extension hooks for disk BIOS
    public static final int EXT_DISKIO = 0xE4; // 228: DSKIO - sector read/write
    public static final int EXT_DSKCHG = 0xE5; // 229: DSKCHG - disk change check
    public static final int EXT_GETDPB = 0xE6; // 230: GETDPB - get disk params
    public static final int EXT_CHOICE = 0xE0; // 224: CHOICE - format choice string
    public static final int EXT_DSKFMT = 0xE8; // 232: DSKFMT - format disk
    public static final int EXT_MTOFF = 0xEA; // 234: MTOFF - motor off

    // Reference
    protected MSX2 msx;
    protected boolean debug = false;

    // Mapper type constants (for cartridges)
    public static final int MAP_GEN8 = 0, MAP_GEN16 = 1, MAP_KONAMI5 = 2;
    public static final int MAP_KONAMI4 = 3, MAP_ASCII8 = 4, MAP_ASCII16 = 5;
    public static final int MAP_RTYPE = 6, MAP_CROSSBLAIM = 7, MAP_HARRYFOX = 8;
    public static final int MAP_SUPERSWANGI = 9, MAP_ZEMINA80 = 10;
    public static final int MAP_ZEMINA126 = 11, MAP_DOOLY = 12;
    public static final int MAP_NORMAL = 99;

    // Media type DPB tables for GETDPB
    // Index by media descriptor byte (0xF8-0xFF mapped to 0-7)
    protected static final int[][] MEDIA_TYPE_DPB = {
        // F8: SS 80 9sec (360KB single side)
        {0xF8, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0xC2, 0x00, 0x02, 0x00, 0x00},
        // F9: DS 80 9sec (720KB)
        {0xF9, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0x84, 0x05, 0x03, 0x00, 0x00},
        // FA: SS 80 8sec
        {0xFA, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0xAE, 0x00, 0x02, 0x00, 0x00},
        // FB: DS 80 8sec
        {0xFB, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0x5C, 0x05, 0x03, 0x00, 0x00},
        // FC: SS 40 9sec
        {0xFC, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0x60, 0x00, 0x02, 0x00, 0x00},
        // FD: DS 40 9sec (360KB)
        {0xFD, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0xC0, 0x02, 0x03, 0x00, 0x00},
        // FE: SS 40 8sec
        {0xFE, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0x56, 0x00, 0x02, 0x00, 0x00},
        // FF: DS 40 8sec
        {0xFF, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0xAC, 0x02, 0x03, 0x00, 0x00}
    };

    public MSX2Memory(MSX2 msx) {
        super("MSX2 Memory", 0x10000, 1);
        this.msx = msx;

        NOT_CONNECTED = new byte[PAGE_SIZE];
        java.util.Arrays.fill(NOT_CONNECTED, (byte) 0xFF);

        for (int ps = 0; ps < 4; ps++)
            for (int ss = 0; ss < 4; ss++) {
                slotMem[ps][ss] = new byte[8][];
                for (int page = 0; page < 8; page++) slotMem[ps][ss][page] = NOT_CONNECTED;
            }

        allocateRAM(DEFAULT_RAM_SIZE);

        for (int i = 0; i < 8; i++) activeRead[i] = slotMem[0][0][i];
    }

    // ========================================================================
    // RAM size management
    // ========================================================================

    public void setSize(int sizeKB) {
        sizeKB = validateRAMSize(sizeKB);
        if (sizeKB == ramSizeKB && ramPages8k != null) return;
        System.out.println("RAM: configuring " + sizeKB + "KB");

        byte[][] oldPages = ramPages8k;
        int oldCount = (oldPages != null) ? oldPages.length : 0;

        allocateRAM(sizeKB);

        if (oldPages != null) {
            int copyCount = Math.min(oldCount, ramPages8k.length);
            for (int i = 0; i < copyCount; i++) {
                System.arraycopy(oldPages[i], 0, ramPages8k[i], 0, PAGE_SIZE);
            }
        }

        mapAllRAMPages();
        refreshActivePages();

        System.out.println(
                "RAM: "
                        + ramSizeKB
                        + "KB configured"
                        + " ("
                        + ramPages16k
                        + " pages"
                        + ", mask=0x"
                        + String.format("%02X", ramMask)
                        + ", unusedBits=0x"
                        + String.format("%02X", getRAMUnusedBits())
                        + ")");
    }

    protected int validateRAMSize(int sizeKB) {
        if (sizeKB <= 64) return 64;
        if (sizeKB <= 128) return 128;
        if (sizeKB <= 256) return 256;
        if (sizeKB <= 512) return 512;
        if (sizeKB <= 1024) return 1024;
        if (sizeKB <= 2048) return 2048;
        return 4096;
    }

    protected void allocateRAM(int sizeKB) {
        ramSizeKB = sizeKB;
        ramPages16k = sizeKB / 16;
        ramMask = ramPages16k - 1;
        int totalPages8k = ramPages16k * 2;

        ramPages8k = new byte[totalPages8k][];
        for (int i = 0; i < totalPages8k; i++) {
            ramPages8k[i] = new byte[PAGE_SIZE];
        }

        for (int i = 0; i < 4; i++) ramMapper[i] = i & ramMask;
    }

    protected void mapAllRAMPages() {
        for (int p = 0; p < 4; p++) {
            int physPage = ramMapper[p] & ramMask;
            slotMem[3][2][p * 2] = ramPages8k[physPage * 2];
            slotMem[3][2][p * 2 + 1] = ramPages8k[physPage * 2 + 1];
        }
    }

    protected void mapSingleRAMPage(int slot16k) {
        int physPage = ramMapper[slot16k] & ramMask;
        slotMem[3][2][slot16k * 2] = ramPages8k[physPage * 2];
        slotMem[3][2][slot16k * 2 + 1] = ramPages8k[physPage * 2 + 1];

        if (psl[slot16k] == 3 && ssl[slot16k] == 2) {
            activeRead[slot16k * 2] = slotMem[3][2][slot16k * 2];
            activeRead[slot16k * 2 + 1] = slotMem[3][2][slot16k * 2 + 1];
            enWrite[slot16k] = true;
        }
    }

    protected void refreshActivePages() {
        int saved = pslReg;
        pslReg = -1;
        setPrimarySlots(saved);
    }

    public void setRAMMapperPage(int slot16k, int value) {
        value &= 0xFF;
        int oldPhys = ramMapper[slot16k] & ramMask;
        ramMapper[slot16k] = value;
        int newPhys = value & ramMask;

        if (oldPhys != newPhys) {
            mapSingleRAMPage(slot16k);
        } else if (psl[slot16k] == 3 && ssl[slot16k] == 2) {
            enWrite[slot16k] = true;
        }
    }

    public int getRAMMapperPage(int slot16k) {
        return ramMapper[slot16k] & 0xFF;
    }

    public int getRAMUnusedBits() {
        return (~ramMask) & 0xFF;
    }

    public int getRAMMask() {
        return ramMask;
    }

    public int getRAMSizeKB() {
        return ramSizeKB;
    }

    public int getRAMPageCount() {
        return ramPages16k;
    }

    // ========================================================================
    // Reset
    // ========================================================================

    @Override
    public void reset() {
        for (int i = 0; i < 4; i++) {
            sslReg[i] = 0;
            psl[i] = 0;
            ssl[i] = 0;
            enWrite[i] = false;
        }
        fdcSide = 0;
        fdcDrive = 0;
        fdcMotor = false;

        java.util.Arrays.fill(NOT_CONNECTED, (byte) 0xFF);

        for (int i = 0; i < 4; i++) ramMapper[i] = i & ramMask;
        mapAllRAMPages();

        for (int i = 0; i < 2; i++) if (cartridges[i] != null) cartridges[i].reset();

        pslReg = -1;
        setPrimarySlots(0x00);
    }

    // ========================================================================
    // ROM loading
    // ========================================================================

    public void setBIOS(byte[] data) {
        if (data == null || data.length < 0x8000) return;
        for (int i = 0; i < 4; i++) {
            byte[] page = new byte[PAGE_SIZE];
            System.arraycopy(data, i * PAGE_SIZE, page, 0, PAGE_SIZE);
            slotMem[0][0][i] = page;
        }
        System.out.println("BIOS loaded: " + data.length + " bytes -> Slot 0:0 pages 0-3");
    }

    public void setExtROM(byte[] data) {
        if (data == null || data.length < 0x4000) return;
        for (int i = 0; i < 2; i++) {
            byte[] page = new byte[PAGE_SIZE];
            int len = Math.min(PAGE_SIZE, data.length - i * PAGE_SIZE);
            if (len > 0) System.arraycopy(data, i * PAGE_SIZE, page, 0, len);
            slotMem[3][1][i] = page;
        }
        System.out.println("ExtROM loaded -> Slot 3:1 pages 0-1");
    }

    /** Load the MSX2+ Kanji BASIC / boot-logo ROM behind the ExtROM. */
    public void setMSX2PlusLogoROM(byte[] data) {
        if (data == null || data.length < 0x8000) return;
        for (int i = 0; i < 4; i++) {
            byte[] page = new byte[PAGE_SIZE];
            System.arraycopy(data, i * PAGE_SIZE, page, 0, PAGE_SIZE);
            slotMem[3][1][i + 2] = page;
        }
        System.out.println("MSX2+ Logo ROM loaded -> Slot 3:1 pages 2-5");
    }

    public void setDiskSubslot(int subslot) {
        diskSubslot = subslot & 3;
    }

    public int getDiskSubslot() {
        return diskSubslot;
    }

    public void setDiskROM(byte[] data) {
        if (data == null || data.length < 0x4000) return;
        for (int i = 0; i < 2; i++) {
            byte[] page = new byte[PAGE_SIZE];
            int len = Math.min(PAGE_SIZE, data.length - i * PAGE_SIZE);
            if (len > 0) System.arraycopy(data, i * PAGE_SIZE, page, 0, len);
            slotMem[3][diskSubslot][i + 2] = page;
        }
        hasDiskROM = true;
        System.out.println("DiskROM loaded -> Slot 3:" + diskSubslot + " pages 2-3");
    }

    public void setFDC(WD2793 fdc) {
        this.fdc = fdc;
    }

    // ========================================================================
    // Disk BIOS patching
    //
    // MSX Disk ROM has a jump table at the start (page 1 = 0x4000):
    //   0x4010: JP DSKIO   (sector read/write)
    //   0x4013: JP DSKCHG  (disk change check)
    //   0x4016: JP GETDPB  (get disk parameter block)
    //   0x4019: JP CHOICE  (format choice string)
    //   0x401C: JP DSKFMT  (format disk)
    //   0x401F: JP MTOFF   (motor off)
    //
    // Each entry is a JP instruction (3 bytes): C3 lo hi
    // We follow the JP to find the actual routine address, then patch
    // the first 3 bytes with: ED FE nn / C9
    // where nn is the extension number.
    //
    // Following the WebMSX approach: we patch the actual routine targets,
    // not the jump table entries themselves.
    // ========================================================================

    /**
     * Patch the disk ROM BIOS routines with CPU extension hooks. This must be called after
     * setDiskROM().
     */
    public void patchDiskROM() {
        if (!hasDiskROM) return;

        // The disk ROM sits at slot 3:1 pages 2-3 (0x4000-0x7FFF)
        byte[] page2 = slotMem[3][diskSubslot][2]; // 0x4000-0x5FFF
        byte[] page3 = slotMem[3][diskSubslot][3]; // 0x6000-0x7FFF

        // Jump table entries
        int[][] jumpTable = {
            {0x4010, EXT_DISKIO}, // DSKIO
            {0x4013, EXT_DSKCHG}, // DSKCHG
            {0x4016, EXT_GETDPB}, // GETDPB
            {0x4019, EXT_CHOICE}, // CHOICE
            {0x401C, EXT_DSKFMT}, // DSKFMT
            {0x401F, EXT_MTOFF}, // MTOFF
        };

        for (int[] entry : jumpTable) {
            int jumpAddr = entry[0];
            int extNum = entry[1];

            // Read the JP target from the jump table
            int off = jumpAddr - 0x4000;
            byte[] jumpPage = (off < 0x2000) ? page2 : page3;
            int pageOff = off & 0x1FFF;

            if (jumpPage == null || jumpPage == NOT_CONNECTED) {
                System.out.println(
                        "DiskROM patch: page not available at 0x" + Integer.toHexString(jumpAddr));
                continue;
            }

            int opcode = jumpPage[pageOff] & 0xFF;

            if (opcode == 0xC3) {
                // JP instruction: follow to target
                int targetLo = jumpPage[pageOff + 1] & 0xFF;
                int targetHi = jumpPage[pageOff + 2] & 0xFF;
                int targetAddr = targetLo | (targetHi << 8);

                // Patch target routine
                patchAddress(targetAddr, extNum);
                System.out.println(
                        "DiskROM: Patched 0x"
                                + Integer.toHexString(jumpAddr)
                                + " -> target 0x"
                                + Integer.toHexString(targetAddr)
                                + " with EXT 0x"
                                + Integer.toHexString(extNum));
            } else {
                // Patch the jump table entry itself
                patchAddress(jumpAddr, extNum);
                System.out.println(
                        "DiskROM: Direct patch at 0x"
                                + Integer.toHexString(jumpAddr)
                                + " with EXT 0x"
                                + Integer.toHexString(extNum));
            }
        }
    }

    /** Write ED FE nn / C9 at the given address in disk ROM space. */
    protected void patchAddress(int addr, int extNum) {
        if (addr < 0x4000 || addr > 0x7FFD) return;

        int off = addr - 0x4000;
        int pageIdx = (off < 0x2000) ? 2 : 3;
        int pageOff = off & 0x1FFF;

        byte[] page = slotMem[3][diskSubslot][pageIdx];
        if (page == null || page == NOT_CONNECTED) return;

        page[pageOff] = (byte) 0xED;
        page[pageOff + 1] = (byte) 0xFE;
        page[pageOff + 2] = (byte) 0xC9; // RET
    }

    // ========================================================================
    // CPU extension handler for disk BIOS hooks
    // Called by Z80 when it encounters ED FE sequence
    // ========================================================================

    /**
     * Handle a disk BIOS extension call. Called from the Z80 when it encounters the ED FE hook.
     *
     * <p>Register conventions (MSX BIOS): DSKIO: A=drive, B=sectors, C=media, DE=logical sector,
     * HL=buffer, F.C=write DSKCHG: A=drive, B=media, C=?, HL=DPB addr GETDPB: A=drive, B=media,
     * C=?, HL=DPB addr CHOICE: returns HL=format choice string DSKFMT: A=choice, D=drive, E=?,
     * HL=buffer MTOFF: motor off all drives
     *
     * @param extPC the PC where ED FE was encountered
     * @return true if the extension was handled
     */
    public boolean handleDiskExtension(int extPC) {
        if (fdc == null || !hasDiskROM) return false;

        // Determine which extension based on the patched address
        // We need to match extPC against patched addresses
        // Alternative: use the byte after ED FE as extension ID
        // But since we patched ED FE C9, we don't have room for the ID.
        // So we identify by the PC address.

        // Actually, looking at WebMSX more carefully:
        // WebMSX uses ED xx where xx IS the extension number directly
        // as a custom Z80 opcode prefix. The Z80 emulator detects ED FE
        // and calls the extension handler.
        //
        // Let's adopt the same approach but with a lookup by PC address.
        // The MSX2.java will call us with the Z80 registers.

        return true; // handled by MSX2.handleCpuExtension()
    }

    // ========================================================================
    // Slot management
    // ========================================================================

    public void setPrimarySlots(int v) {
        v &= 0xFF;
        if (v == pslReg) return;
        pslReg = v;

        int val = v;
        for (int j = 0; j < 4; j++) {
            int ps = val & 3;
            psl[j] = ps;
            int ss = isExpanded[ps] ? ((sslReg[ps] >> (j * 2)) & 3) : 0;
            ssl[j] = ss;

            int i = j << 1;
            activeRead[i] = slotMem[ps][ss][i];
            activeRead[i + 1] = slotMem[ps][ss][i + 1];
            enWrite[j] = (ps == 3) && (ss == 2) && (slotMem[3][2][i] != NOT_CONNECTED);
            val >>= 2;
        }
    }

    public void setSecondarySlots(int v) {
        v &= 0xFF;
        int ap = psl[3];
        if (!isExpanded[ap]) {
            // Not expanded: write goes to RAM if writable
            if (enWrite[3]) {
                activeRead[7][0x1FFF] = (byte) v;
            }
            return;
        }

        sslReg[ap] = v;
        for (int j = 0; j < 4; j++) {
            if (psl[j] == ap) {
                int ss = (v >> (j * 2)) & 3;
                ssl[j] = ss;
                int i = j << 1;
                activeRead[i] = slotMem[ap][ss][i];
                activeRead[i + 1] = slotMem[ap][ss][i + 1];
                enWrite[j] = (ap == 3) && (ss == 2) && (slotMem[3][2][i] != NOT_CONNECTED);
            }
        }
    }

    private int getActiveCartridge(int page16k) {
        int ps = psl[page16k];
        if (ps == 1 && cartridgePresent[0]) return 0;
        if (ps == 2 && cartridgePresent[1]) return 1;
        return -1;
    }

    private int getCartridgeForAddress(int address) {
        return getActiveCartridge(address >> 14);
    }

    // ========================================================================
    // Memory read/write
    // ========================================================================

    @Override
    public int readByte(int address) {
        address &= 0xFFFF;

        // 0xFFFF: secondary slot register read
        if (address == 0xFFFF) {
            int ap = psl[3];
            if (isExpanded[ap]) {
                return (~sslReg[ap]) & 0xFF;
            }
            return activeRead[7][0x1FFF] & 0xFF;
        }

        int page16k = address >> 14;

        // FDC register read (direct hardware access)
        if (hasDiskROM && fdc != null && psl[page16k] == 3 && ssl[page16k] == diskSubslot) {
            int r = readFDC(address);
            if (r >= 0) return r;
        }

        // Cartridge read
        int ci = getCartridgeForAddress(address);
        if (ci >= 0) return cartridges[ci].read(address);

        return activeRead[address >> 13][address & 0x1FFF] & 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        // 0xFFFF: secondary slot register write
        if (address == 0xFFFF) {
            setSecondarySlots(value);
            return value;
        }

        int page16k = address >> 14;

        // FDC register write
        if (hasDiskROM && fdc != null && psl[page16k] == 3 && ssl[page16k] == diskSubslot) {
            if (writeFDCCheck(address, value)) return value;
        }

        // RAM write
        if (enWrite[page16k]) {
            activeRead[address >> 13][address & 0x1FFF] = (byte) value;
            return value;
        }

        // Cartridge write (for bank switching)
        int ci = getCartridgeForAddress(address);
        if (ci >= 0) {
            cartridges[ci].write(address, value);
            return value;
        }

        return value;
    }

    @Override
    public int readByte(int address, Object config) {
        return readByte(address);
    }

    // ========================================================================
    // Direct FDC register access (for software that accesses hardware directly)
    // These are accessed through the disk ROM address space at 0x7FF8-0x7FFF
    // ========================================================================

    protected int readFDC(int address) {
        if (fdc == null) return -1;
        switch (address & 0x3FFF) {
            case 0x3FB8:
            case 0x3FF8:
                return fdc.readPort(0); // Status
            case 0x3FB9:
            case 0x3FF9:
                return fdc.readPort(1); // Track
            case 0x3FBA:
            case 0x3FFA:
                return fdc.readPort(2); // Sector
            case 0x3FBB:
            case 0x3FFB:
                return fdc.readPort(3); // Data
            case 0x3FBC:
                if (fdc.isDataRequestActive()) return 0x00; // FEED / DRQ
                return fdc.isBusy() ? 0x40 : 0x80; // BUSY / STOP
            case 0x3FFC:
                return fdcSide & 0x01;
            case 0x3FFD:
                return (fdcMotor ? 0x80 : 0) | 0x44 | (fdcDrive & 0x01);
            case 0x3FFF:
                return getFDCHandshakeStatus();
            default:
                return -1;
        }
    }

    protected boolean writeFDCCheck(int address, int value) {
        if (fdc == null) return false;
        switch (address & 0x3FFF) {
            case 0x3FB8:
            case 0x3FF8:
                fdc.writePort(0, value);
                return true; // Command
            case 0x3FB9:
            case 0x3FF9:
                fdc.writePort(1, value);
                return true; // Track
            case 0x3FBA:
            case 0x3FFA:
                fdc.writePort(2, value);
                return true; // Sector
            case 0x3FBB:
            case 0x3FFB:
                fdc.writePort(3, value);
                return true; // Data
            case 0x3FBC: // National/Panasonic combined control
                fdcSide = (value >> 2) & 0x01;
                int selected = (value & 0x03) - 1;
                fdcDrive = selected & 0x01;
                fdcMotor = selected >= 0 && selected < 2 && (value & 0x08) != 0;
                updateFDCDriveControl();
                return true;
            case 0x3FFC: // Side select
                fdcSide = value & 0x01;
                updateFDCDriveControl();
                return true;
            case 0x3FFD: // Drive select
                fdcDrive = value & 0x01;
                fdcMotor = (value & 0x80) != 0;
                updateFDCDriveControl();
                return true;
            default:
                return false;
        }
    }

    protected void updateFDCDriveControl() {
        // Compose drive control byte:
        // bit 0: drive select
        // bit 2: side (active low: 1=side 0, 0=side 1)
        // bit 3: motor on
        int control = fdcDrive | (fdcMotor ? 0x08 : 0) | (fdcSide == 0 ? 0x04 : 0);
        fdc.setDriveControl(control);
    }

    protected int getFDCHandshakeStatus() {
        if (fdc.isDataRequestActive()) return 0x40;
        if (fdc.isBusy()) return 0xC0;
        return 0x80;
    }

    // ========================================================================
    // Cartridge management
    // ========================================================================

    protected int detectROMStartPage(byte[] data) {
        if (data.length <= 2) return 0x4000;
        int init = (data.length >= 4) ? ((data[2] & 0xFF) | ((data[3] & 0xFF) << 8)) : 0;
        int statement = (data.length >= 6) ? ((data[4] & 0xFF) | ((data[5] & 0xFF) << 8)) : 0;
        int device = (data.length >= 8) ? ((data[6] & 0xFF) | ((data[7] & 0xFF) << 8)) : 0;
        int text = (data.length >= 10) ? ((data[8] & 0xFF) | ((data[9] & 0xFF) << 8)) : 0;

        int lowest = 0xFFFF;
        if (init != 0 && init < lowest) lowest = init;
        if (statement != 0 && statement < lowest) lowest = statement;
        if (device != 0 && device < lowest) lowest = device;

        int lowestPage = (lowest != 0xFFFF) ? (lowest >> 14) : -1;
        int basicPage = (text != 0) ? (text >> 14) : -1;

        if (lowestPage >= 0) return lowestPage << 14;
        if (basicPage >= 0) return basicPage << 14;
        return 0x4000;
    }

    public static int guessROMType(byte[] buf, int size) {
        return CartridgeDetector.detectByHeuristic(buf);
    }

    public void loadCartridge(int cartIndex, byte[] data) {
        loadCartridge(cartIndex, data, -1);
    }

    public void loadCartridge(int cartIndex, byte[] data, int forcedType) {
        if (data == null || data.length == 0 || cartIndex < 0 || cartIndex > 1) return;

        int ps = (cartIndex == 0) ? 1 : 2;
        int type = CartridgeDetector.detect(data, forcedType);

        System.out.println(
                "Loading cartridge "
                        + cartIndex
                        + " slot "
                        + ps
                        + " size="
                        + data.length
                        + " type="
                        + getMapperName(type));

        if (type == MAP_NORMAL) {
            loadNormalCartridge(cartIndex, ps, data);
        } else {
            loadMegaROMCartridge(cartIndex, ps, data, type);
        }

        int saved = pslReg;
        pslReg = -1;
        setPrimarySlots(saved);
    }

    private void loadNormalCartridge(int cartIndex, int ps, byte[] data) {
        int size = data.length;
        boolean hasHeader = (size >= 2 && data[0] == 'A' && data[1] == 'B');
        boolean isBasic =
                hasHeader
                        && size >= 10
                        && data[2] == 0
                        && data[3] == 0
                        && (data[8] != 0 || data[9] != 0);

        int startPage;
        if (isBasic) startPage = 2;
        else if (hasHeader) startPage = detectROMStartPage(data) / PAGE_SIZE;
        else startPage = 2;

        int numPages = (size + PAGE_SIZE - 1) / PAGE_SIZE;

        if (size <= PAGE_SIZE) {
            if (isBasic) copyDataToSlot(ps, 0, 2, data, 0);
            else for (int p = 0; p < 8; p++) copyDataToSlot(ps, 0, p, data, 0);
        } else if (size <= 2 * PAGE_SIZE) {
            if (isBasic) {
                copyDataToSlot(ps, 0, 2, data, 0);
                copyDataToSlot(ps, 0, 3, data, PAGE_SIZE);
            } else {
                for (int base = 0; base < 8; base += 2) {
                    copyDataToSlot(ps, 0, base, data, 0);
                    copyDataToSlot(ps, 0, base + 1, data, PAGE_SIZE);
                }
            }
        } else if (size <= 4 * PAGE_SIZE) {
            for (int i = 0; i < Math.min(numPages, 4); i++)
                copyDataToSlot(ps, 0, startPage + i, data, i * PAGE_SIZE);
        } else {
            for (int i = 0; i < Math.min(numPages, 8); i++)
                copyDataToSlot(ps, 0, i, data, i * PAGE_SIZE);
        }

        cartridges[cartIndex] = null;
        cartridgePresent[cartIndex] = false;
    }

    private void loadMegaROMCartridge(int cartIndex, int ps, byte[] data, int type) {
        MSXCartridge cart;
        switch (type) {
            case MAP_KONAMI4:
                cart = new CartridgeKonami4(data);
                break;
            case MAP_KONAMI5:
                cart = new CartridgeKonami5(data);
                break;
            case MAP_ASCII8:
                cart = new CartridgeASCII8(data);
                break;
            case MAP_ASCII16:
                cart = new CartridgeASCII16(data);
                break;
            case MAP_GEN8:
                cart = new CartridgeGeneric8(data);
                break;
            case MAP_GEN16:
                cart = new CartridgeGeneric16(data);
                break;
            case MAP_RTYPE:
                cart = new CartridgeRType(data);
                break;
            case MAP_CROSSBLAIM:
                cart = new CartridgeCrossBlaim(data);
                break;
            case MAP_HARRYFOX:
                cart = new CartridgeHarryFox(data);
                break;
            case MAP_SUPERSWANGI:
                cart = new CartridgeSuperSwangi(data);
                break;
            case MAP_ZEMINA80:
                cart = new CartridgeZemina80(data);
                break;
            case MAP_ZEMINA126:
                cart = new CartridgeZemina126(data);
                break;
            case MAP_DOOLY:
                cart = new CartridgeDooly(data);
                break;
            default:
                cart = new CartridgeGeneric8(data);
                break;
        }

        cart.reset();
        cartridges[cartIndex] = cart;
        cartridgePresent[cartIndex] = true;

        for (int p = 0; p < 8; p++) {
            slotMem[ps][0][p] = new byte[PAGE_SIZE];
            if (p >= 2 && p <= 5) {
                int srcOff = (p - 2) * PAGE_SIZE;
                if (srcOff < data.length) {
                    int len = Math.min(PAGE_SIZE, data.length - srcOff);
                    System.arraycopy(data, srcOff, slotMem[ps][0][p], 0, len);
                }
            }
        }
    }

    private void copyDataToSlot(int ps, int ss, int page, byte[] data, int offset) {
        byte[] pd = new byte[PAGE_SIZE];
        if (offset >= 0 && offset < data.length) {
            int len = Math.min(PAGE_SIZE, data.length - offset);
            System.arraycopy(data, offset, pd, 0, len);
        }
        slotMem[ps][ss][page] = pd;
    }

    public void removeCartridge(int cartIndex) {
        if (cartIndex < 0 || cartIndex > 1) return;
        int ps = (cartIndex == 0) ? 1 : 2;
        cartridges[cartIndex] = null;
        cartridgePresent[cartIndex] = false;

        for (int p = 0; p < 8; p++) slotMem[ps][0][p] = NOT_CONNECTED;

        int saved = pslReg;
        pslReg = -1;
        setPrimarySlots(saved);
    }

    private String getMapperName(int type) {
        switch (type) {
            case MAP_GEN8:
                return "Generic8";
            case MAP_GEN16:
                return "Generic16";
            case MAP_KONAMI5:
                return "Konami5/SCC";
            case MAP_KONAMI4:
                return "Konami4";
            case MAP_ASCII8:
                return "ASCII8";
            case MAP_ASCII16:
                return "ASCII16";
            case MAP_RTYPE:
                return "R-Type";
            case MAP_CROSSBLAIM:
                return "CrossBlaim";
            case MAP_HARRYFOX:
                return "HarryFox";
            case MAP_SUPERSWANGI:
                return "SuperSwangi";
            case MAP_ZEMINA80:
                return "Zemina80";
            case MAP_ZEMINA126:
                return "Zemina126";
            case MAP_DOOLY:
                return "Dooly";
            case MAP_NORMAL:
                return "Normal";
            default:
                return "Unknown(" + type + ")";
        }
    }

    // ========================================================================
    // Debug helpers
    // ========================================================================

    public byte[] getSlotMemory(int ps, int ss) {
        byte[] r = new byte[0x10000];
        for (int p = 0; p < 8; p++)
            System.arraycopy(slotMem[ps][ss][p], 0, r, p * PAGE_SIZE, PAGE_SIZE);
        return r;
    }

    public String getRAMMapperDebug() {
        StringBuilder sb = new StringBuilder();
        sb.append(
                String.format(
                        "RAM: %dKB, %d pages, mask=0x%02X, unused=0x%02X\n",
                        ramSizeKB, ramPages16k, ramMask, getRAMUnusedBits()));
        for (int i = 0; i < 4; i++) {
            int raw = ramMapper[i];
            int phys = raw & ramMask;
            int readback = raw | getRAMUnusedBits();
            sb.append(
                    String.format(
                            "  Port 0x%02X: raw=0x%02X phys=%d readback=0x%02X",
                            0xFC + i, raw, phys, readback));
            byte[] p = ramPages8k[phys * 2];
            sb.append(
                    String.format(
                            " data=[%02X %02X %02X %02X]",
                            p[0] & 0xFF, p[1] & 0xFF, p[2] & 0xFF, p[3] & 0xFF));
            if (psl[i] == 3 && ssl[i] == 2) {
                sb.append(" *ACTIVE*");
                if (activeRead[i * 2] != slotMem[3][2][i * 2]) {
                    sb.append(" !!STALE!!");
                }
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    public String getSlotInfo() {
        StringBuilder sb = new StringBuilder();
        sb.append(
                String.format(
                        "PSL=0x%02X SSL=[%02X,%02X,%02X,%02X] Expanded=[%s,%s,%s,%s]\n",
                        pslReg,
                        sslReg[0],
                        sslReg[1],
                        sslReg[2],
                        sslReg[3],
                        isExpanded[0],
                        isExpanded[1],
                        isExpanded[2],
                        isExpanded[3]));
        sb.append(
                String.format(
                        "RAM: %dKB (%d pages, mask=0x%02X)\n", ramSizeKB, ramPages16k, ramMask));
        sb.append(
                String.format(
                        "Mapper regs: [0x%02X, 0x%02X, 0x%02X, 0x%02X]\n",
                        ramMapper[0], ramMapper[1], ramMapper[2], ramMapper[3]));

        for (int page = 0; page < 4; page++) {
            sb.append(
                    String.format(
                            "Page %d (0x%04X-0x%04X): Slot %d:%d %s",
                            page,
                            page * 0x4000,
                            (page + 1) * 0x4000 - 1,
                            psl[page],
                            ssl[page],
                            enWrite[page] ? "[RW]" : "[RO]"));

            byte[] p = activeRead[page * 2];
            if (p == NOT_CONNECTED) sb.append(" (disconnected)");
            else if (psl[page] == 0 && page < 2) sb.append(" (BIOS)");
            else if (psl[page] == 3 && ssl[page] == 1)
                sb.append(page < 2 ? " (ExtROM)" : " (DiskROM)");
            else if (psl[page] == 3 && ssl[page] == 2)
                sb.append(" (RAM #" + (ramMapper[page] & ramMask) + ")");

            int ci = getActiveCartridge(page);
            if (ci >= 0 && cartridges[ci] != null)
                sb.append(" (Cart:" + cartridges[ci].getTypeName() + ")");

            sb.append(
                    String.format(
                            " [%02X %02X %02X %02X]",
                            p[0] & 0xFF, p[1] & 0xFF, p[2] & 0xFF, p[3] & 0xFF));
            sb.append("\n");
        }

        if (hasDiskROM) sb.append("DiskROM: Slot 3:").append(diskSubslot).append("\n");
        for (int i = 0; i < 2; i++)
            if (cartridges[i] != null)
                sb.append("Cart " + i + ": " + cartridges[i].getTypeName() + "\n");

        return sb.toString();
    }

    public void setDebug(boolean d) {
        debug = d;
    }

    public void setROM(byte[] data, int off) {
        if (data == null || data.length < 0x4000) return;
        int to = data.length / PAGE_SIZE;
        for (int i = 0; i < to; i++) {
            byte[] page = new byte[PAGE_SIZE];
            int len = Math.min(PAGE_SIZE, data.length - i * PAGE_SIZE);
            if (len > 0) System.arraycopy(data, i * PAGE_SIZE, page, 0, len);
            slotMem[3][1][i + off] = page;
        }
    }
}
