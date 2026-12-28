/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Optional F18A enhanced VDP, modelled after Old-Js99er's F18A core.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ti99;

import java.awt.Dimension;
import java.util.Arrays;

/** Optional F18A enhanced VDP, modelled after Old-Js99er's F18A core. */
public final class TI99F18A extends TI99VDP {
    private static final int MODE_GRAPHICS = 0;
    private static final int MODE_TEXT = 1;
    private static final int MODE_TEXT_80 = 2;
    private static final int MODE_BITMAP = 3;
    private static final int MODE_MULTICOLOR = 4;

    private static final int COLOR_NORMAL = 0;
    private static final int COLOR_ECM1 = 1;
    private static final int COLOR_ECM2 = 2;
    private static final int COLOR_ECM3 = 3;

    /* Old-Js99er palette 0, ECM palette 1, CGA palette 2, ECM palette 3. */
    private static final String[] PALETTE_12BIT = {
        "000", "000", "2C3", "5D6", "54F", "76F", "D54", "4EF",
        "F54", "F76", "DC3", "ED6", "2B2", "C5C", "CCC", "FFF",
        "000", "2C3", "000", "54F", "000", "D54", "000", "4EF",
        "000", "CCC", "000", "DC3", "000", "C5C", "000", "FFF",
        "000", "00A", "0A0", "0AA", "A00", "A0A", "A50", "AAA",
        "555", "55F", "5F5", "5FF", "F55", "F5F", "FF5", "FFF",
        "000", "555", "000", "00A", "000", "0A0", "000", "0AA",
        "000", "A00", "000", "A0A", "000", "A50", "000", "FFF"
    };
    private static final int[] F18A_PALETTE = makePalette();

    private static int[] makePalette() {
        int[] result = new int[PALETTE_12BIT.length];
        for (int i = 0; i < result.length; i++) {
            String c = PALETTE_12BIT[i];
            result[i] =
                    0xff000000
                            | (Character.digit(c.charAt(0), 16) * 17 << 16)
                            | (Character.digit(c.charAt(1), 16) * 17 << 8)
                            | (Character.digit(c.charAt(2), 16) * 17);
        }
        return result;
    }

    private boolean unlocked;
    private int statusSelect;
    private int paletteByte = -1;
    private int paletteIndex;
    private boolean paletteMode;
    private boolean paletteIncrement;
    final int[] colors = new int[64];

    private int addressIncrement;
    private boolean displayOn;
    private boolean interruptsOn;
    private int screenMode;
    private int colorTable;
    private int nameTable;
    private int patternTable;
    private int spriteAttributeTable;
    private int spritePatternTable;
    private int colorTableMask;
    private int patternTableMask;
    private int fgColor;
    private int bgColor;
    private int spriteSize;
    private int spriteMag;

    private int tileColorMode;
    private int tilePaletteSelect;
    private int tilePaletteSelect2;
    private int spriteColorMode;
    private int spritePaletteSelect;
    private boolean realSpriteYCoord;
    private int colorTable2;
    private int nameTable2;
    private boolean tileLayer1Enabled;
    private boolean tileLayer2Enabled;
    private boolean row30Enabled;
    private boolean spriteLinkingEnabled;
    private int hScroll1;
    private int vScroll1;
    private int hScroll2;
    private int vScroll2;
    private int hPageSize1;
    private int vPageSize1;
    private int hPageSize2;
    private int vPageSize2;
    private boolean bitmapEnable;
    private boolean bitmapPriority;
    private boolean bitmapTransparent;
    private boolean bitmapFat;
    private int bitmapPaletteSelect;
    private int bitmapBaseAddr;
    private int bitmapX;
    private int bitmapY;
    private int bitmapWidth;
    private int bitmapHeight;
    private int maxScanlineSprites;
    private int maxSprites;
    private boolean tileMap2AlwaysOnTop;
    private boolean ecmPositionAttributes;
    private boolean reportMax;
    private boolean scanLines;
    private boolean gpuHsyncTrigger;
    private boolean gpuVsyncTrigger;
    private int spritePlaneOffset;
    private int tilePlaneOffset;

    private long counterElapsed;
    private long counterStart;
    private long counterSnap;
    private boolean gpuAddressLatch;
    private TI99Sound sound;
    private final TI99F18AGpu gpu = new TI99F18AGpu(this);

    public TI99F18A() {
        super(65536, 64);
        reset();
    }

    /** Connect the F18A register-58 clock divider to the console PSG. */
    public void setSound(TI99Sound value) {
        sound = value;
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        // The JEMU display is allocated once at machine creation. Keep the
        // normal 304x240 surface for the console modes; 80-column mode is
        // rendered with the same logical 256-pixel core area.
        return new Dimension(FRAME_WIDTH, FRAME_HEIGHT);
    }

