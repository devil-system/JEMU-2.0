/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements ARM7 TDMI CPU execution and machine integration.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// ARM7TDMI.java - Korrigiert
package jemu.core.cpu;

import jemu.core.device.memory.Memory;
import jemu.system.gba.GBAMemory;

public class ARM7TDMI extends Processor {

    public static final int R0 = 0;
    public static final int R1 = 1;
    public static final int R2 = 2;
    public static final int R3 = 3;
    public static final int R4 = 4;
    public static final int R5 = 5;
    public static final int R6 = 6;
    public static final int R7 = 7;
    public static final int R8 = 8;
    public static final int R9 = 9;
    public static final int R10 = 10;
    public static final int R11 = 11;
    public static final int R12 = 12;
    public static final int ARM_SP = 13;
    public static final int ARM_LR = 14;
    public static final int ARM_PC = 15;
    public static final int CPSR_N = 31;
    public static final int CPSR_Z = 30;
    public static final int CPSR_C = 29;
    public static final int CPSR_V = 28;
    public static final int CPSR_I = 7;
    public static final int CPSR_F = 6;
    public static final int CPSR_T = 5;
    public static final int PSR_USER_MASK = 0xF0000000;
    public static final int PSR_PRIV_MASK = 0x000000CF;
    public static final int PSR_STATE_MASK = 0x00000020;
    public static final int MODE_USER = 0x10;
    public static final int MODE_FIQ = 0x11;
    public static final int MODE_IRQ = 0x12;
    public static final int MODE_SUPERVISOR = 0x13;
    public static final int MODE_ABORT = 0x17;
    public static final int MODE_UNDEFINED = 0x1B;
    public static final int MODE_SYSTEM = 0x1F;
    public static final int EXEC_ARM = 0;
    public static final int EXEC_THUMB = 1;
    public static final int WORD_SIZE_ARM = 4;
    public static final int WORD_SIZE_THUMB = 2;
    public static final int BASE_RESET = 0x00000000;
    public static final int BASE_UNDEF = 0x00000004;
    public static final int BASE_SWI = 0x00000008;
    public static final int BASE_PABT = 0x0000000C;
    public static final int BASE_DABT = 0x00000010;
    public static final int BASE_IRQ = 0x00000018;
    public static final int BASE_FIQ = 0x0000001C;
    public static final int INT_IRQ = 0x01;
    public static final int INT_FIQ = 0x02;
    private static final int BANK_NONE = 0;
    private static final int BANK_FIQ = 1;
    private static final int BANK_IRQ = 2;
    private static final int BANK_SVC = 3;
    private static final int BANK_ABT = 4;
    private static final int BANK_UND = 5;
    private static final int[] CONDITION_LUT = {
        0x0F0F, // 0:  EQ  Z=1
        0xF0F0, // 1:  NE  Z=0
        0xCCCC, // 2:  CS  C=1
        0x3333, // 3:  CC  C=0
        0xFF00, // 4:  MI  N=1
        0x00FF, // 5:  PL  N=0
        0xAAAA, // 6:  VS  V=1
        0x5555, // 7:  VC  V=0
        0x0C0C, // 8:  HI  C=1 && Z=0
        0xF3F3, // 9:  LS  C=0 || Z=1
        0xAA55, // 10: GE  N==V
        0x55AA, // 11: LT  N!=V
        0x0A05, // 12: GT  Z=0 && N==V
        0xF5FA, // 13: LE  Z=1 || N!=V
        0xFFFF, // 14: AL  always
        0x0000 // 15: NV  never / special
    };

    protected final int[] gprs = new int[16];
    protected final int[][] bankedRegisters = new int[6][7];
    protected final int[] bankedSPSRs = new int[6];
    protected int cpsr;
    protected int spsr;
    protected int privilegeMode;
    protected int executionMode;
    protected final int[] prefetch = new int[2];
    protected int shifterOperand;
    protected int shifterCarryOut;
    protected boolean halted;
    protected boolean pcChanged;
    protected GBAMemory gbaMemory;

    public ARM7TDMI(long cyclesPerSecond) {
        super("ARM7TDMI", cyclesPerSecond);
    }

    public void setMemoryDevice(Memory value) {
        super.setMemoryDevice(value);
        gbaMemory = (value instanceof GBAMemory) ? (GBAMemory) value : null;
    }

    @Override
    public void reset() {
        super.reset();
        for (int i = 0; i < 16; i++) {
            gprs[i] = 0;
        }
        for (int i = 0; i < 6; i++) {
            for (int j = 0; j < 7; j++) {
                bankedRegisters[i][j] = 0;
            }
            bankedSPSRs[i] = 0;
        }
        privilegeMode = MODE_SUPERVISOR;
        cpsr = MODE_SUPERVISOR | 0x00000080 | 0x00000040;
        spsr = 0;
        executionMode = EXEC_ARM;
        setArmMode();
        shifterOperand = 0;
        shifterCarryOut = 0;
        halted = false;
        interruptPending = 0;
        armWritePC();
    }

    protected int read32(int address) {
        address &= 0xFFFFFFFC;
        if (gbaMemory != null) {
            boardMemoryAccess(address, false);
            return gbaMemory.readInt(address);
        }
        int b0 = readByte(address) & 0xFF;
        int b1 = readByte(address + 1) & 0xFF;
        int b2 = readByte(address + 2) & 0xFF;
        int b3 = readByte(address + 3) & 0xFF;
        return b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
    }

    protected void write32(int address, int value) {
        address &= 0xFFFFFFFC;
        if (gbaMemory != null) {
            boardMemoryAccess(address, true);
            gbaMemory.writeInt(address, value);
            return;
        }
        writeByte(address, value & 0xFF);
        writeByte(address + 1, (value >> 8) & 0xFF);
        writeByte(address + 2, (value >> 16) & 0xFF);
        writeByte(address + 3, (value >> 24) & 0xFF);
    }

    protected int read16(int address) {
        int aligned = address & 0xFFFFFFFE;
        int data;
        if (gbaMemory != null) {
            boardMemoryAccess(aligned, false);
            data = gbaMemory.readShort(aligned);
        } else {
            int b0 = readByte(aligned) & 0xFF;
            int b1 = readByte(aligned + 1) & 0xFF;
            data = b0 | (b1 << 8);
        }
        if ((address & 1) != 0) {
            data = (data << 24) | (data >>> 8);
        }
        return data;
    }

    protected void write16(int address, int value) {
        address &= 0xFFFFFFFE;
        if (gbaMemory != null) {
            boardMemoryAccess(address, true);
            gbaMemory.writeShort(address, value);
            return;
        }
        writeByte(address, value & 0xFF);
        writeByte(address + 1, (value >> 8) & 0xFF);
    }

    protected int read8(int address) {
        return readByte(address) & 0xFF;
    }

    protected void write8(int address, int value) {
        writeByte(address, value & 0xFF);
    }

    protected int read8Signed(int address) {
        return (byte) readByte(address);
    }

    protected int read16Signed(int address) {
        int aligned = address & 0xFFFFFFFE;
        int data;
        if (gbaMemory != null) {
            boardMemoryAccess(aligned, false);
            data = gbaMemory.readShort(aligned);
        } else {
            int b0 = readByte(aligned) & 0xFF;
            int b1 = readByte(aligned + 1) & 0xFF;
            data = b0 | (b1 << 8);
        }
        data <<= 16;
        return data >> (16 + ((address & 1) << 3));
    }

    protected int read32Ror(int address) {
        int rotate = (address & 3) << 3;
        int value = read32(address);
        return ror(value, rotate);
    }

    protected void flushPipeline() {
        if (executionMode == EXEC_ARM) {
            armWritePC();
        } else {
            thumbWritePC();
        }
    }

    protected int armWritePC() {
        pcChanged = true;
        gprs[ARM_PC] &= 0xFFFFFFFC;
        prefetch[0] = read32(gprs[ARM_PC]);
        gprs[ARM_PC] += WORD_SIZE_ARM;
        prefetch[1] = read32(gprs[ARM_PC]);
        gprs[ARM_PC] += WORD_SIZE_ARM;
        return 2;
    }

    protected int thumbWritePC() {
        pcChanged = true;
        gprs[ARM_PC] &= 0xFFFFFFFE;
        prefetch[0] = read16(gprs[ARM_PC]) & 0xFFFF;
        gprs[ARM_PC] += WORD_SIZE_THUMB;
        prefetch[1] = read16(gprs[ARM_PC]) & 0xFFFF;
        gprs[ARM_PC] += WORD_SIZE_THUMB;
        return 2;
    }

    public boolean getCPSRFlag(int bit) {
        return ((cpsr >>> bit) & 1) != 0;
    }

    public void setCPSRFlag(int bit, boolean val) {
        if (val) {
            cpsr |= (1 << bit);
        } else {
            cpsr &= ~(1 << bit);
        }
    }

    public boolean flagN() {
        return getCPSRFlag(CPSR_N);
    }

    public boolean flagZ() {
        return getCPSRFlag(CPSR_Z);
    }

    public boolean flagC() {
        return getCPSRFlag(CPSR_C);
    }

    public boolean flagV() {
        return getCPSRFlag(CPSR_V);
    }

    public boolean flagI() {
        return getCPSRFlag(CPSR_I);
    }

    public boolean flagF() {
        return getCPSRFlag(CPSR_F);
    }

    public boolean flagT() {
        return getCPSRFlag(CPSR_T);
    }

    public int getCPSR() {
        return cpsr;
    }

    public int getSPSR() {
        return spsr;
    }

    protected void readCPSR() {
        int newMode = cpsr & 0x1F;
        if (newMode != privilegeMode) {
            setPrivilegeMode(newMode);
        }
        executionMode = ((cpsr >> CPSR_T) & 1) != 0 ? EXEC_THUMB : EXEC_ARM;
    }

    protected static int selectBank(int mode) {
        switch (mode) {
            case MODE_USER:
            case MODE_SYSTEM:
                return BANK_NONE;
            case MODE_FIQ:
                return BANK_FIQ;
            case MODE_IRQ:
                return BANK_IRQ;
            case MODE_SUPERVISOR:
                return BANK_SVC;
            case MODE_ABORT:
                return BANK_ABT;
            case MODE_UNDEFINED:
                return BANK_UND;
            default:
                return BANK_NONE;
        }
    }

