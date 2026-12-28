/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Serializes and restores emulated machine state for Game Boy/Game Boy Color.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gbc;

import java.io.*;

public class GBCSaveState {

    private static final int MAGIC = 0x47425353;
    private static final int VERSION = 2; // Version erhöht wegen SGB-State

    // === CPU State ===
    private int regA, regF, regB, regC, regD, regE, regH, regL;
    private int regSP, regPC;
    private boolean ime, halted, haltBug;
    private int pendingIME;
    private boolean doubleSpeedCPU;

    // === Memory State ===
    private byte[] wram, hram, oam, ioReg;
    private int wramBank, intFlag, intEnable;
    private int hdmaSrc, hdmaDst, hdmaLen;
    private boolean hdmaActive, speedSwitchPending, memDoubleSpeed, bootRomEnabled;

    // === PPU State ===
    private byte[] vramFlat;
    private int lcdc, stat, scy, scx, ly, lyc;
    private int bgp, obp0, obp1, wy, wx, vramBank;
    private byte[] bgPaletteData, objPaletteData;
    private int bgPI, objPI, lineCycles, ppuMode, windowLine;
    private boolean windowTriggered, cgbMode, sgbMode;
    private boolean statSignal, statSignalDelayed;
    private int frameCounter, paletteSet;

    // === SGB State ===
    private boolean hasSgb;
    private int[] sgbPalette; // 128
    private int[] sgbScpPalette; // 512*4
    private byte[] sgbAtf; // 20*18
    private byte[] sgbAtfList; // 45*20*18
    private byte[] sgbBorderChar; // 32*256
    private byte[] sgbBorderMap; // 2048
    private int sgbPacketState;
    private int sgbPacketBit;
    private int sgbPacketNBits;
    private int sgbPacketByte;
    private int sgbPacketNumber;
    private int sgbPacketTimeout;
    private byte[] sgbPacket; // 16*7
    private int sgbMultiplayer;
    private int sgbFourPlayers;
    private int sgbNextController;
    private int sgbReadingController;
    private int sgbMask;
    private int sgbCgbSupport;
    private boolean sgbBorderDirty;
    private boolean sgbBorderRendered;

    // === APU State ===
    private int[] apuReg;
    private boolean apuEnabled;
    private int vinLeft, vinRight, panLeft, panRight;
    private int frameSeqCycles, frameSeqStep;

    // Ch1
    private int ch1FreqLo, ch1FreqHi, ch1Frequency, ch1TimerLoad, ch1Timer;
    private int ch1Duty, ch1DutyPos;
    private int ch1EnvInitial, ch1EnvPeriod, ch1EnvTimer, ch1Volume;
    private boolean ch1EnvAdd, ch1DacEnabled, ch1Enabled;
    private int ch1LengthLoad, ch1LengthCounter;
    private boolean ch1LengthEnabled;
    private int ch1SweepPeriod, ch1SweepShift, ch1SweepTimer, ch1SweepFreq;
    private boolean ch1SweepNeg, ch1SweepEnabled, ch1SweepNegUsed;

    // Ch2
    private int ch2FreqLo, ch2FreqHi, ch2Frequency, ch2TimerLoad, ch2Timer;
    private int ch2Duty, ch2DutyPos;
    private int ch2EnvInitial, ch2EnvPeriod, ch2EnvTimer, ch2Volume;
    private boolean ch2EnvAdd, ch2DacEnabled, ch2Enabled;
    private int ch2LengthLoad, ch2LengthCounter;
    private boolean ch2LengthEnabled;

    // Ch3
    private byte[] waveRAM;
    private int ch3SampleIdx, ch3VolumeCode;
    private int ch3FreqLo, ch3FreqHi, ch3Frequency, ch3TimerLoad, ch3Timer;
    private int ch3LengthLoad, ch3LengthCounter, ch3OutputSample;
    private boolean ch3LengthEnabled, ch3DacEnabled, ch3Enabled;

    // Ch4
    private int ch4ClockShift, ch4DivisorCode, ch4Timer, ch4LFSR;
    private boolean ch4NarrowMode;
    private int ch4EnvInitial, ch4EnvPeriod, ch4EnvTimer, ch4Volume;
    private boolean ch4EnvAdd, ch4DacEnabled, ch4Enabled;
    private int ch4LengthLoad, ch4LengthCounter;
    private boolean ch4LengthEnabled;

    // === Timer State ===
    private int divCounter, tima, tma, tac, timaCycles, overflowDelay;
    private boolean timaOverflow;

    // === Joypad State ===
    private int dirState, btnState, joySelect;

    // === Cartridge MBC State ===
    private int romBank, ramBank, mbc3LatchClock, mbc5RomBankHi, mbcType;
    private boolean ramEnabled, mbc1Mode;
    private byte[] cartRAM;

    // === GBC top-level ===
    private boolean gbcDoubleSpeed;
    private int audioCount, ppuDivider, autoSaveFrameCounter;
    private long cpuCycles;

    // ========================================================================
    // Capture
    // ========================================================================

    public void capture(GBC gbc) {
        captureCPU(gbc);
        captureMemory(gbc);
        capturePPU(gbc);
        captureSGB(gbc);
        captureAPU(gbc);
        captureTimer(gbc);
        captureJoypad(gbc);
        captureCartridge(gbc);
        captureGBCState(gbc);
    }

    private void captureCPU(GBC gbc) {
        LR35902Accessor cpu = new LR35902Accessor(gbc.getProcessor());
        regA = cpu.getA();
        regF = cpu.getF();
        regB = cpu.getB();
        regC = cpu.getC();
        regD = cpu.getD();
        regE = cpu.getE();
        regH = cpu.getH();
        regL = cpu.getL();
        regSP = cpu.getSP();
        regPC = cpu.getPC();
        ime = cpu.isIME();
        halted = cpu.isHalted();
        haltBug = cpu.getHaltBug();
        pendingIME = cpu.getPendingIME();
        doubleSpeedCPU = cpu.isDoubleSpeed();
    }

