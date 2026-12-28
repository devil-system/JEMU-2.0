/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Robotron Z9001, KC85/1 and KC87, without external peripheral modules.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

/* Hardware mappings and keyboard tables derived from JKCEMU Z9001.java,
 * (c) 2008-2023 Jens Mueller, GNU GPL v3. See JKCEMU-LICENSE.txt. */
package jemu.system.z9001;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.util.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.memory.Memory;
import jemu.core.device.sound.*;
import jemu.system.a5105.*;
import jemu.ui.Display;
import jemu.util.diss.*;

/** Robotron Z9001, KC85/1 and KC87, without external peripheral modules. */
public class Z9001 extends Computer {
    public static final int CLOCK_HZ = 2457600;
    private final byte[] ram = new byte[65536];
    private final byte[] os, basic, font;
    private final boolean kc87;
    private int ramKB = 16;
    private boolean color = true, basicModule;
    private final Z80CTC ctc = new Z80CTC("Z9001 CTC 80");
    private final Z80PIO systemPio = new Z80PIO("Z9001 PIO 88");
    private final Z80PIO keyboardPio = new Z80PIO("Z9001 PIO 90");
    private final Z80InterruptSource[] sources = {ctc, systemPio, keyboardPio};
    private Z80InterruptSource pending;
    private final SoundPlayer player = SoundUtil.getSoundPlayer(false);
    private final int audioAdd = player.getClockAdder(0x40000000, CLOCK_HZ);
    private int frameClock, audioClock, frameNumber, fontOffset, speakerControl = 255;
    private boolean tapePhase;
    private final int[] matrix = new int[8];
    private final Map<Integer, KeyEvent> held = new LinkedHashMap<Integer, KeyEvent>();
    private final int[] pixels = new int[320 * 192];
    private final Disassembler diss = new DissZ80();
    private static final int[] COLORS = {
        0, 0xff0000, 0x00ff00, 0xffff00, 0x0000ff, 0xff00ff, 0x00ffff, 0xffffff
    };
    private static final String[] NORMAL = {
        "01234567", "89:;,=.?", "@ABCDEFG", "HIJKLMNO", "PQRSTUVW", "XYZ\0\0\0^\0"
    };
    private static final String[] SHIFT = {
        "_!\"#$%&'", "()*+<->/", "\0abcdefg", "hijklmno", "pqrstuvw", "xyz\0\0\0\0\0"
    };
    private final Memory memory =
            new Memory("Z9001 memory", 65536) {
                public int readByte(int address) {
                    int a = address & 65535;
                    if (a < 0xc000) return a < ramKB * 1024 ? ram[a] & 255 : 255;
                    if (a < 0xe800) return isBasicEnabled() ? basic[a - 0xc000] & 255 : 255;
                    if (a < 0xec00 && !color) return 255;
                    if (a < 0xf000) {
                        waitVideo();
                        return ram[a] & 255;
                    }
                    return os[a - 0xf000] & 255;
                }

                public int writeByte(int address, int value) {
                    int a = address & 65535;
                    if (a < ramKB * 1024
                            || (a >= 0xec00 && a < 0xf000)
                            || (color && a >= 0xe800 && a < 0xec00)) {
                        if (a >= 0xe800) waitVideo();
                        ram[a] = (byte) value;
                    }
                    return value;
                }

                public byte[] getRAM() {
                    return ram;
                }
            };
    private final Z80 cpu =
            new Z80(CLOCK_HZ) {
                protected void interruptNotify() {
                    if (pending != null) pending.interruptAccept();
                    updateInterrupts();
                }

                protected void reti() {
                    super.reti();
                    for (Z80InterruptSource s : sources) if (s.interruptFinish(getPC())) break;
                    updateInterrupts();
                }
            };

