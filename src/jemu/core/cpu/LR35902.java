/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Executes Game Boy CPU instructions and handles interrupts and CPU clock modes.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

public class LR35902 extends Processor {
    private int boardReadByteDirect(int address) {
        boardMemoryAccess(address, false);
        return memory.readByte(address);
    }

    private int boardWriteByteDirect(int address, int value) {
        boardMemoryAccess(address, true);
        return memory.writeByte(address, value);
    }

    // 8-bit registers
    public static final int B = 0;
    public static final int C = 1;
    public static final int D = 2;
    public static final int E = 3;
    public static final int H = 4;
    public static final int L = 5;
    public static final int F = 6;
    public static final int A = 7;

    // Flags - GB uses only upper 4 bits
    public static final int FZ = 0x80; // Zero
    public static final int FN = 0x40; // Negative/Subtract
    public static final int FH = 0x20; // Half-Carry
    public static final int FC = 0x10; // Carry

    // Interrupt bits
    public static final int INT_VBLANK = 0x01;
    public static final int INT_LCD = 0x02;
    public static final int INT_TIMER = 0x04;
    public static final int INT_SERIAL = 0x08;
    public static final int INT_JOYPAD = 0x10;

    // Interrupt vectors
    private static final int VEC_VBLANK = 0x40;
    private static final int VEC_LCD = 0x48;
    private static final int VEC_TIMER = 0x50;
    private static final int VEC_SERIAL = 0x58;
    private static final int VEC_JOYPAD = 0x60;

    protected final int[] reg = new int[8];

    protected int SP;
    protected int PC;

    // Interrupt Master Enable
    protected boolean IME;

    // EI delay counter:
    //   0 = no EI pending
    //   1 = EI was just executed, will activate after next instruction
    //   2 = activate IME now (before next interrupt check)
    protected int eiDelay;

    protected boolean halted;
    protected boolean haltBug;
    protected boolean stopped;

    // GBC double speed
    protected boolean doubleSpeed;

    // Back-reference to memory for CGB speed-switch check
    private jemu.system.gbc.GBCMemory gbcMemory;

    public LR35902(long cyclesPerSecond) {
        super("Sharp LR35902", cyclesPerSecond);
    }

    public void setGBCMemory(jemu.system.gbc.GBCMemory mem) {
        this.gbcMemory = mem;
    }

    // ============================================================
    // Reset
    // ============================================================
    @Override
    public void reset() {
        super.reset();
        for (int i = 0; i < reg.length; i++) {
            reg[i] = 0;
        }
        SP = 0;
        PC = 0;
        IME = false;
        eiDelay = 0;
        halted = false;
        haltBug = false;
        stopped = false;
        doubleSpeed = false;
        interruptPending = 0;
    }

    public void initDMG() {
        reg[A] = 0x01;
        reg[F] = 0xB0;
        reg[B] = 0x00;
        reg[C] = 0x13;
        reg[D] = 0x00;
        reg[E] = 0xD8;
        reg[H] = 0x01;
        reg[L] = 0x4D;
        SP = 0xFFFE;
        PC = 0x0100;
        IME = false;
        eiDelay = 0;
        halted = false;
        haltBug = false;
        stopped = false;
    }

    public void initCGB() {
        reg[A] = 0x11;
        reg[F] = 0x80;
        reg[B] = 0x00;
        reg[C] = 0x00;
        reg[D] = 0xFF;
        reg[E] = 0x56;
        reg[H] = 0x00;
        reg[L] = 0x0D;
        SP = 0xFFFE;
        PC = 0x0100;
        IME = false;
        eiDelay = 0;
        halted = false;
        haltBug = false;
        stopped = false;
    }

    // ============================================================
    // Register access
    // ============================================================
    public int getA() {
        return reg[A];
    }

    public int getB() {
        return reg[B];
    }

    public int getC() {
        return reg[C];
    }

    public int getD() {
        return reg[D];
    }

    public int getE() {
        return reg[E];
    }

    public int getH() {
        return reg[H];
    }

    public int getL() {
        return reg[L];
    }

    public int getF() {
        return reg[F] & 0xF0;
    }

    public int getAF() {
        return (reg[A] << 8) | (reg[F] & 0xF0);
    }

    public int getBC() {
        return (reg[B] << 8) | reg[C];
    }

    public int getDE() {
        return (reg[D] << 8) | reg[E];
    }

    public int getHL() {
        return (reg[H] << 8) | reg[L];
    }

