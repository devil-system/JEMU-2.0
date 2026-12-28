/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Generates Game Boy and Game Boy Color video with scanline timing, palettes and
 *               sprites.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gbc;

import java.awt.*;
import jemu.core.renderer.*;

public class GBCPPU extends Renderer {

    public static final int SCREEN_WIDTH = 160;
    public static final int SCREEN_HEIGHT = 144;

    // GB-Screen ohne Border (×2)
    public static final int RENDER_WIDTH_GB = SCREEN_WIDTH * 2;
    public static final int RENDER_HEIGHT_GB = SCREEN_HEIGHT * 2;

    // Vollbild mit SGB-Border (×2)
    public static final int BORDER_WIDTH = 256;
    public static final int BORDER_HEIGHT = 224;
    public static final int RENDER_WIDTH_SGB = BORDER_WIDTH;
    public static final int RENDER_HEIGHT_SGB = BORDER_HEIGHT;

    // GB-Screen-Offset im Border
    public static final int GB_OFFSET_X = 48; // (256-160)/2
    public static final int GB_OFFSET_Y = 40; // (224-144)/2

    // Aktuelle Ausgabe-Dimensionen
    protected int renderWidth = RENDER_WIDTH_GB;
    protected int renderHeight = RENDER_HEIGHT_GB;

    protected static final int CYCLES_PER_LINE = 456;
    protected static final int LINES_VISIBLE = 144;
    protected static final int LINES_TOTAL = 154;
    protected static final int MODE_HBLANK = 0;
    protected static final int MODE_VBLANK = 1;
    protected static final int MODE_OAM = 2;
    protected static final int MODE_DRAW = 3;
    protected static final int OAM_DURATION = 80;
    protected static final int MODE3_BASE = 172;

    protected byte[][] vram = new byte[2][0x2000];
    protected int vramBank = 0;
    protected byte[] oam;

    protected int lcdc = 0x91, stat = 0x85;
    protected int scy = 0, scx = 0, ly = 0, lyc = 0;
    protected int bgp = 0xFC, obp0 = 0xFF, obp1 = 0xFF;
    protected int wy = 0, wx = 0;

    protected byte[] bgPaletteData = new byte[64];
    protected byte[] objPaletteData = new byte[64];
    protected int bgPI = 0, objPI = 0;

    protected int lineCycles = 0;
    protected int mode = MODE_OAM;
    protected int windowLine = 0;
    protected boolean windowTriggered = false;
    protected boolean cgbMode = false;
    protected boolean sgbMode = false;
    protected boolean statSignal = false;

    protected int lineLCDC;
    protected int lineSCY, lineSCX;
    protected int lineWY, lineWX;
    protected int lineBGP, lineOBP0, lineOBP1;
    protected int mode3EndCycle = OAM_DURATION + MODE3_BASE;

    protected int[] lineSpriteIndices = new int[10];
    protected int lineSpriteCount = 0;
    protected int renderX = 0;
    protected boolean windowActiveOnLine = false;
    protected int windowPixelX = 0;

    protected int[] lineBuffer = new int[SCREEN_WIDTH];
    protected int[] shadeBuffer = new int[SCREEN_WIDTH];
    protected int[] bgColorIndex = new int[SCREEN_WIDTH];
    protected int[] bgPriorityBuf = new int[SCREEN_WIDTH];
    protected boolean[] spriteHit = new boolean[SCREEN_WIDTH];

    protected int frameCounter = 0;
    protected int[] framePixels;

    protected static final int[][] DMG_PALETTE_SETS = {
        {0xFFBFC7A5, 0xFF8B956D, 0xFF53624A, 0xFF2A3325},
        {0xFFD8F7D7, 0xFF6BA76B, 0xFF1D5A4A, 0xFF00131A},
        {0xFF9BBC0F, 0xFF8BAC0F, 0xFF306230, 0xFF0F380F},
        {0xFFFFFFFF, 0xFFAAAAAA, 0xFF555555, 0xFF000000},
        {0xFFFFE7A3, 0xFFD9A85F, 0xFF8C5A2B, 0xFF2D1B00}
    };
    protected int paletteSet = 0;

