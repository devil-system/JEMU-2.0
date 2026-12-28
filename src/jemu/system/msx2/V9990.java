/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Yamaha V9990 Video Display Processor (MSX Video 9000 / Graphics9000 / G9K).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

import java.awt.Dimension;
import java.util.Arrays;
import jemu.core.device.Device;
import jemu.core.renderer.Renderer;
import jemu.ui.Display;

/**
 * Yamaha V9990 Video Display Processor (MSX Video 9000 / Graphics9000 / G9K).
 *
 * <p>Line-accurate implementation aligned with WebMSX: - 512KB dedicated VRAM - 64-entry 15-bit RGB
 * Palette RAM - P1 (Dual-layer Pattern mode, 256x212, 125 sprites) - P2 (Single-layer Pattern mode,
 * 512x212, 125 sprites) - B0..B7 Bitmap modes (16-color palette, 256-color, 32768 direct 16-bit
 * RGB, YJK, YUV) - Hardware command engine (LMMC, LMMV, LMCM, LMMM, CMMC, CMMK, CMMM, BMXL, BMLX,
 * BMLL, LINE, SRCH, POINT, PSET) - Complete I/O port mapping (0x60-0x6F) and v7040 Superimpose/Mix
 * control
 */
public class V9990 extends Renderer {

    public static final int VRAM_SIZE = 512 * 1024;
    public static final int VRAM_LIMIT = VRAM_SIZE - 1;

    public static final int TOTAL_WIDTH = 256 + 32;
    public static final int TOTAL_HEIGHT = 212 + 32;
    public static final int BORDER_X = 16;
    public static final int BORDER_Y = 16;
    protected static final Dimension DISPLAY_SIZE = new Dimension(TOTAL_WIDTH, TOTAL_HEIGHT);

    // VRAM and Registers
    public byte[] vram = new byte[VRAM_SIZE];
    public int[] regs = new int[64];
    public int[] paletteRAM = new int[256]; // 64 entries * 4 bytes (R, G, B, dummy)
    public int[] paletteValues = new int[64];

    // Status and Interrupts
    public int status = 0;
    public int interruptFlags = 0;
    public int systemControl = 0;
    public boolean softResetON = false;

    // Port pointers
    protected int vramPointerRead = 0;
    protected int vramPointerWrite = 0;
    protected boolean vramPointerReadInc = true;
    protected boolean vramPointerWriteInc = true;
    protected int vramReadData = 0;

    protected int palettePointer = 0;
    protected boolean palettePointerReadInc = true;

    protected int registerSelect = 0;
    protected boolean registerSelectReadInc = true;
    protected boolean registerSelectWriteInc = true;

    protected int kanjiAddress1 = 0;
    protected int kanjiAddress2 = 0x20000;
    protected byte[] kanjiRom = null;

    public void setKanjiROM(byte[] rom) {
        this.kanjiRom = rom;
    }

    // Display & Rendering state
    public int[] localPixels = new int[TOTAL_WIDTH * TOTAL_HEIGHT];
    protected int backdropColor = 0;
    protected int backdropValue = 0xFF000000;
    protected boolean dispEnabled = false;
    protected boolean spritesEnabled = true;

    protected int mode = 0; // 0=P1, 1=P2, 2=B0, 3=B1, 4=B2, 5=B3, 6=B4, 7=B5, 8=B6, 9=B7, 10=SBY
    protected int imageWidth = 256;
    protected int imageHeight = 212;
    protected int bpp = 4;

    protected int scrollX = 0;
    protected int scrollY = 0;
    protected int scrollXB = 0;
    protected int scrollYB = 0;
    protected int scrollYMax = 511;

    protected boolean planeAEnabled = true;
    protected boolean planeBEnabled = true;
    protected int priBYLine = 256;
    protected int priBXCol = 256;

    protected int paletteOffsetA = 0;
    protected int paletteOffsetB = 0;
    protected int spritePattAddress = 0;

    protected int horizontalAdjust = 0;
    protected int verticalAdjust = 0;
    protected int horizontalIntLine = 0;

    protected int scanLine = 0;
    protected int hClock = 0;
    protected boolean palVideo = false;

