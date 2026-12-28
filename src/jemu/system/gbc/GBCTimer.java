/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Models timer counters and timing events for Game Boy/Game Boy Color.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gbc;

import jemu.core.device.Device;

public class GBCTimer extends Device {

    protected static final int[] TIMA_CYCLES = {1024, 16, 64, 256};

    protected int divCounter = 0;
    protected int tima = 0;
    protected int tma = 0;
    protected int tac = 0;
    protected int timaCycles = 0;
    protected boolean timaOverflow = false;
    protected int overflowDelay = 0;

    protected GBCMemory memory;

    public GBCTimer() {
        super("GBCTimer");
    }

    public void setMemory(GBCMemory m) {
        this.memory = m;
    }

    @Override
    public void reset() {
        divCounter = 0;
        tima = 0;
        tma = 0;
        tac = 0;
        timaCycles = 0;
        timaOverflow = false;
        overflowDelay = 0;
    }

    public void tick() {
        divCounter = (divCounter + 1) & 0xFFFF;

        if (timaOverflow) {
            overflowDelay++;
            if (overflowDelay >= 4) {
                timaOverflow = false;
                overflowDelay = 0;
                tima = tma;
                if (memory != null) memory.requestInterrupt(GBCMemory.INT_TIMER);
            }
        }

        if ((tac & 0x04) != 0) {
            timaCycles++;
            int period = TIMA_CYCLES[tac & 0x03];
            if (timaCycles >= period) {
                timaCycles -= period;
                tima = (tima + 1) & 0xFF;
                if (tima == 0) {
                    timaOverflow = true;
                    overflowDelay = 0;
                }
            }
        }
    }

    public int getDIV() {
        return (divCounter >> 8) & 0xFF;
    }

    public void resetDIV() {
        divCounter = 0;
        timaCycles = 0;
    }

    public int getTIMA() {
        return tima & 0xFF;
    }

    public void setTIMA(int v) {
        tima = v & 0xFF;
        timaOverflow = false;
    }

    public int getTMA() {
        return tma & 0xFF;
    }

    public void setTMA(int v) {
        tma = v & 0xFF;
    }

    public int getTAC() {
        return (tac & 0x07) | 0xF8;
    }

    public void setTAC(int v) {
        tac = v & 0x07;
        timaCycles = 0;
    }
}
