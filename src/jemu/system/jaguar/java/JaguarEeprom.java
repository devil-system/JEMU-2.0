/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Jaguar Eeprom hardware component for Atari Jaguar.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.jaguar.java;

import java.util.Arrays;

/** NM93C14 serial EEPROM. GPIO0 clocks data; reading DO is side-effect-free. */
final class JaguarEeprom {
    final int[] words = new int[64];
    private boolean enabled;
    private int command, bits, data, dataBits, operation, address, outputBits;

    JaguarEeprom() {
        Arrays.fill(words, 65535);
        reset();
    }

    void reset() {
        enabled = false;
        select();
    }

    void select() {
        command = bits = data = dataBits = operation = address = outputBits = 0;
    }

    int output() {
        return operation == 2 ? outputBits == 16 ? 0 : (words[address] >>> outputBits) & 1 : 1;
    }

    void clock() {
        if (operation == 2) {
            if (outputBits > 0) outputBits--;
            else select();
        }
    }

    void bit(int v) {
        v &= 1;
        if (operation == 2) {
            clock();
            return;
        }
        if (operation == 1 || operation == 4) {
            data = (data << 1) | v;
            if (++dataBits == 16) {
                if (enabled) {
                    if (operation == 4) Arrays.fill(words, data & 65535);
                    else words[address] = data & 65535;
                }
                select();
            }
            return;
        }
        if (bits == 0 && v == 0) return;
        command = (command << 1) | v;
        if (++bits < 9) return;
        operation = (command >>> 6) & 3;
        address = command & 63;
        if (operation == 2) {
            outputBits = 16;
            return;
        }
        if (operation == 3) {
            if (enabled) words[address] = 65535;
            select();
            return;
        }
        if (operation == 0) {
            int extra = address >>> 4;
            if (extra == 0) enabled = false;
            else if (extra == 3) enabled = true;
            else if (extra == 2) {
                if (enabled) Arrays.fill(words, 65535);
            } else {
                operation = 4;
                dataBits = data = 0;
                return;
            }
            select();
        }
    }

    void save(java.io.DataOutput out) throws java.io.IOException {
        for (int w : words) out.writeShort(w);
        out.writeBoolean(enabled);
        for (int v : new int[] {command, bits, data, dataBits, operation, address, outputBits})
            out.writeInt(v);
    }

    void load(java.io.DataInput in) throws java.io.IOException {
        for (int i = 0; i < 64; i++) words[i] = in.readUnsignedShort();
        enabled = in.readBoolean();
        command = in.readInt();
        bits = in.readInt();
        data = in.readInt();
        dataBits = in.readInt();
        operation = in.readInt();
        address = in.readInt();
        outputBits = in.readInt();
        if (address < 0 || address >= 64 || outputBits < 0 || outputBits > 16)
            throw new java.io.IOException("Invalid EEPROM snapshot");
    }
}
