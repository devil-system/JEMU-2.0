/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Turbo Spectrum, original EEPROM boot and 64K DRAM.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cobra2;

import java.util.Locale;
import jemu.core.cpu.Z80;
import jemu.core.device.Device;
import jemu.system.spectrum.Memory;
import jemu.system.spectrum.Spectrum;
import jemu.system.spectrum.VideoULA;

/** Turbo Spectrum, original EEPROM boot and 64K DRAM. */
public class Cobra2 extends Spectrum {
    public Cobra2(String name) {
        super(name);
        setBasePath("cobra2");
        romPath = "system/cobra2/roms/";
        ((Cobra2CPU) z80).setMemoryMap(getMemory());
    }

    @Override
    protected Z80 createCPU() {
        return new Cobra2CPU();
    }

    @Override
    protected Memory createMemory() {
        return new Cobra2Memory();
    }

    @Override
    protected VideoULA createVideo() {
        return new Cobra2Video(this);
    }

    @Override
    protected Device getOddPortDevice() {
        return this;
    }

    @Override
    protected byte[] loadSystemROM() {
        return getRom(romPath + "ts_boot.bin", 16384);
    }

    @Override
    public Cobra2Memory getMemory() {
        return (Cobra2Memory) memory;
    }

    @Override
    protected boolean isTapeROMLoadActive() {
        return getMemory().isSpectrumMode();
    }

    @Override
    public void reset() {
        getMemory().resetMapping();
        cycles = 0;
        soundUpdate = 0;
        soundByte = 0;
        super.reset();
    }

    @Override
    public int readPort(int port) {
        getMemory().input();
        return (port & 1) != 0 ? 255 : super.readPort(port);
    }

    @Override
    public void writePort(int port, int value) {
        if ((port & 1) == 0) {
            getMemory().output(value);
            super.writePort(port, value);
        }
    }

    void videoIRQ(boolean active) {
        if (active) z80.setInterrupt(1);
        else z80.clearInterrupt(1);
    }

    void videoFrame() {
        vSync();
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase(Locale.ROOT);
        boolean snapshot = lower.endsWith(".sna") || lower.endsWith(".z80");
        if (snapshot) getMemory().selectSpectrum(getRom(romPath + "ts_spectrum.bin", 16384));
        super.loadFileImpl(type, name);
        if (snapshot) getMemory().importSnapshotRAM();
    }
}
