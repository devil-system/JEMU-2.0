/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the POKEY hardware component for Atari XL/XE.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.axl;

import jemu.core.device.Device;
import jemu.core.device.sound.*;
import jemu.core.device.storage.floppy.Drive;

public class POKEY extends Device implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public static final int IO_AUDF1 = 0xD200;
    public static final int IO_AUDC1 = 0xD201;
    public static final int IO_AUDF2 = 0xD202;
    public static final int IO_AUDC2 = 0xD203;
    public static final int IO_AUDF3 = 0xD204;
    public static final int IO_AUDC3 = 0xD205;
    public static final int IO_AUDF4 = 0xD206;
    public static final int IO_AUDC4 = 0xD207;
    public static final int IO_AUDCTL = 0xD208;
    public static final int IO_STIMER = 0xD209;
    public static final int IO_SKREST = 0xD20A;
    public static final int IO_POTGO = 0xD20B;
    public static final int IO_SEROUT = 0xD20D;
    public static final int IO_IRQEN = 0xD20E;
    public static final int IO_SKCTL = 0xD20F;

    public static final int IO_KBCODE = 0xD209;
    public static final int IO_RANDOM = 0xD20A;
    public static final int IO_SERIN = 0xD20D;
    public static final int IO_IRQST = 0xD20E;
    public static final int IO_SKSTAT = 0xD20F;

    protected Atari800XL atari;
    protected SIOHandler sio;

    Drive[] drive = new Drive[1];

    public Drive[] getDrive() {
        return drive;
    }

    protected long[] timerCycle = new long[4];
    protected static final long TIMER_NEVER = Long.MAX_VALUE;

    protected int[] counter = new int[4];
    protected int[] output = new int[4];
    protected int[] audioDivBase = new int[] {28, 28, 28, 28};
    protected int[] audioAcc = new int[4];

    protected int lfsr17 = 0x1FFFF;
    protected int lfsr9 = 0x01FF;
    protected int lfsr5 = 0x00;
    protected int lfsr4 = 0x00;
    protected int hp1_latch = 0;
    protected int hp2_latch = 0;

    // FIX: Interne Variablen für Write-Only Register, damit sie nicht das RAM überschreiben
    protected int audctl = 0x00;
    protected int skctl = 0x00;
    protected int irqen = 0x00;

    public POKEY(Atari800XL atari) {
        super("POKEY");
        this.atari = atari;
        sio = new SIOHandler(atari);
        drive[0] = sio;
    }

    public int getIrqen() {
        return irqen;
    }

    @Override
    public void reset() {
        for (int i = 0; i < 4; i++) {
            counter[i] = 1;
            output[i] = 0;
            timerCycle[i] = TIMER_NEVER;
            audioDivBase[i] = 28;
            audioAcc[i] = 0;
        }
        resetLFSR();
        sio.reset();

        audctl = 0x00;
        skctl = 0x00;
        irqen = 0x00;

        byte[] ram = atari.getAtariMemory().getRam();
        ram[IO_SKSTAT] = (byte) 0xFF;
        ram[IO_IRQST] = (byte) 0xFF;
    }

    protected void resetLFSR() {
        lfsr17 = 0x1FFFF;
        lfsr9 = 0x01FF;
        lfsr5 = 0x00;
        lfsr4 = 0x00;
        hp1_latch = 0;
        hp2_latch = 0;
        for (int i = 0; i < 4; i++) audioAcc[i] = 0;
    }

    public void tickTimers(long cycle) {
        byte[] ram = atari.getAtariMemory().getRam();

        if (timerCycle[0] != TIMER_NEVER && cycle >= timerCycle[0]) {
            ram[IO_IRQST] &= ~Atari800XL.IRQ_TIMER_1;
            int p = timerPeriod(1);
            if (p > 0) {
                while (timerCycle[0] <= cycle) timerCycle[0] += p;
            } else timerCycle[0] = TIMER_NEVER;
        }
        if (timerCycle[1] != TIMER_NEVER && cycle >= timerCycle[1]) {
            ram[IO_IRQST] &= ~Atari800XL.IRQ_TIMER_2;
            int p = timerPeriod(2);
            if (p > 0) {
                while (timerCycle[1] <= cycle) timerCycle[1] += p;
            } else timerCycle[1] = TIMER_NEVER;
        }
        if (timerCycle[3] != TIMER_NEVER && cycle >= timerCycle[3]) {
            ram[IO_IRQST] &= ~Atari800XL.IRQ_TIMER_4;
            int p = timerPeriod(4);
            if (p > 0) {
                while (timerCycle[3] <= cycle) timerCycle[3] += p;
            } else timerCycle[3] = TIMER_NEVER;
        }

        sio.tickTimers(cycle);

        if ((skctl & 0x03) != 0) {
            stepPoly();

            boolean pair12 = (audctl & 0x10) != 0;
            boolean pair34 = (audctl & 0x08) != 0;
            boolean pulseCh3 = false;
            boolean pulseCh4 = false;

            if (pair12) {
                audioAcc[0]++;
                if (audioAcc[0] >= audioDivBase[0]) {
                    audioAcc[0] -= audioDivBase[0];
                    pairTick(0, 1, audctl);
                }
            } else {
                for (int i = 0; i < 2; i++) {
                    audioAcc[i]++;
                    if (audioAcc[i] >= audioDivBase[i]) {
                        audioAcc[i] -= audioDivBase[i];
                        channelTick(i, audctl);
                    }
                }
            }

            if (pair34) {
                audioAcc[2]++;
                if (audioAcc[2] >= audioDivBase[2]) {
                    audioAcc[2] -= audioDivBase[2];
                    pulseCh4 = pairTick(2, 3, audctl);
                }
            } else {
                for (int i = 2; i < 4; i++) {
                    audioAcc[i]++;
                    if (audioAcc[i] >= audioDivBase[i]) {
                        audioAcc[i] -= audioDivBase[i];
                        boolean pulse = channelTick(i, audctl);
                        if (i == 2) pulseCh3 = pulse;
                        if (i == 3) pulseCh4 = pulse;
                    }
                }
            }

            if (pulseCh3 && (audctl & 0x04) != 0) hp1_latch = output[0];
            if (pulseCh4 && (audctl & 0x02) != 0) hp2_latch = output[1];
        }
    }

    protected void stepPoly() {
        int l4 = lfsr4 & 0x0F;
        int l5 = lfsr5 & 0x1F;
        int new4 = (~((l4 >> 2) ^ (l4 >> 3))) & 1;
        int new5 = (~((l5 >> 2) ^ (l5 >> 4))) & 1;
        lfsr4 = ((l4 << 1) | new4) & 0x0F;
        lfsr5 = ((l5 << 1) | new5) & 0x1F;

        int l9 = lfsr9 & 0x1FF;
        int in9 = (l9 ^ (l9 >> 5)) & 1;
        lfsr9 = ((l9 >> 1) | (in9 << 8)) & 0x1FF;

        int l17 = lfsr17 & 0x1FFFF;
        int in8 = ((l17 >> 8) ^ (l17 >> 13)) & 1;
        int in0 = l17 & 1;
        l17 >>= 1;
        lfsr17 = (l17 & 0xFF7F) | (in8 << 7);
        lfsr17 = (lfsr17 & 0xFFFF) | (in0 << 16);
    }

    protected boolean channelTick(int ch, int audctl) {
        byte[] ram = atari.getAtariMemory().getRam();
        if (counter[ch] > 0) counter[ch]--;
        if (counter[ch] != 0) return false;

        int audf = ram[IO_AUDF1 + ch * 2] & 0xFF;
        int reload = audf + 1;
        if (ch == 0 && (audctl & 0x40) != 0) reload = audf + 4;
        if (ch == 2 && (audctl & 0x20) != 0) reload = audf + 4;

        counter[ch] = reload > 0 ? reload : 1;
        channelClockOut(ch, audctl);
        return true;
    }

    protected boolean pairTick(int chLow, int chHigh, int audctl) {
        byte[] ram = atari.getAtariMemory().getRam();
        int fLow = ram[IO_AUDF1 + chLow * 2] & 0xFF;
        int fHigh = ram[IO_AUDF1 + chHigh * 2] & 0xFF;
        int period = (fHigh << 8) | fLow;

        if (counter[chHigh] > 0) counter[chHigh]--;
        if (counter[chHigh] != 0) return false;

        int reload = period + 1;
        if (chLow == 0 && (audctl & 0x40) != 0) reload = period + 7;
        if (chLow == 2 && (audctl & 0x20) != 0) reload = period + 7;

        counter[chHigh] = reload > 0 ? reload : 1;
        channelClockOut(chHigh, audctl);
        return true;
    }

    protected void channelClockOut(int ch, int audctl) {
        byte[] ram = atari.getAtariMemory().getRam();
        int audc = ram[IO_AUDC1 + ch * 2] & 0xFF;
        boolean volOnly = (audc & 0x10) != 0;

        if (volOnly) {
            output[ch] = 1;
            return;
        }

        int dist = (audc >> 5) & 0x07;
        if (dist <= 3) {
            if ((lfsr5 & 1) == 0) return;
        }

        switch (dist) {
            case 0:
            case 4:
                output[ch] = (audctl & 0x80) != 0 ? (lfsr9 & 1) : (lfsr17 & 1);
                break;
            case 2:
            case 6:
                output[ch] = lfsr4 & 1;
                break;
            default:
                output[ch] ^= 1;
                break;
        }
    }

    public void writeAudio(SoundPlayer player) {
        if (player == null) return;
        byte[] ram = atari.getAtariMemory().getRam();

        int sum = 0;
        boolean twoTone = (skctl & 0x08) != 0;
        boolean pair12 = (audctl & 0x10) != 0;
        boolean pair34 = (audctl & 0x08) != 0;

        for (int ch = 0; ch < 4; ch++) {
            if (ch == 0 && pair12) continue;
            if (ch == 2 && pair34) continue;

            int audc = ram[IO_AUDC1 + ch * 2] & 0xFF;
            int vol = audc & 0x0F;
            if (vol == 0) continue;

            boolean volOnly = (audc & 0x10) != 0;
            int bit = volOnly ? 1 : (output[ch] & 1);

            if (ch == 0 && twoTone) {
                bit &= (output[1] & 1);
            }

            if (!volOnly) {
                if (ch == 0 && (audctl & 0x04) != 0) bit ^= (hp1_latch & 1);
                if (ch == 1 && (audctl & 0x02) != 0) bit ^= (hp2_latch & 1);
            }

            sum += bit * vol;
        }

        int sample = (sum * 4) + 8;
        if (sample > 255) sample = 255;
        player.writeMono(sample);
    }

    public boolean hasIRQ() {
        byte[] ram = atari.getAtariMemory().getRam();
        // Hier wird nun korrekt gegen den echten IRQEN-Zustand geprüft.
        return (~(ram[IO_IRQST] & 0xFF) & (irqen & 0xFF)) != 0;
    }

    protected int timerPeriod(int timer) {
        byte[] ram = atari.getAtariMemory().getRam();
        if ((skctl & 0x03) == 0) return 0;
        int base = (audctl & 0x01) != 0 ? Atari800XL.CYCLES_PER_LINE : 28;

        switch (timer) {
            case 1:
                if ((audctl & 0x10) != 0) return 0;
                if ((ram[IO_AUDF1] & 0xFF) == 0) return 0;
                int div1 = (audctl & 0x40) != 0 ? 1 : base;
                return ((ram[IO_AUDF1] & 0xFF) + ((audctl & 0x40) != 0 ? 4 : 1)) * div1;
            case 2:
                if ((ram[IO_AUDF2] & 0xFF) == 0) return 0;
                if ((audctl & 0x10) != 0) {
                    int p12 = ((ram[IO_AUDF2] & 0xFF) << 8) | (ram[IO_AUDF1] & 0xFF);
                    int d12 = (audctl & 0x40) != 0 ? 1 : base;
                    return (p12 + ((audctl & 0x40) != 0 ? 7 : 1)) * d12;
                }
                return ((ram[IO_AUDF2] & 0xFF) + 1) * base;
            case 4:
                if ((ram[IO_AUDF4] & 0xFF) == 0) return 0;
                if ((audctl & 0x08) != 0) {
                    int p34 = ((ram[IO_AUDF4] & 0xFF) << 8) | (ram[IO_AUDF3] & 0xFF);
                    int d34 = (audctl & 0x20) != 0 ? 1 : base;
                    return (p34 + ((audctl & 0x20) != 0 ? 7 : 1)) * d34;
                }
                return ((ram[IO_AUDF4] & 0xFF) + 1) * base;
        }
        return 0;
    }

    protected void restartTimers() {
        long now = atari.getCPU().getCycles();
        int p;
        p = timerPeriod(1);
        timerCycle[0] = p > 0 ? now + p : TIMER_NEVER;
        p = timerPeriod(2);
        timerCycle[1] = p > 0 ? now + p : TIMER_NEVER;
        p = timerPeriod(4);
        timerCycle[3] = p > 0 ? now + p : TIMER_NEVER;
    }

    protected void updateAudioClocks(int audctl) {
        int base = (audctl & 0x01) != 0 ? Atari800XL.CYCLES_PER_LINE : 28;
        audioDivBase[0] = (audctl & 0x40) != 0 ? 1 : base;
        audioDivBase[1] = base;
        audioDivBase[2] = (audctl & 0x20) != 0 ? 1 : base;
        audioDivBase[3] = base;
    }

    public int readRegister(int reg) {
        boardRegisters.transfer(1);
        byte[] ram = atari.getAtariMemory().getRam();
        reg &= 0x0F;
        switch (reg) {
            case 0x00:
            case 0x01:
            case 0x02:
            case 0x03:
            case 0x04:
            case 0x05:
            case 0x06:
            case 0x07:
                return 228;
            case 0x08:
                return 0xFF;
            case 0x09:
                return ram[IO_KBCODE] & 0xFF;
            case 0x0A:
                return lfsr17 & 0xFF;
            case 0x0D:
                // WICHTIG: Das Lesen von SERIN MUSS den "Data Ready" Interrupt löschen!
                ram[IO_IRQST] |= Atari800XL.IRQ_SERIAL_IN_READY;
                return sio.handleSerin();
            case 0x0E:
                return ram[IO_IRQST] & 0xFF;
            case 0x0F:
                return ram[IO_SKSTAT] & 0xFF;
            default:
                return 0xFF;
        }
    }

    public void writeRegister(int reg, int value) {
        boardRegisters.transfer(-1);
        byte[] ram = atari.getAtariMemory().getRam();
        reg &= 0x0F;
        value &= 0xFF;

        switch (reg) {
            case 0x00:
            case 0x01:
            case 0x02:
            case 0x03:
            case 0x04:
            case 0x05:
            case 0x06:
            case 0x07:
                ram[IO_AUDF1 + reg] = (byte) value;
                break;
            case 0x08:
                audctl = value;
                updateAudioClocks(value);
                restartTimers();
                break;
            case 0x09:
                // Nix ins RAM schreiben (würde KBCODE kaputtmachen!)
                restartTimers();
                break;
            case 0x0A:
                ram[IO_SKSTAT] = (byte) 0xFF;
                break;
            case 0x0B:
                // POTGO benötigt kein RAM Backup
                break;
            case 0x0D:
                // WICHTIG: Das Schreiben in SEROUT MUSS den "Output Need" Interrupt löschen!
                ram[IO_IRQST] |= Atari800XL.IRQ_SERIAL_OUT_NEED;
                sio.handleSerout(value);
                break;
            case 0x0E:
                irqen = value; // Nur in interne Variable speichern
                ram[IO_IRQST] |= (~value & 0xFF);
                break;
            case 0x0F:
                int oldSkctl = skctl;
                skctl = value;

                if ((oldSkctl & 0x03) == 0 && (value & 0x03) != 0) {
                    resetLFSR();
                    restartTimers();
                } else if ((value & 0x03) == 0) {
                    resetLFSR();
                }
                break;
        }
    }

    public void loadDisk(byte[] data, String name) {
        sio.loadDisk(data, name);
    }

    public SIOHandler getSIO() {
        return sio;
    }
}
