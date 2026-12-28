/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Risc PC physical bus, ARM710 CP15 and ARMv3 two-level page tables.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.riscpc;

import jemu.core.cpu.*;
import jemu.core.device.memory.Memory;
import java.util.*;
/** Risc PC physical bus, ARM710 CP15 and ARMv3 two-level page tables. */
public final class RiscPCMemory extends Memory implements ARM710.Bus {
    public final byte[] ram = new byte[32 << 20], vram = new byte[2 << 20];
    private byte[] rom = new byte[4 << 20];
    final RiscPCIOMD iomd = new RiscPCIOMD();
    final RiscPCSound sound = new RiscPCSound(this);
    final RiscPCFloppy floppy = new RiscPCFloppy(iomd);
    final jemu.system.pc486.RiscPCStorageBridge storage =
            new jemu.system.pc486.RiscPCStorageBridge(
                    level -> {
                        if (level) iomd.b |= 2;
                        else iomd.b &= ~2;
                    });
    final RiscPCVideo video = new RiscPCVideo(this);
    /** Diagnostic PC for trace messages; only maintained when a trace flag is on. */
    static final boolean TRACE =
            Boolean.getBoolean("jemu.riscpc.traceCP15")
                    || Boolean.getBoolean("jemu.riscpc.traceFault");

    private int fetchWait;
    private boolean supervisor = true;
    private int control = 0x40, ttbr, domains, fsr, far;
    int tracePC;
    long faults;
    private final int[] superRegs = new int[16];
    private int superMode, superIndex;

    public RiscPCMemory() {
        super("IOMD/ARM710 MMU", 0x20000000);
        iomd.storage = storage;
        iomd.floppy = floppy;
        iomd.sound = sound;
        reset();
    }
    /** ROM image; the renderer uses it directly when the video DMA points into ROM. */
    byte[] romBytes() {
        return rom;
    }

    public void loadROM(byte[] b) {
        if (b.length != 4 << 20)
            throw new IllegalArgumentException("Risc PC requires a merged 4 MiB ROM");
        rom = b.clone();
        reset();
    }

    public void reset() {
        control = 0x40;
        ttbr = domains = fsr = far = 0;
        faults = 0;
        supervisor = true;
        iomd.reset();
        storage.reset();
        floppy.reset();
        sound.reset();
        video.reset();
        superMode = 0;
        int[] defaults = {0x3b, 0x9f, 0xdc, 0x78, 0, 0, 0xff, 0, 0, 0, 0, 0, 0, 0x65, 2, 0};
        System.arraycopy(defaults, 0, superRegs, 0, 16);
    }

    public void setSupervisor(boolean b) {
        supervisor = b;
    }

    public int cp15Read(int r) {
        switch (r) {
            case 0:
                return 0x41007100;
            case 1:
                return control;
            case 2:
                return ttbr;
            case 3:
                return domains;
            case 5:
                return fsr;
            case 6:
                return far;
            default:
                return 0;
        }
    }

    public void cp15Write(int r, int v) {
        if (Boolean.getBoolean("jemu.riscpc.traceCP15"))
            System.out.printf("CP15 c%d=%08x PC=%08x%n", r, v, tracePC);
        switch (r) {
            case 1:
                control = v | 0x40;
                break;
            case 2:
                ttbr = v & 0xffffc000;
                break;
            case 3:
                domains = v;
                break;
            case 5:
            case 6:
                break;
        }
    }

    private int fault(int addr, int domain, int type) {
        far = addr;
        fsr = (domain << 4) | type;
        faults++;
        if (Boolean.getBoolean("jemu.riscpc.traceFault"))
            System.out.printf(
                    "FAULT pc=%08x addr=%08x fsr=%02x supervisor=%s%n",
                    tracePC, addr, fsr, supervisor);
        throw new ARM2.Abort();
    }

    private boolean allowed(int ap, boolean write) {
        switch (ap) {
            case 0:
                return (control & 0x300) == 0x100
                        ? supervisor && !write
                        : (control & 0x300) == 0x200 && !write;
            case 1:
                return supervisor;
            case 2:
                return supervisor || !write;
            default:
                return true;
        }
    }

    private int translate(int addr, boolean write) {
        if ((control & 1) == 0) return addr;
        int d = phys32(ttbr | ((addr >>> 18) & 0x3ffc)),
                domain = (d >>> 5) & 15,
                kind = d & 3,
                ap,
                phys,
                type;
        if (kind == 2) {
            phys = (d & 0xfff00000) | (addr & 0xfffff);
            ap = (d >>> 10) & 3;
            type = 0xd;
        } else if (kind == 1) {
            int p = phys32((d & 0xfffffc00) | ((addr >>> 10) & 0x3fc));
            if ((p & 3) == 1) {
                phys = (p & 0xffff0000) | (addr & 65535);
                ap = (p >>> (4 + ((addr >>> 13) & 6))) & 3;
            } else if ((p & 3) == 2) {
                phys = (p & 0xfffff000) | (addr & 4095);
                ap = (p >>> (4 + ((addr >>> 9) & 6))) & 3;
            } else return fault(addr, domain, 7);
            type = 0xf;
        } else return fault(addr, domain, 5);
        int access = (domains >>> (domain * 2)) & 3;
        if (access == 0 || access == 2) return fault(addr, domain, type - 4);
        if (access == 1 && !allowed(ap, write)) return fault(addr, domain, type);
        return phys;
    }

