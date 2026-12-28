/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulates Plus/GX4000 ASIC sprites, palettes, DMA sound and raster interrupts.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import java.awt.*;
import jemu.core.cpu.*;
import jemu.core.device.crtc.*;
import jemu.core.renderer.*;

/** CPC Plus ASIC - Fixed DMA Sound Implementation */
public class CPCPlusASIC extends MonitorRenderer
        implements CRTCListener, jemu.core.device.VideoBusActivity.Source {
    private int boardVideoRead(int address) {
        boardVideo.transfer(1);
        return mem[address];
    }

    private final transient jemu.core.device.VideoBusActivity boardVideo =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return boardVideo;
    }

    protected static final int HOFFSET = 0x0b0000 - 0x800;
    protected static final int HOFFSEND = HOFFSET + 0x300000;

    protected static Dimension HALF_DISPLAY_SIZE = new Dimension(384, 272);
    protected static Dimension FULL_DISPLAY_SIZE = new Dimension(768, 272);

    protected static final int SPRITE_DATA_START = 0x0000;
    protected static final int SPRITE_DATA_END = 0x1000;
    protected static final int SPRITE_ATTR_START = 0x2000;
    protected static final int SPRITE_ATTR_END = 0x2080;
    protected static final int PALETTE_START = 0x2400;
    protected static final int PALETTE_END = 0x2440;
    protected static final int SPRITE_PALETTE_START = 0x2422;
    protected static final int MISC_START = 0x2800;
    protected static final int MISC_END = 0x2810;
    protected static final int DMA_START = 0x2C00;
    protected static final int DMA_END = 0x2C10;

    // Character-clock phases of the Plus DMA arbiter (Caprice/JAMSI model).
    protected static final int DMA_IDLE = 0;
    protected static final int DMA_DEAD = 1;
    protected static final int DMA_FETCH_0 = 2;
    protected static final int DMA_FETCH_1 = 3;
    protected static final int DMA_FETCH_2 = 4;
    protected static final int DMA_EXECUTE_0 = 5;
    protected static final int DMA_LOAD_0 = 6;
    protected static final int DMA_EXECUTE_1 = 7;
    protected static final int DMA_LOAD_1 = 8;
    protected static final int DMA_EXECUTE_2 = 9;
    protected static final int DMA_LOAD_2 = 10;
    protected static final int DMA_INTERRUPT = 12;

    protected static final int SEQUENCE_SYNCHRONISE_FIRST_BYTE = 0;
    protected static final int SEQUENCE_SYNCHRONISE_SECOND_BYTE = 1;
    protected static final int SEQUENCE_SYNCHRONISE_THIRD_BYTE = 2;
    protected static final int SEQUENCE_RECOGNISE = 3;
    protected static final int SEQUENCE_GET_LOCK_STATUS = 4;

    protected static final int[] ASIC_ENABLE_SEQUENCE = {
        0x00, 0x00, 0xFF, 0x77, 0xB3, 0x51, 0xA8, 0xD4,
        0x62, 0x39, 0x9C, 0x46, 0x2B, 0x15, 0x8A, 0xCD
    };

    protected static final int[] inkTranslate = {
        0x666, 0x666, 0xF06, 0xFF6, 0x006, 0x0F6, 0x606, 0x6F6,
        0x0F6, 0xFF6, 0xFF0, 0xFFF, 0x0F0, 0x0FF, 0x6F0, 0x6FF,
        0x006, 0xF06, 0xF00, 0xF0F, 0x000, 0x00F, 0x600, 0x60F,
        0x066, 0xF66, 0xF60, 0xF6F, 0x060, 0x06F, 0x660, 0x66F
    };

    /** Gate-Array RGB levels measured by JavaGX4000/JAMSI. */
    protected static final int[] GATE_RGB = {
        0x636363, 0x636363, 0x00ff63, 0xffff63, 0x000063, 0xff0063, 0x006363, 0xff6363,
        0xff0063, 0xffff63, 0xffff00, 0xfefefe, 0xff0000, 0xff00ff, 0xff6300, 0xff63ff,
        0x000063, 0x00ff63, 0x00ff00, 0x00ffff, 0x000000, 0x0000ff, 0x006300, 0x0063ff,
        0x630063, 0x63ff63, 0x63ff00, 0x63ffff, 0x630000, 0x6300ff, 0x636300, 0x6363ff
    };

    /** Exact JavaCPC/JAMSI green-monitor table in Gate-Array ink order. */
    protected static final int[] GATE_GREEN = {
        0x409738, 0x3f9637, 0x57b94e, 0x69d25e, 0x165c11, 0x297723, 0x36892f, 0x4ba742,
        0x297723, 0x6cd761, 0x68d15d, 0x6ad45f, 0x277421, 0x2d7c27, 0x48a440, 0x4eac45,
        0x165c12, 0x58ba4e, 0x54b44b, 0x5bbe51, 0x14580f, 0x1a6115, 0x33852c, 0x3a8f33,
        0x1e6819, 0x60c656, 0x5dc153, 0x64cb59, 0x1c6417, 0x226d1d, 0x3c9335, 0x439c3b
    };

    public static final int MONITOR_COLOUR = 0;
    public static final int MONITOR_GREEN = 1;
    public static final int MONITOR_MONO = 2;

    protected static final int[] MAGNIFY = {0, 1, 2, 4};
    protected static final int TRANSPARENT = -1234567890;

    protected static final int[] maTranslate = new int[0x10000];
    protected static final byte[][] fullMaps = new byte[4][];
    protected static final byte[][] halfMaps = new byte[4][];

    static {
        for (int mode = 0; mode < 4; mode++) {
            byte[] full = new byte[65536 * 16];
            byte[] half = new byte[65536 * 8];
            fullMaps[mode] = full;
            halfMaps[mode] = half;
            for (int i = 0; i < 65536 * 8; ) {
                int b1 = (i >> 3) & 0xff;
                int b2 = (i >> 11) & 0xff;
                decodeHalf(half, i, mode, b1);
                decodeFull(full, i * 2, mode, b1);
                i += 4;
                decodeHalf(half, i, mode, b2);
                decodeFull(full, i * 2, mode, b2);
                i += 4;
            }
        }
        for (int i = 0; i < maTranslate.length; i++) {
            int j = i << 1;
            maTranslate[i] = (j & 0x7fe) | ((j & 0x6000) << 1);
        }
    }

    protected static void decodeHalf(byte[] map, int offs, int mode, int b) {
        switch (mode) {
            case 0:
                map[offs] =
                        map[offs + 1] =
                                (byte)
                                        (((b & 0x80) >> 7)
                                                | ((b & 0x08) >> 2)
                                                | ((b & 0x20) >> 3)
                                                | ((b & 0x02) << 2));
                map[offs + 2] =
                        map[offs + 3] =
                                (byte)
                                        (((b & 0x40) >> 6)
                                                | ((b & 0x04) >> 1)
                                                | ((b & 0x10) >> 2)
                                                | ((b & 0x01) << 3));
                break;
            case 1:
                map[offs++] = (byte) (((b & 0x80) >> 7) | ((b & 0x08) >> 2));
                map[offs++] = (byte) (((b & 0x40) >> 6) | ((b & 0x04) >> 1));
                map[offs++] = (byte) (((b & 0x20) >> 5) | (b & 0x02));
                map[offs] = (byte) (((b & 0x10) >> 4) | ((b & 0x01) << 1));
                break;
            case 2:
                map[offs++] = (byte) ((b & 0x80) >> 7);
                map[offs++] = (byte) ((b & 0x20) >> 5);
                map[offs++] = (byte) ((b & 0x08) >> 3);
                map[offs] = (byte) ((b & 0x02) >> 1);
                break;
            case 3:
                break;
        }
    }

    protected static void decodeFull(byte[] map, int offs, int mode, int b) {
        switch (mode) {
            case 0:
                map[offs] =
                        map[offs + 1] =
                                map[offs + 2] =
                                        map[offs + 3] =
                                                (byte)
                                                        (((b & 0x80) >> 7)
                                                                | ((b & 0x08) >> 2)
                                                                | ((b & 0x20) >> 3)
                                                                | ((b & 0x02) << 2));
                map[offs + 4] =
                        map[offs + 5] =
                                map[offs + 6] =
                                        map[offs + 7] =
                                                (byte)
                                                        (((b & 0x40) >> 6)
                                                                | ((b & 0x04) >> 1)
                                                                | ((b & 0x10) >> 2)
                                                                | ((b & 0x01) << 3));
                break;
            case 1:
                map[offs] = map[offs + 1] = (byte) (((b & 0x80) >> 7) | ((b & 0x08) >> 2));
                map[offs + 2] = map[offs + 3] = (byte) (((b & 0x40) >> 6) | ((b & 0x04) >> 1));
                map[offs + 4] = map[offs + 5] = (byte) (((b & 0x20) >> 5) | (b & 0x02));
                map[offs + 6] = map[offs + 7] = (byte) (((b & 0x10) >> 4) | ((b & 0x01) << 1));
                break;
            case 2:
                map[offs++] = (byte) ((b & 0x80) >> 7);
                map[offs++] = (byte) ((b & 0x40) >> 6);
                map[offs++] = (byte) ((b & 0x20) >> 5);
                map[offs++] = (byte) ((b & 0x10) >> 4);
                map[offs++] = (byte) ((b & 0x08) >> 3);
                map[offs++] = (byte) ((b & 0x04) >> 2);
                map[offs++] = (byte) ((b & 0x02) >> 1);
                map[offs] = (byte) (b & 0x01);
                break;
            case 3:
                break;
        }
    }

    /** Main Plus pens use the ASIC analogue LUM curve, not nibble * 17. */
    protected static int plusColor(int color) {
        int red = expandPlusNibble(color >>> 4);
        int green = expandPlusNibble(color >>> 8);
        int blue = expandPlusNibble(color);
        return 0xff000000 | red << 16 | green << 8 | blue;
    }

    protected static int expandPlusNibble(int nibble) {
        int value = (nibble & 0x0f) << 4;
        return value + (value >>> 5);
    }

    protected int applyMonitor(int argb) {
        if (monitorMode == MONITOR_COLOUR) return argb;
        int red = argb >>> 16 & 0xff;
        int green = argb >>> 8 & 0xff;
        int blue = argb & 0xff;
        int luma =
                Math.max(
                        0,
                        Math.min(255, Math.round(red * 0.299f + green * 0.587f + blue * 0.114f)));
        if (monitorMode == MONITOR_MONO) {
            return 0xff000000 | luma << 16 | luma << 8 | luma;
        }
        float level = luma / 255.0f;
        red = Math.round(0x00 + (0x6c - 0x00) * level);
        green = Math.round(0x10 + (0xd7 - 0x10) * level);
        blue = Math.round(0x00 + (0x61 - 0x00) * level);
        return 0xff000000 | red << 16 | green << 8 | blue;
    }

    protected int visibleGateColor(int index) {
        int pen = index & 0x1f;
        if (monitorMode == MONITOR_GREEN) {
            return 0xff000000 | GATE_GREEN[pen];
        }
        return applyMonitor(0xff000000 | GATE_RGB[pen]);
    }

    protected void refreshVisiblePalette() {
        for (int pen = 0; pen <= 16; pen++) {
            inks[pen] =
                    asicUnlocked
                            ? applyMonitor(palTranslate[plusPalette[pen] & 0xfff])
                            : visibleGateColor(gatePalette[pen]);
        }
        inks[32] = 0xff000000;
    }

    public void setMonitorMode(int mode) {
        if (mode < MONITOR_COLOUR || mode > MONITOR_MONO) {
            throw new IllegalArgumentException("Monitor mode must be colour, green or mono");
        }
        monitorMode = mode;
        refreshVisiblePalette();
    }

    public int getMonitorMode() {
        return monitorMode;
    }

    // References
    protected CPCPlus cpc;
    protected Z80 z80;
    protected CRTC6845Plus crtc;
    protected CPCPlusMemory memory;

    // Gate Array state
    protected int r52;
    protected int vSyncInt = 0;
    protected int interruptRequest = 0;
    protected int hSyncCount;
    protected int vSyncCount = 0;
    protected int screenMode = -1;
    protected int newMode = 0;
    protected boolean inHSync = false;
    protected boolean outHSync = false;

    // Inks
    protected int[] inks = new int[33];
    protected int selInk = 0;
    protected int[] plusPalette = new int[33];
    protected int[] gatePalette = new int[17];
    protected int monitorMode = MONITOR_COLOUR;

    // ASIC RAM
    protected byte[] asicRAM = new byte[0x4000];

    // Sprite state
    protected int[] spriteX = new int[16];
    protected int[] spriteY = new int[16];
    protected int[] spriteMag = new int[16];
    protected int[] spriteXMag = new int[16];
    protected int[] spriteYMag = new int[16];

    // Sprite rendering
    protected int[] spriteXPos = new int[16];
    protected int[] spriteYPos = new int[16];
    protected boolean[] spriteDelay = new boolean[16];

    // Scroll
    protected int softScrollX = 0;
    protected int softScrollY = 0;
    protected int softScrollRegister = 0;
    /** Zero-based CRTC character within the current active display line. */
    protected int activeDisplayCharacter = 0;

    // ========================================================================
    // DMA State - Matching reference implementation structure exactly
    // ========================================================================
    // DMA Register values (what the CPU writes to 0x6C00-0x6C0B)
    protected int[] dmaAddrLow = new int[3]; // Low byte of DMA address
    protected int[] dmaAddrHigh = new int[3]; // High byte of DMA address
    protected int[] dmaPrescale = new int[3]; // Prescaler value

    // DMA Runtime state (internal counters)
    protected int[] dmaCurrentAddr = new int[3]; // Current execution address
    protected int[] dmaPrescaleCount = new int[3];
    protected int[] dmaPauseCount = new int[3];
    protected boolean[] dmaPauseActive = new boolean[3];
    protected int[] dmaRepeatCount = new int[3];
    protected int[] dmaLoopStart = new int[3];
    protected int[] dmaInstruction = new int[3];
    protected boolean[] dmaInstructionFetched = new boolean[3];
    protected boolean[] dmaIrqRequest = new boolean[3];
    protected int dmaCycle = DMA_IDLE;
    protected int dmaCycleDelay = 0;

    // PRI (Programmable Raster Interrupt)
    protected int priLine = 0;
    protected boolean shadowRasterInterrupt = false;
    protected int priDelay = 0;
    protected int priPendingLine = -1;

    // Split
    protected int splitLine = 0;
    protected int splitSSA = 0;
    protected boolean splitActive = false;

    // Interrupt
    protected int interruptVector = 0;
    protected int interruptAck = 1;
    protected int dcsr2 = 0;
    /** Value retained by the ASIC's otherwise undriven register bus. */
    protected int lastReadValue = 0;
    /** IRQ sources currently asserted on the Z80 line, separate from DCSR. */
    protected int activeInterrupts = 0;

    // Unlock
    protected boolean asicUnlocked = false;
    protected int recogniseSequenceState = SEQUENCE_SYNCHRONISE_FIRST_BYTE;
    protected int currentSequencePos = 0;
    protected int lockValue = 0xCD;

    // Rendering
    protected byte[] fullMap;
    protected byte[] halfMap;
    protected int offset = 0;
    protected int scanStart = 0;
    protected boolean scanStarted;
    protected Renderer borderRenderer;
    protected Renderer syncRenderer;
    protected Renderer defRenderer;
    protected Renderer startRenderer;
    protected Renderer endRenderer;
    protected Renderer renderer;
    protected int endPix;
    protected boolean render = true;
    protected boolean rendering = true;
    protected byte[] mem;
    protected int[] palTranslate = new int[4096];
    protected boolean halfSize = false;
    protected int currentRasterLine = 0;
    protected boolean debug = false;

    // Display bounds
    protected int xmin, ymin, xmax, ymax;
    protected boolean[] isBorder;

    public CPCPlusASIC(CPCPlus cpc, Z80 z80, CRTC6845Plus crtc, CPCPlusMemory memory) {
        super("CPC Plus ASIC");
        setCycleFrequency(1000000);

        this.cpc = cpc;
        this.z80 = z80;
        this.crtc = crtc;
        this.memory = memory;

        if (memory != null) {
            this.mem = memory.getMemory();
        }

        for (int i = 0; i < 4096; i++) palTranslate[i] = plusColor(i);

        initState();
        setHalfSize(true);
    }

    protected void initState() {
        r52 = 0;
        vSyncInt = 0;
        screenMode = 0;
        newMode = 0;
        fullMap = fullMaps[0];
        halfMap = halfMaps[0];

        for (int i = 0; i < 33; i++) {
            inks[i] = 0xff000000;
            plusPalette[i] = 0x000;
        }
        java.util.Arrays.fill(gatePalette, 0);

        for (int i = 0; i < asicRAM.length; i++) {
            asicRAM[i] = 0;
        }

        for (int i = 0; i < 16; i++) {
            spriteX[i] = 0;
            spriteY[i] = 512;
            spriteMag[i] = 0;
            spriteXMag[i] = 0;
            spriteYMag[i] = 0;
            spriteDelay[i] = false;
        }

        softScrollX = 0;
        softScrollY = 0;
        softScrollRegister = 0;
        activeDisplayCharacter = 0;

        // Reset DMA state
        for (int i = 0; i < 3; i++) {
            dmaAddrLow[i] = 0;
            dmaAddrHigh[i] = 0;
            dmaPrescale[i] = 0;
            dmaCurrentAddr[i] = 0;
            dmaPrescaleCount[i] = 0;
            dmaPauseCount[i] = 0;
            dmaPauseActive[i] = false;
            dmaRepeatCount[i] = 0;
            dmaLoopStart[i] = 0;
            dmaInstruction[i] = 0;
            dmaInstructionFetched[i] = false;
            dmaIrqRequest[i] = false;
        }
        dmaCycle = DMA_IDLE;
        dmaCycleDelay = 0;

        interruptRequest = 0;
        activeInterrupts = 0;
        interruptAck = 1;
        dcsr2 = 0;
        lastReadValue = 0;

        priLine = 0;
        shadowRasterInterrupt = false;
        priDelay = 0;
        priPendingLine = -1;

        splitLine = 0;
        splitSSA = 0;
        splitActive = false;

        interruptVector = 0;
        asicRAM[MISC_START + 5] = 1;

        asicUnlocked = false;
        recogniseSequenceState = SEQUENCE_SYNCHRONISE_FIRST_BYTE;
        currentSequencePos = 0;
        lockValue = 0xCD;

        // Analogue inputs power up high. Reads have their own masks below.
        java.util.Arrays.fill(asicRAM, 0x2808, 0x2810, (byte) 0xff);
        asicRAM[MISC_START + 5] = 1;
        refreshVisiblePalette();

        xmin = 0;
        ymin = 0;
        xmax = 768;
        ymax = 270;
    }

    @Override
    public void reset() {
        initState();
        if (memory != null) {
            memory.setASICUnlocked(false);
            // The 40489 reset Gate-Array command is #80: cartridge page 0 at
            // #0000 and page 1 at #C000, with both overlays enabled.
            memory.setLowerEnabled(true);
            memory.setUpperROM(0);
            memory.setUpperEnabled(true);
            this.mem = memory.getMemory();
        }
        if (z80 != null) {
            z80.clearInterrupt(1);
        }
    }

    public void setHalfSize(boolean value) {
        if (halfSize != value || defRenderer == null) {
            halfSize = value;
            int screenWidth = halfSize ? 384 : 768;
            isBorder = new boolean[screenWidth * 272];

            defRenderer = halfSize ? new HalfRenderer() : new FullRenderer();
            startRenderer = halfSize ? new HalfStartRenderer() : new FullStartRenderer();
            endRenderer = halfSize ? new HalfEndRenderer() : new FullEndRenderer();
            borderRenderer = new BorderRenderer(16, halfSize ? 8 : 16);
            syncRenderer = new BorderRenderer(32, halfSize ? 8 : 16);
            renderer = borderRenderer;
        }
    }

    public void setMemory(CPCPlusMemory memory) {
        this.memory = memory;
        if (memory != null) {
            this.mem = memory.getMemory();
        }
    }

    public int readASICRAM(int offset) {
        return asicRAM[offset & 0x3FFF] & 0xFF;
    }

    public void writeASICRAM(int offset, int value) {
        asicRAM[offset & 0x3FFF] = (byte) (value & 0xFF);
    }

    protected boolean isScroll() {
        return softScrollRegister != 0;
    }

    // ========================================================================
    // ASIC Unlock
    // ========================================================================
    public void asicEnableDisable(int value) {
        value &= 0xFF;

        if (currentSequencePos == 0) {
            if (value != 0) {
                currentSequencePos = 1;
            }
            return;
        }

        if (currentSequencePos < ASIC_ENABLE_SEQUENCE.length) {
            if (value == ASIC_ENABLE_SEQUENCE[currentSequencePos]) {
                currentSequencePos++;
            } else {
                currentSequencePos++;
                if (currentSequencePos == ASIC_ENABLE_SEQUENCE.length) {
                    setASICUnlocked(false);
                }
                currentSequencePos = value == 0 ? 2 : 1;
            }
            return;
        }

        setASICUnlocked(true);
        currentSequencePos = value == 0 ? 0 : 1;
    }

    protected void setASICUnlocked(boolean unlocked) {
        if (asicUnlocked != unlocked) {
            asicUnlocked = unlocked;
            if (memory != null) {
                memory.setASICUnlocked(asicUnlocked);
            }
            refreshVisiblePalette();
            System.out.println("*** ASIC " + (asicUnlocked ? "UNLOCKED" : "LOCKED") + " ***");
        }
    }

    protected void checkLockStatus(int value) {
        boolean shouldBeUnlocked = (lockValue == 0xCD);

        if (asicUnlocked != shouldBeUnlocked) {
            asicUnlocked = shouldBeUnlocked;
            if (memory != null) {
                memory.setASICUnlocked(asicUnlocked);
            }
            refreshVisiblePalette();
            System.out.println("*** ASIC " + (asicUnlocked ? "UNLOCKED" : "LOCKED") + " ***");
        }

        lockValue = 0xCD;
        currentSequencePos = 0;

        if (value != 0) {
            recogniseSequenceState = SEQUENCE_SYNCHRONISE_SECOND_BYTE;
        } else {
            recogniseSequenceState = SEQUENCE_SYNCHRONISE_FIRST_BYTE;
        }
    }

    public boolean isASICUnlocked() {
        return asicUnlocked;
    }

    // ========================================================================
    // Gate Array
    // ========================================================================
    @Override
    public void writePort(int port, int value) {
        value &= 0xff;
        if ((port & 0xC000) != 0x4000) {
            return;
        }

        if ((value & 0xE0) == 0xA0) {
            if (asicUnlocked && memory != null) {
                memory.mapSecondaryROM(value);
            }
            return;
        }

        if ((value & 0x80) == 0) {
            if ((value & 0x40) == 0) {
                selInk = (value & 0x1f) < 0x10 ? (value & 0x0f) : 0x10;
            } else {
                setInk(selInk, value);
            }
        } else if ((value & 0x40) == 0) {
            setModeAndROMEnable(memory, value);
        } else {
            if (memory != null) {
                memory.setRAMBank(value, port);
            }
        }
    }

    public void setSelectedInk(int value) {
        selInk = (value & 0x1f) < 0x10 ? (value & 0x0f) : 0x10;
    }

    public void setInk(int index, int value) {
        int gateInk = value & 0x1f;
        int color = inkTranslate[gateInk];
        if (index <= 16) {
            gatePalette[index] = gateInk;
            plusPalette[index] = color;
            int palOffset = PALETTE_START + (index << 1);
            int green = (color >> 8) & 0x0f;
            int blue = color & 0x0f;
            int red = (color >> 4) & 0x0f;
            asicRAM[palOffset] = (byte) ((red << 4) | blue);
            asicRAM[palOffset + 1] = (byte) green;
        }
        inks[index] = asicUnlocked ? applyMonitor(palTranslate[color]) : visibleGateColor(gateInk);
    }

    public void setModeAndROMEnable(CPCPlusMemory memory, int value) {
        if (memory != null) {
            memory.setLowerEnabled((value & 0x04) == 0);
            memory.setUpperEnabled((value & 0x08) == 0);
        }

        if ((value & 0x10) != 0) {
            r52 = 0;
            clearGateArrayInterrupt();
        }

        newMode = value & 0x03;
    }

    protected void setScreenMode(int mode) {
        screenMode = mode;
        fullMap = fullMaps[mode];
        halfMap = halfMaps[mode];
    }

    protected void clearGateArrayInterrupt() {
        interruptRequest &= 0x7F;
        activeInterrupts &= 0x7F;
        updateInterruptState();
    }

    protected void updateInterruptState() {
        if ((activeInterrupts & 0xF0) != 0) {
            z80.setInterrupt(1);
            z80.setInterruptVector(calculateInterruptVector());
        } else {
            z80.clearInterrupt(1);
        }
    }

    @Override
    public void setInterrupt(int mask) {
        // Only an acknowledged raster/GA source applies the classic CPC
        // bit-5 mask to the 52-HSYNC divider. A DMA-only acknowledge leaves
        // that independent divider untouched.
        if ((activeInterrupts & 0x80) != 0) {
            r52 &= 0x1f;
        }
        acknowledgeInterrupt();
    }

    // ========================================================================
    // ASIC Register Access
    // ========================================================================
    public int readASICRegister(int address) {
        int offset = address & 0x3FFF;

        int value;
        if (offset < SPRITE_DATA_END) {
            value = asicRAM[offset] & 0x0f;
        } else if (offset >= SPRITE_ATTR_START && offset < SPRITE_ATTR_END) {
            value = readSpriteAttribute(offset - SPRITE_ATTR_START);
        } else if (offset >= PALETTE_START && offset < PALETTE_END) {
            value = readPalette(offset - PALETTE_START);
        } else if (offset >= 0x2808 && offset < MISC_END) {
            value = (offset == 0x280d || offset == 0x280f) ? 0 : 0x3f;
        } else if (offset >= DMA_START && offset < DMA_END) {
            value = readDMARegister(offset - DMA_START);
        } else {
            // Unimplemented and write-only registers leave the ASIC data bus
            // undriven; JAMSI/Caprice retain the value of the preceding read.
            value = lastReadValue;
        }
        lastReadValue = value & 0xff;
        return lastReadValue;
    }

    public void writeASICRegister(int address, int value) {
        int offset = address & 0x3FFF;
        value &= 0xff;

        if (offset < SPRITE_DATA_END) {
            asicRAM[offset] = (byte) (value & 0x0f);
            return;
        }

        if (offset >= SPRITE_ATTR_START && offset < SPRITE_ATTR_END) {
            writeSpriteAttribute(offset - SPRITE_ATTR_START, value);
            return;
        }

        if (offset >= PALETTE_START && offset < PALETTE_END) {
            writePalette(offset - PALETTE_START, value);
            return;
        }

        if (offset >= MISC_START && offset < MISC_END) {
            writeMiscRegister(offset - MISC_START, value);
            return;
        }

        if (offset >= DMA_START && offset < DMA_END) {
            writeDMARegister(offset - DMA_START, value);
            return;
        }
    }

    // ========================================================================
    // Sprite Attributes
    // ========================================================================
    protected int readSpriteAttribute(int offset) {
        int sprite = offset >> 3;
        if (sprite >= 16) {
            return 0xff;
        }

        // Registers 4..7 are write aliases of 0..3. Magnification is an
        // internal latch and is not readable through the mapped RAM.
        switch (offset & 0x03) {
            case 0:
                return spriteX[sprite] & 0xff;
            case 1:
                return ((spriteX[sprite] >> 8) & 0x03) == 3 ? 0xff : (spriteX[sprite] >> 8) & 0x03;
            case 2:
                return spriteY[sprite] & 0xff;
            case 3:
                return (spriteY[sprite] & 0x100) != 0 ? 0xff : 0x00;
            default:
                throw new AssertionError();
        }
    }

    protected void writeSpriteAttribute(int offset, int value) {
        int sprite = offset >> 3;
        if (sprite >= 16) {
            return;
        }

        int register = offset & 0x07;
        if (register >= 4) {
            // Writes to the upper four bytes select magnification. They read
            // back as coordinate aliases, but do not alter those coordinates.
            spriteMag[sprite] = value & 0x0f;
            updateSpriteMagnification(sprite);
        } else {
            switch (register) {
                case 0:
                    spriteX[sprite] = (spriteX[sprite] & 0x300) | (value & 0xff);
                    break;
                case 1:
                    spriteX[sprite] = (spriteX[sprite] & 0x0ff) | ((value & 0x03) << 8);
                    break;
                case 2:
                    spriteY[sprite] = (spriteY[sprite] & 0x100) | (value & 0xff);
                    break;
                case 3:
                    spriteY[sprite] = (spriteY[sprite] & 0x0ff) | ((value & 0x01) << 8);
                    break;
            }
        }

        int base = SPRITE_ATTR_START + (sprite << 3);
        asicRAM[base] = asicRAM[base + 4] = (byte) (spriteX[sprite] & 0xff);
        int xHigh = ((spriteX[sprite] >>> 8) & 3) == 3 ? 0xff : (spriteX[sprite] >>> 8) & 3;
        asicRAM[base + 1] = asicRAM[base + 5] = (byte) xHigh;
        asicRAM[base + 2] = asicRAM[base + 6] = (byte) (spriteY[sprite] & 0xff);
        int yHigh = (spriteY[sprite] & 0x100) != 0 ? 0xff : 0;
        asicRAM[base + 3] = asicRAM[base + 7] = (byte) yHigh;
    }

    protected void updateSpriteMagnification(int sprite) {
        spriteXMag[sprite] = MAGNIFY[(spriteMag[sprite] >> 2) & 0x03];
        spriteYMag[sprite] = MAGNIFY[spriteMag[sprite] & 0x03];
    }

    // ========================================================================
    // Palette
    // ========================================================================
    protected int readPalette(int offset) {
        int pen = offset >> 1;
        if (pen >= 32) {
            return 0xff;
        }

        int color = plusPalette[pen];
        if ((offset & 1) == 0) {
            int red = (color >> 4) & 0x0f;
            int blue = color & 0x0f;
            return (red << 4) | blue;
        } else {
            return (color >> 8) & 0x0f;
        }
    }

    protected void writePalette(int offset, int value) {
        int pen = offset >> 1;
        if (pen >= 32) {
            return;
        }

        asicRAM[PALETTE_START + offset] = (byte) (((offset & 1) == 0) ? value : value & 0x0f);

        int color = plusPalette[pen];

        if ((offset & 1) == 0) {
            int red = (value >> 4) & 0x0f;
            int blue = value & 0x0f;
            color = (color & 0xF00) | (red << 4) | blue;
        } else {
            int green = value & 0x0f;
            color = (color & 0x0FF) | (green << 8);
        }

        plusPalette[pen] = color;
        inks[pen] = applyMonitor(palTranslate[color]);
    }

    // ========================================================================
    // Misc Registers
    // ========================================================================
    protected int readMiscRegister(int reg) {
        switch (reg) {
            case 0x00:
                return priLine & 0xff;
            case 0x01:
                return splitLine & 0xff;
            case 0x02:
                return (splitSSA >> 8) & 0x3f;
            case 0x03:
                return splitSSA & 0xff;
            case 0x04:
                return softScrollRegister & 0xff;
            case 0x05:
                return (interruptVector & 0xf8) | (interruptAck & 0x01);
            default:
                return 0xff;
        }
    }

    protected void writeMiscRegister(int reg, int value) {
        switch (reg) {
            case 0x00:
                int newPriLine = value & 0xff;
                asicRAM[MISC_START] = (byte) newPriLine;
                if (priLine == newPriLine) break;
                priLine = newPriLine;
                priDelay = 0;
                if (newPriLine != 0) {
                    // PRI writes affect the raster source, not a simultaneous
                    // DMA request. Keep DMA on INT while replacing the PRI.
                    if ((activeInterrupts & 0x80) != 0) {
                        shadowRasterInterrupt = true;
                        activeInterrupts &= ~0x80;
                    }
                    if (asicUnlocked
                            && crtc != null
                            && crtc.isHSync()
                            && crtc.getLineNumber() == newPriLine) {
                        // The live comparator also samples a changed PRI
                        // during HSYNC (CPCCore/CPCEC), not just its start edge.
                        raiseRasterInterrupt();
                    } else {
                        updateInterruptState();
                    }
                }
                break;
            case 0x01:
                splitLine = value & 0xff;
                asicRAM[MISC_START + 1] = (byte) value;
                break;
            case 0x02:
                splitSSA = (splitSSA & 0x00ff) | ((value & 0x3f) << 8);
                asicRAM[MISC_START + 2] = (byte) value;
                break;
            case 0x03:
                splitSSA = (splitSSA & 0x3f00) | (value & 0xff);
                asicRAM[MISC_START + 3] = (byte) value;
                break;
            case 0x04:
                softScrollRegister = value & 0xff;
                softScrollX = value & 0x0f;
                softScrollY = (value >> 4) & 0x07;
                if (crtc != null) {
                    crtc.setVerticalScroll(softScrollY);
                    // Mask the first fetched character in the compositor.
                    // Moving Type-3 hstart as well advances MA and then masks
                    // the replacement character, producing the familiar
                    // double-wide Navy Seals cut-off.
                    crtc.setExtendBorder(false);
                }
                break;
            case 0x05:
                interruptVector = value & 0xf8;
                interruptAck = value & 0x01;
                asicRAM[MISC_START + 5] = (byte) ((interruptVector & 0xf8) | interruptAck);
                z80.setInterruptVector(calculateInterruptVector());
                break;
        }
    }

    // ========================================================================
    // DMA Registers - Exact match to reference implementation
    // ========================================================================
    protected int readDMARegister(int reg) {
        // The whole #6C00-#6C0F read window is an alias of the internal DCSR;
        // DMA address and prescaler registers are write-only.
        return (interruptRequest & 0x7f) | dcsr2;
    }

    protected void writeDMARegister(int reg, int value) {
        // Writing 0x6C0F controls DMA
        if (reg == 0x0f) {
            writeDMAControl(value);
            return;
        }

        int channel = reg >> 2;
        if (channel >= 3) {
            return;
        }

        switch (reg & 0x03) {
            case 0:
                // Low byte - bit 0 forced to 0 for word alignment
                dmaAddrLow[channel] = value & 0xfe;
                break;
            case 1:
                // High byte
                dmaAddrHigh[channel] = value & 0xff;
                break;
            case 2:
                // Prescaler
                dmaPrescale[channel] = value & 0xff;
                break;
        }

        updateDCSRInRAM();
    }

    /**
     * Write to DMA Control/Status Register (DCSR) at 0x6C0F Bits 0-2: Channel enable (1=enabled)
     * Bits 4-6: Clear interrupt flags when written as 1
     */
    protected void writeDMAControl(int value) {
        value &= 0xff;

        // Bits 4-6 acknowledge DMA interrupt flags only when IVR bit 0 enables it.
        if (interruptAck != 0) {
            clearDMAInterruptsManual(value);
        }

        // Get current and new channel enable states
        int oldChannels = interruptRequest & 0x07;
        int newChannels = value & 0x07;

        // Handle channel state changes
        for (int ch = 0; ch < 3; ch++) {
            boolean wasEnabled = (oldChannels & (1 << ch)) != 0;
            boolean nowEnabled = (newChannels & (1 << ch)) != 0;

            if (!wasEnabled && nowEnabled) {
                // Channel being enabled - initialize it
                enableDMAChannel(ch);
            } else if (wasEnabled && !nowEnabled) {
                // Channel being disabled - stop it
                disableDMAChannel(ch);
            }
        }

        // Update channel enable bits (bits 0-2)
        interruptRequest = (interruptRequest & 0xF8) | newChannels;

        updateDCSRInRAM();
        updateInterruptState();
    }

    /**
     * Enable a DMA channel - called when channel enable bit goes from 0 to 1.
     *
     * <p>Reference (DMA::HardReset / DMA::SetPrescalar in DMA_cpp.txt) starts the prescaler counter
     * at 0 and counts UP to (prescalar_ + 1) before firing. Previously we pre-loaded the counter
     * with the full prescaler value, which made the very first DMA tick fire immediately on enable
     * instead of after the programmed delay.
     */
    protected void enableDMAChannel(int channel) {
        // Copy base address to current address
        dmaCurrentAddr[channel] = dmaAddrLow[channel] | (dmaAddrHigh[channel] << 8);
        // Initialize prescale counter to 0 (counts up toward dmaPrescale+1)
        dmaPrescaleCount[channel] = 0;
        // Clear pause state
        dmaPauseActive[channel] = false;
        dmaPauseCount[channel] = 0;
        // Clear repeat state
        dmaRepeatCount[channel] = 0;
        dmaLoopStart[channel] = 0;
        dmaInstruction[channel] = 0;
        dmaInstructionFetched[channel] = false;
        dmaIrqRequest[channel] = false;
    }

    /**
     * Disable a DMA channel - called when channel enable bit goes from 1 to 0, or when STOP command
     * is executed
     */
    protected void disableDMAChannel(int channel) {
        dmaPrescaleCount[channel] = 0;
        dmaPauseCount[channel] = 0;
        dmaPauseActive[channel] = false;
        dmaRepeatCount[channel] = 0;
        dmaLoopStart[channel] = 0;
        dmaInstruction[channel] = 0;
        dmaInstructionFetched[channel] = false;
        dmaIrqRequest[channel] = false;
    }

    /** Clear DMA interrupt flags based on bits 4-6 of written value */
    protected void clearDMAInterruptsManual(int value) {
        // Bits 4-6 of value: if set, clear corresponding interrupt flag
        int clearMask = (value >> 4) & 0x07;
        interruptRequest &= ~(clearMask << 4);
        activeInterrupts &= ~(clearMask << 4);
    }

    /**
     * Automatically clear DMA interrupts in priority order Called when acknowledging interrupt and
     * bit 0 of IVR is 0
     */
    protected void clearDMAInterruptsAutomatic() {
        // Clear in priority order: DMA2 (highest) -> DMA1 -> DMA0 (lowest)
        if ((interruptRequest & 0x10) != 0) {
            interruptRequest &= ~0x10;
            activeInterrupts &= ~0x10;
            return;
        }
        if ((interruptRequest & 0x20) != 0) {
            interruptRequest &= ~0x20;
            activeInterrupts &= ~0x20;
            return;
        }
        if ((interruptRequest & 0x40) != 0) {
            interruptRequest &= ~0x40;
            activeInterrupts &= ~0x40;
        }
    }

    /** Update DCSR mirror in ASIC RAM (0x6C00-0x6C0F all read as DCSR) */
    protected void updateDCSRInRAM() {
        int dcsr = (interruptRequest & 0x7F) | dcsr2;
        for (int i = 0; i < 16; i++) {
            asicRAM[DMA_START + i] = (byte) dcsr;
        }
    }

    /**
     * Calculate interrupt vector based on highest-priority active interrupt.
     *
     * <p>Reference behavior (GateArray_cpp.txt / DMA_cpp.txt): a single `interrupt_io_data_` value
     * is ASSIGNED for whichever source is currently being served - it is never OR-ed across
     * sources, because the low 3 bits of the vector are an ID, not independent flags.
     *
     * <p>Priority (highest to lowest): Raster -> DMA0 -> DMA1 -> DMA2. Vector low-bits per source:
     * Raster = 0x06 DMA0 = 0x04 DMA1 = 0x02 DMA2 = 0x00
     *
     * <p>Bug fixed: previously this method OR-ed the bits together, so e.g. DMA0 (0x04) and DMA1
     * (0x02) pending at the same time produced 0x06 -- the RASTER vector -- causing the CPU to
     * vector through the wrong ISR slot.
     */
    protected int calculateInterruptVector() {
        int vector = interruptVector & 0xf8;
        int sources = activeInterrupts & 0xf0;

        if ((sources & 0x80) != 0) {
            return asicUnlocked ? vector | 0x06 : 0xfe;
        }
        // DMA priority is DMA2, DMA1, DMA0 (the vector offsets are 0, 2, 4).
        if ((sources & 0x10) != 0) {
            return vector;
        }
        if ((sources & 0x20) != 0) {
            return vector | 0x02;
        }
        if ((sources & 0x40) != 0) {
            return vector | 0x04;
        }
        return vector;
    }

    // ========================================================================
    // DMA Processing - Exact match to reference ASIC_DMA_HandleChannel
    // ========================================================================
    /** Process all enabled DMA channels - called once per HSync */
    protected void processDMA() {
        // HSYNC starts a new arbiter pass. Individual fetch/execute/load
        // phases are consumed later by tickDMACharacter(), one per 1-MHz
        // character clock. A channel that was started while unlocked keeps
        // running after the register page is locked again.
        dmaCycle = DMA_DEAD;
        dmaCycleDelay = 0;
    }

    protected boolean fetchDMAInstruction(int channel) {
        dmaInstructionFetched[channel] = false;

        // PAUSE is counted in HSYNC opportunities. If it expires now, the
        // following command is fetched in the same HSYNC (PAUSE 7 + INT must
        // produce an exact eight-line cadence).
        if (dmaPauseActive[channel] && dmaPauseCount[channel] > 0) {
            if (dmaPrescaleCount[channel] > 0) {
                dmaPrescaleCount[channel]--;
            } else {
                dmaPrescaleCount[channel] = dmaPrescale[channel];
                dmaPauseCount[channel]--;
            }
            if (dmaPauseCount[channel] > 0) {
                return false;
            }
            dmaPauseActive[channel] = false;
        }

        int address = dmaAddrLow[channel] | (dmaAddrHigh[channel] << 8);
        dmaCurrentAddr[channel] = address;
        dmaInstruction[channel] =
                memory.readBaseByte(address) | (memory.readBaseByte((address + 1) & 0xffff) << 8);
        address = (address + 2) & 0xffff;
        dmaAddrLow[channel] = address & 0xfe;
        dmaAddrHigh[channel] = address >>> 8;
        dmaInstructionFetched[channel] = true;
        return true;
    }

    protected boolean executeDMAInstruction(int channel) {
        int command = dmaInstruction[channel];
        int opcode = (command >>> 12) & 0x0f;

        if (opcode == 0) {
            // LOAD consumes two dead character slots before the PSG write.
            dmaCycleDelay = 2;
            return true;
        }
        if (opcode == 1) {
            dmaPauseCount[channel] = command & 0x0fff;
            dmaPrescaleCount[channel] = 0;
            dmaPauseActive[channel] = dmaPauseCount[channel] != 0;
        } else if (opcode == 2) {
            dmaRepeatCount[channel] = command & 0x0fff;
            dmaLoopStart[channel] = dmaAddrLow[channel] | (dmaAddrHigh[channel] << 8);
        } else if (opcode == 4) {
            if ((command & 0x0001) != 0 && dmaRepeatCount[channel] > 0) {
                int address = dmaLoopStart[channel];
                dmaAddrLow[channel] = address & 0xfe;
                dmaAddrHigh[channel] = address >>> 8;
                dmaRepeatCount[channel]--;
            }
            if ((command & 0x0010) != 0) {
                dmaIrqRequest[channel] = true;
            }
            if ((command & 0x0020) != 0) {
                interruptRequest &= ~(1 << channel);
            }
        }
        // Undefined high nibbles are NOPs, not combinations of commands.
        dmaInstruction[channel] = 0;
        dmaInstructionFetched[channel] = false;
        updateDCSRInRAM();
        return false;
    }

    /** Separate hook keeps the sequencer testable without constructing a UI. */
    protected void writeDmaPsg(int register, int value) {
        if (cpc != null && cpc.getPSG() != null) {
            cpc.getPSG().setRegister(register & 0x0f, value & 0xff);
        }
    }

    protected void tickDMACharacter() {
        if (dmaCycleDelay > 0) {
            dmaCycleDelay--;
            return;
        }

        // Disabled channels fall through in the same character clock.
        for (int guard = 0; guard < 12; guard++) {
            if (dmaCycle == DMA_IDLE) {
                return;
            }
            if (dmaCycle == DMA_DEAD) {
                updateDCSRInRAM();
                dmaCycle = (interruptRequest & 7) != 0 ? DMA_FETCH_0 : DMA_INTERRUPT;
                return;
            }
            if (dmaCycle >= DMA_FETCH_0 && dmaCycle <= DMA_FETCH_2) {
                int channel = dmaCycle - DMA_FETCH_0;
                dmaCycle++;
                if ((interruptRequest & (1 << channel)) == 0) {
                    continue;
                }
                fetchDMAInstruction(channel);
                return;
            }
            if (dmaCycle == DMA_EXECUTE_0
                    || dmaCycle == DMA_EXECUTE_1
                    || dmaCycle == DMA_EXECUTE_2) {
                int channel = dmaCycle == DMA_EXECUTE_0 ? 0 : dmaCycle == DMA_EXECUTE_1 ? 1 : 2;
                int next =
                        channel == 0 ? DMA_EXECUTE_1 : channel == 1 ? DMA_EXECUTE_2 : DMA_INTERRUPT;
                if ((interruptRequest & (1 << channel)) == 0 || !dmaInstructionFetched[channel]) {
                    dmaCycle = next;
                    continue;
                }
                dmaCycle = executeDMAInstruction(channel) ? DMA_LOAD_0 + channel * 2 : next;
                return;
            }
            if (dmaCycle == DMA_LOAD_0 || dmaCycle == DMA_LOAD_1 || dmaCycle == DMA_LOAD_2) {
                int channel = dmaCycle == DMA_LOAD_0 ? 0 : dmaCycle == DMA_LOAD_1 ? 1 : 2;
                int command = dmaInstruction[channel];
                writeDmaPsg((command >>> 8) & 0x0f, command & 0xff);
                dmaInstruction[channel] = 0;
                dmaInstructionFetched[channel] = false;
                dmaCycle =
                        channel == 0 ? DMA_EXECUTE_1 : channel == 1 ? DMA_EXECUTE_2 : DMA_INTERRUPT;
                return;
            }
            if (dmaCycle == DMA_INTERRUPT) {
                for (int channel = 0; channel < 3; channel++) {
                    if (!dmaIrqRequest[channel]) {
                        continue;
                    }
                    int bit = 0x40 >>> channel;
                    dmaIrqRequest[channel] = false;
                    interruptRequest |= bit;
                    activeInterrupts |= bit;
                }
                updateDCSRInRAM();
                updateInterruptState();
                dmaCycle = DMA_IDLE;
                return;
            }
            dmaCycle = DMA_IDLE;
            return;
        }
    }

    /** Handle DMA channel - EXACT match to reference (no returns!) */
    protected void handleDMAChannel(int channel) {
        if (dmaPauseActive[channel]) {
            if (dmaPrescaleCount[channel] < dmaPrescale[channel]) {
                dmaPrescaleCount[channel]++;
                return;
            }

            dmaPrescaleCount[channel] = 0;
            if (dmaPauseCount[channel] > 0) {
                dmaPauseCount[channel]--;
            }
            if (dmaPauseCount[channel] <= 0) {
                dmaPauseActive[channel] = false;
            }
            return;
        }

        executeDMACommand(channel);
    }

    /** Execute DMA command - reads/writes address from/to DMA registers directly */
    protected void executeDMACommand(int channel) {
        if (mem == null) {
            return;
        }

        // Read address from DMA registers
        int addr = dmaAddrLow[channel] | (dmaAddrHigh[channel] << 8);

        int cmdLow = boardVideoRead(addr & 0xffff) & 0xff;
        int cmdHigh = boardVideoRead((addr + 1) & 0xffff) & 0xff;
        int command = cmdLow | (cmdHigh << 8);

        int opcode = (command >> 12) & 0x07;

        addr = (addr + 2) & 0xffff;

        if (opcode == 0) {
            // LOAD R,D
            int reg = (command >> 8) & 0x0f;
            int data = command & 0xff;
            cpc.getPSG().setRegister(reg, data);
        } else {
            // Bit 0: PAUSE NNNN
            //
            // Reference (DMA_cpp.txt, PAUSE setup) does TWO things at
            // setup time beyond just latching the counter:
            //   (a) Two corner cases that short-circuit immediately to
            //       NONE state (no PAUSE at all):
            //         - pause count == 0
            //         - prescaler == 0 AND pause count == 1
            //   (b) Otherwise it performs ONE immediate prescaler tick
            //       (`prescalar_counter_++; if(==prescalar_+1) pause--`).
            //
            // The immediate tick is critical: with prescaler == 0 it
            // shaves exactly 1 HBL off every PAUSE. Without it, every
            // PAUSE is one HBL too long. For sample-replay DMAs that
            // typically use `PAUSE 1..N @ prescaler 0`, this previously
            // detuned samples by 1/N -- audible as audio "noise" /
            // wrong pitch (e.g. Sonic music), and also shifted any
            // DMA-driven raster/mode/palette change by one scanline
            // (visible as displaced bands in Plus demos).
            //
            // For prescaler >= 1 the immediate tick is a no-op against
            // the existing handleDMAChannel() pacing - verified by
            // exhaustive trace against the C++ reference.
            if ((opcode & 0x01) != 0) {
                int pauseCount = command & 0x0fff;
                dmaPauseCount[channel] = pauseCount;
                dmaPrescaleCount[channel] = 0;
                dmaPauseActive[channel] = true;

                boolean immediateFinish =
                        (pauseCount == 0) || (dmaPrescale[channel] == 0 && pauseCount == 1);
                if (immediateFinish) {
                    dmaPauseActive[channel] = false;
                } else {
                    // Immediate prescaler tick (reference behaviour).
                    dmaPrescaleCount[channel]++;
                    if (dmaPrescaleCount[channel] >= dmaPrescale[channel] + 1) {
                        dmaPrescaleCount[channel] = 0;
                        dmaPauseCount[channel]--;
                        if (dmaPauseCount[channel] <= 0) {
                            dmaPauseActive[channel] = false;
                        }
                    }
                }
            }

            // Bit 1: REPEAT
            if ((opcode & 0x02) != 0) {
                dmaRepeatCount[channel] = command & 0x0fff;
                dmaLoopStart[channel] = addr & 0xffff;
            }

            // Bit 2: NOP/LOOP/INT/STOP
            if ((opcode & 0x04) != 0) {
                if ((command & 0x0001) != 0) {
                    // LOOP - reference (DMA_cpp.txt): `if (repeat_counter_ > 1)`
                    // i.e. the LOOP that exits when the body has run
                    // (initial_count) times. Using `!= 0` here ran the body
                    // one extra time, which shifted sample-playback DMAs by
                    // a single iteration.
                    if (dmaRepeatCount[channel] > 1) {
                        dmaRepeatCount[channel]--;
                        addr = dmaLoopStart[channel];
                    }
                }

                if ((command & 0x0010) != 0) {
                    // INT
                    interruptRequest |= 1 << (6 - channel);
                    z80.setInterruptVector(calculateInterruptVector());
                    updateInterruptState();
                }

                if ((command & 0x0020) != 0) {
                    // STOP
                    interruptRequest &= ~(1 << channel);
                }
            }
        }

        // Write address back to DMA registers
        dmaAddrLow[channel] = addr & 0xfe;
        dmaAddrHigh[channel] = (addr >> 8) & 0xff;
        updateDCSRInRAM();
        updateInterruptState();
    }

    // ========================================================================
    // ASIC-CRTC Integration
    // ========================================================================
    public boolean isRasterSplitLineMatch(int vcc, int ra) {
        if (!asicUnlocked) {
            return false;
        }

        int splitLineValue = splitLine; // Direkt verwenden, nicht aus RAM lesen!
        if (splitLineValue == 0) {
            return false;
        }

        int currentLine = ((vcc << 3) | (ra & 0x07)) & 0xff;
        return currentLine == (splitLineValue & 0xff);
    }

    public int getScreenSplitMA() {
        int high = asicRAM[MISC_START + 2] & 0x3f;
        int low = asicRAM[MISC_START + 3] & 0xff;
        return (high << 8) | low;
    }

    public void refreshRasterInterrupt() {
        if (!isRasterActive() || crtc == null) {
            return;
        }
        int currentLine = crtc.getLineNumber();
        if (currentLine != priLine || (activeInterrupts & 0x80) != 0) {
            return;
        }

        // A rollover comparator is sampled by the ASIC on the next
        // character clock, after the CRTC has advanced its line counters.
        // cycle() services the first count in the current character.
        priPendingLine = currentLine;
        priDelay = 2;
    }

    // Each HSYNC edge is a new comparator event, including a later HSYNC
    // on a scanline already sampled at rollover. Do not deduplicate by line:
    // software may have acknowledged or reset the earlier request meanwhile.
    // See CPCCore GateArray::Tick and CPCEC Plus PRI edge handling.
    protected void raiseRasterInterrupt() {
        priDelay = 0;
        r52 = 0;
        interruptRequest |= 0x80;
        activeInterrupts |= 0x80;
        updateDCSRInRAM();
        updateInterruptState();
    }

    public void onHSync() {}

    protected boolean isRasterActive() {
        if (!asicUnlocked) {
            return false;
        }
        return (priLine != 0);
    }

    protected void armRasterInterrupt() {
        priPendingLine = crtc == null ? -1 : crtc.getLineNumber();
        // PRI samples the HSYNC rising edge on the next character clock,
        // unlike the legacy Gate Array interrupt's delayed HSYNC cutoff.
        // cycle() services the first count on the edge itself, hence two
        // counts. This phase is independent of the programmed pulse width.
        // CPCCore/CPCEC use the rising edge; ACE-DL agrees at the subsequent
        // Z80 acknowledge and SSA writes in Sorry For The Borders.
        priDelay = isRasterActive() && priPendingLine == priLine ? 2 : 0;
    }

    protected void tickRasterInterruptCharacter() {
        if (priDelay == 0) return;
        priDelay--;
        if (priDelay != 0 || !isRasterActive() || priPendingLine != priLine) return;

        raiseRasterInterrupt();
    }

    // ========================================================================
    // Rendering Cycle
    // ========================================================================
    @Override
    public void cycle() {
        boolean displayCharacterElapsed = crtc.isHDisp();
        if (!inHSync && (hSyncCount == 3 || hSyncCount == 4)) {
            modeCheck();
        }

        if (scanStarted) {
            if (hPos < HOFFSEND) {
                renderer.render();
            } else {
                endRenderer.render();
                render = scanStarted = false;
            }
        } else if (render && hPos >= HOFFSET) {
            startRenderer.render();
            scanStarted = true;
        }

        // Advance even while the monitor crop is not drawing. This keeps the
        // first-character test tied to the CRTC display window rather than to
        // canvas X=0, which is essential for overscan modes.
        if (displayCharacterElapsed) {
            activeDisplayCharacter++;
        }

        crtc.cycle();
        // CRTC, DMA and mid-line ASIC effects share the same 1-MHz character
        // clock. Running this after crtc.cycle() lets an HSYNC edge enter the
        // DEAD phase and consume that phase on the current character.
        tickDMACharacter();
        tickRasterInterruptCharacter();

        if (inHSync) {
            modeCheck();
            hSyncCount++;
            if (hSyncCount == 1) {
                outHSync = true;
                super.hSyncStart();
            } else if (hSyncCount == 7) {
                endHSync();
            }
        }
        clock();
    }

    protected void modeCheck() {
        if (screenMode != newMode) {
            setScreenMode(newMode);
        }
    }

    protected void endHSync() {
        if (outHSync) {
            modeCheck();
            super.hSyncEnd();
        }
        outHSync = false;
    }

    protected int getScreenAddress() {
        return getScrolledScreenAddress(0);
    }

    protected int getScrolledScreenAddress(int byteOffset) {
        int ma = crtc.getMA();
        int ra = crtc.getRa() & 0x07;
        int address = (maTranslate[ma] + (ra << 11)) & 0xffff;
        if (softScrollY != 0) {
            int r9 = crtc.getRegister(9) & 0x1f;
            if (ra + softScrollY <= r9) {
                address = (address + softScrollY * 0x0800) & 0xffff;
            } else {
                address = (address - ((r9 + 1 - softScrollY) * 0x0800)) & 0xffff;
            }
        }
        int lineBase = address & 0xf800;
        int lineOffset = address & 0x07ff;
        return lineBase | ((lineOffset - (softScrollX >> 3) + byteOffset) & 0x07ff);
    }

    protected int readScrolledScreenByte(int byteOffset) {
        return boardVideoRead(getScrolledScreenAddress(byteOffset)) & 0xff;
    }

    protected int getFullScrolledPixel(int pixel) {
        int scrolledPixel = pixel - (softScrollX & 0x07);
        int byteOffset = Math.floorDiv(scrolledPixel, 8);
        int pixelOffset = Math.floorMod(scrolledPixel, 8);
        int value = readScrolledScreenByte(byteOffset) << 4;
        return inks[fullMap[(value + pixelOffset) & 0xfffff] & 0x1f];
    }

    protected int getHalfScrolledPixel(int pixel) {
        int scrolledPixel = pixel - ((softScrollX & 0x07) >> 1);
        int byteOffset = Math.floorDiv(scrolledPixel, 4);
        int pixelOffset = Math.floorMod(scrolledPixel, 4);
        int value = readScrolledScreenByte(byteOffset) << 3;
        return inks[halfMap[(value + pixelOffset) & 0x7ffff] & 0x1f];
    }

    // ========================================================================
    // CRTC Listener
    // ========================================================================
    @Override
    public void hSyncStart() {
        modeCheck();
        hSyncCount = 0;
        inHSync = true;
        renderer = syncRenderer;

        // DMA fires on the RISING edge of HSync (reference:
        // VideoGateArray::Tick() -> HandleDMA() guarded by hsync_raise_).
        // Previously processDMA() was called from hSyncEnd(), which delayed
        // every DMA tick by the full HSync width and shifted sample timing
        // relative to the raster IRQ.
        processDMA();
        armRasterInterrupt();
    }

    @Override
    public void hSync() {
        modeCheck();
        currentRasterLine++;

        if (render = rendering && (monitorLine >= 0 && monitorLine < 272)) {
            offset = scanStart;
            scanStart += halfSize ? 384 : 768;
        }

        if (vSyncCount > 0) {
            if (--vSyncCount == 0) {
                super.vSyncEnd();
            }
        }
        scanStarted = false;
    }

    @Override
    public void hSyncEnd() {
        debug = false;
        endHSync();
        inHSync = false;

        // NOTE: DMA processing moved to hSyncStart() (rising edge), which
        // matches the C++ reference (HandleDMA() under hsync_raise_).

        // The two HSYNCs following VSYNC resynchronise the 300-Hz divider and
        // are not themselves counted. This ordering matters when VSYNC begins
        // with the divider at 51: the interrupt belongs to the second sync
        // HSYNC, not the first one.
        if (vSyncInt == 0) {
            if (++r52 == 52) {
                r52 = 0;
                if (!isRasterActive()) {
                    interruptRequest |= 0x80;
                    activeInterrupts |= 0x80;
                    updateInterruptState();
                }
                // A PRI-enable write may hide an already pending GA source;
                // Caprice expires that shadow at the next complete period.
                shadowRasterInterrupt = false;
            }
        } else if (--vSyncInt == 0) {
            if (r52 >= 32 && !isRasterActive()) {
                interruptRequest |= 0x80;
                activeInterrupts |= 0x80;
                updateInterruptState();
            }
            r52 = 0;
        }

        renderer =
                vSyncCount > 0
                        ? syncRenderer
                        : (crtc.isVDisp() && crtc.isHDisp() ? defRenderer : borderRenderer);
    }

    @Override
    public void hDispEnd() {
        renderer = vSyncCount > 0 || crtc.isHSync() ? syncRenderer : borderRenderer;
    }

    @Override
    public void hDispStart() {
        activeDisplayCharacter = 0;
        renderer =
                vSyncCount > 0 || crtc.isHSync()
                        ? syncRenderer
                        : (crtc.isVDisp() ? defRenderer : borderRenderer);
    }

    @Override
    public void vSyncStart() {
        super.vSyncStart();
        vSyncCount = 32;
        renderer = syncRenderer;
        vSyncInt = 2;
    }

    @Override
    public void vSyncEnd() {}

    @Override
    public void vSync(boolean interlace) {
        currentRasterLine = 0;
        splitActive = false;

        for (int i = 0; i < 16; i++) {
            spriteDelay[i] = false;
        }

        calculateDisplayBounds();

        scanStart = offset = 0;
        cpc.vSync();
    }

    protected void calculateDisplayBounds() {
        int r4 = crtc.getRegister(4);
        int r7 = crtc.getRegister(7);

        ymin = r4 * 8 - r7 * 8 - 24;
        if ((ymin & 0x100) == 256) {
            ymin |= 0xFF00;
        }
        if ((ymin & 0x8000) != 0) {
            ymin = -(0 - ymin & 0x3F);
        }

        ymax = crtc.getRegister(6) * 8 + ymin;

        int r0 = crtc.getRegister(0);
        int r2 = crtc.getRegister(2);
        int r3 = crtc.getRegister(3) & 0x0f;

        xmin = (50 - r2) * 16;
        if (r3 < 6) {
            xmin += r3 * 8;
        }
        xmin += (r0 - 63) * 16;
        xmax = xmin + crtc.getRegister(1) * 16;
    }

    @Override
    public void vDispStart() {}

    @Override
    public void cursor() {}

    public void setRendering(boolean value) {
        rendering = value;
        if (!rendering) {
            render = scanStarted = false;
        }
    }

    public Dimension getDisplaySize(boolean large) {
        return large ? FULL_DISPLAY_SIZE : HALF_DISPLAY_SIZE;
    }

    // ========================================================================
    // Sprite Rendering
    // ========================================================================
    protected void updateSpriteCoords(int spriteIndex) {
        if (spriteXMag[spriteIndex] == 0) {
            return;
        }

        int reg9 = crtc.getRegister(9);
        int reg0 = crtc.getRegister(0);
        int screenWidth = halfSize ? 384 : 768;

        int sx = spriteX[spriteIndex];
        int sy = spriteY[spriteIndex] - 1; // -1 here for accurate position.

        if ((sx & 0x300) == 0x300) {
            sx |= 0xFFFFFC00;
        }
        if ((sy & 0x100) == 0x100) {
            sy |= 0xFFFFFE00;
        }

        if (reg0 < 32 && reg9 != 7) {
            spriteXPos[spriteIndex] = ((sx + ((offset % screenWidth) & 0xffffff00)) % screenWidth);
        } else {
            spriteXPos[spriteIndex] = sx + xmin;
        }

        if (reg9 != 7) {
            spriteYPos[spriteIndex] = sy + (offset / screenWidth);
            spriteDelay[spriteIndex] = true;
        } else if (!spriteDelay[spriteIndex]) {
            spriteYPos[spriteIndex] = sy + ymin;
        }
    }

    protected int getSpritePixelColor(int sprIdx, int x, int y) {
        if (x < 0 || x > 15 || y < 0 || y > 15) {
            return TRANSPARENT;
        }

        int spriteOffset = (sprIdx * 0x100) + x + (y << 4);
        int colorIndex = asicRAM[spriteOffset] & 0x0f;

        if (colorIndex == 0) {
            return TRANSPARENT;
        }

        int palIdx = colorIndex - 1;
        int palOffset = SPRITE_PALETTE_START + (palIdx << 1);

        int low = asicRAM[palOffset] & 0xff;
        int high = asicRAM[palOffset + 1] & 0xff;

        int blue = low & 0x0f;
        int red = (low >> 4) & 0x0f;
        int green = high & 0x0f;

        return applyMonitor(0xff000000 | ((red * 17) << 16) | ((green * 17) << 8) | (blue * 17));
    }

    protected void renderPixelWithSprites(int pos, int value, boolean isBorderPixel) {
        if (pixels == null || pos >= pixels.length) {
            return;
        }

        int screenWidth = halfSize ? 384 : 768;

        // SSCR suppresses the complete first active CRTC character: two CPC
        // bytes, i.e. 16 full-size or 8 half-size monitor pixels. Perform this
        // before sprite composition, so hardware sprites cannot leak through.
        // The latch is frame/line-display state, not a crop offset: every
        // non-zero SSCR value suppresses exactly the first fetched CRTC word.
        // Keeping hstart unchanged preserves the remaining R1 columns.
        if (!isBorderPixel && softScrollRegister != 0 && activeDisplayCharacter == 0) {
            pixels[pos] = inks[16];
            if (isBorder != null && pos < isBorder.length) {
                isBorder[pos] = true;
            }
            return;
        }

        pixels[pos] = value;

        if (isBorder != null && pos < isBorder.length) {
            isBorder[pos] = isBorderPixel;
        }

        if (!asicUnlocked || !rendering || isBorderPixel) {
            return;
        }

        if (pos % 32 == 0) {
            for (int i = 0; i < 16; i++) {
                if (spriteXMag[i] != 0) {
                    updateSpriteCoords(i);
                }
            }
        }

        // Bei halfSize: logische Position verdoppeln für Sprite-Berechnungen
        int bpixelx = halfSize ? ((pos % screenWidth) * 2) + 1 : (pos % screenWidth) + 1;
        int bpixely = (pos / screenWidth) + 1;

        for (int spriteIndex = 15; spriteIndex >= 0; spriteIndex--) {
            if (spriteXMag[spriteIndex] == 0) {
                continue;
            }

            int xm = spriteXMag[spriteIndex];
            int ym = spriteYMag[spriteIndex];
            int xz = xm << 4;
            int yz = ym << 4;

            int xpos = spriteXPos[spriteIndex];
            int ypos = spriteYPos[spriteIndex];

            if (xpos >= bpixelx - xz && xpos < bpixelx && ypos >= bpixely - yz && ypos < bpixely) {

                int spx = xpos - (bpixelx - xz);
                int spy = ypos - (bpixely - yz);
                spx /= xm;
                spy /= ym;

                int color = getSpritePixelColor(spriteIndex, 15 - spx, 15 - spy);

                if (color != TRANSPARENT) {
                    pixels[pos] = color;
                }
            }
        }
    }

    // ========================================================================
    // Interrupt Handling
    // ========================================================================
    public void acknowledgeInterrupt() {
        int sources = activeInterrupts & 0xf0;
        if ((sources & 0x80) != 0) {
            // Raster/GA always has priority. Simultaneous DMA sources survive.
            activeInterrupts &= ~0x80;
            interruptRequest &= ~0x80;
            dcsr2 = 0x80;
        } else {
            // A following acknowledge clears the visible raster latch. DMA
            // sources are acknowledged in DMA2 -> DMA1 -> DMA0 order.
            dcsr2 = 0;
            int bit =
                    (sources & 0x10) != 0
                            ? 0x10
                            : (sources & 0x20) != 0 ? 0x20 : (sources & 0x40) != 0 ? 0x40 : 0;
            if (bit != 0) {
                activeInterrupts &= ~bit;
                if (interruptAck == 0) {
                    interruptRequest &= ~bit;
                }
            }
        }

        updateDCSRInRAM();
        z80.setInterruptVector(calculateInterruptVector());
        updateInterruptState();
    }

    // ========================================================================
    // Snapshot
    // ========================================================================
    public void loadASICState(byte[] data, int dataOffset) {
        if (data == null || dataOffset >= data.length) {
            return;
        }

        for (int spr = 0; spr < 16; spr++) {
            for (int pix = 0; pix < 256; pix++) {
                if (dataOffset < data.length) {
                    asicRAM[(spr << 8) + pix] = (byte) (data[dataOffset++] & 0x0f);
                }
            }
        }

        for (int spr = 0; spr < 16; spr++) {
            if (dataOffset + 8 <= data.length) {
                spriteX[spr] = (data[dataOffset] & 0xff) | ((data[dataOffset + 1] & 0x03) << 8);
                spriteY[spr] = (data[dataOffset + 2] & 0xff) | ((data[dataOffset + 3] & 0x01) << 8);
                spriteMag[spr] = data[dataOffset + 4] & 0x0f;
                updateSpriteMagnification(spr);
                dataOffset += 8;
            }
        }

        for (int pen = 0; pen < 32; pen++) {
            if (dataOffset + 2 <= data.length) {
                int low = data[dataOffset++] & 0xff;
                int high = data[dataOffset++] & 0xff;

                asicRAM[PALETTE_START + (pen << 1)] = (byte) low;
                asicRAM[PALETTE_START + (pen << 1) + 1] = (byte) high;

                int green = (high) & 0x0f;
                int red = (low >> 4) & 0x0f;
                int blue = low & 0x0f;
                plusPalette[pen] = (green << 8) | (red << 4) | blue;
                inks[pen] = applyMonitor(palTranslate[plusPalette[pen]]);
            }
        }

        if (dataOffset + 8 <= data.length) {
            priLine = data[dataOffset++] & 0xff;
            asicRAM[MISC_START] = (byte) priLine;

            splitLine = data[dataOffset++] & 0xff;
            asicRAM[MISC_START + 1] = (byte) splitLine;

            int scroll = data[dataOffset++] & 0xff;
            softScrollX = scroll & 0x0f;
            softScrollY = (scroll >> 4) & 0x07;
            softScrollRegister = scroll;

            if (crtc != null) {
                crtc.setVerticalScroll(softScrollY);
                crtc.setExtendBorder(false);
            }

            dataOffset++;

            splitSSA = (data[dataOffset] & 0xff) | ((data[dataOffset + 1] & 0x3f) << 8);
            asicRAM[MISC_START + 2] = data[dataOffset + 1];
            asicRAM[MISC_START + 3] = data[dataOffset];
            dataOffset += 2;

            int ivr = data[dataOffset++] & 0xff;
            interruptVector = ivr & 0xf8;
            interruptAck = ivr & 0x01;
            asicRAM[MISC_START + 5] = (byte) ((interruptVector & 0xf8) | interruptAck);
            dataOffset++;
        }

        if (dataOffset + 16 <= data.length) {
            for (int ch = 0; ch < 3; ch++) {
                dmaAddrLow[ch] = data[dataOffset] & 0xfe;
                dmaAddrHigh[ch] = data[dataOffset + 1] & 0xff;
                dmaCurrentAddr[ch] = dmaAddrLow[ch] | (dmaAddrHigh[ch] << 8);
                dataOffset += 2;
                dmaPrescale[ch] = data[dataOffset++] & 0xff;
                dataOffset++;
            }
            interruptRequest = data[dataOffset++] & 0xff;
        }

        asicUnlocked = true;
        if (memory != null) {
            memory.setASICUnlocked(true);
        }
        refreshVisiblePalette();
    }

    // ========================================================================
    // Renderers
    // ========================================================================
    protected abstract class Renderer {

        public void render() {}
    }

    protected class BorderRenderer extends Renderer {

        protected int ink;
        protected int width;

        public BorderRenderer(int ink, int width) {
            this.ink = ink;
            this.width = width;
        }

        @Override
        public void render() {
            if (pixels == null || offset + width > pixels.length) {
                return;
            }
            int pix = inks[ink];
            for (int i = 0; i < width; i++) {
                renderPixelWithSprites(offset++, pix, true);
            }
        }
    }

    protected class HalfRenderer extends Renderer {

        @Override
        public void render() {
            if (mem == null || pixels == null || halfMap == null) {
                return;
            }
            if (offset + 8 > pixels.length) {
                return;
            }

            try {
                if ((softScrollX & 0x0f) != 0) {
                    for (int i = 0; i < 8; i++) {
                        renderPixelWithSprites(offset++, getHalfScrolledPixel(i), false);
                    }
                } else {
                    int addr = getScreenAddress();
                    int val =
                            ((boardVideoRead(addr) & 0xFF) << 3)
                                    + ((boardVideoRead(addr + 1) & 0xFF) << 11);

                    for (int i = 0; i < 4; i++) {
                        renderPixelWithSprites(offset++, inks[halfMap[val++] & 0x1f], false);
                    }
                    for (int i = 0; i < 4; i++) {
                        renderPixelWithSprites(offset++, inks[halfMap[val++] & 0x1f], false);
                    }
                }
            } catch (Exception e) {
            }
        }
    }

    protected class FullRenderer extends Renderer {

        @Override
        public void render() {
            if (mem == null || pixels == null || fullMap == null) {
                return;
            }
            if (offset + 16 > pixels.length) {
                return;
            }

            try {
                if ((softScrollX & 0x0f) != 0) {
                    for (int i = 0; i < 16; i++) {
                        if (isBorder != null && offset < isBorder.length) {
                            isBorder[offset] = false;
                        }
                        renderPixelWithSprites(offset++, getFullScrolledPixel(i), false);
                    }
                } else {
                    int addr = getScreenAddress();
                    int val =
                            ((boardVideoRead(addr) & 0xFF) << 4)
                                    + ((boardVideoRead(addr + 1) & 0xFF) << 12);

                    for (int i = 0; i < 16; i++) {
                        if (isBorder != null && offset < isBorder.length) {
                            isBorder[offset] = false;
                        }
                        renderPixelWithSprites(offset++, inks[fullMap[val++] & 0x1f], false);
                    }
                }
            } catch (Exception e) {
            }
        }
    }

    protected class HalfStartRenderer extends Renderer {

        @Override
        public void render() {
            if (pixels == null || mem == null) {
                return;
            }

            try {
                endPix = 8 - (((hPos - HOFFSET) >> 13) & 0x07);

                if (renderer == borderRenderer) {
                    int pix = inks[16];
                    for (int i = endPix; i < 8 && offset < pixels.length; i++) {
                        renderPixelWithSprites(offset++, pix, true);
                    }
                } else if (renderer == defRenderer && halfMap != null) {
                    if ((softScrollX & 0x0f) != 0) {
                        for (int i = endPix; i < 8 && offset < pixels.length; i++) {
                            renderPixelWithSprites(offset++, getHalfScrolledPixel(i), false);
                        }
                    } else {
                        int addr = getScreenAddress();
                        int val =
                                ((boardVideoRead(addr) & 0xFF) << 3)
                                        + ((boardVideoRead(addr + 1) & 0xFF) << 11)
                                        + endPix;

                        for (int i = endPix; i < 8 && offset < pixels.length; i++) {
                            renderPixelWithSprites(offset++, inks[halfMap[val++] & 0x1f], false);
                        }
                    }
                } else {
                    int pix = inks[32];
                    for (int i = endPix; i < 8 && offset < pixels.length; i++) {
                        renderPixelWithSprites(offset++, pix, true);
                    }
                }
            } catch (Exception e) {
            }
        }
    }

    protected class HalfEndRenderer extends Renderer {

        @Override
        public void render() {
            if (pixels == null || mem == null) {
                return;
            }

            try {
                if (renderer == borderRenderer) {
                    int pix = inks[16];
                    for (int i = 0; i < endPix && offset < pixels.length; i++) {
                        renderPixelWithSprites(offset++, pix, true);
                    }
                } else if (renderer == defRenderer && halfMap != null) {
                    if ((softScrollX & 0x0f) != 0) {
                        for (int i = 0; i < endPix && offset < pixels.length; i++) {
                            renderPixelWithSprites(offset++, getHalfScrolledPixel(i), false);
                        }
                    } else {
                        int addr = getScreenAddress();
                        int val =
                                ((boardVideoRead(addr) & 0xFF) << 3)
                                        + ((boardVideoRead(addr + 1) & 0xFF) << 11);

                        for (int i = 0; i < endPix && offset < pixels.length; i++) {
                            renderPixelWithSprites(offset++, inks[halfMap[val++] & 0x1f], false);
                        }
                    }
                } else {
                    int pix = inks[32];
                    for (int i = 0; i < endPix && offset < pixels.length; i++) {
                        renderPixelWithSprites(offset++, pix, true);
                    }
                }
            } catch (Exception e) {
            }
        }
    }

    protected class FullStartRenderer extends Renderer {

        @Override
        public void render() {
            if (pixels == null || mem == null) {
                return;
            }

            try {
                endPix = 16 - (((hPos - HOFFSET) >> 12) & 0x0f);

                if (renderer == borderRenderer) {
                    int pix = inks[16];
                    for (int i = endPix; i < 16 && offset < pixels.length; i++) {
                        if (isBorder != null && offset < isBorder.length) {
                            isBorder[offset] = true;
                        }
                        renderPixelWithSprites(offset++, pix, true);
                    }
                } else if (renderer == defRenderer && fullMap != null) {
                    if ((softScrollX & 0x0f) != 0) {
                        for (int i = endPix; i < 16 && offset < pixels.length; i++) {
                            if (isBorder != null && offset < isBorder.length) {
                                isBorder[offset] = false;
                            }
                            renderPixelWithSprites(offset++, getFullScrolledPixel(i), false);
                        }
                    } else {
                        int addr = getScreenAddress();
                        int val =
                                ((boardVideoRead(addr) & 0xFF) << 4)
                                        + ((boardVideoRead(addr + 1) & 0xFF) << 12)
                                        + endPix;

                        for (int i = endPix; i < 16 && offset < pixels.length; i++) {
                            if (isBorder != null && offset < isBorder.length) {
                                isBorder[offset] = false;
                            }
                            renderPixelWithSprites(offset++, inks[fullMap[val++] & 0x1f], false);
                        }
                    }
                } else {
                    int pix = inks[32];
                    for (int i = endPix; i < 16 && offset < pixels.length; i++) {
                        if (isBorder != null && offset < isBorder.length) {
                            isBorder[offset] = true;
                        }
                        renderPixelWithSprites(offset++, pix, true);
                    }
                }
            } catch (Exception e) {
            }
        }
    }

    protected class FullEndRenderer extends Renderer {

        @Override
        public void render() {
            if (pixels == null || mem == null) {
                return;
            }

            try {
                if (renderer == borderRenderer) {
                    int pix = inks[16];
                    for (int i = 0; i < endPix && offset < pixels.length; i++) {
                        if (isBorder != null && offset < isBorder.length) {
                            isBorder[offset] = true;
                        }
                        renderPixelWithSprites(offset++, pix, true);
                    }
                } else if (renderer == defRenderer && fullMap != null) {
                    if ((softScrollX & 0x0f) != 0) {
                        for (int i = 0; i < endPix && offset < pixels.length; i++) {
                            if (isBorder != null && offset < isBorder.length) {
                                isBorder[offset] = false;
                            }
                            renderPixelWithSprites(offset++, getFullScrolledPixel(i), false);
                        }
                    } else {
                        int addr = getScreenAddress();
                        int val =
                                ((boardVideoRead(addr) & 0xFF) << 4)
                                        + ((boardVideoRead(addr + 1) & 0xFF) << 12);

                        for (int i = 0; i < endPix && offset < pixels.length; i++) {
                            if (isBorder != null && offset < isBorder.length) {
                                isBorder[offset] = false;
                            }
                            renderPixelWithSprites(offset++, inks[fullMap[val++] & 0x1f], false);
                        }
                    }
                } else {
                    int pix = inks[32];
                    for (int i = 0; i < endPix && offset < pixels.length; i++) {
                        if (isBorder != null && offset < isBorder.length) {
                            isBorder[offset] = true;
                        }
                        renderPixelWithSprites(offset++, pix, true);
                    }
                }
            } catch (Exception e) {
            }
        }
    }
}
