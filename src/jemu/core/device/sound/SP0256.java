/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      GI SP0256 Narrator Speech Processor + SPB640 speech buffer, as fitted to the
 *               Blue Alpha VoiceBox.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.sound;

/**
 * GI SP0256 Narrator Speech Processor + SPB640 speech buffer, as fitted to the Blue Alpha VoiceBox.
 * Java port of SimCoupe's sp0256.cpp, which is itself Joe Zbiciak's SP0256 emulation, ported to
 * MESS by Tim Lindner and adapted for SimCoupe by Simon Owen (sp0256.cpp: BSD-3-Clause).
 *
 * <p>The chip's own microsequencer executes the compressed allophone data from the external 2K AL2
 * ROM (loaded at bit-address 0x1000<<3); a 12-pole LPC filter renders clock/312 scratch samples,
 * which a moving-average window resamples up to the host sample rate.
 */
public class SP0256 {
    // See licenses/SP0256.txt for original core copyright and BSD-3-Clause notice.

    private static final int SCBUF_SIZE = 4096; /* power of 2 */
    private static final int SCBUF_MASK = SCBUF_SIZE - 1;
    private static final int PER_PAUSE = 64;
    private static final int PER_NOISE = 64;
    private static final int FIFO_ADDR = 0x1800 << 3;

    /* Preserve the SAM VoiceBox calibration in the one-argument constructor;
     * physical chip-clock configurations use 156 PWM steps at clock/2. */
    private final int chipClock;
    private final int synthesisBatch;
    private final int clocksPerSample;

    /* ---------------- 12-pole LPC filter ---------------- */

    private static final class Lpc12 {
        int rpt, cnt;
        int per, rng = 1, amp;
        final int[] fCoef = new int[6];
        final int[] bCoef = new int[6];
        final int[][] zData = new int[6][2];
        final int[] r = new int[16]; /* uint8 semantics */
        int interp;

        /* Coefficient quantization table from the SP0250 data sheet. */
        private static final int[] QTBL = {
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

        private static int iq(int x) {
            return (x & 0x80) != 0 ? QTBL[0x7f & -x] : -QTBL[x];
        }

        private static int limit(int s) {
            /* HIGH_QUALITY */
            if (s > 8191) return 8191;
            if (s < -8192) return -8192;
            return s;
        }

        /** Renders up to numSamp samples into out[] at outPos (ring, masked). */
        int update(int numSamp, int[] out, int[] outPos) {
            int i;
            int oidx = outPos[0];
            for (i = 0; i < numSamp; i++) {
                boolean doInt = false;
                int samp; /* uint16 semantics */
                if (per != 0) {
                    if (cnt <= 0) {
                        cnt += per;
                        samp = amp;
                        rpt--;
                        doInt = interp != 0;
                        for (int j = 0; j < 6; j++) {
                            zData[j][1] = zData[j][0] = 0;
                        }
                    } else {
                        samp = 0;
                        cnt--;
                    }
                } else {
                    if (--cnt <= 0) {
                        doInt = interp != 0;
                        cnt = PER_NOISE;
                        rpt--;
                        for (int j = 0; j < 6; j++) {
                            zData[j][0] = zData[j][1] = 0;
                        }
                    }
                    boolean bit = (rng & 1) != 0;
                    rng = (rng >> 1) ^ (bit ? 0x4001 : 0);
                    samp = (bit ? amp : -amp) & 0xffff;
                }
                if (doInt) {
                    r[0] = (r[0] + r[14]) & 0xff;
                    r[1] = (r[1] + r[15]) & 0xff;
                    amp = (r[0] & 0x1f) << ((r[0] & 0xe0) >> 5);
                    per = r[1];
                }
                if (rpt <= 0) {
                    break;
                }
                for (int j = 0; j < 6; j++) {
                    samp = (samp + ((bCoef[j] * zData[j][1]) >> 9)) & 0xffff;
                    samp = (samp + ((fCoef[j] * zData[j][0]) >> 8)) & 0xffff;
                    zData[j][1] = zData[j][0];
                    /* sp0256.h declares z_data int16_t: the uint16 filter
                     * state wraps to signed on store. */
                    zData[j][0] = (short) samp;
                }
                /* HIGH_QUALITY variant: limit(samp) << 2 into 16 bits */
                int s16 = (short) samp;
                out[oidx++ & SCBUF_MASK] = limit(s16) << 2;
            }
            outPos[0] = oidx;
            return i;
        }

        void regdec() {
            amp = (r[0] & 0x1f) << ((r[0] & 0xe0) >> 5);
            cnt = 0;
            per = r[1];
            for (int i = 0; i < 6; i++) {
                bCoef[i] = iq(r[2 + 2 * i]);
                fCoef[i] = iq(r[3 + 2 * i]);
            }
            interp = (r[14] | r[15]) != 0 ? 1 : 0;
        }

        void zero() {
            rpt = 0;
            cnt = 0;
            per = 0;
            rng = 1;
            amp = 0;
            interp = 0;
            java.util.Arrays.fill(fCoef, 0);
            java.util.Arrays.fill(bCoef, 0);
            for (int j = 0; j < 6; j++) {
                zData[j][0] = zData[j][1] = 0;
            }
            java.util.Arrays.fill(r, 0);
        }
    }

