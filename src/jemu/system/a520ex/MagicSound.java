/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Aleste 520EX Magic Sound - 4-channel DMA sound controller.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// a520ex/MagicSound.java
package jemu.system.a520ex;

import jemu.core.cpu.Z80;
import jemu.core.device.sound.*;

/**
 * Aleste 520EX Magic Sound - 4-channel DMA sound controller.
 *
 * <p>Port mapping (active when !(port.b.h & 4) && !(port.b.l & 32)): Unit = port.b.h & 3: 0: DMA
 * controller 1: Timer (sample rate) 2: Volume 3: Memory mapper (per-channel)
 *
 * <p>Each channel has: - DMA start address, length - Mode (bit 4 = loop) - Timer (sample rate
 * divider) - Volume (8-bit) - 4 x 16KB page mapper
 *
 * <p>Triggers NMI when a non-looping channel finishes.
 */
public class MagicSound {

    // Per-channel state
    private int[][] mapper = new int[4][4]; // 4 channels x 4 pages
    private int[] volume = new int[4];
    private int[] timer = new int[4];
    private int[] dmaMode = new int[4];
    private long[] dmaBeg = new long[4]; // Fixed-point 16.16
    private long[] dmaLen = new long[4];
    private long[] dmaPtr = new long[4];
    private long[] dmaEnd = new long[4];
    private long[] dmaInc = new long[4];

    private int dmaMask = 0x0F; // Channel enable mask (1=disabled)
    private int dmaStatus = 0; // Channel completion status

    private Z80 z80;
    private byte[] ram; // Reference to main RAM

    // Audio sample rate for increment calculation
    private int sampleRate = 44100;

    public MagicSound(SoundPlayer soundPlayer, Z80 z80) {
        this.z80 = z80;
        sampleRate = soundPlayer.getSampleRate();
        reset();
    }

    public void setRAM(byte[] ram) {
        this.ram = ram;
    }

    public void reset() {
        dmaMask = 0x0F; // All channels disabled
        dmaStatus = 0;
        for (int i = 0; i < 4; i++) {
            dmaBeg[i] = 0;
            dmaLen[i] = 0;
            dmaPtr[i] = 0;
            dmaEnd[i] = 0;
            dmaInc[i] = 0;
            volume[i] = 0;
            timer[i] = 0;
            dmaMode[i] = 0;
            for (int j = 0; j < 4; j++) {
                mapper[i][j] = 0;
            }
        }
    }

    /** Synthesize one sample and return mixed value */
    public int synthesize() {
        if (ram == null) return 0;

        int samp = 0;
        boolean nmi = false;
        int active = ~(dmaMask | dmaStatus) & 0x0F;

        for (int ch = 0; ch < 4; ch++) {
            if ((active & (1 << ch)) != 0) {
                int dptr = (int) (dmaPtr[ch] >> 16);
                int page = mapper[ch][(dptr >> 14) & 3];
                int addr = (dptr & 0x3FFF) | (page << 14);
                if (addr >= 0 && addr < ram.length) {
                    int sample = (ram[addr] & 0xFF) - 0x80;
                    samp += sample * volume[ch];
                }
                dmaPtr[ch] += dmaInc[ch];
                if (dmaPtr[ch] >= dmaEnd[ch]) {
                    if ((dmaMode[ch] & 0x10) != 0) {
                        // Loop
                        // Reload the programmed range, retaining fractional overshoot.
                        long length = Math.max(0x10000L, dmaLen[ch]);
                        dmaPtr[ch] = dmaBeg[ch] + (dmaPtr[ch] - dmaBeg[ch]) % length;
                    } else {
                        // Stop
                        dmaStatus |= (1 << ch);
                        dmaMask |= (1 << ch);
                        nmi = true;
                    }
                }
            }
        }

        if (nmi) {
            z80.nmi();
        }

        return samp / 2;
    }

    /** Write to Magic Sound port */
    public void write(int port, int value) {
        int unit = (port >> 8) & 3;
        int a = port & 3;
        int ch;

        switch (unit) {
            case 0: // DMA controller
                switch (port & 0x0F) {
                    case 0x08: // DMACOM - can be ignored
                        break;
                    case 0x0B: // DMAMOD
                        dmaMode[value & 3] = value;
                        break;
                    case 0x0D: // DMARES - can be ignored
                        break;
                    case 0x0A: // DMAMASK
                        ch = value & 3;
                        if ((value & 4) != 0) {
                            dmaMask |= (1 << ch); // Stop channel
                        } else {
                            // Start channel
                            dmaPtr[ch] = dmaBeg[ch];
                            dmaEnd[ch] = dmaBeg[ch] + dmaLen[ch];
                            dmaMask &= ~(1 << ch);
                        }
                        break;
                    default:
                        // DMA address/length registers (interleaved)
                        ch = (port >> 1) & 3;
                        if ((port & 1) != 0) {
                            // Length
                            dmaLen[ch] = (dmaLen[ch] >> 8) & 0x00FF0000L;
                            dmaLen[ch] |= ((long) value) << 24;
                        } else {
                            // Position
                            dmaBeg[ch] = (dmaBeg[ch] >> 8) & 0x00FF0000L;
                            dmaBeg[ch] |= ((long) value) << 24;
                        }
                        break;
                }
                break;

            case 1: // Timer
                // Complex timer routing from Caprice code
                if (((port & 4) == 0) && a > 2) {
                    return; // Timer 0, register > 2
                }
                if ((port & 8) == 0) {
                    if (a > 0) return;
                    a = 3;
                }
                timer[a] = (timer[a] >> 8) & 0xFF;
                timer[a] |= (value << 8);
                // Calculate increment: 0x10000 / ((sampleRate * timer) / 4000000.0)
                if (sampleRate > 0 && timer[a] > 0) {
                    dmaInc[a] = (long) (0x10000L * 4000000.0 / ((double) sampleRate * timer[a]));
                }
                break;

            case 2: // Volume
                volume[a] = value & 0xFF;
                break;

            case 3: // Mapper (per channel)
                int channel = (port >> 2) & 3;
                mapper[channel][a] = (~value) & 0x1F;
                break;
        }
    }

    /** Read Magic Sound status */
    public int read(int port) {
        if (((port >> 8) & 3) == 0) {
            if ((port & 0x0F) == 8) {
                // DMACOM - read status
                int status = dmaStatus;
                dmaStatus = 0;
                return status;
            }
        }
        return 0xFF;
    }
}
