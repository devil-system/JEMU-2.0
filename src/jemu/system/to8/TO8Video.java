/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Renders Thomson TO8/TO8D graphics, display modes and borders.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.to8;

import java.awt.Dimension;
import jemu.core.renderer.Renderer;
import jemu.ui.Display;

/**
 * Thomson TO8/TO8D Video Gate Array
 *
 * <p>Half Size: 384x270 (320x200 content + border) Full Size: 768x270 (640x200 content + border) -
 * NO vertical doubling!
 *
 * <p>Mode 0x2A (80 columns) = native 640x200 Other modes = 320x200 logical, doubled to 640 in full
 * mode
 */
public class TO8Video extends Renderer {

    // Display dimensions including border
    protected static final int HALF_DISPLAY_WIDTH = 384;
    protected static final int FULL_DISPLAY_WIDTH = 768;
    protected static final int DISPLAY_HEIGHT = 272;
    protected static final Dimension HALF_DISPLAY_SIZE =
            new Dimension(HALF_DISPLAY_WIDTH, DISPLAY_HEIGHT);
    protected static final Dimension FULL_DISPLAY_SIZE =
            new Dimension(FULL_DISPLAY_WIDTH, DISPLAY_HEIGHT);

    // Content dimensions
    protected static final int CONTENT_HEIGHT = 200;

    // Border sizes for half mode
    protected static final int HALF_BORDER_LEFT = 32;
    protected static final int HALF_BORDER_RIGHT = 32;
    protected static final int BORDER_TOP = 35;
    protected static final int BORDER_BOTTOM = 35;

    protected TO8 to8;
    protected int mode = 0;
    protected int borderColor = 0;
    protected int[] palette = new int[16];
    protected int[] borderc = new int[CONTENT_HEIGHT];
    protected boolean rendering = true;
    protected boolean halfSize = true;

    protected int offset = 0;

    // Current display parameters
    protected int displayWidth;
    protected int borderLeft;
    protected int borderRight;

    protected static final int[] GAMMA = {
        0x00, 0x65, 0x81, 0x95, 0xa5, 0xb2, 0xba, 0xc6,
        0xce, 0xd6, 0xde, 0xe6, 0xee, 0xf6, 0xfa, 0xff
    };

    protected static final int[] MATRIX = {0x80, 0x40, 0x20, 0x10, 0x08, 0x04, 0x02, 0x01};

    public TO8Video(TO8 to8) {
        super("TO8 Video");
        this.to8 = to8;
        resetPalette();
        updateDisplayParams();
    }

    protected void updateDisplayParams() {
        if (halfSize) {
            displayWidth = HALF_DISPLAY_WIDTH;
            borderLeft = HALF_BORDER_LEFT;
            borderRight = HALF_BORDER_RIGHT;
        } else {
            displayWidth = FULL_DISPLAY_WIDTH;
            borderLeft = HALF_BORDER_LEFT * 2;
            borderRight = HALF_BORDER_RIGHT * 2;
        }
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        System.out.println(
                "TO8Video.setDisplay: pixels="
                        + (pixels != null ? pixels.length : "null")
                        + " halfSize="
                        + halfSize
                        + " expected="
                        + (displayWidth * DISPLAY_HEIGHT));
    }

    public void setRendering(boolean value) {
        this.rendering = value;
    }

    public void setHalfSize(boolean value) {
        if (this.halfSize != value) {
            this.halfSize = value;
            updateDisplayParams();
        }
    }

    public boolean isHalfSize() {
        return halfSize;
    }

    public Dimension getDisplaySize(boolean large) {
        return large ? FULL_DISPLAY_SIZE : HALF_DISPLAY_SIZE;
    }

    @Override
    public void reset() {
        this.setGraphicMode(0);
        this.resetPalette();
    }

    public void resetPalette() {
        for (int i = 0; i < 16; i++) {
            palette[i] = 0xFF000000;
        }
        palette[0] = 0xFF000000;
        palette[1] = 0xFFFFFFFF;

        for (int i = 0; i < CONTENT_HEIGHT; i++) {
            borderc[i] = palette[0];
        }
    }

