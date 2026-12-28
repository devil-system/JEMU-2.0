/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      VIDC20 serial PCM16 and legacy logarithmic DAC, resampled to host PCM16.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.riscpc;

import java.util.Arrays;
import jemu.core.device.sound.SoundPlayer;
/**
 * VIDC20 serial PCM16 and legacy logarithmic DAC, resampled to host PCM16.
 *
 * <p>Clock derivation (matches the VIDC20 hardware and RPCEmu's vidc20.c): the sound clock is 1 MHz
 * internally (VIDC register 0xB1 bit 0 set) or 705.6 kHz externally. In serial 16-bit stereo mode
 * one sample needs 4*(SFR+2) clocks, so the sample rate is {@code clock / (4 * (soundPeriod))} with
 * {@code soundPeriod = (0xB0 & 0xFF) + 2}. In the legacy 8-bit mode the eight DAC slots are
 * interleaved and the slot rate is {@code clock / soundPeriod}.
 *
 * <p>tick() is driven at exactly 2 MHz by {@link RiscPCIOMD} (every 20 ARM clock cycles at 40 MHz),
 * which is why the phase accumulator adds 1 MHz per call and the serial period is scaled by 2e6.
 *
 * <p>The resampler emits 44100 host samples per emulated second, including silence while DMA is
 * idle. Host playback runs separately from the CPU clock.
 */
final class RiscPCSound implements jemu.core.device.VideoBusActivity.Source {
    private final transient jemu.core.device.VideoBusActivity boardMemory =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return boardMemory;
    }

    private int boardPhysicalByte(int address) {
        boardMemory.transfer(1);
        return memory.physicalByte(address);
    }

    private byte boardReadArray(byte[] source, int address) {
        boardMemory.transfer(1);
        return source[address];
    }

    private final RiscPCMemory memory;
    private final RiscPCIOMD io;
    private SoundPlayer player;
    private final int[] pan = new int[8];
    private int control, channel, hostPhase, left, right;
    private long phase, sumLeft, sumRight, clocks;
    long dmaBytes, samples, swaps;
    int peak;

    RiscPCSound(RiscPCMemory memory) {
        this.memory = memory;
        io = memory.iomd;
        reset();
    }

    void setPlayer(SoundPlayer player) {
        this.player = player;
    }

    void reset() {
        Arrays.fill(pan, 0);
        control = channel = hostPhase = left = right = peak = 0;
        phase = sumLeft = sumRight = clocks = dmaBytes = samples = swaps = 0;
    }

    void vidc(int value) {
        int reg = value >>> 24;
        if (reg == 0xb1) control = value & 3;
        else if ((reg & 0xf0) == 0xa0) pan[((reg - 0xa1) & 7)] = value & 7;
    }

    static int decode(int value) {
        int chord = (value >>> 5) & 7, point = (value >>> 1) & 15;
        int magnitude = (((1 << chord) - 1) * 16 + (point << chord)) * 32767 / 3952;
        return (value & 1) != 0 ? -magnitude : magnitude;
    }

    /** Fetches the next byte of the active IOMD sound buffer and handles the buffer swap. */
    private int next() {
        int n = 0x180 / 4 + io.soundBuffer * 2,
                start = io.regs[n] & 0x1ffffff0,
                end = (start & ~4095) + (io.regs[n + 1] & 0xff0) + 16;
        int value = boardPhysicalByte(start + io.soundCount++);
        dmaBytes++;
        // A degenerate window (end <= start) would otherwise raise one interrupt per
        // DMA byte and swamp the ARM with IRQs; treat it as "never completes".
        if (end > start && start + io.soundCount >= end) {
            io.soundCount = 0;
            io.soundBuffer ^= 1;
            if ((io.soundStatus & 2) != 0) io.soundStatus |= 4;
            io.soundStatus = (io.soundStatus & 6) | io.soundBuffer | 2;
            io.dmaStatus |= 16;
            swaps++;
        }
        return value;
    }

    void tick() {
        if ((io.regs[0x190 / 4] & 32) != 0) {
            boolean serial = (control & 2) != 0;
            int clock = !serial || (control & 1) != 0 ? 1000000 : 705600;
            phase += clock;
            long period = 2000000L * io.soundPeriod * (serial ? 4 : 1);
            if (phase >= period) {
                phase -= period;
                if (serial) {
                    left = (short) (next() | (next() << 8));
                    right = (short) (next() | (next() << 8));
                } else {
                    int sample = decode(next()), image = pan[channel];
                    channel = (channel + 1) & 7;
                    left = image >= 1 && image <= 7 ? sample * (7 - image) / 6 : 0;
                    right = image >= 1 && image <= 7 ? sample * (image - 1) / 6 : 0;
                }
            }
        } else {
            phase = 0;
            left = right = 0;
        }
        sumLeft += left;
        sumRight += right;
        clocks++;
        hostPhase += 44100;
        if (hostPhase >= 2000000) {
            hostPhase -= 2000000;
            int l = (int) (sumLeft / clocks), r = (int) (sumRight / clocks);
            peak = Math.max(peak, Math.max(Math.abs(l), Math.abs(r)));
            if (player != null) player.writeStereo16(l, r);
            samples++;
            sumLeft = sumRight = clocks = 0;
        }
    }
}
