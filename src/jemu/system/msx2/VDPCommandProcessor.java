/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Yamaha V9938 / V9958 Hardware Command Processor.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/**
 * Yamaha V9938 / V9958 Hardware Command Processor.
 *
 * <p>Aligned with WebMSX (VDPCommandProcessor.js): - HMMC, YMMM, HMMM, HMMV - LMMC, LMCM, LMMM,
 * LMMV - LINE, SRCH, PSET, POINT, STOP
 */
public final class VDPCommandProcessor {
    private static final int VRAM_LIMIT = 0x1FFFF;
    private static final double DURATION_FACTOR = 1.1;

    private enum Handler {
        NONE,
        HMMC_WRITE,
        LMMC_WRITE,
        LMCM_READ
    }

    private final VDP vdp;
    private byte[] vram;
    private int vramMask;
    private boolean ce, tr, writeReady;
    private Handler writeHandler = Handler.NONE, readHandler = Handler.NONE;
    private long finishingCycle;
    private int turboClockMulti = 1;
    private int modeWidth = 256, modePPB = 1, modePPBShift, layoutLineBytes = 256;
    private int SX, SY, DX, DY, NX, NY, ENY, DIX, DIY, CX, CY, LOP, destPos;

    public VDPCommandProcessor(VDP vdp) {
        this.vdp = vdp;
        reset();
    }

    public void reset() {
        vram = vdp.getVRAM();
        vramMask = (vram != null) ? Math.min(vram.length - 1, VRAM_LIMIT) : VRAM_LIMIT;
        ce = tr = writeReady = false;
        writeHandler = readHandler = Handler.NONE;
        finishingCycle = 0;
        updateStatusBits();
    }

    public void executeCommand(int value) {
        setModeData();
        switch (value & 0xF0) {
            case 0xF0:
                hmmc();
                break;
            case 0xE0:
                ymmm();
                break;
            case 0xD0:
                hmmm();
                break;
            case 0xC0:
                hmmv();
                break;
            case 0xB0:
                lmmc();
                break;
            case 0xA0:
                lmcm();
                break;
            case 0x90:
                lmmm();
                break;
            case 0x80:
                lmmv();
                break;
            case 0x70:
                line();
                break;
            case 0x60:
                srch();
                break;
            case 0x50:
                psetCommand();
                break;
            case 0x40:
                pointCommand();
                break;
            case 0x00:
                stop();
                break;
            default:
                break;
        }
        updateStatusBits();
    }

    public void setModeData() {
        int mb = vdp.getCommandModeBits();
        switch (mb) {
            case 0x03: // G4 (Screen 5)
                modeWidth = 256;
                modePPB = 2;
                layoutLineBytes = 128;
                break;
            case 0x04: // G5 (Screen 6)
                modeWidth = 512;
                modePPB = 4;
                layoutLineBytes = 128;
                break;
            case 0x05: // G6 (Screen 7)
                modeWidth = 512;
                modePPB = 2;
                layoutLineBytes = 256;
                break;
            case 0x07: // G7 (Screen 8)
            case 0x21: // YJK (Screen 12)
            case 0x23: // YAE (Screen 10/11)
            default:
                modeWidth = 256;
                modePPB = 1;
                layoutLineBytes = 256;
                break;
        }
        modePPBShift = modePPB >> 1;
    }

    private int getSX() {
        return ((vdp.regs[33] & 1) << 8) | vdp.regs[32];
    }

    private int getSY() {
        return ((vdp.regs[35] & 3) << 8) | vdp.regs[34];
    }

    private int getDX() {
        return ((vdp.regs[37] & 1) << 8) | vdp.regs[36];
    }

    private int getDY() {
        return ((vdp.regs[39] & 3) << 8) | vdp.regs[38];
    }

    private int getNX() {
        return ((vdp.regs[41] & 1) << 8) | vdp.regs[40];
    }

    private int getNY() {
        return ((vdp.regs[43] & 3) << 8) | vdp.regs[42];
    }

    private int getDIX() {
        return (vdp.regs[45] & 4) != 0 ? -1 : 1;
    }

    private int getDIY() {
        return (vdp.regs[45] & 8) != 0 ? -1 : 1;
    }

    private int getCLR() {
        return vdp.regs[44];
    }

    private int getLOP() {
        return vdp.regs[46] & 15;
    }

