/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      PCW8256/8512 nine-pin dot-matrix printer controller.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import javax.swing.ImageIcon;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

/**
 * PCW8256/8512 nine-pin dot-matrix printer controller.
 *
 * <p>The real controller accepts a stream of two-byte commands on FC during reset and on FD during
 * normal operation. This class models the port protocol and the matrix head sufficiently for CP/M
 * and LocoScript printer drivers: status/error reads are real, command handshaking is honoured, and
 * the printed dots are shown on a host-side page window.
 *
 * <p>Coordinates used by the firmware are in 1/360 inch. The host page is a scaled raster image;
 * this keeps the emulation independent of host printer drivers and, importantly, does not add
 * sleeps or alter PCW timing.
 */
public final class PCWPrinterController {
    public static final int PORT_COMMAND = 0xfc;
    public static final int PORT_DATA = 0xfd;

    private static final int PAGE_WIDTH_360 = 2997;
    private static final int PAGE_HEIGHT_360 = 4208;
    private static final float IMAGE_SCALE = 0.24f;
    private static final int IMAGE_WIDTH = (int) (PAGE_WIDTH_360 * IMAGE_SCALE) + 2;
    private static final int IMAGE_HEIGHT = (int) (PAGE_HEIGHT_360 * IMAGE_SCALE) + 2;
    private static final int LEFT_MARGIN = 36;
    private static final int TOP_MARGIN = 24;
    private static final float PIN_SPACING_360 = 4.6875f;
    private static final float END_ADJUST_360 = 9.0f;
    private static final float START_ADJUST_360 = 11.0f;

    private enum Mode {
        NORMAL,
        LINE_FEED,
        PRINTING
    }

    private final BufferedImage page =
            new BufferedImage(IMAGE_WIDTH, IMAGE_HEIGHT, BufferedImage.TYPE_INT_RGB);
    private final byte[] command = new byte[2];

    private int commandPosition;
    private Mode mode;
    private float x;
    private float y;
    private float xDirection;
    private float xStep;
    private boolean bailIn;
    private boolean paperPresent;
    private boolean feederPresent;
    private boolean connected;
    private boolean fault;

    private JFrame frame;
    private JLabel pageLabel;

    public PCWPrinterController() {
        reset();
    }

    /** Reset the controller and return the print head to the left margin. */
    public synchronized void reset() {
        commandPosition = 0;
        mode = Mode.NORMAL;
        x = 0.0f;
        y = 360.0f;
        xDirection = 1.0f;
        xStep = 1.0f;
        bailIn = true;
        paperPresent = true;
        feederPresent = true;
        connected = true;
        fault = false;
        clearPage();
        repaintPage();
    }

