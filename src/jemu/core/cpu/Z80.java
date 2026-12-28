/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Executes Zilog Z80 instructions, flags, interrupts and bus cycles.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import jemu.core.*;
import jemu.core.device.*;

public class Z80 extends Processor {

    // Standard registers
    public static final int B = 0;
    public static final int C = 1;
    public static final int D = 2;
    public static final int E = 3;
    public static final int H = 4;
    public static final int L = 5;
    public static final int F = 6;
    public static final int A = 7;

    // Alternate register set
    public static final int B1 = 8;
    public static final int C1 = 9;
    public static final int D1 = 10;
    public static final int E1 = 11;
    public static final int H1 = 12;
    public static final int L1 = 13;
    public static final int F1 = 14;
    public static final int A1 = 15;

    // Declarations for get/setWordReg function
    public static final int BC = 0;
    public static final int DE = 2;
    public static final int HL = 4;
    public static final int AF = 6;

    // Flags
    public static final int FS = 0x80;
    public static final int FZ = 0x40;
    public static final int F5 = 0x20;
    public static final int FH = 0x10;
    public static final int F3 = 0x08;
    public static final int FPV = 0x04;
    public static final int FN = 0x02;
    public static final int FC = 0x01;

    protected static final int FLAG_MASK_LDIR = 0xc1;
    protected static final int FLAG_MASK_CPIR = 0xfa;
    protected static final int FLAG_MASK_CPL = 0xc5;
    protected static final int FLAG_MASK_ADDHL = 0xc4;
    protected static final int FLAG_MASK_RLCA = 0xc4;
    protected static final int FLAG_MASK_RLD = 0x01;
    protected static final int FLAG_MASK_BIT = 0x01;
    protected static final int FLAG_MASK_IN = 0x01;
    protected static final int FLAG_MASK_INI = 0xe8;
    protected static final int FLAG_MASK_SCF_NORMAL = 0xed;
    protected static final int FLAG_MASK_SCF_CLEAR = 0xc5;

    // Parity values
    protected static int[] PARITY = new int[256];

    static {
        for (int i = 0; i < 256; i++) {
            int p = (i & 0x01) == 0 ? FPV : 0;
            if ((i & 0x02) != 0) p ^= FPV;
            if ((i & 0x04) != 0) p ^= FPV;
            if ((i & 0x08) != 0) p ^= FPV;
            if ((i & 0x10) != 0) p ^= FPV;
            if ((i & 0x20) != 0) p ^= FPV;
            if ((i & 0x40) != 0) p ^= FPV;
            if ((i & 0x80) != 0) p ^= FPV;
            PARITY[i] = p;
        }
    }

    // Register set
    protected int[] reg = new int[16];

    // 16-bit only registers
    protected int SP, PC, IX, IY;
    public int I;
    public int R;
    protected int R7, IM;

    // Hidden MEMPTR register
    protected int MEMPTR;

    // Flag used for SCF/CCF
    protected int scfMask;

    // Interrupt flip-flops
    protected boolean IFF1, IFF2;

    // Currently executing a HALT instruction?
    protected boolean inHalt = false;

    // Flag to cause an interrupt to execute
    protected boolean interruptExecute = false;

    // Interrupt Vector
    protected int interruptVector = 0xff;
    /** True only while ED OUT (C),r/0 presents its I/O write. */
    protected boolean extendedOutputCycle = false;

    // Z80 WAIT signal
    protected boolean wait = false;

    // Standard, Interrupt and Current Fetchers
    protected Fetcher standardFetcher = new Fetcher();
    protected Fetcher interruptFetcher = new InterruptFetcher();
    protected Fetcher fetcher = standardFetcher;

    // CPU extension handler for ED FE hooks (disk BIOS etc.)
    protected CpuExtensionHandler cpuExtensionHandler;

    public Z80(long cyclesPerSecond) {
        super("Zilog Z80", cyclesPerSecond);
    }

    // ========================================================================
    // CPU Extension Handler interface and setter
    // ========================================================================

    /**
     * Interface for handling CPU extension hooks (ED FE sequences). Used by the MSX2 emulator for
     * disk BIOS patching.
     */
    public interface CpuExtensionHandler {
        /**
         * Handle a CPU extension at the given PC.
         *
         * @param pc the address of the ED byte
         * @return true if handled (Z80 should let the following C9/RET execute), false if not
         *     handled (treat as NOP)
         */
        boolean handleCpuExtension(int pc);
    }

    /** Set the CPU extension handler for ED FE hooks. */
    public void setCpuExtensionHandler(Object handler) {
        if (handler instanceof CpuExtensionHandler) {
            this.cpuExtensionHandler = (CpuExtensionHandler) handler;
        } else if (handler != null) {
            // Wrap an MSX2 instance that has handleCpuExtension method
            // via reflection for backward compatibility
            final Object target = handler;
            this.cpuExtensionHandler =
                    new CpuExtensionHandler() {
                        private java.lang.reflect.Method method;

                        {
                            try {
                                method =
                                        target.getClass()
                                                .getMethod("handleCpuExtension", int.class);
                            } catch (NoSuchMethodException e) {
                                System.err.println(
                                        "Z80: CpuExtensionHandler target has no handleCpuExtension(int) method");
                                method = null;
                            }
                        }

                        @Override
                        public boolean handleCpuExtension(int pc) {
                            if (method == null) return false;
                            try {
                                return (Boolean) method.invoke(target, pc);
                            } catch (Exception e) {
                                e.printStackTrace();
                                return false;
                            }
                        }
                    };
        } else {
            this.cpuExtensionHandler = null;
        }
    }

    // ========================================================================
    // Reset
    // ========================================================================

    @Override
    public void reset() {
        super.reset();
        for (int i = 0; i < reg.length; i++) {
            reg[i] = 0xff;
        }
        IX = IY = SP = 0xffff;
        PC = 0;
        I = R = R7 = IM = MEMPTR = 0;
        IFF1 = IFF2 = false;
        interruptPending = 0;
        interruptExecute = inHalt = false;
        extendedOutputCycle = false;
        scfMask = FLAG_MASK_SCF_CLEAR;
    }

    public void setInterruptVector(int value) {
        this.interruptVector = value & 0xFF;
    }

