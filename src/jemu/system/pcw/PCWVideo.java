/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Roller-RAM renderer for the native 720 by 256 one-bit PCW display.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw;

import jemu.ui.Display;

/** Roller-RAM renderer for the native 720 by 256 one-bit PCW display. */
public final class PCWVideo {
    public static final int WIDTH = 720;
    public static final int HEIGHT = 256;

    private final PCWMemory memory;
    private final PCWPlusVideo plus = new PCWPlusVideo();
    private volatile boolean plusEnabled;

    public boolean isPlusEnabled() {
        return plusEnabled;
    }

    public void setPlusEnabled(boolean enabled) {
        if (plusEnabled != enabled) {
            plus.reset();
            plusEnabled = enabled;
        }
    }

    boolean handlesPlusPort(int port) {
        return plusEnabled && (port == 0x80 || port == 0x81);
    }

    int readPlusPort(int port) {
        return plus.read(port);
    }

    void writePlusPort(int port, int value) {
        plus.write(port, value);
    }

    protected int green = 0xffC5F7C6;
    protected int black = 0xff39513E;
    private Display display;
    private int rollerBase;
    private int scroll;
    private int displayControl;
    private boolean displayEnabled = true;
    private boolean screenEnabled = true;
    private boolean rollerProgrammed;
    private boolean vblank;

    public PCWVideo(PCWMemory memory) {
        this.memory = memory;
    }

    public void setDisplay(Display value) {
        display = value;
    }

    public void set9512(boolean PCW8512, boolean PCW9512) {
        green = PCW9512 ? 0xffC5F7C6 : 0xff48FA96;
        black = PCW9512 ? 0xff39513E : 0xff364D3B;
    }

    public void reset() {
        plus.reset();
        rollerBase = 0;
        scroll = 0;
        displayControl = 0;
        displayEnabled = true;
        screenEnabled = true;
        rollerProgrammed = false;
        vblank = false;
    }

    public void setRollerBase(int value) {
        rollerBase = value & 0xff;
        rollerProgrammed = true;
    }

    public void setScroll(int value) {
        scroll = value & 0xff;
    }

    public void setDisplayControl(int value) {
        displayControl = value & 0xff;
        screenEnabled = (displayControl & 0x40) != 0;
    }

    public void setDisplayEnabled(boolean value) {
        displayEnabled = value;
    }

    public int getRollerBase() {
        return rollerBase;
    }

    public int getScroll() {
        return scroll;
    }

    public boolean isVblank() {
        return vblank;
    }

    public void frame() {
        vblank = true;
        render();
        vblank = false;
    }

    public void render() {
        if (display == null) {
            return;
        }
        int[] pixels = display.getPixels();
        if (pixels == null || pixels.length < WIDTH * HEIGHT) {
            return;
        }
        final boolean inverse = (displayControl & 0x80) != 0;
        final boolean screen = screenEnabled;

        if (!displayEnabled || !screen) {
            java.util.Arrays.fill(pixels, black);
            return;
        }
        if (!rollerProgrammed) {
            java.util.Arrays.fill(pixels, green);
            return;
        }

        int base = (((rollerBase >>> 5) & 7) << 14) | ((rollerBase & 0x1f) << 9);
        for (int y = 0; y < HEIGHT; y++) {
            int rowOffset = y * WIDTH;
            int table = (base + (((y + scroll) & 0xff) * 2)) & 0x3ffff;
            int nextTable = (table + 1) & 0x3ffff;
            if (!memory.wasWritten(table) || !memory.wasWritten(nextTable)) {
                java.util.Arrays.fill(pixels, rowOffset, rowOffset + WIDTH, green);
                continue;
            }
            int word = memory.readPhysical(table) | (memory.readPhysical(nextTable) << 8);
            int rowAddress = ((word & 0xe000) << 1) | ((word & 0x1ff8) << 1) | (word & 7);
            if (plusEnabled && plus.mode() != 0) {
                plus.drawRow(memory, rowAddress, pixels, rowOffset, inverse);
                continue;
            }
            for (int col = 0; col < 90; col++) {
                int source = (rowAddress + col * 8) & 0x3ffff;
                if (!memory.wasWritten(source)) {
                    java.util.Arrays.fill(
                            pixels, rowOffset + col * 8, rowOffset + col * 8 + 8, green);
                    continue;
                }
                int data = memory.readPhysical(source);
                if (inverse) {
                    data ^= 0xff;
                }
                int x = col * 8;
                for (int bit = 0; bit < 8; bit++) {
                    pixels[rowOffset + x + bit] = (data & (0x80 >>> bit)) != 0 ? green : black;
                }
            }
        }
    }
}
