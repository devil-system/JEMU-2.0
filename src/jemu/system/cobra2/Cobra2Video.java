/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Generates emulated video output for Cobra.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cobra2;

import jemu.system.spectrum.Spectrum;
import jemu.system.spectrum.VideoULA;
/** 56 character clocks x 320 lines; a character clock is four CPU clocks. */
public final class Cobra2Video extends VideoULA {
    private final Cobra2 owner;
    private int h = 8, v, frameCounter;
    private boolean irq;

    public Cobra2Video(Spectrum machine) {
        super(machine);
        owner = (Cobra2) machine;
    }

    @Override
    public void reset() {
        super.reset();
        h = 8;
        v = 0;
        frameCounter = 0;
        irq = false;
    }

    public int getFrameCounter() {
        return frameCounter;
    }

    @Override
    public int readPort(int port) {
        return 255;
    }

    @Override
    public void cycle() {
        // Figure 22 places INT on V=255. The text's '191' is inconsistent
        // with that waveform and Figure 20's gate network.
        boolean nextIRQ = v == 255 && h >= 16 && h < 24;
        if (nextIRQ != irq) {
            irq = nextIRQ;
            owner.videoIRQ(irq);
        }
        int y = v < 192 ? v + 8 : v < 200 ? v + 8 : v >= 312 ? v - 312 : -1;
        int x = h == 31 ? 0 : h >= 32 ? (h - 32) * 8 + 8 : h == 8 ? 264 : -1;
        if (rendering && y >= 0 && x >= 0 && pixels != null) {
            int at = y * 272 + x;
            if (v < 192 && h >= 32) {
                int column = h - 32;
                int bitmap =
                        0x4000 | ((v & 0xc0) << 5) | ((v & 7) << 8) | ((v & 0x38) << 2) | column;
                int attribute = 0x5800 + (v >> 3) * 32 + column;
                Cobra2Memory m = owner.getMemory();
                int index = m.readPhysical(bitmap) | (m.readPhysical(attribute) << 8);
                System.arraycopy(maps[(frameCounter >> 2) & 1][index], 0, pixels, at, 8);
            } else for (int i = 0; i < 8; i++) pixels[at + i] = border;
        }
        if (++h == 64) {
            h = 8;
            if (++v == 320) {
                v = 0;
                frameCounter++;
                owner.videoFrame();
            }
        }
    }
}
