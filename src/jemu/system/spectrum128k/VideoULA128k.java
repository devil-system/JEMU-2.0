/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulate the Spectrum 128K Video ULA which provides pixel information to the
 *               monitor.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.spectrum128k;

import java.awt.*;
import jemu.core.renderer.*;

/**
 * Emulate the Spectrum 128K Video ULA which provides pixel information to the monitor. Standalone
 * version with dual screen bank support.
 *
 * <p>The Spectrum 128K display timing: - 228 T-states per line (57 x 4T cycles) - 311 lines per
 * frame (63 before display, 192 display, 56 after) - 70908 T-states per frame - Screen area:
 * 256x192 pixels = 32 columns x 24 character rows - Each column takes 1 cycle (4 T-states = 8
 * pixels) - Horizontal: 2 border + 32 screen + 2 border = 36 visible, + 21 blanking = 57 total
 *
 * <p>Spectrum screen memory layout: Pixel data: 0x0000-0x17FF (6144 bytes) Address bits: 010RRCCC
 * RRRSSSSS RR RRR = character row (0-23), CCC = pixel line within char (0-7), SSSSS = column (0-31)
 * Attribute data: 0x1800-0x1AFF (768 bytes) Address: 0x1800 + row*32 + col
 *
 * @author Richard Wilson
 */
public class VideoULA128k extends Renderer {

    protected static Dimension IMAGE_SIZE = new Dimension(256 + 16, 192 + 16);
    protected static final int NORMAL_MASK = 0xc0c0c0;
    protected static final int BRIGHT_MASK = 0xffffff;

    protected static int[] PALETTE = {
        0x000000, 0x0000c0, 0xc00000, 0xc000c0, 0x00c000, 0x00c0c0, 0xc0c000, 0xc0c0c0
    };

    protected static int[] PALETTE_BRIGHT = {
        0x000000, 0x0000ff, 0xff0000, 0xff00ff, 0x00ff00, 0x00ffff, 0xffff00, 0xffffff
    };

    // Number of 4T-cycles per line
    protected static final int CYCLES_PER_LINE = 57;
    // Total lines per frame (128K)
    protected static final int LINES_PER_FRAME = 311;
    // Number of lines before the display area
    protected static final int TOP_BORDER_LINES = 63;
    // Display lines
    protected static final int DISPLAY_LINES = 192;
    // Border columns on each side (in 4T cycles = 8 pixel units)
    protected static final int BORDER_COLS = 1;
    // Display columns
    protected static final int DISPLAY_COLS = 32;
    // Total visible columns: border + display + border
    protected static final int VISIBLE_COLS = BORDER_COLS + DISPLAY_COLS + BORDER_COLS;
    // Number of top border pixel rows to render
    protected static final int TOP_BORDER_RENDER = 8;
    // Number of bottom border pixel rows to render
    protected static final int BOTTOM_BORDER_RENDER = 8;

    protected ByteRenderer[] NO_REND = new ByteRenderer[VISIBLE_COLS];
    protected ByteRenderer[] BORDER_REND = new ByteRenderer[VISIBLE_COLS];
    protected ByteRenderer[] SCREEN_REND = new ByteRenderer[VISIBLE_COLS];

    // Lookup table: [flash_state][attr<<8 | pixelbyte] -> 8 pixel colours
    protected int[][][] maps = new int[2][65536][8];

    protected Spectrum128k spectrum;
    protected Memory128k memory;
    protected byte[] mem; // Current screen bank memory
    protected int screenBank = 5; // Default screen bank (5 or 7)
    protected int col = 0; // Current column within line (0..CYCLES_PER_LINE-1)
    protected int visCol = 0; // Visible column counter for rendering
    protected int[][] map = maps[0];
    protected int pixelAddr = 0; // Current pixel address within screen bank
    protected int attrAddr = 0; // Current attribute address within screen bank
    protected int offset = 0; // Offset into pixels[] array
    protected int line = 0; // Current line (0 = top of frame)
    protected int border = 0; // Border colour
    protected ByteRenderer[] rend; // Renderers for current line
    protected boolean rendering;
    protected int flashCounter = 0; // Counter for flash timing
    protected boolean flashState = false; // Current flash state

    // Pre-computed screen address table for each display line (0-191)
    protected int[] linePixelAddr = new int[192];
    protected int[] lineAttrAddr = new int[192];