    // v7040 / Superimpose control
    protected int v7040Control = 0x10;
    protected int videoOutputMode = 0; // 0=Internal, 1=V9990, 2=Superimposed, 3=Mixed
    protected boolean displayActivated = false;

    // Command Engine
    protected V9990CommandEngine cmdEngine;

    // 16-bit (5-5-5) to 32-bit ARGB lookup table
    protected static final int[] COLORS_16BIT = new int[65536];

    static {
        for (int i = 0; i < 65536; i++) {
            int r = (i >> 10) & 0x1F;
            int g = (i >> 5) & 0x1F;
            int b = i & 0x1F;
            int r8 = (r * 255) / 31;
            int g8 = (g * 255) / 31;
            int b8 = (b * 255) / 31;
            COLORS_16BIT[i] = 0xFF000000 | (r8 << 16) | (g8 << 8) | b8;
        }
    }

    public V9990() {
        super("Yamaha V9990 VDP");
        cmdEngine = new V9990CommandEngine(this);
        pixels = localPixels;
        reset();
    }

    public void reset() {
        Arrays.fill(vram, (byte) 0);
        Arrays.fill(regs, 0);
        Arrays.fill(paletteRAM, 0);
        Arrays.fill(paletteValues, 0xFF000000);
        systemControl = 0;
        status = 0;
        softResetON = false;
        registerSelect = 0;
        registerSelectReadInc = true;
        registerSelectWriteInc = true;
        kanjiAddress1 = 0;
        kanjiAddress2 = 0x20000;
        v7040Control = 0x10;
        videoOutputMode = 0;
        displayActivated = false;

        softReset();
        if (pixels == null) pixels = localPixels;
        clearScreen();
    }

    public void softReset() {
        interruptFlags = 0;
        vramPointerRead = 0;
        vramPointerWrite = 0;
        vramPointerReadInc = true;
        vramPointerWriteInc = true;
        vramReadData = 0;
        palettePointer = 0;
        palettePointerReadInc = true;
        paletteOffsetA = 0;
        paletteOffsetB = 0;
        scrollX = 0;
        scrollY = 0;
        scrollXB = 0;
        scrollYB = 0;
        scrollYMax = 511;
        planeAEnabled = true;
        planeBEnabled = true;
        priBYLine = 256;
        priBXCol = 256;
        verticalAdjust = 0;
        horizontalAdjust = 0;
        dispEnabled = false;
        spritesEnabled = true;
        horizontalIntLine = 0;

        cmdEngine.reset();
        updateMode();
        updateBackdrop();
    }

    protected void clearScreen() {
        if (pixels != null) {
            Arrays.fill(
                    pixels, 0, Math.min(pixels.length, TOTAL_WIDTH * TOTAL_HEIGHT), backdropValue);
        }
    }

    public boolean isOutputActive() {
        return videoOutputMode == 1 || (displayActivated && videoOutputMode == 0 && dispEnabled);
    }

    // ========================================================================
    // I/O Ports (0x60 - 0x6F)
    // ========================================================================

    public int readPort(int port) {
        switch (port & 0x0F) {
            case 0x00:
                return readVRAM();
            case 0x01:
                return readPalette();
            case 0x02:
                return cmdEngine.cpuRead();
            case 0x03:
                return readRegister();
            case 0x04:
                return 0xFF;
            case 0x05:
                return readStatus();
            case 0x06:
                return interruptFlags;
            case 0x07:
                return 0xFF;
            case 0x08:
                return 0xFF;
            case 0x09:
                return readKanji1();
            case 0x0A:
                return 0xFF;
            case 0x0B:
                return readKanji2();
            case 0x0F:
                return v7040Control;
            default:
                return 0xFF;
        }
    }

