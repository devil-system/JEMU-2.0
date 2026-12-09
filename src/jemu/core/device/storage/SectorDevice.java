package jemu.core.device.storage;

/**
 * Interface for sector-based storage devices.
 */
public interface SectorDevice {
    
    /**
     * Get number of sectors on a track
     */
    int getSectorCount(int cylinder, int head);
    
    /**
     * Get sector ID (C, H, R, N)
     */
    int[] getSectorID(int cylinder, int head, int index);
    
    /**
     * Read a sector
     */
    byte[] readSector(int cylinder, int head, int c, int h, int r, int n);
    
    /**
     * Write a sector
     */
    void writeSector(int cylinder, int head, int c, int h, int r, int n, byte[] data);
}