/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Retro-styled Registers Panel.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import java.awt.*;
import javax.swing.*;
import jemu.core.*;
import jemu.core.device.*;
import jemu.ui.ERegisters;

/** Retro-styled Registers Panel */
public class RetroRegisters extends ERegisters {

    private final Color BG = DebuggerPalette.color(0x252526);
    private final Color FG = DebuggerPalette.color(0xD4D4D4);
    private final Color LABEL_COLOR = DebuggerPalette.color(0x569CD6);
    private final Color VALUE_BG = DebuggerPalette.color(0x1E1E1E);
    private final Color VALUE_FG = DebuggerPalette.color(0xB5CEA8);
    private final Color BORDER_COLOR = DebuggerPalette.color(0x3F3F46);

    public RetroRegisters() {
        super();
        setBackground(BG);
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        setDoubleBuffered(true);
    }

    @Override
    public void setDevice(Device value) {
        super.setDevice(value);
        styleComponents();
    }

    protected void styleComponents() {
        setBackground(BG);
        for (Component comp : getComponents()) {
            if (comp instanceof JLabel) {
                JLabel label = (JLabel) comp;
                label.setForeground(LABEL_COLOR);
                label.setFont(new Font("Consolas", Font.BOLD, 12));
            } else if (comp instanceof JTextField) {
                JTextField tf = (JTextField) comp;
                tf.setBackground(VALUE_BG);
                tf.setForeground(VALUE_FG);
                tf.setCaretColor(VALUE_FG);
                tf.setFont(new Font("Consolas", Font.PLAIN, 13));
                tf.setBorder(
                        BorderFactory.createCompoundBorder(
                                BorderFactory.createLineBorder(BORDER_COLOR, 1),
                                BorderFactory.createEmptyBorder(2, 4, 2, 4)));
            }
        }
    }
}
