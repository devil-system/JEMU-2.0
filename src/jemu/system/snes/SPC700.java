/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the SPC700 hardware component for Super Nintendo.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.snes;

public class SPC700 {
    protected SNESAPU apu;
    protected int regA;
    protected int regX;
    protected int regY;
    protected int regSP;
    protected int regPC;
    protected int regPSW;

    public static final int FLAG_C = 0x01;
    public static final int FLAG_Z = 0x02;
    public static final int FLAG_I = 0x04;
    public static final int FLAG_H = 0x08;
    public static final int FLAG_B = 0x10;
    public static final int FLAG_P = 0x20;
    public static final int FLAG_V = 0x40;
    public static final int FLAG_N = 0x80;

    protected boolean halted = false;
    protected int cyclesRemaining = 0;
    protected boolean debug = false;
    protected long totalCycles = 0;

    protected static final int[] CYCLE_TABLE = {
        2, 8, 4, 5, 3, 4, 3, 6, 2, 6, 5, 4, 5, 4, 6, 8, // 00-0F
        2, 8, 4, 5, 4, 5, 5, 6, 5, 5, 6, 5, 2, 2, 4, 6, // 10-1F
        2, 8, 4, 5, 3, 4, 3, 6, 2, 6, 5, 4, 5, 4, 5, 4, // 20-2F
        2, 8, 4, 5, 4, 5, 5, 6, 5, 5, 6, 5, 2, 2, 3, 8, // 30-3F
        2, 8, 4, 5, 3, 4, 3, 6, 2, 6, 4, 4, 5, 4, 6, 6, // 40-4F
        2, 8, 4, 5, 4, 5, 5, 6, 5, 5, 4, 5, 2, 2, 4, 3, // 50-5F
        2, 8, 4, 5, 3, 4, 3, 6, 2, 6, 4, 4, 5, 4, 5, 5, // 60-6F
        2, 8, 4, 5, 4, 5, 5, 6, 5, 5, 5, 5, 2, 2, 3, 6, // 70-7F
        2, 8, 4, 5, 3, 4, 3, 6, 2, 6, 5, 4, 5, 2, 4, 5, // 80-8F
        2, 8, 4, 5, 4, 5, 5, 6, 5, 5, 5, 5, 2, 2, 12, 5, // 90-9F
        3, 8, 4, 5, 3, 4, 3, 6, 2, 6, 4, 4, 5, 2, 4, 4, // A0-AF
        2, 8, 4, 5, 4, 5, 5, 6, 5, 5, 5, 5, 2, 2, 3, 4, // B0-BF
        3, 8, 4, 5, 4, 5, 4, 7, 2, 5, 6, 4, 5, 2, 4, 9, // C0-CF
        2, 8, 4, 5, 5, 6, 5, 7, 4, 5, 5, 5, 2, 2, 6, 3, // D0-DF
        2, 8, 4, 5, 3, 4, 3, 6, 2, 6, 5, 4, 5, 3, 4, 3, // E0-EF
        2, 8, 4, 5, 4, 5, 5, 6, 3, 5, 5, 5, 2, 2, 4, 3 // F0-FF
    };

    public SPC700(SNESAPU apu) {
        this.apu = apu;
    }

    public void reset() {
        regA = 0;
        regX = 0;
        regY = 0;
        regSP = 0xEF;
        regPSW = 0x00;
        halted = false;
        cyclesRemaining = 0;
        totalCycles = 0;
        int lo = apu.spcReadByte(0xFFFE);
        int hi = apu.spcReadByte(0xFFFF);
        regPC = lo | (hi << 8);
        if (debug) System.out.printf("SPC700 Reset: PC=$%04X%n", regPC);
    }

    public int executeCycles(int cycles) {
        if (halted) return cycles;
        int executed = 0;
        while (executed < cycles && !halted) {
            if (cyclesRemaining <= 0) {
                int opcode = fetch();
                cyclesRemaining = CYCLE_TABLE[opcode & 0xFF];
                executeOpcode(opcode);
            }
            int step = Math.min(cyclesRemaining, cycles - executed);
            cyclesRemaining -= step;
            executed += step;
            totalCycles += step;
        }
        return executed;
    }

    // ==================== Memory Access ====================

    protected int read(int address) {
        return apu.spcReadByte(address & 0xFFFF);
    }

    protected void write(int address, int value) {
        apu.spcWriteByte(address & 0xFFFF, value & 0xFF);
    }

    protected int fetch() {
        int v = read(regPC);
        regPC = (regPC + 1) & 0xFFFF;
        return v;
    }

    protected int fetchWord() {
        int lo = fetch();
        int hi = fetch();
        return lo | (hi << 8);
    }

    protected int readWord(int address) {
        return read(address & 0xFFFF) | (read((address + 1) & 0xFFFF) << 8);
    }

    protected void writeWord(int address, int v) {
        write(address & 0xFFFF, v & 0xFF);
        write((address + 1) & 0xFFFF, (v >> 8) & 0xFF);
    }

    protected int dp(int offset) {
        return ((regPSW & FLAG_P) != 0 ? 0x100 : 0x000) | (offset & 0xFF);
    }

