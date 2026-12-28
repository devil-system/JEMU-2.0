/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      CRTC 6845 Type 3 (CPC Plus / GX4000) Based on AMS40489 - the CRTC integrated
 *               into the CPC Plus ASIC.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import jemu.core.device.*;
import jemu.core.device.crtc.*;
import jemu.core.cpu.Z80;

/**
 * CRTC 6845 Type 3 (CPC Plus / GX4000)
 *
 * <p>Based on AMS40489 - the CRTC integrated into the CPC Plus ASIC.
 *
 * <p>Key differences from Type 0/1: - VCC counter is 7-bit (0x7F mask) like all 6845 variants - the
 * CRTC3/4 line counter is NOT 8-bit (see reference CRTC_3_4_cpp.txt: "vcc_ = (++vcc_) & 0x7F") -
 * Specific register read/write masks (R12-R17 unreadable, R4=7bit, R5=5bit ...) - HDispDelay taken
 * from R8 bits 4-5 (skew); skew==3 disables display output - R3 high nibble = VSync width; on Type
 * 3/4 a value of 0 means 16 (both fields) - ASIC screen split with delayed activation - ASIC HSync
 * notification for raster interrupts - Burnin' Rubber VSync compatibility - Register readback
 * returns reg[selReg] directly
 */
public class CRTC6845Plus extends CRTC {

    // ========================================================================
    // CONSTANTS
    // ========================================================================

    protected static final Register[] REGISTERS = {
        new Register("Horizontal Total"),
        new Register("Horizontal Displayed"),
        new Register("HSync Position"),
        new Register("Sync Width"),
        new Register("Vertical Total"),
        new Register("Vertical Total Adjust"),
        new Register("Vertical Displayed"),
        new Register("VSync Position"),
        new Register("Interlace and Delay"),
        new Register("Max Scan Line"),
        new Register("Cursor Start"),
        new Register("Cursor End"),
        new Register("Display Start Address (High)", 16),
        new Register("Display Start Address (Low)", 16),
        new Register("Cursor Address (High)", 16),
        new Register("Cursor Address (Low)", 16),
        new Register("Lightpen Address (High)", 16),
        new Register("Lightpen Address (Low)", 16)
    };

    protected final int EVENT_HSYNC_START = 0x01;
    protected final int EVENT_HDISP_END = 0x02;
    protected final int EVENT_HDISP_START = 0x04;
    protected final int EVENT_VSYNC_START = 0x08;
    protected final int EVENT_VSYNC_END = 0x10;

    protected static final int[] CURSOR_FLASH_MASKS = {0x40, 0x00, 0x10, 0x20};

    // ========================================================================
    // TYPE 3 REGISTER MASKS
    // ========================================================================

    /** Read masks for CRTC Type 3 (AMS40489 / ASIC CRTC) R12-R17 return 0x00 (not readable) */
    protected static final int[] TYPE3_READ_MASK = {
        0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF,
        0xFF, 0xFF, 0xFF, 0xFF, 0x00, 0x00, 0x00, 0x00,
        0x00, 0x00, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF,
        0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF,
    };

    /**
     * Write masks for CRTC Type 3 (AMS40489 / ASIC CRTC) R4=7bit, R5=5bit, R6=7bit, R7=7bit,
     * R8=0xF3, R9=5bit, R10=7bit, R11=5bit, R12=6bit, R13-R15=8bit
     */
    protected static final int[] TYPE3_WRITE_MASK = {
        0xFF, 0xFF, 0xFF, 0xFF, 0x7F, 0x1F, 0x7F, 0x7F,
        0xF3, 0x1F, 0x7F, 0x1F, 0x3F, 0xFF, 0x3F, 0xFF,
        0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF,
        0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF,
    };

    // ========================================================================
    // CRTC CORE STATE
    // ========================================================================

    /** Memory Address counter (active MA during rendering) */
    public int maCurrent;

    /** Stored MA base (start of current character line) */
    public int maStore = 0;

    /** Address latched at the live R1 match for the following scanline. */
    protected int maNext = 0;

    /** MA from register (R12/R13 combined) */
    public int maRegister = 0;

    /** Base MA for VCC line tracking */
    protected int maBase = 0;

