/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Denise hardware component for Amiga.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.util.Arrays;

final class Denise {

    static final int OUT_WIDTH = 768;
    static final int OUT_HEIGHT = 576;

    private static final int FIRST_VISIBLE_LINE = 28;
    private static final int SCREEN_LEFT = 0x60;

    private static final int PIPELINE_LORES = 17;
    private static final int PIPELINE_HIRES = 9;
    private static final int PIPELINE_SUPERHIRES = 5;
    private static final int COLOR_WRITE_X_OFFSET = 4;
    private static final int COPPER_COLOR_PIPELINE_CCK = 6;
    private static final int COPPER_BPLCON0_PIPELINE_CCK = 5;
    private static final int BPLCON1_WRITE_X_OFFSET = 0;
    private static final int SPRITE_X_OFFSET = 4;
    private static final int SPRITE_Y_OFFSET = 0;
    private static final boolean ECS_AGNUS = false;
    private static final boolean DEBUG_HIDE_PF1 = Boolean.getBoolean("jemu.amiga.hidePf1");
    private static final boolean DEBUG_HIDE_PF2 = Boolean.getBoolean("jemu.amiga.hidePf2");
    private static final boolean DEBUG_HIDE_SPRITES = Boolean.getBoolean("jemu.amiga.hideSprites");
    private static final boolean DEBUG_SPRITES_FRONT =
            Boolean.getBoolean("jemu.amiga.spritesFront");
    // Diagnostic switch: use only to distinguish disabled DMA from a
    // serializer/timing error.  Normal emulation always honours DMACON.
    private static final boolean DEBUG_FORCE_SPRITE_DMA =
            Boolean.getBoolean("jemu.amiga.forceSpriteDma");
    private static final boolean DEBUG_SPRITE_TRACE = Boolean.getBoolean("jemu.amiga.spriteTrace");
    private static final int DEBUG_SPRITE_FRAME_TRACE_START =
            Integer.getInteger("jemu.amiga.spriteFrameTraceStart", -1);
    private static final int DEBUG_SPRITE_FRAME_TRACE_END =
            Integer.getInteger("jemu.amiga.spriteFrameTraceEnd", -1);
    private static final boolean DEBUG_CLX_TRACE = Boolean.getBoolean("jemu.amiga.clxTrace");
    private static final boolean DEBUG_BITPLANE_TRACE =
            Boolean.getBoolean("jemu.amiga500.bitplaneTrace");
    private static final int DEBUG_BITPLANE_TRACE_START =
            Integer.getInteger("jemu.amiga500.bitplaneTraceStart", -1);
    private static final int DEBUG_BITPLANE_TRACE_END =
            Integer.getInteger("jemu.amiga500.bitplaneTraceEnd", -1);

    // Pixel-source constants for priority resolution
    private static final byte SRC_BACKGROUND = 0;
    private static final byte SRC_PF1 = 1;
    private static final byte SRC_PF2 = 2;
    private static final int SPRITE_MASK_ALL = 0x00FF;
    private static final int[] PF1_EXPAND = {0, 0x01, 0x04, 0x05, 0x10, 0x11, 0x14, 0x15};
    private static final int[] PF2_EXPAND = {0, 0x02, 0x08, 0x0A, 0x20, 0x22, 0x28, 0x2A};

    protected boolean flickerFixer = true;
    protected boolean scanlines = false;

    private final AmigaMachine amiga;
    private final int[] regs;

    private final int[] color = new int[32];
    private final int[] colorRgb = new int[64];
    private final int[] workingPaletteRgb = new int[64];

    /*
     * AGA (Lisa) 256 x 24-bit colour palette.  It is written through the same
     * COLORxx registers but the destination colour index is chosen by BPLCON3
     * BANK (bits 15-13) and the nibble is directed by BPLCON3 LOCT (bit 9).
     * The OCS 64-entry path above is untouched: OCS software never sets the
     * BPLCON3 bank/LOCT bits, so bank 0 / LOCT clear reproduces exactly the
     * OCS colours (see AgaPalette).  The 8-plane renderer reads this table.
     */
    private final AgaPalette agaPalette = new AgaPalette();
    private final int[] agaColorRgb = new int[AgaPalette.SIZE];
    private final int[] lineAgaColorRgb = new int[AgaPalette.SIZE];
    private final int[] savedAgaColorRgb = new int[AgaPalette.SIZE];
    private final int[] workingAgaColorRgb = new int[AgaPalette.SIZE];

    private final int[] lineRegs = new int[512];
    private final int[] savedRegs = new int[512];
    private final int[] lineColor = new int[32];
    private final int[] lineColorRgb = new int[64];
    private final int[] savedColor = new int[32];
    private final int[] savedColorRgb = new int[64];

    private final boolean[] lineRegLatched = new boolean[512];

    private final int[] spritePos = new int[8];
    private final int[] spriteCtl = new int[8];
    private final int[] spriteDataA = new int[8];
    private final int[] spriteDataB = new int[8];
    private final int[][] spriteWideDataA = new int[8][4];
    private final int[][] spriteWideDataB = new int[8][4];
    private final boolean[] spriteArmed = new boolean[8];

    private final int[] spriteDmaPtr = new int[8];
    private final int[] spriteVStart = new int[8];
    private final int[] spriteVStop = new int[8];
    private final int[] spriteHStart = new int[8];
    private final boolean[] spriteAttached = new boolean[8];
    private final boolean[] spriteActive = new boolean[8];
    private final boolean[] spriteDisplaying = new boolean[8];
    private static final byte SPR_DMA_CONTROL = 0;
    private static final byte SPR_DMA_WAIT = 1;
    private static final byte SPR_DMA_DATA = 2;
    private final byte[] spriteDmaState = new byte[8];
    private final byte[] spriteDmaPendingKind = new byte[8];
    private final int[] spriteDmaFirstWord = new int[8];
    private final int[][] spriteDmaFirstWords = new int[8][4];
    private final int[][] spriteDmaSecondWords = new int[8][4];
    private final boolean[] spriteDmaPairPending = new boolean[8];

    private static final int MAX_MANUAL_SPRITES_PER_LINE = 32;
    private final int[] lineSprDataA = new int[8];
    private final int[] lineSprDataB = new int[8];
    private final int[][] lineSprWideDataA = new int[8][4];
    private final int[][] lineSprWideDataB = new int[8][4];
    // The renderer runs at end-of-line.  Keep the serializer attributes from
    // the DMA instant as well; Copper may already have programmed the next
    // multiplexed sprite by the time pixels are composed.
    private final int[] lineSprHStart = new int[8];
    private final boolean[] lineSprAttached = new boolean[8];
    private final boolean[] lineSprValid = new boolean[8];
    private final int[] manualSprCount = new int[8];
    private final int[][] manualSprX = new int[8][MAX_MANUAL_SPRITES_PER_LINE];
    private final int[][] manualSprDataA = new int[8][MAX_MANUAL_SPRITES_PER_LINE];
    private final int[][] manualSprDataB = new int[8][MAX_MANUAL_SPRITES_PER_LINE];
    private final boolean[][] manualSprAttached = new boolean[8][MAX_MANUAL_SPRITES_PER_LINE];

    private static final int MAX_COLOR0_EVENTS_PER_LINE = 64;
    private final int[] color0EventX = new int[MAX_COLOR0_EVENTS_PER_LINE];
    private final int[] color0EventRgb = new int[MAX_COLOR0_EVENTS_PER_LINE];
    private int color0EventCount;

    private static final int MAX_PALETTE_EVENTS_PER_LINE = 256;
    private final int[] paletteEventX = new int[MAX_PALETTE_EVENTS_PER_LINE];
    private final int[] paletteEventIndex = new int[MAX_PALETTE_EVENTS_PER_LINE];
    private final int[] paletteEventRgb = new int[MAX_PALETTE_EVENTS_PER_LINE];
    private final int[] paletteEventAgaRgb = new int[MAX_PALETTE_EVENTS_PER_LINE];
    private int paletteEventCount;

    /*
     * BPLCON1 is part of Denise's live serializer, not a once-per-line
     * layout register.  Copper zoomers (notably Sanity's Jesterday) rewrite
     * it every few colour clocks to repeat/skip source pixels across one
     * scanline.  Keeping only the first write turns the second half of the
     * zoom inside out and corrupts the perspective scroller.
     */
    private static final int MAX_BPLCON1_EVENTS_PER_LINE = 256;
    private final int[] bplcon1EventX = new int[MAX_BPLCON1_EVENTS_PER_LINE];
    private final int[] bplcon1EventValue = new int[MAX_BPLCON1_EVENTS_PER_LINE];
    private int bplcon1EventCount;

    private static final int MAX_BPLCON0_EVENTS_PER_LINE = 32;
    private final int[] bplcon0EventX = new int[MAX_BPLCON0_EVENTS_PER_LINE];
    private final int[] bplcon0EventValue = new int[MAX_BPLCON0_EVENTS_PER_LINE];
    private int bplcon0EventCount;

    // Per-scanline pixel source buffer for sprite priority resolution.
    // Two rows are allocated (for the two output rows per Amiga line).
    private final byte[] pixelSource = new byte[OUT_WIDTH * 2];
    private final byte[] collisionPlayfield = new byte[OUT_WIDTH * 2];
    private final short[] collisionSprites = new short[OUT_WIDTH * 2];

    private int[] capturedPixels;
    private int capturedWidth;
    private int capturedHeight;
    private int capturedActiveLines;
    private int capturedMaxPlanes;
    // One-shot AGA diagnostics: report once (to stderr) whether the 8-plane
    // render path was engaged, whether any effective colour index >= 64 (i.e.
    // a BPLCON3 bank above 0) was written, and whether the frame actually
    // contains any non-black pixels.  Helps diagnose "black AGA screen" without
    // needing to see the display.
    private boolean agaProbeReported;
    private boolean agaProbeRenderEngaged;
    private int agaProbeMaxEffectiveColor;
    private int agaProbeFrameCount;
    private int spriteClipLeftX;
    private int spriteClipRightX;
    private int currentLine;
    private int lineWriteCount;
    private Agnus currentAgnus;
    private boolean diwhighWritten;

    private boolean interlaceMode;
    private boolean lastInterlaceMode;
    private int currentFieldOffset;
    private boolean effectiveScanlines;

    /* OCS sprite DMA: two separate color-clock slots per sprite. */
    private static final int SPRITE_DMA_FIRST_HPOS = 0x15;
    private int spriteDmaSlotMask;

    // Cached per-line BPLCON2 for sprite priority
    private int lineBplcon2;
    private boolean lineDualPlayfield;
    private int clxcon;
    private int clxdat;
    private int frameCaptureCounter;

    Denise(AmigaMachine amiga, int[] regs) {
        this.amiga = amiga;
        this.regs = regs;
    }

    private static boolean isLineLayoutLatchedRegister(int reg) {
        return reg == 0x08E // DIWSTRT
                || reg == 0x090 // DIWSTOP
                || reg == 0x092 // DDFSTRT
                || reg == 0x094; // DDFSTOP
    }

