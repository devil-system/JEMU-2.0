/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Paula hardware component for Amiga.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.util.Arrays;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.sound.SoundUtil;

final class Paula {
    private int dmaAddressMask = 0x001FFFFE;

    // FIX 7.0: temporäres Debug-Flag für Disk-Diagnose. Auf false setzen
    // sobald der Floppy-Loader läuft.
    private static final boolean DEBUG_DISK = Boolean.getBoolean("jemu.amiga500.diskTrace");

    static final int INT_DSKBLK = 0x0002;
    static final int INT_AUD0 = 0x0080;
    static final int INT_AUD1 = 0x0100;
    static final int INT_AUD2 = 0x0200;
    static final int INT_AUD3 = 0x0400;
    static final int INT_DSKSYN = 0x1000;

    /*
     * Audio channel states.
     *
     * The Amiga audio state machine works as follows:
     *   IDLE       – channel is silent, DMA not running
     *   WAIT_DMA   – DMA was just enabled; wait for first word
     *   STARTUP_SECOND – dummy word fetched, waiting for the audible word
     *   DMA_FETCH  – audible word fetched, waiting for period to expire
     *                before outputting its first sample byte
     *   PLAY       – normal playback: alternate hi/lo byte of audDat,
     *                fetch new word via DMA when lo byte is consumed
     */
    private static final int AUD_IDLE = 0;
    private static final int AUD_WAIT_DMA = 1;
    private static final int AUD_DMA_FETCH = 2;
    private static final int AUD_PLAY = 3;
    private static final int AUD_STARTUP_SECOND = 4;

    private final AmigaMachine amiga;
    private final Agnus agnus;
    private AmigaFloppyDrive[] floppies;

    void setFloppyDrives(AmigaFloppyDrive[] value) {
        floppies = value;
    }

    /* Per-channel location / length registers (set by CPU/Copper) */
    private final int[] audLCptr = new int[4];
    private final int[] audLClen = new int[4];

    /* Per-channel working copies (used during DMA playback) */
    private final int[] audCurPtr = new int[4];
    private final int[] audCurLen = new int[4];

    /* Period, volume, data */
    private final int[] audPer = new int[4];
    private final int[] audVol = new int[4];
    private final int[] audDat = new int[4];
    /* Word currently in Paula's output shift register (DAT2 in WinUAE). */
    private final int[] audOutputWord = new int[4];

    /* Effective period/volume (may differ from register value due to modulation) */
    private final int[] audEffPer = new int[4];
    private final int[] audEffVol = new int[4];

    /* Internal state */
    private final int[] audState = new int[4];
    private final int[] audPerCounter = new int[4];
    private final int[] audBytePhase = new int[4]; // 0 = hi byte next, 1 = lo byte next
    private final int[] audOutput = new int[4];
    private final boolean[] audDatValid = new boolean[4];
    private final boolean[] audDmaOn = new boolean[4];
    private final boolean[] audStartupIrqPending = new boolean[4];
    private final boolean[] audIrqPending = new boolean[4];
    private final int[] audIrqDelay = new int[4];
    /* Paula DR/DSR requests and the copies latched by Agnus at HSYNC. */
    private final boolean[] audDmaRequest = new boolean[4];
    private final boolean[] audDmaReload = new boolean[4];
    private final boolean[] audDmaSlotRequest = new boolean[4];
    private final boolean[] audDmaSlotReload = new boolean[4];
    private final boolean[] audIncomingIrq = new boolean[4];
    private boolean audioDmaSlotServiced;

    /*
     * lenCounter tracks remaining words in the current DMA block.
     * When it reaches 0, the interrupt fires and pointers reload.
     * This is separate from audCurLen which holds the register value.
     */
    private final int[] audLenCounter = new int[4];

    private SoundPlayer player;
    private int audioAdd;
    private long audioCount;
    private int audioClockDivider;

    /* ADKCON */
    private int adkcon;

    /* Disk registers */
    private int dskpt;
    private int dsklen;
    private int dsksync = 0x4489;
    private int dskbytr;

    /* Serial */
    private int serdatr = 0x307F;
    private int serper;
    private final StringBuilder serialOutput = new StringBuilder();

    /* Disk DMA internals */
    private boolean diskDmaArmed;
    private boolean diskDmaActive;
    private boolean diskWaitForSync;
    private boolean diskSyncSeen;
    private boolean diskHasSync;
    private boolean diskByteValid;
    private boolean diskByteHighRead;
    private boolean diskByteLowRead;
    private boolean diskWriteMode;
    private boolean diskStreamActive;
    private int diskWordsLeft;
    private int diskDmaDelay;
    private int diskDmaEnableWrites;
    private int diskCycleCounter;
    private int diskShifter;
    private long diskDmaStarts;
    private long diskWordsTransferred;
    private int lastDiskDmaDrive = -1;
    private int lastDiskDmaCylinder;
    private int lastDiskDmaSide;
    private int lastDiskDmaPointer;
    private int lastDiskDmaLength;

    /*
     * The Amiga floppy stream advances two MFM words per PAL scanline at
     * normal speed. With JEMU's 454 CPU cycles/line this is one word every
     * 227 CPU cycles, matching WinFellow's floppyEndOfLine() cadence.
     */
    private static final int DISK_WORD_CYCLES = 227;

    Paula(AmigaMachine amiga, Agnus agnus, AmigaFloppyDrive[] floppies) {
        this.amiga = amiga;
        this.agnus = agnus;
        this.floppies = floppies;
        player = SoundUtil.getSoundPlayer(true);
        if (player != null) {
            player.setFormat(SoundUtil.UPCM8);
            audioAdd =
                    player.getClockAdder(AmigaMachine.AUDIO_TEST, AmigaMachine.CHIPSET_CLOCK / 2);
        }
    }

