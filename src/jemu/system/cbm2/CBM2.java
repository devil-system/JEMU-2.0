/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Commodore CBM-II board: 6509, two 6525 TPIs, 6526 CIA, 6581 SID.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cbm2;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.util.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.io.M6526;
import jemu.core.device.sound.*;
import jemu.system.c64.*;
import jemu.system.pet.PETIEEE;
import jemu.core.device.storage.floppy.*;
import jemu.ui.Display;
import jemu.util.diss.*;

/**
 * Commodore CBM-II board: 6509, two 6525 TPIs, 6526 CIA, 6581 SID. Board wiring checked against
 * Commodore manuals and VICE CBM-II sources.
 */
public class CBM2 extends Computer {
    public final boolean p500, highProfile;
    public final int ramKB, clockHz;
    final Joystick joystick = new Joystick();
    final MC6509 cpu;
    final CBM2Memory memory;
    final CBM2Keyboard keyboard = new CBM2Keyboard();
    final CBM2TPI tpi1 = new CBM2TPI(), tpi2 = new CBM2TPI();
    final IEEE488DriveService ieee;
    final M6526 cia;
    final CBM2Serial serial;
    final SID sid;
    final VICII vic;
    final Disassembler diss = new Diss6502();
    final int[] crtc = new int[32];
    int crtcIndex, charBank, line, lineCycle, frames;
    final boolean headless = GraphicsEnvironment.isHeadless();
    int audioPhase;
    byte[] font;
    boolean warp, staticVideo, staticDots;
    int videoBank;

    public CBM2(String name) {
        super(name);
        setBasePath("cbm2");
        p500 = name.equalsIgnoreCase("P500");
        highProfile = name.contains("71") || name.contains("72");
        ramKB = p500 ? 64 : (name.endsWith("20") ? 256 : 128);
        clockHz = p500 ? 985248 : 2000000;
        ieee = new IEEE488DriveService(this, clockHz);
        ieee.setDirectoryLoadAddress(3);
        memory = new CBM2Memory(this, ramKB, p500);
        cpu = new MC6509(clockHz);
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        serial = new CBM2Serial(clockHz);
        serial.irqLine = v -> tpi1.line(4, v != 0);
        sid = new SID(clockHz, false);
        setTimer(sid.getSoundPlayer());
        cia =
                new M6526() {
                    public int readPort(int a) {
                        if ((a & 15) == 0) {
                            int mode = ports[0].getPortMode();
                            int data = (ieee.DIOin() & ~mode) | (getPortAOutput() & mode);
                            if (p500) {
                                if ((joystick.getState(0) & 16) == 0) data &= ~64;
                                if ((joystick.getState(1) & 16) == 0) data &= ~128;
                            }
                            return data;
                        }
                        if (p500 && (a & 15) == 1)
                            return super.readPort(a)
                                    & ((joystick.getState(0) & 15)
                                            | ((joystick.getState(1) & 15) << 4));
                        return super.readPort(a);
                    }

                    public void writePort(int a, int v) {
                        super.writePort(a, v);
                        if ((a & 15) == 0 || (a & 15) == 2) updateDataBus();
                    }
                };
        cia.setInterruptDevice(
                new Device("CIA to TPI") {
                    public void setInterrupt(int mask) {
                        tpi1.line(2, false);
                    }

                    public void clearInterrupt(int mask) {
                        tpi1.line(2, true);
                    }
                },
                1);
        tpi1.irqChanged =
                () -> {
                    if (tpi1.irq()) cpu.setInterrupt(1);
                    else cpu.clearInterrupt(1);
                };
        tpi1.input[0] =
                () ->
                        7
                                | (ieee.DAVin() ? 16 : 0)
                                | (ieee.EOIin() ? 32 : 0)
                                | (ieee.NDACin() ? 64 : 0)
                                | (ieee.NRFDin() ? 128 : 0)
                                | ((tpi1.pins(0) & 8) != 0 ? 8 : 0);
        tpi1.input[1] = () -> 0x9f;
        tpi1.output[0] = this::updateHandshake;
        tpi1.outputCA =
                v -> {
                    charBank = v != 0 ? 256 : 0;
                    staticVideo = v != 0;
                };
        tpi1.outputCB = v -> staticDots = v != 0;
        tpi2.input[2] =
                () ->
                        keyboard.scan(tpi2.pins(0) | (tpi2.pins(1) << 8))
                                | (highProfile ? 0xc0 : p500 ? 0xc0 : 0x00);
        tpi2.output[2] = this::selectVideoBank;
        vic =
                p500
                        ? new VICII(this, 1) {
                            protected int readVideoMatrixByte(int a) {
                                return staticVideo
                                        ? memory.system[0xc000 | (a & 0x13ff)] & 255
                                        : memory.ram[(videoBank << 14) | (a & 0x3fff)] & 255;
                            }

                            protected int readVicByte(int a) {
                                return staticDots
                                        ? font == null ? 255 : font[a & 4095] & 255
                                        : memory.ram[(videoBank << 14) | (a & 0x3fff)] & 255;
                            }
                        }
                        : null;
        if (vic != null) {
            vic.setMemory(memory.ram);
            vic.setInterruptDevice(
                    new Device("VIC to TPI") {
                        public void setInterrupt(int m) {
                            tpi1.line(1, false);
                        }

                        public void clearInterrupt(int m) {
                            tpi1.line(1, true);
                        }
                    },
                    1);
            vic.setEventDevice(this, 2, 3);
        }
    }

