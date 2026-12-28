/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulation of the HCS10017 ULA used by the Oric-1 and Oric Atmos.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.oric;

import java.util.Arrays;
import jemu.core.device.Device;
import jemu.core.renderer.Renderer;

/**
 * Emulation of the HCS10017 ULA used by the Oric-1 and Oric Atmos.
 *
 * <p>The ULA is a television picture generator. On each 1 MHz machine cycle it outputs up to six
 * pixels of one character cell using the 25 kHz font clock. It renders both the standard 40x28 text
 * screen ($BB80) and the 240x200 hires screen ($A000), with the 8-colour Oric palette and the well
 * known control attributes (ink, paper, charset/semigraphics, HIRES/TEXT, double height, blink and
 * the flash mask).
 *
 * <p>The 240 x 224 active picture is drawn pixel-for-pixel into a 256 x 240 ARGB raster. The eight
 * pixels around it model the Oric's fixed black video border; no post-render scaling or resampling
 * is involved. The active-area logic is a faithful port of the reference JOric ULA, decoupled from
 * any platform pixel writer.
 */
public class OricUla extends Renderer {

    public static final int ACTIVE_WIDTH = 240;
    public static final int ACTIVE_HEIGHT = 224;
    public static final int BORDER_SIZE = 8;
    public static final int DISPLAY_WIDTH = ACTIVE_WIDTH + BORDER_SIZE * 2;
    public static final int DISPLAY_HEIGHT = ACTIVE_HEIGHT + BORDER_SIZE * 2;
    public static final int BORDER_COLOR = 0xFF000000;

    private static final int VERTICAL_BLANK_LINES = 9;
    private static final int HORIZONTAL_BLANK_CYCLES = 12;
    private static final int WINDOW_CYCLES = 40;
    private static final int WINDOW_LINES = 224;
    private static final int HIRES_LINES = 200;

    // 8-colour Oric palette as ARGB ints.
    private static final int[] PALETTE = {
        0xFF000000, // black
        0xFFFF0000, // red
        0xFF00FF00, // green
        0xFFFFFF00, // yellow
        0xFF0000FF, // blue
        0xFFFF00FF, // purple/magenta
        0xFF00FFFF, // cyan
        0xFFFFFFFF // white
    };

    private final int[] frame; // ARGB pixels of the visible picture (w*h)
    private final int width, height;
    private final int borderLeft, borderTop;

    private int[] mem; // raw Oric RAM (screen / char / hires areas)

    private int horizontalCounter;
    private int verticalCounter;
    private int pixelCounter;
    private int windowLine;
    private boolean palFreq;
    private int charline, ink, paper, totalLines;
    private boolean blink, doubleHeight;
    private int blinkMask, charsetBase, charset, charsetAddr;
    private boolean hiresMode, textMode;
    private int lineAddr, frameCount;
    private int paletteHigh;

    /** Set when a frame is complete; read by the owning computer. */
    private boolean frameComplete;

    public OricUla() {
        this(DISPLAY_WIDTH, DISPLAY_HEIGHT);
    }

    /**
     * Creates a ULA raster. Dimensions equal to the active area retain the legacy borderless form;
     * larger dimensions centre the active pixels and expose the surrounding fixed black border.
     */
    public OricUla(int width, int height) {
        super("HCS10017 ULA");
        if (width < ACTIVE_WIDTH || height < ACTIVE_HEIGHT) {
            throw new IllegalArgumentException(
                    "Oric ULA raster must contain 240x224 active pixels");
        }
        this.width = width;
        this.height = height;
        this.borderLeft = (width - ACTIVE_WIDTH) / 2;
        this.borderTop = (height - ACTIVE_HEIGHT) / 2;
        this.frame = new int[width * height];
        Arrays.fill(frame, BORDER_COLOR);
        newFrame();
    }

    public void setMemory(int[] mem) {
        this.mem = mem;
    }

    /** Read one byte straight from the raw Oric RAM (screen / char / hires areas). */
    private int readRam(int address) {
        if (mem == null || address < 0 || address >= mem.length) return 0;
        return mem[address] & 0xFF;
    }

    public int[] getFrame() {
        return frame;
    }

