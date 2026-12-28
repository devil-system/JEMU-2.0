/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Generates video with background and sprite processing for Super Nintendo.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.snes;

import java.awt.*;
import javax.swing.SwingUtilities;
import jemu.core.device.*;
import jemu.core.renderer.*;
import jemu.ui.*;

public class SNESPPU extends Renderer implements jemu.core.device.RegisterBusActivity.Source {
    private final transient SNESBoardBus boardBus = new SNESBoardBus();

    public SNESBoardBus getBoardBus() {
        return boardBus;
    }

    private int boardReadVRAM(int address) {
        boardBus.transfer(SNESBoardBus.VRAM, false, 0);
        return vram[address];
    }

    private void boardWriteVRAM(int address, int value) {
        vram[address] = value;
        boardBus.transfer(SNESBoardBus.VRAM, true, 0);
    }

    private int boardReadCGRAM(int address) {
        boardBus.transfer(SNESBoardBus.CGRAM, false, 0);
        return cgram[address];
    }

    private void boardWriteCGRAM(int address, int value) {
        cgram[address] = value;
        boardBus.transfer(SNESBoardBus.CGRAM, true, 0);
    }

    private byte boardReadOAM(int address) {
        boardBus.transfer(SNESBoardBus.OAM, false, 0);
        return oam[address];
    }

    private void boardWriteOAM(int address, int value) {
        oam[address] = (byte) value;
        boardBus.transfer(SNESBoardBus.OAM, true, 0);
    }

    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public static final int SCREEN_WIDTH = 256;
    public static final int SCREEN_HEIGHT_NTSC = 224;
    public static final int SCREEN_HEIGHT_NTSC_OVERSCAN = 239;
    public static final int SCREEN_HEIGHT_PAL = 239;
    public static final int SCREEN_HEIGHT_PAL_OVERSCAN = 239;
    public static final int SCREEN_HEIGHT_MAX = 225;
    public static final int SCREEN_WIDTH_HIRES = 512;
    public static final int SCREEN_HEIGHT_HIRES_MAX = SCREEN_HEIGHT_MAX * 2;

    protected static boolean USE_HIRES = false;
    protected static final boolean DEBUG = false;
    protected static final Dimension DISPLAY_SIZE =
            new Dimension(SCREEN_WIDTH, SCREEN_HEIGHT_MAX - 1);
    protected static final Dimension DISPLAY_SIZE_HIRES =
            new Dimension(SCREEN_WIDTH_HIRES, SCREEN_HEIGHT_MAX - 1);

    protected int[] vram = new int[0x8000];
    protected static final int VRAM_MASK = 0x7FFF;
    protected int[] cgram = new int[256];
    protected byte[] oam = new byte[544];

    protected int[] objX = new int[128];
    protected int[] objY = new int[128];
    protected int[] objChar = new int[128];
    protected int[] objNameSelect = new int[128];
    protected int[] objPalette = new int[128];
    protected int[] objPriority = new int[128];
    protected boolean[] objHFlip = new boolean[128];
    protected boolean[] objVFlip = new boolean[128];
    protected boolean[] objSize = new boolean[128];

    protected boolean displayDisable = true;
    protected int displayBrightness = 0;
    protected int objBaseSize = 0;
    protected int objNameSelect2 = 0;
    protected int objTiledataAddress = 0;
    protected int oamBaseAddress = 0;
    protected int oamAddress = 0;
    protected boolean oamPriority = false;
    protected int oamFirstSprite = 0;
    protected int oamLatchByte = 0;
    protected boolean oamLatchFull = false;

    protected int bgMode = 0;
    protected boolean bgPriority = false;
    protected int mosaicSize = 1;
    protected boolean[] mosaicEnable = new boolean[4];
    protected int[] bgScreenAddress = new int[4];
    protected int[] bgScreenSize = new int[4];
    protected int[] bgTiledataAddress = new int[4];
    protected boolean[] bgTileSize = new boolean[4];
    protected int[] bgHOffset = new int[4];
    protected int[] bgVOffset = new int[4];
    protected int[][] bgHOffsetPerLine = new int[4][256];
    protected int[][] bgVOffsetPerLine = new int[4][256];
    protected int hoffsetMode7 = 0;
    protected int voffsetMode7 = 0;

    protected int vramIncrementMode = 0;
    protected int vramMapping = 0;
    protected int vramIncrementSize = 1;
    protected int vramAddress = 0;
    protected int vramPrefetch = 0;

    protected int repeatMode7 = 0;
    protected boolean hflipMode7 = false;
    protected boolean vflipMode7 = false;
    protected int m7a = 0, m7b = 0, m7c = 0, m7d = 0;
    // m7b8b: das zuletzt geschriebene Byte für die MPY-Operation (Referenz: m7b_8b)
    protected int m7b8b = 0;
    protected int m7x = 0, m7y = 0;
    protected int m7Latch = 0;

    protected int cgramAddress = 0;
    protected boolean cgramLatchFull = false;
    protected int cgramLatchByte = 0;

    protected boolean[][] windowEnable = new boolean[6][2];
    protected boolean[][] windowInvert = new boolean[6][2];
    protected int window1Left = 0, window1Right = 0;
    protected int window2Left = 0, window2Right = 0;
    protected int[] windowMaskLogic = new int[6];
    protected boolean[] mainScreenEnable = new boolean[5];
    protected boolean[] subScreenEnable = new boolean[5];
    protected boolean[] mainScreenWindowEnable = new boolean[5];
    protected boolean[] subScreenWindowEnable = new boolean[5];

    protected int clipToBlackMode = 0;
    protected int preventColorMathMode = 0;
    protected boolean directColorMode = false;
    protected boolean addSubscreen = false;
    protected boolean colorMathEnable = false;
    protected boolean subtractColor = false;
    protected boolean halfColorMath = false;
    protected boolean[] colorMathLayer = new boolean[6];
    protected int fixedColorR = 0, fixedColorG = 0, fixedColorB = 0;

    protected boolean extBG = false;
    protected boolean pseudoHires = false;
    protected boolean overscan = false;
    protected boolean interlace = false;
    protected boolean objInterlace = false;

    protected int mpyResult = 0;
    protected boolean countersLatched = false;
    protected int hcounterLatch = 0;
    protected int vcounterLatch = 0;
    protected boolean hcounterSecond = false;
    protected boolean vcounterSecond = false;
    protected int ppu1Mdr = 0;
    protected int ppu2Mdr = 0;

    protected int bgScrollLatchPPU1 = 0;
    protected int bgScrollLatchPPU2 = 0;

    protected boolean rendering = true;
    protected boolean largeDisplay = false;

    protected int[] mainScreenPixel = new int[256];
    protected int[] mainScreenPriority = new int[256];
    protected int[] mainScreenSource = new int[256];
    protected int[] mainScreenPaletteIndex = new int[256];
    protected int[] subScreenPixel = new int[256];
    protected int[] subScreenPriority = new int[256];
    protected int[] subScreenSource = new int[256];
    protected boolean[] colorWindowResult = new boolean[256];
    protected boolean[][] layerWindowMask = new boolean[5][256];

    protected int[] hiresMainPixel = new int[512];
    protected int[] hiresMainPriority = new int[512];
    protected int[] hiresMainSource = new int[512];
    protected int[] hiresMainPaletteIndex = new int[512];
    protected int[] hiresSubPixel = new int[512];
    protected int[] hiresSubPriority = new int[512];
    protected int[] hiresSubSource = new int[512];

    protected int mosaicVCounter = 0;
    protected boolean isPAL = false;
    protected boolean timeOver = false;
    protected boolean rangeOver = false;

    protected int[][] bgPriorities = new int[4][2];
    protected int[] objPriorities = new int[4];

    protected boolean[] debugBGEnabled = new boolean[] {true, true, true, true};
    protected boolean debugOBJEnabled = true;

    protected static final int[][] OBJ_WIDTH = {
        {8, 16}, {8, 32}, {8, 64}, {16, 32},
        {16, 64}, {32, 64}, {16, 32}, {16, 32}
    };
    protected static final int[][] OBJ_HEIGHT = {
        {8, 16}, {8, 32}, {8, 64}, {16, 32},
        {16, 64}, {32, 64}, {32, 64}, {32, 32}
    };

    protected int[] colorCache = new int[32768];
    protected SNES snes;
    SNESPPUDebugger debugger;

    protected static final int SOURCE_BG1 = 0;
    protected static final int SOURCE_BG2 = 1;
    protected static final int SOURCE_BG3 = 2;
    protected static final int SOURCE_BG4 = 3;
    protected static final int SOURCE_OBJ = 4;
    protected static final int SOURCE_BACKDROP = 5;

    protected int[][] lightTable = new int[16][32768];
    protected int debugFrameCounter = 0;
    protected boolean interlaceField = false;
    // SETINI is a register, while vertical geometry is latched per frame.
    // This distinction matters when a frame switches from Mode 5 to Mode 7.
    protected boolean interlaceFrame = false;
    protected boolean hdmaDebugLogged = false;

    public SNESPPU(SNES snes) {
        super("SNES PPU");
        this.snes = snes;
        buildColorCache();
        buildLightTable();
        updateVideoMode();
        if (DEBUG) {
            openDebugger();
        }
    }

    public void openDebugger() {
        if (debugger == null) {
            SwingUtilities.invokeLater(
                    () -> {
                        debugger = new SNESPPUDebugger(this);
                        debugger.setVisible(true);
                    });
        } else {
            debugger.startUpdateTimer();
            debugger.setVisible(true);
        }
    }

    protected int getOutputWidth() {
        if (USE_HIRES && isCurrentModeHires()) {
            return SCREEN_WIDTH_HIRES;
        }
        return SCREEN_WIDTH;
    }

    protected int getOutputHeight() {
        // Interlace does not merely change the timing flag. Each emulated
        // frame supplies one field, which occupies either the even or odd
        // lines of a double-height output surface.
        return getVisibleHeight() * (interlaceFrame ? 2 : 1);
    }

    protected boolean isCurrentModeHires() {
        return bgMode == 5 || bgMode == 6 || pseudoHires;
    }

    protected void updateVideoMode() {
        for (int i = 0; i < 4; i++) {
            bgPriorities[i][0] = 0;
            bgPriorities[i][1] = 0;
        }
        for (int i = 0; i < 4; i++) {
            objPriorities[i] = 0;
        }
        switch (bgMode) {
            case 0:
                bgPriorities[0] = new int[] {11, 8};
                bgPriorities[1] = new int[] {10, 7};
                bgPriorities[2] = new int[] {5, 2};
                bgPriorities[3] = new int[] {4, 1};
                objPriorities = new int[] {3, 6, 9, 12};
                break;
            case 1:
                bgPriorities[0] = new int[] {9, 6};
                bgPriorities[1] = new int[] {8, 5};
                bgPriorities[2] = new int[] {bgPriority ? 13 : 3, 1};
                bgPriorities[3] = new int[] {0, 0};
                objPriorities = new int[] {2, 4, 7, 10};
                break;
            case 2:
                bgPriorities[0] = new int[] {7, 3};
                bgPriorities[1] = new int[] {5, 1};
                bgPriorities[2] = new int[] {0, 0};
                bgPriorities[3] = new int[] {0, 0};
                objPriorities = new int[] {2, 4, 6, 8};
                break;
            case 3:
                bgPriorities[0] = new int[] {7, 3};
                bgPriorities[1] = new int[] {5, 1};
                bgPriorities[2] = new int[] {0, 0};
                bgPriorities[3] = new int[] {0, 0};
                objPriorities = new int[] {2, 4, 6, 8};
                break;
            case 4:
                bgPriorities[0] = new int[] {7, 3};
                bgPriorities[1] = new int[] {5, 1};
                bgPriorities[2] = new int[] {0, 0};
                bgPriorities[3] = new int[] {0, 0};
                objPriorities = new int[] {2, 4, 6, 8};
                break;
            case 5:
                bgPriorities[0] = new int[] {7, 3};
                bgPriorities[1] = new int[] {5, 1};
                bgPriorities[2] = new int[] {0, 0};
                bgPriorities[3] = new int[] {0, 0};
                objPriorities = new int[] {2, 4, 6, 8};
                break;
            case 6:
                bgPriorities[0] = new int[] {5, 2};
                bgPriorities[1] = new int[] {0, 0};
                bgPriorities[2] = new int[] {0, 0};
                bgPriorities[3] = new int[] {0, 0};
                objPriorities = new int[] {1, 3, 4, 6};
                break;
            case 7:
                if (!extBG) {
                    bgPriorities[0] = new int[] {2, 2};
                    bgPriorities[1] = new int[] {0, 0};
                    bgPriorities[2] = new int[] {0, 0};
                    bgPriorities[3] = new int[] {0, 0};
                    objPriorities = new int[] {1, 3, 4, 5};
                } else {
                    bgPriorities[0] = new int[] {3, 3};
                    bgPriorities[1] = new int[] {5, 1};
                    bgPriorities[2] = new int[] {0, 0};
                    bgPriorities[3] = new int[] {0, 0};
                    objPriorities = new int[] {2, 4, 6, 7};
                }
                break;
        }
    }

