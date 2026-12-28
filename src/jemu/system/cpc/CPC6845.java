/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      CPC-specific HD6845S (type 0) / UM6845R (type 1) implementation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import java.util.Arrays;
import jemu.core.device.crtc.Basic6845;

/**
 * CPC-specific HD6845S (type 0) / UM6845R (type 1) implementation.
 *
 * <p>The old JEMU CPC used the generic Basic6845 with unrestricted registers and no readable CRTC
 * ports. This core keeps requested, frame and scanline MA latches separate and implements the
 * silicon differences used by raster and overscan software.
 *
 * <p>Hardware behaviour reference: Longshot / Logon System, <a
 * href="https://shaker.logonsystem.eu/ACCC1.11-EN.pdf">The Amstrad CPC CRTC Compendium 1.11</a>,
 * chapters 10, 12, 16 and 20.
 */
public final class CPC6845 extends Basic6845 {
    public static final int TYPE_0 = 0;
    public static final int TYPE_1 = 1;

    private static final int[] COMMON_WRITE_MASK = {
        0xff, 0xff, 0xff, 0xff, 0x7f, 0x1f, 0x7f, 0x7f,
        0xf3, 0x1f, 0x7f, 0x1f, 0x3f, 0xff, 0x3f, 0xff,
        0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00
    };

    private int type;
    private int rasterCounter;
    private int requestedAddress;
    private int frameAddress;
    private int rowAddress;
    private int nextRowAddress;
    private boolean r7Match;
    private boolean r6Match;
    private boolean displayOutput;
    private boolean rasterMatchForced;
    private boolean verticalTotalPending;
    private boolean updateReady = true;
    private boolean lightPenStrobe;
    private boolean deferredVSyncEnd;
    private boolean type0ShortAdjust;
    private boolean lineReachedTwo;

    public CPC6845(int type) {
        super();
        // Basic6845 aliases both arrays; real CPC CRTCs have independent
        // readable and writable masks.
        rdMask = new int[32];
        wrMask = new int[32];
        setType(type);
        reset();
    }

    public void setType(int value) {
        if (value != TYPE_0 && value != TYPE_1) {
            throw new IllegalArgumentException("CRTC type must be 0 or 1");
        }
        type = value;
        for (int i = 0; i < wrMask.length; i++) {
            int mask = COMMON_WRITE_MASK[i];
            if (type == TYPE_1 && i == 3) mask = 0x0f;
            if (type == TYPE_1 && i == 8) mask = 0x03;
            wrMask[i] = mask;
            rdMask[i] = readMask(i);
            reg[i] &= mask;
        }
        setReg3(reg[3]);
        setReg8(reg[8]);
        setEvents();
    }

    public int getCRTCType() {
        return type;
    }

    private int readMask(int index) {
        if (type == TYPE_0) {
            return index >= 12 && index <= 17 ? 0xff : 0x00;
        }
        return index >= 14 && index <= 17 ? 0xff : 0x00;
    }

    @Override
    public void reset() {
        deferredVSyncEnd = false;
        type0ShortAdjust = lineReachedTwo = false;
        int[] defaults = {63, 40, 46, 0x8e, 38, 0, 25, 30, 0, 7, 0, 0, 0x30, 0, 0, 0, 0, 0};
        Arrays.fill(reg, 0);
        Arrays.fill(orig, 0);
        for (int i = 0; i < defaults.length; i++) {
            orig[i] = defaults[i];
            reg[i] = defaults[i] & wrMask[i];
        }
        Arrays.fill(eventMask, 0);

        selReg = hCC = vCC = rasterCounter = 0;
        hSyncCount = vSyncCount = vtAdj = 0;
        inHSync = inVSync = false;
        r7Match = rasterMatchForced = lightPenStrobe = false;
        r6Match = displayOutput = false;
        verticalTotalPending = false;
        updateReady = true;
        frame = 0;
        setReg3(reg[3]);
        setReg8(reg[8]);
        requestedAddress = ((reg[12] & 0x3f) << 8 | reg[13]) & 0x3fff;
        frameAddress = rowAddress = nextRowAddress = requestedAddress;
        maScreen = requestedAddress;
        maBase = rowAddress;
        ma = rowAddress;
        ra = videoRaster();
        hDisp = displayStart() == 0 && reg[1] != 0;
        // Type 0 exposes the first scanline even with R6=0; type 1 does not.
        vDisp = true;
        if (type == TYPE_1) evaluateVerticalDisplay();
        cursor = false;
        setEvents();
    }

