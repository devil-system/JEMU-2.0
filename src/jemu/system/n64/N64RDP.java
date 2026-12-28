/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the N64 RDP hardware component for Nintendo 64.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.n64;

import java.util.Arrays;

/**
 * Pure-Java software RDP. It implements command DMA, fills, basic triangles and TMEM texture
 * rectangles.
 */
public final class N64RDP {
    private final transient jemu.core.device.VideoBusActivity boardRam =
            new jemu.core.device.VideoBusActivity();
    private final transient jemu.core.device.VideoBusActivity boardSP =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getBoardRamActivity() {
        return boardRam;
    }

    public jemu.core.device.VideoBusActivity getBoardSPActivity() {
        return boardSP;
    }

    private int boardReadByte(int address) {
        boardRam.transfer(1);
        return rdram[address] & 255;
    }

    private static final boolean PROFILE_COUNTERS = Boolean.getBoolean("jemu.n64.profileCounters");
    /** Diagnostic only: keep Z writes but bypass Z rejection to isolate edge cracks. */
    private static final boolean DEBUG_BYPASS_DEPTH_COMPARE =
            Boolean.getBoolean("jemu.n64.bypassDepthCompare");

    private static final boolean DEBUG_FLAT_TRIANGLES =
            Boolean.getBoolean("jemu.n64.flatTriangles");
    private static final boolean DEBUG_WHITE_SHADE = Boolean.getBoolean("jemu.n64.whiteShade");
    private static final boolean DEBUG_WHITE_TEXTURE = Boolean.getBoolean("jemu.n64.whiteTexture");
    private static final boolean DEBUG_UNCULL_CROSSED_EDGES =
            Boolean.getBoolean("jemu.n64.debugUncullCrossedEdges");
    private static final boolean TRACE_EMPTY_TRIANGLES =
            Boolean.getBoolean("jemu.n64.traceEmptyTriangles");
    private static final int[] TRACE_PIXEL = parseTracePixel();
    private static final int EMPTY_TRIANGLE_LIMIT = 64, EMPTY_TRIANGLE_WORDS = 12;
    private static final int[] TRI_BYTES = {32, 48, 96, 112, 96, 112, 160, 176};
    private static final short[] PERSPECTIVE_TABLE = {
        0x4000, -1008, 0x3f04, -976, 0x3e10, -952, 0x3d22, -920, 0x3c3c, -892, 0x3b5d, -872, 0x3a83,
                -840, 0x39b1, -820,
        0x38e4, -800, 0x381c, -776, 0x375a, -756, 0x369d, -736, 0x35e5, -716, 0x3532, -700, 0x3483,
                -680, 0x33d9, -664,
        0x3333, -648, 0x3291, -628, 0x31f4, -620, 0x3159, -600, 0x30c3, -588, 0x3030, -572, 0x2fa1,
                -560, 0x2f15, -548,
        0x2e8c, -536, 0x2e06, -524, 0x2d83, -512, 0x2d03, -500, 0x2c86, -492, 0x2c0b, -480, 0x2b93,
                -468, 0x2b1e, -460,
        0x2aab, -452, 0x2a3a, -440, 0x29cc, -432, 0x2960, -424, 0x28f6, -416, 0x288e, -408, 0x2828,
                -400, 0x27c4, -392,
        0x2762, -384, 0x2702, -376, 0x26a4, -368, 0x2648, -364, 0x25ed, -356, 0x2594, -348, 0x253d,
                -344, 0x24e7, -340,
        0x2492, -332, 0x243f, -324, 0x23ee, -320, 0x239e, -316, 0x234f, -308, 0x2302, -304, 0x22b6,
                -296, 0x226c, -296,
        0x2222, -288, 0x21da, -284, 0x2193, -280, 0x214d, -276, 0x2108, -268, 0x20c5, -268, 0x2082,
                -260, 0x2041, -260
    };
    private static final byte[] COVERAGE_COUNT = new byte[256],
            COVERAGE_X = new byte[256],
            COVERAGE_Y = new byte[256];

    static {
        // Hardware coverage byte -> 4x4 sample mask. This is the same wiring
        // used by CEN64/Angrylion; the byte is deliberately not row-major.
        final int[] yarray = {0, 0, 1, 0, 2, 0, 1, 0, 3, 0, 1, 0, 2, 0, 1, 0};
        final int[] xarray = {0, 3, 2, 2, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0};
        for (int mask = 1; mask < 256; mask++) {
            int expanded =
                    (mask & 1)
                            | ((mask & 2) << 4)
                            | (mask & 4)
                            | ((mask & 8) << 4)
                            | ((mask & 0x10) << 4)
                            | ((mask & 0x20) << 8)
                            | ((mask & 0x40) << 4)
                            | ((mask & 0x80) << 8);
            int rows = 0;
            for (int row = 0; row < 4; row++)
                if ((expanded & (0xf000 >>> (row * 4))) != 0) rows |= 1 << row;
            int y = yarray[rows], nibble = (expanded & (0xf000 >>> (y * 4))) >>> ((y ^ 3) * 4);
            COVERAGE_COUNT[mask] = (byte) Integer.bitCount(mask);
            COVERAGE_X[mask] = (byte) xarray[nibble];
            COVERAGE_Y[mask] = (byte) y;
        }
    }

    private static final int[] RGBA16 = new int[65536];

    static {
        for (int p = 0; p < RGBA16.length; p++) {
            int r = (p >>> 11) & 31, g = (p >>> 6) & 31, b = (p >>> 1) & 31;
            RGBA16[p] =
                    ((p & 1) != 0 ? 0xff000000 : 0)
                            | ((r << 3 | r >>> 2) << 16)
                            | ((g << 3 | g >>> 2) << 8)
                            | (b << 3 | b >>> 2);
        }
    }

    private final N64Memory memory;
    private final byte[] rdram;
    // The RDP has two hidden bits for every 16-bit RDRAM word.  They hold the
    // low coverage bits for color and the low delta-Z bits for depth.
    private final byte[] hiddenBits;
    private final byte[] tmem = new byte[4096];
    private final Tile[] tiles = new Tile[8];
    private int colorAddress,
            colorWidth = 320,
            colorFormat,
            colorSize = 2,
            fillColor,
            primColor = 0xffffffff,
            envColor = 0xffffffff,
            blendColor,
            fogColor,
            primLodFrac,
            convertK4,
            convertK5;
    private int textureAddress,
            textureWidth = 1,
            textureSize = 2,
            textureFormat,
            depthAddress,
            primitiveZ,
            primitiveDZ;
    private int scissorX0, scissorY0, scissorX1 = 640, scissorY1 = 480;
    // SetScissor is S10.2.  Keep the original quarter-pixel values for the
    // edge walker; the integer copies are only for rectangle/pixel bounds.
    private int scissorX0Q, scissorY0Q, scissorX1Q = 640 << 2, scissorY1Q = 480 << 2;
    private int otherModesHigh, otherModesLow, cycleType;
    private int blendM1A0,
            blendM1B0,
            blendM2A0,
            blendM2B0,
            blendM1A1,
            blendM1B1,
            blendM2A1,
            blendM2B1;
    private long combineMode;
    private int combA0,
            combB0,
            combC0,
            combD0,
            combAa0,
            combAb0,
            combAc0,
            combAd0,
            combA1,
            combB1,
            combC1,
            combD1,
            combAa1,
            combAb1,
            combAc1,
            combAd1;
    private int combinerFast;
    private boolean twoCycleNeedsSecondTexture;
    private long processCount, commandCount, unknownCommandCount;
    private long rectanglePixels,
            rectangleTexelNonBlack,
            rectangleColorNonBlack,
            rectangleWritten,
            rectangleStoredNonBlack;
    private long lastProcessRectanglePixels,
            lastProcessRectangleTexelNonBlack,
            lastProcessRectangleColorNonBlack,
            lastProcessRectangleWritten,
            lastProcessRectangleStoredNonBlack;
    private final long[] sampleCount = new long[32];
    private long sampleFallbackCount;
    private long frameTriangles,
            frameTriangleZUpdate,
            frameTriangleZCompareOnly,
            frameTrianglePixels,
            frameTriangleNonBlack,
            frameTriangleAlphaZero,
            frameTriangleDepthReject,
            frameTriangleDepthEqualReject,
            frameTriangleDepthNearReject,
            frameTriangleDepthFarReject,
            frameTriangleDegenerateY,
            frameTriangleNoPixels,
            frameTriangleCrossedSamples,
            lastTriangles,
            lastTriangleZUpdate,
            lastTriangleZCompareOnly,
            lastTrianglePixels,
            lastTriangleNonBlack,
            lastTriangleAlphaZero,
            lastTriangleDepthReject,
            lastTriangleDepthEqualReject,
            lastTriangleDepthNearReject,
            lastTriangleDepthFarReject,
            lastTriangleDegenerateY,
            lastTriangleNoPixels,
            lastTriangleCrossedSamples;
    private final long[] opcodeCount = new long[64];
    private final boolean traceRectangles = Boolean.getBoolean("jemu.n64.rdpTraceRects");
    private static final int RECTANGLE_WORDS = 12;
    private final int[] currentRectangles = new int[2048 * RECTANGLE_WORDS],
            lastRectangles = new int[2048 * RECTANGLE_WORDS];
    private int currentRectangleCount, lastRectangleCount;
    private final int[]
            currentEmptyTriangles = new int[EMPTY_TRIANGLE_LIMIT * EMPTY_TRIANGLE_WORDS],
            lastEmptyTriangles = new int[EMPTY_TRIANGLE_LIMIT * EMPTY_TRIANGLE_WORDS];
    private int currentEmptyTriangleCount, lastEmptyTriangleCount;
    private static final int PIXEL_TRACE_LIMIT = 128, PIXEL_TRACE_WORDS = 15;
    private final int[] currentPixelTrace = new int[PIXEL_TRACE_LIMIT * PIXEL_TRACE_WORDS],
            lastPixelTrace = new int[PIXEL_TRACE_LIMIT * PIXEL_TRACE_WORDS];
    private int currentPixelTraceCount, lastPixelTraceCount;
    private final int[] triangleWords = new int[16];
    private final int[] spanLeftScratch = new int[4], spanRightScratch = new int[4];

    private static final class Tile {
        int format,
                size,
                line,
                tmem,
                palette,
                sl,
                tl,
                sh,
                th,
                width = 1,
                height = 1,
                lineBytes = 1,
                base;
        boolean clampS, clampT, mirrorS, mirrorT;
        int maskS, maskT, shiftS, shiftT;
    }

    public N64RDP(N64Memory memory) {
        this.memory = memory;
        rdram = memory.getRDRAM();
        hiddenBits = new byte[Math.max(1, rdram.length >>> 1)];
        for (int i = 0; i < 8; i++) tiles[i] = new Tile();
        reset();
    }

    public void reset() {
        colorAddress = 0;
        colorWidth = 320;
        colorFormat = 0;
        colorSize = 2;
        fillColor =
                blendColor =
                        fogColor =
                                primitiveZ = primitiveDZ = primLodFrac = convertK4 = convertK5 = 0;
        primColor = envColor = 0xffffffff;
        textureAddress = 0;
        textureWidth = 1;
        textureSize = 2;
        textureFormat = 0;
        depthAddress = 0;
        scissorX0 = scissorY0 = scissorX0Q = scissorY0Q = 0;
        scissorX1 = 640;
        scissorY1 = 480;
        scissorX1Q = 640 << 2;
        scissorY1Q = 480 << 2;
        otherModesHigh = otherModesLow = cycleType = 0;
        blendM1A0 =
                blendM1B0 =
                        blendM2A0 = blendM2B0 = blendM1A1 = blendM1B1 = blendM2A1 = blendM2B1 = 0;
        combineMode = 0;
        combinerFast = 0;
        twoCycleNeedsSecondTexture = false;
        processCount =
                commandCount =
                        unknownCommandCount =
                                sampleFallbackCount =
                                        rectanglePixels =
                                                rectangleTexelNonBlack =
                                                        rectangleColorNonBlack =
                                                                rectangleWritten = 0;
        frameTriangles =
                frameTriangleZUpdate =
                        frameTriangleZCompareOnly =
                                frameTrianglePixels =
                                        frameTriangleNonBlack =
                                                frameTriangleAlphaZero =
                                                        frameTriangleDepthReject =
                                                                frameTriangleDepthEqualReject =
                                                                        frameTriangleDepthNearReject =
                                                                                frameTriangleDepthFarReject =
                                                                                        frameTriangleDegenerateY =
                                                                                                frameTriangleNoPixels =
                                                                                                        frameTriangleCrossedSamples =
                                                                                                                lastTriangles =
                                                                                                                        lastTriangleZUpdate =
                                                                                                                                lastTriangleZCompareOnly =
                                                                                                                                        lastTrianglePixels =
                                                                                                                                                lastTriangleNonBlack =
                                                                                                                                                        lastTriangleAlphaZero =
                                                                                                                                                                lastTriangleDepthReject =
                                                                                                                                                                        lastTriangleDepthEqualReject =
                                                                                                                                                                                lastTriangleDepthNearReject =
                                                                                                                                                                                        lastTriangleDepthFarReject =
                                                                                                                                                                                                lastTriangleDegenerateY =
                                                                                                                                                                                                        lastTriangleNoPixels =
                                                                                                                                                                                                                lastTriangleCrossedSamples =
                                                                                                                                                                                                                        0;
        currentEmptyTriangleCount =
                lastEmptyTriangleCount = currentPixelTraceCount = lastPixelTraceCount = 0;
        Arrays.fill(opcodeCount, 0);
        Arrays.fill(sampleCount, 0);
        Arrays.fill(tmem, (byte) 0);
        Arrays.fill(hiddenBits, (byte) 0);
    }

