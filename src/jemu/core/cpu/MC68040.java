/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Development 68040 profile: common integer decoding, 040 control/cache/MOVE16,
 *               paged MMU and binary extended-precision FPU.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import jemu.core.device.Register;

/**
 * Development 68040 profile: common integer decoding, 040 control/cache/MOVE16, paged MMU and
 * binary extended-precision FPU. Memory remains coherent rather than simulating dirty cache lines.
 * Restart/writeback and FPU software support still require broader differential validation before
 * calling this complete.
 */
public class MC68040 extends MC68020 {
    private final boolean model68040;
    private final MC68040Fpu fpu;
    private int tc, itt0, itt1, dtt0, dtt1, mmusr, urp, srp;
    private boolean instructionFetch;
    private final int[] translationTags = new int[128];
    private final int[] translationPages = new int[128];
    private final int[] translationFlags = new int[128], translationReplace = new int[32];
    private final boolean[] translationValid = new boolean[128];
    private int accessBytes = 4, accessValue;
    private int accessFunctionCode, accessTransferType;
    private boolean accessMisaligned;
    private boolean faultMove16;
    private boolean faultMovem;
    private int movemEffectiveAddress;
    private final int[] move16Line = new int[4];
    private boolean accessInstruction, accessMmuFault, handlingAccessError;
    private final int[] restartData = new int[8], restartAddress = new int[8];
    private int restartSR;
    private boolean restartSaved;
    private int alternateFunctionCode = -1;

    public MC68040(long clock) {
        this(clock, true);
    }

    protected MC68040(long clock, boolean enabled) {
        super(clock);
        model68040 = enabled;
        fpu = enabled ? new MC68040Fpu(this) : null;
        if (enabled) type = "Motorola 68040 (development)";
    }

    public final boolean is68040() {
        return model68040;
    }
    /** Old snapshots lack some pending-FPU fields; never inherit live exceptions. */
    public final void prepareFpuStateRestore() {
        if (fpu != null) fpu.reset();
    }

    @Override
    public void reset() {
        tc = itt0 = itt1 = dtt0 = dtt1 = mmusr = urp = srp = 0;
        super.reset();
        restartSaved = false;
        handlingAccessError = false;
        accessMmuFault = false;
        instructionFetch = false;
        alternateFunctionCode = -1;
        faultMove16 = false;
        faultMovem = false;
        flushTranslations();
        if (fpu != null) fpu.reset();
    }

    protected boolean translationEnabled() {
        return model68040 && (tc & 0x8000) != 0;
    }

    protected boolean crossesTranslationPage(int address, int bytes) {
        return translationEnabled() && (address & 4095) > 4096 - bytes;
    }

    private void flushTranslations() {
        java.util.Arrays.fill(translationValid, false);
    }

    protected int readPhysicalLong(int address) {
        return super.read32(address);
    }

    protected void writePhysicalLong(int address, int value) {
        super.write32(address, value);
    }

    protected void prepareAccess(int bytes, int value) {
        if (model68040) {
            accessBytes = bytes;
            accessValue = value;
            accessFunctionCode =
                    alternateFunctionCode < 0
                            ? (isSupervisor() ? 4 : 0) | (instructionFetch ? 2 : 1)
                            : alternateFunctionCode;
            accessTransferType =
                    alternateFunctionCode >= 0
                                    && ((alternateFunctionCode & 3) == 0
                                            || (alternateFunctionCode & 3) == 3)
                            ? 0x10
                            : 0;
            if (alternateFunctionCode >= 0 && (accessFunctionCode & 3) == 2)
                accessFunctionCode = (accessFunctionCode & 4) | 1;
        }
    }
    /** Preserve logical transfer size/data after a nested byte/word fault. */
    protected BusError transferFault(BusError error, int logical, int bytes, int value) {
        if (!model68040 || error.addressError) return error;
        accessBytes = bytes;
        accessValue = value;
        if (error.address != logical && (logical & (bytes - 1)) != 0) accessMisaligned = true;
        return error.address == logical ? error : new BusError(logical, error.read, false);
    }

