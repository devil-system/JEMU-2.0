/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Amstrad CPC Plus / GX4000 Emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import jemu.core.device.WarpTiming;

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

/** Amstrad CPC Plus / GX4000 Emulation */
public class CPCPlus extends Computer {

    protected static final int[] PSG_VALUES =
            new int[] {
                AY_3_8910.BC2_MASK,
                AY_3_8910.BC2_MASK | AY_3_8910.BC1_MASK,
                AY_3_8910.BC2_MASK | AY_3_8910.BDIR_MASK,
                AY_3_8910.BC2_MASK | AY_3_8910.BDIR_MASK | AY_3_8910.BC1_MASK
            };

    public int getBorderColor() {
        display.setBorderColor(asic.inkTranslate[0]);
        return asic.inkTranslate[0];
    }

    protected static final int PSG_PORT_A = -1;
    protected static final int PPI_PORT_B = -2;
    protected static final int PPI_PORT_C = -3;

    protected static final int CYCLES_PER_SECOND = 4000000;
    protected static final int CYCLES_PER_SECOND_WARP = 4000000 * 20;
    protected static final int AUDIO_TEST = 0x40000000;
    protected static final int AUDIO_TEST_WARP = 0x40000000 * 20;

    protected Z80 z80 = new CPCZ80(CYCLES_PER_SECOND);
    protected CPCPlusMemory memory;
    protected CRTC6845Plus crtc;
    protected CPCPlusASIC asic;
    protected PPI8255 ppi = (PPI8255) addDevice(new PPI8255());
    protected AY_3_8910 psg = (AY_3_8910) addDevice(new CPCPSG());
    protected UPD765A fdc;
    protected Keyboard keyboard = new Keyboard();
    protected final CPCAutotype autotype = new CPCAutotype(keyboard);

    public void autoType(String text) {
        autotype.type(text);
    }

    public boolean isAutotyping() {
        return autotype.isTyping();
    }

    protected Disassembler disassembler = new DissZ80();
    protected int clock = 0;
    protected int audioAdd;
    protected int audioCount = 0;
    protected Drive[] floppies;
    protected CPCExtensions extensions;

    public CPCExtensions getExtensions() {
        return extensions;
    }

    public int getRAMSizeKB() {
        return memory.getRAMSizeKB();
    }

    public void setRAMSize(int kb) {
        memory.setRAMType(CPCMemory.maskForSizeKB(kb));
        reset();
    }

    public int getDriveCount() {
        return floppies == null ? 0 : floppies.length;
    }

    public boolean hasFloppyController() {
        return !isGX4000;
    }

    public void setDriveCount(int count) {
        if (isGX4000 || count < 0 || count > 4)
            throw new IllegalArgumentException("No FDC or invalid drive count");
        Drive[] next = new Drive[count];
        for (int i = 0; i < 4; i++) {
            Drive d = i < count ? (i < floppies.length ? floppies[i] : new Drive(2)) : null;
            fdc.setDrive(i, d);
            if (i < count) next[i] = d;
        }
        floppies = next;
        reset();
    }

    protected boolean isGX4000, is464Plus;
    protected CPRLoader cprLoader = new CPRLoader();

    public CPCPlus(String name) {
        this(name, true);
    }

