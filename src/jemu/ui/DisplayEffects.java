/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides Display Effects behavior in the emulator user interface.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.util.Random;

/**
 * DisplayEffects - EnthÃ¤lt alle CRT- und VHS-Effekte fÃ¼r das Display. Wird von Display.java
 * verwendet.
 */
public class DisplayEffects {

    // =====================================================================
    // ===  ALLE EFFEKT-BOOLEANS UND PARAMETER                           ===
    // =====================================================================
    protected volatile boolean crtFilterEnabled = false;

    protected boolean crtFrameSkipEnabled = true;
    protected int frameSkipCounter = 0;

    protected boolean scanlines = true;
    protected boolean rgbMask = true;
    protected boolean palBlurEnabled = false;
    protected boolean bloomEnabled = false;
    protected boolean curvatureEnabled = true;
    protected boolean phosphorEnabled = false;

    protected float scanlineIntensity = 0.35f;
    protected float phosphorBleed = 0.85f;
    protected float palBlur = 0.4f;
    protected float brightness = 1.3f;
    protected float contrast = 1.05f;
    protected float curvature = 0.05f;
    protected float cornerRadiusFactor = 0.03f;

    // Remaining signal after 20 ms (one 50 Hz frame), not after each rendered frame.
    protected float phosphorDecay = 0.18f;
    protected float phosphorMinimum = 0.02f;

    // --- VHS Effekt ---
    protected volatile boolean vhsEffectEnabled = false;

    protected boolean vhsRGBShiftEnabled = true;
    protected int vhsRGBShiftAmount = 2;

    protected boolean vhsTrackingEnabled = true;
    protected float vhsTrackingIntensity = 0.01f;
    protected int vhsTrackingLines = 6;

    protected boolean vhsJitterEnabled = false;
    protected int vhsJitterAmount = 2;

    protected boolean vhsNoiseEnabled = true;
    protected float vhsNoiseIntensity = 0.025f;

    protected boolean vhsHeadSwitchEnabled = true;
    protected int vhsHeadSwitchHeight = 15;
    protected int vhsHeadSwitchShift = 4;

    protected boolean vhsDesatEnabled = true;
    protected float vhsDesaturation = 0.025f;

    protected boolean vhsFlickerEnabled = true;
    protected float vhsFlickerIntensity = 0.02f;

    protected boolean vhsRollingBarEnabled = true;
    protected int vhsRollingBarHeight = 80;
    protected float vhsRollingBarSpeed = 2.5f;
    protected float vhsRollingBarIntensity = 0.05f;

    // =====================================================================
    // ===  PHOSPHOR MODUS                                                ===
    // =====================================================================
    public enum PhosphorMode {
        OFF,
        FAST,
        NORMAL,
        SLOW,
        VERY_SLOW
    }

    protected PhosphorMode phosphorMode = PhosphorMode.NORMAL;

    // =====================================================================
    // ===  LOOKUP TABLES                                                 ===
    // =====================================================================
    private int[] brightnessLUT = new int[256];
    private float[][] rgbMaskPattern;
    private int[][] rgbMaskFactorsLUT;
    private int[] scanlineFactors;

    // =====================================================================
    // ===  CURVATURE MAP                                                 ===
    // =====================================================================
    private int[] curvatureMapX;
    private int[] curvatureMapY;
    private byte[] curvatureAlpha;
    private boolean curvatureMapValid = false;
    private float lastCurvature = -1f;
    private float lastCornerRadius = -1f;
    private int lastCurvatureWidth = 0;
    private int lastCurvatureHeight = 0;

    // =====================================================================
    // ===  PHOSPHOR BUFFER                                               ===
    // =====================================================================
    private final java.util.function.LongSupplier phosphorClock;
    private long lastPhosphorNanos;
    private boolean phosphorClockStarted;
    protected float[] phosphorBuffer;
    protected int[] previousFrame;

    // =====================================================================
    // ===  VHS INTERNE VARIABLEN                                         ===
    // =====================================================================
    private final Random vhsRandom = new Random();
    private long vhsFrameCounter = 0;
    private float vhsRollingBarY = 0;

    private int[] vhsTempLine;
    private int[] vhsRGBShiftBuffer;
    private int[] vhsLineShift;
    private int[] vhsLineFlicker;
    private int[] vhsLineBarAdd;

    // =====================================================================
    // ===  SHARED BUFFER (wird von Display gesetzt)                      ===
    // =====================================================================
    protected int[] displayPixels;
    protected int[] tempBuffer;
    protected int displayWidth;
    protected int displayHeight;

    // =====================================================================
    // ===  KONSTRUKTOR                                                   ===
    // =====================================================================
    private long resetVersion, vhsResetVersion;
    private long sourceVhsResetVersion = Long.MIN_VALUE;
    private long sourceResetVersion = Long.MIN_VALUE;