    @Override
    protected void beginInstructionTiming() {
        super.beginInstructionTiming();
        faultMove16 = false;
        faultMovem = false;
        restartSaved = translationEnabled();
        if (restartSaved) {
            System.arraycopy(d, 0, restartData, 0, 8);
            System.arraycopy(a, 0, restartAddress, 0, 8);
            restartSR = sr;
        }
    }

    @Override
    protected int fetchWord() {
        instructionFetch = true;
        try {
            if (model68040 && (pc & 1) != 0) {
                prepareAccess(2, 0);
                accessInstruction = true;
                accessMmuFault = false;
                throw new BusError(pc, true, true);
            }
            return super.fetchWord();
        } finally {
            instructionFetch = false;
        }
    }

    @Override
    public int readByte(int address) {
        try {
            prepareAccess(1, 0);
            return super.readByte(translateAddress(address, false));
        } catch (BusError e) {
            throw transferFault(e, address, 1, 0);
        }
    }

    @Override
    public int writeByte(int address, int value) {
        try {
            prepareAccess(1, value);
            return super.writeByte(translateAddress(address, true), value);
        } catch (BusError e) {
            throw transferFault(e, address, 1, value);
        }
    }

    @Override
    protected int read16(int address) {
        try {
            if (!model68040) return super.read16(address);
            if ((address & 1) != 0) return readByte(address) << 8 | readByte(address + 1);
            prepareAccess(2, 0);
            return super.read16(translateAddress(address, false));
        } catch (BusError e) {
            throw transferFault(e, address, 2, 0);
        }
    }

    @Override
    protected int read32(int address) {
        try {
            if (!model68040) return super.read32(address);
            if ((address & 1) != 0)
                return readByte(address) << 24
                        | readByte(address + 1) << 16
                        | readByte(address + 2) << 8
                        | readByte(address + 3);
            if (translationEnabled() && (address & 4095) > 4092)
                return read16(address) << 16 | read16(address + 2);
            prepareAccess(4, 0);
            return super.read32(translateAddress(address, false));
        } catch (BusError e) {
            throw transferFault(e, address, 4, 0);
        }
    }

    @Override
    protected void write16(int address, int value) {
        try {
            if (!model68040) {
                super.write16(address, value);
                return;
            }
            if ((address & 1) != 0) {
                writeByte(address, value >>> 8);
                writeByte(address + 1, value);
                return;
            }
            prepareAccess(2, value);
            super.write16(translateAddress(address, true), value);
        } catch (BusError e) {
            throw transferFault(e, address, 2, value);
        }
    }

    @Override
    protected void write32(int address, int value) {
        try {
            if (!model68040) {
                super.write32(address, value);
                return;
            }
            if ((address & 1) != 0) {
                writeByte(address, value >>> 24);
                writeByte(address + 1, value >>> 16);
                writeByte(address + 2, value >>> 8);
                writeByte(address + 3, value);
                return;
            }
            if (translationEnabled() && (address & 4095) > 4092) {
                write16(address, value >>> 16);
                write16(address + 2, value);
                return;
            }
            prepareAccess(4, value);
            super.write32(translateAddress(address, true), value);
        } catch (BusError e) {
            throw transferFault(e, address, 4, value);
        }
    }

    private boolean transparent(int ttr, int address) {
        return (ttr & 0x8000) != 0
                && (((address ^ ttr) >>> 24) & ~((ttr >>> 16) & 255)) == 0
                && ((ttr & 0x4000) != 0 || ((ttr & 0x2000) != 0) == addressSupervisor());
    }

    private boolean addressSupervisor() {
        return alternateFunctionCode < 0 ? isSupervisor() : (alternateFunctionCode & 4) != 0;
    }