    @Override
    public void reset() {
        super.reset();
        // TI99VDP's constructor calls reset() before this subclass's fields are
        // initialized. Only the second call can initialize F18A-specific state.
        if (colors == null || gpu == null) return;

        unlocked = false;
        statusSelect = 0;
        paletteByte = -1;
        paletteIndex = 0;
        paletteMode = false;
        paletteIncrement = false;
        addressIncrement = 1;
        displayOn = true;
        interruptsOn = false;
        screenMode = MODE_GRAPHICS;
        counterElapsed = 0;
        counterStart = nowMillis();
        counterSnap = 0;
        gpuAddressLatch = false;
        for (int i = 0; i < colors.length; i++) colors[i] = F18A_PALETTE[i];

        tileLayer1Enabled = true;
        tileLayer2Enabled = false;
        row30Enabled = false;
        spriteLinkingEnabled = false;
        hScroll1 = vScroll1 = hScroll2 = vScroll2 = 0;
        hPageSize1 = vPageSize1 = hPageSize2 = vPageSize2 = 0;
        bitmapEnable = bitmapPriority = bitmapTransparent = bitmapFat = false;
        bitmapPaletteSelect = bitmapBaseAddr = bitmapX = bitmapY = 0;
        bitmapWidth = 256;
        bitmapHeight = 0;
        maxScanlineSprites = 32;
        maxSprites = 32;
        tileMap2AlwaysOnTop = true;
        ecmPositionAttributes = false;
        reportMax = false;
        scanLines = false;
        gpuHsyncTrigger = false;
        gpuVsyncTrigger = false;
        spritePlaneOffset = 0x800;
        tilePlaneOffset = 0x800;
        resetRegs();
        gpu.resetGpu();
    }

    private static long nowMillis() {
        return System.nanoTime() / 1_000_000L;
    }

    private void resetRegs() {
        Arrays.fill(registers, 0);
        writeRegister(0, 0x00);
        writeRegister(1, 0x40);
        writeRegister(2, 0x00);
        writeRegister(3, 0x10);
        writeRegister(4, 0x01);
        writeRegister(5, 0x0a);
        writeRegister(6, 0x02);
        writeRegister(7, 0xf2);
        writeRegister(10, 0);
        writeRegister(11, 0);
        writeRegister(15, 0);
        writeRegister(19, 0);
        writeRegister(24, 0);
        writeRegister(25, 0);
        writeRegister(26, 0);
        writeRegister(27, 0);
        writeRegister(28, 0);
        writeRegister(29, 0);
        writeRegister(30, 0);
        writeRegister(31, 0);
        writeRegister(47, 0);
        writeRegister(48, 1);
        writeRegister(49, 0);
        writeRegister(50, 0);
        writeRegister(51, 32);
        writeRegister(54, 0x40);
        writeRegister(57, 0);
        writeRegister(58, 6);
    }

    @Override
    public int getRegister(int index) {
        return registers[index & 63];
    }

    @Override
    public void writeAddress(int value) {
        value &= 0xff;
        if (!commandPending) {
            commandByte = value;
            commandPending = true;
            return;
        }
        commandPending = false;
        if ((value & 0x80) != 0) {
            int reg = value & 63;
            if (!unlocked && reg >= 8 && reg != 57) {
                if ((registers[0] & 4) != 0) return;
                reg &= 7;
            }
            writeRegister(reg, commandByte);
            return;
        }
        address = commandByte | ((value & 63) << 8);
        if ((value & 64) == 0) {
            readBuffer = vram[address & 0x3fff] & 255;
            address = (address + addressIncrement) & 0x3fff;
            registers[15] = registers[value & 63];
        }
    }

