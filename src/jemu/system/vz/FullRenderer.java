/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      An improved 6847 emulation / VZ renderer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.vz;

import java.awt.*;

/**
 * An improved 6847 emulation / VZ renderer.
 *
 * <p>Fixes and Features: - VRAM address wrapping to prevent reading outside 0x7000-0x77FF - Proper
 * mode switch handling to avoid artifacts - Snow effect toggle (F10): disabled when snowMask = 0 -
 * Monochrome display toggle (F11): grayscale palette support - Logical AND in conditionals
 *
 * @author Richard Wilson
 */
public class FullRenderer extends SimpleRenderer {

    protected static final int BORDER = 16; // Must be divisible by 8
    protected static final int WIDTH = 256 + BORDER * 2;
    protected static final int HEIGHT = 192 + BORDER * 2;
    protected static final int CWIDTH = WIDTH / 8; // Width in chars
    protected static final int CBORDER = BORDER / 8; // Border in chars

    protected static final int XOFFSET = -8;
    protected static final int YOFFSET = -48;
    protected static final int XDISPEND = CBORDER + 32;
    protected static final int YDISPEND = BORDER + 192;
    protected static final int CYCLE_ADJUST = 206;

    // VRAM boundaries
    protected static final int VRAM_START = 0x7000;
    protected static final int VRAM_END = 0x7800; // exclusive
    protected static final int VRAM_MASK = 0x07FF; // 2KB wrap mask

    protected byte[] mem;
    protected int data;
    protected int y = YOFFSET;
    protected int x = XOFFSET;
    protected int cline = 24;
    protected int crow = 0;
    protected int offset = 0;
    protected int count = 0;
    protected int addr = VRAM_START;
    protected int lineStart = VRAM_START;
    protected int vertAdjust = YOFFSET;
    protected int usedBorder;
    protected int usedMask;
    protected int snowMask = 0x03;

    // Track the current mode to detect mode switches
    protected int currentMapMult = 96;

    /** Creates a new instance of FullRenderer */
    public FullRenderer(VZMemory memory) {
        super("Accurate VZ Renderer");
        mem = memory.getMemory();
    }

    /** Safely wrap a VRAM address to stay within 0x7000-0x77FF. */
    private int wrapVramAddr(int address) {
        return VRAM_START + ((address - VRAM_START) & VRAM_MASK);
    }

    // This is 1 for a VZ-300. FS stops one line earlier
    @Override
    public void setVerticalAdjustment(int value) {
        y = vertAdjust = YOFFSET + value;
    }

    @Override
    public void renderScreen(VZMemory memory) {
        offset = 0;
        x = XOFFSET;
        y = vertAdjust;
        addr = VRAM_START;
        lineStart = VRAM_START;
        crow = 0;
        cline = 24;
        count = CYCLE_ADJUST;
        currentMapMult = mapMult;
        display.updateImage(true);
    }

    @Override
    public void cycle() {
        if ((++count & 3) == 0) {
            if (y >= 0 && y < HEIGHT && x >= 0) {
                if (x < CWIDTH) {
                    if (y >= BORDER && y < YDISPEND && x >= CBORDER && x < XDISPEND) {
                        // Active display area - render character/graphics data
                        int ch = data * mapMult + crow;

                        // Bounds check on pixelMap to prevent array index out of bounds
                        if (ch >= 0 && ch + 8 <= pixelMap.length && offset + 8 <= pixels.length) {
                            System.arraycopy(pixelMap, ch, pixels, offset, 8);
                        } else {
                            // Fallback: fill with border color
                            for (int i = 0; i < 8 && offset + i < pixels.length; i++) {
                                pixels[offset + i] = usedBorder & usedMask;
                            }
                        }
                        offset += 8;
                        usedBorder = border;
                        usedMask = borderMask;

                        // Advance VRAM address with wrapping
                        addr = wrapVramAddr(addr + 1);
                    } else {
                        // Border area
                        if (offset + 8 <= pixels.length) {
                            for (int i = 0; i < 8; i++) {
                                pixels[offset++] = usedBorder & usedMask;
                            }
                        }
                    }
                }
            }
            if (count == VZ.CYCLES_PER_SCAN) {
                count = 0;
                x = XOFFSET;
                if (y++ >= BORDER) {
                    if ((cline -= mapMult) <= 0) {
                        cline = 24;
                        if ((crow += 8) == mapMult) {
                            crow = 0;
                            lineStart = wrapVramAddr(lineStart + 32);
                        }
                    }
                    addr = lineStart;
                }
                if (y >= BORDER && y < YDISPEND) {
                    usedMask = borderMask;
                }
            } else {
                x++;
            }

            // Read next data byte from VRAM with safe addressing
            data = mem[wrapVramAddr(addr)] & 0xFF;
        }
    }

    @Override
    public Dimension getDisplaySize() {
        return new Dimension(WIDTH, HEIGHT);
    }

    @Override
    public void setMapMult(int value) {
        if (mapMult != value) {
            int oldMapMult = mapMult;
            mapMult = value;

            // Reset character line tracking
            cline = 24;
            crow = 0;

            // On a mode switch during active display, reset line address
            // to prevent reading garbage from a stale offset
            if (y >= BORDER && y < YDISPEND) {
                // Recalculate lineStart based on current display line
                int displayLine = y - BORDER;

                if (value == 8) {
                    // Switching to graphics mode
                    // In graphics mode: each row = 32 bytes, 3 scanlines per row
                    int graphRow = displayLine / 3;
                    lineStart = wrapVramAddr(VRAM_START + graphRow * 32);
                    crow = 0;
                    cline = 24;
                } else {
                    // Switching to text mode
                    // In text mode: each row = 32 bytes, 12 scanlines per row (96/8)
                    int textRow = displayLine / 12;
                    int subLine = displayLine % 12;
                    lineStart = wrapVramAddr(VRAM_START + textRow * 32);
                    crow = subLine * 8;
                    cline = 24 - subLine * mapMult;
                    if (cline <= 0) {
                        cline = 24;
                        crow = 0;
                    }
                }

                addr = lineStart;
                usedMask = borderMask;
            }

            currentMapMult = value;
        }
    }

    /**
     * Toggle the snow effect (graphics artifacts).
     *
     * @param value true to enable snow, false to disable
     */
    public void setSnow(boolean value) {
        snowMask = value ? 0x03 : 0;
    }

    /**
     * Check if snow effect is enabled.
     *
     * @return true if snow is enabled
     */
    public boolean isSnow() {
        return snowMask != 0;
    }

    @Override
    public int setData(int value) {
        // When snowMask is 0, the condition is never true -> no artifacts
        if ((count & snowMask) == 3) {
            // Snow effect: only allow valid values (0-255)
            data = value & 0xFF;
            return data;
        }
        return value;
    }
}
