/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the shared MC68040 Fpu emulation component.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import java.math.BigInteger;
import java.util.Arrays;

/** Synchronous 040 FPU. Runtime fields are captured by AmigaSaveState. */
final class MC68040Fpu {
    private final MC68040 cpu;
    private final int[] exponent = new int[8], high = new int[8], low = new int[8];
    private int fpcr, fpsr, fpiar;
    private boolean nullState = true;
    private final int[] pendingFrame = new int[25];
    private int pendingBytes, lastAddress, lastCommand;
    private int pendingVector;
    private int loadedTag, raw0, raw1, raw2;
    private int sourceExponent, sourceHigh, sourceLow, destExponent, destHigh, destLow;

    private static final class EncodingError extends RuntimeException {}

    private static final class FpuTrap extends RuntimeException {
        @Override
        public synchronized Throwable fillInStackTrace() {
            return this;
        }
    }

    MC68040Fpu(MC68040 cpu) {
        this.cpu = cpu;
    }

    void reset() {
        Arrays.fill(exponent, 0);
        Arrays.fill(high, 0);
        Arrays.fill(low, 0);
        Arrays.fill(pendingFrame, 0);
        pendingBytes = pendingVector = 0;
        fpcr = fpsr = fpiar = 0;
        nullState = true;
    }

    Float80 get(int n) {
        return new Float80(exponent[n], ((long) high[n] << 32) | (low[n] & 0xffffffffL));
    }

    void set(int n, Float80 v) {
        exponent[n] = v.se;
        high[n] = (int) (v.significand >>> 32);
        low[n] = (int) v.significand;
    }

    int control(int n) {
        return n == 0 ? fpcr : n == 1 ? fpsr : fpiar;
    }

    private int precision() {
        int p = (fpcr >>> 6) & 3;
        return p == 1 ? 24 : p == 2 || p == 3 ? 53 : 64;
    }

    private int rounding() {
        return (fpcr >>> 4) & 3;
    }

    private int ea(int opcode, int bytes, boolean immediate) {
        int mode = (opcode >>> 3) & 7, reg = opcode & 7;
        if (mode == 0) {
            if (bytes > 4) throw new EncodingError();
            return -reg - 1;
        }
        if (mode == 1) throw new EncodingError();
        if (mode == 3) {
            int at = cpu.a[reg];
            cpu.a[reg] += bytes == 1 && reg == 7 ? 2 : bytes;
            return at;
        }
        if (mode == 4) {
            cpu.a[reg] -= bytes == 1 && reg == 7 ? 2 : bytes;
            return cpu.a[reg];
        }
        if (mode == 7 && reg == 4) {
            if (!immediate) throw new EncodingError();
            int at = cpu.pc;
            for (int i = 0; i < Math.max(2, bytes); i += 2) cpu.fetchWord();
            return at + (bytes == 1 ? 1 : 0);
        }
        if (mode == 7 && reg > 4) throw new EncodingError();
        return cpu.calcEA(mode, reg, MC68020.SIZE_LONG);
    }

    private int read(int address, int bytes) {
        if (address < 0 && address >= -8) return cpu.d[-address - 1];
        return bytes == 1
                ? cpu.readByte(address)
                : bytes == 2 ? cpu.read16(address) : cpu.read32(address);
    }

    private void write(int address, int bytes, int value) {
        if (address < 0 && address >= -8) {
            int r = -address - 1;
            cpu.d[r] =
                    bytes == 1
                            ? (cpu.d[r] & ~255) | (value & 255)
                            : bytes == 2 ? (cpu.d[r] & ~65535) | (value & 65535) : value;
            return;
        }
        if (bytes == 1) cpu.writeByte(address, value);
        else if (bytes == 2) cpu.write16(address, value);
        else cpu.write32(address, value);
    }

    private Float80 loadExtended(int at) {
        return new Float80(
                cpu.read16(at),
                ((long) cpu.read32(at + 4) << 32) | (cpu.read32(at + 8) & 0xffffffffL));
    }

