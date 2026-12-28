/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the TED hardware component for Commodore Plus/4.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.plus4;

import jemu.core.renderer.*;
import java.awt.*;
import jemu.system.c64.VICII;

/**
 * TED 7360/8360 - Text Edit Device Combined Video/Sound/Timer chip for Commodore Plus/4 and
 * C16/C116
 *
 * <p>Combines improved timer/IRQ/audio from refactored version with proven display logic from
 * original working version.
 *
 * <p>For C16 (16KB RAM), video fetches use mirrored RAM addresses via memory.readVideoRAM() which
 * applies the RAM mask.
 */
public class TED extends Renderer {

    // ==================== Display Constants ====================
    public static final int SCREEN_WIDTH = 384;
    public static final int SCREEN_HEIGHT = 272;
    public static final int TOTAL_SCANLINES = 312;
    public static final int BORDER_H = 32;
    public static final int BORDER_V = 28;
    protected static final Dimension DISPLAY_SIZE = new Dimension(SCREEN_WIDTH, SCREEN_HEIGHT);

    // ==================== Palette ====================
    protected static final short[] PAL_RGB = {
        0, 0, 0, 40, 40, 40, 99, 15, 16, 0, 66, 64, 84, 7, 95, 0, 73, 0, 30, 31, 117, 46, 53, 0,
        85, 28, 0, 68, 40, 0, 24, 63, 0, 99, 6, 63, 0, 73, 34, 3, 47, 103, 48, 21, 118, 7, 70, 0,
        0, 0, 0, 55, 55, 55, 113, 29, 31, 0, 80, 79, 98, 22, 110, 11, 88, 0, 44, 45, 131, 60, 67, 0,
        100, 42, 1, 83, 54, 0, 39, 77, 0, 113, 20, 77, 0, 87, 48, 18, 61, 117, 62, 36, 132, 21, 84,
                0,
        0, 0, 0, 64, 64, 64, 123, 39, 40, 6, 89, 88, 108, 31, 119, 21, 97, 9, 54, 55, 141, 70, 77,
                0,
        109, 52, 11, 92, 63, 0, 48, 87, 0, 123, 30, 87, 3, 97, 57, 27, 71, 126, 72, 45, 142, 31, 94,
                0,
        0, 0, 0, 83, 83, 83, 142, 58, 59, 25, 109, 108, 127, 51, 139, 40, 116, 28, 73, 74, 160, 89,
                96, 6,
        128, 71, 30, 111, 83, 14, 68, 106, 8, 142, 49, 106, 22, 116, 77, 46, 90, 146, 91, 65, 161,
                50, 113, 18,
        0, 0, 0, 125, 125, 125, 183, 100, 101, 66, 150, 149, 168, 92, 180, 81, 158, 70, 114, 116,
                202, 130, 137, 47,
        170, 112, 72, 153, 124, 56, 109, 148, 50, 184, 91, 148, 64, 158, 118, 88, 132, 187, 132,
                106, 202, 91, 155, 60,
        0, 0, 0, 170, 170, 170, 228, 144, 146, 111, 195, 194, 213, 137, 225, 126, 203, 115, 159,
                160, 246, 175, 182, 92,
        215, 157, 117, 198, 169, 100, 154, 192, 94, 228, 135, 192, 108, 202, 163, 133, 176, 232,
                177, 151, 247, 136, 199, 104,
        0, 0, 0, 192, 192, 192, 251, 167, 168, 134, 217, 216, 236, 159, 247, 149, 225, 137, 182,
                183, 255, 198, 205, 115,
        237, 180, 139, 220, 191, 123, 176, 215, 117, 251, 158, 215, 131, 225, 185, 155, 199, 255,
                200, 173, 255, 159, 222, 127,
        0, 0, 0, 255, 255, 255, 255, 229, 230, 196, 255, 255, 255, 222, 255, 211, 255, 199, 244,
                245, 255, 255, 255, 177,
        255, 242, 201, 255, 254, 185, 239, 255, 179, 255, 220, 255, 193, 255, 248, 217, 255, 255,
                255, 236, 255, 221, 255, 189,
        0, 0, 0, 40, 40, 40, 99, 15, 16, 0, 66, 64, 84, 7, 95, 0, 73, 0, 30, 31, 117, 46, 53, 0,
        85, 28, 0, 68, 40, 0, 24, 63, 0, 99, 6, 63, 0, 73, 34, 3, 47, 103, 48, 21, 118, 7, 70, 0,
        0, 0, 0, 55, 55, 55, 113, 29, 31, 0, 80, 79, 98, 22, 110, 11, 88, 0, 44, 45, 131, 60, 67, 0,
        100, 42, 1, 83, 54, 0, 39, 77, 0, 113, 20, 77, 0, 87, 48, 18, 61, 117, 62, 36, 132, 21, 84,
                0,
        0, 0, 0, 64, 64, 64, 123, 39, 40, 6, 89, 88, 108, 31, 119, 21, 97, 9, 54, 55, 141, 70, 77,
                0,
        109, 52, 11, 92, 63, 0, 48, 87, 0, 123, 30, 87, 3, 97, 57, 27, 71, 126, 72, 45, 142, 31, 94,
                0,
        0, 0, 0, 83, 83, 83, 142, 58, 59, 25, 109, 108, 127, 51, 139, 40, 116, 28, 73, 74, 160, 89,
                96, 6,
        128, 71, 30, 111, 83, 14, 68, 106, 8, 142, 49, 106, 22, 116, 77, 46, 90, 146, 91, 65, 161,
                50, 113, 18,
        0, 0, 0, 125, 125, 125, 183, 100, 101, 66, 150, 149, 168, 92, 180, 81, 158, 70, 114, 116,
                202, 130, 137, 47,
        170, 112, 72, 153, 124, 56, 109, 148, 50, 184, 91, 148, 64, 158, 118, 88, 132, 187, 132,
                106, 202, 91, 155, 60,
        0, 0, 0, 170, 170, 170, 228, 144, 146, 111, 195, 194, 213, 137, 225, 126, 203, 115, 159,
                160, 246, 175, 182, 92,
        215, 157, 117, 198, 169, 100, 154, 192, 94, 228, 135, 192, 108, 202, 163, 133, 176, 232,
                177, 151, 247, 136, 199, 104,
        0, 0, 0, 192, 192, 192, 251, 167, 168, 134, 217, 216, 236, 159, 247, 149, 225, 137, 182,
                183, 255, 198, 205, 115,
        237, 180, 139, 220, 191, 123, 176, 215, 117, 251, 158, 215, 131, 225, 185, 155, 199, 255,
                200, 173, 255, 159, 222, 127,
        0, 0, 0, 255, 255, 255, 255, 229, 230, 196, 255, 255, 255, 222, 255, 211, 255, 199, 244,
                245, 255, 255, 255, 177,
        255, 242, 201, 255, 254, 185, 239, 255, 179, 255, 220, 255, 193, 255, 248, 217, 255, 255,
                255, 236, 255, 221, 255, 189
    };
    protected static final int[] PALETTE = new int[256];