    public Z9001(String name) {
        super(name);
        setBasePath("z9001");
        kc87 = name.equalsIgnoreCase("KC87");
        String monitor =
                kc87 ? "os13.bin" : name.equalsIgnoreCase("KC85_1") ? "os12.bin" : "os11.bin";
        os = getRom(romPath + monitor);
        basic = getRom(romPath + "basic86.bin");
        font = getRom(romPath + (kc87 ? "kc87font.bin" : "z9001font.bin"));
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        cpu.addInputDeviceMapping(new DeviceMapping(this, 0, 0));
        cpu.addOutputDeviceMapping(new DeviceMapping(this, 0, 0));
        ctc.setTimerConnection(2, 3);
        ctc.addCTCListener(
                (device, channel) -> {
                    if (channel == 0) tapePhase = !tapePhase;
                });
        player.setFormat(SoundUtil.UPCM8);
        reset();
    }

    @Override
    public void initialise() {
        setTimer(player);
        super.initialise();
        player.play();
    }

    @Override
    public synchronized void reset() {
        boolean resume = isRunning();
        stop();
        ctc.reset(true);
        systemPio.reset(true);
        keyboardPio.reset(true);
        pending = null;
        frameClock = audioClock = frameNumber = 0;
        tapePhase = false;
        speakerControl = 255;
        fontOffset = 0;
        held.clear();
        Arrays.fill(matrix, 0);
        cpu.reset();
        cpu.setPC(0xf000);
        player.resync();
        render();
        if (display != null) display.updateImage(false);
        if (timer != null) {
            startCycles = cpu.getCycles();
            startTime = timer.getCount();
        }
        if (resume) start();
    }

    private void waitVideo() {
        if (cpu == null) return;
        // Same contention window as the reference: visible half of 192/312 lines.
        while ((cpu.getCycles() / 157) % 312 < 192 && cpu.getCycles() % 157 < 79) cpu.cycle();
    }

    @Override
    public void cycle() {
        ctc.tick(1);
        updateInterrupts();
        audioClock += audioAdd;
        if (audioClock >= 0x40000000) {
            audioClock -= 0x40000000;
            player.writeMono(tapePhase || (speakerControl & 128) == 0 ? 160 : 96);
        }
        if (++frameClock == CLOCK_HZ / 50) {
            frameClock = 0;
            frameNumber++;
            render();
            vSync();
        }
    }

    private void updateInterrupts() {
        pending = null;
        for (Z80InterruptSource s : sources) {
            if (s.isInterruptRequested()) {
                pending = s;
                break;
            }
            if (s.isInterruptAccepted()) break;
        }
        if (pending == null) cpu.clearInterrupt(1);
        else {
            cpu.setInterruptVector(
                    pending == ctc
                            ? ctc.peekInterruptVector()
                            : ((Z80PIO) pending).peekInterruptVector());
            cpu.setInterrupt(1);
        }
    }

    @Override
    public int readPort(int port) {
        int p = port & 255;
        if (p >= 0x80 && p <= 0x87) return ctc.read(p & 3, 0);
        if (p >= 0x88 && p <= 0x8f)
            return (p & 3) == 0
                    ? systemPio.readDataA()
                    : (p & 3) == 1 ? systemPio.readDataB() : 255;
        if (p >= 0x90 && p <= 0x97) {
            updateKeyboard();
            return (p & 3) == 0
                    ? keyboardPio.readDataA()
                    : (p & 3) == 1 ? keyboardPio.readDataB() : 255;
        }
        return 255;
    }

    @Override
    public void writePort(int port, int value) {
        int p = port & 255;
        value &= 255;
        if (p >= 0x80 && p <= 0x87) {
            ctc.write(p & 3, value, 0);
            return;
        }
        Z80PIO pio =
                p >= 0x88 && p <= 0x8f ? systemPio : p >= 0x90 && p <= 0x97 ? keyboardPio : null;
        if (pio == null) {
            if (p == 0xbb && font.length > 2048) fontOffset ^= 2048;
            return;
        }
        switch (p & 3) {
            case 0:
                pio.writeDataA(value);
                break;
            case 1:
                pio.writeDataB(value);
                break;
            case 2:
                pio.writeControlA(value);
                break;
            case 3:
                pio.writeControlB(value);
                break;
        }
        if (pio == systemPio) speakerControl = systemPio.fetchOutValuePortA(255);
        else updateKeyboard();
    }

