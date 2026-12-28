/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MOS 6561 VIC (Video Interface Chip) - PAL version for VIC-20.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.vic20;

import java.awt.*;
import jemu.core.device.Computer;
import jemu.core.device.sound.*;
import jemu.core.renderer.*;
import jemu.ui.*;

/**
 * MOS 6561 VIC (Video Interface Chip) - PAL version for VIC-20.
 *
 * <p>Cycle-accurate emulation based on VICE vic-cycle.c
 */
public class VIC6560 extends Renderer implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    // ==================== PAL Timing ====================
    private static final int CYCLES_PER_LINE = 71;
    private static final int TOTAL_LINES = 312;
    private static final int PIXELS_PER_CYCLE = 4;
    private static final int TOTAL_WIDTH_PIXELS = CYCLES_PER_LINE * PIXELS_PER_CYCLE; // 284

    // Visible display window (PAL normal borders from VICE)
    //    private static final int FIRST_VISIBLE_LINE = 48;
    //    private static final int LAST_VISIBLE_LINE = 291;
    private static final int FIRST_VISIBLE_LINE = 28;
    private static final int LAST_VISIBLE_LINE = 311;
    private static final int VISIBLE_HEIGHT = LAST_VISIBLE_LINE - FIRST_VISIBLE_LINE; // 283

    // Border cropping
    private static final int LEFT_BORDER_CROP = 24;
    private static final int RIGHT_BORDER_CROP = 36;

    // Screen dimensions after cropping
    public static final int SCREEN_WIDTH =
            TOTAL_WIDTH_PIXELS - LEFT_BORDER_CROP - RIGHT_BORDER_CROP; // 224
    public static final int SCREEN_HEIGHT = VISIBLE_HEIGHT; // 283

    public static final Dimension DISPLAY_SIZE = new Dimension(SCREEN_WIDTH, SCREEN_HEIGHT);

    // Max text columns (PAL)
    private static final int MAX_TEXT_COLS = 32;

    // Pixel width multiplier
    private static final int VIC_PIXEL_WIDTH = 2;

    // ==================== VIC Registers ====================
    protected int[] regs = new int[16];

    // Decoded register values
    protected int screenXOrigin;
    protected int screenYOrigin;
    protected int textCols;
    protected int pendingTextCols;
    protected int textLines;
    protected int charHeight;
    protected int rowIncreaseLine;
    protected int auxiliaryColor;
    protected int backgroundColor;
    protected int borderColor;
    protected int reverseMode;
    protected int volume;

    // Video address bases (14-bit VIC address)
    protected int videoMatrixBase;
    protected int charGenBase;

    // ==================== Raster Engine State ====================
    protected int rasterLine;
    protected int rasterCycle;
    protected int memptr;
    protected int memptrInc;
    protected int rowCounter;
    protected int ycounter;

    // Fetch state machine
    private static final int FETCH_IDLE = 0;
    private static final int FETCH_START = 1;
    private static final int FETCH_MATRIX = 2;
    private static final int FETCH_CHARGEN = 3;
    private static final int FETCH_DONE = 4;
    protected int fetchState;
    protected int bufOffset;

    // Area state
    private static final int AREA_IDLE = 0;
    private static final int AREA_PENDING = 1;
    private static final int AREA_DISPLAY = 2;
    private static final int AREA_DONE = 3;
    protected int area;

    // Display bounds
    protected int displayYStart;
    protected int displayYStop;
    protected int displayXStart;
    protected int displayXStop;
    protected boolean blankThisLine;
    protected boolean lineWasBlank;

    // Fetch buffers
    protected int[] cbuf = new int[MAX_TEXT_COLS + 4];
    protected int[] gbuf = new int[MAX_TEXT_COLS + 4];
    protected int vbuf;

    // ==================== Raster Change Buffers ====================
    private static final int MAX_CHANGES = 64;

    // Background color changes (pixel position -> color)
    protected int[] bgColorChangePos = new int[MAX_CHANGES];
    protected int[] bgColorChangeVal = new int[MAX_CHANGES];
    protected int bgColorChangeCount;

    // Border color changes
    protected int[] borderColorChangePos = new int[MAX_CHANGES];
    protected int[] borderColorChangeVal = new int[MAX_CHANGES];
    protected int borderColorChangeCount;

    // Foreground attribute changes (for character area)
    // Position is in PIXELS from start of line
    protected int[] fgChangePixelPos = new int[MAX_CHANGES];
    protected int[] fgAuxChangeVal = new int[MAX_CHANGES];
    protected int[] fgMcBorderChangeVal = new int[MAX_CHANGES];
    protected int[] fgReverseChangeVal = new int[MAX_CHANGES];
    protected int[] fgHalfCharFlag = new int[MAX_CHANGES]; // NEW: half_char_flag per change
    protected int fgChangeCount;

    // ==================== Rendering State ====================
    protected int renderAuxiliaryColor;
    protected int renderMcBorderColor;
    protected int renderReverse;

    // "Old" values - state BEFORE any change on this line
    protected int oldMcBorderColor;
    protected int oldAuxiliaryColor;
    protected int oldReverse;

    // Line-start values (captured at start of each line)
    protected int lineStartMcBorderColor;
    protected int lineStartAuxiliaryColor;
    protected int lineStartReverse;
    protected int lineStartBgColor;
    protected int lineStartBorderColor;

    protected int mcBorderColor;

    // Half-char flag: determines where in first char the change takes effect
    // 0 = first half (pixels 0-3), 1 = second half (pixels 4-7)
    protected int halfCharFlag;

    // ==================== Memory ====================
    protected VIC20Memory memory;

    // ==================== Palettes ====================
    public int[] palette;
    protected int currentPaletteIndex = 0;

    private static final int[][] PALETTES = {
        // 0: Colodore/VICE
        {
            0xFF000000, 0xFFFFFFFF, 0xFF782922, 0xFF87D6DD,
            0xFF8835A0, 0xFF55A049, 0xFF40318D, 0xFFBFCE72,
            0xFF8B5429, 0xFFCF9F6E, 0xFFBB776D, 0xFFC7FFFF,
            0xFFD8A0E0, 0xFFA5DF9B, 0xFF8A8ACF, 0xFFEFEFB4,
        },
        // 1: Pepto
        {
            0xFF000000, 0xFFFFFFFF, 0xFF9B2D2D, 0xFF63D8C3,
            0xFF9B3FB3, 0xFF4CC94C, 0xFF2A2AB3, 0xFFD8D84C,
            0xFF9B5F2D, 0xFFD89B6F, 0xFFD87D7D, 0xFFA3FFEF,
            0xFFD8A3E7, 0xFF8CF78C, 0xFF7B7BF7, 0xFFF7F7A3,
        },
        // 2: Tobias
        {
            0xFF000000, 0xFFFFFFFF, 0xFF6D3128, 0xFF9ADCDF,
            0xFF8B3FA7, 0xFF6EAB54, 0xFF2E2E96, 0xFFD5DE6E,
            0xFF945E2C, 0xFFD4A86F, 0xFFC58079, 0xFFD1FFFE,
            0xFFD0AADF, 0xFFB0E9A0, 0xFF8E8ECE, 0xFFF3F3B2,
        },
        // 3: Warm CRT
        {
            0xFF000000, 0xFFFCFCFC, 0xFFA02020, 0xFF58D8D8,
            0xFFA848A8, 0xFF48A848, 0xFF2828A8, 0xFFD8D858,
            0xFFA86828, 0xFFD8A858, 0xFFD87878, 0xFF98F8F8,
            0xFFE888E8, 0xFF88E888, 0xFF6868E8, 0xFFF8F898,
        },
    };

    // ==================== Audio ====================
    protected SoundPlayer soundPlayer;

    protected int[] voiceFreq = new int[3];
    protected boolean[] voiceEnabled = new boolean[3];
    protected int[] voiceCount = new int[3];
    protected int[] voiceSreg = new int[3];
    protected float[] voiceOutput = new float[3];
    protected int voiceSregTemp;
    protected int voiceNewBit;

    protected int noiseFreq;
    protected boolean noiseEnabled;
    protected int noiseCount;
    protected int noiseSreg;
    protected int noiseLFSR;
    protected int noiseLFSR0;
    protected int noiseLFSR0old;
    protected int noiseNewBit;
    protected int noiseGate1, noiseGate2, noiseGate3;
    protected int noiseNewLFSR0;
    protected float noiseOutput;

    protected int dividerCounter;
    protected float sampleAccum;
    protected float sampleAccumCount;
    protected float sampleCounter;
    protected float samplePeriod;
    protected float audioSampleMix;
    protected float audioSample;
    protected int audioOutput;
    protected float sampleMag = 0.8f;
    protected float dcAccum;
    protected static final float DC_ADJUST_ALPHA = 0.995f;

    protected static final int SAMPLE_RATE = 44100;
    protected static final int CPU_CLOCK = 1108404;

    // ==================== References ====================
    protected Computer computer;
    protected int frameEvent;
    protected int frameCount;

    // ==================== Constructor ====================
    public VIC6560(Computer computer, int frameEvent) {
        super("VIC 6561");
        this.computer = computer;
        this.frameEvent = frameEvent;

        currentPaletteIndex = 0;
        palette = PALETTES[0];

        initAudio();
    }

    // ==================== Setup ====================
    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
    }

    public void setMemory(VIC20Memory mem) {
        this.memory = mem;
    }

    public Dimension getDisplaySize(boolean large) {
        return DISPLAY_SIZE;
    }

    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    // ==================== Audio Init ====================
    protected void initAudio() {
        soundPlayer = SoundUtil.getSoundPlayer(false);

        samplePeriod = (float) CPU_CLOCK / (float) SAMPLE_RATE;
        sampleCounter = samplePeriod;
        sampleAccum = 0;
        sampleAccumCount = 0;
        dcAccum = 0;
        dividerCounter = 0;

        for (int i = 0; i < 3; i++) {
            voiceFreq[i] = 0;
            voiceEnabled[i] = false;
            voiceCount[i] = 0;
            voiceSreg[i] = 0;
            voiceOutput[i] = 0.5f;
        }
        noiseFreq = 0;
        noiseEnabled = false;
        noiseCount = 0;
        noiseSreg = 0;
        noiseLFSR = 0;
        noiseLFSR0 = 0;
        noiseLFSR0old = 0;
        noiseOutput = 0.5f;
    }

    public SoundPlayer getSoundPlayer() {
        return soundPlayer;
    }

    protected float dcAdjust(float sample) {
        dcAccum = dcAccum * DC_ADJUST_ALPHA + sample * (1.0f - DC_ADJUST_ALPHA);
        return sample - dcAccum;
    }

    // ==================== Raster Change Helpers ====================

    /**
     * Calculate pixel position for current cycle. Based on VICE: "changes of auxiliary color in
     * cycle n is visible at pixel 4*(n-7)+1"
     */
    protected int getChangePixelPos() {
        return (rasterCycle - 6) * PIXELS_PER_CYCLE;
    }

    /**
     * Calculate half_char_flag for current cycle. This determines if change affects first or second
     * half of first character.
     */
    protected int getHalfCharFlag() {
        // Based on VICE's VIC_RASTER_CHAR_FRAC
        return (rasterCycle - 7) & 1;
    }

    /** Add a background color change. */
    protected void addBgColorChange(int pixelPos, int color) {
        if (bgColorChangeCount < MAX_CHANGES) {
            bgColorChangePos[bgColorChangeCount] = pixelPos;
            bgColorChangeVal[bgColorChangeCount] = color;
            bgColorChangeCount++;
        }
    }

    /** Add a border color change. */
    protected void addBorderColorChange(int pixelPos, int color) {
        if (borderColorChangeCount < MAX_CHANGES) {
            borderColorChangePos[borderColorChangeCount] = pixelPos;
            borderColorChangeVal[borderColorChangeCount] = color;
            borderColorChangeCount++;
        }
    }

    /** Add a foreground attribute change. */
    protected void addFgChange(int pixelPos, int aux, int mcBorder, int reverse, int halfChar) {
        if (fgChangeCount < MAX_CHANGES) {
            fgChangePixelPos[fgChangeCount] = pixelPos;
            fgAuxChangeVal[fgChangeCount] = aux;
            fgMcBorderChangeVal[fgChangeCount] = mcBorder;
            fgReverseChangeVal[fgChangeCount] = reverse;
            fgHalfCharFlag[fgChangeCount] = halfChar;
            fgChangeCount++;
        }
    }

    /** Clear all change buffers at start of line. */
    protected void clearChangeBuffers() {
        // Capture line-start values BEFORE clearing
        lineStartMcBorderColor = mcBorderColor;
        lineStartAuxiliaryColor = auxiliaryColor;
        lineStartReverse = reverseMode;
        lineStartBgColor = backgroundColor;
        lineStartBorderColor = borderColor;

        bgColorChangeCount = 0;
        borderColorChangeCount = 0;
        fgChangeCount = 0;
        halfCharFlag = 0;
    }

    // ==================== Register Read ====================
    public int readPort(int address) {
        boardRegisters.transfer(1);
        int reg = address & 0x0F;

        switch (reg) {
            case 0x03:
                return ((rasterLine & 1) << 7) | (regs[3] & 0x7F);
            case 0x04:
                return (rasterLine >> 1) & 0xFF;
            case 0x06:
                return regs[6];
            case 0x07:
                return regs[7];
            case 0x08:
                return 0xFF;
            case 0x09:
                return 0xFF;
            default:
                return regs[reg];
        }
    }

    // ==================== Register Write ====================
    public void writePort(int address, int value) {
        boardRegisters.transfer(-1);
        int reg = address & 0x0F;
        value &= 0xFF;
        regs[reg] = value;

        switch (reg) {
            case 0x00:
                screenXOrigin = value & 0x7F;
                break;

            case 0x01:
                screenYOrigin = value;
                break;

            case 0x02:
                updateVideoBase();
                break;

            case 0x03:
                charHeight = (value & 0x01) != 0 ? 16 : 8;
                rowIncreaseLine = charHeight;
                break;

            case 0x04:
                // Read-only
                break;

            case 0x05:
                updateVideoBase();
                break;

            case 0x0A:
                voiceFreq[0] = value;
                voiceEnabled[0] = (value & 0x80) != 0;
                break;

            case 0x0B:
                voiceFreq[1] = value;
                voiceEnabled[1] = (value & 0x80) != 0;
                break;

            case 0x0C:
                voiceFreq[2] = value;
                voiceEnabled[2] = (value & 0x80) != 0;
                break;

            case 0x0D:
                noiseFreq = value;
                noiseEnabled = (value & 0x80) != 0;
                break;

            case 0x0E:
                handleAuxiliaryColorChange((value >> 4) & 0x0F);
                volume = value & 0x0F;
                break;

            case 0x0F:
                handleColorRegisterChange(value);
                break;
        }
    }

    /** Handle auxiliary color change with proper timing. */
    protected void handleAuxiliaryColorChange(int newAuxColor) {
        if (newAuxColor != auxiliaryColor) {
            int changePixel = getChangePixelPos();
            int hcf = getHalfCharFlag();

            // Record the change with half_char_flag
            addFgChange(changePixel, newAuxColor, mcBorderColor, reverseMode, hcf);

            // Update half_char_flag (used for first-char rendering)
            halfCharFlag = hcf;

            // Save old value before updating
            oldAuxiliaryColor = auxiliaryColor;
            auxiliaryColor = newAuxColor;
        }
    }

    /** Handle $900F register change. */
    protected void handleColorRegisterChange(int value) {
        int newBgColor = (value >> 4) & 0x0F;
        int newBorderColor = value & 0x07;
        int newReverse = (value & 0x08) != 0 ? 0 : 1;

        int changePixel = getChangePixelPos();
        int hcf = getHalfCharFlag();

        if (newBgColor != backgroundColor) {
            addBgColorChange(changePixel, newBgColor);
            backgroundColor = newBgColor;
        }

        if (newBorderColor != borderColor) {
            addBorderColorChange(changePixel, newBorderColor);

            // Also affects multicolor mode
            addFgChange(changePixel, auxiliaryColor, newBorderColor, reverseMode, hcf);
            halfCharFlag = hcf;

            oldMcBorderColor = mcBorderColor;
            mcBorderColor = newBorderColor;
            borderColor = newBorderColor;
        }

        if (newReverse != reverseMode) {
            addFgChange(changePixel, auxiliaryColor, mcBorderColor, newReverse, hcf);
            halfCharFlag = hcf;

            oldReverse = reverseMode;
            reverseMode = newReverse;
        }
    }

    protected void updateVideoBase() {
        videoMatrixBase = ((regs[5] & 0xF0) << 6) | ((regs[2] & 0x80) << 2);
        charGenBase = (regs[5] & 0x0F) << 10;
    }

    // ==================== VIC Address Space ====================
    protected int fixAddress(int addr14) {
        int msb = (~(addr14 & 0x2000) << 2) & 0x8000;
        return (addr14 & 0x1FFF) | msb;
    }

    protected int doFetch(int addr16, int[] colorOut) {
        int data;
        int colorAddr = addr16 & 0x3FF;

        if ((addr16 & 0xF000) == 0x8000) {
            data = memory.readCharROM(addr16 & 0x0FFF);
        } else {
            data = memory.readRAM(addr16 & 0xFFFF);
        }

        colorOut[0] = memory.readColorRAM(colorAddr);
        return data & 0xFF;
    }

    // ==================== Vertical Flip-Flop ====================
    protected void openVerticalFF() {
        area = AREA_PENDING;
        displayYStart = rasterLine;

        if (textLines == 0) {
            closeVerticalFF();
        } else {
            displayYStop = TOTAL_LINES - 1;
        }
    }

    protected void closeVerticalFF() {
        area = AREA_DONE;
        displayYStop = rasterLine;

        if (fetchState != FETCH_IDLE) {
            displayYStop++;
        }
    }

    // ==================== Horizontal Flip-Flop ====================
    protected void openHorizontalFF() {
        int xstart = rasterCycle * PIXELS_PER_CYCLE;
        if (xstart > TOTAL_WIDTH_PIXELS) {
            xstart = TOTAL_WIDTH_PIXELS;
        }
        displayXStart = xstart * VIC_PIXEL_WIDTH;

        fetchState = FETCH_START;
        bufOffset = 4;

        if (area == AREA_PENDING) {
            displayYStart = rasterLine;
            area = AREA_DISPLAY;
        }

        memptrInc = 0;
        textCols = pendingTextCols;
    }

    protected void closeHorizontalFF() {
        fetchState = FETCH_DONE;
    }

    protected void startFetch() {
        textCols = pendingTextCols;

        int xstop = displayXStart / VIC_PIXEL_WIDTH + textCols * 8;
        if (xstop >= TOTAL_WIDTH_PIXELS) {
            xstop = TOTAL_WIDTH_PIXELS - 1;
        }
        displayXStop = xstop * VIC_PIXEL_WIDTH;

        if (textCols > 0) {
            blankThisLine = false;
            fetchState = FETCH_MATRIX;
        } else {
            closeHorizontalFF();
        }
    }

    // ==================== Fetch State Machine ====================
    protected void doFetchCycle() {
        int addr;
        int[] colorTemp = new int[1];

        switch (fetchState) {
            case FETCH_IDLE:
            case FETCH_DONE:
            default:
                break;

            case FETCH_START:
                if (--bufOffset == 0) {
                    startFetch();
                }
                break;

            case FETCH_MATRIX:
                addr = videoMatrixBase + memptr + bufOffset;
                vbuf = doFetch(fixAddress(addr), colorTemp);
                cbuf[bufOffset] = colorTemp[0];
                fetchState = FETCH_CHARGEN;
                break;

            case FETCH_CHARGEN:
                addr = charGenBase + (vbuf * charHeight + (ycounter & ((charHeight >> 1) | 7)));
                int[] dummy = new int[1];
                gbuf[bufOffset] = doFetch(fixAddress(addr), dummy);

                bufOffset++;

                if (ycounter == (charHeight - 1)) {
                    memptrInc = bufOffset;
                }

                if (bufOffset >= textCols) {
                    closeHorizontalFF();
                } else {
                    fetchState = FETCH_MATRIX;
                }
                break;
        }
    }

    // ==================== Memptr Handling ====================
    protected void handleMemptr() {
        if (rowIncreaseLine == ycounter || 2 * rowIncreaseLine == ycounter) {
            ycounter = 0;
            memptrInc = lineWasBlank ? 0 : textCols;
            rowCounter++;
            if (rowCounter == textLines) {
                closeVerticalFF();
            }
        }

        memptr += memptrInc;
        memptrInc = 0;
    }

    // ==================== Latch Functions ====================
    protected void latchColumns() {
        pendingTextCols = Math.min(regs[2] & 0x7F, MAX_TEXT_COLS);
    }

    protected void latchRows() {
        textLines = (regs[3] & 0x7E) >> 1;
    }

    // ==================== End of Line ====================
    protected void endOfLine() {
        lineWasBlank = blankThisLine;

        renderLine();
        clearChangeBuffers();

        rasterCycle = 0;

        if (area == AREA_DISPLAY) {
            ycounter++;
        }

        fetchState = FETCH_IDLE;
        blankThisLine = true;
        rasterLine++;
    }

    // ==================== End of Frame ====================
    protected void endOfFrame() {
        if (area != AREA_DONE) {
            closeVerticalFF();
            displayYStop = rasterLine - 1;
        }

        rowCounter = 0;
        rasterLine = 0;
        area = AREA_IDLE;
        displayYStart = -1;
        displayYStop = -1;
        ycounter = 0;
        memptr = 0;
        memptrInc = 0;
        blankThisLine = true;

        frameCount++;

        // Sync old values for next frame
        oldMcBorderColor = mcBorderColor;
        oldAuxiliaryColor = auxiliaryColor;
        oldReverse = reverseMode;

        computer.event(frameEvent);
    }

    // ==================== Line Rendering ====================

    /** Check if foreground attributes changed on this line. */
    protected boolean hasFgAttributeChanges() {
        return (mcBorderColor != lineStartMcBorderColor)
                || (auxiliaryColor != lineStartAuxiliaryColor)
                || (reverseMode != lineStartReverse);
    }

    /**
     * Render the first character with special handling for mid-char attribute changes. Based on
     * VICE vic-draw.c draw() function.
     *
     * @return The pixel position after the first character (8 pixels)
     */
    protected void renderFirstCharSpecial(
            int lineOffset,
            int charStartPixel,
            int screenXStart,
            int bgRGB,
            int charByte,
            int colorByte) {
        boolean multicolor = (colorByte & 0x08) != 0;
        int fgColorIndex = colorByte & 0x07;

        // Get the half_char_flag from the first change (if any)
        int hcf = (fgChangeCount > 0) ? fgHalfCharFlag[0] : 0;

        // Old values (before change)
        int oldAux = lineStartAuxiliaryColor;
        int oldMcb = lineStartMcBorderColor;
        int oldRev = lineStartReverse;

        // New values (after change)
        int newAux = auxiliaryColor;
        int newMcb = mcBorderColor;
        int newRev = reverseMode;

        for (int x = 0; x < 8; x++) {
            int screenX = screenXStart + x;
            if (screenX < 0 || screenX >= SCREEN_WIDTH) continue;

            int useAux, useMcb, useRev;

            if (hcf == 0) {
                // Change in first half of character
                if (x == 0) {
                    // First pixel: use old values
                    useAux = oldAux;
                    useMcb = oldMcb;
                    useRev = oldRev;
                } else if (x < 3) {
                    // Pixels 1-2: new aux/mcborder, old reverse
                    useAux = newAux;
                    useMcb = newMcb;
                    useRev = oldRev;
                } else {
                    // Pixels 3-7: all new values
                    useAux = newAux;
                    useMcb = newMcb;
                    useRev = newRev;
                }
            } else {
                // Change in second half of character
                if (x < 5) {
                    // Pixels 0-4: use old values
                    useAux = oldAux;
                    useMcb = oldMcb;
                    useRev = oldRev;
                } else if (x < 7) {
                    // Pixels 5-6: new aux/mcborder, old reverse
                    useAux = newAux;
                    useMcb = newMcb;
                    useRev = oldRev;
                } else {
                    // Pixel 7: all new values
                    useAux = newAux;
                    useMcb = newMcb;
                    useRev = newRev;
                }
            }

            // Render the pixel
            if (multicolor) {
                int bitPair = x >> 1;
                int shift = 6 - (bitPair << 1);
                int colorSel = (charByte >> shift) & 0x03;

                switch (colorSel) {
                    case 0:
                        pixels[lineOffset + screenX] = bgRGB;
                        break;
                    case 1:
                        pixels[lineOffset + screenX] = palette[useMcb];
                        break;
                    case 2:
                        pixels[lineOffset + screenX] = palette[fgColorIndex];
                        break;
                    case 3:
                        pixels[lineOffset + screenX] = palette[useAux];
                        break;
                }
            } else {
                int dr = (useRev != 0) ? (~charByte & 0xFF) : charByte;
                boolean pixelOn = ((dr >> (7 - x)) & 1) != 0;

                if (pixelOn) {
                    pixels[lineOffset + screenX] = palette[fgColorIndex];
                } else {
                    pixels[lineOffset + screenX] = bgRGB;
                }
            }
        }
    }

    /** Render one completed scanline. */
    protected void renderLine() {
        if (pixels == null || memory == null) {
            return;
        }

        int screenY = rasterLine - FIRST_VISIBLE_LINE;
        if (screenY < 0 || screenY >= SCREEN_HEIGHT) {
            return;
        }

        int lineOffset = screenY * SCREEN_WIDTH;
        if (lineOffset + SCREEN_WIDTH > pixels.length) {
            return;
        }

        boolean hasCharDisplay =
                !blankThisLine
                        && (area == AREA_DISPLAY || area == AREA_DONE)
                        && rasterLine >= displayYStart
                        && rasterLine <= displayYStop;

        int charStartPixel = displayXStart / VIC_PIXEL_WIDTH;
        int charEndPixel = charStartPixel + textCols * 8;

        // Check if we need special first-char handling
        boolean needsFirstCharSpecial = hasCharDisplay && hasFgAttributeChanges();

        // Current render colors (start with line-start values)
        int currentBgColor = lineStartBgColor;
        int currentBorderColor = lineStartBorderColor;
        renderAuxiliaryColor = lineStartAuxiliaryColor;
        renderMcBorderColor = lineStartMcBorderColor;
        renderReverse = lineStartReverse;

        // Track which change index we're at
        int nextBgChange = 0;
        int nextBorderChange = 0;
        int nextFgChange = 0;

        // Track if first char was already rendered specially
        boolean firstCharDone = false;

        for (int screenX = 0; screenX < SCREEN_WIDTH; screenX++) {
            int rasterX = screenX + LEFT_BORDER_CROP;

            // Apply any pending background color changes
            while (nextBgChange < bgColorChangeCount && rasterX >= bgColorChangePos[nextBgChange]) {
                currentBgColor = bgColorChangeVal[nextBgChange];
                nextBgChange++;
            }

            // Apply any pending border color changes
            while (nextBorderChange < borderColorChangeCount
                    && rasterX >= borderColorChangePos[nextBorderChange]) {
                currentBorderColor = borderColorChangeVal[nextBorderChange];
                nextBorderChange++;
            }

            // Apply any pending foreground attribute changes
            while (nextFgChange < fgChangeCount && rasterX >= fgChangePixelPos[nextFgChange]) {
                renderAuxiliaryColor = fgAuxChangeVal[nextFgChange];
                renderMcBorderColor = fgMcBorderChangeVal[nextFgChange];
                renderReverse = fgReverseChangeVal[nextFgChange];
                nextFgChange++;
            }

            int borderRGB = palette[currentBorderColor];
            int bgRGB = palette[currentBgColor];

            // Not in character display area?
            if (!hasCharDisplay) {
                pixels[lineOffset + screenX] = borderRGB;
                continue;
            }

            // In border area?
            if (rasterX < charStartPixel || rasterX >= charEndPixel) {
                pixels[lineOffset + screenX] = borderRGB;
                continue;
            }

            int relX = rasterX - charStartPixel;
            int col = relX >> 3;
            int pixelInChar = relX & 7;

            if (col < 0 || col >= textCols) {
                pixels[lineOffset + screenX] = borderRGB;
                continue;
            }

            // Special handling for first character when attributes changed
            if (col == 0 && needsFirstCharSpecial && !firstCharDone) {
                int charByte = gbuf[0] & 0xFF;
                int colorByte = cbuf[0] & 0xFF;
                int screenXStart = screenX - pixelInChar;

                renderFirstCharSpecial(
                        lineOffset, charStartPixel, screenXStart, bgRGB, charByte, colorByte);
                firstCharDone = true;

                // Skip to end of first character
                screenX = screenXStart + 7;
                continue;
            }

            int charByte = gbuf[col] & 0xFF;
            int colorByte = cbuf[col] & 0xFF;
            boolean multicolor = (colorByte & 0x08) != 0;
            int fgColorIndex = colorByte & 0x07;

            if (multicolor) {
                int bitPair = pixelInChar >> 1;
                int shift = 6 - (bitPair << 1);
                int colorSel = (charByte >> shift) & 0x03;

                switch (colorSel) {
                    case 0:
                        pixels[lineOffset + screenX] = bgRGB;
                        break;
                    case 1:
                        pixels[lineOffset + screenX] = palette[renderMcBorderColor];
                        break;
                    case 2:
                        pixels[lineOffset + screenX] = palette[fgColorIndex];
                        break;
                    case 3:
                        pixels[lineOffset + screenX] = palette[renderAuxiliaryColor];
                        break;
                }
            } else {
                int dr;
                if (renderReverse != 0) {
                    dr = ~charByte & 0xFF;
                } else {
                    dr = charByte;
                }

                boolean pixelOn = ((dr >> (7 - pixelInChar)) & 1) != 0;
                if (pixelOn) {
                    pixels[lineOffset + screenX] = palette[fgColorIndex];
                } else {
                    pixels[lineOffset + screenX] = bgRGB;
                }
            }
        }
    }

    // ==================== Main Cycle ====================
    @Override
    public void cycle() {
        if (memory == null) return;

        if (area == AREA_IDLE) {
            if (regs[1] == (rasterLine >> 1)) {
                openVerticalFF();
            }
        }

        rasterCycle++;

        if (rasterCycle == CYCLES_PER_LINE) {
            endOfLine();

            if (rasterLine >= TOTAL_LINES) {
                endOfFrame();
            }
        }

        if (area == AREA_DISPLAY || area == AREA_PENDING) {
            if (fetchState == FETCH_IDLE && (regs[0] & 0x7F) == rasterCycle) {
                openHorizontalFF();
            }

            if (area == AREA_DISPLAY && rasterCycle == 0) {
                handleMemptr();
            }
        }

        if (rasterLine == 0 && rasterCycle == 2) {
            latchRows();
        }

        if (rasterCycle == 1) {
            latchColumns();
        }

        doFetchCycle();
        tickAudio();
    }

    // ==================== Audio ====================
    protected void tickVoice(int v) {
        voiceCount[v] = (voiceCount[v] + 1) & 0x7F;
        if (voiceCount[v] == 127) {
            voiceCount[v] = voiceFreq[v];
            voiceSregTemp = voiceSreg[v];
            voiceNewBit = (~((voiceSregTemp & 128) >> 7)) & 1;
            if (voiceEnabled[v]) {
                voiceSregTemp = ((voiceSregTemp << 1) | voiceNewBit) & 0xFF;
            } else {
                voiceSregTemp = (voiceSregTemp << 1) & 0xFF;
            }
            voiceSreg[v] = voiceSregTemp;
        }
        if (voiceEnabled[v]) {
            voiceOutput[v] = ((voiceSreg[v] & 1) != 0) ? 1.0f : 0.0f;
        } else {
            voiceOutput[v] = 0.5f;
        }
    }

    protected void tickNoise() {
        noiseCount = (noiseCount + 1) & 0x7F;
        if (noiseCount == 127) {
            noiseCount = noiseFreq;

            noiseLFSR0 = noiseLFSR & 1;

            if (noiseLFSR0old == 0 && noiseLFSR0 == 1) {
                noiseNewBit = (~((noiseSreg & 128) >> 7)) & 1;
                if (noiseEnabled) {
                    noiseSreg = ((noiseSreg << 1) | noiseNewBit) & 0xFF;
                } else {
                    noiseSreg = (noiseSreg << 1) & 0xFF;
                }
            }

            noiseLFSR0old = noiseLFSR0;
            noiseGate1 = ((noiseLFSR >> 3) ^ (noiseLFSR >> 12)) & 1;
            noiseGate2 = ((noiseLFSR >> 14) ^ (noiseLFSR >> 15)) & 1;
            noiseGate3 = (~(noiseGate1 ^ noiseGate2)) & 1;
            noiseNewLFSR0 = noiseGate3 & (noiseEnabled ? 1 : 0);
            noiseLFSR = ((noiseLFSR << 1) | noiseNewLFSR0) & 0xFFFF;
        }
        if (noiseEnabled) {
            noiseOutput = ((noiseSreg & 1) != 0) ? 1.0f : 0.0f;
        } else {
            noiseOutput = 0.5f;
        }
    }

    protected void tickAudio() {
        dividerCounter = (dividerCounter + 1) & 0xFF;

        if ((dividerCounter & 15) == 0) {
            tickVoice(0);
        }
        if ((dividerCounter & 7) == 0) {
            tickVoice(1);
        }
        if ((dividerCounter & 3) == 0) {
            tickVoice(2);
        }
        if ((dividerCounter & 1) == 0) {
            tickNoise();
        }

        // Accumulate sample data (will be consumed by writeAudio)
        sampleAccum += voiceOutput[0] + voiceOutput[1] + voiceOutput[2] + noiseOutput;
        sampleAccumCount += 1.0f;
    }

    public void writeAudio() {
        if (soundPlayer == null) return;

        audioSampleMix = 0;
        if (sampleAccumCount > 0) {
            audioSampleMix = (sampleAccum / sampleAccumCount) * (volume / 15.0f);
        }
        sampleAccum = 0;
        sampleAccumCount = 0;

        audioSample = dcAdjust(audioSampleMix) * sampleMag;

        audioOutput = (int) ((audioSample * 128) + 128);
        if (audioOutput < 0) audioOutput = 0;
        if (audioOutput > 255) audioOutput = 255;

        soundPlayer.writeMono(audioOutput);
    }

    // ==================== Palette ====================
    public void setPalette(int index) {
        if (index >= 0 && index < PALETTES.length) {
            currentPaletteIndex = index;
            palette = PALETTES[currentPaletteIndex];
        }
    }

    public void setNextPalette() {
        currentPaletteIndex = (currentPaletteIndex + 1) % PALETTES.length;
        palette = PALETTES[currentPaletteIndex];
    }

    public int getPaletteIndex() {
        return currentPaletteIndex;
    }

    public int getNumPalettes() {
        return PALETTES.length;
    }

    // ==================== Reset ====================
    @Override
    public void reset() {
        super.reset();

        for (int i = 0; i < 16; i++) {
            regs[i] = 0;
        }

        regs[0] = 0x0C;
        regs[1] = 0x26;
        regs[2] = 0x96;
        regs[3] = 0x2E;
        regs[5] = 0xF0;
        regs[14] = 0x00;
        regs[15] = 0x1B;

        screenXOrigin = regs[0] & 0x7F;
        screenYOrigin = regs[1];
        pendingTextCols = Math.min(regs[2] & 0x7F, MAX_TEXT_COLS);
        textCols = pendingTextCols;
        textLines = (regs[3] & 0x7E) >> 1;
        charHeight = (regs[3] & 0x01) != 0 ? 16 : 8;
        rowIncreaseLine = charHeight;
        updateVideoBase();
        auxiliaryColor = (regs[14] >> 4) & 0x0F;
        volume = regs[14] & 0x0F;
        backgroundColor = (regs[15] >> 4) & 0x0F;
        borderColor = regs[15] & 0x07;
        mcBorderColor = borderColor;
        reverseMode = (regs[15] & 0x08) != 0 ? 0 : 1;
        oldMcBorderColor = mcBorderColor;
        oldAuxiliaryColor = auxiliaryColor;
        oldReverse = reverseMode;

        lineStartMcBorderColor = mcBorderColor;
        lineStartAuxiliaryColor = auxiliaryColor;
        lineStartReverse = reverseMode;
        lineStartBgColor = backgroundColor;
        lineStartBorderColor = borderColor;

        halfCharFlag = 0;

        rasterLine = 0;
        rasterCycle = 0;
        memptr = 0;
        memptrInc = 0;
        rowCounter = 0;
        ycounter = 0;
        fetchState = FETCH_IDLE;
        area = AREA_IDLE;
        displayYStart = -1;
        displayYStop = -1;
        blankThisLine = true;
        lineWasBlank = true;
        frameCount = 0;

        for (int i = 0; i < cbuf.length; i++) {
            cbuf[i] = 0;
            gbuf[i] = 0;
        }

        clearChangeBuffers();

        for (int i = 0; i < 3; i++) {
            voiceFreq[i] = 0;
            voiceEnabled[i] = false;
            voiceCount[i] = 0;
            voiceSreg[i] = 0;
            voiceOutput[i] = 0.5f;
        }
        noiseFreq = 0;
        noiseEnabled = false;
        noiseCount = 0;
        noiseSreg = 0;
        noiseLFSR = 0;
        noiseLFSR0 = 0;
        noiseLFSR0old = 0;
        noiseOutput = 0.5f;
        dividerCounter = 0;
        volume = 0;
        sampleAccum = 0;
        sampleAccumCount = 0;
        sampleCounter = samplePeriod;
        dcAccum = 0;

        if (pixels != null) {
            int bc = palette[borderColor];
            for (int i = 0; i < pixels.length; i++) {
                pixels[i] = bc;
            }
        }
    }

    /**
     * Restores the VIC register state + raster position from a snapshot (shared JAMSI↔JEMU format).
     * Re-derives every decoded field from the registers (same code path as a register write) and
     * resets the fetch pipeline to a clean state — the vertical/horizontal flip-flops re-open on
     * the next line, so the picture converges within one frame.
     */
    public void applySnapshot(int[] regs, int rasterLine, int rasterCycle) {
        for (int i = 0; i < 16; i++) {
            this.regs[i] = regs[i] & 0xFF;
        }
        screenXOrigin = this.regs[0] & 0x7F;
        screenYOrigin = this.regs[1];
        pendingTextCols = Math.min(this.regs[2] & 0x7F, MAX_TEXT_COLS);
        textCols = pendingTextCols;
        textLines = (this.regs[3] & 0x7E) >> 1;
        charHeight = (this.regs[3] & 0x01) != 0 ? 16 : 8;
        rowIncreaseLine = charHeight;
        updateVideoBase();
        auxiliaryColor = (this.regs[14] >> 4) & 0x0F;
        volume = this.regs[14] & 0x0F;
        backgroundColor = (this.regs[15] >> 4) & 0x0F;
        borderColor = this.regs[15] & 0x07;
        mcBorderColor = borderColor;
        reverseMode = (this.regs[15] & 0x08) != 0 ? 0 : 1;
        oldMcBorderColor = mcBorderColor;
        oldAuxiliaryColor = auxiliaryColor;
        oldReverse = reverseMode;
        lineStartMcBorderColor = mcBorderColor;
        lineStartAuxiliaryColor = auxiliaryColor;
        lineStartReverse = reverseMode;
        lineStartBgColor = backgroundColor;
        lineStartBorderColor = borderColor;
        halfCharFlag = 0;
        // Audio register mirrors
        voiceFreq[0] = this.regs[0x0A];
        voiceEnabled[0] = (this.regs[0x0A] & 0x80) != 0;
        voiceFreq[1] = this.regs[0x0B];
        voiceEnabled[1] = (this.regs[0x0B] & 0x80) != 0;
        voiceFreq[2] = this.regs[0x0C];
        voiceEnabled[2] = (this.regs[0x0C] & 0x80) != 0;
        noiseFreq = this.regs[0x0D];
        noiseEnabled = (this.regs[0x0D] & 0x80) != 0;
        // Raster position + clean fetch pipeline
        this.rasterLine = rasterLine;
        this.rasterCycle = rasterCycle;
        memptr = 0;
        memptrInc = 0;
        rowCounter = 0;
        ycounter = 0;
        fetchState = FETCH_IDLE;
        bufOffset = 4;
        area = AREA_IDLE;
        displayYStart = -1;
        displayYStop = -1;
        blankThisLine = true;
        lineWasBlank = true;
        for (int i = 0; i < cbuf.length; i++) {
            cbuf[i] = 0;
            gbuf[i] = 0;
        }
        clearChangeBuffers();
    }

    /** Restores the audio generator state (voice/noise counters, LFSR, output) from a snapshot. */
    public void applySnapshotAudio(
            int[] vFreq,
            boolean[] vEnabled,
            int[] vCount,
            int[] vSreg,
            float[] vOutput,
            int nFreq,
            boolean nEnabled,
            int nCount,
            int nSreg,
            int nLFSR,
            int nLFSR0,
            int nLFSR0old,
            float nOutput,
            int divCounter,
            int vol) {
        for (int i = 0; i < 3; i++) {
            voiceFreq[i] = vFreq[i];
            voiceEnabled[i] = vEnabled[i];
            voiceCount[i] = vCount[i];
            voiceSreg[i] = vSreg[i];
            voiceOutput[i] = vOutput[i];
        }
        noiseFreq = nFreq;
        noiseEnabled = nEnabled;
        noiseCount = nCount;
        noiseSreg = nSreg;
        noiseLFSR = nLFSR;
        noiseLFSR0 = nLFSR0;
        noiseLFSR0old = nLFSR0old;
        noiseOutput = nOutput;
        dividerCounter = divCounter;
        volume = vol;
    }

    // ==================== Debug ====================
    public String getStateInfo() {
        return String.format(
                "VIC: line=%d cyc=%d area=%d fetch=%d cols=%d rows=%d "
                        + "memptr=%d ycnt=%d charH=%d rowCnt=%d "
                        + "bg=%d bord=%d aux=%d rev=%d vol=%d hcf=%d fgChg=%d pixels=%s",
                rasterLine,
                rasterCycle,
                area,
                fetchState,
                textCols,
                textLines,
                memptr,
                ycounter,
                charHeight,
                rowCounter,
                backgroundColor,
                borderColor,
                auxiliaryColor,
                reverseMode,
                volume,
                halfCharFlag,
                fgChangeCount,
                pixels != null ? String.valueOf(pixels.length) : "null");
    }

    public int getFrameCount() {
        return frameCount;
    }

    public int getRasterLine() {
        return rasterLine;
    }

    public int getRasterCycle() {
        return rasterCycle;
    }
}
