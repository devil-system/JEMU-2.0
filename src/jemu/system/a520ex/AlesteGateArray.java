/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Aleste Gate Array hardware component for Atari 520ST.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// a520ex/AlesteGateArray.java
package jemu.system.a520ex;

import java.awt.*;
import jemu.core.cpu.*;
import jemu.core.device.crtc.*;
import jemu.core.renderer.*;

public class AlesteGateArray extends MonitorRenderer implements CRTCListener {

    protected static final int HOFFSET = 0x0b0000 - 0x800;
    protected static final int HOFFSEND = HOFFSET + 0x300000;

    protected static Dimension HALF_DISPLAY_SIZE = new Dimension(384, 270);
    protected static Dimension FULL_DISPLAY_SIZE = new Dimension(768, 270);
    protected static Dimension HALF_DISPLAY_SIZE_HIRES = new Dimension(768, 270);
    protected static Dimension FULL_DISPLAY_SIZE_HIRES = new Dimension(1536, 270);

    protected Aleste520EX aleste;
    protected Z80 z80;
    protected Basic6845 crtc;

    protected int r52;
    protected int vSyncInt = 0;
    protected int interruptMask;

    protected int hSyncCount;
    protected int vSyncCount = 0;
    protected boolean inHSync = false;
    protected boolean outHSync = false;

    protected int screenMode = -1;
    protected int newMode = 0;

    protected int[] inks = new int[33];
    protected int selInk = 0;

    protected byte[] fullMap;
    protected byte[] halfMap;
    protected byte[] hiFullMap;
    protected byte[] hiHalfMap;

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
    protected byte[] memory;
    protected boolean halfSize = false;
    protected int screenData;

    protected boolean highResMode = false;
    private int nativeLine = -1;
    private int nativeEnd;
    protected boolean highResY = false;
    protected boolean mapModPalette = false;
    protected boolean blackScreen = false;

    protected int[] palTranslate = new int[4096];

    protected static final int[] inkTranslate = {
        0x666, 0x666, 0xF06, 0xFF6, 0x006, 0x0F6, 0x606, 0x6F6,
        0x0F6, 0xFF6, 0xFF0, 0xFFF, 0x0F0, 0x0FF, 0x6F0, 0x6FF,
        0x006, 0xF06, 0xF00, 0xF0F, 0x000, 0x00F, 0x600, 0x60F,
        0x066, 0xF66, 0xF60, 0xF6F, 0x060, 0x06F, 0x660, 0x66F
    };

    protected static final int[] maTranslate = new int[0x10000];

    protected static final byte[][] fullMaps = new byte[3][];
    protected static final byte[][] halfMaps = new byte[3][];
    protected static final byte[][] hiFullMaps = new byte[3][];
    protected static final byte[][] hiHalfMaps = new byte[3][];

    static {
        for (int mode = 0; mode < 3; mode++) {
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

            byte[] hiFull = new byte[256 * 4];
            byte[] hiHalf = new byte[256 * 2];
            hiFullMaps[mode] = hiFull;
            hiHalfMaps[mode] = hiHalf;

            for (int b = 0; b < 256; b++) {
                decodeHiFull(hiFull, b * 4, mode, b);
                decodeHiHalf(hiHalf, b * 2, mode, b);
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
        }
    }

    protected static void decodeHiFull(byte[] map, int offs, int mode, int b) {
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
                map[offs] = (byte) (((b & 0x80) >> 7) | ((b & 0x08) >> 2));
                map[offs + 1] = (byte) (((b & 0x40) >> 6) | ((b & 0x04) >> 1));
                map[offs + 2] = (byte) (((b & 0x20) >> 5) | (b & 0x02));
                map[offs + 3] = (byte) (((b & 0x10) >> 4) | ((b & 0x01) << 1));
                break;
            case 2:
                map[offs] = (byte) ((b & 0x80) >> 7);
                map[offs + 1] = (byte) ((b & 0x20) >> 5);
                map[offs + 2] = (byte) ((b & 0x08) >> 3);
                map[offs + 3] = (byte) ((b & 0x02) >> 1);
                break;
        }
    }

