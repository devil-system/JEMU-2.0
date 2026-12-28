/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      F18A GPU workspace and bus, with the additional stack instructions.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ti99;

import jemu.core.cpu.TMS9900;
import jemu.core.device.memory.Memory;

/** F18A GPU workspace and bus, with the additional stack instructions. */
final class TI99F18AGpu extends Memory {
    private final TI99F18A vdp;
    private final TMS9900 cpu =
            new TMS9900(75000000) {
                @Override
                protected void writeCpuByte(int address, int value) {
                    writeByte(address & 65535, value & 255);
                }

                @Override
                protected void writeWord(int address, int value) {
                    writeByte(address & 65534, value >>> 8);
                    writeByte((address & 65534) + 1, value & 255);
                }
            };
    boolean running;
    private boolean started;
    private int remainder;

    TI99F18AGpu(TI99F18A vdp) {
        super("F18A GPU bus", 65536);
        this.vdp = vdp;
        cpu.setMemoryDevice(this);
        cpu.setWorkspacePointer(0xf000);
    }

    void start(int address) {
        remainder = 0;
        cpu.setProgramCounter(address);
        cpu.setWorkspacePointer(0xf000);
        cpu.setStatus(0x01c0);
        started = true;
        running = true;
    }

    void resumeAtCurrent() {
        if (started) {
            cpu.setProgramCounter(cpu.getProgramCounter());
            running = true;
        }
    }

    void enable() {
        started = true;
        resumeAtCurrent();
    }

    void resetGpu() {
        running = false;
        started = false;
        remainder = 0;
        cpu.setProgramCounter(0x4000);
        cpu.setWorkspacePointer(0xf000);
        cpu.setStatus(0x01c0);
    }

    void tick(int cycles) {
        if (!running) return;
        remainder += cycles * 25;
        while (remainder >= 8 && running) {
            remainder -= 8;
            step();
        }
    }

    private int word(int address) {
        return readByte(address) << 8 | readByte((address + 1) & 65535);
    }

    private void word(int address, int value) {
        writeByte(address, value >>> 8);
        writeByte((address + 1) & 65535, value & 255);
    }

    private void step() {
        int pc = cpu.getProgramCounter(), op = word(pc);
        if (op == 0x0340) {
            cpu.setProgramCounter(pc + 2);
            running = false;
            return;
        }
        if (op == 0x0c00) {
            int sp = (cpu.getRegister(15) + 2) & 65535;
            cpu.setProgramCounter(word(sp));
            cpu.setRegister(15, sp);
            return;
        }
        if ((op & 0xff00) == 0x0e00) {
            int count = (op >>> 4) & 15;
            if (count == 0) {
                count = cpu.getRegister(0) & 15;
                if (count == 0) count = 16;
            }
            int reg = op & 15, value = cpu.getRegister(reg), carry = 0;
            for (int i = 0; i < count; i++) {
                carry = (value >>> 15) & 1;
                value = ((value << 1) & 65535) | carry;
            }
            int st = cpu.getStatus() & ~0x7000;
            if (value == 0) st |= 0x2000;
            else {
                st |= 0x8000;
                if ((value & 0x8000) == 0) st |= 0x4000;
            }
            if (carry != 0) st |= 0x1000;
            cpu.setRegister(reg, value);
            cpu.setStatus(st);
            cpu.setProgramCounter(pc + 2);
            return;
        }
        if ((op & 0xfc00) == 0x2c00) {
            pixel(op, pc);
            return;
        }
        int group = op & 0xffc0;
        if (group == 0x0c80 || group == 0x0d00 || group == 0x0f00) {
            int reg = op & 15, mode = (op >>> 4) & 3, addr = 0, after = pc + 2;
            if (mode == 0) addr = 0xf000 + reg * 2;
            else if (mode == 1 || mode == 3) addr = cpu.getRegister(reg);
            else {
                addr = word(after) + (reg == 0 ? 0 : cpu.getRegister(reg));
                after += 2;
            }
            addr &= 65535;
            int sp = cpu.getRegister(15);
            if (group == 0x0c80) {
                word(sp, after);
                cpu.setRegister(15, sp - 2);
                after = addr;
            } else if (group == 0x0d00) {
                word(sp, word(addr));
                cpu.setRegister(15, sp - 2);
            } else {
                sp = (sp + 2) & 65535;
                word(addr, word(sp));
                cpu.setRegister(15, sp);
            }
            if (mode == 3) cpu.setRegister(reg, cpu.getRegister(reg) + 2);
            cpu.setProgramCounter(after);
            return;
        }
        cpu.step();
    }

