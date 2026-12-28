/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TC8521 nibble registers on NC100, MC146818 binary/BCD registers on NC200.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nc;

import java.time.*;
import java.util.*;
/** TC8521 nibble registers on NC100, MC146818 binary/BCD registers on NC200. */
final class NCRTC {
    final boolean enhanced;
    final byte[] regs = new byte[128];
    final byte[][] pages = new byte[4][16];
    int address, page;
    long seconds;
    boolean followHost = true;
    long lastTick = System.nanoTime();
    LocalDateTime now = LocalDateTime.now().withNano(0);

    NCRTC(boolean enhanced) {
        this.enhanced = enhanced;
        regs[10] = 0x26;
        regs[11] = 6;
        regs[13] = (byte) 128;
        pages[1][10] = 1;
        int[] init = {6, 7, 1, 1};
        for (int i = 0; i < init.length; i++) pages[3][i] = (byte) init[i];
        sync();
    }

    int enc(int n) {
        return (regs[11] & 4) != 0 ? n : ((n / 10) << 4) | n % 10;
    }

    int dec(int n) {
        return (regs[11] & 4) != 0 ? n : ((n >>> 4) * 10) + (n & 15);
    }

    void sync() {
        int s = now.getSecond(),
                m = now.getMinute(),
                h = now.getHour(),
                d = now.getDayOfMonth(),
                mo = now.getMonthValue(),
                year = Math.floorMod(now.getYear() - 1990, 100);
        int[] a = {
            s % 10,
            s / 10,
            m % 10,
            m / 10,
            h % 10,
            h / 10,
            now.getDayOfWeek().getValue() % 7,
            d % 10,
            d / 10,
            mo % 10,
            mo / 10,
            year % 10,
            year / 10
        };
        for (int i = 0; i < 13; i++) pages[0][i] = (byte) a[i];
        regs[0] = (byte) enc(s);
        regs[2] = (byte) enc(m);
        regs[4] =
                (byte)
                        ((regs[11] & 2) != 0
                                ? enc(h)
                                : (enc(h % 12 == 0 ? 12 : h % 12) | (h >= 12 ? 128 : 0)));
        regs[6] = (byte) enc(now.getDayOfWeek().getValue() % 7 + 1);
        regs[7] = (byte) enc(d);
        regs[8] = (byte) enc(mo);
        regs[9] = (byte) enc(year);
    }

    void refresh() {
        long stamp = System.nanoTime();
        if (followHost) {
            now = LocalDateTime.now().withNano(0);
            lastTick = stamp;
            sync();
            return;
        }
        long elapsed = (stamp - lastTick) / 1000000000L;
        if (elapsed > 0) {
            lastTick += elapsed * 1000000000L;
            if (!enhanced || (regs[11] & 128) == 0) {
                now = now.plusSeconds(elapsed);
                sync();
            }
            regs[12] |= 0x10;
        }
    }

    void setFollowHost(boolean value) {
        if (value == followHost) return;
        refresh();
        followHost = value;
        lastTick = System.nanoTime();
        refresh();
    }

    void second() {
        seconds++;
        if (!enhanced || (regs[11] & 128) == 0) {
            now = now.plusSeconds(1);
            sync();
        }
        regs[12] |= 0x10;
    }

    void updateDate() {
        try {
            if (enhanced)
                now =
                        LocalDateTime.of(
                                1990 + dec(regs[9] & 255),
                                dec(regs[8] & 255),
                                dec(regs[7] & 255),
                                ((regs[11] & 2) != 0
                                        ? dec(regs[4] & 255)
                                        : dec(regs[4] & 127) % 12
                                                + ((regs[4] & 128) != 0 ? 12 : 0)),
                                dec(regs[2] & 255),
                                dec(regs[0] & 255));
            else {
                byte[] p = pages[0];
                now =
                        LocalDateTime.of(
                                1990 + p[11] + p[12] * 10,
                                p[9] + p[10] * 10,
                                p[7] + p[8] * 10,
                                p[4] + p[5] * 10,
                                p[2] + p[3] * 10,
                                p[0] + p[1] * 10);
            }
        } catch (DateTimeException ignored) {
        }
    }

    int read(int port) {
        refresh();
        if (enhanced) {
            if ((port & 1) == 0) return address;
            int n = address & 127;
            if (n == 10) return regs[n] & 127;
            if (n == 13) return 128;
            int result = regs[n] & 255;
            if (n == 12) regs[12] = 0;
            return result;
        }
        int n = port & 15;
        if (n == 13) return 0xf0 | page;
        if (n >= 14) return 0xf0;
        return 0xf0 | (pages[page & 3][n] & 15);
    }

    void write(int port, int value) {
        refresh();
        value &= 255;
        if (enhanced) {
            if ((port & 1) == 0) {
                address = value & 127;
                return;
            }
            int n = address & 127;
            if (n == 12 || n == 13) return;
            if (followHost && (n == 0 || n == 2 || n == 4 || n == 6 || n == 7 || n == 8 || n == 9))
                return;
            if (followHost && n == 11) value &= 127;
            int previous = regs[n] & 255;
            regs[n] = (byte) value;
            if (n <= 9) updateDate();
            if (n == 11) {
                if ((previous & 128) != 0 && (value & 128) == 0) updateDate();
                sync();
            }
            return;
        }
        int n = port & 15;
        if (n == 13) {
            page = value;
            return;
        }
        if (n < 13) {
            if (followHost && (page & 3) == 0) return;
            pages[page & 3][n] = (byte) (value & 15);
            if ((page & 3) == 0) updateDate();
        }
    }
}
