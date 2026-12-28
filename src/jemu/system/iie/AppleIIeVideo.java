/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Renders Apple IIe text and graphics display modes.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iie;

import java.awt.*;
import jemu.core.device.*;
import jemu.core.renderer.*;
import jemu.ui.*;

/** Apple IIe Video - with proper character rendering and color HiRes. */
public class AppleIIeVideo extends Renderer {

    public static final boolean ORIGINAL_RESOLUTION = true;
    public static final int CYCLES_PER_FRAME = 17030;

    public static final int DISPLAY_WIDTH = ORIGINAL_RESOLUTION ? 280 : 560;
    public static final int DISPLAY_HEIGHT = ORIGINAL_RESOLUTION ? 192 : 384;
    public static final Dimension DISPLAY_SIZE = new Dimension(DISPLAY_WIDTH, DISPLAY_HEIGHT);

    public static final int RENDER_WIDTH = 280;
    public static final int RENDER_HEIGHT = 192;

    public static final int TEXT_COLS = 40;
    public static final int TEXT_ROWS = 24;
    public static final int CHAR_WIDTH = 7;
    public static final int CHAR_HEIGHT = 8;

    public static final int TEXT_PAGE1 = 0x0400;
    public static final int TEXT_PAGE2 = 0x0800;
    public static final int HIRES_PAGE1 = 0x2000;
    public static final int HIRES_PAGE2 = 0x4000;

    protected static final int[] TEXT_LINE_ADDR = {
        0x000, 0x080, 0x100, 0x180, 0x200, 0x280, 0x300, 0x380,
        0x028, 0x0A8, 0x128, 0x1A8, 0x228, 0x2A8, 0x328, 0x3A8,
        0x050, 0x0D0, 0x150, 0x1D0, 0x250, 0x2D0, 0x350, 0x3D0
    };

    public static final int COLOR_BLACK = 0xFF000000; // Black (1/2)
    public static final int COLOR_WHITE = 0xFFFFFFFF; // White (1/2)

    public static final int COLOR_GREEN = 0xFF68E043; // Green
    public static final int COLOR_AMBER = 0xFFE6792E; // Orange (Amber-Monitor Ersatz)

    public static final int COLOR_PURPLE = 0xFFD660EF; // Purple
    public static final int COLOR_HIRES_GREEN = 0xFF68E043; // HiRes Green (gleich wie Green)
    public static final int COLOR_BLUE = 0xFF4BB8F1; // Blue
    public static final int COLOR_ORANGE = 0xFFE6792E; // Orange

    public static final int[] LORES_PALETTE = {
        0xFF000000, // 0  Black
        0xFF930B7C, // 1  Magenta
        0xFF1F35D3, // 2  Dark Blue
        0xFFBB36FF, // 3  Purple
        0xFF00760C, // 4  Dark Green
        0xFF7E7E7E, // 5  Grey 1
        0xFF07A8E0, // 6  Medium Blue
        0xFF9DACFF, // 7  Light Blue
        0xFF624C00, // 8  Brown
        0xFFF9561D, // 9  Orange
        0xFF7E7E7E, // 10 Grey 2
        0xFFFF81EC, // 11 Pink
        0xFF43C800, // 12 Light Green
        0xFFDCCD16, // 13 Yellow
        0xFF5DF784, // 14 Aqua
        0xFFFFFFFF // 15 White
    };

    protected int textColor = COLOR_WHITE;
    protected int bgColor = COLOR_BLACK;
    protected boolean monochromeHires = false;

    protected AppleIIeMemory memory;
    protected boolean text = true;
    protected boolean mixed = false;
    protected boolean page2 = false;
    protected boolean hires = false;

    protected Computer computer;
    protected int frameEvent;
    protected int cycleCount = 0;
    protected int frameCount = 0;

    protected int[] renderBuffer;

    protected boolean flashState = false;
    protected int flashCounter = 0;

    protected boolean vbl = false;

    public AppleIIeVideo(Computer computer, int frameEvent) {
        super("Apple IIe Video");
        this.computer = computer;
        this.frameEvent = frameEvent;

        renderBuffer = new int[DISPLAY_WIDTH * DISPLAY_HEIGHT];
        reset();
    }

    public void setMemory(AppleIIeMemory memory) {
        this.memory = memory;
    }

    public Dimension getDisplaySize(boolean large) {
        return DISPLAY_SIZE;
    }