    public void enableBackground(int index, boolean enabled) {
        if (index >= 0 && index < 4) {
            debugBGEnabled[index] = enabled;
        }
    }

    public void enableSprites(boolean enabled) {
        debugOBJEnabled = enabled;
    }

    public boolean isBackgroundEnabled(int index) {
        return (index >= 0 && index < 4) ? debugBGEnabled[index] : true;
    }

    public boolean isSpritesEnabled() {
        return debugOBJEnabled;
    }

    protected void buildColorCache() {
        for (int c = 0; c < 32768; c++) {
            int r = (c & 0x1F);
            int g = ((c >> 5) & 0x1F);
            int b = ((c >> 10) & 0x1F);
            int r8 = (r << 3) | (r >> 2);
            int g8 = (g << 3) | (g >> 2);
            int b8 = (b << 3) | (b >> 2);
            colorCache[c] = 0xFF000000 | (r8 << 16) | (g8 << 8) | b8;
        }
    }

    protected void buildLightTable() {
        for (int l = 0; l < 16; l++) {
            for (int c = 0; c < 32768; c++) {
                int r = (c >> 0) & 0x1F;
                int g = (c >> 5) & 0x1F;
                int b = (c >> 10) & 0x1F;
                r = r * l / 15;
                g = g * l / 15;
                b = b * l / 15;
                lightTable[l][c] = (b << 10) | (g << 5) | r;
            }
        }
    }

    protected void clearScreen() {
        if (pixels != null) {
            for (int i = 0; i < pixels.length; i++) {
                pixels[i] = 0xFF000000;
            }
        }
    }

    public void setPAL(boolean pal) {
        this.isPAL = pal;
    }

    public boolean isPAL() {
        return isPAL;
    }

    public int getVisibleHeight() {
        if (isPAL) {
            return SCREEN_HEIGHT_PAL;
        }
        return overscan ? SCREEN_HEIGHT_NTSC_OVERSCAN : SCREEN_HEIGHT_NTSC;
    }

    public int getVBlankStart() {
        return overscan ? 240 : 225;
    }

    public void setLargeDisplay(boolean large) {
        this.largeDisplay = large;
    }

    public boolean isLargeDisplay() {
        return largeDisplay;
    }

    @Override
    public void setDisplay(Display display) {
        super.setDisplay(display);
        pixels = display.getPixels();
        // A display can be attached after a save-state has restored SETINI.
        // Do not inherit the previous cartridge's 224/448-line surface.
        reconfigureDisplayForVideoMode();
        clearScreen();
    }

    public Dimension getDisplaySize(boolean large) {
        setLargeDisplay(large);
        // The PPU's HiRes path (including a low-resolution mode presented on
        // the HiRes surface) always writes 512 pixels per scanline.  `large`
        // is a frontend scaling preference, not a different framebuffer
        // layout.  Returning 256 here after SETINI clears interlace makes the
        // 512x224 field look like a folded 256x448 image.
        int width = USE_HIRES ? SCREEN_WIDTH_HIRES : SCREEN_WIDTH;
        return new Dimension(width, getOutputHeight());
    }

    /**
     * SETINI can switch between 224-line and interlaced 448-line output while a cartridge is
     * running. Keep the Display's backing buffer in lockstep with that PPU mode; otherwise the
     * second field is silently clipped.
     */
    protected void reconfigureDisplayForVideoMode() {
        if (display == null) {
            return;
        }
        Dimension size = getDisplaySize(largeDisplay);
        if (display.imageWidth != size.width || display.imageHeight != size.height) {
            display.reconfigureImageSize(size, snes.getDisplayScale(largeDisplay));
        }
        // Save states used to restore Renderer.pixels as an unrelated array.
        // Always reacquire the live Display array, even when its dimensions
        // already match the requested video mode.
        pixels = display.getPixels();
    }

    /** Reconnects the renderer after a state restore. */
    void resyncDisplaySurface() {
        reconfigureDisplayForVideoMode();
    }

    /** Returns the physical output line for this scanline in the current field. */
    protected int getOutputY(int scanline) {
        int line = scanline - 1;
        return interlaceFrame ? (line << 1) | (interlaceField ? 1 : 0) : line;
    }

    /**
     * Returns the PPU's source line. In interlace mode, the two fields fetch alternating tile rows
     * instead of both repeatedly fetching the first 224 rows.
     */
    protected int getRenderY(int scanline) {
        // Only true HiRes Modes 5/6 use vertically interlaced source rows.
        // Mode 7 can appear inside an interlaced frame but uses normal rows.
        if (!(interlaceFrame && isCurrentModeHires())) {
            return scanline;
        }
        return ((scanline - 1) << 1) + (interlaceField ? 2 : 1);
    }

    public boolean isOverscan() {
        return overscan;
    }

    public void setRendering(boolean value) {
        rendering = value;
    }

    @Override
    public void reset() {
        displayDisable = true;
        displayBrightness = 0;
        objBaseSize = 0;
        objNameSelect2 = 0;
        objTiledataAddress = 0;
        oamBaseAddress = 0;
        oamAddress = 0;
        oamPriority = false;
        oamFirstSprite = 0;
        oamLatchByte = 0;
        oamLatchFull = false;
        bgMode = 0;
        bgPriority = false;
        mosaicSize = 1;
        for (int i = 0; i < 4; i++) {
            mosaicEnable[i] = false;
            bgScreenAddress[i] = 0;
            bgScreenSize[i] = 0;
            bgTiledataAddress[i] = 0;
            bgTileSize[i] = false;
            bgHOffset[i] = 0;
            bgVOffset[i] = 0;
        }
        hoffsetMode7 = 0;
        voffsetMode7 = 0;
        vramIncrementMode = 0;
        vramMapping = 0;
        vramIncrementSize = 1;
        vramAddress = 0;
        vramPrefetch = 0;
        repeatMode7 = 0;
        hflipMode7 = false;
        vflipMode7 = false;
        m7a = 0;
        m7b = 0;
        m7b8b = 0;
        m7c = 0;
        m7d = 0;
        m7x = 0;
        m7y = 0;
        m7Latch = 0;
        cgramAddress = 0;
        cgramLatchFull = false;
        cgramLatchByte = 0;
        for (int i = 0; i < 6; i++) {
            windowEnable[i][0] = false;
            windowEnable[i][1] = false;
            windowInvert[i][0] = false;
            windowInvert[i][1] = false;
            windowMaskLogic[i] = 0;
        }
        window1Left = 0;
        window1Right = 0;
        window2Left = 0;
        window2Right = 0;
        for (int i = 0; i < 5; i++) {
            mainScreenEnable[i] = false;
            subScreenEnable[i] = false;
            mainScreenWindowEnable[i] = false;
            subScreenWindowEnable[i] = false;
        }
        clipToBlackMode = 0;
        preventColorMathMode = 0;
        directColorMode = false;
        addSubscreen = false;
        colorMathEnable = false;
        subtractColor = false;
        halfColorMath = false;
        for (int i = 0; i < 6; i++) {
            colorMathLayer[i] = false;
        }
        fixedColorR = 0;
        fixedColorG = 0;
        fixedColorB = 0;
        extBG = false;
        pseudoHires = false;
        overscan = false;
        interlace = false;
        objInterlace = false;
        interlaceField = false;
        interlaceFrame = false;
        mpyResult = 0;
        countersLatched = false;
        hcounterLatch = 0;
        vcounterLatch = 0;
        hcounterSecond = false;
        vcounterSecond = false;
        ppu1Mdr = 0;
        ppu2Mdr = 0;
        bgScrollLatchPPU1 = 0;
        bgScrollLatchPPU2 = 0;
        timeOver = false;
        rangeOver = false;
        mosaicVCounter = 0;
        hdmaDebugLogged = false;
        for (int i = 0; i < vram.length; i++) {
            vram[i] = 0;
        }
        for (int i = 0; i < cgram.length; i++) {
            cgram[i] = 0;
        }
        for (int i = 0; i < oam.length; i++) {
            oam[i] = 0;
        }
        parseOAM();
        // A cartridge may have left the display in interlace/overscan mode.
        // Restore the normal surface before its reset code starts configuring
        // the next video mode.
        reconfigureDisplayForVideoMode();
        clearScreen();
        updateVideoMode();
        debugFrameCounter = 0;
    }

    protected void parseOAM() {
        for (int i = 0; i < 128; i++) {
            int base = i * 4;
            objX[i] = boardReadOAM(base) & 0xFF;
            objY[i] = boardReadOAM(base + 1) & 0xFF;
            objChar[i] = boardReadOAM(base + 2) & 0xFF;
            int attr = boardReadOAM(base + 3) & 0xFF;
            objNameSelect[i] = attr & 0x01;
            objPalette[i] = (attr >> 1) & 0x07;
            objPriority[i] = (attr >> 4) & 0x03;
            objHFlip[i] = (attr & 0x40) != 0;
            objVFlip[i] = (attr & 0x80) != 0;
            int hiIndex = 512 + (i >> 2);
            int hiByte = boardReadOAM(hiIndex) & 0xFF;
            int shift = (i & 3) * 2;
            int hiBits = (hiByte >> shift) & 0x03;
            objX[i] = objX[i] | ((hiBits & 1) << 8);
            objSize[i] = (hiBits & 2) != 0;
        }
    }

    protected int getObjWidth(int sprite) {
        return OBJ_WIDTH[objBaseSize][objSize[sprite] ? 1 : 0];
    }

    protected int getObjHeight(int sprite) {
        return OBJ_HEIGHT[objBaseSize][objSize[sprite] ? 1 : 0];
    }

    protected int translateVRAMAddress(int addr) {
        switch (vramMapping) {
            case 0:
                return addr & VRAM_MASK;
            case 1:
                return ((addr & 0xFF00) | ((addr & 0x001F) << 3) | ((addr >> 5) & 7)) & VRAM_MASK;
            case 2:
                return ((addr & 0xFE00) | ((addr & 0x003F) << 3) | ((addr >> 6) & 7)) & VRAM_MASK;
            case 3:
                return ((addr & 0xFC00) | ((addr & 0x007F) << 3) | ((addr >> 7) & 7)) & VRAM_MASK;
            default:
                return addr & VRAM_MASK;
        }
    }

    public int readRegister(int address) {
        boardRegisters.transfer(1);
        switch (address & 0xFFFF) {
            case 0x2134:
                {
                    updateMPY();
                    ppu1Mdr = mpyResult & 0xFF;
                    return ppu1Mdr;
                }
            case 0x2135:
                {
                    updateMPY();
                    ppu1Mdr = (mpyResult >> 8) & 0xFF;
                    return ppu1Mdr;
                }
            case 0x2136:
                {
                    updateMPY();
                    ppu1Mdr = (mpyResult >> 16) & 0xFF;
                    return ppu1Mdr;
                }
            case 0x2137:
                {
                    latchCounters();
                    return snes.getOpenBus();
                }
            case 0x2138:
                {
                    int result = readOAMByte(oamAddress);
                    oamAddress = (oamAddress + 1) & 0x3FF;
                    ppu1Mdr = result;
                    return result;
                }
            case 0x2139:
                {
                    int result = vramPrefetch & 0xFF;
                    if (vramIncrementMode == 0) {
                        vramPrefetch = boardReadVRAM(translateVRAMAddress(vramAddress));
                        vramAddress = (vramAddress + vramIncrementSize) & 0xFFFF;
                    }
                    ppu1Mdr = result;
                    return result;
                }
            case 0x213A:
                {
                    int result = (vramPrefetch >> 8) & 0xFF;
                    if (vramIncrementMode != 0) {
                        vramPrefetch = boardReadVRAM(translateVRAMAddress(vramAddress));
                        vramAddress = (vramAddress + vramIncrementSize) & 0xFFFF;
                    }
                    ppu1Mdr = result;
                    return result;
                }
            case 0x213B:
                {
                    int result;
                    if (!cgramLatchFull) {
                        result = boardReadCGRAM(cgramAddress) & 0xFF;
                    } else {
                        result = (boardReadCGRAM(cgramAddress) >> 8) & 0x7F;
                        result |= (ppu2Mdr & 0x80);
                        cgramAddress = (cgramAddress + 1) & 0xFF;
                    }
                    cgramLatchFull = !cgramLatchFull;
                    ppu2Mdr = result;
                    return result;
                }
            case 0x213C:
                {
                    int result;
                    if (!hcounterSecond) {
                        result = hcounterLatch & 0xFF;
                    } else {
                        result = ((hcounterLatch >> 8) & 0x01) | (ppu2Mdr & 0xFE);
                    }
                    hcounterSecond = !hcounterSecond;
                    ppu2Mdr = result;
                    return result;
                }
            case 0x213D:
                {
                    int result;
                    if (!vcounterSecond) {
                        result = vcounterLatch & 0xFF;
                    } else {
                        result = ((vcounterLatch >> 8) & 0x01) | (ppu2Mdr & 0xFE);
                    }
                    vcounterSecond = !vcounterSecond;
                    ppu2Mdr = result;
                    return result;
                }
            case 0x213E:
                {
                    int result = 0x01;
                    if (timeOver) {
                        result |= 0x80;
                    }
                    if (rangeOver) {
                        result |= 0x40;
                    }
                    result |= (ppu1Mdr & 0x10);
                    ppu1Mdr = result;
                    return result;
                }
            case 0x213F:
                {
                    // FIX: Nur Bit 0 setzen (PPU2 Version=1), nicht 0x03
                    int result = 0x01;
                    if (countersLatched) {
                        result |= 0x40;
                    }
                    if (isPAL) {
                        result |= 0x10;
                    }
                    if (interlaceField) {
                        result |= 0x80;
                    }
                    hcounterSecond = false;
                    vcounterSecond = false;
                    countersLatched = false;
                    result |= (ppu2Mdr & 0x20);
                    ppu2Mdr = result;
                    return result;
                }
        }
        return snes.getOpenBus();
    }