    public void setColor(int index, int value) {
        int r = GAMMA[value & 0x0F];
        int g = GAMMA[(value >> 4) & 0x0F];
        int b = GAMMA[(value >> 8) & 0x0F];
        palette[index & 0x0F] = 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    public void setColor(int index, int r, int g, int b) {
        palette[index & 0x0F] =
                0xFF000000 | (GAMMA[r & 0x0F] << 16) | (GAMMA[g & 0x0F] << 8) | GAMMA[b & 0x0F];
    }

    public void updatePalette(int index) {
        if (to8.memory != null) {
            int val = to8.memory.getPaletteColor(index);
            setColor(index, val);
        }
    }

    public void updateAllPalette() {
        for (int i = 0; i < 16; i++) {
            updatePalette(i);
        }
    }

    public void setGraphicMode(int mode) {
        this.mode = mode;
    }

    public void setBorder(int color) {
        this.borderColor = color & 0x0F;
    }

    public int getMode() {
        return mode;
    }

    public int getBorder() {
        return borderColor;
    }

    public int[] getPalette() {
        return palette;
    }

    public void startFrame() {
        offset = 0;
    }

    /**
     * Render a content line (0-199) - called from emulator This will also render associated border
     * areas
     */
    public void doLine(int contentLine) {
        if (!rendering || pixels == null || to8.memory == null) {
            return;
        }

        if (contentLine < 0 || contentLine >= CONTENT_HEIGHT) {
            return;
        }

        // Calculate display line (content starts after top border)
        int displayLine = BORDER_TOP + contentLine;

        // Bounds check
        if (displayLine >= DISPLAY_HEIGHT) {
            return;
        }

        offset = displayLine * displayWidth;

        // Bounds check for pixel array
        if (offset + displayWidth > pixels.length) {
            System.err.println(
                    "TO8Video.doLine: offset out of bounds! offset="
                            + offset
                            + " displayWidth="
                            + displayWidth
                            + " pixels.length="
                            + pixels.length);
            return;
        }

        // Store border color for this line
        borderc[contentLine] = palette[borderColor];
        int lineBorder = borderc[contentLine];

        // Left border
        for (int i = 0; i < borderLeft; i++) {
            pixels[offset++] = lineBorder;
        }

        // Render content (40 columns)
        int j = contentLine * 40;
        for (int xx = 0; xx < 40; xx++) {
            int col = to8.memory.readColor(j);
            int pt = to8.memory.readPoint(j);

            if (halfSize) {
                renderColumnHalf(pt, col);
            } else {
                renderColumnFull(pt, col);
            }
            j++;
        }

        // Right border
        for (int i = 0; i < borderRight; i++) {
            pixels[offset++] = lineBorder;
        }

        // On first content line, also render top border
        if (contentLine == 0) {
            renderTopBorder();
        }

        // On last content line, also render bottom border
        if (contentLine == CONTENT_HEIGHT - 1) {
            renderBottomBorder();
        }
    }

    /** Render top border (lines 0 to BORDER_TOP-1) */
    protected void renderTopBorder() {
        int borderPix = palette[borderColor];
        for (int line = 0; line < BORDER_TOP; line++) {
            int lineOffset = line * displayWidth;
            for (int x = 0; x < displayWidth; x++) {
                pixels[lineOffset + x] = borderPix;
            }
        }
    }

    /** Render bottom border (lines BORDER_TOP+CONTENT_HEIGHT to DISPLAY_HEIGHT-1) */
    protected void renderBottomBorder() {
        int borderPix = palette[borderColor];
        int startLine = BORDER_TOP + CONTENT_HEIGHT;
        for (int line = startLine; line < DISPLAY_HEIGHT; line++) {
            int lineOffset = line * displayWidth;
            if (lineOffset + displayWidth <= pixels.length) {
                for (int x = 0; x < displayWidth; x++) {
                    pixels[lineOffset + x] = borderPix;
                }
            }
        }
    }

    /**
     * Alternative entry point using scanline numbers Maps scanline to content line and calls doLine
     */
    public void renderLine(int scanLine) {
        // Map scanline 0-199 directly to content line
        // Or if using frame scanlines, adjust accordingly
        if (scanLine >= 0 && scanLine < CONTENT_HEIGHT) {
            doLine(scanLine);
        }
    }

    /** Render complete frame (for debugging or non-scanline rendering) */
    public void renderFrame() {
        if (!rendering || pixels == null || to8.memory == null) {
            return;
        }

        // Render all content lines (this will also handle borders)
        for (int y = 0; y < CONTENT_HEIGHT; y++) {
            doLine(y);
        }
    }

    // ========================================================================
    // Half-size column renderers (8 pixels per column = 320 total)
    // ========================================================================

    protected void renderColumnHalf(int pt, int col) {
        switch (mode) {
            case 0x21:
                renderMode21Half(pt, col);
                break;
            case 0x7B:
                renderMode7BHalf(pt, col);
                break;
            case 0x24:
                renderMode24Half(pt);
                break;
            case 0x25:
                renderMode25Half(col);
                break;
            case 0x26:
                renderMode26Half(pt, col);
                break;
            case 0x2A:
                renderMode2AHalf(pt, col);
                break;
            case 0x3F:
                renderMode3FHalf(pt, col);
                break;
            case 0x41:
                renderMode41Half(pt, col);
                break;
            default:
                renderModeTO7Half(pt, col);
                break;
        }
    }

    protected void renderMode21Half(int pt, int col) {
        pt <<= 1;
        for (int i = 0; i < 8; i++) {
            pixels[offset++] = palette[((pt >> (7 - i)) & 2) | ((col >> (7 - i)) & 1)];
        }
    }

    protected void renderMode7BHalf(int pt, int col) {
        int c;
        c = palette[(pt >> 4) & 0x0F];
        pixels[offset++] = c;
        pixels[offset++] = c;
        c = palette[pt & 0x0F];
        pixels[offset++] = c;
        pixels[offset++] = c;
        c = palette[(col >> 4) & 0x0F];
        pixels[offset++] = c;
        pixels[offset++] = c;
        c = palette[col & 0x0F];
        pixels[offset++] = c;
        pixels[offset++] = c;
    }

    protected void renderMode24Half(int pt) {
        for (int i = 0; i < 8; i++) {
            pixels[offset++] = palette[((0x80 >> i) & pt) != 0 ? 1 : 0];
        }
    }

    protected void renderMode25Half(int col) {
        for (int i = 0; i < 8; i++) {
            pixels[offset++] = palette[((0x80 >> i) & col) != 0 ? 1 : 0];
        }
    }

    protected void renderMode26Half(int pt, int col) {
        for (int i = 0; i < 8; i++) {
            int color = (((0x80 >> i) & pt) != 0) ? 1 : (((0x80 >> i) & col) != 0) ? 2 : 0;
            pixels[offset++] = palette[color];
        }
    }

    protected void renderMode2AHalf(int pt, int col) {
        pixels[offset++] = palette[(pt >> 7) & 1];
        pixels[offset++] = palette[(pt >> 5) & 1];
        pixels[offset++] = palette[(pt >> 3) & 1];
        pixels[offset++] = palette[(pt >> 1) & 1];
        pixels[offset++] = palette[(col >> 7) & 1];
        pixels[offset++] = palette[(col >> 5) & 1];
        pixels[offset++] = palette[(col >> 3) & 1];
        pixels[offset++] = palette[(col >> 1) & 1];
    }

    protected void renderMode3FHalf(int pt, int col) {
        for (int i = 0; i < 4; i++) {
            int color =
                    (((0x80 >> i) & pt) != 0)
                            ? 1
                            : (((0x08 >> i) & pt) != 0)
                                    ? 2
                                    : (((0x80 >> i) & col) != 0)
                                            ? 3
                                            : (((0x08 >> i) & col) != 0) ? 4 : 0;
            int c = palette[color];
            pixels[offset++] = c;
            pixels[offset++] = c;
        }
    }

    protected void renderMode41Half(int pt, int col) {
        for (int i = 0; i < 4; i++) {
            pixels[offset++] = palette[(pt >> (6 - (i << 1))) & 3];
        }
        for (int i = 0; i < 4; i++) {
            pixels[offset++] = palette[(col >> (6 - (i << 1))) & 3];
        }
    }

    protected void renderModeTO7Half(int pt, int col) {
        int c2 = ((col >> 3) & 7) | (((~col) & 0x40) >> 3);
        int c1 = (col & 7) | (((~col) & 0x80) >> 4);
        int cc1 = palette[c1];
        int cc2 = palette[c2];
        for (int i = 0; i < 8; i++) {
            pixels[offset++] = ((MATRIX[i] & pt) != 0) ? cc2 : cc1;
        }
    }

    // ========================================================================
    // Full-size column renderers (16 pixels per column = 640 total)
    // ========================================================================

    protected void renderColumnFull(int pt, int col) {
        switch (mode) {
            case 0x21:
                renderMode21Full(pt, col);
                break;
            case 0x7B:
                renderMode7BFull(pt, col);
                break;
            case 0x24:
                renderMode24Full(pt);
                break;
            case 0x25:
                renderMode25Full(col);
                break;
            case 0x26:
                renderMode26Full(pt, col);
                break;
            case 0x2A:
                renderMode2AFull(pt, col);
                break;
            case 0x3F:
                renderMode3FFull(pt, col);
                break;
            case 0x41:
                renderMode41Full(pt, col);
                break;
            default:
                renderModeTO7Full(pt, col);
                break;
        }
    }

    protected void renderMode21Full(int pt, int col) {
        pt <<= 1;
        for (int i = 0; i < 8; i++) {
            int c = palette[((pt >> (7 - i)) & 2) | ((col >> (7 - i)) & 1)];
            pixels[offset++] = c;
            pixels[offset++] = c;
        }
    }

    protected void renderMode7BFull(int pt, int col) {
        int c;
        c = palette[(pt >> 4) & 0x0F];
        pixels[offset++] = c;
        pixels[offset++] = c;
        pixels[offset++] = c;
        pixels[offset++] = c;
        c = palette[pt & 0x0F];
        pixels[offset++] = c;
        pixels[offset++] = c;
        pixels[offset++] = c;
        pixels[offset++] = c;
        c = palette[(col >> 4) & 0x0F];
        pixels[offset++] = c;
        pixels[offset++] = c;
        pixels[offset++] = c;
        pixels[offset++] = c;
        c = palette[col & 0x0F];
        pixels[offset++] = c;
        pixels[offset++] = c;
        pixels[offset++] = c;
        pixels[offset++] = c;
    }

    protected void renderMode24Full(int pt) {
        for (int i = 0; i < 8; i++) {
            int c = palette[((0x80 >> i) & pt) != 0 ? 1 : 0];
            pixels[offset++] = c;
            pixels[offset++] = c;
        }
    }

    protected void renderMode25Full(int col) {
        for (int i = 0; i < 8; i++) {
            int c = palette[((0x80 >> i) & col) != 0 ? 1 : 0];
            pixels[offset++] = c;
            pixels[offset++] = c;
        }
    }

    protected void renderMode26Full(int pt, int col) {
        for (int i = 0; i < 8; i++) {
            int color = (((0x80 >> i) & pt) != 0) ? 1 : (((0x80 >> i) & col) != 0) ? 2 : 0;
            int c = palette[color];
            pixels[offset++] = c;
            pixels[offset++] = c;
        }
    }

    protected void renderMode2AFull(int pt, int col) {
        pixels[offset++] = palette[(pt >> 7) & 1];
        pixels[offset++] = palette[(pt >> 6) & 1];
        pixels[offset++] = palette[(pt >> 5) & 1];
        pixels[offset++] = palette[(pt >> 4) & 1];
        pixels[offset++] = palette[(pt >> 3) & 1];
        pixels[offset++] = palette[(pt >> 2) & 1];
        pixels[offset++] = palette[(pt >> 1) & 1];
        pixels[offset++] = palette[pt & 1];
        pixels[offset++] = palette[(col >> 7) & 1];
        pixels[offset++] = palette[(col >> 6) & 1];
        pixels[offset++] = palette[(col >> 5) & 1];
        pixels[offset++] = palette[(col >> 4) & 1];
        pixels[offset++] = palette[(col >> 3) & 1];
        pixels[offset++] = palette[(col >> 2) & 1];
        pixels[offset++] = palette[(col >> 1) & 1];
        pixels[offset++] = palette[col & 1];
    }

    protected void renderMode3FFull(int pt, int col) {
        for (int i = 0; i < 4; i++) {
            int color =
                    (((0x80 >> i) & pt) != 0)
                            ? 1
                            : (((0x08 >> i) & pt) != 0)
                                    ? 2
                                    : (((0x80 >> i) & col) != 0)
                                            ? 3
                                            : (((0x08 >> i) & col) != 0) ? 4 : 0;
            int c = palette[color];
            pixels[offset++] = c;
            pixels[offset++] = c;
            pixels[offset++] = c;
            pixels[offset++] = c;
        }
    }

    protected void renderMode41Full(int pt, int col) {
        for (int i = 0; i < 4; i++) {
            int c = palette[(pt >> (6 - (i << 1))) & 3];
            pixels[offset++] = c;
            pixels[offset++] = c;
        }
        for (int i = 0; i < 4; i++) {
            int c = palette[(col >> (6 - (i << 1))) & 3];
            pixels[offset++] = c;
            pixels[offset++] = c;
        }
    }

    protected void renderModeTO7Full(int pt, int col) {
        int c2 = ((col >> 3) & 7) | (((~col) & 0x40) >> 3);
        int c1 = (col & 7) | (((~col) & 0x80) >> 4);
        int cc1 = palette[c1];
        int cc2 = palette[c2];
        for (int i = 0; i < 8; i++) {
            int c = ((MATRIX[i] & pt) != 0) ? cc2 : cc1;
            pixels[offset++] = c;
            pixels[offset++] = c;
        }
    }

    public int getBorderColor(int line) {
        if (line >= 0 && line < CONTENT_HEIGHT) {
            return borderc[line];
        }
        return palette[borderColor];
    }
}