    protected GBCSgb sgb = null;
    protected GBC computer;
    protected int frameEvent, vblankIRQ;
    protected GBCMemory memory;
    protected boolean debug = false;

    // =========================================================================
    // Konstruktor
    // =========================================================================

    public GBCPPU(GBC computer, int frameEvent, int vblankIRQ) {
        super("GBC PPU");
        this.computer = computer;
        this.frameEvent = frameEvent;
        this.vblankIRQ = vblankIRQ;

        if (computer.isSgb) {
            // SGB-Modus: 256×224 ×2 (mit Border)
            renderWidth = RENDER_WIDTH_SGB;
            renderHeight = RENDER_HEIGHT_SGB;
        } else {
            // Normaler GB/GBC-Modus: 160×144 ×2
            renderWidth = RENDER_WIDTH_GB;
            renderHeight = RENDER_HEIGHT_GB;
        }

        pixels = new int[renderWidth * renderHeight];
        framePixels = new int[renderWidth * renderHeight];
        clearPixels();
    }

    // =========================================================================
    // SGB-Modus setzen (mit optionalem Border)
    // =========================================================================
    public void setSGBMode(boolean sgbOn, GBCSgb sgbInstance) {
        this.sgbMode = sgbOn;
        this.sgb = sgbInstance;

        int newWidth = sgbOn ? RENDER_WIDTH_SGB : RENDER_WIDTH_GB;
        int newHeight = sgbOn ? RENDER_HEIGHT_SGB : RENDER_HEIGHT_GB;

        if (newWidth != renderWidth || newHeight != renderHeight) {
            renderWidth = newWidth;
            renderHeight = newHeight;
            pixels = new int[renderWidth * renderHeight];
            framePixels = new int[renderWidth * renderHeight];
            clearPixels();
        }
    }

    // =========================================================================
    // Display-Größe
    // =========================================================================

    public Dimension getDisplaySize(boolean large) {
        return new Dimension(renderWidth, renderHeight);
    }

    // =========================================================================
    // Setter
    // =========================================================================

    public void setMemory(GBCMemory memory) {
        this.memory = memory;
        this.oam = memory.getOAM();
    }

    public void setCGBMode(boolean cgb) {
        cgbMode = cgb;
    }

    public void setDebug(boolean d) {
        debug = d;
    }

    public void setPaletteSet(int idx) {
        paletteSet = idx % DMG_PALETTE_SETS.length;
    }

    public void setNextPalette() {
        if (!cgbMode && !sgbMode) {
            paletteSet = (paletteSet + 1) % DMG_PALETTE_SETS.length;
        }
    }

    // =========================================================================
    // Modus / LYC
    // =========================================================================

    public int getMode() {
        return mode;
    }

    public int getLineCycles() {
        return lineCycles;
    }

    public int getFrameCounter() {
        return frameCounter;
    }

    public void nextFrame() {
        frameCounter++;
    }

    protected void updateStatSignal() {
        if (memory == null) return;
        boolean newSignal = false;
        if ((stat & 0x40) != 0 && (stat & 0x04) != 0) newSignal = true;
        if ((stat & 0x20) != 0 && mode == MODE_OAM) newSignal = true;
        if ((stat & 0x10) != 0 && mode == MODE_VBLANK) newSignal = true;
        if ((stat & 0x08) != 0 && mode == MODE_HBLANK) newSignal = true;
        if (!statSignal && newSignal) memory.requestInterrupt(GBCMemory.INT_LCD);
        statSignal = newSignal;
    }

    protected void fireDelayedStatIRQ() {
        if (statSignalDelayed) {
            if (memory != null) memory.requestInterrupt(GBCMemory.INT_LCD);
            statSignalDelayed = false;
        }
    }

    protected void setMode(int m) {
        mode = m;
        stat = (stat & 0xFC) | (m & 0x03);
        updateStatSignal();
    }

    protected void checkLYC() {
        if (ly == lyc) stat |= 0x04;
        else stat &= ~0x04;
        updateStatSignal();
    }

    // =========================================================================
    // OAM-Scan
    // =========================================================================

    protected void performOAMScan() {
        lineSpriteCount = 0;
        int spriteH = (lcdc & 0x04) != 0 ? 16 : 8;
        for (int i = 0; i < 40 && lineSpriteCount < 10; i++) {
            int sprY = (oam[i * 4] & 0xFF) - 16;
            if (ly >= sprY && ly < sprY + spriteH) lineSpriteIndices[lineSpriteCount++] = i;
        }
    }

