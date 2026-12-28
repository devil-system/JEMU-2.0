/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks display scheduling when rendering waits on an external frame source.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.awt.*;
import java.awt.image.*;
import java.lang.reflect.*;
import java.util.*;
/** External frames must not stall guest execution waiting for Swing painting. */
public class DisplayExternalWaitTest {
    static class Screen extends Display {
        int waits;

        public boolean isShowing() {
            return true;
        }

        public void waitPainted() {
            waits++;
        }

        void setup() {
            setImageSize(new Dimension(384, 272), SCALE_1X2);
            imageRect = new Rectangle(0, 0, displayWidth, displayHeight);
            setCRTFilter(false);
            effects.vhsEffectEnabled = false;
        }
    }

    public static void main(String[] args) throws Exception {
        Settings.temporaryWrites(true);
        Screen s = new Screen();
        s.setup();
        BufferedImage input = new BufferedImage(256, 212, BufferedImage.TYPE_INT_RGB);
        int[] colors = new int[256 * 212];
        Arrays.fill(colors, 0x123456);
        input.setRGB(0, 0, 256, 212, colors, 0, 256);
        s.setExternalFrame(input);
        s.updateImage(true);
        if (s.waits != 0) throw new AssertionError("External frame waited for EDT");
        Arrays.fill(colors, 0xffffff);
        input.setRGB(0, 0, 256, 212, colors, 0, 256);
        Field f = Display.class.getDeclaredField("framePipeline");
        f.setAccessible(true);
        DisplayFramePipeline p = (DisplayFramePipeline) f.get(s);
        if (!p.awaitIdle(3000)) throw new AssertionError("Worker stalled");
        BufferedImage result = s.getImage();
        for (int y = 0; y < result.getHeight(); y++)
            for (int x = 0; x < result.getWidth(); x++)
                if ((result.getRGB(x, y) & 0xffffff) != 0x123456)
                    throw new AssertionError("External snapshot changed");
        s.setExternalFrame(null);
        s.updateImage(true);
        if (s.waits != 1) throw new AssertionError("Ordinary synchronous path changed");
        p.invalidate();
        System.out.println(
                "PASS external wait=true uses bounded snapshot worker; source mutation safe; ordinary wait path preserved");
        System.exit(0);
    }
}
