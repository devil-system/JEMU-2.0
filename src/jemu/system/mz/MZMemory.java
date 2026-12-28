/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Banked DRAM, monitor ROM, legacy VRAM and GDG memory windows.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.mz;

import jemu.core.device.memory.Memory;
/** Banked DRAM, monitor ROM, legacy VRAM and GDG memory windows. */
public final class MZMemory extends Memory {
    final byte[] ram = new byte[65536], text = new byte[4096], pcg = new byte[4096];
    byte[] rom, font;
    final MZ machine;
    final boolean enhanced;
    boolean lowRom = true, highDevice = true, cgRom, videoMapped, pcgMapped, locked;

    MZMemory(MZ machine, boolean enhanced) {
        super("Sharp MZ memory", 16);
        this.machine = machine;
        this.enhanced = enhanced;
    }

    public void reset() {
        lowRom = highDevice = true;
        cgRom = videoMapped = pcgMapped = locked = false;
    }

    boolean legacy() {
        return !enhanced || machine.video.legacy();
    }

    public int readByte(int addr) {
        addr &= 65535;
        if (addr < 0x1000 && lowRom) return rom[addr] & 255;
        if (enhanced && addr >= 0x1000 && addr < 0x2000 && cgRom) return rom[addr] & 255;
        if (enhanced
                && !legacy()
                && videoMapped
                && addr >= 0x8000
                && addr < (machine.video.hires() ? 0xc000 : 0xa000))
            return machine.video.read(addr - 0x8000);
        if (enhanced && legacy() && pcgMapped && addr >= 0xc000 && addr < 0xd000)
            return pcg[addr & 4095] & 255;
        if (addr >= 0xe000 && locked) return 255;
        if (legacy() && highDevice && addr >= 0xd000 && addr < 0xe000)
            return text[addr & 4095] & 255;
        if (addr >= 0xe000 && highDevice) {
            if (!enhanced || addr < 0xe010) return machine.mmioRead(addr & 15);
            return rom[addr - 0xc000] & 255;
        }
        return ram[addr] & 255;
    }

    public int writeByte(int addr, int value) {
        addr &= 65535;
        value &= 255;
        if (enhanced
                && !legacy()
                && videoMapped
                && addr >= 0x8000
                && addr < (machine.video.hires() ? 0xc000 : 0xa000)) {
            machine.video.write(addr - 0x8000, value);
            return value;
        }
        if (enhanced && legacy() && pcgMapped && addr >= 0xc000 && addr < 0xd000) {
            pcg[addr & 4095] = (byte) value;
            return value;
        }
        if (addr >= 0xe000 && locked) return value;
        if (legacy() && highDevice && addr >= 0xd000 && addr < 0xe000) {
            text[addr & 4095] = (byte) value;
            return value;
        }
        if (addr >= 0xe000 && highDevice) {
            if (!enhanced || addr < 0xe010) machine.mmioWrite(addr & 15, value);
            return value;
        }
        if (enhanced && cgRom && addr >= 0x1000 && addr < 0x2000) return value;
        ram[addr] = (byte) value;
        return value;
    }

    void bank(int port) {
        switch (port) {
            case 0xe0:
                lowRom = false;
                if (enhanced) cgRom = false;
                break;
            case 0xe1:
                if (!locked) highDevice = false;
                break;
            case 0xe2:
                lowRom = true;
                break;
            case 0xe3:
                if (!locked) highDevice = true;
                break;
            case 0xe4:
                locked = false;
                lowRom = highDevice = true;
                cgRom = enhanced && !legacy();
                videoMapped = enhanced && !legacy();
                pcgMapped = false;
                break;
            case 0xe5:
                locked = true;
                break;
            case 0xe6:
                locked = false;
                break;
        }
    }

    void bankRead(int port) {
        if (!enhanced) return;
        cgRom = port == 0xe0;
        if (legacy()) pcgMapped = port == 0xe0;
        else videoMapped = port == 0xe0;
    }

    public byte[] getMemory() {
        return ram;
    }
}