    /* ---------------- microsequencer data format ---------------- */

    private static int CR(int l, int s, int p, int d, int f, int c5, int ca) {
        return (l & 15)
                | ((s & 15) << 4)
                | ((p & 15) << 8)
                | ((d & 1) << 12)
                | ((f & 1) << 13)
                | ((c5 & 1) << 14)
                | ((ca & 1) << 15);
    }

    private static final int CR_DELTA = CR(0, 0, 0, 1, 0, 0, 0);
    private static final int CR_FIELD = CR(0, 0, 0, 0, 1, 0, 0);
    private static final int CR_CLR5 = CR(0, 0, 0, 0, 0, 1, 0);
    private static final int CR_CLRA = CR(0, 0, 0, 0, 0, 0, 1);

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

    /* Verbatim from SimCoupe's sp0256.cpp (data format control words). */
    private static final int[] DATAFMT = {
        /* OPCODE 1111: PAUSE */
        CR(0, 0, 0, 0, 0, 0, 1),
        /* OPCODE 0001: LOADALL */
        CR(8, 0, AM, 0, 0, 0, 1),
        CR(8, 0, PR, 0, 0, 0, 0),
        CR(8, 0, B0, 0, 0, 0, 0),
        CR(8, 0, F0, 0, 0, 0, 0),
        CR(8, 0, B1, 0, 0, 0, 0),
        CR(8, 0, F1, 0, 0, 0, 0),
        CR(8, 0, B2, 0, 0, 0, 0),
        CR(8, 0, F2, 0, 0, 0, 0),
        CR(8, 0, B3, 0, 0, 0, 0),
        CR(8, 0, F3, 0, 0, 0, 0),
        CR(8, 0, B4, 0, 0, 0, 0),
        CR(8, 0, F4, 0, 0, 0, 0),
        CR(8, 0, B5, 0, 0, 0, 0),
        CR(8, 0, F5, 0, 0, 0, 0),
        CR(8, 0, IA, 0, 0, 0, 0),
        CR(8, 0, IP, 0, 0, 0, 0),
        /* OPCODE 0100: LOAD_4, mode 00/01 */
        CR(6, 2, AM, 0, 0, 0, 1),
        CR(8, 0, PR, 0, 0, 0, 0),
        CR(4, 3, B3, 0, 0, 0, 0),
        CR(6, 2, F3, 0, 0, 0, 0),
        CR(7, 1, B4, 0, 0, 0, 0),
        CR(6, 2, F4, 0, 0, 0, 0),
        /* mode 01 only */
        CR(8, 0, B5, 0, 0, 0, 0),
        CR(8, 0, F5, 0, 0, 0, 0),
        /* mode 10/11 */
        CR(6, 2, AM, 0, 0, 0, 1),
        CR(8, 0, PR, 0, 0, 0, 0),
        CR(6, 1, B3, 0, 0, 0, 0),
        CR(7, 1, F3, 0, 0, 0, 0),
        CR(8, 0, B4, 0, 0, 0, 0),
        CR(8, 0, F4, 0, 0, 0, 0),
        /* mode 11 only */
        CR(8, 0, B5, 0, 0, 0, 0),
        CR(8, 0, F5, 0, 0, 0, 0),
        /* OPCODE 0110: SETMSB_6, mode 00 */
        CR(0, 0, 0, 0, 0, 1, 0),
        /* mode 00/01 */
        CR(6, 2, AM, 0, 0, 0, 0),
        CR(6, 2, F3, 0, 1, 0, 0),
        CR(6, 2, F4, 0, 1, 0, 0),
        /* mode 01 only */
        CR(8, 0, F5, 0, 1, 0, 0),
        /* mode 10 */
        CR(0, 0, 0, 0, 0, 1, 0),
        /* mode 10/11 */
        CR(6, 2, AM, 0, 0, 0, 0),
        CR(7, 1, F3, 0, 1, 0, 0),
        CR(8, 0, F4, 0, 1, 0, 0),
        /* mode 11 only */
        CR(8, 0, F5, 0, 1, 0, 0),
        /* 43, 44 unused */
        0,
        0,
        /* OPCODE 1001: DELTA_9, mode 00/01 */
        CR(4, 2, AM, 1, 0, 0, 0),
        CR(5, 0, PR, 1, 0, 0, 0),
        CR(3, 4, B0, 1, 0, 0, 0),
        CR(3, 3, F0, 1, 0, 0, 0),
        CR(3, 4, B1, 1, 0, 0, 0),
        CR(3, 3, F1, 1, 0, 0, 0),
        CR(3, 4, B2, 1, 0, 0, 0),
        CR(3, 3, F2, 1, 0, 0, 0),
        CR(3, 3, B3, 1, 0, 0, 0),
        CR(4, 2, F3, 1, 0, 0, 0),
        CR(4, 1, B4, 1, 0, 0, 0),
        CR(4, 2, F4, 1, 0, 0, 0),
        /* mode 01 only */
        CR(5, 0, B5, 1, 0, 0, 0),
        CR(5, 0, F5, 1, 0, 0, 0),
        /* mode 10/11 */
        CR(4, 2, AM, 1, 0, 0, 0),
        CR(5, 0, PR, 1, 0, 0, 0),
        CR(4, 1, B0, 1, 0, 0, 0),
        CR(4, 2, F0, 1, 0, 0, 0),
        CR(4, 1, B1, 1, 0, 0, 0),
        CR(4, 2, F1, 1, 0, 0, 0),
        CR(4, 1, B2, 1, 0, 0, 0),
        CR(4, 2, F2, 1, 0, 0, 0),
        CR(4, 1, B3, 1, 0, 0, 0),
        CR(5, 1, F3, 1, 0, 0, 0),
        CR(5, 0, B4, 1, 0, 0, 0),
        CR(5, 0, F4, 1, 0, 0, 0),
        /* mode 11 only */
        CR(5, 0, B5, 1, 0, 0, 0),
        CR(5, 0, F5, 1, 0, 0, 0),
        /* OPCODE 1010: SETMSB_A, mode 00 */
        CR(0, 0, 0, 0, 0, 1, 0),
        /* mode 00/01 */
        CR(6, 2, AM, 0, 0, 0, 0),
        CR(5, 3, F0, 0, 1, 0, 0),
        CR(5, 3, F1, 0, 1, 0, 0),
        CR(5, 3, F2, 0, 1, 0, 0),
        /* mode 10 */
        CR(0, 0, 0, 0, 0, 1, 0),
        /* mode 10/11 */
        CR(6, 2, AM, 0, 0, 0, 0),
        CR(6, 2, F0, 0, 1, 0, 0),
        CR(6, 2, F1, 0, 1, 0, 0),
        CR(6, 2, F2, 0, 1, 0, 0),
        /* OPCODE 0010/1100: LOAD_2/LOAD_C, mode 00 */
        CR(6, 2, AM, 0, 0, 0, 1),
        CR(8, 0, PR, 0, 0, 0, 0),
        CR(3, 4, B0, 0, 0, 0, 0),
        CR(5, 3, F0, 0, 0, 0, 0),
        CR(3, 4, B1, 0, 0, 0, 0),
        CR(5, 3, F1, 0, 0, 0, 0),
        CR(3, 4, B2, 0, 0, 0, 0),
        CR(5, 3, F2, 0, 0, 0, 0),
        CR(4, 3, B3, 0, 0, 0, 0),
        CR(6, 2, F3, 0, 0, 0, 0),
        CR(7, 1, B4, 0, 0, 0, 0),
        CR(6, 2, F4, 0, 0, 0, 0),
        /* LOAD_2 only */
        CR(5, 0, IA, 0, 0, 0, 0),
        CR(5, 0, IP, 0, 0, 0, 0),
        /* mode 10 */
        CR(6, 2, AM, 0, 0, 0, 1),
        CR(8, 0, PR, 0, 0, 0, 0),
        CR(6, 1, B0, 0, 0, 0, 0),
        CR(6, 2, F0, 0, 0, 0, 0),
        CR(6, 1, B1, 0, 0, 0, 0),
        CR(6, 2, F1, 0, 0, 0, 0),
        CR(6, 1, B2, 0, 0, 0, 0),
        CR(6, 2, F2, 0, 0, 0, 0),
        CR(6, 1, B3, 0, 0, 0, 0),
        CR(7, 1, F3, 0, 0, 0, 0),
        CR(8, 0, B4, 0, 0, 0, 0),
        CR(8, 0, F4, 0, 0, 0, 0),
        /* LOAD_2 only */
        CR(5, 0, IA, 0, 0, 0, 0),
        CR(5, 0, IP, 0, 0, 0, 0),
        /* OPCODE 1101: DELTA_D, mode 00/01 */
        CR(4, 2, AM, 1, 0, 0, 0),
        CR(5, 0, PR, 1, 0, 0, 0),
        CR(3, 3, B3, 1, 0, 0, 0),
        CR(4, 2, F3, 1, 0, 0, 0),
        CR(4, 1, B4, 1, 0, 0, 0),
        CR(4, 2, F4, 1, 0, 0, 0),
        /* mode 01 only */
        CR(5, 0, B5, 1, 0, 0, 0),
        CR(5, 0, F5, 1, 0, 0, 0),
        /* mode 10/11 */
        CR(4, 2, AM, 1, 0, 0, 0),
        CR(5, 0, PR, 1, 0, 0, 0),
        CR(4, 1, B3, 1, 0, 0, 0),
        CR(5, 1, F3, 1, 0, 0, 0),
        CR(5, 0, B4, 1, 0, 0, 0),
        CR(5, 0, F4, 1, 0, 0, 0),
        /* mode 11 only */
        CR(5, 0, B5, 1, 0, 0, 0),
        CR(5, 0, F5, 1, 0, 0, 0),
        /* OPCODE 1110: LOAD_E */
        CR(6, 2, AM, 0, 0, 0, 0),
        CR(8, 0, PR, 0, 0, 0, 0),
        /* OPCODE 0010/1100: LOAD_2/LOAD_C, mode 01 */
        CR(6, 2, AM, 0, 0, 0, 1),
        CR(8, 0, PR, 0, 0, 0, 0),
        CR(3, 4, B0, 0, 0, 0, 0),
        CR(5, 3, F0, 0, 0, 0, 0),
        CR(3, 4, B1, 0, 0, 0, 0),
        CR(5, 3, F1, 0, 0, 0, 0),
        CR(3, 4, B2, 0, 0, 0, 0),
        CR(5, 3, F2, 0, 0, 0, 0),
        CR(4, 3, B3, 0, 0, 0, 0),
        CR(6, 2, F3, 0, 0, 0, 0),
        CR(7, 1, B4, 0, 0, 0, 0),
        CR(6, 2, F4, 0, 0, 0, 0),
        CR(8, 0, B5, 0, 0, 0, 0),
        CR(8, 0, F5, 0, 0, 0, 0),
        /* LOAD_2 only */
        CR(5, 0, IA, 0, 0, 0, 0),
        CR(5, 0, IP, 0, 0, 0, 0),
        /* mode 11 */
        CR(6, 2, AM, 0, 0, 0, 1),
        CR(8, 0, PR, 0, 0, 0, 0),
        CR(6, 1, B0, 0, 0, 0, 0),
        CR(6, 2, F0, 0, 0, 0, 0),
        CR(6, 1, B1, 0, 0, 0, 0),
        CR(6, 2, F1, 0, 0, 0, 0),
        CR(6, 1, B2, 0, 0, 0, 0),
        CR(6, 2, F2, 0, 0, 0, 0),
        CR(6, 1, B3, 0, 0, 0, 0),
        CR(7, 1, F3, 0, 0, 0, 0),
        CR(8, 0, B4, 0, 0, 0, 0),
        CR(8, 0, F4, 0, 0, 0, 0),
        CR(8, 0, B5, 0, 0, 0, 0),
        CR(8, 0, F5, 0, 0, 0, 0),
        /* LOAD_2 only */
        CR(5, 0, IA, 0, 0, 0, 0),
        CR(5, 0, IP, 0, 0, 0, 0),
        /* OPCODE 0011/0101: SETMSB_3/SETMSB_5, mode 00 */
        CR(0, 0, 0, 0, 0, 1, 0),
        /* mode 00/01 */
        CR(6, 2, AM, 0, 0, 0, 0),
        CR(8, 0, PR, 0, 0, 0, 0),
        CR(5, 3, F0, 0, 1, 0, 0),
        CR(5, 3, F1, 0, 1, 0, 0),
        CR(5, 3, F2, 0, 1, 0, 0),
        /* SETMSB_3 only */
        CR(5, 0, IA, 0, 0, 0, 0),
        CR(5, 0, IP, 0, 0, 0, 0),
        /* mode 10 */
        CR(0, 0, 0, 0, 0, 1, 0),
        /* mode 10/11 */
        CR(6, 2, AM, 0, 0, 0, 0),
        CR(8, 0, PR, 0, 0, 0, 0),
        CR(6, 2, F0, 0, 1, 0, 0),
        CR(6, 2, F1, 0, 1, 0, 0),
        CR(6, 2, F2, 0, 1, 0, 0),
        /* SETMSB_3 only */
        CR(5, 0, IA, 0, 0, 0, 0),
        CR(5, 0, IP, 0, 0, 0, 0)
    };