    public int getSP() {
        return SP;
    }

    public int getPC() {
        return PC;
    }

    public void setA(int v) {
        reg[A] = v & 0xFF;
    }

    public void setB(int v) {
        reg[B] = v & 0xFF;
    }

    public void setC(int v) {
        reg[C] = v & 0xFF;
    }

    public void setD(int v) {
        reg[D] = v & 0xFF;
    }

    public void setE(int v) {
        reg[E] = v & 0xFF;
    }

    public void setH(int v) {
        reg[H] = v & 0xFF;
    }

    public void setL(int v) {
        reg[L] = v & 0xFF;
    }

    public void setF(int v) {
        reg[F] = v & 0xF0;
    }

    public void setAF(int v) {
        reg[A] = (v >> 8) & 0xFF;
        reg[F] = v & 0xF0;
    }

    public void setBC(int v) {
        reg[B] = (v >> 8) & 0xFF;
        reg[C] = v & 0xFF;
    }

    public void setDE(int v) {
        reg[D] = (v >> 8) & 0xFF;
        reg[E] = v & 0xFF;
    }

    public void setHL(int v) {
        reg[H] = (v >> 8) & 0xFF;
        reg[L] = v & 0xFF;
    }

    public void setSP(int v) {
        SP = v & 0xFFFF;
    }

    public void setPC(int v) {
        PC = v & 0xFFFF;
    }

    public void setIME(boolean v) {
        IME = v;
        eiDelay = 0;
    }

    public boolean isDoubleSpeed() {
        return doubleSpeed;
    }

    public boolean isHalted() {
        return halted;
    }

    public boolean isStopped() {
        return stopped;
    }

    public boolean getIME() {
        return IME;
    }

    public void setDoubleSpeed(boolean ds) {
        doubleSpeed = ds;
    }

    public void setClock(long cps) {
        cyclesPerSecond = cps;
    }

    // ============================================================
    // Stall the CPU for n T-cycles (used by OAM DMA etc.)
    // ============================================================
    public void stallCycles(int tCycles) {
        tick(tCycles);
    }

    // ============================================================
    // Cycle counting
    // ============================================================
    protected void tick(int tCycles) {
        cycles += tCycles;
        if (cycleDevice != null) {
            for (int i = 0; i < tCycles; i++) {
                cycleDevice.cycle();
            }
        }
    }

    // ============================================================
    // Memory access with timing
    // ============================================================
    protected int fetch8() {
        int v = readByte(PC) & 0xFF;
        if (haltBug) {
            haltBug = false;
        } else {
            PC = (PC + 1) & 0xFFFF;
        }
        tick(4);
        return v;
    }

    protected int fetch16() {
        int lo = readByte(PC) & 0xFF;
        PC = (PC + 1) & 0xFFFF;
        tick(4);
        int hi = readByte(PC) & 0xFF;
        PC = (PC + 1) & 0xFFFF;
        tick(4);
        return (hi << 8) | lo;
    }

    protected int read8(int addr) {
        tick(4);
        return readByte(addr & 0xFFFF) & 0xFF;
    }

    protected void write8(int addr, int val) {
        tick(4);
        writeByte(addr & 0xFFFF, val & 0xFF);
    }

    protected void push(int val) {
        tick(4);
        SP = (SP - 1) & 0xFFFF;
        write8(SP, (val >> 8) & 0xFF);
        SP = (SP - 1) & 0xFFFF;
        write8(SP, val & 0xFF);
    }

    protected int pop() {
        int lo = read8(SP);
        SP = (SP + 1) & 0xFFFF;
        int hi = read8(SP);
        SP = (SP + 1) & 0xFFFF;
        return (hi << 8) | lo;
    }

    // ============================================================
    // Register decode
    // ============================================================
    protected int readR8(int code) {
        switch (code & 7) {
            case 0:
                return reg[B];
            case 1:
                return reg[C];
            case 2:
                return reg[D];
            case 3:
                return reg[E];
            case 4:
                return reg[H];
            case 5:
                return reg[L];
            case 6:
                return read8(getHL());
            case 7:
                return reg[A];
        }
        return 0;
    }

    protected void writeR8(int code, int val) {
        val &= 0xFF;
        switch (code & 7) {
            case 0:
                reg[B] = val;
                return;
            case 1:
                reg[C] = val;
                return;
            case 2:
                reg[D] = val;
                return;
            case 3:
                reg[E] = val;
                return;
            case 4:
                reg[H] = val;
                return;
            case 5:
                reg[L] = val;
                return;
            case 6:
                write8(getHL(), val);
                return;
            case 7:
                reg[A] = val;
                return;
        }
    }

