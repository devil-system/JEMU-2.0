/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      NES APU Triangle Channel.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes;

/** NES APU Triangle Channel */
public class NESTriangle {

    protected static final int[] LENGTH_TABLE = {
        10, 254, 20, 2, 40, 4, 80, 6, 160, 8, 60, 10, 14, 12, 26, 14,
        12, 16, 24, 18, 48, 20, 96, 22, 192, 24, 72, 26, 16, 28, 32, 30
    };

    protected static final int[] TRIANGLE_TABLE = {
        15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0,
        0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15
    };

    protected boolean enabled = false;

    // Timer
    protected int timerPeriod = 0;
    protected int timerValue = 0;

    // Sequencer
    protected int sequencePosition = 0;

    // Length counter
    protected int lengthCounter = 0;
    protected boolean lengthHalt = false;

    // Linear counter
    protected int linearCounterReload = 0;
    protected int linearCounter = 0;
    protected boolean linearCounterControl = false;
    protected boolean linearCounterReloadFlag = false;

    public void reset() {
        enabled = false;
        timerPeriod = 0;
        timerValue = 0;
        sequencePosition = 0;
        lengthCounter = 0;
        lengthHalt = false;
        linearCounterReload = 0;
        linearCounter = 0;
        linearCounterControl = false;
        linearCounterReloadFlag = false;
    }

    public void writeRegister(int reg, int value) {
        switch (reg) {
            case 0: // $4008
                linearCounterControl = (value & 0x80) != 0;
                lengthHalt = linearCounterControl;
                linearCounterReload = value & 0x7F;
                break;

            case 2: // $400A
                timerPeriod = (timerPeriod & 0x700) | value;
                break;

            case 3: // $400B
                timerPeriod = (timerPeriod & 0x0FF) | ((value & 0x07) << 8);
                if (enabled) {
                    lengthCounter = LENGTH_TABLE[(value >> 3) & 0x1F];
                }
                linearCounterReloadFlag = true;
                break;
        }
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) {
            lengthCounter = 0;
        }
    }

    public void clockTimer() {
        if (timerValue == 0) {
            timerValue = timerPeriod;
            if (lengthCounter > 0 && linearCounter > 0) {
                sequencePosition = (sequencePosition + 1) & 0x1F;
            }
        } else {
            timerValue--;
        }
    }

    public void clockLinearCounter() {
        if (linearCounterReloadFlag) {
            linearCounter = linearCounterReload;
        } else if (linearCounter > 0) {
            linearCounter--;
        }

        if (!linearCounterControl) {
            linearCounterReloadFlag = false;
        }
    }

    public void clockLengthCounter() {
        if (!lengthHalt && lengthCounter > 0) {
            lengthCounter--;
        }
    }

    public int output() {
        if (!enabled) return 0;
        if (lengthCounter == 0) return 0;
        if (linearCounter == 0) return 0;
        if (timerPeriod < 2) return 0; // Ultrasonic silencing

        return TRIANGLE_TABLE[sequencePosition];
    }

    public int getLengthCounter() {
        return lengthCounter;
    }
}