    /** Copy controls only: histories and lookup tables belong to the worker. */
    void copySettingsFrom(DisplayEffects source) {
        synchronized (source) {
            boolean changed =
                    crtFilterEnabled != source.crtFilterEnabled
                            || crtFrameSkipEnabled != source.crtFrameSkipEnabled
                            || scanlines != source.scanlines
                            || rgbMask != source.rgbMask
                            || palBlurEnabled != source.palBlurEnabled
                            || bloomEnabled != source.bloomEnabled
                            || curvatureEnabled != source.curvatureEnabled
                            || phosphorEnabled != source.phosphorEnabled
                            || scanlineIntensity != source.scanlineIntensity
                            || phosphorBleed != source.phosphorBleed
                            || palBlur != source.palBlur
                            || brightness != source.brightness
                            || contrast != source.contrast
                            || curvature != source.curvature
                            || cornerRadiusFactor != source.cornerRadiusFactor
                            || phosphorDecay != source.phosphorDecay
                            || phosphorMinimum != source.phosphorMinimum
                            || vhsEffectEnabled != source.vhsEffectEnabled
                            || vhsRGBShiftEnabled != source.vhsRGBShiftEnabled
                            || vhsRGBShiftAmount != source.vhsRGBShiftAmount
                            || vhsTrackingEnabled != source.vhsTrackingEnabled
                            || vhsTrackingIntensity != source.vhsTrackingIntensity
                            || vhsTrackingLines != source.vhsTrackingLines
                            || vhsJitterEnabled != source.vhsJitterEnabled
                            || vhsJitterAmount != source.vhsJitterAmount
                            || vhsNoiseEnabled != source.vhsNoiseEnabled
                            || vhsNoiseIntensity != source.vhsNoiseIntensity
                            || vhsHeadSwitchEnabled != source.vhsHeadSwitchEnabled
                            || vhsHeadSwitchHeight != source.vhsHeadSwitchHeight
                            || vhsHeadSwitchShift != source.vhsHeadSwitchShift
                            || vhsDesatEnabled != source.vhsDesatEnabled
                            || vhsDesaturation != source.vhsDesaturation
                            || vhsFlickerEnabled != source.vhsFlickerEnabled
                            || vhsFlickerIntensity != source.vhsFlickerIntensity
                            || vhsRollingBarEnabled != source.vhsRollingBarEnabled
                            || vhsRollingBarHeight != source.vhsRollingBarHeight
                            || vhsRollingBarSpeed != source.vhsRollingBarSpeed
                            || vhsRollingBarIntensity != source.vhsRollingBarIntensity
                            || phosphorMode != source.phosphorMode;
            if (!changed
                    && sourceResetVersion == source.resetVersion
                    && sourceVhsResetVersion == source.vhsResetVersion) return;
            crtFilterEnabled = source.crtFilterEnabled;
            crtFrameSkipEnabled = source.crtFrameSkipEnabled;
            scanlines = source.scanlines;
            rgbMask = source.rgbMask;
            palBlurEnabled = source.palBlurEnabled;
            bloomEnabled = source.bloomEnabled;
            curvatureEnabled = source.curvatureEnabled;
            phosphorEnabled = source.phosphorEnabled;
            scanlineIntensity = source.scanlineIntensity;
            phosphorBleed = source.phosphorBleed;
            palBlur = source.palBlur;
            brightness = source.brightness;
            contrast = source.contrast;
            curvature = source.curvature;
            cornerRadiusFactor = source.cornerRadiusFactor;
            phosphorDecay = source.phosphorDecay;
            phosphorMinimum = source.phosphorMinimum;
            vhsEffectEnabled = source.vhsEffectEnabled;
            vhsRGBShiftEnabled = source.vhsRGBShiftEnabled;
            vhsRGBShiftAmount = source.vhsRGBShiftAmount;
            vhsTrackingEnabled = source.vhsTrackingEnabled;
            vhsTrackingIntensity = source.vhsTrackingIntensity;
            vhsTrackingLines = source.vhsTrackingLines;
            vhsJitterEnabled = source.vhsJitterEnabled;
            vhsJitterAmount = source.vhsJitterAmount;
            vhsNoiseEnabled = source.vhsNoiseEnabled;
            vhsNoiseIntensity = source.vhsNoiseIntensity;
            vhsHeadSwitchEnabled = source.vhsHeadSwitchEnabled;
            vhsHeadSwitchHeight = source.vhsHeadSwitchHeight;
            vhsHeadSwitchShift = source.vhsHeadSwitchShift;
            vhsDesatEnabled = source.vhsDesatEnabled;
            vhsDesaturation = source.vhsDesaturation;
            vhsFlickerEnabled = source.vhsFlickerEnabled;
            vhsFlickerIntensity = source.vhsFlickerIntensity;
            vhsRollingBarEnabled = source.vhsRollingBarEnabled;
            vhsRollingBarHeight = source.vhsRollingBarHeight;
            vhsRollingBarSpeed = source.vhsRollingBarSpeed;
            vhsRollingBarIntensity = source.vhsRollingBarIntensity;
            phosphorMode = source.phosphorMode;
            sourceResetVersion = source.resetVersion;
            if (sourceVhsResetVersion != source.vhsResetVersion) {
                resetVHS();
                sourceVhsResetVersion = source.vhsResetVersion;
            }
            refreshCRTParameters();
        }
    }

    public DisplayEffects() {
        this(System::nanoTime);
    }

    DisplayEffects(java.util.function.LongSupplier phosphorClock) {
        this.phosphorClock = java.util.Objects.requireNonNull(phosphorClock);
        initCRTLookupTables();
        setPhosphorMode(PhosphorMode.NORMAL);
    }

    // =====================================================================
    // ===  BUFFER INITIALISIERUNG (wird von Display aufgerufen)          ===
    // =====================================================================

