/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Clocked 6845, three independent colour planes and alternate green.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.lynx;

import java.util.Arrays;
import jemu.core.device.crtc.*;

/** Clocked 6845, three independent colour planes and alternate green. */
final class LynxVideo extends Basic6845 implements CRTCListener {
    static final int WIDTH = 576, HEIGHT = 528;
    private final Lynx owner;
    private final LynxMemory memory;
    private final boolean wide;
    final int[] pixels = new int[WIDTH * HEIGHT];
    private boolean interference;
    private int stableControl;

    LynxVideo(Lynx owner, LynxMemory memory, boolean wide) {
        this.owner = owner;
        this.memory = memory;
        this.wide = wide;
        setCRTCListener(this);
    }

    void setInterference(boolean value) {
        interference = value;
    }

    boolean isInterference() {
        return interference;
    }

    void controlChanged(int value) {
        if ((value & 32) == 0) stableControl = value;
    }

    public void reset() {
        super.reset();
        stableControl = 0;
        if (pixels != null) Arrays.fill(pixels, 0);
    }

    public void cycle() {
        super.cycle();
        if (!interference || !hDisp || !vDisp) return;
        int x = hCC, y = vCC * (reg[9] + 1) + ra;
        if (x >= reg[1] || y >= 256) return;
        renderByte(x, y, ma - hCC, ra, memory.control, (memory.control & 32) != 0);
    }

    private void renderByte(int x, int y, int rowMA, int raster, int control, boolean blank) {
        int at = ((rowMA << 2) + (raster << (wide ? 6 : 5)) + x) & (wide ? 16383 : 8191);
        int r = blank ? 0 : memory.plane(0, at, control),
                b = blank ? 0 : memory.plane(1, at, control),
                g = blank ? 0 : memory.plane(2, at, control),
                scale = wide ? 1 : 2,
                px = 32 + x * 8 * scale,
                py = 16 + y * 2;
        if (px < 32 || px + 8 * scale > WIDTH - 32 || py + 1 >= HEIGHT) return;
        int dest = py * WIDTH + px;
        for (int bit = 7; bit >= 0; bit--) {
            int rgb =
                    ((r >>> bit) & 1) * 0xff0000
                            | ((g >>> bit) & 1) * 0xff00
                            | ((b >>> bit) & 1) * 255;
            for (int n = 0; n < scale; n++) {
                pixels[dest] = rgb;
                pixels[dest + WIDTH] = rgb;
                dest++;
            }
        }
    }

    private void renderCleanFrame() {
        Arrays.fill(pixels, 0);
        int rasterHeight = (reg[9] & 31) + 1,
                rows = Math.min(256, reg[6] * rasterHeight),
                columns = Math.min(wide ? 64 : 32, reg[1]);
        for (int y = 0; y < rows; y++) {
            int rowMA = (getScreenMA() + (y / rasterHeight) * reg[1]) & 0x3fff;
            for (int x = 0; x < columns; x++)
                renderByte(x, y, rowMA, y % rasterHeight, stableControl, false);
        }
    }

    public void vSyncStart() {
        owner.videoInterrupt(true);
        if (!interference) renderCleanFrame();
        owner.vSync();
        Arrays.fill(pixels, 0);
    }

    public void vSyncEnd() {
        owner.videoInterrupt(false);
    }

    public void hSyncStart() {}

    public void hSyncEnd() {}

    public void hSync() {}

    public void vSync(boolean i) {}

    public void vDispStart() {}

    public void hDispStart() {}

    public void hDispEnd() {}

    public void cursor() {}
}
