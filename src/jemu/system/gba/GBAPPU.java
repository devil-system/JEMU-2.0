/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Generates video with background and sprite processing for Game Boy Advance.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gba;

import java.awt.*;
import jemu.core.renderer.*;

public class GBAPPU extends Renderer {

    public static final int SCREEN_WIDTH = 240;
    public static final int SCREEN_HEIGHT = 160;
    public static final int RENDER_WIDTH = SCREEN_WIDTH * 2;
    public static final int RENDER_HEIGHT = SCREEN_HEIGHT * 2;

    private static final int CYCLES_PER_DOT = 4;
    private static final int DOTS_PER_LINE = 308;
    private static final int LINES_TOTAL = 228;
    private static final int CYCLES_PER_LINE = DOTS_PER_LINE * CYCLES_PER_DOT;
    private static final int SCANLINE_RENDER_CYCLE = 240 * CYCLES_PER_DOT;
    private static final int HBLANK_START_CYCLE = 1006;
    private static final int VBLANK_LINE = 160;

    private static final int BLEND_ALPHA = 1;
    private static final int BLEND_LIGHT = 2;
    private static final int BLEND_DARK = 3;

    private static final int[] SPRITE_W = {8, 16, 32, 64, 16, 32, 32, 64, 8, 8, 16, 32, 0, 0, 0, 0};
    private static final int[] SPRITE_H = {8, 16, 32, 64, 8, 8, 16, 32, 16, 32, 32, 64, 0, 0, 0, 0};

    // ==================== INSTANZVARIABLEN ====================
    // Timing
    protected int lineCycle = 0;

    // Affine
    protected int[] intPX = new int[2];
    protected int[] intPY = new int[2];
    protected boolean reloadAffine = false;

    // Line tracking
    protected boolean[] lineRendered = new boolean[SCREEN_HEIGHT];

    // Window masks
    protected boolean[][] winMask = new boolean[2][SCREEN_WIDTH];

    // Line result buffers
    protected int[] lineResult = new int[SCREEN_WIDTH];

    // Sprite buffers
    protected int[] oamColor = new int[SCREEN_WIDTH];
    protected int[] oamPrio = new int[SCREEN_WIDTH];
    protected boolean[] oamBlend = new boolean[SCREEN_WIDTH];
    protected boolean[] oamWin = new boolean[SCREEN_WIDTH];
    protected boolean[] oamVis = new boolean[SCREEN_WIDTH];

    // BG buffer
    protected int[] bgBuf = new int[SCREEN_WIDTH];
    protected boolean[] bgVis = new boolean[SCREEN_WIDTH];
    protected int[] bgColIdx = new int[SCREEN_WIDTH];

    // Two-layer compositing
    protected int[] topColor = new int[SCREEN_WIDTH];
    protected int[] topIdx = new int[SCREEN_WIDTH];
    protected int[] botColor = new int[SCREEN_WIDTH];
    protected int[] botIdx = new int[SCREEN_WIDTH];

    // Framebuffer
    protected int[] framebuffer = new int[SCREEN_WIDTH * SCREEN_HEIGHT];

    // Referenzen
    protected GBA computer;
    protected GBAMemory memory;
    protected int frameEvent;
    protected int vblankEvent;
    protected boolean lcdDisplayEffect = false;

    // ==================== WIEDERVERWENDBARE METHODEN-LOCALS ====================
    // tick()
    protected int tick_target;
    protected int tick_step;

    // renderScanline()
    protected int rs_dispcnt;
    protected int rs_backdropColor;
    protected int rs_bgMode;

    // renderMode0/1/2/3/4/5
    protected int rm_prio;
    protected int rm_bg;
    protected boolean rm_bg2Enabled;
    protected int rm_bg2Prio;
    protected int rm_frame;
    protected int rm_pa;
    protected int rm_pc;
    protected int rm_px;
    protected int rm_py;
    protected int rm_rx;
    protected int rm_ry;
    protected int rm_pi;

    // renderTextBG()
    protected int rtb_bgcnt;
    protected int rtb_screenBase;
    protected int rtb_charBase;
    protected boolean rtb_is256;
    protected int rtb_bgSize;
    protected int rtb_scrollX;
    protected int rtb_scrollY;
    protected int rtb_relY;
    protected int rtb_relX;
    protected int rtb_tileCol;
    protected int rtb_tileRow;
    protected int rtb_chrX;
    protected int rtb_chrY;
    protected int rtb_screenIdx;
    protected int rtb_tile;
    protected int rtb_tileNum;
    protected boolean rtb_hf;
    protected boolean rtb_vf;
    protected int rtb_pal;
    protected int rtb_ex;
    protected int rtb_ey;
    protected int rtb_pi;
    protected int rtb_addr;

    // renderAffineBG()
    protected int rab_bgcnt;
    protected int rab_screenBase;
    protected int rab_charBase;
    protected boolean rab_wrap;
    protected int rab_sizeCode;
    protected int rab_bgSize;
    protected int rab_mapSize;
    protected int rab_affIdx;
    protected int rab_pa;
    protected int rab_pc;
    protected int rab_px;
    protected int rab_py;
    protected int rab_tx;
    protected int rab_ty;
    protected int rab_tileX;
    protected int rab_tileY;
    protected int rab_tileAddr;
    protected int rab_tileNum;
    protected int rab_pixAddr;
    protected int rab_pi;