    static {
        for (int i = 0; i < 256; i++) {
            int x = i * 3;
            PALETTE[i] =
                    0xFF000000
                            | ((PAL_RGB[x] & 0xFF) << 16)
                            | ((PAL_RGB[x + 1] & 0xFF) << 8)
                            | (PAL_RGB[x + 2] & 0xFF);
        }
    }

    protected final int col(int c) {
        return PALETTE[c & 0xFF];
    }

    // ==================== Timing Patterns ====================
    protected static final String TP_BO =
            "pppp-p-p-p-SFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFpRpRpRpRpRppppppppppppp";
    protected static final String TP_BE =
            "-p-p-p-p-p-SFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFSFpRpRpRpRpRp-p-p-p-p-p-p";
    protected static final String TP_NO =
            "pppp-p-p-p-pFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpRpRpRpRpRppppppppppppp";
    protected static final String TP_NE =
            "-p-p-p-p-p-pFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpFpRpRpRpRpRp-p-p-p-p-p-p";
    protected static final String TP_FO =
            "ppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppRpRpRpRpRppppppppppppp";
    protected static final String TP_FE =
            "-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-p-pRpRpRpRpRp-p-p-p-p-p-p";

    protected int[] tBO = new int[114], tBE = new int[114], tNO = new int[114];
    protected int[] tNE = new int[114], tFO = new int[114], tFE = new int[114];
    protected int cBO, cBE, cNO, cNE, cFO, cFE;
    protected int[] curTiming;
    protected int cyclesPerScanline;

    private static int parseTiming(String p, int[] o) {
        int pos = 207, c = 0;
        for (int i = 0; i < p.length() && i < 114; i++) {
            if (p.charAt(i) == 'p') {
                o[c++] = pos;
            }
            pos += 2;
            if (pos >= 228) {
                pos -= 228;
            }
        }
        return c;
    }

    // ==================== Components ====================
    protected Plus4 plus4;
    protected Plus4Memory memory;
    protected TEDAudio audio;

    // ==================== Timer State (improved) ====================
    protected int timer1State;
    protected int timer1ReloadValue;
    protected int timer2State;
    protected int timer3State;
    protected boolean timer1Run;
    protected boolean timer2Run;
    protected boolean timer3Run;

    // ==================== Video State (original proven logic) ====================
    protected int currentScanline;
    protected int cycleCounter;
    protected int screenPixelOffset;
    protected int charRowCounter;
    protected int verticalScrollCounter;
    protected int horizontalScrollShadow;
    protected int flashCounter;
    protected int frameCounter;
    protected int displayEnabled;
    protected int badlineFlag;
    protected int lastHorizontalPos;

    // ==================== IRQ State (improved) ====================
    protected boolean prvRasterIRQState;

    // ==================== Character Buffers ====================
    protected int[] charLineBuffer = new int[40];
    protected int[] colorLineBuffer = new int[40];

    // ==================== Audio State ====================
    protected int soundCycleCounter;
    protected int samplePosition;

    // ==================== Rendering ====================
    protected boolean rendering = true;
    int frameEvent = 0;