    void writeRegister(int reg, int value) {
        reg &= 63;
        value &= 255;
        int old = registers[reg];
        registers[reg] = value;
        switch (reg) {
            case 0:
            case 1:
                displayOn = (registers[1] & 0x40) != 0;
                interruptsOn = (registers[1] & 0x20) != 0;
                spriteSize = (registers[1] & 2) != 0 ? 1 : 0;
                spriteMag = registers[1] & 1;
                updateMode();
                break;
            case 2:
                nameTable =
                        (registers[2] & (screenMode != MODE_TEXT_80 || unlocked ? 0x0f : 0x0c))
                                << 10;
                break;
            case 3:
                colorTable =
                        screenMode == MODE_BITMAP ? (registers[3] & 0x80) << 6 : registers[3] << 6;
                updateTableMasks();
                break;
            case 4:
                patternTable =
                        screenMode == MODE_BITMAP
                                ? (registers[4] & 4) << 11
                                : (registers[4] & 7) << 11;
                updateTableMasks();
                break;
            case 5:
                spriteAttributeTable = (registers[5] & 0x7f) << 7;
                break;
            case 6:
                spritePatternTable = (registers[6] & 7) << 11;
                break;
            case 7:
                fgColor = (registers[7] >>> 4) & 15;
                bgColor = registers[7] & 15;
                break;
            case 10:
                nameTable2 = (registers[10] & 15) << 10;
                break;
            case 11:
                colorTable2 = registers[11] << 6;
                break;
            case 15:
                statusSelect = registers[15] & 15;
                updateCounter(old, registers[15]);
                break;
            case 19:
                break; // Horizontal interrupt scanline is not needed by the console core yet.
            case 24:
                spritePaletteSelect = registers[24] & 0x30;
                tilePaletteSelect = (registers[24] & 3) << 4;
                tilePaletteSelect2 = (registers[24] & 0x0c) << 2;
                break;
            case 25:
                hScroll2 = registers[25];
                break;
            case 26:
                vScroll2 = registers[26];
                break;
            case 27:
                hScroll1 = registers[27];
                break;
            case 28:
                vScroll1 = registers[28];
                break;
            case 29:
                hPageSize1 = (registers[29] & 2) << 9;
                vPageSize1 = (registers[29] & 1) << 11;
                hPageSize2 = (registers[29] & 0x20) << 5;
                vPageSize2 = (registers[29] & 0x10) << 7;
                spritePlaneOffset = 0x100 << (3 - ((registers[29] & 0xc0) >>> 6));
                tilePlaneOffset = 0x100 << (3 - ((registers[29] & 0x0c) >>> 2));
                break;
            case 30:
                if (registers[30] == 0) registers[30] = 31;
                maxScanlineSprites = registers[30] & 63;
                if (maxScanlineSprites == 31) maxScanlineSprites = 32;
                break;
            case 31:
                bitmapEnable = (registers[31] & 0x80) != 0;
                bitmapPriority = (registers[31] & 0x40) != 0;
                bitmapTransparent = (registers[31] & 0x20) != 0;
                bitmapFat = (registers[31] & 0x10) != 0;
                bitmapPaletteSelect = (registers[31] & (bitmapFat ? 0x0c : 0x0f)) << 2;
                break;
            case 32:
                bitmapBaseAddr = registers[32] << 6;
                break;
            case 33:
                bitmapX = registers[33];
                break;
            case 34:
                bitmapY = registers[34];
                break;
            case 35:
                bitmapWidth = registers[35] == 0 ? 256 : registers[35];
                break;
            case 36:
                bitmapHeight = registers[36];
                break;
            case 47:
                paletteMode = (registers[47] & 0x80) != 0;
                paletteIncrement = (registers[47] & 0x40) != 0;
                paletteIndex = registers[47] & 63;
                paletteByte = -1;
                break;
            case 48:
                addressIncrement = registers[48] < 128 ? registers[48] : registers[48] - 256;
                break;
            case 49:
                tileLayer2Enabled = (registers[49] & 0x80) != 0;
                row30Enabled = (registers[49] & 0x40) != 0;
                tileColorMode = (registers[49] >>> 4) & 3;
                realSpriteYCoord = (registers[49] & 8) != 0;
                spriteLinkingEnabled = (registers[49] & 4) != 0;
                spriteColorMode = registers[49] & 3;
                break;
            case 50:
                if ((registers[50] & 0x80) != 0) {
                    resetRegs();
                    unlocked = false;
                    return;
                }
                gpuHsyncTrigger = (registers[50] & 0x40) != 0;
                gpuVsyncTrigger = (registers[50] & 0x20) != 0;
                tileLayer1Enabled = (registers[50] & 0x10) == 0;
                reportMax = (registers[50] & 8) != 0;
                scanLines = (registers[50] & 4) != 0;
                ecmPositionAttributes = (registers[50] & 2) != 0;
                tileMap2AlwaysOnTop = (registers[50] & 1) == 0;
                break;
            case 51:
                maxSprites = registers[51] & 0x3f;
                break;
            case 54:
                gpuAddressLatch = true;
                break;
            case 55:
                if (gpuAddressLatch) {
                    gpuAddressLatch = false;
                    gpu.start((registers[54] << 8) | registers[55]);
                }
                break;
            case 56:
                if ((registers[56] & 1) != 0) gpu.enable();
                else gpu.running = false;
                break;
            case 57:
                if (unlocked) {
                    registers[57] = 0;
                    unlocked = false;
                } else if ((old & 0x1c) == 0x1c && (registers[57] & 0x1c) == 0x1c) {
                    unlocked = true;
                }
                updateMode();
                break;
            case 58:
                int gromClock = registers[58] & 15;
                if (gromClock < 7) gromClock = 6;
                gromClock = (gromClock << 4) | 15;
                if (sound != null) sound.setGROMClock(gromClock);
                break;
            default:
                break;
        }
        updateInterrupt();
    }

