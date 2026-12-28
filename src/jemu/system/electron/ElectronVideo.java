/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Electron ULA video renderer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.electron;

import java.awt.Dimension;
import java.util.Arrays;
import jemu.core.renderer.Renderer;

/**
 * Electron ULA video renderer. Timing is driven by ElectronULA at the 16 MHz ULA clock (eight pixel
 * clocks per nominal 2 MHz CPU cycle).
 */
public final class ElectronVideo extends Renderer {

    public static final int WIDTH = 640;
    public static final int HEIGHT = 256;
    /** Visible Electron raster including a modest CRT border. */
    public static final int BORDER_LEFT = 64;

    public static final int BORDER_RIGHT = 64;
    public static final int BORDER_TOP = 8;
    public static final int BORDER_BOTTOM = 8;
    public static final int OUTPUT_WIDTH = WIDTH + BORDER_LEFT + BORDER_RIGHT;
    public static final int OUTPUT_HEIGHT = HEIGHT + BORDER_TOP + BORDER_BOTTOM;
    public static final int H_TOTAL = 1024;
    public static final int V_TOTAL = 312;

    private static final int[] INKS = {
        0x000000, 0xff0000, 0x00ff00, 0xffff00,
        0x0000ff, 0xff00ff, 0x00ffff, 0xffffff
    };

    private final ElectronMemory memory;
    private ElectronULA ula;
    private boolean rendering = true;
    private final int[] palette = new int[16];
    private final int[] paletteCodes = new int[16];
    private boolean palettePending;
    private static final int PALETTE_LATCH_LINES = 16;

    public ElectronVideo(ElectronMemory memory) {
        super("Acorn Electron ULA Video");
        this.memory = memory;
        reset();
    }

    public void connect(ElectronULA ula) {
        this.ula = ula;
    }

    public void reset() {
        for (int i = 0; i < palette.length; i++) {
            paletteCodes[i] = i & 7;
            palette[i] = INKS[paletteCodes[i]];
        }
        palettePending = false;
        if (pixels != null) {
            Arrays.fill(pixels, palette[0]);
        }
    }

    @Override
    public void setDisplay(jemu.ui.Display display) {
        super.setDisplay(display);
        if (pixels != null) {
            Arrays.fill(pixels, palette[0]);
        }
        fillBorder();
    }

    public void setRendering(boolean value) {
        rendering = value;
    }

    public boolean isRendering() {
        return rendering;
    }

    /**
     * Apply one of the Electron's bit-plane palette writes. The eight ULA addresses do not each
     * select a complete colour: even addresses carry the blue plane and odd addresses carry the
     * red/green planes. This is the arrangement used by ElectronFpga and by the original ULA.
     */
    public void setPalette(int register, int value) {
        setPalette(register, value, ula == null ? -1 : ula.getRasterV());
    }

    /** Apply a ULA palette bus write at its raster position. */
    void setPalette(int register, int value, int rasterV) {
        register &= 7;
        value &= 0xff;
        int group = (register >> 1) & 3;
        int[] colours = {
            group == 0 ? 0 : group == 1 ? 4 : group == 2 ? 5 : 1,
            group == 0 ? 2 : group == 1 ? 6 : group == 2 ? 7 : 3,
            group == 0 ? 8 : group == 1 ? 12 : group == 2 ? 13 : 9,
            group == 0 ? 10 : group == 1 ? 14 : group == 2 ? 15 : 11
        };
        if ((register & 1) == 0) {
            int[] bits = {0x10, 0x20, 0x40, 0x80};
            for (int i = 0; i < 4; i++) {
                int colour = colours[i];
                paletteCodes[colour] &= ~4;
                if ((value & bits[i]) == 0) paletteCodes[colour] |= 4;
            }
            // The flashing pair uses this write for its green component too.
            paletteCodes[colours[2]] &= ~2;
            paletteCodes[colours[3]] &= ~2;
            if ((value & 0x04) == 0) paletteCodes[colours[2]] |= 2;
            if ((value & 0x08) == 0) paletteCodes[colours[3]] |= 2;
        } else {
            int[] bits = {0x01, 0x02, 0x04, 0x08};
            for (int i = 0; i < 4; i++) {
                int colour = colours[i];
                paletteCodes[colour] &= ~1;
                if ((value & bits[i]) == 0) paletteCodes[colour] |= 1;
            }
            paletteCodes[colours[0]] &= ~2;
            paletteCodes[colours[1]] &= ~2;
            if ((value & 0x10) == 0) paletteCodes[colours[0]] |= 2;
            if ((value & 0x20) == 0) paletteCodes[colours[1]] |= 2;
        }
        if (rasterV >= 0 && rasterV < PALETTE_LATCH_LINES) {
            // A palette change made while the raster is wrapping is visible
            // from the next complete graphics row.  Kane uses this ULA
            // behaviour to mask the two rows occupied by its loader code.
            palettePending = true;
        } else {
            applyPalette();
        }
    }

