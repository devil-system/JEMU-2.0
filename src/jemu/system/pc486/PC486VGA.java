/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the PC486 VGA hardware component for PC 386/486.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.awt.Dimension;
import java.util.Arrays;
import java.util.Locale;
import jemu.core.renderer.Renderer;
import jemu.ui.Display;

/**
 * Vollständige S3 Paradise / Trio64 VGA/SVGA/XGA/EGA Emulation für PC486. VGA und S3/VESA-Modi mit
 * dynamischer Ausgabe bis 1600x1200.
 */
final class PC486VGA extends Renderer {

    private static final boolean TRACE_S3_PROBE = Boolean.getBoolean("jemu.pc486.vga.traceS3Probe");
    private static final int TRACE_S3_PROBE_LIMIT = 500;
    private static final boolean TRACE_MODE12_EXIT =
            Boolean.getBoolean("jemu.pc486.vga.traceMode12Exit");
    private static final boolean TRACE_MODE12_MEMORY =
            Boolean.getBoolean("jemu.pc486.vga.traceMode12Memory");
    private static final boolean TRACE_BIOS_MODES =
            Boolean.getBoolean("jemu.pc486.vga.traceBiosModes");
    private static final int MODE12_TRACE_SIZE = 512;

    // ─── Framebuffer ───────────────────────────────────────────────────
    static final int WIDTH = 800;
    static final int HEIGHT = 600;
    private volatile int frameWidth = WIDTH, frameHeight = HEIGHT;
    private volatile boolean resizePending;

    int getOutputWidth() {
        return frameWidth;
    }

    int getOutputHeight() {
        return frameHeight;
    }

    // ─── Text geometry ─────────────────────────────────────────────────
    private static final int TEXT_COLS = 80;
    private static final int TEXT_ROWS = 25;
    private static final int CHAR_W = 8;
    private static final int CHAR_H = 16;
    private static final int TEXT_WIDTH = TEXT_COLS * CHAR_W;
    private static final int TEXT_HEIGHT = TEXT_ROWS * CHAR_H;
    private static final int TEXT_LEFT = (WIDTH - TEXT_WIDTH) / 2;
    private static final int TEXT_TOP = (HEIGHT - TEXT_HEIGHT) / 2;

    // ─── Mode 13h ──────────────────────────────────────────────────────
    private static final int M13_WIDTH = 320;
    private static final int M13_HEIGHT = 200;
    private static final int M13_SCALE = 2;
    private static final int M13_LEFT = (WIDTH - M13_WIDTH * M13_SCALE) / 2;
    private static final int M13_TOP = (HEIGHT - M13_HEIGHT * M13_SCALE) / 2;

    // ─── SVGA ──────────────────────────────────────────────────────────
    private static final int SVGA_VRAM_SIZE = 4 * 1024 * 1024; // 4 MB für 32-Bit Modi
    private static final int SVGA_VRAM_MASK = SVGA_VRAM_SIZE - 1;

    // ─── EGA/CGA default 16-color palette (IRGB encoding) ─────────────
    private static final int[] EGA_PALETTE = {
        0xFF000000, // 0  black
        0xFF0000AA, // 1  blue
        0xFF00AA00, // 2  green
        0xFF00AAAA, // 3  cyan
        0xFFAA0000, // 4  red
        0xFFAA00AA, // 5  magenta
        0xFFAA5500, // 6  brown
        0xFFAAAAAA, // 7  light gray
        0xFF555555, // 8  dark gray
        0xFF5555FF, // 9  bright blue
        0xFF55FF55, // 10 bright green
        0xFF55FFFF, // 11 bright cyan
        0xFFFF5555, // 12 bright red
        0xFFFF55FF, // 13 bright magenta
        0xFFFFFF55, // 14 yellow
        0xFFFFFFFF // 15 white
    };

    // ─── Font detection ────────────────────────────────────────────────
    private static final byte[] FONT_A_PATTERN = {
        0x00,
        0x00,
        0x10,
        0x38,
        0x6c,
        (byte) 0xc6,
        (byte) 0xc6,
        (byte) 0xfe,
        (byte) 0xc6,
        (byte) 0xc6,
        (byte) 0xc6,
        (byte) 0xc6,
        0x00,
        0x00,
        0x00,
        0x00
    };

    // ─── VRAM ──────────────────────────────────────────────────────────
    // Four interleaved VGA planes make up the complete S3 VRAM.  Restricting
    // each plane to 64 KiB made every bank above the first one alias bank 0.
    private static final int PLANE_SIZE = SVGA_VRAM_SIZE / 4;
    private final byte[] plane0 = new byte[PLANE_SIZE];
    private final byte[] plane1 = new byte[PLANE_SIZE];
    private final byte[] plane2 = new byte[PLANE_SIZE];
    private final byte[] plane3 = new byte[PLANE_SIZE];
    private final byte[][] planes = {plane0, plane1, plane2, plane3};
    private final byte[] svgaVram = new byte[SVGA_VRAM_SIZE];
    private final PC486S3Engine engine = new PC486S3Engine(svgaVram);
    // Optionaler 8-bpp Render-Cache: vermeidet pro Frame die Byte->ARGB
    // Palette-Konvertierung in SVGA/VBE-256-Farbmodi. Kostet 16 MB RAM,
    // bringt aber bei 640x480/800x600 banked VESA spuerbar Performance.
    private static final boolean FAST_SVGA_ARGB_CACHE =
            Boolean.parseBoolean(System.getProperty("jemu.pc486.vga.fastSvgaArgbCache", "true"));
    private final int[] svgaArgb = new int[SVGA_VRAM_SIZE];
    private boolean svgaArgbCacheValid = true;
    private final boolean[] svgaArgbPages = new boolean[SVGA_VRAM_SIZE >>> 12];
    private int[] highColorFrame;
    private boolean highColorCacheValid, highColorFramePending;

    private final int[] latch = new int[4];
    private final int[] planarWriteValues = new int[4];
    private final byte[] font8x16 = new byte[256 * CHAR_H];

    // ─── DAC ───────────────────────────────────────────────────────────
    private final int[] dacRGB = new int[256];
    private final byte[] dacR6 = new byte[256];
    private final byte[] dacG6 = new byte[256];
    private final byte[] dacB6 = new byte[256];
    private final int[] color16Cache = new int[16];

    // ─── Register files ────────────────────────────────────────────────
    // Trio PLL/clock registers live at 10h-1Fh. They must not alias the
    // standard VGA sequencer (e.g. SR14 must not overwrite memory mode SR04).
    private final int[] seq = new int[0x20];
    private final int[] crtc = new int[0x100];
    private final int[] gfx = new int[0x10];
    private final int[] attr = new int[0x20];

    private int seqIndex, crtcIndex, gfxIndex, attrIndex;
    private boolean attrFlipFlop;
    private boolean attrPASEnabled;

    // ─── S3 extended ───────────────────────────────────────────────────
    private final int[] s3Regs = new int[0x100];
    private int s3Bank;
    private int s3MaExt;
    private int s3DisplayWidth = 1024;
    private int s3Bpp;
    private int s3CursorForeground, s3CursorBackground, s3CursorColorIndex;
    private int s3SubsysStatus;
    private int s3SubsysControl;
    private int s3SetupMode;
    private int s3AdvancedFunctionControl;
    private int svgaReadBank;
    private int svgaWriteBank;
    private boolean s3BankingEverUsed;
    private boolean s3ExtensionsEnabled = true;
    private boolean svgaBankingEnabled = true;
    private final AdapterType adapterType;
    private final String adapterRomName;
    private final S3Profile s3Profile;
    private int traceS3ProbeCount;
    private final int[] mode12TraceOp = new int[MODE12_TRACE_SIZE];
    private final int[] mode12TracePort = new int[MODE12_TRACE_SIZE];
    private final int[] mode12TraceValue = new int[MODE12_TRACE_SIZE];
    private final int[] mode12TraceSelect = new int[MODE12_TRACE_SIZE];
    private final int[] mode12TraceRepeat = new int[MODE12_TRACE_SIZE];
    private int mode12TracePos;
    private int mode12TraceCount;
    private final int[] mode12MemoryOp = new int[MODE12_TRACE_SIZE];
    private final int[] mode12MemoryOffset = new int[MODE12_TRACE_SIZE];
    private final int[] mode12MemoryValue = new int[MODE12_TRACE_SIZE];
    private final int[] mode12MemoryBitMask = new int[MODE12_TRACE_SIZE];
    private final int[] mode12MemoryRegisters = new int[MODE12_TRACE_SIZE];
    private final int[] mode12MemoryLatch = new int[MODE12_TRACE_SIZE];
    private final int[] mode12MemoryPlanes = new int[MODE12_TRACE_SIZE];
    private int mode12MemoryPos;
    private int mode12MemoryCount;

    // ─── Misc ──────────────────────────────────────────────────────────
    private int miscOutput;
    private int featureControl;

    // ─── DAC state ─────────────────────────────────────────────────────
    private int dacWriteIndex, dacReadIndex, dacSubIndex;
    private int dacLatchedR, dacLatchedG;
    private int dacState;
    private int dacMask;

    // The Phoenix Vision864 board uses an S3 SDAC. Its command and clock
    // registers share the standard DAC ports and are selected either through
    // CR55/CR43 (RS2) or the documented four-read sequence on port 3C6h.
    private final int[] sdacRegisters = new int[256];
    private int sdacMagicCount;
    private int sdacCommand;
    private int sdacWriteIndex;
    private int sdacReadIndex;
    private boolean sdacRegisterHighByte;

    // ─── Timing ────────────────────────────────────────────────────────
    private long cycleCount;
    private jemu.core.cpu.I486 timingCPU;
    private long timingCpuClock = 33_000_000;
    private long rasterClockStep = (28_322_000L << 32) / 33_000_000;
    private long rasterClockFraction;
    private static final long CYCLES_PER_FRAME = 28_322_000 / 60;
    private static final long CYCLES_PER_SCANLINE = CYCLES_PER_FRAME / 525;
    private static final long HBLANK_START = (CYCLES_PER_SCANLINE * 80) / 100;
    private static final long VBLANK_START_LINE = 480;

    private int a000Writes, b800Writes;

    // ─── Video mode tracking ───────────────────────────────────────────
    private int biosVideoMode = 0x03;

    protected VideoMode lastMode;
    protected final boolean debugMode = false;

    private enum VideoMode {
        TEXT_80x25,
        GFX_320x200x16, // Mode 0Dh (EGA/CGA)
        GFX_640x200x16, // Mode 0Eh (EGA)
        GFX_640x350x16, // Mode 10h (EGA)
        GFX_640x480x2, // Mode 11h (VGA mono)
        GFX_640x480x16, // Mode 12h (VGA)
        GFX_320x200x256, // Mode 13h (VGA chain-4)
        GFX_MODEX_256, // Mode-X   (planar 256)
        GFX_SVGA_256, // SVGA banked 256
        GFX_SVGA_16BPP, // 16-bit (HighColor)
        GFX_SVGA_24BPP, // 24-bit
        GFX_SVGA_32BPP, // 32-bit
        GFX_SVGA_4BPP, // SVGA planar 16 colors (800x600 16c etc.)
        GFX_XGA, // XGA 1024x768
        UNKNOWN
    }

    private enum AdapterType {
        VGA,
        S3
    }

    private static final class S3Profile {
        final String name;
        final int extendedId;
        final int newChipId;
        final int revision;
        final int initialCr53;
        final int initialCr59;
        final int initialCr5a;
        final int initialCr6c;