    private void selectVideoBank(int v) {
        videoBank = (v >>> 6) & 3;
        if (vic != null) vic.setBank(videoBank << 14);
    }

    void updateDataBus() {
        ieee.DIOout((tpi1.pins(0) & 2) != 0 ? cia.getPortAOutput() | ~cia.getPortADDR() : 255);
    }

    void updateHandshake(int v) {
        updateDataBus();
        if ((v & 2) != 0) {
            ieee.NDACout(true);
            ieee.NRFDout(true);
            ieee.ATNout((v & 8) != 0);
            ieee.EOIout((v & 32) != 0);
            ieee.DAVout((v & 16) != 0);
        } else {
            ieee.DAVout(true);
            ieee.EOIout(true);
            ieee.ATNout(true);
            ieee.NRFDout((v & 128) != 0);
            ieee.NDACout((v & 64) != 0);
        }
    }

    public void initialise() {
        ieee.initialise();
        String basic =
                p500
                        ? "basic-901235+6-02.bin"
                        : ramKB == 128 ? "basic-901242+3-04a.bin" : "basic-901240+1-03.bin";
        String kernal = p500 ? "kernal-901234-02.bin" : "kernal-901244-04a.bin";
        String chars =
                p500
                        ? "chargen-901225-01.bin"
                        : highProfile ? "chargen-901232-01.bin" : "chargen-901237-01.bin";
        byte[] b = getRom(romPath + basic), k = getRom(romPath + kernal);
        font = getRom(romPath + chars);
        if (b.length != 16384 || k.length != 8192 || font.length != 4096)
            throw new IllegalStateException(
                    "CBM-II requires 16K BASIC, 8K KERNAL and 4K character ROM");
        System.arraycopy(b, 0, memory.system, 0x8000, b.length);
        System.arraycopy(k, 0, memory.system, 0xe000, k.length);
        if (p500) {
            System.arraycopy(font, 0, memory.system, 0xc000, 4096);
            vic.setCharacterRom(font);
        }
        super.initialise();
        sid.getSoundPlayer().play();
    }

    public synchronized void reset() {
        boolean running = isRunning();
        stop();
        line = lineCycle = frames = charBank = audioPhase = 0;
        crtcIndex = 0;
        Arrays.fill(crtc, 0);
        crtc[0] = 49;
        crtc[1] = 40;
        crtc[2] = 45;
        crtc[4] = 30;
        crtc[6] = 25;
        crtc[7] = 28;
        crtc[9] = 7;
        memory.reset();
        keyboard.clear();
        joystick.reset();
        ieee.reset();
        cia.reset();
        serial.reset();
        tpi1.reset();
        tpi2.reset();
        sid.reset();
        if (vic != null) vic.reset();
        super.reset();
        if (running) start();
    }

