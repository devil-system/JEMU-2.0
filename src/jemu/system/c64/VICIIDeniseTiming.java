/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      PAL VIC-II cycle metadata derived from Denise's libc64/vicII/cycleTable.cpp.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c64;

/**
 * PAL VIC-II cycle metadata derived from Denise's libc64/vicII/cycleTable.cpp.
 *
 * <p>The Java renderer still owns pixel production, but bus arbitration should be driven from a
 * single hardware-style table instead of scattered fetcher side effects. Cycle numbers are Java's
 * 0..62 internal cycles.
 */
final class VICIIDeniseTiming {

    static final int CYCLES_PER_LINE = 63;

    private static final int BG_BA = 1 << 8;

    private static final int TASK_SHIFT = 23;
    private static final int TASK_MASK = 7 << TASK_SHIFT;
    static final int TASK_NONE = 0;
    static final int TASK_UPDATE_VC = 1 << TASK_SHIFT;
    static final int TASK_SPR_MC_BASE = 2 << TASK_SHIFT;
    static final int TASK_BORDER_LEFT_1 = 3 << TASK_SHIFT;
    static final int TASK_BORDER_LEFT_2 = 4 << TASK_SHIFT;
    static final int TASK_BORDER_RIGHT_1 = 5 << TASK_SHIFT;
    static final int TASK_BORDER_RIGHT_2 = 6 << TASK_SHIFT;
    static final int TASK_UPDATE_RC = 7 << TASK_SHIFT;

    private final int[] flags = new int[CYCLES_PER_LINE];

    VICIIDeniseTiming() {
        generatePal();
    }

    boolean isBadlineBaCycle(int cycle) {
        return (flags[cycleIndex(cycle)] & BG_BA) != 0;
    }

    int getSpriteBaMask(int cycle) {
        return flags[cycleIndex(cycle)] & 0xff;
    }

    int getTask(int cycle) {
        return flags[cycleIndex(cycle)] & TASK_MASK;
    }

    private static int cycleIndex(int cycle) {
        int c = cycle % CYCLES_PER_LINE;
        return c < 0 ? c + CYCLES_PER_LINE : c;
    }

    private static int sprBa1(int x) {
        return 1 << x;
    }

    private static int sprBa2(int x, int y) {
        return (1 << x) | (1 << y);
    }

    private static int sprBa3(int x, int y, int z) {
        return (1 << x) | (1 << y) | (1 << z);
    }

    private static int sprFirstCycle(int p) {
        return (0x8 | p) << 9;
    }

    private static int sprSecondCycle(int p) {
        return (0x10 | p) << 9;
    }

    private static int refresh() {
        return 0x20 << 9;
    }

    private static int fetchC() {
        return 0x40 << 9;
    }

    private static int fetchG() {
        return 0x80 << 9;
    }

    private static int spriteDma() {
        return 0x100 << 9;
    }

    private static int spriteExp() {
        return 0x200 << 9;
    }

    private static int spriteDisp() {
        return 0x400 << 9;
    }

    private static int visible() {
        return 0x800 << 9;
    }

    private void generatePal() {
        for (int deniseCycle = 1; deniseCycle <= CYCLES_PER_LINE; deniseCycle++) {
            int f;
            switch (deniseCycle) {
                case 1:
                    f = sprFirstCycle(3) | sprBa2(3, 4);
                    break;
                case 2:
                    f = sprSecondCycle(3) | sprBa3(3, 4, 5);
                    break;
                case 3:
                    f = sprFirstCycle(4) | sprBa2(4, 5);
                    break;
                case 4:
                    f = sprSecondCycle(4) | sprBa3(4, 5, 6);
                    break;
                case 5:
                    f = sprFirstCycle(5) | sprBa2(5, 6);
                    break;
                case 6:
                    f = sprSecondCycle(5) | sprBa3(5, 6, 7);
                    break;
                case 7:
                    f = sprFirstCycle(6) | sprBa2(6, 7);
                    break;
                case 8:
                    f = sprSecondCycle(6) | sprBa2(6, 7);
                    break;
                case 9:
                    f = sprFirstCycle(7) | sprBa1(7);
                    break;
                case 10:
                    f = sprSecondCycle(7) | sprBa1(7);
                    break;
                case 11:
                    f = refresh();
                    break;
                case 12:
                case 13:
                    f = refresh() | BG_BA;
                    break;
                case 14:
                    f = refresh() | BG_BA | TASK_UPDATE_VC;
                    break;
                case 15:
                    f = refresh() | fetchC() | BG_BA;
                    break;
                case 16:
                    f = fetchG() | fetchC() | BG_BA | TASK_SPR_MC_BASE | visible();
                    break;
                case 17:
                    f = fetchG() | fetchC() | BG_BA | TASK_BORDER_LEFT_1 | visible();
                    break;
                case 18:
                    f = fetchG() | fetchC() | BG_BA | TASK_BORDER_LEFT_2 | visible();
                    break;
                case 19:
                case 20:
                case 21:
                case 22:
                case 23:
                case 24:
                case 25:
                case 26:
                case 27:
                case 28:
                case 29:
                case 30:
                case 31:
                case 32:
                case 33:
                case 34:
                case 35:
                case 36:
                case 37:
                case 38:
                case 39:
                case 40:
                case 41:
                case 42:
                case 43:
                case 44:
                case 45:
                case 46:
                case 47:
                case 48:
                case 49:
                case 50:
                case 51:
                case 52:
                case 53:
                case 54:
                    f = fetchG() | fetchC() | BG_BA | visible();
                    break;
                case 55:
                    f = fetchG() | visible() | spriteDma() | sprBa1(0);
                    break;
                case 56:
                    f = spriteDma() | TASK_BORDER_RIGHT_1 | spriteExp() | sprBa1(0);
                    break;
                case 57:
                    f = TASK_BORDER_RIGHT_2 | sprBa2(0, 1);
                    break;
                case 58:
                    f = TASK_UPDATE_RC | sprFirstCycle(0) | sprBa2(0, 1) | spriteDisp();
                    break;
                case 59:
                    f = sprSecondCycle(0) | sprBa3(0, 1, 2);
                    break;
                case 60:
                    f = sprFirstCycle(1) | sprBa2(1, 2);
                    break;
                case 61:
                    f = sprSecondCycle(1) | sprBa3(1, 2, 3);
                    break;
                case 62:
                    f = sprFirstCycle(2) | sprBa2(2, 3);
                    break;
                case 63:
                    f = sprSecondCycle(2) | sprBa3(2, 3, 4);
                    break;
                default:
                    f = 0;
                    break;
            }
            flags[deniseCycle - 1] = f;
        }
    }
}
