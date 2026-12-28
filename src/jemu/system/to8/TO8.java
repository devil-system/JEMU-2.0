/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Thomson TO8/TO8D Emulator.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.to8;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import jemu.core.cpu.MC6809;
import jemu.core.cpu.Processor;
import jemu.core.device.memory.Memory;
import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.Computer;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.Diss6809;

/** Thomson TO8/TO8D Emulator */
public class TO8 extends Computer implements MC6809.PeriphHandler {

    protected static final int CYCLES_PER_SECOND = 1000000;
    protected static final int CYCLES_PER_LINE = 64;
    protected static final int LINES_PER_FRAME = 312;
    protected static final int CYCLES_PER_FRAME = CYCLES_PER_LINE * LINES_PER_FRAME;

    protected static final int VBLANK_START = 56;
    protected static final int DISPLAY_LINES = 200;
    protected static final int VBLANK_END = VBLANK_START + DISPLAY_LINES;

    protected static final Dimension HALF_DISPLAY_SIZE = new Dimension(384, 270);
    protected static final Dimension FULL_DISPLAY_SIZE = new Dimension(768, 270);

    protected MC6809 cpu = new MC6809(CYCLES_PER_SECOND);
    public TO8Memory memory;
    public TO8Video video;
    public TO8Sound sound;
    public Keyboard keyboard = new Keyboard();
    public Mouse mouse = new Mouse();
    protected Disassembler disassembler = new Diss6809();

    // Floppy system
    public TO8Diskdrive diskdrive;

    protected int vbl = 0;
    protected long screenClock = 0;

    public int cycleCount = 0;
    public int lineCount = 0;
    public int lineCycle = 0;

    protected boolean halfSize = false;
    protected boolean keyboardIRQHandled = false;

    public TO8(String name) {
        super(name);
        setBasePath("to8");

        memory = new TO8Memory(this);
        video = new TO8Video(this);
        sound = new TO8Sound(this);
        diskdrive = new TO8Diskdrive(this);

        addDevice(cpu);
        addDevice(memory);
        addDevice(video);
        addDevice(sound);
        addDevice(keyboard);
        addDevice(mouse);

        keyboard.setComputer(this);
        mouse.setComputer(this);
        memory.setSound(sound);

        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        cpu.setPeriphHandler(this);
    }

    public int getBorderColor() {
        display.setBorderColor(video.borderColor);
        return video.borderColor;
    }

    @Override
    public void initialise() {
        loadROMs();
        patchROM();

        super.initialise();

        if (sound != null && sound.getSoundPlayer() != null) {
            setTimer(sound.getSoundPlayer());
            sound.setPseudoStereo(true);
            sound.play();
        }

        System.out.println("TO8 initialized, PC=0x" + Integer.toHexString(cpu.getPC()));
    }

    protected void loadROMs() {
        memory.loadROM(0, 3, getRom(romPath + "B512_B0.ROM", 0x4000));
        memory.loadROM(4, 7, getRom(romPath + "B512_B1.ROM", 0x4000));
        memory.loadROM(8, 11, getRom(romPath + "BASIC1.ROM", 0x4000));
        memory.loadROM(12, 15, getRom(romPath + "FICHIER.ROM", 0x4000));
        memory.loadROM(16, 17, getRom(romPath + "TO8MON1.ROM", 0x2000));
        memory.loadROM(18, 19, getRom(romPath + "TO8MON2.ROM", 0x2000));
    }

