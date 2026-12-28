/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      NKC Z80CPU + ROA64 + GDP64K + KEY + CAS + IOE + optional SOUND.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nkc;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.tape.TapeDeck;
import jemu.ui.Display;
import jemu.util.diss.*;

/** NKC Z80CPU + ROA64 + GDP64K + KEY + CAS + IOE + optional SOUND. */
public class NKC extends Computer {
    public static final int CLOCK_HZ = 4000000, WIDTH = 512, HEIGHT = 256;
    final NKCMemory memory = new NKCMemory();
    final Z80 cpu = new Z80(CLOCK_HZ);
    final NKCGDP gdp = new NKCGDP(this);
    final NKCSound sound = new NKCSound();
    final NKCCassette cassette = new NKCCassette(this);
    final Disassembler disassembler = new DissZ80();
    long ticks;
    int framePhase, samplePhase;
    boolean soundEnabled = true, warp;
    private final ArrayDeque<Integer> keys = new ArrayDeque<Integer>();
    private String autoText = "";
    private int autoIndex, keyLatch = -1, keyDips = 0xe7;
    private long autoReady;
    private int input0 = 255, input1 = 255, output0, output1, printerByte, printerControl = 255;
    private final StringBuilder printer = new StringBuilder();
    private int binaryAddress = 0x8800, loadedEntry = 0x8800;

    public NKC(String name) {
        super(name);
        setBasePath("nkc");
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        cpu.addInputDeviceMapping(new DeviceMapping(this, 0, 0));
        cpu.addOutputDeviceMapping(new DeviceMapping(this, 0, 0));
    }

    public void initialise() {
        String[] names = {"gp20.rom", "gosi11.rom", "basic13.rom", "ezass20.rom"};
        for (int i = 0; i < 4; i++) {
            byte[] b = getRom(romPath + names[i]);
            if (b.length != 8192)
                throw new IllegalStateException("NKC ROM must be 8192 bytes: " + names[i]);
            System.arraycopy(b, 0, memory.rom, i * 8192, 8192);
        }
        super.initialise();
        setTimer(sound.getSoundPlayer());
        sound.getSoundPlayer().play();
    }

    public synchronized void reset() {
        boolean resume = isRunning();
        stop();
        ticks = 0;
        framePhase = samplePhase = 0;
        keys.clear();
        autoText = "";
        autoIndex = 0;
        keyLatch = -1;
        autoReady = 0;
        output0 = output1 = 0;
        gdp.reset();
        sound.reset();
        cassette.reset();
        cpu.clearInterrupt(1);
        super.reset();
        if (resume) start();
    }

    public void cycle() {
        ticks++;
        gdp.tick();
        if ((ticks & 1) == 0) sound.cycle();
        samplePhase += sound.getSoundPlayer().getSampleRate();
        if (samplePhase >= CLOCK_HZ) {
            samplePhase -= CLOCK_HZ;
            sound.sample(soundEnabled);
        }
        if (++framePhase == CLOCK_HZ / 50) {
            framePhase = 0;
            gdp.vsync();
            frame();
        }
        if (gdp.irq()) cpu.setInterrupt(1);
        else cpu.clearInterrupt(1);
    }
    // Use the CPC display convention: full horizontal resolution, doubled scanlines.
    // The compact view folds pixel pairs without interpolation, retaining thin strokes.
    void renderFrame() {
        int width = display.getImageWidth();
        if ((width != WIDTH && width != WIDTH / 2) || display.getImageHeight() != HEIGHT) return;
        int[] pixels = display.getPixels();
        if (pixels.length < width * HEIGHT) return;
        boolean compact = width == WIDTH / 2;
        for (int y = 0; y < HEIGHT; y++)
            for (int x = 0; x < width; x++) {
                int sourceX = compact ? x * 2 : x;
                int lit = gdp.pixel(sourceX, y);
                if (compact) lit |= gdp.pixel(sourceX + 1, y);
                pixels[y * width + x] = lit != 0 ? 0x49df6b : 0;
            }
        display.updateImage(false);
    }