    protected int computeMode3Duration() {
        int duration = MODE3_BASE + (lineSCX & 0x07) + computeWindowPenalty();
        return Math.min(duration, CYCLES_PER_LINE - OAM_DURATION - 1);
    }

    protected int computeWindowPenalty() {
        if ((lineLCDC & 0x20) == 0 || lineWY > ly) return 0;
        return (lineWX - 7 >= SCREEN_WIDTH) ? 0 : 6;
    }

    protected void latchLineRegisters() {
        lineLCDC = lcdc;
        lineSCY = scy;
        lineSCX = scx;
        lineWY = wy;
        lineWX = wx;
        lineBGP = bgp;
        lineOBP0 = obp0;
        lineOBP1 = obp1;
    }

    // =========================================================================
    // Tick
    // =========================================================================

    public void tick() {
        if ((lcdc & 0x80) == 0) {
            ly = 0;
            lineCycles = 0;
            mode = MODE_HBLANK;
            stat = (stat & 0xF8) | MODE_HBLANK;
            stat = (ly == lyc) ? (stat | 0x04) : (stat & ~0x04);
            statSignal = false;
            return;
        }

        fireDelayedStatIRQ();
        lineCycles++;

        switch (mode) {
            case MODE_OAM:
                if (lineCycles == 1) performOAMScan();
                if (lineCycles >= OAM_DURATION) {
                    latchLineRegisters();
                    mode3EndCycle = OAM_DURATION + computeMode3Duration();
                    renderX = 0;
                    windowActiveOnLine = false;
                    windowPixelX = 0;
                    int white = cgbMode ? toRGB(31, 31, 31) : getDMGColor(0);
                    for (int x = 0; x < SCREEN_WIDTH; x++) {
                        lineBuffer[x] = white;
                        shadeBuffer[x] = 0;
                        bgColorIndex[x] = 0;
                        bgPriorityBuf[x] = 0;
                        spriteHit[x] = false;
                    }
                    setMode(MODE_DRAW);
                }
                break;

            case MODE_DRAW:
                if (lineCycles >= mode3EndCycle) {
                    renderScanline();
                    setMode(MODE_HBLANK);
                    if (memory != null && memory.isHDMAActive()) memory.doHBlankDMA();
                }
                break;

            case MODE_HBLANK:
                if (lineCycles >= CYCLES_PER_LINE) {
                    lineCycles = 0;
                    ly++;
                    if (ly >= LINES_VISIBLE) {
                        checkLYC();
                        setMode(MODE_VBLANK);
                        memory.requestInterrupt(GBCMemory.INT_VBLANK);
                        computer.event(frameEvent);
                    } else {
                        checkLYC();
                        setMode(MODE_OAM);
                    }
                }
                break;

            case MODE_VBLANK:
                // LY reports zero from dot 4 of physical line 153, while the
                // PPU stays in VBlank until that line's 456 dots have elapsed.
                // Software can use this interval to prepare scanline palettes
                // before Mode 2 begins (for example Tomb Raider's high-colour BG).
                if (ly == 153 && lineCycles >= 4) {
                    ly = 0;
                    checkLYC();
                }
                if (lineCycles >= CYCLES_PER_LINE) {
                    lineCycles = 0;
                    if (ly == 0) {
                        windowLine = 0;
                        windowTriggered = false;
                        checkLYC();
                        setMode(MODE_OAM);
                    } else {
                        ly++;
                        checkLYC();
                    }
                }
                break;
        }
    }

    // =========================================================================
    // Scanline rendern
    // =========================================================================

    protected void renderScanline() {
        int scanline = ly;
        if (scanline < 0 || scanline >= SCREEN_HEIGHT) return;

        if ((lineLCDC & 0x80) != 0) {
            if (cgbMode || (lineLCDC & 0x01) != 0) renderBackground(scanline);
            if ((lineLCDC & 0x20) != 0 && (cgbMode || (lineLCDC & 0x01) != 0))
                renderWindow(scanline);
            if ((lineLCDC & 0x02) != 0) renderSprites(scanline);
        }

        if (sgbMode && sgb != null) applySGBMask(scanline);

        writeScaledLine(scanline);
    }

