/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Atari 2600 (VCS) Emulator.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atari2600;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import jemu.core.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.memory.Memory;
import jemu.core.device.sound.*;
import jemu.ui.*;
import jemu.util.diss.*;

/**
 * Atari 2600 (VCS) Emulator.
 *
 * @author Markus
 */
public class Atari2600 extends Computer {

    protected static final int TIA_CLOCK = 3579545;
    protected static final int CYCLES_PER_SECOND = TIA_CLOCK / 3;
    protected static final int CYCLES_PER_SCANLINE = 76;
    protected static final int SCANLINES_PER_FRAME = 262;
    protected static final int CYCLES_PER_FRAME = CYCLES_PER_SCANLINE * SCANLINES_PER_FRAME;

    protected static final int AUDIO_TEST = 0x40000000;
    protected static final int FRAME_EVENT = 0;

    protected MC6502 cpu = new MC6502(CYCLES_PER_SECOND);
    protected TIA tia;
    protected RIOT riot;
    protected Atari2600Cartridge cartridge;
    protected Atari2600Keyboard keyboard = new Atari2600Keyboard();

    protected Disassembler disassembler = new Diss6502();

    protected SoundPlayer player = SoundUtil.getSoundPlayer(false);
    protected int audioAdd;
    protected int audioCount = 0;

    protected long cycles = 0;
    protected int scanlineCycle = 0;
    protected int scanline = 0;
    protected boolean wsync = false;

    // Frame timing
    protected int linesThisFrame = 0;
    protected boolean inVSync = false;

    // Track TIA clock within current CPU cycle
    protected int currentTiaClock = 0;

    public Atari2600(String name) {
        super(name);

        tia = (TIA) addDevice(new TIA(this, FRAME_EVENT), "TIA");
        riot = new RIOT();
        cartridge = new Atari2600Cartridge();

        audioAdd = player.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND);

        cpu.setMemoryDevice(this);
        cpu.setCycleDevice(this);

