/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides Check DOS functionality for the wav2cpc tool.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.wav2cpc;

import java.io.File;

public class CheckDOS {
    public int ChecksumAMSDOS(byte[] pHeader) {
        int Checksum = 0;
        for (int i = 0; i < 67; i++) {
            int CheckSumByte = pHeader[i] & 0xFF;
            Checksum += CheckSumByte;
        }
        return Checksum;
    }

    public boolean CheckAMSDOS(byte[] pHeader) {
        if (pHeader == null || pHeader.length < 128) return false;
        int CalculatedChecksum = ChecksumAMSDOS(pHeader);
        int ChecksumFromHeader = pHeader[67] & 0xFF | (pHeader[68] & 0xFF) << 8;
        if (ChecksumFromHeader == CalculatedChecksum && ChecksumFromHeader != 0) return true;
        return false;
    }
}
