/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Gate Array hardware component for Amstrad CPC/Plus.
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

/**
 * Title: JEMU Description: The Java Emulation Platform Copyright: Copyright (c) 2002 Company:
 *
 * @author
 * @version 1.0
 */
public class GateArray extends MonitorRenderer
        implements CRTCListener, jemu.core.device.VideoBusActivity.Source {
    // The free-running oscillator stays within 63..65 us. Its temporary PLL
    // correction needs headroom beyond that range to acquire phase at either
    // boundary (e.g. R0=64). Clamping both to 65 us leaves a stable but shifted
    // picture whenever the incoming pulse is ahead of the monitor retrace phase.
    @Override
    protected int horizontalSyncMinimum() {
        return HSYNC_MIN - HSYNC_MAX_DEC;
    }

    @Override
    protected int horizontalSyncMaximum() {
        return HSYNC_MAX + HSYNC_MAX_INC;
    }

    private final transient jemu.core.device.VideoBusActivity videoBusActivity =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return videoBusActivity;
    }

    protected static final int HOFFSET = 0x0b0000 - 0x800; // Offset of monitor (half pixel adjust)
    protected static final int HOFFSEND = HOFFSET + 0x300000; // End of offset

    protected static Dimension HALF_DISPLAY_SIZE = new Dimension(384, 272);
    protected static Dimension FULL_DISPLAY_SIZE = new Dimension(768, 272);

    protected CPC cpc;
    protected Z80 z80;
    protected Basic6845 crtc;
    protected int r52;
    private boolean pendingHSyncIrq;
    private boolean pendingVSyncHSync;
    protected int vSyncInt = 0;
    protected int interruptMask;
    protected int hSyncCount;
    protected int vSyncCount = 0;
    protected int screenMode = -1;
    protected int newMode = 0;
    protected boolean inHSync = false;
    protected boolean outHSync = false;
    protected int[] inks = new int[33]; // Ink 32 is black (for Sync renderer);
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
    protected int selInk = 0;
    protected final int[] hardwareInks = new int[17];
    protected boolean render = true;
    protected boolean rendering = true;
    protected byte[] memory;
    protected int[] palTranslate = new int[4096];
    protected boolean halfSize = false;
    protected int screenData;
    // The RAM word fetched in this character slot is displayed in the next
    // slot (CRTC Compendium 9.2.2, C0 versus C0 displayed by the GA). Keep
    // display enable alongside the word; mode and ink latches remain live.
    private int displayData;
    private boolean displayEnable, delayedDisplayEnable;

    protected static final int[] maTranslate = new int[0x10000];

    protected static final int[] inkTranslate = {
        0x666, 0x666, 0xF06, 0xFF6, 0x006, 0x0F6, 0x606, 0x6F6,
        0x0F6, 0xFF6, 0xFF0, 0xFFF, 0x0F0, 0x0FF, 0x6F0, 0x6FF,
        0x006, 0xF06, 0xF00, 0xF0F, 0x000, 0x00F, 0x600, 0x60F,
        0x066, 0xF66, 0xF60, 0xF6F, 0x060, 0x06F, 0x660, 0x66F
    };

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

    public GateArray(CPC cpc) {
        super("Amstrad Gate Array");

        setCycleFrequency(1000000); // 1MHz
        this.cpc = cpc;
        z80 = cpc.z80;
        crtc = cpc.crtc;
        reset();

        for (int i = 0; i < 4096; i++) {
            int b = i & 0x00f;
            int r = (i & 0x0f0) >> 4;
            int g = (i & 0xf00) >> 8;
            g = g * 255 / 15;
            r = r * 255 / 15;
            b = b * 255 / 15;
            palTranslate[i] = 0xff000000 + (r << 16) + (g << 8) + b;
        }
        setHalfSize(true);
    }

    public void setHalfSize(boolean value) {
        if (halfSize != value || defRenderer == null) {
            halfSize = value;
            defRenderer = halfSize ? (Renderer) new HalfRenderer() : new FullRenderer();
            startRenderer = halfSize ? (Renderer) new HalfStartRenderer() : new FullStartRenderer();
            endRenderer = halfSize ? (Renderer) new HalfEndRenderer() : new FullEndRenderer();
            borderRenderer = new BorderRenderer(16, halfSize ? 8 : 16);
            syncRenderer = new BorderRenderer(32, halfSize ? 8 : 16);
            renderer = borderRenderer;
        }
    }

    @Override
    public void reset() {
        r52 = 0;
        screenData = displayData = 0;
        displayEnable = delayedDisplayEnable = false;
        pendingHSyncIrq = false;
        pendingVSyncHSync = false;
        setScreenMode(0);
        for (int i = 0; i < 33; i++) {
            inks[i] = 0xff000000;
        }
        inks[0x10] = 0xff808080;
        java.util.Arrays.fill(hardwareInks, 0x14);
        hardwareInks[16] = 0;
    }

    public void setSelectedInk(int value) {
        selInk = (value & 0x1f) < 0x10 ? value & 0x0f : 0x10;
    }

    public void setInk(int index, int value) {
        hardwareInks[index] = value & 0x1f;
        inks[index] = palTranslate[inkTranslate[value & 0x1f]];
    }

    @Override
    public void writePort(int port, int value) {
        if ((value & 0x80) == 0) {
            if ((value & 0x40) == 0) {
                value &= 0x1f;
                selInk = value < 0x10 ? value : 0x10;
            } else {
                setInk(selInk, value);
            }
        } else {
            CPCMemory memory = (CPCMemory) cpc.getMemory();
            if ((value & 0x40) == 0) {
                setModeAndROMEnable(memory, value);
            } else {
                memory.setRAMBank(value, port);
            }
        }
    }

    public void setModeAndROMEnable(CPCMemory memory, int value) {
        // TODO: For Plus, check value & 0x20 != 0 -> memory.mapSecondaryROM(value)
        memory.setLowerEnabled((value & 0x04) == 0);
        memory.setUpperEnabled((value & 0x08) == 0);
        if ((value & 0x10) != 0) {
            r52 = 0;
            setInterruptMask(interruptMask & 0x70);
        }
        newMode = value & 0x03;
    }

    protected void setScreenMode(int mode) {
        screenMode = mode;
        fullMap = fullMaps[mode];
        halfMap = halfMaps[mode];
    }

    public void setInterruptMask(int value) {
        interruptMask = value;
        if (interruptMask != 0) {
            z80.setInterrupt(1);
        } else {
            z80.clearInterrupt(1);
        }
    }

    @Override
    public void setInterrupt(int mask) {
        r52 &= 0x1f;
        setInterruptMask(interruptMask & 0x70);
    }

    @Override
    public void cycle() {
        // The GA clocks its interrupt divider one character after the CRTC
        // HSYNC falling edge. Counting in the callback advances interrupt
        // acceptance by four Z80 T states and breaks raster synchronisation.
        if (pendingHSyncIrq) {
            pendingHSyncIrq = false;
            countHSyncIrq(pendingVSyncHSync);
        }
        displayData = screenData & 0xffff;
        int addr = maTranslate[crtc.getMA()] + ((crtc.getRA() & 0x07) << 11);
        screenData =
                (screenData & 0xffff) << 16
                        | (memory[addr] & 0xff)
                        | ((memory[addr + 1] & 0xff) << 8);
        videoBusActivity.transfer(2);
        renderer =
                vSyncCount > 0 || crtc.isHSync()
                        ? syncRenderer
                        : (delayedDisplayEnable ? defRenderer : borderRenderer);
        delayedDisplayEnable = displayEnable;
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

        crtc.cycle();
        if (inHSync) {
            hSyncCount++;
            if (hSyncCount == 2) {
                outHSync = true;
                super.hSyncStart();
            } else if (hSyncCount == 7) {
                endHSync();
            }
        }
        clock();
    }

    // TODO: WinAPE does some weird stuff here to suit Overflow Preview 3
    protected void endHSync() {
        if (outHSync) {
            super.hSyncEnd();
        }
        outHSync = false;
        if (screenMode != newMode) {
            setScreenMode(newMode);
        }
    }

    @Override
    public void hSyncStart() {
        hSyncCount = 0;
        inHSync = true;
        renderer = syncRenderer;
    }

    @Override
    public void hSync() {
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
        debug = cpc.getMode() != CPC.RUN;
        endHSync();
        pendingHSyncIrq = true;
        pendingVSyncHSync = vSyncInt > 0;
        renderer =
                vSyncCount > 0
                        ? syncRenderer
                        : (crtc.isVDisp() && crtc.isHDisp() ? defRenderer : borderRenderer);
    }

    private void countHSyncIrq(boolean afterVSync) {
        if (++r52 == 52) {
            r52 = 0;
            setInterruptMask(interruptMask | 0x80);
        }
        if (afterVSync && vSyncInt > 0 && --vSyncInt == 0) {
            if (r52 >= 32) {
                setInterruptMask(interruptMask | 0x80);
            }
            r52 = 0;
        }
    }

    public void hDispEnd() {
        displayEnable = false;
    }

    public void hDispStart() {
        displayEnable = true;
    }

    @Override
    public void vSyncStart() {
        cpc.requestFrameSnapshot();
        super.vSyncStart();
        vSyncCount = 32;
        renderer = syncRenderer;
        vSyncInt = 2;
        // The divider is clocked one character after the HSYNC edge. If
        // VSYNC starts in between, that older edge must not become the first
        // of the two HSYNCs following VSYNC (R2+R3 can straddle C0=0).
        pendingVSyncHSync = false;
    }

    @Override
    public void vSyncEnd() {}

    @Override
    public void vSync(boolean interlace) {
        scanStart = offset = 0;
        cpc.vSync();
    }

    public void vDispStart() {}

    public void setMemory(byte[] value) {
        memory = value;
    }

    public void setRendering(boolean value) {
        rendering = value;
        if (!rendering) {
            render = scanStarted = false;
        }
    }

    public Dimension getDisplaySize(boolean large) {
        return large ? FULL_DISPLAY_SIZE : HALF_DISPLAY_SIZE;
    }

    public void cursor() {} // Not used on CPC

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
            for (int i = 0; i < width; i++) {
                pixels[offset++] = pix;
            }
        }
    }

    protected class HalfRenderer extends Renderer {

        @Override
        public void render() {
            int val = displayData << 3;
            for (int i = 0; i < 8; i++) {
                pixels[offset++] = inks[halfMap[val++]];
            }
        }
    }

    protected class FullRenderer extends Renderer {

        @Override
        public void render() {
            int val = displayData << 4;
            for (int i = 0; i < 16; i++) {
                pixels[offset++] = inks[fullMap[val++]];
            }
        }
    }

    protected class HalfStartRenderer extends Renderer {

        @Override
        public void render() {
            endPix = 8 - (((hPos - HOFFSET) >> 13) & 0x07);
            if (renderer == borderRenderer) {
                int pix = inks[16];
                for (int i = endPix; i < 8; i++) {
                    pixels[offset++] = pix;
                }
            } else if (renderer == defRenderer) {
                int val = (displayData << 3) + endPix;
                for (int i = endPix; i < 8; i++) {
                    pixels[offset++] = inks[halfMap[val++]];
                }
            } else {
                int pix = inks[32];
                for (int i = endPix; i < 8; i++) {
                    pixels[offset++] = pix;
                }
            }
        }
    }

    protected class HalfEndRenderer extends Renderer {

        @Override
        public void render() {
            if (renderer == borderRenderer) {
                int pix = inks[16];
                for (int i = 0; i < endPix; i++) {
                    pixels[offset++] = pix;
                }
            } else if (renderer == defRenderer) {
                int val = displayData << 3;
                for (int i = 0; i < endPix; i++) {
                    pixels[offset++] = inks[halfMap[val++]];
                }
            } else {
                int pix = inks[32];
                for (int i = 0; i < endPix; i++) {
                    pixels[offset++] = pix;
                }
            }
        }
    }

    protected class FullStartRenderer extends Renderer {

        @Override
        public void render() {
            endPix = 16 - (((hPos - HOFFSET) >> 12) & 0x0f);
            if (renderer == borderRenderer) {
                int pix = inks[16];
                for (int i = endPix; i < 16; i++) {
                    pixels[offset++] = pix;
                }
            } else if (renderer == defRenderer) {
                int val = (displayData << 4) + endPix;
                for (int i = endPix; i < 16; i++) {
                    pixels[offset++] = inks[fullMap[val++]];
                }
            } else {
                int pix = inks[32];
                for (int i = endPix; i < 16; i++) {
                    pixels[offset++] = pix;
                }
            }
        }
    }

    protected class FullEndRenderer extends Renderer {

        @Override
        public void render() {
            if (renderer == borderRenderer) {
                int pix = inks[16];
                for (int i = 0; i < endPix; i++) {
                    pixels[offset++] = pix;
                }
            } else if (renderer == defRenderer) {
                int val = displayData << 4;
                for (int i = 0; i < endPix; i++) {
                    pixels[offset++] = inks[fullMap[val++]];
                }
            } else {
                int pix = inks[32];
                for (int i = 0; i < endPix; i++) {
                    pixels[offset++] = pix;
                }
            }
        }
    }
}