    private void captureMemory(GBC gbc) {
        GBCMemory mem = (GBCMemory) gbc.getMemory();
        wram = copyArray(mem.getWRAM());
        hram = copyArray(mem.getHRAM());
        oam = copyArray(mem.getOAM());
        ioReg = copyArray(mem.ioReg);
        wramBank = mem.getWRAMBank();
        intFlag = mem.getIF();
        intEnable = mem.getIE();
        hdmaSrc = mem.hdmaSrc;
        hdmaDst = mem.hdmaDst;
        hdmaLen = mem.hdmaLen;
        hdmaActive = mem.hdmaActive;
        speedSwitchPending = mem.isSpeedSwitchPending();
        memDoubleSpeed = mem.isDoubleSpeed();
        bootRomEnabled = mem.isBootRomEnabled();
    }

    private void capturePPU(GBC gbc) {
        GBCPPU ppu = gbc.getPPU();
        vramFlat = ppu.getVRAMFlat();
        lcdc = ppu.getLCDC();
        stat = ppu.getSTAT();
        scy = ppu.getSCY();
        scx = ppu.getSCX();
        ly = ppu.getLY();
        lyc = ppu.getLYC();
        bgp = ppu.getBGP();
        obp0 = ppu.getOBP0();
        obp1 = ppu.getOBP1();
        wy = ppu.getWY();
        wx = ppu.getWX();
        vramBank = ppu.getVRAMBank();
        bgPaletteData = ppu.getBGPaletteData();
        objPaletteData = ppu.getOBPaletteData();
        bgPI = ppu.getBGPI();
        objPI = ppu.getOBPI();
        lineCycles = ppu.getModeClock();
        ppuMode = ppu.getMode();
        windowLine = ppu.getWindowLineCounter();
        windowTriggered = ppu.isWindowTriggered();
        cgbMode = ppu.isCGBMode();
        sgbMode = ppu.isSGBMode();
        statSignal = ppu.getStatSignal();
        statSignalDelayed = ppu.getStatSignalDelayed();
        frameCounter = ppu.getFrameCounter();
        paletteSet = ppu.getPaletteSet();
    }

    private void captureSGB(GBC gbc) {
        GBCSgb sgb = gbc.getSGB();
        hasSgb = (sgb != null);
        if (!hasSgb) return;

        // Paletten
        sgbPalette = copyIntArray(sgb.sgbPalette);
        sgbScpPalette = copyIntArray(sgb.scpPalette);

        // ATF
        sgbAtf = copyArray(sgb.atf);
        sgbAtfList = copyArray(sgb.atfList);

        // Border
        sgbBorderChar = copyArray(sgb.borderChar);
        sgbBorderMap = copyArray(sgb.borderMap);

        // Packet-State
        sgbPacketState = sgb.packetState;
        sgbPacketBit = sgb.packetBit;
        sgbPacketNBits = sgb.packetNBits;
        sgbPacketByte = sgb.packetByte;
        sgbPacketNumber = sgb.packetNumber;
        sgbPacketTimeout = sgb.packetTimeout;
        sgbPacket = copyArray(sgb.packet);

        // Multiplayer
        sgbMultiplayer = sgb.multiplayer;
        sgbFourPlayers = sgb.fourPlayers;
        sgbNextController = sgb.nextController;
        sgbReadingController = sgb.readingController;

        // Sonstiges
        sgbMask = sgb.sgbMask;
        sgbCgbSupport = sgb.cgbSupport;
        sgbBorderDirty = sgb.borderDirty;
        sgbBorderRendered = sgb.borderRendered;
    }

    private void captureAPU(GBC gbc) {
        GBCAPU apu = gbc.getAPU();
        apuReg = new int[apu.reg.length];
        System.arraycopy(apu.reg, 0, apuReg, 0, apu.reg.length);
        apuEnabled = apu.apuEnabled;
        vinLeft = apu.vinLeft;
        vinRight = apu.vinRight;
        panLeft = apu.panLeft;
        panRight = apu.panRight;
        frameSeqCycles = apu.frameSeqCycles;
        frameSeqStep = apu.frameSeqStep;

        GBSquareChannel c1 = apu.ch1;
        ch1FreqLo = c1.freqLo;
        ch1FreqHi = c1.freqHi;
        ch1Frequency = c1.frequency;
        ch1TimerLoad = c1.timerLoad;
        ch1Timer = c1.timer;
        ch1Duty = c1.duty;
        ch1DutyPos = c1.dutyPos;
        ch1EnvInitial = c1.envInitial;
        ch1EnvAdd = c1.envAdd;
        ch1EnvPeriod = c1.envPeriod;
        ch1EnvTimer = c1.envTimer;
        ch1Volume = c1.volume;
        ch1DacEnabled = c1.dacEnabled;
        ch1Enabled = c1.enabled;
        ch1LengthLoad = c1.lengthLoad;
        ch1LengthCounter = c1.lengthCounter;
        ch1LengthEnabled = c1.lengthEnabled;
        ch1SweepPeriod = c1.sweepPeriod;
        ch1SweepNeg = c1.sweepNeg;
        ch1SweepShift = c1.sweepShift;
        ch1SweepTimer = c1.sweepTimer;
        ch1SweepFreq = c1.sweepFreq;
        ch1SweepEnabled = c1.sweepEnabled;
        ch1SweepNegUsed = c1.sweepNegUsed;

        GBSquareChannel c2 = apu.ch2;
        ch2FreqLo = c2.freqLo;
        ch2FreqHi = c2.freqHi;
        ch2Frequency = c2.frequency;
        ch2TimerLoad = c2.timerLoad;
        ch2Timer = c2.timer;
        ch2Duty = c2.duty;
        ch2DutyPos = c2.dutyPos;
        ch2EnvInitial = c2.envInitial;
        ch2EnvAdd = c2.envAdd;
        ch2EnvPeriod = c2.envPeriod;
        ch2EnvTimer = c2.envTimer;
        ch2Volume = c2.volume;
        ch2DacEnabled = c2.dacEnabled;
        ch2Enabled = c2.enabled;
        ch2LengthLoad = c2.lengthLoad;
        ch2LengthCounter = c2.lengthCounter;
        ch2LengthEnabled = c2.lengthEnabled;

        GBWaveChannel c3 = apu.ch3;
        waveRAM = copyArray(c3.waveRAM);
        ch3SampleIdx = c3.sampleIdx;
        ch3VolumeCode = c3.volumeCode;
        ch3FreqLo = c3.freqLo;
        ch3FreqHi = c3.freqHi;
        ch3Frequency = c3.frequency;
        ch3TimerLoad = c3.timerLoad;
        ch3Timer = c3.timer;
        ch3LengthLoad = c3.lengthLoad;
        ch3LengthCounter = c3.lengthCounter;
        ch3LengthEnabled = c3.lengthEnabled;
        ch3DacEnabled = c3.dacEnabled;
        ch3Enabled = c3.enabled;
        ch3OutputSample = c3.outputSample;

        GBNoiseChannel c4 = apu.ch4;
        ch4ClockShift = c4.clockShift;
        ch4NarrowMode = c4.narrowMode;
        ch4DivisorCode = c4.divisorCode;
        ch4Timer = c4.timer;
        ch4LFSR = c4.lfsr;
        ch4EnvInitial = c4.envInitial;
        ch4EnvAdd = c4.envAdd;
        ch4EnvPeriod = c4.envPeriod;
        ch4EnvTimer = c4.envTimer;
        ch4Volume = c4.volume;
        ch4DacEnabled = c4.dacEnabled;
        ch4Enabled = c4.enabled;
        ch4LengthLoad = c4.lengthLoad;
        ch4LengthCounter = c4.lengthCounter;
        ch4LengthEnabled = c4.lengthEnabled;
    }

