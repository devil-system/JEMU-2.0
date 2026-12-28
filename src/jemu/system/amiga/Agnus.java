/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Agnus hardware component for Amiga.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.util.Arrays;

final class Agnus {

    static final int DMA_AUDIO0 = 0x0001;
    static final int DMA_AUDIO1 = 0x0002;
    static final int DMA_AUDIO2 = 0x0004;
    static final int DMA_AUDIO3 = 0x0008;
    static final int DMA_DISK = 0x0010;
    static final int DMA_SPRITE = 0x0020;
    static final int DMA_BLITTER = 0x0040;
    static final int DMA_COPPER = 0x0080;
    static final int DMA_BITPLANE = 0x0100;
    static final int DMA_MASTER = 0x0200;
    static final int DMA_BLITTER_PRIORITY = 0x0400;

    static final int INT_TBE = 0x0001;
    static final int INT_DSKBLK = 0x0002;
    static final int INT_SOFT = 0x0004;
    static final int INT_PORTS = 0x0008;
    static final int INT_COPER = 0x0010;
    static final int INT_VERTB = 0x0020;
    static final int INT_BLIT = 0x0040;
    static final int INT_AUD0 = 0x0080;
    static final int INT_AUD1 = 0x0100;
    static final int INT_AUD2 = 0x0200;
    static final int INT_AUD3 = 0x0400;
    static final int INT_RBF = 0x0800;
    static final int INT_DSKSYN = 0x1000;
    static final int INT_EXTER = 0x2000;

    /*
     * Address pins available to Agnus depend on the installed/configured
     * Chip RAM.  Keeping a fixed 2 MiB mask made a 512 KiB A500 fetch from
     * nonexistent memory instead of wrapping through its physical address
     * lines (visible in the Blue Angel 69 cracktro).
     */
    private int DMA_ADDR_MASK = 0x001FFFFE;
    private static final int COPPER_STEPS_PER_CCK = 1;
    private static final int[] COPPER_CYCLE_TABLE = {
        4, 4, 4, 4, 4, 5, 6, 4, 4, 4, 4, 8, 16, 4, 4, 4
    };
    private static final int DEBUG_FIXED_COPPER_MOVE_CCK =
            Integer.getInteger("jemu.amiga500.fixedCopperMoveCck", 0);
    private static final int COPPER_VBLANK_START_CCK = 40;
    private static final int VERTB_INTERRUPT_LINE = 0;
    private static final boolean ECS_AGNUS = false;
    private static final boolean DEBUG_INTREQ_TRACE =
            Boolean.getBoolean("jemu.amiga500.intreqTrace");
    // SuperHires needs 80 visible words PLUS fetch/scroll overscan. DMA
    // must not be truncated to the visible 1280 pixels before applying modulo.
    private static final int MAX_BITPLANE_FETCH_WORDS = 128;
    private static final int[][] EMPTY_BITPLANE_DATA = new int[0][0];

    /*
     * Number of active bitplanes for a BPLCON0 value.
     *
     * OCS/ECS software selects 0..6 planes in bits 14-12 (BPU0-2); value 7 is
     * not a real OCS plane count.  AGA adds a 4th code bit, BPU3, at BPLCON0
     * bit 4: an 8-plane screen sets bit 4 with bits 14-12 clear.  OCS/ECS code
     * never sets BPLCON0 bit 4, so gating the 8-plane case on it keeps all
     * existing <=6-plane rendering (and the ECS 7-value special cases)
     * byte-for-byte unchanged.
     */
    static int planeCountFromBplcon0(int bplcon0) {
        if ((bplcon0 & 0x0010) != 0) {
            return 8; // AGA: BPU3 set -> 8 bitplanes
        }
        return Math.min(6, (bplcon0 >>> 12) & 7);
    }

    // Schmale, standardmÃ¤ÃŸig abgeschaltete Diagnose fÃ¼r Raster-Effekte.
    // Sie wird vom ElysiumStateProbe mit -Djemu.amiga500.bitplaneTrace=true
    // aktiviert und darf die Emulation selbst nicht beeinflussen.
    private static final boolean DEBUG_BITPLANE_TRACE =
            Boolean.getBoolean("jemu.amiga500.bitplaneTrace");
    private static final int DEBUG_BITPLANE_TRACE_START =
            Integer.getInteger("jemu.amiga500.bitplaneTraceStart", 0);
    private static final int DEBUG_BITPLANE_TRACE_END =
            Integer.getInteger("jemu.amiga500.bitplaneTraceEnd", 0x1FF);
    private static final boolean DEBUG_BLITTER_TRACE =
            Boolean.getBoolean("jemu.amiga500.blitterTrace");
    // Optional, range-limited write watch used to diagnose corruption of a
    // known chip-RAM region without flooding output with unrelated blits.
    private static final int DEBUG_BLITTER_WATCH_START =
            Integer.getInteger("jemu.amiga500.blitterWatchStart", -1);
    private static final int DEBUG_BLITTER_WATCH_END =
            Integer.getInteger("jemu.amiga500.blitterWatchEnd", -1);
    private static final int DEBUG_BLITTER_SUPPRESS_SOURCE =
            Integer.getInteger("jemu.amiga500.blitterSuppressSource", -1);
    private static final int DEBUG_BLITTER_SUPPRESS_DESTINATION =
            Integer.getInteger("jemu.amiga500.blitterSuppressDestination", -1);
    private static final int DEBUG_BLITTER_TRACE_START =
            Integer.getInteger("jemu.amiga500.blitterTraceStart", 0);
    private static final int DEBUG_BLITTER_TRACE_END =
            Integer.getInteger("jemu.amiga500.blitterTraceEnd", 0x1FF);
    private static final boolean DEBUG_BLITTER_REGISTER_BOUNDARY =
            Boolean.getBoolean("jemu.amiga500.blitterRegisterBoundaryTrace");
    private static final boolean PROGRESSIVE_BLOCK_BLITTER =
            !"false"
                    .equalsIgnoreCase(
                            System.getProperty("jemu.amiga500.progressiveBlockBlitter", "true"));
    private static final int[] BLITTER_CYCLE_LENGTH = {
        2, 2, 2, 3,
        3, 3, 3, 4,
        2, 2, 2, 3,
        3, 3, 3, 4
    };

    private final AmigaMachine amiga;
    private final int[] regs;
    private final int[] bplPtr = new int[8];
    private final int[][] lineBplDataBuffer = new int[8][MAX_BITPLANE_FETCH_WORDS];
    private int[][] lineBplData = EMPTY_BITPLANE_DATA;
    private int lineBplPlanes;
    private int lineBplFetchWords;
    private int lineBplDmaFetchWords;
    private boolean lineBplFetched;
    private final int[] lineBplFetchPtr = new int[8];
    private final boolean[] lineBplPtrOverridden = new boolean[8];
    private final int[] lineBplPtrOverrideHpos = new int[8];
    private boolean lineBplFetchLatched;
    private int lineBplLatchedPlanes;
    private int lineBplLatchedFetchWords;
    private int lineBplLatchedBpl1mod;
    private int lineBplLatchedBpl2mod;
    private boolean lineBpl1ModuloLatched;
    private boolean lineBpl2ModuloLatched;
    private int lineBpl1FinalFetchHpos;
    private int lineBpl2FinalFetchHpos;
    private int lineBplFirstFetchHpos;
    /*
     * BPLCON0 reaches Agnus a few CCKs after the CPU/Copper write.  This is
     * observable when software enables the planes after DDFSTRT: the first
     * DMA block is only partial and the pointers must not be advanced as if
     * a complete line had been fetched.  WinFellow's line-at-once shortcut
     * misses this case (Blue Angel 69's Bencor intro).
     */
    private int lineBplEnableHpos;
    private int agnusBplcon0;

    private int dmacon;
    private int intena;
    private int intreq;
    private boolean dskSynFromPaula;

    private int vpos;
    private int hpos;
    private int hposDivider;

    // Copper
    private int cop1lc;
    private int cop2lc;
    private int copperPc;
    private int copperFirstWord;
    private boolean copperFirstWordPending;
    private boolean copperWaiting;
    private int copperWaitVp;
    private int copperWaitHp;
    private int copperWaitMaskVp;
    private int copperWaitMaskHp;
    private int copcon;
    private int copperDelayCck;

    private boolean copperEndOfList;
    private boolean copperWaitingForBlitter;
    private boolean copperRegisterWrite;

    // Blitter
    private int bltcon0;
    private int bltcon1;
    private int bltafwm = 0xFFFF;
    private int bltalwm = 0xFFFF;
    private int bltapt, bltbpt, bltcpt, bltdpt;
    private int bltamod, bltbmod, bltcmod, bltdmod;
    private int bltadat, bltbdat, bltcdat, bltddat;
    private int bltaold, bltbold, bltbhold;
    private int bltbdatOriginal;
    private boolean blitterBusy;
    private int blitterDoneCountdown;
    private boolean blitterPending;
    private int pendingBltsize;
    private boolean blitterZero = true;
    private boolean blitterDeferredFinish;
    private boolean blitterWorkPending;
    /*
     * Block-mode DMA progress.  A whole-blit commit at BLTSIZE time made
     * writes visible too early; committing it only when BBUSY expired made
     * them visible too late.  Some real software deliberately consumes a
     * table while the Blitter is copying it, so retain a compact word-level
     * pipeline and expose D writes throughout the busy interval.
     */
    private boolean blockBlitterActive;
    private int blockWidth, blockHeight, blockX, blockY;
    private int blockCyclesPerWord, blockWordCountdown;
    private boolean blockDesc, blockUseA, blockUseB, blockUseC, blockUseD;
    private boolean blockFill, blockInclusiveFill, blockFillCarry, blockFillCarryIn;
    private boolean blockDoff;
    private int blockMinterm, blockAShift, blockBShift;
    private int blockApt, blockBpt, blockCpt, blockDpt;
    private int blockAMod, blockBMod, blockCMod, blockDMod;
    private int blockFwm, blockLwm, blockAData, blockBData, blockCData;
    private int blockPrevA, blockPrevB, blockBHold;
    private int blockLastARead, blockLastBRead, blockLastCRead;
    private boolean blockPendingDWrite;
    private int blockPendingDAddress, blockPendingDData;
    private int blitterTraceStartVpos;
    private int blitterTraceStartHpos;
    // Captured only for the optional narrow Blitter destination watch.
    private int debugBlitSourceStart;
    private int debugBlitDestinationStart;

    private boolean longFrame;
    private boolean diwhighWritten;
    private int diwStartY;
    private int diwStopY;
    private boolean vdiwVisible;

    private boolean vertbAckedThisFrame;

    private AmigaMouse mouse;
    private AmigaJoystick joystick;

    private long bplcon0Writes;
    private int maxWrittenPlanes;
    private long dmaconWrites;
    private int maxDmacon;

    Agnus(AmigaMachine amiga, int[] regs) {
        this.amiga = amiga;
        this.regs = regs;
    }

    void afterStateRestore() {
        DMA_ADDR_MASK = amiga.getGary().getChipDmaAddressMask();
        // A state may be captured in the middle of a DMA slot.  Copper and
        // bitplane-fetch pipeline fields are serialised, so clearing them here
        // would resume from a hardware state which never existed.
        updateVerticalDiw();
        amiga.updateInterrupts();
    }

