/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Apple IIGS hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iigs;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import jemu.core.*;
import jemu.core.device.sound.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.storage.floppy.*;
import jemu.ui.*;
import jemu.util.diss.*;

/** Apple IIGS Emulator. */
public class AppleIIGS extends Computer {

    protected static final int CYCLES_PER_SECOND_SLOW = 1022727;
    protected static final int CYCLES_PER_SECOND_FAST = 2800000;

    protected static final int FRAME_EVENT = 0;
    protected static final int AUDIO_TEST = 0x40000000;
    protected static final boolean USE_FLOPPY = true;
    protected static final boolean DEBUG_DISK =
            Boolean.getBoolean("jemu.iigs.traceDisk"); // Debug-Ausgaben
    protected IIGSIWMController iwm;
    protected W65C816 cpu;
    protected AppleIIGSMemory memory;
    protected AppleIIGSVideo video;
    protected AppleIIGSKeyboard keyboard;
    protected ADBController adb;
    protected EnsoniqDOC sound;
    protected IIGSDiskII disk525; // 5.25" Disk II Controller
    protected IIGSSmartPort smartPort; // 3.5" SmartPort Controller

    protected Disassembler disassembler = new Diss65816();

    protected SoundPlayer player = SoundUtil.getSoundPlayer(false);
    protected int soundUpdate = 0;
    protected int audioAdd;

    protected long cycles = 0;
    protected boolean fastMode = true;

    protected boolean vblInterruptEnabled = false;
    private boolean quarterSecondInterruptEnabled;
    protected boolean oneSecondInterruptEnabled = false;
    protected boolean scanLineInterruptEnabled = false;

    protected final IIGSClock clock = new IIGSClock();
    protected boolean speakerState = false;
    protected byte soundByte = 0;

    // Debug
    protected long lastDiskAccessCycle = 0;

    public AppleIIGS(String name) {
        super(name);

        cpu = new W65C816(CYCLES_PER_SECOND_FAST);
        memory = new AppleIIGSMemory();
        keyboard = new AppleIIGSKeyboard();
        adb = new ADBController();
        sound = new EnsoniqDOC(player);
        disk525 = new IIGSDiskII();
        smartPort = new IIGSSmartPort();
        iwm = new IIGSIWMController(disk525, smartPort); // NEU
        video = (AppleIIGSVideo) addDevice(new AppleIIGSVideo(this, FRAME_EVENT), "VIDEO");

        adb.setKeyboard(keyboard);

        audioAdd = player.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND_FAST);

        cpu.setMemoryDevice(this);
        cpu.setCycleDevice(this);

        memory.setCPU(cpu);