    protected static boolean modeHasSPSR(int mode) {
        return mode != MODE_USER && mode != MODE_SYSTEM;
    }

    protected void setPrivilegeMode(int mode) {
        if (mode == privilegeMode) {
            return;
        }
        int newBank = selectBank(mode);
        int oldBank = selectBank(privilegeMode);
        if (newBank != oldBank) {
            if (mode == MODE_FIQ || privilegeMode == MODE_FIQ) {
                int oldFIQBank = (oldBank == BANK_FIQ) ? BANK_FIQ : BANK_NONE;
                int newFIQBank = (newBank == BANK_FIQ) ? BANK_FIQ : BANK_NONE;
                bankedRegisters[oldFIQBank][2] = gprs[R8];
                bankedRegisters[oldFIQBank][3] = gprs[R9];
                bankedRegisters[oldFIQBank][4] = gprs[R10];
                bankedRegisters[oldFIQBank][5] = gprs[R11];
                bankedRegisters[oldFIQBank][6] = gprs[R12];
                gprs[R8] = bankedRegisters[newFIQBank][2];
                gprs[R9] = bankedRegisters[newFIQBank][3];
                gprs[R10] = bankedRegisters[newFIQBank][4];
                gprs[R11] = bankedRegisters[newFIQBank][5];
                gprs[R12] = bankedRegisters[newFIQBank][6];
            }
            bankedRegisters[oldBank][0] = gprs[ARM_SP];
            bankedRegisters[oldBank][1] = gprs[ARM_LR];
            gprs[ARM_SP] = bankedRegisters[newBank][0];
            gprs[ARM_LR] = bankedRegisters[newBank][1];
            bankedSPSRs[oldBank] = spsr;
            spsr = bankedSPSRs[newBank];
        }
        privilegeMode = mode;
    }

    protected boolean evaluateCondition(int cond) {
        switch (cond & 0xF) {
            case 0x0:
                return flagZ(); // EQ
            case 0x1:
                return !flagZ(); // NE
            case 0x2:
                return flagC(); // CS/HS
            case 0x3:
                return !flagC(); // CC/LO
            case 0x4:
                return flagN(); // MI
            case 0x5:
                return !flagN(); // PL
            case 0x6:
                return flagV(); // VS
            case 0x7:
                return !flagV(); // VC
            case 0x8:
                return flagC() && !flagZ(); // HI
            case 0x9:
                return !flagC() || flagZ(); // LS
            case 0xA:
                return flagN() == flagV(); // GE
            case 0xB:
                return flagN() != flagV(); // LT
            case 0xC:
                return !flagZ() && flagN() == flagV(); // GT
            case 0xD:
                return flagZ() || flagN() != flagV(); // LE
            case 0xE:
                return true; // AL
            default:
                return false; // NV
        }
    }

    public void requestIRQ() {
        setInterrupt(INT_IRQ);
    }

    public void clearIRQRequest() {
        clearInterrupt(INT_IRQ);
    }

    public void requestFIQ() {
        setInterrupt(INT_FIQ);
    }

    public void clearFIQRequest() {
        clearInterrupt(INT_FIQ);
    }

    protected void handleIRQ() {
        if (flagI()) {
            return;
        }

        int oldCPSR = cpsr;
        int lr = (executionMode == EXEC_THUMB) ? gprs[ARM_PC] : (gprs[ARM_PC] - WORD_SIZE_ARM);

        setPrivilegeMode(MODE_IRQ);
        cpsr = (cpsr & ~0x1F) | MODE_IRQ;
        spsr = oldCPSR;

        gprs[ARM_LR] = lr;
        gprs[ARM_PC] = BASE_IRQ;

        setCPSRFlag(CPSR_I, true);
        setCPSRFlag(CPSR_T, false);
        executionMode = EXEC_ARM;
        halted = false;

        tick(armWritePC());
    }

    protected void handleFIQ() {
        if (flagF()) {
            return;
        }

        int oldCPSR = cpsr;
        int lr = (executionMode == EXEC_THUMB) ? gprs[ARM_PC] : (gprs[ARM_PC] - WORD_SIZE_ARM);

        setPrivilegeMode(MODE_FIQ);
        cpsr = (cpsr & ~0x1F) | MODE_FIQ;
        spsr = oldCPSR;

        gprs[ARM_LR] = lr;
        gprs[ARM_PC] = BASE_FIQ;

        setCPSRFlag(CPSR_I, true);
        setCPSRFlag(CPSR_F, true);
        setCPSRFlag(CPSR_T, false);
        executionMode = EXEC_ARM;
        halted = false;

        tick(armWritePC());
    }

    protected void raiseSWI() {
        int oldExec = executionMode;
        int oldCPSR = cpsr;
        int lr = gprs[ARM_PC] - (oldExec == EXEC_THUMB ? WORD_SIZE_THUMB : WORD_SIZE_ARM);

        setPrivilegeMode(MODE_SUPERVISOR);
        cpsr = (cpsr & ~0x1F) | MODE_SUPERVISOR;
        spsr = oldCPSR;

        gprs[ARM_LR] = lr;
        gprs[ARM_PC] = BASE_SWI;

        setCPSRFlag(CPSR_I, true);
        setCPSRFlag(CPSR_T, false);
        executionMode = EXEC_ARM;

        tick(1 + armWritePC());
    }

    protected void raiseUndefined() {
        int oldExec = executionMode;
        int oldCPSR = cpsr;
        int lr = gprs[ARM_PC] - (oldExec == EXEC_THUMB ? WORD_SIZE_THUMB : WORD_SIZE_ARM);

        setPrivilegeMode(MODE_UNDEFINED);
        cpsr = (cpsr & ~0x1F) | MODE_UNDEFINED;
        spsr = oldCPSR;

        gprs[ARM_LR] = lr;
        gprs[ARM_PC] = BASE_UNDEF;

        setCPSRFlag(CPSR_I, true);
        setCPSRFlag(CPSR_T, false);
        executionMode = EXEC_ARM;

        tick(1 + armWritePC());
    }

    protected void setArmMode() {
        setCPSRFlag(CPSR_T, false);
        executionMode = EXEC_ARM;
    }

    protected void setThumbMode() {
        setCPSRFlag(CPSR_T, true);
        executionMode = EXEC_THUMB;
    }

    protected void setMode(int value) {
        if ((value & 1) != 0) {
            setThumbMode();
        } else {
            setArmMode();
        }
    }

    protected void tick(int tCycles) {
        cycles += tCycles;
        if (cycleDevice != null) {
            if (gbaMemory != null && gbaMemory.getGBA() != null) {
                gbaMemory.getGBA().cycle(tCycles);
                return;
            }
            for (int i = 0; i < tCycles; i++) {
                cycleDevice.cycle();
            }
        }
    }

    @Override
    public void step() {
        int pc = getProgramCounter();
        if (checkBreakpoint(pc)) {
            return;
        }
        if ((interruptPending & INT_FIQ) != 0 && !flagF()) {
            handleFIQ();
            return;
        }
        if ((interruptPending & INT_IRQ) != 0 && !flagI()) {
            handleIRQ();
            return;
        }
        if (halted) {
            tick(1);
            return;
        }
        if (executionMode == EXEC_THUMB) {
            thumbStep();
        } else {
            armStep();
        }
    }

    @Override
    public void stepOver() {
        step();
    }

    protected void armStep() {
        pcChanged = false;

        int opcode = prefetch[0];
        prefetch[0] = prefetch[1];

        int executePC = gprs[ARM_PC];
        prefetch[1] = read32(executePC);

        int condition = opcode >>> 28;

        // ARM7TDMI / GBA: cond=1111 ist nicht BLX-immediate, sondern reserved/undefined
        if (condition == 0xF) {
            raiseUndefined();
            return;
        }

        if (condition != 0xE && !evaluateCondition(condition)) {
            gprs[ARM_PC] = executePC + WORD_SIZE_ARM;
            tick(1);
            return;
        }

        executeARM(opcode);

        if (!pcChanged && executionMode == EXEC_ARM && gprs[ARM_PC] == executePC) {
            gprs[ARM_PC] += WORD_SIZE_ARM;
        }
    }

    protected void thumbStep() {
        pcChanged = false;
        int opcode = prefetch[0] & 0xFFFF;
        prefetch[0] = prefetch[1];

        int executePC = gprs[ARM_PC];
        prefetch[1] = read16(executePC) & 0xFFFF;

        executeThumb(opcode);
        if (!pcChanged && executionMode == EXEC_THUMB && gprs[ARM_PC] == executePC) {
            gprs[ARM_PC] += WORD_SIZE_THUMB;
        }
    }

    protected void shiftLSL(int opcode) {
        int rm = opcode & 0xF;
        if ((opcode & 0x10) != 0) {
            int rs = (opcode >> 8) & 0xF;
            ++cycles;
            int shiftVal = gprs[rm];
            if (rm == ARM_PC) {
                shiftVal += 4;
            }
            int shift = gprs[rs] & 0xFF;
            if (shift == 0) {
                shifterOperand = shiftVal;
                shifterCarryOut = flagC() ? 1 : 0;
            } else if (shift < 32) {
                shifterCarryOut = (shiftVal >>> (32 - shift)) & 1;
                shifterOperand = shiftVal << shift;
            } else if (shift == 32) {
                shifterCarryOut = shiftVal & 1;
                shifterOperand = 0;
            } else {
                shifterOperand = 0;
                shifterCarryOut = 0;
            }
        } else {
            int imm = (opcode >> 7) & 0x1F;
            if (imm == 0) {
                shifterOperand = gprs[rm];
                shifterCarryOut = flagC() ? 1 : 0;
            } else {
                shifterCarryOut = (gprs[rm] >>> (32 - imm)) & 1;
                shifterOperand = gprs[rm] << imm;
            }
        }
    }

