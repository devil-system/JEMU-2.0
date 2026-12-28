/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the shared MC68030 emulation component.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import java.util.Arrays;
import jemu.core.device.Register;

/**
 * 68030 integer/PMMU profile. The shared integer decoder is the 68020 ISA; the integrated 030 PMMU,
 * MOVEC masks and exception frames are independent of the 040 MMU. No external 68881/68882 is
 * fitted to this profile. Cache storage is coherent; pipeline/cache timing and arbitrary I/O fault
 * continuation still require differential validation.
 */
public class MC68030 extends MC68040 {
    private final boolean model68030;
    private int tc030, tt030_0, tt030_1, mmusr030;
    private long crp030, srp030;
    private final int[] atcLogical = new int[22],
            atcPhysical = new int[22],
            atcFC = new int[22],
            atcStatus = new int[22];
    private final boolean[] atcValid = new boolean[22], atcHistory = new boolean[22];
    private boolean fetch030, physical030, fault030, accessInstruction030;
    private int alternateFC030 = -1, accessFC030, accessSize030 = 4, accessValue030;
    private final int[] restartD030 = new int[8], restartA030 = new int[8];
    private int restartSR030;
    private boolean restart030;
    private int walkStatus030, walkAddress030, walkPhysical030;

    public MC68030(long clock) {
        this(clock, 68030);
    }

    protected MC68030(long clock, int model) {
        super(clock, model == 68040);
        model68030 = model == 68030;
        if (model68030) type = "Motorola 68030 (development, no external FPU)";
    }

    public final boolean is68030() {
        return model68030;
    }

    @Override
    public void reset() {
        // RESET disables translation; it does not invalidate the 030 ATC.
        tc030 &= 0x7fffffff;
        tt030_0 &= ~0x8000;
        tt030_1 &= ~0x8000;
        super.reset();
        fetch030 = physical030 = fault030 = restart030 = false;
        alternateFC030 = -1;
    }

    private void flush030() {
        Arrays.fill(atcValid, false);
        Arrays.fill(atcHistory, false);
    }

    private int pageMask030() {
        return (1 << ((tc030 >>> 20) & 15)) - 1;
    }

    @Override
    protected boolean translationEnabled() {
        return model68030 ? tc030 < 0 : super.translationEnabled();
    }

    @Override
    protected boolean crossesTranslationPage(int address, int bytes) {
        return model68030
                ? tc030 < 0 && (address & pageMask030()) > pageMask030() + 1 - bytes
                : super.crossesTranslationPage(address, bytes);
    }

    @Override
    protected void beginInstructionTiming() {
        super.beginInstructionTiming();
        if (model68030) {
            System.arraycopy(d, 0, restartD030, 0, 8);
            System.arraycopy(a, 0, restartA030, 0, 8);
            restartSR030 = sr;
            restart030 = true;
        }
    }

    @Override
    protected int fetchWord() {
        if (!model68030) return super.fetchWord();
        fetch030 = true;
        try {
            if ((pc & 1) != 0) {
                prepareAccess(2, 0);
                throw new BusError(pc, true, true);
            }
            return super.fetchWord();
        } finally {
            fetch030 = false;
        }
    }

    @Override
    protected void prepareAccess(int bytes, int value) {
        if (!model68030) {
            super.prepareAccess(bytes, value);
            return;
        }
        accessSize030 = bytes;
        accessValue030 = value;
        accessInstruction030 = fetch030;
        accessFC030 =
                alternateFC030 >= 0
                        ? alternateFC030
                        : (isSupervisor() ? 4 : 0) | (fetch030 ? 2 : 1);
    }

    @Override
    protected BusError transferFault(BusError error, int logical, int bytes, int value) {
        if (!model68030) return super.transferFault(error, logical, bytes, value);
        accessSize030 = bytes;
        accessValue030 = value;
        return error.address == logical
                ? error
                : new BusError(logical, error.read, error.addressError);
    }

    private boolean transparent030(int tt, int address, int fc, boolean write) {
        return (tt & 0x8000) != 0
                && ((address ^ tt) & ~((tt & 0x00ff0000) << 8 | 0x00ffffff)) == 0
                && ((fc ^ (tt >>> 4)) & ~(tt & 7) & 7) == 0
                && ((tt & 0x100) != 0 || ((tt & 0x200) == 0) == write);
    }