    void reset() {
        DMA_ADDR_MASK = amiga.getGary().getChipDmaAddressMask();
        Arrays.fill(bplPtr, 0);
        lineBplData = EMPTY_BITPLANE_DATA;
        lineBplPlanes = 0;
        lineBplFetchWords = 0;
        lineBplDmaFetchWords = 0;
        lineBplFetched = false;
        resetLineBitplaneFetch();
        dmacon = intena = intreq = vpos = hpos = hposDivider = 0;
        dskSynFromPaula = false;
        cop1lc = cop2lc = copperPc = 0;
        copperFirstWord = 0;
        copperFirstWordPending = false;
        copperWaiting = false;
        copperWaitVp = 0;
        copperWaitHp = 0;
        copperWaitMaskVp = 0xFF;
        copperWaitMaskHp = 0xFE;
        copcon = 0;
        copperDelayCck = 0;
        copperEndOfList = false;
        copperWaitingForBlitter = false;
        bltcon0 = bltcon1 = 0;
        bltafwm = bltalwm = 0xFFFF;
        bltapt = bltbpt = bltcpt = bltdpt = 0;
        bltamod = bltbmod = bltcmod = bltdmod = 0;
        bltadat = bltbdat = bltcdat = bltddat = 0;
        bltaold = bltbold = bltbhold = 0;
        bltbdatOriginal = 0;
        blitterBusy = false;
        blitterDoneCountdown = 0;
        blitterPending = false;
        pendingBltsize = 0;
        blitterZero = true;
        blitterDeferredFinish = false;
        blitterWorkPending = false;
        blockBlitterActive = false;
        blockPendingDWrite = false;
        blockWidth = blockHeight = blockX = blockY = 0;
        blockCyclesPerWord = blockWordCountdown = 0;
        longFrame = false;
        diwhighWritten = false;
        diwStartY = 0;
        diwStopY = 0x100;
        vdiwVisible = false;
        bplcon0Writes = 0;
        maxWrittenPlanes = 0;
        dmaconWrites = 0;
        maxDmacon = 0;
    }

    void setMouse(AmigaMouse m) {
        this.mouse = m;
    }

    void setJoystick(AmigaJoystick j) {
        this.joystick = j;
    }

    int getDmacon() {
        return dmacon & 0x3FFF;
    }

    boolean isBlitterBusy() {
        return blitterBusy;
    }

    /**
     * BLTPRI (the traditional "blitter nasty" mode) can withhold Chip-RAM bus slots from the 68000
     * while a blit is active. The CPU front-end uses this for instruction fetches from Chip RAM;
     * without it loaders can inspect an in-place blit before its first pass has completed.
     */
    boolean isBlitterNastyActive() {
        int required = DMA_MASTER | DMA_BLITTER | DMA_BLITTER_PRIORITY;
        return blitterBusy && (dmacon & required) == required;
    }

    int getBplPtr(int plane) {
        return (plane >= 0 && plane < bplPtr.length) ? bplPtr[plane] : 0;
    }

    /**
     * Liefert die Bitplane-Worte für die aktuelle Zeile.
     *
     * <p>WICHTIG (Fix für SOTB & andere Programme, die pro Zeilenblock per Copper die
     * Bitplane-Pointer NEU setzen): Der eigentliche Memory-Fetch wird HIER lazy ausgeführt – also
     * erst dann, wenn der Renderer für diese Zeile die Daten anfordert. Dadurch sehen wir die
     * Bitplane-Pointer in dem Zustand, den der Copper am Ende seiner Pointer-Updates auf dieser
     * Zeile zurückgelassen hat, und nicht den (älteren) Stand am Zeilenbeginn.
     *
     * <p>Vorher wurde der Fetch in tick()/maybeFetchBitplanes() spekulativ ausgelöst, sobald hpos
     * >= DDFSTRT war. Auf Splitscreen-Titelbildern wie Shadow of the Beast ist das ZU FRÜH: der
     * Copper schreibt erst danach auf derselben Zeile die neuen BPL*PT, und unser Fetch hatte dann
     * schon die ALTEN Pointer eingelesen. Sichtbares Symptom: ganze Zonen "rutschen"
     * horizontal/vertikal um eine Zone weg.
     */
    int[][] fetchBitplaneWords(int planes, int fetchWords) {
        if (!lineBplFetched) {
            lineBplData = fetchBitplaneWordsNow(planes, fetchWords);
            lineBplPlanes = Math.max(0, Math.min(planes, bplPtr.length));
            lineBplFetchWords = Math.max(0, Math.min(fetchWords, MAX_BITPLANE_FETCH_WORDS));
            lineBplFetched = true;
            return lineBplData;
        }
        if (planes == lineBplPlanes && fetchWords == lineBplFetchWords) {
            return lineBplData;
        }
        // Renderer fragt mit anderen Parametern – die einmal eingelesene
        // Zeile bleibt aber gültig (Pointer wurden bereits inkrementiert).
        return lineBplData;
    }

    private void resetLineBitplaneFetch() {
        Arrays.fill(lineBplFetchPtr, 0);
        Arrays.fill(lineBplPtrOverridden, false);
        Arrays.fill(lineBplPtrOverrideHpos, -1);
        lineBplFetchLatched = false;
        lineBplLatchedPlanes = 0;
        lineBplLatchedFetchWords = 0;
        lineBplLatchedBpl1mod = 0;
        lineBplLatchedBpl2mod = 0;
        lineBpl1ModuloLatched = false;
        lineBpl2ModuloLatched = false;
        lineBpl1FinalFetchHpos = -1;
        lineBpl2FinalFetchHpos = -1;
        lineBplFirstFetchHpos = -1;
        lineBplEnableHpos = -1;
    }

    private void markBitplanePointerWrite(int plane) {
        if (lineBplFetchLatched && plane >= 0 && plane < lineBplPtrOverridden.length) {
            lineBplPtrOverridden[plane] = true;
            lineBplPtrOverrideHpos[plane] = hpos & 0xFF;
            traceBitplane(
                    "[BPL-P] line=%03d hpos=$%02x plane=%d after-latch ptr=$%06x%n",
                    vpos, hpos & 0xFF, plane, bplPtr[plane] & DMA_ADDR_MASK);
        }
    }

    private void maybeLatchBitplaneFetch() {
        if (lineBplFetchLatched || lineBplFetched || !vdiwVisible || !isBitplaneDmaActive()) {
            return;
        }

        int bplcon0 = regs[0x100] & 0xFFFF;
        int planes = planeCountFromBplcon0(bplcon0);
        if (planes <= 0) {
            return;
        }

        int resolution = resolutionFromBplcon0(bplcon0);
        boolean hires = resolution == 1;
        int fmode = regs[0x1FC] & 3;
        int ddfstrt = regs[0x092] & 0x00FC;
        int ddfstop = regs[0x094] & 0x00FC;
        // Defensive Defaults für uninitialisierte Register (entspricht dem
        // OCS-Standardverhalten beim Boot). Echte Hardware hat KEINE
        // Defaults – aber unser Renderer braucht etwas Sinnvolles bevor
        // KS DDFSTRT/DDFSTOP geschrieben hat.
        if (ddfstrt == 0) {
            ddfstrt = hires ? 0x3C : 0x38;
        }
        if (ddfstop == 0) {
            ddfstop = hires ? 0xD4 : 0xD0;
        }
        ddfstop = effectiveDdfStop(ddfstop, bplcon0, regs[0x1DC]);

        int fetchSpacing = fetchStartCcks(resolution, fmode);
        int wordsPerFetch = wordsPerFetch(fmode);
        int firstFetch = Math.max(0x18, ddfstrt) + fetchSpacing - 1;
        if ((hpos & 0xFF) < firstFetch) {
            return;
        }

        int fetchWords =
                calculateLineFetchWords(
                        ddfstrt, ddfstop, resolution, fmode, regs[0x108], regs[0x10A], bplcon0);
        if (lineBplEnableHpos >= firstFetch) {
            if ((hpos & 0xFF) <= lineBplEnableHpos) {
                return;
            }
            int fullFetches = fetchWords / wordsPerFetch;
            int remainingFetches =
                    remainingFetchWordsAfterLateEnable(
                            fullFetches, firstFetch, fetchSpacing, lineBplEnableHpos);
            fetchWords = remainingFetches * wordsPerFetch;
            lineBplFirstFetchHpos = firstFetch + (fullFetches - remainingFetches) * fetchSpacing;
        }
        if (fetchWords > 0) {
            latchBitplaneFetchContext(planes, fetchWords);
        }
    }

    private void latchBitplaneFetchContext(int planes, int fetchWords) {
        lineBplLatchedPlanes = Math.max(0, Math.min(planes, bplPtr.length));
        lineBplLatchedFetchWords = Math.max(0, fetchWords);
        int bplcon0 = regs[0x100] & 0xFFFF;
        int resolution = resolutionFromBplcon0(bplcon0);
        boolean hires = resolution == 1;
        int fmode = regs[0x1FC] & 3;
        int ddfstrt = regs[0x092] & 0x00FC;
        if (ddfstrt == 0) {
            ddfstrt = hires ? 0x3C : 0x38;
        }
        int fetchSpacing = fetchStartCcks(resolution, fmode);
        int wordsPerFetch = wordsPerFetch(fmode);
        int firstFetch =
                lineBplFirstFetchHpos >= 0
                        ? lineBplFirstFetchHpos
                        : Math.max(0x18, ddfstrt) + fetchSpacing - 1;
        int fetches = (lineBplLatchedFetchWords + wordsPerFetch - 1) / wordsPerFetch;
        lineBpl1FinalFetchHpos = firstFetch + Math.max(0, fetches - 1) * fetchSpacing;
        /*
         * OCS fetches the even planes in the first half of a fetch unit and
         * the odd planes in the second half (lores sequence 8,4,6,2,7,3,5,1;
         * hires 4,2,3,1).  The modulo is sampled with the final DMA request
         * of the corresponding group, so BPL2MOD is latched four CCK earlier
         * in lores and two CCK earlier in hires.  Sampling both at the last
         * odd-plane slot mixes adjacent source rows when a Copper list changes
         * the modulos in between (Elysium's bitmap zoom).
         */
        lineBpl2FinalFetchHpos = lineBpl1FinalFetchHpos - (hires ? 2 : 4);
        for (int i = 0; i < lineBplLatchedPlanes; i++) {
            lineBplFetchPtr[i] = bplPtr[i] & DMA_ADDR_MASK;
        }
        lineBplFetchLatched = true;
        traceBitplane(
                "[BPL-L] line=%03d hpos=$%02x planes=%d words=%d ptr=$%06x/$%06x/$%06x%n",
                vpos,
                hpos & 0xFF,
                lineBplLatchedPlanes,
                lineBplLatchedFetchWords,
                lineBplFetchPtr[0],
                lineBplFetchPtr[1],
                lineBplFetchPtr[2]);
    }

    /**
     * BPLxMOD is sampled by the address generator with the final bitplane DMA request, not when the
     * first word of the line is fetched. Copper effects commonly rewrite the modulo between those
     * two points. A first-fetch snapshot makes the next line start in unrelated bitmap data once
     * the modulo becomes large or negative (Jesterday's lower perspective scroller is a
     * particularly visible example).
     */
    // Alice BSCAN2 selects one modulo for ALL planes according to the
    // line parity relative to DIWSTRT. WinUAE: custom.cpp/getbplmod().
    static int moduloRegister(boolean aga, int fmode, int diwstrt, int line, int plane) {
        if (aga && (fmode & 0x4000) != 0)
            return (((diwstrt >>> 8) ^ line) & 1) == 0 ? 0x108 : 0x10A;
        return (plane & 1) == 0 ? 0x108 : 0x10A;
    }

    private int liveBitplaneModulo(int plane) {
        return (short)
                regs[
                        moduloRegister(
                                amiga.getAmigaModel().hasAga(),
                                regs[0x1FC],
                                regs[0x08E],
                                vpos,
                                plane)];
    }

    private void maybeLatchBitplaneModulo() {
        if (!lineBplFetchLatched || lineBplLatchedPlanes <= 0 || lineBplLatchedFetchWords <= 0) {
            return;
        }

        int hp = hpos & 0xFF;
        if (!lineBpl2ModuloLatched && hp >= lineBpl2FinalFetchHpos) {
            lineBplLatchedBpl2mod = liveBitplaneModulo(1);
            lineBpl2ModuloLatched = true;
            traceBitplane(
                    "[BPL-M2] line=%03d hpos=$%02x mod=$%04x%n",
                    vpos, hp, lineBplLatchedBpl2mod & 0xFFFF);
        }
        if (!lineBpl1ModuloLatched && hp >= lineBpl1FinalFetchHpos) {
            lineBplLatchedBpl1mod = liveBitplaneModulo(0);
            lineBpl1ModuloLatched = true;
            traceBitplane(
                    "[BPL-M1] line=%03d hpos=$%02x mod=$%04x%n",
                    vpos, hp, lineBplLatchedBpl1mod & 0xFFFF);
        }
    }

