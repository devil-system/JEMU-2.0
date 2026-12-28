/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      An interface to provide emulation timing for a Computer/Device.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc.emulation.core.device;

/**
 * An interface to provide emulation timing for a Computer/Device.
 *
 * @author Richard Wilson
 */
public interface ComputerTimer {

    public long getCount();

    public long getUpdates();

    public long getDeviation();

    public long getRate();

    public void resync();
}
