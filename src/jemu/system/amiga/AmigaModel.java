/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Common model facts; hardware implementations must consult profiles, not names.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.util.Locale;

/** Common model facts; hardware implementations must consult profiles, not names. */
public enum AmigaModel {
    A500(false, false, 7_093_790),
    A600(false, true, 7_093_790),
    A1200(true, true, 14_187_580),
    A1200_040(true, true, 14_187_580),
    A1200_030(true, true, 14_187_580);

    private final boolean aga;
    private final boolean ide;
    private final int cpuClock;

    AmigaModel(boolean aga, boolean ide, int cpuClock) {
        this.aga = aga;
        this.ide = ide;
        this.cpuClock = cpuClock;
    }

    public boolean hasAga() {
        return aga;
    }

    public boolean hasIde() {
        return ide;
    }

    public int getCpuClock() {
        return cpuClock;
    }

    public int getCpuModel() {
        return this == A1200_040 ? 68040 : this == A1200_030 ? 68030 : aga ? 68020 : 68000;
    }

    public static AmigaModel fromMachineName(String machineName) {
        String name = machineName == null ? "" : machineName.toLowerCase(Locale.ROOT);
        if (name.contains("1200") && name.contains("040")) return A1200_040;
        if (name.contains("1200")) return A1200;
        if (name.contains("600")) return A600;
        return A500;
    }
}
