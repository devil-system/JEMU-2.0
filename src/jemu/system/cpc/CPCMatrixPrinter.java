/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      JAMSI DMP/ESC-P page renderer, including NearlyQ text and CPC seven-pin
 *               hardcopies.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import java.awt.image.BufferedImage;
import java.util.*;
/** JAMSI DMP/ESC-P page renderer, including NearlyQ text and CPC seven-pin hardcopies. */
public final class CPCMatrixPrinter {
    public static final int WIDTH = 1240, HEIGHT = 1754;
    private static final int PAPER = 0xfff8f6ee, DOT = 0xff161614, SOFT = 0xd25a5852;
    private final List<BufferedImage> pages = new ArrayList<>();
    private final List<List<Dot>> dots = new ArrayList<>();

    private static final class Dot {
        int x;
        double y, ry;

        Dot(int x, double y, double ry) {
            this.x = x;
            this.y = y;
            this.ry = ry;
        }
    }

    private double x, y, charWidth, lineSpacing, pendingFeed = -1, bitStep, pinStep;
    private final int left = (int) Math.round(WIDTH * .065),
            right = WIDTH - left,
            top = (int) Math.round(HEIGHT / 11.69 * .35),
            bottom = HEIGHT - top;
    private int baseCpi, state, bitMode, remaining, length, alias, stretch = 1;
    private int[] graphicModes = {0, 1, 2, 3};
    private boolean condensed,
            bold,
            doubleStrike,
            italic,
            underline,
            doubleWidth,
            oneLine,
            halfHeight,
            nlq,
            noWrap;

    public CPCMatrixPrinter() {
        clear();
    }

    private static int round(double v) {
        return (int) Math.floor(v + .5);
    }

    private int verticalStep() {
        return Math.max(1, round(HEIGHT / 11.69 / 72));
    }

    public synchronized int getPageCount() {
        return pages.size();
    }

    public synchronized double getHeadX() {
        return x;
    }

    public synchronized double getHeadY() {
        return y;
    }

    public synchronized void clear() {
        pages.clear();
        dots.clear();
        newPage();
        resetModes(true);
    }

    public synchronized void resetModes(boolean home) {
        lineSpacing = verticalStep() * 12;
        baseCpi = 10;
        condensed =
                bold =
                        doubleStrike =
                                italic =
                                        underline =
                                                doubleWidth = oneLine = halfHeight = nlq = false;
        state = 0;
        pendingFeed = -1;
        graphicModes = new int[] {0, 1, 2, 3};
        width();
        if (home) {
            x = left;
            y = top;
        }
    }

    private void width() {
        int columns =
                condensed
                        ? (baseCpi >= 12 ? 160 : 132)
                        : baseCpi >= 15 ? 120 : baseCpi >= 12 ? 96 : 80;
        charWidth = Math.max(4, (right - left) / (double) columns);
    }

    private void newPage() {
        BufferedImage page = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        int[] blank = new int[WIDTH * HEIGHT];
        Arrays.fill(blank, PAPER);
        page.setRGB(0, 0, WIDTH, HEIGHT, blank, 0, WIDTH);
        pages.add(page);
        dots.add(new ArrayList<>());
        int edge = Math.max(4, round(left * .5));
        for (int yy = 60; yy < HEIGHT - 60; yy += 28) {
            pixel(edge, yy, SOFT);
            pixel(edge + 1, yy, SOFT);
            pixel(WIDTH - edge - 1, yy, SOFT);
            pixel(WIDTH - edge - 2, yy, SOFT);
        }
        x = left;
        y = top;
        state = 0;
        pendingFeed = -1;
    }

    private void pixel(int xx, int yy, int color) {
        if (xx >= 0 && xx < WIDTH && yy >= 0 && yy < HEIGHT)
            pages.get(pages.size() - 1).setRGB(xx, yy, color);
    }

    private void dot(double xx, double yy, boolean dense, int stretch) {
        int px = round(xx), py = round(yy);
        pixel(px, py, DOT);
        pixel(px + 1, py, SOFT);
        pixel(px, py + 1, dense ? DOT : SOFT);
        if (stretch > 2)
            for (int i = 2; i < stretch; i++) {
                pixel(px, py + i, dense ? DOT : SOFT);
                pixel(px + 1, py + i, SOFT);
            }
        dots.get(dots.size() - 1)
                .add(
                        new Dot(
                                px,
                                stretch > 2 ? py + (stretch - 1) / 2.0 : py,
                                stretch > 2 ? Math.max(1.15, stretch / 2.0) : 1.15));
    }

