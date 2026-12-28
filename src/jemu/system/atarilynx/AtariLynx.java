/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Atari Lynx handheld, distinct from the Camputers Lynx family.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atarilynx;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.io.*;
import java.nio.file.*;
import java.math.BigInteger;
import java.util.Arrays;
import jemu.core.cpu.Processor;
import jemu.core.device.Computer;
import jemu.core.device.sound.*;
import jemu.ui.Display;
import jemu.util.diss.*;

/** Atari Lynx handheld, distinct from the Camputers Lynx family. */
public class AtariLynx extends Computer {
    final LynxCPU cpu = new LynxCPU();
    final LynxMemory memory;
    final LynxCartridge cart = new LynxCartridge();
    final Suzy suzy;
    final Mikey mikey;
    protected SoundPlayer player = SoundUtil.getSoundPlayer(true);
    private final Disassembler disassembler = new Diss6502();
    private byte[] homebrew;
    private boolean realBios;
    private long fallback;
    private String bootError;

    public AtariLynx(String name) {
        super(name);
        setBasePath("atarilynx");
        memory = new LynxMemory(this);
        suzy = new Suzy(this, memory);
        mikey = new Mikey(this, memory);
        cpu.host = this;
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
    }

    public void initialise() {
        if (jemu.util.RomFiles.exists(romPath + "lynxboot.img"))
            try {
                byte[] b = jemu.util.RomFiles.read(romPath + "lynxboot.img");
                if (b.length != 512) throw new IOException("Lynx BIOS must be 512 bytes");
                System.arraycopy(b, 0, memory.rom, 0, 512);
                realBios = true;
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        super.initialise();
        setTimer(player);
        player.play();
    }

    public synchronized void reset() {
        boolean running = isRunning();
        stop();
        Arrays.fill(memory.ram, (byte) 255);
        memory.map = 0;
        cart.reset();
        suzy.reset();
        mikey.reset();
        fallback = 0;
        bootError = null;
        super.reset();
        if (homebrew != null) {
            int start = ((homebrew[2] & 255) << 8) | (homebrew[3] & 255);
            start -= 10;
            System.arraycopy(homebrew, 0, memory.ram, start, homebrew.length);
            mikey.preset();
            cpu.jump(start);
        } else if (!realBios) {
            mikey.preset();
            cpu.jump(0xff80);
        }
        if (running) start();
    }

    public void cycle() {
        mikey.tick();
        if (++fallback >= 4000000 / 30) {
            fallback = 0;
            if ((mikey.r[1] & 8) == 0 || (mikey.r[9] & 8) == 0) frame();
        }
    }

    protected void frame() {
        fallback = 0;
        if (display != null && frameSkip == 0) {
            int[] dst = display.getPixels();
            if (dst.length >= mikey.screen.length)
                System.arraycopy(mikey.screen, 0, dst, 0, mikey.screen.length);
            display.updateImage(false);
        }
        syncProcessor();
    }

    public void loadFileImpl(int type, String filename) throws Exception {
        byte[] b = getFile(filename);
        if (b.length >= 10 && b[6] == 'B' && b[7] == 'S' && b[8] == '9' && b[9] == '3') {
            int start = (((b[2] & 255) << 8) | (b[3] & 255)) - 10;
            if (start < 0 || start + b.length > 65536)
                throw new IOException("Homebrew RAM file outside 64 KB");
            homebrew = b;
        } else {
            cart.load(b, filename);
            homebrew = null;
        }
        reset();
    }

    boolean bootTrap(int pc) {
        if (realBios || homebrew != null) return false;
        if (pc == 0xfe00) {
            cart.select(cpu.getA());
            cpu.jump((cpu.pop() | (cpu.pop() << 8)) + 1);
            cpu.cycle();
            return true;
        }
        if (pc == 0xff80 || pc == 0xfe19) {
            if (cart.banks[0].length == 0) {
                cpu.sleep();
                cpu.cycle();
                return true;
            }
            Arrays.fill(memory.ram, (byte) 0);
            memory.put(5, 0);
            memory.put(6, 2);
            cart.select(0);
            loadBootBlock();
            cpu.cycle();
            return true;
        }
        if (pc == 0xfe4a) {
            loadBootBlock();
            cpu.cycle();
            return true;
        }
        return false;
    }

    private static final BigInteger MOD =
            new BigInteger(
                    "35B5A3942806D8A22695D771B23CFD561C4A19B6A3B02600365A306E3C4D63381BD41C136489364CF2BA2A58F4FEE1FDAC7E79",
                    16);

    private void loadBootBlock() {
        int count = 256 - cart.read(0);
        if (count < 1 || count > 5) {
            bootError = "Invalid encrypted Lynx loader: " + count;
            System.err.println("[Atari Lynx] " + bootError);
            cpu.sleep();
            return;
        }
        int dest = memory.word(5), acc = 0;
        for (int block = 0; block < count; block++) {
            byte[] encrypted = new byte[51];
            for (int i = 50; i >= 0; i--) encrypted[i] = (byte) cart.read(0);
            byte[] decoded =
                    new BigInteger(1, encrypted).modPow(BigInteger.valueOf(3), MOD).toByteArray();
            for (int i = 0; i < 50; i++) {
                int j = decoded.length - 1 - i;
                acc = (acc + (j >= 0 ? (decoded[j] & 255) : 0)) & 255;
                memory.put(dest++, acc);
            }
        }
        cpu.jump(0x200);
    }

    public String getBootError() {
        return bootError;
    }

    public String getCartridgeTitle() {
        return cart.title;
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
        return new Dimension(160, 102);
    }

    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_4 : Display.SCALE_2;
    }

    public int getBorderColor() {
        return 0;
    }

    public void setPalette(int n) {}

    private void key(int code, boolean down) {
        int bit = 0;
        switch (code) {
            case KeyEvent.VK_UP:
            case KeyEvent.VK_KP_UP:
            case KeyEvent.VK_NUMPAD8:
                bit = 64;
                break;
            case KeyEvent.VK_DOWN:
            case KeyEvent.VK_KP_DOWN:
            case KeyEvent.VK_NUMPAD2:
                bit = 128;
                break;
            case KeyEvent.VK_LEFT:
            case KeyEvent.VK_KP_LEFT:
            case KeyEvent.VK_NUMPAD4:
                bit = 16;
                break;
            case KeyEvent.VK_RIGHT:
            case KeyEvent.VK_KP_RIGHT:
            case KeyEvent.VK_NUMPAD6:
                bit = 32;
                break;
            case KeyEvent.VK_1:
                bit = 8;
                break;
            case KeyEvent.VK_2:
                bit = 4;
                break;
            case KeyEvent.VK_X:
            case KeyEvent.VK_CONTROL:
                bit = 2;
                break;
            case KeyEvent.VK_Z:
            case KeyEvent.VK_SPACE:
                bit = 1;
                break;
            case KeyEvent.VK_P:
            case KeyEvent.VK_ENTER:
                suzy.pause = down ? 1 : 0;
                return;
        }
        if (down) suzy.buttons |= bit;
        else suzy.buttons &= ~bit;
    }

    public void keyPressed(KeyEvent e) {
        key(e.getKeyCode(), true);
    }

    public void keyReleased(KeyEvent e) {
        key(e.getKeyCode(), false);
    }

    public void displayLostFocus() {
        suzy.buttons = suzy.pause = 0;
    }

    public void dispose() {
        super.dispose();
        player.dispose();
    }
}
