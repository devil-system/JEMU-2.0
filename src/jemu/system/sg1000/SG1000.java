/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Sega SG-1000 home-console emulator.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.sg1000;

import java.awt.Dimension;
import java.awt.event.KeyEvent;

import jemu.core.cpu.Processor;
import jemu.core.cpu.Z80;
import jemu.core.device.Computer;
import jemu.core.device.DeviceMapping;
import jemu.core.device.memory.Memory;
import jemu.core.device.sound.SN76489;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.DissZ80;

/**
 * Sega SG-1000 home-console emulator.
 *
 * <p>The SG-1000 is built around a Z80A, a TMS9918A-compatible VDP, the SN76489 PSG and a 1 KiB
 * mirrored work RAM. It deliberately lives in its own package and is not registered in {@link
 * Computer#COMPUTERS}; projects that use a different system registry can add their own descriptor.
 */
public class SG1000 extends Computer {

    public static final int CYCLES_PER_SECOND = 3579545;
    private static final int AUDIO_TEST = 0x40000000;
    private static final int CYCLES_PER_LINE = 228;
    private static final int LINES_PER_FRAME = 262;

    protected final Z80 z80;
    protected final SG1000Memory memory = new SG1000Memory();
    protected final SG1000VDP vdp;
    protected final SN76489 psg = new SN76489();
    protected final SG1000Keyboard keyboard = new SG1000Keyboard();
    protected final Disassembler disassembler = new DissZ80();

    protected int lineCycles;
    protected int currentLine;
    protected int audioAdd;
    protected int audioCount;
    protected boolean cartridgeLoaded;

    public SG1000(String name) {
        super(name);

        z80 = new Z80(CYCLES_PER_SECOND);
        vdp = new SG1000VDP(this);
        addDevice(vdp);
        addDevice(psg);

        z80.setMemoryDevice(memory);
        z80.setCycleDevice(this);
        z80.addInputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));

        psg.setClockSpeed(CYCLES_PER_SECOND);
        audioAdd =
                psg.getSoundPlayer() == null
                        ? 0
                        : psg.getSoundPlayer().getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND);
        setBasePath("sg1000");
    }

    @Override
    public void initialise() {
        setTimer(psg.getSoundPlayer());
        super.initialise();
    }

    @Override
    public void reset() {
        super.reset();
        memory.reset();
        vdp.reset();
        psg.reset();
        psg.resetVolume();
        lineCycles = 0;
        currentLine = 0;
        audioCount = 0;
        if (psg.getSoundPlayer() != null) {
            psg.getSoundPlayer().resync();
        }
    }

    @Override
    public void dispose() {
        super.dispose();
        if (psg.getSoundPlayer() != null) {
            psg.getSoundPlayer().dispose();
        }
    }

    @Override
    public void cycle() {
        lineCycles++;

        if (cartridgeLoaded && audioAdd != 0) {
            audioCount += audioAdd;
            if ((audioCount & AUDIO_TEST) != 0) {
                audioCount -= AUDIO_TEST;
                psg.writeAudio();
            }
        }

        if (lineCycles >= CYCLES_PER_LINE) {
            lineCycles -= CYCLES_PER_LINE;
            vdp.drawLine(currentLine);
            vdp.interrupts(currentLine);
            currentLine++;

            if (currentLine >= LINES_PER_FRAME) {
                currentLine = 0;
                vSync();
            }
        }
    }

    protected void vSync() {
        updateVDPInterrupt();
        if (frameSkip == 0 && display != null) {
            display.updateImage(true);
        }
        syncProcessor();
    }

    public void updateVDPInterrupt() {
        if (vdp != null
                && vdp.getStatus() != 0
                && (vdp.getRegister(1) & 0x20) != 0
                && (vdp.getStatus() & 0x80) != 0) {
            z80.setInterrupt(1);
        } else {
            z80.clearInterrupt(1);
        }
    }

    public void clearVDPInterrupt() {
        z80.clearInterrupt(1);
    }

    // ---------------------------------------------------------------------
    // SG-1000 I/O map
    // ---------------------------------------------------------------------

    @Override
    public int readPort(int port) {
        int p = port & 0xFF;
        int group = p & 0xC0;

        // The SG-1000 decodes the complete VDP and controller port ranges;
        // using only BE/BF or DC/DD makes games that use mirrored ports fail.
        if (group == 0x80) {
            return (p & 1) == 0 ? vdp.dataRead() : vdp.controlRead();
        }
        if (group == 0xC0) {
            return (p & 1) == 0 ? keyboard.getPortDC() : keyboard.getPortDD();
        }
        return 0xFF;
    }

    @Override
    public void writePort(int port, int value) {
        int p = port & 0xFF;
        int group = p & 0xC0;
        value &= 0xFF;

        if (group == 0x40) {
            psg.writePort(0, value);
        } else if (group == 0x80) {
            if ((p & 1) == 0) vdp.dataWrite(value);
            else vdp.controlWrite(value);
        }
    }

    // ---------------------------------------------------------------------
    // Cartridge and display integration
    // ---------------------------------------------------------------------

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] data = getFile(name);
        if (data == null || data.length == 0) {
            throw new Exception("Could not load SG-1000 cartridge: " + name);
        }
        loadCartridge(data);
    }

    /** Load a raw cartridge image without going through the file browser. */
    public void loadCartridge(byte[] data) {
        memory.loadCartridge(data);
        cartridgeLoaded = true;
        reset();
        if (psg.getSoundPlayer() != null) {
            psg.getSoundPlayer().play();
            psg.getSoundPlayer().resync();
        }
    }

    public void unloadCartridge() {
        memory.unloadCartridge();
        cartridgeLoaded = false;
        reset();
    }

    public boolean isCartridgeLoaded() {
        return cartridgeLoaded;
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        vdp.setDisplay(value);
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return vdp.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_3 : Display.SCALE_1;
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        vdp.setRendering(value == 0);
    }

    @Override
    public void setPalette(int index) {
        // The SG-1000 has a fixed TMS9918A palette.
    }

    @Override
    public int getBorderColor() {
        int colour = SG1000VDP.PALETTE[vdp.getRegister(7) & 0x0F];
        if (display != null) {
            display.setBorderColor(colour);
        }
        return colour;
    }

    @Override
    public void keyPressed(KeyEvent event) {
        keyboard.keyPressed(event.getKeyCode());
    }

    @Override
    public void keyReleased(KeyEvent event) {
        keyboard.keyReleased(event.getKeyCode());
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    @Override
    public Processor getProcessor() {
        return z80;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    public SG1000Memory getSG1000Memory() {
        return memory;
    }

    public SG1000VDP getVDP() {
        return vdp;
    }

    public SG1000Keyboard getKeyboard() {
        return keyboard;
    }
}
