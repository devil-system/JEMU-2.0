/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Commodore C16 / Plus4 Emulator.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// =============================================================================
// FILE: jemu/system/c16/C16.java
// =============================================================================
package jemu.system.c16;

import java.awt.*;
import java.awt.event.*;
import jemu.core.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.sound.*;
import jemu.ui.*;
import jemu.util.diss.*;

/**
 * Commodore C16 / Plus4 Emulator.
 *
 * <p>C16: 16KB RAM, BASIC + KERNAL ROMs Plus/4: 64KB RAM, BASIC + KERNAL + 3-PLUS-1 Function ROMs
 *
 * <p>CPU: 7501/8501 (MOS 6502 compatible) at ~886 kHz (PAL single clock) TED 7360/8360: Video,
 * Sound, Timers, Keyboard, I/O - all in one chip
 */
public class C16 extends Computer {

    public static final int CYCLES_PER_SECOND = 886724;
    public static final int AUDIO_TEST = 0x40000000;

    protected MC6502 cpu = new MC6502(CYCLES_PER_SECOND);
    protected C16Memory memory;
    protected TED ted;
    protected C16Keyboard keyboard = new C16Keyboard();
    protected boolean isPlus4;
    protected int ramSize;

    // Sound timing
    protected SoundPlayer soundPlayer;
    protected int audioAdd;
    protected int audioCount = 0;

    public C16(String name) {
        super(name);

        isPlus4 =
                name.toUpperCase().contains("PLUS4")
                        || name.toUpperCase().contains("PLUS 4")
                        || name.toUpperCase().contains("CPLUS4");
        ramSize = isPlus4 ? 65536 : 16384;

        // Create memory first, then TED, then wire everything
        memory = new C16Memory(ramSize);
        ted = new TED(this);
        addDevice(ted);

        // Wire CPU to memory - CPU reads/writes go through C16Memory
        // which dispatches to TED registers, I/O, ROM, or RAM
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);

        // Tell memory about TED so it can dispatch register reads/writes
        memory.setTED(ted);

        // Sound setup
        soundPlayer = SoundUtil.getSoundPlayer(false);
        if (soundPlayer != null) {
            audioAdd = soundPlayer.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND);
        }

        // ROMs are in system/plus4/rom/
        setBasePath("plus4");
    }

    @Override
    public void initialise() {
        // Load ROMs - romPath is "system/plus4/rom/"
        byte[] basicRom = getRom(romPath + "BASIC.ROM");
        System.out.println("BASIC ROM loaded: " + basicRom.length + " bytes");

        byte[] kernalRom;
        byte[] funRom = null;

        if (isPlus4) {
            kernalRom = getRom(romPath + "KERNALP4.ROM");
            System.out.println("KERNAL (Plus/4) ROM loaded: " + kernalRom.length + " bytes");
            try {
                funRom = getRom(romPath + "3PLUS1.ROM");
                System.out.println("3-PLUS-1 ROM loaded: " + funRom.length + " bytes");
            } catch (Exception e) {
                System.out.println("3PLUS1.ROM not found - continuing without function ROM");
            }
        } else {
            kernalRom = getRom(romPath + "KERNAL.ROM");
            System.out.println("KERNAL (C16) ROM loaded: " + kernalRom.length + " bytes");
        }

        memory.setBasicRom(basicRom);
        memory.setKernalRom(kernalRom);
        if (funRom != null) {
            memory.setFunctionRom(funRom);
        }

        // TED needs the memory reference for video fetches
        ted.setMemory(memory);

        // Timer drives display sync
        if (soundPlayer != null) {
            setTimer(soundPlayer);
        }

        super.initialise();

        if (soundPlayer != null) {
            soundPlayer.play();
        }
    }

    @Override
    public void reset() {
        super.reset();
        memory.reset();
        ted.reset();
        if (soundPlayer != null) {
            soundPlayer.resync();
        }
    }

    @Override
    public void dispose() {
        super.dispose();
        if (soundPlayer != null) {
            soundPlayer.dispose();
        }
    }

    /**
     * Called by the CPU on every cycle via setCycleDevice(this). This is the heartbeat of the
     * emulator - one CPU cycle = two TED cycles.
     */
    @Override
    public void cycle() {
        // TED runs at twice CPU clock:
        ted.cycle();
        ted.cycle();

        // Sound output
        if (soundPlayer != null) {
            audioCount += audioAdd;
            if (audioCount >= AUDIO_TEST) {
                audioCount -= AUDIO_TEST;
                int sample = ted.getSound().generateSample();
                int outVal = (sample >> 8) + 128;
                outVal = Math.max(0, Math.min(255, outVal));
                soundPlayer.writeMono(outVal);
            }
        }
    }

    /** Called by TED at vsync. Pushes the frame to display and syncs timing. */
    public void vSync() {
        if (frameSkip == 0 && display != null) {
            display.setStretchToScale(false);
            display.updateImage(true);
        }
        syncProcessor();
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        if (ted != null) {
            ted.setDisplay(value);
        }
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        if (ted != null) {
            ted.setRendering(value == 0);
        }
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public jemu.core.device.memory.Memory getMemory() {
        return memory;
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return ted.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    @Override
    public void setPalette(int index) {}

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
        if (data == null || data.length < 3) return;

        String lowerName = name.toLowerCase();
        if (lowerName.endsWith(".prg")) {
            loadPRG(data);
        }
    }

    protected void loadPRG(byte[] data) {
        int startAddr = (data[0] & 0xff) | ((data[1] & 0xff) << 8);
        byte[] ram = memory.getRam();
        int len = data.length - 2;
        int endAddr = startAddr + len;

        if (endAddr > ram.length) {
            len = ram.length - startAddr;
            endAddr = ram.length;
        }

        System.arraycopy(data, 2, ram, startAddr, len);

        // Update BASIC end-of-program pointers if loaded at $1001
        if (startAddr == 0x1001) {
            ram[0x2d] = (byte) (endAddr & 0xff);
            ram[0x2e] = (byte) ((endAddr >> 8) & 0xff);
            ram[0x2f] = ram[0x2d];
            ram[0x30] = ram[0x2e];
            ram[0x31] = ram[0x2d];
            ram[0x32] = ram[0x2e];
        }

        System.out.println(
                "PRG loaded: $"
                        + Util.hex((short) startAddr)
                        + " - $"
                        + Util.hex((short) endAddr)
                        + " ("
                        + len
                        + " bytes)");
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    public C16Keyboard getKeyboard() {
        return keyboard;
    }

    public TED getTED() {
        return ted;
    }

    public MC6502 getCPU() {
        return cpu;
    }

    public boolean isPlus4() {
        return isPlus4;
    }

    public int getBorderColor() {
        return 0;
    }
    // Disassembler
    protected Disassembler disassembler = new Diss6502();

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }
}