    // ============================================================
    // ALU operations
    // ============================================================
    protected void aluADD(int n) {
        int a = reg[A];
        int r = a + n;
        reg[F] = 0;
        if ((r & 0xFF) == 0) reg[F] |= FZ;
        if (((a & 0xF) + (n & 0xF)) > 0xF) reg[F] |= FH;
        if (r > 0xFF) reg[F] |= FC;
        reg[A] = r & 0xFF;
    }

    protected void aluADC(int n) {
        int a = reg[A];
        int c = (reg[F] & FC) != 0 ? 1 : 0;
        int r = a + n + c;
        reg[F] = 0;
        if ((r & 0xFF) == 0) reg[F] |= FZ;
        if (((a & 0xF) + (n & 0xF) + c) > 0xF) reg[F] |= FH;
        if (r > 0xFF) reg[F] |= FC;
        reg[A] = r & 0xFF;
    }

    protected void aluSUB(int n) {
        int a = reg[A];
        int r = a - n;
        reg[F] = FN;
        if ((r & 0xFF) == 0) reg[F] |= FZ;
        if ((a & 0xF) < (n & 0xF)) reg[F] |= FH;
        if (r < 0) reg[F] |= FC;
        reg[A] = r & 0xFF;
    }

    protected void aluSBC(int n) {
        int a = reg[A];
        int c = (reg[F] & FC) != 0 ? 1 : 0;
        int r = a - n - c;
        reg[F] = FN;
        if ((r & 0xFF) == 0) reg[F] |= FZ;
        if ((a & 0xF) - (n & 0xF) - c < 0) reg[F] |= FH;
        if (r < 0) reg[F] |= FC;
        reg[A] = r & 0xFF;
    }

    protected void aluAND(int n) {
        reg[A] = (reg[A] & n) & 0xFF;
        reg[F] = FH;
        if (reg[A] == 0) reg[F] |= FZ;
    }

    protected void aluXOR(int n) {
        reg[A] = (reg[A] ^ n) & 0xFF;
        reg[F] = 0;
        if (reg[A] == 0) reg[F] |= FZ;
    }

    protected void aluOR(int n) {
        reg[A] = (reg[A] | n) & 0xFF;
        reg[F] = 0;
        if (reg[A] == 0) reg[F] |= FZ;
    }

    protected void aluCP(int n) {
        int a = reg[A];
        int r = a - n;
        reg[F] = FN;
        if ((r & 0xFF) == 0) reg[F] |= FZ;
        if ((a & 0xF) < (n & 0xF)) reg[F] |= FH;
        if (r < 0) reg[F] |= FC;
    }

    protected int aluINC(int n) {
        n = (n + 1) & 0xFF;
        reg[F] = (reg[F] & FC);
        if (n == 0) reg[F] |= FZ;
        if ((n & 0xF) == 0) reg[F] |= FH;
        return n;
    }

    protected int aluDEC(int n) {
        n = (n - 1) & 0xFF;
        reg[F] = (reg[F] & FC) | FN;
        if (n == 0) reg[F] |= FZ;
        if ((n & 0xF) == 0xF) reg[F] |= FH;
        return n;
    }

    protected void aluADDHL(int n) {
        int hl = getHL();
        int r = hl + n;
        reg[F] = (reg[F] & FZ);
        if (((hl & 0xFFF) + (n & 0xFFF)) > 0xFFF) reg[F] |= FH;
        if (r > 0xFFFF) reg[F] |= FC;
        setHL(r & 0xFFFF);
        tick(4);
    }

    protected void aluADDSP() {
        int e = (byte) fetch8();
        int sp = SP;
        int r = (sp + e) & 0xFFFF;
        reg[F] = 0;
        if (((sp & 0xF) + (e & 0xF)) > 0xF) reg[F] |= FH;
        if (((sp & 0xFF) + (e & 0xFF)) > 0xFF) reg[F] |= FC;
        SP = r;
        tick(8);
    }

    protected void ldHLSPe() {
        int e = (byte) fetch8();
        int sp = SP;
        int r = (sp + e) & 0xFFFF;
        reg[F] = 0;
        if (((sp & 0xF) + (e & 0xF)) > 0xF) reg[F] |= FH;
        if (((sp & 0xFF) + (e & 0xFF)) > 0xFF) reg[F] |= FC;
        setHL(r);
        tick(4);
    }

