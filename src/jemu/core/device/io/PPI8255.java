/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the shared PPI8255 emulation component.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.io;

import jemu.core.*;
import jemu.core.device.*;

/**
 * Title: JEMU Description: The Java Emulation Platform Copyright: Copyright (c) 2002 Company:
 *
 * @author
 * @version 1.0
 */
public class PPI8255 extends Device implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public static final int PORT_A = 0;
    public static final int PORT_B = 1;
    public static final int PORT_C = 2;
    public static final int PORT_CONTROL = 3;

    protected int portLowMask = 0x01;
    protected int portLowTest = 0x01;
    protected int portHighMask = 0x02;
    protected int portHighTest = 0x02;
    protected boolean plusMode = false;
    protected int controlValue = 0x9b;

    protected IOPort[] ports =
            new IOPort[] {
                new IOPort(IOPort.READ),
                new IOPort(IOPort.READ),
                new IOPort(IOPort.READ),
                new IOPort(IOPort.WRITE)
            };

    public PPI8255() {
        super("8255 PPI");
    }

    public void setPortMasks(int lowMask, int lowTest, int highMask, int highTest) {
        portLowMask = lowMask;
        portLowTest = lowTest;
        portHighMask = highMask;
        portHighTest = highTest;
    }

    /** Select the CPC Plus board wiring around the otherwise standard 8255. */
    public void setPlusMode(boolean value) {
        plusMode = value;
        reset();
    }

    @Override
    public void reset() {
        if (plusMode) {
            // Plus power-on latches are zero, but mode changes later preserve them.
            ports[PORT_A].setOutput(0);
            ports[PORT_B].setOutput(0);
            ports[PORT_C].setOutput(0);
        }
        setControl(plusMode ? 0x12 : 0x9b);
    }

    public int readPort(int port) {
        boardRegisters.transfer(1);
        int selPort = (port & portHighMask) == portHighTest ? 2 : 0;
        if ((port & portLowMask) == portLowTest) selPort++;
        if (plusMode && selPort == PORT_CONTROL) {
            // The Plus ASIC's PPI readback is not the stored mode byte. This is the
            // behaviour measured by Caprice/JavaCPC diagnostics.
            return controlValue <= 0x7f || (controlValue & 0x10) != 0 ? 0xff : 0x00;
        }
        int result = ports[selPort].read();
        return result;
    }

    public void writePort(int port, int value) {
        boardRegisters.transfer(-1);
        int selPort = (port & portHighMask) == portHighTest ? 2 : 0;
        if ((port & portLowMask) == portLowTest) selPort++;
        if (selPort == PORT_CONTROL) {
            if ((value & 0x80) == 0) { // Bit Set/Reset
                IOPort ioPort = ports[PORT_C];
                int mask = 1 << ((value >> 1) & 0x07);

                if ((value & 0x01) == 0) // Reset Bit
                ioPort.write(ioPort.readOutput() & (mask ^ 0xff));
                else // Set Bit
                ioPort.write(ioPort.readOutput() | mask);
            } else setControl(value);
        } else ports[selPort].write(value);
    }

    public void setReadDevice(int port, Device device, int readPort) {
        ports[port].setInputDevice(device, readPort);
    }

    public void setWriteDevice(int port, Device device, int writePort) {
        ports[port].setOutputDevice(device, writePort);
    }

    protected String readWrite(int port, int mask) {
        return (ports[port].getPortMode() & mask) == IOPort.READ ? "read" : "write";
    }

    public int readOutput(int port) {
        return ports[port].readOutput();
    }

    public String toString() {
        return super.toString()
                + ": Port A = "
                + readWrite(PORT_A, 0xff)
                + ", Port B = "
                + readWrite(PORT_B, 0xff)
                + ", Port C (Upper) = "
                + readWrite(PORT_C, 0xf0)
                + ", Port C (Lower) = "
                + readWrite(PORT_C, 0x0f);
    }

    public void setOutputValue(int port, int value) {
        ports[port].setOutput(value);
    }

    public void setControl(int value) {
        controlValue = value & 0xff;
        ports[PORT_CONTROL].setOutput(value);
        ports[PORT_A].setPortMode((value & 0x10) != 0 ? IOPort.READ : IOPort.WRITE);
        ports[PORT_B].setPortMode(
                plusMode ? IOPort.READ : ((value & 0x02) != 0 ? IOPort.READ : IOPort.WRITE));
        if (plusMode) {
            // On the Plus board port B is permanently input and both C nibbles are
            // connected as outputs. Mode writes do not clear the output latches.
            ports[PORT_C].setPortMode(IOPort.WRITE);
        } else {
            int mode = (value & 0x08) != 0 ? 0 : 0xf0;
            if ((value & 0x01) == 0) ports[PORT_C].setPortMode(mode | 0x0f);
            else ports[PORT_C].setPortMode(mode);
            ports[PORT_A].write(0);
            ports[PORT_B].write(0);
            ports[PORT_C].write(0);
        }
    }
}