    public CPCPlus(String name, boolean gx4000) {
        super(name);

        isGX4000 = name.toLowerCase().contains("gx4000");
        is464Plus = name.toLowerCase().contains("464");

        // Create components
        memory = new CPCPlusMemory();
        // GX4000 and 464 Plus ship with 64 KiB. Only the 6128 Plus has the
        // second 64-KiB bank fitted by default.
        boolean force128K = name.toLowerCase().contains("128");
        memory.setRAMType(
                (force128K || (!isGX4000 && !is464Plus))
                        ? CPCPlusMemory.TYPE_128K
                        : CPCPlusMemory.TYPE_64K);
        crtc = (CRTC6845Plus) addDevice(new CRTC6845Plus());
        asic = (CPCPlusASIC) addDevice(new CPCPlusASIC(this, z80, crtc, memory));
        memory.setASIC(asic);

        // Z80 setup
        z80.setMemoryDevice(memory);
        z80.setInterruptDevice(asic);
        z80.setCycleDevice(this);

        // === OUTPUT PORT MAPPINGS ===
        // Gate Array / ASIC: active when A15=0 and A14=1 (ports 0x4000-0x7FFF).
        z80.addOutputDeviceMapping(new DeviceMapping(asic, 0xC000, 0x4000));

        // CRTC: active when A14=0
        crtc.setRegisterSelectMask(0x0300, 0x0000);
        crtc.setRegisterWriteMask(0x0300, 0x0100);
        crtc.setCRTCListener(asic);
        z80.addOutputDeviceMapping(new DeviceMapping(crtc, 0x4000, 0x0000));

        // ROM select: active when A13=0
        z80.addOutputDeviceMapping(new DeviceMapping(memory, 0x2000, 0x0000));

        // PPI: active when A11=0
        ppi.setPortMasks(0x0100, 0x0100, 0x0200, 0x0200);
        ppi.setPlusMode(true);
        ppi.setReadDevice(PPI8255.PORT_B, this, PPI_PORT_B);
        ppi.setWriteDevice(PPI8255.PORT_C, this, PPI_PORT_C);
        ppi.setReadDevice(PPI8255.PORT_A, psg, 0);
        ppi.setWriteDevice(PPI8255.PORT_A, psg, 0);
        psg.setReadDevice(AY_3_8910.PORT_A, this, PSG_PORT_A);
        psg.setClockSpeed(CYCLES_PER_SECOND / 4);
        z80.addOutputDeviceMapping(new DeviceMapping(ppi, 0x0800, 0x0000));

        // === INPUT PORT MAPPINGS ===
        // Plus machine ID / floating bus.  On otherwise write-only CRTC and
        // Gate Array reads a 464+/GX4000 drives #78 and a 6128+ drives #79.
        // The two mappings form the union A14=0 OR A15=0,A14=1 without
        // disturbing readable CRTC operations BE/BF (readPort returns -1).
        z80.addInputDeviceMapping(new DeviceMapping(this, 0x4000, 0x0000));
        z80.addInputDeviceMapping(new DeviceMapping(this, 0xC000, 0x4000));

        // CRTC read
        z80.addInputDeviceMapping(new DeviceMapping(crtc, 0x4000, 0x0000));

        // PPI read
        z80.addInputDeviceMapping(new DeviceMapping(ppi, 0x0800, 0x0000));

        // FDC (not on GX4000)
        if (!isGX4000) {
            fdc = (UPD765A) addDevice(new UPD765A(4));
            z80.addOutputDeviceMapping(new DeviceMapping(fdc, 0x0580, 0x0100));
            z80.addInputDeviceMapping(new DeviceMapping(fdc, 0x0580, 0x0100));
            z80.addOutputDeviceMapping(new DeviceMapping(this, 0x581, 0x0000));
            floppies = new Drive[1];
            fdc.setDrive(0, floppies[0] = new Drive(2));
        }

        // Connections
        crtc.setASIC(asic);
        crtc.setProcessor(z80);
        audioAdd = psg.getSoundPlayer().getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND / 4);
        extensions = new CPCExtensions(this, (CPCZ80) z80);
        setBasePath(isGX4000 ? "gx4000" : "plus");
    }

    /** Apply explicit ROM-box choices after automatic expansion assignments. */
    public void applySelectedRoms() {
        java.util.Map<String, String> selected = jemu.util.RomOverrides.activeSelection(getName());
        if (selected.isEmpty()) return;
        try {
            for (int slot = 0; slot < 16; slot++) {
                String path = selected.get(jemu.util.RomOverrides.upper(slot));
                if (path != null) memory.setUpperROM(slot, jemu.util.RomOverrides.readSlot(path));
            }
        } catch (java.io.IOException error) {
            throw new IllegalStateException(
                    "Selected CPC ROM could not be loaded: " + error.getMessage(), error);
        }
    }

    @Override
    public void initialise() {
        System.out.println("=== CPC Plus Initializing ===");
        if (!isGX4000) {
            // Load system cartridge
            String cartPath = romPath + "SYSTEM.CPR";
            byte[] cartridge = getRom(cartPath);
            try {
                cartridge = jemu.util.RomOverrides.patchPlusSystem(getName(), cartridge);
            } catch (java.io.IOException error) {
                throw new IllegalStateException(
                        "Selected Plus system ROM could not be loaded: " + error.getMessage(),
                        error);
            }

            if (cartridge != null) {
                System.out.println("File: " + cartPath);
                System.out.println("Size: " + cartridge.length + " bytes");
                memory.setCartridge(cartridge);
            } else {
                System.err.println("ERROR: System cartridge not found: " + cartPath);
            }
        }
        setTimer(psg.getSoundPlayer());
        super.initialise();
        psg.getSoundPlayer().play();

        System.out.println("=== CPC Plus Initialized ===");
    }

    public boolean isWarp = false;
    private boolean warpRenderFrame;
    private final WarpTiming warpTiming = new WarpTiming();

    public double getWarpSpeedMultiplier() {
        return isWarp ? warpTiming.getSpeed() : 1.0;
    }

    boolean altKey = false;

    public void toggleWarp() {
        isWarp = !isWarp;
        display.showMessage(40, 10, "WARP MODE " + (isWarp ? "ENABLED" : "DISABLED"));
        z80.setCyclesPerSecond(CYCLES_PER_SECOND);
        psg.setClockSpeed(CYCLES_PER_SECOND >> 2);
        audioAdd = psg.getSoundPlayer().getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND >> 2);
        psg.getSoundPlayer().setUnrestrictedPlayback(isWarp);
        audioCount = 0;
        if (isWarp) warpTiming.start(z80.getCycles());
        else {
            asic.setRendering(frameSkip == 0);
            psg.getSoundPlayer().resync();
            psg.getSoundPlayer().getUpdates();
            startTime = timer != null ? timer.getCount() : System.currentTimeMillis();
            startCycles = z80.getCycles();
        }
    }

    public void loadCartridge(byte[] data) {
        if (data == null || data.length == 0) {
            System.err.println("No cartridge data");
            return;
        }
        memory.setCartridge(data);
    }

    @Override
    public void setPalette(int index) {
        asic.setMonitorMode(Math.floorMod(index, 3));
    }

    @Override
    public void reset() {
        autotype.cancel();
        // Computer.reset() normally resumes execution immediately. Keep it
        // stopped until the Plus memory map, ASIC and sound are reset too.
        boolean resume = running;
        stop();
        try {
            clock = 0;
            super.reset();
            if (fdc != null) fdc.reset();
            memory.reset();
            extensions.reset();
            // Computer.reset() only resets the CPU. In particular, the CRTC
            // retains its ASIC vertical-scroll/address state after a demo.
            crtc.reset();
            asic.reset();
            keyboard.reset();

            // Writable base RAM; upper cartridge ROM may cover #FFFF.
            z80.setSP(0xbfff);
            audioCount = 0;
            psg.reset();
            psg.getSoundPlayer().resync();
        } finally {
            if (resume) {
                start();
            }
        }
    }

    @Override
    public void dispose() {
        extensions.dispose();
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
                    asic.cycle();
                    extensions.cycle();
                    if (!isGX4000 && fdc != null) {
                        fdc.cycle();
                    }
                    psg.cycle();
                    if ((audioCount += audioAdd) >= AUDIO_TEST) {
                        int expansion = extensions.readAudioSample();
                        long stereo =
                                ((CPCPSG) psg)
                                        .sample16(expansion, 0, 0, extensions.speech.readSample());
                        psg.getSoundPlayer().writeStereo16((int) (stereo >> 32), (int) stereo);
                        audioCount -= AUDIO_TEST;
                    }
                }
        }
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        asic.setDisplay(value);
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        asic.setRendering(!isWarp && value == 0);
    }

    public void vSync() {
        autotype.tick();
        if (isWarp) {
            if (warpRenderFrame && display != null) {
                extensions.render(display, getDisplaySize(true));
                display.updateImage(false);
            }
            warpRenderFrame =
                    warpTiming.frame(z80.getCycles(), CYCLES_PER_SECOND, psg.getSoundPlayer());
            asic.setRendering(warpRenderFrame);
            return;
        }
        if (frameSkip == 0) {
            extensions.render(display, getDisplaySize(true));
            display.updateImage(true);
        }
        if (!isWarp) {
            syncProcessor();
        }
    }

    @Override
    public CPCPlusMemory getMemory() {
        return memory;
    }

    @Override
    public Processor getProcessor() {
        return z80;
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return asic.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_1X2 : Display.SCALE_1;
    }

    @Override
    public void setLarge(boolean value) {
        asic.setHalfSize(!value);
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    public int readPort(int port) {
        int result;
        switch (port) {
            case PPI_PORT_B:
                // D7 cassette input, D6 printer busy and the Amstrad/50-Hz
                // board links idle high; D5 is tied low. GX4000 has the same
                // pull-ups despite having no physical tape/printer sockets.
                result = 0xde | (crtc.isVSync() ? 0x01 : 0);
                if (extensions.dac.isPrinter())
                    result = (result & ~0x40) | (extensions.dac.printer.isBusy() ? 0x40 : 0);
                break;

            case PSG_PORT_A:
                result = keyboard.readSelectedRow();
                break;

            default:
                // BE/BF are real CRTC reads.  This device stays electrically
                // transparent there so the CRTC mapping alone drives the bus.
                int operation = (port >>> 8) & 0x03;
                if ((port & 0x4000) == 0 && (operation == 2 || operation == 3)) {
                    return -1;
                }

                // The Plus hardware exposes the machine/RAM identification on
                // otherwise write-only CRTC/GA reads.  The value is also seen
                // by all output decoders on the same bus cycle (ASIC unlock,
                // ROM select, PPI mirrors, etc.).
                if ((port & 0x4000) == 0 || (port & 0xC000) == 0x4000) {
                    result = getPlusMachineId();
                    z80.out(port, result);
                    break;
                }
                return -1;
        }
        return result;
    }

    /** Hardware ID returned by otherwise write-only Plus I/O ports. */
    public int getPlusMachineId() {
        return !isGX4000 && memory.getRAMType() != CPCPlusMemory.TYPE_64K ? 0x79 : 0x78;
    }

    /** Select 64 or 128 KiB Plus RAM and perform the required cold reset. */
    public void setRAMType(int type) {
        if (type != CPCPlusMemory.TYPE_64K && type != CPCPlusMemory.TYPE_128K) {
            throw new IllegalArgumentException("Plus RAM type must be 64K or 128K");
        }
        memory.setRAMType(type);
        reset();
    }

    @Override
    public void writePort(int port, int value) {
        switch (port) {
            case PPI_PORT_C:
                psg.setBDIR_BC2_BC1(PSG_VALUES[value >> 6], ppi.readOutput(PPI8255.PORT_A));
                keyboard.setSelectedRow(value & 0x0f);
                break;

            default:
                if ((port & 0x0581) == 0 && !isGX4000) {
                    System.out.println("Motor " + ((value & 0x01) == 0 ? "off" : "on"));
                } else {
                    throw new RuntimeException(
                            "Unexpected Port Write: "
                                    + Util.hex((short) port)
                                    + " with "
                                    + Util.hex((byte) value));
                }
        }
    }

    @Override
    public void keyPressed(KeyEvent e) {
        if (keyboard.handleKeypad(e, true)) {
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_W && altKey) {
            e.consume();
            this.toggleWarp();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_CLEAR) {
            altKey = true;
        }
        keyboard.keyPressed(e.getKeyCode());
    }

    @Override
    public void keyReleased(KeyEvent e) {
        if (keyboard.handleKeypad(e, false)) {
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_W && altKey) {
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_CLEAR) {
            altKey = false;
        }
        keyboard.keyReleased(e.getKeyCode());
    }

    public CPCPlusASIC getASIC() {
        return asic;
    }

    public CRTC6845Plus getCRTC() {
        return crtc;
    }

    public AY_3_8910 getPSG() {
        return psg;
    }

    public boolean isGX4000() {
        return isGX4000;
    }

    protected static final String SNA_HEADER = "MV - SNA";

    public void ejectFloppy(int slot) throws java.io.IOException {
        if (floppies == null || slot < 0 || slot >= floppies.length || floppies[slot] == null)
            throw new java.io.IOException("Floppy not enabled: " + slot);
        floppies[slot].removeDisc();
        fdc.diskChanged(slot);
    }

    public void mountFloppy(int slot, String path) throws java.io.IOException {
        if (floppies == null || slot < 0 || slot >= floppies.length || floppies[slot] == null)
            throw new java.io.IOException("Enable floppy drive " + slot + " in Extras first");
        byte[] data = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(path));
        if (data.length < 256
                || !(new String(data, 0, 8, java.nio.charset.StandardCharsets.US_ASCII)
                                .equals("MV - CPC")
                        || new String(data, 0, 8, java.nio.charset.StandardCharsets.US_ASCII)
                                .equals("EXTENDED")))
            throw new java.io.IOException("Not a CPC DSK image: " + path);
        floppies[slot].setDisc(Drive.BOTH_HEADS, new CPCDiscImage(path, data));
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] data = getFile(name);
        String extension = name.toLowerCase();

        if (extension.endsWith(".cpr")) {
            loadCartridge(data);
            reset();
        } else if (extension.endsWith(".bin")) {
            memory.setCartridge(data);
            reset();
        } else if (data.length >= 8 && SNA_HEADER.equals(new String(data, 0, 8))) {
            loadSnapshot(data);
        } else if (extension.endsWith(".dsk") && !isGX4000) {
            if (floppies.length == 0)
                throw new java.io.IOException("Enable a floppy drive in Extras first");
            fdc.getDrive(0).setDisc(Drive.BOTH_HEADS, new CPCDiscImage(name, data));
        }
        psg.getSoundPlayer().resync();
    }

    protected void loadSnapshot(byte[] data) {
        z80.setAF(getWord(data, 0x11));
        z80.setBC(getWord(data, 0x13));
        z80.setDE(getWord(data, 0x15));
        z80.setHL(getWord(data, 0x17));
        z80.setR(data[0x19]);
        z80.setI(data[0x1a]);
        z80.setIFF1(data[0x1b] != 0);
        z80.setIFF2(data[0x1c] != 0);
        z80.setIX(getWord(data, 0x1d));
        z80.setIY(getWord(data, 0x1f));
        z80.setSP(getWord(data, 0x21));
        z80.setPC(getWord(data, 0x23));
        z80.setIM(data[0x25]);
        z80.setAF1(getWord(data, 0x26));
        z80.setBC1(getWord(data, 0x28));
        z80.setDE1(getWord(data, 0x2a));
        z80.setHL1(getWord(data, 0x2c));

        asic.setSelectedInk(data[0x2e]);
        for (int i = 0; i < 0x11; i++) {
            asic.setInk(i, data[0x2f + i]);
        }

        asic.setModeAndROMEnable(memory, data[0x40]);
        memory.setRAMBank(data[0x41]);
        memory.setUpperROM(data[0x55]);

        crtc.setSelectedRegister(data[0x42]);
        for (int i = 0; i < 18; i++) {
            crtc.setRegister(i, data[0x43 + i]);
        }

        ppi.setControl(data[0x59] & 0xff | 0x80);
        ppi.setOutputValue(PPI8255.PORT_A, data[0x56] & 0xff);
        ppi.setOutputValue(PPI8255.PORT_B, data[0x57] & 0xff);
        int portC = data[0x58] & 0xff;
        ppi.setOutputValue(PPI8255.PORT_C, portC);

        psg.setBDIR_BC2_BC1(PSG_VALUES[portC >> 6], ppi.readOutput(PPI8255.PORT_A));

        psg.reset();
        psg.setSelectedRegister(data[0x5a]);
        for (int i = 0; i < 14; i++) {
            psg.setRegister(i, data[0x5b + i] & 0xff);
        }

        int memSize = (data[0x6b] & 0xff) * 1024;
        memSize = Math.min(memSize, 0x20000);
        byte[] mem = memory.getMemory();
        System.arraycopy(data, 0x100, mem, 0, memSize);

        int version = data[0x10] & 0xff;
        if (version >= 3 && data.length > 0x100 + memSize) {
            asic.loadASICState(data, 0x100 + memSize);
        }
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    @Override
    public Drive[] getActivityDrives() {
        return extensions.activityDrives(getFloppyDrives());
    }

    public void refreshStorageIndicators() {
        notifyDriveIndicatorsChanged();
    }

    @Override
    public Drive[] getFloppyDrives() {
        return isGX4000 ? null : floppies;
    }
}
