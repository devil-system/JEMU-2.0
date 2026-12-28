/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Retro-styled Disassembler.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui_retro;

import java.awt.*;
import java.awt.event.*;
import jemu.core.breakpoint.*;
import jemu.core.device.*;
import jemu.core.cpu.*;
import jemu.util.diss.*;
import javax.swing.*;
import jemu.ui.EDisassembler;

/** Retro-styled Disassembler */
public class RetroDisassembler extends EDisassembler {

    private final Color BG = DebuggerPalette.color(0x1E1E1E);
    private final Color FG = DebuggerPalette.color(0xD4D4D4);
    private final Color LINE_NUM = DebuggerPalette.color(0x858585);
    private final Color PC_BG = DebuggerPalette.color(0x264F78);
    private final Color PC_FG = DebuggerPalette.color(0xFFFFFF);
    private final Color SEL_BG = DebuggerPalette.color(0x264F78);
    private final Color SEL_BG_DIM = DebuggerPalette.color(0x2A2D2E);
    private final Color BP_COLOR = DebuggerPalette.color(0xE51400);
    private final Color BP_PC_BG = DebuggerPalette.color(0x6B2020);
    private final Color GUTTER_BG = DebuggerPalette.color(0x1E1E1E);
    private final Color GUTTER_LINE = DebuggerPalette.color(0x333333);
    private final Color MNEMONIC_COLOR = DebuggerPalette.color(0x569CD6);
    private final Color OPERAND_COLOR = DebuggerPalette.color(0xD4D4D4);
    private final Color COMMENT_COLOR = DebuggerPalette.color(0x6A9955);
    private final Color HEX_COLOR = DebuggerPalette.color(0xB5CEA8);
    private final Color CURRENT_LINE_BG = DebuggerPalette.color(0x2A2D2E);
    private final Color BORDER_COLOR = DebuggerPalette.color(0x3F3F46);

    private static final int GUTTER_WIDTH = 40;

    public RetroDisassembler() {
        super();
        setBackground(BG);
        setForeground(FG);
        setFont(new Font("Consolas", Font.PLAIN, 13));
        setBorder(BorderFactory.createLineBorder(BORDER_COLOR, 1));
        scrollBar.setUI(new RetroScrollBarUI());
    }

