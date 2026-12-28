/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Generates emulated video output for Apple IIGS.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iigs;

import java.awt.*;
import jemu.core.device.*;
import jemu.core.renderer.*;
import jemu.ui.*;

/**
 * Apple IIGS Video - korrigierte Version mit richtigen Auflösungen Large Mode: 640x200 (jede Zeile
 * nur einmal gerendert) Non-Large Mode: 320x200 (jeder 2. Pixel wird übersprungen bei 640px Breite)
 */
public class AppleIIGSVideo extends Renderer {

    public static final int CYCLES_PER_LINE = 65;
    public static final int LINES_PER_FRAME = 262;
    public static final int CYCLES_PER_FRAME = CYCLES_PER_LINE * LINES_PER_FRAME;

    public static final int VISIBLE_LINES = 200;
    public static final int VBLANK_START = 192;

    public static final int SHR_WIDTH = 320;
    public static final int SHR_HEIGHT = 200;

    // Display-Größen abhängig vom Large-Modus
    public static final int DISPLAY_WIDTH_LARGE = 640;
    public static final int DISPLAY_HEIGHT_LARGE = 200;
    public static final int DISPLAY_WIDTH_NORMAL = 320;
    public static final int DISPLAY_HEIGHT_NORMAL = 200;

    public static final Dimension DISPLAY_SIZE_LARGE =
            new Dimension(DISPLAY_WIDTH_LARGE, DISPLAY_HEIGHT_LARGE);
    public static final Dimension DISPLAY_SIZE_NORMAL =
            new Dimension(DISPLAY_WIDTH_NORMAL, DISPLAY_HEIGHT_NORMAL);

    public static final int TEXT_COLS = 40;
    public static final int TEXT_ROWS = 24;
    public static final int CHAR_WIDTH = 7;
    public static final int CHAR_HEIGHT = 8;

    // Video memory - IIGS uses Bank $E1 for SHR
    public static final int SHR_BASE = 0x012000; // $E1/2000 -> Bank $01, $2000
    public static final int SCB_BASE = 0x019D00; // $E1/9D00
    public static final int PALETTE_BASE = 0x019E00; // $E1/9E00

    // Apple II compatible (Bank $00 or $E0)
    public static final int TEXT_PAGE1 = 0x0400;
    public static final int TEXT_PAGE2 = 0x0800;
    public static final int HIRES_PAGE1 = 0x2000;
    public static final int HIRES_PAGE2 = 0x4000;

    protected static final int[] TEXT_LINE_ADDR = {
        0x000, 0x080, 0x100, 0x180, 0x200, 0x280, 0x300, 0x380,
        0x028, 0x0A8, 0x128, 0x1A8, 0x228, 0x2A8, 0x328, 0x3A8,
        0x050, 0x0D0, 0x150, 0x1D0, 0x250, 0x2D0, 0x350, 0x3D0
    };

    protected int[] masterPalette = new int[4096];
    protected int[][] palettes = new int[16][16];

    protected static final int[] LORES_COLORS = {
        0x000, 0xD03, 0x009, 0xD2D,
        0x072, 0x555, 0x22F, 0x6AF,
        0x850, 0xF60, 0xAAA, 0xF98,
        0x1D0, 0xFF0, 0x4F9, 0xFFF
    };

    protected AppleIIGSMemory memory;
    protected Computer computer;
    protected int frameEvent;

    protected int cycleCount = 0;
    private int cpuClock = 2800000, videoPhase;

    public void setCPUClock(int value) {
        cpuClock = value;
    }

    protected int frameCount = 0;
    protected int currentScanLine = 0;
    protected int horizontalCounter = 0;

    protected boolean textMode = true;
    protected boolean mixedMode = false;
    protected boolean page2 = false;
    protected boolean hiresMode = false;
    protected boolean dhiresMode = false;
    protected boolean col80Mode = false;
    protected boolean superHiresMode = false;
    protected boolean monochrome = false;

    protected int newVideoReg = 0x00;
    protected int textForeground = 0xF;
    protected int textBackground = 0x0;
    protected int borderColor = 0x0;

    protected boolean flashState = false;
    protected int flashCounter = 0;

