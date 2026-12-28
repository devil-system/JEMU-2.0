/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      NEC uPD77C25 as used by the SNES DSP-1 family.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.snes;

/**
 * NEC uPD77C25 as used by the SNES DSP-1 family. The DSP program/data ROM is external to the
 * cartridge; this class intentionally executes that ROM rather than approximating the individual
 * DSP-1 commands on the host CPU.
 *
 * <p>This is a direct Java port of JGenesis' uPD77C25 instruction core.
 */
final class UPD77C25 {
    private static final int PROGRAM_WORDS = 2048;
    private static final int DATA_WORDS = 1024;
    private static final int RAM_WORDS = 256;
    private static final long DSP_CLOCK = 8_000_000L;

    private final int[] programRom = new int[PROGRAM_WORDS];
    private final int[] dataRom = new int[DATA_WORDS];
    private final int[] ram = new int[RAM_WORDS];
    private final int[] stack = new int[4];
    private final long snesClock;

    private int dp, rp = 0x3FF, pc, stackIndex;
    private int k, l, accumulatorA, accumulatorB, tr, trb, so, dr;
    private boolean za, ca, s0a, s1a, ov0a, ov1a;
    private boolean zb, cb, s0b, s1b, ov0b, ov1b;
    private boolean requestForMaster, userFlag0, userFlag1, drBusy, eightBitDr;
    private boolean idling;
    private long clockProduct;

    UPD77C25(byte[] firmware, boolean pal) {
        snesClock = pal ? 21_281_370L : 21_477_272L;
        loadFirmware(firmware);
        reset();
    }

    private void loadFirmware(byte[] firmware) {
        if (firmware == null || firmware.length < 8192) {
            throw new IllegalArgumentException("DSP-1 firmware must contain 8192 bytes");
        }
        boolean little = true;
        for (int i = 0; i < 4; i++) {
            int base = i * 3;
            if ((firmware[base] & 0xFF) == (i << 2)
                    && (firmware[base + 1] & 0xFF) == 0xC0
                    && (firmware[base + 2] & 0xFF) == 0x97) {
                little = true;
                break;
            }
            if ((firmware[base] & 0xFF) == 0x97
                    && (firmware[base + 1] & 0xFF) == 0xC0
                    && (firmware[base + 2] & 0xFF) == (i << 2)) {
                little = false;
                break;
            }
        }
        for (int i = 0; i < PROGRAM_WORDS; i++) {
            int p = i * 3;
            int a = firmware[p] & 0xFF, b = firmware[p + 1] & 0xFF, c = firmware[p + 2] & 0xFF;
            programRom[i] = little ? a | (b << 8) | (c << 16) : c | (b << 8) | (a << 16);
        }
        int dataOffset = PROGRAM_WORDS * 3;
        for (int i = 0; i < DATA_WORDS; i++) {
            int p = dataOffset + i * 2;
            int a = firmware[p] & 0xFF, b = firmware[p + 1] & 0xFF;
            dataRom[i] = little ? a | (b << 8) : b | (a << 8);
        }
    }

    void reset() {
        dp = 0;
        rp = 0x3FF;
        pc = 0;
        stackIndex = 0;
        k = l = accumulatorA = accumulatorB = tr = trb = so = dr = 0;
        za = ca = s0a = s1a = ov0a = ov1a = false;
        zb = cb = s0b = s1b = ov0b = ov1b = false;
        requestForMaster = userFlag0 = userFlag1 = drBusy = eightBitDr = false;
        idling = false;
        clockProduct = 0;
    }

    void tick(int masterCycles) {
        if (idling) return;
        clockProduct += (long) masterCycles * DSP_CLOCK;
        while (clockProduct >= snesClock) {
            execute();
            clockProduct -= snesClock;
        }
    }

    int readData() {
        int value;
        if (eightBitDr) {
            requestForMaster = false;
            value = dr & 0xFF;
        } else if (drBusy) {
            drBusy = false;
            requestForMaster = false;
            value = (dr >>> 8) & 0xFF;
        } else {
            drBusy = true;
            value = dr & 0xFF;
        }
        if (!requestForMaster) idling = false;
        return value;
    }

    void writeData(int value) {
        value &= 0xFF;
        if (eightBitDr) {
            requestForMaster = false;
            dr = value;
        } else if (drBusy) {
            drBusy = false;
            requestForMaster = false;
            dr = (dr & 0x00FF) | (value << 8);
        } else {
            drBusy = true;
            dr = (dr & 0xFF00) | value;
        }
        if (!requestForMaster) idling = false;
    }

    int readStatus() {
        return (requestForMaster ? 0x80 : 0)
                | (userFlag1 ? 0x40 : 0)
                | (userFlag0 ? 0x20 : 0)
                | (drBusy ? 0x10 : 0)
                | (eightBitDr ? 0x04 : 0);
    }

    private void execute() {
        int opcode = programRom[pc];
        pc = (pc + 1) & 0x7FF;
        switch (opcode & 0xC00000) {
            case 0x000000:
            case 0x400000:
                executeAlu(opcode);
                break;
            case 0x800000:
                executeJump(opcode);
                break;
            default:
                executeLoad(opcode);
                break;
        }
    }

