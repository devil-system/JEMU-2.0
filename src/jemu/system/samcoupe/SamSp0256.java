/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Blue Alpha VoiceBox configuration of the shared SP0256 core.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.samcoupe;

/** Blue Alpha VoiceBox configuration of the shared SP0256 core. */
final class SamSp0256 extends jemu.core.device.sound.SP0256 {
    SamSp0256(int sampleRate) {
        super(sampleRate);
    }
}
