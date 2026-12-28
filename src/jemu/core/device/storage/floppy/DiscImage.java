/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides an abstract Disc Image class.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.storage.floppy;

import jemu.core.device.storage.*;

/**
 * Provides an abstract Disc Image class. With some ability to get/set sector information for each
 * cylinder and head.
 *
 * @author Richard Wilson
 */
public abstract class DiscImage implements SectorDevice {

    protected String name;

    public DiscImage(String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }
}
