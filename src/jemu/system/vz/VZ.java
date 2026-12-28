/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates VZ200/VZ300 hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.vz;

import jemu.core.device.storage.floppy.DD20;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.memory.*;
import jemu.core.device.sound.*;
import jemu.core.device.storage.floppy.Drive;
import jemu.ui.*;
import jemu.util.diss.*;

public class VZ extends Computer {

    protected static final int CYCLES_PER_SEC_VZ200 = 3579500;
    protected static final int CYCLES_PER_SEC_VZ300 = 3546900;
    protected static final int CYCLES_PER_SCAN = 228;

    protected static final int AUDIO_TEST = 0x40000000;

    protected static final int[] SOUND_LEVELS = {0, 0x20, 0x40, 0x80};
    /** If true, modified DSK images are saved back to disk. */
    public static final boolean SAVE_BACK = true;

    protected boolean vz200;
    protected int cyclesPerSecond = CYCLES_PER_SEC_VZ200;
    protected Z80 z80 = new Z80(cyclesPerSecond);
    protected VZMemory memory = new VZMemory();
    protected int cycles = 0;
    protected int frameFlyback = 0x80;
    protected int vdcLatch = 0x00;
    protected FullRenderer renderer = (FullRenderer) addDevice(new FullRenderer(memory));
    protected Keyboard keyboard = new Keyboard();
    protected Disassembler disassembler = new DissZ80();
    protected SoundPlayer player = SoundUtil.getSoundPlayer(false);
    protected int soundByte = 127;
    protected int soundUpdate = 0;
    protected int audioAdd;
    protected int scansOfFlyback;
    protected int scansPerFrame;
    protected int cyclesPerFrame;
    protected int cyclesToFlyback;
    protected boolean hasFDC = false;

    // Floppy controller
    protected DD20 floppyController = new DD20();
    protected boolean vzdosLoaded = false;

    // For Save-Back: actually used file
    protected File[] diskFiles = new File[2];

    public int getBorderColor() {
        display.setBorderColor(renderer.pixels[0]);
        return renderer.border;
    }

    private int driveCount = -1;

    public boolean hasFloppyController() {
        return hasFDC;
    }

    public int getDriveCount() {
        return driveCount < 0 ? (hasFDC ? 2 : 0) : driveCount;
    }

    public void setDriveCount(int n) {
        if (n < 0 || n > 2) throw new IllegalArgumentException("Drive count");
        driveCount = n;
        hasFDC = n > 0;
        floppyController.setDriveCount(n);
        choosenDrive = 0;
        if (hasFDC) loadVZDOS();
        else {
            memory.setVZDOS(null);
            vzdosLoaded = false;
        }
        reset();
    }

    public boolean isSnowEnabled() {
        return renderer.isSnow();
    }

    public void setSnowEnabled(boolean enabled) {
        renderer.setSnow(enabled);
    }

    @Override
    public Drive[] getFloppyDrives() {
        return java.util.Arrays.copyOf(floppyController.getDrives(), getDriveCount());
    }

    public VZ(String name) {
        super(name);
        vz200 = name.toLowerCase().contains("200");
        hasFDC = name.toLowerCase().contains("fdc");
        if (vz200) {
            cyclesPerSecond = CYCLES_PER_SEC_VZ200;
            scansPerFrame = 312;
            scansOfFlyback = 57;
            renderer.setVerticalAdjustment(0);
        } else {
            cyclesPerSecond = CYCLES_PER_SEC_VZ300;
            scansPerFrame = 310;
            scansOfFlyback = 56;
            renderer.setVerticalAdjustment(1);
        }
        z80.setCyclesPerSecond(cyclesPerSecond);
        cyclesPerFrame = CYCLES_PER_SCAN * scansPerFrame;
        cyclesToFlyback = cyclesPerFrame - (CYCLES_PER_SCAN * scansOfFlyback);
        audioAdd = player.getClockAdder(AUDIO_TEST, cyclesPerSecond);
        z80.setMemoryDevice(this);
        z80.setCycleDevice(this);

        z80.addInputDeviceMapping(new DeviceMapping(floppyController, 0xFC, 0x10));
        z80.addOutputDeviceMapping(new DeviceMapping(floppyController, 0xFC, 0x10));

        setTimer(player);
        player.setFormat(SoundUtil.UPCM8);
        setBasePath("vz");
    }

    @Override
    public void setPalette(int index) {}

    @Override
    public void initialise() {
        memory.setMemory(0, getRom(romPath + "VZBAS" + (vz200 ? "12" : "20") + ".ROM", 16384));
        renderer.setFontData(getRom(romPath + "VZ200.FNT"));
        floppyController.setDriveCount(getDriveCount());
        if (hasFDC) {
            loadVZDOS();
            display.showMessage(
                    10,
                    10,
                    " F9 - Select disk drive\n" + "F10 - Disable Snow\n" + "F11 - Toggle Monitor");
        } else {
            display.showMessage(10, 10, "F10 - Disable Snow\n" + "F11 - Toggle Monitor");
        }
        super.initialise();
    }

