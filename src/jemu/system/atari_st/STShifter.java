/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the ST Shifter hardware component for Atari ST.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atari_st;

import java.awt.*;
import jemu.core.device.*;
import jemu.core.renderer.*;
import jemu.ui.*;

public class STShifter extends Renderer
        implements jemu.core.device.RegisterBusActivity.Source,
                jemu.core.device.VideoBusActivity.Source {
    private final transient jemu.core.device.VideoBusActivity boardVideo =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return boardVideo;
    }

    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public static final int RES_LOW = 0;
    public static final int RES_MEDIUM = 1;
    public static final int RES_HIGH = 2;

    public static final int LOW_WIDTH = 320;
    public static final int LOW_HEIGHT = 200;
    public static final int MED_WIDTH = 640;
    public static final int MED_HEIGHT = 200;
    public static final int HIGH_WIDTH = 640;
    public static final int HIGH_HEIGHT = 400;

    public static final int BORDER_LEFT = 32;
    public static final int BORDER_RIGHT = 32;
    public static final int BORDER_TOP = 29;
    public static final int BORDER_BOTTOM = 39;

    public static final int DISPLAY_WIDTH = LOW_WIDTH + BORDER_LEFT + BORDER_RIGHT;
    public static final int DISPLAY_HEIGHT = LOW_HEIGHT + BORDER_TOP + BORDER_BOTTOM;

    public static final Dimension DISPLAY_SIZE = new Dimension(DISPLAY_WIDTH, DISPLAY_HEIGHT);
    public static final Dimension DISPLAY_SIZE_LARGE =
            new Dimension(MED_WIDTH, MED_HEIGHT + BORDER_TOP + BORDER_BOTTOM);

    protected AtariST computer;

    protected int videoBase;
    protected int videoCounter;
    protected int syncMode;
    protected int resolution;

    protected int[] stPalette = new int[16];
    protected int[] rgbPalette = new int[16];
    protected int borderColor;

    protected boolean rendering = true;

    protected int firstDisplayLine = 63;
    protected int lastDisplayLine = 263;
    protected int displayWidth = LOW_WIDTH;
    protected int displayHeight = LOW_HEIGHT;

    // Debug
    protected boolean debugLog = false;
    protected int frameCount = 0;

    public STShifter(AtariST computer) {
        super("ST Shifter");
        this.computer = computer;
        reset();
    }

    @Override
    public void reset() {
        videoBase = 0;
        videoCounter = 0;
        syncMode = 0x02;
        resolution = RES_LOW;

        // All palette entries start at 0 (black) — TOS sets them
        for (int i = 0; i < 16; i++) {
            stPalette[i] = 0;
            rgbPalette[i] = 0xFF000000; // Opaque black
        }
        borderColor = 0xFF000000;

        updateDisplayParameters();
        clearScreen();
    }

    protected void clearScreen() {
        if (pixels == null) return;
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0xFF000000;
        }
    }

    public int readRegister(int address) {
        boardRegisters.transfer(1);
        switch (address) {
            case 0xFF8201:
                return (videoBase >> 16) & 0xFF;
            case 0xFF8203:
                return (videoBase >> 8) & 0xFF;
            case 0xFF8205:
                return (videoCounter >> 16) & 0xFF;
            case 0xFF8207:
                return (videoCounter >> 8) & 0xFF;
            case 0xFF8209:
                return videoCounter & 0xFF;
            case 0xFF820A:
                return syncMode | 0xFC;
            case 0xFF820D:
                return 0;
            case 0xFF820F:
                return 0;
            default:
                return 0xFF;
        }
    }

    public void writeRegister(int address, int value) {
        boardRegisters.transfer(-1);
        switch (address) {
            case 0xFF8201:
                videoBase = (videoBase & 0x00FFFF) | ((value & 0x3F) << 16);
                break;
            case 0xFF8203:
                videoBase = (videoBase & 0xFF00FF) | ((value & 0xFF) << 8);
                break;
            case 0xFF820A:
                syncMode = value & 0x03;
                break;
            case 0xFF820D:
                // Video base low byte — STE only, ignored on ST
                break;
        }
    }

    public int readPalette(int address) {
        boardRegisters.transfer(1);
        int idx = (address - 0xFF8240) / 2;
        if (idx >= 0 && idx < 16) {
            if ((address & 1) == 0) {
                return (stPalette[idx] >> 8) & 0x0F;
            } else {
                return stPalette[idx] & 0xFF;
            }
        }
        return 0;
    }

    public void writePalette(int address, int value) {
        boardRegisters.transfer(-1);
        int idx = (address - 0xFF8240) / 2;
        if (idx >= 0 && idx < 16) {
            if ((address & 1) == 0) {
                stPalette[idx] = (stPalette[idx] & 0x00FF) | ((value & 0x07) << 8);
            } else {
                stPalette[idx] = (stPalette[idx] & 0x0700) | (value & 0x77);
            }
            updateColor(idx);
            if (idx == 0) {
                borderColor = rgbPalette[0];
            }
        }
    }

    public int readResolution(int address) {
        boardRegisters.transfer(1);
        if (address == 0xFF8260) {
            return resolution | 0xFC;
        }
        return 0xFF;
    }

    public void writeResolution(int address, int value) {
        boardRegisters.transfer(-1);
        if (address == 0xFF8260) {
            int newRes = value & 0x03;
            if (newRes <= 2) {
                resolution = newRes;
                updateDisplayParameters();
            }
        }
    }

    protected void updateColor(int idx) {
        int stCol = stPalette[idx];
        int r = (stCol >> 8) & 0x07;
        int g = (stCol >> 4) & 0x07;
        int b = stCol & 0x07;

        // ST uses 3-bit color: 0-7 maps to 0-255
        // Standard mapping: value * 255 / 7
        // Equivalent: (v << 5) | (v << 2) | (v >> 1)
        r = (r << 5) | (r << 2) | (r >> 1);
        g = (g << 5) | (g << 2) | (g >> 1);
        b = (b << 5) | (b << 2) | (b >> 1);

        rgbPalette[idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    protected void updateAllColors() {
        for (int i = 0; i < 16; i++) {
            updateColor(i);
        }
        borderColor = rgbPalette[0];
    }

    protected void updateDisplayParameters() {
        switch (resolution) {
            case RES_LOW:
                displayWidth = LOW_WIDTH;
                displayHeight = LOW_HEIGHT;
                firstDisplayLine = 63;
                lastDisplayLine = 263;
                break;
            case RES_MEDIUM:
                displayWidth = MED_WIDTH;
                displayHeight = MED_HEIGHT;
                firstDisplayLine = 63;
                lastDisplayLine = 263;
                break;
            case RES_HIGH:
                displayWidth = HIGH_WIDTH;
                displayHeight = HIGH_HEIGHT;
                firstDisplayLine = 0;
                lastDisplayLine = 400;
                break;
        }
    }

    public void startScanline(int line) {
        if (line == 0) {
            videoCounter = videoBase;
        }
    }

    public boolean isDisplayLine(int line) {
        return line >= firstDisplayLine && line < firstDisplayLine + displayHeight;
    }

    public void renderScanline(int line) {
        if (!rendering || pixels == null) return;

        // Determine if this scanline is in the active display area
        // line = absolute scanline number (0..312 for PAL)
        // firstDisplayLine = first visible line (63)
        // Active display lines: firstDisplayLine to firstDisplayLine+displayHeight-1

        if (isDisplayLine(line)) {
            // Active display line
            int displayLine = line - firstDisplayLine;

            STMemory mem = (STMemory) computer.getMemory();
            byte[] ram = mem.getRAM();
            int ramSize = mem.getRAMSize();

            switch (resolution) {
                case RES_LOW:
                    renderLowResLine(ram, ramSize, displayLine);
                    break;
                case RES_MEDIUM:
                    renderMedResLine(ram, ramSize, displayLine);
                    break;
                case RES_HIGH:
                    renderHighResLine(ram, ramSize, displayLine);
                    break;
            }
        } else {
            // Border line
            renderBorderLine(line);
        }
    }

    protected void renderLowResLine(byte[] ram, int ramSize, int displayLine) {
        // Screen position: displayLine maps to pixel row
        // with BORDER_TOP offset
        int screenY = displayLine + BORDER_TOP;
        if (screenY < 0 || screenY >= DISPLAY_HEIGHT) return;

        int lineOffset = screenY * DISPLAY_WIDTH;
        if (lineOffset + DISPLAY_WIDTH > pixels.length) return;

        int addr = videoCounter;

        // Left border
        for (int x = 0; x < BORDER_LEFT; x++) {
            pixels[lineOffset + x] = borderColor;
        }

        // 320 pixels = 20 groups × 16 pixels per group
        // Each group = 4 words (4 bitplanes), interleaved
        for (int group = 0; group < 20; group++) {
            int w0 = readWordSafe(ram, ramSize, addr);
            addr += 2;
            int w1 = readWordSafe(ram, ramSize, addr);
            addr += 2;
            int w2 = readWordSafe(ram, ramSize, addr);
            addr += 2;
            int w3 = readWordSafe(ram, ramSize, addr);
            addr += 2;

            for (int bit = 15; bit >= 0; bit--) {
                int colorIdx =
                        ((w0 >> bit) & 1)
                                | (((w1 >> bit) & 1) << 1)
                                | (((w2 >> bit) & 1) << 2)
                                | (((w3 >> bit) & 1) << 3);
                int px = BORDER_LEFT + group * 16 + (15 - bit);
                pixels[lineOffset + px] = rgbPalette[colorIdx];
            }
        }

        // Right border
        for (int x = BORDER_LEFT + LOW_WIDTH; x < DISPLAY_WIDTH; x++) {
            pixels[lineOffset + x] = borderColor;
        }

        videoCounter = addr & 0xFFFFFF;
    }

    protected void renderMedResLine(byte[] ram, int ramSize, int displayLine) {
        int screenY = displayLine + BORDER_TOP;
        if (screenY < 0 || screenY >= DISPLAY_HEIGHT) return;

        int lineOffset = screenY * DISPLAY_WIDTH;
        if (lineOffset + DISPLAY_WIDTH > pixels.length) return;

        int addr = videoCounter;

        // Left border
        for (int x = 0; x < BORDER_LEFT; x++) {
            pixels[lineOffset + x] = borderColor;
        }

        // Medium res: 640x200, 4 colors, 2 bitplanes
        // 40 groups × 2 words per group = 80 bytes per line
        // Display scaled to 320 pixels width
        for (int group = 0; group < 40; group++) {
            int w0 = readWordSafe(ram, ramSize, addr);
            addr += 2;
            int w1 = readWordSafe(ram, ramSize, addr);
            addr += 2;

            for (int bit = 15; bit >= 0; bit--) {
                int colorIdx = ((w0 >> bit) & 1) | (((w1 >> bit) & 1) << 1);
                // Scale 640 -> 320: two source pixels per output pixel
                int px = BORDER_LEFT + (group * 16 + (15 - bit)) / 2;
                if (px >= BORDER_LEFT && px < BORDER_LEFT + LOW_WIDTH) {
                    pixels[lineOffset + px] = rgbPalette[colorIdx];
                }
            }
        }

        // Right border
        for (int x = BORDER_LEFT + LOW_WIDTH; x < DISPLAY_WIDTH; x++) {
            pixels[lineOffset + x] = borderColor;
        }

        videoCounter = addr & 0xFFFFFF;
    }

    protected void renderHighResLine(byte[] ram, int ramSize, int displayLine) {
        // High res: 640x400 mono, scale to 320x200
        int screenY = displayLine / 2 + BORDER_TOP;
        if (displayLine % 2 != 0) {
            // Odd lines: just advance video counter
            videoCounter = (videoCounter + 80) & 0xFFFFFF;
            return;
        }

        if (screenY < 0 || screenY >= DISPLAY_HEIGHT) return;

        int lineOffset = screenY * DISPLAY_WIDTH;
        if (lineOffset + DISPLAY_WIDTH > pixels.length) return;

        int addr = videoCounter;

        for (int x = 0; x < BORDER_LEFT; x++) {
            pixels[lineOffset + x] = 0xFFFFFFFF;
        }

        // 40 words per line, 1 bitplane
        for (int group = 0; group < 40; group++) {
            int w0 = readWordSafe(ram, ramSize, addr);
            addr += 2;

            for (int bit = 15; bit >= 0; bit--) {
                int px = BORDER_LEFT + (group * 16 + (15 - bit)) / 2;
                if (px >= BORDER_LEFT && px < BORDER_LEFT + LOW_WIDTH) {
                    pixels[lineOffset + px] = ((w0 >> bit) & 1) != 0 ? 0xFF000000 : 0xFFFFFFFF;
                }
            }
        }

        for (int x = BORDER_LEFT + LOW_WIDTH; x < DISPLAY_WIDTH; x++) {
            pixels[lineOffset + x] = 0xFFFFFFFF;
        }

        videoCounter = addr & 0xFFFFFF;
    }

    protected void renderBorderLine(int line) {
        // Map absolute scanline to screen Y coordinate
        // Top border: lines from (firstDisplayLine - BORDER_TOP) to
        //             firstDisplayLine - 1
        // Bottom border: lines from (firstDisplayLine + displayHeight)
        //                to end

        int screenY;

        if (line < firstDisplayLine) {
            // Top border
            screenY = line - (firstDisplayLine - BORDER_TOP);
        } else {
            // Bottom border
            screenY = (line - firstDisplayLine) + BORDER_TOP;
        }

        if (screenY < 0 || screenY >= DISPLAY_HEIGHT) return;

        int lineOffset = screenY * DISPLAY_WIDTH;
        if (lineOffset + DISPLAY_WIDTH > pixels.length) return;

        for (int x = 0; x < DISPLAY_WIDTH; x++) {
            pixels[lineOffset + x] = borderColor;
        }
    }

    protected int readWordSafe(byte[] ram, int ramSize, int addr) {
        addr &= 0xFFFFFF;
        if (addr + 1 < ramSize) {
            boardVideo.transfer(2);
            return ((ram[addr] & 0xFF) << 8) | (ram[addr + 1] & 0xFF);
        }
        return 0;
    }

    public int getBorderColor() {
        return rgbPalette[0];
    }

    public void setRendering(boolean value) {
        rendering = value;
    }

    public Dimension getDisplaySize(boolean large) {
        if (resolution == RES_HIGH) {
            return new Dimension(HIGH_WIDTH, HIGH_HEIGHT);
        }
        return DISPLAY_SIZE;
    }

    public int getResolution() {
        return resolution;
    }

    public int getVideoBase() {
        return videoBase;
    }

    public int getVideoCounter() {
        return videoCounter;
    }
}