    /* idx table: [opcode][mode] pairs of (start,end) into DATAFMT. */
    private static final int[] DF_IDX = {
        /* 0000 */ -1, -1, -1, -1, -1, -1, -1, -1,
        /* 1000 */ -1, -1, -1, -1, -1, -1, -1, -1,
        /* 0100 */ 17, 22, 17, 24, 25, 30, 25, 32,
        /* 1100 */ 83, 94, 129, 142, 97, 108, 145, 158,
        /* 0010 */ 83, 96, 129, 144, 97, 110, 145, 160,
        /* 1010 */ 73, 77, 74, 77, 78, 82, 79, 82,
        /* 0110 */ 33, 36, 34, 37, 38, 41, 39, 42,
        /* 1110 */ 127, 128, 127, 128, 127, 128, 127, 128,
        /* 0001 */ 1, 14, 1, 16, 1, 14, 1, 16,
        /* 1001 */ 45, 56, 45, 58, 59, 70, 59, 72,
        /* 0101 */ 161, 166, 162, 166, 169, 174, 170, 174,
        /* 1101 */ 111, 116, 111, 118, 119, 124, 119, 126,
        /* 0011 */ 161, 168, 162, 168, 169, 176, 170, 176,
        /* 1011 */ -1, -1, -1, -1, -1, -1, -1, -1,
        /* 0111 */ -1, -1, -1, -1, -1, -1, -1, -1,
        /* 1111 */ 0, 0, 0, 0, 0, 0, 0, 0
    };

