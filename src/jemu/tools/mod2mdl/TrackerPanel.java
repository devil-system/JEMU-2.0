/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Read-only pattern viewer over the same bytes used by the preview players.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.mod2mdl;

import java.awt.*;
import javax.swing.*;

/** Read-only pattern viewer over the same bytes used by the preview players. */
public final class TrackerPanel extends JPanel {
    private ModConverter.Module mod;
    private MdlPreviewPlayer mdl;
    private int order, row;
    private String[] channelLabels;
    private static final String[] NOTES = {
        "C-", "C#", "D-", "D#", "E-", "F-", "F#", "G-", "G#", "A-", "A#", "B-"
    };
    private static final Color[] COLORS = {
        new Color(110, 219, 218),
        new Color(243, 207, 115),
        new Color(187, 164, 247),
        new Color(231, 151, 187)
    };

    public TrackerPanel() {
        setPreferredSize(new Dimension(900, 230));
        setFont(new Font(Font.MONOSPACED, Font.PLAIN, 14));
        setBackground(new Color(22, 26, 31));
        setForeground(new Color(207, 215, 223));
    }

    public void setMod(ModConverter.Module data) {
        mod = data;
        mdl = null;
        channelLabels = null;
        order = row = 0;
        repaint();
    }

    public void setMdl(MdlPreviewPlayer data) {
        setMdl(data, null);
    }

    public void setMdl(MdlPreviewPlayer data, String[] labels) {
        mdl = data;
        mod = null;
        channelLabels = labels;
        order = row = 0;
        repaint();
    }

    public void follow(int position, int line) {
        order = position;
        row = line;
        repaint();
    }

    private String note(int value, boolean period) {
        if (value == 0) return "---";
        if (!period && value >= 37) return "OFF";
        int n = period ? (int) Math.round(12 * Math.log(856.0 / value) / Math.log(2)) : value - 1;
        return NOTES[Math.floorMod(n, 12)] + (1 + Math.floorDiv(n, 12));
    }

    public String[] cell(int pattern, int line, int channel) {
        int[] data;
        if (mdl != null) data = mdl.getCell(pattern, line, channel);
        else {
            int at = mod.header + pattern * 1024 + line * 16 + 4 * channel,
                    packed = mod.bytes[at + 2] & 255;
            data =
                    new int[] {
                        ((mod.bytes[at] & 15) << 8) | (mod.bytes[at + 1] & 255),
                        (mod.bytes[at] & 240) | (packed >>> 4),
                        packed & 15,
                        mod.bytes[at + 3] & 255
                    };
        }
        return new String[] {
            note(data[0], mod != null),
            String.format("%02X", data[1]),
            String.format("%X", data[2]),
            String.format("%02X", data[3])
        };
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(
                    RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setFont(getFont());
            FontMetrics f = g.getFontMetrics();
            int h = f.getHeight() + 3, cw = f.charWidth('0');
            if (mod == null && mdl == null) {
                g.setColor(getForeground());
                g.drawString("Tracker · Open a MOD or MDL to view its patterns", 12, 24);
                return;
            }
            int channels = mod != null ? 4 : 3,
                    rows = mod != null ? 64 : mdl.getRows(),
                    position = mod != null ? Math.min(order, mod.positions - 1) : order,
                    pattern = mod != null ? mod.orders[position] : mdl.getPattern(position),
                    left = 6 * cw,
                    width = Math.max(14 * cw, (getWidth() - left - 12) / channels);
            g.setColor(getForeground());
            g.drawString(
                    String.format(
                            "%s · Position %02X · Pattern %02X · Row %02X",
                            mod != null ? "MOD / 4 channels" : "MDL / 3 channels",
                            position,
                            pattern,
                            row),
                    10,
                    h);
            for (int c = 0; c < channels; c++) {
                int x = left + c * width;
                g.setColor(COLORS[c]);
                g.drawString(
                        channelLabels != null ? channelLabels[c] : "Channel " + (c + 1), x, 2 * h);
                g.setColor(new Color(151, 163, 176));
                g.drawString("Note Ins Fx Par", x, 3 * h);
            }
            int visible = Math.max(1, (getHeight() - 4 * h) / h),
                    start = Math.max(0, Math.min(rows - visible, row - visible / 2));
            for (int r = start; r < Math.min(rows, start + visible); r++) {
                int y = (4 + r - start) * h;
                if (r == row) {
                    g.setColor(new Color(48, 64, 77));
                    g.fillRect(0, y - f.getAscent() - 2, getWidth(), h);
                }
                g.setColor(r == row ? Color.WHITE : new Color(119, 134, 149));
                g.drawString(String.format("%02X", r), 12, y);
                for (int c = 0; c < channels; c++) {
                    int x = left + c * width;
                    String[] info = cell(pattern, r, c);
                    g.setColor(COLORS[c]);
                    g.drawString(info[0], x, y);
                    g.setColor(new Color(212, 217, 224));
                    g.drawString(info[1], x + 5 * cw, y);
                    g.setColor(new Color(134, 187, 139));
                    g.drawString(info[2], x + 9 * cw, y);
                    g.drawString(info[3], x + 12 * cw, y);
                    g.setColor(new Color(51, 61, 70));
                    g.drawLine(x - 9, 2 * h, x - 9, getHeight());
                }
            }
        } finally {
            g.dispose();
        }
    }
}
