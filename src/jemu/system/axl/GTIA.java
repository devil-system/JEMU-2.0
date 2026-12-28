/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the GTIA hardware component for Atari XL/XE.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.axl;

import jemu.core.renderer.Renderer;
import jemu.ui.Display;
import java.util.Arrays;

public class GTIA extends Renderer implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    protected static final boolean DEBUG_PALETTE = false;
    public static final int IO_HPOSP0 = 0xD000;
    public static final int IO_HPOSP1 = 0xD001;
    public static final int IO_HPOSP2 = 0xD002;
    public static final int IO_HPOSP3 = 0xD003;
    public static final int IO_HPOSM0 = 0xD004;
    public static final int IO_HPOSM1 = 0xD005;
    public static final int IO_HPOSM2 = 0xD006;
    public static final int IO_HPOSM3 = 0xD007;
    public static final int IO_SIZEP0 = 0xD008;
    public static final int IO_SIZEP1 = 0xD009;
    public static final int IO_SIZEP2 = 0xD00A;
    public static final int IO_SIZEP3 = 0xD00B;
    public static final int IO_SIZEM = 0xD00C;
    public static final int IO_GRAFP0 = 0xD00D;
    public static final int IO_GRAFP1 = 0xD00E;
    public static final int IO_GRAFP2 = 0xD00F;
    public static final int IO_GRAFP3 = 0xD010;
    public static final int IO_GRAFM = 0xD011;
    public static final int IO_COLPM0 = 0xD012;
    public static final int IO_COLPM1 = 0xD013;
    public static final int IO_COLPM2 = 0xD014;
    public static final int IO_COLPM3 = 0xD015;
    public static final int IO_COLPF0 = 0xD016;
    public static final int IO_COLPF1 = 0xD017;
    public static final int IO_COLPF2 = 0xD018;
    public static final int IO_COLPF3 = 0xD019;
    public static final int IO_COLBK = 0xD01A;
    public static final int IO_PRIOR = 0xD01B;
    public static final int IO_VDELAY = 0xD01C;
    public static final int IO_GRACTL = 0xD01D;
    public static final int IO_HITCLR = 0xD01E;
    public static final int IO_CONSOL = 0xD01F;

    public static final int PRIO_BKG = 0x00;
    public static final int PRIO_PF0 = 0x01;
    public static final int PRIO_PF1 = 0x02;
    public static final int PRIO_PF2 = 0x04;
    public static final int PRIO_PF3 = 0x08;
    public static final int PRIO_PM0 = 0x10;
    public static final int PRIO_PM1 = 0x20;
    public static final int PRIO_PM2 = 0x40;
    public static final int PRIO_PM3 = 0x80;
    protected Atari800XL atari;
    protected boolean rendering = true;
    protected byte[] videoPixels;
    protected int[] videoPriority;
    protected int[] palette;
    protected int[] trigPhysical = {1, 1, 1, 1};
    protected int[] writeRegs = new int[0x12];
    protected int consolKeys = 0x07;
    protected int consolSpeaker = 0x00;

    public GTIA(Atari800XL atari) {
        super("GTIA");
        this.atari = atari;
        videoPixels = new byte[Atari800XL.PIXELS_PER_LINE * Atari800XL.LINES_PER_SCREEN];
        videoPriority = new int[Atari800XL.PIXELS_PER_LINE * Atari800XL.LINES_PER_SCREEN];
        palette = AtariPalette.createPalette();
    }

    @Override
    public void reset() {
        Arrays.fill(videoPixels, (byte) 0);
        Arrays.fill(videoPriority, 0);
        Arrays.fill(writeRegs, 0);
        trigPhysical = new int[] {1, 1, 1, 1};
        consolSpeaker = 0x00;
    }

    public void setRendering(boolean value) {
        rendering = value;
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
    }

    public void putPixel(int index, int color, int priorityMask) {
        if (index >= 0 && index < videoPixels.length) {
            videoPixels[index] = (byte) (color & 0xFF);
            videoPriority[index] = priorityMask;
        }
    }

    public void fillLine(int scanLine, int x, int width, int color, int priorityMask) {
        int base = scanLine * Atari800XL.PIXELS_PER_LINE + x;
        byte c = (byte) (color & 0xFF);
        int end = Math.min(base + width, videoPixels.length);
        for (int i = Math.max(base, 0); i < end; i++) {
            videoPixels[i] = c;
            videoPriority[i] = priorityMask;
        }
    }

    // Helper für pixel-perfekten VDELAY
    private int pmAddrHiRes(int pmBase, int offset, int y, int vdelayMask, int vdelay) {
        int lineIndex = y - ((vdelay & vdelayMask) != 0 ? 1 : 0);
        return ((pmBase & 0xF800) + offset + lineIndex) & 0xFFFF;
    }

    private int pmAddrLoRes(int pmBase, int offset, int y, int vdelayMask, int vdelay) {
        int lineIndex = (y >> 1) - ((vdelay & vdelayMask) != 0 ? 1 : 0);
        return ((pmBase & 0xFC00) + offset + lineIndex) & 0xFFFF;
    }

    public void renderPlayerMissiles(int scanLine) {
        if (scanLine >= 248) return;

        AtariMemory mem = atari.getAtariMemory();
        byte[] ram = mem.getRam();
        int dmactl = ram[ANTIC.IO_DMACTL] & 0xFF;
        int gractl = ram[IO_GRACTL] & 0xFF;
        int vdelay = ram[IO_VDELAY] & 0xFF;

        boolean pmDmaP = (dmactl & 0x08) != 0 && (gractl & 0x02) != 0;
        boolean pmDmaM = (dmactl & 0x04) != 0 && (gractl & 0x01) != 0;
        boolean hiRes = (dmactl & 0x10) != 0;
        int pmBase = (ram[ANTIC.IO_PMBASE] & 0xFF) << 8;

        int mode = atari.getANTIC().getCurrentDLCommand() & 0x0F;
        int prior = ram[IO_PRIOR] & 0xFF;
        boolean special = (mode == 0x02 || mode == 0x03 || mode == 0x0F) && (prior & 0xC0) == 0;

        int data;
        int mask;

        // --- PLAYER 3 ---
        if (pmDmaP) {
            data =
                    hiRes
                            ? mem.readByte(pmAddrHiRes(pmBase, 1792, scanLine, 0x80, vdelay))
                            : mem.readByte(pmAddrLoRes(pmBase, 896, scanLine, 0x80, vdelay));
            writeRegs[0x10] = data;
        } else {
            data = writeRegs[0x10];
        }
        int hpos = writeRegs[0x03];
        if (data != 0 && hpos != 0) {
            int start = scanLine * Atari800XL.PIXELS_PER_LINE + hpos * 2;
            if ((prior & 0x01) != 0) mask = PRIO_PM0 | PRIO_PM1 | PRIO_PM2;
            else if ((prior & 0x02) != 0)
                mask = PRIO_PM0 | PRIO_PM1 | PRIO_PF0 | PRIO_PF1 | PRIO_PF2 | PRIO_PF3 | PRIO_PM2;
            else if ((prior & 0x04) != 0)
                mask = PRIO_PF0 | PRIO_PF1 | PRIO_PF2 | PRIO_PF3 | PRIO_PM0 | PRIO_PM1 | PRIO_PM2;
            else if ((prior & 0x08) != 0)
                mask = PRIO_PF0 | PRIO_PF1 | PRIO_PM0 | PRIO_PM1 | PRIO_PM2;
            else mask = 0x00;

            int col =
                    drawPlayer(
                            ram[IO_COLPM3],
                            writeRegs[0x0B],
                            data,
                            mask,
                            PRIO_PM3,
                            start,
                            special,
                            0);
            ram[IO_HPOSM3] |= (col & 0x0F);
        }

        // --- PLAYER 2 ---
        if (pmDmaP) {
            data =
                    hiRes
                            ? mem.readByte(pmAddrHiRes(pmBase, 1536, scanLine, 0x40, vdelay))
                            : mem.readByte(pmAddrLoRes(pmBase, 768, scanLine, 0x40, vdelay));
            writeRegs[0x0F] = data;
        } else {
            data = writeRegs[0x0F];
        }
        hpos = writeRegs[0x02];
        if (data != 0 && hpos != 0) {
            int start = scanLine * Atari800XL.PIXELS_PER_LINE + hpos * 2;
            if ((prior & 0x01) != 0) mask = PRIO_PM0 | PRIO_PM1;
            else if ((prior & 0x02) != 0)
                mask = PRIO_PM0 | PRIO_PM1 | PRIO_PF0 | PRIO_PF1 | PRIO_PF2 | PRIO_PF3;
            else if ((prior & 0x04) != 0)
                mask = PRIO_PF0 | PRIO_PF1 | PRIO_PF2 | PRIO_PF3 | PRIO_PM0 | PRIO_PM1;
            else if ((prior & 0x08) != 0) mask = PRIO_PF0 | PRIO_PF1 | PRIO_PM0 | PRIO_PM1;
            else mask = 0x00;

            int col =
                    drawPlayer(
                            ram[IO_COLPM2],
                            writeRegs[0x0A],
                            data,
                            mask,
                            PRIO_PM2,
                            start,
                            special,
                            (prior & 0x20) != 0 ? PRIO_PM3 : 0);
            ram[IO_HPOSM2] |= (col & 0x0F);
            if ((col & PRIO_PM3) != 0) ram[IO_GRAFP2] |= 0x04;
            ram[IO_GRAFP1] |= ((col >> 4) & ~0x04) & 0xFF;
        }

        // --- PLAYER 1 ---
        if (pmDmaP) {
            data =
                    hiRes
                            ? mem.readByte(pmAddrHiRes(pmBase, 1280, scanLine, 0x20, vdelay))
                            : mem.readByte(pmAddrLoRes(pmBase, 640, scanLine, 0x20, vdelay));
            writeRegs[0x0E] = data;
        } else {
            data = writeRegs[0x0E];
        }
        hpos = writeRegs[0x01];
        if (data != 0 && hpos != 0) {
            int start = scanLine * Atari800XL.PIXELS_PER_LINE + hpos * 2;
            if ((prior & 0x01) != 0) mask = PRIO_PM0;
            else if ((prior & 0x02) != 0) mask = PRIO_PM0;
            else if ((prior & 0x04) != 0)
                mask = PRIO_PF0 | PRIO_PF1 | PRIO_PF2 | PRIO_PF3 | PRIO_PM0;
            else if ((prior & 0x08) != 0) mask = PRIO_PF0 | PRIO_PF1 | PRIO_PM0;
            else mask = 0x00;

            int col =
                    drawPlayer(
                            ram[IO_COLPM1],
                            writeRegs[0x09],
                            data,
                            mask,
                            PRIO_PM1,
                            start,
                            special,
                            0);
            ram[IO_HPOSM1] |= (col & 0x0F);
            if ((col & PRIO_PM3) != 0) ram[IO_GRAFP2] |= 0x02;
            if ((col & PRIO_PM2) != 0) ram[IO_GRAFP1] |= 0x02;
            ram[IO_GRAFP0] |= ((col >> 4) & ~0x02) & 0xFF;
        }

        // --- PLAYER 0 ---
        if (pmDmaP) {
            data =
                    hiRes
                            ? mem.readByte(pmAddrHiRes(pmBase, 1024, scanLine, 0x10, vdelay))
                            : mem.readByte(pmAddrLoRes(pmBase, 512, scanLine, 0x10, vdelay));
            writeRegs[0x0D] = data;
        } else {
            data = writeRegs[0x0D];
        }
        hpos = writeRegs[0x00];
        if (data != 0 && hpos != 0) {
            int start = scanLine * Atari800XL.PIXELS_PER_LINE + hpos * 2;
            if ((prior & 0x01) != 0) mask = 0x00;
            else if ((prior & 0x02) != 0) mask = 0x00;
            else if ((prior & 0x04) != 0) mask = PRIO_PF0 | PRIO_PF1 | PRIO_PF2 | PRIO_PF3;
            else if ((prior & 0x08) != 0) mask = PRIO_PF0 | PRIO_PF1;
            else mask = 0x00;

            int col =
                    drawPlayer(
                            ram[IO_COLPM0],
                            writeRegs[0x08],
                            data,
                            mask,
                            PRIO_PM0,
                            start,
                            special,
                            (prior & 0x20) != 0 ? PRIO_PM1 : 0);
            ram[IO_HPOSM0] |= (col & 0x0F);
            if ((col & PRIO_PM3) != 0) ram[IO_GRAFP2] |= 0x01;
            if ((col & PRIO_PM2) != 0) ram[IO_GRAFP1] |= 0x01;
            if ((col & PRIO_PM1) != 0) ram[IO_GRAFP0] |= 0x01;
            ram[IO_SIZEM] |= ((col >> 4) & ~0x01) & 0xFF;
        }

        // --- MISSILES ---
        if (pmDmaM) {
            data =
                    hiRes
                            ? mem.readByte(pmAddrHiRes(pmBase, 768, scanLine, 0x08, vdelay))
                            : mem.readByte(pmAddrLoRes(pmBase, 384, scanLine, 0x08, vdelay));
            writeRegs[0x11] = data;
        } else {
            data = writeRegs[0x11];
        }

        boolean fifth = (prior & 0x10) != 0;

        // M3
        hpos = writeRegs[0x07];
        if ((data & 0xC0) != 0 && hpos != 0) {
            int start = scanLine * Atari800XL.PIXELS_PER_LINE + hpos * 2;
            if ((prior & 0x01) != 0)
                mask =
                        fifth
                                ? PRIO_PM0 | PRIO_PM1 | PRIO_PM2 | PRIO_PM3
                                : PRIO_PM0 | PRIO_PM1 | PRIO_PM2;
            else if ((prior & 0x02) != 0)
                mask =
                        fifth
                                ? PRIO_PM0 | PRIO_PM1
                                : PRIO_PM0 | PRIO_PM1 | PRIO_PF0 | PRIO_PF1 | PRIO_PF2 | PRIO_PF3
                                        | PRIO_PM2;
            else if ((prior & 0x04) != 0)
                mask =
                        fifth
                                ? 0x00
                                : PRIO_PF0 | PRIO_PF1 | PRIO_PF2 | PRIO_PF3 | PRIO_PM0 | PRIO_PM1
                                        | PRIO_PM2;
            else if ((prior & 0x08) != 0)
                mask =
                        fifth
                                ? PRIO_PM0 | PRIO_PM1 | PRIO_PM2 | PRIO_PM3
                                : PRIO_PF0 | PRIO_PF1 | PRIO_PM0 | PRIO_PM1 | PRIO_PM2;
            else mask = 0x00;

            int col =
                    drawMissile(
                            3,
                            fifth ? ram[IO_COLPF3] : ram[IO_COLPM3],
                            writeRegs[0x0C],
                            data,
                            mask,
                            start,
                            special);
            ram[IO_HPOSP3] |= (col & 0x0F);
            ram[IO_SIZEP3] |= ((col >> 4) & 0xFF);
        }

        // M2
        hpos = writeRegs[0x06];
        if ((data & 0x30) != 0 && hpos != 0) {
            int start = scanLine * Atari800XL.PIXELS_PER_LINE + hpos * 2;
            if ((prior & 0x01) != 0)
                mask = fifth ? PRIO_PM0 | PRIO_PM1 | PRIO_PM2 | PRIO_PM3 : PRIO_PM0 | PRIO_PM1;
            else if ((prior & 0x02) != 0)
                mask =
                        fifth
                                ? PRIO_PM0 | PRIO_PM1
                                : PRIO_PM0 | PRIO_PM1 | PRIO_PF0 | PRIO_PF1 | PRIO_PF2 | PRIO_PF3;
            else if ((prior & 0x04) != 0)
                mask =
                        fifth
                                ? 0x00
                                : PRIO_PF0 | PRIO_PF1 | PRIO_PF2 | PRIO_PF3 | PRIO_PM0 | PRIO_PM1;
            else if ((prior & 0x08) != 0)
                mask =
                        fifth
                                ? PRIO_PM0 | PRIO_PM1 | PRIO_PM2 | PRIO_PM3
                                : PRIO_PF0 | PRIO_PF1 | PRIO_PM0 | PRIO_PM1;
            else mask = 0x00;

            int col =
                    drawMissile(
                            2,
                            fifth ? ram[IO_COLPF3] : ram[IO_COLPM2],
                            writeRegs[0x0C],
                            data,
                            mask,
                            start,
                            special);
            ram[IO_HPOSP2] |= (col & 0x0F);
            ram[IO_SIZEP2] |= ((col >> 4) & 0xFF);
        }

        // M1
        hpos = writeRegs[0x05];
        if ((data & 0x0C) != 0 && hpos != 0) {
            int start = scanLine * Atari800XL.PIXELS_PER_LINE + hpos * 2;
            if ((prior & 0x01) != 0)
                mask = fifth ? PRIO_PM0 | PRIO_PM1 | PRIO_PM2 | PRIO_PM3 : PRIO_PM0;
            else if ((prior & 0x02) != 0) mask = fifth ? PRIO_PM0 | PRIO_PM1 : PRIO_PM0;
            else if ((prior & 0x04) != 0)
                mask = fifth ? 0x00 : PRIO_PF0 | PRIO_PF1 | PRIO_PF2 | PRIO_PF3 | PRIO_PM0;
            else if ((prior & 0x08) != 0)
                mask =
                        fifth
                                ? PRIO_PM0 | PRIO_PM1 | PRIO_PM2 | PRIO_PM3
                                : PRIO_PF0 | PRIO_PF1 | PRIO_PM0;
            else mask = 0x00;

            int col =
                    drawMissile(
                            1,
                            fifth ? ram[IO_COLPF3] : ram[IO_COLPM1],
                            writeRegs[0x0C],
                            data,
                            mask,
                            start,
                            special);
            ram[IO_HPOSP1] |= (col & 0x0F);
            ram[IO_SIZEP1] |= ((col >> 4) & 0xFF);
        }

        // M0
        hpos = writeRegs[0x04];
        if ((data & 0x03) != 0 && hpos != 0) {
            int start = scanLine * Atari800XL.PIXELS_PER_LINE + hpos * 2;
            if ((prior & 0x01) != 0)
                mask = fifth ? PRIO_PM0 | PRIO_PM1 | PRIO_PM2 | PRIO_PM3 : 0x00;
            else if ((prior & 0x02) != 0) mask = fifth ? PRIO_PM0 | PRIO_PM1 : 0x00;
            else if ((prior & 0x04) != 0)
                mask = fifth ? 0x00 : PRIO_PF0 | PRIO_PF1 | PRIO_PF2 | PRIO_PF3;
            else if ((prior & 0x08) != 0)
                mask = fifth ? PRIO_PM0 | PRIO_PM1 | PRIO_PM2 | PRIO_PM3 : PRIO_PF0 | PRIO_PF1;
            else mask = 0x00;

            int col =
                    drawMissile(
                            0,
                            fifth ? ram[IO_COLPF3] : ram[IO_COLPM0],
                            writeRegs[0x0C],
                            data,
                            mask,
                            start,
                            special);
            ram[IO_HPOSP0] |= (col & 0x0F);
            ram[IO_SIZEP0] |= ((col >> 4) & 0xFF);
        }
    }

    protected int drawPlayer(
            int color,
            int size,
            int data,
            int priorityMask,
            int priorityBit,
            int start,
            boolean special,
            int overlap) {
        int mask = 0x80;
        int collision = 0;
        int step = ((size & 0x03) == 0x01) ? 4 : (((size & 0x03) == 0x03) ? 8 : 2);
        int cColor = color & 0xFF;

        // 5. Player Feature (Schatten des Babys)
        int pf3Color = atari.getAtariMemory().getRam()[IO_COLPF3] & 0xFF;

        int idx = start;
        while (mask != 0) {
            if ((data & mask) != 0) {
                for (int o = 0; o < step; o++) {
                    int pi = idx + o;
                    if (pi >= 0 && pi < videoPixels.length) {
                        int p = videoPriority[pi] & 0xFF;
                        collision |= p;

                        int drawColor = (overlap != 0 && (p & overlap) != 0) ? pf3Color : cColor;

                        // 1. GTIA BUG: Umgeht das PRIOR Register bei PF1 komplett!
                        if (special && (p & PRIO_PF1) != 0) {
                            videoPixels[pi] =
                                    (byte) (((videoPixels[pi] & 0x0F) | (drawColor & 0xF0)) & 0xFF);
                        }
                        // 2. Ansonsten: Nur zeichnen, wenn die Prioritätsmaske es erlaubt (für BKG,
                        // etc.)
                        else if ((p & priorityMask) == 0) {
                            videoPixels[pi] = (byte) drawColor;
                        }

                        videoPriority[pi] = (byte) (p | priorityBit);
                    }
                }
            }
            idx += step;
            mask >>= 1;
        }
        if (special) {
            collision =
                    (collision & ~(PRIO_PF1 | PRIO_PF2))
                            | ((collision & PRIO_PF1) != 0 ? PRIO_PF2 : 0);
        }
        return collision & 0xFF;
    }

    protected int drawMissile(
            int number,
            int color,
            int size,
            int data,
            int priorityMask,
            int start,
            boolean special) {
        int collision = 0;
        int cColor = color & 0xFF;
        int shifted = number * 2;
        int mask = (0x02 << shifted) & 0xFF;
        int sizeBits = size & (0x03 << shifted);
        int width = (sizeBits == (0x01 << shifted)) ? 4 : ((sizeBits == (0x03 << shifted)) ? 8 : 2);
        int priorityBit = PRIO_PM0 << number;

        for (int i = 0; i < 2; i++) {
            if ((data & mask) != 0) {
                int base = start + (i * width);
                for (int o = 0; o < width; o++) {
                    int pi = base + o;
                    if (pi >= 0 && pi < videoPixels.length) {
                        int p = videoPriority[pi] & 0xFF;
                        collision |= p;

                        if (special && (p & PRIO_PF1) != 0) {
                            videoPixels[pi] =
                                    (byte) (((videoPixels[pi] & 0x0F) | (cColor & 0xF0)) & 0xFF);
                        } else if ((p & priorityMask) == 0) {
                            videoPixels[pi] = (byte) cColor;
                        }

                        videoPriority[pi] = (byte) (p | priorityBit);
                    }
                }
            }
            mask >>= 1;
        }
        if (special) {
            collision =
                    (collision & ~(PRIO_PF1 | PRIO_PF2))
                            | ((collision & PRIO_PF1) != 0 ? PRIO_PF2 : 0);
        }
        return collision & 0xFF;
    }

    public void updateDisplay() {
        if (!rendering || pixels == null) return;

        if (DEBUG_PALETTE) {
            for (int i = 0; i < 256; i++) {
                int x = (i % 16) * 20;
                int y = (i / 16) * 20;
                for (int dy = 0; dy < 20; dy++) {
                    for (int dx = 0; dx < 20; dx++) {
                        int idx = (y + dy) * Atari800XL.VIEW_W + (x + dx);
                        if (idx < pixels.length) pixels[idx] = palette[i];
                    }
                }
            }
            return;
        }
        for (int y = 0; y < Atari800XL.VIEW_H; y++) {
            int srcRow = (Atari800XL.VIEW_Y + y) * Atari800XL.PIXELS_PER_LINE + Atari800XL.VIEW_X;
            int dstRow = y * Atari800XL.VIEW_W;
            for (int x = 0; x < Atari800XL.VIEW_W; x++) {
                int idx = srcRow + x;
                int c = (idx >= 0 && idx < videoPixels.length) ? (videoPixels[idx] & 0xFF) : 0;
                pixels[dstRow + x] = palette[c];
            }
        }
    }

    public int readRegister(int reg) {
        boardRegisters.transfer(1);
        reg &= 0x1F;
        switch (reg) {
            case 0x00:
            case 0x01:
            case 0x02:
            case 0x03:
            case 0x04:
            case 0x05:
            case 0x06:
            case 0x07:
            case 0x08:
            case 0x09:
            case 0x0A:
            case 0x0B:
            case 0x0C:
            case 0x0D:
            case 0x0E:
            case 0x0F:
                return atari.getAtariMemory().getRam()[0xD000 + reg] & 0xFF;
            case 0x10:
                return trigPhysical[0];
            case 0x11:
                return trigPhysical[1];
            case 0x12:
                return trigPhysical[2];
            case 0x13:
                return trigPhysical[3];
            case 0x14:
                return 0x01;
            case 0x1F:
                return (consolKeys & 0x07) | consolSpeaker;
            default:
                return 0x0F;
        }
    }

    public void writeRegister(int reg, int value) {
        boardRegisters.transfer(-1);
        byte[] ram = atari.getAtariMemory().getRam();
        reg &= 0x1F;
        value &= 0xFF;

        if (reg <= 0x11) {
            writeRegs[reg] = value;
        } else if (reg >= 0x12 && reg <= 0x1D) {
            ram[0xD000 + reg] = (byte) ((reg >= 0x12 && reg <= 0x1A) ? value & 0xFE : value);
        } else if (reg == 0x1E) {
            for (int i = 0; i < 16; i++) {
                ram[0xD000 + i] = 0;
            }
        } else if (reg == 0x1F) {
            consolSpeaker = value & 0x08;
            ram[IO_CONSOL] = (byte) consolSpeaker;
        }
    }

    public void setTrigger(int index, boolean pressed) {
        if (index >= 0 && index < 4) {
            trigPhysical[index] = pressed ? 0 : 1;
        }
    }

    public void setConsolDirect(int state) {
        consolKeys = state & 0x07;
    }

    public int[] getGtiaColorTable(byte[] ram) {
        // FIX: In GTIA Mode 10 spiegeln die Farbindizes 8-15 standardmäßig alle COLBK wider!
        return new int[] {
            ram[IO_COLPM0] & 0xFE, ram[IO_COLPM1] & 0xFE, ram[IO_COLPM2] & 0xFE,
                    ram[IO_COLPM3] & 0xFE,
            ram[IO_COLPF0] & 0xFE, ram[IO_COLPF1] & 0xFE, ram[IO_COLPF2] & 0xFE,
                    ram[IO_COLPF3] & 0xFE,
            ram[IO_COLBK] & 0xFE, ram[IO_COLBK] & 0xFE, ram[IO_COLBK] & 0xFE, ram[IO_COLBK] & 0xFE,
            ram[IO_COLBK] & 0xFE, ram[IO_COLBK] & 0xFE, ram[IO_COLBK] & 0xFE, ram[IO_COLBK] & 0xFE
        };
    }

    public byte[] getVideoPixels() {
        return videoPixels;
    }

    public int[] getVideoPriority() {
        return videoPriority;
    }
}