    // Direct-page words never carry into the other direct page.  Thus a
    // pointer at $00FF is formed from $00FF/$0000, and one at $01FF from
    // $01FF/$0100.  This differs from a normal 16-bit bus word read.
    protected int readDPWord(int address) {
        int page = (regPSW & FLAG_P) != 0 ? 0x100 : 0x000;
        int low = address & 0xFF;
        return read(page | low) | (read(page | ((low + 1) & 0xFF)) << 8);
    }

    protected void writeDPWord(int address, int value) {
        int page = (regPSW & FLAG_P) != 0 ? 0x100 : 0x000;
        int low = address & 0xFF;
        write(page | low, value & 0xFF);
        write(page | ((low + 1) & 0xFF), (value >> 8) & 0xFF);
    }

    // ==================== Flags ====================

    protected boolean getFlag(int flag) {
        return (regPSW & flag) != 0;
    }

    protected void setFlag(int flag, boolean v) {
        if (v) regPSW |= flag;
        else regPSW &= ~flag;
    }

    protected void setNZ(int value) {
        value &= 0xFF;
        setFlag(FLAG_N, (value & 0x80) != 0);
        setFlag(FLAG_Z, value == 0);
    }

    protected void setNZ16(int value) {
        value &= 0xFFFF;
        setFlag(FLAG_N, (value & 0x8000) != 0);
        setFlag(FLAG_Z, value == 0);
    }

    // ==================== Stack ====================

    protected void push(int value) {
        write(0x0100 | regSP, value & 0xFF);
        regSP = (regSP - 1) & 0xFF;
    }

    protected int pull() {
        regSP = (regSP + 1) & 0xFF;
        return read(0x0100 | regSP);
    }

    protected void pushWord(int v) {
        push((v >> 8) & 0xFF);
        push(v & 0xFF);
    }

    protected int pullWord() {
        int lo = pull();
        int hi = pull();
        return lo | (hi << 8);
    }

    // ==================== Opcode Execution ====================

