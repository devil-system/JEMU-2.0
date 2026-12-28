/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      YM2612 (OPN2) FM Synthesis Sound Chip Used in the Sega Mega Drive / Genesis.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.sound;

import jemu.core.device.*;

/**
 * YM2612 (OPN2) FM Synthesis Sound Chip Used in the Sega Mega Drive / Genesis
 *
 * @author JEMU Team
 */
public class YM2612 extends SoundDevice implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    // =========================================================================
    // Constants
    // =========================================================================

    public static final int NUM_CHANNELS = 6;
    public static final int NUM_OPERATORS = 4;

    private static final int CLOCK_DIVIDER = 6;
    private static final int FM_TIMER_DIVIDER = 24;
    private static final int EG_DIVIDER = 3;

    private static final int SINE_TABLE_SIZE = 256;
    private static final int EXP_TABLE_SIZE = 256;

    private static final int EG_ATTACK = 0;
    private static final int EG_DECAY = 1;
    private static final int EG_SUSTAIN = 2;
    private static final int EG_RELEASE = 3;

    private static final int ATTENUATION_MASK = 0x03FF;
    private static final int MAX_ATTENUATION = ATTENUATION_MASK;

    private static final int SSG_ATTENUATION_THRESHOLD = 0x200;

    private static final int PHASE_COUNTER_MASK = 0xFFFFF;
    private static final int SHIFTED_F_NUM_MASK = 0x1FFFF;

    private static final int OUTPUT_BITS = 14;
    private static final int MAX_OUTPUT = (1 << (OUTPUT_BITS - 1)) - 1;
    private static final int MIN_OUTPUT = -(1 << (OUTPUT_BITS - 1));

    private static final int[] SLOT_ORDER = {0, 2, 1, 3};

    // =========================================================================
    // Attenuation increment table (hardware-accurate)
    // =========================================================================

    private static final int[][] ATTENUATION_INCREMENTS = {
        {0, 0, 0, 0, 0, 0, 0, 0},
        {0, 0, 0, 0, 0, 0, 0, 0},
        {0, 1, 0, 1, 0, 1, 0, 1},
        {0, 1, 0, 1, 0, 1, 0, 1},
        {0, 1, 0, 1, 0, 1, 0, 1},
        {0, 1, 0, 1, 0, 1, 0, 1},
        {0, 1, 1, 1, 0, 1, 1, 1},
        {0, 1, 1, 1, 0, 1, 1, 1},
        {0, 1, 0, 1, 0, 1, 0, 1},
        {0, 1, 0, 1, 1, 1, 0, 1},
        {0, 1, 1, 1, 0, 1, 1, 1},
        {0, 1, 1, 1, 1, 1, 1, 1},
        {0, 1, 0, 1, 0, 1, 0, 1},
        {0, 1, 0, 1, 1, 1, 0, 1},
        {0, 1, 1, 1, 0, 1, 1, 1},
        {0, 1, 1, 1, 1, 1, 1, 1},
        {0, 1, 0, 1, 0, 1, 0, 1},
        {0, 1, 0, 1, 1, 1, 0, 1},
        {0, 1, 1, 1, 0, 1, 1, 1},
        {0, 1, 1, 1, 1, 1, 1, 1},
        {0, 1, 0, 1, 0, 1, 0, 1},
        {0, 1, 0, 1, 1, 1, 0, 1},
        {0, 1, 1, 1, 0, 1, 1, 1},
        {0, 1, 1, 1, 1, 1, 1, 1},
        {0, 1, 0, 1, 0, 1, 0, 1},
        {0, 1, 0, 1, 1, 1, 0, 1},
        {0, 1, 1, 1, 0, 1, 1, 1},
        {0, 1, 1, 1, 1, 1, 1, 1},
        {0, 1, 0, 1, 0, 1, 0, 1},
        {0, 1, 0, 1, 1, 1, 0, 1},
        {0, 1, 1, 1, 0, 1, 1, 1},
        {0, 1, 1, 1, 1, 1, 1, 1},
        {0, 1, 0, 1, 0, 1, 0, 1},
        {0, 1, 0, 1, 1, 1, 0, 1},
        {0, 1, 1, 1, 0, 1, 1, 1},
        {0, 1, 1, 1, 1, 1, 1, 1},
        {0, 1, 0, 1, 0, 1, 0, 1},
        {0, 1, 0, 1, 1, 1, 0, 1},
        {0, 1, 1, 1, 0, 1, 1, 1},
        {0, 1, 1, 1, 1, 1, 1, 1},
        {0, 1, 0, 1, 0, 1, 0, 1},
        {0, 1, 0, 1, 1, 1, 0, 1},
        {0, 1, 1, 1, 0, 1, 1, 1},
        {0, 1, 1, 1, 1, 1, 1, 1},
        {0, 1, 0, 1, 0, 1, 0, 1},
        {0, 1, 0, 1, 1, 1, 0, 1},
        {0, 1, 1, 1, 0, 1, 1, 1},
        {0, 1, 1, 1, 1, 1, 1, 1},
        {1, 1, 1, 1, 1, 1, 1, 1},
        {1, 1, 1, 2, 1, 1, 1, 2},
        {1, 2, 1, 2, 1, 2, 1, 2},
        {1, 2, 2, 2, 1, 2, 2, 2},
        {2, 2, 2, 2, 2, 2, 2, 2},
        {2, 2, 2, 4, 2, 2, 2, 4},
        {2, 4, 2, 4, 2, 4, 2, 4},
        {2, 4, 4, 4, 2, 4, 4, 4},
        {4, 4, 4, 4, 4, 4, 4, 4},
        {4, 4, 4, 8, 4, 4, 4, 8},
        {4, 8, 4, 8, 4, 8, 4, 8},
        {4, 8, 8, 8, 4, 8, 8, 8},
        {8, 8, 8, 8, 8, 8, 8, 8},
        {8, 8, 8, 8, 8, 8, 8, 8},
        {8, 8, 8, 8, 8, 8, 8, 8},
        {8, 8, 8, 8, 8, 8, 8, 8},
    };

    // =========================================================================
    // Detune table
    // =========================================================================

    private static final int[][] DETUNE_TABLE = {
        {0, 0, 1, 2}, {0, 0, 1, 2}, {0, 0, 1, 2}, {0, 0, 1, 2},
        {0, 1, 2, 2}, {0, 1, 2, 3}, {0, 1, 2, 3}, {0, 1, 2, 3},
        {0, 1, 2, 4}, {0, 1, 3, 4}, {0, 1, 3, 4}, {0, 1, 3, 5},
        {0, 2, 4, 5}, {0, 2, 4, 6}, {0, 2, 4, 6}, {0, 2, 5, 7},
        {0, 2, 5, 8}, {0, 3, 6, 8}, {0, 3, 6, 9}, {0, 3, 7, 10},
        {0, 4, 8, 11}, {0, 4, 8, 12}, {0, 4, 9, 13}, {0, 5, 10, 14},
        {0, 5, 11, 16}, {0, 6, 12, 17}, {0, 6, 13, 19}, {0, 7, 14, 20},
        {0, 8, 16, 22}, {0, 8, 16, 22}, {0, 8, 16, 22}, {0, 8, 16, 22},
    };

    // =========================================================================
    // LFO tables
    // =========================================================================

    private static final int[][] LFO_FM_INCREMENT_TABLE = {
        {0, 0, 0, 0, 0, 0, 0, 0},
        {0, 0, 0, 0, 4, 4, 4, 4},
        {0, 0, 0, 4, 4, 4, 8, 8},
        {0, 0, 4, 4, 8, 8, 12, 12},
        {0, 0, 4, 8, 8, 8, 12, 16},
        {0, 0, 8, 12, 16, 16, 20, 24},
        {0, 0, 16, 24, 32, 32, 40, 48},
        {0, 0, 32, 48, 64, 64, 80, 96},
    };

    private static final int[] LFO_DIVIDERS = {108, 77, 71, 67, 62, 44, 8, 5};

    // =========================================================================
    // Static lookup tables
    // =========================================================================

    private static final int[] sineTable = new int[SINE_TABLE_SIZE];
    private static final int[] expTable = new int[EXP_TABLE_SIZE];

    static {
        buildSineTable();
        buildExpTable();
    }

    private static void buildSineTable() {
        for (int i = 0; i < SINE_TABLE_SIZE; i++) {
            double phase = ((i * 2 + 1) * Math.PI) / (SINE_TABLE_SIZE * 4);
            double sinVal = Math.sin(phase);
            double logSin = -Math.log(sinVal) / Math.log(2.0);
            sineTable[i] = (int) (logSin * 256.0 + 0.5);
        }
    }

    private static void buildExpTable() {
        for (int i = 0; i < EXP_TABLE_SIZE; i++) {
            double value = Math.pow(2.0, -((double) i + 1.0) / EXP_TABLE_SIZE);
            expTable[i] = (int) (value * 2048.0 + 0.5);
        }
    }

    private static int computeKeyCode(int fNumber, int block) {
        int f11 = (fNumber >> 10) & 1;
        int f10 = (fNumber >> 9) & 1;
        int f9 = (fNumber >> 8) & 1;
        int f8 = (fNumber >> 7) & 1;
        int low =
                ((f11 != 0 && (f10 != 0 || f9 != 0 || f8 != 0))
                                || (f11 == 0 && f10 != 0 && f9 != 0 && f8 != 0))
                        ? 1
                        : 0;
        return (block << 2) | (f11 << 1) | low;
    }

    private static int lfoFrequencyModulation(int lfoCounter, int fmSensitivity, int fNumber) {
        if (fmSensitivity == 0) return fNumber << 1;

        int fmTableIdx =
                ((lfoCounter & 0x20) != 0)
                        ? (0x1F - (lfoCounter & 0x1F)) >> 2
                        : (lfoCounter & 0x1F) >> 2;

        int rawIncrement = LFO_FM_INCREMENT_TABLE[fmSensitivity][fmTableIdx];
        int fmIncrement = 0;
        for (int i = 4; i < 11; i++) {
            fmIncrement += ((fNumber >> i) & 1) * (rawIncrement >> (10 - i));
        }

        return ((lfoCounter & 0x40) != 0)
                ? ((fNumber << 1) - fmIncrement) & 0xFFF
                : ((fNumber << 1) + fmIncrement) & 0xFFF;
    }

    private static int lfoAmplitudeModulation(int lfoCounter, int amSensitivity) {
        int amAttenuation =
                ((lfoCounter & 0x40) != 0) ? lfoCounter & 0x3F : 0x3F - (lfoCounter & 0x3F);
        amAttenuation <<= 1;

        switch (amSensitivity) {
            case 1:
                return amAttenuation >> 3;
            case 2:
                return amAttenuation >> 1;
            case 3:
                return amAttenuation;
            default:
                return 0;
        }
    }

    // =========================================================================
    // Operator class
    // =========================================================================

    public class Operator {
        int fNumber, block, multiple, detune;
        int phaseCounter, phaseOutput;
        int egPhase, attenuation, totalLevel, sustainLevel;
        int attackRate, decayRate, sustainRate, releaseRate;
        int keyScale, keyScaleRate, amEnable;
        boolean ssgEnabled, ssgAttack, ssgAlternate, ssgHold, ssgInvertOutput;
        int fbOut0, fbOut1;
        int currOutput;

        int egDivider, egCycleCount;

        Operator() {
            reset();
        }

        void reset() {
            fNumber = 0;
            block = 0;
            multiple = 0;
            detune = 0;
            phaseCounter = 0;
            phaseOutput = 0;

            egPhase = EG_RELEASE;
            attenuation = MAX_ATTENUATION;
            totalLevel = 0;
            sustainLevel = 0;
            attackRate = 0;
            decayRate = 0;
            sustainRate = 0;
            releaseRate = 0;
            keyScale = 0;
            keyScaleRate = 0;
            amEnable = 0;

            ssgEnabled = false;
            ssgAttack = false;
            ssgAlternate = false;
            ssgHold = false;
            ssgInvertOutput = false;

            fbOut0 = 0;
            fbOut1 = 0;
            currOutput = 0;

            egDivider = EG_DIVIDER;
            egCycleCount = 1;
        }

        boolean isKeyOn() {
            return egPhase != EG_RELEASE;
        }

        void updateKeyScaleRate() {
            keyScaleRate = computeKeyCode(fNumber, block) >> (3 - keyScale);
        }

        void writeSsgRegister(int value) {
            ssgEnabled = (value & 0x08) != 0;
            ssgAttack = (value & 0x04) != 0;
            ssgAlternate = (value & 0x02) != 0;
            ssgHold = (value & 0x01) != 0;
        }

        void keyOnEvent() {
            if (isKeyOn()) return;

            int rate = 2 * attackRate + keyScaleRate;
            if (rate >= 62) {
                egPhase = EG_DECAY;
                attenuation = 0;
            } else {
                egPhase = EG_ATTACK;
            }

            phaseCounter = 0;
            ssgInvertOutput = false;
        }

        void keyOffEvent() {
            if (!isKeyOn()) return;

            if (ssgEnabled && ssgInvertOutput != ssgAttack) {
                attenuation = (SSG_ATTENUATION_THRESHOLD - attenuation) & ATTENUATION_MASK;
            }
            egPhase = EG_RELEASE;
        }

        void clockPhase(int lfoCounter, int fmSensitivity) {
            int modulatedFnum = lfoFrequencyModulation(lfoCounter, fmSensitivity, fNumber);
            int shiftedFnum = (modulatedFnum << block) >> 2;

            int detuneIncrement = DETUNE_TABLE[computeKeyCode(fNumber, block)][detune & 3];
            int detunedFnum =
                    ((detune & 4) != 0)
                            ? (shiftedFnum - detuneIncrement) & SHIFTED_F_NUM_MASK
                            : (shiftedFnum + detuneIncrement) & SHIFTED_F_NUM_MASK;

            int phaseIncrement = (multiple == 0) ? detunedFnum >> 1 : detunedFnum * multiple;
            phaseCounter = (phaseCounter + phaseIncrement) & PHASE_COUNTER_MASK;
            phaseOutput = (phaseCounter >> 10) & 0x3FF;
        }

        void clockEnvelope() {
            if (ssgEnabled) ssgClock();
            if (--egDivider == 0) {
                egDivider = EG_DIVIDER;
                envelopeClock();
            }
        }

        private void envelopeClock() {
            egCycleCount++;
            egCycleCount = (egCycleCount & 0xFFF) + (egCycleCount >> 12);

            int sl = (sustainLevel == 15) ? (MAX_ATTENUATION >> 5) << 5 : sustainLevel << 5;

            if (egPhase == EG_ATTACK && attenuation == 0) egPhase = EG_DECAY;
            if (egPhase == EG_DECAY && attenuation >= sl) egPhase = EG_SUSTAIN;

            int r;
            switch (egPhase) {
                case EG_ATTACK:
                    r = attackRate;
                    break;
                case EG_DECAY:
                    r = decayRate;
                    break;
                case EG_SUSTAIN:
                    r = sustainRate;
                    break;
                case EG_RELEASE:
                    r = (releaseRate << 1) | 1;
                    break;
                default:
                    r = 0;
                    break;
            }

            int rate = (r == 0) ? 0 : Math.min(63, 2 * r + keyScaleRate);
            int updateShift = Math.max(0, 11 - (rate >> 2));

            if ((egCycleCount & ((1 << updateShift) - 1)) == 0) {
                int increment = ATTENUATION_INCREMENTS[rate][(egCycleCount >> updateShift) & 7];

                switch (egPhase) {
                    case EG_ATTACK:
                        if (rate <= 61) {
                            // wrapping_add( wrapping_mul(!attenuation, increment) >> 4 )
                            // In Rust u16: !attenuation for a 10-bit value gives 0xFFFF -
                            // attenuation
                            // But the reference uses u16 wrapping arithmetic.
                            // We replicate: attenuation (u16) + ((!attenuation as u16) * increment)
                            // >> 4
                            int notAtt = ((~attenuation) & 0xFFFF); // u16 NOT
                            int step = (notAtt * increment) & 0xFFFF; // u16 wrapping mul
                            step = step >> 4;
                            attenuation = (attenuation + step) & ATTENUATION_MASK;
                        }
                        break;
                    case EG_DECAY:
                    case EG_SUSTAIN:
                    case EG_RELEASE:
                        if (ssgEnabled) {
                            if (attenuation < SSG_ATTENUATION_THRESHOLD) {
                                attenuation =
                                        Math.min(MAX_ATTENUATION, attenuation + 4 * increment);
                            }
                        } else {
                            attenuation = Math.min(MAX_ATTENUATION, attenuation + increment);
                        }
                        break;
                }
            }
        }

        private void ssgClock() {
            if (attenuation < SSG_ATTENUATION_THRESHOLD) return;

            if (ssgAlternate) {
                if (ssgHold) {
                    ssgInvertOutput = true;
                } else {
                    ssgInvertOutput = !ssgInvertOutput;
                }
            }

            if (!ssgAlternate && !ssgHold) {
                phaseCounter = 0;
            }

            if ((egPhase == EG_DECAY || egPhase == EG_SUSTAIN) && !ssgHold) {
                if (2 * attackRate + keyScaleRate >= 62) {
                    attenuation = 0;
                    egPhase = EG_DECAY;
                } else {
                    egPhase = EG_ATTACK;
                }
            } else if (egPhase == EG_RELEASE
                    || (egPhase != EG_ATTACK && ssgInvertOutput == ssgAttack)) {
                attenuation = MAX_ATTENUATION;
            }
        }

        int currentAttenuation() {
            int att =
                    (ssgEnabled && egPhase != EG_RELEASE && ssgInvertOutput != ssgAttack)
                            ? (SSG_ATTENUATION_THRESHOLD - attenuation) & ATTENUATION_MASK
                            : attenuation;
            return Math.min(MAX_ATTENUATION, att + (totalLevel << 3));
        }

        int calculate(int modulation, int amValue) {
            int envAtt = currentAttenuation() + (amEnable != 0 ? amValue : 0);
            if (envAtt >= MAX_ATTENUATION) {
                currOutput = 0;
                return 0;
            }

            int phase = (phaseOutput + modulation) & 0x3FF;
            int sineIndex = ((phase & 0x100) != 0) ? (~phase) & 0xFF : phase & 0xFF;

            int logValue = sineTable[sineIndex] + (envAtt << 2);
            if (logValue >= (13 << 8)) {
                currOutput = 0;
                return 0;
            }

            int result = (expTable[logValue & 0xFF] << 2) >> (logValue >> 8);
            currOutput = ((phase & 0x200) != 0) ? -result : result;
            return currOutput;
        }
    }

    // =========================================================================
    // Channel class
    // =========================================================================

    public class Channel {
        Operator[] ops = new Operator[NUM_OPERATORS];
        int algorithm, feedback, fnum, block, ams, fms;
        boolean leftEnable = true, rightEnable = true;
        int[] specialFnum = new int[4], specialBlock = new int[4];

        Channel() {
            for (int i = 0; i < NUM_OPERATORS; i++) ops[i] = new Operator();
        }

        void reset() {
            algorithm = 0;
            feedback = 0;
            fnum = 0;
            block = 0;
            ams = 0;
            fms = 0;
            leftEnable = true;
            rightEnable = true;
            for (int i = 0; i < NUM_OPERATORS; i++) {
                ops[i].reset();
                specialFnum[i] = 0;
                specialBlock[i] = 0;
            }
        }

        void updateFrequency(boolean ch3Special, int channelIndex) {
            for (int i = 0; i < NUM_OPERATORS; i++) {
                Operator op = ops[i];
                if (ch3Special && channelIndex == 2 && i < 3) {
                    op.fNumber = specialFnum[i];
                    op.block = specialBlock[i];
                } else {
                    op.fNumber = fnum;
                    op.block = block;
                }
                op.updateKeyScaleRate();
            }
        }

        // =====================================================================
        // Algorithm calculation
        //
        // The YM2612 has 4 operators per channel. The algorithms define how
        // they are connected. Modulation inputs are 10-bit phase offsets.
        //
        // On real hardware, the operator output (14-bit signed) is right-shifted
        // by 1 before being used as phase modulation input to another operator.
        // This converts from the 14-bit operator output range to 10-bit phase
        // modulation range (with sign).
        //
        // Operators that feed directly to the output are summed without shift.
        // =====================================================================
        int calculate(int amValue) {
            Operator op1 = ops[0], op2 = ops[1], op3 = ops[2], op4 = ops[3];

            int fb = (feedback > 0) ? (op1.fbOut0 + op1.fbOut1) >> (10 - feedback) : 0;
            int out = 0;

            switch (algorithm) {
                case 0:
                    {
                        // OP1 -> OP2 -> OP3 -> OP4 -> out
                        op1.calculate(fb, amValue);
                        op2.calculate(op1.currOutput >> 1, amValue);
                        op3.calculate(op2.currOutput >> 1, amValue);
                        out = op4.calculate(op3.currOutput >> 1, amValue);
                        break;
                    }
                case 1:
                    {
                        // (OP1 + OP2) -> OP3 -> OP4 -> out
                        op1.calculate(fb, amValue);
                        op2.calculate(0, amValue);
                        op3.calculate((op1.currOutput + op2.currOutput) >> 1, amValue);
                        out = op4.calculate(op3.currOutput >> 1, amValue);
                        break;
                    }
                case 2:
                    {
                        // (OP1 + (OP2 -> OP3)) -> OP4 -> out
                        op1.calculate(fb, amValue);
                        op2.calculate(0, amValue);
                        op3.calculate(op2.currOutput >> 1, amValue);
                        out = op4.calculate((op1.currOutput + op3.currOutput) >> 1, amValue);
                        break;
                    }
                case 3:
                    {
                        // ((OP1 -> OP2) + OP3) -> OP4 -> out
                        op1.calculate(fb, amValue);
                        op2.calculate(op1.currOutput >> 1, amValue);
                        op3.calculate(0, amValue);
                        out = op4.calculate((op2.currOutput + op3.currOutput) >> 1, amValue);
                        break;
                    }
                case 4:
                    {
                        // (OP1 -> OP2) + (OP3 -> OP4) -> out
                        op1.calculate(fb, amValue);
                        op2.calculate(op1.currOutput >> 1, amValue);
                        op3.calculate(0, amValue);
                        op4.calculate(op3.currOutput >> 1, amValue);
                        out = op2.currOutput + op4.currOutput;
                        break;
                    }
                case 5:
                    {
                        // OP1 -> (OP2 + OP3 + OP4) -> out
                        op1.calculate(fb, amValue);
                        int mod = op1.currOutput >> 1;
                        op2.calculate(mod, amValue);
                        op3.calculate(mod, amValue);
                        op4.calculate(mod, amValue);
                        out = op2.currOutput + op3.currOutput + op4.currOutput;
                        break;
                    }
                case 6:
                    {
                        // (OP1 -> OP2) + OP3 + OP4 -> out
                        op1.calculate(fb, amValue);
                        op2.calculate(op1.currOutput >> 1, amValue);
                        op3.calculate(0, amValue);
                        op4.calculate(0, amValue);
                        out = op2.currOutput + op3.currOutput + op4.currOutput;
                        break;
                    }
                case 7:
                    {
                        // OP1 + OP2 + OP3 + OP4 -> out
                        op1.calculate(fb, amValue);
                        op2.calculate(0, amValue);
                        op3.calculate(0, amValue);
                        op4.calculate(0, amValue);
                        out = op1.currOutput + op2.currOutput + op3.currOutput + op4.currOutput;
                        break;
                    }
            }

            op1.fbOut1 = op1.fbOut0;
            op1.fbOut0 = op1.currOutput;

            return clamp(out, MIN_OUTPUT, MAX_OUTPUT);
        }
    }

    // =========================================================================
    // Core chip variables & logic
    // =========================================================================

    protected Channel[] channels = new Channel[NUM_CHANNELS];
    protected int[] regs = new int[512];
    protected int[] selReg = new int[2];
    protected int selectedRegisterGroup, clockSpeed;
    protected int clockDividerCount, fmDividerCount;
    protected boolean lfoEnabled;
    protected int lfoFrequency, lfoCounter, lfoDivider, lfoMaxDivider;
    protected boolean timerAEnabled,
            timerAEnabledNext,
            timerAOverflowFlagEnabled,
            timerAOverflowFlag;
    protected int timerAInterval, timerACounter;
    protected boolean timerBEnabled,
            timerBEnabledNext,
            timerBOverflowFlagEnabled,
            timerBOverflowFlag;
    protected int timerBInterval, timerBCounter, timerBDivider;
    protected boolean dacEnable, ch3SpecialMode, csmMode;
    protected int dacData, outputLeft, outputRight, busyCounter, statusDecaySamples;

    public YM2612() {
        this(7670453);
    }

    public YM2612(int clockSpeed) {
        super("YM2612 OPN2 FM Synthesis");
        for (int i = 0; i < NUM_CHANNELS; i++) channels[i] = new Channel();
        initialise(clockSpeed);
    }

    public final void initialise(int clockSpeed) {
        this.clockSpeed = clockSpeed;
        reset();
    }

    public void setClockSpeed(int value) {
        clockSpeed = value;
    }

    @Override
    public void reset() {
        for (int i = 0; i < regs.length; i++) regs[i] = 0;
        selReg[0] = 0;
        selReg[1] = 0;
        selectedRegisterGroup = 0;
        for (Channel c : channels) c.reset();

        clockDividerCount = 0;
        fmDividerCount = 0;
        lfoEnabled = false;
        lfoCounter = 0;
        lfoDivider = 0;
        lfoMaxDivider = LFO_DIVIDERS[0];

        timerAEnabled = false;
        timerAEnabledNext = false;
        timerAOverflowFlag = false;
        timerAOverflowFlagEnabled = false;
        timerAInterval = 0;
        timerACounter = 0;
        timerBEnabled = false;
        timerBEnabledNext = false;
        timerBOverflowFlag = false;
        timerBOverflowFlagEnabled = false;
        timerBInterval = 0;
        timerBCounter = 0;
        timerBDivider = 16;

        dacEnable = false;
        dacData = 0;
        ch3SpecialMode = false;
        csmMode = false;
        outputLeft = 0;
        outputRight = 0;
        busyCounter = 0;
        statusDecaySamples = 0;
    }

    @Override
    public int readPort(int port) {
        boardRegisters.transfer(1);
        int status = 0;
        if (busyCounter > 0) status |= 0x80;
        if (timerAOverflowFlag) status |= 0x01;
        if (timerBOverflowFlag) status |= 0x02;
        return status;
    }

    @Override
    public void writePort(int port, int value) {
        boardRegisters.transfer(-1);
        value &= 0xFF;
        if ((port & 1) == 0) {
            selectedRegisterGroup = (port & 2) >> 1;
            selReg[selectedRegisterGroup] = value;
        } else {
            writeRegister(selectedRegisterGroup, selReg[selectedRegisterGroup], value);
        }
    }

    protected void writeRegister(int part, int reg, int value) {
        regs[(part << 8) | reg] = value;
        busyCounter = 32;

        if (reg < 0x30) {
            if (part == 0) {
                switch (reg) {
                    case 0x22:
                        lfoEnabled = (value & 0x08) != 0;
                        lfoMaxDivider = LFO_DIVIDERS[value & 0x07];
                        if (!lfoEnabled) lfoCounter = 0;
                        break;
                    case 0x24:
                        timerAInterval = (timerAInterval & 0x03) | (value << 2);
                        break;
                    case 0x25:
                        timerAInterval = (timerAInterval & 0x3FC) | (value & 0x03);
                        break;
                    case 0x26:
                        timerBInterval = value;
                        break;
                    case 0x27:
                        timerAEnabledNext = (value & 0x01) != 0;
                        timerAOverflowFlagEnabled = (value & 0x04) != 0;
                        if ((value & 0x10) != 0) timerAOverflowFlag = false;
                        timerBEnabledNext = (value & 0x02) != 0;
                        timerBOverflowFlagEnabled = (value & 0x08) != 0;
                        if ((value & 0x20) != 0) timerBOverflowFlag = false;
                        ch3SpecialMode = ((value >> 6) & 3) != 0;
                        csmMode = ((value >> 6) & 3) == 2;
                        break;
                    case 0x28:
                        int chNum = value & 0x07;
                        if (chNum > 2) chNum = (chNum & 3) + 3;
                        if (chNum < NUM_CHANNELS) {
                            for (int op = 0; op < 4; op++) {
                                if ((value & (0x10 << op)) != 0)
                                    channels[chNum].ops[op].keyOnEvent();
                                else channels[chNum].ops[op].keyOffEvent();
                            }
                        }
                        break;
                    case 0x2A:
                        dacData = (value - 0x80) << 6;
                        break;
                    case 0x2B:
                        dacEnable = (value & 0x80) != 0;
                        break;
                }
            }
        } else if (reg < 0xB8) {
            int chOffset = reg & 3;
            if (chOffset == 3) return;
            int chIdx = chOffset + (part * 3);
            Channel ch = channels[chIdx];

            if (reg < 0xA0) {
                Operator op = ch.ops[SLOT_ORDER[((reg - 0x30) >> 2) & 3]];
                switch (reg & 0xF0) {
                    case 0x30:
                        op.detune = (value >> 4) & 7;
                        op.multiple = value & 0x0F;
                        break;
                    case 0x40:
                        op.totalLevel = value & 0x7F;
                        break;
                    case 0x50:
                        op.keyScale = (value >> 6) & 3;
                        op.attackRate = value & 0x1F;
                        op.updateKeyScaleRate();
                        break;
                    case 0x60:
                        op.amEnable = (value >> 7) & 1;
                        op.decayRate = value & 0x1F;
                        break;
                    case 0x70:
                        op.sustainRate = value & 0x1F;
                        break;
                    case 0x80:
                        op.sustainLevel = (value >> 4) & 0x0F;
                        op.releaseRate = value & 0x0F;
                        break;
                    case 0x90:
                        op.writeSsgRegister(value & 0x0F);
                        break;
                }
            } else {
                switch (reg & 0xFC) {
                    case 0xA0:
                        ch.fnum = ((regs[(part << 8) | (0xA4 | chOffset)] & 7) << 8) | value;
                        ch.block = (regs[(part << 8) | (0xA4 | chOffset)] >> 3) & 7;
                        ch.updateFrequency(ch3SpecialMode, chIdx);
                        break;
                    case 0xA8:
                        if (part == 0) {
                            int opIdx = (chOffset == 0) ? 2 : (chOffset == 1 ? 0 : 1);
                            channels[2].specialFnum[opIdx] =
                                    ((regs[0xAC | chOffset] & 7) << 8) | value;
                            channels[2].specialBlock[opIdx] = (regs[0xAC | chOffset] >> 3) & 7;
                            if (ch3SpecialMode) channels[2].updateFrequency(true, 2);
                        }
                        break;
                    case 0xB0:
                        ch.algorithm = value & 7;
                        ch.feedback = (value >> 3) & 7;
                        break;
                    case 0xB4:
                        ch.leftEnable = (value & 0x80) != 0;
                        ch.rightEnable = (value & 0x40) != 0;
                        ch.ams = (value >> 4) & 3;
                        ch.fms = value & 7;
                        break;
                }
            }
        }
    }

    @Override
    public void cycle() {
        if (++clockDividerCount >= CLOCK_DIVIDER) {
            clockDividerCount = 0;
            if (busyCounter > 0) busyCounter--;
            if (++fmDividerCount >= FM_TIMER_DIVIDER) {
                fmDividerCount = 0;
                generateFmSample();
            }
        }
    }

    protected void generateFmSample() {
        if (statusDecaySamples > 0) statusDecaySamples--;

        // LFO tick
        lfoDivider++;
        if (lfoDivider >= lfoMaxDivider) {
            lfoDivider = 0;
            if (lfoEnabled) lfoCounter = (lfoCounter + 1) & 0x7F;
        }

        // Timer A - matches reference: tick checks overflow, then updates enabled state
        tickTimerA();

        // Timer B
        tickTimerB();

        // Clock all operators
        for (Channel ch : channels) {
            for (Operator op : ch.ops) {
                op.clockPhase(lfoCounter, ch.fms);
                op.clockEnvelope();
            }
        }

        // Generate output
        int left = 0, right = 0;
        for (int ch = 0; ch < NUM_CHANNELS; ch++) {
            int output;
            if (ch == 5 && dacEnable) {
                output = dacData;
            } else {
                output =
                        channels[ch].calculate(
                                lfoAmplitudeModulation(lfoCounter, channels[ch].ams));
            }
            if (channels[ch].leftEnable) left += output;
            if (channels[ch].rightEnable) right += output;
        }

        outputLeft = clamp(left, -32768, 32767);
        outputRight = clamp(right, -32768, 32767);
    }

    private void tickTimerA() {
        if (!timerAEnabled) {
            if (timerAEnabledNext) {
                timerAEnabled = true;
                timerACounter = timerAInterval;
            }
            return;
        }

        timerAEnabled = timerAEnabledNext;

        timerACounter++;
        if (timerACounter >= 1024) {
            timerAOverflowFlag |= timerAOverflowFlagEnabled;
            timerACounter = timerAInterval;
            if (csmMode) {
                for (int i = 0; i < NUM_OPERATORS; i++) channels[2].ops[i].keyOnEvent();
                for (int i = 0; i < NUM_OPERATORS; i++) channels[2].ops[i].keyOffEvent();
            }
        }
    }

    private void tickTimerB() {
        timerBDivider--;
        if (timerBDivider == 0) {
            timerBDivider = 16;
            if (timerBEnabled) {
                timerBCounter = (timerBCounter + 1) & 0xFF;
                if (timerBCounter == 0) {
                    timerBOverflowFlag |= timerBOverflowFlagEnabled;
                    timerBCounter = timerBInterval;
                }
            }
        }

        if (!timerBEnabled && timerBEnabledNext) {
            timerBCounter = timerBInterval;
        }
        timerBEnabled = timerBEnabledNext;
    }

    private static int clamp(int value, int min, int max) {
        return (value < min) ? min : (value > max ? max : value);
    }

    public Channel getChannel(int index) {
        return index >= 0 && index < NUM_CHANNELS ? channels[index] : null;
    }

    public int getRegister(int part, int reg) {
        return regs[(part << 8) | (reg & 0xFF)];
    }
}