    // prerenderSprites()
    protected int prs_attr0;
    protected int prs_attr1;
    protected int prs_attr2;
    protected int prs_objMode;
    protected boolean prs_affine;
    protected boolean prs_dblSize;
    protected int prs_shape;
    protected int prs_size;
    protected int prs_key;
    protected int prs_sprW;
    protected int prs_sprH;
    protected int prs_winW;
    protected int prs_winH;
    protected int prs_oy;
    protected int prs_ox;
    protected int prs_relativeY;
    protected int prs_tileNum;
    protected int prs_prio;
    protected int prs_pal;
    protected boolean prs_is256;
    protected boolean prs_hflip;
    protected boolean prs_vflip;
    protected int prs_spriteMode;
    protected int prs_pa;
    protected int prs_pb;
    protected int prs_pc;
    protected int prs_pd;
    protected int prs_halfW;
    protected int prs_halfH;
    protected int prs_sprHalfW;
    protected int prs_sprHalfH;
    protected int prs_iry;
    protected int prs_dx;
    protected int prs_sx;
    protected int prs_relX;
    protected int prs_relY;
    protected int prs_tileX;
    protected int prs_tileY;
    protected int prs_cx;
    protected int prs_cy;
    protected int prs_tileOff;
    protected int prs_pi;
    protected int prs_color;
    protected int prs_ai;
    protected int prs_bgMode;
    protected int prs_dispcnt;

    // compositeLayer()
    protected boolean cl_hasWin;
    protected int cl_wo;
    protected int cl_color;

    // compositeSprites()
    protected boolean cs_hasWin;
    protected int cs_wo;
    protected int cs_color;

    // applyColorEffects()
    protected int ace_bldcnt;
    protected int ace_bldalpha;
    protected int ace_bldy;
    protected int ace_mode;
    protected int ace_eva;
    protected int ace_evb;
    protected int ace_evy;
    protected boolean ace_hasWin;
    protected int ace_top;
    protected int ace_tIdx;
    protected int ace_bot;
    protected int ace_bIdx;
    protected boolean ace_blendEnabled;
    protected boolean ace_topIsTarget1;
    protected boolean ace_botIsTarget2;
    protected int ace_wo;

    // buildWindowMasks()
    protected int bwm_minX;
    protected int bwm_maxX;
    protected int bwm_minY;
    protected int bwm_maxY;
    protected boolean bwm_inY;

    // findWindow()
    protected int fw_dispcnt;

    // blendAlpha()
    protected int ba_r;
    protected int ba_g;
    protected int ba_b;

    // blendLight()
    protected int bl_r;
    protected int bl_g;
    protected int bl_b;

    // blendDark()
    protected int bd_r;
    protected int bd_g;
    protected int bd_b;

    // blitFramebuffer()
    protected int bfl_srcIndex;
    protected int bfl_d0;
    protected int bfl_d1;
    protected int bfl_c;
    protected int bfl_r;
    protected int bfl_g;
    protected int bfl_b;

    // onLineEnd()
    protected int ole_vcount;
    protected int ole_vcountSetting;

    // stepAffineRegisters()
    protected int sar_i;

    // computeTileNumber()
    protected int ctn_row;
    protected int ctn_col;
    protected int ctn_idx;

    protected boolean isDoubleSize = false;

    // ==================== KONSTRUKTOR ====================
    public GBAPPU(GBA computer, int frameEvent, int vblankEvent) {
        super("GBA PPU");
        this.computer = computer;
        this.frameEvent = frameEvent;
        this.vblankEvent = vblankEvent;
        if (isDoubleSize) {
            pixels = new int[RENDER_WIDTH * RENDER_HEIGHT];
        } else {
            pixels = new int[framebuffer.length];
        }
        clearDisplay();
    }

    public void setMemory(GBAMemory m) {
        this.memory = m;
    }

    public void setAffineReload(boolean v) {
        reloadAffine = v;
    }

    public int getBGMode() {
        return (memory != null) ? (memory.getIO().dispcnt & 7) : 0;
    }

    public void setLCDDisplayEffect(boolean enabled) {
        lcdDisplayEffect = enabled;
    }

    public boolean isLCDDisplayEffect() {
        return lcdDisplayEffect;
    }

    @Override
    public void reset() {
        lineCycle = 0;
        reloadAffine = false;
        clearRenderedLines();
        intPX[0] = intPY[0] = intPX[1] = intPY[1] = 0;
        if (memory != null) {
            memory.getIO().setVCount(0);
            memory.getIO().dispstat &= ~0x07;
        }
        clearDisplay();
    }

    public void applySkipBootState() {
        lineCycle = 0;
        clearRenderedLines();
        if (memory != null) {
            memory.getIO().setVCount(0x7C);
            memory.getIO().dispstat &= ~0x07;
        }
    }

    public void flushForStateChange() {
        if (memory == null) {
            return;
        }
        int y = memory.getIO().getVCount();
        if (y < 0 || y >= VBLANK_LINE) {
            return;
        }
        if (lineCycle > 0) {
            renderScanlineIfNeeded(y);
        }
    }

    public void tick() {
        tick(1);
    }

    public void tick(int cycles) {
        if (memory == null) {
            return;
        }
        GBAIORegisters io = memory.getIO();
        while (cycles > 0) {
            tick_target =
                    lineCycle < SCANLINE_RENDER_CYCLE
                            ? SCANLINE_RENDER_CYCLE
                            : (lineCycle < HBLANK_START_CYCLE
                                    ? HBLANK_START_CYCLE
                                    : CYCLES_PER_LINE);
            tick_step = cycles < (tick_target - lineCycle) ? cycles : (tick_target - lineCycle);
            lineCycle += tick_step;
            cycles -= tick_step;
            if (lineCycle == SCANLINE_RENDER_CYCLE) {
                onScanlineDrawEnd(io);
            }
            if (lineCycle == HBLANK_START_CYCLE) {
                onHBlankStart(io);
            }
            if (lineCycle >= CYCLES_PER_LINE) {
                lineCycle = 0;
                onLineEnd(io);
            }
        }
    }

