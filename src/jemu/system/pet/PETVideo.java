/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Generates emulated video output for Commodore PET.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pet;

import java.awt.*;
import jemu.core.device.Computer;
import jemu.core.renderer.*;
import jemu.ui.*;

/**
 * PET 2001 Video Display with Optional Phosphor Persistence Effect
 *
 * <p>USE_BORDER = true: 384x272 (mit zentriertem 320x200 Bild, Border = baseColorOff) USE_BORDER =
 * false: 320x200 (ohne Border, wie Original)
 */
public class PETVideo extends Renderer {

    // ==================== Border Option ====================
    protected static final boolean USE_BORDER = true;

    // Sichtbarer PET-Bereich
    private static final int PET_WIDTH = 320;
    private static final int PET_HEIGHT = 200;

    // Gesamtgröße inkl. Border
    private static final int BORDER_TOTAL_WIDTH = 384;
    private static final int BORDER_TOTAL_HEIGHT = 272;

    // Effektive Displaygröße (abhängig von USE_BORDER)
    private static final int TOTAL_WIDTH = USE_BORDER ? BORDER_TOTAL_WIDTH : PET_WIDTH;
    private static final int TOTAL_HEIGHT = USE_BORDER ? BORDER_TOTAL_HEIGHT : PET_HEIGHT;

    // Zentrierung des PET-Bildes im Gesamtrahmen
    private static final int DISPLAY_OFFSET_X =
            USE_BORDER ? (BORDER_TOTAL_WIDTH - PET_WIDTH) / 2 : 0; // 32 oder 0
    private static final int DISPLAY_OFFSET_Y =
            USE_BORDER ? (BORDER_TOTAL_HEIGHT - PET_HEIGHT) / 2 : 0; // 36 oder 0

    public static final Dimension DISPLAY_SIZE = new Dimension(TOTAL_WIDTH, TOTAL_HEIGHT);

    // Video RAM
    private static final int VIDRAM_SIZE = 0x0400;

    // Video timing
    private static final int VIDEO_ON = 3840;
    private static final int VIDEO_OFF = VIDEO_ON + 64 * 200;
    private static final int VCYCLE0 = VIDEO_ON + 23;

    // Character layout
    private static final int CHARS_PER_ROW = 40;
    private static final int CHAR_ROWS = 25;

    // Memory references
    private byte[] vidram;
    private byte[] charset1; // Graphics mode (Uppercase + Graphics)
    private byte[] charset2; // Text mode (Upper + Lowercase)
    private byte[] currentCharset;

    // Character set state
    private int activeCharSet = 0; // 0 = Graphics, 1 = Text/Lowercase

    // Display state
    private boolean blank = false;
    private int blankDelay = 0;

    // === Phosphor Glow Toggle ===
    private boolean usePhosphorGlow = true; // Set to false for normal display

    // Phosphor persistence buffer für die gesamte Fläche (inkl. Border wenn aktiv)
    private float[] phosphor;

    // Phosphor settings
    private float phosphorDecay = 0.70f;
    private float phosphorMinimum = 0.02f;
    private float phosphorAttack = 1.0f;

    // Screen colors
    private int baseColorOn = 0xFF80FFCA; // Green phosphor
    int baseColorOff = 0xFF001800; // Dark green background / border color
    private int onR, onG, onB;
    private int offR, offG, offB;

    // Frame tracking
    private boolean frameComplete = false;
    private int frameCount = 0;
    private long lastFrameTime = 0;
    private double currentFps = 0.0;

    // External references
    private Computer computer;
    private int frameEvent;

    // Phosphor mode enum
    public enum PhosphorMode {
        INSTANT,
        FAST,
        NORMAL,
        SLOW,
        VERY_SLOW
    }

    private PhosphorMode phosphorMode = PhosphorMode.NORMAL;

