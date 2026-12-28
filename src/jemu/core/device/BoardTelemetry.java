/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Startup-constant switch, allowing the JIT to eliminate disabled observation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device;

/** Startup-constant switch, allowing the JIT to eliminate disabled observation. */
public final class BoardTelemetry {
    public static final boolean ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("jemu.debugger.board"));

    private BoardTelemetry() {}
}
