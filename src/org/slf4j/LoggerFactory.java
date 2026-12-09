package org.slf4j;

/** No-op logger factory for the embedded Junrar extraction code. */
public final class LoggerFactory {
    private static final Logger NO_OP = new Logger() {
        public boolean isInfoEnabled() { return false; }
        public void info(String message) { }
        public void info(String format, Object... arguments) { }
        public void warn(String message) { }
        public void warn(String format, Object... arguments) { }
        public void error(String message) { }
        public void error(String format, Object... arguments) { }
    };

    private LoggerFactory() { }

    public static Logger getLogger(Class<?> type) { return NO_OP; }
    public static Logger getLogger(String name) { return NO_OP; }
}
