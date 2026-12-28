/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the VICII hardware component for Commodore 64.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c64;

import java.awt.*;
import jemu.core.Util;
import jemu.core.device.*;
import jemu.core.renderer.*;

public class VICII extends Renderer {

    public static final boolean DEBUG = false;
    private static final boolean TRACE_RASTER_WRITES =
            Boolean.getBoolean("jemu.c64.vic.traceRasterWrites");

    public static final int[] RGB_VALUES = new int[16];

    public static final int[] PALETTE_VICE = {
        0x000000, 0xFFFFFF, 0x68372B, 0x70A4B2,
        0x6F3D86, 0x588D43, 0x352879, 0xB8C76F,
        0x6F4F25, 0x433900, 0x9A6759, 0x444444,
        0x6C6C6C, 0x9AD284, 0x6C5EB5, 0x959595
    };
    public static final int[] PALETTE_COLODORE = {
        0x000000, 0xFFFFFF, 0x813338, 0x75CEC8,
        0x8E3C97, 0x56AC4D, 0x2E2C9B, 0xEDF171,
        0x8E5029, 0x553800, 0xC46C71, 0x4A4A4A,
        0x7B7B7B, 0xA9FF9F, 0x706DEB, 0xB2B2B2
    };
    public static final int[] PALETTE_PEPTO = {
        0x000000, 0xFFFFFF, 0x813338, 0x75CEC8,
        0x8E3C97, 0x56AC4D, 0x2E2C9B, 0xEDF171,
        0x8E5029, 0x553800, 0xC46C71, 0x4A4A4A,
        0x7B7B7B, 0xA9FF9F, 0x706DEB, 0xB2B2B2
    };
    public static final int[] PALETTE_CCS64 = {
        0x101010, 0xFFFFFF, 0xE04040, 0x60FFFF,
        0xE060E0, 0x40E040, 0x4040E0, 0xFFFF40,
        0xE0A040, 0x9C7448, 0xFFA0A0, 0x545454,
        0x888888, 0xA0FFA0, 0xA0A0FF, 0xC0C0C0
    };
    public static final int[] PALETTE_C64HQ = {
        0x0A0A0A, 0xFFF8FF, 0x851F02, 0x65CDA8,
        0xA73B9F, 0x4DAB19, 0x1A0C92, 0xEBE353,
        0xA94B02, 0x441E00, 0xD28074, 0x464646,
        0x7F7F7F, 0xB8FF6F, 0x7B71DE, 0xB9B9B9
    };
    public static final int[] PALETTE_FRODO = {
        0x000000, 0xFFFFFF, 0xCC0000, 0x00CCCC,
        0xCC00CC, 0x00CC00, 0x0000CC, 0xCCCC00,
        0xCC6600, 0x663300, 0xFF6666, 0x333333,
        0x666666, 0x66FF66, 0x6666FF, 0x999999
    };
    public static final int[] PALETTE_PC64 = {
        0x212121, 0xFFFFFF, 0xB52121, 0x73FFFF,
        0xB521B5, 0x21B521, 0x2121B5, 0xFFFF21,
        0xB57321, 0x944221, 0xFF7373, 0x737373,
        0xB5B5B5, 0x73FF73, 0x7373FF, 0xDEDEDE
    };
    public static final int[] PALETTE_C64S = {
        0x000000, 0xFFFFFF, 0x894036, 0x7ABFC7,
        0x8A46AE, 0x68A941, 0x3E31A2, 0xD0DC71,
        0x905F25, 0x5C4700, 0xBB776D, 0x555555,
        0x808080, 0xAEEA88, 0x7C70DA, 0xABABAB
    };
    public static final int[] PALETTE_GLOBAL = {
        0x070707, 0xFFFEFF, 0x9B2C26, 0x62D3CF,
        0xA437AC, 0x43B333, 0x2924A8, 0xE3E64F,
        0xA56220, 0x643F0D, 0xD67673, 0x4E4E4E,
        0x808080, 0x99F786, 0x7872E8, 0xB2B2B2
    };
    // C64 colour indices mapped to classic CPC inks (no CPC Plus colours).
    // Use the same 0x00/0x66/0xFF RGB levels as GateArray.inkTranslate.
    // Distinct cool substitutes preserve three grey roles without duplicate inks.
    public static final int[] CPC_Table = {
        0x000000, 0xFFFFFF, 0xFF6600, 0x00FFFF, // INK 0, 26, 15, 20
        0x660066, 0x006600, 0x000066, 0xFFFF66, // INK 4, 9, 1, 25
        0x666600, 0x660000, 0xFF6666, 0x006666, // INK 12, 3, 16, 10
        0x666666, 0x66FF00, 0x6666FF, 0x66FFFF // INK 13, 21, 14, 23
    };
    // BASIC INK numbers corresponding to CPC_Table, useful for asset conversion.
    public static final int[] CPC_INK_TABLE = {
        0, 26, 15, 20, 4, 9, 1, 25, 12, 3, 16, 10, 13, 21, 14, 23
    };
    public static final String[] PALETTE_NAMES = {
        "VICE (Default)",
        "Colodore",
        "Pepto",
        "CCS64",
        "C64HQ",
        "Frodo",
        "PC64",
        "C64S Saturated",
        "JEMU Global",
        "CPC_Table"
    };
    public static final int[][] ALL_PALETTES = {
        PALETTE_VICE,
        PALETTE_COLODORE,
        PALETTE_PEPTO,
        PALETTE_CCS64,
        PALETTE_C64HQ,
        PALETTE_FRODO,
        PALETTE_PC64,
        PALETTE_C64S,
        PALETTE_GLOBAL,
        CPC_Table
    };

    private static int CURRENT_PALETTE_INDEX = 8;
    protected int borderColorIndex = 0;

    static {
        System.arraycopy(ALL_PALETTES[CURRENT_PALETTE_INDEX], 0, RGB_VALUES, 0, 16);
    }

    // Register offsets
    public static final int M0X = 0x00, M0Y = 0x01, M1X = 0x02, M1Y = 0x03;
    public static final int M2X = 0x04, M2Y = 0x05, M3X = 0x06, M3Y = 0x07;
    public static final int M4X = 0x08, M4Y = 0x09, M5X = 0x0a, M5Y = 0x0b;
    public static final int M6X = 0x0c, M6Y = 0x0d, M7X = 0x0e, M7Y = 0x0f;
    public static final int MXMSB = 0x10, CONTROL1 = 0x11, RASTER = 0x12;
    public static final int LPX = 0x13, LPY = 0x14, MENABLE = 0x15;
    public static final int CONTROL2 = 0x16, MYEXP = 0x17, MEMPTR = 0x18;
    public static final int INT = 0x19, IENABLE = 0x1a, MPRTY = 0x1b;
    public static final int MMC = 0x1c, MXEXP = 0x1d, MMCOLL = 0x1e;
    public static final int MDCOLL = 0x1f, EC = 0x20, B0C = 0x21;
    public static final int B1C = 0x22, B2C = 0x23, B3C = 0x24;
    public static final int MM0 = 0x25, MM1 = 0x26;
    public static final int M0C = 0x27, M1C = 0x28, M2C = 0x29, M3C = 0x2a;
    public static final int M4C = 0x2b, M5C = 0x2c, M6C = 0x2d, M7C = 0x2e;
    public static final int INT_RASTER = 0x01, INT_MBC = 0x02;
    public static final int INT_MMC = 0x04, INT_LP = 0x08;

    // Unused bits mask per register (from VICE: unused_bits_in_registers)
    protected static final int[] REG_MASKS =
            new int[] {
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0xc0, 0x00,
                0x01, 0x70, 0xf0, 0x00, 0x00, 0x00, 0x00, 0x00,
                0xf0, 0xf0, 0xf0, 0xf0, 0xf0, 0xf0, 0xf0, 0xf0,
                0xf0, 0xf0, 0xf0, 0xf0, 0xf0, 0xf0, 0xf0, 0xf0,
                0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff,
                0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff
            };

    // PAL timing constants
    public static final int CYCLES_PER_LINE = 63;
    public static final int LINES_PER_FRAME = 312;
    public static final int FIRST_DISP_LINE = 16;
    public static final int LAST_DISP_LINE = 288;

    // First/Last DMA lines (bad-line range) - from VICE vicii-timing.h
    public static final int FIRST_DMA_LINE = 0x30;
    public static final int LAST_DMA_LINE = 0xf7;

    // Vertical border thresholds - from VICE vicii-timing.h
    // 25-row: start=0x33, stop=0xfb
    // 24-row: start=0x37, stop=0xf7
    public static final int ROW25_START = 0x33;
    public static final int ROW25_STOP = 0xfb;
    public static final int ROW24_START = 0x37;
    public static final int ROW24_STOP = 0xf7;

    public static final Dimension DISPLAY_SIZE =
            new Dimension(384, LAST_DISP_LINE - FIRST_DISP_LINE);

    // -----------------------------------------------------------------------
    // Memory / palette state
    // -----------------------------------------------------------------------
    protected byte[] mem;
    protected byte[] characterRom;
    protected int[] pmem = new int[0x400];
    protected int[] regs = new int[0x40];

    // palettes[mode][colorIndex] – background colour lookup per mode
    // mode0=Text, mode1=MCText, mode2=Bitmap, mode3=MCBitmap, mode4=ECM
    protected int[][] palettes =
            new int[][] {
                {0, 1, 2, 3}, {0, 1, 2, 3}, {0, 1, 2, 3}, {0, 1, 2, 3},
                {0, 1, 2, 3}, {0, 0, 0, 0}, {0, 0, 0, 0}, {0, 0, 0, 0}
            };

    // -----------------------------------------------------------------------
    // Sprite state
    // -----------------------------------------------------------------------
    protected Sprite[] sprite = new Sprite[8];
    protected int spriteEnable = 0;
    protected int spritePriority = 0;
    protected int spriteMulticolor = 0;
    protected int spriteExpandX = 0;
    protected int spriteExpandY = 0;
    protected int spriteMulticolor0 = 0;
    protected int spriteMulticolor1 = 0;

    // Per-line sprite rendering buffers
    protected int[] spriteLineBuf = new int[512]; // colour index, -1=transparent
    protected int[] spriteMaskBuf = new int[512]; // bitmask of sprites occupying pixel
    protected boolean[] fgPixelBuf = new boolean[512];
    protected boolean[] borderBuf = new boolean[512];
    // Unresolved idle-background pixels in the PAL 6569 colour pipeline.
    protected int idleColorPendingMask, idleColorPendingStart;

    // -----------------------------------------------------------------------
    // Video-mode state
    // -----------------------------------------------------------------------
    protected int mode;
    protected int yscrl;
    protected int xscrl;
    protected boolean den;
    protected boolean csel;
    protected boolean rsel;
    protected int rasterInt = 0;
    private boolean rasterCompareMatched;
    protected int borderPixel;

    // Vertical border thresholds (updated when rsel changes)
    protected int vBorderStart = ROW25_STOP; // 0xfb  – line where vBorder opens
    protected int vBorderEnd = ROW25_START; // 0x33  – line where vBorder closes

    // Horizontal border cycle thresholds
    protected int hBorderStart = 55;
    protected int hBorderEnd = 24;

