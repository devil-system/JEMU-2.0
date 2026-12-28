/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Sega Master System / Game Gear VDP Emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.sega;

import java.awt.*;
import java.awt.image.*;
import javax.imageio.ImageIO;
import jemu.core.renderer.Renderer;

/**
 * Sega Master System / Game Gear VDP Emulation.
 *
 * <p>Game Gear differences: - 160x144 visible display (centered in 256x192) - 12-bit color palette
 * (4096 colors) vs 6-bit (64 colors) - 64 bytes CRAM vs 32 bytes - Game Gear overlay image with
 * smaller game screen
 */
public class VDP extends Renderer implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    // Display dimensions (same for both systems in terms of buffer size)
    public static final int SMS_WIDTH = 256;
    public static final int SMS_HEIGHT = 192;

    // Game Gear visible area within the 256x192 buffer
    public static final int GG_WIDTH = 160;
    public static final int GG_HEIGHT = 144;
    public static final int GG_X_OFFSET = 48; // (256 - 160) / 2
    public static final int GG_Y_OFFSET = 24; // (192 - 144) / 2

    protected static final Dimension DISPLAY_SIZE = new Dimension(SMS_WIDTH, SMS_HEIGHT);

    // VRAM and CRAM
    protected byte[] vRam = new byte[0x4000]; // 16KB Video RAM
    protected int[] cRam = new int[64]; // 64 colours (32 SMS, 64 GG)

    // VDP Registers (16)
    protected int[] vdpReg = new int[16];

    // Status register
    protected int status = 0;

    // Command word state
    protected boolean firstByte = true;
    protected int commandByte = 0;
    protected int location = 0;
    protected int operation = 0;
    protected int readBuffer = 0;

    // Interrupt state
    protected int line = 0;
    protected int counter = 0;
    protected boolean lineIntPending = false;
    protected boolean frameIntPending = false;
    protected boolean irqLine = false;

    // Background priority and sprite collision arrays
    protected boolean[] bgPriority;
    protected boolean[] spriteCol;

    // Rendering control
    protected boolean rendering = true;
    protected boolean ntsc = true;

    // Game Gear mode
    protected boolean isGameGear = false;

    // Game Gear overlay image pixels
    protected int[] ggOverlayPixels;
    protected boolean ggOverlayLoaded = false;
    // Keep an off-screen raster as well.  This makes the VDP usable by
    // debuggers and headless tests where no Swing Display is installed.
    protected int[] localPixels = new int[SMS_WIDTH * SMS_HEIGHT];

    // Reference to parent system
    protected SMS sms;

    // SMS colour palette -> ARGB conversion
    protected static final int[] SMS_TO_ARGB = new int[64];

    /** Fixed TMS9918A palette used by the legacy SMS VDP modes. */
    protected static final int[] TMS_TO_ARGB = {
        0xFF000000, 0xFF000000, 0xFF21C842, 0xFF88D57C,
        0xFF6A5BFF, 0xFF9F91FF, 0xFFBE6F54, 0xFF6ACEEF,
        0xFFDC7855, 0xFFFC9A79, 0xFFCAD34E, 0xFFD8DF82,
        0xFF21B03B, 0xFFC95BBA, 0xFFCCCCCC, 0xFFFFFFFF
    };

    static {
        for (int i = 0; i < 64; i++) {
            int r = (i & 0x03) * 85;
            int g = ((i >> 2) & 0x03) * 85;
            int b = ((i >> 4) & 0x03) * 85;
            SMS_TO_ARGB[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
    }

    // Game Gear colour conversion lookup tables
    // GG format: ----BBBBGGGGRRRR (12 bits)
    protected static final int[] GG_TO_ARGB_LOW = new int[256]; // First byte
    protected static final int[] GG_TO_ARGB_HIGH = new int[16]; // Second byte (high nibble)

    static {
        // First byte contains: GGGGRRRR
        for (int i = 0; i < 256; i++) {
            int r = (i & 0x0F) * 17; // 0-15 -> 0-255
            int g = ((i >> 4) & 0x0F) * 17;
            GG_TO_ARGB_LOW[i] = 0xFF000000 | (r << 16) | (g << 8);
        }
        // Second byte contains: ----BBBB
        for (int i = 0; i < 16; i++) {
            int b = i * 17;
            GG_TO_ARGB_HIGH[i] = b;
        }
    }

    @Override
    public void setDisplay(jemu.ui.Display value) {
        display = value;
        if (value == null) {
            pixels = localPixels;
        } else {
            int[] target = value.getPixels();
            pixels =
                    target != null && target.length >= SMS_WIDTH * SMS_HEIGHT
                            ? target
                            : localPixels;
        }
    }

    public VDP(SMS sms) {
        super("SMS VDP");
        this.sms = sms;

        bgPriority = new boolean[SMS_WIDTH + 8];
        spriteCol = new boolean[SMS_WIDTH];
        ggOverlayPixels = new int[SMS_WIDTH * SMS_HEIGHT];

        // Gradient background for Game Gear overlay
        int off = 0;
        for (int y = 0; y < SMS_HEIGHT; y++) {
            for (int x = 0; x < SMS_WIDTH; x++) {
                // Basis: sehr dunkles Blau
                int r = 0x08;
                int g = 0x0C;
                int b = 0x18;

                // Grid-Linien alle 8 Pixel
                boolean isGridLine = (x % 8 == 0) || (y % 8 == 0);
                if (isGridLine) {
                    r += 0x06;
                    g += 0x0A;
                    b += 0x14;
                }

                // Hellere Linien alle 32 Pixel
                boolean isMajorGrid = (x % 32 == 0) || (y % 32 == 0);
                if (isMajorGrid) {
                    r += 0x08;
                    g += 0x10;
                    b += 0x1C;
                }

                // Radiale Vignette
                int dx = x - SMS_WIDTH / 2;
                int dy = y - SMS_HEIGHT / 2;
                double dist = Math.sqrt(dx * dx + dy * dy);
                double maxDist =
                        Math.sqrt(
                                (SMS_WIDTH / 2) * (SMS_WIDTH / 2)
                                        + (SMS_HEIGHT / 2) * (SMS_HEIGHT / 2));
                double vignette = 1.0 - (dist / maxDist) * 0.4;

                r = (int) (r * vignette);
                g = (int) (g * vignette);
                b = (int) (b * vignette);

                ggOverlayPixels[off++] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }

        // Draw SEGA-style logo at the top
        drawSegaStyleLogo();

        ggOverlayLoaded = true;
        pixels = localPixels;
        reset();
    }

    /** Draw a SEGA-style logo with the characteristic italic bold font. */
    protected void drawSegaStyleLogo() {
        // SEGA blue colors
        int mainColor = 0xFF1570C2; // SEGA blue
        int highlight = 0xFF2090E8; // Lighter highlight
        int shadow = 0xFF0A4080; // Dark shadow
        int outline = 0xFF082850; // Dark outline

        // "SEGA" in big italic bold style (each letter ~12x14 pixels)
        // S - italic style
        int[][] segaS = {
            {0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0, 0},
            {0, 0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0},
            {0, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0},
            {0, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0},
            {0, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0},
            {0, 0, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0},
            {0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 0},
            {0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 0},
            {0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 0},
            {0, 1, 1, 0, 0, 0, 0, 1, 1, 1, 1, 0},
            {0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0},
            {0, 0, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0}
        };

        int[][] segaE = {
            {0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0},
            {0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0},
            {0, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0},
            {0, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0},
            {0, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0},
            {0, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0},
            {0, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0},
            {0, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0},
            {0, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0},
            {0, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0},
            {0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0},
            {0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0}
        };

        int[][] segaG = {
            {0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0, 0},
            {0, 0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0},
            {0, 1, 1, 1, 1, 0, 0, 0, 0, 1, 1, 0},
            {0, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0},
            {0, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0},
            {0, 1, 1, 1, 0, 0, 1, 1, 1, 1, 1, 0},
            {0, 1, 1, 1, 0, 0, 1, 1, 1, 1, 1, 0},
            {0, 1, 1, 1, 0, 0, 0, 0, 1, 1, 1, 0},
            {0, 1, 1, 1, 0, 0, 0, 0, 1, 1, 1, 0},
            {0, 1, 1, 1, 1, 0, 0, 0, 1, 1, 1, 0},
            {0, 0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0},
            {0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0, 0}
        };

        int[][] segaA = {
            {0, 0, 0, 0, 1, 1, 1, 1, 0, 0, 0, 0},
            {0, 0, 0, 1, 1, 1, 1, 1, 1, 0, 0, 0},
            {0, 0, 1, 1, 1, 0, 0, 1, 1, 1, 0, 0},
            {0, 0, 1, 1, 1, 0, 0, 1, 1, 1, 0, 0},
            {0, 1, 1, 1, 0, 0, 0, 0, 1, 1, 1, 0},
            {0, 1, 1, 1, 0, 0, 0, 0, 1, 1, 1, 0},
            {0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0},
            {0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0},
            {1, 1, 1, 0, 0, 0, 0, 0, 0, 1, 1, 1},
            {1, 1, 1, 0, 0, 0, 0, 0, 0, 1, 1, 1},
            {1, 1, 1, 0, 0, 0, 0, 0, 0, 1, 1, 1},
            {1, 1, 1, 0, 0, 0, 0, 0, 0, 1, 1, 1}
        };

        // "GAME GEAR" in smaller but similar style (8x10 pixels)
        int[][] smallG = {
            {0, 0, 1, 1, 1, 1, 1, 0},
            {0, 1, 1, 0, 0, 0, 1, 1},
            {1, 1, 0, 0, 0, 0, 0, 0},
            {1, 1, 0, 0, 1, 1, 1, 0},
            {1, 1, 0, 0, 0, 0, 1, 1},
            {1, 1, 0, 0, 0, 0, 1, 1},
            {0, 1, 1, 0, 0, 1, 1, 0},
            {0, 0, 1, 1, 1, 1, 0, 0}
        };

        int[][] smallA = {
            {0, 0, 1, 1, 1, 1, 0, 0},
            {0, 1, 1, 0, 0, 1, 1, 0},
            {1, 1, 0, 0, 0, 0, 1, 1},
            {1, 1, 0, 0, 0, 0, 1, 1},
            {1, 1, 1, 1, 1, 1, 1, 1},
            {1, 1, 0, 0, 0, 0, 1, 1},
            {1, 1, 0, 0, 0, 0, 1, 1},
            {1, 1, 0, 0, 0, 0, 1, 1}
        };

        int[][] smallM = {
            {1, 1, 0, 0, 0, 0, 1, 1},
            {1, 1, 1, 0, 0, 1, 1, 1},
            {1, 1, 1, 1, 1, 1, 1, 1},
            {1, 1, 0, 1, 1, 0, 1, 1},
            {1, 1, 0, 0, 0, 0, 1, 1},
            {1, 1, 0, 0, 0, 0, 1, 1},
            {1, 1, 0, 0, 0, 0, 1, 1},
            {1, 1, 0, 0, 0, 0, 1, 1}
        };

        int[][] smallE = {
            {1, 1, 1, 1, 1, 1, 1, 1},
            {1, 1, 0, 0, 0, 0, 0, 0},
            {1, 1, 0, 0, 0, 0, 0, 0},
            {1, 1, 1, 1, 1, 1, 0, 0},
            {1, 1, 0, 0, 0, 0, 0, 0},
            {1, 1, 0, 0, 0, 0, 0, 0},
            {1, 1, 0, 0, 0, 0, 0, 0},
            {1, 1, 1, 1, 1, 1, 1, 1}
        };

        int[][] smallR = {
            {1, 1, 1, 1, 1, 1, 0, 0},
            {1, 1, 0, 0, 0, 1, 1, 0},
            {1, 1, 0, 0, 0, 1, 1, 0},
            {1, 1, 1, 1, 1, 1, 0, 0},
            {1, 1, 0, 1, 1, 0, 0, 0},
            {1, 1, 0, 0, 1, 1, 0, 0},
            {1, 1, 0, 0, 0, 1, 1, 0},
            {1, 1, 0, 0, 0, 0, 1, 1}
        };

        // Draw big "SEGA" at top
        int segaX = 100;
        int segaY = 4;
        int segaSpacing = 14;

        drawLetterWithEffects(segaS, segaX, segaY, 12, 12, mainColor, highlight, shadow, outline);
        drawLetterWithEffects(
                segaE, segaX + segaSpacing, segaY, 12, 12, mainColor, highlight, shadow, outline);
        drawLetterWithEffects(
                segaG,
                segaX + segaSpacing * 2,
                segaY,
                12,
                12,
                mainColor,
                highlight,
                shadow,
                outline);
        drawLetterWithEffects(
                segaA,
                segaX + segaSpacing * 3,
                segaY,
                12,
                12,
                mainColor,
                highlight,
                shadow,
                outline);

        // Draw "GAME GEAR" below, centered
        int ggColor = 0xFF44CCFF;
        int ggHighlight = 0xFF88DDFF;
        int ggShadow = 0xFF2288BB;
        int ggOutline = 0xFF115577;

        int ggX = 86;
        int ggY = 176;
        int ggSpacing = 10;
        int wordGap = 6;

        // "GAME"
        drawLetterWithEffects(smallG, ggX, ggY, 8, 8, ggColor, ggHighlight, ggShadow, ggOutline);
        drawLetterWithEffects(
                smallA, ggX + ggSpacing, ggY, 8, 8, ggColor, ggHighlight, ggShadow, ggOutline);
        drawLetterWithEffects(
                smallM, ggX + ggSpacing * 2, ggY, 8, 8, ggColor, ggHighlight, ggShadow, ggOutline);
        drawLetterWithEffects(
                smallE, ggX + ggSpacing * 3, ggY, 8, 8, ggColor, ggHighlight, ggShadow, ggOutline);

        // "GEAR"
        int gearX = ggX + ggSpacing * 4 + wordGap;
        drawLetterWithEffects(smallG, gearX, ggY, 8, 8, ggColor, ggHighlight, ggShadow, ggOutline);
        drawLetterWithEffects(
                smallE, gearX + ggSpacing, ggY, 8, 8, ggColor, ggHighlight, ggShadow, ggOutline);
        drawLetterWithEffects(
                smallA,
                gearX + ggSpacing * 2,
                ggY,
                8,
                8,
                ggColor,
                ggHighlight,
                ggShadow,
                ggOutline);
        drawLetterWithEffects(
                smallR,
                gearX + ggSpacing * 3,
                ggY,
                8,
                8,
                ggColor,
                ggHighlight,
                ggShadow,
                ggOutline);

        // Draw decorative line under logo
        drawHorizontalLine(60, 186, 25, mainColor, highlight);
    }

    /** Draw a letter with SEGA-style 3D effect (outline, shadow, highlight). */
    protected void drawLetterWithEffects(
            int[][] pattern,
            int posX,
            int posY,
            int width,
            int height,
            int mainColor,
            int highlight,
            int shadow,
            int outline) {
        int patternHeight = pattern.length;
        int patternWidth = pattern[0].length;

        // Draw outline (2px offset, dark)
        for (int y = 0; y < patternHeight; y++) {
            for (int x = 0; x < patternWidth; x++) {
                if (pattern[y][x] == 1) {
                    setPixelSafe(posX + x + 2, posY + y + 2, outline);
                }
            }
        }

        // Draw shadow (1px offset)
        for (int y = 0; y < patternHeight; y++) {
            for (int x = 0; x < patternWidth; x++) {
                if (pattern[y][x] == 1) {
                    setPixelSafe(posX + x + 1, posY + y + 1, shadow);
                }
            }
        }

        // Draw main letter
        for (int y = 0; y < patternHeight; y++) {
            for (int x = 0; x < patternWidth; x++) {
                if (pattern[y][x] == 1) {
                    setPixelSafe(posX + x, posY + y, mainColor);
                }
            }
        }

        // Draw highlight on top-left edges
        for (int y = 0; y < patternHeight; y++) {
            for (int x = 0; x < patternWidth; x++) {
                if (pattern[y][x] == 1) {
                    // Check if this is a top or left edge pixel
                    boolean isTopEdge = (y == 0 || pattern[y - 1][x] == 0);
                    boolean isLeftEdge = (x == 0 || pattern[y][x - 1] == 0);
                    if (isTopEdge || isLeftEdge) {
                        setPixelSafe(posX + x, posY + y, highlight);
                    }
                }
            }
        }
    }

    /** Draw a decorative horizontal line with gradient effect. */
    protected void drawHorizontalLine(int x1, int x2, int y, int color1, int color2) {
        int length = x2 - x1;
        for (int x = x1; x <= x2; x++) {
            // Gradient from color1 to color2 and back
            float t = (float) (x - x1) / length;
            float blend = (float) (Math.sin(t * Math.PI));
            int color = blendColors(color1, color2, blend);
            setPixelSafe(x, y, color);
            setPixelSafe(x, y + 1, color);
        }
    }

    /** Blend two colors together. */
    protected int blendColors(int c1, int c2, float t) {
        int a1 = (c1 >> 24) & 0xFF, r1 = (c1 >> 16) & 0xFF, g1 = (c1 >> 8) & 0xFF, b1 = c1 & 0xFF;
        int a2 = (c2 >> 24) & 0xFF, r2 = (c2 >> 16) & 0xFF, g2 = (c2 >> 8) & 0xFF, b2 = c2 & 0xFF;
        int a = (int) (a1 + (a2 - a1) * t);
        int r = (int) (r1 + (r2 - r1) * t);
        int g = (int) (g1 + (g2 - g1) * t);
        int b = (int) (b1 + (b2 - b1) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** Set a pixel safely (with bounds checking). */
    protected void setPixelSafe(int x, int y, int color) {
        if (x >= 0 && x < SMS_WIDTH && y >= 0 && y < SMS_HEIGHT) {
            ggOverlayPixels[y * SMS_WIDTH + x] = color;
        }
    }

    public void reset() {
        firstByte = true;
        lineIntPending = false;
        frameIntPending = false;
        irqLine = false;
        location = 0;
        counter = 0;
        status = 0;
        operation = 0;
        readBuffer = 0;
        line = 0;

        for (int i = 0; i < vdpReg.length; i++) {
            vdpReg[i] = 0;
        }
        vdpReg[2] = 0x0E;
        vdpReg[5] = 0x7E;

        java.util.Arrays.fill(vRam, (byte) 0);
        java.util.Arrays.fill(cRam, 0xFF000000);
        java.util.Arrays.fill(localPixels, 0xFF000000);
        java.util.Arrays.fill(bgPriority, false);
        java.util.Arrays.fill(spriteCol, false);

        updateIRQ(false);
    }

    public void setGameGear(boolean value) {
        this.isGameGear = value;
    }

    public void setNTSC(boolean value) {
        ntsc = value;
    }

    public void setRendering(boolean value) {
        rendering = value;
    }

    public Dimension getDisplaySize(boolean large) {
        return DISPLAY_SIZE;
    }

    // ======================================================================
    // VDP Port Access
    // ======================================================================
    public void controlWrite(int value) {
        boardRegisters.transfer(-1);
        value &= 0xFF;

        if (firstByte) {
            firstByte = false;
            commandByte = value;
        } else {
            firstByte = true;

            if ((value >> 4) == 0x08) {
                int reg = value & 0x0F;
                vdpReg[reg] = commandByte;

                if (reg == 0 && lineIntPending) {
                    if ((commandByte & 0x10) == 0x10) {
                        updateIRQ(true);
                    } else {
                        updateIRQ(false);
                    }
                }
                if (reg == 1 && frameIntPending) {
                    if ((commandByte & 0x20) == 0x20) {
                        updateIRQ(true);
                    } else {
                        if (!lineIntPending || (vdpReg[0] & 0x10) == 0) {
                            updateIRQ(false);
                        }
                    }
                }
            } else {
                operation = (value >> 6) & 0x03;
                location = commandByte | ((value & 0x3F) << 8);

                if (operation == 0) {
                    readBuffer = vRam[location] & 0xFF;
                    location = (location + 1) & 0x3FFF;
                }
            }
        }
    }

    public int controlRead() {
        boardRegisters.transfer(1);
        firstByte = true;
        int statusCopy = status;

        status &= ~0x80 & ~0x40 & ~0x20;
        lineIntPending = false;
        frameIntPending = false;
        updateIRQ(false);

        return statusCopy;
    }

    public void dataWrite(int value) {
        boardRegisters.transfer(-1);
        value &= 0xFF;
        firstByte = true;

        switch (operation) {
            case 0:
            case 1:
            case 2:
                vRam[location] = (byte) value;
                break;

            case 3:
                // CRAM write - different for SMS and GG
                if (isGameGear) {
                    // Game Gear: 12-bit color, two bytes per color
                    int cramAddr = location & 0x3F;
                    if ((cramAddr & 1) == 0) {
                        // First byte: GGGGRRRR
                        cRam[cramAddr >> 1] = GG_TO_ARGB_LOW[value];
                    } else {
                        // Second byte: ----BBBB
                        cRam[(cramAddr - 1) >> 1] |= GG_TO_ARGB_HIGH[value & 0x0F];
                    }
                } else {
                    // SMS: 6-bit color
                    int cramAddr = location & 0x1F;
                    cRam[cramAddr] = SMS_TO_ARGB[value & 0x3F];
                }
                break;
        }

        location = (location + 1) & 0x3FFF;
    }

    public int dataRead() {
        boardRegisters.transfer(1);
        firstByte = true;
        int value = readBuffer;

        readBuffer = vRam[location] & 0xFF;
        location = (location + 1) & 0x3FFF;

        return value;
    }

    public int getVCount() {
        if (ntsc) {
            if (line > 0xDA) {
                return line - 6;
            }
        } else {
            if (line > 0xF2) {
                return line - 0x39;
            }
        }
        return line;
    }

    // ======================================================================
    // Interrupt Generation
    // ======================================================================
    public void interrupts(int lineno) {
        line = lineno;

        if (lineno <= 192) {
            if (lineno == 192) {
                status |= 0x80;
                frameIntPending = true;
            }

            if (counter == 0) {
                counter = vdpReg[10];
                lineIntPending = true;
            } else {
                counter--;
            }

            if (lineIntPending && (vdpReg[0] & 0x10) == 0x10) {
                updateIRQ(true);
            }
        } else {
            counter = vdpReg[10];

            if (frameIntPending && (vdpReg[1] & 0x20) == 0x20 && lineno < 224) {
                updateIRQ(true);
            }
        }
    }

    protected void updateIRQ(boolean assert_) {
        irqLine = assert_;
        if (assert_) {
            sms.z80.setInterrupt(1);
        } else {
            sms.z80.clearInterrupt(1);
        }
    }

    // ======================================================================
    // Rendering
    // ======================================================================
    public void drawLine(int lineno) {
        if (!rendering || pixels == null || lineno >= SMS_HEIGHT) {
            return;
        }

        for (int i = spriteCol.length; i-- != 0; ) {
            spriteCol[i] = false;
        }
        for (int i = bgPriority.length; i-- != 0; ) {
            bgPriority[i] = false;
        }
        // For Game Gear: First draw the overlay for this line
        if (isGameGear && ggOverlayLoaded) {
            int lineStart = lineno * SMS_WIDTH;
            System.arraycopy(ggOverlayPixels, lineStart, pixels, lineStart, SMS_WIDTH);
        }

        if ((vdpReg[1] & 0x40) != 0) {
            if (isTmsMode()) {
                // The SMS/Mark III VDP retains the original TMS9918A
                // modes for SG-1000 compatibility.  They are selected when
                // R0 bit 2 (SMS mode 4) is clear.
                drawTmsBackground(lineno);
                drawTmsSprites(lineno);
            } else {
                drawBackground(lineno);
                drawSprites(lineno);
            }
        } else {
            drawBGColour(lineno);
        }

        // Blank leftmost column (SMS only, not Game Gear)
        if (!isGameGear && (vdpReg[0] & 0x20) == 0x20) {
            blankLeftColumn(lineno);
        }
    }

    /** Check if a pixel position is within the Game Gear visible area. */
    protected boolean isInGGViewport(int x, int y) {
        return x >= GG_X_OFFSET
                && x < (GG_X_OFFSET + GG_WIDTH)
                && y >= GG_Y_OFFSET
                && y < (GG_Y_OFFSET + GG_HEIGHT);
    }

    protected boolean isTmsMode() {
        return (vdpReg[0] & 0x04) == 0;
    }

    protected int getTmsMode() {
        boolean m1 = (vdpReg[1] & 0x10) != 0;
        boolean m2 = (vdpReg[0] & 0x02) != 0;
        boolean m3 = (vdpReg[1] & 0x08) != 0;
        if (m1) return 1; // Text
        if (m2) return 2; // Graphics II
        if (m3) return 3; // Multicolor
        return 0; // Graphics I
    }

    protected int tmsNameBase() {
        return (vdpReg[2] & 0x0F) << 10;
    }

    protected int tmsColorBase() {
        return getTmsMode() == 2 ? (vdpReg[3] & 0x80) << 6 : vdpReg[3] << 6;
    }

    protected int tmsPatternBase() {
        return getTmsMode() == 2 ? (vdpReg[4] & 0x04) << 11 : (vdpReg[4] & 0x07) << 11;
    }

    protected int tmsColour(int index) {
        index &= 0x0F;
        return TMS_TO_ARGB[index == 0 ? (vdpReg[7] & 0x0F) : index];
    }

    protected int tmsVram(int address) {
        return vRam[address & 0x3FFF] & 0xFF;
    }

    protected void drawTmsBackground(int lineno) {
        int background = vdpReg[7] & 0x0F;
        int start = lineno * SMS_WIDTH;
        int mode = getTmsMode();
        if (mode == 1) {
            for (int x = 0; x < SMS_WIDTH; x++) pixels[start + x] = tmsColour(background);
            drawTmsTextLine(lineno, start);
        } else if (mode == 2) {
            drawTmsGraphics2Line(lineno, start);
        } else if (mode == 3) {
            drawTmsMulticolorLine(lineno, start);
        } else {
            drawTmsGraphics1Line(lineno, start);
        }
    }

    protected void drawTmsGraphics1Line(int line, int start) {
        int name = tmsNameBase();
        int color = tmsColorBase();
        int pattern = tmsPatternBase();
        int tileRow = line >> 3;
        int patternRow = line & 7;

        for (int tileX = 0; tileX < 32; tileX++) {
            int tile = tmsVram(name + tileRow * 32 + tileX);
            int patternByte = tmsVram(pattern + tile * 8 + patternRow);
            int colors = tmsVram(color + (tile >> 3));
            int foreground = (colors >> 4) & 0x0F;
            int background = colors & 0x0F;
            int x = tileX << 3;
            for (int bit = 0; bit < 8; bit++) {
                pixels[start + x + bit] =
                        tmsColour((patternByte & (0x80 >> bit)) != 0 ? foreground : background);
            }
        }
    }

    protected void drawTmsGraphics2Line(int line, int start) {
        int name = tmsNameBase();
        int color = tmsColorBase();
        int pattern = tmsPatternBase();
        int tileRow = line >> 3;
        int patternRow = line & 7;
        int zone = tileRow >> 3;
        int patternMask = ((vdpReg[4] & 0x03) << 11) | 0x07FF;
        int colorMask = ((vdpReg[3] & 0x7F) << 6) | 0x003F;

        for (int tileX = 0; tileX < 32; tileX++) {
            int tile = tmsVram(name + tileRow * 32 + tileX);
            int byteOffset = ((tile + (zone << 8)) << 3) + patternRow;
            int patternByte = tmsVram(pattern + (byteOffset & patternMask));
            int colors = tmsVram(color + (byteOffset & colorMask));
            int foreground = (colors >> 4) & 0x0F;
            int background = colors & 0x0F;
            int x = tileX << 3;
            for (int bit = 0; bit < 8; bit++) {
                pixels[start + x + bit] =
                        tmsColour((patternByte & (0x80 >> bit)) != 0 ? foreground : background);
            }
        }
    }

    protected void drawTmsMulticolorLine(int line, int start) {
        int name = tmsNameBase();
        int pattern = tmsPatternBase();
        int tileRow = line >> 3;
        int subRow = (line >> 2) & 1;
        int patternRow = (tileRow & 0x03) * 2 + subRow;

        for (int tileX = 0; tileX < 32; tileX++) {
            int tile = tmsVram(name + tileRow * 32 + tileX);
            int data = tmsVram(pattern + tile * 8 + patternRow);
            int left = (data >> 4) & 0x0F;
            int right = data & 0x0F;
            int x = tileX << 3;
            for (int bit = 0; bit < 4; bit++) {
                pixels[start + x + bit] = tmsColour(left);
                pixels[start + x + 4 + bit] = tmsColour(right);
            }
        }
    }

    protected void drawTmsTextLine(int line, int start) {
        int name = tmsNameBase();
        int pattern = tmsPatternBase();
        int row = line & 7;
        int tileRow = line >> 3;
        int foreground = (vdpReg[7] >> 4) & 0x0F;
        int background = vdpReg[7] & 0x0F;

        for (int tileX = 0; tileX < 40; tileX++) {
            int tile = tmsVram(name + tileRow * 40 + tileX);
            int data = tmsVram(pattern + tile * 8 + row);
            int x = 8 + tileX * 6;
            for (int bit = 0; bit < 6; bit++) {
                pixels[start + x + bit] =
                        tmsColour((data & (0x80 >> bit)) != 0 ? foreground : background);
            }
        }
    }

    protected void drawTmsSprites(int line) {
        int start = line * SMS_WIDTH;
        int table = (vdpReg[5] & 0x7F) << 7;
        int spriteHeight = (vdpReg[1] & 0x02) != 0 ? 16 : 8;
        int magnification = (vdpReg[1] & 0x01) != 0 ? 2 : 1;
        int height = spriteHeight * magnification;
        int[] active = new int[32];
        int activeCount = 0;

        for (int sprite = 0; sprite < 32; sprite++) {
            int y = tmsVram(table + sprite * 4);
            if (y == 208) break;
            int spriteY = y < 224 ? y + 1 : y - 255;
            if (line >= spriteY && line < spriteY + height) {
                active[activeCount++] = sprite;
            }
        }

        if (activeCount > 4 && (status & 0x40) == 0) {
            status = (status & 0xA0) | 0x40 | (active[4] & 0x1F);
        }

        boolean[] occupied = new boolean[SMS_WIDTH];
        int renderCount = Math.min(activeCount, 4);
        for (int i = renderCount - 1; i >= 0; i--) {
            int sprite = active[i];
            int attr = table + sprite * 4;
            int y = tmsVram(attr);
            int spriteY = y < 224 ? y + 1 : y - 255;
            int x = tmsVram(attr + 1);
            if ((vdpReg[0] & 0x08) != 0) x -= 8;
            int patternNumber = tmsVram(attr + 2);
            int spriteColor = tmsVram(attr + 3) & 0x0F;
            int spriteLine = (line - spriteY) / magnification;

            if (spriteHeight == 16) patternNumber &= 0xFC;
            int patternAddress = (vdpReg[6] & 0x07) << 11 | (patternNumber << 3) + spriteLine;
            int left = tmsVram(patternAddress);
            drawTmsSpriteBits(start, x, magnification, left, spriteColor, occupied);
            if (spriteHeight == 16) {
                int right = tmsVram(patternAddress + 16);
                drawTmsSpriteBits(
                        start, x + 8 * magnification, magnification, right, spriteColor, occupied);
            }
        }
    }

    protected void drawTmsSpriteBits(
            int start, int x, int magnification, int bits, int spriteColor, boolean[] occupied) {
        if (spriteColor == 0) return;
        for (int bit = 0; bit < 8; bit++) {
            if ((bits & (0x80 >> bit)) == 0) continue;
            for (int magnified = 0; magnified < magnification; magnified++) {
                int pixelX = x + bit * magnification + magnified;
                if (pixelX < 0 || pixelX >= SMS_WIDTH) continue;
                if (occupied[pixelX]) status |= 0x20;
                occupied[pixelX] = true;
                pixels[start + pixelX] = TMS_TO_ARGB[spriteColor];
            }
        }
    }

    protected void drawBackground(int lineno) {
        int y = lineno;
        int bgt = (vdpReg[2] & 0x0E) << 10;

        int hscroll = 0;
        int startColumn = 0;

        // Top 2 rows not affected by horizontal scrolling (SMS only)
        if (!isGameGear && (vdpReg[0] & 0x40) == 0x40 && y < 16) {
            hscroll = 0;
        } else if (vdpReg[8] != 0) {
            hscroll = vdpReg[8] & 0x07;
            startColumn = 32 - ((vdpReg[8] & 0xFF) >> 3);
        }

        int rowPrecal = y * SMS_WIDTH;

        for (int x = 0; x < SMS_WIDTH; x += 8) {
            if (startColumn >= 32) {
                startColumn = 0;
            }

            int effectiveScrollY;

            if (((vdpReg[0] & 0x80) == 0x80) && (x > 184)) {
                effectiveScrollY = y;
            } else {
                effectiveScrollY = y + (vdpReg[9] & 0xFF);
            }

            if (effectiveScrollY >= 224) {
                effectiveScrollY -= 224;
            }

            int tileRow = (effectiveScrollY >> 3);
            int tileLine = effectiveScrollY & 7;

            int ntAddr = bgt + (startColumn << 1) + (tileRow << 6);
            ntAddr &= 0x3FFF;

            int firstbyte = vRam[ntAddr] & 0xFF;
            int secondbyte = vRam[(ntAddr + 1) & 0x3FFF] & 0xFF;

            boolean priority = (secondbyte & 0x10) != 0;
            int palette = (secondbyte & 0x08) != 0 ? 16 : 0;
            boolean vFlip = (secondbyte & 0x04) != 0;
            boolean hFlip = (secondbyte & 0x02) != 0;
            int tileIndex = firstbyte | ((secondbyte & 0x01) << 8);

            int lineInPattern = vFlip ? (7 - tileLine) : tileLine;
            int patternAddr = (tileIndex << 5) + (lineInPattern << 2);

            int b0 = vRam[patternAddr & 0x3FFF] & 0xFF;
            int b1 = vRam[(patternAddr + 1) & 0x3FFF] & 0xFF;
            int b2 = vRam[(patternAddr + 2) & 0x3FFF] & 0xFF;
            int b3 = vRam[(patternAddr + 3) & 0x3FFF] & 0xFF;

            for (int px = 0; px < 8; px++) {
                int bit = hFlip ? (1 << px) : (0x80 >> px);

                int colour = 0;
                if ((b0 & bit) != 0) {
                    colour |= 0x01;
                }
                if ((b1 & bit) != 0) {
                    colour |= 0x02;
                }
                if ((b2 & bit) != 0) {
                    colour |= 0x04;
                }
                if ((b3 & bit) != 0) {
                    colour |= 0x08;
                }

                int xpos = x + px + hscroll;
                if (xpos >= SMS_WIDTH) {
                    xpos -= SMS_WIDTH;
                }

                bgPriority[xpos] = priority && (colour != 0);

                if (xpos >= 0 && xpos < SMS_WIDTH) {
                    // For Game Gear: Only draw within the viewport
                    if (!isGameGear || isInGGViewport(xpos, y)) {
                        pixels[rowPrecal + xpos] = cRam[colour + palette];
                    }
                }
            }

            startColumn++;
        }
    }

    protected void drawSprites(int lineno) {
        int sat = (vdpReg[5] & 0x7E) << 7;

        int height = 8;
        boolean zoomed = false;

        if ((vdpReg[1] & 0x02) == 0x02) {
            height = 16;
        }

        if ((vdpReg[1] & 0x01) == 0x01) {
            height <<= 1;
            zoomed = true;
        }

        int count = 0;
        int rowPrecal = lineno * SMS_WIDTH;

        for (int sprite = 0; sprite < 64; sprite++) {
            if (count >= 8) {
                status |= 0x40;
                return;
            }

            int y = vRam[sat + sprite] & 0xFF;

            if (y == 208) {
                return;
            }

            y++;

            if (y > 240) {
                y -= 256;
            }

            if (lineno >= y && (lineno - y) < height) {
                int attrAddr = sat + 0x80 + (sprite << 1);
                int x = vRam[attrAddr] & 0xFF;
                int tileIndex = vRam[attrAddr + 1] & 0xFF;

                if ((vdpReg[6] & 0x04) == 0x04) {
                    tileIndex |= 0x100;
                }

                if ((vdpReg[1] & 0x02) == 0x02) {
                    tileIndex &= ~0x01;
                }

                if ((vdpReg[0] & 0x08) == 0x08) {
                    x -= 8;
                }

                int spriteRow = lineno - y;
                if (zoomed) {
                    spriteRow >>= 1;
                }

                int tileAddr = (tileIndex << 5) + (spriteRow << 2);

                int b0 = vRam[tileAddr] & 0xFF;
                int b1 = vRam[tileAddr + 1] & 0xFF;
                int b2 = vRam[tileAddr + 2] & 0xFF;
                int b3 = vRam[tileAddr + 3] & 0xFF;

                if (!zoomed) {
                    for (int bit = 0x80, px = 0; bit != 0; bit >>= 1, px++) {
                        if (x + px >= 0 && x + px < SMS_WIDTH) {
                            plotSpritePixel(
                                    x + px, lineno, rowPrecal + x + px, b0, b1, b2, b3, bit);
                        }
                    }
                } else {
                    int px = 0;
                    for (int bit = 0x80; bit != 0; bit >>= 1) {
                        if (x + px >= 0 && x + px + 1 < SMS_WIDTH) {
                            plotSpritePixel(
                                    x + px, lineno, rowPrecal + x + px, b0, b1, b2, b3, bit);
                            plotSpritePixel(
                                    x + px + 1,
                                    lineno,
                                    rowPrecal + x + px + 1,
                                    b0,
                                    b1,
                                    b2,
                                    b3,
                                    bit);
                        }
                        px += 2;
                    }
                }

                count++;
            }
        }
    }

    protected void plotSpritePixel(
            int x, int y, int pixelPos, int b0, int b1, int b2, int b3, int bit) {
        // For Game Gear: Only draw within the viewport
        if (isGameGear && !isInGGViewport(x, y)) {
            return;
        }

        int colour = 0;
        if ((b0 & bit) != 0) {
            colour |= 0x01;
        }
        if ((b1 & bit) != 0) {
            colour |= 0x02;
        }
        if ((b2 & bit) != 0) {
            colour |= 0x04;
        }
        if ((b3 & bit) != 0) {
            colour |= 0x08;
        }

        if (colour == 0) {
            return;
        }
        if (bgPriority[x]) {
            return;
        }

        if (pixelPos >= 0 && pixelPos < pixels.length) {
            if (!spriteCol[x]) {
                spriteCol[x] = true;
                pixels[pixelPos] = cRam[colour + 16];
            } else {
                status |= 0x20;
            }
        }
    }

    protected void drawBGColour(int lineno) {
        int colour = cRam[16 + (vdpReg[7] & 0x0F)];
        int start = lineno * SMS_WIDTH;
        int end = start + SMS_WIDTH;
        if (end > pixels.length) {
            end = pixels.length;
        }

        if (isGameGear) {
            // For Game Gear: Draw overlay first, then fill only the viewport
            if (ggOverlayLoaded) {
                System.arraycopy(ggOverlayPixels, start, pixels, start, SMS_WIDTH);
            }
            // Fill only the GG viewport area
            if (lineno >= GG_Y_OFFSET && lineno < GG_Y_OFFSET + GG_HEIGHT) {
                int ggStart = start + GG_X_OFFSET;
                int ggEnd = ggStart + GG_WIDTH;
                for (int i = ggStart; i < ggEnd; i++) {
                    pixels[i] = colour;
                }
            }
        } else {
            // SMS: Fill entire line
            for (int i = start; i < end; i++) {
                pixels[i] = colour;
            }
        }
    }

    protected void blankLeftColumn(int lineno) {
        int colour = cRam[16 + (vdpReg[7] & 0x0F)];
        int start = lineno * SMS_WIDTH;
        int end = start + 8;
        if (end > pixels.length) {
            end = pixels.length;
        }
        for (int i = start; i < end; i++) {
            pixels[i] = colour;
        }
    }

    // ======================================================================
    // Debugging
    // ======================================================================
    public int getReg(int index) {
        return vdpReg[index & 0x0F];
    }

    public int getStatus() {
        return status;
    }

    public byte[] getVRAM() {
        return vRam;
    }

    public int[] getCRAM() {
        return cRam;
    }
}