    @Override
    protected void setEvents() {
        hChars = (reg[0] & 0xff) + 1;
        halfR0 = hChars >> 1;
        hSyncStart = reg[2] & 0xff;
        hDispDelay = displayStart();
        hDispEnd = hDispDelay < 0 ? -1 : (hDispDelay + reg[1]) & 0xff;
    }

    @Override
    protected void setReg3(int value) {
        hSyncWidth = value & 0x0f;
        // UM6845R has no programmable vertical sync width: it is always 16.
        vSyncWidth = type == TYPE_1 ? 16 : ((value >>> 4) & 0x0f);
        if (vSyncWidth == 0) vSyncWidth = 16;
        // UM6845R disables an active HSYNC immediately when R3l becomes 0.
        // HD6845S only cancels it in its first character; an established
        // pulse instead completes when its four-bit counter wraps to zero.
        if (inHSync && hSyncWidth == 0 && (type == TYPE_1 || hSyncCount == 0)) {
            inHSync = false;
            hSyncCount = 0;
            if (listener != null) listener.hSyncEnd();
        }
    }

    @Override
    protected void setReg8(int value) {
        interlace = (value & 0x01) != 0;
        interlaceVideo = (value & 0x03) == 3 ? 1 : 0;
        scanAdd = interlaceVideo + 1;
        maxRaster = effectiveMaximumRaster();
        cursorDelay = (value >>> 6) & 0x03;
        setEvents();
    }

    private int effectiveMaximumRaster() {
        int maximum = reg[9] & 0x1f;
        return (reg[8] & 0x03) == 3 ? maximum >>> 1 : maximum;
    }

    private int displayStart() {
        if (type == TYPE_1) return 0;
        int skew = (reg[8] >>> 4) & 3;
        return skew == 3 ? -1 : skew;
    }

    private int videoRaster() {
        return (reg[8] & 3) == 3
                ? ((rasterCounter << 1) | (frame & 1)) & 0x1f
                : rasterCounter & 0x1f;
    }

    // Keep the frame latch separate from type 1's combinational R6=0 mask.
    // Repeated matches across a frame boundary must not relatch the border:
    // raising R6 must then expose the frame again immediately (chapter 18).
    private void evaluateVerticalDisplay() {
        boolean match = vCC == (reg[6] & 0x7f);
        if (match && (type != TYPE_1 || !r6Match)) vDisp = false;
        r6Match = match;
    }

    @Override
    public boolean isVDisp() {
        return vDisp && (type != TYPE_1 || reg[6] != 0);
    }

    @Override
    public boolean isHDisp() {
        return hDisp && displayStart() >= 0;
    }

    private void updateDisplayOutput() {
        boolean output = isHDisp() && isVDisp();
        if (output != displayOutput) {
            displayOutput = output;
            if (listener != null) {
                if (output) listener.hDispStart();
                else listener.hDispEnd();
            }
        }
    }

    private boolean rasterMatchesMaximum() {
        return rasterMatchForced || rasterCounter == effectiveMaximumRaster();
    }

    private void startVSyncIfNeeded() {
        startVSyncIfNeeded(false);
    }

    private void startVSyncIfNeeded(boolean registerWrite) {
        if (vCC == (reg[7] & 0x7f)) {
            // Type 1 suppresses the automatic comparator in this frame
            // configuration. An explicit R7 write can still start VSYNC.
            if (!registerWrite && type == TYPE_1 && (reg[4] | reg[5]) == 0) return;
            if (!r7Match && !inVSync) {
                r7Match = true;
                inVSync = true;
                vSyncCount = 0;
                // A counter restart at the same line boundary as its end
                // keeps the VSYNC pin high. Do not invent an OFF/ON edge:
                // that would restart the GA's VSYNC/interrupt synchronisation.
                if (listener != null && !deferredVSyncEnd) listener.vSyncStart();
            }
        } else {
            r7Match = false;
        }
    }