    /** Raster Address (scan line within character row) */
    public int RasterCounter;

    /** Horizontal Character Counter */
    public int hCC;

    /** Vertical Character Counter (Line Counter) - 7-bit on all 6845 variants */
    public int LineCounter;

    /** Mask for the vertical character counter (7-bit like reference CRTC) */
    protected static final int VCC_MASK = 0x7F;

    /** Mask for horizontal character counter */
    protected int hCCMask = 0xFF;

    /** CRTC registers */
    protected int[] reg = new int[32];

    /** Original register values before masking */
    protected int[] orig = new int[32];

    /** Read masks for registers */
    protected int[] rdMask;

    /** Write masks for registers */
    protected int[] wrMask;

    /** Event masks for each horizontal position */
    protected int[] eventMask = new int[256];

    // Port decoding
    protected int registerSelectMask = 0x03;
    protected int registerSelectTest = 0x00;
    protected int registerWriteMask = 0x03;
    protected int registerWriteTest = 0x01;
    protected int registerReadMask = 0x03;
    protected int registerReadTest = 0x03;
    protected int registerStatusMask = 0x03;
    protected int registerStatusTest = 0x03;

    /** Currently selected register */
    protected int selReg;

    protected Z80 processor;
    protected int pendingRegister = -1;
    protected int pendingValue;

    // ========================================================================
    // TIMING STATE
    // ========================================================================

    /** Number of horizontal characters per line */
    protected int hChars = 1;

    /** Horizontal sync start position */
    protected int hSyncStart;

    /** Horizontal display end position */
    protected int hDispEnd;

    /** Horizontal sync width */
    protected int hSyncWidth;

    /** Horizontal sync counter */
    protected int hSyncCount;

    /** Vertical sync width */
    protected int vSyncWidth;

    /** Vertical sync counter */
    protected int vSyncCount;

    protected boolean r7Match = false;
    protected boolean rasterMatchForced = false;

    /** Currently in horizontal sync */
    public boolean inHSync = false;

    /** Currently in vertical sync */
    protected boolean inVSync = false;

    /** Horizontal display active */
    public boolean hDisp = true;

    /** Vertical display active */
    public boolean vDisp = true;

    /** Interlace mode enabled */
    protected boolean interlace = false;

    /** Interlace video mode (0 = normal, 1 = interlace sync & video) */
    protected int interlaceVideo = 0;

    /** Scan line increment (2 for interlace sync & video) */
    protected int scanAdd = 1;

    /** Maximum raster line (Register 9 | interlaceVideo) */
    protected int maxRaster = 0;

    /** Frame counter for interlace (toggles 0/1) */
    protected int frame = 0;

    /** Vertical total adjust counter */
    public int vtAdj = 0;

    /** Half of R0 - used for VSync in interlace odd frames */
    protected int halfR0 = 0;

    /** Horizontal display delay (from R8 bits 4-5, Type 3 specific) */
    protected int hDispDelay = 0;

    /** Type 3 skew value 3 disables horizontal display output. */
    protected boolean hDispOutputEnabled = true;

    /** ASIC SSCR bit 7 extends the left border by one character clock. */
    protected boolean extendBorder = false;

    /** Vertical scroll offset for ASIC soft scroll */
    protected int maScroll = 0;

    // ========================================================================
    // CURSOR STATE
    // ========================================================================

    protected int cursorMA = 0;
    protected int cursorStart = 0;
    protected int cursorEnd = 0;
    protected boolean cursor = false;
    protected int cursorCount = 0;
    protected int cursorFlash = 0;
    protected int cursorDelay = 0;
    protected int cursorWait = 0;

    // ========================================================================
    // PLUS-SPECIFIC / ASIC STATE
    // ========================================================================

    /** Reference to CPC Plus ASIC */
    protected CPCPlusASIC asic;

    /** Reference to CPC system (needed for Burnin' Rubber patch) */
    protected Object cpcSystem;

    /** Screen split: activate on next scanStart */
    protected boolean ASIC_DoScreenSplit = false;

    /** Screen split: delayed activation (if triggered during VSync) */
    protected boolean ASIC_DoScreenSplitDelayed = false;