        S3Profile(
                String name,
                int extendedId,
                int newChipId,
                int revision,
                int initialCr53,
                int initialCr59,
                int initialCr5a,
                int initialCr6c) {
            this.name = name;
            this.extendedId = extendedId & 0xFF;
            this.newChipId = newChipId & 0xFF;
            this.revision = revision & 0xFF;
            this.initialCr53 = initialCr53 & 0xFF;
            this.initialCr59 = initialCr59 & 0xFF;
            this.initialCr5a = initialCr5a & 0xFF;
            this.initialCr6c = initialCr6c & 0xFF;
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    private final PC486CGA cga;
    private final PC486EGA ega;
    private boolean egaEnabled = Boolean.getBoolean("jemu.pc486.video.ega");

    boolean isEgaEnabled() {
        return egaEnabled;
    }

    void disableEgaForLegacyState() {
        egaEnabled = false;
    }

    boolean isLegacyIsaVideo() {
        return cgaEnabled || egaEnabled;
    }

    int readEgaRom(int offset) {
        return ega.romByte(offset);
    }

    private boolean legacyCgaVideoBios;

    boolean hasCgaVideoBios() {
        return !cgaEnabled || legacyCgaVideoBios;
    }

    private boolean cgaEnabled = Boolean.getBoolean("jemu.pc486.video.cga");

    boolean isCgaEnabled() {
        return cgaEnabled;
    }

    void importLegacyCgaState() {
        if (cgaEnabled) {
            legacyCgaVideoBios = true;
            cga.reset();
            cga.biosMode(biosVideoMode);
            for (int i = 0; i < 16384; i++)
                cga.write(i, (i & 1) == 0 ? plane0[i >>> 1] : plane1[i >>> 1]);
        }
    }

    PC486VGA(byte[] videoBios) {
        this(videoBios, null);
    }

    PC486VGA(byte[] videoBios, String biosName) {
        super("PC VGA");
        adapterRomName = biosName != null ? biosName : "";
        adapterType = detectAdapter(videoBios, adapterRomName);
        s3Profile = detectS3Profile(videoBios, adapterRomName);
        loadFont(videoBios);
        cga = new PC486CGA(videoBios, font8x16);
        ega = new PC486EGA();
        resetDac();
        reset();
    }

    void configureHardwareOptions(boolean s3ExtensionsEnabled, boolean svgaBankingEnabled) {
        egaEnabled = Boolean.getBoolean("jemu.pc486.video.ega");
        cgaEnabled = !egaEnabled && Boolean.getBoolean("jemu.pc486.video.cga");
        this.s3ExtensionsEnabled =
                !isLegacyIsaVideo() && s3ExtensionsEnabled && adapterType == AdapterType.S3;
        this.svgaBankingEnabled = svgaBankingEnabled && this.s3ExtensionsEnabled;
        updateLinearAperture();
        if (!this.s3ExtensionsEnabled) {
            s3Bank = 0;
            s3MaExt = 0;
            s3BankingEverUsed = false;
        }
        if (!this.svgaBankingEnabled) {
            svgaReadBank = 0;
            svgaWriteBank = 0;
        }
    }

    private static AdapterType detectAdapter(byte[] videoBios, String biosName) {
        String probe = buildProbe(videoBios, biosName);
        if (probe.contains("s3")
                || probe.contains("vision")
                || probe.contains("trio")
                || probe.contains("bahamas")
                || probe.contains("elsa")
                || probe.contains("paradise")) {
            return AdapterType.S3;
        }
        return AdapterType.VGA;
    }

    private static S3Profile detectS3Profile(byte[] videoBios, String biosName) {
        String probe = buildProbe(videoBios, biosName);
        if (probe.contains("86c775") || probe.contains("trio64v2")) {
            return new S3Profile("Trio64V2/DX", 0x89, 0x01, 0x16, 0x08, 0x70, 0x00, 0x01);
        }
        if (probe.contains("86c764")
                || probe.contains("s3_764")
                || probe.contains("9fx vision 330")
                || probe.contains("trio64")) {
            return new S3Profile("Trio64", 0x88, 0x11, 0x00, 0x00, 0x00, 0x00, 0x00);
        }
        if (probe.contains("elsaw") || probe.contains("vision964")) {
            return new S3Profile("Vision964", 0x88, 0xD0, 0x00, 0x00, 0x00, 0x0A, 0x00);
        }
        if (probe.contains("bahamas")) {
            return new S3Profile("Vision864", 0x88, 0xC0, 0x00, 0x00, 0x00, 0x0A, 0x00);
        }
        if (probe.contains("86c864") || probe.contains("vision864") || probe.contains("paradise")) {
            return new S3Profile("Vision864P", 0x88, 0xC1, 0x00, 0x00, 0x00, 0x0A, 0x00);
        }
        return new S3Profile("S3", 0x88, 0xC1, 0x00, 0x00, 0x00, 0x0A, 0x00);
    }

    private static String buildProbe(byte[] videoBios, String biosName) {
        String name = biosName == null ? "" : biosName.toLowerCase(Locale.ROOT);
        String rom = "";
        if (videoBios != null && videoBios.length > 0) {
            int len = Math.min(videoBios.length, 65536);
            char[] chars = new char[len];
            for (int i = 0; i < len; i++) {
                chars[i] = (char) (videoBios[i] & 0xff);
            }
            rom = new String(chars).toLowerCase(Locale.ROOT);
        }
        return name + "\n" + rom;
    }

    int getPciDeviceId() {
        return (s3Profile.extendedId << 8) | s3Profile.newChipId;
    }

    int getPciRevision() {
        return s3Profile.revision;
    }

    boolean isPciVgaClass() {
        return isS3Trio64() || isS3Trio64V2();
    }

    @Override
    public void setDisplay(Display value) {
        value.reconfigureImageSize(new Dimension(frameWidth, frameHeight), Display.SCALE_1, false);
        super.setDisplay(value);
    }

    void setBiosVideoMode(int mode) {
        highColorCacheValid = false;
        highColorFramePending = false;
        int oldMode = this.biosVideoMode & 0xFFFF;
        int newMode = mode & 0xFFFF;
        if (TRACE_BIOS_MODES && oldMode != newMode) {
            System.err.printf(
                    "[PC486/VGA-BIOS-MODE] %04X -> %04X %s%n",
                    oldMode, newMode, getRegistersForDebug());
        }
        if (TRACE_MODE12_EXIT && oldMode == 0x12 && newMode != 0x12) {
            dumpMode12MemoryTrace(newMode);
            dumpMode12PortTrace(newMode);
        }
        this.biosVideoMode = mode & 0xFFFF;
        if ((mode & 0xFFFF) <= 0x13) {
            s3BankingEverUsed = false;
            s3Bank = 0;
            s3MaExt = 0;
            svgaReadBank = 0;
            svgaWriteBank = 0;
        }
        if ((mode & 0xFFFF) >= 0x0D && (mode & 0xFFFF) <= 0x12) {
            resetDacToEga();
        }
    }

    int getBiosVideoMode() {
        return biosVideoMode;
    }

    void tracePortAccess(boolean write, int port, int value) {
        if (!TRACE_MODE12_EXIT || (biosVideoMode & 0xFFFF) != 0x12) {
            return;
        }
        int op = write ? 1 : 0;
        int p = port & 0xFFFF;
        // Retrace polling can alternate thousands of times and otherwise
        // evicts every diagnostically useful register access from the ring.
        if (!write && (p == 0x3BA || p == 0x3DA)) {
            return;
        }
        int v = value & 0xFF;
        int select =
                (seqIndex & 0x0F)
                        | ((gfxIndex & 0x0F) << 4)
                        | ((crtcIndex & 0xFF) << 8)
                        | ((attrIndex & 0x1F) << 16)
                        | (attrFlipFlop ? 0x200000 : 0);
        if (mode12TraceCount > 0) {
            int previous = (mode12TracePos - 1 + MODE12_TRACE_SIZE) % MODE12_TRACE_SIZE;
            if (mode12TraceOp[previous] == op
                    && mode12TracePort[previous] == p
                    && mode12TraceValue[previous] == v
                    && mode12TraceSelect[previous] == select) {
                mode12TraceRepeat[previous]++;
                return;
            }
        }
        int pos = mode12TracePos;
        mode12TraceOp[pos] = op;
        mode12TracePort[pos] = p;
        mode12TraceValue[pos] = v;
        mode12TraceSelect[pos] = select;
        mode12TraceRepeat[pos] = 1;
        mode12TracePos = (pos + 1) % MODE12_TRACE_SIZE;
        if (mode12TraceCount < MODE12_TRACE_SIZE) {
            mode12TraceCount++;
        }
    }

    private void dumpMode12PortTrace(int newMode) {
        System.err.printf(
                "[PC486/VGA-MODE12-EXIT] newMode=%04X entries=%d %s%n",
                newMode, mode12TraceCount, getRegistersForDebug());
        int start = (mode12TracePos - mode12TraceCount + MODE12_TRACE_SIZE) % MODE12_TRACE_SIZE;
        for (int n = 0; n < mode12TraceCount; n++) {
            int i = (start + n) % MODE12_TRACE_SIZE;
            int select = mode12TraceSelect[i];
            System.err.printf(
                    "[PC486/VGA-MODE12] %03d %s %04X %02X x%d "
                            + "seq=%X gfx=%X crtc=%02X attr=%02X ff=%d%n",
                    n,
                    mode12TraceOp[i] != 0 ? "OUT" : " IN",
                    mode12TracePort[i],
                    mode12TraceValue[i],
                    mode12TraceRepeat[i],
                    select & 0x0F,
                    (select >>> 4) & 0x0F,
                    (select >>> 8) & 0xFF,
                    (select >>> 16) & 0x1F,
                    (select >>> 21) & 1);
        }
    }

    private void traceMode12Memory(boolean write, int offset, int value) {
        if (!TRACE_MODE12_MEMORY || (biosVideoMode & 0xFFFF) != 0x12) {
            return;
        }
        int pos = mode12MemoryPos;
        mode12MemoryOp[pos] = write ? 1 : 0;
        mode12MemoryOffset[pos] = offset;
        mode12MemoryValue[pos] = value & 0xFF;
        mode12MemoryBitMask[pos] = gfx[8] & 0xFF;
        mode12MemoryRegisters[pos] =
                (seq[2] & 0x0F)
                        | ((seq[4] & 0x0F) << 4)
                        | ((gfx[0] & 0x0F) << 8)
                        | ((gfx[1] & 0x0F) << 12)
                        | ((gfx[2] & 0x0F) << 16)
                        | ((gfx[3] & 0x1F) << 20)
                        | ((gfx[4] & 0x03) << 25)
                        | ((gfx[5] & 0x0B) << 27);
        mode12MemoryLatch[pos] = packPlaneBytes(latch[0], latch[1], latch[2], latch[3]);
        mode12MemoryPlanes[pos] =
                packPlaneBytes(
                        planes[0][offset] & 0xFF, planes[1][offset] & 0xFF,
                        planes[2][offset] & 0xFF, planes[3][offset] & 0xFF);
        mode12MemoryPos = (pos + 1) % MODE12_TRACE_SIZE;
        if (mode12MemoryCount < MODE12_TRACE_SIZE) {
            mode12MemoryCount++;
        }
    }

    private static int packPlaneBytes(int p0, int p1, int p2, int p3) {
        return (p0 & 0xFF) | ((p1 & 0xFF) << 8) | ((p2 & 0xFF) << 16) | ((p3 & 0xFF) << 24);
    }

    private void dumpMode12MemoryTrace(int newMode) {
        if (!TRACE_MODE12_MEMORY) {
            return;
        }
        System.err.printf(
                "[PC486/VGA-MEM12-EXIT] newMode=%04X entries=%d%n", newMode, mode12MemoryCount);
        int start = (mode12MemoryPos - mode12MemoryCount + MODE12_TRACE_SIZE) % MODE12_TRACE_SIZE;
        for (int n = 0; n < mode12MemoryCount; n++) {
            int i = (start + n) % MODE12_TRACE_SIZE;
            int r = mode12MemoryRegisters[i];
            System.err.printf(
                    "[PC486/VGA-MEM12] %03d %s A%04X=%02X "
                            + "seq2=%X seq4=%X g0=%X g1=%X g2=%X g3=%02X "
                            + "g4=%X g5=%02X g8=%02X latch=%08X planes=%08X%n",
                    n,
                    mode12MemoryOp[i] != 0 ? "WR" : "RD",
                    mode12MemoryOffset[i] & 0xFFFF,
                    mode12MemoryValue[i],
                    r & 0x0F,
                    (r >>> 4) & 0x0F,
                    (r >>> 8) & 0x0F,
                    (r >>> 12) & 0x0F,
                    (r >>> 16) & 0x0F,
                    (r >>> 20) & 0x1F,
                    (r >>> 25) & 0x03,
                    (r >>> 27) & 0x0B,
                    mode12MemoryBitMask[i],
                    mode12MemoryLatch[i],
                    mode12MemoryPlanes[i]);
        }
    }

    boolean supportsVbeMode(int mode) {
        return getVbeModeWidth(mode) > 0 && getVbeModeHeight(mode) > 0 && getVbeModeBpp(mode) > 0;
    }

    boolean supportsVbeLinear(int mode) {
        return adapterType == AdapterType.S3
                && !isLegacyIsaVideo()
                && supportsVbeMode(mode)
                && getVbeModeBpp(mode) > 4;
    }

    int getVbeLinearBase() {
        int base = (crtc[0x59] << 24) | (crtc[0x5a] << 16);
        return base != 0 && base != 0xa0000 ? base : 0xe0000000;
    }

    boolean isVbeLinearEnabled() {
        return linearAperture != 0;
    }

    boolean setVbeMode(int mode) {
        highColorCacheValid = false;
        highColorFramePending = false;
        boolean linear = (mode & 0x4000) != 0;
        mode &= 0x3FFF;
        if (linear && !supportsVbeLinear(mode)) return false;
        if (!supportsVbeMode(mode)) {
            return false;
        }

        int width = getVbeModeWidth(mode);
        int height = getVbeModeHeight(mode);
        int bpp = getVbeModeBpp(mode);
        if (width <= 0 || height <= 0 || bpp <= 0) {
            return false;
        }

        setBiosVideoMode(mode);
        s3ExtensionsEnabled = true;
        svgaBankingEnabled = true;
        s3BankingEverUsed = true;
        s3Bank = 0;
        s3MaExt = 0;
        svgaReadBank = 0;
        svgaWriteBank = 0;

        // A BIOS mode set completes with scanout enabled. The native text
        // BIOS may have left either sequencer or attribute blanking active.
        seq[1] &= ~0x28;
        attrPASEnabled = true;
        seq[2] = 0x0F;
        // 4-bpp VBE 102h ist planar.  Gepackte VBE-Modi brauchen dagegen
        // 64-KiB-Bankfenster; updateS3Banks() benutzt dafür das Chain4-Bit als
        // Granularitäts-Hinweis (gesetzt => bank << 16).  Das vorherige pauschale
        // Löschen führte dazu, dass VESA-Bankwechsel nur 16 KiB weit sprangen bzw.
        // effektiv nur die ersten ~64 KiB sichtbar gefüllt wurden.
        seq[4] = bpp == 4 ? ((seq[4] | 0x04) & ~0x08) : ((seq[4] | 0x0C) & 0xFF);
        gfx[6] = 0x05; // VBE window A0000-AFFFF (64 KiB), nicht A0000-BFFFF aliasen
        gfx[8] = 0xFF;
        attr[0x10] &= ~0x40;
        attr[0x12] = 0x0F;

        crtc[0x0C] = 0x00;
        crtc[0x0D] = 0x00;
        crtc[0x08] &= ~0x60;
        crtc[0x12] = (height - 1) & 0xFF;
        crtc[0x07] =
                (crtc[0x07] & ~0x42)
                        | 0x10 // Line-Compare Bit 8 gesetzt lassen: zusammen mit CR09/CR18 = 0x3ff
                        // (aus)
                        | (((height - 1) & 0x100) != 0 ? 0x02 : 0x00)
                        | (((height - 1) & 0x200) != 0 ? 0x40 : 0x00);
        crtc[0x5e] = (crtc[0x5e] & ~2) | (((height - 1) & 0x400) != 0 ? 2 : 0);
        crtc[0x09] = 0x40; // MaxScanLine=1, kein Double-Scan; Line-Compare Bit 9 gesetzt
        crtc[0x18] = 0xFF;

        if (bpp == 4) {
            gfx[5] &= ~0x40;
            // 800x600x16 ist ein planarer VGA/SVGA-Modus.  Wenn hier das S3
            // Enhanced/Banked-Bit gesetzt wird, landen CPU-Schreibzugriffe im
            // linearen SVGA-Puffer, während renderSvga4Bpp() aus den VGA-Planes
            // liest -> schwarzes/kaputtes Bild.  Genau das war die VESA-Regression.
            s3Regs[0x31] &= ~0x08;
            s3Regs[0x50] = 0x80;
            crtc[0x13] = Math.max(1, width / 16) & 0xFF;
        } else {
            gfx[5] |= 0x40;
            s3Regs[0x31] |= 0x08;
            int depthBits;
            if (bpp <= 8) {
                depthBits = 0x00;
            } else if (bpp <= 16) {
                depthBits = 0x10;
            } else if (bpp == 24) {
                depthBits = 0x20;
            } else {
                depthBits = 0x30;
            }
            int widthBits =
                    width <= 640
                            ? 0x40
                            : width == 800 ? 0x80 : width == 1280 ? 0xc0 : width == 1600 ? 0x81 : 0;
            s3Regs[0x50] = widthBits | depthBits;
            int bytesPerPixel = Math.max(1, (bpp + 7) / 8);
            int offset = Math.max(1, (width * bytesPerPixel) / 8);
            crtc[0x13] = offset & 255;
            crtc[0x51] = s3Regs[0x51] = (crtc[0x51] & ~0x30) | ((offset >>> 4) & 0x30);
        }
        crtc[0x31] = s3Regs[0x31];
        crtc[0x50] = s3Regs[0x50];
        updateS3WidthAndDepth();
        updateS3Banks();
        if (linear) {
            int base = getVbeLinearBase();
            crtc[0x59] = s3Regs[0x59] = (base >>> 24) & 255;
            crtc[0x5a] = s3Regs[0x5a] = (base >>> 16) & 255;
            crtc[0x58] = s3Regs[0x58] = (crtc[0x58] & ~3) | 0x13;
        } else {
            crtc[0x58] &= ~0x10;
            s3Regs[0x58] = crtc[0x58];
        }
        updateLinearAperture();
        lastMode = null;
        return true;
    }

    /**
     * Setzt das VBE-Bankfenster in 64-KiB-Einheiten (VBE INT 10h AX=4F05h).
     *
     * <p>Manche BIOS-Shims setzen bisher nur den Modus und vergessen anschließend, die
     * VGA/S3-Bankregister sichtbar nachzuführen. Dann enthält bei 640x480x8 nur Bank 0 Daten: 65536
     * / 640 = ca. 102 Bildzeilen – genau der zu niedrige Screen. Diese Helper sind absichtlich
     * package-private, damit die CPU/BIOS- Emulation sie direkt aus der 4F05h-Behandlung aufrufen
     * kann.
     */
    void setVbeBank(int bank) {
        setVbeBank(0, bank);
    }

    void setVbeBank(int window, int bank) {
        bank &= 0xFF;
        int bankAddress = (bank << 16) & SVGA_VRAM_MASK;
        if ((window & 0x01) == 0) {
            svgaReadBank = bankAddress;
        }
        svgaWriteBank = bankAddress;
        s3Bank = bank;
        s3BankingEverUsed = true;
        // Auch die S3-Register spiegeln, falls ein BIOS/Treiber sie danach liest.
        s3Regs[0x35] = (s3Regs[0x35] & 0xF0) | (bank & 0x0F);
        s3Regs[0x6A] = bank;
        crtc[0x35] = s3Regs[0x35];
        crtc[0x6A] = bank;
        lastMode = null;
    }

    void setVbeWindow(int window, int bank) {
        setVbeBank(window, bank);
    }

    /** Wird von PC486Memory aufgerufen wenn das BIOS den Video-Modus in die BDA schreibt. */
    void notifyBdaVideoModeWrite(int mode) {
        if (egaEnabled) return;
        if (cgaEnabled) {
            cga.biosMode(mode);
            return;
        }
        mode &= 0xFF;
        if (mode != (biosVideoMode & 0xFF) && mode <= 0x7F) {
            setBiosVideoMode(mode);
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    @Override
    public void reset() {
        if (ega != null) ega.reset();
        legacyCgaVideoBios = false;
        if (cga != null) cga.reset();
        highColorCacheValid = false;
        highColorFramePending = false;
        Arrays.fill(plane0, (byte) 0);
        Arrays.fill(plane1, (byte) 0);
        Arrays.fill(plane2, (byte) 0);
        Arrays.fill(plane3, (byte) 0);
        Arrays.fill(svgaVram, (byte) 0);
        engine.reset();
        if (FAST_SVGA_ARGB_CACHE) {
            Arrays.fill(svgaArgb, dacRGB[0]);
            Arrays.fill(svgaArgbPages, true);
            svgaArgbCacheValid = true;
        }

        for (int ch = 0; ch < 256; ch++) {
            System.arraycopy(font8x16, ch * CHAR_H, plane2, ch * 32, CHAR_H);
        }
        for (int cell = 0; cell < TEXT_COLS * TEXT_ROWS; cell++) {
            plane0[cell] = 0x20;
            plane1[cell] = 0x07;
        }

        Arrays.fill(seq, 0);
        Arrays.fill(crtc, 0);
        Arrays.fill(gfx, 0);
        Arrays.fill(attr, 0);
        Arrays.fill(latch, 0);
        Arrays.fill(s3Regs, 0);

        s3Bank = 0;
        s3MaExt = 0;
        s3DisplayWidth = 1024;
        s3Bpp = 0;
        s3CursorForeground = s3CursorBackground = s3CursorColorIndex = 0;
        s3SubsysStatus = 0x10;
        s3SubsysControl = 0;
        s3SetupMode = 0;
        s3AdvancedFunctionControl = 0;
        svgaReadBank = 0;
        svgaWriteBank = 0;
        s3BankingEverUsed = false;
        biosVideoMode = 0x03;

        if (adapterType == AdapterType.S3) {
            crtc[0x36] = 0x1E;
            crtc[0x37] = 0xE1;
            crtc[0x53] = s3Profile.initialCr53;
            crtc[0x59] = s3Profile.initialCr59;
            crtc[0x5A] = s3Profile.initialCr5a;
            crtc[0x6C] = s3Profile.initialCr6c;
            s3Regs[0x36] = crtc[0x36];
            s3Regs[0x37] = crtc[0x37];
            s3Regs[0x53] = crtc[0x53];
            s3Regs[0x59] = crtc[0x59];
            s3Regs[0x5A] = crtc[0x5A];
            s3Regs[0x6C] = crtc[0x6C];
        }

        seq[0] = 0x03;
        seq[1] = 0x00;
        seq[2] = 0x03;
        seq[3] = 0x00;
        seq[4] = 0x02;

        gfx[4] = 0x00;
        gfx[5] = 0x10;
        gfx[6] = 0x0e;
        gfx[8] = 0xff;

        for (int i = 0; i < 16; i++) attr[i] = i;
        attr[0x10] = 0x0c;
        attr[0x11] = 0x00;
        attr[0x12] = 0x0f;
        attr[0x13] = 0x08;
        attr[0x14] = 0x00;

        crtc[0x00] = 0x5f;
        crtc[0x01] = 0x4f;
        crtc[0x02] = 0x50;
        crtc[0x03] = 0x82;
        crtc[0x04] = 0x55;
        crtc[0x05] = 0x81;
        crtc[0x06] = 0xbf;
        crtc[0x07] = 0x1f;
        crtc[0x08] = 0x00;
        crtc[0x09] = 0x4f;
        crtc[0x0a] = 0x0d;
        crtc[0x0b] = 0x0e;
        crtc[0x0c] = 0x00;
        crtc[0x0d] = 0x00;
        crtc[0x0e] = 0x00;
        crtc[0x0f] = 0x00;
        crtc[0x12] = 0x8f;
        crtc[0x13] = 0x28;
        crtc[0x14] = 0x1f;
        crtc[0x17] = 0xa3;
        crtc[0x18] = 0xff;

        seqIndex = crtcIndex = gfxIndex = attrIndex = 0;
        attrFlipFlop = false;
        attrPASEnabled = false;

        miscOutput = 0x67;
        featureControl = 0;

        dacWriteIndex = dacReadIndex = dacSubIndex = 0;
        dacLatchedR = dacLatchedG = 0;
        dacState = 0;
        dacMask = 0xFF;
        Arrays.fill(sdacRegisters, 0);
        sdacMagicCount = 0;
        sdacCommand = 0;
        sdacWriteIndex = 0;
        sdacReadIndex = 0;
        sdacRegisterHighByte = false;

        cycleCount = 0;
        rasterClockFraction = 0;
        a000Writes = b800Writes = 0;
        updateLinearAperture();
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Memory
    // ═══════════════════════════════════════════════════════════════════
    void afterStateRestore() {
        updateLinearAperture();
        highColorCacheValid = false;
        highColorFramePending = false;
        resizePending = false;
        seqIndex &= (isS3Trio64() || isS3Trio64V2()) ? 0x1f : 0x0f;
        crtcIndex &= 0xff;
        gfxIndex &= 0x0f;
        attrIndex &= 0x1f;
        dacWriteIndex &= 0xff;
        dacReadIndex &= 0xff;
        if (dacSubIndex < 0 || dacSubIndex > 2) {
            dacSubIndex = 0;
        }

        for (int i = 0; i < 256; i++) {
            int r = dacR6[i] & 0x3f;
            int g = dacG6[i] & 0x3f;
            int b = dacB6[i] & 0x3f;
            dacRGB[i] = 0xff000000 | (expand6to8(r) << 16) | (expand6to8(g) << 8) | expand6to8(b);
        }

        if (adapterType != AdapterType.S3) {
            s3ExtensionsEnabled = false;
            svgaBankingEnabled = false;
            s3Bank = 0;
            s3MaExt = 0;
            svgaReadBank = 0;
            svgaWriteBank = 0;
        } else {
            if (!supportsCr6xBanking()) {
                // States produced before CR6A was modelled per chip could
                // contain a bank and VRAM-size code obtained from a register
                // that does not exist on Vision864. Rebuild the real 864
                // state from CR35/CR51 and retain the configured 4 MiB size.
                s3Bank = (s3Regs[0x35] & 0x0F) | ((s3Regs[0x51] & 0x0C) << 2);
                s3MaExt =
                        (s3MaExt & 0x10)
                                | ((s3Regs[0x31] >>> 4) & 0x03)
                                | ((s3Regs[0x51] & 0x03) << 2);
                if ((crtc[0x36] & 0xE0) != 0) {
                    crtc[0x36] = (crtc[0x36] & 0x1C) | 0x02;
                    s3Regs[0x36] = crtc[0x36];
                }
                updateS3Banks();
            } else {
                s3Bank &= 0xff;
                s3MaExt &= 0xff;
            }
            svgaReadBank &= SVGA_VRAM_MASK;
            svgaWriteBank &= SVGA_VRAM_MASK;
        }

        lastMode = null;
    }

    private transient volatile long linearAperture;

    boolean handlesLinearMemory(int address) {
        long aperture = linearAperture;
        return aperture != 0
                && Integer.compareUnsigned(address - (int) (aperture >>> 32), (int) aperture) < 0;
    }

    private void updateLinearAperture() {
        int control = crtc[0x58];
        int sizeCode = control & 3;
        long base = ((long) (crtc[0x59] & 255) << 24) | ((long) (crtc[0x5a] & 255) << 16);
        if (isLegacyIsaVideo()
                || adapterType != AdapterType.S3
                || (control & 0x10) == 0
                || sizeCode == 0
                || base == 0
                || base == 0xa0000) {
            linearAperture = 0;
            return;
        }
        int size = (int) Math.min(1L << (sizeCode + 19), (1L << 32) - base);
        linearAperture = (base << 32) | size;
    }

    int readPciApertureByte(int reg) {
        return reg == 0x12 ? (crtc[0x5a] & 0x80) : crtc[0x59];
    }

    void writePciApertureByte(int reg, int value) {
        int index = reg == 0x12 ? 0x5a : 0x59;
        crtc[index] = s3Regs[index] = reg == 0x12 ? (value & 0x80) : (value & 255);
        updateLinearAperture();
    }

    int readLinearMemory(int address) {
        return svgaVram[address & SVGA_VRAM_MASK] & 255;
    }

    void writeLinearMemory(int address, int value) {
        highColorCacheValid = false;
        highColorFramePending = false;
        int offset = address & SVGA_VRAM_MASK;
        svgaVram[offset] = (byte) value;
        if (FAST_SVGA_ARGB_CACHE && svgaArgbCacheValid) svgaArgb[offset] = dacRGB[value & dacMask];
    }

    private boolean isEngineMemory(int address) {
        return !isLegacyIsaVideo()
                && adapterType == AdapterType.S3
                && (crtc[0x53] & 0x10) != 0
                && (address & 0xffff0000) == 0xa0000;
    }

    private int getCpuMemoryMapMode() {
        // S3 enhanced addressing overrides the legacy VGA aperture selection.
        return adapterType == AdapterType.S3 && (crtc[0x31] & 0x08) != 0 ? 1 : (gfx[6] >>> 2) & 3;
    }

    boolean handlesMemory(int address) {
        if (cgaEnabled) return address >= 0xb8000 && address <= 0xbffff;
        long a = address & 0xFFFFFFFFL;
        return a >= 0xA0000L && a <= 0xBFFFFL;
    }

    int readMemory(int address) {
        if (egaEnabled) return ega.read(address);
        if (cgaEnabled) return cga.read(address);
        if (isEngineMemory(address)) return engine.read(address & 65535);
        int memoryMapMode = getCpuMemoryMapMode();
        int offset;
        switch (memoryMapMode) {
            case 0:
                offset = (address - 0xA0000) & 0x1FFFF;
                break;
            case 1:
                if ((address & 0xFFFFF) < 0xA0000 || (address & 0xFFFFF) > 0xAFFFF) return 0xFF;
                offset = (address - 0xA0000) & 0xFFFF;
                break;
            case 2:
                if ((address & 0xFFFFF) < 0xB0000 || (address & 0xFFFFF) > 0xB7FFF) return 0xFF;
                offset = (address - 0xB0000) & 0x7FFF;
                break;
            case 3:
            default:
                if ((address & 0xFFFFF) < 0xB8000 || (address & 0xFFFFF) > 0xBFFFF) return 0xFF;
                offset = (address - 0xB8000) & 0x7FFF;
                break;
        }

        if (isFastPackedVbeBankedMode() || isSvgaBankedMode()) {
            return readSvgaBanked(offset);
        }
        if ((seq[4] & 0x08) != 0) {
            return readChain4(offset);
        }
        if ((seq[4] & 0x04) == 0) {
            return readOddEven(offset);
        }
        return readPlanar(offset);
    }

    void writeMemory(int address, int value) {
        if (egaEnabled) {
            ega.write(address, value);
            return;
        }
        if (cgaEnabled) {
            cga.write(address, value);
            return;
        }
        highColorCacheValid = false;
        highColorFramePending = false;
        if (isEngineMemory(address)) {
            engine.setFormat(s3DisplayWidth, s3Bpp == 0 ? 1 : s3Bpp == 1 ? 2 : s3Bpp == 2 ? 3 : 4);
            engine.write(address & 65535, value);
            return;
        }
        int memoryMapMode = getCpuMemoryMapMode();
        int offset;
        switch (memoryMapMode) {
            case 0:
                offset = (address - 0xA0000) & 0x1FFFF;
                if (offset < 0x10000) a000Writes++;
                break;
            case 1:
                if ((address & 0xFFFFF) < 0xA0000 || (address & 0xFFFFF) > 0xAFFFF) return;
                offset = (address - 0xA0000) & 0xFFFF;
                a000Writes++;
                break;
            case 2:
                if ((address & 0xFFFFF) < 0xB0000 || (address & 0xFFFFF) > 0xB7FFF) return;
                offset = (address - 0xB0000) & 0x7FFF;
                break;
            case 3:
            default:
                if ((address & 0xFFFFF) < 0xB8000 || (address & 0xFFFFF) > 0xBFFFF) return;
                offset = (address - 0xB8000) & 0x7FFF;
                b800Writes++;
                break;
        }

        value &= 0xFF;

        if (isFastPackedVbeBankedMode() || isSvgaBankedMode()) {
            writeSvgaBanked(offset, value);
            return;
        }
        if ((seq[4] & 0x08) != 0) {
            writeChain4(offset, value);
            return;
        }
        if ((seq[4] & 0x04) == 0) {
            writeOddEven(offset, value);
            return;
        }
        writePlanar(offset, value);
    }

    private int getMemoryOffsetForCpuAddress(int address, int accessSize) {
        if (isEngineMemory(address)) return -1;
        int memoryMapMode = getCpuMemoryMapMode();
        int a = address & 0xFFFFF;
        switch (memoryMapMode) {
            case 0:
                return (address - 0xA0000) & 0x1FFFF;
            case 1:
                if (a < 0xA0000 || a + accessSize - 1 > 0xAFFFF) return -1;
                return (address - 0xA0000) & 0xFFFF;
            case 2:
                if (a < 0xB0000 || a + accessSize - 1 > 0xB7FFF) return -1;
                return (address - 0xB0000) & 0x7FFF;
            case 3:
            default:
                if (a < 0xB8000 || a + accessSize - 1 > 0xBFFFF) return -1;
                return (address - 0xB8000) & 0x7FFF;
        }
    }

    public int readMemoryWord(int address) {
        if (isLegacyIsaVideo()) {
            return readMemory(address) | (readMemory(address + 1) << 8);
        }
        int offset = getMemoryOffsetForCpuAddress(address, 2);
        if (offset >= 0
                && (isFastPackedVbeBankedMode() || isSvgaBankedMode())
                && (offset & 0xFFFF) <= 0xFFFE) {
            int bank = isVideo7Mode() ? getVideo7ReadBank() : svgaReadBank;
            int addr = (bank + (offset & 0xFFFF)) & SVGA_VRAM_MASK;
            return (svgaVram[addr] & 0xFF) | ((svgaVram[(addr + 1) & SVGA_VRAM_MASK] & 0xFF) << 8);
        }
        return readMemory(address) | (readMemory(address + 1) << 8);
    }

    public int readMemoryDword(int address) {
        if (isLegacyIsaVideo()) {
            return readMemoryWord(address) | (readMemoryWord(address + 2) << 16);
        }
        int offset = getMemoryOffsetForCpuAddress(address, 4);
        if (offset >= 0
                && (isFastPackedVbeBankedMode() || isSvgaBankedMode())
                && (offset & 0xFFFF) <= 0xFFFC) {
            int bank = isVideo7Mode() ? getVideo7ReadBank() : svgaReadBank;
            int addr = (bank + (offset & 0xFFFF)) & SVGA_VRAM_MASK;
            return (svgaVram[addr] & 0xFF)
                    | ((svgaVram[(addr + 1) & SVGA_VRAM_MASK] & 0xFF) << 8)
                    | ((svgaVram[(addr + 2) & SVGA_VRAM_MASK] & 0xFF) << 16)
                    | ((svgaVram[(addr + 3) & SVGA_VRAM_MASK] & 0xFF) << 24);
        }
        return readMemory(address)
                | (readMemory(address + 1) << 8)
                | (readMemory(address + 2) << 16)
                | (readMemory(address + 3) << 24);
    }

    public int writeMemoryWord(int address, int value) {
        if (isLegacyIsaVideo()) {
            writeMemory(address, value);
            writeMemory(address + 1, value >>> 8);
            return value & 65535;
        }
        highColorCacheValid = false;
        highColorFramePending = false;
        int offset = getMemoryOffsetForCpuAddress(address, 2);
        if (offset >= 0
                && (isFastPackedVbeBankedMode() || isSvgaBankedMode())
                && (offset & 0xFFFF) <= 0xFFFE) {
            int bank = isVideo7Mode() ? getVideo7WriteBank() : svgaWriteBank;
            int addr = (bank + (offset & 0xFFFF)) & SVGA_VRAM_MASK;
            svgaVram[addr] = (byte) value;
            svgaVram[(addr + 1) & SVGA_VRAM_MASK] = (byte) (value >>> 8);
            if (FAST_SVGA_ARGB_CACHE && svgaArgbCacheValid) {
                svgaArgb[addr] = dacRGB[(value & 0xFF) & dacMask];
                svgaArgb[(addr + 1) & SVGA_VRAM_MASK] = dacRGB[((value >>> 8) & 0xFF) & dacMask];
            }
            return value & 0xFFFF;
        }
        writeMemory(address, value & 0xFF);
        writeMemory(address + 1, (value >>> 8) & 0xFF);
        return value & 0xFFFF;
    }

    public int writeMemoryDword(int address, int value) {
        if (isLegacyIsaVideo()) {
            writeMemoryWord(address, value);
            writeMemoryWord(address + 2, value >>> 16);
            return value;
        }
        highColorCacheValid = false;
        highColorFramePending = false;
        int offset = getMemoryOffsetForCpuAddress(address, 4);
        if (offset >= 0
                && (isFastPackedVbeBankedMode() || isSvgaBankedMode())
                && (offset & 0xFFFF) <= 0xFFFC) {
            int bank = isVideo7Mode() ? getVideo7WriteBank() : svgaWriteBank;
            int addr = (bank + (offset & 0xFFFF)) & SVGA_VRAM_MASK;
            svgaVram[addr] = (byte) value;
            svgaVram[(addr + 1) & SVGA_VRAM_MASK] = (byte) (value >>> 8);
            svgaVram[(addr + 2) & SVGA_VRAM_MASK] = (byte) (value >>> 16);
            svgaVram[(addr + 3) & SVGA_VRAM_MASK] = (byte) (value >>> 24);
            if (FAST_SVGA_ARGB_CACHE && svgaArgbCacheValid) {
                svgaArgb[addr] = dacRGB[(value & 0xFF) & dacMask];
                svgaArgb[(addr + 1) & SVGA_VRAM_MASK] = dacRGB[((value >>> 8) & 0xFF) & dacMask];
                svgaArgb[(addr + 2) & SVGA_VRAM_MASK] = dacRGB[((value >>> 16) & 0xFF) & dacMask];
                svgaArgb[(addr + 3) & SVGA_VRAM_MASK] = dacRGB[((value >>> 24) & 0xFF) & dacMask];
            }
            return value;
        }
        writeMemory(address, value & 0xFF);
        writeMemory(address + 1, (value >>> 8) & 0xFF);
        writeMemory(address + 2, (value >>> 16) & 0xFF);
        writeMemory(address + 3, (value >>> 24) & 0xFF);
        return value;
    }

    private boolean isFastPackedVbeBankedMode() {
        if (!svgaBankingEnabled) return false;
        if ((biosVideoMode & 0xFFFF) < 0x100 || getBiosModeBpp() == 4) return false;
        if ((gfx[6] & 0x01) == 0) return false;
        return (getCpuMemoryMapMode()) < 2;
    }

    private boolean isSvgaBankedMode() {
        if (!svgaBankingEnabled) return false;
        if ((gfx[6] & 0x01) == 0) return false;
        int memMap = getCpuMemoryMapMode();
        if (memMap >= 2) return false;

        boolean chain4 = (seq[4] & 0x08) != 0;
        boolean shift256 = (gfx[5] & 0x40) != 0;

        if (chain4 && shift256 && isStandardVga256Geometry()) {
            return false;
        }
        // Video7 nutzt oft eigenes Banking → immer erlauben
        if (isVideo7Mode()) return true;

        // 4bpp SVGA Modi (800x600 16 Farben etc.) erkennen wir an der Geometrie
        // (Paradise/S3 schaltet in diesem Fall oft NICHT den Enhanced-Mode-Bit)
        int hpx = getHorizontalPixels();
        int cr13 = crtc[0x13] & 0xFF;

        // Nur echte SVGA 4bpp Modi (800x600 16c etc.) → cr13 groß + Breite ≥ 800
        if (!shift256 && s3Bpp == 0) {
            return (s3Regs[0x31] & 0x08) != 0;
        }
        if (shift256 && hpx >= 640 && cr13 >= 0x50) {
            return true;
        }

        if (!isS3EnhancedMemoryMode()) return false;
        return true;
    }

    private boolean isStandardVga256Geometry() {
        int hde = crtc[0x01] & 0xFF;
        int vde = getVerticalDisplayEnd();
        return hde <= 0x4F && vde <= 410;
    }

    private boolean isS3EnhancedMemoryMode() {
        if (!s3ExtensionsEnabled) return false;
        int miscControl2Mode = (s3Regs[0x67] >>> 4) & 0x0F;
        return (s3Regs[0x31] & 0x08) != 0 || miscControl2Mode != 0;
    }

    // ─── Video7 detection (Sequencer 0x06/0x07) ────────────────────────
    private boolean isVideo7Mode() {
        if (adapterType == AdapterType.S3) {
            return false;
        }
        // Video7 setzt oft SEQ[6] auf 0x12 und SEQ[7] auf 0x1C oder ähnlich
        // Zusätzlich: viele Video7 BIOSe nutzen auch SEQ[0x0E] != 0 für erweiterte Modi
        return (seq[6] == 0x12)
                || (seq[7] == 0x1C)
                || (seq[6] == 0xEA)
                || (seq[0x0E] != 0)
                || (seq[0x0F] != 0);
    }

    // ─── SVGA banked ───────────────────────────────────────────────────
    private int readSvgaBanked(int offset) {
        int bank = isVideo7Mode() ? getVideo7ReadBank() : svgaReadBank;
        int addr = (bank + (offset & 0xFFFF)) & SVGA_VRAM_MASK;
        return svgaVram[addr] & 0xFF;
    }

    private void writeSvgaBanked(int offset, int value) {
        int bank = isVideo7Mode() ? getVideo7WriteBank() : svgaWriteBank;
        int addr = (bank + (offset & 0xFFFF)) & SVGA_VRAM_MASK;
        value &= 0xFF;
        svgaVram[addr] = (byte) value;
        if (FAST_SVGA_ARGB_CACHE && svgaArgbCacheValid) {
            svgaArgb[addr] = dacRGB[value & dacMask];
        }
    }

    // ─── Video7 Banking (wird von manchen Video7 BIOSen genutzt) ───────
    // Video7 verwendet oft SEQ[0x0E] und SEQ[0x0F] für Banking
    private int getVideo7ReadBank() {
        if (!isVideo7Mode()) return svgaReadBank;
        int bank = (seq[0x0E] & 0x0F) | ((seq[0x0F] & 0x03) << 4);
        return (bank << 16) & SVGA_VRAM_MASK;
    }

    private int getVideo7WriteBank() {
        if (!isVideo7Mode()) return svgaWriteBank;
        int bank = (seq[0x0E] & 0xF0) | ((seq[0x0F] & 0x0C) << 2);
        return (bank << 16) & SVGA_VRAM_MASK;
    }

    // ─── Chain-4 ───────────────────────────────────────────────────────
    private int readChain4(int offset) {
        int planeIndex = offset & 0x03;
        int planeOffset = (offset >>> 2) & (PLANE_SIZE - 1);
        for (int p = 0; p < 4; p++) latch[p] = planes[p][planeOffset] & 0xFF;
        return planes[planeIndex][planeOffset] & 0xFF;
    }

    boolean tryWriteChain4Word(int address, int value, int bytes) {
        if (isLegacyIsaVideo()
                || (seq[4] & 8) == 0
                || getCpuMemoryMapMode() != 1
                || handlesLinearMemory(address)
                || handlesLinearMemory(address + bytes - 1)
                || isEngineMemory(address)
                || isEngineMemory(address + bytes - 1)
                || isFastPackedVbeBankedMode()
                || isSvgaBankedMode()) {
            return false;
        }

        highColorCacheValid = false;
        highColorFramePending = false;
        a000Writes += bytes;
        int offset = address - 0xa0000;
        int mapMask = seq[2] & 15;
        for (int i = 0; i < bytes; i++, offset++, value >>>= 8) {
            int plane = offset & 3;
            if ((mapMask & (1 << plane)) != 0) {
                planes[plane][offset >>> 2] = (byte) value;
            }
        }
        return true;
    }

    private void writeChain4(int offset, int value) {
        int planeIndex = offset & 0x03;
        int planeOffset = (offset >>> 2) & (PLANE_SIZE - 1);
        int mapMask = seq[2] & 0x0F;
        if ((mapMask & (1 << planeIndex)) != 0) {
            planes[planeIndex][planeOffset] = (byte) value;
        }
    }

    // ─── Odd/Even ──────────────────────────────────────────────────────
    private int readOddEven(int offset) {
        if ((getCpuMemoryMapMode()) <= 1) {
            offset += svgaReadBank;
        }
        int planeIndex = offset & 0x01;
        int planeOffset = (offset >>> 1) & (PLANE_SIZE - 1);
        for (int p = 0; p < 4; p++) latch[p] = planes[p][planeOffset] & 0xFF;
        return planes[planeIndex][planeOffset] & 0xFF;
    }

    private void writeOddEven(int offset, int value) {
        if ((getCpuMemoryMapMode()) <= 1) {
            offset += svgaWriteBank;
        }
        int planeIndex = offset & 0x01;
        int planeOffset = (offset >>> 1) & (PLANE_SIZE - 1);
        int mapMask = seq[2] & 0x0F;
        if ((mapMask & (1 << planeIndex)) != 0) {
            planes[planeIndex][planeOffset] = (byte) value;
        }
    }

    // ─── Planar read ───────────────────────────────────────────────────
    private int readPlanar(int offset) {
        if ((getCpuMemoryMapMode()) <= 1) {
            offset += svgaReadBank;
        }
        offset &= (PLANE_SIZE - 1);
        for (int p = 0; p < 4; p++) latch[p] = planes[p][offset] & 0xFF;
        int readMode = (gfx[5] >>> 3) & 0x01;
        if (readMode == 0) {
            int result = planes[gfx[4] & 0x03][offset] & 0xFF;
            traceMode12Memory(false, offset, result);
            return result;
        } else {
            int colorCompare = gfx[2] & 0x0F;
            int colorDontCare = gfx[7] & 0x0F;
            int result = 0xFF;
            for (int p = 0; p < 4; p++) {
                if ((colorDontCare & (1 << p)) != 0) {
                    int planeData = planes[p][offset] & 0xFF;
                    int compareBit = ((colorCompare >>> p) & 0x01) * 0xFF;
                    result &= ~(planeData ^ compareBit);
                }
            }
            result &= 0xFF;
            traceMode12Memory(false, offset, result);
            return result;
        }
    }

    // ─── Planar write ──────────────────────────────────────────────────
    private void writePlanar(int offset, int value) {
        if ((getCpuMemoryMapMode()) <= 1) {
            offset += svgaWriteBank;
        }
        offset &= (PLANE_SIZE - 1);
        writePlanarPipelined(offset, value, seq[2] & 0x0F);
        traceMode12Memory(true, offset, value);
    }

    private void writePlanarPipelined(int offset, int value, int mapMask) {
        int writeMode = gfx[5] & 0x03;
        int bitMask = gfx[8] & 0xFF;
        // Mode-X pixel uploads normally bypass rotation, logic and latches.
        if (writeMode == 0 && bitMask == 255 && (gfx[3] & 31) == 0 && (gfx[1] & 15) == 0) {
            for (int p = 0; p < 4; p++)
                if ((mapMask & (1 << p)) != 0) planes[p][offset] = (byte) value;
            return;
        }
        int[] newVal = planarWriteValues;

        switch (writeMode) {
            case 0:
                {
                    int rotateCount = gfx[3] & 0x07;
                    int rotated = ((value >>> rotateCount) | (value << (8 - rotateCount))) & 0xFF;
                    int esr = gfx[1] & 0x0F;
                    int sr = gfx[0] & 0x0F;
                    for (int p = 0; p < 4; p++) {
                        int pv =
                                ((esr & (1 << p)) != 0)
                                        ? (((sr >>> p) & 1) != 0 ? 0xFF : 0x00)
                                        : rotated;
                        pv = applyLogicOp(pv, latch[p]);
                        newVal[p] = (pv & bitMask) | (latch[p] & ~bitMask);
                    }
                    break;
                }
            case 1:
                for (int p = 0; p < 4; p++) newVal[p] = latch[p];
                break;
            case 2:
                for (int p = 0; p < 4; p++) {
                    int fill = ((value >>> p) & 1) != 0 ? 0xFF : 0x00;
                    fill = applyLogicOp(fill, latch[p]);
                    newVal[p] = (fill & bitMask) | (latch[p] & ~bitMask);
                }
                break;
            case 3:
                {
                    int rotateCount = gfx[3] & 0x07;
                    int rotated = ((value >>> rotateCount) | (value << (8 - rotateCount))) & 0xFF;
                    int ebm = rotated & bitMask;
                    int sr = gfx[0] & 0x0F;
                    for (int p = 0; p < 4; p++) {
                        int fill = ((sr >>> p) & 1) != 0 ? 0xFF : 0x00;
                        fill = applyLogicOp(fill, latch[p]);
                        newVal[p] = (fill & ebm) | (latch[p] & ~ebm);
                    }
                    break;
                }
        }
        for (int p = 0; p < 4; p++) {
            if ((mapMask & (1 << p)) != 0) {
                planes[p][offset] = (byte) (newVal[p] & 0xFF);
            }
        }
    }

    private int applyLogicOp(int value, int latchValue) {
        switch ((gfx[3] >>> 3) & 0x03) {
            case 0:
                return value;
            case 1:
                return value & latchValue;
            case 2:
                return value | latchValue;
            case 3:
                return value ^ latchValue;
            default:
                return value;
        }
    }

    private boolean isSdacExtendedSelected() {
        return (crtc[0x55] & 0x01) != 0 || (crtc[0x43] & 0x02) != 0;
    }

    private int readRamdacPort(int port) {
        int reg = port & 0x03;
        if (adapterType != AdapterType.S3) {
            sdacMagicCount = 0;
            return readStandardDacPort(reg);
        }
        if (isSdacExtendedSelected()) {
            sdacMagicCount = 0;
            switch (reg) {
                case 0:
                    return sdacWriteIndex & 0xFF;
                case 1:
                    return readSdacRegister();
                case 2:
                    return sdacCommand & 0xFF;
                case 3:
                    return sdacReadIndex & 0xFF;
                default:
                    return 0xFF;
            }
        }
        if (reg == 2) {
            int result;
            switch (sdacMagicCount) {
                case 1:
                case 2:
                    result = 0x00;
                    break;
                case 3:
                    result = 0x70;
                    break;
                case 4:
                    result = sdacCommand & 0xFF;
                    sdacMagicCount = 0;
                    return result;
                default:
                    result = dacMask & 0xFF;
                    break;
            }
            sdacMagicCount++;
            return result;
        }
        sdacMagicCount = 0;
        return readStandardDacPort(reg);
    }

    private int readStandardDacPort(int reg) {
        switch (reg) {
            case 2:
                return dacMask & 0xFF;
            case 3:
                return dacState & 0x03;
            case 0:
                return dacWriteIndex & 0xFF;
            case 1:
                return readDac();
            default:
                return 0xFF;
        }
    }

    private void writeRamdacPort(int port, int value) {
        int reg = port & 0x03;
        if (adapterType == AdapterType.S3 && isSdacExtendedSelected()) {
            sdacMagicCount = 0;
            switch (reg) {
                case 0:
                    sdacWriteIndex = value & 0xFF;
                    sdacRegisterHighByte = false;
                    return;
                case 1:
                    writeSdacRegister(value);
                    return;
                case 2:
                    setSdacCommand(value);
                    return;
                case 3:
                    sdacReadIndex = value & 0xFF;
                    sdacRegisterHighByte = false;
                    return;
                default:
                    return;
            }
        }
        if (adapterType == AdapterType.S3 && reg == 2 && sdacMagicCount == 4) {
            setSdacCommand(value);
            sdacMagicCount = 0;
            return;
        }
        sdacMagicCount = 0;
        switch (reg) {
            case 2:
                dacMask = value & 0xFF;
                svgaArgbCacheValid = false;
                break;
            case 3:
                dacReadIndex = value & 0xFF;
                dacSubIndex = 0;
                dacState = 0x03;
                break;
            case 0:
                dacWriteIndex = value & 0xFF;
                dacSubIndex = 0;
                dacState = 0x00;
                break;
            case 1:
                writeDac(value);
                break;
            default:
                break;
        }
    }

    private int readSdacRegister() {
        int value = sdacRegisters[sdacReadIndex & 0xFF];
        int result = sdacRegisterHighByte ? value >>> 8 : value;
        sdacRegisterHighByte = !sdacRegisterHighByte;
        if (!sdacRegisterHighByte) sdacReadIndex = (sdacReadIndex + 1) & 0xFF;
        return result & 0xFF;
    }

    private void writeSdacRegister(int value) {
        int index = sdacWriteIndex & 0xFF;
        if ((index >= 2 && index <= 7) || index == 0x0A || index == 0x0E) {
            if (sdacRegisterHighByte) {
                sdacRegisters[index] = (sdacRegisters[index] & 0x00FF) | ((value & 0xFF) << 8);
            } else {
                sdacRegisters[index] = (sdacRegisters[index] & 0xFF00) | (value & 0xFF);
            }
        }
        sdacRegisterHighByte = !sdacRegisterHighByte;
        if (!sdacRegisterHighByte) sdacWriteIndex = (sdacWriteIndex + 1) & 0xFF;
    }

    private void setSdacCommand(int value) {
        sdacCommand = value & 0xFF;
        switch ((sdacCommand >>> 4) & 0x0F) {
            case 0x02:
            case 0x03:
            case 0x05:
            case 0x06:
            case 0x08:
            case 0x0A:
            case 0x0C:
                s3Bpp = 1;
                break;
            case 0x04:
            case 0x09:
            case 0x0E:
                s3Bpp = 2;
                break;
            case 0x07:
                s3Bpp = 3;
                break;
            default:
                s3Bpp = 0;
                break;
        }
        lastMode = null;
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Port I/O
    // ═══════════════════════════════════════════════════════════════════
    @Override
    public int readPort(int port) {
        if (egaEnabled) return ega.readPort(port);
        if (cgaEnabled) return cga.readPort(port);
        if (adapterType == AdapterType.S3 && port >= 0x8000 && (port & 0x3fc) == 0x2e8)
            return engine.read(port);
        int p = port & 0xFFFF;
        if (adapterType == AdapterType.S3) {
            switch (p) {
                case 0x4148:
                case 0x42E8:
                    return s3SubsysStatus | (isS3Enhanced8bppMode() ? 0x80 : 0x00);
                case 0x4149:
                case 0x42E9:
                    return (s3SubsysControl >>> 8) & 0xFF;
                case 0x45E8:
                case 0x46E8:
                    return s3SetupMode & 0xFF;
                case 0x45E9:
                case 0x46E9:
                    return (s3SetupMode >>> 8) & 0xFF;
                case 0x4948:
                case 0x4AE8:
                    return s3AdvancedFunctionControl & 0xFF;
                case 0x4949:
                case 0x4AE9:
                    return 0x00;
                default:
                    break;
            }
        }
        switch (port & 0xFFFF) {
            case 0x3C0:
                return (attrIndex & 0x1F) | (attrPASEnabled ? 0x20 : 0x00);
            case 0x3C1:
                {
                    int idx = attrIndex & 0x1F;
                    return attr[idx] & 0xFF;
                }
            case 0x3C2:
                // VGA Input Status Register 0, bit 4 is the switch-sense
                // result.  VGA detection code (including the Windows 3.x
                // VDD) programs DAC entry 0 and samples this bit; returning a
                // constant zero makes a real VGA fail that presence test.
                // This follows the IBM-VGA behaviour modelled by PCem/86Box.
                int rgb0 = (dacR6[0] & 0x3F) + (dacG6[0] & 0x3F) + (dacB6[0] & 0x3F);
                return rgb0 >= 0x4E ? 0x00 : 0x10;
            case 0x3C4:
                return seqIndex & 0xFF;
            case 0x3C5:
                if (seqIndex >= 0 && seqIndex < seq.length) return seq[seqIndex] & 0xFF;
                return 0xFF;
            case 0x3C6:
            case 0x3C7:
            case 0x3C8:
            case 0x3C9:
                return readRamdacPort(p);
            case 0x3CC:
                return miscOutput & 0xFF;
            case 0x3CE:
                return gfxIndex & 0xFF;
            case 0x3CF:
                if (gfxIndex >= 0 && gfxIndex < gfx.length) return gfx[gfxIndex] & 0xFF;
                return 0xFF;
            case 0x3B4:
            case 0x3D4:
                return crtcIndex & 0xFF;
            case 0x3B5:
            case 0x3D5:
                {
                    int result = readCrtcData();
                    traceS3Probe("read", crtcIndex, result);
                    return result;
                }
            case 0x3BA:
            case 0x3DA:
                attrFlipFlop = false;
                return readStatus1();
            case 0x3CA:
                return featureControl & 0xFF;
            default:
                return 0xFF;
        }
    }

    @Override
    public void writePort(int port, int value) {
        if (egaEnabled) {
            ega.writePort(port, value);
            return;
        }
        if (cgaEnabled) {
            cga.writePort(port, value);
            return;
        }
        highColorCacheValid = false;
        highColorFramePending = false;
        if (adapterType == AdapterType.S3 && port >= 0x8000 && (port & 0x3fc) == 0x2e8) {
            engine.setFormat(s3DisplayWidth, s3Bpp == 0 ? 1 : s3Bpp == 1 ? 2 : s3Bpp == 2 ? 3 : 4);
            engine.write(port, value);
            return;
        }
        value &= 0xFF;
        int p = port & 0xFFFF;
        if (adapterType == AdapterType.S3) {
            switch (p) {
                case 0x4148:
                case 0x42E8:
                    s3SubsysStatus &= ~value;
                    s3SubsysControl = (s3SubsysControl & 0xFF00) | value;
                    return;
                case 0x4149:
                case 0x42E9:
                    s3SubsysControl = (s3SubsysControl & 0x00FF) | (value << 8);
                    return;
                case 0x45E8:
                case 0x46E8:
                    s3SetupMode = (s3SetupMode & 0xFF00) | value;
                    return;
                case 0x45E9:
                case 0x46E9:
                    s3SetupMode = (s3SetupMode & 0x00FF) | (value << 8);
                    return;
                case 0x4948:
                case 0x4AE8:
                    s3AdvancedFunctionControl = value;
                    updateS3WidthAndDepth();
                    return;
                case 0x4949:
                case 0x4AE9:
                    return;
                default:
                    break;
            }
        }
        switch (p) {
            case 0x3C0:
                if (!attrFlipFlop) {
                    attrIndex = value & 0x1F;
                    attrPASEnabled = (value & 0x20) != 0;
                } else {
                    int idx = attrIndex & 0x1F;
                    attr[idx] = value;
                }
                attrFlipFlop = !attrFlipFlop;
                break;
            case 0x3C2:
                miscOutput = value;
                break;
            case 0x3C4:
                seqIndex = value & ((isS3Trio64() || isS3Trio64V2()) ? 0x1F : 0x0F);
                break;
            case 0x3C5:
                if (seqIndex >= 0 && seqIndex < seq.length) {
                    seq[seqIndex] = value;
                    if (seqIndex == 0x04 && s3BankingEverUsed) {
                        updateS3Banks();
                    }
                }
                break;
            case 0x3C6:
            case 0x3C7:
            case 0x3C8:
            case 0x3C9:
                writeRamdacPort(p, value);
                break;
            case 0x3CE:
                gfxIndex = value & 0x0F;
                break;
            case 0x3CF:
                if (gfxIndex >= 0 && gfxIndex < gfx.length) {
                    gfx[gfxIndex] = value;
                }
                break;
            case 0x3B4:
            case 0x3D4:
                crtcIndex = isS3Trio64V2() ? value & 0xFF : value & 0x7F;
                break;
            case 0x3B5:
            case 0x3D5:
                traceS3Probe("write", crtcIndex, value);
                writeCrtcData(value);
                break;
            case 0x3BA:
            case 0x3DA:
                featureControl = value;
                break;
            default:
                break;
        }
    }

    // ─── CRTC ──────────────────────────────────────────────────────────
    private int readCrtcData() {
        int idx = crtcIndex & 0xFF;
        if (!s3ExtensionsEnabled) {
            return crtc[idx] & 0xFF;
        }
        switch (idx) {
            case 0x2D:
                return s3Profile.extendedId;
            case 0x2E:
                return s3Profile.newChipId;
            case 0x2F:
                return s3Profile.revision;
            case 0x30:
                // CR30 is the legacy chip/revision ID, not the low byte
                // of the PCI/extended ID. All Trio64 variants report E1h.
                return ((crtc[0x38] & 0xCC) != 0x48)
                        ? 0xFF
                        : (isS3Trio64() || isS3Trio64V2()) ? 0xE1 : s3Profile.newChipId;
            case 0x31:
                return (s3Regs[0x31] & 0xCF) | ((s3MaExt & 0x03) << 4);
            case 0x35:
                return (s3Regs[0x35] & 0xF0) | (s3Bank & 0x0F);
            case 0x51:
                return (s3Regs[0x51] & 0xF0) | ((s3Bank >>> 2) & 0x0C) | ((s3MaExt >>> 2) & 0x03);
            case 0x45:
                s3CursorColorIndex = 0;
                return crtc[idx] & 0xFF;
            case 0x69:
                return s3MaExt & 0xFF;
            case 0x6A:
                return s3Bank & 0xFF;
            case 0x6B:
                if (!isS3Trio64V2()) {
                    return (crtc[0x53] & 0x08) != 0
                            ? (isS3Trio64() ? (crtc[0x59] & 0xFC) : (crtc[0x59] & 0xFE))
                            : (crtc[0x59] & 0xFF);
                }
                break;
            case 0x6C:
                if (!isS3Trio64V2()) {
                    return (crtc[0x53] & 0x08) != 0 ? 0x00 : (crtc[0x5A] & 0x80);
                }
                break;
            default:
                return crtc[idx] & 0xFF;
        }
        return crtc[idx] & 0xFF;
    }

    private void writeCrtcData(int value) {
        value &= 0xFF;
        int idx = crtcIndex & 0xFF;

        if (idx <= 0x07 && (crtc[0x11] & 0x80) != 0) {
            if (idx == 0x07) {
                crtc[0x07] = (crtc[0x07] & ~0x10) | (value & 0x10);
            }
            return;
        }

        if (s3ExtensionsEnabled) {
            if (idx >= 0x20
                    && idx < 0x40
                    && idx != 0x36
                    && idx != 0x38
                    && idx != 0x39
                    && ((crtc[0x38] & 0xCC) != 0x48)) {
                return;
            }
            if (idx >= 0x40 && ((crtc[0x39] & 0xE0) != 0xA0)) {
                return;
            }
            if (idx == 0x36 && crtc[0x39] != 0xA5) {
                return;
            }
        }

        crtc[idx] = value;
        if (idx >= 0x58 && idx <= 0x5a) {
            updateLinearAperture();
        }

        if (!s3ExtensionsEnabled) {
            return;
        }

        s3Regs[idx] = value;

        switch (idx) {
            case 0x4A:
            case 0x4B:
                if (s3CursorColorIndex < 3) {
                    int shift = s3CursorColorIndex * 8;
                    if (idx == 0x4A)
                        s3CursorForeground =
                                (s3CursorForeground & ~(255 << shift)) | (value << shift);
                    else
                        s3CursorBackground =
                                (s3CursorBackground & ~(255 << shift)) | (value << shift);
                }
                s3CursorColorIndex = (s3CursorColorIndex + 1) & 3;
                break;
            case 0x31:
                s3MaExt = (s3MaExt & 0x1C) | ((value >>> 4) & 0x03);
                break;
            case 0x35:
                s3Regs[idx] = value;
                s3Bank = (s3Bank & 0x70) | (value & 0x0F);
                s3BankingEverUsed = true;
                updateS3Banks();
                break;
            case 0x3A:
                if ((value & 0x10) != 0) gfx[5] |= 0x40;
                break;
            case 0x50:
                updateS3WidthAndDepth();
                break;
            case 0x51:
                s3Bank = (s3Bank & 0x4F) | ((value & 0x0C) << 2);
                s3MaExt = (s3MaExt & ~0x0C) | ((value & 0x03) << 2);
                s3BankingEverUsed = true;
                updateS3Banks();
                break;
            case 0x69:
                // CR69/CR6A banking was introduced with Vision964.  The
                // Vision864 BIOS deliberately probes these registers; writes
                // must be ignored there or its VRAM sizing test is redirected
                // into non-existent banks.
                if (supportsCr6xBanking()) {
                    s3MaExt = value;
                }
                break;
            case 0x6A:
                if (supportsCr6xBanking()) {
                    s3Bank = value;
                    s3BankingEverUsed = true;
                    updateS3Banks();
                }
                break;
            default:
                break;
        }
    }

    private void traceS3Probe(String operation, int index, int value) {
        index &= 0xFF;
        if (!TRACE_S3_PROBE || traceS3ProbeCount >= TRACE_S3_PROBE_LIMIT) {
            return;
        }
        if (index < 0x20 && index != 0x11 && index != 0x17) {
            return;
        }
        traceS3ProbeCount++;
        System.out.printf(
                "[PC486/VGA] CRTC %s %02X=%02X lock38=%02X lock39=%02X%n",
                operation, index, value & 0xFF, crtc[0x38] & 0xFF, crtc[0x39] & 0xFF);
    }

    private void updateS3WidthAndDepth() {
        int val = s3Regs[0x50] & 0xFF;
        switch (val & 0xC1) {
            case 0x01:
                s3DisplayWidth = 1152;
                break;
            case 0x40:
                s3DisplayWidth = 640;
                break;
            case 0x80:
                s3DisplayWidth =
                        ((s3AdvancedFunctionControl & 0x04) != 0 && !isS3Enhanced8bppMode())
                                ? 1600
                                : 800;
                break;
            case 0x81:
                s3DisplayWidth = 1600;
                break;
            case 0xC0:
                s3DisplayWidth = 1280;
                break;
            default:
                s3DisplayWidth = (s3Regs[0x31] & 0x02) != 0 ? 2048 : 1024;
                break;
        }
        s3Bpp = (val >>> 4) & 0x03;
    }

    private boolean isS3Enhanced8bppMode() {
        return (crtc[0x3A] & 0x10) != 0 && !((attr[0x10] & 0x40) != 0 && (crtc[0x3A] & 0x10) == 0);
    }

    private void updateS3Banks() {
        boolean vbePackedPixel = (biosVideoMode & 0xFFFF) >= 0x100 && getBiosModeBpp() != 4;
        int bankShift = ((seq[4] & 0x08) != 0 || vbePackedPixel) ? 16 : 14;
        int bankAddress = (s3Bank & 0xFF) << bankShift;
        svgaReadBank = bankAddress & SVGA_VRAM_MASK;
        svgaWriteBank = bankAddress & SVGA_VRAM_MASK;
    }

    private int readStatus1() {
        // Polling must only observe the raster. Advancing it here shortens
        // frame-counted delays (e.g. DOS sound-card detection) as CPU speed rises.
        if ((gfx[5] & 0x40) != 0 && (biosVideoMode & 0xffff) < 0x100 && (miscOutput & 8) == 0) {
            int overflow = crtc[7] & 0xff;
            int totalLines =
                    (crtc[6] & 0xff) + ((overflow & 1) << 8) + ((overflow & 0x20) << 4) + 2;
            int visibleLines =
                    (crtc[0x12] & 0xff) + ((overflow & 2) << 7) + ((overflow & 0x40) << 3) + 1;
            int retraceStart =
                    (crtc[0x10] & 0xff) + ((overflow & 4) << 6) + ((overflow & 0x80) << 2);
            int totalChars = (crtc[0] & 0xff) + 5;
            int visibleChars = (crtc[1] & 0xff) + 1;
            if (visibleLines < totalLines
                    && retraceStart < totalLines
                    && visibleChars < totalChars) {
                int retraceLength = ((crtc[0x11] & 15) - retraceStart) & 15;
                if (retraceLength == 0) {
                    retraceLength = 16;
                }
                int dotsPerChar = ((seq[1] & 1) != 0 ? 8 : 9) << ((seq[1] & 8) != 0 ? 1 : 0);
                int lineDots = totalChars * dotsPerChar;
                int dotClock = (miscOutput & 4) == 0 ? 25_175_000 : 28_322_000;
                long dots =
                        dotClock == 28_322_000
                                ? cycleCount
                                : (cycleCount / 28_322_000) * dotClock
                                        + (cycleCount % 28_322_000) * dotClock / 28_322_000;
                int frameDot = (int) (dots % (lineDots * totalLines));
                int line = frameDot / lineDots;
                int column = frameDot % lineDots;
                int status = line >= visibleLines || column >= visibleChars * dotsPerChar ? 1 : 0;
                if ((line - retraceStart + totalLines) % totalLines < retraceLength) {
                    status |= 8;
                }
                return status;
            }
        }
        long framePos = cycleCount % CYCLES_PER_FRAME;
        long scanline = framePos / CYCLES_PER_SCANLINE;
        long hPos = framePos % CYCLES_PER_SCANLINE;
        int status = 0;
        if (hPos >= HBLANK_START || scanline >= VBLANK_START_LINE) status |= 0x01;
        if (scanline >= VBLANK_START_LINE) status |= 0x08;
        return status;
    }

    void setTimingCPU(jemu.core.cpu.I486 cpu) {
        timingCPU = cpu;
    }

    void advanceCycles(long cycles) {
        if (egaEnabled) {
            ega.advance(
                    cycles, timingCPU == null ? timingCpuClock : timingCPU.getCyclesPerSecond());
            return;
        }
        if (cgaEnabled) {
            cga.advance(
                    cycles, timingCPU == null ? timingCpuClock : timingCPU.getCyclesPerSecond());
            return;
        }
        long cpuClock = timingCPU == null ? timingCpuClock : timingCPU.getCyclesPerSecond();
        if (cpuClock > 0 && cpuClock != timingCpuClock) {
            timingCpuClock = cpuClock;
            rasterClockStep = (28_322_000L << 32) / cpuClock;
        }
        long ticks = rasterClockFraction + rasterClockStep * cycles;
        cycleCount += ticks >>> 32;
        rasterClockFraction = ticks & 0xffffffffL;
    }

    // ═══════════════════════════════════════════════════════════════════
    //  DAC
    // ═══════════════════════════════════════════════════════════════════
    private int readDac() {
        int idx = dacReadIndex & 0xFF;
        int val;
        switch (dacSubIndex) {
            case 0:
                val = dacR6[idx] & 0x3F;
                break;
            case 1:
                val = dacG6[idx] & 0x3F;
                break;
            default:
                val = dacB6[idx] & 0x3F;
                dacReadIndex = (dacReadIndex + 1) & 0xFF;
                break;
        }
        dacSubIndex = (dacSubIndex + 1) % 3;
        return val;
    }

    private void writeDac(int value) {
        value &= 0x3F;
        switch (dacSubIndex) {
            case 0:
                dacLatchedR = value;
                break;
            case 1:
                dacLatchedG = value;
                break;
            default:
                {
                    int idx = dacWriteIndex & 0xFF;
                    dacR6[idx] = (byte) dacLatchedR;
                    dacG6[idx] = (byte) dacLatchedG;
                    dacB6[idx] = (byte) value;
                    dacRGB[idx] =
                            0xFF000000
                                    | (expand6to8(dacLatchedR) << 16)
                                    | (expand6to8(dacLatchedG) << 8)
                                    | expand6to8(value);
                    svgaArgbCacheValid = false;
                    dacWriteIndex = (dacWriteIndex + 1) & 0xFF;
                    break;
                }
        }
        dacSubIndex = (dacSubIndex + 1) % 3;
    }

    private void resetDac() {
        for (int i = 0; i < 16; i++) {
            int c = EGA_PALETTE[i];
            dacRGB[i] = c;
            dacR6[i] = (byte) (((c >>> 16) & 0xFF) >>> 2);
            dacG6[i] = (byte) (((c >>> 8) & 0xFF) >>> 2);
            dacB6[i] = (byte) ((c & 0xFF) >>> 2);
        }
        for (int i = 16; i < 64; i++) {
            int gray = (i - 16) * 63 / 47;
            setDacEntry(i, gray, gray, gray);
        }
        for (int i = 64; i < 256; i++) {
            int x = i - 64;
            setDacEntry(
                    i, ((x / 36) % 6) * 12 & 0x3F, ((x / 6) % 6) * 12 & 0x3F, (x % 6) * 12 & 0x3F);
        }
    }

    private void resetDacToEga() {
        for (int i = 0; i < 16; i++) {
            int c = EGA_PALETTE[i];
            dacRGB[i] = c;
            dacR6[i] = (byte) (((c >>> 16) & 0xFF) >>> 2);
            dacG6[i] = (byte) (((c >>> 8) & 0xFF) >>> 2);
            dacB6[i] = (byte) ((c & 0xFF) >>> 2);
        }
        svgaArgbCacheValid = false;
    }

    private void setDacEntry(int index, int r6, int g6, int b6) {
        dacR6[index] = (byte) (r6 & 0x3F);
        dacG6[index] = (byte) (g6 & 0x3F);
        dacB6[index] = (byte) (b6 & 0x3F);
        dacRGB[index] =
                0xFF000000 | (expand6to8(r6) << 16) | (expand6to8(g6) << 8) | expand6to8(b6);
        svgaArgbCacheValid = false;
    }

    private static int expand6to8(int v) {
        v &= 0x3F;
        return (v << 2) | (v >>> 4);
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Mode detection
    // ═══════════════════════════════════════════════════════════════════
    private VideoMode detectMode() {
        boolean graphicsMode = (gfx[6] & 0x01) != 0;
        boolean chain4 = (seq[4] & 0x08) != 0;
        boolean shift256 = (gfx[5] & 0x40) != 0;
        int trackedMode = biosVideoMode & 0xFFFF;

        if (!graphicsMode) return VideoMode.TEXT_80x25;

        if (trackedMode >= 0x100) {
            switch (getBiosModeBpp()) {
                case 4:
                    return VideoMode.GFX_SVGA_4BPP;
                case 8:
                    return VideoMode.GFX_SVGA_256;
                case 15:
                case 16:
                    return VideoMode.GFX_SVGA_16BPP;
                case 24:
                    return VideoMode.GFX_SVGA_24BPP;
                case 32:
                    return VideoMode.GFX_SVGA_32BPP;
                default:
                    break;
            }
        }

        switch (trackedMode) {
            case 0x0D:
                return VideoMode.GFX_320x200x16;
            case 0x0E:
                return VideoMode.GFX_640x200x16;
            case 0x0F:
            case 0x10:
                return VideoMode.GFX_640x350x16;
            case 0x11:
                return VideoMode.GFX_640x480x2;
            case 0x12:
                return VideoMode.GFX_640x480x16;
            case 0x13:
                return shift256 && !chain4 ? VideoMode.GFX_MODEX_256 : VideoMode.GFX_320x200x256;
            default:
                break;
        }

        // Video7 Modi haben Vorrang (eigener Banking-Mechanismus)
        if (isVideo7Mode()) {
            int hpx = getHorizontalPixels();
            int vde = getVerticalDisplayEnd();
            // Video7 256-Farben SVGA Modi (800x600 etc.)
            if (shift256 || (gfx[5] & 0x40) != 0 || (hpx >= 800 && vde >= 600)) {
                return VideoMode.GFX_SVGA_256;
            }
            // Video7 16-Farben SVGA Modi
            return VideoMode.GFX_SVGA_4BPP;
        }

        int vde = getVerticalDisplayEnd();
        int hpx = getHorizontalPixels();
        if (!shift256
                && hpx >= 800
                && vde >= 480
                && (crtc[0x13] & 0xFF) >= 0x32
                && (s3Regs[0x31] & 0x08) == 0) {
            return VideoMode.GFX_SVGA_4BPP;
        }

        // S3 HighColor / TrueColor detection + 4bpp SVGA
        if (isSvgaBankedMode()) {
            boolean s3WidthSet = (s3Regs[0x50] & 0xC1) != 0;
            boolean bigRes = (hpx > 360) || (vde > 250);
            if ((s3WidthSet || bigRes) && !isStandardVga256Geometry()) {
                if (!shift256 && (s3Regs[0x31] & 0x08) != 0) {
                    return VideoMode.GFX_SVGA_256;
                }

                // 4bpp planar SVGA (800x600 16 colors etc.)
                if (!shift256 && (gfx[5] & 0x40) == 0) {
                    return VideoMode.GFX_SVGA_4BPP;
                }
                switch (s3Bpp) {
                    case 1:
                        return VideoMode.GFX_SVGA_16BPP;
                    case 2:
                        return VideoMode.GFX_SVGA_24BPP;
                    case 3:
                        return VideoMode.GFX_SVGA_32BPP;
                    default:
                        return VideoMode.GFX_SVGA_256;
                }
            }
        }

        if (shift256) {
            return chain4 ? VideoMode.GFX_320x200x256 : VideoMode.GFX_MODEX_256;
        }

        int stride = crtc[0x13] & 0xFF;

        if (hpx <= 320 || stride <= 40) return VideoMode.GFX_320x200x16;
        if (vde <= 220) return VideoMode.GFX_640x200x16;
        if (vde <= 380) return VideoMode.GFX_640x350x16;
        if ((attr[0x12] & 0x0F) == 0x01) return VideoMode.GFX_640x480x2;
        return VideoMode.GFX_640x480x16;
    }

    private int getVerticalDisplayEnd() {
        int biosHeight = getBiosModeHeight();
        if (biosHeight > 0 && (biosVideoMode & 0xFFFF) >= 0x100) {
            return biosHeight;
        }
        int val = crtc[0x12] & 0xFF;
        if ((crtc[0x07] & 0x02) != 0) val |= 0x100;
        if ((crtc[0x07] & 0x40) != 0) val |= 0x200;
        if (s3ExtensionsEnabled && (crtc[0x5e] & 0x02) != 0) val |= 0x400;
        // S3 interlaced timings count lines per field. VRAM scanout below
        // renders the complete desktop, so include both fields here.
        return (val + 1) * (s3ExtensionsEnabled && (crtc[0x42] & 0x20) != 0 ? 2 : 1);
    }

    private int getHorizontalPixels() {
        int biosWidth = getBiosModeWidth();
        if (biosWidth > 0 && (biosVideoMode & 0xFFFF) >= 0x100) {
            return biosWidth;
        }
        int hde = ((crtc[0x01] & 0xFF) + 1) - ((crtc[0x05] & 0x60) >>> 5);
        if (hde < 1) {
            hde = 1;
        }

        boolean graphicsMode = (gfx[6] & 0x01) != 0;
        int dots = graphicsMode || (seq[1] & 0x01) != 0 ? 8 : 9;
        int px = hde * dots;

        if ((gfx[5] & 0x20) == 0 && (seq[1] & 0x08) != 0) {
            px *= 2;
        }

        // Manche BIOS-Timings ergeben rechnerisch 632/648 Pixel für 640er Modi.
        // 720 Pixel sind aber ein echter Modus/Timing (z.B. Albion) und dürfen
        // nicht auf 640 gekappt werden.
        if (px > 600 && px < 672) px = 640;
        return px;
    }

    private int getBiosModeWidth() {
        return getVbeModeWidth(biosVideoMode);
    }

    static int getVbeModeWidth(int mode) {
        switch (mode & 0x3fff) {
            case 0x100:
                return 640;
            case 0x101:
                return 640;
            case 0x102:
                return 800;
            case 0x103:
                return 800;
            case 0x104:
                return 1024;
            case 0x105:
                return 1024;
            case 0x106:
                return 1280;
            case 0x107:
                return 1280;
            case 0x10D:
                return 320;
            case 0x10E:
                return 320;
            case 0x10F:
                return 320;
            case 0x110:
                return 640;
            case 0x111:
                return 640;
            case 0x112:
                return 640;
            case 0x113:
                return 800;
            case 0x114:
                return 800;
            case 0x115:
                return 800;
            case 0x116:
                return 1024;
            case 0x117:
                return 1024;
            case 0x118:
                return 1024;
            case 0x119:
                return 1280;
            case 0x11A:
                return 1280;
            case 0x11B:
                return 1280;
            case 0x11C:
                return 1600;
            case 0x11D:
                return 1600;
            case 0x11E:
                return 1600;
            case 0x140:
                return 320;
            case 0x142:
                return 640;
            case 0x144:
                return 640;
            case 0x146:
                return 800;
            case 0x148:
                return 1024;
            default:
                return 0;
        }
    }

    private int getBiosModeHeight() {
        return getVbeModeHeight(biosVideoMode);
    }

    static int getVbeModeHeight(int mode) {
        switch (mode & 0x3fff) {
            case 0x100:
                return 400;
            case 0x101:
                return 480;
            case 0x102:
                return 600;
            case 0x103:
                return 600;
            case 0x104:
                return 768;
            case 0x105:
                return 768;
            case 0x106:
                return 1024;
            case 0x107:
                return 1024;
            case 0x10D:
                return 200;
            case 0x10E:
                return 200;
            case 0x10F:
                return 200;
            case 0x110:
                return 480;
            case 0x111:
                return 480;
            case 0x112:
                return 480;
            case 0x113:
                return 600;
            case 0x114:
                return 600;
            case 0x115:
                return 600;
            case 0x116:
                return 768;
            case 0x117:
                return 768;
            case 0x118:
                return 768;
            case 0x119:
                return 1024;
            case 0x11A:
                return 1024;
            case 0x11B:
                return 1024;
            case 0x11C:
                return 1200;
            case 0x11D:
                return 1200;
            case 0x11E:
                return 1200;
            case 0x140:
                return 200;
            case 0x142:
                return 400;
            case 0x144:
                return 480;
            case 0x146:
                return 600;
            case 0x148:
                return 768;
            default:
                return 0;
        }
    }

    private int getBiosModeBpp() {
        return getVbeModeBpp(biosVideoMode);
    }

    static int getVbeModeBpp(int mode) {
        switch (mode & 0x3fff) {
            case 0x100:
                return 8;
            case 0x101:
                return 8;
            case 0x102:
                return 4;
            case 0x103:
                return 8;
            case 0x104:
                return 4;
            case 0x105:
                return 8;
            case 0x106:
                return 4;
            case 0x107:
                return 8;
            case 0x10D:
                return 15;
            case 0x10E:
                return 16;
            case 0x10F:
                return 24;
            case 0x110:
                return 15;
            case 0x111:
                return 16;
            case 0x112:
                return 24;
            case 0x113:
                return 15;
            case 0x114:
                return 16;
            case 0x115:
                return 24;
            case 0x116:
                return 15;
            case 0x117:
                return 16;
            case 0x118:
                return 24;
            case 0x119:
                return 15;
            case 0x11A:
                return 16;
            case 0x11B:
                return 24;
            case 0x11C:
                return 8;
            case 0x11D:
                return 15;
            case 0x11E:
                return 16;
            case 0x140:
                return 32;
            case 0x142:
                return 32;
            case 0x144:
                return 32;
            case 0x146:
                return 32;
            case 0x148:
                return 32;
            default:
                return 0;
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Colour lookup for 16-colour planar modes
    // ═══════════════════════════════════════════════════════════════════
    private int resolveColor16(int rawIndex) {
        rawIndex &= 0x0F;
        int palEntry = attr[rawIndex] & 0x3F;

        if ((attr[0x10] & 0x80) != 0) {
            palEntry = (palEntry & 0x0F) | ((attr[0x14] & 0x0C) << 2);
        }

        return dacRGB[palEntry & 0xFF];
    }

    private int[] buildColor16Cache() {
        int acMode = attr[0x10] & 0x80;
        int ac14 = attr[0x14] & 0x0C;
        for (int i = 0; i < 16; i++) {
            int palEntry = attr[i] & 0x3F;
            if (acMode != 0) {
                palEntry = (palEntry & 0x0F) | (ac14 << 2);
            }
            color16Cache[i] = dacRGB[palEntry & 0xFF];
        }
        return color16Cache;
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Rendering
    // ═══════════════════════════════════════════════════════════════════
    private boolean ensureOutputSize(VideoMode mode) {
        int w = WIDTH, h = HEIGHT;
        if (mode == VideoMode.GFX_SVGA_256
                || mode == VideoMode.GFX_SVGA_4BPP
                || mode == VideoMode.GFX_SVGA_16BPP
                || mode == VideoMode.GFX_SVGA_24BPP
                || mode == VideoMode.GFX_SVGA_32BPP) {
            int nativeWidth = getHorizontalPixels(), nativeHeight = getVerticalDisplayEnd();
            if (s3Bpp > 0) nativeWidth = Math.min(nativeWidth, s3DisplayWidth);
            if ((crtc[0x09] & 0x80) != 0) nativeHeight /= 2;
            nativeHeight /= (crtc[0x09] & 0x1f) + 1;
            // Ignore incomplete CRTC programming and keep allocations bounded.
            if (nativeWidth < 1 || nativeWidth > 1600 || nativeHeight < 1 || nativeHeight > 1200)
                return true;
            w = Math.max(WIDTH, nativeWidth);
            h = Math.max(HEIGHT, nativeHeight);
        }
        if (w == frameWidth && h == frameHeight) return true;
        final int nextWidth = w, nextHeight = h;
        final Display target = display;
        highColorCacheValid = false;
        highColorFramePending = false;
        resizePending = true;
        // Do not block the emulation thread: the EDT may be stopping it.
        javax.swing.SwingUtilities.invokeLater(
                new Runnable() {
                    public void run() {
                        try {
                            if (display != target) return;
                            target.reconfigureImageSize(
                                    new Dimension(nextWidth, nextHeight), Display.SCALE_1, false);
                            java.awt.Window window =
                                    javax.swing.SwingUtilities.getWindowAncestor(target);
                            if (window != null && !target.isFullscreen()) {
                                // pack() can cap a window to the host monitor. Preserve
                                // the requested native client size, including JEMU controls.
                                window.setSize(window.getPreferredSize());
                            }
                            pixels = target.getPixels();
                            frameWidth = nextWidth;
                            frameHeight = nextHeight;
                        } finally {
                            resizePending = false;
                        }
                    }
                });
        return false;
    }

    void renderFrame() {
        if (pixels == null || resizePending) return;
        if (egaEnabled) {
            if (ensureOutputSize(VideoMode.TEXT_80x25)) ega.render(pixels, frameWidth, frameHeight);
            return;
        }
        if (cgaEnabled) {
            if (ensureOutputSize(VideoMode.TEXT_80x25)) cga.render(pixels, frameWidth, frameHeight);
            return;
        }
        // Both VGA blanking controls suppress scanout, including the cursor.
        // Palette/VRAM updates still proceed while the display is disabled.
        if ((seq[1] & 0x20) != 0 || !attrPASEnabled) {
            Arrays.fill(pixels, 0xFF000000);
            return;
        }
        if (engine.consumeDirty()) {
            svgaArgbCacheValid = false;
            highColorCacheValid = false;
            highColorFramePending = false;
        }
        int overscanIdx = attr[0x11] & 0xFF;
        int overscan = dacRGB[overscanIdx & 0xFF];

        VideoMode current = detectMode();
        if (!ensureOutputSize(current)) return;
        clearOverscanForMode(current, overscan);
        if (debugMode && (lastMode == null || lastMode != current)) {
            lastMode = current;
            System.out.println(
                    "Render mode: "
                            + lastMode.name()
                            + "  hpx="
                            + getHorizontalPixels()
                            + " vde="
                            + getVerticalDisplayEnd()
                            + " cr13="
                            + (crtc[0x13] & 0xFF)
                            + " s3Bpp="
                            + s3Bpp
                            + " video7="
                            + isVideo7Mode()
                            + " svgaBanked="
                            + isSvgaBankedMode());
        } else if (lastMode == null || lastMode != current) {
            lastMode = current;
        }

        boolean highColor =
                current == VideoMode.GFX_SVGA_16BPP
                        || current == VideoMode.GFX_SVGA_24BPP
                        || current == VideoMode.GFX_SVGA_32BPP
                        || (current == VideoMode.GFX_SVGA_256 && (s3Bpp == 1 || s3Bpp == 3));
        if (highColor
                && highColorCacheValid
                && highColorFrame != null
                && highColorFrame.length == pixels.length) {
            // Restore the uncomposited desktop before cursor and overlay drawing.
            System.arraycopy(highColorFrame, 0, pixels, 0, pixels.length);
            renderS3Cursor(current);
            return;
        }
        switch (current) {
            case TEXT_80x25:
                renderTextMode();
                break;
            case GFX_320x200x256:
                renderMode13();
                break;
            case GFX_MODEX_256:
                renderModeX();
                break;
            case GFX_320x200x16:
                renderMode0D();
                break;
            case GFX_640x200x16:
                renderMode0E();
                break;
            case GFX_640x350x16:
                renderMode10();
                break;
            case GFX_640x480x2:
                renderMode11();
                break;
            case GFX_640x480x16:
                renderMode12();
                break;
            case GFX_SVGA_256:
                renderSvga256();
                break;
            case GFX_SVGA_16BPP:
                renderSvgaHighColor(2);
                break;
            case GFX_SVGA_24BPP:
                renderSvgaHighColor(3);
                break;
            case GFX_SVGA_32BPP:
                renderSvgaHighColor(4);
                break;
            case GFX_SVGA_4BPP:
                renderSvga4Bpp();
                break;
            default:
                renderTextMode();
                break;
        }
        if (highColor && highColorFramePending) {
            if (highColorFrame == null || highColorFrame.length != pixels.length)
                highColorFrame = new int[pixels.length];
            System.arraycopy(pixels, 0, highColorFrame, 0, pixels.length);
            highColorCacheValid = true;
        }
        highColorFramePending = highColor;
        renderS3Cursor(current);
    }

    // The S3 cursor is composited after scanout; its AND/XOR mask never
    // changes framebuffer memory or the cached desktop pixels.
    private void renderS3Cursor(VideoMode mode) {
        if (!s3ExtensionsEnabled || (crtc[0x45] & 1) == 0 || mode == VideoMode.TEXT_80x25) return;
        int[] area = getRenderedAreaForMode(mode);
        if (area == null) return;
        int x = ((crtc[0x46] & 7) << 8) | crtc[0x47];
        int y = ((crtc[0x48] & 7) << 8) | crtc[0x49];
        int xoff = crtc[0x4E] & 63, yoff = crtc[0x4F] & 63;
        int base = (((crtc[0x4C] & 15) << 8) | crtc[0x4D]) << 10;
        int fg = cursorColor(s3CursorForeground), bg = cursorColor(s3CursorBackground);
        boolean x11 = (crtc[0x55] & 0x10) != 0;
        for (int cy = yoff; cy < 64; cy++) {
            int py = area[1] + y + cy - yoff;
            if (py < area[1] || py >= area[1] + area[3] || py >= frameHeight) continue;
            for (int cx = xoff; cx < 64; cx++) {
                int px = area[0] + x + cx - xoff;
                if (px < area[0] || px >= area[0] + area[2] || px >= frameWidth) continue;
                int addr = base + cy * 16 + (cx >>> 4) * 4;
                int bit = 7 - (cx & 7), byteOffset = (cx >>> 3) & 1;
                int and = (svgaVram[(addr + byteOffset) & SVGA_VRAM_MASK] >>> bit) & 1;
                int xor = (svgaVram[(addr + byteOffset + 2) & SVGA_VRAM_MASK] >>> bit) & 1;
                int dst = py * frameWidth + px;
                if (x11 ? and != 0 : and == 0) pixels[dst] = xor != 0 ? fg : bg;
                else if (!x11 && xor != 0) pixels[dst] ^= 0xFFFFFF;
            }
        }
    }

    private int cursorColor(int color) {
        if (s3Bpp == 0) return dacRGB[color & 255];
        if (s3Bpp == 1) {
            int r = (color >>> 11) & 31, g = (color >>> 5) & 63, b = color & 31;
            return 0xFF000000 | ((r * 255 / 31) << 16) | ((g * 255 / 63) << 8) | (b * 255 / 31);
        }
        return 0xFF000000 | color;
    }

    private void clearOverscanForMode(VideoMode mode, int color) {
        int[] rect = getRenderedAreaForMode(mode);
        if (rect == null) {
            Arrays.fill(pixels, color);
            return;
        }

        int left = rect[0];
        int top = rect[1];
        int width = rect[2];
        int height = rect[3];
        if (width <= 0 || height <= 0) {
            Arrays.fill(pixels, color);
            return;
        }

        if (left <= 0 && top <= 0 && width >= frameWidth && height >= frameHeight) {
            // Fullscreen-Modus, der Renderer ueberschreibt jeden Pixel selbst.
            return;
        }

        int right = Math.min(frameWidth, left + width);
        int bottom = Math.min(frameHeight, top + height);
        left = Math.max(0, left);
        top = Math.max(0, top);

        fillRect(0, 0, frameWidth, top, color);
        fillRect(0, bottom, frameWidth, frameHeight - bottom, color);
        if (bottom > top) {
            fillRect(0, top, left, bottom - top, color);
            fillRect(right, top, frameWidth - right, bottom - top, color);
        }
    }

    private void fillRect(int x, int y, int w, int h, int color) {
        if (w <= 0 || h <= 0) return;
        if (x < 0) {
            w += x;
            x = 0;
        }
        if (y < 0) {
            h += y;
            y = 0;
        }
        if (x >= frameWidth || y >= frameHeight) return;
        if (x + w > frameWidth) w = frameWidth - x;
        if (y + h > frameHeight) h = frameHeight - y;
        if (w <= 0 || h <= 0) return;
        int dst = y * frameWidth + x;
        for (int row = 0; row < h; row++) {
            Arrays.fill(pixels, dst, dst + w, color);
            dst += frameWidth;
        }
    }

    private int[] getRenderedAreaForMode(VideoMode mode) {
        switch (mode) {
            case TEXT_80x25:
                {
                    int cellH = (crtc[0x09] & 0x1F) + 1;
                    if (cellH < 1 || cellH > 32) cellH = CHAR_H;
                    int visRows = getVerticalDisplayEnd() / cellH;
                    if (visRows < 1) visRows = TEXT_ROWS;
                    if (visRows > TEXT_ROWS + 25) visRows = TEXT_ROWS;
                    int h = visRows * cellH;
                    int top = (frameHeight - h) / 2;
                    if (top < 0) top = 0;
                    return new int[] {TEXT_LEFT, top, TEXT_WIDTH, h};
                }
            case GFX_320x200x256:
            case GFX_320x200x16:
                return new int[] {(frameWidth - 640) / 2, (frameHeight - 400) / 2, 640, 400};
            case GFX_640x200x16:
                return new int[] {(frameWidth - 640) / 2, (frameHeight - 400) / 2, 640, 400};
            case GFX_640x350x16:
                return new int[] {(frameWidth - 640) / 2, (frameHeight - 350) / 2, 640, 350};
            case GFX_640x480x2:
            case GFX_640x480x16:
                return new int[] {(frameWidth - 640) / 2, (frameHeight - 480) / 2, 640, 480};
            case GFX_MODEX_256:
                return getModeXRenderedArea();
            case GFX_SVGA_256:
                return getSvga256RenderedArea();
            case GFX_SVGA_16BPP:
            case GFX_SVGA_24BPP:
            case GFX_SVGA_32BPP:
                return getSvgaHighColorRenderedArea();
            case GFX_SVGA_4BPP:
                return getSvga4BppRenderedArea();
            default:
                return null;
        }
    }

    private int[] getModeXRenderedArea() {
        int width = getHorizontalPixels();
        int height = getVerticalDisplayEnd();
        boolean shift256 = (gfx[5] & 0x40) != 0;
        if (shift256 && width > 320) width /= 2;
        int maxScan = (crtc[0x09] & 0x1F) + 1;
        boolean dblScan = (crtc[0x09] & 0x80) != 0;
        int scanDivisor = maxScan;
        if (dblScan && scanDivisor < 2) scanDivisor = 2;
        if (scanDivisor > 1) height /= scanDivisor;
        if (width <= 0 || width > 800) width = 320;
        if (height <= 0 || height > 600) height = 240;
        int scaleX = width <= 400 ? 2 : 1;
        int scaleY = height <= 300 ? 2 : 1;
        int outW = width * scaleX, outH = height * scaleY;
        if (outW > frameWidth) {
            scaleX = 1;
            outW = width;
        }
        if (outH > frameHeight) {
            scaleY = 1;
            outH = height;
        }
        int dL = (frameWidth - outW) / 2;
        if (dL < 0) dL = 0;
        int dT = (frameHeight - outH) / 2;
        if (dT < 0) dT = 0;
        return new int[] {dL, dT, outW, outH};
    }

    private int[] getSvga256RenderedArea() {
        int width = getHorizontalPixels();
        int height = getVerticalDisplayEnd();
        int maxScan = (crtc[0x09] & 0x1F) + 1;
        boolean dblScan = (crtc[0x09] & 0x80) != 0;
        if (dblScan) height /= 2;
        if (maxScan > 1) height /= maxScan;
        if (width <= 0) width = 640;
        if (height <= 0) height = 480;
        if (width > frameWidth) width = frameWidth;
        if (height > frameHeight) height = frameHeight;
        boolean lowRes8bpp = isSvgaLowRes8bpp(width, height);
        int scaleX = 1, scaleY = 1;
        if (!lowRes8bpp && width <= 400 && frameWidth >= width * 2) scaleX = 2;
        if (height <= 300 && frameHeight >= height * 2) scaleY = 2;
        int outW = width * scaleX, outH = height * scaleY;
        int dL = (frameWidth - outW) / 2;
        if (dL < 0) dL = 0;
        int dT = (frameHeight - outH) / 2;
        if (dT < 0) dT = 0;
        return new int[] {dL, dT, outW, outH};
    }

    private int[] getSvgaHighColorRenderedArea() {
        int width = getHorizontalPixels();
        int height = getVerticalDisplayEnd();
        int maxScan = (crtc[0x09] & 0x1F) + 1;
        boolean dblScan = (crtc[0x09] & 0x80) != 0;
        if (dblScan) height /= 2;
        if (maxScan > 1) height /= maxScan;
        if (width <= 0) width = s3DisplayWidth > 0 ? s3DisplayWidth : 640;
        if (height <= 0) height = 480;
        if (width > frameWidth) width = frameWidth;
        if (height > frameHeight) height = frameHeight;
        int dL = (frameWidth - width) / 2;
        if (dL < 0) dL = 0;
        int dT = (frameHeight - height) / 2;
        if (dT < 0) dT = 0;
        return new int[] {dL, dT, width, height};
    }

    private int[] getSvga4BppRenderedArea() {
        int width = getHorizontalPixels();
        int height = getVerticalDisplayEnd();
        int maxScan = (crtc[0x09] & 0x1F) + 1;
        boolean dblScan = (crtc[0x09] & 0x80) != 0;
        if (dblScan) height /= 2;
        if (maxScan > 1) height /= maxScan;
        if (width <= 0) width = 640;
        if (height <= 0) height = 480;
        if (width > frameWidth) width = frameWidth;
        if (height > frameHeight) height = frameHeight;
        int scaleX = width <= 400 ? 2 : 1;
        int scaleY = height <= 300 ? 2 : 1;
        int outW = width * scaleX;
        int outH = height * scaleY;
        int dL = (frameWidth - outW) / 2;
        if (dL < 0) dL = 0;
        int dT = (frameHeight - outH) / 2;
        if (dT < 0) dT = 0;
        return new int[] {dL, dT, outW, outH};
    }

    // ─── Font helpers ──────────────────────────────────────────────────
    private int getFontOffsetA() {
        int c = seq[3] & 0xFF;
        return getMapOffset((c & 0x03) | ((c & 0x10) >>> 2));
    }

    private int getFontOffsetB() {
        int c = seq[3] & 0xFF;
        return getMapOffset(((c >>> 2) & 0x03) | ((c & 0x20) >>> 3));
    }

    private int getMapOffset(int sel) {
        switch (sel & 7) {
            case 0:
                return 0x0000;
            case 1:
                return 0x4000;
            case 2:
                return 0x8000;
            case 3:
                return 0xC000;
            case 4:
                return 0x2000;
            case 5:
                return 0x6000;
            case 6:
                return 0xA000;
            case 7:
                return 0xE000;
            default:
                return 0;
        }
    }

    // ─── Text ──────────────────────────────────────────────────────────
    private void renderTextMode() {
        int startAddr = ((crtc[0x0C] & 0xFF) << 8) | (crtc[0x0D] & 0xFF);
        int cursorPos = ((crtc[0x0E] & 0xFF) << 8) | (crtc[0x0F] & 0xFF);
        int cursorStart = crtc[0x0A] & 0x1F;
        int cursorEnd = crtc[0x0B] & 0x1F;
        boolean cursorOff = (crtc[0x0A] & 0x20) != 0;
        boolean blink = (attr[0x10] & 0x08) != 0;
        boolean cursorVisible = ((cycleCount / (CYCLES_PER_FRAME * 16)) & 1) == 0;

        int cellH = (crtc[0x09] & 0x1F) + 1;
        if (cellH < 1 || cellH > 32) cellH = CHAR_H;

        int visRows = getVerticalDisplayEnd() / cellH;
        if (visRows < 1) visRows = TEXT_ROWS;
        if (visRows > TEXT_ROWS + 25) visRows = TEXT_ROWS;

        int tH = visRows * cellH;
        int tT = (frameHeight - tH) / 2;
        if (tT < 0) tT = 0;

        int fA = getFontOffsetA(), fB = getFontOffsetB();

        for (int row = 0; row < visRows; row++) {
            for (int col = 0; col < TEXT_COLS; col++) {
                int ca = startAddr + row * TEXT_COLS + col;
                int co = ca & (PLANE_SIZE - 1);
                int ch = plane0[co] & 0xFF;
                int at = plane1[co] & 0xFF;

                int fgi = at & 0x0F;
                int bgi = blink ? (at >>> 4) & 0x07 : (at >>> 4) & 0x0F;
                int fg = dacRGB[attr[fgi] & 0xFF];
                int bg = dacRGB[attr[bgi] & 0xFF];

                boolean cur = !cursorOff && cursorVisible && ca == cursorPos;
                boolean vis = true;
                if (blink && (at & 0x80) != 0)
                    vis = ((cycleCount / (CYCLES_PER_FRAME * 16)) & 1) == 0;

                int fb = ((at & 0x08) != 0 && fA != fB) ? fB : fA;

                drawChar(
                        TEXT_LEFT + col * CHAR_W,
                        tT + row * cellH,
                        ch,
                        vis ? fg : bg,
                        bg,
                        cur,
                        cursorStart,
                        cursorEnd,
                        fb,
                        cellH);
            }
        }
    }

    private void drawChar(
            int left,
            int top,
            int ch,
            int fg,
            int bg,
            boolean cur,
            int cs,
            int ce,
            int fontBase,
            int cellH) {
        int gb = (fontBase + (ch & 0xFF) * 32) & (PLANE_SIZE - 1);
        int dH = Math.min(cellH, 32);
        for (int y = 0; y < dH; y++) {
            int bits = plane2[(gb + y) & (PLANE_SIZE - 1)] & 0xFF;
            boolean ic = cur && y >= cs && y <= ce;
            int py = top + y;
            if (py < 0 || py >= frameHeight) continue;
            int rb = py * frameWidth;
            for (int x = 0; x < CHAR_W; x++) {
                int px = left + x;
                if (px < 0 || px >= frameWidth) continue;
                boolean set = (bits & (0x80 >>> x)) != 0;
                if (ic) set = !set;
                pixels[rb + px] = set ? fg : bg;
            }
        }
    }

    // ─── Mode 13h (320×200×256 Chain-4) ───────────────────────────────
    private void renderMode13() {
        int startAddr = getVgaDisplayStartLinear();
        int pitch = getChain4Pitch();
        if (pitch <= 0 || pitch > 1024) {
            pitch = M13_WIDTH;
        }
        int lineCompare = getSourceLineCompare(M13_HEIGHT, M13_SCALE);
        int[] dstPixels = pixels;
        int[] pal = dacRGB;
        byte[][] vplanes = planes;

        for (int y = 0; y < M13_HEIGHT; y++) {
            int lineAddr = getSplitScreenLineAddress(startAddr, pitch, y, lineCompare);
            int dst0 = (M13_TOP + y * M13_SCALE) * frameWidth + M13_LEFT;
            for (int x = 0, dx = 0; x < M13_WIDTH; x++, dx += 2) {
                int la = lineAddr + x;
                int color = pal[vplanes[la & 0x03][(la >>> 2) & (PLANE_SIZE - 1)] & 0xFF];
                dstPixels[dst0 + dx] = color;
                dstPixels[dst0 + dx + 1] = color;
            }
            System.arraycopy(dstPixels, dst0, dstPixels, dst0 + frameWidth, M13_WIDTH * 2);
        }
    }

    private int getVgaDisplayStartLinear() {
        int start = ((crtc[0x0C] & 0xFF) << 8) | (crtc[0x0D] & 0xFF);
        return (start << 2) & 0x3FFFF;
    }

    private int getModeXStartAddress() {
        int start = ((crtc[0x0C] & 0xFF) << 8) | (crtc[0x0D] & 0xFF);

        boolean dwMode = (crtc[0x14] & 0x40) != 0;
        boolean byteMode = (crtc[0x17] & 0x40) != 0;

        if (dwMode || byteMode) {
            return (start << 2) & 0x3FFFF;
        } else {
            return (start << 3) & 0x3FFFF;
        }
    }

    private int getChain4Pitch() {
        int offset = crtc[0x13] & 0xFF;
        return offset > 0 ? offset << 3 : 320;
    }

    private int getModeXPitch() {
        int offset = crtc[0x13] & 0xFF;
        return offset > 0 ? offset << 3 : 320;
    }

    private int getVgaLineOffsetBytes() {
        return (crtc[0x13] & 0xFF) << 3;
    }

    // ─── Mode-X (planar 256, arbitrary res) ────────────────────────────
    private void renderModeX() {
        int startAddr = getModeXStartAddress();

        int width = getHorizontalPixels();
        int height = getVerticalDisplayEnd();

        boolean shift256 = (gfx[5] & 0x40) != 0;
        if (shift256 && width > 320) {
            width /= 2;
        }

        int maxScan = (crtc[0x09] & 0x1F) + 1;
        boolean dblScan = (crtc[0x09] & 0x80) != 0;
        int scanDivisor = maxScan;
        if (dblScan && scanDivisor < 2) scanDivisor = 2;
        if (scanDivisor > 1) height /= scanDivisor;

        if (width <= 0 || width > 800) width = 320;
        if (height <= 0 || height > 600) height = 240;

        int pitch = getModeXPitch();
        if (pitch <= 0) pitch = width;

        int scaleX = (width <= 400) ? 2 : 1;
        int scaleY = (height <= 300) ? 2 : 1;
        int outW = width * scaleX, outH = height * scaleY;
        if (outW > frameWidth) {
            scaleX = 1;
            outW = width;
        }
        if (outH > frameHeight) {
            scaleY = 1;
            outH = height;
        }

        int dL = (frameWidth - outW) / 2;
        if (dL < 0) dL = 0;
        int dT = (frameHeight - outH) / 2;
        if (dT < 0) dT = 0;
        int lineCompare = getSourceLineCompare(height, scaleY);

        // Common DOS Mode-X scanout: each source pixel occupies a 2x2 block.
        // Bounds and scaling are constant for the complete frame.
        if (scaleX == 2 && scaleY == 2 && dL + outW <= frameWidth && dT + outH <= frameHeight) {
            for (int y = 0; y < height; y++) {
                int row = getSplitScreenLineAddress(startAddr, pitch, y, lineCompare);
                int dst = (dT + y * 2) * frameWidth + dL;
                for (int x = 0; x < width; x++) {
                    int la = row + x,
                            color = dacRGB[planes[la & 3][(la >>> 2) & (PLANE_SIZE - 1)] & 255];
                    pixels[dst + x * 2] = color;
                    pixels[dst + x * 2 + 1] = color;
                }
                System.arraycopy(pixels, dst, pixels, dst + frameWidth, outW);
            }
            return;
        }
        for (int y = 0; y < height; y++) {
            int rowBase = getSplitScreenLineAddress(startAddr, pitch, y, lineCompare);
            for (int x = 0; x < width; x++) {
                int la = rowBase + x;
                int pi = la & 0x03;
                int po = (la >>> 2) & (PLANE_SIZE - 1);
                int color = dacRGB[planes[pi][po] & 0xFF];

                int bx = dL + x * scaleX;
                int by = dT + y * scaleY;
                for (int sy = 0; sy < scaleY; sy++) {
                    int py = by + sy;
                    if (py >= frameHeight) break;
                    for (int sx = 0; sx < scaleX; sx++) {
                        int px = bx + sx;
                        if (px >= frameWidth) break;
                        pixels[py * frameWidth + px] = color;
                    }
                }
            }
        }
    }

    // ─── Mode 0Dh (320×200×16 planar, EGA/CGA) ────────────────────────
    private void renderMode0D() {
        final int GFX_W = 320;
        final int GFX_H = 200;
        final int STRIDE = 40;

        final int LEFT = (frameWidth - GFX_W * 2) / 2;
        final int TOP = (frameHeight - GFX_H * 2) / 2;

        int sa = ((crtc[0x0C] & 0xFF) << 8) | (crtc[0x0D] & 0xFF);

        for (int y = 0; y < GFX_H; y++) {
            int dy0 = TOP + y * 2;
            int dy1 = dy0 + 1;
            int lineOff = (sa + y * STRIDE) & (PLANE_SIZE - 1);

            for (int bx = 0; bx < STRIDE; bx++) {
                int off = (lineOff + bx) & (PLANE_SIZE - 1);
                int b0 = plane0[off] & 0xFF;
                int b1 = plane1[off] & 0xFF;
                int b2 = plane2[off] & 0xFF;
                int b3 = plane3[off] & 0xFF;

                for (int bit = 7; bit >= 0; bit--) {
                    int ci =
                            ((b0 >>> bit) & 1)
                                    | (((b1 >>> bit) & 1) << 1)
                                    | (((b2 >>> bit) & 1) << 2)
                                    | (((b3 >>> bit) & 1) << 3);
                    int color = resolveColor16(ci);

                    int srcX = bx * 8 + (7 - bit);
                    int dx0 = LEFT + srcX * 2;
                    int dx1 = dx0 + 1;

                    if (dy0 >= 0 && dy0 < frameHeight) {
                        if (dx0 >= 0 && dx0 < frameWidth) pixels[dy0 * frameWidth + dx0] = color;
                        if (dx1 >= 0 && dx1 < frameWidth) pixels[dy0 * frameWidth + dx1] = color;
                    }
                    if (dy1 >= 0 && dy1 < frameHeight) {
                        if (dx0 >= 0 && dx0 < frameWidth) pixels[dy1 * frameWidth + dx0] = color;
                        if (dx1 >= 0 && dx1 < frameWidth) pixels[dy1 * frameWidth + dx1] = color;
                    }
                }
            }
        }
    }

    // ─── Mode 0Eh (640×200×16 planar, EGA) ────────────────────────────
    private void renderMode0E() {
        final int GFX_W = 640;
        final int GFX_H = 200;
        final int STRIDE = 80;

        final int LEFT = (frameWidth - GFX_W) / 2;
        final int TOP = (frameHeight - GFX_H * 2) / 2;

        int sa = ((crtc[0x0C] & 0xFF) << 8) | (crtc[0x0D] & 0xFF);

        for (int y = 0; y < GFX_H; y++) {
            int dy0 = TOP + y * 2;
            int dy1 = dy0 + 1;
            int lineOff = (sa + y * STRIDE) & (PLANE_SIZE - 1);

            for (int bx = 0; bx < STRIDE; bx++) {
                int off = (lineOff + bx) & (PLANE_SIZE - 1);
                int b0 = plane0[off] & 0xFF;
                int b1 = plane1[off] & 0xFF;
                int b2 = plane2[off] & 0xFF;
                int b3 = plane3[off] & 0xFF;

                for (int bit = 7; bit >= 0; bit--) {
                    int ci =
                            ((b0 >>> bit) & 1)
                                    | (((b1 >>> bit) & 1) << 1)
                                    | (((b2 >>> bit) & 1) << 2)
                                    | (((b3 >>> bit) & 1) << 3);
                    int color = resolveColor16(ci);

                    int px = LEFT + bx * 8 + (7 - bit);
                    if (px >= 0 && px < frameWidth) {
                        if (dy0 >= 0 && dy0 < frameHeight) pixels[dy0 * frameWidth + px] = color;
                        if (dy1 >= 0 && dy1 < frameHeight) pixels[dy1 * frameWidth + px] = color;
                    }
                }
            }
        }
    }

    // ─── Mode 10h (640×350×16 planar, EGA) ────────────────────────────
    private void renderMode10() {
        final int GFX_W = 640;
        final int GFX_H = 350;
        final int STRIDE = 80;

        final int LEFT = (frameWidth - GFX_W) / 2;
        final int TOP = (frameHeight - GFX_H) / 2;

        int sa = ((crtc[0x0C] & 0xFF) << 8) | (crtc[0x0D] & 0xFF);

        for (int y = 0; y < GFX_H; y++) {
            int dy = TOP + y;
            int lineOff = (sa + y * STRIDE) & (PLANE_SIZE - 1);

            for (int bx = 0; bx < STRIDE; bx++) {
                int off = (lineOff + bx) & (PLANE_SIZE - 1);
                int b0 = plane0[off] & 0xFF;
                int b1 = plane1[off] & 0xFF;
                int b2 = plane2[off] & 0xFF;
                int b3 = plane3[off] & 0xFF;

                for (int bit = 7; bit >= 0; bit--) {
                    int ci =
                            ((b0 >>> bit) & 1)
                                    | (((b1 >>> bit) & 1) << 1)
                                    | (((b2 >>> bit) & 1) << 2)
                                    | (((b3 >>> bit) & 1) << 3);
                    int color = resolveColor16(ci);
                    int px = LEFT + bx * 8 + (7 - bit);
                    if (px >= 0 && px < frameWidth && dy >= 0 && dy < frameHeight)
                        pixels[dy * frameWidth + px] = color;
                }
            }
        }
    }

    // ─── Mode 11h (640×480×2 planar, VGA mono) ────────────────────────
    private void renderMode11() {
        final int GFX_W = 640;
        final int GFX_H = 480;
        final int STRIDE = 80;

        final int LEFT = (frameWidth - GFX_W) / 2;
        final int TOP = (frameHeight - GFX_H) / 2;

        int sa = ((crtc[0x0C] & 0xFF) << 8) | (crtc[0x0D] & 0xFF);
        int bg = dacRGB[0];
        int fg = resolveColor16(1);

        for (int y = 0; y < GFX_H; y++) {
            int dy = TOP + y;
            int lineOff = (sa + y * STRIDE) & (PLANE_SIZE - 1);

            for (int bx = 0; bx < STRIDE; bx++) {
                int b0 = plane0[(lineOff + bx) & (PLANE_SIZE - 1)] & 0xFF;
                for (int bit = 7; bit >= 0; bit--) {
                    int px = LEFT + bx * 8 + (7 - bit);
                    if (px >= 0 && px < frameWidth && dy >= 0 && dy < frameHeight)
                        pixels[dy * frameWidth + px] = ((b0 >>> bit) & 1) != 0 ? fg : bg;
                }
            }
        }
    }

    // ─── Mode 12h (640×480×16 planar, VGA) ────────────────────────────
    private void renderMode12() {
        final int GFX_W = 640;
        final int GFX_H = 480;
        final int STRIDE = 80;

        final int LEFT = (frameWidth - GFX_W) / 2;
        final int TOP = (frameHeight - GFX_H) / 2;

        int sa = ((crtc[0x0C] & 0xFF) << 8) | (crtc[0x0D] & 0xFF);
        int cpe = attr[0x12] & 0x0F;

        for (int y = 0; y < GFX_H; y++) {
            int dy = TOP + y;
            int lineOff = (sa + y * STRIDE) & (PLANE_SIZE - 1);

            for (int bx = 0; bx < STRIDE; bx++) {
                int off = (lineOff + bx) & (PLANE_SIZE - 1);
                int b0 = (cpe & 1) != 0 ? plane0[off] & 0xFF : 0;
                int b1 = (cpe & 2) != 0 ? plane1[off] & 0xFF : 0;
                int b2 = (cpe & 4) != 0 ? plane2[off] & 0xFF : 0;
                int b3 = (cpe & 8) != 0 ? plane3[off] & 0xFF : 0;

                for (int bit = 7; bit >= 0; bit--) {
                    int ci =
                            ((b0 >>> bit) & 1)
                                    | (((b1 >>> bit) & 1) << 1)
                                    | (((b2 >>> bit) & 1) << 2)
                                    | (((b3 >>> bit) & 1) << 3);
                    int color = resolveColor16(ci);
                    int px = LEFT + bx * 8 + (7 - bit);
                    if (px >= 0 && px < frameWidth && dy >= 0 && dy < frameHeight)
                        pixels[dy * frameWidth + px] = color;
                }
            }
        }
    }

    private void rebuildSvgaArgbCache() {
        // Palette/engine changes invalidate the cache, but only pages actually
        // scanned out need conversion. Off-screen 4MiB uploads remain lazy.
        Arrays.fill(svgaArgbPages, false);
        svgaArgbCacheValid = true;
    }

    private void ensureSvgaArgbRange(int start, int length) {
        while (length > 0) {
            start &= SVGA_VRAM_MASK;
            int page = start >>> 12;
            if (!svgaArgbPages[page]) {
                int first = page << 12, end = first + 4096;
                for (int i = first; i < end; i++)
                    svgaArgb[i] = dacRGB[(svgaVram[i] & 255) & dacMask];
                svgaArgbPages[page] = true;
            }
            int n = Math.min(length, 4096 - (start & 4095));
            start += n;
            length -= n;
        }
    }
    // ─── SVGA 256-color banked ─────────────────────────────────────────
    private void renderSvga256() {
        if (s3Bpp == 1 || s3Bpp == 3) {
            renderSvgaHighColor(s3Bpp == 1 ? 2 : 4);
            return;
        }

        int width = getHorizontalPixels();
        int height = getVerticalDisplayEnd();

        int maxScan = (crtc[0x09] & 0x1F) + 1;
        boolean dblScan = (crtc[0x09] & 0x80) != 0;
        if (dblScan) height /= 2;
        if (maxScan > 1) height /= maxScan;

        if (width <= 0) width = 640;
        if (height <= 0) height = 480;
        if (width > frameWidth) width = frameWidth;
        if (height > frameHeight) height = frameHeight;

        boolean lowRes8bpp = isSvgaLowRes8bpp(width, height);
        int sourceWidth = lowRes8bpp ? Math.max(1, width / 2) : width;
        int pitch = getSvgaPitch(sourceWidth, height, lowRes8bpp);
        int startAddr = getSvgaDisplayStart();

        int scaleX = 1, scaleY = 1;
        if (!lowRes8bpp && width <= 400 && frameWidth >= width * 2) scaleX = 2;
        if (height <= 300 && frameHeight >= height * 2) scaleY = 2;

        int outW = width * scaleX, outH = height * scaleY;
        int dL = (frameWidth - outW) / 2;
        if (dL < 0) dL = 0;
        int dT = (frameHeight - outH) / 2;
        if (dT < 0) dT = 0;
        int lineCompare = getSourceLineCompare(height, scaleY);

        int[] dstPixels = pixels;
        int[] pal = dacRGB;
        byte[] srcVram = svgaVram;

        // Häufigster VBE/SVGA-Fall: 640x480/800x600 8bpp ohne Skalierung.
        // Der alte generische Pfad hatte pro Pixel innere scale/bounds-Schleifen.
        if (!lowRes8bpp
                && scaleX == 1
                && scaleY == 1
                && lineCompare < 0
                && dL >= 0
                && dT >= 0
                && dL + width <= frameWidth
                && dT + height <= frameHeight) {
            if (FAST_SVGA_ARGB_CACHE) {
                if (!svgaArgbCacheValid) {
                    rebuildSvgaArgbCache();
                }
                int[] argb = svgaArgb;
                for (int y = 0; y < height; y++) {
                    int src = (startAddr + y * pitch) & SVGA_VRAM_MASK;
                    int dst = (dT + y) * frameWidth + dL;
                    ensureSvgaArgbRange(src, width);
                    if (src + width <= SVGA_VRAM_SIZE) {
                        System.arraycopy(argb, src, dstPixels, dst, width);
                    } else {
                        for (int x = 0; x < width; x++) {
                            dstPixels[dst + x] = argb[(src + x) & SVGA_VRAM_MASK];
                        }
                    }
                }
                return;
            }
            for (int y = 0; y < height; y++) {
                int src = (startAddr + y * pitch) & SVGA_VRAM_MASK;
                int dst = (dT + y) * frameWidth + dL;
                if (src + width <= SVGA_VRAM_SIZE) {
                    for (int x = 0; x < width; x++) {
                        dstPixels[dst + x] = pal[(srcVram[src + x] & 0xFF) & dacMask];
                    }
                } else {
                    for (int x = 0; x < width; x++) {
                        dstPixels[dst + x] =
                                pal[(srcVram[(src + x) & SVGA_VRAM_MASK] & 0xFF) & dacMask];
                    }
                }
            }
            return;
        }

        for (int y = 0; y < height; y++) {
            int src = getSplitScreenLineAddress(startAddr, pitch, y, lineCompare) & SVGA_VRAM_MASK;
            int by = dT + y * scaleY;
            if (src >= SVGA_VRAM_SIZE) break;
            for (int x = 0; x < sourceWidth; x++) {
                int addr = src + x;
                if (addr >= SVGA_VRAM_SIZE) break;
                int color = pal[(srcVram[addr] & 0xFF) & dacMask];

                int bx = dL + (lowRes8bpp ? x * 2 : x * scaleX);
                int drawScaleX = lowRes8bpp ? 2 : scaleX;
                for (int sy = 0; sy < scaleY; sy++) {
                    int py = by + sy;
                    if (py >= frameHeight) break;
                    int dst = py * frameWidth + bx;
                    for (int sx = 0; sx < drawScaleX; sx++) {
                        int px = bx + sx;
                        if (px >= frameWidth) break;
                        dstPixels[dst + sx] = color;
                    }
                }
            }
        }
    }

    private void renderSvgaHighColor(int bytesPerPixel) {
        int width = getHorizontalPixels();
        int height = getVerticalDisplayEnd();

        int maxScan = (crtc[0x09] & 0x1F) + 1;
        boolean dblScan = (crtc[0x09] & 0x80) != 0;
        if (dblScan) height /= 2;
        if (maxScan > 1) height /= maxScan;

        if (width <= 0) width = s3DisplayWidth > 0 ? s3DisplayWidth : 640;
        if (height <= 0) height = 480;
        if (width > frameWidth) width = frameWidth;
        if (height > frameHeight) height = frameHeight;

        int pitch = getSvgaBytePitch(width, height, bytesPerPixel);
        int startAddr = getSvgaDisplayStart();
        int dL = (frameWidth - width) / 2;
        if (dL < 0) dL = 0;
        int dT = (frameHeight - height) / 2;
        if (dT < 0) dT = 0;
        int lineCompare = getSourceLineCompare(height, 1);
        byte[] vram = svgaVram;
        int[] dstPixels = pixels;

        for (int y = 0; y < height; y++) {
            int src = getSplitScreenLineAddress(startAddr, pitch, y, lineCompare) & SVGA_VRAM_MASK;
            int py = dT + y;
            if (py >= frameHeight) break;
            int dst = py * frameWidth + dL;
            int maxX = Math.min(width, frameWidth - dL);
            if (bytesPerPixel == 2) {
                for (int x = 0; x < maxX; x++) {
                    int addr = (src + (x << 1)) & SVGA_VRAM_MASK;
                    int v = (vram[addr] & 0xFF) | ((vram[(addr + 1) & SVGA_VRAM_MASK] & 0xFF) << 8);
                    int r = (v >>> 11) & 0x1F;
                    int g = (v >>> 5) & 0x3F;
                    int b = v & 0x1F;
                    dstPixels[dst + x] =
                            0xFF000000
                                    | (((r << 3) | (r >>> 2)) << 16)
                                    | (((g << 2) | (g >>> 4)) << 8)
                                    | ((b << 3) | (b >>> 2));
                }
            } else if (bytesPerPixel == 3) {
                for (int x = 0; x < maxX; x++) {
                    int addr = (src + x * 3) & SVGA_VRAM_MASK;
                    int b = vram[addr] & 0xFF;
                    int g = vram[(addr + 1) & SVGA_VRAM_MASK] & 0xFF;
                    int r = vram[(addr + 2) & SVGA_VRAM_MASK] & 0xFF;
                    dstPixels[dst + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
                }
            } else {
                for (int x = 0; x < maxX; x++) {
                    int addr = (src + (x << 2)) & SVGA_VRAM_MASK;
                    int b = vram[addr] & 0xFF;
                    int g = vram[(addr + 1) & SVGA_VRAM_MASK] & 0xFF;
                    int r = vram[(addr + 2) & SVGA_VRAM_MASK] & 0xFF;
                    dstPixels[dst + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
                }
            }
        }
    }

    private int getSvgaBytePitch(int width, int height, int bytesPerPixel) {
        int minPitch = width * bytesPerPixel;
        int offsetPitch = ((crtc[0x13] & 0xFF) | ((crtc[0x51] & 0x30) << 4)) * 8;
        if (isSvgaPitchValid(offsetPitch, minPitch, height)) {
            return offsetPitch;
        }

        int s3Pitch = s3DisplayWidth * bytesPerPixel;
        if (isSvgaPitchValid(s3Pitch, minPitch, height)) {
            return s3Pitch;
        }

        return minPitch;
    }

    private int rgb565(int addr) {
        int v = (svgaVram[addr] & 0xFF) | ((svgaVram[(addr + 1) & SVGA_VRAM_MASK] & 0xFF) << 8);
        int r = (v >>> 11) & 0x1F;
        int g = (v >>> 5) & 0x3F;
        int b = v & 0x1F;
        r = (r << 3) | (r >>> 2);
        g = (g << 2) | (g >>> 4);
        b = (b << 3) | (b >>> 2);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private int rgb888(int addr) {
        int b = svgaVram[addr] & 0xFF;
        int g = svgaVram[(addr + 1) & SVGA_VRAM_MASK] & 0xFF;
        int r = svgaVram[(addr + 2) & SVGA_VRAM_MASK] & 0xFF;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private int rgb8888(int addr) {
        // 32-bit: BGR0 oder BGRA (je nach S3)
        int b = svgaVram[addr] & 0xFF;
        int g = svgaVram[(addr + 1) & SVGA_VRAM_MASK] & 0xFF;
        int r = svgaVram[(addr + 2) & SVGA_VRAM_MASK] & 0xFF;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    // edatlookup Tabelle aus 86Box / paradise.c
    private static final int[][] EDATLOOKUP = {
        {0x00, 0x00}, {0x01, 0x00}, {0x00, 0x01}, {0x01, 0x01},
        {0x02, 0x00}, {0x03, 0x00}, {0x02, 0x01}, {0x03, 0x01},
        {0x00, 0x02}, {0x01, 0x02}, {0x00, 0x03}, {0x01, 0x03},
        {0x02, 0x02}, {0x03, 0x02}, {0x02, 0x03}, {0x03, 0x03}
    };

    // ─── SVGA 4bpp planar (800x600 16 colors etc.) ─────────────────────
    // Exakte Nachbildung von paradise_render_4bpp_word_highres
    private void renderSvga4Bpp() {
        int width = getHorizontalPixels();
        int height = getVerticalDisplayEnd();

        int maxScan = (crtc[0x09] & 0x1F) + 1;
        boolean dblScan = (crtc[0x09] & 0x80) != 0;
        if (dblScan) height /= 2;
        if (maxScan > 1) height /= maxScan;

        if (width <= 0) width = 640;
        if (height <= 0) height = 480;
        if (width > frameWidth) width = frameWidth;
        if (height > frameHeight) height = frameHeight;

        int pitch = (crtc[0x13] & 0xFF) * 2;
        int minPitch = Math.max(1, (width + 7) >>> 3);
        if (pitch < minPitch || pitch > PLANE_SIZE) {
            pitch = minPitch;
        }

        int startAddr = ((crtc[0x0C] & 0xFF) << 8) | (crtc[0x0D] & 0xFF);
        startAddr = (startAddr + ((crtc[0x08] & 0x60) >>> 5)) & (PLANE_SIZE - 1);

        int scaleX = width <= 400 ? 2 : 1;
        int scaleY = height <= 300 ? 2 : 1;
        int outW = width * scaleX;
        int outH = height * scaleY;
        int dL = (frameWidth - outW) / 2;
        int dT = (frameHeight - outH) / 2;
        if (dL < 0) dL = 0;
        if (dT < 0) dT = 0;

        int lineCompare = getSourceLineCompare(height, scaleY);
        int[] pal16 = buildColor16Cache();
        int[] dstPixels = pixels;

        for (int y = 0; y < height; y++) {
            int lineBase =
                    getSplitScreenLineAddress(startAddr, pitch, y, lineCompare) & (PLANE_SIZE - 1);
            int dy = dT + y * scaleY;

            for (int x = 0; x < width; x += 8) {
                int addr = (lineBase + (x >>> 3)) & (PLANE_SIZE - 1);
                int b0 = plane0[addr] & 0xFF;
                int b1 = plane1[addr] & 0xFF;
                int b2 = plane2[addr] & 0xFF;
                int b3 = plane3[addr] & 0xFF;

                for (int px = 0; px < 8 && x + px < width; px++) {
                    int bit = 7 - px;
                    int ci =
                            ((b0 >>> bit) & 1)
                                    | (((b1 >>> bit) & 1) << 1)
                                    | (((b2 >>> bit) & 1) << 2)
                                    | (((b3 >>> bit) & 1) << 3);
                    int color = pal16[ci];

                    int dx = dL + (x + px) * scaleX;
                    for (int sy = 0; sy < scaleY; sy++) {
                        int yy = dy + sy;
                        if (yy < 0 || yy >= frameHeight) continue;
                        int dst = yy * frameWidth + dx;
                        for (int sx = 0; sx < scaleX; sx++) {
                            int xx = dx + sx;
                            if (xx >= 0 && xx < frameWidth) {
                                dstPixels[dst + sx] = color;
                            }
                        }
                    }
                }
            }
        }
    }

    private boolean isSvgaLowRes8bpp(int width, int height) {
        if ((gfx[5] & 0x40) == 0) {
            return (attr[0x10] & 0x40) != 0;
        }

        if (adapterType == AdapterType.S3) {
            return (attr[0x10] & 0x40) != 0 && (crtc[0x3A] & 0x10) == 0;
        }

        return width >= 640 && height <= 240;
    }

    private int getSvgaPitch(int width, int height, boolean lowRes8bpp) {
        int offset = crtc[0x13] & 0xFF;
        int pitch = offset * 8;
        if (lowRes8bpp && pitch >= width * 2 && isSvgaPitchValid(pitch / 2, width, height)) {
            pitch /= 2;
        }
        if (isSvgaPitchValid(pitch, width, height)) {
            return pitch;
        }

        if ((s3Regs[0x50] & 0xC1) != 0 && isSvgaPitchValid(s3DisplayWidth, width, height)) {
            return s3DisplayWidth;
        }

        return width;
    }

    private boolean isSvgaPitchValid(int candidate, int width, int height) {
        if (candidate < width || candidate <= 0) {
            return false;
        }
        return (long) candidate * Math.max(1, height) <= SVGA_VRAM_SIZE;
    }

    private int getSvgaDisplayStart() {
        int start = ((crtc[0x0C] & 0xFF) << 8) | (crtc[0x0D] & 0xFF);
        start += (crtc[0x08] & 0x60) >>> 5;
        return ((start | (s3MaExt << 16)) << 2) & SVGA_VRAM_MASK;
    }

    private boolean isS3Trio64V2() {
        return adapterType == AdapterType.S3 && "Trio64V2/DX".equals(s3Profile.name);
    }

    private boolean isS3Trio64() {
        return adapterType == AdapterType.S3 && "Trio64".equals(s3Profile.name);
    }

    private boolean supportsCr6xBanking() {
        return adapterType == AdapterType.S3
                && !"Vision864".equals(s3Profile.name)
                && !"Vision864P".equals(s3Profile.name)
                && !"S3".equals(s3Profile.name);
    }

    // ─── Pixel helpers ─────────────────────────────────────────────────
    private int getLineCompare() {
        int line = crtc[0x18] & 0xFF;
        if ((crtc[0x07] & 0x10) != 0) {
            line |= 0x100;
        }
        if ((crtc[0x09] & 0x40) != 0) {
            line |= 0x200;
        }
        return line;
    }

    private int getSourceLineCompare(int sourceHeight, int scaleY) {
        int line = getLineCompare();
        int displayHeight = sourceHeight * Math.max(1, scaleY);
        if (line >= 0x3FF || line >= displayHeight) {
            return -1;
        }
        if (line >= sourceHeight && scaleY > 1) {
            line /= scaleY;
        }
        return line >= 0 && line < sourceHeight ? line : -1;
    }

    private int getSplitScreenLineAddress(int startAddr, int pitch, int y, int lineCompare) {
        if (lineCompare >= 0 && y > lineCompare) {
            return (y - lineCompare - 1) * pitch;
        }
        return startAddr + y * pitch;
    }

    private void putPixelFast(int x, int y, int color) {
        if (x >= 0 && x < frameWidth && y >= 0 && y < frameHeight)
            pixels[y * frameWidth + x] = color;
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Font loading
    // ═══════════════════════════════════════════════════════════════════
    private void loadFont(byte[] videoBios) {
        if (videoBios != null) {
            int base = findFontBase(videoBios);
            if (base >= 0 && base + font8x16.length <= videoBios.length) {
                System.arraycopy(videoBios, base, font8x16, 0, font8x16.length);
                System.out.printf("[PC486/VGA] 8×16 font loaded from video BIOS at $%04X%n", base);
                return;
            }
        }
        buildMinimalFallbackFont();
        System.out.println("[PC486/VGA] Using minimal fallback 8×16 font");
    }

    private int findFontBase(byte[] rom) {
        for (int i = 0; i <= rom.length - FONT_A_PATTERN.length; i++) {
            boolean match = true;
            for (int j = 0; j < FONT_A_PATTERN.length; j++) {
                if (rom[i + j] != FONT_A_PATTERN[j]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                int base = i - 0x41 * CHAR_H;
                if (base >= 0
                        && base + font8x16.length <= rom.length
                        && looksLikeSpace(rom, base + 0x20 * CHAR_H)) return base;
            }
        }
        return -1;
    }

    private boolean looksLikeSpace(byte[] rom, int offset) {
        if (offset < 0 || offset + CHAR_H > rom.length) return false;
        for (int i = 0; i < CHAR_H; i++) if (rom[offset + i] != 0) return false;
        return true;
    }

    private void buildMinimalFallbackFont() {
        Arrays.fill(font8x16, (byte) 0);
        for (int c = 0x21; c < 0x7F; c++) {
            int base = c * CHAR_H;
            for (int y = 3; y < 13; y++) font8x16[base + y] = (byte) 0x7E;
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Debug
    // ═══════════════════════════════════════════════════════════════════
    int getA000WritesForDebug() {
        return a000Writes;
    }

    int getB800WritesForDebug() {
        return b800Writes;
    }

    String getTextSampleForDebug() {
        StringBuilder sb = new StringBuilder();
        for (int row = 0; row < 4; row++) {
            if (row > 0) sb.append('|');
            for (int col = 0; col < TEXT_COLS; col++) {
                int ch = plane0[(row * TEXT_COLS + col) & 0xFFFF] & 0xFF;
                sb.append(ch >= 32 && ch < 127 ? (char) ch : '.');
            }
        }
        return sb.toString();
    }

    String getTextScreenForDebug() {
        if (egaEnabled) return ega.text();
        if (cgaEnabled) return cga.text();
        StringBuilder sb = new StringBuilder();
        for (int row = 0; row < 25; row++) {
            if (row > 0) sb.append('|');
            for (int col = 0; col < TEXT_COLS; col++) {
                int ch = plane0[(row * TEXT_COLS + col) & 0xFFFF] & 0xFF;
                sb.append(ch >= 32 && ch < 127 ? (char) ch : ' ');
            }
        }
        return sb.toString();
    }

    String getModeForDebug() {
        return egaEnabled ? "IBM EGA" : cgaEnabled ? "IBM CGA" : detectMode().toString();
    }

    String getRegistersForDebug() {
        return String.format(
                "SEQ[4]=%02X GFX[5]=%02X GFX[6]=%02X CRTC[01]=%02X CRTC[12]=%02X "
                        + "CRTC[13]=%02X CRTC[14]=%02X CRTC[17]=%02X S3[31]=%02X S3[36]=%02X S3[50]=%02X "
                        + "S3[67]=%02X S3Bank=%02X S3BankUsed=%b Adapter=%s S3Profile=%s ROM=%s "
                        + "S3W=%d VDE=%d HPX=%d BIOSMode=%02X",
                seq[4],
                gfx[5],
                gfx[6],
                crtc[0x01],
                crtc[0x12],
                crtc[0x13],
                crtc[0x14],
                crtc[0x17],
                s3Regs[0x31],
                crtc[0x36],
                s3Regs[0x50],
                s3Regs[0x67],
                s3Bank,
                s3BankingEverUsed,
                adapterType,
                s3Profile.name,
                adapterRomName,
                s3DisplayWidth,
                getVerticalDisplayEnd(),
                getHorizontalPixels(),
                biosVideoMode);
    }
}