    // =========================================================================
    // SGB Mask
    // =========================================================================

    protected void applySGBMask(int scanline) {
        if (sgb == null) return;
        int mask = sgb.getSgbMask();
        if (mask == 0) return;
        int fillColor;
        switch (mask) {
            case 2:
                fillColor = 0xFF000000;
                break;
            case 3:
                fillColor = GBCSgb.bgr555ToArgb(sgb.sgbPalette[0]);
                break;
            default:
                return; // freeze: nicht ändern
        }
        for (int x = 0; x < SCREEN_WIDTH; x++) lineBuffer[x] = fillColor;
    }

    // =========================================================================
    // Hintergrund
    // =========================================================================

    protected void renderBackground(int scanline) {
        boolean use8000 = (lineLCDC & 0x10) != 0;
        int mapBase = (lineLCDC & 0x08) != 0 ? 0x1C00 : 0x1800;
        int bgY = (scanline + lineSCY) & 0xFF;
        int tileRow = bgY >> 3;
        int tileY = bgY & 7;
        int lastTileCol = -1;
        int tileLo = 0, tileHi = 0, tileAttr = 0;

        for (int px = 0; px < SCREEN_WIDTH; px++) {
            int bgX = (px + lineSCX) & 0xFF;
            int tileCol = bgX >> 3;
            int tilePixelX = bgX & 7;

            if (tileCol != lastTileCol) {
                lastTileCol = tileCol;
                int mapIdx = tileRow * 32 + tileCol;
                int tileNum = vram[0][mapBase + mapIdx] & 0xFF;
                tileAttr = cgbMode ? (vram[1][mapBase + mapIdx] & 0xFF) : 0;
                int effectiveY = ((tileAttr & 0x40) != 0) ? (7 - tileY) : tileY;
                int tileAddr =
                        use8000
                                ? (tileNum * 16 + effectiveY * 2)
                                : (0x1000 + ((byte) tileNum) * 16 + effectiveY * 2);
                int bank = cgbMode ? ((tileAttr >> 3) & 1) : 0;
                tileLo = vram[bank][tileAddr] & 0xFF;
                tileHi = vram[bank][tileAddr + 1] & 0xFF;
            }

            int effectiveX = ((tileAttr & 0x20) != 0) ? tilePixelX : (7 - tilePixelX);
            int colorIdx = ((tileLo >> effectiveX) & 1) | (((tileHi >> effectiveX) & 1) << 1);
            int shade = (lineBGP >> (colorIdx * 2)) & 3;

            if (cgbMode) {
                lineBuffer[px] = getCGBColor(bgPaletteData, tileAttr & 7, colorIdx);
            } else if (sgbMode && sgb != null) {
                lineBuffer[px] = sgb.getSGBColor(px, scanline, shade);
            } else {
                lineBuffer[px] = getDMGColor(shade);
            }

            shadeBuffer[px] = shade;
            bgColorIndex[px] = colorIdx;
            bgPriorityBuf[px] = (colorIdx != 0 ? 1 : 0) | ((tileAttr & 0x80) != 0 ? 2 : 0);
        }
    }

    // =========================================================================
    // Fenster
    // =========================================================================