    private int[][] fetchBitplaneWordsNow(int planes, int fetchWords) {
        planes = Math.max(0, Math.min(planes, bplPtr.length));
        fetchWords = Math.max(0, Math.min(fetchWords, MAX_BITPLANE_FETCH_WORDS));
        if (planes == 0 || fetchWords == 0) {
            return EMPTY_BITPLANE_DATA;
        }
        if (!lineBplFetchLatched) {
            latchBitplaneFetchContext(planes, fetchWords);
        }
        if (!lineBpl1ModuloLatched) {
            lineBplLatchedBpl1mod = liveBitplaneModulo(0);
            lineBpl1ModuloLatched = true;
        }
        if (!lineBpl2ModuloLatched) {
            lineBplLatchedBpl2mod = liveBitplaneModulo(1);
            lineBpl2ModuloLatched = true;
        }

        // Registers can be changed by the Copper during a scanline.  The
        // DMA word count is fixed when the fetch window opens, not when
        // Denise eventually renders the line from its register snapshot.
        int dmaFetchWords = lineBplFetchLatched ? lineBplLatchedFetchWords : fetchWords;
        dmaFetchWords = Math.max(0, Math.min(dmaFetchWords, MAX_BITPLANE_FETCH_WORDS));
        lineBplDmaFetchWords = dmaFetchWords;
        int lineBytes = dmaFetchWords << 1;

        for (int plane = 0; plane < planes; plane++) {
            int[] planeData = lineBplDataBuffer[plane];
            Arrays.fill(planeData, 0);
            boolean pointerWrittenAfterFetchStart =
                    plane < lineBplPtrOverridden.length && lineBplPtrOverridden[plane];
            boolean useLatchedPlane = lineBplFetchLatched && plane < lineBplLatchedPlanes;
            int finalFetchHpos = (plane & 1) == 0 ? lineBpl1FinalFetchHpos : lineBpl2FinalFetchHpos;
            boolean pointerRedirectsActiveFetch =
                    pointerWrittenAfterFetchStart
                            && pointerWriteRedirectsFetch(
                                    lineBplPtrOverrideHpos[plane], finalFetchHpos);
            int ptr =
                    pointerRedirectsActiveFetch
                            ? (bplPtr[plane] & DMA_ADDR_MASK)
                            : (useLatchedPlane
                                    ? lineBplFetchPtr[plane]
                                    : (bplPtr[plane] & DMA_ADDR_MASK));
            for (int word = 0; word < dmaFetchWords; word++) {
                planeData[word] = readChipDmaWord(ptr);
                ptr = (ptr + 2) & DMA_ADDR_MASK;
            }

            /*
             * Der Speicherzugriff wird aus Performancegruenden erst am
             * Scanline-Ende materialisiert. Der gelatchte Pointer repraesentiert
             * aber den Beginn des echten DMA-Fensters. Schreibt der Copper
             * danach BPLxPT (ein uebliches Raster-Split-Muster), darf diese
             * Schreiboperation weder bereits geholte Worte der aktuellen Zeile
             * aendern noch von unserem nachtraeglichen Pointer-Inkrement
             * ueberschrieben werden: auf echter Hardware ist der neue Wert der
             * Pointer fuer die naechste Zeile. Elysium setzt BPL2 genau bei
             * hpos $df, also nach DDFSTOP, und war dadurch sichtbar zerhackt.
             */
            if (pointerWrittenAfterFetchStart && !pointerRedirectsActiveFetch) {
                continue;
            }
            int basePtr = useLatchedPlane ? lineBplFetchPtr[plane] : bplPtr[plane];
            if (pointerRedirectsActiveFetch) {
                basePtr = bplPtr[plane];
            }
            int mod =
                    ((plane & 1) == 0)
                            ? (useLatchedPlane ? lineBplLatchedBpl1mod : liveBitplaneModulo(0))
                            : (useLatchedPlane ? lineBplLatchedBpl2mod : liveBitplaneModulo(1));
            int nextPtr = (basePtr + lineBytes + mod) & DMA_ADDR_MASK;
            bplPtr[plane] = nextPtr;
            int regBase = 0x0E0 + (plane << 2);
            regs[regBase] = (nextPtr >>> 16) & 0xFFFF;
            regs[regBase + 2] = nextPtr & 0xFFFF;
        }
        return lineBplDataBuffer;
    }

    static boolean pointerWriteRedirectsFetch(int writeHpos, int finalFetchHpos) {
        return writeHpos >= 0 && finalFetchHpos >= 0 && writeHpos <= finalFetchHpos;
    }

    int getLineBitplaneDmaFetchWords() {
        return lineBplDmaFetchWords;
    }

    /**
     * Complete DMA even when Denise had no planes enabled at the beginning of the scanline. Agnus
     * still updates BPLxPT after a late BPLCON0 enable; coupling pointer advancement to visible
     * rendering lost this partial first line entirely.
     */
    void finishBitplaneDmaLine() {
        if (!lineBplFetched
                && lineBplFetchLatched
                && lineBplLatchedPlanes > 0
                && lineBplLatchedFetchWords > 0) {
            lineBplData = fetchBitplaneWordsNow(lineBplLatchedPlanes, lineBplLatchedFetchWords);
            lineBplPlanes = lineBplLatchedPlanes;
            lineBplFetchWords = lineBplLatchedFetchWords;
            lineBplFetched = true;
        }
    }

    private void traceBitplane(String format, Object... values) {
        if (DEBUG_BITPLANE_TRACE
                && vpos >= DEBUG_BITPLANE_TRACE_START
                && vpos <= DEBUG_BITPLANE_TRACE_END) {
            System.out.printf(format, values);
        }
    }

    int getHpos() {
        return hpos & 0xFF;
    }

    // The compact wide-fetch scheduler can place its final request beyond
    // the line's last tick. Resolve its pending modulo from the live bus
    // registers BEFORE Denise temporarily installs the start-of-line snapshot.
    void finishBitplaneModulo() {
        if (!lineBplFetchLatched) return;
        if (!lineBpl1ModuloLatched) {
            lineBplLatchedBpl1mod = liveBitplaneModulo(0);
            lineBpl1ModuloLatched = true;
        }
        if (!lineBpl2ModuloLatched) {
            lineBplLatchedBpl2mod = liveBitplaneModulo(1);
            lineBpl2ModuloLatched = true;
        }
    }

    /**
     * Agnus DMA is wired to physical chip RAM, never to Gary's CPU address decode. In particular it
     * must ignore the reset-time Kickstart overlay at $000000-$07ffff.
     */
    private int readChipDmaWord(int address) {
        return amiga.getGary().readChipDmaWord(address);
    }

    private void writeChipDmaWord(int address, int value) {
        amiga.getGary().writeChipDmaWord(address, value);
    }

    int readRegister(int reg) {
        if (reg >= 0x0E0 && reg <= 0x0FE) {
            int p = (reg - 0x0E0) >>> 2;
            if (p < bplPtr.length) {
                return (reg & 2) == 0 ? (bplPtr[p] >>> 16) & 0xFFFF : bplPtr[p] & 0xFFFF;
            }
        }

        switch (reg) {
            case 0x00C:
                return joystick != null ? joystick.readJoy1dat() : 0x0000;
            case 0x002:
                {
                    // FIX 3.7: DMACONR.BBUSY (Bit 14) muss SOLANGE 1 bleiben,
                    // bis der Blitter wirklich fertig ist und das INT_BLIT
                    // gesetzt hat. Im aktuellen Modell trennen wir
                    //   blitterBusy           = innerer "läuft gerade" Flag
                    //   blitterWorkPending    = Speicheroperation ist bis zum
                    //                            modellierten DMA-Ende ausstehend
                    //   blitterDeferredFinish = Kompatibilitätszustand älterer
                    //                            Savestates
                    // Für die echte BBUSY-Semantik (so wie sie von WAITBLIT()
                    // und vom Copper-BFD-Bit erwartet wird) müssen wir BEIDE
                    // berücksichtigen, sonst läuft der CPU-Code los, bevor das
                    // BLIT-IRQ getriggert wurde → write-after-blit-Hazard,
                    // typischer Bug bei Heavy-Metal-Demo & co.
                    int v = dmacon & 0x07FF;
                    if (blitterBusy || blitterDeferredFinish) v |= 0x4000;
                    if (blitterZero) v |= 0x2000;
                    return v;
                }
            case 0x004:
                {
                    int v = 0x1000;
                    if (longFrame) v |= 0x8000;
                    v |= (vpos >>> 8) & 1;
                    return v;
                }
            case 0x006:
                return ((vpos & 0xFF) << 8) | (hpos & 0xFF);
            case 0x01C:
                return intena & 0x7FFF;
            case 0x01E:
                return intreq & 0x7FFF;
            default:
                return regs[reg] & 0xFFFF;
        }
    }

