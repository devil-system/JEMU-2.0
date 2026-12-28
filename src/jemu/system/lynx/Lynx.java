/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Camputers Lynx 48K/96K and the distinct 6 MHz 128K architecture.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.lynx;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.io.*;
import java.util.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.sound.*;
import jemu.core.device.storage.floppy.*;
import jemu.ui.Display;
import jemu.util.diss.*;

/** Camputers Lynx 48K/96K and the distinct 6 MHz 128K architecture. */
public class Lynx extends Computer {
    private final int model, clock;
    protected final LynxMemory memory;
    protected final LynxKeyboard keyboard = new LynxKeyboard();
    protected final Z80 cpu;
    protected final LynxVideo video;
    protected final LynxFDC fdc;
    protected final Drive[] drives = {new Drive(2), new Drive(2)};
    protected SoundPlayer player = SoundUtil.getSoundPlayer(false);
    private final Disassembler disassembler = new DissZ80();
    private LynxTape tape;
    private long videoClock;
    private int fdcClock, audioClock, dac = 32, tapeOut = 32;
    private boolean breakDown, videoIrq;
    private long fallbackFrame;
    private final StringBuilder printer = new StringBuilder();
    private ByteArrayOutputStream recording;

    public Lynx(String name) {
        super(name);
        setBasePath("lynx");
        model = name.contains("128") ? 128 : name.contains("96") ? 96 : 48;
        clock = model == 128 ? 6000000 : 4000000;
        memory = new LynxMemory(model);
        cpu = new Z80(clock);
        video = (LynxVideo) addDevice(new LynxVideo(this, memory, model == 128));
        fdc = (LynxFDC) addDevice(new LynxFDC());
        for (int i = 0; i < 2; i++) fdc.setDrive(i, drives[i]);
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        cpu.addInputDeviceMapping(new DeviceMapping(this, 0, 0));
        cpu.addOutputDeviceMapping(new DeviceMapping(this, 0, 0));
    }

    public int getModel() {
        return model;
    }

    public boolean isVideoInterferenceEnabled() {
        return video.isInterference();
    }

    public void setVideoInterferenceEnabled(boolean enabled) {
        video.setInterference(enabled);
    }

    public void initialise() {
        String[] names =
                model == 48
                        ? new String[] {"lynx48-1.ic46", "lynx48-2.ic45"}
                        : model == 96
                                ? new String[] {"lynx9646.ic46", "lynx9645.ic45", "lynx9644.ic44"}
                                : new String[] {"lynx128-1.ic1", "lynx128-2.ic2", "lynx128-3.ic3"};
        for (int i = 0; i < names.length; i++) {
            byte[] b = getRom(romPath + names[i]);
            if (b == null || b.length == 0)
                throw new IllegalStateException("Missing Lynx ROM: " + names[i]);
            memory.rom(i * 8192, b);
        }
        if (model != 48) memory.rom(0xe000, getRom(romPath + "dosrom.rom"));
        super.initialise();
        setTimer(player);
        player.play();
    }

    public synchronized void reset() {
        boolean resume = isRunning();
        stop();
        memory.reset();
        keyboard.clear();
        video.reset();
        fdc.reset();
        fdc.control(0);
        breakDown = videoIrq = false;
        videoClock = fallbackFrame = 0;
        fdcClock = audioClock = 0;
        dac = 32;
        super.reset();
        if (resume) start();
    }

    public void cycle() {
        videoClock += model == 128 ? 1500000 : 750000;
        while (videoClock >= clock) {
            videoClock -= clock;
            video.cycle();
        }
        if (model != 48 && ++fdcClock == clock / 1000000) {
            fdcClock = 0;
            fdc.cycle();
        }
        if (tape != null && motor()) tape.cycle();
        if ((audioClock += player.getSampleRate()) >= clock) {
            audioClock -= clock;
            player.writeMono(128 + (dac - 32) * 3);
            if (recording != null) {
                int sample = motor() ? (tapeOut - 32) * 1024 : 0;
                recording.write(sample);
                recording.write(sample >>> 8);
            }
        }
        if (++fallbackFrame >= clock / 25) {
            fallbackFrame = 0;
            if (video.getReg(6) == 0) vSync();
        }
    }

    boolean motor() {
        return (memory.control & (model == 128 ? 8 : 2)) != 0;
    }

    void videoInterrupt(boolean on) {
        videoIrq = on;
        updateIRQ();
    }

    private void updateIRQ() {
        if (videoIrq || breakDown) cpu.setInterrupt(1);
        else cpu.clearInterrupt(1);
    }

    protected void vSync() {
        fallbackFrame = 0;
        if (display != null && frameSkip == 0) {
            System.arraycopy(video.pixels, 0, display.getPixels(), 0, video.pixels.length);
            display.updateImage(false);
        }
        syncProcessor();
    }

    public int readPort(int port) {
        int p = port & 255, low = p & 127;
        if (model != 48 && low >= 0x50 && low <= 0x53) return fdc.readPort(low & 3);
        if (p == 0x80) {
            int row = (port >>> 8) & 15, v = keyboard.read(row);
            if (model != 128
                    && row == 0
                    && tape != null
                    && motor()
                    && (video.getReg(12) & 0x20) != 0) v = (v & 254) | tape.bit();
            return v;
        }
        if (p == 0x82 && model == 128) return 0xfb | (tape != null && tape.bit() == 0 ? 4 : 0);
        if (p == 0x86) return video.isVSync() ? 32 : 0;
        if (p == 0x87) return video.getReg(video.getSelectedRegister());
        return 255;
    }