    private void applyPalette() {
        palettePending = false;
        for (int i = 0; i < palette.length; i++) {
            palette[i] = INKS[paletteCodes[i] & 7];
        }
        fillBorder();
    }

    /** Keep only the non-display part of the visible raster in ink 0. */
    public void fillBorder() {
        if (pixels == null) return;
        for (int y = 0; y < OUTPUT_HEIGHT; y++) {
            int row = y * OUTPUT_WIDTH;
            if (y < BORDER_TOP || y >= BORDER_TOP + HEIGHT) {
                Arrays.fill(pixels, row, row + OUTPUT_WIDTH, palette[0]);
            } else {
                Arrays.fill(pixels, row, row + BORDER_LEFT, palette[0]);
                Arrays.fill(pixels, row + BORDER_LEFT + WIDTH, row + OUTPUT_WIDTH, palette[0]);
            }
        }
    }

    public int getPalette(int logicalColor) {
        return palette[logicalColor & 0x0f];
    }

    /** Called once for each 16 MHz pixel clock. */
    public void tick(int h, int v) {
        if (palettePending && v >= PALETTE_LATCH_LINES) applyPalette();
        if (!rendering || pixels == null || h >= WIDTH || v >= HEIGHT) {
            return;
        }

        int mode = ula.getDisplayMode();
        int outputX = h + BORDER_LEFT;
        int outputY = v + BORDER_TOP;
        int outputOffset = outputY * OUTPUT_WIDTH + outputX;
        if ((mode == 3 || mode == 6) && ((v % 10) >= 8 || v >= 250)) {
            pixels[outputOffset] = palette[0];
            return;
        }
        int address = videoAddress(mode, h, v);
        int data = memory.readRAM(address);
        int logical = pixelIndex(mode, data, h);
        pixels[outputOffset] = palette[logical & 0x0f];
    }

    private int videoAddress(int mode, int h, int v) {
        int modeBase;
        int bytesPerLine;
        boolean fortyColumn = mode == 4 || mode == 5 || mode == 6;
        boolean textMode = mode == 3 || mode == 6;
        if (mode <= 2) {
            modeBase = 0x3000;
            bytesPerLine = 80;
        } else if (mode == 3) {
            modeBase = 0x4000;
            bytesPerLine = 80;
        } else if (mode <= 5) {
            modeBase = 0x5800;
            bytesPerLine = 40;
        } else {
            modeBase = 0x6000;
            bytesPerLine = 40;
        }

        int start = ula.getScreenBase();
        if (start == 0) start = modeBase;
        int scanInRow = textMode ? v % 10 : v & 7;
        int row = textMode ? v / 10 : v >> 3;
        int column = h / (fortyColumn ? 16 : 8);
        int span = 0x8000 - modeBase;
        int offset = (start - modeBase) + row * bytesPerLine * 8 + column * 8 + scanInRow;
        return modeBase + floorMod(offset, span);
    }

    private static int floorMod(int value, int modulus) {
        value %= modulus;
        return value < 0 ? value + modulus : value;
    }

    private int pixelIndex(int mode, int data, int h) {
        if (mode == 1 || mode == 5) {
            int p = (h % (mode == 5 ? 16 : 8)) / (mode == 5 ? 4 : 2);
            int high = (data >> (7 - p)) & 1;
            int low = (data >> (3 - p)) & 1;
            return (high << 3) | (low << 1);
        }
        if (mode == 2) {
            int p = (h % 8) / 4;
            return ((data >> (7 - p)) & 1) << 3
                    | ((data >> (5 - p)) & 1) << 2
                    | ((data >> (3 - p)) & 1) << 1
                    | ((data >> (1 - p)) & 1);
        }
        int bit = (mode == 4 || mode == 6) ? (h % 16) / 2 : h % 8;
        return ((data >> (7 - bit)) & 1) == 0 ? 0 : 8;
    }

    public Dimension getDisplaySize() {
        return new Dimension(OUTPUT_WIDTH, OUTPUT_HEIGHT);
    }
}
