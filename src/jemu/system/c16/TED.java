/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MOS 7360/8360 TED (Text Editing Device) Emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// =============================================================================
// FILE: jemu/system/c16/TED.java
// =============================================================================
package jemu.system.c16;

import java.awt.*;
import jemu.core.renderer.*;
import jemu.core.device.sound.*;

/**
 * MOS 7360/8360 TED (Text Editing Device) Emulation.
 *
 * <p>Registers $FF00-$FF3F, of which $FF00-$FF1F are the main set.
 *
 * <p>Functions: - Video generation: 40×25 text, multicolor text, hires bitmap, multicolor bitmap,
 * extended color text - 128 colors (16 hues × 8 luminances), color 0 = always black - Sound: 2
 * voices (square + noise), 10-bit frequency, 4-bit volume, DA mode - 3 Timers (T1 = reloading,
 * T2/T3 = free-running) with IRQ - Raster compare IRQ - Keyboard scanning - ROM/RAM bank switching
 */
public class TED extends Renderer {

    // ========================================================================
    // PAL timing constants
    // ========================================================================
    public static final int CYCLES_PER_LINE = 114;
    public static final int SCREEN_HEIGHT_PAL = 312;
    public static final int VSYNC_LINE = 257;

    // Screen geometry
    public static final int SCREEN_XPIX = 320;
    public static final int SCREEN_YPIX = 200;
    public static final int TEXTCOLS = 40;
    public static final int TEXTLINES = 25;

    // Border
    public static final int BORDER_LEFT = 32;
    public static final int BORDER_RIGHT = 32;
    public static final int DISPLAY_WIDTH = BORDER_LEFT + SCREEN_XPIX + BORDER_RIGHT; // 384
    public static final int DISPLAY_HEIGHT = 252;

    // First/last visible raster lines
    public static final int FIRST_VISIBLE_LINE = 20;
    public static final int LAST_VISIBLE_LINE = FIRST_VISIBLE_LINE + DISPLAY_HEIGHT; // 252

    // 25/24 row boundaries
    public static final int ROW25_START = 44;
    public static final int ROW25_STOP = 244; // 0xCC
    public static final int ROW24_START = 48;
    public static final int ROW24_STOP = 240; // 0xC8

    // DMA range
    public static final int FIRST_DMA_LINE = 40;
    public static final int LAST_DMA_LINE = 243; // 0xCB

    // Fetch cycle
    public static final int FETCH_CYCLE = 4;

    // Color count
    public static final int NUM_COLORS = 128;

    // ========================================================================
    // State
    // ========================================================================
    protected C16 computer;
    protected C16Memory memory;

    // Registers
    protected int[] regs = new int[64];

    // Timing
    protected int cycleLine = 0;
    protected int rasterCounter = 0;
    protected int tvLine = 0;

    // Video mode
    protected int yScroll = 0;
    protected int xScroll = 0;
    protected boolean screenEnabled = false;
    protected boolean is25Rows = true;
    protected boolean is40Cols = true;
    protected boolean reverseMode = false;

    // Video mode bits
    protected boolean bitmapMode = false;
    protected boolean multicolorMode = false;
    protected boolean extColorMode = false;
    protected int videoMode = 0;

    // Memory pointers (computed from registers)
    protected int screenBase = 0;
    protected int colorBase = 0;
    protected int charBase = 0;
    protected int bitmapBase = 0;
    protected boolean videoRomSelect = false;

    // Line buffers
    protected int[] vbuf = new int[TEXTCOLS];
    protected int[] cbuf = new int[TEXTCOLS];
    protected int[] cbufTmp = new int[TEXTCOLS];

    // Counters
    protected int memPtr = 0;
    protected int memPtrCol = 0;
    protected int memCounter = 0;
    protected int memCounterInc = TEXTCOLS;
    protected int yCounter = 0;
    protected int chrPosCount = 0;

    // State machine
    protected boolean allowBadLines = false;
    protected boolean badLine = false;
    protected boolean idleState = true;
    protected boolean forceDisplayState = false;
    protected boolean memoryFetchDone = false;
    protected boolean characterFetchOn = false;

    // Cursor
    protected int cursorPos = 0;
    protected int cursorPhase = 0;
    protected boolean cursorVisible = false;