    // FIX: m7b8b ist das zuletzt geschriebene Byte für MPY (das aktuelle value bei 0x211C)
    protected void updateMPY() {
        mpyResult = ((short) m7a) * ((byte) m7b8b);
    }

    protected void latchCounters() {
        hcounterLatch = snes.getCurrentDot();
        vcounterLatch = snes.getCurrentScanline();
        countersLatched = true;
    }

    protected int readOAMByte(int address) {
        address &= 0x3FF;
        if (address < 512) {
            return boardReadOAM(address) & 0xFF;
        }
        return boardReadOAM(512 + (address & 0x1F)) & 0xFF;
    }

    public void writeRegister(int address, int value) {
        boardRegisters.transfer(-1);
        address &= 0xFFFF;
        value &= 0xFF;
        switch (address) {
            case 0x2100:
                {
                    displayDisable = (value & 0x80) != 0;
                    displayBrightness = value & 0x0F;
                    return;
                }
            case 0x2101:
                {
                    objTiledataAddress = (value & 0x07) << 13;
                    objNameSelect2 = (value >> 3) & 0x03;
                    objBaseSize = (value >> 5) & 0x07;
                    return;
                }
            case 0x2102:
                {
                    // Original-Logik beibehalten (funktioniert korrekt)
                    oamBaseAddress = (oamBaseAddress & 0x200) | (value << 1);
                    oamAddress = oamBaseAddress;
                    oamLatchFull = false;
                    return;
                }
            case 0x2103:
                {
                    // Original-Logik beibehalten
                    oamBaseAddress = (oamBaseAddress & 0x1FE) | ((value & 0x01) << 9);
                    oamPriority = (value & 0x80) != 0;
                    oamAddress = oamBaseAddress;
                    oamLatchFull = false;
                    return;
                }
            case 0x2104:
                {
                    if ((oamAddress & 0x200) != 0) {
                        int byteAddr = 0x200 | (oamAddress & 0x1F);
                        writeOAMByte(byteAddr, value);
                        parseOAMHighByte(byteAddr);
                    } else {
                        if ((oamAddress & 1) == 0) {
                            oamLatchByte = value;
                        } else {
                            int wordAddr = oamAddress & 0x1FE;
                            writeOAMByte(wordAddr, oamLatchByte);
                            writeOAMByte(wordAddr | 1, value);
                            parseOAMLowEntry(wordAddr >> 2);
                        }
                    }
                    oamAddress = (oamAddress + 1) & 0x3FF;
                    return;
                }
            case 0x2105:
                {
                    int oldMode = bgMode;
                    boolean oldPriority = bgPriority;
                    bgMode = value & 0x07;
                    bgPriority = (value & 0x08) != 0;
                    bgTileSize[0] = (value & 0x10) != 0;
                    bgTileSize[1] = (value & 0x20) != 0;
                    bgTileSize[2] = (value & 0x40) != 0;
                    bgTileSize[3] = (value & 0x80) != 0;
                    if (bgMode != oldMode || bgPriority != oldPriority) {
                        updateVideoMode();
                        reconfigureDisplayForVideoMode();
                    }
                    return;
                }
            case 0x2106:
                {
                    mosaicSize = ((value >> 4) & 0x0F) + 1;
                    mosaicEnable[0] = (value & 0x01) != 0;
                    mosaicEnable[1] = (value & 0x02) != 0;
                    mosaicEnable[2] = (value & 0x04) != 0;
                    mosaicEnable[3] = (value & 0x08) != 0;
                    return;
                }
            case 0x2107:
            case 0x2108:
            case 0x2109:
            case 0x210A:
                {
                    int bg = address - 0x2107;
                    bgScreenAddress[bg] = (value & 0xFC) << 8;
                    bgScreenSize[bg] = value & 0x03;
                    return;
                }
            case 0x210B:
                {
                    // BG12NBA: each background has a four-bit character-data
                    // base in 4 KiB units.  The upper bit is significant: games
                    // such as Yoshi's Island place tiles in the upper half of
                    // VRAM.
                    bgTiledataAddress[0] = (value & 0x0F) << 12;
                    bgTiledataAddress[1] = (value & 0xF0) << 8;
                    return;
                }
            case 0x210C:
                {
                    // BG34NBA uses the same four-bit layout as BG12NBA.
                    bgTiledataAddress[2] = (value & 0x0F) << 12;
                    bgTiledataAddress[3] = (value & 0xF0) << 8;
                    return;
                }

                // Scrolling
                // HOffset writes both PPU latches.
            case 0x210D:
                {
                    bgHOffset[0] =
                            ((value << 8) | (bgScrollLatchPPU1 & ~7) | (bgScrollLatchPPU2 & 7))
                                    & 0x3FF;
                    bgScrollLatchPPU1 = value;
                    bgScrollLatchPPU2 = value;
                    hoffsetMode7 = signExtend13((value << 8) | m7Latch);
                    m7Latch = value;
                    return;
                }
            case 0x210E:
                {
                    bgVOffset[0] = ((value << 8) | bgScrollLatchPPU1) & 0x3FF;
                    bgScrollLatchPPU1 = value;
                    voffsetMode7 = signExtend13((value << 8) | m7Latch);
                    m7Latch = value;
                    return;
                }
            case 0x210F:
                {
                    bgHOffset[1] =
                            ((value << 8) | (bgScrollLatchPPU1 & ~7) | (bgScrollLatchPPU2 & 7))
                                    & 0x3FF;
                    bgScrollLatchPPU1 = value;
                    bgScrollLatchPPU2 = value;
                    return;
                }
            case 0x2110:
                {
                    bgVOffset[1] = ((value << 8) | bgScrollLatchPPU1) & 0x3FF;
                    bgScrollLatchPPU1 = value;
                    return;
                }
            case 0x2111:
                {
                    bgHOffset[2] =
                            ((value << 8) | (bgScrollLatchPPU1 & ~7) | (bgScrollLatchPPU2 & 7))
                                    & 0x3FF;
                    bgScrollLatchPPU1 = value;
                    bgScrollLatchPPU2 = value;
                    return;
                }
            case 0x2112:
                {
                    bgVOffset[2] = ((value << 8) | bgScrollLatchPPU1) & 0x3FF;
                    bgScrollLatchPPU1 = value;
                    return;
                }
            case 0x2113:
                {
                    bgHOffset[3] =
                            ((value << 8) | (bgScrollLatchPPU1 & ~7) | (bgScrollLatchPPU2 & 7))
                                    & 0x3FF;
                    bgScrollLatchPPU1 = value;
                    bgScrollLatchPPU2 = value;
                    return;
                }
            case 0x2114:
                {
                    bgVOffset[3] = ((value << 8) | bgScrollLatchPPU1) & 0x3FF;
                    bgScrollLatchPPU1 = value;
                    return;
                }

                //
            case 0x2115:
                {
                    vramIncrementMode = (value >> 7) & 1;
                    vramMapping = (value >> 2) & 0x03;
                    switch (value & 0x03) {
                        case 0:
                            vramIncrementSize = 1;
                            break;
                        case 1:
                            vramIncrementSize = 32;
                            break;
                        case 2:
                        case 3:
                            vramIncrementSize = 128;
                            break;
                    }
                    return;
                }
            case 0x2116:
                {
                    vramAddress = (vramAddress & 0xFF00) | value;
                    vramPrefetch = boardReadVRAM(translateVRAMAddress(vramAddress));
                    return;
                }
            case 0x2117:
                {
                    vramAddress = (vramAddress & 0x00FF) | (value << 8);
                    vramPrefetch = boardReadVRAM(translateVRAMAddress(vramAddress));
                    return;
                }
            case 0x2118:
                {
                    int addr = translateVRAMAddress(vramAddress);
                    // CPU VRAM access is also available during HBlank.  Restricting
                    // it to VBlank/forced blank drops raster DMA used by demos such
                    // as DSR/STNICCC and leaves a stale copy of the upper picture
                    // in the lower half of the frame.  A rejected data write still
                    // advances VMADD when this is the configured increment port.
                    if (isVRAMWriteAllowed()) {
                        boardWriteVRAM(addr, (boardReadVRAM(addr) & 0xFF00) | value);
                    }
                    if (vramIncrementMode == 0) {
                        vramAddress = (vramAddress + vramIncrementSize) & 0xFFFF;
                    }
                    return;
                }
            case 0x2119:
                {
                    int addr = translateVRAMAddress(vramAddress);
                    if (isVRAMWriteAllowed()) {
                        boardWriteVRAM(addr, (boardReadVRAM(addr) & 0x00FF) | (value << 8));
                    }
                    if (vramIncrementMode != 0) {
                        vramAddress = (vramAddress + vramIncrementSize) & 0xFFFF;
                    }
                    return;
                }
            case 0x211A:
                {
                    repeatMode7 = (value >> 6) & 0x03;
                    vflipMode7 = (value & 0x02) != 0;
                    hflipMode7 = (value & 0x01) != 0;
                    return;
                }
            case 0x211B:
                {
                    m7a = (short) ((value << 8) | m7Latch);
                    m7Latch = value;
                    return;
                }
                // FIX: m7b8b = value (das aktuell geschriebene Byte, für MPY)
            case 0x211C:
                {
                    m7b8b = value; // Referenz: m7b_8b = val (das neue Byte)
                    m7b = (short) ((value << 8) | m7Latch);
                    m7Latch = value;
                    return;
                }
            case 0x211D:
                {
                    m7c = (short) ((value << 8) | m7Latch);
                    m7Latch = value;
                    return;
                }
            case 0x211E:
                {
                    m7d = (short) ((value << 8) | m7Latch);
                    m7Latch = value;
                    return;
                }
            case 0x211F:
                {
                    m7x = signExtend13((value << 8) | m7Latch);
                    m7Latch = value;
                    return;
                }
            case 0x2120:
                {
                    m7y = signExtend13((value << 8) | m7Latch);
                    m7Latch = value;
                    return;
                }
            case 0x2121:
                {
                    cgramAddress = value;
                    cgramLatchFull = false;
                    return;
                }
            case 0x2122:
                {
                    if (!cgramLatchFull) {
                        cgramLatchByte = value;
                    } else {
                        boardWriteCGRAM(cgramAddress, cgramLatchByte | ((value & 0x7F) << 8));
                        cgramAddress = (cgramAddress + 1) & 0xFF;
                    }
                    cgramLatchFull = !cgramLatchFull;
                    return;
                }
            case 0x2123:
                {
                    windowInvert[0][0] = (value & 0x01) != 0;
                    windowEnable[0][0] = (value & 0x02) != 0;
                    windowInvert[0][1] = (value & 0x04) != 0;
                    windowEnable[0][1] = (value & 0x08) != 0;
                    windowInvert[1][0] = (value & 0x10) != 0;
                    windowEnable[1][0] = (value & 0x20) != 0;
                    windowInvert[1][1] = (value & 0x40) != 0;
                    windowEnable[1][1] = (value & 0x80) != 0;
                    return;
                }
            case 0x2124:
                {
                    windowInvert[2][0] = (value & 0x01) != 0;
                    windowEnable[2][0] = (value & 0x02) != 0;
                    windowInvert[2][1] = (value & 0x04) != 0;
                    windowEnable[2][1] = (value & 0x08) != 0;
                    windowInvert[3][0] = (value & 0x10) != 0;
                    windowEnable[3][0] = (value & 0x20) != 0;
                    windowInvert[3][1] = (value & 0x40) != 0;
                    windowEnable[3][1] = (value & 0x80) != 0;
                    return;
                }
            case 0x2125:
                {
                    windowInvert[4][0] = (value & 0x01) != 0;
                    windowEnable[4][0] = (value & 0x02) != 0;
                    windowInvert[4][1] = (value & 0x04) != 0;
                    windowEnable[4][1] = (value & 0x08) != 0;
                    windowInvert[5][0] = (value & 0x10) != 0;
                    windowEnable[5][0] = (value & 0x20) != 0;
                    windowInvert[5][1] = (value & 0x40) != 0;
                    windowEnable[5][1] = (value & 0x80) != 0;
                    return;
                }
            case 0x2126:
                {
                    window1Left = value;
                    return;
                }
            case 0x2127:
                {
                    window1Right = value;
                    return;
                }
            case 0x2128:
                {
                    window2Left = value;
                    return;
                }
            case 0x2129:
                {
                    window2Right = value;
                    return;
                }
            case 0x212A:
                {
                    windowMaskLogic[0] = value & 0x03;
                    windowMaskLogic[1] = (value >> 2) & 0x03;
                    windowMaskLogic[2] = (value >> 4) & 0x03;
                    windowMaskLogic[3] = (value >> 6) & 0x03;
                    return;
                }
            case 0x212B:
                {
                    windowMaskLogic[4] = value & 0x03;
                    windowMaskLogic[5] = (value >> 2) & 0x03;
                    return;
                }
            case 0x212C:
                {
                    mainScreenEnable[0] = (value & 0x01) != 0;
                    mainScreenEnable[1] = (value & 0x02) != 0;
                    mainScreenEnable[2] = (value & 0x04) != 0;
                    mainScreenEnable[3] = (value & 0x08) != 0;
                    mainScreenEnable[4] = (value & 0x10) != 0;
                    return;
                }
            case 0x212D:
                {
                    subScreenEnable[0] = (value & 0x01) != 0;
                    subScreenEnable[1] = (value & 0x02) != 0;
                    subScreenEnable[2] = (value & 0x04) != 0;
                    subScreenEnable[3] = (value & 0x08) != 0;
                    subScreenEnable[4] = (value & 0x10) != 0;
                    return;
                }
            case 0x212E:
                {
                    mainScreenWindowEnable[0] = (value & 0x01) != 0;
                    mainScreenWindowEnable[1] = (value & 0x02) != 0;
                    mainScreenWindowEnable[2] = (value & 0x04) != 0;
                    mainScreenWindowEnable[3] = (value & 0x08) != 0;
                    mainScreenWindowEnable[4] = (value & 0x10) != 0;
                    return;
                }
            case 0x212F:
                {
                    subScreenWindowEnable[0] = (value & 0x01) != 0;
                    subScreenWindowEnable[1] = (value & 0x02) != 0;
                    subScreenWindowEnable[2] = (value & 0x04) != 0;
                    subScreenWindowEnable[3] = (value & 0x08) != 0;
                    subScreenWindowEnable[4] = (value & 0x10) != 0;
                    return;
                }
            case 0x2130:
                {
                    directColorMode = (value & 0x01) != 0;
                    addSubscreen = (value & 0x02) != 0;
                    preventColorMathMode = (value >> 4) & 0x03;
                    clipToBlackMode = (value >> 6) & 0x03;
                    return;
                }
            case 0x2131:
                {
                    colorMathLayer[0] = (value & 0x01) != 0;
                    colorMathLayer[1] = (value & 0x02) != 0;
                    colorMathLayer[2] = (value & 0x04) != 0;
                    colorMathLayer[3] = (value & 0x08) != 0;
                    colorMathLayer[4] = (value & 0x10) != 0;
                    colorMathLayer[5] = (value & 0x20) != 0;
                    halfColorMath = (value & 0x40) != 0;
                    subtractColor = (value & 0x80) != 0;
                    return;
                }
            case 0x2132:
                {
                    if ((value & 0x20) != 0) {
                        fixedColorR = value & 0x1F;
                    }
                    if ((value & 0x40) != 0) {
                        fixedColorG = value & 0x1F;
                    }
                    if ((value & 0x80) != 0) {
                        fixedColorB = value & 0x1F;
                    }
                    return;
                }
            case 0x2133:
                {
                    boolean oldExtBG = extBG;
                    boolean oldInterlace = interlace;
                    boolean oldOverscan = overscan;
                    boolean oldPseudoHires = pseudoHires;
                    interlace = (value & 0x01) != 0;
                    objInterlace = (value & 0x02) != 0;
                    overscan = (value & 0x04) != 0;
                    pseudoHires = (value & 0x08) != 0;
                    extBG = (value & 0x40) != 0;
                    if (extBG != oldExtBG && bgMode == 7) {
                        updateVideoMode();
                    }
                    // Frame geometry is latched at startFrame(). Reconfiguring it
                    // here would reinterpret a mid-frame Mode 7 segment.
                    if (overscan != oldOverscan || pseudoHires != oldPseudoHires) {
                        reconfigureDisplayForVideoMode();
                    }
                    return;
                }
        }
    }

