/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      CMOS extensions isolated from the NMOS 6502 used by other machines.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atarilynx;

import jemu.core.cpu.MC6502;

/** CMOS extensions isolated from the NMOS 6502 used by other machines. */
public final class LynxCPU extends MC6502 {
    private boolean sleep, stop;
    private int opcode, writes;
    private boolean rmw;

    public LynxCPU() {
        super(4000000);
    }

    public void reset() {
        super.reset();
        sleep = stop = false;
    }

    public void sleep() {
        sleep = true;
    }

    public void wake() {
        sleep = false;
    }

    public void jump(int address) {
        PC = address & 65535;
    }

    private void irq() {
        readPC();
        readPC();
        pushWord(PC);
        push(P & ~FB);
        P = (P | FI) & ~FD;
        PC = readByte(65534) | (readByte(65535) << 8);
    }

    public int executeOneInstruction() {
        long start = cycles;
        if (stop) {
            cycle();
            return 1;
        }
        if (interruptPending != 0) {
            sleep = false;
            int next = memory.readByte(PC);
            if ((P & FI) == 0 && (next & 7) != 3) {
                irq();
                return (int) (cycles - start);
            }
        }
        if (sleep) {
            cycle();
            return 1;
        }
        AtariLynx machine = host;
        if (machine != null && machine.bootTrap(PC)) return (int) (cycles - start);
        opcode = fetch();
        writes = 0;
        rmw =
                OFFICIAL[opcode]
                        && (opcode < 0x80 || opcode >= 0xc0)
                        && ((opcode & 0x1f) == 6
                                || (opcode & 0x1f) == 14
                                || (opcode & 0x1f) == 22
                                || (opcode & 0x1f) == 30);
        switch (opcode) {
            case 0x00:
                fetch();
                pushWord(PC);
                push(P | FB | FU);
                P = (P | FI) & ~FD;
                PC = readByte(65534) | (readByte(65535) << 8);
                break;
            case 0x04:
            case 0x0c:
            case 0x14:
            case 0x1c:
                {
                    int a = (opcode & 8) != 0 ? fetchWord() : fetch(), v = readByte(a);
                    P = (P & ~FZ) | ((A & v) == 0 ? FZ : 0);
                    readByte(a);
                    writeByte(a, (opcode & 16) != 0 ? v & ~A : v | A);
                    break;
                }
            case 0x12:
            case 0x32:
            case 0x52:
            case 0x72:
            case 0x92:
            case 0xb2:
            case 0xd2:
            case 0xf2:
                {
                    int z = fetch(), a = readByte(z) | (readByte((z + 1) & 255) << 8);
                    if (opcode == 0x92) writeByte(a, A);
                    else {
                        int v = readByte(a);
                        switch (opcode) {
                            case 0x12:
                                A = setNZ(A | v);
                                break;
                            case 0x32:
                                A = setNZ(A & v);
                                break;
                            case 0x52:
                                A = setNZ(A ^ v);
                                break;
                            case 0x72:
                                adc(v);
                                break;
                            case 0xb2:
                                A = setNZ(v);
                                break;
                            case 0xd2:
                                {
                                    int d = A - v;
                                    P = (P & ~FC) | (d >= 0 ? FC : 0);
                                    setNZ(d & 255);
                                    break;
                                }
                            case 0xf2:
                                sbc(v);
                                break;
                        }
                    }
                    break;
                }
            case 0x1a:
                readPC();
                A = setNZ((A + 1) & 255);
                break;
            case 0x3a:
                readPC();
                A = setNZ((A - 1) & 255);
                break;
            case 0x34:
                {
                    int z = fetch();
                    readByte(z);
                    bit((z + X) & 255);
                    break;
                }
            case 0x3c:
                {
                    int a = fetchWord();
                    bit((a + X) & 65535);
                    if ((a & 0xff00) != ((a + X) & 0xff00)) cycle();
                    break;
                }
            case 0x89:
                {
                    int v = fetch();
                    P = (P & ~FZ) | ((v & A) == 0 ? FZ : 0);
                    break;
                }
            case 0x5a:
                readPC();
                push(Y);
                break;
            case 0x7a:
                readPC();
                Y = setNZ(popFirst());
                break;
            case 0xda:
                readPC();
                push(X);
                break;
            case 0xfa:
                readPC();
                X = setNZ(popFirst());
                break;
            case 0x64:
                writeByte(fetch(), 0);
                break;
            case 0x74:
                writeByte(zprmw(X), 0);
                break;
            case 0x9c:
                writeByte(fetchWord(), 0);
                break;
            case 0x9e:
                {
                    int a = fetchWord();
                    cycle();
                    writeByte((a + X) & 65535, 0);
                    break;
                }
            case 0x6c:
                {
                    int a = fetchWord();
                    PC = readByte(a) | (readByte((a + 1) & 65535) << 8);
                    cycle();
                    break;
                }
            case 0x7c:
                {
                    int a = (fetchWord() + X) & 65535;
                    cycle();
                    PC = readByte(a) | (readByte((a + 1) & 65535) << 8);
                    break;
                }
            case 0x80:
                branch(true);
                break;
            case 0xcb:
            case 0xdb:
                break; // Reserved one-byte NOPs on the Lynx I CPU.
            default:
                if (OFFICIAL[opcode]) executeOpcode(opcode);
                else nop(opcode);
                break;
        }
        return (int) (cycles - start);
    }