    private void updateCounter(int oldValue, int newValue) {
        boolean wasRunning = (oldValue & 0x10) != 0;
        boolean running = (newValue & 0x10) != 0;
        long now = nowMillis();
        if (wasRunning && !running) counterElapsed += now - counterStart;
        else if (!wasRunning && running) counterStart = now;
        if ((newValue & 0x20) != 0) {
            counterSnap = running ? now - counterStart : counterElapsed;
            registers[15] &= 0xdf;
        }
        if ((newValue & 0x40) != 0) {
            counterElapsed = 0;
            counterStart = now;
            counterSnap = 0;
            registers[15] &= 0xbf;
        }
    }

    private void updateMode() {
        int old = screenMode;
        if ((registers[0] & 2) != 0 && (registers[1] & 0x18) == 0) screenMode = MODE_BITMAP;
        else {
            switch ((registers[1] & 0x18) >>> 3) {
                case 0:
                    screenMode = MODE_GRAPHICS;
                    break;
                case 1:
                    screenMode = MODE_MULTICOLOR;
                    break;
                default:
                    screenMode = (registers[0] & 4) == 0 ? MODE_TEXT : MODE_TEXT_80;
                    break;
            }
        }
        if (screenMode == MODE_BITMAP) {
            colorTable = (registers[3] & 0x80) << 6;
            patternTable = (registers[4] & 4) << 11;
        } else {
            colorTable = registers[3] << 6;
            patternTable = (registers[4] & 7) << 11;
        }
        updateTableMasks();
        nameTable = (registers[2] & (screenMode != MODE_TEXT_80 || unlocked ? 15 : 12)) << 10;
        spriteAttributeTable = (registers[5] & 0x7f) << 7;
        spritePatternTable = (registers[6] & 7) << 11;
        if (old != screenMode) requestRedraw();
    }

    private void updateTableMasks() {
        if (screenMode == MODE_BITMAP) {
            colorTableMask = ((registers[3] & 0x7f) << 6) | 0x3f;
            patternTableMask = ((registers[4] & 3) << 11) | (colorTableMask & 0x7ff);
        } else {
            colorTableMask = patternTableMask = 0x3fff;
        }
    }

    @Override
    public void writeData(int value) {
        commandPending = false;
        value &= 255;
        if (!paletteMode) {
            vram[address & 0x3fff] = (byte) value;
            address = (address + addressIncrement) & 0x3fff;
            requestRedraw();
            return;
        }
        if (paletteByte < 0) {
            paletteByte = value & 15;
            return;
        }
        colors[paletteIndex] =
                0xff000000
                        | (paletteByte * 17 << 16)
                        | ((value >>> 4) * 17 << 8)
                        | ((value & 15) * 17);
        paletteByte = -1;
        if (paletteIncrement) {
            paletteIndex++;
            if (paletteIndex >= 64) {
                paletteMode = false;
                paletteIndex = 0;
            }
        } else {
            paletteMode = false;
            paletteIndex = 0;
        }
        requestRedraw();
    }

    @Override
    public int readStatus() {
        switch (statusSelect) {
            case 0:
                commandPending = false;
                int result = status & 0xff;
                // Old-Js99er exposes the idle status flags after a normal
                // status read, rather than preserving the old collision/index.
                status = 0x1f;
                updateInterrupt();
                return result;
            case 1:
                return 0xe0;
            case 2:
                return (gpu.running ? 0x80 : 0) | (vram[0xb000] & 0x7f);
            case 3:
                return getCurrentLine();
            case 4:
                return (int) ((counterSnap * 1_000_000L) & 0xff);
            case 5:
                return (int) (((counterSnap * 1_000_000L) >>> 8) & 3);
            case 6:
                return (int) ((counterSnap * 1_000L) & 0xff);
            case 7:
                return (int) (((counterSnap * 1_000L) >>> 8) & 3);
            case 8:
                return (int) (counterSnap % 1000) & 0xff;
            case 9:
                return (int) (((counterSnap % 1000) >>> 8) & 3);
            case 10:
                return (int) ((counterSnap / 1000L) & 0xff);
            case 11:
                return (int) (((counterSnap / 1000L) >>> 8) & 0xff);
            case 14:
                return 0x18;
            case 15:
                return registers[15];
            default:
                return 0;
        }
    }

