/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Converts Commodore PETSCII characters and editor control-code notation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.basic;

import java.awt.*;
import java.util.*;
import javax.swing.*;
import jemu.system.c64.C64Memory;

/** PETSCII source escapes and character picker using the user's C64 character ROM. */
final class Petscii {
    static final Map<String, Integer> NAMES = new LinkedHashMap<String, Integer>();

    static {
        String[] names = {
            "STOP",
            "WHITE",
            "RETURN",
            "LOWER",
            "DOWN",
            "RVS ON",
            "HOME",
            "DELETE",
            "RED",
            "RIGHT",
            "GREEN",
            "BLUE",
            "ORANGE",
            "F1",
            "F3",
            "F5",
            "F7",
            "F2",
            "F4",
            "F6",
            "F8",
            "SHIFT RETURN",
            "UPPER",
            "BLACK",
            "UP",
            "RVS OFF",
            "CLR",
            "INSERT",
            "BROWN",
            "PINK",
            "DARK GRAY",
            "GRAY",
            "LIGHT GREEN",
            "LIGHT BLUE",
            "LIGHT GRAY",
            "PURPLE",
            "YELLOW",
            "CYAN",
            "SHIFT SPACE",
            "PI"
        };
        int[] values = {
            3, 5, 13, 14, 17, 18, 19, 20, 28, 29, 30, 31, 129, 133, 134, 135, 136, 137, 138, 139,
            140, 141, 142, 144, 145, 146, 147, 148, 149, 150, 151, 152, 153, 154, 155, 156, 158,
            159, 160, 255
        };
        for (int i = 0; i < names.length; i++) NAMES.put(names[i], values[i]);
        NAMES.put("CLEAR", 147);
        NAMES.put("SPACE", 32);
        NAMES.put("LEFT", 157);
        NAMES.put("REVERSE ON", 18);
        NAMES.put("REVERSE OFF", 146);
    }

    static int unicode(char c) {
        if (c == 0x03c0 || c == 0x03a0) return 255;
        if (c == 0x00a3) return 92;
        if (c == 0x2191) return 94;
        if (c == 0x2190) return 95;
        if (c >= 0xE000 && c <= 0xE1FF) return c & 255;
        if (c >= 0xEE00 && c <= 0xEFFF) {
            int sc = c & 255, s = sc & 127;
            int p = s < 32 ? s + 64 : s < 64 ? s : s < 96 ? s + 128 : s + 64;
            if ((sc & 128) != 0) p ^= 64;
            return p;
        }
        if (c >= 32 && c <= 126) return c >= 'a' && c <= 'z' ? c - 32 : c;
        return -1;
    }

    static int escape(String text) {
        String s = text.toUpperCase(Locale.ROOT).replace('-', ' ').trim();
        Integer n = NAMES.get(s);
        if (n != null) return n;
        try {
            int v =
                    s.startsWith("#") || s.startsWith("$")
                            ? Integer.parseInt(s.substring(1), 16)
                            : Integer.parseInt(s);
            return v >= 0 && v <= 255 ? v : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static String source(int value) {
        for (Map.Entry<String, Integer> e : NAMES.entrySet())
            if (e.getValue() == value) return "{" + e.getKey() + "}";
        return String.format(Locale.ROOT, "{#%02X}", value);
    }

    static int screen(int p) {
        return p < 32
                ? p + 128
                : p < 64
                        ? p
                        : p < 96
                                ? p - 64
                                : p < 128 ? p - 32 : p < 160 ? p + 64 : p < 192 ? p - 64 : p - 128;
    }

    static void choose(
            Component owner, C64Memory memory, java.util.function.Consumer<String> insert) {
        final byte[] glyphs =
                Arrays.copyOfRange(
                        memory.getMemory(), C64Memory.ROM_CHAR, C64Memory.ROM_CHAR + 4096);
        JDialog dialog =
                new JDialog(
                        SwingUtilities.getWindowAncestor(owner),
                        "PETSCII characters",
                        Dialog.ModalityType.MODELESS);
        JPanel root = new JPanel(new BorderLayout());
        JComboBox<String> charset =
                new JComboBox<String>(
                        new String[] {"Uppercase / graphics", "Lowercase / uppercase"});
        root.add(charset, BorderLayout.NORTH);
        JPanel grid = new JPanel(new GridLayout(16, 16));
        for (int v = 0; v < 256; v++) {
            final int value = v;
            JButton button =
                    new JButton() {
                        protected void paintComponent(Graphics g) {
                            super.paintComponent(g);
                            int sc = screen(value),
                                    offset = charset.getSelectedIndex() * 2048 + sc * 8;
                            g.setColor(
                                    jemu.ui.ToolTheme.color(Color.BLACK, jemu.ui.ToolTheme.TEXT));
                            int x = (getWidth() - 16) / 2, y = 3;
                            for (int row = 0; row < 8; row++)
                                for (int col = 0; col < 8; col++)
                                    if ((glyphs[offset + row] & (128 >> col)) != 0)
                                        g.fillRect(x + col * 2, y + row * 2, 2, 2);
                            g.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
                            g.drawString(String.format("%02X", value), 4, getHeight() - 3);
                        }
                    };
            button.setPreferredSize(new Dimension(32, 34));
            button.setToolTipText(source(v));
            button.addActionListener(e -> insert.accept(source(value)));
            grid.add(button);
        }
        charset.addActionListener(e -> grid.repaint());
        root.add(grid, BorderLayout.CENTER);
        root.add(
                new JLabel(
                        "Insert inside a quoted string, DATA or REM. Hover for the source code."),
                BorderLayout.SOUTH);
        dialog.setContentPane(root);
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
    }
}
