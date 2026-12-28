/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the shared Device Mapping emulation component.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device;

/**
 * Title: JEMU Description: The Java Emulation Platform Copyright: Copyright (c) 2002 Company:
 *
 * @author
 * @version 1.0
 */
public class DeviceMapping {

    protected Device device;
    protected int mask;
    protected int test;

    public DeviceMapping(Device device, int mask, int test) {
        this.device = device;
        this.mask = mask;
        this.test = test;
    }

    /** Side-effect-free routing metadata for optional debugger observers. */
    public boolean matchesPort(int port) {
        return (port & mask) == test;
    }

    public Device getMappedDevice() {
        return device;
    }

    public int readPort(int port) {
        return (port & mask) == test ? device.readPort(port) : -1;
    }

    public int readPortWord(int port) {
        return (port & mask) == test ? device.readPortWord(port) : -1;
    }

    public int readPortDword(int port) {
        return (port & mask) == test ? device.readPortDword(port) : -1;
    }

    public void writePort(int port, int value) {
        if ((port & mask) == test) device.writePort(port, value);
    }

    public void writePortWord(int port, int value) {
        if ((port & mask) == test) device.writePortWord(port, value);
    }

    public void writePortDword(int port, int value) {
        if ((port & mask) == test) device.writePortDword(port, value);
    }
}
