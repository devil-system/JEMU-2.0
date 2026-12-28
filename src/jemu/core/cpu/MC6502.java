/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements MC6502 CPU execution and machine integration.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import jemu.core.*;
import jemu.core.device.*;

public class MC6502 extends Processor {
    private int boardReadByteDirect(int address) {
        boardMemoryAccess(address, false);
        return memory.readByte(address);
    }

    private int boardWriteByteDirect(int address, int value) {
        boardMemoryAccess(address, true);
        return memory.writeByte(address, value);
    }

    public static final int NMI_MASK = 0xffff0000;
    public static final int INT_MASK = 0x0000ffff;

    protected static final int FC = 0x01;
    protected static final int FZ = 0x02;
    protected static final int FI = 0x04;
    protected static final int FD = 0x08;
    protected static final int FB = 0x10;
    protected static final int FU = 0x20;
    protected static final int FV = 0x40;
    protected static final int FN = 0x80;

    protected static final int BIT_MASK = ~(FN | FV | FZ);

    protected int A, X, Y, S, PC, P;
    protected boolean ready = true;
    protected int sampledInterrupt;
    // I at the bus-cycle IRQ poll, encoded as (I + 1). Zero means an old
    // snapshot has no poll latch yet; use P until the next bus cycle.
    protected int sampledIrqMask;
    protected boolean nmiEdgeDetected = false;
    protected int prevNMIState = 0;
    protected boolean pendingNmiPulse = false;
    protected Object kernalTrap;
    protected int lastInstructionCycles = 0;

    /** Flag das anzeigt, dass die CPU durch KIL gestoppt wurde */
    protected boolean halted = false;

    /** Maximale Zyklen die eine einzelne Instruktion verbrauchen darf (Sicherheit) */
    private static final int MAX_CYCLES_PER_INSTRUCTION = 100;

    /** Zähler für Zyklen innerhalb einer Instruktion */
    private int instructionCycleCount = 0;

    /** Flag für Single-Step-Modus (begrenzt cycle-Loops) */
    private boolean singleStepMode = false;

    public MC6502(long cyclesPerSecond) {
        super("MC6502", cyclesPerSecond);
    }

    // --- Getter ---

    public int getA() {
        return A;
    }

    public int getX() {
        return X;
    }

    public int getY() {
        return Y;
    }

    public int getSP() {
        return S;
    }

    public int getS() {
        return S;
    }

    @Override
    public int getProgramCounter() {
        return PC;
    }

    public int getPC() {
        return PC;
    }

    public int getP() {
        return P;
    }

    public int getFlags() {
        return P;
    }

    public boolean getCarryFlag() {
        return (P & FC) != 0;
    }

    public boolean getZeroFlag() {
        return (P & FZ) != 0;
    }

    public boolean getInterruptFlag() {
        return (P & FI) != 0;
    }

    public boolean getDecimalFlag() {
        return (P & FD) != 0;
    }

    public boolean getOverflowFlag() {
        return (P & FV) != 0;
    }

    public boolean getNegativeFlag() {
        return (P & FN) != 0;
    }

    public int getStackAddress() {
        return 0x100 + S;
    }

    public int getLastInstructionCycles() {
        return lastInstructionCycles;
    }

    public long getCycles() {
        return cycles;
    }

    /**
     * Restores the complete CPU state from a snapshot (VIC-20 snapshot format shared with JAMSI).
     */
    public void setSnapshotState(
            int a,
            int x,
            int y,
            int s,
            int pc,
            int p,
            int interruptPending,
            boolean nmiEdgeDetected,
            int prevNMIState,
            boolean pendingNmiPulse,
            boolean halted,
            boolean ready,
            long cycles) {
        this.A = a;
        this.X = x;
        this.Y = y;
        this.S = s;
        this.PC = pc;
        this.P = p;
        this.interruptPending = interruptPending;
        this.nmiEdgeDetected = nmiEdgeDetected;
        this.prevNMIState = prevNMIState;
        this.pendingNmiPulse = pendingNmiPulse;
        this.halted = halted;
        this.ready = ready;
        this.cycles = cycles;
        this.sampledInterrupt = 0;
        this.sampledIrqMask = 0;
        this.instructionCycleCount = 0;
    }

    /** Snapshot export: fixed-order register values (see setSnapshotState). */
    public int[] getSnapshotState() {
        return new int[] {
            A,
            X,
            Y,
            S,
            PC,
            P,
            interruptPending,
            nmiEdgeDetected ? 1 : 0,
            prevNMIState,
            pendingNmiPulse ? 1 : 0,
            halted ? 1 : 0,
            ready ? 1 : 0
        };
    }

    public boolean isReady() {
        return ready;
    }

    public boolean isHalted() {
        return halted;
    }

    // --- Setter ---

    public void setA(int value) {
        A = value & 0xff;
    }

    public void setX(int value) {
        X = value & 0xff;
    }

    public void setY(int value) {
        Y = value & 0xff;
    }

    public void setS(int value) {
        S = value & 0xff;
    }

    public void setSP(int value) {
        S = value & 0xff;
    }

    public void setPC(int value) {
        PC = value & 0xffff;
    }

    public void setStatus(int value) {
        setP(value & 0xff);
    }

    public void setFlags(int value) {
        setP(value);
    }

    public void setOverflowFlag(boolean set) {
        if (set) {
            P |= FV;
        } else {
            P &= ~FV;
        }
    }

    public void setCarry(boolean value) {
        P = value ? P | FC : P & ~FC;
    }

    public void setKernalTrap(Object trap) {
        this.kernalTrap = trap;
    }