    private void newFrameAccurate() {
        vCC = rasterCounter = vtAdj = 0;
        r7Match = rasterMatchForced = false;
        frame = interlace ? frame ^ 1 : 0;
        vDisp = true;
        if (type == TYPE_1) evaluateVerticalDisplay();
        frameAddress = requestedAddress & 0x3fff;
        rowAddress = frameAddress;
        // On type 1 only VMA reloads here; VMA' retains its R1/C9 latch.
        if (type != TYPE_1) nextRowAddress = frameAddress;
        maScreen = frameAddress;
        maBase = ma = rowAddress;
        ra = videoRaster();
        if (listener != null) listener.vDispStart();
        startVSyncIfNeeded();
        cursorCount = (cursorCount + 1) | 0x40;
        cursor = (cursorCount & cursorFlash) != 0 && cursorDelay != 3;
    }

    private void updateVertical() {
        // Type 0 retains its last-line decision through mid-line writes.
        // Type 1 instead uses the live R4/R9 comparisons at the boundary.
        boolean total = type == TYPE_0 && verticalTotalPending;
        verticalTotalPending = false;
        rowAddress = nextRowAddress & 0x3fff;

        if (inVSync && ++vSyncCount >= vSyncWidth) {
            inVSync = false;
            vSyncCount = 0;
            // Resolve the pin after this boundary's vertical comparisons.
            // A new VSYNC can immediately follow the completed counter.
            deferredVSyncEnd = true;
        }

        boolean newFrame = false;
        if (type0ShortAdjust && reg[0] == 0 && !lineReachedTwo) {
            // C0 cannot reach 1: the additional line's C9 management freezes.
        } else if (type0ShortAdjust) {
            type0ShortAdjust = false;
            newFrameAccurate();
            newFrame = true;
        } else if (vtAdj > 0) {
            vtAdj--;
            rasterCounter = (rasterCounter + 1) & 0x1f;
            if (vtAdj == 0) {
                newFrameAccurate();
                newFrame = true;
            }
        } else if (total || rasterMatchesMaximum()) {
            rasterMatchForced = false;
            if (total || vCC == (reg[4] & 0x7f)) {
                vtAdj = reg[5] & 0x1f;
                if (vtAdj == 0) {
                    // HD6845S only cancels its default vertical adjustment
                    // at C0=2. A two-character last line cannot reach that
                    // position, so even R5=0 inserts one line with C4=R4+1.
                    // R12/R13 are not reloaded until that extra line ends.
                    // Compendium 13.2.5 and 20.3.1.
                    if (type == TYPE_0 && total && !lineReachedTwo && reg[0] == 1) {
                        type0ShortAdjust = true;
                        vCC = (vCC + 1) & 0x7f;
                        rasterCounter = 0;
                        evaluateVerticalDisplay();
                    } else {
                        newFrameAccurate();
                        newFrame = true;
                    }
                } else {
                    vCC = (vCC + 1) & 0x7f;
                    rasterCounter = 0;
                    // Types 0/1 increment C4 on entering vertical adjust.
                    // R6 must see this value too: otherwise the adjustment
                    // lines leak picture data with the preceding palette.
                    evaluateVerticalDisplay();
                }
            } else {
                vCC = (vCC + 1) & 0x7f;
                rasterCounter = 0;
                evaluateVerticalDisplay();
            }
        } else {
            rasterCounter = (rasterCounter + 1) & 0x1f;
            evaluateVerticalDisplay();
        }

        if (!newFrame) {
            // UM6845R reloads even on the final raster of character row 0;
            // excluding that raster leaves an old base address at splits.
            if (type == TYPE_1 && vCC == 0 && (reg[5] == 0 || reg[4] != 0)) {
                rowAddress = requestedAddress & 0x3fff;
            }
            maBase = ma = rowAddress;
            ra = videoRaster();
            startVSyncIfNeeded();
        }
        if (deferredVSyncEnd) {
            if (!inVSync && listener != null) listener.vSyncEnd();
            deferredVSyncEnd = false;
        }
        verticalTotalPending =
                type == TYPE_0 && vtAdj == 0 && rasterMatchesMaximum() && vCC == (reg[4] & 0x7f);
    }

