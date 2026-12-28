/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Character video generator of the original Mattel Aquarius.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.aquarius;

import java.awt.Dimension;
import java.util.Arrays;
import jemu.core.renderer.Renderer;

/** Character video generator of the original Mattel Aquarius. */
public final class AquariusVideo extends Renderer {
    public static final int COLS = 40, ROWS = 25, CHAR_W = 8, CHAR_H = 8;
    public static final int BORDER_X = 16, BORDER_TOP = 16, BORDER_BOTTOM = 24;
    public static final int VWIDTH = COLS * CHAR_W, VHEIGHT = ROWS * CHAR_H;
    public static final int WIDTH = VWIDTH + BORDER_X * 2;
    public static final int HEIGHT = BORDER_TOP + VHEIGHT + BORDER_BOTTOM;

    // Approximation of the TEA1002 composite palette used by the machine.
    static final int[] PALETTE = {
        0xff101010, 0xfff71010, 0xff10f710, 0xfff7ef10,
        0xff2121de, 0xfff710f7, 0xff31c6c6, 0xfff7f7f7,
        0xffc6c6c6, 0xff29adad, 0xffc621c6, 0xff42108c,
        0xfff7f773, 0xff21ce42, 0xffad2121, 0xff313131
    };

    private final AquariusMemory memory;
    private byte[] font;

    public AquariusVideo(AquariusMemory memory) {
        super("Aquarius Video");
        this.memory = memory;
    }

    public Dimension getDisplaySize() {
        return new Dimension(WIDTH, HEIGHT);
    }

    public void setFontData(byte[] data) {
        if (data == null || data.length < 2048) {
            System.out.println(
                    "AquariusVideo: character ROM is "
                            + (data == null ? "null" : data.length + " bytes")
                            + " (need 2048)");
            font = null;
            return;
        }
        font = Arrays.copyOf(data, 2048);
    }

    /** Render into the attached JEMU display. */
    public void renderFrame() {
        if (display == null || pixels == null || font == null) return;
        renderPixels(pixels, display.getImageWidth());
        display.setStretchToScale(false);
        display.updateImage(true);
    }

    /** Package-visible for deterministic headless video tests. */
    void renderPixels(int[] target, int stride) {
        if (target == null || font == null || stride < WIDTH || target.length < stride * HEIGHT)
            return;
        for (int y = 0; y < HEIGHT; y++) {
            boolean activeY = y >= BORDER_TOP && y < BORDER_TOP + VHEIGHT;
            int row = activeY ? (y - BORDER_TOP) / CHAR_H : 0;
            int glyphY = activeY ? (y - BORDER_TOP) & 7 : y & 7;
            int dst = y * stride;
            for (int x = 0; x < WIDTH; x++) {
                boolean active = activeY && x >= BORDER_X && x < BORDER_X + VWIDTH;
                int col = active ? (x - BORDER_X) / CHAR_W : 0;
                int glyphX = active ? (x - BORDER_X) & 7 : x & 7;
                int offset = active ? row * COLS + col : 0;
                int chr = memory.readScreen(offset), attribute = memory.readColor(offset);
                int bits = font[(chr << 3) | glyphY] & 255;
                // Hardware color format: foreground in the high nibble,
                // background in the low nibble.
                int foreground = PALETTE[(attribute >>> 4) & 15];
                int background = PALETTE[attribute & 15];
                target[dst + x] = (bits & (0x80 >>> glyphX)) != 0 ? foreground : background;
            }
        }
    }
}
