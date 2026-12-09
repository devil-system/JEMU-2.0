package jemu.system.atari_st;

import jemu.core.device.*;
import jemu.core.device.sound.*;

/**
 * YM2149 / AY-3-8910 compatible PSG for Atari ST
 *
 * 3 square wave channels + noise generator + envelope
 * Port A: Drive select, side select, etc.
 * Port B: Parallel port data (directly active)
 *
 * Registers:
 * R0/R1:   Channel A period (12 bit)
 * R2/R3:   Channel B period (12 bit)
 * R4/R5:   Channel C period (12 bit)
 * R6:      Noise period (5 bit)
 * R7:      Mixer control (tone/noise enable per channel, I/O direction)
 * R8:      Channel A amplitude (4 bit + envelope bit)
 * R9:      Channel B amplitude
 * R10:     Channel C amplitude
 * R11/R12: Envelope period (16 bit)
 * R13:     Envelope shape
 * R14:     Port A data (active directly)
 * R15:     Port B data
 */
public class YM2149ST extends Device implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters=new jemu.core.device.RegisterBusActivity();
    public jemu.core.device.RegisterBusActivity getRegisterBusActivity(){return boardRegisters;}

    protected static final int[] VOLUME_TABLE = {
        0, 1, 2, 3, 5, 7, 11, 16, 23, 33, 47, 67, 94, 134, 189, 255
    };

    protected int[] regs = new int[16];
    protected int selectedRegister = 0;

    // Channel state
    protected int[] channelCounter = new int[3];
    protected boolean[] channelOutput = new boolean[3];

    // Noise
    protected int noiseCounter = 0;
    protected int noiseShiftReg = 1;
    protected boolean noiseOutput = false;

    // Envelope
    protected int envCounter = 0;
    protected int envStep = 0;
    protected int envVolume = 0;
    protected boolean envAttack = false;
    protected boolean envHold = false;
    protected boolean envAlternate = false;
    protected boolean envHolding = false;

    // Audio output
    protected SoundPlayer soundPlayer;

    public YM2149ST() {
        super("YM2149");
        soundPlayer = getSoundPlayer();
        reset();
    }

    @Override
    public void reset() {
        for (int i = 0; i < 16; i++) regs[i] = 0;
        regs[7] = 0xFF; // All I/O disabled, all noise/tone off
        regs[14] = 0xFF; // Port A: all high (active low drive select)

        for (int i = 0; i < 3; i++) {
            channelCounter[i] = 0;
            channelOutput[i] = false;
        }
        noiseCounter = 0;
        noiseShiftReg = 1;
        noiseOutput = false;
        envCounter = 0;
        envStep = 0;
        envVolume = 0;
        envHolding = false;
    }

    public SoundPlayer getSoundPlayer() {
        return soundPlayer;
    }

    public void setClockSpeed(int speed) {
        // YM runs at 2 MHz in ST
    }

    public int readRegister(int reg) {
        boardRegisters.transfer(1);
        if (reg >= 0 && reg < 16) {
            return regs[reg];
        }
        return 0xFF;
    }

    public void writeRegister(int reg, int value) {
        boardRegisters.transfer(-1);
        if (reg < 0 || reg >= 16) return;

        switch (reg) {
            case 0: case 2: case 4:   // Channel period low
                regs[reg] = value & 0xFF;
                break;
            case 1: case 3: case 5:   // Channel period high
                regs[reg] = value & 0x0F;
                break;
            case 6:                    // Noise period
                regs[6] = value & 0x1F;
                break;
            case 7:                    // Mixer
                regs[7] = value;
                break;
            case 8: case 9: case 10:   // Amplitude
                regs[reg] = value & 0x1F;
                break;
            case 11:                   // Envelope period low
                regs[11] = value & 0xFF;
                break;
            case 12:                   // Envelope period high
                regs[12] = value & 0xFF;
                break;
            case 13:                   // Envelope shape - writing restarts envelope
                regs[13] = value & 0x0F;
                envStep = 0;
                envHolding = false;
                envAttack = (value & 0x04) != 0;
                envVolume = envAttack ? 0 : 15;
                break;
            case 14: case 15:          // Port data
                regs[reg] = value;
                break;
        }
    }

    public void setSelectedRegister(int reg) {
        selectedRegister = reg & 0x0F;
    }

    public int getSelectedRegister() {
        return selectedRegister;
    }

    /**
     * Called at YM clock rate (~2 MHz / 8 = 250 KHz tone rate)
     */
    @Override
    public void cycle() {
        // Update tone channels
        for (int ch = 0; ch < 3; ch++) {
            channelCounter[ch]++;
            int period = getChannelPeriod(ch);
            if (period == 0) period = 1;
            if (channelCounter[ch] >= period) {
                channelCounter[ch] = 0;
                channelOutput[ch] = !channelOutput[ch];
            }
        }

        // Update noise
        noiseCounter++;
        int noisePeriod = regs[6];
        if (noisePeriod == 0) noisePeriod = 1;
        if (noiseCounter >= noisePeriod) {
            noiseCounter = 0;
            // LFSR: bit 0 XOR bit 3, shift right
            int bit = ((noiseShiftReg ^ (noiseShiftReg >> 3)) & 1);
            noiseShiftReg = (noiseShiftReg >> 1) | (bit << 16);
            noiseOutput = (noiseShiftReg & 1) != 0;
        }

        // Update envelope
        if (!envHolding) {
            envCounter++;
            int envPeriod = getEnvelopePeriod();
            if (envPeriod == 0) envPeriod = 1;
            if (envCounter >= envPeriod) {
                envCounter = 0;
                envStep++;

                int shape = regs[13] & 0x0F;
                updateEnvelope(shape);
            }
        }
    }

    protected int getChannelPeriod(int ch) {
        return regs[ch * 2] | ((regs[ch * 2 + 1] & 0x0F) << 8);
    }

    protected int getEnvelopePeriod() {
        return regs[11] | (regs[12] << 8);
    }

    protected void updateEnvelope(int shape) {
        boolean cont = (shape & 0x08) != 0;
        boolean attack = (shape & 0x04) != 0;
        boolean alternate = (shape & 0x02) != 0;
        boolean hold = (shape & 0x01) != 0;

        if (envStep < 16) {
            envVolume = attack ? envStep : 15 - envStep;
        } else {
            if (!cont) {
                envVolume = 0;
                envHolding = true;
            } else if (hold) {
                if (alternate) {
                    envVolume = attack ? 0 : 15;
                } else {
                    envVolume = attack ? 15 : 0;
                }
                envHolding = true;
            } else if (alternate) {
                envStep = 0;
                envAttack = !envAttack;
                envVolume = envAttack ? 0 : 15;
            } else {
                envStep = 0;
                envVolume = attack ? 0 : 15;
            }
        }
    }

    /**
     * Generate audio sample
     */
    public void writeAudio() {
        int mixer = regs[7];
        int output = 0;

        for (int ch = 0; ch < 3; ch++) {
            boolean toneEnabled = (mixer & (1 << ch)) == 0;
            boolean noiseEnabled = (mixer & (8 << ch)) == 0;

            boolean signal = true;
            if (toneEnabled) signal &= channelOutput[ch];
            if (noiseEnabled) signal &= noiseOutput;
            if (!toneEnabled && !noiseEnabled) signal = false;

            if (signal) {
                int amp = regs[8 + ch];
                int volume;
                if ((amp & 0x10) != 0) {
                    // Envelope mode
                    volume = VOLUME_TABLE[envVolume];
                } else {
                    volume = VOLUME_TABLE[amp & 0x0F];
                }
                output += volume;
            }
        }

        // Mix (3 channels, max 255 each = 765, normalize to ~32767)
        int sample = (output * 32767) / 765;
        soundPlayer.writeStereo(sample, sample);
    }
}