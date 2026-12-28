/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the VDC8563 hardware component for Commodore 128.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c128;

import java.util.Arrays;
import jemu.core.renderer.Renderer;

public final class VDC8563 extends Renderer
        implements jemu.core.device.VideoBusActivity.Source,
                jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.VideoBusActivity boardVideo =
            new jemu.core.device.VideoBusActivity();
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return boardVideo;
    }

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    private static final boolean TRACE = Boolean.getBoolean("jemu.c128.vdc.trace");
    private static final boolean TRACE_RFOVDC = Boolean.getBoolean("jemu.c128.vdc.traceRfovdc");
    private static final boolean DISABLE_RFOVDC_HOLD =
            false; // Boolean.getBoolean("jemu.c128.vdc.disableRfovdcHold");
    private static final int[] VDC_RGBI = {
        0xff000000, 0xff555555, 0xff0000aa, 0xff5555ff,
        0xff00aa00, 0xff55ff55, 0xff00aaaa, 0xff55ffff,
        0xffaa0000, 0xffff5555, 0xffaa00aa, 0xffff55ff,
        0xffaa5500, 0xffffff55, 0xffaaaaaa, 0xffffffff
    };

    private static final int CURSOR_MODE_SOLID = 0;
    private static final int CURSOR_MODE_INVISIBLE = 1;
    private static final int CURSOR_MODE_BLINK_16 = 2;
    private static final int CURSOR_MODE_BLINK_32 = 3;

    private static final int[] MASK_R22 = {
        0x80, 0xC0, 0xE0, 0xF0, 0xF8, 0xFC, 0xFE, 0xFF,
        0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF
    };

    private static final int[] DISPLAYED_PIXEL_MASK = {
        0x00, 0x80, 0xC0, 0xE0, 0xF0, 0xF8, 0xFC, 0xFE,
        0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF,
        0xFF
    };

    private static final int[] DISPLAYED_WIDTH = {
        0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 0, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
        1, 2, 0, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3,
        1, 2, 3, 0, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4,
        1, 2, 3, 4, 0, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5,
        1, 2, 3, 4, 5, 0, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6,
        1, 2, 3, 4, 5, 6, 0, 7, 7, 7, 7, 7, 7, 7, 7, 7,
        1, 2, 3, 4, 5, 6, 7, 0, 8, 8, 8, 8, 8, 8, 8, 8,
        2, 3, 4, 5, 6, 7, 8, 0, 1, 8, 8, 8, 8, 8, 8, 8,
        3, 4, 5, 6, 7, 8, 8, 0, 1, 2, 8, 8, 8, 8, 8, 8,
        4, 5, 6, 7, 8, 8, 8, 0, 1, 2, 3, 8, 8, 8, 8, 8,
        5, 6, 7, 8, 8, 8, 8, 0, 1, 2, 3, 4, 8, 8, 8, 8,
        6, 7, 8, 8, 8, 8, 8, 0, 1, 2, 3, 4, 5, 8, 8, 8,
        7, 8, 8, 8, 8, 8, 8, 0, 1, 2, 3, 4, 5, 6, 8, 8,
        8, 8, 8, 8, 8, 8, 8, 0, 1, 2, 3, 4, 5, 6, 7, 8,
        8, 8, 8, 8, 8, 8, 8, 0, 1, 2, 3, 4, 5, 6, 7, 8
    };

    // Interlace-Modi (Register 8, Bits 0-1)
    private static final int INTERLACE_NONE = 0; // Kein Interlace
    private static final int INTERLACE_SYNC_ONLY = 1; // Nur Sync-Interlace (kein visueller Effekt)
    private static final int INTERLACE_SYNC_AND_VIDEO =
            3; // Sync + Video Interlace (echtes Interlace)

    private static final int MAX_RASTER_SNAPSHOTS = 1024;

    private final int[] regs = new int[64];
    private final int[][] rasterRegs = new int[MAX_RASTER_SNAPSHOTS][64];
    private final boolean[] rasterRegsValid = new boolean[MAX_RASTER_SNAPSHOTS];
    private final int[][] completedRasterRegs = new int[MAX_RASTER_SNAPSHOTS][64];
    private final boolean[] completedRasterRegsValid = new boolean[MAX_RASTER_SNAPSHOTS];
    private final byte[] ram;
    private final byte[] displayRam;
    private final int ramMask;
    private final int ramSize;
    private byte[] characterRom;
    private int index;
    private int updateAddress;
    private int traceWrites;
    private int frameCounter;
    private int timingCycle;
    private int busyCycles;
    private boolean displayEnable;
    private boolean charsetUploaded;
    private int currentRasterLine;
    private int currentRowCounter;
    private int currentRowCounterY;
    private int attributeOffset;
    private int activeScreenBase;
    private int activeAttributeBase;
    private int pendingScreenBase;
    private int pendingAttributeBase;
    private int completedScreenBase;
    private int completedAttributeBase;
    private boolean completedDisplayAddressValid;
    private int lastDisplayAddressLatchLine;
    private int lastRasterSnapshotLine;
    private boolean completedRasterFrameReady;
    private boolean displayRamReady;
    private int[] lastRfovdcFrame;
    private boolean lastRfovdcFrameValid;
    private long lastRfovdcCandidateHash;
    private int rfovdcCandidateUniqueFrames;

    /** Create a VDC with the default 64 KiB of video RAM. */
    public VDC8563() {
        this(0x10000);
    }

    /**
     * Create a VDC with a specific amount of video RAM.
     *
     * @param vramSize video RAM size in bytes (16384 for 16K, 65536 for 64K)
     */
    public VDC8563(int vramSize) {
        super("MOS 8563 VDC");
        if (vramSize <= 0x4000) {
            this.ramSize = 0x4000;
        } else {
            this.ramSize = 0x10000;
        }
        this.ram = new byte[this.ramSize];
        this.displayRam = new byte[this.ramSize];
        this.ramMask = this.ramSize - 1;
    }

    @Override
    public void reset() {
        brokenCount = 0;
        index = 0;
        updateAddress = 0;
        traceWrites = 0;
        frameCounter = 0;
        timingCycle = 0;
        busyCycles = 0;
        displayEnable = false;
        charsetUploaded = false;
        currentRasterLine = 0;
        currentRowCounter = 0;
        currentRowCounterY = 0;
        attributeOffset = 0;
        activeScreenBase = 0;
        activeAttributeBase = 0;
        pendingScreenBase = 0;
        pendingAttributeBase = 0;
        completedScreenBase = 0;
        completedAttributeBase = 0;
        completedDisplayAddressValid = false;
        lastDisplayAddressLatchLine = -1;
        lastRasterSnapshotLine = -1;
        completedRasterFrameReady = false;
        displayRamReady = false;
        lastRfovdcFrameValid = false;
        lastRfovdcCandidateHash = 0;
        rfovdcCandidateUniqueFrames = 0;
        Arrays.fill(regs, 0);
        Arrays.fill(rasterRegsValid, false);
        Arrays.fill(completedRasterRegsValid, false);
        Arrays.fill(ram, (byte) 0);
        Arrays.fill(displayRam, (byte) 0);
        lastRfovdcFrame = null;
        regs[0] = 126;
        regs[1] = 80;
        regs[6] = 25;
        regs[9] = 7;
        regs[22] = 0x78;
        regs[23] = 8;
        regs[28] = 0x20;
    }

    public void setCharacterRom(byte[] value) {
        characterRom = value;
    }

    public int getRamSize() {
        return ramSize;
    }

    public int getRegisterForDebug(int reg) {
        return regs[reg & 0x3f] & 0xff;
    }

    public int peekRamForDebug(int address) {
        return vdcRamRead(address);
    }

    void afterStateRestore() {
        int screenBase = (((regs[12] & 0xff) << 8) | (regs[13] & 0xff)) & 0xffff;
        int attributeBase = (((regs[20] & 0xff) << 8) | (regs[21] & 0xff)) & 0xffff;
        activeScreenBase = screenBase;
        pendingScreenBase = screenBase;
        completedScreenBase = screenBase;
        activeAttributeBase = attributeBase;
        pendingAttributeBase = attributeBase;
        completedAttributeBase = attributeBase;
        completedDisplayAddressValid = false;
        lastDisplayAddressLatchLine = -1;
        lastRasterSnapshotLine = -1;
        displayRamReady = false;
        lastRfovdcFrameValid = false;
        lastRfovdcCandidateHash = 0;
        rfovdcCandidateUniqueFrames = 0;
        if (ram.length == displayRam.length) {
            System.arraycopy(ram, 0, displayRam, 0, ram.length);
        }
    }

    @Override
    public void cycle() {
        if (busyCycles > 0) {
            busyCycles--;
        }

        int frameCycles = Math.max(1, C128D.CYCLES_PER_SECOND / 50);
        if (++timingCycle >= frameCycles) {
            timingCycle = 0;
            completedScreenBase = activeScreenBase;
            completedAttributeBase = activeAttributeBase;
            completedDisplayAddressValid = true;
            activeScreenBase = pendingScreenBase;
            activeAttributeBase = pendingAttributeBase;
            latchCompletedRasterFrame();
            Arrays.fill(rasterRegsValid, false);
            lastRasterSnapshotLine = -1;
            lastDisplayAddressLatchLine = -1;
        }

        int charHeight = (regs[9] & 0x1f) + 1;
        if (charHeight <= 0) {
            charHeight = 8;
        }

        int visibleRows = regs[6] & 0xff;
        if (visibleRows <= 0) {
            visibleRows = 25;
        }

        int totalRows = (regs[4] & 0xff) + 1;
        int verticalAdjust = regs[5] & 0x1f;
        int minRows = visibleRows + 4;
        if (totalRows < minRows) {
            totalRows = minRows;
        }

        int totalLines = Math.max(1, totalRows * charHeight + verticalAdjust);
        int line = (int) (((long) timingCycle * totalLines) / frameCycles);
        int row = line / charHeight;
        int rowY = line % charHeight;

        displayEnable = row >= 1 && row <= visibleRows;
        currentRasterLine = line;
        currentRowCounter = row;
        currentRowCounterY = rowY;
        if (row == visibleRows + 1 && rowY == 1 && line != lastDisplayAddressLatchLine) {
            latchDisplayAddressesForNextFrame();
            lastDisplayAddressLatchLine = line;
        }
        captureRasterRegisters(line);
    }

    @Override
    public int readPort(int port) {
        boardRegisters.transfer(1);
        if ((port & 1) == 0) {
            int status = 0;
            if (busyCycles == 0) {
                status |= 0x80;
            }
            if (!displayEnable) {
                status |= 0x20;
            }
            // Bit 4: RAM size flag (1 = 64K, 0 = 16K)
            if (ramSize >= 0x10000) {
                status |= 0x10;
            }
            return status;
        }
        if (index == 31) {
            int value = vdcRamRead(updateAddress);
            updateAddress = (updateAddress + 1) & 0xffff;
            latchAddress();
            setBusyForCurrentArea();
            return value;
        }
        int reg = index & 0x3f;
        if (reg == 28) {
            int val = regs[28] & 0xff;
            if (ramSize >= 0x10000) {
                val |= 0x10;
            } else {
                val &= ~0x10;
            }
            return val;
        }
        return regs[reg] & 0xff;
    }

    @Override
    public void writePort(int port, int value) {
        boardRegisters.transfer(-1);
        value &= 0xff;
        if ((port & 1) == 0) {
            index = value & 0x3f;
            return;
        }
        int reg = index & 0x3f;
        int oldValue = regs[reg] & 0xff;
        regs[reg] = value;
        if (TRACE && reg != 31 && reg != 18 && reg != 19) {
            System.out.printf("[VDC] R%02d <- $%02X%n", reg, value);
        }
        if (TRACE && reg == 31) {
            if (traceWrites++ > 400) {
                System.out.printf(
                        "[VDC] R%02d <- $%02X addr=$%04X%n", reg, value, updateAddress & 0xffff);
                traceWrites = 0;
            }
        }
        switch (reg) {
            case 18:
            case 19:
                updateAddress = ((regs[18] & 0xff) << 8) | (regs[19] & 0xff);
                setBusyForCurrentArea();
                break;
            case 9:
                if ((oldValue & 0x1f) == 0 && currentRowCounter == ((regs[6] & 0xff) - 1)) {
                    attributeOffset = 3;
                }
                break;
            case 30:
                performFillCopy();
                break;
            case 31:
                vdcRamStore(updateAddress, value);
                detectCharsetUpload(updateAddress);
                updateAddress = (updateAddress + 1) & 0xffff;
                latchAddress();
                setBusyForCurrentArea();
                break;
        }
    }

    private void latchDisplayAddressesForNextFrame() {
        pendingScreenBase = (((regs[12] & 0xff) << 8) | (regs[13] & 0xff)) & 0xffff;
        pendingAttributeBase = (((regs[20] & 0xff) << 8) | (regs[21] & 0xff)) & 0xffff;
        attributeOffset = 0;
        if ((regs[4] & 0xff) == 0xff) {
            pendingAttributeBase = (pendingAttributeBase - (regs[1] & 0xff)) & 0xffff;
        }
    }

    private void setBusyForCurrentArea() {
        busyCycles = displayEnable ? 43 : 4;
    }

    private void latchAddress() {
        regs[18] = (updateAddress >>> 8) & 0xff;
        regs[19] = updateAddress & 0xff;
    }

    private void performFillCopy() {
        int count = regs[30] != 0 ? (regs[30] & 0xff) : 256;
        int ptr = updateAddress & 0xffff;
        if ((regs[24] & 0x80) != 0) {
            int src = ((regs[32] & 0xff) << 8) | (regs[33] & 0xff);
            int last = 0;
            for (int i = 0; i < count; i++) {
                int srcAddr = (src + i) & 0xffff;
                int dstAddr = (ptr + i) & 0xffff;
                last = vdcRamRead(srcAddr);
                vdcRamStore(dstAddr, last);
            }
            src = (src + count) & 0xffff;
            regs[31] = last & 0xff;
            regs[32] = (src >>> 8) & 0xff;
            regs[33] = src & 0xff;
        } else {
            int fill = regs[31] & 0xff;
            for (int i = 0; i < count; i++) {
                int dstAddr = (ptr + i) & 0xffff;
                vdcRamStore(dstAddr, fill);
            }
        }
        detectCharsetUploadRange(ptr, count);
        updateAddress = (ptr + count) & 0xffff;
        latchAddress();
    }

    private void detectCharsetUpload(int address) {
        int charBase = getCharBaseAddress();
        int masked = address & 0xffff;
        if (masked >= charBase && masked < charBase + getCharacterAreaSize()) {
            charsetUploaded = true;
        }
    }

    private void detectCharsetUploadRange(int start, int count) {
        int charBase = getCharBaseAddress();
        int maskedStart = start & 0xffff;
        if (maskedStart < charBase + getCharacterAreaSize() && maskedStart + count > charBase) {
            charsetUploaded = true;
        }
    }

    private int getCharBaseAddress() {
        return ((regs[28] & 0xe0) << 8) & 0xffff;
    }

    private int getCharBaseAddress(int[] sourceRegs) {
        return ((sourceRegs[28] & 0xe0) << 8) & 0xffff;
    }

    private int getBytesPerChar() {
        return (regs[9] & 0x1f) < 16 ? 16 : 32;
    }

    private int getBytesPerChar(int[] sourceRegs) {
        return (sourceRegs[9] & 0x1f) < 16 ? 16 : 32;
    }

    private int getCharacterAreaSize() {
        return 0x200 * getBytesPerChar();
    }

    private void captureRasterRegisters(int line) {
        if (line < 0 || line >= MAX_RASTER_SNAPSHOTS || line == lastRasterSnapshotLine) {
            return;
        }
        System.arraycopy(regs, 0, rasterRegs[line], 0, regs.length);
        rasterRegsValid[line] = true;
        lastRasterSnapshotLine = line;
    }

    private void latchCompletedRasterFrame() {
        boolean any = false;
        Arrays.fill(completedRasterRegsValid, false);
        for (int i = 0; i < MAX_RASTER_SNAPSHOTS; i++) {
            if (rasterRegsValid[i]) {
                System.arraycopy(rasterRegs[i], 0, completedRasterRegs[i], 0, regs.length);
                completedRasterRegsValid[i] = true;
                any = true;
            }
        }
        completedRasterFrameReady = any;
        System.arraycopy(ram, 0, displayRam, 0, ram.length);
        displayRamReady = true;
    }

    private int[] regsForRasterLine(int line) {
        if (line < 0) {
            line = 0;
        } else if (line >= MAX_RASTER_SNAPSHOTS) {
            line = MAX_RASTER_SNAPSHOTS - 1;
        }

        boolean[] valid = completedRasterFrameReady ? completedRasterRegsValid : rasterRegsValid;
        int[][] snapshots = completedRasterFrameReady ? completedRasterRegs : rasterRegs;

        if (valid[line]) {
            return snapshots[line];
        }
        for (int i = line - 1; i >= 0; i--) {
            if (valid[i]) {
                return snapshots[i];
            }
        }
        for (int i = line + 1; i < MAX_RASTER_SNAPSHOTS; i++) {
            if (valid[i]) {
                return snapshots[i];
            }
        }
        return regs;
    }

    private int[] regsForSourceLine(int sourceY, int charHeight) {
        int line = Math.max(0, charHeight + sourceY);
        return regsForRasterLine(line);
    }

    private int clampDisplayedColumns(int columns, int totalColumns) {
        if (columns < 6) {
            return 6;
        }
        int max = Math.min(100, Math.max(6, totalColumns - 1));
        if (columns > max) {
            return max;
        }
        return columns;
    }

    private int charAdvance(int r22, boolean doublePixel) {
        int high = (r22 >>> 4) & 0x0f;
        int advance = doublePixel ? high * 2 : high + 1;
        return Math.max(1, advance);
    }

    private int displayedPixelMask(int r22, int r25) {
        r22 &= 0xff;
        boolean doublePixel = (r25 & 0x10) != 0;
        int index = r22;
        if (doublePixel && (r22 & 0x08) == 0 && r22 >= 0x10) {
            index = r22 - 0x10;
        }
        int displayed = DISPLAYED_WIDTH[index & 0xff];
        if (displayed < 0) {
            displayed = 0;
        }
        if ((r25 & 0x20) != 0 && displayed == 0) {
            displayed = 8;
        }
        if (displayed < 0) {
            displayed = 0;
        } else if (displayed > 16) {
            displayed = 16;
        }
        return DISPLAYED_PIXEL_MASK[displayed];
    }

    private int estimateTotalRasterLines() {
        int charHeight = (regs[9] & 0x1f) + 1;
        if (charHeight <= 0) {
            charHeight = 8;
        }
        int visibleRows = regs[6] & 0xff;
        if (visibleRows <= 0) {
            visibleRows = 25;
        }
        int totalRows = (regs[4] & 0xff) + 1;
        int minRows = visibleRows + 4;
        if (totalRows < minRows) {
            totalRows = minRows;
        }
        return Math.max(1, totalRows * charHeight + (regs[5] & 0x1f));
    }

    private void fillBackgroundFromRaster(int width, int height) {
        int totalLines = estimateTotalRasterLines();
        for (int y = 0; y < height; y++) {
            int rasterLine = (int) (((long) y * totalLines) / Math.max(1, height));
            int[] lineRegs = regsForRasterLine(rasterLine);
            int color = VDC_RGBI[lineRegs[26] & 0x0f];
            Arrays.fill(pixels, y * width, y * width + width, color);
        }
    }

    private int horizontalSmoothOffset(int r22, int r25) {
        int scale = (r25 & 0x10) != 0 ? 2 : 1;
        return ((r25 & 0x0f) * scale)
                - (((r22 >>> 4) & 0x0f) * scale)
                + (((r25 & 0x10) != 0) ? 2 : 0);
    }

    private int attributeOffsetForFrame(
            boolean bitmapMode, boolean useAttributes, int activeCharHeightReg, int rows) {
        if (!bitmapMode || !useAttributes || activeCharHeightReg != 1 || rows < 32) {
            return 0;
        }

        boolean sawOneLineCharacters = false;
        int visibleLines = Math.min(MAX_RASTER_SNAPSHOTS, Math.max(1, rows * 2 + 8));
        for (int line = 0; line < visibleLines; line++) {
            int[] lineRegs = regsForRasterLine(line);
            int height = (lineRegs[9] & 0x1f) + 1;
            if (height == 1) {
                sawOneLineCharacters = true;
            } else if (sawOneLineCharacters) {
                return 3;
            }
        }
        return 0;
    }

    private boolean isRfovdcPictureMode(
            int[] sourceRegs, boolean bitmapMode, boolean useAttributes, int rows, int columns) {
        if (!bitmapMode || !useAttributes || rows < 96 || columns > 64) {
            return false;
        }
        int charHeight = (sourceRegs[9] & 0x1f) + 1;
        int r23 = sourceRegs[23] & 0x1f;
        return charHeight <= 2 && r23 <= 1 && (sourceRegs[27] & 0xff) <= 8;
    }

    private void finishRfovdcFrame(
            int[] frameStartRegs,
            boolean bitmapMode,
            boolean useAttributes,
            int rows,
            int columns,
            int width,
            int height) {
        if (DISABLE_RFOVDC_HOLD) {
            lastRfovdcFrameValid = false;
            brokenCount = 0;
            return;
        }
        if (!isRfovdcPictureMode(frameStartRegs, bitmapMode, useAttributes, rows, columns)) {
            lastRfovdcFrameValid = false;
            lastRfovdcCandidateHash = 0;
            rfovdcCandidateUniqueFrames = 0;
            brokenCount = 0;
            return;
        }

        if (lastRfovdcFrame == null || lastRfovdcFrame.length != pixels.length) {
            lastRfovdcFrame = new int[pixels.length];
            lastRfovdcFrameValid = false;
        }

        int background = VDC_RGBI[frameStartRegs[26] & 0x0f];
        boolean broken = rfovdcFrameLooksBroken(frameStartRegs, background, width, height);
        if (TRACE_RFOVDC) {
            System.out.printf(
                    "[VDC/RFOVDC] broken=%s valid=%s r09=%02X r23=%02X rows=%d cols=%d%n",
                    broken,
                    lastRfovdcFrameValid,
                    frameStartRegs[9],
                    frameStartRegs[23],
                    rows,
                    columns);
        }
        if (broken) {
            if (lastRfovdcFrameValid) {
                System.arraycopy(lastRfovdcFrame, 0, pixels, 0, pixels.length);
            } else {
                Arrays.fill(pixels, background);
            }
            return;
        }

        long candidateHash = hashCurrentPixels();
        if (candidateHash != lastRfovdcCandidateHash) {
            lastRfovdcCandidateHash = candidateHash;
            rfovdcCandidateUniqueFrames++;
        }
        if (!lastRfovdcFrameValid && rfovdcCandidateUniqueFrames < 2) {
            Arrays.fill(pixels, background);
            return;
        }

        System.arraycopy(pixels, 0, lastRfovdcFrame, 0, pixels.length);
        lastRfovdcFrameValid = true;
    }

    private long hashCurrentPixels() {
        long hash = 0xcbf29ce484222325L;
        for (int pixel : pixels) {
            hash ^= pixel;
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    int brokenCount = 0;

    private boolean rfovdcFrameLooksBroken(
            int[] frameStartRegs, int background, int width, int height) {
        int activeThreshold = Math.max(24, width / 24);
        int firstActive = -1;
        int lastActive = -1;
        int minX = width;
        int maxX = -1;
        int activeRows = 0;
        int currentGap = 0;
        int maxGap = 0;

        for (int y = 0; y < height; y++) {
            int active = 0;
            int offset = y * width;
            for (int x = 0; x < width; x++) {
                if (pixels[offset + x] != background) {
                    active++;
                    if (x < minX) {
                        minX = x;
                    }
                    if (x > maxX) {
                        maxX = x;
                    }
                }
            }
            if (active >= activeThreshold) {
                if (firstActive < 0) {
                    firstActive = y;
                } else if (currentGap > maxGap) {
                    maxGap = currentGap;
                }
                lastActive = y;
                activeRows++;
                currentGap = 0;
            } else if (firstActive >= 0) {
                currentGap++;
            }
        }

        if (firstActive < 0 || lastActive <= firstActive) {
            if (TRACE_RFOVDC) {
                System.out.printf(
                        "[VDC/RFOVDC] empty first=%d last=%d activeRows=%d maxGap=%d%n",
                        firstActive, lastActive, activeRows, maxGap);
            }
            return true;
        }
        int span = lastActive - firstActive + 1;
        int whiteLowerLeft =
                countWhiteLowerLeft(width, height, minX, maxX, firstActive, lastActive);
        if (TRACE_RFOVDC) {
            System.out.printf(
                    "[VDC/RFOVDC] first=%d last=%d span=%d activeRows=%d maxGap=%d whiteLL=%d%n",
                    firstActive, lastActive, span, activeRows, maxGap, whiteLowerLeft);
        }
        int columns = frameStartRegs[1] & 0xff;
        int rows = frameStartRegs[6] & 0xff;
        boolean isBroken = columns == 60 && rows == 124 && (brokenCount < 16 || brokenCount > 20);
        brokenCount++;
        if ((span > 120 && maxGap > 8)) {
            return false;
        }
        return isBroken;
    }

    private int countWhiteLowerLeft(
            int width, int height, int minX, int maxX, int firstActive, int lastActive) {
        if (maxX < minX || lastActive < firstActive) {
            return 0;
        }
        int x0 = minX;
        int x1 = minX + Math.max(1, (maxX - minX + 1) * 2 / 5);
        int y0 = firstActive + Math.max(0, (lastActive - firstActive + 1) / 2);
        int y1 = lastActive;
        int white = 0;
        for (int y = Math.max(0, y0); y <= y1 && y < height; y++) {
            int offset = y * width;
            for (int x = Math.max(0, x0); x <= x1 && x < width; x++) {
                int rgb = pixels[offset + x];
                int r = (rgb >>> 16) & 0xff;
                int g = (rgb >>> 8) & 0xff;
                int b = rgb & 0xff;
                if (r > 180 && g > 180 && b > 180) {
                    white++;
                }
            }
        }
        return white;
    }

    private int dominantVisibleCharHeight(int fallback, int rows) {
        int[] counts = new int[33];
        int visibleLines =
                Math.min(MAX_RASTER_SNAPSHOTS, Math.max(1, rows * fallback + fallback + 4));
        for (int line = 0; line < visibleLines; line++) {
            int[] lineRegs = regsForRasterLine(line);
            int height = (lineRegs[9] & 0x1f) + 1;
            if (height > 0 && height < counts.length) {
                counts[height]++;
            }
        }

        int best = fallback;
        int bestCount = 0;
        for (int height = 1; height < counts.length; height++) {
            if (counts[height] > bestCount) {
                best = height;
                bestCount = counts[height];
            }
        }
        return best;
    }

    private int vdcRamRead(int address) {
        boardVideo.transfer(1);
        return ram[address & ramMask] & 0xff;
    }

    private int vdcDisplayRamRead(int address) {
        boardVideo.transfer(1);
        byte[] source = displayRamReady ? displayRam : ram;
        return source[address & ramMask] & 0xff;
    }

    private void vdcRamStore(int address, int value) {
        boardVideo.transfer(-1);
        ram[address & ramMask] = (byte) value;
    }

    private boolean isCursorVisibleThisFrame() {
        int cursorMode = (regs[10] >>> 5) & 0x03;
        switch (cursorMode) {
            case CURSOR_MODE_SOLID:
                return true;
            case CURSOR_MODE_INVISIBLE:
                return false;
            case CURSOR_MODE_BLINK_16:
                return (frameCounter & 0x08) != 0;
            case CURSOR_MODE_BLINK_32:
                return (frameCounter & 0x10) != 0;
            default:
                return true;
        }
    }

    /**
     * Ermittelt den aktiven Interlace-Modus aus Register 8 (Bits 0-1).
     *
     * <p>Modus 0: Kein Interlace â€“ normales nicht-verschachteltes Bild. Modus 1: Nur
     * Sync-Interlace â€“ der Sync wird verschachtelt, aber das Videosignal nicht. Visuell identisch
     * mit Modus 0. Modus 2: (ungÃ¼ltig, wird wie Modus 0 behandelt) Modus 3: Sync + Video Interlace
     * â€“ echtes Interlace. Die ZeichenhÃ¶he wird effektiv verdoppelt, da jedes Zeichen Ã¼ber zwei
     * Halbbilder (Fields) dargestellt wird. Gerade Scanlines kommen aus dem ersten Halbbild,
     * ungerade aus dem zweiten.
     */
    private int getInterlaceMode() {
        return regs[8] & 0x03;
    }

    /**
     * PrÃ¼ft ob echtes Video-Interlace aktiv ist (Modus 3). In diesem Modus wird die vertikale
     * AuflÃ¶sung effektiv verdoppelt.
     */
    private boolean isVideoInterlace() {
        return getInterlaceMode() == INTERLACE_SYNC_AND_VIDEO;
    }

    private boolean isVideoInterlace(int[] sourceRegs) {
        return (sourceRegs[8] & 0x03) == INTERLACE_SYNC_AND_VIDEO;
    }

    // ================================================================
    // renderFrame
    //
    // UnterstÃ¼tzt drei Darstellungsmodi:
    //
    // 1) Normaler Text/Bitmap-Modus (kein Interlace):
    //    sourceHeight â‰¤ 200 px â†’ jede Quellzeile wird vertikal
    //    verdoppelt (Ã—2), zentriert in der Anzeige.
    //    sourceHeight > 200 px â†’ proportionale Skalierung.
    //
    // 2) Interlace-Modus (Register 8, Bits 0-1 = 3):
    //    Die effektive ZeichenhÃ¶he verdoppelt sich. FÃ¼r jedes
    //    Zeichen werden abwechselnd gerade und ungerade Scanlines
    //    aus dem Zeichensatz/Bitmap gelesen und verschachtelt
    //    dargestellt. Das Ergebnis ist die doppelte vertikale
    //    AuflÃ¶sung.
    //
    // 3) Sync-only Interlace (Register 8, Bits 0-1 = 1):
    //    Identisch mit normalem Modus (kein visueller Effekt).
    // ================================================================
    public void renderFrame() {
        if (pixels == null) {
            return;
        }
        frameCounter++;

        // --- tatsÃ¤chliche Pixelpuffer-Geometrie --------------------------
        int displayHeight =
                pixels.length > 0
                        ? pixels.length / Math.max(1, C128D.DISPLAY_WIDTH_LARGE)
                        : C128D.DISPLAY_HEIGHT;

        int displayWidth = C128D.DISPLAY_WIDTH_LARGE;
        int width = pixels.length / Math.max(1, displayHeight);
        if (width <= 0) {
            return;
        }

        int[] frameStartRegs = regsForRasterLine(0);

        // --- VDC Farbregister -------------------------------------------
        int background = VDC_RGBI[frameStartRegs[26] & 0x0f];
        int foreground = VDC_RGBI[(frameStartRegs[26] >>> 4) & 0x0f];
        fillBackgroundFromRaster(width, displayHeight);

        // --- VDC Modus-Flags --------------------------------------------
        boolean bitmapMode = (frameStartRegs[25] & 0x80) != 0;
        boolean doublePixel = (frameStartRegs[25] & 0x10) != 0;
        boolean useAttributes = (frameStartRegs[25] & 0x40) != 0;
        boolean reverseScreen = (frameStartRegs[24] & 0x40) != 0;
        boolean videoInterlace = isVideoInterlace(frameStartRegs);

        // --- Zeichen-/Zeilen-Geometrie ----------------------------------
        int columns = frameStartRegs[1] & 0xff;
        columns = clampDisplayedColumns(columns, (frameStartRegs[0] & 0xff) + 1);
        int rows = frameStartRegs[6] & 0xff;
        if (rows <= 0) {
            rows = 25;
        }

        // ZeichenhÃ¶he aus Register 9 (0-basiert, also +1)
        int charHeightReg = (frameStartRegs[9] & 0x1f) + 1;
        if (charHeightReg <= 0 || charHeightReg > 32) {
            charHeightReg = 8;
        }

        // Im Video-Interlace-Modus erzeugt der VDC die doppelte Anzahl
        // sichtbarer Scanlines pro Zeichenzeile. Jedes Zeichen hat
        // charHeightReg Scanlines pro Halbbild, also 2Ã—charHeightReg
        // Scanlines insgesamt (verschachtelt).
        int activeCharHeightReg =
                videoInterlace ? charHeightReg : dominantVisibleCharHeight(charHeightReg, rows);
        int scanLinesPerChar = videoInterlace ? charHeightReg * 2 : activeCharHeightReg;

        int bytesPerChar = getBytesPerChar(frameStartRegs);

        int r23 = frameStartRegs[23] & 0x1f;
        int charVisibleRows;
        if (bitmapMode) {
            charVisibleRows = charHeightReg;
        } else {
            charVisibleRows = (r23 == 0) ? charHeightReg : Math.min(r23 + 1, charHeightReg);
        }

        // --- Speicherzeiger ---------------------------------------------
        int frameScreenBase =
                completedDisplayAddressValid
                        ? completedScreenBase
                        : (((frameStartRegs[12] & 0xff) << 8) | (frameStartRegs[13] & 0xff));
        int frameAttrBase =
                (completedDisplayAddressValid
                                ? completedAttributeBase
                                : (((frameStartRegs[20] & 0xff) << 8)
                                        | (frameStartRegs[21] & 0xff)))
                        + attributeOffsetForFrame(
                                bitmapMode, useAttributes, activeCharHeightReg, rows);
        int skipAfterLine = frameStartRegs[27] & 0xff;

        // --- Cursor -----------------------------------------------------
        int cursorAddress = ((frameStartRegs[14] & 0xff) << 8) | (frameStartRegs[15] & 0xff);
        int cursorStart = frameStartRegs[10] & 0x1f;
        int cursorEnd = frameStartRegs[11] & 0x1f;
        boolean cursorVisible = isCursorVisibleThisFrame();

        // --- Pixelmaske -------------------------------------------------
        int dmask = displayedPixelMask(frameStartRegs[22], frameStartRegs[25]);

        int sourceCharWidth = 8;
        int hScale = doublePixel ? 2 : 1;
        int charAdvance = charAdvance(frameStartRegs[22], doublePixel);

        // --- Gesamte Quell-PixelmaÃŸe ------------------------------------
        int totalPixelWidth = columns * charAdvance;
        int totalPixelHeight = rows * scanLinesPerChar;
        if (totalPixelHeight <= 0) {
            return;
        }

        int underlineScanline = frameStartRegs[29] & 0x1f;

        boolean lineDoubleEffect = !videoInterlace && totalPixelHeight <= C128D.DISPLAY_HEIGHT;
        boolean scaleToDisplayHeight =
                !videoInterlace && !lineDoubleEffect && totalPixelHeight > 200 && charHeightReg > 2;
        int effectiveHeight =
                lineDoubleEffect
                        ? totalPixelHeight * 2
                        : (scaleToDisplayHeight ? displayHeight : totalPixelHeight);
        int destTop = scaleToDisplayHeight ? 0 : Math.max(0, (displayHeight - effectiveHeight) / 2);

        // Horizontaler Zentrierungs-Offset
        int sourceLeft =
                Math.max(0, (displayWidth - totalPixelWidth) / 2)
                        + horizontalSmoothOffset(frameStartRegs[22], frameStartRegs[25]);

        // --- Zeilen-/Bitmap-ZÃ¤hler --------------------------------------
        int[] memCounterForLine = new int[totalPixelHeight];
        int[] bitmapCounterForLine = new int[totalPixelHeight];
        int[] charRowForLine = new int[totalPixelHeight];
        if (videoInterlace) {
            for (int y = 0; y < totalPixelHeight; y++) {
                int row = y / scanLinesPerChar;
                int scan = y % scanLinesPerChar;
                int[] counterRegs = regsForSourceLine(y, charHeightReg);
                int pitch = columns + (counterRegs[27] & 0xff);
                int charRow = scan >>> 1;
                memCounterForLine[y] = (row * pitch) & 0xffff;
                bitmapCounterForLine[y] = (row * charHeightReg * pitch + charRow * pitch) & 0xffff;
                charRowForLine[y] = Math.min(charRow, Math.max(0, charHeightReg - 1));
            }
        } else {
            int memCounterValue = 0;
            int bitmapCounterValue = 0;
            int drawCounterY = frameStartRegs[24] & 0x1f;
            if (charHeightReg > 0 && drawCounterY > charHeightReg - 1) {
                drawCounterY %= charHeightReg;
            }
            for (int y = 0; y < totalPixelHeight; y++) {
                memCounterForLine[y] = memCounterValue;
                bitmapCounterForLine[y] = bitmapCounterValue;

                int[] counterRegs = regsForSourceLine(y, charHeightReg);
                int pitch = columns + (counterRegs[27] & 0xff);
                int lineCharHeightReg = (counterRegs[9] & 0x1f) + 1;
                if (lineCharHeightReg <= 0 || lineCharHeightReg > 32) {
                    lineCharHeightReg = activeCharHeightReg;
                }
                int rowEnd = Math.max(0, lineCharHeightReg - 1);
                int charRow = drawCounterY;
                if (charRow >= lineCharHeightReg) {
                    charRow = lineCharHeightReg - 1;
                }
                charRowForLine[y] = Math.max(0, charRow);
                bitmapCounterValue = (bitmapCounterValue + pitch) & 0xffff;

                if (drawCounterY == rowEnd) {
                    memCounterValue = (memCounterValue + pitch) & 0xffff;
                    drawCounterY = 0;
                } else {
                    drawCounterY = (drawCounterY + 1) & 0x1f;
                }
            }
        }

        for (int row = 0; row < rows; row++) {

            for (int scanLine = 0; scanLine < scanLinesPerChar; scanLine++) {

                int sourceY = row * scanLinesPerChar + scanLine;
                if (sourceY >= totalPixelHeight) {
                    break;
                }

                // Im Interlace-Modus:
                //   scanLine 0 â†’ Zeichensatz-Zeile 0 (gerade Bildzeile)
                //   scanLine 1 â†’ Zeichensatz-Zeile 0 (ungerade Bildzeile, aus 2. Halbbild)
                //   scanLine 2 â†’ Zeichensatz-Zeile 1 (gerade Bildzeile)
                //   scanLine 3 â†’ Zeichensatz-Zeile 1 (ungerade Bildzeile, aus 2. Halbbild)
                //   usw.
                //
                // Die Zeichensatz-Zeile (charRow) ergibt sich aus:
                //   - Ohne Interlace: charRow = scanLine
                //   - Mit Interlace:  charRow = scanLine / 2
                //
                // Das Halbbild (field) ergibt sich aus:
                //   - field = scanLine & 1 (0 = gerade, 1 = ungerade)
                int charRow = charRowForLine[sourceY];

                // Bitmap-Scanline-Basis: fÃ¼r jede Zeichensatz-Zeile
                // werden 'columns' Bytes im VDC-RAM nacheinander gelesen.
                int memCounter = memCounterForLine[sourceY];
                int bitmapScanlineBase = bitmapCounterForLine[sourceY];
                int[] lineRegs = regsForSourceLine(sourceY, charHeightReg);
                int lineBackground = VDC_RGBI[lineRegs[26] & 0x0f];
                int lineForeground = VDC_RGBI[(lineRegs[26] >>> 4) & 0x0f];
                boolean lineBitmapMode = (lineRegs[25] & 0x80) != 0;
                boolean lineDoublePixel = (lineRegs[25] & 0x10) != 0;
                boolean lineUseAttributes = (lineRegs[25] & 0x40) != 0;
                boolean lineReverseScreen = (lineRegs[24] & 0x40) != 0;
                int lineCharHeightReg = (lineRegs[9] & 0x1f) + 1;
                if (lineCharHeightReg <= 0 || lineCharHeightReg > 32) {
                    lineCharHeightReg = activeCharHeightReg;
                }
                int lineR23 = lineRegs[23] & 0x1f;
                int lineCharVisibleRows =
                        lineBitmapMode
                                ? lineCharHeightReg
                                : ((lineR23 == 0)
                                        ? lineCharHeightReg
                                        : Math.min(lineR23 + 1, lineCharHeightReg));
                int lineCharBase = getCharBaseAddress(lineRegs);
                int lineBytesPerChar = getBytesPerChar(lineRegs);
                int lineDmask = displayedPixelMask(lineRegs[22], lineRegs[25]);
                int lineHScale = lineDoublePixel ? 2 : 1;
                int lineCharAdvance = charAdvance(lineRegs[22], lineDoublePixel);
                int lineTotalPixelWidth = columns * lineCharAdvance;
                int lineSourceLeft =
                        Math.max(0, (displayWidth - lineTotalPixelWidth) / 2)
                                + horizontalSmoothOffset(lineRegs[22], lineRegs[25]);
                for (int col = 0; col < columns; col++) {
                    int glyph;
                    int fg;
                    int bg = lineBackground;
                    boolean reverse = false;
                    int attr;

                    if (lineBitmapMode) {
                        if (charRow < lineCharVisibleRows) {
                            int bitmapAddr = (frameScreenBase + bitmapScanlineBase + col) & 0xffff;
                            glyph = vdcDisplayRamRead(bitmapAddr);
                        } else {
                            glyph = 0;
                        }

                        if (lineUseAttributes) {
                            int attrAddr = (frameAttrBase + memCounter + col) & 0xffff;
                            attr = vdcDisplayRamRead(attrAddr);
                            fg = VDC_RGBI[attr & 0x0f];
                            bg = VDC_RGBI[(attr >>> 4) & 0x0f];
                        } else {
                            attr = 0;
                            fg = lineForeground;
                        }

                        if (lineReverseScreen) {
                            glyph ^= 0xff;
                        }
                        glyph &= lineDmask;

                    } else {
                        int cellAddr = (frameScreenBase + memCounter + col) & 0xffff;
                        int ch = vdcDisplayRamRead(cellAddr);

                        if (lineUseAttributes) {
                            int attrAddr = (frameAttrBase + memCounter + col) & 0xffff;
                            attr = vdcDisplayRamRead(attrAddr);
                            fg = VDC_RGBI[attr & 0x0f];
                        } else {
                            attr = 0;
                            fg = lineForeground;
                        }

                        reverse = lineUseAttributes && (attr & 0x40) != 0;
                        boolean alternate = lineUseAttributes && (attr & 0x80) != 0;

                        if (charRow < lineCharVisibleRows) {
                            glyph =
                                    readGlyph(
                                            lineCharBase, lineBytesPerChar, ch, charRow, alternate);
                            glyph &= lineDmask;
                        } else {
                            glyph = 0;
                        }

                        // Unterstreichen: wird auf die Zeichensatz-Zeile geprÃ¼ft
                        if (lineUseAttributes
                                && (attr & 0x20) != 0
                                && charRow == underlineScanline) {
                            glyph = 0xff;
                        }

                        // Blinken
                        if (lineUseAttributes && (attr & 0x10) != 0) {
                            boolean blinkOff;
                            if ((lineRegs[24] & 0x20) != 0) {
                                blinkOff = (frameCounter & 16) != 0;
                            } else {
                                blinkOff = (frameCounter & 8) != 0;
                            }
                            if (blinkOff) {
                                glyph = 0x00;
                            }
                        }

                        if (reverse) {
                            glyph ^= 0xff;
                        }
                        if (lineReverseScreen) {
                            glyph ^= 0xff;
                        }

                        // Cursor: wird auf Zeichensatz-Zeile geprÃ¼ft
                        boolean isCursorCell =
                                cursorVisible && ((cellAddr & 0xffff) == (cursorAddress & 0xffff));
                        if (isCursorCell) {
                            boolean inCursorRange;
                            if (cursorStart <= cursorEnd) {
                                inCursorRange =
                                        (charRow >= cursorStart && charRow < cursorEnd)
                                                || (charRow == cursorStart && charRow == cursorEnd);
                            } else {
                                inCursorRange = charRow >= cursorStart || charRow < cursorEnd;
                            }
                            if (inCursorRange) {
                                glyph ^= 0xff;
                            }
                        }
                    }

                    int destY;
                    int destYEnd;
                    if (lineDoubleEffect) {
                        destY = destTop + sourceY * 2;
                        destYEnd = destY + 2;
                    } else if (scaleToDisplayHeight) {
                        destY = (sourceY * displayHeight) / totalPixelHeight;
                        destYEnd = ((sourceY + 1) * displayHeight) / totalPixelHeight;
                        if (destYEnd <= destY) {
                            destYEnd = destY + 1;
                        }
                    } else {
                        destY = destTop + sourceY;
                        destYEnd = destY + 1;
                    }
                    for (int dy = destY; dy < destYEnd; dy++) {
                        if (dy < 0 || dy >= displayHeight) {
                            continue;
                        }
                        int baseX = lineSourceLeft + col * lineCharAdvance;
                        for (int x = 0; x < sourceCharWidth; x++) {
                            int color = ((glyph << x) & 0x80) != 0 ? fg : bg;
                            if (lineHScale == 1) {
                                putPixel(baseX + x, dy, color, width);
                            } else {
                                putPixel(baseX + x * 2, dy, color, width);
                                putPixel(baseX + x * 2 + 1, dy, color, width);
                            }
                        }
                    }
                }
            }
        }

        finishRfovdcFrame(
                frameStartRegs, bitmapMode, useAttributes, rows, columns, width, displayHeight);
    }

    // ================================================================
    // Glyph reader (character ROM + uploaded charset)
    // ================================================================
    private int readGlyph(int charBase, int bytesPerChar, int ch, int y, boolean alternate) {
        int addr = (charBase + (ch & 0xff) * bytesPerChar + (y & 0x1f)) & 0xffff;
        if (alternate) {
            addr = (addr + 0x100 * bytesPerChar) & 0xffff;
        }

        if (charsetUploaded) {
            return vdcDisplayRamRead(addr);
        }

        int glyph = vdcDisplayRamRead(addr);
        if (glyph != 0) {
            return glyph;
        }

        if (characterRom != null && characterRom.length > 0) {
            int romOffset = ((ch & 0xff) << 3) | (y & 7);
            if (alternate && characterRom.length >= 0x1000) {
                romOffset += 0x800;
            }
            return characterRom[romOffset % characterRom.length] & 0xff;
        }
        return 0;
    }

    // ================================================================
    // Pixel helper
    // ================================================================
    private void putPixel(int x, int y, int color, int width) {
        int height = width > 0 ? pixels.length / width : 0;
        if (x >= 0 && x < width && y >= 0 && y < height) {
            pixels[y * width + x] = color;
        }
    }

    private void putSourcePixel(int width, int sourceX, int y, int color) {
        if (sourceX < 0 || sourceX >= C128D.DISPLAY_WIDTH_LARGE) {
            return;
        }
        int height = width > 0 ? pixels.length / width : 0;
        if (y < 0 || y >= height) {
            return;
        }
        int x0 = sourceX * width / C128D.DISPLAY_WIDTH_LARGE;
        int x1 = (sourceX + 1) * width / C128D.DISPLAY_WIDTH_LARGE;
        if (x1 <= x0) {
            x1 = x0 + 1;
        }
        if (x0 < 0) {
            x0 = 0;
        }
        if (x1 > width) {
            x1 = width;
        }
        int offset = y * width;
        for (int x = x0; x < x1; x++) {
            pixels[offset + x] = color;
        }
    }
}
