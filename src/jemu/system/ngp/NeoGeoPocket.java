/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Neo Geo Pocket hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ngp;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.io.*;
import java.nio.file.*;
import jemu.core.cpu.Processor;
import jemu.core.device.Computer;
import jemu.core.device.memory.Memory;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;

/** Neo Geo Pocket / Color, using the MIT NgpCraft core through a frame-sized JNI seam. */
public class NeoGeoPocket extends Computer {
    final PocketCPU cpu = new PocketCPU(this);
    PocketMachine machine;
    private PocketAudio audio;
    private volatile int buttons;
    private int frames;
    private long lastFrame;
    private volatile String emulationError;
    private final Memory memory =
            new Memory("Pocket 24-bit bus", 24) {
                public int readByte(int address) {
                    return machine == null ? 255 : machine.read(address, 1)[0] & 255;
                }

                public int writeByte(int address, int value) {
                    if (machine != null) machine.write(address, value);
                    return value;
                }
            };
    // Explicit byte view until a TLCS-900/H disassembler is provided; never decode as Z80.
    private final Disassembler disassembler =
            new Disassembler() {
                {
                    addrMask = 0xffffff;
                }

                public String disassemble(Memory m, int[] a) {
                    int p = nextAddress(a);
                    return String.format("DB $%02X", m.readByte(p) & 255);
                }
            };

    public NeoGeoPocket(String name) {
        super(name);
        setBasePath("ngp");
        cpu.setMemoryDevice(memory);
    }

    public void initialise() {
        try {
            String filename = getName().equalsIgnoreCase("NGP") ? "ngp_bios.bin" : "ngpc_bios.bin";
            byte[] bios =
                    jemu.util.RomFiles.exists(romPath + filename)
                            ? jemu.util.RomFiles.read(romPath + filename)
                            : jemu.util.RomFiles.read("system/ngp/bios_hle.bin");
            if (bios.length != 65536)
                throw new IOException("Pocket BIOS must be exactly 65536 bytes");
            machine =
                    new PocketMachine(
                            bios, getName().equalsIgnoreCase("NGP"), Paths.get("system/ngp/save"));
            if (!java.awt.GraphicsEnvironment.isHeadless()) audio = new PocketAudio();
            super.initialise();
        } catch (Exception e) {
            throw new IllegalStateException("Neo Geo Pocket initialization failed", e);
        }
    }

    public synchronized void reset() {
        boolean resume = isRunning();
        stop();
        try {
            if (machine != null) machine.reset();
            cpu.reset();
            buttons = 0;
            frames = 0;
            lastFrame = 0;
            emulationError = null;
            if (audio != null) audio.flush();
        } finally {
            if (resume) start();
        }
    }

    public void loadFileImpl(int type, String filename) throws Exception {
        byte[] bytes = getFile(filename);
        if (bytes == null) throw new IOException("Cannot read cartridge: " + filename);
        boolean resume = isRunning();
        stop();
        try {
            machine.load(bytes);
            cpu.reset();
            buttons = 0;
            frames = 0;
            lastFrame = 0;
            emulationError = null;
            if (audio != null) audio.flush();
        } finally {
            if (resume) start();
        }
    }

    void advance(boolean single) {
        int samples = machine.advance(buttons, single);
        long[] info = machine.info;
        cpu.elapsed(info[0]);
        int status = (int) info[2];
        if (status != 0 && status != 1 && status != 41) {
            emulationError =
                    String.format(
                            "Core stopped: status %d, PC %06X, opcode %02X",
                            status, info[4], info[5]);
            System.err.println("[NGP] " + emulationError);
            cpu.stop();
            return;
        }
        if (audio != null) audio.write(machine.audio, samples);
        if (!single || info[3] != lastFrame) {
            lastFrame = info[3];
            if (display != null && frameSkip == 0) {
                int[] dst = display.getPixels();
                if (dst.length >= machine.pixels.length)
                    System.arraycopy(machine.pixels, 0, dst, 0, machine.pixels.length);
                display.updateImage(false);
            }
            if (++frames % 120 == 0) machine.flushSave();
            syncProcessor();
        }
    }

    public String getEmulationError() {
        return emulationError;
    }

    public Processor getProcessor() {
        return cpu;
    }

    public Memory getMemory() {
        return memory;
    }

    public Disassembler getDisassembler() {
        return disassembler;
    }

    public Dimension getDisplaySize(boolean large) {
        return new Dimension(160, 152);
    }

    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_4 : Display.SCALE_2;
    }

    public int getBorderColor() {
        return 0;
    }

    public void setPalette(int n) {}

    private void key(int code, boolean down) {
        int mask;
        switch (code) {
            case KeyEvent.VK_UP:
            case KeyEvent.VK_KP_UP:
            case KeyEvent.VK_NUMPAD8:
                mask = 1;
                break;
            case KeyEvent.VK_DOWN:
            case KeyEvent.VK_KP_DOWN:
            case KeyEvent.VK_NUMPAD2:
                mask = 2;
                break;
            case KeyEvent.VK_LEFT:
            case KeyEvent.VK_KP_LEFT:
            case KeyEvent.VK_NUMPAD4:
                mask = 4;
                break;
            case KeyEvent.VK_RIGHT:
            case KeyEvent.VK_KP_RIGHT:
            case KeyEvent.VK_NUMPAD6:
                mask = 8;
                break;
            case KeyEvent.VK_Z:
            case KeyEvent.VK_SPACE:
                mask = 16;
                break;
            case KeyEvent.VK_X:
            case KeyEvent.VK_CONTROL:
                mask = 32;
                break;
            case KeyEvent.VK_ENTER:
            case KeyEvent.VK_1:
                mask = 64;
                break;
            default:
                return;
        }
        if (down) buttons |= mask;
        else buttons &= ~mask;
    }

    public void keyPressed(KeyEvent e) {
        key(e.getKeyCode(), true);
    }

    public void keyReleased(KeyEvent e) {
        key(e.getKeyCode(), false);
    }

    public void displayLostFocus() {
        buttons = 0;
    }

    public void dispose() {
        super.dispose();
        try {
            if (machine != null) machine.close();
        } finally {
            if (audio != null) audio.close();
        }
    }
}
