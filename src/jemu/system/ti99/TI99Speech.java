/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TMS5220 LPC speech with TMS6100 ROM and a 16-byte Speak External FIFO.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ti99;

import java.util.Arrays;
import jemu.core.device.Device;

/**
 * TMS5220 LPC speech with TMS6100 ROM and a 16-byte Speak External FIFO. Coefficient values and
 * serial format checked against js99'er tms5220.js (Rasmus Moustgaard, based on the MAME TMS5220
 * work by Frank Palazzolo, Aaron Giles, Raphael Nabet, Jarek Burczynski and Lord Nightmare). Java
 * port of the js99'er interpolation/lattice sequence (GPL-2.0); see
 * references/ti99-js99er-LICENSE.txt. Uses the chip LFSR for reproducibility.
 */
public final class TI99Speech extends Device {
    private static final int[] ENERGY = {0, 1, 2, 3, 4, 6, 8, 11, 16, 23, 33, 47, 63, 85, 114, 0};
    private static final int[] PITCH = {
        0, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 34, 36, 38,
        40, 41, 43, 45, 48, 49, 51, 54, 55, 57, 60, 62, 64, 68, 72, 74, 76, 81, 85, 87, 90, 96, 99,
        103, 107, 112, 117, 122, 127, 133, 139, 145, 151, 157, 164, 171, 178, 186, 194, 202, 211
    };
    private static final int[][] K = {
        {
            -501, -498, -495, -490, -485, -478, -469, -459, -446, -431, -412, -389, -362, -331,
            -295, -253, -207, -156, -102, -45, 13, 70, 126, 179, 228, 272, 311, 345, 374, 399, 420,
            437
        },
        {
            -376, -357, -335, -312, -286, -258, -227, -195, -161, -124, -87, -49, -10, 29, 68, 106,
            143, 178, 212, 243, 272, 299, 324, 346, 366, 384, 400, 414, 427, 438, 448, 506
        },
        {-407, -381, -349, -311, -268, -218, -162, -102, -39, 25, 89, 149, 206, 257, 302, 341},
        {-290, -252, -209, -163, -114, -62, -9, 44, 97, 147, 194, 238, 278, 313, 344, 371},
        {-318, -283, -245, -202, -156, -107, -56, -3, 49, 101, 150, 196, 239, 278, 313, 344},
        {-193, -152, -109, -65, -20, 26, 71, 115, 158, 198, 235, 270, 301, 330, 355, 377},
        {-254, -218, -180, -140, -97, -53, -8, 36, 81, 124, 165, 204, 240, 274, 304, 332},
        {-205, -112, -10, 92, 187, 269, 336, 387},
        {-249, -183, -110, -32, 48, 126, 198, 261},
        {-190, -133, -73, -10, 53, 115, 173, 227}
    };
    private static final int[] KBITS = {5, 5, 4, 4, 4, 4, 4, 3, 3, 3};
    private static final int[] CHIRP = {
        0, 3, 15, 40, 76, 108, 113, 80, 37, 38, 76, 68, 26, 50, 59, 19, 55, 26, 37, 31, 29
    };
    private static final int[] SHIFT = {0, 3, 3, 3, 2, 2, 1, 1};
    private byte[] rom = new byte[0];
    private final int[] fifo = new int[16],
            coefficients = new int[10],
            targetK = new int[10],
            delay = new int[10];
    private int head, count, fifoBit, romAddress, romBit, loadPointer, readLatch;
    private boolean external, talking, readData, stopFrame, inhibit;
    private int energy,
            pitch,
            targetEnergy,
            targetPitch,
            frameSample,
            pitchCount,
            lfsr,
            cycles,
            output;
    private int ip, parameter, subcycle, energyIndex, pitchIndex, previousEnergy;
    private final int[] indices = new int[10], u = new int[11];
    private boolean speaking, oldSilence, oldUnvoiced;

    public TI99Speech() {
        super("TMS5220 Speech");
        reset();
    }

    public void loadROM(byte[] data) {
        rom = data == null ? new byte[0] : data.clone();
    }

    @Override
    public void reset() {
        head = count = fifoBit = romAddress = romBit = loadPointer = readLatch = 0;
        external = talking = readData = stopFrame = inhibit = false;
        energy =
                pitch = targetEnergy = targetPitch = frameSample = pitchCount = cycles = output = 0;
        lfsr = 0x1fff;
        ip = parameter = subcycle = energyIndex = pitchIndex = previousEnergy = 0;
        speaking = false;
        oldSilence = oldUnvoiced = true;
        Arrays.fill(indices, 0);
        Arrays.fill(u, 0);
        Arrays.fill(fifo, 0);
        Arrays.fill(coefficients, 0);
        Arrays.fill(targetK, 0);
        Arrays.fill(delay, 0);
    }

    public boolean isReady() {
        return !external || count < 16;
    }

    public boolean isTalking() {
        return talking;
    }

    public boolean isSpeaking() {
        return speaking;
    }

    public int getOutput() {
        return output;
    }

    public int getFifoCount() {
        return count;
    }

    public int read() {
        if (readData) {
            readData = false;
            return readLatch;
        }
        return (talking ? 0x80 : 0) | (count <= 8 ? 0x40 : 0) | (count == 0 ? 0x20 : 0);
    }

    private int romBits(int number) {
        loadPointer = 0;
        int value = 0;
        for (int i = 0; i < number; i++) {
            value =
                    (value << 1)
                            | (romAddress < rom.length
                                    ? (rom[romAddress] >>> (7 - romBit)) & 1
                                    : 0);
            if (++romBit == 8) {
                romBit = 0;
                romAddress = (romAddress + 1) & 0x7fff;
            }
        }
        return value;
    }