    private void onScanlineDrawEnd(GBAIORegisters io) {
        int vcount = io.getVCount();
        if (vcount < VBLANK_LINE) {
            renderScanlineIfNeeded(vcount);
            stepAffineRegisters();
        }
    }

    private void onHBlankStart(GBAIORegisters io) {
        int vcount = io.getVCount();
        io.dispstat |= 0x02;
        if (vcount < VBLANK_LINE) {
            if ((io.dispstat & 0x10) != 0) {
                memory.requestInterrupt(GBAMemory.INT_HBLANK);
            }
            if (memory.dma != null) {
                memory.dma.onHBlank();
            }
        }
    }

    private void onLineEnd(GBAIORegisters io) {
        io.dispstat &= ~0x02;
        ole_vcount = io.getVCount() + 1;

        if (ole_vcount == LINES_TOTAL - 1) {
            io.dispstat &= ~0x01;
        }

        if (ole_vcount >= LINES_TOTAL) {
            ole_vcount = 0;
            blitFramebuffer();
            clearRenderedLines();
            computer.event(frameEvent);
        }
        io.setVCount(ole_vcount);

        if (ole_vcount == VBLANK_LINE) {
            io.dispstat |= 0x01;
            reloadAffineRegisters(0);
            reloadAffineRegisters(1);
            reloadAffine = false;
            if ((io.dispstat & 0x08) != 0) {
                memory.requestInterrupt(GBAMemory.INT_VBLANK);
            }
            if (memory.dma != null) {
                memory.dma.onVBlank();
            }
        }
        if (ole_vcount == 0) {
            io.dispstat &= ~0x01;
        }

        if (reloadAffine) {
            reloadAffineRegisters(0);
            reloadAffineRegisters(1);
            reloadAffine = false;
        }
        ole_vcountSetting = (io.dispstat >> 8) & 0xFF;
        if (ole_vcount == ole_vcountSetting) {
            io.dispstat |= 0x04;
            if ((io.dispstat & 0x20) != 0) {
                memory.requestInterrupt(GBAMemory.INT_VCCOUNT);
            }
        } else {
            io.dispstat &= ~0x04;
        }
    }

    private void reloadAffineRegisters(int idx) {
        GBAIORegisters io = memory.getIO();
        intPX[idx] = signExtend28(io.bgx[idx]);
        intPY[idx] = signExtend28(io.bgy[idx]);
    }

    private void stepAffineRegisters() {
        GBAIORegisters io = memory.getIO();
        for (sar_i = 0; sar_i < 2; sar_i++) {
            intPX[sar_i] += (short) io.bgpb[sar_i];
            intPY[sar_i] += (short) io.bgpd[sar_i];
        }
    }

    private int signExtend28(int v) {
        return (v << 4) >> 4;
    }

    // ==================== SCANLINE RENDERING ====================
    private void renderScanlineIfNeeded(int y) {
        if (y < 0 || y >= SCREEN_HEIGHT || lineRendered[y]) {
            return;
        }
        renderScanline(y);
        lineRendered[y] = true;
    }

    private void clearRenderedLines() {
        for (int i = 0; i < SCREEN_HEIGHT; i++) {
            lineRendered[i] = false;
        }
    }

    private void renderScanline(int y) {
        GBAIORegisters io = memory.getIO();
        rs_dispcnt = io.dispcnt;

        // Forced blank
        if ((rs_dispcnt & 0x0080) != 0) {
            rs_backdropColor = toARGB(0x7FFF);
            for (int x = 0; x < SCREEN_WIDTH; x++) {
                lineResult[x] = rs_backdropColor;
            }
            writeScanline(y);
            return;
        }

        rs_backdropColor = toARGB(memory.readPalRAM16(0));
        for (int x = 0; x < SCREEN_WIDTH; x++) {
            topColor[x] = rs_backdropColor;
            topIdx[x] = 5;
            botColor[x] = rs_backdropColor;
            botIdx[x] = 5;
            oamWin[x] = false;
            oamBlend[x] = false;
            oamVis[x] = false;
            oamPrio[x] = 4;
        }

        if ((rs_dispcnt & 0xE000) != 0) {
            buildWindowMasks(y);
        }
        if ((rs_dispcnt & 0x1000) != 0) {
            prerenderSprites(y);
        }

        rs_bgMode = rs_dispcnt & 7;
        switch (rs_bgMode) {
            case 0:
                renderMode0(y, rs_dispcnt);
                break;
            case 1:
                renderMode1(y, rs_dispcnt);
                break;
            case 2:
                renderMode2(y, rs_dispcnt);
                break;
            case 3:
                renderMode3(y, rs_dispcnt);
                break;
            case 4:
                renderMode4(y, rs_dispcnt);
                break;
            case 5:
                renderMode5(y, rs_dispcnt);
                break;
        }

        applyColorEffects(io);
        writeScanline(y);
    }

    // ==================== MODE RENDERERS ====================
    private void renderMode0(int y, int dispcnt) {
        for (rm_prio = 3; rm_prio >= 0; rm_prio--) {
            for (rm_bg = 3; rm_bg >= 0; rm_bg--) {
                if ((dispcnt & (0x100 << rm_bg)) != 0 && getBGPrio(rm_bg) == rm_prio) {
                    clearBGBuf();
                    renderTextBG(y, rm_bg);
                    compositeLayer(rm_bg, rm_prio);
                }
            }
            compositeSprites(rm_prio);
        }
    }

    private void renderMode1(int y, int dispcnt) {
        for (rm_prio = 3; rm_prio >= 0; rm_prio--) {
            for (rm_bg = 2; rm_bg >= 0; rm_bg--) {
                if ((dispcnt & (0x100 << rm_bg)) != 0 && getBGPrio(rm_bg) == rm_prio) {
                    clearBGBuf();
                    if (rm_bg == 2) {
                        renderAffineBG(y, rm_bg);
                    } else {
                        renderTextBG(y, rm_bg);
                    }
                    compositeLayer(rm_bg, rm_prio);
                }
            }
            compositeSprites(rm_prio);
        }
    }