    protected void patchROM() {
        // Disk controller init
        memory.mem[16][0x00FE] = 0x02;
        memory.mem[16][0x00FF] = 0x39;

        // Read sector
        memory.mem[16][0x03A7] = 0x02;
        memory.mem[16][0x03A8] = 0x39;

        // Write sector
        memory.mem[16][0x0177] = 0x02;
        memory.mem[16][0x0178] = 0x39;

        // K7 (tape) routine
        memory.mem[17][0x0A59] = 0x02;
        memory.mem[17][0x0A5A] = 0x39;

        // Mouse scan routine
        memory.mem[19][0x0429] = 0x02;
        memory.mem[19][0x042A] = 0x39;

        // Mouse/light pen selection
        memory.mem[15][0x0159] = 0x02;

        // ROM[3][0x2E6C] = 0x21
        memory.mem[14][0xE6C] = 0x21;

        // Light pen GETL routine
        memory.mem[15][0x037D] = 0x02;
        memory.mem[15][0x037E] = 0x39;

        // Light pen GETL routine 2
        memory.mem[15][0x0F96] = 0x02;
        memory.mem[15][0x0F97] = 0x39;

        // Keyboard patches
        memory.mem[19][0x0A5] = 0x7E;
        memory.mem[19][0x0A6] = 0xF0;
        memory.mem[19][0x0A7] = 0xE5;
        memory.mem[19][0x0F7] = 0x86;
        memory.mem[19][0x124] = 0x86;
        memory.mem[19][0x277] = 0x26;
        memory.mem[19][0x2DA] = 0x2A;
        memory.mem[19][0x24F] = 0x2D;
        memory.mem[19][0x292] = 0x21;
        memory.mem[19][0x287] = 0x5F;
    }

    // ========================================================================
    // Peripheral Handler (BIOS Trap Handler)
    // ========================================================================
    @Override
    public int periph(int pc, MC6809 cpu) {
        switch (pc) {
            case 0xF429:
            case 0xF42A:
                scanMouse();
                return -1;

            case 0xE0FE:
            case 0xE0FF:
                diskdrive.initController();
                return -1;

            case 0xE3A7:
            case 0xE3A8:
                diskdrive.readSector();
                return -1;

            case 0xE177:
            case 0xE178:
                diskdrive.writeSector();
                return -1;

            case 0xFA59:
            case 0xFA5A:
                return -1;

            case 0xFCF5:
                cpu.executeOneOpcode(0xD4);
                memory.writeByte(0xE7DA, memory.readByte(0xE7DA));
                return 0;

            case 0x3159:
            case 0x315A:
                return 0x8E;

            case 0x337D:
            case 0x337E:
                getLightPen();
                return -1;

            case 0x3F96:
            case 0x3F97:
                getLightPen();
                return -1;

            default:
                return -1;
        }
    }

    protected void scanMouse() {
        int x = memory.getMouseX();
        int y = memory.getMouseY();

        memory.writeByte(0x60D6, (y >> 8) & 0xFF);
        memory.writeByte(0x60D7, y & 0xFF);
        memory.writeByte(0x60D8, (x >> 8) & 0xFF);
        memory.writeByte(0x60D9, x & 0xFF);

        memory.mouseUpdate();
    }

    protected void getLightPen() {
        int x = memory.getMouseX();
        int y = memory.getMouseY();

        cpu.setX(x);
        cpu.setY(y);
        cpu.setA(0xFF);
    }

    // ========================================================================
    // Standard methods
    // ========================================================================
    @Override
    public void reset() {
        memory.reset();
        video.reset();
        if (sound != null) {
            sound.reset();
        }
        if (diskdrive != null) {
            diskdrive.reset();
        }
        vbl = 0;
        cycleCount = 0;
        lineCount = 0;
        lineCycle = 0;
        keyboardIRQHandled = false;

        super.reset();
    }

    @Override
    public void setDisplay(Display display) {
        super.setDisplay(display);
        if (video != null && display != null) {
            video.setDisplay(display);
            video.setHalfSize(!display.isLarge());
        }
        if (mouse != null && display != null) {
            mouse.setDisplay(display);
            int pixelSize = display.isLarge() ? 2 : 1;

            mouse.setPixelSize(1, display.isLarge() ? 64 : 32, display.isLarge() ? 70 : 35);
        }
    }

    @Override
    public void cycle() {
        cycleCount++;
        lineCycle++;

        if (lineCycle >= CYCLES_PER_LINE) {
            lineCycle = 0;

            if (lineCount >= VBLANK_START && lineCount < VBLANK_END) {
                int displayLine = lineCount - VBLANK_START;
                video.renderLine(displayLine);
            }

            lineCount++;

            if (lineCount >= LINES_PER_FRAME) {
                endOfFrame();
            }
        }
    }