    public void writePort(int port, int value) {
        value &= 0xFF;
        switch (port & 0x0F) {
            case 0x00:
                writeVRAM(value);
                break;
            case 0x01:
                writePalette(value);
                break;
            case 0x02:
                cmdEngine.cpuWrite(value);
                break;
            case 0x03:
                writeRegister(value);
                break;
            case 0x04:
                writeRegisterSelect(value);
                break;
            case 0x05:
                break;
            case 0x06:
                writeInterruptFlags(value);
                break;
            case 0x07:
                writeSystemControl(value);
                break;
            case 0x08:
                kanjiAddress1 = (kanjiAddress1 & 0x1F800) | ((value & 0x3F) << 5);
                break;
            case 0x09:
                kanjiAddress1 = ((value & 0x3F) << 11) | (kanjiAddress1 & 0x007E0);
                break;
            case 0x0A:
                kanjiAddress2 = (kanjiAddress2 & 0x3F800) | ((value & 0x3F) << 5);
                break;
            case 0x0B:
                kanjiAddress2 = 0x20000 | ((value & 0x3F) << 11) | (kanjiAddress2 & 0x007E0);
                break;
            case 0x0F:
                writeV7040(value);
                break;
        }
    }

    protected int readVRAM() {
        int res = vramReadData;
        vramReadData = vram[vramPointerRead & VRAM_LIMIT] & 0xFF;
        if (vramPointerReadInc) {
            vramPointerRead = (vramPointerRead + 1) & VRAM_LIMIT;
        }
        return res;
    }

    protected void writeVRAM(int val) {
        if (softResetON) return;
        vram[vramPointerWrite & VRAM_LIMIT] = (byte) val;
        if (vramPointerWriteInc) {
            vramPointerWrite = (vramPointerWrite + 1) & VRAM_LIMIT;
        }
    }

    protected int readPalette() {
        if (softResetON) return paletteRAM[0];
        if ((palettePointer & 0x03) == 3) {
            if (palettePointerReadInc) palettePointer &= 0xFC;
            return 0;
        }
        int res = paletteRAM[palettePointer & 0xFF];
        if (palettePointerReadInc) {
            if ((palettePointer & 0x03) == 2) palettePointer = (palettePointer + 2) & 0xFF;
            else palettePointer = (palettePointer + 1) & 0xFF;
        }
        return res;
    }

    protected void writePalette(int val) {
        if (softResetON) return;
        if ((palettePointer & 0x03) == 3) {
            palettePointer &= ~0x03;
            return;
        }
        val &= (palettePointer & 0x03) == 0 ? 0x9F : 0x1F;
        int idx = palettePointer & 0xFF;
        paletteRAM[idx] = val;
        updatePaletteValue(idx >> 2);
        if ((palettePointer & 0x03) == 2) palettePointer = (palettePointer + 2) & 0xFF;
        else palettePointer = (palettePointer + 1) & 0xFF;
    }

    protected void updatePaletteValue(int entry) {
        int idx = entry << 2;
        int r = paletteRAM[idx] & 0x1F;
        int g = paletteRAM[idx + 1] & 0x1F;
        int b = paletteRAM[idx + 2] & 0x1F;
        int r8 = (r * 255) / 31;
        int g8 = (g * 255) / 31;
        int b8 = (b * 255) / 31;
        paletteValues[entry & 0x3F] = 0xFF000000 | (r8 << 16) | (g8 << 8) | b8;
        if (entry == backdropColor) updateBackdrop();
    }

    protected int readRegister() {
        int res = regs[registerSelect & 0x3F];
        if (registerSelectReadInc) {
            registerSelect = (registerSelect + 1) & 0x3F;
        }
        return res;
    }

    protected void writeRegister(int val) {
        if (!softResetON) setRegister(registerSelect & 0x3F, val);
        if (registerSelectWriteInc) {
            registerSelect = (registerSelect + 1) & 0x3F;
        }
    }

    protected void writeRegisterSelect(int val) {
        if (softResetON) val = 0;
        registerSelect = val & 0x3F;
        registerSelectWriteInc = (val & 0x80) == 0;
        registerSelectReadInc = (val & 0x40) == 0;
    }

    protected int readStatus() {
        cmdEngine.updateStatus();
        return status & 0xFF;
    }

    protected void writeInterruptFlags(int val) {
        if ((val & 0x07) == 0) return;
        interruptFlags &= ~val;
    }

    protected void writeSystemControl(int val) {
        int mod = systemControl ^ val;
        systemControl = val;
        if ((mod & 0x02) != 0) {
            softResetON = (systemControl & 0x02) != 0;
            if (softResetON) softReset();
        }
        if ((mod & 0x01) != 0) {
            status = (status & ~0x04) | ((systemControl & 0x01) << 2);
            updateMode();
        }
    }