    @Override
    public int getCurrentLine() {
        int activeHeight = row30Enabled ? 240 : 192;
        return line < activeHeight ? line : 255;
    }

    int getBlanking() {
        int activeHeight = row30Enabled ? 240 : 192;
        return line >= activeHeight || lineCycles >= 2_250_000 ? 1 : 0;
    }

    int bitmapBaseForGpu() {
        return bitmapBaseAddr;
    }

    int bitmapWidthForGpu() {
        return bitmapWidth;
    }

    void requestRedraw() {
        /* TI99VDP keeps rendering state private; writes are visible on the next line. */
    }

    @Override
    public boolean tick(int cycles) {
        boolean frame = false;
        for (int i = 0; i < cycles; i++) {
            int old = lineCycles;
            lineCycles += 60 * 262;
            int activeHeight = row30Enabled ? 240 : 192;
            if (old < 2_250_000 && lineCycles >= 2_250_000 && line < 240) {
                if (line < activeHeight) drawLine(line);
                if (gpuHsyncTrigger) gpu.resumeAtCurrent();
            }
            if (lineCycles >= 3_000_000) {
                lineCycles -= 3_000_000;
                line++;
                if (line == activeHeight) {
                    status |= 0x80;
                    updateInterrupt();
                }
                // V-sync is a frame event at physical scanline 240. In
                // normal 192-line mode the visible area is only 192 lines,
                // but the F18A trigger still occurs at the end of the 240-line
                // display interval.
                if (line == 240 && gpuVsyncTrigger) gpu.resumeAtCurrent();
                if (line == 262) {
                    line = 0;
                    frame = true;
                }
            }
            gpu.tick(1);
        }
        return frame;
    }

    @Override
    protected int paletteColor(int index) {
        return colors[((registers[24] & 3) << 4) | (index & 15)];
    }

    private int color(int base, int index) {
        int n = Math.max(0, Math.min(63, base + (index & 15)));
        return colors[n];
    }

    private int vramByte(int address) {
        return vram[address & 0x3fff] & 255;
    }

    private int canonicalNameBase(int base, int hPage, int vPage) {
        return vPage != 0 ? base & 0x3000 : (hPage != 0 ? base & 0x3800 : base);
    }

    private static final class TilePixel {
        int color;
        int palette;
        boolean priority;
        boolean transparent;

        TilePixel(int color, int palette, boolean priority, boolean transparent) {
            this.color = color;
            this.palette = palette;
            this.priority = priority;
            this.transparent = transparent;
        }
    }