    private void renderMode2(int y, int dispcnt) {
        for (rm_prio = 3; rm_prio >= 0; rm_prio--) {
            for (rm_bg = 3; rm_bg >= 2; rm_bg--) {
                if ((dispcnt & (0x100 << rm_bg)) != 0 && getBGPrio(rm_bg) == rm_prio) {
                    clearBGBuf();
                    renderAffineBG(y, rm_bg);
                    compositeLayer(rm_bg, rm_prio);
                }
            }
            compositeSprites(rm_prio);
        }
    }

    private void renderMode3(int y, int dispcnt) {
        rm_bg2Enabled = (dispcnt & 0x0400) != 0;
        rm_bg2Prio = getBGPrio(2);
        if (rm_bg2Enabled) {
            clearBGBuf();
            GBAIORegisters io = memory.getIO();
            rm_pa = (short) io.bgpa[0];
            rm_pc = (short) io.bgpc[0];
            rm_px = intPX[0];
            rm_py = intPY[0];
            for (int x = 0; x < SCREEN_WIDTH; x++, rm_px += rm_pa, rm_py += rm_pc) {
                rm_rx = rm_px >> 8;
                rm_ry = rm_py >> 8;
                if (rm_rx < 0 || rm_rx >= 240 || rm_ry < 0 || rm_ry >= 160) {
                    continue;
                }
                bgBuf[x] = toARGB(memory.readVRAM16((rm_ry * 240 + rm_rx) * 2));
                bgVis[x] = true;
            }
        }
        for (rm_prio = 3; rm_prio >= 0; rm_prio--) {
            if (rm_bg2Enabled && rm_bg2Prio == rm_prio) {
                compositeLayer(2, rm_bg2Prio);
            }
            compositeSprites(rm_prio);
        }
    }

    private void renderMode4(int y, int dispcnt) {
        rm_bg2Enabled = (dispcnt & 0x0400) != 0;
        rm_bg2Prio = getBGPrio(2);
        if (rm_bg2Enabled) {
            clearBGBuf();
            GBAIORegisters io = memory.getIO();
            rm_frame = (dispcnt & 0x0010) != 0 ? 0xA000 : 0;
            rm_pa = (short) io.bgpa[0];
            rm_pc = (short) io.bgpc[0];
            rm_px = intPX[0];
            rm_py = intPY[0];
            for (int x = 0; x < SCREEN_WIDTH; x++, rm_px += rm_pa, rm_py += rm_pc) {
                rm_rx = rm_px >> 8;
                rm_ry = rm_py >> 8;
                if (rm_rx < 0 || rm_rx >= 240 || rm_ry < 0 || rm_ry >= 160) {
                    bgVis[x] = false;
                    continue;
                }
                rm_pi = memory.readVRAM8(rm_frame + rm_ry * 240 + rm_rx) & 0xFF;
                if (rm_pi != 0) {
                    bgBuf[x] = toARGB(memory.readPalRAM16(rm_pi * 2));
                    bgVis[x] = true;
                }
            }
        }
        for (rm_prio = 3; rm_prio >= 0; rm_prio--) {
            if (rm_bg2Enabled && rm_bg2Prio == rm_prio) {
                compositeLayer(2, rm_bg2Prio);
            }
            compositeSprites(rm_prio);
        }
    }

    private void renderMode5(int y, int dispcnt) {
        rm_bg2Enabled = (dispcnt & 0x0400) != 0;
        rm_bg2Prio = getBGPrio(2);
        if (rm_bg2Enabled) {
            clearBGBuf();
            GBAIORegisters io = memory.getIO();
            rm_frame = (dispcnt & 0x0010) != 0 ? 0xA000 : 0;
            rm_pa = (short) io.bgpa[0];
            rm_pc = (short) io.bgpc[0];
            rm_px = intPX[0];
            rm_py = intPY[0];
            for (int x = 0; x < SCREEN_WIDTH; x++, rm_px += rm_pa, rm_py += rm_pc) {
                rm_rx = rm_px >> 8;
                rm_ry = rm_py >> 8;
                if (rm_rx < 0 || rm_rx >= 160 || rm_ry < 0 || rm_ry >= 128) {
                    continue;
                }
                bgBuf[x] = toARGB(memory.readVRAM16(rm_frame + (rm_ry * 160 + rm_rx) * 2));
                bgVis[x] = true;
            }
        }
        for (rm_prio = 3; rm_prio >= 0; rm_prio--) {
            if (rm_bg2Enabled && rm_bg2Prio == rm_prio) {
                compositeLayer(2, rm_bg2Prio);
            }
            compositeSprites(rm_prio);
        }
    }

