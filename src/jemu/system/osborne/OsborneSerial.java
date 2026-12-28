/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MC6850 with clocked transmit/receive queues for a disconnected RS232 port.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.osborne;

import java.util.ArrayDeque;
/** MC6850 with clocked transmit/receive queues for a disconnected RS232 port. */
public final class OsborneSerial {
    private int control, status = 2, received, tx, txCycles, rxCycles;
    private boolean statusRead;
    private final ArrayDeque<Integer> input = new ArrayDeque<Integer>();
    private final StringBuilder output = new StringBuilder();

    void reset() {
        control = 0;
        status = 2;
        txCycles = rxCycles = 0;
        statusRead = false;
        input.clear();
    }

    int read(int reg) {
        if (reg == 0) {
            statusRead = true;
            return status | (irq() ? 128 : 0);
        }
        int v = received;
        status &= ~1;
        if (statusRead) {
            status &= ~0x70;
            statusRead = false;
        }
        return v;
    }

    void write(int reg, int v) {
        v &= 255;
        if (reg == 0) {
            control = v;
            if ((v & 3) == 3) reset();
        } else {
            tx = v;
            status &= ~2;
            txCycles = frameCycles();
        }
    }

    int frameCycles() {
        int div = (control & 3) == 0 ? 1 : (control & 3) == 1 ? 16 : 64;
        return Math.max(1, Osborne.CLOCK_HZ * div / 1920);
    }

    boolean cycle() {
        int old = status;
        if (txCycles > 0 && --txCycles == 0) {
            output.append((char) tx);
            status |= 2;
        }
        if (rxCycles > 0 && --rxCycles == 0) {
            int v = input.removeFirst();
            if ((status & 1) != 0) status |= 32;
            else {
                received = v;
                status |= 1;
            }
        }
        if (rxCycles == 0 && !input.isEmpty()) rxCycles = frameCycles();
        return old != status;
    }

    boolean irq() {
        return (control & 128) != 0 && (status & 1) != 0
                || ((control >>> 5) & 3) == 1 && (status & 2) != 0;
    }

    public synchronized void receive(int v) {
        input.add(v & 255);
    }

    public String getTransmittedText() {
        return output.toString();
    }
}