    protected void loadVZDOS() {
        try {
            byte[] vzdosRom = getRom(romPath + "VZDOS.ROM");
            if (vzdosRom != null && vzdosRom.length > 0) {
                memory.setVZDOS(vzdosRom);
                vzdosLoaded = true;
                System.out.println("VZ: VZDOS.ROM loaded, size=" + vzdosRom.length + " bytes");
            }
        } catch (Exception e) {
            System.out.println("VZ: VZDOS.ROM not found: " + e.getMessage());
            vzdosLoaded = false;
        }
    }

    public void insertDisk(int driveIndex, String name) throws Exception {
        File resolvedFile = resolveFile(name);

        InputStream in = openFile(name);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                bos.write(buffer, 0, read);
            }
            byte[] rawData = bos.toByteArray();

            VZDiskImage image = new VZDiskImage(name, rawData);
            floppyController.insertDisk(driveIndex, image);

            if (driveIndex >= 0 && driveIndex < diskFiles.length) {
                diskFiles[driveIndex] = resolvedFile;
            }
        } finally {
            in.close();
        }
    }

    public void ejectDisk(int driveIndex) {
        if (SAVE_BACK) {
            saveBackDisk(driveIndex);
        }
        floppyController.ejectDisk(driveIndex);
        if (driveIndex >= 0 && driveIndex < diskFiles.length) {
            diskFiles[driveIndex] = null;
        }
    }

    protected void saveBackDisk(int driveIndex) {
        if (driveIndex < 0 || driveIndex >= diskFiles.length) {
            return;
        }

        File file = diskFiles[driveIndex];
        if (file == null) {
            return;
        }

        if (!floppyController.isDiskModified(driveIndex)) {
            return;
        }

        byte[] decodedData = floppyController.decodeTrackData(driveIndex);
        if (decodedData == null || decodedData.length == 0) {
            System.out.println(
                    "VZ: saveBackDisk failed, decoded data is empty for drive " + driveIndex);
            return;
        }

        try {
            FileOutputStream fos = new FileOutputStream(file);
            try {
                fos.write(decodedData);
                fos.flush();
            } finally {
                fos.close();
            }

            floppyController.updateDiskImageData(driveIndex, decodedData);
            floppyController.clearModifiedFlag(driveIndex);

            System.out.println(
                    "VZ: Disk image saved back to "
                            + file.getAbsolutePath()
                            + " ("
                            + decodedData.length
                            + " bytes)");
        } catch (Exception e) {
            System.out.println("VZ: Error saving disk image: " + e.getMessage());
            e.printStackTrace();
        }
    }

    protected void checkAndSaveDisks() {
        if (!SAVE_BACK) {
            return;
        }
        for (int i = 0; i < diskFiles.length; i++) {
            if (diskFiles[i] != null && floppyController.shouldSaveNow(i)) {
                saveBackDisk(i);
            }
        }
    }

    protected void saveAllDisks() {
        if (!SAVE_BACK) {
            return;
        }
        for (int i = 0; i < diskFiles.length; i++) {
            if (diskFiles[i] != null && floppyController.isDiskModified(i)) {
                saveBackDisk(i);
            }
        }
    }

    protected File resolveFile(String name) {
        if (name == null) {
            return null;
        }
        return new File(name);
    }

    public DD20 getFloppyController() {
        return floppyController;
    }

    public boolean isVZDOSLoaded() {
        return vzdosLoaded;
    }

    @Override
    public void dispose() {
        saveAllDisks();
        super.dispose();
        player.dispose();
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
    public void cycle() {
        if (++cycles == cyclesToFlyback) {
            frameFlyback = 0x00;
            z80.setInterrupt(1);
        } else if (cycles == cyclesPerFrame) {
            cycles = 0;
            frameFlyback = 0x80;
            z80.clearInterrupt(1);
            if (frameSkip == 0) {
                renderer.renderScreen(memory);
                if (floppyController.getDrives()[0].isActive()
                        || floppyController.getDrives()[1].isActive()) {
                    String[] tr = floppyController.getTracks();
                    String[] sc = floppyController.getSectors();
                    display.showText(
                            20,
                            200,
                            "[DISK1: Cylinder:"
                                    + tr[0]
                                    + ", Sector:"
                                    + sc[0]
                                    + "]"
                                    + "\n"
                                    + "[DISK2: Cylinder:"
                                    + tr[1]
                                    + ", Sector:"
                                    + sc[1]
                                    + "]",
                            100);
                }
            }
            syncProcessor();
            getBorderColor();
            checkAndSaveDisks();
        }

        soundUpdate += audioAdd;
        if ((soundUpdate & AUDIO_TEST) != 0) {
            soundUpdate -= AUDIO_TEST;
            player.writeMono(soundByte);
        }

        if (frameSkip == 0) {
            renderer.cycle();
        }

        floppyController.emulateCycle();
    }

    @Override
    public int readByte(int address) {
        if (address >= 0x7000 || address < 0x6800) {
            return memory.readByte(address);
        } else {
            return frameFlyback | (keyboard.readByte(address) & 0x7f);
        }
    }

    @Override
    public int writeByte(int address, int value) {
        if (address >= 0x7800) {
            return memory.writeByte(address, value);
        } else if (address >= 0x7000) {
            return renderer.setData(memory.writeByte(address, value));
        } else if (address >= 0x6800) {
            if (((vdcLatch ^ value) & 0x21) != 0) {
                int soundIndex = (value & 0x01) | ((value >> 4) & 0x02);
                soundByte = SOUND_LEVELS[soundIndex];
            }
            vdcLatch = value;
            renderer.setVDCLatch(value);
        }
        return value & 0xff;
    }

    @Override
    public void keyPressed(KeyEvent e) {
        int keyCode = e.getKeyCode();

        // F10: Toggle snow effect (graphics artifacts)
        if (keyCode == KeyEvent.VK_F10) {
            setSnowEnabled(!isSnowEnabled());
            Settings.setBoolean(
                    "EXTRAS_" + Computer.canonicalModelKey(getName()) + "_VIDEOSNOW",
                    isSnowEnabled());
            if (display != null)
                display.showMessage(
                        10, 10, "VZ: Snow effect " + (isSnowEnabled() ? "enabled" : "disabled"));
            return;
        }
        if (keyCode == KeyEvent.VK_F9 && getDriveCount() > 1) {
            choosenDrive = choosenDrive == 0 ? 1 : 0;
            display.showMessage(10, 10, "VZ: Choosen Drive: DRIVE" + (choosenDrive + 1));
            return;
        }

        // F11: Toggle monochrome/color display
        if (keyCode == KeyEvent.VK_F11) {
            renderer.setMonochrome(!renderer.isMonochrome());
            display.showMessage(
                    10,
                    10,
                    "VZ: Display mode set to "
                            + (renderer.isMonochrome() ? "monochrome" : "color"));
            return;
        }

        // Pass other keys to keyboard handler
        keyboard.keyPressed(keyCode);
    }

    @Override
    public void keyReleased(KeyEvent e) {
        keyboard.keyReleased(e.getKeyCode());
    }

    protected void vzFileException(String error) throws Exception {
        if (error == null) {
            error = "Bad VZ File format";
        }
        throw new Exception(error);
    }

    int choosenDrive = 0;

    public void mountFloppy(int slot, String path) throws Exception {
        if (slot < 0 || slot >= getDriveCount())
            throw new java.io.IOException("Floppy not enabled: " + slot);
        insertDisk(slot, path);
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lowerName = name.toLowerCase();
        if (lowerName.endsWith(".dsk")) {
            if (hasFDC) {
                if (choosenDrive == 0) {
                    insertDisk(0, name);
                } else {
                    insertDisk(1, name);
                }
            }
            return;
        }

        InputStream in = openFile(name);
        try {
            byte[] header = new byte[24];
            int len = in.read(header);
            if (len != 24) {
                vzFileException(null);
            }

            for (int i = 0; i < 18; i++) {
                memory.writeByte(0x7ab2 + i, header[i + 4] & 0xff);
            }
            type = header[21] & 0xff;
            memory.writeByte(0x7ad2, type);
            int start = (header[22] & 0xff) + 256 * (header[23] & 0xff);
            memory.writeByte(0x781e, header[22] & 0xff);
            memory.writeByte(0x781f, header[23] & 0xff);
            memory.writeByte(0x7839, 0x63);
            memory.writeByte(0x787d, 0xc9);
            int address = start;

            int read;
            do {
                read = in.read();
                if (read != -1) {
                    memory.writeByte(address, read);
                    address = (address + 1) & 0xffff;
                }
            } while (read != -1);

            memory.writeByte(0x78f9, address & 0xff);
            memory.writeByte(0x78fa, (address >> 8) & 0xff);

            memory.writeByte(0xffc9, 0x1e);
            memory.writeByte(0xffca, 0x1d);
            z80.setIFF1(false);
            z80.setIM(1);
            z80.setSP(0xffc9);
            z80.setPC(0x36be);
        } finally {
            in.close();
        }
    }

    public void setDisplay(Display value) {
        super.setDisplay(value);
        renderer.setDisplay(value);
    }

    public Dimension getDisplaySize(boolean large) {
        return renderer.getDisplaySize();
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    public Disassembler getDisassembler() {
        return disassembler;
    }

    public void emulate(int mode) {
        player.play();
        super.emulate(mode);
        player.stop();
    }

    public void displayLostFocus() {
        keyboard.reset();
    }
}