    void reset() {
        dmaAddressMask = amiga.getGary().getChipDmaAddressMask();
        Arrays.fill(audLCptr, 0);
        Arrays.fill(audLClen, 0);
        Arrays.fill(audCurPtr, 0);
        Arrays.fill(audCurLen, 0);
        Arrays.fill(audPer, 65536);
        Arrays.fill(audVol, 0);
        Arrays.fill(audDat, 0);
        Arrays.fill(audOutputWord, 0);
        Arrays.fill(audEffPer, 65536);
        Arrays.fill(audEffVol, 0);
        Arrays.fill(audState, AUD_IDLE);
        Arrays.fill(audPerCounter, 0);
        Arrays.fill(audBytePhase, 0);
        Arrays.fill(audOutput, 0);
        Arrays.fill(audDatValid, false);
        Arrays.fill(audDmaOn, false);
        Arrays.fill(audStartupIrqPending, false);
        Arrays.fill(audIrqPending, false);
        Arrays.fill(audIrqDelay, 0);
        Arrays.fill(audDmaRequest, false);
        Arrays.fill(audDmaReload, false);
        Arrays.fill(audDmaSlotRequest, false);
        Arrays.fill(audDmaSlotReload, false);
        Arrays.fill(audIncomingIrq, false);
        audioDmaSlotServiced = false;
        Arrays.fill(audLenCounter, 0);

        adkcon = 0;
        dskpt = 0;
        dsklen = 0;
        dskbytr = 0;
        serdatr = 0x307F;
        serper = 0;
        serialOutput.setLength(0);

        diskDmaArmed = false;
        diskDmaActive = false;
        diskWaitForSync = false;
        diskSyncSeen = false;
        diskHasSync = false;
        diskByteValid = false;
        diskByteHighRead = false;
        diskByteLowRead = false;
        diskWriteMode = false;
        diskStreamActive = false;
        diskWordsLeft = 0;
        diskDmaDelay = 0;
        diskDmaEnableWrites = 0;
        diskCycleCounter = 0;
        diskShifter = 0;
        diskDmaStarts = 0;
        diskWordsTransferred = 0;
        lastDiskDmaDrive = -1;
        lastDiskDmaCylinder = 0;
        lastDiskDmaSide = 0;
        lastDiskDmaPointer = 0;
        lastDiskDmaLength = 0;
        audioClockDivider = 0;

        if (player != null) {
            player.resync();
        }
    }

    void dispose() {
        if (player != null) {
            player.stop();
            player.dispose();
        }
    }

    SoundPlayer getSoundPlayer() {
        return player;
    }

    void startAudio() {
        if (player != null) {
            player.play();
        }
    }

    /* ================================================================
     *  Hilfsmethode: aktuell selektiertes Floppy-Laufwerk
     * ================================================================ */
    private AmigaFloppyDrive getSelectedFloppy() {
        if (floppies != null) {
            for (int i = 0; i < floppies.length; i++) {
                if (floppies[i].isSelected()) {
                    return floppies[i];
                }
            }
        }
        return floppies != null && floppies.length > 0 ? floppies[0] : null;
    }

    /* ================================================================
     *  Register read
     * ================================================================ */
    int readRegister(int reg) {
        if (reg == 0x01A) {
            return readDskbytr();
        }
        if (reg == 0x018) {
            return serdatr & 0xFFFF;
        }
        if (reg >= 0x0A0 && reg <= 0x0DE) {
            return readAudioReg(reg);
        }
        switch (reg) {
            case 0x00C:
                return joystick != null ? joystick.readJoy1dat() : 0x0000;
            case 0x020:
                return (dskpt >>> 16) & 0xFFFF;
            case 0x022:
                return dskpt & 0xFFFF;
            case 0x024:
                return dsklen;
            case 0x026:
                return 0;
            case 0x030:
                return serdatr & 0x03FF;
            case 0x032:
                return serper;
            case 0x07E:
                return dsksync;
            case 0x010:
            case 0x09E:
                return adkcon & 0x7FFF;
            default:
                return 0;
        }
    }

    /* ================================================================
     *  Register write
     * ================================================================ */
    boolean writeRegister(int reg, int value) {
        if (reg >= 0x0A0 && reg <= 0x0DE) {
            writeAudioReg(reg, value);
            return true;
        }
        switch (reg) {
            case 0x010:
            case 0x09E:
                {
                    int oldAdk = adkcon;
                    adkcon = setClear(adkcon, value);
                    if (DEBUG_DISK && (oldAdk & 0x0400) != (adkcon & 0x0400)) {
                        System.out.printf(
                                "[PAULA] ADKCON.WORDSYNC %s (adkcon=$%04X, write=$%04X)%n",
                                (adkcon & 0x0400) != 0 ? "ENABLED" : "disabled", adkcon, value);
                    }
                    return true;
                }
            case 0x020:
                dskpt = (dskpt & 0x0000FFFF) | (value << 16);
                return true;
            case 0x022:
                dskpt = (dskpt & 0xFFFF0000) | (value & 0xFFFF);
                return true;
            case 0x024:
                setDsklen(value);
                return true;
            case 0x026:
                dskbytr = value & 0xFFFF;
                return true;
            case 0x030:
                appendSerialOutput(value);
                serdatr = 0x3000 | (value & 0x03FF);
                agnus.requestInterrupt(0x0001);
                return true;
            case 0x032:
                serper = value & 0xFFFF;
                return true;
            case 0x07E:
                if (DEBUG_DISK && (value & 0xFFFF) != dsksync) {
                    System.out.printf("[PAULA] DSKSYNC = $%04X%n", value & 0xFFFF);
                }
                dsksync = value & 0xFFFF;
                return true;
            case 0x096:
                handleDmaconChange(value);
                return false;
            default:
                return false;
        }
    }

