package jemu.ui;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Starts the same installation before its current main window is closed. */
final class ApplicationRestart {
    private ApplicationRestart() { }

    static List<String> command() throws IOException {
        File bin = new File(System.getProperty("java.home"), "bin");
        boolean windows = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");
        File executable = new File(bin, windows ? "javaw.exe" : "java");
        if (!executable.isFile() && windows) executable = new File(bin, "java.exe");
        if (!executable.isFile()) throw new IOException("Java executable was not found");
        List<String> args = new ArrayList<String>();
        args.add(executable.getAbsolutePath());
        // Retain explicit heap sizing, without reattaching debugger/agent ports.
        for (String arg : java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments())
            if (arg.startsWith("-Xmx") || arg.startsWith("-Xms")) args.add(arg);
        args.add("-cp"); args.add(System.getProperty("java.class.path"));
        args.add("jemu.ui.JEMULauncher");
        args.addAll(StartupOptions.restartArguments());
        return args;
    }

    static Process start() throws IOException {
        return new ProcessBuilder(command()).directory(new File(System.getProperty("user.dir")))
                .inheritIO().start();
    }
}