    // ==================== Constructor ====================
    public PETVideo(Computer computer, int frameEvent) {
        super("PET Video");
        this.computer = computer;
        this.frameEvent = frameEvent;
        this.setColor("green");

        charset1 = new byte[2048];
        charset2 = new byte[2048];
        currentCharset = charset1;

        phosphor = new float[TOTAL_WIDTH * TOTAL_HEIGHT];

        updateColorComponents();
        setPhosphorMode(PhosphorMode.NORMAL);

        lastFrameTime = System.nanoTime();

        // Generate fallback charset initially
        generateFallbackCharset(charset1);
        generateFallbackCharset(charset2);
    }

    public void setMemory(byte[] vidram) {
        this.vidram = vidram;
    }

    // ==================== Color Accessor ====================
    /**
     * Returns the current background / border color.
     *
     * @return baseColorOff as ARGB int
     */
    public int getBaseColorOff() {
        return baseColorOff;
    }

    /**
     * Returns the current foreground (phosphor on) color.
     *
     * @return baseColorOn as ARGB int
     */
    public int getBaseColorOn() {
        return baseColorOn;
    }

    // ==================== Phosphor Glow Control ====================
    /**
     * Enable or disable phosphor glow effect
     *
     * @param enabled true = phosphor persistence, false = normal display
     */
    public void setPhosphorGlow(boolean enabled) {
        this.usePhosphorGlow = enabled;
        if (!enabled) {
            clearScreen();
        }
    }

    /**
     * Check if phosphor glow is enabled
     *
     * @return true if phosphor effect is active
     */
    public boolean isPhosphorGlowEnabled() {
        return usePhosphorGlow;
    }

    /** Toggle phosphor glow on/off */
    public void togglePhosphorGlow() {
        setPhosphorGlow(!usePhosphorGlow);
    }

    // ==================== Character Set Switching ====================
    /**
     * Setzt das aktive Character Set. Wird von VIA über $E84C gesteuert.
     *
     * @param set 0 = Graphics (Uppercase + Graphics), 1 = Text (Upper + Lowercase)
     */
    public void setCharacterSet(int set) {
        int newSet = set & 1;
        if (newSet != activeCharSet) {
            activeCharSet = newSet;
            currentCharset = (activeCharSet == 0) ? charset1 : charset2;
        }
    }

    /**
     * Gibt das aktive Character Set zurück.
     *
     * @return 0 = Graphics, 1 = Text/Lowercase
     */
    public int getCharacterSet() {
        return activeCharSet;
    }

    /**
     * Alternative Methode für Kompatibilität
     *
     * @param lowercase true = Text/Lowercase mode, false = Graphics mode
     */
    public void setCharset(boolean lowercase) {
        setCharacterSet(lowercase ? 1 : 0);
    }

    // ==================== Character ROM Loading ====================
    /**
     * Load graphics charset (uppercase/graphics)
     *
     * @param data ROM data (2048 bytes)
     */
    public void loadCharRom1(byte[] data) {
        if (data != null && data.length > 0) {
            int len = Math.min(data.length, charset1.length);
            System.arraycopy(data, 0, charset1, 0, len);
            System.out.println("Loaded charset1 (Graphics): " + len + " bytes");
        } else {
            System.err.println("charset1 data invalid, using fallback");
            generateFallbackCharset(charset1);
        }
    }

    /**
     * Load text charset (lowercase)
     *
     * @param data ROM data (2048 bytes)
     */
    public void loadCharRom2(byte[] data) {
        if (data != null && data.length > 0) {
            int len = Math.min(data.length, charset2.length);
            System.arraycopy(data, 0, charset2, 0, len);
            System.out.println("Loaded charset2 (Text/Lowercase): " + len + " bytes");
        } else {
            System.err.println("charset2 data invalid, using fallback");
            generateFallbackCharset(charset2);
        }
    }

    /**
     * Load both charsets at once
     *
     * @param charRom1 Graphics charset data
     * @param charRom2 Text charset data
     */
    public void loadCharRoms(byte[] charRom1, byte[] charRom2) {
        loadCharRom1(charRom1);
        loadCharRom2(charRom2);
        activeCharSet = 0;
        currentCharset = charset1;
    }