    public int readByte(int address) {
        int a = address & 65535;
        if (a < 0x4000 || a >= 0xf000) return vdp.vram[a] & 255;
        if (a < 0x5000) return vdp.vram[a & 0x47ff] & 255;
        if (a < 0x6000) {
            int color = vdp.colors[(a & 127) >>> 1];
            return (a & 1) == 0 ? (color >>> 16) & 15 : ((color >>> 8) & 15) << 4 | (color & 15);
        }
        if (a < 0x7000) return vdp.getRegister(a & 63);
        if (a < 0x8000) return (a & 1) == 0 ? vdp.getCurrentLine() : vdp.getBlanking();
        if (a >= 0xa000 && a < 0xb000) return 0x18;
        // Enhanced status data is write-only from the GPU bus.
        if (a >= 0xb000 && a < 0xc000) return 0;
        return 0;
    }

    public int writeByte(int address, int value) {
        int a = address & 65535, b = value & 255;
        if (a < 0x4000 || a >= 0xf000) vdp.vram[a] = (byte) b;
        else if (a < 0x5000) vdp.vram[a & 0x47ff] = (byte) b;
        else if (a < 0x6000) {
            int n = (a & 127) >>> 1, c = vdp.colors[n];
            vdp.colors[n] =
                    (a & 1) == 0
                            ? (c & 0xff00ffff) | ((b & 15) * 17 << 16)
                            : (c & 0xffff0000) | ((b >>> 4) * 17 << 8) | (b & 15) * 17;
        } else if (a < 0x7000) vdp.writeRegister(a & 63, b);
        else if (a >= 0x8000 && a < 0x9000) {
            if ((a & 15) != 8) vdp.vram[a & 0x800f] = (byte) b;
            else {
                int src = wordRaw(0x8000),
                        dst = wordRaw(0x8002),
                        w = vdp.vram[0x8004] & 255,
                        h = vdp.vram[0x8005] & 255,
                        stride = vdp.vram[0x8006] & 255,
                        control = vdp.vram[0x8007] & 255,
                        dir = (control & 2) == 0 ? 1 : -1;
                byte fill = vdp.vram[src];
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        vdp.vram[dst & 65535] = (control & 1) == 0 ? vdp.vram[src & 65535] : fill;
                        dst += dir;
                        if ((control & 1) == 0) src += dir;
                    }
                    dst += dir * (stride - w);
                    if ((control & 1) == 0) src += dir * (stride - w);
                }
            }
        } else if (a >= 0xb000 && a < 0xc000) vdp.vram[0xb000] = (byte) (b & 127);
        return b;
    }
    /** F18A XOP/PIX instruction used by bitmap programs. */
    private void pixel(int op, int pc) {
        int ts = (op >>> 4) & 3, s = op & 15, next = pc + 2, source;
        if (ts == 0) source = 0xf000 + (s << 1);
        else if (ts == 1) source = cpu.getRegister(s);
        else if (ts == 2) {
            int displacement = word(next);
            next += 2;
            source = s == 0 ? displacement : displacement + cpu.getRegister(s);
        } else source = cpu.getRegister(s);
        source &= 65535;
        int controlAddress = 0xf000 + (((op >>> 6) & 15) << 1),
                x1 = word(source),
                x2 = word(controlAddress);
        int pixelOffset = 0, addr;
        if ((x2 & 0x8000) != 0) {
            addr =
                    ((vdp.getRegister(4) & 4) != 0 ? 0x2000 : 0)
                            | ((x1 & 0x00f8) << 5)
                            | ((x1 & 0xf800) >>> 8)
                            | (x1 & 7);
        } else {
            pixelOffset = ((x1 & 0xff00) >>> 8) + (x1 & 0xff) * vdp.bitmapWidthForGpu();
            addr = vdp.bitmapBaseForGpu() + (pixelOffset >>> 2);
        }
        if ((x2 & 0xc000) == 0) {
            int pixByte = readByte(addr),
                    bitShift = (pixelOffset & 3) << 1,
                    mask = 0xc0 >>> bitShift;
            int pix = (pixByte & mask) >>> (6 - bitShift);
            boolean write = (x2 & 0x0400) == 0;
            if (write && (x2 & 0x0200) != 0) {
                boolean equal = pix == ((x2 & 0x0030) >>> 4);
                if (((x2 & 0x0100) != 0) != equal) write = false;
            }
            if (write) {
                int newPixel = (x2 & 3) << (6 - bitShift);
                writeByte(addr, (pixByte & ~mask) | newPixel);
            }
            if ((x2 & 0x0800) != 0) {
                x2 = (x2 & 0xfffc) | pix;
                word(controlAddress, x2);
            }
        } else {
            word(controlAddress, addr);
        }
        cpu.setProgramCounter(next);
        if (ts == 3) cpu.setRegister(s, cpu.getRegister(s) + 2);
    }

    private int wordRaw(int a) {
        return (vdp.vram[a] & 255) << 8 | (vdp.vram[a + 1] & 255);
    }
}
