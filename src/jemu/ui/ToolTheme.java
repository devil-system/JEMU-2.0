/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Dark colors scoped to auxiliary windows; never changes the main look and feel.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.awt.*;
import java.awt.event.WindowEvent;
import javax.swing.*;
import javax.swing.border.TitledBorder;
import javax.swing.text.JTextComponent;

/** Dark colors scoped to auxiliary windows; never changes the main look and feel. */
public final class ToolTheme {
    public static final Color BACKGROUND = new Color(0x202329),
            FIELD = new Color(0x181B20),
            CONTROL = new Color(0x303640),
            TEXT = new Color(0xE2E6ED),
            MUTED = new Color(0x9DA7B5),
            SELECTION = new Color(0x365D83),
            LINE = new Color(0x4C5665);
    private static boolean dark;

    private ToolTheme() {}

    public static boolean isDark() {
        return dark;
    }

    public static Color color(Color light, Color night) {
        return dark ? night : light;
    }

    public static void installDark() {
        if (dark) return;
        dark = true;
        // Catch tools with explicit light component colors, including file/message dialogs.
        Toolkit.getDefaultToolkit()
                .addAWTEventListener(
                        event -> {
                            if (event instanceof WindowEvent
                                    && event.getID() == WindowEvent.WINDOW_OPENED) {
                                Window w = ((WindowEvent) event).getWindow();
                                if (!containsDisplay(w) && !containsPopup(w)) {
                                    apply(w);
                                    w.repaint();
                                }
                            }
                        },
                        AWTEvent.WINDOW_EVENT_MASK);
    }

    private static boolean containsDisplay(Component c) {
        if (c instanceof Display) return true;
        if (c instanceof Container)
            for (Component child : ((Container) c).getComponents())
                if (containsDisplay(child)) return true;
        return false;
    }

    private static boolean containsPopup(Component c) {
        if (c instanceof JPopupMenu || c instanceof JToolTip) return true;
        if (c instanceof Container)
            for (Component child : ((Container) c).getComponents())
                if (containsPopup(child)) return true;
        return false;
    }

    public static void apply(Component c) {
        if (!dark || c instanceof Display) return;
        if (c instanceof JComponent) {
            JComponent j = (JComponent) c;
            Color bg = j.getBackground(), fg = j.getForeground();
            if (bg != null && brightness(bg) > 140)
                j.setBackground(
                        j instanceof JTextComponent
                                        || j instanceof JList
                                        || j instanceof JTable
                                        || j instanceof JTree
                                ? FIELD
                                : BACKGROUND);
            if (fg != null && brightness(fg) < 105) j.setForeground(TEXT);
            if (j.getBorder() instanceof TitledBorder)
                ((TitledBorder) j.getBorder()).setTitleColor(TEXT);
            if (j instanceof JComboBox) {
                JComboBox<?> combo = (JComboBox<?>) j;
                combo.setUI(
                        new javax.swing.plaf.basic.BasicComboBoxUI() {
                            protected JButton createArrowButton() {
                                return new javax.swing.plaf.basic.BasicArrowButton(
                                        SwingConstants.SOUTH, CONTROL, LINE, TEXT, LINE);
                            }

                            protected javax.swing.plaf.basic.ComboPopup createPopup() {
                                javax.swing.plaf.basic.BasicComboPopup popup =
                                        (javax.swing.plaf.basic.BasicComboPopup)
                                                super.createPopup();
                                popup.getList().setBackground(FIELD);
                                popup.getList().setForeground(TEXT);
                                popup.getList().setSelectionBackground(SELECTION);
                                popup.getList().setSelectionForeground(TEXT);
                                return popup;
                            }
                        });
                combo.setBackground(CONTROL);
                combo.setForeground(TEXT);
            }
            if (j instanceof JTabbedPane)
                ((JTabbedPane) j)
                        .setUI(
                                new javax.swing.plaf.basic.BasicTabbedPaneUI() {
                                    protected void installDefaults() {
                                        super.installDefaults();
                                        highlight = LINE;
                                        lightHighlight = LINE;
                                        shadow = LINE;
                                        darkShadow = LINE;
                                        focus = SELECTION;
                                    }

                                    protected void paintTabBackground(
                                            Graphics g,
                                            int placement,
                                            int index,
                                            int x,
                                            int y,
                                            int w,
                                            int h,
                                            boolean selected) {
                                        g.setColor(selected ? CONTROL : BACKGROUND);
                                        g.fillRect(x, y, w, h);
                                    }
                                });
            if (j instanceof AbstractButton) {
                AbstractButton button = (AbstractButton) j;
                if (button instanceof JCheckBox)
                    button.setUI(new javax.swing.plaf.basic.BasicCheckBoxUI());
                else if (button instanceof JRadioButton)
                    button.setUI(new javax.swing.plaf.basic.BasicRadioButtonUI());
                else if (!(button instanceof JMenuItem))
                    button.setUI(new javax.swing.plaf.basic.BasicButtonUI());
                button.setBackground(CONTROL);
                button.setForeground(TEXT);
            }
            if (j instanceof JList) {
                JList<?> list = (JList<?>) j;
                list.setSelectionBackground(SELECTION);
                list.setSelectionForeground(TEXT);
            }
            if (j instanceof JTable) {
                JTable table = (JTable) j;
                table.setSelectionBackground(SELECTION);
                table.setSelectionForeground(TEXT);
                table.setGridColor(LINE);
            }
            if (j instanceof JTree) {
                javax.swing.tree.TreeCellRenderer renderer = ((JTree) j).getCellRenderer();
                if (renderer instanceof javax.swing.tree.DefaultTreeCellRenderer) {
                    javax.swing.tree.DefaultTreeCellRenderer r =
                            (javax.swing.tree.DefaultTreeCellRenderer) renderer;
                    r.setBackgroundNonSelectionColor(FIELD);
                    r.setTextNonSelectionColor(TEXT);
                    r.setBackgroundSelectionColor(SELECTION);
                    r.setTextSelectionColor(TEXT);
                }
            }
            if (j instanceof JTextComponent) {
                JTextComponent t = (JTextComponent) j;
                t.setCaretColor(TEXT);
                t.setSelectionColor(SELECTION);
                t.setSelectedTextColor(TEXT);
                t.setDisabledTextColor(MUTED);
            }
        }
        if (c instanceof Container)
            for (Component child : ((Container) c).getComponents()) apply(child);
    }

    private static int brightness(Color c) {
        return (c.getRed() * 299 + c.getGreen() * 587 + c.getBlue() * 114) / 1000;
    }
}
