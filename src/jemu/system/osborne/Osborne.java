/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Osborne 1: original 3.9936MHz Z80, 52x24 display, two 5.25-inch drives.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.osborne;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.util.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.sound.*;
import jemu.core.device.storage.floppy.*;
import jemu.ui.Display;
import jemu.util.diss.*;
/**
 * Osborne 1: original 3.9936MHz Z80, 52x24 display, two 5.25-inch drives. Board decoding/banking
 * verified against Osborne's technical manual and MAME osborne1.cpp (Wilbert Pol / Vas Crabb,
 * BSD-3-Clause; see licenses/OSBORNE-MAME-BSD.txt and OSBORNE_EN.md).
 */
public class Osborne extends Computer {
    public static final int CLOCK_HZ = 3993600, WIDTH = 416, HEIGHT = 240;
    final OsborneMemory memory = new OsborneMemory(this);
    final OsborneKeyboard keyboard = new OsborneKeyboard();
    final OsbornePIA ieee = new OsbornePIA(), videoPIA = new OsbornePIA();
    final OsborneSerial serial = new OsborneSerial();
    final OsborneFDC fdc = (OsborneFDC) addDevice(new OsborneFDC());
    final Drive[] drives = {new Drive(1), new Drive(1)};
    final SoundPlayer speaker = SoundUtil.getSoundPlayer(false);
    final Disassembler disassembler = new DissZ80();
    final Z80 cpu =
            new Z80(CLOCK_HZ) {
                protected int fetchOpCode() {
                    Osborne.this.memory.m1();
                    return super.fetchOpCode();
                }

                protected void interruptNotify() {
                    Osborne.this.memory.interruptAck();
                    setInterruptVector(
                            ieee.irqA()
                                    ? 0xf0
                                    : videoPIA.irqA() ? 0xf8 : serial.irq() ? 0xfc : 0xfe);
                }

                public void step() {
                    if (resetPending) {
                        resetPending = false;
                        Osborne.this.memory.interruptAck();
                        nmi();
                    }
                    super.step();
                }
            };
    byte[] font;
    private int line, lineCycles, fdcPhase, audioPhase, scrollY;
    private boolean resetPending, warp;
    private final StringBuilder printerText = new StringBuilder();

    public Osborne(String name) {
        super(name);
        setBasePath("osborne");
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        cpu.addInputDeviceMapping(new DeviceMapping(this, 0, 0));
        cpu.addOutputDeviceMapping(new DeviceMapping(this, 0, 0));
        for (int i = 0; i < 2; i++) fdc.setDrive(i, drives[i]);
        videoPIA.outputA = v -> fdc.fm = (v & 1) != 0;
        videoPIA.outputB = fdc::select;
        ieee.inputA = () -> 255;
        ieee.inputB = () -> 0xe8;
        ieee.outputA = v -> printerText.append((char) v);
        speaker.setFormat(SoundUtil.UPCM8);
    }

    public void initialise() {
        memory.rom = getRom(romPath + "OCC1_v144.BIN");
        font = getRom(romPath + "OCC1_char.BIN");
        if (memory.rom.length != 4096 || font.length != 2048)
            throw new IllegalStateException(
                    "Osborne BIOS must be 4096 bytes; character ROM 2048 bytes");
        super.initialise();
        setTimer(speaker);
        speaker.play();
    }

    public synchronized void reset() {
        boolean resume = isRunning();
        stop();
        line = lineCycles = fdcPhase = audioPhase = scrollY = 0;
        resetPending = false;
        memory.reset();
        keyboard.clear();
        ieee.reset();
        videoPIA.reset();
        serial.reset();
        fdc.reset();
        super.reset();
        cpu.clearInterrupt(1);
        if (resume) start();
    }

    public void cycle() {
        if (++fdcPhase == 4) {
            fdcPhase = 0;
            fdc.cycle();
        }
        if (serial.cycle()) updateIRQ();
        if ((audioPhase += speaker.getSampleRate()) >= CLOCK_HZ) {
            audioPhase -= CLOCK_HZ;
            int amp = (videoPIA.out[1] & 32) != 0 && (line % 10 & 4) != 0 ? 24 : 0;
            if (!GraphicsEnvironment.isHeadless()) speaker.writeMono(128 + amp);
        }
        if (++lineCycles == 256) {
            lineCycles = 0;
            if (line < HEIGHT && frameSkip == 0) drawLine(line);
            if (++line == 240) {
                videoPIA.line1(0, true);
                updateIRQ();
            }
            if (line == 260) {
                line = 0;
                scrollY = videoPIA.out[1] & 31;
                videoPIA.line1(0, false);
                updateIRQ();
                frame();
            }
        }
    }