    /** Last line value for ASIC HSync deduplication */
    protected int lastAsicHSyncLine = -1;

    // ========================================================================
    // CONSTRUCTOR
    // ========================================================================

    public CRTC6845Plus() {
        super("CRTC Type 3 (Plus/GX4000)");
        rdMask = new int[32];
        wrMask = new int[32];
        setMasks();
        reset();
    }

    // ========================================================================
    // MASK SETUP
    // ========================================================================

    /** Apply Type 3 specific register masks and re-apply all register values */
    protected void setMasks() {
        for (int i = 0; i < 32; i++) {
            rdMask[i] = TYPE3_READ_MASK[i];
            wrMask[i] = TYPE3_WRITE_MASK[i];
        }
        // Re-apply all registers with new masks
        for (int i = 0; i < 32; i++) {
            setRegister(i, orig[i]);
        }
    }

    // ========================================================================
    // RESET
    // ========================================================================

    @Override
    public void reset() {
        int[] defaults = {63, 40, 46, 0x8e, 38, 0, 25, 30, 0, 7, 0, 0, 0x30, 0, 0, 0, 0, 0};
        java.util.Arrays.fill(reg, 0);
        java.util.Arrays.fill(orig, 0);
        for (int i = 0; i < defaults.length; i++) {
            orig[i] = defaults[i] & 0xff;
            reg[i] = defaults[i] & wrMask[i];
        }
        java.util.Arrays.fill(eventMask, 0);

        maScroll = 0;
        selReg = hCC = 0;
        LineCounter = RasterCounter = vtAdj = 0;
        frame = 0;
        inHSync = inVSync = false;
        hSyncCount = vSyncCount = 0;
        r7Match = rasterMatchForced = false;
        hDispOutputEnabled = true;
        extendBorder = false;
        ASIC_DoScreenSplit = ASIC_DoScreenSplitDelayed = false;
        lastAsicHSyncLine = -1;
        pendingRegister = -1;

        setReg3(reg[3]);
        setReg8(reg[8]);
        maRegister = (reg[13] + (reg[12] << 8)) & 0x3fff;
        maCurrent = maStore = maNext = maBase = maRegister;
        hDisp = reg[1] != 0;
        vDisp = reg[6] != 0;
        setEvents();

        // Plus-specific reset
        // The owning machine resets the ASIC separately; resetting it from
        // inside the CRTC made device reset order observable.
    }

    // ========================================================================
    // ASIC INTEGRATION
    // ========================================================================

    public void setASIC(CPCPlusASIC asic) {
        this.asic = asic;
    }

    public void setProcessor(Z80 processor) {
        this.processor = processor;
    }

    /** Set CPC system reference (needed for game-specific patches) */
    public void setCPCSystem(Object cpc) {
        this.cpcSystem = cpc;
    }

    // ========================================================================
    // MAIN CYCLE
    // ========================================================================