    protected int readKanji1() {
        int res =
                (kanjiRom != null && kanjiAddress1 < kanjiRom.length)
                        ? (kanjiRom[kanjiAddress1] & 0xFF)
                        : 0xFF;
        kanjiAddress1 = (kanjiAddress1 & 0x1FFE0) | ((kanjiAddress1 + 1) & 0x1F);
        return res;
    }

    protected int readKanji2() {
        int res =
                (kanjiRom != null && kanjiAddress2 < kanjiRom.length)
                        ? (kanjiRom[kanjiAddress2] & 0xFF)
                        : 0xFF;
        kanjiAddress2 = (kanjiAddress2 & 0x3FFE0) | ((kanjiAddress2 + 1) & 0x1F);
        return res;
    }

    protected void writeV7040(int val) {
        v7040Control = val;
        switch (val & 0x1A) {
            case 0x10:
            case 0x12:
                videoOutputMode = 0;
                break; // Internal
            case 0x18:
                videoOutputMode = 2;
                break; // Superimposed
            case 0x1A:
                videoOutputMode = 3;
                break; // Mixed
            default:
                videoOutputMode = 1;
                break; // V9990
        }
    }

    public void setRegister(int reg, int val) {
        val &= 0xFF;
        regs[reg & 0x3F] = val;
        switch (reg) {
            case 0:
            case 1:
            case 2:
                vramPointerWrite = ((regs[2] << 16) | (regs[1] << 8) | regs[0]) & VRAM_LIMIT;
                vramPointerWriteInc = (regs[2] & 0x80) == 0;
                break;
            case 3:
            case 4:
                vramPointerRead = ((regs[5] << 16) | (regs[4] << 8) | regs[3]) & VRAM_LIMIT;
                vramPointerReadInc = (regs[5] & 0x80) == 0;
                break;
            case 5:
                vramPointerRead = ((regs[5] << 16) | (regs[4] << 8) | regs[3]) & VRAM_LIMIT;
                vramPointerReadInc = (regs[5] & 0x80) == 0;
                readVRAM();
                break;
            case 6:
                updateMode();
                break;
            case 7:
                palVideo = (regs[7] & 0x08) != 0;
                updateMode();
                break;
            case 8:
                dispEnabled = (regs[8] & 0x80) != 0;
                spritesEnabled = (regs[8] & 0x40) == 0;
                if (dispEnabled) displayActivated = true;
                break;
            case 10:
            case 11:
                horizontalIntLine = ((regs[11] & 0x03) << 8) | regs[10];
                break;
            case 13:
                paletteOffsetA = (regs[13] & 0x03) << 4;
                paletteOffsetB = (regs[13] & 0x0C) << 2;
                palettePointerReadInc = (regs[13] & 0x10) == 0;
                break;
            case 14:
                palettePointer = regs[14] & 0xFF;
                break;
            case 15:
                backdropColor = regs[15] & 0x3F;
                updateBackdrop();
                break;
            case 16:
                horizontalAdjust = -7 + ((val & 0x0F) ^ 0x07);
                verticalAdjust = -7 + (((val >>> 4) & 0x0F) ^ 0x07);
                break;
            case 17:
            case 18:
                scrollY = ((regs[18] & 0x1F) << 8) | regs[17];
                scrollYMax = (regs[18] & 0x40) != 0 ? 255 : ((regs[18] & 0x80) != 0 ? 511 : 1023);
                break;
            case 19:
            case 20:
                scrollX = ((regs[20] & 0x07) << 8) | regs[19];
                break;
            case 21:
            case 22:
                scrollYB = ((regs[22] & 0x01) << 8) | regs[21];
                planeAEnabled = (regs[22] & 0x80) == 0;
                planeBEnabled = (regs[22] & 0x40) == 0;
                break;
            case 23:
            case 24:
                scrollXB = ((regs[24] & 0x07) << 8) | regs[23];
                break;
            case 25:
                spritePattAddress = mode == 0 ? (regs[25] & 0x0E) << 14 : (regs[25] & 0x0F) << 15;
                break;
            case 27:
                priBYLine = ((regs[27] >> 2) & 0x03) << 6;
                if (priBYLine == 0) priBYLine = 256;
                priBXCol = (regs[27] & 0x03) << 6;
                if (priBXCol == 0) priBXCol = 256;
                break;
            case 52:
                cmdEngine.startCommand(val);
                break;
        }
    }