    private void updateKeyboard() {
        int rows = 0, cols = 0;
        int selectCols = ~keyboardPio.fetchOutValuePortA(255),
                selectRows = ~keyboardPio.fetchOutValuePortB(255);
        synchronized (matrix) {
            for (int i = 0; i < 8; i++) {
                if ((selectCols & (1 << i)) != 0) rows |= matrix[i];
                if ((selectRows & matrix[i]) != 0) cols |= 1 << i;
            }
        }
        keyboardPio.putInValuePortA(~cols & 255, 255);
        keyboardPio.putInValuePortB(~rows & 255, 255);
    }

    private boolean mapChar(int ch, String[] table) {
        if (ch == 0) return false;
        for (int row = 0; row < table.length; row++)
            for (int col = 0; col < 8; col++) {
                if (table[row].charAt(col) == ch) {
                    matrix[col] |= 1 << row;
                    return true;
                }
            }
        return false;
    }

    private void rebuildKeys() {
        synchronized (matrix) {
            Arrays.fill(matrix, 0);
            for (KeyEvent e : held.values()) {
                int col = -1, bit = 0x40;
                switch (e.getKeyCode()) {
                    case KeyEvent.VK_BACK_SPACE:
                    case KeyEvent.VK_LEFT:
                        col = 0;
                        break;
                    case KeyEvent.VK_RIGHT:
                        col = 1;
                        break;
                    case KeyEvent.VK_DOWN:
                        col = 2;
                        break;
                    case KeyEvent.VK_UP:
                        col = 3;
                        break;
                    case KeyEvent.VK_ESCAPE:
                        col = 4;
                        break;
                    case KeyEvent.VK_ENTER:
                        col = 5;
                        break;
                    case KeyEvent.VK_SPACE:
                        col = 7;
                        break;
                    case KeyEvent.VK_INSERT:
                        col = 5;
                        bit = 0x20;
                        break;
                    case KeyEvent.VK_DELETE:
                        col = 5;
                        bit = 0x20;
                        matrix[0] |= 0x80;
                        break;
                    case KeyEvent.VK_F1:
                        col = 4;
                        bit = 0x80;
                        break;
                    case KeyEvent.VK_F2:
                        col = 5;
                        bit = 0x80;
                        break;
                    case KeyEvent.VK_F3:
                        col = 6;
                        break;
                    case KeyEvent.VK_F4:
                    case KeyEvent.VK_PAUSE:
                        col = 4;
                        bit = 0x20;
                        break;
                    case KeyEvent.VK_F5:
                        col = 4;
                        bit = 0x20;
                        matrix[0] |= 0x80;
                        break;
                    case KeyEvent.VK_F6:
                        col = 4;
                        matrix[0] |= 0x80;
                        break;
                    case KeyEvent.VK_F7:
                        col = 1;
                        bit = 0x80;
                        break;
                    case KeyEvent.VK_F8:
                        col = 3;
                        bit = 0x80;
                        break;
                    default:
                        int ch = e.getKeyChar();
                        if (e.isControlDown()
                                && e.getKeyCode() >= KeyEvent.VK_A
                                && e.getKeyCode() <= KeyEvent.VK_Z)
                            ch = e.getKeyCode() - KeyEvent.VK_A + 1;
                        // KC normal alphabet is upper case; host lower case stays usable.
                        if (ch >= 'a' && ch <= 'z') ch -= 32;
                        if (ch >= 1 && ch <= 32) {
                            mapChar(ch + 64, NORMAL);
                            matrix[2] |= 0x80;
                        } else if (!mapChar(ch, NORMAL) && mapChar(ch, SHIFT)) matrix[0] |= 0x80;
                        continue;
                }
                matrix[col] |= bit;
                if (e.isShiftDown()) matrix[0] |= 0x80;
            }
        }
        updateKeyboard();
    }