    private void setSY(int v) {
        vdp.regs[35] = (v >>> 8) & 3;
        vdp.regs[34] = v & 255;
    }

    private void setDY(int v) {
        vdp.regs[39] = (v >>> 8) & 3;
        vdp.regs[38] = v & 255;
    }

    private void setNY(int v) {
        vdp.regs[43] = (v >>> 8) & 3;
        vdp.regs[42] = v & 255;
    }

    private void setCLR(int v) {
        vdp.regs[44] = v & 255;
    }

    private void hmmc() {
        int dx = getDX();
        DY = getDY();
        NX = getNX();
        NY = getNY();
        DIX = getDIX();
        DIY = getDIY();
        dx >>= modePPBShift;
        NX >>= modePPBShift;
        if (dx >= layoutLineBytes) {
            dx &= layoutLineBytes - 1;
            NX = 1;
        } else {
            NX = NX != 0 ? NX : layoutLineBytes;
            NX = DIX == 1 ? Math.min(NX, layoutLineBytes - dx) : Math.min(NX, dx + 1);
        }
        NY = NY != 0 ? NY : 1024;
        ENY = DIY == 1 ? NY : Math.min(NY, DY + 1);
        destPos = DY * layoutLineBytes + dx;
        writeStart(Handler.HMMC_WRITE);
    }

    private void hmmcNextWrite(int color) {
        vram[destPos & vramMask] = (byte) color;
        if (++CX >= NX) {
            destPos -= DIX * (NX - 1);
            CX = 0;
            ++CY;
            if (CY >= ENY) finish();
            else destPos += DIY * layoutLineBytes;
        } else destPos += DIX;
        setDY(DY + DIY * CY);
        setNY(NY - CY);
    }

    private void ymmm() {
        int sy = getSY(), dx = getDX(), dy = getDY(), ny = getNY(), dix = getDIX(), diy = getDIY();
        dx >>= modePPBShift;
        if (dx >= layoutLineBytes) dx &= layoutLineBytes - 1;
        int nx = dix == 1 ? layoutLineBytes - dx : dx + 1;
        ny = ny != 0 ? ny : 1024;
        int eny = diy == 1 ? ny : Math.min(ny, Math.min(sy, dy) + 1);
        int sp = sy * layoutLineBytes + dx,
                dp = dy * layoutLineBytes + dx,
                stride = -(dix * nx) + layoutLineBytes * diy;
        for (int cy = eny; cy > 0; --cy) {
            for (int cx = nx; cx > 0; --cx) {
                vram[dp & vramMask] = vram[sp & vramMask];
                sp += dix;
                dp += dix;
            }
            sp += stride;
            dp += stride;
        }
        setSY(sy + diy * eny);
        setDY(dy + diy * eny);
        setNY(ny - eny);
        start(nx * eny, 64, eny, 0, false);
    }

    private void hmmm() {
        int sx = getSX(),
                sy = getSY(),
                dx = getDX(),
                dy = getDY(),
                nx = getNX(),
                ny = getNY(),
                dix = getDIX(),
                diy = getDIY();
        sx >>= modePPBShift;
        dx >>= modePPBShift;
        nx >>= modePPBShift;
        if (sx >= layoutLineBytes || dx >= layoutLineBytes) {
            sx &= layoutLineBytes - 1;
            dx &= layoutLineBytes - 1;
            nx = 1;
        } else {
            nx = nx != 0 ? nx : layoutLineBytes;
            nx =
                    dix == 1
                            ? Math.min(nx, layoutLineBytes - Math.max(sx, dx))
                            : Math.min(nx, Math.min(sx, dx) + 1);
        }
        ny = ny != 0 ? ny : 1024;
        int eny = diy == 1 ? ny : Math.min(ny, Math.min(sy, dy) + 1);
        int sp = sy * layoutLineBytes + sx,
                dp = dy * layoutLineBytes + dx,
                stride = -(dix * nx) + layoutLineBytes * diy;
        for (int cy = eny; cy > 0; --cy) {
            for (int cx = nx; cx > 0; --cx) {
                vram[dp & vramMask] = vram[sp & vramMask];
                sp += dix;
                dp += dix;
            }
            sp += stride;
            dp += stride;
        }
        setSY(sy + diy * eny);
        setDY(dy + diy * eny);
        setNY(ny - eny);
        start(nx * eny, 88, eny, 64, false);
    }