    // -----------------------------------------------------------------------
    // Interrupt / event wiring
    // -----------------------------------------------------------------------
    protected Device interruptDevice;
    protected int interruptMask;
    protected Device eventDevice;
    protected int baLowEvent;
    protected int baHighEvent;
    protected boolean vicIRQAsserted = false;

    // -----------------------------------------------------------------------
    // Computer / frame event
    // -----------------------------------------------------------------------
    protected Computer computer;
    protected int frameEvent;

    // -----------------------------------------------------------------------
    // Raster / cycle counters
    // -----------------------------------------------------------------------
    protected int offset = 0;
    protected int raster = 0;
    protected int cycle = 0;
    protected int drawCycle = 0;

    // -----------------------------------------------------------------------
    // VIC memory addressing
    // -----------------------------------------------------------------------
    protected int vicBank;
    protected int videoMatrix;
    protected int charBase;
    protected int bitmapBase;
    protected int base;
    protected int textBase;
    protected int gfxBase;

    // -----------------------------------------------------------------------
    // Display / border flags
    // -----------------------------------------------------------------------
    protected boolean vBorder = true;
    protected boolean border = false;
    protected boolean displaying = false;
    protected boolean idleState = true;
    protected boolean allowBadLines = false;
    protected boolean ba = false;

    // -----------------------------------------------------------------------
    // Pixel data latches
    // -----------------------------------------------------------------------
    protected int data;
    protected int nextData;
    protected int cData;
    protected int nextCData;
    protected int palData;
    protected int nextPal;
    protected int nextAddrText;
    protected int nextAddrGfx;
    // One-based final idle cycle after a PHI2 D011 write; zero means none.
    protected int lateBadlineIdleCycle;
    protected int nextAddrECM;

    // -----------------------------------------------------------------------
    // Video-matrix line buffers (filled on bad lines)
    // -----------------------------------------------------------------------
    protected int[] cdata = new int[40]; // character data (pre-shifted by 3)
    protected int[] pdata = new int[40]; // colour-RAM data

    // -----------------------------------------------------------------------
    // Video counters (VC, VCBASE, RC, VMLI)
    // -----------------------------------------------------------------------
    protected int vmli;
    protected int vc;
    protected int vcbase;
    protected int rc;
    protected boolean badLine;

    // Idle fetch address
    protected int idleAddr = 0x3fff;

    // -----------------------------------------------------------------------
    // Mode maps – static lookup tables [mode][byteValue][pixel]
    // -----------------------------------------------------------------------
    protected byte[][] modeMap;
    protected byte[][] modeMapMC;
    protected int[] pal;
    protected byte[] pixelMap;

    // VICE-style display pipeline.  The VIC-II fetches graphics bytes in
    // Phi1, matrix/color bytes in Phi2, then the draw side sees those values
    // through a two-cycle pipeline and an 8-bit shift register.
    protected int gbuf;
    protected int gbufPipe0, gbufPipe1;
    protected int vbufPipe0, vbufPipe1;
    protected int cbufPipe0, cbufPipe1;
    protected int gbufReg, vbufReg, cbufReg;
    protected int xscrollPipe;
    protected int vmode11Pipe, vmode16Pipe, vmode16Pipe2;
    protected boolean gbufMcFlop;
    protected int dmli;

    // -----------------------------------------------------------------------
    // Light pen / DEN latch
    // -----------------------------------------------------------------------
    protected boolean lpTriggered = false;
    protected boolean denLatch = false;

    // -----------------------------------------------------------------------
    // Active sprites bitmask (for BA line)
    // -----------------------------------------------------------------------
    protected int activeSprites = 0;
    protected final VICIIDeniseTiming deniseTiming = new VICIIDeniseTiming();

    // -----------------------------------------------------------------------
    // Renderers
    // -----------------------------------------------------------------------
    protected NullRenderer renderNull = new NullRenderer();
    protected BorderRenderer renderBorder = new BorderRenderer();
    protected ViceGraphicsRenderer renderVice = new ViceGraphicsRenderer();
    protected TextRenderer renderText = new TextRenderer();
    protected MCTextRenderer renderMCText = new MCTextRenderer();
    protected GraphicsRenderer renderGfx = new GraphicsRenderer();
    protected MCGraphicsRenderer renderMCGfx = new MCGraphicsRenderer();
    protected ECMRenderer renderECM = new ECMRenderer();
    protected ECMMCRenderer renderECMMC = new ECMMCRenderer();
    protected ECMBMMRenderer renderECMBMM = new ECMBMMRenderer();
    protected ECMMCBitmapRenderer renderECMBMMMC = new ECMMCBitmapRenderer();
    protected InvalidRenderer renderInvalid = new InvalidRenderer();

    protected CycleRenderer renderer = renderNull;
    protected CycleRenderer renderNormal = renderText;

    // -----------------------------------------------------------------------
    // Data fetchers
    // -----------------------------------------------------------------------
    protected DataFetcher[] line0Fetch = new DataFetcher[CYCLES_PER_LINE];
    protected DataFetcher[] nullFetch = new DataFetcher[CYCLES_PER_LINE];
    protected DataFetcher[] idleFetch = new DataFetcher[CYCLES_PER_LINE];
    protected DataFetcher[] displayFetch = new DataFetcher[CYCLES_PER_LINE];
    protected DataFetcher[] badLineFetch = new DataFetcher[CYCLES_PER_LINE];
    protected DataFetcher[][] allFetchers = {
        line0Fetch, nullFetch, idleFetch, displayFetch, badLineFetch
    };
    protected DataFetcher[] fetcher = line0Fetch;

    // -----------------------------------------------------------------------
    // Static mode-map tables
    // -----------------------------------------------------------------------
    protected static final byte[][][] MODE_MAPS = new byte[8][256][8];

    static {
        // Mode 0/1/2/4 – standard hires: 1 bit per pixel
        for (int i = 0; i < 256; i++) {
            for (int pix = 0; pix < 8; pix++) {
                MODE_MAPS[0][i][pix] = (byte) ((i >> (7 - pix)) & 0x01);
            }
        }
        MODE_MAPS[1] = MODE_MAPS[0];
        MODE_MAPS[2] = MODE_MAPS[0];
        MODE_MAPS[4] = MODE_MAPS[0];

        // Mode 3 – multicolour: 2 bits per pixel (pairs share colour index)
        for (int i = 0; i < 256; i++) {
            for (int pix = 0; pix < 8; pix++) {
                // Each pair of pixels carries the same 2-bit colour index.
                // Pixel pair 0-1 -> bits 7-6, pair 2-3 -> bits 5-4, etc.
                MODE_MAPS[3][i][pix] = (byte) ((i >> (6 - (pix & ~1))) & 0x03);
            }
        }

        // Modes 5/6/7 – invalid: always 0 (black)
        for (int i = 0; i < 256; i++) {
            for (int pix = 0; pix < 8; pix++) {
                MODE_MAPS[5][i][pix] = 0;
                MODE_MAPS[6][i][pix] = 0;
                MODE_MAPS[7][i][pix] = 0;
            }
        }
    }

    // -----------------------------------------------------------------------
    // Overlay message support
    // -----------------------------------------------------------------------
    private int overlayAlpha = 255;

    // -----------------------------------------------------------------------
    // Constructor
    // -----------------------------------------------------------------------
    public VICII(Computer computer, int frameEvent) {
        super("VIC II");
        this.computer = computer;
        this.frameEvent = frameEvent;

        for (int i = 0; i < 8; i++) {
            sprite[i] = new Sprite(i);
        }

        int last = allFetchers.length - 1;
        NullFetcher fn = new NullFetcher();
        IdleFetcher fi = new IdleFetcher();

        for (int i = 0; i < CYCLES_PER_LINE; i++) {
            setFetchers(i, 0, 1, fn);
            setFetchers(i, 2, last, fi);
        }

        DisplayFetcher fd = new DisplayFetcher();
        BadLineFetcher fb = new BadLineFetcher();
        for (int i = 16; i < 54; i++) {
            displayFetch[i] = fd;
            badLineFetch[i] = fb;
        }

        // Sprite fetchers – starting at cycle CYCLES_PER_LINE-6 = 57
        int index = CYCLES_PER_LINE - 6;
        for (int i = 0; i < 8; i++) {
            SpriteFetcher0 fs0 = new SpriteFetcher0();
            SpriteFetcher1 fs1 = new SpriteFetcher1();
            fs0.spriteNum = fs1.spriteNum = i;
            fs0.baMask = (1 << (i + 2)) & 0xff;
            fs1.baMask = (3 << (i + 1)) & 0xff;
            setFetchers(index++, 0, last, fs0);
            setFetchers(index, 0, last, fs1);
            index = (index == CYCLES_PER_LINE - 1) ? 0 : index + 1;
        }

        setFetchers(0, 1, last, new Cycle0Fetcher());
        line0Fetch[1] = new Line0Cycle1Fetcher();
        setFetchers(11, 2, last, new Cycle11Fetcher());
        setFetchers(14, 2, last, new Cycle14Fetcher());
        setFetchers(15, 2, last, new Cycle15Fetcher());

        idleFetch[54] = new Cycle54Fetcher(idleFetch[53]);
        displayFetch[54] = new Cycle54Fetcher(displayFetch[53]);
        badLineFetch[54] = new Cycle54Fetcher(badLineFetch[53]);

        setFetchers(55, 2, last, new Cycle55Fetcher());
        setFetchers(58, 2, last, new Cycle58Fetcher());
        setFetchers(59, 2, last, new Cycle59Fetcher());
        setFetchers(CYCLES_PER_LINE - 1, 0, last, new LastCycleFetcher());

        reset();
    }

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------
    protected void setFetchers(int index, int start, int end, DataFetcher fetcher) {
        for (int i = start; i <= end; i++) {
            allFetchers[i][index] = fetcher;
        }
    }

    // -----------------------------------------------------------------------
    // Palette management
    // -----------------------------------------------------------------------
    public void setPalette(int paletteIndex) {
        if (paletteIndex >= 0 && paletteIndex < ALL_PALETTES.length) {
            CURRENT_PALETTE_INDEX = paletteIndex;
            System.arraycopy(ALL_PALETTES[paletteIndex], 0, RGB_VALUES, 0, 16);
            borderPixel = RGB_VALUES[borderColorIndex];
        }
    }

    public void setNextPalette() {
        CURRENT_PALETTE_INDEX = (CURRENT_PALETTE_INDEX + 1) % ALL_PALETTES.length;
        System.out.println("Palette set to " + PALETTE_NAMES[CURRENT_PALETTE_INDEX]);
        System.arraycopy(ALL_PALETTES[CURRENT_PALETTE_INDEX], 0, RGB_VALUES, 0, 16);
        borderPixel = RGB_VALUES[borderColorIndex];
    }

    public int getCurrentPaletteIndex() {
        return CURRENT_PALETTE_INDEX;
    }

    public int getBorderColorRGB() {
        return RGB_VALUES[borderColorIndex];
    }

    public String getCurrentPaletteName() {
        return PALETTE_NAMES[CURRENT_PALETTE_INDEX];
    }

    public int getVicBank() {
        return vicBank;
    }

    public void nextPalette() {
        setPalette((CURRENT_PALETTE_INDEX + 1) % ALL_PALETTES.length);
    }

    public void previousPalette() {
        setPalette((CURRENT_PALETTE_INDEX - 1 + ALL_PALETTES.length) % ALL_PALETTES.length);
    }