    protected int translateAddress(int address, boolean write) {
        if (!model68040) return address;
        accessInstruction = instructionFetch;
        accessMmuFault = false;
        accessMisaligned = false;
        int t0 = instructionFetch ? itt0 : dtt0, t1 = instructionFetch ? itt1 : dtt1;
        int t = transparent(t0, address) ? t0 : transparent(t1, address) ? t1 : 0;
        if (t != 0) {
            if (write && (t & 4) != 0) {
                accessMmuFault = true;
                throw new BusError(address, false);
            }
            return address;
        }
        if ((tc & 0x8000) == 0) return address;
        int pageMask = (tc & 0x4000) != 0 ? 8191 : 4095;
        int tag = (address & ~pageMask) | (addressSupervisor() ? 1 : 0);
        int bank =
                ((address >>> ((tc & 0x4000) != 0 ? 13 : 12)) & 15) + (instructionFetch ? 16 : 0);
        int base = bank * 4, slot = -1;
        for (int i = base; i < base + 4; i++)
            if (translationValid[i] && translationTags[i] == tag) {
                slot = i;
                int flags = translationFlags[i];
                if (write && (flags & 4) != 0 || !addressSupervisor() && (flags & 128) != 0) {
                    accessMmuFault = true;
                    throw new BusError(address, !write);
                }
                if (!write || (flags & 16) != 0) return translationPages[i] | (address & pageMask);
                break;
            }
        int descriptor;
        try {
            descriptor = walkTranslation(address, write);
        } catch (BusError tableFault) {
            accessMmuFault = true;
            throw tableFault;
        }
        if ((descriptor & 1) == 0
                || (write && (descriptor & 4) != 0)
                || (!addressSupervisor() && (descriptor & 128) != 0)) {
            accessMmuFault = true;
            throw new BusError(address, !write);
        }
        if (slot < 0) {
            for (int i = base; i < base + 4; i++)
                if (!translationValid[i]) {
                    slot = i;
                    break;
                }
        }
        if (slot < 0) slot = base + (translationReplace[bank]++ & 3);
        translationTags[slot] = tag;
        translationPages[slot] = descriptor & ~pageMask;
        translationFlags[slot] = descriptor & 0x4ff;
        translationValid[slot] = true;
        return translationPages[slot] | (address & pageMask);
    }

    @Override
    protected void raiseBusError(BusError error) {
        if (!model68040) {
            super.raiseBusError(error);
            return;
        }
        instructionTimingAllowed = false;
        if (handlingAccessError) {
            cpuStopped = true;
            return;
        }
        handlingAccessError = true;
        int oldSR = sr, originalPC = currentOpcodePC, size = accessBytes, value = accessValue;
        boolean lineFault = faultMove16;
        int[] lineData = lineFault ? move16Line.clone() : null;
        int status =
                accessFunctionCode
                        | accessTransferType
                        | (error.read ? 0x100 : 0)
                        | (accessMmuFault ? 0x400 : 0)
                        | (accessMisaligned ? 0x800 : 0)
                        | (faultMovem ? 0x1000 : 0)
                        | (lineFault ? 0x68 : size == 1 ? 0x20 : size == 2 ? 0x40 : 0);
        if (restartSaved) {
            System.arraycopy(restartData, 0, d, 0, 8);
            System.arraycopy(restartAddress, 0, a, 0, 8);
            sr = restartSR;
            oldSR = sr;
        }
        try {
            setSupervisorMode(true);
            clearTrace();
            int vector = error.addressError ? VEC_ADDRESS_ERROR : VEC_BUS_ERROR;
            int length = error.addressError ? 12 : 60;
            a[7] -= length;
            for (int offset = 0; offset < length; offset += 2) write16(a[7] + offset, 0);
            write16(a[7], oldSR);
            write32(a[7] + 2, originalPC);
            write16(a[7] + 6, (error.addressError ? 0x2000 : 0x7000) | vector);
            write32(a[7] + 8, faultMovem ? movemEffectiveAddress : error.address);
            if (!error.addressError) {
                write16(a[7] + 12, status);
                write16(a[7] + 14, error.read || lineFault ? 0 : 0x80 | (status & 127));
                write32(a[7] + 20, error.address);
                write32(a[7] + 24, error.address);
                write32(a[7] + 28, value);
                if (lineFault) {
                    write16(a[7] + 16, error.read ? 0 : 0xe0 | (status & 31));
                    write32(a[7] + 32, error.address & ~15);
                    for (int i = 0; i < 4; i++) write32(a[7] + 44 + i * 4, lineData[i]);
                }
            }
            lastExceptionVector = vector;
            lastExceptionPC = originalPC;
            pc = read32(vbr + vector);
            cl += 50;
        } catch (BusError doubleFault) {
            cpuStopped = true;
        } finally {
            handlingAccessError = false;
        }
    }

