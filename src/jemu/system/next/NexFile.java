/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Strict NEX V1.0--V1.2 parser.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.next;

import java.io.*;
import java.util.*;

/** Strict NEX V1.0--V1.2 parser. Validation is complete before machine changes. */
final class NexFile {
    private byte[] header, palette;
    private final Map<Integer, byte[]> banks = new LinkedHashMap<Integer, byte[]>();
    private final Map<Integer, byte[]> screens = new LinkedHashMap<Integer, byte[]>();

    static NexFile parse(byte[] data) throws IOException {
        if (data == null || data.length < 512) throw new IOException("Truncated NEX header");
        NexFile n = new NexFile();
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        n.header = block(in, 512);
        if (!new String(n.header, 0, 4, "US-ASCII").equals("Next"))
            throw new IOException("Invalid NEX signature");
        String version = new String(n.header, 4, 4, "US-ASCII");
        if (!version.equals("V1.0") && !version.equals("V1.1") && !version.equals("V1.2"))
            throw new IOException("Unsupported NEX version: " + version);
        int flags = n.header[10] & 255;
        if ((flags & 0x60) != 0) throw new IOException("Unsupported NEX screen flags");
        if (flags != 0 && (flags & 128) == 0) n.palette = block(in, 512);
        int[] size = {49152, 6912, 12288, 12288, 12288};
        for (int i = 0; i < 5; i++)
            if ((flags & (1 << i)) != 0) n.screens.put(1 << i, block(in, size[i]));
        int[] order = new int[112];
        int[] first = {5, 2, 0, 1, 3, 4, 6, 7};
        System.arraycopy(first, 0, order, 0, 8);
        for (int i = 8; i < 112; i++) order[i] = i;
        for (int bank : order) if (n.header[18 + bank] != 0) n.banks.put(bank, block(in, 16384));
        if (n.banks.size() != (n.header[9] & 255))
            throw new IOException("NEX bank count does not match bitmap");
        if ((n.header[139] & 255) >= 112) throw new IOException("Invalid NEX entry bank");
        return n;
    }

    private static byte[] block(DataInputStream in, int length) throws IOException {
        byte[] b = new byte[length];
        in.readFully(b);
        return b;
    }

    private int word(int a) {
        return (header[a] & 255) | ((header[a + 1] & 255) << 8);
    }

    void apply(SpectrumNext next) {
        if (palette != null) {
            next.writeNextReg(0x43, 0x10);
            next.writeNextReg(0x40, 0);
            for (byte v : palette) next.writeNextReg(0x44, v & 255);
        }
        for (Map.Entry<Integer, byte[]> e : screens.entrySet()) {
            int address = e.getKey() == 1 ? 9 * 16384 : 5 * 16384;
            for (byte v : e.getValue()) next.nextMemory.physicalWrite(address++, v);
            if (e.getKey() == 1) next.writeNextReg(0x69, 128);
            if (e.getKey() == 4) next.writeNextReg(0x15, 128);
        }
        for (Map.Entry<Integer, byte[]> e : banks.entrySet())
            System.arraycopy(e.getValue(), 0, next.nextMemory.getRamBank(e.getKey()), 0, 16384);
        next.writePort(0xfe, header[11] & 7);
        next.writeNextReg(7, 3);
        next.launch(word(14), word(12), header[139] & 255);
    }
}
