/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Tele Disk Lzh hardware component for Amstrad PCW.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

/* TeleDisk LZHUF decoding, adapted from LibDsk comptlzh.c.
 * Copyright (C) 2002, 2014 John Elliott; based on Will Kranz's tdlzhuf.c,
 * Haruhiko Okumura's LZSS and Haruyasu Yoshizaki's adaptive Huffman coding.
 * LGPL-2.0-or-later. No warranty; see https://www.gnu.org/licenses/old-licenses/lgpl-2.0.html
 * Java streaming adaptation for JEMU.
 */
package jemu.system.pcw;

import java.io.*;
import java.util.Arrays;

final class TeleDiskLzh extends InputStream {
    private static final int SYMBOLS = 314, TREE = 627, ROOT = 626;
    private final InputStream input;
    private final int[] frequency = new int[TREE + 1];
    private final int[] child = new int[TREE];
    private final int[] parent = new int[TREE + SYMBOLS];
    private final byte[] window = new byte[4096];
    private int bits, bitCount, write = 4036, copy, remaining;

    TeleDiskLzh(InputStream input) {
        this.input = input;
        Arrays.fill(window, 0, write, (byte) 32);
        for (int i = 0; i < SYMBOLS; i++) {
            frequency[i] = 1;
            child[i] = TREE + i;
            parent[TREE + i] = i;
        }
        for (int i = 0, j = SYMBOLS; j <= ROOT; i += 2, j++) {
            frequency[j] = frequency[i] + frequency[i + 1];
            child[j] = i;
            parent[i] = parent[i + 1] = j;
        }
        frequency[TREE] = 65535;
    }

    private int bit() throws IOException {
        if (bitCount == 0) {
            bits = input.read();
            if (bits < 0) throw new EOFException("Truncated TD0 LZH stream");
            bitCount = 8;
        }
        return bits >>> --bitCount & 1;
    }

    private int position() throws IOException {
        int code = 0, canonical = 0, previousLength = 3;
        int[] lengths = {1, 3, 8, 12, 24, 16};
        int symbol = 0;
        // Canonical prefix for the upper six displacement bits.
        for (int length = 1; length <= 8; length++) {
            code = code << 1 | bit();
            if (length < 3) continue;
            if (length != previousLength) canonical <<= 1;
            int count = lengths[length - 3];
            if (code >= canonical && code < canonical + count) {
                int value = (symbol + code - canonical) << 6;
                for (int i = 5; i >= 0; i--) value |= bit() << i;
                return value;
            }
            canonical += count;
            symbol += count;
            previousLength = length;
        }
        throw new IOException("Invalid LZH displacement");
    }

    private void rebuild() {
        int leaves = 0;
        for (int i = 0; i < TREE; i++)
            if (child[i] >= TREE) {
                frequency[leaves] = (frequency[i] + 1) >>> 1;
                child[leaves++] = child[i];
            }
        for (int i = 0, j = SYMBOLS; j < TREE; i += 2, j++) {
            int sum = frequency[i] + frequency[i + 1], k = j;
            while (k > 0 && frequency[k - 1] > sum) k--;
            System.arraycopy(frequency, k, frequency, k + 1, j - k);
            System.arraycopy(child, k, child, k + 1, j - k);
            frequency[k] = sum;
            child[k] = i;
        }
        for (int i = 0; i < TREE; i++) {
            parent[child[i]] = i;
            if (child[i] < TREE) parent[child[i] + 1] = i;
        }
    }

    private void update(int symbol) {
        if (frequency[ROOT] == 0x8000) rebuild();
        int node = parent[symbol + TREE];
        do {
            int weight = ++frequency[node], swap = node + 1;
            if (weight > frequency[swap]) {
                while (weight > frequency[swap + 1]) swap++;
                frequency[node] = frequency[swap];
                frequency[swap] = weight;
                int a = child[node], b = child[swap];
                child[node] = b;
                child[swap] = a;
                parent[a] = swap;
                if (a < TREE) parent[a + 1] = swap;
                parent[b] = node;
                if (b < TREE) parent[b + 1] = node;
                node = swap;
            }
            node = parent[node];
        } while (node != 0);
    }

    @Override
    public int read() throws IOException {
        if (remaining == 0) {
            int symbol = child[ROOT];
            while (symbol < TREE) symbol = child[symbol + bit()];
            symbol -= TREE;
            update(symbol);
            if (symbol < 256) return emit(symbol);
            copy = (write - position() - 1) & 4095;
            remaining = symbol - 253;
        }
        int value = window[copy] & 255;
        copy = (copy + 1) & 4095;
        remaining--;
        return emit(value);
    }

    private int emit(int value) {
        window[write] = (byte) value;
        write = (write + 1) & 4095;
        return value;
    }
}
