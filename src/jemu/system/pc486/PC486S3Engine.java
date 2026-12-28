/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Synchronous 8514-compatible register interface used by Trio display drivers.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.util.Arrays;

/** Synchronous 8514-compatible register interface used by Trio display drivers. */
final class PC486S3Engine {
    private final byte[] vram;
    private final int[] reg = new int[32], multi = new int[16];
    private int pitch = 1024, bytesPerPixel = 1;
    private int hostPixel;
    private int hostX, hostY, hostW, hostH, hostDX, hostDY, hostRow, hostByte, hostStride;
    private boolean hostMono, hostActive;
    private int monoCount, monoLastPort, monoBusBytes;
    private final int[] monoBytes = new int[4];
    private boolean dirty;

    boolean consumeDirty() {
        flushMono();
        boolean value = dirty;
        dirty = false;
        return value;
    }

    PC486S3Engine(byte[] memory) {
        vram = memory;
        reset();
    }

    void reset() {
        Arrays.fill(reg, 0);
        Arrays.fill(multi, 0);
        reg[10] = reg[11] = -1;
        multi[3] = multi[4] = 4095;
        hostActive = false;
        monoCount = 0;
        bytesPerPixel = 1;
    }

    void setPitch(int value) {
        pitch = value;
    }

    void setFormat(int width, int bytes) {
        pitch = width;
        bytesPerPixel = bytes;
    }

    private int index(int port) {
        return ((port & 0xfc00) - 0x8000) >>> 10;
    }

    private int packedPort(int p) {
        int base = p & 0xfffe, port;
        switch (base) {
            case 0x8100:
                port = 0x82e8;
                break;
            case 0x8102:
                port = 0x86e8;
                break;
            case 0x8108:
                port = 0x8ae8;
                break;
            case 0x810a:
                port = 0x8ee8;
                break;
            case 0x8110:
                port = 0x92e8;
                break;
            case 0x8118:
                port = 0x9ae8;
                break;
            case 0x8120:
                port = 0xa2e8;
                break;
            case 0x8122:
                port = 0xa2ea;
                break;
            case 0x8124:
                port = 0xa6e8;
                break;
            case 0x8126:
                port = 0xa6ea;
                break;
            case 0x8128:
                port = 0xaae8;
                break;
            case 0x812a:
                port = 0xaaea;
                break;
            case 0x812c:
                port = 0xaee8;
                break;
            case 0x812e:
                port = 0xaeea;
                break;
            case 0x8130:
                port = 0xb2e8;
                break;
            case 0x8132:
                port = 0xb2ea;
                break;
            case 0x8134:
                port = 0xb6e8;
                break;
            case 0x8136:
                port = 0xbae8;
                break;
            case 0x814a:
                port = 0x96e8;
                break;
            default:
                return p;
        }
        return port | (p & 1);
    }

    private int packedMulti(int p) {
        switch (p & 0xfffe) {
            case 0x8138:
                return 1;
            case 0x813a:
                return 2;
            case 0x813c:
                return 3;
            case 0x813e:
                return 4;
            case 0x8140:
                return 10;
            case 0x8142:
                return 13;
            case 0x8144:
                return 14;
            case 0x8146:
                return 15;
            case 0x8148:
                return 0;
            default:
                return -1;
        }
    }

    int read(int port) {
        flushMono();
        int special = packedMulti(port);
        if (special >= 0) return (multi[special] >>> ((port & 1) * 8)) & 255;
        port = packedPort(port);
        int p = port & 0xfffe, v;
        if (p == 0x9ae8) v = 0x400; // completed engine, FIFO empty
        else if (p == 0xbee8) v = multi[(multi[15]) & 15];
        else {
            int i = index(p);
            v = i < reg.length ? reg[i] : 0;
        }
        if (p >= 0xa2e8 && p <= 0xb2ea) {
            int shift = colorShift(port);
            int value = shift < 0 ? 0 : (v >>> shift) & 255;
            colorWordComplete(port);
            return value;
        }
        return (v >>> ((port & 1) * 8)) & 255;
    }