    public long getProcessCount() {
        return processCount;
    }

    public long getCommandCount() {
        return commandCount;
    }

    public long getUnknownCommandCount() {
        return unknownCommandCount;
    }

    public long getOpcodeCount(int op) {
        return opcodeCount[op & 63];
    }

    public long getSampleCount(int format, int size) {
        return sampleCount[((format & 7) << 2) | (size & 3)];
    }

    public long getSampleFallbackCount() {
        return sampleFallbackCount;
    }

    public long getRectanglePixels() {
        return rectanglePixels;
    }

    public long getRectangleTexelNonBlack() {
        return rectangleTexelNonBlack;
    }

    public long getRectangleColorNonBlack() {
        return rectangleColorNonBlack;
    }

    public long getRectangleWritten() {
        return rectangleWritten;
    }

    public long getRectangleStoredNonBlack() {
        return rectangleStoredNonBlack;
    }

    public long getLastProcessRectanglePixels() {
        return lastProcessRectanglePixels;
    }

    public long getLastProcessRectangleTexelNonBlack() {
        return lastProcessRectangleTexelNonBlack;
    }

    public long getLastProcessRectangleColorNonBlack() {
        return lastProcessRectangleColorNonBlack;
    }

    public long getLastProcessRectangleWritten() {
        return lastProcessRectangleWritten;
    }

    public long getLastProcessRectangleStoredNonBlack() {
        return lastProcessRectangleStoredNonBlack;
    }

    public void resetRectangleProfile() {
        rectanglePixels =
                rectangleTexelNonBlack =
                        rectangleColorNonBlack = rectangleWritten = rectangleStoredNonBlack = 0;
    }

    public int getColorAddress() {
        return colorAddress;
    }

    public int getColorWidth() {
        return colorWidth;
    }

    public int getColorSize() {
        return colorSize;
    }

    public int getDepthAddress() {
        return depthAddress;
    }

    public int getOtherModesHigh() {
        return otherModesHigh;
    }

    public int getOtherModesLow() {
        return otherModesLow;
    }

    public long getCombineMode() {
        return combineMode;
    }

    public int getPrimitiveColor() {
        return primColor;
    }

    public int getEnvironmentColor() {
        return envColor;
    }

    public int getBlendColor() {
        return blendColor;
    }

    public String getTileState(int index) {
        Tile q = tiles[index & 7];
        return String.format(
                "f%d/s%d line=%d tmem=%03X pal=%d st=%03X,%03X-%03X,%03X wh=%d,%d mask=%d,%d shift=%d,%d",
                q.format, q.size, q.line, q.tmem, q.palette, q.sl, q.tl, q.sh, q.th, q.width,
                q.height, q.maskS, q.maskT, q.shiftS, q.shiftT);
    }

    public long getLastTriangles() {
        return lastTriangles;
    }

    public long getLastTriangleZUpdate() {
        return lastTriangleZUpdate;
    }

    public long getLastTriangleZCompareOnly() {
        return lastTriangleZCompareOnly;
    }

    public long getLastTrianglePixels() {
        return lastTrianglePixels;
    }

    public long getLastTriangleNonBlack() {
        return lastTriangleNonBlack;
    }

    public long getLastTriangleAlphaZero() {
        return lastTriangleAlphaZero;
    }

    public long getLastTriangleDepthReject() {
        return lastTriangleDepthReject;
    }

    public long getLastTriangleDepthEqualReject() {
        return lastTriangleDepthEqualReject;
    }

    public long getLastTriangleDepthNearReject() {
        return lastTriangleDepthNearReject;
    }

    public long getLastTriangleDepthFarReject() {
        return lastTriangleDepthFarReject;
    }

    public long getLastTriangleDegenerateY() {
        return lastTriangleDegenerateY;
    }

    public long getLastTriangleNoPixels() {
        return lastTriangleNoPixels;
    }

    public long getLastTriangleCrossedSamples() {
        return lastTriangleCrossedSamples;
    }

    public int process(int start, int end) {
        processCount++;
        long rp0 = rectanglePixels,
                rt0 = rectangleTexelNonBlack,
                rc0 = rectangleColorNonBlack,
                rw0 = rectangleWritten,
                rs0 = rectangleStoredNonBlack;
        int p = start & 0x00fffff8, limit = end & 0x00fffff8, guard = 0;
        while (p < limit && guard++ < 0x20000) {
            long w = readCommand64(p);
            int op = (int) (w >>> 56) & 0x3f;
            int bytes = commandBytes(op);
            if (p + bytes > limit) break;
            commandCount++;
            opcodeCount[op]++;
            if (op >= 8 && op <= 15) triangle(p, op);
            else
                switch (op) {
                    case 0x00:
                    case 0x26:
                    case 0x27:
                    case 0x28:
                        break;
                    case 0x24:
                    case 0x25:
                        textureRectangle(w, readCommand64(p + 8), op == 0x25);
                        break;
                    case 0x29:
                        fullSync();
                        break;
                    case 0x2a:
                    case 0x2b:
                        break;
                    case 0x2c:
                        convertK4 = (int) (w >>> 9) & 0x1ff;
                        convertK5 = (int) w & 0x1ff;
                        break;
                    case 0x2e:
                        primitiveZ = ((int) w) & 0x7fff0000;
                        primitiveDZ = (int) w & 0xffff;
                        break;
                    case 0x2d:
                        setScissor(w);
                        break;
                    case 0x2f:
                        setOtherModes(w);
                        break;
                    case 0x30:
                        loadTLUT(w);
                        break;
                    case 0x32:
                        setTileSize(w);
                        break;
                    case 0x33:
                        loadBlock(w);
                        break;
                    case 0x34:
                        loadTile(w);
                        break;
                    case 0x35:
                        setTile(w);
                        break;
                    case 0x36:
                        fillRectangle(w);
                        break;
                    case 0x37:
                        fillColor = (int) w;
                        break;
                    case 0x38:
                        fogColor = rgbaToArgb((int) w);
                        break;
                    case 0x39:
                        blendColor = rgbaToArgb((int) w);
                        break;
                    case 0x3a:
                        primLodFrac = (int) (w >>> 32) & 255;
                        primColor = rgbaToArgb((int) w);
                        break;
                    case 0x3b:
                        envColor = rgbaToArgb((int) w);
                        break;
                    case 0x3c:
                        setCombineMode(w);
                        break;
                    case 0x3d:
                        setTextureImage(w);
                        break;
                    case 0x3e:
                        depthAddress = (int) w & 0x03ffffff;
                        break;
                    case 0x3f:
                        setColorImage(w);
                        break;
                    default:
                        unknownCommandCount++;
                        break;
                }
            p += bytes;
        }
        lastProcessRectanglePixels = rectanglePixels - rp0;
        lastProcessRectangleTexelNonBlack = rectangleTexelNonBlack - rt0;
        lastProcessRectangleColorNonBlack = rectangleColorNonBlack - rc0;
        lastProcessRectangleWritten = rectangleWritten - rw0;
        lastProcessRectangleStoredNonBlack = rectangleStoredNonBlack - rs0;
        return p;
    }

    private long readCommand64(int address) {
        if ((memory.getDP(3) & 1) == 0) {
            int a = address & 0x1fffffff;
            if (a >= 0 && a + 7 < rdram.length)
                return ((long) ram32(a) << 32) | (ram32(a + 4) & 0xffffffffL);
            return memory.read64(address);
        }
        int a = address & 0xff8;
        boardSP.transfer(8);
        return ((long) memory.readSPWord(a) << 32) | (memory.readSPWord(a + 4) & 0xffffffffL);
    }

    private int readCommand32(int address) {
        long value = readCommand64(address & ~7);
        return (address & 4) == 0 ? (int) (value >>> 32) : (int) value;
    }

    private int ram32(int a) {
        boardRam.transfer(4);
        return ((rdram[a] & 255) << 24)
                | ((rdram[a + 1] & 255) << 16)
                | ((rdram[a + 2] & 255) << 8)
                | (rdram[a + 3] & 255);
    }

    private int textureByte(int address) {
        int a = address & 0x1fffffff;
        return a >= 0 && a < rdram.length ? boardReadByte(a) : memory.readByte(address);
    }

    private int framebuffer16(int address) {
        int a = address & 0x1fffffff;
        return a >= 0 && a + 1 < rdram.length
                ? ((boardReadByte(a)) << 8) | boardReadByte(a + 1)
                : memory.read16(address);
    }

    private void framebuffer16(int address, int value) {
        framebuffer16(address, value, (value & 1) * 3);
    }

    private void framebuffer16(int address, int value, int hidden) {
        int a = address & 0x1fffffff;
        if (a >= 0 && a + 1 < rdram.length) {
            boardRam.transfer(-2);
            rdram[a] = (byte) (value >>> 8);
            rdram[a + 1] = (byte) value;
            hiddenBits[a >>> 1] = (byte) (hidden & 3);
        } else memory.write16(address, value);
    }

    private int hiddenBits(int address) {
        int a = address & 0x1fffffff;
        return a >= 0 && a + 1 < rdram.length ? hiddenBits[a >>> 1] & 3 : 0;
    }

    int coverage16(int address) {
        int word = framebuffer16(address);
        return ((word & 1) << 2) | hiddenBits(address);
    }

    void setCoverage16ForTest(int address, int coverage) {
        int word = framebuffer16(address);
        framebuffer16(address, (word & 0xfffe) | ((coverage >>> 2) & 1), coverage & 3);
    }

    private static int commandBytes(int op) {
        if (op >= 8 && op <= 15) return TRI_BYTES[op - 8];
        return (op == 0x24 || op == 0x25) ? 16 : 8;
    }

    private void fullSync() {
        lastTriangles = frameTriangles;
        lastTriangleZUpdate = frameTriangleZUpdate;
        lastTriangleZCompareOnly = frameTriangleZCompareOnly;
        lastTrianglePixels = frameTrianglePixels;
        lastTriangleNonBlack = frameTriangleNonBlack;
        lastTriangleAlphaZero = frameTriangleAlphaZero;
        lastTriangleDepthReject = frameTriangleDepthReject;
        lastTriangleDepthEqualReject = frameTriangleDepthEqualReject;
        lastTriangleDepthNearReject = frameTriangleDepthNearReject;
        lastTriangleDepthFarReject = frameTriangleDepthFarReject;
        lastTriangleDegenerateY = frameTriangleDegenerateY;
        lastTriangleNoPixels = frameTriangleNoPixels;
        lastTriangleCrossedSamples = frameTriangleCrossedSamples;
        frameTriangles =
                frameTriangleZUpdate =
                        frameTriangleZCompareOnly =
                                frameTrianglePixels =
                                        frameTriangleNonBlack =
                                                frameTriangleAlphaZero =
                                                        frameTriangleDepthReject =
                                                                frameTriangleDepthEqualReject =
                                                                        frameTriangleDepthNearReject =
                                                                                frameTriangleDepthFarReject =
                                                                                        frameTriangleDegenerateY =
                                                                                                frameTriangleNoPixels =
                                                                                                        frameTriangleCrossedSamples =
                                                                                                                0;
        lastEmptyTriangleCount = currentEmptyTriangleCount;
        System.arraycopy(
                currentEmptyTriangles,
                0,
                lastEmptyTriangles,
                0,
                currentEmptyTriangleCount * EMPTY_TRIANGLE_WORDS);
        currentEmptyTriangleCount = 0;
        if (TRACE_PIXEL != null) {
            lastPixelTraceCount = currentPixelTraceCount;
            System.arraycopy(
                    currentPixelTrace,
                    0,
                    lastPixelTrace,
                    0,
                    currentPixelTraceCount * PIXEL_TRACE_WORDS);
            currentPixelTraceCount = 0;
        }
        if (traceRectangles) {
            lastRectangleCount = currentRectangleCount;
            System.arraycopy(
                    currentRectangles,
                    0,
                    lastRectangles,
                    0,
                    currentRectangleCount * RECTANGLE_WORDS);
            currentRectangleCount = 0;
        }
        int area = Math.max(0, scissorX1 - scissorX0) * Math.max(0, scissorY1 - scissorY0);
        memory.scheduleDPInterrupt(area != 0 ? area : 5000);
    }

