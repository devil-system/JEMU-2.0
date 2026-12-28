/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Generates ZX80/ZX81 video output and monitor synchronization.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.zx;

import jemu.core.device.memory.*;
import jemu.core.renderer.*;

/** ZX80/ZX81 Video Renderer - Stabiles HSync */
public class Renderer extends MonitorRenderer {

    public static final int WHITE = 0xFFFFFF;
    public static final int BLACK = 0x000000;

    public static final int SCR_ROWS = 216;
    public static final int SCR_START = 20;
    public static final int SCR_WIDTH = 320; // Pixel pro Zeile

    protected Memory memory;
    protected int col = 0;
    protected int scan = 0;
    protected int pairs = 0;
    protected int data = 0;
    protected int hsync = 0;
    protected boolean scanReset = false;
    protected boolean frameSkip = false;
    protected boolean zx81 = false;
    protected boolean nmiEnabled = false;
    protected boolean nmiRequired = false;
    protected int nmiCount = 0;
    protected ZX zx;
    protected Z80 z80;

    // Zeilenbasierte Pixel-Verwaltung
    protected int currentLine = 0; // Aktuelle Bildschirmzeile (0-215)
    protected int linePixel = 0; // Aktuelles Pixel in der Zeile (0-319)

    protected static int[] pixdata = new int[0x800];

    static {
        for (int i = 0; i < 0x100; i++) {
            // pairs nach Dekrement: 0x300, 0x200, 0x100, 0x000
            // +0x000 = linkes Pixel, +0x400 = rechtes Pixel

            // Erstes Paar (pairs=0x300): Bits 7, 6
            pixdata[0x300 + i] = (i & 0x80) == 0 ? WHITE : BLACK;
            pixdata[0x700 + i] = (i & 0x40) == 0 ? WHITE : BLACK;

            // Zweites Paar (pairs=0x200): Bits 5, 4
            pixdata[0x200 + i] = (i & 0x20) == 0 ? WHITE : BLACK;
            pixdata[0x600 + i] = (i & 0x10) == 0 ? WHITE : BLACK;

            // Drittes Paar (pairs=0x100): Bits 3, 2
            pixdata[0x100 + i] = (i & 0x08) == 0 ? WHITE : BLACK;
            pixdata[0x500 + i] = (i & 0x04) == 0 ? WHITE : BLACK;

            // Viertes Paar (pairs=0x000): Bits 1, 0
            pixdata[0x000 + i] = (i & 0x02) == 0 ? WHITE : BLACK;
            pixdata[0x400 + i] = (i & 0x01) == 0 ? WHITE : BLACK;
        }
    }

    public Renderer(ZX zx, Z80 z80, Memory memory) {
        super("ZX Renderer");
        this.zx = zx;
        this.z80 = z80;
        this.memory = memory;
        setCycleFrequency(z80.getCyclesPerSecond());
    }

    public void charByte(int base, int ch) {
        data = memory.readByte(base + scan + ((ch & 0x3F) << 3));
        if ((ch & 0x80) != 0) {
            data ^= 0xFF;
        }
        pairs = 0x400;
    }

    public void hiResByte(int addr) {
        data = memory.readByte(addr);
        pairs = 0x400;
    }

    /** Schreibe ein Pixel an die korrekte Position im Framebuffer. */
    protected void writePixel(int color) {
        if (currentLine >= 0 && currentLine < SCR_ROWS && linePixel >= 0 && linePixel < SCR_WIDTH) {
            int offs = currentLine * SCR_WIDTH + linePixel;
            if (offs >= 0 && offs < pixels.length) {
                pixels[offs] = color;
            }
        }
        linePixel++;
    }

    @Override
    public void cycle() {
        debug = zx.getMode() != ZX.RUN;

        // Berechne aktuelle Bildschirmzeile aus monitorLine
        currentLine = monitorLine - SCR_START;

        boolean inVisibleLine = currentLine >= 0 && currentLine < SCR_ROWS && !frameSkip;
        boolean inVisibleCol = col >= 0 && col < 160;

        if (inVisibleLine && inVisibleCol) {
            if (pairs == 0) {
                writePixel(WHITE);
                writePixel(WHITE);
            } else {
                pairs -= 0x100;
                writePixel(pixdata[pairs + data]);
                writePixel(pixdata[pairs + 0x400 + data]);
            }
        } else if (pairs != 0) {
            pairs -= 0x100;
        }

        col++;
        clock();

        if (hsync > 0) {
            hsync--;
            if (hsync == 15 && !inVSync) {
                hSyncStart();
            }
            if (hsync == 0) {
                scan = scanReset ? 0 : (scan + 1) & 0x07;
                if (!inVSync) {
                    hSyncEnd();
                }
            }
        }

        if (++nmiCount == 192) {
            nmiRequired = nmiEnabled;
            if (nmiEnabled && !inVSync) {
                hSyncStart();
                hsync = 15;
            }
        } else if (nmiCount == 207) {
            nmiCount = 0;
            nmiRequired = false;
        }

        if (nmiRequired) {
            z80.setNMIPending(true);
        }
    }

    @Override
    public void hSync() {
        if (zx.getMode() != ZX.RUN) {
            System.out.println(
                    "hSync(): col="
                            + col
                            + ", row="
                            + monitorLine
                            + ", currentLine="
                            + currentLine
                            + ", linePixel="
                            + linePixel);
        }

        // Fülle Rest der Zeile mit Weiß (falls nötig)
        if (currentLine >= 0 && currentLine < SCR_ROWS && !frameSkip) {
            while (linePixel < SCR_WIDTH) {
                writePixel(WHITE);
            }
        }

        // Reset für nächste Zeile
        linePixel = 0;
        col = -40 + (hPos * 3) / (adder * 2);
    }

    @Override
    public void setInterrupt(int mask) {
        debug = zx.getMode() != ZX.RUN;
        hsync = 11 + 15;
    }

    @Override
    public void vSync(boolean interlace) {
        // Fülle restliche Zeilen falls nötig
        if (!frameSkip) {
            while (currentLine < SCR_ROWS) {
                while (linePixel < SCR_WIDTH) {
                    writePixel(WHITE);
                }
                linePixel = 0;
                currentLine++;
            }
        }

        currentLine = 0;
        linePixel = 0;
        zx.vsync();
    }

    @Override
    public int readPort(int port) {
        vSyncStart();
        scanReset = true;
        scan = 0;
        return 0xFF;
    }

    @Override
    public void writePort(int port, int value) {
        scanReset = false;
        vSyncEnd();

        if (zx81) {
            if ((port & 0x01) == 0) {
                nmiEnabled = true;
                nmiRequired = nmiCount >= 192;
                if (nmiRequired && hsync == 0) {
                    hsync = 15;
                }
                if (nmiRequired) {
                    z80.setNMIPending(true);
                }
            } else if ((port & 0x02) == 0) {
                nmiEnabled = false;
                nmiRequired = false;
            }
        }
    }

    public void setFrameSkip(boolean value) {
        frameSkip = value;
        if (value) {
            pairs = 0;
        }
    }

    public void nmi() {
        debug = zx.getMode() != ZX.RUN;
        nmiRequired = false;
        if (z80.isInHalt()) {
            z80.cycle(207 - nmiCount + 1);
        }
        z80.nmi();
    }

    public void setZX81(boolean value) {
        zx81 = value;
    }
}
