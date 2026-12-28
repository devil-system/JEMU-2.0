/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      GBA Timer controller (TM0â€“TM3).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gba;

import jemu.core.device.Device;

/** GBA Timer controller (TM0â€“TM3). Prescalers: 0?1, 1?64, 2?256, 3?1024 CPU cycles. */
public class GBATimer extends Device {

    private static final int[] PRESCALERS = {1, 64, 256, 1024};

    private int[] reload = new int[4];
    private int[] counter = new int[4];
    private int[] control = new int[4];
    private boolean[] enabled = new boolean[4];
    private boolean[] countUp = new boolean[4];
    private boolean[] irqEnabled = new boolean[4];
    private int[] prescaler = new int[4];
    private int[] tickCount = new int[4];

    private GBAMemory memory;

    public GBATimer(GBAMemory memory) {
        super("GBA Timer");
        this.memory = memory;
    }

    public void setMemory(GBAMemory m) {
        this.memory = m;
    }

    @Override
    public void reset() {
        for (int i = 0; i < 4; i++) {
            reload[i] = 0;
            counter[i] = 0;
            control[i] = 0;
            enabled[i] = false;
            countUp[i] = false;
            irqEnabled[i] = false;
            prescaler[i] = 0;
            tickCount[i] = 0;
        }
    }

    // Called on timer control write
    public void onStart(int idx, int reloadVal) {
        reload[idx] = reloadVal & 0xFFFF;
        counter[idx] = reload[idx];
        tickCount[idx] = 0;
        enabled[idx] = true;
        updateControl(idx);
    }

    public void onStop(int idx) {
        enabled[idx] = false;
        updateControl(idx);
    }

    public void onControlChange(int idx) {
        updateControl(idx);
    }

    public void onReloadWrite(int idx, int reloadVal) {
        reload[idx] = reloadVal & 0xFFFF;
        if (!enabled[idx]) {
            counter[idx] = reload[idx];
        }
    }

    private void updateControl(int idx) {
        int ctl = memory.getIO().tmcntH[idx];
        countUp[idx] = (idx > 0) && (ctl & 0x04) != 0;
        irqEnabled[idx] = (ctl & 0x40) != 0;
        prescaler[idx] = ctl & 3;
    }

    // Called once per CPU cycle
    public void tick() {
        tick(1);
    }

    public void tick(int cycles) {
        for (int i = 0; i < 4; i++) {
            if (!enabled[i] || countUp[i]) continue;

            int threshold = PRESCALERS[prescaler[i]];
            tickCount[i] += cycles;
            int increments = tickCount[i] / threshold;
            tickCount[i] -= increments * threshold;
            while (increments > 0) {
                int untilOverflow = 0x10000 - counter[i];
                if (increments >= untilOverflow) {
                    increments -= untilOverflow;
                    overflow(i);
                } else {
                    counter[i] += increments;
                    increments = 0;
                }
            }
        }
    }

    private void overflow(int idx) {
        counter[idx] = reload[idx];

        // IRQ
        if (irqEnabled[idx]) {
            memory.requestInterrupt(GBAMemory.INT_TIMER0 << idx);
        }

        // APU FIFO
        if (memory.apu != null && (idx == 0 || idx == 1)) {
            memory.apu.onTimerOverflow(idx, memory);
        }

        // Cascade to next timer
        int next = idx + 1;
        if (next < 4 && enabled[next] && countUp[next]) {
            counter[next]++;
            if (counter[next] >= 0x10000) {
                overflow(next);
            }
        }
    }

    public int readCounter(int idx) {
        return counter[idx] & 0xFFFF;
    }
}
