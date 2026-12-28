/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Optional transfer observation, independent of the debugger UI.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.snes;

/**
 * Optional transfer observation, independent of the debugger UI. Low byte: path, bit 8: write,
 * upper bits: B-bus register when applicable. Counts implementation accesses, not electrical bus
 * cycles.
 */
public final class SNESBoardBus {
    public static final int VRAM = 0,
            CGRAM = 1,
            OAM = 2,
            DMA_A = 3,
            DMA_B = 4,
            HDMA_A = 5,
            HDMA_B = 6,
            SUPERFX = 7,
            SA1 = 8,
            DSP1 = 9,
            SDD1 = 10;
    private volatile java.util.function.IntConsumer[] observers =
            new java.util.function.IntConsumer[0];

    public synchronized void add(java.util.function.IntConsumer observer) {
        for (java.util.function.IntConsumer old : observers) if (old == observer) return;
        java.util.function.IntConsumer[] next =
                java.util.Arrays.copyOf(observers, observers.length + 1);
        next[next.length - 1] = observer;
        observers = next;
    }

    public synchronized void remove(java.util.function.IntConsumer observer) {
        java.util.List<java.util.function.IntConsumer> next =
                new java.util.ArrayList<java.util.function.IntConsumer>(
                        java.util.Arrays.asList(observers));
        next.remove(observer);
        observers = next.toArray(new java.util.function.IntConsumer[next.size()]);
    }

    public void transfer(int path, boolean write, int address) {
        if (!jemu.core.device.BoardTelemetry.ENABLED) return;
        for (java.util.function.IntConsumer observer : observers)
            observer.accept(path | (write ? 256 : 0) | (address << 9));
    }
}
