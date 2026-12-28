/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Sam Asic hardware component for SAM Coupe.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.samcoupe;

/**
 * SAM Coupé ASIC video state and renderer, ported from the SimCoupe reference (Simon Owen, GPL):
 * Frame.cpp line renderers, SAMIO.cpp palette and CLUT handling, SAM.h geometry constants.
 *
 * <p>Frame: 312 lines at 50 Hz, 48 cells of 16 output pixels (768 wide); 192 screen lines between
 * 68 top and 52 bottom border lines, 8 cells of side border each side. The frame buffer holds
 * SimCoupe's full-active viewport (40 cells x 288 lines) at raster offset (64,20), so the display
 * can scale it 1:1 without any source-rect cropping. Four modes: 1 = Spectrum layout (1bpp + 8x8
 * attributes), 2 = 1bpp linear + 8x1 attributes, 3 = 2bpp linear, 4 = 4bpp linear. Colours go
 * through 16 CLUT registers into the fixed 128-colour ASIC palette.
 */
final class SamAsic implements jemu.core.device.VideoBusActivity.Source {
    private final transient jemu.core.device.VideoBusActivity boardVideo =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return boardVideo;
    }

    /* Beam geometry (SimCoupe Frame): 48 cells of 16 px, 312 lines. */
    static final int RASTER_WIDTH = 768;
    static final int RASTER_HEIGHT = 312;
    /* Visible viewport inside the raster and its origin in beam
     * coordinates: retrace margins are never rendered. */
    static final int VIS_X = 64;
    static final int VIS_Y = 20;
    static final int FB_WIDTH = 640;
    static final int FB_HEIGHT = 288;
    static final int TOP_BORDER = 68;
    static final int SCREEN_LINES = 192;
    static final int SIDE_BORDER_PX = ((48 - 32) / 2) * 16; /* 128 */
    static final int MODE12_DATA_BYTES = 32 * 192; /* 6144 */
    static final int MODE2_ATTR_OFFSET = 0x2000;

    /* IO registers */
    int vmpr;
    int lmpr;
    int hmpr;
    int border;
    int lpen, hpen;
    final int[] clut = new int[16];

    /** Fixed 128-colour ASIC palette as 0xAARRGGBB (SAMIO.cpp Palette()). */
    static final int[] PALETTE = new int[128];

    static {
        for (int i = 0; i < 128; i++) {
            int r = ((i & 0x02) << 0) | ((i & 0x20) >> 3) | ((i & 0x08) >> 3);
            int g = ((i & 0x04) >> 1) | ((i & 0x40) >> 4) | ((i & 0x08) >> 3);
            int b = ((i & 0x01) << 1) | ((i & 0x10) >> 2) | ((i & 0x08) >> 3);
            PALETTE[i] = 0xff000000 | (r * 255 / 7) << 16 | (g * 255 / 7) << 8 | (b * 255 / 7);
        }
    }

    static int borderColorIndex(int border) {
        return (((border) & 0x20) >> 2) | ((border) & 0x07);
    }

    static int attrFg(int attr) {
        return ((attr >> 3) & 8) | (attr & 7);
    }

    static int attrBg(int attr) {
        return (attr >> 3) & 0xf;
    }

    /** Mode 1 address scrambling (Spectrum screen layout). */
    static int mode1LineOffset(int line) {
        int o = line & 0xff;
        return ((o & 0xc0) + ((o << 3) & 0x38) + ((o >> 3) & 0x07)) << 5;
    }

    int mode() {
        return ((vmpr & 0x60) >> 5) + 1;
    }

    boolean screenDisabled() {
        return (border & 0x80) != 0 && (vmpr & 0x40) != 0;
    }

    /** ASIC beam counters (A8 selects HPEN; higher address bits are ignored). */
    int readPen(int port, int cycles, byte[][] pages, boolean flash) {
        int line = cycles / 384;
        int x = cycles % 384;
        if ((port & 0x100) != 0) {
            if (!screenDisabled()) {
                hpen =
                        line >= TOP_BORDER
                                        && line < TOP_BORDER + SCREEN_LINES
                                        && (line != TOP_BORDER || x >= 128)
                                ? line - TOP_BORDER
                                : SCREEN_LINES;
            }
            return hpen;
        }
        if (screenDisabled()) {
            lpen = (lpen & ~1) | (border & 1);
        } else if (line >= TOP_BORDER && line < TOP_BORDER + SCREEN_LINES && x >= 128) {
            int y = line - TOP_BORDER, cell = (x - 128) >> 3;
            int page = visibleScreenPage(), bit;
            if (mode() <= 2) {
                int off = (mode() == 1 ? mode1LineOffset(y) : y * 32) + cell;
                int attrOff =
                        mode() == 1
                                ? MODE12_DATA_BYTES + (y >> 3) * 32 + cell
                                : MODE2_ATTR_OFFSET + y * 32 + cell;
                int data = videoByte(pages, page, off), attr = videoByte(pages, page, attrOff);
                boolean ink = (data & 64) != 0;
                if (flash && (attr & 128) != 0) ink = !ink;
                bit = (attr >> (ink ? 0 : 3)) & 1;
            } else {
                int data = videoByte(pages, page, y * 128 + cell * 4);
                bit = mode() == 3 ? ((data >> 1) | (data >> 3)) & 1 : data & 1;
            }
            lpen = ((x - 128) & 0xfc) | (lpen & 2) | bit;
        } else {
            lpen = (lpen & 2) | (border & 1);
        }
        return lpen;
    }

    /** Page index (16K internal page) the ASIC reads display data from. */
    int visibleScreenPage() {
        if ((vmpr & 0x60) >= 0x40) {
            return vmpr & (0x1f & ~1);
        }
        return vmpr & 0x1f;
    }

    /**
     * Draw only pixels already scanned, using live RAM and current registers. {@code from}/{@code
     * to} and {@code line} are beam coordinates; only the visible viewport portion is written to
     * {@code pixels}.
     */
    void renderSpan(int[] pixels, byte[][] pages, int line, int from, int to, boolean flash) {
        int vy = line - VIS_Y;
        if (vy < 0 || vy >= FB_HEIGHT) {
            return; /* line lies in retrace */
        }
        int rowOff = vy * FB_WIDTH;
        int y = line - TOP_BORDER;
        int mode = mode();
        int page = visibleScreenPage();
        int borderRGB = PALETTE[clut[borderColorIndex(border)] & 127];
        int startX = Math.max(from, VIS_X);
        int endX = Math.min(to, VIS_X + FB_WIDTH);
        for (int x = startX; x < endX; x++) {
            int sx = x - SIDE_BORDER_PX;
            int rgb = borderRGB;
            if (y >= 0 && y < SCREEN_LINES && sx >= 0 && sx < 512 && !screenDisabled()) {
                int color;
                if (mode <= 2) {
                    int col = sx >> 4;
                    int off = (mode == 1 ? mode1LineOffset(y) : y * 32) + col;
                    int attrOff =
                            mode == 1
                                    ? MODE12_DATA_BYTES + (y >> 3) * 32 + col
                                    : MODE2_ATTR_OFFSET + y * 32 + col;
                    int bits = videoByte(pages, page, off);
                    int attr = videoByte(pages, page, attrOff);
                    boolean ink = (bits & (0x80 >> ((sx >> 1) & 7))) != 0;
                    if (flash && (attr & 128) != 0) ink = !ink;
                    color = ink ? attrFg(attr) : attrBg(attr);
                } else {
                    int bits = videoByte(pages, page, y * 128 + (sx >> 2));
                    if (mode == 3) {
                        int pair = (bits >> (6 - (sx & 3) * 2)) & 3;
                        color = ((hmpr & 0x60) >> 3) | ((pair & 1) << 1) | (pair >> 1);
                    } else {
                        color = (bits >> ((sx & 2) == 0 ? 4 : 0)) & 15;
                    }
                }
                rgb = PALETTE[clut[color] & 127];
            }
            pixels[rowOff + x - VIS_X] = rgb;
        }
    }

    private int videoByte(byte[][] pages, int page, int offset) {
        boardVideo.transfer(1);
        return pages[(page + (offset >> 14)) & 31][offset & 0x3fff] & 255;
    }

    /**
     * Renders one frame into {@code pixels} (640x288 visible viewport) by drawing every line with
     * the register state captured at that line's end. Kept for headless one-shot use; the emulator
     * core renders per line instead so mid-frame CLUT/border changes (raster bars) show up.
     */
    void renderFrame(int[] pixels, byte[] displayPage, boolean flashPhase) {
        for (int line = 0; line < RASTER_HEIGHT; line++) {
            renderLine(pixels, displayPage, line, flashPhase);
        }
    }

    /**
     * Renders a single raster line with the live register state. Called at the end of each line so
     * CLUT/border writes made during the line apply to it - this is what produces the boot splash
     * colour bars.
     */
    void renderLine(int[] pixels, byte[] displayPage, int line, boolean flashPhase) {
        int borderColour = PALETTE[clut[borderColorIndex(border)] & 0x7f];
        int[] mode3 = null;
        if (mode() == 3) {
            int bcd48 = (hmpr & 0x60) >> 3;
            mode3 =
                    new int[] {
                        PALETTE[clut[bcd48 | 0] & 0x7f], PALETTE[clut[bcd48 | 2] & 0x7f],
                        PALETTE[clut[bcd48 | 1] & 0x7f], PALETTE[clut[bcd48 | 3] & 0x7f]
                    };
        }
        {
            int vy = line - VIS_Y;
            if (vy < 0 || vy >= FB_HEIGHT) {
                return; /* line lies in retrace */
            }
            int rowOff = vy * FB_WIDTH;
            int screenLine = line - TOP_BORDER;
            if (screenLine < 0 || screenLine >= SCREEN_LINES || screenDisabled()) {
                java.util.Arrays.fill(pixels, rowOff, rowOff + FB_WIDTH, borderColour);
                return;
            }
            int left = SIDE_BORDER_PX - VIS_X; /* visible left border */
            java.util.Arrays.fill(pixels, rowOff, rowOff + left, borderColour);
            java.util.Arrays.fill(
                    pixels, rowOff + FB_WIDTH - left, rowOff + FB_WIDTH, borderColour);
            int x = rowOff + left;
            switch (mode()) {
                case 1:
                    {
                        int dataOff = mode1LineOffset(screenLine);
                        int attrBase = MODE12_DATA_BYTES + ((screenLine & 0xf8) << 2);
                        for (int col = 0; col < 32; col++) {
                            int data = displayPage[(dataOff + col) & 0x7fff] & 0xff;
                            int attr = displayPage[(attrBase + col) & 0x7fff] & 0xff;
                            int ink = clut[attrFg(attr)] & 0x7f;
                            int paper = clut[attrBg(attr)] & 0x7f;
                            if (flashPhase && (attr & 0x80) != 0) {
                                int t = ink;
                                ink = paper;
                                paper = t;
                            }
                            int ci = PALETTE[ink], cp = PALETTE[paper];
                            for (int bit = 0x80; bit != 0; bit >>= 1) {
                                int c = (data & bit) != 0 ? ci : cp;
                                pixels[x++] = c;
                                pixels[x++] = c;
                            }
                        }
                        break;
                    }
                case 2:
                    {
                        int dataOff = screenLine << 5;
                        int attrOff = dataOff + MODE2_ATTR_OFFSET;
                        for (int col = 0; col < 32; col++) {
                            int data = displayPage[(dataOff + col) & 0x7fff] & 0xff;
                            int attr = displayPage[(attrOff + col) & 0x7fff] & 0xff;
                            int ink = clut[attrFg(attr)] & 0x7f;
                            int paper = clut[attrBg(attr)] & 0x7f;
                            if (flashPhase && (attr & 0x80) != 0) {
                                int t = ink;
                                ink = paper;
                                paper = t;
                            }
                            int ci = PALETTE[ink], cp = PALETTE[paper];
                            for (int bit = 0x80; bit != 0; bit >>= 1) {
                                int c = (data & bit) != 0 ? ci : cp;
                                pixels[x++] = c;
                                pixels[x++] = c;
                            }
                        }
                        break;
                    }
                case 3:
                    {
                        int off = screenLine << 7;
                        for (int col = 0; col < 32; col++) {
                            for (int k = 0; k < 4; k++) {
                                int data = displayPage[(off + col * 4 + k) & 0x7fff] & 0xff;
                                pixels[x++] = mode3[data >> 6];
                                pixels[x++] = mode3[(data & 0x30) >> 4];
                                pixels[x++] = mode3[(data & 0x0c) >> 2];
                                pixels[x++] = mode3[data & 0x03];
                            }
                        }
                        break;
                    }
                default:
                    {
                        int off = screenLine << 7;
                        for (int col = 0; col < 32; col++) {
                            for (int k = 0; k < 4; k++) {
                                int data = displayPage[(off + col * 4 + k) & 0x7fff] & 0xff;
                                int c = PALETTE[clut[data >> 4] & 0x7f];
                                pixels[x++] = c;
                                pixels[x++] = c;
                                c = PALETTE[clut[data & 0x0f] & 0x7f];
                                pixels[x++] = c;
                                pixels[x++] = c;
                            }
                        }
                        break;
                    }
            }
        }
    }
}