    /* ================================================================
     *  Handle DMACON writes
     * ================================================================ */
    private void handleDmaconChange(int value) {
        int currentDmacon = agnus.getDmacon();
        int newDmacon = setClear(currentDmacon, value);
        boolean newMaster = (newDmacon & Agnus.DMA_MASTER) != 0;

        for (int ch = 0; ch < 4; ch++) {
            boolean wasOn = audDmaOn[ch];
            boolean nowOn = newMaster && (newDmacon & (1 << ch)) != 0;

            if (nowOn && !wasOn) {
                audDmaOn[ch] = true;
                startChannel(ch);
            } else if (!nowOn && wasOn) {
                audDmaOn[ch] = false;
                audStartupIrqPending[ch] = false;
                audDmaRequest[ch] = false;
                audDmaReload[ch] = false;
                audDmaSlotRequest[ch] = false;
                audDmaSlotReload[ch] = false;
                /*
                 * Clearing AUDxEN stops future DMA requests; it does not
                 * erase the word which is already inside Paula.  WinUAE's
                 * state 2/3 path likewise keeps clocking the data latch until
                 * that word has completed.  Cutting the channel to IDLE here
                 * lost the tail of every retriggered sample and made some
                 * custom replay routines sound like a note was struck twice.
                 */
                if (audState[ch] == AUD_WAIT_DMA || audState[ch] == AUD_STARTUP_SECOND) {
                    audState[ch] = AUD_IDLE;
                    audOutput[ch] = 0;
                    audDatValid[ch] = false;
                }
            }
        }
    }

    /* ================================================================
     *  Called once per Color Clock (CCK)
     * ================================================================ */
    private long debugHeartbeatCounter = 0;
    private long debugLastHeartbeatLog = 0;

    void tick() {
        tickAudioInterruptDelays();

        /*
         * Agnus services the four audio DMA slots near the beginning of a
         * scanline.  DR/DSR are sampled at HSYNC (see startScanline()), so a
         * request raised later in this line cannot turn into an immediate
         * memory read.  This separation is essential for players which
         * disable and retrigger DMA while synchronising on VBLANK.
         */
        int hpos = agnus.getHpos();
        if (hpos == 7) {
            if (!audioDmaSlotServiced) {
                audioDmaSlotServiced = true;
                serviceAudioDmaSlots();
            }
        } else {
            audioDmaSlotServiced = false;
        }

        if (++audioClockDivider >= 2) {
            audioClockDivider = 0;
            tickAudio();
        }
        tickDisk();

        // FIX 7.0: Heartbeat alle ~1s (= ~7M CPU-Cycles) — zeigt was Paula
        // gerade tut wenn der Loader stillsteht.
        if (DEBUG_DISK) {
            debugHeartbeatCounter++;
            if (debugHeartbeatCounter - debugLastHeartbeatLog >= 7_000_000) {
                debugLastHeartbeatLog = debugHeartbeatCounter;
                AmigaFloppyDrive sel = getSelectedFloppy();
                System.out.printf(
                        "[PAULA hb] dskActive=%s waitSync=%s wordsLeft=%d transferred=%d dsklen=$%04X dsksync=$%04X adkcon=$%04X dskpt=$%06X dmacon=$%04X intreq=$%04X intena=$%04X selDF=%s%n",
                        diskDmaActive,
                        diskWaitForSync,
                        diskWordsLeft & 0xFFFF,
                        diskWordsTransferred,
                        dsklen & 0xFFFF,
                        dsksync & 0xFFFF,
                        adkcon & 0xFFFF,
                        dskpt & dmaAddressMask,
                        agnus.getDmacon() & 0xFFFF,
                        /* intreq/intena are not directly accessible here, leave blank */
                        0,
                        0,
                        sel != null
                                ? ("DF"
                                        + sel.getUnitNumber()
                                        + " sel="
                                        + sel.isSelected()
                                        + " mtr="
                                        + sel.isSpinning()
                                        + " cyl="
                                        + sel.getCylinder()
                                        + " side="
                                        + sel.getSide())
                                : "none");
            }
        }
    }

    /** Latch Paula DR/DSR at HSYNC, as WinUAE/SAE audio_dmal() do. */
    void startScanline() {
        for (int ch = 0; ch < 4; ch++) {
            audDmaSlotRequest[ch] = audDmaRequest[ch];
            audDmaSlotReload[ch] = audDmaReload[ch];
            audDmaRequest[ch] = false;
            audDmaReload[ch] = false;
        }
        audioDmaSlotServiced = false;
    }

    long getDiskDmaStarts() {
        return diskDmaStarts;
    }

    long getDiskWordsTransferred() {
        return diskWordsTransferred;
    }

    boolean isDiskDmaActive() {
        return diskDmaActive;
    }

    String getDiskDebugState() {
        return String.format(
                "PaulaDisk start=%d words=%d active=%s waitSync=%s syncSeen=%s "
                        + "left=%04x dsklen=%04x dskpt=%06x dsksync=%04x lastDrive=%d "
                        + "lastCyl=%d lastSide=%d lastPtr=%06x lastLen=%04x",
                diskDmaStarts,
                diskWordsTransferred,
                diskDmaActive,
                diskWaitForSync,
                diskSyncSeen,
                diskWordsLeft & 0xFFFF,
                dsklen & 0xFFFF,
                dskpt & dmaAddressMask,
                dsksync & 0xFFFF,
                lastDiskDmaDrive,
                lastDiskDmaCylinder,
                lastDiskDmaSide,
                lastDiskDmaPointer & dmaAddressMask,
                lastDiskDmaLength & 0xFFFF);
    }