    public final void setReady(boolean value) {
        ready = value;
    }

    // --- Interrupt-Steuerung ---

    public void triggerNMI() {
        setInterrupt(NMI_MASK);
    }

    public void nmi() {
        pendingNmiPulse = true;
    }

    public void releaseNMI() {
        clearInterrupt(NMI_MASK);
    }

    public void setIRQ(int mask) {
        setInterrupt(mask & INT_MASK);
    }

    public void clearIRQ(int mask) {
        clearInterrupt(mask & INT_MASK);
    }

    // --- Reset ---

    @Override
    public void reset() {
        A = X = Y = 0x00;
        S = 0xfd;
        P = FU | FI;
        ready = true;
        halted = false;
        sampledInterrupt = 0;
        sampledIrqMask = 0;
        nmiEdgeDetected = false;
        prevNMIState = 0;
        interruptPending = 0;
        singleStepMode = false;
        instructionCycleCount = 0;
        PC = boardReadByteDirect(0xfffc) | (boardReadByteDirect(0xfffd) << 8);
    }

    // --- Speicherzugriff mit Zyklen ---

    @Override
    public int readByte(int address) {
        if (!ready) {
            if (singleStepMode || halted) {
                // Im Single-Step-Modus: nicht blockieren, sofort zurückkehren
                return boardReadByteDirect(address);
            }
            // Im normalen Modus: warten, aber mit Sicherheitslimit
            int waitCycles = 0;
            while (!ready && waitCycles < MAX_CYCLES_PER_INSTRUCTION) {
                cycle();
                waitCycles++;
            }
        }
        int result = boardReadByteDirect(address);
        cycle();
        return result;
    }

    @Override
    public int writeByte(int address, int value) {
        int result = boardWriteByteDirect(address, value);
        cycle();
        return result;
    }

    // --- Flag-Hilfen ---

    public final int setNZ(int in) {
        if (in == 0) {
            P = (P & ~FN) | FZ;
        } else {
            P = (P & ~(FZ | FN)) | (in & FN);
        }
        return in;
    }

    protected final void setP(int value) {
        P = (value | FU) & 0xff;
    }

    // --- Fetch / Stack ---

    public final int fetch() {
        if (!ready) {
            if (singleStepMode || halted) {
                // Im Single-Step-Modus: nicht blockieren
                int result = boardReadByteDirect(PC);
                PC = (PC + 1) & 0xffff;
                return result;
            }
            // Im normalen Modus: warten mit Sicherheitslimit
            int waitCycles = 0;
            while (!ready && waitCycles < MAX_CYCLES_PER_INSTRUCTION) {
                cycle();
                waitCycles++;
            }
        }
        int result = boardReadByteDirect(PC);
        PC = (PC + 1) & 0xffff;
        cycle();
        return result;
    }

    public final int fetchWord() {
        return fetch() | (fetch() << 8);
    }

    public final int readPC() {
        return readByte(PC);
    }

    public final void push(int value) {
        boardWriteByteDirect(0x100 + S, value);
        S = (S - 1) & 0xff;
        cycle();
    }

    public final void pushWord(int value) {
        push(value >> 8);
        push(value & 0xff);
    }

    public final int popFirst() {
        readByte(0x100 + S);
        S = (S + 1) & 0xff;
        return readByte(0x100 + S);
    }

    public final int pop() {
        S = (S + 1) & 0xff;
        return readByte(0x100 + S);
    }

    // --- Adressierungsmodi ---

    public final int zprd(int index) {
        int zp = fetch();
        readByte(zp);
        return readByte((zp + index) & 0xff);
    }

    public final int zprmw(int index) {
        int zp = fetch();
        readByte(zp);
        return (zp + index) & 0xff;
    }

    public final int indx() {
        int zp = fetch();
        readByte(zp);
        zp = (zp + X) & 0xff;
        return readByte(zp) | (readByte((zp + 1) & 0xff) << 8);
    }

    /** CPU-specific bank selection; ordinary NMOS 6502 behavior by default. */
    protected int loadAccumulatorIndirectY() {
        return indyrd();
    }

    protected void storeAccumulatorIndirectY() {
        writeByte(indywr(), A);
    }

    public final int indyrd() {
        int zp = fetch();
        int lo = readByte(zp);
        int hi = readByte((zp + 1) & 0xff);
        int base = lo | (hi << 8);
        int addr = (base + Y) & 0xffff;
        if ((base & 0xff00) != (addr & 0xff00)) {
            readByte((base & 0xff00) | (addr & 0xff));
        }
        return readByte(addr);
    }

    public final int indywr() {
        int zp = fetch();
        int lo = readByte(zp);
        int hi = readByte((zp + 1) & 0xff);
        int base = lo | (hi << 8);
        int addr = (base + Y) & 0xffff;
        readByte((base & 0xff00) | (addr & 0xff));
        return addr;
    }

    public final int absrd(int index) {
        int addr = fetchWord();
        int newAddr = (addr + index) & 0xffff;
        if ((addr & 0xff00) != (newAddr & 0xff00)) {
            readByte((addr & 0xff00) | (newAddr & 0xff));
        }
        return readByte(newAddr);
    }

    public final int absrmw(int index) {
        int addr = fetchWord();
        int newAddr = (addr + index) & 0xffff;
        readByte((addr & 0xff00) | (newAddr & 0xff));
        return newAddr;
    }

    // --- Zyklus-Verwaltung ---