    boolean writeRegister(int reg, int val) {
        if (reg >= 0x0E0 && reg <= 0x0FE) {
            int p = (reg - 0x0E0) >>> 2;
            if (p < bplPtr.length) {
                if ((reg & 2) == 0) {
                    bplPtr[p] = (bplPtr[p] & 0x0000FFFF) | ((val & 0xFFFF) << 16);
                } else {
                    bplPtr[p] = (bplPtr[p] & 0xFFFF0000) | (val & 0xFFFE);
                }
                traceBitplane(
                        "[BPL-P] line=%03d hpos=$%02x plane=%d reg=$%03x value=$%04x ptr=$%06x%n",
                        vpos, hpos & 0xFF, p, reg, val & 0xFFFF, bplPtr[p] & DMA_ADDR_MASK);
                markBitplanePointerWrite(p);
            }
            return true;
        }

        /*
         * The compact scheduler keeps a running blit in private state.  Before
         * software starts reprogramming the shared register bank, materialise
         * the remaining DMA writes from that captured state.  BBUSY and its
         * interrupt timing remain active until the scheduled end; setup writes
         * themselves do not make a real Blitter idle.  This models the missing
         * chip-bus contention without allowing back-to-back Elysium blits to
         * mix their source data or write through stale pointers.
         */
        if (isBlitterRegister(reg) && !blockBlitterActive) {
            materialiseBlitterBeforeRegisterWrite();
        }

        switch (reg) {
            case 0x02A:
                // VPOSW.LOF is writable; software uses it to synchronize
                // its two interlaced bitplane sets with the physical field.
                longFrame = (val & 0x8000) != 0;
                return true;
            case 0x02C:
                return true;
            case 0x02E:
                copcon = val & 0x0002;
                regs[reg] = val;
                return true;

            case 0x040:
                bltcon0 = val;
                return true;
            case 0x042:
                bltcon1 = val;
                return true;
            case 0x044:
                bltafwm = val & 0xFFFF;
                return true;
            case 0x046:
                bltalwm = val & 0xFFFF;
                return true;

            case 0x048:
                bltcpt = (bltcpt & 0x0000FFFF) | ((val & 0xFFFF) << 16);
                return true;
            case 0x04A:
                bltcpt = (bltcpt & 0xFFFF0000) | (val & 0xFFFF);
                return true;
            case 0x04C:
                bltbpt = (bltbpt & 0x0000FFFF) | ((val & 0xFFFF) << 16);
                return true;
            case 0x04E:
                bltbpt = (bltbpt & 0xFFFF0000) | (val & 0xFFFF);
                return true;
            case 0x050:
                bltapt = (bltapt & 0x0000FFFF) | ((val & 0xFFFF) << 16);
                return true;
            case 0x052:
                bltapt = (bltapt & 0xFFFF0000) | (val & 0xFFFF);
                return true;
            case 0x054:
                bltdpt = (bltdpt & 0x0000FFFF) | ((val & 0xFFFF) << 16);
                return true;
            case 0x056:
                bltdpt = (bltdpt & 0xFFFF0000) | (val & 0xFFFF);
                return true;

            case 0x058:
                startBlitter(val);
                return true;
            case 0x05A:
                bltcon0 = (bltcon0 & 0xFF00) | (val & 0xFF);
                return true;
            case 0x05C:
                regs[reg] = val & 0x7FFF;
                return true;
            case 0x05E:
                startBlitterDimensions(
                        (val & 0x7FF) == 0 ? 2048 : val & 0x7FF,
                        (regs[0x05C] & 0x7FFF) == 0 ? 32768 : regs[0x05C] & 0x7FFF);
                return true;

            case 0x060:
                bltcmod = (short) (val & 0xFFFE);
                return true;
            case 0x062:
                bltbmod = (short) (val & 0xFFFE);
                return true;
            case 0x064:
                bltamod = (short) (val & 0xFFFE);
                return true;
            case 0x066:
                bltdmod = (short) (val & 0xFFFE);
                return true;

            case 0x070:
                bltcdat = val & 0xFFFF;
                return true;
            case 0x072:
                bltbdatOriginal = val & 0xFFFF;
                loadBlitterBData(bltbdatOriginal);
                return true;
            case 0x074:
                bltadat = val & 0xFFFF;
                return true;

            case 0x080:
                cop1lc = (cop1lc & 0x0000FFFF) | ((val & 0xFFFF) << 16);
                return true;
            case 0x082:
                cop1lc = (cop1lc & 0xFFFF0000) | (val & 0xFFFF);
                return true;
            case 0x084:
                cop2lc = (cop2lc & 0x0000FFFF) | ((val & 0xFFFF) << 16);
                return true;
            case 0x086:
                cop2lc = (cop2lc & 0xFFFF0000) | (val & 0xFFFF);
                return true;

            case 0x088:
                copperPc = cop1lc & DMA_ADDR_MASK;
                copperFirstWordPending = false;
                copperWaiting = false;
                copperEndOfList = false;
                copperWaitingForBlitter = false;
                copperDelayCck = 4;
                return true;
            case 0x08A:
                copperPc = cop2lc & DMA_ADDR_MASK;
                copperFirstWordPending = false;
                copperWaiting = false;
                copperEndOfList = false;
                copperWaitingForBlitter = false;
                copperDelayCck = 4;
                return true;

            case 0x08E:
                regs[reg] = val;
                diwhighWritten = false;
                updateVerticalDiw();
                updateVerticalDiwStateForLine(vpos);
                return true;
            case 0x090:
                regs[reg] = val;
                diwhighWritten = false;
                updateVerticalDiw();
                updateVerticalDiwStateForLine(vpos);
                return true;
            case 0x092:
            case 0x094:
                regs[reg] = val & 0x00FC;
                return true;

            case 0x096:
                boolean copperWasOn = isCopperDmaActive();
                dmacon = setClear(dmacon, val) & 0x07FF;
                dmaconWrites++;
                if ((dmacon & 0x03FF) > maxDmacon) {
                    maxDmacon = dmacon & 0x03FF;
                }
                if (!copperWasOn && isCopperDmaActive()) {
                    copperDelayCck = 4;
                }
                startPendingBlitIfReady();
                return true;

            case 0x09A:
                intena = setClear(intena, val);
                amiga.updateHardwareInterrupts();
                return true;

            case 0x09C:
                int previousIntreq = intreq;
                if ((val & INT_DSKSYN) != 0) {
                    dskSynFromPaula = false;
                }
                if ((val & 0x8000) == 0) {
                    amiga.getPaula().acknowledgeInterrupts(val & 0x0780);
                    if ((val & INT_VERTB) != 0) {
                        vertbAckedThisFrame = true;
                    }
                }
                intreq = setClear(intreq, val);
                if (DEBUG_INTREQ_TRACE && (val & INT_COPER) != 0) {
                    System.out.printf(
                            "[INTREQ] cycles=%d v=%03d h=%02x val=$%04x req=$%04x -> $%04x%n",
                            amiga.getProcessor().getCycles(),
                            vpos,
                            hpos & 0xFF,
                            val,
                            previousIntreq,
                            intreq);
                }
                amiga.updateHardwareInterrupts();
                return true;

            case 0x100:
                int oldPlanes = planeCountFromBplcon0(agnusBplcon0);
                regs[reg] = val;
                agnusBplcon0 = val & 0xFFFF;
                bplcon0Writes++;
                int pl = planeCountFromBplcon0(val);
                if (oldPlanes == 0 && pl > 0) {
                    /*
                     * SAE/WinUAE: three Agnus setup CCKs, plus one extra CCK
                     * for a Copper MOVE.  hpos names the CCK executing the
                     * write, so the first usable DMA slot is on the following
                     * CCK; a BPL1 slot at the boundary is already missed.
                     */
                    lineBplEnableHpos = (hpos & 0xFF) + (copperRegisterWrite ? 5 : 4);
                    traceBitplane(
                            "[BPL-EN] line=%03d hpos=$%02x activeAfter=$%02x planes=%d%n",
                            vpos, hpos & 0xFF, lineBplEnableHpos & 0xFF, pl);
                } else if (pl == 0) {
                    lineBplEnableHpos = -1;
                }
                if (pl > maxWrittenPlanes) {
                    maxWrittenPlanes = pl;
                }
                return true;
            case 0x102:
                regs[reg] = val;
                return true;
            case 0x104:
                regs[reg] = val;
                return true;
            case 0x108:
            case 0x10A:
                regs[reg] = val & 0xFFFE;
                traceBitplane(
                        "[BPL-MW] line=%03d hpos=$%02x reg=$%03x value=$%04x%n",
                        vpos, hpos & 0xFF, reg, val & 0xFFFF);
                return true;

            case 0x110:
            case 0x112:
            case 0x114:
            case 0x116:
            case 0x118:
            case 0x11A:
                regs[reg] = val & 0xFFFF;
                return true;

            case 0x120:
            case 0x122:
            case 0x124:
            case 0x126:
            case 0x128:
            case 0x12A:
            case 0x12C:
            case 0x12E:
            case 0x130:
            case 0x132:
            case 0x134:
            case 0x136:
            case 0x138:
            case 0x13A:
            case 0x13C:
            case 0x13E:
            case 0x140:
            case 0x142:
            case 0x144:
            case 0x146:
            case 0x148:
            case 0x14A:
            case 0x14C:
            case 0x14E:
            case 0x150:
            case 0x152:
            case 0x154:
            case 0x156:
            case 0x158:
            case 0x15A:
            case 0x15C:
            case 0x15E:
            case 0x160:
            case 0x162:
            case 0x164:
            case 0x166:
            case 0x168:
            case 0x16A:
            case 0x16C:
            case 0x16E:
            case 0x170:
            case 0x172:
            case 0x174:
            case 0x176:
            case 0x178:
            case 0x17A:
            case 0x17C:
            case 0x17E:
                regs[reg] = val;
                return false;

            default:
                if (reg == 0x1E4) {
                    regs[reg] = val & 0x3F3F;
                    diwhighWritten = true;
                    updateVerticalDiw();
                    updateVerticalDiwStateForLine(vpos);
                    return true;
                }
                return false;
        }
    }

    private static boolean isBlitterRegister(int reg) {
        switch (reg) {
            case 0x040:
            case 0x042:
            case 0x044:
            case 0x046:
            case 0x048:
            case 0x04A:
            case 0x04C:
            case 0x04E:
            case 0x050:
            case 0x052:
            case 0x054:
            case 0x056:
            case 0x058:
            case 0x05A:
            case 0x05C:
            case 0x05E:
            case 0x060:
            case 0x062:
            case 0x064:
            case 0x066:
            case 0x070:
            case 0x072:
            case 0x074:
                return true;
            default:
                return false;
        }
    }

    private void materialiseBlitterBeforeRegisterWrite() {
        if (blitterBusy || blitterWorkPending || blitterDeferredFinish) {
            if (DEBUG_BLITTER_REGISTER_BOUNDARY) {
                System.out.printf(
                        "[BLT-R] cyc=%d pc=$%06x vp=%03x hp=%02x remain=%d "
                                + "size=%04x con=%04x/%04x%n",
                        amiga.getProcessor().getCycles(),
                        amiga.getProcessor().getProgramCounter() & 0x00FFFFFF,
                        vpos,
                        hpos & 0xFF,
                        blitterDoneCountdown,
                        pendingBltsize,
                        bltcon0,
                        bltcon1);
            }
            completePendingBlitterWork();
        }
    }

    void tick() {
        if (++hposDivider >= 2) {
            hposDivider = 0;
            hpos = (hpos + 1) & 0xFF;
            if (copperDelayCck > 0) {
                copperDelayCck--;
            }
            if (blitterBusy && blitterDoneCountdown > 0) {
                blitterDoneCountdown--;
                if (blockBlitterActive && --blockWordCountdown <= 0) {
                    stepProgressiveBlockBlitter();
                    blockWordCountdown = blockCyclesPerWord;
                }
                if (blitterDoneCountdown <= 0) {
                    finishBlitter();
                }
            }
            maybeLatchBitplaneModulo();
            if (copperDelayCck <= 0) {
                runCopper(vpos);
            }
            maybeLatchBitplaneFetch();
        }
    }

    void startFrame() {
        vpos = 0;
        hpos = 0;
        hposDivider = 0;
        copperPc = cop1lc & DMA_ADDR_MASK;
        copperFirstWordPending = false;
        copperWaiting = false;
        copperEndOfList = false;
        copperWaitingForBlitter = false;
        copperDelayCck = COPPER_VBLANK_START_CCK;
        // Non-laced displays keep LOF; only LACE toggles it at vertical sync.
        if ((regs[0x100] & 4) != 0) longFrame = !longFrame;
        vdiwVisible = false;
        updateVerticalDiw();
        vertbAckedThisFrame = false;
    }