    // ============================================================
    // Rotate/Shift (Accumulator)
    // ============================================================
    protected void rlca() {
        int a = reg[A];
        int bit7 = (a >> 7) & 1;
        reg[A] = ((a << 1) | bit7) & 0xFF;
        reg[F] = bit7 != 0 ? FC : 0;
    }

    protected void rrca() {
        int a = reg[A];
        int bit0 = a & 1;
        reg[A] = ((a >> 1) | (bit0 << 7)) & 0xFF;
        reg[F] = bit0 != 0 ? FC : 0;
    }

    protected void rla() {
        int a = reg[A];
        int oldC = (reg[F] & FC) != 0 ? 1 : 0;
        int bit7 = (a >> 7) & 1;
        reg[A] = ((a << 1) | oldC) & 0xFF;
        reg[F] = bit7 != 0 ? FC : 0;
    }

    protected void rra() {
        int a = reg[A];
        int oldC = (reg[F] & FC) != 0 ? 1 : 0;
        int bit0 = a & 1;
        reg[A] = ((a >> 1) | (oldC << 7)) & 0xFF;
        reg[F] = bit0 != 0 ? FC : 0;
    }

    // ============================================================
    // CB-prefix rotate/shift
    // ============================================================
    protected int cbRLC(int n) {
        int bit7 = (n >> 7) & 1;
        n = ((n << 1) | bit7) & 0xFF;
        reg[F] = 0;
        if (n == 0) reg[F] |= FZ;
        if (bit7 != 0) reg[F] |= FC;
        return n;
    }

    protected int cbRRC(int n) {
        int bit0 = n & 1;
        n = ((n >> 1) | (bit0 << 7)) & 0xFF;
        reg[F] = 0;
        if (n == 0) reg[F] |= FZ;
        if (bit0 != 0) reg[F] |= FC;
        return n;
    }

    protected int cbRL(int n) {
        int oldC = (reg[F] & FC) != 0 ? 1 : 0;
        int bit7 = (n >> 7) & 1;
        n = ((n << 1) | oldC) & 0xFF;
        reg[F] = 0;
        if (n == 0) reg[F] |= FZ;
        if (bit7 != 0) reg[F] |= FC;
        return n;
    }

    protected int cbRR(int n) {
        int oldC = (reg[F] & FC) != 0 ? 1 : 0;
        int bit0 = n & 1;
        n = ((n >> 1) | (oldC << 7)) & 0xFF;
        reg[F] = 0;
        if (n == 0) reg[F] |= FZ;
        if (bit0 != 0) reg[F] |= FC;
        return n;
    }

    protected int cbSLA(int n) {
        int bit7 = (n >> 7) & 1;
        n = (n << 1) & 0xFF;
        reg[F] = 0;
        if (n == 0) reg[F] |= FZ;
        if (bit7 != 0) reg[F] |= FC;
        return n;
    }

    protected int cbSRA(int n) {
        int bit0 = n & 1;
        n = ((n >> 1) | (n & 0x80)) & 0xFF;
        reg[F] = 0;
        if (n == 0) reg[F] |= FZ;
        if (bit0 != 0) reg[F] |= FC;
        return n;
    }

    protected int cbSRL(int n) {
        int bit0 = n & 1;
        n = (n >> 1) & 0xFF;
        reg[F] = 0;
        if (n == 0) reg[F] |= FZ;
        if (bit0 != 0) reg[F] |= FC;
        return n;
    }

    protected int cbSWAP(int n) {
        n = ((n >> 4) | ((n & 0xF) << 4)) & 0xFF;
        reg[F] = (n == 0) ? FZ : 0;
        return n;
    }

    protected void cbBIT(int bit, int n) {
        reg[F] = (reg[F] & FC) | FH;
        if ((n & (1 << bit)) == 0) reg[F] |= FZ;
    }

    // ============================================================
    // DAA
    // ============================================================
    protected void daa() {
        int a = reg[A];
        int correction = 0;
        boolean setCarry = false;

        if ((reg[F] & FN) == 0) {
            if ((reg[F] & FH) != 0 || (a & 0xF) > 9) correction |= 0x06;
            if ((reg[F] & FC) != 0 || a > 0x99) {
                correction |= 0x60;
                setCarry = true;
            }
            a = (a + correction) & 0xFF;
        } else {
            if ((reg[F] & FH) != 0) correction |= 0x06;
            if ((reg[F] & FC) != 0) {
                correction |= 0x60;
                setCarry = true;
            }
            a = (a - correction) & 0xFF;
        }

        reg[A] = a;
        reg[F] &= FN;
        if (a == 0) reg[F] |= FZ;
        if (setCarry) reg[F] |= FC;
    }