    protected void writeOAMByte(int address, int value) {
        address &= 0x3FF;
        if (address < 512) {
            boardWriteOAM(address, (byte) value);
        } else {
            boardWriteOAM(512 + (address & 0x1F), (byte) value);
        }
    }

    protected void parseOAMLowEntry(int spriteIndex) {
        if (spriteIndex < 0 || spriteIndex >= 128) {
            return;
        }
        int base = spriteIndex * 4;
        objX[spriteIndex] = (objX[spriteIndex] & 0x100) | (boardReadOAM(base) & 0xFF);
        // Y ohne +1: der +1 Offset wird beim Rendering berücksichtigt
        objY[spriteIndex] = boardReadOAM(base + 1) & 0xFF;
        objChar[spriteIndex] = boardReadOAM(base + 2) & 0xFF;
        int attr = boardReadOAM(base + 3) & 0xFF;
        objNameSelect[spriteIndex] = attr & 0x01;
        objPalette[spriteIndex] = (attr >> 1) & 0x07;
        objPriority[spriteIndex] = (attr >> 4) & 0x03;
        objHFlip[spriteIndex] = (attr & 0x40) != 0;
        objVFlip[spriteIndex] = (attr & 0x80) != 0;
    }

    protected void parseOAMHighByte(int address) {
        int byteIndex = address & 0x1F;
        int val = boardReadOAM(512 + byteIndex) & 0xFF;
        int baseSprite = byteIndex * 4;
        for (int i = 0; i < 4 && (baseSprite + i) < 128; i++) {
            int sprite = baseSprite + i;
            int shift = i * 2;
            int bits = (val >> shift) & 0x03;
            objX[sprite] = (objX[sprite] & 0xFF) | ((bits & 1) << 8);
            objSize[sprite] = (bits & 2) != 0;
        }
    }

    public void startFrame() {
        timeOver = false;
        rangeOver = false;
        mosaicVCounter = 0;
        // Keep a raster snapshot for the PPU debugger.  HDMA changes scroll
        // registers during HBlank; one global value cannot describe a frame
        // with line-based parallax.
        for (int bg = 0; bg < 4; bg++) {
            for (int line = 0; line < bgHOffsetPerLine[bg].length; line++) {
                bgHOffsetPerLine[bg][line] = bgHOffset[bg];
                bgVOffsetPerLine[bg][line] = bgVOffset[bg];
            }
        }
        debugFrameCounter++;
        interlaceFrame = interlace;
        if (interlaceFrame) {
            interlaceField = !interlaceField;
        } else {
            interlaceField = false;
        }
        // SETINI is occasionally changed by code that is restored from a
        // state during VBlank. Verify the surface at a frame boundary too;
        // this is normally a no-op and guarantees that progressive HiRes is
        // never presented through a retained interlaced framebuffer.
        reconfigureDisplayForVideoMode();
    }

    public void startVisible() {
        oamAddress = oamBaseAddress;
        if (oamPriority) {
            oamFirstSprite = (oamBaseAddress >> 2) & 0x7F;
        } else {
            oamFirstSprite = 0;
        }
    }

    public void dot(int scanline, int dot) {}

    protected void updateMosaic(int scanline) {
        boolean anyMosaicEnabled =
                mosaicEnable[0] || mosaicEnable[1] || mosaicEnable[2] || mosaicEnable[3];
        if (scanline == 1) {
            mosaicVCounter = anyMosaicEnabled ? mosaicSize + 1 : 0;
        }
        if (mosaicVCounter != 0) {
            mosaicVCounter--;
            if (mosaicVCounter == 0) {
                mosaicVCounter = anyMosaicEnabled ? mosaicSize : 0;
            }
        }
    }

    protected int getMosaicVOffset() {
        return mosaicSize - mosaicVCounter;
    }

    public void renderScanline(int scanline) {
        if (displayDisable || !rendering) {
            renderBlankScanline(scanline);
            return;
        }
        int vdispHeight = getVBlankStart();
        if (scanline < 1 || scanline >= vdispHeight) {
            return;
        }
        for (int bg = 0; bg < 4; bg++) {
            bgHOffsetPerLine[bg][scanline] = bgHOffset[bg];
            bgVOffsetPerLine[bg][scanline] = bgVOffset[bg];
        }
        updateMosaic(scanline);
        int backdropColor = boardReadCGRAM(0) & 0x7FFF;
        if (USE_HIRES && isCurrentModeHires()) {
            renderScanlineHiresOutput(scanline, backdropColor);
        } else if (USE_HIRES) {
            renderScanlineLoresOnHiresDisplay(scanline, backdropColor);
        } else {
            renderScanlineLores(scanline, backdropColor);
        }
    }

    protected void renderScanlineLores(int scanline, int backdropColor) {
        initLoresBuffers(backdropColor);
        computeLayerWindowMasks();
        renderBackgrounds(scanline);
        renderOBJScanline(scanline);
        computeColorWindowMasks();
        compositeScanlineLores(scanline);
    }

    protected void renderScanlineLoresOnHiresDisplay(int scanline, int backdropColor) {
        initLoresBuffers(backdropColor);
        computeLayerWindowMasks();
        renderBackgrounds(scanline);
        renderOBJScanline(scanline);
        computeColorWindowMasks();
        compositeScanlineLoresDoubled(scanline);
    }

    protected void renderScanlineHiresOutput(int scanline, int backdropColor) {
        for (int x = 0; x < 512; x++) {
            hiresMainPixel[x] = backdropColor;
            hiresMainPriority[x] = 0;
            hiresMainSource[x] = SOURCE_BACKDROP;
            hiresMainPaletteIndex[x] = 0;
            hiresSubPixel[x] = backdropColor;
            hiresSubPriority[x] = 0;
            hiresSubSource[x] = SOURCE_BACKDROP;
        }
        initLoresBuffers(backdropColor);
        computeLayerWindowMasks();
        renderBackgroundsHires(scanline);
        renderOBJScanline(scanline);
        mergeOBJToHires();
        computeColorWindowMasks();
        compositeScanlineHires(scanline);
    }

    protected void initLoresBuffers(int backdropColor) {
        for (int x = 0; x < 256; x++) {
            mainScreenPixel[x] = backdropColor;
            mainScreenPriority[x] = 0;
            mainScreenSource[x] = SOURCE_BACKDROP;
            mainScreenPaletteIndex[x] = 0;
            subScreenPixel[x] = backdropColor;
            subScreenPriority[x] = 0;
            subScreenSource[x] = SOURCE_BACKDROP;
        }
    }

    protected void computeColorWindowMasks() {
        for (int x = 0; x < 256; x++) {
            colorWindowResult[x] = computeColorWindow(x);
        }
    }

    protected void renderBlankScanline(int scanline) {
        if (pixels == null) {
            return;
        }
        int vdispHeight = getVBlankStart();
        if (scanline < 1 || scanline >= vdispHeight) {
            return;
        }
        int y = getOutputY(scanline);
        if (USE_HIRES) {
            int idx = y * SCREEN_WIDTH_HIRES;
            for (int x = 0; x < SCREEN_WIDTH_HIRES; x++) {
                if (idx + x < pixels.length) {
                    pixels[idx + x] = 0xFF000000;
                }
            }
        } else {
            int idx = y * SCREEN_WIDTH;
            for (int x = 0; x < SCREEN_WIDTH; x++) {
                if (idx + x < pixels.length) {
                    pixels[idx + x] = 0xFF000000;
                }
            }
        }
    }

