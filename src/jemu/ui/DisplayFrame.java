/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Carries an owned frame snapshot between rendering and presentation stages.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.awt.*;
import java.awt.image.*;

/** Worker-owned image buffers and the same scaling rules as Display. */
final class DisplayFrame {
    int[] pixels, displayPixels, tempBuffer;
    int imageWidth, imageHeight, displayWidth, displayHeight;
    int scaleWidth, scaleHeight, downscaleFactor, borderColor;
    Dimension scale;
    Rectangle sourceRect;
    boolean useFakeBorder, useScaledDisplay, downscaled, stretchToScale;
    BufferedImage externalFrame, displayImage;
    long generation, timestamp;

    void capture(Display source, BufferedImage external, long generation) {
        this.generation = generation;
        timestamp = System.nanoTime();
        imageWidth = external == null ? source.imageWidth : external.getWidth();
        imageHeight = external == null ? source.imageHeight : external.getHeight();
        int size = imageWidth * imageHeight;
        if (pixels == null || pixels.length != size) pixels = new int[size];
        if (external == null) {
            System.arraycopy(source.pixels, 0, pixels, 0, size);
            externalFrame = null;
        } else {
            external.getRGB(0, 0, imageWidth, imageHeight, pixels, 0, imageWidth);
            // BufferedImage owns a separate snapshot, never the producer image.
            if (externalFrame == null
                    || externalFrame.getWidth() != imageWidth
                    || externalFrame.getHeight() != imageHeight)
                externalFrame =
                        new BufferedImage(imageWidth, imageHeight, BufferedImage.TYPE_INT_RGB);
            externalFrame.getRaster().setDataElements(0, 0, imageWidth, imageHeight, pixels);
        }
        geometry(source);
    }

    /** The synchronous fallback shares the scaler without copying its input. */
    void bind(Display source, BufferedImage external) {
        pixels = source.pixels;
        imageWidth = source.imageWidth;
        imageHeight = source.imageHeight;
        displayPixels = source.displayPixels;
        tempBuffer = source.tempBuffer;
        displayImage = source.displayImage;
        externalFrame = external;
        geometry(source);
    }

    private void geometry(Display source) {
        displayWidth = source.displayWidth;
        displayHeight = source.displayHeight;
        scaleWidth = source.scaleWidth;
        scaleHeight = source.scaleHeight;
        scale = new Dimension(source.scale);
        sourceRect = source.sourceRect == null ? null : new Rectangle(source.sourceRect);
        useFakeBorder = source.useFakeBorder;
        useScaledDisplay = source.useScaledDisplay;
        downscaled = source.downscaled;
        downscaleFactor = source.downscaleFactor;
        stretchToScale = source.stretchToScale;
        borderColor = source.borderColor;
    }

    void prepareOutput() {
        if (displayImage == null
                || displayImage.getWidth() != displayWidth
                || displayImage.getHeight() != displayHeight) {
            displayImage =
                    new BufferedImage(displayWidth, displayHeight, BufferedImage.TYPE_INT_RGB);
            displayPixels = ((DataBufferInt) displayImage.getRaster().getDataBuffer()).getData();
            tempBuffer = new int[displayPixels.length];
        }
    }

    private int[] columns;
    private int columnsX, columnsWidth, columnsDest, columnsLimit;

