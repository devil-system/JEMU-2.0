/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      JAMSI-compatible 8-bit DigiBlaster/AmDrum DAC, sampled by the CPC audio clock.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

/** JAMSI-compatible 8-bit DigiBlaster/AmDrum DAC, sampled by the CPC audio clock. */
public final class CPCDac {
    public enum Mode {
        NONE,
        DIGIBLASTER,
        AMDRUM,
        TEXT_PRINTER,
        MATRIX_PRINTER
    }

    public final CPCPrinter printer = new CPCPrinter();
    private boolean strobe;
    private volatile Mode mode = Mode.NONE;
    private int amdrumValue = 255;
    private double currentSample, filteredSample;

    public Mode getMode() {
        return mode;
    }

    public boolean isEnabled() {
        return mode == Mode.DIGIBLASTER || mode == Mode.AMDRUM;
    }

    public boolean isPrinter() {
        return mode == Mode.TEXT_PRINTER || mode == Mode.MATRIX_PRINTER;
    }

    public synchronized void setMode(Mode mode) {
        if (mode == null) throw new IllegalArgumentException("DAC mode");
        this.mode = mode;
        reset();
    }

    public synchronized void reset() {
        amdrumValue = 255;
        currentSample = filteredSample = 0;
        strobe = false;
        printer.resetHandshake();
    }

    public synchronized void writePort(int port, int value) {
        value &= 255;
        if (mode == Mode.AMDRUM && (port & 0xff00) == 0xff00) {
            amdrumValue = value;
            currentSample = (value - 128) / 128.0 * 0.4;
        } else if (mode == Mode.DIGIBLASTER && (port & 0x1000) == 0 && (port & 0xef00) == 0xef00) {
            currentSample = ((value ^ 128) - 128) / 128.0 * 0.4;
        } else if (isPrinter() && (port & 0xef00) == 0xef00 && port != 0xef7f) {
            boolean high = (value & 128) != 0;
            if (high && !strobe) printer.accept(value & 127, mode == Mode.MATRIX_PRINTER);
            strobe = high;
        }
    }

    public synchronized int readPort(int port) {
        return mode == Mode.AMDRUM && (port & 0xff00) == 0xff00 ? amdrumValue : 255;
    }
    /** Same first-order RC smoothing as JAMSI (alpha 0.45 per output sample). */
    public synchronized int readSample() {
        if (!isEnabled()) return 0;
        filteredSample += 0.45 * (currentSample - filteredSample);
        return (int) Math.round(filteredSample * 32768);
    }
    /** Unsigned 8-bit AY/tape plus mono DAC, with headroom on both sides. */
    public static int mix(int ay, int dac) {
        return Math.max(0, Math.min(255, 64 + ay / 2 + dac / 512));
    }
}
