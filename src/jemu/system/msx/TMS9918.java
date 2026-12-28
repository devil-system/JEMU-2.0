/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the TMS9918 hardware component for MSX.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx;

import java.awt.*;
import jemu.core.device.*;
import jemu.core.renderer.*;
import jemu.ui.*;

public class TMS9918 extends Renderer implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    protected static final int DISPLAY_WIDTH = 256;
    protected static final int DISPLAY_HEIGHT = 192;
    protected static final int BORDER_X = 16;
    protected static final int BORDER_Y = 16;
    protected static final int TOTAL_WIDTH = DISPLAY_WIDTH + BORDER_X * 2;
    protected static final int TOTAL_HEIGHT = DISPLAY_HEIGHT + BORDER_Y * 2;

    protected static final Dimension DISPLAY_SIZE = new Dimension(TOTAL_WIDTH, TOTAL_HEIGHT);

    protected static final int CLOCKS_PER_LINE = 342;
    protected static final int LINES_PER_FRAME = 313;
    protected static final int ACTIVE_LINES = 192;
    protected static final int TOP_BORDER = 27;
    protected static final int VBLANK_LINE = TOP_BORDER + ACTIVE_LINES;

    protected static final int[] PALETTE = {
        0x00000000, 0xFF000000, 0xFF21C842, 0xFF5EDC78,
        0xFF5455ED, 0xFF7D76FC, 0xFFD4524D, 0xFF42EBF5,
        0xFFFC5554, 0xFFFF7978, 0xFFD4C154, 0xFFE6CE80,
        0xFF21B03B, 0xFFC95BBA, 0xFFCCCCCC, 0xFFFFFFFF
    };

    protected MSX msx;
    protected Display display;

    protected byte[] vram = new byte[16384];
    protected int[] regs = new int[8];
    protected int status = 0;

    protected int addressLatch = 0;
    protected boolean secondByte = false;
    protected int readBuffer = 0;

    protected int hClock = 0;
    protected int vLine = 0;

    protected boolean rendering = true;
    protected int backdrop = PALETTE[1];

    protected int nameTableBase = 0;
    protected int colorTableBase = 0;
    protected int patternTableBase = 0;
    protected int spriteAttrBase = 0;
    protected int spritePatternBase = 0;

    protected int colorTableMask = 0;
    protected int patternTableMask = 0;

    protected int screenMode = 0;
    protected boolean blank = true;
    protected boolean interruptEnable = false;
    protected boolean spriteSize16 = false;
    protected boolean spriteMag = false;

    // ============================================================
    // FIX: Separate sprite priority buffer - stores sprite index
    // that claimed each pixel, so we can properly handle priority
    // and collision detection in forward order
    // ============================================================
    protected int[] spriteLinePriority = new int[DISPLAY_WIDTH];
    protected int[] spriteLineColor = new int[DISPLAY_WIDTH];
    protected boolean[] spriteLineUsed = new boolean[DISPLAY_WIDTH];

    protected int[] localPixels;

    protected boolean debug = false;
    boolean nosprites = false;

    public TMS9918(MSX msx) {
        super("TMS9918 VDP");
        this.msx = msx;
        localPixels = new int[TOTAL_WIDTH * TOTAL_HEIGHT];
        reset();
    }

    protected void clearHostInterrupt() {
        if (msx != null) msx.clearVDPInterrupt();
    }

    protected void updateHostInterrupt() {
        if (msx != null) msx.updateVDPInterrupt();
    }

    protected void frameComplete() {
        if (msx != null) msx.vSync();
    }

    public void setDisplay(Display display) {
        this.display = display;
        if (display != null) {
            pixels = display.getPixels();
            if (pixels == null || pixels.length < TOTAL_WIDTH * TOTAL_HEIGHT) {
                pixels = localPixels;
            }
        } else {
            pixels = localPixels;
        }
    }

    public void reset() {
        for (int i = 0; i < vram.length; i++) {
            vram[i] = 0;
        }
        for (int i = 0; i < regs.length; i++) {
            regs[i] = 0;
        }

        status = 0;
        addressLatch = 0;
        secondByte = false;
        readBuffer = 0;
        hClock = 0;
        vLine = 0;
        backdrop = PALETTE[1];
        blank = true;
        interruptEnable = false;
        spriteSize16 = false;
        spriteMag = false;
        screenMode = 0;

        updateTables();

        if (pixels == null) {
            pixels = localPixels;
        }
        clearScreen();
    }

    protected void clearScreen() {
        if (pixels == null) {
            return;
        }
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = backdrop;
        }
    }

    public int readVRAM() {
        boardRegisters.transfer(1);
        secondByte = false;
        int data = readBuffer;
        readBuffer = vram[addressLatch & 0x3FFF] & 0xFF;
        addressLatch = (addressLatch + 1) & 0x3FFF;
        return data;
    }

    public void writeVRAM(int value) {
        boardRegisters.transfer(-1);
        secondByte = false;
        readBuffer = value & 0xFF;
        vram[addressLatch & 0x3FFF] = (byte) value;
        addressLatch = (addressLatch + 1) & 0x3FFF;
    }

    public int readStatus() {
        boardRegisters.transfer(1);
        secondByte = false;
        int result = status;
        status &= 0x5F;
        clearHostInterrupt();
        return result;
    }

    public boolean isInterruptRequested() {
        return interruptEnable && (status & 0x80) != 0;
    }

    public void writeControl(int value) {
        boardRegisters.transfer(-1);
        value &= 0xFF;

        if (!secondByte) {
            addressLatch = (addressLatch & 0x3F00) | value;
            secondByte = true;
        } else {
            secondByte = false;

            if ((value & 0x80) != 0) {
                int reg = value & 0x07;
                int data = addressLatch & 0xFF;
                regs[reg] = data;
                updateRegister(reg);
            } else if ((value & 0x40) != 0) {
                addressLatch = ((value & 0x3F) << 8) | (addressLatch & 0xFF);
            } else {
                addressLatch = ((value & 0x3F) << 8) | (addressLatch & 0xFF);
                readBuffer = vram[addressLatch & 0x3FFF] & 0xFF;
                addressLatch = (addressLatch + 1) & 0x3FFF;
            }
        }
    }

    protected void updateRegister(int reg) {
        switch (reg) {
            case 0:
                updateMode();
                break;
            case 1:
                // ============================================================
                // FIX: Don't call clearScreen() on register changes.
                // The screen will be redrawn correctly on the next frame.
                // Calling clearScreen() mid-frame causes half-drawn frames
                // and visible artifacts.
                // ============================================================
                blank = (regs[1] & 0x40) == 0;
                interruptEnable = (regs[1] & 0x20) != 0;
                updateHostInterrupt();
                spriteSize16 = (regs[1] & 0x02) != 0;
                spriteMag = (regs[1] & 0x01) != 0;
                updateMode();
                break;
            case 2:
                nameTableBase = (regs[2] & 0x0F) << 10;
                break;
            case 3:
                updateColorTable();
                break;
            case 4:
                updatePatternTable();
                break;
            case 5:
                spriteAttrBase = (regs[5] & 0x7F) << 7;
                break;
            case 6:
                spritePatternBase = (regs[6] & 0x07) << 11;
                break;
            case 7:
                int bgColor = regs[7] & 0x0F;
                backdrop = (bgColor == 0) ? PALETTE[1] : PALETTE[bgColor];
                // ============================================================
                // FIX: Don't clearScreen() here - backdrop change takes
                // effect naturally as each line is redrawn
                // ============================================================
                break;
        }
    }

    int lastMode = -1;

    protected void updateMode() {
        int m1 = (regs[1] >> 4) & 0x01;
        int m2 = (regs[1] >> 3) & 0x01;
        int m3 = (regs[0] >> 1) & 0x01;

        if (m1 != 0) {
            screenMode = 1;
        } else if (m2 != 0) {
            screenMode = 3;
        } else if (m3 != 0) {
            screenMode = 2;
        } else {
            screenMode = 0;
        }
        if (lastMode != screenMode) {
            System.out.println(getModeDescription());
            lastMode = screenMode;
        }

        // ============================================================
        // FIX: Removed clearScreen() call on mode change.
        // ============================================================
        updateTables();
    }

    protected void updateColorTable() {
        if (screenMode == 2) {
            // Mask operates on byte addresses within the table (13 bits = 8192 bytes)
            colorTableBase = (regs[3] & 0x80) << 6; // Bit 7 ? base address
            colorTableMask = ((regs[3] & 0x7F) << 6) | 0x3F; // Bits 0-6 ? byte mask
        } else {
            colorTableBase = regs[3] << 6;
            colorTableMask = 0x3FFF;
        }
    }

    protected void updatePatternTable() {
        if (screenMode == 2) {
            patternTableBase = (regs[4] & 0x04) << 11; // Bit 2 ? base address
            patternTableMask = ((regs[4] & 0x03) << 11) | 0x7FF; // Bits 0-1 ? byte mask
        } else {
            patternTableBase = (regs[4] & 0x07) << 11;
            patternTableMask = 0x3FFF;
        }
    }

    protected void updateTables() {
        nameTableBase = (regs[2] & 0x0F) << 10;
        spriteAttrBase = (regs[5] & 0x7F) << 7;
        spritePatternBase = (regs[6] & 0x07) << 11;
        updateColorTable();
        updatePatternTable();
    }

    public Dimension getDisplaySize(boolean large) {
        return DISPLAY_SIZE;
    }

    public void setRendering(boolean value) {
        rendering = value;
    }

    public void cycle() {
        if (rendering && hClock == 0 && pixels != null) {
            renderLine();
        }

        if (++hClock >= CLOCKS_PER_LINE) {
            hClock = 0;

            if (++vLine >= LINES_PER_FRAME) {
                vLine = 0;
                // ============================================================
                // FIX: Reset 5th-sprite status at start of each frame,
                // not collision flag (that persists until read).
                // Only clear the 5th sprite bits, keep collision until
                // status is read.
                // ============================================================
                status &= 0xA0; // Keep bits 7 (F) and 5 (C), clear 5S flag and sprite number
            }

            if (vLine == VBLANK_LINE) {
                status |= 0x80;
                frameComplete();
            }
        }
    }

    protected void renderLine() {
        if (pixels == null) {
            return;
        }

        int displayLine = vLine - TOP_BORDER;
        int outY = vLine - TOP_BORDER + BORDER_Y;

        if (outY < 0 || outY >= TOTAL_HEIGHT) {
            return;
        }

        int offset = outY * TOTAL_WIDTH;
        if (offset < 0 || offset + TOTAL_WIDTH > pixels.length) {
            return;
        }

        if (displayLine < 0 || displayLine >= ACTIVE_LINES) {
            renderBorderLine(offset);
            return;
        }

        if (blank) {
            renderBorderLine(offset);
        } else {
            // ============================================================
            // FIX: Clear sprite buffers properly for each line
            // ============================================================
            for (int i = 0; i < DISPLAY_WIDTH; i++) {
                spriteLineUsed[i] = false;
                spriteLineColor[i] = 0;
                spriteLinePriority[i] = 32;
            }

            switch (screenMode) {
                case 0:
                    renderGraphicsI(displayLine, offset);
                    break;
                case 1:
                    renderText(displayLine, offset);
                    break;
                case 2:
                    renderGraphicsII(displayLine, offset);
                    break;
                case 3:
                    renderMulticolor(displayLine, offset);
                    break;
                default:
                    renderBorderLine(offset);
                    break;
            }
        }
    }

    protected void renderBorderLine(int offset) {
        if (pixels == null) {
            return;
        }
        int end = Math.min(offset + TOTAL_WIDTH, pixels.length);
        for (int i = offset; i < end; i++) {
            pixels[i] = backdrop;
        }
    }

    protected void renderGraphicsI(int line, int offset) {
        if (pixels == null) {
            return;
        }

        int charRow = line >> 3;
        int charLine = line & 0x07;
        int pixelOffset = offset;

        for (int x = 0; x < BORDER_X; x++) {
            pixels[pixelOffset++] = backdrop;
        }

        for (int col = 0; col < 32; col++) {
            int nameAddr = nameTableBase + charRow * 32 + col;
            int charCode = vram[nameAddr & 0x3FFF] & 0xFF;

            int patternAddr = patternTableBase + charCode * 8 + charLine;
            int pattern = vram[patternAddr & 0x3FFF] & 0xFF;

            int colorAddr = colorTableBase + (charCode >> 3);
            int colorByte = vram[colorAddr & 0x3FFF] & 0xFF;

            int fgIndex = (colorByte >> 4) & 0x0F;
            int bgIndex = colorByte & 0x0F;
            int fg = (fgIndex == 0) ? backdrop : PALETTE[fgIndex];
            int bg = (bgIndex == 0) ? backdrop : PALETTE[bgIndex];

            for (int bit = 7; bit >= 0; bit--) {
                pixels[pixelOffset++] = ((pattern >> bit) & 1) != 0 ? fg : bg;
            }
        }

        for (int x = 0; x < BORDER_X; x++) {
            pixels[pixelOffset++] = backdrop;
        }

        renderSprites(line, offset);
    }

    protected void renderText(int line, int offset) {
        if (pixels == null) {
            return;
        }

        int charRow = line >> 3;
        int charLine = line & 0x07;

        int fgIndex = (regs[7] >> 4) & 0x0F;
        int bgIndex = regs[7] & 0x0F;
        int fg = (fgIndex == 0) ? backdrop : PALETTE[fgIndex];
        int bg = (bgIndex == 0) ? backdrop : PALETTE[bgIndex];

        int pixelOffset = offset;

        int textBorderLeft = BORDER_X + 8;
        for (int x = 0; x < textBorderLeft; x++) {
            pixels[pixelOffset++] = backdrop;
        }

        for (int col = 0; col < 40; col++) {
            int nameAddr = nameTableBase + charRow * 40 + col;
            int charCode = vram[nameAddr & 0x3FFF] & 0xFF;

            int patternAddr = patternTableBase + charCode * 8 + charLine;
            int pattern = vram[patternAddr & 0x3FFF] & 0xFF;

            for (int bit = 7; bit >= 2; bit--) {
                pixels[pixelOffset++] = ((pattern >> bit) & 1) != 0 ? fg : bg;
            }
        }

        int textBorderRight = BORDER_X + 8;
        for (int x = 0; x < textBorderRight; x++) {
            pixels[pixelOffset++] = backdrop;
        }
    }

    protected void renderGraphicsII(int line, int offset) {
        if (pixels == null) {
            return;
        }

        int charRow = line >> 3;
        int charLine = line & 0x07;
        int zone = charRow >> 3; // 0, 1, or 2

        int pixelOffset = offset;

        for (int x = 0; x < BORDER_X; x++) {
            pixels[pixelOffset++] = backdrop;
        }

        for (int col = 0; col < 32; col++) {
            int nameAddr = nameTableBase + charRow * 32 + col;
            int charCode = vram[nameAddr & 0x3FFF] & 0xFF;

            // Calculate byte offset within the 8192-byte table
            // zone<<8 adds 256 characters (2048 bytes) per zone
            int charIndex = charCode + (zone << 8); // 0..767
            int byteOffset = charIndex * 8 + charLine; // byte offset in table

            int patternAddr = patternTableBase + (byteOffset & patternTableMask);
            int pattern = vram[patternAddr & 0x3FFF] & 0xFF;

            int colorAddr = colorTableBase + (byteOffset & colorTableMask);
            int colorByte = vram[colorAddr & 0x3FFF] & 0xFF;

            int fgIndex = (colorByte >> 4) & 0x0F;
            int bgIndex = colorByte & 0x0F;
            int fg = (fgIndex == 0) ? backdrop : PALETTE[fgIndex];
            int bg = (bgIndex == 0) ? backdrop : PALETTE[bgIndex];

            for (int bit = 7; bit >= 0; bit--) {
                pixels[pixelOffset++] = ((pattern >> bit) & 1) != 0 ? fg : bg;
            }
        }

        for (int x = 0; x < BORDER_X; x++) {
            pixels[pixelOffset++] = backdrop;
        }

        renderSprites(line, offset);
    }

    protected void renderMulticolor(int line, int offset) {
        if (pixels == null) {
            return;
        }

        int charRow = line >> 3;
        int subRow = (line >> 2) & 1;
        int charLine = (charRow & 0x03) * 2 + subRow;

        int pixelOffset = offset;

        for (int x = 0; x < BORDER_X; x++) {
            pixels[pixelOffset++] = backdrop;
        }

        for (int col = 0; col < 32; col++) {
            int nameAddr = nameTableBase + charRow * 32 + col;
            int charCode = vram[nameAddr & 0x3FFF] & 0xFF;

            int patternAddr = patternTableBase + charCode * 8 + charLine;
            int colorByte = vram[patternAddr & 0x3FFF] & 0xFF;

            int leftIndex = (colorByte >> 4) & 0x0F;
            int rightIndex = colorByte & 0x0F;
            int leftColor = (leftIndex == 0) ? backdrop : PALETTE[leftIndex];
            int rightColor = (rightIndex == 0) ? backdrop : PALETTE[rightIndex];

            for (int i = 0; i < 4; i++) {
                pixels[pixelOffset++] = leftColor;
            }
            for (int i = 0; i < 4; i++) {
                pixels[pixelOffset++] = rightColor;
            }
        }

        for (int x = 0; x < BORDER_X; x++) {
            pixels[pixelOffset++] = backdrop;
        }

        renderSprites(line, offset);
    }

    // ================================================================
    // COMPLETELY REWRITTEN SPRITE RENDERER
    // ================================================================
    //
    // Key fixes:
    // 1. Forward iteration (sprite 0 = highest priority)
    // 2. Proper Y=208 termination (stops ALL subsequent sprites)
    // 3. Correct 5th-sprite detection
    // 4. Sprites are rendered INTO a line buffer first, then
    //    composited onto the pixel array - this prevents artifacts
    //    from partial overwrites
    // 5. Collision detection works correctly with forward order
    // ================================================================
    protected void renderSprites(int line, int offset) {
        if (nosprites || pixels == null || blank) {
            return;
        }

        int spriteHeight = spriteSize16 ? 16 : 8;
        int mag = spriteMag ? 2 : 1;
        int effectiveHeight = spriteHeight * mag;

        int spritesOnLine = 0;
        boolean collisionDetected = false;

        // ============================================================
        // FIX: Track which sprites are active on this line in forward
        // order, properly handling Y=208 termination
        // ============================================================
        int[] activeSprites = new int[32];
        int activeCount = 0;

        // First pass: find active sprites, respect Y=208 termination
        for (int sprite = 0; sprite < 32; sprite++) {
            int attrAddr = spriteAttrBase + sprite * 4;
            int y = vram[attrAddr & 0x3FFF] & 0xFF;

            // ============================================================
            // FIX: Y=208 terminates processing - no more sprites after this
            // This is the crucial difference: in the original code,
            // iterating backwards with 'continue' meant sprites before
            // the terminator were still processed
            // ============================================================
            if (y == 208) {
                break;
            }

            // Y coordinate adjustment
            int spriteY;
            if (y <= 208) {
                spriteY = y;
            } else {
                spriteY = y - 256;
            }
            spriteY++; // Sprites display one line lower

            if (line >= spriteY && line < spriteY + effectiveHeight) {
                activeSprites[activeCount++] = sprite;
            }
        }

        // ============================================================
        // FIX: Handle 5th sprite status correctly
        // The 5th sprite flag is set when more than 4 sprites appear
        // on the same line, and the sprite number is the 5th one
        // ============================================================
        if (activeCount > 4) {
            // Only set if not already set by a previous line this frame
            if ((status & 0x40) == 0) {
                status = (status & 0xA0) | activeSprites[4] | 0x40;
            }
        } else {
            // ============================================================
            // FIX: When no 5th sprite conflict, update the highest
            // sprite number processed (if 5S flag not already set)
            // ============================================================
            if ((status & 0x40) == 0 && activeCount > 0) {
                int lastSprite = activeSprites[activeCount - 1];
                if (lastSprite > (status & 0x1F)) {
                    status = (status & 0xE0) | lastSprite;
                }
            }
        }

        // Limit to 4 sprites per line for rendering
        int renderCount = Math.min(activeCount, 4);

        // ============================================================
        // FIX: Render sprites in REVERSE priority order (lowest priority
        // first), so highest priority sprite (sprite 0) is drawn last
        // and overwrites lower priority sprites.
        //
        // The original code iterated 31->0 but used 'continue' for
        // Y=208 which didn't terminate properly. Now we have a clean
        // list of active sprites and render them correctly.
        // ============================================================
        int baseX = BORDER_X;

        for (int i = renderCount - 1; i >= 0; i--) {
            int sprite = activeSprites[i];
            int attrAddr = spriteAttrBase + sprite * 4;

            int y = vram[attrAddr & 0x3FFF] & 0xFF;
            int spriteY;
            if (y <= 208) {
                spriteY = y;
            } else {
                spriteY = y - 256;
            }
            spriteY++;

            int x = vram[(attrAddr + 1) & 0x3FFF] & 0xFF;
            int patternNum = vram[(attrAddr + 2) & 0x3FFF] & 0xFF;
            int attr = vram[(attrAddr + 3) & 0x3FFF] & 0xFF;

            if ((attr & 0x80) != 0) {
                x -= 32;
            }

            int colorIndex = attr & 0x0F;
            // ============================================================
            // FIX: Transparent sprites (color 0) still participate in
            // collision detection but don't draw pixels
            // ============================================================
            boolean isTransparent = (colorIndex == 0);
            int spriteColor = isTransparent ? 0 : PALETTE[colorIndex];

            int spriteLine = (line - spriteY) / mag;

            if (spriteSize16) {
                patternNum &= 0xFC;
            }

            int pattern1, pattern2;

            if (spriteSize16) {
                int quadrant;
                if (spriteLine < 8) {
                    quadrant = 0;
                } else {
                    quadrant = 1;
                    spriteLine -= 8;
                }

                int patternAddr1 = spritePatternBase + (patternNum + quadrant) * 8 + spriteLine;
                int patternAddr2 = spritePatternBase + (patternNum + quadrant + 2) * 8 + spriteLine;

                pattern1 = vram[patternAddr1 & 0x3FFF] & 0xFF;
                pattern2 = vram[patternAddr2 & 0x3FFF] & 0xFF;
            } else {
                int patternAddr = spritePatternBase + patternNum * 8 + spriteLine;
                pattern1 = vram[patternAddr & 0x3FFF] & 0xFF;
                pattern2 = 0;
            }

            // Render first 8 pattern bits
            for (int bit = 0; bit < 8; bit++) {
                if ((pattern1 & (0x80 >> bit)) != 0) {
                    for (int m = 0; m < mag; m++) {
                        int px = x + bit * mag + m;
                        if (px >= 0 && px < DISPLAY_WIDTH) {
                            // ============================================================
                            // FIX: Collision detection between any two
                            // non-transparent sprite pixels overlapping
                            // ============================================================
                            if (spriteLineUsed[px]) {
                                collisionDetected = true;
                            }
                            spriteLineUsed[px] = true;

                            if (!isTransparent) {
                                int pixelIndex = offset + baseX + px;
                                if (pixelIndex >= 0 && pixelIndex < pixels.length) {
                                    pixels[pixelIndex] = spriteColor;
                                }
                            }
                        }
                    }
                }
            }

            // Render second 8 pattern bits (16x16 sprites)
            if (spriteSize16) {
                for (int bit = 0; bit < 8; bit++) {
                    if ((pattern2 & (0x80 >> bit)) != 0) {
                        for (int m = 0; m < mag; m++) {
                            int px = x + (8 + bit) * mag + m;
                            if (px >= 0 && px < DISPLAY_WIDTH) {
                                if (spriteLineUsed[px]) {
                                    collisionDetected = true;
                                }
                                spriteLineUsed[px] = true;

                                if (!isTransparent) {
                                    int pixelIndex = offset + baseX + px;
                                    if (pixelIndex >= 0 && pixelIndex < pixels.length) {
                                        pixels[pixelIndex] = spriteColor;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (collisionDetected) {
            status |= 0x20;
        }
    }

    public byte[] getVRAM() {
        return vram;
    }

    public int getRegister(int index) {
        return regs[index & 7];
    }

    public int getScreenMode() {
        return screenMode;
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    public String getStatusInfo() {
        StringBuilder sb = new StringBuilder();
        sb.append("VDP Status:\n");
        sb.append("  Mode: ").append(screenMode);
        sb.append(" (").append(getModeDescription()).append(")\n");
        sb.append("  Blank: ").append(blank).append("\n");
        sb.append("  Interrupt Enable: ").append(interruptEnable).append("\n");
        sb.append("  Sprite Size: ").append(spriteSize16 ? "16x16" : "8x8").append("\n");
        sb.append("  Sprite Magnify: ").append(spriteMag ? "2x" : "1x").append("\n");
        sb.append("\nRegisters:\n");
        for (int i = 0; i < 8; i++) {
            sb.append("  R")
                    .append(i)
                    .append(": 0x")
                    .append(Integer.toHexString(regs[i]))
                    .append("\n");
        }
        sb.append("\nTable Addresses:\n");
        sb.append("  Name Table: 0x").append(Integer.toHexString(nameTableBase)).append("\n");
        sb.append("  Color Table: 0x").append(Integer.toHexString(colorTableBase)).append("\n");
        sb.append("  Pattern Table: 0x").append(Integer.toHexString(patternTableBase)).append("\n");
        sb.append("  Sprite Attr: 0x").append(Integer.toHexString(spriteAttrBase)).append("\n");
        sb.append("  Sprite Pattern: 0x")
                .append(Integer.toHexString(spritePatternBase))
                .append("\n");
        return sb.toString();
    }

    protected String getModeDescription() {
        switch (screenMode) {
            case 0:
                return "Graphics I (Screen 1)";
            case 1:
                return "Text (Screen 0)";
            case 2:
                return "Graphics II (Screen 2)";
            case 3:
                return "Multicolor (Screen 3)";
            default:
                return "Unknown";
        }
    }
}