    private void hmmv() {
        int dx = getDX(),
                dy = getDY(),
                nx = getNX(),
                ny = getNY(),
                color = getCLR(),
                dix = getDIX(),
                diy = getDIY();
        dx >>= modePPBShift;
        nx >>= modePPBShift;
        if (dx >= layoutLineBytes) {
            dx &= layoutLineBytes - 1;
            nx = 1;
        } else {
            nx = nx != 0 ? nx : layoutLineBytes;
            nx = dix == 1 ? Math.min(nx, layoutLineBytes - dx) : Math.min(nx, dx + 1);
        }
        ny = ny != 0 ? ny : 1024;
        int eny = diy == 1 ? ny : Math.min(ny, dy + 1);
        int pos = dy * layoutLineBytes + dx, stride = -(dix * nx) + layoutLineBytes * diy;
        for (int cy = eny; cy > 0; --cy) {
            for (int cx = nx; cx > 0; --cx) {
                vram[pos & vramMask] = (byte) color;
                pos += dix;
            }
            pos += stride;
        }
        setDY(dy + diy * eny);
        setNY(ny - eny);
        start(nx * eny, 48, eny, 56, false);
    }

    private void lmmc() {
        DX = getDX();
        DY = getDY();
        NX = getNX();
        NY = getNY();
        DIX = getDIX();
        DIY = getDIY();
        LOP = getLOP();
        if (DX >= modeWidth) {
            DX &= modeWidth - 1;
            NX = 1;
        } else {
            NX = NX != 0 ? NX : modeWidth;
            NX = DIX == 1 ? Math.min(NX, modeWidth - DX) : Math.min(NX, DX + 1);
        }
        NY = NY != 0 ? NY : 1024;
        ENY = DIY == 1 ? NY : Math.min(NY, DY + 1);
        writeStart(Handler.LMMC_WRITE);
    }

    private void lmmcNextWrite(int color) {
        logicalPSET(DX, DY, color, LOP);
        if (++CX >= NX) {
            DX -= DIX * (NX - 1);
            CX = 0;
            ++CY;
            DY += DIY;
            if (CY >= ENY) finish();
        } else DX += DIX;
        setDY(DY);
        setNY(NY - CY);
    }

    private void lmcm() {
        SX = getSX();
        SY = getSY();
        NX = getNX();
        NY = getNY();
        DIX = getDIX();
        DIY = getDIY();
        if (SX >= modeWidth) {
            SX &= modeWidth - 1;
            NX = 1;
        } else {
            NX = NX != 0 ? NX : modeWidth;
            NX = DIX == 1 ? Math.min(NX, modeWidth - SX) : Math.min(NX, SX + 1);
        }
        NY = NY != 0 ? NY : 1024;
        ENY = DIY == 1 ? NY : Math.min(NY, SY + 1);
        readStart(Handler.LMCM_READ);
    }

    private void lmcmNextRead() {
        vdp.status[7] = normalPGET(SX, SY);
        if (++CX >= NX) {
            SX -= DIX * (NX - 1);
            CX = 0;
            ++CY;
            SY += DIY;
            if (CY >= ENY) finish();
        } else SX += DIX;
        setSY(SY);
        setNY(NY - CY);
    }

    private void lmmm() {
        int sx = getSX(),
                sy = getSY(),
                dx = getDX(),
                dy = getDY(),
                nx = getNX(),
                ny = getNY(),
                dix = getDIX(),
                diy = getDIY(),
                op = getLOP();
        if (sx >= modeWidth || dx >= modeWidth) {
            sx &= modeWidth - 1;
            dx &= modeWidth - 1;
            nx = 1;
        } else {
            nx = nx != 0 ? nx : modeWidth;
            nx =
                    dix == 1
                            ? Math.min(nx, modeWidth - Math.max(sx, dx))
                            : Math.min(nx, Math.min(sx, dx) + 1);
        }
        ny = ny != 0 ? ny : 1024;
        int eny = diy == 1 ? ny : Math.min(ny, Math.min(sy, dy) + 1);
        for (int cy = eny; cy > 0; --cy) {
            for (int cx = nx; cx > 0; --cx) {
                logicalPCOPY(dx, dy, sx, sy, op);
                sx += dix;
                dx += dix;
            }
            sx -= dix * nx;
            dx -= dix * nx;
            sy += diy;
            dy += diy;
        }
        setSY(sy);
        setDY(dy);
        setNY(ny - eny);
        start(nx * eny, 120, eny, 64, false);
    }

