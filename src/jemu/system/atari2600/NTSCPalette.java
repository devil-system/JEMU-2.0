/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Atari 2600 NTSC Color Palette.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atari2600;

/**
 * Atari 2600 NTSC Color Palette.
 *
 * <p>The TIA generates 128 colors (7 bits: luminance 4 bits + hue 4 bits). Color register values
 * are 8-bit, but bit 0 is ignored (128 unique colors).
 *
 * @author Markus
 */
public class NTSCPalette {

    /** Full 128-entry NTSC palette. Index = color register value >> 1 (0-127). */
    protected static final int[] PALETTE = {
        // Hue 0 (Grey)
        0xFF000000, 0xFF1A1A1A, 0xFF393939, 0xFF5B5B5B,
        0xFF7E7E7E, 0xFFA2A2A2, 0xFFC7C7C7, 0xFFEDEDED,
        // Hue 1 (Gold)
        0xFF190200, 0xFF3A1F00, 0xFF5D4100, 0xFF826400,
        0xFFA78800, 0xFFCCAD00, 0xFFF2D219, 0xFFFFF84F,
        // Hue 2 (Orange)
        0xFF370000, 0xFF5C1600, 0xFF813800, 0xFFA65B00,
        0xFFCC7E03, 0xFFF2A232, 0xFFFFC75E, 0xFFFFED8C,
        // Hue 3 (Red-Orange)
        0xFF470000, 0xFF6E0800, 0xFF932B00, 0xFFB84F00,
        0xFFDD7224, 0xFFFF9753, 0xFFFFBC80, 0xFFFFE2AE,
        // Hue 4 (Pink)
        0xFF470000, 0xFF6F0018, 0xFF94003C, 0xFFBA1D61,
        0xFFDF4186, 0xFFFF66AB, 0xFFFF8BD1, 0xFFFFB1F7,
        // Hue 5 (Purple)
        0xFF370060, 0xFF5D0086, 0xFF8200AA, 0xFFA722CE,
        0xFFCC47F2, 0xFFF16CFF, 0xFFFF91FF, 0xFFFFB7FF,
        // Hue 6 (Purple-Blue)
        0xFF1A0098, 0xFF3F11BE, 0xFF6434E2, 0xFF8958FF,
        0xFFAE7DFF, 0xFFD3A2FF, 0xFFF8C7FF, 0xFFFFEDFF,
        // Hue 7 (Blue)
        0xFF0000B4, 0xFF1215DA, 0xFF3738FE, 0xFF5C5CFF,
        0xFF8181FF, 0xFFA6A6FF, 0xFFCBCBFF, 0xFFF0F0FF,
        // Hue 8 (Blue)
        0xFF0000A4, 0xFF0020CA, 0xFF0843EE, 0xFF2D67FF,
        0xFF528CFF, 0xFF77B1FF, 0xFF9CD6FF, 0xFFC1FBFF,
        // Hue 9 (Light Blue)
        0xFF00006C, 0xFF003092, 0xFF0053B6, 0xFF0077DA,
        0xFF249BFE, 0xFF49C0FF, 0xFF6EE5FF, 0xFF93FFFF,
        // Hue 10 (Turquoise)
        0xFF000F1A, 0xFF003540, 0xFF005864, 0xFF007C88,
        0xFF00A0AC, 0xFF23C4D0, 0xFF48E9F4, 0xFF6DFFFF,
        // Hue 11 (Green-Blue)
        0xFF001E00, 0xFF004400, 0xFF006808, 0xFF008C2C,
        0xFF00B050, 0xFF20D474, 0xFF45F898, 0xFF6AFFBC,
        // Hue 12 (Green)
        0xFF002400, 0xFF004A00, 0xFF006E00, 0xFF0D9200,
        0xFF32B600, 0xFF57DA12, 0xFF7CFE38, 0xFFA1FF5E,
        // Hue 13 (Yellow-Green)
        0xFF001E00, 0xFF0A4000, 0xFF2C6200, 0xFF508600,
        0xFF74AA00, 0xFF98CE00, 0xFFBCF200, 0xFFE2FF34,
        // Hue 14 (Orange-Green)
        0xFF0C0B00, 0xFF2E2D00, 0xFF514F00, 0xFF747200,
        0xFF999600, 0xFFBEBA16, 0xFFE3DE42, 0xFFFFFF70,
        // Hue 15 (Light Orange)
        0xFF1C0000, 0xFF3E1C00, 0xFF613E00, 0xFF856200,
        0xFFAA8600, 0xFFCFAB0C, 0xFFF4D038, 0xFFFFF666
    };

    public static int[] getPalette() {
        return PALETTE.clone();
    }

    /** B&W palette (monochrome). */
    public static int[] getBWPalette() {
        int[] bw = new int[128];
        for (int i = 0; i < 128; i++) {
            int color = PALETTE[i];
            int r = (color >> 16) & 0xFF;
            int g = (color >> 8) & 0xFF;
            int b = color & 0xFF;
            int lum = (int) (r * 0.299 + g * 0.587 + b * 0.114);
            bw[i] = 0xFF000000 | (lum << 16) | (lum << 8) | lum;
        }
        return bw;
    }
}
