/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      General Instrument SP0256-012 speech synthesizer with SPB640 host interface.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.intellivision;

import java.util.Arrays;

/**
 * General Instrument SP0256-012 speech synthesizer with SPB640 host interface.
 *
 * <p>Emulates the 12-pole LPC filter, 4-bit microsequencer, 2KB internal mask ROM, and 64 x 10-bit
 * FIFO buffer according to Joe Zbiciak's SP0256 hardware model.
 */
public final class Intellivoice implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    /** 8-bit to 10-bit non-linear quantization lookup table for SP0256 LPC coefficients. */
    private static final short[] QUANT_TABLE = {
        0, 9, 17, 25, 33, 41, 49, 57,
        65, 73, 81, 89, 97, 105, 113, 121,
        129, 137, 145, 153, 161, 169, 177, 185,
        193, 201, 209, 217, 225, 233, 241, 249,
        257, 265, 273, 281, 289, 297, 301, 305,
        309, 313, 317, 321, 325, 329, 333, 337,
        341, 345, 349, 353, 357, 361, 365, 369,
        373, 377, 381, 385, 389, 393, 397, 401,
        405, 409, 413, 417, 421, 425, 427, 429,
        431, 433, 435, 437, 439, 441, 443, 445,
        447, 449, 451, 453, 455, 457, 459, 461,
        463, 465, 467, 469, 471, 473, 475, 477,
        479, 481, 482, 483, 484, 485, 486, 487,
        488, 489, 490, 491, 492, 493, 494, 495,
        496, 497, 498, 499, 500, 501, 502, 503,
        504, 505, 506, 507, 508, 509, 510, 511
    };

    private static final int AM = 0,
            PR = 1,
            B0 = 2,
            F0 = 3,
            B1 = 4,
            F1 = 5,
            B2 = 6,
            F2 = 7,
            B3 = 8,
            F3 = 9,
            B4 = 10,
            F4 = 11,
            B5 = 12,
            F5 = 13,
            IA = 14,
            IP = 15;
    private static final int[] STAGE_MAP = {3, 0, 4, 1, 5, 2};

    private static int cr(int l, int s, int p, int d, int f, int c5, int ca) {
        return (((l) & 15) << 0)
                | (((s) & 15) << 4)
                | (((p) & 15) << 8)
                | (((d) & 1) << 12)
                | (((f) & 1) << 13)
                | (((c5) & 1) << 14)
                | (((ca) & 1) << 15);
    }

    private static final int[] DATAFMT = {
        /*  0 */ cr(0, 0, 0, 0, 0, 0, 0),
        /*  1 */ cr(8, 0, AM, 0, 0, 0, 0),
        cr(8, 0, PR, 0, 0, 0, 0),
        cr(8, 0, B0, 0, 0, 0, 0),
        cr(8, 0, F0, 0, 0, 0, 0),
        /*  5 */ cr(8, 0, B1, 0, 0, 0, 0),
        cr(8, 0, F1, 0, 0, 0, 0),
        cr(8, 0, B2, 0, 0, 0, 0),
        cr(8, 0, F2, 0, 0, 0, 0),
        /*  9 */ cr(8, 0, B3, 0, 0, 0, 0),
        cr(8, 0, F3, 0, 0, 0, 0),
        cr(8, 0, B4, 0, 0, 0, 0),
        cr(8, 0, F4, 0, 0, 0, 0),
        /* 13 */ cr(8, 0, B5, 0, 0, 0, 0),
        cr(8, 0, F5, 0, 0, 0, 0),
        cr(8, 0, IA, 0, 0, 0, 0),
        cr(8, 0, IP, 0, 0, 0, 0),

        /* 17 */ cr(6, 2, AM, 0, 0, 0, 1),
        cr(8, 0, PR, 0, 0, 0, 0),
        cr(4, 3, B3, 0, 0, 0, 0),
        cr(6, 2, F3, 0, 0, 0, 0),
        /* 21 */ cr(7, 1, B4, 0, 0, 0, 0),
        cr(6, 2, F4, 0, 0, 0, 0),
        cr(8, 0, B5, 0, 0, 0, 0),
        cr(8, 0, F5, 0, 0, 0, 0),

        /* 25 */ cr(6, 2, AM, 0, 0, 0, 1),
        cr(8, 0, PR, 0, 0, 0, 0),
        cr(6, 1, B3, 0, 0, 0, 0),
        cr(7, 1, F3, 0, 0, 0, 0),
        /* 29 */ cr(8, 0, B4, 0, 0, 0, 0),
        cr(8, 0, F4, 0, 0, 0, 0),
        cr(8, 0, B5, 0, 0, 0, 0),
        cr(8, 0, F5, 0, 0, 0, 0),

        /* 33 */ cr(0, 0, 0, 0, 0, 0, 0),
        cr(6, 2, AM, 0, 0, 0, 0),
        cr(6, 2, F3, 0, 1, 0, 0),
        cr(6, 2, F4, 0, 1, 0, 0),
        cr(8, 0, F5, 0, 1, 0, 0),
        /* 38 */ cr(0, 0, 0, 0, 0, 0, 0),
        cr(6, 2, AM, 0, 0, 0, 0),
        cr(7, 1, F3, 0, 1, 0, 0),
        cr(8, 0, F4, 0, 1, 0, 0),
        cr(8, 0, F5, 0, 1, 0, 0),

        /* 43 */ 0,
        0,

        /* 45 */ cr(4, 2, AM, 1, 0, 0, 0),
        cr(5, 0, PR, 1, 0, 0, 0),
        cr(3, 4, B0, 1, 0, 0, 0),
        cr(3, 3, F0, 1, 0, 0, 0),
        /* 49 */ cr(3, 4, B1, 1, 0, 0, 0),
        cr(3, 3, F1, 1, 0, 0, 0),
        cr(3, 4, B2, 1, 0, 0, 0),
        cr(3, 3, F2, 1, 0, 0, 0),
        /* 53 */ cr(3, 3, B3, 1, 0, 0, 0),
        cr(4, 2, F3, 1, 0, 0, 0),
        cr(4, 1, B4, 1, 0, 0, 0),
        cr(4, 2, F4, 1, 0, 0, 0),
        /* 57 */ cr(5, 0, B5, 1, 0, 0, 0),
        cr(5, 0, F5, 1, 0, 0, 0),

        /* 59 */ cr(4, 2, AM, 1, 0, 0, 0),
        cr(5, 0, PR, 1, 0, 0, 0),
        cr(4, 1, B0, 1, 0, 0, 0),
        cr(4, 2, F0, 1, 0, 0, 0),
        /* 63 */ cr(4, 1, B1, 1, 0, 0, 0),
        cr(4, 2, F1, 1, 0, 0, 0),
        cr(4, 1, B2, 1, 0, 0, 0),
        cr(4, 2, F2, 1, 0, 0, 0),
        /* 67 */ cr(4, 1, B3, 1, 0, 0, 0),
        cr(5, 1, F3, 1, 0, 0, 0),
        cr(5, 0, B4, 1, 0, 0, 0),
        cr(5, 0, F4, 1, 0, 0, 0),
        /* 71 */ cr(5, 0, B5, 1, 0, 0, 0),
        cr(5, 0, F5, 1, 0, 0, 0),

        /* 73 */ cr(0, 0, 0, 0, 0, 0, 0),
        cr(6, 2, AM, 0, 0, 0, 0),
        cr(5, 3, F0, 0, 1, 0, 0),
        cr(5, 3, F1, 0, 1, 0, 0),
        cr(5, 3, F2, 0, 1, 0, 0),
        /* 78 */ cr(0, 0, 0, 0, 0, 0, 0),
        cr(6, 2, AM, 0, 0, 0, 0),
        cr(6, 2, F0, 0, 1, 0, 0),
        cr(6, 2, F1, 0, 1, 0, 0),
        cr(6, 2, F2, 0, 1, 0, 0),

        /* 83 */ cr(6, 2, AM, 0, 0, 0, 0),
        cr(8, 0, PR, 0, 0, 0, 0),
        cr(3, 4, B0, 0, 0, 0, 0),
        cr(5, 3, F0, 0, 0, 0, 0),
        /* 87 */ cr(3, 4, B1, 0, 0, 0, 0),
        cr(5, 3, F1, 0, 0, 0, 0),
        cr(3, 4, B2, 0, 0, 0, 0),
        cr(5, 3, F2, 0, 0, 0, 0),
        /* 91 */ cr(4, 3, B3, 0, 0, 0, 0),
        cr(6, 2, F3, 0, 0, 0, 0),
        cr(7, 1, B4, 0, 0, 0, 0),
        cr(6, 2, F4, 0, 0, 0, 0),
        /* 95 */ cr(5, 0, IA, 0, 0, 0, 0),
        cr(5, 0, IP, 0, 0, 0, 0),

        /* 97 */ cr(6, 2, AM, 0, 0, 0, 0),
        cr(8, 0, PR, 0, 0, 0, 0),
        cr(6, 1, B0, 0, 0, 0, 0),
        cr(6, 2, F0, 0, 0, 0, 0),
        /* 101 */ cr(6, 1, B1, 0, 0, 0, 0),
        cr(6, 2, F1, 0, 0, 0, 0),
        cr(6, 1, B2, 0, 0, 0, 0),
        cr(6, 2, F2, 0, 0, 0, 0),
        /* 105 */ cr(6, 1, B3, 0, 0, 0, 0),
        cr(7, 1, F3, 0, 0, 0, 0),
        cr(8, 0, B4, 0, 0, 0, 0),
        cr(8, 0, F4, 0, 0, 0, 0),
        /* 109 */ cr(5, 0, IA, 0, 0, 0, 0),
        cr(5, 0, IP, 0, 0, 0, 0),

        /* 111 */ cr(4, 2, AM, 1, 0, 0, 1),
        cr(5, 0, PR, 1, 0, 0, 0),
        cr(3, 3, B3, 1, 0, 0, 0),
        cr(4, 2, F3, 1, 0, 0, 0),
        /* 115 */ cr(4, 1, B4, 1, 0, 0, 0),
        cr(4, 2, F4, 1, 0, 0, 0),
        cr(5, 0, B5, 1, 0, 0, 0),
        cr(5, 0, F5, 1, 0, 0, 0),

        /* 119 */ cr(4, 2, AM, 1, 0, 0, 0),
        cr(5, 0, PR, 1, 0, 0, 0),
        cr(4, 1, B3, 1, 0, 0, 0),
        cr(5, 1, F3, 1, 0, 0, 0),
        /* 123 */ cr(5, 0, B4, 1, 0, 0, 0),
        cr(5, 0, F4, 1, 0, 0, 0),
        cr(5, 0, B5, 1, 0, 0, 0),
        cr(5, 0, F5, 1, 0, 0, 0),

        /* 127 */ cr(6, 2, AM, 0, 0, 0, 0),
        cr(8, 0, PR, 0, 0, 0, 0),

        /* 129 */ cr(6, 2, AM, 0, 0, 0, 0),
        cr(8, 0, PR, 0, 0, 0, 0),
        cr(3, 4, B0, 0, 0, 0, 0),
        cr(5, 3, F0, 0, 0, 0, 0),
        /* 133 */ cr(3, 4, B1, 0, 0, 0, 0),
        cr(5, 3, F1, 0, 0, 0, 0),
        cr(3, 4, B2, 0, 0, 0, 0),
        cr(5, 3, F2, 0, 0, 0, 0),
        /* 137 */ cr(4, 3, B3, 0, 0, 0, 0),
        cr(6, 2, F3, 0, 0, 0, 0),
        cr(7, 1, B4, 0, 0, 0, 0),
        cr(6, 2, F4, 0, 0, 0, 0),
        /* 141 */ cr(8, 0, B5, 0, 0, 0, 0),
        cr(8, 0, F5, 0, 0, 0, 0),
        cr(5, 0, IA, 0, 0, 0, 0),
        cr(5, 0, IP, 0, 0, 0, 0),

        /* 145 */ cr(6, 2, AM, 0, 0, 0, 0),
        cr(8, 0, PR, 0, 0, 0, 0),
        cr(6, 1, B0, 0, 0, 0, 0),
        cr(6, 2, F0, 0, 0, 0, 0),
        /* 149 */ cr(6, 1, B1, 0, 0, 0, 0),
        cr(6, 2, F1, 0, 0, 0, 0),
        cr(6, 1, B2, 0, 0, 0, 0),
        cr(6, 2, F2, 0, 0, 0, 0),
        /* 153 */ cr(6, 1, B3, 0, 0, 0, 0),
        cr(7, 1, F3, 0, 0, 0, 0),
        cr(8, 0, B4, 0, 0, 0, 0),
        cr(8, 0, F4, 0, 0, 0, 0),
        /* 157 */ cr(8, 0, B5, 0, 0, 0, 0),
        cr(8, 0, F5, 0, 0, 0, 0),
        cr(5, 0, IA, 0, 0, 0, 0),
        cr(5, 0, IP, 0, 0, 0, 0),

        /* 161 */ cr(0, 0, 0, 0, 0, 0, 0),
        cr(6, 2, AM, 0, 0, 0, 0),
        cr(8, 0, PR, 0, 0, 0, 0),
        cr(5, 3, F0, 0, 1, 0, 0),
        /* 165 */ cr(5, 3, F1, 0, 1, 0, 0),
        cr(5, 3, F2, 0, 1, 0, 0),
        cr(5, 0, IA, 0, 0, 0, 0),
        cr(5, 0, IP, 0, 0, 0, 0),

        /* 169 */ cr(0, 0, 0, 0, 0, 0, 0),
        cr(6, 2, AM, 0, 0, 0, 0),
        cr(8, 0, PR, 0, 0, 0, 0),
        cr(6, 2, F0, 0, 1, 0, 0),
        /* 173 */ cr(6, 2, F1, 0, 1, 0, 0),
        cr(6, 2, F2, 0, 1, 0, 0),
        cr(5, 0, IA, 0, 0, 0, 0),
        cr(5, 0, IP, 0, 0, 0, 0),

        /* LOADALL, 10-pole modes (B5/F5 are not present in the stream). */
        /* 177 */ cr(8, 0, AM, 0, 0, 0, 0),
        cr(8, 0, PR, 0, 0, 0, 0),
        cr(8, 0, B0, 0, 0, 0, 0),
        cr(8, 0, F0, 0, 0, 0, 0),
        /* 181 */ cr(8, 0, B1, 0, 0, 0, 0),
        cr(8, 0, F1, 0, 0, 0, 0),
        cr(8, 0, B2, 0, 0, 0, 0),
        cr(8, 0, F2, 0, 0, 0, 0),
        /* 185 */ cr(8, 0, B3, 0, 0, 0, 0),
        cr(8, 0, F3, 0, 0, 0, 0),
        cr(8, 0, B4, 0, 0, 0, 0),
        cr(8, 0, F4, 0, 0, 0, 0),
        /* 189 */ cr(8, 0, IA, 0, 0, 0, 0),
        cr(8, 0, IP, 0, 0, 0, 0),
    };

    private static final short[] DF_IDX = {
        -1, -1, -1, -1, -1, -1, -1, -1,
        -1, -1, -1, -1, -1, -1, -1, -1,
        17, 22, 17, 24, 25, 30, 25, 32,
        83, 94, 129, 142, 97, 108, 145, 158,
        83, 96, 129, 144, 97, 110, 145, 160,
        73, 77, 74, 77, 78, 82, 79, 82,
        33, 36, 34, 37, 38, 41, 39, 42,
        127, 128, 127, 128, 127, 128, 127, 128,
        177, 190, 1, 16, 177, 190, 1, 16,
        45, 56, 45, 58, 59, 70, 59, 72,
        161, 166, 162, 166, 169, 174, 170, 174,
        111, 116, 111, 118, 119, 124, 119, 126,
        161, 168, 162, 168, 169, 176, 170, 176,
        -1, -1, -1, -1, -1, -1, -1, -1,
        -1, -1, -1, -1, -1, -1, -1, -1,
        0, 0, 0, 0, 0, 0, 0, 0
    };

    private static final int SAMPLE_RATE = 10000;
    private static final int CPU_RATE = Intellivision.CPU_CLOCK; // 894,886 Hz

    private byte[] rawRom;
    private final byte[] memoryMap = new byte[0x10000];
    private boolean enabled;

    // SPB640 FIFO (64 x 10-bit words)
    private final int[] fifo = new int[64];
    private int fifoHead;
    private int fifoTail;
    private int fifoBitp;
    private boolean fifoSel;

    // SP0256 microsequencer state
    private boolean halted = true;
    private int lrq = 1;
    private int ald = 0;
    private int pc = 0;
    private int stack = 0;
    private int mode = 0;
    private int page = 0x1000 << 3;
    private boolean silent = true;

    // LPC-12 filter state
    private int rpt = -1;
    private int cnt = 0;
    private int per = 0;
    private int rng = 1;
    private int amp = 0;
    private final int[] f_coef = new int[6];
    private final int[] b_coef = new int[6];
    private final int[][] z_data = new int[6][2];
    private final int[] r = new int[16];
    private boolean interp = false;

    // Clock divider and output sample
    private int sampleAdder;
    private int currentSample;

    public Intellivoice() {
        reset();
    }

    public void setRom(byte[] data) {
        if (data != null) {
            this.rawRom = Arrays.copyOf(data, data.length);
            Arrays.fill(memoryMap, (byte) 0);
            System.arraycopy(data, 0, memoryMap, 0x1000, Math.min(data.length, 0x1000));
        }
    }

    public byte[] getRom() {
        return rawRom;
    }

    public void reset() {
        fifoHead = fifoTail = fifoBitp = 0;
        fifoSel = false;
        Arrays.fill(fifo, 0);

        halted = true;
        lrq = 1;
        ald = 0;
        pc = 0;
        stack = 0;
        mode = 0;
        page = 0x1000 << 3;
        silent = true;

        rpt = -1;
        cnt = 0;
        per = 0;
        rng = 1;
        amp = 0;
        Arrays.fill(f_coef, 0);
        Arrays.fill(b_coef, 0);
        for (int i = 0; i < 6; i++) {
            z_data[i][0] = z_data[i][1] = 0;
        }
        Arrays.fill(r, 0);
        interp = false;

        sampleAdder = 0;
        currentSample = 0;
    }

    public void setEnabled(boolean value) {
        this.enabled = value;
        if (!value) reset();
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Reads Intellivoice host registers:
     *
     * <ul>
     *   <li>offset 0 ($0080): bit 15 indicates LRQ (1 = ready/not busy, 0 = busy)
     *   <li>offset 1 ($0081): bit 15 indicates FIFO full (1 = full, 0 = not full)
     * </ul>
     */
    public int read(int offset) {
        boardRegisters.transfer(1);
        if (!enabled) return 0xffff;
        if ((offset & 1) == 0) {
            return lrq << 15;
        } else {
            return (fifoHead - fifoTail) >= 64 ? 0x8000 : 0x0000;
        }
    }

    /**
     * Writes Intellivoice host registers:
     *
     * <ul>
     *   <li>offset 0 ($0080): writes 8-bit command / resident allophone address
     *   <li>offset 1 ($0081): bit 10 set clears FIFO & resets; bit 10 clear pushes 10-bit data
     * </ul>
     */
    public void write(int offset, int data) {
        boardRegisters.transfer(-1);
        if (!enabled) return;
        if ((offset & 1) == 0) {
            if (lrq != 0) {
                lrq = 0;
                ald = (data & 0xff) << 4;
                if (halted) {
                    rpt = 0;
                }
            }
        } else {
            if ((data & 0x400) != 0) {
                fifoHead = fifoTail = fifoBitp = 0;
                reset();
            } else {
                if ((fifoHead - fifoTail) < 64) {
                    fifo[fifoHead++ & 63] = data & 0x3ff;
                }
            }
        }
    }

    public boolean isReady() {
        return lrq != 0;
    }

    public boolean isSpeaking() {
        return !halted || lrq == 0;
    }

    public boolean isHalted() {
        return halted && lrq != 0;
    }

    public boolean isFifoFull() {
        return (fifoHead - fifoTail) >= 64;
    }

    public int getFifoLevel() {
        return fifoHead - fifoTail;
    }

    /** Advances speech generation by one CP1610 CPU cycle. */
    public void clock() {
        if (!enabled) return;
        sampleAdder += SAMPLE_RATE;
        while (sampleAdder >= CPU_RATE) {
            sampleAdder -= CPU_RATE;
            currentSample = generateSample();
        }
    }

    /** Returns instantaneous audio sample scaled for console mixing (-256..+255). */
    public int getSample() {
        return currentSample / 128;
    }

    private static int iq(int x) {
        x &= 0xff;
        if ((x & 0x80) != 0) {
            return QUANT_TABLE[0x7f & (-x)];
        } else {
            return -QUANT_TABLE[x];
        }
    }

    private static int bitrev32(int val) {
        val = ((val & 0xFFFF0000) >>> 16) | ((val & 0x0000FFFF) << 16);
        val = ((val & 0xFF00FF00) >>> 8) | ((val & 0x00FF00FF) << 8);
        val = ((val & 0xF0F0F0F0) >>> 4) | ((val & 0x0F0F0F0F) << 4);
        val = ((val & 0xCCCCCCCC) >>> 2) | ((val & 0x33333333) << 2);
        val = ((val & 0xAAAAAAAA) >>> 1) | ((val & 0x55555555) << 1);
        return val;
    }

    private int getb(int len) {
        int data;
        if (fifoSel) {
            if (fifoHead == fifoTail) return 0;
            int d0 = fifo[fifoTail & 63];
            int d1 = (fifoHead - fifoTail > 1) ? fifo[(fifoTail + 1) & 63] : 0;
            data = ((d1 << 10) | d0) >>> fifoBitp;
            fifoBitp += len;
            if (fifoBitp >= 10) {
                fifoTail++;
                fifoBitp -= 10;
            }
        } else {
            int idx0 = (pc >>> 3) & 0xffff;
            int idx1 = ((pc + 8) >>> 3) & 0xffff;
            int d0 = memoryMap[idx0] & 0xff;
            int d1 = memoryMap[idx1] & 0xff;
            data = ((d1 << 8) | d0) >>> (pc & 7);
            pc += len;
        }
        return data & ((1 << len) - 1);
    }

    private void regdec() {
        amp = (r[0] & 0x1f) << ((r[0] >>> 5) & 7);
        cnt = 0;
        per = r[1] & 0xff;
        for (int i = 0; i < 6; i++) {
            int stage = STAGE_MAP[i];
            b_coef[stage] = iq(r[2 + 2 * i]);
            f_coef[stage] = iq(r[3 + 2 * i]);
        }
        interp = (r[14] != 0 || r[15] != 0);
    }

    private void micro() {
        while (rpt <= 0 && cnt <= 0) {
            if (halted && lrq == 0) {
                pc = ald | (0x1000 << 3);
                fifoSel = false;
                halted = false;
                lrq = 1;
                ald = 0;
            }
            if (halted) {
                rpt = 1;
                lrq = 1;
                ald = 0;
                Arrays.fill(r, 0);
                return;
            }

            if (fifoSel && fifoHead == fifoTail) {
                // Stalled waiting for external data in FIFO
                return;
            }

            int immed4 = getb(4);
            int opcode = getb(4);
            int repeat = 0;
            boolean ctrlXfer = false;

            switch (opcode) {
                case 0x0:
                    if (immed4 != 0) {
                        page = bitrev32(immed4) >>> 13;
                    } else {
                        int btrg = stack;
                        stack = 0;
                        if (btrg == 0) {
                            halted = true;
                            pc = 0;
                            ctrlXfer = true;
                        } else {
                            pc = btrg;
                            ctrlXfer = true;
                        }
                    }
                    break;
                case 0xE:
                case 0xD:
                    {
                        int btrg =
                                page | ((bitrev32(immed4) >>> 17)) | ((bitrev32(getb(8)) >>> 21));
                        ctrlXfer = true;
                        if (opcode == 0xD) {
                            stack = (pc + 7) & ~7;
                        }
                        pc = btrg;
                        break;
                    }
                case 0x1:
                    mode = ((immed4 & 8) >>> 2) | (immed4 & 4) | ((immed4 & 3) << 4);
                    break;
                default:
                    repeat = immed4 | (mode & 0x30);
                    break;
            }
            if (opcode != 1) mode &= 0xF;

            if (ctrlXfer) {
                fifoSel = (pc == (0x1800 << 3));
                if (fifoSel && fifoBitp != 0) {
                    if (fifoTail < fifoHead) fifoTail++;
                    fifoBitp = 0;
                }
                continue;
            }

            if (repeat == 0) continue;
            rpt = repeat;

            // A new microinstruction block starts a new LPC segment.
            for (int stage = 0; stage < 6; stage++) z_data[stage][0] = z_data[stage][1] = 0;

            int i = (opcode << 3) | (mode & 6);
            int idx0 = DF_IDX[i++];
            int idx1 = DF_IDX[i];

            // Ten-pole modes do not carry the sixth filter stage.
            if ((mode & 2) == 0) r[B5] = r[F5] = 0;

            for (int k = idx0; k <= idx1; k++) {
                int cr = DATAFMT[k];
                int len = cr & 15;
                int shf = (cr >>> 4) & 15;
                int prm = (cr >>> 8) & 15;
                boolean delta = ((cr >>> 12) & 1) != 0;
                boolean field = ((cr >>> 13) & 1) != 0;
                boolean clr5 = ((cr >>> 14) & 1) != 0;
                boolean clearLowStages = ((cr >>> 15) & 1) != 0;

                if (clearLowStages) {
                    r[B0] = r[F0] = 0;
                    r[B1] = r[F1] = 0;
                    r[B2] = r[F2] = 0;
                }
                if (clr5) {
                    r[B5] = r[F5] = 0;
                }
                if (len == 0) continue;

                int value = getb(len);
                if (delta) {
                    if ((value & (1 << (len - 1))) != 0) {
                        value |= (-1 << len);
                    }
                }
                if (shf != 0) value <<= shf;

                silent = false;
                if (field) {
                    r[prm] &= ~(~0 << shf);
                    r[prm] |= value;
                    continue;
                }
                if (delta) {
                    r[prm] += value;
                    continue;
                }
                r[prm] = value;
            }

            // Only LOADALL, LOAD_2 and SETMSB_3 update interpolation.
            if (opcode != 0x1 && opcode != 0x2 && opcode != 0x3) {
                r[IA] = 0;
                r[IP] = 0;
            }

            if (opcode == 0xF) {
                silent = true;
                r[AM] = 0;
                r[PR] = 64;
            }
            regdec();
            break;
        }
    }

    /** Generates one signed 16-bit sample at the SP0256 native 10 kHz rate. */
    public int generateSample() {
        if (rpt <= 0 && cnt <= 0) micro();
        if (halted || (silent && rpt <= 0 && cnt <= 0)) return 0;

        boolean doInt = false;
        int samp = 0;
        boolean bit = (rng & 1) != 0;
        rng = (rng >>> 1) ^ (bit ? 0x4001 : 0);

        if (cnt <= 0) {
            if (rpt <= 0) {
                cnt = rpt = 0;
                return 0;
            }
            rpt--;
            cnt = per != 0 ? per : 64;
            samp = amp;
            doInt = interp;
        }
        cnt--;

        if (per == 0) samp = bit ? -amp : amp;

        if (doInt) {
            r[0] += r[14];
            r[1] += r[15];
            amp = (r[0] & 0x1f) << ((r[0] >>> 5) & 7);
            per = r[1] & 0xff;
        }

        for (int j = 0; j < 6; j++) {
            samp += (b_coef[j] * z_data[j][1]) >> 9;
            samp += (f_coef[j] * z_data[j][0]) >> 8;
            z_data[j][1] = z_data[j][0];
            z_data[j][0] = samp;
        }

        int output = samp >> 4;
        if (output > 127) output = 127;
        else if (output < -128) output = -128;
        return output * 256;
    }
}
