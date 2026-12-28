/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the x87 floating-point instruction set used by the PC CPU cores.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

abstract class I486FPU extends I486Base {

    protected I486FPU(long cyclesPerSecond) {
        super(cyclesPerSecond);
    }

    /* ====================================================================
     *  FPU-Escape-Handler
     *  Korrektur: decodeModRM erst nach CR0.EM-Prüfung, da bei #NM
     *  kein ModRM-Dekodieren stattfinden darf.
     * ==================================================================== */
    protected void executeFPUOpcode(int opcode) {
        // CR0.EM/TS-Pruefung VOR dem ModRM-Dekodieren (wie modCPU).
        // TS ist fuer Windows Enhanced Mode wichtig (lazy FPU task switching).
        if ((cr0 & (CR0_EM | CR0_TS)) != 0) {
            throw new CpuException(EXC_NO_COPROCESSOR);
        }
        decodeModRM();
        int op = opcode & 7;
        int group = modrmReg;
        if (modrmMod == 3) {
            fpuExec1(op, group, modrmRM);
        } else {
            fpuExec2(!operandSize32, op, group, modrmSeg, modrmAddr);
        }
        cycle();
    }

    /* ====================================================================
     *  Komplette x87-FPU (portiert aus modFPU.bas).
     *  Die alte Version war ein reiner Stub (nur FINIT/FNSTSW/FLDCW/FNSTCW),
     *  sodass FADD/FMUL/FLD/FST/FCOM/FSQRT/... als No-Ops wirkten. DOS4GW-
     *  Spiele und Windows Enhanced Mode berechnen damit Muell und stuerzen ab.
     * ==================================================================== */

    protected void fpuResetState() {
        fpuCw = FPU_CW_DEFAULT;
        fpuSw = 0;
        fpuTop = 0;
        fpuRawTagRead = 0;
        fpuRawTagWrite = 0;
        for (int i = 0; i < 8; i++) {
            fpuSt[i] = 0.0;
            fpuRawSt[i][0] = 0;
            fpuRawSt[i][1] = 0;
            fpuRawSt[i][2] = 0;
        }
    }

    private int fpuGetSw() {
        return (fpuSw & FPU_SW_TOPLESS_MASK) | ((fpuTop & 7) << 11);
    }

    private void fpuSetSw(int sw) {
        fpuSw = sw & 0xFFFF;
        fpuTop = (sw >>> 11) & 7;
    }

    private double fpuGet(int i) {
        int idx = (fpuTop + i) & 7;
        int mask = 1 << idx;
        if ((fpuRawTagRead & mask) == 0 && (fpuRawTagWrite & mask) == 0) {
            int[] raw = fpuRawSt[idx];
            fpuSt[idx] = f80ToDouble(raw);
            fpuRawTagRead |= mask;
        }
        return fpuSt[idx];
    }

    private void fpuSet(int i, double value) {
        int idx = (fpuTop + i) & 7;
        fpuSt[idx] = value;
        fpuRawTagWrite |= (1 << idx);
    }

    private void fpuPush(double value) {
        fpuTop = (fpuTop - 1) & 7;
        fpuSet(0, value);
    }

    private void fpuPop() {
        fpuTop = (fpuTop + 1) & 7;
    }

    /* IEEE-Prädikate (Java double == IEEE-754 binary64) */
    private static boolean fpuIsNaN(double v) {
        return Double.isNaN(v);
    }

    private static boolean fpuIsInf(double v) {
        return Double.isInfinite(v);
    }

