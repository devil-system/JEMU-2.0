/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      PAL TMS9129 shares the TMS9918A register/rendering model.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.einstein;

import jemu.system.msx.TMS9918;
/** PAL TMS9129 shares the TMS9918A register/rendering model. No CPU VDP IRQ on TC01. */
public final class EinsteinVideo extends TMS9918 {
    private final Einstein owner;

    public EinsteinVideo(Einstein machine) {
        super(null);
        owner = machine;
    }

    protected void frameComplete() {
        owner.vSync();
    }

    public int borderColor() {
        return backdrop;
    }

    public byte[] getVRAM() {
        return vram;
    }

    public int getVDPRegister(int r) {
        return regs[r & 7];
    }

    public String getScreenText() {
        if (screenMode >= 2) return "[bitmap graphics mode]";
        StringBuilder s = new StringBuilder();
        int cols = screenMode == 1 ? 40 : 32;
        for (int y = 0; y < 24; y++) {
            for (int x = 0; x < cols; x++) {
                int c = vram[(nameTableBase + y * cols + x) & 16383] & 255;
                s.append(c >= 32 && c < 127 ? (char) c : ' ');
            }
            s.append('\n');
        }
        return s.toString();
    }
}
