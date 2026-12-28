/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Executes 386/486 integer instructions and protected-mode control transfers.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import jemu.core.device.Register;

public class I486 extends I486FPU {

    /** Lets model-specific front ends reject instructions absent on that CPU. */
    protected final void rejectUnsupportedInstruction() {
        throw new CpuException(EXC_INVALID_OPCODE);
    }

    private static final boolean TRACE_FAR_TRANSFER =
            Boolean.getBoolean("jemu.i486.traceFarTransfer");
    private static final boolean TRACE_CPUID = Boolean.getBoolean("jemu.i486.traceCpuid");
    private static final Register[] REGISTERS = {
        new Register("EAX", 32), new Register("EBX", 32, 1),
        new Register("ECX", 32), new Register("EDX", 32, 1),
        new Register("ESI", 32), new Register("EDI", 32, 1),
        new Register("EBP", 32), new Register("ESP", 32, 1),
        new Register("CS", 16), new Register("EIP", 32, 1),
        new Register("SS", 16), new Register("EFLAGS", 32, 1),
        new Register("DS", 16), new Register("ES", 16, 1),
        new Register("FS", 16), new Register("GS", 16, 1),
        new Register("CR0", 32), new Register("CR2", 32, 1),
        new Register("CR3", 32), new Register("CR4", 32, 1),
        new Register("CPL", 8), new Register("MODE", 8, 1),
        new Register("CSB", 32), new Register("LIN", 32, 1),
        new Register("PC", 32)
    };

    public I486(long cyclesPerSecond) {
        super(cyclesPerSecond);
    }

    /* ====================================================================
     *  Befehl dekodieren und ausführen (Prefix-Schleife)
     * ==================================================================== */
    private transient boolean blockDecoderEnabled = Boolean.getBoolean("jemu.i486.blockDecoder");
    private transient I486BlockDecoder blockDecoder;
    private transient I486BlockDecoder.Operation decodedOperation;

    public final boolean isBlockDecoderEnabled() {
        return blockDecoderEnabled;
    }

    public final void setBlockDecoderEnabled(boolean enabled) {
        blockDecoderEnabled = enabled;
        clearDecodedBlocks();
    }

    public final void clearDecodedBlocks() {
        blockDecoder = null;
        decodedOperation = null;
    }

    public final String getBlockDecoderStatistics() {
        return blockDecoder == null ? "inactive" : blockDecoder.statistics();
    }

    protected boolean supportsBlockDecoder() {
        return true;
    }

    @Override
    protected boolean deferInstructionSnapshot() {
        return supportsBlockDecoder();
    }

    /** Architectural distinction, independent of host speed or selected clock. */
    protected boolean supports486Extensions() {
        return true;
    }

    protected int normalizeControlRegister3(int value) {
        return value & (supports486Extensions() ? 0xfffff018 : 0xfffff000);
    }

    protected int normalizeControlRegister0(int value) {
        return supports486Extensions() ? value | CR0_ET : (value & 0x8000001F) | 0x7FFFFFE0;
    }

    private boolean deferModRMSnapshot;

    @Override
    protected void decodeModRM() {
        super.decodeModRM();
        // Register-only ALU/MOV/TEST/XCHG has no faulting writeback. Memory
        // forms need rollback protection before reading/modifying the operand.
        if (deferModRMSnapshot && modrmMod != 3) requireInstructionSnapshot();
    }

    private void dispatchInterpretedOpcode(int opcode) {
        deferModRMSnapshot =
                (opcode < 0x40 && (opcode & 7) < 4) || (opcode >= 0x80 && opcode <= 0x8b);
        if (!(deferModRMSnapshot
                || (opcode >= 0x40 && opcode <= 0x4f)
                || (opcode >= 0xb0 && opcode <= 0xbf)
                || opcode == 0x90
                || (opcode < 0x40 && ((opcode & 7) == 4 || (opcode & 7) == 5))
                || (opcode >= 0x70 && opcode <= 0x7f)
                || opcode == 0xe9
                || opcode == 0xeb)) {
            requireInstructionSnapshot();
        }
        try {
            executeOpcode(opcode);
        } finally {
            deferModRMSnapshot = false;
        }
    }

    protected void executeInstruction() {
        if (!blockDecoderEnabled || !supportsBlockDecoder()) {
            executeInterpretedInstruction();
            return;
        }
        if (blockDecoder == null) blockDecoder = new I486BlockDecoder();
        int mode =
                (defaultOperandSize32 ? 1 : 0)
                        | (defaultAddressSize32 ? 2 : 0)
                        | ((eflags & FLAG_VM) != 0 ? 4 : 0)
                        | (inProtectedMode ? 8 : 0)
                        | (cpl << 4);
        I486BlockDecoder decoder = blockDecoder;
        I486BlockDecoder.Operation operation = decoder.begin(csBase, eip, mode);
        decodedOperation = operation;
        boolean completed = false;
        try {
            executeInterpretedInstruction();
            decoder.finish(operation, csBase, eip);
            completed = true;
        } finally {
            decodedOperation = null;
            if (!completed) decoder.abort();
        }
    }

    private void executeDecodedOpcode(I486BlockDecoder.Operation operation, int opcode) {
        switch (operation.kind) {
            case 1:
                {
                    aluOp = (opcode >> 3) & 7;
                    decodeModRM();
                    if (modrmMod != 3) requireInstructionSnapshot();
                    val = readRM8();
                    reg = getReg8(modrmReg);
                    result = alu8(aluOp, val, reg);
                    if (aluOp != 7) writeRM8(result);
                    cycle();
                    break;
                }
            case 2:
                {
                    aluOp = (opcode >> 3) & 7;
                    decodeModRM();
                    if (modrmMod != 3) requireInstructionSnapshot();
                    if (operandSize32) {
                        val = readRM32();
                        reg = getReg32(modrmReg);
                        result = alu32(aluOp, val, reg);
                        if (aluOp != 7) writeRM32(result);
                    } else {
                        val = readRM16();
                        reg = getReg16(modrmReg);
                        result = alu16(aluOp, val, reg);
                        if (aluOp != 7) writeRM16(result);
                    }
                    cycle();
                    break;
                }
            case 3:
                {
                    aluOp = (opcode >> 3) & 7;
                    decodeModRM();
                    if (modrmMod != 3) requireInstructionSnapshot();
                    val = getReg8(modrmReg);
                    rm = readRM8();
                    result = alu8(aluOp, val, rm);
                    if (aluOp != 7) setReg8(modrmReg, result);
                    cycle();
                    break;
                }
            case 4:
                {
                    aluOp = (opcode >> 3) & 7;
                    decodeModRM();
                    if (modrmMod != 3) requireInstructionSnapshot();
                    if (operandSize32) {
                        val = getReg32(modrmReg);
                        rm = readRM32();
                        result = alu32(aluOp, val, rm);
                        if (aluOp != 7) setReg32(modrmReg, result);
                    } else {
                        val = getReg16(modrmReg);
                        rm = readRM16();
                        result = alu16(aluOp, val, rm);
                        if (aluOp != 7) setReg16(modrmReg, result);
                    }
                    cycle();
                    break;
                }
            case 5:
                {
                    aluOp = (opcode >> 3) & 7;
                    imm = fetchByte();
                    result = alu8(aluOp, eax & 0xFF, imm);
                    if (aluOp != 7) eax = (eax & 0xFFFFFF00) | (result & 0xFF);
                    cycle();
                    break;
                }
            case 6:
                {
                    aluOp = (opcode >> 3) & 7;
                    if (operandSize32) {
                        imm = fetchDword();
                        result = alu32(aluOp, eax, imm);
                        if (aluOp != 7) eax = result;
                    } else {
                        imm = fetchWord();
                        result = alu16(aluOp, eax & 0xFFFF, imm);
                        if (aluOp != 7) eax = (eax & 0xFFFF0000) | (result & 0xFFFF);
                    }
                    cycle();
                    break;
                }
            case 7:
                {
                    idx = opcode & 7;
                    boolean oldCF = cf();
                    if (operandSize32) {
                        val = getReg32(idx);
                        result = val + 1;
                        setFlagsAdd32(val, 1, result);
                        setReg32(idx, result);
                    } else {
                        val = getReg16(idx);
                        result = val + 1;
                        setFlagsAdd16(val, 1, result);
                        setReg16(idx, result & 0xFFFF);
                    }
                    setCF(oldCF);
                    if (!use486RegisterIncDecTiming()) cycle();
                    break;
                }
            case 8:
                {
                    idx = opcode & 7;
                    boolean oldCF = cf();
                    if (operandSize32) {
                        val = getReg32(idx);
                        result = val - 1;
                        setFlagsSub32(val, 1, result);
                        setReg32(idx, result);
                    } else {
                        val = getReg16(idx);
                        result = val - 1;
                        setFlagsSub16(val, 1, result);
                        setReg16(idx, result & 0xFFFF);
                    }
                    setCF(oldCF);
                    if (!use486RegisterIncDecTiming()) cycle();
                    break;
                }
            case 18:
                {
                    decodeModRM();
                    if (modrmMod != 3) requireInstructionSnapshot();
                    val = readRM8();
                    imm = fetchByte();
                    result = alu8(modrmReg, val, imm);
                    if (modrmReg != 7) writeRM8(result);
                    cycle();
                    break;
                }
            case 19:
                {
                    decodeModRM();
                    if (modrmMod != 3) requireInstructionSnapshot();
                    if (operandSize32) {
                        val = readRM32();
                        imm = fetchDword();
                        result = alu32(modrmReg, val, imm);
                        if (modrmReg != 7) writeRM32(result);
                    } else {
                        val = readRM16();
                        imm = fetchWord();
                        result = alu16(modrmReg, val, imm);
                        if (modrmReg != 7) writeRM16(result);
                    }
                    cycle();
                    break;
                }
            case 20:
                {
                    decodeModRM();
                    if (modrmMod != 3) requireInstructionSnapshot();
                    imm = (byte) fetchByte();
                    if (operandSize32) {
                        val = readRM32();
                        result = alu32(modrmReg, val, imm);
                        if (modrmReg != 7) writeRM32(result);
                    } else {
                        val = readRM16();
                        result = alu16(modrmReg, val, imm & 0xFFFF);
                        if (modrmReg != 7) writeRM16(result);
                    }
                    cycle();
                    break;
                }
            case 23:
                decodeModRM();
                if (modrmMod != 3) requireInstructionSnapshot();
                writeRM8(fetchByte());
                cycle();
                break;
            case 24:
                decodeModRM();
                if (modrmMod != 3) requireInstructionSnapshot();
                if (operandSize32) writeRM32(fetchDword());
                else writeRM16(fetchWord());
                cycle();
                break;
            case 9:
                requireInstructionSnapshot();
                pushVal(getRegOp(opcode & 7));
                cycle();
                break;
            case 10:
                requireInstructionSnapshot();
                setRegOp(opcode & 7, popVal());
                cycle();
                break;
            case 11:
                decodeModRM();
                if (modrmMod != 3) requireInstructionSnapshot();
                writeRM8(getReg8(modrmReg));
                cycle();
                break;
            case 12:
                decodeModRM();
                if (modrmMod != 3) requireInstructionSnapshot();
                if (operandSize32) writeRM32(getReg32(modrmReg));
                else writeRM16(getReg16(modrmReg));
                cycle();
                break;
            case 13:
                decodeModRM();
                if (modrmMod != 3) requireInstructionSnapshot();
                setReg8(modrmReg, readRM8());
                cycle();
                break;
            case 14:
                decodeModRM();
                if (modrmMod != 3) requireInstructionSnapshot();
                if (operandSize32) setReg32(modrmReg, readRM32());
                else setReg16(modrmReg, readRM16());
                cycle();
                break;
            case 15:
                setReg8(opcode & 7, fetchByte());
                cycle();
                break;
            case 16:
                setRegOp(opcode & 7, fetchImm());
                cycle();
                break;
            case 17:
                cycle();
                break;
            case 22:
                switch (opcode) {
                    case 0x70:
                        jccShort(of());
                        break;
                    case 0x71:
                        jccShort(!of());
                        break;
                    case 0x72:
                        jccShort(cf());
                        break;
                    case 0x73:
                        jccShort(!cf());
                        break;
                    case 0x74:
                        jccShort(zf());
                        break;
                    case 0x75:
                        jccShort(!zf());
                        break;
                    case 0x76:
                        jccShort(cf() || zf());
                        break;
                    case 0x77:
                        jccShort(!cf() && !zf());
                        break;
                    case 0x78:
                        jccShort(sf());
                        break;
                    case 0x79:
                        jccShort(!sf());
                        break;
                    case 0x7A:
                        jccShort(pf());
                        break;
                    case 0x7B:
                        jccShort(!pf());
                        break;
                    case 0x7C:
                        jccShort(sf() != of());
                        break;
                    case 0x7D:
                        jccShort(sf() == of());
                        break;
                    case 0x7E:
                        jccShort(zf() || (sf() != of()));
                        break;
                    case 0x7F:
                        jccShort(!zf() && (sf() == of()));
                        break;
                }
                break;
            default:
                throw new AssertionError("Unknown decoded operation");
        }
    }

    private static final boolean[] INSTRUCTION_PREFIX = new boolean[256];

    static {
        for (int opcode :
                new int[] {0x26, 0x2e, 0x36, 0x3e, 0x64, 0x65, 0x66, 0x67, 0xf0, 0xf2, 0xf3}) {
            INSTRUCTION_PREFIX[opcode] = true;
        }
    }

    private void executeInterpretedInstruction() {
        segOverride = -1;
        // VM86-Segmente haben immer 16-bit Default-Operand- und Address-Size.
        // Windows 9x/VMM springt fuer BIOS-Aufrufe haeufig nach F000:xxxx in
        // VM86. Wenn hier noch ein 32-bit Default aus einem vorherigen PM-Code
        // haengen bleibt, benutzen LOOP/JCXZ ECX statt CX und BIOS-Delay-Loops
        // an Port 61h laufen praktisch endlos.
        boolean baseOperandSize32;
        boolean baseAddressSize32;
        if ((eflags & FLAG_VM) != 0) {
            baseOperandSize32 = false;
            baseAddressSize32 = false;
        } else {
            baseOperandSize32 = defaultOperandSize32;
            baseAddressSize32 = defaultAddressSize32;
        }
        operandSize32 = baseOperandSize32;
        addressSize32 = baseAddressSize32;
        repPrefix = false;
        repnePrefix = false;
        lockPrefix = false;

        int prefix = fetchByte();
        if (decodedOperation == null && !INSTRUCTION_PREFIX[prefix]) {
            dispatchInterpretedOpcode(prefix);
            return;
        }
        // A cached unprefixed operation needs only its live opcode validation.
        if (decodedOperation != null
                && decodedOperation.prefixes == 0
                && decodedOperation.opcode == prefix) {
            if (decodedOperation.kind != 0) executeDecodedOpcode(decodedOperation, prefix);
            else {
                requireInstructionSnapshot();
                executeOpcode(prefix);
            }
            return;
        }
        int prefixCount = 0;
        boolean parsing = true;
        while (parsing) {
            switch (prefix) {
                case 0x26:
                    segOverride = SEG_ES;
                    break;
                case 0x2E:
                    segOverride = SEG_CS;
                    break;
                case 0x36:
                    segOverride = SEG_SS;
                    break;
                case 0x3E:
                    segOverride = SEG_DS;
                    break;
                case 0x64:
                    segOverride = SEG_FS;
                    break;
                case 0x65:
                    segOverride = SEG_GS;
                    break;
                case 0x66:
                    operandSize32 = !baseOperandSize32;
                    break;
                case 0x67:
                    addressSize32 = !baseAddressSize32;
                    break;
                case 0xF0:
                    lockPrefix = true;
                    break;
                case 0xF2:
                    repnePrefix = true;
                    repPrefix = false;
                    break;
                case 0xF3:
                    repPrefix = true;
                    repnePrefix = false;
                    break;
                default:
                    if (decodedOperation != null) {
                        blockDecoder.prepare(decodedOperation, prefix);
                        decodedOperation.prefixes = prefixCount;
                        if (decodedOperation.kind != 0)
                            executeDecodedOpcode(decodedOperation, prefix);
                        else {
                            requireInstructionSnapshot();
                            executeOpcode(prefix);
                        }
                    } else dispatchInterpretedOpcode(prefix);
                    parsing = false;
                    break;
            }
            if (parsing) {
                prefixCount++;
                prefix = fetchByte();
            }
        }
    }

