/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Represents extended-precision floating-point values used by CPU emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import java.math.BigInteger;

/** Binary extended precision arithmetic; never rounds operands through double. */
final class Float80 {
    static final BigInteger ONE = BigInteger.ONE;
    final int se;
    final long significand;
    final int exceptions;

    Float80(int se, long significand) {
        this(se, significand, 0);
    }

    Float80(int se, long significand, int exceptions) {
        this.se = se & 65535;
        this.significand = significand;
        this.exceptions = exceptions;
    }

    boolean negative() {
        return (se & 0x8000) != 0;
    }

    int exponent() {
        return se & 0x7fff;
    }

    boolean nan() {
        return exponent() == 0x7fff && (significand & 0x7fffffffffffffffL) != 0;
    }

    boolean infinity() {
        return exponent() == 0x7fff && !nan();
    }

    boolean zero() {
        return exponent() != 0x7fff && significand == 0;
    }

    int scale() {
        return Math.max(1, exponent()) - 16383 - 63;
    }

    BigInteger magnitude() {
        BigInteger n = BigInteger.valueOf(significand & Long.MAX_VALUE);
        return significand < 0 ? n.setBit(63) : n;
    }

    Float80 negate() {
        return new Float80(se ^ 0x8000, significand, exceptions);
    }

    Float80 absolute() {
        return new Float80(se & 0x7fff, significand, exceptions);
    }

    static Float80 nanValue(int flags) {
        return new Float80(0x7fff, 0xc000000000000000L, flags);
    }

    static Float80 infinity(boolean sign, int flags) {
        return new Float80((sign ? 0x8000 : 0) | 0x7fff, Long.MIN_VALUE, flags);
    }

    static Float80 fromInteger(long value) {
        if (value == Long.MIN_VALUE) return new Float80(0xc03e, Long.MIN_VALUE);
        return dyadic(value < 0, Math.abs(value), 0, 64, 0);
    }

    static Float80 fromIeee(long bits, int fractionBits, int exponentBits) {
        int bias = (1 << (exponentBits - 1)) - 1;
        boolean sign = (bits & (1L << (fractionBits + exponentBits))) != 0;
        long frac = bits & ((1L << fractionBits) - 1);
        int exp = (int) (bits >>> fractionBits) & ((1 << exponentBits) - 1);
        if (exp == (1 << exponentBits) - 1)
            return frac == 0
                    ? infinity(sign, 0)
                    : new Float80(
                            (sign ? 0x8000 : 0) | 0x7fff,
                            Long.MIN_VALUE | (frac << (63 - fractionBits)));
        long n = exp != 0 ? frac | (1L << fractionBits) : frac;
        return dyadic(sign, n, Math.max(1, exp) - bias - fractionBits, 64, 0);
    }
    /** Exact long-arithmetic path; no host floating point and no timing change. */
    private static Float80 dyadic(boolean sign, long n, int scale, int precision, int mode) {
        int signBit = sign ? 0x8000 : 0;
        if (n == 0) return new Float80(signBit, 0);
        int min = precision == 24 ? -126 : precision == 53 ? -1022 : -16382,
                max = precision == 24 ? 127 : precision == 53 ? 1023 : 16383,
                p = Math.abs(precision);
        int power = 63 - Long.numberOfLeadingZeros(n) + scale;
        int quantum = Math.max(scale, Math.max(power - p + 1, min - p + 1)),
                shift = quantum - scale;
        long q = shift >= 63 ? 0 : n >>> shift;
        long remainder = shift == 0 ? 0 : shift >= 63 ? n : n & ((1L << shift) - 1);
        boolean inexact = remainder != 0;
        if (inexact) {
            int cmp = shift > 63 ? -1 : Long.compare(remainder, 1L << (shift - 1));
            if (mode == 0
                    ? (cmp > 0 || cmp == 0 && (q & 1) != 0)
                    : mode == 2 ? sign : mode == 3 && !sign) q++;
        }
        int bits = q == 0 ? 0 : 64 - Long.numberOfLeadingZeros(q),
                actual = bits == 0 ? -16446 : bits - 1 + quantum,
                flags = inexact ? 2 : 0;
        if (actual > max) {
            if (mode == 1 || mode == 2 && !sign || mode == 3 && sign)
                return new Float80(signBit | (max + 16383), -1L << (64 - p), flags | 0x10);
            return infinity(sign, flags | 0x10);
        }
        if (actual < -16382) {
            long mantissa = q << (quantum + 16445);
            return new Float80(signBit, mantissa, flags | 8);
        }
        return new Float80(
                signBit | (actual + 16383), q << (64 - bits), flags | (power < min ? 8 : 0));
    }

    static Float80 rational(
            boolean sign,
            BigInteger n,
            BigInteger denominator,
            int scale,
            int precision,
            int mode) {
        // Negative precision requests FSGL's limited significand with the full
        // extended exponent range; FPCR single/double use their own ranges.
        int min = precision == 24 ? -126 : precision == 53 ? -1022 : -16382;
        int max = precision == 24 ? 127 : precision == 53 ? 1023 : 16383;
        return rationalRange(sign, n, denominator, scale, Math.abs(precision), mode, min, max);
    }

