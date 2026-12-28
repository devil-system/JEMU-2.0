/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Wired-AND IEEE-488 lines.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cbm2;

/** Wired-AND IEEE-488 lines. All values are electrical levels (true = released). */
public final class IEEE488Bus {
    public static final int ATN = 1, DAV = 2, EOI = 4, NDAC = 8, NRFD = 16, IFC = 32, SRQ = 64;
    /**
     * TEMPORARY COMPATIBILITY WORKAROUND (2026-12-12), not a hardware timing model. The CBM-II can
     * observe a brief ready pulse immediately after asserting ATN, then send TALK while the 2031
     * has withdrawn NRFD. The command is lost. Qualify host NRFD reads for 64 host clocks after ATN
     * falls (32 us at 2 MHz). This value is empirical; no corresponding circuit delay has been
     * established. Replace this workaround once the underlying host/drive edge race is resolved.
     * Raw electrical lines and drive inputs remain unmodified. Direct IEEE is unaffected.
     */
    private static final int PROVISIONAL_ATN_HOLDOFF_CLOCKS = 64;

    private long hostClock, lastAttention = Long.MIN_VALUE / 2;

    public void hostCycle() {
        hostClock++;
    }

    final int[] data = {255, 255, 255}, low = {0, 0, 0};

    public int data() {
        return data[0] & data[1] & data[2];
    }

    public boolean line(int pin) {
        return ((low[0] | low[1] | low[2]) & pin) == 0;
    }

    public void data(int unit, int value) {
        data[unit] = value & 255;
    }

    public void line(int unit, int pin, boolean high) {
        if (unit == 0 && pin == ATN && (low[unit] & ATN) == 0 && !high) lastAttention = hostClock;
        if (high) low[unit] &= ~pin;
        else low[unit] |= pin;
    }

    public void release(int unit) {
        data[unit] = 255;
        low[unit] = 0;
    }

    public int DIOin() {
        return data();
    }

    public void DIOout(int value) {
        data(0, value);
    }

    public boolean NDACin() {
        return line(NDAC);
    }

    public void NDACout(boolean high) {
        line(0, NDAC, high);
    }

    public boolean NRFDin() {
        return line(NRFD);
    }

    public boolean provisional2031NRFDin() {
        return hostClock - lastAttention >= PROVISIONAL_ATN_HOLDOFF_CLOCKS && line(NRFD);
    }

    public void NRFDout(boolean high) {
        line(0, NRFD, high);
    }

    public boolean EOIin() {
        return line(EOI);
    }

    public void EOIout(boolean high) {
        line(0, EOI, high);
    }

    public boolean DAVin() {
        return line(DAV);
    }

    public void DAVout(boolean high) {
        line(0, DAV, high);
    }

    public void ATNout(boolean high) {
        line(0, ATN, high);
    }
}