    String getAudioDebugState() {
        StringBuilder out = new StringBuilder("PaulaAudio");
        for (int ch = 0; ch < 4; ch++) {
            out.append(
                    String.format(
                            " ch%d{dma=%s st=%d lc=%06x len=%04x cur=%06x left=%04x per=%04x vol=%02x dat=%04x out=%d irq=%s}",
                            ch,
                            audDmaOn[ch],
                            audState[ch],
                            audLCptr[ch] & dmaAddressMask,
                            audLClen[ch] & 0xFFFF,
                            audCurPtr[ch] & dmaAddressMask,
                            audLenCounter[ch] & 0xFFFF,
                            audPer[ch] & 0xFFFF,
                            audVol[ch] & 0x7F,
                            audDat[ch] & 0xFFFF,
                            audOutput[ch],
                            audIrqPending[ch]));
        }
        return out.toString();
    }

    String getSerialOutput() {
        return serialOutput.toString();
    }

    /* ================================================================
     *  Audio register read / write helpers
     * ================================================================ */
    private int readAudioReg(int reg) {
        int ch = (reg - 0x0A0) >>> 4;
        int sub = ((reg - 0x0A0) & 0x0F) >>> 1;
        if (ch >= 4) {
            return 0;
        }
        switch (sub) {
            case 0:
                return (audLCptr[ch] >>> 16) & 0xFFFF;
            case 1:
                return audLCptr[ch] & 0xFFFF;
            case 2:
                return audLClen[ch] & 0xFFFF;
            case 3:
                return audPer[ch] & 0xFFFF;
            case 4:
                return audVol[ch] & 0x007F;
            case 5:
                return audDat[ch] & 0xFFFF;
            default:
                return 0;
        }
    }

    private void writeAudioReg(int reg, int value) {
        int ch = (reg - 0x0A0) >>> 4;
        int sub = ((reg - 0x0A0) & 0x0F) >>> 1;
        if (ch >= 4) {
            return;
        }
        switch (sub) {
            case 0: // AUDxLCH
                audLCptr[ch] = (audLCptr[ch] & 0x0000FFFF) | ((value & 0xFFFF) << 16);
                break;
            case 1: // AUDxLCL
                audLCptr[ch] = (audLCptr[ch] & 0xFFFF0000) | (value & 0xFFFF);
                break;
            case 2: // AUDxLEN
                audLClen[ch] = value & 0xFFFF;
                break;
            case 3: // AUDxPER
                audPer[ch] = value & 0xFFFF;
                if (audPer[ch] == 0) {
                    audPer[ch] = 65536;
                }
                audEffPer[ch] = audPer[ch];
                break;
            case 4: // AUDxVOL
                audVol[ch] = value & 0x007F;
                if (audVol[ch] > 64) {
                    audVol[ch] = 64;
                }
                audEffVol[ch] = audVol[ch];
                break;
            case 5: // AUDxDAT
                boolean wasIdle = audState[ch] == AUD_IDLE;
                audDat[ch] = value & 0xFFFF;
                audDatValid[ch] = true;

                /*
                 * Writing AUDxDAT directly (non-DMA) starts playback
                 * if the channel is idle.
                 */
                if (audState[ch] == AUD_IDLE) {
                    audBytePhase[ch] = 0;
                    audPerCounter[ch] = audEffPer[ch];
                    audEffPer[ch] = audPer[ch];
                    audEffVol[ch] = audVol[ch];
                    audState[ch] = AUD_PLAY;
                }

                /*
                 * In DMA mode AUDxDAT is normally fed by Agnus and the audio
                 * state machine generates AUDx interrupts. In interrupt-only
                 * mode the initial write raises AUDxIR once; further writes
                 * merely refill the latch until the current word is consumed.
                 */
                if (!isChannelDmaOn(ch) && wasIdle) {
                    requestAudioInterrupt(ch);
                }
                break;
        }
    }

    /* ================================================================
     *  Channel start (DMA enabled)
     *
     *  On the real Amiga, enabling DMA causes:
     *  1. The location counter is loaded from AUDxLC
     *  2. The length counter is loaded from AUDxLEN
     *  3. The first two words are fetched (filling the pipeline)
     *  4. An interrupt fires after the first word pair
     *
     *  We simplify this but must ensure the interrupt fires so the
     *  player routine can set up the next sample block.
     * ================================================================ */
    private void startChannel(int ch) {
        audLenCounter[ch] = audLClen[ch];
        if (audLenCounter[ch] == 0) {
            audLenCounter[ch] = 65536;
        }
        audBytePhase[ch] = 0;
        audDatValid[ch] = false;
        audIncomingIrq[ch] = false;
        audOutput[ch] = 0;
        audOutputWord[ch] = 0;
        audEffPer[ch] = audPer[ch];
        audEffVol[ch] = audVol[ch];
        audPerCounter[ch] = 0;
        audStartupIrqPending[ch] = false;
        audState[ch] = AUD_WAIT_DMA;
        /* Initial DSR: fetch/discard old PT, then load PT from AUDxLC. */
        requestAudioDma(ch, true);
    }

    void acknowledgeInterrupts(int mask) {
        for (int ch = 0; ch < 4; ch++) {
            if ((mask & (INT_AUD0 << ch)) != 0) {
                audIrqPending[ch] = false;
                audIrqDelay[ch] = 0;
            }
        }
    }

    private void requestAudioInterrupt(int ch) {
        if (!audIrqPending[ch]) {
            audIrqPending[ch] = true;
            // One Paula CCK equals two calls to tick().
            audIrqDelay[ch] = 2;
        }
    }

    private void tickAudioInterruptDelays() {
        for (int ch = 0; ch < 4; ch++) {
            if (audIrqDelay[ch] > 0 && --audIrqDelay[ch] == 0) {
                agnus.requestInterrupt(INT_AUD0 << ch);
            }
        }
    }