    void frame() {
        if (display != null && frameSkip == 0) renderFrame();
        if (!java.awt.GraphicsEnvironment.isHeadless() && !warp) syncProcessor();
    }

    @Override
    protected void syncProcessor(long count, long deviation) {
        if (timer != null) {
            long target = startTime + count, now = timer.getCount();
            if (now > target && now - target <= Math.max(0L, deviation)) {
                startTime = target;
                startCycles = cpu.getCycles();
                setFrameSkip(0);
                return;
            }
        }
        super.syncProcessor(count, deviation);
    }

    private int key() {
        if (keyLatch >= 0) return keyLatch;
        if (!keys.isEmpty()) return keyLatch = keys.removeFirst();
        if (autoIndex < autoText.length() && ticks >= autoReady)
            return keyLatch = autoText.charAt(autoIndex++) & 127;
        return 128;
    }

    private void acknowledge() {
        boolean enter = keyLatch == 13;
        keyLatch = -1;
        autoReady = ticks + CLOCK_HZ * (enter ? 150 : 8) / 1000;
    }

    public int readPort(int port) {
        int p = port & 255;
        if (p == 0x60) return gdp.page;
        if (p == 0x68) return key();
        if (p == 0x69) {
            acknowledge();
            return keyDips;
        }
        if (p >= 0x70 && p <= 0x7f) return gdp.read(p);
        switch (p) {
            case 0x30:
                return input0;
            case 0x31:
                return input1;
            case 0x48:
            case 0x49:
                return 0;
            case 0x50:
                return soundEnabled ? sound.readRegister() : 255;
            case 0x51:
                return soundEnabled ? sound.readRegister() : 255;
            case 0xca:
                return cassette.status();
            case 0xcb:
                return cassette.read();
            default:
                return 255;
        }
    }

    public void writePort(int port, int value) {
        int p = port & 255;
        value &= 255;
        if (p == 0x60) {
            gdp.page = value;
            return;
        }
        if (p >= 0x70 && p <= 0x7f) {
            gdp.write(p, value);
            return;
        }
        switch (p) {
            case 0x30:
                output0 = value;
                break;
            case 0x31:
                output1 = value;
                break;
            case 0x48:
                printerByte = value;
                break;
            case 0x49:
                if ((printerControl & 1) != 0 && (value & 1) == 0)
                    printer.append((char) printerByte);
                printerControl = value;
                break;
            case 0x50:
                if (soundEnabled) sound.setSelectedRegister(value);
                break;
            case 0x51:
                if (soundEnabled) sound.writeRegister(value);
                break;
            case 0xca:
                cassette.control(value);
                break;
            case 0xcb:
                cassette.write(value);
                break;
            default:
                break;
        }
    }

    public void keyPressed(KeyEvent event) {
        int code = event.getKeyCode(), ch = event.getKeyChar();
        if (code == KeyEvent.VK_F12) {
            reset();
            return;
        }
        if (event.isControlDown() && code >= KeyEvent.VK_A && code <= KeyEvent.VK_Z)
            ch = code - KeyEvent.VK_A + 1;
        else
            switch (code) {
                case KeyEvent.VK_ENTER:
                    ch = 13;
                    break;
                case KeyEvent.VK_ESCAPE:
                    ch = 27;
                    break;
                case KeyEvent.VK_BACK_SPACE:
                case KeyEvent.VK_DELETE:
                    ch = 8;
                    break;
                case KeyEvent.VK_UP:
                    ch = 11;
                    break;
                case KeyEvent.VK_DOWN:
                    ch = 10;
                    break;
                case KeyEvent.VK_LEFT:
                    ch = 8;
                    break;
                case KeyEvent.VK_RIGHT:
                    ch = 9;
                    break;
                default:
                    break;
            }
        if (ch > 0 && ch < 128 && keys.size() < 256) keys.addLast(ch);
    }

