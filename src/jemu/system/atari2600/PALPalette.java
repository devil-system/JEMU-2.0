/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Atari 2600 PAL Color Palette.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atari2600;

/**
 * Atari 2600 PAL Color Palette.
 *
 * <p>PAL TIA uses a different color encoding than NTSC. PAL has fewer distinct hues (16 hues but
 * some are duplicated).
 *
 * @author Markus
 */
public class PALPalette {

    protected static final int[] PALETTE = {
        // Hue 0 (Grey)
        0xFF000000, 0xFF1A1A1A, 0xFF393939, 0xFF5B5B5B,
        0xFF7E7E7E, 0xFFA2A2A2, 0xFFC7C7C7, 0xFFEDEDED,
        // Hue 1
        0xFF000000, 0xFF1A1A1A, 0xFF393939, 0xFF5B5B5B,
        0xFF7E7E7E, 0xFFA2A2A2, 0xFFC7C7C7, 0xFFEDEDED,
        // Hue 2 (Yellow)
        0xFF2B1500, 0xFF4D3700, 0xFF705A00, 0xFF937D00,
        0xFFB6A100, 0xFFD9C500, 0xFFFCE914, 0xFFFFF950,
        // Hue 3 (Green-Yellow)
        0xFF1E2900, 0xFF404B00, 0xFF636E00, 0xFF869100,
        0xFFA9B500, 0xFFCCD800, 0xFFEFFB0E, 0xFFF4FF4A,
        // Hue 4 (Green)
        0xFF083400, 0xFF2A5600, 0xFF4D7900, 0xFF709C00,
        0xFF93C000, 0xFFB6E400, 0xFFD9FF13, 0xFFE5FF4F,
        // Hue 5 (Green-Cyan)
        0xFF003400, 0xFF005613, 0xFF007936, 0xFF009C59,
        0xFF00C07D, 0xFF10E4A0, 0xFF33FFC4, 0xFF5FFFE8,
        // Hue 6 (Cyan)
        0xFF002B14, 0xFF004D36, 0xFF007059, 0xFF00937D,
        0xFF00B7A0, 0xFF00DBC4, 0xFF13FFE8, 0xFF4FFFFF,
        // Hue 7 (Cyan-Blue)
        0xFF001B37, 0xFF003D59, 0xFF00607C, 0xFF00839F,
        0xFF00A7C3, 0xFF00CBE7, 0xFF13EFFF, 0xFF4FF6FF,
        // Hue 8 (Blue)
        0xFF000A49, 0xFF002C6B, 0xFF004F8E, 0xFF0072B1,
        0xFF0096D5, 0xFF00BAF8, 0xFF13DEFF, 0xFF4FE9FF,
        // Hue 9 (Blue-Purple)
        0xFF0A004D, 0xFF2C1A6F, 0xFF4F3D92, 0xFF7260B5,
        0xFF9584D9, 0xFFB8A8FC, 0xFFDBCCFF, 0xFFF0E8FF,
        // Hue 10 (Purple)
        0xFF21003F, 0xFF430F61, 0xFF663284, 0xFF8955A7,
        0xFFAC79CB, 0xFFCF9DEE, 0xFFF2C1FF, 0xFFFDE3FF,
        // Hue 11 (Purple-Red)
        0xFF310025, 0xFF530647, 0xFF76296A, 0xFF994C8D,
        0xFFBC70B1, 0xFFDF94D4, 0xFFFFB8F7, 0xFFFFDAFF,
        // Hue 12 (Red)
        0xFF370009, 0xFF59042B, 0xFF7C274E, 0xFF9F4A71,
        0xFFC26E95, 0xFFE592B8, 0xFFFFB6DB, 0xFFFFD8FE,
        // Hue 13 (Red-Orange)
        0xFF300000, 0xFF521800, 0xFF753B00, 0xFF985E17,
        0xFFBB823A, 0xFFDEA65D, 0xFFFFCA81, 0xFFFFECA5,
        // Hue 14 (Orange)
        0xFF2B0B00, 0xFF4D2D00, 0xFF705000, 0xFF937300,
        0xFFB69700, 0xFFD9BB00, 0xFFFCDF18, 0xFFFFF454,
        // Hue 15 (Orange-Yellow)
        0xFF2B1500, 0xFF4D3700, 0xFF705A00, 0xFF937D00,
        0xFFB6A100, 0xFFD9C500, 0xFFFCE914, 0xFFFFF950
    };

    public static int[] getPalette() {
        return PALETTE.clone();
    }
}
