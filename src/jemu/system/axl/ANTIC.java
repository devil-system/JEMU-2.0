/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the ANTIC hardware component for Atari XL/XE.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.axl;

import javax.swing.*;
import jemu.core.device.Device;

public class ANTIC extends Device implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public static final int IO_DMACTL = 0xD400;
    public static final int IO_CHACTL = 0xD401;
    public static final int IO_DLISTL = 0xD402;
    public static final int IO_DLISTH = 0xD403;
    public static final int IO_HSCROL = 0xD404;
    public static final int IO_VSCROL = 0xD405;
    public static final int IO_PMBASE = 0xD407;
    public static final int IO_CHBASE = 0xD409;
    public static final int IO_WSYNC = 0xD40A;
    public static final int IO_VCOUNT = 0xD40B;
    public static final int IO_PENH = 0xD40C;
    public static final int IO_PENV = 0xD40D;
    public static final int IO_NMIEN = 0xD40E;
    public static final int IO_NMIRES_NMIST = 0xD40F;

    // DLI wird bei Cycle 14 der Scanline getriggert
    protected int DLI_CYCLE_OFFSET = 72;

    // Display List Instruction Konstanten
    protected static final int DL_JMP = 0x01; // Jump
    protected static final int DL_JVB = 0x41; // Jump and wait for Vertical Blank
    protected static final int DL_DLI = 0x80; // DLI bit
    protected static final int DL_LMS = 0x40; // Load Memory Scan bit
    protected static final int DL_VSCROL = 0x20; // Vertical Scroll bit
    protected static final int DL_HSCROL = 0x10; // Horizontal Scroll bit
    protected static final int DL_MODE_MASK = 0x0F;
    protected static final int DL_BLANK_MASK = 0x70;

    // Für VSCROL-Erkennung: Mode 2-7 mit VSCROL bit
    protected static final int DL_VSCROL_CHECK_MASK = 0x2F;
    protected static final int DL_VSCROL_MIN = 0x22;

    protected static final int[][] MODE_INFO = {
        {0, 0}, {0, 0}, {8, 8}, {10, 8}, {8, 8}, {16, 8}, {8, 16}, {16, 16},
        {8, 32}, {4, 32}, {4, 16}, {2, 16}, {1, 16}, {2, 8}, {1, 8}, {1, 8},
    };

    protected Atari800XL atari;
    protected int displayListAddress;
    protected int displayMemoryAddress;
    protected int currentDLCommand;
    protected int nextDLLine;
    protected int vertScrollOffset;
    protected long dliCycle = Long.MAX_VALUE;
    protected int lastBytesPerLine;
    protected int rendermode;

    //        JSlider slid = new JSlider();
    public ANTIC(Atari800XL atari) {
        super("ANTIC");
        this.atari = atari;
        //        JFrame fram = new JFrame();
        //        slid.setMinimum(-200);
        //        slid.setMaximum(200);
        //        slid.setValue(0);
        //        slid.setPreferredSize(new java.awt.Dimension(320,32));
        //        fram.add(slid);
        //        fram.setAlwaysOnTop(true);
        //        fram.setVisible(true);
    }

    public int getCurrentDLCommand() {
        return currentDLCommand;
    }

    @Override
    public void reset() {
        displayListAddress = 0;
        displayMemoryAddress = 0;
        currentDLCommand = 0;
        nextDLLine = 8;
        vertScrollOffset = 0;
        dliCycle = Long.MAX_VALUE;
        lastBytesPerLine = 0;
    }

    public void startNewFrame() {
        nextDLLine = 8;
    }

    public long getDliCycle() {
        return dliCycle;
    }

    public void clearDliCycle() {
        dliCycle = Long.MAX_VALUE;
    }

    /**
     * Fetch Display List instruction.
     *
     * @param scanLine aktuelle Scanline
     * @param scanlineStartCycle CPU-Cycle am Beginn dieser Scanline
     */
    public void fetchDisplayList(int scanLine, long scanlineStartCycle) {
        //        if (DLI_CYCLE_OFFSET != (slid.getValue())){
        //            System.out.println("DLI:"+slid.getValue());
        //        DLI_CYCLE_OFFSET = slid.getValue();
        //        }
        AtariMemory mem = atari.getAtariMemory();
        byte[] ram = mem.getRam();

        // Nach letzter sichtbarer Zeile: Reset für nächsten Frame
        if (scanLine == Atari800XL.LAST_VISIBLE_LINE + 1) {
            nextDLLine = 8;
        }

        int dmactl = ram[IO_DMACTL] & 0xFF;
        if ((dmactl & 0x20) == 0) {
            return; // Playfield DMA disabled
        }

        if (scanLine != nextDLLine) {
            return;
        }

        // Speichere alten Befehl für VSCROL-Vergleich
        int oldCmd = currentDLCommand;

        // Lese neuen DL-Befehl
        currentDLCommand = mem.readByte(displayListAddress);
        displayListAddress = fixedAdd(displayListAddress, 0x3FF, 1);

        int cmd = currentDLCommand;
        int mode = cmd & DL_MODE_MASK;
        boolean dli = (cmd & DL_DLI) != 0;
        boolean lms = (cmd & DL_LMS) != 0;

        // LMS (Load Memory Scan) für Modes >= 2
        if (lms && mode >= 0x02) {
            int lo = mem.readByte(displayListAddress);
            displayListAddress = fixedAdd(displayListAddress, 0x3FF, 1);
            int hi = mem.readByte(displayListAddress);
            displayListAddress = fixedAdd(displayListAddress, 0x3FF, 1);
            displayMemoryAddress = lo | (hi << 8);
        }

        // JMP (0x01) oder JVB (0x41)
        if (mode == DL_JMP) {
            int lo = mem.readByte(displayListAddress);
            displayListAddress = fixedAdd(displayListAddress, 0x3FF, 1);
            int hi = mem.readByte(displayListAddress);
            displayListAddress = lo | (hi << 8);

            // DLI bei JMP/JVB wird SOFORT in dieser Scanline getriggert
            if (dli) {
                dliCycle = scanlineStartCycle + DLI_CYCLE_OFFSET;
            }

            // JVB (Jump and wait for Vertical Blank)
            if ((cmd & DL_LMS) != 0) { // Bit 6 = JVB
                nextDLLine = 8;
                return;
            }

            // JMP - fahre mit nächstem Befehl fort
            fetchDisplayList(scanLine, scanlineStartCycle);
            return;
        }

        // Berechne Anzahl Scanlines für diesen Mode
        int modeLines;
        if (mode == 0x00) {
            // Blank lines: Bits 4-6 bestimmen Anzahl (1-8)
            modeLines = ((cmd & DL_BLANK_MASK) >> 4) + 1;
        } else if (mode < MODE_INFO.length) {
            modeLines = MODE_INFO[mode][0];
        } else {
            modeLines = 1;
        }

        nextDLLine += modeLines;

        // Vertical Scrolling Handling
        if ((oldCmd & DL_VSCROL_CHECK_MASK) < DL_VSCROL_MIN
                && (cmd & DL_VSCROL_CHECK_MASK) >= DL_VSCROL_MIN) {
            // Eintritt in VSCROL-Region
            int vscrol = ram[IO_VSCROL] & 0x0F;
            nextDLLine = Math.max(scanLine + 1, nextDLLine - vscrol);
            vertScrollOffset = 0;
        } else if ((oldCmd & DL_VSCROL_CHECK_MASK) >= DL_VSCROL_MIN
                && (cmd & DL_VSCROL_CHECK_MASK) < DL_VSCROL_MIN) {
            // Austritt aus VSCROL-Region
            int temp = nextDLLine;
            int vscrol = ram[IO_VSCROL] & 0x0F;
            nextDLLine = Math.min(nextDLLine, scanLine + vscrol + 1);
            vertScrollOffset = temp - nextDLLine;
        } else {
            vertScrollOffset = 0;
        }

        // DLI Timing setzen
        if (dli) {
            int cmdMasked = cmd & 0x4F; // Maske für JMP/JVB Erkennung

            if (cmdMasked == 0x41) {
                // JVB: DLI wird SOFORT in dieser Scanline getriggert
                dliCycle = scanlineStartCycle + DLI_CYCLE_OFFSET;
            } else {
                // Normale Befehle: DLI in der LETZTEN Scanline der Mode-Zeile
                int dliLine = nextDLLine - 1;
                int scanlinesToDli = dliLine - scanLine;

                if (scanlinesToDli < 0) {
                    scanlinesToDli = 0;
                }

                dliCycle =
                        scanlineStartCycle
                                + (long) scanlinesToDli * Atari800XL.CYCLES_PER_LINE
                                + DLI_CYCLE_OFFSET;
            }
        }
    }

    public void renderScanline(int scanLine) {
        AtariMemory mem = atari.getAtariMemory();
        byte[] ram = mem.getRam();
        GTIA gtia = atari.getGTIA();

        int dmactl = ram[IO_DMACTL] & 0xFF;
        int pfWidth = dmactl & 0x03;
        boolean pfDma = (dmactl & 0x20) != 0;

        int prior = ram[GTIA.IO_PRIOR] & 0xFF;
        int priorMode = (prior >> 6) & 3;

        int bkgColor;
        switch (priorMode) {
            case 2:
                bkgColor = ram[GTIA.IO_COLPM0] & 0xFE;
                break;
            case 3:
                bkgColor = ram[GTIA.IO_COLBK] & 0xF0;
                break;
            default:
                bkgColor = ram[GTIA.IO_COLBK] & 0xFE;
                break;
        }

        if (!pfDma || pfWidth == 0) {
            gtia.fillLine(scanLine, 0, Atari800XL.PIXELS_PER_LINE, bkgColor, GTIA.PRIO_BKG);
            return;
        }

        int cmd = currentDLCommand & 0xFF;
        rendermode = cmd & DL_MODE_MASK;

        if (rendermode < 2) {
            gtia.fillLine(scanLine, 0, Atari800XL.PIXELS_PER_LINE, bkgColor, GTIA.PRIO_BKG);
            return;
        }

        int fetchWidth = pfWidth;
        if ((cmd & DL_HSCROL) != 0 && pfWidth > 0 && pfWidth < 3) {
            fetchWidth = pfWidth + 1;
        }

        int ppb = (rendermode < MODE_INFO.length) ? MODE_INFO[rendermode][1] : 8;
        int playfieldPixelsDMA = 192 + fetchWidth * 64;
        int bytesPerLine = playfieldPixelsDMA / ppb;

        int base = scanLine * Atari800XL.PIXELS_PER_LINE;
        int leftBorder, rightBorder, destIndex;
        int visiblePixels = 192 + pfWidth * 64;

        switch (pfWidth) {
            case 1:
                leftBorder = (16 + 12 + 6 + 30) * 2;
                rightBorder = (30 + 6) * 2;
                destIndex = base + leftBorder;
                break;
            case 2:
                leftBorder = (16 + 12 + 6 + 14) * 2;
                rightBorder = (14 + 6) * 2;
                destIndex = base + leftBorder;
                break;
            case 3:
                leftBorder = 64;
                rightBorder = 8;
                destIndex = base + leftBorder;
                break;
            default:
                leftBorder = 0;
                rightBorder = 0;
                destIndex = base;
        }

        if ((cmd & DL_HSCROL) != 0) {
            int hscrol = ram[IO_HSCROL] & 0x0F;
            if (pfWidth != 3) {
                destIndex -= 32 - hscrol * 2;
            } else {
                destIndex += hscrol * 2;
            }
        }

        lastBytesPerLine = bytesPerLine;
        int lineDelta = nextDLLine - scanLine;
        int dispAddr = displayMemoryAddress;

        switch (rendermode) {
            case 2:
                dispAddr = renderMode2(mem, gtia, destIndex, bytesPerLine, lineDelta, dispAddr);
                break;
            case 3:
                dispAddr = renderMode3(mem, gtia, destIndex, bytesPerLine, lineDelta, dispAddr);
                break;
            case 4:
                dispAddr = renderMode4(mem, gtia, destIndex, bytesPerLine, lineDelta, dispAddr);
                break;
            case 5:
                dispAddr = renderMode5(mem, gtia, destIndex, bytesPerLine, lineDelta, dispAddr);
                break;
            case 6:
                dispAddr = renderMode6(mem, gtia, destIndex, bytesPerLine, lineDelta, dispAddr);
                break;
            case 7:
                dispAddr = renderMode7(mem, gtia, destIndex, bytesPerLine, lineDelta, dispAddr);
                break;
            case 8:
                dispAddr = renderMapMode4Color(mem, gtia, destIndex, bytesPerLine, dispAddr, 8);
                break;
            case 9:
                dispAddr = renderMapMode2ColorWide(mem, gtia, destIndex, bytesPerLine, dispAddr, 4);
                break;
            case 10:
                dispAddr = renderMapMode4Color(mem, gtia, destIndex, bytesPerLine, dispAddr, 4);
                break;
            case 11:
                dispAddr = renderMapMode2Color(mem, gtia, destIndex, bytesPerLine, dispAddr);
                break;
            case 12:
                dispAddr = renderMapMode2Color(mem, gtia, destIndex, bytesPerLine, dispAddr);
                break;
            case 13:
                dispAddr = renderMapMode4Color(mem, gtia, destIndex, bytesPerLine, dispAddr, 2);
                break;
            case 14:
                dispAddr = renderMapMode4Color(mem, gtia, destIndex, bytesPerLine, dispAddr, 2);
                break;
            case 15:
                dispAddr = renderModeF(mem, gtia, destIndex, bytesPerLine, lineDelta, dispAddr);
                break;
            default:
                gtia.fillLine(
                        scanLine, destIndex - base, bytesPerLine * ppb, bkgColor, GTIA.PRIO_BKG);
                break;
        }

        // Display Memory Adresse nur am Ende der Mode-Zeile aktualisieren
        if (lineDelta == 1) {
            displayMemoryAddress = fixedAdd(displayMemoryAddress, 0x0FFF, bytesPerLine);
        }

        if (leftBorder > 0) {
            gtia.fillLine(scanLine, 0, leftBorder, bkgColor, GTIA.PRIO_BKG);
        }
        if (rightBorder > 0) {
            gtia.fillLine(
                    scanLine, visiblePixels + leftBorder, rightBorder, bkgColor, GTIA.PRIO_BKG);
        }
    }

    // === Render-Methoden (unverändert) ===
    protected int renderMode2(
            AtariMemory mem, GTIA gtia, int dstIdx, int bpl, int ld, int dispAddr) {
        byte[] ram = mem.getRam();
        int vso = 8 - ld - vertScrollOffset;
        int chactl = ram[IO_CHACTL] & 0x03;
        int priorMode = (ram[GTIA.IO_PRIOR] >> 6) & 3;
        int colPf1 = ram[GTIA.IO_COLPF1] & 0xFE;
        int colPf2 = ram[GTIA.IO_COLPF2] & 0xFE;
        int colBk = ram[GTIA.IO_COLBK] & 0xFE;
        int chBase = ((ram[IO_CHBASE] & 0xFF) << 8) & 0xFC00;

        for (int i = 0; i < bpl; i++) {
            int rawCh = mem.readByte(dispAddr);
            dispAddr = fixedAdd(dispAddr, 0x0FFF, 1);
            int decoded = decodeChar(rawCh, chactl);

            if (decoded == -1) {
                for (int b = 0; b < 8; b++) {
                    gtia.putPixel(dstIdx++, colBk, GTIA.PRIO_BKG);
                }
                continue;
            }

            int ch = decoded & 0xFF;
            boolean inv = (decoded & 0x100) != 0;
            int glyph = mem.readByte(chBase + ch * 8 + (vso & 7));

            if (priorMode == 0) {
                int c0 = inv ? ((colPf2 & 0xF0) | (colPf1 & 0x0F)) : colPf2;
                int c1 = inv ? colPf2 : ((colPf2 & 0xF0) | (colPf1 & 0x0F));
                int p0 = inv ? GTIA.PRIO_PF1 : GTIA.PRIO_BKG;
                int p1 = inv ? GTIA.PRIO_BKG : GTIA.PRIO_PF1;
                for (int b = 0; b < 8; b++) {
                    gtia.putPixel(
                            dstIdx++, (glyph & 0x80) != 0 ? c1 : c0, (glyph & 0x80) != 0 ? p1 : p0);
                    glyph = (glyph << 1) & 0xFF;
                }
            } else if (priorMode == 1) {
                int hiData = (glyph >> 4) & 0x0F;
                int hi = (colBk & 0xF0) | hiData;
                int pHi = (hiData == 0) ? GTIA.PRIO_BKG : GTIA.PRIO_PF0;
                for (int k = 0; k < 4; k++) {
                    gtia.putPixel(dstIdx++, hi, pHi);
                }
                int loData = glyph & 0x0F;
                int lo = (colBk & 0xF0) | loData;
                int pLo = (loData == 0) ? GTIA.PRIO_BKG : GTIA.PRIO_PF0;
                for (int k = 0; k < 4; k++) {
                    gtia.putPixel(dstIdx++, lo, pLo);
                }
            } else if (priorMode == 2) {
                int[] ct = gtia.getGtiaColorTable(ram);
                int hiData = (glyph >> 4) & 0x0F;
                int hi = ct[hiData];
                int pHi = (hiData == 0) ? GTIA.PRIO_BKG : GTIA.PRIO_PF0;
                for (int k = 0; k < 4; k++) {
                    gtia.putPixel(dstIdx++, hi, pHi);
                }
                int loData = glyph & 0x0F;
                int lo = ct[loData];
                int pLo = (loData == 0) ? GTIA.PRIO_BKG : GTIA.PRIO_PF0;
                for (int k = 0; k < 4; k++) {
                    gtia.putPixel(dstIdx++, lo, pLo);
                }
            } else {
                int hiData = (glyph >> 4) & 0x0F;
                int hi = (colBk & 0x0F) | (hiData << 4);
                int pHi = (hiData == 0) ? GTIA.PRIO_BKG : GTIA.PRIO_PF0;
                for (int k = 0; k < 4; k++) {
                    gtia.putPixel(dstIdx++, hi, pHi);
                }
                int loData = glyph & 0x0F;
                int lo = (colBk & 0x0F) | (loData << 4);
                int pLo = (loData == 0) ? GTIA.PRIO_BKG : GTIA.PRIO_PF0;
                for (int k = 0; k < 4; k++) {
                    gtia.putPixel(dstIdx++, lo, pLo);
                }
            }
        }
        return dispAddr;
    }

    protected int renderMode3(
            AtariMemory mem, GTIA gtia, int dstIdx, int bpl, int ld, int dispAddr) {
        byte[] ram = mem.getRam();
        int chactl = ram[IO_CHACTL] & 0x03;
        int colPf1 = ram[GTIA.IO_COLPF1] & 0xFE;
        int colPf2 = ram[GTIA.IO_COLPF2] & 0xFE;
        int colBk = ram[GTIA.IO_COLBK] & 0xFE;
        int chBaseAddr = ((ram[IO_CHBASE] & 0xFF) << 8) & 0xFC00;

        for (int i = 0; i < bpl; i++) {
            int rawCh = mem.readByte(dispAddr);
            dispAddr = fixedAdd(dispAddr, 0x0FFF, 1);
            int decoded = decodeChar(rawCh, chactl);

            if (decoded == -1) {
                for (int x = 0; x < 8; x++) {
                    gtia.putPixel(dstIdx++, colBk, GTIA.PRIO_BKG);
                }
                continue;
            }

            int ch = decoded & 0xFF;
            boolean inv = (decoded & 0x100) != 0;
            int c0 = inv ? ((colPf2 & 0xF0) | (colPf1 & 0x0F)) : colPf2;
            int c1 = inv ? colPf2 : ((colPf2 & 0xF0) | (colPf1 & 0x0F));
            int p0 = inv ? GTIA.PRIO_PF1 : GTIA.PRIO_BKG;
            int p1 = inv ? GTIA.PRIO_BKG : GTIA.PRIO_PF1;

            int data = 0;
            if (ch < 0x60) {
                if (ld > 2) {
                    data = mem.readByte(chBaseAddr + ch * 8 + (10 - ld));
                }
            } else {
                if (ld > 8) {
                    data = 0;
                } else if (ld > 2) {
                    data = mem.readByte(chBaseAddr + ch * 8 + (10 - ld));
                } else {
                    data = mem.readByte(chBaseAddr + ch * 8 + (2 - ld));
                }
            }

            for (int x = 0; x < 8; x++) {
                gtia.putPixel(dstIdx++, (data & 0x80) != 0 ? c1 : c0, (data & 0x80) != 0 ? p1 : p0);
                data = (data << 1) & 0xFF;
            }
        }
        return dispAddr;
    }

    protected int renderMode4(
            AtariMemory mem, GTIA gtia, int dstIdx, int bpl, int ld, int dispAddr) {
        byte[] ram = mem.getRam();
        int vso = 8 - ld - vertScrollOffset;
        int chBase = ((ram[IO_CHBASE] & 0xFF) << 8) & 0xFC00;

        int[] ctA = {
            ram[GTIA.IO_COLBK] & 0xFE,
            ram[GTIA.IO_COLPF0] & 0xFE,
            ram[GTIA.IO_COLPF1] & 0xFE,
            ram[GTIA.IO_COLPF2] & 0xFE
        };
        int[] ctB = {
            ram[GTIA.IO_COLBK] & 0xFE,
            ram[GTIA.IO_COLPF0] & 0xFE,
            ram[GTIA.IO_COLPF1] & 0xFE,
            ram[GTIA.IO_COLPF3] & 0xFE
        };
        int[] pA = {GTIA.PRIO_BKG, GTIA.PRIO_PF0, GTIA.PRIO_PF1, GTIA.PRIO_PF2};
        int[] pB = {GTIA.PRIO_BKG, GTIA.PRIO_PF0, GTIA.PRIO_PF1, GTIA.PRIO_PF3};

        for (int i = 0; i < bpl; i++) {
            int rawData = mem.readByte(dispAddr);
            dispAddr = fixedAdd(dispAddr, 0x0FFF, 1);
            int ch = rawData & 0x7F;
            boolean usePaletteB = (rawData & 0x80) != 0;
            int[] ct = usePaletteB ? ctB : ctA;
            int[] pt = usePaletteB ? pB : pA;
            int data = mem.readByte(chBase + ch * 8 + (vso & 7));

            for (int x = 0; x < 8; x += 2) {
                int idx = (data >> (6 - x)) & 0x03;
                gtia.putPixel(dstIdx++, ct[idx], pt[idx]);
                gtia.putPixel(dstIdx++, ct[idx], pt[idx]);
            }
        }
        return dispAddr;
    }

    protected int renderMode5(
            AtariMemory mem, GTIA gtia, int dstIdx, int bpl, int ld, int dispAddr) {
        byte[] ram = mem.getRam();
        int vso = ((16 - ld - vertScrollOffset) >> 1) & 0xFF;
        int chBase = ((ram[IO_CHBASE] & 0xFF) << 8) & 0xFC00;

        int[] ctA = {
            ram[GTIA.IO_COLBK] & 0xFE,
            ram[GTIA.IO_COLPF0] & 0xFE,
            ram[GTIA.IO_COLPF1] & 0xFE,
            ram[GTIA.IO_COLPF2] & 0xFE
        };
        int[] ctB = {
            ram[GTIA.IO_COLBK] & 0xFE,
            ram[GTIA.IO_COLPF0] & 0xFE,
            ram[GTIA.IO_COLPF1] & 0xFE,
            ram[GTIA.IO_COLPF3] & 0xFE
        };
        int[] pA = {GTIA.PRIO_BKG, GTIA.PRIO_PF0, GTIA.PRIO_PF1, GTIA.PRIO_PF2};
        int[] pB = {GTIA.PRIO_BKG, GTIA.PRIO_PF0, GTIA.PRIO_PF1, GTIA.PRIO_PF3};

        for (int i = 0; i < bpl; i++) {
            int rawData = mem.readByte(dispAddr);
            dispAddr = fixedAdd(dispAddr, 0x0FFF, 1);
            int ch = rawData & 0x7F;
            boolean usePaletteB = (rawData & 0x80) != 0;
            int[] ct = usePaletteB ? ctB : ctA;
            int[] pt = usePaletteB ? pB : pA;
            int data = mem.readByte(chBase + ch * 8 + (vso & 7));

            for (int x = 0; x < 8; x += 2) {
                int idx = (data >> (6 - x)) & 0x03;
                gtia.putPixel(dstIdx++, ct[idx], pt[idx]);
                gtia.putPixel(dstIdx++, ct[idx], pt[idx]);
            }
        }
        return dispAddr;
    }

    protected int renderMode6(
            AtariMemory mem, GTIA gtia, int dstIdx, int bpl, int ld, int dispAddr) {
        byte[] ram = mem.getRam();
        int vso = 8 - ld - vertScrollOffset;
        int[] colorTable = {
            ram[GTIA.IO_COLPF0] & 0xFE,
            ram[GTIA.IO_COLPF1] & 0xFE,
            ram[GTIA.IO_COLPF2] & 0xFE,
            ram[GTIA.IO_COLPF3] & 0xFE
        };
        int[] prioTable = {GTIA.PRIO_PF0, GTIA.PRIO_PF1, GTIA.PRIO_PF2, GTIA.PRIO_PF3};
        int bkgC = ram[GTIA.IO_COLBK] & 0xFE;
        int chBase = ((ram[IO_CHBASE] & 0xFF) << 8) & 0xFE00;

        for (int i = 0; i < bpl; i++) {
            int ch = mem.readByte(dispAddr);
            dispAddr = fixedAdd(dispAddr, 0x0FFF, 1);
            int col = colorTable[ch >> 6];
            int pri = prioTable[ch >> 6];
            ch &= 0x3F;
            int data = mem.readByte(chBase + ch * 8 + (vso & 7));

            for (int x = 0; x < 8; x++) {
                if ((data & 0x80) != 0) {
                    gtia.putPixel(dstIdx++, col, pri);
                    gtia.putPixel(dstIdx++, col, pri);
                } else {
                    gtia.putPixel(dstIdx++, bkgC, GTIA.PRIO_BKG);
                    gtia.putPixel(dstIdx++, bkgC, GTIA.PRIO_BKG);
                }
                data = (data << 1) & 0xFF;
            }
        }
        return dispAddr;
    }

    protected int renderMode7(
            AtariMemory mem, GTIA gtia, int dstIdx, int bpl, int ld, int dispAddr) {
        byte[] ram = mem.getRam();
        int vso = ((16 - ld - vertScrollOffset) >> 1) & 0xFF;
        int[] colorTable = {
            ram[GTIA.IO_COLPF0] & 0xFE,
            ram[GTIA.IO_COLPF1] & 0xFE,
            ram[GTIA.IO_COLPF2] & 0xFE,
            ram[GTIA.IO_COLPF3] & 0xFE
        };
        int[] prioTable = {GTIA.PRIO_PF0, GTIA.PRIO_PF1, GTIA.PRIO_PF2, GTIA.PRIO_PF3};
        int bkgC = ram[GTIA.IO_COLBK] & 0xFE;
        int chBase = ((ram[IO_CHBASE] & 0xFF) << 8) & 0xFE00;

        for (int i = 0; i < bpl; i++) {
            int ch = mem.readByte(dispAddr);
            dispAddr = fixedAdd(dispAddr, 0x0FFF, 1);
            int col = colorTable[ch >> 6];
            int pri = prioTable[ch >> 6];
            ch &= 0x3F;
            int data = mem.readByte(chBase + ch * 8 + (vso & 7));

            for (int x = 0; x < 8; x++) {
                if ((data & 0x80) != 0) {
                    gtia.putPixel(dstIdx++, col, pri);
                    gtia.putPixel(dstIdx++, col, pri);
                } else {
                    gtia.putPixel(dstIdx++, bkgC, GTIA.PRIO_BKG);
                    gtia.putPixel(dstIdx++, bkgC, GTIA.PRIO_BKG);
                }
                data = (data << 1) & 0xFF;
            }
        }
        return dispAddr;
    }

    protected int renderMapMode4Color(
            AtariMemory mem, GTIA gtia, int dstIdx, int bpl, int dispAddr, int pixelWidth) {
        byte[] ram = mem.getRam();
        int[] ct = {
            ram[GTIA.IO_COLBK] & 0xFE,
            ram[GTIA.IO_COLPF0] & 0xFE,
            ram[GTIA.IO_COLPF1] & 0xFE,
            ram[GTIA.IO_COLPF2] & 0xFE
        };
        int[] pt = {GTIA.PRIO_BKG, GTIA.PRIO_PF0, GTIA.PRIO_PF1, GTIA.PRIO_PF2};

        for (int i = 0; i < bpl; i++) {
            int data = mem.readByte(dispAddr);
            dispAddr = fixedAdd(dispAddr, 0x0FFF, 1);
            for (int x = 0; x < 8; x += 2) {
                int idx = (data >> (6 - x)) & 0x03;
                for (int k = 0; k < pixelWidth; k++) {
                    gtia.putPixel(dstIdx++, ct[idx], pt[idx]);
                }
            }
        }
        return dispAddr;
    }

    protected int renderMapMode2Color(
            AtariMemory mem, GTIA gtia, int dstIdx, int bpl, int dispAddr) {
        byte[] ram = mem.getRam();
        int pf0 = ram[GTIA.IO_COLPF0] & 0xFE;
        int bkg = ram[GTIA.IO_COLBK] & 0xFE;

        for (int i = 0; i < bpl; i++) {
            int data = mem.readByte(dispAddr);
            dispAddr = fixedAdd(dispAddr, 0x0FFF, 1);
            for (int x = 0; x < 8; x++) {
                int c = (data & 0x80) != 0 ? pf0 : bkg;
                int p = (data & 0x80) != 0 ? GTIA.PRIO_PF0 : GTIA.PRIO_BKG;
                gtia.putPixel(dstIdx++, c, p);
                gtia.putPixel(dstIdx++, c, p);
                data = (data << 1) & 0xFF;
            }
        }
        return dispAddr;
    }

    protected int renderMapMode2ColorWide(
            AtariMemory mem, GTIA gtia, int dstIdx, int bpl, int dispAddr, int pixelWidth) {
        byte[] ram = mem.getRam();
        int pf0 = ram[GTIA.IO_COLPF0] & 0xFE;
        int bkg = ram[GTIA.IO_COLBK] & 0xFE;

        for (int i = 0; i < bpl; i++) {
            int data = mem.readByte(dispAddr);
            dispAddr = fixedAdd(dispAddr, 0x0FFF, 1);
            for (int x = 0; x < 8; x++) {
                int c = (data & 0x80) != 0 ? pf0 : bkg;
                int p = (data & 0x80) != 0 ? GTIA.PRIO_PF0 : GTIA.PRIO_BKG;
                for (int k = 0; k < pixelWidth; k++) {
                    gtia.putPixel(dstIdx++, c, p);
                }
                data = (data << 1) & 0xFF;
            }
        }
        return dispAddr;
    }

    protected int renderModeF(
            AtariMemory mem, GTIA gtia, int dstIdx, int bpl, int ld, int dispAddr) {
        byte[] ram = mem.getRam();
        int priorMode = (ram[GTIA.IO_PRIOR] >> 6) & 3;
        int colPf1 = ram[GTIA.IO_COLPF1] & 0xFE;
        int colPf2 = ram[GTIA.IO_COLPF2] & 0xFE;
        int colBk = ram[GTIA.IO_COLBK] & 0xFE;

        switch (priorMode) {
            case 0:
                int c0 = colPf2;
                int c1 = (colPf2 & 0xF0) | (colPf1 & 0x0F);
                for (int i = 0; i < bpl; i++) {
                    int data = mem.readByte(dispAddr);
                    dispAddr = fixedAdd(dispAddr, 0x0FFF, 1);
                    for (int x = 0; x < 8; x++) {
                        gtia.putPixel(
                                dstIdx++,
                                (data & 0x80) != 0 ? c1 : c0,
                                (data & 0x80) != 0 ? GTIA.PRIO_PF1 : GTIA.PRIO_BKG);
                        data = (data << 1) & 0xFF;
                    }
                }
                break;
            case 1:
                for (int i = 0; i < bpl; i++) {
                    int data = mem.readByte(dispAddr);
                    dispAddr = fixedAdd(dispAddr, 0x0FFF, 1);
                    int hiData = (data >> 4) & 0x0F;
                    int hi = (colBk & 0xF0) | hiData;
                    int pHi = (hiData == 0) ? GTIA.PRIO_BKG : GTIA.PRIO_PF0;
                    for (int k = 0; k < 4; k++) {
                        gtia.putPixel(dstIdx++, hi, pHi);
                    }
                    int loData = data & 0x0F;
                    int lo = (colBk & 0xF0) | loData;
                    int pLo = (loData == 0) ? GTIA.PRIO_BKG : GTIA.PRIO_PF0;
                    for (int k = 0; k < 4; k++) {
                        gtia.putPixel(dstIdx++, lo, pLo);
                    }
                }
                break;
            case 2:
                int[] ct = gtia.getGtiaColorTable(ram);
                for (int i = 0; i < bpl; i++) {
                    int data = mem.readByte(dispAddr);
                    dispAddr = fixedAdd(dispAddr, 0x0FFF, 1);
                    int hiData = (data >> 4) & 0x0F;
                    int hi = ct[hiData];
                    int pHi = (hiData == 0) ? GTIA.PRIO_BKG : GTIA.PRIO_PF0;
                    for (int k = 0; k < 4; k++) {
                        gtia.putPixel(dstIdx++, hi, pHi);
                    }
                    int loData = data & 0x0F;
                    int lo = ct[loData];
                    int pLo = (loData == 0) ? GTIA.PRIO_BKG : GTIA.PRIO_PF0;
                    for (int k = 0; k < 4; k++) {
                        gtia.putPixel(dstIdx++, lo, pLo);
                    }
                }
                break;
            default:
                for (int i = 0; i < bpl; i++) {
                    int data = mem.readByte(dispAddr);
                    dispAddr = fixedAdd(dispAddr, 0x0FFF, 1);
                    int hiData = (data >> 4) & 0x0F;
                    int hi = (colBk & 0x0F) | (hiData << 4);
                    int pHi = (hiData == 0) ? GTIA.PRIO_BKG : GTIA.PRIO_PF0;
                    for (int k = 0; k < 4; k++) {
                        gtia.putPixel(dstIdx++, hi, pHi);
                    }
                    int loData = data & 0x0F;
                    int lo = (colBk & 0x0F) | (loData << 4);
                    int pLo = (loData == 0) ? GTIA.PRIO_BKG : GTIA.PRIO_PF0;
                    for (int k = 0; k < 4; k++) {
                        gtia.putPixel(dstIdx++, lo, pLo);
                    }
                }
                break;
        }
        return dispAddr;
    }

    protected int decodeChar(int ch, int chactl) {
        ch &= 0xFF;
        if ((ch & 0x80) == 0) {
            return ch;
        }
        if ((chactl & 0x01) != 0) {
            return -1;
        }
        ch &= 0x7F;
        return (chactl & 0x02) != 0 ? (ch | 0x100) : ch;
    }

    public static int fixedAdd(int address, int bits, int value) {
        return (address & ~bits) | ((address + value) & bits);
    }

    public int readRegister(int reg) {
        boardRegisters.transfer(1);
        byte[] ram = atari.getAtariMemory().getRam();
        reg &= 0x0F;
        switch (reg) {
            case 0x0B:
                return ram[IO_VCOUNT] & 0xFF;
            case 0x0F:
                return ram[IO_NMIRES_NMIST] & 0xFF;
            default:
                return 0xFF;
        }
    }

    public void writeRegister(int reg, int value) {
        boardRegisters.transfer(-1);
        byte[] ram = atari.getAtariMemory().getRam();
        value &= 0xFF;
        reg &= 0x0F;
        switch (reg) {
            case 0x00:
                ram[IO_DMACTL] = (byte) (value & 0x3F);
                break;
            case 0x01:
                ram[IO_CHACTL] = (byte) value;
                break;
            case 0x02:
                ram[IO_DLISTL] = (byte) value;
                displayListAddress = (displayListAddress & 0xFF00) | value;
                break;
            case 0x03:
                ram[IO_DLISTH] = (byte) value;
                displayListAddress = (displayListAddress & 0x00FF) | (value << 8);
                break;
            case 0x04:
                ram[IO_HSCROL] = (byte) (value & 0x0F);
                break;
            case 0x05:
                ram[IO_VSCROL] = (byte) (value & 0x0F);
                break;
            case 0x07:
                ram[IO_PMBASE] = (byte) value;
                break;
            case 0x09:
                ram[IO_CHBASE] = (byte) value;
                break;
            case 0x0A:
                atari.triggerWSYNC();
                break;
            case 0x0E:
                ram[IO_NMIEN] =
                        (byte)
                                (value
                                        & (Atari800XL.NMI_DLI
                                                | Atari800XL.NMI_VBI
                                                | Atari800XL.NMI_RESET));
                break;
            case 0x0F:
                ram[IO_NMIRES_NMIST] = 0x00;
                break;
        }
    }
}