    // ==================== Constructor ====================
    public TED(Plus4 plus4, int frameEvent) {
        super("TED 7360/8360");
        this.frameEvent = frameEvent;
        this.plus4 = plus4;
        this.audio = new TEDAudio();
        cBO = parseTiming(TP_BO, tBO);
        cBE = parseTiming(TP_BE, tBE);
        cNO = parseTiming(TP_NO, tNO);
        cNE = parseTiming(TP_NE, tNE);
        cFO = parseTiming(TP_FO, tFO);
        cFE = parseTiming(TP_FE, tFE);
        reset();
    }

    // ==================== Accessors ====================
    public void setMemory(Plus4Memory m) {
        memory = m;
        m.setTED(this);
    }

    public void setRendering(boolean v) {
        rendering = v;
    }

    public Dimension getDisplaySize(boolean l) {
        return DISPLAY_SIZE;
    }

    public TEDAudio getAudio() {
        return audio;
    }

    // ==================== Reset ====================
    @Override
    public void reset() {
        timer1State = 0;
        timer1ReloadValue = 0;
        timer2State = 0;
        timer3State = 0;
        timer1Run = true;
        timer2Run = true;
        timer3Run = true;

        currentScanline = 0;
        cycleCounter = 0;
        screenPixelOffset = 0;
        charRowCounter = 0;
        verticalScrollCounter = 0;
        horizontalScrollShadow = 0;
        flashCounter = 0;
        frameCounter = 0;
        displayEnabled = 0;
        badlineFlag = 0;
        lastHorizontalPos = 0;
        prvRasterIRQState = false;
        soundCycleCounter = 0;
        samplePosition = 0;

        cyclesPerScanline = cNO;
        curTiming = tNO;

        audio.reset();

        if (memory != null) {
            byte[] ram = memory.getRAM();
            byte[] rom = memory.getROM();
            ram[0xFF06] = 0x1B;
            ram[0xFF07] = 0x48;
            ram[0xFF13] = (byte) 0xD4;
            ram[0xFF14] = 0x08;
            ram[0xFF15] = ram[0xFF16] = ram[0xFF17] = ram[0xFF18] = ram[0xFF19] = (byte) 0x80;
            ram[0xFD30] = (byte) 0xFF;
            ram[0xFF08] = (byte) 0xFF;
            ram[0xFF09] = 0;
            rom[0x7F08] = (byte) 0xFF;
        }
    }

    // ==================== Raster Compare (improved) ====================
    protected void checkRasterIRQ() {
        byte[] ram = memory.getRAM();
        byte[] rom = memory.getROM();
        int rasterCompare = (ram[0xFF0B] & 0xFF) | ((ram[0xFF0A] & 1) << 8);

        if (currentScanline == rasterCompare) {
            if (!prvRasterIRQState) {
                prvRasterIRQState = true;
                ram[0xFF09] = (byte) ((ram[0xFF09] & 0xFF) | 0x02);
                if ((ram[0xFF0A] & 0x02) != 0) {
                    ram[0xFF09] = (byte) ((ram[0xFF09] & 0xFF) | 0x80);
                }
                rom[0x7F09] = ram[0xFF09];
                updateInterruptFlag();
            }
        } else {
            prvRasterIRQState = false;
        }
    }

    // ==================== Interrupt Handling (improved) ====================
    protected void updateInterruptFlag() {
        byte[] ram = memory.getRAM();
        int ff09 = ram[0xFF09] & 0xFF;
        int ff0a = ram[0xFF0A] & 0xFF;

        if ((ff09 & ff0a & 0x5E) != 0) {
            ram[0xFF09] = (byte) (ff09 | 0x80);
            memory.getROM()[0x7F09] = ram[0xFF09];
            plus4.cpu.setInterrupt(1);
        } else {
            ram[0xFF09] = (byte) (ff09 & 0x7F);
            memory.getROM()[0x7F09] = ram[0xFF09];
            plus4.cpu.clearInterrupt(1);
        }
    }

    // ==================== Register Access ====================
    public int readRegister(int address) {
        int reg = address & 0x3F;
        byte[] ram = memory.getRAM();

        switch (reg) {
            case 0x00:
                return timer1State & 0xFF;
            case 0x01:
                return (timer1State >> 8) & 0xFF;
            case 0x02:
                return timer2State & 0xFF;
            case 0x03:
                return (timer2State >> 8) & 0xFF;
            case 0x04:
                return timer3State & 0xFF;
            case 0x05:
                return (timer3State >> 8) & 0xFF;
            case 0x08:
                int kd = memory.readKeyboardMatrix(ram[0xFD30] & 0xFF);
                ram[0xFF08] = (byte) kd;
                memory.getROM()[0x7F08] = (byte) kd;
                return kd;
            case 0x09:
                {
                    int irqState = (ram[0xFF09] & 0x7F) | 0x25;
                    if (((irqState & (ram[0xFF0A] & 0xFF)) & 0x5E) != 0) {
                        irqState |= 0x80;
                    }
                    return irqState;
                }
            case 0x0A:
                return (ram[0xFF0A] & 0xFF) | 0xA0;
            case 0x0C:
                return (ram[0xFF0C] & 0xFF) | 0xFC;
            case 0x10:
                return (ram[0xFF10] & 0x7F) | 0x7C;
            case 0x12:
                return (ram[0xFF12] & 0xFF) | 0xC0;
            case 0x13:
                return (ram[0xFF13] & 0xFE) | (memory.isRomEnabled() ? 1 : 0);
            case 0x14:
                return (ram[0xFF14] & 0xFF) | 0x07;
            case 0x15:
            case 0x16:
            case 0x17:
            case 0x18:
            case 0x19:
                return (ram[0xFF00 + reg] & 0xFF) | 0x80;
            case 0x1C:
                return (currentScanline >> 8) | 0xFE;
            case 0x1D:
                return currentScanline & 0xFF;
            case 0x1E:
                return ram[0xFF1E] & 0xFF;
            case 0x1F:
                return (ram[0xFF1F] & 0xFF) | 0x80;
            default:
                return ram[0xFF00 + reg] & 0xFF;
        }
    }

