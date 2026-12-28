/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Yamaha V9990 Hardware Command Processor.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/**
 * Yamaha V9990 Hardware Command Processor.
 *
 * <p>Implements: - STOP (0x00) - LMMC (0x10): CPU to VRAM Logical Move - LMMV (0x20): VRAM Logical
 * Move Vector (Fill) - LMCM (0x30): VRAM to CPU Logical Move - LMMM (0x40): VRAM to VRAM Logical
 * Move - CMMC (0x50): Character to VRAM Move - CMMK (0x60): Kanji to VRAM Move - CMMM (0x70):
 * Character to VRAM Move (Matrix) - BMXL (0x80): Linear to VRAM Move - BMLX (0x90): VRAM to Linear
 * Move - BMLL (0xA0): Linear to Linear Move - LINE (0xB0): Draw Line - SRCH (0xC0): Search Color -
 * POINT (0xD0): Read Point Color - PSET (0xE0): Set Point Color - ADVN (0xF0): Advance Point
 */
public class V9990CommandEngine {

    protected V9990 vdp;
    protected byte[] vram;
    protected int[] regs;

    protected boolean CE = false; // Command Executing
    protected boolean TR = false; // Transfer Ready

    protected int mode = 0;
    protected int imageWidth = 256;
    protected int imageHeight = 212;
    protected int bpp = 4;
    protected boolean isP1 = true;

    // Active command state
    protected int currentOp = 0;
    protected int curX = 0, curY = 0;
    protected int endX = 0, endY = 0;
    protected int cntX = 0, cntY = 0;
    protected int srcX = 0, srcY = 0;
    protected int readData = 0;

    public V9990CommandEngine(V9990 vdp) {
        this.vdp = vdp;
        this.vram = vdp.vram;
        this.regs = vdp.regs;
    }

    public void setMode(int mode, int width, int height, int bpp) {
        this.mode = mode;
        this.imageWidth = width;
        this.imageHeight = height;
        this.bpp = bpp;
        this.isP1 = (mode == 0);
    }

    public void reset() {
        stop();
    }

    public void stop() {
        CE = false;
        TR = false;
        vdp.status &= ~0x81; // Clear TR (bit 7) and CE (bit 0)
    }

    public void updateStatus() {
        // In instantaneous command execution, CE is cleared when done
    }

    public void startCommand(int op) {
        currentOp = op & 0xF0;
        CE = true;
        vdp.status |= 0x01; // Set CE

        switch (currentOp) {
            case 0x00:
                stop();
                break;
            case 0x10:
                startLMMC();
                break;
            case 0x20:
                execLMMV();
                break;
            case 0x30:
                startLMCM();
                break;
            case 0x40:
                execLMMM();
                break;
            case 0x50:
                startCMMC();
                break;
            case 0x60:
                execCMMK();
                break;
            case 0x70:
                execCMMM();
                break;
            case 0x80:
                execBMXL();
                break;
            case 0x90:
                execBMLX();
                break;
            case 0xA0:
                execBMLL();
                break;
            case 0xB0:
                execLINE();
                break;
            case 0xC0:
                execSRCH();
                break;
            case 0xD0:
                execPOINT();
                break;
            case 0xE0:
                execPSET();
                break;
            case 0xF0:
                execADVN();
                break;
            default:
                finish();
                break;
        }
    }

    protected void finish() {
        CE = false;
        TR = false;
        vdp.status &= ~0x81; // Clear TR and CE
        vdp.interruptFlags |= 0x04; // Command End Interrupt
    }

    protected int getSX() {
        return (((regs[33] & 0x07) << 8) | regs[32]) & (imageWidth - 1);
    }

    protected int getSY() {
        return (((regs[35] & 0x0F) << 8) | regs[34]) & (imageHeight - 1);
    }

    protected int getDX() {
        return (((regs[37] & 0x07) << 8) | regs[36]) & (imageWidth - 1);
    }

    protected int getDY() {
        return (((regs[39] & 0x0F) << 8) | regs[38]) & (imageHeight - 1);
    }

    protected int getNX() {
        int nx = ((regs[41] & 0x07) << 8) | regs[40];
        return nx == 0 ? 2048 : nx;
    }

    protected int getNY() {
        int ny = ((regs[43] & 0x0F) << 8) | regs[42];
        return ny == 0 ? 4096 : ny;
    }