    /* ================================================================
     *  Paula DR/DSR -> Agnus audio DMA slots
     * ================================================================ */
    private void requestAudioDma(int ch, boolean reloadAfterFetch) {
        if (!isChannelDmaOn(ch)) {
            return;
        }
        audDmaRequest[ch] = true;
        audDmaReload[ch] |= reloadAfterFetch;
    }

    private void serviceAudioDmaSlots() {
        if ((agnus.getDmacon() & Agnus.DMA_MASTER) == 0) {
            return;
        }
        for (int ch = 0; ch < 4; ch++) {
            if (!audDmaSlotRequest[ch] || !isChannelDmaOn(ch)) {
                continue;
            }
            int word = amiga.getGary().readChipDmaWord(audCurPtr[ch]);
            audCurPtr[ch] = (audCurPtr[ch] + 2) & dmaAddressMask;
            if (audDmaSlotReload[ch]) {
                /* DSR changes PT after this slot's memory read. */
                audCurPtr[ch] = audLCptr[ch] & dmaAddressMask;
            }
            audDmaSlotRequest[ch] = false;
            audDmaSlotReload[ch] = false;
            acceptAudioDmaWord(ch, word);
        }
    }

    private void acceptAudioDmaWord(int ch, int word) {
        audDat[ch] = word & 0xFFFF;

        if (audState[ch] == AUD_WAIT_DMA) {
            /* State 1: first word only primes the DMA pipeline. */
            audDatValid[ch] = false;
            requestAudioInterrupt(ch);
            requestAudioDma(ch, audLenCounter[ch] == 1);
            if (audLenCounter[ch] != 1) {
                audLenCounter[ch]--;
            }
            audState[ch] = AUD_STARTUP_SECOND;
            return;
        }

        if (audState[ch] == AUD_STARTUP_SECOND) {
            /* State 5: second transfer is the first audible word (DAT2). */
            audOutputWord[ch] = audDat[ch];
            audDatValid[ch] = false;
            audIncomingIrq[ch] = false;
            audOutput[ch] = signedByte(audOutputWord[ch] >>> 8);
            audBytePhase[ch] = 1;
            audPerCounter[ch] = audEffPer[ch];
            audState[ch] = AUD_PLAY;
            requestAudioDma(ch, audLenCounter[ch] == 1);
            return;
        }

        /* Normal AUDxDAT arrival. LEN/DSR applies to the next request. */
        audDatValid[ch] = true;
        if (audLenCounter[ch] == 1) {
            audLenCounter[ch] = audLClen[ch];
            if (audLenCounter[ch] == 0) {
                audLenCounter[ch] = 65536;
            }
            audIncomingIrq[ch] = true;
        } else {
            audLenCounter[ch]--;
            audIncomingIrq[ch] = false;
        }
    }

    /* ================================================================
     *  Audio tick – called once per CCK (~3.546895 MHz for PAL)
     *
     *  The period counter counts in CCK units.  Each time it expires,
     *  one sample byte is output (alternating hi/lo byte of audDat).
     *  A complete audDat word therefore takes 2 * period CCKs.
     *
     *  Period values below ~124 are not meaningful on real hardware,
     *  but many games use periods like 124, 161, 214, 322, 428 etc.
     *  At period 322, the sample rate is 3546895/322 ? 11017 Hz.
     *  Since each word contains 2 bytes, a new word is needed every
     *  322*2 = 644 CCKs.
     * ================================================================ */
    private void tickAudio() {
        for (int ch = 0; ch < 4; ch++) {
            switch (audState[ch]) {
                case AUD_IDLE:
                    break;

                case AUD_WAIT_DMA:
                    /* Waiting for the first Agnus DMA slot. */
                    break;

                case AUD_STARTUP_SECOND:
                    /* Waiting for the second Agnus DMA slot. */
                    break;

                case AUD_DMA_FETCH:
                    if (--audPerCounter[ch] <= 0) {
                        audPerCounter[ch] = audEffPer[ch];
                        audOutputWord[ch] = audDat[ch];
                        audOutput[ch] = signedByte(audOutputWord[ch] >>> 8);
                        // The fetched word has now entered the output shift
                        // register.  Keeping it marked as pending made the
                        // non-DMA tail path replay the same word once more.
                        audDatValid[ch] = false;
                        audBytePhase[ch] = 1;
                        audState[ch] = AUD_PLAY;
                        if (isChannelDmaOn(ch)) {
                            requestAudioDma(ch, audLenCounter[ch] == 1);
                        }
                    }
                    break;

                case AUD_PLAY:
                    if (--audPerCounter[ch] <= 0) {
                        audPerCounter[ch] = audEffPer[ch];

                        if (audBytePhase[ch] == 0) {
                            /*
                             * Hi byte phase: we need a new data word.
                             * Fetch via DMA if available, otherwise use
                             * whatever was written to AUDxDAT.
                             */
                            if (!audDatValid[ch] && !isChannelDmaOn(ch)) {
                                audState[ch] = AUD_IDLE;
                                audOutput[ch] = 0;
                                break;
                            }
                            if (!audDatValid[ch]) {
                                /* DMA word has not reached its Agnus slot yet. */
                                break;
                            }
                            audOutputWord[ch] = audDat[ch];
                            audOutput[ch] = signedByte(audOutputWord[ch] >>> 8);
                            audBytePhase[ch] = 1;
                            audDatValid[ch] = false;
                            if (audIncomingIrq[ch]) {
                                audIncomingIrq[ch] = false;
                                requestAudioInterrupt(ch);
                            }
                            if (isChannelDmaOn(ch)) {
                                requestAudioDma(ch, audLenCounter[ch] == 1);
                            }
                        } else {
                            /* Lo byte phase */
                            audOutput[ch] = signedByte(audOutputWord[ch]);
                            audBytePhase[ch] = 0;
                            if (!isChannelDmaOn(ch)) {
                                requestAudioInterrupt(ch);
                            }
                        }

                        applyModulation(ch);
                    }
                    break;
            }
        }

        /* ---- Mix and output to SoundPlayer ---- */
        if (player == null) {
            return;
        }

        audioCount += audioAdd;
        if (audioCount >= AmigaMachine.AUDIO_TEST) {
            audioCount -= AmigaMachine.AUDIO_TEST;

            int left = 0;
            int right = 0;

            for (int ch = 0; ch < 4; ch++) {
                int vol = audEffVol[ch];
                if (vol <= 0) {
                    continue;
                }
                if (audState[ch] == AUD_IDLE) {
                    continue;
                }

                /*
                 * audOutput[ch] is a signed byte (-128..+127).
                 * Multiply by volume (0..64) and divide by 64
                 * to get a signed value in roughly -128..+127 range.
                 */
                int sample = (audOutput[ch] * vol) >> 6;

                /* Amiga channel layout: 0,3 = left; 1,2 = right */
                if (ch == 0 || ch == 3) {
                    left += sample;
                } else {
                    right += sample;
                }
            }

            /*
             * Mix two channels per side.  Maximum amplitude per channel
             * is ~128 so two channels can produce up to ~256.
             * We want to map this to unsigned 8-bit (0..255) centered at 128.
             *
             * Divide by 2 to avoid excessive clipping with two channels,
             * then add 128 for unsigned output.
             */
            int outL = 128 + clamp(left >> 1, -128, 127);
            int outR = 128 + clamp(right >> 1, -128, 127);

            player.writeStereo(clamp8(outL), clamp8(outR));
        }
    }

