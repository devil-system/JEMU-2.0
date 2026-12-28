/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      PowerGraph CPC bus adapter.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import java.util.Arrays;
import java.util.ArrayDeque;
import jemu.system.msx2.V9990;

/**
 * PowerGraph CPC bus adapter. Register, palette and VRAM storage reuse JEMU's V9990 core; CPC pixel
 * addressing and transfers follow JAMSI's PowerGraph.
 */
public final class CPCV9990 extends V9990 {
    private static final int[] MAP_RG = {0, 4, 9, 13, 18, 22, 27, 31}, MAP_B = {0, 11, 21, 31};
    private java.awt.image.BufferedImage nativeImage;
    private int[] nativeColors = new int[0];
    private final int[] spriteColumns = new int[16],
            spriteAttributes = new int[16],
            spriteAddresses = new int[16];
    private int cachedSpriteY = -1, spriteCount;
    private boolean enabled;
    private int selected = 255,
            output,
            ticks,
            transfer,
            tx,
            ty,
            remainingX,
            remainingY,
            lowByte = -1;
    private final ArrayDeque<Integer> reads = new ArrayDeque<Integer>();

    public void setEnabled(boolean value) {
        enabled = value;
        if (!value) reset();
    }

    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public void reset() {
        super.reset();
        selected = 255;
        output = ticks = transfer = 0;
        lowByte = -1;
        if (reads != null) reads.clear();
    }

    @Override
    public boolean isOutputActive() {
        return enabled && !softResetON && dispEnabled;
    }

    public static int transform(int address) {
        address &= VRAM_LIMIT;
        return ((address & 1) << 18) | ((address & 0x7fffe) >>> 1);
    }

    public String getModeName() {
        if ((regs[6] & 0xc0) == 0) return "P1";
        if ((regs[6] & 0xc0) == 0x40) return "P2";
        boolean mcs = (status & 4) != 0;
        switch (regs[6] & 0x30) {
            case 0x10:
                return mcs ? "B2" : "B3";
            case 0x20:
                return mcs ? "B4" : "B7";
            default:
                return mcs ? "B0" : "B1";
        }
    }

    public int cpuAddress(int address) {
        address &= VRAM_LIMIT;
        String m = getModeName();
        if (m.equals("P1")) return address;
        if (m.equals("P2") && address >= 0x78000)
            return address < 0x7c000 ? address - 0x3c000 : address;
        return transform(address);
    }

    private int word(int reg) {
        return regs[reg] | regs[reg + 1] << 8;
    }

    private int width() {
        return 256 << ((regs[6] >>> 2) & 3);
    }

    private int depth() {
        return 2 << (regs[6] & 3);
    }

    private int address(int reg) {
        return (word(reg) | (regs[reg + 2] & 7) << 16) & VRAM_LIMIT;
    }

    private void advanceAddress(int reg) {
        if ((regs[reg + 2] & 128) == 0) {
            int a = (address(reg) + 1) & VRAM_LIMIT;
            regs[reg] = a & 255;
            regs[reg + 1] = a >>> 8 & 255;
            regs[reg + 2] = (regs[reg + 2] & 128) | (a >>> 16);
        }
    }

    @Override
    public int readPort(int port) {
        if (!enabled) return 255;
        switch (port & 15) {
            case 0:
                {
                    int result = vramReadData;
                    advanceAddress(3);
                    vramReadData = vram[cpuAddress(address(3))] & 255;
                    return result;
                }
            case 2:
                {
                    if (reads.isEmpty()) return 255;
                    int b = reads.removeFirst();
                    if (reads.isEmpty()) finish();
                    return b;
                }
            case 3:
                {
                    int i = selected & 63;
                    int r =
                            softResetON
                                            || i <= 5
                                            || i == 13
                                            || i == 14
                                            || i == 28
                                            || i >= 29 && i <= 52
                                    ? 255
                                    : regs[i];
                    if ((selected & 64) == 0) selected = (selected & 192) | ((selected + 1) & 63);
                    return r;
                }
            case 5:
                return status & 0x97
                        | (ticks % 80000 >= 68000 ? 64 : 0)
                        | (ticks % 256 < 36 || ticks % 256 >= 220 ? 32 : 0);
            case 15:
                return output;
            default:
                return super.readPort(port);
        }
    }

