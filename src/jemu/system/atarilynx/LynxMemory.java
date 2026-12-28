/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Atari Lynx.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atarilynx;

import jemu.core.device.memory.Memory;
import java.util.Arrays;

public final class LynxMemory extends Memory {
    final byte[] ram = new byte[65536], rom = new byte[512];
    int map;
    final AtariLynx owner;

    LynxMemory(AtariLynx o) {
        super("Atari Lynx memory", 16);
        owner = o;
        Arrays.fill(rom, (byte) 0xea);
        rom[0x1fc] = (byte) 0x80;
        rom[0x1fd] = (byte) 0xff;
        rom[0x1fe] = (byte) 0x80;
        rom[0x1ff] = (byte) 0xff;
    }

    public int readByte(int a) {
        a &= 65535;
        if (a < 0xfc00) return ram[a] & 255;
        if (a == 0xfff9) return map;
        if (a == 0xfff8) return ram[a] & 255;
        if (a < 0xfd00) return (map & 1) == 0 ? owner.suzy.read(a & 255) : ram[a] & 255;
        if (a < 0xfe00) return (map & 2) == 0 ? owner.mikey.read(a & 255) : ram[a] & 255;
        return (map & (a >= 0xfffa ? 8 : 4)) == 0 ? rom[a & 511] & 255 : ram[a] & 255;
    }

    public int writeByte(int a, int v) {
        a &= 65535;
        v &= 255;
        if (a == 0xfff9) {
            map = v;
            return v;
        }
        if (a >= 0xfc00 && a < 0xfd00 && (map & 1) == 0) {
            owner.suzy.write(a & 255, v);
            return v;
        }
        if (a >= 0xfd00 && a < 0xfe00 && (map & 2) == 0) {
            owner.mikey.write(a & 255, v);
            return v;
        }
        ram[a] = (byte) v;
        return v;
    }

    int word(int a) {
        return (ram[a & 65535] & 255) | ((ram[(a + 1) & 65535] & 255) << 8);
    }

    int get(int a) {
        return ram[a & 65535] & 255;
    }

    void put(int a, int v) {
        ram[a & 65535] = (byte) v;
    }
}