    // ========================================================================
    // Register getters - Individual 8-bit registers
    // ========================================================================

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
        return reg[F];
    }

    // ========================================================================
    // Register getters - 16-bit register pairs
    // ========================================================================

    public int getAF() {
        return getqq(AF);
    }

    public int getBC() {
        return getqq(BC);
    }

    public int getDE() {
        return getqq(DE);
    }

    public int getHL() {
        return getqq(HL);
    }

    public int getIX() {
        return IX;
    }

    public int getIY() {
        return IY;
    }

    public int getSP() {
        return SP;
    }

    public int getPC() {
        return PC;
    }

    public int getStackPointer() {
        return SP;
    }

    public int getMEMPTR() {
        return MEMPTR & 0xffff;
    }

    public int getIM() {
        return IM;
    }

    // ========================================================================
    // Register getters - Alternate register set
    // ========================================================================

    public int getAF1() {
        return reg[F1] | (reg[A1] << 8);
    }

    public int getBC1() {
        return getqq(B1);
    }

    public int getDE1() {
        return getqq(D1);
    }

    public int getHL1() {
        return getqq(H1);
    }

    // ========================================================================
    // Register getters - Flags
    // ========================================================================

    public boolean getCarry() {
        return (reg[F] & FC) != 0;
    }

    public boolean getZero() {
        return (reg[F] & FZ) != 0;
    }

    public boolean getSign() {
        return (reg[F] & FS) != 0;
    }

    public boolean getHalf() {
        return (reg[F] & FH) != 0;
    }

    public boolean getParity() {
        return (reg[F] & FPV) != 0;
    }

    public boolean getNFlag() {
        return (reg[F] & FN) != 0;
    }

    public boolean getIFF1() {
        return IFF1;
    }

    public boolean getIFF2() {
        return IFF2;
    }

    public boolean isInHalt() {
        return inHalt;
    }

    public boolean isWait() {
        return wait;
    }

    // ========================================================================
    // Register setters - Individual 8-bit registers
    // ========================================================================

    public void setA(int value) {
        reg[A] = value & 0xFF;
    }

    public void setB(int value) {
        reg[B] = value & 0xFF;
    }

    public void setC(int value) {
        reg[C] = value & 0xFF;
    }

    public void setD(int value) {
        reg[D] = value & 0xFF;
    }

    public void setE(int value) {
        reg[E] = value & 0xFF;
    }

    public void setH(int value) {
        reg[H] = value & 0xFF;
    }

    public void setL(int value) {
        reg[L] = value & 0xFF;
    }

    public void setF(int value) {
        reg[F] = value & 0xFF;
    }

    // ========================================================================
    // Register setters - 16-bit register pairs
    // ========================================================================

    public void setAF(int value) {
        setqq(AF, value);
    }

    public void setBC(int value) {
        setqq(BC, value);
    }

    public void setDE(int value) {
        setqq(DE, value);
    }

    public void setHL(int value) {
        setqq(HL, value);
    }

    public void setIX(int value) {
        IX = value & 0xffff;
    }

    public void setIY(int value) {
        IY = value & 0xffff;
    }

    public void setSP(int value) {
        SP = value & 0xffff;
    }

    public void setPC(int value) {
        PC = value & 0xffff;
    }

    public void setIM(int value) {
        IM = value & 0xff;
    }

    public void setR(int value) {
        R = value & 0xff;
        R7 = value & 0x80;
    }

    public void setI(int value) {
        I = value & 0xff;
    }

    // ========================================================================
    // Register setters - Alternate register set
    // ========================================================================

    public void setAF1(int value) {
        reg[F1] = value & 0xff;
        reg[A1] = (value >> 8) & 0xff;
    }

    public void setBC1(int value) {
        setqq(B1, value);
    }

    public void setDE1(int value) {
        setqq(D1, value);
    }

    public void setHL1(int value) {
        setqq(H1, value);
    }

    // ========================================================================
    // Register setters - Flags
    // ========================================================================

    public void setCarry(boolean value) {
        if (value) reg[F] |= FC;
        else reg[F] &= ~FC;
    }

    public void setZero(boolean value) {
        if (value) reg[F] |= FZ;
        else reg[F] &= ~FZ;
    }

    public void setIFF1(boolean value) {
        IFF1 = value;
    }

    public void setIFF2(boolean value) {
        IFF2 = value;
    }

    public void setWait(boolean value) {
        wait = value;
    }

    /** Allows machine-specific Z80s to qualify an externally asserted WAIT. */
    protected boolean waitAsserted() {
        return wait;
    }

    // ========================================================================
    // Step / Execute
    // ========================================================================

    @Override
    public void stepOver() {
        int opcode = memory.readByte(PC);
        switch (opcode) {
            case 0x76:
                runTo((PC + 1) & 0xffff);
                break;
            case 0xed:
                stepOverED();
                break;
            case 0xc4:
            case 0xcc:
            case 0xcd:
            case 0xd4:
            case 0xdc:
            case 0xe4:
            case 0xf4:
            case 0xfc:
                runTo((PC + 3) & 0xffff);
                break;
            default:
                step();
                break;
        }
    }

    protected void stepOverED() {
        int opcode = memory.readByte((PC + 1) & 0xffff);
        switch (opcode) {
            case 0xb0:
            case 0xb1:
            case 0xb2:
            case 0xb3:
            case 0xb8:
            case 0xb9:
            case 0xba:
            case 0xbb:
                runTo((PC + 2) & 0xffff);
                break;
            default:
                step();
                break;
        }
    }

    @Override
    public void step() {
        if (checkBreakpoint(PC)) {
            return;
        }
        if (interruptExecute) {
            doInterrupt();
        } else {
            executeNormal(fetchOpCode());
        }
    }

    // ========================================================================
    // Main opcode execution
    // ========================================================================

    protected void executeNormal(int opcode) {
        R++;
        switch (opcode) {
            case 0x00:
                nop();
                break;
            case 0x01:
            case 0x11:
            case 0x21:
            case 0x31:
                ldddnn(opcode, fetchWord());
                break;
            case 0x02:
                ldbca();
                break;
            case 0x03:
            case 0x13:
            case 0x23:
            case 0x33:
                incss(opcode);
                break;
            case 0x04:
            case 0x0c:
            case 0x14:
            case 0x1c:
            case 0x24:
            case 0x2c:
            case 0x3c:
                incr(opcode);
                break;
            case 0x05:
            case 0x0d:
            case 0x15:
            case 0x1d:
            case 0x25:
            case 0x2d:
            case 0x3d:
                decr(opcode);
                break;
            case 0x06:
            case 0x0e:
            case 0x16:
            case 0x1e:
            case 0x26:
            case 0x2e:
            case 0x3e:
                ldrn(opcode, fetchByte());
                break;
            case 0x07:
                rlca();
                break;
            case 0x08:
                exafaf1();
                break;
            case 0x09:
            case 0x19:
            case 0x29:
            case 0x39:
                addhlss(opcode);
                break;
            case 0x0a:
                ldabc();
                break;
            case 0x0b:
            case 0x1b:
            case 0x2b:
            case 0x3b:
                decss(opcode);
                break;
            case 0x0f:
                rrca();
                break;
            case 0x10:
                djnz();
                break;
            case 0x12:
                lddea();
                break;
            case 0x17:
                rla();
                break;
            case 0x18:
                jre((byte) fetchByte());
                break;
            case 0x1a:
                ldade();
                break;
            case 0x1f:
                rra();
                break;
            case 0x20:
                jrnze((byte) fetchByte());
                break;
            case 0x22:
                ldxxhl(fetchWord());
                break;
            case 0x27:
                daa();
                break;
            case 0x28:
                jrze((byte) fetchByte());
                break;
            case 0x2a:
                ldhlxx(fetchWord());
                break;
            case 0x2f:
                cpl();
                break;
            case 0x30:
                jrnce((byte) fetchByte());
                break;
            case 0x32:
                ldxxa(fetchWord());
                break;
            case 0x34:
                incchl();
                break;
            case 0x35:
                decchl();
                break;
            case 0x36:
                ldhln(fetchByte());
                break;
            case 0x37:
                scf();
                break;
            case 0x38:
                jrce((byte) fetchByte());
                break;
            case 0x3a:
                ldaxx(fetchWord());
                break;
            case 0x3f:
                ccf();
                break;

            case 0x40:
            case 0x41:
            case 0x42:
            case 0x43:
            case 0x44:
            case 0x45:
            case 0x47:
            case 0x48:
            case 0x49:
            case 0x4a:
            case 0x4b:
            case 0x4c:
            case 0x4d:
            case 0x4f:
            case 0x50:
            case 0x51:
            case 0x52:
            case 0x53:
            case 0x54:
            case 0x55:
            case 0x57:
            case 0x58:
            case 0x59:
            case 0x5a:
            case 0x5b:
            case 0x5c:
            case 0x5d:
            case 0x5f:
            case 0x60:
            case 0x61:
            case 0x62:
            case 0x63:
            case 0x64:
            case 0x65:
            case 0x67:
            case 0x68:
            case 0x69:
            case 0x6a:
            case 0x6b:
            case 0x6c:
            case 0x6d:
            case 0x6f:
            case 0x78:
            case 0x79:
            case 0x7a:
            case 0x7b:
            case 0x7c:
            case 0x7d:
            case 0x7f:
                ldrr(opcode);
                break;

            case 0x46:
            case 0x4e:
            case 0x56:
            case 0x5e:
            case 0x66:
            case 0x6e:
            case 0x7e:
                ldrhl(opcode);
                break;

            case 0x70:
            case 0x71:
            case 0x72:
            case 0x73:
            case 0x74:
            case 0x75:
            case 0x77:
                ldhlr(opcode);
                break;

            case 0x76:
                halt();
                break;

            case 0x80:
            case 0x81:
            case 0x82:
            case 0x83:
            case 0x84:
            case 0x85:
            case 0x87:
                addar(opcode);
                break;
            case 0x86:
                addahl();
                break;

            case 0x88:
            case 0x89:
            case 0x8a:
            case 0x8b:
            case 0x8c:
            case 0x8d:
            case 0x8f:
                adcar(opcode);
                break;
            case 0x8e:
                adcahl();
                break;

            case 0x90:
            case 0x91:
            case 0x92:
            case 0x93:
            case 0x94:
            case 0x95:
            case 0x97:
                subar(opcode);
                break;
            case 0x96:
                subahl();
                break;

            case 0x98:
            case 0x99:
            case 0x9a:
            case 0x9b:
            case 0x9c:
            case 0x9d:
            case 0x9f:
                sbcar(opcode);
                break;
            case 0x9e:
                sbcahl();
                break;

            case 0xa0:
            case 0xa1:
            case 0xa2:
            case 0xa3:
            case 0xa4:
            case 0xa5:
            case 0xa7:
                andar(opcode);
                break;
            case 0xa6:
                andahl();
                break;

            case 0xa8:
            case 0xa9:
            case 0xaa:
            case 0xab:
            case 0xac:
            case 0xad:
            case 0xaf:
                xorar(opcode);
                break;
            case 0xae:
                xorahl();
                break;

            case 0xb0:
            case 0xb1:
            case 0xb2:
            case 0xb3:
            case 0xb4:
            case 0xb5:
            case 0xb7:
                orar(opcode);
                break;
            case 0xb6:
                orahl();
                break;

            case 0xb8:
            case 0xb9:
            case 0xba:
            case 0xbb:
            case 0xbc:
            case 0xbd:
            case 0xbf:
                cpar(opcode);
                break;
            case 0xbe:
                cpahl();
                break;

            case 0xc0:
            case 0xc8:
            case 0xd0:
            case 0xd8:
            case 0xe0:
            case 0xe8:
            case 0xf0:
            case 0xf8:
                retcc(opcode);
                break;

            case 0xc1:
            case 0xd1:
            case 0xe1:
            case 0xf1:
                popqq(opcode);
                break;

            case 0xc2:
            case 0xca:
            case 0xd2:
            case 0xda:
            case 0xe2:
            case 0xea:
            case 0xf2:
            case 0xfa:
                jpccnn(opcode, fetchWord());
                break;

            case 0xc3:
                jpnn(fetchWord());
                break;

            case 0xc4:
            case 0xcc:
            case 0xd4:
            case 0xdc:
            case 0xe4:
            case 0xec:
            case 0xf4:
            case 0xfc:
                callccnn(opcode, fetchWord());
                break;

            case 0xc5:
            case 0xd5:
            case 0xe5:
            case 0xf5:
                pushqq(opcode);
                break;

            case 0xc6:
                addan(fetchByte());
                break;

            case 0xc7:
            case 0xcf:
            case 0xd7:
            case 0xdf:
            case 0xe7:
            case 0xef:
            case 0xf7:
            case 0xff:
                rstp(opcode);
                break;

            case 0xc9:
                ret();
                break;
            case 0xcb:
                executeCB(fetchOpCode());
                break;
            case 0xcd:
                callnn(fetchWord());
                break;
            case 0xce:
                adcan(fetchByte());
                break;
            case 0xd3:
                outna(fetchByte());
                break;
            case 0xd6:
                suban(fetchByte());
                break;
            case 0xd9:
                exx();
                break;
            case 0xdb:
                inan(fetchByte());
                break;
            case 0xdd:
                executeDDFD(true);
                break;
            case 0xde:
                sbcan(fetchByte());
                break;
            case 0xe3:
                exsphl();
                break;
            case 0xe6:
                andan(fetchByte());
                break;
            case 0xe9:
                jphl();
                break;
            case 0xeb:
                exdehl();
                break;
            case 0xed:
                executeED(fetchOpCode());
                break;
            case 0xee:
                xoran(fetchByte());
                break;
            case 0xf3:
                di();
                break;
            case 0xf6:
                oran(fetchByte());
                break;
            case 0xf9:
                ldsphl();
                break;
            case 0xfb:
                ei();
                break;
            case 0xfd:
                executeDDFD(false);
                break;
            case 0xfe:
                cpan(fetchByte());
                break;

            default:
                throw new RuntimeException("Invalid Opcode: " + Util.hex((byte) opcode));
        }
    }

    // ========================================================================
    // CB prefix opcodes
    // ========================================================================

    protected int executeCB(int opcode) {
        R++;
        int result = -1;
        switch (opcode) {
            case 0x00:
            case 0x01:
            case 0x02:
            case 0x03:
            case 0x04:
            case 0x05:
            case 0x07:
                rlcr(opcode);
                break;
            case 0x06:
                result = rlchl();
                break;

            case 0x08:
            case 0x09:
            case 0x0a:
            case 0x0b:
            case 0x0c:
            case 0x0d:
            case 0x0f:
                rrcr(opcode);
                break;
            case 0x0e:
                result = rrchl();
                break;

            case 0x10:
            case 0x11:
            case 0x12:
            case 0x13:
            case 0x14:
            case 0x15:
            case 0x17:
                rlr(opcode);
                break;
            case 0x16:
                result = rlhl();
                break;

            case 0x18:
            case 0x19:
            case 0x1a:
            case 0x1b:
            case 0x1c:
            case 0x1d:
            case 0x1f:
                rrr(opcode);
                break;
            case 0x1e:
                result = rrhl();
                break;

            case 0x20:
            case 0x21:
            case 0x22:
            case 0x23:
            case 0x24:
            case 0x25:
            case 0x27:
                slar(opcode);
                break;
            case 0x26:
                result = slahl();
                break;

            case 0x28:
            case 0x29:
            case 0x2a:
            case 0x2b:
            case 0x2c:
            case 0x2d:
            case 0x2f:
                srar(opcode);
                break;
            case 0x2e:
                result = srahl();
                break;

            case 0x30:
            case 0x31:
            case 0x32:
            case 0x33:
            case 0x34:
            case 0x35:
            case 0x37:
                sllr(opcode);
                break;
            case 0x36:
                result = sllhl();
                break;

            case 0x38:
            case 0x39:
            case 0x3a:
            case 0x3b:
            case 0x3c:
            case 0x3d:
            case 0x3f:
                srlr(opcode);
                break;
            case 0x3e:
                result = srlhl();
                break;

            case 0x40:
            case 0x41:
            case 0x42:
            case 0x43:
            case 0x44:
            case 0x45:
            case 0x47:
            case 0x48:
            case 0x49:
            case 0x4a:
            case 0x4b:
            case 0x4c:
            case 0x4d:
            case 0x4f:
            case 0x50:
            case 0x51:
            case 0x52:
            case 0x53:
            case 0x54:
            case 0x55:
            case 0x57:
            case 0x58:
            case 0x59:
            case 0x5a:
            case 0x5b:
            case 0x5c:
            case 0x5d:
            case 0x5f:
            case 0x60:
            case 0x61:
            case 0x62:
            case 0x63:
            case 0x64:
            case 0x65:
            case 0x67:
            case 0x68:
            case 0x69:
            case 0x6a:
            case 0x6b:
            case 0x6c:
            case 0x6d:
            case 0x6f:
            case 0x70:
            case 0x71:
            case 0x72:
            case 0x73:
            case 0x74:
            case 0x75:
            case 0x77:
            case 0x78:
            case 0x79:
            case 0x7a:
            case 0x7b:
            case 0x7c:
            case 0x7d:
            case 0x7f:
                bitbr(opcode);
                break;

            case 0x46:
            case 0x4e:
            case 0x56:
            case 0x5e:
            case 0x66:
            case 0x6e:
            case 0x76:
            case 0x7e:
                bitbhl(opcode);
                break;

            case 0x80:
            case 0x81:
            case 0x82:
            case 0x83:
            case 0x84:
            case 0x85:
            case 0x87:
            case 0x88:
            case 0x89:
            case 0x8a:
            case 0x8b:
            case 0x8c:
            case 0x8d:
            case 0x8f:
            case 0x90:
            case 0x91:
            case 0x92:
            case 0x93:
            case 0x94:
            case 0x95:
            case 0x97:
            case 0x98:
            case 0x99:
            case 0x9a:
            case 0x9b:
            case 0x9c:
            case 0x9d:
            case 0x9f:
            case 0xa0:
            case 0xa1:
            case 0xa2:
            case 0xa3:
            case 0xa4:
            case 0xa5:
            case 0xa7:
            case 0xa8:
            case 0xa9:
            case 0xaa:
            case 0xab:
            case 0xac:
            case 0xad:
            case 0xaf:
            case 0xb0:
            case 0xb1:
            case 0xb2:
            case 0xb3:
            case 0xb4:
            case 0xb5:
            case 0xb7:
            case 0xb8:
            case 0xb9:
            case 0xba:
            case 0xbb:
            case 0xbc:
            case 0xbd:
            case 0xbf:
                resbr(opcode);
                break;

            case 0x86:
            case 0x8e:
            case 0x96:
            case 0x9e:
            case 0xa6:
            case 0xae:
            case 0xb6:
            case 0xbe:
                result = resbhl(opcode);
                break;

            case 0xc0:
            case 0xc1:
            case 0xc2:
            case 0xc3:
            case 0xc4:
            case 0xc5:
            case 0xc7:
            case 0xc8:
            case 0xc9:
            case 0xca:
            case 0xcb:
            case 0xcc:
            case 0xcd:
            case 0xcf:
            case 0xd0:
            case 0xd1:
            case 0xd2:
            case 0xd3:
            case 0xd4:
            case 0xd5:
            case 0xd7:
            case 0xd8:
            case 0xd9:
            case 0xda:
            case 0xdb:
            case 0xdc:
            case 0xdd:
            case 0xdf:
            case 0xe0:
            case 0xe1:
            case 0xe2:
            case 0xe3:
            case 0xe4:
            case 0xe5:
            case 0xe7:
            case 0xe8:
            case 0xe9:
            case 0xea:
            case 0xeb:
            case 0xec:
            case 0xed:
            case 0xef:
            case 0xf0:
            case 0xf1:
            case 0xf2:
            case 0xf3:
            case 0xf4:
            case 0xf5:
            case 0xf7:
            case 0xf8:
            case 0xf9:
            case 0xfa:
            case 0xfb:
            case 0xfc:
            case 0xfd:
            case 0xff:
                setbr(opcode);
                break;

            case 0xc6:
            case 0xce:
            case 0xd6:
            case 0xde:
            case 0xe6:
            case 0xee:
            case 0xf6:
            case 0xfe:
                result = setbhl(opcode);
                break;

            default:
                throw new RuntimeException("Invalid Opcode: CB " + opcode);
        }
        return result;
    }

    // ========================================================================
    // ED prefix opcodes - WITH ED FE EXTENSION HOOK
    // ========================================================================

    protected void executeED(int opcode) {
        R++;
        switch (opcode) {
            case 0x40:
            case 0x48:
            case 0x50:
            case 0x58:
            case 0x60:
            case 0x68:
            case 0x78:
                inrc(opcode);
                break;

            case 0x41:
            case 0x49:
            case 0x51:
            case 0x59:
            case 0x61:
            case 0x69:
            case 0x79:
                outcr(opcode);
                break;

            case 0x42:
            case 0x52:
            case 0x62:
            case 0x72:
                sbchlss(opcode);
                break;

            case 0x43:
            case 0x53:
            case 0x63:
            case 0x73:
                ldxxdd(opcode, fetchWord());
                break;

            case 0x44:
            case 0x4c:
            case 0x54:
            case 0x5c:
            case 0x64:
            case 0x6c:
            case 0x74:
            case 0x7c:
                neg();
                break;

            case 0x45:
            case 0x55:
            case 0x65:
            case 0x75:
                retn();
                break;

            case 0x46:
            case 0x4e:
            case 0x66:
            case 0x6e:
                imn(0);
                break;

            case 0x47:
                ldia();
                break;

            case 0x4a:
            case 0x5a:
            case 0x6a:
            case 0x7a:
                adchlss(opcode);
                break;

            case 0x4b:
            case 0x5b:
            case 0x6b:
            case 0x7b:
                ldddxx(opcode, fetchWord());
                break;

            case 0x4d:
            case 0x5d:
            case 0x6d:
            case 0x7d:
                reti();
                break;

            case 0x4f:
                ldra();
                break;

            case 0x56:
            case 0x76:
                imn(1);
                break;

            case 0x57:
                ldai();
                break;

            case 0x5e:
            case 0x7e:
                imn(2);
                break;

            case 0x5f:
                ldar();
                break;

            case 0x67:
                rrd();
                break;
            case 0x6f:
                rld();
                break;

            case 0x70:
                inc();
                break;
            case 0x71:
                outc0();
                break;

            case 0xa0:
                ldi();
                break;
            case 0xa1:
                cpi();
                break;
            case 0xa2:
                ini();
                break;
            case 0xa3:
                outi();
                break;
            case 0xa8:
                ldd();
                break;
            case 0xa9:
                cpd();
                break;
            case 0xaa:
                ind();
                break;
            case 0xab:
                outd();
                break;

            case 0xb0:
                ldir();
                break;
            case 0xb1:
                cpir();
                break;
            case 0xb2:
                inir();
                break;
            case 0xb3:
                otir();
                break;
            case 0xb8:
                lddr();
                break;
            case 0xb9:
                cpdr();
                break;
            case 0xba:
                indr();
                break;
            case 0xbb:
                otdr();
                break;

                // ============================================================
                // ED FE: CPU Extension Hook for disk BIOS patching
                //
                // When the MSX disk ROM is patched, the target routines start
                // with ED FE C9. The Z80 decodes ED, then fetches the next
                // byte (FE). We detect this and call the extension handler.
                // The handler performs the disk operation by manipulating
                // Z80 registers directly. After the handler returns, the
                // next instruction is C9 (RET), which returns from the
                // BIOS call normally.
                // ============================================================
            case 0xFE:
                handleExtensionHook();
                break;

            default:
                nop();
                break;
        }
    }

    /**
     * Handle the ED FE CPU extension hook. PC currently points to the byte AFTER FE (which should
     * be C9/RET). The hook PC is the address of the ED byte (PC - 2).
     */
    protected void handleExtensionHook() {
        if (cpuExtensionHandler != null) {
            // PC was incremented twice: once for ED, once for FE
            // So the ED byte was at PC - 2
            int hookPC = (PC - 2) & 0xffff;

            if (cpuExtensionHandler.handleCpuExtension(hookPC)) {
                // Extension handled successfully.
                // PC now points to C9 (RET), which will execute on next step.
                // The handler has already set up return values in registers.
                return;
            }
        }
        // If not handled, treat as NOP (the C9/RET will still execute)
    }

    // ========================================================================
    // DD/FD prefix opcodes
    // ========================================================================

    protected void executeDDFD(boolean ix) {
        int opcode;
        do {
            opcode = fetchOpCode();
            if (opcode == 0xdd) {
                ix = true;
            } else if (opcode == 0xfd) {
                ix = false;
            } else {
                break;
            }
        } while (true);

        int ixiy = ix ? IX : IY;
        switch (opcode) {
            case 0x09:
            case 0x19:
            case 0x21:
            case 0x22:
            case 0x23:
            case 0x24:
            case 0x25:
            case 0x26:
            case 0x29:
            case 0x2a:
            case 0x2b:
            case 0x2c:
            case 0x2d:
            case 0x2e:
            case 0x39:
            case 0x44:
            case 0x45:
            case 0x4c:
            case 0x4d:
            case 0x54:
            case 0x55:
            case 0x5c:
            case 0x5d:
            case 0x60:
            case 0x61:
            case 0x62:
            case 0x63:
            case 0x65:
            case 0x67:
            case 0x68:
            case 0x69:
            case 0x6a:
            case 0x6b:
            case 0x6c:
            case 0x6f:
            case 0x7c:
            case 0x7d:
            case 0x84:
            case 0x85:
            case 0x8c:
            case 0x8d:
            case 0x94:
            case 0x95:
            case 0x9c:
            case 0x9d:
            case 0xa4:
            case 0xa5:
            case 0xac:
            case 0xad:
            case 0xb4:
            case 0xb5:
            case 0xbc:
            case 0xbd:
            case 0xe1:
            case 0xe3:
            case 0xe5:
            case 0xe9:
            case 0xf9:
                ixiy = swapDDFD(ixiy, opcode);
                break;

            case 0x34:
            case 0x35:
            case 0x46:
            case 0x4e:
            case 0x56:
            case 0x5e:
            case 0x70:
            case 0x71:
            case 0x72:
            case 0x73:
            case 0x77:
            case 0x7e:
            case 0x86:
            case 0x8e:
            case 0x96:
            case 0x9e:
            case 0xa6:
            case 0xae:
            case 0xb6:
            case 0xbe:
                indexDDFD(ixiy, opcode);
                break;

            case 0x36:
                ldixiydn(ixiy);
                break;
            case 0xcb:
                indexDDFDCB(ixiy);
                break;

            case 0x66:
            case 0x6e:
                ldrixiyd(ixiy, opcode);
                break;

            case 0x74:
            case 0x75:
                ldixiydr(ixiy, opcode);
                break;

            default:
                executeNormal(opcode);
                break;
        }

        if (ix) IX = ixiy;
        else IY = ixiy;
    }

    protected int swapDDFD(int ixiy, int opcode) {
        int hl = getqq(HL);
        setqq(HL, ixiy);
        executeNormal(opcode);
        ixiy = getqq(HL);
        setqq(HL, hl);
        return ixiy;
    }

    protected void indexDDFD(int ixiy, int opcode) {
        int hl = getqq(HL);
        setqq(HL, MEMPTR = (ixiy + (byte) fetchByte()) & 0xffff);
        cycle();
        cycle();
        cycle();
        cycle();
        cycle();
        executeNormal(opcode);
        setqq(HL, hl);
    }

    protected void indexDDFDCB(int ixiy) {
        int saveH = reg[H];
        int saveL = reg[L];
        setqq(HL, MEMPTR = (ixiy + (byte) fetchByte()) & 0xffff);
        int opcode = fetchOpCode();
        cycle();
        int result = executeCB((opcode & 0xf8) | 0x06);
        if ((opcode & 0xc0) != 0x40) {
            int r = opcode & 0x07;
            switch (r) {
                case 0x04:
                    saveH = result;
                    break;
                case 0x05:
                    saveL = result;
                    break;
                case 0x06:
                    break;
                default:
                    reg[r] = result;
            }
        }
        reg[H] = saveH;
        reg[L] = saveL;
    }

    protected void ldrixiyd(int ixiy, int opcode) {
        R++;
        int r = (opcode & 0x38) >> 3;
        MEMPTR = (ixiy + (byte) fetchByte()) & 0xffff;
        scfMask = FLAG_MASK_SCF_NORMAL;
        cycle();
        cycle();
        cycle();
        cycle();
        cycle();
        reg[r] = readMemory(MEMPTR);
    }

    protected void ldixiydr(int ixiy, int opcode) {
        R++;
        int r = opcode & 0x07;
        MEMPTR = (ixiy + (byte) fetchByte()) & 0xffff;
        scfMask = FLAG_MASK_SCF_NORMAL;
        cycle();
        cycle();
        cycle();
        cycle();
        cycle();
        writeMemory(MEMPTR, reg[r]);
    }

    protected void ldixiydn(int ixiy) {
        R++;
        MEMPTR = (ixiy + (byte) fetchByte()) & 0xffff;
        scfMask = FLAG_MASK_SCF_NORMAL;
        int n = fetchByte();
        cycle();
        cycle();
        writeMemory(MEMPTR, n);
    }

    // ========================================================================
    // Interrupt handling
    // ========================================================================

    protected void stopHalt() {
        if (inHalt) {
            inHalt = false;
            PC = (PC + 1) & 0xffff;
        }
    }

    public void nmi() {
        // A Z80 NMI preserves the previous maskable-interrupt state in IFF2;
        // RETN later copies it back to IFF1.  Merely clearing IFF1 loses an
        // enabled state when IFF2 happened to differ (snapshots/debuggers can
        // legitimately expose that combination).
        IFF2 = IFF1;
        IFF1 = false;
        stopHalt();
        cycle();
        cycle();
        cycle();
        cycle();
        callnn(0x0066);
    }

    /**
     * Opcode sampled from the data bus in interrupt mode 0. Most machines execute the supplied byte
     * directly; systems whose interrupt hardware hard-wires IM0 to a particular instruction can
     * override this hook.
     */
    protected int interruptMode0Opcode(int acknowledgedVector) {
        return acknowledgedVector & 0xff;
    }

    protected void doInterrupt() {
        interruptExecute = false;
        stopHalt();
        // The interrupting device places its vector on the data bus before
        // the acknowledge edge. Its acknowledge callback may immediately
        // expose a second pending source, but that new vector belongs to the
        // next INT cycle and must not replace the already sampled byte.
        int acknowledgedInterruptVector = interruptVector;
        if (interruptDevice != null) {
            interruptDevice.setInterrupt(1);
        }
        interruptNotify();

        cycle();
        cycle();
        cycle();
        do {
            cycle();
        } while (waitAsserted());

        IFF1 = IFF2 = false;
        cycle();
        cycle();

        switch (IM) {
            case 0:
                fetcher = interruptFetcher;
                executeNormal(interruptMode0Opcode(acknowledgedInterruptVector));
                fetcher = standardFetcher;
                break;
            case 1:
                executeNormal(0xff);
                break;
            case 2:
                cycle();
                push(PC);
                MEMPTR = PC = readMemoryWord((I << 8) | acknowledgedInterruptVector);
                scfMask = FLAG_MASK_SCF_NORMAL;
                break;
        }
    }

    protected void interruptNotify() {}

    // ========================================================================
    // Memory access primitives
    // ========================================================================

    protected int fetchWord() {
        int lsb = fetchByte();
        return lsb | (fetchByte() << 8);
    }

    protected int fetchOpCode() {
        cycle();
        do {
            cycle();
        } while (waitAsserted());
        int result = fetcher.fetch();
        cycle();
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
        return result;
    }

    protected int fetchByte() {
        cycle();
        do {
            cycle();
        } while (waitAsserted());
        int result = fetcher.fetch();
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
        return result;
    }

    protected int readMemory(int address) {
        cycle();
        do {
            cycle();
        } while (waitAsserted());
        int result = readByte(address);
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
        return result;
    }

    protected int writeMemory(int address, int value) {
        cycle();
        do {
            cycle();
        } while (waitAsserted());
        int result = writeByte(address, value);
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
        return result;
    }

    @Override
    public int readMemoryWord(int address) {
        // A Z80 word is two separate memory bus cycles. In particular a
        // POP/LD at FFFF wraps its second byte to 0000, not to address 10000.
        return readMemory(address & 0xffff) | (readMemory((address + 1) & 0xffff) << 8);
    }

    @Override
    public int writeMemoryWord(int address, int value) {
        writeMemory(address & 0xffff, value & 0xff);
        writeMemory((address + 1) & 0xffff, (value >>> 8) & 0xff);
        return value & 0xffff;
    }

    protected int inPort(int port) {
        cycle();
        cycle();
        do {
            cycle();
        } while (waitAsserted());
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
        return in(port);
    }

    protected void outPort(int port, int value) {
        cycle();
        cycle();
        out(port, value);
        do {
            cycle();
        } while (waitAsserted());
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
    }

    // ========================================================================
    // 8-Bit Load Group
    // ========================================================================

    protected void ldrr(int opcode) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int r = (opcode & 0x38) >> 3;
        int r1 = opcode & 0x07;
        reg[r] = reg[r1];
    }

    protected void ldrn(int opcode, int n) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int r = (opcode & 0x38) >> 3;
        reg[r] = n;
    }

    protected void ldrhl(int opcode) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int r = (opcode & 0x38) >> 3;
        reg[r] = readMemory(getqq(HL));
    }

    protected void ldhlr(int opcode) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int r = opcode & 0x07;
        writeMemory(getqq(HL), reg[r]);
    }

    protected void ldhln(int n) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        writeMemory(getqq(HL), n);
    }

    protected void ldabc() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int addr = getqq(BC);
        reg[A] = readMemory(addr);
        MEMPTR = addr + 1;
    }

    protected void ldade() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int addr = getqq(DE);
        reg[A] = readMemory(addr);
        MEMPTR = addr + 1;
    }

    protected void ldaxx(int xx) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        reg[A] = readMemory(xx);
        MEMPTR = xx + 1;
    }

    protected void ldbca() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int addr = getqq(BC);
        int a = reg[A];
        writeMemory(addr, a);
        MEMPTR = ((addr + 1) & 0xff) | (a << 8);
    }

    protected void lddea() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int addr = getqq(DE);
        int a = reg[A];
        writeMemory(addr, a);
        MEMPTR = ((addr + 1) & 0xff) | (a << 8);
    }

    protected void ldxxa(int xx) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int a = reg[A];
        writeMemory(xx, a);
        MEMPTR = ((xx + 1) & 0xff) | (a << 8);
    }

    protected void ldai() {
        ldair(I);
    }

    protected void ldar() {
        ldair(R & 0x7f | R7);
    }

    protected void ldia() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        I = reg[A];
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
    }

    protected void ldra() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        R = reg[A];
        R7 = reg[A] & 0x80;
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
    }

    // ========================================================================
    // 16-Bit Load Group
    // ========================================================================

    protected void ldddnn(int opcode, int nn) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int dd = (opcode & 0x30) >> 3;
        setdd(dd, nn);
    }

    protected void ldhlxx(int xx) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        setqq(HL, readMemoryWord(xx));
        MEMPTR = xx + 1;
    }

    protected void ldddxx(int opcode, int xx) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int dd = (opcode & 0x30) >> 3;
        setdd(dd, readMemoryWord(xx));
        MEMPTR = xx + 1;
    }

    protected void ldxxhl(int xx) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        writeMemoryWord(xx, getdd(HL));
        MEMPTR = xx + 1;
    }

    protected void ldxxdd(int opcode, int xx) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int dd = (opcode & 0x30) >> 3;
        writeMemoryWord(xx, getdd(dd));
        MEMPTR = xx + 1;
    }

    protected void ldsphl() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        SP = getqq(HL);
        cycle();
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
    }

    protected void pushqq(int opcode) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        cycle();
        int qq = (opcode & 0x30) >> 3;
        push(getqq(qq));
    }

    protected void popqq(int opcode) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int qq = (opcode & 0x30) >> 3;
        setqq(qq, pop());
    }

    // ========================================================================
    // Exchange, Block Transfer, Block Search Group
    // ========================================================================

    protected void exdehl() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int temp = reg[D];
        reg[D] = reg[H];
        reg[H] = temp;
        temp = reg[E];
        reg[E] = reg[L];
        reg[L] = temp;
    }

    protected void exafaf1() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int temp = reg[A];
        reg[A] = reg[A1];
        reg[A1] = temp;
        temp = reg[F];
        reg[F] = reg[F1];
        reg[F1] = temp;
    }

    protected void exx() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        for (int i = B; i <= L; i++) {
            int temp = reg[i];
            reg[i] = reg[i + 8];
            reg[i + 8] = temp;
        }
    }

    protected void exsphl() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int data = readMemoryWord(SP);
        cycle();
        writeMemoryWord(SP, getqq(HL));
        setqq(HL, MEMPTR = data);
        cycle();
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
    }

    protected void ldi() {
        int de = getqq(DE);
        int hl = getqq(HL);
        int n = readMemory(hl++);
        writeMemory(de++, n);
        endldi(de, hl, n);
    }

    protected void ldir() {
        ldi();
        if ((reg[F] & FPV) != 0) endblock();
    }

    protected void ldd() {
        int de = getqq(DE);
        int hl = getqq(HL);
        int n = readMemory(hl--);
        writeMemory(de--, n);
        endldi(de, hl, n);
    }

    protected void lddr() {
        ldd();
        if ((reg[F] & FPV) != 0) endblock();
    }

    protected void cpi() {
        cpid(1);
    }

    protected void cpir() {
        cpid(1);
        if ((reg[F] & (FPV | FZ)) == FPV) endblock();
    }

    protected void cpd() {
        cpid(-1);
    }

    protected void cpdr() {
        cpid(-1);
        if ((reg[F] & (FPV | FZ)) == FPV) endblock();
    }

    // ========================================================================
    // 8-Bit Arithmetic and Logical Group
    // ========================================================================

    protected void addar(int opcode) {
        addan(reg[opcode & 0x07]);
    }

    protected void addahl() {
        addan(readMemory(getqq(HL)));
    }

    protected void adcar(int opcode) {
        adcan(reg[opcode & 0x07]);
    }

    protected void adcahl() {
        adcan(readMemory(getqq(HL)));
    }

    protected void subar(int opcode) {
        suban(reg[opcode & 0x07]);
    }

    protected void subahl() {
        suban(readMemory(getqq(HL)));
    }

    protected void sbcar(int opcode) {
        sbcan(reg[opcode & 0x07]);
    }

    protected void sbcahl() {
        sbcan(readMemory(getqq(HL)));
    }

    protected void andar(int opcode) {
        andan(reg[opcode & 0x07]);
    }

    protected void andan(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int a = reg[A] = reg[A] & n;
        int f = a & 0xa8 | FH | PARITY[a];
        reg[F] = a == 0 ? f | FZ : f;
    }

    protected void andahl() {
        andan(readMemory(getqq(HL)));
    }

    protected void orar(int opcode) {
        oran(reg[opcode & 0x07]);
    }

    protected void oran(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int a = reg[A] = reg[A] | n;
        int f = a & 0xa8 | PARITY[a];
        reg[F] = a == 0 ? f | FZ : f;
    }

    protected void orahl() {
        oran(readMemory(getqq(HL)));
    }

    protected void xorar(int opcode) {
        xoran(reg[opcode & 0x07]);
    }

    protected void xoran(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int a = reg[A] = reg[A] ^ n;
        int f = a & 0xa8 | PARITY[a];
        reg[F] = a == 0 ? f | FZ : f;
    }

    protected void xorahl() {
        xoran(readMemory(getqq(HL)));
    }

    protected void cpar(int opcode) {
        cpan(reg[opcode & 0x07]);
    }

    protected void cpan(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int a = reg[A];
        int result = a - n;
        int f = (result & FS) | FN | (n & (F5 | F3));
        if (result < 0) f |= FC;
        result &= 0xff;
        if (((a ^ n) & 0x80) != 0 && ((result ^ a) & 0x80) != 0) f |= FPV;
        if ((a & 0x0f) - (n & 0x0f) < 0) f |= FH;
        reg[F] = result == 0 ? f | FZ : f;
    }

    protected void cpahl() {
        cpan(readMemory(getqq(HL)));
    }

    protected void incr(int opcode) {
        int r = (opcode & 0x38) >> 3;
        reg[r] = incn(reg[r]);
    }

    protected void incchl() {
        int hl = getqq(HL);
        int value = readMemory(hl);
        cycle();
        writeMemory(hl, incn(value));
    }

    protected void decr(int opcode) {
        int r = (opcode & 0x038) >> 3;
        reg[r] = decn(reg[r]);
    }

    protected void decchl() {
        int hl = getqq(HL);
        int value = readMemory(hl);
        cycle();
        writeMemory(hl, decn(value));
    }

    // ========================================================================
    // General Purpose Arithmetic and CPU Control Groups
    // ========================================================================

    protected void daa() {
        int a = reg[A];
        int f = reg[F];
        int lsn = a & 0x0f;
        int add;
        add = (lsn > 9) || ((f & FH) != 0) ? 0x06 : 0;
        if ((f & FC) != 0 || a > 0x99) {
            f |= FC;
            add |= 0x60;
        }
        if ((f & FN) != 0) suban(add);
        else addan(add);
        reg[F] = reg[F] & (~(FC | FPV)) | (f & FC) | PARITY[reg[A]];
    }

    protected void cpl() {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int a = reg[A] = ~reg[A] & 0xff;
        reg[F] = reg[F] & FLAG_MASK_CPL | (a & (F5 | F3)) | FH | FN;
    }

    protected void neg() {
        int a = reg[A];
        reg[A] = 0;
        suban(a);
    }

    protected void ccf() {
        int f = reg[F];
        reg[F] = ((f & scfMask) ^ FC) | (reg[A] & (F5 | F3)) | ((f & FC) == 0 ? 0 : FH);
        scfMask = FLAG_MASK_SCF_CLEAR;
    }

    protected void scf() {
        reg[F] = (reg[F] & scfMask) | (reg[A] & (F5 | F3)) | FC;
        scfMask = FLAG_MASK_SCF_CLEAR;
    }

    protected void nop() {
        scfMask = FLAG_MASK_SCF_NORMAL;
    }

    protected void halt() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        inHalt = true;
        PC = (PC - 1) & 0xffff;
    }

    public void di() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        interruptExecute = IFF1 = IFF2 = false;
    }

    public void ei() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        IFF1 = IFF2 = true;
        interruptExecute = false;
    }

    protected void imn(int n) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        IM = n;
    }

    // ========================================================================
    // 16-Bit Arithmetic Group
    // ========================================================================

    protected void addhlss(int opcode) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int ss = (opcode & 0x30) >> 3;
        int hl = getqq(HL);
        MEMPTR = hl + 1;
        int n = getdd(ss);
        int result = hl + n;
        int f = (reg[F] & FLAG_MASK_ADDHL) | ((result >> 8) & (F5 | F3));
        if ((result & 0x10000) != 0) f |= FC;
        if ((hl & 0xfff) + (n & 0xfff) > 0xfff) f |= FH;
        setqq(HL, result);
        reg[F] = f;
        cycle();
        cycle();
        cycle();
        cycle();
        cycle();
        cycle();
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
    }

    protected void adchlss(int opcode) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int ss = (opcode & 0x30) >> 3;
        int hl = getqq(HL);
        MEMPTR = hl + 1;
        int n = getdd(ss);
        int c = reg[F] & FC;
        int result = hl + n + c;
        int f = (result >> 8) & (FS | F5 | F3);
        if ((result & 0x10000) != 0) f |= FC;
        if ((hl & 0xfff) + (n & 0xfff) + c > 0xfff) f |= FH;
        if (((hl ^ n) & 0x8000) == 0 && ((result ^ hl) & 0x8000) != 0) f |= FPV;
        setqq(HL, result &= 0xffff);
        reg[F] = result == 0 ? f | FZ : f;
        cycle();
        cycle();
        cycle();
        cycle();
        cycle();
        cycle();
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
    }

    protected void sbchlss(int opcode) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int ss = (opcode & 0x30) >> 3;
        int hl = getqq(HL);
        MEMPTR = hl + 1;
        int n = getdd(ss);
        int c = reg[F] & FC;
        int result = hl - n - c;
        int f = (result >> 8) & (FS | F5 | F3) | FN;
        if (result < 0) f |= FC;
        if ((hl & 0xfff) - (n & 0xfff) - c < 0) f |= FH;
        if (((hl ^ n) & 0x8000) != 0 && ((result ^ hl) & 0x8000) != 0) f |= FPV;
        setqq(HL, result &= 0xffff);
        reg[F] = result == 0 ? f | FZ : f;
        cycle();
        cycle();
        cycle();
        cycle();
        cycle();
        cycle();
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
    }

    protected void incss(int opcode) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int ss = (opcode & 0x30) >> 3;
        setdd(ss, (getdd(ss) + 1) & 0xffff);
        cycle();
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
    }

    protected void decss(int opcode) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int ss = (opcode & 0x30) >> 3;
        setdd(ss, (getdd(ss) - 1) & 0xffff);
        cycle();
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
    }

    // ========================================================================
    // Rotate and Shift Group
    // ========================================================================

    protected void rlca() {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int a = reg[A];
        int c = (a & 0x80) == 0 ? 0 : 1;
        reg[A] = a = ((a << 1) | c) & 0xff;
        reg[F] = (reg[F] & FLAG_MASK_RLCA) | (a & (F5 | F3)) | c;
    }

    protected void rla() {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int a = reg[A];
        int f = reg[F];
        a = (a << 1) | (f & FC);
        f = (f & FLAG_MASK_RLCA) | (a & (F5 | F3));
        reg[A] = a & 0xff;
        reg[F] = (a & 0x100) != 0 ? f | FC : f;
    }

    protected void rrca() {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int a = reg[A];
        int c = a & 0x01;
        reg[A] = a = ((a >> 1) | (c << 7)) & 0xff;
        reg[F] = (reg[F] & FLAG_MASK_RLCA) | (a & (F5 | F3)) | c;
    }

    protected void rra() {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int a = reg[A];
        int f = reg[F];
        int c = a & 0x01;
        reg[A] = a = ((f & FC) == 0 ? a >> 1 : (a >> 1) | 0x80) & 0xff;
        reg[F] = (reg[F] & FLAG_MASK_RLCA) | (a & (F5 | F3)) | c;
    }

    protected void rlcr(int opcode) {
        reg[opcode & 0x07] = rlcn(reg[opcode & 0x07]);
    }

    protected int rlchl() {
        int hl = getqq(HL);
        int value = readMemory(hl);
        cycle();
        return writeMemory(hl, rlcn(value));
    }

    protected void rlr(int opcode) {
        reg[opcode & 0x07] = rln(reg[opcode & 0x07]);
    }

    protected int rlhl() {
        int hl = getqq(HL);
        int value = readMemory(hl);
        cycle();
        return writeMemory(hl, rln(value));
    }

    protected void rrcr(int opcode) {
        reg[opcode & 0x07] = rrcn(reg[opcode & 0x07]);
    }

    protected int rrchl() {
        int hl = getqq(HL);
        int value = readMemory(hl);
        cycle();
        return writeMemory(hl, rrcn(value));
    }

    protected void rrr(int opcode) {
        reg[opcode & 0x07] = rrn(reg[opcode & 0x07]);
    }

    protected int rrhl() {
        int hl = getqq(HL);
        int value = readMemory(hl);
        cycle();
        return writeMemory(hl, rrn(value));
    }

    protected void slar(int opcode) {
        reg[opcode & 0x07] = slan(reg[opcode & 0x07]);
    }

    protected int slahl() {
        int hl = getqq(HL);
        int value = readMemory(hl);
        cycle();
        return writeMemory(hl, slan(value));
    }

    protected void sllr(int opcode) {
        reg[opcode & 0x07] = slln(reg[opcode & 0x07]);
    }

    protected int sllhl() {
        int hl = getqq(HL);
        int value = readMemory(hl);
        cycle();
        return writeMemory(hl, slln(value));
    }

    protected void srar(int opcode) {
        reg[opcode & 0x07] = sran(reg[opcode & 0x07]);
    }

    protected int srahl() {
        int hl = getqq(HL);
        int value = readMemory(hl);
        cycle();
        return writeMemory(hl, sran(value));
    }

    protected void srlr(int opcode) {
        reg[opcode & 0x07] = srln(reg[opcode & 0x07]);
    }

    protected int srlhl() {
        int hl = getqq(HL);
        int value = readMemory(hl);
        cycle();
        return writeMemory(hl, srln(value));
    }

    protected void rld() {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int a = reg[A];
        int hl = getqq(HL);
        MEMPTR = hl + 1;
        int b = readMemory(hl);
        cycle();
        cycle();
        cycle();
        cycle();
        writeMemory(hl, ((b << 4) | (a & 0x0f)) & 0xff);
        reg[A] = a = (a & 0xf0) | ((b >> 4) & 0x0f);
        int f = (reg[F] & FLAG_MASK_RLD) | (a & (FS | F5 | F3)) | PARITY[a];
        reg[F] = a == 0 ? f | FZ : f;
    }

    protected void rrd() {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int a = reg[A];
        int hl = getqq(HL);
        MEMPTR = hl + 1;
        int b = readMemory(hl);
        cycle();
        cycle();
        cycle();
        cycle();
        writeMemory(hl, ((a << 4) & 0xf0) | ((b >> 4) & 0x0f));
        reg[A] = a = (a & 0xf0) | (b & 0x0f);
        int f = (reg[F] & FLAG_MASK_RLD) | (a & (FS | F5 | F3)) | PARITY[a];
        reg[F] = a == 0 ? f | FZ : f;
    }

    // ========================================================================
    // Bit Set, Reset and Test Group
    // ========================================================================

    protected void bitbr(int opcode) {
        bitbn(reg[opcode & 0x07], opcode);
    }

    protected void bitbhl(int opcode) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int hl = getqq(HL);
        int b = (opcode & 0x38) >> 3;
        int n = readMemory(hl) & (1 << b);
        int f = (reg[F] & FLAG_MASK_BIT) | ((MEMPTR >> 8) & (F5 | F3)) | FH;
        reg[F] = n == 0 ? f | (FZ | FPV) : f | (n & FS);
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
    }

    protected void setbr(int opcode) {
        reg[opcode & 0x07] = setbn(reg[opcode & 0x07], opcode);
    }

    protected int setbhl(int opcode) {
        int hl = getqq(HL);
        int value = readMemory(hl);
        cycle();
        return writeMemory(hl, setbn(value, opcode));
    }

    protected void resbr(int opcode) {
        reg[opcode & 0x07] = resbn(reg[opcode & 0x07], opcode);
    }

    protected int resbhl(int opcode) {
        int hl = getqq(HL);
        int value = readMemory(hl);
        cycle();
        return writeMemory(hl, resbn(value, opcode));
    }

    // ========================================================================
    // Jump Group
    // ========================================================================

    protected void jpnn(int nn) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        MEMPTR = PC = nn;
    }

    protected static final int[] CC_MASK = {FZ, FZ, FC, FC, FPV, FPV, FS, FS};
    protected static final int[] CC_TEST = {0, FZ, 0, FC, 0, FPV, 0, FS};

    protected void jpccnn(int opcode, int nn) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int cc = (opcode & 0x38) >> 3;
        if ((reg[F] & CC_MASK[cc]) == CC_TEST[cc]) PC = nn;
        MEMPTR = nn;
    }

    protected void jre(byte e) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        MEMPTR = PC = (PC + e) & 0xffff;
        cycle();
        cycle();
        cycle();
        cycle();
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
    }

    protected void jrce(byte e) {
        if ((reg[F] & FC) != 0) jre(e);
        else scfMask = FLAG_MASK_SCF_NORMAL;
    }

    protected void jrnce(byte e) {
        if ((reg[F] & FC) == 0) jre(e);
        else scfMask = FLAG_MASK_SCF_NORMAL;
    }

    protected void jrze(byte e) {
        if ((reg[F] & FZ) != 0) jre(e);
        else scfMask = FLAG_MASK_SCF_NORMAL;
    }

    protected void jrnze(byte e) {
        if ((reg[F] & FZ) == 0) jre(e);
        else scfMask = FLAG_MASK_SCF_NORMAL;
    }

    protected void jphl() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        PC = getqq(HL);
    }

    protected void djnz() {
        cycle();
        byte e = (byte) fetchByte();
        int b = reg[B] = (reg[B] - 1) & 0xff;
        if (b != 0) jre(e);
        else scfMask = FLAG_MASK_SCF_NORMAL;
    }

    // ========================================================================
    // Call and Return Group
    // ========================================================================

    protected void callnn(int nn) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        cycle();
        push(PC);
        MEMPTR = PC = nn;
    }

    protected void callccnn(int opcode, int nn) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int cc = (opcode & 0x38) >> 3;
        if ((reg[F] & CC_MASK[cc]) == CC_TEST[cc]) {
            cycle();
            push(PC);
            PC = nn;
        }
        MEMPTR = nn;
    }

    protected void ret() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        MEMPTR = PC = pop();
    }

    protected void retcc(int opcode) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        cycle();
        int cc = (opcode & 0x38) >> 3;
        if ((reg[F] & CC_MASK[cc]) == CC_TEST[cc]) MEMPTR = PC = pop();
    }

    protected void reti() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        MEMPTR = PC = pop();
        IFF1 = IFF2;
    }

    protected void retn() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        MEMPTR = PC = pop();
        IFF1 = IFF2;
    }

    protected void rstp(int opcode) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        cycle();
        push(PC);
        MEMPTR = PC = opcode & 0x38;
    }

    // ========================================================================
    // Input and Output Groups
    // ========================================================================

    protected void inan(int n) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int addr = reg[A] << 8 | n;
        reg[A] = inPort(addr);
        MEMPTR = addr + 1;
    }

    protected void inrc(int opcode) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int r = (opcode & 0x38) >> 3;
        int bc = getqq(BC);
        int result = reg[r] = inPort(bc);
        int f = (reg[F] & FLAG_MASK_IN) | (result & (FS | F5 | F3)) | PARITY[result];
        reg[F] = result == 0 ? f | FZ : f;
        MEMPTR = bc + 1;
    }

    protected void inc() {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int bc = getqq(BC);
        int result = inPort(bc);
        int f = (reg[F] & FLAG_MASK_IN) | (result & (FS | F5 | F3)) | PARITY[result];
        reg[F] = result == 0 ? f | FZ : f;
        MEMPTR = bc + 1;
    }

    protected void ini() {
        inid(1);
    }

    protected void inir() {
        inid(1);
        if ((reg[F] & FZ) == 0) endioblock();
    }

    protected void ind() {
        inid(-1);
    }

    protected void indr() {
        inid(-1);
        if ((reg[F] & FZ) == 0) endioblock();
    }

    protected void outna(int n) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int a = reg[A];
        int a8 = a << 8;
        outPort(a8 | n, a);
        MEMPTR = ((n + 1) & 0xff) | a8;
    }

    protected void outcr(int opcode) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int r = (opcode & 0x38) >> 3;
        int bc = getqq(BC);
        extendedOutputCycle = true;
        try {
            outPort(bc, reg[r]);
        } finally {
            extendedOutputCycle = false;
        }
        MEMPTR = bc + 1;
    }

    protected void outc0() {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int bc = getqq(BC);
        extendedOutputCycle = true;
        try {
            outPort(bc, 0);
        } finally {
            extendedOutputCycle = false;
        }
        MEMPTR = bc + 1;
    }

    /** Caprice delays only this ED I/O form at the Type-3 CRTC. */
    public boolean isExtendedOutputCycle() {
        return extendedOutputCycle;
    }

    protected void outi() {
        outid(1);
    }

    protected void otir() {
        outid(1);
        if ((reg[F] & FZ) == 0) endioblock();
    }

    protected void outd() {
        outid(-1);
    }

    protected void otdr() {
        outid(-1);
        if ((reg[F] & FZ) == 0) endioblock();
    }

    // ========================================================================
    // Utility functions
    // ========================================================================

    protected void endblock() {
        cycle();
        cycle();
        cycle();
        cycle();
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
        PC = (PC - 2) & 0xffff;
        MEMPTR = PC + 1;
    }

    protected void endioblock() {
        cycle();
        cycle();
        cycle();
        cycle();
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
        PC = (PC - 2) & 0xffff;
    }

    protected void endldi(int de, int hl, int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        setqq(DE, de & 0xffff);
        setqq(HL, hl & 0xffff);
        int bc = (getqq(BC) - 1) & 0xffff;
        setqq(BC, bc);
        n += reg[A];
        int f = reg[F] & FLAG_MASK_LDIR | ((n << 4) & F5) | (n & F3);
        reg[F] = bc != 0 ? f | FPV : f;
        cycle();
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
    }

    protected void cpid(int add) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int hl = getqq(HL);
        int a = reg[A];
        int n = readMemory(hl);
        cycle();
        cycle();
        cycle();
        cycle();
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
        int result = (a - n) & 0xff;
        int f = (reg[F] & FC) | (result & FS) | FN;
        if (result == 0) f |= FZ;
        if ((a & 0x0f) - (n & 0x0f) < 0) {
            f |= FH;
            result--;
        }
        hl = (hl + add) & 0xffff;
        setqq(HL, hl);
        int bc = (getqq(BC) - 1) & 0xffff;
        setqq(BC, bc);
        reg[F] = (bc != 0 ? f | FPV : f) | ((result << 4) & F5) | (result & F3);
        MEMPTR += add;
    }

    protected void ldair(int a) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        reg[A] = a;
        int f = (a & 0xa8) | (reg[F] & FC);
        if (IFF2) f |= FPV;
        reg[F] = a == 0 ? f | FZ : f;
        interruptExecute = (interruptPending != 0) && IFF1;
        cycle();
    }

    protected void adcan(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int a = reg[A];
        int c = reg[F] & FC;
        int result = a + n + c;
        int f = result & (FS | F3 | F5);
        if ((result & 0x100) != 0) f |= FC;
        reg[A] = (result &= 0xff);
        if (((a ^ n) & 0x80) == 0 && ((result ^ a) & 0x80) != 0) f |= FPV;
        if ((a & 0x0f) + (n & 0x0f) + c > 0x0f) f |= FH;
        reg[F] = result == 0 ? f | FZ : f;
    }

    protected void addan(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int a = reg[A];
        int result = a + n;
        int f = result & (FS | F3 | F5);
        if ((result & 0x100) != 0) f |= FC;
        reg[A] = (result &= 0xff);
        if (((a ^ n) & 0x80) == 0 && ((result ^ a) & 0x80) != 0) f |= FPV;
        if ((a & 0x0f) + (n & 0x0f) > 0x0f) f |= FH;
        reg[F] = result == 0 ? f | FZ : f;
    }

    protected void sbcan(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int a = reg[A];
        int c = reg[F] & FC;
        int result = a - n - c;
        int f = result & (FS | F3 | F5) | FN;
        if (result < 0) f |= FC;
        reg[A] = (result &= 0xff);
        if (((a ^ n) & 0x80) != 0 && ((result ^ a) & 0x80) != 0) f |= FPV;
        if ((a & 0x0f) - (n & 0x0f) - c < 0) f |= FH;
        reg[F] = result == 0 ? f | FZ : f;
    }

    protected void suban(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int a = reg[A];
        int result = a - n;
        int f = result & (FS | F3 | F5) | FN;
        if (result < 0) f |= FC;
        reg[A] = (result &= 0xff);
        if (((a ^ n) & 0x80) != 0 && ((result ^ a) & 0x80) != 0) f |= FPV;
        if ((a & 0x0f) - (n & 0x0f) < 0) f |= FH;
        reg[F] = result == 0 ? f | FZ : f;
    }

    protected int incn(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        n = (n + 1) & 0xff;
        int f = n & 0xa8 | (reg[F] & FC);
        if ((n & 0x0f) == 0) f |= FH;
        if (n == 0x80) f |= FPV;
        else if (n == 0) f |= FZ;
        reg[F] = f;
        return n;
    }

    protected int decn(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        n = (n - 1) & 0xff;
        int f = n & 0xa8 | (reg[F] & FC) | FN;
        if ((n & 0x0f) == 0x0f) f |= FH;
        if (n == 0x7f) f |= FPV;
        else if (n == 0) f |= FZ;
        reg[F] = f;
        return n;
    }

    protected int rlcn(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int c = (n & 0x80) == 0 ? 0 : 1;
        n = ((n << 1) | c) & 0xff;
        int f = (n & (FS | F5 | F3)) | c | PARITY[n];
        reg[F] = n == 0 ? f | FZ : f;
        return n;
    }

    protected int rln(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int f = reg[F];
        n = (n << 1) | (f & FC);
        f = (n & (FS | F5 | F3));
        if ((n & 0x100) != 0) f |= FC;
        n &= 0xff;
        reg[F] = (n == 0 ? f | FZ : f) | PARITY[n];
        return n;
    }

    protected int rrcn(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int c = n & 0x01;
        n = ((n >> 1) | (c << 7)) & 0xff;
        int f = (n & (FS | F5 | F3)) | c | PARITY[n];
        reg[F] = n == 0 ? f | FZ : f;
        return n;
    }

    protected int rrn(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int f = reg[F];
        int c = n & 0x01;
        n = ((f & FC) == 0 ? n >> 1 : (n >> 1) | 0x80) & 0xff;
        f = (n & (FS | F5 | F3)) | c | PARITY[n];
        reg[F] = n == 0 ? f | FZ : f;
        return n;
    }

    protected int slan(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        n <<= 1;
        int f = n & (FS | F5 | F3);
        if ((n & 0x100) != 0) f |= FC;
        n &= 0xff;
        reg[F] = (n == 0 ? f | FZ : f) | PARITY[n];
        return n;
    }

    protected int slln(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        n = (n << 1) | 1;
        int f = n & (FS | F5 | F3);
        if ((n & 0x100) != 0) f |= FC;
        n &= 0xff;
        reg[F] = (n == 0 ? f | FZ : f) | PARITY[n];
        return n;
    }

    protected int sran(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int c = n & 0x01;
        n = (n >> 1) | (n & 0x80);
        int f = (n & (FS | F5 | F3)) | c | PARITY[n];
        reg[F] = n == 0 ? f | FZ : f;
        return n;
    }

    protected int srln(int n) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int c = n & 0x01;
        n >>= 1;
        int f = (n & (FS | F5 | F3)) | c | PARITY[n];
        reg[F] = n == 0 ? f | FZ : f;
        return n;
    }

    protected void bitbn(int n, int opcode) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int b = (opcode & 0x38) >> 3;
        int f = (reg[F] & FLAG_MASK_BIT) | (n & (F5 | F3)) | FH;
        n &= (1 << b);
        reg[F] = n == 0 ? f | (FZ | FPV) : f | (n & FS);
    }

    protected int setbn(int n, int opcode) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int b = (opcode & 0x38) >> 3;
        return n | (0x01 << b);
    }

    protected int resbn(int n, int opcode) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int b = (opcode & 0x38) >> 3;
        return n & ~(0x01 << b);
    }

    protected void inid(int add) {
        scfMask = FLAG_MASK_SCF_CLEAR;
        int hl = getqq(HL);
        int b = reg[B];
        int c = reg[C];
        int bc = (b << 8) | c;
        cycle();
        int result = inPort(bc);
        writeMemory(hl, result);
        setqq(HL, (hl + add) & 0xffff);
        c = ((c + add) & 0xff) + result;
        reg[B] = b = decn(b);
        reg[F] =
                (reg[F] & FLAG_MASK_INI)
                        | ((c & 0x100) != 0 ? FC | FH : 0)
                        | ((result & 0x80) >> 6)
                        | PARITY[c & 0x07 ^ b];
        MEMPTR = bc + add;
    }

    protected void outid(int add) {
        scfMask = FLAG_MASK_SCF_NORMAL;
        int hl = getqq(HL);
        int b = reg[B] = decn(reg[B]);
        int addr = (b << 8) | reg[C];
        cycle();
        int n = readMemory(hl);
        setqq(HL, hl = (hl + add) & 0xffff);
        outPort(addr, n);
        int k = (hl & 0xff) + n;
        reg[F] =
                (reg[F] & FLAG_MASK_INI)
                        | ((k & 0x100) != 0 ? FC | FH : 0)
                        | ((n & 0x80) >> 6)
                        | PARITY[(k & 0x07) ^ b];
        MEMPTR = addr + add;
    }

    // ========================================================================
    // Register pair utility functions
    // ========================================================================

    protected int getqq(int index) {
        return index == AF
                ? reg[index] | (reg[index + 1] << 8)
                : reg[index + 1] | (reg[index] << 8);
    }

    protected void setqq(int index, int value) {
        if (index == AF) {
            reg[index] = value & 0xff;
            reg[index + 1] = (value >> 8) & 0xff;
        } else {
            reg[index + 1] = value & 0xff;
            reg[index] = (value >> 8) & 0xff;
        }
    }

    protected int getdd(int index) {
        return index == AF ? SP : reg[index + 1] | (reg[index] << 8);
    }

    protected void setdd(int index, int value) {
        if (index == AF) {
            SP = value & 0xffff;
        } else {
            reg[index + 1] = value & 0xff;
            reg[index] = (value >> 8) & 0xff;
        }
    }

    protected int pop() {
        int result = readMemoryWord(SP);
        SP = (SP + 2) & 0xffff;
        return result;
    }

    protected void push(int data) {
        SP = (SP - 1) & 0xffff;
        writeMemory(SP, (data >> 8) & 0xff);
        SP = (SP - 1) & 0xffff;
        writeMemory(SP, data & 0xff);
    }

    // ========================================================================
    // State / debug
    // ========================================================================

    @Override
    public String getState() {
        return "AF :"
                + Util.hex((short) getqq(AF))
                + " HL :"
                + Util.hex((short) getqq(HL))
                + " DE :"
                + Util.hex((short) getqq(DE))
                + " BC :"
                + Util.hex((short) getqq(BC))
                + " IX :"
                + Util.hex((short) IX)
                + " IY :"
                + Util.hex((short) IY)
                + "\n"
                + "AF':"
                + Util.hex((byte) reg[A1])
                + Util.hex((byte) reg[F1])
                + " HL':"
                + Util.hex((short) getqq(H1))
                + " DE':"
                + Util.hex((short) getqq(D1))
                + " BC':"
                + Util.hex((short) getqq(B1))
                + " Cycles: "
                + Util.hex((int) cycles);
    }

    protected static final Register[] REGISTERS = {
        new Register("Flags", 8, "SZ-H-VNC"),
        new Register("AF", 16),
        new Register("AF'", 16, 1),
        new Register("HL", 16),
        new Register("HL'", 16, 1),
        new Register("DE", 16),
        new Register("DE'", 16, 1),
        new Register("BC", 16),
        new Register("BC'", 16, 1),
        new Register("IX", 16),
        new Register("SP", 16, 1),
        new Register("IY", 16),
        new Register("I", 8, 1),
        new Register("PC", 16),
        new Register("R", 8, 1)
    };

    @Override
    public Register[] getRegisters() {
        return REGISTERS;
    }

    @Override
    public int getRegisterValue(int index) {
        switch (index) {
            case 0:
                return reg[F];
            case 1:
                return getqq(AF);
            case 2:
                return reg[F1] | (reg[A1] << 8);
            case 3:
                return getqq(HL);
            case 4:
                return getqq(H1);
            case 5:
                return getqq(DE);
            case 6:
                return getqq(D1);
            case 7:
                return getqq(BC);
            case 8:
                return getqq(B1);
            case 9:
                return IX;
            case 10:
                return SP;
            case 11:
                return IY;
            case 12:
                return I;
            case 13:
                return PC;
            case 14:
                return (R & 0x7f) | R7;
            default:
                return 0;
        }
    }

    @Override
    public int getProgramCounter() {
        return PC;
    }

    // ========================================================================
    // Fetcher classes
    // ========================================================================

    public class Fetcher {
        public int fetch() {
            int result = readByte(PC);
            PC = (PC + 1) & 0xffff;
            return result;
        }
    }

    public class InterruptFetcher extends Fetcher {
        @Override
        public int fetch() {
            return readByte(PC);
        }
    }
}