    public void cycle() {
        cia.cycle();
        serial.cycle();
        ieee.checkTimeout();
        sid.cycle();
        if ((audioPhase += sid.getSoundPlayer().getSampleRate()) >= clockHz) {
            audioPhase -= clockHz;
            if (!headless) sid.writeAudio();
        }
        if (p500) {
            vic.cycle();
            return;
        }
        if (++lineCycle >= Math.max(1, crtc[0] + 1)) {
            lineCycle = 0;
            int height = (crtc[9] & 31) + 1;
            line++;
            int vs = crtc[7] * height;
            if (line == vs) tpi1.line(0, false);
            if (line == vs + Math.max(1, (crtc[3] >>> 4) & 15)) tpi1.line(0, true);
            int total = Math.max(1, (crtc[4] + 1) * height + crtc[5]);
            if (line >= total) {
                line = 0;
                frame();
            }
        }
    }

    public int event(int id) {
        if (id == 1) {
            tpi1.line(0, false);
            tpi1.line(0, true);
            frame();
        } else if (id == 2) cpu.setReady(false);
        else if (id == 3) cpu.setReady(true);
        return 0;
    }

    void frame() {
        frames++;
        cia.todTick();
        if (display != null && frameSkip == 0) {
            if (!p500) renderCRTC();
            display.updateImage(false);
        }
        if (!headless && !warp) syncProcessor();
    }

    void renderCRTC() {
        if (crtc[0] < 80 || crtc[1] == 0 || crtc[6] == 0) return;
        int[] pixels = display.getPixels();
        if (pixels == null || pixels.length < 640 * (highProfile ? 350 : 200)) return;
        Arrays.fill(pixels, 0xff000000);
        int cols = Math.min(80, crtc[1]),
                rows = Math.min(32, crtc[6]),
                height = (crtc[9] & 31) + 1,
                start = ((crtc[12] << 8) | crtc[13]) & 2047,
                cursor = ((crtc[14] << 8) | crtc[15]) & 2047;
        boolean blink =
                (crtc[10] & 0x60) == 0
                        || (crtc[10] & 0x60) != 0x20
                                && (frames & ((crtc[10] & 0x60) == 0x60 ? 32 : 16)) == 0;
        for (int y = 0; y < Math.min(highProfile ? 350 : 200, rows * height); y++)
            for (int x = 0; x < cols; x++) {
                int address = (start + (y / height) * cols + x) & 2047,
                        ch = memory.system[0xd000 | address] & 255,
                        ra = y % height,
                        bits =
                                ra < 16
                                        ? font[
                                                        (((ch & 127) << 4)
                                                                        + ra
                                                                        + (charBank != 0
                                                                                ? 2048
                                                                                : 0))
                                                                & 4095]
                                                & 255
                                        : 0;
                if ((ch & 128) != 0) bits ^= 255;
                if (address == cursor && blink && ra >= (crtc[10] & 31) && ra <= (crtc[11] & 31))
                    bits ^= 255;
                for (int bit = 0; bit < 8; bit++)
                    pixels[y * 640 + x * 8 + bit] =
                            (bits & (128 >> bit)) != 0 ? 0xff80e080 : 0xff000000;
            }
    }

    int ioRead(int a) {
        switch (a & 0xff00) {
            case 0xd800:
                return p500 ? vic.readPort(a) : ((a & 1) == 0 ? 0 : crtc[crtcIndex]);
            case 0xda00:
                return sid.readPort(a);
            case 0xdc00:
                return cia.readPort(a);
            case 0xdd00:
                return serial.read(a);
            case 0xde00:
                return tpi1.read(a);
            case 0xdf00:
                return tpi2.read(a);
            default:
                return 255;
        }
    }

    void ioWrite(int a, int v) {
        switch (a & 0xff00) {
            case 0xd800:
                if (p500) vic.writePort(a, v);
                else if ((a & 1) == 0) crtcIndex = v & 31;
                else crtc[crtcIndex] = v;
                break;
            case 0xda00:
                sid.writePort(a, v);
                break;
            case 0xdc00:
                cia.writePort(a, v);
                break;
            case 0xdd00:
                serial.write(a, v);
                break;
            case 0xde00:
                tpi1.write(a, v);
                break;
            case 0xdf00:
                tpi2.write(a, v);
                break;
        }
    }