    void reset() {
        agaPalette.reset();
        Arrays.fill(agaColorRgb, 0xFF000000);
        Arrays.fill(lineAgaColorRgb, 0xFF000000);
        Arrays.fill(savedAgaColorRgb, 0xFF000000);
        Arrays.fill(color, 0);
        for (int i = 0; i < 64; i++) {
            colorRgb[i] = 0xFF000000;
        }
        Arrays.fill(spritePos, 0);
        Arrays.fill(spriteCtl, 0);
        Arrays.fill(spriteDataA, 0);
        Arrays.fill(spriteDataB, 0);
        clearWords(spriteWideDataA);
        clearWords(spriteWideDataB);
        Arrays.fill(spriteArmed, false);
        Arrays.fill(spriteDmaPtr, 0);
        Arrays.fill(spriteVStart, 0);
        Arrays.fill(spriteVStop, 0);
        Arrays.fill(spriteHStart, 0);
        Arrays.fill(spriteAttached, false);
        Arrays.fill(spriteActive, false);
        Arrays.fill(spriteDisplaying, false);
        Arrays.fill(spriteDmaState, SPR_DMA_CONTROL);
        Arrays.fill(spriteDmaPendingKind, SPR_DMA_CONTROL);
        Arrays.fill(spriteDmaFirstWord, 0);
        clearWords(spriteDmaFirstWords);
        clearWords(spriteDmaSecondWords);
        Arrays.fill(spriteDmaPairPending, false);
        Arrays.fill(lineSprDataA, 0);
        Arrays.fill(lineSprDataB, 0);
        clearWords(lineSprWideDataA);
        clearWords(lineSprWideDataB);
        Arrays.fill(lineSprHStart, 0);
        Arrays.fill(lineSprAttached, false);
        Arrays.fill(lineSprValid, false);
        Arrays.fill(manualSprCount, 0);
        Arrays.fill(lineRegs, 0);
        Arrays.fill(savedRegs, 0);
        Arrays.fill(lineRegLatched, false);
        Arrays.fill(lineColor, 0);
        Arrays.fill(savedColor, 0);
        for (int i = 0; i < 64; i++) {
            lineColorRgb[i] = 0xFF000000;
            savedColorRgb[i] = 0xFF000000;
        }
        Arrays.fill(pixelSource, SRC_BACKGROUND);
        Arrays.fill(collisionPlayfield, (byte) 0);
        Arrays.fill(collisionSprites, (short) 0);
        currentLine = 0;
        diwhighWritten = false;
        lineWriteCount = 0;
        currentAgnus = null;
        color0EventCount = 0;
        paletteEventCount = 0;
        bplcon1EventCount = 0;
        bplcon0EventCount = 0;
        interlaceMode = false;
        lastInterlaceMode = false;
        currentFieldOffset = 0;
        effectiveScanlines = false;
        lineBplcon2 = 0;
        lineDualPlayfield = false;
        clxcon = 0;
        clxdat = 0;
        frameCaptureCounter = 0;
    }

    private static void clearWords(int[][] words) {
        for (int[] row : words) {
            Arrays.fill(row, 0);
        }
    }

    void startFrameCapture(int[] pixels, int width, int height) {
        frameCaptureCounter++;
        capturedPixels = pixels;
        capturedWidth = width;
        capturedHeight = height;
        capturedActiveLines = 0;
        capturedMaxPlanes = 0;

        int bplcon0 = regs[0x100] & 0xFFFF;
        boolean laceActive = (bplcon0 & 0x0004) != 0;
        boolean newInterlace = flickerFixer && laceActive;

        if (newInterlace) {
            boolean longField = (currentAgnus != null) ? currentAgnus.isLongFrame() : false;
            interlaceMode = true;
            currentFieldOffset = longField ? 0 : 1;
            effectiveScanlines = false;

            if (pixels != null) {
                if (!lastInterlaceMode) {
                    Arrays.fill(pixels, colorRgb[0]);
                } else {
                    clearInterlaceField(pixels, width, height, currentFieldOffset, colorRgb[0]);
                }
            }
        } else {
            interlaceMode = false;
            currentFieldOffset = 0;
            effectiveScanlines = scanlines;

            if (pixels != null) {
                if (effectiveScanlines) {
                    Arrays.fill(pixels, 0xFF000000);
                } else {
                    Arrays.fill(pixels, colorRgb[0]);
                }
            }
        }
        lastInterlaceMode = interlaceMode;

        for (int s = 0; s < 8; s++) {
            int ptrRegH = 0x120 + s * 4;
            int ptrRegL = ptrRegH + 2;
            spriteDmaPtr[s] =
                    (((regs[ptrRegH] & 0xFFFF) << 16) | (regs[ptrRegL] & 0xFFFF)) & 0x00FFFFFE;
            spriteActive[s] = false;
            spriteDisplaying[s] = false;
            spriteDmaState[s] = SPR_DMA_CONTROL;
            spriteDmaPairPending[s] = false;
            if (isSpriteFrameTraceActive() && spriteDmaPtr[s] != 0) {
                System.out.printf(
                        "[SPR/FRAME] f=%d s=%d ptr=$%06x regs=$%04x/%04x%n",
                        frameCaptureCounter,
                        s,
                        spriteDmaPtr[s],
                        regs[ptrRegH] & 0xFFFF,
                        regs[ptrRegL] & 0xFFFF);
            }
        }
        Arrays.fill(lineSprValid, false);
        Arrays.fill(manualSprCount, 0);
    }

    private boolean isSpriteFrameTraceActive() {
        return DEBUG_SPRITE_FRAME_TRACE_START >= 0
                && frameCaptureCounter >= DEBUG_SPRITE_FRAME_TRACE_START
                && (DEBUG_SPRITE_FRAME_TRACE_END < DEBUG_SPRITE_FRAME_TRACE_START
                        || frameCaptureCounter <= DEBUG_SPRITE_FRAME_TRACE_END);
    }

    private void clearInterlaceField(int[] pixels, int width, int height, int field, int rgb) {
        if (pixels == null || width <= 0 || height <= 0) {
            return;
        }
        for (int y = field & 1; y < height; y += 2) {
            int off = y * width;
            Arrays.fill(pixels, off, off + width, rgb);
        }
    }

    void startScanline(int amigaY, Agnus agnus) {
        currentLine = amigaY;
        currentAgnus = agnus;
        lineWriteCount = 0;
        System.arraycopy(regs, 0, lineRegs, 0, Math.min(regs.length, lineRegs.length));
        System.arraycopy(color, 0, lineColor, 0, color.length);
        System.arraycopy(colorRgb, 0, lineColorRgb, 0, colorRgb.length);
        System.arraycopy(agaColorRgb, 0, lineAgaColorRgb, 0, agaColorRgb.length);
        Arrays.fill(lineRegLatched, false);
        Arrays.fill(manualSprCount, 0);
        Arrays.fill(lineSprAttached, false);
        Arrays.fill(lineSprValid, false);
        spriteDmaSlotMask = 0;
        Arrays.fill(spriteDmaPairPending, false);
        color0EventCount = 0;
        paletteEventCount = 0;
        bplcon1EventCount = 0;
        bplcon0EventCount = 0;
    }

    void renderScanline(int amigaY, Agnus agnus) {
        if (capturedPixels == null || capturedWidth <= 0 || capturedHeight <= 0) {
            return;
        }
        // VPOSW can establish field parity during vertical blank, after
        // startFrameCapture. Do not retain the old parity for the whole field.
        if (interlaceMode) currentFieldOffset = agnus.isLongFrame() ? 0 : 1;

        System.arraycopy(regs, 0, savedRegs, 0, Math.min(regs.length, savedRegs.length));
        System.arraycopy(color, 0, savedColor, 0, color.length);
        System.arraycopy(colorRgb, 0, savedColorRgb, 0, colorRgb.length);
        System.arraycopy(agaColorRgb, 0, savedAgaColorRgb, 0, agaColorRgb.length);

        System.arraycopy(lineRegs, 0, regs, 0, Math.min(regs.length, lineRegs.length));
        System.arraycopy(lineColor, 0, color, 0, color.length);
        System.arraycopy(lineColorRgb, 0, colorRgb, 0, colorRgb.length);
        System.arraycopy(lineAgaColorRgb, 0, agaColorRgb, 0, agaColorRgb.length);
        try {
            renderScanlineInternal(amigaY, agnus);
        } finally {
            System.arraycopy(savedRegs, 0, regs, 0, Math.min(regs.length, savedRegs.length));
            System.arraycopy(savedColor, 0, color, 0, color.length);
            System.arraycopy(savedColorRgb, 0, colorRgb, 0, colorRgb.length);
            System.arraycopy(savedAgaColorRgb, 0, agaColorRgb, 0, agaColorRgb.length);
        }
    }

    private void renderScanlineInternal(int amigaY, Agnus agnus) {
        if (capturedPixels == null || capturedWidth <= 0 || capturedHeight <= 0) {
            return;
        }

        int bplcon0 = regs[0x100] & 0xFFFF;

        boolean dmaOn =
                (agnus.getDmacon() & (Agnus.DMA_MASTER | Agnus.DMA_BITPLANE))
                        == (Agnus.DMA_MASTER | Agnus.DMA_BITPLANE);

        int diwstrt = regs[0x08E] & 0xFFFF;
        int diwstop = regs[0x090] & 0xFFFF;

        int diwStartH;
        int diwStopH;
        int stopX = (diwstop & 0xFF) ^ 0x100;
        if (stopX < 457) {
            diwStartH = diwstrt & 0xFF;
            diwStopH = stopX;
        } else {
            diwStartH = 88;
            diwStopH = 472;
        }

        int outY = amigaLineToOutputY(amigaY);

        int windowLeftX = (diwStartH - SCREEN_LEFT) << 1;
        int windowRightX = (diwStopH - SCREEN_LEFT) << 1;
        spriteClipLeftX = Math.max(0, windowLeftX);
        spriteClipRightX = Math.min(capturedWidth, windowRightX);
        // Cache BPLCON2 for sprite priority. The playfield mode is resolved
        // below after early BPLCON0 writes have been applied.
        lineBplcon2 = regs[0x104] & 0xFFFF;

        // Clear the pixel source buffer for this scanline
        Arrays.fill(pixelSource, SRC_BACKGROUND);
        Arrays.fill(collisionPlayfield, (byte) 0);
        Arrays.fill(collisionSprites, (short) 0);

        if (!dmaOn) {
            fillBackgroundLine(outY);
            renderSpritesOnLine(outY);
            return;
        }

        if (!agnus.isVerticalDiwVisible()) {
            fillBackgroundLine(outY);
            renderSpritesOnLine(outY);
            return;
        }

        capturedActiveLines++;

        int bplcon1 = regs[0x102] & 0xFFFF;
        int ddfstrt = regs[0x092] & 0x00FC;
        int ddfstop = regs[0x094] & 0x00FC;

        /*
         * Resolve the mode which is present when bitplane DMA starts. An
         * early BPLCON0 write changes not only BPU, but also the fetch rate
         * and serializer layout. Treating only the plane count as current
         * mixed a 36-word hires Agnus fetch with Denise's 18-word lowres
         * renderer (the stray line above HumanTarget's MELON panel).
         */
        int fetchMode = bplcon0;
        int provisionalResolution = Agnus.resolutionFromBplcon0(fetchMode);
        boolean provisionalHires = provisionalResolution == 1;
        int provisionalDdfStart = ddfstrt != 0 ? ddfstrt : (provisionalHires ? 0x3C : 0x38);
        int firstFetchHpos =
                Math.max(0x18, provisionalDdfStart)
                        + Agnus.fetchStartCcks(provisionalResolution, regs[0x1FC])
                        - 1;
        int firstFetchX = beamHposToOutputX(firstFetchHpos);
        for (int i = 0; i < bplcon0EventCount && bplcon0EventX[i] <= firstFetchX; i++) {
            fetchMode = bplcon0EventValue[i];
        }

        int resolution = Agnus.resolutionFromBplcon0(fetchMode);
        boolean hires = resolution == 1;
        boolean ham = (fetchMode & 0x0800) != 0;
        boolean dual = (fetchMode & 0x0400) != 0;
        int planes = Agnus.planeCountFromBplcon0(fetchMode);
        boolean ehb = !ham && !dual && planes == 6;
        lineDualPlayfield = dual;
        if (planes > capturedMaxPlanes) {
            capturedMaxPlanes = planes;
        }

        if (ddfstrt == 0) {
            ddfstrt = resolution == 1 ? 0x3C : 0x38;
        }
        if (ddfstop == 0) {
            ddfstop = resolution == 1 ? 0xD4 : 0xD0;
        }
        ddfstop = Agnus.effectiveDdfStop(ddfstop, bplcon0, regs[0x1DC]);

        int pf1Scroll = calculatePlaneScroll(bplcon1, false, ddfstrt, resolution);
        int pf2Scroll = calculatePlaneScroll(bplcon1, true, ddfstrt, resolution);

        if (planes == 0) {
            fillBackgroundLine(outY);
            renderSpritesOnLine(outY);
            return;
        }

        int fetchWords =
                Agnus.calculateLineFetchWords(
                        ddfstrt,
                        ddfstop,
                        resolution,
                        regs[0x1FC],
                        regs[0x108],
                        regs[0x10A],
                        fetchMode);
        if (fetchWords <= 0) {
            fillBackgroundLine(outY);
            renderSpritesOnLine(outY);
            return;
        }

        int[][] bplData = agnus.fetchBitplaneWords(planes, fetchWords);
        int availableWords = availableBitplaneWords(bplData, planes);
        if (isBitplaneTraceActive(amigaY)) {
            System.out.printf(
                    "[BPL] line=%03d con0=$%04x con1=$%04x diw=$%04x/$%04x ddf=$%02x/$%02x words=%d ptr=$%06x/$%06x/$%06x%n",
                    amigaY,
                    bplcon0,
                    bplcon1,
                    diwstrt,
                    diwstop,
                    ddfstrt,
                    ddfstop,
                    fetchWords,
                    agnus.getBplPtr(0),
                    agnus.getBplPtr(1),
                    agnus.getBplPtr(2));
        }
        if (availableWords <= 0) {
            fillBackgroundLine(outY);
            renderSpritesOnLine(outY);
            return;
        }

        if (outY < 0 || outY + 1 >= capturedHeight) {
            renderSpritesOnLine(outY);
            return;
        }

        fillBackgroundLine(outY);

        int fetchBaseX;
        if (resolution == 2) {
            int unscrolledH = (ddfstrt << 1) + superHiresPipeline(ddfstrt, ddfstop, regs[0x1FC]);
            fetchBaseX = ((unscrolledH - SCREEN_LEFT) << 1);
        } else if (dual) {
            int unscrolledH =
                    (ddfstrt << 1)
                            + (hires
                                    ? hiresPipeline(ddfstrt, ddfstop, regs[0x1FC], false)
                                    : PIPELINE_LORES);
            fetchBaseX = ((unscrolledH - SCREEN_LEFT) << 1);
        } else {
            if (hires) {
                // Workbench's completed terminal block advances the Hires
                // serializer by one word. The AGA CLI uses the shorter phase
                // despite identical DDF bounds (see Agnus helper).
                boolean terminalBlock =
                        Agnus.usesCompletedWorkbenchHiresBlock(
                                ddfstrt,
                                ddfstop,
                                resolution,
                                regs[0x1FC],
                                regs[0x108],
                                regs[0x10A],
                                fetchMode);
                int hiresPhase = hiresPipeline(ddfstrt, ddfstop, regs[0x1FC], terminalBlock);
                int unscrolledH = (ddfstrt << 1) + hiresPhase;
                fetchBaseX = ((unscrolledH - SCREEN_LEFT) << 1);
            } else {
                int unscrolledH = (ddfstrt << 1) + PIPELINE_LORES;
                fetchBaseX = ((unscrolledH - SCREEN_LEFT) << 1);
            }
        }

        // Agnus latches the DMA window before the line is drawn.  If the
        // Copper changes DDFSTRT/DDFSTOP later in the line, Denise's visual
        // register snapshot must not invent an extra source word beyond the
        // words which Agnus actually fetched.
        int totalBits =
                Math.min(Math.min(fetchWords, availableWords), agnus.getLineBitplaneDmaFetchWords())
                        * 16;
        int hamColor = planes > 6 ? agaPalette.rgb(0) : colorRgb[0];

        if (dual) {
            renderDualPlayfield(
                    bplData,
                    planes,
                    totalBits,
                    fetchBaseX,
                    pf1Scroll,
                    pf2Scroll,
                    windowLeftX,
                    windowRightX,
                    outY,
                    resolution);
        } else {
            renderSinglePlayfield(
                    bplData,
                    planes,
                    totalBits,
                    fetchBaseX,
                    pf1Scroll,
                    pf2Scroll,
                    windowLeftX,
                    windowRightX,
                    outY,
                    resolution,
                    ham,
                    ehb,
                    hamColor,
                    ddfstrt);
        }

        renderSpritesOnLine(outY);
    }