    private TilePixel tilePixel(int layer, int x, int y) {
        boolean second = layer == 2;
        int nt = second ? nameTable2 : nameTable;
        int hScroll = second ? hScroll2 : hScroll1;
        int vScroll = second ? vScroll2 : vScroll1;
        int hPage = second ? hPageSize2 : hPageSize1;
        int vPage = second ? vPageSize2 : vPageSize1;
        int ct = second ? colorTable2 : colorTable;
        int canonical = canonicalNameBase(nt, hPage, vPage);
        int borderWidth = screenMode == MODE_TEXT ? 8 : (screenMode == MODE_TEXT_80 ? 16 : 0);
        int scrollWidth = 256 - (borderWidth << 1);
        int scrollHeight = row30Enabled ? 240 : 192;
        int y1 = y + vScroll;
        int nameRowBase = nt;
        if (y1 >= scrollHeight) {
            y1 -= scrollHeight;
            nameRowBase ^= vPage;
        }
        int rowOffset;
        switch (screenMode) {
            case MODE_TEXT:
                rowOffset = (y1 >>> 3) * 40;
                break;
            case MODE_TEXT_80:
                rowOffset = (y1 >>> 3) * 80;
                break;
            default:
                rowOffset = (y1 >>> 3) << 5;
                break;
        }
        int lineOffset = y1 & 7;
        int x1 = x - borderWidth + hScroll;
        if (x1 >= scrollWidth) {
            x1 -= scrollWidth;
            nameRowBase ^= hPage;
        }

        if (screenMode == MODE_TEXT || screenMode == MODE_TEXT_80) {
            if (x < borderWidth || x >= 256 - borderWidth) {
                return new TilePixel(0, 0, false, true);
            }
            int columns = screenMode == MODE_TEXT_80 ? 80 : 40;
            int cellWidth = 6;
            int charNo = vramByte(nameRowBase + (x1 / cellWidth) + rowOffset);
            int bitShift = x1 % cellWidth;
            int attr = 0;
            boolean priority = false;
            boolean transparent = true;
            int line = lineOffset;
            if (tileColorMode != COLOR_NORMAL) {
                int attrAddr =
                        ct
                                + (ecmPositionAttributes
                                        ? nameRowBase + (x1 / cellWidth) + rowOffset - canonical
                                        : charNo);
                attr = vramByte(attrAddr);
                priority = (attr & 0x80) != 0;
                if ((attr & 0x40) != 0) bitShift = cellWidth - 1 - bitShift;
                if ((attr & 0x20) != 0) line = 7 - line;
                transparent = (attr & 0x10) != 0;
            }
            int pattern = patternTable + (charNo << 3) + line;
            int bits = vramByte(pattern);
            int tileColor;
            int palette;
            if (tileColorMode == COLOR_NORMAL) {
                if (unlocked && ecmPositionAttributes) {
                    int attrByte =
                            vramByte(ct + nameRowBase + (x1 / cellWidth) + rowOffset - canonical);
                    tileColor = (bits & (0x80 >>> bitShift)) != 0 ? attrByte >>> 4 : attrByte & 15;
                } else {
                    tileColor = (bits & (0x80 >>> bitShift)) != 0 ? fgColor : bgColor;
                }
                palette = second ? tilePaletteSelect2 : tilePaletteSelect;
                transparent = true;
                priority = false;
            } else {
                int bitMask = 0x80 >>> bitShift;
                int bit = (bits & bitMask) != 0 ? 1 : 0;
                tileColor = enhancedColor(pattern, bitMask, bit);
                palette = enhancedPalette(attr, second ? tilePaletteSelect2 : tilePaletteSelect);
            }
            if (tileColor == 0 && transparent) return new TilePixel(0, 0, priority, true);
            return new TilePixel(tileColor, palette, priority, transparent);
        }

        int nameAddress = nameRowBase + (x1 >>> 3) + rowOffset;
        int charNo = vramByte(nameAddress);
        if (screenMode == MODE_MULTICOLOR) {
            int b = vramByte(patternTable + (charNo << 3) + ((y1 & 0x1c) >>> 2));
            int tileColor = (x1 & 4) == 0 ? b >>> 4 : b & 15;
            if (tileColor == 0) return new TilePixel(0, 0, false, true);
            return new TilePixel(
                    tileColor, second ? tilePaletteSelect2 : tilePaletteSelect, false, true);
        }

        if (screenMode == MODE_GRAPHICS) {
            int bitShift = x1 & 7;
            int attr = 0;
            boolean priority = false;
            boolean transparent = true;
            int line = lineOffset;
            if (tileColorMode != COLOR_NORMAL) {
                int attrAddress = ct + (ecmPositionAttributes ? nameAddress - canonical : charNo);
                attr = vramByte(attrAddress);
                priority = (attr & 0x80) != 0;
                if ((attr & 0x40) != 0) bitShift = 7 - bitShift;
                if ((attr & 0x20) != 0) line = 7 - line;
                transparent = (attr & 0x10) != 0;
            }
            int patternAddr = patternTable + (charNo << 3) + line;
            int bitMask = 0x80 >>> bitShift;
            int patternByte = vramByte(patternAddr);
            int tileColor;
            int palette;
            if (tileColorMode == COLOR_NORMAL) {
                int colorSet = vramByte(ct + (charNo >>> 3));
                tileColor = (patternByte & bitMask) != 0 ? colorSet >>> 4 : colorSet & 15;
                palette = second ? tilePaletteSelect2 : tilePaletteSelect;
                transparent = true;
                priority = false;
            } else {
                int bit = (patternByte & bitMask) != 0 ? 1 : 0;
                tileColor = enhancedColor(patternAddr, bitMask, bit);
                palette = enhancedPalette(attr, second ? tilePaletteSelect2 : tilePaletteSelect);
            }
            if (tileColor == 0 && transparent) return new TilePixel(0, 0, priority, true);
            return new TilePixel(tileColor, palette, priority, transparent);
        }

        // Graphics-II bitmap mode: the pattern and colour bytes are selected
        // from the same 6 KiB logical table, using the current 64-line page.
        int bitShift = x1 & 7;
        int patternOffset = (charNo << 3) + ((y & 0xc0) << 5);
        int patternAddr = patternTable + (patternOffset & patternTableMask) + lineOffset;
        int colourAddr = ct + (patternOffset & colorTableMask) + lineOffset;
        int patternByte = vramByte(patternAddr);
        int colorByte = vramByte(colourAddr);
        int tileColor = (patternByte & (0x80 >>> bitShift)) != 0 ? colorByte >>> 4 : colorByte & 15;
        if (tileColor == 0) return new TilePixel(0, 0, false, true);
        return new TilePixel(
                tileColor, second ? tilePaletteSelect2 : tilePaletteSelect, false, true);
    }

