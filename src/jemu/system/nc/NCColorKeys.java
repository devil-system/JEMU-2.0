/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Pixel controls below the physical LCD, in the same display buffer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nc;

import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;

/** Pixel controls below the physical LCD, in the same display buffer. */
final class NCColorKeys {
    static final int HEIGHT = 22;
    static final int[] KEYS = {
        KeyEvent.VK_ALT, KeyEvent.VK_LEFT, KeyEvent.VK_RIGHT, KeyEvent.VK_DOWN
    };
    private static final String[] LABELS = {"YELLOW / F1", "RED / F2", "GREEN / F3", "BLUE / F4"};
    private static final int[] COLORS = {0xefca41, 0xcc4641, 0x49a163, 0x4176bf};
    private static final String[] POINTER = {
        "X",
        "XX",
        "XCX",
        "XCCX",
        "XCCCX",
        "XCCCCX",
        "XCCCCCX",
        "XCCXXXXX",
        "XCXXCX",
        "XX XCX",
        "   XXX"
    };
    private final NC nc;
    private final int[] base = new int[NC.WIDTH * HEIGHT];
    private int cachedKeys = -1;
    int pointerX = -1, pointerY = -1;

    NCColorKeys(NC nc) {
        this.nc = nc;
    }

    void showPointer(int x, int y) {
        pointerX = x;
        pointerY = y;
        repaint();
    }

    void hidePointer() {
        pointerX = pointerY = -1;
        repaint();
    }

    void repaint() {
        nc.repaintControls();
    }

    int keyAt(int x) {
        return KEYS[Math.max(0, Math.min(3, x * 4 / NC.WIDTH))];
    }

    void render(int[] pixels, int offset) {
        int keys = 0;
        for (int i = 0; i < 4; i++) {
            int p = nc.keyboard.position(KEYS[i]);
            if ((nc.keyboard.rows[p / 8] & (1 << (p % 8))) != 0) keys |= 1 << i;
        }
        if (keys != cachedKeys) {
            cachedKeys = keys;
            BufferedImage image = new BufferedImage(NC.WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics();
            try {
                g.setColor(new Color(0x242629));
                g.fillRect(0, 0, NC.WIDTH, HEIGHT);
                g.setFont(new Font(Font.MONOSPACED, Font.BOLD, 9));
                g.setRenderingHint(
                        RenderingHints.KEY_TEXT_ANTIALIASING,
                        RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
                for (int i = 0; i < 4; i++) {
                    int x = i * 120 + 2;
                    Color color = new Color(COLORS[i]);
                    boolean down = (keys & (1 << i)) != 0;
                    g.setColor(down ? color.brighter() : color);
                    g.fillRect(x, 2, 116, 18);
                    g.setColor(down ? color.darker() : color.brighter());
                    g.drawLine(x, 2, x + 115, 2);
                    g.drawLine(x, 2, x, 19);
                    g.setColor(down ? color.brighter() : color.darker());
                    g.drawLine(x, 19, x + 115, 19);
                    g.drawLine(x + 115, 2, x + 115, 19);
                    g.setColor(i == 0 ? new Color(0x252214) : Color.WHITE);
                    FontMetrics fm = g.getFontMetrics();
                    g.drawString(
                            LABELS[i],
                            x + (116 - fm.stringWidth(LABELS[i])) / 2,
                            14 + (down ? 1 : 0));
                }
            } finally {
                g.dispose();
            }
            image.getRGB(0, 0, NC.WIDTH, HEIGHT, base, 0, NC.WIDTH);
        }
        System.arraycopy(base, 0, pixels, offset, base.length);
        if (pointerX < 0 || pointerY < 0) return;
        for (int y = 0; y < POINTER.length; y++)
            for (int x = 0; x < POINTER[y].length(); x++) {
                char ch = POINTER[y].charAt(x);
                int px = pointerX + x, py = pointerY + y;
                if (ch != ' ' && px >= 0 && px < NC.WIDTH && py >= 0 && py < HEIGHT)
                    pixels[offset + py * NC.WIDTH + px] = ch == 'C' ? 0x69ebff : 0x101820;
            }
    }
}
