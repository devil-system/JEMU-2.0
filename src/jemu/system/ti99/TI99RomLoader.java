/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Loader for the external TI-99/4A ROM pair used by JEMU.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ti99;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Loader for the external TI-99/4A ROM pair used by JEMU. */
public final class TI99RomLoader {
    public static final String CONSOLE_ROM = "994AROM.BIN";
    public static final String CONSOLE_GROM = "994AGROM.BIN";

    private TI99RomLoader() {}

    /** Loads 994AROM.BIN and 994AGROM.BIN from one directory. */
    public static void load(Path directory, TI99Memory memory) throws IOException {
        if (directory == null || memory == null) throw new NullPointerException();
        memory.loadConsoleROM(Files.readAllBytes(directory.resolve(CONSOLE_ROM)));
        memory.loadGROM(Files.readAllBytes(directory.resolve(CONSOLE_GROM)));
    }

    public static void load(Path directory, TI99 system) throws IOException {
        if (system == null) throw new NullPointerException();
        load(directory, system.getTI99Memory());
    }
}