    /** Creates a new instance of VideoULA128k */
    public VideoULA128k(Spectrum128k spectrum) {
        super("ZX Spectrum 128K Video ULA");
        this.spectrum = spectrum;

        ByteRenderer nothing = new ByteRenderer();
        ByteRenderer borderRend = new BorderRenderer();
        ByteRenderer display = new DisplayRenderer();

        for (int c = 0; c < VISIBLE_COLS; c++) {
            NO_REND[c] = nothing;
            BORDER_REND[c] = borderRend;
            SCREEN_REND[c] =
                    (c >= BORDER_COLS && c < BORDER_COLS + DISPLAY_COLS) ? display : borderRend;
        }

        // Build pixel lookup tables for both flash states
        for (int attrVal = 0; attrVal < 256; attrVal++) {
            boolean bright = (attrVal & 0x40) != 0;
            int[] pal = bright ? PALETTE_BRIGHT : PALETTE;
            int fg = pal[attrVal & 0x07];
            int bg = pal[(attrVal & 0x38) >> 3];
            boolean flash = (attrVal & 0x80) != 0;

            for (int val = 0; val < 256; val++) {
                int index = (attrVal << 8) | val;
                for (int pix = 0; pix < 8; pix++) {
                    boolean set = (val & (0x80 >> pix)) != 0;
                    // Normal state
                    maps[0][index][pix] = set ? fg : bg;
                    // Flash state: invert fg/bg only if flash bit set
                    if (flash) {
                        maps[1][index][pix] = set ? bg : fg;
                    } else {
                        maps[1][index][pix] = set ? fg : bg;
                    }
                }
            }
        }

        // Pre-compute screen addresses for each display line
        buildAddressTables();

        reset();
    }

    /**
     * Pre-compute the pixel and attribute addresses for each of the 192 display lines.
     *
     * <p>Spectrum pixel address format: Bits: 010 RR CCC RRR SSSSS Where: RR RRR = 5-bit character
     * row (0-23), but split as top2 and bottom3 CCC = pixel line within character (0-7) SSSSS =
     * column (0-31) Base address for column 0: 010 RR CCC RRR 00000
     *
     * <p>Which simplifies to: line = charRow * 8 + pixelLine charRow = line / 8 (0-23) pixelLine =
     * line % 8 (0-7) top2 = (charRow >> 3) & 0x03 bottom3 = charRow & 0x07 addr = (top2 << 11) |
     * (pixelLine << 8) | (bottom3 << 5)
     *
     * <p>Attribute address: 0x1800 + charRow * 32
     */
    protected void buildAddressTables() {
        for (int y = 0; y < 192; y++) {
            int charRow = y >> 3; // 0-23
            int pixelLine = y & 0x07; // 0-7
            int top2 = (charRow >> 3) & 0x03;
            int bottom3 = charRow & 0x07;

            linePixelAddr[y] = (top2 << 11) | (pixelLine << 8) | (bottom3 << 5);
            lineAttrAddr[y] = 0x1800 + (charRow << 5);
        }
    }

    public void reset() {
        line = 0;
        col = 0;
        visCol = 0;
        pixelAddr = 0;
        attrAddr = 0;
        offset = 0;
        rend = NO_REND;
        flashCounter = 0;
        flashState = false;
        map = maps[0];
    }

    public void setBorder(int value) {
        border = PALETTE[value & 0x07];
    }

    public void setRendering(boolean value) {
        rendering = value;
    }

    public Dimension getDisplaySize(boolean large) {
        return IMAGE_SIZE;
    }

    /** Set memory controller */
    public void setMemory(Memory128k memory) {
        this.memory = memory;
        updateScreenMemory();
    }

    /** Set which RAM bank to use for screen display (5 or 7) */
    public void setScreenBank(int bank) {
        screenBank = (bank == 7) ? 7 : 5;
        updateScreenMemory();
    }

    /** Update the screen memory pointer to current bank */
    protected void updateScreenMemory() {
        if (memory != null) {
            mem = memory.getScreenBank(screenBank);
        }
    }

    public int readByte(int addr) {
        return memory.readByte(addr);
    }

    public int writeByte(int addr, int value) {
        return memory.writeByte(addr, value);
    }