    @Override
    public void cycle() {
        // Sicherheitscheck: Instruktion darf nicht endlos Zyklen verbrauchen
        instructionCycleCount++;
        if (singleStepMode && instructionCycleCount > MAX_CYCLES_PER_INSTRUCTION) {
            // Erzwinge Ende der Instruktion
            ready = true;
            return;
        }

        sampledInterrupt = interruptPending;
        sampledIrqMask = (P & FI) + 1;
        if (pendingNmiPulse) {
            pendingNmiPulse = false;
            nmiEdgeDetected = true;
        }
        int currentNMI = interruptPending & NMI_MASK;
        if (currentNMI != 0 && prevNMIState == 0) {
            nmiEdgeDetected = true;
        }
        prevNMIState = currentNMI;
        cycles++;
        if (cycleDevice != null) {
            cycleDevice.cycle();
        }
    }

    // --- Ausführung ---

    @Override
    public void step() {
        if (checkBreakpoint(PC)) {
            return;
        }
        executeOneInstruction();
    }

    /**
     * Single-Step für den Debugger. Verwendet den singleStepMode um Endlosschleifen in
     * readByte/fetch/cycle zu verhindern.
     */
    @Override
    public void singleStep() {
        if (halted) {
            // CPU ist durch KIL gestoppt - zeige Status, aber blockiere nicht
            return;
        }

        singleStepMode = true;
        instructionCycleCount = 0;
        try {
            step();
        } finally {
            singleStepMode = false;
        }
    }

    public int executeOne() {
        return executeOneInstruction();
    }

    public int executeOneInstruction() {
        long cyclesBefore = cycles;
        instructionCycleCount = 0;

        if (halted) {
            // CPU ist durch KIL angehalten
            if (singleStepMode) {
                // Im Debugger: einfach zurückkehren ohne zu blockieren
                return 0;
            }
            // Im normalen Betrieb: einen Zyklus verbrauchen
            cycle();
            lastInstructionCycles = 1;
            return 1;
        }

        if (nmiEdgeDetected) {
            nmiEdgeDetected = false;
            halted = false; // NMI hebt KIL auf
            doInterrupt(0xfffa);
        } else if ((sampledInterrupt & INT_MASK) != 0
                && (sampledIrqMask == 0 ? (P & FI) : sampledIrqMask - 1) == 0) {
            halted = false; // IRQ hebt KIL auf (wenn FI nicht gesetzt)
            doInterrupt(0xfffe);
        } else {
            if (!checkKernalTrap()) {
                executeOpcode(fetch());
            }
        }
        lastInstructionCycles = (int) (cycles - cyclesBefore);
        return lastInstructionCycles;
    }

    // --- Interrupt-Behandlung ---

    protected final void doInterrupt(int vector) {
        readPC();
        readPC();
        push(PC >> 8);
        push(PC & 0xff);
        if (vector == 0xfffe && nmiEdgeDetected) {
            nmiEdgeDetected = false;
            vector = 0xfffa;
        }
        push(P & ~FB);
        P |= FI;
        PC = readByte(vector) | (readByte(vector + 1) << 8);
    }

    // --- Kernal-Trap ---

    protected final boolean checkKernalTrap() {
        if (kernalTrap == null) {
            return false;
        }
        try {
            java.lang.reflect.Method method =
                    kernalTrap.getClass().getMethod("checkTrap", int.class, int[].class);
            int[] regs = {A, X, Y, S, P};
            Boolean result = (Boolean) method.invoke(kernalTrap, PC, regs);
            if (result) {
                A = regs[0];
                X = regs[1];
                Y = regs[2];
                S = regs[3];
                P = regs[4];
                int lo = pop();
                int hi = pop();
                PC = ((lo | (hi << 8)) + 1) & 0xffff;
                return true;
            }
        } catch (Exception e) {
            System.err.println("KERNAL trap error: " + e.getMessage());
        }
        return false;
    }

    // --- Illegaler Opcode ---

    public final void illegal(int opcode) {
        System.out.println(
                "Illegal Opcode: $"
                        + Util.hex((byte) opcode)
                        + " at $"
                        + Util.hex((short) (PC - 1)));
    }

    // --- Opcode-Dispatch ---

