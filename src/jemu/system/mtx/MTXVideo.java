/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      PAL TMS9929A; interrupt output feeds CTC channel 0, not the Z80 directly.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.mtx;

import jemu.system.msx.TMS9918;
/** PAL TMS9929A; interrupt output feeds CTC channel 0, not the Z80 directly. */
final class MTXVideo extends TMS9918 {
    private final MTX owner;

    MTXVideo(MTX m) {
        super(null);
        owner = m;
    }

    protected void clearHostInterrupt() {
        owner.videoInterrupt(false);
    }

    protected void updateHostInterrupt() {
        owner.videoInterrupt(isInterruptRequested());
    }

    protected void frameComplete() {
        owner.videoInterrupt(isInterruptRequested());
        owner.vSync();
    }

    int borderColor() {
        return backdrop;
    }

    String text() {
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