    public void writeRegister(int address, int value) {
        int reg = address & 0x3F;
        value &= 0xFF;
        byte[] ram = memory.getRAM();
        byte[] rom = memory.getROM();

        ram[0xFF00 + reg] = (byte) value;

        switch (reg) {
            case 0x00:
                timer1Run = false;
                timer1State = (timer1State & 0xFF00) | value;
                timer1ReloadValue = (timer1ReloadValue & 0xFF00) | value;
                break;
            case 0x01:
                timer1Run = true;
                timer1State = (timer1State & 0x00FF) | (value << 8);
                timer1ReloadValue = (timer1ReloadValue & 0x00FF) | (value << 8);
                break;
            case 0x02:
                timer2Run = false;
                timer2State = (timer2State & 0xFF00) | value;
                break;
            case 0x03:
                timer2Run = true;
                timer2State = (timer2State & 0x00FF) | (value << 8);
                break;
            case 0x04:
                timer3Run = false;
                timer3State = (timer3State & 0xFF00) | value;
                break;
            case 0x05:
                timer3Run = true;
                timer3State = (timer3State & 0x00FF) | (value << 8);
                break;
            case 0x08:
                int k = memory.readKeyboardMatrix(value);
                ram[0xFF08] = (byte) k;
                rom[0x7F08] = (byte) k;
                break;
            case 0x09:
                // Write-1-to-clear
                ram[0xFF09] = (byte) ((ram[0xFF09] & (value ^ 0xFF)) | 0x04);
                rom[0x7F09] = ram[0xFF09];
                updateInterruptFlag();
                break;
            case 0x0A:
                rom[0x7F0A] = (byte) value;
                updateInterruptFlag();
                checkRasterIRQ();
                break;
            case 0x0B:
                rom[0x7F0B] = (byte) value;
                checkRasterIRQ();
                break;
            case 0x0E:
            case 0x0F:
                rom[reg | 0x7F00] = (byte) value;
                audio.writeRegister(reg, value, ram);
                break;
            case 0x10:
            case 0x11:
                rom[reg | 0x7F00] = (byte) value;
                audio.writeRegister(reg, value, ram);
                break;
            case 0x12:
                rom[0x7F12] = (byte) value;
                audio.writeRegister(reg, value, ram);
                break;
            case 0x15:
            case 0x16:
            case 0x17:
            case 0x18:
            case 0x19:
                ram[0xFF00 + reg] = (byte) (value | 0x80);
                rom[0x7F00 + reg] = (byte) (value | 0x80);
                break;
            case 0x1F:
                rom[0x7F1F] = (byte) value;
                break;
            case 0x3E:
                memory.setRomEnabled(true);
                rom[0x7F3E] = (byte) value;
                break;
            case 0x3F:
                memory.setRomEnabled(false);
                rom[0x7F3F] = (byte) value;
                break;
        }
    }

    // ==================== Timer Update (improved) ====================
    protected void updateTimers() {
        byte[] ram = memory.getRAM();

        // Timer 1: auto-reload
        if (timer1Run) {
            if (timer1State == 0) {
                ram[0xFF09] = (byte) ((ram[0xFF09] & 0xFF) | 0x08);
                memory.getROM()[0x7F09] = ram[0xFF09];
                updateInterruptFlag();
                timer1State = timer1ReloadValue;
            }
            timer1State = (timer1State - 1) & 0xFFFF;
        }

        // Timer 2
        if (timer2State == 0 && timer2Run) {
            ram[0xFF09] = (byte) ((ram[0xFF09] & 0xFF) | 0x10);
            memory.getROM()[0x7F09] = ram[0xFF09];
            updateInterruptFlag();
        }
        timer2State = (timer2State - (timer2Run ? 1 : 0)) & 0xFFFF;

        // Timer 3
        if (timer3State == 0 && timer3Run) {
            ram[0xFF09] = (byte) ((ram[0xFF09] & 0xFF) | 0x40);
            memory.getROM()[0x7F09] = ram[0xFF09];
            updateInterruptFlag();
        }
        timer3State = (timer3State - (timer3Run ? 1 : 0)) & 0xFFFF;

        // Update readback registers
        ram[0xFF00] = (byte) (timer1State & 0xFF);
        ram[0xFF01] = (byte) ((timer1State >> 8) & 0xFF);
        ram[0xFF02] = (byte) (timer2State & 0xFF);
        ram[0xFF03] = (byte) ((timer2State >> 8) & 0xFF);
        ram[0xFF04] = (byte) (timer3State & 0xFF);
        ram[0xFF05] = (byte) ((timer3State >> 8) & 0xFF);
    }