    private int descriptorRead030(int address) {
        boolean old = physical030;
        physical030 = true;
        try {
            return readPhysicalLong(address);
        } finally {
            physical030 = old;
        }
    }

    private void descriptorWrite030(int address, int value) {
        boolean old = physical030;
        physical030 = true;
        try {
            writePhysicalLong(address, value);
        } finally {
            physical030 = old;
        }
    }

    @Override
    protected int read16(int address) {
        if (!model68030) return super.read16(address);
        try {
            prepareAccess(2, 0);
            if ((address & 1) != 0) return readByte(address) << 8 | readByte(address + 1);
            return super.read16(translateAddress(address, false));
        } catch (BusError e) {
            throw transferFault(e, address, 2, 0);
        }
    }

    @Override
    protected int read32(int address) {
        if (!model68030) return super.read32(address);
        try {
            prepareAccess(4, 0);
            if ((address & 1) != 0)
                return readByte(address) << 24
                        | readByte(address + 1) << 16
                        | readByte(address + 2) << 8
                        | readByte(address + 3);
            if (crossesTranslationPage(address, 4))
                return read16(address) << 16 | read16(address + 2);
            return super.read32(translateAddress(address, false));
        } catch (BusError e) {
            throw transferFault(e, address, 4, 0);
        }
    }

    @Override
    protected void write16(int address, int value) {
        if (!model68030) {
            super.write16(address, value);
            return;
        }
        try {
            prepareAccess(2, value);
            if ((address & 1) != 0) {
                writeByte(address, value >>> 8);
                writeByte(address + 1, value);
                return;
            }
            super.write16(translateAddress(address, true), value);
        } catch (BusError e) {
            throw transferFault(e, address, 2, value);
        }
    }

    @Override
    protected void write32(int address, int value) {
        if (!model68030) {
            super.write32(address, value);
            return;
        }
        try {
            prepareAccess(4, value);
            if ((address & 1) != 0) {
                writeByte(address, value >>> 24);
                writeByte(address + 1, value >>> 16);
                writeByte(address + 2, value >>> 8);
                writeByte(address + 3, value);
                return;
            }
            if (crossesTranslationPage(address, 4)) {
                write16(address, value >>> 16);
                write16(address + 2, value);
                return;
            }
            super.write32(translateAddress(address, true), value);
        } catch (BusError e) {
            throw transferFault(e, address, 4, value);
        }
    }

    @Override
    protected int translateAddress(int address, boolean write) {
        if (!model68030) return super.translateAddress(address, write);
        if (physical030 || (accessFC030 & 7) == 7) return address;
        int fc = accessFC030;
        if (transparent030(tt030_0, address, fc, write)
                || transparent030(tt030_1, address, fc, write)
                || tc030 >= 0) return address;
        int mask = pageMask030(), logical = address & ~mask;
        for (int i = 0; i < 22; i++)
            if (atcValid[i] && atcLogical[i] == logical && atcFC[i] == fc) {
                int status = atcStatus[i];
                if (write && (status & 0x200) == 0 && (status & 0xac00) == 0) {
                    atcValid[i] = false;
                    break;
                }
                touch030(i);
                if ((status & 0xa400) != 0 || write && (status & 0x800) != 0)
                    throw new BusError(address, !write);
                return atcPhysical[i] | (address & mask);
            }
        walk030(address, fc, write, 0);
        int i = 0;
        while (i < 22 && atcValid[i]) i++;
        if (i == 22) {
            i = 0;
            while (i < 22 && atcHistory[i]) i++;
            if (i == 22) {
                Arrays.fill(atcHistory, false);
                i = 0;
            }
        }
        atcValid[i] = true;
        atcLogical[i] = logical;
        atcFC[i] = fc;
        atcPhysical[i] = walkPhysical030 & ~mask;
        atcStatus[i] = walkStatus030;
        touch030(i);
        if ((walkStatus030 & 0xa400) != 0 || write && (walkStatus030 & 0x800) != 0)
            throw new BusError(address, !write);
        return atcPhysical[i] | (address & mask);
    }

    private void touch030(int index) {
        atcHistory[index] = true;
        for (boolean b : atcHistory) if (!b) return;
        Arrays.fill(atcHistory, false);
        atcHistory[index] = true;
    }

