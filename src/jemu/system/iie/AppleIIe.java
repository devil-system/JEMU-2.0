/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Apple IIe hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iie;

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

/**
 * Apple IIe Emulator.
 *
 * @author Markus
 */
public class AppleIIe extends Computer {

    protected static final int CYCLES_PER_SECOND = 1022727;
    protected static final int CYCLES_PER_SECOND_TURBO = CYCLES_PER_SECOND * 20;
    protected static final int FRAME_EVENT = 0;
    protected static final int AUDIO_TEST = 0x40000000;
    protected static final boolean USE_FLOPPY = true;

    protected MC6502 cpu = new MC6502(CYCLES_PER_SECOND);
    protected AppleIIeMemory memory = new AppleIIeMemory();
    protected AppleIIeVideo video;
    protected AppleIIeKeyboard keyboard = new AppleIIeKeyboard();
    protected AppleIIeAutoType autoType;
    protected DiskII disk;

    protected Disassembler disassembler = new Diss6502();

    // Sound (1-bit Beeper)
    protected SoundPlayer player = SoundUtil.getSoundPlayer(false);
    protected byte soundByte = 0;
    protected boolean speakerState = false;
    protected int soundUpdate = 0;
    protected int audioAdd;

    protected long cycles = 0;
    protected int videoCycleCount = 0;

    // Soft switches (local state, synced with memory)
    protected boolean text = true;
    protected boolean mixed = false;
    protected boolean page2 = false;
    protected boolean hires = false;

    // === PADDLE / JOYSTICK TIMING ===
    protected boolean[] paddleTriggered = new boolean[4];
    protected int[] paddleCounter = new int[4];
    protected int[] paddleValue = {128, 128, 128, 128}; // Center position

    // Paddle timing: ~3ms for full range (0-255)
    // At ~1MHz, that's about 2800-3000 cycles for 255
    protected static final int PADDLE_CYCLES_PER_UNIT = 11; // ~2816 cycles / 256

    // Debug
    protected boolean debugBoot = true;
    protected int debugCounter = 0;

    public int getBorderColor() {
        display.setBorderColor(video.hiresIndexToColor(0));
        return video.hiresIndexToColor(0);
    }

    public AppleIIe(String name) {
        super(name);

        video = (AppleIIeVideo) addDevice(new AppleIIeVideo(this, FRAME_EVENT), "VIDEO");
        autoType = new AppleIIeAutoType(keyboard);
        disk = new DiskII();

        audioAdd = player.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND);

        cpu.setMemoryDevice(this);
        cpu.setCycleDevice(this);