    protected void compositeScanlineLores(int scanline) {
        if (pixels == null) {
            return;
        }
        int y = getOutputY(scanline);
        if (y < 0 || y >= getOutputHeight()) {
            return;
        }
        int brightness = displayBrightness;
        int fixedColor = fixedColorR | (fixedColorG << 5) | (fixedColorB << 10);
        boolean hiresBlend = (bgMode == 5 || bgMode == 6 || pseudoHires);
        for (int x = 0; x < 256; x++) {
            int mainColor = mainScreenPixel[x];
            int mainSource = mainScreenSource[x];
            if (getClipBlack(x)) {
                mainColor = 0;
            }
            boolean layerEnablesMath = getLayerEnablesMath(mainSource, mainScreenPaletteIndex[x]);
            boolean mathPrevented = getMathPrevented(x);
            int finalColor = mainColor;
            if (layerEnablesMath && !mathPrevented) {
                int subColor;
                boolean subScreenOpaque;
                if (addSubscreen) {
                    subScreenOpaque = (subScreenSource[x] != SOURCE_BACKDROP);
                    subColor = subScreenOpaque ? subScreenPixel[x] : fixedColor;
                } else {
                    subColor = fixedColor;
                    subScreenOpaque = false;
                }
                finalColor =
                        performColorMath(mainColor, subColor, halfColorMath && subScreenOpaque);
            }
            int rgb32;
            if (hiresBlend && !layerEnablesMath) {
                rgb32 = applyBrightness(blendColors(finalColor, subScreenPixel[x]), brightness);
            } else {
                rgb32 = applyBrightness(finalColor, brightness);
            }
            int pixelIndex = y * SCREEN_WIDTH + x;
            if (pixelIndex < pixels.length) {
                pixels[pixelIndex] = rgb32;
            }
        }
    }

    protected void compositeScanlineLoresDoubled(int scanline) {
        if (pixels == null) {
            return;
        }
        int y = getOutputY(scanline);
        if (y < 0 || y >= getOutputHeight()) {
            return;
        }
        int brightness = displayBrightness;
        int fixedColor = fixedColorR | (fixedColorG << 5) | (fixedColorB << 10);
        for (int x = 0; x < 256; x++) {
            int mainColor = mainScreenPixel[x];
            int mainSource = mainScreenSource[x];
            if (getClipBlack(x)) {
                mainColor = 0;
            }
            boolean layerEnablesMath = getLayerEnablesMath(mainSource, mainScreenPaletteIndex[x]);
            boolean mathPrevented = getMathPrevented(x);
            int finalColor = mainColor;
            if (layerEnablesMath && !mathPrevented) {
                int subColor;
                boolean subScreenOpaque;
                if (addSubscreen) {
                    subScreenOpaque = (subScreenSource[x] != SOURCE_BACKDROP);
                    subColor = subScreenOpaque ? subScreenPixel[x] : fixedColor;
                } else {
                    subColor = fixedColor;
                    subScreenOpaque = false;
                }
                finalColor =
                        performColorMath(mainColor, subColor, halfColorMath && subScreenOpaque);
            }
            int rgb32 = applyBrightness(finalColor, brightness);
            int hx = x * 2;
            int idx = y * SCREEN_WIDTH_HIRES + hx;
            if (idx + 1 < pixels.length) {
                pixels[idx] = rgb32;
                pixels[idx + 1] = rgb32;
            }
        }
    }

    protected void compositeScanlineHires(int scanline) {
        if (pixels == null) {
            return;
        }
        int y = getOutputY(scanline);
        if (y < 0 || y >= getOutputHeight()) {
            return;
        }
        int brightness = displayBrightness;
        int fixedColor = fixedColorR | (fixedColorG << 5) | (fixedColorB << 10);
        int outY = y;
        for (int hx = 0; hx < 512; hx++) {
            int windowX = hx >> 1;
            int pixelColor;
            int pixelSource;
            int pixelPaletteIndex;
            if ((hx & 1) == 0) {
                pixelColor = hiresMainPixel[hx];
                pixelSource = hiresMainSource[hx];
                pixelPaletteIndex = hiresMainPaletteIndex[hx];
            } else {
                pixelColor = hiresSubPixel[hx];
                pixelSource = hiresSubSource[hx];
                pixelPaletteIndex = 0;
            }
            if (getClipBlack(windowX)) {
                pixelColor = 0;
            }
            if ((hx & 1) == 0) {
                boolean layerEnablesMath = getLayerEnablesMath(pixelSource, pixelPaletteIndex);
                boolean mathPrevented = getMathPrevented(windowX);
                if (layerEnablesMath && !mathPrevented) {
                    int subColor;
                    boolean subScreenOpaque;
                    if (addSubscreen) {
                        int subSource = hiresSubSource[hx | 1];
                        subScreenOpaque = (subSource != SOURCE_BACKDROP);
                        subColor = subScreenOpaque ? hiresSubPixel[hx | 1] : fixedColor;
                    } else {
                        subColor = fixedColor;
                        subScreenOpaque = false;
                    }
                    pixelColor =
                            performColorMath(
                                    pixelColor, subColor, halfColorMath && subScreenOpaque);
                }
            }
            int rgb32 = applyBrightness(pixelColor, brightness);
            int idx = outY * SCREEN_WIDTH_HIRES + hx;
            if (idx >= 0 && idx < pixels.length) {
                pixels[idx] = rgb32;
            }
        }
    }

    protected void mergeOBJToHires() {
        for (int x = 0; x < 256; x++) {
            if (mainScreenSource[x] == SOURCE_OBJ) {
                int hx = x * 2;
                if (mainScreenPriority[x] > hiresMainPriority[hx]) {
                    hiresMainPixel[hx] = mainScreenPixel[x];
                    hiresMainPriority[hx] = mainScreenPriority[x];
                    hiresMainSource[hx] = SOURCE_OBJ;
                    hiresMainPaletteIndex[hx] = mainScreenPaletteIndex[x];
                }
                if (mainScreenPriority[x] > hiresMainPriority[hx + 1]) {
                    hiresMainPixel[hx + 1] = mainScreenPixel[x];
                    hiresMainPriority[hx + 1] = mainScreenPriority[x];
                    hiresMainSource[hx + 1] = SOURCE_OBJ;
                    hiresMainPaletteIndex[hx + 1] = mainScreenPaletteIndex[x];
                }
            }
            if (subScreenSource[x] == SOURCE_OBJ) {
                int hx = x * 2;
                if (subScreenPriority[x] > hiresSubPriority[hx]) {
                    hiresSubPixel[hx] = subScreenPixel[x];
                    hiresSubPriority[hx] = subScreenPriority[x];
                    hiresSubSource[hx] = SOURCE_OBJ;
                }
                if (subScreenPriority[x] > hiresSubPriority[hx + 1]) {
                    hiresSubPixel[hx + 1] = subScreenPixel[x];
                    hiresSubPriority[hx + 1] = subScreenPriority[x];
                    hiresSubSource[hx + 1] = SOURCE_OBJ;
                }
            }
        }
    }

    protected void computeLayerWindowMasks() {
        for (int layer = 0; layer < 5; layer++) {
            for (int x = 0; x < 256; x++) {
                layerWindowMask[layer][x] = isWindowMasked(layer, x);
            }
        }
    }

    protected void renderBackgrounds(int scanline) {
        switch (bgMode) {
            case 0:
                if (debugBGEnabled[3]) {
                    renderBG(3, scanline, 2);
                }
                if (debugBGEnabled[2]) {
                    renderBG(2, scanline, 2);
                }
                if (debugBGEnabled[1]) {
                    renderBG(1, scanline, 2);
                }
                if (debugBGEnabled[0]) {
                    renderBG(0, scanline, 2);
                }
                break;
            case 1:
                if (debugBGEnabled[2]) {
                    renderBG(2, scanline, 2);
                }
                if (debugBGEnabled[1]) {
                    renderBG(1, scanline, 4);
                }
                if (debugBGEnabled[0]) {
                    renderBG(0, scanline, 4);
                }
                break;
            case 2:
                if (debugBGEnabled[1]) {
                    renderBGWithOPT(1, scanline, 4);
                }
                if (debugBGEnabled[0]) {
                    renderBGWithOPT(0, scanline, 4);
                }
                break;
            case 3:
                if (debugBGEnabled[1]) {
                    renderBG(1, scanline, 4);
                }
                if (debugBGEnabled[0]) {
                    renderBG(0, scanline, 8);
                }
                break;
            case 4:
                if (debugBGEnabled[1]) {
                    renderBGWithOPT(1, scanline, 2);
                }
                if (debugBGEnabled[0]) {
                    renderBG(0, scanline, 8);
                }
                break;
            case 5:
                if (debugBGEnabled[1]) {
                    renderBGMode5Lores(1, scanline, 2);
                }
                if (debugBGEnabled[0]) {
                    renderBGMode5Lores(0, scanline, 4);
                }
                break;
            case 6:
                if (debugBGEnabled[0]) {
                    renderBGWithOPT(0, scanline, 4);
                }
                break;
            case 7:
                if (debugBGEnabled[0]) {
                    renderMode7BG(0, scanline);
                }
                if (extBG && debugBGEnabled[1]) {
                    renderMode7BG(1, scanline);
                }
                break;
        }
    }

    protected void renderBackgroundsHires(int scanline) {
        switch (bgMode) {
            case 0:
                if (debugBGEnabled[3]) {
                    renderBG(3, scanline, 2);
                }
                if (debugBGEnabled[2]) {
                    renderBG(2, scanline, 2);
                }
                if (debugBGEnabled[1]) {
                    renderBG(1, scanline, 2);
                }
                if (debugBGEnabled[0]) {
                    renderBG(0, scanline, 2);
                }
                upscaleLoresToHires();
                break;
            case 1:
                if (debugBGEnabled[2]) {
                    renderBG(2, scanline, 2);
                }
                if (debugBGEnabled[1]) {
                    renderBG(1, scanline, 4);
                }
                if (debugBGEnabled[0]) {
                    renderBG(0, scanline, 4);
                }
                upscaleLoresToHires();
                break;
            case 2:
                if (debugBGEnabled[1]) {
                    renderBGWithOPT(1, scanline, 4);
                }
                if (debugBGEnabled[0]) {
                    renderBGWithOPT(0, scanline, 4);
                }
                upscaleLoresToHires();
                break;
            case 3:
                if (debugBGEnabled[1]) {
                    renderBG(1, scanline, 4);
                }
                if (debugBGEnabled[0]) {
                    renderBG(0, scanline, 8);
                }
                upscaleLoresToHires();
                break;
            case 4:
                if (debugBGEnabled[1]) {
                    renderBGWithOPT(1, scanline, 2);
                }
                if (debugBGEnabled[0]) {
                    renderBG(0, scanline, 8);
                }
                upscaleLoresToHires();
                break;
            case 5:
                if (debugBGEnabled[1]) {
                    renderBGMode5Hires(1, scanline, 2);
                }
                if (debugBGEnabled[0]) {
                    renderBGMode5Hires(0, scanline, 4);
                }
                break;
            case 6:
                if (debugBGEnabled[0]) {
                    renderBGWithOPT(0, scanline, 4);
                }
                upscaleLoresToHires();
                break;
            case 7:
                if (debugBGEnabled[0]) {
                    renderMode7BG(0, scanline);
                }
                if (extBG && debugBGEnabled[1]) {
                    renderMode7BG(1, scanline);
                }
                upscaleLoresToHires();
                break;
        }
    }

    protected void upscaleLoresToHires() {
        for (int x = 255; x >= 0; x--) {
            int hx = x * 2;
            hiresMainPixel[hx] = mainScreenPixel[x];
            hiresMainPixel[hx + 1] = mainScreenPixel[x];
            hiresMainPriority[hx] = mainScreenPriority[x];
            hiresMainPriority[hx + 1] = mainScreenPriority[x];
            hiresMainSource[hx] = mainScreenSource[x];
            hiresMainSource[hx + 1] = mainScreenSource[x];
            hiresMainPaletteIndex[hx] = mainScreenPaletteIndex[x];
            hiresMainPaletteIndex[hx + 1] = mainScreenPaletteIndex[x];
            hiresSubPixel[hx] = subScreenPixel[x];
            hiresSubPixel[hx + 1] = subScreenPixel[x];
            hiresSubPriority[hx] = subScreenPriority[x];
            hiresSubPriority[hx + 1] = subScreenPriority[x];
            hiresSubSource[hx] = subScreenSource[x];
            hiresSubSource[hx + 1] = subScreenSource[x];
        }
    }

