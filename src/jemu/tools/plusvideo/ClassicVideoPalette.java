/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      CPC gate-array colour numbers, represented as 12-bit GRB for host previews.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;
/** CPC gate-array colour numbers, represented as 12-bit GRB for host previews. */
public final class ClassicVideoPalette {
    private ClassicVideoPalette() {}

    public static final int[] HARDWARE = {
        0x666, 0x666, 0xF06, 0xFF6, 0x006, 0x0F6, 0x606, 0x6F6, 0x0F6, 0xFF6, 0xFF0, 0xFFF, 0x0F0,
        0x0FF, 0x6F0, 0x6FF, 0x006, 0xF06, 0xF00, 0xF0F, 0x000, 0x00F, 0x600, 0x60F, 0x066, 0xF66,
        0xF60, 0xF6F, 0x060, 0x06F, 0x660, 0x66F
    };

    public static int color(int c) {
        return ((c >> 4) & 15) * 17 << 16 | ((c >> 8) & 15) * 17 << 8 | (c & 15) * 17;
    }

    public static int hardware(int code) {
        for (int i = 0; i < 32; i++) if (HARDWARE[i] == code) return i;
        throw new IllegalArgumentException("Not a CPC colour: " + code);
    }

    public static int nearest(int code) {
        int rgb = PlusVideoCodec.color(code), best = 0, distance = Integer.MAX_VALUE;
        for (int c : HARDWARE) {
            int v = color(c),
                    dr = (rgb >> 16 & 255) - (v >> 16 & 255),
                    dg = (rgb >> 8 & 255) - (v >> 8 & 255),
                    db = (rgb & 255) - (v & 255);
            int d = 2 * dr * dr + 3 * dg * dg + db * db;
            if (d < distance) {
                distance = d;
                best = c;
            }
        }
        return best;
    }
}