    int aluOp,
            val,
            reg,
            result,
            rm,
            imm,
            idx,
            a,
            addr,
            seg,
            segIdx,
            lowMask,
            highMask,
            b,
            mask,
            tmp,
            sign,
            ah,
            count,
            newIP,
            newCS,
            vector,
            offset,
            port;
    /* ====================================================================
     *  Primary-Opcode-Dispatch
     * ==================================================================== */
    protected void executeOpcode(int opcode) {
        switch (opcode) {
                // ----------------------------------------------------------
                // ALU r/m8, r8
                // ----------------------------------------------------------
            case 0x00:
            case 0x08:
            case 0x10:
            case 0x18:
            case 0x20:
            case 0x28:
            case 0x30:
            case 0x38:
                {
                    aluOp = (opcode >> 3) & 7;
                    decodeModRM();
                    val = readRM8();
                    reg = getReg8(modrmReg);
                    result = alu8(aluOp, val, reg);
                    if (aluOp != 7) writeRM8(result);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // ALU r/m16/32, r16/32
                // ----------------------------------------------------------
            case 0x01:
            case 0x09:
            case 0x11:
            case 0x19:
            case 0x21:
            case 0x29:
            case 0x31:
            case 0x39:
                {
                    aluOp = (opcode >> 3) & 7;
                    decodeModRM();
                    if (operandSize32) {
                        val = readRM32();
                        reg = getReg32(modrmReg);
                        result = alu32(aluOp, val, reg);
                        if (aluOp != 7) writeRM32(result);
                    } else {
                        val = readRM16();
                        reg = getReg16(modrmReg);
                        result = alu16(aluOp, val, reg);
                        if (aluOp != 7) writeRM16(result);
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // ALU r8, r/m8
                // ----------------------------------------------------------
            case 0x02:
            case 0x0A:
            case 0x12:
            case 0x1A:
            case 0x22:
            case 0x2A:
            case 0x32:
            case 0x3A:
                {
                    aluOp = (opcode >> 3) & 7;
                    decodeModRM();
                    val = getReg8(modrmReg);
                    rm = readRM8();
                    result = alu8(aluOp, val, rm);
                    if (aluOp != 7) setReg8(modrmReg, result);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // ALU r16/32, r/m16/32
                // ----------------------------------------------------------
            case 0x03:
            case 0x0B:
            case 0x13:
            case 0x1B:
            case 0x23:
            case 0x2B:
            case 0x33:
            case 0x3B:
                {
                    aluOp = (opcode >> 3) & 7;
                    decodeModRM();
                    if (operandSize32) {
                        val = getReg32(modrmReg);
                        rm = readRM32();
                        result = alu32(aluOp, val, rm);
                        if (aluOp != 7) setReg32(modrmReg, result);
                    } else {
                        val = getReg16(modrmReg);
                        rm = readRM16();
                        result = alu16(aluOp, val, rm);
                        if (aluOp != 7) setReg16(modrmReg, result);
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // ALU AL, imm8
                // ----------------------------------------------------------
            case 0x04:
            case 0x0C:
            case 0x14:
            case 0x1C:
            case 0x24:
            case 0x2C:
            case 0x34:
            case 0x3C:
                {
                    aluOp = (opcode >> 3) & 7;
                    imm = fetchByte();
                    result = alu8(aluOp, eax & 0xFF, imm);
                    if (aluOp != 7) eax = (eax & 0xFFFFFF00) | (result & 0xFF);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // ALU AX/EAX, imm16/32
                // ----------------------------------------------------------
            case 0x05:
            case 0x0D:
            case 0x15:
            case 0x1D:
            case 0x25:
            case 0x2D:
            case 0x35:
            case 0x3D:
                {
                    aluOp = (opcode >> 3) & 7;
                    if (operandSize32) {
                        imm = fetchDword();
                        result = alu32(aluOp, eax, imm);
                        if (aluOp != 7) eax = result;
                    } else {
                        imm = fetchWord();
                        result = alu16(aluOp, eax & 0xFFFF, imm);
                        if (aluOp != 7) eax = (eax & 0xFFFF0000) | (result & 0xFFFF);
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // PUSH/POP Segment-Register
                // ----------------------------------------------------------
            case 0x06:
                pushVal(es);
                cycle();
                break;
            case 0x07:
                loadSegReg(SEG_ES, popVal());
                cycle();
                break;
            case 0x0E:
                pushVal(cs);
                cycle();
                break;
            case 0x0F:
                executeTwoByteOpcode();
                break;
            case 0x16:
                pushVal(ss);
                cycle();
                break;
            case 0x17:
                loadSegReg(SEG_SS, popVal());
                cycle();
                break;
            case 0x1E:
                pushVal(ds);
                cycle();
                break;
            case 0x1F:
                loadSegReg(SEG_DS, popVal());
                cycle();
                break;

                // ----------------------------------------------------------
                // DAA, DAS, AAA, AAS
                // ----------------------------------------------------------
            case 0x27:
                opDAA();
                break;
            case 0x2F:
                opDAS();
                break;
            case 0x37:
                opAAA();
                break;
            case 0x3F:
                opAAS();
                break;

                // ----------------------------------------------------------
                // INC r16/32 (0x40-0x47)
                // ----------------------------------------------------------
            case 0x40:
            case 0x41:
            case 0x42:
            case 0x43:
            case 0x44:
            case 0x45:
            case 0x46:
            case 0x47:
                {
                    idx = opcode & 7;
                    boolean oldCF = cf();
                    if (operandSize32) {
                        val = getReg32(idx);
                        result = val + 1;
                        setFlagsAdd32(val, 1, result);
                        setReg32(idx, result);
                    } else {
                        val = getReg16(idx);
                        result = val + 1;
                        setFlagsAdd16(val, 1, result);
                        setReg16(idx, result & 0xFFFF);
                    }
                    setCF(oldCF);
                    if (!use486RegisterIncDecTiming()) cycle();
                    break;
                }
                // ----------------------------------------------------------
                // DEC r16/32 (0x48-0x4F)
                // ----------------------------------------------------------
            case 0x48:
            case 0x49:
            case 0x4A:
            case 0x4B:
            case 0x4C:
            case 0x4D:
            case 0x4E:
            case 0x4F:
                {
                    idx = opcode & 7;
                    boolean oldCF = cf();
                    if (operandSize32) {
                        val = getReg32(idx);
                        result = val - 1;
                        setFlagsSub32(val, 1, result);
                        setReg32(idx, result);
                    } else {
                        val = getReg16(idx);
                        result = val - 1;
                        setFlagsSub16(val, 1, result);
                        setReg16(idx, result & 0xFFFF);
                    }
                    setCF(oldCF);
                    if (!use486RegisterIncDecTiming()) cycle();
                    break;
                }
                // ----------------------------------------------------------
                // PUSH r16/32 (0x50-0x57)
                // ----------------------------------------------------------
            case 0x50:
            case 0x51:
            case 0x52:
            case 0x53:
            case 0x54:
            case 0x55:
            case 0x56:
            case 0x57:
                pushVal(getRegOp(opcode & 7));
                cycle();
                break;
                // ----------------------------------------------------------
                // POP r16/32 (0x58-0x5F)
                // ----------------------------------------------------------
            case 0x58:
            case 0x59:
            case 0x5A:
            case 0x5B:
            case 0x5C:
            case 0x5D:
            case 0x5E:
            case 0x5F:
                setRegOp(opcode & 7, popVal());
                cycle();
                break;
                // ----------------------------------------------------------
                // PUSHA/POPA
                // ----------------------------------------------------------
            case 0x60:
                opPUSHA();
                break;
            case 0x61:
                opPOPA();
                break;
                // ----------------------------------------------------------
                // BOUND
                // ----------------------------------------------------------
            case 0x62:
                opBOUND();
                break;
                // ----------------------------------------------------------
                // ARPL (nur Protected Mode)
                // ----------------------------------------------------------
            case 0x63:
                if (inProtectedMode && !v86Mode()) opARPL();
                else throw new CpuException(EXC_INVALID_OPCODE);
                break;
                // ----------------------------------------------------------
                // PUSH imm16/32, IMUL, PUSH imm8, IMUL imm8
                // ----------------------------------------------------------
            case 0x68:
                pushVal(fetchImm());
                cycle();
                break;
            case 0x69:
                opIMUL3(false);
                break;
            case 0x6A:
                {
                    val = (byte) fetchByte();
                    if (operandSize32) push32(val);
                    else push16(val & 0xFFFF);
                    cycle();
                    break;
                }
            case 0x6B:
                opIMUL3(true);
                break;
                // ----------------------------------------------------------
                // INS/OUTS
                // ----------------------------------------------------------
            case 0x6C:
                opINSB();
                break;
            case 0x6D:
                if (operandSize32) opINSD();
                else opINSW();
                break;
            case 0x6E:
                opOUTSB();
                break;
            case 0x6F:
                if (operandSize32) opOUTSD();
                else opOUTSW();
                break;
                // ----------------------------------------------------------
                // Jcc short (70-7F)
                // ----------------------------------------------------------
            case 0x70:
                jccShort(of());
                break;
            case 0x71:
                jccShort(!of());
                break;
            case 0x72:
                jccShort(cf());
                break;
            case 0x73:
                jccShort(!cf());
                break;
            case 0x74:
                jccShort(zf());
                break;
            case 0x75:
                jccShort(!zf());
                break;
            case 0x76:
                jccShort(cf() || zf());
                break;
            case 0x77:
                jccShort(!cf() && !zf());
                break;
            case 0x78:
                jccShort(sf());
                break;
            case 0x79:
                jccShort(!sf());
                break;
            case 0x7A:
                jccShort(pf());
                break;
            case 0x7B:
                jccShort(!pf());
                break;
            case 0x7C:
                jccShort(sf() != of());
                break;
            case 0x7D:
                jccShort(sf() == of());
                break;
            case 0x7E:
                jccShort(zf() || (sf() != of()));
                break;
            case 0x7F:
                jccShort(!zf() && (sf() == of()));
                break;
                // ----------------------------------------------------------
                // Group 1 r/m8, imm8 (0x80/0x82)
                // ----------------------------------------------------------
            case 0x80:
            case 0x82:
                {
                    decodeModRM();
                    val = readRM8();
                    imm = fetchByte();
                    result = alu8(modrmReg, val, imm);
                    if (modrmReg != 7) writeRM8(result);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // Group 1 r/m16/32, imm16/32 (0x81)
                // ----------------------------------------------------------
            case 0x81:
                {
                    decodeModRM();
                    if (operandSize32) {
                        val = readRM32();
                        imm = fetchDword();
                        result = alu32(modrmReg, val, imm);
                        if (modrmReg != 7) writeRM32(result);
                    } else {
                        val = readRM16();
                        imm = fetchWord();
                        result = alu16(modrmReg, val, imm);
                        if (modrmReg != 7) writeRM16(result);
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // Group 1 r/m16/32, imm8 (sign-extended) (0x83)
                // ----------------------------------------------------------
            case 0x83:
                {
                    decodeModRM();
                    imm = (byte) fetchByte();
                    if (operandSize32) {
                        val = readRM32();
                        result = alu32(modrmReg, val, imm);
                        if (modrmReg != 7) writeRM32(result);
                    } else {
                        val = readRM16();
                        result = alu16(modrmReg, val, imm & 0xFFFF);
                        if (modrmReg != 7) writeRM16(result);
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // TEST r/m8, r8
                // ----------------------------------------------------------
            case 0x84:
                {
                    decodeModRM();
                    setFlagsLogic8(readRM8() & getReg8(modrmReg));
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // TEST r/m16/32, r16/32
                // ----------------------------------------------------------
            case 0x85:
                {
                    decodeModRM();
                    if (operandSize32) setFlagsLogic32(readRM32() & getReg32(modrmReg));
                    else setFlagsLogic16(readRM16() & getReg16(modrmReg));
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // XCHG r/m8, r8
                // ----------------------------------------------------------
            case 0x86:
                {
                    decodeModRM();
                    a = readRM8();
                    b = getReg8(modrmReg);
                    writeRM8(b);
                    setReg8(modrmReg, a);
                    cycle(3);
                    break;
                }
                // ----------------------------------------------------------
                // XCHG r/m16/32, r16/32
                // ----------------------------------------------------------
            case 0x87:
                {
                    decodeModRM();
                    if (operandSize32) {
                        a = readRM32();
                        b = getReg32(modrmReg);
                        writeRM32(b);
                        setReg32(modrmReg, a);
                    } else {
                        a = readRM16();
                        b = getReg16(modrmReg);
                        writeRM16(b);
                        setReg16(modrmReg, a);
                    }
                    cycle(3);
                    break;
                }
                // ----------------------------------------------------------
                // MOV r/m8, r8
                // ----------------------------------------------------------
            case 0x88:
                decodeModRM();
                writeRM8(getReg8(modrmReg));
                cycle();
                break;
                // ----------------------------------------------------------
                // MOV r/m16/32, r16/32
                // ----------------------------------------------------------
            case 0x89:
                decodeModRM();
                if (operandSize32) writeRM32(getReg32(modrmReg));
                else writeRM16(getReg16(modrmReg));
                cycle();
                break;
                // ----------------------------------------------------------
                // MOV r8, r/m8
                // ----------------------------------------------------------
            case 0x8A:
                decodeModRM();
                setReg8(modrmReg, readRM8());
                cycle();
                break;
                // ----------------------------------------------------------
                // MOV r16/32, r/m16/32
                // ----------------------------------------------------------
            case 0x8B:
                decodeModRM();
                if (operandSize32) setReg32(modrmReg, readRM32());
                else setReg16(modrmReg, readRM16());
                cycle();
                break;
                // ----------------------------------------------------------
                // MOV r/m16, Sreg
                // ----------------------------------------------------------
            case 0x8C:
                decodeModRM();
                // A register destination follows operand size; memory stores
                // remain 16-bit. The 486 zero-extends a selector into r32.
                if (modrmMod == 3 && operandSize32) setReg32(modrmRM, getSegReg(modrmReg));
                else writeRM16(getSegReg(modrmReg));
                cycle();
                break;
                // ----------------------------------------------------------
                // LEA
                // ----------------------------------------------------------
            case 0x8D:
                decodeModRM();
                if (operandSize32) setReg32(modrmReg, modrmAddr);
                else setReg16(modrmReg, modrmAddr & 0xFFFF);
                cycle();
                break;
                // ----------------------------------------------------------
                // MOV Sreg, r/m16
                // ----------------------------------------------------------
            case 0x8E:
                {
                    decodeModRM();
                    segIdx = modrmReg & 7;
                    if (segIdx == SEG_CS) {
                        throw new CpuException(EXC_INVALID_OPCODE);
                    }
                    loadSegReg(segIdx, readRM16());
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // POP r/m16/32
                // ----------------------------------------------------------
            case 0x8F:
                {
                    val = popVal();
                    decodeModRM();
                    writeRMOp(val);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // NOP   (0x90)
                // ----------------------------------------------------------
            case 0x90:
                cycle();
                break;
                // ----------------------------------------------------------
                // XCHG AX/EAX, r16/32 (0x91-0x97)
                // ----------------------------------------------------------
            case 0x91:
            case 0x92:
            case 0x93:
            case 0x94:
            case 0x95:
            case 0x96:
            case 0x97:
                {
                    idx = opcode & 7;
                    if (operandSize32) {
                        tmp = eax;
                        eax = getReg32(idx);
                        setReg32(idx, tmp);
                    } else {
                        tmp = eax & 0xFFFF;
                        eax = (eax & 0xFFFF0000) | getReg16(idx);
                        setReg16(idx, tmp);
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // CBW / CWDE (0x98)
                // ----------------------------------------------------------
            case 0x98:
                if (operandSize32) {
                    eax = (int) (short) (eax & 0xFFFF);
                } else {
                    eax = (eax & 0xFFFF0000) | (((byte) (eax & 0xFF)) & 0xFFFF);
                }
                cycle();
                break;
                // ----------------------------------------------------------
                // CWD / CDQ (0x99)
                // ----------------------------------------------------------
            case 0x99:
                if (operandSize32) {
                    edx = (eax & 0x80000000) != 0 ? 0xFFFFFFFF : 0;
                } else {
                    sign = (eax & 0x8000) != 0 ? 0xFFFF : 0;
                    edx = (edx & 0xFFFF0000) | sign;
                }
                cycle();
                break;
                // ----------------------------------------------------------
                // CALL FAR (0x9A)
                // ----------------------------------------------------------
            case 0x9A:
                opCALLFar();
                break;
                // ----------------------------------------------------------
                // WAIT / FWAIT (0x9B)
                // ----------------------------------------------------------
            case 0x9B:
                // FWAIT/WAIT loest #NM bei EM=1 oder bei TS=1 UND MP=1 aus.
                // TS allein darf FWAIT nicht faulten, sonst stoert man das
                // lazy-FPU-Switching von Windows 3.x/9x Enhanced Mode.
                if ((cr0 & CR0_EM) != 0 || ((cr0 & (CR0_TS | CR0_MP)) == (CR0_TS | CR0_MP))) {
                    throw new CpuException(EXC_NO_COPROCESSOR);
                }
                cycle();
                break;
                // ----------------------------------------------------------
                // PUSHF (0x9C)
                // ----------------------------------------------------------
            case 0x9C:
                if (inProtectedMode && (eflags & FLAG_VM) != 0 && getIOPL() < 3) {
                    cycle();
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                if (operandSize32) push32(eflags & 0x00FCFFFF);
                else push16(eflags & 0xFFFF);
                cycle();
                break;
                // ----------------------------------------------------------
                // POPF (0x9D)
                // ----------------------------------------------------------
            case 0x9D:
                {
                    debugKeepResumeFlag = true;
                    if (inProtectedMode && (eflags & FLAG_VM) != 0 && getIOPL() < 3) {
                        cycle();
                        throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                    }
                    val = popVal();
                    if (operandSize32) {
                        if (!inProtectedMode || cpl == 0) {
                            lowMask = 0x7FD5;
                        } else if (cpl <= getIOPL()) {
                            lowMask = 0x4FD5;
                        } else {
                            lowMask = 0x4DD5;
                        }
                        highMask = supports486Extensions() ? FLAG_AC | FLAG_ID : 0;
                        eflags =
                                (eflags & ~(lowMask | highMask))
                                        | (val & lowMask)
                                        | (val & highMask)
                                        | 0x02;
                    } else {
                        if (!inProtectedMode || cpl == 0) {
                            mask = 0x7FD5;
                        } else if (cpl <= getIOPL()) {
                            mask = 0x4FD5;
                        } else {
                            mask = 0x4DD5;
                        }
                        eflags = (eflags & ~mask) | (val & mask) | 0x02;
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // SAHF (0x9E)
                // ----------------------------------------------------------
            case 0x9E:
                {
                    ah = (eax >> 8) & 0xFF;
                    eflags = (eflags & ~0xD5) | (ah & 0xD5) | 0x02;
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // LAHF (0x9F)
                // ----------------------------------------------------------
            case 0x9F:
                eax = (eax & 0xFFFF00FF) | ((eflags & 0xFF) << 8);
                cycle();
                break;
                // ----------------------------------------------------------
                // MOV AL, moffs8 (0xA0)
                // ----------------------------------------------------------
            case 0xA0:
                {
                    addr = fetchAddr();
                    seg = getEffectiveSegment();
                    eax = (eax & 0xFFFFFF00) | readMem8(seg, addr);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // MOV AX/EAX, moffs (0xA1)
                // ----------------------------------------------------------
            case 0xA1:
                {
                    addr = fetchAddr();
                    seg = getEffectiveSegment();
                    if (operandSize32) eax = readMem32(seg, addr);
                    else eax = (eax & 0xFFFF0000) | readMem16(seg, addr);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // MOV moffs8, AL (0xA2)
                // ----------------------------------------------------------
            case 0xA2:
                {
                    addr = fetchAddr();
                    seg = getEffectiveSegment();
                    writeMem8(seg, addr, eax & 0xFF);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // MOV moffs, AX/EAX (0xA3)
                // ----------------------------------------------------------
            case 0xA3:
                {
                    addr = fetchAddr();
                    seg = getEffectiveSegment();
                    if (operandSize32) writeMem32(seg, addr, eax);
                    else writeMem16(seg, addr, eax & 0xFFFF);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // MOVS/CMPS/STOS/LODS/SCAS
                // ----------------------------------------------------------
            case 0xA4:
                opMOVSB();
                break;
            case 0xA5:
                if (operandSize32) opMOVSD();
                else opMOVSW();
                break;
            case 0xA6:
                opCMPSB();
                break;
            case 0xA7:
                if (operandSize32) opCMPSD();
                else opCMPSW();
                break;
            case 0xA8:
                {
                    imm = fetchByte();
                    setFlagsLogic8((eax & 0xFF) & imm);
                    cycle();
                    break;
                }
            case 0xA9:
                {
                    if (operandSize32) {
                        imm = fetchDword();
                        setFlagsLogic32(eax & imm);
                    } else {
                        imm = fetchWord();
                        setFlagsLogic16((eax & 0xFFFF) & imm);
                    }
                    cycle();
                    break;
                }
            case 0xAA:
                opSTOSB();
                break;
            case 0xAB:
                if (operandSize32) opSTOSD();
                else opSTOSW();
                break;
            case 0xAC:
                opLODSB();
                break;
            case 0xAD:
                if (operandSize32) opLODSD();
                else opLODSW();
                break;
            case 0xAE:
                opSCASB();
                break;
            case 0xAF:
                if (operandSize32) opSCASD();
                else opSCASW();
                break;
                // ----------------------------------------------------------
                // MOV r8, imm8 (0xB0-0xB7)
                // ----------------------------------------------------------
            case 0xB0:
            case 0xB1:
            case 0xB2:
            case 0xB3:
            case 0xB4:
            case 0xB5:
            case 0xB6:
            case 0xB7:
                setReg8(opcode & 7, fetchByte());
                cycle();
                break;
                // ----------------------------------------------------------
                // MOV r16/32, imm16/32 (0xB8-0xBF)
                // ----------------------------------------------------------
            case 0xB8:
            case 0xB9:
            case 0xBA:
            case 0xBB:
            case 0xBC:
            case 0xBD:
            case 0xBE:
            case 0xBF:
                setRegOp(opcode & 7, fetchImm());
                cycle();
                break;
                // ----------------------------------------------------------
                // Shift/Rotate r/m8, imm8
                // ----------------------------------------------------------
            case 0xC0:
                {
                    decodeModRM();
                    val = readRM8();
                    count = fetchByte() & 0x1F;
                    writeRM8(shiftRotate8(modrmReg, val, count));
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // Shift/Rotate r/m16/32, imm8
                // ----------------------------------------------------------
            case 0xC1:
                {
                    decodeModRM();
                    count = fetchByte() & 0x1F;
                    if (operandSize32) {
                        val = readRM32();
                        writeRM32(shiftRotate32(modrmReg, val, count));
                    } else {
                        val = readRM16();
                        writeRM16(shiftRotate16(modrmReg, val, count));
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // RET near, imm16 (0xC2)
                // ----------------------------------------------------------
            case 0xC2:
                {
                    imm = fetchWord();
                    eip = popVal();
                    if (!operandSize32) eip &= 0xFFFF;
                    if (stackSize32) esp += imm;
                    else esp = (esp & 0xFFFF0000) | ((esp + imm) & 0xFFFF);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // RET near (0xC3)
                // ----------------------------------------------------------
            case 0xC3:
                eip = popVal();
                if (!operandSize32) eip &= 0xFFFF;
                cycle();
                break;
                // ----------------------------------------------------------
                // LES/LDS
                // ----------------------------------------------------------
            case 0xC4:
                opLoadFarPointer(SEG_ES);
                break;
            case 0xC5:
                opLoadFarPointer(SEG_DS);
                break;
                // ----------------------------------------------------------
                // MOV r/m8, imm8 (0xC6)
                // ----------------------------------------------------------
            case 0xC6:
                decodeModRM();
                writeRM8(fetchByte());
                cycle();
                break;
                // ----------------------------------------------------------
                // MOV r/m16/32, imm16/32 (0xC7)
                // ----------------------------------------------------------
            case 0xC7:
                decodeModRM();
                if (operandSize32) writeRM32(fetchDword());
                else writeRM16(fetchWord());
                cycle();
                break;
                // ----------------------------------------------------------
                // ENTER (0xC8)
                // ----------------------------------------------------------
            case 0xC8:
                opENTER();
                break;
                // ----------------------------------------------------------
                // LEAVE (0xC9)
                // ----------------------------------------------------------
            case 0xC9:
                if (stackSize32) esp = ebp;
                else esp = (esp & 0xFFFF0000) | (ebp & 0xFFFF);
                if (operandSize32) ebp = pop32();
                else ebp = (ebp & 0xFFFF0000) | pop16();
                cycle();
                break;
                // ----------------------------------------------------------
                // RETF imm16 (0xCA)
                // ----------------------------------------------------------
            case 0xCA:
                {
                    imm = fetchWord();
                    if (inProtectedMode && !v86Mode()) {
                        opRETFProtected(imm, operandSize32);
                    } else {
                        newIP = popVal();
                        newCS = popVal() & 0xFFFF;
                        loadSegReg(SEG_CS, newCS);
                        eip = operandSize32 ? newIP : (newIP & 0xFFFF);
                        if (stackSize32) esp += imm;
                        else esp = (esp & 0xFFFF0000) | ((esp + imm) & 0xFFFF);
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // RETF (0xCB)
                // ----------------------------------------------------------
            case 0xCB:
                {
                    if (inProtectedMode && !v86Mode()) {
                        opRETFProtected(0, operandSize32);
                    } else {
                        newIP = popVal();
                        newCS = popVal() & 0xFFFF;
                        loadSegReg(SEG_CS, newCS);
                        eip = operandSize32 ? newIP : (newIP & 0xFFFF);
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // 3 (0xCC)
                // ----------------------------------------------------------
            case 0xCC:
                raiseBreakpointInterrupt();
                break;
                // ----------------------------------------------------------
                // imm8 (0xCD)
                // ----------------------------------------------------------
            case 0xCD:
                {
                    vector = fetchByte();
                    raiseSoftwareInterrupt(vector);
                    break;
                }
                // ----------------------------------------------------------
                // INTO (0xCE)
                // ----------------------------------------------------------
            case 0xCE:
                if (of()) {
                    if (inProtectedMode && (eflags & FLAG_VM) != 0 && getIOPL() < 3) {
                        cycle();
                        throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                    }
                    raiseSoftwareInterrupt(EXC_OVERFLOW);
                }
                cycle();
                break;
                // ----------------------------------------------------------
                // IRET (0xCF)
                // ----------------------------------------------------------
            case 0xCF:
                opIRET();
                break;
                // ----------------------------------------------------------
                // Shift/Rotate r/m8, 1
                // ----------------------------------------------------------
            case 0xD0:
                {
                    decodeModRM();
                    val = readRM8();
                    writeRM8(shiftRotate8(modrmReg, val, 1));
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // Shift/Rotate r/m16/32, 1
                // ----------------------------------------------------------
            case 0xD1:
                {
                    decodeModRM();
                    if (operandSize32) {
                        val = readRM32();
                        writeRM32(shiftRotate32(modrmReg, val, 1));
                    } else {
                        val = readRM16();
                        writeRM16(shiftRotate16(modrmReg, val, 1));
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // Shift/Rotate r/m8, CL
                // ----------------------------------------------------------
            case 0xD2:
                {
                    decodeModRM();
                    count = ecx & 0x1F;
                    val = readRM8();
                    writeRM8(shiftRotate8(modrmReg, val, count));
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // Shift/Rotate r/m16/32, CL
                // ----------------------------------------------------------
            case 0xD3:
                {
                    decodeModRM();
                    count = ecx & 0x1F;
                    if (operandSize32) {
                        val = readRM32();
                        writeRM32(shiftRotate32(modrmReg, val, count));
                    } else {
                        val = readRM16();
                        writeRM16(shiftRotate16(modrmReg, val, count));
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // AAM (0xD4)
                // ----------------------------------------------------------
            case 0xD4:
                opAAM();
                break;
                // ----------------------------------------------------------
                // AAD (0xD5)
                // ----------------------------------------------------------
            case 0xD5:
                opAAD();
                break;
                // ----------------------------------------------------------
                // SALC (undocumented) (0xD6)
                // ----------------------------------------------------------
            case 0xD6:
                eax = (eax & 0xFFFFFF00) | (cf() ? 0xFF : 0);
                cycle();
                break;
                // ----------------------------------------------------------
                // XLAT (0xD7)
                // ----------------------------------------------------------
            case 0xD7:
                {
                    seg = getEffectiveSegment();
                    if (addressSize32) {
                        addr = ebx + (eax & 0xFF);
                    } else {
                        addr = ((ebx & 0xFFFF) + (eax & 0xFF)) & 0xFFFF;
                    }
                    eax = (eax & 0xFFFFFF00) | readMem8(seg, addr);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // FPU-Escape (0xD8-0xDF)
                // ----------------------------------------------------------
            case 0xD8:
            case 0xD9:
            case 0xDA:
            case 0xDB:
            case 0xDC:
            case 0xDD:
            case 0xDE:
            case 0xDF:
                executeFPUOpcode(opcode);
                break;
                // ----------------------------------------------------------
                // LOOPNE (0xE0)
                // ----------------------------------------------------------
            case 0xE0:
                opLOOP(false, true);
                break;
                // LOOPE (0xE1)
            case 0xE1:
                opLOOP(true, true);
                break;
                // LOOP (0xE2)
            case 0xE2:
                opLOOP(false, false);
                break;
                // ----------------------------------------------------------
                // JCXZ / JECXZ (0xE3)
                // ----------------------------------------------------------
            case 0xE3:
                {
                    offset = (byte) fetchByte();
                    boolean zero = addressSize32 ? (ecx == 0) : ((ecx & 0xFFFF) == 0);
                    if (zero) {
                        // Address size selects CX/ECX; operand size selects IP/EIP.
                        eip = operandSize32 ? (eip + offset) : ((eip + offset) & 0xFFFF);
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // IN AL, imm8 (0xE4)
                // ----------------------------------------------------------
            case 0xE4:
                {
                    port = fetchByte();
                    checkIOPermission(port, 1);
                    eax = (eax & 0xFFFFFF00) | (in(port) & 0xFF);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // IN AX/EAX, imm8 (0xE5)
                // ----------------------------------------------------------
            case 0xE5:
                {
                    port = fetchByte();
                    checkIOPermission(port, operandSize32 ? 4 : 2);
                    if (operandSize32) {
                        eax = in32(port);
                    } else {
                        eax = (eax & 0xFFFF0000) | in16(port);
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // OUT imm8, AL (0xE6)
                // ----------------------------------------------------------
            case 0xE6:
                {
                    port = fetchByte();
                    checkIOPermission(port, 1);
                    out(port, eax & 0xFF);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // OUT imm8, AX/EAX (0xE7)
                // ----------------------------------------------------------
            case 0xE7:
                {
                    port = fetchByte();
                    checkIOPermission(port, operandSize32 ? 4 : 2);
                    if (operandSize32) {
                        out32(port, eax);
                    } else {
                        out16(port, eax);
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // CALL near (0xE8)
                // ----------------------------------------------------------
            case 0xE8:
                {
                    offset = operandSize32 ? fetchDword() : (short) fetchWord();
                    pushVal(eip);
                    eip = operandSize32 ? (eip + offset) : ((eip + offset) & 0xFFFF);
                    cycle(3);
                    break;
                }
                // ----------------------------------------------------------
                // JMP near (0xE9)
                // ----------------------------------------------------------
            case 0xE9:
                {
                    offset = operandSize32 ? fetchDword() : (short) fetchWord();
                    eip = operandSize32 ? (eip + offset) : ((eip + offset) & 0xFFFF);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // JMP far (0xEA)
                // ----------------------------------------------------------
            case 0xEA:
                {
                    newIP = operandSize32 ? fetchDword() : fetchWord();
                    newCS = fetchWord();
                    if (inProtectedMode && !v86Mode()) {
                        protectedFarTransfer(newCS, newIP, false);
                    } else {
                        loadSegReg(SEG_CS, newCS);
                        eip = operandSize32 ? newIP : (newIP & 0xFFFF);
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // JMP short (0xEB)
                // ----------------------------------------------------------
            case 0xEB:
                {
                    offset = (byte) fetchByte();
                    eip = operandSize32 ? (eip + offset) : ((eip + offset) & 0xFFFF);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // IN AL, DX (0xEC)
                // ----------------------------------------------------------
            case 0xEC:
                checkIOPermission(edx & 0xFFFF, 1);
                eax = (eax & 0xFFFFFF00) | (in(edx & 0xFFFF) & 0xFF);
                cycle();
                break;
                // ----------------------------------------------------------
                // IN AX/EAX, DX (0xED)
                // ----------------------------------------------------------
            case 0xED:
                {
                    port = edx & 0xFFFF;
                    checkIOPermission(port, operandSize32 ? 4 : 2);
                    if (operandSize32) {
                        eax = in32(port);
                    } else {
                        eax = (eax & 0xFFFF0000) | in16(port);
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // OUT DX, AL (0xEE)
                // ----------------------------------------------------------
            case 0xEE:
                checkIOPermission(edx & 0xFFFF, 1);
                out(edx & 0xFFFF, eax & 0xFF);
                cycle();
                break;
                // ----------------------------------------------------------
                // OUT DX, AX/EAX (0xEF)
                // ----------------------------------------------------------
            case 0xEF:
                {
                    port = edx & 0xFFFF;
                    checkIOPermission(port, operandSize32 ? 4 : 2);
                    if (operandSize32) {
                        out32(port, eax);
                    } else {
                        out16(port, eax);
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // LOCK (0xF0) – in Prefix-Schleife behandelt
                // ----------------------------------------------------------
            case 0xF0:
                break;
                // ----------------------------------------------------------
                // INT1 / ICEBP (0xF1)
                // ----------------------------------------------------------
            case 0xF1:
                raiseInterrupt(EXC_DEBUG, false);
                break;
                // ----------------------------------------------------------
                // REPNE/REP (0xF2/0xF3) – in Prefix-Schleife behandelt
                // ----------------------------------------------------------
            case 0xF2:
            case 0xF3:
                break;
                // ----------------------------------------------------------
                // HLT (0xF4)
                // ----------------------------------------------------------
            case 0xF4:
                if (cpl != 0 && inProtectedMode) {
                    cycle();
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                halted = true;
                cycle();
                break;
                // ----------------------------------------------------------
                // CMC (0xF5)
                // ----------------------------------------------------------
            case 0xF5:
                setCF(!cf());
                cycle();
                break;
                // ----------------------------------------------------------
                // Group 3 Byte (0xF6)
                // ----------------------------------------------------------
            case 0xF6:
                opGroup3_8();
                break;
                // ----------------------------------------------------------
                // Group 3 Word/Dword (0xF7)
                // ----------------------------------------------------------
            case 0xF7:
                opGroup3_16_32();
                break;
                // ----------------------------------------------------------
                // CLC (0xF8)
                // ----------------------------------------------------------
            case 0xF8:
                setCF(false);
                cycle();
                break;
                // STC (0xF9)
            case 0xF9:
                setCF(true);
                cycle();
                break;
                // ----------------------------------------------------------
                // CLI (0xFA)
                // ----------------------------------------------------------
            case 0xFA:
                if (inProtectedMode && cpl > getIOPL()) {
                    cycle();
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                eflags &= ~FLAG_IF;
                cycle();
                break;
                // ----------------------------------------------------------
                // STI (0xFB)
                // ----------------------------------------------------------
            case 0xFB:
                if (inProtectedMode && cpl > getIOPL()) {
                    cycle();
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                eflags |= FLAG_IF;
                inhibitInterrupt = true;
                cycle();
                break;
                // ----------------------------------------------------------
                // CLD (0xFC)
                // ----------------------------------------------------------
            case 0xFC:
                eflags &= ~FLAG_DF;
                cycle();
                break;
                // STD (0xFD)
            case 0xFD:
                eflags |= FLAG_DF;
                cycle();
                break;
                // ----------------------------------------------------------
                // Group 4 (INC/DEC r/m8) (0xFE)
                // ----------------------------------------------------------
            case 0xFE:
                {
                    decodeModRM();
                    val = readRM8();
                    boolean oldCF = cf();
                    if (modrmReg == 0) {
                        result = (val + 1) & 0xFF;
                        setFlagsAdd8(val, 1, val + 1);
                        writeRM8(result);
                    } else if (modrmReg == 1) {
                        result = (val - 1) & 0xFF;
                        setFlagsSub8(val, 1, val - 1);
                        writeRM8(result);
                    } else {
                        throw new CpuException(EXC_INVALID_OPCODE);
                    }
                    setCF(oldCF);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // Group 5 (0xFF)
                // ----------------------------------------------------------
            case 0xFF:
                opGroup5();
                break;
                // ----------------------------------------------------------
                // Ungültiger Opcode
                // ----------------------------------------------------------
            default:
                throw new CpuException(EXC_INVALID_OPCODE);
        }
    }

    /* ====================================================================

    /* ====================================================================
     *  IRET
     * ==================================================================== */
    protected void opIRET() {
        debugKeepResumeFlag = true;
        if (inProtectedMode) {
            // In virtual-8086 mode IRET follows the VM86/IOPL rules even
            // when NT is set. Only protected-mode IRET can return to a task.
            if ((eflags & FLAG_VM) != 0) {
                opIRETVirtual8086();
            } else if ((eflags & FLAG_NT) != 0) {
                int backlink = readSystemWord(trBase) & 0xFFFF;
                taskSwitch(backlink, TASK_SWITCH_IRET);
            } else {
                opIRETProtected();
            }
        } else {
            int newIP = popVal();
            int newCS = popVal() & 0xFFFF;
            int newFlags = popVal();
            cs = newCS;
            csBase = newCS << 4;
            csLimit = 0xFFFF;
            csDesc = 0;
            eip = operandSize32 ? newIP : (newIP & 0xFFFF);
            if (operandSize32) {
                eflags = (newFlags & 0x00257FD5) | 0x02;
            } else {
                eflags = (eflags & 0xFFFF0000) | (newFlags & 0x7FD5) | 0x02;
            }
        }
        cycle();
    }

    protected void opIRETProtected() {
        if ((eflags & FLAG_VM) != 0) {
            opIRETVirtual8086();
            return;
        }

        int oldCpl = cpl;
        if (operandSize32) {
            int newEIP = peekStack32(0);
            int newCS = peekStack32(4) & 0xFFFF;
            int newEflags = peekStack32(8);

            if ((newEflags & FLAG_VM) != 0 && cpl == 0) {
                if ((newEIP & 0xFFFF0000) != 0) {
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                // Read the complete monitor frame using the old protected-mode
                // stack before changing VM, segment caches, or ESP. A page fault
                // in the trailing segment words must leave the return restartable.
                int tempESP = peekStack32(12);
                int tempSS = peekStack32(16) & 0xFFFF;
                int tempES = peekStack32(20) & 0xFFFF;
                int tempDS = peekStack32(24) & 0xFFFF;
                int tempFS = peekStack32(28) & 0xFFFF;
                int tempGS = peekStack32(32) & 0xFFFF;
                int returnFromCS = cs;
                int returnFromEIP = eip;
                int returnFromSS = ss;
                int returnFromESP = esp;
                boolean traceVideoBios = Boolean.getBoolean("jemu.i486.traceVm86VideoBios");
                if (traceVideoBios && (returnFromCS & 0xFFFF) == 0xC000) {
                    System.err.printf(
                            "[I486/VBIOS] return from=%04X:%08X to=%04X:%08X "
                                    + "ax=%04X bx=%04X cx=%04X dx=%04X si=%04X di=%04X flags=%08X%n",
                            returnFromCS & 0xFFFF,
                            returnFromEIP,
                            newCS & 0xFFFF,
                            newEIP,
                            eax & 0xFFFF,
                            ebx & 0xFFFF,
                            ecx & 0xFFFF,
                            edx & 0xFFFF,
                            esi & 0xFFFF,
                            edi & 0xFFFF,
                            newEflags);
                }
                if (tracingFirstUdHandler) {
                    System.err.printf(
                            "[I486/UD-HANDLER] iret=%04X:%08X frame="
                                    + "%08X:%04X flags=%08X vmss:sp=%04X:%08X%n",
                            returnFromCS & 0xFFFF,
                            returnFromEIP,
                            newEIP,
                            newCS,
                            newEflags,
                            peekStack32(16) & 0xFFFF,
                            peekStack32(12));
                }
                if (Boolean.getBoolean("jemu.i486.traceVm86Int13")) {
                    System.out.printf(
                            "[I486/IRET-VM] from=%04X:%08X frame ip=%08X cs=%04X flags=%08X "
                                    + "ss:esp=%04X:%08X%n",
                            cs & 0xffff, eip, newEIP, newCS, newEflags, ss & 0xffff, esp);
                }
                // Return to V86 Mode
                eip = newEIP;
                int flagMask = 0x0003FFD5 | (supports486Extensions() ? FLAG_AC | FLAG_ID : 0);
                eflags = (newEflags & flagMask) | 0x02;
                cs = newCS;
                csBase = newCS << 4;
                csLimit = 0xFFFF;
                csDesc = 0;
                es = tempES;
                esBase = es << 4;
                esLimit = 0xFFFF;
                esDesc = 0;
                ds = tempDS;
                dsBase = ds << 4;
                dsLimit = 0xFFFF;
                dsDesc = 0;
                fs = tempFS;
                fsBase = fs << 4;
                fsLimit = 0xFFFF;
                fsDesc = 0;
                gs = tempGS;
                gsBase = gs << 4;
                gsLimit = 0xFFFF;
                gsDesc = 0;
                ss = tempSS;
                ssBase = tempSS << 4;
                ssLimit = 0xFFFF;
                ssDesc = 0;
                esp = tempESP;
                cpl = 3;
                stackSize32 = false;
                defaultOperandSize32 = false;
                defaultAddressSize32 = false;
                if (traceVideoBios && (cs & 0xFFFF) == 0xC000) {
                    System.err.printf(
                            "[I486/VBIOS] enter at=%04X:%08X "
                                    + "ax=%04X bx=%04X cx=%04X dx=%04X si=%04X di=%04X flags=%08X%n",
                            cs & 0xFFFF,
                            eip,
                            eax & 0xFFFF,
                            ebx & 0xFFFF,
                            ecx & 0xFFFF,
                            edx & 0xFFFF,
                            esi & 0xFFFF,
                            edi & 0xFFFF,
                            eflags);
                }
                rememberVmEvent(
                        2,
                        -1,
                        returnFromCS,
                        returnFromEIP,
                        returnFromSS,
                        returnFromESP,
                        newEflags,
                        cs,
                        eip,
                        ss,
                        esp);
                if (tracingFirstUdHandler) {
                    System.err.printf(
                            "[I486/UD-HANDLER] returned=%04X:%08X ss:esp=%04X:%08X "
                                    + "flags=%08X%n",
                            cs & 0xFFFF, eip, ss & 0xFFFF, esp, eflags);
                    tracingFirstUdHandler = false;
                }
                if (Boolean.getBoolean("jemu.i486.traceHardwareInterrupts")) {
                    System.out.printf(
                            "[I486/IRET-VM] to=%04X:%08X flags=%08X eax=%08X ebx=%08X ecx=%08X edx=%08X esi=%08X edi=%08X ebp=%08X esp=%08X ds=%04X es=%04X fs=%04X gs=%04X ss=%04X%n",
                            cs & 0xFFFF,
                            eip,
                            eflags,
                            eax,
                            ebx,
                            ecx,
                            edx,
                            esi,
                            edi,
                            ebp,
                            esp,
                            ds & 0xFFFF,
                            es & 0xFFFF,
                            fs & 0xFFFF,
                            gs & 0xFFFF,
                            ss & 0xFFFF);
                }
                return;
            }
            if ((newEflags & FLAG_VM) != 0) {
                throw new CpuException(EXC_GENERAL_PROTECTION, 0);
            }

            ReturnInfo ret = validateReturnCodeSegment(newCS);
            int newESP = 0;
            int newSS = 0;
            if (ret.outer) {
                newESP = peekStack32(12);
                newSS = peekStack32(16) & 0xFFFF;
                validateReturnStackSelector(newSS, ret.targetCpl);
            }

            addStackPointer(12);
            if (ret.outer) {
                addStackPointer(8);
            }
            loadReturnSegmentProtected(ret);
            eip = newEIP;
            if (ret.outer) {
                loadSegReg(SEG_SS, newSS);
                esp = newESP;
                validateDataSegments();
            }
            restoreIretFlagsLikeReference(newEflags, oldCpl, ret.targetCpl, true);
        } else {
            int newIP = peekStack16(0);
            int newCS = peekStack16(2) & 0xFFFF;
            int newFlags = peekStack16(4);

            ReturnInfo ret = validateReturnCodeSegment(newCS);
            int newSP = 0;
            int newSS = 0;
            if (ret.outer) {
                newSP = peekStack16(6);
                newSS = peekStack16(8) & 0xFFFF;
                validateReturnStackSelector(newSS, ret.targetCpl);
            }

            addStackPointer(6);
            if (ret.outer) {
                addStackPointer(4);
            }
            loadReturnSegmentProtected(ret);
            eip = newIP & 0xFFFF;
            if (ret.outer) {
                loadSegReg(SEG_SS, newSS);
                esp = (esp & 0xFFFF0000) | (newSP & 0xFFFF);
                validateDataSegments();
            }
            restoreIretFlagsLikeReference(newFlags, oldCpl, ret.targetCpl, false);
        }
    }

    private void opIRETVirtual8086() {
        if (getIOPL() < 3) {
            cycle();
            throw new CpuException(EXC_GENERAL_PROTECTION, 0);
        }

        if (operandSize32) {
            int newEIP = peekStack32(0);
            int newCS = peekStack32(4) & 0xFFFF;
            int newFlags = peekStack32(8);
            if ((newEIP & 0xFFFF0000) != 0) {
                throw new CpuException(EXC_GENERAL_PROTECTION, 0);
            }
            addStackPointer(12);
            loadVirtual8086CodeSegment(newCS);
            eip = newEIP;
            int flagMask = 0x0000CFD5 | FLAG_RF | (supports486Extensions() ? FLAG_AC | FLAG_ID : 0);
            eflags = (eflags & (FLAG_VM | FLAG_IOPL)) | (newFlags & flagMask) | 0x02;
        } else {
            int newIP = peekStack16(0);
            int newCS = peekStack16(2);
            int newFlags = peekStack16(4);
            addStackPointer(6);
            loadVirtual8086CodeSegment(newCS);
            eip = newIP & 0xFFFF;
            eflags = (eflags & 0xFFFF0000) | (eflags & FLAG_IOPL) | (newFlags & 0xCFD5) | 0x02;
        }
        cpl = 3;
    }

    private void loadVirtual8086CodeSegment(int selector) {
        cs = selector & 0xFFFF;
        csBase = cs << 4;
        csLimit = 0xFFFF;
        csDesc = 0;
        defaultOperandSize32 = false;
        defaultAddressSize32 = false;
    }

    private int currentStackOffset(int delta) {
        return stackSize32 ? (esp + delta) : (((esp & 0xFFFF) + delta) & 0xFFFF);
    }

    private int peekStack16(int delta) {
        return readMem16(SEG_SS, currentStackOffset(delta));
    }

    private int peekStack32(int delta) {
        return readMem32(SEG_SS, currentStackOffset(delta));
    }

    private void setStackPointerRaw(int value) {
        if (stackSize32) {
            esp = value;
        } else {
            esp = (esp & 0xFFFF0000) | (value & 0xFFFF);
        }
    }

    private void addStackPointer(int delta) {
        if (stackSize32) {
            esp += delta;
        } else {
            esp = (esp & 0xFFFF0000) | (((esp & 0xFFFF) + delta) & 0xFFFF);
        }
    }

    private static final class ReturnInfo {
        int selector;
        int targetCpl;
        boolean outer;
        long desc;
    }

    private ReturnInfo validateReturnCodeSegment(int selector) {
        selector &= 0xFFFF;
        if ((selector & 0xFFFC) == 0) {
            throw new CpuException(EXC_GENERAL_PROTECTION, 0);
        }

        long desc = loadDescriptor(selector);
        int access = (int) ((desc >>> 40) & 0xFF);
        boolean application = (access & 0x10) != 0;
        boolean code = (access & 0x08) != 0;
        int rpl = selector & 3;
        int dpl = (access >>> 5) & 3;

        boolean dataCompat = application && !code && (access & 0x04) == 0;
        if (!application || (!code && !dataCompat)) {
            throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
        }
        if ((access & 0x80) == 0) {
            throw new CpuException(EXC_SEGMENT_NOT_PRESENT, selector & 0xFFFC);
        }

        boolean conforming = code && (access & 0x04) != 0;

        ReturnInfo info = new ReturnInfo();
        if (conforming) {
            if (rpl < cpl || rpl < dpl) {
                throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
            }
            info.targetCpl = rpl;
            info.outer = rpl > cpl;
        } else {
            if (rpl < cpl || dpl != rpl) {
                throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
            }
            info.targetCpl = rpl;
            info.outer = rpl > cpl;
        }
        info.selector = (selector & 0xFFFC) | info.targetCpl;
        info.desc = markDescriptorAccessed(selector, desc);
        return info;
    }

    private void loadReturnSegmentProtected(ReturnInfo ret) {
        long desc = markDescriptorAccessed(ret.selector, ret.desc);
        int base = getDescriptorBase(desc);
        int limit = getDescriptorLimit(desc);
        if ((desc & (1L << 55)) != 0) {
            limit = (limit << 12) | 0xFFF;
        }

        cs = ret.selector;
        csBase = base;
        csLimit = limit;
        csDesc = desc;
        cpl = ret.targetCpl & 3;
        boolean db = (desc & (1L << 54)) != 0;
        defaultOperandSize32 = db;
        defaultAddressSize32 = db;
    }

    private void validateReturnStackSelector(int selector, int targetCpl) {
        selector &= 0xFFFF;
        targetCpl &= 3;
        if ((selector & 0xFFFC) == 0) {
            throw new CpuException(EXC_GENERAL_PROTECTION, 0);
        }

        long desc = loadDescriptor(selector);
        int access = (int) ((desc >>> 40) & 0xFF);
        boolean writableData = (access & 0x10) != 0 && (access & 0x08) == 0 && (access & 0x02) != 0;
        if (!writableData) {
            throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
        }
        if ((access & 0x80) == 0) {
            throw new CpuException(EXC_STACK_FAULT, selector & 0xFFFC);
        }
        int dpl = (access >>> 5) & 3;
        if ((selector & 3) != targetCpl || dpl != targetCpl) {
            throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
        }
    }

    private void restoreIretFlagsLikeReference(
            int newEflags, int currentCpl, int targetCpl, boolean op32) {
        int oldEflags = eflags;
        int merged = oldEflags;
        int modifiableMask =
                FLAG_CF | FLAG_PF | FLAG_AF | FLAG_ZF | FLAG_SF | FLAG_TF | FLAG_DF | FLAG_OF
                        | FLAG_NT;

        if (op32) {
            // 386/486 IRETD restores the high EFLAGS word from the stack.
            // For this core that means RF/AC/ID; VM is handled by the
            // dedicated V86 return path above.
            modifiableMask |= FLAG_RF | (supports486Extensions() ? FLAG_AC | FLAG_ID : 0);
        } else {
            newEflags = (newEflags & 0xFFFF) | (oldEflags & 0xFFFF0000);
        }

        merged = (merged & ~modifiableMask) | (newEflags & modifiableMask);

        if (!inProtectedMode || currentCpl <= getIOPL()) {
            merged = (merged & ~FLAG_IF) | (newEflags & FLAG_IF);
        }
        if (!inProtectedMode || currentCpl == 0) {
            merged = (merged & ~FLAG_IOPL) | (newEflags & FLAG_IOPL);
        }

        eflags = (merged | 0x02);
        cpl = ((eflags & FLAG_VM) != 0) ? 3 : (targetCpl & 3);
    }

    /* ====================================================================
     *  RETF (Protected Mode)
     * ==================================================================== */
    protected void opRETFProtected(int imm, boolean op32) {
        int wordSize = op32 ? 4 : 2;
        int frameSize = wordSize * 2;
        if (op32) {
            int newEIP = peekStack32(0);
            int newCS = peekStack32(4) & 0xFFFF;
            ReturnInfo ret = validateReturnCodeSegment(newCS);
            int newESP = 0;
            int newSS = 0;
            if (ret.outer) {
                newESP = peekStack32(frameSize + imm);
                newSS = peekStack32(frameSize + imm + wordSize) & 0xFFFF;
                validateReturnStackSelector(newSS, ret.targetCpl);
            }

            addStackPointer(frameSize + imm);
            if (ret.outer) {
                addStackPointer(frameSize);
            }
            loadReturnSegmentProtected(ret);
            eip = newEIP;
            if (ret.outer) {
                loadSegReg(SEG_SS, newSS);
                esp = newESP;
                addStackPointer(imm);
                validateDataSegments();
            }
        } else {
            int newIP = peekStack16(0);
            int newCS = peekStack16(2) & 0xFFFF;
            ReturnInfo ret = validateReturnCodeSegment(newCS);
            int newSP = 0;
            int newSS = 0;
            if (ret.outer) {
                newSP = peekStack16(frameSize + imm);
                newSS = peekStack16(frameSize + imm + wordSize) & 0xFFFF;
                validateReturnStackSelector(newSS, ret.targetCpl);
            }

            addStackPointer(frameSize + imm);
            if (ret.outer) {
                addStackPointer(frameSize);
            }
            loadReturnSegmentProtected(ret);
            eip = newIP & 0xFFFF;
            if (ret.outer) {
                loadSegReg(SEG_SS, newSS);
                esp = (esp & 0xFFFF0000) | (newSP & 0xFFFF);
                addStackPointer(imm);
                validateDataSegments();
            }
        }
    }

    protected void validateDataSegments() {
        validateDataSegment(SEG_DS);
        validateDataSegment(SEG_ES);
        validateDataSegment(SEG_FS);
        validateDataSegment(SEG_GS);
    }

    protected void validateDataSegment(int segIdx) {
        int selector;
        long desc;
        switch (segIdx) {
            case SEG_DS:
                selector = ds;
                desc = dsDesc;
                break;
            case SEG_ES:
                selector = es;
                desc = esDesc;
                break;
            case SEG_FS:
                selector = fs;
                desc = fsDesc;
                break;
            case SEG_GS:
                selector = gs;
                desc = gsDesc;
                break;
            default:
                return;
        }
        if ((selector & 0xFFFC) == 0) return;
        if (!isDataSegmentStillVisible(selector, desc)) {
            switch (segIdx) {
                case SEG_DS:
                    ds = 0;
                    dsBase = 0;
                    dsLimit = 0;
                    dsDesc = 0;
                    break;
                case SEG_ES:
                    es = 0;
                    esBase = 0;
                    esLimit = 0;
                    esDesc = 0;
                    break;
                case SEG_FS:
                    fs = 0;
                    fsBase = 0;
                    fsLimit = 0;
                    fsDesc = 0;
                    break;
                case SEG_GS:
                    gs = 0;
                    gsBase = 0;
                    gsLimit = 0;
                    gsDesc = 0;
                    break;
            }
        }
    }

    private boolean isDataSegmentStillVisible(int selector, long desc) {
        int typeFull = descriptorTypeFull(desc);
        if ((typeFull & 0x10) == 0) {
            return false;
        }
        boolean code = (typeFull & 0x08) != 0;
        if (code && (typeFull & 0x02) == 0) {
            return false;
        }
        if (isConformingCodeDescriptor(typeFull)) {
            return true;
        }
        return selectorVisibleAtCurrentPrivilege(selector, desc);
    }

    /* ====================================================================
     *  Two-Byte-Opcodes (0F-Prefix)
     * ==================================================================== */
    private boolean protectedPrivilegedInstructionDenied() {
        return inProtectedMode && (cpl != 0 || (eflags & FLAG_VM) != 0);
    }

    private void enterProtectedModeFromRealMode() {
        cpl = 0;
    }

    protected void executeTwoByteOpcode() {
        int op2 = fetchByte();
        if (!supports486Extensions()
                && (op2 == 0x30
                        || op2 == 0x31
                        || op2 == 0x32
                        || op2 == 0x08
                        || op2 == 0x09
                        || op2 == 0xA2
                        || op2 == 0xB0
                        || op2 == 0xB1
                        || op2 == 0xC0
                        || op2 == 0xC1
                        || (op2 >= 0xC8 && op2 <= 0xCF))) {
            throw new CpuException(EXC_INVALID_OPCODE);
        }
        switch (op2) {
            case 0x00:
                opGroup6();
                break;
            case 0x01:
                opGroup7();
                break;
            case 0x02:
                opLAR();
                break;
            case 0x03:
                opLSL();
                break;
                // ----------------------------------------------------------
                // CLTS
                // ----------------------------------------------------------
            case 0x06:
                if (protectedPrivilegedInstructionDenied()) {
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                cr0 &= ~CR0_TS;
                cycle();
                break;
                // ----------------------------------------------------------
                // INVD
                // ----------------------------------------------------------
            case 0x08:
                if (protectedPrivilegedInstructionDenied()) {
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                cycle();
                break;
                // ----------------------------------------------------------
                // WBINVD
                // ----------------------------------------------------------
            case 0x09:
                if (protectedPrivilegedInstructionDenied()) {
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                cycle();
                break;
                // ----------------------------------------------------------
                // MOV r32, CRn
                // ----------------------------------------------------------
            case 0x20:
                if (protectedPrivilegedInstructionDenied()) {
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                decodeModRM();
                switch (modrmReg) {
                    case 0:
                        setReg32(modrmRM, cr0);
                        break;
                    case 2:
                        setReg32(modrmRM, cr2);
                        break;
                    case 3:
                        setReg32(modrmRM, cr3);
                        break;
                    case 4:
                        if (!supports486Extensions()) throw new CpuException(EXC_INVALID_OPCODE);
                        setReg32(modrmRM, cr4);
                        break;
                    default:
                        throw new CpuException(EXC_INVALID_OPCODE);
                }
                cycle();
                break;
                // ----------------------------------------------------------
                // MOV r32, DRn
                // ----------------------------------------------------------
            case 0x21:
                if (protectedPrivilegedInstructionDenied()) {
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                decodeModRM();
                debugRegisterAccess();
                switch (modrmReg) {
                    case 0:
                        setReg32(modrmRM, dr0);
                        break;
                    case 1:
                        setReg32(modrmRM, dr1);
                        break;
                    case 2:
                        setReg32(modrmRM, dr2);
                        break;
                    case 3:
                        setReg32(modrmRM, dr3);
                        break;
                    case 4:
                        if ((cr4 & CR4_DE) != 0) {
                            throw new CpuException(EXC_INVALID_OPCODE);
                        }
                        setReg32(modrmRM, dr6);
                        break;
                    case 5:
                        if ((cr4 & CR4_DE) != 0) {
                            throw new CpuException(EXC_INVALID_OPCODE);
                        }
                        setReg32(modrmRM, dr7);
                        break;
                    case 6:
                        setReg32(modrmRM, dr6);
                        break;
                    case 7:
                        setReg32(modrmRM, dr7);
                        break;
                    default:
                        throw new CpuException(EXC_INVALID_OPCODE);
                }
                cycle();
                break;
                // ----------------------------------------------------------
                // MOV CRn, r32
                // ----------------------------------------------------------
            case 0x22:
                {
                    if (protectedPrivilegedInstructionDenied()) {
                        throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                    }
                    decodeModRM();
                    int val = getReg32(modrmRM);
                    switch (modrmReg) {
                        case 0:
                            {
                                // Wie in der Referenz: PG ohne PE ist unzulaessig.
                                if (((val & CR0_PG) != 0) && ((val & CR0_PE) == 0)) {
                                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                                }
                                int oldCR0 = cr0;
                                boolean oldPE = (oldCR0 & CR0_PE) != 0;
                                cr0 = normalizeControlRegister0(val);
                                inProtectedMode = (cr0 & CR0_PE) != 0;
                                pagingEnabled = (cr0 & CR0_PG) != 0;
                                if (!oldPE && inProtectedMode) {
                                    enterProtectedModeFromRealMode();
                                }

                                // modCPU-Kompatibilitaet: beim Verlassen des Protected
                                // Mode wird die Instruktions-/Adress-Defaultbreite sofort
                                // wieder 16 Bit. DOS-Extender erwarten genau dieses
                                // Verhalten fuer das direkt folgende Real-Mode-Far-Jump.
                                if (oldPE && !inProtectedMode) {
                                    defaultOperandSize32 = false;
                                    defaultAddressSize32 = false;
                                    stackSize32 = false;
                                }

                                if (((oldCR0 ^ cr0) & (CR0_PE | CR0_PG | CR0_WP)) != 0) {
                                    flushTLB();
                                }
                                break;
                            }
                        case 2:
                            cr2 = val;
                            break;
                        case 3:
                            cr3 = normalizeControlRegister3(val);
                            flushTLB();
                            break;
                        case 4:
                            if (!supports486Extensions())
                                throw new CpuException(EXC_INVALID_OPCODE);
                            setCR4(val);
                            break;
                        default:
                            throw new CpuException(EXC_INVALID_OPCODE);
                    }
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // MOV DRn, r32
                // ----------------------------------------------------------
            case 0x23:
                if (protectedPrivilegedInstructionDenied()) {
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                decodeModRM();
                debugRegisterAccess();
                switch (modrmReg) {
                    case 0:
                        dr0 = getReg32(modrmRM);
                        break;
                    case 1:
                        dr1 = getReg32(modrmRM);
                        break;
                    case 2:
                        dr2 = getReg32(modrmRM);
                        break;
                    case 3:
                        dr3 = getReg32(modrmRM);
                        break;
                    case 4:
                        if ((cr4 & CR4_DE) != 0) {
                            throw new CpuException(EXC_INVALID_OPCODE);
                        }
                        dr6 = normalizeDR6(getReg32(modrmRM));
                        break;
                    case 5:
                        if ((cr4 & CR4_DE) != 0) {
                            throw new CpuException(EXC_INVALID_OPCODE);
                        }
                        dr7 = normalizeDR7(getReg32(modrmRM));
                        break;
                    case 6:
                        dr6 = normalizeDR6(getReg32(modrmRM));
                        break;
                    case 7:
                        dr7 = normalizeDR7(getReg32(modrmRM));
                        break;
                    default:
                        throw new CpuException(EXC_INVALID_OPCODE);
                }
                cycle();
                break;
                // 386 TLB test registers; 486 cache-test registers are a separate model.
            case 0x24:
            case 0x26:
                if (!supportsTlbTestRegisters()) throw new CpuException(EXC_INVALID_OPCODE);
                if (protectedPrivilegedInstructionDenied())
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                decodeModRM();
                if (modrmMod != 3 || (modrmReg != 6 && modrmReg != 7))
                    throw new CpuException(EXC_INVALID_OPCODE);
                if (op2 == 0x24) setReg32(modrmRM, readTestRegister(modrmReg));
                else writeTestRegister(modrmReg, getReg32(modrmRM));
                cycle(9); // three opcode/ModRM bytes already consumed three clocks
                break;
                // ----------------------------------------------------------
                // WRMSR – stub (Pentium+, für 486 nicht relevant)
                // ----------------------------------------------------------
            case 0x30:
                if (protectedPrivilegedInstructionDenied()) {
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                cycle();
                break;
                // ----------------------------------------------------------
                // RDTSC
                // ----------------------------------------------------------
            case 0x31:
                {
                    // Der Referenz-Core bietet RDTSC an und CPUID meldet TSC.
                    // Windows 95 nutzt diese Kombination fuer Timing/CPU-Erkennung;
                    // CPUID.TSC zu melden, aber RDTSC mit #UD zu beantworten, kann
                    // VMM/VxD-Initialisierung stoeren.
                    long tsc = cycles;
                    eax = (int) tsc;
                    edx = (int) (tsc >>> 32);
                    cycle();
                    break;
                }
                // ----------------------------------------------------------
                // RDMSR – stub
                // ----------------------------------------------------------
            case 0x32:
                if (protectedPrivilegedInstructionDenied()) {
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                eax = 0;
                edx = 0;
                cycle();
                break;
                // ----------------------------------------------------------
                // Jcc near (0F 80-8F)
                // ----------------------------------------------------------
            case 0x80:
                jccNear(of());
                break;
            case 0x81:
                jccNear(!of());
                break;
            case 0x82:
                jccNear(cf());
                break;
            case 0x83:
                jccNear(!cf());
                break;
            case 0x84:
                jccNear(zf());
                break;
            case 0x85:
                jccNear(!zf());
                break;
            case 0x86:
                jccNear(cf() || zf());
                break;
            case 0x87:
                jccNear(!cf() && !zf());
                break;
            case 0x88:
                jccNear(sf());
                break;
            case 0x89:
                jccNear(!sf());
                break;
            case 0x8A:
                jccNear(pf());
                break;
            case 0x8B:
                jccNear(!pf());
                break;
            case 0x8C:
                jccNear(sf() != of());
                break;
            case 0x8D:
                jccNear(sf() == of());
                break;
            case 0x8E:
                jccNear(zf() || (sf() != of()));
                break;
            case 0x8F:
                jccNear(!zf() && (sf() == of()));
                break;
                // ----------------------------------------------------------
                // SETcc (0F 90-9F)
                // ----------------------------------------------------------
            case 0x90:
                setCC(of());
                break;
            case 0x91:
                setCC(!of());
                break;
            case 0x92:
                setCC(cf());
                break;
            case 0x93:
                setCC(!cf());
                break;
            case 0x94:
                setCC(zf());
                break;
            case 0x95:
                setCC(!zf());
                break;
            case 0x96:
                setCC(cf() || zf());
                break;
            case 0x97:
                setCC(!cf() && !zf());
                break;
            case 0x98:
                setCC(sf());
                break;
            case 0x99:
                setCC(!sf());
                break;
            case 0x9A:
                setCC(pf());
                break;
            case 0x9B:
                setCC(!pf());
                break;
            case 0x9C:
                setCC(sf() != of());
                break;
            case 0x9D:
                setCC(sf() == of());
                break;
            case 0x9E:
                setCC(zf() || (sf() != of()));
                break;
            case 0x9F:
                setCC(!zf() && (sf() == of()));
                break;
                // ----------------------------------------------------------
                // PUSH FS / POP FS
                // ----------------------------------------------------------
            case 0xA0:
                pushVal(fs);
                cycle();
                break;
            case 0xA1:
                loadSegReg(SEG_FS, popVal());
                cycle();
                break;
                // ----------------------------------------------------------
                // CPUID
                // ----------------------------------------------------------
            case 0xA2:
                opCPUID();
                break;
                // ----------------------------------------------------------
                // BT r/m, r
                // ----------------------------------------------------------
            case 0xA3:
                opBT();
                break;
                // ----------------------------------------------------------
                // SHLD imm/CL
                // ----------------------------------------------------------
            case 0xA4:
                opSHLD(false);
                break;
            case 0xA5:
                opSHLD(true);
                break;
                // ----------------------------------------------------------
                // PUSH GS / POP GS
                // ----------------------------------------------------------
            case 0xA8:
                pushVal(gs);
                cycle();
                break;
            case 0xA9:
                loadSegReg(SEG_GS, popVal());
                cycle();
                break;
                // ----------------------------------------------------------
                // BTS r/m, r
                // ----------------------------------------------------------
            case 0xAB:
                opBTS();
                break;
                // ----------------------------------------------------------
                // SHRD imm/CL
                // ----------------------------------------------------------
            case 0xAC:
                opSHRD(false);
                break;
            case 0xAD:
                opSHRD(true);
                break;
                // ----------------------------------------------------------
                // IMUL r, r/m
                // ----------------------------------------------------------
            case 0xAF:
                opIMUL2();
                break;
                // ----------------------------------------------------------
                // CMPXCHG r/m8, r8 / r/m16/32, r16/32
                // ----------------------------------------------------------
            case 0xB0:
                opCMPXCHG8();
                break;
            case 0xB1:
                opCMPXCHG();
                break;
                // ----------------------------------------------------------
                // LSS / LFS / LGS
                // ----------------------------------------------------------
            case 0xB2:
                opLoadFarPointer(SEG_SS);
                break;
            case 0xB3:
                opBTR();
                break;
            case 0xB4:
                opLoadFarPointer(SEG_FS);
                break;
            case 0xB5:
                opLoadFarPointer(SEG_GS);
                break;
                // ----------------------------------------------------------
                // MOVZX r16/32, r/m8
                // ----------------------------------------------------------
            case 0xB6:
                decodeModRM();
                if (operandSize32) setReg32(modrmReg, readRM8());
                else setReg16(modrmReg, readRM8());
                cycle();
                break;
                // ----------------------------------------------------------
                // MOVZX r16/32, r/m16
                // ----------------------------------------------------------
            case 0xB7:
                decodeModRM();
                if (operandSize32) setReg32(modrmReg, readRM16());
                else setReg16(modrmReg, readRM16());
                cycle();
                break;
                // ----------------------------------------------------------
                // Group 8 (BT/BTS/BTR/BTC imm)
                // ----------------------------------------------------------
            case 0xBA:
                opGroup8();
                break;
                // ----------------------------------------------------------
                // BTC r/m, r
                // ----------------------------------------------------------
            case 0xBB:
                opBTC();
                break;
                // ----------------------------------------------------------
                // BSF / BSR
                // ----------------------------------------------------------
            case 0xBC:
                opBSF();
                break;
            case 0xBD:
                opBSR();
                break;
                // ----------------------------------------------------------
                // MOVSX r16/32, r/m8
                // ----------------------------------------------------------
            case 0xBE:
                decodeModRM();
                if (operandSize32) setReg32(modrmReg, (byte) readRM8());
                else setReg16(modrmReg, ((byte) readRM8()) & 0xFFFF);
                cycle();
                break;
                // ----------------------------------------------------------
                // MOVSX r32, r/m16
                // ----------------------------------------------------------
            case 0xBF:
                decodeModRM();
                if (operandSize32) setReg32(modrmReg, (short) readRM16());
                else setReg16(modrmReg, readRM16());
                cycle();
                break;
                // ----------------------------------------------------------
                // XADD
                // ----------------------------------------------------------
            case 0xC0:
                opXADD8();
                break;
            case 0xC1:
                opXADD();
                break;
                // ----------------------------------------------------------
                // CMPXCHG8B – auf dem 486 nicht vorhanden (#UD)
                // ----------------------------------------------------------
            case 0xC7:
                throw new CpuException(EXC_INVALID_OPCODE);
                // ----------------------------------------------------------
                // BSWAP (0F C8-CF)
                // ----------------------------------------------------------
            case 0xC8:
            case 0xC9:
            case 0xCA:
            case 0xCB:
            case 0xCC:
            case 0xCD:
            case 0xCE:
            case 0xCF:
                {
                    int idx = op2 & 7;
                    int val = getReg32(idx);
                    val =
                            (val >>> 24)
                                    | ((val >>> 8) & 0xFF00)
                                    | ((val << 8) & 0xFF0000)
                                    | (val << 24);
                    setReg32(idx, val);
                    cycle();
                    break;
                }
            default:
                throw new CpuException(EXC_INVALID_OPCODE);
        }
    }

    /* ====================================================================
     *  Sprung-Hilfen
     * ==================================================================== */
    protected boolean use486RegisterIncDecTiming() {
        return false;
    }

    protected boolean use486ShortBranchTiming() {
        return false;
    }

    protected void jccShort(boolean cond) {
        if (!cond && use486ShortBranchTiming()) {
            // A not-taken short branch costs one cycle, already charged
            // by the opcode fetch. Still fetch the displacement for faults.
            fetchInstructionByte(false);
            return;
        }
        int offset = (byte) fetchByte();
        if (cond) {
            eip = operandSize32 ? (eip + offset) : ((eip + offset) & 0xFFFF);
        }
        cycle();
    }

    protected void jccNear(boolean cond) {
        int offset = operandSize32 ? fetchDword() : (short) fetchWord();
        if (cond) {
            eip = operandSize32 ? (eip + offset) : ((eip + offset) & 0xFFFF);
        }
        cycle();
    }

    protected void setCC(boolean cond) {
        decodeModRM();
        writeRM8(cond ? 1 : 0);
        cycle();
    }

    /* ====================================================================
     *  Shift / Rotate (8 Bit)
     * ==================================================================== */
    protected int shiftRotate8(int op, int val, int count) {
        if (count == 0) return val;
        val &= 0xFF;
        int result = val;
        switch (op) {
            case 0:
                { // ROL
                    int c = count & 7;
                    if (c == 0) {
                        setCF((val & 1) != 0);
                    } else {
                        result = ((val << c) | (val >> (8 - c))) & 0xFF;
                        setCF((result & 1) != 0);
                    }
                    if (count == 1) {
                        setOF(((result >> 7) ^ (result & 1)) != 0);
                    }
                    break;
                }
            case 1:
                { // ROR
                    int c = count & 7;
                    if (c == 0) {
                        setCF((val & 0x80) != 0);
                    } else {
                        result = ((val >> c) | (val << (8 - c))) & 0xFF;
                        setCF((result & 0x80) != 0);
                    }
                    if (count == 1) {
                        setOF(((result >> 7) ^ ((result >> 6) & 1)) != 0);
                    }
                    break;
                }
            case 2:
                { // RCL
                    int c = count % 9;
                    if (c == 0) break;
                    int combined = val | (cf() ? 0x100 : 0);
                    int r = ((combined << c) | (combined >> (9 - c)));
                    result = r & 0xFF;
                    setCF((r & 0x100) != 0);
                    if (count == 1) {
                        setOF(((result >> 7) != 0) ^ cf());
                    }
                    break;
                }
            case 3:
                { // RCR
                    int c = count % 9;
                    if (c == 0) break;
                    int combined = val | (cf() ? 0x100 : 0);
                    int r = (combined >> c) | (combined << (9 - c));
                    result = r & 0xFF;
                    setCF((r & 0x100) != 0);
                    if (count == 1) {
                        setOF(((result >> 7) ^ ((result >> 6) & 1)) != 0);
                    }
                    break;
                }
            case 4:
            case 6:
                { // SHL/SAL
                    if (count >= 8) {
                        setCF(count == 8 && (val & 1) != 0);
                        result = 0;
                    } else {
                        result = (val << count) & 0xFF;
                        setCF((val & (1 << (8 - count))) != 0);
                    }
                    if (count == 1) {
                        setOF(((result & 0x80) != 0) != cf());
                    }
                    setSF((result & 0x80) != 0);
                    setZF(result == 0);
                    setPF(PARITY[result]);
                    break;
                }
            case 5:
                { // SHR
                    if (count >= 8) {
                        setCF(count == 8 && (val & 0x80) != 0);
                        result = 0;
                    } else {
                        result = val >>> count;
                        setCF((val & (1 << (count - 1))) != 0);
                    }
                    if (count == 1) {
                        setOF((val & 0x80) != 0);
                    }
                    setSF((result & 0x80) != 0);
                    setZF(result == 0);
                    setPF(PARITY[result]);
                    break;
                }
            case 7:
                { // SAR
                    int signed = (byte) val;
                    if (count >= 8) {
                        result = (signed < 0) ? 0xFF : 0;
                        setCF(signed < 0);
                    } else {
                        result = (signed >> count) & 0xFF;
                        setCF((val & (1 << (count - 1))) != 0);
                    }
                    if (count == 1) {
                        setOF(false);
                    }
                    setSF((result & 0x80) != 0);
                    setZF(result == 0);
                    setPF(PARITY[result]);
                    break;
                }
        }
        return result & 0xFF;
    }

    /* ====================================================================
     *  Shift / Rotate (16 Bit)
     * ==================================================================== */
    protected int shiftRotate16(int op, int val, int count) {
        if (count == 0) return val;
        val &= 0xFFFF;
        int result = val;
        switch (op) {
            case 0:
                { // ROL
                    int c = count & 15;
                    if (c == 0) {
                        setCF((val & 1) != 0);
                    } else {
                        result = ((val << c) | (val >> (16 - c))) & 0xFFFF;
                        setCF((result & 1) != 0);
                    }
                    if (count == 1) {
                        setOF(((result >> 15) ^ (result & 1)) != 0);
                    }
                    break;
                }
            case 1:
                { // ROR
                    int c = count & 15;
                    if (c == 0) {
                        setCF((val & 0x8000) != 0);
                    } else {
                        result = ((val >> c) | (val << (16 - c))) & 0xFFFF;
                        setCF((result & 0x8000) != 0);
                    }
                    if (count == 1) {
                        setOF(((result >> 15) ^ ((result >> 14) & 1)) != 0);
                    }
                    break;
                }
            case 2:
                { // RCL
                    int c = count % 17;
                    if (c == 0) break;
                    long combined = val | (cf() ? 0x10000L : 0);
                    long r = (combined << c) | (combined >> (17 - c));
                    result = (int) (r & 0xFFFF);
                    setCF((r & 0x10000L) != 0);
                    if (count == 1) {
                        setOF(((result >> 15) != 0) ^ cf());
                    }
                    break;
                }
            case 3:
                { // RCR
                    int c = count % 17;
                    if (c == 0) break;
                    long combined = val | (cf() ? 0x10000L : 0);
                    long r = (combined >> c) | (combined << (17 - c));
                    result = (int) (r & 0xFFFF);
                    setCF((r & 0x10000L) != 0);
                    if (count == 1) {
                        setOF(((result >> 15) ^ ((result >> 14) & 1)) != 0);
                    }
                    break;
                }
            case 4:
            case 6:
                { // SHL
                    if (count >= 16) {
                        setCF(count == 16 && (val & 1) != 0);
                        result = 0;
                    } else {
                        result = (val << count) & 0xFFFF;
                        setCF((val & (1 << (16 - count))) != 0);
                    }
                    if (count == 1) {
                        setOF(((result & 0x8000) != 0) != cf());
                    }
                    setSF((result & 0x8000) != 0);
                    setZF(result == 0);
                    setPF(PARITY[result & 0xFF]);
                    break;
                }
            case 5:
                { // SHR
                    if (count >= 16) {
                        setCF(count == 16 && (val & 0x8000) != 0);
                        result = 0;
                    } else {
                        result = val >>> count;
                        setCF((val & (1 << (count - 1))) != 0);
                    }
                    if (count == 1) {
                        setOF((val & 0x8000) != 0);
                    }
                    setSF((result & 0x8000) != 0);
                    setZF(result == 0);
                    setPF(PARITY[result & 0xFF]);
                    break;
                }
            case 7:
                { // SAR
                    int signed = (short) val;
                    if (count >= 16) {
                        result = (signed < 0) ? 0xFFFF : 0;
                        setCF(signed < 0);
                    } else {
                        result = (signed >> count) & 0xFFFF;
                        setCF((val & (1 << (count - 1))) != 0);
                    }
                    if (count == 1) {
                        setOF(false);
                    }
                    setSF((result & 0x8000) != 0);
                    setZF(result == 0);
                    setPF(PARITY[result & 0xFF]);
                    break;
                }
        }
        return result & 0xFFFF;
    }

    /* ====================================================================
     *  Shift / Rotate (32 Bit)
     * ==================================================================== */
    protected int shiftRotate32(int op, int val, int count) {
        if (count == 0) return val;
        int result = val;
        switch (op) {
            case 0:
                { // ROL
                    result = (val << count) | (val >>> (32 - count));
                    setCF((result & 1) != 0);
                    if (count == 1) {
                        setOF(((result >>> 31) ^ (result & 1)) != 0);
                    }
                    break;
                }
            case 1:
                { // ROR
                    result = (val >>> count) | (val << (32 - count));
                    setCF((result & 0x80000000) != 0);
                    if (count == 1) {
                        setOF(((result >>> 31) ^ ((result >>> 30) & 1)) != 0);
                    }
                    break;
                }
            case 2:
                { // RCL
                    if (count == 1) {
                        boolean oldCF = cf();
                        setCF((val & 0x80000000) != 0);
                        result = (val << 1) | (oldCF ? 1 : 0);
                        setOF(((result >>> 31) != 0) ^ cf());
                    } else {
                        long v = (val & 0xFFFFFFFFL) | (cf() ? 0x100000000L : 0);
                        // Rotate the carry and operand as a single 33-bit ring.
                        v = ((v << count) | (v >>> (33 - count))) & 0x1FFFFFFFFL;
                        result = (int) (v & 0xFFFFFFFF);
                        setCF((v & 0x100000000L) != 0);
                    }
                    break;
                }
            case 3:
                { // RCR
                    if (count == 1) {
                        boolean oldCF = cf();
                        setCF((val & 1) != 0);
                        result = (val >>> 1) | (oldCF ? 0x80000000 : 0);
                        setOF(((result >>> 31) ^ ((result >>> 30) & 1)) != 0);
                    } else {
                        long v = (val & 0xFFFFFFFFL) | (cf() ? 0x100000000L : 0);
                        // Rotate the carry and operand as a single 33-bit ring.
                        v = ((v >>> count) | (v << (33 - count))) & 0x1FFFFFFFFL;
                        result = (int) (v & 0xFFFFFFFF);
                        setCF((v & 0x100000000L) != 0);
                    }
                    break;
                }
            case 4:
            case 6:
                { // SHL
                    if (count >= 32) {
                        setCF(false);
                        result = 0;
                    } else {
                        setCF((val & (1 << (32 - count))) != 0);
                        result = val << count;
                    }
                    if (count == 1) {
                        setOF(((result & 0x80000000) != 0) != cf());
                    }
                    setSF((result & 0x80000000) != 0);
                    setZF(result == 0);
                    setPF(PARITY[result & 0xFF]);
                    break;
                }
            case 5:
                { // SHR
                    if (count >= 32) {
                        setCF(false);
                        result = 0;
                    } else {
                        setCF((val & (1 << (count - 1))) != 0);
                        result = val >>> count;
                    }
                    if (count == 1) {
                        setOF((val & 0x80000000) != 0);
                    }
                    setSF((result & 0x80000000) != 0);
                    setZF(result == 0);
                    setPF(PARITY[result & 0xFF]);
                    break;
                }
            case 7:
                { // SAR
                    if (count >= 32) {
                        setCF((val & 0x80000000) != 0);
                        result = (val >> 31);
                    } else {
                        setCF((val & (1 << (count - 1))) != 0);
                        result = val >> count;
                    }
                    if (count == 1) {
                        setOF(false);
                    }
                    setSF((result & 0x80000000) != 0);
                    setZF(result == 0);
                    setPF(PARITY[result & 0xFF]);
                    break;
                }
        }
        return result;
    }

    /* ====================================================================
     *  Group 3 (Byte)
     * ==================================================================== */
    protected void opGroup3_8() {
        decodeModRM();
        int val = readRM8();
        switch (modrmReg) {
            case 0:
            case 1:
                setFlagsLogic8(val & fetchByte());
                break;
            case 2:
                writeRM8((~val) & 0xFF);
                break;
            case 3:
                {
                    int result = (0 - val) & 0xFF;
                    setFlagsSub8(0, val, 0 - val);
                    setCF(val != 0);
                    writeRM8(result);
                    break;
                }
            case 4:
                {
                    int result = (eax & 0xFF) * val;
                    eax = (eax & 0xFFFF0000) | (result & 0xFFFF);
                    boolean over = (result & 0xFF00) != 0;
                    setCF(over);
                    setOF(over);
                    break;
                }
            case 5:
                {
                    int result = ((byte) (eax & 0xFF)) * ((byte) val);
                    eax = (eax & 0xFFFF0000) | (result & 0xFFFF);
                    boolean over = (result != (byte) result);
                    setCF(over);
                    setOF(over);
                    break;
                }
            case 6:
                {
                    int dividend = eax & 0xFFFF;
                    if (val == 0) throw new CpuException(EXC_DIVIDE_ERROR);
                    int quot = Integer.divideUnsigned(dividend, val);
                    int rem = Integer.remainderUnsigned(dividend, val);
                    if (quot > 0xFF) throw new CpuException(EXC_DIVIDE_ERROR);
                    eax = (eax & 0xFFFF0000) | ((rem & 0xFF) << 8) | (quot & 0xFF);
                    break;
                }
            case 7:
                {
                    int dividend = (short) (eax & 0xFFFF);
                    int divisor = (byte) val;
                    if (divisor == 0) throw new CpuException(EXC_DIVIDE_ERROR);
                    int quot = dividend / divisor;
                    int rem = dividend % divisor;
                    if (quot > 127 || quot < -128) throw new CpuException(EXC_DIVIDE_ERROR);
                    eax = (eax & 0xFFFF0000) | ((rem & 0xFF) << 8) | (quot & 0xFF);
                    break;
                }
        }
        cycle();
    }

    /* ====================================================================
     *  Group 3 (Word/Dword)
     * ==================================================================== */
    protected void opGroup3_16_32() {
        decodeModRM();
        if (operandSize32) {
            int val = readRM32();
            switch (modrmReg) {
                case 0:
                case 1:
                    setFlagsLogic32(val & fetchDword());
                    break;
                case 2:
                    writeRM32(~val);
                    break;
                case 3:
                    {
                        int result = -val;
                        setFlagsSub32(0, val, result);
                        setCF(val != 0);
                        writeRM32(result);
                        break;
                    }
                case 4:
                    {
                        long result = (eax & 0xFFFFFFFFL) * (val & 0xFFFFFFFFL);
                        eax = (int) result;
                        edx = (int) (result >> 32);
                        boolean over = edx != 0;
                        setCF(over);
                        setOF(over);
                        break;
                    }
                case 5:
                    {
                        long result = (long) eax * (long) val;
                        eax = (int) result;
                        edx = (int) (result >> 32);
                        boolean over = (result != (int) result);
                        setCF(over);
                        setOF(over);
                        break;
                    }
                case 6:
                    {
                        long dividend = ((edx & 0xFFFFFFFFL) << 32) | (eax & 0xFFFFFFFFL);
                        long divisor = val & 0xFFFFFFFFL;
                        // A quotient fits 32 bits iff the high dividend is below
                        // the divisor. A signed long comparison of the quotient
                        // misses overflows whose unsigned bit 63 is set.
                        if (divisor == 0 || (edx & 0xFFFFFFFFL) >= divisor)
                            throw new CpuException(EXC_DIVIDE_ERROR);
                        long quot = Long.divideUnsigned(dividend, divisor);
                        long rem = Long.remainderUnsigned(dividend, divisor);
                        if (quot > 0xFFFFFFFFL) throw new CpuException(EXC_DIVIDE_ERROR);
                        eax = (int) quot;
                        edx = (int) rem;
                        break;
                    }
                case 7:
                    {
                        long dividend = ((long) edx << 32) | (eax & 0xFFFFFFFFL);
                        if (val == 0) throw new CpuException(EXC_DIVIDE_ERROR);
                        long quot = dividend / val;
                        long rem = dividend % val;
                        if (quot > Integer.MAX_VALUE || quot < Integer.MIN_VALUE) {
                            throw new CpuException(EXC_DIVIDE_ERROR);
                        }
                        eax = (int) quot;
                        edx = (int) rem;
                        break;
                    }
            }
        } else {
            int val = readRM16();
            switch (modrmReg) {
                case 0:
                case 1:
                    setFlagsLogic16(val & fetchWord());
                    break;
                case 2:
                    writeRM16((~val) & 0xFFFF);
                    break;
                case 3:
                    {
                        int result = (0 - val) & 0xFFFF;
                        setFlagsSub16(0, val, 0 - val);
                        setCF(val != 0);
                        writeRM16(result);
                        break;
                    }
                case 4:
                    {
                        int result = (eax & 0xFFFF) * val;
                        eax = (eax & 0xFFFF0000) | (result & 0xFFFF);
                        edx = (edx & 0xFFFF0000) | ((result >> 16) & 0xFFFF);
                        boolean over = (result & 0xFFFF0000) != 0;
                        setCF(over);
                        setOF(over);
                        break;
                    }
                case 5:
                    {
                        int result = ((short) (eax & 0xFFFF)) * ((short) val);
                        eax = (eax & 0xFFFF0000) | (result & 0xFFFF);
                        edx = (edx & 0xFFFF0000) | ((result >> 16) & 0xFFFF);
                        boolean over = (result != (short) result);
                        setCF(over);
                        setOF(over);
                        break;
                    }
                case 6:
                    {
                        long dividend = ((edx & 0xFFFFL) << 16) | (eax & 0xFFFFL);
                        if (val == 0) throw new CpuException(EXC_DIVIDE_ERROR);
                        long quot = Long.divideUnsigned(dividend, val & 0xFFFFL);
                        long rem = Long.remainderUnsigned(dividend, val & 0xFFFFL);
                        if (quot > 0xFFFFL) throw new CpuException(EXC_DIVIDE_ERROR);
                        eax = (eax & 0xFFFF0000) | ((int) quot & 0xFFFF);
                        edx = (edx & 0xFFFF0000) | ((int) rem & 0xFFFF);
                        break;
                    }
                case 7:
                    {
                        int dividend = ((edx & 0xFFFF) << 16) | (eax & 0xFFFF);
                        int divisor = (short) val;
                        if (divisor == 0) throw new CpuException(EXC_DIVIDE_ERROR);
                        int quot = dividend / divisor;
                        int rem = dividend % divisor;
                        if (quot > 32767 || quot < -32768) {
                            throw new CpuException(EXC_DIVIDE_ERROR);
                        }
                        eax = (eax & 0xFFFF0000) | (quot & 0xFFFF);
                        edx = (edx & 0xFFFF0000) | (rem & 0xFFFF);
                        break;
                    }
            }
        }
        cycle();
    }

    /* ====================================================================
     *  Group 5
     * ==================================================================== */
    protected void opGroup5() {
        decodeModRM();
        switch (modrmReg) {
            case 0:
                {
                    boolean oldCF = cf();
                    if (operandSize32) {
                        int val = readRM32();
                        int result = val + 1;
                        setFlagsAdd32(val, 1, result);
                        writeRM32(result);
                    } else {
                        int val = readRM16();
                        int result = val + 1;
                        setFlagsAdd16(val, 1, result);
                        writeRM16(result & 0xFFFF);
                    }
                    setCF(oldCF);
                    break;
                }
            case 1:
                {
                    boolean oldCF = cf();
                    if (operandSize32) {
                        int val = readRM32();
                        int result = val - 1;
                        setFlagsSub32(val, 1, result);
                        writeRM32(result);
                    } else {
                        int val = readRM16();
                        int result = val - 1;
                        setFlagsSub16(val, 1, result);
                        writeRM16(result & 0xFFFF);
                    }
                    setCF(oldCF);
                    break;
                }
            case 2:
                {
                    int target = readRMOp();
                    pushVal(eip);
                    eip = operandSize32 ? target : (target & 0xFFFF);
                    break;
                }
            case 3:
                {
                    if (modrmMod == 3) throw new CpuException(EXC_INVALID_OPCODE);
                    int offset, selector;
                    if (operandSize32) {
                        offset = readMem32(modrmSeg, modrmAddr);
                        selector = readMem16(modrmSeg, modrmAddr + 4);
                    } else {
                        offset = readMem16(modrmSeg, modrmAddr);
                        selector = readMem16(modrmSeg, modrmAddr + 2);
                    }
                    if (inProtectedMode && !v86Mode()) {
                        protectedFarTransfer(selector, offset, true);
                    } else {
                        pushVal(cs);
                        pushVal(eip);
                        loadSegReg(SEG_CS, selector);
                        eip = operandSize32 ? offset : (offset & 0xFFFF);
                    }
                    break;
                }
            case 4:
                {
                    int target = readRMOp();
                    eip = operandSize32 ? target : (target & 0xFFFF);
                    break;
                }
            case 5:
                {
                    if (modrmMod == 3) throw new CpuException(EXC_INVALID_OPCODE);
                    int offset, selector;
                    if (operandSize32) {
                        offset = readMem32(modrmSeg, modrmAddr);
                        selector = readMem16(modrmSeg, modrmAddr + 4);
                    } else {
                        offset = readMem16(modrmSeg, modrmAddr);
                        selector = readMem16(modrmSeg, modrmAddr + 2);
                    }
                    if (inProtectedMode && !v86Mode()) {
                        protectedFarTransfer(selector, offset, false);
                    } else {
                        loadSegReg(SEG_CS, selector);
                        eip = operandSize32 ? offset : (offset & 0xFFFF);
                    }
                    break;
                }
            case 6:
                pushVal(readRMOp());
                break;
            default:
                throw new CpuException(EXC_INVALID_OPCODE);
        }
        cycle();
    }

    /* ====================================================================
     *  String-Operationen
     * ==================================================================== */
    private void updateSI(int delta) {
        if (addressSize32) esi += delta;
        else esi = (esi & 0xFFFF0000) | ((esi + delta) & 0xFFFF);
    }

    private void updateDI(int delta) {
        if (addressSize32) edi += delta;
        else edi = (edi & 0xFFFF0000) | ((edi + delta) & 0xFFFF);
    }

    private void updateCX(int newCount) {
        if (addressSize32) ecx = newCount;
        else ecx = (ecx & 0xFFFF0000) | (newCount & 0xFFFF);
    }

    private int getCX() {
        return addressSize32 ? ecx : (ecx & 0xFFFF);
    }

    private boolean shouldYieldRepInstruction(int remainingCount) {
        return remainingCount != 0
                && (debugRepTrapPending()
                        || nmiPending
                        || (irqLine && iflag() && !inhibitInterrupt));
    }

    private void restartRepInstruction() {
        eip = currentInstructionEip;
    }

    private void commitRepProgress(int remainingCount) {
        updateCX(remainingCount);
        repProgressCommitted = true;
    }

    private int getSI() {
        return addressSize32 ? esi : (esi & 0xFFFF);
    }

    private int getDI() {
        return addressSize32 ? edi : (edi & 0xFFFF);
    }

    // --- MOVS ---
    protected void opMOVSB() {
        int srcSeg = getEffectiveSegment();
        int delta = df() ? -1 : 1;
        if (repPrefix || repnePrefix) {
            int count = getCX();
            while (count != 0) {
                writeMem8(SEG_ES, getDI(), readMem8(srcSeg, getSI()));
                updateSI(delta);
                updateDI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(0);
        } else {
            writeMem8(SEG_ES, getDI(), readMem8(srcSeg, getSI()));
            updateSI(delta);
            updateDI(delta);
            cycle();
        }
    }

    protected void opMOVSW() {
        int srcSeg = getEffectiveSegment();
        int delta = df() ? -2 : 2;
        if (repPrefix || repnePrefix) {
            int count = getCX();
            while (count != 0) {
                writeMem16(SEG_ES, getDI(), readMem16(srcSeg, getSI()));
                updateSI(delta);
                updateDI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(0);
        } else {
            writeMem16(SEG_ES, getDI(), readMem16(srcSeg, getSI()));
            updateSI(delta);
            updateDI(delta);
            cycle();
        }
    }

    protected void opMOVSD() {
        int srcSeg = getEffectiveSegment();
        int delta = df() ? -4 : 4;
        if (repPrefix || repnePrefix) {
            int count = getCX();
            while (count != 0) {
                writeMem32(SEG_ES, getDI(), readMem32(srcSeg, getSI()));
                updateSI(delta);
                updateDI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(0);
        } else {
            writeMem32(SEG_ES, getDI(), readMem32(srcSeg, getSI()));
            updateSI(delta);
            updateDI(delta);
            cycle();
        }
    }

    // --- STOS ---
    protected void opSTOSB() {
        int delta = df() ? -1 : 1;
        if (repPrefix || repnePrefix) {
            int count = getCX();
            while (count != 0) {
                writeMem8(SEG_ES, getDI(), eax & 0xFF);
                updateDI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(0);
        } else {
            writeMem8(SEG_ES, getDI(), eax & 0xFF);
            updateDI(delta);
            cycle();
        }
    }

    protected void opSTOSW() {
        int delta = df() ? -2 : 2;
        if (repPrefix || repnePrefix) {
            int count = getCX();
            while (count != 0) {
                writeMem16(SEG_ES, getDI(), eax & 0xFFFF);
                updateDI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(0);
        } else {
            writeMem16(SEG_ES, getDI(), eax & 0xFFFF);
            updateDI(delta);
            cycle();
        }
    }

    protected void opSTOSD() {
        int delta = df() ? -4 : 4;
        if (repPrefix || repnePrefix) {
            int count = getCX();
            while (count != 0) {
                writeMem32(SEG_ES, getDI(), eax);
                updateDI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(0);
        } else {
            writeMem32(SEG_ES, getDI(), eax);
            updateDI(delta);
            cycle();
        }
    }

    // --- LODS ---
    protected void opLODSB() {
        int srcSeg = getEffectiveSegment();
        int delta = df() ? -1 : 1;
        if (repPrefix || repnePrefix) {
            int count = getCX();
            while (count != 0) {
                eax = (eax & 0xFFFFFF00) | readMem8(srcSeg, getSI());
                updateSI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(0);
        } else {
            eax = (eax & 0xFFFFFF00) | readMem8(srcSeg, getSI());
            updateSI(delta);
            cycle();
        }
    }

    protected void opLODSW() {
        int srcSeg = getEffectiveSegment();
        int delta = df() ? -2 : 2;
        if (repPrefix || repnePrefix) {
            int count = getCX();
            while (count != 0) {
                eax = (eax & 0xFFFF0000) | readMem16(srcSeg, getSI());
                updateSI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(0);
        } else {
            eax = (eax & 0xFFFF0000) | readMem16(srcSeg, getSI());
            updateSI(delta);
            cycle();
        }
    }

    protected void opLODSD() {
        int srcSeg = getEffectiveSegment();
        int delta = df() ? -4 : 4;
        if (repPrefix || repnePrefix) {
            int count = getCX();
            while (count != 0) {
                eax = readMem32(srcSeg, getSI());
                updateSI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(0);
        } else {
            eax = readMem32(srcSeg, getSI());
            updateSI(delta);
            cycle();
        }
    }

    // --- CMPS ---
    protected void opCMPSB() {
        int srcSeg = getEffectiveSegment();
        int delta = df() ? -1 : 1;
        if (repPrefix || repnePrefix) {
            boolean repE = repPrefix;
            int count = getCX();
            while (count != 0) {
                int a = readMem8(srcSeg, getSI());
                int b = readMem8(SEG_ES, getDI());
                alu8(7, a, b);
                updateSI(delta);
                updateDI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (repE && !zf()) break;
                if (!repE && zf()) break;
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(count);
        } else {
            int a = readMem8(srcSeg, getSI());
            int b = readMem8(SEG_ES, getDI());
            alu8(7, a, b);
            updateSI(delta);
            updateDI(delta);
            cycle();
        }
    }

    protected void opCMPSW() {
        int srcSeg = getEffectiveSegment();
        int delta = df() ? -2 : 2;
        if (repPrefix || repnePrefix) {
            boolean repE = repPrefix;
            int count = getCX();
            while (count != 0) {
                int a = readMem16(srcSeg, getSI());
                int b = readMem16(SEG_ES, getDI());
                alu16(7, a, b);
                updateSI(delta);
                updateDI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (repE && !zf()) break;
                if (!repE && zf()) break;
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(count);
        } else {
            int a = readMem16(srcSeg, getSI());
            int b = readMem16(SEG_ES, getDI());
            alu16(7, a, b);
            updateSI(delta);
            updateDI(delta);
            cycle();
        }
    }

    protected void opCMPSD() {
        int srcSeg = getEffectiveSegment();
        int delta = df() ? -4 : 4;
        if (repPrefix || repnePrefix) {
            boolean repE = repPrefix;
            int count = getCX();
            while (count != 0) {
                int a = readMem32(srcSeg, getSI());
                int b = readMem32(SEG_ES, getDI());
                alu32(7, a, b);
                updateSI(delta);
                updateDI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (repE && !zf()) break;
                if (!repE && zf()) break;
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(count);
        } else {
            int a = readMem32(srcSeg, getSI());
            int b = readMem32(SEG_ES, getDI());
            alu32(7, a, b);
            updateSI(delta);
            updateDI(delta);
            cycle();
        }
    }

    // --- SCAS ---
    protected void opSCASB() {
        int delta = df() ? -1 : 1;
        if (repPrefix || repnePrefix) {
            boolean repE = repPrefix;
            int count = getCX();
            while (count != 0) {
                int val = readMem8(SEG_ES, getDI());
                alu8(7, eax & 0xFF, val);
                updateDI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (repE && !zf()) break;
                if (!repE && zf()) break;
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(count);
        } else {
            int val = readMem8(SEG_ES, getDI());
            alu8(7, eax & 0xFF, val);
            updateDI(delta);
            cycle();
        }
    }

    protected void opSCASW() {
        int delta = df() ? -2 : 2;
        if (repPrefix || repnePrefix) {
            boolean repE = repPrefix;
            int count = getCX();
            while (count != 0) {
                int val = readMem16(SEG_ES, getDI());
                alu16(7, eax & 0xFFFF, val);
                updateDI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (repE && !zf()) break;
                if (!repE && zf()) break;
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(count);
        } else {
            int val = readMem16(SEG_ES, getDI());
            alu16(7, eax & 0xFFFF, val);
            updateDI(delta);
            cycle();
        }
    }

    protected void opSCASD() {
        int delta = df() ? -4 : 4;
        if (repPrefix || repnePrefix) {
            boolean repE = repPrefix;
            int count = getCX();
            while (count != 0) {
                int val = readMem32(SEG_ES, getDI());
                alu32(7, eax, val);
                updateDI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (repE && !zf()) break;
                if (!repE && zf()) break;
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(count);
        } else {
            int val = readMem32(SEG_ES, getDI());
            alu32(7, eax, val);
            updateDI(delta);
            cycle();
        }
    }

    // --- Port I/O (INS/OUTS) ---
    protected void opINSB() {
        int port = edx & 0xFFFF;
        checkIOPermission(port, 1);
        int delta = df() ? -1 : 1;
        if (repPrefix || repnePrefix) {
            int count = getCX();
            while (count != 0) {
                writeMem8(SEG_ES, getDI(), in(port));
                updateDI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(0);
        } else {
            writeMem8(SEG_ES, getDI(), in(port));
            updateDI(delta);
            cycle();
        }
    }

    protected void opINSW() {
        int port = edx & 0xFFFF;
        checkIOPermission(port, 2);
        int delta = df() ? -2 : 2;
        if (repPrefix || repnePrefix) {
            int count = getCX();
            while (count != 0) {
                writeMem16(SEG_ES, getDI(), in16(port));
                updateDI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(0);
        } else {
            writeMem16(SEG_ES, getDI(), in16(port));
            updateDI(delta);
            cycle();
        }
    }

    protected void opINSD() {
        int port = edx & 0xFFFF;
        checkIOPermission(port, 4);
        int delta = df() ? -4 : 4;
        if (repPrefix || repnePrefix) {
            int count = getCX();
            while (count != 0) {
                writeMem32(SEG_ES, getDI(), in32(port));
                updateDI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(0);
        } else {
            writeMem32(SEG_ES, getDI(), in32(port));
            updateDI(delta);
            cycle();
        }
    }

    protected void opOUTSB() {
        int srcSeg = getEffectiveSegment();
        int port = edx & 0xFFFF;
        checkIOPermission(port, 1);
        int delta = df() ? -1 : 1;
        if (repPrefix || repnePrefix) {
            int count = getCX();
            while (count != 0) {
                out(port, readMem8(srcSeg, getSI()));
                updateSI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(0);
        } else {
            out(port, readMem8(srcSeg, getSI()));
            updateSI(delta);
            cycle();
        }
    }

    protected void opOUTSW() {
        int srcSeg = getEffectiveSegment();
        int port = edx & 0xFFFF;
        checkIOPermission(port, 2);
        int delta = df() ? -2 : 2;
        if (repPrefix || repnePrefix) {
            int count = getCX();
            while (count != 0) {
                out16(port, readMem16(srcSeg, getSI()));
                updateSI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(0);
        } else {
            out16(port, readMem16(srcSeg, getSI()));
            updateSI(delta);
            cycle();
        }
    }

    protected void opOUTSD() {
        int srcSeg = getEffectiveSegment();
        int port = edx & 0xFFFF;
        checkIOPermission(port, 4);
        int delta = df() ? -4 : 4;
        if (repPrefix || repnePrefix) {
            int count = getCX();
            while (count != 0) {
                out32(port, readMem32(srcSeg, getSI()));
                updateSI(delta);
                count--;
                commitRepProgress(count);
                cycle();
                if (shouldYieldRepInstruction(count)) {
                    updateCX(count);
                    restartRepInstruction();
                    return;
                }
            }
            updateCX(0);
        } else {
            out32(port, readMem32(srcSeg, getSI()));
            updateSI(delta);
            cycle();
        }
    }

    /* ====================================================================
     *  BCD-Operationen
     * ==================================================================== */
    protected void opDAA() {
        int al = eax & 0xFF;
        boolean oldCF = cf();
        boolean oldAF = af();
        setCF(false);
        if (((al & 0x0F) > 9) || oldAF) {
            int newAL = al + 6;
            setCF(oldCF || (newAL > 0xFF));
            al = newAL & 0xFF;
            setAF(true);
        } else {
            setAF(false);
        }
        if ((al > 0x99) || oldCF) {
            al = (al + 0x60) & 0xFF;
            setCF(true);
        }
        eax = (eax & 0xFFFFFF00) | al;
        setSF((al & 0x80) != 0);
        setZF(al == 0);
        setPF(PARITY[al]);
        cycle();
    }

    protected void opDAS() {
        int al = eax & 0xFF;
        boolean oldCF = cf();
        boolean oldAF = af();
        setCF(false);
        if (((al & 0x0F) > 9) || oldAF) {
            int newAL = al - 6;
            setCF(oldCF || (newAL < 0));
            al = newAL & 0xFF;
            setAF(true);
        } else {
            setAF(false);
        }
        if ((al > 0x99) || oldCF) {
            al = (al - 0x60) & 0xFF;
            setCF(true);
        }
        eax = (eax & 0xFFFFFF00) | al;
        setSF((al & 0x80) != 0);
        setZF(al == 0);
        setPF(PARITY[al]);
        cycle();
    }

    protected void opAAA() {
        int al = eax & 0x0F;
        int ah = (eax >> 8) & 0xFF;
        if ((al > 9) || af()) {
            al = (al + 6) & 0x0F;
            ah = (ah + 1) & 0xFF;
            setAF(true);
            setCF(true);
        } else {
            setAF(false);
            setCF(false);
        }
        eax = (eax & 0xFFFF0000) | (ah << 8) | al;
        cycle();
    }

    protected void opAAS() {
        int al = eax & 0x0F;
        int ah = (eax >> 8) & 0xFF;
        if ((al > 9) || af()) {
            al = (al - 6) & 0x0F;
            ah = (ah - 1) & 0xFF;
            setAF(true);
            setCF(true);
        } else {
            setAF(false);
            setCF(false);
        }
        eax = (eax & 0xFFFF0000) | (ah << 8) | al;
        cycle();
    }

    protected void opAAM() {
        int base = fetchByte();
        if (base == 0) throw new CpuException(EXC_DIVIDE_ERROR);
        int al = eax & 0xFF;
        int ah = al / base;
        al = al % base;
        eax = (eax & 0xFFFF0000) | ((ah & 0xFF) << 8) | (al & 0xFF);
        setSF((al & 0x80) != 0);
        setZF(al == 0);
        setPF(PARITY[al]);
        cycle();
    }

    protected void opAAD() {
        int base = fetchByte();
        int al = eax & 0xFF;
        int ah = (eax >> 8) & 0xFF;
        al = ((ah * base) + al) & 0xFF;
        eax = (eax & 0xFFFF0000) | al;
        setSF((al & 0x80) != 0);
        setZF(al == 0);
        setPF(PARITY[al]);
        cycle();
    }

    /* ====================================================================
     *  IMUL
     * ==================================================================== */
    protected void opIMUL2() {
        decodeModRM();
        if (operandSize32) {
            long result = (long) getReg32(modrmReg) * (long) readRM32();
            setReg32(modrmReg, (int) result);
            boolean over = result != (int) result;
            setCF(over);
            setOF(over);
        } else {
            int result = (short) getReg16(modrmReg) * (short) readRM16();
            setReg16(modrmReg, result & 0xFFFF);
            boolean over = result != (short) result;
            setCF(over);
            setOF(over);
        }
        cycle();
    }

    protected void opIMUL3(boolean imm8) {
        decodeModRM();
        if (operandSize32) {
            int rm = readRM32();
            int imm = imm8 ? (byte) fetchByte() : fetchDword();
            long result = (long) rm * (long) imm;
            setReg32(modrmReg, (int) result);
            boolean over = result != (int) result;
            setCF(over);
            setOF(over);
        } else {
            int rm = (short) readRM16();
            int imm = imm8 ? (byte) fetchByte() : (short) fetchWord();
            int result = rm * imm;
            setReg16(modrmReg, result & 0xFFFF);
            boolean over = result != (short) result;
            setCF(over);
            setOF(over);
        }
        cycle();
    }

    /* ====================================================================
     *  Stack-Frame (PUSHA/POPA/ENTER/LEAVE)
     * ==================================================================== */
    protected void opPUSHA() {
        int savedESP = operandSize32 ? esp : (esp & 0xFFFF);
        pushVal(getRegOp(0));
        pushVal(getRegOp(1));
        pushVal(getRegOp(2));
        pushVal(getRegOp(3));
        pushVal(savedESP);
        pushVal(getRegOp(5));
        pushVal(getRegOp(6));
        pushVal(getRegOp(7));
        cycle();
    }

    protected void opPOPA() {
        setRegOp(7, popVal());
        setRegOp(6, popVal());
        setRegOp(5, popVal());
        popVal(); // skip SP
        setRegOp(3, popVal());
        setRegOp(2, popVal());
        setRegOp(1, popVal());
        setRegOp(0, popVal());
        cycle();
    }

    protected void opENTER() {
        int size = fetchWord();
        int level = fetchByte() & 0x1F;
        pushVal(operandSize32 ? ebp : (ebp & 0xFFFF));
        int framePtr = operandSize32 ? esp : (esp & 0xFFFF);
        if (level > 0) {
            int tempEbp = operandSize32 ? ebp : (ebp & 0xFFFF);
            for (int i = 1; i < level; i++) {
                if (operandSize32) {
                    tempEbp -= 4;
                    pushVal(readMem32(SEG_SS, tempEbp));
                } else {
                    tempEbp = (tempEbp - 2) & 0xFFFF;
                    pushVal(readMem16(SEG_SS, tempEbp));
                }
            }
            pushVal(framePtr);
        }
        if (operandSize32) {
            ebp = framePtr;
            esp -= size;
        } else {
            ebp = (ebp & 0xFFFF0000) | (framePtr & 0xFFFF);
            esp = (esp & 0xFFFF0000) | ((esp - size) & 0xFFFF);
        }
        cycle();
    }

    protected void opBOUND() {
        decodeModRM();
        if (modrmMod == 3) throw new CpuException(EXC_INVALID_OPCODE);
        if (operandSize32) {
            int val = getReg32(modrmReg);
            int lo = readMem32(modrmSeg, modrmAddr);
            int hi = readMem32(modrmSeg, modrmAddr + 4);
            if (val < lo || val > hi) throw new CpuException(EXC_BOUND);
        } else {
            int val = (short) getReg16(modrmReg);
            int lo = (short) readMem16(modrmSeg, modrmAddr);
            int hi = (short) readMem16(modrmSeg, modrmAddr + 2);
            if (val < lo || val > hi) throw new CpuException(EXC_BOUND);
        }
        cycle();
    }

    protected void opARPL() {
        decodeModRM();
        int dst = readRM16();
        int src = getReg16(modrmReg);
        if ((dst & 3) < (src & 3)) {
            dst = (dst & 0xFFFC) | (src & 3);
            writeRM16(dst);
            setZF(true);
        } else {
            setZF(false);
        }
        cycle();
    }

    protected void opLOOP(boolean wantZF, boolean checkZF) {
        int offset = (byte) fetchByte();
        if (addressSize32) ecx--;
        else ecx = (ecx & 0xFFFF0000) | ((ecx - 1) & 0xFFFF);
        int count = addressSize32 ? ecx : (ecx & 0xFFFF);
        boolean branch = count != 0;
        if (checkZF) {
            branch = branch && (zf() == wantZF);
        }
        if (branch) {
            // The counter width and branch-target width are independent.
            eip = operandSize32 ? (eip + offset) : ((eip + offset) & 0xFFFF);
        }
        cycle();
    }

    private int descriptorAddress(int selector) {
        int index = (selector >>> 3) & 0x1FFF;
        int base = ((selector & 0x04) != 0) ? ldtBase : gdtBase;
        return base + index * 8;
    }

    private void taskSwitchLoadSegmentUnchecked(int segIdx, int selector) {
        selector &= 0xFFFF;
        if ((selector & 0xFFFC) == 0 && segIdx != SEG_CS && segIdx != SEG_SS) {
            switch (segIdx) {
                case SEG_ES:
                    es = 0;
                    esBase = 0;
                    esLimit = 0;
                    esDesc = 0;
                    break;
                case SEG_DS:
                    ds = 0;
                    dsBase = 0;
                    dsLimit = 0;
                    dsDesc = 0;
                    break;
                case SEG_FS:
                    fs = 0;
                    fsBase = 0;
                    fsLimit = 0;
                    fsDesc = 0;
                    break;
                case SEG_GS:
                    gs = 0;
                    gsBase = 0;
                    gsLimit = 0;
                    gsDesc = 0;
                    break;
            }
            return;
        }

        long desc = markDescriptorAccessed(selector, loadDescriptor(selector));
        int base = getDescriptorBase(desc);
        int limit = getDescriptorLimit(desc);
        if ((desc & (1L << 55)) != 0) {
            limit = (limit << 12) | 0xFFF;
        }
        boolean db = (desc & (1L << 54)) != 0;

        switch (segIdx) {
            case SEG_CS:
                cs = selector;
                csBase = base;
                csLimit = limit;
                csDesc = desc;
                defaultOperandSize32 = db;
                defaultAddressSize32 = db;
                cpl = selector & 3;
                break;
            case SEG_SS:
                ss = selector;
                ssBase = base;
                ssLimit = limit;
                ssDesc = desc;
                stackSize32 = db;
                break;
            case SEG_ES:
                es = selector;
                esBase = base;
                esLimit = limit;
                esDesc = desc;
                break;
            case SEG_DS:
                ds = selector;
                dsBase = base;
                dsLimit = limit;
                dsDesc = desc;
                break;
            case SEG_FS:
                fs = selector;
                fsBase = base;
                fsLimit = limit;
                fsDesc = desc;
                break;
            case SEG_GS:
                gs = selector;
                gsBase = base;
                gsLimit = limit;
                gsDesc = desc;
                break;
        }
    }

    /** Minimaler Hardware-Task-Switch (32-bit TSS) fuer Windows 3.x/9x VMM. */
    protected void taskSwitch(int newTssSelector, int reason) {
        newTssSelector &= 0xFFFF;
        if ((newTssSelector & 0xFFFC) == 0 || (newTssSelector & 0x04) != 0) {
            throw new CpuException(EXC_INVALID_TSS, newTssSelector & 0xFFFC);
        }

        int newDescAddr = descriptorAddress(newTssSelector);
        long newDesc = loadDescriptor(newTssSelector);
        int access = (int) ((newDesc >>> 40) & 0xFF);
        int type = access & 0x0F;
        if ((access & 0x80) == 0 || (type != 0x09 && type != 0x0B)) {
            throw new CpuException(EXC_INVALID_TSS, newTssSelector & 0xFFFC);
        }
        if (type != 0x09 && reason != TASK_SWITCH_IRET) {
            throw new CpuException(EXC_GENERAL_PROTECTION, newTssSelector & 0xFFFC);
        }

        int newBase = getDescriptorBase(newDesc);
        int newLimit = getDescriptorLimit(newDesc);
        if ((newDesc & (1L << 55)) != 0) newLimit = (newLimit << 12) | 0xFFF;
        if (newLimit < 0x67) {
            throw new CpuException(EXC_INVALID_TSS, newTssSelector & 0xFFFC);
        }

        boolean nested = (reason == TASK_SWITCH_CALL || reason == TASK_SWITCH_GATE);
        boolean isReturn = reason == TASK_SWITCH_IRET;
        boolean isJump = reason == TASK_SWITCH_JMP;

        if (trBase != 0 && (trType == 9 || trType == 11)) {
            int savedEflags = isReturn ? (eflags & ~FLAG_NT) : eflags;
            writeSystemDword(trBase + 0x20, eip);
            writeSystemDword(trBase + 0x24, savedEflags);
            writeSystemDword(trBase + 0x28, eax);
            writeSystemDword(trBase + 0x2C, ecx);
            writeSystemDword(trBase + 0x30, edx);
            writeSystemDword(trBase + 0x34, ebx);
            writeSystemDword(trBase + 0x38, esp);
            writeSystemDword(trBase + 0x3C, ebp);
            writeSystemDword(trBase + 0x40, esi);
            writeSystemDword(trBase + 0x44, edi);
            writeSystemWord(trBase + 0x48, es);
            writeSystemWord(trBase + 0x4C, cs);
            writeSystemWord(trBase + 0x50, ss);
            writeSystemWord(trBase + 0x54, ds);
            writeSystemWord(trBase + 0x58, fs);
            writeSystemWord(trBase + 0x5C, gs);
            writeSystemDword(trBase + 0x1C, cr3);
            writeSystemWord(trBase + 0x60, ldtSelector);

            int oldDescAddr = descriptorAddress(trSelector);
            int oldAccess = readSystemByte(oldDescAddr + 5);
            if (nested && (oldAccess & 0x0F) == 0x09) {
                writeSystemByte(oldDescAddr + 5, oldAccess | 0x02);
            } else if (isJump && (oldAccess & 0x0F) == 0x0B) {
                writeSystemByte(oldDescAddr + 5, oldAccess & ~0x02);
            } else if (isReturn && (oldAccess & 0x0F) == 0x0B) {
                writeSystemByte(oldDescAddr + 5, oldAccess & ~0x02);
            }
        }

        if (!isReturn && type == 0x09) {
            writeSystemByte(newDescAddr + 5, access | 0x02);
        }
        if (nested) {
            writeSystemWord(newBase, trSelector);
        }

        int newES = readSystemWord(newBase + 0x48) & 0xFFFF;
        int newCS = readSystemWord(newBase + 0x4C) & 0xFFFF;
        int newSS = readSystemWord(newBase + 0x50) & 0xFFFF;
        int newDS = readSystemWord(newBase + 0x54) & 0xFFFF;
        int newFS = readSystemWord(newBase + 0x58) & 0xFFFF;
        int newGS = readSystemWord(newBase + 0x5C) & 0xFFFF;
        int newLDT = readSystemWord(newBase + 0x60) & 0xFFFF;
        int newCR3 = readSystemDword(newBase + 0x1C);
        int newEIP = readSystemDword(newBase + 0x20);
        int newFlags = readSystemDword(newBase + 0x24);

        eax = readSystemDword(newBase + 0x28);
        ecx = readSystemDword(newBase + 0x2C);
        edx = readSystemDword(newBase + 0x30);
        ebx = readSystemDword(newBase + 0x34);
        esp = readSystemDword(newBase + 0x38);
        ebp = readSystemDword(newBase + 0x3C);
        esi = readSystemDword(newBase + 0x40);
        edi = readSystemDword(newBase + 0x44);

        dr7 &= ~0x155;
        debugTaskSwitched = debugKeepResumeFlag = true;
        debugTaskTrapPending = (readSystemWord(newBase + 0x64) & 1) != 0;
        cr0 |= CR0_TS;
        cr3 = normalizeControlRegister3(newCR3);
        flushTLB();
        trSelector = newTssSelector;
        trBase = newBase;
        trLimit = newLimit;
        trDesc = newDesc | (1L << 41);
        trType = type | 0x02;

        eip = newEIP;
        eflags = (newFlags | 0x02);
        if (nested) eflags |= FLAG_NT;
        inProtectedMode = (cr0 & CR0_PE) != 0;
        pagingEnabled = (cr0 & CR0_PG) != 0;

        ldtSelector = newLDT;
        if ((newLDT & 0xFFFC) != 0) {
            long ld = loadGdtDescriptorForSystemSelector(newLDT);
            ldtDesc = ld;
            ldtBase = getDescriptorBase(ld);
            ldtLimit = expandedDescriptorLimit(ld);
        } else {
            ldtDesc = 0;
            ldtBase = 0;
            ldtLimit = 0;
        }

        if ((eflags & FLAG_VM) != 0) {
            cs = newCS;
            csBase = cs << 4;
            csLimit = 0xFFFF;
            csDesc = 0;
            ss = newSS;
            ssBase = ss << 4;
            ssLimit = 0xFFFF;
            ssDesc = 0;
            ds = newDS;
            dsBase = ds << 4;
            dsLimit = 0xFFFF;
            dsDesc = 0;
            es = newES;
            esBase = es << 4;
            esLimit = 0xFFFF;
            esDesc = 0;
            fs = newFS;
            fsBase = fs << 4;
            fsLimit = 0xFFFF;
            fsDesc = 0;
            gs = newGS;
            gsBase = gs << 4;
            gsLimit = 0xFFFF;
            gsDesc = 0;
            cpl = 3;
            defaultOperandSize32 = false;
            defaultAddressSize32 = false;
            stackSize32 = false;
            eip &= 0xFFFF;
        } else {
            loadCodeSegmentProtected(newCS);
            loadSegmentProtected(SEG_SS, newSS);
            stackSize32 = (ssDesc & (1L << 54)) != 0;
            loadSegmentProtected(SEG_DS, newDS);
            loadSegmentProtected(SEG_ES, newES);
            loadSegmentProtected(SEG_FS, newFS);
            loadSegmentProtected(SEG_GS, newGS);
        }
    }

    /**
     * Protected-mode FAR CALL/JMP mit minimaler Call-Gate-Unterstuetzung. Windows 3.x/9x und
     * DPMI/VMM-Code benutzen Call-Gates fuer kontrollierte Ring-Wechsel. Die alte Implementierung
     * behandelte jeden FAR CALL/JMP wie einen direkten Code-Segment-Wechsel; zeigte der Selector
     * auf ein Call-Gate, wurde faelschlich #GP erzeugt. Das kann Windows nach dem Logo einfach nach
     * DOS zurueckfallen lassen.
     */
    protected void protectedFarTransfer(int selector, int offset, boolean isCall) {
        if (TRACE_FAR_TRANSFER) {
            traceFarTransfer("enter", selector, offset, isCall, 0, 0, 0);
        }
        if ((selector & 0xFFFC) == 0) {
            if (TRACE_FAR_TRANSFER) {
                traceFarTransfer("null-selector", selector, offset, isCall, 0, 0, 0);
            }
            throw new CpuException(EXC_GENERAL_PROTECTION, 0);
        }

        long desc = loadDescriptor(selector);
        int access = (int) ((desc >>> 40) & 0xFF);
        boolean present = (access & 0x80) != 0;
        boolean system = (access & 0x10) != 0;
        int type = access & 0x0F;
        int descDPL = (access >>> 5) & 3;
        int rpl = selector & 3;

        if (!present) {
            if (TRACE_FAR_TRANSFER) {
                traceFarTransfer("not-present", selector, offset, isCall, desc, access, type);
            }
            throw new CpuException(EXC_SEGMENT_NOT_PRESENT, selector & 0xFFFC);
        }

        if (!system && type == 0x05) {
            int effectivePrivilege = Math.max(cpl, rpl);
            if (effectivePrivilege > descDPL) {
                if (TRACE_FAR_TRANSFER) {
                    traceFarTransfer("task-gate-dpl", selector, offset, isCall, desc, access, type);
                }
                throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
            }
            int targetSelector = (int) ((desc >>> 16) & 0xFFFF);
            if ((targetSelector & 0xFFFC) == 0) {
                throw new CpuException(EXC_GENERAL_PROTECTION, 0);
            }
            if ((targetSelector & 0x04) != 0) {
                throw new CpuException(EXC_GENERAL_PROTECTION, targetSelector & 0xFFFC);
            }
            taskSwitch(targetSelector, isCall ? TASK_SWITCH_GATE : TASK_SWITCH_JMP);
            return;
        }
        if (!system && (type == 0x09 || type == 0x0B)) {
            int effectivePrivilege = Math.max(cpl, rpl);
            if ((selector & 0x04) != 0) {
                throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
            }
            if (effectivePrivilege > descDPL) {
                throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
            }
            if (type == 0x0B) {
                throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
            }
            taskSwitch(selector, isCall ? TASK_SWITCH_CALL : TASK_SWITCH_JMP);
            return;
        }

        if (!system && (type == 0x04 || type == 0x0C)) {
            if (Math.max(cpl, rpl) > descDPL) {
                throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
            }

            boolean gate32 = type == 0x0C;
            int targetSelector = (int) ((desc >>> 16) & 0xFFFF);
            int targetOffset = (int) ((desc & 0xFFFF) | ((desc >>> 32) & 0xFFFF0000L));
            int paramCount = (int) ((desc >>> 32) & 0x1F);

            long targetDesc = loadDescriptor(targetSelector);
            int targetAccess = (int) ((targetDesc >>> 40) & 0xFF);
            boolean targetPresent = (targetAccess & 0x80) != 0;
            boolean targetSystem = (targetAccess & 0x10) != 0;
            boolean targetCode = (targetAccess & 0x08) != 0;
            boolean targetConforming = (targetAccess & 0x04) != 0;
            int targetDPL = (targetAccess >>> 5) & 3;

            if (!targetPresent) {
                throw new CpuException(EXC_SEGMENT_NOT_PRESENT, targetSelector & 0xFFFC);
            }
            if (!targetSystem || !targetCode) {
                throw new CpuException(EXC_GENERAL_PROTECTION, targetSelector & 0xFFFC);
            }

            if (!targetConforming) {
                if (targetDPL > cpl) {
                    throw new CpuException(EXC_GENERAL_PROTECTION, targetSelector & 0xFFFC);
                }
                if (!isCall && targetDPL != cpl) {
                    // JMP durch Call-Gate darf keinen Privilegwechsel machen.
                    throw new CpuException(EXC_GENERAL_PROTECTION, targetSelector & 0xFFFC);
                }
            }

            int oldCS = cs;
            int oldEIP = eip;
            int oldSS = ss;
            int oldESP = esp;
            boolean oldStack32 = stackSize32;

            if (isCall && !targetConforming && targetDPL < cpl) {
                int paramSize = gate32 ? 4 : 2;
                int[] copiedParams = new int[paramCount];
                int[] newStack = getTSSStack(targetDPL);
                int newSS = newStack[0] & 0xFFFF;
                int newESP = newStack[1];
                if ((newSS & 0xFFFC) == 0) {
                    throw new CpuException(EXC_INVALID_TSS, 0);
                }
                long newSSDesc = loadDescriptor(newSS);
                int newSSAccess = (int) ((newSSDesc >>> 40) & 0xFF);
                if ((newSSAccess & 0x80) == 0) {
                    throw new CpuException(EXC_STACK_FAULT, newSS & 0xFFFC);
                }
                if ((newSSAccess & 0x10) == 0
                        || (newSSAccess & 0x08) != 0
                        || (newSSAccess & 0x02) == 0
                        || ((newSSAccess >>> 5) & 3) != targetDPL
                        || (newSS & 3) != targetDPL) {
                    throw new CpuException(EXC_INVALID_TSS, newSS & 0xFFFC);
                }

                for (int i = 0; i < paramCount; i++) {
                    int paramOffset =
                            oldStack32
                                    ? oldESP + i * paramSize
                                    : ((oldESP + i * paramSize) & 0xFFFF);
                    copiedParams[i] =
                            gate32
                                    ? readMem32(SEG_SS, paramOffset)
                                    : readMem16(SEG_SS, paramOffset);
                }

                newSSDesc = markDescriptorAccessed(newSS, newSSDesc);
                ss = newSS;
                ssBase = getDescriptorBase(newSSDesc);
                ssLimit = getDescriptorLimit(newSSDesc);
                if ((newSSDesc & (1L << 55)) != 0) ssLimit = (ssLimit << 12) | 0xFFF;
                ssDesc = newSSDesc;
                esp = newESP;
                stackSize32 = (newSSDesc & (1L << 54)) != 0;
                cpl = targetDPL;

                if (gate32) {
                    // Intel Stacklayout fuer interprivilege CALL via Call-Gate:
                    //   [new SP+00] return EIP
                    //   [new SP+04] return CS
                    //   [new SP+08] kopierte Parameter
                    //   [...      ] old ESP
                    //   [...      ] old SS
                    push32(oldSS);
                    push32(oldESP);
                    for (int i = paramCount - 1; i >= 0; i--) {
                        push32(copiedParams[i]);
                    }
                    push32(oldCS);
                    push32(oldEIP);
                } else {
                    push16(oldSS);
                    push16(oldESP & 0xFFFF);
                    for (int i = paramCount - 1; i >= 0; i--) {
                        push16(copiedParams[i]);
                    }
                    push16(oldCS);
                    push16(oldEIP & 0xFFFF);
                }
            } else if (isCall) {
                if (gate32) {
                    push32(oldCS);
                    push32(oldEIP);
                } else {
                    push16(oldCS);
                    push16(oldEIP & 0xFFFF);
                }
            }

            loadCodeSegmentProtected(
                    (targetSelector & 0xFFFC) | (targetConforming ? cpl : targetDPL));
            eip = gate32 ? targetOffset : (targetOffset & 0xFFFF);
            return;
        }

        // Direkter FAR CALL/JMP zu Code-Segment.
        boolean directCode = system && (access & 0x08) != 0;
        if (!directCode) {
            if (TRACE_FAR_TRANSFER) {
                traceFarTransfer("not-code", selector, offset, isCall, desc, access, type);
            }
            throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
        }

        boolean directConforming = (access & 0x04) != 0;
        int effectivePrivilege = Math.max(cpl, rpl);
        if (directConforming) {
            if (descDPL > effectivePrivilege) {
                if (TRACE_FAR_TRANSFER) {
                    traceFarTransfer(
                            "conforming-dpl", selector, offset, isCall, desc, access, type);
                }
                throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
            }
        } else {
            if (descDPL != cpl || rpl > cpl) {
                if (TRACE_FAR_TRANSFER) {
                    traceFarTransfer(
                            "nonconforming-dpl", selector, offset, isCall, desc, access, type);
                }
                throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
            }
        }

        int normalizedSelector = (selector & 0xFFFC) | cpl;
        if (isCall) {
            pushVal(cs);
            pushVal(eip);
        }
        loadCodeSegmentProtected(normalizedSelector);
        eip = operandSize32 ? offset : (offset & 0xFFFF);
    }

    private void traceFarTransfer(
            String reason,
            int selector,
            int offset,
            boolean isCall,
            long desc,
            int access,
            int type) {
        int dpl = (access >>> 5) & 3;
        int base = desc == 0 ? 0 : getDescriptorBase(desc);
        int limit = desc == 0 ? 0 : getDescriptorLimit(desc);
        if (desc != 0 && (desc & (1L << 55)) != 0) {
            limit = (limit << 12) | 0xFFF;
        }
        System.err.printf(
                "[I486] far-%s %s sel=%04X off=%08X "
                        + "desc=%016X acc=%02X type=%02X dpl=%d rpl=%d "
                        + "base=%08X limit=%08X cpl=%d cs:eip=%04X:%08X "
                        + "flags=%08X cr0=%08X cr3=%08X pm=%s pg=%s vm=%s%n",
                isCall ? "call" : "jmp",
                reason,
                selector & 0xFFFF,
                offset,
                desc,
                access,
                type,
                dpl,
                selector & 3,
                base,
                limit,
                cpl,
                cs & 0xFFFF,
                eip,
                eflags,
                cr0,
                cr3,
                Boolean.toString(inProtectedMode),
                Boolean.toString(pagingEnabled),
                Boolean.toString(v86Mode()));
    }

    protected void opCALLFar() {
        int newIP = operandSize32 ? fetchDword() : fetchWord();
        int newCS = fetchWord();
        if (inProtectedMode && !v86Mode()) {
            protectedFarTransfer(newCS, newIP, true);
        } else {
            pushVal(cs);
            pushVal(eip);
            loadSegReg(SEG_CS, newCS);
            eip = operandSize32 ? newIP : (newIP & 0xFFFF);
        }
        cycle();
    }

    protected void opLoadFarPointer(int segIdx) {
        decodeModRM();
        if (modrmMod == 3) throw new CpuException(EXC_INVALID_OPCODE);
        if (operandSize32) {
            int offset = readMem32(modrmSeg, modrmAddr);
            int selector = readMem16(modrmSeg, modrmAddr + 4);
            setReg32(modrmReg, offset);
            loadSegReg(segIdx, selector);
        } else {
            int offset = readMem16(modrmSeg, modrmAddr);
            int selector = readMem16(modrmSeg, modrmAddr + 2);
            setReg16(modrmReg, offset);
            loadSegReg(segIdx, selector);
        }
        cycle();
    }

    /* ====================================================================
     *  Bit-Operationen
     * ==================================================================== */
    protected void opBT() {
        decodeModRM();
        if (operandSize32) {
            int bitOffset = getReg32(modrmReg);
            if (modrmMod == 3) {
                int val = getReg32(modrmRM);
                int bit = bitOffset & 31;
                setCF((val & (1 << bit)) != 0);
            } else {
                int bit = bitOffset & 31;
                int byteOffset = (bitOffset >> 5) << 2;
                int val = readMem32(modrmSeg, modrmAddr + byteOffset);
                setCF((val & (1 << bit)) != 0);
            }
        } else {
            int bitOffset = getReg16(modrmReg);
            if (modrmMod == 3) {
                int val = getReg16(modrmRM);
                int bit = bitOffset & 15;
                setCF((val & (1 << bit)) != 0);
            } else {
                int bit = bitOffset & 15;
                int byteOffset = (((short) bitOffset) >> 4) << 1;
                int val = readMem16(modrmSeg, modrmAddr + byteOffset);
                setCF((val & (1 << bit)) != 0);
            }
        }
        cycle();
    }

    protected void opBTS() {
        decodeModRM();
        if (operandSize32) {
            int bitOffset = getReg32(modrmReg);
            if (modrmMod == 3) {
                int val = getReg32(modrmRM);
                int bit = bitOffset & 31;
                setCF((val & (1 << bit)) != 0);
                setReg32(modrmRM, val | (1 << bit));
            } else {
                int bit = bitOffset & 31;
                int byteOffset = (bitOffset >> 5) << 2;
                int addr = modrmAddr + byteOffset;
                int val = readMem32(modrmSeg, addr);
                setCF((val & (1 << bit)) != 0);
                writeMem32(modrmSeg, addr, val | (1 << bit));
            }
        } else {
            int bitOffset = getReg16(modrmReg);
            if (modrmMod == 3) {
                int val = getReg16(modrmRM);
                int bit = bitOffset & 15;
                setCF((val & (1 << bit)) != 0);
                setReg16(modrmRM, val | (1 << bit));
            } else {
                int bit = bitOffset & 15;
                int byteOffset = (((short) bitOffset) >> 4) << 1;
                int addr = modrmAddr + byteOffset;
                int val = readMem16(modrmSeg, addr);
                setCF((val & (1 << bit)) != 0);
                writeMem16(modrmSeg, addr, val | (1 << bit));
            }
        }
        cycle();
    }

    protected void opBTR() {
        decodeModRM();
        if (operandSize32) {
            int bitOffset = getReg32(modrmReg);
            if (modrmMod == 3) {
                int val = getReg32(modrmRM);
                int bit = bitOffset & 31;
                setCF((val & (1 << bit)) != 0);
                setReg32(modrmRM, val & ~(1 << bit));
            } else {
                int bit = bitOffset & 31;
                int byteOffset = (bitOffset >> 5) << 2;
                int addr = modrmAddr + byteOffset;
                int val = readMem32(modrmSeg, addr);
                setCF((val & (1 << bit)) != 0);
                writeMem32(modrmSeg, addr, val & ~(1 << bit));
            }
        } else {
            int bitOffset = getReg16(modrmReg);
            if (modrmMod == 3) {
                int val = getReg16(modrmRM);
                int bit = bitOffset & 15;
                setCF((val & (1 << bit)) != 0);
                setReg16(modrmRM, val & ~(1 << bit));
            } else {
                int bit = bitOffset & 15;
                int byteOffset = (((short) bitOffset) >> 4) << 1;
                int addr = modrmAddr + byteOffset;
                int val = readMem16(modrmSeg, addr);
                setCF((val & (1 << bit)) != 0);
                writeMem16(modrmSeg, addr, val & ~(1 << bit));
            }
        }
        cycle();
    }

    protected void opBTC() {
        decodeModRM();
        if (operandSize32) {
            int bitOffset = getReg32(modrmReg);
            if (modrmMod == 3) {
                int val = getReg32(modrmRM);
                int bit = bitOffset & 31;
                setCF((val & (1 << bit)) != 0);
                setReg32(modrmRM, val ^ (1 << bit));
            } else {
                int bit = bitOffset & 31;
                int byteOffset = (bitOffset >> 5) << 2;
                int addr = modrmAddr + byteOffset;
                int val = readMem32(modrmSeg, addr);
                setCF((val & (1 << bit)) != 0);
                writeMem32(modrmSeg, addr, val ^ (1 << bit));
            }
        } else {
            int bitOffset = getReg16(modrmReg);
            if (modrmMod == 3) {
                int val = getReg16(modrmRM);
                int bit = bitOffset & 15;
                setCF((val & (1 << bit)) != 0);
                setReg16(modrmRM, val ^ (1 << bit));
            } else {
                int bit = bitOffset & 15;
                int byteOffset = (((short) bitOffset) >> 4) << 1;
                int addr = modrmAddr + byteOffset;
                int val = readMem16(modrmSeg, addr);
                setCF((val & (1 << bit)) != 0);
                writeMem16(modrmSeg, addr, val ^ (1 << bit));
            }
        }
        cycle();
    }

    protected void opGroup8() {
        decodeModRM();
        int bitNum = fetchByte();
        if (operandSize32) {
            int val = readRM32();
            int bit = bitNum & 31;
            setCF((val & (1 << bit)) != 0);
            switch (modrmReg) {
                case 4:
                    break;
                case 5:
                    writeRM32(val | (1 << bit));
                    break;
                case 6:
                    writeRM32(val & ~(1 << bit));
                    break;
                case 7:
                    writeRM32(val ^ (1 << bit));
                    break;
                default:
                    throw new CpuException(EXC_INVALID_OPCODE);
            }
        } else {
            int val = readRM16();
            int bit = bitNum & 15;
            setCF((val & (1 << bit)) != 0);
            switch (modrmReg) {
                case 4:
                    break;
                case 5:
                    writeRM16(val | (1 << bit));
                    break;
                case 6:
                    writeRM16(val & ~(1 << bit));
                    break;
                case 7:
                    writeRM16(val ^ (1 << bit));
                    break;
                default:
                    throw new CpuException(EXC_INVALID_OPCODE);
            }
        }
        cycle();
    }

    protected void opBSF() {
        decodeModRM();
        if (operandSize32) {
            int val = readRM32();
            if (val == 0) {
                setZF(true);
            } else {
                setZF(false);
                setReg32(modrmReg, Integer.numberOfTrailingZeros(val));
            }
        } else {
            int val = readRM16() & 0xFFFF;
            if (val == 0) {
                setZF(true);
            } else {
                setZF(false);
                setReg16(modrmReg, Integer.numberOfTrailingZeros(val));
            }
        }
        cycle();
    }

    protected void opBSR() {
        decodeModRM();
        if (operandSize32) {
            int val = readRM32();
            if (val == 0) {
                setZF(true);
            } else {
                setZF(false);
                setReg32(modrmReg, 31 - Integer.numberOfLeadingZeros(val));
            }
        } else {
            int val = readRM16() & 0xFFFF;
            if (val == 0) {
                setZF(true);
            } else {
                setZF(false);
                setReg16(modrmReg, 31 - Integer.numberOfLeadingZeros(val));
            }
        }
        cycle();
    }

    /* ====================================================================
     *  SHLD / SHRD
     * ==================================================================== */
    protected void opSHLD(boolean useCL) {
        int result;
        decodeModRM();
        int count = useCL ? (ecx & 0x1F) : (fetchByte() & 0x1F);
        if (count == 0) {
            cycle();
            return;
        }

        if (operandSize32) {
            int dst = readRM32();
            int src = getReg32(modrmReg);
            long combined = ((dst & 0xFFFFFFFFL) << 32) | (src & 0xFFFFFFFFL);
            combined <<= count;
            result = (int) (combined >> 32);
            setCF((dst & (1 << (32 - count))) != 0);
            writeRM32(result);
            setSF((result & 0x80000000) != 0);
            setZF(result == 0);
            setPF(PARITY[result & 0xFF]);
            if (count == 1) {
                setOF(((result ^ dst) & 0x80000000) != 0);
            }
        } else {
            int dst = readRM16();
            int src = getReg16(modrmReg);
            // 32-Bit-Kombination: (dst << 16) | src
            int combined = (dst << 16) | src;
            // Für count >= 16 ist das Ergebnis undefiniert;
            // wir maskieren count auf 0x1F und wenden ihn an → das
            // Resultat für count >= 16 ist (src << (count-16)).
            if (count >= 16) {
                result = (combined << count) >>> 16;
            } else {
                result = combined >>> (16 - count);
            }
            result &= 0xFFFF;
            setCF(((dst << (count - 1)) & 0x8000) != 0);
            writeRM16(result);
            setSF((result & 0x8000) != 0);
            setZF(result == 0);
            setPF(PARITY[result & 0xFF]);
            if (count == 1) {
                setOF(((result ^ dst) & 0x8000) != 0);
            }
        }
        cycle();
    }

    protected void opSHRD(boolean useCL) {
        decodeModRM();
        int result;
        int count = useCL ? (ecx & 0x1F) : (fetchByte() & 0x1F);
        if (count == 0) {
            cycle();
            return;
        }

        if (operandSize32) {
            int dst = readRM32();
            int src = getReg32(modrmReg);
            long combined = ((src & 0xFFFFFFFFL) << 32) | (dst & 0xFFFFFFFFL);
            combined >>>= count;
            result = (int) combined;
            setCF((dst & (1 << (count - 1))) != 0);
            writeRM32(result);
            setSF((result & 0x80000000) != 0);
            setZF(result == 0);
            setPF(PARITY[result & 0xFF]);
            if (count == 1) {
                setOF(((result ^ dst) & 0x80000000) != 0);
            }
        } else {
            int dst = readRM16();
            int src = getReg16(modrmReg);
            int combined = (src << 16) | dst;
            result = (combined >>> count) & 0xFFFF;
            setCF((dst & (1 << (count - 1))) != 0);
            writeRM16(result);
            setSF((result & 0x8000) != 0);
            setZF(result == 0);
            setPF(PARITY[result & 0xFF]);
            if (count == 1) {
                setOF(((result ^ dst) & 0x8000) != 0);
            }
        }
        cycle();
    }

    /* ====================================================================
     *  CMPXCHG / XADD
     * ==================================================================== */
    protected void opCMPXCHG8() {
        decodeModRM();
        int dst = readRM8();
        int al = eax & 0xFF;
        alu8(7, al, dst);
        if (zf()) {
            writeRM8(getReg8(modrmReg));
        } else {
            eax = (eax & 0xFFFFFF00) | dst;
        }
        cycle();
    }

    protected void opCMPXCHG() {
        decodeModRM();
        if (operandSize32) {
            int dst = readRM32();
            alu32(7, eax, dst);
            if (zf()) {
                writeRM32(getReg32(modrmReg));
            } else {
                eax = dst;
            }
        } else {
            int dst = readRM16();
            alu16(7, eax & 0xFFFF, dst);
            if (zf()) {
                writeRM16(getReg16(modrmReg));
            } else {
                eax = (eax & 0xFFFF0000) | dst;
            }
        }
        cycle();
    }

    protected void opXADD8() {
        decodeModRM();
        int dst = readRM8();
        int src = getReg8(modrmReg);
        int result = alu8(0, dst, src);
        writeRM8(result);
        setReg8(modrmReg, dst);
        cycle();
    }

    protected void opXADD() {
        decodeModRM();
        if (operandSize32) {
            int dst = readRM32();
            int src = getReg32(modrmReg);
            int result = alu32(0, dst, src);
            writeRM32(result);
            setReg32(modrmReg, dst);
        } else {
            int dst = readRM16();
            int src = getReg16(modrmReg);
            int result = alu16(0, dst, src);
            writeRM16(result);
            setReg16(modrmReg, dst);
        }
        cycle();
    }

    /* ====================================================================
     *  CPUID
     *  Korrektur: EAX Leaf 1 = 0x00000430 (Family 4, Model 3, Stepping 0),
     *  wie PCEm fuer "i486DX2/50" (edx_reset/cpuid_model 0x430).
     *  Der 486DX2 meldet nur FPU, kein TSC/VME/CMOV/PSE/CX8.
     * ==================================================================== */
    protected void opCPUID() {
        switch (eax) {
            case 0:
                eax = 1;
                ebx = 0x756E6547; // "Genu"
                edx = 0x49656E69; // "ineI"
                ecx = 0x6C65746E; // "ntel"
                break;
            case 1:
                // Family=4, Model=3, Stepping=0 (i486DX2).
                // VME-Bit (EDX bit 1) darf nicht gemeldet werden (s.o.).
                // PCEm-Referenz fuer CPU_i486DX: nur CPUID_FPU (Bit 0).
                // Kein CMOV melden: 0F 40-4F sind in diesem Core nicht
                // implementiert. DOS-Extender/Windows duerfen diese Pfade
                // daher nicht durch CPUID angeboten bekommen.
                eax = 0x00000404;
                ebx = 0;
                ecx = 0;
                edx = 0x00000001; // nur FPU, kein TSC/VME/CMOV/PSE/CX8
                break;
            default:
                eax = 0;
                ebx = 0;
                ecx = 0;
                edx = 0;
                break;
        }
        if (TRACE_CPUID) {
            System.out.printf("[CPUID] EAX=%08X EDX=%08X%n", eax, edx);
        }
        cycle();
    }

    /* ====================================================================
     *  LAR / LSL
     * ==================================================================== */
    protected void opLAR() {
        // Intel 386 PRM: these selector-validation/system instructions
        // are undefined in real-address mode and virtual-8086 mode.
        if (!inProtectedMode || v86Mode()) throw new CpuException(EXC_INVALID_OPCODE);
        decodeModRM();
        int selector = readRM16();
        if ((selector & 0xFFFC) == 0) {
            setZF(false);
            cycle();
            return;
        }
        try {
            long desc = loadDescriptor(selector);
            if (!isLarVisible(selector, desc)) {
                setZF(false);
                cycle();
                return;
            }

            int accessRights = (int) ((desc >>> 40) & 0xFF) << 8;
            if (operandSize32) {
                accessRights |= (int) ((desc >>> 48) & 0xFF) << 16;
                setReg32(modrmReg, accessRights);
            } else {
                setReg16(modrmReg, accessRights & 0xFFFF);
            }
            setZF(true);
        } catch (CpuException e) {
            if (e.vector != EXC_GENERAL_PROTECTION) throw e;
            setZF(false);
        }
        cycle();
    }

    protected void opLSL() {
        // Intel 386 PRM: these selector-validation/system instructions
        // are undefined in real-address mode and virtual-8086 mode.
        if (!inProtectedMode || v86Mode()) throw new CpuException(EXC_INVALID_OPCODE);
        decodeModRM();
        int selector = readRM16();
        if ((selector & 0xFFFC) == 0) {
            setZF(false);
            cycle();
            return;
        }
        try {
            long desc = loadDescriptor(selector);
            if (!isLslVisible(selector, desc)) {
                setZF(false);
                cycle();
                return;
            }

            int limit = getDescriptorLimit(desc);
            if ((desc & (1L << 55)) != 0) {
                limit = (limit << 12) | 0xFFF;
            }
            if (operandSize32) setReg32(modrmReg, limit);
            else setReg16(modrmReg, limit & 0xFFFF);
            setZF(true);
        } catch (CpuException e) {
            if (e.vector != EXC_GENERAL_PROTECTION) throw e;
            setZF(false);
        }
        cycle();
    }

    @Override
    protected int descriptorTypeFull(long desc) {
        return (int) ((desc >>> 40) & 0x1F);
    }

    @Override
    protected int descriptorDpl(long desc) {
        return (int) ((desc >>> 45) & 0x03);
    }

    private boolean selectorVisibleAtCurrentPrivilege(int selector, long desc) {
        int dpl = descriptorDpl(desc);
        return dpl >= cpl && dpl >= (selector & 0x03);
    }

    @Override
    protected boolean isConformingCodeDescriptor(int typeFull) {
        return (typeFull & 0x1C) == 0x1C;
    }

    private boolean isLarVisible(int selector, long desc) {
        int typeFull = descriptorTypeFull(desc);
        if (typeFull == 0x00 || typeFull == 0x08 || typeFull == 0x0A || typeFull == 0x0D) {
            return false;
        }
        return isConformingCodeDescriptor(typeFull)
                || selectorVisibleAtCurrentPrivilege(selector, desc);
    }

    private boolean isLslVisible(int selector, long desc) {
        int typeFull = descriptorTypeFull(desc);
        // Only LDT and available/busy 286/386 TSS system descriptors
        // have a segment limit. Gates and reserved types are not accepted.
        if ((typeFull & 0x10) == 0
                && typeFull != 1
                && typeFull != 2
                && typeFull != 3
                && typeFull != 9
                && typeFull != 11) {
            return false;
        }
        return isConformingCodeDescriptor(typeFull)
                || selectorVisibleAtCurrentPrivilege(selector, desc);
    }

    private boolean isReadableByVerr(int selector, long desc) {
        int typeFull = descriptorTypeFull(desc);
        if ((typeFull & 0x10) == 0) {
            return false;
        }
        if ((typeFull & 0x0C) != 0x0C && !selectorVisibleAtCurrentPrivilege(selector, desc)) {
            return false;
        }
        return (typeFull & 0x08) == 0 || (typeFull & 0x02) != 0;
    }

    private boolean isWritableByVerw(int selector, long desc) {
        int typeFull = descriptorTypeFull(desc);
        if ((typeFull & 0x10) == 0 || (typeFull & 0x08) != 0) {
            return false;
        }
        return (typeFull & 0x02) != 0 && selectorVisibleAtCurrentPrivilege(selector, desc);
    }

    private long loadGdtDescriptorForSystemSelector(int selector) {
        if ((selector & 0x04) != 0) {
            throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
        }
        int offset = ((selector >> 3) & 0x1FFF) * 8;
        if (offset + 7 > gdtLimit) {
            throw new CpuException(EXC_GENERAL_PROTECTION, selector & 0xFFFC);
        }
        int addr = gdtBase + offset;
        long lo = readSystemDword(addr) & 0xFFFFFFFFL;
        long hi = readSystemDword(addr + 4) & 0xFFFFFFFFL;
        return lo | (hi << 32);
    }

    private int gdtDescriptorAddress(int selector) {
        return gdtBase + (((selector >> 3) & 0x1FFF) * 8);
    }

    private int expandedDescriptorLimit(long desc) {
        int limit = getDescriptorLimit(desc);
        if ((desc & (1L << 55)) != 0) {
            limit = (limit << 12) | 0xFFF;
        }
        return limit;
    }

    /* ====================================================================
     *  Group 6 (SLDT, STR, LLDT, LTR, VERR, VERW)
     * ==================================================================== */
    protected void opGroup6() {
        // Intel 386 PRM: these selector-validation/system instructions
        // are undefined in real-address mode and virtual-8086 mode.
        if (!inProtectedMode || v86Mode()) throw new CpuException(EXC_INVALID_OPCODE);
        decodeModRM();
        switch (modrmReg) {
            case 0:
                writeRM16(ldtSelector);
                break;
            case 1:
                writeRM16(trSelector);
                break;
            case 2:
                {
                    if (protectedPrivilegedInstructionDenied()) {
                        throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                    }
                    int sel = readRM16();
                    if ((sel & 0xFFFC) != 0) {
                        long desc = loadGdtDescriptorForSystemSelector(sel);
                        int access = (int) ((desc >>> 40) & 0xFF);
                        if ((access & 0x0F) != 0x02 || (access & 0x10) != 0) {
                            throw new CpuException(EXC_GENERAL_PROTECTION, sel & 0xFFFC);
                        }
                        if ((access & 0x80) == 0) {
                            throw new CpuException(EXC_SEGMENT_NOT_PRESENT, sel & 0xFFFC);
                        }
                        ldtSelector = sel;
                        ldtBase = getDescriptorBase(desc);
                        ldtLimit = expandedDescriptorLimit(desc);
                        ldtDesc = desc;
                    } else {
                        ldtSelector = sel;
                        ldtBase = 0;
                        ldtLimit = 0;
                        ldtDesc = 0;
                    }
                    break;
                }
            case 3:
                {
                    if (protectedPrivilegedInstructionDenied()) {
                        throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                    }
                    int sel = readRM16();
                    if ((sel & 0xFFFC) == 0) {
                        throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                    }
                    long desc = loadGdtDescriptorForSystemSelector(sel);
                    int access = (int) ((desc >>> 40) & 0xFF);
                    int type = access & 0x0F;
                    if ((access & 0x10) != 0 || (type != 0x01 && type != 0x09)) {
                        throw new CpuException(EXC_GENERAL_PROTECTION, sel & 0xFFFC);
                    }
                    if ((access & 0x80) == 0) {
                        throw new CpuException(EXC_SEGMENT_NOT_PRESENT, sel & 0xFFFC);
                    }
                    trSelector = sel;
                    trBase = getDescriptorBase(desc);
                    trLimit = expandedDescriptorLimit(desc);
                    trDesc = desc | (1L << 41);
                    trType = type | 0x02;
                    writeSystemByte(gdtDescriptorAddress(sel) + 5, access | 0x02);
                    break;
                }
            case 4:
                {
                    // Read the operand outside the descriptor-rejection path:
                    // an operand #GP/#SS/#PF is a real instruction fault.
                    int selector = readRM16();
                    if ((selector & 0xFFFC) == 0) {
                        setZF(false);
                        break;
                    }
                    try {
                        long desc = loadDescriptor(selector);
                        setZF(isReadableByVerr(selector, desc));
                    } catch (CpuException e) {
                        if (e.vector != EXC_GENERAL_PROTECTION) throw e;
                        setZF(false);
                    }
                    break;
                }
            case 5:
                {
                    // Read the operand outside the descriptor-rejection path:
                    // an operand #GP/#SS/#PF is a real instruction fault.
                    int selector = readRM16();
                    if ((selector & 0xFFFC) == 0) {
                        setZF(false);
                        break;
                    }
                    try {
                        long desc = loadDescriptor(selector);
                        setZF(isWritableByVerw(selector, desc));
                    } catch (CpuException e) {
                        if (e.vector != EXC_GENERAL_PROTECTION) throw e;
                        setZF(false);
                    }
                    break;
                }
            default:
                throw new CpuException(EXC_INVALID_OPCODE);
        }
        cycle();
    }

    /* ====================================================================
     *  Group 7 (SGDT, SIDT, LGDT, LIDT, SMSW, LMSW, INVLPG)
     * ==================================================================== */
    protected void opGroup7() {
        decodeModRM();
        switch (modrmReg) {
            case 0:
                if (modrmMod == 3) throw new CpuException(EXC_INVALID_OPCODE);
                writeMem16(modrmSeg, modrmAddr, gdtLimit);
                writeMem32(modrmSeg, modrmAddr + 2, gdtBase);
                break;
            case 1:
                if (modrmMod == 3) throw new CpuException(EXC_INVALID_OPCODE);
                writeMem16(modrmSeg, modrmAddr, idtLimit);
                writeMem32(modrmSeg, modrmAddr + 2, idtBase);
                break;
            case 2:
                if (modrmMod == 3) throw new CpuException(EXC_INVALID_OPCODE);
                if (protectedPrivilegedInstructionDenied()) {
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                gdtLimit = readMem16(modrmSeg, modrmAddr);
                gdtBase = readMem32(modrmSeg, modrmAddr + 2);
                if (!operandSize32) gdtBase &= 0x00FFFFFF;
                break;
            case 3:
                if (modrmMod == 3) throw new CpuException(EXC_INVALID_OPCODE);
                if (protectedPrivilegedInstructionDenied()) {
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                idtLimit = readMem16(modrmSeg, modrmAddr);
                idtBase = readMem32(modrmSeg, modrmAddr + 2);
                if (!operandSize32) idtBase &= 0x00FFFFFF;
                break;
            case 4:
                writeRM16(cr0 & 0xFFFF);
                break;
            case 6:
                {
                    if (protectedPrivilegedInstructionDenied()) {
                        throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                    }
                    int val = readRM16() & 0xFFFF;
                    boolean oldPE = (cr0 & CR0_PE) != 0;
                    cr0 = (cr0 & 0xFFFFFFF0) | (val & 0x0F);
                    if (oldPE) cr0 |= CR0_PE;
                    if (supports486Extensions()) cr0 |= CR0_ET;
                    if (!oldPE && (cr0 & CR0_PE) != 0) {
                        inProtectedMode = true;
                        enterProtectedModeFromRealMode();
                    }
                    pagingEnabled = (cr0 & CR0_PG) != 0;
                    if (oldPE != ((cr0 & CR0_PE) != 0)) {
                        flushTLB();
                    }
                    break;
                }
            case 7:
                if (!supports486Extensions()) throw new CpuException(EXC_INVALID_OPCODE);
                if (modrmMod == 3) throw new CpuException(EXC_INVALID_OPCODE);
                if (protectedPrivilegedInstructionDenied()) {
                    throw new CpuException(EXC_GENERAL_PROTECTION, 0);
                }
                flushTLBEntry(linearAddress(modrmSeg, modrmAddr));
                break;
            default:
                throw new CpuException(EXC_INVALID_OPCODE);
        }
        cycle();
    }

    /* ====================================================================
     *  Externes Interface
     * ==================================================================== */
    public void triggerNMI() {
        nmiPending = true;
    }

    public void setIRQLine(boolean state) {
        irqLine = state;
    }

    @Override
    public void setInterrupt(int mask) {
        super.setInterrupt(mask);
        irqLine = (interruptPending != 0);
    }

    @Override
    public void clearInterrupt(int mask) {
        super.clearInterrupt(mask);
        irqLine = (interruptPending != 0);
    }

    @Override
    public int getProgramCounter() {
        return csBase + eip;
    }

    @Override
    public Register[] getRegisters() {
        return REGISTERS;
    }

    @Override
    public int getRegisterValue(int index) {
        switch (index) {
            case 0:
                return eax;
            case 1:
                return ebx;
            case 2:
                return ecx;
            case 3:
                return edx;
            case 4:
                return esi;
            case 5:
                return edi;
            case 6:
                return ebp;
            case 7:
                return esp;
            case 8:
                return cs;
            case 9:
                return eip;
            case 10:
                return ss;
            case 11:
                return eflags;
            case 12:
                return ds;
            case 13:
                return es;
            case 14:
                return fs;
            case 15:
                return gs;
            case 16:
                return cr0;
            case 17:
                return cr2;
            case 18:
                return cr3;
            case 19:
                return cr4;
            case 20:
                return cpl;
            case 21:
                return (inProtectedMode ? 0x01 : 0)
                        | (pagingEnabled ? 0x02 : 0)
                        | (v86Mode() ? 0x04 : 0)
                        | (halted ? 0x08 : 0);
            case 22:
                return csBase;
            case 23:
                return csBase + eip;
            case 24:
                return getProgramCounter();
            default:
                return super.getRegisterValue(index);
        }
    }

    @Override
    public String getState() {
        return String.format(
                "EAX=%08X EBX=%08X ECX=%08X EDX=%08X\n"
                        + "ESI=%08X EDI=%08X EBP=%08X ESP=%08X\n"
                        + "CS=%04X DS=%04X ES=%04X FS=%04X GS=%04X SS=%04X\n"
                        + "EIP=%08X EFLAGS=%08X [%s%s%s%s%s%s%s%s%s]\n"
                        + "CR0=%08X CR2=%08X CR3=%08X CPL=%d %s %s CYC=%d",
                eax,
                ebx,
                ecx,
                edx,
                esi,
                edi,
                ebp,
                esp,
                cs,
                ds,
                es,
                fs,
                gs,
                ss,
                eip,
                eflags,
                cf() ? "C" : "c",
                pf() ? "P" : "p",
                af() ? "A" : "a",
                zf() ? "Z" : "z",
                sf() ? "S" : "s",
                tf() ? "T" : "t",
                iflag() ? "I" : "i",
                df() ? "D" : "d",
                of() ? "O" : "o",
                cr0,
                cr2,
                cr3,
                cpl,
                inProtectedMode ? "PE" : "RM",
                halted ? "HALT" : "",
                cycles);
    }

    // --- Accessors ---
    public int getEAX() {
        return eax;
    }

    public int getEBX() {
        return ebx;
    }

    public int getECX() {
        return ecx;
    }

    public int getEDX() {
        return edx;
    }

    public int getESI() {
        return esi;
    }

    public int getEDI() {
        return edi;
    }

    public int getEBP() {
        return ebp;
    }

    public int getESP() {
        return esp;
    }

    public int getEIP() {
        return eip;
    }

    public int getEFLAGS() {
        return eflags;
    }

    public int getCS() {
        return cs;
    }

    public int getDS() {
        return ds;
    }

    public int getES() {
        return es;
    }

    public int getFS() {
        return fs;
    }

    public int getGS() {
        return gs;
    }

    public int getSS() {
        return ss;
    }

    public int getCR0() {
        return cr0;
    }

    public int getCR2() {
        return cr2;
    }

    public int getCR3() {
        return cr3;
    }

    public int getCR4() {
        return cr4;
    }

    public int getCPL() {
        return cpl;
    }

    public void setEAX(int v) {
        eax = v;
    }

    public void setEBX(int v) {
        ebx = v;
    }

    public void setECX(int v) {
        ecx = v;
    }

    public void setEDX(int v) {
        edx = v;
    }

    public void setESI(int v) {
        esi = v;
    }

    public void setEDI(int v) {
        edi = v;
    }

    public void setEBP(int v) {
        ebp = v;
    }

    public void setESP(int v) {
        esp = v;
    }

    public void setEIP(int v) {
        eip = v;
    }

    public void setEFLAGS(int v) {
        eflags = (v & 0x00257FD5) | 0x02;
    }

    public boolean isInProtectedMode() {
        return inProtectedMode;
    }

    public boolean isPagingEnabled() {
        return pagingEnabled;
    }

    public boolean isHalted() {
        return halted;
    }
}
