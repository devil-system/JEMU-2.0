/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Amiga020 Timing hardware component for Amiga.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

/**
 * Nominal 68020 timings for common integer loops. Unhandled and full-indexed instructions retain
 * the core's existing path. Chip-bus waits are added by Amiga1200Cpu, separately from these
 * complete instruction costs. Timing reference: Musashi m68k_in.c / m68kmake.c, CPU_TYPE_020
 * column.
 *
 * <p>Copyright Karl Stenerud. All rights reserved. Permission is hereby granted, free of charge, to
 * any person obtaining a copy of this software and associated documentation files (the "Software"),
 * to deal in the Software without restriction, including without limitation the rights to use,
 * copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to
 * permit persons to whom the Software is furnished to do so, subject to the following conditions:
 * The above copyright notice and this permission notice shall be included in all copies or
 * substantial portions of the Software. THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY
 * KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS
 * FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS
 * BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR
 * OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS
 * IN THE SOFTWARE.
 */
final class Amiga020Timing {
    private Amiga020Timing() {}

    private static int ea(int mode, int reg, boolean longSize) {
        switch (mode) {
            case 0:
            case 1:
                return 0;
            case 2:
            case 3:
                return 4;
            case 4:
            case 5:
                return 5;
            case 6:
                return -1; // full-extension and indirect costs are dynamic
            case 7:
                switch (reg) {
                    case 0:
                    case 1:
                        return 4;
                    case 2:
                        return 5;
                    case 4:
                        return longSize ? 4 : 2;
                    default:
                        return -1;
                }
            default:
                return -1;
        }
    }
    // Most instruction costs depend only on the opcode. Decode them once,
    // not again after every executed instruction (64 KiB, no guest-code cache).
    private static final byte[] COST = new byte[65536];
    private static final int CONDITIONAL_BRANCH = -2, DBF = -3;

    static {
        for (int op = 0; op < COST.length; op++) {
            int cost = computeCycles(op, 0, false);
            if ((op & 0xF000) == 0x6000 && ((op >>> 8) & 15) > 1) cost = CONDITIONAL_BRANCH;
            if ((op & 0xFFF8) == 0x51C8) cost = DBF;
            COST[op] = (byte) cost;
        }
    }

    static int cycles(int op, int postDataRegister, boolean branchCondition) {
        int cost = COST[op & 65535];
        if (cost == CONDITIONAL_BRANCH) return branchCondition ? 6 : 4;
        if (cost == DBF) return (postDataRegister & 65535) == 65535 ? 10 : 6;
        return cost;
    }

    private static int computeCycles(int op, int postDataRegister, boolean branchCondition) {
        int top = op >>> 12, mode = (op >>> 3) & 7, reg = op & 7, size = (op >>> 6) & 3;
        if (top >= 1 && top <= 3) {
            int sm = mode, sr = reg, dm = (op >>> 6) & 7, dr = (op >>> 9) & 7;
            int source = ea(sm, sr, top == 2);
            if (source < 0 || dm == 6 || (dm == 7 && dr > 1)) return -1;
            int destination = dm < 2 ? 2 : dm == 4 || dm == 5 ? 5 : 4;
            return destination + source;
        }
        if (top == 7 && (op & 0x100) == 0) return 2; // MOVEQ
        int immediate = op & 0xff00;
        if (top == 0
                && size < 3
                && (immediate == 0
                        || immediate == 0x0200
                        || immediate == 0x0400
                        || immediate == 0x0600
                        || immediate == 0x0a00
                        || immediate == 0x0c00)
                && !(mode == 7 && reg == 4)) {
            int extra = ea(mode, reg, size == 2);
            return extra < 0 ? -1 : mode == 0 ? 2 : (immediate == 0x0c00 ? 2 : 4) + extra;
        }
        if (top == 6) {
            int condition = (op >>> 8) & 15;
            if (condition == 1) return -1; // BSR: retain stack/bus timing
            if (condition == 0) return 10;
            return branchCondition ? 6 : 4;
        }
        if ((op & 0xfff8) == 0x51c8) return (postDataRegister & 65535) == 65535 ? 10 : 6; // DBF
        if (top == 5 && size != 3) {
            int extra = ea(mode, reg, size == 2);
            return extra < 0 ? -1 : (mode < 2 ? 2 : 4 + extra);
        }
        if (top == 14 && size != 3) return (op & 32) == 0 ? 4 : 6; // register shifts/rotates
        if (top == 11) {
            int opmode = (op >>> 6) & 7;
            if ((op & 0xf138) == 0xb108) return -1; // CMPM
            int extra = ea(mode, reg, opmode == 2 || opmode == 6 || opmode == 7);
            if (extra < 0) return -1;
            if (opmode < 4 || opmode == 7) return 2 + extra; // CMP/CMPA
            return mode == 0 ? 2 : 4 + extra; // EOR
        }
        if (top == 8 || top == 9 || top == 12 || top == 13) {
            int opmode = (op >>> 6) & 7;
            if ((top == 8 || top == 12) && (opmode == 3 || opmode == 7)) return -1; // MUL/DIV
            if ((op & 0x100) != 0 && mode < 2 && opmode >= 4 && opmode <= 6)
                return -1; // BCD, EXG, ADDX/SUBX
            int extra = ea(mode, reg, opmode == 2 || opmode == 6 || opmode == 7);
            if (extra < 0) return -1;
            if (opmode < 4 || opmode == 7) return 2 + extra; // ea -> Dn or ADDA/SUBA
            return 4 + extra;
        }
        int unary = op & 0xff00;
        if (size < 3
                && (unary == 0x4200 || unary == 0x4400 || unary == 0x4600 || unary == 0x4a00)) {
            int extra = ea(mode, reg, size == 2);
            return extra < 0 ? -1 : unary == 0x4a00 ? 2 + extra : mode == 0 ? 2 : 4 + extra;
        }
        return -1;
    }
}