    protected final void executeOpcode(int opcode) {
        switch (opcode) {
            case 0x00:
                brk();
                break;
            case 0x01:
                setNZ(A |= readByte(indx()));
                break;
            case 0x02:
                kil();
                break;
            case 0x03:
                slo(indx());
                break;
            case 0x04:
                readByte(fetch());
                break;
            case 0x05:
                setNZ(A |= readByte(fetch()));
                break;
            case 0x06:
                asl(fetch());
                break;
            case 0x07:
                slo(fetch());
                break;
            case 0x08:
                readPC();
                push(P | FB | FU);
                break;
            case 0x09:
                setNZ(A |= fetch());
                break;
            case 0x0a:
                readPC();
                aslA();
                break;
            case 0x0b:
                anc();
                break;
            case 0x0c:
                readByte(fetchWord());
                break;
            case 0x0d:
                setNZ(A |= readByte(fetchWord()));
                break;
            case 0x0e:
                asl(fetchWord());
                break;
            case 0x0f:
                slo(fetchWord());
                break;

            case 0x10:
                branch((P & FN) == 0);
                break;
            case 0x11:
                setNZ(A |= indyrd());
                break;
            case 0x12:
                kil();
                break;
            case 0x13:
                slo(indywr());
                break;
            case 0x14:
                zprd(X);
                break;
            case 0x15:
                setNZ(A |= zprd(X));
                break;
            case 0x16:
                asl(zprmw(X));
                break;
            case 0x17:
                slo(zprmw(X));
                break;
            case 0x18:
                readPC();
                P &= ~FC;
                break;
            case 0x19:
                setNZ(A |= absrd(Y));
                break;
            case 0x1a:
                readPC();
                break;
            case 0x1b:
                slo(absrmw(Y));
                break;
            case 0x1c:
                absrd(X);
                break;
            case 0x1d:
                setNZ(A |= absrd(X));
                break;
            case 0x1e:
                asl(absrmw(X));
                break;
            case 0x1f:
                slo(absrmw(X));
                break;

            case 0x20:
                jsr();
                break;
            case 0x21:
                setNZ(A &= readByte(indx()));
                break;
            case 0x22:
                kil();
                break;
            case 0x23:
                rla(indx());
                break;
            case 0x24:
                bit(fetch());
                break;
            case 0x25:
                setNZ(A &= readByte(fetch()));
                break;
            case 0x26:
                rol(fetch());
                break;
            case 0x27:
                rla(fetch());
                break;
            case 0x28:
                plp();
                break;
            case 0x29:
                setNZ(A &= fetch());
                break;
            case 0x2a:
                readPC();
                rolA();
                break;
            case 0x2b:
                anc();
                break;
            case 0x2c:
                bit(fetchWord());
                break;
            case 0x2d:
                setNZ(A &= readByte(fetchWord()));
                break;
            case 0x2e:
                rol(fetchWord());
                break;
            case 0x2f:
                rla(fetchWord());
                break;

            case 0x30:
                branch((P & FN) != 0);
                break;
            case 0x31:
                setNZ(A &= indyrd());
                break;
            case 0x32:
                kil();
                break;
            case 0x33:
                rla(indywr());
                break;
            case 0x34:
                zprd(X);
                break;
            case 0x35:
                setNZ(A &= zprd(X));
                break;
            case 0x36:
                rol(zprmw(X));
                break;
            case 0x37:
                rla(zprmw(X));
                break;
            case 0x38:
                readPC();
                P |= FC;
                break;
            case 0x39:
                setNZ(A &= absrd(Y));
                break;
            case 0x3a:
                readPC();
                break;
            case 0x3b:
                rla(absrmw(Y));
                break;
            case 0x3c:
                absrd(X);
                break;
            case 0x3d:
                setNZ(A &= absrd(X));
                break;
            case 0x3e:
                rol(absrmw(X));
                break;
            case 0x3f:
                rla(absrmw(X));
                break;

            case 0x40:
                rti();
                break;
            case 0x41:
                setNZ(A ^= readByte(indx()));
                break;
            case 0x42:
                kil();
                break;
            case 0x43:
                sre(indx());
                break;
            case 0x44:
                readByte(fetch());
                break;
            case 0x45:
                setNZ(A ^= readByte(fetch()));
                break;
            case 0x46:
                lsr(fetch());
                break;
            case 0x47:
                sre(fetch());
                break;
            case 0x48:
                readPC();
                push(A);
                break;
            case 0x49:
                setNZ(A ^= fetch());
                break;
            case 0x4a:
                readPC();
                lsrA();
                break;
            case 0x4b:
                alr();
                break;
            case 0x4c:
                PC = fetchWord();
                break;
            case 0x4d:
                setNZ(A ^= readByte(fetchWord()));
                break;
            case 0x4e:
                lsr(fetchWord());
                break;
            case 0x4f:
                sre(fetchWord());
                break;

            case 0x50:
                branch((P & FV) == 0);
                break;
            case 0x51:
                setNZ(A ^= indyrd());
                break;
            case 0x52:
                kil();
                break;
            case 0x53:
                sre(indywr());
                break;
            case 0x54:
                zprd(X);
                break;
            case 0x55:
                setNZ(A ^= zprd(X));
                break;
            case 0x56:
                lsr(zprmw(X));
                break;
            case 0x57:
                sre(zprmw(X));
                break;
            case 0x58:
                readPC();
                setP(P & ~FI);
                break;
            case 0x59:
                setNZ(A ^= absrd(Y));
                break;
            case 0x5a:
                readPC();
                break;
            case 0x5b:
                sre(absrmw(Y));
                break;
            case 0x5c:
                absrd(X);
                break;
            case 0x5d:
                setNZ(A ^= absrd(X));
                break;
            case 0x5e:
                lsr(absrmw(X));
                break;
            case 0x5f:
                sre(absrmw(X));
                break;

            case 0x60:
                rts();
                break;
            case 0x61:
                adc(readByte(indx()));
                break;
            case 0x62:
                kil();
                break;
            case 0x63:
                rra(indx());
                break;
            case 0x64:
                readByte(fetch());
                break;
            case 0x65:
                adc(readByte(fetch()));
                break;
            case 0x66:
                ror(fetch());
                break;
            case 0x67:
                rra(fetch());
                break;
            case 0x68:
                pla();
                break;
            case 0x69:
                adc(fetch());
                break;
            case 0x6a:
                readPC();
                rorA();
                break;
            case 0x6b:
                arr();
                break;
            case 0x6c:
                jmpind();
                break;
            case 0x6d:
                adc(readByte(fetchWord()));
                break;
            case 0x6e:
                ror(fetchWord());
                break;
            case 0x6f:
                rra(fetchWord());
                break;

            case 0x70:
                branch((P & FV) != 0);
                break;
            case 0x71:
                adc(indyrd());
                break;
            case 0x72:
                kil();
                break;
            case 0x73:
                rra(indywr());
                break;
            case 0x74:
                zprd(X);
                break;
            case 0x75:
                adc(zprd(X));
                break;
            case 0x76:
                ror(zprmw(X));
                break;
            case 0x77:
                rra(zprmw(X));
                break;
            case 0x78:
                readPC();
                setP(P | FI);
                break;
            case 0x79:
                adc(absrd(Y));
                break;
            case 0x7a:
                readPC();
                break;
            case 0x7b:
                rra(absrmw(Y));
                break;
            case 0x7c:
                absrd(X);
                break;
            case 0x7d:
                adc(absrd(X));
                break;
            case 0x7e:
                ror(absrmw(X));
                break;
            case 0x7f:
                rra(absrmw(X));
                break;

            case 0x80:
                fetch();
                break;
            case 0x81:
                writeByte(indx(), A);
                break;
            case 0x82:
                fetch();
                break;
            case 0x83:
                writeByte(indx(), A & X);
                break;
            case 0x84:
                writeByte(fetch(), Y);
                break;
            case 0x85:
                writeByte(fetch(), A);
                break;
            case 0x86:
                writeByte(fetch(), X);
                break;
            case 0x87:
                writeByte(fetch(), A & X);
                break;
            case 0x88:
                readPC();
                setNZ(Y = (Y - 1) & 0xff);
                break;
            case 0x89:
                fetch();
                break;
            case 0x8a:
                readPC();
                setNZ(A = X);
                break;
            case 0x8b:
                xaa();
                break;
            case 0x8c:
                writeByte(fetchWord(), Y);
                break;
            case 0x8d:
                writeByte(fetchWord(), A);
                break;
            case 0x8e:
                writeByte(fetchWord(), X);
                break;
            case 0x8f:
                writeByte(fetchWord(), A & X);
                break;

            case 0x90:
                branch((P & FC) == 0);
                break;
            case 0x91:
                storeAccumulatorIndirectY();
                break;
            case 0x92:
                kil();
                break;
            case 0x93:
                sha_indy();
                break;
            case 0x94:
                writeByte(zprmw(X), Y);
                break;
            case 0x95:
                writeByte(zprmw(X), A);
                break;
            case 0x96:
                writeByte(zprmw(Y), X);
                break;
            case 0x97:
                writeByte(zprmw(Y), A & X);
                break;
            case 0x98:
                readPC();
                setNZ(A = Y);
                break;
            case 0x99:
                writeByte(absrmw(Y), A);
                break;
            case 0x9a:
                readPC();
                S = X;
                break;
            case 0x9b:
                tas();
                break;
            case 0x9c:
                shy();
                break;
            case 0x9d:
                writeByte(absrmw(X), A);
                break;
            case 0x9e:
                shx();
                break;
            case 0x9f:
                sha_absy();
                break;

            case 0xa0:
                setNZ(Y = fetch());
                break;
            case 0xa1:
                setNZ(A = readByte(indx()));
                break;
            case 0xa2:
                setNZ(X = fetch());
                break;
            case 0xa3:
                setNZ(A = X = readByte(indx()));
                break;
            case 0xa4:
                setNZ(Y = readByte(fetch()));
                break;
            case 0xa5:
                setNZ(A = readByte(fetch()));
                break;
            case 0xa6:
                setNZ(X = readByte(fetch()));
                break;
            case 0xa7:
                setNZ(A = X = readByte(fetch()));
                break;
            case 0xa8:
                readPC();
                setNZ(Y = A);
                break;
            case 0xa9:
                setNZ(A = fetch());
                break;
            case 0xaa:
                readPC();
                setNZ(X = A);
                break;
            case 0xab:
                lax_imm();
                break;
            case 0xac:
                setNZ(Y = readByte(fetchWord()));
                break;
            case 0xad:
                setNZ(A = readByte(fetchWord()));
                break;
            case 0xae:
                setNZ(X = readByte(fetchWord()));
                break;
            case 0xaf:
                setNZ(A = X = readByte(fetchWord()));
                break;

            case 0xb0:
                branch((P & FC) != 0);
                break;
            case 0xb1:
                setNZ(A = loadAccumulatorIndirectY());
                break;
            case 0xb2:
                kil();
                break;
            case 0xb3:
                setNZ(A = X = indyrd());
                break;
            case 0xb4:
                setNZ(Y = zprd(X));
                break;
            case 0xb5:
                setNZ(A = zprd(X));
                break;
            case 0xb6:
                setNZ(X = zprd(Y));
                break;
            case 0xb7:
                setNZ(A = X = zprd(Y));
                break;
            case 0xb8:
                readPC();
                P &= ~FV;
                break;
            case 0xb9:
                setNZ(A = absrd(Y));
                break;
            case 0xba:
                readPC();
                setNZ(X = S);
                break;
            case 0xbb:
                las();
                break;
            case 0xbc:
                setNZ(Y = absrd(X));
                break;
            case 0xbd:
                setNZ(A = absrd(X));
                break;
            case 0xbe:
                setNZ(X = absrd(Y));
                break;
            case 0xbf:
                setNZ(A = X = absrd(Y));
                break;

            case 0xc0:
                cmp(Y, fetch());
                break;
            case 0xc1:
                cmp(A, readByte(indx()));
                break;
            case 0xc2:
                fetch();
                break;
            case 0xc3:
                dcp(indx());
                break;
            case 0xc4:
                cmp(Y, readByte(fetch()));
                break;
            case 0xc5:
                cmp(A, readByte(fetch()));
                break;
            case 0xc6:
                dec(fetch());
                break;
            case 0xc7:
                dcp(fetch());
                break;
            case 0xc8:
                readPC();
                setNZ(Y = (Y + 1) & 0xff);
                break;
            case 0xc9:
                cmp(A, fetch());
                break;
            case 0xca:
                readPC();
                setNZ(X = (X - 1) & 0xff);
                break;
            case 0xcb:
                axs();
                break;
            case 0xcc:
                cmp(Y, readByte(fetchWord()));
                break;
            case 0xcd:
                cmp(A, readByte(fetchWord()));
                break;
            case 0xce:
                dec(fetchWord());
                break;
            case 0xcf:
                dcp(fetchWord());
                break;

            case 0xd0:
                branch((P & FZ) == 0);
                break;
            case 0xd1:
                cmp(A, indyrd());
                break;
            case 0xd2:
                kil();
                break;
            case 0xd3:
                dcp(indywr());
                break;
            case 0xd4:
                zprd(X);
                break;
            case 0xd5:
                cmp(A, zprd(X));
                break;
            case 0xd6:
                dec(zprmw(X));
                break;
            case 0xd7:
                dcp(zprmw(X));
                break;
            case 0xd8:
                readPC();
                P &= ~FD;
                break;
            case 0xd9:
                cmp(A, absrd(Y));
                break;
            case 0xda:
                readPC();
                break;
            case 0xdb:
                dcp(absrmw(Y));
                break;
            case 0xdc:
                absrd(X);
                break;
            case 0xdd:
                cmp(A, absrd(X));
                break;
            case 0xde:
                dec(absrmw(X));
                break;
            case 0xdf:
                dcp(absrmw(X));
                break;

            case 0xe0:
                cmp(X, fetch());
                break;
            case 0xe1:
                sbc(readByte(indx()));
                break;
            case 0xe2:
                fetch();
                break;
            case 0xe3:
                isc(indx());
                break;
            case 0xe4:
                cmp(X, readByte(fetch()));
                break;
            case 0xe5:
                sbc(readByte(fetch()));
                break;
            case 0xe6:
                inc(fetch());
                break;
            case 0xe7:
                isc(fetch());
                break;
            case 0xe8:
                readPC();
                setNZ(X = (X + 1) & 0xff);
                break;
            case 0xe9:
                sbc(fetch());
                break;
            case 0xea:
                readPC();
                break;
            case 0xeb:
                sbc(fetch());
                break;
            case 0xec:
                cmp(X, readByte(fetchWord()));
                break;
            case 0xed:
                sbc(readByte(fetchWord()));
                break;
            case 0xee:
                inc(fetchWord());
                break;
            case 0xef:
                isc(fetchWord());
                break;

            case 0xf0:
                branch((P & FZ) != 0);
                break;
            case 0xf1:
                sbc(indyrd());
                break;
            case 0xf2:
                kil();
                break;
            case 0xf3:
                isc(indywr());
                break;
            case 0xf4:
                zprd(X);
                break;
            case 0xf5:
                sbc(zprd(X));
                break;
            case 0xf6:
                inc(zprmw(X));
                break;
            case 0xf7:
                isc(zprmw(X));
                break;
            case 0xf8:
                readPC();
                P |= FD;
                break;
            case 0xf9:
                sbc(absrd(Y));
                break;
            case 0xfa:
                readPC();
                break;
            case 0xfb:
                isc(absrmw(Y));
                break;
            case 0xfc:
                absrd(X);
                break;
            case 0xfd:
                sbc(absrd(X));
                break;
            case 0xfe:
                inc(absrmw(X));
                break;
            case 0xff:
                isc(absrmw(X));
                break;

            default:
                illegal(opcode);
                break;
        }
    }