    @Override
    public void writePort(int port, int value) {
        if (!enabled) return;
        value &= 255;
        switch (port & 15) {
            case 0:
                if (!softResetON) {
                    vram[cpuAddress(address(0))] = (byte) value;
                    advanceAddress(0);
                }
                break;
            case 2:
                commandData(value);
                break;
            case 3:
                setRegister(selected & 63, value);
                if ((selected & 128) == 0) selected = (selected & 192) | ((selected + 1) & 63);
                break;
            case 4:
                selected = value;
                break;
            case 7:
                {
                    boolean reset = (value & 2) != 0;
                    if (reset && !softResetON) {
                        Arrays.fill(regs, 0);
                        status = interruptFlags = transfer = 0;
                        reads.clear();
                        dispEnabled = false;
                    }
                    softResetON = reset;
                    status = (status & ~4) | ((value & 1) != 0 ? 4 : 0);
                    break;
                }
            case 15:
                output = value;
                break;
            default:
                super.writePort(port, value);
                break;
        }
    }

    @Override
    public void setRegister(int reg, int value) {
        if (reg >= 53 || reg >= 29 && reg <= 31) return;
        if (reg == 52) {
            regs[reg] = value;
            start(value >>> 4);
            return;
        }
        super.setRegister(reg, value);
        if (reg == 5) vramReadData = vram[cpuAddress(address(3))] & 255;
        if (reg == 19 || reg == 20) scrollX = regs[19] + regs[20] * 8;
        if (reg == 23 || reg == 24) scrollXB = regs[23] + regs[24] * 8;
    }

    @Override
    public void cycle() {
        if (!enabled) return;
        ticks = (ticks + 4) % 80000;
        if (ticks == 68000) interruptFlags |= 1;
        if (ticks % 256 == 0 && ticks / 256 == ((word(10)) & 1023)) interruptFlags |= 2;
    }

    public boolean irqPending() {
        return enabled && (interruptFlags & regs[9] & 7) != 0;
    }

    public int getPixel(int x, int y) {
        x = Math.floorMod(x, width());
        int b = depth(), a = transform(((y & 4095) * width() + x) * b / 8), v = vram[a] & 255;
        return b == 16
                ? v | ((vram[a ^ 0x40000] & 255) << 8)
                : b == 8
                        ? v
                        : b == 4 ? v >>> (x % 2 == 0 ? 4 : 0) & 15 : v >>> (6 - 2 * (x & 3)) & 3;
    }

    private void setPixel(int x, int y, int source) {
        x = Math.floorMod(x, width());
        int b = depth(), max = b == 16 ? 65535 : (1 << b) - 1, d = getPixel(x, y), log = regs[45];
        source &= max;
        if ((log & 16) != 0 && source == 0) return;
        int result = 0;
        for (int bit = 0; bit < b; bit++)
            result |= ((log >>> (((source >>> bit & 1) << 1) | (d >>> bit & 1))) & 1) << bit;
        int a = transform(((y & 4095) * width() + x) * b / 8), wm = word(46);
        if (b == 16) {
            vram[a] = (byte) ((vram[a] & ~wm) | (result & wm & 255));
            a ^= 0x40000;
            vram[a] = (byte) ((vram[a] & ~(wm >>> 8)) | ((result >>> 8) & (wm >>> 8)));
        } else {
            int shift = b == 8 ? 0 : b == 4 ? (x % 2 == 0 ? 4 : 0) : 6 - 2 * (x & 3);
            int mask = (max << shift) & ((a & 0x40000) != 0 ? wm >>> 8 : wm & 255);
            vram[a] = (byte) ((vram[a] & ~mask) | ((result << shift) & mask));
        }
    }

    private int nx() {
        return (word(40) & 4095) == 0 ? 2048 : word(40) & 4095;
    }

    private int ny() {
        return (word(42) & 4095) == 0 ? 4096 : word(42) & 4095;
    }

    private int dx() {
        return (regs[44] & 4) != 0 ? -1 : 1;
    }

    private int dy() {
        return (regs[44] & 8) != 0 ? -1 : 1;
    }

    private void finish() {
        transfer = 0;
        status &= ~129;
        interruptFlags |= 4;
    }

    private void advance() {
        tx += dx();
        if (--remainingX == 0) {
            remainingX = nx();
            tx = word(36) & 2047;
            ty += dy();
            if (--remainingY == 0) finish();
        }
    }

    private void commandData(int value) {
        if (transfer == 0) return;
        if (transfer == 5) {
            for (int i = 7; i >= 0 && transfer != 0; i--) {
                setPixel(tx, ty, ((value >>> i) & 1) != 0 ? word(48) : word(50));
                advance();
            }
        } else if (depth() == 16) {
            if (lowByte < 0) lowByte = value;
            else {
                setPixel(tx, ty, lowByte | value << 8);
                lowByte = -1;
                advance();
            }
        } else
            for (int shift = 8 - depth(); shift >= 0 && transfer != 0; shift -= depth()) {
                setPixel(tx, ty, value >>> shift);
                advance();
            }
    }

