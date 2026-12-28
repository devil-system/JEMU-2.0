/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MOS 6525 ports, interrupt latches, priority stack and handshake pins.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cbm2;

import java.util.Arrays;
import java.util.function.IntSupplier;
import java.util.function.IntConsumer;

/**
 * MOS 6525 ports, interrupt latches, priority stack and handshake pins. Behavior checked against
 * VICE tpicore (Andre Fachat / Andreas Boose, GPL-2.0-or-later). See CBM2_EN.md.
 */
final class CBM2TPI {
    final int[] reg = new int[8];
    int previous = 31, stack;
    boolean ca, cb;
    final IntSupplier[] input = {() -> 255, () -> 255, () -> 255};
    final IntConsumer[] output = {v -> {}, v -> {}, v -> {}};
    IntConsumer outputCA = v -> {}, outputCB = v -> {};
    Runnable irqChanged = () -> {};

    void reset() {
        Arrays.fill(reg, 0);
        previous = 31;
        stack = 0;
        ca = cb = false;
        outputCA.accept(0);
        outputCB.accept(0);
        irqChanged.run();
    }

    int pins(int port) {
        return (reg[port] | ~reg[port + 3]) & 255;
    }

    boolean irq() {
        return reg[7] != 0;
    }

    void latch(int bit) {
        reg[2] |= bit;
        if ((reg[5] & bit) == 0) return;
        if ((reg[6] & 2) != 0) {
            if (bit > (reg[2] & ~bit)) reg[7] = bit;
        } else if (reg[7] == 0) reg[7] = bit;
        stack |= bit;
        irqChanged.run();
    }

    void line(int number, boolean high) {
        int bit = 1 << number;
        if (((previous & bit) != 0) != high) {
            boolean positive = number >= 3 && (reg[6] & (bit >> 1)) != 0;
            if (high == positive) latch(bit);
            if (high) previous |= bit;
            else previous &= ~bit;
        }
    }

    void handshake(int port) {
        if (port == 0 && (reg[6] & 32) == 0) {
            ca = false;
            outputCA.accept(0);
            if ((reg[6] & 16) != 0) {
                ca = true;
                outputCA.accept(1);
            }
        }
        if (port == 1 && (reg[6] & 128) == 0) {
            cb = false;
            outputCB.accept(0);
            if ((reg[6] & 64) != 0) {
                cb = true;
                outputCB.accept(1);
            }
        }
    }

    int read(int address) {
        int a = address & 7;
        if (a < 3) {
            if (a == 2 && (reg[6] & 1) != 0) return (reg[2] & 31) | (irq() ? 32 : 0) | 192;
            int value = (input[a].getAsInt() & ~reg[a + 3]) | (reg[a] & reg[a + 3]);
            if (a == 0) handshake(0);
            return value & 255;
        }
        if (a == 7) {
            int old = reg[7];
            reg[2] &= ~old;
            stack &= ~old;
            reg[7] = 0;
            if ((reg[6] & 2) == 0) {
                reg[7] = stack;
                stack = 0;
            }
            irqChanged.run();
            return old;
        }
        return reg[a];
    }

    void write(int address, int value) {
        int a = address & 7;
        value &= 255;
        if (a == 7) {
            if ((reg[6] & 2) != 0 && stack != 0) reg[7] = Integer.highestOneBit(stack);
            irqChanged.run();
            return;
        }
        if (a == 2 && (reg[6] & 1) != 0) {
            reg[2] &= value;
            return;
        }
        reg[a] = value;
        if (a == 6) {
            if ((value & 32) != 0) {
                ca = (value & 16) != 0;
                outputCA.accept(ca ? 1 : 0);
            } else if ((value & 16) != 0) {
                ca = true;
                outputCA.accept(1);
            }
            if ((value & 128) != 0) {
                cb = (value & 64) != 0;
                outputCB.accept(cb ? 1 : 0);
            } else if ((value & 64) != 0) {
                cb = true;
                outputCB.accept(1);
            }
            return;
        }
        int port = a % 3;
        if (port == 2 && (reg[6] & 1) != 0) {
            if (a == 5)
                for (int bit = 16; bit != 0; bit >>= 1)
                    if ((reg[5] & reg[2] & bit) != 0) latch(bit);
            return;
        }
        output[port].accept(pins(port));
        if (port == 1) handshake(1);
    }
}