        setBasePath("atari2600");
    }

    public int getScanlineCycle() {
        return scanlineCycle;
    }

    public int getScanline() {
        return scanline;
    }

    public int getCurrentTiaClock() {
        return scanlineCycle * 3 + currentTiaClock;
    }

    public int getBorderColor() {
        int bg = tia.getBackgroundColor();
        display.setBorderColor(bg);
        return bg;
    }

    @Override
    public void initialise() {
        setTimer(player);
        System.out.println("Atari 2600 initialized");
        super.initialise();
        player.play();
    }

    @Override
    public int readByte(int address) {
        address &= 0x1FFF;

        if ((address & 0x1000) != 0) {
            return cartridge.readByte(address);
        }
        if ((address & 0x0080) == 0) {
            return tia.readRegister(address & 0x0F);
        }
        if ((address & 0x0200) != 0) {
            return riot.readRegister(address);
        }
        return riot.readRAM(address & 0x7F);
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0x1FFF;
        value &= 0xFF;

        if ((address & 0x1000) != 0) {
            cartridge.writeByte(address, value);
            return value;
        }
        if ((address & 0x0080) == 0) {
            handleTIAWrite(address & 0x3F, value);
            return value;
        }
        if ((address & 0x0200) != 0) {
            riot.writeRegister(address, value);
            return value;
        }
        riot.writeRAM(address & 0x7F, value);
        return value;
    }

    protected void handleTIAWrite(int register, int value) {
        switch (register) {
            case TIA.WSYNC:
                wsync = true;
                return;

            case TIA.RSYNC:
                scanlineCycle = 0;
                currentTiaClock = 0;
                return;

            case TIA.VSYNC:
                boolean newVsync = (value & 0x02) != 0;
                if (inVSync && !newVsync) {
                    finishFrame();
                }
                inVSync = newVsync;
                tia.writeRegister(register, value);
                return;

            default:
                tia.writeRegister(register, value);
                return;
        }
    }

    protected void finishFrame() {
        tia.endFrame();
        event(FRAME_EVENT);
        scanline = 0;
        linesThisFrame = 0;
        tia.startFrame();
    }

    @Override
    public void cycle() {
        if (!cartridge.isLoaded()) {
            return;
        }

        // One normal CPU cycle
        tickOneCycle();

        // If WSYNC active: burn cycles until end of scanline.
        // Safety limit prevents infinite loops from edge cases.
        if (wsync) {
            int burnCount = 0;
            int maxBurn = CYCLES_PER_SCANLINE;

            while (wsync && burnCount < maxBurn) {
                tickOneCycle();
                burnCount++;
            }

            // Force-clear if we hit the limit
            wsync = false;
        }
    }

    /** Tick exactly one CPU cycle worth of hardware. */
    protected void tickOneCycle() {
        cycles++;

        int baseTiaClock = scanlineCycle * 3;

        for (int i = 0; i < 3; i++) {
            currentTiaClock = i;
            tia.tick(scanline, baseTiaClock + i);
        }
        currentTiaClock = 0;

        riot.cycle();

        // Audio sampling for every cycle including WSYNC
        audioCount += audioAdd;
        if ((audioCount & AUDIO_TEST) != 0) {
            audioCount -= AUDIO_TEST;
            player.writeMono(tia.getAudioSample());
        }

        scanlineCycle++;

        if (scanlineCycle >= CYCLES_PER_SCANLINE) {
            scanlineCycle = 0;
            scanline++;
            linesThisFrame++;
            wsync = false;

            if (linesThisFrame >= 320) {
                finishFrame();
            }
        }
    }

    public boolean isWSYNC() {
        return wsync;
    }

    public void vSync() {
        if (frameSkip == 0) {
            getBorderColor();
            display.updateImage(true);
        }
        syncProcessor();
    }

    @Override
    public int event(int id) {
        if (id == FRAME_EVENT) {
            vSync();
        }
        return 0;
    }

    @Override
    public void reset() {
        cycles = 0;
        scanlineCycle = 0;
        scanline = 0;
        currentTiaClock = 0;
        wsync = false;
        audioCount = 0;
        linesThisFrame = 0;
        inVSync = false;

        riot.setKeyboard(keyboard);
        tia.setKeyboard(keyboard);

        tia.reset();
        riot.reset();
        keyboard.reset();

        riot.setKeyboard(keyboard);
        tia.setKeyboard(keyboard);

        super.reset();

        player.resync();

        int resetLo = readByte(0x1FFC);
        int resetHi = readByte(0x1FFD);
        int resetVector = resetLo | (resetHi << 8);
        System.out.println("Reset vector: $" + String.format("%04X", resetVector));
    }

    @Override
    public void dispose() {
        super.dispose();
        player.dispose();
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        tia.setDisplay(value);
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return tia.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_4X5 : Display.SCALE_1;
    }

    @Override
    public Memory getMemory() {
        return null;
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    public TIA getTIA() {
        return tia;
    }

    public RIOT getRIOT() {
        return riot;
    }

    public Atari2600Cartridge getCartridge() {
        return cartridge;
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
    public void displayLostFocus() {
        keyboard.reset();
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase();
        if (lower.endsWith(".bin") || lower.endsWith(".a26") || lower.endsWith(".rom")) {
            loadCartridgeFile(name);
        } else {
            throw new Exception("Unsupported file type: " + name);
        }
        player.resync();
    }

    public void loadCartridgeFile(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                baos.write(buffer, 0, read);
            }
            byte[] data = baos.toByteArray();

            cartridge.loadROM(data);
            System.out.println(
                    "Cartridge: " + data.length + " bytes, " + cartridge.getBankSwitchType());
            reset();
        } finally {
            in.close();
        }
    }

    @Override
    public void setPalette(int index) {
        tia.setPalette(index);
    }
}