    protected void applyBGPixel(int x, int snesColor, int priority, int bg, int palette) {
        int layerSource = SOURCE_BG1 + bg;
        if (mainScreenEnable[bg]) {
            boolean masked = mainScreenWindowEnable[bg] && layerWindowMask[bg][x];
            if (!masked && priority > mainScreenPriority[x]) {
                mainScreenPixel[x] = snesColor;
                mainScreenPriority[x] = priority;
                mainScreenSource[x] = layerSource;
                mainScreenPaletteIndex[x] = palette;
            }
        }
        if (subScreenEnable[bg]) {
            boolean masked = subScreenWindowEnable[bg] && layerWindowMask[bg][x];
            if (!masked && priority > subScreenPriority[x]) {
                subScreenPixel[x] = snesColor;
                subScreenPriority[x] = priority;
                subScreenSource[x] = layerSource;
            }
        }
    }

    protected void applyBGPixelMode5Lores(
            int hiresX, int snesColor, int priority, int bg, int palette) {
        int outputX = hiresX >> 1;
        if (outputX < 0 || outputX >= 256) {
            return;
        }
        int layerSource = SOURCE_BG1 + bg;
        if ((hiresX & 1) == 0) {
            if (mainScreenEnable[bg]) {
                boolean masked = mainScreenWindowEnable[bg] && layerWindowMask[bg][outputX];
                if (!masked && priority > mainScreenPriority[outputX]) {
                    mainScreenPixel[outputX] = snesColor;
                    mainScreenPriority[outputX] = priority;
                    mainScreenSource[outputX] = layerSource;
                    mainScreenPaletteIndex[outputX] = palette;
                }
            }
        } else {
            if (subScreenEnable[bg]) {
                boolean masked = subScreenWindowEnable[bg] && layerWindowMask[bg][outputX];
                if (!masked && priority > subScreenPriority[outputX]) {
                    subScreenPixel[outputX] = snesColor;
                    subScreenPriority[outputX] = priority;
                    subScreenSource[outputX] = layerSource;
                }
            }
        }
    }

    protected void applyBGPixelMode5Hires(
            int hiresX, int snesColor, int priority, int bg, int palette) {
        if (hiresX < 0 || hiresX >= 512) {
            return;
        }
        int layerSource = SOURCE_BG1 + bg;
        int windowX = hiresX >> 1;
        if ((hiresX & 1) == 0) {
            if (mainScreenEnable[bg]) {
                boolean masked = mainScreenWindowEnable[bg] && layerWindowMask[bg][windowX];
                if (!masked && priority > hiresMainPriority[hiresX]) {
                    hiresMainPixel[hiresX] = snesColor;
                    hiresMainPriority[hiresX] = priority;
                    hiresMainSource[hiresX] = layerSource;
                    hiresMainPaletteIndex[hiresX] = palette;
                }
            }
        } else {
            if (subScreenEnable[bg]) {
                boolean masked = subScreenWindowEnable[bg] && layerWindowMask[bg][windowX];
                if (!masked && priority > hiresSubPriority[hiresX]) {
                    hiresSubPixel[hiresX] = snesColor;
                    hiresSubPriority[hiresX] = priority;
                    hiresSubSource[hiresX] = layerSource;
                }
            }
        }
    }

    protected int calcTileAddress(int tiledataAddr, int tileNum, int fineY, int bpp) {
        int tileAddrShift;
        switch (bpp) {
            case 2:
                tileAddrShift = 3;
                break;
            case 4:
                tileAddrShift = 4;
                break;
            case 8:
                tileAddrShift = 5;
                break;
            default:
                tileAddrShift = 3;
                break;
        }
        int characterMask = VRAM_MASK >> tileAddrShift;
        int characterIndex = tiledataAddr >> tileAddrShift;
        int origin = (tileNum + characterIndex) & characterMask;
        return (origin << tileAddrShift) + fineY;
    }

    protected int computePalette(int bg, int bpp, int palGroup, int colorIndex) {
        switch (bpp) {
            case 2:
                {
                    int paletteBase = (bgMode == 0) ? (bg * 32) : 0;
                    return paletteBase + palGroup * 4 + colorIndex;
                }
            case 4:
                {
                    int paletteBase = (bgMode == 0) ? (bg * 32) : 0;
                    return paletteBase + palGroup * 16 + colorIndex;
                }
            case 8:
                return colorIndex;
            default:
                return colorIndex;
        }
    }

    protected int fetchTilePixel(int tileAddress, int fineX, int bpp) {
        int color = 0;
        int bitShift = 7 - fineX;
        int word0 = boardReadVRAM(tileAddress & VRAM_MASK);
        color |= ((word0 >> bitShift) & 1);
        color |= ((word0 >> (bitShift + 8)) & 1) << 1;
        if (bpp >= 4) {
            int word1 = boardReadVRAM((tileAddress + 8) & VRAM_MASK);
            color |= ((word1 >> bitShift) & 1) << 2;
            color |= ((word1 >> (bitShift + 8)) & 1) << 3;
        }
        if (bpp >= 8) {
            int word2 = boardReadVRAM((tileAddress + 16) & VRAM_MASK);
            color |= ((word2 >> bitShift) & 1) << 4;
            color |= ((word2 >> (bitShift + 8)) & 1) << 5;
            int word3 = boardReadVRAM((tileAddress + 24) & VRAM_MASK);
            color |= ((word3 >> bitShift) & 1) << 6;
            color |= ((word3 >> (bitShift + 8)) & 1) << 7;
        }
        return color;
    }

    protected int directColor(int palGroup, int color) {
        int r = ((color & 0x07) << 2) | ((palGroup & 1) << 1);
        int g = (((color >> 3) & 0x07) << 2) | (((palGroup >> 1) & 1) << 1);
        int b = (((color >> 6) & 0x03) << 3) | (((palGroup >> 2) & 1) << 2);
        return (b << 10) | (g << 5) | r;
    }

    protected void renderBGMode5Core(int bg, int scanline, int bpp, Mode5PixelApplier applier) {
        int y = getRenderY(scanline);
        int effectiveY = y;
        if (mosaicEnable[bg] && mosaicSize > 1) {
            effectiveY = y - getMosaicVOffset();
        }
        int hscroll = bgHOffset[bg];
        int vscroll = bgVOffset[bg];
        boolean tallTile = bgTileSize[bg];
        int screenAddr = bgScreenAddress[bg];
        int tiledataAddr = bgTiledataAddress[bg];
        int screenSz = bgScreenSize[bg];
        int hScreenBit = (screenSz & 1) != 0 ? 1 : 0;
        int vScreenBit = (screenSz & 2) != 0 ? 1 : 0;
        int vTileShift = tallTile ? 1 : 0;
        int hsize = 512 << hScreenBit;
        int vsize = 256 << vTileShift << vScreenBit;
        int[] priorities = bgPriorities[bg];
        for (int hx = 0; hx < 512; hx++) {
            int px = (hx + (hscroll << 1)) & (hsize - 1);
            int py = (effectiveY + vscroll) & (vsize - 1);
            int tileColumn = px >> 4;
            int subTileX = (px >> 3) & 1;
            int fineX = px & 7;
            int ntTileY, fineY;
            if (tallTile) {
                ntTileY = py >> 4;
                fineY = py & 15;
            } else {
                ntTileY = py >> 3;
                fineY = py & 7;
            }
            int screenOffset = 0;
            int ntX5 = tileColumn & 31;
            int ntY5 = ntTileY & 31;
            if (hScreenBit != 0 && (tileColumn & 32) != 0) {
                screenOffset += 0x400;
            }
            if (vScreenBit != 0 && (ntTileY & 32) != 0) {
                screenOffset += hScreenBit != 0 ? 0x800 : 0x400;
            }
            int ntAddr = screenAddr + screenOffset + ntY5 * 32 + ntX5;
            int ntWord = boardReadVRAM(ntAddr & VRAM_MASK);
            int tileNum = ntWord & 0x03FF;
            int palGroup = (ntWord >> 10) & 0x07;
            boolean priorityBit = (ntWord & 0x2000) != 0;
            boolean hMirror = (ntWord & 0x4000) != 0;
            boolean vMirror = (ntWord & 0x8000) != 0;
            if (tallTile) {
                if ((fineY >= 8) != vMirror) {
                    tileNum += 16;
                }
                fineY &= 7;
            }
            if (subTileX == 0) {
                if (hMirror) {
                    tileNum += 1;
                }
            } else {
                if (!hMirror) {
                    tileNum += 1;
                }
            }
            if (vMirror) {
                fineY = 7 - fineY;
            }
            if (hMirror) {
                fineX = 7 - fineX;
            }
            int tileAddress = calcTileAddress(tiledataAddr, tileNum, fineY, bpp);
            int color = fetchTilePixel(tileAddress, fineX, bpp);
            if (color == 0) {
                continue;
            }
            int priority = priorities[priorityBit ? 0 : 1];
            int palette = computePalette(bg, bpp, palGroup, color);
            int snesColor = boardReadCGRAM(palette & 0xFF) & 0x7FFF;
            applier.apply(hx, snesColor, priority, bg, palette);
        }
    }

    @FunctionalInterface
    protected interface Mode5PixelApplier {

        void apply(int hiresX, int snesColor, int priority, int bg, int palette);
    }

    protected void renderBG(int bg, int scanline, int bpp) {
        int y = getRenderY(scanline);
        int effectiveY = y;
        if (mosaicEnable[bg] && mosaicSize > 1) {
            effectiveY = y - getMosaicVOffset();
        }

        int hscroll = bgHOffset[bg];
        int vscroll = bgVOffset[bg];
        boolean largeTile = bgTileSize[bg];
        int screenAddr = bgScreenAddress[bg];
        int tiledataAddr = bgTiledataAddress[bg];
        int screenSz = bgScreenSize[bg];

        int hScreenBit = (screenSz & 1) != 0 ? 1 : 0;
        int vScreenBit = (screenSz & 2) != 0 ? 1 : 0;
        int tileShift = largeTile ? 1 : 0;
        int hsize = 256 << tileShift << hScreenBit;
        int vsize = 256 << tileShift << vScreenBit;

        int[] priorities = bgPriorities[bg];

        int mosaicH = (mosaicEnable[bg] && mosaicSize > 1) ? mosaicSize : 0;
        int lastMosaicGroup = -1;
        int mosaicSnesColor = 0, mosaicPriority = 0, mosaicPalette = 0;
        boolean mosaicTransparent = true;

        for (int x = 0; x < 256; x++) {
            int effectiveX = x;
            if (mosaicH > 0) {
                effectiveX = (x / mosaicH) * mosaicH;
                int group = x / mosaicH;
                if (group == lastMosaicGroup) {
                    if (!mosaicTransparent) {
                        applyBGPixel(x, mosaicSnesColor, mosaicPriority, bg, mosaicPalette);
                    }
                    continue;
                }
                lastMosaicGroup = group;
            }

            int px = (effectiveX + hscroll) & (hsize - 1);
            int py = (effectiveY + vscroll) & (vsize - 1);

            int ntTileX, ntTileY, fineX, fineY;
            if (largeTile) {
                ntTileX = px >> 4;
                ntTileY = py >> 4;
                fineX = px & 15;
                fineY = py & 15;
            } else {
                ntTileX = px >> 3;
                ntTileY = py >> 3;
                fineX = px & 7;
                fineY = py & 7;
            }

            int screenOffset = 0;
            int ntX5 = ntTileX & 31;
            int ntY5 = ntTileY & 31;
            if (hScreenBit != 0 && (ntTileX & 32) != 0) {
                screenOffset += 0x400;
            }
            if (vScreenBit != 0 && (ntTileY & 32) != 0) {
                screenOffset += hScreenBit != 0 ? 0x800 : 0x400;
            }

            int ntAddr = screenAddr + screenOffset + ntY5 * 32 + ntX5;
            int ntWord = boardReadVRAM(ntAddr & VRAM_MASK);

            int tileNum = ntWord & 0x03FF;
            int palGroup = (ntWord >> 10) & 0x07;
            boolean priorityBit = (ntWord & 0x2000) != 0;
            boolean hMirror = (ntWord & 0x4000) != 0;
            boolean vMirror = (ntWord & 0x8000) != 0;

            if (largeTile) {
                if ((fineX >= 8) != hMirror) {
                    tileNum += 1;
                }
                if ((fineY >= 8) != vMirror) {
                    tileNum += 16;
                }
                fineX &= 7;
                fineY &= 7;
            }

            if (vMirror) {
                fineY = 7 - fineY;
            }
            if (hMirror) {
                fineX = 7 - fineX;
            }

            int tileAddress = calcTileAddress(tiledataAddr, tileNum, fineY, bpp);
            int color = fetchTilePixel(tileAddress, fineX, bpp);

            if (color == 0) {
                if (mosaicH > 0) {
                    mosaicTransparent = true;
                }
                continue;
            }

            int priority = priorities[priorityBit ? 0 : 1];
            int palette = computePalette(bg, bpp, palGroup, color);

            int snesColor;
            if (bpp == 8 && directColorMode && bg == 0) {
                snesColor = directColor(palGroup, color);
            } else {
                snesColor = boardReadCGRAM(palette & 0xFF) & 0x7FFF;
            }

            if (mosaicH > 0) {
                mosaicTransparent = false;
                mosaicSnesColor = snesColor;
                mosaicPriority = priority;
                mosaicPalette = palette;
            }

            applyBGPixel(x, snesColor, priority, bg, palette);
        }
    }