    @Override
    protected void raiseException(int vector) {
        if (!model68040
                || vector != VEC_DIVZERO
                        && vector != VEC_CHK
                        && vector != VEC_TRAPV
                        && vector != VEC_TRACE
                        && !(vector >= 48 * 4 && vector <= 55 * 4)) {
            super.raiseException(vector);
            return;
        }
        int oldSR = sr;
        instructionTimingAllowed = false;
        lastExceptionVector = vector;
        lastExceptionPC = pc;
        setSupervisorMode(true);
        clearTrace();
        pushLong(currentOpcodePC);
        pushWord((vector >= 48 * 4 ? 0x3000 : 0x2000) | vector);
        pushLong(pc);
        pushWord(oldSR);
        pc = read32(vbr + vector);
        cl += 34;
    }

    final void raiseFpuUnimplemented(int effectiveAddress) {
        int oldSR = sr;
        instructionTimingAllowed = false;
        lastExceptionVector = VEC_LINE_F;
        lastExceptionPC = currentOpcodePC;
        setSupervisorMode(true);
        clearTrace();
        pushLong(effectiveAddress);
        pushWord(0x2000 | VEC_LINE_F);
        pushLong(pc);
        pushWord(oldSR);
        pc = read32(vbr + VEC_LINE_F);
        cl += 34;
    }

    final void raiseFpuException(int vector, int effectiveAddress, boolean preInstruction) {
        int oldSR = sr, stackedPC = preInstruction ? currentOpcodePC : pc;
        instructionTimingAllowed = false;
        lastExceptionVector = vector;
        lastExceptionPC = stackedPC;
        setSupervisorMode(true);
        clearTrace();
        if (!preInstruction) pushLong(effectiveAddress);
        pushWord((preInstruction ? 0 : 0x3000) | vector);
        pushLong(stackedPC);
        pushWord(oldSR);
        pc = read32(vbr + vector);
        cl += 34;
    }

    @Override
    protected void processInterrupt(int level) {
        if (!model68040 || (sr & (SR_S | SR_M)) != (SR_S | SR_M)) {
            super.processInterrupt(level);
            return;
        }
        int oldSR = sr, returnPC = pc;
        super.processInterrupt(level);
        int vector = read16(a[7] + 6) & 0xfff;
        setSR(sr & ~SR_M);
        pushWord(0x1000 | vector);
        pushLong(returnPC);
        pushWord(oldSR);
        cl += 16;
    }

    @Override
    protected void opRTE() {
        if (!model68040) {
            super.opRTE();
            return;
        }
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        for (int guard = 0; guard < 8; guard++) {
            int at = a[7],
                    format = read16(at + 6) >>> 12,
                    newSR = read16(at),
                    newPC = read32(at + 2);
            int length =
                    format == 0 || format == 1
                            ? 8
                            : format == 2 || format == 3 ? 12 : format == 7 ? 60 : 0;
            if (length == 0) {
                raiseException(VEC_FORMAT);
                return;
            }
            a[7] += length;
            setSR(newSR);
            cl += 20;
            if (format != 1) {
                pc = newPC;
                return;
            }
        }
        raiseException(VEC_FORMAT);
    }

    private static final Register[] REGISTERS040;