    // ==================== Main Cycle ====================
    protected boolean halfCyclePhase = false;

    @Override
    public void cycle() {
        byte[] ram = memory.getRAM();

        if (cycleCounter < cyclesPerScanline) {
            if (!halfCyclePhase) {
                ram[0xFF1E] = (byte) curTiming[cycleCounter];
            }
        }

        if (!halfCyclePhase) {
            updateTimers();
            soundCycleCounter++;
            if (soundCycleCounter >= 4) {
                soundCycleCounter = 0;
                audio.calculateSoundOutput(ram);
            }
        }

        halfCyclePhase = !halfCyclePhase;

        if (halfCyclePhase) {
            cycleCounter++;
        }

        if (!halfCyclePhase && cycleCounter >= cyclesPerScanline) {
            cycleCounter = 0;
            if (rendering && pixels != null) {
                renderScanline(pixels);
            } else {
                advanceVerticalState();
            }
            endScanline();
        }
    }

    // ==================== End Scanline ====================
    protected void endScanline() {
        byte[] ram = memory.getRAM();
        byte[] rom = memory.getROM();

        ram[0xFF1E] = (byte) 226;

        currentScanline = (ram[0xFF1D] & 0xFF) + ((ram[0xFF1C] & 1) << 8);
        currentScanline++;

        if (currentScanline >= 254 && currentScanline <= 257) {
            screenPixelOffset = -BORDER_V * SCREEN_WIDTH;
            horizontalScrollShadow = -BORDER_V;
        }

        if (currentScanline > 311) {
            flashCounter++;
            if ((ram[0xFF07] & 128) != 0) {
                flashCounter = (flashCounter & 15) | 16;
            } else {
                flashCounter = flashCounter & 31;
            }

            ram[0xFF1F] = (byte) ((flashCounter & 15) << 3 | 128 | 64);
            currentScanline = 0;
            ram[0xFF1F] = (byte) verticalScrollCounter;
            rom[0x7F1F] = (byte) verticalScrollCounter;
            charRowCounter = -40;
            verticalScrollCounter = 7;
            frameCounter++;

            int screenBase = ((ram[0xFF14] & 0xF8) << 8) + 1024;
            for (int c = 0; c < 40; c++) {
                charLineBuffer[c] = memory.readVideoRAM(screenBase + c) & 0xFF;
                colorLineBuffer[c] = memory.readVideoRAM(screenBase + c - 1024) & 0xFF;
            }

            samplePosition = 0;

            plus4.event(frameEvent);
        }

        rom[0x7F1D] = ram[0xFF1D] = (byte) (currentScanline & 0xFF);
        rom[0x7F1C] = ram[0xFF1C] = (byte) ((currentScanline >> 8) | 0xFE);
        rom[0x7F1F] =
                ram[0xFF1F] = (byte) (verticalScrollCounter | ((flashCounter & 15) << 3) | 128);

        checkRasterIRQ();
        selectTimingPattern();
    }

    // ==================== Timing Pattern Selection ====================
    protected void selectTimingPattern() {
        byte[] ram = memory.getRAM();
        int scrollPos = ram[0xFF1F] & 7;

        if (badlineFlag == 0) {
            scrollPos++;
            scrollPos &= 7;
        } else {
            scrollPos = 1;
        }

        boolean isBadlineTiming = (scrollPos == 0 || scrollPos == 7);

        if ((ram[0xFF13] & 2) != 0) {
            if (displayEnabled != 1 && currentScanline > 3 && currentScanline <= 203) {
                if (!isBadlineTiming) {
                    cyclesPerScanline = cNE;
                    curTiming = tNE;
                } else {
                    cyclesPerScanline = cBE;
                    curTiming = tBE;
                }
            } else {
                cyclesPerScanline = cFE;
                curTiming = tFE;
            }
        } else {
            if (displayEnabled != 1 && currentScanline > 3 && currentScanline <= 203) {
                if (!isBadlineTiming) {
                    cyclesPerScanline = cNO;
                    curTiming = tNO;
                } else {
                    cyclesPerScanline = cBO;
                    curTiming = tBO;
                }
            } else {
                cyclesPerScanline = cFO;
                curTiming = tFO;
            }
        }
    }

    // ==================== Vertical State ====================
    protected void advanceVerticalState() {
        byte[] ram = memory.getRAM();
        int so = (verticalScrollCounter - (ram[0xFF06] & 7)) & 7;

        horizontalScrollShadow++;
        screenPixelOffset += SCREEN_WIDTH;
        verticalScrollCounter = ram[0xFF1F] & 7;

        if (badlineFlag == 0) {
            verticalScrollCounter++;
            verticalScrollCounter &= 7;
        }

        if (so == 7) {
            charRowCounter += 40;
            charRowCounter &= 1023;
        }

        badlineFlag = 0;
    }

