/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Caches decoded x86 instruction blocks for the interpreter frontend.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

/** Lazy basic-block plans. No speculative fetches or cached guest bytes. */
final class I486BlockDecoder {
    private static final int SLOTS = 8192, MAX_OPERATIONS = 32;

    static final class Operation {
        final int eip;
        int opcode = -1, kind, prefixes = -1;

        Operation(int eip) {
            this.eip = eip;
        }
    }

    private static final class Block {
        final int csBase, start, mode;
        final Operation[] ops = new Operation[MAX_OPERATIONS];
        int count;

        Block(int csBase, int start, int mode) {
            this.csBase = csBase;
            this.start = start;
            this.mode = mode;
        }
    }

    private final Block[] cache = new Block[SLOTS];
    private Block current;
    private int cursor, expectedEip;
    private long created, hits;

    Operation begin(int csBase, int eip, int mode) {
        if (current == null
                || current.csBase != csBase
                || current.mode != mode
                || eip != expectedEip
                || cursor == MAX_OPERATIONS
                || (cursor < current.count && current.ops[cursor].eip != eip)) {
            int key = (csBase + eip) ^ (eip >>> 8) ^ (mode * 0x9e37);
            int slot = (key ^ (key >>> 13)) & (SLOTS - 1);
            Block block = cache[slot];
            if (block == null
                    || block.csBase != csBase
                    || block.start != eip
                    || block.mode != mode) {
                block = new Block(csBase, eip, mode);
                cache[slot] = block;
                created++;
            } else hits++;
            current = block;
            cursor = 0;
        }
        if (cursor == current.count) current.ops[current.count++] = new Operation(eip);
        return current.ops[cursor];
    }

    void prepare(Operation op, int opcode) {
        if (op.opcode != opcode) {
            op.opcode = opcode;
            op.kind = kind(opcode);
            current.count = cursor + 1; // Discard plans after changed instruction length.
        }
    }

    void finish(Operation op, int csBase, int eip) {
        if (endsBlock(op.opcode)
                || current.csBase != csBase
                || ((csBase + op.eip) >>> 12) != ((csBase + eip) >>> 12)) {
            abort();
            return;
        }
        expectedEip = eip;
        cursor++;
    }

    void abort() {
        current = null;
        cursor = 0;
    }

    String statistics() {
        return "blocks=" + created + " reused=" + hits;
    }

    private static boolean endsBlock(int opcode) {
        return opcode == 0x0f
                || (opcode >= 0x70 && opcode <= 0x7f)
                || (opcode >= 0xe0 && opcode <= 0xef)
                || opcode == 0x9a
                || opcode == 0xc2
                || opcode == 0xc3
                || (opcode >= 0xca && opcode <= 0xcf)
                || opcode == 0xf4
                || opcode == 0xff;
    }

    private static int kind(int opcode) {
        if (opcode < 0x40 && (opcode & 7) < 6) return (opcode & 7) + 1;
        if (opcode >= 0x40 && opcode < 0x60) return 7 + ((opcode - 0x40) >>> 3);
        if (opcode >= 0x88 && opcode <= 0x8b) return 11 + opcode - 0x88;
        if (opcode >= 0xb0 && opcode <= 0xbf) return 15 + ((opcode - 0xb0) >>> 3);
        if (opcode == 0x90) return 17;
        if (opcode == 0x80 || opcode == 0x82) return 18;
        if (opcode == 0x81) return 19;
        if (opcode == 0x83) return 20;
        if (opcode >= 0x70 && opcode <= 0x7f) return 22;
        if (opcode == 0xc6) return 23;
        if (opcode == 0xc7) return 24;
        return 0;
    }
}
