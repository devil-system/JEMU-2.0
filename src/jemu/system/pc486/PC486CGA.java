/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      IBM CGA RGBI adapter: independent 6845 registers, 16K memory and character-clock
 *               scanout.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.util.Arrays;

/** IBM CGA RGBI adapter: independent 6845 registers, 16K memory and character-clock scanout. */
final class PC486CGA {
    private static final int[] RGB = {
        0xff000000,
        0xff0000aa,
        0xff00aa00,
        0xff00aaaa,
        0xffaa0000,
        0xffaa00aa,
        0xffaa5500,
        0xffaaaaaa,
        0xff555555,
        0xff5555ff,
        0xff55ff55,
        0xff55ffff,
        0xffff5555,
        0xffff55ff,
        0xffffff55,
        0xffffffff
    };
    private static final int WIDTH = 720, LINES = 512;
    final byte[] ram = new byte[16384];
    private final byte[] font = new byte[2048];
    private final int[] crtc = new int[32];
    private final int[] drawing = new int[WIDTH * LINES], completed = new int[WIDTH * LINES];
    private final int[] lineBuffer = new int[4096 + 40];
    private int lineSyncDots = -1;
    private int index,
            mode,
            colour,
            horizontal,
            row,
            scan,
            adjust,
            rowAddress,
            vsync,
            frames,
            lineY,
            lineDots;
    private int activeFirst = LINES, activeLast, completedFirst = 38, completedLast = 237;
    private long fraction;

    PC486CGA(byte[] videoBios, byte[] fallbackFont) {
        byte[] a = {0x30, 0x78, (byte) 0xcc, (byte) 0xcc, (byte) 0xfc, (byte) 0xcc, (byte) 0xcc, 0};
        int found = -1;
        if (videoBios != null)
            outer:
            for (int i = 65 * 8; i + a.length <= videoBios.length; i++) {
                for (int j = 0; j < a.length; j++) if (videoBios[i + j] != a[j]) continue outer;
                int start = i - 65 * 8;
                if (start + font.length <= videoBios.length) {
                    found = start;
                    break;
                }
            }
        if (found >= 0) System.arraycopy(videoBios, found, font, 0, font.length);
        else if (fallbackFont != null)
            for (int c = 0; c < 256; c++)
                for (int y = 0; y < 8; y++) font[c * 8 + y] = fallbackFont[c * 16 + y * 2];
        reset();
    }

    void reset() {
        Arrays.fill(ram, (byte) 0);
        Arrays.fill(crtc, 0);
        int[] values = {113, 80, 90, 10, 31, 6, 25, 28, 2, 7, 6, 7};
        System.arraycopy(values, 0, crtc, 0, values.length);
        index = 0;
        mode = 0x29;
        colour = 0;
        horizontal = row = scan = adjust = rowAddress = vsync = frames = lineY = lineDots = 0;
        fraction = 0;
        lineSyncDots = -1;
        Arrays.fill(lineBuffer, RGB[0]);
        completedFirst = 38;
        completedLast = 237;
        activeFirst = LINES;
        activeLast = 0;
        Arrays.fill(drawing, RGB[0]);
        Arrays.fill(completed, RGB[0]);
    }

    int read(int address) {
        return ram[address & 16383] & 255;
    }

    void write(int address, int value) {
        ram[address & 16383] = (byte) value;
    }

    int readPort(int port) {
        if ((port & 0xfff0) != 0x3d0) return 255;
        switch (port & 15) {
            case 0:
            case 2:
            case 4:
            case 6:
                return index;
            case 1:
            case 3:
            case 5:
            case 7:
                return index >= 12 && index <= 17 ? crtc[index] : 255;
            case 10:
                return (horizontal >= crtc[1] || row >= crtc[6] || adjust > 0 ? 1 : 0)
                        | (vsync > 0 ? 8 : 0);
            default:
                return 255;
        }
    }

    void writePort(int port, int value) {
        if ((port & 0xfff0) != 0x3d0) return;
        value &= 255;
        switch (port & 15) {
            case 0:
            case 2:
            case 4:
            case 6:
                index = value & 31;
                break;
            case 1:
            case 3:
            case 5:
            case 7:
                int[] masks = {
                    255, 255, 255, 255, 127, 31, 127, 127, 3, 31, 127, 31, 63, 255, 63, 255, 63, 255
                };
                if (index < 18) crtc[index] = value & masks[index];
                break;
            case 8:
                mode = value & 63;
                break;
            case 9:
                colour = value & 63;
                break;
        }
    }

