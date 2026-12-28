/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates MSX2 hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

import java.awt.*;
import java.awt.event.*;
import jemu.core.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.memory.*;
import jemu.core.device.sound.*;
import jemu.core.device.storage.floppy.*;
import jemu.ui.*;
import jemu.util.diss.*;
import jemu.system.msx.MSXDiskParameterBlock;

public class MSX2 extends Computer implements Z80.CpuExtensionHandler {

    public static final int INT_IE0 = 0x01;
    public static final int INT_IE1 = 0x02;

    protected static final int CYCLES_PER_SECOND = 3579545;
    protected static final int AUDIO_TEST = 0x40000000;

    protected Z80 z80 = new Z80(CYCLES_PER_SECOND);
    protected MSX2Memory memory;
    protected VDP vdp;
    protected V9990 v9990 = new V9990();
    protected AY_3_8910 psg = (AY_3_8910) addDevice(new AY_3_8910());
    protected MSX2Keyboard keyboard = new MSX2Keyboard();
    protected MSX2RTC rtc = new MSX2RTC();
    protected Disassembler disassembler = new DissZ80();

    protected WD2793 fdc = null;
    protected Drive[] floppies = new Drive[2];
    private final long[] diskActivityUntil = new long[2];
    private final int[] diskActivityCylinder = new int[2];
    protected boolean hasDiskROM = false;
    protected byte[] kanjiRom = null;
    protected int kanjiAddress1 = 0, kanjiAddress2 = 0x20000;
    protected int audioAdd, audioCount = 0, cycleCount = 0;
    protected int vdpCycleAccum = 0;
    protected static final int VDP_CYCLES_PER_CPU = 3;

    protected int irqPending = 0;
    protected int ppiPortC = 0;

    protected int configuredRAMSizeKB = MSX2Memory.TYPE_512K;
    protected final boolean msx2Plus;

    // Disk BIOS patch tracking
    protected java.util.HashMap<Integer, Integer> diskPatchMap = new java.util.HashMap<>();

    // Disk BIOS extension numbers
    public static final int EXT_DISKIO = 0xE4;
    public static final int EXT_DSKCHG = 0xE5;
    public static final int EXT_GETDPB = 0xE6;
    public static final int EXT_CHOICE = 0xE0;
    public static final int EXT_DSKFMT = 0xE8;
    public static final int EXT_MTOFF = 0xEA;