    /** Advances one machine cycle. Returns true when a photograph has completed. */
    public boolean emulateCycle() {
        frameComplete = false;

        if (verticalCounter >= VERTICAL_BLANK_LINES) {
            if (verticalCounter < (VERTICAL_BLANK_LINES + WINDOW_LINES)) {
                if (horizontalCounter >= HORIZONTAL_BLANK_CYCLES) {
                    if (horizontalCounter < (HORIZONTAL_BLANK_CYCLES + WINDOW_CYCLES)) {

                        int screenCode =
                                readRam(lineAddr + (horizontalCounter - HORIZONTAL_BLANK_CYCLES));
                        int cellData = screenCode;
                        if (textMode) {
                            cellData = readRam(charsetAddr + ((screenCode & 0x7F) << 3) + charline);
                        }

                        if ((screenCode & 0x60) == 0) {
                            // Control attribute byte.
                            cellData = 0;
                            switch (screenCode & 0x18) {
                                case 0x00:
                                    ink = PALETTE[screenCode & 7];
                                    break;
                                case 0x08:
                                    charset = screenCode & 1;
                                    charsetAddr = charsetBase + (charset << 10);
                                    doubleHeight = ((screenCode & 2) != 0);
                                    charline =
                                            (doubleHeight
                                                    ? ((windowLine & 15) >> 1)
                                                    : (windowLine & 7));
                                    blink = ((screenCode & 4) != 0);
                                    blinkMask = (blink && (frameCount & 16) != 0) ? 0 : 63;
                                    break;
                                case 0x10:
                                    paper = PALETTE[screenCode & 7];
                                    break;
                                case 0x18:
                                    palFreq = (screenCode & 2) != 0;
                                    totalLines = palFreq ? 312 : 264;
                                    hiresMode = (screenCode & 4) != 0;
                                    charsetBase = hiresMode ? 0x9800 : 0xB400;
                                    charsetAddr = charsetBase + (charset << 10);
                                    textMode = (!hiresMode || (windowLine >= HIRES_LINES));
                                    if (textMode) {
                                        lineAddr = 0xBB80 + (windowLine >> 3) * 40;
                                    } else {
                                        lineAddr = 0xA000 + windowLine * 40;
                                    }
                                    break;
                            }
                        } else {
                            cellData &= blinkMask;
                        }

                        // Ink/paper may be inverted by the DI attribute (bit 7).
                        int dotInk;
                        int dotPaper;
                        if ((screenCode & 0x80) != 0) {
                            dotInk = flipRgb(ink);
                            dotPaper = flipRgb(paper);
                        } else {
                            dotInk = ink;
                            dotPaper = paper;
                        }

                        int activeX = (horizontalCounter - HORIZONTAL_BLANK_CYCLES) * 6;
                        int output = (windowLine + borderTop) * width + borderLeft + activeX;
                        frame[output++] = ((cellData & 0x20) != 0) ? dotInk : dotPaper;
                        frame[output++] = ((cellData & 0x10) != 0) ? dotInk : dotPaper;
                        frame[output++] = ((cellData & 0x08) != 0) ? dotInk : dotPaper;
                        frame[output++] = ((cellData & 0x04) != 0) ? dotInk : dotPaper;
                        frame[output++] = ((cellData & 0x02) != 0) ? dotInk : dotPaper;
                        frame[output] = ((cellData & 0x01) != 0) ? dotInk : dotPaper;
                        pixelCounter += 6;
                    }
                }
            }
        }

        horizontalCounter++;
        if (horizontalCounter == 64) {
            horizontalCounter = 0;
            windowLine = ++verticalCounter - VERTICAL_BLANK_LINES;

            if (windowLine < WINDOW_LINES) {
                charline = (windowLine & 7);
                ink = PALETTE[7];
                paper = PALETTE[0];
                blink = false;
                blinkMask = 63;
                doubleHeight = false;
                charset = 0;
                charsetAddr = charsetBase;
                if (windowLine == HIRES_LINES) textMode = true;
                lineAddr =
                        textMode ? (0xBB80 + (windowLine >> 3) * 40) : (0xA000 + windowLine * 40);
            } else if (verticalCounter == totalLines) {
                newFrame();
                frameComplete = true;
            }
        }

        return frameComplete;
    }

    private int flipRgb(int color) {
        // Invert the RGB components, keep alpha opaque.
        return 0xFF000000 | (~color) & 0x00FFFFFF;
    }

    private void newFrame() {
        horizontalCounter = 0;
        verticalCounter = 0;
        pixelCounter = 0;
        windowLine = verticalCounter - VERTICAL_BLANK_LINES;
        charline = 0;
        ink = PALETTE[7];
        paper = PALETTE[0];
        totalLines = palFreq ? 312 : 264;
        blink = false;
        doubleHeight = false;
        blinkMask = 63;
        charsetBase = (hiresMode ? 0x9800 : 0xB400);
        charset = 0;
        charsetAddr = charsetBase;
        textMode = !hiresMode;
        lineAddr = textMode ? 0xBB80 : 0xA000;
        frameCount++;
    }

    public int getFrameCount() {
        return frameCount;
    }

    public int getDisplayWidth() {
        return width;
    }

    public int getDisplayHeight() {
        return height;
    }
}