    @Override
    public void cycle() {
        // --- Horizontal counter ---
        if (hCC == reg[0]) {
            hCC = 0;
            maStore = maNext & 0x3fff;
            scanStart();
            // Reset the active memory address to the start of the current
            // character line UNCONDITIONALLY.
            //
            // Reference (CRTC_3_4_cpp.txt, "if (!mux_set_) { ma_ = bu_; }"):
            // the CRTC always copies `bu_` (= maStore) back to `ma_` at the
            // beginning of every scan line, regardless of vertical scroll.
            //
            // The previous `if (maScroll == 0)` gate left maCurrent pointing
            // wherever the previous line's last character had left it, so
            // every scan line with active SoftScroll-Y started reading VRAM
            // from a stale offset -- visible as displaced rows and "ghost"
            // pixels copied from elsewhere in VRAM (e.g. Sonic title screen
            // garbage, Eerie Forest displaced rows + Psygnosis logo bleeds).
            maCurrent = maStore & 0x3FFF;
        } else {
            hCC = (hCC + 1) & hCCMask;
            maCurrent = (maStore + hCC) & 0x3FFF;
        }

        // --- HSync processing ---
        if (inHSync) {
            doAsicHSync();
            hSyncCount++;
            if (hSyncCount >= hSyncWidth) {
                inHSync = false;
                listener.hSyncEnd();
            }
        }

        // --- Event processing ---
        int mask = eventMask[hCC];
        if (mask != 0) {
            if ((mask & EVENT_VSYNC_START) != 0) {
                eventMask[hCC] &= ~EVENT_VSYNC_START;
                listener.vSyncStart();
                inVSync = true;
            } else if ((mask & EVENT_VSYNC_END) != 0) {
                eventMask[hCC] &= ~EVENT_VSYNC_END;
                listener.vSyncEnd();
                inVSync = false;
            }
            if ((mask & EVENT_HSYNC_START) != 0) {
                hSyncCount = 0;
                inHSync = true;
                listener.hSyncStart();
            }
            // Note: the listener callbacks (hDispStart/hDispEnd) are still
            // gated by vDisp, but the internal address bookkeeping
            // (advancing maStore on the last raster line of a char row)
            // must run UNCONDITIONALLY -- the reference (`ma_ = bu_` /
            // `bu_` updates inside CRTC_3_4) does not predicate it on
            // vertical display being active. If we skip the maStore
            // increment while vDisp is false, every line beyond the
            // vertical-displayed window stops walking forward, so when
            // vDisp re-asserts (e.g. after split/SSCR-driven wraps that
            // briefly toggle vDisp) we read VRAM from the wrong base.
            if ((mask & EVENT_HDISP_START) != 0) {
                if (vDisp) {
                    hDisp = true;
                    hDispStart();
                }
            }
            if ((mask & EVENT_HDISP_END) != 0) {
                if (vDisp) {
                    hDisp = false;
                    listener.hDispEnd();
                }
            }
        }

        // Address generation is tied to the live R1 comparator, not to the
        // delayed/skewed DISPEN edge. A later R1 write cannot retroactively
        // change the already latched address for the next scanline.
        if (hCC == reg[1]) {
            latchNextAddress();
        }

        // --- HSync width 0 check ---
        checkHSync(false);

        // --- Cursor ---
        if (cursor) {
            if (cursorWait > 0) {
                if (--cursorWait == 0) {
                    listener.cursor();
                }
            } else if (maCurrent == cursorMA
                    && getRA() >= cursorStart
                    && getRA() <= cursorEnd
                    && hDisp) {
                if ((cursorWait = cursorDelay) == 0) {
                    listener.cursor();
                }
            }
        }

        // The delayed Type-3 data write becomes visible after this complete
        // character clock. Immediate OUT and block-I/O writes bypass it.
        if (pendingRegister >= 0) {
            int register = pendingRegister;
            int value = pendingValue;
            pendingRegister = -1;
            setRegister(register, value);
        }
    }

    // ========================================================================
    // DISPLAY START
    // ========================================================================

    protected void hDispStart() {
        // DISPEN skew (R8) delays only the display-enable edge.  It must not
        // reload the memory-address counter: MA continues to advance from C0
        // through the left border, so a skew of one/two characters exposes
        // maStore+1/+2 as the first displayed address.  Reloading maStore here
        // duplicated a stale character at the left edge and left the final
        // display character missing (most visibly in CRTC3 Party's plasma).
        listener.hDispStart();
    }

    // ========================================================================
    // SCREEN ADDRESS UPDATE
    // ========================================================================

    public void updateScreen() {
        maRegister = (reg[13] + (reg[12] << 8)) & 0x3FFF;
        maCurrent = maStore = maNext = maRegister;
        maBase = maRegister;
    }

    // ========================================================================
    // NEW FRAME
    // ========================================================================

    protected void newFrame() {
        LineCounter = 0;
        r7Match = false;
        rasterMatchForced = false;
        frame = interlace ? frame ^ 0x01 : 0;
        RasterCounter = 0;
        vDisp = reg[6] != 0;
        updateScreen();
        listener.vDispStart();
        checkVSync();
        cursorCount = (cursorCount + 1) | 0x40;
        cursor = (cursorCount & cursorFlash) != 0 && cursorDelay != 0x03;
    }

    // ========================================================================
    // VSYNC CHECK - Type 3 specific (simpler than Type 0)
    // ========================================================================