    /* ---------------- device state ---------------- */

    private final byte[] rom = new byte[0x10000];
    private boolean silent = true;
    private final int[] scratch = new int[SCBUF_SIZE];
    private int scHead, scTail;
    private final Lpc12 filt = new Lpc12();
    private int lrq = 0x8000; /* != 0 when a load can be accepted */
    private int ald; /* address-load latch, <0 none */
    private int pc, stack;
    private boolean fifoSel;
    private boolean halted = true;
    private int mode, page = 0x1000 << 3;
    private int fifoHead, fifoTail, fifoBitp;
    private final int[] fifo = new int[64];

    /* resampling window */
    private final int rate; /* host sample rate */
    private final int[] window;
    private int windSum, windPtr, sampleFrc;

    /* pending emissions from the scratch sample being resampled */
    private final int[] emitBuf;
    private int emitLen, emitPos;

    public SP0256(int sampleRate) {
        this(sampleRate, 4000000, 64, 400);
    }

    public SP0256(int sampleRate, int clockHz) {
        this(sampleRate, clockHz, 1, 312);
    }

    private SP0256(int sampleRate, int clockHz, int batch, int divider) {
        if (sampleRate <= 0 || clockHz < 2000000 || clockHz > 5000000)
            throw new IllegalArgumentException("SP0256 sample rate / clock");
        chipClock = clockHz;
        synthesisBatch = batch;
        clocksPerSample = divider;
        emitBuf =
                new int[(int) (((long) sampleRate * clocksPerSample + clockHz - 1) / clockHz) + 1];
        rate = sampleRate;
        int wind = rate > 10000 ? rate / 5000 + 3 : 20000 / rate + 1;
        if (wind < 1) {
            wind = 1;
        }
        window = new int[wind];
        filt.rng = 1;
        halted = true;
        filt.rpt = -1;
    }