    private boolean isBitplaneTraceActive(int amigaY) {
        return DEBUG_BITPLANE_TRACE
                && DEBUG_BITPLANE_TRACE_START >= 0
                && amigaY >= DEBUG_BITPLANE_TRACE_START
                && (DEBUG_BITPLANE_TRACE_END < DEBUG_BITPLANE_TRACE_START
                        || amigaY <= DEBUG_BITPLANE_TRACE_END);
    }

    private int availableBitplaneWords(int[][] bplData, int planes) {
        if (bplData == null || planes <= 0) {
            return 0;
        }
        int words = Integer.MAX_VALUE;
        int usablePlanes = Math.min(planes, bplData.length);
        for (int p = 0; p < usablePlanes; p++) {
            if (bplData[p] == null) {
                return 0;
            }
            words = Math.min(words, bplData[p].length);
        }
        return words == Integer.MAX_VALUE ? 0 : words;
    }

    private int getDiwStartY(int diwstrt, int diwstop) {
        int vstrt = (diwstrt >>> 8) & 0xFF;
        if (ECS_AGNUS && diwhighWritten) {
            vstrt |= (regs[0x1E4] & 0x000F) << 8;
        }
        return vstrt;
    }

    private int getDiwStopY(int diwstrt, int diwstop) {
        int vstop = (diwstop >>> 8) & 0xFF;
        if (ECS_AGNUS && diwhighWritten) {
            vstop |= ((regs[0x1E4] >>> 8) & 0x000F) << 8;
        } else if ((vstop & 0x80) == 0) {
            vstop |= 0x100;
        }
        return vstop;
    }

    private void renderSinglePlayfield(
            int[][] bplData,
            int planes,
            int totalBits,
            int fetchBaseX,
            int oddPlaneScroll,
            int evenPlaneScroll,
            int windowLeftX,
            int windowRightX,
            int outY,
            int resolution,
            boolean ham,
            boolean ehb,
            int hamColor,
            int ddfstrt) {

        final int[] palette = workingPaletteRgb;
        System.arraycopy(lineColorRgb, 0, palette, 0, lineColorRgb.length);
        final int[] agaColors = workingAgaColorRgb;
        System.arraycopy(lineAgaColorRgb, 0, agaColors, 0, lineAgaColorRgb.length);
        final int pixelWidth = resolution == 0 ? 2 : 1;
        int paletteEventPos = 0;
        int bplcon0EventPos = 0;
        int activePlanes = planes;

        /*
         * BPLCON1 delays the serial output of the two plane groups; it does
         * not move a complete playfield.  In a single playfield, planes 1,
         * 3 and 5 use the low nibble while planes 2, 4 and 6 use the high
         * nibble.  Demos deliberately use unequal values (Elysium uses $67)
         * and therefore expose the old "shift the destination X" shortcut
         * as broken colour bits and torn characters.
         */
        int maxScroll = Math.max(oddPlaneScroll, evenPlaneScroll);
        for (int i = 0; i < bplcon1EventCount; i++) {
            int value = bplcon1EventValue[i];
            maxScroll =
                    Math.max(maxScroll, calculatePlaneScroll(value, false, ddfstrt, resolution));
            maxScroll = Math.max(maxScroll, calculatePlaneScroll(value, true, ddfstrt, resolution));
        }
        int outputBits = totalBits + maxScroll;
        int bplcon1EventPos = 0;
        int packedBase = -8, packedOdd = -1, packedEven = -1, packedPlanes = -1;
        long packedPixels = 0;
        for (int bitNum = 0; bitNum < outputBits; bitNum++) {
            // JEMU's frame buffer has Hires granularity.  A SuperHires
            // source contributes one output pixel for each pair of Lisa
            // serializer pixels. HAM still decodes both before downsampling.
            boolean emitPixel = resolution != 2 || (bitNum & 1) == 0;
            int outX = sourceBitToOutputX(fetchBaseX, bitNum, resolution);
            paletteEventPos = advancePaletteEvents(palette, agaColors, paletteEventPos, outX);

            while (bplcon0EventPos < bplcon0EventCount && bplcon0EventX[bplcon0EventPos] <= outX) {
                int value = bplcon0EventValue[bplcon0EventPos++];
                boolean wasHam = ham;
                activePlanes = Agnus.planeCountFromBplcon0(value);
                ham = (value & 0x0800) != 0;
                ehb = !ham && (value & 0x0400) == 0 && activePlanes == 6;
                if (ham && !wasHam) {
                    // WinUAE's setlasthamcolor(): entering HAM starts from
                    // the direct colour selected before the mode switch.
                    hamColor = activePlanes >= 7 ? agaPalette.rgb(0) : palette[0];
                }
            }

            while (bplcon1EventPos < bplcon1EventCount && bplcon1EventX[bplcon1EventPos] <= outX) {
                int value = bplcon1EventValue[bplcon1EventPos++];
                oddPlaneScroll = calculatePlaneScroll(value, false, ddfstrt, resolution);
                evenPlaneScroll = calculatePlaneScroll(value, true, ddfstrt, resolution);
            }

            // HAM is a serial colour latch, not independent RGB pixels.
            // Decode the discarded SHRES pixels too: they may change a colour
            // component which the following visible pixel must retain.
            if (!emitPixel && !ham) continue;
            int block = bitNum & ~7;
            if (block != packedBase
                    || activePlanes != packedPlanes
                    || oddPlaneScroll != packedOdd
                    || evenPlaneScroll != packedEven) {
                packedBase = block;
                packedPlanes = activePlanes;
                packedOdd = oddPlaneScroll;
                packedEven = evenPlaneScroll;
                packedPixels =
                        packPlanePixels(
                                bplData,
                                Math.min(planes, activePlanes),
                                block,
                                oddPlaneScroll,
                                evenPlaneScroll);
            }
            int idx = (int) (packedPixels >>> ((bitNum & 7) << 3)) & 255;

            if (outX + pixelWidth <= windowLeftX
                    || outX >= windowRightX
                    || outX + pixelWidth <= 0
                    || outX >= capturedWidth) {
                if (ham && activePlanes >= 5) {
                    hamColor =
                            activePlanes >= 7
                                    ? applyHam8(hamColor, idx, agaColors)
                                    : applyHam(hamColor, idx, palette);
                }
                continue;
            }

            int rgb;
            if (ham && activePlanes >= 7) {
                hamColor = applyHam8(hamColor, idx, agaColors);
                rgb = hamColor;
                agaProbeRenderEngaged = true;
            } else if (activePlanes > 6) {
                // AGA direct colour: full 7/8-bit index into the 256x24-bit
                // table. BPLCON4's high byte XORs the playfield index.
                rgb = agaColors[(idx ^ ((regs[0x10C] >>> 8) & 0xFF)) & 0xFF];
                if (idx != 0) {
                    agaProbeRenderEngaged = true;
                }
            } else if (ham && activePlanes >= 5) {
                hamColor = applyHam(hamColor, idx, palette);
                rgb = hamColor;
            } else if (ehb) {
                rgb =
                        ((idx & 0x20) != 0)
                                ? halfBright(agaColors[idx & 0x1F])
                                : agaColors[idx & 0x1F];
            } else {
                rgb = agaColors[idx & 31];
            }

            if (emitPixel)
                writePlayfieldPixelPair(
                        outX,
                        outY,
                        pixelWidth,
                        rgb,
                        idx != 0 ? SRC_PF1 : SRC_BACKGROUND,
                        idx & 0xFF);
        }
    }

    // Each byte lookup expands eight plane bits into eight separate pixel
    // bytes. ORing up to eight expanded planes gives eight colour indices.
    // This cache contains no guest memory: self-modifying bitmaps remain live.
    private static final long[] BITPLANE_BYTE_TO_PIXELS = buildBitplaneByteTable();