    void write(int port, int value) {
        if (port < 0x8000 || (port & 0xfffc) == 0xe2e8) {
            transferByte(port, value);
            return;
        }
        flushMono();
        int special = packedMulti(port);
        if (special >= 0) {
            int shift = (port & 1) * 8;
            multi[special] = (multi[special] & ~(255 << shift)) | ((value & 255) << shift);
            return;
        }
        port = packedPort(port);
        int i = index(port);
        if (i >= reg.length) return;
        if (port >= 0xa2e8 && port <= 0xb2eb) {
            int shift = colorShift(port);
            if (shift >= 0) reg[i] = (reg[i] & ~(255 << shift)) | ((value & 255) << shift);
            colorWordComplete(port);
            return;
        }
        int shift = ((port >= 0xa2e8 && port <= 0xb2eb) ? port & 3 : port & 1) * 8;
        reg[i] = (reg[i] & ~(255 << shift)) | ((value & 255) << shift);
        if ((port & 1) == 0) return;
        int p = port & 0xfffe;
        if (p == 0xbee8) {
            int val = reg[i];
            multi[val >>> 12] = val & 4095;
        }
        if (p == 0x9ae8) execute(reg[i]);
    }

    private int r(int port) {
        return reg[index(port)];
    }

    private int colorShift(int port) {
        if ((multi[14] & 0x200) != 0) return (port & 3) * 8;
        if (bytesPerPixel == 4) {
            return (port & 1) * 8 + ((multi[14] & 0x10) != 0 ? 16 : 0);
        }
        return (port & 2) != 0 ? -1 : (port & 1) * 8;
    }

    private void colorWordComplete(int port) {
        if ((port & 1) != 0 && (multi[14] & 0x200) == 0 && ((port & 2) == 0 || bytesPerPixel == 4))
            multi[14] ^= 0x10;
    }

    private int mix(int source, int dest, int operation) {
        switch (operation & 15) {
            case 0:
                return ~dest;
            case 1:
                return 0;
            case 2:
                return -1;
            case 3:
                return dest;
            case 4:
                return ~source;
            case 5:
                return source ^ dest;
            case 6:
                return ~(source ^ dest);
            case 7:
                return source;
            case 8:
                return ~(source & dest);
            case 9:
                return ~source | dest;
            case 10:
                return source | ~dest;
            case 11:
                return source | dest;
            case 12:
                return source & dest;
            case 13:
                return source & ~dest;
            case 14:
                return ~source & dest;
            default:
                return ~(source | dest);
        }
    }

    private void pixel(int x, int y, int sx, int sy) {
        boolean foreground = true;
        if ((multi[10] & 0xc0) == 0xc0) {
            int mask = r(0xaee8) & (bytesPerPixel == 4 ? -1 : (1 << (bytesPerPixel * 8)) - 1);
            foreground = (readPixel((sy * pitch + sx) * bytesPerPixel) & mask) == mask;
        }
        pixel(x, y, sx, sy, foreground, 0);
    }

    private void pixel(int x, int y, int sx, int sy, boolean foreground, int cpu) {
        if (x < multi[2] || x > multi[4] || y < multi[1] || y > multi[3]) return;
        int addr = ((y * pitch + x) * bytesPerPixel) & (vram.length - 1),
                m = r(foreground ? 0xbae8 : 0xb6e8),
                source;
        switch ((m >>> 5) & 3) {
            case 0:
                source = r(0xa2e8);
                break;
            case 1:
                source = r(0xa6e8);
                break;
            case 3:
                source = readPixel((sy * pitch + sx) * bytesPerPixel);
                break;
            default:
                source = cpu;
        }
        int mask = r(0xaae8), dest = readPixel(addr);
        int value = (dest & ~mask) | (mix(source, dest, m) & mask);
        for (int b = 0; b < bytesPerPixel; b++) {
            int a = (addr + b) & (vram.length - 1), v = (value >>> (b * 8)) & 255;
            if (v != (vram[a] & 255)) {
                vram[a] = (byte) v;
                dirty = true;
            }
        }
    }

    private int readPixel(int addr) {
        int value = 0;
        for (int b = 0; b < bytesPerPixel; b++)
            value |= (vram[(addr + b) & (vram.length - 1)] & 255) << (b * 8);
        return value;
    }

    // CPU accesses may be narrower than CMD's maximum transfer bus width.
    // Keep each actual access together so padding is discarded at its end,
    // rather than consuming the following row as padding (Win95 icon masks).
    private void transferByte(int port, int value) {
        if (!hostActive) return;
        if (!hostMono) {
            transfer(value);
            return;
        }
        if (monoCount > 0 && port != monoLastPort + 1) flushMono();
        if (!hostActive) return;
        monoBytes[monoCount++] = value;
        monoLastPort = port;
        if (monoCount == monoBusBytes) flushMono();
    }

