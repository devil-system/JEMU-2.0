/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Standard bidirectional-compatible SPP register interface at LPT1, IRQ7.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import jemu.core.device.Device;

/**
 * Standard bidirectional-compatible SPP register interface at LPT1, IRQ7. No host printer is
 * connected; output bytes are acknowledged by a virtual sink.
 */
final class PC486Parallel extends Device {
    private final PC486PIC pic;
    private int data, control = 0x0c, status = 0xd8;
    private int phase, remaining;
    private long bytesAccepted;

    PC486Parallel(PC486PIC pic) {
        super("PC LPT1 (SPP)");
        this.pic = pic;
    }

    @Override
    public void reset() {
        data = 0;
        control = 0x0c;
        status = 0xd8;
        phase = remaining = 0;
        bytesAccepted = 0;
    }

    @Override
    public int readPort(int port) {
        switch (port - 0x378) {
            case 0:
                return (control & 0x20) != 0 ? 0xff : data;
            case 1:
                return status | 7;
            case 2:
                return 0xc0 | control;
            default:
                return 0xff;
        }
    }

    @Override
    public void writePort(int port, int value) {
        value &= 255;
        if (port == 0x378) {
            data = value;
            return;
        }
        if (port != 0x37a) return;
        int old = control;
        control = value & 0x3f;
        if ((control & 4) == 0) {
            status = 0xd8;
            phase = remaining = 0;
            return;
        }
        if ((old & 1) == 0 && (control & 1) != 0 && phase == 0 && (control & 0x20) == 0) {
            bytesAccepted++;
            status = 0x58;
            phase = 1;
            remaining = 32;
        }
    }

    void advanceCycles(int cycles) {
        while (phase != 0 && cycles >= remaining) {
            cycles -= remaining;
            if (phase == 1) {
                status = 0x98;
                phase = 2;
                remaining = 32;
            } else {
                status = 0xd8;
                phase = remaining = 0;
                if ((control & 0x10) != 0) pic.pulseIRQ(7);
            }
        }
        if (phase != 0) remaining -= cycles;
    }
}