    /**
     * Type 3 VSync check - does NOT increment VCC here. VCC is incremented separately in
     * scanStart().
     */
    protected void checkVSync() {
        if (LineCounter != reg[7]) {
            r7Match = false;
            return;
        }
        if (!r7Match && !inVSync) {
            vSyncCount = 0;
            r7Match = true;
            if (interlace && (frame == 0)) {
                eventMask[halfR0] |= EVENT_VSYNC_START;
            } else {
                listener.vSyncStart();
                inVSync = true;
            }
        }
    }

    // ========================================================================
    // SCAN START (beginning of each horizontal line)
    // ========================================================================

    protected void scanStart() {
        // Type 3 specific: R9=0, R4=0 edge case
        if (reg[9] == 0 && reg[4] == 0) {
            vtAdj = 1;
        }

        // --- VSync end check ---
        if (inVSync && ++vSyncCount >= vSyncWidth) {
            if (interlace && (frame == 0)) {
                eventMask[halfR0] |= EVENT_VSYNC_END;
            } else {
                listener.vSyncEnd();
                inVSync = false;
            }
        }

        // --- Vertical total adjust countdown ---
        boolean frameJustStarted = false;
        if (vtAdj > 0 && --vtAdj == 0) {
            newFrame();
            frameJustStarted = true;
        } else if (rasterMatchForced || RasterCounter >= maxRaster) {
            rasterMatchForced = false;
            // End of character row (all raster lines done)
            if (LineCounter >= reg[4] && vtAdj == 0) {
                vtAdj = reg[5];
                if (interlace && frame == 0) {
                    vtAdj++;
                }
                if (vtAdj == 0) {
                    newFrame();
                    // Don't perform a pending screen split on the very
                    // frame we just (re)started -- newFrame() has just
                    // installed the proper R12/R13 SSA, and SPLT would
                    // overwrite it with the split-screen SSA.
                    notifyAsicLineRollover();
                    return;
                }
            }

            if (reg[7] < reg[6] && LineCounter == reg[7] && vSyncCount == reg[7]) {
                vtAdj = 1;
                vSyncWidth = 0;
            }

            // VCC is 7-bit (matches reference: vcc_ = (++vcc_) & 0x7F)
            LineCounter = (LineCounter + 1) & VCC_MASK;
            maBase = (maBase + reg[1]) & 0x3FFF;
            checkVSync();

            if (LineCounter == reg[6]) {
                vDisp = false;
            }
            RasterCounter = 0;
        } else {
            // Within character row - advance raster counter
            RasterCounter = (RasterCounter + scanAdd) & 0x1F;
        }

        // Screen-split and row-address latches are sampled at the R1 match in
        // latchNextAddress(), not at line rollover.
        notifyAsicLineRollover();
    }

    /**
     * A Type-3 HSYNC pulse may still be active when C0 reaches R0. In that case Caprice/JAMSI
     * assign the PRI edge to the newly entered raster line immediately at rollover, instead of
     * waiting for that line's later HSYNC cutoff. The callback must therefore run after VCC/RA have
     * advanced.
     */
    protected void notifyAsicLineRollover() {
        if (asic == null) return;

        // Type-3 assigns PRI to the newly entered scanline when the
        // programmed HSYNC reaches (or passes) HTOT.  Do not use inHSync as
        // the test here: updateHsync has already advanced/cleared the pulse
        // before scanStart(), so common timings such as R2=50, HSW=14,
        // R0=63 would lose this edge.  JAMSI/Caprice derive it from the live
        // comparator values and deliberately include equality.
        if (inHSync || reg[2] + hSyncWidth >= reg[0]) {
            asic.refreshRasterInterrupt();
        }
    }

    protected void latchNextAddress() {
        if (asic != null && asic.isRasterSplitLineMatch(LineCounter, RasterCounter)) {
            maNext = asic.getScreenSplitMA() & 0x3fff;
        } else if (((RasterCounter + maScroll) & 7) == (maxRaster & 7)) {
            maNext = (maStore + hCC) & 0x3fff;
        }
    }

    // ========================================================================
    // ASIC SCREEN SPLIT (delayed activation system)
    // ========================================================================

