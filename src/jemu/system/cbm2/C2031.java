/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the C2031 hardware component for Commodore CBM-II.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cbm2;

import jemu.core.device.storage.floppy.C1541;
import jemu.core.device.Device;
import jemu.core.device.io.VIA6522;
/**
 * 2031 IEEE interface using the tested drive-clock scheduler. Host cycles also advance IEEE488Bus's
 * documented provisional ATN/NRFD holdoff. Do not interpret that host-read workaround as an
 * accurate electrical delay.
 */
public final class C2031 extends C1541 {
    private IEEE488Bus bus;
    private double hostPhase, ratio = 1;
    private long target;

    public C2031(IEEE488Bus bus, int clock) {
        super(() -> 0, 8);
        this.bus = bus;
        setName("Commodore 2031");
        via1 =
                new VIA6522("2031 IEEE VIA") {
                    protected int readPortA() {
                        int input = output() ? 255 : bus.data();
                        return (getORA() & getDDRA()) | (input & ~getDDRA());
                    }

                    protected void writePortA() {
                        updateIEC();
                    }

                    protected int readPortB() {
                        int v = (getORB() & getDDRB()) | (getVIA1PortBInput() & ~getDDRB());
                        return v;
                    }

                    protected void writePortB() {
                        updateIEC();
                    }
                };
        via1.setInterruptDevice(
                new Device("2031 IRQ") {
                    public void setInterrupt(int mask) {
                        updateCPUIRQ();
                    }

                    public void clearInterrupt(int mask) {
                        updateCPUIRQ();
                    }
                },
                1);
        setHostClockRate(clock);
        reset();
    }

    private boolean output() {
        return ((via1.getORB() | ~via1.getDDRB()) & 16) != 0;
    }

    private boolean input(int pin) {
        return bus.line(pin);
    }

    @Override
    protected void updateIEC() {
        if (bus == null || via1 == null) return;
        int v = (via1.getORB() | ~via1.getDDRB()) & 255;
        boolean out = (v & 16) != 0, atn = !bus.line(1), ack = (v & 1) != 0, force = atn != ack;
        bus.data(1, out ? (via1.getORA() | ~via1.getDDRA()) : 255);
        bus.line(1, 2, !out || (v & 64) != 0);
        bus.line(1, 4, !out || (v & 8) != 0);
        bus.line(1, 16, !((!out && (v & 2) == 0) || force));
        bus.line(1, 8, !((!out && (v & 4) == 0) || force));
        via1.setCA1(atn);
    }

    @Override
    protected int getVIA1PortBInput() {
        if (bus == null) return 255;
        int v = 255;
        if (output()) {
            if (!input(16)) v &= ~2;
            if (!input(8)) v &= ~4;
        } else {
            if (!input(4)) v &= ~8;
            if (!input(2)) v &= ~64;
        }
        if (input(1)) v &= ~128;
        if (!via1.getCA2()) v = (v & 248) | 0;
        return v;
    }

    @Override
    public void setHostClockRate(int clock) {
        super.setHostClockRate(clock);
        ratio = 1000000.0 / clock;
    }

    @Override
    public void executeCycle() {
        bus.hostCycle();
        updateIEC();
        hostPhase += ratio;
        if (hostPhase >= 1) {
            int n = (int) hostPhase;
            hostPhase -= n;
            target += n;
            while (cpu.getCycles() < target) cpu.step();
        }
        updateIEC();
    }

    @Override
    public void reset() {
        super.reset();
        if (bus != null) bus.release(1);
        hostPhase = 0;
        target = cpu.getCycles();
    }
}