    public void writePort(int port, int value) {
        value &= 255;
        int p = port & 255, low = p & 127;
        if (model != 128 && low == 0x7f) {
            memory.bank = value;
            return;
        }
        if (model != 48 && low >= 0x54 && low <= 0x57) {
            fdc.writePort(low & 3, value);
            return;
        }
        if (model != 48 && low == 0x58) {
            memory.diskControl = value;
            fdc.control(value);
            return;
        }
        if (p == 0x80) {
            boolean wasOn = motor();
            memory.control = value;
            video.controlChanged(value);
            if (!wasOn && motor() && tape != null && model != 128) {
                int coarse = memory.user[0x629d] & 255, fine = memory.user[0x629e] & 255;
                int speed =
                        coarse == 1 && fine == 1
                                ? 900
                                : coarse == 2 && fine == 4
                                        ? 1200
                                        : coarse == 2 && fine == 2
                                                ? 1500
                                                : coarse == 2 && fine == 1
                                                        ? 1800
                                                        : coarse == 3 && fine == 2 ? 2100 : 600;
                tape.speed(speed);
            }
            return;
        }
        if (p == 0x82 && model == 128) {
            memory.bank = value;
            return;
        }
        if (p == 0x84) {
            tapeOut = value & 63;
            if (!motor()) dac = tapeOut;
            return;
        }
        if (p == 0x86) {
            video.setSelectedRegister(value & 31);
            return;
        }
        if (p == 0x87) {
            video.setRegister(video.getSelectedRegister(), value);
            return;
        }
        if (model == 128 && low == 0x7e) printer.append((char) value);
    }

    public void keyPressed(KeyEvent e) {
        keyboard.key(e.getKeyCode(), true);
        if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
            breakDown = true;
            updateIRQ();
        }
    }

    public void keyReleased(KeyEvent e) {
        keyboard.key(e.getKeyCode(), false);
        if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
            breakDown = false;
            updateIRQ();
        }
    }

    public void displayLostFocus() {
        keyboard.clear();
        breakDown = false;
        updateIRQ();
    }

    public Processor getProcessor() {
        return cpu;
    }

    public LynxMemory getMemory() {
        return memory;
    }

    public Disassembler getDisassembler() {
        return disassembler;
    }

    public Dimension getDisplaySize(boolean large) {
        return new Dimension(LynxVideo.WIDTH, LynxVideo.HEIGHT);
    }

    public Dimension getDisplayScale(boolean large) {
        return Display.SCALE_1;
    }

    public int getBorderColor() {
        return 0;
    }

    public void setPalette(int n) {}

    public Drive[] getFloppyDrives() {
        return model == 48 ? new Drive[0] : drives;
    }

    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".ldf")) {
            mountDisk(0, name);
            return;
        }
        byte[] b = getFile(name);
        if (lower.endsWith(".tap")) tape = LynxTape.tap(b, clock, model == 128 ? 1200 : 600);
        else if (lower.endsWith(".wav")) tape = LynxTape.wav(b, clock);
        else throw new IOException("Lynx supports TAP/WAV cassettes and LDF disks");
    }

    public void mountDisk(int unit, String path) throws Exception {
        if (model == 48) throw new IOException("Lynx disk controller requires 96K or 128K");
        if (unit < 0 || unit >= 2) throw new IOException("Invalid Lynx drive");
        LynxDisk disk = new LynxDisk(path, getFile(path));
        drives[unit].setDisc(Drive.BOTH_HEADS, disk);
        drives[unit].setWriteProtected(!disk.writable());
    }

    public String getTapeDirectory() {
        return tape == null ? "No cassette" : tape.directory;
    }

    public int getTapePosition() {
        return tape == null ? 0 : tape.percent();
    }

    public void rewindTape() {
        if (tape != null) tape.rewind();
    }

    public void playTape(boolean on) {
        if (tape != null) tape.play(on);
    }

    public void ejectTape() {
        tape = null;
    }

    public String getPrinterText() {
        return printer.toString();
    }

    public void startTapeRecording() {
        recording = new ByteArrayOutputStream();
    }

    public boolean isTapeRecording() {
        return recording != null;
    }

    public void saveTapeRecording(String path) throws Exception {
        if (recording == null) throw new IOException("No cassette recording");
        byte[] data = recording.toByteArray();
        javax.sound.sampled.AudioFormat fmt =
                new javax.sound.sampled.AudioFormat(player.getSampleRate(), 16, 1, true, false);
        try (javax.sound.sampled.AudioInputStream audio =
                new javax.sound.sampled.AudioInputStream(
                        new ByteArrayInputStream(data), fmt, data.length / 2)) {
            javax.sound.sampled.AudioSystem.write(
                    audio, javax.sound.sampled.AudioFileFormat.Type.WAVE, new File(path));
        }
        recording = null;
    }

    public void dispose() {
        super.dispose();
        fdc.reset();
        for (Drive d : drives) d.setActive(false);
        player.dispose();
    }

    @Override
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return new jemu.core.device.tape.TapeDeck(this, () -> tape != null, "tap", "wav")
                .transport(
                        () -> playTape(true),
                        () -> playTape(false),
                        this::rewindTape,
                        this::ejectTape)
                .progress(this::getTapePosition)
                .status(
                        () ->
                                (tape != null && tape.isPlaying() ? "Playing: " : "Paused: ")
                                        + getTapeDirectory());
    }
}