    protected void renderWindow(int scanline) {
        if (lineWY > scanline) return;
        int wxAdj = lineWX - 7;
        if (wxAdj >= SCREEN_WIDTH) return;
        if (!windowTriggered) {
            if (lineWY <= scanline) windowTriggered = true;
            else return;
        }

        boolean use8000 = (lineLCDC & 0x10) != 0;
        int mapBase = (lineLCDC & 0x40) != 0 ? 0x1C00 : 0x1800;
        int winY = windowLine;
        int tileRow = winY >> 3;
        int tileY = winY & 7;
        boolean drew = false;
        int startX = Math.max(0, wxAdj);
        int lastTileCol = -1;
        int tileLo = 0, tileHi = 0, tileAttr = 0;

        for (int px = startX; px < SCREEN_WIDTH; px++) {
            drew = true;
            int winX = px - wxAdj;
            int tileCol = winX >> 3;
            int tilePixelX = winX & 7;

            if (tileCol != lastTileCol) {
                lastTileCol = tileCol;
                int mapIdx = tileRow * 32 + tileCol;
                int tileNum = vram[0][mapBase + mapIdx] & 0xFF;
                tileAttr = cgbMode ? (vram[1][mapBase + mapIdx] & 0xFF) : 0;
                int effectiveY = ((tileAttr & 0x40) != 0) ? (7 - tileY) : tileY;
                int tileAddr =
                        use8000
                                ? (tileNum * 16 + effectiveY * 2)
                                : (0x1000 + ((byte) tileNum) * 16 + effectiveY * 2);
                int bank = cgbMode ? ((tileAttr >> 3) & 1) : 0;
                tileLo = vram[bank][tileAddr] & 0xFF;
                tileHi = vram[bank][tileAddr + 1] & 0xFF;
            }

            int effectiveX = ((tileAttr & 0x20) != 0) ? tilePixelX : (7 - tilePixelX);
            int colorIdx = ((tileLo >> effectiveX) & 1) | (((tileHi >> effectiveX) & 1) << 1);
            int shade = (lineBGP >> (colorIdx * 2)) & 3;

            if (cgbMode) {
                lineBuffer[px] = getCGBColor(bgPaletteData, tileAttr & 7, colorIdx);
            } else if (sgbMode && sgb != null) {
                lineBuffer[px] = sgb.getSGBColor(px, scanline, shade);
            } else {
                lineBuffer[px] = getDMGColor(shade);
            }

            shadeBuffer[px] = shade;
            bgColorIndex[px] = colorIdx;
            bgPriorityBuf[px] = (colorIdx != 0 ? 1 : 0) | ((tileAttr & 0x80) != 0 ? 2 : 0);
        }
        if (drew) windowLine++;
    }

    // =========================================================================
    // Sprites
    // =========================================================================

    protected void renderSprites(int scanline) {
        int sprH = (lineLCDC & 0x04) != 0 ? 16 : 8;

        if (!cgbMode) {
            for (int i = 0; i < lineSpriteCount - 1; i++) {
                for (int j = 0; j < lineSpriteCount - 1 - i; j++) {
                    int xA = oam[lineSpriteIndices[j] * 4 + 1] & 0xFF;
                    int xB = oam[lineSpriteIndices[j + 1] * 4 + 1] & 0xFF;
                    if (xA > xB) {
                        int tmp = lineSpriteIndices[j];
                        lineSpriteIndices[j] = lineSpriteIndices[j + 1];
                        lineSpriteIndices[j + 1] = tmp;
                    }
                }
            }
        }

        for (int s = lineSpriteCount - 1; s >= 0; s--) {
            int i = lineSpriteIndices[s];
            int sprY = (oam[i * 4] & 0xFF) - 16;
            int sprX = (oam[i * 4 + 1] & 0xFF) - 8;
            int tile = oam[i * 4 + 2] & 0xFF;
            int attr = oam[i * 4 + 3] & 0xFF;
            if (sprH == 16) tile &= 0xFE;

            int row = ((attr & 0x40) != 0) ? (sprH - 1 - (scanline - sprY)) : (scanline - sprY);
            int tileIdx = tile;
            if (row >= 8) {
                tileIdx |= 1;
                row -= 8;
            }

            int tileAddr = tileIdx * 16 + row * 2;
            int bank = cgbMode ? ((attr >> 3) & 1) : 0;
            int lo = vram[bank][tileAddr] & 0xFF;
            int hi = vram[bank][tileAddr + 1] & 0xFF;

            for (int px = 0; px < 8; px++) {
                int dx = sprX + px;
                if (dx < 0 || dx >= SCREEN_WIDTH) continue;
                int bit = ((attr & 0x20) != 0) ? px : (7 - px);
                int colorIdx = ((lo >> bit) & 1) | (((hi >> bit) & 1) << 1);
                if (colorIdx == 0) continue;
                if (cgbMode
                        && (lineLCDC & 0x01) != 0
                        && (bgPriorityBuf[dx] & 2) != 0
                        && bgColorIndex[dx] != 0) continue;
                if ((attr & 0x80) != 0 && bgColorIndex[dx] != 0) continue;

                if (cgbMode) {
                    lineBuffer[dx] = getCGBColor(objPaletteData, attr & 7, colorIdx);
                    shadeBuffer[dx] = colorIdx;
                } else if (sgbMode && sgb != null) {
                    int palette = ((attr & 0x10) == 0) ? lineOBP0 : lineOBP1;
                    int shade = (palette >> (colorIdx * 2)) & 3;
                    lineBuffer[dx] = sgb.getSGBSpriteColor(dx, scanline, shade);
                    shadeBuffer[dx] = shade;
                } else {
                    int palette = ((attr & 0x10) == 0) ? lineOBP0 : lineOBP1;
                    int shade = (palette >> (colorIdx * 2)) & 3;
                    lineBuffer[dx] = getDMGColor(shade);
                    shadeBuffer[dx] = shade;
                }
                spriteHit[dx] = true;
            }
        }
    }

