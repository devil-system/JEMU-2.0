/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Local reset wiring; do not change the controller shared with the BBC.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atom;

import jemu.core.device.storage.floppy.I8271;

/** Local reset wiring; do not change the controller shared with the BBC. */
final class AtomFDC extends I8271 {
    void hardReset() {
        super.reset();
        result = data = param = command = offset = sectors = 0;
        select0 = select1 = false;
        buffer = null;
        if (drive != null) drive.setActive(false);
        drive = null;
        setStatus(0);
    }
}