    private int linear(int reg) {
        return (regs[reg] | ((word(reg + 2) & 2047) << 8)) & VRAM_LIMIT;
    }

    private void start(int op) {
        status = (status & ~16) | 1;
        reads.clear();
        transfer = 0;
        lowByte = -1;
        int sx = word(32) & 2047, sy = word(34) & 4095, ex = word(36) & 2047, ey = word(38) & 4095;
        if (op == 1 || op == 5) {
            transfer = op;
            tx = ex;
            ty = ey;
            remainingX = nx();
            remainingY = ny();
            status |= 128;
            return;
        }
        if (op == 14) {
            setPixel(ex, ey, word(48));
            finish();
            return;
        }
        if (op == 10) {
            int count = linear(40);
            if (count == 0) count = VRAM_SIZE;
            int s = linear(32), d = linear(36);
            for (int i = 0; i < count; i++)
                vram[transform(d + i * dx())] = vram[transform(s + i * dx())];
            finish();
            return;
        }
        if (op == 8 || op == 7) {
            transfer = op == 7 ? 5 : 1;
            tx = ex;
            ty = ey;
            remainingX = nx();
            remainingY = ny();
            int a = linear(32);
            while (transfer != 0) commandData(vram[transform(a++)] & 255);
            return;
        }
        if (op == 11) {
            int major = nx(), minor = word(42) & 4095, error = major / 2;
            for (int i = 0; i <= major; i++) {
                setPixel(ex, ey, word(48));
                if ((regs[44] & 1) != 0) ey += dy();
                else ex += dx();
                error -= minor;
                if (error < 0) {
                    error += major;
                    if ((regs[44] & 1) != 0) ex += dx();
                    else ey += dy();
                }
            }
            finish();
            return;
        }
        if (op == 12) {
            int x = sx;
            for (int i = 0; i < width(); i++, x += dx())
                if ((getPixel(x, sy) == (word(48) & ((1 << depth()) - 1)))
                        == ((regs[44] & 2) == 0)) {
                    regs[53] = x & 255;
                    regs[54] = x >>> 8 & 7;
                    status |= 16;
                    break;
                }
            finish();
            return;
        }
        if (op == 13) {
            int p = getPixel(sx, sy);
            reads.add(p & 255);
            if (depth() == 16) reads.add(p >>> 8);
            status |= 128;
            return;
        }
        if (op != 2 && op != 4 && op != 3 && op != 9) {
            finish();
            return;
        }
        int packed = 0, bits = 0, a = linear(36);
        for (int y = 0; y < ny(); y++)
            for (int x = 0; x < nx(); x++) {
                int p = op == 2 ? word(48) : getPixel(sx + x * dx(), sy + y * dy());
                if (op == 2 || op == 4) setPixel(ex + x * dx(), ey + y * dy(), p);
                else if (depth() == 16) {
                    if (op == 9) {
                        vram[transform(a++)] = (byte) p;
                        vram[transform(a++)] = (byte) (p >>> 8);
                    } else {
                        reads.add(p & 255);
                        reads.add(p >>> 8);
                    }
                } else {
                    packed = (packed << depth()) | p;
                    bits += depth();
                    if (bits == 8) {
                        if (op == 9) vram[transform(a++)] = (byte) packed;
                        else reads.add(packed & 255);
                        packed = bits = 0;
                    }
                }
            }
        if (bits > 0) {
            packed <<= 8 - bits;
            if (op == 9) vram[transform(a)] = (byte) packed;
            else reads.add(packed & 255);
        }
        if (op == 3) status |= 128;
        else finish();
    }

    private int expand(int n) {
        n &= 31;
        return n << 3 | n >>> 2;
    }

    private int rgb(int r, int g, int b) {
        return 0xff000000 | expand(r) << 16 | expand(g) << 8 | expand(b);
    }