    private void captureTimer(GBC gbc) {
        GBCTimer t = gbc.getTimer();
        divCounter = t.divCounter;
        tima = t.tima;
        tma = t.tma;
        tac = t.tac;
        timaCycles = t.timaCycles;
        timaOverflow = t.timaOverflow;
        overflowDelay = t.overflowDelay;
    }

    private void captureJoypad(GBC gbc) {
        GBCJoypad jp = gbc.getJoypad();
        dirState = jp.dirState;
        btnState = jp.btnState;
        joySelect = jp.select;
    }

    private void captureCartridge(GBC gbc) {
        GBCCartridge cart = gbc.getCartridge();
        if (cart != null) {
            romBank = cart.romBank;
            ramBank = cart.ramBank;
            ramEnabled = cart.ramEnabled;
            mbc1Mode = cart.mbc1Mode;
            mbc3LatchClock = cart.mbc3LatchClock;
            mbc5RomBankHi = cart.mbc5RomBankHi;
            mbcType = cart.mbcType;
            cartRAM = (cart.ram != null) ? copyArray(cart.ram) : null;
        }
    }

    private void captureGBCState(GBC gbc) {
        gbcDoubleSpeed = gbc.isDoubleSpeed();
        audioCount = gbc.audioCount;
        cpuCycles = gbc.cpuCycles;
        ppuDivider = gbc.ppuDivider;
        autoSaveFrameCounter = gbc.autoSaveFrameCounter;
    }

    // ========================================================================
    // Restore
    // ========================================================================

    public void restore(GBC gbc) {
        restoreCartridge(gbc);
        restoreMemory(gbc);
        restorePPU(gbc);
        restoreSGB(gbc);
        restoreAPU(gbc);
        restoreTimer(gbc);
        restoreJoypad(gbc);
        restoreGBCState(gbc);
        restoreCPU(gbc);
    }

    private void restoreCPU(GBC gbc) {
        LR35902Accessor cpu = new LR35902Accessor(gbc.getProcessor());
        cpu.setA(regA);
        cpu.setF(regF);
        cpu.setB(regB);
        cpu.setC(regC);
        cpu.setD(regD);
        cpu.setE(regE);
        cpu.setH(regH);
        cpu.setL(regL);
        cpu.setSP(regSP);
        cpu.setPC(regPC);
        cpu.setIME(ime);
        cpu.setHalted(halted);
        cpu.setHaltBug(haltBug);
        cpu.setPendingIME(pendingIME);
        cpu.setDoubleSpeed(doubleSpeedCPU);
        cpu.setClock(doubleSpeedCPU ? GBC.CPU_CLOCK_DOUBLE : GBC.CPU_CLOCK_NORMAL);
    }

    private void restoreMemory(GBC gbc) {
        GBCMemory mem = (GBCMemory) gbc.getMemory();
        copyInto(wram, mem.wram);
        copyInto(hram, mem.hram);
        copyInto(oam, mem.oam);
        copyInto(ioReg, mem.ioReg);
        mem.wramBank = wramBank;
        mem.intFlag = intFlag;
        mem.intEnable = intEnable;
        mem.hdmaSrc = hdmaSrc;
        mem.hdmaDst = hdmaDst;
        mem.hdmaLen = hdmaLen;
        mem.hdmaActive = hdmaActive;
        mem.speedSwitchPending = speedSwitchPending;
        mem.doubleSpeed = memDoubleSpeed;
        mem.bootRomEnabled = bootRomEnabled;
    }