    @Override
    public void keyPressed(KeyEvent e) {
        synchronized (held) {
            held.put(e.getKeyCode(), e);
            rebuildKeys();
        }
    }

    @Override
    public void keyReleased(KeyEvent e) {
        synchronized (held) {
            held.remove(e.getKeyCode());
            rebuildKeys();
        }
    }

    @Override
    public void displayLostFocus() {
        synchronized (held) {
            held.clear();
            rebuildKeys();
        }
    }

    public void render() {
        boolean twenty = (speakerControl & 4) != 0;
        int rows = twenty ? 20 : 24, height = twenty ? 9 : 8;
        for (int y = 0; y < 192; y++)
            for (int x = 0; x < 320; x++) {
                int row = y / height, line = y % height, ink = 0;
                if (row < rows && line < 8) {
                    int cell = row * 40 + x / 8;
                    int ch = ram[0xec00 + cell] & 255;
                    boolean on = (font[fontOffset + ch * 8 + line] & (128 >> (x & 7))) != 0;
                    if (color) {
                        int attr = ram[0xe800 + cell] & 255;
                        if ((attr & 128) != 0 && (frameNumber / 10 & 1) != 0) on = !on;
                        ink = on ? attr >> 4 & 7 : attr & 7;
                    } else ink = on ? 7 : 0;
                } else if (color) ink = speakerControl >> 3 & 7;
                pixels[y * 320 + x] = COLORS[ink];
            }
        if (display != null
                && display.getPixels() != null
                && display.getPixels().length >= pixels.length)
            System.arraycopy(pixels, 0, display.getPixels(), 0, pixels.length);
    }

    public BufferedImage getFrame() {
        BufferedImage image = new BufferedImage(320, 192, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, 320, 192, pixels, 0, 320);
        return image;
    }

    public String getScreenText() {
        StringBuilder s = new StringBuilder();
        for (int y = 0; y < 24; y++) {
            for (int x = 0; x < 40; x++) {
                int c = ram[0xec00 + y * 40 + x] & 255;
                s.append(c >= 32 && c < 127 ? (char) c : ' ');
            }
            s.append('\n');
        }
        return s.toString();
    }

    public void vSync() {
        if (display != null && frameSkip == 0) display.updateImage(false);
        syncProcessor();
    }

    public int getRamKB() {
        return ramKB;
    }

    public void setRamKB(int kb) {
        if (kb != 16 && kb != 32 && kb != 48) throw new IllegalArgumentException("RAM size");
        ramKB = kb;
    }

    public boolean isColor() {
        return color;
    }

    public void setColor(boolean enabled) {
        color = enabled;
    }

    public boolean isBasicEnabled() {
        return kc87 || basicModule;
    }

    public void setBasicModule(boolean enabled) {
        basicModule = enabled;
    }

    public boolean hasInternalBasic() {
        return kc87;
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return new Dimension(320, 192);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return Display.SCALE_2;
    }

    @Override
    public int getBorderColor() {
        return color ? COLORS[speakerControl >> 3 & 7] : 0;
    }

    @Override
    public void setPalette(int index) {
        render();
    }

    @Override
    public Disassembler getDisassembler() {
        return diss;
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        KCProgramImage image = KCProgramImage.decode(getFile(name));
        for (int i = 0; i < image.data.length; i++) {
            int a = image.address + i;
            if (!(a < ramKB * 1024
                    || (a >= 0xec00 && a < 0xf000)
                    || (color && a >= 0xe800 && a < 0xec00)))
                throw new java.io.IOException(
                        "Program needs writable memory at "
                                + Integer.toHexString(a)
                                + ". Check Extras / RAM size.");
        }
        boolean resume = isRunning();
        stop();
        try {
            System.arraycopy(image.data, 0, ram, image.address, image.data.length);
            if (image.start >= 0) cpu.setPC(image.start);
            render();
        } finally {
            if (resume) start();
        }
    }

    @Override
    public void dispose() {
        super.dispose();
        player.dispose();
    }
}
