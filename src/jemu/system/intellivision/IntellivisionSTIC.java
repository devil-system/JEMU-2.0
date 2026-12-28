/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      AY-3-8900-1 Standard Television Interface Chip (STIC).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.intellivision;

import java.awt.Dimension;
import java.util.Arrays;
import jemu.core.renderer.Renderer;

/** AY-3-8900-1 Standard Television Interface Chip (STIC). */
public final class IntellivisionSTIC extends Renderer
        implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public static final int CARD_WIDTH = 8;
    public static final int CARD_HEIGHT = 8;
    public static final int BACKTAB_WIDTH = 20;
    public static final int BACKTAB_HEIGHT = 12;
    public static final int LOGICAL_WIDTH = 13 + BACKTAB_WIDTH * CARD_WIDTH - 1 + 17;
    public static final int LOGICAL_HEIGHT = 12 + BACKTAB_HEIGHT * CARD_HEIGHT + 12;
    // Horizontal duplication supplies the NTSC pixel aspect; vertical duplication
    // is native to the STIC's background scan lines.
    public static final int WIDTH = LOGICAL_WIDTH * 2;
    public static final int HEIGHT = LOGICAL_HEIGHT * 2;

    public static final int[] PALETTE = {
        0xff000000, 0xff002dff, 0xffff3d10, 0xffc9cfab,
        0xff386b3f, 0xff00a756, 0xfffaea50, 0xfffffcff,
        0xffbdacc8, 0xff24b8ff, 0xffffb41f, 0xff546e00,
        0xffff4e57, 0xffa496ff, 0xff75cc80, 0xffb51a58
    };

    private final int[] registers = new int[0x33];
    private final byte[] gram = new byte[0x200];
    private final byte[] grom = new byte[0x800];
    private int[] backtab;
    private boolean colorStackMode;
    private boolean displayEnabled;
    private int borderColor;
    private int columnDelay;
    private int rowDelay;
    private boolean leftEdgeInhibit;
    private boolean topEdgeInhibit;

    private final boolean[] foreground = new boolean[WIDTH * HEIGHT];
    private final int[] mobOwner = new int[WIDTH * HEIGHT];

    public IntellivisionSTIC() {
        super("Intellivision AY-3-8900 STIC");
        reset();
    }

    public void setBacktab(int[] words) {
        backtab = words;
    }

    public Dimension getDisplaySize() {
        return new Dimension(WIDTH, HEIGHT);
    }

    public int getBorderColor() {
        return PALETTE[borderColor & 15];
    }

    public int getRowDelay() {
        return rowDelay;
    }

    public boolean isDisplayEnabled() {
        return displayEnabled;
    }

    public void setGrom(byte[] data) {
        Arrays.fill(grom, (byte) 0);
        if (data != null) {
            System.arraycopy(data, 0, grom, 0, Math.min(grom.length, data.length));
        }
    }

    @Override
    public void reset() {
        Arrays.fill(registers, 0);
        Arrays.fill(gram, (byte) 0);
        colorStackMode = false;
        displayEnabled = false;
        borderColor = columnDelay = rowDelay = 0;
        leftEdgeInhibit = topEdgeInhibit = false;
    }

    public int readGrom(int offset) {
        return grom[offset & 0x7ff] & 0xff;
    }

    public int readGram(int offset) {
        return gram[offset & 0x1ff] & 0xff;
    }

    public void writeGram(int offset, int value) {
        gram[offset & 0x1ff] = (byte) value;
    }

    public int readRegister(int offset) {
        boardRegisters.transfer(1);
        offset &= 0x3f;
        if (offset <= 7) {
            return 0x3800 | (registers[offset] & 0x07ff);
        }
        if (offset <= 15) {
            return 0x3000 | (registers[offset] & 0x0fff);
        }
        if (offset <= 23) {
            return registers[offset] & 0x3fff;
        }
        if (offset <= 31) {
            return 0x3c00 | (registers[offset] & 0x03ff);
        }
        if (offset == 0x21) {
            colorStackMode = true;
        }
        if (offset == 0x20 || offset == 0x21) {
            return 0x3fff;
        }
        if (offset >= 0x28 && offset <= 0x2c) {
            return 0x3ff0 | (registers[offset] & 15);
        }
        if (offset == 0x30 || offset == 0x31) {
            return 0x3ff8 | (registers[offset] & 7);
        }
        if (offset == 0x32) {
            return 0x3ffc | (registers[offset] & 3);
        }
        return 0x3fff;
    }

    public void writeRegister(int offset, int value) {
        boardRegisters.transfer(-1);
        offset &= 0x3f;
        value &= 0x3fff;
        if (offset >= 0x18 && offset <= 0x1f) {
            value &= ~(1 << (offset & 7));
        }
        switch (offset) {
            case 0x20:
                displayEnabled = true;
                break;
            case 0x21:
                colorStackMode = false;
                break;
            case 0x2c:
                borderColor = value & 15;
                break;
            case 0x30:
                columnDelay = value & 7;
                break;
            case 0x31:
                rowDelay = value & 7;
                break;
            case 0x32:
                leftEdgeInhibit = (value & 1) != 0;
                topEdgeInhibit = (value & 2) != 0;
                break;
            default:
                break;
        }
        if (offset < registers.length) {
            registers[offset] = value;
        }
    }

    public void renderFrame() {
        if (display == null || pixels == null) {
            return;
        }
        renderPixels(pixels, display.getImageWidth());
        display.setStretchToScale(false);
        display.updateImage(true);
        endFrame();
    }

    /** Hardware requires a fresh DER handshake during every VBLANK. */
    void endFrame() {
        displayEnabled = false;
    }

    void renderPixels(int[] target, int stride) {
        if (target == null || stride < WIDTH || target.length < stride * HEIGHT) {
            return;
        }
        int border = PALETTE[borderColor & 15];
        for (int y = 0; y < HEIGHT; y++) {
            Arrays.fill(target, y * stride, y * stride + WIDTH, border);
        }
        Arrays.fill(foreground, false);
        Arrays.fill(mobOwner, -1);
        if (!displayEnabled || backtab == null || backtab.length < 240) {
            return;
        }

        if (colorStackMode) {
            renderColorStack(target, stride);
        } else {
            renderForegroundBackground(target, stride);
        }
        renderMobs(target, stride);
        drawBorders(target, stride);
    }

    private int cardWord(int row, int column) {
        return backtab[row * BACKTAB_WIDTH + column] & 0x3fff;
    }

    private void renderForegroundBackground(int[] target, int stride) {
        for (int row = 0; row < BACKTAB_HEIGHT; row++) {
            for (int col = 0; col < BACKTAB_WIDTH; col++) {
                int card = cardWord(row, col);
                int fg = card & 7;
                int bg = ((card & 0x2000) >>> 11) | ((card & 0x1600) >>> 9);
                boolean useGram = (card & 0x0800) != 0;
                int location = card & 0x01f8;
                drawCard(target, stride, col, row, useGram, location, fg, bg);
            }
        }
    }

    private void renderColorStack(int[] target, int stride) {
        int stack = 0;
        for (int row = 0; row < BACKTAB_HEIGHT; row++) {
            for (int col = 0; col < BACKTAB_WIDTH; col++) {
                int card = cardWord(row, col);
                if ((card & 0x1800) == 0x1000) {
                    int stackColor = registers[0x28 + stack] & 15;
                    int a = card & 7;
                    int b = (card >>> 3) & 7;
                    int c = (card >>> 6) & 7;
                    int d = ((card >>> 11) & 4) | ((card >>> 9) & 3);
                    drawSquares(
                            target,
                            stride,
                            col,
                            row,
                            a == 7 ? stackColor : a | 0x10,
                            b == 7 ? stackColor : b | 0x10,
                            c == 7 ? stackColor : c | 0x10,
                            d == 7 ? stackColor : d | 0x10);
                } else {
                    if ((card & 0x2000) != 0) {
                        stack = (stack + 1) & 3;
                    }
                    int fg = ((card & 0x1000) >>> 9) | (card & 7);
                    int bg = registers[0x28 + stack] & 15;
                    boolean useGram = (card & 0x0800) != 0;
                    int location = useGram ? card & 0x01f8 : card & 0x07f8;
                    drawCard(target, stride, col, row, useGram, location, fg, bg);
                }
            }
        }
    }

    private void drawCard(
            int[] target,
            int stride,
            int col,
            int row,
            boolean useGram,
            int location,
            int fg,
            int bg) {
        for (int gy = 0; gy < 8; gy++) {
            int bits =
                    useGram
                            ? gram[(location + gy) & 0x1ff] & 0xff
                            : grom[(location + gy) & 0x7ff] & 0xff;
            for (int gx = 0; gx < 8; gx++) {
                boolean set = (bits & (0x80 >>> gx)) != 0;
                plotBackground(
                        target,
                        stride,
                        13 + columnDelay + col * 8 + gx,
                        12 + rowDelay + row * 8 + gy,
                        set ? fg : bg,
                        set);
            }
        }
    }

    private void drawSquares(
            int[] target, int stride, int col, int row, int a, int b, int c, int d) {
        for (int gy = 0; gy < 8; gy++) {
            for (int gx = 0; gx < 8; gx++) {
                int color = gy < 4 ? (gx < 4 ? a : b) : (gx < 4 ? c : d);
                plotBackground(
                        target,
                        stride,
                        13 + columnDelay + col * 8 + gx,
                        12 + rowDelay + row * 8 + gy,
                        color & 15,
                        (color & 0x10) != 0);
            }
        }
    }

    private void plotBackground(
            int[] target, int stride, int logicalX, int logicalY, int color, boolean isForeground) {
        int x = logicalX * 2, y = logicalY * 2;
        if (x < 0 || x + 1 >= WIDTH || y < 0 || y + 1 >= HEIGHT) {
            return;
        }
        int rgb = PALETTE[color & 15];
        for (int yy = 0; yy < 2; yy++) {
            for (int xx = 0; xx < 2; xx++) {
                target[(y + yy) * stride + x + xx] = rgb;
                foreground[(y + yy) * WIDTH + x + xx] = isForeground;
            }
        }
    }

    private void renderMobs(int[] target, int stride) {
        // MOB 0 has highest visual priority, hence draw 7 first.
        for (int mob = 7; mob >= 0; mob--) {
            renderMob(target, stride, mob);
        }
    }

    private void renderMob(int[] target, int stride, int mob) {
        int xr = registers[mob], yr = registers[8 + mob], ar = registers[16 + mob];
        int xpos = xr & 0xff;
        boolean visible = (xr & 0x0200) != 0;
        boolean collisionEnabled = (xr & 0x0100) != 0;
        if (xpos == 0 || (!visible && !collisionEnabled)) {
            return;
        }

        boolean doubleX = (xr & 0x0400) != 0;
        boolean flipX = (yr & 0x0400) != 0, flipY = (yr & 0x0800) != 0;
        int pixelHeight = ((yr & 0x0200) != 0 ? 4 : 1) * ((yr & 0x0100) != 0 ? 2 : 1);
        int sourceRows = (yr & 0x0080) != 0 ? 16 : 8;
        int height = pixelHeight * sourceRows;
        int width = doubleX ? 16 : 8;
        int left = (xpos - 8 + 13 + columnDelay) * 2;
        int top = ((yr & 0x7f) - 8 + 12 + rowDelay) * 2;
        int card = (ar & 0x07f8) >>> 3;
        boolean useGram = (ar & 0x0800) != 0;
        boolean behind = (ar & 0x2000) != 0;
        int color = ((ar & 0x1000) >>> 9) | (ar & 7);

        int activeLeft = (13 + (leftEdgeInhibit ? 8 : 0)) * 2;
        int activeRight = (13 + 160 - 2) * 2 + 1;
        int activeTop = (12 + (topEdgeInhibit ? 8 : 0)) * 2;
        int activeBottom = (12 + 96) * 2 - 1;

        for (int py = 0; py < height; py++) {
            int sourceY = (flipY ? height - 1 - py : py) / pixelHeight;
            int bits =
                    useGram
                            ? gram[((card * 8) + sourceY) & 0x1ff] & 0xff
                            : grom[((card * 8) + sourceY) & 0x7ff] & 0xff;
            int yy = top + py;
            for (int px = 0; px < width; px++) {
                int sourceX = (flipX ? width - 1 - px : px) / (doubleX ? 2 : 1);
                if ((bits & (0x80 >>> sourceX)) == 0) {
                    continue;
                }
                int x0 = left + px * 2;
                for (int ax = 0; ax < 2; ax++) {
                    int xx = x0 + ax;
                    if (xx < activeLeft
                            || xx > activeRight
                            || yy < activeTop
                            || yy > activeBottom) {
                        if (collisionEnabled) {
                            registers[0x18 + mob] |= 0x0200;
                        }
                        continue;
                    }
                    if (xx < 0 || xx >= WIDTH || yy < 0 || yy >= HEIGHT) {
                        continue;
                    }
                    int index = yy * WIDTH + xx;
                    if (collisionEnabled && foreground[index]) {
                        registers[0x18 + mob] |= 0x0100;
                    }
                    int other = mobOwner[index];
                    if (collisionEnabled && other >= 0 && other != mob) {
                        registers[0x18 + mob] |= 1 << other;
                        registers[0x18 + other] |= 1 << mob;
                    }
                    mobOwner[index] = mob;
                    if (visible && !(behind && foreground[index])) {
                        target[yy * stride + xx] = PALETTE[color & 15];
                    }
                }
            }
        }
        registers[0x18 + mob] &= ~(1 << mob);
    }

    private void drawBorders(int[] target, int stride) {
        int color = PALETTE[borderColor & 15];
        int left = (13 + (leftEdgeInhibit ? 8 : columnDelay)) * 2;
        int right = (13 + 160 - 1) * 2;
        int top = (12 + (topEdgeInhibit ? 8 : rowDelay)) * 2;
        int bottom = (12 + 96) * 2;
        fill(target, stride, 0, 0, left, HEIGHT, color);
        fill(target, stride, right, 0, WIDTH - right, HEIGHT, color);
        fill(target, stride, 0, 0, WIDTH, top, color);
        fill(target, stride, 0, bottom, WIDTH, HEIGHT - bottom, color);
    }

    private static void fill(int[] target, int stride, int x, int y, int w, int h, int color) {
        int x0 = Math.max(0, x), x1 = Math.min(WIDTH, x + w);
        int y0 = Math.max(0, y), y1 = Math.min(HEIGHT, y + h);
        for (int yy = y0; yy < y1; yy++) {
            Arrays.fill(target, yy * stride + x0, yy * stride + x1, color);
        }
    }
}
