/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Z80N extensions, isolated from the CPUs of existing JEMU systems.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.next;

import jemu.core.cpu.Z80;

/**
 * Z80N extensions, isolated from the CPUs of existing JEMU systems. Instruction semantics
 * cross-checked against zx_go/pkg/z80/z80n.go (MIT).
 */
public final class Z80N extends Z80 {
    private final SpectrumNext next;

    public Z80N(SpectrumNext next) {
        super(3546900);
        this.next = next;
    }

    @Override
    public void step() {
        int reset = next.consumeReset();
        if (reset != 0) {
            if (reset == 2) {
                long elapsed = cycles;
                reset();
                cycles = elapsed;
            } else {
                PC = I = R = R7 = IM = MEMPTR = 0;
                IFF1 = IFF2 = false;
                interruptPending = 0;
                interruptExecute = inHalt = false;
            }
        }
        if (next.dmaDebt > 0) {
            int debt = next.dmaDebt;
            next.dmaDebt = 0;
            cycle(debt);
            return;
        }
        if (!interruptExecute
                && next.hostAPI
                && readByte(PC) == 0xcf
                && readByte((PC + 1) & 65535) >= 0x80) {
            int api = readByte((PC + 1) & 65535);
            PC = (PC + 2) & 65535;
            next.esxdos.call(this, api);
            R++;
            cycle(16);
            return;
        }
        super.step();
    }

    @Override
    protected int fetchOpCode() {
        int pc = PC;
        next.nextMemory.beforeM1(pc, next.regs);
        int op = super.fetchOpCode();
        next.nextMemory.afterM1(pc, next.regs);
        return op;
    }

    @Override
    protected void executeED(int op) {
        long start = getCycles();
        int time = 8, n, v, s, de = getqq(DE), hl = getqq(HL);
        switch (op) {
            case 0x23:
                reg[A] = ((reg[A] << 4) | (reg[A] >>> 4)) & 255;
                break;
            case 0x24:
                reg[A] = Integer.reverse(reg[A]) >>> 24;
                break;
            case 0x27:
                n = reg[A] & fetchByte();
                reg[F] = FH | PARITY[n] | (n & (FS | F5 | F3)) | (n == 0 ? FZ : 0);
                time = 11;
                break;
            case 0x28:
                s = reg[B] & 31;
                setqq(DE, s >= 16 ? 0 : de << s);
                break;
            case 0x29:
                s = reg[B] & 31;
                setqq(DE, ((short) de) >> s);
                break;
            case 0x2a:
                s = reg[B] & 31;
                setqq(DE, de >>> s);
                break;
            case 0x2b:
                s = reg[B] & 31;
                setqq(DE, s >= 16 ? 65535 : (de >>> s) | (65535 << (16 - s)));
                break;
            case 0x2c:
                s = reg[B] & 15;
                setqq(DE, (de << s) | (de >>> (16 - s)));
                break;
            case 0x30:
                setqq(DE, reg[D] * reg[E]);
                break;
            case 0x31:
                setqq(HL, hl + reg[A]);
                break;
            case 0x32:
                setqq(DE, de + reg[A]);
                break;
            case 0x33:
                setqq(BC, getqq(BC) + reg[A]);
                break;
            case 0x34:
                setqq(HL, hl + fetchWord());
                time = 16;
                break;
            case 0x35:
                setqq(DE, de + fetchWord());
                time = 16;
                break;
            case 0x36:
                setqq(BC, getqq(BC) + fetchWord());
                time = 16;
                break;
            case 0x8a:
                n = fetchByte() << 8;
                n |= fetchByte();
                push(n);
                time = 23;
                break;
            case 0x90:
                outPort(getqq(BC), readMemory(hl));
                setqq(HL, hl + 1);
                time = 16;
                break;
            case 0x91:
                n = fetchByte();
                next.writeNextReg(n, fetchByte());
                time = 20;
                break;
            case 0x92:
                next.writeNextReg(fetchByte(), reg[A]);
                time = 17;
                break;
            case 0x93:
                n = (((reg[H] & 24) << 3) | ((reg[L] & 224) >>> 2) | (reg[H] & 7)) + 1;
                n &= 255;
                reg[H] = (reg[H] & 224) | ((n & 192) >>> 3) | (n & 7);
                reg[L] = (reg[L] & 31) | ((n & 56) << 2);
                break;
            case 0x94:
                n = reg[D];
                setqq(
                        HL,
                        0x4000
                                | ((n & 192) << 5)
                                | ((n & 7) << 8)
                                | ((n & 56) << 2)
                                | (reg[E] >>> 3));
                break;
            case 0x95:
                reg[A] = 128 >>> (reg[E] & 7);
                break;
            case 0x98:
                PC = (PC & 0xc000) | (inPort(getqq(BC)) << 6);
                time = 13;
                break;
            case 0xa5:
                v = readMemory(hl);
                writeMemory(de, v);
                reg[L] = (reg[L] + 1) & 255;
                reg[D] = (reg[D] + 1) & 255;
                reg[F] = (reg[F] & FC) | (v & (FS | F5 | F3)) | (v == 0 ? FZ : 0);
                time = 14;
                break;
            case 0xa4:
            case 0xac:
            case 0xb4:
            case 0xbc:
            case 0xb7:
                int src = op == 0xb7 ? (hl & 0xfff8) | (de & 7) : hl;
                v = readMemory(src);
                if (v != reg[A]) writeMemory(de, v);
                if (op != 0xb7) setqq(HL, hl + 1);
                setqq(DE, de + ((op == 0xac || op == 0xbc) ? -1 : 1));
                setqq(BC, getqq(BC) - 1);
                n = (v + reg[A]) & 255;
                reg[F] =
                        (reg[F] & (FS | FZ | FC))
                                | (getqq(BC) != 0 ? FPV : 0)
                                | (n & F3)
                                | ((n & 2) << 4);
                time = 16;
                if ((op == 0xb4 || op == 0xbc || op == 0xb7) && getqq(BC) != 0) {
                    PC = (PC - 2) & 65535;
                    time = 21;
                }
                break;
            default:
                super.executeED(op);
                return;
        }
        R++;
        // Both opcode fetches (8T) have already run in the parent decoder.
        int extra = time - 8 - (int) (getCycles() - start);
        if (extra > 0) cycle(extra);
    }
}
