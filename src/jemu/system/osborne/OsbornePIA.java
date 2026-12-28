/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Osborne PIA hardware component for Osborne 1.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.osborne;

import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
/** 6821 registers, direction masks, C1/C2 interrupt latches and C2 outputs. */
final class OsbornePIA {
    final int[] out = {0, 0}, ddr = {0, 0}, control = {0, 0};
    final boolean[] c1 = {false, false},
            c2 = {true, true},
            irq1 = {false, false},
            irq2 = {false, false};
    IntSupplier inputA = () -> 255, inputB = () -> 255;
    IntConsumer outputA = v -> {}, outputB = v -> {}, outputCA2 = v -> {}, outputCB2 = v -> {};

    void reset() {
        for (int p = 0; p < 2; p++) {
            out[p] = ddr[p] = control[p] = 0;
            c1[p] = irq1[p] = irq2[p] = false;
            c2[p] = true;
        }
    }

    int read(int reg) {
        int p = (reg >>> 1) & 1;
        if ((reg & 1) != 0) return control[p] | (irq1[p] ? 128 : 0) | (irq2[p] ? 64 : 0);
        if ((control[p] & 4) == 0) return ddr[p];
        irq1[p] = irq2[p] = false;
        int input = p == 0 ? inputA.getAsInt() : inputB.getAsInt();
        if ((control[p] & 0x30) == 0x20) {
            setOutC2(p, false);
            if ((control[p] & 8) != 0) setOutC2(p, true);
        }
        return (out[p] & ddr[p]) | (input & ~ddr[p] & 255);
    }

    void write(int reg, int value) {
        value &= 255;
        int p = (reg >>> 1) & 1;
        if ((reg & 1) != 0) {
            control[p] = value & 63;
            if ((value & 32) != 0) {
                irq2[p] = false;
                if ((value & 16) != 0) setOutC2(p, (value & 8) != 0);
            }
        } else if ((control[p] & 4) == 0) ddr[p] = value;
        else {
            out[p] = value;
            if (p == 1 && (control[p] & 0x30) == 0x20) {
                setOutC2(p, false);
                if ((control[p] & 8) != 0) setOutC2(p, true);
            }
        }
        if ((reg & 1) == 0) (p == 0 ? outputA : outputB).accept(out[p] & ddr[p]);
    }

    void line1(int p, boolean high) {
        if (c1[p] != high) {
            if (high == ((control[p] & 2) != 0)) {
                irq1[p] = true;
                if ((control[p] & 0x38) == 0x20) setOutC2(p, true);
            }
            c1[p] = high;
        }
    }

    void line2(int p, boolean high) {
        if (c2[p] != high && (control[p] & 32) == 0 && high == ((control[p] & 16) != 0))
            irq2[p] = true;
        c2[p] = high;
    }

    private void setOutC2(int p, boolean high) {
        c2[p] = high;
        (p == 0 ? outputCA2 : outputCB2).accept(high ? 1 : 0);
    }

    boolean irqA() {
        return irq1[0] && (control[0] & 1) != 0 || irq2[0] && (control[0] & 40) == 8;
    }
}