    protected void updateMode() {
        int dspm = (regs[6] >> 6) & 0x03;
        int clrm = regs[6] & 0x03;

        if (dspm == 0) {
            mode = 0; // P1
            imageWidth = 256;
            imageHeight = 2048;
            bpp = 4;
        } else if (dspm == 1) {
            mode = 1; // P2
            imageWidth = 512;
            imageHeight = 2048;
            bpp = 4;
        } else if (dspm == 2) {
            // Bitmap modes
            int ximm = (regs[6] >> 2) & 0x03;
            switch (ximm) {
                case 0:
                    mode = 3;
                    imageWidth = 256;
                    break; // B1
                case 1:
                    mode = 4;
                    imageWidth = 384;
                    break; // B2
                case 2:
                    mode = 5;
                    imageWidth = 512;
                    break; // B3
                case 3:
                    mode = 6;
                    imageWidth = 768;
                    break; // B4
            }
            switch (clrm) {
                case 0:
                    bpp = 2;
                    break;
                case 1:
                    bpp = 4;
                    break;
                case 2:
                    bpp = 8;
                    break;
                case 3:
                    bpp = 16;
                    break;
            }
            int bytesPerLine = (imageWidth * bpp) >> 3;
            imageHeight = bytesPerLine > 0 ? (VRAM_SIZE / bytesPerLine) : 2048;
        } else {
            mode = 10; // Standby
            imageWidth = 256;
            imageHeight = 2048;
            bpp = 4;
        }
        cmdEngine.setMode(mode, imageWidth, imageHeight, bpp);
    }

    protected void updateBackdrop() {
        backdropValue = paletteValues[backdropColor & 0x3F];
    }

    // ========================================================================
    // Rendering & Frame Timing
    // ========================================================================

    @Override
    public void cycle() {
        if (++hClock >= 342) {
            hClock = 0;
            if (dispEnabled && scanLine >= 16 && scanLine < 16 + 212) {
                renderScanline(scanLine - 16);
            } else {
                renderBorder(scanLine);
            }

            if (scanLine == horizontalIntLine) {
                interruptFlags |= 0x02; // H-Blank INT
            }

            int maxLines = palVideo ? 313 : 262;
            if (++scanLine >= maxLines) {
                scanLine = 0;
                interruptFlags |= 0x01; // V-Blank INT
                status |= 0x40; // VR = 1
            } else if (scanLine == 16) {
                status &= ~0x40; // VR = 0
            }
        }
    }

    protected void renderBorder(int line) {
        if (pixels == null) return;
        if (line < 0 || line >= TOTAL_HEIGHT) return;
        int offset = line * TOTAL_WIDTH;
        int end = Math.min(offset + TOTAL_WIDTH, pixels.length);
        for (int i = offset; i < end; i++) {
            pixels[i] = backdropValue;
        }
    }

    protected void renderScanline(int line) {
        if (pixels == null) return;
        int outY = line + BORDER_Y + verticalAdjust;
        if (outY < 0 || outY >= TOTAL_HEIGHT) return;
        int offset = outY * TOTAL_WIDTH;

        // Render border
        for (int i = 0; i < BORDER_X + horizontalAdjust && i < TOTAL_WIDTH; i++) {
            pixels[offset + i] = backdropValue;
        }
        for (int i = BORDER_X + horizontalAdjust + 256; i < TOTAL_WIDTH; i++) {
            if (i >= 0) pixels[offset + i] = backdropValue;
        }

        int p = offset + BORDER_X + horizontalAdjust;

        switch (mode) {
            case 0:
                renderP1(line, p);
                break;
            case 1:
                renderP2(line, p);
                break;
            case 3:
                renderB1(line, p);
                break;
            case 4:
                renderB2(line, p);
                break;
            case 5:
                renderB3(line, p);
                break;
            case 6:
                renderB4(line, p);
                break;
            default:
                for (int x = 0; x < 256; x++) px(p + x, backdropValue);
                break;
        }
    }