    private void cr() {
        x = left;
        if (oneLine) {
            doubleWidth = false;
            oneLine = false;
        }
    }

    private void lf(double amount) {
        double step =
                amount >= 0
                        ? amount
                        : pendingFeed >= 0
                                ? pendingFeed
                                : halfHeight ? Math.max(1, lineSpacing / 2) : lineSpacing;
        pendingFeed = -1;
        y += Math.max(1, step);
        if (y >= bottom) newPage();
    }

    public synchronized void writeByte(int value) {
        int b = value & 255;
        if (state != 0) {
            escape(b);
            return;
        }
        switch (b) {
            case 27:
                state = 1;
                return;
            case 14:
                doubleWidth = oneLine = true;
                return;
            case 15:
                condensed = true;
                width();
                return;
            case 18:
                condensed = false;
                width();
                return;
            case 20:
                doubleWidth = oneLine = false;
                return;
            case 19:
                halfHeight = true;
                return;
            case 17:
                halfHeight = false;
                return;
            case 13:
                cr();
                return;
            case 10:
                lf(-1);
                return;
            case 12:
                newPage();
                return;
            case 8:
                x = Math.max(left, x - charWidth);
                return;
            case 9:
                x = left + Math.ceil((x - left + 1) / (charWidth * 8)) * (charWidth * 8);
                return;
            default:
                if (b >= 32) character(b);
                break;
        }
    }

    private int graphicIndex(int c) {
        return c == 'K' ? 0 : c == 'L' ? 1 : c == 'Y' ? 2 : c == 'Z' ? 3 : -1;
    }

    private void escape(int b) {
        if (state == 1) {
            state = 0;
            switch (b) {
                case '@':
                    resetModes(false);
                    return;
                case 'E':
                    bold = true;
                    return;
                case 'F':
                    bold = false;
                    return;
                case 'G':
                    doubleStrike = true;
                    return;
                case 'H':
                    doubleStrike = false;
                    return;
                case '4':
                    italic = true;
                    return;
                case '5':
                    italic = false;
                    return;
                case 'P':
                    baseCpi = 10;
                    width();
                    return;
                case 'M':
                    baseCpi = 12;
                    width();
                    return;
                case 'g':
                    baseCpi = 15;
                    width();
                    return;
                case '!':
                    state = 2;
                    return;
                case 'x':
                    state = 3;
                    return;
                case 'S':
                    state = 4;
                    return;
                case 'T':
                    halfHeight = false;
                    return;
                case '0':
                    lineSpacing = verticalStep() * 9;
                    return;
                case '1':
                    lineSpacing = verticalStep() * 7;
                    return;
                case '2':
                    lineSpacing = verticalStep() * 12;
                    return;
                case '3':
                    state = 5;
                    return;
                case 'A':
                    state = 6;
                    return;
                case 'J':
                    state = 7;
                    return;
                case 'j':
                    state = 8;
                    return;
                case '-':
                    state = 9;
                    return;
                case 'W':
                    state = 10;
                    return;
                case '?':
                    state = 11;
                    return;
                case '*':
                    state = 13;
                    return;
                default:
                    int index = graphicIndex(b);
                    if (index >= 0) {
                        bitMode = graphicModes[index];
                        state = 14;
                    }
                    return;
            }
        }
        int old = state;
        state = 0;
        switch (old) {
            case 2:
                baseCpi = (b & 1) != 0 ? 12 : 10;
                condensed = (b & 4) != 0;
                bold = (b & 8) != 0;
                doubleStrike = (b & 16) != 0;
                doubleWidth = (b & 32) != 0;
                italic = (b & 64) != 0;
                underline = (b & 128) != 0;
                oneLine = false;
                width();
                return;
            case 3:
                nlq = (b & 1) != 0;
                return;
            case 4:
                halfHeight = true;
                return;
            case 5:
                lineSpacing = Math.max(1, round(verticalStep() * b / 3.0));
                return;
            case 6:
                lineSpacing = Math.max(1, round(verticalStep() * b));
                return;
            case 7:
                lf(Math.max(1, round(verticalStep() * b / 3.0)));
                return;
            case 8:
                y = Math.max(top, y - Math.max(1, round(verticalStep() * b / 3.0)));
                return;
            case 9:
                underline = (b & 1) != 0;
                return;
            case 10:
                doubleWidth = (b & 1) != 0;
                oneLine = false;
                return;
            case 11:
                alias = graphicIndex(b);
                state = 12;
                return;
            case 12:
                if (alias >= 0) graphicModes[alias] = b & 63;
                return;
            case 13:
                bitMode = b;
                state = 14;
                return;
            case 14:
                length = b;
                state = 15;
                return;
            case 15:
                length += b << 8;
                remaining = length;
                beginImage();
                state = remaining > 0 ? 16 : 0;
                return;
            case 16:
                column(b);
                remaining--;
                state = remaining > 0 ? 16 : 0;
                return;
        }
    }

