/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      NES APU implementation with fixed frame counter timing and support for external
 *               expansion audio mixing.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nes;

import jemu.core.device.*;
import jemu.core.device.sound.*;

/**
 * NES APU implementation with fixed frame counter timing and support for external expansion audio
 * mixing.
 *
 * <p>Supports: - Pulse 1 - Pulse 2 - Triangle - Noise - DMC - External audio input (for example FDS
 * audio)
 *
 * @author Devil-System
 */
public class NESAPU extends Device implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    protected static final double MASTER_GAIN = 0.80;
    protected static final double EXTERNAL_AUDIO_GAIN = 0.35;

    protected SoundPlayer player;

    protected NESPulse pulse1 = new NESPulse(true);
    protected NESPulse pulse2 = new NESPulse(false);
    protected NESTriangle triangle = new NESTriangle();
    protected NESNoise noise = new NESNoise();
    protected NESDMC dmc = new NESDMC();

    /** External audio input level. Expected range: 0..63 */
    protected int externalAudio = 0;

    // Frame counter state
    protected int frameCounterCycles = 0;
    protected int frameCounterStep = 0;
    protected boolean frameCounterMode = false;
    protected boolean frameIRQInhibit = true;
    protected boolean frameIRQFlag = false;

    // Frame counter timing in CPU cycles
    protected static final int[] FRAME_COUNTER_4STEP = {7457, 14913, 22371, 29828, 29829, 29830};
    protected static final int[] FRAME_COUNTER_5STEP = {7457, 14913, 22371, 29829, 37281, 37282};

    protected int status = 0;
    protected int clockSpeed;
    protected boolean evenCycle = false;
    protected int cpuCycle = 0;

    protected NESMemory memory;
    protected boolean debug = false;

    public NESAPU(int clockSpeed) {
        super("NES APU");
        this.clockSpeed = clockSpeed;

        player = SoundUtil.getSoundPlayer(false);
        if (player != null) {
            player.setFormat(SoundUtil.UPCM8);
        }
    }

    public void setMemory(NESMemory memory) {
        this.memory = memory;
        this.dmc.setMemory(memory);
    }

    public SoundPlayer getSoundPlayer() {
        return player;
    }

    /**
     * Sets the current external audio level. This is used for expansion sound, such as FDS audio.
     */
    public void setExternalAudio(int value) {
        this.externalAudio = value & 0x3F;
    }

    @Override
    public void reset() {
        pulse1.reset();
        pulse2.reset();
        triangle.reset();
        noise.reset();
        dmc.reset();

        frameCounterCycles = 0;
        frameCounterStep = 0;
        frameCounterMode = false;
        frameIRQInhibit = true;
        frameIRQFlag = false;
        status = 0;
        evenCycle = false;
        cpuCycle = 0;
        externalAudio = 0;

        // Silence all channels on reset
        writeStatus(0);
    }

    public void writePulse1(int reg, int value) {
        boardRegisters.transfer(-1);
        pulse1.writeRegister(reg, value);
    }

    public void writePulse2(int reg, int value) {
        boardRegisters.transfer(-1);
        pulse2.writeRegister(reg, value);
    }

    public void writeTriangle(int reg, int value) {
        boardRegisters.transfer(-1);
        triangle.writeRegister(reg, value);
    }

    public void writeNoise(int reg, int value) {
        boardRegisters.transfer(-1);
        noise.writeRegister(reg, value);
    }

    public void writeDMC(int reg, int value) {
        boardRegisters.transfer(-1);
        dmc.writeRegister(reg, value);
    }

    public void writeStatus(int value) {
        boardRegisters.transfer(-1);
        status = value & 0x1F;

        pulse1.setEnabled((value & 0x01) != 0);
        pulse2.setEnabled((value & 0x02) != 0);
        triangle.setEnabled((value & 0x04) != 0);
        noise.setEnabled((value & 0x08) != 0);
        dmc.setEnabled((value & 0x10) != 0);

        dmc.clearIRQFlag();
    }

    public int readStatus() {
        boardRegisters.transfer(1);
        int result = 0;

        if (pulse1.getLengthCounter() > 0) {
            result |= 0x01;
        }
        if (pulse2.getLengthCounter() > 0) {
            result |= 0x02;
        }
        if (triangle.getLengthCounter() > 0) {
            result |= 0x04;
        }
        if (noise.getLengthCounter() > 0) {
            result |= 0x08;
        }
        if (dmc.getBytesRemaining() > 0) {
            result |= 0x10;
        }
        if (frameIRQFlag) {
            result |= 0x40;
        }
        if (dmc.getIRQFlag()) {
            result |= 0x80;
        }

        frameIRQFlag = false;

        return result;
    }

    public void writeFrameCounter(int value) {
        boardRegisters.transfer(-1);
        frameCounterMode = (value & 0x80) != 0;
        frameIRQInhibit = (value & 0x40) != 0;

        if (frameIRQInhibit) {
            frameIRQFlag = false;
        }

        // Reset the sequencer
        cpuCycle = 0;
        frameCounterStep = 0;

        // In 5-step mode, quarter-frame and half-frame clock immediately
        if (frameCounterMode) {
            clockQuarterFrame();
            clockHalfFrame();
        }
    }

    public void cycle() {
        evenCycle = !evenCycle;

        // Triangle clocks every CPU cycle
        triangle.clockTimer();

        // Other channels clock on even CPU cycles
        if (evenCycle) {
            pulse1.clockTimer();
            pulse2.clockTimer();
            noise.clockTimer();
            dmc.clockTimer();
        }

        // Frame counter
        cpuCycle++;
        int[] steps = frameCounterMode ? FRAME_COUNTER_5STEP : FRAME_COUNTER_4STEP;

        if (frameCounterStep < steps.length && cpuCycle >= steps[frameCounterStep]) {
            if (!frameCounterMode) {
                // 4-step mode
                switch (frameCounterStep) {
                    case 0:
                        clockQuarterFrame();
                        break;
                    case 1:
                        clockQuarterFrame();
                        clockHalfFrame();
                        break;
                    case 2:
                        clockQuarterFrame();
                        break;
                    case 3:
                        if (!frameIRQInhibit) {
                            frameIRQFlag = true;
                        }
                        break;
                    case 4:
                        clockQuarterFrame();
                        clockHalfFrame();
                        if (!frameIRQInhibit) {
                            frameIRQFlag = true;
                        }
                        break;
                    case 5:
                        if (!frameIRQInhibit) {
                            frameIRQFlag = true;
                        }
                        cpuCycle = 0;
                        frameCounterStep = -1;
                        break;
                }
            } else {
                // 5-step mode
                switch (frameCounterStep) {
                    case 0:
                        clockQuarterFrame();
                        break;
                    case 1:
                        clockQuarterFrame();
                        clockHalfFrame();
                        break;
                    case 2:
                        clockQuarterFrame();
                        break;
                    case 3:
                        // No action on this step
                        break;
                    case 4:
                        clockQuarterFrame();
                        clockHalfFrame();
                        break;
                    case 5:
                        cpuCycle = 0;
                        frameCounterStep = -1;
                        break;
                }
            }
            frameCounterStep++;
        }
    }

    protected void clockQuarterFrame() {
        pulse1.clockEnvelope();
        pulse2.clockEnvelope();
        triangle.clockLinearCounter();
        noise.clockEnvelope();
    }

    protected void clockHalfFrame() {
        pulse1.clockLengthCounter();
        pulse2.clockLengthCounter();
        triangle.clockLengthCounter();
        noise.clockLengthCounter();

        pulse1.clockSweep();
        pulse2.clockSweep();
    }

    public void writeAudio() {
        if (player == null) {
            return;
        }

        int p1 = pulse1.output();
        int p2 = pulse2.output();
        int tri = triangle.output();
        int noi = noise.output();
        int dm = dmc.output();

        // Standard NES pulse mixer
        double pulseOut = 0.0;
        if ((p1 + p2) > 0) {
            pulseOut = 95.88 / ((8128.0 / (p1 + p2)) + 100.0);
        }

        // Standard NES triangle/noise/DMC mixer
        double tndOut = 0.0;
        double tndDenom = (tri / 8227.0) + (noi / 12241.0) + (dm / 22638.0);
        if (tndDenom > 0.0) {
            tndOut = 159.79 / (100.0 + (1.0 / tndDenom));
        }

        // Mix external audio as a normalized expansion input.
        // The exact analog level depends on hardware and can be tuned.
        double extOut = (externalAudio / 63.0) * EXTERNAL_AUDIO_GAIN;

        double output = (pulseOut + tndOut + extOut) * MASTER_GAIN;

        int sample = (int) (output * 255.0);
        sample = Math.max(0, Math.min(255, sample));

        player.writeMono(sample);
    }

    public boolean isIRQActive() {
        return frameIRQFlag || dmc.getIRQFlag();
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }
}