    private boolean limit030(int descriptor, int index) {
        int limit = (descriptor >>> 16) & 0x7fff;
        return descriptor < 0 ? index < limit : index > limit;
    }
    /** Variable A/B/C/D tables, optional FC level, short/long and indirect descriptors. */
    private void walk030(int address, int fc, boolean write, int testLevel) {
        walkStatus030 = walkAddress030 = walkPhysical030 = 0;
        long root = (tc030 & 0x02000000) != 0 && (fc & 4) != 0 ? srp030 : crp030;
        int hi = (int) (root >>> 32) & ~0xfffc,
                lo = (int) root,
                size = 8,
                depth = 0,
                table = 0,
                shift = 32 - ((tc030 >>> 16) & 15);
        boolean fcl = (tc030 & 0x01000000) != 0, indirect = false;
        int last = 0;
        while (last < 4 && ((tc030 >>> ((3 - last) * 4)) & 15) != 0) last++;
        try {
            for (int guard = 0; guard < 8; guard++) {
                int kind = hi & 3;
                if (kind == 0) {
                    walkStatus030 |= 0x400;
                    break;
                }
                if (depth > 0 && !(kind != 1 && table >= last && !fcl)) {
                    if (size == 8 && (hi & 0x100) != 0 && (fc & 4) == 0) walkStatus030 |= 0x2000;
                    if ((hi & 4) != 0) walkStatus030 |= 0x800;
                    if (testLevel == 0 && (walkStatus030 & 0x2000) == 0) {
                        int updated = hi | 8;
                        if (kind == 1 && write && (walkStatus030 & 0x800) == 0) updated |= 16;
                        if (updated != hi) {
                            descriptorWrite030(walkAddress030, updated);
                            hi = updated;
                        }
                    }
                }
                if (kind == 1) {
                    if (depth > 0 && (hi & 16) != 0) walkStatus030 |= 0x200;
                    int remainder = 0;
                    if (table < last) {
                        int bits = (tc030 >>> ((3 - table) * 4)) & 15;
                        int index = (address >>> (shift - bits)) & ((1 << bits) - 1);
                        if (size == 8 && (!fcl || depth > 0) && limit030(hi, index)) {
                            walkStatus030 |= 0x4400;
                            break;
                        }
                        // Unconsumed table fields add to the page base (not OR).
                        int ps = (tc030 >>> 20) & 15;
                        remainder =
                                address & (shift == 32 ? -1 : (1 << shift) - 1) & ~((1 << ps) - 1);
                    }
                    walkPhysical030 = ((size == 4 ? hi : lo) & 0xffffff00) + remainder;
                    break;
                }
                if (testLevel > 0 && depth == testLevel) break;
                int nextSize = kind == 2 ? 4 : 8, where;
                if (fcl) {
                    where = ((size == 4 ? hi : lo) & ~15) + fc * nextSize;
                    fcl = false;
                } else if (table < last) {
                    int bits = (tc030 >>> ((3 - table) * 4)) & 15;
                    shift -= bits;
                    int index = (address >>> shift) & ((1 << bits) - 1);
                    if (size == 8 && limit030(hi, index)) {
                        walkStatus030 |= 0x4400;
                        break;
                    }
                    where = ((size == 4 ? hi : lo) & ~15) + index * nextSize;
                    table++;
                } else {
                    if (indirect) {
                        walkStatus030 |= 0x400;
                        break;
                    }
                    where = (size == 4 ? hi : lo) & ~3;
                    indirect = true;
                }
                int h = descriptorRead030(where),
                        l = nextSize == 8 ? descriptorRead030(where + 4) : 0;
                walkAddress030 = where;
                depth++;
                hi = h;
                lo = l;
                size = nextSize;
                if (indirect && (hi & 3) != 1) {
                    walkStatus030 |= 0x400;
                    break;
                }
            }
        } catch (BusError e) {
            walkStatus030 |= 0x8400;
        }
        if (testLevel > 0) walkStatus030 = (walkStatus030 & ~7) | (depth & 7);
    }

    private boolean validTC030(int value) {
        if (value >= 0) return true;
        int sum = (value >>> 16) & 15, ps = (value >>> 20) & 15;
        sum += ps;
        for (int n = 12; n >= 0; n -= 4) {
            int b = (value >>> n) & 15;
            if (b == 0) break;
            sum += b;
        }
        return ps >= 8 && sum == 32;
    }

