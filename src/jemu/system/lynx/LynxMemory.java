/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Camputers Lynx.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.lynx;

import java.util.Arrays;
import jemu.core.device.memory.Memory;

/** Lynx RAM/ROM decode. Hardware tables checked against MAME (BSD-3-Clause). */
public final class LynxMemory extends Memory {
    final byte[] rom = new byte[65536], user = new byte[65536], video = new byte[65536];
    private final int model;
    int bank, control, diskControl;

    LynxMemory(int model) {
        super("Lynx banked memory", 65536);
        this.model = model;
        Arrays.fill(rom, (byte) 255);
    }

    public void reset() {
        bank = control = diskControl = 0;
    }

    void rom(int at, byte[] b) {
        if (b != null) System.arraycopy(b, 0, rom, at, Math.min(b.length, rom.length - at));
    }

    private int userAddress(int a) {
        return model == 48 ? ((a & 0x4000) != 0 ? 0x6000 : 0x8000) | (a & 8191) : a;
    }

    public int readByte(int address) {
        int a = address & 65535, kind = 0;
        boolean overlay;
        if (model == 128) {
            int active = bank ^ 0x8c,
                    r =
                            ((active >>> 3) & 1)
                                    | ((active >>> 1) & 2)
                                    | ((active << 1) & 4)
                                    | ((active << 3) & 8);
            if ((r & 2) != 0) r &= 7;
            if ((r & 4) != 0) kind = 2;
            else if ((r & 2) != 0) kind = 1;
            else if ((r & 8) != 0) kind = 4;
            overlay = (r & 1) != 0 || kind == 0;
            if (overlay && a < 0x6000 || kind == 0) return rom[a] & 255;
            if (kind == 1) {
                if (overlay && a >= 0xe000 && (diskControl & 16) == 0) return rom[a] & 255;
                return user[a] & 255;
            }
            return kind == 2 ? video[a] & 255 : 255;
        }
        int active = bank ^ 0x31;
        if ((active & 0x40) != 0 && (control & 12) != 12) kind = (control & 12) == 4 ? 3 : 2;
        else if ((active & 0x20) != 0) kind = 1;
        overlay = (active & 16) != 0 || kind == 0;
        if (overlay && a < 0x6000 || kind == 0) return rom[a] & 255;
        if (kind == 1) {
            if (a >= 0xe000 && (diskControl & 16) == 0 && model != 48) return rom[a] & 255;
            return user[userAddress(a)] & 255;
        }
        return video[(kind == 2 ? 0 : 0x4000) | ((a & 0x4000) != 0 ? 0x2000 : 0) | (a & 8191)]
                & 255;
    }

    public int writeByte(int address, int value) {
        int a = address & 65535;
        byte v = (byte) value;
        if (model == 128) {
            int active = bank ^ 0x8c;
            if ((active & 0x80) != 0) user[a] = v;
            if ((active & 0x40) != 0) video[a] = v;
        } else {
            int active = bank ^ 0x31;
            if ((active & 1) != 0) user[userAddress(a)] = v;
            int at = ((a & 0x4000) != 0 ? 0x2000 : 0) | (a & 8191);
            if ((active & 2) != 0 && (control & 4) == 0) video[at] = v;
            if ((active & 4) != 0 && (control & 8) == 0) video[0x4000 | at] = v;
        }
        return value & 255;
    }

    int plane(int color, int offset) {
        return plane(color, offset, control);
    }

    int plane(int color, int offset, int displayControl) {
        // CASEN gates CPU memory access; it does not select zero as RGB data.
        if (model == 128) {
            int base =
                    color == 0
                            ? 0
                            : color == 1 ? 0x4000 : (displayControl & 16) != 0 ? 0xc000 : 0x8000;
            return video[base | (offset & 16383)] & 255;
        }
        int base =
                color == 0 ? 0x2000 : color == 1 ? 0 : (displayControl & 16) != 0 ? 0x4000 : 0x6000;
        return video[base | (offset & 8191)] & 255;
    }
}