    // -----------------------------------------------------------------------
    // Reset
    // -----------------------------------------------------------------------
    @Override
    public void reset() {
        idleColorPendingMask = idleColorPendingStart = 0;
        super.reset();
        for (int i = 0; i < regs.length; i++) {
            regs[i] = 0;
        }

        borderColorIndex = 0;
        borderPixel = RGB_VALUES[0];
        cycle = raster = offset = rasterInt = 0;
        rasterCompareMatched = false;
        renderer = renderNull;
        mode = 1;
        setMode(0);

        vicBank = 0;
        videoMatrix = 0x0400;
        charBase = 0x1000;
        bitmapBase = 0x0000;

        spriteEnable = spritePriority = spriteMulticolor = 0;
        spriteExpandX = spriteExpandY = 0;
        spriteMulticolor0 = spriteMulticolor1 = 0;

        lpTriggered = false;
        vicIRQAsserted = false;
        ba = false;
        displaying = false;
        idleState = true;
        lateBadlineIdleCycle = 0;
        allowBadLines = false;
        denLatch = false;
        badLine = false;
        vBorder = true;
        border = false;
        activeSprites = 0;
        gbuf = gbufPipe0 = gbufPipe1 = 0;
        vbufPipe0 = vbufPipe1 = cbufPipe0 = cbufPipe1 = 0;
        gbufReg = vbufReg = cbufReg = 0;
        xscrollPipe = vmode11Pipe = vmode16Pipe = vmode16Pipe2 = 0;
        gbufMcFlop = false;
        dmli = 0;

        // Initialise border thresholds for 25-row mode (default rsel=true)
        rsel = true;
        vBorderStart = ROW25_STOP;
        vBorderEnd = ROW25_START;

        for (Sprite s : sprite) {
            s.reset();
        }
    }

    // -----------------------------------------------------------------------
    // Wiring
    // -----------------------------------------------------------------------
    public void setInterruptDevice(Device device, int mask) {
        interruptDevice = device;
        interruptMask = mask;
    }

    public void setEventDevice(Device device, int baLow, int baHigh) {
        eventDevice = device;
        baLowEvent = baLow;
        baHighEvent = baHigh;
    }

    public Dimension getDisplaySize(boolean large) {
        return DISPLAY_SIZE;
    }

    public void setMemory(byte[] value) {
        mem = value;
    }

    public void setCharacterRom(byte[] value) {
        characterRom = value;
    }

    public void setBank(int value) {
        value &= 0xc000;
        vicBank = value;
        base = (base & 0x3fff) | value;
        textBase = (textBase & 0x3fff) | value;
        gfxBase = (gfxBase & 0x3fff) | value;
        idleAddr = 0x3fff | value;
    }

    // -----------------------------------------------------------------------
    // IRQ
    // -----------------------------------------------------------------------
    protected void checkRasterIRQ() {
        // Like VICE viciisc, trigger on the comparator's rising edge, not
        // on every test of an equal line. Acknowledging D019 does not reset
        // this latch; changing D011/D012 away from the beam position does.
        boolean matched = raster == rasterInt;
        if (matched && !rasterCompareMatched) {
            setInterrupt(INT_RASTER);
        }
        rasterCompareMatched = matched;
    }

    @Override
    public final void setInterrupt(int mask) {
        regs[INT] |= (mask & 0x0F);
        updateIRQLine();
    }

    @Override
    public final void clearInterrupt(int mask) {
        regs[INT] &= ~(mask & 0x0F);
        updateIRQLine();
    }

    private void updateIRQLine() {
        boolean shouldAssert = (regs[INT] & regs[IENABLE] & 0x0F) != 0;
        if (shouldAssert) {
            regs[INT] |= 0x80;
            if (!vicIRQAsserted && interruptDevice != null) {
                vicIRQAsserted = true;
                interruptDevice.setInterrupt(interruptMask);
            }
        } else {
            regs[INT] &= 0x7F;
            if (vicIRQAsserted && interruptDevice != null) {
                vicIRQAsserted = false;
                interruptDevice.clearInterrupt(interruptMask);
            }
        }
    }

    // -----------------------------------------------------------------------
    // Sprite register helpers
    // -----------------------------------------------------------------------
    protected void setSpriteXHi(int value) {
        for (int i = 0; i < 8; i++) {
            sprite[i].setXHi((value >> i) & 1);
        }
    }

    protected void setSpriteEnable(int value) {
        spriteEnable = value;
    }

    protected void setSpriteExpandY(int value) {
        spriteExpandY = value;
        for (int i = 0; i < 8; i++) {
            Sprite s = sprite[i];
            s.yExpand = ((value >> i) & 1) != 0;
            if (!s.yExpand && !s.yExpandFF) {
                // NMOS VIC sprite crunch when expansion is cleared just
                // before the cycle-16 MCBASE update (VICE viciisc).
                if (cycle == 14) {
                    s.mc = (0x2a & (s.mcBase & s.mc)) | (0x15 & (s.mcBase | s.mc));
                }
                s.yExpandFF = true;
            }
        }
    }

    protected void setSpriteExpandX(int value) {
        spriteExpandX = value;
        for (int i = 0; i < 8; i++) {
            sprite[i].xExpand = ((value >> i) & 1) != 0;
        }
    }

    protected void setSpritePriority(int value) {
        spritePriority = value;
    }

    protected void setSpriteMulticolor(int value) {
        spriteMulticolor = value;
    }

    // -----------------------------------------------------------------------
    // Light pen
    // -----------------------------------------------------------------------
    public void triggerLightPen() {
        if (!lpTriggered) {
            lpTriggered = true;
            regs[LPX] = (cycle * 8 + xscrl) / 2;
            regs[LPY] = raster & 0xff;
            setInterrupt(INT_LP);
        }
    }

    protected void resetLightPen() {
        lpTriggered = false;
    }

    // -----------------------------------------------------------------------
    // Video mode
    // -----------------------------------------------------------------------
    int lastMode = -1;

    protected void setMode(int value) {
        if (mode != value) {
            mode = value;
            modeMap = MODE_MAPS[mode];

            if (mode == 1) {
                modeMapMC = MODE_MAPS[3];
            } else if (mode == 5) {
                modeMapMC = MODE_MAPS[7];
            }

            pal = palettes[mode < palettes.length ? mode : 0];

            // ECM sets bit 6 of the character address to 0
            if ((mode & 0x04) != 0) {
                idleAddr &= 0xf9ff;
            } else {
                idleAddr |= 0x3fff;
            }

            boolean update = (renderer == renderNormal);
            if (mode != lastMode && DEBUG) {
                System.out.println("MODE :" + mode);
                lastMode = mode;
            }
            switch (mode) {
                case 0:
                    renderNormal = renderText;
                    break;
                case 1:
                    renderNormal = renderMCText;
                    break;
                case 2:
                    renderNormal = renderGfx;
                    break;
                case 3:
                    renderNormal = renderMCGfx;
                    break;
                case 4:
                    renderNormal = renderECM;
                    break;
                case 5:
                    renderNormal = renderECMMC;
                    break;
                case 6:
                    renderNormal = renderECMBMM;
                    break;
                case 7:
                    renderNormal = renderECMBMMMC;
                    break;
                default:
                    renderNormal = renderInvalid;
                    break;
            }
            if (update) {
                renderer = renderNormal;
            }
        }
    }

    // -----------------------------------------------------------------------
    // VIC memory read (with character-ROM overlay)
    // -----------------------------------------------------------------------
    private transient volatile java.util.function.IntConsumer[] boardAccessObservers =
            new java.util.function.IntConsumer[0];

    public synchronized void addBoardAccessObserver(java.util.function.IntConsumer observer) {
        java.util.function.IntConsumer[] next =
                java.util.Arrays.copyOf(boardAccessObservers, boardAccessObservers.length + 1);
        next[next.length - 1] = observer;
        boardAccessObservers = next;
    }

    public synchronized void removeBoardAccessObserver(java.util.function.IntConsumer observer) {
        java.util.List<java.util.function.IntConsumer> next =
                new java.util.ArrayList<java.util.function.IntConsumer>(
                        java.util.Arrays.asList(boardAccessObservers));
        next.remove(observer);
        boardAccessObservers = next.toArray(new java.util.function.IntConsumer[next.size()]);
    }
    /** Separate PHI2 matrix source on machines such as the CBM P500. */
    protected int readVideoMatrixByte(int addr) {
        return readVicByte(addr);
    }

    protected int readVicByte(int addr) {
        int bankAddr = addr & 0x3fff;
        int fullAddr = vicBank | bankAddr;
        if (jemu.core.device.BoardTelemetry.ENABLED)
            for (java.util.function.IntConsumer observer : boardAccessObservers)
                observer.accept(fullAddr);
        // Character ROM appears at $1000-$1FFF in banks 0 and 2
        if ((vicBank == 0x0000 || vicBank == 0x8000) && bankAddr >= 0x1000 && bankAddr < 0x2000) {
            if (characterRom != null && characterRom.length > 0) {
                return characterRom[bankAddr & 0x0fff] & 0xff;
            }
            return mem[0x10000 + (bankAddr & 0x0fff)] & 0xff;
        }
        return mem[fullAddr] & 0xff;
    }

    protected int graphicsFetchAddress() {
        int a;
        if ((mode & 0x02) != 0) {
            a = (vc << 3) | bitmapBase | rc;
        } else {
            int ch = (vmli >= 0 && vmli < cdata.length) ? (cdata[vmli] >>> 3) : 0;
            a = (ch << 3) | charBase | rc;
        }
        if ((mode & 0x04) != 0) {
            a &= 0x39ff;
        }
        return vicBank | (a & 0x3fff);
    }

    protected int idleGraphicsAddress() {
        return vicBank | (((mode & 0x04) != 0) ? 0x39ff : 0x3fff);
    }

    protected void fetchGraphicsData() {
        if (idleState) {
            gbuf = nextData = readVicByte(idleGraphicsAddress());
            nextPal = nextCData = 0;
            return;
        }

        int idx = vmli;
        int charByte = (idx >= 0 && idx < cdata.length) ? (cdata[idx] >>> 3) : 0;
        nextPal = (idx >= 0 && idx < pdata.length) ? pdata[idx] : 0;
        nextCData = (idx >= 0 && idx < cdata.length) ? cdata[idx] : 0;
        nextAddrText = vicBank | ((charBase | (charByte << 3) | rc) & 0x3fff);
        nextAddrECM = vicBank | ((charBase | ((charByte & 0x3f) << 3) | rc) & 0x3fff);
        nextAddrGfx = vicBank | ((bitmapBase | (vc << 3) | rc) & 0x3fff);
        gbuf = nextData = readVicByte(graphicsFetchAddress());
        vmli = (vmli + 1) & 0x3f;
        vc = (vc + 1) & 0x3ff;
    }

    protected void fetchMatrixData() {
        int idx = vmli;
        if (idx >= 0 && idx < cdata.length) {
            cdata[idx] = (readVideoMatrixByte(vicBank | videoMatrix | vc) & 0xff) << 3;
            pdata[idx] = pmem[vc & 0x3ff] & 0x0f;
        }
    }

    protected void latchDisplayAddresses() {
        nextAddrText = vicBank | ((nextCData | charBase | rc) & 0x3fff);
        nextAddrGfx = vicBank | ((vc << 3) | bitmapBase | rc);
        nextAddrECM = vicBank | (((nextCData & 0x01f8) | charBase | rc) & 0x3fff);
    }