    protected static void decodeHiHalf(byte[] map, int offs, int mode, int b) {
        switch (mode) {
            case 0:
                map[offs] =
                        (byte)
                                (((b & 0x80) >> 7)
                                        | ((b & 0x08) >> 2)
                                        | ((b & 0x20) >> 3)
                                        | ((b & 0x02) << 2));
                map[offs + 1] =
                        (byte)
                                (((b & 0x40) >> 6)
                                        | ((b & 0x04) >> 1)
                                        | ((b & 0x10) >> 2)
                                        | ((b & 0x01) << 3));
                break;
            case 1:
                map[offs] = (byte) (((b & 0x80) >> 7) | ((b & 0x08) >> 2));
                map[offs + 1] = (byte) (((b & 0x20) >> 5) | (b & 0x02));
                break;
            case 2:
                map[offs] = (byte) ((b & 0x80) >> 7);
                map[offs + 1] = (byte) ((b & 0x08) >> 3);
                break;
        }
    }

    public AlesteGateArray(Aleste520EX aleste) {
        super("Aleste 520EX Gate Array");
        setCycleFrequency(1000000);
        this.aleste = aleste;
        this.z80 = aleste.z80;
        this.crtc = aleste.crtc;

        for (int i = 0; i < 4096; i++) {
            int b = i & 0x00f;
            int r = (i & 0x0f0) >> 4;
            int g = (i & 0xf00) >> 8;
            g = g * 255 / 15;
            r = r * 255 / 15;
            b = b * 255 / 15;
            palTranslate[i] = 0xff000000 | (r << 16) | (g << 8) | b;
        }

        reset();
        setHalfSize(false);
    }

    public void setHalfSize(boolean value) {
        if (halfSize != value || defRenderer == null) {
            halfSize = value;
            nativeEnd = 0;
            updateRenderers();
        }
    }

    protected void updateRenderers() {
        if (highResMode) {
            defRenderer = halfSize ? (Renderer) new HiHalfRenderer() : new HiFullRenderer();
            startRenderer =
                    halfSize ? (Renderer) new HiHalfStartRenderer() : new HiFullStartRenderer();
            endRenderer = halfSize ? (Renderer) new HiHalfEndRenderer() : new HiFullEndRenderer();
            borderRenderer = new BorderRenderer(16, halfSize ? 4 : 8);
            syncRenderer = new BorderRenderer(32, halfSize ? 4 : 8);
        } else {
            defRenderer = halfSize ? (Renderer) new HalfRenderer() : new FullRenderer();
            startRenderer = halfSize ? (Renderer) new HalfStartRenderer() : new FullStartRenderer();
            endRenderer = halfSize ? (Renderer) new HalfEndRenderer() : new FullEndRenderer();
            borderRenderer = new BorderRenderer(16, halfSize ? 8 : 16);
            syncRenderer = new BorderRenderer(32, halfSize ? 8 : 16);
        }
        renderer = borderRenderer;
    }

    public void setHighResMode(boolean value) {
        if (highResMode != value) {
            highResMode = value;
            adder = value ? 0x8000 : 0x10000;
            // A new character width invalidates the current line's bounds.
            // Resume native output on the next display-enable edge.
            nativeEnd = 0;
            scanStarted = false;
            updateRenderers();
        }
    }

    public void setHighResY(boolean value) {
        highResY = value;
    }

    public void setMapModPalette(boolean value) {
        mapModPalette = value;
    }

    public void setBlackScreen(boolean value) {
        blackScreen = value;
    }

    @Override
    public void reset() {
        r52 = 0;
        highResMode = false;
        adder = 0x10000;
        newMode = 1;
        hSyncCount = vSyncCount = vSyncInt = 0;
        inHSync = outHSync = scanStarted = false;
        scanStart = offset = 0;
        nativeLine = -1;
        nativeEnd = 0;
        setInterruptMask(0);
        highResY = false;
        mapModPalette = false;
        blackScreen = false;
        setScreenMode(1);
        for (int i = 0; i < 33; i++) inks[i] = 0xff000000;
        inks[0x10] = 0xff808080;
        updateRenderers();
    }

    public void setSelectedInk(int value) {
        selInk = (value & 0x1f) < 0x10 ? value & 0x0f : 0x10;
    }

    public void setInk(int index, int value) {
        inks[index] = palTranslate[inkTranslate[value & 0x1f]];
    }