    public String getLastTextureRectangleTrace(int minimumY) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lastRectangleCount; i++) {
            int p = i * RECTANGLE_WORDS;
            if (lastRectangles[p + 1] < minimumY) continue;
            out.append(
                    String.format(
                            " #%d:%d,%d-%d,%d tile%d st=%d,%d d=%d,%d m=%08X/%08X ci=%08X",
                            i,
                            lastRectangles[p],
                            lastRectangles[p + 1],
                            lastRectangles[p + 2],
                            lastRectangles[p + 3],
                            lastRectangles[p + 4],
                            lastRectangles[p + 5],
                            lastRectangles[p + 6],
                            lastRectangles[p + 7],
                            lastRectangles[p + 8],
                            lastRectangles[p + 9],
                            lastRectangles[p + 10],
                            lastRectangles[p + 11]));
        }
        return out.toString();
    }

    public String getLastEmptyTriangleTrace() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lastEmptyTriangleCount; i++) {
            int q = i * EMPTY_TRIANGLE_WORDS;
            out.append(
                    String.format(
                            " #%d@%08X/op%02X/f%d y=%d,%d,%d x=%d,%d,%d dx=%d,%d,%d",
                            i,
                            lastEmptyTriangles[q],
                            lastEmptyTriangles[q + 1],
                            lastEmptyTriangles[q + 2],
                            lastEmptyTriangles[q + 3],
                            lastEmptyTriangles[q + 4],
                            lastEmptyTriangles[q + 5],
                            lastEmptyTriangles[q + 6],
                            lastEmptyTriangles[q + 7],
                            lastEmptyTriangles[q + 8],
                            lastEmptyTriangles[q + 9],
                            lastEmptyTriangles[q + 10],
                            lastEmptyTriangles[q + 11]));
        }
        return out.toString();
    }

    public String getLastPixelTrace() {
        return formatPixelTrace(lastPixelTrace, lastPixelTraceCount);
    }

    public String getCurrentPixelTrace() {
        return formatPixelTrace(currentPixelTrace, currentPixelTraceCount);
    }

    private static String formatPixelTrace(int[] trace, int count) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < count; i++) {
            int q = i * PIXEL_TRACE_WORDS;
            out.append(
                    String.format(
                            " #%d@%08X/op%02X/f%d ci=%08X x=%d..%d cv=%02X edges=%d/%d,%d/%d,%d/%d,%d/%d",
                            i,
                            trace[q],
                            trace[q + 1],
                            trace[q + 2],
                            trace[q + 14],
                            trace[q + 3],
                            trace[q + 4],
                            trace[q + 5],
                            trace[q + 6],
                            trace[q + 7],
                            trace[q + 8],
                            trace[q + 9],
                            trace[q + 10],
                            trace[q + 11],
                            trace[q + 12],
                            trace[q + 13]));
        }
        return out.toString();
    }

    private void setColorImage(long w) {
        colorFormat = (int) (w >>> 53) & 7;
        colorSize = (int) (w >>> 51) & 3;
        colorWidth = ((int) (w >>> 32) & 0x3ff) + 1;
        colorAddress = (int) w & 0x03ffffff;
    }

    private void setTextureImage(long w) {
        textureFormat = (int) (w >>> 53) & 7;
        textureSize = (int) (w >>> 51) & 3;
        textureWidth = ((int) (w >>> 32) & 0x3ff) + 1;
        textureAddress = (int) w & 0x03ffffff;
    }

    private void setScissor(long w) {
        int a = (int) (w >>> 32), b = (int) w;
        scissorX0Q = (a >>> 12) & 0xfff;
        scissorY0Q = a & 0xfff;
        scissorX1Q = (b >>> 12) & 0xfff;
        scissorY1Q = b & 0xfff;
        scissorX0 = scissorX0Q >>> 2;
        scissorY0 = scissorY0Q >>> 2;
        scissorX1 = (scissorX1Q + 3) >>> 2;
        scissorY1 = (scissorY1Q + 3) >>> 2;
    }

    private void setTile(long w) {
        Tile q = tiles[(int) (w >>> 24) & 7];
        q.format = (int) (w >>> 53) & 7;
        q.size = (int) (w >>> 51) & 3;
        q.line = (int) (w >>> 41) & 0x1ff;
        q.tmem = (int) (w >>> 32) & 0x1ff;
        q.palette = (int) (w >>> 20) & 15;
        q.clampT = ((w >>> 19) & 1) != 0;
        q.mirrorT = ((w >>> 18) & 1) != 0;
        q.maskT = Math.min(10, (int) (w >>> 14) & 15);
        q.shiftT = (int) (w >>> 10) & 15;
        q.clampS = ((w >>> 9) & 1) != 0;
        q.mirrorS = ((w >>> 8) & 1) != 0;
        q.maskS = Math.min(10, (int) (w >>> 4) & 15);
        q.shiftS = (int) w & 15;
        if (q.maskS == 0) q.clampS = true;
        if (q.maskT == 0) q.clampT = true;
        updateTile(q);
    }

    private void setTileSize(long w) {
        Tile q = tiles[(int) (w >>> 24) & 7];
        q.sl = (int) (w >>> 44) & 0xfff;
        q.tl = (int) (w >>> 32) & 0xfff;
        q.sh = (int) (w >>> 12) & 0xfff;
        q.th = (int) w & 0xfff;
        updateTile(q);
    }

    private static void updateTile(Tile q) {
        q.width = Math.max(1, ((q.sh - q.sl) >>> 2) + 1);
        q.height = Math.max(1, ((q.th - q.tl) >>> 2) + 1);
        q.lineBytes =
                q.line == 0
                        ? (q.size == 3 ? q.width * 2 : textureBytes(q.size, q.width))
                        : q.line * 8;
        q.base = q.tmem * 8;
    }

    private void setCombineMode(long w) {
        combineMode = w & 0x00ffffffffffffffL;
        int w1 = (int) (combineMode >>> 32), w2 = (int) combineMode;
        combA0 = (w1 >>> 20) & 15;
        combC0 = (w1 >>> 15) & 31;
        combAa0 = (w1 >>> 12) & 7;
        combAc0 = (w1 >>> 9) & 7;
        combB0 = (w2 >>> 28) & 15;
        combD0 = (w2 >>> 15) & 7;
        combAb0 = (w2 >>> 12) & 7;
        combAd0 = (w2 >>> 9) & 7;
        combA1 = (w1 >>> 5) & 15;
        combC1 = w1 & 31;
        combAa1 = (w2 >>> 21) & 7;
        combAc1 = (w2 >>> 18) & 7;
        combB1 = (w2 >>> 24) & 15;
        combD1 = (w2 >>> 6) & 7;
        combAb1 = (w2 >>> 3) & 7;
        combAd1 = w2 & 7;
        boolean cycle0 =
                usesSecond(combA0, 0)
                        || usesSecond(combB0, 0)
                        || usesSecond(combC0, 1)
                        || usesSecond(combD0, 0)
                        || usesSecond(combAa0, 0)
                        || usesSecond(combAb0, 0)
                        || usesSecond(combAc0, 0)
                        || usesSecond(combAd0, 0);
        boolean cycle1 =
                usesSecond(combA1, 2)
                        || usesSecond(combB1, 2)
                        || usesSecond(combC1, 3)
                        || usesSecond(combD1, 2)
                        || usesSecond(combAa1, 2)
                        || usesSecond(combAb1, 2)
                        || usesSecond(combAc1, 2)
                        || usesSecond(combAd1, 2);
        twoCycleNeedsSecondTexture = cycle0 || cycle1;
        combinerFast = 0;
        if (combA1 == 15
                && combB1 == 15
                && combC1 == 31
                && combAa1 == 7
                && combAb1 == 7
                && combAc1 == 7) {
            if (combD1 == 4 && combAd1 == 4) combinerFast = 1;
            else if (combD1 == 1 && combAd1 == 1) combinerFast = 2;
        } else if (combA1 == 1
                && combB1 == 15
                && combC1 == 4
                && combD1 == 7
                && combAa1 == 7
                && combAb1 == 7
                && combAc1 == 7
                && combAd1 == 4) combinerFast = 3;
        else if (combA1 == 3
                && combB1 == 15
                && combC1 == 1
                && combD1 == 7
                && combAa1 == 3
                && combAb1 == 7
                && combAc1 == 1
                && combAd1 == 7) combinerFast = 4;
        // Common one-cycle equations, selected by mux inputs rather than ROM.
        if (combA1 == 1
                && combB1 == 15
                && combC1 == 3
                && combD1 == 7
                && combAa1 == 1
                && combAb1 == 7
                && combAc1 == 3
                && combAd1 == 7) combinerFast = 4;
        if (combA1 == 3
                && combB1 == 5
                && combC1 == 1
                && combD1 == 5
                && combAa1 == 3
                && combAb1 == 7
                && combAc1 == 1
                && combAd1 == 7) combinerFast = 5;
    }

    private void setOtherModes(long w) {
        otherModesHigh = (int) (w >>> 32);
        otherModesLow = (int) w;
        cycleType = (otherModesHigh >>> 20) & 3;
        blendM1A0 = (otherModesLow >>> 30) & 3;
        blendM1B0 = (otherModesLow >>> 26) & 3;
        blendM2A0 = (otherModesLow >>> 22) & 3;
        blendM2B0 = (otherModesLow >>> 18) & 3;
        blendM1A1 = (otherModesLow >>> 28) & 3;
        blendM1B1 = (otherModesLow >>> 24) & 3;
        blendM2A1 = (otherModesLow >>> 20) & 3;
        blendM2B1 = (otherModesLow >>> 16) & 3;
    }

    private static boolean usesSecond(int selector, int kind) {
        if (kind == 0) return selector == 2;
        if (kind == 1) return selector == 2 || selector == 9;
        if (kind == 2) return selector == 1 || selector == 2;
        return selector == 1 || selector == 2 || selector == 8 || selector == 9;
    }

    private void loadBlock(long w) {
        Tile q = tiles[(int) (w >>> 24) & 7];
        int sl = (int) (w >>> 44) & 0xfff,
                tl = (int) (w >>> 32) & 0xfff,
                sh = (int) (w >>> 12) & 0xfff,
                dxt = (int) w & 0xfff;
        int texels = Math.max(1, (sh - sl) + 1),
                bytes = textureBytes(q.size, texels),
                src = textureAddress + textureBytes(q.size, (tl >>> 2) * textureWidth + (sl >>> 2)),
                dst = (q.tmem * 8) & 0xfff;
        if (q.size == 3) {
            for (int i = 0; i < texels; i++) {
                int row = dxt == 0 ? 0 : (int) (((long) (i >>> 1) * dxt) >>> 11),
                        di = ((dst + i * 2) ^ ((row & 1) << 2)) & 0x7ff,
                        si = src + i * 4;
                tmem[di] = (byte) textureByte(si);
                tmem[(di + 1) & 0x7ff] = (byte) textureByte(si + 1);
                tmem[di | 0x800] = (byte) textureByte(si + 2);
                tmem[((di + 1) & 0x7ff) | 0x800] = (byte) textureByte(si + 3);
            }
            return;
        }
        for (int n = 0; n < bytes; n++) {
            int row = dxt == 0 ? 0 : (int) (((long) (n >>> 3) * dxt) >>> 11),
                    di = ((dst + n) ^ ((row & 1) << 2)) & 0xfff;
            tmem[di] = (byte) textureByte(src + n);
        }
    }

    private void loadTile(long w) {
        int tile = (int) (w >>> 24) & 7;
        Tile q = tiles[tile];
        int sl = ((int) (w >>> 44) & 0xfff) >>> 2,
                tl = ((int) (w >>> 32) & 0xfff) >>> 2,
                sh = ((int) (w >>> 12) & 0xfff) >>> 2,
                th = ((int) w & 0xfff) >>> 2;
        copyTexture(q, sl, tl, Math.max(1, sh - sl + 1), Math.max(1, th - tl + 1));
    }

    private void loadTLUT(long w) {
        Tile q = tiles[(int) (w >>> 24) & 7];
        int sl = ((int) (w >>> 44) & 0xfff) >>> 2,
                tl = ((int) (w >>> 32) & 0xfff) >>> 2,
                count = (((int) (w >>> 12) & 0xfff) - ((int) (w >>> 44) & 0xfff) + 4) >>> 2;
        int src = textureAddress + (tl * textureWidth + sl) * 2, dst = (q.tmem * 8) & 0xfff;
        for (int i = 0; i < count; i++) {
            int hi = textureByte(src + i * 2),
                    lo = textureByte(src + i * 2 + 1),
                    entry = dst + i * 8;
            for (int bank = 0; bank < 4; bank++) {
                int di = (entry + bank * 2) & 0xfff;
                tmem[di] = (byte) hi;
                tmem[(di + 1) & 0xfff] = (byte) lo;
            }
        }
    }

    private void copyTexture(Tile q, int sx, int sy, int width, int height) {
        int bpp = bytesPerTexel(q.size),
                dst = (q.tmem * 8) & 0xfff,
                rowBytes = textureBytes(q.size, width),
                line = q.line == 0 ? (q.size == 3 ? width * 2 : rowBytes) : q.line * 8;
        if (q.size == 3) {
            for (int y = 0; y < height; y++)
                for (int x = 0; x < width; x++) {
                    int di = ((dst + y * line + x * 2) ^ ((y & 1) << 2)) & 0x7ff,
                            src =
                                    textureAddress
                                            + (sy + y) * textureBytes(textureSize, textureWidth)
                                            + textureBytes(textureSize, sx + x);
                    tmem[di] = (byte) textureByte(src);
                    tmem[(di + 1) & 0x7ff] = (byte) textureByte(src + 1);
                    tmem[di | 0x800] = (byte) textureByte(src + 2);
                    tmem[((di + 1) & 0x7ff) | 0x800] = (byte) textureByte(src + 3);
                }
            return;
        }
        for (int y = 0; y < height; y++)
            for (int n = 0; n < rowBytes; n++) {
                int di = ((dst + y * line + n) ^ ((y & 1) << 2)) & 0xfff,
                        src =
                                textureAddress
                                        + (sy + y) * textureBytes(q.size, textureWidth)
                                        + textureBytes(q.size, sx)
                                        + n;
                tmem[di] = (byte) textureByte(src);
            }
    }

    private static int bytesPerTexel(int size) {
        return size == 3 ? 4 : size == 2 ? 2 : 1;
    }

    private static int textureBytes(int size, int texels) {
        return size == 0 ? (texels + 1) >>> 1 : texels * bytesPerTexel(size);
    }

    int getTmemByteForTest(int address) {
        return tmem[address & 0xfff] & 255;
    }

    private void fillRectangle(long w) {
        int lrx = (int) (w >>> 44) & 0xfff, lry = (int) (w >>> 32) & 0xfff;
        int ulx = (int) (w >>> 12) & 0xfff, uly = (int) w & 0xfff;
        // RDP rectangles have ordered corners; reversed edges are empty.
        // Sorting the corners turns intentional no-ops into destructive
        // full-surface fills. FillRectangle includes the lower-right sample.
        int x1 = (lrx >>> 2) + 1, y1 = (lry >>> 2) + 1;
        if (traceRectangles && currentRectangleCount < 2048) {
            int p = currentRectangleCount++ * RECTANGLE_WORDS;
            currentRectangles[p] = ulx >>> 2;
            currentRectangles[p + 1] = uly >>> 2;
            currentRectangles[p + 2] = x1;
            currentRectangles[p + 3] = y1;
            currentRectangles[p + 4] = -1;
            currentRectangles[p + 5] = fillColor;
            currentRectangles[p + 6] = 0;
            currentRectangles[p + 7] = 0;
            currentRectangles[p + 8] = 0;
            currentRectangles[p + 9] = otherModesHigh;
            currentRectangles[p + 10] = otherModesLow;
            currentRectangles[p + 11] = colorAddress;
        }
        rectangle(ulx >>> 2, uly >>> 2, x1, y1, -1, 0, 0, 0, 0, false);
    }

    private void textureRectangle(long w, long st, boolean flip) {
        int lrx = (int) (w >>> 44) & 0xfff,
                lry = (int) (w >>> 32) & 0xfff,
                tile = (int) (w >>> 24) & 7,
                ulx = (int) (w >>> 12) & 0xfff,
                uly = (int) w & 0xfff;
        int s = (short) (st >>> 48),
                t = (short) (st >>> 32),
                dsdx = (short) (st >>> 16),
                dtdy = (short) st;
        boolean inclusive = cycleType == 2 || cycleType == 3;
        int x1 = inclusive ? (lrx >>> 2) + 1 : (lrx + 3) >>> 2,
                y1 = inclusive ? (lry >>> 2) + 1 : (lry + 3) >>> 2;
        if (cycleType == 2) {
            if (flip) dtdy >>= 2;
            else dsdx >>= 2;
        }
        if (traceRectangles && currentRectangleCount < 2048) {
            int p = currentRectangleCount++ * RECTANGLE_WORDS;
            currentRectangles[p] = ulx >>> 2;
            currentRectangles[p + 1] = uly >>> 2;
            currentRectangles[p + 2] = x1;
            currentRectangles[p + 3] = y1;
            currentRectangles[p + 4] = tile;
            currentRectangles[p + 5] = s;
            currentRectangles[p + 6] = t;
            currentRectangles[p + 7] = dsdx;
            currentRectangles[p + 8] = dtdy;
            currentRectangles[p + 9] = otherModesHigh;
            currentRectangles[p + 10] = otherModesLow;
            currentRectangles[p + 11] = colorAddress;
        }
        rectangle(ulx >>> 2, uly >>> 2, x1, y1, tile, s, t, dsdx, dtdy, flip);
    }

    private void rectangle(
            int x0,
            int y0,
            int x1,
            int y1,
            int tile,
            int s0,
            int t0,
            int dsdx,
            int dtdy,
            boolean flip) {
        final int originX = x0, originY = y0;
        x0 = clipX(x0);
        x1 = clipX(x1);
        y0 = clipY(y0);
        y1 = clipY(y1);
        for (int y = y0; y < y1; y++)
            for (int x = x0; x < x1; x++) {
                if (tile < 0) {
                    writeFill(x, y);
                    continue;
                }
                int s = flip ? s0 + ((y - originY) * dsdx >> 5) : s0 + ((x - originX) * dsdx >> 5),
                        t =
                                flip
                                        ? t0 + ((x - originX) * dtdy >> 5)
                                        : t0 + ((y - originY) * dtdy >> 5),
                        texel0 =
                                cycleType == 2
                                        ? sampleCopy(tiles[tile], s, t)
                                        : sample(tiles[tile], s, t, 0);
                if (PROFILE_COUNTERS) {
                    rectanglePixels++;
                    if ((texel0 & 0x00ffffff) != 0) rectangleTexelNonBlack++;
                }
                if (cycleType == 2
                        && (otherModesLow & 1) != 0
                        && colorSize == 2
                        && (texel0 >>> 24) == 0) continue;
                int
                        texel1 =
                                cycleType == 1 && twoCycleNeedsSecondTexture
                                        ? sample(tiles[(tile + 1) & 7], s, t, 1)
                                        : texel0,
                        color = combineMode == 0 ? texel0 : combine(0, texel0, texel1);
                if (PROFILE_COUNTERS && (color & 0x00ffffff) != 0) rectangleColorNonBlack++;
                if (writeColor(x, y, color) && PROFILE_COUNTERS) {
                    rectangleWritten++;
                    int pixel = y * colorWidth + x;
                    if (colorSize == 2) {
                        if ((framebuffer16(colorAddress + pixel * 2) & 0xfffe) != 0)
                            rectangleStoredNonBlack++;
                    } else if (colorSize == 3
                            && ((memory.read32(colorAddress + pixel * 4) >>> 8) & 0x00ffffff) != 0)
                        rectangleStoredNonBlack++;
                }
            }
    }

    private void writeFill(int x, int y) {
        int pixel = y * colorWidth + x;
        if (colorSize == 3) {
            int address = colorAddress + pixel * 4, a = address & 0x1fffffff;
            if (a >= 0 && a + 3 < rdram.length) {
                boardRam.transfer(-4);
                rdram[a] = (byte) (fillColor >>> 24);
                rdram[a + 1] = (byte) (fillColor >>> 16);
                rdram[a + 2] = (byte) (fillColor >>> 8);
                rdram[a + 3] = (byte) fillColor;
            } else memory.write32(address, fillColor);
            return;
        }
        if (colorSize == 2) {
            framebuffer16(colorAddress + pixel * 2, fillColor >>> ((1 - (pixel & 1)) * 16));
            return;
        }
        if (colorSize == 1) {
            writeNativeByte(colorAddress + pixel, fillColor >>> ((3 - (pixel & 3)) * 8));
            return;
        }
        int address = colorAddress + (pixel >>> 1),
                old = readNativeByte(address),
                shift = (1 - (pixel & 1)) * 4,
                nibble = (fillColor >>> ((7 - (pixel & 7)) * 4)) & 15;
        writeNativeByte(address, (old & ~(15 << shift)) | (nibble << shift));
    }

    private int readNativeByte(int address) {
        int a = address & 0x1fffffff;
        return a >= 0 && a < rdram.length ? boardReadByte(a) : memory.readByte(address);
    }

    private void writeNativeByte(int address, int value) {
        int a = address & 0x1fffffff;
        if (a >= 0 && a < rdram.length) {
            boardRam.transfer(-1);
            rdram[a] = (byte) value;
        } else memory.writeByte(address, value);
    }

    private int sample(Tile q, int sFixed, int tFixed, int cycle) {
        sFixed = clampAndShiftCoord(sFixed, q.sl, q.sh, q.shiftS, q.clampS);
        tFixed = clampAndShiftCoord(tFixed, q.tl, q.th, q.shiftT, q.clampT);
        int s = sFixed >> 5, t = tFixed >> 5;
        boolean sampleQuad = (otherModesHigh & 0x02000) != 0,
                filter = sampleQuad && (otherModesHigh & (cycle == 0 ? 0x00800 : 0x00400)) != 0;
        if (!filter) return samplePoint(q, s, t);
        // Integral coordinates have unit weight on the first texel. Keep
        // all accesses when diagnostics count individual texture samples.
        if (!PROFILE_COUNTERS && ((sFixed | tFixed) & 31) == 0) return samplePoint(q, s, t);
        int sf = sFixed & 31,
                tf = tFixed & 31,
                c10 = samplePoint(q, s + 1, t),
                c01 = samplePoint(q, s, t + 1);
        if ((otherModesHigh & 0x01000) != 0 && sf == 16 && tf == 16)
            return average4(samplePoint(q, s, t), c10, c01, samplePoint(q, s + 1, t + 1));
        if (sf + tf >= 32) return filterUpper(c10, c01, samplePoint(q, s + 1, t + 1), sf, tf);
        return filterLower(samplePoint(q, s, t), c10, c01, sf, tf);
    }

    private int sampleCopy(Tile q, int sFixed, int tFixed) {
        sFixed = shiftCoord(sFixed, q.sl, q.shiftS);
        tFixed = shiftCoord(tFixed, q.tl, q.shiftT);
        return samplePoint(q, sFixed >> 5, tFixed >> 5);
    }

    private int samplePoint(Tile q, int s, int t) {
        if (PROFILE_COUNTERS) sampleCount[(q.format << 2) | q.size]++;
        s = maskCoord(s, q.maskS, q.mirrorS);
        t = maskCoord(t, q.maskT, q.mirrorT);
        int index;
        if (q.size == 0) index = q.base + t * q.lineBytes + (s >>> 1);
        else index = q.base + t * q.lineBytes + s * bytesPerTexel(q.size);
        index = (index ^ ((t & 1) << 2)) & 0xfff;
        if (q.format == 2) {
            int ci;
            if (q.size == 0) {
                int packed = tmem[index] & 255;
                ci = ((s & 1) == 0 ? packed >>> 4 : packed & 15) + (q.palette << 4);
            } else ci = tmem[index] & 255;
            int palette = (0x800 + (ci << 3)) & 0xfff,
                    p = ((tmem[palette] & 255) << 8) | (tmem[(palette + 1) & 0xfff] & 255);
            return (otherModesHigh & 0x04000) != 0 ? ia16(p) : rgba16(p);
        }
        if (q.format == 0 && q.size == 2)
            return rgba16(((tmem[index] & 255) << 8) | (tmem[(index + 1) & 0xfff] & 255));
        if (q.format == 0 && q.size == 3) {
            int lo = ((q.base + t * q.lineBytes + s * 2) ^ ((t & 1) << 2)) & 0x7ff,
                    r = tmem[lo] & 255,
                    g = tmem[(lo + 1) & 0x7ff] & 255,
                    b = tmem[lo | 0x800] & 255,
                    a = tmem[((lo + 1) & 0x7ff) | 0x800] & 255;
            return (a << 24) | (r << 16) | (g << 8) | b;
        }
        if (q.format == 3) {
            int packed = tmem[index] & 255;
            if (q.size == 0) {
                int n = (s & 1) == 0 ? packed >>> 4 : packed & 15,
                        i = ((n >>> 1) * 255 + 3) / 7,
                        a = (n & 1) != 0 ? 255 : 0;
                return (a << 24) | (i << 16) | (i << 8) | i;
            }
            if (q.size == 1) {
                int i = (packed >>> 4) * 17, a = (packed & 15) * 17;
                return (a << 24) | (i << 16) | (i << 8) | i;
            }
            if (q.size == 2) {
                int i = packed, a = tmem[(index + 1) & 0xfff] & 255;
                return (a << 24) | (i << 16) | (i << 8) | i;
            }
        }
        if (q.format == 4) {
            int packed = tmem[index] & 255,
                    i = q.size == 0 ? (((s & 1) == 0 ? packed >>> 4 : packed & 15) * 17) : packed;
            return (i << 24) | (i << 16) | (i << 8) | i;
        }
        if (PROFILE_COUNTERS) sampleFallbackCount++;
        return envColor;
    }

    private static int ia16(int p) {
        int i = p >>> 8, a = p & 255;
        return (a << 24) | (i << 16) | (i << 8) | i;
    }

    private static int filterLower(int c00, int c10, int c01, int sx, int sy) {
        int a = triLower(c00, c10, c01, sx, sy, 24),
                r = triLower(c00, c10, c01, sx, sy, 16),
                g = triLower(c00, c10, c01, sx, sy, 8),
                b = triLower(c00, c10, c01, sx, sy, 0);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int filterUpper(int c10, int c01, int c11, int sx, int sy) {
        int a = triUpper(c10, c01, c11, sx, sy, 24),
                r = triUpper(c10, c01, c11, sx, sy, 16),
                g = triUpper(c10, c01, c11, sx, sy, 8),
                b = triUpper(c10, c01, c11, sx, sy, 0);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int average4(int a, int b, int c, int d) {
        int aa = ((a >>> 24) + (b >>> 24) + (c >>> 24) + (d >>> 24) + 2) >> 2,
                r =
                        ((a >>> 16 & 255)
                                        + (b >>> 16 & 255)
                                        + (c >>> 16 & 255)
                                        + (d >>> 16 & 255)
                                        + 2)
                                >> 2,
                g =
                        ((a >>> 8 & 255) + (b >>> 8 & 255) + (c >>> 8 & 255) + (d >>> 8 & 255) + 2)
                                >> 2,
                bl = ((a & 255) + (b & 255) + (c & 255) + (d & 255) + 2) >> 2;
        return (aa << 24) | (r << 16) | (g << 8) | bl;
    }

    private static int triLower(int c00, int c10, int c01, int sx, int sy, int shift) {
        int a = c00 >>> shift & 255, b = c10 >>> shift & 255, c = c01 >>> shift & 255;
        return clamp8(a + ((sx * (b - a) + sy * (c - a) + 16) >> 5));
    }

    private static int triUpper(int c10, int c01, int c11, int sx, int sy, int shift) {
        int a = c10 >>> shift & 255, b = c01 >>> shift & 255, c = c11 >>> shift & 255;
        return clamp8(c + (((32 - sx) * (b - c) + (32 - sy) * (a - c) + 16) >> 5));
    }

    static int coord(int x, int size, int mask, boolean mirror, boolean clamp) {
        if (clamp || mask == 0) x = Math.max(0, Math.min(size - 1, x));
        if (mask != 0) {
            int span = 1 << mask;
            if (mirror) {
                x &= (span << 1) - 1;
                if (x >= span) x = (span << 1) - 1 - x;
            } else x &= span - 1;
        }
        return x;
    }

    static int maskCoord(int coord, int maskBits, boolean mirror) {
        if (maskBits != 0) {
            int mask = 1 << maskBits;
            if (mirror) coord ^= Math.max((coord & mask) - 1, 0);
            coord &= mask - 1;
        }
        return coord;
    }

    static int shiftCoord(int coord, int lo, int shift) {
        coord = Math.max(-0x8000, Math.min(0x7fff, coord));
        if (shift < 11) coord >>= shift;
        else {
            coord <<= 32 - shift;
            coord >>= 16;
        }
        return coord - (lo << 3);
    }

    static int clampAndShiftCoord(int coord, int lo, int hi, int shift, boolean clamp) {
        coord = Math.max(-0x8000, Math.min(0x7fff, coord));
        if (shift < 11) coord >>= shift;
        else {
            coord <<= 32 - shift;
            coord >>= 16;
        }
        if (clamp) {
            if ((coord >> 3) >= hi) return (((hi >> 2) - (lo >> 2)) & 0x3ff) << 5;
            return Math.max(coord - (lo << 3), 0);
        }
        return coord - (lo << 3);
    }

    private static int join(int high, int low, boolean second) {
        return second
                ? (high << 16) | (low & 0xffff)
                : (high & 0xffff0000) | ((low >>> 16) & 0xffff);
    }

    private void triangle(int p, int op) {
        final boolean diagnostics = PROFILE_COUNTERS || TRACE_EMPTY_TRIANGLES;
        if (diagnostics) frameTriangles++;
        long pixelsBefore = diagnostics ? frameTrianglePixels : 0;
        int w0 = readCommand32(p),
                w1 = readCommand32(p + 4),
                xl = decodeEdgeX(readCommand32(p + 8)),
                dxldy = decodeEdgeDerivative(readCommand32(p + 12)),
                xh = decodeEdgeX(readCommand32(p + 16)),
                dxhdy = decodeEdgeDerivative(readCommand32(p + 20)),
                xm = decodeEdgeX(readCommand32(p + 24)),
                dxmdy = decodeEdgeDerivative(readCommand32(p + 28));
        int yl = sign14(w0), ym = sign14(w1 >>> 16), yh = sign14(w1);
        boolean flip = (w0 & 0x00800000) != 0;
        boolean shaded = (op & 4) != 0, textured = (op & 2) != 0;
        int tile = (w0 >>> 16) & 7, extra = p + 32;
        int cr = 0,
                cg = 0,
                cb = 0,
                ca = 0,
                drdx = 0,
                dgdx = 0,
                dbdx = 0,
                dadx = 0,
                drde = 0,
                dgde = 0,
                dbde = 0,
                dade = 0,
                drdy = 0,
                dgdy = 0,
                dbdy = 0,
                dady = 0;
        if (shaded) {
            int[] q = triangleWords;
            for (int i = 0; i < 16; i++) q[i] = readCommand32(extra + i * 4);
            cr = join(q[0], q[4], false);
            cg = join(q[0], q[4], true);
            cb = join(q[1], q[5], false);
            ca = join(q[1], q[5], true);
            drdx = join(q[2], q[6], false);
            dgdx = join(q[2], q[6], true);
            dbdx = join(q[3], q[7], false);
            dadx = join(q[3], q[7], true);
            drde = join(q[8], q[12], false);
            dgde = join(q[8], q[12], true);
            dbde = join(q[9], q[13], false);
            dade = join(q[9], q[13], true);
            drdy = join(q[10], q[14], false);
            dgdy = join(q[10], q[14], true);
            dbdy = join(q[11], q[15], false);
            dady = join(q[11], q[15], true);
            extra += 64;
        }
        int ts = 0,
                tt = 0,
                tw = 0,
                dsdx = 0,
                dtdx = 0,
                dwdx = 0,
                dsde = 0,
                dtde = 0,
                dwde = 0,
                dsdy = 0,
                dtdy = 0,
                dwdy = 0;
        if (textured) {
            int[] q = triangleWords;
            for (int i = 0; i < 16; i++) q[i] = readCommand32(extra + i * 4);
            ts = join(q[0], q[4], false);
            tt = join(q[0], q[4], true);
            tw = join(q[1], q[5], false);
            dsdx = join(q[2], q[6], false);
            dtdx = join(q[2], q[6], true);
            dwdx = join(q[3], q[7], false);
            dsde = join(q[8], q[12], false);
            dtde = join(q[8], q[12], true);
            dwde = join(q[9], q[13], false);
            dsdy = join(q[10], q[14], false);
            dtdy = join(q[10], q[14], true);
            dwdy = join(q[11], q[15], false);
            extra += 64;
        }
        boolean depth = (op & 1) != 0;
        int z = 0, dzdx = 0, dzde = 0, dzdy = 0;
        if (depth) {
            z = readCommand32(extra);
            dzdx = readCommand32(extra + 4);
            dzde = readCommand32(extra + 8);
            dzdy = readCommand32(extra + 12);
        }
        // XH/XM and the interpolants are anchored at the first quarter-line
        // of the containing pixel, not at YH itself.  Also keep the partial
        // top scanline: valid quarter samples in it are real coverage.
        int base = yh & ~3, yLo = Math.max(yh, scissorY0Q), yHi = Math.min(yl, scissorY1Q);
        if (yHi <= yLo) {
            if (diagnostics) {
                frameTriangleDegenerateY++;
                frameTriangleNoPixels++;
            }
            return;
        }
        int y0 = yLo >> 2, y1 = (yHi + 3) >> 2;
        int[] spanLeft8 = spanLeftScratch, spanRight8 = spanRightScratch;
        final boolean primitiveDepth = (otherModesLow & 4) != 0,
                antiAlias = (otherModesLow & 8) != 0,
                perspective = (otherModesHigh & 0x80000) != 0;
        final boolean
                useDepth =
                        depthAddress != 0
                                && (depth || primitiveDepth)
                                && ((otherModesLow & 0x30) != 0),
                secondTexture = cycleType == 1 && twoCycleNeedsSecondTexture;
        if (diagnostics && useDepth) {
            if ((otherModesLow & 0x20) != 0) frameTriangleZUpdate++;
            else if ((otherModesLow & 0x10) != 0) frameTriangleZCompareOnly++;
        }
        final int dzPix = primitiveDepth ? primitiveDZ : normalizeDZ(attributeDZ(dzdx, dzdy)),
                dzCompressed = compressDZ(dzPix);
        final Tile texture0 = textured ? tiles[tile] : null,
                texture1 = textured && secondTexture ? tiles[(tile + 1) & 7] : null;
        for (int y = clipY(y0); y < clipY(y1); y++) {
            int minLeft8 = Integer.MAX_VALUE,
                    maxRight8 = Integer.MIN_VALUE,
                    loX8 = scissorX0Q << 1,
                    hiX8 = scissorX1Q << 1;
            boolean covered = false, allOver = true, allUnder = true;
            for (int sp = 0; sp < 4; sp++) {
                int sy = (y << 2) + sp;
                // Triangle setup discards one X precision bit, leaving the
                // rasterizer with a signed 27-bit edge.  Parallel-RDP wraps the
                // interpolated edge back to that width before quantization;
                // without this, an overflow turns into a huge screen-spanning
                // wedge instead of the hardware edge coordinate.
                int mj = signN(xh + (sy - base) * dxhdy, 27);
                int mn = signN(sy < ym ? xm + (sy - base) * dxmdy : xl + (sy - ym) * dxldy, 27);
                int l8 = clipQuantizeX8(flip ? mj : mn, loX8, hiX8),
                        r8 = clipQuantizeX8(flip ? mn : mj, loX8, hiX8);
                allOver &= Math.min(l8, r8) >= hiX8;
                allUnder &= Math.max(l8, r8) <= loX8;
                // The hardware crossing test uses the wrapped signed 28-bit
                // edge before scissor clipping and ignores bits below 14.
                boolean crossed = edgesCrossed(mj << 1, mn << 1, flip);
                if (crossed && diagnostics) frameTriangleCrossedSamples++;
                if (crossed && DEBUG_UNCULL_CROSSED_EDGES) {
                    int swap = l8;
                    l8 = r8;
                    r8 = swap;
                    crossed = false;
                }
                if (crossed || sy < yLo || sy >= yHi) {
                    spanLeft8[sp] = 0xffff;
                    spanRight8[sp] = 0;
                    continue;
                }
                l8 = Math.max(loX8, Math.min(hiX8, l8));
                r8 = Math.max(loX8, Math.min(hiX8, r8));
                spanLeft8[sp] = l8;
                spanRight8[sp] = r8;
                if (l8 < minLeft8) minLeft8 = l8;
                if (r8 > maxRight8) maxRight8 = r8;
                covered = true;
            }
            if (!covered || allOver || allUnder) continue;
            boolean offset = !((dxhdy < 0) ^ flip);
            int row = y - (yh >> 2), major = xh + row * (dxhdy << 2);
            if (offset) major += 3 * dxhdy;
            int majorX = signN(major >> 15, 12), xfrac = (major >> 7) & 255;
            int x0 = clipX(minLeft8 >> 3), x1 = clipX((maxRight8 >> 3) + 1);
            if (TRACE_PIXEL != null
                    && y == TRACE_PIXEL[1]
                    && TRACE_PIXEL[0] >= x0 - 1
                    && TRACE_PIXEL[0] <= x1
                    && currentPixelTraceCount < PIXEL_TRACE_LIMIT) {
                int q = currentPixelTraceCount++ * PIXEL_TRACE_WORDS,
                        currentCoverage = coverageMask(spanLeft8, spanRight8, TRACE_PIXEL[0]);
                currentPixelTrace[q] = p;
                currentPixelTrace[q + 1] = op;
                currentPixelTrace[q + 2] = flip ? 1 : 0;
                currentPixelTrace[q + 3] = x0;
                currentPixelTrace[q + 4] = x1;
                currentPixelTrace[q + 5] = currentCoverage;
                for (int sample = 0; sample < 4; sample++) {
                    currentPixelTrace[q + 6 + sample * 2] = spanLeft8[sample];
                    currentPixelTrace[q + 7 + sample * 2] = spanRight8[sample];
                }
                currentPixelTrace[q + 14] = colorAddress;
            }
            int fullStart =
                    Math.max(
                            Math.max(spanLeft8[0], spanLeft8[1]),
                            Math.max(spanLeft8[2], spanLeft8[3]));
            int fullEnd =
                    Math.min(
                            Math.min(spanRight8[0], spanRight8[1]),
                            Math.min(spanRight8[2], spanRight8[3]));
            fullStart = (fullStart + 7) >> 3;
            fullEnd = (fullEnd + 1) >> 3;
            int rStep = drdx & ~31,
                    gStep = dgdx & ~31,
                    bStep = dbdx & ~31,
                    aStep = dadx & ~31,
                    sStep = dsdx & ~31,
                    tStep = dtdx & ~31,
                    wStep = dwdx & ~31,
                    zStep = dzdx;
            int rAcc = spanAttribute(cr, drdx, rStep, drde, drdy, row, offset, xfrac, x0, majorX);
            int gAcc = spanAttribute(cg, dgdx, gStep, dgde, dgdy, row, offset, xfrac, x0, majorX);
            int bAcc = spanAttribute(cb, dbdx, bStep, dbde, dbdy, row, offset, xfrac, x0, majorX);
            int aAcc = spanAttribute(ca, dadx, aStep, dade, dady, row, offset, xfrac, x0, majorX);
            int sAcc = spanAttribute(ts, dsdx, sStep, dsde, dsdy, row, offset, xfrac, x0, majorX);
            int tAcc = spanAttribute(tt, dtdx, tStep, dtde, dtdy, row, offset, xfrac, x0, majorX);
            int wAcc = spanAttribute(tw, dwdx, wStep, dwde, dwdy, row, offset, xfrac, x0, majorX);
            int zAcc = spanAttribute(z, dzdx, zStep, dzde, dzdy, row, offset, xfrac, x0, majorX);
            for (int x = x0;
                    x < x1;
                    x++, rAcc += rStep, gAcc += gStep, bAcc += bStep, aAcc += aStep, sAcc += sStep,
                            tAcc += tStep, wAcc += wStep, zAcc += zStep) {
                int coverage =
                        x >= fullStart && x < fullEnd
                                ? 255
                                : coverageMask(spanLeft8, spanRight8, x);
                if (coverage == 0 || (!antiAlias && (coverage & 0x80) == 0)) continue;
                int coverageCount = COVERAGE_COUNT[coverage] & 255;
                if (diagnostics) frameTrianglePixels++;
                boolean visible = true;
                int depthPixelAddress = 0, depthPixelZ = 0;
                if (useDepth) {
                    int zv = primitiveDepth ? primitiveZ : zAcc;
                    depthPixelZ =
                            interpolateZ(
                                    zv,
                                    primitiveDepth ? 0 : dzdx,
                                    primitiveDepth ? 0 : dzdy,
                                    coverage);
                    depthPixelAddress = depthAddress + (y * colorWidth + x) * 2;
                    if (!depthTest(depthPixelAddress, depthPixelZ, dzPix, coverageCount, x, y)) {
                        if (diagnostics) frameTriangleDepthReject++;
                        visible = false;
                    }
                }
                // Rejected fragments cannot write color or depth. Preserve
                // pre-depth texture and shade statistics in diagnostic mode.
                if (!visible && !diagnostics) continue;
                int r = interpolateColor(rAcc, drdx, drdy, coverage);
                int g = interpolateColor(gAcc, dgdx, dgdy, coverage);
                int bl = interpolateColor(bAcc, dbdx, dbdy, coverage);
                int al = interpolateColor(aAcc, dadx, dady, coverage);
                int shade = DEBUG_WHITE_SHADE ? 0xffffffff : (al << 24) | (r << 16) | (g << 8) | bl,
                        color = shade,
                        texel0 = 0,
                        texel1 = 0;
                if (textured) {
                    int ss = (int) (sAcc >> 16), tx = (int) (tAcc >> 16), ww = (int) (wAcc >> 16);
                    if (perspective) {
                        ss = perspectiveCoordinate(ss, ww);
                        tx = perspectiveCoordinate(tx, ww);
                    }
                    texel0 = sample(texture0, ss, tx, 0);
                    texel1 = secondTexture ? sample(texture1, ss, tx, 1) : texel0;
                }
                if (DEBUG_WHITE_TEXTURE && textured) texel0 = texel1 = 0xffffffff;
                if (combineMode != 0) color = combine(shade, texel0, texel1);
                if (DEBUG_FLAT_TRIANGLES) {
                    color = 0xffffffff;
                    al = 255;
                }
                if (diagnostics) {
                    if ((color & 0x00ffffff) != 0) frameTriangleNonBlack++;
                    if ((color >>> 24) == 0) frameTriangleAlphaZero++;
                }
                if (visible) {
                    boolean wrote =
                            DEBUG_FLAT_TRIANGLES
                                    ? debugWriteFlat(x, y)
                                    : writeColor(x, y, color, al, coverageCount);
                    if (wrote && useDepth && (otherModesLow & 0x20) != 0)
                        storeDepth(depthPixelAddress, depthPixelZ, dzCompressed);
                }
            }
        }
        if (diagnostics && frameTrianglePixels == pixelsBefore) {
            frameTriangleNoPixels++;
            if (currentEmptyTriangleCount < EMPTY_TRIANGLE_LIMIT) {
                int q = currentEmptyTriangleCount++ * EMPTY_TRIANGLE_WORDS;
                currentEmptyTriangles[q] = p;
                currentEmptyTriangles[q + 1] = op;
                currentEmptyTriangles[q + 2] = flip ? 1 : 0;
                currentEmptyTriangles[q + 3] = yh;
                currentEmptyTriangles[q + 4] = ym;
                currentEmptyTriangles[q + 5] = yl;
                currentEmptyTriangles[q + 6] = xh;
                currentEmptyTriangles[q + 7] = xm;
                currentEmptyTriangles[q + 8] = xl;
                currentEmptyTriangles[q + 9] = dxhdy;
                currentEmptyTriangles[q + 10] = dxmdy;
                currentEmptyTriangles[q + 11] = dxldy;
            }
            if (TRACE_EMPTY_TRIANGLES)
                System.out.printf(
                        "[N64-RDP] empty @%08X op=%02X flip=%s y=%d,%d,%d x=%d,%d,%d dx=%d,%d,%d%n",
                        p, op, flip, yh, ym, yl, xh, xm, xl, dxhdy, dxmdy, dxldy);
        }
    }

    static boolean edgesCrossed(int major, int minor, boolean flip) {
        int mask = 0x3fff << 14, a = (major ^ (1 << 27)) & mask, b = (minor ^ (1 << 27)) & mask;
        return flip ? b < a : a < b;
    }

    static int spanAttribute(
            int start,
            int dx,
            int pixelStep,
            int de,
            int dy,
            int row,
            boolean offset,
            int xfrac,
            int x,
            int majorX) {
        int value = start + row * de, diff = 0;
        if (offset) {
            int deh = de & ~0x1ff, dyh = dy & ~0x1ff;
            diff = deh - (deh >> 2) - dyh + (dyh >> 2);
        }
        int anchored = ((value & ~0x1ff) + diff - xfrac * ((dx >> 8) & ~1)) & ~0x3ff;
        return anchored + (x - majorX) * pixelStep;
    }
    /** Parallel-RDP stores edge X with the command's ignored low bit removed. */
    static int decodeEdgeX(int word) {
        return signN(word, 28) >> 1;
    }
    /** Edge slopes discard the command's two padding bits and one precision bit. */
    static int decodeEdgeDerivative(int word) {
        return signN(word >>> 2, 28) >> 1;
    }
    /** Convert the shifted signed 16.16 edge to sticky signed 16.3. */
    static int quantizeX8(int x) {
        return (x >> 12) | ((x & 0xfff) != 0 ? 1 : 0);
    }
    /** CEN64's signed 28-bit edge clamp, expressed in our one-bit-shifted edge representation. */
    static int clipQuantizeX8(int x, int minimum, int maximum) {
        int raw = x << 1,
                sticky = ((raw >> 1) & 0x1fff) != 0 ? 1 : 0,
                snapped = ((raw >> 13) & 0x1ffe) | sticky;
        boolean under = (raw & 0x08000000) != 0 || (snapped < minimum && (raw & 0x04000000) == 0);
        snapped = under ? minimum : ((raw >> 13) & 0x3ffe) | sticky;
        boolean over = (snapped & 0x2000) != 0 || (snapped & 0x1fff) >= maximum;
        return (over ? maximum : snapped) & 0x1fff;
    }

    static int coverageMask(int[] left, int[] right, int x) {
        int mask = 0, base = x << 3;
        for (int y = 0; y < 4; y++) {
            int sx0 = base + ((y & 1) << 1), sx1 = sx0 + 4;
            if (sx0 >= left[y] && sx0 < right[y]) mask |= 1 << (7 - y - ((y & 2) != 0 ? 2 : 0));
            if (sx1 >= left[y] && sx1 < right[y]) mask |= 1 << (5 - y - ((y & 2) != 0 ? 2 : 0));
        }
        return mask;
    }

    private static int coverageX(int coverage) {
        return COVERAGE_X[coverage] & 255;
    }

    private static int coverageY(int coverage) {
        return COVERAGE_Y[coverage] & 255;
    }

    private static int interpolateColor(int value, int dx, int dy, int coverage) {
        if (coverage == 255) return clamp9(value >> 16);
        int v = value >> 14;
        v =
                (v << 2)
                        + coverageX(coverage) * signN(dx >> 14, 13)
                        + coverageY(coverage) * signN(dy >> 14, 13);
        return clamp9(v >> 4);
    }

    private static int clamp9(int value) {
        value -= 0x80;
        value = (value << 23) >> 23;
        value += 0x80;
        return clamp8(value);
    }

    static int interpolateZ(int value, int dx, int dy, int coverage) {
        // The RDP first exposes bits 10..31 as an unsigned 22-bit value.
        // Treating the Java int as signed here turns valid far-Z values into
        // negative depths and makes complete polygons fail the Z comparison.
        if (coverage == 255) return clampZ(value >>> 13);
        int v = (value >> 10) & 0x3fffff;
        v =
                (v << 2)
                        + coverageX(coverage) * signN(dx >> 10, 22)
                        + coverageY(coverage) * signN(dy >> 10, 22);
        return clampZ(v >> 5);
    }

    static int clampZ(int z) {
        switch ((z & 0x60000) >>> 17) {
            case 2:
                return 0x3ffff;
            case 3:
                return 0;
            default:
                return z & 0x3ffff;
        }
    }

    static int compressZ(int z) {
        int inv = Math.max(0x3ffff - z, 1),
                msb = 31 - Integer.numberOfLeadingZeros(inv),
                exponent = Math.max(0, Math.min(7, 17 - msb)),
                shift = Math.max(6 - exponent, 0),
                mantissa = (z >> shift) & 0x7ff;
        return (exponent << 11) | mantissa;
    }

    static int decompressZ(int z) {
        int exponent = z >> 11,
                mantissa = z & 0x7ff,
                shift = Math.max(6 - exponent, 0),
                base = 0x40000 - (0x40000 >> exponent);
        return (mantissa << shift) + base;
    }

    private static int attributeDZ(int dx, int dy) {
        int x = dx >> 16, y = dy >> 16;
        return (x < 0 ? (~x & 0x7fff) : x) + (y < 0 ? (~y & 0x7fff) : y);
    }

    static int normalizeDZ(int dz) {
        dz &= 0xffff;
        if ((dz & 0xc000) != 0) return 0x8000;
        if (dz == 0) return 1;
        if (dz == 1) return 3;
        return Integer.highestOneBit(dz) << 1;
    }

    static int compressDZ(int dz) {
        return dz == 0 ? 0 : 31 - Integer.numberOfLeadingZeros(dz);
    }

    private boolean depthTest(int address, int z, int dz, int coverage, int x, int y) {
        boolean compare = !DEBUG_BYPASS_DEPTH_COMPARE && (otherModesLow & 0x10) != 0, pass = true;
        if (compare) {
            int word = framebuffer16(address),
                    memoryCompressed = word >>> 2,
                    memoryZ = decompressZ(memoryCompressed),
                    memoryDZCompressed = ((word & 3) << 2) | hiddenBits(address),
                    memoryDZ = 1 << memoryDZCompressed,
                    precision = (memoryCompressed >>> 11) & 15;
            boolean coplanar = false;
            if (precision < 3) {
                if (memoryDZ != 0x8000) memoryDZ = Math.max(memoryDZ << 1, 16 >> precision);
                else {
                    coplanar = true;
                    memoryDZ = 0xffff;
                }
            }
            int combined = Integer.highestOneBit(dz | memoryDZ), interpenetratingDZ = combined;
            combined <<= 3;
            boolean farther = coplanar || z + combined >= memoryZ;
            int memoryCoverage = (otherModesLow & 0x40) != 0 ? readCoverage(x, y) : 7;
            boolean overflow = coverage + memoryCoverage >= 8,
                    maxZ = memoryZ == 0x3ffff,
                    front = z < memoryZ,
                    nearer = coplanar || z - combined <= memoryZ;
            switch ((otherModesLow >>> 10) & 3) {
                case 0:
                    pass = maxZ || (overflow ? front : nearer);
                    break;
                case 1:
                    if (!front || !farther || !overflow) pass = maxZ || (overflow ? front : nearer);
                    else {
                        int shift = compressDZ(interpenetratingDZ & 0xffff),
                                coefficient = ((memoryZ >> shift) - (z >> shift)) & 15;
                        pass = ((coefficient * coverage) >> 3) > 0;
                    }
                    break;
                case 2:
                    pass = front || maxZ;
                    break;
                default:
                    pass = farther && nearer && !maxZ;
                    break;
            }
            if (PROFILE_COUNTERS && !pass) {
                int delta = z - memoryZ;
                if (delta == 0) frameTriangleDepthEqualReject++;
                else if (delta > 0 && delta <= 8) frameTriangleDepthNearReject++;
                else frameTriangleDepthFarReject++;
            }
        }
        return pass;
    }

    private void storeDepth(int address, int z, int dzCompressed) {
        int compressed = compressZ(z);
        framebuffer16(address, (compressed << 2) | (dzCompressed >>> 2), dzCompressed & 3);
    }

    private int readCoverage(int x, int y) {
        int pixel = y * colorWidth + x,
                address =
                        (colorAddress
                                        + (colorSize == 3
                                                ? pixel * 4
                                                : colorSize == 2
                                                        ? pixel * 2
                                                        : colorSize == 1 ? pixel : pixel >>> 1))
                                & 0x1fffffff;
        if (colorSize == 2) {
            int word = framebuffer16(address);
            return ((word & 1) << 2) | hiddenBits(address);
        }
        if (colorSize == 3) {
            int rgba =
                    address >= 0 && address + 3 < rdram.length
                            ? ram32(address)
                            : memory.read32(address);
            return (rgba >>> 5) & 7;
        }
        return 7;
    }

    private static int clamp8(int x) {
        return x < 0 ? 0 : x > 255 ? 255 : x;
    }

    private static int clamp16(int x) {
        return x < 0 ? 0 : x > 65535 ? 65535 : x;
    }

    private static int modulate(int a, int b) {
        int aa = (a >>> 24) * ((b >>> 24) & 255) / 255,
                r = ((a >>> 16) & 255) * ((b >>> 16) & 255) / 255,
                g = ((a >>> 8) & 255) * ((b >>> 8) & 255) / 255,
                bl = (a & 255) * (b & 255) / 255;
        return (aa << 24) | (r << 16) | (g << 8) | bl;
    }
    // S and T share W. Precompute only the 15-bit normalization and
    // reciprocal, keeping signed overflow and W carry in the pixel path.
    private static final int[] RECIPROCAL = new int[32768];

    static {
        for (int divisor = 0; divisor < RECIPROCAL.length; divisor++) {
            int shift = divisor == 0 ? 14 : Integer.numberOfLeadingZeros(divisor) - 17;
            int normalized = (divisor << shift) & 0x3fff, index = (normalized >>> 8) << 1;
            int rcp =
                    ((PERSPECTIVE_TABLE[index + 1] * (normalized & 255)) >> 10)
                            + PERSPECTIVE_TABLE[index];
            RECIPROCAL[divisor] = (rcp << 4) | shift;
        }
    }

    static int perspectiveCoordinate(int coordinate, int w) {
        if ((short) w <= 0) return 0x7fff;
        int packed = RECIPROCAL[w & 0x7fff], shift = packed & 15;
        int product = (short) coordinate * (packed >> 4),
                mask = 0x3fffffff & -((1 << 29) >> shift),
                overflow = product & mask;
        if (overflow != 0 && overflow != mask) return (product & (1 << 29)) == 0 ? 0x7fff : -0x8000;
        int value = shift != 14 ? product >> (13 - shift) : product << 1;
        return Math.max(-0x10000, Math.min(0xffff, value));
    }

    private int combine(int shade, int texel0, int texel1) {
        if (cycleType == 2) return texel0;
        // Two cycles: shade * texture, then combined * primitive + environment.
        // The intermediate product is 0..254. Clamp only after cycle two.
        if (cycleType == 1 && combineMode == 0x40fe03fffff378L) {
            int result = texel0 & 0xff000000;
            for (int shift = 0; shift <= 16; shift += 8) {
                int first =
                        combineEquation((shade >>> shift) & 255, 0, (texel0 >>> shift) & 255, 0);
                int second =
                        combineEquation(
                                first, 0, (primColor >>> shift) & 255, (envColor >>> shift) & 255);
                result |= clampCombiner(second) << shift;
            }
            return result;
        }
        if (cycleType == 0) {
            switch (combinerFast) {
                case 1:
                    return shade;
                case 2:
                    return texel0;
                case 3:
                    return (combinerProductRGB(texel0, shade) & 0x00ffffff) | (shade & 0xff000000);
                case 4:
                    return combinerProductARGB(primColor, texel0);
                case 5:
                    return tint(texel0);
            }
        }
        long combined = 0;
        if (cycleType == 1) {
            combined = combineCycleRaw(0, combined, shade, texel0, texel1);
            int tmp = texel0;
            texel0 = texel1;
            texel1 = tmp;
        }
        combined = combineCycleRaw(1, combined, shade, texel0, texel1);
        return packClampedCombined(combined);
    }

    private int tint(int texel) {
        int result = combineEquation(primColor >>> 24, 0, texel >>> 24, 0) << 24;
        for (int shift = 0; shift <= 16; shift += 8) {
            int env = (envColor >>> shift) & 255;
            result |=
                    combineEquation((primColor >>> shift) & 255, env, (texel >>> shift) & 255, env)
                            << shift;
        }
        return result;
    }

    private static int combinerProductRGB(int a, int b) {
        int r = clampCombiner(combineEquation((a >>> 16) & 255, 0, (b >>> 16) & 255, 0)),
                g = clampCombiner(combineEquation((a >>> 8) & 255, 0, (b >>> 8) & 255, 0)),
                bl = clampCombiner(combineEquation(a & 255, 0, b & 255, 0));
        return (r << 16) | (g << 8) | bl;
    }

    private static int combinerProductARGB(int a, int b) {
        int al = clampCombiner(combineEquation(a >>> 24, 0, b >>> 24, 0));
        return (al << 24) | combinerProductRGB(a, b);
    }

    private long combineCycleRaw(int cycle, long combined, int shade, int texel0, int texel1) {
        int a = cycle == 0 ? combA0 : combA1,
                b = cycle == 0 ? combB0 : combB1,
                c = cycle == 0 ? combC0 : combC1,
                d = cycle == 0 ? combD0 : combD1,
                aa = cycle == 0 ? combAa0 : combAa1,
                ab = cycle == 0 ? combAb0 : combAb1,
                ac = cycle == 0 ? combAc0 : combAc1,
                ad = cycle == 0 ? combAd0 : combAd1;
        int
                r =
                        combineEquation(
                                rgbSource(a, 0, 16, combined, shade, texel0, texel1),
                                rgbSource(b, 1, 16, combined, shade, texel0, texel1),
                                rgbSource(c, 2, 16, combined, shade, texel0, texel1),
                                rgbSource(d, 3, 16, combined, shade, texel0, texel1)),
                g =
                        combineEquation(
                                rgbSource(a, 0, 8, combined, shade, texel0, texel1),
                                rgbSource(b, 1, 8, combined, shade, texel0, texel1),
                                rgbSource(c, 2, 8, combined, shade, texel0, texel1),
                                rgbSource(d, 3, 8, combined, shade, texel0, texel1)),
                bl =
                        combineEquation(
                                rgbSource(a, 0, 0, combined, shade, texel0, texel1),
                                rgbSource(b, 1, 0, combined, shade, texel0, texel1),
                                rgbSource(c, 2, 0, combined, shade, texel0, texel1),
                                rgbSource(d, 3, 0, combined, shade, texel0, texel1)),
                al =
                        combineEquation(
                                alphaSource(aa, false, combined, shade, texel0, texel1),
                                alphaSource(ab, false, combined, shade, texel0, texel1),
                                alphaSource(ac, true, combined, shade, texel0, texel1),
                                alphaSource(ad, false, combined, shade, texel0, texel1));
        return packRawCombined(al, r, g, bl);
    }

    static int combineEquation(int a, int b, int c, int d) {
        return ((specialExpand(a) - specialExpand(b)) * signExtend9(c) + 0x80 >> 8)
                + specialExpand(d);
    }

    private static int specialExpand(int value) {
        return signExtend9(value - 0x80) + 0x80;
    }

    private static int signExtend9(int value) {
        return value << 23 >> 23;
    }

    static int clampCombiner(int value) {
        return clamp8(signExtend9(value - 0x80) + 0x80);
    }

    private static long packRawCombined(int a, int r, int g, int b) {
        return ((long) (a & 0xffff) << 48)
                | ((long) (r & 0xffff) << 32)
                | ((long) (g & 0xffff) << 16)
                | (b & 0xffffL);
    }

    private static int rawCombined(long combined, int shift) {
        int packedShift = shift == 16 ? 32 : shift == 8 ? 16 : 0;
        return (short) (combined >>> packedShift);
    }

    private static int rawCombinedAlpha(long combined) {
        return (short) (combined >>> 48);
    }

    private static int packClampedCombined(long combined) {
        return (clampCombiner(rawCombinedAlpha(combined)) << 24)
                | (clampCombiner(rawCombined(combined, 16)) << 16)
                | (clampCombiner(rawCombined(combined, 8)) << 8)
                | clampCombiner(rawCombined(combined, 0));
    }

    private int rgbSource(
            int code, int kind, int shift, long combined, int shade, int texel0, int texel1) {
        if (kind == 3) {
            switch (code & 7) {
                case 0:
                    return rawCombined(combined, shift);
                case 1:
                    return texel0 >>> shift & 255;
                case 2:
                    return texel1 >>> shift & 255;
                case 3:
                    return primColor >>> shift & 255;
                case 4:
                    return shade >>> shift & 255;
                case 5:
                    return envColor >>> shift & 255;
                case 6:
                    return 0x100;
                default:
                    return 0;
            }
        }
        if (kind == 2) {
            switch (code & 31) {
                case 6:
                    return 0;
                case 7:
                    return rawCombinedAlpha(combined);
                case 8:
                    return texel0 >>> 24;
                case 9:
                    return texel1 >>> 24;
                case 10:
                    return primColor >>> 24;
                case 11:
                    return shade >>> 24;
                case 12:
                    return envColor >>> 24;
                case 13:
                    return 0;
                case 14:
                    return primLodFrac;
                case 15:
                    return convertK5;
                case 16:
                    return 0;
            }
        }
        if (kind == 1 && code == 7) return convertK4;
        switch (code & 31) {
            case 0:
                return rawCombined(combined, shift);
            case 1:
                return texel0 >>> shift & 255;
            case 2:
                return texel1 >>> shift & 255;
            case 3:
                return primColor >>> shift & 255;
            case 4:
                return shade >>> shift & 255;
            case 5:
                return envColor >>> shift & 255;
            case 6:
                return kind == 0 ? 0x100 : 0;
            case 7:
                return kind == 0 ? 0 : convertK4;
            default:
                return 0;
        }
    }

    private int alphaSource(
            int code, boolean multiply, long combined, int shade, int texel0, int texel1) {
        if (multiply) {
            switch (code & 7) {
                case 0:
                    return 0;
                case 1:
                    return texel0 >>> 24;
                case 2:
                    return texel1 >>> 24;
                case 3:
                    return primColor >>> 24;
                case 4:
                    return shade >>> 24;
                case 5:
                    return envColor >>> 24;
                case 6:
                    return primLodFrac;
                default:
                    return 0;
            }
        }
        switch (code & 7) {
            case 0:
                return rawCombinedAlpha(combined);
            case 1:
                return texel0 >>> 24;
            case 2:
                return texel1 >>> 24;
            case 3:
                return primColor >>> 24;
            case 4:
                return shade >>> 24;
            case 5:
                return envColor >>> 24;
            case 6:
                return 0x100;
            default:
                return 0;
        }
    }

    private static int sign14(int x) {
        x &= 0x3fff;
        return (x & 0x2000) != 0 ? x | ~0x3fff : x;
    }

    private static int signN(int x, int bits) {
        int shift = 32 - bits;
        return x << shift >> shift;
    }

    private static int[] parseTracePixel() {
        String value = System.getProperty("jemu.n64.rdpTracePixel");
        if (value == null) return null;
        int comma = value.indexOf(',');
        if (comma <= 0 || comma == value.length() - 1) return null;
        try {
            return new int[] {
                Integer.parseInt(value.substring(0, comma).trim()),
                Integer.parseInt(value.substring(comma + 1).trim())
            };
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private int clipX(int x) {
        return Math.max(scissorX0, Math.min(scissorX1, Math.max(0, Math.min(1024, x))));
    }

    private int clipY(int y) {
        return Math.max(scissorY0, Math.min(scissorY1, Math.max(0, Math.min(1024, y))));
    }

    private boolean writeColor(int x, int y, int c) {
        return writeColor(x, y, c, 255);
    }
    /**
     * Diagnostic coverage write which deliberately bypasses alpha, blending and framebuffer
     * coverage.
     */
    private boolean debugWriteFlat(int x, int y) {
        if (x < 0 || x >= colorWidth || y < 0 || y >= 1024) return false;
        int pixel = y * colorWidth + x;
        if (colorSize == 3) {
            int a = (colorAddress + pixel * 4) & 0x1fffffff;
            if (a >= 0 && a + 3 < rdram.length) {
                boardRam.transfer(-4);
                rdram[a] = rdram[a + 1] = rdram[a + 2] = rdram[a + 3] = (byte) 0xff;
            } else memory.write32(a, 0xffffffff);
        } else if (colorSize == 2) framebuffer16(colorAddress + pixel * 2, 0xffff, 3);
        else if (colorSize == 1) writeNativeByte(colorAddress + pixel, 0xff);
        else {
            int a = colorAddress + (pixel >>> 1),
                    old = readNativeByte(a),
                    shift = (1 - (pixel & 1)) * 4;
            writeNativeByte(a, old | (15 << shift));
        }
        return true;
    }

    private boolean writeColor(int x, int y, int c, int shadeAlpha) {
        return writeColor(x, y, c, shadeAlpha, 8);
    }

    private boolean writeColor(int x, int y, int c, int shadeAlpha, int coverage) {
        if (x < 0 || x >= colorWidth || y < 0 || y >= 1024) return false;
        int pixel = y * colorWidth + x,
                address =
                        (colorAddress
                                        + (colorSize == 3
                                                ? pixel * 4
                                                : colorSize == 2
                                                        ? pixel * 2
                                                        : colorSize == 1 ? pixel : pixel >>> 1))
                                & 0x1fffffff;
        if (cycleType != 3) {
            int alpha = c >>> 24;
            if ((otherModesLow & 0x1000) != 0) {
                int temp = (alpha * coverage + 4) >> 3;
                coverage = (temp >> 5) & 15;
                if (coverage == 0) return false;
                if ((otherModesLow & 0x2000) != 0) {
                    alpha = Math.min(255, temp);
                    c = (c & 0x00ffffff) | (alpha << 24);
                }
            } else if ((otherModesLow & 0x2000) != 0) {
                alpha = Math.min(255, coverage << 5);
                c = (c & 0x00ffffff) | (alpha << 24);
            }
            if ((otherModesLow & 1) != 0) {
                int threshold =
                        (otherModesLow & 2) != 0
                                ? (((x & 3) * 5 + (y & 3) * 3) & 15) * 17
                                : blendColor >>> 24;
                if (alpha < threshold) return false;
            }
            if ((otherModesLow & 0x4000) != 0) c = blend(c, readColor(address), shadeAlpha);
        }
        int memoryCoverage = (otherModesLow & 0x40) != 0 ? readCoverage(x, y) : 7, storedCoverage;
        switch ((otherModesLow >>> 8) & 3) {
            case 0:
                storedCoverage =
                        (otherModesLow & 0x4000) != 0
                                ? Math.min(7, memoryCoverage + coverage)
                                : (coverage - 1) & 7;
                break;
            case 1:
                storedCoverage = (memoryCoverage + coverage) & 7;
                break;
            case 2:
                storedCoverage = 7;
                break;
            default:
                storedCoverage = memoryCoverage;
                break;
        }
        if (colorSize == 3) {
            int rgba =
                    cycleType < 2
                            ? ((c & 0x00ffffff) << 8) | (storedCoverage << 5)
                            : (c << 8) | (c >>> 24);
            if (address >= 0 && address + 3 < rdram.length) {
                boardRam.transfer(-4);
                rdram[address] = (byte) (rgba >>> 24);
                rdram[address + 1] = (byte) (rgba >>> 16);
                rdram[address + 2] = (byte) (rgba >>> 8);
                rdram[address + 3] = (byte) rgba;
            } else memory.write32(address, rgba);
        } else if (colorSize == 2) {
            int value = toRGBA16(c);
            if (cycleType < 2) value = (value & 0xfffe) | (storedCoverage >>> 2);
            framebuffer16(address, value, cycleType < 2 ? storedCoverage & 3 : (value & 1) * 3);
        } else {
            int intensity =
                    (((c >>> 16) & 255) * 77 + ((c >>> 8) & 255) * 150 + (c & 255) * 29) >> 8;
            if (colorSize == 1) writeNativeByte(address, intensity);
            else {
                int old = readNativeByte(address), shift = (1 - (pixel & 1)) * 4;
                writeNativeByte(address, (old & ~(15 << shift)) | ((intensity >>> 4) << shift));
            }
        }
        return true;
    }

    private int readColor(int address) {
        boolean imageRead = (otherModesLow & 0x40) != 0;
        if (colorSize == 3) {
            int a = address & 0x1fffffff,
                    rgba = a >= 0 && a + 3 < rdram.length ? ram32(a) : memory.read32(address),
                    alpha = imageRead ? rgba & 0xe0 : 0xe0;
            return (alpha << 24) | (rgba >>> 8 & 0x00ffffff);
        }
        if (colorSize == 2) {
            int word = framebuffer16(address),
                    rgb = rgba16(word) & 0x00ffffff,
                    coverage = ((word & 1) << 2) | hiddenBits(address),
                    alpha = imageRead ? coverage << 5 : 0xe0;
            return (alpha << 24) | rgb;
        }
        int value = readNativeByte(address);
        return 0xe0000000 | (value << 16) | (value << 8) | value;
    }

    private int blend(int pixel, int memoryColor, int shadeAlpha) {
        int blended = blendCycle(0, pixel, pixel, memoryColor, shadeAlpha);
        if (cycleType == 1) blended = blendCycle(1, pixel, blended, memoryColor, shadeAlpha);
        return blended;
    }

    private int blendCycle(int cycle, int pixel, int blended, int memoryColor, int shadeAlpha) {
        int m1a = cycle == 0 ? blendM1A0 : blendM1A1,
                m1b = cycle == 0 ? blendM1B0 : blendM1B1,
                m2a = cycle == 0 ? blendM2A0 : blendM2A1,
                m2b = cycle == 0 ? blendM2B0 : blendM2B1;
        int c1 = blendRGB(m1a, cycle, pixel, blended, memoryColor),
                c2 = blendRGB(m2a, cycle, pixel, blended, memoryColor),
                f1 = blendFactor(m1b, false, pixel, memoryColor, shadeAlpha) >> 3,
                f2 = (blendFactor(m2b, true, pixel, memoryColor, shadeAlpha) >> 3) + 1;
        int r = clamp8((((c1 >>> 16) & 255) * f1 + ((c2 >>> 16) & 255) * f2) >> 5),
                g = clamp8((((c1 >>> 8) & 255) * f1 + ((c2 >>> 8) & 255) * f2) >> 5),
                b = clamp8(((c1 & 255) * f1 + (c2 & 255) * f2) >> 5);
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    private int blendRGB(int select, int cycle, int pixel, int blended, int memoryColor) {
        switch (select) {
            case 0:
                return cycle == 0 ? pixel : blended;
            case 1:
                return memoryColor;
            case 2:
                return blendColor;
            default:
                return fogColor;
        }
    }

    private int blendFactor(
            int select, boolean second, int pixel, int memoryColor, int shadeAlpha) {
        if (!second) {
            switch (select) {
                case 0:
                    return pixel >>> 24;
                case 1:
                    return fogColor >>> 24;
                case 2:
                    return shadeAlpha;
                default:
                    return 0;
            }
        }
        switch (select) {
            case 0:
                return 255 - (pixel >>> 24);
            case 1:
                return memoryColor >>> 24;
            case 2:
                return 255;
            default:
                return 0;
        }
    }

    private static int rgba16(int p) {
        return RGBA16[p & 65535];
    }

    private static int rgbaToArgb(int rgba) {
        return (rgba >>> 8) | ((rgba & 255) << 24);
    }

    private static int toRGBA16(int c) {
        return (((c >>> 19) & 31) << 11)
                | (((c >>> 11) & 31) << 6)
                | (((c >>> 3) & 31) << 1)
                | ((c >>> 31) & 1);
    }
}
