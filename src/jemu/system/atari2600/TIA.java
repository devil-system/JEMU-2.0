/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulates Atari 2600 TIA graphics, collision registers and audio channels.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atari2600;

import java.awt.*;
import java.util.LinkedList;
import java.util.Iterator;
import jemu.core.device.*;
import jemu.core.renderer.*;
import jemu.ui.*;

/**
 * TIA - Television Interface Adaptor (Atari 2600)
 *
 * <p>Audio section implements cycle-accurate TIA sound generation matching the Stella emulator and
 * MAME's TIA implementation.
 *
 * <p>Rendering uses 2x horizontal scaling: each TIA pixel is rendered as two output pixels,
 * resulting in a 320-pixel wide display.
 *
 * @author Markus
 */
public class TIA extends Renderer implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    // =========================================================================
    // TIA WRITE REGISTERS
    // =========================================================================
    public static final int VSYNC = 0x00;
    public static final int VBLANK = 0x01;
    public static final int WSYNC = 0x02;
    public static final int RSYNC = 0x03;
    public static final int NUSIZ0 = 0x04;
    public static final int NUSIZ1 = 0x05;
    public static final int COLUP0 = 0x06;
    public static final int COLUP1 = 0x07;
    public static final int COLUPF = 0x08;
    public static final int COLUBK = 0x09;
    public static final int CTRLPF = 0x0A;
    public static final int REFP0 = 0x0B;
    public static final int REFP1 = 0x0C;
    public static final int PF0 = 0x0D;
    public static final int PF1 = 0x0E;
    public static final int PF2 = 0x0F;
    public static final int RESP0 = 0x10;
    public static final int RESP1 = 0x11;
    public static final int RESM0 = 0x12;
    public static final int RESM1 = 0x13;
    public static final int RESBL = 0x14;
    public static final int AUDC0 = 0x15;
    public static final int AUDC1 = 0x16;
    public static final int AUDF0 = 0x17;
    public static final int AUDF1 = 0x18;
    public static final int AUDV0 = 0x19;
    public static final int AUDV1 = 0x1A;
    public static final int GRP0 = 0x1B;
    public static final int GRP1 = 0x1C;
    public static final int ENAM0 = 0x1D;
    public static final int ENAM1 = 0x1E;
    public static final int ENABL = 0x1F;
    public static final int HMP0 = 0x20;
    public static final int HMP1 = 0x21;
    public static final int HMM0 = 0x22;
    public static final int HMM1 = 0x23;
    public static final int HMBL = 0x24;
    public static final int VDELP0 = 0x25;
    public static final int VDELP1 = 0x26;
    public static final int VDELBL = 0x27;
    public static final int RESMP0 = 0x28;
    public static final int RESMP1 = 0x29;
    public static final int HMOVE = 0x2A;
    public static final int HMCLR = 0x2B;
    public static final int CXCLR = 0x2C;

    // =========================================================================
    // TIA READ REGISTERS
    // =========================================================================
    public static final int CXM0P = 0x00;
    public static final int CXM1P = 0x01;
    public static final int CXP0FB = 0x02;
    public static final int CXP1FB = 0x03;
    public static final int CXM0FB = 0x04;
    public static final int CXM1FB = 0x05;
    public static final int CXBLPF = 0x06;
    public static final int CXPPMM = 0x07;
    public static final int INPT0 = 0x08;
    public static final int INPT1 = 0x09;
    public static final int INPT2 = 0x0A;
    public static final int INPT3 = 0x0B;
    public static final int INPT4 = 0x0C;
    public static final int INPT5 = 0x0D;

    // =========================================================================
    // DISPLAY / TIMING CONSTANTS
    // =========================================================================
    protected static final int TIA_CLOCKS_PER_LINE = 228;
    protected static final int HBLANK_CLOCKS = 68;
    protected static final int TIA_VISIBLE_WIDTH = 160; // internal TIA resolution
    protected static final int VISIBLE_WIDTH = 320; // output width (2x scaled)
    protected static final int VISIBLE_HEIGHT = 222;
    protected static final int PIXEL_SCALE = 2; // horizontal scale factor

    protected static final int RENDER_TOP_MARGIN = 8;
    protected static final int DEFAULT_VBLANK_LINES = 37;

    protected static final int RESET_PIPELINE_DELAY_PLAYER = 8;
    protected static final int RESET_PIPELINE_DELAY_MISSILE_BALL = 7;

    protected static final int WRITE_DELAY_TIA_CLOCKS = 6;

    protected static final Dimension DISPLAY_SIZE = new Dimension(VISIBLE_WIDTH, VISIBLE_HEIGHT);

    // =========================================================================
    // PENDING WRITES
    // =========================================================================
    protected static class PendingWrite {
        int register;
        int value;
        int delay;
    }

    protected LinkedList<PendingWrite> pendingWrites = new LinkedList<>();

    // =========================================================================
    // COLOR REGISTERS
    // =========================================================================
    protected int colup0 = 0, colup1 = 0, colupf = 0, colubk = 0;

    // =========================================================================
    // PLAYFIELD
    // =========================================================================
    protected int pf0 = 0, pf1 = 0, pf2 = 0;
    protected boolean pfReflect = false, pfScore = false, pfPriority = false;

    // =========================================================================
    // PLAYER / MISSILE / BALL
    // =========================================================================
    protected int grp0 = 0, grp1 = 0;
    protected int grp0Old = 0, grp1Old = 0;
    protected boolean refp0 = false, refp1 = false;
    protected boolean vdelp0 = false, vdelp1 = false;
    protected int nusiz0 = 0, nusiz1 = 0;
    protected boolean enam0 = false, enam1 = false;
    protected boolean resmp0 = false, resmp1 = false;
    protected boolean enabl = false, enablOld = false;
    protected boolean vdelbl = false;
    protected int ballSize = 0;

    protected int posP0 = 0, posP1 = 0;
    protected int posM0 = 0, posM1 = 0;
    protected int posBL = 0;

    protected int hmP0 = 0, hmP1 = 0;
    protected int hmM0 = 0, hmM1 = 0;
    protected int hmBL = 0;

    // =========================================================================
    // FRAME / SCANLINE CONTROL
    // =========================================================================
    protected boolean vsync = false;
    protected boolean vblank = false;
    protected boolean hmoveBlank = false;

    protected int linesSinceVsyncEnd = 0;
    protected int vblankEndLine = -1;
    protected int renderLineOffset = 0;
    protected boolean renderOffsetValid = false;

    // =========================================================================
    // COLLISION REGISTERS
    // =========================================================================
    protected int cxm0p = 0, cxm1p = 0;
    protected int cxp0fb = 0, cxp1fb = 0;
    protected int cxm0fb = 0, cxm1fb = 0;
    protected int cxblpf = 0, cxppmm = 0;

    // =========================================================================
    // AUDIO STATE - Stella/MAME accurate
    // =========================================================================
    protected int audc0 = 0, audc1 = 0;
    protected int audf0 = 0, audf1 = 0;
    protected int audv0 = 0, audv1 = 0;

    protected int audioPrescaler = 0;
    protected static final int AUDIO_PRESCALER_PERIOD = 114;

    protected int[] freqCounter = new int[2];
    protected int poly4 = 0x0F;
    protected int poly5 = 0x1F;
    protected int poly9 = 0x1FF;

    protected boolean[] audioOutput = new boolean[2];
    protected int[] div3Counter = new int[2];
    protected boolean[] p4BitValid = new boolean[2];
    protected boolean[] p5BitValid = new boolean[2];

    protected int audioAccumulator = 0;
    protected int audioAccumulatorCount = 0;

    protected double audioLowPassState = 0.0;
    protected double audioHighPassState = 0.0;
    protected double audioHighPassPrev = 0.0;

    protected static final double LP_ALPHA = 0.40;
    protected static final double HP_ALPHA = 0.9965;
    protected static final double OUTPUT_GAIN = 90.0;

    // =========================================================================
    // INPUT
    // =========================================================================
    protected Atari2600Keyboard keyboard;
    protected boolean inputLatchEnabled = false;
    protected boolean inputLatchP0 = false;
    protected boolean inputLatchP1 = false;

    // =========================================================================
    // PALETTE
    // =========================================================================
    protected int[] palette;
    protected int paletteIndex = 0;

    // =========================================================================
    // RENDER BUFFER
    // =========================================================================
    protected int[] renderBuffer;

    // =========================================================================
    // COMPUTER REFERENCE
    // =========================================================================
    protected Computer computer;
    protected int frameEvent;

    // =========================================================================
    // CONSTRUCTOR
    // =========================================================================
    public TIA(Computer computer, int frameEvent) {
        super("Atari 2600 TIA");
        this.computer = computer;
        this.frameEvent = frameEvent;

        renderBuffer = new int[VISIBLE_WIDTH * VISIBLE_HEIGHT];
        palette = NTSCPalette.getPalette();

        reset();
    }

    public Dimension getDisplaySize(boolean large) {
        return DISPLAY_SIZE;
    }

    public void setKeyboard(Atari2600Keyboard keyboard) {
        this.keyboard = keyboard;
    }

    // =========================================================================
    // RESET
    // =========================================================================
    @Override
    public void reset() {
        super.reset();

        colup0 = colup1 = colupf = colubk = 0;
        pf0 = pf1 = pf2 = 0;
        pfReflect = pfScore = pfPriority = false;
        ballSize = 0;

        grp0 = grp1 = grp0Old = grp1Old = 0;
        refp0 = refp1 = false;
        vdelp0 = vdelp1 = vdelbl = false;
        nusiz0 = nusiz1 = 0;
        enam0 = enam1 = enabl = enablOld = false;
        resmp0 = resmp1 = false;

        posP0 = posP1 = 0;
        posM0 = posM1 = 0;
        posBL = 0;

        hmP0 = hmP1 = hmM0 = hmM1 = hmBL = 0;
        hmoveBlank = false;
        vsync = vblank = false;

        linesSinceVsyncEnd = 0;
        vblankEndLine = -1;
        renderLineOffset = DEFAULT_VBLANK_LINES - RENDER_TOP_MARGIN;
        renderOffsetValid = false;

        cxm0p = cxm1p = cxp0fb = cxp1fb = 0;
        cxm0fb = cxm1fb = cxblpf = cxppmm = 0;

        audc0 = audc1 = audf0 = audf1 = audv0 = audv1 = 0;
        audioPrescaler = 0;
        poly4 = 0x0F;
        poly5 = 0x1F;
        poly9 = 0x1FF;

        for (int ch = 0; ch < 2; ch++) {
            freqCounter[ch] = 0;
            audioOutput[ch] = false;
            div3Counter[ch] = 0;
            p4BitValid[ch] = false;
            p5BitValid[ch] = false;
        }

        audioAccumulator = 0;
        audioAccumulatorCount = 0;
        audioLowPassState = 0.0;
        audioHighPassState = 0.0;
        audioHighPassPrev = 0.0;

        inputLatchEnabled = false;
        inputLatchP0 = false;
        inputLatchP1 = false;

        pendingWrites.clear();

        clearBuffer();
    }

    protected void clearBuffer() {
        for (int i = 0; i < renderBuffer.length; i++) {
            renderBuffer[i] = 0xFF000000;
        }
    }

    // =========================================================================
    // FRAME MANAGEMENT
    // =========================================================================
    public int getBackgroundColor() {
        return palette[(colubk >> 1) & 0x7F];
    }

    public void startFrame() {
        hmoveBlank = false;
    }

    public void endFrame() {
        copyToDisplay();
    }

    protected void copyToDisplay() {
        if (pixels != null && renderBuffer != null) {
            System.arraycopy(
                    renderBuffer, 0, pixels, 0, Math.min(pixels.length, renderBuffer.length));
        }
    }

    // =========================================================================
    // TIA TICK - called once per TIA color clock (3.58 MHz)
    // =========================================================================
    public void tick(int scanline, int tiaClock) {
        int clockInLine = tiaClock % TIA_CLOCKS_PER_LINE;

        // Process pending (delayed) register writes
        processPendingWrites();

        // Audio prescaler
        audioPrescaler++;
        if (audioPrescaler >= AUDIO_PRESCALER_PERIOD) {
            audioPrescaler = 0;
            audioClockTick();
        }

        // Accumulate output level at TIA rate
        accumulateAudio();

        // Per-line init at clock 0
        if (clockInLine == 0) {
            hmoveBlank = false;
            linesSinceVsyncEnd++;
        }

        // HBLANK: nothing to draw
        if (clockInLine < HBLANK_CLOCKS) {
            return;
        }

        int bufferRow = linesSinceVsyncEnd - renderLineOffset;
        if (bufferRow < 0 || bufferRow >= VISIBLE_HEIGHT) {
            return;
        }

        // pixelX is the TIA-internal pixel coordinate (0..159)
        int pixelX = clockInLine - HBLANK_CLOCKS;
        if (pixelX < 0 || pixelX >= TIA_VISIBLE_WIDTH) {
            return;
        }

        // Calculate output buffer positions for the 2x scaled pixel
        int outX = pixelX * PIXEL_SCALE;
        int bufferIndex = bufferRow * VISIBLE_WIDTH + outX;
        if (bufferIndex < 0 || bufferIndex + 1 >= renderBuffer.length) {
            return;
        }

        if (vblank) {
            renderBuffer[bufferIndex] = 0xFF000000;
            renderBuffer[bufferIndex + 1] = 0xFF000000;
            return;
        }

        if (hmoveBlank && pixelX < 8) {
            // During HMOVE-extended HBLANK: collisions still update,
            // but pixels render as background color
            boolean pf = isPlayfieldPixel(pixelX);
            boolean bl = isBallPixel(pixelX);
            boolean p0 = isPlayerPixel(0, pixelX);
            boolean p1 = isPlayerPixel(1, pixelX);
            boolean m0 = isMissilePixel(0, pixelX);
            boolean m1 = isMissilePixel(1, pixelX);
            updateCollisions(p0, p1, m0, m1, pf, bl);

            int color;
            if (pf) {
                color = pfScore ? (pixelX < 80 ? colup0 : colup1) : colupf;
            } else {
                color = colubk;
            }
            int rgb = palette[(color >> 1) & 0x7F];
            renderBuffer[bufferIndex] = rgb;
            renderBuffer[bufferIndex + 1] = rgb;
            return;
        }

        int color = renderPixel(pixelX);
        int rgb = palette[(color >> 1) & 0x7F];
        renderBuffer[bufferIndex] = rgb;
        renderBuffer[bufferIndex + 1] = rgb;
    }

    // =========================================================================
    // PENDING WRITES PROCESSING
    // =========================================================================
    protected void processPendingWrites() {
        if (pendingWrites.isEmpty()) return;
        Iterator<PendingWrite> it = pendingWrites.iterator();
        while (it.hasNext()) {
            PendingWrite pw = it.next();
            pw.delay--;
            if (pw.delay <= 0) {
                applyWriteImmediate(pw.register, pw.value);
                it.remove();
            }
        }
    }

    protected void flushPendingWrites() {
        for (PendingWrite pw : pendingWrites) {
            applyWriteImmediate(pw.register, pw.value);
        }
        pendingWrites.clear();
    }

    // =========================================================================
    // PIXEL RENDERING
    // =========================================================================
    protected int renderPixel(int x) {
        boolean pf = isPlayfieldPixel(x);
        boolean bl = isBallPixel(x);
        boolean p0 = isPlayerPixel(0, x);
        boolean p1 = isPlayerPixel(1, x);
        boolean m0 = isMissilePixel(0, x);
        boolean m1 = isMissilePixel(1, x);

        updateCollisions(p0, p1, m0, m1, pf, bl);

        if (pfPriority) {
            if (pf || bl) return pfScore ? ((x < 80) ? colup0 : colup1) : colupf;
            if (p0 || m0) return colup0;
            if (p1 || m1) return colup1;
        } else {
            if (p0 || m0) return colup0;
            if (p1 || m1) return colup1;
            if (pf || bl) return pfScore ? ((x < 80) ? colup0 : colup1) : colupf;
        }
        return colubk;
    }

    // =========================================================================
    // PLAYFIELD
    // =========================================================================
    protected boolean isPlayfieldPixel(int x) {
        int pfBit;
        if (x < 80) {
            pfBit = x / 4;
        } else {
            pfBit = pfReflect ? (19 - ((x - 80) / 4)) : ((x - 80) / 4);
        }
        if (pfBit < 0 || pfBit > 19) return false;
        if (pfBit < 4) return ((pf0 >> (4 + pfBit)) & 1) != 0;
        else if (pfBit < 12) return ((pf1 >> (11 - pfBit)) & 1) != 0;
        else return ((pf2 >> (pfBit - 12)) & 1) != 0;
    }

    // =========================================================================
    // PLAYERS
    // =========================================================================
    protected boolean isPlayerPixel(int player, int x) {
        int grp, pos, nusiz;
        boolean reflect;

        if (player == 0) {
            grp = vdelp0 ? grp0Old : grp0;
            pos = posP0;
            nusiz = nusiz0;
            reflect = refp0;
        } else {
            grp = vdelp1 ? grp1Old : grp1;
            pos = posP1;
            nusiz = nusiz1;
            reflect = refp1;
        }
        if (grp == 0) return false;

        int nusizMode = nusiz & 0x07;
        int playerSize = (nusizMode == 5) ? 2 : (nusizMode == 7) ? 4 : 1;
        int[] copyOffsets = getCopyOffsets(nusizMode);
        int spriteWidth = 8 * playerSize;

        for (int offset : copyOffsets) {
            int copyPos = (pos + offset) % TIA_VISIBLE_WIDTH;
            int relX = (x - copyPos + TIA_VISIBLE_WIDTH) % TIA_VISIBLE_WIDTH;
            if (relX < spriteWidth) {
                int bit = relX / playerSize;
                if (reflect) {
                    if (((grp >> bit) & 1) != 0) return true;
                } else {
                    if (((grp >> (7 - bit)) & 1) != 0) return true;
                }
            }
        }
        return false;
    }

    protected int[] getCopyOffsets(int nusizMode) {
        switch (nusizMode) {
            case 0:
                return new int[] {0};
            case 1:
                return new int[] {0, 16};
            case 2:
                return new int[] {0, 32};
            case 3:
                return new int[] {0, 16, 32};
            case 4:
                return new int[] {0, 64};
            case 5:
                return new int[] {0};
            case 6:
                return new int[] {0, 32, 64};
            case 7:
                return new int[] {0};
            default:
                return new int[] {0};
        }
    }

    // =========================================================================
    // MISSILES
    // =========================================================================
    protected boolean isMissilePixel(int missile, int x) {
        boolean enabled;
        int pos, nusiz;
        boolean resetToPlayer;

        if (missile == 0) {
            enabled = enam0;
            pos = posM0;
            nusiz = nusiz0;
            resetToPlayer = resmp0;
        } else {
            enabled = enam1;
            pos = posM1;
            nusiz = nusiz1;
            resetToPlayer = resmp1;
        }
        if (!enabled || resetToPlayer) return false;

        int width = 1 << ((nusiz >> 4) & 0x03);
        int nusizMode = nusiz & 0x07;
        int[] offsets = getCopyOffsets(nusizMode);

        for (int offset : offsets) {
            int copyPos = (pos + offset) % TIA_VISIBLE_WIDTH;
            int dx = (x - copyPos + TIA_VISIBLE_WIDTH) % TIA_VISIBLE_WIDTH;
            if (dx < width) return true;
        }
        return false;
    }

    // =========================================================================
    // BALL
    // =========================================================================
    protected boolean isBallPixel(int x) {
        boolean enabled = vdelbl ? enablOld : enabl;
        if (!enabled) return false;
        int width = 1 << ballSize;
        int dx = (x - posBL + TIA_VISIBLE_WIDTH) % TIA_VISIBLE_WIDTH;
        return dx < width;
    }

    // =========================================================================
    // COLLISION DETECTION
    // =========================================================================
    protected void updateCollisions(
            boolean p0, boolean p1, boolean m0, boolean m1, boolean pf, boolean bl) {
        if (m0 && p1) cxm0p |= 0x80;
        if (m0 && p0) cxm0p |= 0x40;
        if (m1 && p0) cxm1p |= 0x80;
        if (m1 && p1) cxm1p |= 0x40;
        if (p0 && pf) cxp0fb |= 0x80;
        if (p0 && bl) cxp0fb |= 0x40;
        if (p1 && pf) cxp1fb |= 0x80;
        if (p1 && bl) cxp1fb |= 0x40;
        if (m0 && pf) cxm0fb |= 0x80;
        if (m0 && bl) cxm0fb |= 0x40;
        if (m1 && pf) cxm1fb |= 0x80;
        if (m1 && bl) cxm1fb |= 0x40;
        if (bl && pf) cxblpf |= 0x80;
        if (p0 && p1) cxppmm |= 0x80;
        if (m0 && m1) cxppmm |= 0x40;
    }

    // =========================================================================
    // REGISTER WRITE (Public entry point)
    // =========================================================================
    public void writeRegister(int register, int value) {
        boardRegisters.transfer(-1);
        switch (register) {
            case GRP0:
            case GRP1:
            case ENABL:
            case ENAM0:
            case ENAM1:
            case PF0:
            case PF1:
            case PF2:
            case COLUP0:
            case COLUP1:
            case COLUPF:
            case COLUBK:
            case CTRLPF:
            case NUSIZ0:
            case NUSIZ1:
            case REFP0:
            case REFP1:
            case VDELP0:
            case VDELP1:
            case VDELBL:
                queueDelayedWrite(register, value, WRITE_DELAY_TIA_CLOCKS);
                break;
            default:
                flushPendingWrites();
                applyWriteImmediate(register, value);
                break;
        }
    }

    protected void queueDelayedWrite(int register, int value, int delay) {
        PendingWrite pw = new PendingWrite();
        pw.register = register;
        pw.value = value;
        pw.delay = delay;
        pendingWrites.add(pw);
    }

    // =========================================================================
    // ACTUAL REGISTER WRITE
    // =========================================================================
    protected void applyWriteImmediate(int register, int value) {
        switch (register) {
            case VSYNC:
                {
                    boolean wasVsync = vsync;
                    vsync = (value & 0x02) != 0;
                    if (wasVsync && !vsync) {
                        linesSinceVsyncEnd = 0;
                        vblankEndLine = -1;
                    }
                    break;
                }
            case VBLANK:
                {
                    boolean wasVblank = vblank;
                    vblank = (value & 0x02) != 0;
                    if (wasVblank && !vblank && vblankEndLine < 0) {
                        vblankEndLine = linesSinceVsyncEnd;
                        renderLineOffset = vblankEndLine - RENDER_TOP_MARGIN;
                        renderOffsetValid = true;
                        if (renderLineOffset < 0) renderLineOffset = 0;
                    }
                    if ((value & 0x40) != 0) inputLatchEnabled = true;
                    if ((value & 0x80) != 0) {
                        inputLatchEnabled = false;
                        inputLatchP0 = false;
                        inputLatchP1 = false;
                    }
                    break;
                }
            case NUSIZ0:
                nusiz0 = value;
                break;
            case NUSIZ1:
                nusiz1 = value;
                break;
            case COLUP0:
                colup0 = value & 0xFE;
                break;
            case COLUP1:
                colup1 = value & 0xFE;
                break;
            case COLUPF:
                colupf = value & 0xFE;
                break;
            case COLUBK:
                colubk = value & 0xFE;
                break;
            case CTRLPF:
                pfReflect = (value & 0x01) != 0;
                pfScore = (value & 0x02) != 0;
                pfPriority = (value & 0x04) != 0;
                ballSize = (value >> 4) & 0x03;
                break;
            case REFP0:
                refp0 = (value & 0x08) != 0;
                break;
            case REFP1:
                refp1 = (value & 0x08) != 0;
                break;
            case PF0:
                pf0 = value;
                break;
            case PF1:
                pf1 = value;
                break;
            case PF2:
                pf2 = value;
                break;
            case RESP0:
                posP0 = calculateResetPosition(RESET_PIPELINE_DELAY_PLAYER);
                break;
            case RESP1:
                posP1 = calculateResetPosition(RESET_PIPELINE_DELAY_PLAYER);
                break;
            case RESM0:
                posM0 = calculateResetPosition(RESET_PIPELINE_DELAY_MISSILE_BALL);
                break;
            case RESM1:
                posM1 = calculateResetPosition(RESET_PIPELINE_DELAY_MISSILE_BALL);
                break;
            case RESBL:
                posBL = calculateResetPosition(RESET_PIPELINE_DELAY_MISSILE_BALL);
                break;
            case AUDC0:
                audc0 = value & 0x0F;
                break;
            case AUDC1:
                audc1 = value & 0x0F;
                break;
            case AUDF0:
                audf0 = value & 0x1F;
                break;
            case AUDF1:
                audf1 = value & 0x1F;
                break;
            case AUDV0:
                audv0 = value & 0x0F;
                break;
            case AUDV1:
                audv1 = value & 0x0F;
                break;
            case GRP0:
                grp1Old = grp1;
                grp0 = value;
                break;
            case GRP1:
                grp0Old = grp0;
                enablOld = enabl;
                grp1 = value;
                break;
            case ENAM0:
                enam0 = (value & 0x02) != 0;
                break;
            case ENAM1:
                enam1 = (value & 0x02) != 0;
                break;
            case ENABL:
                enabl = (value & 0x02) != 0;
                break;
            case HMP0:
                hmP0 = signExtend4((value >> 4) & 0x0F);
                break;
            case HMP1:
                hmP1 = signExtend4((value >> 4) & 0x0F);
                break;
            case HMM0:
                hmM0 = signExtend4((value >> 4) & 0x0F);
                break;
            case HMM1:
                hmM1 = signExtend4((value >> 4) & 0x0F);
                break;
            case HMBL:
                hmBL = signExtend4((value >> 4) & 0x0F);
                break;
            case VDELP0:
                vdelp0 = (value & 0x01) != 0;
                break;
            case VDELP1:
                vdelp1 = (value & 0x01) != 0;
                break;
            case VDELBL:
                vdelbl = (value & 0x01) != 0;
                break;
            case RESMP0:
                resmp0 = (value & 0x02) != 0;
                if (resmp0) posM0 = (posP0 + 4) % TIA_VISIBLE_WIDTH;
                break;
            case RESMP1:
                resmp1 = (value & 0x02) != 0;
                if (resmp1) posM1 = (posP1 + 4) % TIA_VISIBLE_WIDTH;
                break;
            case HMOVE:
                applyHMOVE();
                hmoveBlank = true;
                break;
            case HMCLR:
                hmP0 = hmP1 = hmM0 = hmM1 = hmBL = 0;
                break;
            case CXCLR:
                cxm0p = cxm1p = cxp0fb = cxp1fb = 0;
                cxm0fb = cxm1fb = cxblpf = cxppmm = 0;
                break;
        }
    }

    // =========================================================================
    // HMOVE
    // =========================================================================
    protected void applyHMOVE() {
        posP0 = (posP0 - hmP0 + TIA_VISIBLE_WIDTH) % TIA_VISIBLE_WIDTH;
        posP1 = (posP1 - hmP1 + TIA_VISIBLE_WIDTH) % TIA_VISIBLE_WIDTH;
        posM0 = (posM0 - hmM0 + TIA_VISIBLE_WIDTH) % TIA_VISIBLE_WIDTH;
        posM1 = (posM1 - hmM1 + TIA_VISIBLE_WIDTH) % TIA_VISIBLE_WIDTH;
        posBL = (posBL - hmBL + TIA_VISIBLE_WIDTH) % TIA_VISIBLE_WIDTH;
    }

    // =========================================================================
    // RESET POSITION
    // =========================================================================
    protected int calculateResetPosition(int pos) {
        if (!(computer instanceof Atari2600)) return 0;
        Atari2600 atari = (Atari2600) computer;
        int tiaClock = atari.getCurrentTiaClock();
        if (tiaClock < HBLANK_CLOCKS) return 3;
        return (tiaClock - HBLANK_CLOCKS + pos) % TIA_VISIBLE_WIDTH;
    }

    // =========================================================================
    // REGISTER READ
    // =========================================================================
    public int readRegister(int register) {
        boardRegisters.transfer(1);
        switch (register) {
            case CXM0P:
                return cxm0p;
            case CXM1P:
                return cxm1p;
            case CXP0FB:
                return cxp0fb;
            case CXP1FB:
                return cxp1fb;
            case CXM0FB:
                return cxm0fb;
            case CXM1FB:
                return cxm1fb;
            case CXBLPF:
                return cxblpf;
            case CXPPMM:
                return cxppmm;
            case INPT0:
                return 0x80;
            case INPT1:
                return 0x80;
            case INPT2:
                return 0x80;
            case INPT3:
                return 0x80;
            case INPT4:
                if (keyboard != null && keyboard.isJoystickButton(0)) {
                    if (inputLatchEnabled) inputLatchP0 = true;
                    return 0x00;
                }
                return (inputLatchEnabled && inputLatchP0) ? 0x00 : 0x80;
            case INPT5:
                if (keyboard != null && keyboard.isJoystickButton(1)) {
                    if (inputLatchEnabled) inputLatchP1 = true;
                    return 0x00;
                }
                return (inputLatchEnabled && inputLatchP1) ? 0x00 : 0x80;
        }
        return 0x00;
    }

    // =========================================================================
    // UTILITY
    // =========================================================================
    protected int signExtend4(int value) {
        value &= 0x0F;
        return ((value & 0x08) != 0) ? (value - 16) : value;
    }

    public void latchInputs() {
        inputLatchEnabled = true;
    }

    public void dumpPaddles() {
        inputLatchEnabled = false;
        inputLatchP0 = false;
        inputLatchP1 = false;
    }

    // =========================================================================
    // AUDIO - Stella/MAME accurate
    // =========================================================================
    protected void audioClockTick() {
        poly4 = clockPoly4(poly4);
        poly5 = clockPoly5(poly5);
        poly9 = clockPoly9(poly9);

        boolean p4bit = (poly4 & 1) != 0;
        boolean p5bit = (poly5 & 1) != 0;

        processChannel(0, audc0, audf0, p4bit, p5bit);
        processChannel(1, audc1, audf1, p4bit, p5bit);
    }

    protected void processChannel(int ch, int audc, int audf, boolean p4bit, boolean p5bit) {
        freqCounter[ch]--;
        if (freqCounter[ch] < 0) {
            freqCounter[ch] = audf;
        } else {
            return;
        }

        boolean div3Pulse = false;
        if ((audc & 0x0C) == 0x0C) {
            div3Counter[ch]++;
            if (div3Counter[ch] >= 3) {
                div3Counter[ch] = 0;
                div3Pulse = true;
            }
        }

        switch (audc) {
            case 0x00:
            case 0x0B:
                audioOutput[ch] = true;
                break;
            case 0x01:
                audioOutput[ch] = p4bit;
                break;
            case 0x02:
                if (p5bit) p4BitValid[ch] = p4bit;
                audioOutput[ch] = p4BitValid[ch];
                break;
            case 0x03:
                if (p5bit) p4BitValid[ch] = p4bit;
                audioOutput[ch] = p4BitValid[ch];
                break;
            case 0x04:
            case 0x05:
                audioOutput[ch] = !audioOutput[ch];
                break;
            case 0x06:
                if (p5bit) audioOutput[ch] = !audioOutput[ch];
                break;
            case 0x07:
                if (p5bit) audioOutput[ch] = !audioOutput[ch];
                break;
            case 0x08:
                audioOutput[ch] = (poly9 & 1) != 0;
                break;
            case 0x09:
                audioOutput[ch] = p5bit;
                break;
            case 0x0A:
                audioOutput[ch] = p5bit;
                break;
            case 0x0C:
            case 0x0D:
                if (div3Pulse) audioOutput[ch] = !audioOutput[ch];
                break;
            case 0x0E:
                if (div3Pulse && p5bit) audioOutput[ch] = !audioOutput[ch];
                break;
            case 0x0F:
                if (p5bit && div3Pulse) audioOutput[ch] = !audioOutput[ch];
                break;
        }
    }

    protected int clockPoly4(int reg) {
        int newBit = ((reg >> 0) ^ (reg >> 3)) & 1;
        return ((reg >> 1) | (newBit << 3)) & 0x0F;
    }

    protected int clockPoly5(int reg) {
        int newBit = ((reg >> 0) ^ (reg >> 3)) & 1;
        return ((reg >> 1) | (newBit << 4)) & 0x1F;
    }

    protected int clockPoly9(int reg) {
        int newBit = ((reg >> 0) ^ (reg >> 4)) & 1;
        return ((reg >> 1) | (newBit << 8)) & 0x1FF;
    }

    protected void accumulateAudio() {
        int level = 0;
        if (audioOutput[0]) level += audv0;
        if (audioOutput[1]) level += audv1;
        audioAccumulator += level;
        audioAccumulatorCount++;
    }

    public int getAudioSample() {
        double rawLevel;
        if (audioAccumulatorCount > 0) {
            rawLevel = (double) audioAccumulator / (double) audioAccumulatorCount;
            audioAccumulator = 0;
            audioAccumulatorCount = 0;
        } else {
            int level = 0;
            if (audioOutput[0]) level += audv0;
            if (audioOutput[1]) level += audv1;
            rawLevel = level;
        }

        double centered = (rawLevel - 15.0) / 15.0;
        audioLowPassState += (centered - audioLowPassState) * LP_ALPHA;

        double hpInput = audioLowPassState;
        audioHighPassState = (hpInput - audioHighPassPrev) + (audioHighPassState * HP_ALPHA);
        audioHighPassPrev = hpInput;

        int out = 128 + (int) Math.round(audioHighPassState * OUTPUT_GAIN);
        if (out < 0) out = 0;
        else if (out > 255) out = 255;
        return out;
    }

    // =========================================================================
    // PALETTE
    // =========================================================================
    public void setPalette(int index) {
        paletteIndex = index;
        switch (index) {
            case 0:
                palette = NTSCPalette.getPalette();
                break;
            case 1:
                palette = PALPalette.getPalette();
                break;
            case 2:
                palette = NTSCPalette.getBWPalette();
                break;
        }
    }

    // =========================================================================
    // DEBUG
    // =========================================================================
    public void debugStatus() {
        System.out.println("=== TIA Status ===");
        System.out.println(
                "Display: "
                        + VISIBLE_WIDTH
                        + "x"
                        + VISIBLE_HEIGHT
                        + " (TIA "
                        + TIA_VISIBLE_WIDTH
                        + " x"
                        + PIXEL_SCALE
                        + ")");
        System.out.println(
                "Colors: P0=$"
                        + String.format("%02X", colup0)
                        + " P1=$"
                        + String.format("%02X", colup1)
                        + " PF=$"
                        + String.format("%02X", colupf)
                        + " BK=$"
                        + String.format("%02X", colubk));
        System.out.println(
                "PF: "
                        + String.format("%02X-%02X-%02X", pf0, pf1, pf2)
                        + " ref="
                        + pfReflect
                        + " pri="
                        + pfPriority
                        + " score="
                        + pfScore);
        System.out.println(
                "P0 pos="
                        + posP0
                        + " grp=$"
                        + String.format("%02X", grp0)
                        + " ref="
                        + refp0
                        + " nusiz="
                        + nusiz0);
        System.out.println(
                "P1 pos="
                        + posP1
                        + " grp=$"
                        + String.format("%02X", grp1)
                        + " ref="
                        + refp1
                        + " nusiz="
                        + nusiz1);
        System.out.println(
                "M0 pos=" + posM0 + " ena=" + enam0 + " M1 pos=" + posM1 + " ena=" + enam1);
        System.out.println("BL pos=" + posBL + " ena=" + enabl + " size=" + (1 << ballSize));
        System.out.println(
                "HM: P0=" + hmP0 + " P1=" + hmP1 + " M0=" + hmM0 + " M1=" + hmM1 + " BL=" + hmBL);
        System.out.println(
                "VSYNC="
                        + vsync
                        + " VBLANK="
                        + vblank
                        + " linesSinceVsyncEnd="
                        + linesSinceVsyncEnd
                        + " vblankEndLine="
                        + vblankEndLine
                        + " renderLineOffset="
                        + renderLineOffset);
        System.out.println("Pending writes: " + pendingWrites.size());
        System.out.println(
                "Audio: poly4=$"
                        + Integer.toHexString(poly4)
                        + " poly5=$"
                        + Integer.toHexString(poly5)
                        + " poly9=$"
                        + Integer.toHexString(poly9));
        System.out.println(
                "  Ch0: AUDC="
                        + audc0
                        + " AUDF="
                        + audf0
                        + " AUDV="
                        + audv0
                        + " out="
                        + audioOutput[0]
                        + " freq="
                        + freqCounter[0]
                        + " div3="
                        + div3Counter[0]);
        System.out.println(
                "  Ch1: AUDC="
                        + audc1
                        + " AUDF="
                        + audf1
                        + " AUDV="
                        + audv1
                        + " out="
                        + audioOutput[1]
                        + " freq="
                        + freqCounter[1]
                        + " div3="
                        + div3Counter[1]);
    }
}