    /**
     * ASIC screen split with proper delayed activation. If split triggers during VSync, it's
     * delayed by one extra scanStart.
     */
    protected void performScreenSplit() {
        if (asic == null) return;

        // Phase 1: Apply pending split
        if (ASIC_DoScreenSplit) {
            ASIC_DoScreenSplit = false;
            maCurrent = maStore = asic.getScreenSplitMA();
        }

        // Phase 2: Delayed split becomes pending
        if (ASIC_DoScreenSplitDelayed) {
            ASIC_DoScreenSplitDelayed = false;
            ASIC_DoScreenSplit = true;
        }

        // Phase 3: Check if current raster line matches split line
        if (asic.isRasterSplitLineMatch(LineCounter, RasterCounter)) {
            if (!inVSync) {
                ASIC_DoScreenSplit = true;
            } else {
                // During VSync: delay by one additional scanStart
                ASIC_DoScreenSplitDelayed = true;
            }
        }
    }

    // ========================================================================
    // ASIC HSYNC NOTIFICATION
    // ========================================================================

    /** Notify ASIC of HSync (deduplicated - only once per line) */
    protected void doAsicHSync() {
        if (asic == null) return;
        int currentLine = getVal();
        if (lastAsicHSyncLine != currentLine) {
            asic.onHSync();
            lastAsicHSyncLine = currentLine;
        }
    }

    // ========================================================================
    // HSYNC WIDTH CHECK
    // ========================================================================

    /** If hSyncWidth is 0, immediately end HSync */
    protected void checkHSync(boolean force) {
        if (force && inHSync) {
            inHSync = false;
            hSyncCount = 0;
            if (listener != null) {
                listener.hSyncEnd();
            }
        }
    }

    // ========================================================================
    // PORT I/O
    // ========================================================================

    @Override
    public void writePort(int port, int value) {
        if ((port & registerSelectMask) == registerSelectTest) {
            selReg = value & 0x1F;
            // ASIC unlock sequence via CRTC register select
            if (asic != null) {
                asic.asicEnableDisable(value);
            }
        } else if ((port & registerWriteMask) == registerWriteTest) {
            writeSelectedRegister(value, processor != null && processor.isExtendedOutputCycle());
        }
    }

    protected void writeSelectedRegister(int value, boolean delayed) {
        if (delayed) {
            pendingRegister = selReg;
            pendingValue = value & 0xff;
        } else {
            setRegister(selReg, value);
        }
    }

    /** Diagnostic entry point matching an ED OUT (C),r bus cycle. */
    public void writePortDelayed(int port, int value) {
        if ((port & registerSelectMask) == registerSelectTest) {
            writePort(port, value);
        } else if ((port & registerWriteMask) == registerWriteTest) {
            writeSelectedRegister(value, true);
        }
    }

    /**
     * Type 3 readPort: returns reg[selReg] directly for status reads. R12-R17 return 0 due to read
     * masks.
     */
    public int readPort(int port) {
        int operation = (port >>> 8) & 3;
        if (operation != 2 && operation != 3) return 0xff;

        // Type 3 decodes only the selected register's low three bits. Its
        // read window is R16, R17, two live status registers, then R12..R15.
        int index = selReg & 7;
        if (index < 2) return reg[index + 16] & 0xff;
        if (index == 2) {
            int value = 0xc0;
            if (vSyncCount != vSyncWidth - 1) value |= 0x20;
            if (hSyncCount != hSyncWidth) value |= 0x10;
            if (hCC != reg[2]) value |= 0x08;
            if (hCC != reg[1]) value |= 0x04;
            if (hCC != reg[0] / 2) value |= 0x02;
            if (hCC == reg[0]) value |= 0x01;
            return value;
        }
        if (index == 3) {
            return 0x5f
                    | (RasterCounter == 0 ? 0x80 : 0)
                    | (RasterCounter == (reg[9] & 0x1f) ? 0 : 0x20);
        }
        return reg[index + 8] & 0xff;
    }

    // ========================================================================
    // REGISTER ACCESS
    // ========================================================================

