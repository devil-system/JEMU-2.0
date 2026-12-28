/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      NES APU DMC (Delta Modulation Channel).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes;

/** NES APU DMC (Delta Modulation Channel) */
public class NESDMC {

    protected static final int[] DMC_TABLE = {
        428, 380, 340, 320, 286, 254, 226, 214, 190, 160, 142, 128, 106, 84, 72, 54
    };

    protected NESMemory memory;
    protected boolean enabled = false;

    // Timer
    protected int timerPeriod = 428;
    protected int timerValue = 0;

    // Output
    protected int outputLevel = 0;

    // Sample
    protected int sampleAddress = 0xC000;
    protected int sampleLength = 0;
    protected int currentAddress = 0;
    protected int bytesRemaining = 0;
    protected int sampleBuffer = 0;
    protected boolean sampleBufferEmpty = true;

    // Output unit
    protected int shiftRegister = 0;
    protected int bitsRemaining = 0;
    protected boolean silenceFlag = true;

    // Flags
    protected boolean irqEnabled = false;
    protected boolean irqFlag = false;
    protected boolean loop = false;

    public void setMemory(NESMemory memory) {
        this.memory = memory;
    }

    public void reset() {
        enabled = false;
        timerPeriod = 428;
        timerValue = 0;
        outputLevel = 0;
        sampleAddress = 0xC000;
        sampleLength = 0;
        currentAddress = 0;
        bytesRemaining = 0;
        sampleBuffer = 0;
        sampleBufferEmpty = true;
        shiftRegister = 0;
        bitsRemaining = 0;
        silenceFlag = true;
        irqEnabled = false;
        irqFlag = false;
        loop = false;
    }

    public void writeRegister(int reg, int value) {
        switch (reg) {
            case 0: // $4010
                irqEnabled = (value & 0x80) != 0;
                if (!irqEnabled) {
                    irqFlag = false;
                }
                loop = (value & 0x40) != 0;
                timerPeriod = DMC_TABLE[value & 0x0F];
                break;

            case 1: // $4011
                outputLevel = value & 0x7F;
                break;

            case 2: // $4012
                sampleAddress = 0xC000 | ((value & 0xFF) << 6);
                break;

            case 3: // $4013
                sampleLength = ((value & 0xFF) << 4) | 1;
                break;
        }
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;

        if (!enabled) {
            bytesRemaining = 0;
        } else {
            if (bytesRemaining == 0) {
                restart();
            }
        }
    }

    protected void restart() {
        currentAddress = sampleAddress;
        bytesRemaining = sampleLength;
    }

    public void clockTimer() {
        if (timerValue == 0) {
            timerValue = timerPeriod;
            clockOutputUnit();
        } else {
            timerValue--;
        }

        // Attempt to fill sample buffer
        if (sampleBufferEmpty && bytesRemaining > 0) {
            fillSampleBuffer();
        }
    }

    protected void clockOutputUnit() {
        if (bitsRemaining == 0) {
            bitsRemaining = 8;
            if (sampleBufferEmpty) {
                silenceFlag = true;
            } else {
                silenceFlag = false;
                shiftRegister = sampleBuffer;
                sampleBufferEmpty = true;
            }
        }

        if (!silenceFlag) {
            if ((shiftRegister & 0x01) != 0) {
                if (outputLevel <= 125) {
                    outputLevel += 2;
                }
            } else {
                if (outputLevel >= 2) {
                    outputLevel -= 2;
                }
            }
        }

        shiftRegister >>= 1;
        bitsRemaining--;
    }

    protected void fillSampleBuffer() {
        if (memory == null) return;

        sampleBuffer = memory.readByte(currentAddress) & 0xFF;
        sampleBufferEmpty = false;

        currentAddress++;
        if (currentAddress > 0xFFFF) {
            currentAddress = 0x8000;
        }

        bytesRemaining--;
        if (bytesRemaining == 0) {
            if (loop) {
                restart();
            } else if (irqEnabled) {
                irqFlag = true;
            }
        }
    }

    public int output() {
        return outputLevel;
    }

    public int getBytesRemaining() {
        return bytesRemaining;
    }

    public boolean getIRQFlag() {
        return irqFlag;
    }

    public void clearIRQFlag() {
        irqFlag = false;
    }
}
