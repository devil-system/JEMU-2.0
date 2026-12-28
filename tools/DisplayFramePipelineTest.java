/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks frame-pipeline pixel results, buffer ownership and worker lifecycle.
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
import javax.swing.*;

/** Pixel parity plus buffer ownership, bounded-latency and lifecycle checks. */
public final class DisplayFramePipelineTest {
    static class Screen extends Display {
        @Override
        public boolean isShowing() {
            return true;
        }

        void size(int w, int h, Dimension scale) {
            setImageSize(new Dimension(w, h), scale);
            imageRect = new Rectangle(0, 0, displayWidth, displayHeight);
        }

        void sync() {
            overlay.render();
            renderToDisplayBuffer();
            if (effects.crtFilterEnabled) effects.applyCRTFilter();
            if (effects.vhsEffectEnabled) effects.applyVHSEffectOptimized();
            displayRaster.setDataElements(0, 0, displayWidth, displayHeight, displayPixels);
        }
    }

    static DisplayFramePipeline pipeline(Screen s) throws Exception {
        Field f = Display.class.getDeclaredField("framePipeline");
        f.setAccessible(true);
        return (DisplayFramePipeline) f.get(s);
    }

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static int[] rgb(BufferedImage b) {
        return b.getRGB(0, 0, b.getWidth(), b.getHeight(), null, 0, b.getWidth());
    }

    static void fill(Screen s, int seed) {
        Random r = new Random(seed);
        for (int i = 0; i < s.pixels.length; i++) s.pixels[i] = r.nextInt() | 0xff000000;
    }

    static void compare(Screen sync, Screen async, String label) throws Exception {
        sync.sync();
        async.updateImage(false);
        check(pipeline(async).awaitIdle(10000), label + " worker completed");
        check(Arrays.equals(rgb(sync.getImage()), rgb(async.getImage())), label + " pixel parity");
    }

    static void controls(Screen s, boolean crt) {
        s.setCRTFilter(crt);
        s.setCRTFrameSkipEnabled(false);
        s.setPhosphorEnabled(false);
        s.setPALBlur(true);
        s.setBloom(true);
    }

