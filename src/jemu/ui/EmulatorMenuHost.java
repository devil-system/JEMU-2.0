package jemu.ui;

import java.awt.Component;
import jemu.core.device.Computer;

/** Shared menu actions for the classic and retro front ends. */
public interface EmulatorMenuHost {
    Component menuComponent();
    Display menuDisplay();
    Computer getComputer();
    boolean isStarted();
    void setComputer(String key) throws Exception;
    default void reloadComputer(String key,boolean start) throws Exception { throw new UnsupportedOperationException("System reload is unavailable"); }
    void ejectLastMedia();
    String loadFile(String name);
    String loadFile(int type, String name, boolean usePath);
    void focusDisplay();
    void refreshDriveIndicators();
    void showMenuDebugger();
    boolean menuCrtSelected();
    boolean menuFrameskipSelected();
    boolean menuBorderSelected();
    void setMenuCrt(boolean value);
    void setMenuFrameskip(boolean value);
    void setMenuBorder(boolean value);
}