    private void executeAlu(int opcode) {
        int source = readRegister((opcode >>> 4) & 0x0F);
        int input = (opcode >>> 20) & 3;
        int operand;
        switch (input) {
            case 0:
                operand = ram[dp];
                break;
            case 1:
                operand = source;
                break;
            case 2:
                operand = (int) ((2L * (short) k * (short) l) >> 16);
                break;
            default:
                operand = (int) (2L * (short) k * (short) l);
                break;
        }
        operand = (short) operand;
        boolean useB = (opcode & 0x8000) != 0;
        int accumulator = useB ? accumulatorB : accumulatorA;
        int otherCarry = useB ? (ca ? 1 : 0) : (cb ? 1 : 0);
        int alu = (opcode >>> 16) & 0x0F;
        switch (alu) {
            case 0x01:
                accumulator = setBitFlags(useB, accumulator | operand);
                break;
            case 0x02:
                accumulator = setBitFlags(useB, accumulator & operand);
                break;
            case 0x03:
                accumulator = setBitFlags(useB, accumulator ^ operand);
                break;
            case 0x04:
                accumulator = sub(useB, accumulator, operand, 0);
                break;
            case 0x05:
                accumulator = add(useB, accumulator, operand, 0);
                break;
            case 0x06:
                accumulator = sub(useB, accumulator, operand, otherCarry);
                break;
            case 0x07:
                accumulator = add(useB, accumulator, operand, otherCarry);
                break;
            case 0x08:
                accumulator = sub(useB, accumulator, 1, 0);
                break;
            case 0x09:
                accumulator = add(useB, accumulator, 1, 0);
                break;
            case 0x0A:
                accumulator = setBitFlags(useB, ~accumulator);
                break;
            case 0x0B:
                {
                    boolean carry = (accumulator & 1) != 0;
                    accumulator = (short) (accumulator >> 1);
                    setShiftFlags(useB, accumulator, carry);
                    break;
                }
            case 0x0C:
                {
                    boolean carry = accumulator < 0;
                    accumulator = (short) ((accumulator << 1) | otherCarry);
                    setShiftFlags(useB, accumulator, carry);
                    break;
                }
            case 0x0D:
                accumulator = setBitFlags(useB, (accumulator << 2) | 3);
                break;
            case 0x0E:
                accumulator = setBitFlags(useB, (accumulator << 4) | 15);
                break;
            case 0x0F:
                accumulator =
                        setBitFlags(
                                useB, ((accumulator & 0xFF) << 8) | ((accumulator >>> 8) & 0xFF));
                break;
            default:
                break;
        }
        if (useB) accumulatorB = (short) accumulator;
        else accumulatorA = (short) accumulator;
        writeRegister(opcode & 0x0F, source);

        switch ((opcode >>> 13) & 3) {
            case 1:
                dp = (dp & ~0x0F) | ((dp + 1) & 0x0F);
                break;
            case 2:
                dp = (dp & ~0x0F) | ((dp - 1) & 0x0F);
                break;
            case 3:
                dp &= ~0x0F;
                break;
            default:
                break;
        }
        dp ^= ((opcode >>> 9) & 0x0F) << 4;
        if ((opcode & 0x100) != 0) rp = (rp - 1) & 0x3FF;
        if ((opcode & 0x400000) != 0) pc = popStack();
    }

    private int setBitFlags(boolean b, int value) {
        value = (short) value;
        setFlags(b, value == 0, false, value < 0, value < 0, false, false);
        return value;
    }

    private void setShiftFlags(boolean b, int value, boolean carry) {
        value = (short) value;
        setFlags(b, value == 0, carry, value < 0, value < 0, false, false);
    }

    private int add(boolean b, int a, int value, int carry) {
        int unsigned = (a & 0xFFFF) + (value & 0xFFFF) + carry;
        int result = (short) unsigned;
        setAddSubFlags(
                b,
                result,
                unsigned > 0xFFFF,
                (long) a + value + carry < Short.MIN_VALUE
                        || (long) a + value + carry > Short.MAX_VALUE);
        return result;
    }

    private int sub(boolean b, int a, int value, int borrow) {
        int unsigned = (a & 0xFFFF) - (value & 0xFFFF) - borrow;
        int result = (short) unsigned;
        setAddSubFlags(
                b,
                result,
                unsigned < 0,
                (long) a - value - borrow < Short.MIN_VALUE
                        || (long) a - value - borrow > Short.MAX_VALUE);
        return result;
    }

    private void setAddSubFlags(boolean b, int value, boolean carry, boolean overflow) {
        if (b) {
            zb = value == 0;
            cb = carry;
            s0b = value < 0;
            ov0b = overflow;
            if (overflow) {
                s1b = value < 0;
                ov1b = !ov1b;
            }
        } else {
            za = value == 0;
            ca = carry;
            s0a = value < 0;
            ov0a = overflow;
            if (overflow) {
                s1a = value < 0;
                ov1a = !ov1a;
            }
        }
    }

