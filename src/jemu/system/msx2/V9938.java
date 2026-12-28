/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the V9938 hardware component for MSX2.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

import java.awt.*;
import jemu.core.device.*;
import jemu.core.renderer.*;
import jemu.ui.*;

public class V9938 extends Renderer implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    protected static final int DISPLAY_WIDTH = 256;
    protected static final int DISPLAY_HEIGHT = 212;
    protected static final int BORDER_X = 16;
    protected static final int BORDER_Y = 16;
    protected static final int TOTAL_WIDTH = DISPLAY_WIDTH + BORDER_X * 2;
    protected static final int TOTAL_HEIGHT = DISPLAY_HEIGHT + BORDER_Y * 2;
    protected static final Dimension DISPLAY_SIZE = new Dimension(TOTAL_WIDTH, TOTAL_HEIGHT);
    protected static final int CLOCKS_PER_LINE = 342;
    protected static final int LINES_NTSC = 262;
    protected static final int LINES_PAL = 313;
    protected static final int MODE_TEXT1 = 0;
    protected static final int MODE_GRAPHIC1 = 1;
    protected static final int MODE_GRAPHIC2 = 2;
    protected static final int MODE_MULTICOLOR = 3;
    protected static final int MODE_GRAPHIC3 = 4;
    protected static final int MODE_GRAPHIC4 = 5;
    protected static final int MODE_GRAPHIC5 = 6;
    protected static final int MODE_GRAPHIC6 = 7;
    protected static final int MODE_GRAPHIC7 = 8;
    protected static final int MODE_TEXT2 = 13;
    protected static final int MAXSCREEN = 12;
    protected static final int[] DEFAULT_PALETTE = {
        0xFF000000, 0xFF000000, 0xFF20C020, 0xFF60E060,
        0xFF2020E0, 0xFF4060E0, 0xFFA02020, 0xFF40C0E0,
        0xFFE02020, 0xFFE06060, 0xFFC0C020, 0xFFC0C080,
        0xFF208020, 0xFFC040A0, 0xFFA0A0A0, 0xFFE0E0E0
    };
    protected static final int[] COLOR_3_TO_8 = {0, 36, 73, 109, 146, 182, 219, 255};
    protected static final int[] COLOR_2_TO_8 = {0, 73, 146, 255};
    protected static final int[] SPRITE_PALETTE_G7 = {
        0xFF000000, 0xFF490000, 0xFF00006D, 0xFF49006D,
        0xFF006D00, 0xFF496D00, 0xFF006D6D, 0xFF496D6D,
        0xFF499249, 0xFFFF0000, 0xFF0000FF, 0xFFFF00FF,
        0xFF00FF00, 0xFFFFFF00, 0xFF00FFFF, 0xFFFFFFFF
    };
    protected static final int[][] ADDR_MASKS = {
        {0x7F, 0x00, 0x3F, 0x00, 0x00, 0x00, 0x00, 0x00},
        {0x7F, 0xFF, 0x3F, 0xFF, 0x00, 0x00, 0x00, 0x00},
        {0x7F, 0x80, 0x3C, 0xFF, 0x00, 0x7F, 0x03, 0x00},
        {0x7F, 0x00, 0x3F, 0xFF, 0x00, 0x00, 0x00, 0x00},
        {0x7F, 0x80, 0x3C, 0xFC, 0x00, 0x7F, 0x03, 0x03},
        {0x60, 0x00, 0x00, 0xFC, 0x1F, 0x00, 0x00, 0x03},
        {0x60, 0x00, 0x00, 0xFC, 0x1F, 0x00, 0x00, 0x03},
        {0x20, 0x00, 0x00, 0xFC, 0x1F, 0x00, 0x00, 0x03},
        {0x20, 0x00, 0x00, 0xFC, 0x1F, 0x00, 0x00, 0x03},
        {0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00},
        {0x20, 0x00, 0x00, 0xFC, 0x1F, 0x00, 0x00, 0x03},
        {0x20, 0x00, 0x00, 0xFC, 0x1F, 0x00, 0x00, 0x03},
        {0x20, 0x00, 0x00, 0xFC, 0x1F, 0x00, 0x00, 0x03},
        {0x7C, 0xF8, 0x3F, 0x00, 0x03, 0x07, 0x00, 0x00}
    };
    protected MSX2 msx;
    protected Display display;
    protected byte[] vram;
    protected int vramPages = 8;
    protected int vPageOffset = 0;
    public int[] regs = new int[64];
    public int[] status = new int[16];
    protected int vAddr = 0;
    protected boolean vKey = true, pKey = true;
    protected int aLatch = 0, pLatch = 0;
    protected int vdpData = 0xFF;
    protected int[] palette = new int[16];
    protected int fgColor = 0, bgColor = 0;
    protected int scrMode = 0;
    protected boolean blank = true, scanLines212 = false;
    protected int chrTabAddr, colTabAddr, chrGenAddr;
    protected int sprTabAddr, sprGenAddr;
    protected int chrTabMask, colTabMask, chrGenMask, sprTabMask;
    protected boolean spriteSize16, spriteMag, spritesOff;
    protected boolean color0Solid = false;
    protected boolean ie0Enable, ie1Enable;
    protected int hClock = 0, scanLine = 0;
    // WebMSX measures command completion in VDP master-clock cycles. One cycle()
    // here is one 5.37 MHz dot clock, i.e. four 21.48 MHz master clocks.
    protected long vdpMasterCycles = 0;
    protected boolean palVideo = true;
    protected boolean verticalRetrace = false, evenOdd = false;
    protected boolean blinkEvenPage = false, blinkPerLine = false;
    protected int blinkPageDuration = 0;
    // The active-display origin used for raster interrupt comparisons is latched
    // at the beginning of a frame. R18 writes during a frame must not move the
    // already-running raster counter retroactively.
    protected int frameActiveStart = 0;
    protected int vScroll = 0;
    // V9938 register 18 display adjustment. The signed values are encoded as
    // ((n ^ 7) - 7), exactly as on the chip (and in WebMSX).
    protected int horizontalAdjust = 0, verticalAdjust = 0;
    protected boolean rendering = true;
    protected int backdrop = 0xFF000000;
    protected int[] localPixels;
    protected V9938CommandEngine cmdEngine;
    protected boolean modeYJK, modeYAE;
    // Current scanline clipping range. Display adjustment and V9958 fine scroll
    // may move pixels into the border, but must never leak into the next line.
    protected int renderLineStart, renderLineEnd;
    // G6/G7/YJK/YAE use the V9938's two 64K VRAM banks interleaved. Keep the
    // backing array in the same logical form used by WebMSX so CPU, renderer and
    // command processor all see identical sequential addresses.
    protected boolean vramInterleaving = false;
    protected int[] spritesLinePriorities = new int[256];
    protected int[] spritesLineColors = new int[256];
    protected static final int SPRITE_MAX_PRIORITY = Integer.MAX_VALUE;
    // Global priority counter decremented per frame to ensure unique priorities
    protected long spritesGlobalPriority = SPRITE_MAX_PRIORITY;

    public V9938(MSX2 msx) {
        this(msx, "V9938 VDP");
    }

    protected V9938(MSX2 msx, String deviceName) {
        super(deviceName);
        this.msx = msx;
        vram = new byte[vramPages * 0x4000];
        localPixels = new int[TOTAL_WIDTH * TOTAL_HEIGHT];
        cmdEngine = new V9938CommandEngine(this);
        System.arraycopy(DEFAULT_PALETTE, 0, palette, 0, 16);
        reset();
    }

    public void setDisplay(Display display) {
        this.display = display;
        if (display != null) {
            pixels = display.getPixels();
            if (pixels == null || pixels.length < TOTAL_WIDTH * TOTAL_HEIGHT) pixels = localPixels;
        } else {
            pixels = localPixels;
        }
    }

    protected boolean isV9958() {
        return false;
    }

    public void reset() {
        java.util.Arrays.fill(vram, (byte) 0);
        java.util.Arrays.fill(regs, 0);
        regs[1] = 0x10;
        regs[9] = 0x02; // PAL V9938 power-on configuration used by this machine model
        java.util.Arrays.fill(status, 0);
        status[0] = 0x1F;
        status[1] = isV9958() ? 0x04 : 0x00;
        status[2] = 0x0C;
        vAddr = 0;
        vKey = true;
        pKey = true;
        aLatch = 0;
        pLatch = 0;
        vdpData = 0xFF;
        vPageOffset = 0;
        hClock = 0;
        scanLine = 0;
        vdpMasterCycles = 0;
        verticalRetrace = false;
        evenOdd = false;
        blinkEvenPage = false;
        blinkPerLine = false;
        blinkPageDuration = 0;
        frameActiveStart = getActiveStartLine();
        fgColor = 0;
        bgColor = 0;
        scrMode = 0;
        blank = true;
        scanLines212 = false;
        ie0Enable = false;
        ie1Enable = false;
        vScroll = 0;
        horizontalAdjust = 0;
        verticalAdjust = 0;
        spriteSize16 = false;
        spriteMag = false;
        spritesOff = false;
        color0Solid = false;
        modeYJK = false;
        modeYAE = false;
        vramInterleaving = false;
        spritesGlobalPriority = SPRITE_MAX_PRIORITY;
        System.arraycopy(DEFAULT_PALETTE, 0, palette, 0, 16);
        cmdEngine.reset();
        updateTables();
        if (pixels == null) pixels = localPixels;
        clearScreen();
    }

    protected void clearScreen() {
        if (pixels != null)
            java.util.Arrays.fill(
                    pixels, 0, Math.min(pixels.length, TOTAL_WIDTH * TOTAL_HEIGHT), backdrop);
    }

    public int readVRAM() {
        boardRegisters.transfer(1);
        int data = vdpData;
        vKey = true;
        vdpData = vram[(vPageOffset + vAddr) & (vram.length - 1)] & 0xFF;
        vAddr = (vAddr + 1) & 0x3FFF;
        if (vAddr == 0) {
            regs[14] = (regs[14] + 1) & (vramPages - 1);
            vPageOffset = regs[14] << 14;
        }
        return data;
    }

    public void writeVRAM(int value) {
        boardRegisters.transfer(-1);
        vKey = true;
        vdpData = value & 0xFF;
        vram[(vPageOffset + vAddr) & (vram.length - 1)] = (byte) value;
        vAddr = (vAddr + 1) & 0x3FFF;
        if (vAddr == 0) {
            regs[14] = (regs[14] + 1) & (vramPages - 1);
            vPageOffset = regs[14] << 14;
        }
    }

    public int readStatus() {
        boardRegisters.transfer(1);
        int reg = regs[15] & 0x0F;
        int result;
        if (reg == 2) {
            cmdEngine.updateStatus();
            // S#2 is partly live: VR/HR/EO are signals, while CE/TR/BD and the
            // identification bits are latched in status[2]. HR spans the end and start
            // of a scanline, matching the V9938 timing used by WebMSX.
            boolean horizontalRetrace = hClock < 65 || hClock >= 320;
            result =
                    (status[2] & ~0x62)
                            | (verticalRetrace ? 0x40 : 0)
                            | (horizontalRetrace ? 0x20 : 0)
                            | (evenOdd ? 0x02 : 0);
        } else {
            result = status[reg];
        }
        switch (reg) {
            case 0:
                status[0] &= 0x5F;
                msx.clearIRQ(MSX2.INT_IE0);
                break;
            case 1:
                // FH is cleared by a status read only while IE1 is enabled. With IE1
                // disabled the chip clears it at the beginning of the following line.
                if (ie1Enable) {
                    status[1] &= 0xFE;
                    msx.clearIRQ(MSX2.INT_IE1);
                }
                break;
            case 7:
                status[7] = regs[44] = cmdEngine.readData();
                break;
        }
        vKey = true;
        return result;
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
                // On a V9938/V9958 a register write is accepted only with WriteMode=0.
                // $c0-$ff complete the two-byte control sequence but otherwise do nothing.
                if ((value & 0x40) == 0) writeRegister(value & 0x3F, aLatch);
            } else {
                vAddr = ((value & 0x3F) << 8) | aLatch;
                vAddr &= 0x3FFF;
                if ((value & 0x40) == 0) {
                    vdpData = vram[(vPageOffset + vAddr) & (vram.length - 1)] & 0xFF;
                    vAddr = (vAddr + 1) & 0x3FFF;
                    if (vAddr == 0) {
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
            int r = COLOR_3_TO_8[(pLatch >> 4) & 0x07];
            int g = COLOR_3_TO_8[value & 0x07];
            int b = COLOR_3_TO_8[pLatch & 0x07];
            palette[idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
            regs[16] = (idx + 1) & 0x0F;
        }
    }

    public void writeIndirect(int value) {
        boardRegisters.transfer(-1);
        int reg = regs[17] & 0x3F;
        if (reg != 17) writeRegister(reg, value);
        if ((regs[17] & 0x80) == 0) regs[17] = ((reg + 1) & 0x3F) | (regs[17] & 0x80);
    }

    protected void writeRegister(int reg, int value) {
        value &= 0xFF;
        int oldRegisterValue = regs[reg & 0x3F];
        regs[reg & 0x3F] = value;
        switch (reg) {
            case 0:
                ie1Enable = (value & 0x10) != 0;
                if (msx != null) {
                    if (!ie1Enable) msx.clearIRQ(MSX2.INT_IE1);
                    else if ((status[1] & 0x01) != 0) msx.setIRQ(MSX2.INT_IE1);
                }
                setScreen();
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
                if ((value & 0x04) != (oldRegisterValue & 0x04)) updateBlinking();
                setScreen();
                break;
            case 2:
            case 3:
            case 4:
            case 5:
            case 6:
            case 10:
            case 11:
                updateTables();
                break;
            case 7:
                fgColor = (value >> 4) & 0x0F;
                bgColor = value & 0x0F;
                updateBackdrop();
                break;
            case 8:
                spritesOff = (value & 0x02) != 0;
                color0Solid = (value & 0x20) != 0;
                break;
            case 9:
                scanLines212 = (value & 0x80) != 0;
                palVideo = (value & 0x02) != 0;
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
                horizontalAdjust = ((value & 0x0F) ^ 0x07) - 0x07;
                verticalAdjust = (((value >>> 4) & 0x0F) ^ 0x07) - 0x07;
                break;
            case 23:
                vScroll = value;
                break;
            case 25:
                if (isV9958()) {
                    modeYJK = (value & 0x08) != 0;
                    modeYAE = (value & 0x10) != 0;
                    setScreen();
                }
                break;
            case 26:
            case 27:
                // Hardware horizontal scrolling exists only on the V9958. The register
                // bytes remain readable on both chips, but a V9938 must not act on them.
                break;
            case 44:
                cmdEngine.writeData(value);
                break;
            case 46:
                cmdEngine.executeCommand(value);
                break;
        }
    }

    protected void updateBlinking() {
        blinkPerLine = (regs[1] & 0x04) != 0;
        if ((regs[13] >>> 4) == 0) {
            blinkEvenPage = false;
            blinkPageDuration = 0;
        } else if ((regs[13] & 0x0F) == 0) {
            blinkEvenPage = true;
            blinkPageDuration = 0;
        } else {
            blinkEvenPage = true;
            blinkPageDuration = 1;
        }
    }

    protected void clockPageBlinking() {
        if (blinkPageDuration > 0 && --blinkPageDuration == 0) {
            blinkEvenPage = !blinkEvenPage;
            blinkPageDuration = ((regs[13] >>> (blinkEvenPage ? 4 : 0)) & 0x0F) * 10;
        }
    }

    protected int setScreen() {
        int m = ((regs[0] & 0x0E) >> 1) | (regs[1] & 0x18);
        int mode;
        switch (m) {
            case 0x10:
                mode = MODE_TEXT1;
                break;
            case 0x00:
                mode = MODE_GRAPHIC1;
                break;
            case 0x01:
                mode = MODE_GRAPHIC2;
                break;
            case 0x08:
                mode = MODE_MULTICOLOR;
                break;
            case 0x02:
                mode = MODE_GRAPHIC3;
                break;
            case 0x03:
                mode = MODE_GRAPHIC4;
                break;
            case 0x04:
                mode = MODE_GRAPHIC5;
                break;
            case 0x05:
                mode = MODE_GRAPHIC6;
                break;
            case 0x07:
                mode = MODE_GRAPHIC7;
                break;
            case 0x12:
                mode = MODE_TEXT2;
                break;
            default:
                mode = scrMode;
                break;
        }
        scrMode = mode;
        updateVRAMInterleaving();
        updateTables();
        return mode;
    }

    protected void updateVRAMInterleaving() {
        boolean required = modeYJK || scrMode == MODE_GRAPHIC6 || scrMode == MODE_GRAPHIC7;
        if (required && !vramInterleaving) vramEnterInterleaving();
        else if (!required && vramInterleaving) vramExitInterleaving();
    }

    protected void vramEnterInterleaving() {
        int half = vram.length >>> 1;
        byte[] first = java.util.Arrays.copyOfRange(vram, 0, half);
        int even = 0, odd = half;
        for (int i = 0; i < vram.length; i += 2) {
            vram[i] = first[even++];
            vram[i + 1] = vram[odd++];
        }
        vramInterleaving = true;
    }

    protected void vramExitInterleaving() {
        int half = vram.length >>> 1;
        byte[] second = java.util.Arrays.copyOfRange(vram, half, vram.length);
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

    protected int getModeIndex() {
        if (scrMode <= MAXSCREEN) return scrMode;
        if (scrMode == MODE_TEXT2) return MAXSCREEN + 1;
        return 0;
    }

    protected void updateTables() {
        int mi = getModeIndex();
        if (mi >= ADDR_MASKS.length) mi = 0;
        if (vramInterleaving) {
            // G6/G7/YJK/YAE: R2 moves one bit up. A10 is always part of the
            // address mask and only A16 can select the bitmap page.
            int add = ((regs[2] & 0x3F) << 11) | 0x400;
            chrTabAddr = add & 0x10000;
            chrTabMask = add | 0x3FF;
        } else {
            int add = (regs[2] & 0x7F) << 10;
            chrTabAddr = add & (ADDR_MASKS[mi][0] << 10);
            chrTabMask = add | 0x3FF;
        }
        chrGenAddr = (regs[4] & ADDR_MASKS[mi][2]) << 11;
        chrGenMask = ((regs[4] | ~ADDR_MASKS[mi][6]) << 11) | 0x7FF;
        colTabAddr = ((regs[3] & ADDR_MASKS[mi][1]) << 6) + (regs[10] << 14);
        colTabMask = ((regs[3] | ~ADDR_MASKS[mi][5]) << 6) | 0x1C03F;
        sprTabAddr = ((regs[5] & ADDR_MASKS[mi][3]) << 7) + (regs[11] << 15);
        sprTabMask = ((regs[5] | ~ADDR_MASKS[mi][7]) << 7) | 0x1807F;
        sprGenAddr = (regs[6] & 0x3F) << 11;
        updateBackdrop();
    }

    protected void updateBackdrop() {
        if (scrMode == MODE_GRAPHIC7 && !modeYJK) {
            int r7 = regs[7] & 0xFF;
            int r = COLOR_3_TO_8[(r7 >> 2) & 0x07];
            int g = COLOR_3_TO_8[(r7 >> 5) & 0x07];
            int b = COLOR_2_TO_8[r7 & 0x03];
            backdrop = 0xFF000000 | (r << 16) | (g << 8) | b;
        } else {
            backdrop = (bgColor == 0 && !color0Solid) ? palette[0] : palette[bgColor];
            if ((backdrop & 0xFF000000) == 0) backdrop = 0xFF000000;
        }
    }

    protected int getColor(int ci) {
        if (ci == 0 && !color0Solid) return backdrop;
        return palette[ci];
    }

    protected int getSpriteColor(int ci) {
        if (scrMode == MODE_GRAPHIC7 && !modeYJK) {
            return SPRITE_PALETTE_G7[ci & 0xF];
        }
        return palette[ci & 0xF];
    }

    protected static int signed6(int value) {
        value &= 0x3F;
        return value > 31 ? value - 64 : value;
    }

    protected static int clamp5(int value) {
        return value < 0 ? 0 : (value > 31 ? 31 : value);
    }

    protected static int expand5(int value) {
        value = clamp5(value);
        // Match the V9958/WebMSX 5-bit intensity table (integer 0..255 scale).
        return value * 255 / 31;
    }
    /** Decode one V9958 YJK pixel. Four adjacent VRAM bytes share J and K. */
    protected int getYJKColor(int pixelByte, int sharedLowBits) {
        int y = (pixelByte >>> 3) & 0x1F;
        int j = signed6((sharedLowBits >>> 6) & 0x3F);
        int k = signed6(sharedLowBits & 0x3F);
        int r = expand5(y + j);
        int g = expand5(y + k);
        int b = expand5((5 * y - 2 * j - k) >> 2);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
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

    int activeH;

    protected int getActiveStartLine() {
        return (palVideo ? (scanLines212 ? 27 : 37) : (scanLines212 ? 15 : 25)) + verticalAdjust;
    }

    protected int getHorizontalInterruptLine() {
        return (regs[19] - vScroll) & 0xFF;
    }

    protected int getBitmapBase(int y, int pageBit, int lineShift) {
        int base =
                ((regs[2] & (pageBit == 0x8000 ? 0x60 : 0x20)) << (pageBit == 0x8000 ? 10 : 11))
                        + (y << lineShift);
        // R9 EO page alternance: during the even field the lower page is selected.
        if (blinkEvenPage || ((regs[9] & 0x04) != 0 && !evenOdd)) base &= ~pageBit;
        return base;
    }

    protected int getScrolledBitmapByte(int base, int byteOffset, int bytesPerChar, int pageBit) {
        if (!isV9958()) return vram[(base + byteOffset) & chrTabMask & (vram.length - 1)] & 0xFF;
        int leftChars = regs[26] & 0x3F;
        int leftInPage = leftChars & 31;
        int outputChar = byteOffset / bytesPerChar;
        int inChar = byteOffset % bytesPerChar;
        int charsBeforeWrap = leftInPage == 0 ? 32 : 32 - leftInPage;
        boolean twoPages = (regs[25] & 0x01) != 0;
        int initialBase = twoPages && leftChars < 32 ? base & ~pageBit : base;
        int wrappedBase = twoPages && leftChars >= 32 ? base & ~pageBit : base;
        int addr;
        if (outputChar < charsBeforeWrap)
            addr = initialBase + (leftInPage + outputChar) * bytesPerChar + inChar;
        else addr = wrappedBase + (outputChar - charsBeforeWrap) * bytesPerChar + inChar;
        // R2 does not only select the bitmap page. Its zero bits also mask address
        // lines (WebMSX's layoutTableAddressMask). This is essential for vertical
        // scrolling: with R2=$1f in SCREEN 8, line 256 wraps to line 0 instead of
        // exposing the second 64K VRAM bank.
        return vram[addr & chrTabMask & (vram.length - 1)] & 0xFF;
    }

    protected boolean maskScrolledPixel(int x) {
        if (!isV9958()) return false;
        int right = regs[27] & 7;
        return x < right || ((regs[25] & 0x02) != 0 && x - right < 8);
    }

    protected int getRightScrollPixels() {
        return isV9958() ? regs[27] & 7 : 0;
    }

    protected boolean isLeftMaskEnabled() {
        return isV9958() && (regs[25] & 0x02) != 0;
    }

    protected void applyLeftMask(int offset) {
        if (!isLeftMaskEnabled()) return;
        int p = offset + BORDER_X + horizontalAdjust;
        for (int i = 0; i < 8; i++) px(p + i, backdrop);
    }

    public void cycle() {
        vdpMasterCycles += 4;
        if (hClock == 0 && blinkPerLine) clockPageBlinking();
        // WebMSX samples the complete line after the middle-of-active-display CPU
        // slice (130 CPU clocks = 195 VDP dot clocks), not at HSYNC. This distinction
        // is visible to programs which change palette or scroll registers on a line.
        if (rendering && hClock == 195 && pixels != null) renderLine();

        // Left-border event (about 33 CPU clocks into the line). FH is only cleared
        // automatically here when IE1 is disabled. VR/F also change at this event.
        if (hClock == 50) {
            if (!ie1Enable) status[1] &= 0xFE;
            activeH = scanLines212 ? 212 : 192;
            if (scanLine == frameActiveStart - 1) verticalRetrace = false;
            else if (scanLine - frameActiveStart == activeH) {
                status[0] |= 0x80;
                verticalRetrace = true;
                if (ie0Enable && msx != null) msx.setIRQ(MSX2.INT_IE0);
            }
        }

        // End of active display (213 CPU clocks = 319.5 dot clocks).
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
        activeH = scanLines212 ? 212 : 192;
        int baseTopBorder = palVideo ? (scanLines212 ? 27 : 37) : (scanLines212 ? 15 : 25);
        int topBorder = baseTopBorder + verticalAdjust;
        int displayLine = scanLine - topBorder;
        // Keep the monitor's visible window fixed while R18 moves the active image
        // inside it. Deriving outY from displayLine would cancel vertical adjustment.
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
        // R18 may move the active area in either direction. Clear the complete line
        // first so the newly exposed edge is border rather than pixels from a prior
        // frame.
        renderBorderLine(offset);
        for (int i = 0; i < 256; i++) {
            spritesLinePriorities[i] = SPRITE_MAX_PRIORITY;
            spritesLineColors[i] = 0;
        }
        // On the V9958 YJK/YAE select the renderer independently of the original
        // M-bits (except in text modes). The command engine intentionally keeps the
        // underlying bitmap mode, just like WebMSX/hardware.
        boolean textMode = scrMode == MODE_TEXT1 || scrMode == MODE_TEXT2;
        if (isV9958() && modeYJK && !textMode) {
            renderGraphic7(displayLine, offset);
        } else if (isV9958() && modeYAE && !textMode) {
            // YAE without YJK selects an undefined/blank V9958 mode.
            renderBorderLine(offset);
        } else
            switch (scrMode) {
                case MODE_TEXT1:
                    renderText1(displayLine, offset);
                    break;
                case MODE_GRAPHIC1:
                    renderGraphic1(displayLine, offset);
                    break;
                case MODE_GRAPHIC2:
                    renderGraphic2(displayLine, offset);
                    break;
                case MODE_MULTICOLOR:
                    renderMulticolor(displayLine, offset);
                    break;
                case MODE_GRAPHIC3:
                    renderGraphic3(displayLine, offset);
                    break;
                case MODE_GRAPHIC4:
                    renderGraphic4(displayLine, offset);
                    break;
                case MODE_GRAPHIC5:
                    renderGraphic5(displayLine, offset);
                    break;
                case MODE_GRAPHIC6:
                    renderGraphic6(displayLine, offset);
                    break;
                case MODE_GRAPHIC7:
                    renderGraphic7(displayLine, offset);
                    break;
                case MODE_TEXT2:
                    renderText2(displayLine, offset);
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
                && offset < pixels.length) pixels[offset] = color;
    }

    protected void renderText1(int line, int offset) {
        line = (line + vScroll) & 0xFF;
        int row = line >> 3, charLine = line & 7;
        int fg = fgColor == 0 ? backdrop : palette[fgColor];
        int bg = bgColor == 0 ? backdrop : palette[bgColor];
        int p = offset + horizontalAdjust + getRightScrollPixels(), bw = BORDER_X + 8;
        for (int i = 0; i < bw; i++) px(p++, backdrop);
        for (int col = 0; col < 40; col++) {
            int ch = vram[(chrTabAddr + row * 40 + col) & chrTabMask & (vram.length - 1)] & 0xFF;
            int pat =
                    vram[(chrGenAddr + ch * 8 + charLine) & chrGenMask & (vram.length - 1)] & 0xFF;
            for (int b = 7; b >= 2; b--) px(p++, ((pat >> b) & 1) != 0 ? fg : bg);
        }
        for (int i = 0; i < bw; i++) px(p++, backdrop);
        applyLeftMask(offset);
    }

    protected void renderGraphic1(int line, int offset) {
        int spriteLine = line;
        line = (line + vScroll) & 0xFF;
        int row = line >> 3, charLine = line & 7;
        int p = offset + horizontalAdjust + getRightScrollPixels();
        for (int i = 0; i < BORDER_X; i++) px(p++, backdrop);
        for (int col = 0; col < 32; col++) {
            int ch = getScrolledBitmapByte(chrTabAddr + row * 32, col, 1, 0x8000);
            int pat =
                    vram[(chrGenAddr + ch * 8 + charLine) & chrGenMask & (vram.length - 1)] & 0xFF;
            int cb = vram[(colTabAddr + (ch >> 3)) & colTabMask & (vram.length - 1)] & 0xFF;
            int fi = (cb >> 4) & 0xF, bi = cb & 0xF;
            int fg = getColor(fi);
            int bg = getColor(bi);
            for (int b = 7; b >= 0; b--) px(p++, ((pat >> b) & 1) != 0 ? fg : bg);
        }
        for (int i = 0; i < BORDER_X; i++) px(p++, backdrop);
        renderSpritesMode1((spriteLine + vScroll) & 0xFF, offset);
        applyLeftMask(offset);
    }

    protected void renderGraphic2(int line, int offset) {
        int spriteLine = line;
        line = (line + vScroll) & 0xFF;
        int row = line >> 3, charLine = line & 7, zone = row >> 3;
        int p = offset + horizontalAdjust + getRightScrollPixels();
        for (int i = 0; i < BORDER_X; i++) px(p++, backdrop);
        for (int col = 0; col < 32; col++) {
            int ch = getScrolledBitmapByte(chrTabAddr + row * 32, col, 1, 0x8000);
            int bo = (ch + (zone << 8)) * 8 + charLine;
            int pat = vram[(chrGenAddr + bo) & chrGenMask & (vram.length - 1)] & 0xFF;
            int cb = vram[(colTabAddr + bo) & colTabMask & (vram.length - 1)] & 0xFF;
            int fi = (cb >> 4) & 0xF, bi = cb & 0xF;
            int fg = getColor(fi);
            int bg = getColor(bi);
            for (int b = 7; b >= 0; b--) px(p++, ((pat >> b) & 1) != 0 ? fg : bg);
        }
        for (int i = 0; i < BORDER_X; i++) px(p++, backdrop);
        renderSpritesMode1((spriteLine + vScroll) & 0xFF, offset);
        applyLeftMask(offset);
    }

    protected void renderMulticolor(int line, int offset) {
        int spriteLine = line;
        line = (line + vScroll) & 0xFF;
        int row = line >> 3, sub = (line >> 2) & 1;
        int cl = (row & 3) * 2 + sub;
        int p = offset + horizontalAdjust + getRightScrollPixels();
        for (int i = 0; i < BORDER_X; i++) px(p++, backdrop);
        for (int col = 0; col < 32; col++) {
            int ch = getScrolledBitmapByte(chrTabAddr + row * 32, col, 1, 0x8000);
            int cb = vram[(chrGenAddr + ch * 8 + cl) & chrGenMask & (vram.length - 1)] & 0xFF;
            int li = (cb >> 4) & 0xF, ri = cb & 0xF;
            int lc = getColor(li);
            int rc = getColor(ri);
            for (int i2 = 0; i2 < 4; i2++) px(p++, lc);
            for (int i2 = 0; i2 < 4; i2++) px(p++, rc);
        }
        for (int i = 0; i < BORDER_X; i++) px(p++, backdrop);
        renderSpritesMode1((spriteLine + vScroll) & 0xFF, offset);
        applyLeftMask(offset);
    }

    protected void renderGraphic3(int line, int offset) {
        int spriteLine = line;
        line = (line + vScroll) & 0xFF;
        int row = line >> 3, charLine = line & 7, zone = row >> 3;
        int p = offset + horizontalAdjust + getRightScrollPixels();
        for (int i = 0; i < BORDER_X; i++) px(p++, backdrop);
        for (int col = 0; col < 32; col++) {
            int ch = getScrolledBitmapByte(chrTabAddr + row * 32, col, 1, 0x8000);
            int bo = (ch + (zone << 8)) * 8 + charLine;
            int pat = vram[(chrGenAddr + bo) & chrGenMask & (vram.length - 1)] & 0xFF;
            int cb = vram[(colTabAddr + bo) & colTabMask & (vram.length - 1)] & 0xFF;
            int fi = (cb >> 4) & 0xF, bi = cb & 0xF;
            int fg = getColor(fi);
            int bg = getColor(bi);
            for (int b = 7; b >= 0; b--) px(p++, ((pat >> b) & 1) != 0 ? fg : bg);
        }
        for (int i = 0; i < BORDER_X; i++) px(p++, backdrop);
        renderSpritesMode2((spriteLine + vScroll) & 0xFF, offset);
        applyLeftMask(offset);
    }

    protected void renderGraphic4(int line, int offset) {
        int y = (line + vScroll) & 0xFF;
        int base = getBitmapBase(y, 0x8000, 7);
        int p = offset + horizontalAdjust;
        for (int i = 0; i < BORDER_X; i++) px(p++, backdrop);
        int right = regs[27] & 7;
        for (int x = 0; x < 256; x++) {
            if (maskScrolledPixel(x)) {
                px(p++, backdrop);
                continue;
            }
            int sourceX = x - right;
            int b = getScrolledBitmapByte(base, sourceX >>> 1, 4, 0x8000);
            px(p++, getColor((sourceX & 1) == 0 ? (b >>> 4) & 0xF : b & 0xF));
        }
        for (int i = 0; i < BORDER_X; i++) px(p++, backdrop);
        renderSpritesMode2(y, offset);
        applyLeftMask(offset);
    }

    protected void renderGraphic5(int line, int offset) {
        int y = (line + vScroll) & 0xFF;
        int base = getBitmapBase(y, 0x8000, 7);
        int p = offset + horizontalAdjust;
        for (int i = 0; i < BORDER_X; i++) px(p++, backdrop);
        int right = regs[27] & 7;
        for (int x = 0; x < 256; x++) {
            if (maskScrolledPixel(x)) {
                px(p++, backdrop);
                continue;
            }
            int sourcePixel = (x - right) << 1;
            int b = getScrolledBitmapByte(base, sourcePixel >>> 2, 4, 0x8000);
            int shift = 6 - ((sourcePixel & 3) << 1);
            px(p++, getColor((b >>> shift) & 3));
        }
        for (int i = 0; i < BORDER_X; i++) px(p++, backdrop);
        renderSpritesMode2(y, offset);
        applyLeftMask(offset);
    }

    protected void renderGraphic6(int line, int offset) {
        // R23 is an 8-bit vertical scroll register. The displayed line wraps at
        // 256 in every mode; R2/EO select which 64K page supplies those 256 lines.
        int y = (line + vScroll) & 0xFF;
        int base = getBitmapBase(y, 0x10000, 8);
        int p = offset + horizontalAdjust;
        for (int i = 0; i < BORDER_X; i++) px(p++, backdrop);
        int right = regs[27] & 7;
        for (int x = 0; x < 256; x++) {
            if (maskScrolledPixel(x)) {
                px(p++, backdrop);
                continue;
            }
            int sourceX = x - right;
            int b = getScrolledBitmapByte(base, sourceX, 8, 0x10000);
            // The native mode is 512 pixels wide. JEMU's monitor is 256 pixels wide,
            // therefore select every even source pixel (the high nibble) consistently.
            px(p++, getColor((b >> 4) & 0xF));
        }
        for (int i = 0; i < BORDER_X; i++) px(p++, backdrop);
        renderSpritesMode2((line + vScroll) & 0xFF, offset);
        applyLeftMask(offset);
    }

    protected void renderGraphic7(int line, int offset) {
        int y = (line + vScroll) & 0xFF;
        int base = getBitmapBase(y, 0x10000, 8);
        int yjkShift = modeYJK ? 4 : 0;
        int p = offset + horizontalAdjust;
        for (int i = 0; i < BORDER_X + yjkShift; i++) px(p++, backdrop);
        if (modeYJK) {
            int right = regs[27] & 7;
            for (int x = 0; x < 256; x++) {
                int sourceX = x - right;
                if (sourceX < 0 || ((regs[25] & 0x02) != 0 && sourceX < 8)) {
                    px(p++, backdrop);
                    continue;
                }
                int groupX = sourceX & ~3;
                int b0 = getScrolledBitmapByte(base, groupX, 8, 0x10000);
                int b1 = getScrolledBitmapByte(base, groupX + 1, 8, 0x10000);
                int b2 = getScrolledBitmapByte(base, groupX + 2, 8, 0x10000);
                int b3 = getScrolledBitmapByte(base, groupX + 3, 8, 0x10000);
                int shared = ((b3 & 7) << 9) | ((b2 & 7) << 6) | ((b1 & 7) << 3) | (b0 & 7);
                int[] group = {b0, b1, b2, b3};
                int value = group[sourceX & 3];
                // YAE (SCREEN 10/11): bit 3 selects a normal 16-colour palette entry.
                px(
                        p++,
                        modeYAE && (value & 0x08) != 0
                                ? palette[(value >>> 4) & 0x0F]
                                : getYJKColor(value, shared));
            }
        } else {
            int right = regs[27] & 7;
            for (int x = 0; x < 256; x++) {
                if (maskScrolledPixel(x)) {
                    px(p++, backdrop);
                    continue;
                }
                int value = getScrolledBitmapByte(base, x - right, 8, 0x10000);
                int g = COLOR_3_TO_8[(value >> 5) & 7];
                int r = COLOR_3_TO_8[(value >> 2) & 7];
                int bl = COLOR_2_TO_8[value & 3];
                px(p++, 0xFF000000 | (r << 16) | (g << 8) | bl);
            }
        }
        for (int i = 0; i < BORDER_X - yjkShift; i++) px(p++, backdrop);
        renderSpritesMode2((line + vScroll) & 0xFF, offset);
        applyLeftMask(offset);
    }

    protected void renderText2(int line, int offset) {
        line = (line + vScroll) & 0xFF;
        int row = line >> 3, charLine = line & 7;
        int p = offset + horizontalAdjust + getRightScrollPixels(), bw = BORDER_X + 8;
        for (int i = 0; i < bw; i++) px(p++, backdrop);
        for (int col = 0; col < 80; col++) {
            int ch = vram[(chrTabAddr + row * 80 + col) & chrTabMask & (vram.length - 1)] & 0xFF;
            int pat =
                    vram[(chrGenAddr + ch * 8 + charLine) & chrGenMask & (vram.length - 1)] & 0xFF;
            boolean blink = false;
            if (blinkEvenPage) {
                int attr =
                        vram[(colTabAddr + row * 10 + (col >>> 3)) & colTabMask & (vram.length - 1)]
                                & 0xFF;
                blink = ((attr >>> (7 - (col & 7))) & 1) != 0;
            }
            int colorCode = blink ? regs[12] : regs[7];
            int fi = (colorCode >>> 4) & 15, bi = colorCode & 15;
            int fg = blink ? palette[fi] : getColor(fi);
            int bg = blink ? palette[bi] : getColor(bi);
            for (int b = 7; b >= 3; b -= 2) px(p++, ((pat >> b) & 1) != 0 ? fg : bg);
        }
        for (int i = 0; i < bw; i++) px(p++, backdrop);
        applyLeftMask(offset);
    }

    /*
     * Sprite Mode 1 (GRAPHIC1, GRAPHIC2, MULTICOLOR)
     * Following wmsx renderSpritesLineMode1 + paintSpriteMode1 exactly.
     */
    protected void renderSpritesMode1(int line, int offset) {
        if (spritesOff || blank) return;

        int spriteSizePx = spriteSize16 ? 16 : 8;
        int magShift = spriteMag ? 1 : 0;
        int totalSize = spriteSizePx << magShift;

        spritesGlobalPriority -= 32;

        int visCount = 0;
        int[] visList = new int[32];
        int lastScanned = -1;

        for (int s = 0; s < 32; s++) {
            int satAddr = (sprTabAddr + s * 4) & (vram.length - 1);
            int y = vram[satAddr] & 0xFF;
            if (y == 208) break;
            lastScanned = s;

            int sprOfs = (line - y - 1) & 255;
            if (sprOfs >= totalSize) continue;

            if (visCount < 32) visList[visCount] = s;
            visCount++;
        }

        if (visCount > 4 && (status[0] & 0x40) == 0) {
            status[0] = (status[0] & 0xA0) | visList[4] | 0x40;
        }
        if (lastScanned >= 0 && visCount <= 4 && (status[0] & 0x40) == 0) {
            if (lastScanned > (status[0] & 0x1F))
                status[0] = (status[0] & 0xE0) | (lastScanned & 0x1F);
        }

        boolean collision = false;
        int renderCount = Math.min(visCount, 4);

        for (int i = 0; i < renderCount; i++) {
            int s = visList[i];
            int satAddr = (sprTabAddr + s * 4) & (vram.length - 1);
            int y = vram[satAddr] & 0xFF;
            int attr = vram[(satAddr + 3) & (vram.length - 1)] & 0xFF;
            int ci = attr & 0x0F;

            // Skip entire sprite if color 0 and not color0Solid
            if (ci == 0 && !color0Solid) continue;

            int x = vram[(satAddr + 1) & (vram.length - 1)] & 0xFF;
            if ((attr & 0x80) != 0) {
                x -= 32;
                if (x <= -totalSize) continue;
            }

            int pn = vram[(satAddr + 2) & (vram.length - 1)] & 0xFF;
            int sprOfs = (line - y - 1) & 255;
            int patLine = sprOfs >>> magShift;
            if (spriteSize16) pn &= 0xFC;

            int pattern;
            if (spriteSize16) {
                pattern =
                        (vram[(sprGenAddr + pn * 8 + patLine) & (vram.length - 1)] & 0xFF) << 8
                                | (vram[(sprGenAddr + pn * 8 + patLine + 16) & (vram.length - 1)]
                                        & 0xFF);
            } else {
                pattern = vram[(sprGenAddr + pn * 8 + patLine) & (vram.length - 1)] & 0xFF;
            }

            int sc = getSpriteColor(ci);
            long priority = spritesGlobalPriority + s;

            // Clipping
            int clipRight = (x <= 256 - totalSize) ? 0 : x - (256 - totalSize);
            int visWidth = (x >= 0) ? totalSize : totalSize + x;
            int startX = x + totalSize - visWidth;
            int bufPos = offset + BORDER_X + horizontalAdjust + getRightScrollPixels() + startX;

            for (int c = visWidth - 1; c >= clipRight; c--, startX++, bufPos++) {
                if (((pattern >>> (c >>> magShift)) & 1) != 0) {
                    if (spritesLinePriorities[startX] < priority) {
                        // Higher-priority sprite already here
                        if (visCount <= 4) collision = true;
                    } else {
                        spritesLinePriorities[startX] = (int) priority;
                        spritesLineColors[startX] = ci;
                        if (ci != 0) {
                            px(bufPos, sc);
                        }
                    }
                }
            }
        }

        if (collision) status[0] |= 0x20;
    }

    /*
     * Sprite Mode 2 (GRAPHIC3-7)
     *
     * Follows wmsx renderSpritesLineMode2 + paintSpriteMode2 + paintSpriteMode2CC exactly.
     *
     * Critical CC behavior from reference:
     *   paintSpriteMode2CC: for each pattern bit set:
     *     existingPri = spritesLinePriorities[x]
     *     if existingPri < groupPriority:
     *       skip (higher priority group owns this pixel)
     *     else if existingPri == groupPriority:
     *       combinedColor = thisColor | existingColor  (OR)
     *     else:  (existingPri > groupPriority, i.e. no sprite here yet or lower priority)
     *       set priority to groupPriority
     *       combinedColor = thisColor  (just this sprite's color, no OR)
     *     spritesLineColors[x] = combinedColor
     *     paint combinedColor
     */
    protected void renderSpritesMode2(int line, int offset) {
        if (spritesOff || blank) return;

        int spriteSizePx = spriteSize16 ? 16 : 8;
        int magShift = spriteMag ? 1 : 0;
        int totalSize = spriteSizePx << magShift;
        int termY = scanLines212 ? 216 : 208;
        int colorBase = sprTabAddr - 0x200;

        spritesGlobalPriority -= 32;

        int visCount = 0;
        int[] visList = new int[32];
        int lastScanned = -1;

        for (int s = 0; s < 32; s++) {
            int satAddr = (sprTabAddr + s * 4) & (vram.length - 1);
            int y = vram[satAddr] & 0xFF;
            if (y == termY) break;
            lastScanned = s;

            int sprOfs = (line - y - 1) & 255;
            if (sprOfs >= totalSize) continue;

            if (visCount < 32) visList[visCount] = s;
            visCount++;
        }

        if (visCount > 8 && (status[0] & 0x40) == 0) {
            status[0] = (status[0] & 0xA0) | visList[8] | 0x40;
        }
        if (lastScanned >= 0 && visCount <= 8 && (status[0] & 0x40) == 0) {
            if (lastScanned > (status[0] & 0x1F))
                status[0] = (status[0] & 0xE0) | (lastScanned & 0x1F);
        }

        boolean collision = false;
        int renderCount = Math.min(visCount, 8);

        // k tracks the current priority group (set by non-CC sprites)
        int k = SPRITE_MAX_PRIORITY;

        for (int i = 0; i < renderCount; i++) {
            int s = visList[i];
            int satAddr = (sprTabAddr + s * 4) & (vram.length - 1);
            int y = vram[satAddr] & 0xFF;

            int sprOfs = (line - y - 1) & 255;
            int patLine = sprOfs >>> magShift;

            // Per-line color byte
            int la = vram[(colorBase + s * 16 + patLine) & (vram.length - 1)] & 0xFF;
            int ci = la & 0x0F;
            boolean isCC = (la & 0x40) != 0;
            boolean isIC = (la & 0x20) != 0;

            // CC without prior non-CC: invisible
            if (isCC) {
                if (k == SPRITE_MAX_PRIORITY) continue;
            } else {
                // Non-CC sprite sets new priority group
                k = (int) (spritesGlobalPriority + s);
            }

            // Skip if color 0 and not color0Solid
            if (ci == 0 && !color0Solid) continue;

            int x = vram[(satAddr + 1) & (vram.length - 1)] & 0xFF;
            // EC from color table, not from SAT
            if ((la & 0x80) != 0) {
                x -= 32;
                if (x <= -totalSize) continue;
            }

            int pn = vram[(satAddr + 2) & (vram.length - 1)] & 0xFF;
            if (spriteSize16) pn &= 0xFC;

            int pattern;
            if (spriteSize16) {
                pattern =
                        (vram[(sprGenAddr + pn * 8 + patLine) & (vram.length - 1)] & 0xFF) << 8
                                | (vram[(sprGenAddr + pn * 8 + patLine + 16) & (vram.length - 1)]
                                        & 0xFF);
            } else {
                pattern = vram[(sprGenAddr + pn * 8 + patLine) & (vram.length - 1)] & 0xFF;
            }

            // Clipping
            int clipRight = (x <= 256 - totalSize) ? 0 : x - (256 - totalSize);
            int visWidth = (x >= 0) ? totalSize : totalSize + x;
            int startX = x + totalSize - visWidth;
            int bufPos = offset + BORDER_X + horizontalAdjust + getRightScrollPixels() + startX;

            if (isCC) {
                // CC sprite: combine colors within the same priority group
                for (int c = visWidth - 1; c >= clipRight; c--, startX++, bufPos++) {
                    if (((pattern >>> (c >>> magShift)) & 1) != 0) {
                        int existPri = spritesLinePriorities[startX];
                        if (existPri < k) {
                            // Higher-priority group owns this pixel, skip
                        } else if (existPri == k) {
                            // Same group: OR colors
                            int combined = ci | spritesLineColors[startX];
                            spritesLineColors[startX] = combined;
                            px(bufPos, getSpriteColor(combined));
                        } else {
                            // No sprite at this pixel yet (or lower priority group)
                            // CC sprite claims the pixel for its group
                            spritesLinePriorities[startX] = k;
                            spritesLineColors[startX] = ci;
                            px(bufPos, getSpriteColor(ci));
                        }
                    }
                }
            } else {
                // Non-CC sprite
                for (int c = visWidth - 1; c >= clipRight; c--, startX++, bufPos++) {
                    if (((pattern >>> (c >>> magShift)) & 1) != 0) {
                        if (spritesLinePriorities[startX] < k) {
                            // Higher-priority sprite already here: collision
                            if (!isIC && visCount <= 8) collision = true;
                        } else {
                            // This sprite takes the pixel
                            spritesLinePriorities[startX] = k;
                            spritesLineColors[startX] = ci;
                            px(bufPos, getSpriteColor(ci));
                        }
                    }
                }
            }
        }

        if (collision) status[0] |= 0x20;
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

    public int getScreenMode() {
        return scrMode;
    }

    public long getVDPCycles() {
        return vdpMasterCycles;
    }

    public int[] getPalette() {
        return palette;
    }
}
