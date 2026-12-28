/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Compatibility facade for the shared embedded Java Z80 assembler.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc;

import java.nio.file.Path;
import java.io.IOException;
import java.util.function.Consumer;
import jemu.util.assembler.Z80Assembler;
/** Compatibility facade for the shared embedded Java Z80 assembler. */
public final class JavaAssembler {
    private JavaAssembler() {}

    public static void assemble(Path directory, String source, String output, Consumer<String> log)
            throws IOException {
        Z80Assembler.assemble(directory, source, output, log);
    }

    public static void main(String[] args) throws Exception {
        Z80Assembler.main(args);
    }
}