    public void setInkDirect(int index, int argb) {
        inks[index] = argb;
    }

    @Override
    public void writePort(int port, int value) {
        if ((value & 0x80) == 0) {
            if ((value & 0x40) == 0) {
                value &= 0x1f;
                selInk = value < 0x10 ? value : 0x10;
            } else {
                aleste.gaSetColour(selInk, value);
            }
        } else {
            AlesteMemory memory = aleste.getAlesteMemory();
            if ((value & 0x40) == 0) {
                setModeAndROMEnable(memory, value);
            } else {
                aleste.gaWriteRAMConfig(port, value);
            }
        }
    }

    public void setModeAndROMEnable(AlesteMemory memory, int value) {
        memory.setLowerEnabled((value & 0x04) == 0);
        memory.setUpperEnabled((value & 0x08) == 0);
        if ((value & 0x10) != 0) {
            r52 = 0;
            setInterruptMask(interruptMask & 0x70);
        }
        newMode = value & 0x03;
    }

    protected void setScreenMode(int mode) {
        if (screenMode != mode) {
            screenMode = mode;
            int effectiveMode = (mode == 3) ? 0 : mode;
            fullMap = fullMaps[effectiveMode];
            halfMap = halfMaps[effectiveMode];
            hiFullMap = hiFullMaps[effectiveMode];
            hiHalfMap = hiHalfMaps[effectiveMode];
        }
    }

    public void setInterruptMask(int value) {
        interruptMask = value;
        if (interruptMask != 0) z80.setInterrupt(1);
        else z80.clearInterrupt(1);
    }

    @Override
    public void setInterrupt(int mask) {
        r52 &= 0x1f;
        setInterruptMask(interruptMask & 0x70);
    }

    protected int calculateAddressCPC(int ma, int ra) {
        int addr = maTranslate[ma & 0x3fff];
        int addrHi = (addr >> 8) & 0xFF;
        addrHi &= 0xC7;
        addrHi |= (ra & 0x07) << 3;
        return ((addrHi << 8) | (addr & 0xFF)) & 0xFFFF;
    }

    protected int calculateAddressHiRes(int ma, int ra) {
        // Unlike CPC, MA10 supplies video address bit 11 in HIGHTX.
        int addr = maTranslate[ma & 0x3fff] | ((ma & 0x400) << 1);
        int addrHi = (addr >> 8) & 0xFF;
        int rc = ra << 3;
        addrHi &= 0xCF;
        addrHi |= (rc & 0x30) | ((rc & 0x08) << 3);
        return ((addrHi << 8) | (addr & 0xFF)) & 0xFFFF;
    }

    protected void fetchScreenData(int addr) {
        if (memory != null) {
            int a0 = addr & 0xFFFF;
            int a1 = (addr + 1) & 0xFFFF;
            screenData =
                    ((a0 < memory.length ? memory[a0] & 0xff : 0))
                            | ((a1 < memory.length ? memory[a1] & 0xff : 0) << 8);
        } else {
            screenData = 0;
        }
    }

    protected void processAndRender() {
        if (scanStarted) {
            if (hPos < HOFFSEND) {
                if (mapModPalette && !blackScreen) {
                    borderRenderer.render();
                } else {
                    renderer.render();
                }
            } else {
                endRenderer.render();
                render = scanStarted = false;
            }
        } else if (render && hPos >= HOFFSET) {
            startRenderer.render();
            scanStarted = true;
        }
    }

    @Override
    public void cycle() {
        // Caprice crtc.c doubles the complete CRTC cycle, not just fetching.
        // The monitor still sees one microsecond total (two half-us ticks).
        int ticks = highResMode ? 2 : 1;
        for (int i = 0; i < ticks; i++) {
            if (highResMode) {
                fetchScreenData(calculateAddressHiRes(crtc.getMA(), crtc.getRA()));
                if (rendering
                        && pixels != null
                        && crtc.isHDisp()
                        && crtc.isVDisp()
                        && offset >= 0
                        && offset + (halfSize ? 4 : 8) <= nativeEnd) {
                    if (mapModPalette && !blackScreen) borderRenderer.render();
                    else defRenderer.render();
                }
                crtc.cycle();
                continue;
            }
            renderMemoryAccess();
            advanceVideoTiming();
        }
    }

