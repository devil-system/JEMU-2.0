/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulates the real-time clock and calendar registers (CRTC).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.crtc;

import jemu.core.*;
import jemu.core.device.*;

/**
 * Title: JEMU Description: The Java Emulation Platform Copyright: Copyright (c) 2002 Company:
 *
 * @author
 * @version 1.0
 */
public abstract class CRTC extends Device {
    protected CRTCListener listener;

    public CRTC(String type) {
        super(type);
    }

    public void setCRTCListener(CRTCListener listener) {
        this.listener = listener;
    }
}
