/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      A3000 address decoder and MEMC page translation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.archimedes;

import java.util.Arrays;
import jemu.core.cpu.ARM2;
import jemu.core.device.memory.Memory;

/** A3000 address decoder and MEMC page translation. Register writes encode data in address. */
public final class ArchimedesMemory extends Memory implements ARM2.Bus {
    int tracePC;
    final byte[] ram;
    private byte[] rom;
    private final int[] pages = new int[8192], access = new int[8192];
    final int[] dma = new int[7];
    int control;
    private boolean supervisor = true, overlay = true;
    final ArchimedesJoystick joystick = new ArchimedesJoystick();
    final ArchimedesIOC ioc = new ArchimedesIOC();
    final ArchimedesCDROM cdrom = new ArchimedesCDROM();
    final ArchimedesHardDisk hardDisk = new ArchimedesHardDisk(ioc);
    final ArchimedesVideo video;
    final ArchimedesFloppy floppy;
    final ArchimedesSound sound;

    public ArchimedesMemory(int megabytes) {
        super("MEMC1a", 0x4000000);
        if (megabytes != 1 && megabytes != 2 && megabytes != 4)
            throw new IllegalArgumentException("A3000 RAM: 1, 2 or 4 MB");
        ram = new byte[megabytes << 20];
        sound = new ArchimedesSound(this);
        floppy = new ArchimedesFloppy(ioc);
        video = new ArchimedesVideo(this);
        reset();
    }

    public void setSupervisor(boolean value) {
        supervisor = value;
    }

    public void loadROM(byte[] data) {
        if (data.length != 0x80000 && data.length != 0x200000)
            throw new IllegalArgumentException(
                    "Expected merged 512 KB RISC OS 2 or 2 MB RISC OS 3 ROM");
        rom = data.clone();
        ioc.rtc.configureROM(data.length == 0x200000);
        reset();
    }

    public int readByte(int address, Object config) {
        boolean saved = supervisor, romMap = overlay;
        try {
            supervisor = true;
            return readByte(address);
        } catch (ARM2.Abort e) {
            return 255;
        } finally {
            supervisor = saved;
            overlay = romMap;
        }
    }

    public boolean hasROM() {
        return rom != null;
    }

    public void reset() {
        Arrays.fill(pages, -1);
        Arrays.fill(access, 0);
        Arrays.fill(dma, 0);
        control = 0;
        overlay = true;
        supervisor = true;
        ioc.reset();
        joystick.reset();
        hardDisk.reset();
        cdrom.reset();
        if (sound != null) sound.reset();
        if (floppy != null) floppy.reset();
        if (video != null) video.reset();
    }

    private int physical(int address, boolean write) {
        if (address >= 0x2000000) {
            if (!supervisor) throw new ARM2.Abort();
            return (address - 0x2000000) & (ram.length - 1);
        }
        int page = address >>> 12;
        if (pages[page] < 0) throw new ARM2.Abort();
        int p = access[page];
        if (!supervisor && (p >= 2 || (write && p == 1))) throw new ARM2.Abort();
        return (pages[page] + (address & 4095)) & (ram.length - 1);
    }

    public int readByte(int address) {
        int a = address & 0x3ffffff;
        if (a < 0x3000000) {
            if (overlay && a < 4096 && rom != null) return rom[a & (rom.length - 1)] & 255;
            return ram[physical(a, false)] & 255;
        }
        if (a >= 0x3800000) {
            overlay = false;
            return rom == null ? 255 : rom[a & (rom.length - 1)] & 255;
        }
        if (!supervisor) throw new ARM2.Abort();
        if (a >= 0x3000000 && a < 0x3400000) {
            if (((a >>> 16) & 7) == 2) return joystick.read(a);
            if (cdrom.handles(a)) return cdrom.read(a);
            if (hardDisk.handles(a)) return hardDisk.read(a) & 255;
            if ((a & 0x200000) == 0) return 255;
            int bank = (a >>> 16) & 7;
            if (bank == 0) {
                int value = ioc.read(a);
                return (a & 0x7c) == 0 ? (value & ~4) | (floppy.ready() ? 4 : 0) : value;
            }
            if (bank == 1) return floppy.read(a);
            return 255;
        }
        return 255;
    }