    public int fetch32(int addr) {
        if (TRACE) tracePC = addr;
        int p = translate(addr, false) & ~3;
        fetchWait = (p & 0x1f000000) == 0 && (control & 4) == 0 ? 3 : 0;
        return phys32(p);
    }

    public int fetchWaitCycles() {
        return fetchWait;
    }

    public int readByte(int a) {
        int p = translate(a, false);
        int region = p & 0x1f000000;
        if (region == 0) return rom[p & (rom.length - 1)] & 255;
        if (region == 0x02000000) return vram[p & (vram.length - 1)] & 255;
        if (region >= 0x10000000 && region < 0x14000000) return ram[p & (ram.length - 1)] & 255;
        if (region == 0x03000000) return ioRead(p) & 255;
        return 255;
    }

    public int readMemoryDword(int a) {
        return phys32(translate(a, false) & ~3);
    }

    public int writeByte(int a, int v) {
        int p = translate(a, true);
        writePhysical(p, v, true);
        return v;
    }

    public int writeMemoryDword(int a, int v) {
        int p = translate(a, true) & ~3;
        writePhysical(p, v, false);
        return v;
    }

    public int readByte(int a, Object config) {
        boolean old = supervisor;
        try {
            supervisor = true;
            return readByte(a);
        } catch (ARM2.Abort ex) {
            return 255;
        } finally {
            supervisor = old;
        }
    }

    int physicalByte(int p) {
        p &= 0x1fffffff;
        int region = p & 0x1f000000;
        if (region >= 0x10000000 && region < 0x14000000) return ram[p & (ram.length - 1)] & 255;
        if (region == 0x02000000) return vram[p & (vram.length - 1)] & 255;
        if (region == 0) return rom[p & (rom.length - 1)] & 255;
        return 255;
    }

    int phys32(int p) {
        p &= 0x1fffffff;
        int region = p & 0x1f000000;
        if (region == 0x03000000) return ioRead(p);
        byte[] target =
                region >= 0x10000000 && region < 0x14000000
                        ? ram
                        : region == 0x02000000 ? vram : region == 0 ? rom : null;
        if (target == null) return -1;
        return bytes32(target, target.length - 1, p & (target.length - 1));
    }

    private static int bytes32(byte[] t, int mask, int at) {
        return (t[at] & 255)
                | ((t[(at + 1) & mask] & 255) << 8)
                | ((t[(at + 2) & mask] & 255) << 16)
                | (t[(at + 3) & mask] << 24);
    }

    void writePhysical(int p, int v, boolean bytes) {
        p &= 0x1fffffff;
        int region = p & 0x1f000000;
        if (region == 0x03000000) {
            if ((p & 0xc00000) == 0x400000) {
                video.write(v);
                return;
            }
            ioWrite(p, v);
            return;
        }
        byte[] target =
                region >= 0x10000000 && region < 0x14000000
                        ? ram
                        : region == 0x02000000 ? vram : null;
        if (target == null) return;
        int mask = target.length - 1, at = p & mask;
        target[at] = (byte) v;
        if (!bytes) {
            if ((at & 3) == 0 && at + 4 <= target.length) {
                target[at + 1] = (byte) (v >>> 8);
                target[at + 2] = (byte) (v >>> 16);
                target[at + 3] = (byte) (v >>> 24);
            } else {
                target[(at + 1) & mask] = (byte) (v >>> 8);
                target[(at + 2) & mask] = (byte) (v >>> 16);
                target[(at + 3) & mask] = (byte) (v >>> 24);
            }
        }
    }

    int ioRead(int p) {
        if (p >= 0x3012000 && p <= 0x302a000) return floppy.dmaRead(p);
        if ((p & 0x70000) == 0) return iomd.read(p);
        if (p == 0x3310000) return iomd.buttons;
        if (p >= 0x3010000 && p < 0x3012000) {
            int port = (p >>> 2) & 0x3ff;
            if (port >= 0x3f2 && port <= 0x3f7 && port != 0x3f6) return floppy.read(port);
            if ((port >= 0x1f0 && port <= 0x1f7) || port == 0x3f6)
                return storage.read(port, port == 0x1f0);
            if (superMode == 2 && port == 0x3f1) return superRegs[superIndex & 15];
            if (port == 0x3fd) return 0x60;
            if (port == 0x379) return 0xdf;
            return 255;
        }
        return -1;
    }

    void ioWrite(int p, int v) {
        if (p >= 0x3012000 && p <= 0x302a000) {
            floppy.dmaWrite(p, v);
            return;
        }
        if ((p & 0x70000) == 0) {
            iomd.write(p, v);
            return;
        }
        if (p >= 0x3010000 && p < 0x3012000) {
            int port = (p >>> 2) & 0x3ff;
            if (port >= 0x3f2 && port <= 0x3f7 && port != 0x3f6) {
                floppy.write(port, v);
                return;
            }
            if ((port >= 0x1f0 && port <= 0x1f7) || port == 0x3f6) {
                storage.write(port, v, port == 0x1f0);
                return;
            }
            v &= 255;
            if (port == 0x3f0) {
                if (v == 0xaa) superMode = 0;
                else if (v == 0x55 && superMode < 2) superMode++;
                else if (superMode == 2) superIndex = v;
                return;
            }
            if (superMode == 2 && port == 0x3f1) superRegs[superIndex & 15] = v;
        }
    }
}