    static {
        Register[] extra = new Register[35];
        String[] names = {
            "TC", "ITT0", "ITT1", "DTT0", "DTT1", "MMUSR", "URP", "SRP", "FPCR", "FPSR", "FPIAR"
        };
        for (int i = 0; i < names.length; i++) extra[i] = new Register(names[i], 32);
        for (int i = 0; i < 8; i++) {
            extra[11 + i * 3] = new Register("FP" + i + ".EXP", 16);
            extra[12 + i * 3] = new Register("FP" + i + ".HI", 32);
            extra[13 + i * 3] = new Register("FP" + i + ".LO", 32);
        }
        REGISTERS040 = new Register[25 + extra.length];
        System.arraycopy(REGISTERS, 0, REGISTERS040, 0, 25);
        System.arraycopy(extra, 0, REGISTERS040, 25, extra.length);
    }

    @Override
    public Register[] getRegisters() {
        return model68040 ? REGISTERS040 : super.getRegisters();
    }

    @Override
    public int getRegisterValue(int index) {
        if (!model68040 || index < 25) return super.getRegisterValue(index);
        int[] controls = {tc, itt0, itt1, dtt0, dtt1, mmusr, urp, srp};
        if (index < 33) return controls[index - 25];
        if (index < 36) return fpu.control(index - 33);
        int n = (index - 36) / 3, part = (index - 36) % 3;
        if (n >= 8) return 0;
        Float80 fp = fpu.get(n);
        return part == 0 ? fp.se : part == 1 ? (int) (fp.significand >>> 32) : (int) fp.significand;
    }

    private int walkTranslation(int address, boolean write) {
        int root = addressSupervisor() ? srp : urp, wp = 0;
        int where = (root & 0xfffffe00) | ((address >>> 23) & 0x1fc);
        int desc = readPhysicalLong(where);
        if ((desc & 2) == 0) return 0;
        wp |= desc & 4;
        if ((desc & 8) == 0) writePhysicalLong(where, desc | 8);
        where = (desc & 0xfffffe00) | ((address >>> 16) & 0x1fc);
        desc = readPhysicalLong(where);
        if ((desc & 2) == 0) return 0;
        wp |= desc & 4;
        if ((desc & 8) == 0) writePhysicalLong(where, desc | 8);
        where =
                (tc & 0x4000) != 0
                        ? (desc & 0xffffff80) | ((address >>> 11) & 0x7c)
                        : (desc & 0xffffff00) | ((address >>> 10) & 0xfc);
        desc = readPhysicalLong(where);
        if ((desc & 3) == 2) {
            where = desc & ~3;
            desc = readPhysicalLong(where);
        }
        if ((desc & 1) == 0) return 0;
        int updated = desc | 8;
        if (write && ((desc | wp) & 4) == 0 && (addressSupervisor() || (desc & 128) == 0))
            updated |= 16;
        if (desc != updated) writePhysicalLong(where, updated);
        return updated | wp;
    }

    @Override
    protected void executeOpcode(int opcode) {
        if (!model68040) {
            super.executeOpcode(opcode);
            return;
        }
        if ((opcode & 0xfe00) == 0xf200) {
            fpu.execute(opcode);
            return;
        }
        if ((opcode & 0xffe0) == 0xf600 || (opcode & 0xfff8) == 0xf620) {
            move16(opcode);
            return;
        }
        // CINV/CPUSH: line, page and all scopes. Coherent interpreter memory
        // needs no flushing, but these remain privileged instructions.
        if ((opcode & 0xff00) == 0xf400 && (opcode & 0x18) != 0) {
            if (!isSupervisor()) {
                raisePrivilegeViolation();
                return;
            }
            cl += 4;
            return;
        }
        // An empty address translation cache can always be invalidated.
        if ((opcode & 0xffe0) == 0xf500) {
            if (!isSupervisor()) {
                raisePrivilegeViolation();
                return;
            }
            boolean all = (opcode & 16) != 0, global = (opcode & 8) != 0;
            int mask = (tc & 0x4000) != 0 ? ~8191 : ~4095,
                    target = (a[opcode & 7] & mask) | ((dfc & 4) != 0 ? 1 : 0);
            for (int i = 0; i < translationValid.length; i++)
                if ((all || translationTags[i] == target)
                        && (global || (translationFlags[i] & 0x400) == 0))
                    translationValid[i] = false;
            cl += 4;
            return;
        }
        if ((opcode & 0xffd8) == 0xf548) {
            if (!isSupervisor()) {
                raisePrivilegeViolation();
                return;
            }
            int address = a[opcode & 7];
            boolean write = (opcode & 0x20) == 0;
            // PTEST uses DFC, not the current supervisor state.
            int oldSR = sr;
            sr = (sr & ~SR_S) | ((dfc & 4) != 0 ? SR_S : 0);
            try {
                int t = transparent(dtt0, address) ? dtt0 : transparent(dtt1, address) ? dtt1 : 0;
                if (t != 0) mmusr = 0x2 | 1;
                else mmusr = walkTranslation(address, write) & 0xfffffcf5;
            } catch (BusError e) {
                mmusr = 0x800;
            } finally {
                sr = oldSR;
            }
            cl += 12;
            return;
        }
        super.executeOpcode(opcode);
    }