    private int functionCode030(int ext) {
        switch (ext & 24) {
            case 0:
                return (ext & 1) == 0 ? sfc : dfc;
            case 8:
                return d[ext & 7] & 7;
            case 16:
                return ext & 7;
            default:
                return -1;
        }
    }

    private boolean mmuEA030(int opcode) {
        int mode = (opcode >>> 3) & 7;
        return mode == 2 || mode == 5 || mode == 6 || mode == 7 && (opcode & 7) < 2;
    }

    @Override
    protected void executeOpcode(int opcode) {
        if (!model68030) {
            super.executeOpcode(opcode);
            return;
        }
        if ((opcode & 0xffc0) != 0xf000) {
            super.executeOpcode(opcode);
            return;
        }
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        int ext = fetchWord(), group = (ext >>> 13) & 7;
        if (group == 1) { // PLOAD / PFLUSH
            int mode = (ext >>> 8) & 31, fc = functionCode030(ext), mask = (ext >>> 5) & 7;
            if (mode == 4 && (ext & 127) == 0) {
                flush030();
                cl += 8;
                return;
            }
            if (fc < 0
                    || mode != 0 && mode != 2 && mode != 16 && mode != 24
                    || ((mode == 0 || mode == 2) && (ext & 0x1e0) != 0)) {
                raiseException(VEC_LINE_F);
                return;
            }
            int ea = 0;
            if (mode != 16) {
                if (!mmuEA030(opcode)) {
                    raiseException(VEC_LINE_F);
                    return;
                }
                ea = calcEA((opcode >>> 3) & 7, opcode & 7, SIZE_LONG);
            }
            for (int i = 0; i < 22; i++)
                if (atcValid[i]
                        && (mode < 4
                                ? atcLogical[i] == (ea & ~pageMask030())
                                : (atcFC[i] & mask) == (fc & mask)
                                        && (mode != 24 || atcLogical[i] == (ea & ~pageMask030()))))
                    atcValid[i] = false;
            if (mode < 4) { // PLOAD must populate even with translation disabled.
                walk030(ea, fc, (ext & 0x200) == 0, 0);
                int i = 0;
                while (i < 21 && atcValid[i]) i++;
                atcValid[i] = true;
                atcLogical[i] = ea & ~pageMask030();
                atcFC[i] = fc;
                atcPhysical[i] = walkPhysical030 & ~pageMask030();
                atcStatus[i] = walkStatus030;
                touch030(i);
            }
            cl += 16;
            return;
        }
        if (!mmuEA030(opcode)) {
            raiseException(VEC_LINE_F);
            return;
        }
        if (group == 4) { // PTEST: table walk or ATC probe; never changes U/M.
            int fc = functionCode030(ext), level = (ext >>> 10) & 7;
            if (fc < 0 || level == 0 && (ext & 0x100) != 0) {
                raiseException(VEC_LINE_F);
                return;
            }
            int ea = calcEA((opcode >>> 3) & 7, opcode & 7, SIZE_LONG);
            if (level > 0) {
                walk030(ea, fc, (ext & 0x200) == 0, level);
                mmusr030 = walkStatus030;
                if ((ext & 0x100) != 0) a[(ext >>> 5) & 7] = walkAddress030;
            } else {
                mmusr030 = 0x400;
                if (transparent030(tt030_0, ea, fc, (ext & 0x200) == 0)
                        || transparent030(tt030_1, ea, fc, (ext & 0x200) == 0)) mmusr030 = 0x40;
                else
                    for (int i = 0; i < 22; i++)
                        if (atcValid[i]
                                && atcLogical[i] == (ea & ~pageMask030())
                                && atcFC[i] == fc) {
                            int status = atcStatus[i];
                            mmusr030 = (status & 0xa400) != 0 ? 0x8400 : status & 0xa00;
                            break;
                        }
            }
            cl += 16;
            return;
        }
        int preg = (ext >>> 10) & 31;
        boolean out = (ext & 0x200) != 0, fd = (ext & 0x100) != 0;
        if ((ext & 255) != 0
                || out && fd
                || preg != 2 && preg != 3 && preg != 16 && preg != 18 && preg != 19 && preg != 24
                || preg == 24 && fd) {
            raiseException(VEC_LINE_F);
            return;
        }
        int ea = calcEA((opcode >>> 3) & 7, opcode & 7, SIZE_LONG);
        if (out) {
            switch (preg) {
                case 2:
                    write32(ea, tt030_0);
                    break;
                case 3:
                    write32(ea, tt030_1);
                    break;
                case 16:
                    write32(ea, tc030);
                    break;
                case 18:
                case 19:
                    long root = preg == 18 ? srp030 : crp030;
                    write32(ea, (int) (root >>> 32));
                    write32(ea + 4, (int) root);
                    break;
                case 24:
                    write16(ea, mmusr030);
                    break;
            }
        } else {
            int value = preg == 24 ? read16(ea) : read32(ea);
            switch (preg) {
                case 2:
                    tt030_0 = value & 0xffff8777;
                    break;
                case 3:
                    tt030_1 = value & 0xffff8777;
                    break;
                case 16:
                    tc030 = value & 0x83ffffff;
                    if (!validTC030(tc030)) {
                        tc030 &= 0x7fffffff;
                        if (!fd) flush030();
                        raiseException(56 * 4);
                        return;
                    }
                    break;
                case 18:
                case 19:
                    long root = ((long) value << 32) | (read32(ea + 4) & 0xffffffffL);
                    if (preg == 18) srp030 = root;
                    else crp030 = root;
                    if ((value & 3) == 0) {
                        raiseException(56 * 4);
                        return;
                    }
                    break;
                case 24:
                    mmusr030 = value;
                    break;
            }
            if (!fd && preg != 24) flush030();
        }
        cl += 16;
    }

