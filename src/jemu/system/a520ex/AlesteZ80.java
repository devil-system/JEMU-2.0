/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Magic Sound raises NMI from cycle callbacks, between CPU bus accesses.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a520ex;

import jemu.core.cpu.Z80;

/** Magic Sound raises NMI from cycle callbacks, between CPU bus accesses. */
final class AlesteZ80 extends Z80 {
    private boolean nmiPending;

    AlesteZ80(int clockSpeed) {
        super(clockSpeed);
    }

    @Override
    public void nmi() {
        nmiPending = true;
    }

    @Override
    public void step() {
        if (nmiPending) {
            nmiPending = false;
            interruptExecute = false;
            super.nmi();
        } else {
            super.step();
        }
    }

    @Override
    public void reset() {
        nmiPending = false;
        super.reset();
    }
}