    protected void renderMemoryAccess() {
        int ma = crtc.getMA();
        int ra = crtc.getRA();
        int addr = highResMode ? calculateAddressHiRes(ma, ra) : calculateAddressCPC(ma, ra);
        fetchScreenData(addr);
        processAndRender();
    }

    protected void advanceVideoTiming() {
        crtc.cycle();

        if (inHSync) {
            hSyncCount++;
            if (hSyncCount == (highResMode ? 4 : 2)) {
                outHSync = true;
                super.hSyncStart();
            } else if (hSyncCount == (highResMode ? 14 : 7)) {
                endHSync();
            }
        }

        clock();
    }

    protected void endHSync() {
        if (outHSync) super.hSyncEnd();
        outHSync = false;
        inHSync = false;
        if (screenMode != newMode) setScreenMode(newMode);
    }

    @Override
    public void hSyncStart() {
        if (highResMode) return;
        hSyncCount = 0;
        inHSync = true;
        renderer = syncRenderer;
    }

    @Override
    public void hSync() {
        // HIGHTX: 2 renders per cycle * 8px per render = 16px per cycle
        // Normal: 1 render per cycle * 16px per render = 16px per cycle
        // Both paths cover the same monitor width. HIGHTX has twice as many
        // CRTC character clocks and half the horizontal pixel replication.
        int lineWidth = halfSize ? 384 : 768;

        if (render = rendering && (monitorLine >= 0 && monitorLine < 270)) {
            offset = scanStart;
            scanStart += lineWidth;
        }
        if (vSyncCount > 0) {
            if (--vSyncCount == 0) super.vSyncEnd();
        }
        scanStarted = false;
    }

    @Override
    public void hSyncEnd() {
        debug = aleste.getMode() != Aleste520EX.RUN;
        endHSync();

        r52++;
        if (vSyncInt > 0 && --vSyncInt == 0) {
            if (r52 >= 32) setInterruptMask(interruptMask | 0x80);
            r52 = 0;
        }
        if (r52 == 52) {
            r52 = 0;
            setInterruptMask(interruptMask | 0x80);
        }
        renderer =
                vSyncCount > 0
                        ? syncRenderer
                        : (crtc.isVDisp() && crtc.isHDisp() ? defRenderer : borderRenderer);
    }

    public void hDispEnd() {
        renderer = vSyncCount > 0 || crtc.isHSync() ? syncRenderer : borderRenderer;
    }

    public void hDispStart() {
        if (crtc.isVDisp()) nativeLine++;
        if (highResMode) {
            if (crtc.isVDisp()) {
                int width = halfSize ? 384 : 768;
                int active = crtc.getRegister(1) * (halfSize ? 4 : 8);
                int height = crtc.getRegister(6) * (crtc.getRegister(9) + 1);
                int y = nativeLine + Math.max(0, (270 - height) / 2);
                offset = y * width + Math.max(0, (width - active) / 2);
                nativeEnd =
                        pixels == null || y >= 270
                                ? 0
                                : Math.min(
                                        pixels.length,
                                        y * width
                                                + Math.min(
                                                        width,
                                                        Math.max(0, (width - active) / 2)
                                                                + active));
            }
            return;
        }
        renderer =
                vSyncCount > 0 || crtc.isHSync()
                        ? syncRenderer
                        : (crtc.isVDisp() ? defRenderer : borderRenderer);
    }

    @Override
    public void vSyncStart() {
        if (highResMode) {
            vSyncInt = 2;
            aleste.vSync();
            return;
        }
        super.vSyncStart();
        vSyncCount = 32;
        renderer = syncRenderer;
        vSyncInt = 2;
    }

    @Override
    public void vSyncEnd() {}

    @Override
    public void vSync(boolean interlace) {
        scanStart = offset = 0;
        aleste.vSync();
    }

    public void vDispStart() {
        nativeLine = -1;
        nativeEnd = 0;
        if (highResMode) {
            if (pixels != null) java.util.Arrays.fill(pixels, inks[16]);
        }
    }

    public void setMemory(byte[] value) {
        memory = value;
    }

    public void setRendering(boolean value) {
        rendering = value;
        if (!rendering) render = scanStarted = false;
    }