    private void move16(int opcode) {
        int reg = opcode & 7, form = opcode & 0x38;
        int source, destination, other = -1;
        if (form == 0x20) {
            int extension = fetchWord();
            if ((extension & 0x8fff) != 0x8000) {
                raiseException(VEC_ILLEGAL);
                return;
            }
            other = (extension >>> 12) & 7;
            source = a[reg];
            destination = a[other];
        } else {
            int absolute = fetchLong();
            source = (form & 8) == 0 ? a[reg] : absolute;
            destination = (form & 8) == 0 ? absolute : a[reg];
        }
        source &= ~15;
        destination &= ~15;
        // Read the complete cache line before writing (including aliases).
        java.util.Arrays.fill(move16Line, 0);
        try {
            for (int i = 0; i < 4; i++) move16Line[i] = read32(source + i * 4);
            for (int i = 0; i < 4; i++) write32(destination + i * 4, move16Line[i]);
        } catch (BusError error) {
            faultMove16 = true;
            accessBytes = 16;
            throw new BusError(error.address & ~15, error.read, error.addressError);
        }
        if (form == 0x20) {
            if (reg != other) a[reg] += 16;
            a[other] += 16;
        } else if (form < 0x10) a[reg] += 16;
        cl += 16;
    }

    private boolean validControl(int reg) {
        return reg >= 0 && reg <= 7 || reg >= 0x800 && reg <= 0x807 && reg != 0x802;
    }

    @Override
    protected void opMOVES(int size, int opcode) {
        if (!model68040) {
            super.opMOVES(size, opcode);
            return;
        }
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        int mode = (opcode >>> 3) & 7, extension = fetchWord(), rn = (extension >>> 12) & 7;
        boolean write = (extension & 0x800) != 0, addressReg = (extension & 0x8000) != 0;
        if (mode < 2 || mode == 7 && (opcode & 7) >= 4 || write && mode == 7 && (opcode & 7) >= 2) {
            raiseException(VEC_ILLEGAL);
            return;
        }
        int ea = calcEA(mode, opcode & 7, size);
        alternateFunctionCode = write ? dfc : sfc;
        try {
            if (write) writeEA(ea, size, addressReg ? a[rn] : d[rn]);
            else {
                int value = readEA(ea, size);
                if (addressReg)
                    a[rn] =
                            size == SIZE_BYTE
                                    ? (byte) value
                                    : size == SIZE_WORD ? (short) value : value;
                else {
                    int mask = sizeMask(size);
                    d[rn] = (d[rn] & ~mask) | (value & mask);
                }
            }
        } finally {
            alternateFunctionCode = -1;
        }
        cl += size == SIZE_LONG ? 16 : 12;
    }