    private static long[] buildBitplaneByteTable() {
        long[] result = new long[256];
        for (int value = 0; value < 256; value++)
            for (int bit = 0; bit < 8; bit++)
                if ((value & (128 >>> bit)) != 0) result[value] |= 1L << (bit * 8);
        return result;
    }

    static int readShiftedPlaneByte(int[] data, int outputBit, int delay) {
        if (data == null || data.length == 0) return 0;
        int source = outputBit - delay;
        if (source < 0) return source <= -8 ? 0 : ((data[0] >>> 8) & 255) >>> -source;
        int word = source >>> 4;
        if (word >= data.length) return 0;
        int pair = (data[word] << 16) | (word + 1 < data.length ? data[word + 1] & 65535 : 0);
        return (pair >>> (24 - (source & 15))) & 255;
    }

    static long packPlanePixels(
            int[][] data, int planes, int outputBit, int oddDelay, int evenDelay) {
        long pixels = 0;
        for (int plane = 0, count = Math.min(8, Math.min(planes, data.length));
                plane < count;
                plane++) {
            int value =
                    readShiftedPlaneByte(
                            data[plane], outputBit, (plane & 1) == 0 ? oddDelay : evenDelay);
            pixels |= BITPLANE_BYTE_TO_PIXELS[value] << plane;
        }
        return pixels;
    }

    static int readShiftedPlaneBit(int[] planeData, int outputBit, int delay) {
        int sourceBit = outputBit - delay;
        if (planeData == null || sourceBit < 0) {
            return 0;
        }
        int word = sourceBit >>> 4;
        if (word >= planeData.length) {
            return 0;
        }
        return (planeData[word] >>> (15 - (sourceBit & 15))) & 1;
    }

    private int calculatePlaneScroll(int bplcon1, boolean even, int ddfstrt, int resolution) {
        if (!amiga.getAmigaModel().hasAga())
            return calculateScroll((bplcon1 >>> (even ? 4 : 0)) & 15, ddfstrt, resolution);
        return agaPlaneScroll(bplcon1, even, ddfstrt, resolution, regs[0x1FC]);
    }

    static int agaPlaneScroll(int bplcon1, boolean even, int ddfstrt, int resolution, int fmode) {
        // Lisa extends each nibble by PFxH6/7 at bits 10/11 (14/15).
        // Truncating these before the fetch-width wrap makes 32/64-bit
        // backgrounds jump by whole words when their pointer steps.
        int group = bplcon1 >>> (even ? 4 : 0);
        int delay = (group & 15) | ((group >>> 6) & 48);
        if ((ddfstrt & 4) != 0) delay += 8;
        if (resolution == 1 && (ddfstrt & 2) != 0) delay += 4;
        int bits = 16 << Agnus.normalizedFetchMode(fmode);
        return (delay << resolution) & (bits - 1);
    }

    private int calculateScroll(int rawScroll, int ddfstrt, int resolution) {
        int loresScroll = rawScroll & 0x0F;
        if ((ddfstrt & 0x04) != 0) {
            loresScroll = (loresScroll + 8) & 0x0F;
        }
        if (resolution == 0) {
            return loresScroll;
        }
        if (resolution == 1) {
            int hiresScroll = loresScroll & 0x07;
            if ((ddfstrt & 0x02) != 0) {
                hiresScroll = (hiresScroll + 4) & 0x07;
            }
            return hiresScroll << 1;
        }
        return (loresScroll & 0x03) << 2;
    }

    static int sourceBitToOutputX(int fetchBaseX, int sourceBit, int resolution) {
        if (resolution <= 0) {
            return fetchBaseX + sourceBit * 2;
        }
        if (resolution == 1) {
            return fetchBaseX + sourceBit;
        }
        return fetchBaseX + (sourceBit >>> 1);
    }

    static int hiresPipeline(int ddfstrt, int ddfstop, int fmode, boolean terminalBlock) {
        // Complete 64-bit fetch blocks need their own serializer origin, not
        // the 16-bit CLI phase. Biing uses this span in both its one-plane
        // intro captions and eight-plane game screen: source pixel zero is
        // at host x=64, not x=50. Do not shift DIW, sprites or DMA pointers.
        // Like the SHRES mapping below this is a line-renderer compatibility
        // phase, not a replacement for a cycle-exact AGA fetch sequencer.
        if (Agnus.normalizedFetchMode(fmode) == 2 && ddfstrt == 0x38 && ddfstop == 0xd8) return 16;
        return PIPELINE_HIRES + (terminalBlock ? 8 : 0);
    }

    static int superHiresPipeline(int ddfstrt, int ddfstop, int fmode) {
        // The line-at-once renderer stores this Workbench span as complete
        // eight-CCK fetch units (84 words), not individual two-CCK SHRES
        // transfers. Its serializer origin must use the same block phase.
        // Compatibility mapping, not a cycle-exact Denise pipeline model.
        if (Agnus.normalizedFetchMode(fmode) == 0 && ddfstrt == 0x38 && ddfstop == 0xd8) return 17;
        return PIPELINE_SUPERHIRES;
    }

    private void renderDualPlayfield(
            int[][] bplData,
            int planes,
            int totalBits,
            int fetchBaseX,
            int pf1Scroll,
            int pf2Scroll,
            int windowLeftX,
            int windowRightX,
            int outY,
            int resolution) {

        final int[] p0 = planes > 0 ? bplData[0] : null;
        final int[] p1 = planes > 1 ? bplData[1] : null;
        final int[] p2 = planes > 2 ? bplData[2] : null;
        final int[] p3 = planes > 3 ? bplData[3] : null;
        final int[] p4 = planes > 4 ? bplData[4] : null;
        final int[] p5 = planes > 5 ? bplData[5] : null;
        final int[] palette = workingPaletteRgb;
        System.arraycopy(lineColorRgb, 0, palette, 0, lineColorRgb.length);
        final int[] agaColors = workingAgaColorRgb;
        System.arraycopy(lineAgaColorRgb, 0, agaColors, 0, lineAgaColorRgb.length);
        final boolean pf2InFront = (regs[0x104] & 0x0040) != 0;
        final int pixW = resolution == 0 ? 2 : 1;
        int paletteEventPos = 0;

        int maxScroll = Math.max(pf1Scroll, pf2Scroll);
        for (int i = 0; i < bplcon1EventCount; i++) {
            int value = bplcon1EventValue[i];
            maxScroll =
                    Math.max(
                            maxScroll,
                            calculatePlaneScroll(value, false, regs[0x092] & 0x00FC, resolution));
            maxScroll =
                    Math.max(
                            maxScroll,
                            calculatePlaneScroll(value, true, regs[0x092] & 0x00FC, resolution));
        }

        int bplcon1EventPos = 0;
        int outputBits = totalBits + maxScroll;
        for (int bitNum = 0; bitNum < outputBits; bitNum++) {
            if (resolution == 2 && (bitNum & 1) != 0) {
                continue;
            }
            int outX = sourceBitToOutputX(fetchBaseX, bitNum, resolution);
            paletteEventPos = advancePaletteEvents(palette, agaColors, paletteEventPos, outX);
            while (bplcon1EventPos < bplcon1EventCount && bplcon1EventX[bplcon1EventPos] <= outX) {
                int value = bplcon1EventValue[bplcon1EventPos++];
                int ddfstrt = regs[0x092] & 0x00FC;
                pf1Scroll = calculatePlaneScroll(value, false, ddfstrt, resolution);
                pf2Scroll = calculatePlaneScroll(value, true, ddfstrt, resolution);
            }

            int pf1Idx =
                    readShiftedPlaneBit(p0, bitNum, pf1Scroll)
                            | (readShiftedPlaneBit(p2, bitNum, pf1Scroll) << 1)
                            | (readShiftedPlaneBit(p4, bitNum, pf1Scroll) << 2);
            int pf2Idx =
                    readShiftedPlaneBit(p1, bitNum, pf2Scroll)
                            | (readShiftedPlaneBit(p3, bitNum, pf2Scroll) << 1)
                            | (readShiftedPlaneBit(p5, bitNum, pf2Scroll) << 2);

            if (outX + pixW <= windowLeftX
                    || outX >= windowRightX
                    || outX + pixW <= 0
                    || outX >= capturedWidth) {
                continue;
            }

            boolean showPf2 =
                    !DEBUG_HIDE_PF2 && pf2Idx != 0 && (pf2InFront || DEBUG_HIDE_PF1 || pf1Idx == 0);
            if (showPf2) {
                writePlayfieldPixelPair(
                        outX, outY, pixW, agaColors[8 + pf2Idx], SRC_PF2, PF2_EXPAND[pf2Idx]);
            } else if (!DEBUG_HIDE_PF1 && pf1Idx != 0) {
                writePlayfieldPixelPair(
                        outX, outY, pixW, agaColors[pf1Idx], SRC_PF1, PF1_EXPAND[pf1Idx]);
            } else if (!DEBUG_HIDE_PF2 && pf2Idx != 0) {
                writePlayfieldPixelPair(
                        outX, outY, pixW, agaColors[8 + pf2Idx], SRC_PF2, PF2_EXPAND[pf2Idx]);
            }
        }
    }

    private int expandPf1Index(int pfIdx) {
        return PF1_EXPAND[pfIdx & 7];
    }

    private int expandPf2Index(int pfIdx) {
        return PF2_EXPAND[pfIdx & 7];
    }

    private int extractPf1Index(int[][] bplData, int planes, int word, int bit) {
        int idx = 0;
        if (planes > 0) idx |= readPlaneBit(bplData, 0, word, bit);
        if (planes > 2) idx |= readPlaneBit(bplData, 2, word, bit) << 1;
        if (planes > 4) idx |= readPlaneBit(bplData, 4, word, bit) << 2;
        return idx;
    }

    private int extractPf2Index(int[][] bplData, int planes, int word, int bit) {
        int idx = 0;
        if (planes > 1) idx |= readPlaneBit(bplData, 1, word, bit);
        if (planes > 3) idx |= readPlaneBit(bplData, 3, word, bit) << 1;
        if (planes > 5) idx |= readPlaneBit(bplData, 5, word, bit) << 2;
        return idx;
    }

    private int readPlaneBit(int[][] bplData, int plane, int word, int bit) {
        if (bplData == null
                || plane < 0
                || plane >= bplData.length
                || bplData[plane] == null
                || word < 0
                || word >= bplData[plane].length) {
            return 0;
        }
        return (bplData[plane][word] >>> bit) & 1;
    }

    private int getLineDyStart() {
        if (interlaceMode) {
            return currentFieldOffset;
        }
        return 0;
    }

    private int getLineDyEnd() {
        if (interlaceMode) {
            return currentFieldOffset + 1;
        }
        if (effectiveScanlines) {
            return 1;
        }
        return 2;
    }

    /** Write a pixel pair AND record its playfield source in pixelSource[]. */
    private void writePixelPairWithSource(int outX, int outY, int pixelWidth, int rgb, byte src) {
        if (capturedPixels == null) {
            return;
        }

        int startX = Math.max(0, outX);
        int endX = Math.min(capturedWidth, outX + pixelWidth);
        if (startX >= endX) {
            return;
        }

        int dyStart = getLineDyStart();
        int rows = getLineDyEnd() - dyStart;
        for (int row = 0; row < rows; row++) {
            int py = outY + dyStart + row;
            if (py < 0 || py >= capturedHeight) {
                continue;
            }
            int rowOff = py * capturedWidth;
            int srcRowOff = row * OUT_WIDTH;
            for (int px = startX; px < endX; px++) {
                capturedPixels[rowOff + px] = rgb;
                if (px < OUT_WIDTH) {
                    pixelSource[srcRowOff + px] = src;
                }
            }
        }
    }