    private void storeExtended(int at, Float80 v) {
        cpu.write32(at, v.se << 16);
        cpu.write32(at + 4, (int) (v.significand >>> 32));
        cpu.write32(at + 8, (int) v.significand);
    }

    private int formatBytes(int f) {
        return new int[] {4, 4, 12, 12, 2, 8, 1, 12}[f];
    }

    private Float80 load(int opcode, int format) {
        if (format == 7) throw new EncodingError();
        int at = ea(opcode, formatBytes(format), true);
        lastAddress = at < 0 ? 0 : at;
        switch (format) {
            case 0:
                return Float80.fromInteger(read(at, 4));
            case 1:
                {
                    int bits = read(at, 4);
                    if ((bits & 0x7f800000) == 0 && (bits & 0x7fffff) != 0) {
                        loadedTag = 5;
                        raw0 = (bits & 0x80000000) | 0x3f800000;
                        long sig = (bits & 0x7fffffL) << 40;
                        raw1 = (int) (sig >>> 32);
                        raw2 = (int) sig;
                    }
                    return Float80.fromIeee(bits & 0xffffffffL, 23, 8);
                }
            case 2:
                return loadExtended(at);
            case 3:
                loadedTag = 7;
                raw0 = cpu.read32(at);
                raw1 = cpu.read32(at + 4);
                raw2 = cpu.read32(at + 8);
                return Float80.fromInteger(0);
            case 4:
                return Float80.fromInteger((short) read(at, 2));
            case 5:
                {
                    long bits = ((long) cpu.read32(at) << 32) | (cpu.read32(at + 4) & 0xffffffffL);
                    if ((bits & 0x7ff0000000000000L) == 0 && (bits & 0xfffffffffffffL) != 0) {
                        loadedTag = 5;
                        raw0 = (int) (bits >>> 32) & 0x80000000 | 0x3c000000;
                        long sig = (bits & 0xfffffffffffffL) << 11;
                        raw1 = (int) (sig >>> 32);
                        raw2 = (int) sig;
                    }
                    return Float80.fromIeee(bits, 52, 11);
                }
            case 6:
                return Float80.fromInteger((byte) read(at, 1));
            default:
                throw new EncodingError();
        }
    }

    private void store(int opcode, int format, Float80 value) {
        if (((opcode >>> 3) & 7) == 7 && (opcode & 7) >= 2) throw new EncodingError();
        int at = ea(opcode, formatBytes(format), false);
        lastAddress = at < 0 ? 0 : at;
        if (format == 3 || format == 7 || unsupportedOperand(value)) {
            datatype(false);
            return;
        }
        if (value.nan()) value = value.propagatedNaN(value);
        if (format == 2) {
            storeExtended(at, value);
            exceptions(value.exceptions, true);
            return;
        }
        if (format == 1 || format == 5) {
            Float80 v = value.roundFormat(format == 1 ? 24 : 53, rounding());
            long bits = v.ieeeBits(format == 1 ? 23 : 52, format == 1 ? 8 : 11);
            if (format == 1) write(at, 4, (int) bits);
            else {
                cpu.write32(at, (int) (bits >>> 32));
                cpu.write32(at + 4, (int) bits);
            }
            exceptions(v.exceptions, true);
            return;
        }
        int size = format == 6 ? 1 : format == 4 ? 2 : 4;
        int flags = value.exceptions, result;
        if (value.nan()) {
            result = (int) (value.significand >>> (64 - size * 8));
            if ((flags & 0x40) == 0 || size == 2) flags |= 0x20;
        } else if (value.infinity()) {
            result = value.negative() ? -(1 << (size * 8 - 1)) : (int) ((1L << (size * 8 - 1)) - 1);
            flags |= 0x20;
        } else {
            Float80 v = value.integer(rounding());
            BigInteger number = v.magnitude();
            if (v.scale() >= 0) number = number.shiftLeft(v.scale());
            else number = number.shiftRight(-v.scale());
            if (v.negative()) number = number.negate();
            flags |= v.exceptions;
            if (number.bitLength() > size * 8 - 1) {
                flags |= 0x20;
                number =
                        v.negative()
                                ? BigInteger.ONE.shiftLeft(size * 8 - 1).negate()
                                : BigInteger.ONE.shiftLeft(size * 8 - 1).subtract(BigInteger.ONE);
            }
            result = number.intValue();
        }
        write(at, size, result);
        exceptions(flags, true, 0x60);
    }