    protected void shiftLSR(int opcode) {
        int rm = opcode & 0xF;
        if ((opcode & 0x10) != 0) {
            int rs = (opcode >> 8) & 0xF;
            ++cycles;
            int shiftVal = gprs[rm];
            if (rm == ARM_PC) {
                shiftVal += 4;
            }
            int shift = gprs[rs] & 0xFF;
            if (shift == 0) {
                shifterOperand = shiftVal;
                shifterCarryOut = flagC() ? 1 : 0;
            } else if (shift < 32) {
                shifterCarryOut = (shiftVal >>> (shift - 1)) & 1;
                shifterOperand = shiftVal >>> shift;
            } else if (shift == 32) {
                shifterCarryOut = shiftVal >>> 31;
                shifterOperand = 0;
            } else {
                shifterOperand = 0;
                shifterCarryOut = 0;
            }
        } else {
            int imm = (opcode >> 7) & 0x1F;
            if (imm != 0) {
                shifterCarryOut = (gprs[rm] >>> (imm - 1)) & 1;
                shifterOperand = gprs[rm] >>> imm;
            } else {
                shifterCarryOut = gprs[rm] >>> 31;
                shifterOperand = 0;
            }
        }
    }

    protected void shiftASR(int opcode) {
        int rm = opcode & 0xF;
        if ((opcode & 0x10) != 0) {
            int rs = (opcode >> 8) & 0xF;
            ++cycles;
            int shiftVal = gprs[rm];
            if (rm == ARM_PC) {
                shiftVal += 4;
            }
            int shift = gprs[rs] & 0xFF;
            if (shift == 0) {
                shifterOperand = shiftVal;
                shifterCarryOut = flagC() ? 1 : 0;
            } else if (shift < 32) {
                shifterCarryOut = (shiftVal >> (shift - 1)) & 1;
                shifterOperand = shiftVal >> shift;
            } else {
                shifterCarryOut = shiftVal >>> 31;
                shifterOperand = shiftVal >> 31;
            }
        } else {
            int imm = (opcode >> 7) & 0x1F;
            if (imm != 0) {
                shifterCarryOut = (gprs[rm] >> (imm - 1)) & 1;
                shifterOperand = gprs[rm] >> imm;
            } else {
                shifterCarryOut = gprs[rm] >>> 31;
                shifterOperand = gprs[rm] >> 31;
            }
        }
    }

    protected void shiftROR(int opcode) {
        int rm = opcode & 0xF;
        if ((opcode & 0x10) != 0) {
            int rs = (opcode >> 8) & 0xF;
            ++cycles;
            int shiftVal = gprs[rm];
            if (rm == ARM_PC) {
                shiftVal += 4;
            }
            int shift = gprs[rs] & 0xFF;
            int rotate = shift & 0x1F;
            if (shift == 0) {
                shifterOperand = shiftVal;
                shifterCarryOut = flagC() ? 1 : 0;
            } else if (rotate != 0) {
                shifterCarryOut = (shiftVal >>> (rotate - 1)) & 1;
                shifterOperand = ror(shiftVal, rotate);
            } else {
                shifterOperand = shiftVal;
                shifterCarryOut = shiftVal >>> 31;
            }
        } else {
            int imm = (opcode >> 7) & 0x1F;
            if (imm != 0) {
                shifterCarryOut = (gprs[rm] >>> (imm - 1)) & 1;
                shifterOperand = ror(gprs[rm], imm);
            } else {
                shifterCarryOut = gprs[rm] & 1;
                shifterOperand = ((flagC() ? 1 : 0) << 31) | (gprs[rm] >>> 1);
            }
        }
    }

    protected void immediate(int opcode) {
        int rotate = ((opcode >> 8) & 0xF) << 1;
        int imm = opcode & 0xFF;
        if (rotate == 0) {
            shifterOperand = imm;
            shifterCarryOut = flagC() ? 1 : 0;
        } else {
            shifterOperand = ror(imm, rotate);
            shifterCarryOut = shifterOperand >>> 31;
        }
    }

    protected static int ror(int value, int amount) {
        amount &= 31;
        if (amount == 0) {
            return value;
        }
        return (value >>> amount) | (value << (32 - amount));
    }

    protected static boolean carryFrom(int m, int n, int d) {
        return (Integer.toUnsignedLong(m) + Integer.toUnsignedLong(n)) > 0xFFFFFFFFL;
    }

    protected static boolean carryFromWithCarry(int m, int n, int carryIn) {
        return (Integer.toUnsignedLong(m)
                        + Integer.toUnsignedLong(n)
                        + Integer.toUnsignedLong(carryIn))
                > 0xFFFFFFFFL;
    }

    // ARM: Carry bei SUB = NOT Borrow = (m >= n) unsigned
    // borrowFrom gibt true zurÃ¼ck wenn m >= n (kein Borrow = Carry gesetzt)
    protected static boolean borrowFrom(int m, int n, int d) {
        return Integer.compareUnsigned(m, n) >= 0;
    }

    protected static boolean borrowFromCarry(int m, int n, int d, int notCarry) {
        long um = Integer.toUnsignedLong(m);
        long un = Integer.toUnsignedLong(n) + Integer.toUnsignedLong(notCarry);
        return um >= un;
    }

    protected static boolean overflowAdd(int m, int n, int d) {
        return (((m ^ ~n) & (m ^ d)) >>> 31) != 0;
    }

    protected static boolean overflowSub(int m, int n, int d) {
        return (((m ^ n) & (m ^ d)) >>> 31) != 0;
    }

    protected void setAdditionFlags(int m, int n, int d) {
        cpsr &= ~PSR_USER_MASK;
        setCPSRFlag(CPSR_N, (d >>> 31) != 0);
        setCPSRFlag(CPSR_Z, d == 0);
        setCPSRFlag(CPSR_C, carryFrom(m, n, d));
        setCPSRFlag(CPSR_V, overflowAdd(m, n, d));
    }

    protected void setAdditionCarryFlags(int m, int n, int d, int carryIn) {
        cpsr &= ~PSR_USER_MASK;
        setCPSRFlag(CPSR_N, (d >>> 31) != 0);
        setCPSRFlag(CPSR_Z, d == 0);
        setCPSRFlag(CPSR_C, carryFromWithCarry(m, n, carryIn));
        setCPSRFlag(CPSR_V, overflowAdd(m, n, d));
    }

    protected void setSubtractionFlags(int m, int n, int d) {
        cpsr &= ~PSR_USER_MASK;
        setCPSRFlag(CPSR_N, (d >>> 31) != 0);
        setCPSRFlag(CPSR_Z, d == 0);
        setCPSRFlag(CPSR_C, borrowFrom(m, n, d));
        setCPSRFlag(CPSR_V, overflowSub(m, n, d));
    }

    protected void setSubtractionCarryFlags(int m, int n, int d, int notCarry) {
        cpsr &= ~PSR_USER_MASK;
        setCPSRFlag(CPSR_N, (d >>> 31) != 0);
        setCPSRFlag(CPSR_Z, d == 0);
        setCPSRFlag(CPSR_C, borrowFromCarry(m, n, d, notCarry));
        setCPSRFlag(CPSR_V, overflowSub(m, n, d));
    }

    protected void setNeutralFlags(int d) {
        //        cpsr&=~PSR_USER_MASK;
        cpsr &= ~0xE0000000;
        setCPSRFlag(CPSR_N, (d >>> 31) != 0);
        setCPSRFlag(CPSR_Z, d == 0);
        setCPSRFlag(CPSR_C, shifterCarryOut != 0);
    }

    protected void executeARM(int opcode) {
        int currentCycles = 1;
        int bits27_20 = (opcode >>> 20) & 0xFF;
        int bits7_4 = (opcode >>> 4) & 0xF;
        int rd = (opcode >>> 12) & 0xF;
        int rn = (opcode >>> 16) & 0xF;

        // B / BL
        if ((opcode & 0x0E000000) == 0x0A000000) {
            int offset = (opcode << 8) >> 6;
            if ((opcode & 0x01000000) != 0) {
                gprs[ARM_LR] = gprs[ARM_PC] - WORD_SIZE_ARM;
            }
            gprs[ARM_PC] += offset;
            currentCycles += armWritePC();
            tick(currentCycles);
            return;
        }

        // BX register
        if ((opcode & 0x0FFFFFF0) == 0x012FFF10) {
            int rm = opcode & 0xF;
            setMode(gprs[rm]);
            gprs[ARM_PC] = alignBranchAddress(gprs[rm]);
            if (executionMode == EXEC_THUMB) {
                currentCycles += thumbWritePC();
            } else {
                currentCycles += armWritePC();
            }
            tick(currentCycles);
            return;
        }

        // MRS
        if ((opcode & 0x0FBF0FFF) == 0x010F0000) {
            gprs[rd] = ((opcode & 0x00400000) != 0) ? spsr : cpsr;
            tick(currentCycles);
            return;
        }

        // MSR register
        if ((opcode & 0x0FB0FFF0) == 0x0120F000) {
            msrWrite(opcode, gprs[opcode & 0xF], (opcode & 0x00400000) != 0);
            tick(currentCycles);
            return;
        }

        // MSR immediate
        if ((opcode & 0x0FB0F000) == 0x0320F000) {
            int rotate = ((opcode >> 8) & 0xF) << 1;
            int operand = ror(opcode & 0xFF, rotate);
            msrWrite(opcode, operand, (opcode & 0x00400000) != 0);
            tick(currentCycles);
            return;
        }

        // SWP / SWPB
        if ((opcode & 0x0FB00FF0) == 0x01000090) {
            int rm = opcode & 0xF;
            boolean bb = (opcode & 0x00400000) != 0;
            if (bb) {
                int tmp = read8(gprs[rn]);
                write8(gprs[rn], gprs[rm] & 0xFF);
                gprs[rd] = tmp;
            } else {
                int tmp = read32Ror(gprs[rn]);
                write32(gprs[rn], gprs[rm]);
                gprs[rd] = tmp;
            }
            currentCycles += 2;
            tick(currentCycles);
            return;
        }

        // Multiply / Long-Multiply
        if ((bits7_4 & 0xF) == 0x9 && (bits27_20 & 0xE0) == 0x00) {
            executeMultiply(opcode, bits27_20, currentCycles);
            return;
        }

        // Load/Store Halfword / Signed
        if (isLoadStoreHalfMisc(opcode, bits27_20, bits7_4)) {
            executeLoadStoreHalf(opcode, currentCycles);
            return;
        }

        // SWI
        if ((bits27_20 & 0xF0) == 0xF0) {
            raiseSWI();
            return;
        }

        // Coprocessor: ARM7TDMI hat keine Coprocessor-Unit => Undefined
        if ((bits27_20 & 0xE0) == 0xC0) {
            raiseUndefined();
            return;
        }

        // Data Processing (ALU)
        if ((bits27_20 & 0xC0) == 0x00) {
            int aluOp = (bits27_20 >> 1) & 0xF;
            boolean setF = (bits27_20 & 1) != 0;

            if ((opcode & 0x02000000) != 0) {
                immediate(opcode);
            } else {
                switch ((opcode >> 5) & 3) {
                    case 0:
                        shiftLSL(opcode);
                        break;
                    case 1:
                        shiftLSR(opcode);
                        break;
                    case 2:
                        shiftASR(opcode);
                        break;
                    case 3:
                        shiftROR(opcode);
                        break;
                }
            }

            int n = gprs[rn];
            if (rn == ARM_PC && (opcode & 0x02000010) == 0x00000010) {
                n += WORD_SIZE_ARM;
            }

            executeALU(aluOp, setF, rd, n, currentCycles);
            return;
        }

        // Load/Store Byte/Word
        if ((bits27_20 & 0xC0) == 0x40) {
            executeLoadStore(opcode, currentCycles);
            return;
        }

        // Block Transfer
        if ((bits27_20 & 0xE0) == 0x80) {
            executeBlockTransfer(opcode, currentCycles);
            return;
        }

        raiseUndefined();
    }

