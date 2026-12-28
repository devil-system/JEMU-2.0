/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Generates audio and sound-channel state for Game Boy Advance.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gba;

import jemu.core.device.Device;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.sound.SoundUtil;

public class GBAAPU extends Device implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.VideoBusActivity boardFifo =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getBoardFifoActivity() {
        return boardFifo;
    }

    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    private static final double MASTER_VOLUME = 0.75;
    private static final int SAMPLE_RATE = 44100;
    private static final int FIFO_CAPACITY = 32;
    private static final int[] PSG_VOLUME = {1, 2, 4, 0};

    private byte[][] fifo = new byte[2][FIFO_CAPACITY];
    private int[] fifoRead = new int[2];
    private int[] fifoWrite = new int[2];
    private int[] fifoSize = new int[2];
    private int[] fifoLatch = new int[2];

    private GBAPSGToneAndSweep ch1 = new GBAPSGToneAndSweep(true);
    private GBAPSGTone ch2 = new GBAPSGTone();
    private GBAPSGWave ch3 = new GBAPSGWave();
    private GBAPSGNoise ch4 = new GBAPSGNoise();

    private int moduleStep = 0;
    private int moduleClock = 0;
    private int latCh1 = 0, latCh2 = 0, latCh3 = 0, latCh4 = 0;

    public int soundcntL = 0;
    public int soundcntH = 0;
    public boolean masterEnable = false;
    public int soundbias = 0x0200;
    private boolean skipBoot = true;

    private SoundPlayer player;

    public GBAAPU(int clockSpeed) {
        super("GBA APU");
        player = SoundUtil.getSoundPlayer(true);
        if (player != null) {
            player.setFormat(SoundUtil.UPCM8);
        }
    }

    public SoundPlayer getSoundPlayer() {
        return player;
    }

    public void setSkipBoot(boolean skipBoot) {
        this.skipBoot = skipBoot;
        if (!masterEnable) {
            soundbias = skipBoot ? 0x0200 : 0;
        }
    }

    @Override
    public void reset() {
        for (int f = 0; f < 2; f++) resetFifo(f);
        ch1.reset();
        ch2.reset();
        ch3.reset();
        ch4.reset();
        moduleStep = 0;
        moduleClock = 0;
        latCh1 = latCh2 = latCh3 = latCh4 = 0;
        soundcntL = 0;
        soundcntH = 0;
        masterEnable = false;
        soundbias = skipBoot ? 0x0200 : 0;
    }

    public void resetFifo(int ch) {
        fifoRead[ch] = 0;
        fifoWrite[ch] = 0;
        fifoSize[ch] = 0;
        fifoLatch[ch] = 0;
        for (int i = 0; i < FIFO_CAPACITY; i++) fifo[ch][i] = 0;
    }

    private void pushFifo(int ch, int val) {
        if (fifoSize[ch] < FIFO_CAPACITY) {
            fifo[ch][fifoWrite[ch]] = (byte) (val & 0xFF);
            fifoWrite[ch] = (fifoWrite[ch] + 1) % FIFO_CAPACITY;
            fifoSize[ch]++;
            boardFifo.transfer(-1);
        }
    }

    public void writeFifo8(int ch, int val) {
        boardRegisters.transfer(-1);
        for (int i = 0; i < 4; i++) {
            pushFifo(ch, val);
        }
    }

    public void writeFifo16(int ch, int val) {
        boardRegisters.transfer(-1);
        pushFifo(ch, val);
        pushFifo(ch, val >> 8);
        pushFifo(ch, val);
        pushFifo(ch, val >> 8);
    }

    public void writeFifo32(int ch, int val) {
        boardRegisters.transfer(-1);
        pushFifo(ch, val);
        pushFifo(ch, val >> 8);
        pushFifo(ch, val >> 16);
        pushFifo(ch, val >> 24);
    }

    public boolean isFifoRequestingDMA(int ch) {
        return fifoSize[ch] <= 16;
    }

    public void onTimerOverflow(int timerId, GBAMemory memory) {
        if (!masterEnable) return;
        for (int ch = 0; ch < 2; ch++) {
            int timerBit = (ch == 0) ? 10 : 14;
            int timerSel = (soundcntH >> timerBit) & 1;
            if (timerSel != timerId) continue;
            if (fifoSize[ch] > 0) {
                fifoLatch[ch] = fifo[ch][fifoRead[ch]] << 3;
                fifoRead[ch] = (fifoRead[ch] + 1) % FIFO_CAPACITY;
                fifoSize[ch]--;
                boardFifo.transfer(1);
            }
            if (fifoSize[ch] <= 16 && memory != null && memory.dma != null) {
                memory.dma.onFIFORequest(ch);
            }
        }
    }

    public void stepModules() {
        if ((moduleStep & 1) == 0) {
            ch1.clockLength();
            ch2.clockLength();
            ch3.clockLength();
            ch4.clockLength();
        }
        if (moduleStep == 2 || moduleStep == 6) {
            ch1.clockSweep();
        }
        if (moduleStep == 7) {
            ch1.clockEnvelope();
            ch2.clockEnvelope();
            ch4.clockEnvelope();
        }
        moduleStep = (moduleStep + 1) & 7;
    }

    public void tick() {
        tick(1);
    }

    public void tick(int cycles) {
        if (!masterEnable) {
            return;
        }
        ch1.clockTimer(cycles);
        ch2.clockTimer(cycles);
        ch3.clockTimer(cycles);
        ch4.clockTimer(cycles);
        moduleClock += cycles;
        while (moduleClock >= 32768) {
            moduleClock -= 32768;
            stepModules();
        }
    }

    public void writePSG(int addr, int val) {
        boardRegisters.transfer(-1);
        switch (addr) {
            case 0x060:
                ch1.writeSweep(val);
                break;
            case 0x062:
                ch1.writeLengthDuty(val);
                break;
            case 0x063:
                ch1.writeEnvelope(val);
                break;
            case 0x064:
                ch1.writeFreqLo(val);
                break;
            case 0x065:
                ch1.writeFreqHiCtl(val);
                break;
            case 0x068:
                ch2.writeLengthDuty(val);
                break;
            case 0x069:
                ch2.writeEnvelope(val);
                break;
            case 0x06C:
                ch2.writeFreqLo(val);
                break;
            case 0x06D:
                ch2.writeFreqHiCtl(val);
                break;
            case 0x070:
                ch3.writeDACEnable(val);
                break;
            case 0x072:
                ch3.writeLength(val);
                break;
            case 0x073:
                ch3.writeVolume(val);
                break;
            case 0x074:
                ch3.writeFreqLo(val);
                break;
            case 0x075:
                ch3.writeFreqHiCtl(val);
                break;
            case 0x078:
                ch4.writeLength(val);
                break;
            case 0x079:
                ch4.writeEnvelope(val);
                break;
            case 0x07C:
                ch4.writePolynomial(val);
                break;
            case 0x07D:
                ch4.writeControl(val);
                break;
            default:
                break;
        }
    }

    public void updateWaveRAM(int bank, int offset, int val) {
        boardRegisters.transfer(-1);
        ch3.writeWaveRAM(bank, offset, val);
    }

    public int getChannelStatus() {
        boardRegisters.transfer(1);
        int s = 0;
        if (ch1.isEnabled()) s |= 1;
        if (ch2.isEnabled()) s |= 2;
        if (ch3.isEnabled()) s |= 4;
        if (ch4.isEnabled()) s |= 8;
        return s;
    }

    // FIX: synchronize masterEnable from soundcntX
    public void setMasterEnable(boolean enable) {
        boardRegisters.transfer(-1);
        this.masterEnable = enable;
    }

    public void writeAudio() {
        if (player == null || !masterEnable) {
            if (player != null) player.writeStereo(128, 128);
            return;
        }
        int psgVolIdx = soundcntH & 3;
        int psgScale = PSG_VOLUME[psgVolIdx];
        int rightVol = soundcntL & 7;
        int leftVol = (soundcntL >> 4) & 7;
        int c1 = ch1.getOutput();
        int c2 = ch2.getOutput();
        int c3 = ch3.getOutput();
        int c4 = ch4.getOutput();
        int psgL = 0, psgR = 0;
        if ((soundcntL & 0x0100) != 0) psgR += c1;
        if ((soundcntL & 0x0200) != 0) psgR += c2;
        if ((soundcntL & 0x0400) != 0) psgR += c3;
        if ((soundcntL & 0x0800) != 0) psgR += c4;
        if ((soundcntL & 0x1000) != 0) psgL += c1;
        if ((soundcntL & 0x2000) != 0) psgL += c2;
        if ((soundcntL & 0x4000) != 0) psgL += c3;
        if ((soundcntL & 0x8000) != 0) psgL += c4;
        // FIX: match reference - multiply by volume THEN by psgScale
        psgL = psgL * psgScale * (leftVol + 1);
        psgR = psgR * psgScale * (rightVol + 1);
        int fifoAShift = (soundcntH >> 2) & 1;
        int fifoBShift = (soundcntH >> 3) & 1;
        int fifoAL = 0, fifoAR = 0, fifoBL = 0, fifoBR = 0;
        if ((soundcntH & 0x0100) != 0) fifoAR += fifoLatch[0] >> fifoAShift;
        if ((soundcntH & 0x0200) != 0) fifoAL += fifoLatch[0] >> fifoAShift;
        if ((soundcntH & 0x1000) != 0) fifoBR += fifoLatch[1] >> fifoBShift;
        if ((soundcntH & 0x2000) != 0) fifoBL += fifoLatch[1] >> fifoBShift;
        int sampleL = (psgL / 56) + fifoAL + fifoBL + soundbias;
        int sampleR = (psgR / 56) + fifoAR + fifoBR + soundbias;
        sampleL = Math.max(0, Math.min(0x3FF, sampleL)) - 0x200;
        sampleR = Math.max(0, Math.min(0x3FF, sampleR)) - 0x200;
        int outL =
                Math.max(0, Math.min(255, (int) ((sampleL / 512.0) * 127 * MASTER_VOLUME + 128)));
        int outR =
                Math.max(0, Math.min(255, (int) ((sampleR / 512.0) * 127 * MASTER_VOLUME + 128)));
        player.writeStereo(outL, outR);
    }
}
