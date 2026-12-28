/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Interface for sector-based storage devices.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.storage;

/** Interface for sector-based storage devices. */
public interface SectorDevice {

    /** Get number of sectors on a track */
    int getSectorCount(int cylinder, int head);

    /** Get sector ID (C, H, R, N) */
    int[] getSectorID(int cylinder, int head, int index);

    /** Read a sector */
    byte[] readSector(int cylinder, int head, int c, int h, int r, int n);

    /** Write a sector */
    void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] data);
}