    void startScanline(int line) {
        vpos = line;
        hpos = 0;
        hposDivider = 0;
        lineBplData = EMPTY_BITPLANE_DATA;
        lineBplPlanes = 0;
        lineBplFetchWords = 0;
        lineBplDmaFetchWords = 0;
        lineBplFetched = false;
        resetLineBitplaneFetch();
        // AmigaChipset mirrors a write into regs before dispatching it to
        // Agnus, therefore transition detection uses this private old value.
        agnusBplcon0 = regs[0x100] & 0xFFFF;

        if (line == VERTB_INTERRUPT_LINE) {
            requestInterrupt(INT_VERTB);
        }

        updateVerticalDiwStateForLine(line);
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

    private void updateVerticalDiw() {
        int diwstrt = regs[0x08E] & 0xFFFF;
        int diwstop = regs[0x090] & 0xFFFF;
        diwStartY = getDiwStartY(diwstrt, diwstop);
        diwStopY = getDiwStopY(diwstrt, diwstop);
    }

    private void updateVerticalDiwStateForLine(int line) {
        /*
         * A Copper rewrite can move DIWSTRT to a later line while the old
         * window is still open.  Do not let that stale vertical state start
         * bitplane DMA before the newly programmed window.  Kickstart 3.x
         * performs exactly this transition immediately above its display;
         * fetching the hidden line advances BPLxPT once and exposes a stray
         * blue row below the insert-disk graphic.
         */
        if (line < diwStartY) {
            vdiwVisible = false;
        }
        // Standard edge-triggered behaviour at line boundaries.
        boolean start = line == diwStartY;
        boolean end = line == diwStopY;
        if (start && !end && diwStartY < diwStopY) {
            vdiwVisible = true;
        } else if (end) {
            vdiwVisible = false;
        }
    }

    boolean isVerticalDiwVisible() {
        return vdiwVisible;
    }

    static int resolutionFromBplcon0(int bplcon0) {
        return (bplcon0 & 0x0040) != 0 ? 2 : ((bplcon0 & 0x8000) != 0 ? 1 : 0);
    }

    static int normalizedFetchMode(int fmode) {
        int code = fmode & 3;
        return code == 0 ? 0 : (code == 3 ? 2 : 1);
    }

    static int wordsPerFetch(int fmode) {
        return 1 << normalizedFetchMode(fmode);
    }

    static int fetchStartCcks(int resolution, int fmode) {
        int mode = normalizedFetchMode(fmode);
        int[][] starts = {
            {8, 4, 2},
            {16, 8, 4},
            {32, 16, 8}
        };
        return starts[mode][Math.max(0, Math.min(2, resolution))];
    }

    private static int fetchUnitCcks(int resolution, int fmode) {
        int mode = normalizedFetchMode(fmode);
        int[][] units = {
            {8, 8, 8},
            {16, 8, 8},
            {32, 16, 8}
        };
        return units[mode][Math.max(0, Math.min(2, resolution))];
    }

    static int calculateFetchWords(int ddfstrt, int ddfstop, boolean hires) {
        return calculateFetchWords(ddfstrt, ddfstop, hires ? 1 : 0, 0);
    }

    // WinUAE custom.cpp check_harddis()/storelinestate(): Alice's fixed
    // right boundary remains active unless programmable timing or UHRES /
    // SHRES disables it. kp's lores scroller writes DDFSTOP=$e0.
    static int effectiveDdfStop(int stop, int bplcon0, int beamcon0) {
        boolean hardDisabled = (beamcon0 & 0x4080) != 0 || (bplcon0 & 0x00C0) != 0;
        return hardDisabled ? stop : Math.min(stop, 0xD8);
    }

    static int calculateFetchWords(int ddfstrt, int ddfstop, int resolution, int fmode) {
        // FIX 3.5: Vereinfacht & an WinUAE custom.c::diwhcounter ausgerichtet.
        //
        // Lores: 1 Wort pro 8-pixel-Slot von DDFSTRT bis DDFSTOP einschließlich
        //        → words = ((DDFSTOP - DDFSTRT) / 8) + 1
        // Hires: 2 Worte pro 8-pixel-Slot
        //        → words = (((DDFSTOP - DDFSTRT) / 8) + 1) * 2
        //
        // Falls DDFSTOP nicht exakt auf einen 8-Pixel-Slot fällt (was bei
        // OCS eigentlich nicht passieren sollte, da Bits 0..1 maskiert
        // werden, aber Bit 2 könnte bei lores=0/hires=1 differieren),
        // ergänzen wir einen Extra-Fetch wie echte Hardware (Hardware
        // "stoppt" nicht exakt, sondern fetched bis zum nächsten
        // Slot-Match).
        if (ddfstop < ddfstrt) {
            return 0;
        }

        int fetchUnit = fetchUnitCcks(resolution, fmode);
        int fetchStart = fetchStartCcks(resolution, fmode);
        int distance = ddfstop - ddfstrt;
        int units = (distance + fetchUnit - 1) / fetchUnit + 1;

        int words = units * (fetchUnit / fetchStart) * wordsPerFetch(fmode);

        if (words < 1) words = 1;
        if (words > MAX_BITPLANE_FETCH_WORDS) words = MAX_BITPLANE_FETCH_WORDS;
        return words;
    }

    /**
     * REGRESSION GUARD: see REGRESSIONS.md and Amiga1200HiresFetchGeometryTest. Compatibility
     * workaround for the current line-at-once DMA model: Workbench (-8 modulo) needs 44 words, kp
     * CLI (-4) needs 42 words. Modulo-dependent fetch length is NOT a verified Alice hardware rule.
     * Replace only with a proven sequencer fix and visually check BOTH disks, including the boot
     * logo. A blanket +2 fixes WB but corrupts the CLI.
     */
    static int calculateLineFetchWords(
            int ddfstrt, int ddfstop, int resolution, int fmode, int bpl1mod, int bpl2mod) {
        return calculateLineFetchWords(ddfstrt, ddfstop, resolution, fmode, bpl1mod, bpl2mod, 0);
    }

    static int calculateLineFetchWords(
            int ddfstrt,
            int ddfstop,
            int resolution,
            int fmode,
            int bpl1mod,
            int bpl2mod,
            int bplcon0) {
        int words = calculateFetchWords(ddfstrt, ddfstop, resolution, fmode);
        // Bounded correction for the line-at-once AGA HAM8 high-resolution path.
        // Its wide DMA terminal block is missing from the compact word count.
        // Deus Ex Machina uses $38/$c8 with zero modulo: the 160-byte source
        // row must include the final 64-bit block, rather than advance 152
        // bytes and start each following line eight bytes too early.
        // HAM8 Hires uses the same terminal block ($38/$b8: 80-byte rows).
        // Keep non-HAM SHRES/Hires, lores and existing WB/CLI mappings.
        if (resolution >= 1
                && normalizedFetchMode(fmode) == 2
                && (bplcon0 & 0x0810) == 0x0810
                && words > 0) {
            // Complete a pair of 64-bit blocks, not an unconditional extra
            // block. Alien 2's $38/$d0 already yields 80 words; adding four
            // made its interlaced rows advance 328 instead of 320 bytes.
            int pairWords = wordsPerFetch(fmode) * 2;
            words = ((words + pairWords - 1) / pairWords) * pairWords;
        }
        if (usesCompletedWorkbenchHiresBlock(
                ddfstrt, ddfstop, resolution, fmode, bpl1mod, bpl2mod, bplcon0)) {
            words += 2;
        }
        return Math.min(words, MAX_BITPLANE_FETCH_WORDS);
    }

    static boolean usesCompletedWorkbenchHiresBlock(
            int ddfstrt, int ddfstop, int resolution, int fmode, int bpl1mod, int bpl2mod) {
        return usesCompletedWorkbenchHiresBlock(
                ddfstrt, ddfstop, resolution, fmode, bpl1mod, bpl2mod, 0);
    }

    static boolean usesCompletedWorkbenchHiresBlock(
            int ddfstrt,
            int ddfstop,
            int resolution,
            int fmode,
            int bpl1mod,
            int bpl2mod,
            int bplcon0) {
        // Same 640-pixel Workbench raster in lace skips the other field's
        // 80-byte row: modulo becomes 80 - 8, not -8. This extends the
        // documented line-renderer workaround, not Alice's hardware rules.
        boolean workbenchModulo = (short) bpl1mod == -8 && (short) bpl2mod == -8;
        if ((bplcon0 & 4) != 0 && bpl1mod == 72 && bpl2mod == 72) workbenchModulo = true;
        return resolution == 1
                && normalizedFetchMode(fmode) == 0
                && (ddfstrt & 0xFE) == 0x38
                && (ddfstop & 0xFE) == 0xD8
                && workbenchModulo;
    }

    void requestInterrupt(int mask) {
        boolean dskSynWasPending = (intreq & INT_DSKSYN) != 0;
        intreq |= mask & 0x3FFF;
        if ((mask & INT_DSKSYN) != 0 && !dskSynWasPending) {
            dskSynFromPaula = true;
        }
        amiga.updateHardwareInterrupts();
    }

    void assertInterruptLine(int mask) {
        intreq |= mask & 0x3FFF;
    }

    void clearInterrupt(int mask) {
        intreq &= ~(mask & 0x3FFF);
        if ((mask & INT_DSKSYN) != 0) {
            dskSynFromPaula = false;
        }
        amiga.updateHardwareInterrupts();
    }

    void clearDiskSyncHardwareInterrupt() {
        if (dskSynFromPaula) {
            clearInterrupt(INT_DSKSYN);
        }
    }

    int getInterruptLevel() {
        int a = intreq & intena & 0x3FFF;
        if ((a & INT_DSKSYN) != 0
                && dskSynFromPaula
                && !amiga.getPaula().isDiskSyncInterruptSourceActive()) {
            a &= ~INT_DSKSYN;
        }
        if ((intena & 0x4000) == 0 || a == 0) {
            return 0;
        }
        if ((a & INT_EXTER) != 0) return 6;
        if ((a & (INT_RBF | INT_DSKSYN)) != 0) return 5;
        if ((a & (INT_AUD0 | INT_AUD1 | INT_AUD2 | INT_AUD3)) != 0) return 4;
        if ((a & (INT_COPER | INT_VERTB | INT_BLIT)) != 0) return 3;
        if ((a & INT_PORTS) != 0) return 2;
        if ((a & (INT_TBE | INT_DSKBLK | INT_SOFT)) != 0) return 1;
        return 0;
    }

    private void runCopper(int line) {
        if (!isCopperDmaActive()) {
            return;
        }

        AmigaChipset chipset = amiga.getChipset();
        int guard = COPPER_STEPS_PER_CCK;
        // On an OCS A500, COPCON.CDANG only lowers the protected boundary
        // from $80 to $40.  A forbidden MOVE stops the Copper; it is not an
        // ignored instruction that permits the following list entry to run.
        final int minCopperReg = (copcon & 0x0002) != 0 ? (ECS_AGNUS ? 0x000 : 0x040) : 0x080;

        while (guard-- > 0) {
            if (copperWaitingForBlitter) {
                // FIX 3.7 (Spiegel zu DMACONR.BBUSY): Der Copper-WAIT-BFD
                // muss EXAKT dieselbe Blitter-Busy-Definition nutzen wie
                // DMACONR Bit 14, sonst hängen Spiele die per WAIT+BFD
                // synchronisieren statt per BLIT-IRQ.
                if (blitterBusy || blitterDeferredFinish) return;
                copperWaitingForBlitter = false;
                // The WAIT words have already been fetched. Keep its normal
                // raster comparison active instead of fetching it again.
            }

            if (copperWaiting) {
                if (copperEndOfList) return;
                if (!isCopperWaitReached(
                        line, copperWaitVp, copperWaitHp, copperWaitMaskVp, copperWaitMaskHp)) {
                    return;
                }
                copperWaiting = false;
            }

            if (!copperFirstWordPending) {
                copperFirstWord = readChipDmaWord(copperPc);
                copperPc = (copperPc + 2) & DMA_ADDR_MASK;
                copperFirstWordPending = true;
                return;
            }

            int ins = copperFirstWord;
            int dat = readChipDmaWord(copperPc);
            copperPc = (copperPc + 2) & DMA_ADDR_MASK;
            copperFirstWordPending = false;

            if ((ins & 1) == 0) {
                int r = ins & 0x1FE;
                if (r < minCopperReg) {
                    copperWaiting = true;
                    copperEndOfList = true;
                    return;
                }
                if (r < 0x1FE) {
                    if (DEBUG_INTREQ_TRACE && r == 0x09C && (dat & INT_COPER) != 0) {
                        System.out.printf(
                                "[COPPER-INTREQ] list=$%06x%n", (copperPc - 4) & DMA_ADDR_MASK);
                    }
                    copperRegisterWrite = true;
                    try {
                        chipset.writeWord(0xDFF000 | r, dat);
                    } finally {
                        copperRegisterWrite = false;
                    }
                    if (r == 0x088 || r == 0x08A) {
                        return;
                    }
                    // One of the instruction's nominal four CCKs was used
                    // by the second fetch above.
                    copperDelayCck = Math.max(0, copperMoveDelayCck() - 1);
                }
            } else {
                int vp = (ins >>> 8) & 0xFF;
                int hp = ins & 0xFE;
                int vmask = ((dat >>> 8) & 0x7F) | 0x80;
                int hmask = dat & 0xFE;

                if ((dat & 1) == 0) {
                    // FIX 3.7: BFD=0 → warte auf wirklich-fertigen Blitter
                    // (BBUSY-Definition wie in DMACONR / WAITBLIT)
                    if ((dat & 0x8000) == 0 && (blitterBusy || blitterDeferredFinish)) {
                        copperWaiting = true;
                        copperWaitingForBlitter = true;
                        copperEndOfList = false;
                        copperWaitVp = vp;
                        copperWaitHp = hp;
                        copperWaitMaskVp = vmask;
                        copperWaitMaskHp = hmask;
                        return;
                    }

                    if (vp == 0xFF && hp == 0xFE) {
                        copperWaiting = true;
                        copperEndOfList = true;
                        copperWaitVp = 0xFF;
                        copperWaitHp = 0xFE;
                        copperWaitMaskVp = 0xFF;
                        copperWaitMaskHp = 0xFE;
                        return;
                    }

                    copperEndOfList = false;
                    copperWaitVp = vp;
                    copperWaitHp = hp;
                    copperWaitMaskVp = vmask;
                    copperWaitMaskHp = hmask;
                    if (!isCopperWaitReached(line, vp, hp, vmask, hmask)) {
                        copperWaiting = true;
                        return;
                    }
                    copperDelayCck = 3;
                } else {
                    boolean bfd = (dat & 0x8000) != 0;
                    // FIX 3.7: SKIP-Instruktion mit BFD=0 muss ebenfalls die
                    // erweiterte Busy-Definition nutzen.
                    boolean blitDoneForSkip = !(blitterBusy || blitterDeferredFinish);
                    if (isCopperSkipReached(line, vp, hp, vmask, hmask)
                            && (bfd || blitDoneForSkip)) {
                        copperPc = (copperPc + 4) & DMA_ADDR_MASK;
                    }
                    copperDelayCck = 3;
                }
            }
        }
    }

    private int copperMoveDelayCck() {
        if (DEBUG_FIXED_COPPER_MOVE_CCK > 0) {
            return DEBUG_FIXED_COPPER_MOVE_CCK;
        }
        int idx = (regs[0x100] >>> 12) & 0x0F;
        return COPPER_CYCLE_TABLE[idx];
    }

    boolean isCopperRegisterWrite() {
        return copperRegisterWrite;
    }

    private boolean isCopperWaitReached(int line, int vp, int hp, int vmask, int hmask) {
        return isCopperPositionReached(line, vp, hp, vmask, hmask, true);
    }

    private boolean isCopperSkipReached(int line, int vp, int hp, int vmask, int hmask) {
        return isCopperPositionReached(line, vp, hp, vmask, hmask, false);
    }

    private boolean isCopperPositionReached(
            int line, int vp, int hp, int vmask, int hmask, boolean waitInstruction) {
        // The Copper compares the masked V/H beam word as one value.  In
        // particular, masking vertical bits must not turn this into two
        // independent comparisons: once a masked vertical phase has passed,
        // the horizontal part no longer gates the instruction.
        int mask = ((vmask & 0xFF) << 8) | (hmask & 0xFE);
        int target = (((vp & 0xFF) << 8) | (hp & 0xFE)) & mask;

        // hpos already is Agnus' 227-color-clock counter.  The previous
        // +2/$E0 wrap conversion compared a made-up position and made late
        // WAITs fire at the beginning of the line.
        int beam = (((line & 0xFF) << 8) | (hpos & 0xFE)) & mask;

        if (mask == 0xFFFE) {
            int targetV = (target >>> 8) & 0xFF;
            int targetH = target & 0xFE;
            int beamV = line & 0xFF;

            // At line 255 a full-mask wait for the low half belongs to the
            // post-rollover vertical phase, not to the already-passed one.
            if (waitInstruction && line == 0xFF && targetV < 0x80) {
                return false;
            }
            return beamV > targetV || (beamV == targetV && (hpos & 0xFE) >= targetH);
        }

        // VP7-only waits fetched immediately after the 8-bit vertical wrap
        // have already passed their high phase even though VP7 is low again.
        if (mask == 0x80FE && (target & 0x8000) != 0 && line >= 0x100) {
            return true;
        }
        return beam >= target;
    }

    private void initialiseProgressiveBlockBlitter(int bltsize) {
        blockWidth = blitWidth(bltsize);
        blockHeight = blitHeight(bltsize);
        blockX = blockY = 0;

        blockDesc = (bltcon1 & 0x0002) != 0;
        blockUseA = (bltcon0 & 0x0800) != 0;
        blockUseB = (bltcon0 & 0x0400) != 0;
        blockUseC = (bltcon0 & 0x0200) != 0;
        blockUseD = (bltcon0 & 0x0100) != 0;
        blockDoff = (bltcon1 & 0x0080) != 0;
        blockMinterm = bltcon0 & 0xFF;
        blockAShift = (bltcon0 >>> 12) & 15;
        blockBShift = (bltcon1 >>> 12) & 15;
        blockFill = (bltcon1 & 0x0018) != 0;
        blockInclusiveFill = (bltcon1 & 0x0018) == 0x0008;
        blockFillCarryIn = (bltcon1 & 0x0004) != 0;
        blockFillCarry = blockFillCarryIn;

        blockApt = bltapt & DMA_ADDR_MASK;
        blockBpt = bltbpt & DMA_ADDR_MASK;
        blockCpt = bltcpt & DMA_ADDR_MASK;
        blockDpt = bltdpt & DMA_ADDR_MASK;
        blockAMod = bltamod;
        blockBMod = bltbmod;
        blockCMod = bltcmod;
        blockDMod = bltdmod;
        blockFwm = bltafwm & 0xFFFF;
        blockLwm = bltalwm & 0xFFFF;
        blockAData = bltadat & 0xFFFF;
        blockBData = bltbdat & 0xFFFF;
        blockCData = bltcdat & 0xFFFF;
        blockPrevA = bltaold & 0xFFFF;
        blockPrevB = bltbold & 0xFFFF;
        blockBHold = bltbhold & 0xFFFF;
        blockLastARead = blockAData;
        blockLastBRead = bltbdatOriginal & 0xFFFF;
        blockLastCRead = blockCData;
        blockPendingDWrite = false;

        int channels = 0;
        if (blockUseA) channels |= 8;
        if (blockUseB) channels |= 4;
        if (blockUseC) channels |= 2;
        if (blockUseD) channels |= 1;
        blockCyclesPerWord = Math.max(1, BLITTER_CYCLE_LENGTH[channels]);
        blockWordCountdown = blockCyclesPerWord;
        blockBlitterActive = true;
        debugBlitSourceStart = blockApt;
        debugBlitDestinationStart = blockDpt;
    }

    private void stepProgressiveBlockBlitter() {
        if (!blockBlitterActive || blockY >= blockHeight) return;

        int ar = blockUseA ? readChipDmaWord(blockApt) : blockAData;
        int br = blockUseB ? readChipDmaWord(blockBpt) : blockBData;
        int c = blockUseC ? readChipDmaWord(blockCpt) : blockCData;
        if (blockPendingDWrite) {
            writeBlitterDestination(blockPendingDAddress, blockPendingDData);
            blockPendingDWrite = false;
        }
        if (blockUseA) blockLastARead = ar;
        if (blockUseB) blockLastBRead = br;
        if (blockUseC) blockLastCRead = c;

        int mask = 0xFFFF;
        if (blockX == 0) mask &= blockFwm;
        if (blockX == blockWidth - 1) mask &= blockLwm;
        int maskedA = ar & mask;
        int a;
        if (blockDesc) {
            a = shiftWord(maskedA, blockPrevA, 16 - blockAShift);
            if (blockUseB) {
                blockBHold = shiftWord(br, blockPrevB, 16 - blockBShift);
            }
        } else {
            a = shiftWord(blockPrevA, maskedA, blockAShift);
            if (blockUseB) {
                blockBHold = shiftWord(blockPrevB, br, blockBShift);
            }
        }
        blockPrevA = maskedA;
        if (blockUseB) blockPrevB = br;

        int d = applyMinterm(a, blockBHold, c, blockMinterm);
        if (blockFill) {
            int fillResult = applyBlitterFill(d, blockFillCarry, blockInclusiveFill);
            d = fillResult & 0xFFFF;
            blockFillCarry = (fillResult & 0x10000) != 0;
        }
        bltddat = d & 0xFFFF;
        if (d != 0) blitterZero = false;
        if (blockUseD && !blockDoff) {
            blockPendingDWrite = true;
            blockPendingDAddress = blockDpt;
            blockPendingDData = bltddat;
        }

        int step = blockDesc ? -2 : 2;
        if (blockUseA) blockApt = (blockApt + step) & DMA_ADDR_MASK;
        if (blockUseB) blockBpt = (blockBpt + step) & DMA_ADDR_MASK;
        if (blockUseC) blockCpt = (blockCpt + step) & DMA_ADDR_MASK;
        if (blockUseD) blockDpt = (blockDpt + step) & DMA_ADDR_MASK;

        blockX++;
        if (blockX >= blockWidth) {
            blockX = 0;
            blockY++;
            int ms = blockDesc ? -1 : 1;
            if (blockUseA) blockApt = (blockApt + blockAMod * ms) & DMA_ADDR_MASK;
            if (blockUseB) blockBpt = (blockBpt + blockBMod * ms) & DMA_ADDR_MASK;
            if (blockUseC) blockCpt = (blockCpt + blockCMod * ms) & DMA_ADDR_MASK;
            if (blockUseD) blockDpt = (blockDpt + blockDMod * ms) & DMA_ADDR_MASK;
            blockFillCarry = blockFillCarryIn;
        }
    }

    private void completeProgressiveBlockBlitter() {
        if (!blockBlitterActive) return;
        while (blockY < blockHeight) {
            stepProgressiveBlockBlitter();
        }
        if (blockPendingDWrite) {
            writeBlitterDestination(blockPendingDAddress, blockPendingDData);
            blockPendingDWrite = false;
        }
        bltapt = blockApt;
        bltbpt = blockBpt;
        bltcpt = blockCpt;
        bltdpt = blockDpt;
        bltaold = blockPrevA & 0xFFFF;
        bltbhold = blockBHold & 0xFFFF;
        if (blockUseA) bltadat = blockLastARead & 0xFFFF;
        if (blockUseB) {
            bltbdatOriginal = blockLastBRead & 0xFFFF;
            bltbdat = bltbdatOriginal;
            bltbold = blockPrevB & 0xFFFF;
        }
        if (blockUseC) bltcdat = blockLastCRead & 0xFFFF;
        blockBlitterActive = false;
    }

    private void runBlitter(int bltsize) {
        int w = blitWidth(bltsize);
        int h = blitHeight(bltsize);

        blitterZero = true;

        if ((bltcon1 & 0x0001) != 0) {
            runLineBlitter(w, h);
            return;
        }

        boolean desc = (bltcon1 & 0x0002) != 0;

        int apt = bltapt & DMA_ADDR_MASK;
        int bpt = bltbpt & DMA_ADDR_MASK;
        int cpt = bltcpt & DMA_ADDR_MASK;
        int dpt = bltdpt & DMA_ADDR_MASK;
        debugBlitSourceStart = apt;
        debugBlitDestinationStart = dpt;

        boolean useA = (bltcon0 & 0x0800) != 0;
        boolean useB = (bltcon0 & 0x0400) != 0;
        boolean useC = (bltcon0 & 0x0200) != 0;
        boolean useD = (bltcon0 & 0x0100) != 0;
        int mt = bltcon0 & 0xFF;

        int aShift = (bltcon0 >>> 12) & 15;
        int bShift = (bltcon1 >>> 12) & 15;

        // The hardware enables the fill shifter whenever either FILL bit is
        // set.  DESC is the normal and useful mode, but software (including
        // demos) can request it without DESC; WinUAE models that behaviour
        // too, even though it logs it as unusual.
        boolean fill = (bltcon1 & 0x0018) != 0;
        boolean inclusiveFill = (bltcon1 & 0x0008) != 0;
        if ((bltcon1 & 0x0018) == 0x0018) {
            inclusiveFill = false;
        }

        int prevA = bltaold & 0xFFFF;
        int prevB = bltbold & 0xFFFF;
        int bHold = bltbhold & 0xFFFF;
        int lastARead = bltadat;
        int lastBRead = bltbdatOriginal;
        int lastCRead = bltcdat;
        boolean pendingDWrite = false;
        int pendingDAddress = 0;
        int pendingDData = 0;
        for (int y = 0; y < h; y++) {
            boolean fc = (bltcon1 & 0x0004) != 0;

            for (int x = 0; x < w; x++) {
                int ar = useA ? readChipDmaWord(apt) : bltadat;
                int br = useB ? readChipDmaWord(bpt) : bltbdat;
                int c = useC ? readChipDmaWord(cpt) : bltcdat;
                if (pendingDWrite) {
                    writeBlitterDestination(pendingDAddress, pendingDData);
                    pendingDWrite = false;
                }
                if (useA) lastARead = ar;
                if (useB) lastBRead = br;
                if (useC) lastCRead = c;

                int mask = 0xFFFF;
                if (x == 0) mask &= bltafwm;
                if (x == w - 1) mask &= bltalwm;
                int maskedA = ar & mask;

                int a, b;
                if (desc) {
                    a = shiftWord(maskedA, prevA, 16 - aShift);
                    if (useB) {
                        bHold = shiftWord(br, prevB, 16 - bShift);
                    }
                } else {
                    a = shiftWord(prevA, maskedA, aShift);
                    if (useB) {
                        bHold = shiftWord(prevB, br, bShift);
                    }
                }
                prevA = maskedA;
                if (useB) prevB = br;
                b = bHold;

                int d = applyMinterm(a, b, c, mt);

                if (fill) {
                    int fillResult = applyBlitterFill(d, fc, inclusiveFill);
                    d = fillResult & 0xFFFF;
                    fc = (fillResult & 0x10000) != 0;
                }

                bltddat = d & 0xFFFF;
                if (d != 0) blitterZero = false;
                // BLTCON1.DOFF keeps the D channel timing/address progression
                // but suppresses the actual destination write.
                if (useD && (bltcon1 & 0x0080) == 0) {
                    // D is the last stage of the Blitter pipeline.  In the
                    // fast model its write becomes visible during the next
                    // word's DMA sequence (or after the last word), matching
                    // WinUAE's dodst/dstp staging.
                    pendingDWrite = true;
                    pendingDAddress = dpt;
                    pendingDData = bltddat;
                }

                int step = desc ? -2 : 2;
                if (useA) apt = (apt + step) & DMA_ADDR_MASK;
                if (useB) bpt = (bpt + step) & DMA_ADDR_MASK;
                if (useC) cpt = (cpt + step) & DMA_ADDR_MASK;
                if (useD) dpt = (dpt + step) & DMA_ADDR_MASK;
            }

            int ms = desc ? -1 : 1;
            if (useA) apt = (apt + bltamod * ms) & DMA_ADDR_MASK;
            if (useB) bpt = (bpt + bltbmod * ms) & DMA_ADDR_MASK;
            if (useC) cpt = (cpt + bltcmod * ms) & DMA_ADDR_MASK;
            if (useD) dpt = (dpt + bltdmod * ms) & DMA_ADDR_MASK;
        }
        if (pendingDWrite) {
            writeBlitterDestination(pendingDAddress, pendingDData);
        }
        bltapt = apt;
        bltbpt = bpt;
        bltcpt = cpt;
        bltdpt = dpt;
        bltaold = prevA & 0xFFFF;
        bltbhold = bHold & 0xFFFF;

        if (useA) bltadat = lastARead & 0xFFFF;
        if (useB) {
            bltbdatOriginal = lastBRead & 0xFFFF;
            bltbdat = bltbdatOriginal;
            bltbold = prevB & 0xFFFF;
        }
        if (useC) bltcdat = lastCRead & 0xFFFF;
    }

    private void writeBlitterDestination(int address, int value) {
        int dmaAddress = address & DMA_ADDR_MASK;
        if (DEBUG_BLITTER_WATCH_START >= 0
                && DEBUG_BLITTER_WATCH_END >= 0
                && dmaAddress >= DEBUG_BLITTER_WATCH_START
                && dmaAddress <= DEBUG_BLITTER_WATCH_END) {
            System.out.printf(
                    "[BLT-W] vp=%03x hp=%02x size=%04x con=%04x/%04x "
                            + "a0=$%06x d0=$%06x d=$%06x value=$%04x%n",
                    vpos,
                    hpos & 0xFF,
                    pendingBltsize,
                    bltcon0,
                    bltcon1,
                    debugBlitSourceStart,
                    debugBlitDestinationStart,
                    dmaAddress,
                    value & 0xFFFF);
        }
        if (debugBlitSourceStart == DEBUG_BLITTER_SUPPRESS_SOURCE
                && debugBlitDestinationStart == DEBUG_BLITTER_SUPPRESS_DESTINATION) {
            return;
        }
        writeChipDmaWord(dmaAddress, value);
    }

    private void finishBlitter() {
        /*
         * Do not materialise a whole blit when BLTSIZE is written.  A real
         * Blitter changes chip RAM over its DMA interval.  The old compact
         * model performed every write at the start and merely kept BBUSY
         * asserted afterwards.  A large clear started below the raster beam
         * therefore erased scanlines that real hardware had not reached yet
         * (Quartex Substance: the lower part of the 3-D display flickered).
         *
         * This compact model still does not expose every individual DMA
         * slot.  The normal path reaches here at the calculated completion
         * instant; a following register setup may already have materialised
         * the captured tail, while deliberately retaining BBUSY/IRQ timing.
         */
        completePendingBlitterWork();
        if (DEBUG_BLITTER_TRACE
                && blitterTraceStartVpos >= DEBUG_BLITTER_TRACE_START
                && blitterTraceStartVpos <= DEBUG_BLITTER_TRACE_END) {
            System.out.printf(
                    "[BLT-] %03x/%02x -> %03x/%02x remain=%d%n",
                    blitterTraceStartVpos,
                    blitterTraceStartHpos,
                    vpos,
                    hpos & 0xFF,
                    blitterDoneCountdown);
        }
        blitterBusy = false;
        blitterDoneCountdown = 0;
        blitterDeferredFinish = false;
        requestInterrupt(INT_BLIT);
    }

    private void completePendingBlitterWork() {
        if (!blitterWorkPending) {
            return;
        }
        blitterWorkPending = false;
        if (blockBlitterActive) {
            completeProgressiveBlockBlitter();
        } else {
            runBlitter(pendingBltsize);
        }
    }

    private void startBlitter(int bltsize) {
        int width = bltsize & 0x3F;
        int height = (bltsize >>> 6) & 0x3FF;
        startBlitterDimensions(width == 0 ? 64 : width, height == 0 ? 1024 : height);
    }

    private void startBlitterDimensions(int width, int height) {
        /*
         * A new BLTSIZE does not discard the unfinished tail of the previous
         * blit. SAE/WinUAE advance the old operation before reinitialising
         * the Blitter (and cycle-exact mode delays the new start). Our compact
         * scheduler has no queued DMA slots, so complete the captured old
         * pipeline before accepting the new register snapshot. In particular
         * Elysium programs six large planar blits in quick succession; the
         * former abort path kept only their first few words and produced six
         * vertical fragments instead of the 3-D logo.
         */
        /*
         * CPU/Copper software normally programs the pointer/data registers
         * for the next operation before the final BLTSIZE write.  Completing
         * our compact representation of the previous operation must not
         * publish its end pointers over those newly programmed values.
         *
         * The real cycle-exact implementations advance the old DMA pipeline
         * before applying each register write.  Here the old operation keeps
         * private block pointers, so finish it now but preserve the public
         * register values which already belong to the new blit.  Losing them
         * made back-to-back Elysium blits copy valid words into low memory and
         * eventually turn JMP targets into $D0xxxx.
         */
        int nextApt = bltapt;
        int nextBpt = bltbpt;
        int nextCpt = bltcpt;
        int nextDpt = bltdpt;
        int nextAdat = bltadat;
        int nextBdat = bltbdat;
        int nextBdatOriginal = bltbdatOriginal;
        int nextCdat = bltcdat;
        forceFinishBlitter();
        bltapt = nextApt;
        bltbpt = nextBpt;
        bltcpt = nextCpt;
        bltdpt = nextDpt;
        bltadat = nextAdat;
        bltbdat = nextBdat;
        bltbdatOriginal = nextBdatOriginal;
        bltcdat = nextCdat;
        // Internal dimensions, not the OCS BLTSIZE register encoding.
        // Alice supports 2048 words x 32768 rows through BLTSIZH/V.
        pendingBltsize = 0x40000000 | (height << 12) | width;
        blitterZero = true;
        // The A/B shifter history is local to one blit.  Carrying either
        // value into the first word of the next operation leaks pixels from
        // an unrelated copy/line.  WinUAE resets both in
        // blitter_start_init(), as the real Blitter pipeline does.
        bltaold = 0;
        bltbold = 0;
        if (isBlitterDmaActive()) {
            blitterPending = false;
            clearInterrupt(INT_BLIT);
            blitterBusy = true;
            blitterWorkPending = true;
            if (PROGRESSIVE_BLOCK_BLITTER && (bltcon1 & 0x0001) == 0) {
                initialiseProgressiveBlockBlitter(pendingBltsize);
            } else {
                blockBlitterActive = false;
            }
            if (DEBUG_BLITTER_TRACE
                    && vpos >= DEBUG_BLITTER_TRACE_START
                    && vpos <= DEBUG_BLITTER_TRACE_END) {
                System.out.printf(
                        "[BLT>] cyc=%d pc=$%06x %03x/%02x size=%04x con=%04x/%04x "
                                + "a=$%06x b=$%06x c=$%06x d=$%06x "
                                + "mask=%04x/%04x mod=%d/%d/%d/%d%n",
                        amiga.getProcessor().getCycles(),
                        amiga.getProcessor().getProgramCounter() & 0x00FFFFFF,
                        vpos,
                        hpos & 0xFF,
                        pendingBltsize,
                        bltcon0,
                        bltcon1,
                        bltapt & DMA_ADDR_MASK,
                        bltbpt & DMA_ADDR_MASK,
                        bltcpt & DMA_ADDR_MASK,
                        bltdpt & DMA_ADDR_MASK,
                        bltafwm,
                        bltalwm,
                        bltamod,
                        bltbmod,
                        bltcmod,
                        bltdmod);
            }
            blitterDeferredFinish = false;
            blitterDoneCountdown = estimateBlitterChipCycles(pendingBltsize);
            blitterTraceStartVpos = vpos;
            blitterTraceStartHpos = hpos & 0xFF;
            if (DEBUG_BLITTER_TRACE
                    && vpos >= DEBUG_BLITTER_TRACE_START
                    && vpos <= DEBUG_BLITTER_TRACE_END) {
                System.out.printf(
                        "[BLT+] cyc=%d pc=$%06x %03x/%02x size=%04x con=%04x/%04x dma=%04x "
                                + "a=$%06x d=$%06x amod=%d dmod=%d cck=%d%n",
                        amiga.getProcessor().getCycles(),
                        amiga.getProcessor().getProgramCounter() & 0x00FFFFFF,
                        vpos,
                        hpos & 0xFF,
                        pendingBltsize,
                        bltcon0,
                        bltcon1,
                        dmacon,
                        bltapt & DMA_ADDR_MASK,
                        bltdpt & DMA_ADDR_MASK,
                        bltamod,
                        bltdmod,
                        blitterDoneCountdown);
            }
        } else {
            blitterPending = true;
            blitterBusy = false;
            blitterWorkPending = false;
            blitterDoneCountdown = 0;
        }
    }

    private void startPendingBlitIfReady() {
        if (blitterPending && isBlitterDmaActive()) {
            blitterPending = false;
            blitterBusy = true;
            blitterWorkPending = true;
            if (PROGRESSIVE_BLOCK_BLITTER && (bltcon1 & 0x0001) == 0) {
                initialiseProgressiveBlockBlitter(pendingBltsize);
            } else {
                blockBlitterActive = false;
            }
            blitterDeferredFinish = false;
            blitterDoneCountdown = estimateBlitterChipCycles(pendingBltsize);
            clearInterrupt(INT_BLIT);
        }
    }

    private void forceFinishBlitter() {
        if (blitterBusy || blitterWorkPending) {
            completePendingBlitterWork();
            blitterBusy = false;
            blitterDoneCountdown = 0;
            blitterDeferredFinish = false;
        }
    }

    private int estimateBlitterChipCycles(int bltsize) {
        int w = blitWidth(bltsize);
        int h = blitHeight(bltsize);
        int chipCycles;
        if ((bltcon1 & 0x0001) != 0) {
            chipCycles = 4 * h;
        } else {
            int channels = 0;
            if ((bltcon0 & 0x0800) != 0) channels |= 8;
            if ((bltcon0 & 0x0400) != 0) channels |= 4;
            if ((bltcon0 & 0x0200) != 0) channels |= 2;
            if ((bltcon0 & 0x0100) != 0) channels |= 1;
            chipCycles = BLITTER_CYCLE_LENGTH[channels] * w * h;

            // Keep channel timing aligned with the established Amiga
            // implementation: Fill changes the result but does not add a
            // second synthetic busy slot here.  Otherwise Elysium's
            // A+D fill consumes 6000 instead of 4000 CCK per frame and its
            // scroller visibly falls behind while the rest keeps PAL speed.
        }
        return Math.max(1, chipCycles);
    }

    private boolean isBlitterDmaActive() {
        return (dmacon & (DMA_MASTER | DMA_BLITTER)) == (DMA_MASTER | DMA_BLITTER);
    }

    // Existing save states store pendingBltsize in the old OCS encoding.
    // Mark new internal dimensions so a restored pending blit stays readable.
    private static int blitWidth(int size) {
        if ((size & 0x40000000) != 0) return size & 0xFFF;
        int width = size & 0x3F;
        return width == 0 ? 64 : width;
    }

    private static int blitHeight(int size) {
        if ((size & 0x40000000) != 0) return (size >>> 12) & 0xFFFF;
        int height = (size >>> 6) & 0x3FF;
        return height == 0 ? 1024 : height;
    }

    private boolean isBitplaneDmaActive() {
        return (dmacon & (DMA_MASTER | DMA_BITPLANE)) == (DMA_MASTER | DMA_BITPLANE);
    }

    static int remainingFetchWordsAfterLateEnable(
            int fullWords, int firstFetchHpos, int fetchSpacing, int enableHpos) {
        if (fullWords <= 0 || fetchSpacing <= 0 || enableHpos < firstFetchHpos) {
            return Math.max(0, fullWords);
        }
        int missed = ((enableHpos - firstFetchHpos) / fetchSpacing) + 1;
        return Math.max(0, fullWords - missed);
    }

    private boolean isCopperDmaActive() {
        return (dmacon & (DMA_MASTER | DMA_COPPER)) == (DMA_MASTER | DMA_COPPER);
    }

    private void runLineBlitter(int w, int h) {
        boolean useA = (bltcon0 & 0x0800) != 0;
        boolean useB = (bltcon0 & 0x0400) != 0;
        boolean useC = (bltcon0 & 0x0200) != 0;
        boolean useD = (bltcon0 & 0x0100) != 0;
        int mt = bltcon0 & 0xFF;

        int aShift = (bltcon0 >>> 12) & 15;
        int bShift = (bltcon1 >>> 12) & 15;
        int bLine = rotateRight16(bltbdat, bShift);
        boolean oneDot = false;
        boolean lineLoop = true;
        boolean linePixel;
        int overflow = (bltcon1 & 0x0020) != 0 ? 1 : 0;
        int d = bltddat & 0xFFFF;

        for (int i = 0; i < h; i++) {
            linePixel = (bltcon1 & 0x0002) == 0 || !oneDot;
            oneDot = true;

            if (useA) {
                bltapt += (short) (((bltcon1 & 0x0040) != 0) ? bltbmod : bltamod);
            }

            if (w > 1) {
                if (useB) {
                    int rawB = readChipDmaWord(bltbpt);
                    bltbdat = rawB;
                    bltbdatOriginal = rawB;
                    bltbpt = (bltbpt + bltbmod) & DMA_ADDR_MASK;
                }
                if (useC) {
                    bltcdat = readChipDmaWord(bltcpt);
                }
                d = lineMinterm(true, false, bLine, mt);
                overflow = lineStepX();
            }

            if (w > 2) {
                if (lineLoop && (bltcon1 & 0x0010) == 0) {
                    if (lineStepY()) {
                        oneDot = false;
                    }
                    lineLoop = false;
                }
                if (useC) {
                    bltcdat = readChipDmaWord(bltcpt);
                }
                d = lineMintermExtra(bLine, mt);
            }

            bltaold = (int) (((long) (bltaold & 0xFFFF) << 16) | (bltadat & bltafwm)) >>> aShift;
            aShift = (aShift + overflow) & 15;
            overflow = 0;
            bltcon0 = (bltcon0 & 0x0FFF) | ((aShift & 15) << 12);

            if (w >= 2 && lineLoop) {
                if (lineStepY()) {
                    oneDot = false;
                }
                lineLoop = false;
            }

            if ((short) bltapt < 0) {
                bltcon1 |= 0x0040;
            } else {
                bltcon1 &= ~0x0040;
            }

            bShift = (bShift - 1) & 15;
            bLine = rotateRight16(bltbdat, bShift);
            bltcon1 = (bltcon1 & 0x0FFF) | ((bShift & 15) << 12);

            if (linePixel && useC) {
                // Keep line-mode writes on the same DMA path as ordinary
                // blits.  Apart from making destination tracing complete,
                // this also keeps debug suppression and address masking
                // identical for both modes.
                writeBlitterDestination(bltdpt, d);
            }

            bltdpt = bltcpt & DMA_ADDR_MASK;
            d = lineMinterm(true, true, bLine, mt);
            lineLoop = true;
        }
    }

    private int lineMinterm(boolean firstWord, boolean lastWord, int bLine, int mt) {
        int mask = bltafwm;
        if (lastWord) mask &= bltalwm;
        int aShift = (bltcon0 >>> 12) & 15;
        int a = ((bltadat & mask) >>> aShift) & 0xFFFF;
        if ((bltcon0 & 0x0400) != 0) {
            int bShift = (bltcon1 >>> 12) & 15;
            bLine = shiftWord(bltbold, bltbdat, bShift);
        }
        bltbhold = (bLine & 1) != 0 ? 0xFFFF : 0;
        bltddat = applyMinterm(a, bltbhold, bltcdat, mt) & 0xFFFF;
        if (bltddat != 0) blitterZero = false;
        return bltddat;
    }

    private int lineMintermExtra(int bLine, int mt) {
        int aShift = (bltcon0 >>> 12) & 15;
        int a = (bltadat >>> aShift) & 0xFFFF;
        bltbhold = (bLine & 1) != 0 ? 0xFFFF : 0;
        bltddat = applyMinterm(a, bltbhold, bltcdat, mt) & 0xFFFF;
        if (bltddat != 0) blitterZero = false;
        return bltddat;
    }

    private int lineStepX() {
        boolean sign = (bltcon1 & 0x0040) != 0;
        boolean sud = (bltcon1 & 0x0010) != 0;
        if (sign && !sud) return 0;
        int aShift = (bltcon0 >>> 12) & 15;
        if (!sud) {
            if ((bltcon1 & 0x0008) != 0) {
                if (aShift == 0) bltcpt = (bltcpt - 2) & DMA_ADDR_MASK;
                return -1;
            } else {
                if (aShift == 15) bltcpt = (bltcpt + 2) & DMA_ADDR_MASK;
                return 1;
            }
        }
        if ((bltcon1 & 0x0004) != 0) {
            if (aShift == 0) bltcpt = (bltcpt - 2) & DMA_ADDR_MASK;
            return -1;
        }
        if (aShift == 15) bltcpt = (bltcpt + 2) & DMA_ADDR_MASK;
        return 1;
    }

    private boolean lineStepY() {
        if ((bltcon0 & 0x0200) == 0) return false;
        boolean sign = (bltcon1 & 0x0040) != 0;
        if (!sign && (bltcon1 & 0x0010) != 0) {
            if ((bltcon1 & 0x0008) != 0) {
                bltcpt = (bltcpt - bltcmod) & DMA_ADDR_MASK;
            } else {
                bltcpt = (bltcpt + bltcmod) & DMA_ADDR_MASK;
            }
            return true;
        }
        if ((bltcon1 & 0x0010) == 0) {
            if ((bltcon1 & 0x0004) != 0) {
                bltcpt = (bltcpt - bltcmod) & DMA_ADDR_MASK;
            } else {
                bltcpt = (bltcpt + bltcmod) & DMA_ADDR_MASK;
            }
            return true;
        }
        return false;
    }

    private int rotateRight16(int value, int shift) {
        shift &= 15;
        value &= 0xFFFF;
        if (shift == 0) return value;
        return ((value >>> shift) | (value << (16 - shift))) & 0xFFFF;
    }

    private void loadBlitterBData(int value) {
        int shift = (bltcon1 >>> 12) & 15;
        int v = value & 0xFFFF;
        if ((bltcon1 & 0x0002) != 0) {
            bltbhold = shiftWord(v, bltbold, 16 - shift);
        } else {
            bltbhold = shiftWord(bltbold, v, shift);
        }
        bltbdat = v;
        bltbold = v;
    }

    private int applyBlitterFill(int value, boolean fillCarry, boolean inclusiveFill) {
        int data = value & 0xFFFF;
        int result = 0;
        boolean fc = fillCarry;

        for (int bit = 0; bit < 16; bit++) {
            int mask = 1 << bit;
            boolean sourceBit = (data & mask) != 0;

            if (inclusiveFill) {
                if (sourceBit || fc) result |= mask;
            } else {
                if (sourceBit ^ fc) result |= mask;
            }

            if (sourceBit) fc = !fc;
        }

        return (result & 0xFFFF) | (fc ? 0x10000 : 0);
    }

    private int shiftWord(int hi, int lo, int sh) {
        long combined = ((long) (hi & 0xFFFF) << 16) | (lo & 0xFFFF);
        return (int) ((combined >>> sh) & 0xFFFF);
    }

    private int applyMinterm(int a, int b, int c, int mt) {
        a &= 0xFFFF;
        b &= 0xFFFF;
        c &= 0xFFFF;
        int na = (~a) & 0xFFFF;
        int nb = (~b) & 0xFFFF;
        int nc = (~c) & 0xFFFF;
        int out = 0;

        if ((mt & 0x01) != 0) out |= na & nb & nc;
        if ((mt & 0x02) != 0) out |= na & nb & c;
        if ((mt & 0x04) != 0) out |= na & b & nc;
        if ((mt & 0x08) != 0) out |= na & b & c;
        if ((mt & 0x10) != 0) out |= a & nb & nc;
        if ((mt & 0x20) != 0) out |= a & nb & c;
        if ((mt & 0x40) != 0) out |= a & b & nc;
        if ((mt & 0x80) != 0) out |= a & b & c;

        return out & 0xFFFF;
    }

    private int setClear(int cur, int val) {
        int mask = val & 0x7FFF;
        return (val & 0x8000) != 0 ? (cur | mask) : (cur & ~mask);
    }

    boolean isLongFrame() {
        return longFrame;
    }

    String debugState() {
        return String.format(
                "bplcon0W=%d maxPl=%d dmaconW=%d maxDma=$%04x dma=$%04x "
                        + "intena=$%04x intreq=$%04x cop1=$%06x cop2=$%06x "
                        + "copPC=$%06x copcon=$%04x wait=%s eol=%s bltwait=%s "
                        + "vpos=%d hpos=%d waitVp=$%02x waitHp=$%02x waitMask=$%02x/$%02x",
                bplcon0Writes,
                maxWrittenPlanes,
                dmaconWrites,
                maxDmacon,
                dmacon & 0x3FF,
                intena,
                intreq,
                cop1lc & DMA_ADDR_MASK,
                cop2lc & DMA_ADDR_MASK,
                copperPc & DMA_ADDR_MASK,
                copcon,
                copperWaiting,
                copperEndOfList,
                copperWaitingForBlitter,
                vpos,
                hpos,
                copperWaitVp & 0xFF,
                copperWaitHp & 0xFE,
                copperWaitMaskVp & 0xFF,
                copperWaitMaskHp & 0xFE);
    }
}
