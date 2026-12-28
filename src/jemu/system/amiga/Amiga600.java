/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      ECS Amiga 600 model adapter.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

/**
 * ECS Amiga 600 model adapter.
 *
 * <p>The A600 is electrically a 68000-class, 7.09 MHz machine. It must never select the 14 MHz
 * 68020 bridge merely because it shares a later ROM family with the A1200. Until the A500 CPU
 * bridge is moved into this package, this narrow adapter deliberately reuses the tested A500
 * implementation. It is public from the canonical package so the UI and saved configuration no
 * longer refer to an A1200 for an A600 selection.
 */
public final class Amiga600 extends Amiga500 {
    public static final int CPU_CLOCK = Amiga500.CPU_CLOCK;

    public Amiga600(String name) {
        super(name);
        setBasePath("a600");
        setRomBasePath("amiga");
        // Stock A600: 68000, ECS and 1 MiB Chip RAM.  Expansion support is
        // model work, not an accidental inheritance of the A500 default.
        configureRam(Gary.CHIP_RAM[3], 0, 0);
    }

    @Override
    protected String[] kickstartCandidates() {
        return new String[] {"kick205.rom", "kick20.rom", "kick13.rom"};
    }

    @Override
    protected String getModelName() {
        return "A600";
    }

    @Override
    public AmigaModel getAmigaModel() {
        return AmigaModel.A600;
    }
}
