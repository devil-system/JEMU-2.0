/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the MOS653x hardware component for Commodore CBM-II.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cbm2;

import java.util.function.IntSupplier;
import java.util.function.IntConsumer;
/** 6532 RIOT / 6530 MIOT ports, divider timer and interrupt flags. */
final class MOS653x {
    final boolean miot;
    final byte[] ram;
    final int[] out = {0, 0}, ddr = {0, 0};
    IntSupplier inputA = () -> 255, inputB = () -> 255;
    IntConsumer outputA = v -> {}, outputB = v -> {};
    Runnable irqChanged = () -> {};
    int timer, divider = 1, remaining = 1, flags;
    boolean timerEnabled, edgeEnabled, positive, pa7 = true, running, underflow;

    MOS653x(boolean miot) {
        this.miot = miot;
        ram = new byte[miot ? 64 : 128];
    }

    void reset() {
        out[0] = out[1] = ddr[0] = ddr[1] = 0;
        timer = 0;
        divider = remaining = 1;
        flags = 0;
        timerEnabled = edgeEnabled = running = underflow = false;
        pa7 = true;
        irqChanged.run();
    }

    boolean irq() {
        return (flags & 128) != 0 && timerEnabled || (flags & 64) != 0 && edgeEnabled;
    }

    int pins(int port) {
        return (out[port] | ~ddr[port]) & 255;
    }

    void pa7(boolean high) {
        if (high != pa7 && high == positive) {
            flags |= 64;
            irqChanged.run();
        }
        pa7 = high;
    }

    void cycle() {
        if (running && --remaining <= 0) {
            remaining = underflow ? 1 : divider;
            if (timer == 0) {
                timer = 255;
                underflow = true;
                remaining = 1;
                flags |= 128;
                irqChanged.run();
            } else timer = (timer - 1) & 255;
        }
    }

    int read(int address) {
        int a = address & 31;
        if ((a & 4) == 0) {
            int port = (a >> 1) & 1;
            if ((a & 1) != 0) return ddr[port];
            int input = port == 0 ? inputA.getAsInt() : inputB.getAsInt();
            if (port == 0) pa7((input & 128) != 0);
            if (miot && port == 1 && timerEnabled) input = (input & 127) | (irq() ? 0 : 128);
            return (out[port] & ddr[port]) | (input & ~ddr[port] & 255);
        }
        if ((a & 1) == 0) {
            int value = timer;
            flags &= 127;
            timerEnabled = (a & 8) != 0;
            irqChanged.run();
            return value;
        }
        int value = flags;
        flags &= ~64;
        irqChanged.run();
        return value;
    }

    void write(int address, int value) {
        int a = address & 31;
        value &= 255;
        if ((a & 4) == 0 && (!miot ? (a & 16) == 0 : true)) {
            int port = (a >> 1) & 1;
            if ((a & 1) == 0) out[port] = value;
            else ddr[port] = value;
            (port == 0 ? outputA : outputB).accept(pins(port));
            return;
        }
        if (miot || (a & 16) != 0) {
            divider = new int[] {1, 8, 64, 1024}[a & 3];
            timer = value;
            remaining = divider;
            flags &= 127;
            timerEnabled = (a & 8) != 0;
            running = true;
            underflow = false;
            irqChanged.run();
        } else {
            positive = (a & 1) != 0;
            edgeEnabled = (a & 2) != 0;
            irqChanged.run();
        }
    }
}