    // IRQ
    protected int irqStatus = 0;
    protected int rasterIrqLine = 0;

    // Timers
    protected long timer1Value = 0;
    protected int timer1Latch = 0;
    protected boolean timer1Running = false;

    protected long timer2Value = 0;
    protected boolean timer2Running = false;

    protected long timer3Value = 0;
    protected boolean timer3Running = false;

    // Colors
    protected int bgColor0 = 0;
    protected int bgColor1 = 0;
    protected int bgColor2 = 0;
    protected int bgColor3 = 0;
    protected int borderColor = 0;

    // Keyboard
    protected int kbdVal = 0xff;

    // Clock mode
    protected boolean fastMode = true;

    // Sound
    protected TEDSound sound;

    // Rendering
    protected boolean rendering = true;

    // Palette
    protected int[] palette = new int[NUM_COLORS];

    // Display sizes
    protected static final Dimension SIZE_NORMAL = new Dimension(DISPLAY_WIDTH, DISPLAY_HEIGHT);

    // ========================================================================
    // Constructor
    // ========================================================================
    public TED(C16 computer) {
        super("MOS 7360/8360 TED");
        this.computer = computer;
        sound = new TEDSound();
        initPalette();
        reset();
    }

    // ========================================================================
    // Palette - 128 colors
    // ========================================================================
    protected void initPalette() {
        // Luminance levels (from VICE ted-color.c "colodore" values)
        double[] lum = {32, 48, 64, 80, 120, 144, 192, 256};

        // Hue angles for the 16 base colors (degrees)
        // 0=black(no hue), 1=white(no hue), 2-15 have color
        double[] hue = {
            0, // 0: Black
            0, // 1: White
            112.5, // 2: Red
            -67.5, // 3: Cyan
            -112.5, // 4: Purple
            67.5, // 5: Green
            0.0, // 6: Blue
            180.0, // 7: Yellow
            135.0, // 8: Orange
            157.5, // 9: Brown
            -157.5, // 10: Yellow-Green
            90.0, // 11: Pink
            -90.0, // 12: Blue-Green
            -22.5, // 13: Light Blue
            22.5, // 14: Dark Blue
            -135.0 // 15: Light Green
        };

        double sat = 48.0;

        for (int l = 0; l < 8; l++) {
            double y = lum[l] / 256.0;
            for (int c = 0; c < 16; c++) {
                int idx = l * 16 + c;
                if (c == 0) {
                    palette[idx] = 0xff000000; // Always black
                } else if (c == 1) {
                    int v = Math.min(255, (int) (y * 255));
                    palette[idx] = 0xff000000 | (v << 16) | (v << 8) | v;
                } else {
                    double angle = hue[c] * Math.PI / 180.0;
                    double u = (sat / 256.0) * Math.cos(angle);
                    double v = (sat / 256.0) * Math.sin(angle);
                    double r = y + 1.140 * v;
                    double g = y - 0.396 * u - 0.581 * v;
                    double b = y + 2.029 * u;
                    int ri = Math.max(0, Math.min(255, (int) (r * 255)));
                    int gi = Math.max(0, Math.min(255, (int) (g * 255)));
                    int bi = Math.max(0, Math.min(255, (int) (b * 255)));
                    palette[idx] = 0xff000000 | (ri << 16) | (gi << 8) | bi;
                }
            }
        }
    }

    // ========================================================================
    // Memory / Display / Sound accessors
    // ========================================================================
    public void setMemory(C16Memory mem) {
        this.memory = mem;
    }

    public TEDSound getSound() {
        return sound;
    }

    public SoundPlayer getSoundPlayer() {
        return computer.soundPlayer;
    }

    public Dimension getDisplaySize(boolean large) {
        return SIZE_NORMAL;
    }

    public void setRendering(boolean value) {
        rendering = value;
    }

