/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      JEMU debugger/timing adapter.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ngp;

import jemu.core.cpu.Processor;

/** JEMU debugger/timing adapter. Instructions execute in the native TLCS-900/H core. */
final class PocketCPU extends Processor {
    private final NeoGeoPocket host;
    private volatile boolean haltRequested;

    PocketCPU(NeoGeoPocket host) {
        super("TLCS-900/H", 6144000);
        this.host = host;
    }

    public void run() {
        haltRequested = false;
        stopped = false;
        prepareRunFromBreakpoint();
        while (!haltRequested) {
            if (breakPoints.length != 0) {
                if (checkBreakpoint(getProgramCounter())) break;
                step();
            } else host.advance(false);
        }
    }

    public synchronized void stop() {
        haltRequested = true;
        super.stop();
    }

    public void step() {
        host.advance(true);
    }

    public void stepOver() {
        step();
    }

    void elapsed(long ticks) {
        cycles += ticks;
    }

    public int getProgramCounter() {
        return host.machine == null ? 0 : host.machine.registers()[8];
    }

    public String getState() {
        int[] r = host.machine.registers();
        String[] names = {"XWA", "XBC", "XDE", "XHL", "XIX", "XIY", "XIZ", "XSP", "PC", "SR"};
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < r.length; i++)
            b.append(String.format("%s=%08X%s", names[i], r[i], i % 4 == 3 ? "\n" : " "));
        return b.toString();
    }
}