    private static boolean fpuIsFinite(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v);
    }

    private static boolean fpuIsZero(double v) {
        return v == 0.0;
    }

    private static boolean fpuSignBit(double v) {
        return Double.doubleToRawLongBits(v) < 0;
    }

    private static double fpuCopySign(double mag, double sgn) {
        return Math.copySign(mag, sgn);
    }

    private static double fpuMakeNaN(boolean neg) {
        return Double.longBitsToDouble(neg ? 0xFFF8000000000000L : 0x7FF8000000000000L);
    }

    private static double fpuMakeInf(boolean neg) {
        return neg ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
    }

    /* Rundung */
    private static double floorLike(double x) {
        return (fpuIsFinite(x) && !fpuIsZero(x)) ? Math.floor(x) : x;
    }

    private static double ceilLike(double x) {
        return (fpuIsFinite(x) && !fpuIsZero(x)) ? Math.ceil(x) : x;
    }

    private static double truncLike(double x) {
        if (!fpuIsFinite(x) || fpuIsZero(x)) return x;
        return x < 0 ? Math.ceil(x) : Math.floor(x);
    }

    private static double nearbyIntEven(double x) {
        if (!fpuIsFinite(x) || fpuIsZero(x)) return x;
        return Math.rint(x);
    }

    private static double fpRound(double x, int rc) {
        switch (rc & 3) {
            case 0:
                return nearbyIntEven(x);
            case 1:
                return floorLike(x);
            case 2:
                return ceilLike(x);
            default:
                return truncLike(x);
        }
    }

    /* Transzendente (mit Sonderfallbehandlung wie modFPU) */
    private static double log2Like(double x) {
        if (fpuIsNaN(x)) return x;
        if (x == 0.0) return fpuMakeInf(true);
        if (fpuIsInf(x)) return fpuSignBit(x) ? fpuMakeNaN(false) : x;
        if (x < 0) return fpuMakeNaN(false);
        return Math.log(x) / Math.log(2.0);
    }

    private static double pow2Like(double x) {
        if (fpuIsNaN(x)) return x;
        if (fpuIsInf(x)) return fpuSignBit(x) ? 0.0 : fpuMakeInf(false);
        return Math.pow(2.0, x);
    }

    private static double sqrtLike(double x) {
        if (fpuIsNaN(x)) return x;
        if (x == 0.0) return x;
        if (fpuIsInf(x)) return fpuSignBit(x) ? fpuMakeNaN(false) : x;
        if (x < 0) return fpuMakeNaN(false);
        return Math.sqrt(x);
    }

    private static double sinLike(double x) {
        return fpuIsFinite(x) ? Math.sin(x) : fpuMakeNaN(false);
    }

    private static double cosLike(double x) {
        return fpuIsFinite(x) ? Math.cos(x) : fpuMakeNaN(false);
    }

    private static double tanLike(double x) {
        return fpuIsFinite(x) ? Math.tan(x) : fpuMakeNaN(false);
    }

    private static double atan2Like(double y, double x) {
        if (fpuIsNaN(x) || fpuIsNaN(y)) return fpuMakeNaN(false);
        if (fpuIsInf(x) && fpuIsInf(y)) {
            boolean xNeg = fpuSignBit(x), yNeg = fpuSignBit(y);
            if (xNeg) return yNeg ? (-3.0 * Math.PI / 4.0) : (3.0 * Math.PI / 4.0);
            return yNeg ? (-Math.PI / 4.0) : (Math.PI / 4.0);
        }
        if (fpuIsInf(y)) return fpuSignBit(y) ? (-Math.PI / 2.0) : (Math.PI / 2.0);
        if (fpuIsInf(x)) {
            if (fpuSignBit(x)) return fpuSignBit(y) ? -Math.PI : Math.PI;
            return (fpuSignBit(y) && y != 0.0) ? -0.0 : 0.0;
        }
        if (x > 0) return Math.atan(y / x);
        if (x < 0) return y >= 0 ? Math.atan(y / x) + Math.PI : Math.atan(y / x) - Math.PI;
        if (y > 0) return Math.PI / 2.0;
        if (y < 0) return -Math.PI / 2.0;
        return 0.0;
    }

    private static double frexpLike(double x, int[] expOut) {
        if (!fpuIsFinite(x) || x == 0.0) {
            expOut[0] = 0;
            return x;
        }
        double temp = Math.abs(x);
        int e = 0;
        while (temp >= 1.0) {
            temp /= 2.0;
            e++;
        }
        while (temp < 0.5) {
            temp *= 2.0;
            e--;
        }
        expOut[0] = e;
        return fpuSignBit(x) ? -temp : temp;
    }

    /* Sichere Arithmetik: Java-Double ist bereits IEEE-754 (NaN/Inf/Overflow korrekt) */
    private static double safeAdd(double a, double b) {
        return a + b;
    }

    private static double safeSub(double a, double b) {
        return a - b;
    }

    private static double safeMul(double a, double b) {
        return a * b;
    }

    private static double safeDiv(double a, double b) {
        return a / b;
    }

    /* 80-Bit Extended Konvertierung */
    private static void doubleToF80(double value, int[] out) {
        long bits = Double.doubleToRawLongBits(value);
        int signBit = (int) ((bits >>> 63) & 1);
        int expv = (int) ((bits >>> 52) & 0x7FF);
        long mant = (bits & 0xFFFFFFFFFFFFFL) << 11;
        if (expv == 0) {
            if (mant != 0) {
                int shift = 63 - Long.numberOfTrailingZeros(mant);
                mant <<= shift;
                expv = BIAS80 - BIAS64 + 1 - shift;
            }
        } else if (expv == 0x7FF) {
            mant |= (1L << 63);
            expv = 0x7FFF;
        } else {
            mant |= (1L << 63);
            expv = expv + BIAS80 - BIAS64;
        }
        out[2] = ((signBit & 1) << 15) | (expv & 0x7FFF);
        out[1] = (int) (mant >>> 32);
        out[0] = (int) mant;
    }

    private static double f80ToDouble(int[] f80) {
        int signBit = (f80[2] >>> 15) & 1;
        int expv = f80[2] & 0x7FFF;
        long mant80 = ((long) f80[1] << 32) | (f80[0] & 0xFFFFFFFFL);
        long bits;
        if (expv == 0) {
            bits = 0;
        } else if (expv == 0x7FFF) {
            long mant64 = mant80 >>> 11;
            if (mant64 == 0 && mant80 != 0) mant64 = 1;
            bits = (mant64 & 0xFFFFFFFFFFFFFL) | (0x7FFL << 52);
        } else {
            int e = expv + BIAS64 - BIAS80;
            if (e <= -52) {
                bits = 0;
            } else if (e <= 0) {
                long mant64 = mant80 >>> (12 - e);
                bits = mant64 & 0xFFFFFFFFFFFFFL;
            } else if (e >= 0x7FF) {
                bits = 0x7FFL << 52;
            } else {
                long mant64 = mant80 >>> 11;
                bits = (mant64 & 0xFFFFFFFFFFFFFL) | ((long) e << 52);
            }
        }
        if (signBit != 0) bits |= (1L << 63);
        return Double.longBitsToDouble(bits);
    }

    /* Integer-Konvertierung */
    private static long doubleToI64CastCore(double value) {
        if (!fpuIsFinite(value)
                || value >= 9223372036854775808.0
                || value < -9223372036854775808.0) {
            return 0x8000000000000000L;
        }
        boolean neg = value < 0;
        double mag = neg ? -value : value;
        long hi = (long) (mag / 4294967296.0);
        long lo = (long) (mag - ((double) hi * 4294967296.0));
        long result = (hi << 32) | (lo & 0xFFFFFFFFL);
        return neg ? -result : result;
    }

    private static long doubleToI64Trunc(double value) {
        return doubleToI64CastCore(truncLike(value));
    }

    private static long doubleToI64NearestEven(double value) {
        return doubleToI64CastCore(nearbyIntEven(value));
    }

    private static double i64ToDouble(long v) {
        return (double) v;
    }

    /* Speicher-Load/Store */
    private double fpLoadF32(int seg, int addr) {
        return Float.intBitsToFloat(readMem32(seg, addr));
    }

    private double fpLoadF64(int seg, int addr) {
        long lo = readMem32(seg, addr) & 0xFFFFFFFFL;
        long hi = readMem32(seg, addr + 4) & 0xFFFFFFFFL;
        return Double.longBitsToDouble((hi << 32) | lo);
    }

    private double fpLoadF80(int seg, int addr) {
        int[] f80 = {readMem32(seg, addr), readMem32(seg, addr + 4), readMem16(seg, addr + 8)};
        return f80ToDouble(f80);
    }

    private double fpLoadI16(int seg, int addr) {
        return (short) readMem16(seg, addr);
    }

    private double fpLoadI32(int seg, int addr) {
        return (double) readMem32(seg, addr);
    }

    private double fpLoadI64(int seg, int addr) {
        long lo = readMem32(seg, addr) & 0xFFFFFFFFL;
        long hi = readMem32(seg, addr + 4);
        return ((double) hi) * 4294967296.0 + (double) lo;
    }

    private void fpStoreF32(int seg, int addr, double value) {
        int bits =
                Double.isNaN(value)
                        ? (fpuSignBit(value) ? 0xFFC00000 : 0x7FC00000)
                        : Float.floatToRawIntBits((float) value);
        writeMem32(seg, addr, bits);
    }

    private void fpStoreF64(int seg, int addr, double value) {
        long bits = Double.doubleToRawLongBits(value);
        writeMem32(seg, addr, (int) bits);
        writeMem32(seg, addr + 4, (int) (bits >>> 32));
    }

    private void fpStoreF80(int seg, int addr, double value) {
        int[] f80 = new int[3];
        doubleToF80(value, f80);
        writeMem32(seg, addr, f80[0]);
        writeMem32(seg, addr + 4, f80[1]);
        writeMem16(seg, addr + 8, f80[2]);
    }

    private void fpStoreI16(int seg, int addr, double value) {
        int out =
                (fpuIsFinite(value) && value < 32768.0 && value >= -32768.0)
                        ? (int) truncLike(value)
                        : 0x8000;
        writeMem16(seg, addr, out & 0xFFFF);
    }

    private void fpStoreI32(int seg, int addr, double value) {
        int out =
                (fpuIsFinite(value) && value < 2147483648.0 && value >= -2147483648.0)
                        ? (int) truncLike(value)
                        : 0x80000000;
        writeMem32(seg, addr, out);
    }

    private void fpStoreI64(int seg, int addr, double value) {
        long out = doubleToI64CastCore(value);
        writeMem32(seg, addr, (int) out);
        writeMem32(seg, addr + 4, (int) (out >>> 32));
    }

    private static int bcd100(int b) {
        b &= 0xFF;
        return b - (6 * (b >>> 4));
    }

    private double fpLoadBcd(int seg, int addr) {
        // modFPU-kompatibel: die Bytes werden in der gleichen Reihenfolge
        // verarbeitet wie in der Referenzroutine fploadbcd.
        double value = 0.0;
        for (int i = 0; i < 9; i++) {
            value = (value * 100.0) + bcd100(readMem8(seg, addr + i));
        }
        int last = readMem8(seg, addr + 9);
        value = (value * 100.0) + bcd100(last & 0x7F);
        if ((last & 0x80) != 0) value = -value;
        return value;
    }

    private void fpStoreBcd(int seg, int addr, double value) {
        long signedValue = doubleToI64CastCore(value);
        boolean neg = signedValue < 0;
        long mag =
                neg ? (signedValue == Long.MIN_VALUE ? Long.MIN_VALUE : -signedValue) : signedValue;

        for (int i = 0; i < 9; i++) {
            int rem = (int) Long.remainderUnsigned(mag, 100L);
            mag = Long.divideUnsigned(mag, 100L);
            int outByte = (rem % 10) | (((rem / 10) & 0xF) << 4);
            writeMem8(seg, addr + i, outByte);
        }

        int rem = (int) Long.remainderUnsigned(mag, 100L);
        int outByte = (rem % 10) | (((rem / 10) & 0xF) << 4);
        if (neg) outByte |= 0x80;
        writeMem8(seg, addr + 9, outByte);
    }

    /* Vergleiche */
    private void updateCompareStatus(double a, double b) {
        if (fpuIsNaN(a) || fpuIsNaN(b)) {
            fpuSw |= (FPU_C0 | FPU_C2 | FPU_C3);
        } else if (a == b) {
            fpuSw |= FPU_C3;
            fpuSw &= ~(FPU_C0 | FPU_C2);
        } else if (a < b) {
            fpuSw |= FPU_C0;
            fpuSw &= ~(FPU_C2 | FPU_C3);
        } else {
            fpuSw &= ~(FPU_C0 | FPU_C2 | FPU_C3);
        }
    }

    private void updateQuotientBits(long q) {
        if ((q & 1) != 0) fpuSw |= FPU_C1;
        else fpuSw &= ~FPU_C1;
        if ((q & 2) != 0) fpuSw |= FPU_C3;
        else fpuSw &= ~FPU_C3;
        if ((q & 4) != 0) fpuSw |= FPU_C0;
        else fpuSw &= ~FPU_C0;
    }

    private void fparith(int group, int destIdx, double a, double b) {
        double c = 0;
        switch (group & 7) {
            case 0:
                c = safeAdd(a, b);
                break;
            case 1:
                c = safeMul(a, b);
                break;
            case 2:
                updateCompareStatus(a, b);
                break;
            case 3:
                updateCompareStatus(a, b);
                break;
            case 4:
                c = safeSub(a, b);
                break;
            case 5:
                c = safeSub(b, a);
                break;
            case 6:
                c = safeDiv(a, b);
                break;
            case 7:
                c = safeDiv(b, a);
                break;
        }
        if ((group & 7) == 3) fpuPop();
        else if ((group & 7) != 2) fpuSet(destIdx, c);
    }

    private boolean fpuCmovCond(int i) {
        switch (i & 3) {
            case 0:
                return cf();
            case 1:
                return zf();
            case 2:
                return cf() || zf();
            default:
                return pf();
        }
    }

    private void fpuUcomi(int i) {
        double a = fpuGet(0), b = fpuGet(i);
        if (fpuIsNaN(a) || fpuIsNaN(b)) {
            setZF(true);
            setPF(true);
            setCF(true);
        } else if (a == b) {
            setZF(true);
            setPF(false);
            setCF(false);
        } else if (a < b) {
            setCF(true);
            setZF(false);
            setPF(false);
        } else {
            setZF(false);
            setPF(false);
            setCF(false);
        }
    }

    /* FPU Register-Form (ModRM mod=3) – entspricht fpu_exec1 */
    private void fpuExec1(int op, int group, int i) {
        double a = 0, b = 0, temp = 0, temp2 = 0, mant = 0;
        long q = 0;
        int rc = 0;
        int[] expvBox = new int[1];
        switch (op & 7) {
            case 0: // D8 r/m: Arithmetik ST(0), ST(i)
                a = fpuGet(0);
                b = fpuGet(i);
                fparith(group, 0, a, b);
                break;
            case 1: // D9 r/m
                switch (group & 7) {
                    case 0:
                        fpuPush(fpuGet(i));
                        break; // FLD st(i)
                    case 1:
                        temp = fpuGet(i);
                        temp2 = fpuGet(0);
                        fpuSet(i, temp2);
                        fpuSet(0, temp);
                        break; // FXCH
                    case 2:
                        break; // FNOP
                    case 3:
                        temp = fpuGet(0);
                        fpuSet(i, temp);
                        fpuPop();
                        break; // FSTP st(i)
                    case 4:
                        temp = fpuGet(0);
                        switch (i & 7) {
                            case 0:
                                fpuSet(
                                        0,
                                        fpuSignBit(temp)
                                                ? fpuCopySign(temp, 1.0)
                                                : fpuCopySign(temp, -1.0));
                                break; // FCHS
                            case 1:
                                fpuSet(0, fpuCopySign(temp, 1.0));
                                break; // FABS
                            case 2:
                            case 3:
                            case 6:
                            case 7:
                                throw new CpuException(EXC_INVALID_OPCODE);
                            case 4:
                                updateCompareStatus(temp, 0.0);
                                break; // FTST
                            case 5: // FXAM
                                if (fpuSignBit(temp)) fpuSw |= FPU_C1;
                                else fpuSw &= ~FPU_C1;
                                if (fpuIsZero(temp)) {
                                    fpuSw |= FPU_C3;
                                    fpuSw &= ~(FPU_C0 | FPU_C2);
                                } else if (fpuIsNaN(temp)) {
                                    fpuSw |= FPU_C0;
                                    fpuSw &= ~(FPU_C2 | FPU_C3);
                                } else if (fpuIsFinite(temp)) {
                                    fpuSw |= FPU_C2;
                                    fpuSw &= ~(FPU_C0 | FPU_C3);
                                } else {
                                    fpuSw |= (FPU_C0 | FPU_C2);
                                    fpuSw &= ~FPU_C3;
                                }
                                break;
                        }
                        break;
                    case 5: // Konstanten
                        switch (i & 7) {
                            case 0:
                                fpuPush(1.0);
                                break;
                            case 1:
                                fpuPush(L2T_VAL);
                                break;
                            case 2:
                                fpuPush(L2E_VAL);
                                break;
                            case 3:
                                fpuPush(Math.PI);
                                break;
                            case 4:
                                fpuPush(LG2_VAL);
                                break;
                            case 5:
                                fpuPush(LN2_VAL);
                                break;
                            case 6:
                                fpuPush(0.0);
                                break;
                            default:
                                throw new CpuException(EXC_INVALID_OPCODE);
                        }
                        break;
                    case 6:
                        temp = fpuGet(0);
                        switch (i & 7) {
                            case 0:
                                fpuSet(0, pow2Like(temp) - 1.0);
                                break; // F2XM1
                            case 1:
                                temp2 = fpuGet(1);
                                fpuSet(1, temp2 * log2Like(temp));
                                fpuPop();
                                break; // FYL2X
                            case 2:
                                fpuSet(0, tanLike(temp));
                                fpuPush(1.0);
                                fpuSw &= ~FPU_C2;
                                break; // FPTAN
                            case 3:
                                temp2 = fpuGet(1);
                                fpuSet(1, atan2Like(temp2, temp));
                                fpuPop();
                                break; // FPATAN
                            case 4: // FXTRACT
                                mant = frexpLike(temp, expvBox);
                                fpuSet(0, (double) (expvBox[0] - 1));
                                fpuPush(mant * 2.0);
                                break;
                            case 5:
                                temp2 = fpuGet(1);
                                q = doubleToI64NearestEven(safeDiv(temp, temp2));
                                fpuSet(0, temp - (i64ToDouble(q) * temp2));
                                fpuSw &= ~FPU_C2;
                                updateQuotientBits(q);
                                break; // FPREM
                            case 6:
                                fpuTop = (fpuTop - 1) & 7;
                                break; // FDECSTP
                            case 7:
                                fpuTop = (fpuTop + 1) & 7;
                                break; // FINCSTP
                        }
                        break;
                    case 7:
                        temp = fpuGet(0);
                        switch (i & 7) {
                            case 0:
                                temp2 = fpuGet(1);
                                q = doubleToI64Trunc(safeDiv(temp, temp2));
                                fpuSet(0, temp - (i64ToDouble(q) * temp2));
                                fpuSw &= ~FPU_C2;
                                updateQuotientBits(q);
                                break; // FPREM1
                            case 1:
                                temp2 = fpuGet(1);
                                fpuSet(1, temp2 * log2Like(1.0 + temp));
                                fpuPop();
                                break; // FYL2XP1
                            case 2:
                                fpuSet(0, sqrtLike(temp));
                                break; // FSQRT
                            case 3:
                                fpuSet(0, sinLike(temp));
                                fpuPush(cosLike(temp));
                                fpuSw &= ~FPU_C2;
                                break; // FSINCOS
                            case 4:
                                rc = (fpuCw >>> 10) & 3;
                                fpuSet(0, fpRound(temp, rc));
                                break; // FRNDINT
                            case 5:
                                fpuSet(0, temp * pow2Like(truncLike(fpuGet(1))));
                                break; // FSCALE
                            case 6:
                                fpuSet(0, sinLike(temp));
                                fpuSw &= ~FPU_C2;
                                break; // FSIN
                            case 7:
                                fpuSet(0, cosLike(temp));
                                fpuSw &= ~FPU_C2;
                                break; // FCOS
                        }
                        break;
                }
                break;
            case 2: // DA r/m: FCMOVcc / FUCOMPP
                switch (group & 7) {
                    case 5:
                        if ((i & 7) == 1) {
                            a = fpuGet(0);
                            b = fpuGet(1);
                            updateCompareStatus(a, b);
                            fpuPop();
                            fpuPop();
                        } else throw new CpuException(EXC_INVALID_OPCODE);
                        break;
                    case 0:
                    case 1:
                    case 2:
                    case 3:
                        if (fpuCmovCond(group)) fpuSet(0, fpuGet(i));
                        break;
                    default:
                        throw new CpuException(EXC_INVALID_OPCODE);
                }
                break;
            case 3: // DB r/m: FCMOVNcc / FCLEX / FINIT / FUCOMI
                switch (group & 7) {
                    case 4:
                        switch (i & 7) {
                            case 0:
                            case 1:
                            case 4:
                            case 5:
                                break; // veraltete Ops / FNOP
                            case 2:
                                fpuSw &= ~FPU_SW_CLEAR_EXC;
                                break; // FNCLEX
                            case 3:
                                fpuResetState();
                                break; // FINIT
                            default:
                                throw new CpuException(EXC_INVALID_OPCODE);
                        }
                        break;
                    case 0:
                    case 1:
                    case 2:
                    case 3:
                        if (!fpuCmovCond(group)) fpuSet(0, fpuGet(i));
                        break;
                    case 5:
                    case 6:
                        fpuUcomi(i);
                        break;
                    default:
                        throw new CpuException(EXC_INVALID_OPCODE);
                }
                break;
            case 4: // DC r/m: Arithmetik ST(i), ST(0) – Ergebnis nach ST(i)
                a = fpuGet(0);
                b = fpuGet(i);
                fparith(group, i, a, b);
                break;
            case 5: // DD r/m: FFREE/FXCH/FST/FSTP/FUCOM/FUCOMP
                switch (group & 7) {
                    case 0:
                        break; // FFREE
                    case 1:
                        temp = fpuGet(i);
                        temp2 = fpuGet(0);
                        fpuSet(i, temp2);
                        fpuSet(0, temp);
                        break; // FXCH
                    case 2:
                        temp = fpuGet(0);
                        fpuSet(i, temp);
                        break; // FST
                    case 3:
                        temp = fpuGet(0);
                        fpuSet(i, temp);
                        fpuPop();
                        break; // FSTP
                    case 4:
                    case 5:
                        a = fpuGet(0);
                        b = fpuGet(i);
                        updateCompareStatus(a, b);
                        if ((group & 7) == 5) fpuPop();
                        break;
                    default:
                        throw new CpuException(EXC_INVALID_OPCODE);
                }
                break;
            case 6: // DE r/m: Arithmetik + Pop
                a = fpuGet(0);
                b = fpuGet(i);
                fparith(group, i, a, b);
                fpuPop();
                break;
            case 7: // DF r/m: FFREEP/FXCH/FSTP/FNSTSW AX/FUCOMIP
                switch (group & 7) {
                    case 0:
                        fpuPop();
                        break; // FFREEP
                    case 1:
                        temp = fpuGet(i);
                        temp2 = fpuGet(0);
                        fpuSet(i, temp2);
                        fpuSet(0, temp);
                        break; // FXCH
                    case 2:
                    case 3:
                        temp = fpuGet(0);
                        fpuSet(i, temp);
                        fpuPop();
                        break; // FSTP/FSTP
                    case 4:
                        if ((i & 7) == 0) setReg16(0, fpuGetSw() & 0xFFFF); // FNSTSW AX
                        else throw new CpuException(EXC_INVALID_OPCODE);
                        break;
                    case 5:
                    case 6:
                        fpuUcomi(i);
                        fpuPop();
                        break; // FUCOMIP/FCOMIP
                    default:
                        throw new CpuException(EXC_INVALID_OPCODE);
                }
                break;
        }
    }

    /* FPU Speicher-Form (ModRM mod!=3) – entspricht fpu_exec2 */
    private void fpuExec2(boolean opsz16, int op, int group, int seg, int addr) {
        int rc;
        switch (op & 7) {
            case 0: // D8 m32fp: Arithmetik ST(0), mem32
                fparith(group, 0, fpuGet(0), fpLoadF32(seg, addr));
                break;
            case 1: // D9
                switch (group & 7) {
                    case 0:
                        fpuPush(fpLoadF32(seg, addr));
                        break; // FLD m32fp
                    case 1:
                        throw new CpuException(EXC_INVALID_OPCODE);
                    case 2:
                        fpStoreF32(seg, addr, fpuGet(0));
                        break; // FST m32fp
                    case 3:
                        fpStoreF32(seg, addr, fpuGet(0));
                        fpuPop();
                        break; // FSTP m32fp
                    case 4: // FLDENV
                        fpuCw = readMem16(seg, addr);
                        fpuSetSw(readMem16(seg, addr + (opsz16 ? 2 : 4)));
                        break;
                    case 5:
                        fpuCw = readMem16(seg, addr);
                        break; // FLDCW
                    case 6: // FSTENV
                        if (opsz16) {
                            writeMem16(seg, addr, fpuCw);
                            writeMem16(seg, addr + 2, fpuGetSw());
                            writeMem16(seg, addr + 4, 0);
                        } else {
                            writeMem32(seg, addr, fpuCw);
                            writeMem32(seg, addr + 4, fpuGetSw());
                            writeMem32(seg, addr + 8, 0);
                        }
                        break;
                    case 7:
                        writeMem16(seg, addr, fpuCw);
                        break; // FSTCW
                }
                break;
            case 2: // DA m32int: Arithmetik ST(0), mem32int
                fparith(group, 0, fpuGet(0), fpLoadI32(seg, addr));
                break;
            case 3: // DB
                switch (group & 7) {
                    case 0:
                        fpuPush(fpLoadI32(seg, addr));
                        break; // FILD m32int
                    case 1:
                    case 2:
                    case 3:
                        { // FIST/FISTP m32int
                            double a = fpuGet(0);
                            if ((group & 7) != 1) {
                                rc = (fpuCw >>> 10) & 3;
                                a = fpRound(a, rc);
                            }
                            fpStoreI32(seg, addr, a);
                            if ((group & 7) != 2) fpuPop();
                            break;
                        }
                    case 4:
                        throw new CpuException(EXC_INVALID_OPCODE);
                    case 5:
                        fpuPush(fpLoadF80(seg, addr));
                        break; // FLD m80fp
                    case 6:
                        throw new CpuException(EXC_INVALID_OPCODE);
                    case 7:
                        fpStoreF80(seg, addr, fpuGet(0));
                        fpuPop();
                        break; // FSTP m80fp
                }
                break;
            case 4: // DC m64fp: Arithmetik ST(0), mem64
                fparith(group, 0, fpuGet(0), fpLoadF64(seg, addr));
                break;
            case 5: // DD
                switch (group & 7) {
                    case 0:
                        fpuPush(fpLoadF64(seg, addr));
                        break; // FLD m64fp
                    case 1:
                        fpStoreI64(seg, addr, fpuGet(0));
                        fpuPop();
                        break; // FISTP m64int
                    case 2:
                        fpStoreF64(seg, addr, fpuGet(0));
                        break; // FST m64fp
                    case 3:
                        fpStoreF64(seg, addr, fpuGet(0));
                        fpuPop();
                        break; // FSTP m64fp
                    case 4:
                        { // FRSTOR
                            fpuCw = readMem16(seg, addr);
                            fpuSetSw(readMem16(seg, addr + (opsz16 ? 2 : 4)));
                            int startAddr = addr + (opsz16 ? 14 : 28);
                            for (int j = 0; j < 8; j++) {
                                fpuRawSt[j][0] = readMem32(seg, startAddr);
                                fpuRawSt[j][1] = readMem32(seg, startAddr + 4);
                                fpuRawSt[j][2] = readMem16(seg, startAddr + 8);
                                int mask = 1 << j;
                                fpuRawTagRead &= ~mask;
                                fpuRawTagWrite &= ~mask;
                                startAddr += 10;
                            }
                            break;
                        }
                    case 5:
                        throw new CpuException(EXC_INVALID_OPCODE);
                    case 6:
                        { // FNSAVE
                            if (opsz16) {
                                writeMem16(seg, addr, fpuCw);
                                writeMem16(seg, addr + 2, fpuGetSw());
                                writeMem16(seg, addr + 4, 0);
                            } else {
                                writeMem32(seg, addr, fpuCw);
                                writeMem32(seg, addr + 4, fpuGetSw());
                                writeMem32(seg, addr + 8, 0);
                            }
                            int startAddr = addr + (opsz16 ? 14 : 28);
                            for (int j = 0; j < 8; j++) {
                                int mask = 1 << j;
                                if ((fpuRawTagWrite & mask) != 0) {
                                    doubleToF80(fpuSt[j], fpuRawSt[j]);
                                    fpuRawTagWrite &= ~mask;
                                }
                                writeMem32(seg, startAddr, fpuRawSt[j][0]);
                                writeMem32(seg, startAddr + 4, fpuRawSt[j][1]);
                                writeMem16(seg, startAddr + 8, fpuRawSt[j][2]);
                                startAddr += 10;
                            }
                            fpuResetState();
                            break;
                        }
                    case 7:
                        writeMem16(seg, addr, fpuGetSw());
                        break; // FNSTSW m16
                }
                break;
            case 6: // DE m16int: Arithmetik ST(0), mem16int
                fparith(group, 0, fpuGet(0), fpLoadI16(seg, addr));
                break;
            case 7: // DF
                switch (group & 7) {
                    case 0:
                        fpuPush(fpLoadI16(seg, addr));
                        break; // FILD m16int
                    case 1:
                    case 2:
                    case 3:
                        { // FIST/FISTP m16int
                            double a = fpuGet(0);
                            if ((group & 7) != 1) {
                                rc = (fpuCw >>> 10) & 3;
                                a = fpRound(a, rc);
                            }
                            fpStoreI16(seg, addr, a);
                            if ((group & 7) != 2) fpuPop();
                            break;
                        }
                    case 4:
                        fpuPush(fpLoadBcd(seg, addr));
                        break; // FBLD m80bcd
                    case 5:
                        fpuPush(fpLoadI64(seg, addr));
                        break; // FILD m64int
                    case 6:
                        {
                            rc = (fpuCw >>> 10) & 3;
                            fpStoreBcd(seg, addr, fpRound(fpuGet(0), rc));
                            fpuPop();
                            break;
                        } // FBSTP
                    case 7:
                        {
                            rc = (fpuCw >>> 10) & 3;
                            fpStoreI64(seg, addr, fpRound(fpuGet(0), rc));
                            fpuPop();
                            break;
                        } // FISTP m64int
                }
                break;
        }
    }
}
