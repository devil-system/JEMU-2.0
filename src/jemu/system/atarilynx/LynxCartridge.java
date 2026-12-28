/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Sequential cartridge ports and the eight-bit serial block address.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atarilynx;

import java.io.IOException;
import java.util.Arrays;
/** Sequential cartridge ports and the eight-bit serial block address. */
final class LynxCartridge {
    byte[][] banks = {new byte[0], new byte[0]};
    int[] page = {256, 256};
    int block, counter;
    boolean strobe, data;
    String title = "No cartridge";
    int rotation;

    void load(byte[] file, String name) throws IOException {
        int offset = 0, n0, n1 = 0;
        rotation = 0;
        if (file.length >= 64
                && file[0] == 'L'
                && file[1] == 'Y'
                && file[2] == 'N'
                && file[3] == 'X') {
            page[0] = (file[4] & 255) | ((file[5] & 255) << 8);
            page[1] = (file[6] & 255) | ((file[7] & 255) << 8);
            for (int v : page)
                if (v != 0 && v != 256 && v != 512 && v != 1024 && v != 2048)
                    throw new IOException("Unsupported LNX cartridge page size: " + v);
            n0 = page[0] * 256;
            n1 = page[1] * 256;
            offset = 64;
            title =
                    new String(file, 10, 32, java.nio.charset.StandardCharsets.ISO_8859_1)
                            .replace("\0", "")
                            .trim();
            rotation = file[58] & 255;
        } else {
            if (file.length != 65536
                    && file.length != 131072
                    && file.length != 262144
                    && file.length != 524288)
                throw new IOException("Raw LYX cartridge must be 64/128/256/512 KB");
            n0 = file.length;
            page[0] = n0 / 256;
            page[1] = 0;
            title = name;
        }
        if (file.length <= offset || file.length > offset + n0 + n1)
            throw new IOException("Invalid Atari Lynx cartridge payload size");
        banks[0] = new byte[n0];
        banks[1] = new byte[n1];
        Arrays.fill(banks[0], (byte) 255);
        Arrays.fill(banks[1], (byte) 255);
        int first = Math.min(n0, file.length - offset);
        System.arraycopy(file, offset, banks[0], 0, first);
        int second = Math.max(0, file.length - offset - first);
        if (second > 0) System.arraycopy(file, offset + first, banks[1], 0, second);
        reset();
    }

    void reset() {
        block = counter = 0;
        strobe = data = false;
    }

    void select(int n) {
        block = n & 255;
        counter = 0;
    }

    void strobe(boolean v) {
        if (v) {
            counter = 0;
            if (!strobe) block = ((block << 1) | (data ? 1 : 0)) & 255;
        }
        strobe = v;
    }

    int read(int bank) {
        byte[] b = banks[bank];
        int v =
                b.length == 0
                        ? 255
                        : b[(block * page[bank] + (counter & (page[bank] - 1))) % b.length] & 255;
        if (!strobe) counter = (counter + 1) & 2047;
        return v;
    }
}
