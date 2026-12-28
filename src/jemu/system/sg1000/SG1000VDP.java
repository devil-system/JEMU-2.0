/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TMS9918A-compatible video display processor used by the SG-1000.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.sg1000;

import java.awt.Dimension;
import java.util.Arrays;
import jemu.core.renderer.Renderer;
import jemu.ui.Display;

/**
 * TMS9918A-compatible video display processor used by the SG-1000.
 *
 * <p>The SG-1000 uses the 256 x 192 graphics modes of the TMS9918A. This implementation covers the
 * four normal screen modes, the 16-colour palette, VRAM read/write latching, the 4-sprites-per-line
 * rule, sprite collision status, and the vertical-blank interrupt.
 */
public class SG1000VDP extends Renderer implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public static final int WIDTH = 256;
    public static final int HEIGHT = 192;
    private static final Dimension DISPLAY_SIZE = new Dimension(WIDTH, HEIGHT);

    /**
     * SG-1000/TMS9918 composite-reference palette, in colour-index order.
     *
     * <p>These are the muted RGB values used by the SG-1000 reference frames. They are deliberately
     * not the more saturated SMS-compatible palette often found in Master System VDP
     * implementations.
     */
    public static final int[] PALETTE = {
        0xFF000000, 0xFF000000, 0xFF21C842, 0xFF88D57C,
        0xFF6A5BFF, 0xFF9F91FF, 0xFFBE6F54, 0xFF6ACEEF,
        0xFFDC7855, 0xFFFC9A79, 0xFFCAD34E, 0xFFD8DF82,
        0xFF21B03B, 0xFFC95BBA, 0xFFCCCCCC, 0xFFFFFFFF
    };

    private static final int VRAM_SIZE = 0x4000;
    private static final int VBLANK_LINE = HEIGHT;

    private final SG1000 machine;
    private final byte[] vram = new byte[VRAM_SIZE];
    private final int[] registers = new int[8];
    private final int[] localPixels = new int[WIDTH * HEIGHT];

    private int status;
    private int address;
    private int commandByte;
    private boolean commandPending;
    private int readBuffer;
    private int currentLine;
    private boolean rendering = true;

    public SG1000VDP(SG1000 machine) {
        super("SG-1000 TMS9918A VDP");
        this.machine = machine;
        pixels = localPixels;
        reset();
    }

    @Override
    public void setDisplay(Display value) {
        display = value;
        if (value == null) {
            pixels = localPixels;
        } else {
            int[] target = value.getPixels();
            pixels = target != null && target.length >= WIDTH * HEIGHT ? target : localPixels;
        }
    }

    @Override
    public void reset() {
        Arrays.fill(vram, (byte) 0);
        Arrays.fill(registers, 0);
        Arrays.fill(localPixels, PALETTE[0]);
        status = 0;
        address = 0;
        commandByte = 0;
        commandPending = false;
        readBuffer = 0;
        currentLine = 0;

        // SG-1000 hardware has the 16 KiB VRAM configuration fitted. The
        // display remains blank until the program sets R1 bit 6.
        registers[1] = 0x80;
        updateInterrupt();
    }

    public void setRendering(boolean value) {
        rendering = value;
    }

    public Dimension getDisplaySize(boolean large) {
        return DISPLAY_SIZE;
    }

    // ---------------------------------------------------------------------
    // VDP ports
    // ---------------------------------------------------------------------

    /** Write to VDP data port (SG-1000 port BE). */
    public void dataWrite(int value) {
        boardRegisters.transfer(-1);
        value &= 0xFF;
        commandPending = false;
        vram[address & vramAddressMask()] = (byte) value;
        readBuffer = value;
        address = (address + 1) & 0x3FFF;
    }

    /** Read from VDP data port, including the TMS9918A read-ahead buffer. */
    public int dataRead() {
        boardRegisters.transfer(1);
        commandPending = false;
        int result = readBuffer;
        readBuffer = vram[address & vramAddressMask()] & 0xFF;
        address = (address + 1) & 0x3FFF;
        return result;
    }

    /** Write to VDP control port (SG-1000 port BF). */
    public void controlWrite(int value) {
        boardRegisters.transfer(-1);
        value &= 0xFF;
        if (!commandPending) {
            commandByte = value;
            commandPending = true;
            return;
        }

        commandPending = false;
        if ((value & 0x80) != 0) {
            int register = value & 0x07;
            registers[register] = commandByte & 0xFF;
            updateRegister(register);
            return;
        }

        address = (commandByte | ((value & 0x3F) << 8)) & 0x3FFF;
        if ((value & 0x40) == 0) {
            // A read command preloads the first byte; the CPU receives it on
            // the following data-port read.
            readBuffer = vram[address & vramAddressMask()] & 0xFF;
            address = (address + 1) & 0x3FFF;
        }
    }

    /** Read and acknowledge the VDP status register. */
    public int controlRead() {
        boardRegisters.transfer(1);
        commandPending = false;
        int result = status;
        status &= 0x5F; // clear VBlank and collision; retain fifth-sprite flag
        updateInterrupt();
        return result;
    }

    private void updateRegister(int register) {
        if (register == 1) {
            updateInterrupt();
        }
    }

    public int getStatus() {
        return status;
    }

    public int getRegister(int index) {
        return registers[index & 7];
    }

    public byte[] getVRAM() {
        return vram;
    }

    public int getVCount() {
        return currentLine & 0xFF;
    }

    // ---------------------------------------------------------------------
    // Timing and rendering
    // ---------------------------------------------------------------------

    /**
     * Draw one active scanline. The SG-1000 timing source calls this at 228 Z80 cycles per line,
     * just like the related Sega video hardware.
     */
    public void drawLine(int line) {
        currentLine = line;
        if (!rendering || pixels == null || line < 0 || line >= HEIGHT) {
            return;
        }

        int offset = line * WIDTH;
        if (offset + WIDTH > pixels.length) {
            return;
        }

        int background = registers[7] & 0x0F;
        if ((registers[1] & 0x40) == 0) {
            Arrays.fill(pixels, offset, offset + WIDTH, PALETTE[background]);
            return;
        }

        int mode = getScreenMode();
        switch (mode) {
            case 1:
                drawTextLine(line, offset);
                break;
            case 2:
                drawGraphics2Line(line, offset);
                break;
            case 3:
                drawMulticolorLine(line, offset);
                break;
            default:
                drawGraphics1Line(line, offset);
                break;
        }

        drawSprites(line, offset);
    }

    /** Signal scanline events. TMS9918A has a frame interrupt, not a line IRQ. */
    public void interrupts(int line) {
        currentLine = line;
        if (line == 0) {
            // The fifth-sprite indicator is frame scoped. Collision remains
            // latched until the status port is read.
            status &= 0x20;
        }
        if (line == VBLANK_LINE) {
            status |= 0x80;
            updateInterrupt();
        }
    }

    public int getScreenMode() {
        if ((registers[1] & 0x10) != 0) return 1; // text
        if ((registers[1] & 0x08) != 0) return 3; // multicolor
        if ((registers[0] & 0x02) != 0) return 2; // graphics II
        return 0; // graphics I
    }

    private void updateInterrupt() {
        if (machine == null) return;
        if ((registers[1] & 0x20) != 0 && (status & 0x80) != 0) {
            machine.updateVDPInterrupt();
        } else {
            machine.clearVDPInterrupt();
        }
    }

    private int nameTableBase() {
        return (registers[2] & 0x0F) << 10;
    }

    private int colorTableBase() {
        return getScreenMode() == 2 ? (registers[3] & 0x80) << 6 : registers[3] << 6;
    }

    private int patternTableBase() {
        return getScreenMode() == 2 ? (registers[4] & 0x04) << 11 : (registers[4] & 0x07) << 11;
    }

    /** Address mask used by the split Graphics II pattern table. */
    private int graphics2PatternMask() {
        return ((registers[4] & 0x03) << 11) | 0x07FF;
    }

    /** Address mask used by the split Graphics II colour table. */
    private int graphics2ColorMask() {
        return ((registers[3] & 0x7F) << 6) | 0x003F;
    }

    /** TMS colour zero is transparent in the table-based graphics modes. */
    private int colour(int index) {
        index &= 0x0F;
        return PALETTE[index == 0 ? (registers[7] & 0x0F) : index];
    }

    private int spriteAttributeBase() {
        return (registers[5] & 0x7F) << 7;
    }

    private int spritePatternBase() {
        return (registers[6] & 0x07) << 11;
    }

    private int vramAddressMask() {
        return (registers[1] & 0x80) != 0 ? 0x3FFF : 0x0FFF;
    }

    private int vram(int index) {
        return vram[index & vramAddressMask()] & 0xFF;
    }

    private void drawGraphics1Line(int line, int offset) {
        int name = nameTableBase();
        int color = colorTableBase();
        int pattern = patternTableBase();
        int tileRow = line >> 3;
        int patternRow = line & 7;

        for (int tileX = 0; tileX < 32; tileX++) {
            int tile = vram(name + tileRow * 32 + tileX);
            int patternByte = vram(pattern + tile * 8 + patternRow);
            int colors = vram(color + (tile >> 3));
            int foreground = (colors >> 4) & 0x0F;
            int background = colors & 0x0F;
            int x = tileX << 3;
            for (int bit = 0; bit < 8; bit++) {
                int index = (patternByte & (0x80 >> bit)) != 0 ? foreground : background;
                pixels[offset + x + bit] = colour(index);
            }
        }
    }

    private void drawGraphics2Line(int line, int offset) {
        int name = nameTableBase();
        int color = colorTableBase();
        int pattern = patternTableBase();
        int tileRow = line >> 3;
        int patternRow = line & 7;
        int zone = tileRow >> 3; // three 64-line zones in Graphics II

        for (int tileX = 0; tileX < 32; tileX++) {
            int tile = vram(name + tileRow * 32 + tileX);
            int byteOffset = ((tile + (zone << 8)) << 3) + patternRow;
            int patternAddress = pattern + (byteOffset & graphics2PatternMask());
            int colorAddress = color + (byteOffset & graphics2ColorMask());
            int patternByte = vram(patternAddress);
            int colors = vram(colorAddress);
            int foreground = (colors >> 4) & 0x0F;
            int background = colors & 0x0F;
            int x = tileX << 3;
            for (int bit = 0; bit < 8; bit++) {
                int index = (patternByte & (0x80 >> bit)) != 0 ? foreground : background;
                pixels[offset + x + bit] = colour(index);
            }
        }
    }

    private void drawMulticolorLine(int line, int offset) {
        int name = nameTableBase();
        int pattern = patternTableBase();
        int tileRow = line >> 3;
        int subRow = (line >> 2) & 1;
        // A multicolour pattern byte covers four display scanlines.
        int patternRow = (tileRow & 0x03) * 2 + subRow;

        for (int tileX = 0; tileX < 32; tileX++) {
            int tile = vram(name + tileRow * 32 + tileX);
            int data = vram(pattern + tile * 8 + patternRow);
            int x = tileX << 3;
            int left = (data >> 4) & 0x0F;
            int right = data & 0x0F;
            for (int bit = 0; bit < 4; bit++) {
                pixels[offset + x + bit] = colour(left);
                pixels[offset + x + 4 + bit] = colour(right);
            }
        }
    }

    private void drawTextLine(int line, int offset) {
        int background = registers[7] & 0x0F;
        Arrays.fill(pixels, offset, offset + WIDTH, colour(background));
        int name = nameTableBase();
        int pattern = patternTableBase();
        int row = line & 7;
        int tileRow = line >> 3;
        int foreground = (registers[7] >> 4) & 0x0F;

        for (int tileX = 0; tileX < 40; tileX++) {
            int tile = vram(name + tileRow * 40 + tileX);
            int data = vram(pattern + tile * 8 + row);
            int x = 8 + tileX * 6;
            for (int bit = 0; bit < 6; bit++) {
                pixels[offset + x + bit] =
                        colour((data & (0x80 >> bit)) != 0 ? foreground : background);
            }
        }
    }

    private void drawSprites(int line, int offset) {
        int table = spriteAttributeBase();
        int spriteHeight = (registers[1] & 0x02) != 0 ? 16 : 8;
        int magnification = (registers[1] & 0x01) != 0 ? 2 : 1;
        int height = spriteHeight * magnification;
        int[] active = new int[32];
        int activeCount = 0;

        for (int sprite = 0; sprite < 32; sprite++) {
            int y = vram(table + sprite * 4);
            if (y == 208) break;
            // TMS9918A sprite Y=0 is rendered on scanline 1.
            int spriteY = y < 224 ? y + 1 : y - 255;
            if (line >= spriteY && line < spriteY + height) {
                active[activeCount++] = sprite;
            }
        }

        if (activeCount > 4 && (status & 0x40) == 0) {
            status = (status & 0xA0) | 0x40 | (active[4] & 0x1F);
        }

        // Sprite 0 has highest priority. Render in reverse order so it is
        // the last sprite to claim an overlapping pixel.
        boolean[] occupied = new boolean[WIDTH];
        int renderCount = Math.min(activeCount, 4);
        for (int i = renderCount - 1; i >= 0; i--) {
            int sprite = active[i];
            int attr = table + sprite * 4;
            int y = vram(attr);
            int spriteY = y < 224 ? y + 1 : y - 255;
            int x = vram(attr + 1);
            int patternNumber = vram(attr + 2);
            int colour = vram(attr + 3) & 0x0F;
            if ((vram(attr + 3) & 0x80) != 0) x -= 32;
            boolean transparent = colour == 0;
            int spriteLine = (line - spriteY) / magnification;

            if (spriteHeight == 16) {
                patternNumber &= 0xFC;
            }
            // In 16x16 mode the line number runs from 0 to 15.  Adding
            // that line directly to the pattern address selects the next
            // 8x8 pattern for the lower half.  The right half is 16 bytes
            // farther on the same line.  Replacing this with a row modulo 8
            // repeats the upper half and makes sprites look truncated.
            int patternLineAddress = spritePatternBase() + (patternNumber << 3) + spriteLine;
            int left = vram(patternLineAddress);
            drawSpriteBits(
                    line,
                    offset,
                    x,
                    spriteLine,
                    magnification,
                    left,
                    colour,
                    transparent,
                    occupied);
            if (spriteHeight == 16) {
                int right = vram(patternLineAddress + 16);
                drawSpriteBits(
                        line,
                        offset,
                        x + 8 * magnification,
                        spriteLine,
                        magnification,
                        right,
                        colour,
                        transparent,
                        occupied);
            }
        }
    }

    private void drawSpriteBits(
            int line,
            int offset,
            int x,
            int spriteLine,
            int magnification,
            int bits,
            int colour,
            boolean transparent,
            boolean[] occupied) {
        for (int bit = 0; bit < 8; bit++) {
            if ((bits & (0x80 >> bit)) == 0) continue;
            for (int magnified = 0; magnified < magnification; magnified++) {
                int pixelX = x + bit * magnification + magnified;
                if (pixelX < 0 || pixelX >= WIDTH) continue;
                // Colour zero is transparent: it neither draws nor
                // participates in sprite collision detection.
                if (transparent) continue;
                if (occupied[pixelX]) status |= 0x20;
                occupied[pixelX] = true;
                pixels[offset + pixelX] = PALETTE[colour];
            }
        }
    }
}