    protected void endOfFrame() {
        lineCount = 0;
        cycleCount = 0;

        screenClock = cpu.getCycles();
        video.startFrame();

        if (sound != null) {
            sound.updateSamples();
            sound.startFrame();
        }

        // Update LED timeouts
        if (diskdrive != null) {
            diskdrive.updateLEDs();
        }

        memory.doVBL(vbl);

        int cc = cpu.getCCReg();

        if ((cc & 0x10) == 0) {
            cpu.IRQ();
        }
        memory.doVBLEnd();

        if (memory.TO_keypressed) {
            memory.TO_keypressed = false;
            cc = cpu.getCCReg();
            if ((cc & 0x10) == 0) {
                cpu.IRQ();
            }
        }

        memory.mouseUpdate();
        vbl++;

        if (frameSkip == 0) {
            updateDisplay(false);
        }
        syncProcessor();
    }

    @Override
    public void updateDisplay(boolean wait) {
        if (display != null && display.isShowing()) {
            getBorderColor();
            display.updateImage(wait);
        }
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        video.setRendering(value == 0);
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    @Override
    public Processor getProcessor() {
        return cpu;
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
    public void keyPressed(KeyEvent e) {
        keyboard.keyPressed(e.getKeyCode());
    }

    @Override
    public void keyReleased(KeyEvent e) {
        keyboard.keyReleased(e.getKeyCode());
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] data = getFile(name);
        if (data != null && diskdrive != null) {
            // Ask user which drive to use
            int drive = selectDrive(name);
            if (drive >= 0 && drive < 4) {
                diskdrive.loadDisc(drive, name, data);
                System.out.println("Loaded disc image: " + name + " into drive " + drive);
            } else {
                System.out.println("Disc loading cancelled");
            }
        } else {
            System.out.println(
                    "Failed to load disc image: "
                            + name
                            + " (data="
                            + (data != null)
                            + ", diskdrive="
                            + (diskdrive != null)
                            + ")");
        }
    }

    /** Show dialog to select drive for disc image */
    private int selectDrive(String discName) {
        // Build options showing current disc status
        String[] options = new String[4];
        for (int i = 0; i < 4; i++) {
            String currentDisc = diskdrive.getDiscName(i);
            if (currentDisc != null) {
                // Extract just the filename
                int lastSlash =
                        Math.max(currentDisc.lastIndexOf('/'), currentDisc.lastIndexOf('\\'));
                String shortName =
                        (lastSlash >= 0) ? currentDisc.substring(lastSlash + 1) : currentDisc;
                options[i] = "Drive " + i + ": " + shortName;
            } else {
                options[i] = "Drive " + i + ": (empty)";
            }
        }

        // Extract filename for dialog title
        int lastSlash = Math.max(discName.lastIndexOf('/'), discName.lastIndexOf('\\'));
        String shortName = (lastSlash >= 0) ? discName.substring(lastSlash + 1) : discName;

        // Show dialog
        Object result =
                javax.swing.JOptionPane.showInputDialog(
                        display,
                        "Select drive for:\n" + shortName,
                        "Insert Disc",
                        javax.swing.JOptionPane.QUESTION_MESSAGE,
                        null,
                        options,
                        options[0]);

        if (result != null) {
            // Parse drive number from selection
            String selected = result.toString();
            if (selected.startsWith("Drive ")) {
                try {
                    return Integer.parseInt(selected.substring(6, 7));
                } catch (NumberFormatException e) {
                    return 0;
                }
            }
        }

        return -1; // Cancelled
    }

    @Override
    public Drive[] getFloppyDrives() {
        return diskdrive != null ? diskdrive.getDrives() : null;
    }

    @Override
    public void setPalette(int index) {}

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    public void dispose() {
        if (sound != null) {
            sound.stop();
            if (sound.getSoundPlayer() != null) {
                sound.getSoundPlayer().dispose();
            }
        }
        super.dispose();
    }

    public long getScreenClock() {
        return screenClock;
    }

    public int getCycleCount() {
        return cycleCount;
    }

    public int getLineCount() {
        return lineCount;
    }

    public MC6809 getCPU() {
        return cpu;
    }

    public TO8Sound getSound() {
        return sound;
    }

    public void setHalfSize(boolean value) {
        halfSize = value;
        if (video != null) {
            video.setHalfSize(value);
        }
    }

    public void setFloppyAudio(boolean enabled) {
        // Could add floppy sounds here
    }

    public void setPseudoStereo(boolean enabled) {
        if (sound != null) {
            sound.setPseudoStereo(enabled);
        }
    }
}