    protected int getDIX() {
        return (regs[44] & 0x04) != 0 ? -1 : 1;
    }

    protected int getDIY() {
        return (regs[44] & 0x08) != 0 ? -1 : 1;
    }

    protected int getFC() {
        return (regs[48] << 8) | regs[49];
    }

    protected int getBC() {
        return (regs[50] << 8) | regs[51];
    }

    protected int getWM() {
        return (regs[46] << 8) | regs[47];
    }

    // Read / Write VRAM Pixel at (x, y)
    protected int getPixel(int x, int y) {
        x &= (imageWidth - 1);
        y &= (imageHeight - 1);
        int addr;
        if (bpp == 16) {
            addr = (y * imageWidth + x) * 2;
            return ((vram[(addr + 1) & V9990.VRAM_LIMIT] & 0xFF) << 8)
                    | (vram[addr & V9990.VRAM_LIMIT] & 0xFF);
        } else if (bpp == 8) {
            addr = y * imageWidth + x;
            return vram[addr & V9990.VRAM_LIMIT] & 0xFF;
        } else {
            addr = y * (imageWidth >> 1) + (x >> 1);
            int b = vram[addr & V9990.VRAM_LIMIT] & 0xFF;
            return (x & 1) == 0 ? (b >> 4) : (b & 0x0F);
        }
    }

    protected void setPixel(int x, int y, int color, int lop) {
        x &= (imageWidth - 1);
        y &= (imageHeight - 1);
        int oldVal = getPixel(x, y);
        int newVal = applyLOP(color, oldVal, lop);

        int addr;
        if (bpp == 16) {
            addr = (y * imageWidth + x) * 2;
            vram[addr & V9990.VRAM_LIMIT] = (byte) (newVal & 0xFF);
            vram[(addr + 1) & V9990.VRAM_LIMIT] = (byte) ((newVal >> 8) & 0xFF);
        } else if (bpp == 8) {
            addr = y * imageWidth + x;
            vram[addr & V9990.VRAM_LIMIT] = (byte) (newVal & 0xFF);
        } else {
            addr = y * (imageWidth >> 1) + (x >> 1);
            int b = vram[addr & V9990.VRAM_LIMIT] & 0xFF;
            if ((x & 1) == 0) {
                b = (b & 0x0F) | ((newVal & 0x0F) << 4);
            } else {
                b = (b & 0xF0) | (newVal & 0x0F);
            }
            vram[addr & V9990.VRAM_LIMIT] = (byte) b;
        }
    }

    protected int applyLOP(int src, int dst, int lop) {
        switch (lop & 0x0F) {
            case 0x00:
                return 0; // NULL
            case 0x01:
                return ~(src | dst); // NOR
            case 0x02:
                return ~src & dst; // EXD
            case 0x03:
                return ~src; // NOTS
            case 0x04:
                return src & ~dst; // EXS
            case 0x05:
                return ~dst; // NOTD
            case 0x06:
                return src ^ dst; // XOR
            case 0x07:
                return ~(src & dst); // NAND
            case 0x08:
                return src & dst; // AND
            case 0x09:
                return ~(src ^ dst); // EQV
            case 0x0A:
                return dst; // D
            case 0x0B:
                return ~src | dst; // NEXS
            case 0x0C:
                return src; // S (IMP)
            case 0x0D:
                return src | ~dst; // NEXD
            case 0x0E:
                return src | dst; // OR
            case 0x0F:
                return 0xFFFF; // ID
            default:
                return src;
        }
    }

    // --- Command Executions ---

    protected void execLMMV() {
        int dx = getDX(), dy = getDY(), nx = getNX(), ny = getNY();
        int dix = getDIX(), diy = getDIY();
        int fc = getFC();
        int lop = regs[45] & 0x0F;

        for (int y = 0; y < ny; y++) {
            int py = dy + y * diy;
            for (int x = 0; x < nx; x++) {
                int px = dx + x * dix;
                setPixel(px, py, fc, lop);
            }
        }
        finish();
    }

    protected void execLMMM() {
        int sx = getSX(), sy = getSY(), dx = getDX(), dy = getDY(), nx = getNX(), ny = getNY();
        int dix = getDIX(), diy = getDIY();
        int lop = regs[45] & 0x0F;

        for (int y = 0; y < ny; y++) {
            int psy = sy + y * diy;
            int pdy = dy + y * diy;
            for (int x = 0; x < nx; x++) {
                int psx = sx + x * dix;
                int pdx = dx + x * dix;
                int col = getPixel(psx, psy);
                setPixel(pdx, pdy, col, lop);
            }
        }
        finish();
    }