    private void flushMono() {
        int count = monoCount;
        monoCount = 0;
        for (int b = 0; b < count && hostActive; b++) {
            int value = monoBytes[b];
            for (int bit = 0; bit < 8; bit++) {
                int col = hostByte * 8 + bit;
                if (col < hostW)
                    pixel(
                            hostX + col * hostDX,
                            hostY + hostRow * hostDY,
                            0,
                            0,
                            (value & (128 >>> bit)) != 0,
                            0);
            }
            if (++hostByte * 8 >= hostW) {
                hostByte = 0;
                if (++hostRow >= hostH) hostActive = false;
                break; // Remaining bits/bytes belong to this access's padding.
            }
        }
    }

    private void transfer(int value) {
        if (!hostActive) return;
        if (hostMono) {
            for (int bit = 0; bit < 8; bit++) {
                int col = hostByte * 8 + bit;
                if (col < hostW)
                    pixel(
                            hostX + col * hostDX,
                            hostY + hostRow * hostDY,
                            0,
                            0,
                            (value & (128 >>> bit)) != 0,
                            0);
            }
        } else if (hostByte < hostW * bytesPerPixel) {
            int component = hostByte % bytesPerPixel;
            if (component == 0) hostPixel = 0;
            hostPixel |= (value & 255) << (component * 8);
            if (component == bytesPerPixel - 1)
                pixel(
                        hostX + (hostByte / bytesPerPixel) * hostDX,
                        hostY + hostRow * hostDY,
                        0,
                        0,
                        true,
                        hostPixel);
        }
        if (++hostByte >= hostStride) {
            hostByte = 0;
            if (++hostRow >= hostH) hostActive = false;
        }
    }

    private static final boolean TRACE = Boolean.getBoolean("jemu.pc486.s3.trace");
    private int traceCount;

    private void execute(int cmd) {
        if (bytesPerPixel == 4 && (multi[14] & 0x200) == 0) multi[14] &= ~0x10;
        if (TRACE && traceCount++ < Integer.getInteger("jemu.pc486.s3.traceLimit", 120))
            System.err.printf(
                    "S3CMD %04X %s MULTI %s%n", cmd, Arrays.toString(reg), Arrays.toString(multi));
        int op = cmd & 0xe000;
        if (op == 0) return;
        int x = r(0x86e8) & 4095,
                y = r(0x82e8) & 4095,
                w = (r(0x96e8) & 4095) + 1,
                h = (multi[0] & 4095) + 1;
        int dx = (cmd & 0x20) != 0 ? 1 : -1, dy = (cmd & 0x80) != 0 ? 1 : -1;
        if ((cmd & 0x100) != 0 && op == 0x4000) {
            hostX = x;
            hostY = y;
            hostW = w;
            hostH = h;
            hostDX = dx;
            hostDY = dy;
            hostRow = hostByte = 0;
            hostMono = (multi[10] & 0xc0) == 0x80;
            int align = (cmd & 0x400) != 0 ? 4 : (cmd & 0x200) != 0 ? 2 : 1;
            int bytes = hostMono ? (w + 7) / 8 : w * bytesPerPixel;
            monoBusBytes = align;
            monoCount = 0;
            hostStride = ((bytes + align - 1) / align) * align;
            hostActive = true;
            return;
        }
        if (op == 0x4000 || op == 0xc000 || op == 0xe000) {
            boolean blit = op != 0x4000, pattern = op == 0xe000;
            int tx = blit ? (r(0x8ee8) & 4095) : x, ty = blit ? (r(0x8ae8) & 4095) : y;
            if ((cmd & 0x10) != 0)
                for (int row = 0; row < h; row++)
                    for (int col = 0; col < w; col++) {
                        int px = (tx + col * dx) & 4095, py = (ty + row * dy) & 4095;
                        pixel(
                                px,
                                py,
                                pattern ? x + (px & 7) : x + col * dx,
                                pattern ? y + (py & 7) : y + row * dy);
                    }
            if (blit) {
                reg[index(0x8ee8)] = tx;
                reg[index(0x8ae8)] = (ty + h * dy) & 4095;
            } else reg[index(0x82e8)] = (y + h * dy) & 4095;
        }
    }
}
