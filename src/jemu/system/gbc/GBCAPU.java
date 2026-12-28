/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Generates audio and sound-channel state for Game Boy/Game Boy Color.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gbc;

import jemu.core.device.Device;
import jemu.core.device.sound.*;

public class GBCAPU extends Device implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    protected static final double MASTER_VOLUME = 0.75;
    protected static final int SAMPLE_RATE = 44100;

    protected int[] reg = new int[0x30];

    protected GBSquareChannel ch1 = new GBSquareChannel(true);
    protected GBSquareChannel ch2 = new GBSquareChannel(false);
    protected GBWaveChannel ch3 = new GBWaveChannel();
    protected GBNoiseChannel ch4 = new GBNoiseChannel();

    protected boolean apuEnabled = true;
    protected int vinLeft = 7;
    protected int vinRight = 7;
    protected int panLeft = 0xF;
    protected int panRight = 0xF;

    protected int frameSeqCycles = 0;
    protected int frameSeqStep = 0;
    protected static final int FRAME_SEQ_PERIOD = 8192; // in T-cycles

    protected SoundPlayer player;
    protected int clockSpeed;

    protected boolean debug = false;

    public GBCAPU(int clockSpeed) {
        super("GBC APU");
        this.clockSpeed = clockSpeed;
        player = SoundUtil.getSoundPlayer(true);
        if (player != null) {
            player.setFormat(SoundUtil.UPCM8);
        }
    }

    public SoundPlayer getSoundPlayer() {
        return player;
    }

    public void setDebug(boolean d) {
        this.debug = d;
    }

    @Override
    public void reset() {
        for (int i = 0; i < reg.length; i++) reg[i] = 0;
        ch1.reset();
        ch2.reset();
        ch3.reset();
        ch4.reset();
        apuEnabled = true;
        vinLeft = 7;
        vinRight = 7;
        panLeft = 0xF;
        panRight = 0xF;
        frameSeqCycles = 0;
        frameSeqStep = 0;
    }

    /**
     * Called once per T-cycle (4.194304 MHz in normal speed). Each call represents exactly 1
     * T-cycle.
     */
    public void cycle() {
        if (!apuEnabled) return;

        // Frame sequencer runs at 512 Hz = every 8192 T-cycles
        frameSeqCycles++;
        if (frameSeqCycles >= FRAME_SEQ_PERIOD) {
            frameSeqCycles -= FRAME_SEQ_PERIOD;
            tickFrameSequencer();
        }

        // All channel timers tick every T-cycle
        ch1.clockTimer();
        ch2.clockTimer();
        ch3.clockTimer();
        ch4.clockTimer();
    }

    protected void tickFrameSequencer() {
        switch (frameSeqStep & 7) {
            case 0:
                clockLength();
                break;
            case 1:
                break;
            case 2:
                clockLength();
                clockSweep();
                break;
            case 3:
                break;
            case 4:
                clockLength();
                break;
            case 5:
                break;
            case 6:
                clockLength();
                clockSweep();
                break;
            case 7:
                clockEnvelopes();
                break;
        }
        frameSeqStep = (frameSeqStep + 1) & 7;
    }

    protected void clockLength() {
        ch1.clockLength();
        ch2.clockLength();
        ch3.clockLength();
        ch4.clockLength();
    }

    protected void clockSweep() {
        ch1.clockSweep();
    }

    protected void clockEnvelopes() {
        ch1.clockEnvelope();
        ch2.clockEnvelope();
        ch4.clockEnvelope();
    }

    public void writeAudio() {
        if (player == null || !apuEnabled) return;

        int s1 = ch1.getOutput();
        int s2 = ch2.getOutput();
        int s3 = ch3.getOutput();
        int s4 = ch4.getOutput();

        int leftMix = 0;
        int rightMix = 0;

        if ((panLeft & 0x01) != 0) leftMix += s1;
        if ((panLeft & 0x02) != 0) leftMix += s2;
        if ((panLeft & 0x04) != 0) leftMix += s3;
        if ((panLeft & 0x08) != 0) leftMix += s4;

        if ((panRight & 0x01) != 0) rightMix += s1;
        if ((panRight & 0x02) != 0) rightMix += s2;
        if ((panRight & 0x04) != 0) rightMix += s3;
        if ((panRight & 0x08) != 0) rightMix += s4;

        double lOut = (leftMix / 60.0) * (vinLeft + 1) / 8.0 * MASTER_VOLUME;
        double rOut = (rightMix / 60.0) * (vinRight + 1) / 8.0 * MASTER_VOLUME;

        int l = Math.max(0, Math.min(255, (int) (lOut * 255)));
        int r = Math.max(0, Math.min(255, (int) (rOut * 255)));

        player.writeStereo(l, r);
    }

    public int readReg(int address) {
        boardRegisters.transfer(1);
        int idx = address - 0xFF10;
        if (idx < 0) return 0xFF;

        if (address >= 0xFF30 && address <= 0xFF3F) {
            return ch3.readWaveRAM(address - 0xFF30);
        }

        switch (address) {
            case 0xFF10:
                return ch1.getSweepReg() | 0x80;
            case 0xFF11:
                return ch1.getLengthReg() | 0x3F;
            case 0xFF12:
                return ch1.getEnvReg();
            case 0xFF13:
                return 0xFF;
            case 0xFF14:
                return ch1.getFreqHiReg() | 0xBF;
            case 0xFF16:
                return ch2.getLengthReg() | 0x3F;
            case 0xFF17:
                return ch2.getEnvReg();
            case 0xFF18:
                return 0xFF;
            case 0xFF19:
                return ch2.getFreqHiReg() | 0xBF;
            case 0xFF1A:
                return ch3.getDACReg() | 0x7F;
            case 0xFF1B:
                return 0xFF;
            case 0xFF1C:
                return ch3.getVolReg() | 0x9F;
            case 0xFF1D:
                return 0xFF;
            case 0xFF1E:
                return ch3.getFreqHiReg() | 0xBF;
            case 0xFF20:
                return 0xFF;
            case 0xFF21:
                return ch4.getEnvReg();
            case 0xFF22:
                return ch4.getPolyReg();
            case 0xFF23:
                return ch4.getCtrlReg() | 0xBF;
            case 0xFF24:
                return ((vinLeft & 7) << 4) | (vinRight & 7) | 0x77;
            case 0xFF25:
                return (panLeft << 4) | panRight;
            case 0xFF26:
                {
                    int status = apuEnabled ? 0x80 : 0x00;
                    if (ch1.isEnabled()) status |= 0x01;
                    if (ch2.isEnabled()) status |= 0x02;
                    if (ch3.isEnabled()) status |= 0x04;
                    if (ch4.isEnabled()) status |= 0x08;
                    return status | 0x70;
                }
            default:
                if (idx >= 0 && idx < reg.length) return reg[idx] | 0xFF;
                return 0xFF;
        }
    }

    public void writeReg(int address, int value) {
        boardRegisters.transfer(-1);
        value &= 0xFF;
        int idx = address - 0xFF10;
        if (idx >= 0 && idx < reg.length) reg[idx] = value;

        if (address >= 0xFF30 && address <= 0xFF3F) {
            ch3.writeWaveRAM(address - 0xFF30, value);
            return;
        }

        if (!apuEnabled && address != 0xFF26) return;

        switch (address) {
            case 0xFF10:
                ch1.writeSweep(value);
                break;
            case 0xFF11:
                ch1.writeLength(value);
                break;
            case 0xFF12:
                ch1.writeEnvelope(value);
                break;
            case 0xFF13:
                ch1.writeFreqLo(value);
                break;
            case 0xFF14:
                ch1.writeFreqHi(value);
                break;
            case 0xFF16:
                ch2.writeLength(value);
                break;
            case 0xFF17:
                ch2.writeEnvelope(value);
                break;
            case 0xFF18:
                ch2.writeFreqLo(value);
                break;
            case 0xFF19:
                ch2.writeFreqHi(value);
                break;
            case 0xFF1A:
                ch3.writeDACEnable(value);
                break;
            case 0xFF1B:
                ch3.writeLength(value);
                break;
            case 0xFF1C:
                ch3.writeVolume(value);
                break;
            case 0xFF1D:
                ch3.writeFreqLo(value);
                break;
            case 0xFF1E:
                ch3.writeFreqHi(value);
                break;
            case 0xFF20:
                ch4.writeLength(value);
                break;
            case 0xFF21:
                ch4.writeEnvelope(value);
                break;
            case 0xFF22:
                ch4.writePolynomial(value);
                break;
            case 0xFF23:
                ch4.writeControl(value);
                break;
            case 0xFF24:
                vinRight = value & 0x07;
                vinLeft = (value >> 4) & 0x07;
                break;
            case 0xFF25:
                panRight = value & 0x0F;
                panLeft = (value >> 4) & 0x0F;
                break;
            case 0xFF26:
                apuEnabled = (value & 0x80) != 0;
                if (!apuEnabled) {
                    ch1.reset();
                    ch2.reset();
                    ch3.reset();
                    ch4.reset();
                    for (int i = 0; i < 0x20; i++) reg[i] = 0;
                }
                break;
        }
    }
}
