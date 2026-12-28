/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Original 64K + 4K one-bit video attributes; ROM/I/O overlays the low 16K.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.osborne;

import java.util.Arrays;
import jemu.core.device.memory.Memory;
/** Original 64K + 4K one-bit video attributes; ROM/I/O overlays the low 16K. */
public final class OsborneMemory extends Memory {
    final byte[] ram = new byte[65536], attr = new byte[4096];
    byte[] rom;
    final Osborne machine;
    boolean romMode = true, attributeBank, ff4 = true, ff6 = true;

    OsborneMemory(Osborne m) {
        super("Osborne 1 RAM", 65536);
        machine = m;
        Arrays.fill(attr, (byte) 255);
    }

    public void reset() {
        romMode = true;
        attributeBank = false;
        ff4 = ff6 = true;
    }

    public int readByte(int a) {
        a &= 65535;
        if (a >= 0xf000 && attributeBank) return attr[a & 4095] & 255;
        if (romMode && a < 0x4000)
            return a < 0x2000 ? rom[a & 4095] & 255 : machine.ioRead(a & 4095);
        return ram[a] & 255;
    }

    public int writeByte(int a, int v) {
        a &= 65535;
        v &= 255;
        if (a >= 0xf000 && attributeBank) attr[a & 4095] = (byte) (v | 127);
        else if (romMode && a < 0x4000) {
            if (a >= 0x2000) machine.ioWrite(a & 4095, v);
        } else ram[a] = (byte) v;
        return v;
    }

    void bank(int port) {
        switch (port & 3) {
            case 0:
                if (!romMode) {
                    romMode = true;
                    ff4 = ff6;
                }
                break;
            case 1:
                ff4 = ff6 = true;
                romMode = false;
                break;
            case 2:
                attributeBank = true;
                break;
            case 3:
                attributeBank = false;
                break;
        }
    }

    void m1() {
        if (!romMode) {
            romMode = !ff4;
            ff4 = ff6;
        }
        ff6 = true;
    }

    void interruptAck() {
        if (!romMode) romMode = !ff4;
        ff4 = false;
        ff6 = true;
    }

    public byte[] getRAM() {
        return ram;
    }

    public boolean isROMEnabled() {
        return romMode;
    }
}