    private boolean isLoadStoreHalfMisc(int opcode, int bits27_20, int bits7_4) {
        if ((bits27_20 & 0xE0) != 0x00) {
            return false;
        }
        if ((bits7_4 & 0x9) != 0x9) {
            return false;
        }
        int sh = (bits7_4 >> 1) & 3;
        return sh != 0;
    }

    protected void executeMultiply(int opcode, int bits27_20, int currentCycles) {
        int mulOp = (bits27_20 >> 1) & 0xF;
        boolean setFlags = (bits27_20 & 1) != 0;

        int rm = opcode & 0xF;
        int rs = (opcode >> 8) & 0xF;

        int opRm = gprs[rm];
        int opRs = gprs[rs];

        switch (mulOp & 0xF) {
            case 0:
                { // MUL
                    int rdMul = (opcode >> 16) & 0xF;
                    int result = opRm * opRs;
                    if (rdMul != ARM_PC) {
                        gprs[rdMul] = result;
                    }
                    if (setFlags) {
                        setCPSRFlag(CPSR_N, (result >>> 31) != 0);
                        setCPSRFlag(CPSR_Z, result == 0);
                    }
                    break;
                }

            case 1:
                { // MLA
                    int rdMul = (opcode >> 16) & 0xF;
                    int rnMul = (opcode >> 12) & 0xF;
                    int opRn = gprs[rnMul];
                    int result = opRm * opRs + opRn;
                    if (rdMul != ARM_PC) {
                        gprs[rdMul] = result;
                    }
                    if (setFlags) {
                        setCPSRFlag(CPSR_N, (result >>> 31) != 0);
                        setCPSRFlag(CPSR_Z, result == 0);
                    }
                    currentCycles += 1;
                    break;
                }

            case 4:
                { // UMULL
                    int rdLo = (opcode >> 12) & 0xF;
                    int rdHi = (opcode >> 16) & 0xF;
                    long result = Integer.toUnsignedLong(opRm) * Integer.toUnsignedLong(opRs);
                    int lo = (int) result;
                    int hi = (int) (result >>> 32);

                    if (rdLo != ARM_PC) {
                        gprs[rdLo] = lo;
                    }
                    if (rdHi != ARM_PC) {
                        gprs[rdHi] = hi;
                    }
                    if (setFlags) {
                        setCPSRFlag(CPSR_N, (hi >>> 31) != 0);
                        setCPSRFlag(CPSR_Z, (hi | lo) == 0);
                    }
                    break;
                }

            case 5:
                { // UMLAL
                    int rdLo = (opcode >> 12) & 0xF;
                    int rdHi = (opcode >> 16) & 0xF;
                    long accum = ((long) gprs[rdHi] << 32) | Integer.toUnsignedLong(gprs[rdLo]);
                    long result =
                            Integer.toUnsignedLong(opRm) * Integer.toUnsignedLong(opRs) + accum;
                    int lo = (int) result;
                    int hi = (int) (result >>> 32);

                    if (rdLo != ARM_PC) {
                        gprs[rdLo] = lo;
                    }
                    if (rdHi != ARM_PC) {
                        gprs[rdHi] = hi;
                    }
                    if (setFlags) {
                        setCPSRFlag(CPSR_N, (hi >>> 31) != 0);
                        setCPSRFlag(CPSR_Z, (hi | lo) == 0);
                    }
                    currentCycles += 1;
                    break;
                }

            case 6:
                { // SMULL
                    int rdLo = (opcode >> 12) & 0xF;
                    int rdHi = (opcode >> 16) & 0xF;
                    long result = (long) opRm * (long) opRs;
                    int lo = (int) result;
                    int hi = (int) (result >> 32);

                    if (rdLo != ARM_PC) {
                        gprs[rdLo] = lo;
                    }
                    if (rdHi != ARM_PC) {
                        gprs[rdHi] = hi;
                    }
                    if (setFlags) {
                        setCPSRFlag(CPSR_N, (hi >>> 31) != 0);
                        setCPSRFlag(CPSR_Z, (hi | lo) == 0);
                    }
                    break;
                }

            case 7:
                { // SMLAL
                    int rdLo = (opcode >> 12) & 0xF;
                    int rdHi = (opcode >> 16) & 0xF;
                    long accum = ((long) gprs[rdHi] << 32) | Integer.toUnsignedLong(gprs[rdLo]);
                    long result = (long) opRm * (long) opRs + accum;
                    int lo = (int) result;
                    int hi = (int) (result >> 32);

                    if (rdLo != ARM_PC) {
                        gprs[rdLo] = lo;
                    }
                    if (rdHi != ARM_PC) {
                        gprs[rdHi] = hi;
                    }
                    if (setFlags) {
                        setCPSRFlag(CPSR_N, (hi >>> 31) != 0);
                        setCPSRFlag(CPSR_Z, (hi | lo) == 0);
                    }
                    currentCycles += 1;
                    break;
                }

            default:
                raiseUndefined();
                return;
        }

        currentCycles += 1;
        tick(currentCycles);
    }

    protected void executeALU(int aluOp, boolean setFlags, int rd, int n, int baseCycles) {
        int d;
        switch (aluOp) {
            case 0x0:
                d = n & shifterOperand;
                gprs[rd] = d;
                if (setFlags) {
                    if (rd == ARM_PC && modeHasSPSR(privilegeMode)) {
                        cpsr = spsr;
                        readCPSR();
                    } else {
                        setNeutralFlags(d);
                    }
                }
                break;
            case 0x1:
                d = n ^ shifterOperand;
                gprs[rd] = d;
                if (setFlags) {
                    if (rd == ARM_PC && modeHasSPSR(privilegeMode)) {
                        cpsr = spsr;
                        readCPSR();
                    } else {
                        setNeutralFlags(d);
                    }
                }
                break;
            case 0x2:
                d = n - shifterOperand;
                gprs[rd] = d;
                if (setFlags) {
                    if (rd == ARM_PC && modeHasSPSR(privilegeMode)) {
                        cpsr = spsr;
                        readCPSR();
                    } else {
                        setSubtractionFlags(n, shifterOperand, d);
                    }
                }
                break;
            case 0x3:
                d = shifterOperand - n;
                gprs[rd] = d;
                if (setFlags) {
                    if (rd == ARM_PC && modeHasSPSR(privilegeMode)) {
                        cpsr = spsr;
                        readCPSR();
                    } else {
                        setSubtractionFlags(shifterOperand, n, d);
                    }
                }
                break;
            case 0x4:
                d = n + shifterOperand;
                gprs[rd] = d;
                if (setFlags) {
                    if (rd == ARM_PC && modeHasSPSR(privilegeMode)) {
                        cpsr = spsr;
                        readCPSR();
                    } else {
                        setAdditionFlags(n, shifterOperand, d);
                    }
                }
                break;
            case 0x5:
                {
                    int c = flagC() ? 1 : 0;
                    d = n + shifterOperand + c;
                    gprs[rd] = d;
                    if (setFlags) {
                        if (rd == ARM_PC && modeHasSPSR(privilegeMode)) {
                            cpsr = spsr;
                            readCPSR();
                        } else {
                            setAdditionCarryFlags(n, shifterOperand, d, c);
                        }
                    }
                    break;
                }
            case 0x6:
                {
                    int notC = flagC() ? 0 : 1;
                    d = n - shifterOperand - notC;
                    gprs[rd] = d;
                    if (setFlags) {
                        if (rd == ARM_PC && modeHasSPSR(privilegeMode)) {
                            cpsr = spsr;
                            readCPSR();
                        } else {
                            setSubtractionCarryFlags(n, shifterOperand, d, notC);
                        }
                    }
                    break;
                }
            case 0x7:
                {
                    int notC = flagC() ? 0 : 1;
                    d = shifterOperand - n - notC;
                    gprs[rd] = d;
                    if (setFlags) {
                        if (rd == ARM_PC && modeHasSPSR(privilegeMode)) {
                            cpsr = spsr;
                            readCPSR();
                        } else {
                            setSubtractionCarryFlags(shifterOperand, n, d, notC);
                        }
                    }
                    break;
                }
            case 0x8:
                d = n & shifterOperand;
                setNeutralFlags(d);
                break;
            case 0x9:
                d = n ^ shifterOperand;
                setNeutralFlags(d);
                break;
            case 0xA:
                d = n - shifterOperand;
                setSubtractionFlags(n, shifterOperand, d);
                break;
            case 0xB:
                d = n + shifterOperand;
                setAdditionFlags(n, shifterOperand, d);
                break;
            case 0xC:
                d = n | shifterOperand;
                gprs[rd] = d;
                if (setFlags) {
                    if (rd == ARM_PC && modeHasSPSR(privilegeMode)) {
                        cpsr = spsr;
                        readCPSR();
                    } else {
                        setNeutralFlags(d);
                    }
                }
                break;
            case 0xD:
                d = shifterOperand;
                gprs[rd] = d;
                if (setFlags) {
                    if (rd == ARM_PC && modeHasSPSR(privilegeMode)) {
                        cpsr = spsr;
                        readCPSR();
                    } else {
                        setNeutralFlags(d);
                    }
                }
                break;
            case 0xE:
                d = n & ~shifterOperand;
                gprs[rd] = d;
                if (setFlags) {
                    if (rd == ARM_PC && modeHasSPSR(privilegeMode)) {
                        cpsr = spsr;
                        readCPSR();
                    } else {
                        setNeutralFlags(d);
                    }
                }
                break;
            case 0xF:
                d = ~shifterOperand;
                gprs[rd] = d;
                if (setFlags) {
                    if (rd == ARM_PC && modeHasSPSR(privilegeMode)) {
                        cpsr = spsr;
                        readCPSR();
                    } else {
                        setNeutralFlags(d);
                    }
                }
                break;
            default:
                d = 0;
                break;
        }
        if (rd == ARM_PC) {
            switch (aluOp) {
                case 0x8:
                case 0x9:
                case 0xA:
                case 0xB:
                    break;
                default:
                    if (executionMode == EXEC_ARM) {
                        baseCycles += armWritePC();
                    } else {
                        baseCycles += thumbWritePC();
                    }
                    break;
            }
        }
        tick(baseCycles);
    }