    private void condition(Float80 v) {
        fpsr &= ~0x0f000000;
        if (v.negative()) fpsr |= 0x08000000;
        if (v.zero()) fpsr |= 0x04000000;
        if (v.infinity()) fpsr |= 0x02000000;
        if (v.nan()) fpsr |= 0x01000000;
    }

    private void exceptions(int flags) {
        exceptions(flags, false);
    }

    private void exceptions(int flags, boolean immediate) {
        exceptions(flags, immediate, 0);
    }

    private void exceptions(int flags, boolean immediate, int nonmaskable) {
        fpsr = (fpsr & ~0xff00) | ((flags & 255) << 8);
        if ((flags & 0xe0) != 0) fpsr |= 0x80;
        if ((flags & 0x10) != 0) fpsr |= 0x40;
        if ((flags & 10) == 10) fpsr |= 0x20;
        if ((flags & 4) != 0) fpsr |= 0x10;
        if ((flags & 0x13) != 0) fpsr |= 8;
        int enabled = ((fpcr >>> 8) | 0x18 | nonmaskable) & flags;
        if (enabled != 0) {
            int[] vectors = {49, 49, 50, 51, 53, 52, 54, 48};
            for (int bit = 7; bit >= 0; bit--)
                if ((enabled & (1 << bit)) != 0) {
                    pendingVector = vectors[bit] * 4;
                    break;
                }
            int op = lastCommand & 127;
            boolean busy =
                    (pendingVector == 49 * 4 || pendingVector == 51 * 4 || pendingVector == 53 * 4)
                            && ((op & 0x30) == 0x20 || (op & 0x3f) == 4)
                            && (lastCommand >>> 13) != 3;
            buildPending(busy);
            int base = busy ? 13 : 1;
            pendingFrame[base + 5] = busy ? 1 << 25 : 1 << 26;
            if (immediate || (flags & 0x18) != 0) dispatchPending(false);
        }
    }

    private void dispatchPending(boolean preInstruction) {
        int vector = pendingVector;
        pendingVector = 0;
        cpu.raiseFpuException(vector, lastAddress, preInstruction);
        throw new FpuTrap();
    }

    private boolean unsupportedOperand(Float80 v) {
        return !v.zero() && !v.nan() && !v.infinity() && (v.exponent() == 0 || v.significand >= 0);
    }

    private void operands(Float80 source, Float80 dest) {
        sourceExponent = source.se;
        sourceHigh = (int) (source.significand >>> 32);
        sourceLow = (int) source.significand;
        destExponent = dest.se;
        destHigh = (int) (dest.significand >>> 32);
        destLow = (int) dest.significand;
    }

    private void datatype(boolean input) {
        buildPending(true);
        if (input && loadedTag == 7) {
            pendingFrame[18] = 1 << 26;
            pendingFrame[19] = pendingFrame[20] = 0;
            pendingFrame[21] = raw0;
            pendingFrame[22] = 0;
            pendingFrame[23] = raw1;
            pendingFrame[24] = raw2;
            pendingFrame[15] = 7 << 29;
        } else if (input && loadedTag == 5) {
            pendingFrame[15] = 5 << 29;
            pendingFrame[22] = raw0;
            pendingFrame[23] = raw1;
            pendingFrame[24] = raw2;
        } else if (!input) {
            pendingFrame[18] = 1 << 20;
            pendingFrame[19] = pendingFrame[22] = sourceExponent << 16;
            pendingFrame[20] = pendingFrame[23] = sourceHigh;
            pendingFrame[21] = pendingFrame[24] = sourceLow;
            pendingFrame[17] = pendingFrame[15];
        }
        pendingVector = 55 * 4;
        dispatchPending(false);
    }

