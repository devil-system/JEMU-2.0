/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides an interface to listen for the active state of a Disc Drive.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.storage.floppy;

/**
 * Provides an interface to listen for the active state of a Disc Drive.
 *
 * @author Richard Wilson
 */
public interface DriveListener {

    public void driveActiveChanged(Drive drive, boolean active);
}
