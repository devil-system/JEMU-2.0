/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      IOMD interrupt/timer/DMA register file and its PCF8583 I2C port.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.riscpc;

import java.util.*;
/** IOMD interrupt/timer/DMA register file and its PCF8583 I2C port. */
final class RiscPCIOMD implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    RiscPCSound sound;
    RiscPCFloppy floppy;
    jemu.system.pc486.RiscPCStorageBridge storage;
    final RiscPCRTC rtc = new RiscPCRTC();
    final int[] regs = new int[128];
    final java.util.concurrent.ConcurrentLinkedQueue<Integer> keys =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    int a = 0x90, b = 0x40, ma, mb, mf, f, flyback, kcontrol, kdata = 0xff;
    int mx,
            my,
            buttons = 0x70,
            soundClock,
            soundCount,
            soundBuffer,
            soundPeriod = 10,
            soundStatus,
            dmaStatus,
            dmaMask;
    int keyboardWait, keyboardTxWait;
    final int[] latch = new int[2], count = new int[2], snap = new int[2];
    final boolean[] running = new boolean[2];

    void reset() {
        Arrays.fill(regs, 0);
        a = 0x90;
        b = 0x40;
        ma =
                mb =
                        mf =
                                f =
                                        flyback =
                                                kcontrol =
                                                        mx =
                                                                my =
                                                                        soundClock =
                                                                                soundCount =
                                                                                        soundBuffer =
                                                                                                soundStatus =
                                                                                                        dmaStatus =
                                                                                                                dmaMask =
                                                                                                                        0;
        kdata = 255;
        buttons = 0x70;
        soundPeriod = 10;
        Arrays.fill(latch, 0);
        Arrays.fill(count, 0);
        Arrays.fill(snap, 0);
        keys.clear();
        keyboardWait = keyboardTxWait = 0;
        rtc.resetBus();
        Arrays.fill(running, false);
    }

    void tick() {
        if (storage != null) storage.tick();
        if (floppy != null) floppy.tick();
        if (flyback > 0) flyback--;
        if (sound != null) sound.tick();
        for (int i = 0; i < 2; i++)
            if (running[i] && --count[i] < 0) {
                count[i] = latch[i] == 0 ? 65536 : latch[i];
                a |= 0x20 << i;
            }
        if (keyboardTxWait > 0 && --keyboardTxWait == 0) b |= 0x40;
        if (keyboardWait > 0) keyboardWait--;
        if (keyboardWait == 0 && !keys.isEmpty()) b |= 0x80;
    }

    void vsync() {
        a |= 8;
        flyback = 2000;
    }

    int interrupts() {
        return (((a & ma) | (b & mb) | (dmaStatus & dmaMask)) != 0 ? 1 : 0)
                | ((f & mf) != 0 ? 2 : 0);
    }

    int read(int address) {
        boardRegisters.transfer(1);
        int r = address & 0x1fc;
        if (r >= 0x40 && r < 0x60) {
            int i = (r - 0x40) >> 4;
            return (snap[i] >>> ((r & 4) != 0 ? 8 : 0)) & 255;
        }
        switch (r) {
            case 0:
                return (regs[0] & 0x7c) | 4 | rtc.lines() | (flyback > 0 ? 128 : 0);
            case 4:
                b &= ~128;
                if (!keys.isEmpty()) kdata = keys.remove();
                keyboardWait = 2000;
                if (Boolean.getBoolean("jemu.riscpc.traceKeyboard"))
                    System.out.printf("KBD RX %02x%n", kdata);
                return kdata;
            case 8:
                return 0x80
                        | ((b & 128) == 0 ? 0 : 0x20)
                        | (!keys.isEmpty() && (Integer.bitCount(keys.peek()) & 1) == 0 ? 4 : 0)
                        | kcontrol;
            case 0x10:
                return a | 128;
            case 0x14:
                return (a | 128) & ma;
            case 0x18:
                return ma;
            case 0x20:
                return b;
            case 0x24:
                return b & mb;
            case 0x28:
                return mb;
            case 0x30:
                return f;
            case 0x34:
                return f & mf;
            case 0x38:
                return mf;
                // The ARM710 Risc PC has no IRQC/D sources. In particular, clear-register
                // writes are acknowledgements, never pending interrupt bits to read back.
            case 0x60:
            case 0x64:
            case 0x70:
            case 0x74:
                return 0;
            case 0x68:
            case 0x78:
                return regs[r >> 2] & 255;
            case 0x94:
                return 0xe7;
            case 0x98:
                return 0xd4;
            case 0x9c:
                return 0;
            case 0xa0:
                return mx & 65535;
            case 0xa4:
                return my & 65535;
            case 0x194:
                return soundStatus;
            case 0x1f0:
                return dmaStatus;
            case 0x1f4:
                return dmaStatus & dmaMask;
            case 0x1f8:
                return dmaMask;
            case 0x1e0:
                return regs[0x1e0 >> 2] | 0x50;
            default:
                return regs[r >> 2];
        }
    }

    void write(int address, int value) {
        boardRegisters.transfer(-1);
        int r = address & 0x1fc;
        regs[r >> 2] = value;
        if (r >= 0x40 && r < 0x60) {
            int i = (r - 0x40) >> 4;
            switch (r & 12) {
                case 0:
                    latch[i] = (latch[i] & 0xff00) | (value & 255);
                    break;
                case 4:
                    latch[i] = (latch[i] & 255) | ((value & 255) << 8);
                    break;
                case 8:
                    count[i] = latch[i] == 0 ? 65536 : latch[i];
                    running[i] = true;
                    break;
                case 12:
                    snap[i] = count[i];
                    break;
            }
            return;
        }
        if (r >= 0x180 && r <= 0x18c) {
            soundStatus &= 1;
            dmaStatus &= ~16;
        }
        if (r == 0x190 && (value & 128) != 0) {
            soundStatus = 6;
            dmaStatus |= 16;
            soundClock = soundCount = soundBuffer = 0;
        }
        if (r == 0x1f8) dmaMask = value;
        switch (r) {
            case 0:
                rtc.write(value);
                break;
            case 4:
                if (Boolean.getBoolean("jemu.riscpc.traceKeyboard"))
                    System.out.printf("KBD TX %02x%n", value);
                keys.add(0xfa);
                if ((value & 255) == 255) keys.add(0xaa);
                b &= ~0xc0;
                keyboardWait = 2000;
                keyboardTxWait = 2000;
                break;
            case 8:
                if ((value & 8) != 0 && kcontrol == 0) b |= 64;
                kcontrol = value & 8;
                break;
            case 0x14:
                a &= ~value;
                a |= 128;
                break;
            case 0x18:
                ma = value;
                break;
            case 0x28:
                mb = value;
                break;
            case 0x38:
                mf = value;
                break;
            case 0xa0:
                mx = value;
                break;
            case 0xa4:
                my = value;
                break;
        }
    }
}