    // -----------------------------------------------------------------------
    // Register write
    // -----------------------------------------------------------------------
    @Override
    public void writePort(int port, int value) {
        port &= 0x3f;
        if (TRACE_RASTER_WRITES
                && (port == CONTROL1
                        || port == CONTROL2
                        || port == MEMPTR
                        || port == EC
                        || port == B0C)) {
            System.out.printf(
                    "[VIC] L%03d C%02d $D%03X <= $%02X%n",
                    raster, cycle, 0x000 + port, value & 0xff);
        }
        if (port != 0x19) {
            regs[port] = value = value & ~REG_MASKS[port];
        }

        if (port < 0x10) {
            if ((port & 0x01) == 0) {
                sprite[port >> 1].setXLo(value);
            } else {
                sprite[port >> 1].y = value;
            }
        } else {
            switch (port) {
                case 0x10:
                    setSpriteXHi(value);
                    break;

                case 0x11:
                    {
                        int oldYscrl = yscrl;
                        boolean oldAllowBadLines = allowBadLines;

                        setMode((mode & 0x01) | ((value & 0x60) >> 4));
                        yscrl = value & 0x07;
                        den = (value & 0x10) != 0;

                        // VICE latches bad-line permission when DEN is set on the
                        // first DMA line; later $D011 splits only change y-scroll.
                        if (den && raster == FIRST_DMA_LINE) {
                            denLatch = true;
                            allowBadLines = true;
                        }

                        // rsel change updates vertical border thresholds
                        if (rsel != ((value & 0x08) != 0)) {
                            rsel = (value & 0x08) != 0;
                            vBorderStart = rsel ? ROW25_STOP : ROW24_STOP;
                            vBorderEnd = rsel ? ROW25_START : ROW24_START;
                        }

                        rasterInt = (rasterInt & 0xff) | ((value & 0x80) << 1);

                        updateBadLineAfterControl1Write(oldYscrl, oldAllowBadLines);

                        if (!border && renderer != renderBorder && renderer != renderNull) {
                            renderer = renderNormal;
                        }
                        break;
                    }

                case 0x12:
                    rasterInt = (rasterInt & 0x100) | value;
                    break;

                case 0x15:
                    setSpriteEnable(value);
                    break;

                case 0x16:
                    {
                        boolean oldCsel = csel;
                        setMode((mode & 0x06) | ((value & 0x10) >> 4));
                        xscrl = value & 0x07;
                        csel = (value & 0x08) != 0;
                        // hBorderStart: 55 for 40-col, 54 for 38-col (csel=false)
                        hBorderStart = csel ? 55 : 54;
                        if (cycle == 55 && oldCsel && !csel) {
                            border = false;
                        }
                        if (!border && renderer != renderBorder && renderer != renderNull) {
                            renderer = renderNormal;
                        }
                        break;
                    }

                case 0x17:
                    setSpriteExpandY(value);
                    break;

                case 0x18:
                    videoMatrix = (value & 0xf0) << 6;
                    charBase = (value & 0x0e) << 10;
                    bitmapBase = (value & 0x08) << 10;
                    base = vicBank | videoMatrix;
                    textBase = vicBank | charBase;
                    gfxBase = vicBank | bitmapBase;
                    break;

                case 0x19:
                    // Writing to $D019 clears the bits (ACK)
                    clearInterrupt(value & 0x0F);
                    break;

                case 0x1a:
                    regs[IENABLE] = value & 0x0f;
                    updateIRQLine();
                    break;

                case 0x1b:
                    setSpritePriority(value);
                    break;
                case 0x1c:
                    setSpriteMulticolor(value);
                    break;
                case 0x1d:
                    setSpriteExpandX(value);
                    break;

                case 0x20:
                    borderColorIndex = value & 0x0f;
                    borderPixel = RGB_VALUES[borderColorIndex];
                    break;

                    // Background colours – update palette tables
                case 0x21:
                    for (int i = 1; i < 8; i++) {
                        if ((idleColorPendingMask & (1 << i)) != 0
                                && pixels != null
                                && idleColorPendingStart + i < pixels.length) {
                            pixels[idleColorPendingStart + i] = RGB_VALUES[value & 0x0f];
                        }
                    }
                    palettes[0][0] =
                            palettes[1][0] =
                                    palettes[2][0] = palettes[3][0] = palettes[4][0] = value & 0x0f;
                    break;
                case 0x22:
                    palettes[1][1] = palettes[4][1] = value & 0x0f;
                    break;
                case 0x23:
                    palettes[1][2] = palettes[3][1] = palettes[4][2] = value & 0x0f;
                    break;
                case 0x24:
                    palettes[4][3] = value & 0x0f;
                    break;

                case 0x25:
                    spriteMulticolor0 = value & 0x0f;
                    break;
                case 0x26:
                    spriteMulticolor1 = value & 0x0f;
                    break;

                case 0x27:
                case 0x28:
                case 0x29:
                case 0x2a:
                case 0x2b:
                case 0x2c:
                case 0x2d:
                case 0x2e:
                    sprite[port - 0x27].color = value & 0x0f;
                    break;
            }
        }
    }

    // -----------------------------------------------------------------------
    // Register read
    // -----------------------------------------------------------------------
    @Override
    public int readPort(int port) {
        port &= 0x3f;
        switch (port) {
            case 0x11:
                // Bit 7 = raster bit 8
                return (regs[0x11] & 0x7f) | ((raster >> 1) & 0x80);
            case 0x12:
                return raster & 0xff;
            case 0x16:
                // Bits 7-6 always 1 (unused)
                return regs[0x16] | 0xc0;
            case 0x18:
                // Bit 0 always 1
                return regs[0x18] | 0x01;
            case 0x19:
                // IRQ register: upper nibble bits 6-4 always 0x70 when no IRQ pending
                return regs[0x19] | 0x70;
            case 0x1a:
                // Upper nibble always 1
                return regs[0x1a] | 0xf0;
            case 0x1e:
                {
                    int v = regs[0x1e];
                    regs[0x1e] = 0;
                    return v;
                }
            case 0x1f:
                {
                    int v = regs[0x1f];
                    regs[0x1f] = 0;
                    return v;
                }
        }
        return regs[port] | REG_MASKS[port];
    }

    // -----------------------------------------------------------------------
    // Colour RAM
    // -----------------------------------------------------------------------
    @Override
    public int writeByte(int address, int value) {
        pmem[address & 0x3ff] = value & 0x0f;
        return value & 0xff;
    }

    @Override
    public int readByte(int address) {
        return pmem[address & 0x3ff];
    }

    // -----------------------------------------------------------------------
    // Cycle execution
    // -----------------------------------------------------------------------
    @Override
    public void cycle() {
        int currentCycle = cycle;
        // The comparison also runs between line boundaries, so writes to
        // either raster compare register can generate an IRQ mid-line.
        checkRasterIRQ();
        // A badline enters display state as soon as the Y-scroll comparison
        // matches, even when D011 cancels it before matrix DMA begins.
        // Waiting until cycle 11 loses this latch in line-crunch effects.
        if (allowBadLines
                && raster >= FIRST_DMA_LINE
                && raster <= LAST_DMA_LINE
                && (raster & 7) == yscrl) {
            badLine = true;
            idleState = false;
            displaying = true;
            fetcher = badLineFetch;
        }
        drawCycle = currentCycle;
        clockSpriteSequencer(currentCycle);
        applyDeniseBusArbitration(currentCycle);
        boolean narrowLeftEdge = currentCycle == 15 && border && !csel;
        boolean narrowRightEdge = currentCycle == 53 && !csel;
        if (lateBadlineIdleCycle != 0 && currentCycle + 1 <= lateBadlineIdleCycle) {
            // D011 is written on PHI2. This cycle's PHI1 graphics fetch has
            // already seen idle state. The next PHI1 still precedes the first
            // check_badline that sees this write (VICE d011_store only stores
            // the register). Neither access may advance VC/VMLI yet.
            if (currentCycle + 1 == lateBadlineIdleCycle) {
                lateBadlineIdleCycle = 0;
            }
            boolean active = displaying;
            displaying = false;
            idleFetch[currentCycle].fetch();
            displaying = active;
        } else {
            fetcher[currentCycle].fetch();
        }
        int pixelStart = offset;
        idleColorPendingMask = 0;
        if (renderer != renderNull && (currentCycle < 15 || currentCycle > 54)) {
            renderSidePixels();
        } else {
            renderer.render();
        }
        // 38-column mode hides 7 pixels on the left and 9 on the right.
        // Keep drawing/fetching underneath, but mask these pixels before
        // sprite composition, just like the main border flip-flop does.
        if (offset > pixelStart && (narrowLeftEdge || narrowRightEdge)) {
            int lineBase = (raster - FIRST_DISP_LINE) * DISPLAY_SIZE.width;
            int from = narrowLeftEdge ? pixelStart : offset - 1;
            int to = narrowLeftEdge ? Math.min(offset, pixelStart + 7) : offset;
            for (int p = from; p < to; p++) {
                pixels[p] = borderPixel;
                markBorderPixel(p - lineBase);
            }
        }
        if (narrowRightEdge) {
            border = true;
        }
        // Compose only pixels emitted in this cycle. Register writes must not
        // recolour or reposition pixels that have already left the VIC.
        if (offset > pixelStart && raster >= FIRST_DISP_LINE && raster < LAST_DISP_LINE) {
            int lineBase = (raster - FIRST_DISP_LINE) * DISPLAY_SIZE.width;
            renderSprites(pixelStart - lineBase, offset - lineBase);
            // The 6569 resolves colours one pixel ahead in its delayed
            // eight-pixel output buffer (viciisc draw_colors_6569). Pixel 0
            // is already resolved; pixels 1..7 can still see a D021 write.
            // Track only idle background here, never foreground or sprites.
            if (idleState || !displaying) {
                idleColorPendingStart = pixelStart;
                for (int i = 0; i < Math.min(8, offset - pixelStart); i++) {
                    int x = pixelStart - lineBase + i;
                    if (x >= 0
                            && x < DISPLAY_SIZE.width
                            && !borderBuf[x]
                            && !fgPixelBuf[x]
                            && spriteMaskBuf[x] == 0) idleColorPendingMask |= 1 << i;
                }
            }
        }
        // Prepare the next cycle's control phases BEFORE its CPU bus access.
        // In viciisc these run at Phi1/start of Phi2. Doing them at the top
        // of this method is too late: MC6502 has already performed the read
        // or write for that cycle. In particular a new sprite DMA must hold
        // the first read, and MCBASE must be sampled before a D017 store.
        prepareSpriteCycle(cycle);
        applyDeniseBusArbitration(cycle);
    }

    protected void applyDeniseBusArbitration(int vicCycle) {
        boolean bgStealsBus = badLine && deniseTiming.isBadlineBaCycle(vicCycle);
        boolean spriteStealsBus = (activeSprites & deniseTiming.getSpriteBaMask(vicCycle)) != 0;
        if (bgStealsBus || spriteStealsBus) {
            setBA();
        } else {
            clearBA();
        }
    }