    public void loadRom(int baseAddr, byte[] data) {
        System.arraycopy(data, 0, rom, baseAddr, Math.min(data.length, rom.length - baseAddr));
        reset();
    }

    public void reset() {
        fifoHead = fifoTail = fifoBitp = 0;
        filt.zero();
        halted = true;
        filt.rpt = -1;
        filt.rng = 1;
        lrq = 0x8000;
        ald = 0;
        pc = 0;
        stack = 0;
        fifoSel = false;
        mode = 0;
        page = 0x1000 << 3;
        silent = true;
        scHead = scTail = 0;
        windSum = windPtr = sampleFrc = 0;
        java.util.Arrays.fill(window, 0);
        emitLen = emitPos = 0;
    }

    /** LRQ status (0x8000 = ready), as SimCoupe's spb640_r(0). */
    public boolean isStandby() {
        return halted && lrq != 0;
    }

    public int lrq() {
        return lrq;
    }

    /** ALD data write (VoiceBox port write, SimCoupe's ald_w). */
    public void aldWrite(int data) {
        if (lrq == 0) {
            return; /* busy: drop the write */
        }
        if (halted) {
            // Idle filler is not a running allophone. Wake the sequencer at
            // the next sample instead of waiting out its synthetic noise
            // period (up to 6.4 ms). The SSA-1 driver probes LRQ immediately
            // after its initial PA5 and detects that artificial delay.
            filt.rpt = 0;
            scHead = scTail = 0;
            emitLen = emitPos = 0;
        }
        lrq = 0;
        ald = (data & 0xff) << 4;
    }