    protected void executeOpcode(int opcode) {
        int a, v, addr, src, dst, result, imm, off;
        switch (opcode) {
            case 0x00:
                break; // NOP

                // ---- MOV A, src ----
            case 0xE8:
                regA = fetch();
                setNZ(regA);
                break;
            case 0xE6:
                regA = read(dp(regX));
                setNZ(regA);
                break;
            case 0xBF:
                regA = read(dp(regX));
                regX = (regX + 1) & 0xFF;
                setNZ(regA);
                break;
            case 0xE4:
                regA = read(dp(fetch()));
                setNZ(regA);
                break;
            case 0xF4:
                regA = read(dp((fetch() + regX) & 0xFF));
                setNZ(regA);
                break;
            case 0xE5:
                regA = read(fetchWord());
                setNZ(regA);
                break;
            case 0xF5:
                regA = read((fetchWord() + regX) & 0xFFFF);
                setNZ(regA);
                break;
            case 0xF6:
                regA = read((fetchWord() + regY) & 0xFFFF);
                setNZ(regA);
                break;
            case 0xE7:
                a = dp((fetch() + regX) & 0xFF);
                regA = read(readDPWord(a));
                setNZ(regA);
                break;
            case 0xF7:
                a = dp(fetch());
                regA = read((readDPWord(a) + regY) & 0xFFFF);
                setNZ(regA);
                break;

                // ---- MOV X, src ----
            case 0xCD:
                regX = fetch();
                setNZ(regX);
                break;
            case 0xF8:
                regX = read(dp(fetch()));
                setNZ(regX);
                break;
            case 0xF9:
                regX = read(dp((fetch() + regY) & 0xFF));
                setNZ(regX);
                break;
            case 0xE9:
                regX = read(fetchWord());
                setNZ(regX);
                break;

                // ---- MOV Y, src ----
            case 0x8D:
                regY = fetch();
                setNZ(regY);
                break;
            case 0xEB:
                regY = read(dp(fetch()));
                setNZ(regY);
                break;
            case 0xFB:
                regY = read(dp((fetch() + regX) & 0xFF));
                setNZ(regY);
                break;
            case 0xEC:
                regY = read(fetchWord());
                setNZ(regY);
                break;

                // ---- MOV dst, A ----
            case 0xC6:
                write(dp(regX), regA);
                break;
            case 0xAF:
                write(dp(regX), regA);
                regX = (regX + 1) & 0xFF;
                break;
            case 0xC4:
                write(dp(fetch()), regA);
                break;
            case 0xD4:
                write(dp((fetch() + regX) & 0xFF), regA);
                break;
            case 0xC5:
                write(fetchWord(), regA);
                break;
            case 0xD5:
                write((fetchWord() + regX) & 0xFFFF, regA);
                break;
            case 0xD6:
                write((fetchWord() + regY) & 0xFFFF, regA);
                break;
            case 0xC7:
                a = dp((fetch() + regX) & 0xFF);
                write(readDPWord(a), regA);
                break;
            case 0xD7:
                a = dp(fetch());
                write((readDPWord(a) + regY) & 0xFFFF, regA);
                break;

                // ---- MOV dst, X ----
            case 0xD8:
                write(dp(fetch()), regX);
                break;
            case 0xD9:
                write(dp((fetch() + regY) & 0xFF), regX);
                break;
            case 0xC9:
                write(fetchWord(), regX);
                break;

                // ---- MOV dst, Y ----
            case 0xCB:
                write(dp(fetch()), regY);
                break;
            case 0xDB:
                write(dp((fetch() + regX) & 0xFF), regY);
                break;
            case 0xCC:
                write(fetchWord(), regY);
                break;

                // ---- Register transfers ----
            case 0x7D:
                regA = regX;
                setNZ(regA);
                break; // MOV A,X
            case 0xDD:
                regA = regY;
                setNZ(regA);
                break; // MOV A,Y
            case 0x5D:
                regX = regA;
                setNZ(regX);
                break; // MOV X,A
            case 0xFD:
                regY = regA;
                setNZ(regY);
                break; // MOV Y,A
            case 0x9D:
                regX = regSP;
                setNZ(regX);
                break; // MOV X,SP
            case 0xBD:
                regSP = regX;
                break; // MOV SP,X

                // ---- MOV (dp),(dp)  /  MOV dp,#imm ----
            case 0xFA:
                {
                    src = dp(fetch());
                    dst = dp(fetch());
                    write(dst, read(src));
                    break;
                }
            case 0x8F:
                {
                    imm = fetch();
                    addr = dp(fetch());
                    write(addr, imm);
                    break;
                }

                // ---- MOVW ----
            case 0xBA:
                {
                    addr = dp(fetch());
                    int word = readDPWord(addr);
                    regA = word & 0xFF;
                    regY = word >>> 8;
                    setNZ16(regA | (regY << 8));
                    break;
                }
            case 0xDA:
                {
                    addr = dp(fetch());
                    writeDPWord(addr, regA | (regY << 8));
                    break;
                }

                // ---- ADC ----
            case 0x88:
                regA = adc(regA, fetch());
                break;
            case 0x86:
                regA = adc(regA, read(dp(regX)));
                break;
            case 0x84:
                regA = adc(regA, read(dp(fetch())));
                break;
            case 0x94:
                regA = adc(regA, read(dp((fetch() + regX) & 0xFF)));
                break;
            case 0x85:
                regA = adc(regA, read(fetchWord()));
                break;
            case 0x95:
                regA = adc(regA, read((fetchWord() + regX) & 0xFFFF));
                break;
            case 0x96:
                regA = adc(regA, read((fetchWord() + regY) & 0xFFFF));
                break;
            case 0x87:
                a = dp((fetch() + regX) & 0xFF);
                regA = adc(regA, read(readDPWord(a)));
                break;
            case 0x97:
                a = dp(fetch());
                regA = adc(regA, read((readDPWord(a) + regY) & 0xFFFF));
                break;
            case 0x99:
                {
                    int xA = dp(regX), yA = dp(regY);
                    write(xA, adc(read(xA), read(yA)));
                    break;
                }
            case 0x89:
                {
                    src = read(dp(fetch()));
                    addr = dp(fetch());
                    write(addr, adc(read(addr), src));
                    break;
                }
            case 0x98:
                {
                    imm = fetch();
                    addr = dp(fetch());
                    write(addr, adc(read(addr), imm));
                    break;
                }

                // ---- SBC ----
            case 0xA8:
                regA = sbc(regA, fetch());
                break;
            case 0xA6:
                regA = sbc(regA, read(dp(regX)));
                break;
            case 0xA4:
                regA = sbc(regA, read(dp(fetch())));
                break;
            case 0xB4:
                regA = sbc(regA, read(dp((fetch() + regX) & 0xFF)));
                break;
            case 0xA5:
                regA = sbc(regA, read(fetchWord()));
                break;
            case 0xB5:
                regA = sbc(regA, read((fetchWord() + regX) & 0xFFFF));
                break;
            case 0xB6:
                regA = sbc(regA, read((fetchWord() + regY) & 0xFFFF));
                break;
            case 0xA7:
                a = dp((fetch() + regX) & 0xFF);
                regA = sbc(regA, read(readDPWord(a)));
                break;
            case 0xB7:
                a = dp(fetch());
                regA = sbc(regA, read((readDPWord(a) + regY) & 0xFFFF));
                break;
            case 0xB9:
                {
                    int xA = dp(regX), yA = dp(regY);
                    write(xA, sbc(read(xA), read(yA)));
                    break;
                }
            case 0xA9:
                {
                    src = read(dp(fetch()));
                    addr = dp(fetch());
                    write(addr, sbc(read(addr), src));
                    break;
                }
            case 0xB8:
                {
                    imm = fetch();
                    addr = dp(fetch());
                    write(addr, sbc(read(addr), imm));
                    break;
                }

                // ---- CMP ----
            case 0x68:
                cmp(regA, fetch());
                break;
            case 0x66:
                cmp(regA, read(dp(regX)));
                break;
            case 0x64:
                cmp(regA, read(dp(fetch())));
                break;
            case 0x74:
                cmp(regA, read(dp((fetch() + regX) & 0xFF)));
                break;
            case 0x65:
                cmp(regA, read(fetchWord()));
                break;
            case 0x75:
                cmp(regA, read((fetchWord() + regX) & 0xFFFF));
                break;
            case 0x76:
                cmp(regA, read((fetchWord() + regY) & 0xFFFF));
                break;
            case 0x67:
                a = dp((fetch() + regX) & 0xFF);
                cmp(regA, read(readDPWord(a)));
                break;
            case 0x77:
                a = dp(fetch());
                cmp(regA, read((readDPWord(a) + regY) & 0xFFFF));
                break;
            case 0x79:
                cmp(read(dp(regX)), read(dp(regY)));
                break;
            case 0xC8:
                cmp(regX, fetch());
                break;
            case 0x3E:
                cmp(regX, read(dp(fetch())));
                break;
            case 0x1E:
                cmp(regX, read(fetchWord()));
                break;
            case 0xAD:
                cmp(regY, fetch());
                break;
            case 0x7E:
                cmp(regY, read(dp(fetch())));
                break;
            case 0x5E:
                cmp(regY, read(fetchWord()));
                break;
            case 0x69:
                {
                    src = read(dp(fetch()));
                    dst = read(dp(fetch()));
                    cmp(dst, src);
                    break;
                }
            case 0x78:
                {
                    imm = fetch();
                    dst = read(dp(fetch()));
                    cmp(dst, imm);
                    break;
                }

                // ---- AND ----
            case 0x28:
                regA &= fetch();
                setNZ(regA);
                break;
            case 0x26:
                regA &= read(dp(regX));
                setNZ(regA);
                break;
            case 0x24:
                regA &= read(dp(fetch()));
                setNZ(regA);
                break;
            case 0x34:
                regA &= read(dp((fetch() + regX) & 0xFF));
                setNZ(regA);
                break;
            case 0x25:
                regA &= read(fetchWord());
                setNZ(regA);
                break;
            case 0x35:
                regA &= read((fetchWord() + regX) & 0xFFFF);
                setNZ(regA);
                break;
            case 0x36:
                regA &= read((fetchWord() + regY) & 0xFFFF);
                setNZ(regA);
                break;
            case 0x27:
                a = dp((fetch() + regX) & 0xFF);
                regA &= read(readDPWord(a));
                setNZ(regA);
                break;
            case 0x37:
                a = dp(fetch());
                regA &= read((readDPWord(a) + regY) & 0xFFFF);
                setNZ(regA);
                break;
            case 0x39:
                {
                    int xA = dp(regX);
                    v = read(xA) & read(dp(regY));
                    write(xA, v);
                    setNZ(v);
                    break;
                }
            case 0x29:
                {
                    src = read(dp(fetch()));
                    addr = dp(fetch());
                    v = read(addr) & src;
                    write(addr, v);
                    setNZ(v);
                    break;
                }
            case 0x38:
                {
                    imm = fetch();
                    addr = dp(fetch());
                    v = read(addr) & imm;
                    write(addr, v);
                    setNZ(v);
                    break;
                }

                // ---- OR ----
            case 0x08:
                regA |= fetch();
                setNZ(regA);
                break;
            case 0x06:
                regA |= read(dp(regX));
                setNZ(regA);
                break;
            case 0x04:
                regA |= read(dp(fetch()));
                setNZ(regA);
                break;
            case 0x14:
                regA |= read(dp((fetch() + regX) & 0xFF));
                setNZ(regA);
                break;
            case 0x05:
                regA |= read(fetchWord());
                setNZ(regA);
                break;
            case 0x15:
                regA |= read((fetchWord() + regX) & 0xFFFF);
                setNZ(regA);
                break;
            case 0x16:
                regA |= read((fetchWord() + regY) & 0xFFFF);
                setNZ(regA);
                break;
            case 0x07:
                a = dp((fetch() + regX) & 0xFF);
                regA |= read(readDPWord(a));
                setNZ(regA);
                break;
            case 0x17:
                a = dp(fetch());
                regA |= read((readDPWord(a) + regY) & 0xFFFF);
                setNZ(regA);
                break;
            case 0x19:
                {
                    int xA = dp(regX);
                    v = read(xA) | read(dp(regY));
                    write(xA, v);
                    setNZ(v);
                    break;
                }
            case 0x09:
                {
                    src = read(dp(fetch()));
                    addr = dp(fetch());
                    v = read(addr) | src;
                    write(addr, v);
                    setNZ(v);
                    break;
                }
            case 0x18:
                {
                    imm = fetch();
                    addr = dp(fetch());
                    v = read(addr) | imm;
                    write(addr, v);
                    setNZ(v);
                    break;
                }

                // ---- EOR ----
            case 0x48:
                regA ^= fetch();
                setNZ(regA);
                break;
            case 0x46:
                regA ^= read(dp(regX));
                setNZ(regA);
                break;
            case 0x44:
                regA ^= read(dp(fetch()));
                setNZ(regA);
                break;
            case 0x54:
                regA ^= read(dp((fetch() + regX) & 0xFF));
                setNZ(regA);
                break;
            case 0x45:
                regA ^= read(fetchWord());
                setNZ(regA);
                break;
            case 0x55:
                regA ^= read((fetchWord() + regX) & 0xFFFF);
                setNZ(regA);
                break;
            case 0x56:
                regA ^= read((fetchWord() + regY) & 0xFFFF);
                setNZ(regA);
                break;
            case 0x47:
                a = dp((fetch() + regX) & 0xFF);
                regA ^= read(readDPWord(a));
                setNZ(regA);
                break;
            case 0x57:
                a = dp(fetch());
                regA ^= read((readDPWord(a) + regY) & 0xFFFF);
                setNZ(regA);
                break;
            case 0x59:
                {
                    int xA = dp(regX);
                    v = read(xA) ^ read(dp(regY));
                    write(xA, v);
                    setNZ(v);
                    break;
                }
            case 0x49:
                {
                    src = read(dp(fetch()));
                    addr = dp(fetch());
                    v = read(addr) ^ src;
                    write(addr, v);
                    setNZ(v);
                    break;
                }
            case 0x58:
                {
                    imm = fetch();
                    addr = dp(fetch());
                    v = read(addr) ^ imm;
                    write(addr, v);
                    setNZ(v);
                    break;
                }

                // ---- INC ----
            case 0xBC:
                regA = (regA + 1) & 0xFF;
                setNZ(regA);
                break;
            case 0x3D:
                regX = (regX + 1) & 0xFF;
                setNZ(regX);
                break;
            case 0xFC:
                regY = (regY + 1) & 0xFF;
                setNZ(regY);
                break;
            case 0xAB:
                addr = dp(fetch());
                v = (read(addr) + 1) & 0xFF;
                write(addr, v);
                setNZ(v);
                break;
            case 0xBB:
                addr = dp((fetch() + regX) & 0xFF);
                v = (read(addr) + 1) & 0xFF;
                write(addr, v);
                setNZ(v);
                break;
            case 0xAC:
                addr = fetchWord();
                v = (read(addr) + 1) & 0xFF;
                write(addr, v);
                setNZ(v);
                break;

                // ---- DEC ----
            case 0x9C:
                regA = (regA - 1) & 0xFF;
                setNZ(regA);
                break;
            case 0x1D:
                regX = (regX - 1) & 0xFF;
                setNZ(regX);
                break;
            case 0xDC:
                regY = (regY - 1) & 0xFF;
                setNZ(regY);
                break;
            case 0x8B:
                addr = dp(fetch());
                v = (read(addr) - 1) & 0xFF;
                write(addr, v);
                setNZ(v);
                break;
            case 0x9B:
                addr = dp((fetch() + regX) & 0xFF);
                v = (read(addr) - 1) & 0xFF;
                write(addr, v);
                setNZ(v);
                break;
            case 0x8C:
                addr = fetchWord();
                v = (read(addr) - 1) & 0xFF;
                write(addr, v);
                setNZ(v);
                break;

                // ---- ASL ----
            case 0x1C:
                regA = asl(regA);
                break;
            case 0x0B:
                addr = dp(fetch());
                write(addr, asl(read(addr)));
                break;
            case 0x1B:
                addr = dp((fetch() + regX) & 0xFF);
                write(addr, asl(read(addr)));
                break;
            case 0x0C:
                addr = fetchWord();
                write(addr, asl(read(addr)));
                break;

                // ---- LSR ----
            case 0x5C:
                regA = lsr(regA);
                break;
            case 0x4B:
                addr = dp(fetch());
                write(addr, lsr(read(addr)));
                break;
            case 0x5B:
                addr = dp((fetch() + regX) & 0xFF);
                write(addr, lsr(read(addr)));
                break;
            case 0x4C:
                addr = fetchWord();
                write(addr, lsr(read(addr)));
                break;

                // ---- ROL ----
            case 0x3C:
                regA = rol(regA);
                break;
            case 0x2B:
                addr = dp(fetch());
                write(addr, rol(read(addr)));
                break;
            case 0x3B:
                addr = dp((fetch() + regX) & 0xFF);
                write(addr, rol(read(addr)));
                break;
            case 0x2C:
                addr = fetchWord();
                write(addr, rol(read(addr)));
                break;

                // ---- ROR ----
            case 0x7C:
                regA = ror(regA);
                break;
            case 0x6B:
                addr = dp(fetch());
                write(addr, ror(read(addr)));
                break;
            case 0x7B:
                addr = dp((fetch() + regX) & 0xFF);
                write(addr, ror(read(addr)));
                break;
            case 0x6C:
                addr = fetchWord();
                write(addr, ror(read(addr)));
                break;

                // ---- XCN ----
            case 0x9F:
                regA = ((regA >> 4) | (regA << 4)) & 0xFF;
                setNZ(regA);
                break;

                // ---- INCW / DECW ----
            case 0x3A:
                {
                    addr = dp(fetch());
                    v = (readDPWord(addr) + 1) & 0xFFFF;
                    writeDPWord(addr, v);
                    setNZ16(v);
                    break;
                }
            case 0x1A:
                {
                    addr = dp(fetch());
                    v = (readDPWord(addr) - 1) & 0xFFFF;
                    writeDPWord(addr, v);
                    setNZ16(v);
                    break;
                }

                // ---- ADDW YA, dp ----
            case 0x7A:
                {
                    addr = dp(fetch());
                    int val = readDPWord(addr);
                    int ya = regA | (regY << 8);
                    result = ya + val;
                    setFlag(FLAG_C, result > 0xFFFF);
                    setFlag(FLAG_V, ((~(ya ^ val) & (ya ^ result)) & 0x8000) != 0);
                    setFlag(FLAG_H, ((ya ^ val ^ result) & 0x1000) != 0);
                    ya = result & 0xFFFF;
                    regA = ya & 0xFF;
                    regY = (ya >> 8) & 0xFF;
                    setNZ16(ya);
                    break;
                }

                // ---- SUBW YA, dp ----
            case 0x9A:
                {
                    addr = dp(fetch());
                    int val = readDPWord(addr);
                    int ya = regA | (regY << 8);
                    result = ya - val;
                    setFlag(FLAG_C, result >= 0);
                    setFlag(FLAG_V, ((ya ^ val) & (ya ^ result) & 0x8000) != 0);
                    // H is set when there is NO half-borrow (same as SBC)
                    setFlag(FLAG_H, ((ya ^ val ^ result) & 0x1000) == 0);
                    ya = result & 0xFFFF;
                    regA = ya & 0xFF;
                    regY = (ya >> 8) & 0xFF;
                    setNZ16(ya);
                    break;
                }

                // ---- CMPW YA, dp ----
            case 0x5A:
                {
                    addr = dp(fetch());
                    int val = readDPWord(addr);
                    int ya = regA | (regY << 8);
                    result = ya - val;
                    setFlag(FLAG_C, result >= 0);
                    setNZ16(result & 0xFFFF);
                    break;
                }

                // ---- MUL YA ----
            case 0xCF:
                {
                    int r = (regY & 0xFF) * (regA & 0xFF);
                    regA = r & 0xFF;
                    regY = (r >> 8) & 0xFF;
                    setNZ(regY);
                    break;
                }

                // ---- DIV YA, X ----
            case 0x9E:
                {
                    int ya = (regA & 0xFF) | ((regY & 0xFF) << 8);
                    setFlag(FLAG_V, regY >= regX);
                    setFlag(FLAG_H, (regY & 0x0F) >= (regX & 0x0F));
                    if ((regX & 0xFF) != 0) {
                        int q = ya / (regX & 0xFF);
                        int r = ya % (regX & 0xFF);
                        if (q > 0xFF) setFlag(FLAG_V, true);
                        regA = q & 0xFF;
                        regY = r & 0xFF;
                    } else {
                        setFlag(FLAG_V, true);
                        regA = 0xFF;
                        regY = 0xFF;
                    }
                    setNZ(regA);
                    break;
                }

                // ---- DAA / DAS ----
            case 0xDF:
                {
                    if (getFlag(FLAG_C) || regA > 0x99) {
                        regA = (regA + 0x60) & 0xFF;
                        setFlag(FLAG_C, true);
                    }
                    if (getFlag(FLAG_H) || (regA & 0x0F) > 9) {
                        regA = (regA + 0x06) & 0xFF;
                    }
                    setNZ(regA);
                    break;
                }
            case 0xBE:
                {
                    if (!getFlag(FLAG_C) || regA > 0x99) {
                        regA = (regA - 0x60) & 0xFF;
                        setFlag(FLAG_C, false);
                    }
                    if (!getFlag(FLAG_H) || (regA & 0x0F) > 9) {
                        regA = (regA - 0x06) & 0xFF;
                    }
                    setNZ(regA);
                    break;
                }

                // ---- Branches ----
            case 0x2F:
                branch(true);
                break; // BRA
            case 0xF0:
                branch(getFlag(FLAG_Z));
                break; // BEQ
            case 0xD0:
                branch(!getFlag(FLAG_Z));
                break; // BNE
            case 0xB0:
                branch(getFlag(FLAG_C));
                break; // BCS
            case 0x90:
                branch(!getFlag(FLAG_C));
                break; // BCC
            case 0x70:
                branch(getFlag(FLAG_V));
                break; // BVS
            case 0x50:
                branch(!getFlag(FLAG_V));
                break; // BVC
            case 0x30:
                branch(getFlag(FLAG_N));
                break; // BMI
            case 0x10:
                branch(!getFlag(FLAG_N));
                break; // BPL

                // ---- CBNE ----
            case 0x2E:
                {
                    addr = dp(fetch());
                    off = (byte) fetch();
                    if (regA != read(addr)) regPC = (regPC + off) & 0xFFFF;
                    break;
                }
            case 0xDE:
                {
                    addr = dp((fetch() + regX) & 0xFF);
                    off = (byte) fetch();
                    if (regA != read(addr)) regPC = (regPC + off) & 0xFFFF;
                    break;
                }

                // ---- DBNZ ----
            case 0x6E:
                {
                    addr = dp(fetch());
                    v = (read(addr) - 1) & 0xFF;
                    write(addr, v);
                    off = (byte) fetch();
                    if (v != 0) regPC = (regPC + off) & 0xFFFF;
                    break;
                }
            case 0xFE:
                {
                    regY = (regY - 1) & 0xFF;
                    off = (byte) fetch();
                    if (regY != 0) regPC = (regPC + off) & 0xFFFF;
                    break;
                }

                // ---- JMP ----
            case 0x5F:
                regPC = fetchWord();
                break;
            case 0x1F:
                {
                    addr = (fetchWord() + regX) & 0xFFFF;
                    regPC = readWord(addr);
                    break;
                }

                // ---- CALL / PCALL ----
            case 0x3F:
                {
                    addr = fetchWord();
                    pushWord(regPC);
                    regPC = addr;
                    break;
                }
            case 0x4F:
                {
                    addr = 0xFF00 | fetch();
                    pushWord(regPC);
                    regPC = addr;
                    break;
                }

                // ---- TCALL 0-15 ----
            case 0x01:
                tcall(0);
                break;
            case 0x11:
                tcall(1);
                break;
            case 0x21:
                tcall(2);
                break;
            case 0x31:
                tcall(3);
                break;
            case 0x41:
                tcall(4);
                break;
            case 0x51:
                tcall(5);
                break;
            case 0x61:
                tcall(6);
                break;
            case 0x71:
                tcall(7);
                break;
            case 0x81:
                tcall(8);
                break;
            case 0x91:
                tcall(9);
                break;
            case 0xA1:
                tcall(10);
                break;
            case 0xB1:
                tcall(11);
                break;
            case 0xC1:
                tcall(12);
                break;
            case 0xD1:
                tcall(13);
                break;
            case 0xE1:
                tcall(14);
                break;
            case 0xF1:
                tcall(15);
                break;

                // ---- RET / RETI ----
            case 0x6F:
                regPC = pullWord();
                break;
            case 0x7F:
                regPSW = pull();
                regPC = pullWord();
                break;

                // ---- BRK ----
            case 0x0F:
                {
                    pushWord(regPC);
                    push(regPSW);
                    setFlag(FLAG_B, true);
                    setFlag(FLAG_I, false);
                    regPC = readWord(0xFFDE);
                    break;
                }

                // ---- PUSH / POP ----
                // Note: POP (PL*) does NOT affect flags on the real SPC700
            case 0x2D:
                push(regA);
                break;
            case 0x4D:
                push(regX);
                break;
            case 0x6D:
                push(regY);
                break;
            case 0x0D:
                push(regPSW);
                break;
            case 0xAE:
                regA = pull();
                break;
            case 0xCE:
                regX = pull();
                break;
            case 0xEE:
                regY = pull();
                break;
            case 0x8E:
                regPSW = pull();
                break;

                // ---- SET1 / CLR1 ----
            case 0x02:
                setBit(0, true);
                break;
            case 0x22:
                setBit(1, true);
                break;
            case 0x42:
                setBit(2, true);
                break;
            case 0x62:
                setBit(3, true);
                break;
            case 0x82:
                setBit(4, true);
                break;
            case 0xA2:
                setBit(5, true);
                break;
            case 0xC2:
                setBit(6, true);
                break;
            case 0xE2:
                setBit(7, true);
                break;
            case 0x12:
                setBit(0, false);
                break;
            case 0x32:
                setBit(1, false);
                break;
            case 0x52:
                setBit(2, false);
                break;
            case 0x72:
                setBit(3, false);
                break;
            case 0x92:
                setBit(4, false);
                break;
            case 0xB2:
                setBit(5, false);
                break;
            case 0xD2:
                setBit(6, false);
                break;
            case 0xF2:
                setBit(7, false);
                break;

                // ---- BBS / BBC ----
            case 0x03:
                bbsBbc(0, true);
                break;
            case 0x23:
                bbsBbc(1, true);
                break;
            case 0x43:
                bbsBbc(2, true);
                break;
            case 0x63:
                bbsBbc(3, true);
                break;
            case 0x83:
                bbsBbc(4, true);
                break;
            case 0xA3:
                bbsBbc(5, true);
                break;
            case 0xC3:
                bbsBbc(6, true);
                break;
            case 0xE3:
                bbsBbc(7, true);
                break;
            case 0x13:
                bbsBbc(0, false);
                break;
            case 0x33:
                bbsBbc(1, false);
                break;
            case 0x53:
                bbsBbc(2, false);
                break;
            case 0x73:
                bbsBbc(3, false);
                break;
            case 0x93:
                bbsBbc(4, false);
                break;
            case 0xB3:
                bbsBbc(5, false);
                break;
            case 0xD3:
                bbsBbc(6, false);
                break;
            case 0xF3:
                bbsBbc(7, false);
                break;

                // ---- Flag operations ----
            case 0x60:
                setFlag(FLAG_C, false);
                break; // CLRC
            case 0x80:
                setFlag(FLAG_C, true);
                break; // SETC
            case 0xED:
                setFlag(FLAG_C, !getFlag(FLAG_C));
                break; // NOTC
            case 0xE0:
                setFlag(FLAG_V, false);
                setFlag(FLAG_H, false);
                break; // CLRV
            case 0x20:
                setFlag(FLAG_P, false);
                break; // CLRP
            case 0x40:
                setFlag(FLAG_P, true);
                break; // SETP
            case 0xA0:
                setFlag(FLAG_I, true);
                break; // EI
            case 0xC0:
                setFlag(FLAG_I, false);
                break; // DI

                // ---- TSET1 / TCLR1 ----
            case 0x0E:
                {
                    addr = fetchWord();
                    v = read(addr);
                    setNZ((regA - v) & 0xFF);
                    write(addr, v | regA);
                    break;
                }
            case 0x4E:
                {
                    addr = fetchWord();
                    v = read(addr);
                    setNZ((regA - v) & 0xFF);
                    write(addr, v & (~regA & 0xFF));
                    break;
                }

                // ---- Bit operations with carry ----
            case 0x4A:
                { // AND1 C, m.b
                    int w = fetchWord();
                    int bit = w >> 13;
                    addr = w & 0x1FFF;
                    setFlag(FLAG_C, getFlag(FLAG_C) && ((read(addr) >> bit) & 1) != 0);
                    break;
                }
            case 0x6A:
                { // AND1 C, /m.b
                    int w = fetchWord();
                    int bit = w >> 13;
                    addr = w & 0x1FFF;
                    setFlag(FLAG_C, getFlag(FLAG_C) && ((read(addr) >> bit) & 1) == 0);
                    break;
                }
            case 0x0A:
                { // OR1 C, m.b
                    int w = fetchWord();
                    int bit = w >> 13;
                    addr = w & 0x1FFF;
                    if (((read(addr) >> bit) & 1) != 0) setFlag(FLAG_C, true);
                    break;
                }
            case 0x2A:
                { // OR1 C, /m.b
                    int w = fetchWord();
                    int bit = w >> 13;
                    addr = w & 0x1FFF;
                    if (((read(addr) >> bit) & 1) == 0) setFlag(FLAG_C, true);
                    break;
                }
            case 0x8A:
                { // EOR1 C, m.b
                    int w = fetchWord();
                    int bit = w >> 13;
                    addr = w & 0x1FFF;
                    setFlag(FLAG_C, getFlag(FLAG_C) ^ (((read(addr) >> bit) & 1) != 0));
                    break;
                }
            case 0xEA:
                { // NOT1 m.b
                    int w = fetchWord();
                    int bit = w >> 13;
                    addr = w & 0x1FFF;
                    write(addr, read(addr) ^ (1 << bit));
                    break;
                }
            case 0xAA:
                { // MOV1 C, m.b
                    int w = fetchWord();
                    int bit = w >> 13;
                    addr = w & 0x1FFF;
                    setFlag(FLAG_C, ((read(addr) >> bit) & 1) != 0);
                    break;
                }
            case 0xCA:
                { // MOV1 m.b, C
                    int w = fetchWord();
                    int bit = w >> 13;
                    addr = w & 0x1FFF;
                    v = read(addr);
                    if (getFlag(FLAG_C)) v |= (1 << bit);
                    else v &= ~(1 << bit);
                    write(addr, v & 0xFF);
                    break;
                }

                // ---- SLEEP / STOP ----
                // The SPC700 core used by JGenesis stops for both opcodes.  Its
                // timers do not generate CPU wake events; waking $EF from an APU
                // timer lets a sound driver execute data beyond its idle loop.
            case 0xEF:
            case 0xFF:
                halted = true;
                break;

            default:
                if (debug)
                    System.out.printf(
                            "SPC700: Unknown opcode $%02X at $%04X%n",
                            opcode, (regPC - 1) & 0xFFFF);
                break;
        }
    }