    protected void msrWrite(int opcode, int operand, boolean toSPSR) {
        int mask = 0;
        if ((opcode & (1 << 16)) != 0) {
            mask |= 0x000000FF;
        }
        if ((opcode & (1 << 17)) != 0) {
            mask |= 0x0000FF00;
        }
        if ((opcode & (1 << 18)) != 0) {
            mask |= 0x00FF0000;
        }
        if ((opcode & (1 << 19)) != 0) {
            mask |= 0xFF000000;
        }

        if (toSPSR) {
            if (modeHasSPSR(privilegeMode)) {
                spsr = (spsr & ~mask) | (operand & mask);
            }
            return;
        }

        if (privilegeMode == MODE_USER) {
            mask &= PSR_USER_MASK;
        }

        int oldExec = executionMode;
        int nextInstructionAddress =
                (oldExec == EXEC_ARM)
                        ? (gprs[ARM_PC] - WORD_SIZE_ARM)
                        : (gprs[ARM_PC] - WORD_SIZE_THUMB);

        int newCpsr = (cpsr & ~mask) | (operand & mask);

        cpsr = newCpsr;
        readCPSR();

        if (executionMode != oldExec) {
            gprs[ARM_PC] = nextInstructionAddress;
            flushPipeline();
        }
    }

    protected void executeLoadStore(int opcode, int currentCycles) {
        int rd = (opcode >> 12) & 0xF;
        int rn = (opcode >> 16) & 0xF;
        boolean isLoad = (opcode & (1 << 20)) != 0;
        boolean isByte = (opcode & (1 << 22)) != 0;
        boolean isUp = (opcode & (1 << 23)) != 0;
        boolean isPre = (opcode & (1 << 24)) != 0;
        boolean wb = (opcode & (1 << 21)) != 0;

        // Wert für Store vor jeder Änderung an Rn lesen
        int storeVal = rd == ARM_PC ? gprs[ARM_PC] + WORD_SIZE_ARM : gprs[rd];

        int offset;
        if ((opcode & (1 << 25)) == 0) {
            offset = opcode & 0xFFF;
        } else {
            int rm = opcode & 0xF;
            int shiftImm = (opcode >> 7) & 0x1F;
            int shiftType = (opcode >> 5) & 3;
            offset = applyShiftImmediate(gprs[rm], shiftType, shiftImm);
        }

        int base = gprs[rn];
        int addr = isUp ? base + offset : base - offset;
        int effectiveAddr = isPre ? addr : base;

        if (isLoad) {
            int val;
            if (isByte) {
                val = read8(effectiveAddr);
            } else {
                val = read32Ror(effectiveAddr);
            }

            // Writeback (pre-indexed mit W-bit, oder post-indexed)
            if (isPre && wb) {
                gprs[rn] = addr;
            } else if (!isPre) {
                // Post-indexed: immer writeback (W-bit hat andere Bedeutung: T-bit)
                gprs[rn] = addr;
            }

            // Geladener Wert in Rd schreiben (überschreibt Rn-Writeback wenn Rd==Rn)
            gprs[rd] = val;

            if (rd == ARM_PC) {
                currentCycles += armWritePC();
            }
            currentCycles += 1;
        } else {
            // Store
            if (isByte) {
                write8(effectiveAddr, storeVal & 0xFF);
            } else {
                write32(effectiveAddr, storeVal);
            }

            // Writeback
            if (isPre && wb) {
                gprs[rn] = addr;
            } else if (!isPre) {
                gprs[rn] = addr;
            }
            currentCycles += 1;
        }
        tick(currentCycles);
    }

    protected int applyShiftImmediate(int value, int type, int imm) {
        switch (type) {
            case 0:
                return imm == 0 ? value : value << imm;
            case 1:
                return imm == 0 ? 0 : value >>> imm;
            case 2:
                return imm == 0 ? (value >> 31) : (value >> imm);
            case 3:
                if (imm == 0) {
                    return ((flagC() ? 1 : 0) << 31) | (value >>> 1);
                }
                return ror(value, imm);
            default:
                return value;
        }
    }

    protected void executeLoadStoreHalf(int opcode, int currentCycles) {
        int rd = (opcode >> 12) & 0xF;
        int rn = (opcode >> 16) & 0xF;
        boolean isLoad = (opcode & (1 << 20)) != 0;
        boolean isUp = (opcode & (1 << 23)) != 0;
        boolean isPre = (opcode & (1 << 24)) != 0;
        boolean wb = (opcode & (1 << 21)) != 0;
        int sh = (opcode >> 5) & 3;

        int storeVal = rd == ARM_PC ? gprs[ARM_PC] + WORD_SIZE_ARM : gprs[rd];

        int offset;
        if ((opcode & (1 << 22)) != 0) {
            offset = ((opcode >> 4) & 0xF0) | (opcode & 0xF);
        } else {
            offset = gprs[opcode & 0xF];
        }

        int base = gprs[rn];
        int addr = isUp ? base + offset : base - offset;
        int effectiveAddr = isPre ? addr : base;

        int loadValue = 0;
        boolean loaded = false;

        switch (sh) {
            case 1: // LDRH / STRH
                if (isLoad) {
                    loadValue = read16(effectiveAddr);
                    loaded = true;
                    currentCycles += 1;
                } else {
                    write16(effectiveAddr, storeVal & 0xFFFF);
                    currentCycles += 1;
                }
                break;
            case 2: // LDRSB
                if (isLoad) {
                    loadValue = read8Signed(effectiveAddr);
                    loaded = true;
                    currentCycles += 1;
                }
                break;
            case 3: // LDRSH
                if (isLoad) {
                    if ((effectiveAddr & 1) != 0) {
                        loadValue = read8Signed(effectiveAddr);
                    } else {
                        loadValue = read16Signed(effectiveAddr);
                    }
                    loaded = true;
                    currentCycles += 1;
                }
                break;
        }

        // Writeback
        if (isPre && wb) {
            gprs[rn] = addr;
        } else if (!isPre) {
            gprs[rn] = addr;
        }

        // Bei Load: geladenen Wert schreiben (nach Writeback, damit Rd==Rn korrekt ist)
        if (isLoad && loaded) {
            gprs[rd] = loadValue;
            if (rd == ARM_PC) {
                currentCycles += armWritePC();
            }
        }

        tick(currentCycles);
    }