    private int enhancedColor(int patternAddr, int bitMask, int bit) {
        switch (tileColorMode) {
            case COLOR_ECM1:
                return bit;
            case COLOR_ECM2:
                return bit
                        | (((vramByte(patternAddr + tilePlaneOffset) & bitMask) != 0 ? 1 : 0) << 1);
            case COLOR_ECM3:
                return bit
                        | (((vramByte(patternAddr + tilePlaneOffset) & bitMask) != 0 ? 1 : 0) << 1)
                        | (((vramByte(patternAddr + (tilePlaneOffset << 1)) & bitMask) != 0 ? 1 : 0)
                                << 2);
            default:
                return bit;
        }
    }

    private int enhancedPalette(int attr, int normalPalette) {
        switch (tileColorMode) {
            case COLOR_ECM1:
                return (normalPalette & 0x20) | ((attr & 15) << 1);
            case COLOR_ECM2:
                return (attr & 15) << 2;
            case COLOR_ECM3:
                return (attr & 0x0e) << 2;
            default:
                return normalPalette;
        }
    }

    private int[] spriteColorBuffer;
    private int[] spritePaletteBuffer;

    private void prepareSprites(int y) {
        spriteColorBuffer = new int[256];
        spritePaletteBuffer = new int[256];
        if (!(unlocked || (screenMode != MODE_TEXT && screenMode != MODE_TEXT_80))) return;
        int visible = 0;
        int outOfScreen = row30Enabled ? 0xf0 : 0xc0;
        int negative = row30Enabled ? 0xf0 : 0xd0;
        for (int sprite = 0; sprite < maxSprites && sprite < 32; sprite++) {
            int attrAddr = spriteAttributeTable + (sprite << 2);
            int syRaw = vramByte(attrAddr);
            if (!row30Enabled && syRaw == 0xd0) break;
            int sy = syRaw;
            int parent = -1;
            if (spriteLinkingEnabled) {
                int link = vramByte(spriteAttributeTable + 0x80 + sprite);
                if ((link & 0x20) != 0) parent = link & 0x1f;
            }
            if (parent >= 0) sy = (sy + vramByte(spriteAttributeTable + (parent << 2))) & 255;
            if (!realSpriteYCoord) sy++;
            int attr = vramByte(attrAddr + 3);
            int size = (!unlocked || (attr & 0x10) == 0) ? (8 << spriteSize) : 16;
            int scale = 1 << spriteMag;
            int height = size * scale;
            if (sy < outOfScreen || sy > negative) {
                // Normal coordinates are used directly. Only the wrapped
                // off-screen range is represented by the signed y-256 form.
                if (sy > negative) sy -= 256;
                if (y >= sy && y < sy + height) {
                    if (visible < maxScanlineSprites) {
                        int sx = vramByte(attrAddr + 1);
                        if (parent < 0) {
                            if ((attr & 0x80) != 0) sx -= 32;
                        } else {
                            sx = (sx + vramByte(spriteAttributeTable + (parent << 2) + 1)) & 255;
                            if ((vramByte(spriteAttributeTable + (parent << 2) + 3) & 0x80) != 0)
                                sx -= 32;
                        }
                        int pattern = vramByte(attrAddr + 2) & (size == 16 ? 0xfc : 0xff);
                        boolean flipY = unlocked && (attr & 0x20) != 0;
                        boolean flipX = unlocked && (attr & 0x40) != 0;
                        int baseColor = attr & 15;
                        int palette = spritePaletteSelect;
                        if (spriteColorMode == COLOR_ECM1)
                            palette = (spritePaletteSelect & 0x20) | (baseColor << 1);
                        else if (spriteColorMode == COLOR_ECM2) palette = baseColor << 2;
                        else if (spriteColorMode == COLOR_ECM3) palette = (baseColor & 0x0e) << 2;
                        int row = (y - sy) / scale;
                        if (flipY) row = size - row - 1;
                        int patternBase = spritePatternTable + (pattern << 3);
                        for (int px = 0; px < size; px++) {
                            int sourceX = flipX ? size - px - 1 : px;
                            int address = patternBase + row + (sourceX >= 8 ? 16 : 0);
                            int bit = 0x80 >>> (sourceX & 7);
                            int b0 = vramByte(address);
                            int b1 = vramByte(address + spritePlaneOffset);
                            int b2 = vramByte(address + (spritePlaneOffset << 1));
                            int spriteColor;
                            boolean on;
                            if (spriteColorMode == COLOR_NORMAL) {
                                on = (b0 & bit) != 0;
                                spriteColor = on ? baseColor : 0;
                            } else if (spriteColorMode == COLOR_ECM1) {
                                on = false;
                                spriteColor = (b0 & bit) != 0 ? 1 : 0;
                            } else if (spriteColorMode == COLOR_ECM2) {
                                on = false;
                                spriteColor = ((b0 & bit) != 0 ? 1 : 0) | ((b1 & bit) != 0 ? 2 : 0);
                            } else {
                                on = false;
                                spriteColor =
                                        ((b0 & bit) != 0 ? 1 : 0)
                                                | ((b1 & bit) != 0 ? 2 : 0)
                                                | ((b2 & bit) != 0 ? 4 : 0);
                            }
                            if (spriteColor == 0 && !on) continue;
                            for (int mag = 0; mag < scale; mag++) {
                                int x = sx + px * scale + mag;
                                if (x < 0 || x >= 256) continue;
                                if (spriteColorBuffer[x] != 0) status |= 0x20;
                                else {
                                    spriteColorBuffer[x] = spriteColor + 1;
                                    spritePaletteBuffer[x] = palette;
                                }
                            }
                        }
                    }
                    visible++;
                    if (visible == 5 && (status & 0x40) == 0)
                        status = (status & 0xa0) | 0x40 | sprite;
                }
            }
        }
    }