    // ==================== ALU ====================

    protected int adc(int a, int b) {
        int c = getFlag(FLAG_C) ? 1 : 0;
        int r = (a & 0xFF) + (b & 0xFF) + c;
        setFlag(FLAG_C, r > 0xFF);
        setFlag(FLAG_V, ((~(a ^ b) & (a ^ r)) & 0x80) != 0);
        setFlag(FLAG_H, ((a ^ b ^ r) & 0x10) != 0);
        r &= 0xFF;
        setNZ(r);
        return r;
    }

    protected int sbc(int a, int b) {
        int c = getFlag(FLAG_C) ? 0 : 1;
        int r = (a & 0xFF) - (b & 0xFF) - c;
        setFlag(FLAG_C, r >= 0);
        setFlag(FLAG_V, (((a ^ b) & (a ^ r)) & 0x80) != 0);
        // H is set when there is NO half-borrow (inverted compared to ADC)
        setFlag(FLAG_H, ((a ^ b ^ r) & 0x10) == 0);
        r &= 0xFF;
        setNZ(r);
        return r;
    }

    protected void cmp(int a, int b) {
        int r = (a & 0xFF) - (b & 0xFF);
        setFlag(FLAG_C, r >= 0);
        setNZ(r & 0xFF);
    }

    protected int asl(int v) {
        setFlag(FLAG_C, (v & 0x80) != 0);
        v = (v << 1) & 0xFF;
        setNZ(v);
        return v;
    }