    // ========================================================================
    // Reset
    // ========================================================================
    @Override
    public void reset() {
        for (int i = 0; i < 64; i++) {
            regs[i] = 0;
        }

        cycleLine = 0;
        rasterCounter = VSYNC_LINE;
        tvLine = 0;

        videoMode = 0;
        yScroll = 0;
        xScroll = 0;
        screenEnabled = false;
        is25Rows = true;
        is40Cols = true;
        reverseMode = false;
        bitmapMode = false;
        multicolorMode = false;
        extColorMode = false;

        screenBase = 0;
        colorBase = 0;
        charBase = 0;
        bitmapBase = 0;
        videoRomSelect = false;

        for (int i = 0; i < TEXTCOLS; i++) {
            vbuf[i] = cbuf[i] = cbufTmp[i] = 0;
        }

        memPtr = 0;
        memPtrCol = 0;
        memCounter = 0;
        memCounterInc = TEXTCOLS;
        yCounter = 0;
        chrPosCount = 0;

        allowBadLines = false;
        badLine = false;
        idleState = true;
        forceDisplayState = false;
        memoryFetchDone = false;
        characterFetchOn = false;

        cursorPos = 0;
        cursorPhase = 0;
        cursorVisible = false;

        irqStatus = 0;
        rasterIrqLine = 0;

        timer1Value = 0xffff * 2;
        timer1Latch = 0xffff;
        timer1Running = false;
        timer2Value = 0xffff * 2;
        timer2Running = false;
        timer3Value = 0xffff * 2;
        timer3Running = false;

        bgColor0 = bgColor1 = bgColor2 = bgColor3 = 0;
        borderColor = 0;
        kbdVal = 0xff;
        fastMode = true;

        sound.reset();
    }

    // ========================================================================
    // Register read ($FF00-$FF3F)
    // ========================================================================
    public int readRegister(int addr) {
        addr &= 0x3f;

        switch (addr) {
            case 0x00:
                return (int) ((timer1Value >> 1) & 0xff);
            case 0x01:
                return (int) ((timer1Value >> 9) & 0xff);
            case 0x02:
                return (int) ((timer2Value >> 1) & 0xff);
            case 0x03:
                return (int) ((timer2Value >> 9) & 0xff);
            case 0x04:
                return (int) ((timer3Value >> 1) & 0xff);
            case 0x05:
                return (int) ((timer3Value >> 9) & 0xff);

            case 0x08:
                return kbdVal;

            case 0x09:
                return (irqStatus & 0x5e) | 0x25 | (irqStatus & 0x80);

            case 0x0a:
                return (regs[0x0a] & 0x5f) | 0xa0;

            case 0x0e:
                return sound.readRegister(0x0e);
            case 0x0f:
                return sound.readRegister(0x0f);
            case 0x10:
                return sound.readRegister(0x10);
            case 0x11:
                return sound.readRegister(0x11);
            case 0x12:
                return (sound.readRegister(0x12) & 0x03) | (regs[0x12] & 0x3c) | 0xc0;

            case 0x1a:
                return ((memCounter >> 8) & 0x01) | 0xfc;
            case 0x1b:
                return memCounter & 0xff;

            case 0x1c:
                return ((rasterCounter >> 8) & 0x01) | 0xfe;
            case 0x1d:
                return rasterCounter & 0xff;

            case 0x1e:
                {
                    int xpos = ((cycleLine - 16) * 4);
                    if (xpos < 0) {
                        xpos += CYCLES_PER_LINE * 4;
                    }
                    return (xpos / 2) & 0xfe;
                }

            case 0x1f:
                return 0x80 | ((cursorPhase & 0x0f) << 3) | yCounter;

            case 0x3e:
            case 0x3f:
                return 0xff;

            default:
                return regs[addr];
        }
    }

