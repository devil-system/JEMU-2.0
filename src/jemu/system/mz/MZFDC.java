/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MZ-1E05 MB8876: inverted data bus, independent select/motor/side registers.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.mz;

import jemu.core.device.storage.floppy.*;
/** MZ-1E05 MB8876: inverted data bus, independent select/motor/side registers. */
final class MZFDC extends WD1770 {
    private int dm, hs, rotation;

    MZFDC() {
        super(1);
    }

    public void reset() {
        super.reset();
        dm = hs = rotation = 0;
    }

    void control(int port, int value) {
        if (port == 0xdc) dm = value;
        else if (port == 0xdd) hs = value;
        selectDrive(dm & 3, (hs & 1) ^ 1);
        Drive d = getSelectedDrive();
        if (d != null) d.setHead((hs & 1) ^ 1);
    }

    public int readPort(int port) {
        return super.readPort(port & 3) ^ 255;
    }

    public void writePort(int port, int value) {
        super.writePort(port & 3, value ^ 255);
    }

    public void cycle() {
        if (++rotation == 200000) rotation = 0;
        super.cycle();
    }

    protected int getStatus() {
        int value = super.getStatus() & 127;
        Drive d = getSelectedDrive();
        if ((dm & 0x84) != 0x84 || d == null || !d.isReady()) value |= 128;
        if ((command & 128) == 0) {
            value &= ~0x22;
            if ((dm & 128) != 0) value |= 32;
            if (rotation < 2000) value |= 2;
        }
        return value;
    }

    protected void executeCommand(int value) {
        if (((dm & 0x84) != 0x84 || getSelectedDrive() == null || !getSelectedDrive().isReady())
                && (value & 0xf0) != 0xd0) {
            command = value;
            status = 0;
            setInterrupt(true);
            return;
        }
        super.executeCommand(value);
    }

    protected void executeTypeI(int value) {
        status |= STATUS_MOTOR_ON;
        super.executeTypeI(value);
    }

    protected void executeTypeII(int value) {
        status |= STATUS_MOTOR_ON;
        super.executeTypeII(value);
    }

    protected void executeTypeIII(int value) {
        status |= STATUS_MOTOR_ON;
        super.executeTypeIII(value);
    }
}
