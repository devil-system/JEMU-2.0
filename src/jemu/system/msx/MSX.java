/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates MSX hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx;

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

public class MSX extends Computer implements Z80.CpuExtensionHandler {

    // Standard MSX Z80 clock: 10.738635 MHz master clock divided by three.
    protected static final int CYCLES_PER_SECOND = 3579545;
    protected static final int AUDIO_TEST = 0x40000000;

    protected Z80 z80 = new Z80(CYCLES_PER_SECOND);
    protected MSXMemory memory = new MSXMemory();
    protected TMS9918 vdp;
    protected AY_3_8910 psg = (AY_3_8910) addDevice(new AY_3_8910());
    protected MSXKeyboard keyboard = new MSXKeyboard();
    protected Disassembler disassembler = new DissZ80();

    protected WD2793 fdc = null;
    protected Drive[] floppies = new Drive[2];
    protected boolean hasDiskROM = false;

    // Disk BIOS patches
    protected java.util.HashMap<Integer, Integer> diskPatchMap = new java.util.HashMap<>();

    public static final int EXT_DISKIO = 0xE4;
    public static final int EXT_DSKCHG = 0xE5;
    public static final int EXT_GETDPB = 0xE6;
    public static final int EXT_CHOICE = 0xE0;
    public static final int EXT_DSKFMT = 0xE8;
    public static final int EXT_MTOFF = 0xEA;

    protected static final int[][] MEDIA_TYPE_DPB = {
        {0xF8, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0xC2, 0x00, 0x02, 0x00, 0x00},
        {0xF9, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0x84, 0x05, 0x03, 0x00, 0x00},
        {0xFA, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0xAE, 0x00, 0x02, 0x00, 0x00},
        {0xFB, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0x5C, 0x05, 0x03, 0x00, 0x00},
        {0xFC, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0x60, 0x00, 0x02, 0x00, 0x00},
        {0xFD, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0xC0, 0x02, 0x03, 0x00, 0x00},
        {0xFE, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0x56, 0x00, 0x02, 0x00, 0x00},
        {0xFF, 0x02, 0x0F, 0x04, 0x01, 0x02, 0x01, 0x02, 0x70, 0x00, 0xAC, 0x02, 0x03, 0x00, 0x00}
    };

    protected int audioAdd, audioCount = 0, cycleCount = 0;
    protected static final int VDP_CYCLES_PER_CPU = 3;
    protected int vdpCycleAccum = 0;
    protected int ppiPortC = 0;
    protected boolean debugMode = false;

    public int getBorderColor() {
        display.setBorderColor(vdp.PALETTE[0]);
        return vdp.PALETTE[0];
    }

    public MSX(String name) {
        super(name);

        vdp = new TMS9918(this);
        addDevice(vdp);

        z80.setMemoryDevice(memory);
        z80.setCycleDevice(this);
        z80.setCpuExtensionHandler(this);

        psg.setClockSpeed(CYCLES_PER_SECOND / 2);
        psg.setReadDevice(AY_3_8910.PORT_A, this, -1);
        audioAdd = psg.getSoundPlayer().getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND / 2);