    // ========================================================================
    // Register write ($FF00-$FF3F)
    // ========================================================================
    public void writeRegister(int addr, int value) {
        addr &= 0x3f;
        value &= 0xff;

        switch (addr) {
                // ---- Timers ----
            case 0x00: // T1 low
                timer1Running = false;
                timer1Latch = (timer1Latch & 0xff00) | value;
                timer1Value = timer1Latch * 2L;
                return;
            case 0x01: // T1 high - starts timer
                timer1Latch = (timer1Latch & 0x00ff) | (value << 8);
                timer1Value = timer1Latch * 2L;
                timer1Running = true;
                return;
            case 0x02: // T2 low
                timer2Running = false;
                timer2Value = (timer2Value & 0x1fe00L) | (value << 1);
                return;
            case 0x03: // T2 high - starts timer
                timer2Value = (timer2Value & 0x1feL) | ((long) value << 9);
                timer2Running = true;
                return;
            case 0x04: // T3 low
                timer3Running = false;
                timer3Value = (timer3Value & 0x1fe00L) | (value << 1);
                return;
            case 0x05: // T3 high - starts timer
                timer3Value = (timer3Value & 0x1feL) | ((long) value << 9);
                timer3Running = true;
                return;

                // ---- Control register 1 ----
            case 0x06:
                yScroll = value & 0x07;
                is25Rows = (value & 0x08) != 0;
                screenEnabled = (value & 0x10) != 0;
                regs[0x06] = value;
                updateVideoMode();
                // Check if DEN turns on at first DMA line
                if (screenEnabled && rasterCounter == FIRST_DMA_LINE) {
                    allowBadLines = true;
                    yCounter = 0;
                }
                updateMemoryPointers();
                return;

                // ---- Control register 2 ----
            case 0x07:
                xScroll = value & 0x07;
                is40Cols = (value & 0x08) != 0;
                reverseMode = (value & 0x80) != 0;
                regs[0x07] = value;
                updateVideoMode();
                updateMemoryPointers();
                return;

                // ---- Keyboard latch ----
            case 0x08:
                scanKeyboard(value);
                return;

                // ---- IRQ status (write 1 bits to acknowledge) ----
            case 0x09:
                irqStatus &= ~((value & 0x5e) | 0x80);
                updateIrqLine();
                return;

                // ---- IRQ mask + raster compare bit 8 ----
            case 0x0a:
                regs[0x0a] = value & 0x5f;
                rasterIrqLine = (rasterIrqLine & 0xff) | ((value & 0x01) << 8);
                updateIrqLine();
                return;

                // ---- Raster compare low ----
            case 0x0b:
                regs[0x0b] = value;
                rasterIrqLine = (rasterIrqLine & 0x100) | value;
                return;

                // ---- Cursor position ----
            case 0x0c:
                regs[0x0c] = value;
                cursorPos = (cursorPos & 0xff) | ((value & 0x03) << 8);
                return;
            case 0x0d:
                regs[0x0d] = value;
                cursorPos = (cursorPos & 0x300) | value;
                return;

                // ---- Sound registers ----
            case 0x0e:
            case 0x0f:
            case 0x10:
            case 0x11:
                regs[addr] = value;
                sound.writeRegister(addr, value);
                return;

                // ---- Sound + bitmap/charset address ----
            case 0x12:
                regs[0x12] = value & 0x3c;
                videoRomSelect = (value & 0x04) != 0;
                sound.writeRegister(addr, value);
                updateMemoryPointers();
                return;

                // ---- Character gen address + clock mode ----
            case 0x13:
                regs[0x13] = value;
                fastMode = (value & 0x02) == 0;
                updateMemoryPointers();
                return;

                // ---- Video matrix base ----
            case 0x14:
                regs[0x14] = value;
                updateMemoryPointers();
                return;

                // ---- Colors ----
            case 0x15:
                bgColor0 = value & 0x7f;
                regs[addr] = value;
                return;
            case 0x16:
                bgColor1 = value & 0x7f;
                regs[addr] = value;
                return;
            case 0x17:
                bgColor2 = value & 0x7f;
                regs[addr] = value;
                return;
            case 0x18:
                bgColor3 = value & 0x7f;
                regs[addr] = value;
                return;
            case 0x19:
                borderColor = value & 0x7f;
                regs[addr] = value;
                return;

                // ---- Character position counter ----
            case 0x1a:
                regs[addr] = value;
                memCounter = ((value & 1) << 8) | (memCounter & 0xff);
                return;
            case 0x1b:
                regs[addr] = value;
                memCounter = (memCounter & 0x100) | value;
                return;

                // ---- Raster counter (writable!) ----
            case 0x1c:
                regs[addr] = value;
                rasterCounter = ((value & 1) << 8) | (rasterCounter & 0xff);
                return;
            case 0x1d:
                regs[addr] = value;
                rasterCounter = (rasterCounter & 0x100) | value;
                return;

                // ---- Cursor blink / ycounter ----
            case 0x1f:
                {
                    int newCount = (value >> 3) & 0x0f;
                    int phase = cursorPhase & 0x10;
                    if ((cursorPhase & 0x0f) == 0x0f && newCount != 0x0f) {
                        phase ^= 0x10;
                    }
                    cursorPhase = phase | newCount;
                    cursorVisible = (cursorPhase & 0x10) != 0;
                    yCounter = value & 0x07;
                    regs[addr] = value;
                    return;
                }

                // ---- ROM/RAM select ----
            case 0x3e: // ROM on
                regs[0x13] |= 0x01;
                if (memory != null) {
                    memory.romEnabled = true;
                }
                updateMemoryPointers();
                return;
            case 0x3f: // RAM on
                regs[0x13] &= ~0x01;
                if (memory != null) {
                    memory.romEnabled = false;
                }
                updateMemoryPointers();
                return;

            default:
                regs[addr] = value;
                return;
        }
    }

