/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Optional drive telemetry.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.storage.floppy;

import java.util.function.IntConsumer;
import jemu.core.device.BoardTelemetry;

/**
 * Optional drive telemetry. Low byte: 1 host IEC edges, 2 drive IEC edges, 3 GCR cells read
 * (including sync cells), 4 GCR bytes written. Upper bits: count. IEC counts output-state
 * transitions, not decoded bytes or combined bus edges.
 */
public final class DriveBoardActivity {
    private volatile IntConsumer[] observers = new IntConsumer[0];
    private volatile boolean baseline;
    private int previousHost, previousDrive;

    public synchronized void add(IntConsumer observer) {
        for (IntConsumer old : observers) if (old == observer) return;
        IntConsumer[] next = java.util.Arrays.copyOf(observers, observers.length + 1);
        next[next.length - 1] = observer;
        baseline = false;
        observers = next;
    }

    public synchronized void remove(IntConsumer observer) {
        java.util.List<IntConsumer> next =
                new java.util.ArrayList<IntConsumer>(java.util.Arrays.asList(observers));
        next.remove(observer);
        observers = next.toArray(new IntConsumer[next.size()]);
    }

    public void iec(int host, int drive) {
        if (!BoardTelemetry.ENABLED) return;
        IntConsumer[] current = observers;
        if (current.length == 0) return;
        host &= 0x38;
        drive &= 0xc0;
        if (baseline) {
            int h = Integer.bitCount(host ^ previousHost),
                    d = Integer.bitCount(drive ^ previousDrive);
            for (IntConsumer observer : current) {
                if (h != 0) observer.accept((h << 8) | 1);
                if (d != 0) observer.accept((d << 8) | 2);
            }
        }
        previousHost = host;
        previousDrive = drive;
        baseline = true;
    }

    public void gcr(boolean write) {
        if (!BoardTelemetry.ENABLED) return;
        for (IntConsumer observer : observers) observer.accept(256 | (write ? 4 : 3));
    }
}