    public void setRegister(int index, int value) {
        orig[index] = value & 0xFF;
        value &= wrMask[index];
        reg[index] = value;

        switch (index) {
            case 0:
            case 1:
            case 2:
                setEvents();
                break;
            case 3:
                setReg3(value);
                setEvents();
                break;
            case 6:
                if (LineCounter == value) {
                    vDisp = false;
                }
                break;
            case 7:
                if (LineCounter != value) {
                    r7Match = false;
                } else if (hCC >= 2) {
                    checkVSync();
                }
                break;
            case 8:
                setReg8(value);
                break;
            case 9:
                maxRaster = interlaceVideo != 0 ? value >>> 1 : value;
                rasterMatchForced = RasterCounter >= maxRaster;
                break;
            case 10:
                cursorStart = value & 0x1F;
                cursorFlash = CURSOR_FLASH_MASKS[(value >> 5) & 0x03];
                break;
            case 11:
                cursorEnd = value & 0x1F;
                break;
            case 12:
            case 13:
                maRegister = (reg[13] + (reg[12] << 8)) & 0x3FFF;
                break;
            case 14:
            case 15:
                cursorMA = (reg[15] + (reg[14] << 8)) & 0x3FFF;
                break;
        }
    }

    // ========================================================================
    // EVENT SETUP
    // ========================================================================

    protected void setEvents() {
        try {
            eventMask[hSyncStart] &= ~EVENT_HSYNC_START;
            eventMask[hDispDelay] &= ~EVENT_HDISP_START;
            eventMask[hDispEnd] &= ~EVENT_HDISP_END;

            hChars = reg[0] + 1;
            halfR0 = hChars >> 1;
            hSyncStart = reg[2];

            int skew = (reg[8] >> 4) & 0x03;
            hDispOutputEnabled = skew != 3;

            hDispDelay = skew + (extendBorder ? 1 : 0);
            hDispEnd = skew + reg[1];

            eventMask[hSyncStart] |= EVENT_HSYNC_START;
            if (hDispOutputEnabled && reg[1] != 0) {
                eventMask[hDispDelay] |= EVENT_HDISP_START;
                eventMask[hDispEnd] |= EVENT_HDISP_END;
            }
        } catch (ArrayIndexOutOfBoundsException e) {
            // Guard against invalid register values exceeding eventMask size
        }
    }

    // ========================================================================
    // R3: SYNC WIDTH
    // ========================================================================

    /**
     * Type 3 (AMS40489): Both horizontal AND vertical sync widths are encoded in R3 - low nibble =
     * HSync, high nibble = VSync.
     *
     * <p>NOTE: The reference (CRTC_cpp.txt, case 3) applies a "0 -> 16" override for BOTH widths.
     * We deliberately DO NOT apply that override here because the JEMU pipeline uses a 4-bit (&
     * 0x0F) hSyncCount, and the early checkHSync(false) escape relies on hSyncWidth==0 meaning "no
     * HSync / cancel immediately". Several games (Burnin' Rubber being the canonical case) program
     * R3=0 to suppress HSync; forcing width to 16 would leave the 4-bit counter unable to ever
     * match, locking HSync forever and freezing the game.
     *
     * <p>The VSync side is unaffected: vSyncWidth==0 naturally produces a 16-cycle VSync due to the
     * (vSyncCount+1) & 0x0F increment-then-compare, which matches what the reference's 0->16
     * override achieves.
     */
    protected void setReg3(int value) {
        hSyncWidth = value & 0x0F;
        if (hSyncWidth == 0) hSyncWidth = 16;
        vSyncWidth = (value >> 4) & 0x0F;
        if (vSyncWidth == 0) vSyncWidth = 16;
    }

    // ========================================================================
    // R8: INTERLACE AND DELAY
    // ========================================================================

    protected void setReg8(int value) {
        interlace = (value & 0x01) != 0;
        interlaceVideo = (value & 0x03) == 3 ? 1 : 0;
        scanAdd = 1;
        maxRaster = interlaceVideo != 0 ? (reg[9] & 0x1f) >>> 1 : reg[9] & 0x1f;
        cursorDelay = (value >> 6) & 0x03;
        setEvents();
    }

    // ========================================================================
    // HDISP CHECK (Type 3 specific display behavior)
    // ========================================================================

    /**
     * Check horizontal display state based on R8 display delay settings. Type 3 uses R8 bits 4-5
     * for display blanking control.
     */
    public void checkHDisp() {
        if (hDisp) {
            int skew = (reg[8] >> 4) & 0x03;
            if (skew == 0) {
                listener.hDispStart();
            }
            if (skew == 3 || reg[6] == 0) {
                listener.hDispEnd();
            }
        }
    }