    private int dpi(int mode) {
        return mode == 1 || mode == 2
                ? 120
                : mode == 3 ? 240 : mode == 4 ? 80 : mode == 5 ? 72 : mode == 6 ? 90 : 60;
    }

    private void beginImage() {
        boolean full = bitMode == 0 && (length == 100 || length == 120),
                hard = full || bitMode == 1 && length >= 600 && length <= 700;
        noWrap = hard;
        if (!hard) {
            bitStep = WIDTH / 8.27 / dpi(bitMode);
            pinStep = verticalStep();
            stretch = 1;
            return;
        }
        double printable = right - left,
                target = full ? printable : Math.min(printable, Math.max(1, right - x));
        bitStep = target / (full ? 320 : length);
        pinStep = Math.max(1, printable / 640 * 2.4);
        pendingFeed = pinStep * 7;
        stretch = Math.max(2, (int) Math.ceil(pinStep));
    }

    private void column(int b) {
        int pins = (b & 128) != 0 ? 8 : 7, mask = (b & 128) != 0 ? 128 : 64;
        for (int i = 0; i < pins; i++)
            if ((b & (mask >> i)) != 0) dot(x, y + i * pinStep, true, stretch);
        x += bitStep;
        if (!noWrap && x > right + .001) {
            cr();
            lf(-1);
        }
    }

    private void character(int code) {
        int ch = code & 127;
        if (ch < 32 || ch == 127) ch = '?';
        int[] glyph = CPCPrinterFont.ROWS[ch - 32];
        double cell = charWidth * (doubleWidth ? 2 : 1),
                scale = Math.max(1, cell - (condensed ? 3 : 2) - (italic ? 3 : 0)) / 10,
                rowStep = halfHeight ? .5 : 1;
        int bx = round(x), by = round(y);
        for (int gy = 0; gy < glyph.length; gy++) {
            int shift = italic ? Math.max(0, round((17 - gy) * .18)) : 0,
                    py = by + round(gy * rowStep);
            for (int gx = 0; gx < 11; gx++)
                if ((glyph[gy] & (1 << gx)) != 0) {
                    int px = bx + round(gx * scale) + shift;
                    dot(px, py, false, 1);
                    if (nlq && !halfHeight) {
                        int qx = px + (gy & 1);
                        dot(qx, py + 1, false, 1);
                        if (bold || doubleStrike) dot(qx + 1, py + 1, false, 1);
                    }
                    if (bold || doubleStrike) dot(px + 1, py, false, 1);
                }
        }
        if (underline)
            for (int i = 0; i < Math.max(1, (int) Math.floor(cell - 1)); i++)
                dot(bx + i, by + round(17 * rowStep), false, 1);
        x += cell;
        if (x > right + .001) {
            cr();
            lf(-1);
        }
    }

    public synchronized BufferedImage page(int index) {
        BufferedImage src = pages.get(Math.max(0, Math.min(pages.size() - 1, index)));
        BufferedImage copy = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        copy.setRGB(0, 0, WIDTH, HEIGHT, src.getRGB(0, 0, WIDTH, HEIGHT, null, 0, WIDTH), 0, WIDTH);
        return copy;
    }

    public synchronized String svg(int index) {
        int i = Math.max(0, Math.min(dots.size() - 1, index));
        StringBuilder s =
                new StringBuilder(
                        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"210mm\" height=\"297mm\" viewBox=\"0 0 1240 1754\"><rect width=\"100%\" height=\"100%\" fill=\"#f8f6ee\"/>");
        for (Dot d : dots.get(i))
            s.append("<ellipse cx=\"")
                    .append(d.x)
                    .append("\" cy=\"")
                    .append(d.y)
                    .append("\" rx=\"1.15\" ry=\"")
                    .append(d.ry)
                    .append("\" fill=\"#161614\" fill-opacity=\"0.82\"/>");
        return s.append("</svg>\n").toString();
    }
}