    @Override
    protected void paintComponent(Graphics g) {
        Insets insets = getInsets();
        int totalWidth = getWidth() - scrollBar.getWidth() - insets.left - insets.right;
        int totalHeight = getHeight() - insets.top - insets.bottom;

        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(
                RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        // Background
        g2.setColor(BG);
        g2.fillRect(insets.left, insets.top, totalWidth, totalHeight);

        // Gutter Background
        g2.setColor(GUTTER_BG);
        g2.fillRect(insets.left, insets.top, GUTTER_WIDTH, totalHeight);

        // Gutter Line
        g2.setColor(GUTTER_LINE);
        g2.drawLine(
                insets.left + GUTTER_WIDTH,
                insets.top,
                insets.left + GUTTER_WIDTH,
                insets.top + totalHeight);

        g2.setFont(getFont());
        FontMetrics fm = g2.getFontMetrics();

        if (computer != null) {
            Disassembler diss = computer.getDisassembler();
            if (diss != null) {
                int ascent = fm.getAscent();
                int[] addr = new int[] {address};
                int h = lineHeight = fm.getHeight();
                addresses = new int[(totalHeight + h - 1) / h];
                int n = 0;

                int textX = insets.left + GUTTER_WIDTH + 8;
                int rectX = insets.left + GUTTER_WIDTH + 1;
                int rectW = totalWidth - GUTTER_WIDTH - 1;

                for (int y = insets.top;
                        y < insets.top + totalHeight && n < addresses.length;
                        y += h) {
                    addresses[n++] = addr[0];

                    boolean isPC = (addr[0] == pc);
                    boolean isSelected = (addr[0] >= selStart && addr[0] <= selEnd);
                    boolean hasBP = hasBreakpoint(addr[0]);
                    int currentAddr = addr[0];

                    // Row Background
                    if (isPC) {
                        g2.setColor(hasBP ? BP_PC_BG : PC_BG);
                        g2.fillRect(rectX, y, rectW, h);
                    } else if (isSelected) {
                        g2.setColor(SEL_BG_DIM);
                        g2.fillRect(rectX, y, rectW, h);
                    }

                    // Current line indicator
                    if (isPC) {
                        g2.setColor(new Color(0x4A90D9));
                        g2.fillRect(insets.left + GUTTER_WIDTH + 1, y, 3, h);
                    }

                    // Breakpoint Marker in Gutter
                    if (hasBP) {
                        int markerSize = 10;
                        int markerY = y + (h - markerSize) / 2;
                        int markerX = insets.left + (GUTTER_WIDTH - markerSize) / 2 + 8;

                        // Glow
                        g2.setColor(new Color(229, 20, 0, 40));
                        g2.fillOval(markerX - 3, markerY - 3, markerSize + 6, markerSize + 6);

                        // Marker
                        GradientPaint bpGrad =
                                new GradientPaint(
                                        markerX,
                                        markerY,
                                        new Color(0xFF3333),
                                        markerX,
                                        markerY + markerSize,
                                        new Color(0xCC0000));
                        g2.setPaint(bpGrad);
                        g2.fillOval(markerX, markerY, markerSize, markerSize);

                        // Highlight
                        g2.setColor(new Color(255, 255, 255, 80));
                        g2.fillOval(markerX + 2, markerY + 2, 4, 3);
                    }

                    // Line number (address) in Gutter
                    String addrStr = String.format("%04X", currentAddr & 0xFFFF);
                    g2.setColor(isPC ? new Color(0xC6C6C6) : LINE_NUM);
                    g2.setFont(new Font("Consolas", Font.PLAIN, 11));
                    int addrX = insets.left + GUTTER_WIDTH - fm.stringWidth(addrStr) - 8;
                    g2.drawString(addrStr, addrX, y + ascent);

                    // Disassembly Text
                    g2.setFont(getFont());
                    String line = diss.disassemble(computer.getMemory(), addr, true, 30);

                    // Syntax-Highlighting
                    if (isPC) {
                        g2.setColor(PC_FG);
                        g2.drawString(line, textX, y + ascent);
                    } else {
                        drawSyntaxHighlighted(g2, line, textX, y + ascent);
                    }
                }
                scrollBar.setVisibleAmount(totalHeight / h);
            }
        }
    }

    protected void drawSyntaxHighlighted(Graphics2D g2, String line, int x, int y) {
        // Einfaches Syntax-Highlighting: Bytes | Mnemonic | Operanden
        FontMetrics fm = g2.getFontMetrics();

        // Versuche die Zeile zu parsen
        // Format typisch: "ADDR: XX XX XX  MNE OPERAND"
        String trimmed = line.trim();

        if (trimmed.length() > 12) {
            // Hex Bytes (erste ~12 Zeichen nach Adresse)
            String hexPart = trimmed.substring(0, Math.min(12, trimmed.length()));
            g2.setColor(HEX_COLOR);
            g2.drawString(hexPart, x, y);
            x += fm.stringWidth(hexPart);

            String rest = trimmed.substring(Math.min(12, trimmed.length()));
            if (rest.length() > 0) {
                // Mnemonic (nächstes Wort)
                String stripped = stripLeading(rest);
                int leadingSpaces = rest.length() - stripped.length();
                x += fm.stringWidth(rest.substring(0, leadingSpaces));

                int spaceIdx = stripped.indexOf(' ');
                if (spaceIdx > 0) {
                    String mnemonic = stripped.substring(0, spaceIdx);
                    g2.setColor(MNEMONIC_COLOR);
                    g2.drawString(mnemonic, x, y);
                    x += fm.stringWidth(mnemonic);

                    String operands = stripped.substring(spaceIdx);
                    g2.setColor(OPERAND_COLOR);
                    g2.drawString(operands, x, y);
                } else {
                    g2.setColor(MNEMONIC_COLOR);
                    g2.drawString(stripped, x, y);
                }
            }
        } else {
            g2.setColor(FG);
            g2.drawString(line, x, y);
        }
    }

    protected static String stripLeading(String s) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        int start = 0;
        while (start < s.length() && Character.isWhitespace(s.charAt(start))) {
            start++;
        }
        return s.substring(start);
    }
}
