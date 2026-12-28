/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the PETIEEE hardware component for Commodore PET.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pet;

import jemu.system.c64.D64DiscImage;
import java.io.ByteArrayOutputStream;

/**
 * IEEE-488 (GPIB) Bus Emulation for PET 2001 Emulates a Commodore 2031/4040 IEEE-488 disk drive
 *
 * <p>Supports: - LOAD"$",8 - Directory listing - LOAD"*",8 - Load first program - LOAD"FILENAME",8
 * - Load specific file - SAVE"FILENAME",8 - Save file to disk
 */
public class PETIEEE {

    private boolean enabled = true;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean value) {
        reset();
        enabled = value;
    }

    private static final int MY_ADDRESS = 8;
    private static final int SENDER_TIMEOUT = 64000;

    // State machine
    private static final int STATE_IDLE = 0;
    private static final int STATE_LISTEN = 1;
    private static final int STATE_FILENAME = 2;
    private static final int STATE_LOAD = 3;
    private static final int STATE_LOAD_READY = 4;
    private static final int STATE_SAVE = 5;

    private int state = STATE_IDLE;

    // IEEE-488 signals
    private int dio = 0x00;
    private int hostDio = 0xff;
    private boolean ndac_i = true;
    private boolean ndac_o = true;
    private boolean nrfd_i = true;
    private boolean nrfd_o = true;
    private boolean atn = true;
    private boolean dav_i = true;
    private boolean dav_o = true;
    private boolean srq = true;
    private boolean eoi_i = true;
    private boolean eoi_o = true;

    // Data handling
    private String filename = "";
    private boolean oldRom = false;
    private int dataIndex = 0;
    private ByteArrayOutputStream saveBuffer = new ByteArrayOutputStream();
    private int senderTimeout = 0;
    private int secondaryAddress = 0;

    // Load data buffer
    private byte[] loadData = new byte[0];
    private int loadAddress = 0x0401;

    // Error channel (like real drive channel #15)
    private int errorCode = 0;
    private String errorMessage = "OK";
    private int errorTrack = 0;
    private int errorSector = 0;

    // D64 Disk Image
    private D64DiscImage disk = null;

    // Debug
    private boolean debug = false;

    // ==================== Constructor ====================

    public void reset() {
        state = STATE_IDLE;
        filename = "";
        saveBuffer.reset();
        oldRom = false;
        dataIndex = 0;
        senderTimeout = 0;
        secondaryAddress = 0;

        dio = 0x00;
        hostDio = 0xff;
        ndac_i = true;
        ndac_o = true;
        nrfd_i = true;
        nrfd_o = true;
        atn = true;
        dav_i = true;
        dav_o = true;
        eoi_i = true;
        eoi_o = true;

        loadData = new byte[0];

        // Reset error channel
        errorCode = 0;
        errorMessage = "OK";
        errorTrack = 0;
        errorSector = 0;
    }

    // ==================== Disk Operations ====================

    public void insertDisk(D64DiscImage d64) {
        this.disk = d64;
        setErrorChannel(0, "OK");
        if (debug) {
            System.out.println(
                    "IEEE: Disk inserted: " + (d64 != null ? d64.getDiskName() : "none"));
        }
    }

    public void ejectDisk() {
        this.disk = null;
        if (debug) {
            System.out.println("IEEE: Disk ejected");
        }
    }

    public boolean hasDisk() {
        return disk != null && disk.isLoaded();
    }

    public D64DiscImage getDisk() {
        return disk;
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    // ==================== Direct Data Loading (for PRG files) ====================

    public void ieeeLoadData(int addr, byte[] bytes) {
        loadAddress = addr;

        loadData = new byte[bytes.length + 2];
        loadData[0] = (byte) (addr & 0xFF);
        loadData[1] = (byte) ((addr >> 8) & 0xFF);
        System.arraycopy(bytes, 0, loadData, 2, bytes.length);

        dataIndex = 0;
        state = STATE_IDLE;
        setErrorChannel(0, "OK");

        if (debug) {
            System.out.println(
                    "IEEE: Direct load "
                            + bytes.length
                            + " bytes at $"
                            + String.format("%04X", addr));
        }
    }

    public void resetLoadData() {
        loadData = new byte[0];
        dataIndex = 0;
    }

    // ==================== Error Channel ====================

    private void setErrorChannel(int code, String message) {
        this.errorCode = code;
        this.errorMessage = message;
        this.errorTrack = 0;
        this.errorSector = 0;

        if (debug && code != 0) {
            System.out.println("IEEE: Error " + code + ", " + message);
        }
    }

    private void setErrorChannel(int code, String message, int track, int sector) {
        this.errorCode = code;
        this.errorMessage = message;
        this.errorTrack = track;
        this.errorSector = sector;

        if (debug && code != 0) {
            System.out.println("IEEE: Error " + code + ", " + message + "," + track + "," + sector);
        }
    }

    /**
     * Returns error channel string (for Channel #15) Format: "CC, MESSAGE,TT,SS" e.g. "62, FILE NOT
     * FOUND,00,00"
     */
    public String getErrorChannelString() {
        return String.format(
                "%02d, %s,%02d,%02d", errorCode, errorMessage, errorTrack, errorSector);
    }

    public int getErrorCode() {
        return errorCode;
    }

    // ==================== Timeout ====================

    public void checkTimeout() {
        if (!enabled) return;
        if (state == STATE_LOAD && senderTimeout > 0 && --senderTimeout == 0) {
            if (debug) {
                System.out.println("IEEE: Sender timeout, resetting");
            }
            state = STATE_IDLE;
        }
    }

    // ==================== Data Processing ====================

    private void dataIn(int d8) {
        if (!atn) {
            handleCommand(d8);
        } else {
            handleData(d8);
        }
    }

    private void handleCommand(int cmd) {
        if (debug) {
            System.out.println(
                    "IEEE: CMD $"
                            + String.format("%02X", cmd)
                            + " ("
                            + describeCommand(cmd)
                            + ") state="
                            + stateName(state));
        }

        switch (state) {
            case STATE_IDLE:
                switch (cmd) {
                    case 0x20 + MY_ADDRESS:
                        // LISTEN to device 8
                        state = STATE_LISTEN;
                        break;
                    case 0x40 + MY_ADDRESS:
                        // TALK from device 8
                        state = STATE_LOAD_READY;
                        dataIndex = 0;
                        break;
                        // UNLISTEN - ignore in idle
                    case 0x3F:
                        break;
                        // UNTALK - ignore in idle
                    case 0x5F:
                        break;
                    default:
                        break;
                }
                break;

            case STATE_LISTEN:
                if (cmd == 0x3F) {
                    // UNLISTEN
                    state = STATE_IDLE;
                } else if ((cmd & 0xF0) == 0xF0) {
                    // OPEN channel (secondary address $F0-$FF)
                    secondaryAddress = cmd & 0x0F;
                    filename = "";
                    state = STATE_FILENAME;
                } else if ((cmd & 0xF0) == 0xE0) {
                    // CLOSE channel
                    secondaryAddress = cmd & 0x0F;
                    state = STATE_IDLE;
                } else if ((cmd & 0xF0) == 0x60) {
                    // DATA channel for output (secondary address $60-$6F)
                    secondaryAddress = cmd & 0x0F;
                    if (secondaryAddress == 1) {
                        // Save mode
                        saveBuffer.reset();
                        state = STATE_SAVE;
                    }
                }
                break;

            case STATE_FILENAME:
                if (cmd == 0x3F) {
                    // UNLISTEN - filename complete, process it
                    processFilename();
                    state = STATE_IDLE;
                }
                break;

            case STATE_LOAD:
            case STATE_LOAD_READY:
                if (cmd == 0x5F) {
                    // UNTALK
                    state = STATE_IDLE;
                } else if ((cmd & 0xF0) == 0x60) {
                    // Secondary address during TALK
                    secondaryAddress = cmd & 0x0F;
                }
                break;

            case STATE_SAVE:
                if (cmd == 0x3F) {
                    // UNLISTEN - save complete
                    processSave();
                    state = STATE_IDLE;
                }
                break;
        }
    }

    private void handleData(int d8) {
        if (debug && state == STATE_FILENAME) {
            System.out.println(
                    "IEEE: Data $"
                            + String.format("%02X", d8)
                            + " '"
                            + (char) (d8 >= 32 && d8 < 127 ? d8 : '.')
                            + "'");
        }

        switch (state) {
            case STATE_FILENAME:
                if (d8 >= 32 && d8 < 128) {
                    filename += (char) d8;
                }
                break;

            case STATE_SAVE:
                saveBuffer.write(d8);
                break;
        }
    }

    // ==================== File Operations ====================

    private void processFilename() {
        if (debug) {
            System.out.println(
                    "IEEE: Process filename: \"" + filename + "\" SA=" + secondaryAddress);
        }

        // Trim and normalize
        filename = filename.trim();

        // Directory request?
        if (filename.equals("$") || filename.startsWith("$:") || filename.startsWith("$0:")) {
            prepareDirectoryListing();
            return;
        }

        // Wildcard = first file
        if (filename.equals("*") || filename.isEmpty()) {
            loadFirstFile();
            return;
        }

        // Remove drive prefix (0:, 1:, etc.)
        if (filename.length() > 2 && filename.charAt(1) == ':') {
            filename = filename.substring(2);
        }

        // Remove file type suffix (,P ,S etc.)
        int commaPos = filename.indexOf(',');
        if (commaPos > 0) {
            filename = filename.substring(0, commaPos);
        }

        // Load specific file
        loadFileByName(filename);
    }

    private void prepareDirectoryListing() {
        if (!hasDisk()) {
            loadData = new byte[0];
            setErrorChannel(74, "DRIVE NOT READY");
            return;
        }

        loadData = generateDirectoryListing();
        dataIndex = 0;
        setErrorChannel(0, "OK");

        if (debug) {
            System.out.println("IEEE: Directory listing prepared, " + loadData.length + " bytes");
        }
    }

    private void loadFirstFile() {
        if (!hasDisk()) {
            loadData = new byte[0];
            setErrorChannel(74, "DRIVE NOT READY");
            return;
        }

        D64DiscImage.DirEntry[] dir = disk.getDirectory();
        for (D64DiscImage.DirEntry entry : dir) {
            if (entry != null && entry.fileType == D64DiscImage.FILE_PRG && entry.closed) {
                loadFileEntry(entry);
                return;
            }
        }

        // No PRG file found
        loadData = new byte[0];
        setErrorChannel(62, "FILE NOT FOUND");
    }

    private void loadFileByName(String name) {
        if (!hasDisk()) {
            loadData = new byte[0];
            setErrorChannel(74, "DRIVE NOT READY");
            return;
        }

        name = name.toUpperCase().trim();

        // Try exact match first
        D64DiscImage.DirEntry entry = disk.findFile(name);

        // Try wildcard match
        if (entry == null && (name.contains("*") || name.contains("?"))) {
            entry = findFileWildcard(name);
        }

        // Try partial match (like real drive)
        if (entry == null) {
            entry = findFilePartial(name);
        }

        if (entry == null) {
            // No data - PET BASIC will show "?FILE NOT FOUND ERROR"
            loadData = new byte[0];
            setErrorChannel(62, "FILE NOT FOUND");
            if (debug) {
                System.out.println("IEEE: File not found: " + name);
            }
            return;
        }

        loadFileEntry(entry);
    }

    private void loadFileEntry(D64DiscImage.DirEntry entry) {
        byte[] fileData = disk.readFile(entry);
        if (fileData == null || fileData.length < 2) {
            loadData = new byte[0];
            setErrorChannel(21, "READ ERROR", entry.sideTrack, entry.sideSector);
            return;
        }

        loadData = fileData;
        loadAddress = (fileData[0] & 0xFF) | ((fileData[1] & 0xFF) << 8);
        dataIndex = 0;
        setErrorChannel(0, "OK");

        if (debug) {
            System.out.println(
                    "IEEE: Loaded \""
                            + entry.filename
                            + "\" "
                            + fileData.length
                            + " bytes at $"
                            + String.format("%04X", loadAddress));
        }
    }

    private D64DiscImage.DirEntry findFileWildcard(String pattern) {
        // Convert CBM wildcard to regex
        String regex = pattern.replace(".", "\\.").replace("*", ".*").replace("?", ".");

        D64DiscImage.DirEntry[] dir = disk.getDirectory();
        for (D64DiscImage.DirEntry entry : dir) {
            if (entry != null && entry.fileType != 0 && entry.closed) {
                if (entry.filename.toUpperCase().matches(regex)) {
                    return entry;
                }
            }
        }
        return null;
    }

    private D64DiscImage.DirEntry findFilePartial(String name) {
        D64DiscImage.DirEntry[] dir = disk.getDirectory();
        for (D64DiscImage.DirEntry entry : dir) {
            if (entry != null && entry.fileType != 0 && entry.closed) {
                if (entry.filename.toUpperCase().startsWith(name)) {
                    return entry;
                }
            }
        }
        return null;
    }

    private void processSave() {
        if (!hasDisk()) {
            setErrorChannel(74, "DRIVE NOT READY");
            System.out.println("IEEE: Save failed - no disk");
            return;
        }

        if (filename.isEmpty()) {
            setErrorChannel(34, "SYNTAX ERROR");
            System.out.println("IEEE: Save failed - no filename");
            return;
        }

        byte[] data = saveBuffer.toByteArray();
        if (data.length == 0) {
            setErrorChannel(34, "SYNTAX ERROR");
            System.out.println("IEEE: Save failed - no data");
            return;
        }

        // Check if file already exists
        D64DiscImage.DirEntry existing = disk.findFile(filename.toUpperCase());
        if (existing != null) {
            // Check for @: prefix (replace)
            if (!filename.startsWith("@:") && !filename.startsWith("@0:")) {
                setErrorChannel(63, "FILE EXISTS");
                System.out.println("IEEE: Save failed - file exists: " + filename);
                return;
            }
            // Remove @: prefix for actual save
            if (filename.startsWith("@:")) {
                filename = filename.substring(2);
            } else if (filename.startsWith("@0:")) {
                filename = filename.substring(3);
            }
        }

        boolean success = disk.saveFile(filename, data, D64DiscImage.FILE_PRG);

        if (success) {
            setErrorChannel(0, "OK");
        } else {
            setErrorChannel(72, "DISK FULL");
        }

        if (debug || !success) {
            System.out.println(
                    "IEEE: Save \""
                            + filename
                            + "\" "
                            + (success ? "OK" : "FAILED")
                            + " ("
                            + data.length
                            + " bytes)");
        }
    }

    // ==================== Directory Listing ====================

    protected int directoryLoadAddress = 0x0401;

    public void setDirectoryLoadAddress(int address) {
        directoryLoadAddress = address & 65535;
    }

    private byte[] generateDirectoryListing() {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();

        // PET BASIC start address
        int basicStart = directoryLoadAddress;
        int currentAddr = basicStart;

        // Load address bytes
        baos.write(basicStart & 0xFF);
        baos.write((basicStart >> 8) & 0xFF);

        // === Header line: disk name ===
        currentAddr = writeDirectoryLine(baos, currentAddr, 0, true, getDiskHeader());

        // === File entries ===
        D64DiscImage.DirEntry[] dir = disk.getDirectory();
        for (D64DiscImage.DirEntry entry : dir) {
            if (entry == null || entry.fileType == 0) continue;

            String line = formatDirectoryEntry(entry);
            currentAddr = writeDirectoryLine(baos, currentAddr, entry.sizeInBlocks, false, line);
        }

        // === Blocks free line ===
        int blocksFree = getBlocksFree();
        currentAddr = writeDirectoryLine(baos, currentAddr, blocksFree, false, "BLOCKS FREE.");

        // End of program
        baos.write(0x00);
        baos.write(0x00);

        return baos.toByteArray();
    }

    private int writeDirectoryLine(
            ByteArrayOutputStream baos,
            int currentAddr,
            int lineNum,
            boolean reverse,
            String content) {

        ByteArrayOutputStream line = new ByteArrayOutputStream();

        // Placeholder for link address
        line.write(0x00);
        line.write(0x00);

        // Line number (blocks)
        line.write(lineNum & 0xFF);
        line.write((lineNum >> 8) & 0xFF);

        // Reverse video for header
        if (reverse) {
            line.write(0x12); // RVS ON
        }

        // Content
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            line.write(c & 0xFF);
        }

        // End of line
        line.write(0x00);

        byte[] lineData = line.toByteArray();
        int nextAddr = currentAddr + lineData.length;

        // Fill in link address
        lineData[0] = (byte) (nextAddr & 0xFF);
        lineData[1] = (byte) ((nextAddr >> 8) & 0xFF);

        // Write to output
        try {
            baos.write(lineData);
        } catch (Exception e) {
        }

        return nextAddr;
    }

    protected String getDiskHeader() {
        StringBuilder sb = new StringBuilder();
        sb.append("\"");

        // Disk name (16 chars) - cleaned
        String name = cleanFilename(disk.getDiskName());
        sb.append(padRight(name, 16));

        sb.append("\" ");

        // Disk ID
        byte[] bam = disk.readSector(18, 0);
        if (bam != null && bam.length > 163) {
            char id1 = (char) (bam[162] & 0x7F);
            char id2 = (char) (bam[163] & 0x7F);
            if (id1 >= 32 && id1 < 127) sb.append(id1);
            else sb.append('0');
            if (id2 >= 32 && id2 < 127) sb.append(id2);
            else sb.append('0');
        } else {
            sb.append("00");
        }

        sb.append(" 2A"); // DOS type

        return sb.toString();
    }

    private String formatDirectoryEntry(D64DiscImage.DirEntry entry) {
        StringBuilder sb = new StringBuilder();

        // Padding based on block count
        if (entry.sizeInBlocks < 10) sb.append("   ");
        else if (entry.sizeInBlocks < 100) sb.append("  ");
        else if (entry.sizeInBlocks < 1000) sb.append(" ");

        // Clean filename - convert PETSCII to printable ASCII
        String cleanName = cleanFilename(entry.filename);

        // Filename in quotes
        sb.append("\"");
        sb.append(cleanName);
        sb.append("\"");

        // Padding after filename (based on clean name length)
        int pad = 16 - cleanName.length();
        for (int i = 0; i < pad; i++) sb.append(" ");

        sb.append(" ");

        // File type with flags
        if (!entry.closed) sb.append("*");
        else sb.append(" ");

        sb.append(getFileTypeString(entry.fileType));

        if (entry.locked) sb.append("<");

        return sb.toString();
    }

    /**
     * Clean a PETSCII filename for display. Removes padding characters ($A0) and converts to
     * printable ASCII.
     */
    private String cleanFilename(String name) {
        if (name == null) return "";

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            int c = name.charAt(i) & 0xFF;

            // $A0 (160) = shifted space = end of filename / padding
            if (c == 0xA0 || c == 160) {
                break;
            }

            // Convert PETSCII to ASCII
            if (c >= 0x41 && c <= 0x5A) {
                // PETSCII uppercase A-Z -> ASCII A-Z
                sb.append((char) c);
            } else if (c >= 0x61 && c <= 0x7A) {
                // PETSCII lowercase a-z -> ASCII A-Z (uppercase)
                sb.append((char) (c - 32));
            } else if (c >= 0xC1 && c <= 0xDA) {
                // PETSCII shifted letters -> ASCII A-Z
                sb.append((char) (c - 0x80));
            } else if (c >= 0x20 && c <= 0x3F) {
                // Printable: space, digits, punctuation
                sb.append((char) c);
            } else if (c == 0x00) {
                // Null = end
                break;
            } else {
                // Other characters: show as-is if printable, else skip
                if (c >= 32 && c < 127) {
                    sb.append((char) c);
                }
            }
        }
        return sb.toString();
    }

    private String getFileTypeString(int type) {
        switch (type) {
            case D64DiscImage.FILE_DEL:
                return "DEL";
            case D64DiscImage.FILE_SEQ:
                return "SEQ";
            case D64DiscImage.FILE_PRG:
                return "PRG";
            case D64DiscImage.FILE_USR:
                return "USR";
            case D64DiscImage.FILE_REL:
                return "REL";
            default:
                return "???";
        }
    }

    protected int getBlocksFree() {
        byte[] bam = disk.readSector(18, 0);
        if (bam == null) return 0;

        int free = 0;
        for (int track = 1; track <= 35; track++) {
            if (track == 18) continue; // Skip directory track
            int offset = 4 * track;
            if (offset < bam.length) {
                free += bam[offset] & 0xFF;
            }
        }
        return free;
    }

    private String padRight(String s, int len) {
        if (s.length() >= len) return s.substring(0, len);
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() < len) sb.append(" ");
        return sb.toString();
    }

    // ==================== IEEE-488 Signal Methods ====================

    public void DIOout(int d8) {
        hostDio = d8 & 0xFF;
    }

    public boolean isTalking() {
        return state == STATE_LOAD;
    }

    public int DIOin() {
        return dio;
    }

    public boolean NDACin() {
        return (!enabled || ndac_i) && ndac_o;
    }

    public void NDACout(boolean flag) {
        if (!enabled) {
            ndac_o = flag;
            return;
        }
        if (!ndac_o && flag) {
            // Rising edge of NDAC - data accepted
            if (state == STATE_LOAD) {
                dav_i = true;
                eoi_i = true;
                dataIndex++;

                if (dataIndex >= loadData.length) {
                    senderTimeout = 0;
                } else {
                    senderTimeout = SENDER_TIMEOUT;
                }
            }
        }
        ndac_o = flag;
    }

    public boolean NRFDin() {
        return (!enabled || nrfd_i) && nrfd_o;
    }

    public void NRFDout(boolean flag) {
        if (!enabled) {
            nrfd_o = flag;
            return;
        }
        if (!nrfd_o && flag) {
            // Rising edge of NRFD - ready for next byte
            if (state == STATE_LOAD && dataIndex < loadData.length) {
                dio = (loadData[dataIndex] & 0xFF) ^ 0xFF;
                dav_i = false;
                if (dataIndex == loadData.length - 1) {
                    eoi_i = false; // Last byte
                }
            }
        }
        nrfd_o = flag;
    }

    public boolean EOIin() {
        return (!enabled || eoi_i) && eoi_o;
    }

    public void EOIout(boolean flag) {
        eoi_o = flag;
    }

    public void ATNout(boolean flag) {
        if (!enabled) {
            atn = flag;
            return;
        }
        if (atn && !flag) {
            // ATN asserted (active low)
            ndac_i = false;
        } else if (!atn && flag) {
            // ATN released
            if (state == STATE_LOAD_READY) {
                state = STATE_LOAD;
                dataIndex = 0;
                senderTimeout = SENDER_TIMEOUT;

                // Prepare first byte
                if (loadData.length > 0 && nrfd_o) {
                    dio = (loadData[0] & 0xFF) ^ 0xFF;
                    dav_i = false;
                    if (loadData.length == 1) {
                        eoi_i = false;
                    }
                }
            } else if (state == STATE_LOAD && nrfd_o && dataIndex < loadData.length) {
                dio = (loadData[dataIndex] & 0xFF) ^ 0xFF;
                dav_i = false;
                if (dataIndex == loadData.length - 1) {
                    eoi_i = false;
                }
            }
        }
        atn = flag;
    }

    public void DAVout(boolean flag) {
        if (!enabled) {
            dav_o = flag;
            return;
        }
        if (dav_o && !flag) {
            // DAV asserted - data valid
            ndac_i = true;
            nrfd_i = false;
            dataIn(hostDio ^ 0xFF);
        } else if (!dav_o && flag) {
            // DAV released
            ndac_i = false;
            nrfd_i = true;
        }
        dav_o = flag;
    }

    public boolean DAVin() {
        return (!enabled || dav_i) && dav_o;
    }

    public boolean SRQin() {
        return srq;
    }

    // ==================== Accessors ====================

    public int getLoadAddress() {
        return loadAddress;
    }

    public boolean hasData() {
        return loadData != null && loadData.length > 2;
    }

    // ==================== Debug Helpers ====================

    private String stateName(int state) {
        switch (state) {
            case STATE_IDLE:
                return "IDLE";
            case STATE_LISTEN:
                return "LISTEN";
            case STATE_FILENAME:
                return "FILENAME";
            case STATE_LOAD:
                return "LOAD";
            case STATE_LOAD_READY:
                return "LOAD_READY";
            case STATE_SAVE:
                return "SAVE";
            default:
                return "?";
        }
    }

    private String describeCommand(int cmd) {
        if (cmd == 0x3F) return "UNLISTEN";
        if (cmd == 0x5F) return "UNTALK";
        if ((cmd & 0xE0) == 0x20) return "LISTEN " + (cmd & 0x1F);
        if ((cmd & 0xE0) == 0x40) return "TALK " + (cmd & 0x1F);
        if ((cmd & 0xF0) == 0x60) return "SECOND " + (cmd & 0x0F);
        if ((cmd & 0xF0) == 0xE0) return "CLOSE " + (cmd & 0x0F);
        if ((cmd & 0xF0) == 0xF0) return "OPEN " + (cmd & 0x0F);
        return "?";
    }
}