    protected void executeBlockTransfer(int opcode, int currentCycles) {
        int rn = (opcode >> 16) & 0xF;
        int regList = opcode & 0xFFFF;
        boolean isLoad = (opcode & (1 << 20)) != 0;
        boolean isUp = (opcode & (1 << 23)) != 0;
        boolean isPre = (opcode & (1 << 24)) != 0;
        boolean wb = (opcode & (1 << 21)) != 0;
        boolean sBit = (opcode & (1 << 22)) != 0;
        int base = gprs[rn];
        int count = Integer.bitCount(regList);

        // Leere Registerliste: Spezialverhalten ARM7TDMI
        if (count == 0) {
            if (isLoad) {
                gprs[ARM_PC] = read32(base);
                currentCycles += armWritePC();
            } else {
                write32(base, gprs[ARM_PC] + WORD_SIZE_ARM);
            }
            if (wb) {
                gprs[rn] = isUp ? base + 0x40 : base - 0x40;
            }
            currentCycles += 1;
            tick(currentCycles);
            return;
        }

        // Startadresse berechnen
        int address;
        if (isUp) {
            address = isPre ? base + 4 : base;
        } else {
            address = isPre ? base - count * 4 : base - count * 4 + 4;
        }

        int finalBase = isUp ? base + count * 4 : base - count * 4;

        // S-Bit: User-Mode-Register bei STM oder LDM ohne PC
        boolean switchToUser = false;
        int savedMode = privilegeMode;
        if (sBit) {
            if (!isLoad || (regList & (1 << ARM_PC)) == 0) {
                switchToUser = true;
                setPrivilegeMode(MODE_USER);
            }
        }

        // Ob Rn in der Registerliste enthalten ist
        boolean rnInList = (regList & (1 << rn)) != 0;

        if (isLoad) {
            // === LDM ===
            for (int i = 0; i <= 15; i++) {
                if ((regList & (1 << i)) != 0) {
                    gprs[i] = read32(address);
                    address += 4;
                    currentCycles += 1;
                }
            }

            // Writeback: nur wenn Rn NICHT in der Registerliste
            if (wb && !rnInList) {
                gprs[rn] = finalBase;
            }

            // S-Bit + PC in Liste: CPSR = SPSR
            if (sBit && (regList & (1 << ARM_PC)) != 0) {
                if (modeHasSPSR(privilegeMode)) {
                    cpsr = spsr;
                    readCPSR();
                }
            }

            // PC geladen -> Pipeline flushen
            if ((regList & (1 << ARM_PC)) != 0) {
                if (executionMode == EXEC_THUMB) {
                    currentCycles += thumbWritePC();
                } else {
                    currentCycles += armWritePC();
                }
            }
        } else {
            // === STM ===
            // ARM7TDMI: Wenn Rn in der Liste ist und Rn das ERSTE Register ist,
            // wird der ALTE Basiswert geschrieben. Wenn Rn NICHT das erste Register ist,
            // wird der NEUE (writeback) Basiswert geschrieben.
            boolean rnIsFirst = false;
            if (rnInList) {
                for (int i = 0; i < rn; i++) {
                    if ((regList & (1 << i)) != 0) {
                        rnIsFirst = false;
                        break;
                    }
                }
                // Wenn kein Register vor rn in der Liste ist, ist rn das erste
                boolean foundBefore = false;
                for (int i = 0; i < rn; i++) {
                    if ((regList & (1 << i)) != 0) {
                        foundBefore = true;
                        break;
                    }
                }
                rnIsFirst = !foundBefore;
            }

            boolean writebackDone = false;
            for (int i = 0; i <= 15; i++) {
                if ((regList & (1 << i)) != 0) {
                    int val;
                    if (i == ARM_PC) {
                        val = gprs[ARM_PC] + WORD_SIZE_ARM;
                    } else if (i == rn && !rnIsFirst && wb) {
                        // Rn ist nicht erstes Register: neuen Wert schreiben
                        val = finalBase;
                    } else {
                        val = gprs[i];
                    }
                    write32(address, val);
                    address += 4;
                    currentCycles += 1;

                    // Writeback nach dem ersten Store durchführen
                    if (!writebackDone && wb) {
                        gprs[rn] = finalBase;
                        writebackDone = true;
                    }
                }
            }

            // Falls wb und noch nicht geschrieben (sollte nicht passieren bei count>0)
            if (wb && !writebackDone) {
                gprs[rn] = finalBase;
            }
        }

        if (switchToUser) {
            setPrivilegeMode(savedMode);
        }

        currentCycles += 1;
        tick(currentCycles);
    }

    protected void executeThumb(int opcode) {
        int currentCycles = 1;
        int thumbGroup = (opcode >> 12) & 0xF;
        switch (thumbGroup) {
            case 0:
            case 1:
                executeThumbShiftAddSub(opcode, currentCycles);
                return;
            case 2:
            case 3:
                executeThumbDataImmediate(opcode, currentCycles);
                return;
            case 4:
                if ((opcode & 0x0800) == 0) {
                    if ((opcode & 0x0400) == 0) {
                        executeThumbALU(opcode, currentCycles);
                    } else {
                        executeThumbHiRegBX(opcode, currentCycles);
                    }
                } else {
                    executeThumbPCRelLoad(opcode, currentCycles);
                }
                return;
            case 5:
                if ((opcode & 0x0200) == 0) {
                    executeThumbLoadStoreReg(opcode, currentCycles);
                } else {
                    executeThumbLoadStoreSigned(opcode, currentCycles);
                }
                return;
            case 6:
            case 7:
                executeThumbLoadStoreImm(opcode, currentCycles);
                return;
            case 8:
                executeThumbLoadStoreHalfImm(opcode, currentCycles);
                return;
            case 9:
                executeThumbSPRelLoadStore(opcode, currentCycles);
                return;
            case 0xA:
                executeThumbLoadAddress(opcode, currentCycles);
                return;
            case 0xB:
                executeThumbMisc(opcode, currentCycles);
                return;
            case 0xC:
                executeThumbMultiple(opcode, currentCycles);
                return;
            case 0xD:
                executeThumbCondBranch(opcode, currentCycles);
                return;
            case 0xE:
                executeThumbBranch(opcode, currentCycles);
                return;
            case 0xF:
                executeThumbLongBranch(opcode, currentCycles);
                return;
        }
    }

    protected void executeThumbShiftAddSub(int opcode, int currentCycles) {
        int op = (opcode >> 11) & 0x3;
        int rd = opcode & 7;
        int rs = (opcode >> 3) & 7;
        int imm = (opcode >> 6) & 0x1F;
        switch (op) {
            case 0:
                if (imm == 0) {
                    gprs[rd] = gprs[rs];
                } else {
                    setCPSRFlag(CPSR_C, ((gprs[rs] >>> (32 - imm)) & 1) != 0);
                    gprs[rd] = gprs[rs] << imm;
                }
                setCPSRFlag(CPSR_N, (gprs[rd] >>> 31) != 0);
                setCPSRFlag(CPSR_Z, gprs[rd] == 0);
                break;
            case 1:
                if (imm == 0) {
                    setCPSRFlag(CPSR_C, (gprs[rs] >>> 31) != 0);
                    gprs[rd] = 0;
                } else {
                    setCPSRFlag(CPSR_C, ((gprs[rs] >>> (imm - 1)) & 1) != 0);
                    gprs[rd] = gprs[rs] >>> imm;
                }
                setCPSRFlag(CPSR_N, (gprs[rd] >>> 31) != 0);
                setCPSRFlag(CPSR_Z, gprs[rd] == 0);
                break;
            case 2:
                if (imm == 0) {
                    setCPSRFlag(CPSR_C, (gprs[rs] >>> 31) != 0);
                    gprs[rd] = gprs[rs] >> 31;
                } else {
                    setCPSRFlag(CPSR_C, ((gprs[rs] >> (imm - 1)) & 1) != 0);
                    gprs[rd] = gprs[rs] >> imm;
                }
                setCPSRFlag(CPSR_N, (gprs[rd] >>> 31) != 0);
                setCPSRFlag(CPSR_Z, gprs[rd] == 0);
                break;
            case 3:
                {
                    int subOp = (opcode >> 9) & 3;
                    int rnOrImm = (opcode >> 6) & 7;
                    rs = (opcode >> 3) & 7;
                    rd = opcode & 7;
                    switch (subOp) {
                        case 0:
                            {
                                int m = gprs[rs], n2 = gprs[rnOrImm];
                                gprs[rd] = m + n2;
                                setAdditionFlags(m, n2, gprs[rd]);
                                break;
                            }
                        case 1:
                            {
                                int m = gprs[rs], n2 = gprs[rnOrImm];
                                gprs[rd] = m - n2;
                                setSubtractionFlags(m, n2, gprs[rd]);
                                break;
                            }
                        case 2:
                            {
                                int m = gprs[rs];
                                gprs[rd] = m + rnOrImm;
                                setAdditionFlags(m, rnOrImm, gprs[rd]);
                                break;
                            }
                        case 3:
                            {
                                int m = gprs[rs];
                                gprs[rd] = m - rnOrImm;
                                setSubtractionFlags(m, rnOrImm, gprs[rd]);
                                break;
                            }
                    }
                    break;
                }
        }
        tick(currentCycles);
    }

    protected void executeThumbDataImmediate(int opcode, int currentCycles) {
        int op = (opcode >> 11) & 3;
        int rd = (opcode >> 8) & 7;
        int imm = opcode & 0xFF;
        switch (op) {
            case 0:
                gprs[rd] = imm;
                setCPSRFlag(CPSR_N, false);
                setCPSRFlag(CPSR_Z, gprs[rd] == 0);
                break;
            case 1:
                {
                    int aluOut = gprs[rd] - imm;
                    setSubtractionFlags(gprs[rd], imm, aluOut);
                    break;
                }
            case 2:
                {
                    int m = gprs[rd];
                    gprs[rd] = m + imm;
                    setAdditionFlags(m, imm, gprs[rd]);
                    break;
                }
            case 3:
                {
                    int m = gprs[rd];
                    gprs[rd] = m - imm;
                    setSubtractionFlags(m, imm, gprs[rd]);
                    break;
                }
        }
        tick(currentCycles);
    }

