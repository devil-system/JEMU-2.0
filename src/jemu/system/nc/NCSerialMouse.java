/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coalesces host motion before serial encoding, keeping button transitions
 *               ordered.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nc;

import java.util.ArrayDeque;

/** Coalesces host motion before serial encoding, keeping button transitions ordered. */
final class NCSerialMouse {
    private final ArrayDeque<int[]> reports = new ArrayDeque<int[]>();
    private final int[] packet = new int[3];
    private int packetIndex = 3, buttons;
    volatile boolean pending;

    synchronized void offer(int dx, int dy, int nextButtons) {
        nextButtons &= 3;
        if (dx == 0 && dy == 0 && nextButtons == buttons) return;
        int[] tail = reports.peekLast();
        if (tail != null && tail[2] == nextButtons) {
            tail[0] += dx;
            tail[1] += dy;
        } else {
            reports.addLast(new int[] {dx, dy, nextButtons});
        }
        buttons = nextButtons;
        pending = true;
    }

    synchronized Integer poll() {
        if (packetIndex == 3) {
            int[] report = reports.peekFirst();
            if (report == null) {
                pending = false;
                return null;
            }
            int dx = Math.max(-128, Math.min(127, report[0]));
            int dy = Math.max(-128, Math.min(127, report[1]));
            packet[0] =
                    0x40
                            | ((report[2] & 1) != 0 ? 32 : 0)
                            | ((report[2] & 2) != 0 ? 16 : 0)
                            | ((dx >>> 6) & 3)
                            | ((dy >>> 4) & 12);
            packet[1] = dx & 63;
            packet[2] = dy & 63;
            report[0] -= dx;
            report[1] -= dy;
            if (report[0] == 0 && report[1] == 0) reports.removeFirst();
            packetIndex = 0;
        }
        int result = packet[packetIndex++];
        pending = packetIndex < 3 || !reports.isEmpty();
        return result;
    }

    synchronized void clear() {
        reports.clear();
        packetIndex = 3;
        buttons = 0;
        pending = false;
    }
}
