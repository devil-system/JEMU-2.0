/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MOS 6551 register-level serial port, clocked byte transfers and IRQs.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cbm2;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.function.IntConsumer;

/**
 * MOS 6551 register-level serial port, clocked byte transfers and IRQs. Host integration is an
 * explicit byte API; no fabricated modem connection.
 */
public final class CBM2Serial {
    private final int clock;
    private final Queue<Integer> input = new ArrayDeque<>();
    private final StringBuilder transmitted = new StringBuilder();
    private int command, control, status = 16, receive, txByte, txTicks, rxTicks;
    private boolean irq;
    IntConsumer irqLine = v -> {};
    private static final int[] BAUD = {
        0, 50, 75, 110, 135, 150, 300, 600, 1200, 1800, 2400, 3600, 4800, 7200, 9600, 19200
    };

    CBM2Serial(int hz) {
        clock = hz;
    }

    public synchronized void receive(int value) {
        input.add(value & 255);
    }

    public synchronized String getTransmittedText() {
        return transmitted.toString();
    }

    public void reset() {
        command = control = 0;
        status = 16;
        receive = txByte = txTicks = rxTicks = 0;
        input.clear();
        transmitted.setLength(0);
        updateIRQ();
    }

    private int frameTicks() {
        int rate = BAUD[control & 15];
        if (rate == 0) return 0;
        int dataBits = 8 - ((control >>> 5) & 3),
                parity = (command & 32) != 0 ? 1 : 0,
                stop = (control & 128) != 0 ? 2 : 1;
        return Math.max(1, (int) ((long) clock * (1 + dataBits + parity + stop) / rate));
    }

    private void updateIRQ() {
        boolean next =
                (command & 1) != 0
                        && (((command & 2) == 0 && (status & 8) != 0)
                                || ((command & 12) == 4 && (status & 16) != 0));
        if (next) status |= 128;
        else status &= 127;
        if (irq != next) {
            irq = next;
            irqLine.accept(next ? 0 : 1);
        }
    }

    public int read(int address) {
        switch (address & 3) {
            case 0:
                status &= ~(8 | 4);
                updateIRQ();
                return receive;
            case 1:
                int s = status;
                status &= 127;
                return s;
            case 2:
                return command;
            default:
                return control;
        }
    }

    public void write(int address, int value) {
        value &= 255;
        switch (address & 3) {
            case 0:
                txByte = value;
                status &= ~16;
                txTicks = frameTicks();
                break;
            case 1:
                command &= 0xe0;
                status &= ~(8 | 4 | 128);
                break;
            case 2:
                command = value;
                break;
            case 3:
                control = value;
                break;
        }
        updateIRQ();
    }

    public void cycle() {
        if (txTicks > 0 && --txTicks == 0) {
            synchronized (this) {
                transmitted.append((char) txByte);
            }
            status |= 16;
            updateIRQ();
        }
        if ((command & 1) == 0) return;
        if (rxTicks > 0) {
            if (--rxTicks == 0) {
                synchronized (this) {
                    if (!input.isEmpty()) {
                        if ((status & 8) != 0) status |= 4;
                        receive = input.remove();
                        status |= 8;
                    }
                }
                updateIRQ();
            }
        } else
            synchronized (this) {
                if (!input.isEmpty()) rxTicks = frameTicks();
            }
    }
}