    public boolean isVBL() {
        return vbl;
    }

    public void setMonochromeHires(boolean mono) {
        this.monochromeHires = mono;
    }

    @Override
    public void reset() {
        super.reset();
        cycleCount = 0;
        frameCount = 0;
        flashState = false;
        flashCounter = 0;
        text = true;
        mixed = false;
        page2 = false;
        hires = false;
        vbl = false;
        clearBuffer();
    }

    protected void clearBuffer() {
        if (renderBuffer != null) {
            for (int i = 0; i < renderBuffer.length; i++) {
                renderBuffer[i] = bgColor;
            }
        }
    }

    public void updateMode(boolean text, boolean mixed, boolean page2, boolean hires) {
        this.text = text;
        this.mixed = mixed;
        this.page2 = page2;
        this.hires = hires;
    }

    public void cycle() {
        cycleCount++;

        vbl = (cycleCount > CYCLES_PER_FRAME - 4500);

        if (cycleCount >= CYCLES_PER_FRAME) {
            cycleCount = 0;
            frameCount++;

            flashCounter++;
            if (flashCounter >= 16) {
                flashCounter = 0;
                flashState = !flashState;
            }

            renderFrame();

            if (computer != null) {
                computer.event(frameEvent);
            }
        }
    }

    protected void renderFrame() {
        if (memory == null) {
            return;
        }

        clearBuffer();

        if (text) {
            renderText(0, TEXT_ROWS);
        } else if (hires) {
            renderHiRes(0, mixed ? 160 : 192);
            if (mixed) {
                renderText(20, TEXT_ROWS);
            }
        } else {
            renderLoRes(0, mixed ? 20 : 24);
            if (mixed) {
                renderText(20, TEXT_ROWS);
            }
        }

        copyToDisplay();
    }

    protected void renderText(int startRow, int endRow) {
        int baseAddr = page2 ? TEXT_PAGE2 : TEXT_PAGE1;
        byte[] charROM = memory.getCharROM();
        int charROMSize = memory.getCharROMSize();

        if (charROM == null || charROMSize == 0) {
            return;
        }

        for (int row = startRow; row < endRow; row++) {
            int lineAddr = baseAddr + TEXT_LINE_ADDR[row];

            for (int col = 0; col < TEXT_COLS; col++) {
                int ch = memory.readRAM(lineAddr + col) & 0xFF;
                renderCharacter(ch, col, row, charROM, charROMSize);
            }
        }
    }

    protected void renderCharacter(int ch, int col, int row, byte[] charROM, int charROMSize) {
        boolean inverse = false;
        int charIndex;

        if (ch < 0x40) {
            inverse = true;
            charIndex = ch;
        } else if (ch < 0x80) {
            inverse = flashState;
            charIndex = ch - 0x40;
        } else if (ch < 0xC0) {
            charIndex = ch - 0x80;
        } else {
            charIndex = ch - 0x80;
        }

        int charAddr = (charIndex & 0x3F) * 8;

        if (charIndex >= 0x40) {
            charAddr = (charIndex & 0x7F) * 8;
        }

        if (memory.isAltCharSet() && charROMSize > 2048) {
            charAddr += 2048;
        }

        if (charAddr + 7 >= charROMSize) {
            charAddr = 0;
        }

        for (int cy = 0; cy < CHAR_HEIGHT; cy++) {
            int charLine = charROM[charAddr + cy] & 0xFF;

            for (int cx = 0; cx < CHAR_WIDTH; cx++) {
                boolean pixel = ((charLine >> cx) & 1) != 0;

                if (inverse) {
                    pixel = !pixel;
                }

                int color = pixel ? textColor : bgColor;
                int x = col * CHAR_WIDTH + cx;
                int y = row * CHAR_HEIGHT + cy;

                setPixel2x(x, y, color);
            }
        }
    }

