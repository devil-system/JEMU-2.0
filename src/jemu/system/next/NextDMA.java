/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements direct-memory-access transfers for ZX Spectrum Next.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.next;

import java.util.ArrayDeque;

/** zxnDMA / Z80 DMA command stream and memory or I/O transfers. */
final class NextDMA
        implements jemu.core.device.RegisterBusActivity.Source,
                jemu.core.device.VideoBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();
    private final transient jemu.core.device.VideoBusActivity boardMemory =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return boardMemory;
    }

    private int readMemory(int address) {
        int value = next.nextMemory.readByte(address);
        boardMemory.transfer(1);
        return value;
    }

    private void writeMemory(int address, int value) {
        next.nextMemory.writeByte(address, value);
        boardMemory.transfer(-1);
    }

    private final SpectrumNext next;
    private final ArrayDeque<Integer> pending = new ArrayDeque<Integer>();
    private int a, b, len, curA, curB, configA, configB, readMask, readCursor;
    private boolean direction, busy, z80Mode, burst, autoRestart;
    private int prescaler, remaining, waitClocks, byteCounter, status;

    NextDMA(SpectrumNext next) {
        this.next = next;
    }

    void reset() {
        pending.clear();
        a = b = len = curA = curB = readMask = readCursor = 0;
        configA = configB = 0x10;
        busy = burst = autoRestart = z80Mode = false;
        readMask = 127;
        status = 0x3a;
        byteCounter = prescaler = remaining = waitClocks = 0;
        direction = true;
    }

    private void follow(int mask, int bit, int operation) {
        if ((mask & bit) != 0) pending.add(operation);
    }

    void write(int port, int value) {
        boardRegisters.transfer(-1);
        z80Mode = (port & 255) == 0x0b;
        value &= 255;
        if (!pending.isEmpty()) {
            switch (pending.remove()) {
                case 0:
                    a = (a & 0xff00) | value;
                    break;
                case 1:
                    a = (a & 255) | (value << 8);
                    break;
                case 2:
                    len = (len & 0xff00) | value;
                    break;
                case 3:
                    len = (len & 255) | (value << 8);
                    break;
                case 4:
                    b = (b & 0xff00) | value;
                    break;
                case 5:
                    b = (b & 255) | (value << 8);
                    break;
                case 7:
                    if ((value & 32) != 0) pending.add(8);
                    break;
                case 8:
                    prescaler = value;
                    break;
                case 9:
                    readMask = value & 127;
                    readCursor = 0;
                    break;
            }
            return;
        }
        if ((value & 128) == 0) {
            if ((value & 3) != 0) {
                direction = (value & 4) != 0;
                follow(value, 8, 0);
                follow(value, 16, 1);
                follow(value, 32, 2);
                follow(value, 64, 3);
            } else if ((value & 7) == 4) {
                configA = value;
                follow(value, 64, 6);
            } else {
                configB = value;
                follow(value, 64, 7);
            }
            return;
        }
        switch (value & 3) {
            case 0:
                follow(value, 8, 10);
                follow(value, 16, 10);
                if ((value & 64) != 0) transfer();
                break;
            case 1:
                burst = (value & 0x60) == 0x40;
                follow(value, 4, 4);
                follow(value, 8, 5);
                break;
            case 2:
                autoRestart = (value & 32) != 0;
                break;
            case 3:
                switch (value) {
                    case 0xc3:
                        reset();
                        break;
                    case 0x83:
                        busy = false;
                        break;
                    case 0xcf:
                        curA = a;
                        curB = b;
                        remaining = 0;
                        byteCounter = z80Mode ? 65535 : 0;
                        status = 0x3a;
                        break;
                    case 0xd3:
                        byteCounter = z80Mode ? 65535 : 0;
                        status = 0x3a;
                        break;
                    case 0xc7:
                    case 0xcb:
                        prescaler = 0;
                        break;
                    case 0xbf:
                        readMask = 1;
                        readCursor = 0;
                        break;
                    case 0x8b:
                        status = 0x3a;
                        break;
                    case 0x87:
                        transfer();
                        break;
                    case 0xbb:
                        pending.add(9);
                        break;
                    case 0xa7:
                        readCursor = 0;
                        break;
                }
                break;
        }
    }

    int read() {
        boardRegisters.transfer(1);
        if (readMask == 0) return status;
        int[] values = {
            status,
            byteCounter & 255,
            byteCounter >>> 8,
            curA & 255,
            curA >>> 8,
            curB & 255,
            curB >>> 8
        };
        for (int i = 0; i < 7; i++) {
            int at = readCursor++ % 7;
            if ((readMask & (1 << at)) != 0) return values[at];
        }
        return 255;
    }

    void clock() {
        if (!busy || prescaler == 0 || z80Mode) return;
        if (!burst) next.dmaDebt += next.cpuSpeedMultiplier();
        if (--waitClocks > 0) return;
        int src = direction ? curA : curB,
                dst = direction ? curB : curA,
                sc = direction ? configA : configB,
                dc = direction ? configB : configA;
        int value = (sc & 8) != 0 ? next.readPort(src) : readMemory(src);
        if ((dc & 8) != 0) next.writePort(dst, value);
        else writeMemory(dst, value);
        curA = (curA + delta(configA)) & 65535;
        curB = (curB + delta(configB)) & 65535;
        byteCounter = (byteCounter + 1) & 65535;
        status |= 1;
        if (burst) next.dmaDebt += 6 * next.cpuSpeedMultiplier();
        waitClocks = prescaler * 4;
        if (--remaining == 0) {
            status &= ~32;
            if (autoRestart) {
                curA = a;
                curB = b;
                byteCounter = 0;
                remaining = Math.max(1, len);
            } else busy = false;
        }
    }

    private static int delta(int cfg) {
        return (cfg & 32) != 0 ? 0 : (cfg & 16) != 0 ? 1 : -1;
    }

    private void transfer() {
        if (busy) return;
        busy = true;
        if (!z80Mode && prescaler > 0) {
            remaining = Math.max(1, len);
            waitClocks = 0;
            if (!burst) next.dmaDebt += next.cpuSpeedMultiplier();
            return;
        }
        if (Boolean.getBoolean("next.regtrace"))
            System.out.printf(
                    "DMA %04x %04x len=%d cfg=%02x/%02x%n", curA, curB, len, configA, configB);
        int count = Math.max(1, len + (z80Mode ? 1 : 0));
        for (int i = 0; i < count; i++) {
            int src = direction ? curA : curB,
                    dst = direction ? curB : curA,
                    sc = direction ? configA : configB,
                    dc = direction ? configB : configA;
            int v = (sc & 8) != 0 ? next.readPort(src) : readMemory(src);
            if ((dc & 8) != 0) next.writePort(dst, v);
            else writeMemory(dst, v);
            curA = (curA + delta(configA)) & 65535;
            curB = (curB + delta(configB)) & 65535;
        }
        byteCounter = (byteCounter + count) & 65535;
        status = (status | 1) & ~32;
        next.dmaDebt += count * 6;
        busy = false;
    }
}
