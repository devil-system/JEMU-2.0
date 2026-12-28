/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Retro-styled Memory Viewer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import java.awt.*;
import javax.swing.*;
import jemu.ui.EMemory;

/** Retro-styled Memory Viewer */
public class RetroMemoryView extends EMemory {

    private final Color BG = DebuggerPalette.color(0x1E1E1E);
    private final Color FG = DebuggerPalette.color(0xD4D4D4);
    private final Color ADDR_COLOR = DebuggerPalette.color(0x858585);
    private final Color HEX_COLOR = DebuggerPalette.color(0xB5CEA8);
    private final Color ASCII_COLOR = DebuggerPalette.color(0xCE9178);
    private final Color SEL_BG = DebuggerPalette.color(0x264F78);
    private final Color SEL_FG = DebuggerPalette.color(0xFFFFFF);
    private final Color BORDER_COLOR = DebuggerPalette.color(0x3F3F46);

    public RetroMemoryView() {
        super();
        setBackground(BG);
        setForeground(FG);
        selBackground = SEL_BG;
        selForeground = SEL_FG;
        setFont(new Font("Consolas", Font.PLAIN, 13));
        setBorder(BorderFactory.createLineBorder(BORDER_COLOR, 1));
    }
}