    /** Called every 4 T-states. Handles display generation and frame timing. */
    public void cycle() {
        // Determine if we're in a visible portion and render
        if (rendering) {
            int displayLine = line - TOP_BORDER_LINES;

            // Top border
            if (displayLine >= -TOP_BORDER_RENDER && displayLine < 0) {
                if (col >= getHBorderStart() && visCol < VISIBLE_COLS) {
                    rend = BORDER_REND;
                    rend[visCol].render();
                    visCol++;
                }
            }
            // Display area
            else if (displayLine >= 0 && displayLine < DISPLAY_LINES) {
                if (col >= getHBorderStart() && visCol < VISIBLE_COLS) {
                    rend = SCREEN_REND;
                    rend[visCol].render();
                    visCol++;
                }
            }
            // Bottom border
            else if (displayLine >= DISPLAY_LINES
                    && displayLine < DISPLAY_LINES + BOTTOM_BORDER_RENDER) {
                if (col >= getHBorderStart() && visCol < VISIBLE_COLS) {
                    rend = BORDER_REND;
                    rend[visCol].render();
                    visCol++;
                }
            }
        }

        // Advance column
        if (++col >= CYCLES_PER_LINE) {
            col = 0;
            visCol = 0;

            // Advance line
            if (++line >= LINES_PER_FRAME) {
                line = 0;
                offset = 0;

                // Flash timing - toggle every 16 frames
                if (++flashCounter >= 16) {
                    flashCounter = 0;
                    flashState = !flashState;
                    map = maps[flashState ? 1 : 0];
                }
            }

            // Set up addresses for new display line
            int displayLine = line - TOP_BORDER_LINES;
            if (displayLine >= 0 && displayLine < DISPLAY_LINES) {
                pixelAddr = linePixelAddr[displayLine];
                attrAddr = lineAttrAddr[displayLine];
            }

            // VSync interrupt
            if (line == TOP_BORDER_LINES + DISPLAY_LINES + BOTTOM_BORDER_RENDER) {
                // VSync start
                spectrum.vSync();
                spectrum.z80.setInterrupt(1);
            } else if (line == TOP_BORDER_LINES + DISPLAY_LINES + BOTTOM_BORDER_RENDER + 2) {
                // VSync end
                spectrum.z80.clearInterrupt(1);
            }
        }
    }

    /**
     * Get the horizontal position where visible area starts (in 4T cycles). This determines when we
     * start rendering visible pixels.
     */
    protected int getHBorderStart() {
        // Start rendering after horizontal blanking
        // 57 cycles total, 34 visible, so 23 cycles blanking
        return CYCLES_PER_LINE - VISIBLE_COLS;
    }

    /**
     * Read port - floating bus emulation. Returns the byte currently being read from screen memory,
     * or 0xFF if not in active display area.
     */
    public int readPort(int port) {
        if (mem == null) return 0xff;

        int displayLine = line - TOP_BORDER_LINES;
        int displayCol = visCol - BORDER_COLS;

        // Only return screen data during active display fetch
        if (displayLine >= 0
                && displayLine < DISPLAY_LINES
                && displayCol >= 0
                && displayCol < DISPLAY_COLS) {
            int pa = linePixelAddr[displayLine] + displayCol;
            if (pa >= 0 && pa < mem.length) {
                return mem[pa] & 0xff;
            }
        }
        return 0xff;
    }

    protected class ByteRenderer {
        public void render() {}
    }

    protected class BorderRenderer extends ByteRenderer {
        @Override
        public void render() {
            if (offset + 8 <= pixels.length) {
                for (int i = 0; i < 8; i++) pixels[offset++] = border;
            }
        }
    }

    protected class DisplayRenderer extends ByteRenderer {
        @Override
        public void render() {
            if (mem == null || offset + 8 > pixels.length) return;

            int displayLine = line - TOP_BORDER_LINES;
            if (displayLine < 0 || displayLine >= DISPLAY_LINES) return;

            int screenCol = visCol - BORDER_COLS;
            if (screenCol < 0 || screenCol >= DISPLAY_COLS) return;

            int pa = linePixelAddr[displayLine] + screenCol;
            int aa = lineAttrAddr[displayLine] + screenCol;

            // Bounds check on screen memory
            if (pa < 0 || pa >= 6144 || aa < 0x1800 || aa >= 0x1B00) return;
            if (pa >= mem.length || aa >= mem.length) return;

            int pixelByte = mem[pa] & 0xff;
            int attrByte = mem[aa] & 0xff;
            int disp = (attrByte << 8) | pixelByte;

            System.arraycopy(map[disp], 0, pixels, offset, 8);
            offset += 8;
        }
    }
}