    // ==================== TEXT BG RENDERING ====================
    private void renderTextBG(int y, int bg) {
        GBAIORegisters io = memory.getIO();
        rtb_bgcnt = io.bgcnt[bg];
        rtb_screenBase = ((rtb_bgcnt >> 8) & 0x1F) * 0x800;
        rtb_charBase = ((rtb_bgcnt >> 2) & 0x03) * 0x4000;
        rtb_is256 = (rtb_bgcnt & 0x80) != 0;
        rtb_bgSize = (rtb_bgcnt >> 14) & 3;
        rtb_scrollX = io.bghofs[bg] & 0x1FF;
        rtb_scrollY = io.bgvofs[bg] & 0x1FF;
        rtb_relY = (y + rtb_scrollY) & 0x1FF;

        for (int x = 0; x < SCREEN_WIDTH; x++) {
            rtb_relX = (x + rtb_scrollX) & 0x1FF;
            rtb_tileCol = rtb_relX >> 3;
            rtb_tileRow = rtb_relY >> 3;
            rtb_chrX = rtb_relX & 7;
            rtb_chrY = rtb_relY & 7;
            rtb_screenIdx = computeTileNumber(rtb_tileRow, rtb_tileCol, rtb_bgSize);
            rtb_tile = memory.readVRAM16(rtb_screenBase + rtb_screenIdx * 2);
            rtb_tileNum = rtb_tile & 0x3FF;
            rtb_hf = (rtb_tile & 0x0400) != 0;
            rtb_vf = (rtb_tile & 0x0800) != 0;
            rtb_pal = (rtb_tile >> 12) & 0xF;
            rtb_ex = rtb_hf ? (7 - rtb_chrX) : rtb_chrX;
            rtb_ey = rtb_vf ? (7 - rtb_chrY) : rtb_chrY;

            if (rtb_is256) {
                rtb_addr = rtb_charBase + rtb_tileNum * 64 + rtb_ey * 8 + rtb_ex;
                if (rtb_addr >= 0x10000) {
                    bgVis[x] = false;
                    continue;
                }
                rtb_pi = memory.readVRAM8(rtb_addr) & 0xFF;
            } else {
                rtb_addr = rtb_charBase + rtb_tileNum * 32 + rtb_ey * 4 + (rtb_ex >> 1);
                if (rtb_addr >= 0x10000) {
                    bgVis[x] = false;
                    continue;
                }
                rtb_pi = memory.readVRAM8(rtb_addr) & 0xFF;
                rtb_pi = ((rtb_ex & 1) != 0) ? ((rtb_pi >> 4) & 0xF) : (rtb_pi & 0xF);
                if (rtb_pi != 0) {
                    rtb_pi += rtb_pal * 16;
                }
            }

            if (rtb_pi != 0) {
                bgBuf[x] = toARGB(memory.readPalRAM16(rtb_pi * 2));
                bgVis[x] = true;
                bgColIdx[x] = rtb_pi;
            } else {
                bgVis[x] = false;
            }
        }
    }

    private int computeTileNumber(int tileRow, int tileCol, int bgSize) {
        ctn_row = tileRow & 0x1F;
        ctn_col = tileCol & 0x1F;
        ctn_idx = ctn_row * 32 + ctn_col;
        switch (bgSize) {
            case 1:
                if ((tileCol & 0x20) != 0) {
                    ctn_idx += 1024;
                }
                break;
            case 2:
                if ((tileRow & 0x20) != 0) {
                    ctn_idx += 1024;
                }
                break;
            case 3:
                if ((tileCol & 0x20) != 0) {
                    ctn_idx += 1024;
                }
                if ((tileRow & 0x20) != 0) {
                    ctn_idx += 2048;
                }
                break;
        }
        return ctn_idx;
    }

    // ==================== AFFINE BG RENDERING ====================
    private void renderAffineBG(int y, int bg) {
        GBAIORegisters io = memory.getIO();
        rab_bgcnt = io.bgcnt[bg];
        rab_screenBase = ((rab_bgcnt >> 8) & 0x1F) * 0x800;
        rab_charBase = ((rab_bgcnt >> 2) & 0x03) * 0x4000;
        rab_wrap = (rab_bgcnt & 0x2000) != 0;
        rab_sizeCode = (rab_bgcnt >> 14) & 3;
        rab_bgSize = 128 << rab_sizeCode;
        rab_mapSize = rab_bgSize >> 3;
        rab_affIdx = bg - 2;
        rab_pa = (short) io.bgpa[rab_affIdx];
        rab_pc = (short) io.bgpc[rab_affIdx];
        rab_px = intPX[rab_affIdx];
        rab_py = intPY[rab_affIdx];

        for (int x = 0; x < SCREEN_WIDTH; x++, rab_px += rab_pa, rab_py += rab_pc) {
            rab_tx = rab_px >> 8;
            rab_ty = rab_py >> 8;

            if (rab_wrap) {
                rab_tx = ((rab_tx % rab_bgSize) + rab_bgSize) % rab_bgSize;
                rab_ty = ((rab_ty % rab_bgSize) + rab_bgSize) % rab_bgSize;
            } else if (rab_tx < 0 || rab_tx >= rab_bgSize || rab_ty < 0 || rab_ty >= rab_bgSize) {
                bgVis[x] = false;
                continue;
            }

            rab_tileX = rab_tx >> 3;
            rab_tileY = rab_ty >> 3;
            rab_tileAddr = rab_screenBase + rab_tileY * rab_mapSize + rab_tileX;
            rab_tileNum = memory.readVRAM8(rab_tileAddr) & 0xFF;
            rab_pixAddr = rab_charBase + rab_tileNum * 64 + (rab_ty & 7) * 8 + (rab_tx & 7);
            rab_pi = memory.readVRAM8(rab_pixAddr) & 0xFF;

            if (rab_pi != 0) {
                bgBuf[x] = toARGB(memory.readPalRAM16(rab_pi * 2));
                bgVis[x] = true;
                bgColIdx[x] = rab_pi;
            } else {
                bgVis[x] = false;
            }
        }
    }