    private void restorePPU(GBC gbc) {
        GBCPPU ppu = gbc.getPPU();
        ppu.setVRAMFlat(vramFlat);
        ppu.lcdc = lcdc;
        ppu.stat = stat & 0x7F;
        ppu.scy = scy;
        ppu.scx = scx;
        ppu.setLY(ly);
        ppu.lyc = lyc;
        ppu.bgp = bgp;
        ppu.obp0 = obp0;
        ppu.obp1 = obp1;
        ppu.wy = wy;
        ppu.wx = wx;
        ppu.setVRAMBank(vramBank);
        ppu.setBGPaletteData(bgPaletteData);
        ppu.setOBPaletteData(objPaletteData);
        ppu.bgPI = bgPI;
        ppu.objPI = objPI;
        ppu.setModeClock(lineCycles);
        ppu.setModeRaw(ppuMode);
        ppu.setWindowLineCounter(windowLine);
        ppu.setWindowTriggered(windowTriggered);
        ppu.setCGBMode(cgbMode);
        // SGB-Modus wird über restoreSGB() gesetzt
        ppu.setStatSignal(statSignal);
        ppu.setStatSignalDelayed(statSignalDelayed);
        ppu.frameCounter = frameCounter;
        ppu.setPaletteSet(paletteSet);
    }

    private void restoreSGB(GBC gbc) {
        if (!hasSgb) {
            // Kein SGB-State: SGB deaktivieren
            gbc.getPPU().setSGBMode(false, null);
            gbc.getJoypad().setSGB(null);
            return;
        }

        // SGB-Instanz holen oder neu erstellen
        GBCSgb sgb = gbc.getSGB();
        if (sgb == null) {
            sgb = new GBCSgb(gbc, (GBCMemory) gbc.getMemory(), gbc.getPPU());
            // sgb in gbc setzen - über reflection oder direkt
            gbc.sgb = sgb;
        }

        // Paletten wiederherstellen
        if (sgbPalette != null) copyIntInto(sgbPalette, sgb.sgbPalette);
        if (sgbScpPalette != null) copyIntInto(sgbScpPalette, sgb.scpPalette);

        // ATF
        if (sgbAtf != null) copyInto(sgbAtf, sgb.atf);
        if (sgbAtfList != null) copyInto(sgbAtfList, sgb.atfList);

        // Border
        if (sgbBorderChar != null) copyInto(sgbBorderChar, sgb.borderChar);
        if (sgbBorderMap != null) copyInto(sgbBorderMap, sgb.borderMap);

        // Packet-State
        sgb.packetState = sgbPacketState;
        sgb.packetBit = sgbPacketBit;
        sgb.packetNBits = sgbPacketNBits;
        sgb.packetByte = sgbPacketByte;
        sgb.packetNumber = sgbPacketNumber;
        sgb.packetTimeout = sgbPacketTimeout;
        if (sgbPacket != null) copyInto(sgbPacket, sgb.packet);

        // Multiplayer
        sgb.multiplayer = sgbMultiplayer;
        sgb.fourPlayers = sgbFourPlayers;
        sgb.nextController = sgbNextController;
        sgb.readingController = sgbReadingController;

        // Sonstiges
        sgb.sgbMask = sgbMask;
        sgb.cgbSupport = sgbCgbSupport;
        sgb.borderDirty = sgbBorderDirty;
        sgb.borderRendered = sgbBorderRendered;

        // SGB in PPU und Joypad einklinken
        gbc.getPPU().setSGBMode(true, sgb);
        gbc.getJoypad().setSGB(sgb);
    }

    private void restoreAPU(GBC gbc) {
        GBCAPU apu = gbc.getAPU();
        if (apuReg != null)
            System.arraycopy(apuReg, 0, apu.reg, 0, Math.min(apuReg.length, apu.reg.length));
        apu.apuEnabled = apuEnabled;
        apu.vinLeft = vinLeft;
        apu.vinRight = vinRight;
        apu.panLeft = panLeft;
        apu.panRight = panRight;
        apu.frameSeqCycles = frameSeqCycles;
        apu.frameSeqStep = frameSeqStep;

        GBSquareChannel c1 = apu.ch1;
        c1.freqLo = ch1FreqLo;
        c1.freqHi = ch1FreqHi;
        c1.frequency = ch1Frequency;
        c1.timerLoad = ch1TimerLoad;
        c1.timer = ch1Timer;
        c1.duty = ch1Duty;
        c1.dutyPos = ch1DutyPos;
        c1.envInitial = ch1EnvInitial;
        c1.envAdd = ch1EnvAdd;
        c1.envPeriod = ch1EnvPeriod;
        c1.envTimer = ch1EnvTimer;
        c1.volume = ch1Volume;
        c1.dacEnabled = ch1DacEnabled;
        c1.enabled = ch1Enabled;
        c1.lengthLoad = ch1LengthLoad;
        c1.lengthCounter = ch1LengthCounter;
        c1.lengthEnabled = ch1LengthEnabled;
        c1.sweepPeriod = ch1SweepPeriod;
        c1.sweepNeg = ch1SweepNeg;
        c1.sweepShift = ch1SweepShift;
        c1.sweepTimer = ch1SweepTimer;
        c1.sweepFreq = ch1SweepFreq;
        c1.sweepEnabled = ch1SweepEnabled;
        c1.sweepNegUsed = ch1SweepNegUsed;

        GBSquareChannel c2 = apu.ch2;
        c2.freqLo = ch2FreqLo;
        c2.freqHi = ch2FreqHi;
        c2.frequency = ch2Frequency;
        c2.timerLoad = ch2TimerLoad;
        c2.timer = ch2Timer;
        c2.duty = ch2Duty;
        c2.dutyPos = ch2DutyPos;
        c2.envInitial = ch2EnvInitial;
        c2.envAdd = ch2EnvAdd;
        c2.envPeriod = ch2EnvPeriod;
        c2.envTimer = ch2EnvTimer;
        c2.volume = ch2Volume;
        c2.dacEnabled = ch2DacEnabled;
        c2.enabled = ch2Enabled;
        c2.lengthLoad = ch2LengthLoad;
        c2.lengthCounter = ch2LengthCounter;
        c2.lengthEnabled = ch2LengthEnabled;

        GBWaveChannel c3 = apu.ch3;
        if (waveRAM != null) copyInto(waveRAM, c3.waveRAM);
        c3.sampleIdx = ch3SampleIdx;
        c3.volumeCode = ch3VolumeCode;
        c3.freqLo = ch3FreqLo;
        c3.freqHi = ch3FreqHi;
        c3.frequency = ch3Frequency;
        c3.timerLoad = ch3TimerLoad;
        c3.timer = ch3Timer;
        c3.lengthLoad = ch3LengthLoad;
        c3.lengthCounter = ch3LengthCounter;
        c3.lengthEnabled = ch3LengthEnabled;
        c3.dacEnabled = ch3DacEnabled;
        c3.enabled = ch3Enabled;
        c3.outputSample = ch3OutputSample;

        GBNoiseChannel c4 = apu.ch4;
        c4.clockShift = ch4ClockShift;
        c4.narrowMode = ch4NarrowMode;
        c4.divisorCode = ch4DivisorCode;
        c4.timer = ch4Timer;
        c4.lfsr = ch4LFSR;
        c4.envInitial = ch4EnvInitial;
        c4.envAdd = ch4EnvAdd;
        c4.envPeriod = ch4EnvPeriod;
        c4.envTimer = ch4EnvTimer;
        c4.volume = ch4Volume;
        c4.dacEnabled = ch4DacEnabled;
        c4.enabled = ch4Enabled;
        c4.lengthLoad = ch4LengthLoad;
        c4.lengthCounter = ch4LengthCounter;
        c4.lengthEnabled = ch4LengthEnabled;
    }

