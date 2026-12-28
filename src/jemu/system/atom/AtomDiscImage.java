/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Atom DOS uses the same ten 256-byte sectors per track as early Acorn DFS.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atom;

import java.util.Arrays;
import java.nio.charset.StandardCharsets;
import jemu.system.bbc.BBCDiscImage;

/** Atom DOS uses the same ten 256-byte sectors per track as early Acorn DFS. */
public final class AtomDiscImage extends BBCDiscImage {
    public AtomDiscImage(String name, byte[] data) {
        super(name, data);
        sectors = Arrays.copyOf(sectors, Math.max(1, (data.length + 2559) / 2560));
        // Writes affect the inserted medium; host files change only on Save SSD as.
        setFilePath(null);
    }

    @Override
    public int[] getSectorID(int cylinder, int head, int index) {
        return new int[] {cylinder, head, index, 1};
    }

    public static AtomDiscImage blank() {
        byte[] data = new byte[40 * 10 * 256];
        byte[] title = "JEMU ATOM   ".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(title, 0, data, 0, 8);
        System.arraycopy(title, 8, data, 256, 4);
        data[262] = 1;
        data[263] = (byte) 144;
        return new AtomDiscImage("JEMU ATOM — blank 40-track SSD", data);
    }
}