    // ==================== SPRITE RENDERING ====================
    private void prerenderSprites(int y) {
        GBAIORegisters io = memory.getIO();
        prs_dispcnt = io.dispcnt;
        prs_bgMode = prs_dispcnt & 7;

        for (int i = 127; i >= 0; i--) {
            prs_attr0 = memory.readOAM16(i * 8);
            prs_attr1 = memory.readOAM16(i * 8 + 2);
            prs_attr2 = memory.readOAM16(i * 8 + 4);
            prs_objMode = (prs_attr0 >> 8) & 3;
            if (prs_objMode == 2) {
                continue;
            }

            prs_affine = (prs_attr0 & 0x100) != 0;
            prs_dblSize = prs_affine && (prs_objMode == 3);
            if (!prs_affine && (prs_attr0 & 0x200) != 0) {
                continue;
            }

            prs_shape = (prs_attr0 >> 14) & 3;
            prs_size = (prs_attr1 >> 14) & 3;
            if (prs_shape >= 3) {
                continue;
            }

            prs_key = (prs_shape << 2) | prs_size;
            prs_sprW = SPRITE_W[prs_key];
            prs_sprH = SPRITE_H[prs_key];
            if (prs_sprW == 0) {
                continue;
            }

            prs_winW = prs_dblSize ? prs_sprW * 2 : prs_sprW;
            prs_winH = prs_dblSize ? prs_sprH * 2 : prs_sprH;
            prs_oy = prs_attr0 & 0xFF;
            prs_ox = prs_attr1 & 0x1FF;
            if (prs_ox > 0x200 - prs_winW) {
                prs_ox -= 0x200;
            }

            prs_relativeY = (y - prs_oy) & 0xFF;
            if (prs_relativeY >= prs_winH) {
                continue;
            }
            if (prs_bgMode >= 3 && prs_bgMode <= 5 && (prs_attr2 & 0x3FF) < 512) {
                continue;
            }

            prs_tileNum = prs_attr2 & 0x3FF;
            prs_prio = (prs_attr2 >> 10) & 3;
            prs_pal = (prs_attr2 >> 12) & 0xF;
            prs_is256 = (prs_attr0 & 0x2000) != 0;
            prs_hflip = !prs_affine && (prs_attr1 & 0x1000) != 0;
            prs_vflip = !prs_affine && (prs_attr1 & 0x2000) != 0;
            prs_spriteMode = (prs_attr0 >> 10) & 3;
            if (prs_spriteMode == 3) {
                continue;
            }

            prs_pa = 0x100;
            prs_pb = 0;
            prs_pc = 0;
            prs_pd = 0x100;
            if (prs_affine) {
                prs_ai = (prs_attr1 >> 9) & 0x1F;
                prs_pa = (short) memory.readOAM16(prs_ai * 32 + 6);
                prs_pb = (short) memory.readOAM16(prs_ai * 32 + 14);
                prs_pc = (short) memory.readOAM16(prs_ai * 32 + 22);
                prs_pd = (short) memory.readOAM16(prs_ai * 32 + 30);
            }

            prs_halfW = prs_winW >> 1;
            prs_halfH = prs_winH >> 1;
            prs_sprHalfW = prs_sprW >> 1;
            prs_sprHalfH = prs_sprH >> 1;
            prs_iry = prs_relativeY - prs_halfH;

            for (prs_dx = 0; prs_dx < prs_winW; prs_dx++) {
                prs_sx = prs_ox + prs_dx;
                if (prs_sx < 0 || prs_sx >= SCREEN_WIDTH) {
                    continue;
                }

                if (prs_affine) {
                    int irx = prs_dx - prs_halfW;
                    prs_relX = ((prs_pa * irx + prs_pb * prs_iry) >> 8) + prs_sprHalfW;
                    prs_relY = ((prs_pc * irx + prs_pd * prs_iry) >> 8) + prs_sprHalfH;
                    if (prs_relX < 0
                            || prs_relX >= prs_sprW
                            || prs_relY < 0
                            || prs_relY >= prs_sprH) {
                        continue;
                    }
                } else {
                    prs_relX = prs_dx;
                    prs_relY = prs_relativeY;
                    if (prs_hflip) {
                        prs_relX = prs_sprW - 1 - prs_relX;
                    }
                    if (prs_vflip) {
                        prs_relY = prs_sprH - 1 - prs_relY;
                    }
                }

                prs_tileX = prs_relX >> 3;
                prs_tileY = prs_relY >> 3;
                prs_cx = prs_relX & 7;
                prs_cy = prs_relY & 7;

                if (prs_is256) {
                    prs_tileOff =
                            (prs_dispcnt & 0x0040) != 0
                                    ? 0x10000
                                            + (prs_tileNum * 32)
                                            + (prs_tileY * (prs_sprW >> 3) * 64 + prs_tileX * 64)
                                    : 0x10000
                                            + ((prs_tileNum & ~1) * 32)
                                            + (prs_tileY * 1024 + prs_tileX * 64);
                    prs_pi = memory.readVRAM8(prs_tileOff + prs_cy * 8 + prs_cx) & 0xFF;
                } else {
                    prs_tileOff =
                            (prs_dispcnt & 0x0040) != 0
                                    ? 0x10000
                                            + (prs_tileNum * 32)
                                            + (prs_tileY * (prs_sprW >> 3) * 32 + prs_tileX * 32)
                                    : 0x10000
                                            + (prs_tileNum * 32)
                                            + (prs_tileY * 1024 + prs_tileX * 32);
                    int raw = memory.readVRAM8(prs_tileOff + prs_cy * 4 + (prs_cx >> 1)) & 0xFF;
                    prs_pi = (prs_cx & 1) != 0 ? ((raw >> 4) & 0xF) : (raw & 0xF);
                    if (prs_pi != 0) {
                        prs_pi += prs_pal * 16;
                    }
                }

                if (prs_pi == 0) {
                    continue;
                }

                prs_color = toARGB(memory.readPalRAM16(0x200 + prs_pi * 2));

                if (prs_spriteMode == 2) {
                    oamWin[prs_sx] = true;
                } else if (!oamVis[prs_sx] || prs_prio <= oamPrio[prs_sx]) {
                    oamColor[prs_sx] = prs_color;
                    oamPrio[prs_sx] = prs_prio;
                    oamVis[prs_sx] = true;
                    oamBlend[prs_sx] = (prs_spriteMode == 1);
                }
            }
        }
    }

