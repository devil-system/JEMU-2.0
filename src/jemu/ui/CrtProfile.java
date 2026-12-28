/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Global monitor preferences, independent of the selected emulated computer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

/** Global monitor preferences, independent of the selected emulated computer. */
final class CrtProfile {
    boolean scanlines = true,
            mask = true,
            blur = false,
            bloom = false,
            curved = true,
            afterglow = true,
            skip = true,
            vhs = false;
    float scanline = .35f,
            bleed = .85f,
            blurAmount = .4f,
            brightness = 1.3f,
            contrast = 1.05f,
            curve = .05f,
            corners = .03f,
            decay = .18f;
    private static final String PREFIX = "VIDEO_CRT_";

    CrtProfile copy() {
        CrtProfile p = new CrtProfile();
        p.scanlines = scanlines;
        p.mask = mask;
        p.blur = blur;
        p.bloom = bloom;
        p.curved = curved;
        p.afterglow = afterglow;
        p.skip = skip;
        p.vhs = vhs;
        p.scanline = scanline;
        p.bleed = bleed;
        p.blurAmount = blurAmount;
        p.brightness = brightness;
        p.contrast = contrast;
        p.curve = curve;
        p.corners = corners;
        p.decay = decay;
        return p;
    }

    static CrtProfile soft() {
        CrtProfile p = new CrtProfile();
        p.scanline = .22f;
        p.bleed = .95f;
        p.brightness = 1.15f;
        p.curve = .025f;
        p.decay = .1f;
        return p;
    }

    static CrtProfile sharp() {
        CrtProfile p = new CrtProfile();
        p.scanline = .2f;
        p.mask = false;
        p.curved = false;
        p.afterglow = false;
        p.brightness = 1.1f;
        p.contrast = 1;
        return p;
    }

    static CrtProfile load() {
        CrtProfile p = new CrtProfile();
        p.scanlines = flag("SCANLINES", p.scanlines);
        p.mask = flag("MASK", p.mask);
        p.blur = flag("BLUR", p.blur);
        p.bloom = flag("BLOOM", p.bloom);
        p.curved = flag("CURVED", p.curved);
        p.afterglow = flag("AFTERGLOW", p.afterglow);
        p.skip = flag("SKIP", p.skip);
        p.vhs = flag("VHS", false);
        p.scanline = number("SCANLINE", p.scanline, 0, .8f);
        p.bleed = number("BLEED", p.bleed, 0, 1);
        p.blurAmount = number("BLUR_AMOUNT", p.blurAmount, 0, 1);
        p.brightness = number("BRIGHTNESS", p.brightness, .5f, 1.8f);
        p.contrast = number("CONTRAST", p.contrast, .5f, 1.5f);
        p.curve = number("CURVE", p.curve, 0, .12f);
        p.corners = number("CORNERS", p.corners, 0, .1f);
        p.decay = number("DECAY", p.decay, 0, .8f);
        return p;
    }

    private static boolean flag(String key, boolean fallback) {
        String s = Settings.get(PREFIX + key, "");
        return s.equals("true") ? true : s.equals("false") ? false : fallback;
    }

    private static float number(String key, float fallback, float min, float max) {
        try {
            float n = Float.parseFloat(Settings.get(PREFIX + key, Float.toString(fallback)));
            return Float.isFinite(n) ? Math.max(min, Math.min(max, n)) : fallback;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    void save() {
        String[] flags = {
            "SCANLINES", "MASK", "BLUR", "BLOOM", "CURVED", "AFTERGLOW", "SKIP", "VHS"
        };
        boolean[] bools = {scanlines, mask, blur, bloom, curved, afterglow, skip, vhs};
        for (int i = 0; i < flags.length; i++)
            Settings.set(PREFIX + flags[i], Boolean.toString(bools[i]));
        String[] names = {
            "SCANLINE",
            "BLEED",
            "BLUR_AMOUNT",
            "BRIGHTNESS",
            "CONTRAST",
            "CURVE",
            "CORNERS",
            "DECAY"
        };
        float[] values = {scanline, bleed, blurAmount, brightness, contrast, curve, corners, decay};
        for (int i = 0; i < names.length; i++)
            Settings.set(PREFIX + names[i], Float.toString(values[i]));
    }

    void apply(DisplayEffects fx) {
        synchronized (fx) {
            fx.scanlines = scanlines;
            fx.rgbMask = mask;
            fx.palBlurEnabled = blur;
            fx.bloomEnabled = bloom;
            fx.curvatureEnabled = curved;
            fx.phosphorEnabled = afterglow && decay > 0;
            fx.crtFrameSkipEnabled = skip;
            fx.scanlineIntensity = scanline;
            fx.phosphorBleed = bleed;
            fx.palBlur = blurAmount;
            fx.brightness = brightness;
            fx.contrast = contrast;
            fx.curvature = curve;
            fx.cornerRadiusFactor = corners;
            fx.phosphorDecay = decay;
            fx.refreshCRTParameters();
        }
    }

    static CrtProfile capture(DisplayEffects fx, boolean vhs) {
        synchronized (fx) {
            CrtProfile p = new CrtProfile();
            p.scanlines = fx.scanlines;
            p.mask = fx.rgbMask;
            p.blur = fx.palBlurEnabled;
            p.bloom = fx.bloomEnabled;
            p.curved = fx.curvatureEnabled;
            p.afterglow = fx.phosphorEnabled;
            p.skip = fx.crtFrameSkipEnabled;
            p.vhs = vhs;
            p.scanline = fx.scanlineIntensity;
            p.bleed = fx.phosphorBleed;
            p.blurAmount = fx.palBlur;
            p.brightness = fx.brightness;
            p.contrast = fx.contrast;
            p.curve = fx.curvature;
            p.corners = fx.cornerRadiusFactor;
            p.decay = fx.phosphorDecay;
            return p;
        }
    }
}