    protected boolean vbl = false;
    protected boolean vblInterrupt = false;
    protected boolean scanLineInterrupt = false;
    protected boolean oneSecondInterrupt = false;
    protected boolean quarterSecondInterrupt;

    protected int[] renderBuffer;
    protected boolean largeMode = false;

    public AppleIIGSVideo(Computer computer, int frameEvent) {
        super("Apple IIGS Video");
        this.computer = computer;
        this.frameEvent = frameEvent;

        // Initialisiere mit Large-Modus
        renderBuffer = new int[DISPLAY_WIDTH_LARGE * DISPLAY_HEIGHT_LARGE];

        initMasterPalette();
        initDefaultPalettes();
        reset();
    }

    protected void initMasterPalette() {
        for (int i = 0; i < 4096; i++) {
            int r = (i >> 8) & 0xF;
            int g = (i >> 4) & 0xF;
            int b = i & 0xF;
            r = r | (r << 4);
            g = g | (g << 4);
            b = b | (b << 4);
            masterPalette[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
    }

    protected void initDefaultPalettes() {
        for (int pal = 0; pal < 16; pal++) {
            for (int col = 0; col < 16; col++) {
                int rgb444 = LORES_COLORS[col];
                palettes[pal][col] = masterPalette[rgb444];
            }
        }
    }

    public void setMemory(AppleIIGSMemory memory) {
        this.memory = memory;
    }

    public Dimension getDisplaySize(boolean large) {
        this.largeMode = large;
        // Buffer entsprechend anpassen
        int requiredSize =
                large
                        ? (DISPLAY_WIDTH_LARGE * DISPLAY_HEIGHT_LARGE)
                        : (DISPLAY_WIDTH_NORMAL * DISPLAY_HEIGHT_NORMAL);
        if (renderBuffer.length != requiredSize) {
            renderBuffer = new int[requiredSize];
        }
        return large ? DISPLAY_SIZE_LARGE : DISPLAY_SIZE_NORMAL;
    }

    @Override
    public void reset() {
        super.reset();
        cycleCount = 0;
        horizontalCounter = videoPhase = 0;
        col80Mode = false;
        newVideoReg = 0;
        frameCount = 0;
        currentScanLine = 0;

        textMode = true;
        mixedMode = false;
        page2 = false;
        hiresMode = false;
        dhiresMode = false;
        superHiresMode = false;
        monochrome = false;

        flashState = false;
        flashCounter = 0;
        vbl = false;
        vblInterrupt = scanLineInterrupt = oneSecondInterrupt = quarterSecondInterrupt = false;

        initDefaultPalettes();
        clearBuffer();
    }

    protected void clearBuffer() {
        int bgColor =
                masterPalette[LORES_COLORS[(textMode || mixedMode) ? textBackground : borderColor]];
        for (int i = 0; i < renderBuffer.length; i++) {
            renderBuffer[i] = bgColor;
        }
    }

    public void cycle() {
        videoPhase += 1022727;
        if (videoPhase < cpuClock) return;
        videoPhase -= cpuClock;
        cycleCount++;
        horizontalCounter++;

        if (horizontalCounter >= CYCLES_PER_LINE) {
            horizontalCounter = 0;
            currentScanLine++;
            if (currentScanLine == VBLANK_START) vblInterrupt = true;
            if (superHiresMode
                    && currentScanLine < 200
                    && (readVideoMemory(SCB_BASE + currentScanLine) & 0x40) != 0)
                scanLineInterrupt = true;

            if (currentScanLine >= LINES_PER_FRAME) {
                currentScanLine = 0;
                endOfFrame();
            }
        }

        vbl = (currentScanLine >= VBLANK_START);
    }

    protected void endOfFrame() {
        frameCount++;

        flashCounter++;
        if (flashCounter >= 16) {
            flashCounter = 0;
            flashState = !flashState;
        }

        if (frameCount % 15 == 0) quarterSecondInterrupt = true;
        if (frameCount % 60 == 0) oneSecondInterrupt = true;

        renderFrame();

        if (computer != null) {
            computer.event(frameEvent);
        }
    }

    protected void renderFrame() {
        if (memory == null) return;

        clearBuffer();

        if (superHiresMode) {
            renderSuperHiRes();
        } else if (textMode) {
            renderText(0, TEXT_ROWS);
        } else if (hiresMode) {
            renderHiRes(0, mixedMode ? 160 : 192);
            if (mixedMode) {
                renderText(20, TEXT_ROWS);
            }
        } else {
            renderLoRes(0, mixedMode ? 20 : 24);
            if (mixedMode) {
                renderText(20, TEXT_ROWS);
            }
        }

        copyToDisplay();
    }

    /** Read a byte from video memory via the AppleIIGS main class */
    protected int readVideoMemory(int address) {
        if (memory != null) return memory.readVideoByte(address);
        return 0;
    }

    protected void renderText(int startRow, int endRow) {
        int baseAddr = page2 ? TEXT_PAGE2 : TEXT_PAGE1;

        int fgColor = masterPalette[LORES_COLORS[textForeground & 0xF]];
        int bgColor = masterPalette[LORES_COLORS[textBackground & 0xF]];

        for (int row = startRow; row < endRow; row++) {
            int lineAddr = baseAddr + TEXT_LINE_ADDR[row];

            for (int col = 0; col < TEXT_COLS; col++) {
                int ch = readVideoMemory(lineAddr + col) & 0xFF;
                if (col80Mode) {
                    renderCharacter(
                            readVideoMemory(0x10000 + lineAddr + col),
                            col * 2,
                            row,
                            fgColor,
                            bgColor,
                            true);
                    renderCharacter(ch, col * 2 + 1, row, fgColor, bgColor, true);
                } else renderCharacter(ch, col, row, fgColor, bgColor, false);
            }
        }
    }

    protected void renderCharacter(
            int ch, int col, int row, int fgColor, int bgColor, boolean narrow) {
        boolean inverse = false;
        boolean flash = false;
        int charIndex;

        if (memory.isAltCharSet() && ch >= 0x60 && ch < 0x80) {
            inverse = true;
            charIndex = ch < 0x20 ? ch + 0x40 : ch;
        } else if (ch < 0x40) {
            inverse = true;
            charIndex = ch < 0x20 ? ch + 0x40 : ch;
        } else if (ch < 0x80) {
            flash = true;
            charIndex = ch;
        } else {
            charIndex = ch & 0x7F;
        }

        if (flash && flashState) {
            inverse = true;
        }

        for (int cy = 0; cy < CHAR_HEIGHT; cy++) {
            int charLine = getCharacterLine(charIndex, cy);

            for (int cx = 0; cx < CHAR_WIDTH; cx++) {
                boolean pixel = ((charLine >> (6 - cx)) & 1) != 0;

                if (inverse) {
                    pixel = !pixel;
                }

                int color = pixel ? fgColor : bgColor;
                int x = col * CHAR_WIDTH + cx;
                int y = row * CHAR_HEIGHT + cy;

                if (narrow) {
                    if (largeMode) setPixel(x, y, color);
                    else if ((x & 1) == 0) setPixel(x / 2, y, color);
                } else if (largeMode) {
                    // 640x200: Jedes Pixel wird horizontal verdoppelt
                    setPixel(x * 2, y, color);
                    setPixel(x * 2 + 1, y, color);
                } else {
                    // 320x200: Direktes Pixel
                    setPixel(x, y, color);
                }
            }
        }
    }

    protected int getCharacterLine(int charIndex, int line) {
        return getBuiltInCharLine(charIndex, line);
    }

    protected int getBuiltInCharLine(int charIndex, int line) {
        if (charIndex < 0x20 || charIndex > 0x7F) {
            return (line == 0 || line == 7) ? 0x7F : 0x41;
        }

        int[][] font = FONT;
        int idx = charIndex - 0x20;
        if (charIndex >= 0x61 && charIndex <= 0x7A) idx = charIndex - 0x61 + 0x21;
        if (idx >= 0 && idx < font.length && line >= 0 && line < 8) return font[idx][line];
        // Brackets and the Applesoft prompt are outside the compact letter table.
        if (charIndex == 0x5D) return line == 0 || line == 6 ? 0x1C : line < 6 ? 0x04 : 0;
        return 0;
    }

    private static final int[][] FONT = {
        {0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00}, // Space
        {0x08, 0x08, 0x08, 0x08, 0x08, 0x00, 0x08, 0x00}, // !
        {0x14, 0x14, 0x14, 0x00, 0x00, 0x00, 0x00, 0x00}, // "
        {0x14, 0x14, 0x3E, 0x14, 0x3E, 0x14, 0x14, 0x00}, // #
        {0x08, 0x1E, 0x28, 0x1C, 0x0A, 0x3C, 0x08, 0x00}, // $
        {0x30, 0x32, 0x04, 0x08, 0x10, 0x26, 0x06, 0x00}, // %
        {0x10, 0x28, 0x28, 0x10, 0x2A, 0x24, 0x1A, 0x00}, // &
        {0x08, 0x08, 0x10, 0x00, 0x00, 0x00, 0x00, 0x00}, // '
        {0x04, 0x08, 0x10, 0x10, 0x10, 0x08, 0x04, 0x00}, // (
        {0x10, 0x08, 0x04, 0x04, 0x04, 0x08, 0x10, 0x00}, // )
        {0x00, 0x08, 0x2A, 0x1C, 0x2A, 0x08, 0x00, 0x00}, // *
        {0x00, 0x08, 0x08, 0x3E, 0x08, 0x08, 0x00, 0x00}, // +
        {0x00, 0x00, 0x00, 0x00, 0x00, 0x08, 0x08, 0x10}, // ,
        {0x00, 0x00, 0x00, 0x3E, 0x00, 0x00, 0x00, 0x00}, // -
        {0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x08, 0x00}, // .
        {0x02, 0x02, 0x04, 0x08, 0x10, 0x20, 0x20, 0x00}, // /
        {0x1C, 0x22, 0x26, 0x2A, 0x32, 0x22, 0x1C, 0x00}, // 0
        {0x08, 0x18, 0x08, 0x08, 0x08, 0x08, 0x1C, 0x00}, // 1
        {0x1C, 0x22, 0x02, 0x0C, 0x10, 0x20, 0x3E, 0x00}, // 2
        {0x1C, 0x22, 0x02, 0x0C, 0x02, 0x22, 0x1C, 0x00}, // 3
        {0x04, 0x0C, 0x14, 0x24, 0x3E, 0x04, 0x04, 0x00}, // 4
        {0x3E, 0x20, 0x3C, 0x02, 0x02, 0x22, 0x1C, 0x00}, // 5
        {0x0C, 0x10, 0x20, 0x3C, 0x22, 0x22, 0x1C, 0x00}, // 6
        {0x3E, 0x02, 0x04, 0x08, 0x10, 0x10, 0x10, 0x00}, // 7
        {0x1C, 0x22, 0x22, 0x1C, 0x22, 0x22, 0x1C, 0x00}, // 8
        {0x1C, 0x22, 0x22, 0x1E, 0x02, 0x04, 0x18, 0x00}, // 9
        {0x00, 0x00, 0x08, 0x00, 0x00, 0x08, 0x00, 0x00}, // :
        {0x00, 0x00, 0x08, 0x00, 0x00, 0x08, 0x08, 0x10}, // ;
        {0x04, 0x08, 0x10, 0x20, 0x10, 0x08, 0x04, 0x00}, // <
        {0x00, 0x00, 0x3E, 0x00, 0x3E, 0x00, 0x00, 0x00}, // =
        {0x10, 0x08, 0x04, 0x02, 0x04, 0x08, 0x10, 0x00}, // >
        {0x1C, 0x22, 0x02, 0x04, 0x08, 0x00, 0x08, 0x00}, // ?
        {0x1C, 0x22, 0x2E, 0x2A, 0x2E, 0x20, 0x1E, 0x00}, // @
        {0x08, 0x14, 0x22, 0x22, 0x3E, 0x22, 0x22, 0x00}, // A
        {0x3C, 0x22, 0x22, 0x3C, 0x22, 0x22, 0x3C, 0x00}, // B
        {0x1C, 0x22, 0x20, 0x20, 0x20, 0x22, 0x1C, 0x00}, // C
        {0x38, 0x24, 0x22, 0x22, 0x22, 0x24, 0x38, 0x00}, // D
        {0x3E, 0x20, 0x20, 0x3C, 0x20, 0x20, 0x3E, 0x00}, // E
        {0x3E, 0x20, 0x20, 0x3C, 0x20, 0x20, 0x20, 0x00}, // F
        {0x1C, 0x22, 0x20, 0x2E, 0x22, 0x22, 0x1E, 0x00}, // G
        {0x22, 0x22, 0x22, 0x3E, 0x22, 0x22, 0x22, 0x00}, // H
        {0x1C, 0x08, 0x08, 0x08, 0x08, 0x08, 0x1C, 0x00}, // I
        {0x0E, 0x04, 0x04, 0x04, 0x04, 0x24, 0x18, 0x00}, // J
        {0x22, 0x24, 0x28, 0x30, 0x28, 0x24, 0x22, 0x00}, // K
        {0x20, 0x20, 0x20, 0x20, 0x20, 0x20, 0x3E, 0x00}, // L
        {0x22, 0x36, 0x2A, 0x2A, 0x22, 0x22, 0x22, 0x00}, // M
        {0x22, 0x32, 0x2A, 0x26, 0x22, 0x22, 0x22, 0x00}, // N
        {0x1C, 0x22, 0x22, 0x22, 0x22, 0x22, 0x1C, 0x00}, // O
        {0x3C, 0x22, 0x22, 0x3C, 0x20, 0x20, 0x20, 0x00}, // P
        {0x1C, 0x22, 0x22, 0x22, 0x2A, 0x24, 0x1A, 0x00}, // Q
        {0x3C, 0x22, 0x22, 0x3C, 0x28, 0x24, 0x22, 0x00}, // R
        {0x1C, 0x22, 0x20, 0x1C, 0x02, 0x22, 0x1C, 0x00}, // S
        {0x3E, 0x08, 0x08, 0x08, 0x08, 0x08, 0x08, 0x00}, // T
        {0x22, 0x22, 0x22, 0x22, 0x22, 0x22, 0x1C, 0x00}, // U
        {0x22, 0x22, 0x22, 0x22, 0x22, 0x14, 0x08, 0x00}, // V
        {0x22, 0x22, 0x22, 0x2A, 0x2A, 0x36, 0x22, 0x00}, // W
        {0x22, 0x22, 0x14, 0x08, 0x14, 0x22, 0x22, 0x00}, // X
        {0x22, 0x22, 0x14, 0x08, 0x08, 0x08, 0x08, 0x00}, // Y
        {0x3E, 0x02, 0x04, 0x08, 0x10, 0x20, 0x3E, 0x00}, // Z
    };

    protected void renderLoRes(int startRow, int endRow) {
        int baseAddr = page2 ? TEXT_PAGE2 : TEXT_PAGE1;

        for (int row = startRow; row < endRow; row++) {
            int lineAddr = baseAddr + TEXT_LINE_ADDR[row];

            for (int col = 0; col < 40; col++) {
                int colorByte = readVideoMemory(lineAddr + col) & 0xFF;

                int colorTop = colorByte & 0x0F;
                int colorBottom = (colorByte >> 4) & 0x0F;

                int topRGB = masterPalette[LORES_COLORS[colorTop]];
                int bottomRGB = masterPalette[LORES_COLORS[colorBottom]];

                for (int py = 0; py < 4; py++) {
                    for (int px = 0; px < CHAR_WIDTH; px++) {
                        int x = col * CHAR_WIDTH + px;
                        int y = row * CHAR_HEIGHT + py;
                        if (largeMode) {
                            setPixel(x * 2, y, topRGB);
                            setPixel(x * 2 + 1, y, topRGB);
                        } else {
                            setPixel(x, y, topRGB);
                        }
                    }
                }

                for (int py = 4; py < 8; py++) {
                    for (int px = 0; px < CHAR_WIDTH; px++) {
                        int x = col * CHAR_WIDTH + px;
                        int y = row * CHAR_HEIGHT + py;
                        if (largeMode) {
                            setPixel(x * 2, y, bottomRGB);
                            setPixel(x * 2 + 1, y, bottomRGB);
                        } else {
                            setPixel(x, y, bottomRGB);
                        }
                    }
                }
            }
        }
    }

    protected void renderHiRes(int startY, int endY) {
        int baseAddr = page2 ? HIRES_PAGE2 : HIRES_PAGE1;

        for (int y = startY; y < endY; y++) {
            int lineAddr = baseAddr + getHiResLineAddr(y);

            for (int byteX = 0; byteX < 40; byteX++) {
                int dataByte = readVideoMemory(lineAddr + byteX) & 0xFF;

                for (int bit = 0; bit < 7; bit++) {
                    boolean pixel = ((dataByte >> bit) & 1) != 0;
                    int color = pixel ? masterPalette[0xFFF] : masterPalette[0x000];
                    int x = byteX * 7 + bit;
                    if (largeMode) {
                        setPixel(x * 2, y, color);
                        setPixel(x * 2 + 1, y, color);
                    } else {
                        setPixel(x, y, color);
                    }
                }
            }
        }
    }

    protected int getHiResLineAddr(int y) {
        int block = y / 64;
        int line = y % 8;
        int row = (y % 64) / 8;
        return block * 0x28 + line * 0x400 + row * 0x80;
    }

    protected void renderSuperHiRes() {
        for (int pal = 0; pal < 16; pal++)
            for (int col = 0; col < 16; col++) {
                int at = PALETTE_BASE + pal * 32 + col * 2;
                int rgb = readVideoMemory(at) | (readVideoMemory(at + 1) << 8);
                palettes[pal][col] = masterPalette[rgb & 0xfff];
            }
        for (int y = 0; y < SHR_HEIGHT; y++) {
            int scb = readVideoMemory(0xE19D00 + y) & 0xFF;
            int paletteNum = scb & 0x0F;
            boolean mode640 = (scb & 0x80) != 0;

            int lineAddr = 0xE12000 + (y * 160);

            if (mode640) {
                renderSHRLine640(lineAddr, y, paletteNum);
            } else {
                renderSHRLine320(lineAddr, y, paletteNum);
            }
        }
    }

    protected void renderSHRLine320(int lineAddr, int y, int paletteNum) {
        for (int byteX = 0; byteX < 160; byteX++) {
            int dataByte = readVideoMemory(lineAddr + byteX) & 0xFF;

            int pixel1 = (dataByte >> 4) & 0x0F;
            int pixel2 = dataByte & 0x0F;

            int color1 = palettes[paletteNum][pixel1];
            int color2 = palettes[paletteNum][pixel2];

            int x = byteX * 2;

            if (largeMode) {
                // 640x200: Jedes 320px Pixel wird zu 2 Pixeln
                setPixel(x * 2, y, color1);
                setPixel(x * 2 + 1, y, color1);
                setPixel(x * 2 + 2, y, color2);
                setPixel(x * 2 + 3, y, color2);
            } else {
                // 320x200: Direkt
                setPixel(x, y, color1);
                setPixel(x + 1, y, color2);
            }
        }
    }

    protected void renderSHRLine640(int lineAddr, int y, int paletteNum) {
        for (int byteX = 0; byteX < 160; byteX++) {
            int dataByte = readVideoMemory(lineAddr + byteX) & 0xFF;

            int pixel1 = (dataByte >> 6) & 0x03;
            int pixel2 = (dataByte >> 4) & 0x03;
            int pixel3 = (dataByte >> 2) & 0x03;
            int pixel4 = dataByte & 0x03;

            int x = byteX * 4;

            if (largeMode) {
                // 640x200: Direkt setzen
                setPixel(x, y, palettes[paletteNum][pixel1 + 8]);
                setPixel(x + 1, y, palettes[paletteNum][pixel2 + 12]);
                setPixel(x + 2, y, palettes[paletteNum][pixel3]);
                setPixel(x + 3, y, palettes[paletteNum][pixel4 + 4]);
            } else {
                // 320x200: Jeden 2. Pixel überspringen
                setPixel(x / 2, y, palettes[paletteNum][pixel1 + 8]);
                setPixel(x / 2 + 1, y, palettes[paletteNum][pixel3]);
            }
        }
    }

    protected void setPixel(int x, int y, int color) {
        int width = largeMode ? DISPLAY_WIDTH_LARGE : DISPLAY_WIDTH_NORMAL;
        int height = largeMode ? DISPLAY_HEIGHT_LARGE : DISPLAY_HEIGHT_NORMAL;

        // Apple II modes are 560x192; SHR uses the full 640x200 surface.
        if (!superHiresMode) {
            x += largeMode ? 40 : 20;
            y += 4;
        }

        if (x >= 0 && x < width && y >= 0 && y < height) {
            renderBuffer[y * width + x] = color;
        }
    }

    protected void copyToDisplay() {
        if (pixels != null && renderBuffer != null) {
            System.arraycopy(
                    renderBuffer, 0, pixels, 0, Math.min(pixels.length, renderBuffer.length));
        }
    }

    // Mode setters
    public void setTextMode(boolean value) {
        textMode = value;
    }

    public void setMixedMode(boolean value) {
        mixedMode = value;
    }

    public void setPage2(boolean value) {
        page2 = value;
    }

    public void setHiRes(boolean value) {
        hiresMode = value;
    }

    public void setDHires(boolean value) {
        dhiresMode = value;
    }

    public void set80Col(boolean value) {
        col80Mode = value;
    }

    public void setSuperHiRes(boolean value) {
        superHiresMode = value;
    }

    public void setMonochrome(boolean value) {
        monochrome = value;
    }

    public int getNewVideoReg() {
        int reg = 0;
        if (superHiresMode) reg |= 0x80;
        return reg | (newVideoReg & 0x7F);
    }

    public void setNewVideoReg(int value) {
        newVideoReg = value & 0xFF;
        superHiresMode = (value & 0x80) != 0;
    }

    public int getTextColor() {
        return (textForeground << 4) | textBackground;
    }

    public void setTextColor(int value) {
        textForeground = (value >> 4) & 0x0F;
        textBackground = value & 0x0F;
    }

    public int getBorderColor() {
        return borderColor;
    }

    public void setBorderColor(int value) {
        borderColor = value & 0x0F;
    }

    private int scannerCounter() {
        int line = currentScanLine + 256;
        if (line >= 512) line = line - 512 + 250;
        return line;
    }

    public int getVerticalRegister() {
        return (scannerCounter() >>> 1) & 255;
    }

    public int getHorizontalRegister() {
        int h = horizontalCounter == 0 ? 0 : horizontalCounter + 63;
        return ((scannerCounter() & 1) << 7) | (h & 127);
    }

    public int getVerticalCounter() {
        return currentScanLine;
    }

    public int getHorizontalCounter() {
        return horizontalCounter;
    }

    public boolean isVBL() {
        int scanline = getCurrentScanline();
        return scanline >= 192;
    }

    public int getCurrentScanline() {
        return currentScanLine;
    }

    public boolean isTextMode() {
        return textMode;
    }

    public boolean isMixedMode() {
        return mixedMode;
    }

    public boolean isPage2() {
        return page2;
    }

    public boolean isHiRes() {
        return hiresMode;
    }

    public boolean isDHires() {
        return dhiresMode;
    }

    public boolean isSuperHiRes() {
        return superHiresMode;
    }

    public boolean isMonochrome() {
        return monochrome;
    }

    public boolean isVBLInterrupt() {
        return vblInterrupt;
    }

    public void clearVBLInterrupt() {
        vblInterrupt = false;
    }

    public boolean isScanLineInterrupt() {
        return scanLineInterrupt;
    }

    public void clearScanLineInterrupt() {
        scanLineInterrupt = false;
    }

    public boolean isOneSecondInterrupt() {
        return oneSecondInterrupt;
    }

    public void clearOneSecondInterrupt() {
        oneSecondInterrupt = false;
    }

    public void setPalette(int index) {
        monochrome = (index > 0);
        if (index == 1) textForeground = 0xC;
        else if (index == 2) textForeground = 0x9;
        else textForeground = 0xF;
    }
}
