/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Enterprise Nick hardware component for Enterprise.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.enterprise;

import jemu.core.renderer.Renderer;

/**
 * NICK video chip, a 1:1 translation of the reference implementation (istvan-v/ep128emu, nick.cpp):
 * a 57-slot line engine that fetches the 16-byte line parameter block in slots 0-7, renders the
 * display area in slots 8-53 into a token line buffer, and hands the buffer to the display decoder
 * in slot 55. The line buffer is deliberately NOT cleared between lines: unwritten leading bytes
 * keep the previous line's content (visible with left margin tricks) and the decoder fills the row
 * to full width with the trailing bytes, exactly like the reference.
 */
public class EnterpriseNick extends Renderer implements jemu.core.device.VideoBusActivity.Source {
    private final transient jemu.core.device.VideoBusActivity videoBusActivity =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return videoBusActivity;
    }

    private static final int[] RGB = new int[256];

    static {
        for (int c = 0; c < RGB.length; c++) {
            // NICK: G0 R0 B0 G1 R1 B1 G2 R2 (MSB to LSB).
            int r = ((c & 1) << 2) | ((c >> 2) & 2) | ((c >> 6) & 1);
            int g = ((c & 2) << 1) | ((c >> 3) & 2) | ((c >> 7) & 1);
            int b = ((c >> 1) & 2) | ((c >> 5) & 1);
            RGB[c] = 0xff000000 | ((r * 255 / 7) << 16) | ((g * 255 / 7) << 8) | (b * 255 / 3);
        }
    }

    static int toRGB(int c) {
        return RGB[c & 0xff];
    }

    private final Enterprise machine;

    /* registers (ports 0x80-0x83) */
    private int port0;
    private int borderColor;
    private int lptBaseAddr;
    private int lptFlags;
    private int port3Value;

    /* LPB state */
    private int lptCurrentAddr;
    private int nLines = 1;
    private boolean irqFlag;
    private boolean vresMode;
    private boolean reloadFlag = true;
    private int colorMode;
    private int videoMode = 7;
    private boolean altInd0, altInd1, lsbAlt, msbAlt;
    private int leftMargin = 8;
    private int rightMargin = 54;
    private final int[] palette = new int[16];
    private int ld1Addr;
    private int ld2Addr;
    private int dataBusState = 0xff;

    private int linesRemaining;
    private boolean displayEnabled;
    private int rendererIndex = 1; /* blank */
    private int currentSlot;

    /* token line buffer: 57 slots fit in 513 bytes (57 * 9) */
    private final byte[] lineBuf = new byte[516];
    private int lineBufPtr;

    /* vertical window state (reference FLTK display semantics) */
    private static final int VSYNC_MIN_LINES = 290;
    private static final int VSYNC_MAX_LINES = 351;
    private static final int VSYNC_OFFSET = 21;
    private boolean vsyncState;
    private int vsyncCnt;
    private boolean oddFrame;
    private int curLine = -2;

    /* framebuffer: 57 slots * 2 bytes * 8 px = 912 px wide safety margin */
    public static final int FB_WIDTH = 768;
    /* ep128emu exposes the non-interlaced NICK picture as 768 x 288. */
    public static final int FB_HEIGHT = 288;
    final int[] frame = new int[FB_WIDTH * FB_HEIGHT];
    private boolean frameWrapped;

    /* diagnostic hooks: receive the raw token stream / vsync edges exactly
    as the reference implementation produces them */
    public static java.util.function.BiConsumer<byte[], Integer> tokenSink;
    public static java.util.function.BiConsumer<Boolean, Integer> vsyncSink;
    public static java.util.function.BiConsumer<Integer, int[]> rowSink;

    EnterpriseNick(Enterprise machine) {
        super("NICK");
        this.machine = machine;
        reset();
    }

    /** Diagnostic: LPB state as seen by the line engine. */
    public void dumpState() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 16; i++) {
            sb.append(String.format("%02X ", vread((lptCurrentAddr + i) & 0xffff)));
        }
        System.out.printf(
                "NICK lpt=%04X slot=%d line=%d mode=%d colormode=%d lm=%d rm=%d ld1=%04X ld2=%04X linesRem=%d border=%02X%nLPB: %s%n",
                lptCurrentAddr,
                currentSlot,
                curLine,
                videoMode,
                colorMode,
                leftMargin,
                rightMargin,
                ld1Addr,
                ld2Addr,
                linesRemaining,
                borderColor,
                sb);
        if (Boolean.getBoolean("enterprise.lptDump")) {
            for (int b = 0; b < 80; b++) {
                int addr = (lptBaseAddr + b * 0x10) & 0xffff;
                StringBuilder lb = new StringBuilder();
                int mb = 0;
                for (int i = 0; i < 16; i++) {
                    int v = vread((addr + i) & 0xffff);
                    if (i == 1) mb = v;
                    lb.append(String.format("%02X ", v));
                }
                System.out.printf(
                        "LPT %04X: %s reload=%d mode=%d cm=%d lm=%d rm=%d%n",
                        addr,
                        lb,
                        mb & 1,
                        (mb >> 1) & 7,
                        (mb >> 5) & 3,
                        vread((addr + 2) & 0xffff) & 0x3f,
                        vread((addr + 3) & 0xffff) & 0x3f);
                if ((mb & 1) != 0) break;
            }
        }
    }

    public boolean frameWrapped() {
        boolean v = frameWrapped;
        frameWrapped = false;
        return v;
    }

    public void reset() {
        port0 = 0;
        borderColor = 0;
        lptBaseAddr = 0;
        lptFlags = 0;
        port3Value = 0xf0;
        lptCurrentAddr = 0;
        nLines = 1;
        irqFlag = false;
        vresMode = false;
        reloadFlag = true;
        colorMode = 0;
        videoMode = 7;
        altInd0 = altInd1 = lsbAlt = msbAlt = false;
        leftMargin = 8;
        rightMargin = 54;
        for (int i = 0; i < 16; i++) {
            palette[i] = 0;
        }
        ld1Addr = 0;
        ld2Addr = 0;
        dataBusState = 0xff;
        linesRemaining = 0;
        displayEnabled = false;
        rendererIndex = 1;
        currentSlot = 0;
        vsyncState = false;
        vsyncCnt = 0;
        oddFrame = false;
        curLine = -2;
        frameWrapped = false;
        clearLineBuffer();
        java.util.Arrays.fill(frame, 0xff000000);
        if (pixels != null) {
            java.util.Arrays.fill(pixels, 0xff000000);
        }
    }

    public void writePort(int reg, int value) {
        value &= 0xff;
        dataBusState = value;
        switch (reg & 3) {
            case 0:
                port0 = value;
                fixPalette();
                break;
            case 1:
                borderColor = value;
                break;
            case 2:
                lptBaseAddr = (lptBaseAddr & 0xf000) | (value << 4);
                break;
            case 3:
                {
                    lptBaseAddr = (lptBaseAddr & 0x0ff0) | ((value & 0x0f) << 12);
                    int flagBitsChanged = (value ^ port3Value) & 0xc0;
                    port3Value = value;
                    if (flagBitsChanged != 0) {
                        if ((value & 0x40) == 0) {
                            lptFlags = 0;
                        } else {
                            if ((flagBitsChanged & 0x40) != 0) {
                                lptFlags |= 0x80;
                            }
                            if ((value & 0x80) == 0) {
                                lptFlags |= 0x40;
                            }
                        }
                    }
                    break;
                }
            default:
                break;
        }
    }

    public int readPort(int reg) {
        /* NICK ports expose the last value on the chip's data bus. */
        return dataBusState;
    }

    private void fixPalette() {
        /* entries 8-15 follow port 0 bias */
        int bias = (port0 & 0x1f) << 3;
        for (int i = 0; i < 8; i++) {
            palette[8 + i] = bias | i;
        }
    }

    private int vread(int addr) {
        videoBusActivity.transfer(1);
        return machine.memory().videoRead(addr);
    }

    private void vwrite(int addr, int value) {
        videoBusActivity.transfer(-1);
        machine.memory().videoWrite(addr, value);
    }

    /* ------------------------------------------------------------------ */
    /* token emitters (reference renderByte/renderBytes helpers)           */

    private void emit(int b) {
        lineBuf[lineBufPtr++] = (byte) b;
    }

    private void renderByte2ColorsL(int b1, int off) {
        emit(0x03);
        emit(palette[off]);
        emit(palette[1 | off]);
        emit(b1);
    }

    private void renderByte4ColorsL(int b1, int off) {
        emit(0x04);
        emit(palette[fourColor(b1, 0) | off]);
        emit(palette[fourColor(b1, 1) | off]);
        emit(palette[fourColor(b1, 2) | off]);
        emit(palette[fourColor(b1, 3) | off]);
    }

    private void renderByte16ColorsL(int b1, int off) {
        emit(0x02);
        emit(palette[sixteenColor(b1, 0) | off]);
        emit(palette[sixteenColor(b1, 1) | off]);
    }

    private void renderByte256ColorsL(int b1) {
        emit(0x01);
        emit(b1);
    }

    private void renderBytes2Colors(int b1, int b2, int off1, int off2) {
        emit(0x06);
        emit(palette[off1]);
        emit(palette[1 | off1]);
        emit(b1);
        emit(palette[off2]);
        emit(palette[1 | off2]);
        emit(b2);
    }

    private void renderBytes4Colors(int b1, int b2, int off1, int off2) {
        emit(0x08);
        emit(palette[fourColor(b1, 0) | off1]);
        emit(palette[fourColor(b1, 1) | off1]);
        emit(palette[fourColor(b1, 2) | off1]);
        emit(palette[fourColor(b1, 3) | off1]);
        emit(palette[fourColor(b2, 0) | off2]);
        emit(palette[fourColor(b2, 1) | off2]);
        emit(palette[fourColor(b2, 2) | off2]);
        emit(palette[fourColor(b2, 3) | off2]);
    }

    private void renderBytes16Colors(int b1, int b2, int off1, int off2) {
        emit(0x04);
        emit(palette[sixteenColor(b1, 0) | off1]);
        emit(palette[sixteenColor(b1, 1) | off1]);
        emit(palette[sixteenColor(b2, 0) | off2]);
        emit(palette[sixteenColor(b2, 1) | off2]);
    }

    private void renderBytes256Colors(int b1, int b2) {
        emit(0x02);
        emit(b1);
        emit(b2);
    }

    private void renderBytesAttribute(int b1, int attr) {
        emit(0x03);
        emit(palette[attr >> 4]);
        emit(palette[attr & 15]);
        emit(b1);
    }

    static int fourColor(int i, int k) {
        switch (k) {
            case 0:
                return ((i >> 2) & 2) | ((i >> 7) & 1);
            case 1:
                return ((i >> 1) & 2) | ((i >> 6) & 1);
            case 2:
                return (i & 2) | ((i >> 5) & 1);
            default:
                return ((i << 1) & 2) | ((i >> 4) & 1);
        }
    }

    static int sixteenColor(int i, int k) {
        return k == 0
                ? ((i << 2) & 8) | ((i >> 3) & 4) | ((i >> 2) & 2) | ((i >> 7) & 1)
                : ((i << 3) & 8) | ((i >> 2) & 4) | ((i >> 1) & 2) | ((i >> 6) & 1);
    }

    /* ------------------------------------------------------------------ */
    /* renderer selection (reference setRenderer + rendererIndexTable)     */

    private static final byte[] RENDERER_INDEX_TABLE = new byte[512];

    static {
        int[] row = {
            /* video mode 0 */
            3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3,
            3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3,
            3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3,
            3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3,
            /* video mode 1 (PIXEL) */
            4, 0, 0, 0, 5, 0, 0, 0, 6, 0, 0, 0, 7, 0, 0, 0,
            8, 0, 0, 0, 9, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            10, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            11, 11, 11, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            /* video mode 2 (ATTRIBUTE) */
            12, 12, 12, 12, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            /* video mode 3 (CH256) */
            13, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            14, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            15, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            16, 16, 16, 16, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            /* video mode 4 (CH128) */
            17, 0, 18, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            19, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            20, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            21, 21, 21, 21, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            /* video mode 5 (CH64) */
            22, 23, 24, 25, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            26, 27, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            28, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            29, 29, 29, 29, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            /* video mode 6 (invalid) */
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            /* video mode 7 (LPIXEL) */
            30, 0, 0, 0, 31, 0, 0, 0, 32, 0, 0, 0, 33, 0, 0, 0,
            34, 0, 0, 0, 35, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            36, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            37, 37, 37, 37, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0
        };
        for (int i = 0; i < 512; i++) {
            RENDERER_INDEX_TABLE[i] = (byte) row[i];
        }
    }

    private void setRenderer() {
        if (!displayEnabled) {
            rendererIndex = (videoMode == 0) ? 1 : 2;
            return;
        }
        int n =
                ((videoMode & 7) << 6)
                        | ((colorMode & 3) << 4)
                        | (msbAlt ? 8 : 0)
                        | (lsbAlt ? 4 : 0)
                        | (altInd1 ? 2 : 0)
                        | (altInd0 ? 1 : 0);
        rendererIndex = RENDERER_INDEX_TABLE[n];
    }

    /* ------------------------------------------------------------------ */
    /* the renderers                                                       */

    private void renderGeneric() {
        switch (videoMode) {
            case 1:
                {
                    /* PIXEL */
                    int b1 = vread(ld1Addr);
                    ld1Addr = (ld1Addr + 1) & 0xffff;
                    int m1 = 0;
                    if (altInd0) m1 |= (b1 & 0x40) >> 4;
                    if (altInd1 && (b1 & 0x80) != 0) m1 |= 0x02;
                    if (lsbAlt && (b1 & 0x01) != 0) {
                        b1 &= 0xfe;
                        m1 |= 0x04;
                    }
                    if (msbAlt && (b1 & 0x80) != 0) {
                        b1 &= 0x7f;
                        m1 |= 0x02;
                    }
                    int b2 = vread(ld1Addr);
                    dataBusState = b2;
                    int m2 = 0;
                    if (altInd0) m2 |= (b2 & 0x40) >> 4;
                    if (altInd1 && (b2 & 0x80) != 0) m2 |= 0x02;
                    if (lsbAlt && (b2 & 0x01) != 0) {
                        b2 &= 0xfe;
                        m2 |= 0x04;
                    }
                    if (msbAlt && (b2 & 0x80) != 0) {
                        b2 &= 0x7f;
                        m2 |= 0x02;
                    }
                    switch (colorMode) {
                        case 0:
                            renderBytes2Colors(b1, b2, m1, m2);
                            break;
                        case 1:
                            renderBytes4Colors(b1, b2, m1, m2);
                            break;
                        case 2:
                            renderBytes16Colors(b1, b2, m1, m2);
                            break;
                        default:
                            renderBytes256Colors(b1, b2);
                            break;
                    }
                    break;
                }
            case 2:
                {
                    /* ATTRIBUTE */
                    int a = vread(ld1Addr);
                    int b = vread(ld2Addr);
                    ld2Addr = (ld2Addr + 1) & 0xffff;
                    dataBusState = b;
                    if (lsbAlt) b &= 0xfe;
                    if (msbAlt) b &= 0x7f;
                    switch (colorMode) {
                        case 0:
                            renderBytesAttribute(b, a);
                            break;
                        case 1:
                            {
                                int c0 = palette[a >> 4];
                                int c1 = palette[a & 0x0f];
                                emit(0x04);
                                emit(c0 + ((b >> 7) & 1) * (c1 - c0));
                                emit(c0 + ((b >> 6) & 1) * (c1 - c0));
                                emit(c0 + ((b >> 5) & 1) * (c1 - c0));
                                emit(c0 + ((b >> 4) & 1) * (c1 - c0));
                                break;
                            }
                        case 2:
                            {
                                int c0 = palette[a >> 4];
                                int c1 = palette[a & 0x0f];
                                emit(0x02);
                                emit(c0 + ((b >> 7) & 1) * (c1 - c0));
                                emit(c0 + ((b >> 6) & 1) * (c1 - c0));
                                break;
                            }
                        default:
                            renderByte256ColorsL(b);
                            break;
                    }
                    break;
                }
            case 3:
            case 4:
            case 5:
            case 6:
                {
                    /* CH256/CH128/CH64/invalid */
                    int c = vread(ld1Addr);
                    int a = 0xffff;
                    if (videoMode == 3) a = ((ld2Addr << 8) | c) & 0xffff;
                    else if (videoMode == 4) a = ((ld2Addr << 7) | (c & 0x7f)) & 0xffff;
                    else if (videoMode == 5) a = ((ld2Addr << 6) | (c & 0x3f)) & 0xffff;
                    int b = vread(a);
                    dataBusState = b;
                    int m = 0;
                    if (altInd0) m |= (c & 0x40) >> 4;
                    if (altInd1 && (c & 0x80) != 0) m |= 0x02;
                    if (lsbAlt && (b & 0x01) != 0) {
                        b &= 0xfe;
                        m |= 0x04;
                    }
                    if (msbAlt && (b & 0x80) != 0) {
                        b &= 0x7f;
                        m |= 0x02;
                    }
                    switch (colorMode) {
                        case 0:
                            renderByte2ColorsL(b, m);
                            break;
                        case 1:
                            renderByte4ColorsL(b, m);
                            break;
                        case 2:
                            renderByte16ColorsL(b, m);
                            break;
                        default:
                            renderByte256ColorsL(b);
                            break;
                    }
                    break;
                }
            case 7:
                {
                    /* LPIXEL */
                    int b = vread(ld1Addr);
                    dataBusState = b;
                    int m = 0;
                    if (altInd0) m |= (b & 0x40) >> 4;
                    if (altInd1 && (b & 0x80) != 0) m |= 0x02;
                    if (lsbAlt && (b & 0x01) != 0) {
                        b &= 0xfe;
                        m |= 0x04;
                    }
                    if (msbAlt && (b & 0x80) != 0) {
                        b &= 0x7f;
                        m |= 0x02;
                    }
                    switch (colorMode) {
                        case 0:
                            renderByte2ColorsL(b, m);
                            break;
                        case 1:
                            renderByte4ColorsL(b, m);
                            break;
                        case 2:
                            renderByte16ColorsL(b, m);
                            break;
                        default:
                            renderByte256ColorsL(b);
                            break;
                    }
                    break;
                }
            default: /* VSYNC */
                dataBusState = vread(ld1Addr);
                renderByte256ColorsL(0x00);
                break;
        }
        ld1Addr = (ld1Addr + 1) & 0xffff;
    }

    private void renderByIndex() {
        switch (rendererIndex) {
            case 0:
                renderGeneric();
                return;
            case 1:
                renderByte256ColorsL(0x00);
                return; /* blank */
            case 2:
                renderByte256ColorsL(borderColor);
                return; /* border */
            case 3: /* sync */
                dataBusState = vread(ld1Addr);
                ld1Addr = (ld1Addr + 1) & 0xffff;
                renderByte256ColorsL(0x00);
                return;
            case 4:
                pixel2(0, 0);
                return;
            case 5:
                pixel2(((vreadPeek(0) & 0x01) << 2), ((vreadPeek(1) & 0x01) << 2), 0xfe, 0xfe);
                return;
            case 6:
                pixel2(((vreadPeek(0) & 0x80) >> 6), ((vreadPeek(1) & 0x80) >> 6), 0x7f, 0x7f);
                return;
            case 7:
                pixel2(
                        (((vreadPeek(0) & 0x80) >> 6) | ((vreadPeek(0) & 0x01) << 2)),
                        (((vreadPeek(1) & 0x80) >> 6) | ((vreadPeek(1) & 0x01) << 2)),
                        0x7e,
                        0x7e);
                return;
            case 8:
                pixel4(0, 0);
                return;
            case 9:
                pixel4(((vreadPeek(0) & 0x01) << 2), ((vreadPeek(1) & 0x01) << 2));
                return;
            case 10:
                {
                    int b1 = vread(ld1Addr);
                    ld1Addr = (ld1Addr + 1) & 0xffff;
                    int b2 = vread(ld1Addr);
                    ld1Addr = (ld1Addr + 1) & 0xffff;
                    dataBusState = b2;
                    renderBytes16Colors(b1, b2, 0, 0);
                    return;
                }
            case 11:
                {
                    int b1 = vread(ld1Addr);
                    ld1Addr = (ld1Addr + 1) & 0xffff;
                    int b2 = vread(ld1Addr);
                    ld1Addr = (ld1Addr + 1) & 0xffff;
                    dataBusState = b2;
                    renderBytes256Colors(b1, b2);
                    return;
                }
            case 12:
                {
                    dataBusState = vread(ld2Addr);
                    renderBytesAttribute(dataBusState, vread(ld1Addr));
                    ld1Addr = (ld1Addr + 1) & 0xffff;
                    ld2Addr = (ld2Addr + 1) & 0xffff;
                    return;
                }
            case 13:
            case 14:
            case 15:
            case 16:
                {
                    int ch = vread(ld1Addr);
                    int b = vread(((ld2Addr << 8) | ch) & 0xffff);
                    ld1Addr = (ld1Addr + 1) & 0xffff;
                    dataBusState = b;
                    switch (rendererIndex) {
                        case 13:
                            renderByte2ColorsL(b, 0);
                            break;
                        case 14:
                            renderByte4ColorsL(b, 0);
                            break;
                        case 15:
                            renderByte16ColorsL(b);
                            break;
                        default:
                            renderByte256ColorsL(b);
                            break;
                    }
                    return;
                }
            case 17:
            case 18:
            case 19:
            case 20:
            case 21:
                {
                    int ch = vread(ld1Addr);
                    int b = vread(((ld2Addr << 7) | (ch & 0x7f)) & 0xffff);
                    ld1Addr = (ld1Addr + 1) & 0xffff;
                    dataBusState = b;
                    switch (rendererIndex) {
                        case 17:
                            renderByte2ColorsL(b, 0);
                            break;
                        case 18:
                            renderByte2ColorsL(b, (ch & 0x80) >> 6);
                            break;
                        case 19:
                            renderByte4ColorsL(b, 0);
                            break;
                        case 20:
                            renderByte16ColorsL(b);
                            break;
                        default:
                            renderByte256ColorsL(b);
                            break;
                    }
                    return;
                }
            case 22:
            case 23:
            case 24:
            case 25:
            case 26:
            case 27:
            case 28:
            case 29:
                {
                    int ch = vread(ld1Addr);
                    int b = vread(((ld2Addr << 6) | (ch & 0x3f)) & 0xffff);
                    ld1Addr = (ld1Addr + 1) & 0xffff;
                    dataBusState = b;
                    switch (rendererIndex) {
                        case 22:
                            renderByte2ColorsL(b, 0);
                            break;
                        case 23:
                            renderByte2ColorsL(b, (ch & 0x40) >> 4);
                            break;
                        case 24:
                            renderByte2ColorsL(b, (ch & 0x80) >> 6);
                            break;
                        case 25:
                            renderByte2ColorsL(b, ((ch & 0x80) >> 6) + ((ch & 0x40) >> 4));
                            break;
                        case 26:
                            renderByte4ColorsL(b, 0);
                            break;
                        case 27:
                            renderByte4ColorsL(b, (ch & 0x40) >> 4);
                            break;
                        case 28:
                            renderByte16ColorsL(b);
                            break;
                        default:
                            renderByte256ColorsL(b);
                            break;
                    }
                    return;
                }
            case 30:
            case 31:
            case 32:
            case 33:
            case 34:
            case 35:
            case 36:
            case 37:
                {
                    int b = vread(ld1Addr);
                    ld1Addr = (ld1Addr + 1) & 0xffff;
                    dataBusState = b;
                    switch (rendererIndex) {
                        case 30:
                            renderByte2ColorsL(b, 0);
                            break;
                        case 31:
                            renderByte2ColorsL(b & 0xfe, (b & 0x01) << 2);
                            break;
                        case 32:
                            renderByte2ColorsL(b & 0x7f, (b & 0x80) >> 6);
                            break;
                        case 33:
                            renderByte2ColorsL(b & 0x7e, ((b & 0x80) >> 6) | ((b & 0x01) << 2));
                            break;
                        case 34:
                            renderByte4ColorsL(b, 0);
                            break;
                        case 35:
                            renderByte4ColorsL(b & 0xfe, (b & 0x01) << 2);
                            break;
                        case 36:
                            renderByte16ColorsL(b);
                            break;
                        default:
                            renderByte256ColorsL(b);
                            break;
                    }
                    return;
                }
            default:
                renderGeneric();
        }
    }

    private void renderByte16ColorsL(int b1) {
        renderByte16ColorsL(b1, 0);
    }

    private void pixel2(int m1, int m2) {
        pixel2(m1, m2, 0xff, 0xff);
    }

    private int vreadPeek(int plus) {
        return vread((ld1Addr + plus) & 0xffff);
    }

    private void pixel2(int m1, int m2, int mask1, int mask2) {
        int b1 = vread(ld1Addr) & mask1;
        ld1Addr = (ld1Addr + 1) & 0xffff;
        int b2 = vread(ld1Addr) & mask2;
        ld1Addr = (ld1Addr + 1) & 0xffff;
        dataBusState = b2;
        renderBytes2Colors(b1, b2, m1, m2);
    }

    private void pixel4(int m1, int m2) {
        int b1 = vread(ld1Addr);
        ld1Addr = (ld1Addr + 1) & 0xffff;
        int b2 = vread(ld1Addr);
        ld1Addr = (ld1Addr + 1) & 0xffff;
        dataBusState = b2;
        renderBytes4Colors(b1 & 0xff, b2 & 0xff, m1, m2);
    }

    /* reference renderSlot_noData */
    private void renderSlotNoData() {
        if (currentSlot < 8) {
            /* FIXME hack from the reference: slot 7 may not be border,
            the real machine still shows HBLANK here */
            emit(0x01);
            emit((colorMode != 3 && videoMode != 0) ? palette[0] : 0x00);
        } else {
            /* in slot >= 54, repeat the last data byte from the bus */
            int savedLD1 = ld1Addr;
            int savedLD2 = ld2Addr;
            int b0 = vread(0xfffe);
            int b1 = vread(0xffff);
            ld1Addr = 0xfffe;
            ld2Addr = 0xfffe;
            vwrite(0xfffe, dataBusState);
            vwrite(0xffff, dataBusState);
            if (videoMode >= 3 && videoMode < 6) {
                /* replace character modes with invalid mode to force
                LD2 = 0xFFFF */
                int savedMode = videoMode;
                videoMode = 6;
                renderGeneric();
                videoMode = savedMode;
            } else {
                renderByIndex();
            }
            vwrite(0xfffe, b0);
            vwrite(0xffff, b1);
            ld1Addr = savedLD1;
            ld2Addr = savedLD2;
        }
    }

    /* ------------------------------------------------------------------ */

    /** One NICK slot; called at slot rate from Enterprise.cycle(). */
    public void runOneSlot() {
        if (currentSlot == rightMargin) {
            displayEnabled = false;
            setRenderer();
            if (vsyncState) {
                vsyncState = false;
                vsyncStateChange(false, currentSlot);
            }
        } else if (currentSlot == leftMargin) {
            displayEnabled = true;
            setRenderer();
            boolean wasVsync = vsyncState;
            vsyncState = (videoMode == 0);
            if (vsyncState != wasVsync) {
                vsyncStateChange(vsyncState, currentSlot);
            }
        }
        if (!(currentSlot >= 8 && currentSlot < 54)) {
            switch (currentSlot) {
                case 0:
                    {
                        nLines = 256 - vread(lptCurrentAddr);
                        int modeByte = vread(lptCurrentAddr + 1);
                        boolean irq = (modeByte & 0x80) != 0;
                        dataBusState = modeByte;
                        if (irq != irqFlag) {
                            irqFlag = irq;
                            machine.dave().setVideoInterrupt(irq);
                        }
                        colorMode = (modeByte >> 5) & 3;
                        vresMode = (modeByte & 0x10) != 0;
                        videoMode = (modeByte >> 1) & 7;
                        reloadFlag = (modeByte & 0x01) != 0;
                        if (vsyncState && videoMode != 0) {
                            vsyncState = false;
                            vsyncStateChange(false, currentSlot);
                        }
                        break;
                    }
                case 1:
                    {
                        int lm = vread(lptCurrentAddr + 2);
                        lsbAlt = (lm & 0x40) != 0;
                        msbAlt = (lm & 0x80) != 0;
                        leftMargin = lm & 0x3f;
                        int rm = vread(lptCurrentAddr + 3);
                        altInd1 = (rm & 0x40) != 0;
                        altInd0 = (rm & 0x80) != 0;
                        dataBusState = rm;
                        rightMargin = rm & 0x3f;
                        break;
                    }
                case 2:
                    dataBusState = vread(lptCurrentAddr + 5);
                    if (linesRemaining <= 0 || !vresMode) {
                        ld1Addr = vread(lptCurrentAddr + 4) | (dataBusState << 8);
                    }
                    break;
                case 3:
                    {
                        int ld2Base = vread(lptCurrentAddr + 6);
                        dataBusState = vread(lptCurrentAddr + 7);
                        ld2Base |= dataBusState << 8;
                        if (videoMode >= 3 && videoMode <= 5) {
                            ld2Addr = (ld2Addr + 1) & 0xffff;
                        }
                        if (linesRemaining <= 0) {
                            ld2Addr = ld2Base;
                            linesRemaining = nLines;
                        }
                        break;
                    }
                case 4:
                    palette[0] = vread(lptCurrentAddr + 8);
                    palette[1] = vread(lptCurrentAddr + 9);
                    dataBusState = palette[1];
                    break;
                case 5:
                    palette[2] = vread(lptCurrentAddr + 10);
                    palette[3] = vread(lptCurrentAddr + 11);
                    dataBusState = palette[3];
                    break;
                case 6:
                    palette[4] = vread(lptCurrentAddr + 12);
                    palette[5] = vread(lptCurrentAddr + 13);
                    dataBusState = palette[5];
                    break;
                case 7:
                    palette[6] = vread(lptCurrentAddr + 14);
                    palette[7] = vread(lptCurrentAddr + 15);
                    dataBusState = palette[7];
                    lineBufPtr = 0; /* begin display area */
                    // $FALL-THROUGH$
                case 54:
                    if (displayEnabled) {
                        renderSlotNoData();
                    } else {
                        renderByIndex();
                    }
                    break;
                case 55: /* end of display area */
                    drawLine(lineBuf, lineBufPtr);
                    break;
                case 56:
                    linesRemaining--;
                    if (linesRemaining == 0 || (lptFlags & 0x80) != 0) {
                        if ((port3Value & 0x40) != 0) {
                            if (((reloadFlag ? 1 : 0) | (lptFlags & 0x40)) == 0) {
                                lptCurrentAddr = (lptCurrentAddr + 0x10) & 0xfff0;
                            } else {
                                lptCurrentAddr = lptBaseAddr;
                            }
                        }
                    }
                    lptFlags = (port3Value & ((~port3Value) >> 1)) & 0x40;
                    currentSlot = -1;
                    break;
                default:
                    break;
            }
            if (displayEnabled) {
                ld1Addr = (ld1Addr + ((videoMode == 1) ? 1 : 0) + 1) & 0xffff;
                ld2Addr = (ld2Addr + ((videoMode == 2) ? 1 : 0)) & 0xffff;
            }
            currentSlot++;
            return;
        }
        currentSlot++;
        renderByIndex();
    }

    /* ------------------------------------------------------------------ */
    /* vertical window (reference FLTKDisplay_::drawLine/vsyncStateChange) */

    private void vsyncStateChange(boolean newState, int slot) {
        if (vsyncSink != null) vsyncSink.accept(newState, slot);
        vsyncWrapped(newState, slot);
    }

    private void vsyncWrapped(boolean newState, int slot) {
        if (newState && vsyncCnt >= (VSYNC_MIN_LINES + 2 - VSYNC_OFFSET)) {
            vsyncCnt = 2 - VSYNC_OFFSET;
            oddFrame = (slot >= 20 && slot < 48);
        }
    }

    private void drawLine(byte[] buf, int nBytes) {
        if (tokenSink != null) {
            tokenSink.accept(java.util.Arrays.copyOf(buf, nBytes), nBytes);
        }
        decodeLine(buf, nBytes);
        if (rowSink != null && curLine >= 0 && curLine < 578) {
            int row = (curLine + (oddFrame ? 1 : 0)) >> 1;
            if (row >= 0 && row < FB_HEIGHT) {
                rowSink.accept(
                        row,
                        java.util.Arrays.copyOfRange(
                                frame, row * FB_WIDTH, row * FB_WIDTH + FB_WIDTH));
            }
        }
        if (vsyncCnt != 0) {
            curLine += 2;
            if (vsyncCnt >= (VSYNC_MIN_LINES + 2 - VSYNC_OFFSET)
                    && (vsyncState || vsyncCnt >= (VSYNC_MAX_LINES + 2 - VSYNC_OFFSET))) {
                vsyncCnt = 2 - VSYNC_OFFSET;
            }
            vsyncCnt++;
        } else {
            curLine = oddFrame ? -1 : 0;
            vsyncCnt = 1;
            oddFrame = false;
            frameWrapped = true;
        }
    }

    /* reference FLTKDisplay_::decodeLine: expand the token stream into a
    768 pixel row and store it in the framebuffer */
    private void decodeLine(byte[] buf, int nBytes) {
        int row = curLine >= 0 ? (curLine + (oddFrame ? 1 : 0)) >> 1 : -1;
        if (curLine < 0 || curLine >= 578) {
            row = -1;
        }
        int p = 0;
        int i = 0;
        while (p < FB_WIDTH) {
            switch (buf[i] & 0xff) {
                case 0x00:
                    do {
                        if (row >= 0 && row < FB_HEIGHT) {
                            for (int k = 0; k < 16 && p + k < FB_WIDTH; k++) {
                                frame[row * FB_WIDTH + p + k] = 0xff000000;
                            }
                        }
                        p += 16;
                        i += 1;
                    } while (p < FB_WIDTH && (buf[i] & 0xff) == 0x00);
                    break;
                case 0x01:
                    do {
                        int c = toRGB(buf[i + 1]);
                        if (row >= 0 && row < FB_HEIGHT) {
                            for (int k = 0; k < 16 && p + k < FB_WIDTH; k++) {
                                frame[row * FB_WIDTH + p + k] = c;
                            }
                        }
                        p += 16;
                        i += 2;
                    } while (p < FB_WIDTH && (buf[i] & 0xff) == 0x01);
                    break;
                case 0x02:
                    do {
                        int c0 = toRGB(buf[i + 1]);
                        int c1 = toRGB(buf[i + 2]);
                        if (row >= 0 && row < FB_HEIGHT) {
                            for (int k = 0; k < 8 && p + k < FB_WIDTH; k++) {
                                frame[row * FB_WIDTH + p + k] = c0;
                            }
                            for (int k = 8; k < 16 && p + k < FB_WIDTH; k++) {
                                frame[row * FB_WIDTH + p + k] = c1;
                            }
                        }
                        p += 16;
                        i += 3;
                    } while (p < FB_WIDTH && (buf[i] & 0xff) == 0x02);
                    break;
                case 0x03:
                    do {
                        int c0 = toRGB(buf[i + 1]);
                        int c1 = toRGB(buf[i + 2]);
                        int b = buf[i + 3] & 0xff;
                        if (row >= 0 && row < FB_HEIGHT) {
                            for (int k = 0; k < 8; k++) {
                                frame[row * FB_WIDTH + p + 2 * k] =
                                        frame[row * FB_WIDTH + p + 2 * k + 1] =
                                                ((b & (128 >> k)) != 0) ? c1 : c0;
                            }
                        }
                        p += 16;
                        i += 4;
                    } while (p < FB_WIDTH && (buf[i] & 0xff) == 0x03);
                    break;
                case 0x04:
                    do {
                        if (row >= 0 && row < FB_HEIGHT) {
                            for (int q = 0; q < 4; q++) {
                                int c = toRGB(buf[i + 1 + q]);
                                for (int k = 0; k < 4; k++) {
                                    frame[row * FB_WIDTH + p + q * 4 + k] = c;
                                }
                            }
                        }
                        p += 16;
                        i += 5;
                    } while (p < FB_WIDTH && (buf[i] & 0xff) == 0x04);
                    break;
                case 0x06:
                    do {
                        int c0 = buf[i + 1] & 0xff;
                        int c1 = buf[i + 2] & 0xff;
                        int b = buf[i + 3] & 0xff;
                        if (row >= 0 && row < FB_HEIGHT) {
                            for (int k = 0; k < 8; k++) {
                                frame[row * FB_WIDTH + p + k] =
                                        toRGB(((b & (128 >> k)) != 0) ? c1 : c0);
                            }
                        }
                        c0 = buf[i + 4] & 0xff;
                        c1 = buf[i + 5] & 0xff;
                        b = buf[i + 6] & 0xff;
                        if (row >= 0 && row < FB_HEIGHT) {
                            for (int k = 0; k < 8; k++) {
                                frame[row * FB_WIDTH + p + 8 + k] =
                                        toRGB(((b & (128 >> k)) != 0) ? c1 : c0);
                            }
                        }
                        p += 16;
                        i += 7;
                    } while (p < FB_WIDTH && (buf[i] & 0xff) == 0x06);
                    break;
                case 0x08:
                    do {
                        if (row >= 0 && row < FB_HEIGHT) {
                            for (int q = 0; q < 8; q++) {
                                int c = toRGB(buf[i + 1 + q]);
                                frame[row * FB_WIDTH + p + 2 * q] = c;
                                frame[row * FB_WIDTH + p + 2 * q + 1] = c;
                            }
                        }
                        p += 16;
                        i += 9;
                    } while (p < FB_WIDTH && (buf[i] & 0xff) == 0x08);
                    break;
                default:
                    if (row >= 0 && row < FB_HEIGHT) {
                        for (int k = p; k < FB_WIDTH; k++) {
                            frame[row * FB_WIDTH + k] = 0xff000000;
                        }
                    }
                    p = FB_WIDTH;
                    break;
            }
        }
        /* mirror the row into the live display pixels.
        The token row spans slots 7..54, but on the real machine slot 7
        and slot 54 are HBLANK (see the reference's own FIXME) and the
        stale leading bytes of slots 0..6 never reach the CRT.  The live
        picture therefore shows border colour in those 16 px columns on
        each side instead of the reference line-buffer residue. */
        if (pixels != null && display != null && row >= 0) {
            int w = display.imageWidth;
            int h = display.imageHeight;
            int y0 = row * h / FB_HEIGHT;
            int y1 = (row + 1) * h / FB_HEIGHT;
            if (y1 > h) y1 = h;
            int brd = toRGB(borderColor);
            for (int dy = y0; dy < y1; dy++) {
                for (int x = 0; x < w; x++) {
                    int fx = x * FB_WIDTH / w;
                    if (fx >= FB_WIDTH) fx = FB_WIDTH - 1;
                    pixels[dy * w + x] = (fx < 16 || fx >= 752) ? brd : frame[row * FB_WIDTH + fx];
                }
            }
        }
    }

    private void clearLineBuffer() {
        java.util.Arrays.fill(lineBuf, (byte) 0);
        for (int i = 0; i < 114; i += 2) {
            lineBuf[i] = 0x01;
            lineBuf[i + 1] = (byte) borderColor;
        }
        lineBufPtr = 0;
    }
}
