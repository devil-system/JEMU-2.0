/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Jupiter Ace: original Forth ROM, Z80, character video and cassette input.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ace;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.io.IOException;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.sound.*;
import jemu.ui.Display;
import jemu.ui.Settings;
import jemu.util.diss.*;

/** Jupiter Ace: original Forth ROM, Z80, character video and cassette input. */
public class Ace extends Computer {
    public static final int CLOCK_HZ = 3250000, LINE_CYCLES = 208, FRAME_CYCLES = 208 * 312;
    protected final AceMemory memory = new AceMemory();
    protected final AceKeyboard keyboard = new AceKeyboard();
    protected final Z80 cpu = new Z80(CLOCK_HZ);
    protected SoundPlayer player = SoundUtil.getSoundPlayer(false);
    private final Disassembler disassembler = new DissZ80();
    private AceTape tape;
    private int frameClock, audioClock;
    private boolean speaker;

    public Ace(String name) {
        super(name);
        setBasePath("ace");
        try {
            memory.setRamKB(Integer.parseInt(Settings.get("EXTRAS_ACE_RAM size", "19")));
        } catch (Exception ignored) {
        }
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        cpu.addInputDeviceMapping(new DeviceMapping(this, 0, 0));
        cpu.addOutputDeviceMapping(new DeviceMapping(this, 0, 0));
    }

    public void initialise() {
        memory.setROM(getRom(romPath + "ace.rom", 8192));
        super.initialise();
        setTimer(player);
        player.play();
    }

    public synchronized void reset() {
        boolean resume = isRunning();
        stop();
        keyboard.clear();
        frameClock = audioClock = 0;
        speaker = false;
        super.reset();
        if (resume) start();
    }

    public void cycle() {
        if (tape != null) tape.cycle();
        if ((audioClock += player.getSampleRate()) >= CLOCK_HZ) {
            audioClock -= CLOCK_HZ;
            player.writeMono(speaker ? 224 : 128);
        }
        int line = frameClock / 208, x = frameClock % 208;
        // The OSD is painted into the same pixel buffer. Refresh the border
        // as well as character cells, otherwise expired messages leave trails.
        if (display != null && frameSkip == 0 && x == 0 && line < 304) {
            int[] p = display.getPixels();
            int off = line * 336;
            if (line < 56 || line >= 248) java.util.Arrays.fill(p, off, off + 336, 0);
            else {
                java.util.Arrays.fill(p, off, off + 40, 0);
                java.util.Arrays.fill(p, off + 296, off + 336, 0);
            }
        }
        // Fetch each character row at its raster position, including inverse video.
        if (display != null
                && frameSkip == 0
                && line >= 56
                && line < 248
                && x >= 20
                && x < 148
                && (x & 3) == 0) {
            int col = (x - 20) / 4, y = line - 56;
            int ch = memory.video[(y / 8) * 32 + col] & 255;
            int bits =
                    (memory.glyphs[((ch & 127) * 8) + (y & 7)] & 255) ^ ((ch & 128) != 0 ? 255 : 0);
            int off = line * 336 + 40 + col * 8;
            int[] p = display.getPixels();
            for (int b = 7; b >= 0; b--) p[off++] = (bits & (1 << b)) != 0 ? 0xffffff : 0;
        }
        if (frameClock == 248 * 208) cpu.setInterrupt(1);
        if (frameClock == 256 * 208) cpu.clearInterrupt(1);
        if (++frameClock == FRAME_CYCLES) {
            frameClock = 0;
            vSync();
        }
    }

    protected void vSync() {
        if (display != null && frameSkip == 0) display.updateImage(false);
        syncProcessor();
    }

    public int readPort(int port) {
        if ((port & 1) != 0) return 255;
        speaker = false;
        return keyboard.read(port) & (tape != null && tape.high() ? 0xdf : 255);
    }

    public void writePort(int port, int value) {
        if ((port & 1) == 0) speaker = true;
    }

    public int getRamKB() {
        return memory.getRamKB();
    }

    public void setRamKB(int n) {
        memory.setRamKB(n);
    }

    public void rewindTape() {
        if (tape != null) tape.rewind();
    }

