/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Three independently captured JEMU AY outputs.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
/** Three independently captured JEMU AY outputs. */
final class ChannelDisplay extends JPanel {
    static final String[] MODES = {"Waveform", "Spectrum", "Spectrogram", "Orbit", "Level meters"};
    final float[][] ring = new float[3][1024];
    int cursor;
    volatile boolean active;
    int mode;
    final Color[] colors = {
        new Color(65, 224, 183), new Color(99, 167, 255), new Color(244, 111, 184)
    };
    String[] labels = {"AY A", "AY B", "AY C"};

    void labels(String[] value) {
        labels = value.clone();
    }

    BufferedImage history;
    int column;

    synchronized void sample(double a, double b, double c) {
        ring[0][cursor] = (float) a;
        ring[1][cursor] = (float) b;
        ring[2][cursor] = (float) c;
        cursor = (cursor + 1) & 1023;
    }

    synchronized float[][] snapshot() {
        float[][] out = new float[3][1024];
        for (int v = 0; v < 3; v++)
            for (int i = 0; i < 1024; i++) out[v][i] = ring[v][(cursor + i) & 1023];
        return out;
    }

    void clear() {
        synchronized (this) {
            for (float[] r : ring) java.util.Arrays.fill(r, 0);
        }
        active = false;
        history = null;
        repaint();
    }

    void setMode(int value) {
        mode = value;
        history = null;
        repaint();
    }

    static double[] spectrum(float[] samples) {
        double mean = 0;
        for (float x : samples) mean += x;
        mean /= samples.length;
        double[] bins = new double[40];
        for (int b = 0; b < bins.length; b++) {
            double freq = 55 * Math.pow(16000.0 / 55, b / (double) (bins.length - 1)),
                    re = 0,
                    im = 0;
            for (int i = 0; i < samples.length; i++) {
                double
                        x =
                                (samples[i] - mean)
                                        * (.5
                                                - .5
                                                        * Math.cos(
                                                                2
                                                                        * Math.PI
                                                                        * i
                                                                        / (samples.length - 1))),
                        angle = 2 * Math.PI * freq * i / 44100;
                re += x * Math.cos(angle);
                im -= x * Math.sin(angle);
            }
            bins[b] = Math.min(1, Math.sqrt(re * re + im * im) / samples.length * 6);
        }
        return bins;
    }
    // A logarithmic 84-dB display range reveals quiet harmonics without
    // normalising silence into a bright image or modifying audio amplitude.
    static double spectrogramIntensity(double amplitude) {
        if (amplitude <= 0) return 0;
        double db = 20 * Math.log10(amplitude);
        return Math.pow(Math.max(0, Math.min(1, (db + 84) / 84)), .7);
    }

    static int spectrogramColor(double amplitude, Color color) {
        double z = spectrogramIntensity(amplitude), white = Math.max(0, (z - .8) / .2) * .65;
        int r = (int) (color.getRed() * z + (255 - color.getRed()) * white);
        int g = (int) (color.getGreen() * z + (255 - color.getGreen()) * white);
        int b = (int) (color.getBlue() * z + (255 - color.getBlue()) * white);
        return new Color(r, g, b).getRGB();
    }

    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        float[][] data = snapshot();
        int w = getWidth() / 3, h = Math.max(30, getHeight() - 32);
        if (mode == 2
                && (history == null
                        || history.getWidth() != Math.max(1, w - 18)
                        || history.getHeight() != h * 3)) {
            history = new BufferedImage(Math.max(1, w - 18), h * 3, BufferedImage.TYPE_INT_RGB);
            column = 0;
        }
        for (int v = 0; v < 3; v++) {
            int x = v * w + 8, ww = w - 18;
            g.setColor(new Color(11, 17, 24));
            g.fillRoundRect(x, 4, ww, h, 8, 8);
            g.setColor(new Color(32, 46, 57));
            for (int j = 1; j < 4; j++) g.drawLine(x, 4 + h * j / 4, x + ww, 4 + h * j / 4);
            double mean = 0, peak = 0;
            for (float s : data[v]) {
                mean += s;
                peak = Math.max(peak, Math.abs(s));
            }
            mean /= 1024;
            g.setColor(colors[v]);
            if (mode == 0) {
                int py = 0;
                for (int i = 0; i < ww; i++) {
                    int at = i * 1023 / Math.max(1, ww - 1);
                    int y = 4 + h / 2 - (int) ((data[v][at] - mean) * h * .7);
                    y = Math.max(5, Math.min(h + 3, y));
                    if (i > 0) g.drawLine(x + i - 1, py, x + i, y);
                    py = y;
                }
            } else if (mode == 1 || mode == 2) {
                double[] bins = spectrum(data[v]);
                if (mode == 1) {
                    for (int b = 0; b < bins.length; b++) {
                        int bar = (int) (bins[b] * h);
                        g.fillRect(x + b * ww / 40, 4 + h - bar, Math.max(1, ww / 40 - 2), bar);
                    }
                } else {
                    for (int yy = 0; yy < h; yy++) {
                        int b = Math.min(39, (h - 1 - yy) * 40 / h);
                        history.setRGB(column, v * h + yy, spectrogramColor(bins[b], colors[v]));
                    }
                    int cw = history.getWidth();
                    g.drawImage(
                            history,
                            x,
                            4,
                            x + cw - column - 1,
                            4 + h,
                            column + 1,
                            v * h,
                            cw,
                            (v + 1) * h,
                            null);
                    g.drawImage(
                            history,
                            x + cw - column - 1,
                            4,
                            x + cw,
                            4 + h,
                            0,
                            v * h,
                            column + 1,
                            (v + 1) * h,
                            null);
                }
            } else if (mode == 3) {
                int px = 0, py = 0;
                for (int i = 0; i < 960; i += 2) {
                    int xx = x + ww / 2 + (int) ((data[v][i] - mean) * ww * .4),
                            yy = 4 + h / 2 + (int) ((data[v][i + 32] - mean) * h * .7);
                    if (i > 0) g.drawLine(px, py, xx, yy);
                    px = xx;
                    py = yy;
                }
            } else {
                for (int j = 0; j < 24; j++) {
                    g.setColor(peak > j / 24.0 ? colors[v] : new Color(30, 43, 52));
                    g.fillRect(
                            x + 8 + j * (ww - 16) / 24,
                            14,
                            Math.max(1, (ww - 16) / 24 - 2),
                            h - 20);
                }
            }
            g.setColor(colors[v]);
            g.drawString(labels[v], x, getHeight() - 9);
        }
        if (mode == 2) column = (column + 1) % history.getWidth();
        g.dispose();
    }
}