    private static int tag(int exp, long mantissa) {
        return (exp & 0x7fff) == 0x7fff
                ? (mantissa & Long.MAX_VALUE) == 0 ? 2 : 3
                : mantissa == 0 ? 1 : (exp & 0x7fff) == 0 || mantissa >= 0 ? 4 : 0;
    }

    private void buildPending(boolean busy) {
        Arrays.fill(pendingFrame, 0);
        pendingBytes = busy ? 100 : 52;
        pendingFrame[0] = busy ? 0x41600000 : 0x41300000;
        int base = busy ? 13 : 1;
        int cmd = (lastCommand & 0x3c3) | ((lastCommand & 0x38) >>> 1) | ((lastCommand & 4) << 3);
        pendingFrame[base] = cmd << 16;
        pendingFrame[base + 2] =
                tag(sourceExponent, ((long) sourceHigh << 32) | (sourceLow & 0xffffffffL)) << 29;
        pendingFrame[base + 3] = lastCommand << 16;
        pendingFrame[base + 4] =
                tag(destExponent, ((long) destHigh << 32) | (destLow & 0xffffffffL)) << 29;
        pendingFrame[base + 6] = destExponent << 16;
        pendingFrame[base + 7] = destHigh;
        pendingFrame[base + 8] = destLow;
        pendingFrame[base + 9] = sourceExponent << 16;
        pendingFrame[base + 10] = sourceHigh;
        pendingFrame[base + 11] = sourceLow;
        if (busy) pendingFrame[10] = fpiar;
    }

    private void unimplemented(int instruction, int command, Float80 source, Float80 dest) {
        fpiar = instruction;
        nullState = false;
        lastCommand = command;
        sourceExponent = source.se;
        sourceHigh = (int) (source.significand >>> 32);
        sourceLow = (int) source.significand;
        destExponent = dest.se;
        destHigh = (int) (dest.significand >>> 32);
        destLow = (int) dest.significand;
        buildPending(false);
        cpu.raiseFpuUnimplemented(lastAddress);
    }

    private boolean test(int cc) {
        boolean n = (fpsr & 0x08000000) != 0,
                z = (fpsr & 0x04000000) != 0,
                u = (fpsr & 0x01000000) != 0;
        if ((cc & 0x10) != 0 && u) {
            fpsr |= 0x8080;
            if ((fpcr & 0x8000) != 0) {
                pendingVector = 48 * 4;
                dispatchPending(true);
            }
        }
        switch (cc & 15) {
            case 0:
                return false;
            case 1:
                return z;
            case 2:
                return !u && !z && !n;
            case 3:
                return z || !u && !n;
            case 4:
                return !u && n && !z;
            case 5:
                return z || !u && n;
            case 6:
                return !u && !z;
            case 7:
                return !u;
            case 8:
                return u;
            case 9:
                return u || z;
            case 10:
                return u || !n && !z;
            case 11:
                return u || z || !n;
            case 12:
                return u || n && !z;
            case 13:
                return u || z || n;
            case 14:
                return !z;
            default:
                return true;
        }
    }

    void execute(int opcode) {
        try {
            executeChecked(opcode);
        } catch (FpuTrap completedException) {
        } catch (EncodingError e) {
            cpu.raiseException(MC68020.VEC_LINE_F);
        }
    }