    protected void renderLoRes(int startRow, int endRow) {
        int baseAddr = page2 ? TEXT_PAGE2 : TEXT_PAGE1;

        for (int row = startRow; row < endRow; row++) {
            int lineAddr = baseAddr + TEXT_LINE_ADDR[row];

            for (int col = 0; col < 40; col++) {
                int colorByte = memory.readRAM(lineAddr + col) & 0xFF;

                int colorTop = colorByte & 0x0F;
                int colorBottom = (colorByte >> 4) & 0x0F;

                for (int y = 0; y < 4; y++) {
                    for (int x = 0; x < CHAR_WIDTH; x++) {
                        setPixel2x(
                                col * CHAR_WIDTH + x,
                                row * CHAR_HEIGHT + y,
                                LORES_PALETTE[colorTop]);
                    }
                }

                for (int y = 4; y < 8; y++) {
                    for (int x = 0; x < CHAR_WIDTH; x++) {
                        setPixel2x(
                                col * CHAR_WIDTH + x,
                                row * CHAR_HEIGHT + y,
                                LORES_PALETTE[colorBottom]);
                    }
                }
            }
        }
    }

    protected void renderHiRes(int startY, int endY) {
        int baseAddr = page2 ? HIRES_PAGE2 : HIRES_PAGE1;

        for (int y = startY; y < endY; y++) {
            int lineAddr = baseAddr + getHiResLineAddr(y);

            if (monochromeHires) {
                renderHiResLineMono(lineAddr, y);
            } else {
                renderHiResLineColor(lineAddr, y);
            }
        }
    }

    protected void renderHiResLineMono(int lineAddr, int y) {
        for (int byteX = 0; byteX < 40; byteX++) {
            int dataByte = memory.readRAM(lineAddr + byteX) & 0xFF;

            for (int bit = 0; bit < 7; bit++) {
                boolean pixel = ((dataByte >> bit) & 1) != 0;
                int x = byteX * 7 + bit;
                int color = pixel ? textColor : COLOR_BLACK;
                setPixel2x(x, y, color);
            }
        }
    }

    // Statische LUT einmalig berechnen
    protected static int[] HIRES_COLOR_LUT;

    static {
        makeHiResColorLUT();
    }

    protected static void makeHiResColorLUT() {
        HIRES_COLOR_LUT = new int[1024 * 2 * 7];
        int base = 0;

        // j=0: even bytes, j=1: odd bytes
        for (int j = 0; j < 2; j++) {
            for (int b1 = 0; b1 < 1024; b1++) {
                int c1, c2;
                // High-Bit (Bit 7 im Original-Byte) bestimmt Farbgruppe
                if ((b1 & 0x80) == 0) {
                    c1 = 1; // Purple
                    c2 = 12; // Green
                } else {
                    c1 = 7; // Blue
                    c2 = 9; // Orange
                }

                // 10-Bit-Fenster umordnen:
                // Bit 8 von b1 -> Position 0 (prev byte's bit 6)
                // Bits 0-6 von b1 -> Position 1-7 (pixel data)
                // Bit 9 von b1 -> Position 8 (next byte's bit 0)
                int b = ((b1 & 0x100) >> 8) | ((b1 & 0x7F) << 1) | ((b1 & 0x200) >> 1);

                for (int i = 0; i < 7; i++) {
                    int pixelBit = 2 << i;
                    if ((b & pixelBit) != 0) {
                        // Pixel ist an
                        int threeBits = 7 << i;
                        if ((b & threeBits) == threeBits) {
                            HIRES_COLOR_LUT[base] = 15; // White
                        } else {
                            HIRES_COLOR_LUT[base] = (((j ^ i) & 1) == 0) ? c1 : c2;
                        }
                    } else {
                        // Pixel ist aus - prÃ¼fe Fringing
                        int fringeBits = 5 << i;
                        if ((b & fringeBits) == fringeBits) {
                            HIRES_COLOR_LUT[base] = (((j ^ i) & 1) != 0) ? c1 : c2;
                        } else {
                            HIRES_COLOR_LUT[base] = 0; // Black
                        }
                    }
                    base++;
                }
            }
        }
    }

