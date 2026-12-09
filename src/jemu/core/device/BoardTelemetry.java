package jemu.core.device;

/** Startup-constant switch, allowing the JIT to eliminate disabled observation. */
public final class BoardTelemetry {
    public static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("jemu.debugger.board"));
    private BoardTelemetry() {}
}