    // ==================== Rendering ====================
    protected void renderScanline(int[] px) {
        if (memory == null) {
            return;
        }
        byte[] ram = memory.getRAM();

        int so = (verticalScrollCounter - (ram[0xFF06] & 7)) & 7;

        if (so == 0) {
            int screenBase = ((ram[0xFF14] & 0xF8) << 8) + 1024;
            for (int c = 0; c < 40; c++) {
                int addr = (screenBase + (charRowCounter + c & 1023)) & 0xFFFF;
                charLineBuffer[c] = memory.readVideoRAM(addr) & 0xFF;
                colorLineBuffer[c] = memory.readVideoRAM((addr - 1024) & 0xFFFF) & 0xFF;
            }
        }

        if (currentScanline >= 4
                && currentScanline < 204
                && screenPixelOffset >= 0
                && screenPixelOffset < SCREEN_HEIGHT * SCREEN_WIDTH) {

            if (((ram[0xFF06] & 0xFF) & 8) == 0 && (currentScanline < 7 || currentScanline > 200)) {
                fillBorder(px, ram);
            } else if (((ram[0xFF06] & 0x40) != 0 && (ram[0xFF07] & 0x10) != 0)
                    || ((ram[0xFF06] & 0xFF) & 0x60) == 0x60) {
                int s = screenPixelOffset + BORDER_H;
                for (int i = 0; i < 320 && s + i < px.length; i++) {
                    px[s + i] = 0xFF000000;
                }
                renderBorder(px, screenPixelOffset, ram);
            } else if (displayEnabled == 1) {
                fillBorder(px, ram);
            } else if ((ram[0xFF06] & 0x20) != 0) {
                renderBitmapLine(px, ram, so);
            } else {
                renderCharLine(px, ram, so);
            }
        } else {
            if (screenPixelOffset >= 0 && screenPixelOffset < SCREEN_HEIGHT * SCREEN_WIDTH) {
                fillBorder(px, ram);
            }
            if ((ram[0xFF06] & 0x10) == 0) {
                displayEnabled = 1;
            } else {
                displayEnabled = 0;
            }
        }

        advanceVerticalState();
    }

    // ==================== Character Mode ====================
    protected void renderCharLine(int[] px, byte[] ram, int so) {
        int ff06 = ram[0xFF06] & 0xFF;
        int ff07 = ram[0xFF07] & 0xFF;

        int sp = screenPixelOffset + BORDER_H;
        int pp = sp + (ff07 & 7);

        int cb = ((ram[0xFF14] & 0xF8) << 8) + 1024 + charRowCounter;
        int ca = ((ram[0xFF13] & 0xFF) << 8) + so;

        if ((ff07 & 0x80) != 0) {
            ca &= 0xF807;
        } else {
            ca &= 0xFC07;
        }

        boolean ur = (ram[0xFF12] & 4) != 0 && ca >= 0x8000;

        if ((ff07 & 0x10) == 0) {
            if ((ff06 & 0x40) == 0) {
                renderStdChar(px, ram, ca, cb, pp, ur);
            } else {
                renderECMChar(px, ram, ca, pp, ur);
            }
        } else {
            renderMCChar(px, ram, ca, pp, ur);
        }

        renderBorder(px, screenPixelOffset, ram);
    }

    protected void renderStdChar(int[] px, byte[] ram, int ca, int cb, int pp, boolean ur) {
        boolean cv = (flashCounter & 16) != 0;
        int cp = (ram[0xFF0D] & 0xFF) | ((ram[0xFF0C] & 3) << 8);
        int bg = col(ram[0xFF15] & 0xFF);
        int pL = px.length;

        for (int c = 0; c < 40; c++) {
            int cbAddr = cb & 0xFFFF;
            int cc = memory.readVideoRAM(cbAddr);
            int fg, bk;

            if (cc < 127) {
                bk = bg;
                fg = col(memory.readVideoRAM((cbAddr - 1024) & 0xFFFF));
            } else if ((ram[0xFF07] & 0x80) != 0) {
                bk = bg;
                fg = col(memory.readVideoRAM((cbAddr - 1024) & 0xFFFF));
            } else {
                fg = bg;
                bk = col(memory.readVideoRAM((cbAddr - 1024) & 0xFFFF));
                cc &= 127;
            }

            if (cv && cp == charRowCounter + c) {
                int t = fg;
                fg = bk;
                bk = t;
            }

            int da = ca + cc * 8;
            int d;
            if (ur && da >= 0x8000) {
                d = memory.readCharRom(da) & 0xFF;
            } else {
                d = memory.readVideoRAM(da);
            }

            if (pp >= 0 && pp + 7 < pL) {
                if (d == 0) {
                    px[pp] =
                            px[pp + 1] =
                                    px[pp + 2] =
                                            px[pp + 3] =
                                                    px[pp + 4] =
                                                            px[pp + 5] =
                                                                    px[pp + 6] = px[pp + 7] = bk;
                } else {
                    px[pp] = (d & 128) != 0 ? fg : bk;
                    px[pp + 1] = (d & 64) != 0 ? fg : bk;
                    px[pp + 2] = (d & 32) != 0 ? fg : bk;
                    px[pp + 3] = (d & 16) != 0 ? fg : bk;
                    px[pp + 4] = (d & 8) != 0 ? fg : bk;
                    px[pp + 5] = (d & 4) != 0 ? fg : bk;
                    px[pp + 6] = (d & 2) != 0 ? fg : bk;
                    px[pp + 7] = (d & 1) != 0 ? fg : bk;
                }
            }
            pp += 8;
            cb++;
        }
    }