    // ============================================================
    // Interrupt handling
    // ============================================================
    protected int getIE() {
        if (memory != null) return boardReadByteDirect(0xFFFF) & 0x1F;
        return 0;
    }

    protected int getIF() {
        if (memory != null) return boardReadByteDirect(0xFF0F) & 0x1F;
        return interruptPending & 0x1F;
    }

    protected void clearIF(int mask) {
        if (memory != null) {
            int v = boardReadByteDirect(0xFF0F) & 0xFF;
            boardWriteByteDirect(0xFF0F, v & ~mask);
        }
        clearInterrupt(mask);
    }

    protected boolean handleInterrupts() {
        int ie = getIE();
        int ifr = getIF();
        int pending = ie & ifr;

        // Any pending interrupt wakes CPU from HALT or STOP
        if (pending != 0) {
            halted = false;
            stopped = false;
        }

        if (!IME || pending == 0) return false;

        IME = false;
        eiDelay = 0;

        int mask, vector;
        if ((pending & INT_VBLANK) != 0) {
            mask = INT_VBLANK;
            vector = VEC_VBLANK;
        } else if ((pending & INT_LCD) != 0) {
            mask = INT_LCD;
            vector = VEC_LCD;
        } else if ((pending & INT_TIMER) != 0) {
            mask = INT_TIMER;
            vector = VEC_TIMER;
        } else if ((pending & INT_SERIAL) != 0) {
            mask = INT_SERIAL;
            vector = VEC_SERIAL;
        } else {
            mask = INT_JOYPAD;
            vector = VEC_JOYPAD;
        }

        clearIF(mask);

        // 5 M-cycles: 2 internal + push(PC) + jump
        tick(8);
        push(PC);
        PC = vector;

        return true;
    }

    // ============================================================
    // Step — corrected EI delay
    //
    // Real GB hardware sequence per instruction:
    //   1. If eiDelay reached 2: set IME = true
    //   2. Check and handle interrupts
    //   3. Execute one instruction
    //   4. If EI was just executed: eiDelay = 1
    //   5. If eiDelay > 0: eiDelay++
    //
    // This ensures exactly ONE instruction runs after EI
    // before interrupts can fire.
    // ============================================================
    @Override
    public void stepOver() {
        step();
    }

    @Override
    public void step() {
        if (checkBreakpoint(PC)) return;

        // Step 1: If EI delay has counted to 2, activate IME now
        if (eiDelay >= 2) {
            IME = true;
            eiDelay = 0;
        }

        // Step 2: Handle interrupts (only fires if IME is true)
        if (handleInterrupts()) return;

        // Step 3: If halted/stopped, just burn cycles
        if (halted || stopped) {
            tick(4);
            // EI delay still ticks during HALT
            if (eiDelay > 0) eiDelay++;
            return;
        }

        // Step 4: Execute one instruction
        int op = fetch8();
        execute(op);

        // Step 5: Advance EI delay (if EI was executed, eiDelay is now 1)
        //         But DON'T advance if DI just cleared it (eiDelay == 0)
        //         and DON'T advance if it already reached 2 (handled at top)
        if (eiDelay > 0 && eiDelay < 2) {
            eiDelay++;
        }
    }