    private void restoreTimer(GBC gbc) {
        GBCTimer t = gbc.getTimer();
        t.divCounter = divCounter;
        t.tima = tima;
        t.tma = tma;
        t.tac = tac;
        t.timaCycles = timaCycles;
        t.timaOverflow = timaOverflow;
        t.overflowDelay = overflowDelay;
    }

    private void restoreJoypad(GBC gbc) {
        GBCJoypad jp = gbc.getJoypad();
        jp.dirState = dirState;
        jp.btnState = btnState;
        jp.select = joySelect;
    }

    private void restoreCartridge(GBC gbc) {
        GBCCartridge cart = gbc.getCartridge();
        if (cart != null) {
            cart.romBank = romBank;
            cart.ramBank = ramBank;
            cart.ramEnabled = ramEnabled;
            cart.mbc1Mode = mbc1Mode;
            cart.mbc3LatchClock = mbc3LatchClock;
            cart.mbc5RomBankHi = mbc5RomBankHi;
            if (cartRAM != null && cart.ram != null) copyInto(cartRAM, cart.ram);
        }
    }

    private void restoreGBCState(GBC gbc) {
        gbc.doubleSpeed = gbcDoubleSpeed;
        gbc.audioCount = audioCount;
        gbc.cpuCycles = cpuCycles;
        gbc.ppuDivider = ppuDivider;
        gbc.autoSaveFrameCounter = autoSaveFrameCounter;
        gbc.cgbMode = cgbMode;
        gbc.recalcAudioAdd(GBC.CPU_CLOCK_NORMAL);
    }

    // ========================================================================
    // Serialization
    // ========================================================================

