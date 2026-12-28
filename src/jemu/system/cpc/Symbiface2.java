/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      JAMSI-compatible SYMBiFACE II mouse burst protocol and local-time RTC.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import java.util.Arrays;
import java.util.Calendar;
import java.util.function.LongSupplier;

/** JAMSI-compatible SYMBiFACE II mouse burst protocol and local-time RTC. */
public final class Symbiface2 {
    private boolean mouseEnabled = false, rtcEnabled = false;
    private int dx, dy, dz, buttons, state, sx, sy, sz, sbuttons;
    private boolean changed, sChanged;
    private double sensitivity = 1;
    private final int[] registers = new int[64];
    private int selected;
    private long guestEpoch, hostAnchor;
    private final LongSupplier clock;

    public Symbiface2() {
        this(System::currentTimeMillis);
    }

    Symbiface2(LongSupplier clock) {
        this.clock = clock;
        reset();
    }

    public synchronized boolean isMouseEnabled() {
        return mouseEnabled;
    }

    public synchronized boolean isRtcEnabled() {
        return rtcEnabled;
    }

    public synchronized void setMouseEnabled(boolean enabled) {
        mouseEnabled = enabled;
        resetMouse();
    }

    public synchronized void setRtcEnabled(boolean enabled) {
        rtcEnabled = enabled;
        resetRtc();
    }

    public synchronized void setSensitivity(double value) {
        sensitivity = Math.max(.25, Math.min(4, value));
    }

    public synchronized void move(double x, double y) {
        if (mouseEnabled) {
            dx += (int) Math.floor(x * sensitivity + .5);
            dy += (int) Math.floor(y * sensitivity + .5);
        }
    }

    public synchronized void scroll(int delta) {
        if (mouseEnabled) dz += delta;
    }

    public synchronized void button(int index, boolean pressed) {
        if (!mouseEnabled || index < 0 || index > 2) return;
        int next = pressed ? buttons | (1 << index) : buttons & ~(1 << index);
        if (next != buttons) {
            buttons = next;
            changed = true;
        }
    }

    public synchronized void releaseButtons() {
        for (int i = 0; i < 3; i++) button(i, false);
    }

    private void resetMouse() {
        dx = dy = dz = buttons = state = 0;
        changed = false;
    }

    private void resetRtc() {
        Arrays.fill(registers, 255);
        registers[10] = 32;
        registers[11] = 7;
        registers[12] = 0;
        registers[13] = 128;
        selected = 0;
        guestEpoch = hostAnchor = clock.getAsLong();
        sync();
    }

    public synchronized void reset() {
        resetMouse();
        resetRtc();
    }

    private int clamp(int n, int lo, int hi) {
        return Math.max(lo, Math.min(hi, n));
    }

    private int mouseRead() {
        if (state == 0) {
            sx = clamp(dx, -32, 31);
            sy = clamp(dy, -31, 32);
            sz = clamp(dz, -16, 15);
            sbuttons = buttons;
            sChanged = changed;
            dx -= sx;
            dy -= sy;
            dz -= sz;
            changed = false;
            state = 1;
        }
        while (true) {
            switch (state) {
                case 1:
                    state = 2;
                    if (sx != 0) return 64 | (clamp(sx, -32, 31) & 63);
                    break;
                case 2:
                    state = 3;
                    if (sy != 0) return 128 | (clamp(-sy, -32, 31) & 63);
                    break;
                case 3:
                    state = 4;
                    if (sChanged) return 192 | sbuttons;
                    break;
                case 4:
                    state = 0;
                    if (sz != 0) return 224 | (clamp(sz, -16, 15) & 31);
                    break;
                default:
                    state = 0;
                    return 0;
            }
            if (state == 0) return 0;
        }
    }

    private boolean binary() {
        return (registers[11] & 4) != 0;
    }

    private int encode(int value) {
        return binary() ? value & 255 : ((value / 10) % 10 << 4) | (value % 10);
    }

    private int decode(int value, boolean binary) {
        return binary ? value & 255 : (value >>> 4 & 15) * 10 + (value & 15);
    }

    private Calendar now() {
        Calendar date = Calendar.getInstance();
        date.setTimeInMillis(guestEpoch + clock.getAsLong() - hostAnchor);
        return date;
    }

    private void sync() {
        Calendar d = now();
        registers[0] = encode(d.get(Calendar.SECOND));
        registers[2] = encode(d.get(Calendar.MINUTE));
        registers[4] = encode(d.get(Calendar.HOUR_OF_DAY));
        registers[6] = encode(d.get(Calendar.DAY_OF_WEEK));
        registers[7] = encode(d.get(Calendar.DAY_OF_MONTH));
        registers[8] = encode(d.get(Calendar.MONTH) + 1);
        registers[9] = encode(d.get(Calendar.YEAR) % 100);
        registers[50] = encode(d.get(Calendar.YEAR) / 100);
    }

    public synchronized boolean handlesRead(int port) {
        return port == 0xfd10 && (mouseEnabled || rtcEnabled)
                || rtcEnabled && (port == 0xfd14 || port == 0xfd15);
    }

    public synchronized boolean handlesWrite(int port) {
        return rtcEnabled && (port == 0xfd14 || port == 0xfd15);
    }

    public synchronized int readPort(int port) {
        if (port == 0xfd10) return mouseEnabled ? mouseRead() : rtcEnabled ? 0 : 255;
        if (!rtcEnabled || port != 0xfd14) return 255;
        sync();
        return registers[selected & 63];
    }

    public synchronized void writePort(int port, int value) {
        if (!handlesWrite(port)) return;
        value &= 255;
        if (port == 0xfd15) {
            selected = value & 63;
            return;
        }
        int index = selected;
        boolean oldBinary = binary();
        registers[index] = value;
        if (index == 11) sync();
        else if (index < 10 || index == 50) {
            Calendar d = now();
            int v = decode(value, oldBinary);
            switch (index) {
                case 0:
                    d.set(Calendar.SECOND, clamp(v, 0, 59));
                    break;
                case 2:
                    d.set(Calendar.MINUTE, clamp(v, 0, 59));
                    break;
                case 4:
                    d.set(Calendar.HOUR_OF_DAY, clamp(v, 0, 23));
                    break;
                case 7:
                    d.set(Calendar.DAY_OF_MONTH, clamp(v, 1, 31));
                    break;
                case 8:
                    d.set(Calendar.MONTH, clamp(v, 1, 12) - 1);
                    break;
                case 9:
                    d.set(Calendar.YEAR, d.get(Calendar.YEAR) / 100 * 100 + clamp(v, 0, 99));
                    break;
                case 50:
                    d.set(Calendar.YEAR, clamp(v, 0, 99) * 100 + d.get(Calendar.YEAR) % 100);
                    break;
                default:
                    break;
            }
            guestEpoch = d.getTimeInMillis();
            hostAnchor = clock.getAsLong();
            sync();
        }
        selected = 0;
    }
}