    // ============================================================
    // Main opcode dispatch
    // ============================================================
    protected void execute(int op) {
        if (op >= 0x40 && op <= 0x7F) {
            if (op == 0x76) doHalt();
            else writeR8((op >> 3) & 7, readR8(op & 7));
            return;
        }
        if (op >= 0x80 && op <= 0xBF) {
            int val = readR8(op & 7);
            switch ((op >> 3) & 7) {
                case 0:
                    aluADD(val);
                    break;
                case 1:
                    aluADC(val);
                    break;
                case 2:
                    aluSUB(val);
                    break;
                case 3:
                    aluSBC(val);
                    break;
                case 4:
                    aluAND(val);
                    break;
                case 5:
                    aluXOR(val);
                    break;
                case 6:
                    aluOR(val);
                    break;
                case 7:
                    aluCP(val);
                    break;
            }
            return;
        }

        switch (op) {
            case 0x00:
                break;

            case 0x06:
                reg[B] = fetch8();
                break;
            case 0x0E:
                reg[C] = fetch8();
                break;
            case 0x16:
                reg[D] = fetch8();
                break;
            case 0x1E:
                reg[E] = fetch8();
                break;
            case 0x26:
                reg[H] = fetch8();
                break;
            case 0x2E:
                reg[L] = fetch8();
                break;
            case 0x36:
                write8(getHL(), fetch8());
                break;
            case 0x3E:
                reg[A] = fetch8();
                break;

            case 0x0A:
                reg[A] = read8(getBC());
                break;
            case 0x1A:
                reg[A] = read8(getDE());
                break;
            case 0xFA:
                reg[A] = read8(fetch16());
                break;

            case 0x02:
                write8(getBC(), reg[A]);
                break;
            case 0x12:
                write8(getDE(), reg[A]);
                break;
            case 0xEA:
                write8(fetch16(), reg[A]);
                break;

            case 0xE0:
                write8(0xFF00 | fetch8(), reg[A]);
                break;
            case 0xF0:
                reg[A] = read8(0xFF00 | fetch8());
                break;
            case 0xE2:
                write8(0xFF00 | reg[C], reg[A]);
                break;
            case 0xF2:
                reg[A] = read8(0xFF00 | reg[C]);
                break;

            case 0x2A:
                {
                    int hl = getHL();
                    reg[A] = read8(hl);
                    setHL((hl + 1) & 0xFFFF);
                    break;
                }
            case 0x3A:
                {
                    int hl = getHL();
                    reg[A] = read8(hl);
                    setHL((hl - 1) & 0xFFFF);
                    break;
                }
            case 0x22:
                {
                    int hl = getHL();
                    write8(hl, reg[A]);
                    setHL((hl + 1) & 0xFFFF);
                    break;
                }
            case 0x32:
                {
                    int hl = getHL();
                    write8(hl, reg[A]);
                    setHL((hl - 1) & 0xFFFF);
                    break;
                }

            case 0x01:
                setBC(fetch16());
                break;
            case 0x11:
                setDE(fetch16());
                break;
            case 0x21:
                setHL(fetch16());
                break;
            case 0x31:
                SP = fetch16();
                break;

            case 0x08:
                {
                    int a = fetch16();
                    write8(a, SP & 0xFF);
                    write8(a + 1, (SP >> 8) & 0xFF);
                    break;
                }
            case 0xF9:
                SP = getHL();
                tick(4);
                break;
            case 0xF8:
                ldHLSPe();
                break;

            case 0xC5:
                push(getBC());
                break;
            case 0xD5:
                push(getDE());
                break;
            case 0xE5:
                push(getHL());
                break;
            case 0xF5:
                push(getAF());
                break;
            case 0xC1:
                setBC(pop());
                break;
            case 0xD1:
                setDE(pop());
                break;
            case 0xE1:
                setHL(pop());
                break;
            case 0xF1:
                setAF(pop());
                break;

            case 0xC6:
                aluADD(fetch8());
                break;
            case 0xCE:
                aluADC(fetch8());
                break;
            case 0xD6:
                aluSUB(fetch8());
                break;
            case 0xDE:
                aluSBC(fetch8());
                break;
            case 0xE6:
                aluAND(fetch8());
                break;
            case 0xEE:
                aluXOR(fetch8());
                break;
            case 0xF6:
                aluOR(fetch8());
                break;
            case 0xFE:
                aluCP(fetch8());
                break;

            case 0x04:
                reg[B] = aluINC(reg[B]);
                break;
            case 0x0C:
                reg[C] = aluINC(reg[C]);
                break;
            case 0x14:
                reg[D] = aluINC(reg[D]);
                break;
            case 0x1C:
                reg[E] = aluINC(reg[E]);
                break;
            case 0x24:
                reg[H] = aluINC(reg[H]);
                break;
            case 0x2C:
                reg[L] = aluINC(reg[L]);
                break;
            case 0x34:
                {
                    int hl = getHL();
                    write8(hl, aluINC(read8(hl)));
                    break;
                }
            case 0x3C:
                reg[A] = aluINC(reg[A]);
                break;

            case 0x05:
                reg[B] = aluDEC(reg[B]);
                break;
            case 0x0D:
                reg[C] = aluDEC(reg[C]);
                break;
            case 0x15:
                reg[D] = aluDEC(reg[D]);
                break;
            case 0x1D:
                reg[E] = aluDEC(reg[E]);
                break;
            case 0x25:
                reg[H] = aluDEC(reg[H]);
                break;
            case 0x2D:
                reg[L] = aluDEC(reg[L]);
                break;
            case 0x35:
                {
                    int hl = getHL();
                    write8(hl, aluDEC(read8(hl)));
                    break;
                }
            case 0x3D:
                reg[A] = aluDEC(reg[A]);
                break;

            case 0x09:
                aluADDHL(getBC());
                break;
            case 0x19:
                aluADDHL(getDE());
                break;
            case 0x29:
                aluADDHL(getHL());
                break;
            case 0x39:
                aluADDHL(SP);
                break;
            case 0xE8:
                aluADDSP();
                break;

            case 0x03:
                setBC((getBC() + 1) & 0xFFFF);
                tick(4);
                break;
            case 0x13:
                setDE((getDE() + 1) & 0xFFFF);
                tick(4);
                break;
            case 0x23:
                setHL((getHL() + 1) & 0xFFFF);
                tick(4);
                break;
            case 0x33:
                SP = (SP + 1) & 0xFFFF;
                tick(4);
                break;
            case 0x0B:
                setBC((getBC() - 1) & 0xFFFF);
                tick(4);
                break;
            case 0x1B:
                setDE((getDE() - 1) & 0xFFFF);
                tick(4);
                break;
            case 0x2B:
                setHL((getHL() - 1) & 0xFFFF);
                tick(4);
                break;
            case 0x3B:
                SP = (SP - 1) & 0xFFFF;
                tick(4);
                break;

            case 0x07:
                rlca();
                break;
            case 0x0F:
                rrca();
                break;
            case 0x17:
                rla();
                break;
            case 0x1F:
                rra();
                break;

            case 0x27:
                daa();
                break;
            case 0x2F:
                reg[A] = (~reg[A]) & 0xFF;
                reg[F] = (reg[F] & (FZ | FC)) | FN | FH;
                break;
            case 0x37:
                reg[F] = (reg[F] & FZ) | FC;
                break;
            case 0x3F:
                reg[F] = (reg[F] & FZ) | ((reg[F] & FC) != 0 ? 0 : FC);
                break;

            case 0xC3:
                {
                    int a = fetch16();
                    PC = a;
                    tick(4);
                    break;
                }
            case 0xE9:
                PC = getHL();
                break;

            case 0xC2:
                jpCC((reg[F] & FZ) == 0);
                break;
            case 0xCA:
                jpCC((reg[F] & FZ) != 0);
                break;
            case 0xD2:
                jpCC((reg[F] & FC) == 0);
                break;
            case 0xDA:
                jpCC((reg[F] & FC) != 0);
                break;

            case 0x18:
                {
                    int e = (byte) fetch8();
                    PC = (PC + e) & 0xFFFF;
                    tick(4);
                    break;
                }
            case 0x20:
                jrCC((reg[F] & FZ) == 0);
                break;
            case 0x28:
                jrCC((reg[F] & FZ) != 0);
                break;
            case 0x30:
                jrCC((reg[F] & FC) == 0);
                break;
            case 0x38:
                jrCC((reg[F] & FC) != 0);
                break;

            case 0xCD:
                {
                    int a = fetch16();
                    push(PC);
                    PC = a;
                    break;
                }
            case 0xC4:
                callCC((reg[F] & FZ) == 0);
                break;
            case 0xCC:
                callCC((reg[F] & FZ) != 0);
                break;
            case 0xD4:
                callCC((reg[F] & FC) == 0);
                break;
            case 0xDC:
                callCC((reg[F] & FC) != 0);
                break;

            case 0xC7:
                push(PC);
                PC = 0x00;
                break;
            case 0xCF:
                push(PC);
                PC = 0x08;
                break;
            case 0xD7:
                push(PC);
                PC = 0x10;
                break;
            case 0xDF:
                push(PC);
                PC = 0x18;
                break;
            case 0xE7:
                push(PC);
                PC = 0x20;
                break;
            case 0xEF:
                push(PC);
                PC = 0x28;
                break;
            case 0xF7:
                push(PC);
                PC = 0x30;
                break;
            case 0xFF:
                push(PC);
                PC = 0x38;
                break;

            case 0xC9:
                PC = pop();
                tick(4);
                break;
            case 0xC0:
                retCC((reg[F] & FZ) == 0);
                break;
            case 0xC8:
                retCC((reg[F] & FZ) != 0);
                break;
            case 0xD0:
                retCC((reg[F] & FC) == 0);
                break;
            case 0xD8:
                retCC((reg[F] & FC) != 0);
                break;

            case 0xD9:
                PC = pop();
                tick(4);
                IME = true;
                break;

                // DI: immediately disable interrupts and cancel any pending EI
            case 0xF3:
                IME = false;
                eiDelay = 0;
                break;

                // EI: start the delay counter. IME will be set after one more instruction.
            case 0xFB:
                eiDelay = 1;
                break;

            case 0x76:
                doHalt();
                break;
            case 0x10:
                doStop();
                break;

            case 0xCB:
                executeCB(fetch8());
                break;

            default:
                break;
        }
    }