    void biosMode(int value) {
        switch (value & 127) {
            case 0:
            case 1:
                mode = 0x28;
                crtc[0] = 56;
                crtc[1] = 40;
                crtc[2] = 45;
                crtc[9] = 7;
                crtc[4] = 31;
                crtc[5] = 6;
                crtc[6] = 25;
                crtc[7] = 28;
                break;
            case 2:
            case 3:
                mode = 0x29;
                crtc[0] = 113;
                crtc[1] = 80;
                crtc[2] = 90;
                crtc[9] = 7;
                crtc[4] = 31;
                crtc[5] = 6;
                crtc[6] = 25;
                crtc[7] = 28;
                break;
            case 4:
            case 5:
            case 6:
                mode = (value & 127) == 6 ? 0x1a : (value & 127) == 5 ? 0x0e : 0x0a;
                crtc[0] = 56;
                crtc[1] = 40;
                crtc[2] = 45;
                crtc[9] = 1;
                crtc[4] = 127;
                crtc[5] = 6;
                crtc[6] = 100;
                crtc[7] = 112;
                colour = (value & 127) == 6 ? 15 : 0;
                break;
            default:
                break;
        }
    }

    void advance(long cycles, long cpuClock) {
        long step = (14_318_180L << 32) / Math.max(1, cpuClock);
        fraction += step * cycles;
        int dotsPerChar = (mode & 1) != 0 ? 8 : 16;
        long quantum = (long) dotsPerChar << 32;
        while (fraction >= quantum) {
            fraction -= quantum;
            character();
            dotsPerChar = (mode & 1) != 0 ? 8 : 16;
            quantum = (long) dotsPerChar << 32;
        }
    }

    private void character() {
        if (horizontal == 0) {
            if (row == crtc[7] && scan == 0 && adjust == 0) {
                vsync = 16;
                if (lineY > 0) {
                    System.arraycopy(drawing, 0, completed, 0, drawing.length);
                    completedFirst = activeFirst < LINES ? activeFirst : 38;
                    completedLast = Math.max(completedFirst + 199, activeLast);
                    frames++;
                }
                lineY = 0;
                activeFirst = LINES;
                activeLast = 0;
            }
            Arrays.fill(lineBuffer, RGB[colour & 15]);
            lineSyncDots = -1;
        }
        if (horizontal == crtc[2]) lineSyncDots = lineDots;
        boolean display = row < crtc[6] && adjust == 0;
        if (display && horizontal < crtc[1] && lineY < LINES) {
            activeFirst = Math.min(activeFirst, lineY);
            activeLast = lineY;
            drawCharacter();
        }
        // A mid-line 40/80-column switch changes future character duration,
        // not the position of pixels already scanned out.
        lineDots += (mode & 1) != 0 ? 8 : 16;
        if (horizontal == crtc[0]) {
            finishLine();
            horizontal = 0;
            lineDots = 0;
            lineY++;
            if (lineY >= LINES) lineY = 0;
            if (vsync > 0) vsync--;
            if (adjust > 0) {
                if (--adjust == 0) restart();
            } else if (scan == crtc[9]) {
                scan = 0;
                rowAddress = (rowAddress + crtc[1]) & 16383;
                int old = row;
                row = (row + 1) & 127;
                if (old == crtc[4]) {
                    adjust = crtc[5];
                    if (adjust == 0) restart();
                }
            } else scan = (scan + 1) & 31;
        } else horizontal = (horizontal + 1) & 255;
    }

    private void finishLine() {
        if (lineY >= LINES) return;
        // The monitor locks to HSYNC, not to the CRTC character-counter reset.
        // Retain the complete line until its sync edge is known, including pixels
        // beyond the viewport which may move into view after a clock change.
        int offset = lineSyncDots < 0 ? 0 : lineSyncDots - 720;
        int base = lineY * WIDTH;
        for (int x = 0; x < WIDTH; x++) {
            int source = x + offset;
            drawing[base + x] =
                    source >= 0 && source < lineBuffer.length
                            ? lineBuffer[source]
                            : RGB[colour & 15];
        }
    }