    private void prepareColumns(int x, int width, int dest) {
        if (columns != null
                && columnsX == x
                && columnsWidth == width
                && columnsDest == dest
                && columnsLimit == imageWidth) return;
        if (columns == null || columns.length != dest) columns = new int[dest];
        for (int i = 0; i < dest; i++) columns[i] = clamp(x + i * width / dest, 0, imageWidth - 1);
        columnsX = x;
        columnsWidth = width;
        columnsDest = dest;
        columnsLimit = imageWidth;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    protected void renderToDisplayBuffer() {
        BufferedImage frame = externalFrame;
        if (frame != null) {
            Graphics2D g = displayImage.createGraphics();
            g.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(frame, 0, 0, displayWidth, displayHeight, null);
            g.dispose();
            // Worker images already use displayPixels as their raster.
            if (((DataBufferInt) displayImage.getRaster().getDataBuffer()).getData()
                    != displayPixels)
                displayImage.getRGB(
                        0, 0, displayWidth, displayHeight, displayPixels, 0, displayWidth);
            return;
        }

        if (useFakeBorder || useScaledDisplay) {
            renderWithFakeBorder(borderColor);
        } else {
            renderWithoutFakeBorder();
        }
    }

    private int sampleBilinear(
            int[] srcPixels, int srcWidth, int srcHeight, float srcXf, float srcYf) {
        int x0 = (int) srcXf;
        int y0 = (int) srcYf;
        int x1 = x0 + 1;
        int y1 = y0 + 1;

        if (x0 < 0) {
            x0 = 0;
        }
        if (y0 < 0) {
            y0 = 0;
        }
        if (x1 >= srcWidth) {
            x1 = srcWidth - 1;
        }
        if (y1 >= srcHeight) {
            y1 = srcHeight - 1;
        }

        int ifx = (int) ((srcXf - x0) * 256);
        int ify = (int) ((srcYf - y0) * 256);
        if (ifx < 0) {
            ifx = 0;
        }
        if (ify < 0) {
            ify = 0;
        }
        int ifx_inv = 256 - ifx;
        int ify_inv = 256 - ify;

        int w00 = ifx_inv * ify_inv;
        int w10 = ifx * ify_inv;
        int w01 = ifx_inv * ify;
        int w11 = ifx * ify;

        int c00 = srcPixels[y0 * srcWidth + x0];
        int c10 = srcPixels[y0 * srcWidth + x1];
        int c01 = srcPixels[y1 * srcWidth + x0];
        int c11 = srcPixels[y1 * srcWidth + x1];

        int r =
                (((c00 >> 16) & 0xFF) * w00
                                + ((c10 >> 16) & 0xFF) * w10
                                + ((c01 >> 16) & 0xFF) * w01
                                + ((c11 >> 16) & 0xFF) * w11)
                        >> 16;
        int g =
                (((c00 >> 8) & 0xFF) * w00
                                + ((c10 >> 8) & 0xFF) * w10
                                + ((c01 >> 8) & 0xFF) * w01
                                + ((c11 >> 8) & 0xFF) * w11)
                        >> 16;
        int b =
                ((c00 & 0xFF) * w00 + (c10 & 0xFF) * w10 + (c01 & 0xFF) * w01 + (c11 & 0xFF) * w11)
                        >> 16;

        if (r > 255) {
            r = 255;
        }
        if (g > 255) {
            g = 255;
        }
        if (b > 255) {
            b = 255;
        }

        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    protected void renderWithFakeBorder(int borderColor) {
        java.util.Arrays.fill(displayPixels, borderColor);

        int srcX, srcY, srcW, srcH, destW, destH;

        if (sourceRect != null) {
            srcX = sourceRect.x;
            srcY = sourceRect.y;
            srcW = sourceRect.width;
            srcH = sourceRect.height;
        } else {
            srcX = srcY = 0;
            srcW = imageWidth;
            srcH = imageHeight;
        }

        destW = stretchToScale ? scaleWidth : srcW * scale.width;
        destH = stretchToScale ? scaleHeight : srcH * scale.height;

        if (downscaled && downscaleFactor > 1) {
            destW /= downscaleFactor;
            destH /= downscaleFactor;
        }

        destW = Math.min(destW, displayWidth);
        destH = Math.min(destH, displayHeight);

        int offsetX = (displayWidth - destW) / 2;
        int offsetY = (displayHeight - destH) / 2;

        if (downscaled) {
            if (exactSamples(
                    srcX, srcY, srcW, srcH, destW, destH, offsetY * displayWidth + offsetX)) return;
            float xRatio = (float) srcW / destW;
            float yRatio = (float) srcH / destH;

            for (int dy = 0; dy < destH; dy++) {
                int destY = offsetY + dy;
                if (destY < 0 || destY >= displayHeight) {
                    continue;
                }
                float srcYf = srcY + dy * yRatio;
                int destRowStart = destY * displayWidth;

                for (int dx = 0; dx < destW; dx++) {
                    int destX = offsetX + dx;
                    if (destX < 0 || destX >= displayWidth) {
                        continue;
                    }
                    displayPixels[destRowStart + destX] =
                            sampleBilinear(
                                    pixels, imageWidth, imageHeight, srcX + dx * xRatio, srcYf);
                }
            }
        } else {
            prepareColumns(srcX, srcW, destW);
            int previousLine = -1;
            for (int dy = 0; dy < destH; dy++) {
                int destY = offsetY + dy;
                if (destY < 0 || destY >= displayHeight) {
                    continue;
                }
                int srcLine = clamp(srcY + (dy * srcH / destH), 0, imageHeight - 1);
                int destRowStart = destY * displayWidth;
                int target = destRowStart + offsetX;
                if (srcLine == previousLine) {
                    System.arraycopy(
                            displayPixels, target - displayWidth, displayPixels, target, destW);
                    continue;
                }
                previousLine = srcLine;
                if (srcW == destW && srcX >= 0 && srcX + srcW <= imageWidth) {
                    System.arraycopy(
                            pixels, srcLine * imageWidth + srcX, displayPixels, target, destW);
                    continue;
                }
                int srcRowStart = imageWidth * srcLine;

                for (int dx = 0; dx < destW; dx++) {
                    int destX = offsetX + dx;
                    if (destX < 0 || destX >= displayWidth) {
                        continue;
                    }
                    int srcCol = columns[dx];
                    displayPixels[destRowStart + destX] = pixels[srcRowStart + srcCol];
                }
            }
        }
    }

    // A doubled raster may have been reduced to its original resolution.
    // At integer sample positions the bilinear filter only forces opaque alpha.
    private boolean exactSamples(int x, int y, int w, int h, int dw, int dh, int dst) {
        if (dw <= 0
                || dh <= 0
                || w % dw != 0
                || h % dh != 0
                || x < 0
                || y < 0
                || w <= 0
                || h <= 0
                || x + w > imageWidth
                || y + h > imageHeight) return false;
        int step = w / dw, stride = (h / dh) * imageWidth;
        for (int row = 0, src = y * imageWidth + x;
                row < dh;
                row++, src += stride, dst += displayWidth) {
            if (step == 1) {
                for (int i = 0; i < dw; i++) displayPixels[dst + i] = pixels[src + i] | 0xff000000;
            } else {
                for (int i = 0; i < dw; i++)
                    displayPixels[dst + i] = pixels[src + i * step] | 0xff000000;
            }
        }
        return true;
    }

    protected void renderWithoutFakeBorder() {
        int srcX, srcY, srcW, srcH;
        if (sourceRect != null) {
            srcX = sourceRect.x;
            srcY = sourceRect.y;
            srcW = sourceRect.width;
            srcH = sourceRect.height;
        } else {
            srcX = srcY = 0;
            srcW = imageWidth;
            srcH = imageHeight;
        }

        int destW = displayWidth;
        int destH = displayHeight;

        if (downscaled) {
            if (exactSamples(srcX, srcY, srcW, srcH, destW, destH, 0)) return;
            float xRatio = (float) srcW / destW;
            float yRatio = (float) srcH / destH;
            for (int dy = 0; dy < destH; dy++) {
                float srcYf = srcY + dy * yRatio;
                int destRowStart = dy * displayWidth;
                for (int dx = 0; dx < destW; dx++) {
                    displayPixels[destRowStart + dx] =
                            sampleBilinear(
                                    pixels, imageWidth, imageHeight, srcX + dx * xRatio, srcYf);
                }
            }
        } else {
            if (srcW == destW
                    && srcH == destH
                    && srcX >= 0
                    && srcY >= 0
                    && srcX + srcW <= imageWidth
                    && srcY + srcH <= imageHeight) {
                if (srcX == 0 && srcY == 0 && srcW == imageWidth && destW == displayWidth) {
                    System.arraycopy(
                            pixels,
                            0,
                            displayPixels,
                            0,
                            Math.min(displayPixels.length, pixels.length));
                } else {
                    int srcOff = srcY * imageWidth + srcX;
                    int dstOff = 0;
                    for (int dy = 0; dy < destH; dy++) {
                        System.arraycopy(pixels, srcOff, displayPixels, dstOff, destW);
                        srcOff += imageWidth;
                        dstOff += displayWidth;
                    }
                }
                return;
            }

            prepareColumns(srcX, srcW, destW);
            int previousLine = -1;
            for (int dy = 0; dy < destH; dy++) {
                int srcLine = clamp(srcY + (dy * srcH / destH), 0, imageHeight - 1);
                int destRowStart = dy * displayWidth;
                int target = destRowStart;
                if (srcLine == previousLine) {
                    System.arraycopy(
                            displayPixels, target - displayWidth, displayPixels, target, destW);
                    continue;
                }
                previousLine = srcLine;
                if (srcW == destW && srcX >= 0 && srcX + srcW <= imageWidth) {
                    System.arraycopy(
                            pixels, srcLine * imageWidth + srcX, displayPixels, target, destW);
                    continue;
                }
                int srcRowStart = imageWidth * srcLine;
                for (int dx = 0; dx < destW; dx++) {
                    int srcCol = columns[dx];
                    displayPixels[destRowStart + dx] = pixels[srcRowStart + srcCol];
                }
            }
        }
    }
}
