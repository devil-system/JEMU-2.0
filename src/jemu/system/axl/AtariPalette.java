/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Atari 800XL Color Palette Generates the 256-color NTSC/PAL palette using the
 *               same algorithm as the JavaScript emulator.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// === FILE: jemu/system/axl/AtariPalette.java ===
package jemu.system.axl;

/**
 * Atari 800XL Color Palette
 *
 * <p>Generates the 256-color NTSC/PAL palette using the same algorithm as the JavaScript emulator.
 */
public class AtariPalette {

    public static int[] createPalette() {
        int[] palette = new int[256];

        double[] hueAngle = {
            0.0, 163.0, 150.0, 109.0, 42.0, 17.0, -3.0, -14.0, -26.0, -53.0, -80.0, -107.0, -134.0,
            -161.0, -188.0, -197.0
        };

        double contrast = 1.0;
        double brightness = 0.9;

        for (int lum = 0; lum < 16; lum++) {
            for (int hue = 0; hue < 16; hue++) {
                double dS, dY;

                if (lum == 0) {
                    // WICHTIG: Luma 0 ist auf dem Atari immer strikt Schwarz,
                    // unabhängig vom Hue!
                    dS = 0.0;
                    dY = 0.0;
                } else if (hue == 0) {
                    dS = 0.0;
                    dY = (lum / 15.0) * contrast;
                } else {
                    // Sättigung leicht an die Helligkeit koppeln, um leuchtende
                    // Schatten bei sehr dunklen Farben zu verhindern
                    dS = 0.5 * Math.min(1.0, lum / 4.0);
                    dY = ((lum + brightness) / (15.0 + brightness)) * contrast;
                }

                double angle = (hueAngle[hue] / 180.0) * Math.PI;
                double dR = dY + dS * Math.sin(angle);
                double dG =
                        dY
                                - (27.0 / 53.0) * dS * Math.sin(angle)
                                - (10.0 / 53.0) * dS * Math.cos(angle);
                double dB = dY + dS * Math.cos(angle);

                int r = clamp((int) (dR * 256.0));
                int g = clamp((int) (dG * 256.0));
                int b = clamp((int) (dB * 256.0));

                int idx = lum + hue * 16;
                palette[idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }

        return palette;
    }

    private static int clamp(int x) {
        if (x < 0) return 0;
        if (x > 255) return 255;
        return x;
    }
}
