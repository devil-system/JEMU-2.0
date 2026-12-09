package jemu.ui;

/** Entry point for the separate experimental build only. */
public final class PC486TimingLauncher {
    private PC486TimingLauncher() {}
    public static void main(String[] args) {
        if (System.getProperty("jemu.pc486.timingModel") == null)
            System.setProperty("jemu.pc486.timingModel", "DX");
        LauncherDialog.main(args);
    }
}