    AtariLynx host;
    // A CMOS RMW performs a dummy read, never the NMOS dummy write to an I/O register.
    public int writeByte(int a, int v) {
        if (rmw && ++writes == 1) {
            readByte(a);
            return v;
        }
        return super.writeByte(a, v);
    }

    private void nop(int op) {
        switch (op) {
            case 0x02:
            case 0x22:
            case 0x42:
            case 0x62:
            case 0x82:
            case 0xc2:
            case 0xe2:
                fetch();
                break;
            case 0x44:
                readByte(fetch());
                break;
            case 0x54:
            case 0xd4:
            case 0xf4:
                zprd(X);
                break;
            case 0x5c:
                fetchWord();
                for (int i = 0; i < 5; i++) cycle();
                break;
            case 0xdc:
            case 0xfc:
                fetchWord();
                cycle();
                break;
            default:
                if ((op & 7) != 3) cycle();
        }
    }

    protected void adc(int v) {
        if ((P & FD) == 0) {
            super.adc(v);
            return;
        }
        int a = A, c = P & 1, lo = (a & 15) + (v & 15) + c;
        if (lo > 9) lo += 6;
        int hi = (a >> 4) + (v >> 4) + (lo > 15 ? 1 : 0);
        P = (P & ~FV) | ((~(a ^ v) & (a ^ (hi << 4)) & 128) != 0 ? FV : 0);
        if (hi > 9) hi += 6;
        P = (P & ~FC) | (hi > 15 ? FC : 0);
        A = setNZ(((hi << 4) | (lo & 15)) & 255);
        cycle();
    }

    protected void sbc(int v) {
        if ((P & FD) == 0) {
            super.sbc(v);
            return;
        }
        int a = A,
                b = 1 - (P & 1),
                d = a - v - b,
                lo = (a & 15) - (v & 15) - b,
                hi = (a >> 4) - (v >> 4);
        if (lo < 0) {
            lo -= 6;
            hi--;
        }
        P = (P & ~(FC | FV)) | (d >= 0 ? FC : 0) | (((a ^ v) & (a ^ d) & 128) != 0 ? FV : 0);
        if (hi < 0) hi -= 6;
        A = setNZ(((hi << 4) | (lo & 15)) & 255);
        cycle();
    }

    private static final boolean[] OFFICIAL = new boolean[256];

    static {
        String hex =
                "00 01 05 06 08 09 0a 0d 0e 10 11 15 16 18 19 1d 1e 20 21 24 25 26 28 29 2a 2c 2d 2e 30 31 35 36 38 39 3d 3e 40 41 45 46 48 49 4a 4c 4d 4e 50 51 55 56 58 59 5d 5e 60 61 65 66 68 69 6a 6c 6d 6e 70 71 75 76 78 79 7d 7e 81 84 85 86 88 8a 8c 8d 8e 90 91 94 95 96 98 99 9a 9d a0 a1 a2 a4 a5 a6 a8 a9 aa ac ad ae b0 b1 b4 b5 b6 b8 b9 ba bc bd be c0 c1 c4 c5 c6 c8 c9 ca cc cd ce d0 d1 d5 d6 d8 d9 dd de e0 e1 e4 e5 e6 e8 e9 ea ec ed ee f0 f1 f5 f6 f8 f9 fd fe";
        for (String s : hex.split(" ")) OFFICIAL[Integer.parseInt(s, 16)] = true;
    }
}
