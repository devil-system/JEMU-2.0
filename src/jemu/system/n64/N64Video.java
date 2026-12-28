/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      N64 VI scan-out with coverage AA, divot filtering and active-area scaling.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.n64;

import java.awt.Dimension;
import java.util.Arrays;
import jemu.core.renderer.Renderer;

/** N64 VI scan-out with coverage AA, divot filtering and active-area scaling. */
public final class N64Video extends Renderer implements jemu.core.device.VideoBusActivity.Source {
    private final transient jemu.core.device.VideoBusActivity boardVideo =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return boardVideo;
    }

    public static final int WIDTH = 640, HEIGHT = 512;
    private static final int[] AA_DX = {-1, 1, -2, 2, -1, 1};
    private static final int[] AA_DY = {-1, -1, 0, 0, 1, 1};
    private static final int[] RGB16 = new int[65536];

    static {
        for (int p = 0; p < RGB16.length; p++) {
            int r = (p >>> 11) & 31, g = (p >>> 6) & 31, b = (p >>> 1) & 31;
            RGB16[p] =
                    0xff000000
                            | ((r << 3 | r >>> 2) << 16)
                            | ((g << 3 | g >>> 2) << 8)
                            | (b << 3 | b >>> 2);
        }
    }

    private final N64Memory memory;
    private final byte[] rdram;
    private final int[] xMap = new int[WIDTH];
    private int[] aaPixels = new int[0], sourcePixels = new int[0];
    private byte[] sourceCoverage = new byte[0], rawCoverage = new byte[0];
    private int[] rawPixels = new int[0];
    private int rawStride;

    public N64Video(N64Memory memory) {
        super("N64 Video Interface");
        this.memory = memory;
        rdram = memory.getRDRAM();
        pixels = new int[WIDTH * HEIGHT];
        clear();
    }

    public Dimension getDisplaySize(boolean large) {
        return new Dimension(WIDTH, HEIGHT);
    }

    public void render() {
        if (pixels == null || pixels.length < WIDTH * HEIGHT) return;
        int status = memory.getVI(0),
                type = status & 3,
                origin = memory.getVI(1) & 0x00ffffff,
                srcW = memory.getVI(2) & 0xfff;
        if ((type != 2 && type != 3)
                || srcW <= 0
                || srcW > 0xfff
                || origin >= N64Memory.RDRAM_SIZE) {
            clear();
            return;
        }
        int h = memory.getVI(9),
                v = memory.getVI(10),
                xScale = memory.getVI(12) & 0xfff,
                yScale = memory.getVI(13) & 0xfff;
        int hStart = (h >>> 16) & 0x3ff,
                hEnd = h & 0x3ff,
                vStart = (v >>> 16) & 0x3ff,
                vEnd = v & 0x3ff;
        int activeW = (hEnd > hStart && xScale != 0) ? ((hEnd - hStart) * xScale) >> 10 : srcW;
        int srcH = (vEnd > vStart && yScale != 0) ? (((vEnd - vStart) >> 1) * yScale) >> 10 : 240;
        if (activeW <= 0 || activeW > 1024) activeW = Math.min(srcW, 1024);
        if (srcH <= 0 || srcH > 576) srcH = 240;
        int sampleW = Math.min(srcW, activeW), bpp = type == 3 ? 4 : 2;
        int maxH = (N64Memory.RDRAM_SIZE - origin) / (Math.max(1, srcW) * bpp);
        srcH = Math.min(srcH, maxH);
        if (srcH <= 0) {
            clear();
            return;
        }

        // Modes 0 and 1 perform coverage reconstruction. This is the VI stage
        // which turns the RDP's sub-pixel coverage into a continuous edge.
        boolean coverageAA = (status & 0x300) < 0x200;
        boolean divot = (status & 0x10) != 0;
        prepareSource(origin, srcW, sampleW, srcH, type, coverageAA, divot);
        // The scale registers describe how many framebuffer samples feed the
        // programmable active timing window. The window itself is the output
        // size, e.g. Tarzan PAL feeds 400x252 samples into a 640x504 window.
        int timingW = hEnd > hStart ? hEnd - hStart : 0,
                timingH = vEnd > vStart ? (vEnd - vStart) & ~1 : 0;
        int drawW =
                Math.min(
                        WIDTH,
                        timingW > 0 && timingW <= WIDTH
                                ? timingW
                                : sampleW * (sampleW <= 320 ? 2 : 1));
        int drawH =
                Math.min(
                        HEIGHT,
                        timingH > 0 && timingH <= HEIGHT ? timingH : srcH * (srcH <= 288 ? 2 : 1));
        int offX = (WIDTH - drawW) / 2, offY = (HEIGHT - drawH) / 2;
        // The active window is completely overwritten on every VI scan.
        if (drawW == WIDTH) {
            Arrays.fill(pixels, 0, offY * WIDTH, 0xff000000);
            Arrays.fill(pixels, (offY + drawH) * WIDTH, WIDTH * HEIGHT, 0xff000000);
        } else Arrays.fill(pixels, 0xff000000);
        if (drawW == sampleW * 2 && drawH == srcH * 2) {
            for (int sy = 0; sy < srcH; sy++) {
                int src = sy * sampleW, d0 = (offY + sy * 2) * WIDTH + offX, d1 = d0 + WIDTH;
                for (int sx = 0; sx < sampleW; sx++) {
                    int c = sourcePixels[src++];
                    pixels[d0++] = c;
                    pixels[d0++] = c;
                    pixels[d1++] = c;
                    pixels[d1++] = c;
                }
            }
        } else if (drawW == sampleW && drawH == srcH) {
            for (int sy = 0; sy < srcH; sy++)
                System.arraycopy(
                        sourcePixels, sy * sampleW, pixels, (offY + sy) * WIDTH + offX, sampleW);
        } else {
            for (int x = 0; x < drawW; x++) xMap[x] = Math.min(sampleW - 1, x * sampleW / drawW);
            for (int y = 0; y < drawH; y++) {
                int sy = Math.min(srcH - 1, y * srcH / drawH),
                        dst = (offY + y) * WIDTH + offX,
                        row = sy * sampleW;
                if (y > 0 && sy == (y - 1) * srcH / drawH) {
                    System.arraycopy(pixels, dst - WIDTH, pixels, dst, drawW);
                    continue;
                }
                for (int x = 0; x < drawW; x++) pixels[dst++] = sourcePixels[row + xMap[x]];
            }
        }
    }

    private void prepareSource(
            int origin,
            int srcW,
            int sampleW,
            int srcH,
            int type,
            boolean coverageAA,
            boolean divot) {
        int count = sampleW * srcH;
        if (aaPixels.length < count) {
            aaPixels = new int[count];
            sourcePixels = new int[count];
            sourceCoverage = new byte[count];
        }
        int bpp = type == 3 ? 4 : 2, index = 0;
        if (!coverageAA) {
            // No coverage reconstruction: decode once directly into the final source.
            for (int y = 0; y < srcH; y++)
                for (int x = 0, address = origin + y * srcW * bpp; x < sampleW; x++, address += bpp)
                    sourcePixels[index++] = decode(address, type);
            return; // All pixels have coverage 7, so divot would also be a no-op.
        }
        // Decode a one-line/two-pixel halo once. Adjacent edge pixels reuse
        // these colours/coverage instead of repeatedly reading six neighbours.
        rawStride = sampleW + 4;
        int rawCount = rawStride * (srcH + 2);
        if (rawPixels.length < rawCount) {
            rawPixels = new int[rawCount];
            rawCoverage = new byte[rawCount];
        }
        int out = 0;
        for (int y = -1; y <= srcH; y++)
            for (int x = -2, address = origin + (y * srcW - 2) * bpp;
                    x < sampleW + 2;
                    x++, address += bpp) {
                rawPixels[out] = decode(address, type);
                rawCoverage[out++] = (byte) coverage(address, type);
            }
        for (int y = 0; y < srcH; y++)
            for (int x = 0, raw = (y + 1) * rawStride + 2; x < sampleW; x++, raw++, index++) {
                int coverage = rawCoverage[raw] & 7, color = rawPixels[raw];
                if (coverage < 7) color = antiAlias(raw, color, coverage);
                if (divot) {
                    aaPixels[index] = color;
                    sourceCoverage[index] = (byte) coverage;
                } else sourcePixels[index] = color;
            }
        if (!divot) return;
        for (int y = 0; y < srcH; y++) {
            int row = y * sampleW;
            for (int x = 0; x < sampleW; x++) {
                int center = row + x,
                        left = x == 0 ? center : center - 1,
                        right = x + 1 == sampleW ? center : center + 1;
                int c = aaPixels[center];
                if (((sourceCoverage[left] & sourceCoverage[center] & sourceCoverage[right]) & 7)
                        != 7) c = medianColor(aaPixels[left], c, aaPixels[right]);
                sourcePixels[center] = c;
            }
        }
    }

    private int antiAlias(int raw, int center, int coverage) {
        int cr = (center >>> 16) & 255, cg = (center >>> 8) & 255, cb = center & 255;
        int loR = cr, loG = cg, loB = cb, hiR = cr, hiG = cg, hiB = cb;
        int secondLoR = cr,
                secondLoG = cg,
                secondLoB = cb,
                secondHiR = cr,
                secondHiG = cg,
                secondHiB = cb;
        for (int i = 0; i < AA_DX.length; i++) {
            int neighbor = raw + AA_DY[i] * rawStride + AA_DX[i];
            if ((rawCoverage[neighbor] & 7) != 7) continue;
            int color = rawPixels[neighbor],
                    r = (color >>> 16) & 255,
                    g = (color >>> 8) & 255,
                    b = color & 255;
            secondLoR = Math.min(secondLoR, Math.max(r, loR));
            secondHiR = Math.max(secondHiR, Math.min(r, hiR));
            secondLoG = Math.min(secondLoG, Math.max(g, loG));
            secondHiG = Math.max(secondHiG, Math.min(g, hiG));
            secondLoB = Math.min(secondLoB, Math.max(b, loB));
            secondHiB = Math.max(secondHiB, Math.min(b, hiB));
            loR = Math.min(loR, r);
            hiR = Math.max(hiR, r);
            loG = Math.min(loG, g);
            hiG = Math.max(hiG, g);
            loB = Math.min(loB, b);
            hiB = Math.max(hiB, b);
        }
        int coefficient = 7 - coverage;
        int r = (cr + (((secondLoR + secondHiR - (cr << 1)) * coefficient + 4) >> 3)) & 255;
        int g = (cg + (((secondLoG + secondHiG - (cg << 1)) * coefficient + 4) >> 3)) & 255;
        int b = (cb + (((secondLoB + secondHiB - (cb << 1)) * coefficient + 4) >> 3)) & 255;
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    private int coverage(int address, int type) {
        if (address < 0 || address + (type == 3 ? 3 : 1) >= rdram.length) return 7;
        if (type == 3) {
            boardVideo.transfer(1);
            return (rdram[address + 3] >>> 5) & 7;
        }
        return memory.getRdpCoverage16(address);
    }

    private int decode(int address, int type) {
        if (address < 0 || address + (type == 3 ? 3 : 1) >= rdram.length) return 0xff000000;
        if (type == 3) {
            int rgba = read32(address);
            return 0xff000000 | ((rgba >>> 8) & 0x00ffffff);
        }
        return RGB16[read16(address)];
    }

    private static int medianColor(int left, int center, int right) {
        return 0xff000000
                | (median((left >>> 16) & 255, (center >>> 16) & 255, (right >>> 16) & 255) << 16)
                | (median((left >>> 8) & 255, (center >>> 8) & 255, (right >>> 8) & 255) << 8)
                | median(left & 255, center & 255, right & 255);
    }

    private static int median(int a, int b, int c) {
        return Math.max(Math.min(a, b), Math.min(Math.max(a, b), c));
    }

    private int read16(int a) {
        boardVideo.transfer(2);
        return ((rdram[a] & 255) << 8) | (rdram[a + 1] & 255);
    }

    private int read32(int a) {
        boardVideo.transfer(4);
        return ((rdram[a] & 255) << 24)
                | ((rdram[a + 1] & 255) << 16)
                | ((rdram[a + 2] & 255) << 8)
                | (rdram[a + 3] & 255);
    }

    public void clear() {
        if (pixels != null) Arrays.fill(pixels, 0xff000000);
    }
}