    private void clearPage() {
        Graphics2D graphics = page.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, page.getWidth(), page.getHeight());
        } finally {
            graphics.dispose();
        }
    }

    /**
     * Read FC (controller error) or FD (printer status). The status byte is the same bit layout
     * used by the 8256/8512 firmware: bail, finished, feeder and paper are present, with no
     * busy/fault bits asserted.
     */
    public synchronized int readPort(int port) {
        if (!connected) {
            return port == PORT_COMMAND ? 0xff : 0x21;
        }
        if (port == PORT_COMMAND) {
            return fault ? 0x05 : 0xf8;
        }
        if (port == PORT_DATA) {
            int status = 0x40; // controller finished / ready
            if (bailIn) status |= 0x80;
            if (x > 0.0f) status |= 0x10;
            if (feederPresent) status |= 0x08;
            if (paperPresent) status |= 0x04;
            if (fault) status |= 0x01;
            return status;
        }
        return 0xff;
    }

    /** Accept one byte on FC or FD; commands are always two bytes. */
    public synchronized void writePort(int port, int value) {
        if (!connected) return;
        command[commandPosition++] = (byte) (value & 0xff);
        if (commandPosition < command.length) return;
        commandPosition = 0;
        obeyCommand(port, command[0] & 0xff, command[1] & 0xff);
    }

    private void obeyCommand(int port, int first, int second) {
        if (mode == Mode.LINE_FEED) {
            if (first == 0xc0 && second == 0x00) {
                mode = Mode.NORMAL;
            } else if (first >= 0x80 && first < 0xc0) {
                y += encodedDistance(first, second);
                checkPageEnd();
            }
            return;
        }

        if (mode == Mode.PRINTING) {
            if (first == 0xc0 && second == 0x00) {
                mode = Mode.NORMAL;
                moveHead(END_ADJUST_360);
            } else if (first >= 0x80 && first < 0xc0) {
                moveHead(encodedDistance(first, second));
            } else if ((first & 0xc0) == 0) {
                printColumn(first, second);
                float spacing = ((first & 0x0e) / 2.0f) + 5.0f;
                moveHead(spacing);
            }
            return;
        }

        switch (first) {
            case 0x00:
                // 00,00 is the controller self-test sent to FC at boot.
                return;
            case 0xa1:
                // Short horizontal move; zero encodes 256.
                moveHead((second == 0 ? 256 : second) * 12.0f);
                return;
            case 0xa4:
                y += second;
                checkPageEnd();
                return;
            case 0xa8:
            case 0xa9:
            case 0xaa:
            case 0xab:
                mode = Mode.PRINTING;
                xDirection = (first & 1) != 0 ? 1.0f : -1.0f;
                xStep = (first & 2) != 0 ? 0.5f : 1.0f;
                moveHead((second == 0 ? 256 : second) - START_ADJUST_360);
                return;
            case 0xac:
                // The normal CP/M line feed is AC,nn,C0,00.
                y += second;
                mode = Mode.LINE_FEED;
                checkPageEnd();
                return;
            case 0xb8:
                // Printer reset is issued on FC. Accept it on either port;
                // accepting the harmless duplicate makes drivers robust.
                if (second == 0x00 || port == PORT_COMMAND) {
                    resetHead();
                }
                return;
            case 0xc0:
                // End marker outside a compound command is harmless.
                return;
            default:
                return;
        }
    }

    private float encodedDistance(int first, int second) {
        return (first - 0x80) * 256.0f + (second == 0 ? 256.0f : second);
    }

    private void resetHead() {
        mode = Mode.NORMAL;
        x = 0.0f;
        y = 360.0f;
        xDirection = 1.0f;
        xStep = 1.0f;
        repaintPage();
    }

    private void moveHead(float distance) {
        x += xDirection * distance * xStep / 2.0f;
        if (x <= 0.0f) x = 0.0f;
        repaintPage();
    }

    private void printColumn(int first, int second) {
        float columnX = x;
        float columnY = y;
        int mask = 1;
        for (int pin = 0; pin < 8; pin++) {
            if ((second & mask) != 0) drawDot(columnX, columnY + pin * PIN_SPACING_360);
            mask <<= 1;
        }
        if ((first & 1) != 0) drawDot(columnX, columnY + 8 * PIN_SPACING_360);
    }

    private void drawDot(float x360, float y360) {
        int px = LEFT_MARGIN + Math.round(x360 * IMAGE_SCALE);
        int py = TOP_MARGIN + Math.round(y360 * IMAGE_SCALE);
        if (px < 0 || py < 0 || px >= page.getWidth() || py >= page.getHeight()) return;
        Graphics2D graphics = page.createGraphics();
        try {
            graphics.setColor(Color.BLACK);
            graphics.fillRect(px, py, 2, 2);
        } finally {
            graphics.dispose();
        }
        ensureWindow();
        repaintPage();
    }

    private void checkPageEnd() {
        if (y < PAGE_HEIGHT_360 - 360) return;
        showNextPage();
    }

    private void showNextPage() {
        clearPage();
        y = 360.0f;
        x = 0.0f;
        mode = Mode.NORMAL;
        repaintPage();
    }

    private void ensureWindow() {
        if (GraphicsEnvironment.isHeadless() || frame != null) return;
        SwingUtilities.invokeLater(
                new Runnable() {
                    @Override
                    public void run() {
                        synchronized (PCWPrinterController.this) {
                            if (frame != null || GraphicsEnvironment.isHeadless()) return;
                            frame = new JFrame("PCW Dot-Matrix Printer");
                            pageLabel = new JLabel(new ImageIcon(page));
                            frame.add(new JScrollPane(pageLabel));
                            frame.pack();
                            frame.setLocationByPlatform(true);
                            frame.setDefaultCloseOperation(JFrame.HIDE_ON_CLOSE);
                            frame.setVisible(true);
                        }
                    }
                });
    }

    private void repaintPage() {
        if (pageLabel != null) {
            SwingUtilities.invokeLater(
                    new Runnable() {
                        @Override
                        public void run() {
                            if (pageLabel != null) pageLabel.repaint();
                        }
                    });
        }
    }

    /** Returns a snapshot suitable for diagnostics or screenshot tools. */
    public synchronized BufferedImage getPageImage() {
        BufferedImage copy = new BufferedImage(page.getWidth(), page.getHeight(), page.getType());
        Graphics2D graphics = copy.createGraphics();
        try {
            graphics.setRenderingHint(
                    RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_SPEED);
            graphics.drawImage(page, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        return copy;
    }

    public synchronized boolean isConnected() {
        return connected;
    }

    public synchronized void setConnected(boolean value) {
        connected = value;
    }

    public synchronized JFrame getFrame() {
        return frame;
    }

    public synchronized void dispose() {
        if (frame != null) {
            frame.dispose();
            frame = null;
            pageLabel = null;
        }
    }
}