    @Override
    public void cycle() {
        if (hCC >= 2) lineReachedTwo = true;
        if (inHSync) {
            hSyncCount = (hSyncCount + 1) & 0x0f;
            if (hSyncCount == hSyncWidth) {
                inHSync = false;
                if (listener != null) listener.hSyncEnd();
            }
        }

        if (hCC == (reg[0] & 0xff)) {
            updateVertical();
            lineReachedTwo = false;
            hCC = 0;
            ma = rowAddress;
        } else {
            hCC = (hCC + 1) & 0xff;
            ma = (rowAddress + hCC) & 0x3fff;
        }

        if (hCC == (reg[1] & 0xff) && rasterMatchesMaximum()) {
            // R1 is sampled at its live comparator. Later writes cannot alter
            // the address already latched for the following scanline.
            nextRowAddress = (rowAddress + hCC) & 0x3fff;
        }

        int start = Math.max(0, displayStart());
        int end = (start + reg[1]) & 0xff;
        // R1 is a comparator, not a combinational zero-width output mask.
        // A zero written after C0=0 only closes display at the next match.
        if (hCC == start) hDisp = reg[1] != 0;
        if (hCC == end) hDisp = false;
        updateDisplayOutput();

        // On both classic CRTC types HSW=0 suppresses HSYNC entirely.
        if (!inHSync && hSyncWidth != 0 && hCC == (reg[2] & 0xff)) {
            inHSync = true;
            hSyncCount = 0;
            if (listener != null) listener.hSyncStart();
        }

        ra = videoRaster();
        if (cursor && ma == cursorMA && ra >= cursorStart && ra <= cursorEnd && hDisp) {
            if ((cursorWait = cursorDelay) == 0 && listener != null) listener.cursor();
        } else if (cursorWait > 0 && --cursorWait == 0 && listener != null) {
            listener.cursor();
        }
    }

    @Override
    public void setRegister(int index, int value) {
        if (index < 0 || index >= 32) return;
        orig[index] = value & 0xff;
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
                break;
            case 4:
                if (type == TYPE_0 && hCC <= 1) {
                    verticalTotalPending = vtAdj == 0 && rasterMatchesMaximum() && vCC == reg[4];
                }
                break;
            case 6:
                evaluateVerticalDisplay();
                updateDisplayOutput();
                break;
            case 7:
                if (vCC != (reg[7] & 0x7f)) r7Match = false;
                else if (!r7Match && hCC >= 2) startVSyncIfNeeded(true);
                break;
            case 8:
                setReg8(value);
                updateDisplayOutput();
                break;
            case 9:
                maxRaster = effectiveMaximumRaster();
                if (type == TYPE_0 && hCC <= 1) {
                    verticalTotalPending = vtAdj == 0 && rasterMatchesMaximum() && vCC == reg[4];
                }
                break;
            case 10:
                cursorStart = value & 0x1f;
                cursorFlash = CURSOR_FLASH_MASKS[(value >>> 5) & 3];
                break;
            case 11:
                cursorEnd = value & 0x1f;
                break;
            case 12:
            case 13:
                requestedAddress = ((reg[12] & 0x3f) << 8 | reg[13]) & 0x3fff;
                break;
            case 14:
            case 15:
                cursorMA = ((reg[14] & 0x3f) << 8 | reg[15]) & 0x3fff;
                break;
            default:
                break;
        }
    }

    @Override
    public int readPort(int port) {
        int operation = (port >>> 8) & 3;
        if (operation == 2) {
            if (type == TYPE_0) return 0xff;
            return (lightPenStrobe ? 0x40 : 0) | ((inVSync || vtAdj > 0) ? 0x20 : 0);
        }
        if (operation != 3) return 0xff;

        if (type == TYPE_0) {
            if (selReg >= 12 && selReg <= 17) return reg[selReg] & 0xff;
            return 0x00;
        }
        if (selReg == 31) {
            updateReady = false;
            return 0xff;
        }
        if (selReg >= 14 && selReg <= 17) {
            if (selReg >= 16) lightPenStrobe = false;
            return reg[selReg] & 0xff;
        }
        return 0x00;
    }

    @Override
    public void writePort(int port, int value) {
        int operation = (port >>> 8) & 3;
        if (operation == 0) {
            selReg = value & 0x1f;
        } else if (operation == 1) {
            if (selReg < 16) setRegister(selReg, value);
            else if (type == TYPE_1 && selReg == 31) updateReady = false;
        }
    }

    @Override
    public int getMA() {
        return ma & 0x3fff;
    }

    @Override
    public int getRA() {
        return ra & 0x1f;
    }

    @Override
    public int getVLC() {
        return rasterCounter;
    }

    @Override
    public int getScreenMA() {
        return frameAddress & 0x3fff;
    }
}