    private void writePlayfieldPixelPair(
            int outX, int outY, int pixelWidth, int rgb, byte src, int playfieldBits) {
        if (capturedPixels == null) {
            return;
        }

        int startX = Math.max(0, outX);
        int endX = Math.min(capturedWidth, outX + pixelWidth);
        if (startX >= endX) {
            return;
        }

        int dyStart = getLineDyStart();
        int rows = getLineDyEnd() - dyStart;
        byte bits = (byte) (playfieldBits & 0x3F);

        for (int row = 0; row < rows; row++) {
            int py = outY + dyStart + row;
            if (py < 0 || py >= capturedHeight) {
                continue;
            }
            int rowOff = py * capturedWidth;
            int srcRowOff = row * OUT_WIDTH;
            for (int px = startX; px < endX; px++) {
                capturedPixels[rowOff + px] = rgb;
                if (px < OUT_WIDTH) {
                    int idx = srcRowOff + px;
                    pixelSource[idx] = src;
                    collisionPlayfield[idx] |= bits;
                    updatePlayfieldCollision(idx);
                }
            }
        }
    }

    /** Original writePixelPair kept for background fill (always SRC_BACKGROUND). */
    private void writePixelPair(int outX, int outY, int pixelWidth, int rgb) {
        writePixelPairWithSource(outX, outY, pixelWidth, rgb, SRC_BACKGROUND);
    }

    /**
     * Sprite-to-playfield priority check using BPLCON2.
     *
     * <p>Amiga-Hardware-Logik:
     *
     * <p>Single playfield: Denise resolves the single playfield through the PF2 priority half of
     * the sprite/playfield mask. Consequently PF2P (BPLCON2 bits 5-3) controls sprite priority here
     * too. This slightly surprising detail is also explicit in WinUAE's
     * plf_sprite_mask/shift_lookup path.
     *
     * <p>Werte bedeuten die Einordnung des Playfields in die feste Sprite-Paar-Kette: 000 PF SP01
     * SP23 SP45 SP67 001 SP01 PF SP23 SP45 SP67 010 SP01 SP23 PF SP45 SP67 011 SP01 SP23 SP45 PF
     * SP67 100 SP01 SP23 SP45 SP67 PF
     *
     * <p>Daraus folgt: spritePair < priorityValue => Sprite vor Playfield.
     *
     * <p>Dual playfield: PF1 nutzt Bits 2-0, PF2 nutzt Bits 5-3.
     */
    private boolean spriteCanCoverPixel(int spriteNo, int px, int py) {
        if (DEBUG_SPRITES_FRONT) {
            return true;
        }
        int srcRow = interlaceMode ? 0 : (py & 1);
        int srcIdx = srcRow * OUT_WIDTH + px;
        byte src =
                (srcIdx >= 0 && srcIdx < pixelSource.length) ? pixelSource[srcIdx] : SRC_BACKGROUND;

        return spriteHasPriorityOverPlayfield(spriteNo, src, lineDualPlayfield, lineBplcon2);
    }

    static boolean spriteHasPriorityOverPlayfield(
            int spriteNo, int pixelSource, boolean dualPlayfield, int bplcon2) {
        if (pixelSource == SRC_BACKGROUND) {
            return true;
        }

        int spritePair = spriteNo >>> 1; // 0..3
        if (!dualPlayfield) {
            int playfieldPriority = (bplcon2 >>> 3) & 0x07;
            return spritePair < playfieldPriority;
        }
        int playfieldPriority = pixelSource == SRC_PF1 ? bplcon2 & 0x07 : (bplcon2 >>> 3) & 0x07;
        return spritePair < playfieldPriority;
    }

    private void writeSpritePixel(int spriteNo, int px, int py, int rgb) {
        if (px < 0
                || px >= capturedWidth
                || px < spriteClipLeftX
                || px >= spriteClipRightX
                || py < 0
                || py >= capturedHeight) {
            return;
        }

        updateSpriteCollision(spriteNo, px, py);
        if (spriteCanCoverPixel(spriteNo, px, py)) {
            capturedPixels[py * capturedWidth + px] = rgb;
        }
    }

    private void updatePlayfieldCollision(int idx) {
        int pf = collisionPlayfield[idx] & 0x3F;
        int enabled1 = (clxcon >>> 6) & 0x15;
        int enabled2 = (clxcon >>> 6) & 0x2A;
        int compare1 = (clxcon & 0x15) & enabled1;
        int compare2 = (clxcon & 0x2A) & enabled2;
        if ((pf & enabled1) == compare1 && (pf & enabled2) == compare2) {
            clxdat |= 0x0001;
        }
    }

    private void updateSpriteCollision(int spriteNo, int px, int py) {
        int srcRow = interlaceMode ? 0 : (py & 1);
        int idx = srcRow * OUT_WIDTH + px;
        if (idx < 0 || idx >= collisionSprites.length) {
            return;
        }

        int spriteBit = 1 << (spriteNo & 7);
        int oldSprites = collisionSprites[idx] & SPRITE_MASK_ALL;
        int allSprites = oldSprites | spriteBit;
        collisionSprites[idx] = (short) allSprites;

        int comp01 = 0x01 | ((clxcon & 0x1000) != 0 ? 0x02 : 0);
        int comp23 = 0x04 | ((clxcon & 0x2000) != 0 ? 0x08 : 0);
        int comp45 = 0x10 | ((clxcon & 0x4000) != 0 ? 0x20 : 0);
        int comp67 = 0x40 | ((clxcon & 0x8000) != 0 ? 0x80 : 0);

        if ((allSprites & comp45) != 0 && (allSprites & comp67) != 0) clxdat |= 0x4000;
        if ((allSprites & comp23) != 0 && (allSprites & comp67) != 0) clxdat |= 0x2000;
        if ((allSprites & comp23) != 0 && (allSprites & comp45) != 0) clxdat |= 0x1000;
        if ((allSprites & comp01) != 0 && (allSprites & comp67) != 0) clxdat |= 0x0800;
        if ((allSprites & comp01) != 0 && (allSprites & comp45) != 0) clxdat |= 0x0400;
        if ((allSprites & comp01) != 0 && (allSprites & comp23) != 0) clxdat |= 0x0200;

        if ((spriteNo & 1) != 0 && (clxcon & (0x1000 << (spriteNo >>> 1))) == 0) {
            return;
        }

        int pf = collisionPlayfield[idx] & 0x3F;
        int enabled1 = (clxcon >>> 6) & 0x15;
        int enabled2 = (clxcon >>> 6) & 0x2A;
        int compare1 = (clxcon & 0x15) & enabled1;
        int compare2 = (clxcon & 0x2A) & enabled2;
        int pair = spriteNo >>> 1;
        boolean pf2Matches = (pf & enabled2) == compare2;
        if (pf2Matches) {
            clxdat |= 1 << (5 + pair);
        } else if (!lineDualPlayfield) {
            return;
        }
        if ((pf & enabled1) == compare1) {
            clxdat |= 1 << (1 + pair);
        }
    }

    private int spriteOutputY(int outY, int dy) {
        return outY + dy + SPRITE_Y_OFFSET;
    }

    void tickSpriteDma(Agnus agnus) {
        if (DEBUG_HIDE_SPRITES) {
            return;
        }
        boolean spriteDmaOn =
                DEBUG_FORCE_SPRITE_DMA
                        || (agnus.getDmacon() & (Agnus.DMA_MASTER | Agnus.DMA_SPRITE))
                                == (Agnus.DMA_MASTER | Agnus.DMA_SPRITE);

        // Sprite DMA is inhibited in the vertical blanking/reset area.
        if (currentLine < 0x18) {
            return;
        }

        int hpos = agnus.getHpos();
        int relative = hpos - SPRITE_DMA_FIRST_HPOS;
        if (relative < 0 || relative >= 32 || (relative & 1) != 0) {
            return;
        }
        int slot = relative >>> 1;
        int bit = 1 << slot;
        if ((spriteDmaSlotMask & bit) != 0) {
            return;
        }
        spriteDmaSlotMask |= bit;

        int sprite = slot >>> 1;
        if ((slot & 1) == 0) {
            if (spriteDmaOn) {
                beginSpriteDmaPair(sprite, currentLine);
            } else {
                expireDisabledSpriteDmaRequest(sprite, currentLine);
            }
        } else {
            finishSpriteDmaPair(sprite, currentLine);
        }
    }

    /**
     * Agnus' sprite request state advances even when SPREN/DMACON prevents the bus transfer. In
     * particular, the one control-pair request issued at the vertical-blank reset line is lost
     * after its two DMA slots; it must not remain pending until software enables sprite DMA much
     * later.
     */
    private void expireDisabledSpriteDmaRequest(int s, int amigaY) {
        int y = amigaY & 0x1FF;
        int start = spriteVStart[s] & 0x1FF;
        int stop = spriteVStop[s] & 0x1FF;
        byte kind = spriteDmaState[s];

        if (kind == SPR_DMA_WAIT) {
            if (y == start) {
                kind = SPR_DMA_DATA;
            }
            if (y == stop) { // STOP wins when both comparators match.
                kind = SPR_DMA_CONTROL;
            }
        } else if (kind == SPR_DMA_DATA && y == stop) {
            kind = SPR_DMA_CONTROL;
        }

        spriteDmaPairPending[s] = false;
        spriteDmaState[s] = kind == SPR_DMA_CONTROL ? SPR_DMA_WAIT : kind;
    }

    private void beginSpriteDmaPair(int s, int amigaY) {
        Gary mem = amiga.getGary();
        int ptr = spriteDmaPtr[s];

        byte kind = spriteDmaState[s];
        if (kind == SPR_DMA_WAIT) {
            int y = amigaY & 0x1FF;
            int start = spriteVStart[s] & 0x1FF;
            int stop = spriteVStop[s] & 0x1FF;
            if (y != start && y != stop) {
                return;
            }
            /*
             * Agnus evaluates START and STOP in that order in the same
             * sprite slot.  If VSTART == VSTOP, STOP wins and the pair is a
             * control fetch, not the first data row.  Treating it as DATA
             * lets a hidden mouse sprite consume arbitrary chip RAM for the
             * rest of the frame (Elvira during disk I/O: tall garbage bar).
             */
            if (y == stop) {
                kind = SPR_DMA_CONTROL;
                spriteDmaState[s] = SPR_DMA_CONTROL;
            } else {
                kind = SPR_DMA_DATA;
                spriteDmaState[s] = SPR_DMA_DATA;
            }
        } else if (kind == SPR_DMA_DATA && (amigaY & 0x1FF) == (spriteVStop[s] & 0x1FF)) {
            kind = SPR_DMA_CONTROL;
        }

        spriteDmaPendingKind[s] = kind;
        int groups = spriteWordGroups(regs[0x1FC]);
        for (int group = 0; group < groups; group++) {
            int word = mem.readChipDmaWord(ptr);
            spriteDmaFirstWords[s][group] = word;
            if (group == 0) {
                spriteDmaFirstWord[s] = word;
            }
            ptr = (ptr + 2) & 0x00FFFFFE;
        }
        spriteDmaPtr[s] = ptr;
        spriteDmaPairPending[s] = true;
    }

    private void finishSpriteDmaPair(int s, int amigaY) {
        if (!spriteDmaPairPending[s]) {
            return;
        }
        Gary mem = amiga.getGary();
        int groups = spriteWordGroups(regs[0x1FC]);
        int ptr = spriteDmaPtr[s];
        int[] secondWords = spriteDmaSecondWords[s];
        for (int group = 0; group < groups; group++) {
            secondWords[group] = mem.readChipDmaWord(ptr);
            ptr = (ptr + 2) & 0x00FFFFFE;
        }
        spriteDmaPtr[s] = ptr;
        spriteDmaPairPending[s] = false;

        if (spriteDmaPendingKind[s] == SPR_DMA_CONTROL) {
            applySpriteControlPair(s, spriteDmaFirstWord[s], secondWords[0], amigaY);
        } else {
            applySpriteDataPair(s, spriteDmaFirstWords[s], secondWords, groups, amigaY);
        }
    }

    static int spriteWordGroups(int fmode) {
        int mode = (fmode >>> 2) & 3;
        return mode == 3 ? 4 : (mode == 0 ? 1 : 2);
    }