    private void lmmv() {
        int dx = getDX(),
                dy = getDY(),
                nx = getNX(),
                ny = getNY(),
                color = getCLR(),
                dix = getDIX(),
                diy = getDIY(),
                op = getLOP();
        if (dx >= modeWidth) {
            dx &= modeWidth - 1;
            nx = 1;
        } else {
            nx = nx != 0 ? nx : modeWidth;
            nx = dix == 1 ? Math.min(nx, modeWidth - dx) : Math.min(nx, dx + 1);
        }
        ny = ny != 0 ? ny : 1024;
        int eny = diy == 1 ? ny : Math.min(ny, dy + 1);
        for (int cy = eny; cy > 0; --cy) {
            for (int cx = nx; cx > 0; --cx) {
                logicalPSET(dx, dy, color, op);
                dx += dix;
            }
            dx -= dix * nx;
            dy += diy;
        }
        setDY(dy);
        setNY(ny - eny);
        start(nx * eny, 96, eny, 64, false);
    }

    private void line() {
        int dx = getDX(),
                dy = getDY(),
                nx = getNX(),
                ny = getNY(),
                color = getCLR(),
                dix = getDIX(),
                diy = getDIY(),
                op = getLOP(),
                maxX = modeWidth - 1;
        boolean yMajor = (vdp.regs[45] & 1) != 0;
        dx &= maxX;
        int minor = 0, e = 0, n;
        if (!yMajor)
            for (n = 0; n <= nx; ++n) {
                logicalPSET(dx, dy, color, op);
                dx += dix;
                if (ny > 0) {
                    e += ny;
                    if ((e << 1) >= nx) {
                        dy += diy;
                        e -= nx;
                        ++minor;
                    }
                }
                if (dx > maxX || dx < 0 || dy < 0) break;
            }
        else
            for (n = 0; n <= nx; ++n) {
                logicalPSET(dx, dy, color, op);
                dy += diy;
                if (ny > 0) {
                    e += ny;
                    if ((e << 1) >= nx) {
                        dx += dix;
                        e -= nx;
                        ++minor;
                    }
                }
                if (dx > maxX || dx < 0 || dy < 0) break;
            }
        setDY(dy);
        start(n, 112, minor, 32, false);
    }

    private void srch() {
        int sx = getSX(), sy = getSY(), color = getCLR() & pixelMask(), dix = getDIX();
        boolean equal = (vdp.regs[45] & 2) == 0;
        if (sx >= modeWidth) sx &= modeWidth - 1;
        int stopX = dix == 1 ? modeWidth : -1, x = sx;
        boolean found = false;
        do {
            int p = normalPGET(x, sy);
            if (equal ? p == color : p != color) {
                found = true;
                break;
            }
            x += dix;
        } while (x != stopX);
        vdp.status[2] = (vdp.status[2] & ~0x10) | (found ? 0x10 : 0);
        vdp.status[8] = x & 255;
        vdp.status[9] = (x >>> 8) & 1;
        start(Math.abs(x - sx) + 1, 86, 1, 50, false);
    }

    private void psetCommand() {
        int x = getDX();
        if (x >= modeWidth) x &= modeWidth - 1;
        logicalPSET(x, getDY(), getCLR(), getLOP());
        start(0, 0, 1, 40, false);
    }

    private void pointCommand() {
        int x = getSX();
        if (x >= modeWidth) x &= modeWidth - 1;
        int c = normalPGET(x, getSY());
        setCLR(c);
        vdp.status[7] = c;
        start(0, 0, 1, 40, false);
    }

    private int pixelMask() {
        return modePPB == 4 ? 3 : modePPB == 2 ? 15 : 255;
    }

    private int normalPGET(int x, int y) {
        int shift, mask;
        switch (modePPB) {
            case 2:
                shift = (x & 1) != 0 ? 0 : 4;
                x >>>= 1;
                mask = 15 << shift;
                break;
            case 4:
                shift = (3 - (x & 3)) * 2;
                x >>>= 2;
                mask = 3 << shift;
                break;
            default:
                shift = 0;
                mask = 255;
        }
        return ((vram[(y * layoutLineBytes + x) & vramMask] & 255) & mask) >>> shift;
    }

