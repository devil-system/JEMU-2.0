/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      IBM EGA with the 256 KB expansion and a 5154 digital monitor.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Arrays;

/** IBM EGA with the 256 KB expansion and a 5154 digital monitor. */
final class PC486EGA {
    private static final int WIDTH = 800, HEIGHT = 512;
    private final byte[] rom;
    private final byte[] vram = new byte[256 * 1024];
    private final int[] seq = new int[5],
            gfx = new int[9],
            crtc = new int[25],
            attr = new int[20],
            latch = new int[4];
    private final int[] drawing = new int[WIDTH * HEIGHT], completed = new int[WIDTH * HEIGHT];
    private int seqIndex, gfxIndex, crtcIndex, attrIndex, misc, feature;
    private boolean attrData, paletteEnabled;
    private int horizontal,
            vertical,
            raster,
            rowAddress,
            frames,
            completedWidth = 640,
            completedHeight = 350;
    private long fraction;

    PC486EGA() {
        try (InputStream in = jemu.util.RomFiles.open("/jemu/system/pc486/rom/video/ibm_ega.bin")) {
            if (in == null) throw new IllegalStateException("IBM EGA ROM missing");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] block = new byte[4096];
            int n;
            while ((n = in.read(block)) != -1) out.write(block, 0, n);
            rom = out.toByteArray();
            if (rom.length != 16384 || (rom[0] & 255) != 0x55 || (rom[1] & 255) != 0xaa)
                throw new IllegalStateException("Invalid IBM EGA ROM");
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Cannot load IBM EGA ROM", e);
        }
        reset();
    }

    int romByte(int offset) {
        return offset >= 0 && offset < rom.length ? rom[offset] & 255 : 255;
    }

    void reset() {
        Arrays.fill(vram, (byte) 0);
        Arrays.fill(seq, 0);
        Arrays.fill(gfx, 0);
        Arrays.fill(crtc, 0);
        Arrays.fill(attr, 0);
        Arrays.fill(latch, 0);
        Arrays.fill(drawing, 0xff000000);
        Arrays.fill(completed, 0xff000000);
        seqIndex =
                gfxIndex =
                        crtcIndex =
                                attrIndex =
                                        feature =
                                                horizontal =
                                                        vertical = raster = rowAddress = frames = 0;
        fraction = 0;
        misc = 0xa3;
        attrData = false;
        paletteEnabled = true;
        seq[0] = 3;
        seq[1] = 1;
        seq[2] = 15;
        seq[4] = 6;
        gfx[8] = 255;
        gfx[6] = 4;
        attr[18] = 15;
        for (int i = 0; i < 16; i++) attr[i] = (i & 7) | ((i & 8) != 0 ? 0x38 : 0);
        attr[6] = 0x14;
        completedWidth = 640;
        completedHeight = 350;
    }

    private int offset(int address) {
        if ((misc & 2) == 0) return -1;
        int a = address & 0xfffff;
        switch ((gfx[6] >>> 2) & 3) {
            case 0:
                return a >= 0xa0000 && a < 0xc0000 ? a - 0xa0000 : -1;
            case 1:
                return a >= 0xa0000 && a < 0xb0000 ? a - 0xa0000 : -1;
            case 2:
                return a >= 0xb0000 && a < 0xb8000 ? a - 0xb0000 : -1;
            default:
                return a >= 0xb8000 && a < 0xc0000 ? a - 0xb8000 : -1;
        }
    }

    private int cpuAddress(int offset) {
        int a = offset & 65535;
        if ((gfx[6] & 2) != 0) {
            int low = ((gfx[6] & 12) == 0) ? (offset >>> 16) & 1 : (~misc >>> 5) & 1;
            a = (a & ~1) | low;
        }
        if ((seq[4] & 2) == 0) a &= 16383;
        return a << 2;
    }

    int read(int address) {
        int offset = offset(address);
        if (offset < 0) return 255;
        int a = cpuAddress(offset);
        for (int p = 0; p < 4; p++) latch[p] = vram[a + p] & 255;
        if ((gfx[5] & 8) != 0) {
            int result = 255;
            for (int p = 0; p < 4; p++)
                if ((gfx[7] & (1 << p)) != 0) result &= ~(latch[p] ^ (((gfx[2] >>> p) & 1) * 255));
            return result & 255;
        }
        int plane = gfx[4] & 3;
        if ((gfx[5] & 16) != 0) plane = (plane & 2) | (offset & 1);
        return latch[plane];
    }

    void write(int address, int value) {
        int offset = offset(address);
        if (offset < 0) return;
        int a = cpuAddress(offset), mask = seq[2] & 15;
        if ((seq[4] & 4) == 0) mask &= 5 << (offset & 1);
        int mode = gfx[5] & 3, bitMask = gfx[8], rotate = gfx[3] & 7;
        int rotated = ((value >>> rotate) | (value << (8 - rotate))) & 255;
        for (int p = 0; p < 4; p++)
            if ((mask & (1 << p)) != 0) {
                int data;
                if (mode == 1) data = latch[p];
                else if (mode == 0 || mode == 2) {
                    data =
                            mode == 2
                                    ? ((value >>> p) & 1) * 255
                                    : (gfx[1] & (1 << p)) != 0
                                            ? ((gfx[0] >>> p) & 1) * 255
                                            : rotated;
                    switch ((gfx[3] >>> 3) & 3) {
                        case 1:
                            data &= latch[p];
                            break;
                        case 2:
                            data |= latch[p];
                            break;
                        case 3:
                            data ^= latch[p];
                            break;
                        default:
                            break;
                    }
                    data = (data & bitMask) | (latch[p] & ~bitMask);
                } else continue; // Write mode 3 belongs to VGA, not IBM EGA.
                vram[a + p] = (byte) data;
            }
    }

    private int activeBase() {
        return (misc & 1) != 0 ? 0x3d0 : 0x3b0;
    }

    int readPort(int port) {
        int base = activeBase();
        if (port == base + 10) {
            attrData = false;
            int result = (horizontal > crtc[1] || vertical > displayEnd() ? 1 : 0);
            int vs = syncStart(), length = (crtc[17] & 15) - (vs & 15);
            if (length <= 0) length += 16;
            if (((vertical - vs) & 511) < length) result |= 8;
            // Diagnostic mux samples the actual digital palette output.
            int colour = sampleColour(), select = (attr[18] >>> 4) & 3;
            int bit4 = select == 0 ? 0 : select == 2 ? 1 : 4,
                    bit5 = select == 0 ? 2 : select == 2 ? 3 : 5;
            return result | (((colour >>> bit4) & 1) << 4) | (((colour >>> bit5) & 1) << 5);
        }
        if (port == base + 5) {
            return crtcIndex >= 12 && crtcIndex <= 15
                    ? crtc[crtcIndex]
                    : crtcIndex == 16 || crtcIndex == 17 ? 0 : 255;
        }
        if (port == 0x3c2) return (9 & (8 >>> ((misc >>> 2) & 3))) != 0 ? 16 : 0;
        // Original IBM EGA sequencer, graphics and attribute registers are write-only.
        return 255;
    }

    void writePort(int port, int value) {
        value &= 255;
        int base = activeBase();
        if (port == base + 4) {
            crtcIndex = value & 31;
            return;
        }
        if (port == base + 5) {
            if (crtcIndex < crtc.length) {
                if (crtcIndex < 7 && (crtc[17] & 128) != 0) return;
                if (crtcIndex == 7 && (crtc[17] & 128) != 0) value = (crtc[7] & ~16) | (value & 16);
                crtc[crtcIndex] = value;
            }
            return;
        }
        if (port == base + 10) {
            feature = value & 3;
            return;
        }
        switch (port) {
            case 0x3c0:
            case 0x3c1:
                if (!attrData) {
                    attrIndex = value & 31;
                    paletteEnabled = (value & 32) != 0;
                } else if (attrIndex < attr.length)
                    attr[attrIndex] = value & (attrIndex < 16 || attrIndex == 17 ? 63 : 255);
                attrData = !attrData;
                break;
            case 0x3c2:
                misc = value;
                break;
            case 0x3c4:
                seqIndex = value & 7;
                break;
            case 0x3c5:
                if (seqIndex < seq.length) seq[seqIndex] = value;
                break;
            case 0x3ce:
                gfxIndex = value & 15;
                break;
            case 0x3cf:
                if (gfxIndex < gfx.length) gfx[gfxIndex] = value;
                break;
            default:
                break;
        }
    }

    private int displayEnd() {
        return crtc[18] | ((crtc[7] & 2) << 7);
    }

    private int syncStart() {
        return crtc[16] | ((crtc[7] & 4) << 6);
    }

    private int totalLines() {
        return (crtc[6] | ((crtc[7] & 1) << 8)) + 2;
    }

    private int splitLine() {
        return crtc[24] | ((crtc[7] & 16) << 4);
    }

    private int characterWidth() {
        return ((seq[1] & 1) != 0 ? 8 : 9) * ((seq[1] & 8) != 0 ? 2 : 1);
    }

    void advance(long cycles, long cpuClock) {
        long clock = (misc & 4) != 0 ? 16257000L : 14318180L;
        fraction += ((clock << 32) / Math.max(1, cpuClock)) * cycles;
        long quantum = (long) characterWidth() << 32;
        while (fraction >= quantum) {
            fraction -= quantum;
            character();
            quantum = (long) characterWidth() << 32;
        }
    }

    private void character() {
        boolean drawable = crtc[1] >= 19 && displayEnd() >= 99;
        if (horizontal == 0) {
            if (drawable && vertical == syncStart()) {
                System.arraycopy(drawing, 0, completed, 0, drawing.length);
                completedWidth = Math.min(WIDTH, (crtc[1] + 1) * characterWidth());
                completedHeight = Math.min(HEIGHT, displayEnd() + 1);
                frames++;
            }
            if (drawable && vertical < HEIGHT)
                Arrays.fill(drawing, vertical * WIDTH, (vertical + 1) * WIDTH, rgb(attr[17]));
        }
        if (drawable && vertical <= displayEnd() && vertical < HEIGHT && horizontal <= crtc[1]) {
            int width = characterWidth(), start = horizontal * width, pan = attr[19] & 15;
            if (pan >= 8) pan = 0;
            else if ((seq[1] & 1) == 0) pan++;
            if ((attr[16] & 1) != 0) pan = (attr[19] & 7);
            if ((seq[1] & 8) != 0) pan *= 2;
            for (int i = 0; i < width; i++) {
                int x = start + i - pan;
                if (x >= 0 && x < WIDTH)
                    drawing[vertical * WIDTH + x] = rgb(colourIndex(horizontal, i));
            }
        }
        if (horizontal == crtc[0] + 1) {
            horizontal = 0;
            if (vertical == splitLine()) {
                rowAddress = 0;
                raster = 0;
            } else if (raster == (crtc[9] & 31)) {
                raster = 0;
                rowAddress = (rowAddress + crtc[19] * 2) & 65535;
            } else raster = (raster + 1) & 31;
            vertical = (vertical + 1) & 511;
            if (vertical == totalLines()) {
                vertical = 0;
                raster = crtc[8] & 31;
                rowAddress = ((crtc[12] << 8) | crtc[13]) + ((crtc[8] >>> 5) & 3);
            }
        } else horizontal = (horizontal + 1) & 255;
    }

    private int displayAddress(int ma) {
        int a = ma;
        if ((crtc[23] & 64) == 0)
            a = ((a << 1) & 65535) | ((ma >>> ((crtc[23] & 32) != 0 ? 15 : 13)) & 1);
        if ((crtc[23] & 1) == 0) a = (a & ~0x2000) | ((raster & 1) << 13);
        if ((crtc[23] & 2) == 0) a = (a & ~0x4000) | ((raster & 2) << 13);
        return (a & 65535) << 2;
    }

    private int colourIndex(int column, int dot) {
        if (!paletteEnabled || (seq[0] & 3) != 3 || (seq[1] & 32) != 0 || (crtc[23] & 128) == 0)
            return 0;
        int ma = (rowAddress + column) & 65535,
                a = displayAddress(ma),
                scale = (seq[1] & 8) != 0 ? 2 : 1,
                bit = dot / scale,
                index;
        if ((attr[16] & 1) == 0) {
            int ch = vram[a] & 255, at = vram[a + 1] & 255;
            int bank = (at & 8) != 0 ? (seq[3] >>> 2) & 3 : seq[3] & 3;
            int font = (((bank * 16384 + ch * 32 + raster) & 65535) << 2) | 2;
            int pattern = vram[font] & 255;
            boolean ink =
                    bit < 8
                            ? (pattern & (128 >>> bit)) != 0
                            : (attr[16] & 4) != 0 && ch >= 0xc0 && ch <= 0xdf && (pattern & 1) != 0;
            if ((attr[16] & 8) != 0 && (at & 128) != 0 && (frames & 16) != 0) ink = false;
            int cursor = (crtc[14] << 8) | crtc[15];
            if (ma == cursor
                    && (crtc[10] & 32) == 0
                    && raster >= (crtc[10] & 31)
                    && raster <= (crtc[11] & 31)
                    && (frames & 16) == 0) ink = true;
            index = ink ? at & 15 : (at >>> 4) & ((attr[16] & 8) != 0 ? 7 : 15);
        } else if ((gfx[5] & 32) != 0) {
            int shift = 6 - ((bit & 3) * 2), plane = bit < 4 ? 0 : 1;
            index =
                    (((vram[a + plane] & 255) >>> shift) & 3)
                            | ((((vram[a + plane + 2] & 255) >>> shift) & 3) << 2);
        } else {
            index = 0;
            for (int p = 0; p < 4; p++) index |= ((vram[a + p] >>> (7 - (bit & 7))) & 1) << p;
        }
        return attr[index & (attr[18] & 15)] & 63;
    }

    private int sampleColour() {
        return horizontal <= crtc[1] && vertical <= displayEnd()
                ? colourIndex(horizontal, (int) ((fraction >>> 32) % characterWidth()))
                : attr[17] & 63;
    }

    private int rgb(int colour) {
        if ((misc & 128) == 0) {
            int c = (colour & 7) | ((colour & 16) >>> 1),
                    r = (c & 4) != 0 ? 170 : 0,
                    g = (c & 2) != 0 ? 170 : 0,
                    b = (c & 1) != 0 ? 170 : 0;
            if ((c & 8) != 0) {
                r += 85;
                g += 85;
                b += 85;
            } else if (c == 6) g = 85;
            return 0xff000000 | (r << 16) | (g << 8) | b;
        }
        int r = ((colour >>> 2) & 1) * 170 + ((colour >>> 5) & 1) * 85,
                g = ((colour >>> 1) & 1) * 170 + ((colour >>> 4) & 1) * 85,
                b = (colour & 1) * 170 + ((colour >>> 3) & 1) * 85;
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    void render(int[] pixels, int hostWidth, int hostHeight) {
        Arrays.fill(pixels, rgb(attr[17]));
        int w = Math.max(1, completedWidth),
                h = Math.max(1, completedHeight),
                sy = h <= 240 ? 2 : 1;
        int left = (hostWidth - w) / 2, top = (hostHeight - h * sy) / 2;
        int[] source = frames == 0 ? drawing : completed;
        for (int y = 0; y < h; y++)
            for (int k = 0; k < sy; k++) {
                int dy = top + y * sy + k;
                if (dy < 0 || dy >= hostHeight) continue;
                int start = Math.max(0, -left), count = Math.min(w, hostWidth - left) - start;
                if (count > 0)
                    System.arraycopy(
                            source,
                            y * WIDTH + start,
                            pixels,
                            dy * hostWidth + left + start,
                            count);
            }
    }

    String text() {
        StringBuilder out = new StringBuilder();
        int start = (crtc[12] << 8) | crtc[13];
        for (int i = 0; i < 2000; i++) {
            int a = displayAddress(start + i);
            int c = vram[a] & 255;
            out.append(c >= 32 && c < 127 ? (char) c : ' ');
            if (i % 80 == 79) out.append('|');
        }
        return out.toString();
    }
}