    // DPB tables indexed by media descriptor 0xF8-0xFF
    protected static final int[][] MEDIA_TYPE_DPB = {
        // Each entry: media, sectorSize, dirMask, groupShift, groupMask,
        //             firstDirGroup, dirEntries, FATstart, totalGroups(lo,hi), firstGroupSector,
        // ...
        // F8: SS 80 9sec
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

    public MSX2(String name) {
        super(name);
        String machineName = name == null ? "" : name.toUpperCase(java.util.Locale.ROOT);
        msx2Plus = machineName.contains("MSX2P") || machineName.contains("MSX 2+");
        if (machineName.contains("4M") || machineName.contains("4096")) {
            configuredRAMSizeKB = MSX2Memory.TYPE_4096K;
        } else if (machineName.contains("2M") || machineName.contains("2048")) {
            configuredRAMSizeKB = MSX2Memory.TYPE_2048K;
        } else if (machineName.contains("1M") || machineName.contains("1024")) {
            configuredRAMSizeKB = MSX2Memory.TYPE_1024K;
        } else if (machineName.contains("256")) {
            configuredRAMSizeKB = MSX2Memory.TYPE_256K;
        } else if (machineName.contains("128")) {
            configuredRAMSizeKB = MSX2Memory.TYPE_128K;
        } else {
            configuredRAMSizeKB = MSX2Memory.TYPE_512K;
        }
        memory = new MSX2Memory(this);
        memory.setSize(configuredRAMSizeKB);
        vdp = new VDP(this, msx2Plus ? VDP.TYPE_V9958 : VDP.TYPE_V9938);
        addDevice(vdp);
        addDevice(v9990);

        z80.setMemoryDevice(memory);
        z80.setCycleDevice(this);

        // Set up CPU extension handler for ED FE hooks
        z80.setCpuExtensionHandler(this);

        psg.setClockSpeed(CYCLES_PER_SECOND / 2);
        psg.setReadDevice(AY_3_8910.PORT_A, this, -1);
        audioAdd = psg.getSoundPlayer().getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND / 2);

        z80.addInputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));

        setBasePath("msx2");
    }

    public Z80 getZ80() {
        return z80;
    }

    public boolean isPAL() {
        return vdp != null && vdp.isPAL();
    }

    public void setPAL(boolean pal) {
        if (vdp != null) vdp.setPAL(pal);
        if (memory != null && memory.slotMem[0][0][0] != null) {
            if (pal) memory.slotMem[0][0][0][0x2b] |= 0x80;
            else memory.slotMem[0][0][0][0x2b] &= ~0x80;
        }
    }

    public void setRAMSize(int sizeKB) {
        configuredRAMSizeKB = sizeKB;
        memory.setSize(sizeKB);
    }

    public int getDriveCount() {
        return hasDiskROM ? floppies.length : 0;
    }

    public boolean hasFloppyController() {
        return hasDiskROM && fdc != null;
    }

    public void setDriveCount(int count) {
        if (!hasFloppyController() || count < 0 || count > 2)
            throw new IllegalArgumentException("MSX supports 0..2 drives");
        Drive[] next = new Drive[count];
        for (int i = 0; i < 2; i++) {
            Drive d = i < count ? (i < floppies.length ? floppies[i] : new Drive(2)) : null;
            fdc.setDrive(i, d);
            if (i < count) next[i] = d;
        }
        floppies = next;
        reset();
    }

    public int getRAMSizeKB() {
        return memory.getRAMSizeKB();
    }

    @Override
    public void initialise() {
        memory.setSize(configuredRAMSizeKB);

        byte[] bios =
                loadROMFile(
                        msx2Plus
                                ? new String[] {"MSX2P_PAL.bios", "MSX2P.ROM", "MSX2P_NTSC.bios"}
                                : new String[] {
                                    "MSX2.ROM",
                                    "SpanishMsx2Bios.rom",
                                    "MSX System v2.1 + MSX BASIC (1986)(Microsoft)(US)[MSX2.ROM].rom"
                                },
                        0x8000,
                        "MSX2 BIOS");
        if (bios != null) memory.setBIOS(bios);

        byte[] extRom =
                loadROMFile(
                        msx2Plus
                                ? new String[] {
                                    "MSX2PEXT_PAL.bios", "MSX2PEXT.ROM", "MSX2PEXT_NTSC.bios"
                                }
                                : new String[] {
                                    "MSX2EXT_PAL.bios",
                                    "MSX2EXT.ROM",
                                    "SpanishMsx2ExtendedBios.rom",
                                    "MSX2 System Extension v2.1 (19xx)(-)[MSX2EXT.ROM].rom"
                                },
                        0x4000,
                        "MSX2 ExtROM");
        if (extRom != null) memory.setExtROM(extRom);

        if (msx2Plus) {
            byte[] logoRom =
                    loadROMFile(
                            new String[] {
                                "KanjiBasic2PLogo_PAL.bios",
                                "MSX2PLOGO.ROM",
                                "KanjiBasic2PLogo_NTSC.bios"
                            },
                            0x8000,
                            "MSX2+ Logo ROM");
            if (logoRom != null) memory.setMSX2PlusLogoROM(logoRom);
            memory.setDiskSubslot(3);
        } else memory.setDiskSubslot(1);

        byte[] diskRom =
                loadROMFile(new String[] {"DISK.ROM", "disk.rom", "FDD.ROM"}, 0x4000, "Disk ROM");
        if (diskRom != null) {
            initializeFDC();
            memory.setDiskROM(diskRom);
            hasDiskROM = true;
            patchDiskROM(diskRom);
        }

        kanjiRom =
                loadROMFile(
                        new String[] {"KANJI.ROM", "KANJI1.ROM", "KANJI12.ROM", "kanji.rom"},
                        0x20000,
                        "Kanji ROM");
        if (kanjiRom != null && v9990 != null) {
            v9990.setKanjiROM(kanjiRom);
        }

        vdp.reset();
        setTimer(psg.getSoundPlayer());
        super.initialise();
        psg.getSoundPlayer().play();
    }

    protected byte[] loadROMFile(String[] names, int minSize, String desc) {
        for (String name : names) {
            try {
                byte[] d = getRom(romPath + name);
                if (d != null && d.length >= minSize) {
                    System.out.println(
                            "Loaded " + desc + ": " + name + " (" + d.length + " bytes)");
                    return d;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    // ========================================================================
    // Disk BIOS Patching
    // ========================================================================

    protected void patchDiskROM(byte[] originalRom) {
        diskPatchMap.clear();

        int[][] jumpTable = {
            {0x4010, EXT_DISKIO},
            {0x4013, EXT_DSKCHG},
            {0x4016, EXT_GETDPB},
            {0x4019, EXT_CHOICE},
            {0x401C, EXT_DSKFMT},
            {0x401F, EXT_MTOFF},
        };

        for (int[] entry : jumpTable) {
            int jumpAddr = entry[0];
            int extNum = entry[1];

            int romOffset = jumpAddr - 0x4000;
            if (romOffset + 2 >= originalRom.length) continue;

            int opcode = originalRom[romOffset] & 0xFF;
            int targetAddr;

            if (opcode == 0xC3) {
                int lo = originalRom[romOffset + 1] & 0xFF;
                int hi = originalRom[romOffset + 2] & 0xFF;
                targetAddr = lo | (hi << 8);
            } else {
                targetAddr = jumpAddr;
            }

            // Patch in slot memory (Slot 3:1, pages 2-3 = 0x4000-0x7FFF)
            patchAddressInSlot(targetAddr);
            diskPatchMap.put(targetAddr, extNum);

            System.out.println(
                    "DiskROM: Patched 0x"
                            + Integer.toHexString(jumpAddr)
                            + " -> 0x"
                            + Integer.toHexString(targetAddr)
                            + " EXT=0x"
                            + Integer.toHexString(extNum));
        }
    }

    protected void patchAddressInSlot(int addr) {
        if (addr < 0x4000 || addr > 0x7FFD) return;
        int off = addr - 0x4000;
        int pageIdx = (off < 0x2000) ? 2 : 3;
        int pageOff = off & 0x1FFF;

        byte[] page = memory.slotMem[3][memory.getDiskSubslot()][pageIdx];
        if (page == null || page == memory.NOT_CONNECTED) return;

        page[pageOff] = (byte) 0xED;
        page[pageOff + 1] = (byte) 0xFE;
        page[pageOff + 2] = (byte) 0xC9;
    }

    protected void initializeFDC() {
        fdc = new WD2793();
        addDevice(fdc);
        floppies[0] = new Drive(2);
        floppies[1] = new Drive(2);
        fdc.setDrive(0, floppies[0]);
        fdc.setDrive(1, floppies[1]);
        memory.setFDC(fdc);
    }

    // ========================================================================
    // CPU Extension Handler - called by Z80 on ED FE
    // ========================================================================

    @Override
    public boolean handleCpuExtension(int pc) {
        if (!hasDiskROM || fdc == null) return false;

        Integer extNum = diskPatchMap.get(pc);
        if (extNum == null) return false;

        switch (extNum) {
            case EXT_DISKIO:
                handleDSKIO();
                return true;
            case EXT_DSKCHG:
                handleDSKCHG();
                return true;
            case EXT_GETDPB:
                handleGETDPB();
                return true;
            case EXT_CHOICE:
                handleCHOICE();
                return true;
            case EXT_DSKFMT:
                handleDSKFMT();
                return true;
            case EXT_MTOFF:
                handleMTOFF();
                return true;
            default:
                return false;
        }
    }

    /**
     * DSKIO: Read/write sectors
     *
     * <p>Input: F.C = set for write, clear for read A = drive number (0-based) B = number of
     * sectors to transfer C = media descriptor byte DE = logical sector number (0-based) HL =
     * transfer address
     *
     * <p>Output: F.C = clear on success, set on error A = error code (if error): 0=write protected,
     * 2=not ready, 4=data error, 6=seek error, 8=record not found, 10=write fault, 12=other error B
     * = number of sectors remaining (0 on success)
     *
     * <p>CRITICAL: The transfer address (HL) refers to memory in the CALLER's slot context. During
     * the BIOS call, the disk ROM is mapped in page 1. But the transfer buffer is typically in RAM.
     * Since we're doing this at a high level, we need to write directly to RAM, bypassing the slot
     * system for the data transfer.
     */
    protected void handleDSKIO() {
        int flags = z80.getF();
        boolean isWrite = (flags & Z80.FC) != 0;
        int driveNum = z80.getA();
        int numSectors = z80.getB();
        int logicalSector = z80.getDE();
        int transferAddr = z80.getHL();

        if (driveNum < 0 || driveNum > 1 || !fdc.isDiskInserted(driveNum)) {
            z80.setA(2);
            z80.setB(numSectors);
            z80.setF(flags | Z80.FC);
            return;
        }

        if (isWrite) {
            // Collect data from RAM
            byte[] data = new byte[numSectors * 512];
            for (int i = 0; i < data.length; i++) {
                data[i] = (byte) readTransferByte((transferAddr + i) & 0xFFFF);
            }

            boolean ok = fdc.writeSectorsLBA(driveNum, logicalSector, numSectors, data);
            if (ok) {
                showDiskTransfer(driveNum, logicalSector, numSectors);
                z80.setB(0);
                z80.setF(flags & ~Z80.FC);
            } else {
                z80.setA(10); // Write fault
                z80.setB(numSectors);
                z80.setF(flags | Z80.FC);
            }
        } else {
            // Read sectors
            byte[] data = fdc.readSectorsLBA(driveNum, logicalSector, numSectors);
            if (data != null) {
                showDiskTransfer(driveNum, logicalSector, numSectors);
                // Write data to RAM at transfer address
                for (int i = 0; i < data.length; i++) {
                    writeTransferByte((transferAddr + i) & 0xFFFF, data[i] & 0xFF);
                }
                z80.setB(0);
                z80.setF(flags & ~Z80.FC);
            } else {
                z80.setA(8); // Record not found
                z80.setB(numSectors);
                z80.setF(flags | Z80.FC);
            }
        }
    }

    /**
     * Read a byte for disk transfer - goes directly to the RAM mapper, using the current RAM mapper
     * page configuration. This bypasses the slot system to avoid conflicts with the disk ROM being
     * mapped in page 1 during the BIOS call.
     */
    protected int readTransferByte(int address) {
        // Determine which 16KB page this address falls in
        int page16k = (address >> 14) & 3;
        int ramPage = memory.ramMapper[page16k] & memory.getRAMMask();
        int offsetIn16k = address & 0x3FFF;
        int page8kIndex = (offsetIn16k >= 0x2000) ? 1 : 0;
        int byteOffset = offsetIn16k & 0x1FFF;
        return memory.ramPages8k[ramPage * 2 + page8kIndex][byteOffset] & 0xFF;
    }

    /** Write a byte for disk transfer - goes directly to the RAM mapper. */
    protected void writeTransferByte(int address, int value) {
        int page16k = (address >> 14) & 3;
        int ramPage = memory.ramMapper[page16k] & memory.getRAMMask();
        int offsetIn16k = address & 0x3FFF;
        int page8kIndex = (offsetIn16k >= 0x2000) ? 1 : 0;
        int byteOffset = offsetIn16k & 0x1FFF;
        memory.ramPages8k[ramPage * 2 + page8kIndex][byteOffset] = (byte) value;
    }

    /** DSKCHG: Check if disk has changed */
    protected void handleDSKCHG() {
        int flags = z80.getF();
        int driveNum = z80.getA();
        int dpbAddr = z80.getHL();

        if (driveNum < 0 || driveNum > 1 || !fdc.isDiskInserted(driveNum)) {
            z80.setA(2);
            z80.setB(0);
            z80.setF(flags | Z80.FC);
            return;
        }

        boolean changed = fdc.hasDiskChanged(driveNum);

        // Read media descriptor from boot sector and fill DPB
        byte[] bootSector = fdc.readSectorsLBA(driveNum, 0, 1);
        if (bootSector != null && bootSector.length > 21) {
            int diskMediaDesc = bootSector[21] & 0xFF;
            if (diskMediaDesc >= 0xF8) {
                fillDPB(dpbAddr + 1, driveNum, diskMediaDesc);
            }
        }

        // B=1 means not changed, B=0xFF means changed, B=0 means unknown
        z80.setB(changed ? 0xFF : 1);
        z80.setF(flags & ~Z80.FC); // Clear carry = success
    }

    /** GETDPB: Get Disk Parameter Block */
    protected void handleGETDPB() {
        int flags = z80.getF();
        int driveNum = z80.getA();
        // GETDPB receives the first FAT byte in B and the media descriptor in C.
        int mediaDesc = z80.getC();
        int dpbAddr = z80.getHL();

        if (mediaDesc < 0xF8) {
            // Try to read media descriptor from the actual disk
            if (driveNum >= 0 && driveNum <= 1 && fdc.isDiskInserted(driveNum)) {
                byte[] bootSector = fdc.readSectorsLBA(driveNum, 0, 1);
                if (bootSector != null && bootSector.length > 21) {
                    mediaDesc = bootSector[21] & 0xFF;
                }
            }
        }

        if (mediaDesc >= 0xF8) {
            fillDPB(dpbAddr + 1, driveNum, mediaDesc);
            z80.setF(flags & ~Z80.FC);
        } else {
            z80.setF(flags | Z80.FC);
        }
    }

    /**
     * Fill DPB (Disk Parameter Block) in memory. Writes directly to RAM via the transfer byte
     * mechanism.
     */
    protected void fillDPB(int addr, int driveNum, int mediaDesc) {
        int[] dpb = MSXDiskParameterBlock.build(fdc, driveNum, mediaDesc);
        for (int i = 0; i < dpb.length; i++) {
            writeTransferByte((addr + i) & 0xFFFF, dpb[i] & 0xFF);
        }
    }

    protected void handleCHOICE() {
        z80.setHL(0);
    }

    protected void handleDSKFMT() {
        int flags = z80.getF();
        z80.setF(flags & ~Z80.FC);
    }

    protected void handleMTOFF() {
        // Nothing to do in emulation
    }

    private void showDiskTransfer(int unit, int sector, int count) {
        if (count == 0) return;
        // DSKIO completes synchronously. Keep the activity visible long
        // enough for the frontend to observe it.
        if (diskActivityUntil[unit] == 0) {
            floppies[unit].setActive(true);
            Samples.MOTOR.play();
        }
        diskActivityUntil[unit] = z80.getCycles() + CYCLES_PER_SECOND / 3;
        DiscImage disc = fdc.getDiscImage(unit);
        int sectorsPerCylinder = disc.getSectorCount(0, 0) + disc.getSectorCount(0, 1);
        if (sectorsPerCylinder > 0) {
            int firstCylinder = sector / sectorsPerCylinder;
            int lastCylinder = (sector + count - 1) / sectorsPerCylinder;
            if (firstCylinder != diskActivityCylinder[unit] || firstCylinder != lastCylinder) {
                Samples.TRACK.play();
            }
            diskActivityCylinder[unit] = lastCylinder;
        }
    }

    private void expireDiskActivity(long now) {
        for (int unit = 0; unit < diskActivityUntil.length; unit++) {
            if (diskActivityUntil[unit] != 0 && diskActivityUntil[unit] <= now) {
                diskActivityUntil[unit] = 0;
                floppies[unit].setActive(false);
            }
        }
    }

    // ========================================================================
    // Main emulation
    // ========================================================================

    @Override
    public void reset() {
        expireDiskActivity(Long.MAX_VALUE);
        java.util.Arrays.fill(diskActivityCylinder, 0);
        cycleCount = audioCount = 0;
        vdpCycleAccum = 0;
        ppiPortC = 0;
        irqPending = 0;
        kanjiAddress1 = 0;
        kanjiAddress2 = 0x20000;
        super.reset();
        memory.reset();
        vdp.reset();
        v9990.reset();
        keyboard.reset();
        rtc.reset();
        if (fdc != null) fdc.reset();
        psg.reset();
        psg.getSoundPlayer().resync();
    }

    @Override
    public void dispose() {
        super.dispose();
        expireDiskActivity(Long.MAX_VALUE);
        psg.getSoundPlayer().dispose();
    }

    @Override
    public void cycle() {
        vdpCycleAccum += VDP_CYCLES_PER_CPU;
        while (vdpCycleAccum >= 2) {
            vdp.cycle();
            v9990.cycle();
            vdpCycleAccum -= 2;
        }

        if ((cycleCount & 1) == 0) {
            psg.cycle();
            if ((audioCount += audioAdd) >= AUDIO_TEST) {
                psg.writeAudio();
                audioCount -= AUDIO_TEST;
            }
        }

        if (fdc != null) fdc.cycle();
        if ((cycleCount & 1023) == 0) expireDiskActivity(z80.getCycles());
        cycleCount++;
    }

    public void vSync() {
        if (frameSkip == 0) {
            if (v9990.isOutputActive()) {
                display.setBorderColor(v9990.getBackdropColor());
                int[] vdpPix = vdp.getPixels();
                int[] v9990Pix = v9990.getPixels();
                if (vdpPix != null && v9990Pix != null) {
                    System.arraycopy(
                            v9990Pix, 0, vdpPix, 0, Math.min(vdpPix.length, v9990Pix.length));
                }
            } else {
                display.setBorderColor(vdp.getBackdropColor());
            }
            display.updateImage(true);
        }
        syncProcessor();
    }

    // ========================================================================
    // IRQ management
    // ========================================================================

    public void setIRQ(int irq) {
        irqPending |= irq;
        if (irqPending != 0) z80.setInterrupt(1);
    }

    public void clearIRQ(int irq) {
        irqPending &= ~irq;
        if (irqPending == 0) z80.clearInterrupt(1);
    }

    // ========================================================================
    // I/O Ports
    // ========================================================================

    @Override
    public int readPort(int port) {
        if (port == -1) return readJoystickKeyboard();
        int p = port & 0xFF;

        if (p >= 0x60 && p <= 0x6F) {
            return v9990.readPort(p);
        }

        switch (p) {
            case 0x98:
                return vdp.readVRAM();
            case 0x99:
                return vdp.readStatus();
            case 0x9A:
            case 0x9B:
                return 0xFF;

            case 0xA0:
            case 0xA1:
                return 0xFF;
            case 0xA2:
                return readPSGData();
            case 0xA3:
                return 0xFF;

            case 0xA8:
                return memory.pslReg & 0xFF;
            case 0xA9:
                return keyboard.readRow(ppiPortC & 0x0F);
            case 0xAA:
                return ppiPortC;
            case 0xAB:
                return 0xFF;

            case 0x90:
                return 0xFD;

            case 0xB5:
                return rtc.readRegister();

            case 0xD9:
                {
                    int res =
                            (kanjiRom != null && kanjiAddress1 < kanjiRom.length)
                                    ? (kanjiRom[kanjiAddress1] & 0xFF)
                                    : 0xFF;
                    kanjiAddress1 = (kanjiAddress1 & 0x1FFE0) | ((kanjiAddress1 + 1) & 0x1F);
                    return res;
                }
            case 0xDB:
                {
                    int res =
                            (kanjiRom != null && kanjiAddress2 < kanjiRom.length)
                                    ? (kanjiRom[kanjiAddress2] & 0xFF)
                                    : 0xFF;
                    kanjiAddress2 = (kanjiAddress2 & 0x3FFE0) | ((kanjiAddress2 + 1) & 0x1F);
                    return res;
                }

            case 0xFC:
            case 0xFD:
            case 0xFE:
            case 0xFF:
                {
                    int slot = p - 0xFC;
                    return memory.getRAMMapperPage(slot) | memory.getRAMUnusedBits();
                }
        }
        return 0xFF;
    }

    @Override
    public void writePort(int port, int value) {
        int p = port & 0xFF;
        value &= 0xFF;

        if (p >= 0x60 && p <= 0x6F) {
            v9990.writePort(p, value);
            return;
        }

        switch (p) {
            case 0x98:
                vdp.writeVRAM(value);
                return;
            case 0x99:
                vdp.writeControl(value);
                return;
            case 0x9A:
                vdp.writePalette(value);
                return;
            case 0x9B:
                vdp.writeIndirect(value);
                return;

            case 0xA0:
                psg.setSelectedRegister(value);
                return;
            case 0xA1:
                psg.writeRegister(value);
                return;

            case 0xA8:
                memory.setPrimarySlots(value);
                return;
            case 0xA9:
                return;
            case 0xAA:
                writePPIPortC(value);
                return;
            case 0xAB:
                writePPIControl(value);
                return;

            case 0x91:
                return;

            case 0xB4:
                rtc.selectRegister(value & 0x0F);
                return;
            case 0xB5:
                rtc.writeRegister(value);
                return;

            case 0xD8:
                kanjiAddress1 = (kanjiAddress1 & 0x1F800) | ((value & 0x3F) << 5);
                return;
            case 0xD9:
                kanjiAddress1 = ((value & 0x3F) << 11) | (kanjiAddress1 & 0x007E0);
                return;
            case 0xDA:
                kanjiAddress2 = (kanjiAddress2 & 0x3F800) | ((value & 0x3F) << 5);
                return;
            case 0xDB:
                kanjiAddress2 = 0x20000 | ((value & 0x3F) << 11) | (kanjiAddress2 & 0x007E0);
                return;

            case 0xFC:
            case 0xFD:
            case 0xFE:
            case 0xFF:
                memory.setRAMMapperPage(p - 0xFC, value);
                return;
        }
    }

    protected int readPSGData() {
        int l = psg.getSelectedRegister();
        if (l == 14) return readJoystickKeyboard();
        if (l == 15) return psg.getRegister(15) & 0xF0;
        return psg.readRegister();
    }

    protected int readJoystickKeyboard() {
        int r15 = psg.getRegister(15);
        return ((r15 & 0x40) == 0) ? keyboard.readJoystick1() : keyboard.readJoystick2();
    }

    protected void writePPIPortC(int value) {
        ppiPortC = value;
    }

    protected void writePPIControl(int value) {
        if ((value & 0x80) != 0) return;
        int bit = (value >> 1) & 0x07;
        if ((value & 0x01) != 0) ppiPortC |= (1 << bit);
        else ppiPortC &= ~(1 << bit);
    }

    // ========================================================================
    // Display / Input
    // ========================================================================

    @Override
    public void setPalette(int index) {}

    @Override
    public void setDisplay(Display v) {
        super.setDisplay(v);
        if (vdp != null) vdp.setDisplay(v);
    }

    @Override
    public void setFrameSkip(int v) {
        super.setFrameSkip(v);
        if (vdp != null) vdp.setRendering(v == 0);
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    @Override
    public Processor getProcessor() {
        return z80;
    }

    @Override
    public Dimension getDisplaySize(boolean l) {
        return vdp.getDisplaySize(l);
    }

    @Override
    public Dimension getDisplayScale(boolean l) {
        return l ? Display.SCALE_2 : Display.SCALE_1;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    public void keyPressed(KeyEvent e) {
        keyboard.keyPressed(e.getKeyCode());
    }

    @Override
    public void keyReleased(KeyEvent e) {
        keyboard.keyReleased(e.getKeyCode());
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    // ========================================================================
    // File loading
    // ========================================================================

    public void mountFloppy(int slot, String path) throws java.io.IOException {
        if (!loadDiskImage(path, getFile(path), slot))
            throw new java.io.IOException("Could not insert disk in MSX drive " + slot);
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] d = getFile(name);
        if (d != null && d.length > 0) {
            String l = name.toLowerCase();
            if (l.endsWith(".rom") || l.endsWith(".bin") || l.endsWith(".mx2")) {
                memory.loadCartridge(0, d);
                reset();
            } else if (l.endsWith(".dsk")) {
                // Keep the machine alive when the user swaps a disk.  Software
                // may be waiting inside a loader and must see only the drive's
                // disk-change state, just like on real hardware.
                loadDiskImage(name, d, 0);
            }
        }
        psg.getSoundPlayer().resync();
    }

    protected boolean loadDiskImage(String name, byte[] data, int drive) {
        if (!hasDiskROM || fdc == null || drive < 0 || drive >= floppies.length) return false;
        try {
            jemu.system.msx.MSXDiscImage disc = new jemu.system.msx.MSXDiscImage(name, data);
            floppies[drive].setDisc(Drive.BOTH_HEADS, disc);
            System.out.println(
                    "Disk loaded in drive "
                            + drive
                            + ": "
                            + name
                            + " ("
                            + data.length
                            + " bytes, "
                            + disc.getTracks()
                            + "T "
                            + disc.getSides()
                            + "S "
                            + disc.getSectorsPerTrack()
                            + "SPT, "
                            + disc.getTotalSectors()
                            + " total sectors)");
            return true;
        } catch (Exception e) {
            System.out.println("Disk error: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public Drive[] getFloppyDrives() {
        return hasDiskROM ? floppies : null;
    }

    public VDP getVDP() {
        return vdp;
    }

    public V9990 getV9990() {
        return v9990;
    }

    public int getBorderColor() {
        return vdp.getBackdropColor();
    }
}
