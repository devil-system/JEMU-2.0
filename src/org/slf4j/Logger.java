package org.slf4j;

/**
 * Minimal source-level SLF4J compatibility used by the embedded Junrar sources.
 * JEMU does not require an external logging implementation for archive extraction.
 */
public interface Logger {
    boolean isInfoEnabled();

    void info(String message);
    void info(String format, Object... arguments);
    void warn(String message);
    void warn(String format, Object... arguments);
    void error(String message);
    void error(String format, Object... arguments);
}