    static Float80 rationalRange(
            boolean sign,
            BigInteger n,
            BigInteger denominator,
            int scale,
            int precision,
            int mode,
            int minExponent,
            int maxExponent) {
        int signBit = sign ? 0x8000 : 0;
        if (n.signum() == 0) return new Float80(signBit, 0);
        int log = n.bitLength() - denominator.bitLength();
        if ((log >= 0
                        ? n.compareTo(denominator.shiftLeft(log))
                        : n.shiftLeft(-log).compareTo(denominator))
                < 0) log--;
        int power = log + scale;
        int targetScale = Math.max(power - precision + 1, minExponent - precision + 1);
        int shift = scale - targetScale;
        BigInteger numerator = shift >= 0 ? n.shiftLeft(shift) : n;
        BigInteger divisor = shift >= 0 ? denominator : denominator.shiftLeft(-shift);
        BigInteger[] qr = numerator.divideAndRemainder(divisor);
        BigInteger q = qr[0];
        boolean inexact = qr[1].signum() != 0;
        boolean increment = false;
        if (inexact) {
            int halfway = qr[1].shiftLeft(1).compareTo(divisor);
            increment =
                    mode == 0
                            ? halfway > 0 || halfway == 0 && q.testBit(0)
                            : mode == 2 ? sign : mode == 3 && !sign;
        }
        if (increment) q = q.add(ONE);
        int bits = q.bitLength();
        int normalizedExponent = bits == 0 ? -16446 : bits - 1 + targetScale;
        int flags = inexact ? 2 : 0;
        if (normalizedExponent > maxExponent) {
            if (mode == 1 || mode == 2 && !sign || mode == 3 && sign)
                return new Float80(
                        signBit | (maxExponent + 16383), -1L << (64 - precision), 0x10 | flags);
            return infinity(sign, 0x10 | flags);
        }
        if (normalizedExponent < -16382) {
            int pad = targetScale + 16445;
            long mantissa = (pad >= 0 ? q.shiftLeft(pad) : q.shiftRight(-pad)).longValue();
            return new Float80(signBit, mantissa, flags | 8);
        }
        long mantissa = (bits <= 64 ? q.shiftLeft(64 - bits) : q.shiftRight(bits - 64)).longValue();
        return new Float80(
                signBit | (bits == 0 ? 0 : normalizedExponent + 16383),
                mantissa,
                flags | (power < minExponent ? 8 : 0));
    }

    Float80 roundFormat(int precision, int mode) {
        if (nan() || infinity()) return this;
        int min = precision == 24 ? -126 : precision == 53 ? -1022 : -16382;
        int max = precision == 24 ? 127 : precision == 53 ? 1023 : 16383;
        return rationalRange(negative(), magnitude(), ONE, scale(), precision, mode, min, max);
    }

    long ieeeBits(int fractionBits, int exponentBits) {
        int bias = (1 << (exponentBits - 1)) - 1;
        long sign = negative() ? 1L << (fractionBits + exponentBits) : 0;
        long expAll = (1L << exponentBits) - 1;
        if (nan())
            return sign
                    | (expAll << fractionBits)
                    | ((significand >>> (63 - fractionBits)) & ((1L << fractionBits) - 1))
                    | (1L << (fractionBits - 1));
        if (infinity()) return sign | (expAll << fractionBits);
        if (zero()) return sign;
        int power = magnitude().bitLength() - 1 + scale();
        if (power < 1 - bias) {
            int shift = scale() - (1 - bias - fractionBits);
            return sign
                    | (shift >= 0 ? magnitude().shiftLeft(shift) : magnitude().shiftRight(-shift))
                            .longValue();
        }
        return sign
                | ((long) (power + bias) << fractionBits)
                | ((significand >>> (63 - fractionBits)) & ((1L << fractionBits) - 1));
    }

    Float80 round(int precision, int mode) {
        if (nan() || infinity()) return this;
        if (significand == 0) return new Float80(se & 0x8000, 0);
        int trailing = Long.numberOfTrailingZeros(significand);
        long compact = significand >>> trailing;
        if (compact >= 0) return dyadic(negative(), compact, scale() + trailing, precision, mode);
        return rational(negative(), magnitude(), ONE, scale(), precision, mode);
    }