    public static void main(String[] args) throws Exception {
        Settings.temporaryWrites(true);
        if ("false".equalsIgnoreCase(System.getProperty("jemu.display.async"))) {
            Screen a = new Screen(), b = new Screen();
            for (Screen s : new Screen[] {a, b}) {
                s.size(320, 200, Display.SCALE_2);
                controls(s, true);
                fill(s, 17);
            }
            a.sync();
            b.updateImage(false);
            check(
                    Arrays.equals(rgb(a.getImage()), rgb(b.getImage())),
                    "synchronous property fallback parity");
            check(
                    b.getImageProcessingStatistics().contains("submitted=0"),
                    "disabled worker never submitted");
            System.out.println("PASS synchronous property fallback and no worker submission");
            System.exit(0);
        }
        for (int variant = 0; variant < 8; variant++) {
            Screen a = new Screen(), b = new Screen();
            for (Screen s : new Screen[] {a, b}) {
                s.size(variant == 3 ? 1280 : 320, variant == 3 ? 600 : 200, Display.SCALE_2);
                if (variant == 1) s.useFakeBorder = true;
                if (variant == 2) {
                    s.useFakeBorder = true;
                    s.sourceRect = new Rectangle(5, 7, 301, 181);
                }
                if (variant == 4) s.sourceRect = new Rectangle(3, 5, 310, 190);
                controls(s, variant >= 5);
                fill(s, 42);
                if (variant == 6) {
                    BufferedImage ex = new BufferedImage(243, 173, BufferedImage.TYPE_INT_RGB);
                    ex.setRGB(0, 0, 243, 173, s.pixels, 0, 243);
                    s.setExternalFrame(ex);
                }
            }
            if (variant == 7) {
                a.effects.vhsEffectEnabled = b.effects.vhsEffectEnabled = true;
                Field random = DisplayEffects.class.getDeclaredField("vhsRandom");
                random.setAccessible(true);
                ((Random) random.get(a.effects)).setSeed(123);
                Field workerEffects = DisplayFramePipeline.class.getDeclaredField("effects");
                workerEffects.setAccessible(true);
                ((Random) random.get(workerEffects.get(pipeline(b)))).setSeed(123);
            }
            compare(a, b, "scaling/effects variant " + variant);
            pipeline(a).invalidate();
            pipeline(b).invalidate();
        }
        Screen screen = new Screen();
        screen.size(320, 200, Display.SCALE_2);
        controls(screen, false);
        Arrays.fill(screen.pixels, 0x123456);
        screen.updateImage(false);
        Arrays.fill(screen.pixels, 0xfedcba);
        check(pipeline(screen).awaitIdle(10000), "snapshot completion");
        for (int c : rgb(screen.getImage()))
            check((c & 0xffffff) == 0x123456, "worker must not read live guest buffer");
        BufferedImage screenshot = screen.getImage();
        for (int i = 0; i < 200; i++) {
            Arrays.fill(screen.pixels, i);
            screen.updateImage(false);
        }
        check(pipeline(screen).awaitIdle(10000), "burst completion");
        for (int c : rgb(screen.getImage()))
            check((c & 0xffffff) == 199, "latest burst frame survives coalescing");
        for (int c : rgb(screenshot))
            check((c & 0xffffff) == 0x123456, "screenshot remains immutable after later frames");
        screen.setCRTFilter(true);
        screen.setCRTFrameSkipEnabled(false);
        screen.setPhosphorEnabled(false);
        fill(screen, 7);
        screen.updateImage(false);
        screen.size(256, 192, Display.SCALE_2);
        controls(screen, false);
        Arrays.fill(screen.pixels, 0x445566);
        screen.updateImage(false);
        check(pipeline(screen).awaitIdle(10000), "resize completion");
        check(screen.getImage().getWidth() == screen.displayWidth, "new geometry published");
        for (int c : rgb(screen.getImage()))
            check((c & 0xffffff) == 0x445566, "old machine frame cannot overwrite new geometry");
        screen.setCRTFilter(true);
        screen.setCRTFrameSkipEnabled(false);
        screen.setPhosphorEnabled(true);
        screen.setPhosphorDecay(.5f);
        screen.setCurvatureEnabled(false);
        screen.setScanlines(false);
        screen.setRGBMask(false);
        screen.setPALBlur(false);
        screen.setBloom(false);
        Arrays.fill(screen.pixels, 0xffffff);
        screen.updateImage(false);
        check(pipeline(screen).awaitIdle(10000), "phosphor first frame");
        Thread.sleep(10);
        Arrays.fill(screen.pixels, 0);
        screen.updateImage(false);
        check(pipeline(screen).awaitIdle(10000), "phosphor second frame");
        int glow = screen.getImage().getRGB(200, 100) & 255;
        check(glow > 0 && glow < 255, "afterglow retained across different output buffers");
        Thread.sleep(10);
        screen.updateImage(false);
        check(pipeline(screen).awaitIdle(10000), "phosphor third frame");
        int faded = screen.getImage().getRGB(200, 100) & 255;
        check(faded > 0 && faded < glow, "afterglow decays across buffer rotation");
        pipeline(screen).invalidate();
        check(pipeline(screen).frontImage() == null, "detach clears front buffer");
        // Synchronous wait callers still complete on the EDT without deadlock.
        SwingUtilities.invokeAndWait(() -> screen.updateImage(true));
        System.out.println(
                "PASS scaling/crop/border/downscale/external+CRT/VHS parity, phosphor buffer rotation, input/output ownership, latest-frame burst, resize invalidation and synchronous EDT path");
        Thread.sleep(1500);
        for (Thread t : Thread.getAllStackTraces().keySet())
            check(
                    !t.isAlive() || !t.getName().equals("JEMU display processing"),
                    "idle workers terminate");
        System.out.println("PASS idle display workers terminate");
        System.exit(0);
    }
}