    public void loadCharRom(byte[] charRom) {
        byte[] rom1 = new byte[charRom.length >> 1];
        byte[] rom2 = new byte[charRom.length >> 1];
        System.arraycopy(charRom, 0, rom1, 0, rom1.length);
        System.arraycopy(charRom, charRom.length >> 1, rom2, 0, rom2.length);
        loadCharRoms(rom1, rom2);
    }

    private void generateFallbackCharset(byte[] target) {
        for (int ch = 0; ch < 128; ch++) {
            int offset = ch * 8;
            for (int row = 0; row < 8; row++) {
                int pattern = 0;
                if (ch >= 32 && ch < 127) {
                    pattern = (1 << (7 - row)) | (1 << row);
                }
                if (ch == 32) {
                    pattern = 0x00;
                }
                if (ch == '@') {
                    pattern = 0xFF;
                }
                target[offset + row] = (byte) pattern;
            }
        }
    }

    // ==================== Phosphor Settings ====================
    private void updateColorComponents() {
        onR = (baseColorOn >> 16) & 0xFF;
        onG = (baseColorOn >> 8) & 0xFF;
        onB = baseColorOn & 0xFF;

        offR = (baseColorOff >> 16) & 0xFF;
        offG = (baseColorOff >> 8) & 0xFF;
        offB = baseColorOff & 0xFF;
    }

    public void setPhosphorMode(PhosphorMode mode) {
        this.phosphorMode = mode;
        switch (mode) {
            case INSTANT:
                phosphorDecay = 0.0f;
                phosphorMinimum = 0.0f;
                break;
            case FAST:
                phosphorDecay = 0.50f;
                phosphorMinimum = 0.03f;
                break;
            case NORMAL:
                phosphorDecay = 0.70f;
                phosphorMinimum = 0.02f;
                break;
            case SLOW:
                phosphorDecay = 0.85f;
                phosphorMinimum = 0.015f;
                break;
            case VERY_SLOW:
                phosphorDecay = 0.92f;
                phosphorMinimum = 0.01f;
                break;
        }
    }

    public PhosphorMode getPhosphorMode() {
        return phosphorMode;
    }