        if (name.toUpperCase().contains("DRIVE")) {
            setBasePath("iiedrive");
        } else {
            setBasePath("iie");
        }
    }

    private int driveCount = -1;

    public int getDriveCount() {
        return driveCount < 0 ? (name.toUpperCase().contains("DRIVE") ? 2 : 0) : driveCount;
    }

    public void setDriveCount(int n) {
        if (n < 0 || n > 2) throw new IllegalArgumentException("Drive count");
        driveCount = n;
        disk.setDriveCount(n);
        memory.clearSlotROM(6);
        if (n > 0) {
            byte[] rom = getRom("system/iiedrive/rom/DISK2.ROM", 0x100);
            if (rom == null) rom = getRom(romPath + "DISK2.ROM", 0x100);
            if (rom == null) throw new IllegalStateException("DISK2.ROM missing");
            memory.loadSlotROM(6, rom);
        }
        reset();
    }

    @Override
    public Drive[] getFloppyDrives() {
        return getDriveCount() == 0
                ? new Drive[0]
                : getDriveCount() == 1
                        ? new Drive[] {disk.getDrive(0)}
                        : new Drive[] {disk.getDrive(0), disk.getDrive(1)};
    }

    @Override
    public void initialise() {
        byte[] mainROM = getRom(romPath + "APPLE2E.ROM", 0x8000);
        byte[] charROM = getRom(romPath + "APPLE2E.CHR", 0x2000);

        if (mainROM != null) {
            memory.loadROM(AppleIIeMemory.ROM_MAIN, mainROM);
        } else {
            System.err.println("ERROR: Could not load APPLE2E.ROM!");
        }

        if (charROM != null) {
            memory.loadROM(AppleIIeMemory.ROM_CHAR, charROM);
        } else {
            System.err.println("ERROR: Could not load APPLE2E.CHR!");
        }

        if (name.toUpperCase().contains("DRIVE")) {
            byte[] diskROM = getRom(romPath + "DISK2.ROM", 0x100);
            if (diskROM != null && USE_FLOPPY) {
                memory.loadSlotROM(6, diskROM);
                System.out.println("Loaded Disk II ROM (Slot 6)");
            } else if (USE_FLOPPY) {
                System.err.println("Warning: DISK2.ROM not found - disk support disabled");
            }
        }

        disk.setDriveCount(getDriveCount());
        video.setMemory(memory);

        // Set timer for synchronization
        setTimer(player);

        System.out.println("Apple IIe initialized");
        System.out.println("  CPU: MOS 6502 @ " + (CYCLES_PER_SECOND / 1000) + " kHz");

        super.initialise();

        // Start sound player after initialisation
        player.play();
    }

    @Override
    public int readByte(int address) {
        address &= 0xFFFF;

        if (address >= 0xC000 && address < 0xD000) {
            return handleIORead(address);
        }

        return memory.readByte(address);
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        if (address >= 0xC000 && address < 0xD000) {
            handleIOWrite(address, value);
            return value;
        }

        return memory.writeByte(address, value);
    }

    protected int handleIORead(int address) {
        // Speaker toggle $C030-$C03F
        if (address >= 0xC030 && address < 0xC040) {
            toggleSpeaker();
            return 0x00;
        }

        // Disk II $C0E0-$C0EF
        if (address >= 0xC0E0 && address < 0xC0F0 && USE_FLOPPY) {
            return disk.readRegister(address);
        }

        // Keyboard $C000
        if (address == 0xC000) {
            return keyboard.read();
        }

        // Keyboard strobe clear and status $C010-$C01F
        if (address >= 0xC010 && address < 0xC020) {
            int value = keyboard.read() & 0x7F;
            keyboard.clearStrobe();
            if (address > 0xC010) {
                return readStatus(address);
            }
            return value;
        }

        // Game I/O $C060-$C06F
        if (address >= 0xC060 && address < 0xC070) {
            return readGameIO(address);
        }

        // Paddle trigger $C070
        if (address == 0xC070) {
            triggerPaddles();
            return 0x00;
        }

        // Language Card $C080-$C08F
        if (address >= 0xC080 && address < 0xC090) {
            memory.handleBankSwitch(address, true);
            return 0x00;
        }

        // Display soft switches $C050-$C05F
        if (address >= 0xC050 && address < 0xC060) {
            handleSoftSwitch(address);
            return 0x00;
        }

        // Slot ROM $C100-$CFFF
        if (address >= 0xC100) {
            return memory.readSlotROM(address);
        }

        return 0x00;
    }

    protected void handleIOWrite(int address, int value) {
        // Speaker toggle $C030-$C03F
        if (address >= 0xC030 && address < 0xC040) {
            toggleSpeaker();
            return;
        }

        // Disk II $C0E0-$C0EF
        if (address >= 0xC0E0 && address < 0xC0F0 && USE_FLOPPY) {
            disk.writeRegister(address, value);
            return;
        }

        // Paddle trigger $C070
        if (address == 0xC070) {
            triggerPaddles();
            return;
        }

        // Language Card $C080-$C08F
        if (address >= 0xC080 && address < 0xC090) {
            memory.handleBankSwitch(address, false);
            return;
        }

        // Display soft switches $C050-$C05F
        if (address >= 0xC050 && address < 0xC060) {
            handleSoftSwitch(address);
            return;
        }

        // IIe switches $C000-$C00F (memory/display config)
        if (address >= 0xC000 && address < 0xC010) {
            handleIIeSwitches(address, true);
        }
    }

    // === GAME I/O (Joystick/Paddles) ===
    protected int readGameIO(int address) {
        switch (address) {
                // Push buttons (active high = 0x80)
            case 0xC061: // PB0 / Open Apple / Button 0
                return keyboard.getButton0() ? 0x80 : 0x00;
            case 0xC062: // PB1 / Closed Apple / Button 1
                return keyboard.getButton1() ? 0x80 : 0x00;
            case 0xC063: // PB2 / Shift key / Button 2
                return keyboard.getButton2() ? 0x80 : 0x00;

                // Paddle inputs (bit 7 = timer not expired)
            case 0xC064: // PDL0 / Joystick X
                return paddleTriggered[0] && paddleCounter[0] > 0 ? 0x80 : 0x00;
            case 0xC065: // PDL1 / Joystick Y
                return paddleTriggered[1] && paddleCounter[1] > 0 ? 0x80 : 0x00;
            case 0xC066: // PDL2
                return paddleTriggered[2] && paddleCounter[2] > 0 ? 0x80 : 0x00;
            case 0xC067: // PDL3
                return paddleTriggered[3] && paddleCounter[3] > 0 ? 0x80 : 0x00;
        }
        return 0x00;
    }

    protected void triggerPaddles() {
        // Get joystick values from keyboard (numpad emulation)
        paddleValue[0] = keyboard.getJoystickX();
        paddleValue[1] = keyboard.getJoystickY();
        paddleValue[2] = 128; // Not used, center
        paddleValue[3] = 128; // Not used, center

        // Start timers
        for (int i = 0; i < 4; i++) {
            paddleTriggered[i] = true;
            paddleCounter[i] = paddleValue[i] * PADDLE_CYCLES_PER_UNIT;
        }
    }

    protected void updatePaddles() {
        for (int i = 0; i < 4; i++) {
            if (paddleTriggered[i] && paddleCounter[i] > 0) {
                paddleCounter[i]--;
            }
        }
    }

    // === SPEAKER ===
    protected void toggleSpeaker() {
        speakerState = !speakerState;
        soundByte = speakerState ? (byte) 0x7F : (byte) 0x00;
    }

    // === STATUS READ ===
    protected int readStatus(int address) {
        switch (address) {
            case 0xC010:
                return keyboard.read() & 0x7F;
            case 0xC011:
                return memory.isLCBank2() ? 0x00 : 0x80; // Note: inverted!
            case 0xC012:
                return memory.isLCRead() ? 0x80 : 0x00;
            case 0xC013:
                return memory.isAuxRead() ? 0x80 : 0x00;
            case 0xC014:
                return memory.isAuxWrite() ? 0x80 : 0x00;
            case 0xC015:
                return memory.isSlotCXROM() ? 0x80 : 0x00;
            case 0xC016:
                return memory.isAltZP() ? 0x80 : 0x00;
            case 0xC017:
                return memory.isSlotC3ROM() ? 0x80 : 0x00;
            case 0xC018:
                return memory.is80Store() ? 0x80 : 0x00;
            case 0xC019:
                return video.isVBL() ? 0x80 : 0x00;
            case 0xC01A:
                return text ? 0x80 : 0x00;
            case 0xC01B:
                return mixed ? 0x80 : 0x00;
            case 0xC01C:
                return page2 ? 0x80 : 0x00;
            case 0xC01D:
                return hires ? 0x80 : 0x00;
            case 0xC01E:
                return memory.isAltCharSet() ? 0x80 : 0x00;
            case 0xC01F:
                return memory.is80Col() ? 0x80 : 0x00;
        }
        return 0x00;
    }

    // === DISPLAY SOFT SWITCHES ===
    protected void handleSoftSwitch(int address) {
        switch (address) {
            case 0xC050:
                text = false;
                memory.setTextMode(false);
                break;
            case 0xC051:
                text = true;
                memory.setTextMode(true);
                break;
            case 0xC052:
                mixed = false;
                memory.setMixedMode(false);
                break;
            case 0xC053:
                mixed = true;
                memory.setMixedMode(true);
                break;
            case 0xC054:
                page2 = false;
                memory.setPage2(false);
                break;
            case 0xC055:
                page2 = true;
                memory.setPage2(true);
                break;
            case 0xC056:
                hires = false;
                memory.setHires(false);
                break;
            case 0xC057:
                hires = true;
                memory.setHires(true);
                break;
            case 0xC05E:
                memory.setDHires(true);
                break;
            case 0xC05F:
                memory.setDHires(false);
                break;
        }
        video.updateMode(text, mixed, page2, hires);
    }

    // === IIe MEMORY SWITCHES ===
    protected void handleIIeSwitches(int address, boolean write) {
        if (!write) {
            return;
        }

        switch (address) {
            case 0xC000:
                memory.set80Store(false);
                break;
            case 0xC001:
                memory.set80Store(true);
                break;
            case 0xC002:
                memory.setAuxRead(false);
                break;
            case 0xC003:
                memory.setAuxRead(true);
                break;
            case 0xC004:
                memory.setAuxWrite(false);
                break;
            case 0xC005:
                memory.setAuxWrite(true);
                break;
            case 0xC006:
                memory.setSlotCXROM(false);
                break;
            case 0xC007:
                memory.setSlotCXROM(true);
                break;
            case 0xC008:
                memory.setAltZP(false);
                break;
            case 0xC009:
                memory.setAltZP(true);
                break;
            case 0xC00A:
                memory.setSlotC3ROM(false);
                break;
            case 0xC00B:
                memory.setSlotC3ROM(true);
                break;
            case 0xC00C:
                memory.set80Col(false);
                break;
            case 0xC00D:
                memory.set80Col(true);
                break;
            case 0xC00E:
                memory.setAltCharSet(false);
                break;
            case 0xC00F:
                memory.setAltCharSet(true);
                break;
        }
    }

    // === CYCLE HANDLER ===
    @Override
    public void cycle() {
        cycles++;
        video.cycle();
        autoType.cycle();

        // Update paddle timers
        updatePaddles();

        // Sound output
        soundUpdate += audioAdd;
        if ((soundUpdate & AUDIO_TEST) != 0 && cpu.getCyclesPerSecond() == CYCLES_PER_SECOND) {
            soundUpdate -= AUDIO_TEST;
            player.writeMono(soundByte);
        }
    }

    @Override
    public void reset() {
        autoType.stop();

        speakerState = false;
        soundByte = 0;
        soundUpdate = 0;

        memory.clearRAM();
        memory.resetSwitches();

        text = true;
        mixed = false;
        page2 = false;
        hires = false;

        // Reset paddles
        for (int i = 0; i < 4; i++) {
            paddleTriggered[i] = false;
            paddleCounter[i] = 0;
            paddleValue[i] = 128;
        }

        video.reset();
        video.updateMode(text, mixed, page2, hires);
        keyboard.reset();
        disk.reset();

        cycles = 0;
        videoCycleCount = 0;
        debugBoot = true;

        super.reset();

        // Resync sound player after reset
        player.resync();

        int resetLo = readByte(0xFFFC);
        int resetHi = readByte(0xFFFD);
        int resetVector = resetLo | (resetHi << 8);
        System.out.println("Reset vector: $" + String.format("%04X", resetVector));
        System.out.println("CPU PC = $" + String.format("%04X", cpu.getPC()));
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
            getBorderColor();
            display.updateImage(true);
        }

        // Update keyboard (for key repeat)
        keyboard.update();

        // Turbo mode during AutoType
        if (autoType.isActive() && cpu.getCyclesPerSecond() != CYCLES_PER_SECOND_TURBO) {
            cpu.setCyclesPerSecond(CYCLES_PER_SECOND_TURBO);
        } else if (!autoType.isActive() && cpu.getCyclesPerSecond() != CYCLES_PER_SECOND) {
            cpu.setCyclesPerSecond(CYCLES_PER_SECOND);
        }
        syncProcessor();
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return video.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    @Override
    public int event(int id) {
        if (id == FRAME_EVENT) {
            vSync();
        }
        return 0;
    }

    @Override
    public AppleIIeMemory getMemory() {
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

    // === KEYBOARD EVENTS ===
    @Override
    public void keyPressed(KeyEvent e) {
        int keyCode = e.getKeyCode();

        // AutoType controls
        if (keyCode == KeyEvent.VK_F12) {
            if (autoType.isActive() || autoType.isPaused()) {
                autoType.stop();
                return;
            }
        }

        if (keyCode == KeyEvent.VK_F11) {
            if (autoType.isActive() || autoType.isPaused()) {
                autoType.togglePause();
                return;
            }
        }

        if (autoType.isActive()) {
            return;
        }

        keyboard.keyPressed(keyCode, e.isShiftDown(), e.isControlDown());
    }

    @Override
    public void keyReleased(KeyEvent e) {
        keyboard.keyReleased(e.getKeyCode());
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    // === FILE LOADING ===
    public void mountFloppy(int slot, String path) throws Exception {
        if (slot < 0 || slot >= getDriveCount())
            throw new java.io.IOException("Floppy not enabled: " + slot);
        loadDiskImage(slot, path);
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase();

        if (lower.endsWith(".dsk") || lower.endsWith(".nib")) {
            loadDiskImage(0, name);
            System.out.println("Disk loaded. Type PR#6 or CTRL+RESET to boot.");
        } else if (lower.endsWith(".bas") || lower.endsWith(".txt")) {
            loadBasicText(name);
        } else {
            loadBinary(name, true);
        }

        player.resync();
    }

    public void loadBasicText(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            autoType.loadFile(in);
            System.out.println("AutoType: Loaded " + filename);
        } finally {
            in.close();
        }
    }

    public void autoTypeText(String text) {
        autoType.loadText(text);
    }

    public AppleIIeAutoType getAutoType() {
        return autoType;
    }

    public void loadBinary(String filename, boolean autoRun) throws Exception {
        InputStream in = openFile(filename);
        try {
            int lo = in.read();
            int hi = in.read();
            if (lo < 0 || hi < 0) {
                throw new Exception("Invalid binary file");
            }
            int loadAddr = lo | (hi << 8);

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                baos.write(buffer, 0, read);
            }
            byte[] data = baos.toByteArray();

            System.out.println(
                    "Loading at $"
                            + String.format("%04X", loadAddr)
                            + " ("
                            + data.length
                            + " bytes)");

            for (int i = 0; i < data.length; i++) {
                memory.writeByte(loadAddr + i, data[i] & 0xFF);
            }

            if (autoRun) {
                cpu.setPC(loadAddr);
                System.out.println("Auto-starting at $" + String.format("%04X", loadAddr));
            } else {
                System.out.println("Loaded but not started. Use CALL " + loadAddr + " to run.");
            }

        } finally {
            in.close();
        }
    }

    public void loadDiskImage(int drive, String filename) throws Exception {
        disk.loadDisk(drive, filename);
    }

    public void ejectDisk(int drive) {
        disk.ejectDisk(drive);
    }

    public DiskII getDisk() {
        return disk;
    }

    public boolean isDiskLoaded(int drive) {
        return disk.isDiskLoaded(drive);
    }

    public String getDiskFilename(int drive) {
        return disk.getDiskFilename(drive);
    }

    @Override
    public void setPalette(int index) {
        video.setPalette(index);
    }

    // === DEBUG ===
    public void debugStatus() {
        System.out.println("=== Apple IIe Status ===");
        System.out.println("Cycles: " + cycles);
        System.out.println(
                "Display: text="
                        + text
                        + " mixed="
                        + mixed
                        + " page2="
                        + page2
                        + " hires="
                        + hires);
        System.out.println(
                "Joystick: X="
                        + keyboard.getJoystickX()
                        + " Y="
                        + keyboard.getJoystickY()
                        + " B0="
                        + keyboard.getButton0()
                        + " B1="
                        + keyboard.getButton1());
        memory.debugMemoryMap();
    }
}
