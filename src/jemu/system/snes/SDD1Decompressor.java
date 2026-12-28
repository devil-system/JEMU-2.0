/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Streaming S-DD1 decoder.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.snes;

/**
 * Streaming S-DD1 decoder. Direct Java translation of the decoder used by JGenesis; one instance is
 * created for one DMA transfer.
 */
final class SDD1Decompressor {
    private static final int[] CODE_SIZE = {
        0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 0, 1, 2, 3, 4, 5,
        6, 7
    };
    private static final int[] MPS_NEXT = {
        25, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 24,
        26, 27, 28, 29, 30, 31, 32, 24
    };
    private static final int[] LPS_NEXT = {
        25, 1, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 1,
        2, 4, 8, 12, 16, 18, 22
    };
    private static final int[] RUN_TABLE = {
        128, 64, 96, 32, 112, 48, 80, 16, 120, 56, 88, 24, 104, 40, 72, 8,
        124, 60, 92, 28, 108, 44, 76, 12, 116, 52, 84, 20, 100, 36, 68, 4,
        126, 62, 94, 30, 110, 46, 78, 14, 118, 54, 86, 22, 102, 38, 70, 6,
        122, 58, 90, 26, 106, 42, 74, 10, 114, 50, 82, 18, 98, 34, 66, 2,
        127, 63, 95, 31, 111, 47, 79, 15, 119, 55, 87, 23, 103, 39, 71, 7,
        123, 59, 91, 27, 107, 43, 75, 11, 115, 51, 83, 19, 99, 35, 67, 3,
        125, 61, 93, 29, 109, 45, 77, 13, 117, 53, 85, 21, 101, 37, 69, 5,
        121, 57, 89, 25, 105, 41, 73, 9, 113, 49, 81, 17, 97, 33, 65, 1
    };

    private final SDD1 chip;
    private int sourceAddress, input, plane, numPlanes, yLocation, validBits;
    private int highContextBits, lowContextBits;
    private final int[] bitCounter = new int[8];
    private final int[] previousBits = new int[8];
    private final int[] contextStates = new int[32];
    private final int[] contextMps = new int[32];

    SDD1Decompressor(SDD1 chip, int sourceAddress) {
        this.chip = chip;
        this.input = chip.readCompressedByte(sourceAddress);
        this.sourceAddress = sourceAddress + 1;
        switch (input & 0xC0) {
            case 0x00:
                numPlanes = 2;
                break;
            case 0x40:
                numPlanes = 8;
                break;
            case 0x80:
                numPlanes = 4;
                break;
            default:
                numPlanes = 0;
                break;
        }
        switch (input & 0x30) {
            case 0x00:
                highContextBits = 0x01C0;
                lowContextBits = 0x0001;
                break;
            case 0x10:
                highContextBits = 0x0180;
                lowContextBits = 0x0001;
                break;
            case 0x20:
                highContextBits = 0x00C0;
                lowContextBits = 0x0001;
                break;
            default:
                highContextBits = 0x0180;
                lowContextBits = 0x0003;
                break;
        }
        input = ((input << 11) | (chip.readCompressedByte(this.sourceAddress) << 3)) & 0xFFFF;
        this.sourceAddress++;
        validBits = 5;
    }

    int nextByte() {
        if (numPlanes == 0) {
            int value = 0;
            for (int p = 0; p < 8; p++) value |= getBit(p) << p;
            return value;
        }
        if ((plane & 1) == 0) {
            for (int i = 0; i < 8; i++) {
                getBit(plane);
                getBit(plane + 1);
            }
            int value = previousBits[plane] & 0xFF;
            plane++;
            return value;
        }
        int value = previousBits[plane] & 0xFF;
        plane--;
        if (++yLocation == 8) {
            yLocation = 0;
            plane = (plane + 2) & (numPlanes - 1);
        }
        return value;
    }

    private int getBit(int bitPlane) {
        int context =
                ((bitPlane & 1) << 4)
                        | ((previousBits[bitPlane] & highContextBits) >> 5)
                        | (previousBits[bitPlane] & lowContextBits);
        int bit = getProbableBit(context);
        previousBits[bitPlane] = ((previousBits[bitPlane] << 1) | bit) & 0xFFFF;
        return bit;
    }

    private int getProbableBit(int context) {
        int state = contextStates[context];
        int codeSize = CODE_SIZE[state];
        if ((bitCounter[codeSize] & 0x7F) == 0) bitCounter[codeSize] = getCodeword(codeSize);
        int bit = contextMps[context];
        bitCounter[codeSize]--;
        if (bitCounter[codeSize] == 0) {
            contextStates[context] = LPS_NEXT[state];
            bit ^= 1;
            if (state < 2) contextMps[context] = bit;
        } else if (bitCounter[codeSize] == 0x80) {
            contextStates[context] = MPS_NEXT[state];
        }
        return bit;
    }

    private int getCodeword(int codeSize) {
        if (validBits == 0) {
            input |= chip.readCompressedByte(sourceAddress++);
            validBits = 8;
        }
        input = (input << 1) & 0xFFFF;
        validBits--;
        if ((input & 0x8000) == 0) return 0x80 + (1 << codeSize);
        int index = ((input >> 8) & 0x7F) | (0x7F >> codeSize);
        input = (input << codeSize) & 0xFFFF;
        validBits -= codeSize;
        if (validBits < 0) {
            input |= chip.readCompressedByte(sourceAddress++) << -validBits;
            validBits += 8;
        }
        return RUN_TABLE[index];
    }
}
