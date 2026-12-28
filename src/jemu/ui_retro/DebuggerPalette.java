/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Scoped construction palette.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import java.awt.Color;
import java.util.function.Supplier;

/**
 * Scoped construction palette. Each widget captures its own colors; opening another UI later does
 * not change an existing debugger or Swing defaults.
 */
public final class DebuggerPalette {
    private static final ThreadLocal<Boolean> TERMINAL = new ThreadLocal<>();

    private DebuggerPalette() {}

    public static <T> T terminal(Supplier<T> factory) {
        Boolean previous = TERMINAL.get();
        TERMINAL.set(Boolean.TRUE);
        try {
            return factory.get();
        } finally {
            if (previous == null) TERMINAL.remove();
            else TERMINAL.set(previous);
        }
    }

    static Color color(int rgb) {
        if (!Boolean.TRUE.equals(TERMINAL.get())) return new Color(rgb);
        switch (rgb) {
            case 0x1e1e1e:
                return new Color(0x081419);
            case 0x252526:
                return new Color(0x102129);
            case 0x2d2d30:
            case 0x2a2a2e:
            case 0x2a2d2e:
                return new Color(0x162b33);
            case 0x3f3f46:
            case 0x333333:
                return new Color(0x304b51);
            case 0x4a90d9:
            case 0x569cd6:
                return new Color(0x72dfcc);
            case 0xd4d4d4:
                return new Color(0xd6e4df);
            case 0x808080:
            case 0x858585:
                return new Color(0x829c9e);
            case 0xb5cea8:
            case 0xce9178:
            case 0xdcdcaa:
                return new Color(0xf1c17b);
            case 0x264f78:
                return new Color(0x214c54);
            case 0x6a9955:
                return new Color(0xa5d6a0);
            case 0xf44747:
            case 0xe51400:
                return new Color(0xff8179);
            case 0x6b2020:
                return new Color(0x613331);
            case 0x3a3a3c:
                return new Color(0x213940);
            case 0x4a4a4e:
            case 0x5a5a5e:
                return new Color(0x3c656b);
            case 0x2a2a2c:
                return new Color(0x15272e);
            case 0x5a5a5c:
                return new Color(0x577175);
            default:
                return new Color(rgb);
        }
    }
}