    public void setDisplay(Display d) {
        super.setDisplay(d);
        if (vic != null) vic.setDisplay(d);
    }

    public Dimension getDisplaySize(boolean large) {
        return p500 ? vic.getDisplaySize(large) : new Dimension(640, highProfile ? 350 : 200);
    }

    public Dimension getDisplayScale(boolean large) {
        return p500
                ? (large ? Display.SCALE_2 : Display.SCALE_1)
                : highProfile ? Display.SCALE_1 : Display.SCALE_1X2;
    }

    public void setPalette(int n) {
        if (vic != null) vic.setPalette(n);
    }

    public int getBorderColor() {
        return 0xff000000;
    }

    public Processor getProcessor() {
        return cpu;
    }

    public CBM2Memory getMemory() {
        return memory;
    }

    public Disassembler getDisassembler() {
        return diss;
    }

    public CBM2Serial getSerialPort() {
        return serial;
    }

    public Joystick getJoystick() {
        return joystick;
    }

    public void keyPressed(KeyEvent e) {
        if (p500) joystick.keyPressed(e.getKeyCode(), e.getKeyLocation());
        keyboard.key(e, true);
    }

    public void keyReleased(KeyEvent e) {
        if (p500) joystick.keyReleased(e.getKeyCode(), e.getKeyLocation());
        keyboard.key(e, false);
    }

    public void displayLostFocus() {
        keyboard.clear();
        joystick.reset();
    }

    public String getScreenText() {
        StringBuilder s = new StringBuilder();
        int cols = p500 ? 40 : 80,
                rows = 25,
                start = p500 ? 0 : ((crtc[12] << 8) | crtc[13]) & 2047;
        for (int y = 0; y < rows; y++) {
            for (int x = 0; x < cols; x++) {
                int ch = memory.system[0xd000 | ((start + y * cols + x) & 2047)] & 127;
                s.append(ch < 32 ? (char) (ch + 64) : ch < 96 ? (char) ch : ' ');
            }
            s.append('\n');
        }
        return s.toString();
    }

    public void loadFileImpl(int type, String name) throws Exception {
        mountDisk(0, name);
    }

    public void mountDisk(int unit, String name) throws Exception {
        if (unit < 0 || unit > 1) throw new IOException("IEEE drive unit must be 0 or 1");
        byte[] bytes = getFile(name);
        D64DiscImage disk;
        if (name.toLowerCase(Locale.ROOT).matches(".*\\.(d64|d80|d82)"))
            disk = new CBM2Disk(name, bytes);
        else {
            if (bytes.length < 2) throw new IOException("Truncated PRG");
            disk = new D64DiscImage();
            disk.formatDisk("JEMU PRG", "00");
            String base =
                    new File(name)
                            .getName()
                            .replaceFirst("(?i)\\.prg$", "")
                            .toUpperCase(Locale.ROOT);
            if (!disk.saveFile(base, bytes, D64DiscImage.FILE_PRG))
                throw new IOException("PRG does not fit the virtual drive");
        }
        ieee.mount(unit, disk);
    }

    public Drive[] getFloppyDrives() {
        return ieee.getDrives();
    }

    public boolean isLowLevelDrive() {
        return ieee.isLowLevel();
    }

    public void setLowLevelDrive(boolean value) {
        ieee.setLowLevel(value);
        reset();
    }

    public D64DiscImage getCurrentDisk() {
        return ieee.getDisk();
    }

    public void ejectDisk(int unit) {
        if (unit >= 0 && unit < 2) {
            ieee.eject(unit);
        }
    }

    public void setWarpMode(boolean b) {
        warp = b;
        sid.getSoundPlayer().setUnrestrictedPlayback(b);
    }

    public boolean isWarpMode() {
        return warp;
    }

    public void dispose() {
        super.dispose();
        sid.getSoundPlayer().dispose();
    }
}