    protected void renderECMChar(int[] px, byte[] ram, int ca, int pp, boolean ur) {
        int pL = px.length;
        for (int c = 0; c < 40; c++) {
            int ci = charLineBuffer[c];
            int bg = col(ram[((ci >> 6 & 3) + 0xFF15) & 0xFFFF] & 0xFF);
            int fg = col(colorLineBuffer[c]);
            ci &= 63;

            int da = ca + ci * 8;
            int d;
            if (ur && da >= 0x8000) {
                d = memory.readCharRom(da) & 0xFF;
            } else {
                d = memory.readVideoRAM(da);
            }

            if (pp >= 0 && pp + 7 < pL) {
                if (d == 0) {
                    px[pp] =
                            px[pp + 1] =
                                    px[pp + 2] =
                                            px[pp + 3] =
                                                    px[pp + 4] =
                                                            px[pp + 5] =
                                                                    px[pp + 6] = px[pp + 7] = bg;
                } else {
                    px[pp] = (d & 128) != 0 ? fg : bg;
                    px[pp + 1] = (d & 64) != 0 ? fg : bg;
                    px[pp + 2] = (d & 32) != 0 ? fg : bg;
                    px[pp + 3] = (d & 16) != 0 ? fg : bg;
                    px[pp + 4] = (d & 8) != 0 ? fg : bg;
                    px[pp + 5] = (d & 4) != 0 ? fg : bg;
                    px[pp + 6] = (d & 2) != 0 ? fg : bg;
                    px[pp + 7] = (d & 1) != 0 ? fg : bg;
                }
            }
            pp += 8;
        }
    }

    protected void renderMCChar(int[] px, byte[] ram, int ca, int pp, boolean ur) {
        int bg = col(ram[0xFF15] & 0xFF);
        int c1 = col(ram[0xFF16] & 0xFF);
        int c2 = col(ram[0xFF17] & 0xFF);
        int pL = px.length;

        for (int c = 0; c < 40; c++) {
            int da = ca + (charLineBuffer[c] << 3);
            int d;
            if (ur && da >= 0x8000) {
                d = memory.readCharRom(da) & 0xFF;
            } else {
                d = memory.readVideoRAM(da);
            }

            if (pp >= 0 && pp + 7 < pL) {
                if (d == 0) {
                    px[pp] =
                            px[pp + 1] =
                                    px[pp + 2] =
                                            px[pp + 3] =
                                                    px[pp + 4] =
                                                            px[pp + 5] =
                                                                    px[pp + 6] = px[pp + 7] = bg;
                } else {
                    int cc = colorLineBuffer[c];
                    if ((cc & 8) == 0) {
                        cc &= ~8;
                        int fg = col(cc);
                        px[pp] = (d & 128) != 0 ? fg : bg;
                        px[pp + 1] = (d & 64) != 0 ? fg : bg;
                        px[pp + 2] = (d & 32) != 0 ? fg : bg;
                        px[pp + 3] = (d & 16) != 0 ? fg : bg;
                        px[pp + 4] = (d & 8) != 0 ? fg : bg;
                        px[pp + 5] = (d & 4) != 0 ? fg : bg;
                        px[pp + 6] = (d & 2) != 0 ? fg : bg;
                        px[pp + 7] = (d & 1) != 0 ? fg : bg;
                    } else {
                        cc &= ~8;
                        int fg = col(cc);
                        int p;
                        p = mc(d >> 6 & 3, bg, c1, c2, fg);
                        px[pp] = p;
                        px[pp + 1] = p;
                        p = mc(d >> 4 & 3, bg, c1, c2, fg);
                        px[pp + 2] = p;
                        px[pp + 3] = p;
                        p = mc(d >> 2 & 3, bg, c1, c2, fg);
                        px[pp + 4] = p;
                        px[pp + 5] = p;
                        p = mc(d & 3, bg, c1, c2, fg);
                        px[pp + 6] = p;
                        px[pp + 7] = p;
                    }
                }
            }
            pp += 8;
        }
    }

    static int mc(int p, int c0, int c1, int c2, int c3) {
        switch (p) {
            case 0:
                return c0;
            case 1:
                return c1;
            case 2:
                return c2;
            default:
                return c3;
        }
    }