    protected void executeThumbALU(int opcode, int currentCycles) {
        int op = (opcode >> 6) & 0xF;
        int rs = (opcode >> 3) & 7;
        int rd = opcode & 7;
        int op1 = gprs[rd];
        int op2 = gprs[rs];

        switch (op) {
            case 0x0: // AND
                gprs[rd] = op1 & op2;
                setCPSRFlag(CPSR_N, (gprs[rd] >>> 31) != 0);
                setCPSRFlag(CPSR_Z, gprs[rd] == 0);
                break;
            case 0x1: // EOR
                gprs[rd] = op1 ^ op2;
                setCPSRFlag(CPSR_N, (gprs[rd] >>> 31) != 0);
                setCPSRFlag(CPSR_Z, gprs[rd] == 0);
                break;
            case 0x2:
                { // LSL
                    int shift = op2 & 0xFF;
                    if (shift > 0) {
                        if (shift < 32) {
                            setCPSRFlag(CPSR_C, ((op1 >>> (32 - shift)) & 1) != 0);
                            op1 <<= shift;
                        } else if (shift == 32) {
                            setCPSRFlag(CPSR_C, (op1 & 1) != 0);
                            op1 = 0;
                        } else {
                            setCPSRFlag(CPSR_C, false);
                            op1 = 0;
                        }
                    }
                    gprs[rd] = op1;
                    setCPSRFlag(CPSR_N, (gprs[rd] >>> 31) != 0);
                    setCPSRFlag(CPSR_Z, gprs[rd] == 0);
                    currentCycles++;
                    break;
                }
            case 0x3:
                { // LSR
                    int shift = op2 & 0xFF;
                    if (shift > 0) {
                        if (shift < 32) {
                            setCPSRFlag(CPSR_C, ((op1 >>> (shift - 1)) & 1) != 0);
                            op1 = op1 >>> shift;
                        } else if (shift == 32) {
                            setCPSRFlag(CPSR_C, (op1 >>> 31) != 0);
                            op1 = 0;
                        } else {
                            setCPSRFlag(CPSR_C, false);
                            op1 = 0;
                        }
                    }
                    gprs[rd] = op1;
                    setCPSRFlag(CPSR_N, (gprs[rd] >>> 31) != 0);
                    setCPSRFlag(CPSR_Z, gprs[rd] == 0);
                    currentCycles++;
                    break;
                }
            case 0x4:
                { // ASR
                    int shift = op2 & 0xFF;
                    if (shift > 0) {
                        if (shift < 32) {
                            setCPSRFlag(CPSR_C, ((op1 >> (shift - 1)) & 1) != 0);
                            op1 >>= shift;
                        } else {
                            setCPSRFlag(CPSR_C, (op1 >>> 31) != 0);
                            op1 >>= 31;
                        }
                    }
                    gprs[rd] = op1;
                    setCPSRFlag(CPSR_N, (gprs[rd] >>> 31) != 0);
                    setCPSRFlag(CPSR_Z, gprs[rd] == 0);
                    currentCycles++;
                    break;
                }
            case 0x5:
                { // ADC
                    int c = flagC() ? 1 : 0;
                    int res = op1 + op2 + c;
                    gprs[rd] = res;
                    setCPSRFlag(CPSR_N, (res >>> 31) != 0);
                    setCPSRFlag(CPSR_Z, res == 0);
                    setCPSRFlag(CPSR_C, carryFromWithCarry(op1, op2, c));
                    setCPSRFlag(CPSR_V, overflowAdd(op1, op2, res));
                    break;
                }
            case 0x6:
                { // SBC
                    int notC = flagC() ? 0 : 1;
                    int res = op1 - op2 - notC;
                    gprs[rd] = res;
                    setCPSRFlag(CPSR_N, (res >>> 31) != 0);
                    setCPSRFlag(CPSR_Z, res == 0);
                    setCPSRFlag(CPSR_C, borrowFromCarry(op1, op2, res, notC));
                    setCPSRFlag(CPSR_V, overflowSub(op1, op2, res));
                    break;
                }
            case 0x7:
                { // ROR
                    int shift = op2 & 0xFF;
                    int rotate = shift & 0x1F;
                    if (shift > 0) {
                        if (rotate > 0) {
                            setCPSRFlag(CPSR_C, ((op1 >>> (rotate - 1)) & 1) != 0);
                            op1 = ror(op1, rotate);
                        } else {
                            setCPSRFlag(CPSR_C, (op1 >>> 31) != 0);
                        }
                    }
                    gprs[rd] = op1;
                    setCPSRFlag(CPSR_N, (gprs[rd] >>> 31) != 0);
                    setCPSRFlag(CPSR_Z, gprs[rd] == 0);
                    currentCycles++;
                    break;
                }
            case 0x8:
                { // TST
                    int result = op1 & op2;
                    setCPSRFlag(CPSR_N, (result >>> 31) != 0);
                    setCPSRFlag(CPSR_Z, result == 0);
                    break;
                }
            case 0x9:
                { // NEG (0 - op2)
                    int res = 0 - op2;
                    gprs[rd] = res;
                    setSubtractionFlags(0, op2, res);
                    break;
                }
            case 0xA:
                { // CMP
                    int aluOut = op1 - op2;
                    setSubtractionFlags(op1, op2, aluOut);
                    break;
                }
            case 0xB:
                { // CMN
                    int aluOut = op1 + op2;
                    setAdditionFlags(op1, op2, aluOut);
                    break;
                }
            case 0xC: // ORR
                gprs[rd] = op1 | op2;
                setCPSRFlag(CPSR_N, (gprs[rd] >>> 31) != 0);
                setCPSRFlag(CPSR_Z, gprs[rd] == 0);
                break;
            case 0xD: // MUL - ARM7TDMI: C-Flag wird "destroyed", nicht auf 0 gesetzt
                gprs[rd] = op1 * op2;
                setCPSRFlag(CPSR_N, (gprs[rd] >>> 31) != 0);
                setCPSRFlag(CPSR_Z, gprs[rd] == 0);
                // C-Flag: nicht verändern (ARM7TDMI "meaningless/destroyed")
                currentCycles++;
                break;
            case 0xE: // BIC
                gprs[rd] = op1 & ~op2;
                setCPSRFlag(CPSR_N, (gprs[rd] >>> 31) != 0);
                setCPSRFlag(CPSR_Z, gprs[rd] == 0);
                break;
            case 0xF: // MVN
                gprs[rd] = ~op2;
                setCPSRFlag(CPSR_N, (gprs[rd] >>> 31) != 0);
                setCPSRFlag(CPSR_Z, gprs[rd] == 0);
                break;
        }
        tick(currentCycles);
    }

    protected void executeThumbHiRegBX(int opcode, int currentCycles) {
        int op = (opcode >> 8) & 3;
        int rd = (opcode & 7) | ((opcode & 0x80) >> 4);
        int rm = (opcode >> 3) & 0xF;
        switch (op) {
            case 0:
                gprs[rd] += gprs[rm];
                if (rd == ARM_PC) {
                    currentCycles += thumbWritePC();
                }
                break;
            case 1:
                {
                    int aluOut = gprs[rd] - gprs[rm];
                    setSubtractionFlags(gprs[rd], gprs[rm], aluOut);
                    break;
                }
            case 2:
                gprs[rd] = gprs[rm];
                if (rd == ARM_PC) {
                    currentCycles += thumbWritePC();
                }
                break;
            case 3:
                setMode(gprs[rm]);
                gprs[ARM_PC] = alignBranchAddress(gprs[rm]);
                if (executionMode == EXEC_THUMB) {
                    currentCycles += thumbWritePC();
                } else {
                    currentCycles += armWritePC();
                }
                break;
        }
        tick(currentCycles);
    }

    protected void executeThumbPCRelLoad(int opcode, int currentCycles) {
        int rd = (opcode >> 8) & 7;
        int offset = (opcode & 0xFF) << 2;
        int address = (gprs[ARM_PC] & 0xFFFFFFFC) + offset;
        gprs[rd] = read32Ror(address);
        currentCycles += 1;
        tick(currentCycles);
    }

    protected int alignBranchAddress(int address) {
        return (executionMode == EXEC_THUMB) ? (address & 0xFFFFFFFE) : (address & 0xFFFFFFFC);
    }

    protected void executeThumbLoadStoreReg(int opcode, int currentCycles) {
        int ro = (opcode >> 6) & 7;
        int rb = (opcode >> 3) & 7;
        int rd = opcode & 7;
        int address = gprs[rb] + gprs[ro];
        int op = (opcode >> 10) & 3;
        switch (op) {
            case 0:
                write32(address, gprs[rd]);
                break;
            case 1:
                write8(address, gprs[rd] & 0xFF);
                break;
            case 2:
                gprs[rd] = read32Ror(address);
                break;
            case 3:
                gprs[rd] = read8(address);
                break;
        }
        currentCycles += 1;
        tick(currentCycles);
    }

    protected void executeThumbLoadStoreSigned(int opcode, int currentCycles) {
        int ro = (opcode >> 6) & 7;
        int rb = (opcode >> 3) & 7;
        int rd = opcode & 7;
        int address = gprs[rb] + gprs[ro];
        int op = (opcode >> 10) & 3;
        switch (op) {
            case 0:
                write16(address, gprs[rd] & 0xFFFF);
                break;
            case 1:
                gprs[rd] = read8Signed(address);
                break;
            case 2:
                gprs[rd] = read16(address);
                break;
            case 3:
                if ((address & 1) != 0) {
                    gprs[rd] = read8Signed(address);
                } else {
                    gprs[rd] = read16Signed(address);
                }
                break;
        }
        currentCycles += 1;
        tick(currentCycles);
    }

    protected void executeThumbLoadStoreImm(int opcode, int currentCycles) {
        int rd = opcode & 7;
        int rb = (opcode >> 3) & 7;
        int offset = (opcode >> 6) & 0x1F;
        boolean isLoad = (opcode & (1 << 11)) != 0;
        boolean isByte = (opcode & (1 << 12)) != 0;
        int address = isByte ? gprs[rb] + offset : gprs[rb] + (offset << 2);
        if (isLoad) {
            if (isByte) {
                gprs[rd] = read8(address);
            } else {
                gprs[rd] = read32Ror(address);
            }
        } else {
            if (isByte) {
                write8(address, gprs[rd] & 0xFF);
            } else {
                write32(address, gprs[rd]);
            }
        }
        currentCycles += 1;
        tick(currentCycles);
    }

    protected void executeThumbLoadStoreHalfImm(int opcode, int currentCycles) {
        int rd = opcode & 7;
        int rb = (opcode >> 3) & 7;
        int offset = ((opcode >> 6) & 0x1F) << 1;
        boolean isLoad = (opcode & (1 << 11)) != 0;
        int address = gprs[rb] + offset;
        if (isLoad) {
            gprs[rd] = read16(address);
        } else {
            write16(address, gprs[rd] & 0xFFFF);
        }
        currentCycles += 1;
        tick(currentCycles);
    }

    protected void executeThumbSPRelLoadStore(int opcode, int currentCycles) {
        int rd = (opcode >> 8) & 7;
        int offset = (opcode & 0xFF) << 2;
        boolean isLoad = (opcode & (1 << 11)) != 0;
        int address = gprs[ARM_SP] + offset;
        if (isLoad) {
            gprs[rd] = read32Ror(address);
        } else {
            write32(address, gprs[rd]);
        }
        currentCycles += 1;
        tick(currentCycles);
    }

    protected void executeThumbLoadAddress(int opcode, int currentCycles) {
        int rd = (opcode >> 8) & 7;
        int offset = (opcode & 0xFF) << 2;
        boolean useSP = (opcode & (1 << 11)) != 0;
        if (useSP) {
            gprs[rd] = gprs[ARM_SP] + offset;
        } else {
            gprs[rd] = (gprs[ARM_PC] & 0xFFFFFFFC) + offset;
        }
        tick(currentCycles);
    }