    public int writeByte(int address, int value) {
        int a = address & 0x3ffffff;
        value &= 255;
        if (a < 0x3000000) {
            ram[physical(a, true)] = (byte) value;
            return value;
        }
        if (!supervisor) throw new ARM2.Abort();
        if (a < 0x3400000) {
            if (cdrom.handles(a)) {
                cdrom.write(a, value);
                return value;
            }
            if (hardDisk.handles(a)) {
                hardDisk.write(a, value);
                return value;
            }
            if ((a & 0x200000) != 0) {
                int bank = (a >>> 16) & 7;
                if (bank == 0) {
                    ioc.write(a, value);
                } else if (bank == 1) floppy.write(a, value);
                else if (bank == 5 && ((a >>> 19) & 3) == 2) floppy.latch(a, value);
            }
        } else if (a >= 0x3600000 && a < 0x3800000) memc(a);
        else if (a >= 0x3800000) cam(a);
        return value;
    }

    public int readMemoryDword(int address) {
        int a = address & ~3;
        if (a >= 0x3000000 && a < 0x3400000) {
            if (!supervisor) throw new ARM2.Abort();
            if (cdrom.handles(a)) return cdrom.read(a) | 0xff00;
            if (hardDisk.handles(a)) return hardDisk.read(a);
            return readByte(a);
        }
        return super.readMemoryDword(a);
    }

    public int writeMemoryDword(int address, int value) {
        int a = address & 0x3ffffff;
        if (a >= 0x3000000) {
            if (!supervisor) throw new ARM2.Abort();
            if (a < 0x3400000) {
                if (cdrom.handles(a)) cdrom.write(a, value >>> 16);
                else if (hardDisk.handles(a)) hardDisk.write(a, value >>> 16);
                else writeByte(a, value >>> 16);
            } else if (a < 0x3600000) video.write(value);
            else if (a < 0x3800000) memc(a);
            else cam(a);
            return value;
        }
        return super.writeMemoryDword(a & ~3, value);
    }

    private void memc(int a) {
        int reg = (a >>> 17) & 7;
        if (reg == 7) {
            control = a & 0x3ffc;
        } else {
            dma[reg] = (a & 0x1fffc) << 2;
            sound.dma(reg, dma[reg]);
        }
    }

    private void cam(int a) {
        int size = (control >>> 2) & 3, physical, logical, permission = (a >>> 8) & 3;
        switch (size) {
            case 0:
                physical = a & 127;
                logical = ((a >>> 12) & 2047) | ((a & 0xc00) << 1);
                break;
            case 1:
                physical = ((a >>> 1) & 63) | ((a & 1) << 6);
                logical = ((a >>> 13) & 1023) | (a & 0xc00);
                break;
            case 2:
                physical = ((a >>> 2) & 31) | ((a & 3) << 5);
                logical = ((a >>> 14) & 511) | ((a >>> 1) & 0x600);
                break;
            default:
                physical =
                        ((a >>> 3) & 15)
                                | ((a & 1) << 4)
                                | ((a & 2) << 5)
                                | ((a & 4) << 3)
                                | (a & 0x80)
                                | ((a & 0x1000) >>> 4);
                logical = ((a >>> 15) & 255) | ((a >>> 2) & 0x300);
                break;
        }
        if (Boolean.getBoolean("jemu.archimedes.traceCAM"))
            System.out.printf(
                    "CAM %08x size%d physical%d logical%d permission%d PC%08x%n",
                    a, size, physical, logical, permission, tracePC);
        int length = 1 << size, offset = physical << (12 + size);
        if (offset >= ram.length) return;
        for (int i = 0; i < pages.length; i++)
            if (pages[i] >= offset && pages[i] < offset + (length << 12)) pages[i] = -1;
        for (int i = 0; i < length; i++) {
            int p = logical * length + i;
            if (p < pages.length) {
                pages[p] = offset + (i << 12);
                access[p] = permission;
            }
        }
    }
}