    // ========================================================================
    // Video mode & memory pointer update
    // ========================================================================
    protected void updateVideoMode() {
        videoMode = ((regs[0x06] & 0x60) | (regs[0x07] & 0x10)) >> 4;
        bitmapMode = (videoMode & 0x02) != 0;
        multicolorMode = (videoMode & 0x01) != 0;
        extColorMode = (videoMode & 0x04) != 0;
    }

    protected void updateMemoryPointers() {
        screenBase = ((regs[0x14] & 0xf8) << 8) | 0x0400;
        colorBase = (regs[0x14] & 0xf8) << 8;
        bitmapBase = (regs[0x12] & 0x38) << 10;

        boolean halfAddr = ((regs[0x06] & 0x40) != 0) || ((regs[0x07] & 0x80) != 0);
        int charMask = halfAddr ? 0xf8 : 0xfc;
        charBase = (regs[0x13] & charMask) << 8;
    }

    // ========================================================================
    // Timer clocking
    // ========================================================================
    protected void clockTimers() {
        if (timer1Running) {
            timer1Value -= 2;
            if (timer1Value <= 0) {
                int reload = (timer1Latch == 0) ? 65536 : timer1Latch;
                timer1Value += reload * 2L;
                irqStatus |= 0x08;
                updateIrqLine();
            }
        }
        if (timer2Running) {
            timer2Value -= 2;
            if (timer2Value <= 0) {
                timer2Value += 65536 * 2L;
                irqStatus |= 0x10;
                updateIrqLine();
            }
        }
        if (timer3Running) {
            timer3Value -= 2;
            if (timer3Value <= 0) {
                timer3Value += 65536 * 2L;
                irqStatus |= 0x40;
                updateIrqLine();
            }
        }
    }

    // ========================================================================
    // IRQ
    // ========================================================================
    protected void updateIrqLine() {
        int mask = regs[0x0a] & 0x5e;
        if ((irqStatus & mask) != 0) {
            irqStatus |= 0x80;
            computer.cpu.setInterrupt(1);
        } else {
            irqStatus &= 0x7f;
            computer.cpu.clearInterrupt(1);
        }
    }

    // ========================================================================
    // Keyboard scanning
    // ========================================================================
    protected void scanKeyboard(int value) {
        if (memory == null) {
            return;
        }

        int result = 0xff;
        int columnSelect = memory.getPio2(); // PIO2 selects which columns to read

        C16Keyboard kbd = computer.getKeyboard();

        // The keyboard matrix: PIO2 selects columns (active low),
        // TED reads rows (active low)
        for (int row = 0; row < 8; row++) {
            if ((columnSelect & (1 << row)) == 0) {
                result &= kbd.getRowState(row);
            }
        }

        // Joy1 select (active low on bit 2 of written value)
        // Joy2 select (active low on bit 1)
        // For now no joystick emulation
        kbdVal = result & 0xff;
    }

    // ========================================================================
    // Main cycle entry point
    // ========================================================================
    boolean halfCycle = false;

    @Override
    public void cycle() {
        if (halfCycle) {
            clockTimers();
        }
        halfCycle = !halfCycle;
        processCycle();

        cycleLine++;
        if (cycleLine >= CYCLES_PER_LINE) {
            endOfLine();
            cycleLine = 0;
        }
    }

    // ========================================================================
    // Per-cycle processing
    // ========================================================================
    protected void processCycle() {
        if (cycleLine == FETCH_CYCLE && !memoryFetchDone) {
            doFetch();
        }
    }

