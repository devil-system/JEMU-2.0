/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      LED-only adapter; never used by the floppy controller or image chooser.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import jemu.core.device.storage.floppy.Drive;

/** LED-only adapter; never used by the floppy controller or image chooser. */
final class HardDriveActivity extends Drive {
    private int frames;

    HardDriveActivity(int unit) {
        super(1);
        name = "HD" + unit;
    }

    @Override
    public boolean isHardDisk() {
        return true;
    }

    void pulse() {
        frames = 3;
        setActive(true);
    }

    void frame() {
        if (frames > 0 && --frames == 0) setActive(false);
    }

    void clear() {
        frames = 0;
        setActive(false);
    }
}