    @Override
    protected void drawLine(int y) {
        if (pixels == null) return;
        int topBorder = row30Enabled ? 0 : BORDER_Y;
        int activeHeight = row30Enabled ? 240 : HEIGHT;
        int off = (y + topBorder) * FRAME_WIDTH + BORDER_X;
        int border = colors[bgColor & 15];
        if (y == 0 && topBorder != 0) Arrays.fill(pixels, 0, topBorder * FRAME_WIDTH, border);
        if (y == activeHeight - 1 && topBorder + activeHeight < FRAME_HEIGHT) {
            Arrays.fill(
                    pixels,
                    (topBorder + activeHeight) * FRAME_WIDTH,
                    FRAME_WIDTH * FRAME_HEIGHT,
                    border);
        }
        Arrays.fill(pixels, off - BORDER_X, off, border);
        Arrays.fill(pixels, off + WIDTH, off + WIDTH + BORDER_X, border);
        if (!displayOn) {
            Arrays.fill(pixels, off, off + WIDTH, border);
            return;
        }
        prepareSprites(y);
        for (int x = 0; x < WIDTH; x++) {
            TilePixel first =
                    tileLayer1Enabled ? tilePixel(1, x, y) : new TilePixel(0, 0, false, true);
            // An empty transparent tile reveals the VDP background color;
            // keep its zero color in the TilePixel so layer 2 can remain
            // transparent instead of replacing layer 1 with the backdrop.
            int tileColor = first.transparent && first.color == 0 ? bgColor : first.color;
            int palette = first.palette;
            if (bitmapEnable && y >= bitmapY && y < bitmapY + bitmapHeight) {
                int bmpX = x;
                if (bmpX >= bitmapX && bmpX < bitmapX + bitmapWidth) {
                    int p = (bmpX - bitmapX) + (y - bitmapY) * bitmapWidth;
                    int b = vramByte(bitmapBaseAddr + (p >>> 2));
                    int shift = bitmapFat ? (2 - (p & 2)) << 1 : (3 - (p & 3)) << 1;
                    int bmp = bitmapFat ? (b >>> shift) & 15 : (b >>> shift) & 3;
                    if ((bmp != 0 || !bitmapTransparent)
                            && (tileColor == bgColor || bitmapPriority)) {
                        tileColor = bmp;
                        palette = bitmapPaletteSelect;
                    }
                }
            }
            int sprite = spriteColorBuffer[x] - 1;
            boolean spritePresent = sprite > 0;
            if ((unlocked || (screenMode != MODE_TEXT && screenMode != MODE_TEXT_80))
                    && (!first.priority || first.transparent && tileColor == 0)
                    && spritePresent) {
                tileColor = sprite;
                palette = spritePaletteBuffer[x];
            }
            if (tileLayer2Enabled) {
                TilePixel second = tilePixel(2, x, y);
                if ((second.color > 0 || !second.transparent)
                        && (tileMap2AlwaysOnTop || second.priority || !spritePresent)) {
                    tileColor = second.color;
                    palette = second.palette;
                }
            }
            pixels[off + x] = color(palette, tileColor);
        }
        if (scanLines && (y & 1) != 0) {
            for (int x = 0; x < WIDTH; x++) {
                int p = off + x;
                int c = pixels[p];
                pixels[p] =
                        0xff000000
                                | (((c >>> 16) & 255) * 3 / 4 << 16)
                                | (((c >>> 8) & 255) * 3 / 4 << 8)
                                | ((c & 255) * 3 / 4);
            }
        }
    }
}