    Float80 add(Float80 b, int precision, int mode) {
        if (nan() || b.nan()) return propagatedNaN(b);
        if (infinity() || b.infinity())
            return infinity() && b.infinity() && negative() != b.negative()
                    ? nanValue(0x20)
                    : infinity() ? this : b;
        if (!zero() && !b.zero()) {
            int ta = Long.numberOfTrailingZeros(significand),
                    tb = Long.numberOfTrailingZeros(b.significand);
            long ma = significand >>> ta, mb = b.significand >>> tb;
            int sa = scale() + ta,
                    sb = b.scale() + tb,
                    commonScale = Math.min(sa, sb),
                    da = sa - commonScale,
                    db = sb - commonScale;
            if (ma >= 0
                    && mb >= 0
                    && 64 - Long.numberOfLeadingZeros(ma) + da <= 62
                    && 64 - Long.numberOfLeadingZeros(mb) + db <= 62) {
                long x = ma << da,
                        y = mb << db,
                        sum = (negative() ? -x : x) + (b.negative() ? -y : y);
                boolean sign =
                        sum < 0
                                || sum == 0
                                        && (negative() && b.negative()
                                                || negative() != b.negative() && mode == 2);
                return dyadic(sign, Math.abs(sum), commonScale, precision, mode);
            }
        }
        int common = Math.min(scale(), b.scale());
        BigInteger x = magnitude().shiftLeft(scale() - common),
                y = b.magnitude().shiftLeft(b.scale() - common);
        if (negative()) x = x.negate();
        if (b.negative()) y = y.negate();
        BigInteger sum = x.add(y);
        boolean sign =
                sum.signum() < 0
                        || sum.signum() == 0
                                && (negative() && b.negative()
                                        || negative() != b.negative() && mode == 2);
        return rational(sign, sum.abs(), ONE, common, precision, mode);
    }

    Float80 multiply(Float80 b, int precision, int mode) {
        if (nan() || b.nan()) return propagatedNaN(b);
        boolean sign = negative() != b.negative();
        if (infinity() || b.infinity())
            return zero() || b.zero() ? nanValue(0x20) : infinity(sign, 0);
        if (zero() || b.zero()) return new Float80(sign ? 0x8000 : 0, 0);
        int ta = Long.numberOfTrailingZeros(significand),
                tb = Long.numberOfTrailingZeros(b.significand);
        long ma = significand >>> ta, mb = b.significand >>> tb;
        if (ma >= 0
                && mb >= 0
                && 128 - Long.numberOfLeadingZeros(ma) - Long.numberOfLeadingZeros(mb) <= 63)
            return dyadic(sign, ma * mb, scale() + ta + b.scale() + tb, precision, mode);
        return rational(
                sign,
                magnitude().multiply(b.magnitude()),
                ONE,
                scale() + b.scale(),
                precision,
                mode);
    }

    Float80 divide(Float80 b, int precision, int mode) {
        if (nan() || b.nan()) return propagatedNaN(b);
        boolean sign = negative() != b.negative();
        if (infinity() && b.infinity() || zero() && b.zero()) return nanValue(0x20);
        if (infinity()) return infinity(sign, 0);
        if (b.infinity()) return new Float80(sign ? 0x8000 : 0, 0);
        if (b.zero()) return infinity(sign, 4);
        return rational(sign, magnitude(), b.magnitude(), scale() - b.scale(), precision, mode);
    }

    Float80 propagatedNaN(Float80 b) {
        Float80 n = nan() ? this : b;
        int flags =
                (nan() && (significand & 0x4000000000000000L) == 0
                                || b.nan() && (b.significand & 0x4000000000000000L) == 0)
                        ? 0x40
                        : 0;
        return new Float80(n.se, n.significand | 0x4000000000000000L, flags);
    }

    Float80 integer(int mode) {
        if (nan() || infinity() || zero()) return this;
        if (scale() >= 0) return this;
        BigInteger divisor = ONE.shiftLeft(-scale()), n = magnitude();
        BigInteger[] qr = n.divideAndRemainder(divisor);
        BigInteger q = qr[0];
        int cmp = qr[1].shiftLeft(1).compareTo(divisor);
        if (qr[1].signum() != 0
                && (mode == 0 && (cmp > 0 || cmp == 0 && q.testBit(0))
                        || mode == 2 && negative()
                        || mode == 3 && !negative())) q = q.add(ONE);
        Float80 r = rational(negative(), q, ONE, 0, 64, 0);
        return new Float80(r.se, r.significand, qr[1].signum() != 0 ? 2 : 0);
    }

    Float80 sqrt(int precision, int mode) {
        if (nan()) return propagatedNaN(this);
        if (negative() && !zero()) return nanValue(0x20);
        if (infinity() || zero()) return this;
        int scale = scale();
        BigInteger n = magnitude();
        if ((scale & 1) != 0) {
            n = n.shiftLeft(1);
            scale--;
        }
        n = n.shiftLeft(160);
        BigInteger root = ONE.shiftLeft((n.bitLength() + 1) / 2);
        while (true) {
            BigInteger next = root.add(n.divide(root)).shiftRight(1);
            if (next.compareTo(root) >= 0) break;
            root = next;
        }
        if (!root.multiply(root).equals(n)) root = root.setBit(0);
        return rational(false, root, ONE, scale / 2 - 80, precision, mode);
    }
}