    @Override
    protected void opMOVEM(int opcode) {
        if (!model68040) {
            super.opMOVEM(opcode);
            return;
        }
        int mode = (opcode >>> 3) & 7,
                reg = opcode & 7,
                bytes = (opcode & 0x40) != 0 ? 4 : 2,
                mask = fetchWord();
        boolean toReg = (opcode & 0x400) != 0;
        if (mode < 2
                || toReg && mode == 4
                || !toReg && mode == 3
                || mode == 7 && (reg > (toReg ? 3 : 1))) {
            raiseException(VEC_ILLEGAL);
            return;
        }
        int initial = a[reg],
                at =
                        mode == 3 || mode == 4
                                ? initial
                                : calcEA(mode, reg, bytes == 4 ? SIZE_LONG : SIZE_WORD);
        movemEffectiveAddress = at;
        try {
            if (mode == 4) {
                for (int i = 15; i >= 0; i--)
                    if ((mask & (1 << (15 - i))) != 0) {
                        at -= bytes;
                        int value = i < 8 ? d[i] : i - 8 == reg ? initial - bytes : a[i - 8];
                        if (bytes == 4) write32(at, value);
                        else write16(at, value);
                        cl += bytes == 4 ? 8 : 4;
                    }
                a[reg] = at;
            } else
                for (int i = 0; i < 16; i++)
                    if ((mask & (1 << i)) != 0) {
                        if (toReg) {
                            int value = bytes == 4 ? read32(at) : (short) read16(at);
                            if (i < 8) d[i] = value;
                            else a[i - 8] = value;
                        } else {
                            int value = i < 8 ? d[i] : a[i - 8];
                            if (bytes == 4) write32(at, value);
                            else write16(at, value);
                        }
                        at += bytes;
                        cl += bytes == 4 ? 8 : 4;
                    }
            if (toReg && mode == 3) a[reg] = at;
            cl += toReg ? 12 : 8;
        } catch (BusError error) {
            faultMovem = true;
            throw error;
        }
    }

    @Override
    protected void opMOVECtoControl() {
        movec(true);
    }

    @Override
    protected void opMOVECfromControl() {
        movec(false);
    }

    private void movec(boolean write) {
        if (!model68040) {
            if (write) super.opMOVECtoControl();
            else super.opMOVECfromControl();
            return;
        }
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        int extension = fetchWord(), reg = (extension >>> 12) & 7;
        int control = extension & 0xfff;
        if (!validControl(control)) {
            if (Boolean.getBoolean("jemu.debug.68040"))
                System.out.printf("[68040] Unsupported MOVEC %03x at %08x%n", control, pc - 4);
            raiseException(VEC_ILLEGAL);
            return;
        }
        boolean address = (extension & 0x8000) != 0;
        int value = address ? a[reg] : d[reg];
        if (write) setControlReg(control, value);
        else if (address) a[reg] = getControlReg(control);
        else d[reg] = getControlReg(control);
        cl += 8;
    }

    @Override
    protected void setControlReg(int reg, int value) {
        if (model68040 && reg == CR_CACR) value &= 0x80008000;
        if (model68040)
            switch (reg) {
                case 3:
                    tc = value & 0xc000;
                    flushTranslations();
                    return;
                case 4:
                    itt0 = value & 0xffffe364;
                    return;
                case 5:
                    itt1 = value & 0xffffe364;
                    return;
                case 6:
                    dtt0 = value & 0xffffe364;
                    return;
                case 7:
                    dtt1 = value & 0xffffe364;
                    return;
                case 0x805:
                    mmusr = value;
                    return;
                case 0x806:
                    urp = value;
                    return;
                case 0x807:
                    srp = value;
                    return;
            }
        super.setControlReg(reg, value);
    }

    @Override
    protected int getControlReg(int reg) {
        if (model68040)
            switch (reg) {
                case 3:
                    return tc;
                case 4:
                    return itt0;
                case 5:
                    return itt1;
                case 6:
                    return dtt0;
                case 7:
                    return dtt1;
                case 0x805:
                    return mmusr;
                case 0x806:
                    return urp;
                case 0x807:
                    return srp;
            }
        return super.getControlReg(reg);
    }
}