    public void write(int data) {
        data &= 255;
        if (external) {
            if (count == 16) return; // Bus owner holds READY until a byte is consumed.
            fifo[(head + count) & 15] = data;
            count++;
            if (!talking && count >= 9) start();
            return;
        }
        switch (data & 0x70) {
            case 0x10:
                if (!talking) {
                    readLatch = romBits(8);
                    readData = true;
                }
                break;
            case 0x30:
                if (!talking) {
                    int address = romBits(8) << 8 | romBits(8);
                    romAddress = address & 0x3fff;
                    romBit = 0;
                    readData = false;
                }
                break;
            case 0x40:
                if (!talking) {
                    romAddress =
                            ((romAddress & ~(15 << loadPointer)) | ((data & 15) << loadPointer))
                                    & 0x7fff;
                    loadPointer = (loadPointer + 4) % 20;
                    romBit = 0;
                }
                break;
            case 0x50:
                external = false;
                loadPointer = 0;
                start();
                break;
            case 0x60:
                head = count = fifoBit = 0;
                external = true;
                talking = false;
                readData = false;
                break;
            case 0x70:
                reset();
                break;
            default:
                break;
        }
    }

    private void start() {
        talking = speaking = true;
        subcycle = 1;
        parameter = ip = energyIndex = pitchIndex = 0;
        Arrays.fill(indices, 0, 4, 0);
        Arrays.fill(indices, 4, 7, 15);
        Arrays.fill(indices, 7, 10, 7);
    }

    private int bits(int number) {
        if (!external) return romBits(number);
        int value = 0;
        for (int i = 0; i < number; i++) {
            if (count == 0) {
                talking = false;
                external = false;
                return 0;
            }
            value = (value << 1) | ((fifo[head] >>> fifoBit) & 1);
            if (++fifoBit == 8) {
                fifoBit = 0;
                head = (head + 1) & 15;
                count--;
            }
        }
        return value;
    }

    private void frame() {
        energyIndex = bits(4);
        if (energyIndex != 0 && energyIndex != 15 && talking) {
            int repeat = bits(1);
            pitchIndex = bits(6);
            if (repeat == 0)
                for (int i = 0; i < (pitchIndex == 0 ? 4 : 10) && talking; i++)
                    indices[i] = bits(KBITS[i]);
        }
    }
    /** Driven from the 3 MHz CPU, independently of the output audio device. */
    public void tick(int clocks) {
        cycles += clocks;
        while (cycles >= 375) {
            cycles -= 375;
            output = sample();
        }
    }

    private int sample() {
        int result = -1;
        if (speaking) {
            if (ip == 0 && parameter == 0 && subcycle < 2) {
                oldSilence = energyIndex == 0;
                oldUnvoiced = pitchIndex == 0;
            }
            if (ip == 0 && parameter == 12 && subcycle == 1) {
                if (!talking) speaking = false;
                else {
                    frame();
                    if (energyIndex == 15) {
                        talking = false;
                        external = false;
                    }
                    inhibit = oldUnvoiced != (pitchIndex == 0) || (oldSilence && energyIndex != 0);
                    targetEnergy = talking ? ENERGY[energyIndex] : 0;
                    targetPitch = PITCH[pitchIndex];
                    for (int i = 0; i < 10; i++)
                        targetK[i] = i >= 4 && pitchIndex == 0 ? 0 : K[i][indices[i]];
                }
            } else if (subcycle == 2 && (!inhibit || ip == 0)) {
                if (parameter == 0) energy += (targetEnergy - energy) >> SHIFT[ip];
                else if (parameter == 1) pitch += (targetPitch - pitch) >> SHIFT[ip];
                else if (parameter < 12)
                    coefficients[parameter - 2] +=
                            (targetK[parameter - 2] - coefficients[parameter - 2]) >> SHIFT[ip];
            }
            if (speaking) {
                int excitation =
                        oldUnvoiced
                                ? ((lfsr & 1) != 0 ? 0xc0 : 0x40)
                                : (pitchCount < CHIRP.length ? CHIRP[pitchCount] : 0);
                for (int i = 0; i < 20; i++)
                    lfsr =
                            ((lfsr << 1)
                                            | (((lfsr >>> 12) ^ (lfsr >>> 3) ^ (lfsr >>> 2) ^ lfsr)
                                                    & 1))
                                    & 0xffff;
                u[10] = multiply(previousEnergy, excitation << 6);
                for (int i = 9; i >= 0; i--) u[i] = u[i + 1] - multiply(coefficients[i], delay[i]);
                for (int i = 9; i > 0; i--)
                    delay[i] = delay[i - 1] + multiply(coefficients[i - 1], u[i - 1]);
                delay[0] = u[0];
                previousEnergy = energy;
                int value = ((u[0] + 16384) & 32767) - 16384;
                value = Math.max(-2048, Math.min(2047, value)) & ~15;
                result =
                        (short) ((value << 4) | ((value & 0x7f0) >>> 3) | ((value & 0x400) >>> 10));
            }
        }
        subcycle++;
        if (subcycle == 2 && parameter == 12) {
            if (speaking && ip == 7 && inhibit) pitchCount = 0;
            subcycle = 1;
            parameter = 0;
            ip = (ip + 1) & 7;
        } else if (subcycle == 3) {
            subcycle = 1;
            parameter++;
        }
        if (speaking && ++pitchCount >= pitch) pitchCount = 0;
        pitchCount &= 511;
        return result;
    }

    private int multiply(int a, int b) {
        a = ((a + 512) & 1023) - 512;
        b = ((b + 16384) & 32767) - 16384;
        return ((a * b) >> 9) | 1;
    }
}
