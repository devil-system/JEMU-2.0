/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      PcW16 (Anne) 640x480 roller-RAM renderer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw16;

import java.util.Arrays;
import jemu.ui.Display;

/**
 * PcW16 (Anne) 640x480 roller-RAM renderer.
 *
 * <p>The roller table lives at DRAM offset 0xFC00 (fixed in the ASIC, same in MAME and ANNE): two
 * bytes per line, 480 lines. Bits 0-13 hold the line's base address shifted right by 4, bits 14-15
 * select the pixel depth for that line: 0 = 640 px 1bpp, 1 = 320 px 2bpp, 2/3 = 160 px 4bpp. Each
 * line fetches 80 bytes; only the low 16 bits of the fetch address wrap.
 *
 * <p>Video control (written via port F7): bits 0-4 border colour, bit 6 = blank, bit 7 = reverse
 * video.
 */
public final class PCW16Video {
    public static final int WIDTH = 640;
    public static final int HEIGHT = 480;
    public static final int ROLLER_OFFSET = 0xfc00;

    /** Fixed 32-entry palette (MAME pcw16_v.cpp). */
    private static final int[] PALETTE = {
        0xff808080, 0xff808080, 0xff008080, 0xff008080,
        0xff808080, 0xff808080, 0xffff8080, 0xffff8080,
        0xff000080, 0xff000000, 0xff0080ff, 0xff0000ff,
        0xff008000, 0xff00ff00, 0xff00ff80, 0xff00ffff,
        0xffff0080, 0xffff00ff, 0xffff80ff, 0xffff00ff,
        0xffff8000, 0xffffff00, 0xffffff80, 0xffffffff,
        0xff800080, 0xff800000, 0xff8080ff, 0xff8000ff,
        0xff808000, 0xff80ff00, 0xff80ff80, 0xff80ffff
    };

    private final PCW16Memory memory;
    private final int[] pens = new int[16];
    private Display display;
    private int videoControl;

    public PCW16Video(PCW16Memory memory) {
        this.memory = memory;
    }

    public void setDisplay(Display value) {
        display = value;
    }

    public void reset() {
        videoControl = 0;
        for (int i = 0; i < 16; i++) {
            pens[i] = i;
        }
    }

    /** Port E0-EF: palette pens select one of the 32 fixed colours. */
    public void setPaletteEntry(int index, int value) {
        pens[index & 0x0f] = value & 31;
    }

    /** Port F7 write. */
    public void setVideoControl(int value) {
        videoControl = value & 0xff;
    }

    public void frame() {
        if (display == null) {
            return;
        }
        int[] pixels = display.getPixels();
        if (pixels == null || pixels.length < WIDTH * HEIGHT) {
            return;
        }
        int border = PALETTE[pens[videoControl & 31] & 31];
        if ((videoControl & 0x40) == 0) {
            Arrays.fill(pixels, border);
            return;
        }
        boolean reverse = (videoControl & 0x80) != 0;
        byte[] ram = memory.getRAM();
        int roller = ROLLER_OFFSET;
        for (int y = 0; y < HEIGHT; y++, roller += 2) {
            int scanline = (ram[roller] & 0xff) | ((ram[roller + 1] & 0xff) << 8);
            int address = (scanline & 0x3fff) << 4;
            int upper = address & ~0xffff;
            int mode = (scanline >> 14) & 3;
            int row = y * WIDTH;
            int x = 0;
            for (int b = 0; b < 80; b++) {
                int data = ram[address] & 0xff;
                switch (mode) {
                    case 0:
                        { // 640 px, 1 bpp
                            int c0 = pen(reverse ? 1 : 0);
                            int c1 = pen(reverse ? 0 : 1);
                            for (int bit = 7; bit >= 0; bit--) {
                                pixels[row + x++] = ((data >> bit) & 1) != 0 ? c1 : c0;
                            }
                            break;
                        }
                    case 1:
                        { // 320 px, 2 bpp
                            for (int pair = 3; pair >= 0; pair--) {
                                int color = pen((data >> (pair * 2)) & 3);
                                pixels[row + x++] = color;
                                pixels[row + x++] = color;
                            }
                            break;
                        }
                    default:
                        { // 160 px, 4 bpp
                            int color = pen((data >> 4) & 0x0f);
                            for (int i = 0; i < 4; i++) {
                                pixels[row + x++] = color;
                            }
                            color = pen(data & 0x0f);
                            for (int i = 0; i < 4; i++) {
                                pixels[row + x++] = color;
                            }
                            break;
                        }
                }
                address = ((address + 1) & 0xffff) | upper;
            }
        }
    }

    private int pen(int index) {
        return PALETTE[pens[index & 0x0f] & 31];
    }
}