    private boolean isSpriteLineActive(int s, int amigaY) {
        int start = spriteVStart[s] & 0x1FF;
        int stop = spriteVStop[s] & 0x1FF;
        int y = amigaY & 0x1FF;
        if (start < stop) {
            return y >= start && y < stop;
        }
        if (start > stop) {
            return y >= start || y < stop;
        }
        return false;
    }

    private void applySpriteControlPair(int s, int pos, int ctl, int amigaY) {
        spritePos[s] = pos & 0xFFFF;
        spriteCtl[s] = ctl & 0xFFFF;
        updateSpriteControlFromRegisters(s);
        spriteArmed[s] = false;
        spriteActive[s] = (pos | ctl) != 0;
        spriteDisplaying[s] = false;
        spriteDmaState[s] =
                (amigaY & 0x1FF) == (spriteVStart[s] & 0x1FF) ? SPR_DMA_DATA : SPR_DMA_WAIT;

        if (isSpriteFrameTraceActive()) {
            System.out.printf(
                    "[SPR/LIST] f=%d y=$%03x s=%d pos=$%04x ctl=$%04x v=%03x-%03x h=$%03x attached=%s%n",
                    frameCaptureCounter,
                    currentLine,
                    s,
                    pos,
                    ctl,
                    spriteVStart[s],
                    spriteVStop[s],
                    spriteHStart[s],
                    spriteAttached[s]);
        }
    }

    private void applySpriteDataPair(int s, int[] dataA, int[] dataB, int groups, int amigaY) {
        Arrays.fill(lineSprWideDataA[s], 0);
        Arrays.fill(lineSprWideDataB[s], 0);
        Arrays.fill(spriteWideDataA[s], 0);
        Arrays.fill(spriteWideDataB[s], 0);
        for (int group = 0; group < groups; group++) {
            lineSprWideDataA[s][group] = dataA[group] & 0xFFFF;
            lineSprWideDataB[s][group] = dataB[group] & 0xFFFF;
            spriteWideDataA[s][group] = lineSprWideDataA[s][group];
            spriteWideDataB[s][group] = lineSprWideDataB[s][group];
        }
        lineSprDataA[s] = lineSprWideDataA[s][0];
        lineSprDataB[s] = lineSprWideDataB[s][0];
        lineSprHStart[s] = spriteHStart[s];
        lineSprAttached[s] = spriteAttached[s];
        lineSprValid[s] = true;
        spriteDataA[s] = lineSprDataA[s];
        spriteDataB[s] = lineSprDataB[s];
        spriteArmed[s] = true;
        spriteActive[s] = true;
        spriteDisplaying[s] = true;
        spriteDmaState[s] = SPR_DMA_DATA;

        if (DEBUG_SPRITE_TRACE
                && amigaY >= 0xa0
                && amigaY <= 0xe0
                && (lineSprDataA[s] | lineSprDataB[s]) != 0) {
            System.out.printf(
                    "[SPR] y=$%03x s=%d x=$%03x data=$%04x/$%04x attach=%s%n",
                    amigaY,
                    s,
                    spriteHStart[s],
                    lineSprDataA[s],
                    lineSprDataB[s],
                    spriteAttached[s]);
        }
    }

    private void renderSpritesOnLine(int outY) {
        if (outY < 0 || outY + 1 >= capturedHeight) {
            return;
        }
        if (capturedPixels == null) {
            return;
        }

        for (int s = 0; s < 8; s++) {
            // A direct SPRxDATA write keeps the serializer armed until
            // SPRxCTL disarms it, but output is still gated by VSTART/VSTOP.
            if (spriteArmed[s] && !lineSprValid[s] && isSpriteLineActive(s, currentLine)) {
                lineSprDataA[s] = spriteDataA[s];
                lineSprDataB[s] = spriteDataB[s];
                int groups = spriteWordGroups(regs[0x1FC]);
                for (int group = 0; group < groups; group++) {
                    lineSprWideDataA[s][group] = spriteWideDataA[s][group];
                    lineSprWideDataB[s][group] = spriteWideDataB[s][group];
                }
                lineSprHStart[s] = spriteHStart[s];
                lineSprAttached[s] = spriteAttached[s];
                lineSprValid[s] = true;
            }
        }

        int dyStart = getLineDyStart();
        int dyEnd = getLineDyEnd();

        // Render sprites from lowest priority (7) to highest (0).
        // Higher-priority sprites overwrite lower-priority ones.
        for (int s = 7; s >= 0; s--) {
            int manualCount = manualSprCount[s];
            if (manualCount > 0) {
                if ((s & 1) != 0 && spriteAttached[s]) {
                    for (int i = 0; i < manualCount; i++) {
                        renderManualAttachedSpritePair(s - 1, s, i, outY);
                    }
                } else if (!((s & 1) == 0 && s + 1 < 8 && spriteAttached[s + 1])) {
                    for (int i = 0; i < manualCount; i++) {
                        renderManualSprite(s, i, outY);
                    }
                }
                continue;
            }
            if ((s & 1) == 0 && s + 1 < 8 && lineSprAttached[s + 1]) {
                continue;
            }
            if ((s & 1) != 0 && lineSprAttached[s]) {
                renderAttachedSpritePair(s - 1, outY);
                continue;
            }
            if (!lineSprValid[s]) {
                continue;
            }

            int groups = spriteWordGroups(regs[0x1FC]);
            boolean anyData = false;
            for (int group = 0; group < groups; group++) {
                anyData |= (lineSprWideDataA[s][group] | lineSprWideDataB[s][group]) != 0;
            }
            if (!anyData) {
                continue;
            }

            int hStart = lineSprHStart[s];

            int spriteLeftX = ((hStart - SCREEN_LEFT) * 2) + SPRITE_X_OFFSET;
            if (hStart < 71 || spriteLeftX >= spriteClipRightX) {
                continue;
            }

            int colorBase = spriteColorBase(s);
            int sprRes = currentSpriteResolution();
            int outputWidth = sprRes == 0 ? 2 : 1;

            for (int group = 0; group < groups; group++) {
                int dataA = lineSprWideDataA[s][group];
                int dataB = lineSprWideDataB[s][group];
                for (int bit = 15; bit >= 0; bit--) {
                    int c = ((dataA >>> bit) & 1) | (((dataB >>> bit) & 1) << 1);
                    if (c == 0) {
                        continue;
                    }

                    int sourcePixel = group * 16 + (15 - bit);
                    int x = spriteLeftX + ((sourcePixel * 2) >> sprRes);
                    int rgb = lookupSpritePaletteRgb(colorBase + c, x);

                    for (int dy = dyStart; dy < dyEnd; dy++) {
                        int py = spriteOutputY(outY, dy);
                        if (py < 0 || py >= capturedHeight) {
                            continue;
                        }
                        for (int dx = 0; dx < outputWidth; dx++) {
                            writeSpritePixel(s, x + dx, py, rgb);
                        }
                    }
                }
            }
        }
        Arrays.fill(manualSprCount, 0);
    }

    private int spriteColorBase(int spriteNo) {
        if (!amiga.getAmigaModel().hasAga()) {
            // OCS/ECS: sprite pairs have the fixed, dedicated colours
            // COLOR17..31.  BPLCON4 is AGA-only and must not bank them.
            return 16 + (spriteNo & 6) * 2;
        }
        int bplcon4 = regs[0x10C] & 0xFFFF;
        int bank = ((bplcon4 >>> ((spriteNo & 1) == 0 ? 4 : 0)) & 15) << 4;
        return bank + (spriteNo & 6) * 2;
    }

    private int attachedSpriteColorBase() {
        if (!amiga.getAmigaModel().hasAga()) {
            return 16;
        }
        return (regs[0x10C] & 15) << 4;
    }

    private int currentSpriteResolution() {
        return spriteResolution(regs[0x100], amiga.getAmigaModel().hasAga() ? regs[0x106] : 0);
    }

    private int lookupSpritePaletteRgb(int colorIndex, int x) {
        // COLOR16..31 are dedicated sprite colours on OCS/ECS.  BPLCON3's
        // AGA bank and LOCT selectors do not exist on those machines, so
        // consulting the 256-colour Lisa table here turns a perfectly normal
        // Workbench pointer into stale/black palette entries.
        if (!amiga.getAmigaModel().hasAga()) {
            return lookupPaletteRgbAtX(colorIndex, x);
        }
        int index = colorIndex & 255;
        for (int i = paletteEventCount - 1; i >= 0; i--) {
            if (paletteEventX[i] <= x && paletteEventIndex[i] == index) {
                return paletteEventAgaRgb[i];
            }
        }
        return lineAgaColorRgb[index];
    }

    static int spriteResolution(int bplcon0, int bplcon3) {
        int requested = (bplcon3 >>> 6) & 3;
        if (requested != 0) {
            return requested - 1;
        }
        return (bplcon0 & 0x0040) != 0 ? 1 : 0;
    }

    private void renderAttachedSpritePair(int evenSprite, int outY) {
        int oddSprite = evenSprite + 1;
        if (!lineSprValid[evenSprite] && !lineSprValid[oddSprite]) {
            return;
        }

        int groups = spriteWordGroups(regs[0x1FC]);
        boolean anyData = false;
        for (int group = 0; group < groups; group++) {
            anyData |=
                    (lineSprWideDataA[evenSprite][group]
                                    | lineSprWideDataB[evenSprite][group]
                                    | lineSprWideDataA[oddSprite][group]
                                    | lineSprWideDataB[oddSprite][group])
                            != 0;
        }
        if (!anyData) {
            return;
        }

        int hStart = lineSprHStart[evenSprite];
        int spriteLeftX = ((hStart - SCREEN_LEFT) * 2) + SPRITE_X_OFFSET;
        if (hStart < 71 || spriteLeftX >= spriteClipRightX) {
            return;
        }

        int dyStart = getLineDyStart();
        int dyEnd = getLineDyEnd();
        int sprRes = currentSpriteResolution();
        int outputWidth = sprRes == 0 ? 2 : 1;

        for (int group = 0; group < groups; group++) {
            int evenA = lineSprWideDataA[evenSprite][group];
            int evenB = lineSprWideDataB[evenSprite][group];
            int oddA = lineSprWideDataA[oddSprite][group];
            int oddB = lineSprWideDataB[oddSprite][group];
            for (int bit = 15; bit >= 0; bit--) {
                int even = ((evenA >>> bit) & 1) | (((evenB >>> bit) & 1) << 1);
                int odd = ((oddA >>> bit) & 1) | (((oddB >>> bit) & 1) << 1);
                int c = even | (odd << 2);
                if (c == 0) {
                    continue;
                }

                int sourcePixel = group * 16 + (15 - bit);
                int x = spriteLeftX + ((sourcePixel * 2) >> sprRes);
                int rgb = lookupSpritePaletteRgb(attachedSpriteColorBase() + c, x);
                for (int dy = dyStart; dy < dyEnd; dy++) {
                    int py = spriteOutputY(outY, dy);
                    if (py < 0 || py >= capturedHeight) {
                        continue;
                    }
                    for (int dx = 0; dx < outputWidth; dx++) {
                        writeSpritePixel(evenSprite, x + dx, py, rgb);
                    }
                }
            }
        }
    }

    private void renderManualSprite(int s, int item, int outY) {
        int dataA = manualSprDataA[s][item];
        int dataB = manualSprDataB[s][item];
        if ((dataA | dataB) == 0) {
            return;
        }

        int spriteLeftX = ((manualSprX[s][item] - SCREEN_LEFT) * 2) + SPRITE_X_OFFSET;
        if (manualSprX[s][item] < 71 || spriteLeftX >= spriteClipRightX) {
            return;
        }

        int colorBase = 16 + (s & 6) * 2;

        int dyStart = getLineDyStart();
        int dyEnd = getLineDyEnd();

        for (int bit = 15; bit >= 0; bit--) {
            int c = ((dataA >>> bit) & 1) | (((dataB >>> bit) & 1) << 1);
            if (c == 0) {
                continue;
            }
            int x = spriteLeftX + ((15 - bit) * 2);
            int rgb = lookupSpritePaletteRgb(colorBase + c, x);
            for (int dy = dyStart; dy < dyEnd; dy++) {
                int py = spriteOutputY(outY, dy);
                for (int dx = 0; dx < 2; dx++) {
                    writeSpritePixel(s, x + dx, py, rgb);
                }
            }
        }
    }