    private boolean isChannelDmaOn(int ch) {
        return audDmaOn[ch];
    }

    /* ================================================================
     *  Audio modulation (period/volume modulation between channels)
     *
     *  ADKCON bits 0-2: volume modulation (ch N modulates ch N+1)
     *  ADKCON bits 4-6: period modulation (ch N modulates ch N+1)
     *
     *  When modulation is active, the modulating channel's output
     *  is suppressed (set to 0).
     * ================================================================ */
    private void applyModulation(int ch) {
        if (ch == 0) {
            return;
        }

        int modCh = ch - 1;

        /* Period modulation */
        if ((adkcon & (1 << (modCh + 4))) != 0) {
            int modPer = audDat[modCh] & 0xFFFF;
            if (modPer == 0) {
                modPer = 1;
            }
            audEffPer[ch] = modPer;
            audOutput[modCh] = 0;
        } else {
            audEffPer[ch] = audPer[ch];
        }

        /* Volume modulation */
        if ((adkcon & (1 << modCh)) != 0) {
            int modVol = (audDat[modCh] >>> 8) & 0x7F;
            if (modVol > 64) {
                modVol = 64;
            }
            audEffVol[ch] = modVol;
            audOutput[modCh] = 0;
        } else {
            audEffVol[ch] = audVol[ch];
        }
    }

    /* ================================================================
     *  Disk DMA
     * ================================================================ */
    private void setDsklen(int value) {
        int old = dsklen;
        dsklen = value & 0xFFFF;
        if (DEBUG_DISK) {
            System.out.printf(
                    "[PAULA] DSKLEN write: $%04X (old=$%04X) DMA=%s WRITE=%s len=%d ARMcount=%d ADKCON=$%04X dsksync=$%04X dskpt=$%06X%n",
                    dsklen,
                    old,
                    (dsklen & 0x8000) != 0 ? "ON" : "off",
                    (dsklen & 0x4000) != 0 ? "WR" : "rd",
                    dsklen & 0x3FFF,
                    diskDmaEnableWrites,
                    adkcon,
                    dsksync,
                    dskpt & dmaAddressMask);
        }
        if ((dsklen & 0x8000) == 0) {
            diskDmaArmed = false;
            diskDmaActive = false;
            diskWordsLeft = 0;
            diskDmaEnableWrites = 0;
            return;
        }
        diskDmaEnableWrites++;
        diskDmaArmed = true;
        if (diskDmaEnableWrites >= 2) {
            startDiskDma();
        }
    }

    private void appendSerialOutput(int value) {
        int ch = value & 0xFF;
        if (ch == 0) {
            return;
        }
        if (serialOutput.length() > 4096) {
            serialOutput.delete(0, 1024);
        }
        serialOutput.append((char) ch);
    }

