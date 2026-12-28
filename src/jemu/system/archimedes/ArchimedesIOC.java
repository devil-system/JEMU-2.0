/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      IOC interrupt masks, 2 MHz timers and initial keyboard reset exchange.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.archimedes;

import java.util.Arrays;

/** IOC interrupt masks, 2 MHz timers and initial keyboard reset exchange. */
public final class ArchimedesIOC implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    private int a, b, f, ma, mb, mf, control, keyboard = 255, keyboardDelay, divide, flybackTicks;
    final ArchimedesKeyboard keys = new ArchimedesKeyboard();
    final ArchimedesRTC rtc = new ArchimedesRTC();
    private final int[] latch = new int[4], count = new int[4], snapshot = new int[4];
    private final boolean[] running = new boolean[4];

    public void reset() {
        a = 16;
        b = 64;
        f = ma = mb = mf = control = divide = keyboardDelay = flybackTicks = 0;
        keyboard = 255;
        keys.reset();
        rtc.resetBus();
        Arrays.fill(latch, 0);
        Arrays.fill(count, 0);
        Arrays.fill(snapshot, 0);
        Arrays.fill(running, false);
    }

    public int interrupts() {
        return ((((a | 128) & ma) | (b & mb)) != 0 ? 1 : 0) | ((f & mf) != 0 ? 2 : 0);
    }

    void hardDiskSignal(boolean value) {
        if (value) b |= 8;
        else b &= ~8;
    }

    void soundBuffer(boolean value) {
        if (value) b |= 2;
        else b &= ~2;
    }

    void diskChanged(boolean value) {
        if (value) b |= 16;
        else b &= ~16;
    }

    void floppySignal(int mask, boolean level) {
        if (level) f |= mask;
        else f &= ~mask;
    }

    public void vsync() {
        a |= 8;
        flybackTicks = 4000;
    }

    public void tick() {
        if (++divide < 4) return;
        divide = 0;
        if (flybackTicks > 0) flybackTicks--;
        if (keyboardDelay > 0 && --keyboardDelay == 0) b |= 0x40;
        if ((b & 128) == 0 && keyboardDelay == 0) {
            int next = keys.next();
            if (next >= 0) {
                keyboard = next;
                b |= 128;
            }
        }
        for (int i = 0; i < 4; i++)
            if (running[i] && --count[i] < 0) {
                count[i] = latch[i] == 0 ? 65536 : latch[i];
                if (i < 2) a |= 32 << i;
            }
    }

    public int read(int address) {
        boardRegisters.transfer(1);
        int reg = address & 0x7c;
        if (reg >= 0x40) {
            int n = (reg - 0x40) >>> 4;
            return (snapshot[n] >>> ((reg & 4) != 0 ? 8 : 0)) & 255;
        }
        switch (reg) {
            case 0:
                return (control & 0x78) | (flybackTicks > 0 ? 128 : 0) | 4 | rtc.lines();
            case 4:
                b &= ~128;
                return keyboard;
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
            default:
                return 255;
        }
    }

    public void write(int address, int value) {
        boardRegisters.transfer(-1);
        value &= 255;
        int reg = address & 0x7c;
        if (reg >= 0x40) {
            int n = (reg - 0x40) >>> 4;
            switch (reg & 12) {
                case 0:
                    latch[n] = (latch[n] & 0xff00) | value;
                    break;
                case 4:
                    latch[n] = (latch[n] & 255) | (value << 8);
                    break;
                case 8:
                    count[n] = latch[n] == 0 ? 65536 : latch[n];
                    running[n] = true;
                    break;
                case 12:
                    snapshot[n] = count[n];
                    break;
            }
            return;
        }
        switch (reg) {
            case 0:
                control = value;
                rtc.write(value);
                break;
            case 4:
                b &= ~64;
                keys.command(value);
                keyboardDelay = 2000;
                break;
            case 0x14:
                a &= ~value;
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
        }
    }
}