    // ========================================================
    // Instruktionen
    // ========================================================

    protected final void brk() {
        fetch();
        push(PC >> 8);
        push(PC & 0xff);
        push(P | FB | FU);
        P |= FI;
        int v;
        if (nmiEdgeDetected) {
            nmiEdgeDetected = false;
            v = 0xfffa;
        } else {
            v = 0xfffe;
        }
        PC = readByte(v) | (readByte(v + 1) << 8);
    }

    protected final void jsr() {
        int lo = fetch();
        readByte(0x100 + S);
        pushWord(PC);
        PC = lo | (fetch() << 8);
    }

    protected final void rti() {
        readPC();
        setP(popFirst());
        PC = pop() | (pop() << 8);
    }

    protected final void rts() {
        readPC();
        readByte(0x100 + S);
        S = (S + 1) & 0xff;
        int lo = readByte(0x100 + S);
        S = (S + 1) & 0xff;
        int hi = readByte(0x100 + S);
        PC = lo | (hi << 8);
        readByte(PC);
        PC = (PC + 1) & 0xffff;
    }

    protected final void jmpind() {
        int addr = fetchWord();
        int lo = readByte(addr);
        PC = lo | (readByte((addr & 0xff00) | ((addr + 1) & 0xff)) << 8);
    }

