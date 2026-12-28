/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides Waveform Coordinates functionality for the wav2cpc tool.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.wav2cpc;

import java.awt.*;
import javax.swing.*;

final class WaveformCoordinates {
    private WaveformCoordinates() {}

    static int imageX(JLabel label, int x, int y, int timelineWidth) {
        Icon icon = label.getIcon();
        if (icon == null) return -1;
        Insets insets = label.getInsets();
        Rectangle
                view =
                        new Rectangle(
                                insets.left,
                                insets.top,
                                label.getWidth() - insets.left - insets.right,
                                label.getHeight() - insets.top - insets.bottom),
                image = new Rectangle(),
                text = new Rectangle();
        SwingUtilities.layoutCompoundLabel(
                label,
                label.getFontMetrics(label.getFont()),
                label.getText(),
                icon,
                label.getVerticalAlignment(),
                label.getHorizontalAlignment(),
                label.getVerticalTextPosition(),
                label.getHorizontalTextPosition(),
                view,
                image,
                text,
                label.getIconTextGap());
        if (image.width <= 0 || !image.contains(x, y) || !view.contains(x, y)) return -1;
        return Math.min(
                timelineWidth - 1, (int) ((long) (x - image.x) * timelineWidth / image.width));
    }
}