    private void logicalPSET(int x, int y, int color, int op) {
        int shift, mask;
        switch (modePPB) {
            case 2:
                shift = (x & 1) != 0 ? 0 : 4;
                x >>>= 1;
                color = (color & 15) << shift;
                mask = 15 << shift;
                break;
            case 4:
                shift = (3 - (x & 3)) * 2;
                x >>>= 2;
                color = (color & 3) << shift;
                mask = 3 << shift;
                break;
            default:
                mask = 255;
                color &= 255;
        }
        int pos = (y * layoutLineBytes + x) & vramMask;
        vram[pos] = (byte) logicalOperation(vram[pos] & 255, color, mask, op);
    }

    private void logicalPCOPY(int dx, int dy, int sx, int sy, int op) {
        int ss, ds, mask;
        switch (modePPB) {
            case 2:
                ss = (sx & 1) != 0 ? 0 : 4;
                ds = (dx & 1) != 0 ? 0 : 4;
                sx >>>= 1;
                dx >>>= 1;
                mask = 15;
                break;
            case 4:
                ss = (3 - (sx & 3)) * 2;
                ds = (3 - (dx & 3)) * 2;
                sx >>>= 2;
                dx >>>= 2;
                mask = 3;
                break;
            default:
                ss = ds = 0;
                mask = 255;
        }
        int sp = (sy * layoutLineBytes + sx) & vramMask,
                dp = (dy * layoutLineBytes + dx) & vramMask;
        int color = (((vram[sp] & 255) >>> ss) & mask) << ds;
        vram[dp] = (byte) logicalOperation(vram[dp] & 255, color, mask << ds, op);
    }

    private int logicalOperation(int dest, int src, int mask, int op) {
        if ((op & 8) != 0 && src == 0) return dest;
        switch (op & 7) {
            case 0:
                return (dest & ~mask) | src;
            case 1:
                return dest & (src | ~mask);
            case 2:
                return dest | src;
            case 3:
                return dest ^ src;
            case 4:
                return (dest & ~mask) | (~src & mask);
            default:
                return (dest & ~mask) | src;
        }
    }

    private void start(long pixels, int cpp, long lines, int cpl, boolean infinite) {
        ce = true;
        writeHandler = readHandler = Handler.NONE;
        if (infinite) finishingCycle = -1;
        else if (turboClockMulti == 0) finishingCycle = 0;
        else
            finishingCycle =
                    vdp.getVDPCycles()
                            + (long)
                                    ((pixels * cpp * DURATION_FACTOR + lines * cpl)
                                            / turboClockMulti);
    }

    private void writeStart(Handler h) {
        start(0, 0, 0, 0, true);
        CX = CY = 0;
        writeHandler = h;
        tr = true;
        if (writeReady) {
            dispatchWrite(getCLR());
            writeReady = false;
        }
    }

    private void readStart(Handler h) {
        start(0, 0, 0, 0, true);
        CX = CY = 0;
        readHandler = h;
        tr = true;
        dispatchRead();
    }

    private void dispatchWrite(int v) {
        if (writeHandler == Handler.HMMC_WRITE) hmmcNextWrite(v);
        else if (writeHandler == Handler.LMMC_WRITE) lmmcNextWrite(v);
    }

    private void dispatchRead() {
        if (readHandler == Handler.LMCM_READ) lmcmNextRead();
    }

    private void stop() {
        finish();
    }

    private void finish() {
        ce = false;
        writeHandler = Handler.NONE;
        writeReady = false;
        readHandler = Handler.NONE;
        vdp.regs[46] &= 15;
    }

    public void execute() {
        updateStatus();
    }

    public void writeData(int value) {
        value &= 255;
        vdp.status[7] = value;
        if (writeHandler != Handler.NONE) dispatchWrite(value);
        else {
            writeReady = true;
            tr = false;
        }
        updateStatusBits();
    }

    public int readData() {
        int res = vdp.status[7] & 255;
        if (readHandler != Handler.NONE) dispatchRead();
        else tr = false;
        updateStatusBits();
        return res;
    }

    public void updateStatus() {
        if (ce
                && finishingCycle >= 0
                && (finishingCycle == 0 || vdp.getVDPCycles() >= finishingCycle)) finish();
        updateStatusBits();
    }

    private void updateStatusBits() {
        vdp.status[2] = (vdp.status[2] & ~0x81) | (tr ? 0x80 : 0) | (ce ? 1 : 0);
    }
}
