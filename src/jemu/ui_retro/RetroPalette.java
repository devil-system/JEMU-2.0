/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Two launch-time skins sharing exactly the same controls and emulator logic.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import java.awt.Color;

/** Two launch-time skins sharing exactly the same controls and emulator logic. */
public final class RetroPalette {
    public static final String SETTING = "jemu.retro.bright";

    private RetroPalette() {}

    public static boolean isBright() {
        return Boolean.getBoolean(SETTING);
    }

    public static Color color(int rgb) {
        if (!isBright()) return new Color(rgb);
        switch (rgb) {
            case 0x1A1A1E:
                return new Color(0xBEB49E);
            case 0x252528:
            case 0x252525:
                return new Color(0xDED5BF);
            case 0x2A2A2E:
            case 0x2A2A2A:
                return new Color(0xE7DEC9);
            case 0x222225:
                return new Color(0xD5CAB2);
            case 0x3A3A3A:
                return new Color(0xA99B80);
            case 0x3A3A3E:
                return new Color(0xCEC0A3);
            case 0x4A4A5A:
                return new Color(0xC4B698);
            case 0x4A6A9A:
                return new Color(0x79603C);
            case 0xCCCCCC:
            case 0xDDDDDD:
            case 0xEEEEEE:
            case 0xFFFFFF:
                return new Color(0x3E382E);
            case 0xAAAAAA:
            case 0x888888:
                return new Color(0x62594B);
            case 0x666666:
                return new Color(0x766B59);
            case 0x55AA55:
                return new Color(0x347139);
            case 0xAAAA55:
                return new Color(0x876B24);
            case 0xAA5555:
                return new Color(0xA13F35);
            case 0x2A6A9A:
                return new Color(0x837454);
            case 0x3A4A5A:
                return new Color(0xBFB8AA);
            default:
                int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
                if (Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) < 18 && r < 100) {
                    int level = 225 - r / 2;
                    return new Color(level, level - 9, level - 27);
                }
                return new Color(rgb);
        }
    }
}