    protected final void branch(boolean cond) {
        byte rel = (byte) fetch();
        if (cond) {
            readPC();
            int old = PC;
            int nw = (PC + rel) & 0xffff;
            if ((old & 0xff00) != (nw & 0xff00)) {
                readByte((old & 0xff00) | (nw & 0x00ff));
            }
            PC = nw;
        }
    }

    protected final void plp() {
        readPC();
        setP(popFirst());
    }

    protected final void pla() {
        readPC();
        setNZ(A = popFirst());
    }

    protected final void kil() {
        // Setze halted-Flag statt ready=false, um Endlosschleifen zu vermeiden
        halted = true;
        ready = false;
        // PC bleibt auf dem KIL-Opcode stehen (bereits durch fetch() inkrementiert)
        PC = (PC - 1) & 0xFFFF;
    }

    // --- Shift / Rotate ---

    protected final void asl(int a) {
        int v = readByte(a);
        writeByte(a, v);
        P = (v & 0x80) != 0 ? P | FC : P & ~FC;
        writeByte(a, setNZ((v << 1) & 0xff));
    }

    protected final void aslA() {
        P = (A & 0x80) != 0 ? P | FC : P & ~FC;
        setNZ(A = (A << 1) & 0xff);
    }

    protected final void rol(int a) {
        int v = readByte(a);
        writeByte(a, v);
        int c = P & FC;
        P = (v & 0x80) != 0 ? P | FC : P & ~FC;
        writeByte(a, setNZ(((v << 1) | c) & 0xff));
    }