    public void saveToFile(String path) throws IOException {
        File file = new File(path);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();

        DataOutputStream dos =
                new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file)));
        try {
            dos.writeInt(MAGIC);
            dos.writeInt(VERSION);

            // CPU
            dos.writeInt(regA);
            dos.writeInt(regF);
            dos.writeInt(regB);
            dos.writeInt(regC);
            dos.writeInt(regD);
            dos.writeInt(regE);
            dos.writeInt(regH);
            dos.writeInt(regL);
            dos.writeInt(regSP);
            dos.writeInt(regPC);
            dos.writeBoolean(ime);
            dos.writeBoolean(halted);
            dos.writeBoolean(haltBug);
            dos.writeInt(pendingIME);
            dos.writeBoolean(doubleSpeedCPU);

            // Memory
            writeByteArray(dos, wram);
            writeByteArray(dos, hram);
            writeByteArray(dos, oam);
            writeByteArray(dos, ioReg);
            dos.writeInt(wramBank);
            dos.writeInt(intFlag);
            dos.writeInt(intEnable);
            dos.writeInt(hdmaSrc);
            dos.writeInt(hdmaDst);
            dos.writeInt(hdmaLen);
            dos.writeBoolean(hdmaActive);
            dos.writeBoolean(speedSwitchPending);
            dos.writeBoolean(memDoubleSpeed);
            dos.writeBoolean(bootRomEnabled);

            // PPU
            writeByteArray(dos, vramFlat);
            dos.writeInt(lcdc);
            dos.writeInt(stat);
            dos.writeInt(scy);
            dos.writeInt(scx);
            dos.writeInt(ly);
            dos.writeInt(lyc);
            dos.writeInt(bgp);
            dos.writeInt(obp0);
            dos.writeInt(obp1);
            dos.writeInt(wy);
            dos.writeInt(wx);
            dos.writeInt(vramBank);
            writeByteArray(dos, bgPaletteData);
            writeByteArray(dos, objPaletteData);
            dos.writeInt(bgPI);
            dos.writeInt(objPI);
            dos.writeInt(lineCycles);
            dos.writeInt(ppuMode);
            dos.writeInt(windowLine);
            dos.writeBoolean(windowTriggered);
            dos.writeBoolean(cgbMode);
            dos.writeBoolean(sgbMode);
            dos.writeBoolean(statSignal);
            dos.writeBoolean(statSignalDelayed);
            dos.writeInt(frameCounter);
            dos.writeInt(paletteSet);

            // SGB
            dos.writeBoolean(hasSgb);
            if (hasSgb) {
                writeIntArray(dos, sgbPalette);
                writeIntArray(dos, sgbScpPalette);
                writeByteArray(dos, sgbAtf);
                writeByteArray(dos, sgbAtfList);
                writeByteArray(dos, sgbBorderChar);
                writeByteArray(dos, sgbBorderMap);
                dos.writeInt(sgbPacketState);
                dos.writeInt(sgbPacketBit);
                dos.writeInt(sgbPacketNBits);
                dos.writeInt(sgbPacketByte);
                dos.writeInt(sgbPacketNumber);
                dos.writeInt(sgbPacketTimeout);
                writeByteArray(dos, sgbPacket);
                dos.writeInt(sgbMultiplayer);
                dos.writeInt(sgbFourPlayers);
                dos.writeInt(sgbNextController);
                dos.writeInt(sgbReadingController);
                dos.writeInt(sgbMask);
                dos.writeInt(sgbCgbSupport);
                dos.writeBoolean(sgbBorderDirty);
                dos.writeBoolean(sgbBorderRendered);
            }

            // APU
            writeIntArray(dos, apuReg);
            dos.writeBoolean(apuEnabled);
            dos.writeInt(vinLeft);
            dos.writeInt(vinRight);
            dos.writeInt(panLeft);
            dos.writeInt(panRight);
            dos.writeInt(frameSeqCycles);
            dos.writeInt(frameSeqStep);

            // Ch1
            dos.writeInt(ch1FreqLo);
            dos.writeInt(ch1FreqHi);
            dos.writeInt(ch1Frequency);
            dos.writeInt(ch1TimerLoad);
            dos.writeInt(ch1Timer);
            dos.writeInt(ch1Duty);
            dos.writeInt(ch1DutyPos);
            dos.writeInt(ch1EnvInitial);
            dos.writeBoolean(ch1EnvAdd);
            dos.writeInt(ch1EnvPeriod);
            dos.writeInt(ch1EnvTimer);
            dos.writeInt(ch1Volume);
            dos.writeBoolean(ch1DacEnabled);
            dos.writeBoolean(ch1Enabled);
            dos.writeInt(ch1LengthLoad);
            dos.writeInt(ch1LengthCounter);
            dos.writeBoolean(ch1LengthEnabled);
            dos.writeInt(ch1SweepPeriod);
            dos.writeBoolean(ch1SweepNeg);
            dos.writeInt(ch1SweepShift);
            dos.writeInt(ch1SweepTimer);
            dos.writeInt(ch1SweepFreq);
            dos.writeBoolean(ch1SweepEnabled);
            dos.writeBoolean(ch1SweepNegUsed);

            // Ch2
            dos.writeInt(ch2FreqLo);
            dos.writeInt(ch2FreqHi);
            dos.writeInt(ch2Frequency);
            dos.writeInt(ch2TimerLoad);
            dos.writeInt(ch2Timer);
            dos.writeInt(ch2Duty);
            dos.writeInt(ch2DutyPos);
            dos.writeInt(ch2EnvInitial);
            dos.writeBoolean(ch2EnvAdd);
            dos.writeInt(ch2EnvPeriod);
            dos.writeInt(ch2EnvTimer);
            dos.writeInt(ch2Volume);
            dos.writeBoolean(ch2DacEnabled);
            dos.writeBoolean(ch2Enabled);
            dos.writeInt(ch2LengthLoad);
            dos.writeInt(ch2LengthCounter);
            dos.writeBoolean(ch2LengthEnabled);

            // Ch3
            writeByteArray(dos, waveRAM);
            dos.writeInt(ch3SampleIdx);
            dos.writeInt(ch3VolumeCode);
            dos.writeInt(ch3FreqLo);
            dos.writeInt(ch3FreqHi);
            dos.writeInt(ch3Frequency);
            dos.writeInt(ch3TimerLoad);
            dos.writeInt(ch3Timer);
            dos.writeInt(ch3LengthLoad);
            dos.writeInt(ch3LengthCounter);
            dos.writeBoolean(ch3LengthEnabled);
            dos.writeBoolean(ch3DacEnabled);
            dos.writeBoolean(ch3Enabled);
            dos.writeInt(ch3OutputSample);

            // Ch4
            dos.writeInt(ch4ClockShift);
            dos.writeBoolean(ch4NarrowMode);
            dos.writeInt(ch4DivisorCode);
            dos.writeInt(ch4Timer);
            dos.writeInt(ch4LFSR);
            dos.writeInt(ch4EnvInitial);
            dos.writeBoolean(ch4EnvAdd);
            dos.writeInt(ch4EnvPeriod);
            dos.writeInt(ch4EnvTimer);
            dos.writeInt(ch4Volume);
            dos.writeBoolean(ch4DacEnabled);
            dos.writeBoolean(ch4Enabled);
            dos.writeInt(ch4LengthLoad);
            dos.writeInt(ch4LengthCounter);
            dos.writeBoolean(ch4LengthEnabled);

            // Timer
            dos.writeInt(divCounter);
            dos.writeInt(tima);
            dos.writeInt(tma);
            dos.writeInt(tac);
            dos.writeInt(timaCycles);
            dos.writeBoolean(timaOverflow);
            dos.writeInt(overflowDelay);

            // Joypad
            dos.writeInt(dirState);
            dos.writeInt(btnState);
            dos.writeInt(joySelect);

            // Cartridge
            dos.writeInt(romBank);
            dos.writeInt(ramBank);
            dos.writeBoolean(ramEnabled);
            dos.writeBoolean(mbc1Mode);
            dos.writeInt(mbc3LatchClock);
            dos.writeInt(mbc5RomBankHi);
            dos.writeInt(mbcType);
            writeByteArray(dos, cartRAM);

            // GBC top-level
            dos.writeBoolean(gbcDoubleSpeed);
            dos.writeInt(audioCount);
            dos.writeLong(cpuCycles);
            dos.writeInt(ppuDivider);
            dos.writeInt(autoSaveFrameCounter);

            dos.flush();
        } finally {
            dos.close();
        }
    }

    public static GBCSaveState loadFromFile(String path) throws IOException {
        File file = new File(path);
        if (!file.exists()) throw new FileNotFoundException("Save state not found: " + path);

        DataInputStream dis =
                new DataInputStream(new BufferedInputStream(new FileInputStream(file)));
        try {
            GBCSaveState ss = new GBCSaveState();

            int magic = dis.readInt();
            if (magic != MAGIC) throw new IOException("Invalid save state file (bad magic)");
            int version = dis.readInt();
            if (version != VERSION)
                throw new IOException("Unsupported save state version: " + version);

            // CPU
            ss.regA = dis.readInt();
            ss.regF = dis.readInt();
            ss.regB = dis.readInt();
            ss.regC = dis.readInt();
            ss.regD = dis.readInt();
            ss.regE = dis.readInt();
            ss.regH = dis.readInt();
            ss.regL = dis.readInt();
            ss.regSP = dis.readInt();
            ss.regPC = dis.readInt();
            ss.ime = dis.readBoolean();
            ss.halted = dis.readBoolean();
            ss.haltBug = dis.readBoolean();
            ss.pendingIME = dis.readInt();
            ss.doubleSpeedCPU = dis.readBoolean();

            // Memory
            ss.wram = readByteArray(dis);
            ss.hram = readByteArray(dis);
            ss.oam = readByteArray(dis);
            ss.ioReg = readByteArray(dis);
            ss.wramBank = dis.readInt();
            ss.intFlag = dis.readInt();
            ss.intEnable = dis.readInt();
            ss.hdmaSrc = dis.readInt();
            ss.hdmaDst = dis.readInt();
            ss.hdmaLen = dis.readInt();
            ss.hdmaActive = dis.readBoolean();
            ss.speedSwitchPending = dis.readBoolean();
            ss.memDoubleSpeed = dis.readBoolean();
            ss.bootRomEnabled = dis.readBoolean();

            // PPU
            ss.vramFlat = readByteArray(dis);
            ss.lcdc = dis.readInt();
            ss.stat = dis.readInt();
            ss.scy = dis.readInt();
            ss.scx = dis.readInt();
            ss.ly = dis.readInt();
            ss.lyc = dis.readInt();
            ss.bgp = dis.readInt();
            ss.obp0 = dis.readInt();
            ss.obp1 = dis.readInt();
            ss.wy = dis.readInt();
            ss.wx = dis.readInt();
            ss.vramBank = dis.readInt();
            ss.bgPaletteData = readByteArray(dis);
            ss.objPaletteData = readByteArray(dis);
            ss.bgPI = dis.readInt();
            ss.objPI = dis.readInt();
            ss.lineCycles = dis.readInt();
            ss.ppuMode = dis.readInt();
            ss.windowLine = dis.readInt();
            ss.windowTriggered = dis.readBoolean();
            ss.cgbMode = dis.readBoolean();
            ss.sgbMode = dis.readBoolean();
            ss.statSignal = dis.readBoolean();
            ss.statSignalDelayed = dis.readBoolean();
            ss.frameCounter = dis.readInt();
            ss.paletteSet = dis.readInt();

            // SGB
            ss.hasSgb = dis.readBoolean();
            if (ss.hasSgb) {
                ss.sgbPalette = readIntArray(dis);
                ss.sgbScpPalette = readIntArray(dis);
                ss.sgbAtf = readByteArray(dis);
                ss.sgbAtfList = readByteArray(dis);
                ss.sgbBorderChar = readByteArray(dis);
                ss.sgbBorderMap = readByteArray(dis);
                ss.sgbPacketState = dis.readInt();
                ss.sgbPacketBit = dis.readInt();
                ss.sgbPacketNBits = dis.readInt();
                ss.sgbPacketByte = dis.readInt();
                ss.sgbPacketNumber = dis.readInt();
                ss.sgbPacketTimeout = dis.readInt();
                ss.sgbPacket = readByteArray(dis);
                ss.sgbMultiplayer = dis.readInt();
                ss.sgbFourPlayers = dis.readInt();
                ss.sgbNextController = dis.readInt();
                ss.sgbReadingController = dis.readInt();
                ss.sgbMask = dis.readInt();
                ss.sgbCgbSupport = dis.readInt();
                ss.sgbBorderDirty = dis.readBoolean();
                ss.sgbBorderRendered = dis.readBoolean();
            }

            // APU
            ss.apuReg = readIntArray(dis);
            ss.apuEnabled = dis.readBoolean();
            ss.vinLeft = dis.readInt();
            ss.vinRight = dis.readInt();
            ss.panLeft = dis.readInt();
            ss.panRight = dis.readInt();
            ss.frameSeqCycles = dis.readInt();
            ss.frameSeqStep = dis.readInt();

            // Ch1
            ss.ch1FreqLo = dis.readInt();
            ss.ch1FreqHi = dis.readInt();
            ss.ch1Frequency = dis.readInt();
            ss.ch1TimerLoad = dis.readInt();
            ss.ch1Timer = dis.readInt();
            ss.ch1Duty = dis.readInt();
            ss.ch1DutyPos = dis.readInt();
            ss.ch1EnvInitial = dis.readInt();
            ss.ch1EnvAdd = dis.readBoolean();
            ss.ch1EnvPeriod = dis.readInt();
            ss.ch1EnvTimer = dis.readInt();
            ss.ch1Volume = dis.readInt();
            ss.ch1DacEnabled = dis.readBoolean();
            ss.ch1Enabled = dis.readBoolean();
            ss.ch1LengthLoad = dis.readInt();
            ss.ch1LengthCounter = dis.readInt();
            ss.ch1LengthEnabled = dis.readBoolean();
            ss.ch1SweepPeriod = dis.readInt();
            ss.ch1SweepNeg = dis.readBoolean();
            ss.ch1SweepShift = dis.readInt();
            ss.ch1SweepTimer = dis.readInt();
            ss.ch1SweepFreq = dis.readInt();
            ss.ch1SweepEnabled = dis.readBoolean();
            ss.ch1SweepNegUsed = dis.readBoolean();

            // Ch2
            ss.ch2FreqLo = dis.readInt();
            ss.ch2FreqHi = dis.readInt();
            ss.ch2Frequency = dis.readInt();
            ss.ch2TimerLoad = dis.readInt();
            ss.ch2Timer = dis.readInt();
            ss.ch2Duty = dis.readInt();
            ss.ch2DutyPos = dis.readInt();
            ss.ch2EnvInitial = dis.readInt();
            ss.ch2EnvAdd = dis.readBoolean();
            ss.ch2EnvPeriod = dis.readInt();
            ss.ch2EnvTimer = dis.readInt();
            ss.ch2Volume = dis.readInt();
            ss.ch2DacEnabled = dis.readBoolean();
            ss.ch2Enabled = dis.readBoolean();
            ss.ch2LengthLoad = dis.readInt();
            ss.ch2LengthCounter = dis.readInt();
            ss.ch2LengthEnabled = dis.readBoolean();

            // Ch3
            ss.waveRAM = readByteArray(dis);
            ss.ch3SampleIdx = dis.readInt();
            ss.ch3VolumeCode = dis.readInt();
            ss.ch3FreqLo = dis.readInt();
            ss.ch3FreqHi = dis.readInt();
            ss.ch3Frequency = dis.readInt();
            ss.ch3TimerLoad = dis.readInt();
            ss.ch3Timer = dis.readInt();
            ss.ch3LengthLoad = dis.readInt();
            ss.ch3LengthCounter = dis.readInt();
            ss.ch3LengthEnabled = dis.readBoolean();
            ss.ch3DacEnabled = dis.readBoolean();
            ss.ch3Enabled = dis.readBoolean();
            ss.ch3OutputSample = dis.readInt();

            // Ch4
            ss.ch4ClockShift = dis.readInt();
            ss.ch4NarrowMode = dis.readBoolean();
            ss.ch4DivisorCode = dis.readInt();
            ss.ch4Timer = dis.readInt();
            ss.ch4LFSR = dis.readInt();
            ss.ch4EnvInitial = dis.readInt();
            ss.ch4EnvAdd = dis.readBoolean();
            ss.ch4EnvPeriod = dis.readInt();
            ss.ch4EnvTimer = dis.readInt();
            ss.ch4Volume = dis.readInt();
            ss.ch4DacEnabled = dis.readBoolean();
            ss.ch4Enabled = dis.readBoolean();
            ss.ch4LengthLoad = dis.readInt();
            ss.ch4LengthCounter = dis.readInt();
            ss.ch4LengthEnabled = dis.readBoolean();

            // Timer
            ss.divCounter = dis.readInt();
            ss.tima = dis.readInt();
            ss.tma = dis.readInt();
            ss.tac = dis.readInt();
            ss.timaCycles = dis.readInt();
            ss.timaOverflow = dis.readBoolean();
            ss.overflowDelay = dis.readInt();

            // Joypad
            ss.dirState = dis.readInt();
            ss.btnState = dis.readInt();
            ss.joySelect = dis.readInt();

            // Cartridge
            ss.romBank = dis.readInt();
            ss.ramBank = dis.readInt();
            ss.ramEnabled = dis.readBoolean();
            ss.mbc1Mode = dis.readBoolean();
            ss.mbc3LatchClock = dis.readInt();
            ss.mbc5RomBankHi = dis.readInt();
            ss.mbcType = dis.readInt();
            ss.cartRAM = readByteArray(dis);

            // GBC top-level
            ss.gbcDoubleSpeed = dis.readBoolean();
            ss.audioCount = dis.readInt();
            ss.cpuCycles = dis.readLong();
            ss.ppuDivider = dis.readInt();
            ss.autoSaveFrameCounter = dis.readInt();

            return ss;
        } finally {
            dis.close();
        }
    }

    // ========================================================================
    // Utility
    // ========================================================================

    private static byte[] copyArray(byte[] src) {
        if (src == null) return null;
        byte[] dst = new byte[src.length];
        System.arraycopy(src, 0, dst, 0, src.length);
        return dst;
    }

    private static int[] copyIntArray(int[] src) {
        if (src == null) return null;
        int[] dst = new int[src.length];
        System.arraycopy(src, 0, dst, 0, src.length);
        return dst;
    }

    private static void copyInto(byte[] src, byte[] dst) {
        if (src != null && dst != null)
            System.arraycopy(src, 0, dst, 0, Math.min(src.length, dst.length));
    }

    private static void copyIntInto(int[] src, int[] dst) {
        if (src != null && dst != null)
            System.arraycopy(src, 0, dst, 0, Math.min(src.length, dst.length));
    }

    private static void writeByteArray(DataOutputStream dos, byte[] arr) throws IOException {
        if (arr == null) {
            dos.writeInt(-1);
            return;
        }
        dos.writeInt(arr.length);
        dos.write(arr);
    }

    private static byte[] readByteArray(DataInputStream dis) throws IOException {
        int len = dis.readInt();
        if (len < 0) return null;
        byte[] arr = new byte[len];
        dis.readFully(arr);
        return arr;
    }

    private static void writeIntArray(DataOutputStream dos, int[] arr) throws IOException {
        if (arr == null) {
            dos.writeInt(-1);
            return;
        }
        dos.writeInt(arr.length);
        for (int v : arr) dos.writeInt(v);
    }

    private static int[] readIntArray(DataInputStream dis) throws IOException {
        int len = dis.readInt();
        if (len < 0) return null;
        int[] arr = new int[len];
        for (int i = 0; i < len; i++) arr[i] = dis.readInt();
        return arr;
    }
}
