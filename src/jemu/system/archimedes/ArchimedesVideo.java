/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Frame renderer with raster-timed VIDC register replay.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.archimedes;

import java.awt.Dimension;
import java.util.Arrays;
import jemu.core.renderer.Renderer;

/**
 * Frame renderer with raster-timed VIDC register replay. Clocked output captures each scanline
 * before the guest can reuse its RAM. The register replay path also supports unclocked
 * debugger/test renders.
 *
 * <p>Raster palette fix: Lemmings (and many other games) reprogram the VIDC palette in the middle
 * of the frame, timed by the 2 MHz IOC timers because the VIDC1 has no raster interrupt. A frame
 * based renderer only ever sees the *final* palette, so the game area ends up with the colours
 * meant for the status panel (or vice versa).
 *
 * <p>Every VIDC write is now captured with the emulated beam position and replayed line by line
 * during render(). The beam position is a cheap CPU cycle counter (0..159999 per 50 Hz frame) fed
 * by Archimedes.cycle() through beam(int) - no extra emulation core needed.
 */
public final class ArchimedesVideo extends Renderer
        implements jemu.core.device.RegisterBusActivity.Source,
                jemu.core.device.VideoBusActivity.Source {
    private final transient jemu.core.device.VideoBusActivity boardMemory =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return boardMemory;
    }

    private byte boardReadArray(byte[] source, int address) {
        boardMemory.transfer(1);
        return source[address];
    }

    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    /** CPU cycles per emulated frame, must match Archimedes.cycle(). */
    private static final int FRAME_CYCLES = 160000;
    /** Fallback rasters per frame when VCR has not been programmed yet. */
    private static final int DEFAULT_RASTERS = 312;
    /**
     * Fine tuning in native rasters: moves mid-frame register changes down (+) or up (-) on screen,
     * in case a specific game still shows the split a few lines off (IRQ service latency on real
     * hardware).
     */
    private static final int LINE_OFFSET = 0;

    private final ArchimedesMemory memory;
    private final int[] registers = new int[64]; // live state (end of frame)
    private final int[] frameRegs = new int[64]; // state at frame start
    private final int[] work = new int[64]; // per-line state during render

    /**
     * Packed write events: beam cycle in bits 63..32, register in bits 31..26, data in bits 25..0.
     */
    private long[] events = new long[256];

    private int eventCount;
    /** CPU cycle within the current frame (set per emulated cycle by Archimedes). */
    private int beam;
    /** Rasters per emulated frame, derived from VIDC VCR. */
    private int rasters = DEFAULT_RASTERS;

    private int[] scannedPixels;
    private boolean scanPrepared, scanValid, scanDisplay;
    private int scanRasters, scanFrameEnd, scanRaster, nextScanCycle;
    private int scanRows, scanAddress, scanCursor, scanRepeat, scanRepeatX;
    private int scanOriginX, scanLeft, scanWidth, scanVStart;
    private int anchorBorderStart = -1,
            anchorBorderEnd,
            anchorWidth,
            anchorClock,
            anchorDepth,
            anchorDisplay;

    public ArchimedesVideo(ArchimedesMemory memory) {
        super("VIDC1a");
        this.memory = memory;
    }

    /** Called once per emulated cycle from Archimedes.cycle() with the frame cycle (0..159999). */
    final void beam(int cycle) {
        if (cycle < beam) clearScan();
        beam = cycle;
        if (!scanPrepared) prepareScan();
        if (scanPrepared && cycle >= nextScanCycle) scanUntil(cycle);
    }

    private static int timing(int[] r, int n) {
        return (r[n] >>> 14) & 1023;
    }

    private static int displayDelay(int depth) {
        return depth == 1 ? 19 : depth == 2 ? 11 : depth == 4 ? 7 : 5;
    }

    private void clearScan() {
        scanPrepared = scanValid = scanDisplay = false;
        scanRows = scanRaster = 0;
    }

    private void prepareScan() {
        if (pixels == null) return;
        int total = timing(frameRegs, 40) + 1;
        if (total < 256 || total > 1024 || timing(frameRegs, 44) <= timing(frameRegs, 43)) return;
        scanRasters = total;
        scanFrameEnd = (timing(frameRegs, 44) + 1) % total;
        scanRaster = scanRows = 0;
        scanPrepared = true;
        scanValid = scanDisplay = false;
        scanRepeat = total < 350 ? 2 : 1;
        if (scannedPixels == null) scannedPixels = new int[640 * 512];
        Arrays.fill(scannedPixels, 0);
        startScanRaster(scanFrameEnd);
        nextScanCycle = (FRAME_CYCLES + total - 1) / total;
    }

    private void startScanRaster(int raster) {
        if (raster == timing(registers, 44) + 1) scanDisplay = false;
        if (raster != timing(registers, 43) + 1) return;
        scanDisplay = scanValid = true;
        scanRows = 0;
        // MEMC loads VINIT/CINIT at display start. A later VINIT write selects
        // the next display, rather than changing the buffer already scanned.
        scanAddress = memory.dma[0];
        scanCursor = memory.dma[3];
        scanVStart = timing(registers, 43);
        int depth = 1 << ((registers[56] >>> 2) & 3), clock = registers[56] & 3;
        int width = (timing(registers, 36) - timing(registers, 35)) * 2;
        int hd = timing(registers, 35) * 2 + displayDelay(depth);
        int hb = timing(registers, 34) * 2 + 1, he = timing(registers, 37) * 2 + 1;
        scanRepeatX = (clock & 2) == 0 ? 2 : 1;
        // Retain the physical viewport when HDSR/HDER move together. Following
        // HDSR itself would cancel the fine-scroll displacement completely.
        // Pixel pipeline delay changes with colour depth, even when width,
        // borders and clock stay unchanged (RISC OS boot text -> desktop).
        if (hb != anchorBorderStart
                || he != anchorBorderEnd
                || width != anchorWidth
                || clock != anchorClock
                || depth != anchorDepth) {
            anchorBorderStart = hb;
            anchorBorderEnd = he;
            anchorWidth = width;
            anchorClock = clock;
            anchorDepth = depth;
            anchorDisplay = hd;
        }
        boolean cropped = he > hb && he - hb < width;
        scanOriginX = cropped ? hb : anchorDisplay;
        scanWidth = Math.min(640, Math.max(0, (cropped ? he - hb : width) * scanRepeatX));
        scanLeft = (640 - scanWidth) / 2;
    }

    private int wrapVideo(int address) {
        int start = memory.dma[1], end = memory.dma[2] + 16;
        return end > start && address >= end ? start + (address - end) % (end - start) : address;
    }

    private void scanUntil(int cycle) {
        while (scanRaster < scanRasters && cycle >= nextScanCycle) {
            if (scanDisplay) scanLine();
            scanRaster++;
            if (scanRaster < scanRasters)
                startScanRaster((scanFrameEnd + scanRaster) % scanRasters);
            nextScanCycle =
                    (int)
                            (((long) (scanRaster + 1) * FRAME_CYCLES + scanRasters - 1)
                                    / scanRasters);
        }
    }

    private void scanLine() {
        int depth = 1 << ((registers[56] >>> 2) & 3);
        int width = Math.max(0, (timing(registers, 36) - timing(registers, 35)) * 2);
        // VIDC consumes complete 32-bit words, including the last partial word.
        int stride = ((width * depth + 31) >>> 5) << 2;
        int hd = timing(registers, 35) * 2 + displayDelay(depth);
        int hb = timing(registers, 34) * 2 + 1, he = timing(registers, 37) * 2 + 1;
        int bs = timing(registers, 42), be = timing(registers, 45), raster = scanVStart + scanRows;
        boolean visible = be <= bs || (raster >= bs && raster < be);
        int y = scanRows * scanRepeat;
        if (y < 512) {
            int row = y * 640;
            Arrays.fill(scannedPixels, row, row + 640, visible ? rgb(registers[16]) : 0);
            if (visible && (memory.control & 1024) != 0) {
                int mask = (1 << depth) - 1, ramMask = memory.ram.length - 1;
                for (int x = scanLeft; x < scanLeft + scanWidth; x++) {
                    int physical = scanOriginX + (x - scanLeft) / scanRepeatX;
                    int sx = physical - hd;
                    if (sx < 0 || sx >= width || (he > hb && (physical < hb || physical >= he)))
                        continue;
                    int at = wrapVideo(scanAddress + (sx * depth >>> 3));
                    int index =
                            ((boardReadArray(memory.ram, at & ramMask) & 255)
                                            >>> ((sx * depth) & 7))
                                    & mask;
                    scannedPixels[row + x] =
                            depth == 8 ? colour256(registers, index) : rgb(registers[index]);
                }
                int cursorY = timing(registers, 46) + 1 - scanVStart;
                int cy = scanRows - cursorY, rows = timing(registers, 47) - timing(registers, 46);
                int cx = ((registers[38] & 0xffe000) >>> 13) + 6;
                if (cy >= 0 && cy < rows)
                    for (int sx = 0; sx < 32; sx++) {
                        int physical = cx + sx;
                        if (he > hb && (physical < hb || physical >= he)) continue;
                        int x = scanLeft + (physical - scanOriginX) * scanRepeatX;
                        int index =
                                ((boardReadArray(
                                                                memory.ram,
                                                                (scanCursor + cy * 8 + sx / 4)
                                                                        & ramMask)
                                                        & 255)
                                                >>> ((sx & 3) * 2))
                                        & 3;
                        if (index != 0)
                            for (int n = 0; n < scanRepeatX; n++)
                                if (x + n >= scanLeft && x + n < scanLeft + scanWidth)
                                    scannedPixels[row + x + n] = rgb(registers[16 + index]);
                    }
            }
            // Both host rows represent the same fetched PAL raster.
            if (scanRepeat == 2 && y + 1 < 512)
                System.arraycopy(scannedPixels, row, scannedPixels, row + 640, 640);
        }
        if ((memory.control & 1024) != 0) scanAddress = wrapVideo(scanAddress + stride);
        scanRows++;
    }

    public void reset() {
        Arrays.fill(registers, 0);
        Arrays.fill(frameRegs, 0);
        eventCount = 0;
        beam = 0;
        rasters = DEFAULT_RASTERS;
        clearScan();
        anchorBorderStart = -1;
        if (pixels != null) {
            Arrays.fill(pixels, 0);
        }
    }

    public Dimension getDisplaySize() {
        return new Dimension(640, 512);
    }

    public void write(int value) {
        boardRegisters.transfer(-1);
        registers[value >>> 26] = value & 0x3ffffff;
        memory.sound.vidc(value);
        if (eventCount == events.length) {
            events = Arrays.copyOf(events, events.length * 2);
        }
        // Pack the raw 32-bit write (register in bits 31..26, data in 25..0) with the beam cycle on
        // top.
        events[eventCount++] = ((long) beam << 32) | (value & 0xffffffffL);
    }

    public int palette(int i) {
        return rgb(registers[i]);
    }

    private static int rgb(int v) {
        return ((v & 15) * 17 << 16) | (((v >>> 4) & 15) * 17 << 8) | (((v >>> 8) & 15) * 17);
    }

    /**
     * Display line (in native rasters) of a packed write event.
     *
     * <p>beam 0 is the ioc.vsync() call at the emulated frame boundary. On real hardware the
     * vertical flyback signal (which the IOC timers and hence the games sync to) goes high at VDER,
     * the first raster *after* the last display line, and low again at VDSR. So beam 0 corresponds
     * to raster VDER of the VIDC vertical counter, not to raster 0. Display line 0 of the current
     * emulated frame therefore starts (rasters - height) rasters after the frame boundary.
     */
    private int eventLine(long event, int displayLead) {
        int cycle = (int) (event >>> 32);
        int line = (int) ((long) cycle * rasters / FRAME_CYCLES) - displayLead + LINE_OFFSET;
        return line < 0 ? 0 : line;
    }

    public void render() {
        if (scanPrepared) {
            scanUntil(FRAME_CYCLES);
            if (scanValid) {
                if (pixels != null) System.arraycopy(scannedPixels, 0, pixels, 0, 640 * 512);
                System.arraycopy(registers, 0, frameRegs, 0, 64);
                eventCount = 0;
                clearScan();
                return;
            }
        }
        if (pixels != null) {
            System.arraycopy(frameRegs, 0, work, 0, 64);
            int vdsr = (frameRegs[43] >>> 14) & 1023;
            int vcsr = (frameRegs[46] >>> 14) & 1023;
            int width = (((frameRegs[36] >>> 14) & 1023) - ((frameRegs[35] >>> 14) & 1023)) * 2;
            int height = ((frameRegs[44] >>> 14) & 1023) - vdsr;
            int vcr = ((frameRegs[40] >>> 14) & 1023) + 1;
            rasters = vcr >= 256 && vcr <= 1024 ? vcr : DEFAULT_RASTERS;
            boolean active = (memory.control & 1024) != 0 && width > 0 && height > 0;
            // Line doubling follows the scan rate, not the display-window height.
            // Games can extend a PAL display past 256 lines without changing it
            // into a high-resolution monitor mode.
            int repeat = rasters < 350 ? 2 : 1, repeatX = width <= 320 ? 2 : 1;
            // Rasters between the flyback interrupt (frame boundary) and display line 0.
            // Falls back to the border-only estimate if the mode is degenerate.
            int displayLead = height > 0 && height < rasters ? rasters - height : 0;

            int ev = 0,
                    depth = 1,
                    stride = 0,
                    address = memory.dma[0],
                    vstart = memory.dma[1],
                    vend = memory.dma[2] + 16;
            for (int y = 0; y < 512; y++) {
                int line = y / repeat;
                // Replay mid-frame register writes scheduled up to this line.
                while (ev < eventCount && eventLine(events[ev], displayLead) <= line) {
                    work[(int) (events[ev] >>> 26) & 63] = (int) events[ev] & 0x3ffffff;
                    ev++;
                }
                // VBSR/VBER independently blank the output, even when VDER still
                // describes a taller DMA window (Chuck Rock's title picture).
                int borderStart = (work[42] >>> 14) & 1023;
                int borderEnd = (work[45] >>> 14) & 1023;
                int raster = vdsr + line;
                boolean inBorder =
                        borderEnd <= borderStart || (raster >= borderStart && raster < borderEnd);
                Arrays.fill(pixels, y * 640, y * 640 + 640, inBorder ? rgb(work[16]) : 0);
                if (active && line < height && inBorder) {
                    // Depth may have been reprogrammed mid-frame.
                    int d = 1 << ((work[56] >>> 2) & 3);
                    if (d != depth) {
                        depth = d;
                        stride = (width * depth + 7) / 8;
                    } else if (stride == 0) {
                        stride = (width * depth + 7) / 8;
                    }
                    int rowBase = address + line * stride, limit = Math.min(640, width * repeatX);
                    for (int x = 0; x < limit; x++) {
                        int sx = x / repeatX;
                        int offset = rowBase + sx * depth / 8;
                        if (vend > vstart && offset >= vend) {
                            offset = vstart + (offset - vend) % (vend - vstart);
                        }
                        int index =
                                ((boardReadArray(memory.ram, offset & (memory.ram.length - 1))
                                                        & 255)
                                                >>> ((sx * depth) & 7))
                                        & ((1 << depth) - 1);
                        pixels[y * 640 + x] =
                                depth == 8 ? colour256(work, index) : rgb(work[index]);
                    }
                }
            }

            if (active) {
                int curDepth = 1 << ((work[56] >>> 2) & 3);
                int hstart =
                        ((frameRegs[35] >>> 14) & 1023) * 2
                                + (curDepth == 1 ? 19 : curDepth == 2 ? 11 : curDepth == 4 ? 7 : 5);
                int cx = ((frameRegs[38] & 0xffe000) >>> 13) + 6 - hstart,
                        cy = vcsr + 1 - vdsr,
                        rows = ((frameRegs[47] >>> 14) & 1023) - vcsr;
                for (int y = 0; y < Math.min(1024, rows * repeat); y++) {
                    for (int x = 0; x < 32 * repeatX; x++) {
                        int sx = x / repeatX;
                        int offset = memory.dma[3] + (y / repeat) * 8 + sx / 4,
                                index =
                                        ((boardReadArray(
                                                                        memory.ram,
                                                                        offset
                                                                                & (memory.ram.length
                                                                                        - 1))
                                                                & 255)
                                                        >>> ((sx & 3) * 2))
                                                & 3,
                                px = cx * repeatX + x,
                                py = cy * repeat + y;
                        if (index != 0 && px >= 0 && px < 640 && py >= 0 && py < 512) {
                            pixels[py * 640 + px] = rgb(work[16 + index]);
                        }
                    }
                }
            }
        }
        // End of frame: current live registers become the latched frame-start state.
        System.arraycopy(registers, 0, frameRegs, 0, 64);
        eventCount = 0;
        clearScan();
    }

    private static int colour256(int[] regs, int index) {
        int p = regs[index & 15],
                r = (p & 7) | ((index >>> 1) & 8),
                g = ((p >>> 4) & 3) | ((index >>> 3) & 12),
                b = ((p >>> 8) & 7) | ((index >>> 4) & 8);
        return (r * 17 << 16) | (g * 17 << 8) | (b * 17);
    }
}
