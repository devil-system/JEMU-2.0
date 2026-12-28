/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      A Sound Device is connected to a SoundPlayer to provide sound.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc.emulation.core.device.sound;

import jemu.tools.sid2cpc.emulation.core.device.*;

/**
 * A Sound Device is connected to a SoundPlayer to provide sound.
 *
 * @author Richard Wilson
 */
public class SoundDevice extends Device {

    protected SoundPlayer player;

    /** Creates a new instance of SoundDevice */
    public SoundDevice(String name) {
        super(name);
    }

    public SoundPlayer getSoundPlayer() {
        return player;
    }
}
