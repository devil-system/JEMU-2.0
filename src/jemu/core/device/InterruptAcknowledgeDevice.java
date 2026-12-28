/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Defines the Interrupt Acknowledge Device contract used by emulator components.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device;

public interface InterruptAcknowledgeDevice {
    /** Returns an interrupt vector number, or a negative value for autovector. */
    int acknowledgeInterrupt(int level);
}