    private void tickDisk() {
        for (int i = 0; i < floppies.length; i++) {
            floppies[i].tick();
        }

        if (++diskCycleCounter < DISK_WORD_CYCLES) {
            return;
        }
        diskCycleCounter = 0;

        AmigaFloppyDrive floppy = getSelectedFloppy();

        boolean streamActive =
                floppy != null && floppy.isSelected() && floppy.isSpinning() && floppy.hasDisk();

        if (!streamActive) {
            if (diskStreamActive) {
                agnus.clearDiskSyncHardwareInterrupt();
            }
            diskStreamActive = false;
            diskHasSync = false;
            diskSyncSeen = false;
            diskWaitForSync = false;
            diskByteValid = false;
            diskByteHighRead = false;
            diskByteLowRead = false;
            return;
        }
        diskStreamActive = true;

        boolean foundSync = false;

        if (!diskWriteMode) {
            int word = floppy.readNextWord(dsksync, (adkcon & 0x0400) != 0);
            if (floppy.consumeIndexPulse()) {
                amiga.requestDiskIndexInterrupt();
            }
            diskShifter = word & 0xFFFF;
            dskbytr = diskShifter;
            diskByteValid = true;
            diskByteHighRead = false;
            diskByteLowRead = false;

            boolean wordIsSync = (diskShifter == dsksync);
            foundSync = !diskHasSync && wordIsSync;
            diskHasSync = wordIsSync;

            if (foundSync && (adkcon & 0x0400) != 0) {
                if (DEBUG_DISK) {
                    System.out.printf(
                            "[PAULA] DSKSYN IRQ -> Agnus (word=$%04X dsksync=$%04X dmaActive=%s)%n",
                            diskShifter, dsksync, diskDmaActive);
                }
                agnus.requestInterrupt(INT_DSKSYN);
            }
        }

        if (!diskDmaActive || diskWordsLeft <= 0) {
            return;
        }

        int dmaFlags = Agnus.DMA_MASTER | Agnus.DMA_DISK;
        if ((agnus.getDmacon() & dmaFlags) != dmaFlags) {
            return;
        }

        // FIX 5.3: KORREKTE Sync-Behandlung (revertiert/ersetzt FIX 5.2).
        //
        // Echte Hardware (lt. WinUAE disk.c und Amiga HRM):
        //   1. Sync-Detector findet erstes $4489 → DSKSYN-IRQ
        //   2. Bei DMA-Active mit WORDSYNC: dieses Sync-Wort wird NICHT
        //      in den Puffer geschrieben (es ist nur die Erkennungsmarke)
        //   3. ALLE folgenden Worte werden in den Puffer geschrieben,
        //      egal ob sie auch das Sync-Pattern sind oder nicht.
        //      Standard-AmigaDOS-Sektoren haben ZWEI aufeinanderfolgende
        //      $4489 – das zweite IST der erste Eintrag im Puffer.
        //
        // Bug FIX 5.2 hatte zu viel gemacht und das zweite Sync verworfen.
        // Resultat: alle Daten im Puffer um 1 Wort verschoben → Header-
        // Checksum schlägt fehl → Trackdisk re-triggert ewig
        // (genau das Symptom im aktuellen Log).
        //
        // Auch der ursprüngliche FIX 5.2-Hauptpunkt bleibt wichtig:
        // diskSyncSeen muss auch dann gesetzt werden wenn diskDmaDelay
        // noch läuft, damit der erste $4489 nicht durch den Delay-
        // Schluckmechanismus verloren geht.

        if (diskWaitForSync) {
            if (!diskSyncSeen) {
                // wir warten noch auf das erste Sync-Match
                if (foundSync) {
                    diskSyncSeen = true;
                    // Sync-Wort selbst wird VERWORFEN (nicht in Puffer).
                    // Im echten DMA verbraucht der DMA-Controller diesen
                    // Slot mit dem Sync-Match, aber schreibt nichts.
                    return;
                }
                // noch kein Sync – warten
                return;
            }
            // Sync wurde bereits gesehen → ab jetzt normaler Datentransfer
            diskWaitForSync = false;
            // diskSyncSeen bleibt true (resetted nur in startDiskDma)
        }

        if (diskDmaDelay > 0) {
            diskDmaDelay--;
            return;
        }

        if (diskWriteMode) {
            int writeData = amiga.getGary().readChipDmaWord(dskpt);
            dskpt = (dskpt + 2) & dmaAddressMask;
            if (floppy != null) {
                floppy.writeWord(writeData);
                if (floppy.consumeIndexPulse()) {
                    amiga.requestDiskIndexInterrupt();
                }
            }
            diskWordsLeft--;
            diskWordsTransferred++;
            if (diskWordsLeft <= 0) {
                finishDiskDma();
            }
            return;
        }

        if (diskWordsLeft > 0) {
            amiga.getGary().writeChipDmaWord(dskpt, diskShifter);
            dskpt = (dskpt + 2) & dmaAddressMask;
            diskWordsLeft--;
            diskWordsTransferred++;
        }

        if (diskWordsLeft <= 0) {
            finishDiskDma();
        }
    }

    private int readDskbytr() {
        int out = 0;
        if (diskDmaActive) {
            out |= 0x4000;
        }
        if ((dsklen & 0x4000) != 0) {
            out |= 0x2000;
        }
        if (diskHasSync) {
            out |= 0x1000;
        }
        if (diskByteValid) {
            int hpos = agnus.getHpos();
            if (hpos < 114 && !diskByteHighRead) {
                out |= 0x8000 | ((dskbytr >>> 8) & 0xFF);
                diskByteHighRead = true;
            } else if (hpos >= 114 && !diskByteLowRead) {
                out |= 0x8000 | (dskbytr & 0xFF);
                diskByteLowRead = true;
            }
            if (diskByteHighRead && diskByteLowRead) {
                diskByteValid = false;
            }
        }
        return out & 0xFFFF;
    }

    private void startDiskDma() {
        diskDmaStarts++;
        diskDmaActive = true;
        diskDmaArmed = true;
        diskWriteMode = (dsklen & 0x4000) != 0;
        diskWordsLeft = dsklen & 0x3FFF;
        AmigaFloppyDrive selected = getSelectedFloppy();
        lastDiskDmaDrive = selected != null ? selected.getUnitNumber() : -1;
        lastDiskDmaCylinder = selected != null ? selected.getCylinder() : 0;
        lastDiskDmaSide = selected != null ? selected.getSide() : 0;
        lastDiskDmaPointer = dskpt & dmaAddressMask;
        lastDiskDmaLength = diskWordsLeft;
        diskWaitForSync = !diskWriteMode && shouldWaitForDiskSync();
        diskSyncSeen = false;
        /*
         * Do not reset diskHasSync here.  The sync detector follows the
         * rotating serial stream independently of DSKLEN.  In particular,
         * AmigaDOS sectors contain two adjacent $4489 words.  If DMA is
         * armed between them, resetting the detector turns the second word
         * into a false new edge; it is then discarded as the gate-opening
         * sync and the destination buffer starts one word late.  Paula/UAE
         * keep the detector asserted across both adjacent sync words and
         * wait for the next genuine edge instead.
         */
        /*
         * DSKLEN merely arms the DMA. With WORDSYNC, the matching word opens
         * the data gate and the following word can enter Paula's FIFO; there
         * is no additional two-word dead interval. The old synthetic delay
         * made short custom-loader reads finish one word late. Lure (German)
         * then deselected the drive with 1/542 words still outstanding and
         * waited forever for DSKBLK.
         *
         * FIFO latency affects when Chip RAM receives a word, not how many
         * rotating words are discarded. Our compact direct-transfer model
         * therefore starts at the first post-sync word.
         */
        diskDmaDelay = 0;
        if (DEBUG_DISK) {
            System.out.printf(
                    "[PAULA] >>> DMA START: drive=DF%d cyl=%d side=%d %s words=%d ptr=$%06X waitSync=%s dsksync=$%04X selected=%s spinning=%s%n",
                    lastDiskDmaDrive,
                    lastDiskDmaCylinder,
                    lastDiskDmaSide,
                    diskWriteMode ? "WRITE" : "READ",
                    diskWordsLeft,
                    lastDiskDmaPointer,
                    diskWaitForSync,
                    dsksync,
                    selected != null && selected.isSelected(),
                    selected != null && selected.isSpinning());
        }
        if (diskWordsLeft == 0) {
            finishDiskDma();
        }
    }