    // =========================================================================
    // Skalierte Zeile schreiben
    // Im SGB-Modus: GB-Screen bei (GB_OFFSET_X, GB_OFFSET_Y) einbetten
    // =========================================================================

    protected void writeScaledLine(int scanline) {
        if (sgbMode) {
            // GB-Screen 1:1 in 256×224 einbetten
            int destY = scanline + GB_OFFSET_Y;
            if (destY < 0 || destY >= RENDER_HEIGHT_SGB) return;

            for (int x = 0; x < SCREEN_WIDTH; x++) {
                int destX = x + GB_OFFSET_X;
                if (destX < 0 || destX >= RENDER_WIDTH_SGB) continue;
                framePixels[destY * RENDER_WIDTH_SGB + destX] = lineBuffer[x];
            }
        } else {
            // Normaler GB/GBC-Modus: ×2
            int row0 = (scanline * 2) * RENDER_WIDTH_GB;
            int row1 = (scanline * 2 + 1) * RENDER_WIDTH_GB;
            for (int x = 0; x < SCREEN_WIDTH; x++) {
                int color = lineBuffer[x];
                int dx = x * 2;
                framePixels[row0 + dx] = color;
                framePixels[row0 + dx + 1] = color;
                framePixels[row1 + dx] = color;
                framePixels[row1 + dx + 1] = color;
            }
        }
    }

    // =========================================================================
    // Frame präsentieren (mit Border wenn vorhanden)
    // =========================================================================

    public void presentFrame() {
        if (sgbMode && sgb != null && sgb.hasBorder()) {
            sgb.renderBorder();

            int[] borderPx = sgb.getBorderPixels();

            for (int y = 0; y < BORDER_HEIGHT; y++) {
                for (int x = 0; x < BORDER_WIDTH; x++) {
                    boolean inGBScreen =
                            x >= GB_OFFSET_X
                                    && x < GB_OFFSET_X + SCREEN_WIDTH
                                    && y >= GB_OFFSET_Y
                                    && y < GB_OFFSET_Y + SCREEN_HEIGHT;
                    if (inGBScreen) continue;

                    // 1:1, kein Scaling
                    framePixels[y * RENDER_WIDTH_SGB + x] = borderPx[y * BORDER_WIDTH + x];
                }
            }
        }

        if (framePixels != null && pixels != null) {
            System.arraycopy(framePixels, 0, pixels, 0, pixels.length);
        }
        frameCounter++;
    }

    // =========================================================================
    // Farb-Hilfsfunktionen
    // =========================================================================

    protected int getCGBColor(byte[] pd, int pal, int ci) {
        int o = pal * 8 + ci * 2;
        int rgb = (pd[o] & 0xFF) | ((pd[o + 1] & 0xFF) << 8);
        int r = rgb & 0x1F;
        int g = (rgb >> 5) & 0x1F;
        int b = (rgb >> 10) & 0x1F;
        return 0xFF000000
                | (((r << 3) | (r >> 2)) << 16)
                | (((g << 3) | (g >> 2)) << 8)
                | ((b << 3) | (b >> 2));
    }

    protected int getDMGColor(int shade) {
        return DMG_PALETTE_SETS[paletteSet][shade & 3];
    }

    protected int[] getPalette() {
        return DMG_PALETTE_SETS[paletteSet];
    }