    /**
     * Initialisiert alle internen Puffer fÃ¼r die gegebene Display-GrÃ¶ÃŸe. Muss aufgerufen werden
     * wenn sich die Display-GrÃ¶ÃŸe Ã¤ndert.
     */
    public synchronized void initBuffers(
            int displayWidth, int displayHeight, int[] displayPixels, int[] tempBuffer) {
        this.displayWidth = displayWidth;
        this.displayHeight = displayHeight;
        this.displayPixels = displayPixels;
        this.tempBuffer = tempBuffer;

        int totalPixels = displayWidth * displayHeight;

        phosphorClockStarted = false;
        phosphorBuffer = new float[totalPixels * 3];
        previousFrame = new int[totalPixels];

        vhsTempLine = new int[displayWidth];
        vhsRGBShiftBuffer = new int[totalPixels];
        vhsLineShift = new int[displayHeight];
        vhsLineFlicker = new int[displayHeight];
        vhsLineBarAdd = new int[displayHeight];

        for (int i = 0; i < totalPixels; i++) {
            previousFrame[i] = 0xFF000000;
        }

        updateScanlineFactors();
        invalidateCurvatureMap();
    }

    /**
     * Aktualisiert die Referenzen auf die geteilten Pixel-Puffer. Muss aufgerufen werden wenn
     * Display neue Puffer erstellt.
     */
    public synchronized void updateBufferReferences(int[] displayPixels, int[] tempBuffer) {
        this.displayPixels = displayPixels;
        this.tempBuffer = tempBuffer;
    }

    // =====================================================================
    // ===  CRT LOOKUP TABLES                                             ===
    // =====================================================================
    private void initCRTLookupTables() {
        updateBrightnessLUT();
        initRGBMaskPattern();
        updateRGBMaskFactorsLUT();
    }

    synchronized void refreshCRTParameters() {
        updateBrightnessLUT();
        updateRGBMaskFactorsLUT();
        updateScanlineFactors();
        invalidateCurvatureMap();
        clearPhosphor();
        frameSkipCounter = 0;
    }

    private void updateBrightnessLUT() {
        for (int i = 0; i < 256; i++) {
            float value = i / 255.0f;
            value = ((value - 0.5f) * contrast + 0.5f) * brightness;
            brightnessLUT[i] = clamp((int) (value * 255), 0, 255);
        }
    }

    private void initRGBMaskPattern() {
        rgbMaskPattern =
                new float[][] {
                    {1.0f, 0.2f, 0.2f},
                    {0.2f, 1.0f, 0.2f},
                    {0.2f, 0.2f, 1.0f}
                };
    }

    private void updateRGBMaskFactorsLUT() {
        rgbMaskFactorsLUT = new int[3][3];
        for (int m = 0; m < 3; m++) {
            for (int c = 0; c < 3; c++) {
                float raw = rgbMaskPattern[m][c];
                float factor = raw + (1.0f - raw) * phosphorBleed;
                rgbMaskFactorsLUT[m][c] = (int) (factor * 256);
            }
        }
    }

    private void updateScanlineFactors() {
        if (displayHeight <= 0) {
            return;
        }
        scanlineFactors = new int[displayHeight];
        int scanOn = 256;
        int scanOff = (int) ((1.0f - scanlineIntensity) * 256);
        for (int y = 0; y < displayHeight; y++) {
            scanlineFactors[y] = (!scanlines || (y & 1) == 0) ? scanOn : scanOff;
        }
    }

    // =====================================================================
    // ===  CURVATURE MAP VORBERECHNUNG                                   ===
    // =====================================================================
    private void buildCurvatureMap() {
        if (displayWidth <= 0 || displayHeight <= 0) {
            return;
        }

        int totalPixels = displayWidth * displayHeight;
        curvatureMapX = new int[totalPixels];
        curvatureMapY = new int[totalPixels];
        curvatureAlpha = new byte[totalPixels];

        float centerX = displayWidth / 2.0f;
        float centerY = displayHeight / 2.0f;
        float cornerRadius = Math.min(displayWidth, displayHeight) * cornerRadiusFactor;

        for (int y = 0; y < displayHeight; y++) {
            float ny = (y - centerY) / centerY;
            int rowStart = y * displayWidth;

            for (int x = 0; x < displayWidth; x++) {
                int idx = rowStart + x;
                float nx = (x - centerX) / centerX;

                float dist2 = nx * nx + ny * ny;
                float distortion = 1.0f + dist2 * curvature;

                float srcXf = nx * distortion * centerX + centerX;
                float srcYf = ny * distortion * centerY + centerY;

                int srcX0 = (int) Math.floor(srcXf);
                int srcY0 = (int) Math.floor(srcYf);

                if (srcX0 >= 0
                        && srcX0 + 1 < displayWidth
                        && srcY0 >= 0
                        && srcY0 + 1 < displayHeight) {

                    float cornerAlpha =
                            getCornerAlpha(srcXf, srcYf, displayWidth, displayHeight, cornerRadius);

                    if (cornerAlpha > 0) {
                        int fx = (int) ((srcXf - srcX0) * 256);
                        int fy = (int) ((srcYf - srcY0) * 256);

                        curvatureMapX[idx] = (srcX0 << 8) | (fx & 0xFF);
                        curvatureMapY[idx] = (srcY0 << 8) | (fy & 0xFF);
                        curvatureAlpha[idx] = (byte) clamp((int) (cornerAlpha * 255), 0, 255);
                    } else {
                        curvatureAlpha[idx] = 0;
                        curvatureMapX[idx] = 0;
                        curvatureMapY[idx] = 0;
                    }
                } else {
                    curvatureAlpha[idx] = 0;
                    curvatureMapX[idx] = 0;
                    curvatureMapY[idx] = 0;
                }
            }
        }

        lastCurvature = curvature;
        lastCornerRadius = cornerRadiusFactor;
        lastCurvatureWidth = displayWidth;
        lastCurvatureHeight = displayHeight;
        curvatureMapValid = true;
    }