    protected void doFetch() {
        memoryFetchDone = true;
        memCounter = memPtrCol;
        chrPosCount = memPtr;

        // Color fetch: raster line mod 8 == yScroll
        if (allowBadLines
                && (rasterCounter & 7) == yScroll
                && rasterCounter >= FIRST_DMA_LINE
                && rasterCounter < LAST_DMA_LINE) {
            fetchColor();
            badLine = true;
        }

        // Matrix fetch: raster line mod 8 == (yScroll+1) & 7
        if (allowBadLines
                && (rasterCounter & 7) == ((yScroll + 1) & 7)
                && rasterCounter > FIRST_DMA_LINE
                && rasterCounter <= LAST_DMA_LINE) {
            fetchMatrix();
            idleState = false;
            badLine = true;
        }
    }

    protected void fetchMatrix() {
        int dmaOffset = ((rasterCounter & 7) == ((yScroll + 1) & 7)) ? 0x0400 : 0;
        int start = (memPtrCol + dmaOffset) & 0x3ff;

        for (int i = 0; i < TEXTCOLS; i++) {
            int addr = screenBase + ((start + i) & 0x3ff);
            vbuf[i] = memory.cpuBankReadByte(addr);
        }
    }

    protected void fetchColor() {
        int start = memPtrCol & 0x3ff;
        for (int i = 0; i < TEXTCOLS; i++) {
            int addr = colorBase + ((start + i) & 0x3ff);
            cbufTmp[i] = memory.cpuBankReadByte(addr);
        }
    }

    // ========================================================================
    // End of line
    // ========================================================================
    protected void endOfLine() {
        // Render the completed line
        if (rendering && pixels != null) {
            int displayLine = rasterCounter - FIRST_VISIBLE_LINE;
            if (displayLine >= 0 && displayLine < DISPLAY_HEIGHT) {
                renderLine(displayLine);
            }
        }

        // Raster IRQ check
        if (rasterCounter == rasterIrqLine) {
            irqStatus |= 0x02;
            updateIrqLine();
        }

        // Counter updates for visible area
        if (rasterCounter >= FIRST_VISIBLE_LINE && rasterCounter < LAST_VISIBLE_LINE) {
            if (!idleState) {
                memCounter = (memCounter + memCounterInc) & 0x3ff;
                chrPosCount = (chrPosCount + memCounterInc) & 0x3ff;

                if (yCounter == 6) {
                    memPtrCol = memCounter;
                }
                if (yCounter == 7) {
                    memPtr = chrPosCount;
                }
                if (allowBadLines) {
                    yCounter = (yCounter + 1) & 7;
                }
            }

            if (forceDisplayState) {
                idleState = false;
                forceDisplayState = false;
            }
        }

        // Copy color buffer
        if (allowBadLines && (rasterCounter & 7) == ((yScroll + 1) & 7)) {
            System.arraycopy(cbufTmp, 0, cbuf, 0, TEXTCOLS);
        }

        // Advance raster
        tvLine++;
        rasterCounter++;

        if (rasterCounter >= SCREEN_HEIGHT_PAL) {
            rasterCounter = 0;
            memPtr = 0;
            memPtrCol = 0;
            memCounter = 0;
            chrPosCount = 0;
            characterFetchOn = screenEnabled;
            yCounter = 0;
        }

        if (rasterCounter == 0xcc) {
            characterFetchOn = false;
        }

        if (rasterCounter == LAST_DMA_LINE) {
            idleState = true;
        }

        if (rasterCounter == FIRST_DMA_LINE) {
            allowBadLines = screenEnabled;
        }

        memoryFetchDone = false;
        badLine = false;

        // VSync
        if (rasterCounter == VSYNC_LINE || tvLine > SCREEN_HEIGHT_PAL + 40) {
            tvLine = 0;
            cursorPhase = (cursorPhase + 1) & 0x1f;
            cursorVisible = (cursorPhase & 0x10) != 0;
            computer.vSync();
        }
    }

