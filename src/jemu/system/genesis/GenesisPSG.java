/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Genesis/Mega Drive SN76489 PSG.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.genesis;

import jemu.core.device.sound.SN76489;

/**
 * Genesis/Mega Drive SN76489 PSG.
 *
 * <p>The generic JEMU SN76489 is tuned for older machines and uses a different channel mapping. The
 * Mega Drive expects the standard TI latch layout: tone0, volume0, tone1, volume1, tone2, volume2,
 * noise, volume3.
 */
final class GenesisPSG extends SN76489 {

    private static final int INTERNAL_DIVIDER = 16;
    private static final int INITIAL_LFSR = 0x8000;
    private static final int[] VOLUME = {
        1024, 813, 646, 513, 408, 324, 257, 204,
        162, 129, 102, 81, 65, 51, 41, 0
    };

    private final int[] tone = new int[3];
    private final int[] toneCounter = new int[3];
    private final boolean[] toneOutput = new boolean[3];
    private final int[] attenuation = new int[4];

    private int latchedRegister;
    private int noiseControl;
    private int noiseCounter;
    private boolean noiseCounterOutput;
    private boolean noiseOutput;
    private int noiseLfsr;
    private int divider;

    GenesisPSG() {
        super();
        reset();
    }

    @Override
    public void reset() {
        if (tone == null || toneCounter == null || toneOutput == null || attenuation == null) {
            return;
        }
        for (int i = 0; i < 3; i++) {
            tone[i] = 0;
            toneCounter[i] = 1;
            toneOutput[i] = false;
        }
        for (int i = 0; i < 4; i++) {
            attenuation[i] = 0x0f;
        }
        latchedRegister = 0;
        noiseControl = 0;
        noiseCounter = 1;
        noiseCounterOutput = false;
        noiseOutput = false;
        noiseLfsr = INITIAL_LFSR;
        divider = INTERNAL_DIVIDER;
    }

    @Override
    public void resetVolume() {
        for (int i = 0; i < 4; i++) {
            attenuation[i] = 0x0f;
        }
    }

    @Override
    public int readPort(int port) {
        return 0xff;
    }

    @Override
    public void writePort(int port, int value) {
        getRegisterBusActivity().transfer(-1);
        value &= 0xff;
        if ((value & 0x80) != 0) {
            latchedRegister = (value >>> 4) & 0x07;
            writeLowBits(value & 0x0f);
        } else {
            writeHighBits(value & 0x3f);
        }
    }

    void tickInputClock() {
        if (--divider != 0) {
            return;
        }
        divider = INTERNAL_DIVIDER;

        for (int i = 0; i < 3; i++) {
            int period = Math.max(1, tone[i]);
            if (--toneCounter[i] <= 0) {
                toneCounter[i] = period;
                toneOutput[i] = !toneOutput[i];
            }
        }

        int noiseReload = noiseReloadValue();
        if (--noiseCounter <= 0) {
            noiseCounter = Math.max(1, noiseReload);
            noiseCounterOutput = !noiseCounterOutput;
            if (noiseCounterOutput) {
                shiftNoise();
            }
        }
    }

    int signedSample() {
        int sum = 0;
        for (int i = 0; i < 3; i++) {
            int volume = VOLUME[attenuation[i] & 0x0f];
            sum += toneOutput[i] ? volume : -volume;
        }
        int noiseVolume = VOLUME[attenuation[3] & 0x0f];
        sum += noiseOutput ? noiseVolume : -noiseVolume;
        return sum / 4;
    }

    private void writeLowBits(int value) {
        switch (latchedRegister) {
            case 0:
            case 2:
            case 4:
                {
                    int channel = latchedRegister >>> 1;
                    tone[channel] = (tone[channel] & 0x3f0) | (value & 0x0f);
                    break;
                }
            case 1:
            case 3:
            case 5:
                attenuation[latchedRegister >>> 1] = value & 0x0f;
                break;
            case 6:
                writeNoise(value);
                break;
            case 7:
                attenuation[3] = value & 0x0f;
                break;
            default:
                break;
        }
    }

    private void writeHighBits(int value) {
        switch (latchedRegister) {
            case 0:
            case 2:
            case 4:
                {
                    int channel = latchedRegister >>> 1;
                    tone[channel] = (tone[channel] & 0x00f) | ((value & 0x3f) << 4);
                    break;
                }
            default:
                writeLowBits(value & 0x0f);
                break;
        }
    }

    private void writeNoise(int value) {
        noiseControl = value & 0x07;
        noiseLfsr = INITIAL_LFSR;
        noiseOutput = false;
        noiseCounterOutput = false;
        noiseCounter = Math.max(1, noiseReloadValue());
    }

    private int noiseReloadValue() {
        switch (noiseControl & 0x03) {
            case 0:
                return 0x10;
            case 1:
                return 0x20;
            case 2:
                return 0x40;
            default:
                return Math.max(1, tone[2]);
        }
    }

    private void shiftNoise() {
        noiseOutput = (noiseLfsr & 1) != 0;
        int inputBit;
        if ((noiseControl & 0x04) != 0) {
            inputBit = (noiseLfsr ^ (noiseLfsr >>> 3)) & 1;
        } else {
            inputBit = noiseLfsr & 1;
        }
        noiseLfsr = (noiseLfsr >>> 1) | (inputBit << 15);
    }
}