    /**
     * D011 writes can create or remove a badline mid-raster. Denise recomputes this from the
     * current y-scroll/allow-badlines state; the old JEMU path only ever forced badlines on, which
     * causes vertical scroll jumps.
     */
    protected void updateBadLineAfterControl1Write(int oldYscrl, boolean oldAllowBadLines) {
        if (raster < FIRST_DMA_LINE || raster > LAST_DMA_LINE) {
            return;
        }

        boolean wasBadLine = oldAllowBadLines && (raster & 0x07) == oldYscrl;
        boolean nowBadLine = allowBadLines && (raster & 0x07) == yscrl;

        if (wasBadLine && !nowBadLine) {
            lineBecomesGoodAfterD011();
        } else if (!wasBadLine && nowBadLine) {
            lineBecomesBadAfterD011();
        }
    }

    private void lineBecomesGoodAfterD011() {
        // The badline condition is evaluated continuously, not latched at
        // the start of matrix DMA (VICE viciisc check_badline). Cancelling
        // it must stop subsequent c-accesses and release background BA.
        // It does not reset RC or undo the display state already entered.
        badLine = false;
        fetcher = displaying ? displayFetch : idleFetch;
        applyDeniseBusArbitration(cycle);
    }

    private void lineBecomesBadAfterD011() {
        badLine = true;
        if (idleState && cycle >= 14 && cycle <= 54) {
            lateBadlineIdleCycle = Math.min(55, cycle + 2);
        }

        if (cycle >= 11 && cycle < 54) {
            boolean fromIdle = idleState;
            int xpos = cycle - 14;
            int numChars = 40 - xpos;
            int pos;
            int inc;
            int numFF;

            if (numChars <= 40) {
                numFF = 3;
                if (idleState) {
                    pos = 0;
                    inc = Math.max(numChars, 0);
                } else {
                    pos = Math.max(0, Math.min(39, xpos));
                    inc = 40;
                }
            } else {
                pos = 0;
                numChars = 40;
                inc = 40;
                numFF = Math.max(0, cycle - 11);
            }

            vc = vcbase;
            fetchMatrixRange(pos, numChars, numFF);
            // In idle state VC/VMLI have not advanced with the beam. A late
            // badline starts at matrix entry zero, not at the beam's column
            // (VICE's separate buf_offset and mem_counter_inc semantics).
            vmli = fromIdle ? 0 : Math.max(0, Math.min(40, cycle - 15));
            vc = (vcbase + vmli) & 0x3ff;
            fetcher = displayFetch;
        } else if (cycle <= 57) {
            fetcher = badLineFetch;
        } else {
            fetcher = displayFetch;
        }

        displaying = true;
        idleState = false;
        if (!ba) {
            setBA();
        }
    }

    private void fetchMatrixRange(int offs, int count, int ffCount) {
        if (count <= 0) {
            return;
        }
        int start = Math.max(0, offs);
        int end = Math.min(40, offs + count);
        for (int i = start; i < end; i++) {
            int rel = i - offs;
            if (rel < ffCount) {
                cdata[i] = 0xff << 3;
                pdata[i] = 0;
            } else {
                int counter = (vcbase + i) & 0x3ff;
                cdata[i] = (readVideoMatrixByte(vicBank | videoMatrix | counter) & 0xff) << 3;
                pdata[i] = pmem[counter] & 0x0f;
            }
        }
    }

    // -----------------------------------------------------------------------
    // BA line helpers
    // -----------------------------------------------------------------------
    protected void setBA() {
        if (!ba) {
            ba = true;
            if (eventDevice != null) {
                eventDevice.event(baLowEvent);
            }
        }
    }

    protected void clearBA() {
        // BA is an edge-driven bus signal (active low).  Denise arbitration
        // calls this helper for every non-stealing cycle; publish only the
        // rising edge which releases BA, matching setBA()'s falling edge.
        // Repeated READY=true calls are normally idempotent, but they are
        // still redundant host events and must not masquerade as edges.
        if (ba) {
            ba = false;
            if (eventDevice != null) {
                eventDevice.event(baHighEvent);
            }
        }
    }

    // -----------------------------------------------------------------------
    // Sprite DMA helpers
    // -----------------------------------------------------------------------
    /**
     * Check whether each enabled sprite should start DMA on this line. Called at PAL cycles 55 and
     * 56 (internal cycles 54 and 55). Matches VICE check_sprite_dma() logic.
     */
    protected void checkSpriteDMA() {
        activeSprites = 0;
        for (int i = 0; i < 8; i++) {
            Sprite s = sprite[i];
            int mask = 1 << i;

            if ((spriteEnable & mask) != 0) {
                // Sprite Y comparison uses raw 8-bit value (VICE: sprite->y == current_line & 0xff)
                if (!s.dma && (raster & 0xff) == s.y) {
                    s.dma = true;
                    s.mcBase = 0;
                    s.yExpandFF = true;
                }
            }
            if (s.dma) {
                activeSprites |= mask;
            }
        }
    }

    private void updateSpriteMCBase() {
        for (Sprite s : sprite) {
            if (s.yExpandFF) {
                s.mcBase = s.mc;
                if (s.mcBase == 63) {
                    s.dma = false;
                    activeSprites &= ~(1 << s.index);
                }
            }
        }
    }

    private void prepareSpriteCycle(int c) {
        // PAL cycle 14 samples RC before the CPU's D011 write. A badline
        // created by that write still fetches matrix data, but must keep RC.
        // Resetting again at matrix fetch time breaks half-height effects.
        if (c == 13 && badLine) {
            rc = 0;
        }
        if (c == 15) {
            updateSpriteMCBase();
        }
        if (c == 54 || c == 55) {
            checkSpriteDMA();
        }
        if (c == 55) {
            for (Sprite s : sprite) {
                if (s.dma && s.yExpand) {
                    s.yExpandFF = !s.yExpandFF;
                }
            }
        }
        if (c == 57) {
            for (Sprite s : sprite) {
                s.mc = s.mcBase;
                if (!s.dma) {
                    s.displaying = false;
                } else if ((spriteEnable & (1 << s.index)) != 0 && (raster & 255) == s.y) {
                    s.displaying = true;
                }
            }
        }
    }

    /** Sprite data accesses during the completed CPU/VIC bus cycle. */
    protected void clockSpriteSequencer(int c) {
        activeSprites = 0;
        for (Sprite s : sprite) {
            if (s.dma) {
                activeSprites |= 1 << s.index;
            }
            int first = s.index < 3 ? 57 + s.index * 2 : (s.index - 3) * 2;
            if (c == first) {
                s.pointer = readVicByte(vicBank | videoMatrix | 0x3f8 | s.index);
                if (s.dma) {
                    s.data[0] = readVicByte(vicBank | (s.pointer << 6) | s.mc);
                    s.mc = (s.mc + 1) & 63;
                }
            } else if (c == first + 1 && s.dma) {
                s.data[1] = readVicByte(vicBank | (s.pointer << 6) | s.mc);
                s.mc = (s.mc + 1) & 63;
                s.data[2] = readVicByte(vicBank | (s.pointer << 6) | s.mc);
                s.mc = (s.mc + 1) & 63;
            }
        }
    }

    // -----------------------------------------------------------------------
    // Sprite rendering
    // -----------------------------------------------------------------------
    protected void renderSprites(int start, int end) {
        if (raster < FIRST_DISP_LINE || raster >= LAST_DISP_LINE) {
            return;
        }
        start = Math.max(0, start);
        end = Math.min(DISPLAY_SIZE.width, end);

        // Clear sprite line buffers
        for (int i = start; i < end; i++) {
            spriteLineBuf[i] = -1;
            spriteMaskBuf[i] = 0;
        }

        // Render sprites back-to-front (sprite 7 first, sprite 0 last)
        // so that lower-numbered sprites appear on top
        for (int i = 7; i >= 0; i--) {
            if (sprite[i].displaying) {
                renderSpriteToBuffer(i, start, end);
            }
        }

        applySpritesToScreen(start, end);
    }

    /**
     * Render one sprite into the line buffers.
     *
     * <p>X coordinate: The hardware X register is the *raster X* position in VIC coordinates
     * (0..503 for PAL). Pixel 0 of the visible display area starts at raster X = 0x68 (104 decimal)
     * for PAL with normal borders.
     *
     * <p>We map VIC-X to screen-pixel with: screenX = vicX - SPRITE_X_OFFSET where SPRITE_X_OFFSET
     * accounts for the left border.
     *
     * <p>VICE uses sprite_leftborderwidth - 24 (vicii_sprite_offset()). For PAL normal borders that
     * is typically 32 pixels. We use a fixed offset of 24 to place sprites relative to our 384-wide
     * display buffer (which includes left/right borders).
     */
    private static final int SPRITE_X_OFFSET = 8;

    protected void renderSpriteToBuffer(int index) {
        renderSpriteToBuffer(index, 0, DISPLAY_SIZE.width);
    }

    protected void renderSpriteToBuffer(int index, int start, int end) {
        Sprite s = sprite[index];
        int mask = 1 << index;

        // VIC sprite X is 9-bit (0-503 PAL)
        int vicX = s.x;
        int xStart = vicX + SPRITE_X_OFFSET;
        // PAL has 63*8 horizontal clocks, not 512. A sprite triggered near
        // the end of that interval continues across X=0 into the left border.
        // Values beyond the PAL counter range never trigger a sprite.
        if (vicX >= CYCLES_PER_LINE * 8 && !s.outputActive) {
            return;
        }
        if (xStart >= DISPLAY_SIZE.width) {
            xStart -= CYCLES_PER_LINE * 8;
        }

        int spriteData = (s.data[0] << 16) | (s.data[1] << 8) | s.data[2];
        boolean mc = (spriteMulticolor & mask) != 0;
        boolean xexp = s.xExpand;

        int pixelWidth = xexp ? 48 : 24;

        // X is a start comparator, not a continuously moving pixel origin.
        // A register write after the comparison cannot move an active sprite.
        if (s.outputLine != raster + 1 || start == 0) {
            s.outputLine = raster + 1;
            s.outputActive = false;
        }
        if (s.outputActive && start >= s.outputX + pixelWidth) s.outputActive = false;
        if (!s.outputActive) {
            if (vicX >= CYCLES_PER_LINE * 8
                    || xStart >= end
                    || (xStart < start && !(start == 0 && xStart < 0))) return;
            s.outputX = xStart;
            s.outputActive = true;
        }
        xStart = s.outputX;

        for (int px = Math.max(0, start - xStart); px < Math.min(pixelWidth, end - xStart); px++) {
            int screenX = xStart + px;
            if (screenX < 0 || screenX >= DISPLAY_SIZE.width) {
                continue;
            }

            // Which source bit/pair does this screen pixel come from?
            int srcPix = xexp ? (px >> 1) : px; // 0..23

            int colorIndex;
            if (mc) {
                // Multicolour: 2 bits per source pixel, pixels come in pairs
                // pair 0 = bits 23-22, pair 1 = bits 21-20, ..., pair 11 = bits 1-0
                int pairIndex = srcPix >> 1; // which 2-bit pair (0-11)
                int shift = 22 - (pairIndex * 2); // shift to extract
                colorIndex = (spriteData >> shift) & 0x03;
            } else {
                // Hires: 1 bit per source pixel
                colorIndex = (spriteData >> (23 - srcPix)) & 0x01;
            }

            if (colorIndex == 0) {
                continue; // transparent
            }
            int color;
            if (mc) {
                switch (colorIndex) {
                    case 1:
                        color = spriteMulticolor0;
                        break;
                    case 2:
                        color = s.color;
                        break;
                    case 3:
                        color = spriteMulticolor1;
                        break;
                    default:
                        continue;
                }
            } else {
                color = s.color;
            }

            // Sprite-sprite collision
            if (spriteMaskBuf[screenX] != 0) {
                regs[MMCOLL] |= spriteMaskBuf[screenX] | mask;
            }

            // Lower-numbered sprites have priority (painted last = on top)
            spriteLineBuf[screenX] = color;
            spriteMaskBuf[screenX] |= mask;
        }
    }

