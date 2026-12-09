package jemu.system.cpc;

import java.util.Arrays;
import jemu.core.device.crtc.Basic6845;

/**
 * CPC-specific HD6845S (type 0) / UM6845R (type 1) implementation.
 *
 * <p>The old JEMU CPC used the generic Basic6845 with unrestricted registers
 * and no readable CRTC ports. This core keeps requested, frame and scanline MA
 * latches separate and implements the silicon differences used by raster and
 * overscan software.</p>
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
    private boolean rasterMatchForced;
    private boolean updateReady = true;
    private boolean lightPenStrobe;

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
        int[] defaults = {
            63, 40, 46, 0x8e, 38, 0, 25, 30, 0, 7,
            0, 0, 0x30, 0, 0, 0, 0, 0
        };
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
        vDisp = type == TYPE_0 || reg[6] != 0;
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

    private boolean rasterMatchesMaximum() {
        return rasterMatchForced || rasterCounter == effectiveMaximumRaster();
    }

    private void startVSyncIfNeeded() {
        if (vCC == (reg[7] & 0x7f)) {
            if (!r7Match && !inVSync) {
                r7Match = true;
                inVSync = true;
                vSyncCount = 0;
                if (listener != null) listener.vSyncStart();
            }
        } else {
            r7Match = false;
        }
    }

    private void newFrameAccurate() {
        vCC = rasterCounter = vtAdj = 0;
        r7Match = rasterMatchForced = false;
        frame = interlace ? frame ^ 1 : 0;
        vDisp = type == TYPE_0 || reg[6] != 0;
        frameAddress = requestedAddress & 0x3fff;
        rowAddress = nextRowAddress = frameAddress;
        maScreen = frameAddress;
        maBase = ma = rowAddress;
        ra = videoRaster();
        if (listener != null) listener.vDispStart();
        startVSyncIfNeeded();
        cursorCount = (cursorCount + 1) | 0x40;
        cursor = (cursorCount & cursorFlash) != 0 && cursorDelay != 3;
    }

    private void updateVertical() {
        rowAddress = nextRowAddress & 0x3fff;

        if (inVSync && ++vSyncCount >= vSyncWidth) {
            inVSync = false;
            vSyncCount = 0;
            if (listener != null) listener.vSyncEnd();
        }

        boolean newFrame = false;
        if (vtAdj > 0) {
            vtAdj--;
            rasterCounter = (rasterCounter + 1) & 0x1f;
            if (vtAdj == 0) {
                newFrameAccurate();
                newFrame = true;
            }
        } else if (rasterMatchesMaximum()) {
            rasterMatchForced = false;
            if (vCC == (reg[4] & 0x7f)) {
                vtAdj = reg[5] & 0x1f;
                if (vtAdj == 0) {
                    newFrameAccurate();
                    newFrame = true;
                } else {
                    vCC = (vCC + 1) & 0x7f;
                    rasterCounter = 0;
                }
            } else {
                vCC = (vCC + 1) & 0x7f;
                rasterCounter = 0;
                if (vCC == (reg[6] & 0x7f)) vDisp = false;
            }
        } else {
            rasterCounter = (rasterCounter + 1) & 0x1f;
            if (vCC == (reg[6] & 0x7f)) vDisp = false;
        }

        if (!newFrame) {
            // UM6845R samples R12/R13 again on every scanline of VCC=0.
            if (type == TYPE_1 && vCC == 0
                    && rasterCounter < effectiveMaximumRaster()) {
                rowAddress = requestedAddress & 0x3fff;
            }
            nextRowAddress = rowAddress;
            maBase = ma = rowAddress;
            ra = videoRaster();
            startVSyncIfNeeded();
        }
    }

    @Override
    public void cycle() {
        if (inHSync) {
            hSyncCount = (hSyncCount + 1) & 0x0f;
            if (hSyncCount == hSyncWidth) {
                inHSync = false;
                if (listener != null) listener.hSyncEnd();
            }
        }

        if (hCC == (reg[0] & 0xff)) {
            updateVertical();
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

        boolean oldHDisp = hDisp;
        int start = displayStart();
        int end = start < 0 ? -1 : (start + reg[1]) & 0xff;
        if (start < 0 || reg[1] == 0) hDisp = false;
        else {
            if (hCC == start) hDisp = true;
            if (hCC == end) hDisp = false;
        }
        if (listener != null && oldHDisp != hDisp) {
            if (hDisp && vDisp) listener.hDispStart();
            else listener.hDispEnd();
        }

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
            case 6:
                if (vCC == (reg[6] & 0x7f)) vDisp = false;
                break;
            case 7:
                if (vCC != (reg[7] & 0x7f)) r7Match = false;
                else if (!r7Match && hCC >= 2) startVSyncIfNeeded();
                break;
            case 8:
                setReg8(value);
                break;
            case 9:
                maxRaster = effectiveMaximumRaster();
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