    private void ensureCurvatureMap() {
        if (!curvatureMapValid
                || curvature != lastCurvature
                || cornerRadiusFactor != lastCornerRadius
                || displayWidth != lastCurvatureWidth
                || displayHeight != lastCurvatureHeight) {
            buildCurvatureMap();
        }
    }

    public synchronized void invalidateCurvatureMap() {
        curvatureMapValid = false;
    }

    // =====================================================================
    // ===  PHOSPHOR EINSTELLUNGEN                                        ===
    // =====================================================================
    public synchronized void setPhosphorMode(PhosphorMode mode) {
        this.phosphorMode = mode;
        switch (mode) {
            case OFF:
                phosphorEnabled = false;
                phosphorDecay = 0.0f;
                phosphorMinimum = 0.0f;
                break;
            case FAST:
                phosphorEnabled = true;
                phosphorDecay = 0.06f;
                phosphorMinimum = 0.03f;
                break;
            case NORMAL:
                phosphorEnabled = true;
                phosphorDecay = 0.18f;
                phosphorMinimum = 0.02f;
                break;
            case SLOW:
                phosphorEnabled = true;
                phosphorDecay = 0.40f;
                phosphorMinimum = 0.015f;
                break;
            case VERY_SLOW:
                phosphorEnabled = true;
                phosphorDecay = 0.65f;
                phosphorMinimum = 0.01f;
                break;
        }
        clearPhosphor();
    }

    public PhosphorMode getPhosphorMode() {
        return phosphorMode;
    }

