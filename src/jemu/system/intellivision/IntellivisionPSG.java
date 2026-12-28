/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      AY-3-8914 PSG with the Intellivision's physical register ordering.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.intellivision;

import java.util.Arrays;
import java.util.function.IntSupplier;

/** AY-3-8914 PSG with the Intellivision's physical register ordering. */
public final class IntellivisionPSG {
    private static final int[] READ_MASK = {
        0xff, 0xff, 0xff, 0xff, 0x0f, 0x0f, 0x0f, 0xff,
        0xff, 0x1f, 0x0f, 0x3f, 0x3f, 0x3f, 0xff, 0xff
    };
    private static final int[] LEVEL = {0, 1, 2, 3, 4, 5, 7, 10, 13, 17, 21, 27, 37, 47, 65, 127};

    private final int[] registers = new int[16];
    private final int[] toneCounter = new int[3];
    private final int[] tonePeriod = new int[3];
    private final boolean[] toneOutput = new boolean[3];
    private int rightController = 0xff;
    private int leftController = 0xff;
    private int divider;
    private int noiseCounter;
    private int noisePeriod;
    private int noiseLfsr;
    private boolean noiseOutput;
    private int envelopeCounter;
    private int envelopePeriod;
    private int envelopeStep;
    private int envelopeAttack;
    private boolean envelopeHold;
    private boolean envelopeAlternate;
    private boolean envelopeHolding;
    private IntSupplier portAInput;
    private IntSupplier portBInput;

    public IntellivisionPSG() {
        reset();
    }

    public void reset() {
        Arrays.fill(registers, 0);
        Arrays.fill(toneCounter, 0);
        Arrays.fill(tonePeriod, 1);
        Arrays.fill(toneOutput, false);
        rightController = leftController = 0xff;
        divider = 7;
        noiseCounter = 0;
        noisePeriod = 1;
        noiseLfsr = 0x1ffff;
        noiseOutput = true;
        envelopeCounter = 0;
        envelopePeriod = 2;
        restartEnvelope(0);
    }

    public int read(int register) {
        register &= 15;
        if (register == 14)
            return (registers[8] & 0x40) == 0
                    ? (portAInput == null ? rightController : portAInput.getAsInt() & 0xff)
                    : registers[14];
        if (register == 15)
            return (registers[8] & 0x80) == 0
                    ? (portBInput == null ? leftController : portBInput.getAsInt() & 0xff)
                    : registers[15];
        return registers[register] & READ_MASK[register];
    }

    public void write(int register, int value) {
        register &= 15;
        value &= 0xff;
        registers[register] = value;
        switch (register) {
            case 0:
            case 4:
                updateTonePeriod(0);
                break;
            case 1:
            case 5:
                updateTonePeriod(1);
                break;
            case 2:
            case 6:
                updateTonePeriod(2);
                break;
            case 3:
            case 7:
                updateEnvelopePeriod();
                break;
            case 9:
                noisePeriod = value & 0x1f;
                if (noisePeriod == 0) noisePeriod = 1;
                break;
            case 10:
                restartEnvelope(value);
                break;
            default:
                break;
        }
    }

    private void updateTonePeriod(int channel) {
        int period = ((registers[4 + channel] & 0x0f) << 8) | registers[channel];
        tonePeriod[channel] = period == 0 ? 1 : period;
    }

    private void updateEnvelopePeriod() {
        int period = (registers[7] << 8) | registers[3];
        envelopePeriod = Math.max(1, period << 1);
    }

    private void restartEnvelope(int shape) {
        shape &= 0x0f;
        envelopeAttack = (shape & 0x04) == 0 ? 0 : 0x0f;
        if ((shape & 0x08) == 0) {
            envelopeHold = true;
            envelopeAlternate = envelopeAttack != 0;
        } else {
            envelopeHold = (shape & 0x01) != 0;
            envelopeAlternate = (shape & 0x02) != 0;
        }
        envelopeStep = 0x0f;
        envelopeCounter = 0;
        envelopeHolding = false;
    }

    /** Clocks one PSG input clock; the console supplies MASTER/2. */
    public void clock() {
        if (divider-- != 0) return;
        divider = 7;
        for (int channel = 0; channel < 3; channel++) {
            if (++toneCounter[channel] >= tonePeriod[channel]) {
                toneCounter[channel] = 0;
                toneOutput[channel] = !toneOutput[channel];
            }
        }
        if (++noiseCounter >= noisePeriod) {
            noiseCounter = 0;
            int feedback = (noiseLfsr ^ (noiseLfsr >> 3)) & 1;
            noiseLfsr = (noiseLfsr >> 1) | (feedback << 16);
            noiseOutput = (noiseLfsr & 1) != 0;
        }
        if (!envelopeHolding && ++envelopeCounter >= envelopePeriod) {
            envelopeCounter = 0;
            if (envelopeStep == 0) {
                if (envelopeHold) {
                    if (envelopeAlternate) envelopeAttack ^= 0x0f;
                    envelopeHolding = true;
                } else {
                    if (envelopeAlternate) envelopeAttack ^= 0x0f;
                    envelopeStep = 0x0f;
                }
            } else envelopeStep--;
        }
    }

    /** Signed instantaneous mix, centred by the caller around unsigned PCM 128. */
    public int getSample() {
        int mixer = registers[8];
        int envelope = envelopeStep ^ envelopeAttack;
        int sample = 0;
        for (int channel = 0; channel < 3; channel++) {
            boolean gate =
                    (toneOutput[channel] || (mixer & (1 << channel)) != 0)
                            && (noiseOutput || (mixer & (8 << channel)) != 0);
            int volumeRegister = registers[11 + channel] & 0x3f;
            int envelopeMode = (volumeRegister >> 4) & 3;
            int volume = envelopeMode == 0 ? volumeRegister & 15 : envelope >> (3 - envelopeMode);
            int level = LEVEL[volume & 15];
            sample += gate ? level : -level;
        }
        return sample;
    }

    public int getRegister(int register) {
        return registers[register & 15];
    }

    public void setRightController(int value) {
        rightController = value & 0xff;
    }

    public void setLeftController(int value) {
        leftController = value & 0xff;
    }

    public void setPortAInput(IntSupplier provider) {
        portAInput = provider;
    }

    public void setPortBInput(IntSupplier provider) {
        portBInput = provider;
    }
}