    protected final void rolA() {
        int c = P & FC;
        P = (A & 0x80) != 0 ? P | FC : P & ~FC;
        setNZ(A = ((A << 1) | c) & 0xff);
    }

    protected final void lsr(int a) {
        int v = readByte(a);
        writeByte(a, v);
        P = (v & 1) != 0 ? P | FC : P & ~FC;
        writeByte(a, setNZ(v >> 1));
    }

    protected final void lsrA() {
        P = (A & 1) != 0 ? P | FC : P & ~FC;
        setNZ(A >>= 1);
    }

    protected final void ror(int a) {
        int v = readByte(a);
        writeByte(a, v);
        int c = (P & FC) != 0 ? 0x80 : 0;
        P = (v & 1) != 0 ? P | FC : P & ~FC;
        writeByte(a, setNZ((v >> 1) | c));
    }

    protected final void rorA() {
        int c = (P & FC) != 0 ? 0x80 : 0;
        P = (A & 1) != 0 ? P | FC : P & ~FC;
        setNZ(A = (A >> 1) | c);
    }

    // --- BIT ---

    protected final void bit(int a) {
        int v = readByte(a);
        P = (P & BIT_MASK) | (v & (FN | FV)) | ((A & v) == 0 ? FZ : 0);
    }

    // --- Arithmetik ---

    protected void adc(int val) {
        val &= 0xFF;
        int cy = (P & FC) != 0 ? 1 : 0;
        int a = A & 0xFF;

        if ((P & FD) != 0) {
            int lo = (a & 0x0F) + (val & 0x0F) + cy;
            int hi = (a & 0xF0) + (val & 0xF0);
            if (lo > 9) {
                hi += 0x10;
                lo += 6;
            }
            LOCAL_SET_OVERFLOW(a, val, hi);
            if (hi > 0x90) {
                hi += 0x60;
            }
            P = (hi & 0xFF00) != 0 ? P | FC : P & ~FC;

            A = (lo & 0x0F) | (hi & 0xF0);

            int bin = (a + val + cy) & 0xFF;
            P &= ~(FN | FZ);
            if (bin == 0) {
                P |= FZ;
            }
            P |= (A & FN);
        } else {
            int s = a + val + cy;
            if ((((a ^ val) & 0x80) == 0) && (((a ^ s) & 0x80) != 0)) {
                P |= FV;
            } else {
                P &= ~FV;
            }
            P = s > 0xFF ? P | FC : P & ~FC;
            A = s & 0xFF;
            setNZ(A);
        }
    }

    protected void sbc(int val) {
        val &= 0xFF;
        int cy = (P & FC) != 0 ? 0 : 1;
        int a = A & 0xFF;

        if ((P & FD) != 0) {
            int tmp = a - val - cy;

            if (((a ^ tmp) & (a ^ val) & 0x80) != 0) {
                P |= FV;
            } else {
                P &= ~FV;
            }

            P = (a + (P & FC) - 1 >= val) ? P | FC : P & ~FC;

            setNZ(tmp & 0xFF);

            int result = tmp;
            if ((tmp & 0xFFFF) > 0xFF) {
                result -= 0x60;
            }
            int tmpLo = (a & 0x0F) - (val & 0x0F) - cy;
            if ((tmpLo & 0xFFFF) > 0xFF) {
                result -= 6;
            }
            A = result & 0xFF;
        } else {
            int d = a - val - cy;
            int res = d & 0xFF;
            if (((a ^ res) & (a ^ val) & 0x80) != 0) {
                P |= FV;
            } else {
                P &= ~FV;
            }
            P = (d & 0x100) == 0 ? P | FC : P & ~FC;
            A = res;
            setNZ(A);
        }
    }

    private void LOCAL_SET_OVERFLOW(int a, int val, int result) {
        if (((~(a ^ val)) & (a ^ result) & 0x80) != 0) {
            P |= FV;
        } else {
            P &= ~FV;
        }
    }

    protected final void cmp(int reg, int val) {
        int r = reg - val;
        P = (P & ~(FN | FZ | FC)) | (r >= 0 ? FC : 0) | ((r & 0xff) == 0 ? FZ : 0) | (r & 0x80);
    }

    protected final void dec(int a) {
        int v = readByte(a);
        writeByte(a, v);
        writeByte(a, setNZ((v - 1) & 0xff));
    }

    protected final void inc(int a) {
        int v = readByte(a);
        writeByte(a, v);
        writeByte(a, setNZ((v + 1) & 0xff));
    }

    // --- Undokumentierte Opcodes ---

    protected final void anc() {
        setNZ(A &= fetch());
        P = (A & 0x80) != 0 ? P | FC : P & ~FC;
    }

    protected final void alr() {
        A &= fetch();
        P = (A & 1) != 0 ? P | FC : P & ~FC;
        setNZ(A >>= 1);
    }