    private void renderManualAttachedSpritePair(int evenSprite, int oddSprite, int item, int outY) {
        if (evenSprite < 0) {
            return;
        }

        int evenItem =
                manualSprCount[evenSprite] > 0
                        ? Math.min(item, manualSprCount[evenSprite] - 1)
                        : -1;
        int evenA = evenItem >= 0 ? manualSprDataA[evenSprite][evenItem] : spriteDataA[evenSprite];
        int evenB = evenItem >= 0 ? manualSprDataB[evenSprite][evenItem] : spriteDataB[evenSprite];
        int evenX = evenItem >= 0 ? manualSprX[evenSprite][evenItem] : spriteHStart[evenSprite];

        int oddA = manualSprDataA[oddSprite][item];
        int oddB = manualSprDataB[oddSprite][item];
        if ((evenA | evenB | oddA | oddB) == 0) {
            return;
        }

        int spriteLeftX = ((evenX - SCREEN_LEFT) * 2) + SPRITE_X_OFFSET;
        if (evenX < 71 || spriteLeftX >= spriteClipRightX) {
            return;
        }

        int dyStart = getLineDyStart();
        int dyEnd = getLineDyEnd();

        for (int bit = 15; bit >= 0; bit--) {
            int even = ((evenA >>> bit) & 1) | (((evenB >>> bit) & 1) << 1);
            int odd = ((oddA >>> bit) & 1) | (((oddB >>> bit) & 1) << 1);
            int c = even | (odd << 2);
            if (c == 0) {
                continue;
            }
            int x = spriteLeftX + ((15 - bit) * 2);
            int rgb = lookupSpritePaletteRgb(attachedSpriteColorBase() + c, x);
            for (int dy = dyStart; dy < dyEnd; dy++) {
                int py = spriteOutputY(outY, dy);
                for (int dx = 0; dx < 2; dx++) {
                    writeSpritePixel(evenSprite, x + dx, py, rgb);
                }
            }
        }
    }

    private void fillBackgroundLine(int outY) {
        if (capturedPixels == null) {
            return;
        }
        int bg = lineColorRgb[0];

        int dyStart = getLineDyStart();
        int dyEnd = getLineDyEnd();

        for (int dy = dyStart; dy < dyEnd; dy++) {
            int py = outY + dy;
            if (py >= 0 && py < capturedHeight) {
                int off = py * capturedWidth;
                int from = 0;
                int current = bg;
                for (int i = 0; i < color0EventCount; i++) {
                    int x = color0EventX[i];
                    if (x > from) {
                        Arrays.fill(capturedPixels, off + from, off + x, current);
                    }
                    current = color0EventRgb[i];
                    from = x;
                }
                if (from < capturedWidth) {
                    Arrays.fill(capturedPixels, off + from, off + capturedWidth, current);
                }
            }
        }

        // Background fill: mark all pixels as SRC_BACKGROUND in pixelSource
        // (already cleared at the start of renderScanlineInternal)
    }

    private int amigaLineToOutputY(int amigaLine) {
        return (amigaLine - FIRST_VISIBLE_LINE) * 2;
    }

    private int calculateFetchWords(int ddfstrt, int ddfstop, boolean hires) {
        // The serializer must consume exactly the words fetched by Agnus.
        // Keeping a second formula here caused subtle drift whenever one
        // side learned about a terminal fetch-block quirk before the other.
        return Agnus.calculateFetchWords(ddfstrt, ddfstop, hires);
    }

    int readRegister(int reg) {
        if (reg == 0x00E) {
            int result = (clxdat | 0x8000) & 0xFFFF;
            if (DEBUG_CLX_TRACE) {
                System.out.printf(
                        "[CLX] read $%04x con=$%04x line=%d%n", result, clxcon, currentLine);
            }
            clxdat = 0;
            return result;
        }
        if (reg >= 0x140 && reg <= 0x17E) {
            int s = (reg - 0x140) >>> 3;
            int sub = (reg - 0x140) & 6;
            if (s < 8) {
                if (sub == 0) return spritePos[s];
                if (sub == 2) return spriteCtl[s];
                if (sub == 4) return spriteDataA[s];
                if (sub == 6) return spriteDataB[s];
            }
        }
        if (reg >= 0x180 && reg < 0x1C0) {
            return color[(reg - 0x180) >>> 1];
        }
        return regs[reg] & 0xFFFF;
    }

    boolean writeRegister(int reg, int value) {
        lineWriteCount++;
        captureEarlyLineWrite(reg, value);

        if (reg == 0x098) {
            clxcon = value & 0xFFFF;
            if (DEBUG_CLX_TRACE) {
                System.out.printf("[CLX] con <- $%04x line=%d%n", clxcon, currentLine);
            }
            regs[reg] = clxcon;
            return true;
        }

        if (reg == 0x106) {
            regs[reg] = value & 0xFFFF;
            agaPalette.setBplcon3(value);
            return true;
        }
        if (reg == 0x10C || reg == 0x1FC) {
            regs[reg] = value & 0xFFFF;
            return true;
        }

        if (reg == 0x08E || reg == 0x090) {
            regs[reg] = value;
            diwhighWritten = false;
            return true;
        }
        if (reg == 0x1E4) {
            regs[reg] = value & 0x3F3F;
            diwhighWritten = true;
            captureEarlyLineWrite(reg, regs[reg]);
            return true;
        }

        if (reg >= 0x120 && reg <= 0x13E) {
            regs[reg] = value;
            int s = (reg - 0x120) >>> 2;
            if (s < 8) {
                int ptrRegH = 0x120 + s * 4;
                int ptrRegL = ptrRegH + 2;
                spriteDmaPtr[s] =
                        (((regs[ptrRegH] & 0xFFFF) << 16) | (regs[ptrRegL] & 0xFFFF)) & 0x00FFFFFE;
            }
            return true;
        }

        if (reg >= 0x140 && reg <= 0x17E) {
            int s = (reg - 0x140) >>> 3;
            int sub = (reg - 0x140) & 6;
            if (s < 8) {
                switch (sub) {
                    case 0:
                        spritePos[s] = value;
                        updateSpriteControlFromRegisters(s);
                        if (spriteArmed[s]) {
                            addManualSpriteSnapshot(s);
                        }
                        break;
                    case 2:
                        spriteCtl[s] = value;
                        updateSpriteControlFromRegisters(s);
                        spriteArmed[s] = false;
                        break;
                    case 4:
                        spriteDataA[s] = value;
                        Arrays.fill(spriteWideDataA[s], value & 0xFFFF);
                        spriteArmed[s] = true;
                        break;
                    case 6:
                        spriteDataB[s] = value;
                        Arrays.fill(spriteWideDataB[s], value & 0xFFFF);
                        if (spriteArmed[s]) addManualSpriteSnapshot(s);
                        break;
                    default:
                        break;
                }
            }
            return true;
        }

        if (reg >= 0x180 && reg < 0x1C0) {
            int index = (reg - 0x180) >>> 1;
            if (!amiga.getAmigaModel().hasAga()) {
                color[index] = value & 0x0FFF;
                colorRgb[index] = rgb12(value);
                colorRgb[index + 32] = halfBright(colorRgb[index]);
                // The unified renderer keeps a 256-entry working palette
                // even for an OCS/ECS frame.  Mirror the real COLORxx value
                // into bank zero so ordinary bitplanes do not sample the
                // reset (black) Lisa palette.
                agaColorRgb[index] = colorRgb[index];
                captureEarlyColorWrite(index);
                if (index == 0) {
                    addColor0Event(colorRgb[0]);
                }
                addPaletteEvent(index, colorRgb[index], colorRgb[index]);
                return true;
            }
            // AGA: the same COLORxx write also lands in the 256x24-bit table,
            // addressed by BPLCON3 bank and nibble phase.  With bank 0 / LOCT
            // clear (the only state OCS software reaches) this reproduces the
            // OCS colour, so it never disturbs the 64-entry path above.
            agaPalette.setBplcon3(regs[0x106] & 0xFFFF);
            agaPalette.writeColor(index, value);
            int effIndex = (agaPalette.getBank() << 5) | index;
            agaColorRgb[effIndex] = agaPalette.rgb(effIndex);
            // Legacy renderer mirrors must reflect the effective bank-zero
            // colour, not the raw nibble write or another bank's COLOR00.
            if (effIndex < 32) {
                color[index] = value & 0x0FFF;
                colorRgb[index] = agaColorRgb[effIndex];
                colorRgb[index + 32] = halfBright(colorRgb[index]);
            }
            if (effIndex > agaProbeMaxEffectiveColor) {
                agaProbeMaxEffectiveColor = effIndex;
            }
            captureEarlyColorWrite(index);
            if (effIndex == 0) {
                addColor0Event(colorRgb[0]);
                addPaletteEvent(effIndex, colorRgb[index], agaColorRgb[effIndex]);
            } else {
                addPaletteEvent(effIndex, colorRgb[index], agaColorRgb[effIndex]);
            }
            return true;
        }

        return false;
    }

    private void captureEarlyLineWrite(int reg, int value) {
        if (reg < 0 || reg >= lineRegs.length) {
            return;
        }
        if (isBitplaneTraceActive(currentLine)
                && (reg == 0x100
                        || reg == 0x102
                        || reg == 0x092
                        || reg == 0x094
                        || reg == 0x108
                        || reg == 0x10A)) {
            System.out.printf(
                    "[BPL-W] line=%03d hpos=$%02x reg=$%03x value=$%04x%n",
                    currentLine,
                    currentAgnus == null ? 0 : currentAgnus.getHpos(),
                    reg,
                    value & 0xFFFF);
        }
        if (currentAgnus != null) {
            int hpos = currentAgnus.getHpos();
            if (hpos >= 0xE0) {
                return;
            }
            /*
             * BPLCON0 changes the bitplane serializer layout.  Once the
             * current line's fetch window is closed, a Copper write is the
             * setup for the next line, not a retroactive change to the data
             * that Agnus has already fetched.  Elysium writes BPLCON0 at
             * $DF after DDFSTOP=$D0; applying it to this line dropped the
             * final scroller row and left an extra blank boundary row.
             */
            if (reg == 0x100) {
                int ddfstop = regs[0x094] & 0x00FC;
                if (ddfstop == 0) {
                    ddfstop = (regs[0x100] & 0x8000) != 0 ? 0xD4 : 0xD0;
                }
                if (hpos > ddfstop) {
                    return;
                }
            }
            if (reg == 0x092 || reg == 0x094) {
                int currentDdfStop = lineRegs[0x094] & 0x00FC;
                if (currentDdfStop == 0) {
                    currentDdfStop = (lineRegs[0x100] & 0x8000) != 0 ? 0xD4 : 0xD0;
                }
                if (hpos > currentDdfStop) {
                    return;
                }
            }
        }
        if (reg == 0x102) {
            addBplcon1Event(value);
            return;
        }
        if (reg == 0x100) {
            addBplcon0Event(value);
            return;
        }
        if (isLineLayoutLatchedRegister(reg)) {
            if (lineRegLatched[reg]) {
                return;
            }
            lineRegLatched[reg] = true;
        }
        lineRegs[reg] = value & 0xFFFF;
    }

    private void addBplcon1Event(int value) {
        if (currentAgnus == null || bplcon1EventCount >= MAX_BPLCON1_EVENTS_PER_LINE) {
            return;
        }
        int x = bplcon1HposToOutputX(currentAgnus.getHpos());
        int pos = bplcon1EventCount++;
        while (pos > 0 && bplcon1EventX[pos - 1] > x) {
            bplcon1EventX[pos] = bplcon1EventX[pos - 1];
            bplcon1EventValue[pos] = bplcon1EventValue[pos - 1];
            pos--;
        }
        bplcon1EventX[pos] = x;
        bplcon1EventValue[pos] = value & 0xFFFF;
    }