    protected void renderBGWithOPT(int bg, int scanline, int bpp) {
        int y = getRenderY(scanline);
        int effectiveY = y;
        if (mosaicEnable[bg] && mosaicSize > 1) {
            effectiveY = y - getMosaicVOffset();
        }

        int hscroll = bgHOffset[bg];
        int vscroll = bgVOffset[bg];
        boolean largeTile = bgTileSize[bg];
        int screenAddr = bgScreenAddress[bg];
        int tiledataAddr = bgTiledataAddress[bg];
        int screenSz = bgScreenSize[bg];

        int bg3HScroll = bgHOffset[2];
        int bg3VScroll = bgVOffset[2];
        int bg3ScreenAddr = bgScreenAddress[2];
        int bg3ScreenSz = bgScreenSize[2];

        int hScreenBit = (screenSz & 1) != 0 ? 1 : 0;
        int vScreenBit = (screenSz & 2) != 0 ? 1 : 0;
        int tileShift = largeTile ? 1 : 0;
        int hsize = 256 << tileShift << hScreenBit;
        int vsize = 256 << tileShift << vScreenBit;

        int[] priorities = bgPriorities[bg];

        int mosaicH = (mosaicEnable[bg] && mosaicSize > 1) ? mosaicSize : 0;
        int lastMosaicGroup = -1;
        int mosaicSnesColor = 0, mosaicPriority = 0, mosaicPalette = 0;
        boolean mosaicTransparent = true;

        for (int x = 0; x < 256; x++) {
            int effectiveX = x;
            if (mosaicH > 0) {
                effectiveX = (x / mosaicH) * mosaicH;
                int group = x / mosaicH;
                if (group == lastMosaicGroup) {
                    if (!mosaicTransparent) {
                        applyBGPixel(x, mosaicSnesColor, mosaicPriority, bg, mosaicPalette);
                    }
                    continue;
                }
                lastMosaicGroup = group;
            }

            int hOff = hscroll;
            int vOff = vscroll;

            // OPT uses BG3 tile N as the offset for visible BG1/BG2 tile
            // N + 1.  The first partial visible tile is never offset.
            // Crucially, N is counted from the *screen's* left edge, not
            // from the target BG's coarse H scroll.  Including hscroll here
            // makes the lookup table slide underneath the image whenever the
            // player banks, producing a hard vertical seam in Star Fox.
            int fineHScroll = hscroll & 7;
            int firstOffsetPixel = 8 - fineHScroll;
            if (effectiveX >= firstOffsetPixel) {
                int offsetTile = (effectiveX - firstOffsetPixel) >> 3;
                int optValid = 1 << (13 + bg);
                int optH =
                        fetchBG3OPTWord(
                                bg3ScreenAddr, bg3ScreenSz, offsetTile, bg3HScroll, bg3VScroll, 0);
                int optV =
                        fetchBG3OPTWord(
                                bg3ScreenAddr, bg3ScreenSz, offsetTile, bg3HScroll, bg3VScroll, 8);

                if (bgMode == 4) {
                    // Mode 4: Ein einzelnes OPT-Wort, Bit 15 entscheidet H oder V
                    if ((optH & optValid) != 0) {
                        if ((optH & 0x8000) == 0) {
                            // H-Offset: Bits 3-9 aus OPT, Bits 0-2 aus originalem hscroll
                            hOff = (optH & 0x3F8) | (hscroll & 7);
                        } else {
                            // V-Offset: Bit 15 nicht in den Offset übernehmen
                            vOff = optH & 0x3FF;
                        }
                    }
                } else {
                    // Mode 2 und 6: Separate H- und V-OPT-Wörter
                    if ((optH & optValid) != 0) {
                        hOff = (optH & 0x3F8) | (hscroll & 7);
                    }
                    if ((optV & optValid) != 0) {
                        vOff = optV & 0x3FF;
                    }
                }
            }

            int px = (effectiveX + hOff) & (hsize - 1);
            int py = (effectiveY + vOff) & (vsize - 1);

            int ntTileX, ntTileY, fineX, fineY;
            if (largeTile) {
                ntTileX = px >> 4;
                ntTileY = py >> 4;
                fineX = px & 15;
                fineY = py & 15;
            } else {
                ntTileX = px >> 3;
                ntTileY = py >> 3;
                fineX = px & 7;
                fineY = py & 7;
            }

            int screenOffset = 0;
            int ntX5 = ntTileX & 31;
            int ntY5 = ntTileY & 31;
            if (hScreenBit != 0 && (ntTileX & 32) != 0) {
                screenOffset += 0x400;
            }
            if (vScreenBit != 0 && (ntTileY & 32) != 0) {
                screenOffset += hScreenBit != 0 ? 0x800 : 0x400;
            }

            int ntAddr = screenAddr + screenOffset + ntY5 * 32 + ntX5;
            int ntWord = boardReadVRAM(ntAddr & VRAM_MASK);

            int tileNum = ntWord & 0x03FF;
            int palGroup = (ntWord >> 10) & 0x07;
            boolean priorityBit = (ntWord & 0x2000) != 0;
            boolean hMirror = (ntWord & 0x4000) != 0;
            boolean vMirror = (ntWord & 0x8000) != 0;

            if (largeTile) {
                if ((fineX >= 8) != hMirror) {
                    tileNum += 1;
                }
                if ((fineY >= 8) != vMirror) {
                    tileNum += 16;
                }
                fineX &= 7;
                fineY &= 7;
            }

            if (vMirror) {
                fineY = 7 - fineY;
            }
            if (hMirror) {
                fineX = 7 - fineX;
            }

            int tileAddress = calcTileAddress(tiledataAddr, tileNum, fineY, bpp);
            int color = fetchTilePixel(tileAddress, fineX, bpp);

            if (color == 0) {
                if (mosaicH > 0) {
                    mosaicTransparent = true;
                }
                continue;
            }

            int priority = priorities[priorityBit ? 0 : 1];
            int palette = computePalette(bg, bpp, palGroup, color);

            int snesColor;
            if (bpp == 8 && directColorMode && bg == 0) {
                snesColor = directColor(palGroup, color);
            } else {
                snesColor = boardReadCGRAM(palette & 0xFF) & 0x7FFF;
            }

            if (mosaicH > 0) {
                mosaicTransparent = false;
                mosaicSnesColor = snesColor;
                mosaicPriority = priority;
                mosaicPalette = palette;
            }

            applyBGPixel(x, snesColor, priority, bg, palette);
        }
    }

    protected int fetchBG3OPTWord(
            int screenAddr, int screenSize, int column, int hscroll, int vscroll, int yOffset) {
        // H-Koordinate: Tile-Spalte * 8 + obere Bits des BG3-HScrolls
        int hoffset = column * 8 + (hscroll & ~7);
        // In Modes 2/4/6 the BG3 entries are an offset table, not a visible
        // background.  Its row is selected solely by BG3's vertical scroll;
        // it must not advance with the scanline currently being drawn.  Using
        // scanline here makes each eight-pixel screen band consume a different
        // row of arbitrary tile data, while the standalone PPU debugger still
        // appears correct because it renders the raw backgrounds directly.
        int voffset = yOffset + vscroll;

        int tileX = hoffset >> 3;
        int tileY = voffset >> 3;

        int hScreenBit = (screenSize & 1) != 0 ? 1 : 0;
        int vScreenBit = (screenSize & 2) != 0 ? 1 : 0;

        int screenOffset = 0;
        int ntX5 = tileX & 31;
        int ntY5 = tileY & 31;
        if (hScreenBit != 0 && (tileX & 32) != 0) {
            screenOffset += 0x400;
        }
        if (vScreenBit != 0 && (tileY & 32) != 0) {
            screenOffset += hScreenBit != 0 ? 0x800 : 0x400;
        }

        int addr = screenAddr + screenOffset + ntY5 * 32 + ntX5;
        return boardReadVRAM(addr & VRAM_MASK);
    }

    protected void renderBGMode5Lores(int bg, int scanline, int bpp) {
        renderBGMode5Core(bg, scanline, bpp, this::applyBGPixelMode5Lores);
    }

    protected void renderBGMode5Hires(int bg, int scanline, int bpp) {
        renderBGMode5Core(bg, scanline, bpp, this::applyBGPixelMode5Hires);
    }

    protected void renderMode7BG(int bg, int scanline) {
        int a = (short) m7a;
        int b = (short) m7b;
        int c = (short) m7c;
        int d = (short) m7d;
        // M7X/M7Y and the two scroll registers are signed 13-bit values.
        // Keep them signed before calculating the clipped 11-bit difference;
        // treating e.g. -$0080 as +$0380 breaks Mario Kart's perspective.
        int hcenter = signExtend13(m7x);
        int vcenter = signExtend13(m7y);
        int hoffset = hoffsetMode7;
        int voffset = voffsetMode7;
        int y = getRenderY(scanline);
        if (mosaicEnable[0] && mosaicSize > 1) {
            y = scanline - getMosaicVOffset();
        }
        if (vflipMode7) {
            y = 255 - y;
        }
        int hDiff = hoffset - hcenter;
        int vDiff = voffset - vcenter;
        // JGenesis' clip_i11: preserve the low ten magnitude bits, but take
        // the sign from the full signed intermediate. This deliberately is
        // not a normal 11-bit sign extension.
        int clipH = (hDiff & 0x3FF) | (hDiff < 0 ? ~0x3FF : 0);
        int clipV = (vDiff & 0x3FF) | (vDiff < 0 ? ~0x3FF : 0);
        int originX = ((a * clipH) & ~63) + ((b * clipV) & ~63) + ((b * y) & ~63) + (hcenter << 8);
        int originY = ((c * clipH) & ~63) + ((d * clipV) & ~63) + ((d * y) & ~63) + (vcenter << 8);
        int[] bgPrio = bgPriorities[bg];
        boolean mosaicActive = mosaicEnable[bg] && mosaicSize > 1;
        for (int x = 0; x < 256; x++) {
            int sx = mosaicActive ? (x / mosaicSize) * mosaicSize : x;
            if (hflipMode7) {
                sx = 255 - sx;
            }
            int pixelX = (originX + a * sx) >> 8;
            int pixelY = (originY + c * sx) >> 8;
            boolean outOfBounds = ((pixelX | pixelY) & ~1023) != 0;
            if (outOfBounds) {
                switch (repeatMode7) {
                    case 0:
                    case 1:
                        pixelX &= 1023;
                        pixelY &= 1023;
                        break;
                    case 2:
                        continue;
                    case 3:
                        {
                            int fxp = pixelX & 7, fyp = pixelY & 7;
                            int pa = (boardReadVRAM(((fyp << 3) | fxp) & VRAM_MASK) >> 8) & 0xFF;
                            if (bg == 1) {
                                boolean pb = (pa & 0x80) != 0;
                                pa &= 0x7F;
                                if (pa == 0) {
                                    continue;
                                }
                                applyBGPixel(
                                        x,
                                        boardReadCGRAM(pa & 0xFF) & 0x7FFF,
                                        bgPrio[pb ? 0 : 1],
                                        bg,
                                        pa);
                            } else {
                                if (pa == 0) {
                                    continue;
                                }
                                applyBGPixel(
                                        x, boardReadCGRAM(pa & 0xFF) & 0x7FFF, bgPrio[0], bg, pa);
                            }
                            continue;
                        }
                    default:
                        continue;
                }
            }
            int tileX = (pixelX >> 3) & 127;
            int tileY = (pixelY >> 3) & 127;
            int tile = boardReadVRAM(((tileY << 7) | tileX) & VRAM_MASK) & 0xFF;
            int fxp = pixelX & 7, fyp = pixelY & 7;
            int palette = (boardReadVRAM(((tile << 6) | (fyp << 3) | fxp) & VRAM_MASK) >> 8) & 0xFF;
            if (bg == 1) {
                boolean pb = (palette & 0x80) != 0;
                palette &= 0x7F;
                if (palette == 0) {
                    continue;
                }
                applyBGPixel(
                        x,
                        boardReadCGRAM(palette & 0xFF) & 0x7FFF,
                        bgPrio[pb ? 0 : 1],
                        bg,
                        palette);
            } else {
                if (palette == 0) {
                    continue;
                }
                int sc =
                        directColorMode
                                ? directColor(0, palette)
                                : (boardReadCGRAM(palette & 0xFF) & 0x7FFF);
                applyBGPixel(x, sc, bgPrio[0], bg, palette);
            }
        }
    }