    private void restart() {
        row = scan = 0;
        rowAddress = ((crtc[12] << 8) | crtc[13]) & 16383;
    }

    private void drawCharacter() {
        int width = (mode & 1) != 0 ? 8 : 16, x = 40 + lineDots;
        if (x >= lineBuffer.length) return;
        int ma = (rowAddress + horizontal) & 16383, base = x;
        if ((mode & 8) == 0) {
            Arrays.fill(lineBuffer, base, Math.min(base + width, lineBuffer.length), RGB[0]);
            return;
        }
        int ra = (crtc[8] & 3) == 3 ? ((scan << 1) | (frames & 1)) : scan;
        if ((mode & 2) == 0) {
            int c = ram[(ma << 1) & 16383] & 255, attr = ram[((ma << 1) + 1) & 16383] & 255;
            int fg = attr & 15, bg = (attr >>> 4) & ((mode & 32) != 0 ? 7 : 15);
            int bits = font[c * 8 + (ra & 7)] & 255;
            if ((mode & 32) != 0 && (attr & 128) != 0 && (frames & 16) != 0) bits = 0;
            int cursor = ((crtc[14] << 8) | crtc[15]) & 16383;
            int cursorMode = crtc[10] & 0x60;
            if (ma == cursor
                    && cursorMode != 0x20
                    && ra >= (crtc[10] & 31)
                    && ra <= (crtc[11] & 31)
                    && (cursorMode == 0 || (frames & (cursorMode == 0x60 ? 32 : 16)) == 0))
                bits = 255;
            int scale = width / 8;
            for (int i = 0; i < width && x + i < lineBuffer.length; i++)
                lineBuffer[base + i] = RGB[(bits & (128 >>> (i / scale))) != 0 ? fg : bg];
        } else {
            int addr = ((ma << 1) & 8191) | ((ra & 1) << 13);
            int data = ((ram[addr] & 255) << 8) | (ram[(addr + 1) & 16383] & 255);
            if ((mode & 16) != 0) {
                for (int i = 0; i < 16 && x + i < lineBuffer.length; i++)
                    lineBuffer[base + i] = RGB[(data & (0x8000 >>> i)) != 0 ? colour & 15 : 0];
            } else {
                for (int i = 0; i < 16 && x + i < lineBuffer.length; i++) {
                    int pixel = (data >>> (14 - (i / 2) * 2)) & 3;
                    int col;
                    if (pixel == 0) col = colour & 15;
                    else {
                        col =
                                (mode & 4) != 0
                                        ? (pixel == 1 ? 3 : pixel == 2 ? 4 : 7)
                                        : (colour & 32) != 0 ? (pixel * 2 + 1) : (pixel * 2);
                        if ((colour & 16) != 0) col |= 8;
                    }
                    lineBuffer[base + i] = RGB[col];
                }
            }
        }
    }

    void render(int[] pixels, int hostWidth, int hostHeight) {
        Arrays.fill(pixels, RGB[colour & 15]);
        int height = Math.max(240, Math.min(280, completedLast - completedFirst + 41));
        int top = Math.max(0, completedFirst - 20),
                left = (hostWidth - WIDTH) / 2,
                dy = (hostHeight - height * 2) / 2;
        int[] source = frames == 0 ? drawing : completed;
        for (int y = 0; y < height && top + y < LINES; y++)
            for (int sy = 0; sy < 2; sy++) {
                int targetY = dy + y * 2 + sy;
                if (targetY < 0 || targetY >= hostHeight) continue;
                int count = Math.min(WIDTH, hostWidth - Math.max(0, left));
                if (count > 0)
                    System.arraycopy(
                            source,
                            (top + y) * WIDTH + Math.max(0, -left),
                            pixels,
                            targetY * hostWidth + Math.max(0, left),
                            count);
            }
    }

    String text() {
        StringBuilder b = new StringBuilder();
        int start = ((crtc[12] << 8) | crtc[13]) * 2;
        for (int i = 0; i < 2000; i++) {
            int c = read(start + i * 2);
            b.append(c >= 32 && c < 127 ? (char) c : ' ');
            if (i % 80 == 79) b.append('|');
        }
        return b.toString();
    }
}