    private int color(int x, int y) {
        int p = getPixel(x, y), b = depth();
        if (b == 16) return rgb(p >>> 5, p >>> 10, p);
        if (b == 8) {
            int c = regs[13] >>> 6;
            if (c == 0) return paletteValues[p & 63];
            if (c == 1) {
                return rgb(MAP_RG[p >>> 2 & 7], MAP_RG[p >>> 5 & 7], MAP_B[p & 3]);
            }
            return rgb(p >>> 3, p >>> 3, p >>> 3);
        }
        boolean hires = getModeName().equals("B4") || getModeName().equals("B7");
        int base =
                b == 4
                        ? (hires ? (regs[13] & 3) * 16 + (x % 2) * 32 : (regs[13] & 15) * 16)
                        : (hires ? (regs[13] & 7) * 4 + (x % 2) * 32 : (regs[13] & 15) * 4);
        return paletteValues[(base + p) & 63];
    }

    private int layer(boolean a, int x, int y) {
        x &= 511;
        y &= 511;
        int table = (a ? 0x7c000 : 0x7e000) + ((y / 8) * 64 + x / 8) * 2;
        int pattern = (vram[table] & 255) | ((vram[table + 1] & 31) << 8),
                addr =
                        (a ? 0 : 0x40000)
                                + (pattern / 32) * 1024
                                + (y & 7) * 128
                                + (pattern & 31) * 4
                                + (x & 7) / 2;
        int p = vram[addr & VRAM_LIMIT] & 255;
        return p >>> (x % 2 == 0 ? 4 : 0) & 15;
    }

    private int p1(int x, int y) {
        int px = (regs[27] & 3) == 0 ? 256 : (regs[27] & 3) * 64,
                py = (regs[27] & 12) == 0 ? 256 : (regs[27] & 12) * 16;
        int a = layer(true, x + scrollX, rolledY(y, 511)),
                b = layer(false, x + scrollXB, y + scrollYB),
                front = x < px && y < py ? a : b,
                back = x < px && y < py ? b : a;
        int pa = (regs[13] & 3) * 16,
                pb = (regs[13] & 12) * 4,
                fp = x < px && y < py ? pa : pb,
                bp = x < px && y < py ? pb : pa;
        int c =
                front != 0
                        ? paletteValues[(fp + front) & 63]
                        : back != 0 ? paletteValues[(bp + back) & 63] : getBackdropColor();
        if (!spritesEnabled) return c;
        if (cachedSpriteY != y) {
            cachedSpriteY = y;
            spriteCount = 0;
            int slots = 0;
            for (int i = 0; i < 125 && slots < 16; i++) {
                int at = 0x3fe00 + i * 4, line = (y - (vram[at] & 255) - 1) & 255;
                if (line >= 16) continue;
                slots++;
                int attr = vram[at + 3] & 255;
                if ((attr & 16) != 0) continue;
                int no = vram[at + 1] & 255;
                spriteColumns[spriteCount] = (vram[at + 2] & 255) | ((attr & 3) << 8);
                spriteAttributes[spriteCount] = attr;
                spriteAddresses[spriteCount] =
                        ((regs[25] & 14) << 14) + 128 * ((no & 240) + line) + 8 * (no & 15);
                spriteCount++;
            }
        }
        for (int i = 0; i < spriteCount; i++) {
            int attr = spriteAttributes[i];
            if ((attr & 32) != 0 && front != 0) continue;
            int col = (x - spriteColumns[i]) & 1023;
            if (col >= 16) continue;
            int p = vram[(spriteAddresses[i] + col / 2) & VRAM_LIMIT] & 255;
            p = p >>> (col % 2 == 0 ? 4 : 0) & 15;
            if (p != 0) return paletteValues[((attr >>> 2 & 48) + p) & 63];
        }
        return c;
    }

    private int rolledY(int y, int max) {
        int mask = (regs[18] >>> 6) == 0 ? max : (regs[18] >>> 6) == 2 ? 511 : 255;
        return (scrollY & ~mask & max) + ((y + scrollY) & mask);
    }

    private int cursor(int background, int x, int y) {
        if (!spritesEnabled) return background;
        for (int i = 0; i < 2; i++) {
            int at = 0x7fe00 + i * 8, attr = vram[transform(at + 6)] & 255;
            if ((attr & 16) != 0 || (attr & 224) == 0) continue;
            int
                    cy =
                            ((vram[transform(at)] & 255) | ((vram[transform(at + 2)] & 1) << 8))
                                    + ((regs[7] & 2) != 0 ? 2 : 1),
                    cx = (vram[transform(at + 4)] & 255) | ((attr & 3) << 8),
                    line = (y - cy) & 511,
                    col = (x - cx) & 1023;
            if (line >= 32 || col >= 32) continue;
            int bits = vram[transform(0x7ff00 + i * 128 + line * 4 + col / 8)] & 255;
            if ((bits & (128 >>> (col & 7))) == 0) continue;
            int cc = attr >>> 6 & 3;
            if (cc == 0) return background ^ 0xffffff;
            int c = paletteValues[((regs[28] << 2) + cc) & 63];
            return (attr & 32) != 0 ? c ^ 0xffffff : c;
        }
        return background;
    }

