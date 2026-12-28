/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Windows 98 BINK1998 keys.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

/**
 * Windows 98 BINK1998 keys. Independent BigInteger implementation. Algorithm and public parameter
 * reference: https://github.com/UMSKT/writeups/blob/main/BINK.md Windows 98 parameter sets 02/03:
 * https://github.com/UMSKT/UMSKT/blob/HEAD/keys.json
 */
final class PC486Win98Keys {
    private static final BigInteger TWO = BigInteger.valueOf(2);
    private static final BigInteger THREE = BigInteger.valueOf(3);
    private static final BigInteger RADIX = BigInteger.valueOf(24);
    private static final String ALPHABET = "BCDFGHJKMPQRTVWXY2346789";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Curve[] CURVES = {
        new Curve(
                "37392568050767930319799988287205396758117017539972057881598316494924185591542182483195697473804013824755052059608001",
                "71314261946000873",
                "29126373822686368",
                "12945521200488607599028656523227600834645282385529945429027333942356897353457141653432411062448887162429396839725905",
                "28848503114551943942613290154239739502710619007562434518751494790901286961962988591861282401800949710517326509814280"),
        new Curve(
                "36344353935396613718356487407699793893725869238821772569108732609306670398289558080400955729328602471783395378286633",
                "65153636961774397",
                "12823911728474639",
                "27994076808475229758326263133362929272220571606747122907327470869596018889793463129645972572266834489354416647381824",
                "25905505044642050008028336652499541922197718613122256210203673259353739613110582288166640021538525466499440893496683"),
    };

    static String generate(boolean oem, int channel, boolean upgrade) {
        if (channel < 0 || channel > 999)
            throw new IllegalArgumentException("Channel must be 0..999");
        Curve curve = CURVES[oem ? 1 : 0];
        int serial = channel * 1000000 + RANDOM.nextInt(1000000);
        long data = ((long) serial << 1) | (upgrade ? 1 : 0);
        for (; ; ) {
            BigInteger nonce;
            do {
                nonce = new BigInteger(curve.order.bitLength(), RANDOM);
            } while (nonce.signum() == 0 || nonce.compareTo(curve.order) >= 0);
            Point r = curve.multiply(nonce);
            long hash = hash(data, r);
            // The parameter table stores K = secret * G; verification uses sG + hK.
            BigInteger signature =
                    nonce.subtract(curve.secret.multiply(BigInteger.valueOf(hash)))
                            .mod(curve.order);
            if (signature.bitLength() > 55) continue;
            BigInteger packed =
                    signature
                            .shiftLeft(59)
                            .or(BigInteger.valueOf(hash).shiftLeft(31))
                            .or(BigInteger.valueOf(data));
            char[] digits = new char[25];
            for (int i = 24; i >= 0; i--) {
                BigInteger[] qr = packed.divideAndRemainder(RADIX);
                digits[i] = ALPHABET.charAt(qr[1].intValue());
                packed = qr[0];
            }
            StringBuilder result = new StringBuilder(29);
            for (int i = 0; i < digits.length; i++) {
                if (i > 0 && i % 5 == 0) result.append('-');
                result.append(digits[i]);
            }
            return result.toString();
        }
    }

    private static long hash(long data, Point point) {
        byte[] message = new byte[100];
        for (int i = 0; i < 4; i++) message[i] = (byte) (data >>> (8 * i));
        littleEndian(point.x, message, 4);
        littleEndian(point.y, message, 52);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(message);
            long word = 0;
            for (int i = 0; i < 4; i++) word |= (digest[i] & 255L) << (8 * i);
            return (word >>> 4) & 0x0fffffffL;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 unavailable", e);
        }
    }

    private static void littleEndian(BigInteger n, byte[] target, int offset) {
        byte[] bytes = n.toByteArray();
        for (int i = 0; i < 48 && i < bytes.length; i++)
            target[offset + i] = bytes[bytes.length - 1 - i];
    }

    private static final class Point {
        final BigInteger x, y;

        Point(BigInteger x, BigInteger y) {
            this.x = x;
            this.y = y;
        }
    }

    private static final class Curve {
        final BigInteger prime, order, secret;
        final Point base;

        Curve(String p, String n, String k, String x, String y) {
            prime = new BigInteger(p);
            order = new BigInteger(n);
            secret = new BigInteger(k);
            base = new Point(new BigInteger(x), new BigInteger(y));
        }

        Point add(Point a, Point b) {
            if (a == null) return b;
            if (b == null) return a;
            BigInteger slope;
            if (a.x.equals(b.x)) {
                if (!a.y.equals(b.y) || a.y.signum() == 0) return null;
                slope =
                        a.x.multiply(a.x)
                                .multiply(THREE)
                                .add(BigInteger.ONE)
                                .multiply(a.y.multiply(TWO).modInverse(prime))
                                .mod(prime);
            } else {
                slope =
                        b.y.subtract(a.y)
                                .multiply(b.x.subtract(a.x).mod(prime).modInverse(prime))
                                .mod(prime);
            }
            BigInteger x = slope.multiply(slope).subtract(a.x).subtract(b.x).mod(prime);
            return new Point(x, slope.multiply(a.x.subtract(x)).subtract(a.y).mod(prime));
        }

        Point multiply(BigInteger scalar) {
            Point result = null, power = base;
            for (int i = 0; i < scalar.bitLength(); i++) {
                if (scalar.testBit(i)) result = add(result, power);
                power = add(power, power);
            }
            return result;
        }
    }
}
