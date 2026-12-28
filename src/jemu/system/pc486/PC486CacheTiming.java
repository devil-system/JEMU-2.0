/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Experimental timing-only cache: data always comes from coherent guest memory.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.util.Arrays;

/**
 * Experimental timing-only cache: data always comes from coherent guest memory. Intel486 DX/DX2:
 * unified 8KiB, four ways, 16-byte lines, write-through. DRAM wait states are a board assumption,
 * not a property of the CPU itself.
 */
final class PC486CacheTiming {
    private final int[] tags = new int[512];
    private final long[] age = new long[512];
    private final long[] writes = new long[4];
    private long serial;
    private int multiplier;
    private int waitStates;
    long hits, misses, busCycles;

    PC486CacheTiming(int multiplier, int waitStates) {
        if (multiplier < 1 || multiplier > 2 || waitStates < 0 || waitStates > 8)
            throw new IllegalArgumentException("486 bus timing");
        this.multiplier = multiplier;
        this.waitStates = waitStates;
        invalidate();
    }

    void invalidate() {
        Arrays.fill(tags, -1);
        Arrays.fill(age, 0);
        Arrays.fill(writes, 0);
        serial = 0;
    }

    int multiplier() {
        return multiplier;
    }

    void setMultiplier(int value) {
        if (value != 1 && value != 2) throw new IllegalArgumentException("DX/DX2 multiplier");
        multiplier = value;
        invalidate();
    }

    private int bus(int clocks) {
        busCycles += clocks;
        return clocks * multiplier;
    }

    int access(int address, boolean write, boolean cached, long now) {
        if (!cached) return bus(2 + waitStates);
        int line = address >>> 4;
        int set = (line & 127) * 4;
        int hit = -1, victim = set;
        for (int w = set; w < set + 4; w++) {
            if (tags[w] == line) {
                hit = w;
                break;
            }
        }
        if (hit >= 0) {
            hits++;
            age[hit] = ++serial;
        } else {
            for (int w = set + 1; w < set + 4; w++) if (age[w] < age[victim]) victim = w;
            misses++;
            // Write-through/no-write-allocate: a store miss does not fill L1.
            if (!write) {
                tags[victim] = line;
                age[victim] = ++serial;
            }
        }
        if (write) {
            int slot = 0;
            long finish = now;
            for (int w = 0; w < 4; w++) {
                if (writes[w] < writes[slot]) slot = w;
                finish = Math.max(finish, writes[w]);
            }
            long stall = Math.max(0, writes[slot] - now);
            writes[slot] = finish + bus(2 + waitStates);
            return (int) Math.min(Integer.MAX_VALUE, stall);
        }
        if (hit >= 0) return 0;
        long pending = now;
        for (long finish : writes) pending = Math.max(pending, finish);
        // Simplified board: initial 2+wait clocks, then 1/1/1 burst clocks.
        return (int) (pending - now) + bus(5 + waitStates);
    }
}
