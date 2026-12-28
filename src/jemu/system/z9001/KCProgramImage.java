/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Header-addressed native KC programs; cassette waveform emulation is separate.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

/* KC headers follow JKCEMU FileInfo/FileSaver by Jens Mueller (GPL v3). */
package jemu.system.z9001;

import java.io.*;
import java.util.Arrays;

/** Header-addressed native KC programs; cassette waveform emulation is separate. */
final class KCProgramImage {
    final int address, start;
    final byte[] data;

    private KCProgramImage(int address, int start, byte[] data) {
        this.address = address;
        this.start = start;
        this.data = data;
    }

    private static int word(byte[] b, int p) {
        return (b[p] & 255) | ((b[p + 1] & 255) << 8);
    }

    static KCProgramImage decode(byte[] input) throws IOException {
        byte[] b = input;
        boolean inclusive = false;
        byte[] magic = "\u00c3KC-TAPE by AF. ".getBytes("ISO-8859-1");
        if (b.length >= 16 && Arrays.equals(Arrays.copyOf(b, 16), magic)) {
            if (b.length < 145) throw new IOException("Truncated KC-TAP header");
            inclusive = b[16] == 0; // Z9001: inclusive end; KC85: exclusive end.
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int p = 16; p < b.length; p += 129) {
                if (p + 129 > b.length) throw new IOException("Truncated KC-TAP block");
                out.write(b, p + 1, 128);
            }
            b = out.toByteArray();
        }
        if (b.length < 128 || ((b[16] & 255) != 2 && (b[16] & 255) != 3))
            throw new IOException("Expected KCC or native KC-TAP program (not tokenized BASIC)");
        int address = word(b, 17), end = word(b, 19);
        int length = (end - address + (inclusive ? 1 : 0)) & 65535;
        if (length == 0 || address + length > 65536 || b.length - 128 < length)
            throw new IOException("Invalid or truncated KC program range");
        int start = (b[16] & 255) == 3 ? word(b, 21) : -1;
        if (start == 0 || start == 65535) start = -1;
        return new KCProgramImage(address, start, Arrays.copyOfRange(b, 128, 128 + length));
    }
}
