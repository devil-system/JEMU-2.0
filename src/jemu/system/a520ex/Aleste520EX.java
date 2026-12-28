/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Atari 520ST hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// a520ex/Aleste520EX.java
package jemu.system.a520ex;

import java.awt.*;
import java.awt.event.*;
import jemu.core.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.crtc.*;
import jemu.core.device.io.*;
import jemu.core.device.memory.*;
import jemu.core.device.sound.*;
import jemu.core.device.storage.floppy.*;
import jemu.ui.*;
import jemu.util.diss.*;

/** Aleste 520EX Emulator. */
public class Aleste520EX extends Computer {

    protected static final int[] PSG_VALUES =
            new int[] {
                AY_3_8910.BC2_MASK,
                AY_3_8910.BC2_MASK | AY_3_8910.BC1_MASK,
                AY_3_8910.BC2_MASK | AY_3_8910.BDIR_MASK,
                AY_3_8910.BC2_MASK | AY_3_8910.BDIR_MASK | AY_3_8910.BC1_MASK
            };

    // Internal port IDs for our handlers
    protected static final int PORT_PSG_A = -1;
    protected static final int PORT_PPI_B = -2;
    protected static final int PORT_PPI_C = -3;

    protected static final int CYCLES_PER_SECOND = 4000000;
    protected static final int AUDIO_TEST = 0x40000000;

    // Core components
    protected Z80 z80 = new AlesteZ80(CYCLES_PER_SECOND);
    protected AlesteMemory memory = new AlesteMemory();
    protected Basic6845 crtc = (Basic6845) addDevice(new Basic6845());
    protected AlesteGateArray gateArray = (AlesteGateArray) addDevice(new AlesteGateArray(this));
    protected PPI8255 ppi = (PPI8255) addDevice(new PPI8255());
    protected AY_3_8910 psg = (AY_3_8910) addDevice(new AY_3_8910());
    protected UPD765A fdc = (UPD765A) addDevice(new AlesteFDC());
    protected AlesteKeyboard keyboard = new AlesteKeyboard();
    protected Disassembler disassembler = new DissZ80();

    // Aleste-specific hardware
    protected AlesteExtend alesteExtend = new AlesteExtend();
    protected AlesteRTC rtc = new AlesteRTC();
    protected MagicSound magicSound;

    // Timing
    protected int clock = 0;
    protected int audioAdd;
    protected int audioCount = 0;

    // Floppy drives
    protected Drive[] floppies = new Drive[2];

    // PSG control state (directly from PPI Port C)
    protected int psgControl = 0;

    public int getBorderColor() {
        display.setBorderColor(gateArray.inkTranslate[0]);
        return gateArray.inkTranslate[0];
    }

