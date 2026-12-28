/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TV standard of the Oric machine.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.oric;

/**
 * TV standard of the Oric machine. The Oric-1/Atmos was sold in PAL regions (50 Hz); NTSC support
 * is provided for completeness but is rarely used.
 */
public enum OricMachineType {
    PAL(312, 264, 240, 224, 50),
    NTSC(264, 240, 240, 224, 60);

    private final int totalLines;
    private final int totalLines60Hz;
    private final int visibleWidth;
    private final int visibleHeight;
    private final int framesPerSecond;

    OricMachineType(
            int totalLines,
            int totalLines60Hz,
            int visibleWidth,
            int visibleHeight,
            int framesPerSecond) {
        this.totalLines = totalLines;
        this.totalLines60Hz = totalLines60Hz;
        this.visibleWidth = visibleWidth;
        this.visibleHeight = visibleHeight;
        this.framesPerSecond = framesPerSecond;
    }

    /** Total scan lines of the TV field (312 for PAL, 264 for NTSC/PAL-60). */
    public int getTotalLines() {
        return totalLines;
    }

    public int getTotalLines60Hz() {
        return totalLines60Hz;
    }

    /** Wider visible picture, in "HCS10017 window" columns (40 x 6 = 240 px). */
    public int getVisibleWidth() {
        return visibleWidth;
    }

    /** Height of the visible picture in scan lines (224). */
    public int getVisibleHeight() {
        return visibleHeight;
    }

    public int getFramesPerSecond() {
        return framesPerSecond;
    }
}