    // ========================================================================
    // Line rendering
    // ========================================================================
    protected void renderLine(int displayLine) {
        if (pixels == null) {
            return;
        }

        int lineOfs = displayLine * DISPLAY_WIDTH;
        if (lineOfs + DISPLAY_WIDTH > pixels.length) {
            return;
        }

        int rowStart = is25Rows ? ROW25_START : ROW24_START;
        int rowStop = is25Rows ? ROW25_STOP : ROW24_STOP;
        boolean inScreen = screenEnabled && rasterCounter >= rowStart && rasterCounter < rowStop;

        int brd = palette[borderColor & 0x7f];
        int bg = palette[bgColor0 & 0x7f];

        int leftEdge = is40Cols ? BORDER_LEFT : BORDER_LEFT + 7;
        int rightEdge = is40Cols ? BORDER_LEFT + SCREEN_XPIX : BORDER_LEFT + SCREEN_XPIX - 9;

        // Left border
        for (int x = 0; x < leftEdge; x++) {
            pixels[lineOfs + x] = brd;
        }

        // Main area
        if (!inScreen || idleState) {
            int fillColor = inScreen ? bg : brd;
            for (int x = leftEdge; x < rightEdge; x++) {
                pixels[lineOfs + x] = fillColor;
            }
        } else {
            renderScreenArea(lineOfs, leftEdge);
        }

        // Right border
        for (int x = rightEdge; x < DISPLAY_WIDTH; x++) {
            pixels[lineOfs + x] = brd;
        }
    }

    protected void renderScreenArea(int lineOfs, int xStart) {
        switch (videoMode) {
            case 0:
                renderTextStd(lineOfs, xStart);
                break;
            case 1:
                renderTextMC(lineOfs, xStart);
                break;
            case 2:
                renderBitmapHires(lineOfs, xStart);
                break;
            case 3:
                renderBitmapMC(lineOfs, xStart);
                break;
            case 4:
                renderTextExt(lineOfs, xStart);
                break;
            default:
                // Illegal modes -> black
                for (int i = 0; i < SCREEN_XPIX; i++) {
                    if (xStart + i < DISPLAY_WIDTH) {
                        pixels[lineOfs + xStart + i] = 0xff000000;
                    }
                }
                break;
        }
    }

    // ---- Standard text ----
    protected void renderTextStd(int lineOfs, int xStart) {
        int bg = palette[bgColor0 & 0x7f];

        for (int col = 0; col < TEXTCOLS; col++) {
            int ch = vbuf[col];
            int color = cbuf[col];
            int fg = palette[color & 0x7f];

            int charData;
            if ((color & 0x80) != 0 && !cursorVisible) {
                charData = 0;
            } else if (!reverseMode && (ch & 0x80) != 0) {
                charData = tedRead(charBase + ((ch & 0x7f) * 8) + yCounter) ^ 0xff;
            } else if (reverseMode) {
                charData = tedRead(charBase + (ch * 8) + yCounter);
            } else {
                charData = tedRead(charBase + ((ch & 0x7f) * 8) + yCounter);
                if ((ch & 0x80) != 0) {
                    charData ^= 0xff;
                }
            }

            // Cursor overlay
            int crsrRel = cursorPos - memPtr;
            if (crsrRel == col && cursorVisible) {
                charData ^= 0xff;
            }

            int px = xStart + col * 8;
            for (int bit = 7; bit >= 0; bit--) {
                if (px < DISPLAY_WIDTH) {
                    pixels[lineOfs + px] = ((charData >> bit) & 1) != 0 ? fg : bg;
                }
                px++;
            }
        }
    }

    // ---- Multicolor text ----
    protected void renderTextMC(int lineOfs, int xStart) {
        int c0 = palette[bgColor0 & 0x7f];
        int c1 = palette[bgColor1 & 0x7f];
        int c2 = palette[bgColor2 & 0x7f];

        for (int col = 0; col < TEXTCOLS; col++) {
            int ch = vbuf[col];
            int color = cbuf[col];
            boolean isMC = (color & 0x08) != 0;
            int fgIdx = color & 0x77;
            int fg = palette[fgIdx & 0x7f];

            int v = reverseMode ? ch : (ch & 0x7f);
            int charData = tedRead(charBase + (v * 8) + yCounter);

            int px = xStart + col * 8;

            if (isMC) {
                for (int dp = 0; dp < 4; dp++) {
                    int bits = (charData >> (6 - dp * 2)) & 0x03;
                    int pc;
                    switch (bits) {
                        case 0:
                            pc = c0;
                            break;
                        case 1:
                            pc = c1;
                            break;
                        case 2:
                            pc = c2;
                            break;
                        default:
                            pc = fg;
                            break;
                    }
                    if (px < DISPLAY_WIDTH) {
                        pixels[lineOfs + px] = pc;
                    }
                    px++;
                    if (px < DISPLAY_WIDTH) {
                        pixels[lineOfs + px] = pc;
                    }
                    px++;
                }
            } else {
                for (int bit = 7; bit >= 0; bit--) {
                    if (px < DISPLAY_WIDTH) {
                        pixels[lineOfs + px] = ((charData >> bit) & 1) != 0 ? fg : c0;
                    }
                    px++;
                }
            }
        }
    }