    protected void applySpritesToScreen() {
        applySpritesToScreen(0, DISPLAY_SIZE.width);
    }

    protected void applySpritesToScreen(int start, int end) {
        int lineStart = (raster - FIRST_DISP_LINE) * DISPLAY_SIZE.width;

        for (int x = start; x < end; x++) {
            if (spriteMaskBuf[x] == 0 || borderBuf[x]) {
                continue;
            }

            int pi = lineStart + x;
            if (pi < 0 || pi >= pixels.length) {
                continue;
            }

            boolean fg = fgPixelBuf[x];

            // Sprite-background collision
            if (fg) {
                regs[MDCOLL] |= spriteMaskBuf[x];
            }

            // Find the highest-priority (lowest-numbered) sprite at this pixel
            int hs = -1;
            for (int i = 0; i < 8; i++) {
                if ((spriteMaskBuf[x] & (1 << i)) != 0) {
                    hs = i;
                    break;
                }
            }
            if (hs < 0) {
                continue;
            }

            // Draw if sprite has priority over background OR background is not fg
            if ((spritePriority & (1 << hs)) == 0 || !fg) {
                pixels[pi] = RGB_VALUES[spriteLineBuf[x]];
            }
        }

        // Raise collision IRQs as the corresponding pixels are emitted.
        if (regs[MMCOLL] != 0 && (regs[INT] & INT_MMC) == 0) {
            setInterrupt(INT_MMC);
        }
        if (regs[MDCOLL] != 0 && (regs[INT] & INT_MBC) == 0) {
            setInterrupt(INT_MBC);
        }
    }

    // -----------------------------------------------------------------------
    // Line buffer helpers
    // -----------------------------------------------------------------------
    protected void clearLineBuffers() {
        for (int i = 0; i < DISPLAY_SIZE.width; i++) {
            fgPixelBuf[i] = false;
            borderBuf[i] = false;
        }
    }

    protected void markFgPixel(int x) {
        if (x >= 0 && x < fgPixelBuf.length) {
            fgPixelBuf[x] = true;
        }
    }

    protected void markBorderPixel(int x) {
        if (x >= 0 && x < borderBuf.length) {
            borderBuf[x] = true;
        }
    }

    // -----------------------------------------------------------------------
    // Public setters (used by snapshot / state restore)
    // -----------------------------------------------------------------------
    public void setBadLine(boolean v) {
        badLine = v;
    }

    public void setBorder(boolean v) {
        border = v;
    }

    public void setCharacterData(byte[] s, int o) {
        for (int i = 0; i < 40; i++) {
            cdata[i] = (s[o + i] & 0xff) << 3;
        }
    }

    public void setPaletteData(byte[] s, int o) {
        for (int i = 0; i < 40; i++) {
            pdata[i] = s[o + i] & 0xff;
        }
    }

    public void setPaletteRAM(byte[] s, int o) {
        for (int i = 0; i < 0x400; i++) {
            pmem[i] = s[o + i] & 0x0f;
        }
    }

    public void setCycle(int v) {
        cycle = v & 0xff;
    }

    public void setRaster(int v) {
        raster = v & 0xffff;
    }

    public void setInterruptRegister(int v) {
        regs[INT] = v & 0x0F;
        updateIRQLine();
    }

    // -----------------------------------------------------------------------
    // Sprite class
    // -----------------------------------------------------------------------
    protected class Sprite {

        int index, x, y, color, mcBase, mc, pointer;
        int outputLine, outputX;
        boolean outputActive;
        boolean xExpand, yExpand, yExpandFF, dma, displaying;
        int[] data = new int[3];

        Sprite(int i) {
            index = i;
            reset();
        }

        void reset() {
            x = y = color = mcBase = mc = pointer = 0;
            outputLine = outputX = 0;
            outputActive = false;
            xExpand = yExpand = dma = displaying = false;
            yExpandFF = true;
            data[0] = data[1] = data[2] = 0;
        }

        void setXLo(int v) {
            x = (x & 0x100) | (v & 0xff);
        }

        void setXHi(int v) {
            x = (x & 0x0ff) | (v << 8);
        }
    }

    // -----------------------------------------------------------------------
    // Data fetcher base
    // -----------------------------------------------------------------------
    protected abstract class DataFetcher {

        public abstract void fetch();
    }

    // -----------------------------------------------------------------------
    // Null fetcher – advances cycle only
    // -----------------------------------------------------------------------
    protected class NullFetcher extends DataFetcher {

        public final void fetch() {
            cycle++;
        }
    }

    // -----------------------------------------------------------------------
    // Idle fetcher – reads idle address, advances cycle
    // -----------------------------------------------------------------------
    protected class IdleFetcher extends DataFetcher {

        public final void fetch() {
            nextPal = 0;
            // The graphics sequencer still reads the idle address. Keeping
            // the last display address here repeats unrelated screen data
            // when a demo opens the border while the VIC is idle.
            nextAddrText = nextAddrGfx = nextAddrECM = idleGraphicsAddress();
            nextCData = 0;
            nextData = readVicByte(nextAddrText);
            cycle++;
        }
    }

    // -----------------------------------------------------------------------
    // Cycle 0 – check BA for sprite 5
    // -----------------------------------------------------------------------
    protected class Cycle0Fetcher extends DataFetcher {

        public final void fetch() {
            checkRasterIRQ();
            cycle++;
        }
    }

    // -----------------------------------------------------------------------
    // Line 0, Cycle 1 – frame reset
    // -----------------------------------------------------------------------
    protected class Line0Cycle1Fetcher extends DataFetcher {

        public final void fetch() {
            raster = 0;
            vc = vcbase = 0;
            displaying = false;
            idleState = true;
            allowBadLines = false;
            denLatch = false;

            checkRasterIRQ();

            clearLineBuffers();

            resetLightPen();
            dmli = 0;
            cycle++;
        }
    }

    // -----------------------------------------------------------------------
    // Last cycle – end of line / end of frame
    // -----------------------------------------------------------------------
    protected class LastCycleFetcher extends DataFetcher {

        public final void fetch() {

            if (raster != LINES_PER_FRAME - 1) {
                raster++;
                badLine = false;
                // The new line is compared in cycle 0 (PAL cycle 1), not
                // during the preceding line's last cycle. Comparing here
                // makes the IRQ one CPU clock early and breaks double-IRQ
                // raster stabilizers that read D012 across the boundary.

                // Vertical border
                if (raster == vBorderStart) {
                    border = vBorder = true;
                } else if (raster == vBorderEnd && den) {
                    vBorder = false;
                }

                if (raster == FIRST_DMA_LINE && den) {
                    denLatch = true;
                    allowBadLines = true;
                } else if (raster == LAST_DMA_LINE + 1) {
                    allowBadLines = false;
                }

                // Fetcher selection for new line
                if (raster < FIRST_DISP_LINE || raster >= LAST_DISP_LINE) {
                    fetcher = nullFetch;
                } else if (raster == FIRST_DISP_LINE) {
                    fetcher = idleFetch;
                } else {
                    fetcher = displaying ? displayFetch : idleFetch;
                }

                clearLineBuffers();
                dmli = 0;

            } else {
                offset = 0;
                computer.event(frameEvent);
                fetcher = line0Fetch;
            }

            cycle = 0;
        }
    }

    // -----------------------------------------------------------------------
    // Sprite fetchers (BA management)
    // -----------------------------------------------------------------------
    protected class SpriteFetcher0 extends DataFetcher {

        protected int spriteNum, baMask;

        public final void fetch() {
            cycle++;
        }
    }

    protected class SpriteFetcher1 extends DataFetcher {

        protected int spriteNum, baMask;

        public final void fetch() {
            cycle++;
        }
    }

    // -----------------------------------------------------------------------
    // Cycle 11 – bad-line check + renderer selection
    // -----------------------------------------------------------------------
    protected class Cycle11Fetcher extends DataFetcher {

        public final void fetch() {
            if (raster == FIRST_DMA_LINE && den) {
                denLatch = true;
                allowBadLines = true;
            }

            if (raster >= FIRST_DMA_LINE && raster <= LAST_DMA_LINE && allowBadLines) {
                badLine = ((raster & 0x07) == yscrl);
                if (badLine) {
                    displaying = true;
                    idleState = false;
                    fetcher = badLineFetch;
                }
            } else {
                badLine = false;
            }

            renderer = border ? renderBorder : renderNormal;
            cycle++;
        }
    }

    // -----------------------------------------------------------------------
    // Cycle 15 – fetch first char, reset VC
    // -----------------------------------------------------------------------
    protected class Cycle14Fetcher extends DataFetcher {

        public final void fetch() {
            vc = vcbase;
            vmli = 0;
            cycle++;
        }
    }

    protected class Cycle15Fetcher extends DataFetcher {

        public final void fetch() {
            // Vertical border check
            if (raster == vBorderStart) {
                vBorder = true;
            } else if (raster == vBorderEnd && den) {
                vBorder = false;
            }
            border = vBorder;
            renderer = border ? renderBorder : renderNormal;

            data = 0;

            if (displaying) {
                if (badLine) {
                    nextPal = pdata[0] = pmem[vc & 0x3ff] & 0x0f;
                    nextCData =
                            cdata[0] =
                                    (readVideoMatrixByte(vicBank | videoMatrix | vc) & 0xff) << 3;
                } else {
                    nextPal = pdata[0];
                    nextCData = cdata[0];
                }
                latchDisplayAddresses();
                vmli = 1;
                vc = (vc + 1) & 0x3ff;
            }
            cycle++;
        }
    }

    // -----------------------------------------------------------------------
    // Bad-line fetcher (cycles 16-53 on bad lines)
    // -----------------------------------------------------------------------
    protected class BadLineFetcher extends DataFetcher {

        public final void fetch() {
            if (vmli >= 0 && vmli < cdata.length) {
                nextPal = pdata[vmli] = pmem[vc & 0x3ff] & 0x0f;
                nextCData =
                        cdata[vmli++] =
                                (readVideoMatrixByte(vicBank | videoMatrix | vc) & 0xff) << 3;
            } else {
                nextPal = nextCData = 0;
                vmli++;
            }
            latchDisplayAddresses();
            vc = (vc + 1) & 0x3ff;
            cycle++;
        }
    }

    // -----------------------------------------------------------------------
    // Display fetcher (cycles 16-53 on display lines, no bad line)
    // -----------------------------------------------------------------------
    protected class DisplayFetcher extends DataFetcher {

        public final void fetch() {
            if (vmli >= 0 && vmli < cdata.length) {
                nextPal = pdata[vmli];
                nextCData = cdata[vmli++];
            } else {
                nextPal = nextCData = 0;
                vmli++;
            }
            latchDisplayAddresses();
            vc = (vc + 1) & 0x3ff;
            cycle++;
        }
    }