    // ==================== COMPOSITING ====================
    private void compositeLayer(int bgIdx, int bgPrio) {
        GBAIORegisters io = memory.getIO();
        cl_hasWin = (io.dispcnt & 0xE000) != 0;

        for (int x = 0; x < SCREEN_WIDTH; x++) {
            if (!bgVis[x]) {
                continue;
            }
            cl_color = bgBuf[x];
            if (cl_hasWin) {
                cl_wo = findWindow(x);
                if ((cl_wo & (1 << bgIdx)) == 0) {
                    continue;
                }
            }
            botColor[x] = topColor[x];
            botIdx[x] = topIdx[x];
            topColor[x] = cl_color;
            topIdx[x] = bgIdx;
        }
    }

    private void compositeSprites(int prio) {
        GBAIORegisters io = memory.getIO();
        cs_hasWin = (io.dispcnt & 0xE000) != 0;

        for (int x = 0; x < SCREEN_WIDTH; x++) {
            if (!oamVis[x] || oamPrio[x] != prio) {
                continue;
            }
            cs_color = oamColor[x];
            if (cs_hasWin) {
                cs_wo = findWindow(x);
                if ((cs_wo & 0x10) == 0) {
                    continue;
                }
            }
            botColor[x] = topColor[x];
            botIdx[x] = topIdx[x];
            topColor[x] = cs_color;
            topIdx[x] = 4;
            oamVis[x] = false;
        }
    }

    private void applyColorEffects(GBAIORegisters io) {
        ace_bldcnt = io.bldcnt;
        ace_bldalpha = io.bldalpha;
        ace_bldy = io.bldy & 0x1F;
        ace_mode = (ace_bldcnt >> 6) & 3;
        ace_eva = Math.min(16, ace_bldalpha & 0x1F);
        ace_evb = Math.min(16, (ace_bldalpha >> 8) & 0x1F);
        ace_evy = Math.min(16, ace_bldy);
        ace_hasWin = (io.dispcnt & 0xE000) != 0;

        for (int x = 0; x < SCREEN_WIDTH; x++) {
            ace_top = topColor[x];
            ace_tIdx = topIdx[x];
            ace_bot = botColor[x];
            ace_bIdx = botIdx[x];

            ace_blendEnabled = true;
            if (ace_hasWin) {
                ace_wo = findWindow(x);
                ace_blendEnabled = (ace_wo & 0x20) != 0;
            }

            // Semi-transparent sprite handling
            if (ace_tIdx == 4 && oamBlend[x]) {
                ace_botIsTarget2 = isTarget2(ace_bIdx, ace_bldcnt);
                if (ace_botIsTarget2) {
                    lineResult[x] = blendAlpha(ace_top, ace_bot, ace_eva, ace_evb);
                    continue;
                }
                if (ace_blendEnabled && isTarget1(ace_tIdx, ace_bldcnt)) {
                    if (ace_mode == BLEND_LIGHT) {
                        lineResult[x] = blendLight(ace_top, ace_evy);
                        continue;
                    }
                    if (ace_mode == BLEND_DARK) {
                        lineResult[x] = blendDark(ace_top, ace_evy);
                        continue;
                    }
                }
                lineResult[x] = ace_top;
                continue;
            }

            if (!ace_blendEnabled) {
                lineResult[x] = ace_top;
                continue;
            }

            ace_topIsTarget1 = isTarget1(ace_tIdx, ace_bldcnt);
            if (ace_topIsTarget1) {
                switch (ace_mode) {
                    case BLEND_ALPHA:
                        ace_botIsTarget2 = isTarget2(ace_bIdx, ace_bldcnt);
                        lineResult[x] =
                                (ace_botIsTarget2 && ace_tIdx != ace_bIdx)
                                        ? blendAlpha(ace_top, ace_bot, ace_eva, ace_evb)
                                        : ace_top;
                        break;
                    case BLEND_LIGHT:
                        lineResult[x] = blendLight(ace_top, ace_evy);
                        break;
                    case BLEND_DARK:
                        lineResult[x] = blendDark(ace_top, ace_evy);
                        break;
                    default:
                        lineResult[x] = ace_top;
                        break;
                }
            } else {
                lineResult[x] = ace_top;
            }
        }
    }

    private boolean isTarget1(int layerIdx, int bldcnt) {
        return (layerIdx >= 0 && layerIdx <= 5) && (bldcnt & (1 << layerIdx)) != 0;
    }

    private boolean isTarget2(int layerIdx, int bldcnt) {
        return (layerIdx >= 0 && layerIdx <= 5) && (bldcnt & (1 << (layerIdx + 8))) != 0;
    }

    // ==================== WINDOW SYSTEM ====================
    private void buildWindowMasks(int y) {
        GBAIORegisters io = memory.getIO();
        for (int i = 0; i < 2; i++) {
            bwm_minX = (io.winh[i] >> 8) & 0xFF;
            bwm_maxX = io.winh[i] & 0xFF;
            bwm_minY = (io.winv[i] >> 8) & 0xFF;
            bwm_maxY = io.winv[i] & 0xFF;

            bwm_inY =
                    (bwm_minY <= bwm_maxY)
                            ? (y >= bwm_minY && y < bwm_maxY)
                            : (y >= bwm_minY || y < bwm_maxY);

            if (!bwm_inY) {
                for (int x = 0; x < SCREEN_WIDTH; x++) {
                    winMask[i][x] = false;
                }
            } else if (bwm_minX <= bwm_maxX) {
                for (int x = 0; x < SCREEN_WIDTH; x++) {
                    winMask[i][x] = (x >= bwm_minX && x < bwm_maxX);
                }
            } else {
                for (int x = 0; x < SCREEN_WIDTH; x++) {
                    winMask[i][x] = (x >= bwm_minX || x < bwm_maxX);
                }
            }
        }
    }