    public void playTape(boolean on) {
        if (tape != null) tape.setPlaying(on);
    }

    public boolean isTapePlaying() {
        return tape != null && tape.isPlaying();
    }

    public void ejectTape() {
        tape = null;
    }

    public void keyPressed(KeyEvent e) {
        keyboard.key(e.getKeyCode(), true);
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

    public AceMemory getMemory() {
        return memory;
    }

    public Disassembler getDisassembler() {
        return disassembler;
    }

    public Dimension getDisplaySize(boolean large) {
        return new Dimension(336, 304);
    }

    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    public int getBorderColor() {
        return 0;
    }

    public void setPalette(int n) {}

    public String getScreenText() {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 768; i++) {
            int c = memory.video[i] & 127;
            s.append(c >= 32 && c < 127 ? (char) c : ' ');
            if ((i & 31) == 31) s.append('\n');
        }
        return s.toString();
    }

    public void loadFileImpl(int type, String name) throws Exception {
        byte[] b = getFile(name);
        if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".ace")) loadSnapshot(b);
        else if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".tap")) {
            tape = new AceTape(b);
        } else throw new IOException("Ace supports .tap cassette images and .ace snapshots");
    }

    private static int word(byte[] b, int a) {
        return (b[a] & 255) | ((b[a + 1] & 255) << 8);
    }

    public void loadSnapshot(byte[] b) throws IOException {
        byte[] image = new byte[65536];
        int dest = 8192, pos = 0;
        boolean end = false;
        while (pos < b.length) {
            int v = b[pos++] & 255;
            if (v == 237) {
                if (pos >= b.length) throw new IOException("Truncated ACE run");
                int n = b[pos++] & 255;
                if (n == 0) {
                    end = true;
                    break;
                }
                if (pos >= b.length || dest + n > 65536) throw new IOException("Invalid ACE run");
                v = b[pos++] & 255;
                while (n-- > 0) image[dest++] = (byte) v;
            } else {
                if (dest == 65536) throw new IOException("Oversize ACE snapshot");
                image[dest++] = (byte) v;
            }
        }
        if (!end || dest < 32768) throw new IOException("Incomplete ACE snapshot");
        int ramtop = word(image, 0x2080);
        if ((ramtop & 0x3fff) != 0 || (image[0x2130] & 255) > 2)
            throw new IOException("Unsupported ACE register header");
        memory.setRamKB(dest > 49152 ? 51 : dest > 32768 ? 35 : 19);
        reset();
        // Restore only the canonical banks; lower aliases contain snapshot metadata.
        for (int a = 0x2400; a < 0x2800; a++) memory.writeByte(a, image[a]);
        for (int a = 0x2c00; a < 0x3000; a++) memory.writeByte(a, image[a]);
        for (int a = 0x3c00; a < dest; a++) memory.writeByte(a, image[a]);
        cpu.setAF(word(image, 0x2100));
        cpu.setBC(word(image, 0x2104));
        cpu.setDE(word(image, 0x2108));
        cpu.setHL(word(image, 0x210c));
        cpu.setIX(word(image, 0x2110));
        cpu.setIY(word(image, 0x2114));
        cpu.setSP(word(image, 0x2118));
        cpu.setPC(word(image, 0x211c));
        cpu.setAF1(word(image, 0x2120));
        cpu.setBC1(word(image, 0x2124));
        cpu.setDE1(word(image, 0x2128));
        cpu.setHL1(word(image, 0x212c));
        cpu.setIM(image[0x2130] & 3);
        cpu.setIFF1(image[0x2134] != 0);
        cpu.setIFF2(image[0x2138] != 0);
        cpu.setI(image[0x213c] & 255);
        cpu.setR(image[0x2140] & 255);
    }

    public void dispose() {
        super.dispose();
        player.dispose();
    }

    @Override
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return new jemu.core.device.tape.TapeDeck(this, () -> tape != null, "tap")
                .transport(
                        () -> playTape(true),
                        () -> playTape(false),
                        this::rewindTape,
                        this::ejectTape)
                .progress(() -> tape == null ? 0 : tape.percent())
                .status(() -> isTapePlaying() ? "Playing" : "Paused");
    }
}