    @Override
    protected void opMOVECtoControl() {
        if (model68030) movec030(true);
        else super.opMOVECtoControl();
    }

    @Override
    protected void opMOVECfromControl() {
        if (model68030) movec030(false);
        else super.opMOVECfromControl();
    }

    private void movec030(boolean write) {
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        int ext = fetchWord(), reg = ext & 4095, rn = (ext >>> 12) & 7;
        if (reg != 0 && reg != 1 && reg != 2 && (reg < 0x800 || reg > 0x804)) {
            raiseException(VEC_ILLEGAL);
            return;
        }
        if (write) setControlReg(reg, (ext & 0x8000) != 0 ? a[rn] : d[rn]);
        else if ((ext & 0x8000) != 0) a[rn] = getControlReg(reg);
        else d[rn] = getControlReg(reg);
        cl += 12;
    }

    @Override
    protected void setControlReg(int reg, int value) {
        if (model68030 && reg == CR_CACR) value &= 0x3f1f;
        if (model68030 && reg == CR_CAAR) value &= 0xfc;
        super.setControlReg(reg, value);
    }

    @Override
    protected int getControlReg(int reg) {
        int value = super.getControlReg(reg);
        return model68030 && reg == CR_CACR ? value & 0x3313 : value;
    }

    @Override
    protected void opMOVES(int size, int opcode) {
        if (!model68030) {
            super.opMOVES(size, opcode);
            return;
        }
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        int mode = (opcode >>> 3) & 7, ext = fetchWord(), rn = (ext >>> 12) & 7;
        boolean write = (ext & 0x800) != 0, ar = (ext & 0x8000) != 0;
        if (mode < 2 || mode == 7 && (opcode & 7) >= 4 || write && mode == 7 && (opcode & 7) >= 2) {
            raiseException(VEC_ILLEGAL);
            return;
        }
        int ea = calcEA(mode, opcode & 7, size);
        alternateFC030 = write ? dfc : sfc;
        try {
            if (write) writeEA(ea, size, ar ? a[rn] : d[rn]);
            else {
                int value = readEA(ea, size);
                if (ar)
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
            alternateFC030 = -1;
        }
        cl += 16;
    }

    @Override
    protected void raiseBusError(BusError error) {
        if (!model68030) {
            super.raiseBusError(error);
            return;
        }
        instructionTimingAllowed = false;
        if (fault030) {
            cpuStopped = true;
            return;
        }
        fault030 = true;
        int oldSR = sr, originalPC = currentOpcodePC, size = accessSize030, value = accessValue030;
        int status =
                accessFC030
                        | (error.read ? 0x40 : 0)
                        | (size == 1 ? 0x10 : size == 2 ? 0x20 : 0)
                        | (accessInstruction030 ? 0x5000 : 0x100);
        if (restart030) {
            System.arraycopy(restartD030, 0, d, 0, 8);
            System.arraycopy(restartA030, 0, a, 0, 8);
            sr = restartSR030;
            oldSR = sr;
        }
        try {
            setSupervisorMode(true);
            clearTrace();
            int vector = error.addressError ? VEC_ADDRESS_ERROR : VEC_BUS_ERROR;
            int length = error.addressError ? 12 : 92;
            a[7] -= length;
            for (int n = 0; n < length; n += 2) write16(a[7] + n, 0);
            write16(a[7], oldSR);
            write32(a[7] + 2, originalPC);
            write16(a[7] + 6, (error.addressError ? 0x2000 : 0xb000) | vector);
            if (error.addressError) write32(a[7] + 8, error.address);
            else {
                write16(a[7] + 10, status);
                write16(a[7] + 14, currentOpcode);
                write32(a[7] + 16, error.address);
                write32(a[7] + 24, value);
                write32(a[7] + 36, originalPC);
                write32(a[7] + 44, error.address);
            }
            lastExceptionVector = vector;
            lastExceptionPC = originalPC;
            pc = read32(vbr + vector);
            cl += 50;
        } catch (BusError doubleFault) {
            cpuStopped = true;
        } finally {
            fault030 = false;
        }
    }

    @Override
    protected void processInterrupt(int level) {
        if (!model68030 || (sr & (SR_S | SR_M)) != (SR_S | SR_M)) {
            super.processInterrupt(level);
            return;
        }
        int oldSR = sr, returnPC = pc;
        super.processInterrupt(level);
        int vector = read16(a[7] + 6) & 4095;
        setSR(sr & ~SR_M);
        pushWord(0x1000 | vector);
        pushLong(returnPC);
        pushWord(oldSR);
        cl += 16;
    }

    @Override
    protected void raiseException(int vector) {
        if (!model68030
                || vector != VEC_DIVZERO
                        && vector != VEC_CHK
                        && vector != VEC_TRAPV
                        && vector != VEC_TRACE) {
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
        pushWord(0x2000 | vector);
        pushLong(pc);
        pushWord(oldSR);
        pc = read32(vbr + vector);
        cl += 34;
    }

    @Override
    protected void opRTE() {
        if (!model68030) {
            super.opRTE();
            return;
        }
        if (!isSupervisor()) {
            raisePrivilegeViolation();
            return;
        }
        for (int n = 0; n < 8; n++) {
            int at = a[7], fmt = read16(at + 6) >>> 12, ns = read16(at), np = read32(at + 2);
            int length =
                    fmt == 0 || fmt == 1
                            ? 8
                            : fmt == 2 ? 12 : fmt == 9 ? 20 : fmt == 10 ? 32 : fmt == 11 ? 92 : 0;
            if (length == 0) {
                raiseException(VEC_FORMAT);
                return;
            }
            a[7] += length;
            setSR(ns);
            cl += 20;
            if (fmt != 1) {
                pc = np;
                return;
            }
        }
        raiseException(VEC_FORMAT);
    }

    private static final Register[] REGISTERS030;

    static {
        String[] names = {"TC", "TT0", "TT1", "MMUSR", "CRP.HI", "CRP.LO", "SRP.HI", "SRP.LO"};
        REGISTERS030 = new Register[33];
        System.arraycopy(REGISTERS, 0, REGISTERS030, 0, 25);
        for (int i = 0; i < 8; i++) REGISTERS030[25 + i] = new Register(names[i], i == 3 ? 16 : 32);
    }

    @Override
    public Register[] getRegisters() {
        return model68030 ? REGISTERS030 : super.getRegisters();
    }

    @Override
    public int getRegisterValue(int i) {
        if (!model68030 || i < 25) return super.getRegisterValue(i);
        switch (i - 25) {
            case 0:
                return tc030;
            case 1:
                return tt030_0;
            case 2:
                return tt030_1;
            case 3:
                return mmusr030;
            case 4:
                return (int) (crp030 >>> 32);
            case 5:
                return (int) crp030;
            case 6:
                return (int) (srp030 >>> 32);
            case 7:
                return (int) srp030;
            default:
                return 0;
        }
    }
}