        setBasePath("iigs");
    }

    public int getBorderColor() {
        int rgb = video.masterPalette[AppleIIGSVideo.LORES_COLORS[video.borderColor]];
        display.setBorderColor(rgb);
        return rgb;
    }

    @Override
    public Drive[] getFloppyDrives() {
        return new Drive[] {disk525.getDrive(0), disk525.getDrive(1)};
    }

    @Override
    public void initialise() {
        // ROM laden
        byte[] rom = null;
        for (String candidate :
                new String[] {"Rom03gd", "APPLE2GS.ROM2", "xgs.rom", "APPLE2GS.ROM"}) {
            if (hasRom(romPath + candidate)) {
                rom = getRom(romPath + candidate);
                break;
            }
        }

        if (rom != null) {
            memory.loadROM(rom);
            System.out.println("IIGS ROM loaded: " + rom.length + " bytes");
        } else {
            System.err.println("ERROR: Could not load IIGS ROM!");
        }

        // Disk II ROM für Slot 6 laden
        if (USE_FLOPPY) {
            byte[] diskROM = getRom(romPath + "DISK2.ROM");
            if (diskROM == null) {
                diskROM = getRom(romPath + "disk2.rom");
            }
            if (diskROM == null) {
                diskROM = getRom(romPath + "DISK_II.ROM");
            }
            if (diskROM != null) {
                memory.loadSlotROM(6, diskROM);
                System.out.println("Disk II ROM loaded for slot 6");
            } else {
                System.err.println("WARNING: Disk II ROM not found!");
                // Versuche internes ROM zu verwenden (IIGS hat eingebautes Disk II ROM)
            }
        }

        video.setMemory(memory);
        setTimer(player);
        super.initialise();
        player.play();
    }

    @Override
    public void reset() {
        // Reset is called by the UI thread. Never mutate the CPU while it is executing.
        boolean resume = isRunning();
        stop();
        try {
            resetHardware();
        } finally {
            if (resume) start();
        }
    }

    private void resetHardware() {
        speakerState = false;
        soundByte = 0;
        soundUpdate = 0;
        cycles = 0;

        memory.clearRAM();
        memory.reset();
        clock.resetInterface();
        video.reset();
        keyboard.reset();
        adb.reset();
        adb.setKeyboard(keyboard);
        sound.reset();
        disk525.reset();
        iwm.reset();

        fastMode = true;
        cpu.setCyclesPerSecond(CYCLES_PER_SECOND_FAST);
        video.setCPUClock(CYCLES_PER_SECOND_FAST);
        audioAdd = player.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND_FAST);

        vblInterruptEnabled = quarterSecondInterruptEnabled = false;
        scanLineInterruptEnabled = false;
        oneSecondInterruptEnabled = false;

        cpu.reset();

        int resetVector = memory.readResetVector();
        cpu.setPBR(0x00);
        cpu.setPC(resetVector);

        System.out.println("IIGS Reset - PC=$" + Integer.toHexString(resetVector));

        player.resync();
    }

    @Override
    public int readByte(int address) {
        address &= 0xFFFFFF;
        int bank = (address >> 16) & 0xFF;
        int addr16 = address & 0xFFFF;

        // I/O Space $C000-$C0FF
        if (memory.decodesIO(bank) && addr16 >= 0xC000 && addr16 < 0xC100) {
            return handleIORead(addr16);
        }

        // Slot ROM Space $C100-$CFFF
        if (memory.decodesIO(bank) && addr16 >= 0xC100 && addr16 < 0xD000) {
            return handleSlotROMRead(addr16);
        }

        return memory.readByte(address);
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFFFF;
        value &= 0xFF;
        int bank = (address >> 16) & 0xFF;
        int addr16 = address & 0xFFFF;

        if (memory.decodesIO(bank) && addr16 >= 0xC000 && addr16 < 0xC100) {
            handleIOWrite(addr16, value);
            return value;
        }

        return memory.writeByte(address, value);
    }

    /** Behandelt Slot-ROM Lesezugriffe ($C100-$CFFF) */
    protected int handleSlotROMRead(int address) {
        int slot = (address >> 8) & 0x0F;

        // $C100-$C7FF: Slot-spezifische ROMs
        if (address >= 0xC100 && address < 0xC800) {
            slot = (address >> 8) & 0x07;

            // Slot 6: Disk II
            if (slot == 6 && USE_FLOPPY) {
                int data = memory.readSlotROM(address);
                if (DEBUG_DISK && (cycles - lastDiskAccessCycle) > 10000) {
                    System.out.println(
                            "Disk II ROM read: $"
                                    + Integer.toHexString(address)
                                    + " = $"
                                    + Integer.toHexString(data));
                }
                return data;
            }

            return memory.readSlotROM(address);
        }

        // $C800-$CFFF: Expansion ROM space
        if (address >= 0xC800 && address < 0xD000) {
            return memory.readSlotROM(address);
        }

        return 0x00;
    }

    protected int handleIORead(int address) {
        int reg = address & 0xFF;

        // $C031 - DISKREG
        if (reg == 0x31) {
            return iwm.readDiskReg();
        }

        // IWM/Disk II I/O: $C0E0-$C0EF
        if (reg >= 0xE0 && reg <= 0xEF) {
            return iwm.readRegister(address); // Durch IWM leiten
        }

        // SmartPort Slot 5: $C0C0-$C0CF
        if (reg >= 0xC0 && reg < 0xD0) {
            return smartPort.readRegister(reg);
        }
        // Disk II I/O: $C0E0-$C0EF (Slot 6)
        if (reg >= 0xE0 && reg <= 0xEF && USE_FLOPPY) {
            int result = disk525.readRegister(address);
            if (DEBUG_DISK) {
                if ((cycles - lastDiskAccessCycle) > 1000) {
                    System.out.println(
                            "Disk II read $C0"
                                    + Integer.toHexString(reg)
                                    + " = $"
                                    + Integer.toHexString(result)
                                    + " motor="
                                    + disk525.isMotorOn()
                                    + " drive="
                                    + disk525.getCurrentDrive()
                                    + " track="
                                    + disk525.getCurrentTrack(disk525.getCurrentDrive()));
                }
                lastDiskAccessCycle = cycles;
            }
            return result;
        }

        switch (reg) {
                // Keyboard
            case 0x00:
                return keyboard.read();

            case 0x10:
                keyboard.clearStrobe();
                return keyboard.read() & 0x7F;

                // Soft switch reads (status)
            case 0x11:
                return memory.isLCBank2() ? 0x80 : 0x00;
            case 0x12:
                return memory.isLCRead() ? 0x80 : 0x00;
            case 0x13:
                return memory.isAuxRead() ? 0x80 : 0x00;
            case 0x14:
                return memory.isAuxWrite() ? 0x80 : 0x00;
            case 0x15:
                return memory.isSlotCXROM() ? 0x80 : 0x00;
            case 0x16:
                return memory.isAltZP() ? 0x80 : 0x00;
            case 0x17:
                return memory.isSlotC3ROM() ? 0x80 : 0x00;
            case 0x18:
                return memory.is80Store() ? 0x80 : 0x00;
            case 0x19:
                return video.isVBL() ? 0x80 : 0x00;
            case 0x1A:
                return video.isTextMode() ? 0x80 : 0x00;
            case 0x1B:
                return video.isMixedMode() ? 0x80 : 0x00;
            case 0x1C:
                return video.isPage2() ? 0x80 : 0x00;
            case 0x1D:
                return video.isHiRes() ? 0x80 : 0x00;
            case 0x1E:
                return memory.isAltCharSet() ? 0x80 : 0x00;
            case 0x1F:
                return memory.is80Col() ? 0x80 : 0x00;

                // ADB Registers
            case 0x26:
                return adb.readData();
            case 0x27:
                return adb.readStatus();

                // NEWVIDEO Register
            case 0x29:
                return video.getNewVideoReg();

                // C023 contains the IIgs scan-line / one-second interrupt enables and flags.
            case 0x23:
                int intStatus =
                        (scanLineInterruptEnabled ? 2 : 0) | (oneSecondInterruptEnabled ? 4 : 0);
                if (video.isScanLineInterrupt()) intStatus |= 0x20;
                if (video.isOneSecondInterrupt()) intStatus |= 0x40;
                if ((intStatus & 0x22) == 0x22 || (intStatus & 0x44) == 0x44) intStatus |= 0x80;
                return intStatus;
            case 0x41:
                return (vblInterruptEnabled ? 8 : 0) | (quarterSecondInterruptEnabled ? 16 : 0);
            case 0x46:
                return (video.isVBLInterrupt() ? 8 : 0) | (video.quarterSecondInterrupt ? 16 : 0);
            case 0x47:
                video.clearVBLInterrupt();
                video.quarterSecondInterrupt = false;
                updateIRQ();
                return 0;

            case 0x24:
                return keyboard.getMouseData();

            case 0x2D:
                return memory.getSlotROMMask();
            case 0x22:
                return video.getTextColor();
            case 0x34:
                return clock.readControl();
            case 0x33:
                return clock.readData();

            case 0x2E:
                return video.getVerticalRegister();

            case 0x2F:
                return video.getHorizontalRegister();

            case 0x31:
                return 0x00; // 3.5" disk status

            case 0x35:
                return memory.getShadowReg();

            case 0x36:
                return fastMode ? 0x80 : 0x00;

            case 0x68:
                return memory.getStateReg();

            case 0x3C:
                return sound.readControl();
            case 0x3D:
                return sound.readData();
            case 0x3E:
                return sound.getAddressLow();
            case 0x3F:
                return sound.getAddressHigh();

            case 0x61:
                return keyboard.getButton0() ? 0x80 : 0x00;
            case 0x62:
                return keyboard.getButton1() ? 0x80 : 0x00;
            case 0x63:
                return keyboard.getButton2() ? 0x80 : 0x00;

            case 0x64:
            case 0x65:
            case 0x66:
            case 0x67:
                return keyboard.getPaddle(reg - 0x64);

            case 0x70:
                keyboard.triggerPaddles();
                return 0x00;

            default:
                // Speaker toggle $C030-$C03F
                if (reg == 0x30) {
                    toggleSpeaker();
                    return 0x00;
                }

                // Video soft switches $C050-$C05F
                if (reg >= 0x50 && reg < 0x60) {
                    handleVideoSwitch(reg);
                    return video.isVBL() ? 0x80 : 0x00;
                }

                // Language card $C080-$C08F
                if (reg >= 0x80 && reg < 0x90) {
                    memory.handleBankSwitch(reg);
                    return 0x00;
                }

                // Slot 5 SmartPort $C0C0-$C0CF
                if (reg >= 0xC0 && reg < 0xD0) {
                    return smartPort.readRegister(reg);
                }

                return 0x00;
        }
    }

    protected void handleIOWrite(int address, int value) {
        int reg = address & 0xFF;
        value &= 0xFF;

        // $C031 - DISKREG
        if (reg == 0x31) {
            iwm.writeDiskReg(value);
            return;
        }

        // IWM/Disk II I/O: $C0E0-$C0EF
        if (reg >= 0xE0 && reg <= 0xEF) {
            iwm.writeRegister(address, value);
            return;
        }

        // SmartPort Slot 5: $C0C0-$C0CF
        if (reg >= 0xC0 && reg < 0xD0) {
            smartPort.writeRegister(reg, value);
            return;
        }

        // Disk II I/O: $C0E0-$C0EF (Slot 6)
        if (reg >= 0xE0 && reg <= 0xEF && USE_FLOPPY) {
            if (DEBUG_DISK) {
                System.out.println(
                        "Disk II write $C0"
                                + Integer.toHexString(reg)
                                + " = $"
                                + Integer.toHexString(value));
            }
            disk525.writeRegister(address, value);
            return;
        }

        // Soft switches $C000-$C00F
        if (reg < 0x10) {
            handleSoftSwitch(reg);
            return;
        }

        switch (reg) {
            case 0x10:
                keyboard.clearStrobe();
                return;

            case 0x22:
                video.setTextColor(value);
                return;
            case 0x41:
                vblInterruptEnabled = (value & 8) != 0;
                quarterSecondInterruptEnabled = (value & 16) != 0;
                updateIRQ();
                return;
            case 0x23:
                scanLineInterruptEnabled = (value & 2) != 0;
                oneSecondInterruptEnabled = (value & 4) != 0;
                updateIRQ();
                return;
            case 0x32:
                if ((value & 0x20) == 0) video.clearScanLineInterrupt();
                if ((value & 0x40) == 0) video.clearOneSecondInterrupt();
                updateIRQ();
                return;
            case 0x47:
                video.clearVBLInterrupt();
                video.quarterSecondInterrupt = false;
                updateIRQ();
                return;

            case 0x26:
                adb.writeData(value);
                return;

            case 0x27:
                adb.writeStatus(value);
                return;

            case 0x29:
                video.setNewVideoReg(value);
                return;
            case 0x2D:
                memory.setSlotROMMask(value);
                return;
            case 0x33:
                clock.writeData(value);
                return;
            case 0x34:
                clock.writeControl(value);
                video.setBorderColor(value);
                return;

            case 0x35:
                memory.setShadowReg(value);
                return;

            case 0x36:
                boolean newFastMode = (value & 0x80) != 0;
                if (newFastMode != fastMode) {
                    fastMode = newFastMode;
                    int speed = fastMode ? CYCLES_PER_SECOND_FAST : CYCLES_PER_SECOND_SLOW;
                    cpu.setCyclesPerSecond(speed);
                    video.setCPUClock(speed);
                    audioAdd = player.getClockAdder(AUDIO_TEST, speed);
                }
                return;

            case 0x3C:
                sound.writeControl(value);
                return;
            case 0x3D:
                sound.writeData(value);
                return;
            case 0x3E:
                sound.setAddressLow(value);
                return;
            case 0x3F:
                sound.setAddressHigh(value);
                return;

            case 0x68:
                memory.setStateReg(value);
                memory.setAltZP((value & 0x80) != 0);
                memory.setPage2((value & 0x40) != 0);
                video.setPage2((value & 0x40) != 0);
                memory.setAuxRead((value & 0x20) != 0);
                memory.setAuxWrite((value & 0x10) != 0);
                memory.setSlotCXROM((value & 0x01) != 0);
                return;

            case 0x70:
                keyboard.triggerPaddles();
                return;

            default:
                if (reg == 0x30) {
                    toggleSpeaker();
                    return;
                }
                if (reg >= 0x50 && reg < 0x60) {
                    handleVideoSwitch(reg);
                    return;
                }
                if (reg >= 0x80 && reg < 0x90) {
                    memory.handleBankSwitch(reg);
                    return;
                }
                if (reg >= 0xC0 && reg < 0xD0) {
                    smartPort.writeRegister(reg, value);
                    return;
                }
        }
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase();

        System.out.println("Loading file: " + name);

        if (lower.endsWith(".dsk") || lower.endsWith(".do")) {
            // 5.25" DOS order disk
            System.out.println("Loading as 5.25\" DSK/DO image");
            disk525.loadDisk(0, name);
        } else if (lower.endsWith(".po")) {
            // ProDOS order - könnte 5.25" oder 3.5" sein
            File f = new File(name);
            long size = f.length();
            System.out.println("Loading .po file, size=" + size);

            if (size == 143360) {
                // 5.25" ProDOS order
                System.out.println("  -> 5.25\" ProDOS order disk");
                disk525.loadDisk(0, name);
            } else if (size == 819200) {
                // 3.5" 800K disk
                System.out.println("  -> 3.5\" 800K disk (SmartPort)");
                smartPort.loadDisk(0, name);
            } else {
                System.err.println("  -> Unknown .po size, trying as 5.25\"");
                disk525.loadDisk(0, name);
            }
        } else if (lower.endsWith(".2mg") || lower.endsWith(".2img")) {
            // 2IMG format - prüfe Header
            System.out.println("Loading as 2IMG image");
            disk525.loadDisk(0, name); // IIGSDiskII kann 2IMG parsen
        } else if (lower.endsWith(".nib")) {
            // Pre-nibblized 5.25" disk
            System.out.println("Loading as NIB image");
            disk525.loadDisk(0, name);
        } else {
            loadBinary(name);
        }

        player.resync();
    }

    protected void handleSoftSwitch(int reg) {
        switch (reg) {
            case 0x00:
                memory.set80Store(false);
                break;
            case 0x01:
                memory.set80Store(true);
                break;
            case 0x02:
                memory.setAuxRead(false);
                break;
            case 0x03:
                memory.setAuxRead(true);
                break;
            case 0x04:
                memory.setAuxWrite(false);
                break;
            case 0x05:
                memory.setAuxWrite(true);
                break;
            case 0x06:
                memory.setSlotCXROM(false);
                break;
            case 0x07:
                memory.setSlotCXROM(true);
                break;
            case 0x08:
                memory.setAltZP(false);
                break;
            case 0x09:
                memory.setAltZP(true);
                break;
            case 0x0A:
                memory.setSlotC3ROM(false);
                break;
            case 0x0B:
                memory.setSlotC3ROM(true);
                break;
            case 0x0C:
                memory.set80Col(false);
                video.set80Col(false);
                break;
            case 0x0D:
                memory.set80Col(true);
                video.set80Col(true);
                break;
            case 0x0E:
                memory.setAltCharSet(false);
                break;
            case 0x0F:
                memory.setAltCharSet(true);
                break;
        }
    }

    protected void handleVideoSwitch(int reg) {
        switch (reg) {
            case 0x50:
                video.setTextMode(false);
                break;
            case 0x51:
                video.setTextMode(true);
                break;
            case 0x52:
                video.setMixedMode(false);
                break;
            case 0x53:
                video.setMixedMode(true);
                break;
            case 0x54:
                video.setPage2(false);
                memory.setPage2(false);
                break;
            case 0x55:
                video.setPage2(true);
                memory.setPage2(true);
                break;
            case 0x56:
                video.setHiRes(false);
                memory.setHires(false);
                break;
            case 0x57:
                video.setHiRes(true);
                memory.setHires(true);
                break;
            case 0x5E:
                video.setDHires(true);
                break;
            case 0x5F:
                video.setDHires(false);
                break;
        }
    }

    protected void toggleSpeaker() {
        speakerState = !speakerState;
        soundByte = speakerState ? (byte) 0x3F : (byte) 0x00;
    }

    @Override
    public void cycle() {
        cycles++;
        video.cycle();
        keyboard.update();
        adb.update();
        disk525.cycle();
        soundUpdate += audioAdd;
        if ((soundUpdate & AUDIO_TEST) != 0) {
            soundUpdate -= AUDIO_TEST;
            int ensoniqSample = sound.generateSample();
            int mixed = (soundByte + ensoniqSample) / 2;
            player.writeMono((byte) mixed);
        }

        updateIRQ();
    }

    private void updateIRQ() {
        cpu.setIRQ(
                (vblInterruptEnabled && video.isVBLInterrupt())
                        || (quarterSecondInterruptEnabled && video.quarterSecondInterrupt)
                        || (scanLineInterruptEnabled && video.isScanLineInterrupt())
                        || (oneSecondInterruptEnabled && video.isOneSecondInterrupt()));
    }

    @Override
    public void dispose() {
        super.dispose();
        player.dispose();
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        video.setDisplay(value);
    }

    public void vSync() {
        if (frameSkip == 0) {
            display.setStretchToScale(true);
            getBorderColor();
            display.updateImage(true);
        }
        syncProcessor();
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return video.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_1X2 : Display.SCALE_1;
    }

    @Override
    public int event(int id) {
        if (id == FRAME_EVENT) {
            vSync();
        }
        return 0;
    }

    @Override
    public AppleIIGSMemory getMemory() {
        return memory;
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    public void keyPressed(KeyEvent e) {
        keyboard.keyPressed(e.getKeyCode(), e.isShiftDown(), e.isControlDown());
        adb.keyPressed(e.getKeyCode());
    }

    @Override
    public void keyReleased(KeyEvent e) {
        keyboard.keyReleased(e.getKeyCode());
        adb.keyReleased(e.getKeyCode());
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    public void loadDiskImage(int drive, String filename) throws Exception {
        disk525.loadDisk(drive, filename);
    }

    public void loadBinary(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                baos.write(buffer, 0, read);
            }
            byte[] data = baos.toByteArray();

            int loadAddr = 0x2000;
            for (int i = 0; i < data.length; i++) {
                memory.writeByte(loadAddr + i, data[i] & 0xFF);
            }
        } finally {
            in.close();
        }
    }

    @Override
    public void setPalette(int index) {
        video.setPalette(index);
    }
}