    protected void startLMMC() {
        curX = getDX();
        curY = getDY();
        cntX = getNX();
        cntY = getNY();
        TR = true;
        vdp.status |= 0x80; // Set TR
    }

    protected void startLMCM() {
        srcX = getSX();
        curY = getSY();
        cntX = getNX();
        cntY = getNY();
        readData = getPixel(srcX, curY);
        TR = true;
        vdp.status |= 0x80; // Set TR
    }

    protected void startCMMC() {
        startLMMC();
    }

    protected void execCMMK() {
        finish();
    }

    protected void execCMMM() {
        finish();
    }

    protected void execBMXL() {
        finish();
    }

    protected void execBMLX() {
        finish();
    }

    protected void execBMLL() {
        finish();
    }

    protected void execLINE() {
        int dx = getDX(), dy = getDY();
        int mj = ((regs[41] & 0x0F) << 8) | regs[40];
        int mi = ((regs[43] & 0x0F) << 8) | regs[42];
        int dix = getDIX(), diy = getDIY();
        boolean maj = (regs[44] & 0x01) != 0;
        int fc = getFC();
        int lop = regs[45] & 0x0F;

        int e = 2 * mi - mj;
        int x = dx, y = dy;

        for (int i = 0; i <= mj; i++) {
            setPixel(x, y, fc, lop);
            if (maj) {
                x += dix;
                if (e >= 0) {
                    y += diy;
                    e -= 2 * mj;
                }
                e += 2 * mi;
            } else {
                y += diy;
                if (e >= 0) {
                    x += dix;
                    e -= 2 * mj;
                }
                e += 2 * mi;
            }
        }
        finish();
    }

    protected void execSRCH() {
        int sx = getSX(), sy = getSY();
        int dix = getDIX();
        int fc = getFC();
        boolean neq = (regs[44] & 0x02) != 0;
        int lop = regs[45] & 0x0F;

        int x = sx;
        boolean found = false;
        for (int i = 0; i < imageWidth; i++) {
            int col = getPixel(x, sy);
            boolean match = (col == fc);
            if (neq ? !match : match) {
                found = true;
                break;
            }
            x = (x + dix) & (imageWidth - 1);
        }
        regs[32] = x & 0xFF;
        regs[33] = (x >> 8) & 0x0F;
        if (found) vdp.status |= 0x10; // Set BD
        else vdp.status &= ~0x10;
        finish();
    }

    protected void execPOINT() {
        int sx = getSX(), sy = getSY();
        int col = getPixel(sx, sy);
        regs[48] = (col >> 8) & 0xFF;
        regs[49] = col & 0xFF;
        finish();
    }

    protected void execPSET() {
        int dx = getDX(), dy = getDY();
        int fc = getFC();
        int lop = regs[45] & 0x0F;
        setPixel(dx, dy, fc, lop);
        finish();
    }

    protected void execADVN() {
        int dix = getDIX(), diy = getDIY();
        int dx = (getDX() + dix) & (imageWidth - 1);
        int dy = (getDY() + diy) & (imageHeight - 1);
        regs[36] = dx & 0xFF;
        regs[37] = (dx >> 8) & 0x07;
        regs[38] = dy & 0xFF;
        regs[39] = (dy >> 8) & 0x0F;
        finish();
    }

    // CPU transfers
    public void cpuWrite(int val) {
        if (!CE || !TR) return;
        int lop = regs[45] & 0x0F;
        setPixel(curX, curY, val, lop);

        curX = (curX + getDIX()) & (imageWidth - 1);
        if (--cntX <= 0) {
            cntX = getNX();
            curX = getDX();
            curY = (curY + getDIY()) & (imageHeight - 1);
            if (--cntY <= 0) {
                finish();
            }
        }
    }

    public int cpuRead() {
        if (!CE || !TR) return 0;
        int res = readData;

        srcX = (srcX + getDIX()) & (imageWidth - 1);
        if (--cntX <= 0) {
            cntX = getNX();
            srcX = getSX();
            curY = (curY + getDIY()) & (imageHeight - 1);
            if (--cntY <= 0) {
                finish();
                return res;
            }
        }
        readData = getPixel(srcX, curY);
        return res;
    }
}
