/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Keeps the classic UI's existing button actions and debugger guard intact.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.awt.Component;
import java.awt.event.ActionEvent;
import jemu.core.device.Computer;

/** Keeps the classic UI's existing button actions and debugger guard intact. */
final class ClassicMenuHost implements EmulatorMenuHost {
    public void ejectLastMedia() {
        ui.ejectLastMedia();
    }

    private final JEMU ui;

    ClassicMenuHost(JEMU ui) {
        this.ui = ui;
    }

    public void reloadComputer(String key, boolean start) throws Exception {
        ui.setComputer(key, start, true);
    }

    public Component menuComponent() {
        return ui;
    }

    public Display menuDisplay() {
        return ui.display;
    }

    public Computer getComputer() {
        return ui.getComputer();
    }

    public boolean isStarted() {
        return ui.isStarted();
    }

    public void setComputer(String key) throws Exception {
        ui.setComputer(key);
    }

    public String loadFile(String name) {
        return ui.loadFile(name);
    }

    public String loadFile(int type, String name, boolean usePath) {
        return ui.loadFile(type, name, usePath);
    }

    public void focusDisplay() {
        ui.focusDisplay();
    }

    public void refreshDriveIndicators() {
        ui.refreshDriveIndicators();
    }

    public void showMenuDebugger() {
        boolean old = ui.ctrlkey;
        ui.ctrlkey = true;
        try {
            ui.showDebugger();
        } finally {
            ui.ctrlkey = old;
        }
    }

    public boolean menuCrtSelected() {
        return ui.bScreen.isSelected();
    }

    public boolean menuFrameskipSelected() {
        return ui.bFskip.isSelected();
    }

    public boolean menuBorderSelected() {
        return ui.bBorder.isSelected();
    }

    public void setMenuCrt(boolean value) {
        ui.bScreen.setSelected(value);
        ui.actionPerformed(new ActionEvent(ui.bScreen, ActionEvent.ACTION_PERFORMED, ""));
    }

    public void setMenuFrameskip(boolean value) {
        ui.bFskip.setSelected(value);
        ui.actionPerformed(new ActionEvent(ui.bFskip, ActionEvent.ACTION_PERFORMED, ""));
    }

    public void setMenuBorder(boolean value) {
        ui.bBorder.setSelected(value);
        ui.actionPerformed(new ActionEvent(ui.bBorder, ActionEvent.ACTION_PERFORMED, ""));
    }
}