    public synchronized void cyclePhosphorMode() {
        PhosphorMode[] modes = PhosphorMode.values();
        int current = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i] == phosphorMode) {
                current = i;
                break;
            }
        }
        setPhosphorMode(modes[(current + 1) % modes.length]);
    }

    public synchronized void setPhosphorEnabled(boolean enabled) {
        if (this.phosphorEnabled != enabled || !enabled) clearPhosphor();
        this.phosphorEnabled = enabled;
    }

    public boolean isPhosphorEnabled() {
        return phosphorEnabled;
    }

    public synchronized void setPhosphorDecay(float decay) {
        this.phosphorDecay = Math.max(0, Math.min(1, decay));
    }

    public float getPhosphorDecay() {
        return phosphorDecay;
    }

    public synchronized void clearPhosphor() {
        resetVersion++;
        phosphorClockStarted = false;
        if (phosphorBuffer != null) {
            java.util.Arrays.fill(phosphorBuffer, 0.0f);
        }
        if (previousFrame != null) {
            java.util.Arrays.fill(previousFrame, 0xFF000000);
        }
    }

    // =====================================================================
    // ===  CRT FILTER EINSTELLUNGEN                                      ===
    // =====================================================================
    public synchronized void setCRTFrameSkipEnabled(boolean enabled) {
        this.crtFrameSkipEnabled = enabled;
        if (!enabled) {
            frameSkipCounter = 0;
        }
    }

    public boolean isCRTFrameSkipEnabled() {
        return crtFrameSkipEnabled;
    }

    public synchronized void setScanlineIntensity(float intensity) {
        this.scanlineIntensity = Math.max(0, Math.min(1, intensity));
        updateScanlineFactors();
    }

    public synchronized void setRGBMask(boolean enabled) {
        this.rgbMask = enabled;
    }

    public synchronized void setScanlines(boolean enabled) {
        this.scanlines = enabled;
        updateScanlineFactors();
    }

    public synchronized void setPALBlur(boolean enabled) {
        this.palBlurEnabled = enabled;
    }

    public synchronized void setBloom(boolean enabled) {
        this.bloomEnabled = enabled;
    }

    public synchronized void setCurvatureEnabled(boolean enabled) {
        this.curvatureEnabled = enabled;
        invalidateCurvatureMap();
    }

    public synchronized void setCurvature(float curve) {
        this.curvature = Math.max(0, Math.min(0.1f, curve));
        invalidateCurvatureMap();
    }

    public synchronized void setCornerRadius(float factor) {
        this.cornerRadiusFactor = Math.max(0, Math.min(0.1f, factor));
        invalidateCurvatureMap();
    }

    // =====================================================================
    // ===  VHS EINSTELLUNGEN                                             ===
    // =====================================================================
    public synchronized void resetVHS() {
        vhsResetVersion++;
        vhsFrameCounter = 0;
        vhsRollingBarY = 0;
    }

    public synchronized void setVHSRGBShift(boolean enabled) {
        this.vhsRGBShiftEnabled = enabled;
    }

    public synchronized void setVHSRGBShiftAmount(int pixels) {
        this.vhsRGBShiftAmount = Math.max(0, Math.min(20, pixels));
    }

    public synchronized void setVHSTracking(boolean enabled) {
        this.vhsTrackingEnabled = enabled;
    }

    public synchronized void setVHSTrackingIntensity(float intensity) {
        this.vhsTrackingIntensity = Math.max(0, Math.min(1, intensity));
    }

    public synchronized void setVHSJitter(boolean enabled) {
        this.vhsJitterEnabled = enabled;
    }

    public synchronized void setVHSJitterAmount(int amount) {
        this.vhsJitterAmount = Math.max(0, Math.min(20, amount));
    }

    public synchronized void setVHSNoise(boolean enabled) {
        this.vhsNoiseEnabled = enabled;
    }

    public synchronized void setVHSNoiseIntensity(float intensity) {
        this.vhsNoiseIntensity = Math.max(0, Math.min(1, intensity));
    }

    public synchronized void setVHSHeadSwitch(boolean enabled) {
        this.vhsHeadSwitchEnabled = enabled;
    }

    public synchronized void setVHSDesaturation(boolean enabled) {
        this.vhsDesatEnabled = enabled;
    }

    public synchronized void setVHSDesatAmount(float amount) {
        this.vhsDesaturation = Math.max(0, Math.min(1, amount));
    }

    public synchronized void setVHSFlicker(boolean enabled) {
        this.vhsFlickerEnabled = enabled;
    }

    public synchronized void setVHSRollingBar(boolean enabled) {
        this.vhsRollingBarEnabled = enabled;
    }

    // =====================================================================
    // ===  HAUPT-RENDER METHODEN                                         ===
    // =====================================================================

    /** Wendet alle aktivierten CRT-Effekte auf displayPixels an. */
    public synchronized void applyCRTFilter() {
        if (phosphorEnabled && phosphorBuffer != null) {
            applyPhosphorPersistence();
        }

        applyPhosphorAndScanlines();

        if (palBlurEnabled) {
            applyPALBlur();
        }

        if (bloomEnabled) {
            applyBloomOptimized();
        }

        if (curvatureEnabled && curvature > 0) {
            applyCurvatureFromMap();
        }
    }

    /** Wendet den VHS-Effekt auf displayPixels an. */
    public void applyVHSEffectOptimized() {
        vhsFrameCounter++;

        prepareVHSLineParameters();

        if (vhsJitterEnabled && vhsJitterAmount > 0) {
            applyVHSJitter();
        }

        if (vhsRGBShiftEnabled && vhsRGBShiftAmount > 0) {
            applyVHSRGBShift();
        }

        if (vhsTrackingEnabled) {
            applyVHSTracking();
        }

        applyVHSCombinedPass();
    }

    // =====================================================================
    // ===  CRT EFFEKTE - IMPLEMENTIERUNG                                 ===
    // =====================================================================
    private void applyPhosphorPersistence() {
        // Host monitor persistence must not depend on frame skipping, guest refresh
        // rate, or warp speed. One scalar pow per rendered frame, not per pixel.
        long now = phosphorClock.getAsLong();
        long elapsed = now - lastPhosphorNanos;
        final float decay =
                !phosphorClockStarted || elapsed < 0 || phosphorDecay <= 0
                        ? 0f
                        : (float) Math.pow(phosphorDecay, elapsed / 20_000_000.0);
        lastPhosphorNanos = now;
        phosphorClockStarted = true;
        final float minThreshold = phosphorMinimum * 255f;
        final int len = displayPixels.length;

        for (int i = 0; i < len; i++) {
            int currentColor = displayPixels[i];
            int curR = (currentColor >> 16) & 0xFF;
            int curG = (currentColor >> 8) & 0xFF;
            int curB = currentColor & 0xFF;

            int bufIdx = i * 3;

            float pR = phosphorBuffer[bufIdx] * decay;
            float pG = phosphorBuffer[bufIdx + 1] * decay;
            float pB = phosphorBuffer[bufIdx + 2] * decay;

            if (pR < minThreshold) pR = 0;
            if (pG < minThreshold) pG = 0;
            if (pB < minThreshold) pB = 0;

            if (curR > pR) pR = curR;
            if (curG > pG) pG = curG;
            if (curB > pB) pB = curB;

            phosphorBuffer[bufIdx] = pR;
            phosphorBuffer[bufIdx + 1] = pG;
            phosphorBuffer[bufIdx + 2] = pB;

            int outR = (int) pR;
            if (outR > 255) outR = 255;
            int outG = (int) pG;
            if (outG > 255) outG = 255;
            int outB = (int) pB;
            if (outB > 255) outB = 255;

            displayPixels[i] = 0xFF000000 | (outR << 16) | (outG << 8) | outB;
        }

        System.arraycopy(displayPixels, 0, previousFrame, 0, len);
    }

    private void applyPhosphorAndScanlines() {
        final boolean doScanlines = this.scanlines;
        final boolean doRGBMask = this.rgbMask;
        final int[] scanFactors = this.scanlineFactors;
        final int[][] maskFactors = this.rgbMaskFactorsLUT;

        for (int y = 0; y < displayHeight; y++) {
            final int scanFactor = doScanlines ? scanFactors[y] : 256;
            final int rowStart = y * displayWidth;

            for (int x = 0; x < displayWidth; x++) {
                int idx = rowStart + x;
                int c = displayPixels[idx];

                int r = (c >> 16) & 0xFF;
                int g = (c >> 8) & 0xFF;
                int b = c & 0xFF;

                if (doRGBMask) {
                    int[] mask = maskFactors[x % 3];
                    r = (r * mask[0]) >> 8;
                    g = (g * mask[1]) >> 8;
                    b = (b * mask[2]) >> 8;
                }

                r = brightnessLUT[Math.min((r * scanFactor) >> 8, 255)];
                g = brightnessLUT[Math.min((g * scanFactor) >> 8, 255)];
                b = brightnessLUT[Math.min((b * scanFactor) >> 8, 255)];

                displayPixels[idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
    }

    private void applyPALBlur() {
        System.arraycopy(displayPixels, 0, tempBuffer, 0, displayPixels.length);

        final int iw0 = (int) (palBlur * 0.5f * 256);
        final int iw1 = (int) ((1.0f - palBlur) * 256);
        final int iw2 = iw0;

        for (int y = 0; y < displayHeight; y++) {
            int rowStart = y * displayWidth;
            for (int x = 1; x < displayWidth - 1; x++) {
                int idx = rowStart + x;
                int c0 = tempBuffer[idx - 1];
                int c1 = tempBuffer[idx];
                int c2 = tempBuffer[idx + 1];

                int r =
                        (((c0 >> 16) & 0xFF) * iw0
                                        + ((c1 >> 16) & 0xFF) * iw1
                                        + ((c2 >> 16) & 0xFF) * iw2)
                                >> 8;
                int g =
                        (((c0 >> 8) & 0xFF) * iw0
                                        + ((c1 >> 8) & 0xFF) * iw1
                                        + ((c2 >> 8) & 0xFF) * iw2)
                                >> 8;
                int b = ((c0 & 0xFF) * iw0 + (c1 & 0xFF) * iw1 + (c2 & 0xFF) * iw2) >> 8;

                if (r > 255) r = 255;
                if (g > 255) g = 255;
                if (b > 255) b = 255;

                displayPixels[idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
    }

    private void applyBloomOptimized() {
        System.arraycopy(displayPixels, 0, tempBuffer, 0, displayPixels.length);

        for (int y = 1; y < displayHeight - 1; y++) {
            int rowStart = y * displayWidth;
            int rowAbove = (y - 1) * displayWidth;
            int rowBelow = (y + 1) * displayWidth;

            for (int x = 1; x < displayWidth - 1; x++) {
                int idx = rowStart + x;
                int original = tempBuffer[idx];

                int origR = (original >> 16) & 0xFF;
                int origG = (original >> 8) & 0xFF;
                int origB = original & 0xFF;

                if (origR + origG + origB <= 384) {
                    continue;
                }

                int sumR = 0, sumG = 0, sumB = 0;
                int c;

                c = tempBuffer[rowAbove + x - 1];
                sumR += (c >> 16) & 0xFF;
                sumG += (c >> 8) & 0xFF;
                sumB += c & 0xFF;
                c = tempBuffer[rowAbove + x];
                sumR += (c >> 16) & 0xFF;
                sumG += (c >> 8) & 0xFF;
                sumB += c & 0xFF;
                c = tempBuffer[rowAbove + x + 1];
                sumR += (c >> 16) & 0xFF;
                sumG += (c >> 8) & 0xFF;
                sumB += c & 0xFF;
                c = tempBuffer[rowStart + x - 1];
                sumR += (c >> 16) & 0xFF;
                sumG += (c >> 8) & 0xFF;
                sumB += c & 0xFF;
                sumR += origR;
                sumG += origG;
                sumB += origB;
                c = tempBuffer[rowStart + x + 1];
                sumR += (c >> 16) & 0xFF;
                sumG += (c >> 8) & 0xFF;
                sumB += c & 0xFF;
                c = tempBuffer[rowBelow + x - 1];
                sumR += (c >> 16) & 0xFF;
                sumG += (c >> 8) & 0xFF;
                sumB += c & 0xFF;
                c = tempBuffer[rowBelow + x];
                sumR += (c >> 16) & 0xFF;
                sumG += (c >> 8) & 0xFF;
                sumB += c & 0xFF;
                c = tempBuffer[rowBelow + x + 1];
                sumR += (c >> 16) & 0xFF;
                sumG += (c >> 8) & 0xFF;
                sumB += c & 0xFF;

                int bright = (origR + origG + origB) / 3;
                float bloomFactor = 0.1f * (bright - 128) / 127.0f;

                int r = origR + (int) ((sumR / 9 - origR) * bloomFactor);
                int g = origG + (int) ((sumG / 9 - origG) * bloomFactor);
                int b = origB + (int) ((sumB / 9 - origB) * bloomFactor);

                displayPixels[idx] =
                        0xFF000000
                                | (clamp(r, 0, 255) << 16)
                                | (clamp(g, 0, 255) << 8)
                                | clamp(b, 0, 255);
            }
        }
    }

    private void applyCurvatureFromMap() {
        if (curvature <= 0) {
            return;
        }

        ensureCurvatureMap();

        System.arraycopy(displayPixels, 0, tempBuffer, 0, displayPixels.length);
        java.util.Arrays.fill(displayPixels, 0xFF000000);

        final int w = displayWidth;
        final int totalPixels = displayWidth * displayHeight;

        for (int i = 0; i < totalPixels; i++) {
            int alpha = curvatureAlpha[i] & 0xFF;
            if (alpha == 0) {
                continue;
            }

            int mapX = curvatureMapX[i];
            int mapY = curvatureMapY[i];

            int srcX0 = mapX >> 8;
            int srcY0 = mapY >> 8;
            int fx = mapX & 0xFF;
            int fy = mapY & 0xFF;

            int fx_inv = 256 - fx;
            int fy_inv = 256 - fy;

            int w00 = fx_inv * fy_inv;
            int w10 = fx * fy_inv;
            int w01 = fx_inv * fy;
            int w11 = fx * fy;

            int srcIdx00 = srcY0 * w + srcX0;
            int srcIdx10 = srcIdx00 + 1;
            int srcIdx01 = srcIdx00 + w;
            int srcIdx11 = srcIdx01 + 1;

            int c00 = tempBuffer[srcIdx00];
            int c10 = tempBuffer[srcIdx10];
            int c01 = tempBuffer[srcIdx01];
            int c11 = tempBuffer[srcIdx11];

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
                    ((c00 & 0xFF) * w00
                                    + (c10 & 0xFF) * w10
                                    + (c01 & 0xFF) * w01
                                    + (c11 & 0xFF) * w11)
                            >> 16;

            if (alpha < 255) {
                r = (r * alpha) >> 8;
                g = (g * alpha) >> 8;
                b = (b * alpha) >> 8;
            }

            if (r > 255) r = 255;
            if (g > 255) g = 255;
            if (b > 255) b = 255;

            displayPixels[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
    }

    // =====================================================================
    // ===  VHS EFFEKTE - IMPLEMENTIERUNG                                 ===
    // =====================================================================
    private void prepareVHSLineParameters() {
        if (vhsRollingBarEnabled) {
            vhsRollingBarY += vhsRollingBarSpeed;
            if (vhsRollingBarY >= displayHeight) {
                vhsRollingBarY -= displayHeight;
            }
        }

        int barStart = (int) vhsRollingBarY;
        int barEnd = barStart + vhsRollingBarHeight;
        int intensityAdd = (int) (vhsRollingBarIntensity * 255);

        long flickerSeed = vhsFrameCounter * 7919L;

        for (int y = 0; y < displayHeight; y++) {
            if (vhsFlickerEnabled) {
                flickerSeed = flickerSeed * 6364136223846793005L + 1442695040888963407L;
                float flickerValue = ((flickerSeed >> 33) & 0xFFFF) / 65536.0f;
                vhsLineFlicker[y] =
                        (int) ((1.0f + (flickerValue - 0.5f) * 2.0f * vhsFlickerIntensity) * 256);
            } else {
                vhsLineFlicker[y] = 256;
            }

            if (vhsRollingBarEnabled && y >= (barStart % displayHeight)) {
                int barY = y;
                int relY;
                if (barEnd <= displayHeight) {
                    relY = (barY >= barStart && barY < barEnd) ? (barY - barStart) : -1;
                } else {
                    if (barY >= barStart) {
                        relY = barY - barStart;
                    } else if (barY < barEnd % displayHeight) {
                        relY = barY + (displayHeight - barStart);
                    } else {
                        relY = -1;
                    }
                }

                if (relY >= 0 && relY < vhsRollingBarHeight) {
                    float progress = (float) relY / vhsRollingBarHeight;
                    float barFactor = (float) Math.sin(progress * Math.PI);
                    vhsLineBarAdd[y] = (int) (intensityAdd * barFactor);
                } else {
                    vhsLineBarAdd[y] = 0;
                }
            } else {
                vhsLineBarAdd[y] = 0;
            }
        }
    }

    private void applyVHSCombinedPass() {
        final boolean doDesat = vhsDesatEnabled && vhsDesaturation > 0;
        final boolean doNoise = vhsNoiseEnabled && vhsNoiseIntensity > 0;
        final boolean doHeadSwitch = vhsHeadSwitchEnabled;
        final boolean doFlicker = vhsFlickerEnabled;
        final boolean doBar = vhsRollingBarEnabled;

        if (!doDesat && !doNoise && !doHeadSwitch && !doFlicker && !doBar) {
            return;
        }

        final int iKeep = (int) ((1.0f - vhsDesaturation) * 256);
        final int iDesat = (int) (vhsDesaturation * 256);
        final int noiseIntensity = (int) (vhsNoiseIntensity * 256);
        final int noiseInv = 256 - noiseIntensity;

        final int headSwitchStart = displayHeight - vhsHeadSwitchHeight;
        final int headSwitchBaseShift =
                (int) (Math.sin(vhsFrameCounter * 0.3) * vhsHeadSwitchShift);

        long noiseSeed = vhsFrameCounter * 1103515245L + 12345;

        for (int y = 0; y < displayHeight; y++) {
            int rowStart = y * displayWidth;
            int flickerFactor = vhsLineFlicker[y];
            int barAdd = vhsLineBarAdd[y];

            boolean isHeadSwitch = doHeadSwitch && y >= headSwitchStart && headSwitchStart >= 0;
            float headProgress = 0;

            if (isHeadSwitch) {
                headProgress = (float) (y - headSwitchStart) / vhsHeadSwitchHeight;
                int lineShift = (int) (headSwitchBaseShift * headProgress * headProgress);
                if (lineShift != 0) {
                    System.arraycopy(displayPixels, rowStart, vhsTempLine, 0, displayWidth);
                    for (int x = 0; x < displayWidth; x++) {
                        int srcX = x - lineShift;
                        if (srcX >= 0 && srcX < displayWidth) {
                            displayPixels[rowStart + x] = vhsTempLine[srcX];
                        } else {
                            int noise = (int) ((noiseSeed >> 16) & 0x3F);
                            noiseSeed = noiseSeed * 1103515245L + 12345;
                            displayPixels[rowStart + x] =
                                    0xFF000000 | (noise << 16) | (noise << 8) | noise;
                        }
                    }
                }
            }

            float headDesat = isHeadSwitch ? headProgress * 0.6f : 0;

            for (int x = 0; x < displayWidth; x++) {
                int idx = rowStart + x;
                int c = displayPixels[idx];

                int r = (c >> 16) & 0xFF;
                int g = (c >> 8) & 0xFF;
                int b = c & 0xFF;

                if (doDesat) {
                    int gray = (r * 77 + g * 150 + b * 29) >> 8;
                    r = (r * iKeep + gray * iDesat) >> 8;
                    g = (g * iKeep + gray * iDesat) >> 8;
                    b = (b * iKeep + gray * iDesat) >> 8;
                }

                if (isHeadSwitch && headDesat > 0) {
                    int gray = (r * 77 + g * 150 + b * 29) >> 8;
                    r = r + (int) ((gray - r) * headDesat);
                    g = g + (int) ((gray - g) * headDesat);
                    b = b + (int) ((gray - b) * headDesat);
                }

                if (doFlicker) {
                    r = (r * flickerFactor) >> 8;
                    g = (g * flickerFactor) >> 8;
                    b = (b * flickerFactor) >> 8;
                }

                if (barAdd > 0) {
                    r += barAdd;
                    g += barAdd;
                    b += barAdd;
                }

                if (doNoise) {
                    noiseSeed = noiseSeed * 1103515245L + 12345;
                    int noise = (int) ((noiseSeed >> 16) & 0xFF);
                    r = (r * noiseInv + noise * noiseIntensity) >> 8;
                    g = (g * noiseInv + noise * noiseIntensity) >> 8;
                    b = (b * noiseInv + noise * noiseIntensity) >> 8;
                }

                if (r > 255) r = 255;
                else if (r < 0) r = 0;
                if (g > 255) g = 255;
                else if (g < 0) g = 0;
                if (b > 255) b = 255;
                else if (b < 0) b = 0;

                displayPixels[idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
    }

    private void applyVHSRGBShift() {
        int baseShift = vhsRGBShiftAmount;
        int dynamicShift = baseShift + (int) (Math.sin(vhsFrameCounter * 0.05) * 1.5);
        if (dynamicShift < 0) {
            dynamicShift = 0;
        }

        System.arraycopy(displayPixels, 0, vhsRGBShiftBuffer, 0, displayPixels.length);

        for (int y = 0; y < displayHeight; y++) {
            int rowStart = y * displayWidth;
            for (int x = 0; x < displayWidth; x++) {
                int idx = rowStart + x;
                int gColor = vhsRGBShiftBuffer[idx];
                int g = (gColor >> 8) & 0xFF;

                int rX = x - dynamicShift;
                int r =
                        (rX >= 0 && rX < displayWidth)
                                ? (vhsRGBShiftBuffer[rowStart + rX] >> 16) & 0xFF
                                : (gColor >> 16) & 0xFF;

                int bX = x + dynamicShift;
                int b =
                        (bX >= 0 && bX < displayWidth)
                                ? vhsRGBShiftBuffer[rowStart + bX] & 0xFF
                                : gColor & 0xFF;

                displayPixels[idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
    }

    private void applyVHSTracking() {
        long seed = vhsFrameCounter / 3;
        Random trackRnd = new Random(seed);

        int maxShift = (int) (displayWidth * vhsTrackingIntensity * 0.3f);
        if (maxShift < 1) {
            return;
        }

        for (int i = 0; i < vhsTrackingLines; i++) {
            int lineY = trackRnd.nextInt(displayHeight);
            int lineHeight = 1 + trackRnd.nextInt(3);
            int shift = trackRnd.nextInt(maxShift * 2 + 1) - maxShift;

            for (int dy = 0; dy < lineHeight; dy++) {
                int y = lineY + dy;
                if (y < 0 || y >= displayHeight) {
                    continue;
                }

                int rowStart = y * displayWidth;
                System.arraycopy(displayPixels, rowStart, vhsTempLine, 0, displayWidth);

                for (int x = 0; x < displayWidth; x++) {
                    int srcX = x - shift;
                    if (srcX >= 0 && srcX < displayWidth) {
                        displayPixels[rowStart + x] = vhsTempLine[srcX];
                    } else {
                        displayPixels[rowStart + x] = 0xFF000000;
                    }
                }
            }
        }
    }

    private void applyVHSJitter() {
        int jitterY =
                (int)
                        (Math.sin(vhsFrameCounter * 0.15) * vhsJitterAmount * 0.7
                                + Math.sin(vhsFrameCounter * 0.37) * vhsJitterAmount * 0.3);
        if (jitterY == 0) {
            return;
        }

        System.arraycopy(displayPixels, 0, tempBuffer, 0, displayPixels.length);

        for (int y = 0; y < displayHeight; y++) {
            int srcY = y - jitterY;
            int destRowStart = y * displayWidth;
            if (srcY >= 0 && srcY < displayHeight) {
                System.arraycopy(
                        tempBuffer, srcY * displayWidth, displayPixels, destRowStart, displayWidth);
            } else {
                java.util.Arrays.fill(
                        displayPixels, destRowStart, destRowStart + displayWidth, 0xFF000000);
            }
        }
    }

    // =====================================================================
    // ===  HILFSFUNKTIONEN                                               ===
    // =====================================================================
    private float getCornerAlpha(float x, float y, int width, int height, float radius) {
        float dx = 0, dy = 0;

        if (x < radius && y < radius) {
            dx = radius - x;
            dy = radius - y;
        } else if (x > width - radius - 1 && y < radius) {
            dx = x - (width - radius - 1);
            dy = radius - y;
        } else if (x < radius && y > height - radius - 1) {
            dx = radius - x;
            dy = y - (height - radius - 1);
        } else if (x > width - radius - 1 && y > height - radius - 1) {
            dx = x - (width - radius - 1);
            dy = y - (height - radius - 1);
        } else {
            return 1.0f;
        }

        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        if (dist <= radius - 1.0f) {
            return 1.0f;
        } else if (dist >= radius) {
            return 0.0f;
        } else {
            return radius - dist;
        }
    }

    private static int clamp(int value, int min, int max) {
        return value < min ? min : (value > max ? max : value);
    }
}