    protected int toRGB(int r, int g, int b) {
        return 0xFF000000
                | (((r << 3) | (r >> 2)) << 16)
                | (((g << 3) | (g >> 2)) << 8)
                | ((b << 3) | (b >> 2));
    }

    protected void clearPixels() {
        int w = cgbMode ? toRGB(31, 31, 31) : getDMGColor(0);
        if (pixels != null) for (int i = 0; i < pixels.length; i++) pixels[i] = w;
        if (framePixels != null) for (int i = 0; i < framePixels.length; i++) framePixels[i] = w;
    }

    // =========================================================================
    // VRAM
    // =========================================================================

    public int readVRAM(int addr) {
        return vram[vramBank][addr & 0x1FFF] & 0xFF;
    }

    public void writeVRAM(int addr, int v) {
        vram[vramBank][addr & 0x1FFF] = (byte) v;
    }

    // =========================================================================
    // CGB-Palette-Register
    // =========================================================================

    public int getBGPI() {
        return bgPI;
    }

    public void setBGPI(int v) {
        bgPI = v & 0xFF;
    }

    public int readBGPD() {
        return bgPaletteData[bgPI & 0x3F] & 0xFF;
    }

    public void writeBGPD(int v) {
        int i = bgPI & 0x3F;
        bgPaletteData[i] = (byte) v;
        if ((bgPI & 0x80) != 0) bgPI = 0x80 | ((i + 1) & 0x3F);
    }

    public int getOBPI() {
        return objPI;
    }

    public void setOBPI(int v) {
        objPI = v & 0xFF;
    }

    public int readOBPD() {
        return objPaletteData[objPI & 0x3F] & 0xFF;
    }

    public void writeOBPD(int v) {
        int i = objPI & 0x3F;
        objPaletteData[i] = (byte) v;
        if ((objPI & 0x80) != 0) objPI = 0x80 | ((i + 1) & 0x3F);
    }

    // =========================================================================
    // LCD-Register
    // =========================================================================

    public int getLCDC() {
        return lcdc;
    }

    public void setLCDC(int v) {
        boolean wasOn = (lcdc & 0x80) != 0;
        lcdc = v & 0xFF;
        boolean nowOn = (lcdc & 0x80) != 0;
        if (!wasOn && nowOn) {
            ly = 0;
            lineCycles = 0;
            windowLine = 0;
            windowTriggered = false;
            checkLYC();
            setMode(MODE_OAM);
        } else if (wasOn && !nowOn) {
            ly = 0;
            lineCycles = 0;
            windowLine = 0;
            windowTriggered = false;
            mode = MODE_HBLANK;
            stat = (stat & 0xF8) | MODE_HBLANK;
            stat = (ly == lyc) ? (stat | 0x04) : (stat & ~0x04);
            statSignal = false;
        }
    }

    public int getSTAT() {
        return (stat & 0x7F) | 0x80;
    }

    public void setSTAT(int v) {
        int oldStat = stat;
        stat = (stat & 0x07) | (v & 0x78);
        if (!cgbMode) {
            if ((oldStat & 0x04) == 0 && (stat & 0x04) != 0) statSignalDelayed = true;
        } else {
            updateStatSignal();
        }
    }

    protected boolean statSignalDelayed = false;

    public int getSCY() {
        return scy;
    }

    public void setSCY(int v) {
        scy = v & 0xFF;
    }

    public int getSCX() {
        return scx;
    }

    public void setSCX(int v) {
        scx = v & 0xFF;
    }

    public int getLY() {
        return ly;
    }

    public int getLYC() {
        return lyc;
    }

    public void setLYC(int v) {
        lyc = v & 0xFF;
        checkLYC();
    }

    public int getBGP() {
        return bgp;
    }

    public void setBGP(int v) {
        bgp = v & 0xFF;
    }

    public int getOBP0() {
        return obp0;
    }

    public void setOBP0(int v) {
        obp0 = v & 0xFF;
    }

    public int getOBP1() {
        return obp1;
    }

    public void setOBP1(int v) {
        obp1 = v & 0xFF;
    }

    public int getWY() {
        return wy;
    }

    public void setWY(int v) {
        wy = v & 0xFF;
    }

    public int getWX() {
        return wx;
    }