    private int getb(int len) {
        int data;
        if (fifoSel) {
            int d0 = fifo[fifoTail & 63];
            int d1 = fifo[(fifoTail + 1) & 63];
            data = ((d1 << 10) | d0) >>> fifoBitp;
            fifoBitp += len;
            if (fifoBitp >= 10) {
                fifoTail++;
                fifoBitp -= 10;
            }
        } else {
            int idx0 = pc >> 3, idx1 = (pc + 8) >> 3;
            int d0 = rom[idx0 & 0xffff] & 0xff;
            int d1 = rom[idx1 & 0xffff] & 0xff;
            data = ((d1 << 8) | d0) >>> (pc & 7);
            pc += len;
        }
        return data & ((1 << len) - 1);
    }

    /** Microsequencer: runs until the filter becomes busy again. */
    private void micro() {
        while (filt.rpt <= 0) {
            if (halted && lrq == 0) {
                pc = ald | (0x1000 << 3);
                fifoSel = false;
                halted = false;
                lrq = 0x8000;
                ald = 0;
                java.util.Arrays.fill(filt.r, 0);
            }
            if (halted) {
                filt.rpt = 1;
                lrq = 0x8000;
                ald = 0;
                java.util.Arrays.fill(filt.r, 0);
                return;
            }

            int immed4 = getb(4);
            int opcode = getb(4);
            int repeat = 0;
            boolean ctrlXfer = false;

            switch (opcode) {
                case 0x0:
                    {
                        /* RTS / SETPAGE */
                        if (immed4 != 0) {
                            page = Integer.reverse(immed4) >>> 13;
                        } else {
                            int btrg = stack;
                            stack = 0;
                            if (btrg == 0) {
                                halted = true;
                                pc = 0;
                            } else {
                                pc = btrg;
                            }
                            ctrlXfer = true;
                        }
                        break;
                    }
                case 0xe: /* JMP / JSR */
                case 0xd:
                    {
                        int btrg =
                                page
                                        | (Integer.reverse(immed4) >>> 17)
                                        | (Integer.reverse(getb(8)) >>> 21);
                        ctrlXfer = true;
                        if (opcode == 0xd) {
                            stack = (pc + 7) & ~7;
                        }
                        pc = btrg;
                        break;
                    }
                case 0x1:
                    {
                        /* SETMODE */
                        mode = ((immed4 & 8) >> 2) | (immed4 & 4) | ((immed4 & 3) << 4);
                        break;
                    }
                default:
                    {
                        repeat = immed4 | (mode & 0x30);
                        break;
                    }
            }
            if (opcode != 1) {
                mode &= 0xf;
            }

            if (ctrlXfer) {
                fifoSel = pc == FIFO_ADDR;
                if (fifoSel && fifoBitp != 0) {
                    if (fifoTail < fifoHead) {
                        fifoTail++;
                    }
                    fifoBitp = 0;
                }
                continue;
            }

            if (repeat == 0) {
                continue;
            }

            filt.rpt = repeat + 1;

            int i = (opcode << 3) | (mode & 6);
            int idx0 = DF_IDX[i];
            int idx1 = DF_IDX[i + 1];

            for (i = idx0; i <= idx1; i++) {
                int cr = DATAFMT[i];
                int len = cr & 15;
                int shf = (cr >> 4) & 15;
                int prm = (cr >> 8) & 15;
                boolean clra = (cr & CR_CLRA) != 0;
                boolean clr5 = (cr & CR_CLR5) != 0;
                boolean delta = (cr & CR_DELTA) != 0;
                boolean field = (cr & CR_FIELD) != 0;

                if (clra) {
                    java.util.Arrays.fill(filt.r, 0);
                    silent = true;
                }
                if (clr5) {
                    filt.r[B5] = filt.r[F5] = 0;
                }
                if (len == 0) {
                    continue;
                }

                /* int8_t value semantics: getb result truncates to a byte */
                int value = (byte) getb(len);
                if (delta) {
                    if ((value & (1 << (len - 1))) != 0) {
                        value |= -1 << len;
                    }
                    value = (byte) value; /* int8 truncation */
                }
                value = (byte) (value << shf); /* int8 << shift */

                silent = false;

                if (field) {
                    filt.r[prm] &= (1 << shf) - 1; /* clear old bits */
                    filt.r[prm] = (filt.r[prm] | value) & 0xff;
                    continue;
                }
                if (delta) {
                    filt.r[prm] = (filt.r[prm] + value) & 0xff;
                    continue;
                }
                filt.r[prm] = value & 0xff;
            }

            if (opcode == 0xf) {
                /* PAUSE */
                silent = true;
                filt.r[1] = PER_PAUSE;
            }
            filt.regdec();
            break;
        }
    }