    private void finishDiskDma() {
        boolean wasWrite = diskWriteMode;
        AmigaFloppyDrive floppy =
                (lastDiskDmaDrive >= 0 && lastDiskDmaDrive < floppies.length)
                        ? floppies[lastDiskDmaDrive]
                        : getSelectedFloppy();
        if (floppy != null) {
            floppy.flushTrack();
        }
        if (wasWrite && floppy != null) {
            floppy.saveDisk();
        }
        diskWriteMode = false;
        if (DEBUG_DISK) {
            System.out.printf(
                    "[PAULA] <<< DMA DONE: words transferred=%d remaining=%d -> INT_DSKBLK%n",
                    diskWordsTransferred, diskWordsLeft);
        }
        diskDmaArmed = false;
        diskDmaActive = false;
        diskWordsLeft = 0;
        diskDmaEnableWrites = 0;
        agnus.requestInterrupt(INT_DSKBLK);
    }

    private boolean shouldWaitForDiskSync() {
        // FIX 5.1: KRITISCHER BUG behoben.
        //
        // Das alte Verhalten hatte eine hardcodierte Whitelist von
        // Sync-Patterns (0x4489, 0x8914, 0x4124). Damit funktionierte
        // disk-sync NUR für Standard-Amiga-DOS-formatierte Disketten.
        //
        // Echte Hardware-Semantik: Wenn ADKCON.WORDSYNC (Bit 0x0400)
        // gesetzt ist, wartet der Disk-DMA IMMER auf das in DSKSYNC
        // konfigurierte Pattern – egal welcher Wert.
        //
        // Symptom des alten Bugs: Spiele und Demos mit Custom-Sync
        // (typisch bei Copy-Protection: Rob Northen, Pumpkin Loader,
        // viele Cracker-Intros, Heavy-Metal-Demo etc.) bekamen sofort
        // Garbage gelesen statt auf ihr Custom-Sync-Pattern zu warten.
        // Der Trackloader interpretierte das als "leeres MFM" und
        // hing in einer Retry-Schleife → "Disk lädt sich tot".
        return (adkcon & 0x0400) != 0;
    }

    void afterStateRestore() {
        dmaAddressMask = amiga.getGary().getChipDmaAddressMask();
        reconcileAudioDmaAfterStateRestore();

        diskStreamActive = hasReadableDiskStream();
        if (diskStreamActive) {
            return;
        }

        diskHasSync = false;
        diskSyncSeen = false;
        diskWaitForSync = false;
        diskByteValid = false;
        diskByteHighRead = false;
        diskByteLowRead = false;
        agnus.clearDiskSyncHardwareInterrupt();
    }

    private void reconcileAudioDmaAfterStateRestore() {
        int dmacon = agnus.getDmacon();
        boolean master = (dmacon & Agnus.DMA_MASTER) != 0;

        for (int ch = 0; ch < 4; ch++) {
            boolean enabled = master && (dmacon & (Agnus.DMA_AUDIO0 << ch)) != 0;
            audDmaOn[ch] = enabled;

            if (!enabled) {
                audState[ch] = AUD_IDLE;
                audOutput[ch] = 0;
                audDatValid[ch] = false;
                audStartupIrqPending[ch] = false;
                continue;
            }

            if (audPer[ch] <= 0) {
                audPer[ch] = 65536;
            }
            if (audEffPer[ch] <= 0) {
                audEffPer[ch] = audPer[ch];
            }
            if (audEffVol[ch] < 0 || audEffVol[ch] > 64) {
                audEffVol[ch] = Math.max(0, Math.min(64, audVol[ch]));
            }

            if (audState[ch] == AUD_IDLE) {
                startChannel(ch);
            } else if (audPerCounter[ch] <= 0) {
                audPerCounter[ch] = audEffPer[ch];
            }
        }
    }

    boolean isDiskSyncInterruptSourceActive() {
        return !diskWriteMode && hasReadableDiskStream();
    }

    private boolean hasReadableDiskStream() {
        AmigaFloppyDrive floppy = getSelectedFloppy();
        return floppy != null && floppy.isSelected() && floppy.isSpinning() && floppy.hasDisk();
    }

    /* ================================================================
     *  Utility
     * ================================================================ */
    private int setClear(int current, int value) {
        int mask = value & 0x7FFF;
        return (value & 0x8000) != 0 ? (current | mask) : (current & ~mask);
    }

    private static int signedByte(int v) {
        return (byte) v;
    }

    private static int clamp8(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    private static int clamp(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }

    private AmigaJoystick joystick;

    void setJoystick(AmigaJoystick j) {
        this.joystick = j;
    }
}