    public void cyclePhosphorMode() {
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

    private int getPhosphorColor(float brightness) {
        if (brightness <= 0) {
            return baseColorOff;
        }
        if (brightness >= 1) {
            return baseColorOn;
        }

        float gamma = (float) Math.pow(brightness, 0.8);

        int r = offR + (int) ((onR - offR) * gamma);
        int g = offG + (int) ((onG - offG) * gamma);
        int b = offB + (int) ((onB - offB) * gamma);

        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    // ==================== Frame Handling ====================
    public void startFrame() {
        frameComplete = false;

        if (usePhosphorGlow && phosphorDecay > 0) {
            for (int i = 0; i < phosphor.length; i++) {
                if (phosphor[i] > 0) {
                    phosphor[i] *= phosphorDecay;
                    if (phosphor[i] < phosphorMinimum) {
                        phosphor[i] = 0;
                    }
                }
            }
        } else if (!usePhosphorGlow) {
            java.util.Arrays.fill(phosphor, 0.0f);
        }
    }

    public void endFrame() {
        frameComplete = true;
        frameCount++;

        updateScreenFromPhosphor();

        long currentTime = System.nanoTime();
        long elapsed = currentTime - lastFrameTime;
        if (elapsed > 0) {
            double instantFps = 1_000_000_000.0 / elapsed;
            currentFps = currentFps * 0.9 + instantFps * 0.1;
        }
        lastFrameTime = currentTime;

        computer.event(frameEvent);
    }

    private void updateScreenFromPhosphor() {
        if (pixels == null) {
            return;
        }

        int max = Math.min(phosphor.length, pixels.length);

        if (usePhosphorGlow) {
            for (int i = 0; i < max; i++) {
                pixels[i] = getPhosphorColor(phosphor[i]);
            }
        } else {
            for (int i = 0; i < max; i++) {
                pixels[i] = (phosphor[i] > 0.5f) ? baseColorOn : baseColorOff;
            }
        }
    }

    public boolean isFrameComplete() {
        return frameComplete;
    }

    public int getFrameCount() {
        return frameCount;
    }

    public double getCurrentFps() {
        return currentFps;
    }

    // ==================== Video Cycle ====================
    @Override
    public void cycle() {
        // Called from PETIO
    }

    public void cycle(int videoCycle) {
        if (vidram == null) {
            return;
        }

        if (blankDelay > 0 && --blankDelay == 0) {
            blank = true;
        }

        if (videoCycle < VCYCLE0 || videoCycle >= VIDEO_OFF) {
            return;
        }

        int raster = videoCycle - VIDEO_ON;
        int col = (raster & 0x3F) - 24;
        if (col < 0 || col >= CHARS_PER_ROW) {
            return;
        }

        int line = raster >> 6;
        if (line >= PET_HEIGHT) {
            return;
        }

        int charRow = line >> 3;
        int charLine = line & 7;

        if (charRow >= CHAR_ROWS) {
            return;
        }

        int vidAddr = charRow * CHARS_PER_ROW + col;
        if (vidAddr >= VIDRAM_SIZE) {
            return;
        }

        int ch = vidram[vidAddr] & 0xFF;

        byte charData;
        if (blank) {
            charData = 0;
        } else {
            int charIndex = ch & 0x7F;
            int charOffset = charIndex * 8 + charLine;
            if (charOffset < currentCharset.length) {
                charData = currentCharset[charOffset];
            } else {
                charData = 0;
            }

            // Bit 7 = Reverse Video
            if ((ch & 0x80) != 0) {
                charData = (byte) (~charData & 0xFF);
            }
        }

        int baseX = DISPLAY_OFFSET_X + (col * 8);
        int baseY = DISPLAY_OFFSET_Y + line;

        for (int bit = 0; bit < 8; bit++) {
            boolean pixelOn = ((charData << bit) & 0x80) != 0;

            int px = baseX + bit;
            int py = baseY;

            if (px < 0 || px >= TOTAL_WIDTH || py < 0 || py >= TOTAL_HEIGHT) {
                continue;
            }

            int offset = py * TOTAL_WIDTH + px;
            if (offset >= 0 && offset < phosphor.length) {
                if (usePhosphorGlow) {
                    if (pixelOn) {
                        phosphor[offset] =
                                phosphor[offset] + (1.0f - phosphor[offset]) * phosphorAttack;
                    }
                } else {
                    phosphor[offset] = pixelOn ? 1.0f : 0.0f;
                }
            }
        }
    }

    // ==================== Display Control ====================
    public void setVideoBlank(boolean flag) {
        if (!blank && flag) {
            blankDelay = 20000;
        } else {
            if (!flag) {
                blankDelay = 0;
            }
            blank = flag;
        }
    }

    public void clearScreen() {
        java.util.Arrays.fill(phosphor, 0.0f);
        if (pixels != null) {
            java.util.Arrays.fill(pixels, baseColorOff);
        }
    }

    public void setColor(String colorName) {
        switch (colorName.toLowerCase()) {
            case "green":
                baseColorOn = 0xFF80FFCA;
                baseColorOff = 0xFF001800;
                break;
            case "white":
                baseColorOn = 0xFFF1F5F9;
                baseColorOff = 0xFF101518;
                break;
            case "amber":
                baseColorOn = 0xFFFFB000;
                baseColorOff = 0xFF301800;
                break;
            case "e-ink":
                baseColorOff = 0xFFF0F0F6;
                baseColorOn = 0xFF414C4E;
                break;
            default:
                baseColorOn = 0xFF80FFCA;
                baseColorOff = 0xFF001800;
        }

        updateColorComponents();

        if (pixels != null) {
            updateScreenFromPhosphor();
        }
    }

    // ==================== Renderer Interface ====================
    public Dimension getDisplaySize(boolean large) {
        return DISPLAY_SIZE;
    }

    @Override
    public void reset() {
        super.reset();
        blank = false;
        blankDelay = 0;
        frameComplete = false;
        activeCharSet = 0;
        currentCharset = charset1;
        clearScreen();
    }
}