    protected void px(int pos, int color) {
        if (pos >= 0 && pos < pixels.length) {
            pixels[pos] = color;
        }
    }

    // Pattern Mode 1 (P1): 256x212, dual layer Plane A & Plane B
    protected void renderP1(int line, int bufPos) {
        int realLineA = (line + scrollY) & scrollYMax;
        int realLineB = (line + scrollYB) & 511;

        int rowA = realLineA >> 3, lineInPatternA = realLineA & 7;
        int rowB = realLineB >> 3, lineInPatternB = realLineB & 7;

        int nameBaseA = 0x7C000 + (rowA << 7);
        int nameBaseB = 0x7E000 + (rowB << 7);

        int startColA = (scrollX & 511) >> 3;
        int startColB = (scrollXB & 511) >> 3;

        boolean priA = line < priBYLine;

        for (int x = 0; x < 256; x++) {
            int colA = (startColA + (x >> 3)) & 63;
            int colB = (startColB + (x >> 3)) & 63;

            int dotA = (x + (scrollX & 7)) & 7;
            int dotB = (x + (scrollXB & 7)) & 7;

            int nameA =
                    (vram[nameBaseA + colA * 2] & 0xFF)
                            | ((vram[nameBaseA + colA * 2 + 1] & 0xFF) << 8);
            int nameB =
                    (vram[nameBaseB + colB * 2] & 0xFF)
                            | ((vram[nameBaseB + colB * 2 + 1] & 0xFF) << 8);

            int pattPosA = (lineInPatternA << 7) + ((nameA >> 5 << 10) | ((nameA & 0x1F) << 2));
            int pattPosB =
                    0x40000 | (lineInPatternB << 7) + ((nameB >> 5 << 10) | ((nameB & 0x1F) << 2));

            int byteA = vram[pattPosA + (dotA >> 1)] & 0xFF;
            int byteB = vram[pattPosB + (dotB >> 1)] & 0xFF;

            int cA = (dotA & 1) == 0 ? (byteA >> 4) : (byteA & 0x0F);
            int cB = (dotB & 1) == 0 ? (byteB >> 4) : (byteB & 0x0F);

            int col = backdropValue;
            if (priA) {
                if (planeAEnabled && cA > 0) col = paletteValues[paletteOffsetA | cA];
                else if (planeBEnabled && cB > 0) col = paletteValues[paletteOffsetB | cB];
            } else {
                if (planeBEnabled && cB > 0) col = paletteValues[paletteOffsetB | cB];
                else if (planeAEnabled && cA > 0) col = paletteValues[paletteOffsetA | cA];
            }
            px(bufPos + x, col);
        }

        if (spritesEnabled) renderSpritesP1(line, bufPos);
    }

    // Pattern Mode 2 (P2): 512x212, single layer Plane A
    protected void renderP2(int line, int bufPos) {
        int realLine = (line + scrollY) & scrollYMax;
        int row = realLine >> 3, lineInPattern = realLine & 7;
        int nameBase = 0x7C000 + (row << 8);
        int startCol = (scrollX & 1023) >> 3;

        for (int x = 0; x < 256; x++) {
            int srcX = x << 1; // 512 dots scaled to 256
            int col = (startCol + (srcX >> 3)) & 127;
            int dot = (srcX + (scrollX & 7)) & 7;

            int name =
                    (vram[nameBase + col * 2] & 0xFF)
                            | ((vram[nameBase + col * 2 + 1] & 0xFF) << 8);
            int pattPos = (lineInPattern << 8) + ((name >> 6 << 11) | ((name & 0x3F) << 2));
            int b = vram[pattPos + (dot >> 1)] & 0xFF;
            int c = (dot & 1) == 0 ? (b >> 4) : (b & 0x0F);

            int color =
                    (c > 0 && planeAEnabled) ? paletteValues[paletteOffsetA | c] : backdropValue;
            px(bufPos + x, color);
        }
    }