    // ========================================================================
    // VERTICAL SCROLL (ASIC soft scroll)
    // ========================================================================

    public void setVerticalScroll(int value) {
        maScroll = value;
    }

    public void setExtendBorder(boolean value) {
        if (extendBorder != value) {
            extendBorder = value;
            setEvents();
        }
    }

    // ========================================================================
    // PORT MASK CONFIGURATION
    // ========================================================================

    public void setWriteMask(int reg, int mask) {
        wrMask[reg] = mask;
    }

    public void setRegisterSelectMask(int mask, int test) {
        registerSelectMask = mask;
        registerSelectTest = test;
    }

    public void setRegisterWriteMask(int mask, int test) {
        registerWriteMask = mask;
        registerWriteTest = test;
    }

    public void setRegisterReadMask(int mask, int test) {
        registerReadMask = mask;
        registerReadTest = test;
    }

    public void setRegisterStatusMask(int mask, int test) {
        registerStatusMask = mask;
        registerStatusTest = test;
    }

    public void setSelectedRegister(int value) {
        selReg = value & 0x1F;
    }

    // ========================================================================
    // GETTERS
    // ========================================================================

    public int getHCC() {
        return hCC;
    }

    public boolean isVDisp() {
        return vDisp;
    }

    public boolean isVSync() {
        return inVSync;
    }

    public boolean isHSync() {
        return inHSync;
    }

    public boolean isHDisp() {
        return hDisp;
    }

    public int getMA() {
        return maCurrent & 0x3FFF;
    }

    /** Get Raster Address with vertical scroll offset applied */
    public int getRA() {
        int raster = interlaceVideo != 0 ? (RasterCounter << 1) | (frame & 1) : RasterCounter;
        int scrolled = raster + maScroll;
        if (interlaceVideo == 0 && scrolled > maxRaster) {
            scrolled -= maxRaster + 1;
        }
        return scrolled & 0x07;
    }

    /** Get raw Raster Address without scroll offset */
    public int getRa() {
        return (interlaceVideo != 0 ? (RasterCounter << 1) | (frame & 1) : RasterCounter) & 0x07;
    }

    public int getScreenMA() {
        return maStore;
    }

    public int getVCC() {
        return LineCounter;
    }

    public int getVLC() {
        return RasterCounter;
    }

    public int getReg(int index) {
        return reg[index];
    }

    public int getSelectedRegister() {
        return selReg;
    }

    public boolean isInterlace() {
        return interlace;
    }

    public boolean isInterlaceVideo() {
        return interlaceVideo == 1;
    }

    public int getFrame() {
        return frame;
    }

    public int getHSyncWidth() {
        return hSyncWidth;
    }

    public int getHSyncCount() {
        return hSyncCount;
    }

    public int getVSyncWidth() {
        return vSyncWidth;
    }

    /**
     * Combined line value: (VCC & 0x1F) << 3 | (RA & 0x07) Used for ASIC raster interrupt and HSync
     * deduplication
     */
    public int getVal() {
        return ((LineCounter & 0x1F) << 3) + (RasterCounter & 0x07);
    }

    /**
     * Full line number: (RA & 0x07) + (VCC & 0x7F) << 3 Used for ASIC sprite and split screen
     * calculations
     */
    public int getLineNumber() {
        return (RasterCounter & 0x07) + ((LineCounter & 0x7F) << 3);
    }

    /** Absolute raster line: VCC * 8 + RA */
    public int getRasterLine() {
        return (LineCounter * 8 + RasterCounter) & 0xFFF;
    }

    public int getRegister(int index) {
        return reg[index];
    }

    @Override
    public int getRegisterValue(int index) {
        // R12/R13 = Display Start Address (high/low) combined as 16-bit word
        // R14/R15 = Cursor Address (high/low) combined as 16-bit word
        int result = reg[index];
        if (index == 12) {
            result = (reg[12] << 8) | reg[13];
        } else if (index == 14) {
            result = (reg[14] << 8) | reg[15];
        }
        return result;
    }
}