    private void drawLine(int y) {
        if (display == null || font == null) return;
        int[] p = display.getPixels();
        if (p == null || p.length < WIDTH * HEIGHT) return;
        int row = ((scrollY + y / 10) << 7) & 0xf80,
                col = (videoPIA.out[0] >>> 1) + 11,
                ra = y % 10,
                off = y * WIDTH;
        for (int x = 0; x < 52; x++) {
            int a = row | ((col + x) & 127),
                    ch = memory.ram[0xf000 | a] & 255,
                    color = (memory.attr[a] & 128) != 0 ? 0xfff0f0f0 : 0xffb8b8b8,
                    bits = (ch & 128) != 0 && ra == 9 ? 255 : font[(ra << 7) | (ch & 127)] & 255;
            for (int b = 7; b >= 0; b--) p[off++] = (bits & (1 << b)) != 0 ? color : 0xff000000;
        }
    }

    private void frame() {
        if (display != null && frameSkip == 0) display.updateImage(false);
        if (!GraphicsEnvironment.isHeadless() && !warp) syncProcessor();
    }

    void updateIRQ() {
        if (cpu == null) return;
        if (ieee.irqA() || videoPIA.irqA() || serial.irq()) {
            cpu.setInterruptVector(ieee.irqA() ? 0xf0 : videoPIA.irqA() ? 0xf8 : 0xfc);
            cpu.setInterrupt(1);
        } else cpu.clearInterrupt(1);
    }

    int ioRead(int off) {
        int data = 255;
        if ((off & 0x900) == 0x100) data &= fdc.readPort(off & 3);
        if ((off & 0x900) == 0x900) data &= ieee.read(off & 3);
        if ((off & 0xa00) == 0x200) data &= keyboard.read(off & 255);
        if ((off & 0xa00) == 0xa00) data &= serial.read(off & 1);
        if ((off & 0xc00) == 0xc00) data &= videoPIA.read(off & 3);
        updateIRQ();
        return data;
    }

    void ioWrite(int off, int data) {
        if ((off & 0x900) == 0x100) fdc.writePort(off & 3, data);
        if ((off & 0x900) == 0x900) ieee.write(off & 3, data);
        if ((off & 0xa00) == 0xa00) serial.write(off & 1, data);
        if ((off & 0xc00) == 0xc00) videoPIA.write(off & 3, data);
        updateIRQ();
    }

    public int readPort(int port) {
        return 255;
    }

    public void writePort(int port, int value) {
        memory.bank(port & 3);
    }

    public void keyPressed(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.VK_F12) resetPending = true;
        else keyboard.key(e.getKeyCode(), true);
    }

    public void keyReleased(KeyEvent e) {
        keyboard.key(e.getKeyCode(), false);
    }

    public void displayLostFocus() {
        keyboard.clear();
    }

    public Processor getProcessor() {
        return cpu;
    }

    public OsborneMemory getMemory() {
        return memory;
    }

    public Disassembler getDisassembler() {
        return disassembler;
    }

    public Dimension getDisplaySize(boolean large) {
        return new Dimension(WIDTH, HEIGHT);
    }

    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    public int getBorderColor() {
        return 0xff000000;
    }

    public void setPalette(int n) {}

    public String fdcState() {
        return fdc.state();
    }

    public Drive[] getFloppyDrives() {
        return drives;
    }

    public OsborneSerial getSerialPort() {
        return serial;
    }

    public String getPrinterText() {
        return printerText.toString();
    }

    public String getScreenText() {
        StringBuilder s = new StringBuilder();
        for (int y = 0; y < 24; y++) {
            int row = ((scrollY + y) << 7) & 0xf80, col = (videoPIA.out[0] >>> 1) + 11;
            for (int x = 0; x < 52; x++) {
                int ch = memory.ram[0xf000 | (row | ((col + x) & 127))] & 127;
                s.append(ch >= 32 && ch < 127 ? (char) ch : ' ');
            }
            s.append('\n');
        }
        return s.toString();
    }

    public void loadFileImpl(int type, String name) throws Exception {
        mountDisk(0, name);
    }

    public void mountDisk(int unit, String name) throws Exception {
        if (unit < 0 || unit >= 2) throw new IOException("Osborne has drives A and B only");
        OsborneDisk d = new OsborneDisk(name, getFile(name));
        drives[unit].setDisc(Drive.BOTH_HEADS, d);
        drives[unit].setWriteProtected(!d.isWritable());
    }

    public void ejectDisk(int unit) {
        if (unit >= 0 && unit < 2) drives[unit].removeDisc();
    }

    public void setWarpMode(boolean value) {
        warp = value;
        speaker.setUnrestrictedPlayback(value);
    }

    public boolean isWarpMode() {
        return warp;
    }

    public void dispose() {
        super.dispose();
        fdc.reset();
        speaker.dispose();
        for (Drive d : drives) d.setActive(false);
    }
}