    // ==================== Bitmap Mode ====================
    protected void renderBitmapLine(int[] px, byte[] ram, int so) {
        int ff07 = ram[0xFF07] & 0xFF;

        int pp = screenPixelOffset + BORDER_H + (ff07 & 7);
        int cb = ((ram[0xFF14] & 0xF8) << 8) + charRowCounter;
        int bb = ((ram[0xFF12] & 0x38) << 10) + charRowCounter * 8 + so;
        int pL = px.length;

        if ((ff07 & 0x10) == 0) {
            // Hires bitmap
            for (int c = 0; c < 40; c++) {
                int b = memory.readVideoRAM(bb) & 0xFF;
                bb += 8;
                int c1v = memory.readVideoRAM(cb);
                int c2v = memory.readVideoRAM(cb + 1024);
                cb++;
                int fg = col((c1v & 0xF0) | (c2v & 0x0F));
                int bg = col(((c1v & 0x0F) << 4) | ((c2v & 0xF0) >> 4));

                if (pp >= 0 && pp + 7 < pL) {
                    if (b == 0) {
                        px[pp] =
                                px[pp + 1] =
                                        px[pp + 2] =
                                                px[pp + 3] =
                                                        px[pp + 4] =
                                                                px[pp + 5] =
                                                                        px[pp + 6] =
                                                                                px[pp + 7] = fg;
                    } else if (b == 255) {
                        px[pp] =
                                px[pp + 1] =
                                        px[pp + 2] =
                                                px[pp + 3] =
                                                        px[pp + 4] =
                                                                px[pp + 5] =
                                                                        px[pp + 6] =
                                                                                px[pp + 7] = bg;
                    } else {
                        px[pp] = (b & 128) == 0 ? fg : bg;
                        px[pp + 1] = (b & 64) == 0 ? fg : bg;
                        px[pp + 2] = (b & 32) == 0 ? fg : bg;
                        px[pp + 3] = (b & 16) == 0 ? fg : bg;
                        px[pp + 4] = (b & 8) == 0 ? fg : bg;
                        px[pp + 5] = (b & 4) == 0 ? fg : bg;
                        px[pp + 6] = (b & 2) == 0 ? fg : bg;
                        px[pp + 7] = (b & 1) == 0 ? fg : bg;
                    }
                }
                pp += 8;
            }
        } else {
            // Multicolor bitmap
            int bg0 = col(ram[0xFF15] & 0xFF);
            int c3 = col(ram[0xFF16] & 0xFF);
            for (int c = 0; c < 40; c++) {
                int b = memory.readVideoRAM(bb) & 0xFF;
                bb += 8;
                if (pp >= 0 && pp + 7 < pL) {
                    if (b == 0) {
                        cb++;
                        px[pp] =
                                px[pp + 1] =
                                        px[pp + 2] =
                                                px[pp + 3] =
                                                        px[pp + 4] =
                                                                px[pp + 5] =
                                                                        px[pp + 6] =
                                                                                px[pp + 7] = bg0;
                    } else {
                        int c1v = memory.readVideoRAM(cb);
                        int c2v = memory.readVideoRAM(cb + 1024);
                        cb++;
                        int mf = col((c1v & 0xF0) | (c2v & 0x0F));
                        int mb = col(((c1v & 0x0F) << 4) | ((c2v & 0xF0) >> 4));
                        int p;
                        p = mc(b >> 6 & 3, bg0, mb, mf, c3);
                        px[pp] = p;
                        px[pp + 1] = p;
                        p = mc(b >> 4 & 3, bg0, mb, mf, c3);
                        px[pp + 2] = p;
                        px[pp + 3] = p;
                        p = mc(b >> 2 & 3, bg0, mb, mf, c3);
                        px[pp + 4] = p;
                        px[pp + 5] = p;
                        p = mc(b & 3, bg0, mb, mf, c3);
                        px[pp + 6] = p;
                        px[pp + 7] = p;
                    }
                } else {
                    cb++;
                }
                pp += 8;
            }
        }

        renderBorder(px, screenPixelOffset, ram);
    }

    // ==================== Border ====================
    protected void renderBorder(int[] px, int off, byte[] ram) {
        if (off < 0 || off >= px.length) {
            return;
        }
        int bc = col(ram[0xFF19] & 0xFF);

        int p = off, e = Math.min(p + BORDER_H, px.length);
        while (p < e) {
            px[p++] = bc;
        }

        if ((ram[0xFF07] & 8) == 0) {
            e = Math.min(p + 8, px.length);
            while (p < e) {
                px[p++] = bc;
            }
            p = off + SCREEN_WIDTH - BORDER_H - 8;
            if (p >= 0) {
                e = Math.min(p + 8, px.length);
                while (p < e) {
                    px[p++] = bc;
                }
            }
        }

        p = off + SCREEN_WIDTH - BORDER_H;
        if (p >= 0) {
            e = Math.min(p + BORDER_H, px.length);
            while (p < e) {
                px[p++] = bc;
            }
        }
    }

    public int getBorderColor() {
        if (memory == null) {
            return 0;
        }
        byte[] ram = memory.getRAM();
        return col(ram[0xFF19] & 0xFF);
    }

    protected void fillBorder(int[] px, byte[] ram) {
        if (screenPixelOffset < 0 || screenPixelOffset >= px.length) {
            return;
        }
        int bc = col(ram[0xFF19] & 0xFF);
        int e = Math.min(screenPixelOffset + SCREEN_WIDTH, px.length);
        for (int x = screenPixelOffset; x < e; x++) {
            px[x] = bc;
        }
    }

    // ==================== Audio ====================
    public int getAudioSample() {
        return audio.getOutputSample();
    }

    // ==================== Debug ====================
    public String getState() {
        return String.format(
                "TED: line=%d t1=%04X t2=%04X t3=%04X flash=%d dispEn=%d ram=%dKB",
                currentScanline,
                timer1State,
                timer2State,
                timer3State,
                flashCounter,
                displayEnabled,
                memory != null ? memory.getRAMSize() / 1024 : 0);
    }
}