    protected boolean isVRAMWriteAllowed() {
        return displayDisable
                || snes.currentScanline >= snes.vblankStartLine
                || snes.currentDot >= SNES.HBLANK_START_DOT;
    }

    protected int signExtend13(int val) {
        val &= 0x1FFF;
        if ((val & 0x1000) != 0) {
            val |= ~0x1FFF;
        }
        return val;
    }

    protected void renderOBJScanline(int scanline) {
        if (!debugOBJEnabled) {
            return;
        }
        int y = scanline;
        int[] itemSprites = new int[32];
        int itemCount = 0;
        for (int n = 0; n < 128; n++) {
            int sprite = (oamFirstSprite + n) & 127;
            int sprHeight = getObjHeight(sprite);
            int effectiveHeight = objInterlace ? (sprHeight >> 1) : sprHeight;
            int sprY = objY[sprite];
            // FIX: Sprite erscheint eine Zeile nach Y-Koordinate (Referenz: y in [sprY,
            // sprY+height))
            // scanline ist 1-basiert, Referenz verwendet 0-basiertes scanline-1
            int dy = ((y - 1) - sprY) & 0xFF;
            if (dy >= effectiveHeight) {
                continue;
            }
            // Sprites die vollständig außerhalb des sichtbaren Bereichs sind überspringen
            int sprX = objX[sprite];
            if (sprX >= 256) {
                sprX -= 512;
            }
            int sprWidth = getObjWidth(sprite);
            if (sprX + sprWidth <= 0 || sprX >= 256) {
                // Trotzdem für rangeOver zählen
            }
            if (itemCount >= 32) {
                rangeOver = true;
                break;
            }
            itemSprites[itemCount++] = sprite;
        }
        int[] objColorBuf = new int[256];
        int[] objPrioBuf = new int[256];
        int[] objPalBuf = new int[256];
        boolean[] objOpaque = new boolean[256];
        int tileCount = 0;
        for (int i = itemCount - 1; i >= 0; i--) {
            int sprite = itemSprites[i];
            int sprWidth = getObjWidth(sprite);
            int sprHeight = getObjHeight(sprite);
            // FIX: row mit (y-1)-sprY berechnen
            int row = ((y - 1) - objY[sprite]) & 0xFF;
            if (objVFlip[sprite]) {
                row = (sprHeight - 1) - row;
            }
            if (objInterlace) {
                row <<= 1;
            }
            int tileWidth = sprWidth >> 3;
            int chrX = objChar[sprite] & 0x0F;
            int chrY = ((objChar[sprite] >> 4) + ((row >> 3) & 0x0F)) & 0x0F;
            int tiledataAddr = objTiledataAddress;
            if (objNameSelect[sprite] != 0) {
                tiledataAddr += (1 + objNameSelect2) << 12;
            }
            int sx = objX[sprite];
            if (sx >= 256) {
                sx -= 512;
            }
            int spritePriority = objPriority[sprite];
            int spritePalette = 128 + (objPalette[sprite] << 4);
            boolean hflip = objHFlip[sprite];
            for (int tx = 0; tx < tileWidth; tx++) {
                int tileScreenX = sx + (tx << 3);
                if (tileScreenX < -7 || tileScreenX >= 256) {
                    continue;
                }
                if (tileCount >= 34) {
                    timeOver = true;
                    break;
                }
                tileCount++;
                int mx = hflip ? (tileWidth - 1 - tx) : tx;
                int charIndex = (chrY << 4) + ((chrX + mx) & 0x0F);
                int addr = tiledataAddr + (charIndex << 4) + (row & 7);
                int dataLo = boardReadVRAM(addr & VRAM_MASK);
                int dataHi = boardReadVRAM((addr + 8) & VRAM_MASK);
                for (int px = 0; px < 8; px++) {
                    int screenX = tileScreenX + px;
                    if (screenX < 0 || screenX >= 256) {
                        continue;
                    }
                    int shift = hflip ? px : (7 - px);
                    int color =
                            ((dataLo >> shift) & 1)
                                    | (((dataLo >> (shift + 8)) & 1) << 1)
                                    | (((dataHi >> shift) & 1) << 2)
                                    | (((dataHi >> (shift + 8)) & 1) << 3);
                    if (color == 0) {
                        continue;
                    }
                    objOpaque[screenX] = true;
                    objColorBuf[screenX] = boardReadCGRAM((spritePalette + color) & 0xFF) & 0x7FFF;
                    objPrioBuf[screenX] = spritePriority;
                    objPalBuf[screenX] = spritePalette + color;
                }
            }
            if (tileCount >= 34) {
                break;
            }
        }
        for (int x = 0; x < 256; x++) {
            if (!objOpaque[x]) {
                continue;
            }
            int priority = objPriorities[objPrioBuf[x]];
            int snesColor = objColorBuf[x];
            int palette = objPalBuf[x];
            if (mainScreenEnable[4]) {
                boolean masked = mainScreenWindowEnable[4] && layerWindowMask[4][x];
                if (!masked && priority > mainScreenPriority[x]) {
                    mainScreenPixel[x] = snesColor;
                    mainScreenPriority[x] = priority;
                    mainScreenSource[x] = SOURCE_OBJ;
                    mainScreenPaletteIndex[x] = palette;
                }
            }
            if (subScreenEnable[4]) {
                boolean masked = subScreenWindowEnable[4] && layerWindowMask[4][x];
                if (!masked && priority > subScreenPriority[x]) {
                    subScreenPixel[x] = snesColor;
                    subScreenPriority[x] = priority;
                    subScreenSource[x] = SOURCE_OBJ;
                }
            }
        }
    }

    protected boolean isWindowMasked(int layer, int x) {
        boolean w1e = windowEnable[layer][0];
        boolean w2e = windowEnable[layer][1];
        if (!w1e && !w2e) {
            return false;
        }
        boolean w1in = (x >= window1Left && x <= window1Right);
        boolean w2in = (x >= window2Left && x <= window2Right);
        if (windowInvert[layer][0]) {
            w1in = !w1in;
        }
        if (windowInvert[layer][1]) {
            w2in = !w2in;
        }
        if (w1e && !w2e) {
            return w1in;
        }
        if (!w1e && w2e) {
            return w2in;
        }
        switch (windowMaskLogic[layer]) {
            case 0:
                return w1in | w2in;
            case 1:
                return w1in & w2in;
            case 2:
                return w1in ^ w2in;
            case 3:
                return !(w1in ^ w2in);
            default:
                return false;
        }
    }

    protected boolean computeColorWindow(int x) {
        return isWindowMasked(5, x);
    }

    protected boolean getClipBlack(int x) {
        switch (clipToBlackMode) {
            case 0:
                return false;
            case 1:
                return !colorWindowResult[x];
            case 2:
                return colorWindowResult[x];
            case 3:
                return true;
            default:
                return false;
        }
    }

    protected boolean getLayerEnablesMath(int source, int paletteIndex) {
        switch (source) {
            case SOURCE_BG1:
                return colorMathLayer[0];
            case SOURCE_BG2:
                return colorMathLayer[1];
            case SOURCE_BG3:
                return colorMathLayer[2];
            case SOURCE_BG4:
                return colorMathLayer[3];
            case SOURCE_OBJ:
                return colorMathLayer[4] && (paletteIndex >= 192);
            case SOURCE_BACKDROP:
                return colorMathLayer[5];
            default:
                return false;
        }
    }

    protected boolean getMathPrevented(int x) {
        switch (preventColorMathMode) {
            case 0:
                return false;
            case 1:
                return !colorWindowResult[x];
            case 2:
                return colorWindowResult[x];
            case 3:
                return true;
            default:
                return false;
        }
    }

    protected int blendColors(int color1, int color2) {
        int r = ((color1 & 0x1F) + (color2 & 0x1F) + 1) >> 1;
        int g = (((color1 >> 5) & 0x1F) + ((color2 >> 5) & 0x1F) + 1) >> 1;
        int b = (((color1 >> 10) & 0x1F) + ((color2 >> 10) & 0x1F) + 1) >> 1;
        return r | (g << 5) | (b << 10);
    }

    protected int performColorMath(int mainColor, int subColor, boolean doHalf) {
        int mr = mainColor & 0x1F, mg = (mainColor >> 5) & 0x1F, mb = (mainColor >> 10) & 0x1F;
        int sr = subColor & 0x1F, sg = (subColor >> 5) & 0x1F, sb = (subColor >> 10) & 0x1F;
        int r, g, b;
        if (!subtractColor) {
            r = mr + sr;
            g = mg + sg;
            b = mb + sb;
        } else {
            r = mr - sr;
            g = mg - sg;
            b = mb - sb;
        }
        if (doHalf) {
            r >>= 1;
            g >>= 1;
            b >>= 1;
        }
        r = Math.max(0, Math.min(31, r));
        g = Math.max(0, Math.min(31, g));
        b = Math.max(0, Math.min(31, b));
        return r | (g << 5) | (b << 10);
    }

    protected int applyBrightness(int snesColor, int brightness) {
        if (brightness == 0) {
            return 0xFF000000;
        }
        int adjusted = lightTable[brightness][snesColor & 0x7FFF];
        int r = (adjusted) & 0x1F;
        int g = (adjusted >> 5) & 0x1F;
        int b = (adjusted >> 10) & 0x1F;
        return 0xFF000000
                | ((r << 3 | r >> 2) << 16)
                | ((g << 3 | g >> 2) << 8)
                | (b << 3 | b >> 2);
    }

    public int getFixedColor() {
        return colorCache[(fixedColorR | (fixedColorG << 5) | (fixedColorB << 10)) & 0x7FFF];
    }

    public int[] getVRAM() {
        return vram;
    }

    public int[] getCGRAM() {
        return cgram;
    }

    public byte[] getOAM() {
        return oam;
    }

    public int getBGMode() {
        return bgMode;
    }

    public boolean isDisplayDisable() {
        return displayDisable;
    }

    /**
     * Temporary video-path probe for cartridges that leave INIDISP blanked. This deliberately
     * bypasses only the final display gate; it does not change VRAM, CGRAM, or Super FX state.
     */
    public void forceDisplayOnForDebug() {
        displayDisable = false;
        displayBrightness = 15;
    }

    public int getDisplayBrightness() {
        return displayBrightness;
    }

    public int getVRAMAddress() {
        return vramAddress;
    }

    public int getCGRAMAddress() {
        return cgramAddress;
    }

    public int getOAMAddress() {
        return oamAddress;
    }

    public int getBGHOffset(int bg) {
        return bgHOffset[bg];
    }

    public int getBGVOffset(int bg) {
        return bgVOffset[bg];
    }

    public int getM7A() {
        return m7a;
    }

    public int getM7B() {
        return m7b;
    }

    public int getM7C() {
        return m7c;
    }

    public int getM7D() {
        return m7d;
    }

    public boolean isTimeOver() {
        return timeOver;
    }

    public boolean isRangeOver() {
        return rangeOver;
    }

    public int getScreenHeight() {
        return getVisibleHeight();
    }

    public boolean isMainScreenEnabled(int layer) {
        return layer >= 0 && layer < 5 ? mainScreenEnable[layer] : false;
    }

    public boolean isSubScreenEnabled(int layer) {
        return layer >= 0 && layer < 5 ? subScreenEnable[layer] : false;
    }

    public boolean isAddSubscreen() {
        return addSubscreen;
    }

    public boolean isSubtractColor() {
        return subtractColor;
    }

    public boolean isHalfColorMath() {
        return halfColorMath;
    }

    public boolean isColorMathEnabled(int layer) {
        return layer >= 0 && layer < 6 ? colorMathLayer[layer] : false;
    }

    public int getColorWindowMainMask() {
        return clipToBlackMode;
    }

    public int getColorWindowSubMask() {
        return preventColorMathMode;
    }

    public int getFixedColorR() {
        return fixedColorR;
    }

    public int getFixedColorG() {
        return fixedColorG;
    }

    public int getFixedColorB() {
        return fixedColorB;
    }

    public boolean isInterlace() {
        return interlace;
    }

    public boolean isInterlaceField() {
        return interlaceField;
    }
}