    private void executeChecked(int opcode) {
        int instruction = cpu.pc - 2;
        if ((opcode & 0xff80) != 0xf300 && pendingVector != 0) dispatchPending(true);
        if ((opcode & 0xffc0) == 0xf300 || (opcode & 0xffc0) == 0xf340) {
            boolean save = (opcode & 0x40) == 0;
            if (save) {
                int bytes = pendingBytes == 0 ? 4 : pendingBytes;
                int at = ea(opcode, bytes, false);
                if (at < 0) throw new EncodingError();
                if (pendingBytes == 0) cpu.write32(at, nullState ? 0 : 0x41000000);
                else for (int i = 0; i < bytes / 4; i++) cpu.write32(at + i * 4, pendingFrame[i]);
            } else {
                int mode = (opcode >>> 3) & 7;
                if (mode == 4 || mode < 2) throw new EncodingError();
                int at = mode == 3 ? cpu.a[opcode & 7] : ea(opcode, 4, false),
                        frame = cpu.read32(at);
                if (frame == 0) {
                    reset();
                    if (mode == 3) cpu.a[opcode & 7] += 4;
                } else if (frame == 0x41000000) {
                    nullState = false;
                    pendingBytes = pendingVector = 0;
                    if (mode == 3) cpu.a[opcode & 7] += 4;
                } else if (frame == 0x41280000 || frame == 0x41300000 || frame == 0x41600000) {
                    int bytes = 4 + ((frame >>> 16) & 255);
                    int[] restored = new int[25];
                    for (int i = 0; i < bytes / 4; i++) restored[i] = cpu.read32(at + i * 4);
                    System.arraycopy(restored, 0, pendingFrame, 0, 25);
                    pendingBytes = bytes;
                    pendingVector = 0;
                    if (mode == 3) cpu.a[opcode & 7] += bytes;
                    nullState = false;
                    if (frame == 0x41600000 && (pendingFrame[2] >>> 24) == 0xfe) resumeBusy();
                } else {
                    cpu.raiseException(MC68020.VEC_FORMAT);
                    return;
                }
            }
            cpu.cl += 20;
            return;
        }
        if ((opcode & 0xff80) == 0xf280) {
            int base = cpu.pc;
            int offset = (opcode & 0x40) != 0 ? cpu.fetchLong() : (short) cpu.fetchWord();
            if (test(opcode & 63)) cpu.pc = base + offset;
            cpu.cl += 8;
            return;
        }
        if ((opcode & 0xffc0) == 0xf240) {
            int ext = cpu.fetchWord();
            if ((ext & ~63) != 0) throw new EncodingError();
            if ((opcode & 0x38) == 8) {
                int base = cpu.pc, disp = (short) cpu.fetchWord();
                if (!test(ext)) {
                    int r = opcode & 7;
                    int count = (cpu.d[r] - 1) & 65535;
                    cpu.d[r] = (cpu.d[r] & 0xffff0000) | count;
                    if (count != 65535) cpu.pc = base + disp;
                }
            } else if ((opcode & 0x3f) >= 0x3a) {
                if ((opcode & 7) == 2) cpu.fetchWord();
                else if ((opcode & 7) == 3) cpu.fetchLong();
                else if ((opcode & 7) != 4) throw new EncodingError();
                if (test(ext)) cpu.raiseException(MC68020.VEC_TRAPV);
            } else {
                int mode = (opcode >>> 3) & 7, reg = opcode & 7, oldAddress = cpu.a[reg];
                int at = ea(opcode, 1, false);
                if (mode == 3 || mode == 4) cpu.a[reg] = oldAddress;
                boolean value = test(ext);
                if (mode == 4) cpu.a[reg] = at;
                write(at, 1, value ? 255 : 0);
                if (mode == 3) cpu.a[reg] = oldAddress + (reg == 7 ? 2 : 1);
            }
            cpu.cl += 12;
            return;
        }
        if ((opcode & 0xffc0) != 0xf200) throw new EncodingError();
        int ext = cpu.fetchWord(), group = ext >>> 13;
        if (group == 4 || group == 5) {
            boolean toMemory = group == 5;
            int mask = (ext >>> 10) & 7, count = Integer.bitCount(mask);
            if (count == 0) throw new EncodingError();
            int at = ea(opcode, count * 4, !toMemory);
            for (int bit = 2; bit >= 0; bit--)
                if ((mask & (1 << bit)) != 0) {
                    int reg = 2 - bit;
                    if (toMemory) write(at, 4, control(reg));
                    else {
                        int v = read(at, 4);
                        if (reg == 0) fpcr = v & 0xfff0;
                        else if (reg == 1) fpsr = v & 0x0fffffff;
                        else fpiar = v;
                    }
                    if (at >= 0) at += 4;
                }
            nullState = false;
            cpu.cl += 12 + count * 4;
            return;
        }
        if (group == 6 || group == 7) {
            boolean toMemory = group == 7;
            int list = (ext & 0x800) != 0 ? cpu.d[(ext >>> 4) & 7] & 255 : ext & 255;
            int mode = (opcode >>> 3) & 7;
            if (mode < 2
                    || toMemory && (mode == 3 || (opcode & 63) >= 0x3a)
                    || !toMemory && mode == 4) throw new EncodingError();
            int at = ea(opcode, 12 * Integer.bitCount(list), false);
            boolean reversed = (ext & 0x1000) == 0;
            for (int reg = 0; reg < 8; reg++) {
                int bit = reversed ? reg : 7 - reg;
                if ((list & (1 << bit)) != 0) {
                    if (toMemory) storeExtended(at, get(reg));
                    else set(reg, loadExtended(at));
                    at += 12;
                }
            }
            nullState = false;
            cpu.cl += 12 + Integer.bitCount(list) * 12;
            return;
        }
        if (group == 3) {
            fpsr &= ~0xff00;
            fpiar = instruction;
            lastCommand = ext;
            nullState = false;
            operands(get((ext >>> 7) & 7), get((ext >>> 7) & 7));
            store(opcode, (ext >>> 10) & 7, get((ext >>> 7) & 7));
            cpu.cl += 16;
            return;
        }
        if (group != 0 && group != 2) throw new EncodingError();
        if ((ext & 0xfc00) == 0x5c00) {
            lastAddress = 0;
            unimplemented(instruction, ext, Float80.fromInteger(0), get((ext >>> 7) & 7));
            return;
        }
        int op = ext & 127, reg = (ext >>> 7) & 7, format = (ext >>> 10) & 7;
        if (op >= 0x40
                && op != 0x40
                && op != 0x41
                && op != 0x44
                && op != 0x45
                && op != 0x58
                && op != 0x5a
                && op != 0x5c
                && op != 0x5e
                && op != 0x60
                && op != 0x62
                && op != 0x63
                && op != 0x64
                && op != 0x66
                && op != 0x67
                && op != 0x68
                && op != 0x6c) throw new EncodingError();
        switch (op) {
            case 5:
            case 7:
            case 11:
            case 19:
            case 23:
            case 27:
            case 0x29:
            case 0x2a:
            case 0x2b:
            case 0x2c:
            case 0x2d:
            case 0x2e:
            case 0x2f:
            case 0x39:
            case 0x3b:
            case 0x3c:
            case 0x3d:
            case 0x3e:
            case 0x3f:
                throw new EncodingError();
            default:
                break;
        }
        pendingBytes = 0;
        lastAddress = 0;
        lastCommand = ext;
        loadedTag = 0;
        Float80 source = group == 0 ? get(format) : load(opcode, format), dest = get(reg), result;
        operands(source, dest);
        fpiar = instruction;
        nullState = false;
        if (loadedTag != 0
                || unsupportedOperand(source)
                || ((op & 0x30) == 0x20 || op == 0x38) && unsupportedOperand(dest)) {
            datatype(true);
            return;
        }
        try {
            result = calculate(ext, source, dest);
        } catch (EncodingError unsupported) {
            if (Boolean.getBoolean("jemu.debug.68040"))
                System.out.printf(
                        "[68040/FPU] Unimplemented op %04x/%04x at %08x%n",
                        opcode, ext, instruction);
            unimplemented(instruction, ext, source, dest);
            return;
        }
        completeArithmetic(ext, result);
        cpu.cl += 24;
    }