    protected void executeThumbMisc(int opcode, int currentCycles) {
        int subOp = (opcode >> 8) & 0xF;
        switch (subOp) {
            case 0x0:
                {
                    // ADD/SUB SP
                    int amount = (opcode & 0x7F) << 2;
                    if ((opcode & 0x80) != 0) {
                        gprs[ARM_SP] -= amount;
                    } else {
                        gprs[ARM_SP] += amount;
                    }
                    break;
                }
            case 0x4:
            case 0x5:
                {
                    // PUSH {Rlist, LR}
                    // ARM7TDMI: SP wird zuerst um Gesamtgröße dekrementiert,
                    // dann werden Register aufsteigend (R0 an niedrigster Adresse) gespeichert.
                    boolean pushLR = (subOp & 1) != 0;
                    int regList = opcode & 0xFF;
                    int count = Integer.bitCount(regList);
                    if (pushLR) {
                        count++;
                    }

                    gprs[ARM_SP] -= count * 4;
                    int address = gprs[ARM_SP];

                    // Register in aufsteigender Reihenfolge speichern
                    for (int i = 0; i <= 7; i++) {
                        if ((regList & (1 << i)) != 0) {
                            write32(address, gprs[i]);
                            address += 4;
                            currentCycles++;
                        }
                    }
                    if (pushLR) {
                        write32(address, gprs[ARM_LR]);
                        address += 4;
                        currentCycles++;
                    }
                    break;
                }
            case 0xC:
            case 0xD:
                {
                    // POP {Rlist, PC}
                    boolean loadPC = (subOp & 1) != 0;
                    int regList = opcode & 0xFF;
                    for (int i = 0; i <= 7; i++) {
                        if ((regList & (1 << i)) != 0) {
                            gprs[i] = read32(gprs[ARM_SP]);
                            gprs[ARM_SP] += 4;
                            currentCycles++;
                        }
                    }
                    if (loadPC) {
                        gprs[ARM_PC] = read32(gprs[ARM_SP]) & 0xFFFFFFFE;
                        gprs[ARM_SP] += 4;
                        currentCycles += thumbWritePC();
                    }
                    break;
                }
            case 0xE:
                {
                    // BKPT (ARMv5+, aber manche GBA-Spiele nutzen es als Undefined)
                    raiseUndefined();
                    return;
                }
            default:
                break;
        }
        tick(currentCycles);
    }

    protected void executeThumbMultiple(int opcode, int currentCycles) {
        int rb = (opcode >> 8) & 7;
        int regList = opcode & 0xFF;
        boolean isLoad = (opcode & (1 << 11)) != 0;
        int address = gprs[rb];

        if (regList == 0) {
            // Leere Liste: ARM7TDMI Spezialverhalten
            // Load: PC = [Rb], Rb += 0x40
            // Store: [Rb] = PC+6(?), Rb += 0x40  (implementierungsabhängig)
            if (isLoad) {
                gprs[ARM_PC] = read32(address);
                currentCycles += thumbWritePC();
            } else {
                write32(address, gprs[ARM_PC] + WORD_SIZE_THUMB);
            }
            gprs[rb] = address + 0x40;
            currentCycles += 1;
            tick(currentCycles);
            return;
        }

        boolean rbInList = (regList & (1 << rb)) != 0;

        if (isLoad) {
            // === LDMIA ===
            for (int i = 0; i < 8; i++) {
                if ((regList & (1 << i)) != 0) {
                    gprs[i] = read32(address);
                    address += 4;
                    currentCycles++;
                }
            }
            // Writeback nur wenn Rb NICHT in der Registerliste
            if (!rbInList) {
                gprs[rb] = address;
            }
        } else {
            // === STMIA ===
            // ARM7TDMI: Wenn Rb in der Liste und erstes Register -> alter Wert,
            // sonst neuer Wert. Für Thumb ist Rb immer R0-R7.
            boolean rbIsFirst = true;
            for (int i = 0; i < rb; i++) {
                if ((regList & (1 << i)) != 0) {
                    rbIsFirst = false;
                    break;
                }
            }

            int count = Integer.bitCount(regList);
            int finalAddress = gprs[rb] + count * 4;
            boolean firstDone = false;

            for (int i = 0; i < 8; i++) {
                if ((regList & (1 << i)) != 0) {
                    int val;
                    if (i == rb && !rbIsFirst) {
                        val = finalAddress; // neuer Basiswert
                    } else {
                        val = gprs[i];
                    }
                    write32(address, val);
                    address += 4;
                    currentCycles++;
                    if (!firstDone) {
                        firstDone = true;
                    }
                }
            }
            // Writeback immer bei Store
            gprs[rb] = address;
        }

        currentCycles += 1;
        tick(currentCycles);
    }

    protected void executeThumbCondBranch(int opcode, int currentCycles) {
        int cond = (opcode >> 8) & 0xF;
        if (cond == 0xF) {
            raiseSWI();
            return;
        }
        if (cond == 0xE) {
            raiseUndefined();
            return;
        }
        if (evaluateCondition(cond)) {
            int offset = (byte) (opcode & 0xFF);
            gprs[ARM_PC] += offset << 1;
            currentCycles += thumbWritePC();
        }
        tick(currentCycles);
    }

    protected void executeThumbBranch(int opcode, int currentCycles) {
        int offset = ((opcode & 0x7FF) << 21) >> 20;
        gprs[ARM_PC] += offset;
        currentCycles += thumbWritePC();
        tick(currentCycles);
    }

    protected void executeThumbLongBranch(int opcode, int currentCycles) {
        boolean isSecondHalf = (opcode & (1 << 11)) != 0;
        if (!isSecondHalf) {
            int offset = ((opcode & 0x7FF) << 21) >> 9;
            gprs[ARM_LR] = gprs[ARM_PC] + offset;
        } else {
            int offset = (opcode & 0x7FF) << 1;
            int newPC = (gprs[ARM_LR] + offset) & 0xFFFFFFFE;
            gprs[ARM_LR] = (gprs[ARM_PC] - WORD_SIZE_THUMB) | 1;
            gprs[ARM_PC] = newPC;
            currentCycles += thumbWritePC();
        }
        tick(currentCycles);
    }

    @Override
    public int getProgramCounter() {
        if (executionMode == EXEC_THUMB) {
            return gprs[ARM_PC] - WORD_SIZE_THUMB * 2;
        } else {
            return gprs[ARM_PC] - WORD_SIZE_ARM * 2;
        }
    }

    @Override
    public String getState() {
        return String.format(
                "R0:%08X R1:%08X R2:%08X R3:%08X R4:%08X R5:%08X R6:%08X R7:%08X\n"
                        + "R8:%08X R9:%08X R10:%08X R11:%08X R12:%08X SP:%08X LR:%08X PC:%08X\n"
                        + "CPSR:%08X SPSR:%08X [%c%c%c%c%c%c%c] %s %s CYC:%d",
                gprs[0],
                gprs[1],
                gprs[2],
                gprs[3],
                gprs[4],
                gprs[5],
                gprs[6],
                gprs[7],
                gprs[8],
                gprs[9],
                gprs[10],
                gprs[11],
                gprs[12],
                gprs[ARM_SP],
                gprs[ARM_LR],
                getProgramCounter(),
                cpsr,
                spsr,
                flagN() ? 'N' : '-',
                flagZ() ? 'Z' : '-',
                flagC() ? 'C' : '-',
                flagV() ? 'V' : '-',
                flagI() ? 'I' : '-',
                flagF() ? 'F' : '-',
                flagT() ? 'T' : '-',
                getModeName(),
                executionMode == EXEC_THUMB ? "THUMB" : "ARM",
                cycles);
    }

    protected String getModeName() {
        switch (privilegeMode) {
            case MODE_USER:
                return "USR";
            case MODE_FIQ:
                return "FIQ";
            case MODE_IRQ:
                return "IRQ";
            case MODE_SUPERVISOR:
                return "SVC";
            case MODE_ABORT:
                return "ABT";
            case MODE_UNDEFINED:
                return "UND";
            case MODE_SYSTEM:
                return "SYS";
            default:
                return "???";
        }
    }

    public int getRegister(int r) {
        return gprs[r & 0xF];
    }

    public void setRegister(int r, int value) {
        gprs[r & 0xF] = value;
        if ((r & 0xF) == ARM_PC) {
            flushPipeline();
        }
    }

    public int getSP() {
        return gprs[ARM_SP];
    }

    public int getLR() {
        return gprs[ARM_LR];
    }

    public int getRawPC() {
        return gprs[ARM_PC];
    }

    public int getCurrentFetchValue() {
        if (executionMode == EXEC_THUMB) {
            int fetch = prefetch[1] & 0xFFFF;
            return fetch | (fetch << 16);
        }
        return prefetch[1];
    }

    public boolean isHalted() {
        return halted;
    }

    public void setHalted(boolean h) {
        halted = h;
    }

    public int getPrivilegeMode() {
        return privilegeMode;
    }

    public int getExecutionMode() {
        return executionMode;
    }

    public void setIRQLine(boolean active) {
        if (active) {
            setInterrupt(INT_IRQ);
        } else {
            clearInterrupt(INT_IRQ);
        }
    }

    public void setPC(int address) {
        gprs[ARM_PC] = address;
        flushPipeline();
    }

    public void setSP(int address) {
        gprs[ARM_SP] = address;
    }

    public void setRegisterBanked(int mode, int reg, int value) {
        int bank = selectBank(mode);
        if (reg == ARM_SP) {
            bankedRegisters[bank][0] = value;
        } else if (reg == ARM_LR) {
            bankedRegisters[bank][1] = value;
        }
    }

    public int getRegisterBanked(int mode, int reg) {
        int bank = selectBank(mode);
        if (reg == ARM_SP) {
            return bankedRegisters[bank][0];
        }
        if (reg == ARM_LR) {
            return bankedRegisters[bank][1];
        }
        return 0;
    }

    public void stallCycles(int n) {
        tick(n);
    }

    public void setCPSR(int value) {
        cpsr = value;
        readCPSR();
    }
}