    // -----------------------------------------------------------------------
    // Cycle 54 – wraps previous fetcher + horizontal border start
    // -----------------------------------------------------------------------
    protected class Cycle54Fetcher extends DataFetcher {

        protected DataFetcher inner;

        Cycle54Fetcher(DataFetcher f) {
            inner = f;
        }

        public final void fetch() {
            if (hBorderStart == 54) {
                border = true;
            }
            inner.fetch(); // increments cycle
        }
    }

    // -----------------------------------------------------------------------
    // Cycle 55 – horizontal border start for 40-col
    // -----------------------------------------------------------------------
    protected class Cycle55Fetcher extends DataFetcher {

        public final void fetch() {
            if (hBorderStart == 55) {
                border = true;
            }
            if (border) {
                renderer = renderBorder;
            }
            cycle++;
        }
    }

    // -----------------------------------------------------------------------
    // Cycle 58 – RC update / VC base latch
    // -----------------------------------------------------------------------
    protected class Cycle58Fetcher extends DataFetcher {

        public final void fetch() {
            if (rc == 7) {
                idleState = true;
                displaying = false;
                vcbase = vc;
            }

            if (!idleState || badLine) {
                rc = (rc + 1) & 0x07;
                idleState = false;
                displaying = true;
            }
            cycle++;
        }
    }

    // -----------------------------------------------------------------------
    // Cycle 59 – switch to null renderer
    // -----------------------------------------------------------------------
    protected class Cycle59Fetcher extends DataFetcher {

        public final void fetch() {
            renderer = renderNull;
            cycle++;
        }
    }

    // ======================================================================
    // Renderers
    // ======================================================================
    protected abstract class CycleRenderer {

        public abstract void render();
    }

    private void renderSidePixels() {
        if (border) {
            renderBorder.render();
        } else {
            int color;
            switch (mode) {
                case 2:
                    color = (cData >>> 3) & 15;
                    break;
                case 4:
                    color = regs[B0C + ((cData >>> 9) & 3)] & 15;
                    break;
                case 0:
                case 1:
                case 3:
                    color = regs[B0C] & 15;
                    break;
                default:
                    color = 0;
                    break;
            }
            for (int i = 0; i < 8 && offset < pixels.length; i++) {
                pixels[offset++] = RGB_VALUES[color];
            }
        }
        // Outside the graphics window the shifter is empty. Idle RAM reads
        // must not produce foreground pixels which can obscure border sprites.
        data = 0;
    }

    // -----------------------------------------------------------------------
    // Null renderer
    // -----------------------------------------------------------------------
    protected class NullRenderer extends CycleRenderer {

        public final void render() {}
    }

    // -----------------------------------------------------------------------
    // Border renderer
    // -----------------------------------------------------------------------
    protected class BorderRenderer extends CycleRenderer {

        public final void render() {
            int lineBase = (raster - FIRST_DISP_LINE) * DISPLAY_SIZE.width;
            for (int i = 0; i < 8; i++) {
                if (offset < pixels.length) {
                    int lineX = offset - lineBase;
                    pixels[offset++] = borderPixel;
                    markBorderPixel(lineX);
                }
            }
        }
    }

    private static final int COL_NONE = 0x10;
    private static final int COL_VBUF_L = 0x11;
    private static final int COL_VBUF_H = 0x12;
    private static final int COL_CBUF = 0x13;
    private static final int COL_CBUF_MC = 0x14;
    private static final int COL_D02X_EXT = 0x15;

    private static final int[] VICE_COLOR_SOURCE = {
        B0C, B0C, COL_CBUF, COL_CBUF,
        B0C, B1C, B2C, COL_CBUF_MC,
        COL_VBUF_L, COL_VBUF_L, COL_VBUF_H, COL_VBUF_H,
        B0C, COL_VBUF_H, COL_VBUF_L, COL_CBUF,
        COL_D02X_EXT, COL_D02X_EXT, COL_CBUF, COL_CBUF,
        COL_NONE, COL_NONE, COL_NONE, COL_NONE,
        COL_NONE, COL_NONE, COL_NONE, COL_NONE,
        COL_NONE, COL_NONE, COL_NONE, COL_NONE
    };

    protected int resolveViceColor(int source) {
        switch (source) {
            case COL_NONE:
                return 0;
            case COL_VBUF_L:
                return vbufReg & 0x0f;
            case COL_VBUF_H:
                return (vbufReg >>> 4) & 0x0f;
            case COL_CBUF:
                return cbufReg & 0x0f;
            case COL_CBUF_MC:
                return cbufReg & 0x07;
            case COL_D02X_EXT:
                return regs[B0C + ((vbufReg >>> 6) & 0x03)] & 0x0f;
            default:
                return regs[source] & 0x0f;
        }
    }

    protected class ViceGraphicsRenderer extends CycleRenderer {

        public final void render() {
            int lineBase = (raster - FIRST_DISP_LINE) * DISPLAY_SIZE.width;

            if (border) {
                for (int i = 0; i < 8; i++) {
                    if (offset < pixels.length) {
                        int lineX = offset - lineBase;
                        pixels[offset++] = borderPixel;
                        markBorderPixel(lineX);
                    }
                }
                advanceVicePipe(false);
                return;
            }

            int pixelReg = 0;
            for (int i = 0; i < 8; i++) {
                if (i == xscrollPipe) {
                    vbufReg = vbufPipe1 & 0xff;
                    cbufReg = cbufPipe1 & 0x0f;
                    gbufReg = gbufPipe1 & 0xff;
                    gbufMcFlop = true;
                }

                if (i == 4) {
                    vmode16Pipe = (regs[CONTROL2] & 0x10) >>> 2;
                }

                if (vmode16Pipe != 0) {
                    if ((vmode11Pipe & 0x08) != 0 || (cbufReg & 0x08) != 0) {
                        if (gbufMcFlop) {
                            pixelReg = (gbufReg >>> 6) & 0x03;
                        }
                    } else {
                        pixelReg = (gbufReg & 0x80) != 0 ? 3 : 0;
                    }
                } else {
                    if ((vmode11Pipe & 0x08) != 0 || (cbufReg & 0x08) != 0) {
                        pixelReg = (gbufReg & 0x80) != 0 ? 2 : 0;
                    } else {
                        pixelReg = (gbufReg & 0x80) != 0 ? 3 : 0;
                    }
                }

                int vmode = vmode11Pipe | vmode16Pipe;
                int source = VICE_COLOR_SOURCE[(vmode | pixelReg) & 0x1f];
                int color = resolveViceColor(source);

                if (offset < pixels.length) {
                    int lineX = offset - lineBase;
                    pixels[offset++] = RGB_VALUES[color];
                    if ((pixelReg & 0x02) != 0) {
                        markFgPixel(lineX);
                    }
                }

                gbufReg = (gbufReg << 1) & 0xff;
                gbufMcFlop = !gbufMcFlop;

                if (i == 7) {
                    if (vmode16Pipe != 0 && vmode16Pipe2 == 0) {
                        gbufMcFlop = false;
                    }
                    vmode16Pipe2 = vmode16Pipe;
                }
            }

            vmode11Pipe = (regs[CONTROL1] & 0x60) >>> 2;
            advanceVicePipe(true);
        }