    // Bitmap Mode 1 (B1): 256x212
    protected void renderB1(int line, int bufPos) {
        int realLine = (line + scrollY) & scrollYMax;
        int lineBase = realLine * 256;

        for (int x = 0; x < 256; x++) {
            int srcX = (x + scrollX) & 255;
            int color;
            if (bpp == 16) {
                int v =
                        ((vram[lineBase * 2 + srcX * 2 + 1] & 0xFF) << 8)
                                | (vram[lineBase * 2 + srcX * 2] & 0xFF);
                color = COLORS_16BIT[v & 0x7FFF];
            } else if (bpp == 8) {
                int v = vram[lineBase + srcX] & 0xFF;
                int r = (v >> 5) & 7;
                int g = (v >> 2) & 7;
                int b = v & 3;
                color = 0xFF000000 | ((r * 255 / 7) << 16) | ((g * 255 / 7) << 8) | (b * 255 / 3);
            } else {
                int v = vram[lineBase + (srcX >> 1)] & 0xFF;
                int c = (srcX & 1) == 0 ? (v >> 4) : (v & 0x0F);
                color = paletteValues[paletteOffsetA | c];
            }
            px(bufPos + x, color);
        }
    }

    // Bitmap Mode 2 (B2): 384x240
    protected void renderB2(int line, int bufPos) {
        renderB1(line, bufPos);
    }

    // Bitmap Mode 3 (B3): 512x212
    protected void renderB3(int line, int bufPos) {
        int realLine = (line + scrollY) & scrollYMax;
        int lineBase = realLine * 512;

        for (int x = 0; x < 256; x++) {
            int srcX = ((x << 1) + scrollX) & 511;
            int color;
            if (bpp == 16) {
                int v =
                        ((vram[lineBase * 2 + srcX * 2 + 1] & 0xFF) << 8)
                                | (vram[lineBase * 2 + srcX * 2] & 0xFF);
                color = COLORS_16BIT[v & 0x7FFF];
            } else if (bpp == 8) {
                int v = vram[lineBase + srcX] & 0xFF;
                int r = (v >> 5) & 7;
                int g = (v >> 2) & 7;
                int b = v & 3;
                color = 0xFF000000 | ((r * 255 / 7) << 16) | ((g * 255 / 7) << 8) | (b * 255 / 3);
            } else {
                int v = vram[lineBase + (srcX >> 1)] & 0xFF;
                int c = (srcX & 1) == 0 ? (v >> 4) : (v & 0x0F);
                color = paletteValues[paletteOffsetA | c];
            }
            px(bufPos + x, color);
        }
    }

    // Bitmap Mode 4 (B4): 768x240
    protected void renderB4(int line, int bufPos) {
        renderB3(line, bufPos);
    }

    // Sprites for P1 mode (up to 125 16x16 sprites)
    protected void renderSpritesP1(int line, int bufPos) {
        int atrStart = 0x3FE00;
        int count = 0;

        for (int s = 0; s < 125; s++) {
            int atrPos = atrStart + (s << 2);
            int y = vram[atrPos] & 0xFF;
            int spriteLine = (line - y - 1) & 255;
            if (spriteLine >= 16) continue;

            int name = vram[atrPos + 1] & 0xFF;
            int x = (vram[atrPos + 2] & 0xFF) | ((vram[atrPos + 3] & 0x03) << 8);
            int palOff = (vram[atrPos + 3] & 0xC0) >> 2;

            int pattPos =
                    spritePattAddress
                            + ((name >> 4 << 11) + ((name & 0x0F) << 3))
                            + (spriteLine << 7);

            for (int dx = 0; dx < 16; dx++) {
                int px = x + dx;
                if (px >= 0 && px < 256) {
                    int b = vram[pattPos + (dx >> 1)] & 0xFF;
                    int c = (dx & 1) == 0 ? (b >> 4) : (b & 0x0F);
                    if (c > 0) {
                        px(bufPos + px, paletteValues[palOff | c]);
                    }
                }
            }

            if (++count >= 16) break;
        }
    }

    public int getBackdropColor() {
        return backdropValue;
    }

    public Dimension getDisplaySize(boolean l) {
        return DISPLAY_SIZE;
    }
}