    // ============================================================
    // Conditional helpers
    // ============================================================
    protected void jpCC(boolean cond) {
        int addr = fetch16();
        if (cond) {
            PC = addr;
            tick(4);
        }
    }

    protected void jrCC(boolean cond) {
        int e = (byte) fetch8();
        if (cond) {
            PC = (PC + e) & 0xFFFF;
            tick(4);
        }
    }

    protected void callCC(boolean cond) {
        int addr = fetch16();
        if (cond) {
            push(PC);
            PC = addr;
        }
    }

    protected void retCC(boolean cond) {
        tick(4);
        if (cond) {
            PC = pop();
            tick(4);
        }
    }

    // ============================================================
    // HALT
    // ============================================================
    protected void doHalt() {
        int pending = getIE() & getIF();
        if (!IME && pending != 0) {
            haltBug = true;
        } else {
            halted = true;
        }
    }

    // ============================================================
    // STOP
    // ============================================================
    protected void doStop() {
        fetch8();
        if (gbcMemory != null && gbcMemory.isSpeedSwitchPending()) {
            gbcMemory.executeSpeedSwitch();
            doubleSpeed = !doubleSpeed;
        } else {
            stopped = true;
        }
    }

    // ============================================================
    // CB prefix
    // ============================================================
    protected void executeCB(int op) {
        int r = op & 7;
        int bit = (op >> 3) & 7;

        switch (op & 0xC0) {
            case 0x00:
                {
                    int val = readR8(r);
                    switch (bit) {
                        case 0:
                            val = cbRLC(val);
                            break;
                        case 1:
                            val = cbRRC(val);
                            break;
                        case 2:
                            val = cbRL(val);
                            break;
                        case 3:
                            val = cbRR(val);
                            break;
                        case 4:
                            val = cbSLA(val);
                            break;
                        case 5:
                            val = cbSRA(val);
                            break;
                        case 6:
                            val = cbSWAP(val);
                            break;
                        case 7:
                            val = cbSRL(val);
                            break;
                    }
                    writeR8(r, val);
                    break;
                }
            case 0x40:
                cbBIT(bit, readR8(r));
                break;
            case 0x80:
                writeR8(r, readR8(r) & ~(1 << bit));
                break;
            case 0xC0:
                writeR8(r, readR8(r) | (1 << bit));
                break;
        }
    }

