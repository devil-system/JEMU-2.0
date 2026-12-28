/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Yamaha V9918 / V9938 / V9958 Unified Video Display Processor Core.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

import java.awt.Dimension;
import java.util.Arrays;
import jemu.core.device.Device;
import jemu.ui.Display;

/**
 * Yamaha V9918 / V9938 / V9958 Unified Video Display Processor Core.
 *
 * <p>Full architectural alignment with WebMSX (VDP.js, ColorCache.js): - Unified mode metadata
 * architecture (ModeData) - Complete palette and color caches (9-bit GRB, 8-bit GRB, 17-bit
 * YJK/YAE) - Hardware scrolling (R#23 vertical, R#25/26/27 horizontal char/pixel/2-page scroll) -
 * Display adjustment (R#18: -7 + (val ^ 7)) - VRAM interleaving for G6, G7, YJK, YAE - Sprite
 * engine with CC, IC, early clock, priority, and collision detection - Exact scanline & hClock line
 * timing with interrupt flags (VR, HR, F, FH, IE0, IE1)
 */
public class VDP extends Device implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public static final int TYPE_V9918 = 0;
    public static final int TYPE_V9938 = 1;
    public static final int TYPE_V9958 = 2;

    public static final int DISPLAY_WIDTH = 256;
    public static final int DISPLAY_HEIGHT = 212;
    public static final int BORDER_X = 16;
    public static final int BORDER_Y = 16;
    public static final int TOTAL_WIDTH = DISPLAY_WIDTH + BORDER_X * 2;
    public static final int TOTAL_HEIGHT = DISPLAY_HEIGHT + BORDER_Y * 2;
    public static final Dimension DISPLAY_SIZE = new Dimension(TOTAL_WIDTH, TOTAL_HEIGHT);

    public static final int CLOCKS_PER_LINE = 342;
    public static final int LINES_NTSC = 262;
    public static final int LINES_PAL = 313;

    public static final int MODE_TEXT1 = 0;
    public static final int MODE_GRAPHIC1 = 1;
    public static final int MODE_GRAPHIC2 = 2;
    public static final int MODE_MULTICOLOR = 3;
    public static final int MODE_GRAPHIC3 = 4;
    public static final int MODE_GRAPHIC4 = 5;
    public static final int MODE_GRAPHIC5 = 6;
    public static final int MODE_GRAPHIC6 = 7;
    public static final int MODE_GRAPHIC7 = 8;
    public static final int MODE_TEXT2 = 13;
    public static final int MAXSCREEN = 12;

    public static final int[] DEFAULT_PALETTE = {
        0xFF000000, 0xFF000000, 0xFF20C020, 0xFF60E060,
        0xFF2020E0, 0xFF4060E0, 0xFFA02020, 0xFF40C0E0,
        0xFFE02020, 0xFFE06060, 0xFFC0C020, 0xFFC0C080,
        0xFF208020, 0xFFC040A0, 0xFFA0A0A0, 0xFFE0E0E0
    };

    protected static final int[] COLOR_3_TO_8 = {0, 36, 73, 109, 146, 182, 219, 255};
    protected static final int[] COLOR_2_TO_8 = {0, 73, 146, 255};
    protected static final int[] COLOR_5_TO_8 = {
        0, 8, 16, 24, 32, 41, 49, 57, 65, 74, 82, 90, 98, 106, 115, 123,
        131, 139, 148, 156, 164, 172, 180, 189, 197, 205, 213, 222, 230, 238, 246, 255
    };

    protected static final int[] SPRITE_PALETTE_G7 = {
        0xFF000000, 0xFF000049, 0xFF6D0000, 0xFF6D0049,
        0xFF006D00, 0xFF006D49, 0xFF6D6D00, 0xFF6D6D49,
        0xFFFF9249, 0xFF0000FF, 0xFFFF0000, 0xFFFF00FF,
        0xFF00FF00, 0xFF00FFFF, 0xFFFFFF00, 0xFFFFFFFF
    };

    protected static final int[][] ADDR_MASKS = {
        {0x7F, 0x00, 0x3F, 0x00, 0x00, 0x00, 0x00, 0x00},
        {0x7F, 0x7F, 0x3F, 0x7F, 0x3F, 0x00, 0x00, 0x00},
        {0x7F, 0x7F, 0x3F, 0x7F, 0x3F, 0x7F, 0x03, 0x00},
        {0x7F, 0x00, 0x3F, 0x7F, 0x3F, 0x00, 0x00, 0x00},
        {0x7F, 0x7F, 0x3F, 0x7F, 0x3F, 0x7F, 0x03, 0x00},
        {0x60, 0x00, 0x00, 0x7F, 0x3F, 0x00, 0x00, 0x00},
        {0x60, 0x00, 0x00, 0x7F, 0x3F, 0x00, 0x00, 0x00},
        {0x20, 0x00, 0x00, 0x7F, 0x3F, 0x00, 0x00, 0x00},
        {0x20, 0x00, 0x00, 0x7F, 0x3F, 0x00, 0x00, 0x00},
        {0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00},
        {0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00},
        {0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00},
        {0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00},
        {0x7C, 0x70, 0x3F, 0x00, 0x00, 0x00, 0x00, 0x00}
    };

    public static final class ModeData {
        public final String name;
        public final boolean isV9938;
        public final int layTBase;
        public final int colorTBase;
        public final int patTBase;
        public final int sprAttrTBase;
        public final int width;
        public final int layLineBytes;
        public final int evenPageMask;
        public final int blinkPageMask;
        public final int ppb;
        public final int spriteMode;
        public final boolean tiled;
        public final boolean vramInter;
        public final boolean bdPaletted;
        public final int textCols;

        public ModeData(
                String name,
                boolean isV9938,
                int layTBase,
                int colorTBase,
                int patTBase,
                int sprAttrTBase,
                int width,
                int layLineBytes,
                int evenPageMask,
                int blinkPageMask,
                int ppb,
                int spriteMode,
                boolean tiled,
                boolean vramInter,
                boolean bdPaletted,
                int textCols) {
            this.name = name;
            this.isV9938 = isV9938;
            this.layTBase = layTBase;
            this.colorTBase = colorTBase;
            this.patTBase = patTBase;
            this.sprAttrTBase = sprAttrTBase;
            this.width = width;
            this.layLineBytes = layLineBytes;
            this.evenPageMask = evenPageMask;
            this.blinkPageMask = blinkPageMask;
            this.ppb = ppb;
            this.spriteMode = spriteMode;
            this.tiled = tiled;
            this.vramInter = vramInter;
            this.bdPaletted = bdPaletted;
            this.textCols = textCols;
        }
    }

    protected static final ModeData MODE_NUL =
            new ModeData("NUL", true, 0, 0, 0, 0, 256, 0, ~0, ~0, 0, 0, false, false, true, 0);
    protected static final ModeData[] MODES = new ModeData[0x24];

    static {
        Arrays.fill(MODES, MODE_NUL);
        MODES[0x10] =
                new ModeData(
                        "T1",
                        false,
                        -1 << 10,
                        0,
                        -1 << 11,
                        0,
                        256,
                        0,
                        ~(1 << 15),
                        ~0,
                        0,
                        0,
                        false,
                        false,
                        true,
                        40);
        MODES[0x12] =
                new ModeData(
                        "T2",
                        true,
                        -1 << 12,
                        -1 << 9,
                        -1 << 11,
                        0,
                        512,
                        0,
                        ~(1 << 15),
                        ~0,
                        0,
                        0,
                        false,
                        false,
                        true,
                        80);
        MODES[0x08] =
                new ModeData(
                        "MC",
                        false,
                        -1 << 10,
                        0,
                        -1 << 11,
                        -1 << 7,
                        256,
                        0,
                        ~(1 << 15),
                        ~0,
                        0,
                        1,
                        false,
                        false,
                        true,
                        0);
        MODES[0x00] =
                new ModeData(
                        "G1",
                        false,
                        -1 << 10,
                        -1 << 6,
                        -1 << 11,
                        -1 << 7,
                        256,
                        0,
                        ~(1 << 15),
                        ~0,
                        0,
                        1,
                        false,
                        false,
                        true,
                        32);
        MODES[0x01] =
                new ModeData(
                        "G2",
                        false,
                        -1 << 10,
                        -1 << 13,
                        -1 << 13,
                        -1 << 7,
                        256,
                        0,
                        ~(1 << 15),
                        ~0,
                        0,
                        1,
                        false,
                        false,
                        true,
                        0);
        MODES[0x02] =
                new ModeData(
                        "G3",
                        true,
                        -1 << 10,
                        -1 << 13,
                        -1 << 13,
                        -1 << 10,
                        256,
                        0,
                        ~(1 << 15),
                        ~(1 << 15),
                        0,
                        2,
                        false,
                        false,
                        true,
                        0);
        MODES[0x03] =
                new ModeData(
                        "G4",
                        true,
                        -1 << 15,
                        0,
                        0,
                        -1 << 10,
                        256,
                        128,
                        ~(1 << 15),
                        ~(1 << 15),
                        2,
                        2,
                        false,
                        false,
                        true,
                        0);
        MODES[0x04] =
                new ModeData(
                        "G5",
                        true,
                        -1 << 15,
                        0,
                        0,
                        -1 << 10,
                        512,
                        128,
                        ~(1 << 15),
                        ~(1 << 15),
                        4,
                        2,
                        true,
                        false,
                        true,
                        0);
        MODES[0x05] =
                new ModeData(
                        "G6",
                        true,
                        -1 << 16,
                        0,
                        0,
                        -1 << 10,
                        512,
                        256,
                        ~(1 << 16),
                        ~(1 << 16),
                        2,
                        2,
                        false,
                        true,
                        true,
                        0);
        MODES[0x07] =
                new ModeData(
                        "G7",
                        true,
                        -1 << 16,
                        0,
                        0,
                        -1 << 10,
                        256,
                        256,
                        ~(1 << 16),
                        ~(1 << 16),
                        1,
                        2,
                        false,
                        true,
                        false,
                        0);
        MODES[0x21] =
                new ModeData(
                        "YJK",
                        true,
                        -1 << 16,
                        0,
                        0,
                        -1 << 10,
                        256,
                        256,
                        ~(1 << 16),
                        ~(1 << 16),
                        1,
                        2,
                        false,
                        true,
                        true,
                        0);
        MODES[0x23] =
                new ModeData(
                        "YAE",
                        true,
                        -1 << 16,
                        0,
                        0,
                        -1 << 10,
                        256,
                        256,
                        ~(1 << 16),
                        ~(1 << 16),
                        1,
                        2,
                        false,
                        true,
                        true,
                        0);
    }

    protected static final int[] colors9bitValues = new int[512];
    protected static final int[] colors8bitValues = new int[256];
    protected static final int[] colorsYJKValues = new int[131072];

    static {
        for (int c = 0; c < 512; c++) {
            int b = COLOR_3_TO_8[c & 7];
            int g = COLOR_3_TO_8[(c >> 6) & 7];
            int r = COLOR_3_TO_8[(c >> 3) & 7];
            colors9bitValues[c] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        for (int c = 0; c < 256; c++) {
            int b = COLOR_2_TO_8[c & 3];
            int g = COLOR_3_TO_8[(c >> 5) & 7];
            int r = COLOR_3_TO_8[(c >> 2) & 7];
            colors8bitValues[c] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        for (int c = 0; c < 131072; c++) {
            int y = c >> 12;
            int j = signed6((c >> 6) & 0x3F);
            int k = signed6(c & 0x3F);
            int r = clamp5(y + j);
            int g = clamp5(y + k);
            int b = clamp5((y * 5 - (j << 1) - k) >> 2);
            colorsYJKValues[c] =
                    0xFF000000 | (COLOR_5_TO_8[r] << 16) | (COLOR_5_TO_8[g] << 8) | COLOR_5_TO_8[b];
        }
    }

    protected static int signed6(int x) {
        return x > 31 ? x - 64 : x;
    }

    protected static int clamp5(int x) {
        return x <= 0 ? 0 : x >= 31 ? 31 : x;
    }

    protected static final int layoutTableAddressMaskBase = ~(-1 << 10);
    protected static final int colorTableAddressMaskBase = ~(-1 << 6);
    protected static final int patternTableAddressMaskBase = ~(-1 << 11);

    protected final int vdpType;
    protected final MSX2 msx;
    public final VDPCommandProcessor cmdEngine;

    public byte[] vram;
    public int[] regs = new int[64];
    public int[] status = new int[16];
    public int[] palette = new int[16];
    public int[] paletteRegister = new int[16];
    public int[] colorPaletteReal = new int[16];
    public int[] colorPaletteSolid = new int[16];
    public int[] colorPalette = new int[16];

    public ModeData modeData = MODES[0];
    public int modeBits = 0;
    public int scrMode = MODE_TEXT1;

    public int layoutTableAddress;
    public int layoutTableAddressMask;
    public int layoutTableAddressMaskSetValue;
    public int colorTableAddress;
    public int colorTableAddressMask;
    public int patternTableAddress;
    public int patternTableAddressMask;
    public int spriteAttrTableAddress;
    public int spritePatternTableAddress;

    public int chrTabAddr, chrTabMask;
    public int chrGenAddr, chrGenMask;
    public int colTabAddr, colTabMask;
    public int sprTabAddr, sprTabMask;
    public int sprGenAddr;

    public int vramPages;
    public int vPageOffset, vAddr;
    public int vdpData;
    public boolean vKey, pKey;
    public int aLatch, pLatch;
    public int hClock, scanLine;
    public int frameActiveStart;
    public long vdpMasterCycles;
    public boolean blank;
    public boolean scanLines212, palVideo = true;
    public boolean defaultPAL = true;
    public boolean ie0Enable, ie1Enable;
    public boolean verticalRetrace;
    public boolean evenOdd;
    public int vScroll;
    public int horizontalAdjust, verticalAdjust;
    public int leftScrollChars, leftScrollCharsInPage;
    public boolean leftScroll2Pages, leftMask;
    public int rightScrollPixels;
    public boolean modeYJK, modeYAE;
    public boolean color0Solid, spritesOff;
    public boolean spriteSize16, spriteMag;
    public int backdrop;
    public int backdropColor;
    public int backdropTileOdd;
    public int backdropTileEven;
    protected final int[] line512 = new int[TOTAL_WIDTH * 2];
    public int fgColor = 15, bgColor = 1;
    public boolean blinkState, blinkEvenPage, blinkPerLine;
    public int blinkCount, blinkOnTime, blinkOffTime;

    public int[] spritesLinePriorities = new int[256];
    public int[] spritesLineColors = new int[256];
    protected static final int SPRITE_MAX_PRIORITY = 999999;
    public int spritesGlobalPriority = SPRITE_MAX_PRIORITY;
    public boolean spritesCollided;
    public int spritesInvalid = -1;

    public int[] localPixels;
    public int[] pixels;
    public boolean rendering = true;
    public boolean vramInterleaving = false;
    protected int renderLineStart, renderLineEnd;

    public VDP(MSX2 msx) {
        this(msx, TYPE_V9938);
    }

    public VDP(MSX2 msx, int type) {
        super("Yamaha VDP");
        this.msx = msx;
        this.vdpType = type;
        initVRAM(128 * 1024);
        this.cmdEngine = new VDPCommandProcessor(this);
        localPixels = new int[TOTAL_WIDTH * TOTAL_HEIGHT];
        pixels = localPixels;
        initColorPalette();
        reset();
    }

    protected void initVRAM(int size) {
        vram = new byte[size];
        vramPages = size / 0x4000;
        if (vramPages < 1) vramPages = 1;
    }

    protected void initColorPalette() {
        System.arraycopy(DEFAULT_PALETTE, 0, palette, 0, 16);
        for (int i = 0; i < 16; i++) {
            paletteRegister[i] = 0;
            colorPaletteReal[i] = palette[i];
            colorPaletteSolid[i] = palette[i];
            colorPalette[i] = palette[i];
        }
        updateBackdropColor();
    }

    public void setDisplay(Display d) {
        if (d != null) {
            pixels = d.getPixels();
            if (pixels == null || pixels.length < TOTAL_WIDTH * TOTAL_HEIGHT) {
                pixels = localPixels;
            }
        }
    }

    public int[] getPixels() {
        return pixels != null ? pixels : localPixels;
    }

    public boolean isV9958() {
        return vdpType == TYPE_V9958;
    }

    public boolean isV9938() {
        return vdpType == TYPE_V9938 || vdpType == TYPE_V9958;
    }

    public boolean isV9918() {
        return vdpType == TYPE_V9918;
    }

    public void reset() {
        Arrays.fill(regs, 0);
        Arrays.fill(status, 0);
        status[1] = isV9958() ? 0x04 : 0x00;
        status[2] = 0x20;

        vAddr = 0;
        vPageOffset = 0;
        vdpData = 0;
        vKey = true;
        pKey = true;
        aLatch = 0;
        pLatch = 0;
        hClock = 0;
        scanLine = 0;
        vdpMasterCycles = 0;
        blank = false;
        scanLines212 = false;
        palVideo = defaultPAL;
        regs[9] = (byte) (defaultPAL ? 0x02 : 0x00);
        ie0Enable = false;
        ie1Enable = false;
        verticalRetrace = false;
        evenOdd = false;
        vScroll = 0;
        horizontalAdjust = 0;
        verticalAdjust = 0;
        leftScrollChars = 0;
        leftScrollCharsInPage = 0;
        leftScroll2Pages = false;
        leftMask = false;
        rightScrollPixels = 0;
        modeYJK = false;
        modeYAE = false;
        color0Solid = false;
        spritesOff = false;
        spriteSize16 = false;
        spriteMag = false;
        blinkState = false;
        blinkEvenPage = false;
        blinkPerLine = false;
        blinkCount = 0;
        blinkOnTime = 0;
        blinkOffTime = 0;
        vramInterleaving = false;
        frameActiveStart = getActiveStartLine();

        initColorPalette();
        updateMode(true);
        cmdEngine.reset();

        if (pixels != null) {
            Arrays.fill(pixels, 0, Math.min(pixels.length, TOTAL_WIDTH * TOTAL_HEIGHT), backdrop);
        }
    }

    public int readVRAM() {
        boardRegisters.transfer(1);
        vKey = true;
        int res = vdpData;
        int addr = (vPageOffset + vAddr) & (vram.length - 1);
        vdpData = vram[addr] & 0xFF;
        vAddr = (vAddr + 1) & 0x3FFF;
        if (vAddr == 0 && modeData.isV9938) {
            regs[14] = (regs[14] + 1) & (vramPages - 1);
            vPageOffset = regs[14] << 14;
        }
        return res;
    }

    public void writeVRAM(int value) {
        boardRegisters.transfer(-1);
        vKey = true;
        value &= 0xFF;
        int addr = (vPageOffset + vAddr) & (vram.length - 1);
        vram[addr] = (byte) value;
        vdpData = value;
        vAddr = (vAddr + 1) & 0x3FFF;
        if (vAddr == 0 && modeData.isV9938) {
            regs[14] = (regs[14] + 1) & (vramPages - 1);
            vPageOffset = regs[14] << 14;
        }
    }

    public int readStatus() {
        boardRegisters.transfer(1);
        int reg = regs[15] & 0x0F;
        int result = status[reg];
        switch (reg) {
            case 0:
                result = getStatus0();
                break;
            case 1:
                result = status[1] | (verticalRetrace ? 0 : 0);
                if (ie1Enable && (status[1] & 1) != 0) {
                    status[1] &= 0xFE;
                    if (msx != null) msx.clearIRQ(MSX2.INT_IE1);
                }
                break;
            case 2:
                cmdEngine.updateStatus();
                int hr = (hClock < 65 || hClock >= 320) ? 0x20 : 0;
                int vr = verticalRetrace ? 0x40 : 0;
                int eo = evenOdd ? 0x02 : 0;
                result = (status[2] & ~0x62) | hr | vr | eo;
                break;
            case 5:
                status[3] = status[4] = status[5] = status[6] = 0;
                break;
            case 7:
                result = cmdEngine.readData();
                regs[44] = result;
                break;
        }
        vKey = true;
        return result;
    }

    protected int getStatus0() {
        int res = status[0] & 0x1F;
        if ((status[0] & 0x80) != 0) {
            res |= 0x80;
            status[0] &= 0x7F;
            if (msx != null) msx.clearIRQ(MSX2.INT_IE0);
        }
        if (spritesCollided || (status[0] & 0x20) != 0) {
            res |= 0x20;
            status[0] &= ~0x20;
            spritesCollided = false;
        }
        if (spritesInvalid >= 0) {
            res |= 0x40 | (spritesInvalid & 0x1F);
            spritesInvalid = -1;
        }
        return res;
    }

    public void writeControl(int value) {
        boardRegisters.transfer(-1);
        value &= 0xFF;
        if (vKey) {
            aLatch = value;
            vKey = false;
        } else {
            vKey = true;
            if ((value & 0x80) != 0) {
                if ((value & 0x40) == 0) writeRegister(value & 0x3F, aLatch);
            } else {
                vAddr = ((value & 0x3F) << 8) | aLatch;
                vAddr &= 0x3FFF;
                if ((value & 0x40) == 0) {
                    vdpData = vram[(vPageOffset + vAddr) & (vram.length - 1)] & 0xFF;
                    vAddr = (vAddr + 1) & 0x3FFF;
                    if (vAddr == 0 && modeData.isV9938) {
                        regs[14] = (regs[14] + 1) & (vramPages - 1);
                        vPageOffset = regs[14] << 14;
                    }
                }
            }
        }
    }

    public void writePalette(int value) {
        boardRegisters.transfer(-1);
        value &= 0xFF;
        if (pKey) {
            pLatch = value;
            pKey = false;
        } else {
            pKey = true;
            int idx = regs[16] & 0x0F;
            paletteRegisterWrite(idx, (value << 8) | pLatch);
            regs[16] = (idx + 1) & 0x0F;
        }
    }

    public void paletteRegisterWrite(int reg, int val) {
        reg &= 0x0F;
        paletteRegister[reg] = val;
        int colorIdx = ((val & 0x700) >>> 2) | ((val & 0x70) >>> 1) | (val & 0x07);
        int colorVal = colors9bitValues[colorIdx];
        colorPaletteReal[reg] = colorVal;
        colorPaletteSolid[reg] = colorVal;
        colorPalette[reg] = (reg == 0 && !color0Solid) ? backdrop : colorVal;
        palette[reg] = colorVal;
        if (reg == backdropColor) updateBackdropColor();
    }

    public void writeIndirect(int value) {
        boardRegisters.transfer(-1);
        int reg = regs[17] & 0x3F;
        if (reg != 17) writeRegister(reg, value);
        if ((regs[17] & 0x80) == 0) {
            regs[17] = ((reg + 1) & 0x3F) | (regs[17] & 0x80);
        }
    }

    public void writeRegister(int reg, int value) {
        value &= 0xFF;
        int oldVal = regs[reg & 0x3F];
        regs[reg & 0x3F] = value;
        switch (reg) {
            case 0:
                ie1Enable = (value & 0x10) != 0;
                if (msx != null) {
                    if (!ie1Enable) msx.clearIRQ(MSX2.INT_IE1);
                    else if ((status[1] & 0x01) != 0) msx.setIRQ(MSX2.INT_IE1);
                }
                updateMode(false);
                break;
            case 1:
                ie0Enable = (value & 0x20) != 0;
                if (msx != null && (status[0] & 0x80) != 0) {
                    if (ie0Enable) msx.setIRQ(MSX2.INT_IE0);
                    else msx.clearIRQ(MSX2.INT_IE0);
                }
                blank = (value & 0x40) == 0;
                spriteSize16 = (value & 0x02) != 0;
                spriteMag = (value & 0x01) != 0;
                if ((value & 0x04) != (oldVal & 0x04)) updateBlinking();
                updateMode(false);
                break;
            case 2:
                updateLayoutTableAddress();
                break;
            case 3:
            case 10:
                int addC = (((regs[10] << 14) | (regs[3] << 6)) & 0x1FFFF);
                colorTableAddress = addC & modeData.colorTBase;
                colorTableAddressMask = addC | colorTableAddressMaskBase;
                colTabAddr = colorTableAddress;
                colTabMask = colorTableAddressMask;
                break;
            case 4:
                int addP = ((regs[4] << 11) & 0x1FFFF);
                patternTableAddress = addP & modeData.patTBase;
                patternTableAddressMask = addP | patternTableAddressMaskBase;
                chrGenAddr = patternTableAddress;
                chrGenMask = patternTableAddressMask;
                break;
            case 5:
            case 11:
                int addS = (((regs[11] << 15) | (regs[5] << 7)) & 0x1FFFF);
                spriteAttrTableAddress = addS & modeData.sprAttrTBase;
                sprTabAddr = spriteAttrTableAddress;
                sprTabMask = addS | 0x1807F;
                break;
            case 6:
                spritePatternTableAddress = (regs[6] << 11) & 0x1FFFF;
                sprGenAddr = spritePatternTableAddress;
                break;
            case 7:
                fgColor = (value >>> 4) & 0x0F;
                bgColor = value & 0x0F;
                updateBackdropColor();
                break;
            case 8:
                spritesOff = (value & 0x02) != 0;
                color0Solid = (value & 0x20) != 0;
                colorPalette[0] = color0Solid ? colorPaletteSolid[0] : backdrop;
                break;
            case 9:
                scanLines212 = (value & 0x80) != 0;
                palVideo = (value & 0x02) != 0;
                updateLayoutTableAddressMask();
                break;
            case 13:
                updateBlinking();
                break;
            case 14:
                regs[14] = value & (vramPages - 1);
                vPageOffset = regs[14] << 14;
                break;
            case 15:
                regs[15] = value & 0x0F;
                break;
            case 16:
                regs[16] = value & 0x0F;
                pKey = true;
                break;
            case 17:
                regs[17] = value & 0xBF;
                break;
            case 18:
                horizontalAdjust = -7 + ((value & 0x0F) ^ 0x07);
                verticalAdjust = -7 + (((value >>> 4) & 0x0F) ^ 0x07);
                break;
            case 19:
                break;
            case 23:
                vScroll = value;
                break;
            case 25:
                if (isV9958()) {
                    modeYJK = (value & 0x08) != 0;
                    modeYAE = (value & 0x10) != 0;
                    leftMask = (value & 0x02) != 0;
                    leftScroll2Pages = (value & 0x01) != 0;
                    updateMode(false);
                }
                break;
            case 26:
                if (isV9958()) {
                    leftScrollChars = value & 0x3F;
                    leftScrollCharsInPage = leftScrollChars & 31;
                }
                break;
            case 27:
                if (isV9958()) {
                    rightScrollPixels = value & 0x07;
                }
                break;
            case 44:
                cmdEngine.writeData(value);
                break;
            case 46:
                cmdEngine.executeCommand(value);
                break;
        }
    }

    public void updateMode(boolean forceRenderMetrics) {
        int mb = (regs[1] & 0x18) | ((regs[0] & (isV9918() ? 0x02 : 0x0E)) >>> 1);
        cmdEngine.setModeData();

        if (isV9958() && (regs[25] & 0x08) != 0 && (mb & 0x10) == 0) {
            mb = 0x20 | ((regs[25] & 0x18) >> 3);
        }
        modeBits = mb;
        modeData = MODES[mb >= 0 && mb < MODES.length ? mb : 0];

        switch (mb) {
            case 0x10:
                scrMode = MODE_TEXT1;
                break;
            case 0x12:
                scrMode = MODE_TEXT2;
                break;
            case 0x08:
                scrMode = MODE_MULTICOLOR;
                break;
            case 0x00:
                scrMode = MODE_GRAPHIC1;
                break;
            case 0x01:
                scrMode = MODE_GRAPHIC2;
                break;
            case 0x02:
                scrMode = MODE_GRAPHIC3;
                break;
            case 0x03:
                scrMode = MODE_GRAPHIC4;
                break;
            case 0x04:
                scrMode = MODE_GRAPHIC5;
                break;
            case 0x05:
                scrMode = MODE_GRAPHIC6;
                break;
            case 0x07:
                scrMode = MODE_GRAPHIC7;
                break;
            case 0x21:
                scrMode = MODE_GRAPHIC7;
                break;
            case 0x23:
                scrMode = MODE_GRAPHIC7;
                break;
            default:
                scrMode = MODE_GRAPHIC1;
                break;
        }

        updateLayoutTableAddress();

        int addC = (((regs[10] << 14) | (regs[3] << 6)) & 0x1FFFF);
        colorTableAddress = addC & modeData.colorTBase;
        colorTableAddressMask = addC | colorTableAddressMaskBase;
        colTabAddr = colorTableAddress;
        colTabMask = colorTableAddressMask;

        int addP = ((regs[4] << 11) & 0x1FFFF);
        patternTableAddress = addP & modeData.patTBase;
        patternTableAddressMask = addP | patternTableAddressMaskBase;
        chrGenAddr = patternTableAddress;
        chrGenMask = patternTableAddressMask;

        int addS = (((regs[11] << 15) | (regs[5] << 7)) & 0x1FFFF);
        spriteAttrTableAddress = addS & modeData.sprAttrTBase;
        sprTabAddr = spriteAttrTableAddress;
        sprTabMask = addS | 0x1807F;

        spritePatternTableAddress = (regs[6] << 11) & 0x1FFFF;
        sprGenAddr = spritePatternTableAddress;

        updateBackdropColor();
        updateVRAMInterleaving();
    }

    public int setScreen() {
        updateMode(false);
        return scrMode;
    }

    public void updateLayoutTableAddress() {
        int add =
                modeData.vramInter
                        ? (((regs[2] & 0x3F) << 11) | (1 << 10))
                        : ((regs[2] & 0x7F) << 10);
        layoutTableAddress = add & modeData.layTBase;
        layoutTableAddressMaskSetValue = add | layoutTableAddressMaskBase;
        chrTabAddr = layoutTableAddress;
        updateLayoutTableAddressMask();
    }

    public void updateLayoutTableAddressMask() {
        layoutTableAddressMask =
                layoutTableAddressMaskSetValue
                        & (blinkEvenPage || ((regs[9] & 0x04) != 0 && !evenOdd)
                                ? modeData.blinkPageMask
                                : ~0);
        chrTabMask = layoutTableAddressMask;
    }

    protected void updateBackdropColor() {
        backdropColor = regs[7] & (modeData.bdPaletted ? 0x0F : 0xFF);
        if (modeBits == 0x07 && !modeYJK) {
            backdrop = colors8bitValues[backdropColor];
            backdropTileOdd = backdropTileEven = backdrop;
        } else {
            backdrop = colorPaletteSolid[backdropColor & 0x0F];
            backdropTileOdd = colorPaletteSolid[(backdropColor >>> 2) & 3];
            backdropTileEven = colorPaletteSolid[backdropColor & 3];
        }
        colorPalette[0] = color0Solid ? colorPaletteSolid[0] : backdrop;
    }

    protected void updateVRAMInterleaving() {
        boolean required = modeData.vramInter;
        if (required && !vramInterleaving) vramEnterInterleaving();
        else if (!required && vramInterleaving) vramExitInterleaving();
    }

    protected void vramEnterInterleaving() {
        int half = vram.length >>> 1;
        byte[] first = Arrays.copyOfRange(vram, 0, half);
        int even = 0, odd = half;
        for (int i = 0; i < vram.length; i += 2) {
            vram[i] = first[even++];
            vram[i + 1] = vram[odd++];
        }
        vramInterleaving = true;
    }

    protected void vramExitInterleaving() {
        int half = vram.length >>> 1;
        byte[] second = Arrays.copyOfRange(vram, half, vram.length);
        int even = 0, odd = half;
        for (int i = 0; i < half; i += 2) {
            vram[even++] = vram[i];
            vram[odd++] = vram[i + 1];
        }
        for (int i = 0; i < half; i += 2) {
            vram[even++] = second[i];
            vram[odd++] = second[i + 1];
        }
        vramInterleaving = false;
    }

    protected void updateBlinking() {
        blinkPerLine = (regs[1] & 0x04) != 0;
        blinkOnTime = (regs[13] >>> 4) & 0x0F;
        blinkOffTime = regs[13] & 0x0F;
        if (blinkOnTime == 0 && blinkOffTime == 0) {
            blinkState = false;
            blinkEvenPage = false;
        }
        updateLayoutTableAddressMask();
    }

    protected boolean clockPageBlinking() {
        if (blinkOnTime == 0 && blinkOffTime == 0) return false;
        if (++blinkCount >= (blinkState ? blinkOnTime : blinkOffTime) * 10) {
            blinkCount = 0;
            blinkState = !blinkState;
            blinkEvenPage = blinkState;
            return true;
        }
        return false;
    }

    public int getRealLine() {
        return (scanLine - frameActiveStart + vScroll) & 255;
    }

    public int getCommandModeBits() {
        return (regs[1] & 0x18) | ((regs[0] & (isV9918() ? 0x02 : 0x0E)) >>> 1);
    }

    public int getModeBits() {
        return modeBits;
    }

    public int getScreenMode() {
        return scrMode;
    }

    public byte[] getVRAM() {
        return vram;
    }

    public int getVRAMSize() {
        return vram.length;
    }

    public int getRegister(int r) {
        return regs[r & 0x3F];
    }

    public long getVDPCycles() {
        return vdpMasterCycles;
    }

    public int[] getPalette() {
        return palette;
    }

    public int getBackdropColor() {
        return backdrop;
    }

    public Dimension getDisplaySize(boolean large) {
        return DISPLAY_SIZE;
    }

    public void setRendering(boolean v) {
        rendering = v;
    }

    public boolean isPAL() {
        return palVideo;
    }

    public void setPAL(boolean pal) {
        defaultPAL = pal;
        palVideo = pal;
        regs[9] = (byte) ((regs[9] & ~0x02) | (pal ? 0x02 : 0x00));
    }

    public int getActiveStartLine() {
        return (palVideo ? (scanLines212 ? 27 : 37) : (scanLines212 ? 15 : 25)) + verticalAdjust;
    }

    public int getHorizontalInterruptLine() {
        return (regs[19] - vScroll) & 0xFF;
    }

    public int getYJKColor(int pixelByte, int sharedLowBits) {
        int y = (pixelByte >>> 3) & 0x1F;
        int j = signed6((sharedLowBits >>> 6) & 0x3F);
        int k = signed6(sharedLowBits & 0x3F);
        int r = clamp5(y + j);
        int g = clamp5(y + k);
        int b = clamp5((5 * y - 2 * j - k) >> 2);
        return 0xFF000000 | (COLOR_5_TO_8[r] << 16) | (COLOR_5_TO_8[g] << 8) | COLOR_5_TO_8[b];
    }

    public int getBitmapBase(int y, int pageBit, int lineShift) {
        int base =
                ((regs[2] & (pageBit == 0x8000 ? 0x60 : 0x20)) << (pageBit == 0x8000 ? 10 : 11))
                        + (y << lineShift);
        if (blinkEvenPage || ((regs[9] & 0x04) != 0 && !evenOdd)) base &= ~pageBit;
        return base;
    }

    public int getScrolledBitmapByte(int base, int byteOffset, int bytesPerChar, int pageBit) {
        int leftChars = regs[26] & 0x3F;
        if (leftChars == 0 && (regs[25] & 0x01) == 0) {
            return vram[(base + byteOffset) & chrTabMask & (vram.length - 1)] & 0xFF;
        }
        int leftInPage = leftChars & 31;
        int outputChar = byteOffset / bytesPerChar;
        int inChar = byteOffset % bytesPerChar;
        int charsBeforeWrap = leftInPage == 0 ? 32 : 32 - leftInPage;
        boolean twoPages = (regs[25] & 0x01) != 0;
        int p0 = base & ~pageBit;
        int p1 = (base & ~pageBit) | pageBit;
        int initialBase, wrappedBase;
        if (twoPages) {
            if (leftChars < 32) {
                initialBase = p0;
                wrappedBase = p1;
            } else {
                initialBase = p1;
                wrappedBase = p0;
            }
        } else {
            initialBase = base;
            wrappedBase = base;
        }
        int addr;
        if (outputChar < charsBeforeWrap) {
            addr = initialBase + (leftInPage + outputChar) * bytesPerChar + inChar;
        } else {
            addr = wrappedBase + (outputChar - charsBeforeWrap) * bytesPerChar + inChar;
        }
        int mask = twoPages ? (chrTabMask | pageBit) : chrTabMask;
        return vram[addr & mask & (vram.length - 1)] & 0xFF;
    }

    public int getRightScrollPixels() {
        return isV9958() ? (regs[27] & 7) : 0;
    }

    public boolean isLeftMaskEnabled() {
        return isV9958() && (regs[25] & 0x02) != 0;
    }

    @Override
    public void cycle() {
        vdpMasterCycles += 4;
        if (hClock == 0 && blinkPerLine) clockPageBlinking();
        if (rendering && hClock == 195 && pixels != null) renderLine();

        if (hClock == 50) {
            if (!ie1Enable) status[1] &= 0xFE;
            int activeH = scanLines212 ? 212 : 192;
            if (scanLine == frameActiveStart - 1) {
                verticalRetrace = false;
            } else if (scanLine - frameActiveStart == activeH) {
                status[0] |= 0x80;
                verticalRetrace = true;
                if (ie0Enable && msx != null) msx.setIRQ(MSX2.INT_IE0);
            }
        }

        if (hClock == 320
                && ((scanLine - frameActiveStart) & 0xFF) == getHorizontalInterruptLine()) {
            status[1] |= 0x01;
            if (ie1Enable && msx != null) msx.setIRQ(MSX2.INT_IE1);
        }

        if (++hClock >= CLOCKS_PER_LINE) {
            hClock = 0;
            cmdEngine.execute();
            int maxLines = palVideo ? LINES_PAL : LINES_NTSC;
            if (++scanLine >= maxLines) {
                scanLine = 0;
                evenOdd = !evenOdd;
                if (!blinkPerLine) clockPageBlinking();
                status[0] = (status[0] & 0x60) | 0x1F;
                frameActiveStart = getActiveStartLine();
                if (msx != null) msx.vSync();
            }
        }
    }

    protected void renderLine() {
        if (pixels == null) return;
        int activeH = scanLines212 ? 212 : 192;
        int baseTopBorder = palVideo ? (scanLines212 ? 27 : 37) : (scanLines212 ? 15 : 25);
        int topBorder = baseTopBorder + verticalAdjust;
        int displayLine = scanLine - topBorder;
        int outY = scanLine - (baseTopBorder - BORDER_Y);
        if (outY < 0 || outY >= TOTAL_HEIGHT) return;
        int offset = outY * TOTAL_WIDTH;
        if (offset < 0 || offset + TOTAL_WIDTH > pixels.length) return;

        if (displayLine < 0 || displayLine >= activeH || blank) {
            renderBorderLine(offset);
            return;
        }

        renderLineStart = offset;
        renderLineEnd = offset + TOTAL_WIDTH;
        renderBorderLine(offset);

        Arrays.fill(spritesLinePriorities, SPRITE_MAX_PRIORITY);
        Arrays.fill(spritesLineColors, 0);

        switch (modeBits) {
            case 0x10:
                renderLineModeT1(displayLine, offset);
                break;
            case 0x12:
                renderLineModeT2(displayLine, offset);
                break;
            case 0x08:
                renderLineModeMC(displayLine, offset);
                break;
            case 0x00:
                renderLineModeG1(displayLine, offset);
                break;
            case 0x01:
                renderLineModeG2(displayLine, offset);
                break;
            case 0x02:
                renderLineModeG3(displayLine, offset);
                break;
            case 0x03:
                renderLineModeG4(displayLine, offset);
                break;
            case 0x04:
                renderLineModeG5(displayLine, offset);
                break;
            case 0x05:
                renderLineModeG6(displayLine, offset);
                break;
            case 0x07:
                renderLineModeG7(displayLine, offset);
                break;
            case 0x21:
                renderLineModeYJK(displayLine, offset);
                break;
            case 0x23:
                renderLineModeYAE(displayLine, offset);
                break;
            default:
                renderBorderLine(offset);
                break;
        }
    }

    protected void renderBorderLine(int offset) {
        int end = Math.min(offset + TOTAL_WIDTH, pixels.length);
        for (int i = offset; i < end; i++) pixels[i] = backdrop;
    }

    protected void px(int offset, int color) {
        if (offset >= renderLineStart
                && offset < renderLineEnd
                && offset >= 0
                && offset < pixels.length) {
            pixels[offset] = color;
        }
    }

    protected void paintBackdrop8(int p) {
        for (int i = 0; i < 8; i++) px(p + i, backdrop);
    }

    protected void renderLineModeT1(int line, int offset) {
        int realLine = getRealLine();
        int colorCode = regs[7] & 0xFF;
        int lineInPattern = patternTableAddress + (realLine & 0x07);
        int on = colorPalette[(colorCode >>> 4) & 0x0F];
        int off = colorPalette[colorCode & 0x0F];
        int namePos = layoutTableAddress + (realLine >>> 3) * 40;
        int p = offset + BORDER_X + horizontalAdjust + getRightScrollPixels();

        paintBackdrop8(p);
        p += 8;
        for (int c = 0; c < 40; c++) {
            int name = vram[namePos & (vram.length - 1)] & 0xFF;
            namePos++;
            int pattern = vram[((name << 3) + lineInPattern) & (vram.length - 1)] & 0xFF;
            px(p++, (pattern & 0x80) != 0 ? on : off);
            px(p++, (pattern & 0x40) != 0 ? on : off);
            px(p++, (pattern & 0x20) != 0 ? on : off);
            px(p++, (pattern & 0x10) != 0 ? on : off);
            px(p++, (pattern & 0x08) != 0 ? on : off);
            px(p++, (pattern & 0x04) != 0 ? on : off);
        }
        paintBackdrop8(p);
        p += 8;

        p -= getRightScrollPixels() + 256;
        if (isLeftMaskEnabled()) paintBackdrop8(p);
        if (getRightScrollPixels() > 0) paintBackdrop8(p + 256);
    }

    protected void renderLineModeT2(int line, int offset) {
        int realLine = getRealLine();
        int lineInPattern = patternTableAddress + (realLine & 0x07);
        int namePos = layoutTableAddress + (realLine >>> 3) * 80;

        int backdrop = getBackdropColor();
        java.util.Arrays.fill(line512, backdrop);

        int bufferPos = (BORDER_X << 1) + ((horizontalAdjust + getRightScrollPixels()) << 1);

        // 16 dots left padding (matches WebMSX paintBackdrop16)
        bufferPos += 16;

        if (blinkEvenPage) {
            int blinkPos = colorTableAddress + (realLine >>> 3) * 10;
            int blinkBit = 7;
            for (int c = 0; c < 80; c++) {
                int blink =
                        ((vram[blinkPos & colorTableAddressMask & (vram.length - 1)] & 0xFF)
                                        >>> blinkBit)
                                & 1;
                int name = vram[namePos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
                namePos++;
                int colorCode = regs[blink != 0 ? 12 : 7] & 0xFF;
                int pattern = vram[((name << 3) + lineInPattern) & (vram.length - 1)] & 0xFF;
                int on =
                        blink != 0
                                ? colorPaletteSolid[(colorCode >>> 4) & 0x0F]
                                : colorPalette[(colorCode >>> 4) & 0x0F];
                int off =
                        blink != 0
                                ? colorPaletteSolid[colorCode & 0x0F]
                                : colorPalette[colorCode & 0x0F];
                for (int b = 7; b >= 2; b--) {
                    line512[bufferPos++] = ((pattern >> b) & 1) != 0 ? on : off;
                }
                if (--blinkBit < 0) {
                    blinkPos++;
                    blinkBit = 7;
                }
            }
        } else {
            int colorCode = regs[7] & 0xFF;
            int on = colorPalette[(colorCode >>> 4) & 0x0F];
            int off = colorPalette[colorCode & 0x0F];
            for (int c = 0; c < 80; c++) {
                int name = vram[namePos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
                namePos++;
                int pattern = vram[((name << 3) + lineInPattern) & (vram.length - 1)] & 0xFF;
                for (int b = 7; b >= 2; b--) {
                    line512[bufferPos++] = ((pattern >> b) & 1) != 0 ? on : off;
                }
            }
        }
        bufferPos += 16; // 16 dots right padding

        bufferPos -= (getRightScrollPixels() << 1) + 512;
        if (isLeftMaskEnabled()) {
            for (int i = 0; i < 16; i++) line512[bufferPos + i] = backdrop;
        }
        if (getRightScrollPixels() > 0) {
            for (int i = 0; i < 16; i++) line512[bufferPos + 512 + i] = backdrop;
        }

        // Clean left and right borders
        int leftBorderDots = BORDER_X << 1;
        for (int i = 0; i < leftBorderDots; i++) {
            line512[i] = backdrop;
        }
        int rightBorderStart = (BORDER_X + 256) << 1;
        for (int i = rightBorderStart; i < line512.length; i++) {
            line512[i] = backdrop;
        }

        for (int x = 0; x < TOTAL_WIDTH; x++) {
            int c0 = line512[x * 2];
            int c1 = line512[x * 2 + 1];
            if (c0 == c1) {
                px(offset + x, c0);
            } else {
                int r = (((c0 >>> 16) & 0xFF) + ((c1 >>> 16) & 0xFF)) >>> 1;
                int g = (((c0 >>> 8) & 0xFF) + ((c1 >>> 8) & 0xFF)) >>> 1;
                int bl = ((c0 & 0xFF) + (c1 & 0xFF)) >>> 1;
                px(offset + x, 0xFF000000 | (r << 16) | (g << 8) | bl);
            }
        }
    }

    protected void renderLineModeMC(int line, int offset) {
        int realLine = getRealLine();
        int p = offset + BORDER_X + horizontalAdjust + getRightScrollPixels();
        int extraPatPos =
                patternTableAddress + (((realLine >>> 3) & 0x03) << 1) + ((realLine >>> 2) & 0x01);

        int namePosBase = layoutTableAddress + ((realLine >>> 3) << 5);
        int namePos = namePosBase + leftScrollCharsInPage;
        if (leftScroll2Pages && leftScrollChars < 32) namePos &= modeData.evenPageMask;
        int scrollCharJump = leftScrollCharsInPage != 0 ? 32 - leftScrollCharsInPage : -1;

        for (int c = 0; c < 32; c++) {
            if (c == scrollCharJump)
                namePos =
                        leftScroll2Pages && leftScrollChars >= 32
                                ? (namePosBase & modeData.evenPageMask)
                                : namePosBase;
            int name = vram[namePos & (vram.length - 1)] & 0xFF;
            namePos++;
            int colorCode = vram[((name << 3) + extraPatPos) & (vram.length - 1)] & 0xFF;
            int on = colorPalette[(colorCode >>> 4) & 0x0F];
            int off = colorPalette[colorCode & 0x0F];
            for (int i = 0; i < 4; i++) px(p++, on);
            for (int i = 0; i < 4; i++) px(p++, off);
        }

        p -= getRightScrollPixels() + 256;
        renderSpritesLineMode1(realLine, p);
        if (isLeftMaskEnabled()) paintBackdrop8(p);
        if (getRightScrollPixels() > 0) paintBackdrop8(p + 256);
    }

    protected void renderLineModeG1(int line, int offset) {
        int realLine = getRealLine();
        int p = offset + BORDER_X + horizontalAdjust + getRightScrollPixels();
        int lineInPattern = patternTableAddress + (realLine & 0x07);

        int namePosBase = layoutTableAddress + ((realLine >>> 3) << 5);
        int namePos = namePosBase + leftScrollCharsInPage;
        if (leftScroll2Pages && leftScrollChars < 32) namePos &= modeData.evenPageMask;
        int scrollCharJump = leftScrollCharsInPage != 0 ? 32 - leftScrollCharsInPage : -1;

        for (int c = 0; c < 32; c++) {
            if (c == scrollCharJump)
                namePos =
                        leftScroll2Pages && leftScrollChars >= 32
                                ? (namePosBase & modeData.evenPageMask)
                                : namePosBase;
            int name = vram[namePos & (vram.length - 1)] & 0xFF;
            namePos++;
            int colorCode = vram[(colorTableAddress + (name >>> 3)) & (vram.length - 1)] & 0xFF;
            int pattern = vram[((name << 3) + lineInPattern) & (vram.length - 1)] & 0xFF;
            int on = colorPalette[(colorCode >>> 4) & 0x0F];
            int off = colorPalette[colorCode & 0x0F];
            for (int b = 7; b >= 0; b--) px(p++, ((pattern >> b) & 1) != 0 ? on : off);
        }

        p -= getRightScrollPixels() + 256;
        renderSpritesLineMode1(realLine, p);
        if (isLeftMaskEnabled()) paintBackdrop8(p);
        if (getRightScrollPixels() > 0) paintBackdrop8(p + 256);
    }

    protected void renderLineModeG2(int line, int offset) {
        int realLine = getRealLine();
        int p = offset + BORDER_X + horizontalAdjust + getRightScrollPixels();
        int lineInColor = colorTableAddress + (realLine & 0x07);
        int lineInPattern = patternTableAddress + (realLine & 0x07);
        int blockExtra = (realLine & 0xC0) << 2;

        int namePosBase = layoutTableAddress + ((realLine >>> 3) << 5);
        int namePos = namePosBase + leftScrollCharsInPage;
        if (leftScroll2Pages && leftScrollChars < 32) namePos &= modeData.evenPageMask;
        int scrollCharJump = leftScrollCharsInPage != 0 ? 32 - leftScrollCharsInPage : -1;

        for (int c = 0; c < 32; c++) {
            if (c == scrollCharJump)
                namePos =
                        leftScroll2Pages && leftScrollChars >= 32
                                ? (namePosBase & modeData.evenPageMask)
                                : namePosBase;
            int name = (vram[namePos & (vram.length - 1)] & 0xFF) | blockExtra;
            namePos++;
            int colorCode =
                    vram[((name << 3) + lineInColor) & colorTableAddressMask & (vram.length - 1)]
                            & 0xFF;
            int pattern =
                    vram[
                                    ((name << 3) + lineInPattern)
                                            & patternTableAddressMask
                                            & (vram.length - 1)]
                            & 0xFF;
            int on = colorPalette[(colorCode >>> 4) & 0x0F];
            int off = colorPalette[colorCode & 0x0F];
            for (int b = 7; b >= 0; b--) px(p++, ((pattern >> b) & 1) != 0 ? on : off);
        }

        p -= getRightScrollPixels() + 256;
        renderSpritesLineMode1(realLine, p);
        if (isLeftMaskEnabled()) paintBackdrop8(p);
        if (getRightScrollPixels() > 0) paintBackdrop8(p + 256);
    }

    protected void renderLineModeG3(int line, int offset) {
        int realLine = getRealLine();
        int p = offset + BORDER_X + horizontalAdjust + getRightScrollPixels();
        int lineInColor = colorTableAddress + (realLine & 0x07);
        int lineInPattern = patternTableAddress + (realLine & 0x07);
        int blockExtra = (realLine & 0xC0) << 2;

        int namePosBase = layoutTableAddress + ((realLine >>> 3) << 5);
        int namePos = namePosBase + leftScrollCharsInPage;
        if (leftScroll2Pages && leftScrollChars < 32) namePos &= modeData.evenPageMask;
        int scrollCharJump = leftScrollCharsInPage != 0 ? 32 - leftScrollCharsInPage : -1;

        for (int c = 0; c < 32; c++) {
            if (c == scrollCharJump)
                namePos =
                        leftScroll2Pages && leftScrollChars >= 32
                                ? (namePosBase & modeData.evenPageMask)
                                : namePosBase;
            int name = (vram[namePos & (vram.length - 1)] & 0xFF) | blockExtra;
            namePos++;
            int colorCode =
                    vram[((name << 3) + lineInColor) & colorTableAddressMask & (vram.length - 1)]
                            & 0xFF;
            int pattern =
                    vram[
                                    ((name << 3) + lineInPattern)
                                            & patternTableAddressMask
                                            & (vram.length - 1)]
                            & 0xFF;
            int on = colorPalette[(colorCode >>> 4) & 0x0F];
            int off = colorPalette[colorCode & 0x0F];
            for (int b = 7; b >= 0; b--) px(p++, ((pattern >> b) & 1) != 0 ? on : off);
        }

        p -= getRightScrollPixels() + 256;
        renderSpritesLineMode2(realLine, p, colorPaletteReal);
        if (isLeftMaskEnabled()) paintBackdrop8(p);
        if (getRightScrollPixels() > 0) paintBackdrop8(p + 256);
    }

    protected void renderLineModeG4(int line, int offset) {
        int realLine = getRealLine();
        int backdrop = getBackdropColor();
        int p = offset + BORDER_X + horizontalAdjust + getRightScrollPixels();
        int pixelsPosBase = layoutTableAddress + (realLine << 7);
        int pixelsPos = pixelsPosBase + (leftScrollCharsInPage << 2);
        if (leftScroll2Pages && leftScrollChars < 32) pixelsPos &= modeData.evenPageMask;
        int scrollCharJump = leftScrollCharsInPage != 0 ? 32 - leftScrollCharsInPage : -1;

        for (int c = 0; c < 32; c++) {
            if (c == scrollCharJump)
                pixelsPos =
                        leftScroll2Pages && leftScrollChars >= 32
                                ? (pixelsPosBase & modeData.evenPageMask)
                                : pixelsPosBase;
            for (int b = 0; b < 4; b++) {
                int pixelsVal = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
                pixelsPos++;
                px(p++, colorPalette[(pixelsVal >>> 4) & 0x0F]);
                px(p++, colorPalette[pixelsVal & 0x0F]);
            }
        }

        p -= getRightScrollPixels() + 256;
        renderSpritesLineMode2(realLine, p, colorPaletteReal);
        if (isLeftMaskEnabled()) paintBackdrop8(p);
        if (getRightScrollPixels() > 0) paintBackdrop8(p + 256);

        // Ensure borders are clean
        for (int i = 0; i < BORDER_X; i++) px(offset + i, backdrop);
        for (int i = BORDER_X + 256; i < TOTAL_WIDTH; i++) px(offset + i, backdrop);
    }

    protected void renderLineModeG5(int line, int offset) {
        int realLine = getRealLine();
        if (blank) return;

        int backdrop = getBackdropColor();
        java.util.Arrays.fill(line512, backdrop);

        int bufferPos = (BORDER_X << 1) + ((horizontalAdjust + getRightScrollPixels()) << 1);
        int pixelsPosBase = layoutTableAddress + (realLine << 7);
        int pixelsPos = pixelsPosBase + (leftScrollCharsInPage << 2);
        if (leftScroll2Pages && leftScrollChars < 32) pixelsPos &= modeData.evenPageMask;
        int scrollCharJump = leftScrollCharsInPage != 0 ? 32 - leftScrollCharsInPage : -1;

        if (color0Solid) {
            for (int c = 0; c < 32; c++) {
                if (c == scrollCharJump)
                    pixelsPos =
                            leftScroll2Pages && leftScrollChars >= 32
                                    ? (pixelsPosBase & modeData.evenPageMask)
                                    : pixelsPosBase;
                for (int b = 0; b < 4; b++) {
                    int pixelsVal =
                            vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
                    pixelsPos++;
                    line512[bufferPos++] = colorPaletteSolid[(pixelsVal >>> 6) & 3];
                    line512[bufferPos++] = colorPaletteSolid[(pixelsVal >>> 4) & 3];
                    line512[bufferPos++] = colorPaletteSolid[(pixelsVal >>> 2) & 3];
                    line512[bufferPos++] = colorPaletteSolid[pixelsVal & 3];
                }
            }
        } else {
            for (int c = 0; c < 32; c++) {
                if (c == scrollCharJump)
                    pixelsPos =
                            leftScroll2Pages && leftScrollChars >= 32
                                    ? (pixelsPosBase & modeData.evenPageMask)
                                    : pixelsPosBase;
                for (int b = 0; b < 4; b++) {
                    int pixelsVal =
                            vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
                    pixelsPos++;
                    line512[bufferPos++] =
                            (pixelsVal & 0xC0) != 0
                                    ? colorPaletteSolid[(pixelsVal >>> 6) & 3]
                                    : backdropTileOdd;
                    line512[bufferPos++] =
                            (pixelsVal & 0x30) != 0
                                    ? colorPaletteSolid[(pixelsVal >>> 4) & 3]
                                    : backdropTileEven;
                    line512[bufferPos++] =
                            (pixelsVal & 0x0C) != 0
                                    ? colorPaletteSolid[(pixelsVal >>> 2) & 3]
                                    : backdropTileOdd;
                    line512[bufferPos++] =
                            (pixelsVal & 0x03) != 0
                                    ? colorPaletteSolid[pixelsVal & 3]
                                    : backdropTileEven;
                }
            }
        }

        bufferPos -= (getRightScrollPixels() << 1) + 512;
        renderSpritesLineMode2Tiled(realLine, bufferPos, line512);
        if (isLeftMaskEnabled()) {
            for (int i = 0; i < 16; i++) {
                line512[bufferPos + i] = backdrop;
            }
        }
        if (getRightScrollPixels() > 0) {
            for (int i = 0; i < 16; i++) {
                line512[bufferPos + 512 + i] = backdrop;
            }
        }

        // Clean left and right borders
        int leftBorderDots = BORDER_X << 1;
        for (int i = 0; i < leftBorderDots; i++) {
            line512[i] = backdrop;
        }
        int rightBorderStart = (BORDER_X + 256) << 1;
        for (int i = rightBorderStart; i < line512.length; i++) {
            line512[i] = backdrop;
        }

        for (int x = 0; x < TOTAL_WIDTH; x++) {
            int c0 = line512[x * 2];
            int c1 = line512[x * 2 + 1];
            if (c0 == c1) {
                px(offset + x, c0);
            } else {
                int r = (((c0 >>> 16) & 0xFF) + ((c1 >>> 16) & 0xFF)) >>> 1;
                int g = (((c0 >>> 8) & 0xFF) + ((c1 >>> 8) & 0xFF)) >>> 1;
                int bl = ((c0 & 0xFF) + (c1 & 0xFF)) >>> 1;
                px(offset + x, 0xFF000000 | (r << 16) | (g << 8) | bl);
            }
        }
    }

    protected void renderLineModeG6(int line, int offset) {
        int realLine = getRealLine();
        if (blank) return;

        int backdrop = getBackdropColor();
        java.util.Arrays.fill(line512, backdrop);

        int bufferPos = (BORDER_X << 1) + ((horizontalAdjust + getRightScrollPixels()) << 1);
        int pixelsPosBase = layoutTableAddress + (realLine << 8);
        int pixelsPos = pixelsPosBase + (leftScrollCharsInPage << 3);
        if (leftScroll2Pages && leftScrollChars < 32) pixelsPos &= modeData.evenPageMask;
        int scrollCharJump = leftScrollCharsInPage != 0 ? 32 - leftScrollCharsInPage : -1;

        for (int c = 0; c < 32; c++) {
            if (c == scrollCharJump)
                pixelsPos =
                        leftScroll2Pages && leftScrollChars >= 32
                                ? (pixelsPosBase & modeData.evenPageMask)
                                : pixelsPosBase;
            for (int b = 0; b < 8; b++) {
                int pixelsVal = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
                pixelsPos++;
                line512[bufferPos++] = colorPalette[(pixelsVal >>> 4) & 0x0F];
                line512[bufferPos++] = colorPalette[pixelsVal & 0x0F];
            }
        }

        bufferPos -= (getRightScrollPixels() << 1) + 512;
        renderSpritesLineMode2Stretched(realLine, bufferPos, line512, colorPaletteReal);
        if (isLeftMaskEnabled()) {
            for (int i = 0; i < 16; i++) line512[bufferPos + i] = backdrop;
        }
        if (getRightScrollPixels() > 0) {
            for (int i = 0; i < 16; i++) line512[bufferPos + 512 + i] = backdrop;
        }

        // Clean left and right borders
        int leftBorderDots = BORDER_X << 1;
        for (int i = 0; i < leftBorderDots; i++) {
            line512[i] = backdrop;
        }
        int rightBorderStart = (BORDER_X + 256) << 1;
        for (int i = rightBorderStart; i < line512.length; i++) {
            line512[i] = backdrop;
        }

        for (int x = 0; x < TOTAL_WIDTH; x++) {
            int c0 = line512[x * 2];
            int c1 = line512[x * 2 + 1];
            if (c0 == c1) {
                px(offset + x, c0);
            } else {
                int r = (((c0 >>> 16) & 0xFF) + ((c1 >>> 16) & 0xFF)) >>> 1;
                int g = (((c0 >>> 8) & 0xFF) + ((c1 >>> 8) & 0xFF)) >>> 1;
                int bl = ((c0 & 0xFF) + (c1 & 0xFF)) >>> 1;
                px(offset + x, 0xFF000000 | (r << 16) | (g << 8) | bl);
            }
        }
    }

    protected void renderLineModeG7(int line, int offset) {
        int realLine = getRealLine();
        int p = offset + BORDER_X + horizontalAdjust + getRightScrollPixels();
        int pixelsPosBase = layoutTableAddress + (realLine << 8);
        int pixelsPos = pixelsPosBase + (leftScrollCharsInPage << 3);
        if (leftScroll2Pages && leftScrollChars < 32) pixelsPos &= modeData.evenPageMask;
        int scrollCharJump = leftScrollCharsInPage != 0 ? 32 - leftScrollCharsInPage : -1;

        for (int c = 0; c < 32; c++) {
            if (c == scrollCharJump)
                pixelsPos =
                        leftScroll2Pages && leftScrollChars >= 32
                                ? (pixelsPosBase & modeData.evenPageMask)
                                : pixelsPosBase;
            for (int b = 0; b < 8; b++) {
                int val = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
                pixelsPos++;
                px(p++, colors8bitValues[val]);
            }
        }

        p -= getRightScrollPixels() + 256;
        renderSpritesLineMode2(realLine, p, SPRITE_PALETTE_G7);
        if (isLeftMaskEnabled()) paintBackdrop8(p);
        if (getRightScrollPixels() > 0) paintBackdrop8(p + 256);

        // Ensure borders are clean
        for (int i = 0; i < BORDER_X; i++) px(offset + i, backdrop);
        for (int i = BORDER_X + 256; i < TOTAL_WIDTH; i++) px(offset + i, backdrop);
    }

    protected void renderLineModeYJK(int line, int offset) {
        int realLine = getRealLine();
        int backdrop = getBackdropColor();
        int p = offset + BORDER_X + horizontalAdjust + getRightScrollPixels() + 4;
        int pixelsPosBase = layoutTableAddress + (realLine << 8);
        int pixelsPos = pixelsPosBase + (leftScrollCharsInPage << 3);
        if (leftScroll2Pages && leftScrollChars < 32) pixelsPos &= modeData.evenPageMask;
        int scrollCharJump = leftScrollCharsInPage != 0 ? 32 - leftScrollCharsInPage : -1;

        for (int c = 0; c < 32; c++) {
            if (c == scrollCharJump)
                pixelsPos =
                        leftScroll2Pages && leftScrollChars >= 32
                                ? (pixelsPosBase & modeData.evenPageMask)
                                : pixelsPosBase;
            int v1 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            int v2 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            int v3 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            int v4 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            int chroma = ((v4 & 7) << 9) | ((v3 & 7) << 6) | ((v2 & 7) << 3) | (v1 & 7);
            px(p++, colorsYJKValues[((v1 & 0xF8) << 9) | chroma]);
            px(p++, colorsYJKValues[((v2 & 0xF8) << 9) | chroma]);
            px(p++, colorsYJKValues[((v3 & 0xF8) << 9) | chroma]);
            px(p++, colorsYJKValues[((v4 & 0xF8) << 9) | chroma]);

            v1 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            v2 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            v3 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            v4 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            chroma = ((v4 & 7) << 9) | ((v3 & 7) << 6) | ((v2 & 7) << 3) | (v1 & 7);
            px(p++, colorsYJKValues[((v1 & 0xF8) << 9) | chroma]);
            px(p++, colorsYJKValues[((v2 & 0xF8) << 9) | chroma]);
            px(p++, colorsYJKValues[((v3 & 0xF8) << 9) | chroma]);
            px(p++, colorsYJKValues[((v4 & 0xF8) << 9) | chroma]);
        }

        p -= getRightScrollPixels() + 256;
        renderSpritesLineMode2(realLine, p, colorPaletteReal);
        if (isLeftMaskEnabled()) paintBackdrop8(p);
        if (getRightScrollPixels() > 0) paintBackdrop8(p + 256);

        // Ensure borders are clean
        for (int i = 0; i < BORDER_X; i++) px(offset + i, backdrop);
        for (int i = BORDER_X + 256; i < TOTAL_WIDTH; i++) px(offset + i, backdrop);
    }

    protected void renderLineModeYAE(int line, int offset) {
        int realLine = getRealLine();
        int backdrop = getBackdropColor();
        int p = offset + BORDER_X + horizontalAdjust + getRightScrollPixels() + 4;
        int pixelsPosBase = layoutTableAddress + (realLine << 8);
        int pixelsPos = pixelsPosBase + (leftScrollCharsInPage << 3);
        if (leftScroll2Pages && leftScrollChars < 32) pixelsPos &= modeData.evenPageMask;
        int scrollCharJump = leftScrollCharsInPage != 0 ? 32 - leftScrollCharsInPage : -1;

        for (int c = 0; c < 32; c++) {
            if (c == scrollCharJump)
                pixelsPos =
                        leftScroll2Pages && leftScrollChars >= 32
                                ? (pixelsPosBase & modeData.evenPageMask)
                                : pixelsPosBase;
            int v1 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            int v2 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            int v3 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            int v4 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            int chroma = ((v4 & 7) << 9) | ((v3 & 7) << 6) | ((v2 & 7) << 3) | (v1 & 7);
            px(
                    p++,
                    (v1 & 8) != 0
                            ? colorPaletteReal[v1 >>> 4]
                            : colorsYJKValues[((v1 & 0xF8) << 9) | chroma]);
            px(
                    p++,
                    (v2 & 8) != 0
                            ? colorPaletteReal[v2 >>> 4]
                            : colorsYJKValues[((v2 & 0xF8) << 9) | chroma]);
            px(
                    p++,
                    (v3 & 8) != 0
                            ? colorPaletteReal[v3 >>> 4]
                            : colorsYJKValues[((v3 & 0xF8) << 9) | chroma]);
            px(
                    p++,
                    (v4 & 8) != 0
                            ? colorPaletteReal[v4 >>> 4]
                            : colorsYJKValues[((v4 & 0xF8) << 9) | chroma]);

            v1 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            v2 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            v3 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            v4 = vram[pixelsPos & layoutTableAddressMask & (vram.length - 1)] & 0xFF;
            pixelsPos++;
            chroma = ((v4 & 7) << 9) | ((v3 & 7) << 6) | ((v2 & 7) << 3) | (v1 & 7);
            px(
                    p++,
                    (v1 & 8) != 0
                            ? colorPaletteReal[v1 >>> 4]
                            : colorsYJKValues[((v1 & 0xF8) << 9) | chroma]);
            px(
                    p++,
                    (v2 & 8) != 0
                            ? colorPaletteReal[v2 >>> 4]
                            : colorsYJKValues[((v2 & 0xF8) << 9) | chroma]);
            px(
                    p++,
                    (v3 & 8) != 0
                            ? colorPaletteReal[v3 >>> 4]
                            : colorsYJKValues[((v3 & 0xF8) << 9) | chroma]);
            px(
                    p++,
                    (v4 & 8) != 0
                            ? colorPaletteReal[v4 >>> 4]
                            : colorsYJKValues[((v4 & 0xF8) << 9) | chroma]);
        }

        p -= getRightScrollPixels() + 256;
        renderSpritesLineMode2(realLine, p, colorPaletteReal);
        if (isLeftMaskEnabled()) paintBackdrop8(p);
        if (getRightScrollPixels() > 0) paintBackdrop8(p + 256);

        // Ensure borders are clean
        for (int i = 0; i < BORDER_X; i++) px(offset + i, backdrop);
        for (int i = BORDER_X + 256; i < TOTAL_WIDTH; i++) px(offset + i, backdrop);
    }

    protected void renderSpritesLineMode1(int line, int bufferPos) {
        if (spritesOff || blank) return;

        int size = (spriteSize16 ? 16 : 8) << (spriteMag ? 1 : 0);
        int atrPos = sprTabAddr & (vram.length - 1);
        if ((vram[atrPos] & 0xFF) == 208) return;

        spritesGlobalPriority -= 32;
        int sprite = -1, drawn = 0;

        for (int i = 0; i < 32; i++) {
            sprite++;
            int y = vram[(atrPos + i * 4) & (vram.length - 1)] & 0xFF;
            if (y == 208) break;

            int spriteLine = (line - y - 1) & 255;
            if (spriteLine >= size) continue;

            if (++drawn > 4) {
                if (spritesInvalid < 0 && !verticalRetrace) spritesInvalid = sprite;
                break;
            }

            int color = vram[(atrPos + i * 4 + 3) & (vram.length - 1)] & 0xFF;
            int ci = color & 0x0F;
            if (ci == 0 && !color0Solid) continue;

            int x = vram[(atrPos + i * 4 + 1) & (vram.length - 1)] & 0xFF;
            if ((color & 0x80) != 0) {
                x -= 32;
                if (x <= -size) continue;
            }

            int name;
            int patLine;
            int pattern;
            int magShift = spriteMag ? 1 : 0;
            if (spriteSize16) {
                name = vram[(atrPos + i * 4 + 2) & (vram.length - 1)] & 0xFC;
                patLine =
                        (sprGenAddr + (name << 3) + (spriteLine >>> magShift)) & (vram.length - 1);
                pattern =
                        ((vram[patLine] & 0xFF) << 8)
                                | (vram[(patLine + 16) & (vram.length - 1)] & 0xFF);
            } else {
                name = vram[(atrPos + i * 4 + 2) & (vram.length - 1)] & 0xFF;
                patLine =
                        (sprGenAddr + (name << 3) + (spriteLine >>> magShift)) & (vram.length - 1);
                pattern = vram[patLine] & 0xFF;
            }

            int s = x <= 256 - size ? 0 : x - (256 - size);
            int f = x >= 0 ? size : size + x;
            int startX = x + (size - f);
            int destBufPos = bufferPos + startX;
            int spritePri = spritesGlobalPriority + sprite;
            boolean collide = drawn < 5;

            for (int bit = f - 1; bit >= s; bit--, startX++, destBufPos++) {
                int bitVal = (pattern >>> (bit >>> magShift)) & 1;
                if (bitVal == 0) continue;
                if (spritesLinePriorities[startX] < spritePri) {
                    if (collide && !spritesCollided) {
                        spritesCollided = true;
                        status[0] |= 0x20;
                    }
                    if (ci != 0 && spritesLineColors[startX] == 0) {
                        spritesLineColors[startX] = ci;
                        px(destBufPos, colorPaletteReal[ci]);
                    }
                } else {
                    spritesLinePriorities[startX] = spritePri;
                    spritesLineColors[startX] = ci;
                    if (ci != 0) px(destBufPos, colorPaletteReal[ci]);
                }
            }
        }
    }

    protected void renderSpritesLineMode2(int line, int bufferPos, int[] pal) {
        if (spritesOff || blank) return;

        int size = (spriteSize16 ? 16 : 8) << (spriteMag ? 1 : 0);
        int termY = 216;
        int atrPos = (sprTabAddr + 512) & (vram.length - 1);
        int colorPos = sprTabAddr & (vram.length - 1);

        if ((vram[atrPos] & 0xFF) == termY) return;

        spritesGlobalPriority -= 32;
        int sprite = -1, spritePri = SPRITE_MAX_PRIORITY, drawn = 0;

        for (int i = 0; i < 32; i++) {
            sprite++;
            int y = vram[(atrPos + i * 4) & (vram.length - 1)] & 0xFF;
            if (y == termY) break;

            int spriteLine = (line - y - 1) & 255;
            if (spriteLine >= size) continue;

            if (++drawn > 8) {
                if (spritesInvalid < 0 && !verticalRetrace) spritesInvalid = sprite;
                break;
            }

            spriteLine >>>= (spriteMag ? 1 : 0);
            int color = vram[(colorPos + i * 16 + spriteLine) & (vram.length - 1)] & 0xFF;
            boolean cc = (color & 0x40) != 0;
            if (cc) {
                if (spritePri == SPRITE_MAX_PRIORITY) continue;
            } else {
                spritePri = spritesGlobalPriority + sprite;
            }

            int ci = color & 0x0F;
            if (ci == 0 && !color0Solid) continue;

            int x = vram[(atrPos + i * 4 + 1) & (vram.length - 1)] & 0xFF;
            if ((color & 0x80) != 0) {
                x -= 32;
                if (x <= -size) continue;
            }

            int name;
            int patLine;
            int pattern;
            if (spriteSize16) {
                name = vram[(atrPos + i * 4 + 2) & (vram.length - 1)] & 0xFC;
                patLine = (sprGenAddr + (name << 3) + spriteLine) & (vram.length - 1);
                pattern =
                        ((vram[patLine] & 0xFF) << 8)
                                | (vram[(patLine + 16) & (vram.length - 1)] & 0xFF);
            } else {
                name = vram[(atrPos + i * 4 + 2) & (vram.length - 1)] & 0xFF;
                patLine = (sprGenAddr + (name << 3) + spriteLine) & (vram.length - 1);
                pattern = vram[patLine] & 0xFF;
            }

            int s = x <= 256 - size ? 0 : x - (256 - size);
            int f = x >= 0 ? size : size + x;
            int startX = x + (size - f);
            int destBufPos = bufferPos + startX;

            int magShift = spriteMag ? 1 : 0;
            boolean collide = (color & 0x20) == 0 && drawn < 9;

            if (cc) {
                for (int bit = f - 1; bit >= s; bit--, startX++, destBufPos++) {
                    int bitVal = (pattern >>> (bit >>> magShift)) & 1;
                    if (bitVal == 0) continue;
                    int prevPri = spritesLinePriorities[startX];
                    if (prevPri < spritePri) continue;
                    int finalColor;
                    if (prevPri == spritePri) {
                        finalColor = ci | spritesLineColors[startX];
                    } else {
                        spritesLinePriorities[startX] = spritePri;
                        finalColor = ci;
                    }
                    spritesLineColors[startX] = finalColor;
                    px(destBufPos, pal[finalColor]);
                }
            } else {
                for (int bit = f - 1; bit >= s; bit--, startX++, destBufPos++) {
                    int bitVal = (pattern >>> (bit >>> magShift)) & 1;
                    if (bitVal == 0) continue;
                    if (spritesLinePriorities[startX] < spritePri) {
                        if (collide && !spritesCollided) {
                            spritesCollided = true;
                            status[0] |= 0x20;
                        }
                        continue;
                    }
                    spritesLinePriorities[startX] = spritePri;
                    spritesLineColors[startX] = ci;
                    px(destBufPos, pal[ci]);
                }
            }
        }
    }

    protected void renderSpritesLineMode2Tiled(int line, int bufferPos, int[] lineBuf) {
        if (spritesOff || blank) return;

        int size = (spriteSize16 ? 16 : 8) << (spriteMag ? 1 : 0);
        int termY = 216;
        int atrPos = (sprTabAddr + 512) & (vram.length - 1);
        int colorPos = sprTabAddr & (vram.length - 1);

        if ((vram[atrPos] & 0xFF) == termY) return;

        spritesGlobalPriority -= 32;
        int sprite = -1, spritePri = SPRITE_MAX_PRIORITY, drawn = 0;

        for (int i = 0; i < 32; i++) {
            sprite++;
            int y = vram[(atrPos + i * 4) & (vram.length - 1)] & 0xFF;
            if (y == termY) break;

            int spriteLine = (line - y - 1) & 255;
            if (spriteLine >= size) continue;

            if (++drawn > 8) {
                if (spritesInvalid < 0 && !verticalRetrace) spritesInvalid = sprite;
                break;
            }

            spriteLine >>>= (spriteMag ? 1 : 0);
            int color = vram[(colorPos + i * 16 + spriteLine) & (vram.length - 1)] & 0xFF;
            boolean cc = (color & 0x40) != 0;
            if (cc) {
                if (spritePri == SPRITE_MAX_PRIORITY) continue;
            } else {
                spritePri = spritesGlobalPriority + sprite;
            }

            int ci = color & 0x0F;
            if (ci == 0 && !color0Solid) continue;

            int x = vram[(atrPos + i * 4 + 1) & (vram.length - 1)] & 0xFF;
            if ((color & 0x80) != 0) {
                x -= 32;
                if (x <= -size) continue;
            }

            int name;
            int patLine;
            int pattern;
            if (spriteSize16) {
                name = vram[(atrPos + i * 4 + 2) & (vram.length - 1)] & 0xFC;
                patLine = (sprGenAddr + (name << 3) + spriteLine) & (vram.length - 1);
                pattern =
                        ((vram[patLine] & 0xFF) << 8)
                                | (vram[(patLine + 16) & (vram.length - 1)] & 0xFF);
            } else {
                name = vram[(atrPos + i * 4 + 2) & (vram.length - 1)] & 0xFF;
                patLine = (sprGenAddr + (name << 3) + spriteLine) & (vram.length - 1);
                pattern = vram[patLine] & 0xFF;
            }

            int s = x <= 256 - size ? 0 : x - (256 - size);
            int f = x >= 0 ? size : size + x;
            int startX = x + (size - f);
            int bPos = bufferPos + (startX << 1);

            int magShift = spriteMag ? 1 : 0;
            boolean collide = (color & 0x20) == 0 && drawn < 9;

            if (cc) {
                for (int bit = f - 1; bit >= s; bit--, startX++, bPos += 2) {
                    int bitVal = (pattern >>> (bit >>> magShift)) & 1;
                    if (bitVal == 0) continue;
                    if (startX < 0 || startX >= 256) continue;
                    int prevPri = spritesLinePriorities[startX];
                    if (prevPri < spritePri) continue;
                    int finalColor;
                    if (prevPri == spritePri) {
                        finalColor = ci | spritesLineColors[startX];
                    } else {
                        spritesLinePriorities[startX] = spritePri;
                        finalColor = ci;
                    }
                    spritesLineColors[startX] = finalColor;
                    if (bPos >= 0 && bPos + 1 < lineBuf.length) {
                        lineBuf[bPos] = colorPaletteReal[(finalColor >>> 2) & 3];
                        lineBuf[bPos + 1] = colorPaletteReal[finalColor & 3];
                    }
                }
            } else {
                for (int bit = f - 1; bit >= s; bit--, startX++, bPos += 2) {
                    int bitVal = (pattern >>> (bit >>> magShift)) & 1;
                    if (bitVal == 0) continue;
                    if (startX < 0 || startX >= 256) continue;
                    if (spritesLinePriorities[startX] < spritePri) {
                        if (collide && !spritesCollided) {
                            spritesCollided = true;
                            status[0] |= 0x20;
                        }
                        continue;
                    }
                    spritesLinePriorities[startX] = spritePri;
                    spritesLineColors[startX] = ci;
                    if (bPos >= 0 && bPos + 1 < lineBuf.length) {
                        lineBuf[bPos] = colorPaletteReal[(ci >>> 2) & 3];
                        lineBuf[bPos + 1] = colorPaletteReal[ci & 3];
                    }
                }
            }
        }
    }

    protected void renderSpritesLineMode2Stretched(
            int line, int bufferPos, int[] lineBuf, int[] pal) {
        if (spritesOff || blank) return;

        int size = (spriteSize16 ? 16 : 8) << (spriteMag ? 1 : 0);
        int termY = 216;
        int atrPos = (sprTabAddr + 512) & (vram.length - 1);
        int colorPos = sprTabAddr & (vram.length - 1);

        if ((vram[atrPos] & 0xFF) == termY) return;

        spritesGlobalPriority -= 32;
        int sprite = -1, spritePri = SPRITE_MAX_PRIORITY, drawn = 0;

        for (int i = 0; i < 32; i++) {
            sprite++;
            int y = vram[(atrPos + i * 4) & (vram.length - 1)] & 0xFF;
            if (y == termY) break;

            int spriteLine = (line - y - 1) & 255;
            if (spriteLine >= size) continue;

            if (++drawn > 8) {
                if (spritesInvalid < 0 && !verticalRetrace) spritesInvalid = sprite;
                break;
            }

            spriteLine >>>= (spriteMag ? 1 : 0);
            int color = vram[(colorPos + i * 16 + spriteLine) & (vram.length - 1)] & 0xFF;
            boolean cc = (color & 0x40) != 0;
            if (cc) {
                if (spritePri == SPRITE_MAX_PRIORITY) continue;
            } else {
                spritePri = spritesGlobalPriority + sprite;
            }

            int ci = color & 0x0F;
            if (ci == 0 && !color0Solid) continue;

            int x = vram[(atrPos + i * 4 + 1) & (vram.length - 1)] & 0xFF;
            if ((color & 0x80) != 0) {
                x -= 32;
                if (x <= -size) continue;
            }

            int name;
            int patLine;
            int pattern;
            if (spriteSize16) {
                name = vram[(atrPos + i * 4 + 2) & (vram.length - 1)] & 0xFC;
                patLine = (sprGenAddr + (name << 3) + spriteLine) & (vram.length - 1);
                pattern =
                        ((vram[patLine] & 0xFF) << 8)
                                | (vram[(patLine + 16) & (vram.length - 1)] & 0xFF);
            } else {
                name = vram[(atrPos + i * 4 + 2) & (vram.length - 1)] & 0xFF;
                patLine = (sprGenAddr + (name << 3) + spriteLine) & (vram.length - 1);
                pattern = vram[patLine] & 0xFF;
            }

            int s = x <= 256 - size ? 0 : x - (256 - size);
            int f = x >= 0 ? size : size + x;
            int startX = x + (size - f);
            int bPos = bufferPos + (startX << 1);

            int magShift = spriteMag ? 1 : 0;
            boolean collide = (color & 0x20) == 0 && drawn < 9;

            if (cc) {
                for (int bit = f - 1; bit >= s; bit--, startX++, bPos += 2) {
                    int bitVal = (pattern >>> (bit >>> magShift)) & 1;
                    if (bitVal == 0) continue;
                    if (startX < 0 || startX >= 256) continue;
                    int prevPri = spritesLinePriorities[startX];
                    if (prevPri < spritePri) continue;
                    int finalColor;
                    if (prevPri == spritePri) {
                        finalColor = ci | spritesLineColors[startX];
                    } else {
                        spritesLinePriorities[startX] = spritePri;
                        finalColor = ci;
                    }
                    spritesLineColors[startX] = finalColor;
                    if (bPos >= 0 && bPos + 1 < lineBuf.length) {
                        lineBuf[bPos] = lineBuf[bPos + 1] = pal[finalColor];
                    }
                }
            } else {
                for (int bit = f - 1; bit >= s; bit--, startX++, bPos += 2) {
                    int bitVal = (pattern >>> (bit >>> magShift)) & 1;
                    if (bitVal == 0) continue;
                    if (startX < 0 || startX >= 256) continue;
                    if (spritesLinePriorities[startX] < spritePri) {
                        if (collide && !spritesCollided) {
                            spritesCollided = true;
                            status[0] |= 0x20;
                        }
                        continue;
                    }
                    spritesLinePriorities[startX] = spritePri;
                    spritesLineColors[startX] = ci;
                    if (bPos >= 0 && bPos + 1 < lineBuf.length) {
                        lineBuf[bPos] = lineBuf[bPos + 1] = pal[ci];
                    }
                }
            }
        }
    }
}
