/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TMS9918A-compatible 16 KiB video display processor for the TI-99/4A.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ti99;

import java.awt.Dimension;
import java.util.Arrays;
import jemu.core.renderer.Renderer;
import jemu.ui.Display;

/** TMS9918A-compatible 16 KiB video display processor for the TI-99/4A. */
public class TI99VDP extends Renderer implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public static final int WIDTH = 256;
    public static final int HEIGHT = 192;
    public static final int FRAME_WIDTH = 304, FRAME_HEIGHT = 240;
    public static final int BORDER_X = 24, BORDER_Y = 24;
    public static final int[] PALETTE = {
        0xff000000, 0xff000000, 0xff21c842, 0xff88d57c,
        0xff6a5bff, 0xff9f91ff, 0xffbe6f54, 0xff6aceef,
        0xffdc7855, 0xfffc9a79, 0xffcad34e, 0xffd8df82,
        0xff21b03b, 0xffc95bba, 0xffcccccc, 0xffffffff
    };

    protected final byte[] vram;
    protected final int[] registers;
    private final int[] localPixels = new int[FRAME_WIDTH * FRAME_HEIGHT];
    private final boolean[] spritePixels = new boolean[WIDTH];
    protected int status;
    protected int address;
    protected int commandByte;
    protected boolean commandPending;
    protected int readBuffer;
    protected int line;
    protected int lineCycles;
    private boolean rendering = true;
    private Runnable interruptAssert;
    private Runnable interruptClear;

    public TI99VDP() {
        this(0x4000, 8);
    }

    protected TI99VDP(int memorySize, int registerCount) {
        super("TI-99/4A TMS9918A VDP");
        vram = new byte[memorySize];
        registers = new int[registerCount];
        pixels = localPixels;
        reset();
    }

    public void setInterruptCallbacks(Runnable assertCallback, Runnable clearCallback) {
        interruptAssert = assertCallback;
        interruptClear = clearCallback;
    }

    @Override
    public void setDisplay(Display value) {
        display = value;
        if (value == null) {
            pixels = localPixels;
        } else {
            int[] target = value.getPixels();
            pixels =
                    target != null && target.length >= FRAME_WIDTH * FRAME_HEIGHT
                            ? target
                            : localPixels;
        }
        Arrays.fill(pixels, PALETTE[0]);
    }

    @Override
    public void reset() {
        Arrays.fill(vram, (byte) 0);
        Arrays.fill(registers, 0);
        Arrays.fill(localPixels, PALETTE[0]);
        if (pixels != localPixels && pixels != null && pixels.length >= WIDTH * HEIGHT) {
            Arrays.fill(pixels, PALETTE[0]);
        }
        status = 0;
        address = 0;
        commandByte = 0;
        commandPending = false;
        readBuffer = 0;
        line = 0;
        lineCycles = 0;
        // The normal console uses 16 KiB VRAM and initially blanks the screen.
        registers[1] = 0x00;
        updateInterrupt();
    }

    public Dimension getDisplaySize(boolean large) {
        return new Dimension(FRAME_WIDTH, FRAME_HEIGHT);
    }

    public byte[] getVRAM() {
        return vram;
    }

    public int getRegister(int index) {
        return registers[index & 7];
    }

    public int getStatus() {
        return status;
    }

    public int getCurrentLine() {
        return line;
    }

    public void setRendering(boolean value) {
        rendering = value;
    }

    public int readData() {
        boardRegisters.transfer(1);
        commandPending = false;
        int result = readBuffer & 0xff;
        readBuffer = vram[address & 0x3fff] & 0xff;
        address = (address + 1) & 0x3fff;
        return result;
    }

    public int readStatus() {
        boardRegisters.transfer(1);
        commandPending = false;
        int result = status & 0xff;
        status &= 0x1f;
        updateInterrupt();
        return result;
    }

    public void writeData(int value) {
        boardRegisters.transfer(-1);
        commandPending = false;
        vram[address & 0x3fff] = (byte) value;
        address = (address + 1) & 0x3fff;
    }

    /** TI VDP control port: first byte is the low address byte. */
    public void writeAddress(int value) {
        boardRegisters.transfer(-1);
        value &= 0xff;
        if (!commandPending) {
            commandByte = value;
            commandPending = true;
            return;
        }
        commandPending = false;
        if ((value & 0x80) != 0) {
            registers[value & 7] = commandByte;
            updateInterrupt();
            return;
        }
        address = (commandByte | ((value & 0x3f) << 8)) & 0x3fff;
        if ((value & 0x40) == 0) {
            readBuffer = vram[address] & 0xff;
            address = (address + 1) & 0x3fff;
        }
    }

    /**
     * Advance the VDP clock. The return value marks the end of a frame; the owning computer
     * performs presentation and timing synchronization there, just like the other JEMU video
     * systems.
     */
    public boolean tick(int cycles) {
        boolean frameComplete = false;
        lineCycles += cycles * 60 * 262;
        while (lineCycles >= 3000000) {
            lineCycles -= 3000000;
            if (line < HEIGHT) drawLine(line);
            line++;
            if (line == HEIGHT) {
                status |= 0x80;
                updateInterrupt();
            }
            if (line >= 262) {
                line = 0;
                // Interrupt and sprite flags remain latched until status is read.
                frameComplete = true;
            }
        }
        return frameComplete;
    }

    protected void updateInterrupt() {
        if ((registers[1] & 0x20) != 0 && (status & 0x80) != 0) {
            if (interruptAssert != null) interruptAssert.run();
        } else if (interruptClear != null) interruptClear.run();
    }

    private int nameBase() {
        return (registers[2] & 0x0f) << 10;
    }

    private int colorBase() {
        return (registers[3] & 0xff) << 6;
    }

    private int patternBase() {
        return (registers[4] & 7) << 11;
    }

    private int vram(int address) {
        return vram[address & 0x3fff] & 0xff;
    }

    protected int paletteColor(int index) {
        return PALETTE[index & 15];
    }

    private int colour(int index) {
        return paletteColor(index == 0 ? registers[7] & 15 : index);
    }

    protected void drawLine(int y) {
        if (!rendering || pixels == null) return;
        int off = (y + BORDER_Y) * FRAME_WIDTH + BORDER_X;
        int backdrop = paletteColor(registers[7] & 15);
        if (y == 0) Arrays.fill(pixels, 0, BORDER_Y * FRAME_WIDTH, backdrop);
        if (y == HEIGHT - 1)
            Arrays.fill(
                    pixels,
                    (BORDER_Y + HEIGHT) * FRAME_WIDTH,
                    FRAME_WIDTH * FRAME_HEIGHT,
                    backdrop);
        Arrays.fill(pixels, off - BORDER_X, off, backdrop);
        Arrays.fill(pixels, off + WIDTH, off + WIDTH + BORDER_X, backdrop);
        if ((registers[1] & 0x40) == 0) {
            Arrays.fill(pixels, off, off + WIDTH, paletteColor(registers[7] & 15));
            return;
        }
        int mode =
                ((registers[1] & 0x10) != 0)
                        ? 1
                        : ((registers[1] & 0x08) != 0) ? 3 : ((registers[0] & 0x02) != 0) ? 2 : 0;
        if (mode == 1) drawText(y, off);
        else if (mode == 3) drawMulticolor(y, off);
        else drawGraphics(y, off, mode == 2);
        drawBitmapLayer(y, off);
        if (mode != 1) drawSprites(y, off);
    }

    protected void drawBitmapLayer(int y, int offset) {}

    private void drawGraphics(int y, int off, boolean graphics2) {
        int tileRow = y >>> 3;
        int row = y & 7;
        int name = nameBase();
        for (int tile = 0; tile < 32; tile++) {
            int code = vram(name + tileRow * 32 + tile);
            int pattern = patternBase() + (code << 3) + row;
            int offset = ((y & 0xc0) << 5) | (code << 3) | row;
            if (graphics2)
                pattern =
                        ((registers[4] & 4) << 11)
                                | (offset & (((registers[4] & 3) << 11) | 0x7ff));
            int bits = vram(pattern);
            int colours =
                    graphics2
                            ? vram(
                                    ((registers[3] & 0x80) << 6)
                                            | (offset & (((registers[3] & 0x7f) << 6) | 0x3f)))
                            : vram(colorBase() + (code >>> 3));
            int fg = (colours >>> 4) & 15, bg = colours & 15;
            for (int bit = 0; bit < 8; bit++)
                pixels[off + tile * 8 + bit] = colour(((bits & (0x80 >>> bit)) != 0) ? fg : bg);
        }
    }

    private void drawText(int y, int off) {
        int row = y >>> 3;
        int patternBase = patternBase();
        int name = nameBase();
        int fg = (registers[7] >>> 4) & 15;
        int bg = registers[7] & 15;
        Arrays.fill(pixels, off, off + WIDTH, colour(bg));
        for (int column = 0; column < 40; column++) {
            int code = vram(name + row * 40 + column);
            int bits = vram(patternBase + (code << 3) + (y & 7));
            for (int bit = 0; bit < 6; bit++)
                pixels[off + 8 + column * 6 + bit] =
                        colour(((bits & (0x80 >>> bit)) != 0) ? fg : bg);
        }
    }

    private void drawMulticolor(int y, int off) {
        int row = y >>> 3;
        int name = nameBase();
        int patternBase = patternBase();
        for (int tile = 0; tile < 32; tile++) {
            int code = vram(name + row * 32 + tile);
            int colour = vram(patternBase + (code << 3) + ((y & 0x1c) >>> 2));
            int left = colour >>> 4, right = colour & 15;
            for (int x = 0; x < 4; x++) pixels[off + tile * 8 + x] = colour(left);
            for (int x = 4; x < 8; x++) pixels[off + tile * 8 + x] = colour(right);
        }
    }

    private void drawSprites(int y, int off) {
        int table = (registers[5] & 0x7f) << 7;
        int patterns = (registers[6] & 7) << 11;
        Arrays.fill(spritePixels, false);
        int size = (registers[1] & 2) != 0 ? 16 : 8;
        int scale = (registers[1] & 1) != 0 ? 2 : 1;
        int visible = 0;
        for (int sprite = 0; sprite < 32; sprite++) {
            int attr = table + sprite * 4;
            int sy = vram(attr);
            if (sy == 0xd0) break;
            // Direct Y convention: normal values stay unchanged, while the
            // wrapped part of the 8-bit coordinate is represented by Y-256.
            if (sy >= 224) sy -= 256;
            sy++;
            if (y < sy || y >= sy + size * scale) continue;
            if (++visible > 4) {
                if ((status & 0x40) == 0) status = (status & 0xa0) | 0x40 | sprite;
                break;
            }
            int sx = vram(attr + 1);
            int pattern = vram(attr + 2);
            if (size == 16) pattern &= 0xfc;
            if ((vram(attr + 3) & 0x80) != 0) sx -= 32;
            int colour = vram(attr + 3) & 15;
            if (colour == 0) continue;
            int row = (y - sy) / scale;
            for (int bit = 0; bit < size * scale; bit++) {
                int x = sx + bit, px = bit / scale;
                int bits = vram(patterns + (pattern << 3) + row + (px >= 8 ? 16 : 0));
                if (x >= 0 && x < WIDTH && (bits & (0x80 >>> (px & 7))) != 0) {
                    if (spritePixels[x]) status |= 0x20;
                    else pixels[off + x] = paletteColor(colour);
                    spritePixels[x] = true;
                }
            }
        }
    }
}