    /** SimCoupe's inner synthesis loop: renders ~length scratch samples. */
    private void synthesize(int length) {
        int didSamp = 0;
        if (length <= 0) {
            return;
        }
        do {
            if (filt.rpt <= 0) {
                micro();
            }
            int doSamp = length - didSamp;
            if (scHead + doSamp - scTail > SCBUF_SIZE) {
                doSamp = scTail + SCBUF_SIZE - scHead;
            }
            if (doSamp == 0) {
                break;
            }
            if (silent && filt.rpt <= 0) {
                for (int x = 0; x < doSamp; x++) {
                    scratch[(scHead + x) & SCBUF_MASK] = 0;
                }
                scHead += doSamp;
                didSamp += doSamp;
            } else {
                int[] h = {scHead};
                didSamp += filt.update(doSamp, scratch, h);
                scHead = h[0];
            }
            scHead &= SCBUF_MASK;
        } while (filt.rpt >= 0 && didSamp < length);
    }

    /**
     * Pulls one audio sample at the host sample rate. The 10 kHz scratch stream is resampled with
     * SimCoupe's moving-average window filter.
     */
    public int nextSample() {
        for (; ; ) {
            if (emitPos < emitLen) {
                return emitBuf[emitPos++];
            }
            if (scTail != scHead) {
                int s = scratch[scTail];
                scTail = (scTail + 1) & SCBUF_MASK;
                sampleFrc += (int) ((long) rate * clocksPerSample);
                emitLen = emitPos = 0;
                while (sampleFrc > chipClock) {
                    sampleFrc -= chipClock;
                    int ws = s;
                    if (rate >= 10000) {
                        windSum -= window[windPtr];
                        window[windPtr++] = s;
                        if (windPtr >= window.length) {
                            windPtr = 0;
                        }
                        windSum += s;
                        ws = windSum / window.length;
                    }
                    emitBuf[emitLen++] = ws;
                }
            } else {
                synthesize(synthesisBatch);
            }
        }
    }
}