    // ============================================================
    // Debug
    // ============================================================
    @Override
    public String getState() {
        return String.format(
                "AF:%04X BC:%04X DE:%04X HL:%04X SP:%04X PC:%04X IME:%d EI:%d %s%s F:[%c%c%c%c] CYC:%d",
                getAF(),
                getBC(),
                getDE(),
                getHL(),
                SP,
                PC,
                IME ? 1 : 0,
                eiDelay,
                halted ? "HALT " : "",
                doubleSpeed ? "2x " : "",
                (reg[F] & FZ) != 0 ? 'Z' : '-',
                (reg[F] & FN) != 0 ? 'N' : '-',
                (reg[F] & FH) != 0 ? 'H' : '-',
                (reg[F] & FC) != 0 ? 'C' : '-',
                cycles);
    }
    // === Save State support ===

    public boolean isIME() {
        return IME;
    }

    public boolean getHaltBug() {
        return haltBug;
    }

    public void setHaltBug(boolean v) {
        haltBug = v;
    }

    public void setHalted(boolean v) {
        halted = v;
    }

    public int getStallCycles() {
        return 0;
    }
    // Note: stallCycles in this implementation burns cycles immediately via tick(),
    // so there's no pending stall counter to save/restore.
    public void setStallCycles(int v) {
        /* no-op for this implementation */
    }

    public int getPendingIME() {
        return eiDelay;
    }

    public void setPendingIME(int v) {
        eiDelay = v;
    }

    @Override
    public int getProgramCounter() {
        return PC & 0xFFFF;
    }
}
