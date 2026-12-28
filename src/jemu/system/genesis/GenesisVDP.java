/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Genesis VDP hardware component for Sega Mega Drive/Genesis.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.genesis;

import java.awt.Dimension;
import java.util.Arrays;
import jemu.core.renderer.Renderer;
import jemu.ui.Display;

public final class GenesisVDP extends Renderer
        implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    /* ══════════════════════════════════════════════════════════════
    CONSTANTS
    ══════════════════════════════════════════════════════════════ */

    public static final int DISPLAY_WIDTH = 320;
    public static final int DISPLAY_HEIGHT = 224;
    public static final int DISPLAY_HEIGHT_V30 = 240;
    public static final int LINES_PER_FRAME_NTSC = 262;
    public static final int LINES_PER_FRAME_PAL = 313;
    public static final int VBLANK_LINE_V28 = 224;
    public static final int VBLANK_LINE_V30 = 240;

    private static final Dimension DISPLAY_SIZE_H32 = new Dimension(256, DISPLAY_HEIGHT);
    private static final Dimension DISPLAY_SIZE_H40 = new Dimension(DISPLAY_WIDTH, DISPLAY_HEIGHT);

    private static final int VRAM_SIZE = 0x10000;
    private static final int CRAM_SIZE = 64;
    private static final int VSRAM_SIZE = 40;
    private static final int NUM_REGS = 24;

    /* Shadow/Highlight special palette indices */
    private static final int SH_SHADOW_OP = 0x3E; // palette 3, color 14
    private static final int SH_HIGHLIGHT_OP = 0x3F; // palette 3, color 15

    /* ══════════════════════════════════════════════════════════════
    STATE
    ══════════════════════════════════════════════════════════════ */

    private final byte[] vram = new byte[VRAM_SIZE];
    private final byte[] spriteCache = new byte[1024];
    private final int[] cram = new int[CRAM_SIZE];
    private final int[] vsram = new int[VSRAM_SIZE];
    private final int[] regs = new int[NUM_REGS];

    /* Pre-computed palettes */
    private final int[] palette = new int[CRAM_SIZE];
    private final int[] shadowPalette = new int[CRAM_SIZE];
    private final int[] highlightPalette = new int[CRAM_SIZE];

    /* Per-scanline pixel/priority buffers (indexed by screen x 0..319) */
    private final int[] lineScrollAColor = new int[DISPLAY_WIDTH];
    private final int[] lineScrollAPriority = new int[DISPLAY_WIDTH];
    private final int[] lineScrollBColor = new int[DISPLAY_WIDTH];
    private final int[] lineScrollBPriority = new int[DISPLAY_WIDTH];
    private final int[] lineSprColor = new int[DISPLAY_WIDTH];
    private final int[] lineSprPriority = new int[DISPLAY_WIDTH];
    private final boolean[] lineSprPresent = new boolean[DISPLAY_WIDTH];

    private GenesisMemory memory;
    private Display display;
    private java.util.function.IntSupplier beamLineSource;
    private java.util.function.IntSupplier beamMasterClockSource;

    /** Query beam position at the actual I/O access, without per-cycle callbacks. */
    public void setTimingSource(
            java.util.function.IntSupplier line, java.util.function.IntSupplier masterClock) {
        beamLineSource = line;
        beamMasterClockSource = masterClock;
    }

    private int beamLine() {
        return beamLineSource == null ? currentLine : beamLineSource.getAsInt();
    }

    private int beamClock() {
        return beamMasterClockSource == null
                ? 0
                : Math.floorMod(beamMasterClockSource.getAsInt(), 3420);
    }

    private boolean beamHBlank() {
        if (beamMasterClockSource == null) return hBlank;
        int clock = beamClock();
        return isH40() ? clock >= 228 && clock < 872 : clock >= 280 && clock < 860;
    }

    private int horizontalCounter() {
        int clock = beamClock();
        if (!isH40()) {
            int count = 0x85 + clock / 20;
            if (count > 0x93) count += 0x55;
            return count & 255;
        }
        if (clock < 272) return 0xA5 + clock / 16;
        if (clock < 280) return 0xB6;
        clock -= 280;
        // EDCLK slows down during HSYNC. Durations are master-clock ticks.
        for (int i = 0; i < H40_SYNC_CLOCKS.length; i++) {
            if (clock < H40_SYNC_CLOCKS[i]) return 0xE4 + i;
            clock -= H40_SYNC_CLOCKS[i];
        }
        return (0xF8 + clock / 16) & 255;
    }

    private static final int[] H40_SYNC_CLOCKS = {
        8, 16, 17, 20, 20, 20, 18, 20, 20, 20, 19, 19, 20, 20, 20, 18, 20, 20, 20, 17
    };

    /* Command port state */
    private int address;
    private int code;
    private int firstControlWord;
    private boolean controlPending;
    private int readBuffer;

    /* Timing / interrupt state */
    private int currentLine;
    private int vBlankLine = VBLANK_LINE_V28;
    private int hCounter;
    private boolean hInterruptPending;
    private boolean vInterruptPending;
    private boolean externalInterruptPending;
    private boolean vBlank;
    private boolean hBlank;
    private boolean pal;
    private boolean dmaBusy;

    /* Status register bits */
    private boolean spriteOverflow;
    private boolean spriteCollision;

    /* DMA fill pending flag */
    private boolean dmaFillPending;

    /* Sprite dot overflow tracking for H=0 masking */
    private boolean dotOverflowOnPrevLine;

    /* ══════════════════════════════════════════════════════════════
    CONSTRUCTOR / RESET
    ══════════════════════════════════════════════════════════════ */

    public GenesisVDP() {
        super("Genesis VDP");
        reset();
    }

    @Override
    public void reset() {
        Arrays.fill(vram, (byte) 0);
        Arrays.fill(spriteCache, (byte) 0);
        Arrays.fill(cram, 0);
        Arrays.fill(vsram, 0);
        Arrays.fill(regs, 0);
        Arrays.fill(palette, 0xFF000000);
        Arrays.fill(shadowPalette, 0xFF000000);
        Arrays.fill(highlightPalette, 0xFF000000);
        clearLineBuffers();

        regs[0] = 0x04;
        regs[1] = 0x04;
        regs[2] = 0x30;
        regs[3] = 0x3C;
        regs[4] = 0x07;
        regs[5] = 0x6C;
        regs[7] = 0x00;
        regs[10] = 0xFF;
        regs[12] = 0x81;
        regs[15] = 0x02;
        regs[16] = 0x01;

        address = 0;
        code = 0;
        firstControlWord = 0;
        controlPending = false;
        readBuffer = 0;

        currentLine = 0;
        vBlankLine = VBLANK_LINE_V28;
        hCounter = regs[10] & 0xFF;
        hInterruptPending = false;
        vInterruptPending = false;
        externalInterruptPending = false;
        vBlank = true;
        hBlank = false;
        dmaBusy = false;
        spriteOverflow = false;
        spriteCollision = false;
        dmaFillPending = false;
        dotOverflowOnPrevLine = false;

        clearPixels();
    }

    private void clearLineBuffers() {
        Arrays.fill(lineScrollAColor, 0);
        Arrays.fill(lineScrollAPriority, 0);
        Arrays.fill(lineScrollBColor, 0);
        Arrays.fill(lineScrollBPriority, 0);
        Arrays.fill(lineSprColor, 0);
        Arrays.fill(lineSprPriority, 0);
        Arrays.fill(lineSprPresent, false);
    }

    /* ══════════════════════════════════════════════════════════════
    CONFIGURATION
    ══════════════════════════════════════════════════════════════ */

    public void setPAL(boolean value) {
        pal = value;
    }

    public void setMemory(GenesisMemory value) {
        memory = value;
    }

    public Dimension getDisplaySize(boolean large) {
        return isH40() ? DISPLAY_SIZE_H40 : DISPLAY_SIZE_H32;
    }

    /* ══════════════════════════════════════════════════════════════
    INTERRUPT INTERFACE
    ══════════════════════════════════════════════════════════════ */

    public int getBackdropColor() {
        int index = regs[7] & 0x3F;
        if (index < palette.length) {
            return palette[index];
        }
        return 0xFF000000;
    }

    /** Returns the backdrop CRAM index (palette << 4 | color). */
    private int backdropCramIndex() {
        return regs[7] & 0x3F;
    }

    public boolean isVInterruptPending() {
        return vInterruptPending && isVInterruptEnabled();
    }

    public boolean isHInterruptPending() {
        return hInterruptPending && isHInterruptEnabled();
    }

    public boolean isExternalInterruptPending() {
        return externalInterruptPending && isExternalInterruptEnabled();
    }

    public void clearVInterrupt() {
        vInterruptPending = false;
    }

    public void clearHInterrupt() {
        hInterruptPending = false;
    }

    public void clearExternalInterrupt() {
        externalInterruptPending = false;
    }

    public void triggerExternalInterrupt() {
        externalInterruptPending = true;
    }

    /* ══════════════════════════════════════════════════════════════
    FRAME / SCANLINE LIFECYCLE
    ══════════════════════════════════════════════════════════════ */

    public void beginFrame() {
        currentLine = 0;
        vBlank = false;
        hBlank = false;
        vBlankLine = isV30() ? VBLANK_LINE_V30 : VBLANK_LINE_V28;
        hCounter = regs[10] & 0xFF;
        spriteOverflow = false;
        spriteCollision = false;
    }

    public void renderLine(int line) {
        currentLine = line;
        hBlank = false;

        if (line == vBlankLine) {
            vBlank = true;
            vInterruptPending = true;
        }

        if (line < 0 || line >= vBlankLine) {
            clockHCounter(line);
            hBlank = true;
            return;
        }

        if (pixels == null) {
            clockHCounter(line);
            hBlank = true;
            return;
        }

        if (!isDisplayEnabled()) {
            fillLine(line, getBackdropColor());
            clockHCounter(line);
            hBlank = true;
            return;
        }

        int activeWidth = isH40() ? 320 : 256;
        int xOffset = isH40() ? 0 : 32; // center H32 in 320px buffer

        /* Clear per-plane line buffers */
        Arrays.fill(lineScrollAColor, 0);
        Arrays.fill(lineScrollAPriority, 0);
        Arrays.fill(lineScrollBColor, 0);
        Arrays.fill(lineScrollBPriority, 0);
        Arrays.fill(lineSprColor, 0);
        Arrays.fill(lineSprPriority, 0);
        Arrays.fill(lineSprPresent, false);

        /* 1) Render Scroll B into its own buffer */
        renderPlaneToBuffer(
                line, activeWidth, xOffset, false, lineScrollBColor, lineScrollBPriority);

        /* 2) Render Scroll A / Window into its own buffer */
        renderPlaneAWithWindow(line, activeWidth, xOffset, lineScrollAColor, lineScrollAPriority);

        /* 3) Build sprite line buffer */
        buildSpriteLineBuffer(line, activeWidth, xOffset);

        /* 4) Final compositing */
        compositeLine(line, activeWidth, xOffset);

        clockHCounter(line);
        hBlank = true;
    }

    public void endFrame() {
        vBlank = true;
    }

    public boolean isZ80InterruptLineAsserted() {
        return currentLine == vBlankLine;
    }

    /* ══════════════════════════════════════════════════════════════
       COMPOSITING
       ══════════════════════════════════════════════════════════════

       Genesis priority (lowest to highest):
       1. Backdrop
       2. Low-priority Scroll B
       3. Low-priority Scroll A / Window
       4. Low-priority Sprites
       5. High-priority Scroll B
       6. High-priority Scroll A / Window
       7. High-priority Sprites

       Shadow/Highlight rules:
       - If S/H enabled and both BG priority bits are 0 → default shadow
       - High-priority BG → normal
       - Sprite palette 3 color 14 → highlight operator (transparent, brightens BG)
       - Sprite palette 3 color 15 → shadow operator (transparent, darkens BG)
       - High-priority sprite or sprite color id 14 → always normal brightness
    */

    private void compositeLine(int line, int activeWidth, int xOffset) {
        int offset = line * DISPLAY_WIDTH;
        if (offset + DISPLAY_WIDTH > pixels.length) return;

        boolean shMode = isShadowHighlightEnabled();
        int backdrop = backdropCramIndex();

        /* Fill entire line with backdrop first (handles H32 borders) */
        int bdColor = palette[backdrop];
        if (shMode) {
            bdColor = shadowPalette[backdrop]; // backdrop defaults to shadow in S/H mode
        }
        Arrays.fill(
                pixels,
                offset,
                offset + DISPLAY_WIDTH,
                shMode ? shadowPalette[backdrop] : palette[backdrop]);

        /* Composite only the active area */
        for (int x = 0; x < activeWidth; x++) {
            int dst = xOffset + x;
            if (dst < 0 || dst >= DISPLAY_WIDTH) continue;

            int scrollAColor = lineScrollAColor[dst];
            int scrollAPri = lineScrollAPriority[dst];
            int scrollBColor = lineScrollBColor[dst];
            int scrollBPri = lineScrollBPriority[dst];
            boolean hasSpr = lineSprPresent[dst];
            int sprColor = lineSprColor[dst];
            int sprPri = lineSprPriority[dst];

            /* Extract color IDs (low 4 bits) for transparency check */
            int scrollAColorId = scrollAColor & 0x0F;
            int scrollBColorId = scrollBColor & 0x0F;
            int sprColorId = sprColor & 0x0F;

            if (!shMode) {
                /* ── Standard compositing ── */
                int finalColor = backdrop;

                /* Layer from back to front:
                Low B → Low A → Low Sprite → High B → High A → High Sprite */

                // Low priority Scroll B
                if (scrollBPri == 0 && scrollBColorId != 0) {
                    finalColor = scrollBColor & 0x3F;
                }
                // Low priority Scroll A
                if (scrollAPri == 0 && scrollAColorId != 0) {
                    finalColor = scrollAColor & 0x3F;
                }
                // Low priority Sprite
                if (hasSpr && sprPri == 0 && sprColorId != 0) {
                    finalColor = sprColor & 0x3F;
                }
                // High priority Scroll B
                if (scrollBPri == 1 && scrollBColorId != 0) {
                    finalColor = scrollBColor & 0x3F;
                }
                // High priority Scroll A
                if (scrollAPri == 1 && scrollAColorId != 0) {
                    finalColor = scrollAColor & 0x3F;
                }
                // High priority Sprite
                if (hasSpr && sprPri == 1 && sprColorId != 0) {
                    finalColor = sprColor & 0x3F;
                }

                pixels[offset + dst] = palette[finalColor];

            } else {
                /* ── Shadow/Highlight compositing ── */

                /* Determine base color modifier:
                 * If both Scroll A and Scroll B priority bits are 0, default to shadow */
                int modifier = 0; // 0=shadow, 1=normal, 2=highlight

                boolean anyBGHigh =
                        (scrollAPri == 1 && scrollAColorId != 0)
                                || (scrollBPri == 1 && scrollBColorId != 0);
                if (anyBGHigh) {
                    modifier = 1; // normal
                }

                /* Determine which pixel is frontmost using same priority order */
                int finalColor = backdrop;
                boolean finalIsSprite = false;
                int finalSprColorId = 0;
                boolean finalSprPri = false;

                // Apply same layering as standard mode
                // Low B
                if (scrollBPri == 0 && scrollBColorId != 0) {
                    finalColor = scrollBColor & 0x3F;
                    finalIsSprite = false;
                }
                // Low A
                if (scrollAPri == 0 && scrollAColorId != 0) {
                    finalColor = scrollAColor & 0x3F;
                    finalIsSprite = false;
                }
                // Low Sprite
                if (hasSpr && sprPri == 0 && sprColorId != 0) {
                    /* Check for shadow/highlight operators */
                    int sprPalette = (sprColor >> 4) & 0x03;
                    if (sprPalette == 3 && sprColorId == 14) {
                        /* Highlight operator: sprite is transparent, modify underlying */
                        modifier = addModifier(modifier, 2);
                    } else if (sprPalette == 3 && sprColorId == 15) {
                        /* Shadow operator: sprite is transparent, darken underlying */
                        modifier = 0; // shadow
                    } else {
                        finalColor = sprColor & 0x3F;
                        finalIsSprite = true;
                        finalSprColorId = sprColorId;
                        finalSprPri = false;
                    }
                }
                // High B
                if (scrollBPri == 1 && scrollBColorId != 0) {
                    finalColor = scrollBColor & 0x3F;
                    finalIsSprite = false;
                }
                // High A
                if (scrollAPri == 1 && scrollAColorId != 0) {
                    finalColor = scrollAColor & 0x3F;
                    finalIsSprite = false;
                }
                // High Sprite
                if (hasSpr && sprPri == 1 && sprColorId != 0) {
                    int sprPalette = (sprColor >> 4) & 0x03;
                    if (sprPalette == 3 && sprColorId == 14) {
                        modifier = addModifier(modifier, 2);
                    } else if (sprPalette == 3 && sprColorId == 15) {
                        modifier = 0;
                    } else {
                        finalColor = sprColor & 0x3F;
                        finalIsSprite = true;
                        finalSprColorId = sprColorId;
                        finalSprPri = true;
                    }
                }

                /* Sprites with color id 14 or with priority bit set are always normal */
                if (finalIsSprite && (finalSprColorId == 14 || finalSprPri)) {
                    modifier = 1; // normal
                }

                /* If no BG priority bits were set and the final pixel is not a special sprite,
                 * and modifier hasn't been explicitly changed, default to shadow */
                if (!anyBGHigh && !finalIsSprite && modifier == 1) {
                    modifier = 0;
                }

                switch (modifier) {
                    case 0:
                        pixels[offset + dst] = shadowPalette[finalColor];
                        break;
                    case 2:
                        pixels[offset + dst] = highlightPalette[finalColor];
                        break;
                    default:
                        pixels[offset + dst] = palette[finalColor];
                        break;
                }
            }
        }
    }

    /**
     * Combine two S/H modifiers: shadow + highlight = normal, etc. 0=shadow, 1=normal, 2=highlight
     */
    private static int addModifier(int a, int b) {
        // shadow(0)+highlight(2) = normal(1)
        // highlight(2)+highlight(2) = highlight(2)
        // shadow(0)+shadow(0) = shadow(0)
        // normal(1)+shadow(0) = shadow(0)
        // normal(1)+highlight(2) = highlight(2)
        if (a == 1 && b == 1) return 1;
        if ((a == 0 && b == 2) || (a == 2 && b == 0)) return 1; // cancel out
        if (a == 0 && b == 0) return 0;
        if (a == 2 && b == 2) return 2;
        if (b == 0) return 0;
        if (b == 2) return 2;
        return a;
    }

    /* ══════════════════════════════════════════════════════════════
    DATA PORT
    ══════════════════════════════════════════════════════════════ */

    public int readData() {
        boardRegisters.transfer(1);
        controlPending = false;
        dmaFillPending = false;

        int value = readBuffer;

        switch (code & 0x0F) {
            case 0x00: // VRAM read
                readBuffer = readVRAMWord(address);
                break;
            case 0x04: // VSRAM read
                readBuffer = readVSRAM(address);
                value = readBuffer;
                break;
            case 0x08: // CRAM read
                readBuffer = readCRAM(address);
                value = readBuffer;
                break;
            default:
                break;
        }

        incrementAddress();
        return value & 0xFFFF;
    }

    public void writeData(int value) {
        boardRegisters.transfer(-1);
        value &= 0xFFFF;
        controlPending = false;

        if (dmaFillPending) {
            dmaFillPending = false;
            doDmaFill(value);
            return;
        }

        switch (code & 0x0F) {
            case 0x01: // VRAM write
                writeVRAMWord(address, value);
                break;
            case 0x03: // CRAM write
                writeCRAM(address, value);
                break;
            case 0x05: // VSRAM write
                writeVSRAM(address, value);
                break;
            default:
                break;
        }
        incrementAddress();
    }

    /* ══════════════════════════════════════════════════════════════
    CONTROL PORT
    ══════════════════════════════════════════════════════════════ */

    public int readControl() {
        boardRegisters.transfer(1);
        int status = 0x0000;
        status |= 0x0200; // FIFO empty
        // FIFO full bit (0x0100) always 0 for simplicity

        if (vInterruptPending) status |= 0x0080;
        if (spriteOverflow) status |= 0x0040;
        if (spriteCollision) status |= 0x0020;
        if (beamLineSource == null ? vBlank : (beamLine() >= vBlankLine || !isDisplayEnabled()))
            status |= 0x0008;
        if (beamHBlank()) status |= 0x0004;
        if (dmaBusy) status |= 0x0002;
        if (pal) status |= 0x0001;

        controlPending = false;
        dmaFillPending = false;
        // Collision and overflow flags are cleared after read
        spriteCollision = false;
        spriteOverflow = false;

        return status & 0xFFFF;
    }

    public void writeControl(int value) {
        boardRegisters.transfer(-1);
        value &= 0xFFFF;

        if (!controlPending) {
            firstControlWord = value;
            address = (address & 0x1C000) | (value & 0x3FFF);
            code = (code & 0x3C) | ((value >>> 14) & 0x03);

            if ((value & 0xC000) == 0x8000) {
                int reg = (value >> 8) & 0x1F;
                int data = value & 0xFF;
                writeRegister(reg, data);
                controlPending = false;
                dmaFillPending = false;
                return;
            }

            controlPending = true;
        } else {
            address = (address & 0x3FFF) | ((value & 0x0007) << 14);
            code = (code & 0x03) | ((value >>> 2) & 0x3C);
            controlPending = false;

            /* If this is a VRAM read setup, pre-fetch into read buffer */
            if ((code & 0x0F) == 0x00) {
                readBuffer = readVRAMWord(address);
                incrementAddress();
            }

            /* Trigger DMA if enabled */
            if (isDmaEnabled() && (code & 0x20) != 0) {
                doDma();
            }
        }
    }

    public int readHVCounter() {
        boardRegisters.transfer(1);
        int v = beamLine();
        if (pal) {
            int overflow = isV30() ? 0x10A : 0x102;
            if (v > overflow) v -= LINES_PER_FRAME_PAL;
        } else if (v > 0xEA) {
            v -= LINES_PER_FRAME_NTSC;
        }
        int h = beamMasterClockSource == null ? (hBlank ? 0xE8 : 0x40) : horizontalCounter();
        return ((v & 255) << 8) | h;
    }

    /* ══════════════════════════════════════════════════════════════
    COMMAND WORD / REGISTER HELPERS
    ══════════════════════════════════════════════════════════════ */

    private void writeRegister(int reg, int value) {
        if (reg >= NUM_REGS) return;
        regs[reg] = value & 0xFF;

        switch (reg) {
            case 1:
                vBlankLine = isV30() ? VBLANK_LINE_V30 : VBLANK_LINE_V28;
                break;
            default:
                break;
        }
    }

    private void incrementAddress() {
        address = (address + (regs[15] & 0xFF)) & 0x1FFFF;
    }

    /* ══════════════════════════════════════════════════════════════
    VRAM / CRAM / VSRAM ACCESS
    ══════════════════════════════════════════════════════════════ */

    private void writeVRAMWord(int addr, int value) {
        int a = addr & 0xFFFE;
        if ((addr & 1) != 0) {
            /* Odd address: bytes are swapped */
            writeVRAMByte(a, value & 0xFF);
            writeVRAMByte(a | 1, (value >>> 8) & 0xFF);
        } else {
            writeVRAMByte(a, (value >>> 8) & 0xFF);
            writeVRAMByte(a | 1, value & 0xFF);
        }
    }

    private int readVRAMWord(int addr) {
        int a = addr & 0xFFFE;
        return ((vram[a] & 0xFF) << 8) | (vram[a | 1] & 0xFF);
    }

    private void writeVRAMByte(int addr, int value) {
        int a = addr & 0xFFFF;
        vram[a] = (byte) value;
        int baseMask = isH40() ? 0xFC00 : 0xFE00;
        int cacheMask = isH40() ? 0x03FF : 0x01FF;
        if ((a & baseMask) == spriteTableBase()) spriteCache[a & cacheMask] = (byte) value;
    }

    private void writeCRAM(int addr, int value) {
        int index = (addr >> 1) & (CRAM_SIZE - 1);
        cram[index] = value & 0x0EEE;
        palette[index] = cramToArgb(cram[index]);
        shadowPalette[index] = darken(palette[index]);
        highlightPalette[index] = brighten(palette[index]);
    }

    private int readCRAM(int addr) {
        int index = (addr >> 1) & (CRAM_SIZE - 1);
        return cram[index] & 0x0EEE;
    }

    private void writeVSRAM(int addr, int value) {
        int index = (addr >> 1) & 0x3F;
        if (index < VSRAM_SIZE) {
            vsram[index] = value & 0x07FF;
        }
    }

    private int readVSRAM(int addr) {
        int index = (addr >> 1) & 0x3F;
        if (index < VSRAM_SIZE) {
            return vsram[index] & 0x07FF;
        }
        return 0;
    }

    private static int cramToArgb(int value) {
        int r = (value >> 1) & 0x07;
        int g = (value >> 5) & 0x07;
        int b = (value >> 9) & 0x07;
        r = (r << 5) | (r << 2) | (r >>> 1);
        g = (g << 5) | (g << 2) | (g >>> 1);
        b = (b << 5) | (b << 2) | (b >>> 1);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /* ══════════════════════════════════════════════════════════════
    DMA
    ══════════════════════════════════════════════════════════════ */

    private void doDma() {
        int mode = dmaMode();

        switch (mode) {
            case 0: // 68k → VDP (DMD1=0, DMD0=0)
            case 1: // 68k → VDP (DMD1=0, DMD0=1 → bit 23 set in source)
                doDmaMemoryToVdp();
                break;
            case 2: // VRAM fill
                dmaFillPending = true;
                break;
            case 3: // VRAM copy
                doDmaCopy();
                break;
        }
    }

    private void doDmaMemoryToVdp() {
        if (memory == null) {
            code &= ~0x20;
            dmaBusy = false;
            return;
        }

        dmaBusy = true;
        int length = dmaLength();
        int source = dmaSourceAddress();
        int inc = regs[15] & 0xFF;

        for (int i = 0; i < length; i++) {
            int value = memory.readWordForVDPDMA(source);

            switch (code & 0x0F) {
                case 0x01:
                    writeVRAMWord(address, value);
                    break;
                case 0x03:
                    writeCRAM(address, value);
                    break;
                case 0x05:
                    writeVSRAM(address, value);
                    break;
                default:
                    break;
            }

            // The DMA counter is 16 bits in words; the 128 KB source bank is fixed.
            source = (source & 0xFE0000) | ((source + 2) & 0x01FFFF);
            address = (address + inc) & 0x1FFFF;
        }

        /* Update source address registers */
        int newSource = source >>> 1;
        regs[21] = newSource & 0xFF;
        regs[22] = (newSource >>> 8) & 0xFF;
        regs[23] = (regs[23] & 0xC0) | ((newSource >>> 16) & 0x3F);

        updateDmaLengthRegisters();
        code &= ~0x20;
        dmaBusy = false;
    }

    private void doDmaFill(int value) {
        dmaBusy = true;
        int length = dmaLength();
        int fillByte = (value >>> 8) & 0xFF;
        int inc = regs[15] & 0xFF;

        /* First write is a normal word write at current address */
        switch (code & 0x0F) {
            case 0x01:
                writeVRAMWord(address, value);
                break;
            case 0x03:
                writeCRAM(address, value);
                break;
            case 0x05:
                writeVSRAM(address, value);
                break;
            default:
                break;
        }
        address = (address + inc) & 0x1FFFF;

        /* Subsequent writes fill with the high byte */
        // The triggering CPU word is separate from the programmed DMA count.
        for (int i = 0; i < length; i++) {
            switch (code & 0x0F) {
                case 0x01:
                    /* VRAM fill writes the fill byte to addr ^ 1 */
                    writeVRAMByte(address ^ 1, fillByte);
                    break;
                case 0x03:
                    writeCRAM(address, value);
                    break;
                case 0x05:
                    writeVSRAM(address, value);
                    break;
                default:
                    break;
            }
            address = (address + inc) & 0x1FFFF;
        }

        updateDmaLengthRegisters();
        code &= ~0x20;
        dmaBusy = false;
    }

    private void doDmaCopy() {
        dmaBusy = true;
        int length = dmaLength();
        int source = (regs[21] & 0xFF) | ((regs[22] & 0xFF) << 8);
        int inc = regs[15] & 0xFF;

        for (int i = 0; i < length; i++) {
            writeVRAMByte(address, vram[source & 0xFFFF] & 255);
            source = (source + 1) & 0xFFFF;
            address = (address + inc) & 0x1FFFF;
        }

        regs[21] = source & 0xFF;
        regs[22] = (source >>> 8) & 0xFF;

        updateDmaLengthRegisters();
        code &= ~0x20;
        dmaBusy = false;
    }

    private void updateDmaLengthRegisters() {
        regs[19] = 0;
        regs[20] = 0;
    }

    private boolean isDmaEnabled() {
        return (regs[1] & 0x10) != 0;
    }

    private int dmaMode() {
        return (regs[23] >>> 6) & 0x03;
    }

    private int dmaLength() {
        int length = ((regs[20] & 0xFF) << 8) | (regs[19] & 0xFF);
        return (length == 0) ? 0x10000 : length;
    }

    private int dmaSourceAddress() {
        int addr = ((regs[21] & 0xFF) << 1) | ((regs[22] & 0xFF) << 9) | ((regs[23] & 0x3F) << 17);
        /* If DMD0 (bit 6 of reg 23) is set and DMD1 is 0, set bit 23 */
        if ((regs[23] & 0xC0) == 0x40) {
            addr |= (1 << 23);
        }
        return addr & 0x00FFFFFF;
    }

    /* ══════════════════════════════════════════════════════════════
    RENDERING — SCROLL PLANE (Plane B or standalone Plane A)
    ══════════════════════════════════════════════════════════════ */

    /**
     * Renders a scroll plane (A or B) into the given color/priority buffers. Both priority levels
     * are rendered in a single pass.
     */
    private void renderPlaneToBuffer(
            int line,
            int activeWidth,
            int xOffset,
            boolean isPlaneA,
            int[] colorBuf,
            int[] priBuf) {
        int tableBase = isPlaneA ? planeATableBase() : planeBTableBase();
        int widthCells = planeWidthCells();
        int heightCells = planeHeightCells();
        int widthPixels = widthCells * 8;
        int heightPixels = heightCells * 8;

        int hScroll = getHScroll(line, isPlaneA);

        /* V-scroll mode */
        boolean vscrollPerColumn = (regs[11] & 0x04) != 0;
        int fullVScroll = 0;
        if (!vscrollPerColumn) {
            fullVScroll = vsram[isPlaneA ? 0 : 1] & 0x03FF;
        }

        for (int x = 0; x < activeWidth; x++) {
            int dst = xOffset + x;
            if (dst < 0 || dst >= DISPLAY_WIDTH) continue;

            /*
             * H-scroll: the value in the H-scroll table is subtracted from the
             * screen position to get the source position in the plane.
             * Genesis stores scroll as a 10-bit value; scrolling LEFT increases
             * the value, which means source = pixel + scroll.
             * However, the hardware actually computes it as: source = pixel - scroll
             * with 10-bit wrapping, which is equivalent to source = pixel + (-scroll).
             *
             * The reference emulator reads h_scroll_a and uses it as:
             *   column_scrolled_pixel = (16 * h_column) - coarse_h_scroll
             * This means the scroll value is SUBTRACTED. So a positive scroll value
             * moves the viewport to the RIGHT (plane moves LEFT).
             */
            int sourceX = (x - hScroll) % widthPixels;
            if (sourceX < 0) sourceX += widthPixels;

            /* V-scroll */
            int vScroll;
            if (vscrollPerColumn) {
                int column = x >>> 4; // per 2-cell (16px) column
                int vsIndex = (column * 2) + (isPlaneA ? 0 : 1);
                vScroll = (vsIndex < VSRAM_SIZE) ? (vsram[vsIndex] & 0x03FF) : 0;
            } else {
                vScroll = fullVScroll;
            }
            int sourceY = (line + vScroll) % heightPixels;
            if (sourceY < 0) sourceY += heightPixels;

            int cellX = sourceX >>> 3;
            int cellY = sourceY >>> 3;

            /* Nametable address with 8KB wrapping */
            int ntRelAddr = ((cellY * widthCells + cellX) << 1) & 0x1FFF;
            int entryAddr = tableBase + ntRelAddr;
            int entry = readVRAMWord(entryAddr);

            boolean priority = (entry & 0x8000) != 0;

            int tilePixelX = sourceX & 7;
            int tilePixelY = sourceY & 7;
            if ((entry & 0x0800) != 0) tilePixelX = 7 - tilePixelX; // H-flip
            if ((entry & 0x1000) != 0) tilePixelY = 7 - tilePixelY; // V-flip

            int tileIndex = entry & 0x07FF;
            int color = rawTilePixel(tileIndex, tilePixelX, tilePixelY);
            if (color != 0) {
                int palLine = (entry >>> 13) & 0x03;
                colorBuf[dst] = (palLine << 4) | color;
                priBuf[dst] = priority ? 1 : 0;
            }
        }
    }

    /* ══════════════════════════════════════════════════════════════
    RENDERING — PLANE A WITH WINDOW
    ══════════════════════════════════════════════════════════════ */

    private void renderPlaneAWithWindow(
            int line, int activeWidth, int xOffset, int[] colorBuf, int[] priBuf) {
        /* Window position registers */
        int windowHPos = regs[17] & 0x1F;
        boolean windowRight = (regs[17] & 0x80) != 0;
        int windowVPos = regs[18] & 0x1F;
        boolean windowDown = (regs[18] & 0x80) != 0;

        /* Window H boundary in pixels (2-cell units) */
        int windowHPixel = windowHPos << 4;
        int cellLine = line >>> 3;

        /* Does the window cover this entire line vertically? */
        boolean windowCoversVertically;
        if (windowDown) {
            windowCoversVertically = cellLine >= windowVPos;
        } else {
            windowCoversVertically = cellLine < windowVPos;
        }

        /* Plane A scroll parameters */
        int planeABase = planeATableBase();
        int widthCells = planeWidthCells();
        int heightCells = planeHeightCells();
        int widthPixels = widthCells * 8;
        int heightPixels = heightCells * 8;
        int hScroll = getHScroll(line, true);
        boolean vscrollPerColumn = (regs[11] & 0x04) != 0;
        int fullVScroll = 0;
        if (!vscrollPerColumn) {
            fullVScroll = vsram[0] & 0x03FF;
        }

        /* Window nametable parameters */
        int windowBase = windowTableBase();
        int windowWidthCells = isH40() ? 64 : 32;

        for (int x = 0; x < activeWidth; x++) {
            int dst = xOffset + x;
            if (dst < 0 || dst >= DISPLAY_WIDTH) continue;

            boolean useWindow;
            if (windowCoversVertically) {
                useWindow = true;
            } else {
                if (windowHPos == 0) {
                    useWindow = false;
                } else if (windowRight) {
                    useWindow = x >= windowHPixel;
                } else {
                    useWindow = x < windowHPixel;
                }
            }

            if (useWindow) {
                /* ---- Window pixel ---- */
                int cellX = x >>> 3;
                int cellY = line >>> 3;
                int tilePixelX = x & 7;
                int tilePixelY = line & 7;

                int entryAddr = windowBase + ((cellY * windowWidthCells + cellX) << 1);
                int entry = readVRAMWord(entryAddr);

                boolean priority = (entry & 0x8000) != 0;

                int px = tilePixelX;
                int py = tilePixelY;
                if ((entry & 0x0800) != 0) px = 7 - px;
                if ((entry & 0x1000) != 0) py = 7 - py;

                int color = rawTilePixel(entry & 0x07FF, px, py);
                if (color != 0) {
                    int palLine = (entry >>> 13) & 0x03;
                    colorBuf[dst] = (palLine << 4) | color;
                    priBuf[dst] = priority ? 1 : 0;
                }
            } else {
                /* ---- Plane A pixel ---- */
                int sourceX = (x - hScroll) % widthPixels;
                if (sourceX < 0) sourceX += widthPixels;

                int vScroll;
                if (vscrollPerColumn) {
                    int column = x >>> 4;
                    int vsIndex = column * 2;
                    vScroll = (vsIndex < VSRAM_SIZE) ? (vsram[vsIndex] & 0x03FF) : 0;
                } else {
                    vScroll = fullVScroll;
                }
                int sourceY = (line + vScroll) % heightPixels;
                if (sourceY < 0) sourceY += heightPixels;

                int cellX = sourceX >>> 3;
                int cellY = sourceY >>> 3;

                /* 8KB nametable wrapping */
                int ntRelAddr = ((cellY * widthCells + cellX) << 1) & 0x1FFF;
                int entryAddr = planeABase + ntRelAddr;
                int entry = readVRAMWord(entryAddr);

                boolean priority = (entry & 0x8000) != 0;

                int tilePixelX = sourceX & 7;
                int tilePixelY = sourceY & 7;
                if ((entry & 0x0800) != 0) tilePixelX = 7 - tilePixelX;
                if ((entry & 0x1000) != 0) tilePixelY = 7 - tilePixelY;

                int color = rawTilePixel(entry & 0x07FF, tilePixelX, tilePixelY);
                if (color != 0) {
                    int palLine = (entry >>> 13) & 0x03;
                    colorBuf[dst] = (palLine << 4) | color;
                    priBuf[dst] = priority ? 1 : 0;
                }
            }
        }
    }

    /* ══════════════════════════════════════════════════════════════
    RENDERING — SPRITES
    ══════════════════════════════════════════════════════════════ */

    private void buildSpriteLineBuffer(int line, int activeWidth, int xOffset) {
        Arrays.fill(lineSprColor, 0);
        Arrays.fill(lineSprPriority, 0);
        Arrays.fill(lineSprPresent, false);

        int sat = spriteTableBase();
        int maxSprites = isH40() ? 80 : 64;
        int maxPerLine = isH40() ? 20 : 16;
        int maxDotsPerLine = isH40() ? 320 : 256;
        int spritesOnLine = 0;
        int dotsOnLine = 0;
        int index = 0;
        boolean dotOverflow = false;

        /* H=0 masking: there must be a non-zero-X sprite seen first,
         * OR dot overflow occurred on the previous line */
        boolean foundNonZero = dotOverflowOnPrevLine;
        boolean maskActive = false;

        for (int visited = 0; visited < maxSprites; visited++) {
            int base = sat + (index * 8);

            int cached = index * 8;
            int rawY = ((spriteCache[cached] & 255) << 8) | (spriteCache[cached + 1] & 255);
            int sizeLink = ((spriteCache[cached + 2] & 255) << 8) | (spriteCache[cached + 3] & 255);
            int attr = readVRAMWord(base + 4);
            int rawX = readVRAMWord(base + 6) & 0x03FF;

            int hSize = ((sizeLink >>> 10) & 0x03) + 1;
            int vSize = ((sizeLink >>> 8) & 0x03) + 1;
            int link = sizeLink & 0x7F;

            /* Sprite Y position: subtract 128 (display origin) */
            int spriteY = (rawY & 0x1FF) - 128;
            int spriteX = rawX - 128;
            int height = vSize * 8;

            if (line >= spriteY && line < spriteY + height) {
                spritesOnLine++;

                if (spritesOnLine > maxPerLine) {
                    spriteOverflow = true;
                    break;
                }

                /* H=0 masking check */
                if (rawX == 0 && foundNonZero) {
                    maskActive = true;
                } else if (rawX != 0) {
                    foundNonZero = true;
                }

                if (!maskActive) {
                    dotsOnLine =
                            drawSpriteToLineBuffer(
                                    line,
                                    spriteX + xOffset,
                                    spriteY,
                                    hSize,
                                    vSize,
                                    attr,
                                    dotsOnLine,
                                    maxDotsPerLine);
                }

                if (dotsOnLine >= maxDotsPerLine) {
                    spriteOverflow = true;
                    dotOverflow = true;
                    break;
                }

                if (maskActive) {
                    break;
                }
            }

            if (link == 0 || link >= maxSprites) {
                break;
            }
            index = link;
        }

        dotOverflowOnPrevLine = dotOverflow;
    }

    private int drawSpriteToLineBuffer(
            int line, int x, int y, int hCells, int vCells, int attr, int dotsUsed, int maxDots) {
        int localY = line - y;
        boolean vFlip = (attr & 0x1000) != 0;
        boolean hFlip = (attr & 0x0800) != 0;
        int baseTile = attr & 0x07FF;
        int palIndex = (attr >>> 13) & 0x03;
        boolean priority = (attr & 0x8000) != 0;

        int tileRow = localY >>> 3;
        int pixelY = localY & 7;
        if (vFlip) {
            tileRow = vCells - 1 - tileRow;
            pixelY = 7 - pixelY;
        }

        for (int cell = 0; cell < hCells; cell++) {
            int tileCol = hFlip ? (hCells - 1 - cell) : cell;
            /* Column-major tile arrangement:
             * tileIndex = baseTile + (column * vCells) + row */
            int tileIndex = baseTile + (tileCol * vCells) + tileRow;

            for (int px = 0; px < 8; px++) {
                dotsUsed++;
                if (dotsUsed > maxDots) {
                    return dotsUsed;
                }

                int pixelX = hFlip ? (7 - px) : px;
                int color = rawTilePixel(tileIndex, pixelX, pixelY);

                int dstX = x + (cell * 8) + px;
                if (dstX < 0 || dstX >= DISPLAY_WIDTH) {
                    continue;
                }

                if (color == 0) {
                    /* Transparent pixel: still record palette info for S/H operator detection
                     * but only if no sprite pixel is already present */
                    if (!lineSprPresent[dstX]) {
                        lineSprColor[dstX] = (palIndex << 4) | color;
                        lineSprPriority[dstX] = priority ? 1 : 0;
                        // Don't set lineSprPresent — pixel is transparent
                    }
                    continue;
                }

                /* Sprite collision: two non-transparent sprite pixels at same position */
                if (lineSprPresent[dstX]) {
                    spriteCollision = true;
                    continue; // First sprite wins
                }

                lineSprColor[dstX] = (palIndex << 4) | color;
                lineSprPriority[dstX] = priority ? 1 : 0;
                lineSprPresent[dstX] = true;
            }
        }
        return dotsUsed;
    }

    /* ══════════════════════════════════════════════════════════════
    TILE PIXEL FETCH
    ══════════════════════════════════════════════════════════════ */

    /**
     * Reads a single 4bpp pixel from a tile in VRAM.
     *
     * @param tile 11-bit tile index
     * @param pixelX x within tile (0..7), already flipped if needed
     * @param pixelY y within tile (0..7), already flipped if needed
     * @return palette color index (0..15), 0 = transparent
     */
    private int rawTilePixel(int tile, int pixelX, int pixelY) {
        // Each tile = 32 bytes (8 rows × 4 bytes/row)
        // Each row = 4 bytes = 8 pixels × 4bpp
        int addr = ((tile * 32) + (pixelY * 4) + (pixelX >>> 1)) & 0xFFFF;
        int b = vram[addr] & 0xFF;
        return ((pixelX & 1) == 0) ? ((b >>> 4) & 0x0F) : (b & 0x0F);
    }

    /* ══════════════════════════════════════════════════════════════
    SCROLL
    ══════════════════════════════════════════════════════════════ */

    private int getHScroll(int line, boolean planeA) {
        int base = (regs[13] & 0x3F) << 10;
        int mode = regs[11] & 0x03;
        int offset;

        switch (mode) {
            case 0: // Full screen
                offset = planeA ? 0 : 2;
                break;
            case 1: // Invalid / prohibited: uses scanline & 0x07
                offset = ((line & 0x07) << 2) + (planeA ? 0 : 2);
                break;
            case 2: // Per cell (8-line blocks)
                offset = ((line & ~7) << 2) + (planeA ? 0 : 2);
                break;
            case 3: // Per line
                offset = (line << 2) + (planeA ? 0 : 2);
                break;
            default:
                offset = planeA ? 0 : 2;
                break;
        }

        int value = readVRAMWord(base + offset);
        return value & 0x03FF;
    }

    /* ══════════════════════════════════════════════════════════════
    TABLE BASE ADDRESSES
    ══════════════════════════════════════════════════════════════ */

    private int planeATableBase() {
        /* Register 2: bits 5-3 (in H40 mode bits 5-4, bit 3 ignored per some docs)
         * The reference uses: (value & 0x38) << 10
         * Bit 0 of the 3-bit field corresponds to A13, which is used in H32 but
         * some sources say it's always used. The reference masks with 0x38. */
        return (regs[2] & 0x38) << 10;
    }

    private int planeBTableBase() {
        return (regs[4] & 0x07) << 13;
    }

    private int windowTableBase() {
        if (isH40()) {
            /* In H40 mode, A11 is ignored (mask with 0xF000) */
            return (regs[3] & 0x3C) << 10;
        }
        return (regs[3] & 0x3E) << 10;
    }

    private int spriteTableBase() {
        if (isH40()) {
            /* In H40 mode, A9 is ignored */
            return (regs[5] & 0x7E) << 9;
        }
        return (regs[5] & 0x7F) << 9;
    }

    /* ══════════════════════════════════════════════════════════════
    PLANE SIZE
    ══════════════════════════════════════════════════════════════ */

    private int planeWidthCells() {
        switch (regs[16] & 0x03) {
            case 0:
                return 32;
            case 1:
                return 64;
            case 2:
                return 32; // Invalid → treated as 32
            case 3:
                return 128;
            default:
                return 32;
        }
    }

    private int planeHeightCells() {
        switch ((regs[16] >>> 4) & 0x03) {
            case 0:
                return 32;
            case 1:
                return 64;
            case 2:
                return 32; // Invalid → treated as 32
            case 3:
                return 128;
            default:
                return 32;
        }
    }

    /* ══════════════════════════════════════════════════════════════
    REGISTER FLAG HELPERS
    ══════════════════════════════════════════════════════════════ */

    private boolean isH40() {
        return (regs[12] & 0x81) != 0;
    }

    private boolean isV30() {
        return pal && (regs[1] & 0x08) != 0;
    }

    private boolean isDisplayEnabled() {
        return (regs[1] & 0x40) != 0;
    }

    private boolean isVInterruptEnabled() {
        return (regs[1] & 0x20) != 0;
    }

    private boolean isHInterruptEnabled() {
        return (regs[0] & 0x10) != 0;
    }

    private boolean isExternalInterruptEnabled() {
        return (regs[0] & 0x04) != 0;
    }

    private boolean isShadowHighlightEnabled() {
        return (regs[12] & 0x08) != 0;
    }

    /* ══════════════════════════════════════════════════════════════
       H-INTERRUPT COUNTER
       ══════════════════════════════════════════════════════════════

       The H interrupt counter counts down during active display lines
       AND during the line immediately after VBlank starts. During the
       rest of VBlank, the counter is reloaded every line.

       When the counter reaches 0, it is reloaded and H interrupt is
       flagged.
    */

    private void clockHCounter(int line) {
        /* Active display: counter counts down */
        if (line >= 0 && line < vBlankLine) {
            if (hCounter == 0) {
                hCounter = regs[10] & 0xFF;
                hInterruptPending = true;
            } else {
                hCounter = (hCounter - 1) & 0xFF;
            }
            return;
        }

        /* VBlank line (first line of VBlank): counter still counts */
        if (line == vBlankLine) {
            if (hCounter == 0) {
                hCounter = regs[10] & 0xFF;
                hInterruptPending = true;
            } else {
                hCounter = (hCounter - 1) & 0xFF;
            }
            return;
        }

        /* Rest of VBlank: reload counter every line */
        hCounter = regs[10] & 0xFF;
    }

    /* ══════════════════════════════════════════════════════════════
    SHADOW / HIGHLIGHT HELPERS
    ══════════════════════════════════════════════════════════════ */

    private static int darken(int argb) {
        int r = ((argb >>> 16) & 0xFF) >>> 1;
        int g = ((argb >>> 8) & 0xFF) >>> 1;
        int b = (argb & 0xFF) >>> 1;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int brighten(int argb) {
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        r = Math.min(255, r + (r >>> 1));
        g = Math.min(255, g + (g >>> 1));
        b = Math.min(255, b + (b >>> 1));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /* ══════════════════════════════════════════════════════════════
    UTILITY
    ══════════════════════════════════════════════════════════════ */

    private void fillLine(int line, int color) {
        if (pixels == null) return;
        int offset = line * DISPLAY_WIDTH;
        if (offset + DISPLAY_WIDTH <= pixels.length) {
            Arrays.fill(pixels, offset, offset + DISPLAY_WIDTH, color);
        }
    }

    private void clearPixels() {
        if (pixels != null) {
            Arrays.fill(pixels, 0xFF000000);
        }
    }

    /* ══════════════════════════════════════════════════════════════
    DIRECT STATE ACCESS (debugging / save states)
    ══════════════════════════════════════════════════════════════ */

    public byte[] getVRAM() {
        return vram;
    }

    public int[] getCRAM() {
        return cram;
    }

    public int[] getVSRAM() {
        return vsram;
    }

    public int getRegister(int reg) {
        if (reg >= 0 && reg < NUM_REGS) {
            return regs[reg];
        }
        return 0;
    }

    public int getCurrentLine() {
        return currentLine;
    }

    public boolean isVBlank() {
        return vBlank;
    }
}