    private int findWindow(int x) {
        GBAIORegisters io = memory.getIO();
        fw_dispcnt = io.dispcnt;
        if ((fw_dispcnt & 0x2000) != 0 && winMask[0][x]) {
            return io.winin & 0x3F;
        }
        if ((fw_dispcnt & 0x4000) != 0 && winMask[1][x]) {
            return (io.winin >> 8) & 0x3F;
        }
        if ((fw_dispcnt & 0x8000) != 0 && oamWin[x]) {
            return (io.winout >> 8) & 0x3F;
        }
        return io.winout & 0x3F;
    }

    // ==================== COLOR BLENDING ====================
    private int blendAlpha(int top, int bot, int eva, int evb) {
        ba_r = Math.min(31, (r5(top) * eva + r5(bot) * evb) >> 4);
        ba_g = Math.min(31, (g5(top) * eva + g5(bot) * evb) >> 4);
        ba_b = Math.min(31, (b5(top) * eva + b5(bot) * evb) >> 4);
        return argb(ba_r, ba_g, ba_b);
    }

    private int blendLight(int c, int evy) {
        bl_r = r5(c);
        bl_r += ((31 - bl_r) * evy) >> 4;
        bl_g = g5(c);
        bl_g += ((31 - bl_g) * evy) >> 4;
        bl_b = b5(c);
        bl_b += ((31 - bl_b) * evy) >> 4;
        return argb(bl_r, bl_g, bl_b);
    }

    private int blendDark(int c, int evy) {
        bd_r = r5(c);
        bd_r -= (bd_r * evy) >> 4;
        bd_g = g5(c);
        bd_g -= (bd_g * evy) >> 4;
        bd_b = b5(c);
        bd_b -= (bd_b * evy) >> 4;
        return argb(bd_r, bd_g, bd_b);
    }

    // ==================== COLOR CONVERSION ====================
    private int toARGB(int rgb555) {
        return argb(rgb555 & 0x1F, (rgb555 >> 5) & 0x1F, (rgb555 >> 10) & 0x1F);
    }

    private int argb(int r5, int g5, int b5) {
        return 0xFF000000
                | ((r5 << 3 | r5 >> 2) << 16)
                | ((g5 << 3 | g5 >> 2) << 8)
                | (b5 << 3 | b5 >> 2);
    }

    private int r5(int argb) {
        return (argb >> 19) & 0x1F;
    }

    private int g5(int argb) {
        return (argb >> 11) & 0x1F;
    }

    private int b5(int argb) {
        return (argb >> 3) & 0x1F;
    }

    // ==================== UTILITIES ====================
    private int getBGPrio(int bg) {
        return (memory != null) ? (memory.getIO().bgcnt[bg] & 3) : 0;
    }

    private void clearBGBuf() {
        for (int x = 0; x < SCREEN_WIDTH; x++) {
            bgVis[x] = false;
            bgColIdx[x] = 0;
        }
    }

    private void writeScanline(int y) {
        System.arraycopy(lineResult, 0, framebuffer, y * SCREEN_WIDTH, SCREEN_WIDTH);
    }

    private void blitFramebuffer() {
        if (!isDoubleSize) {
            System.arraycopy(framebuffer, 0, pixels, 0, framebuffer.length);
            return;
        }
        bfl_srcIndex = 0;
        if (lcdDisplayEffect) {
            for (int y = 0; y < SCREEN_HEIGHT; y++) {
                bfl_d0 = (y << 1) * RENDER_WIDTH;
                bfl_d1 = bfl_d0 + RENDER_WIDTH;
                for (int x = 0; x < SCREEN_WIDTH; x++) {
                    bfl_c = framebuffer[bfl_srcIndex++];
                    bfl_r = (bfl_c >> 16) & 0xFF;
                    bfl_g = (bfl_c >> 8) & 0xFF;
                    bfl_b = bfl_c & 0xFF;
                    pixels[bfl_d0++] =
                            0xFF000000 | (bfl_r << 16) | ((bfl_g >> 1) << 8) | (bfl_b >> 1);
                    pixels[bfl_d0++] =
                            0xFF000000 | ((bfl_r >> 1) << 16) | (bfl_g << 8) | (bfl_b >> 1);
                    pixels[bfl_d1++] =
                            0xFF000000 | ((bfl_r >> 1) << 16) | ((bfl_g >> 1) << 8) | bfl_b;
                    pixels[bfl_d1++] =
                            0xFF000000 | ((bfl_r >> 2) << 16) | ((bfl_g >> 2) << 8) | (bfl_b >> 2);
                }
            }
        } else {
            for (int y = 0; y < SCREEN_HEIGHT; y++) {
                bfl_d0 = (y << 1) * RENDER_WIDTH;
                bfl_d1 = bfl_d0 + RENDER_WIDTH;
                for (int x = 0; x < SCREEN_WIDTH; x++) {
                    bfl_c = framebuffer[bfl_srcIndex++];
                    pixels[bfl_d0++] = bfl_c;
                    pixels[bfl_d0++] = bfl_c;
                    pixels[bfl_d1++] = bfl_c;
                    pixels[bfl_d1++] = bfl_c;
                }
            }
        }
    }

    private void clearDisplay() {
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0xFF000000;
        }
        for (int i = 0; i < framebuffer.length; i++) {
            framebuffer[i] = 0xFF000000;
        }
    }

    public Dimension getDisplaySize(boolean large) {
        if (!isDoubleSize) {
            return new Dimension(SCREEN_WIDTH, SCREEN_HEIGHT);
        }
        return new Dimension(RENDER_WIDTH, RENDER_HEIGHT);
    }
}