    public Dimension getDisplaySize(boolean large) {
        // HIGHTX uses same display size as normal - the extra resolution
        // is in the address space, not the pixel buffer
        return large ? FULL_DISPLAY_SIZE : HALF_DISPLAY_SIZE;
    }

    public void cursor() {}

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
            int pix = inks[ink];
            for (int i = 0; i < width; i++) if (offset < pixels.length) pixels[offset++] = pix;
        }
    }

    // CPC normal renderers - unchanged
    protected class HalfRenderer extends Renderer {
        @Override
        public void render() {
            int val = (screenData & 0xffff) << 3;
            for (int i = 0; i < 8; i++)
                if (offset < pixels.length) pixels[offset++] = inks[halfMap[val++]];
        }
    }

    protected class FullRenderer extends Renderer {
        @Override
        public void render() {
            int val = (screenData & 0xffff) << 4;
            for (int i = 0; i < 16; i++)
                if (offset < pixels.length) pixels[offset++] = inks[fullMap[val++]];
        }
    }

    protected class HalfStartRenderer extends Renderer {
        @Override
        public void render() {
            endPix = 8 - (((hPos - HOFFSET) >> 13) & 0x07);
            if (renderer == borderRenderer) {
                int pix = inks[16];
                for (int i = endPix; i < 8; i++) if (offset < pixels.length) pixels[offset++] = pix;
            } else if (renderer == defRenderer) {
                int val = ((screenData & 0xffff) << 3) + endPix;
                for (int i = endPix; i < 8; i++)
                    if (offset < pixels.length) pixels[offset++] = inks[halfMap[val++]];
            } else {
                int pix = inks[32];
                for (int i = endPix; i < 8; i++) if (offset < pixels.length) pixels[offset++] = pix;
            }
        }
    }

    protected class HalfEndRenderer extends Renderer {
        @Override
        public void render() {
            if (renderer == borderRenderer) {
                int pix = inks[16];
                for (int i = 0; i < endPix; i++) if (offset < pixels.length) pixels[offset++] = pix;
            } else if (renderer == defRenderer) {
                int val = (screenData & 0xffff) << 3;
                for (int i = 0; i < endPix; i++)
                    if (offset < pixels.length) pixels[offset++] = inks[halfMap[val++]];
            } else {
                int pix = inks[32];
                for (int i = 0; i < endPix; i++) if (offset < pixels.length) pixels[offset++] = pix;
            }
        }
    }

    protected class FullStartRenderer extends Renderer {
        @Override
        public void render() {
            endPix = 16 - (((hPos - HOFFSET) >> 12) & 0x0f);
            if (renderer == borderRenderer) {
                int pix = inks[16];
                for (int i = endPix; i < 16; i++)
                    if (offset < pixels.length) pixels[offset++] = pix;
            } else if (renderer == defRenderer) {
                int val = ((screenData & 0xffff) << 4) + endPix;
                for (int i = endPix; i < 16; i++)
                    if (offset < pixels.length) pixels[offset++] = inks[fullMap[val++]];
            } else {
                int pix = inks[32];
                for (int i = endPix; i < 16; i++)
                    if (offset < pixels.length) pixels[offset++] = pix;
            }
        }
    }

    protected class FullEndRenderer extends Renderer {
        @Override
        public void render() {
            if (renderer == borderRenderer) {
                int pix = inks[16];
                for (int i = 0; i < endPix; i++) if (offset < pixels.length) pixels[offset++] = pix;
            } else if (renderer == defRenderer) {
                int val = (screenData & 0xffff) << 4;
                for (int i = 0; i < endPix; i++)
                    if (offset < pixels.length) pixels[offset++] = inks[fullMap[val++]];
            } else {
                int pix = inks[32];
                for (int i = 0; i < endPix; i++) if (offset < pixels.length) pixels[offset++] = pix;
            }
        }
    }

    // HIGHTX renderers: 8px per call (fullSize), 4px per call (halfSize)
    protected class HiFullRenderer extends Renderer {
        @Override
        public void render() {
            int b0 = screenData & 0xff;
            int b1 = (screenData >> 8) & 0xff;
            int v0 = b0 << 2;
            int v1 = b1 << 2;
            for (int i = 0; i < 4; i++)
                if (offset < pixels.length) pixels[offset++] = inks[hiFullMap[v0++]];
            for (int i = 0; i < 4; i++)
                if (offset < pixels.length) pixels[offset++] = inks[hiFullMap[v1++]];
        }
    }

    protected class HiHalfRenderer extends Renderer {
        @Override
        public void render() {
            int b0 = screenData & 0xff;
            int b1 = (screenData >> 8) & 0xff;
            int v0 = b0 << 1;
            int v1 = b1 << 1;
            for (int i = 0; i < 2; i++)
                if (offset < pixels.length) pixels[offset++] = inks[hiHalfMap[v0++]];
            for (int i = 0; i < 2; i++)
                if (offset < pixels.length) pixels[offset++] = inks[hiHalfMap[v1++]];
        }
    }

    protected class HiFullStartRenderer extends Renderer {
        @Override
        public void render() {
            endPix = 8 - (((hPos - HOFFSET) >> 12) & 0x07);
            int b0 = screenData & 0xff;
            int b1 = (screenData >> 8) & 0xff;
            if (renderer == borderRenderer) {
                int pix = inks[16];
                for (int i = endPix; i < 8; i++) if (offset < pixels.length) pixels[offset++] = pix;
            } else if (renderer == defRenderer) {
                for (int i = endPix; i < 8; i++) {
                    int ink = (i < 4) ? hiFullMap[(b0 << 2) + i] : hiFullMap[(b1 << 2) + (i - 4)];
                    if (offset < pixels.length) pixels[offset++] = inks[ink];
                }
            } else {
                int pix = inks[32];
                for (int i = endPix; i < 8; i++) if (offset < pixels.length) pixels[offset++] = pix;
            }
        }
    }

    protected class HiFullEndRenderer extends Renderer {
        @Override
        public void render() {
            int b0 = screenData & 0xff;
            int b1 = (screenData >> 8) & 0xff;
            if (renderer == borderRenderer) {
                int pix = inks[16];
                for (int i = 0; i < endPix; i++) if (offset < pixels.length) pixels[offset++] = pix;
            } else if (renderer == defRenderer) {
                for (int i = 0; i < endPix; i++) {
                    int ink = (i < 4) ? hiFullMap[(b0 << 2) + i] : hiFullMap[(b1 << 2) + (i - 4)];
                    if (offset < pixels.length) pixels[offset++] = inks[ink];
                }
            } else {
                int pix = inks[32];
                for (int i = 0; i < endPix; i++) if (offset < pixels.length) pixels[offset++] = pix;
            }
        }
    }

    protected class HiHalfStartRenderer extends Renderer {
        @Override
        public void render() {
            endPix = 4 - (((hPos - HOFFSET) >> 13) & 0x03);
            int b0 = screenData & 0xff;
            int b1 = (screenData >> 8) & 0xff;
            if (renderer == borderRenderer) {
                int pix = inks[16];
                for (int i = endPix; i < 4; i++) if (offset < pixels.length) pixels[offset++] = pix;
            } else if (renderer == defRenderer) {
                for (int i = endPix; i < 4; i++) {
                    int ink = (i < 2) ? hiHalfMap[(b0 << 1) + i] : hiHalfMap[(b1 << 1) + (i - 2)];
                    if (offset < pixels.length) pixels[offset++] = inks[ink];
                }
            } else {
                int pix = inks[32];
                for (int i = endPix; i < 4; i++) if (offset < pixels.length) pixels[offset++] = pix;
            }
        }
    }

    protected class HiHalfEndRenderer extends Renderer {
        @Override
        public void render() {
            int b0 = screenData & 0xff;
            int b1 = (screenData >> 8) & 0xff;
            if (renderer == borderRenderer) {
                int pix = inks[16];
                for (int i = 0; i < endPix; i++) if (offset < pixels.length) pixels[offset++] = pix;
            } else if (renderer == defRenderer) {
                for (int i = 0; i < endPix; i++) {
                    int ink = (i < 2) ? hiHalfMap[(b0 << 1) + i] : hiHalfMap[(b1 << 1) + (i - 2)];
                    if (offset < pixels.length) pixels[offset++] = inks[ink];
                }
            } else {
                int pix = inks[32];
                for (int i = 0; i < endPix; i++) if (offset < pixels.length) pixels[offset++] = pix;
            }
        }
    }
}