        private void advanceVicePipe(boolean drawEnabled) {
            boolean visibleFetch = drawCycle >= 16 && drawCycle <= 55 && !vBorder;

            vbufPipe1 = vbufPipe0;
            cbufPipe1 = cbufPipe0;
            gbufPipe1 = gbufPipe0;

            if (visibleFetch) {
                gbufPipe0 = gbuf & 0xff;
                xscrollPipe = xscrl & 0x07;
            } else {
                gbufPipe0 = 0;
            }

            if (visibleFetch && !idleState && drawEnabled) {
                if (dmli >= 0 && dmli < cdata.length) {
                    vbufPipe0 = cdata[dmli] & 0xff;
                    cbufPipe0 = pdata[dmli] & 0x0f;
                    dmli++;
                } else {
                    vbufPipe0 = 0;
                    cbufPipe0 = 0;
                }
            } else {
                vbufPipe0 = 0;
                cbufPipe0 = 0;
                if (!visibleFetch) {
                    dmli = 0;
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Standard text renderer (mode 0)
    // -----------------------------------------------------------------------
    protected class TextRenderer extends CycleRenderer {

        public final void render() {
            int lineBase = (raster - FIRST_DISP_LINE) * DISPLAY_SIZE.width;

            if (border) {
                for (int i = 0; i < 8; i++) {
                    if (offset < pixels.length) {
                        int lineX = offset - lineBase;
                        pixels[offset++] = borderPixel;
                        markBorderPixel(lineX);
                    }
                }
                return;
            }

            int bg0 = regs[B0C] & 0x0f;
            int first = 8 - xscrl; // how many pixels from NEXT char we show first

            // If xscrl != 0, output the tail of the PREVIOUS character first
            if (xscrl != 0) {
                byte[] pm = modeMap[data];
                int fg = palData & 0x0f;
                for (int i = first; i < 8; i++) {
                    if (offset < pixels.length) {
                        int lineX = offset - lineBase;
                        int b = pm[i];
                        pixels[offset++] = RGB_VALUES[b != 0 ? fg : bg0];
                        if (b != 0) {
                            markFgPixel(lineX);
                        }
                    }
                }
            }

            // Fetch and render next character (pixels 0..first-1)
            pixelMap = modeMap[data = readVicByte(nextAddrText)];
            palData = nextPal;
            int fg = palData & 0x0f;
            for (int i = 0; i < first; i++) {
                if (offset < pixels.length) {
                    int lineX = offset - lineBase;
                    int b = pixelMap[i];
                    pixels[offset++] = RGB_VALUES[b != 0 ? fg : bg0];
                    if (b != 0) {
                        markFgPixel(lineX);
                    }
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Multicolour text renderer (mode 1)
    // Bit 3 of colour-RAM selects between hires (colour 0-7) and MC (8-15).
    // -----------------------------------------------------------------------
    protected class MCTextRenderer extends CycleRenderer {

        public final void render() {
            int lineBase = (raster - FIRST_DISP_LINE) * DISPLAY_SIZE.width;

            if (border) {
                for (int i = 0; i < 8; i++) {
                    if (offset < pixels.length) {
                        int lineX = offset - lineBase;
                        pixels[offset++] = borderPixel;
                        markBorderPixel(lineX);
                    }
                }
                return;
            }

            int first = 8 - xscrl;

            // Tail of previous character
            if (xscrl != 0) {
                renderMCTPixels(data, palData, first, 8, lineBase);
            }

            // Fetch next
            data = readVicByte(nextAddrText);
            cData = nextCData;
            palData = nextPal;
            renderMCTPixels(data, palData, 0, first, lineBase);
        }

        private void renderMCTPixels(int bm, int colorReg, int from, int to, int lineBase) {
            int bg0 = regs[B0C] & 0x0f;
            int bg1 = regs[B1C] & 0x0f;
            int bg2 = regs[B2C] & 0x0f;

            if ((colorReg & 0x08) != 0) {
                // Multicolour character: colour index 0-3 from 2-bit pairs
                int fg = colorReg & 0x07;
                for (int i = from; i < to; i++) {
                    if (offset >= pixels.length) {
                        return;
                    }
                    int lineX = offset - lineBase;
                    // 2-bit index from pixel pair
                    int ci = (bm >> (6 - (i & ~1))) & 0x03;
                    int pc;
                    switch (ci) {
                        case 0:
                            pc = bg0;
                            break;
                        case 1:
                            pc = bg1;
                            break;
                        case 2:
                            pc = bg2;
                            break;
                        default:
                            pc = fg;
                            break;
                    }
                    pixels[offset++] = RGB_VALUES[pc];
                    if (ci >= 2) {
                        markFgPixel(lineX);
                    }
                }
            } else {
                // Standard hires character with colour 0-7
                int fg = colorReg & 0x0f;
                for (int i = from; i < to; i++) {
                    if (offset >= pixels.length) {
                        return;
                    }
                    int lineX = offset - lineBase;
                    int b = (bm >> (7 - i)) & 0x01;
                    pixels[offset++] = RGB_VALUES[b != 0 ? fg : bg0];
                    if (b != 0) {
                        markFgPixel(lineX);
                    }
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Hires bitmap renderer (mode 2)
    // Foreground = upper nibble of video-matrix byte
    // Background = lower nibble of video-matrix byte
    // -----------------------------------------------------------------------
    protected class GraphicsRenderer extends CycleRenderer {

        public final void render() {
            int lineBase = (raster - FIRST_DISP_LINE) * DISPLAY_SIZE.width;

            if (border) {
                for (int i = 0; i < 8; i++) {
                    if (offset < pixels.length) {
                        int lineX = offset - lineBase;
                        pixels[offset++] = borderPixel;
                        markBorderPixel(lineX);
                    }
                }
                return;
            }

            int first = 8 - xscrl;

            if (xscrl != 0) {
                byte[] pm = modeMap[data];
                int fg = (cData >> 7) & 0x0f; // cData = raw << 3, upper nibble starts at bit 7
                int bg = (cData >> 3) & 0x0f; // bits  6-3 are lower nibble
                for (int i = first; i < 8; i++) {
                    if (offset < pixels.length) {
                        int lineX = offset - lineBase;
                        int b = pm[i];
                        pixels[offset++] = RGB_VALUES[b != 0 ? fg : bg];
                        if (b != 0) {
                            markFgPixel(lineX);
                        }
                    }
                }
            }

            pixelMap = modeMap[data = readVicByte(nextAddrGfx)];
            cData = nextCData;
            // cData is pre-shifted left by 3: actual byte = cData >> 3
            // upper nibble = (cData >> 7) & 0x0f  ? foreground
            // lower nibble = (cData >> 3) & 0x0f  ? background
            int fg = (cData >> 7) & 0x0f;
            int bg = (cData >> 3) & 0x0f;

            for (int i = 0; i < first; i++) {
                if (offset < pixels.length) {
                    int lineX = offset - lineBase;
                    int b = pixelMap[i];
                    pixels[offset++] = RGB_VALUES[b != 0 ? fg : bg];
                    if (b != 0) {
                        markFgPixel(lineX);
                    }
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Multicolour bitmap renderer (mode 3)
    // c[0]=BG0, c[1]=vbuf upper nibble, c[2]=vbuf lower nibble, c[3]=cbuf
    // -----------------------------------------------------------------------
    protected class MCGraphicsRenderer extends CycleRenderer {

        public final void render() {
            int lineBase = (raster - FIRST_DISP_LINE) * DISPLAY_SIZE.width;

            if (border) {
                for (int i = 0; i < 8; i++) {
                    if (offset < pixels.length) {
                        int lineX = offset - lineBase;
                        pixels[offset++] = borderPixel;
                        markBorderPixel(lineX);
                    }
                }
                return;
            }

            int first = 8 - xscrl;
            int bg0 = regs[B0C] & 0x0f;

            if (xscrl != 0) {
                byte[] pm = modeMap[data];
                int c1 = (cData >> 7) & 0x0f; // upper nibble of vbuf byte
                int c2 = (cData >> 3) & 0x0f; // lower nibble of vbuf byte
                int c3 = palData & 0x0f; // colour RAM
                for (int i = first; i < 8; i++) {
                    if (offset < pixels.length) {
                        int lineX = offset - lineBase;
                        int ci = pm[i]; // 0-3
                        int pc;
                        switch (ci) {
                            case 0:
                                pc = bg0;
                                break;
                            case 1:
                                pc = c1;
                                break;
                            case 2:
                                pc = c2;
                                break;
                            default:
                                pc = c3;
                                break;
                        }
                        pixels[offset++] = RGB_VALUES[pc];
                        if (ci >= 2) {
                            markFgPixel(lineX);
                        }
                    }
                }
            }

            pixelMap = modeMap[data = readVicByte(nextAddrGfx)];
            cData = nextCData;
            palData = nextPal;
            int c1 = (cData >> 7) & 0x0f;
            int c2 = (cData >> 3) & 0x0f;
            int c3 = palData & 0x0f;

            for (int i = 0; i < first; i++) {
                if (offset < pixels.length) {
                    int lineX = offset - lineBase;
                    int ci = pixelMap[i];
                    int pc;
                    switch (ci) {
                        case 0:
                            pc = bg0;
                            break;
                        case 1:
                            pc = c1;
                            break;
                        case 2:
                            pc = c2;
                            break;
                        default:
                            pc = c3;
                            break;
                    }
                    pixels[offset++] = RGB_VALUES[pc];
                    if (ci >= 2) {
                        markFgPixel(lineX);
                    }
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Extended colour text renderer (mode 4 / ECM)
    // Upper 2 bits of character code select background colour register.
    // -----------------------------------------------------------------------
    protected class ECMRenderer extends CycleRenderer {

        public final void render() {
            int lineBase = (raster - FIRST_DISP_LINE) * DISPLAY_SIZE.width;

            if (border) {
                for (int i = 0; i < 8; i++) {
                    if (offset < pixels.length) {
                        int lineX = offset - lineBase;
                        pixels[offset++] = borderPixel;
                        markBorderPixel(lineX);
                    }
                }
                return;
            }

            int first = 8 - xscrl;

            if (xscrl != 0) {
                byte[] pm = modeMap[data];
                // cData pre-shifted by 3: bits 14-13 = upper 2 bits of char code
                int bgIdx = (cData >> 9) & 0x03;
                int bg = palettes[4][bgIdx]; // B0C, B1C, B2C, B3C
                int fg = palData & 0x0f;
                for (int i = first; i < 8; i++) {
                    if (offset < pixels.length) {
                        int lineX = offset - lineBase;
                        int b = pm[i];
                        pixels[offset++] = RGB_VALUES[b != 0 ? fg : bg];
                        if (b != 0) {
                            markFgPixel(lineX);
                        }
                    }
                }
            }

            // Fetch character from ECM address (bits 7-6 of char code masked to 0)
            pixelMap = modeMap[data = readVicByte(nextAddrECM)];
            cData = nextCData;
            palData = nextPal;
            int bgIdx = (cData >> 9) & 0x03;
            int bg = palettes[4][bgIdx];
            int fg = palData & 0x0f;

            for (int i = 0; i < first; i++) {
                if (offset < pixels.length) {
                    int lineX = offset - lineBase;
                    int b = pixelMap[i];
                    pixels[offset++] = RGB_VALUES[b != 0 ? fg : bg];
                    if (b != 0) {
                        markFgPixel(lineX);
                    }
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Invalid modes 5, 6, 7 – all output black
    // -----------------------------------------------------------------------
    protected class ECMMCRenderer extends CycleRenderer {

        public final void render() {
            renderBlack();
        }
    }

    protected class ECMBMMRenderer extends CycleRenderer {

        public final void render() {
            renderBlack();
        }
    }

    protected class ECMMCBitmapRenderer extends CycleRenderer {

        public final void render() {
            renderBlack();
        }
    }

    /** Shared implementation: invalid modes draw black (or border). */
    private void renderBlack() {
        int lineBase = (raster - FIRST_DISP_LINE) * DISPLAY_SIZE.width;
        for (int i = 0; i < 8; i++) {
            if (offset < pixels.length) {
                int lineX = offset - lineBase;
                if (border) {
                    pixels[offset++] = borderPixel;
                    markBorderPixel(lineX);
                } else {
                    pixels[offset++] = RGB_VALUES[0]; // black
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Invalid renderer (catch-all)
    // -----------------------------------------------------------------------
    protected class InvalidRenderer extends CycleRenderer {

        public final void render() {
            int lineBase = (raster - FIRST_DISP_LINE) * DISPLAY_SIZE.width;
            for (int i = 0; i < 8; i++) {
                if (offset < pixels.length) {
                    int lineX = offset - lineBase;
                    if (border) {
                        pixels[offset++] = borderPixel;
                        markBorderPixel(lineX);
                    } else {
                        pixels[offset++] = RGB_VALUES[0];
                    }
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Mode name helper
    // -----------------------------------------------------------------------
    public String getModeName() {
        switch (mode) {
            case 0:
                return "Text";
            case 1:
                return "MC Text";
            case 2:
                return "Bitmap";
            case 3:
                return "MC Bitmap";
            case 4:
                return "ECM";
            default:
                return "Invalid(" + mode + ")";
        }
    }

    // -----------------------------------------------------------------------
    // Debug helpers
    // -----------------------------------------------------------------------
    public void dumpState() {
        System.out.println("=== VIC-II State ===");
        System.out.println("Raster: " + raster + " Cycle: " + cycle);
        System.out.println("Mode: " + getModeName() + " (" + mode + ")");
        System.out.println("DEN: " + den + " DEN-Latch: " + denLatch);
        System.out.println("YSCROLL: " + yscrl + " XSCROLL: " + xscrl);
        System.out.println(
                "Displaying: "
                        + displaying
                        + " Idle: "
                        + idleState
                        + " BadLine: "
                        + badLine
                        + " AllowBadLines: "
                        + allowBadLines);
        System.out.println("RC: " + rc + " VC: " + vc + " VCBASE: " + vcbase);
        System.out.println("Border: " + border + " VBorder: " + vBorder);
        System.out.println("VIC Bank: $" + Integer.toHexString(vicBank));
        System.out.println("Video Matrix: $" + Integer.toHexString(videoMatrix));
        System.out.println("Char Base: $" + Integer.toHexString(charBase));
        System.out.println("Bitmap Base: $" + Integer.toHexString(bitmapBase));
        System.out.println("Renderer: " + renderer.getClass().getSimpleName());
        System.out.println("Offset: " + offset + " (line " + (offset / DISPLAY_SIZE.width) + ")");
        System.out.println("Sprites enabled: $" + Integer.toHexString(spriteEnable));
        for (int i = 0; i < 8; i++) {
            if ((spriteEnable & (1 << i)) != 0) {
                Sprite s = sprite[i];
                System.out.println(
                        "  Sprite "
                                + i
                                + ": X="
                                + s.x
                                + " Y="
                                + s.y
                                + " DMA="
                                + s.dma
                                + " Displaying="
                                + s.displaying);
            }
        }
        System.out.println("====================");
    }

    public String getStateString() {
        return String.format(
                "Mode:%s Raster:%d Cycle:%d Bank:$%04X IRQ:%s INT:$%02X IEN:$%02X DMA:$%02X",
                getModeName(),
                raster,
                cycle,
                vicBank,
                vicIRQAsserted ? "YES" : "no",
                regs[INT],
                regs[IENABLE],
                activeSprites);
    }
}