    private Float80 calculate(int ext, Float80 source, Float80 dest) {
        int op = ext & 127;
        int p = op >= 0x40 ? ((op & 4) != 0 ? 53 : 24) : precision();
        Float80 result;
        switch (op) {
            case 0:
            case 0x40:
            case 0x44:
                result = source.nan() ? source.propagatedNaN(source) : source.round(p, rounding());
                break;
            case 4:
            case 0x41:
            case 0x45:
                result = source.sqrt(p, rounding());
                break;
            case 0x18:
            case 0x58:
            case 0x5c:
                result =
                        source.nan()
                                ? source.absolute().propagatedNaN(source.absolute())
                                : source.absolute().round(p, rounding());
                break;
            case 0x1a:
            case 0x5a:
            case 0x5e:
                result =
                        source.nan()
                                ? source.negate().propagatedNaN(source.negate())
                                : source.negate().round(p, rounding());
                break;
            case 0x24:
                result = singleSignificand(dest, source, false);
                break;
            case 0x27:
                result = singleSignificand(dest, source, true);
                break;
            case 0x20:
            case 0x60:
            case 0x64:
                result = dest.divide(source, p, rounding());
                break;
            case 0x22:
            case 0x62:
            case 0x66:
                result = dest.add(source, p, rounding());
                break;
            case 0x23:
            case 0x63:
            case 0x67:
                result = dest.multiply(source, p, rounding());
                break;
            case 0x28:
            case 0x68:
            case 0x6c:
                result = dest.add(source.negate(), p, rounding());
                break;
            case 0x38:
                result = dest.add(source.negate(), 64, rounding());
                if (dest.infinity() && source.infinity() && dest.negative() == source.negative())
                    result = Float80.fromInteger(0);
                break;
            case 0x3a:
                result = source.nan() ? source.propagatedNaN(source) : source;
                break;
            default:
                throw new EncodingError();
        }
        // The 68k softfloat path also limits exponents for FPCR / FSxxx / FDxxx.
        // FSGL is distinct: truncated inputs with the extended exponent range.
        return result;
    }

