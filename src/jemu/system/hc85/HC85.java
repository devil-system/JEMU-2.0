/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      ICE Felix HC-85, standard 48K BASIC configuration (no disk expansion).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.hc85;

import jemu.core.device.Device;
import jemu.system.spectrum.Spectrum;

/**
 * ICE Felix HC-85, standard 48K BASIC configuration (no disk expansion). Shares the Spectrum CPU,
 * keyboard, video layout, beeper and tape support. Unlike the Spectrum, unassigned odd I/O reads do
 * not expose the video bus.
 */
public class HC85 extends Spectrum {
    public HC85(String name) {
        super(name);
        setBasePath("hc85");
        romPath = "system/hc85/roms/";
    }

    @Override
    protected Device getOddPortDevice() {
        return this;
    }

    @Override
    protected byte[] loadSystemROM() {
        return getRom(romPath + "HC85.ROM", 16384);
    }

    @Override
    public int readPort(int port) {
        return (port & 1) != 0 ? 0xff : super.readPort(port);
    }
}