    protected int lsr(int v) {
        setFlag(FLAG_C, (v & 0x01) != 0);
        v = (v >> 1) & 0x7F;
        setNZ(v);
        return v;
    }

    protected int rol(int v) {
        boolean c = getFlag(FLAG_C);
        setFlag(FLAG_C, (v & 0x80) != 0);
        v = ((v << 1) | (c ? 1 : 0)) & 0xFF;
        setNZ(v);
        return v;
    }

    protected int ror(int v) {
        boolean c = getFlag(FLAG_C);
        setFlag(FLAG_C, (v & 0x01) != 0);
        v = ((v >> 1) | (c ? 0x80 : 0)) & 0xFF;
        setNZ(v);
        return v;
    }

    // ==================== Helpers ====================

    protected void branch(boolean condition) {
        int offset = (byte) fetch();
        if (condition) regPC = (regPC + offset) & 0xFFFF;
    }

    protected void tcall(int n) {
        int vec = 0xFFDE - (n << 1);
        pushWord(regPC);
        regPC = readWord(vec);
    }

    protected void setBit(int bit, boolean set) {
        int addr = dp(fetch());
        int v = read(addr);
        if (set) v |= (1 << bit);
        else v &= ~(1 << bit);
        write(addr, v & 0xFF);
    }

    protected void bbsBbc(int bit, boolean branchIfSet) {
        int addr = dp(fetch());
        int v = read(addr);
        int off = (byte) fetch();
        if (((v >> bit) & 1) != 0 == branchIfSet) regPC = (regPC + off) & 0xFFFF;
    }

    // ==================== Debug / Accessors ====================

    public void setDebug(boolean d) {
        this.debug = d;
    }

    public boolean isHalted() {
        return halted;
    }

    public int getPC() {
        return regPC;
    }

    public int getA() {
        return regA;
    }

    public int getX() {
        return regX;
    }

    public int getY() {
        return regY;
    }

    public int getSP() {
        return regSP;
    }

    public int getPSW() {
        return regPSW;
    }
}