    public void keyReleased(KeyEvent event) {}

    public void displayLostFocus() {
        keys.clear();
    }

    public void autoType(String text) {
        autoText = text.replace("\r\n", "\n").replace('\n', '\r');
        autoIndex = 0;
        autoReady = ticks + CLOCK_HZ / 5;
    }

    public void stopAutoType() {
        autoText = "";
        autoIndex = 0;
    }

    public boolean isAutoTyping() {
        return autoIndex < autoText.length();
    }

    public Processor getProcessor() {
        return cpu;
    }

    public NKCMemory getMemory() {
        return memory;
    }

    public Disassembler getDisassembler() {
        return disassembler;
    }

    public Dimension getDisplaySize(boolean large) {
        return new Dimension(large ? WIDTH : WIDTH / 2, HEIGHT);
    }

    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_1X2 : Display.SCALE_1;
    }

    public int getBorderColor() {
        return 0;
    }

    public void setPalette(int n) {}

    public boolean isSoundEnabled() {
        return soundEnabled;
    }

    public void setSoundEnabled(boolean enabled) {
        soundEnabled = enabled;
        if (!enabled) sound.reset();
    }

    public void setWarpMode(boolean value) {
        warp = value;
        sound.getSoundPlayer().setUnrestrictedPlayback(value);
    }

    public boolean isWarpMode() {
        return warp;
    }

    public int getIOInput(int port) {
        return port == 0 ? input0 : input1;
    }

    public void setIOInput(int port, int value) {
        if (port == 0) input0 = value & 255;
        else input1 = value & 255;
    }

    public String getIOStatus() {
        return String.format(
                "IOE 30h input=%02X output=%02X; 31h input=%02X output=%02X",
                input0, output0, input1, output1);
    }

    public String getPrinterText() {
        return printer.toString();
    }

    public String getScreenText() {
        return gdp.text.toString();
    }

    public int getBinaryLoadAddress() {
        return binaryAddress;
    }

    public void setBinaryLoadAddress(int address) {
        if (address < 0x8000 || address > 0xffff)
            throw new IllegalArgumentException("NKC RAM begins at 8000h");
        binaryAddress = address;
    }

    public void startROM(int address) {
        if (address != 0 && address != 0x2000 && address != 0x4000 && address != 0x6000)
            throw new IllegalArgumentException("Not an installed NKC ROM entry");
        stopAutoType();
        keyLatch = -1;
        keys.clear();
        cpu.setPC(address);
    }

    public void runLoadedProgram() {
        cpu.setPC(loadedEntry);
    }

    public void saveCassetteRecording(String path) throws IOException {
        if (cassette.recording.size() == 0)
            throw new IOException("No CAS output has been recorded");
        Files.write(Paths.get(path), cassette.recording.toByteArray());
    }

    @Override
    protected TapeDeck createTapeDeck() {
        return new TapeDeck(this, cassette::loaded, "cas", "dat")
                .transport(
                        () -> cassette.paused = false,
                        () -> cassette.paused = true,
                        cassette::rewind,
                        cassette::eject)
                .name(() -> cassette.name)
                .progress(cassette::percent)
                .status(() -> cassette.paused ? "Paused" : "CAS decoded-byte stream / MC6850");
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase(Locale.ROOT);
        byte[] b = getFile(name);
        if (lower.endsWith(".cas") || lower.endsWith(".dat")) {
            if (b.length == 0) throw new IOException("Empty NKC cassette");
            cassette.insert(b, name);
            return;
        }
        if (lower.endsWith(".bas") || lower.endsWith(".txt") || lower.endsWith(".gosi")) {
            autoType(new String(b, StandardCharsets.UTF_8));
            return;
        }
        if (lower.endsWith(".hex") || lower.endsWith(".ihx")) {
            loadHex(new String(b, StandardCharsets.US_ASCII));
            return;
        }
        if (lower.endsWith(".bin")) {
            loadRAM(binaryAddress, b);
            loadedEntry = binaryAddress;
            return;
        }
        throw new IOException("NKC supports HEX/IHX, raw BIN, BAS/TXT/GOSI and CAS/DAT images");
    }

    private void loadRAM(int address, byte[] b) throws IOException {
        if (address < 32768 || address + b.length > 65536)
            throw new IOException("NKC program must fit RAM 8000h-FFFFh");
        System.arraycopy(b, 0, memory.ram, address, b.length);
    }

    private void loadHex(String text) throws IOException {
        byte[] image = new byte[65536];
        boolean[] used = new boolean[65536];
        int base = 0, entry = -1, first = 65536;
        boolean eof = false;
        try {
            for (String line : text.split("\r?\n")) {
                line = line.trim();
                if (line.isEmpty()) continue;
                if (eof) throw new IOException("Data after HEX EOF");
                if (!line.startsWith(":")) throw new IOException("Invalid Intel HEX record");
                int n = Integer.parseInt(line.substring(1, 3), 16),
                        address = Integer.parseInt(line.substring(3, 7), 16),
                        kind = Integer.parseInt(line.substring(7, 9), 16),
                        sum = 0;
                if (line.length() != 11 + n * 2) throw new IOException("Invalid HEX record length");
                byte[] data = new byte[n];
                for (int i = 0; i < n + 5; i++)
                    sum += Integer.parseInt(line.substring(1 + i * 2, 3 + i * 2), 16);
                if ((sum & 255) != 0) throw new IOException("HEX checksum mismatch");
                for (int i = 0; i < n; i++)
                    data[i] = (byte) Integer.parseInt(line.substring(9 + i * 2, 11 + i * 2), 16);
                switch (kind) {
                    case 0:
                        int a = base + address;
                        if (a < 32768 || a + n > 65536)
                            throw new IOException("HEX data outside NKC RAM");
                        for (int i = 0; i < n; i++) {
                            image[a + i] = data[i];
                            used[a + i] = true;
                        }
                        first = Math.min(first, a);
                        break;
                    case 1:
                        if (n != 0) throw new IOException("Invalid EOF");
                        eof = true;
                        break;
                    case 2:
                        if (n != 2) throw new IOException("Invalid segment base");
                        base = ((data[0] & 255) * 256 + (data[1] & 255)) * 16;
                        break;
                    case 4:
                        if (n != 2) throw new IOException("Invalid linear base");
                        base = ((data[0] & 255) * 256 + (data[1] & 255)) * 65536;
                        break;
                    case 3:
                        if (n != 4) throw new IOException("Invalid entry");
                        entry =
                                ((data[0] & 255) * 256 + (data[1] & 255)) * 16
                                        + (data[2] & 255) * 256
                                        + (data[3] & 255);
                        break;
                    case 5:
                        if (n != 4) throw new IOException("Invalid entry");
                        entry =
                                (data[0] & 255) * 16777216
                                        + (data[1] & 255) * 65536
                                        + (data[2] & 255) * 256
                                        + (data[3] & 255);
                        break;
                    default:
                        throw new IOException("Unsupported Intel HEX record: " + kind);
                }
            }
        } catch (NumberFormatException | IndexOutOfBoundsException error) {
            throw new IOException("Malformed Intel HEX", error);
        }
        if (!eof || first == 65536) throw new IOException("Incomplete Intel HEX");
        if (entry >= 0 && (entry < 32768 || entry >= 65536))
            throw new IOException("HEX entry outside NKC RAM");
        for (int a = 32768; a < 65536; a++) if (used[a]) memory.ram[a] = image[a];
        loadedEntry = entry >= 0 ? entry : first;
        if (entry >= 0) cpu.setPC(entry);
    }

    public void dispose() {
        super.dispose();
        sound.getSoundPlayer().dispose();
    }
}
