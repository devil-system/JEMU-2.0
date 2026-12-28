/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Defines the CRTC Listener contract used by emulator components.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.crtc;

/**
 * Title: JEMU Description: The Java Emulation Platform Copyright: Copyright (c) 2002 Company:
 *
 * @author
 * @version 1.0
 */
public interface CRTCListener {

    public void hSyncStart();

    public void hSyncEnd();

    public void vDispStart();

    public void hSync();

    public void vSync(boolean interlace);

    public void hDispStart();

    public void vSyncStart();

    public void vSyncEnd();

    public void hDispEnd();

    public void cursor();
}
