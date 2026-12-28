/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides shared platform, parsing, file and reflection utilities.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.wav2cpc;

final class Util {
    static void putWord(byte[] b, int p, int v) {
        b[p] = (byte) v;
        b[p + 1] = (byte) (v >>> 8);
    }

    static void put24Bit(byte[] b, int p, int v) {
        putWord(b, p, v);
        b[p + 2] = (byte) (v >>> 16);
    }
}
