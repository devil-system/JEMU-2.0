/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Applies Java2D options before the Swing launcher initializes AWT.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

/** Applies Java2D options before the Swing launcher initializes AWT. */
public final class JEMULauncher {
    public static final String OPENGL_SETTING = "VIDEO_JAVA2D_OPENGL";

    private JEMULauncher() {}

    static void configureGraphics() {
        if (Settings.getBoolean(OPENGL_SETTING, false)
                && System.getProperty("sun.java2d.opengl") == null) {
            System.setProperty("sun.java2d.opengl", "True");
        }
    }

    public static void main(String[] args) {
        try {
            if (!StartupOptions.configure(args)) return;
        } catch (Exception ex) {
            StartupOptions.failure(ex);
            return;
        }
        configureGraphics();
        LauncherDialog.main(args);
    }
}