    public void setWX(int v) {
        wx = v & 0xFF;
    }

    public int getVRAMBank() {
        return vramBank;
    }

    public void setVRAMBank(int v) {
        vramBank = v & 0x01;
    }

    // =========================================================================
    // Reset
    // =========================================================================

    @Override
    public void reset() {
        lcdc = 0x91;
        stat = 0x85;
        scy = 0;
        scx = 0;
        ly = 0;
        lyc = 0;
        bgp = 0xFC;
        obp0 = 0xFF;
        obp1 = 0xFF;
        wy = 0;
        wx = 0;
        vramBank = 0;
        lineCycles = 0;
        mode = MODE_OAM;
        windowLine = 0;
        windowTriggered = false;
        bgPI = 0xC0;
        objPI = 0xC0;
        statSignal = false;
        frameCounter = 0;
        lineLCDC = lcdc;
        lineSCY = scy;
        lineSCX = scx;
        lineWY = wy;
        lineWX = wx;
        lineBGP = bgp;
        lineOBP0 = obp0;
        lineOBP1 = obp1;
        mode3EndCycle = OAM_DURATION + MODE3_BASE;
        lineSpriteCount = 0;
        renderX = 0;

        for (int i = 0; i < bgPaletteData.length; i++) bgPaletteData[i] = (byte) 0xFF;
        for (int i = 0; i < objPaletteData.length; i++) objPaletteData[i] = (byte) 0xFF;
        for (int b = 0; b < 2; b++) for (int j = 0; j < vram[b].length; j++) vram[b][j] = 0;
        clearPixels();
    }

    // =========================================================================
    // Save-State
    // =========================================================================

    public byte[] getVRAMFlat() {
        byte[] flat = new byte[vram[0].length + vram[1].length];
        System.arraycopy(vram[0], 0, flat, 0, vram[0].length);
        System.arraycopy(vram[1], 0, flat, vram[0].length, vram[1].length);
        return flat;
    }

    public void setVRAMFlat(byte[] flat) {
        if (flat == null) return;
        int b0 = Math.min(flat.length, vram[0].length);
        System.arraycopy(flat, 0, vram[0], 0, b0);
        if (flat.length > vram[0].length) {
            int b1 = Math.min(flat.length - vram[0].length, vram[1].length);
            System.arraycopy(flat, vram[0].length, vram[1], 0, b1);
        }
    }

    public void setLY(int v) {
        ly = v & 0xFF;
    }

    public void setModeRaw(int v) {
        mode = v & 0x03;
    }

    public byte[] getBGPaletteData() {
        byte[] d = new byte[64];
        System.arraycopy(bgPaletteData, 0, d, 0, 64);
        return d;
    }

    public void setBGPaletteData(byte[] d) {
        if (d != null) System.arraycopy(d, 0, bgPaletteData, 0, Math.min(d.length, 64));
    }

    public byte[] getOBPaletteData() {
        byte[] d = new byte[64];
        System.arraycopy(objPaletteData, 0, d, 0, 64);
        return d;
    }

    public void setOBPaletteData(byte[] d) {
        if (d != null) System.arraycopy(d, 0, objPaletteData, 0, Math.min(d.length, 64));
    }

    public int getModeClock() {
        return lineCycles;
    }

    public void setModeClock(int v) {
        lineCycles = v;
    }

    public int getWindowLineCounter() {
        return windowLine;
    }

    public void setWindowLineCounter(int v) {
        windowLine = v;
    }

    public boolean isWindowTriggered() {
        return windowTriggered;
    }

    public void setWindowTriggered(boolean v) {
        windowTriggered = v;
    }

    public boolean isCGBMode() {
        return cgbMode;
    }

    public boolean isSGBMode() {
        return sgbMode;
    }

    public boolean getStatSignalDelayed() {
        return statSignalDelayed;
    }

    public void setStatSignalDelayed(boolean v) {
        statSignalDelayed = v;
    }

    public boolean getStatSignal() {
        return statSignal;
    }

    public void setStatSignal(boolean v) {
        statSignal = v;
    }

    public int getPaletteSet() {
        return paletteSet;
    }

    public int getRenderWidth() {
        return renderWidth;
    }

    public int getRenderHeight() {
        return renderHeight;
    }
}
