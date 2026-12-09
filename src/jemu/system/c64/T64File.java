package jemu.system.c64;

import java.io.*;

/**
 * T64 Tape Image Format Loader.
 * 
 * T64 ist ein Container-Format das PRG-Dateien enthält.
 * Viel einfacher als TAP - direktes Laden in den Speicher!
 */
public class T64File {
    
    public static final byte[] SIGNATURE_V1 = { 'C', '6', '4', ' ' };
    public static final byte[] SIGNATURE_V2 = { 'C', '6', '4', 'S' };
    
    // Directory Entry
    public static class Entry {
        public int entryType;      // 0=free, 1=normal, 2=with header
        public int fileType;       // 0x82=PRG, etc.
        public int startAddress;   // Load address
        public int endAddress;     // End address
        public int dataOffset;     // Offset in T64 file
        public String filename;    // 16 chars max
        
        public int getSize() {
            return endAddress - startAddress;
        }
        
        @Override
        public String toString() {
            return String.format("%s ($%04X-$%04X, %d bytes)", 
                filename, startAddress, endAddress, getSize());
        }
    }
    
    protected String description;
    protected int version;
    protected int maxEntries;
    protected int usedEntries;
    protected Entry[] entries;
    protected byte[] rawData;
    
    public T64File() {
        reset();
    }
    
    public void reset() {
        description = "";
        version = 0;
        maxEntries = 0;
        usedEntries = 0;
        entries = null;
        rawData = null;
    }
    
    /**
     * Loads a T64 file.
     */
    public void load(String filename) throws Exception {
        FileInputStream fis = new FileInputStream(filename);
        try {
            load(fis);
        } finally {
            fis.close();
        }
    }
    
    /**
     * Loads a T64 file from InputStream.
     */
    public void load(InputStream in) throws Exception {
        reset();
        
        // Read entire file into memory
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) != -1) {
            baos.write(buffer, 0, read);
        }
        rawData = baos.toByteArray();
        
        if (rawData.length < 64) {
            throw new Exception("T64 file too small");
        }
        
        // Check signature (bytes 0-3)
        boolean validSig = true;
        for (int i = 0; i < 4; i++) {
            if (rawData[i] != SIGNATURE_V1[i] && rawData[i] != SIGNATURE_V2[i]) {
                validSig = false;
                break;
            }
        }
        
        // Alternative: Check for "C64" at start
        if (!validSig) {
            if (rawData[0] == 'C' && rawData[1] == '6' && rawData[2] == '4') {
                validSig = true;
            }
        }
        
        if (!validSig) {
            throw new Exception("Invalid T64 signature");
        }
        
        // Read header
        // Bytes 0-31: Signature/Description
        description = readString(rawData, 0, 32).trim();
        
        // Bytes 32-33: Version (little-endian)
        version = getWord(rawData, 32);
        
        // Bytes 34-35: Max directory entries
        maxEntries = getWord(rawData, 34);
        
        // Bytes 36-37: Used entries
        usedEntries = getWord(rawData, 36);
        
        // Bytes 38-39: Reserved
        // Bytes 40-63: Tape name
        
        System.out.println("T64: " + description);
        System.out.println("  Version: " + version);
        System.out.println("  Entries: " + usedEntries + "/" + maxEntries);
        
        // Read directory entries (starting at offset 64)
        // Each entry is 32 bytes
        entries = new Entry[maxEntries];
        int dirOffset = 64;
        int validEntries = 0;
        
        for (int i = 0; i < maxEntries; i++) {
            if (dirOffset + 32 > rawData.length) break;
            
            Entry e = new Entry();
            e.entryType = rawData[dirOffset + 0] & 0xff;
            e.fileType = rawData[dirOffset + 1] & 0xff;
            e.startAddress = getWord(rawData, dirOffset + 2);
            e.endAddress = getWord(rawData, dirOffset + 4);
            // Bytes 6-7: Reserved
            e.dataOffset = getDWord(rawData, dirOffset + 8);
            // Bytes 12-15: Reserved
            e.filename = readString(rawData, dirOffset + 16, 16).trim();
            
            entries[i] = e;
            
            if (e.entryType != 0) {
                System.out.println("  Entry " + i + ": " + e);
                validEntries++;
            }
            
            dirOffset += 32;
        }
        
        usedEntries = validEntries;
        System.out.println("T64 loaded: " + usedEntries + " files");
    }
    
    /**
     * Gets entry count.
     */
    public int getEntryCount() {
        return usedEntries;
    }
    
    /**
     * Gets an entry by index.
     */
    public Entry getEntry(int index) {
        if (entries == null || index < 0 || index >= entries.length) {
            return null;
        }
        return entries[index];
    }
    
    /**
     * Finds first valid entry.
     */
    public Entry getFirstValidEntry() {
        if (entries == null) return null;
        for (Entry e : entries) {
            if (e != null && e.entryType != 0) {
                return e;
            }
        }
        return null;
    }
    
    /**
     * Gets the data for an entry.
     */
    public byte[] getEntryData(Entry entry) {
        if (entry == null || rawData == null) return null;
        
        int size = entry.getSize();
        if (size <= 0 || entry.dataOffset + size > rawData.length) {
            // Try to calculate size from remaining data
            size = rawData.length - entry.dataOffset;
            if (size <= 0) return null;
        }
        
        byte[] data = new byte[size];
        System.arraycopy(rawData, entry.dataOffset, data, 0, size);
        return data;
    }
    
    /**
     * Gets data for entry by index.
     */
    public byte[] getEntryData(int index) {
        return getEntryData(getEntry(index));
    }
    
    /**
     * Checks if file is loaded.
     */
    public boolean isLoaded() {
        return entries != null && usedEntries > 0;
    }
    
    // Helper methods
    protected int getWord(byte[] data, int offset) {
        return (data[offset] & 0xff) | ((data[offset + 1] & 0xff) << 8);
    }
    
    protected int getDWord(byte[] data, int offset) {
        return (data[offset] & 0xff) |
               ((data[offset + 1] & 0xff) << 8) |
               ((data[offset + 2] & 0xff) << 16) |
               ((data[offset + 3] & 0xff) << 24);
    }
    
    protected String readString(byte[] data, int offset, int maxLen) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < maxLen && offset + i < data.length; i++) {
            int c = data[offset + i] & 0xff;
            if (c == 0) break;
            // Convert PETSCII to ASCII (simplified)
            if (c >= 0x41 && c <= 0x5a) {
                sb.append((char)(c + 32)); // Uppercase -> lowercase
            } else if (c >= 0xc1 && c <= 0xda) {
                sb.append((char)(c - 0x80)); // Shifted uppercase
            } else if (c >= 32 && c < 127) {
                sb.append((char)c);
            } else {
                sb.append('?');
            }
        }
        return sb.toString();
    }
}