    private void addBplcon0Event(int value) {
        if (currentAgnus == null || bplcon0EventCount >= MAX_BPLCON0_EVENTS_PER_LINE) {
            return;
        }
        // BPLCON0 passes through Denise's mode pipeline.  The compact Copper
        // has already consumed the MOVE word when this callback is made.
        int x = bplcon0WriteOutputX(currentAgnus.getHpos(), currentAgnus.isCopperRegisterWrite());
        int pos = bplcon0EventCount++;
        while (pos > 0 && bplcon0EventX[pos - 1] > x) {
            bplcon0EventX[pos] = bplcon0EventX[pos - 1];
            bplcon0EventValue[pos] = bplcon0EventValue[pos - 1];
            pos--;
        }
        bplcon0EventX[pos] = x;
        bplcon0EventValue[pos] = value & 0xFFFF;
    }

    private void captureEarlyColorWrite(int index) {
        // Farbänderungen innerhalb der Zeile dürfen NICHT mehr global in die
        // gerenderte Zeilenpalette zurückgeschrieben werden, sonst sieht die
        // ganze Zeile nur den letzten Copper-Farbwert. Die Änderungen werden
        // stattdessen positionsgenau über Palette-Events verarbeitet.
    }

    private void addManualSpriteSnapshot(int s) {
        int count = manualSprCount[s];
        if (count >= MAX_MANUAL_SPRITES_PER_LINE) {
            count = MAX_MANUAL_SPRITES_PER_LINE - 1;
        } else {
            manualSprCount[s] = count + 1;
        }
        manualSprX[s][count] = spriteHStart[s];
        manualSprDataA[s][count] = spriteDataA[s];
        manualSprDataB[s][count] = spriteDataB[s];
        manualSprAttached[s][count] = spriteAttached[s];
    }

    private void addColor0Event(int rgb) {
        if (currentAgnus == null || color0EventCount >= MAX_COLOR0_EVENTS_PER_LINE) {
            return;
        }

        int x = colorWriteOutputX();
        if (x < 0) {
            x = 0;
        } else if (x > capturedWidth) {
            x = capturedWidth;
        }

        int idx = color0EventCount++;
        while (idx > 0 && color0EventX[idx - 1] > x) {
            color0EventX[idx] = color0EventX[idx - 1];
            color0EventRgb[idx] = color0EventRgb[idx - 1];
            idx--;
        }
        color0EventX[idx] = x;
        color0EventRgb[idx] = rgb;
    }

    private void addPaletteEvent(int index, int rgb, int agaRgb) {
        if (currentAgnus == null || paletteEventCount >= MAX_PALETTE_EVENTS_PER_LINE || index < 0) {
            return;
        }

        int x = colorWriteOutputX();
        if (x < 0) {
            x = 0;
        } else if (x > capturedWidth) {
            x = capturedWidth;
        }

        int pos = paletteEventCount++;
        while (pos > 0 && paletteEventX[pos - 1] > x) {
            paletteEventX[pos] = paletteEventX[pos - 1];
            paletteEventIndex[pos] = paletteEventIndex[pos - 1];
            paletteEventRgb[pos] = paletteEventRgb[pos - 1];
            pos--;
        }
        paletteEventX[pos] = x;
        paletteEventIndex[pos] = index & 0xFF;
        paletteEventRgb[pos] = rgb;
        paletteEventAgaRgb[pos] = agaRgb;
    }

    /**
     * Agnus' horizontal beam counter advances once per colour clock (0..227), while DIW and sprite
     * horizontal positions use half-colour-clock units. A colour-register write reaches the visible
     * serializer one colour clock later. Convert to the doubled output-pixel coordinate used by
     * this renderer and include that OCS colour-output pipeline delay.
     */
    static int beamHposToOutputX(int hpos) {
        return ((((hpos & 0xFF) << 1) - SCREEN_LEFT) << 1) + COLOR_WRITE_X_OFFSET;
    }

    private int colorWriteOutputX() {
        return colorWriteOutputX(currentAgnus.getHpos(), currentAgnus.isCopperRegisterWrite());
    }

    static int colorWriteOutputX(int hpos, boolean copperWrite) {
        /*
         * The compact Copper executes its second MOVE word before the
         * complete OCS RGA-to-Denise colour pipeline has elapsed.  Delay
         * only the visible colour event; moving all Copper writes would
         * also shift bitplane pointers and BPLCON raster effects.
         */
        return beamHposToOutputX(hpos + (copperWrite ? COPPER_COLOR_PIPELINE_CCK : 0));
    }

    static int bplcon0WriteOutputX(int hpos, boolean copperWrite) {
        return beamHposToOutputX(hpos + (copperWrite ? COPPER_BPLCON0_PIPELINE_CCK : 0));
    }

    /** BPLCON1 reaches the serializer half a low-resolution pixel earlier. */
    static int bplcon1HposToOutputX(int hpos) {
        return ((((hpos & 0xFF) << 1) - SCREEN_LEFT) << 1) + BPLCON1_WRITE_X_OFFSET;
    }

    private void applyPaletteEvent(int[] palette, int[] agaColors, int eventIndex) {
        int index = paletteEventIndex[eventIndex] & 0xFF;
        int rgb = paletteEventRgb[eventIndex];
        if (index < 64) {
            palette[index] = rgb;
            if (index < 32) {
                palette[index + 32] = halfBright(rgb);
            }
        }
        agaColors[index] = paletteEventAgaRgb[eventIndex];
    }

    private int advancePaletteEvents(int[] palette, int[] agaColors, int eventIndex, int x) {
        while (eventIndex < paletteEventCount && paletteEventX[eventIndex] <= x) {
            applyPaletteEvent(palette, agaColors, eventIndex++);
        }
        return eventIndex;
    }

    private int lookupPaletteRgbAtX(int colorIndex, int x) {
        int index = colorIndex & 63;
        for (int i = paletteEventCount - 1; i >= 0; i--) {
            if (paletteEventX[i] > x) {
                continue;
            }
            int eventIndex = paletteEventIndex[i] & 63;
            if (eventIndex == index) {
                return paletteEventRgb[i];
            }
            if (index >= 32 && eventIndex == (index - 32)) {
                return halfBright(paletteEventRgb[i]);
            }
        }
        return lineColorRgb[index];
    }

    private void updateSpriteControlFromRegisters(int s) {
        int pos = spritePos[s] & 0xFFFF;
        int ctl = spriteCtl[s] & 0xFFFF;

        spriteVStart[s] = ((pos >>> 8) & 0xFF) | ((ctl & 0x04) != 0 ? 0x100 : 0);
        spriteVStop[s] = ((ctl >>> 8) & 0xFF) | ((ctl & 0x02) != 0 ? 0x100 : 0);
        spriteHStart[s] = ((pos & 0xFF) << 1) | (ctl & 0x01);

        // FIX 3.1: Attached-Bit ist NUR am odd-Sprite (1,3,5,7) definiert
        // (vgl. Amiga Hardware Reference Manual, sprite attachment, und WinUAE
        // custom.c: SPRxCTL Bit 7 wird nur für odd-Sprites ausgewertet). Der
        // DMA-Pfad in readSpritePosCtl() hat diese Logik bereits korrekt,
        // hier war sie inkonsistent: bei geraden Sprites wurde fälschlich
        // das eigene CTL-Bit 7 als "attached" interpretiert, was bei
        // Kickstart-Boot das V-Logo zerlegt (Sprite 0 sollte nicht
        // attached sein, war es aber wenn CTL-Bit 7 zufällig 1 war).
        if ((s & 1) != 0) {
            boolean attached = (ctl & 0x0080) != 0;
            spriteAttached[s] = attached; // odd selber
            spriteAttached[s - 1] = attached; // gerader Partner
        }
        // Für gerade Sprites (s & 1) == 0 lassen wir spriteAttached[s]
        // unverändert – er wird ausschließlich vom odd-Partner gesetzt.
    }

    void renderFrame(int[] pixels, int width, int height, Agnus agnus) {
        if (pixels == null || width <= 0 || height <= 0) {
            return;
        }

        if (capturedPixels != null && capturedWidth == width && capturedHeight == height) {
            System.arraycopy(
                    capturedPixels, 0, pixels, 0, Math.min(pixels.length, capturedPixels.length));
            reportAgaProbeOnce(pixels);
        } else {
            Arrays.fill(pixels, colorRgb[0]);
        }
    }

    private void reportAgaProbeOnce(int[] pixels) {
        agaProbeFrameCount++;
        boolean reportNow = agaProbeRenderEngaged || agaProbeMaxEffectiveColor >= 64;
        // Also force a single report after ~2 seconds of frames even if nothing
        // AGA-like was seen, so we always get a readout.
        if (agaProbeFrameCount >= 120) {
            reportNow = true;
        }
        if (agaProbeReported || !reportNow) {
            return;
        }
        agaProbeReported = true;
        // Sample the just-copied frame for any pixel differing from the
        // background colour (i.e. actual visible content).
        int bg = colorRgb[0];
        int n = pixels.length;
        int step = Math.max(1, n / 4096);
        int differing = 0, checked = 0;
        for (int i = 0; i < n; i += step) {
            checked++;
            if (pixels[i] != bg) {
                differing++;
            }
        }
        System.err.println(
                "[AGA-PROBE] renderEngaged="
                        + agaProbeRenderEngaged
                        + " maxEffectiveColor="
                        + agaProbeMaxEffectiveColor
                        + " maxPlanes="
                        + capturedMaxPlanes
                        + " bg=$"
                        + Integer.toHexString(bg)
                        + " nonBgSamples="
                        + differing
                        + "/"
                        + checked
                        + " framePixels="
                        + n);
    }

    private int applyHam(int previousRgb, int idx, int[] palette) {
        int op = (idx >>> 4) & 3;
        int data = (idx & 0x0F) * 17;

        if (op == 0) {
            return palette[idx & 15];
        }

        int r = (previousRgb >>> 16) & 0xFF;
        int g = (previousRgb >>> 8) & 0xFF;
        int b = previousRgb & 0xFF;

        switch (op) {
            case 1:
                b = data;
                break;
            case 2:
                r = data;
                break;
            default:
                g = data;
                break;
        }

        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** AGA HAM8: bits 1..0 select the operation, bits 7..2 carry six colour bits. */
    private int applyHam8(int previousRgb, int pixel, int[] agaColors) {
        int value = (pixel ^ ((regs[0x10C] >>> 8) & 0xFF)) & 0xFF;
        switch (value & 3) {
            case 0:
                return agaColors[value >>> 2];
            case 1:
                return (previousRgb & 0xFFFFFF03) | (value & 0xFC);
            case 2:
                return (previousRgb & 0xFF03FFFF) | ((value & 0xFC) << 16);
            default:
                return (previousRgb & 0xFFFF03FF) | ((value & 0xFC) << 8);
        }
    }

    private static int rgb12(int amigaColor) {
        int r = ((amigaColor >>> 8) & 0xF) * 17;
        int g = ((amigaColor >>> 4) & 0xF) * 17;
        int b = (amigaColor & 0xF) * 17;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int halfBright(int rgb) {
        int r = ((rgb >>> 16) & 0xFF) >>> 1;
        int g = ((rgb >>> 8) & 0xFF) >>> 1;
        int b = (rgb & 0xFF) >>> 1;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    public void setFlickerFixer(boolean fix) {
        this.flickerFixer = fix;
    }

    public void setScanlines(boolean enabled) {
        this.scanlines = enabled;
    }

    public boolean isScanlines() {
        return this.scanlines;
    }

    String debugState() {
        return String.format(
                "activeLines=%d maxPlanes=%d col0=$%03x rgb0=$%08x flickerFixer=%s interlace=%s field=%d scanlines=%s effectiveScanlines=%s",
                capturedActiveLines,
                capturedMaxPlanes,
                color[0],
                colorRgb[0],
                flickerFixer,
                interlaceMode,
                currentFieldOffset,
                scanlines,
                effectiveScanlines);
    }
}