    private Float80 singleSignificand(Float80 dest, Float80 source, boolean multiply) {
        if (dest.nan() || source.nan()) return dest.propagatedNaN(source);
        Float80 a =
                dest.infinity()
                        ? dest
                        : new Float80(dest.se, dest.significand & 0xffffff0000000000L);
        Float80 b =
                source.infinity()
                        ? source
                        : new Float80(source.se, source.significand & 0xffffff0000000000L);
        return multiply ? a.multiply(b, -24, rounding()) : a.divide(b, -24, rounding());
    }

    private void completeArithmetic(int command, Float80 result) {
        int flags = result.exceptions, op = command & 127;
        boolean blocked = (flags & (((fpcr >>> 8) & 0x64) | 0x18)) != 0;
        if (blocked) {
            fpsr = (fpsr & ~0x0f000000) | (result.negative() ? 0x08000000 : 0);
        } else {
            condition(result);
            if (op != 0x38 && op != 0x3a) set((command >>> 7) & 7, result);
        }
        exceptions(flags);
    }

    private Float80 restoredOperand(int at, boolean exponentSign) {
        int se = pendingFrame[at] >>> 16;
        long sig = ((long) pendingFrame[at + 1] << 32) | (pendingFrame[at + 2] & 0xffffffffL);
        if (exponentSign) {
            int shift = 0x8000 - (se & 0x7fff);
            sig = shift > 63 ? 0 : sig >>> shift;
            se &= 0x8000;
        }
        return new Float80(se, sig);
    }

    private void resumeBusy() {
        int command = pendingFrame[16] >>> 16, group = command >>> 13;
        if (group != 0 && group != 2) {
            cpu.raiseException(MC68020.VEC_FORMAT);
            throw new FpuTrap();
        }
        Float80 source = restoredOperand(22, (pendingFrame[15] & 0x10000000) != 0),
                dest = restoredOperand(19, (pendingFrame[17] & 0x10000000) != 0),
                result;
        try {
            result = calculate(command, source, dest);
        } catch (EncodingError invalid) {
            cpu.raiseException(MC68020.VEC_FORMAT);
            throw new FpuTrap();
        }
        pendingBytes = 0;
        pendingVector = 0;
        lastCommand = command;
        operands(source, dest);
        fpsr &= ~0xff00;
        completeArithmetic(command, result);
    }
}