    private void setFlags(
            boolean b, boolean z, boolean c, boolean s0, boolean s1, boolean ov0, boolean ov1) {
        if (b) {
            zb = z;
            cb = c;
            s0b = s0;
            s1b = s1;
            ov0b = ov0;
            ov1b = ov1;
        } else {
            za = z;
            ca = c;
            s0a = s0;
            s1a = s1;
            ov0a = ov0;
            ov1a = ov1;
        }
    }

    private void executeLoad(int opcode) {
        writeRegister(opcode & 0x0F, opcode >>> 6);
    }

    private void executeJump(int opcode) {
        int jumpAddr = ((opcode & 0xFFFF) >>> 2) & 0x7FF;
        int condition = (opcode >>> 13) & 0x1FF;
        boolean jump;
        switch (condition) {
            case 0x000:
                jumpAddr = so & 0x7FF;
                jump = true;
                break;
            case 0x080:
                jump = !ca;
                break;
            case 0x082:
                jump = ca;
                break;
            case 0x084:
                jump = !cb;
                break;
            case 0x086:
                jump = cb;
                break;
            case 0x088:
                jump = !za;
                break;
            case 0x08A:
                jump = za;
                break;
            case 0x08C:
                jump = !zb;
                break;
            case 0x08E:
                jump = zb;
                break;
            case 0x090:
                jump = !ov0a;
                break;
            case 0x092:
                jump = ov0a;
                break;
            case 0x094:
                jump = !ov0b;
                break;
            case 0x096:
                jump = ov0b;
                break;
            case 0x098:
                jump = !ov1a;
                break;
            case 0x09A:
                jump = ov1a;
                break;
            case 0x09C:
                jump = !ov1b;
                break;
            case 0x09E:
                jump = ov1b;
                break;
            case 0x0A0:
                jump = !s0a;
                break;
            case 0x0A2:
                jump = s0a;
                break;
            case 0x0A4:
                jump = !s0b;
                break;
            case 0x0A6:
                jump = s0b;
                break;
            case 0x0A8:
                jump = !s1a;
                break;
            case 0x0AA:
                jump = s1a;
                break;
            case 0x0AC:
                jump = !s1b;
                break;
            case 0x0AE:
                jump = s1b;
                break;
            case 0x0B0:
                jump = (dp & 0x0F) == 0;
                break;
            case 0x0B1:
                jump = (dp & 0x0F) != 0;
                break;
            case 0x0B2:
                jump = (dp & 0x0F) == 0x0F;
                break;
            case 0x0B3:
                jump = (dp & 0x0F) != 0x0F;
                break;
            case 0x0BC:
                jump = !requestForMaster;
                break;
            case 0x0BE:
                jump = requestForMaster;
                break;
            case 0x100:
                jump = true;
                break;
            case 0x140:
                pushStack(pc);
                jump = true;
                break;
            default:
                jump = false;
                break;
        }
        if (jump) {
            if (jumpAddr == ((pc - 1) & 0x7FF)) idling = true;
            pc = jumpAddr;
        }
    }

    private int readRegister(int reg) {
        switch (reg) {
            case 0:
                return trb & 0xFFFF;
            case 1:
                return accumulatorA & 0xFFFF;
            case 2:
                return accumulatorB & 0xFFFF;
            case 3:
                return tr & 0xFFFF;
            case 4:
                return dp;
            case 5:
                return rp;
            case 6:
                return dataRom[rp];
            case 7:
                return s1a ? 0x7FFF : 0x8000;
            case 8:
                requestForMaster = true;
                return dr;
            case 9:
                return dr;
            case 10:
                return readStatus() << 8;
            case 11:
            case 12:
                return so;
            case 13:
                return k & 0xFFFF;
            case 14:
                return l & 0xFFFF;
            default:
                return ram[dp];
        }
    }

    private void writeRegister(int reg, int value) {
        value &= 0xFFFF;
        switch (reg) {
            case 1:
                accumulatorA = (short) value;
                break;
            case 2:
                accumulatorB = (short) value;
                break;
            case 3:
                tr = (short) value;
                break;
            case 4:
                dp = value & 0xFF;
                break;
            case 5:
                rp = value & 0x3FF;
                break;
            case 6:
                dr = value;
                requestForMaster = true;
                break;
            case 7:
                userFlag1 = (value & 0x4000) != 0;
                userFlag0 = (value & 0x2000) != 0;
                eightBitDr = (value & 0x0400) != 0;
                break;
            case 8:
            case 9:
                so = value;
                break;
            case 10:
                k = (short) value;
                break;
            case 11:
                k = (short) value;
                l = (short) dataRom[rp];
                break;
            case 12:
                l = (short) value;
                k = (short) ram[(dp | 0x40) & 0xFF];
                break;
            case 13:
                l = (short) value;
                break;
            case 14:
                trb = (short) value;
                break;
            case 15:
                ram[dp] = value;
                break;
            default:
                break;
        }
    }

    private void pushStack(int value) {
        stack[stackIndex] = value & 0x7FF;
        stackIndex = (stackIndex + 1) & 3;
    }

    private int popStack() {
        stackIndex = (stackIndex - 1) & 3;
        return stack[stackIndex];
    }
}
