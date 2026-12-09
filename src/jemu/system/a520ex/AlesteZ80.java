package jemu.system.a520ex;

import jemu.core.cpu.Z80;

/** Magic Sound raises NMI from cycle callbacks, between CPU bus accesses. */
final class AlesteZ80 extends Z80 {
    private boolean nmiPending;

    AlesteZ80(int clockSpeed) { super(clockSpeed); }

    @Override public void nmi() { nmiPending = true; }

    @Override public void step() {
        if (nmiPending) {
            nmiPending = false;
            interruptExecute = false;
            super.nmi();
        } else {
            super.step();
        }
    }

    @Override public void reset() {
        nmiPending = false;
        super.reset();
    }
}