    private int frameWidth() {
        String m = getModeName();
        return m.equals("P1") || m.equals("B1")
                ? 256
                : m.equals("P2") || m.equals("B3")
                        ? 512
                        : m.equals("B0") ? 192 : m.equals("B2") ? 384 : m.equals("B4") ? 768 : 1024;
    }

    private int frameHeight() {
        String m = getModeName();
        return m.equals("B0") || m.equals("B2") || m.equals("B4") ? 240 : 212;
    }

    private void renderNative() {
        int w = frameWidth(), h = frameHeight();
        String m = getModeName();
        if (nativeColors.length < w * h) nativeColors = new int[w * h];
        cachedSpriteY = -1;
        if (!isOutputActive()) {
            Arrays.fill(nativeColors, 0, w * h, getBackdropColor());
            return;
        }
        if (m.equals("P1")) {
            for (int y = 0; y < h; y++)
                for (int x = 0; x < w; x++) nativeColors[y * w + x] = p1(x, y);
            return;
        }
        // Bitmap geometry and format are constant for this frame. Keep mode-name
        // decoding, pitch and palette selection out of the per-pixel loop.
        int pitch = width(),
                b = depth(),
                format = regs[13] >>> 6,
                sx = Math.floorMod(scrollX, pitch);
        boolean hires = m.equals("B4") || m.equals("B7");
        int base =
                b == 4
                        ? (hires ? (regs[13] & 3) * 16 : (regs[13] & 15) * 16)
                        : (hires ? (regs[13] & 7) * 4 : (regs[13] & 15) * 4);
        for (int y = 0; y < h; y++) {
            int row = (rolledY(y, 8191) & 4095) * pitch, xx = sx;
            for (int x = 0; x < w; x++) {
                int address = transform(((row + xx) * b) / 8), value = vram[address] & 255, c;
                if (b == 16)
                    c =
                            rgb(
                                    (value | ((vram[address ^ 0x40000] & 255) << 8)) >>> 5,
                                    (value | ((vram[address ^ 0x40000] & 255) << 8)) >>> 10,
                                    value);
                else if (b == 8)
                    c =
                            format == 0
                                    ? paletteValues[value & 63]
                                    : format == 1
                                            ? rgb(
                                                    MAP_RG[value >>> 2 & 7],
                                                    MAP_RG[value >>> 5 & 7],
                                                    MAP_B[value & 3])
                                            : rgb(value >>> 3, value >>> 3, value >>> 3);
                else {
                    int pen =
                            b == 4
                                    ? value >>> ((xx & 1) == 0 ? 4 : 0) & 15
                                    : value >>> (6 - 2 * (xx & 3)) & 3;
                    c = paletteValues[(base + pen + (hires ? (xx & 1) * 32 : 0)) & 63];
                }
                nativeColors[y * w + x] = spritesEnabled ? cursor(c, x, y) : c;
                if (++xx == pitch) xx = 0;
            }
        }
    }

    public java.awt.image.BufferedImage renderNativeImage() {
        int w = frameWidth(), h = frameHeight();
        if (nativeImage == null || nativeImage.getWidth() != w || nativeImage.getHeight() != h)
            nativeImage =
                    new java.awt.image.BufferedImage(
                            w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
        nativeColors =
                ((java.awt.image.DataBufferInt) nativeImage.getRaster().getDataBuffer()).getData();
        renderNative();
        return nativeImage;
    }

    public void renderMonitor(int[] target, int outWidth, int outHeight) {
        Arrays.fill(target, getBackdropColor());
        if (!isOutputActive()) return;
        String m = getModeName();
        int w = frameWidth(), h = frameHeight();
        int dw = Math.min(outWidth, w * (m.equals("B0") ? 3 : m.equals("B2") || w <= 256 ? 2 : 1)),
                dh = Math.min(outHeight, h * (outHeight <= 300 ? 1 : 2)),
                left = (outWidth - dw) / 2,
                top = (outHeight - dh) / 2;
        renderNative();
        for (int y = 0; y < dh; y++)
            for (int x = 0; x < dw; x++)
                target[(top + y) * outWidth + left + x] =
                        nativeColors[(y * h / dh) * w + x * w / dw];
    }
}
