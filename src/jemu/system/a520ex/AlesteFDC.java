/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Aleste DD disk interface: cycle() is called at 1 MHz.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a520ex;

import jemu.core.device.storage.floppy.UPD765A;

/** Aleste DD disk interface: cycle() is called at 1 MHz. */
final class AlesteFDC extends UPD765A {
    AlesteFDC() {
        super(4);
        // 250 kbit/s MFM: one eight-bit data byte every 32 microseconds.
        countMFM = 32;
        countFM = 64;
    }

    @Override
    public void setDrive(int index, jemu.core.device.storage.floppy.Drive drive) {
        super.setDrive(index, drive);
        // Wiring an empty drive at construction is not a media-change IRQ.
        // Otherwise Sense Interrupt can return the unused B: drive's C9/00
        // while A: is seeking; the ROM then uses cylinder 0 for the next read.
        st0[index] = ST0_INVALID;
        ready[index] = drive != null && drive.isReady();
    }

    boolean interruptPending() {
        // SEEK fills ST0 immediately, but its interrupt belongs to seek completion.
        for (int unit = 0; unit < st0.length; unit++) {
            if (dir[unit] == 0 && st0[unit] != ST0_INVALID) return true;
        }
        return rcount > 0 && (status & EXEC_MODE) == 0 && (status & DATA_IN_OUT) != 0;
    }

    boolean firstReadByte() {
        return action == READ && offset == 1 && (status & REQ_MASTER) != 0;
    }

    int readDecoded(int port) {
        int cmd = command & 31;
        if (rcount == 7
                && rindex == 0
                && (status & (EXEC_MODE | DATA_IN_OUT)) == DATA_IN_OUT
                && result[1] == 0
                && result[2] == 0
                && (cmd == 2 || cmd == 5 || cmd == 6 || cmd == 9 || cmd == 12)) {
            // No terminal-count pin is asserted on this interface. Reaching
            // EOT terminates with End Of Cylinder, as in Caprice's FDC.
            result[0] |= ST0_ABNORMAL;
            result[1] = 0x80;
            // The Aleste ROM expects the last transferred sector at EOT.
            result[5] = params[3];
        }
        return readPort(port);
    }

    @Override
    protected void playTransferSound() {
        // Reading the next sector on the same track is not a head step.
    }

    @Override
    protected void startMotor() {
        if (motorTimeout == 0) super.startMotor();
        else keepMotorRunning();
    }

    void writeData(int value) {
        int cmd = command & 31;
        if ((status & (REQ_MASTER | DATA_IN_OUT | EXEC_MODE | COMMAND_BUSY))
                        == (REQ_MASTER | COMMAND_BUSY)
                && pcount == 1
                && (cmd == 7 || cmd == 15)) {
            int unit = (cmd == 7 ? value : params[0]) & 3;
            st0[unit] = ST0_INVALID;
            ready[unit] = drives[unit] != null && drives[unit].isReady();
        }
        writePort(1, value);
        // A data-command failure still has a seven-byte result phase.
        // The generic controller's not-ready path only supplies ST0/ST1.
        int activeCommand = command & 31;
        if (rcount == 2
                && (status & (DATA_IN_OUT | EXEC_MODE)) == DATA_IN_OUT
                && (activeCommand == 2
                        || activeCommand == 5
                        || activeCommand == 6
                        || activeCommand == 9
                        || activeCommand == 10
                        || activeCommand == 12)) {
            for (int i = 3; i < 7; i++) result[i] = params[i - 2];
            rcount = 7;
        }
    }
}