    protected void renderHiResLineColor(int lineAddr, int y) {
        int prevByte = 0;
        int yOffset = y * (ORIGINAL_RESOLUTION ? DISPLAY_WIDTH : DISPLAY_WIDTH);

        for (int byteX = 0; byteX < 40; byteX += 2) {
            int b1 = memory.readRAM(lineAddr + byteX) & 0xFF;
            int b2 = (byteX + 1 < 40) ? memory.readRAM(lineAddr + byteX + 1) & 0xFF : 0;
            int nextByte = (byteX + 2 < 40) ? memory.readRAM(lineAddr + byteX + 2) & 0xFF : 0;

            // 10-Bit-Fenster fÃ¼r even byte
            int d1 = ((prevByte & 0x40) << 2) | (b1 & 0xFF) | ((b2 & 0x01) << 9);
            d1 &= 0x3FF;

            // 10-Bit-Fenster fÃ¼r odd byte
            int d2 = ((b1 & 0x40) << 2) | (b2 & 0xFF) | ((nextByte & 0x01) << 9);
            d2 &= 0x3FF;

            // Even byte: LUT offset = d1 * 7 (erste HÃ¤lfte der LUT)
            int lutOfs1 = d1 * 7;
            int screenX = byteX * 7;
            for (int bit = 0; bit < 7; bit++) {
                setPixel2x(screenX + bit, y, hiresIndexToColor(HIRES_COLOR_LUT[lutOfs1 + bit]));
            }

            // Odd byte: LUT offset = d2 * 7 + 7168 (zweite HÃ¤lfte)
            int lutOfs2 = d2 * 7 + 7168; // 7168 = 1024 * 7
            screenX = (byteX + 1) * 7;
            for (int bit = 0; bit < 7; bit++) {
                setPixel2x(screenX + bit, y, hiresIndexToColor(HIRES_COLOR_LUT[lutOfs2 + bit]));
            }

            prevByte = b2;
        }
    }

    /**
     * Konvertiert einen 4-Bit Farbindex in einen ARGB-Wert. Palette entspricht dem Apple II
     * Standard.
     */
    protected int hiresIndexToColor(int index) {
        // Gleiche Palette wie im Referenz-Emulator (colormap[])
        switch (index) {
            case 0:
                return 0xFF000000; // Black
            case 1:
                return 0xFFFF00FF; // Purple/Magenta
            case 2:
                return 0xFF00007F; // Dark Blue
            case 3:
                return 0xFF7F007F; // Dark Purple
            case 4:
                return 0xFF007F00; // Dark Green
            case 5:
                return 0xFF7F7F7F; // Grey 1
            case 6:
                return 0xFF0000BF; // Medium Blue
            case 7:
                return 0xFF0000FF; // Blue
            case 8:
                return 0xFFBF7F00; // Brown
            case 9:
                return 0xFFFFBF00; // Orange
            case 10:
                return 0xFFBFBFBF; // Grey 2
            case 11:
                return 0xFFFF7F7F; // Pink
            case 12:
                return 0xFF00FF00; // Green
            case 13:
                return 0xFFFFFF00; // Yellow
            case 14:
                return 0xFF00BF7F; // Aqua
            case 15:
                return 0xFFFFFFFF; // White
            default:
                return 0xFF000000;
        }
    }

    protected int getHiResLineAddr(int y) {
        int block = y / 64;
        int line = y % 8;
        int row = (y % 64) / 8;
        return block * 0x28 + line * 0x400 + row * 0x80;
    }

    protected void setPixel2x(int x, int y, int color) {
        if (ORIGINAL_RESOLUTION) {
            setPixel1x(x, y, color);
            return;
        }
        int x2 = x * 2;
        int y2 = y * 2;

        if (x2 >= 0 && x2 + 1 < DISPLAY_WIDTH && y2 >= 0 && y2 + 1 < DISPLAY_HEIGHT) {
            int idx = y2 * DISPLAY_WIDTH + x2;
            renderBuffer[idx] = color;
            renderBuffer[idx + 1] = color;
            idx += DISPLAY_WIDTH;
            renderBuffer[idx] = color;
            renderBuffer[idx + 1] = color;
        }
    }

    protected void setPixel1x(int x, int y, int color) {
        int idx = y * DISPLAY_WIDTH + x;
        renderBuffer[idx] = color;
    }

    protected void copyToDisplay() {
        if (pixels != null && renderBuffer != null) {
            System.arraycopy(
                    renderBuffer, 0, pixels, 0, Math.min(pixels.length, renderBuffer.length));
        }
    }

    public void setPalette(int index) {
        switch (index) {
            case 0:
                textColor = COLOR_WHITE;
                monochromeHires = false;
                break;
            case 1:
                textColor = COLOR_GREEN;
                monochromeHires = true;
                break;
            case 2:
                textColor = COLOR_AMBER;
                monochromeHires = true;
                break;
            case 3:
                textColor = COLOR_WHITE;
                monochromeHires = true;
                break;
        }
    }
}
