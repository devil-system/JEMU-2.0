/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Loads, stores and exposes emulator settings and temporary setting overrides.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.wav2cpc;

final class Settings {
    static final String WINDOW_POS_X = "WAV2CPC_WINDOW_X",
            WINDOW_POS_Y = "WAV2CPC_WINDOW_Y",
            STYLE = "WAV2CPC_STYLE";

    static void set(String key, String value) {
        jemu.ui.Settings.set(key, value);
    }

    static int getInt(String key, int value) {
        return jemu.ui.Settings.getInt(key, value);
    }
}