    public Aleste520EX(String name) {
        super(name);
        z80.setMemoryDevice(memory);
        z80.setInterruptDevice(gateArray);
        z80.setCycleDevice(this);

        // ROM select: active when bit 13 is 0
        z80.addOutputDeviceMapping(new DeviceMapping(memory, 0x2000, 0x0000));

        // Gate Array: active when bits 15,14 = 01
        z80.addOutputDeviceMapping(new DeviceMapping(gateArray, 0xc000, 0x4000));

        // CRTC: active when bit 14 is 0
        crtc.setRegisterSelectMask(0x0300, 0x0000);
        crtc.setRegisterWriteMask(0x0300, 0x0100);
        crtc.setCRTCListener(gateArray);
        z80.addOutputDeviceMapping(new DeviceMapping(crtc, 0x4000, 0x0000));

        // PPI: active when bit 11 is 0
        ppi.setPortMasks(0x0100, 0x0100, 0x0200, 0x0200);
        ppi.setReadDevice(PPI8255.PORT_B, this, PORT_PPI_B);
        ppi.setWriteDevice(PPI8255.PORT_C, this, PORT_PPI_C);
        ppi.setReadDevice(
                PPI8255.PORT_A,
                new Device("Aleste PPI A bus") {
                    @Override
                    public int readPort(int port) {
                        if (alesteExtend.isCSAY()) {
                            return (ppi.readOutput(PPI8255.PORT_C) & 7) == 5 ? rtc.read() : 0xFF;
                        }
                        int value = psg.readPort(0);
                        // The keyboard pulls the AY port A pins low even when
                        // the AY is driving the bus with its output latch.
                        return psg.getSelectedRegister() == 14
                                ? value & keyboard.readSelectedRow()
                                : value;
                    }
                },
                0);
        ppi.setWriteDevice(PPI8255.PORT_A, psg, 0);
        z80.addOutputDeviceMapping(new DeviceMapping(ppi, 0x0800, 0x0000));
        z80.addInputDeviceMapping(new DeviceMapping(ppi, 0x0800, 0x0000));

        // PSG Port A callback (keyboard)
        psg.setReadDevice(AY_3_8910.PORT_A, this, PORT_PSG_A);
        psg.setClockSpeed(CYCLES_PER_SECOND / 4);

        // FDC: bits 10,7 = 0, bit 8 = 1
        // Aleste/CPC decode A0 only on reads. Both FB7E and FB7F write
        // the FDC data register (Caprice cap32.cpp z80_out_handler).
        Device fdcWrites =
                new Device("Aleste FDC write decode") {
                    @Override
                    public void writePort(int port, int value) {
                        if (Boolean.getBoolean("jemu.aleste.fdcTrace"))
                            System.out.printf(
                                    "FDC OUT %04x %02x PC=%04x MSR=%02x%n",
                                    port, value, z80.getPC(), fdc.readPort(port & ~1));
                        ((AlesteFDC) fdc).writeData(value);
                    }
                };
        z80.addOutputDeviceMapping(new DeviceMapping(fdcWrites, 0x0580, 0x0100));
        Device fdcReads =
                new Device("Aleste FDC read decode") {
                    @Override
                    public int readPort(int port) {
                        int status = fdc.readPort(port & ~1);
                        if (Boolean.getBoolean("jemu.aleste.fdcTrace")
                                && (port & 1) != 0
                                && ((AlesteFDC) fdc).firstReadByte())
                            System.out.printf(
                                    "FIRST HL=%04x pages=%s%n",
                                    z80.getHL(), java.util.Arrays.toString(memory.mapperPages));
                        int value = ((AlesteFDC) fdc).readDecoded(port);
                        if (Boolean.getBoolean("jemu.aleste.fdcTrace")
                                && (port & 1) != 0
                                && (status & 0xE0) == 0xC0)
                            System.out.printf("FDC RESULT %02x%n", value);
                        return value;
                    }
                };
        z80.addInputDeviceMapping(new DeviceMapping(fdcReads, 0x0580, 0x0100));

        // FDC Motor control
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0x0581, 0x0000));

        // Aleste Extend Register at 0xFABF (directly mapped)
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0xFFFF, 0xFABF));

        // Aleste Mapper: ports where !(port.b.h & 0x80), i.e., 0x00xx - 0x7Fxx
        // We map reads for 0x00xx, 0x01xx, 0x02xx, 0x03xx (the 4 mapper banks)
        z80.addInputDeviceMapping(new DeviceMapping(this, 0x8000, 0));

        // Magic Sound: !(port.b.h & 4) && !(port.b.l & 32)
        // Port high byte: 0xF8, 0xF9, 0xFA, 0xFB (bit 2 = 0)
        // Port low byte: bit 5 = 0, so 0x00-0x1F, 0x40-0x5F, 0x80-0x9F, 0xC0-0xDF
        for (int hi = 0xF8; hi <= 0xFB; hi++) {
            for (int lo = 0; lo < 256; lo++) {
                if ((lo & 0x20) == 0) {
                    int port = (hi << 8) | lo;
                    z80.addInputDeviceMapping(new DeviceMapping(this, 0xFFFF, port));
                    z80.addOutputDeviceMapping(new DeviceMapping(this, 0xFFFF, port));
                }
            }
        }

        // Floppy drives
        fdc.setDrive(0, floppies[0] = new Drive(2));
        fdc.setDrive(1, floppies[1] = new Drive(2));

        // Magic Sound
        magicSound = new MagicSound(psg.getSoundPlayer(), z80);

        audioAdd = psg.getSoundPlayer().getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND / 4);

        setBasePath("a520ex");
    }

    @Override
    public void initialise() {
        memory.setLowerROM(getRom(romPath + "cpc6128.rom", 0x4000));
        memory.setUpperROM(0, getRom(romPath + "cpc6128u.rom", 0x4000));
        memory.setUpperROM(7, getRom(romPath + "bdos.rom", 0x4000));
        // The firmware initialises slot 7 first. The Aleste boot ROM
        // returns to the CPC firmware when Shift is held at reset.
        memory.setUpperROM(6, getRom(romPath + "AMSDOS.ROM", 0x4000));
        gateArray.setMemory(memory.getMemory());
        magicSound.setRAM(memory.getMemory());
        setTimer(psg.getSoundPlayer());
        super.initialise();
        psg.getSoundPlayer().play();
    }

    @Override
    public void setPalette(int index) {}

    @Override
    public void reset() {
        boolean resume = isRunning();
        stop(); // Do not let Computer.reset restart the CPU before the mapper is reset.
        clock = 0;
        super.reset();
        memory.reset();
        alesteExtend.reset();
        rtc.reset();
        magicSound.reset();
        psgControl = 0;
        gateArray.reset();
        psg.getSoundPlayer().resync();
        if (resume) start();
    }

    @Override
    public void dispose() {
        super.dispose();
        psg.getSoundPlayer().dispose();
    }

    @Override
    public void cycle() {
        switch (clock++ & 0x03) {
            case 0:
            case 2:
                z80.setWait(true);
                break;
            case 1:
                z80.setWait(false);
                break;
            default:
                {
                    z80.setWait(true);
                    gateArray.cycle();
                    fdc.cycle();
                    psg.cycle();
                    if ((audioCount += audioAdd) >= AUDIO_TEST) {
                        psg.writeAudio(magicSound.synthesize());
                        audioCount -= AUDIO_TEST;
                    }
                }
        }
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        gateArray.setDisplay(value);
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        gateArray.setRendering(value == 0);
    }

    public void vSync() {
        if (frameSkip == 0) {
            display.setStretchToScale(false);
            display.updateImage(true);
            getBorderColor();
        }
        syncProcessor();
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
    public Dimension getDisplaySize(boolean large) {
        return gateArray.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_1X2 : Display.SCALE_1;
    }

    @Override
    public void setLarge(boolean value) {
        gateArray.setHalfSize(!value);
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    public AlesteExtend getAlesteExtend() {
        return alesteExtend;
    }

    public AlesteMemory getAlesteMemory() {
        return memory;
    }

    // ========================================================================
    // I/O Port handling
    // ========================================================================
    @Override
    public int readPort(int port) {
        // Check for our internal port IDs first (callbacks from PPI/PSG)
        switch (port) {
            case PORT_PPI_B:
                return readPPIPortB();

            case PORT_PSG_A:
                return readPSGPortA();
        }

        // Full port address handling
        int portHi = (port >> 8) & 0xFF;
        int portLo = port & 0xFF;

        // Aleste Mapper read: !(port.b.h & 0x80) - ports 0x00xx to 0x7Fxx
        if ((portHi & 0x80) == 0) {
            int bank = portHi & 3;
            return (memory.getMapperPage(bank) | ~AlesteMemory.MAPPER_MASK) & 0xFF;
        }

        // Magic Sound read: !(port.b.h & 4) && !(port.b.l & 32)
        if (((portHi & 0x04) == 0) && ((portLo & 0x20) == 0)) {
            return magicSound.read(port);
        }

        // Default
        return 0xFF;
    }

    @Override
    public void writePort(int port, int value) {
        // Check for our internal port IDs first
        if (port == PORT_PPI_C) {
            writePPIPortC(value);
            return;
        }

        // Full port address handling
        int portHi = (port >> 8) & 0xFF;
        int portLo = port & 0xFF;

        // Aleste Extend register: port == 0xFABF
        if ((port & 0xFFFF) == 0xFABF) {
            alesteExtend.setValue(value);
            memory.setMapMode(alesteExtend.isMapMod());
            memory.remap();

            // Update GateArray modes
            gateArray.setHighResMode(alesteExtend.isHighTX());
            gateArray.setHighResY(alesteExtend.isHighTY());
            gateArray.setMapModPalette(alesteExtend.isMapMod());
            gateArray.setBlackScreen(alesteExtend.isBlacks());
            return;
        }

        // Magic Sound write: !(port.b.h & 4) && !(port.b.l & 32)
        if (((portHi & 0x04) == 0) && ((portLo & 0x20) == 0)) {
            magicSound.write(port, value);
            return;
        }

        // FDC Motor control: port & 0x0581 == 0
        if ((port & 0x0581) == 0) {
            System.out.println("Motor " + ((value & 0x01) == 0 ? "off" : "on"));
            return;
        }
    }

    /** Read PPI Port B - VSYNC, tape level, manufacturer info */
    protected int readPPIPortB() {
        // PB1 is part of the Amstrad OEM code in CPC mode and carries
        // the floppy interrupt in native Aleste mode.
        int result = alesteExtend.isMapMod() ? 0x5C : 0x5E;
        if (((AlesteFDC) fdc).interruptPending()) result |= 2;
        if (crtc.isVSync()) {
            result |= 0x01; // VSYNC active
        }
        return result;
    }

    /** Read PSG Port A - keyboard matrix */
    protected int readPSGPortA() {
        // Check if RTC read is requested via CSAY
        if (alesteExtend.isCSAY()) {
            int portC = ppi.readOutput(PPI8255.PORT_C) & 0x07;
            if (portC == 5) {
                return rtc.read();
            }
        }
        return keyboard.readSelectedRow();
    }

    /** Write PPI Port C - keyboard line, PSG control, tape motor, RTC */
    protected void writePPIPortC(int value) {
        psgControl = value;

        // PSG control
        psg.setBDIR_BC2_BC1(PSG_VALUES[value >> 6], ppi.readOutput(PPI8255.PORT_A));

        // Keyboard line select (bits 0-3)
        keyboard.setSelectedRow(value & 0x0F);

        // RTC access when CSAY is set
        if (alesteExtend.isCSAY()) {
            if ((value & 0x02) != 0) { // AS (Address Strobe)
                rtc.setAddress(ppi.readOutput(PPI8255.PORT_A));
            }
            if ((value & 0x07) == 4) { // DS write
                rtc.write(ppi.readOutput(PPI8255.PORT_A));
            }
        }
    }

    public boolean isMapMod() {
        return alesteExtend.isMapMod();
    }

    public boolean isBlacks() {
        return alesteExtend.isBlacks();
    }

    /** Called by AlesteGateArray when Gate Array command 3 (RAM config) is received. */
    public void gaWriteRAMConfig(int port, int value) {
        if (alesteExtend.isMapMod()) {
            int bank = (port >> 8) & 3;
            memory.setMapperPage(bank, value & AlesteMemory.MAPPER_MASK);
            memory.remap();
        } else {
            memory.setRAMBank(value);
        }
    }

    /** Called by AlesteGateArray for ink/palette changes. */
    public void gaSetColour(int pen, int value) {
        if (alesteExtend.isMapMod()) {
            // Direct RGB: bits 5-4 = R, bits 3-2 = G, bits 1-0 = B (2-bit each)
            int r = ((value >> 4) & 0x03) * 255 / 3;
            int g = ((value >> 2) & 0x03) * 255 / 3;
            int b = (value & 0x03) * 255 / 3;
            gateArray.setInkDirect(pen, 0xFF000000 | (r << 16) | (g << 8) | b);
        } else {
            gateArray.setInk(pen, value);
        }
    }

    @Override
    public void keyPressed(KeyEvent e) {
        keyboard.keyPressed(AlesteKeyboard.matrixKey(e));
    }

    @Override
    public void keyReleased(KeyEvent e) {
        keyboard.keyReleased(AlesteKeyboard.matrixKey(e));
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] data = getFile(name);
        if (data != null && data.length >= 0x100) {
            String id = new String(data, 0, Math.min(8, data.length));
            if (id.startsWith("MV - CPC") || id.startsWith("EXTENDED")) {
                fdc.getDrive(0).setDisc(Drive.BOTH_HEADS, new AlesteDiscImage(name, data));
            } else {
                fdc.getDrive(0).setDisc(Drive.BOTH_HEADS, new AlesteRawDiscImage(name, data));
            }
        }
        psg.getSoundPlayer().resync();
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    @Override
    public Drive[] getFloppyDrives() {
        return floppies;
    }
}