    // ---- Hires bitmap ----
    protected void renderBitmapHires(int lineOfs, int xStart) {
        for (int col = 0; col < TEXTCOLS; col++) {
            int ch = vbuf[col];
            int color = cbuf[col];

            int fgIdx = ((ch >> 4) & 0x0f) | ((color & 0x07) << 4);
            int bgIdx = (ch & 0x0f) | (color & 0x70);
            int fg = palette[fgIdx & 0x7f];
            int bg = palette[bgIdx & 0x7f];

            int bmpOfs = ((memPtr * 8 + col * 8 + yCounter) & 0x1fff);
            int bmpData = tedRead(bitmapBase + bmpOfs);

            int px = xStart + col * 8;
            for (int bit = 7; bit >= 0; bit--) {
                if (px < DISPLAY_WIDTH) {
                    pixels[lineOfs + px] = ((bmpData >> bit) & 1) != 0 ? fg : bg;
                }
                px++;
            }
        }
    }

    // ---- Multicolor bitmap ----
    protected void renderBitmapMC(int lineOfs, int xStart) {
        int c0 = palette[bgColor0 & 0x7f];

        for (int col = 0; col < TEXTCOLS; col++) {
            int ch = vbuf[col];
            int color = cbuf[col];

            int c1Idx = ((ch >> 4) & 0x0f) | ((color & 0x07) << 4);
            int c2Idx = (ch & 0x0f) | (color & 0x70);
            int c1 = palette[c1Idx & 0x7f];
            int c2 = palette[c2Idx & 0x7f];
            int c3 = palette[bgColor1 & 0x7f];

            int bmpOfs = ((memPtr * 8 + col * 8 + yCounter) & 0x1fff);
            int bmpData = tedRead(bitmapBase + bmpOfs);

            int px = xStart + col * 8;
            for (int dp = 0; dp < 4; dp++) {
                int bits = (bmpData >> (6 - dp * 2)) & 0x03;
                int pc;
                switch (bits) {
                    case 0:
                        pc = c0;
                        break;
                    case 1:
                        pc = c1;
                        break;
                    case 2:
                        pc = c2;
                        break;
                    default:
                        pc = c3;
                        break;
                }
                if (px < DISPLAY_WIDTH) {
                    pixels[lineOfs + px] = pc;
                }
                px++;
                if (px < DISPLAY_WIDTH) {
                    pixels[lineOfs + px] = pc;
                }
                px++;
            }
        }
    }

    // ---- Extended color text ----
    protected void renderTextExt(int lineOfs, int xStart) {
        for (int col = 0; col < TEXTCOLS; col++) {
            int ch = vbuf[col];
            int color = cbuf[col];
            int fg = palette[color & 0x7f];

            int bgIdx = (ch >> 6) & 0x03;
            int bg;
            switch (bgIdx) {
                case 0:
                    bg = palette[bgColor0 & 0x7f];
                    break;
                case 1:
                    bg = palette[bgColor1 & 0x7f];
                    break;
                case 2:
                    bg = palette[bgColor2 & 0x7f];
                    break;
                default:
                    bg = palette[bgColor3 & 0x7f];
                    break;
            }

            int charData = tedRead(charBase + ((ch & 0x3f) * 8) + yCounter);

            int px = xStart + col * 8;
            for (int bit = 7; bit >= 0; bit--) {
                if (px < DISPLAY_WIDTH) {
                    pixels[lineOfs + px] = ((charData >> bit) & 1) != 0 ? fg : bg;
                }
                px++;
            }
        }
    }

    // ---- TED memory read helper ----
    protected int tedRead(int address) {
        if (memory != null) {
            return memory.tedReadByte(address, videoRomSelect);
        }
        return 0;
    }
}
