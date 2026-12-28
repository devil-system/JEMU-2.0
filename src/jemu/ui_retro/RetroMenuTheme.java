/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Local menu delegates, including menus rebuilt when the machine changes.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import java.awt.*;
import javax.swing.*;
import javax.swing.plaf.basic.*;

/** Local menu delegates, including menus rebuilt when the machine changes. */
public final class RetroMenuTheme {
    private RetroMenuTheme() {}

    public static void apply(JMenuBar bar) {
        bar.setUI(new BasicMenuBarUI());
        bar.setBackground(RetroPalette.color(0x2A2A2E));
        for (int i = 0; i < bar.getMenuCount(); i++)
            if (bar.getMenu(i) != null) menu(bar.getMenu(i));
    }

    private static void colors(JMenuItem item) {
        item.setOpaque(true);
        item.setBackground(RetroPalette.color(0x2A2A2E));
        item.setForeground(RetroPalette.color(0xCCCCCC));
        item.setFont(new Font("Consolas", Font.BOLD, 12));
    }

    private static void menu(JMenu menu) {
        menu.setUI(
                new BasicMenuUI() {
                    protected void installDefaults() {
                        super.installDefaults();
                        selectionBackground = RetroPalette.color(0x3A3A3E);
                        selectionForeground = RetroPalette.color(0xEEEEEE);
                        disabledForeground = RetroPalette.color(0x666666);
                    }
                });
        colors(menu);
        JPopupMenu popup = menu.getPopupMenu();
        popup.setBackground(RetroPalette.color(0x2A2A2E));
        popup.setBorder(BorderFactory.createLineBorder(RetroPalette.color(0x3A3A3A)));
        for (Component child : menu.getMenuComponents()) {
            if (child instanceof JMenu) menu((JMenu) child);
            else if (child instanceof JMenuItem) {
                JMenuItem item = (JMenuItem) child;
                if (item instanceof JCheckBoxMenuItem)
                    item.setUI(
                            new BasicCheckBoxMenuItemUI() {
                                protected void installDefaults() {
                                    super.installDefaults();
                                    selectionBackground = RetroPalette.color(0x3A3A3E);
                                    selectionForeground = RetroPalette.color(0xEEEEEE);
                                    disabledForeground = RetroPalette.color(0x666666);
                                }
                            });
                else if (item instanceof JRadioButtonMenuItem)
                    item.setUI(
                            new BasicRadioButtonMenuItemUI() {
                                protected void installDefaults() {
                                    super.installDefaults();
                                    selectionBackground = RetroPalette.color(0x3A3A3E);
                                    selectionForeground = RetroPalette.color(0xEEEEEE);
                                    disabledForeground = RetroPalette.color(0x666666);
                                }
                            });
                else
                    item.setUI(
                            new BasicMenuItemUI() {
                                protected void installDefaults() {
                                    super.installDefaults();
                                    selectionBackground = RetroPalette.color(0x3A3A3E);
                                    selectionForeground = RetroPalette.color(0xEEEEEE);
                                    disabledForeground = RetroPalette.color(0x666666);
                                }
                            });
                colors(item);
            } else if (child instanceof JSeparator) {
                child.setBackground(RetroPalette.color(0x2A2A2E));
                child.setForeground(RetroPalette.color(0x3A3A3A));
            }
        }
    }
}