        z80.addInputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));

        setBasePath("msx");
    }

    @Override
    public void initialise() {
        byte[] bios = loadBIOS();
        if (bios != null) {
            memory.setBIOS(bios);
        } else {
            System.out.println("ERROR: No BIOS ROM found!");
        }

        byte[] diskRom = loadDiskROM();
        if (diskRom != null) {
            initializeFDC();
            memory.setDiskROM(diskRom);
            hasDiskROM = true;
            patchDiskROM(diskRom);
            System.out.println("Disk system initialized with BIOS-level patching");
        }

        vdp.reset();
        setTimer(psg.getSoundPlayer());
        super.initialise();
        psg.getSoundPlayer().play();

        System.out.println("=== MSX Memory Configuration ===");
        System.out.println(memory.getSlotInfo());
        System.out.println("================================");
    }

    protected byte[] loadBIOS() {
        String[] names = {"MSX.ROM", "msx.rom", "MSX1.ROM", "BIOS.ROM"};
        for (String name : names) {
            byte[] bios = getRom(romPath + name);
            if (bios != null && bios.length >= 0x8000) {
                System.out.println("Loaded BIOS: " + name + " (" + bios.length + " bytes)");
                return bios;
            }
        }
        return null;
    }

    protected byte[] loadDiskROM() {
        String[] names = {"DISK.ROM", "disk.rom", "FDD.ROM"};
        for (String name : names) {
            byte[] rom = getRom(romPath + name);
            if (rom != null && rom.length >= 0x4000) {
                System.out.println("Loaded Disk ROM: " + name + " (" + rom.length + " bytes)");
                return rom;
            }
        }
        return null;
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

            memory.patchDiskROMAddress(targetAddr);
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

    // ========================================================================
    // CPU Extension Handler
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
     * DSKIO for MSX1: Read/write sectors.
     *
     * <p>MSX1 has a simple flat RAM in slot 3. The transfer address (HL) points into that RAM. We
     * write directly to slot 3's memory array.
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

        // MSX1: RAM is always slot 3, direct access
        byte[] ram = memory.getRAM();

        if (isWrite) {
            byte[] data = new byte[numSectors * 512];
            for (int i = 0; i < data.length; i++) {
                data[i] = ram[(transferAddr + i) & 0xFFFF];
            }

            boolean ok = fdc.writeSectorsLBA(driveNum, logicalSector, numSectors, data);
            if (ok) {
                z80.setB(0);
                z80.setF(flags & ~Z80.FC);
            } else {
                z80.setA(10);
                z80.setB(numSectors);
                z80.setF(flags | Z80.FC);
            }
        } else {
            byte[] data = fdc.readSectorsLBA(driveNum, logicalSector, numSectors);
            if (data != null) {
                for (int i = 0; i < data.length; i++) {
                    ram[(transferAddr + i) & 0xFFFF] = data[i];
                }
                z80.setB(0);
                z80.setF(flags & ~Z80.FC);
            } else {
                z80.setA(8);
                z80.setB(numSectors);
                z80.setF(flags | Z80.FC);
            }
        }
    }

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

        byte[] bootSector = fdc.readSectorsLBA(driveNum, 0, 1);
        if (bootSector != null && bootSector.length > 21) {
            int diskMediaDesc = bootSector[21] & 0xFF;
            if (diskMediaDesc >= 0xF8) {
                fillDPB(dpbAddr + 1, driveNum, diskMediaDesc);
            }
        }

        z80.setB(changed ? 0xFF : 1);
        z80.setF(flags & ~Z80.FC);
    }

    protected void handleGETDPB() {
        int flags = z80.getF();
        int driveNum = z80.getA();
        // GETDPB receives the first FAT byte in B and the media descriptor in C.
        int mediaDesc = z80.getC();
        int dpbAddr = z80.getHL();

        if (mediaDesc < 0xF8) {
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

    /** Fill DPB directly into RAM (slot 3) for MSX1. */
    protected void fillDPB(int addr, int driveNum, int mediaDesc) {
        int[] dpb = MSXDiskParameterBlock.build(fdc, driveNum, mediaDesc);
        byte[] ram = memory.getRAM();
        for (int i = 0; i < dpb.length; i++) {
            ram[(addr + i) & 0xFFFF] = (byte) (dpb[i] & 0xFF);
        }
    }

    protected void handleCHOICE() {
        z80.setHL(0);
    }

    protected void handleDSKFMT() {
        z80.setF(z80.getF() & ~Z80.FC);
    }

    protected void handleMTOFF() {}

    // ========================================================================
    // Main emulation
    // ========================================================================

    @Override
    public void reset() {
        cycleCount = audioCount = 0;
        vdpCycleAccum = 0;
        ppiPortC = 0;
        super.reset();
        memory.reset();
        vdp.reset();
        keyboard.reset();
        if (fdc != null) fdc.reset();
        psg.reset();
        psg.getSoundPlayer().resync();
    }

    @Override
    public void dispose() {
        super.dispose();
        psg.getSoundPlayer().dispose();
    }

    @Override
    public void cycle() {
        vdpCycleAccum += VDP_CYCLES_PER_CPU;
        while (vdpCycleAccum >= 2) {
            vdp.cycle();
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
        cycleCount++;
    }

    public void vSync() {
        updateVDPInterrupt();
        if (frameSkip == 0) {
            getBorderColor();
            display.updateImage(true);
        }
        syncProcessor();
    }

    public void clearVDPInterrupt() {
        z80.clearInterrupt(1);
    }

    public void updateVDPInterrupt() {
        if (vdp != null && vdp.isInterruptRequested()) z80.setInterrupt(1);
        else z80.clearInterrupt(1);
    }

    // ========================================================================
    // I/O Ports
    // ========================================================================

    @Override
    public int readPort(int port) {
        if (port == -1) return readJoystickKeyboard();
        int p = port & 0xFF;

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
                return memory.getSlotSelect();
            case 0xA9:
                return keyboard.readRow();
            case 0xAA:
                return ppiPortC;
            case 0xAB:
                return 0xFF;
            case 0x90:
                return 0xFD;
        }
        return 0xFF;
    }

    @Override
    public void writePort(int port, int value) {
        int p = port & 0xFF;
        value &= 0xFF;

        switch (p) {
            case 0x98:
                vdp.writeVRAM(value);
                return;
            case 0x99:
                vdp.writeControl(value);
                return;
            case 0xA0:
                psg.setSelectedRegister(value);
                return;
            case 0xA1:
                psg.writeRegister(value);
                return;
            case 0xA8:
                memory.setSlotSelect(value);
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
        }
    }

    protected int readPSGData() {
        int l = psg.getSelectedRegister();
        if (l == 14) return readJoystickKeyboard();
        if (l == 15) return psg.getRegister(15) & 0xF0;
        return psg.readRegister();
    }

    protected int readJoystickKeyboard() {
        int psgR15 = psg.getRegister(15);
        return ((psgR15 & 0x40) == 0) ? keyboard.readJoystick1() : keyboard.readJoystick2();
    }

    protected void writePPIPortC(int value) {
        ppiPortC = value;
        keyboard.selectRow(value & 0x0F);
    }

    protected void writePPIControl(int value) {
        if ((value & 0x80) != 0) return;
        int bit = (value >> 1) & 0x07;
        if ((value & 0x01) != 0) ppiPortC |= (1 << bit);
        else ppiPortC &= ~(1 << bit);
        keyboard.selectRow(ppiPortC & 0x0F);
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

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] data = getFile(name);
        if (data != null && data.length > 0) {
            String l = name.toLowerCase();
            if (l.endsWith(".rom") || l.endsWith(".bin")) {
                loadCartridge(name, data);
            } else if (l.endsWith(".dsk")) {
                // A disk change is a drive operation, not a power cycle.  In
                // particular, resetting here destroys the running state of
                // multi-disk software before it can examine the new medium.
                loadDiskImage(name, data, 0);
            }
        }
        psg.getSoundPlayer().resync();
    }

    protected void loadCartridge(String name, byte[] data) {
        System.out.println("Loading cartridge: " + name + " (" + data.length + " bytes)");
        memory.setCartridge(1, data);
        MSXCartridgeMapper mapper = memory.getCartridgeMapper();
        if (mapper != null) System.out.println("  Mapper: " + mapper.getMapperType());
        reset();
    }

    public void setMapperType(MSXCartridgeMapper.MapperType type) {
        memory.setMapperType(type);
        reset();
    }

    protected boolean loadDiskImage(String name, byte[] data, int driveNum) {
        if (!hasDiskROM || fdc == null) {
            System.out.println("Cannot load disk: No disk system");
            return false;
        }
        if (driveNum < 0 || driveNum >= 2) return false;
        try {
            MSXDiscImage disc = new MSXDiscImage(name, data);
            floppies[driveNum].setDisc(Drive.BOTH_HEADS, disc);
            System.out.println(
                    "Disk loaded: "
                            + name
                            + " ("
                            + data.length
                            + " bytes, "
                            + disc.getTracks()
                            + "T "
                            + disc.getSides()
                            + "S "
                            + disc.getSectorsPerTrack()
                            + "SPT)");
            return true;
        } catch (Exception e) {
            System.out.println("Disk error: " + e.getMessage());
            return false;
        }
    }

    public void setDebugMode(boolean debug) {
        this.debugMode = debug;
        memory.setDebug(debug);
    }

    @Override
    public Drive[] getFloppyDrives() {
        return hasDiskROM ? floppies : null;
    }

    public boolean hasDiskSystem() {
        return hasDiskROM;
    }

    public WD2793 getFDC() {
        return fdc;
    }

    public String getMemoryInfo() {
        return memory.getSlotInfo();
    }
}