    protected final void arr() {
        A &= fetch();
        if ((P & FD) != 0) {
            int t = A;
            A = ((P & FC) != 0 ? 0x80 : 0) | (A >> 1);
            P &= ~(FN | FZ | FC | FV);
            P |= (A == 0 ? FZ : 0) | (A & FN);
            if (((A ^ t) & 0x40) != 0) {
                P |= FV;
            }
            if (((t & 0x0f) + (t & 0x01)) > 5) {
                A = (A & 0xf0) | ((A + 6) & 0x0f);
            }
            if (((t & 0xf0) + (t & 0x10)) > 0x50) {
                A = (A + 0x60) & 0xff;
                P |= FC;
            }
        } else {
            A = ((P & FC) != 0 ? 0x80 : 0) | (A >> 1);
            setNZ(A);
            P = (A & 0x40) != 0 ? P | FC : P & ~FC;
            P = ((A & 0x40) ^ ((A & 0x20) << 1)) != 0 ? P | FV : P & ~FV;
        }
    }

    protected final void axs() {
        int v = fetch();
        int r = (A & X) - v;
        P = r >= 0 ? P | FC : P & ~FC;
        setNZ(X = r & 0xff);
    }

    protected final void dcp(int a) {
        int v = readByte(a);
        writeByte(a, v);
        v = (v - 1) & 0xff;
        writeByte(a, v);
        cmp(A, v);
    }

    protected final void isc(int a) {
        int v = readByte(a);
        writeByte(a, v);
        v = (v + 1) & 0xff;
        writeByte(a, v);
        sbc(v);
    }

    protected final void slo(int a) {
        int v = readByte(a);
        writeByte(a, v);
        P = (v & 0x80) != 0 ? P | FC : P & ~FC;
        v = (v << 1) & 0xff;
        writeByte(a, v);
        setNZ(A |= v);
    }

    protected final void rla(int a) {
        int v = readByte(a);
        writeByte(a, v);
        int c = P & FC;
        P = (v & 0x80) != 0 ? P | FC : P & ~FC;
        v = ((v << 1) | c) & 0xff;
        writeByte(a, v);
        setNZ(A &= v);
    }

    protected final void sre(int a) {
        int v = readByte(a);
        writeByte(a, v);
        P = (v & 1) != 0 ? P | FC : P & ~FC;
        v >>= 1;
        writeByte(a, v);
        setNZ(A ^= v);
    }

    protected final void rra(int a) {
        int v = readByte(a);
        writeByte(a, v);
        int c = (P & FC) != 0 ? 0x80 : 0;
        P = (v & 1) != 0 ? P | FC : P & ~FC;
        v = (v >> 1) | c;
        writeByte(a, v);
        adc(v);
    }

    protected final void las() {
        int v = absrd(Y) & S;
        setNZ(A = X = S = v);
    }

    protected final void lax_imm() {
        A = fetch();
        X = A;
        setNZ(A);
    }

    protected final void xaa() {
        A = X;
        setNZ(A &= fetch());
    }

    protected final void sha_indy() {
        int a = indywr();
        writeByte(a, A & X & ((a >> 8) + 1));
    }

    protected final void sha_absy() {
        int a = absrmw(Y);
        writeByte(a, A & X & ((a >> 8) + 1));
    }

    protected final void shx() {
        int a = absrmw(Y);
        writeByte(a, X & ((a >> 8) + 1));
    }

    protected final void shy() {
        int a = absrmw(X);
        writeByte(a, Y & ((a >> 8) + 1));
    }

    protected final void tas() {
        S = A & X;
        int a = absrmw(Y);
        writeByte(a, A & X & ((a >> 8) + 1));
    }

    // --- Debug / State ---

    @Override
    public String getState() {
        return "A="
                + Util.hex((byte) A)
                + " X="
                + Util.hex((byte) X)
                + " Y="
                + Util.hex((byte) Y)
                + " S="
                + Util.hex((byte) S)
                + " PC="
                + Util.hex((short) PC)
                + " P="
                + Util.hex((byte) P)
                + " ["
                + flagsToString()
                + "]"
                + (halted ? " [HALTED]" : "");
    }

    public String flagsToString() {
        StringBuilder sb = new StringBuilder(8);
        sb.append((P & FN) != 0 ? 'N' : '.');
        sb.append((P & FV) != 0 ? 'V' : '.');
        sb.append('-');
        sb.append((P & FB) != 0 ? 'B' : '.');
        sb.append((P & FD) != 0 ? 'D' : '.');
        sb.append((P & FI) != 0 ? 'I' : '.');
        sb.append((P & FZ) != 0 ? 'Z' : '.');
        sb.append((P & FC) != 0 ? 'C' : '.');
        return sb.toString();
    }

    @Override
    public void stepOver() {
        step();
    }

    // --- Register-Definitionen ---

    protected static final Register[] REGISTERS = {
        new Register("Flags", 8, "NV-BDIZC"),
        new Register("A", 8),
        new Register("S", 8, 1),
        new Register("X", 8),
        new Register("P", 8, 1),
        new Register("Y", 8),
        new Register("PC", 16, 1)
    };

    @Override
    public Register[] getRegisters() {
        return REGISTERS;
    }

    @Override
    public int getRegisterValue(int index) {
        switch (index) {
            case 0:
                return P;
            case 1:
                return A;
            case 2:
                return S;
            case 3:
                return X;
            case 4:
                return P;
            case 5:
                return Y;
            case 6:
                return PC;
            default:
                return 0;
        }
    }
}
