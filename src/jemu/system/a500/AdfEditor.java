/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Adf Editor hardware component for Amiga 500.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a500;

/*
 * ============================================================================
 *  Amiga ADF Image Editor - Java 8 Edition
 *  Copyright (c) 2026 by Devil-System
 *  Freeware fuer Jedermann.
 *
 *  Standalone Swing application for inspecting and editing AmigaDOS ADF
 *  floppy disk images (OFS / FFS, 880 KB).
 *
 *  Features:
 *    - Create new ADF images (OFS / FFS formatted or unformatted, custom label)
 *    - Read OFS / FFS ADF images
 *    - Browse all directories and files including system folders
 *    - Extract files to disk (single & extract all)
 *    - Inject / overwrite files into the image
 *    - Create folders inside the image
 *    - Delete & Rename files
 *    - Close the current ADF
 *    - Editable Text & Hex views with "Save Changes" functionality
 *    - ILBM / ANIM Image preview (first frame decoding, HAM6/8, EHB support)
 *    - Save the modified ADF
 *    - Block bitmap visualisation
 *    - Native java.awt.FileDialog for reliable file picking
 *
 *  Build & Run (requires JDK 8 or later):
 *      javac AdfEditor.java
 *      java  AdfEditor
 *
 *  Or as runnable JAR:
 *      jar cfe AdfEditor.jar AdfEditor *.class
 *      java -jar AdfEditor.jar
 * ============================================================================
 */

import javax.swing.*;
import javax.swing.event.*;
import javax.swing.tree.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.Calendar;
import java.util.List;

public class AdfEditor extends JFrame {

    // ====================================================================
    //  Constants (AmigaDOS layout)
    // ====================================================================
    private static final int SECTOR_SIZE = 512;
    private static final int POINTER_COUNT = 72;
    private static final int ROOT_BITMAP_COUNT = 25;
    private static final int BITMAP_LONGS = 127;
    private static final int OFS_DATA_SIZE = 488;
    private static final long FILE_TYPE = 0xFFFFFFFDL;

    // ====================================================================
    //  i18n
    // ====================================================================
    private static final Map<String, Map<String, String>> I18N = new LinkedHashMap<>();

    static {
        Map<String, String> en = new LinkedHashMap<>();
        en.put("title", "Amiga ADF Image Editor");
        en.put("menuFile", "File");
        en.put("menuNew", "New ADF...");
        en.put("menuOpen", "Open ADF...");
        en.put("menuClose", "Close ADF");
        en.put("menuDefrag", "Defragment Disk...");
        en.put("menuFormat", "Format Disk...");
        en.put("menuSave", "Save edited ADF...");
        en.put("menuExit", "Exit");
        en.put("menuLang", "Language");
        en.put("menuHelp", "Help");
        en.put("menuAbout", "About");
        en.put("btnExtract", "Extract");
        en.put("btnExtractAll", "Extract All");
        en.put("btnInject", "Inject / Replace");
        en.put("btnDelete", "Delete");
        en.put("btnRename", "Rename");
        en.put("btnNewFolder", "New Folder");
        en.put("btnPlay", "Play");
        en.put("btnPause", "Pause");
        en.put("animFrame", "Frame %d / %d");
        en.put("animSpeed", "Speed:");
        en.put("btnModPlay", "Play MOD");
        en.put("btnModStop", "Stop");
        en.put("modInfo", "MOD: %s");
        en.put("modPos", "Pos %d / Row %d");
        en.put("btnView", "Text View");
        en.put("btnHex", "Hex View");
        en.put("btnSaveEdits", "Save Changes");
        en.put("colName", "Name");
        en.put("colSize", "Size");
        en.put("colSector", "Sector");
        en.put("status", "Ready");
        en.put("statusLoaded", "Loaded: %s (%s, %d free blocks)");
        en.put("statusExtracted", "Extracted %s to %s");
        en.put("statusInjected", "%d file(s) added to %s");
        en.put("statusSaved", "Saved as %s");
        en.put("newAdfTitle", "Create New ADF");
        en.put("newAdfOFS", "Formatted (OFS)");
        en.put("newAdfFFS", "Formatted (FFS)");
        en.put("newAdfUnformatted", "Unformatted (blank)");
        en.put("newAdfLabel", "Disk Label:");
        en.put("statusCreated", "New ADF created (%s)");
        en.put("statusDefrag", "Defragmented: %d files optimized");
        en.put(
                "askDefrag",
                "Defragment disk '%s'?\nAll data blocks will be reorganized for contiguous access.\nThe directory structure is preserved.");
        en.put("askFormat", "Format disk '%s'?\nALL data on this disk will be permanently erased!");
        en.put("statusFormatted", "Disk formatted: %s (%s)");
        en.put("statusClosed", "ADF closed");
        en.put("promptNewFolder", "Enter folder name:");
        en.put("statusFolderCreated", "Folder '%s' created");
        en.put("errorUnformatted", "Operation not available on unformatted disk.");
        en.put("errorOpen", "Could not open ADF: %s");
        en.put("errorSave", "Could not save ADF: %s");
        en.put("errorExtract", "Extraction failed: %s");
        en.put("errorInject", "Inject failed: %s");
        en.put("askOverwrite", "File '%s' exists. Overwrite?");
        en.put("askDelete", "Delete file '%s' permanently from ADF?");
        en.put("promptRename", "Enter new name for '%s':");
        en.put("noSelection", "No file selected");
        en.put("integrity", "Integrity");
        en.put("free", "Free");
        en.put("used", "Used");
        en.put("label", "Label");
        en.put("sectors", "Sectors");
        en.put("blockMap", "Block map (green = free, grey = used)");
        en.put(
                "about",
                "Amiga ADF Image Editor \u2014 Java 8 Edition\n"
                        + "(c) 2026 by Devil-System \u2014 Freeware for everyone.\n\n"
                        + "Features:\n"
                        + "  - Create new ADF images (OFS / FFS / unformatted)\n"
                        + "  - Open, browse, edit and save AmigaDOS disk images\n"
                        + "  - Inject, extract, delete, rename files & folders\n"
                        + "  - Create folders inside the image\n"
                        + "  - Text & Hex editing with save\n"
                        + "  - ILBM preview & ANIM animation playback (HAM6/8, EHB)\n"
                        + "  - ProTracker MOD playback\n"
                        + "  - Block bitmap visualisation\n"
                        + "  - Keyboard shortcuts (Ctrl+N/O/S/W)");
        I18N.put("en", en);

        Map<String, String> de = new LinkedHashMap<>(en);
        de.put("title", "Amiga ADF Image Editor");
        de.put("menuFile", "Datei");
        de.put("menuNew", "Neue ADF...");
        de.put("menuOpen", "ADF oeffnen...");
        de.put("menuClose", "ADF schliessen");
        de.put("menuDefrag", "Disk defragmentieren...");
        de.put("menuFormat", "Disk formatieren...");
        de.put("menuSave", "Bearbeitete ADF speichern...");
        de.put("menuExit", "Beenden");
        de.put("menuLang", "Sprache");
        de.put("menuHelp", "Hilfe");
        de.put("menuAbout", "Ueber");
        de.put("btnExtract", "Extrahieren");
        de.put("btnExtractAll", "Alle Extrahieren");
        de.put("btnInject", "Hinzufuegen / Ersetzen");
        de.put("btnDelete", "Loeschen");
        de.put("btnRename", "Umbenennen");
        de.put("btnNewFolder", "Neuer Ordner");
        de.put("btnPlay", "Abspielen");
        de.put("btnPause", "Pause");
        de.put("animFrame", "Bild %d / %d");
        de.put("animSpeed", "Geschw.:");
        de.put("btnModPlay", "MOD abspielen");
        de.put("btnModStop", "Stopp");
        de.put("modInfo", "MOD: %s");
        de.put("modPos", "Pos %d / Z. %d");
        de.put("btnView", "Text Editor");
        de.put("btnHex", "Hex Editor");
        de.put("btnSaveEdits", "Aenderungen speichern");
        de.put("colName", "Name");
        de.put("colSize", "Groesse");
        de.put("colSector", "Sektor");
        de.put("status", "Bereit");
        de.put("statusLoaded", "Geladen: %s (%s, %d freie Bloecke)");
        de.put("statusExtracted", "%s extrahiert nach %s");
        de.put("statusInjected", "%d Datei(en) in %s hinzugefuegt");
        de.put("statusSaved", "Gespeichert als %s");
        de.put("newAdfTitle", "Neue ADF erstellen");
        de.put("newAdfOFS", "Formatiert (OFS)");
        de.put("newAdfFFS", "Formatiert (FFS)");
        de.put("newAdfUnformatted", "Unformatiert (leer)");
        de.put("newAdfLabel", "Disk-Label:");
        de.put("statusCreated", "Neue ADF erstellt (%s)");
        de.put("statusDefrag", "Defragmentiert: %d Dateien optimiert");
        de.put(
                "askDefrag",
                "Disk '%s' defragmentieren?\nAlle Datenbloecke werden fuer lueckenlosen Zugriff neu angeordnet.\nDie Verzeichnisstruktur bleibt erhalten.");
        de.put(
                "askFormat",
                "Disk '%s' formatieren?\nALLE Daten auf dieser Disk werden dauerhaft geloescht!");
        de.put("statusFormatted", "Disk formatiert: %s (%s)");
        de.put("statusClosed", "ADF geschlossen");
        de.put("promptNewFolder", "Ordnername eingeben:");
        de.put("statusFolderCreated", "Ordner '%s' erstellt");
        de.put("errorUnformatted", "Operation auf unformatierter Diskette nicht moeglich.");
        de.put("errorOpen", "ADF konnte nicht geoeffnet werden: %s");
        de.put("errorSave", "ADF konnte nicht gespeichert werden: %s");
        de.put("errorExtract", "Extrahieren fehlgeschlagen: %s");
        de.put("errorInject", "Einfuegen fehlgeschlagen: %s");
        de.put("askOverwrite", "Datei '%s' existiert. Ueberschreiben?");
        de.put("askDelete", "Datei '%s' dauerhaft aus ADF loeschen?");
        de.put("promptRename", "Neuer Name fuer '%s':");
        de.put("noSelection", "Keine Datei gewaehlt");
        de.put("integrity", "Integritaet");
        de.put("free", "Frei");
        de.put("used", "Belegt");
        de.put("label", "Label");
        de.put("sectors", "Sektoren");
        de.put("blockMap", "Blockkarte (gruen = frei, grau = belegt)");
        de.put(
                "about",
                "Amiga ADF Image Editor \u2014 Java 8 Edition\n"
                        + "(c) 2026 by Devil-System \u2014 Freeware fuer Jedermann.\n\n"
                        + "Funktionen:\n"
                        + "  - Neue ADF-Images erstellen (OFS / FFS / unformatiert)\n"
                        + "  - Oeffnen, durchsuchen, bearbeiten und speichern\n"
                        + "  - Dateien einfuegen, extrahieren, loeschen, umbenennen\n"
                        + "  - Ordner im Image anlegen\n"
                        + "  - Text- & Hex-Editor mit Speichern\n"
                        + "  - ILBM-Vorschau & ANIM-Animationswiedergabe (HAM6/8, EHB)\n"
                        + "  - ProTracker MOD Wiedergabe\n"
                        + "  - Block-Bitmap-Anzeige\n"
                        + "  - Tastaturkuerzel (Strg+N/O/S/W)");
        I18N.put("de", de);
    }

    private String lang = "en";

    private String t(String key) {
        Map<String, String> table = I18N.get(lang);
        if (table != null && table.containsKey(key)) return table.get(key);
        return I18N.get("en").get(key);
    }

    // ====================================================================
    //  ADF CORE
    // ====================================================================
    public static class AdfEntry {
        public String name;
        public String kind; // "file" | "dir" | "root"
        public int sector;
        public int parent;
        public long size;
        public String path;
        public List<AdfEntry> children = new ArrayList<>();

        public AdfEntry(String name, String kind, int sector, int parent, long size, String path) {
            this.name = name;
            this.kind = kind;
            this.sector = sector;
            this.parent = parent;
            this.size = size;
            this.path = path;
        }

        @Override
        public String toString() {
            if ("file".equals(kind)) return "[FILE] " + name + "  (" + size + " B)";
            if ("root".equals(kind)) return name + ":";
            return "[DIR ] " + name;
        }
    }

    public static class AdfDisk {
        private final byte[] bytes;
        private final int sectors;
        private final int rootSector;
        private final String diskType;
        private final List<Integer> bitmapBlocks = new ArrayList<>();
        private final List<Integer> bitmap = new ArrayList<>();
        private boolean rawDisk = false;

        public AdfDisk(byte[] data) {
            this(data, false);
        }

        private AdfDisk(byte[] data, boolean raw) {
            if (data.length % SECTOR_SIZE != 0)
                throw new IllegalArgumentException("ADF size not a multiple of 512.");
            this.bytes = Arrays.copyOf(data, data.length);
            this.sectors = data.length / SECTOR_SIZE;
            if (this.sectors < 10) throw new IllegalArgumentException("Image too small.");
            this.rawDisk = raw;
            if (raw) {
                this.diskType = "Unformatted";
                this.rootSector = sectors / 2;
            } else {
                String sig = readString(0, 3);
                if (!"DOS".equals(sig))
                    throw new IllegalArgumentException("Not an AmigaDOS image (no 'DOS' header).");
                int dosType = readU8(3);
                this.diskType = (dosType % 2 == 0) ? "OFS" : "FFS";
                this.rootSector = sectors / 2;
                if (readU32(rootSector * SECTOR_SIZE) != 2L)
                    throw new IllegalArgumentException("Root block invalid.");
                loadBitmap();
            }
        }

        public String diskType() {
            return diskType;
        }

        public int sectors() {
            return sectors;
        }

        public boolean isRawDisk() {
            return rawDisk;
        }

        public int freeBlocks() {
            if (rawDisk) return sectors;
            int s = 0;
            for (int b : bitmap) s += b;
            return s;
        }

        public int usedBlocks() {
            if (rawDisk) return 0;
            return Math.max(0, sectors - freeBlocks() - 2);
        }

        public byte[] bytes() {
            return bytes;
        }

        public AdfEntry rootEntry() {
            if (rawDisk) {
                return new AdfEntry("Unformatted", "root", rootSector, 0, 0, "RAW:");
            }
            HeaderBlock root = readHeader(rootSector);
            return headerToEntry(
                    root, (root.name.isEmpty() ? "DF0" : root.name) + ":", new HashSet<>());
        }

        /** Factory: creates a new 880 KB ADF image. */
        public static AdfDisk createNew(
                boolean formatted, boolean ffs, String label, boolean bootable) {
            int totalSectors = 1760;
            byte[] data = new byte[totalSectors * SECTOR_SIZE];

            if (formatted) {
                // ---- Bootblock (sectors 0-1) ----
                data[0] = 'D';
                data[1] = 'O';
                data[2] = 'S';
                data[3] = (byte) (ffs ? 1 : 0);

                if (bootable) {
                    // Bootable: normale Struktur mit Checksumme
                    writeU32To(data, 8, 880L);
                    writeU32To(data, 4, 0L);
                    long bsum = 0;
                    for (int o = 0; o < 1024; o += 4) {
                        bsum +=
                                ((long) (data[o] & 0xFF) << 24)
                                        | ((long) (data[o + 1] & 0xFF) << 16)
                                        | ((long) (data[o + 2] & 0xFF) << 8)
                                        | (long) (data[o + 3] & 0xFF);
                        bsum &= 0xFFFFFFFFL;
                    }
                    writeU32To(data, 4, (-bsum) & 0xFFFFFFFFL);
                } else {
                    // DOS Disk (nicht bootfähig):
                    // Bootblock (Track 0): DOS bis DOS wiederholt
                    for (int i = 0; i < 512; i += 4) {
                        data[i] = 'D';
                        data[i + 1] = 'O';
                        data[i + 2] = 'S';
                        data[i + 3] = 0;
                    }
                    // 0x200-0x3FF: DOS bis DOSÿ, dann DOS bis DOS
                    for (int i = 512; i < 1024; i += 4) {
                        int val = ((i - 512) / 4) + 0x80;
                        if (val > 0xFF) val -= 0x100;
                        data[i] = 'D';
                        data[i + 1] = 'O';
                        data[i + 2] = 'S';
                        data[i + 3] = (byte) val;
                    }
                    // Root-Block Pointer bei Offset 8 = 880
                    writeU32To(data, 8, 880L);

                    // Root-Block und Bitmap-Block ÜBERSCHREIBEN das Pattern!
                    int rb = 880 * SECTOR_SIZE;
                    writeU32To(data, rb + 0, 2L);
                    writeU32To(data, rb + 4, 880L);
                    writeU32To(data, rb + 8, 0L);
                    writeU32To(data, rb + 12, 72L);
                    writeU32To(data, rb + 16, 0L);
                    writeU32To(data, rb + 316, 881L);

                    String dname2 =
                            (label != null && !label.trim().isEmpty()) ? label.trim() : "Empty";
                    data[rb + 432] = (byte) dname2.length();
                    for (int i = 0; i < dname2.length(); i++)
                        data[rb + 433 + i] = (byte) dname2.charAt(i);

                    Calendar cal = Calendar.getInstance();
                    int amigaDays = (int) ((cal.getTimeInMillis() / 86400000L) - 2922);
                    writeU32To(data, rb + 140, amigaDays);
                    writeU32To(
                            data,
                            rb + 144,
                            cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE));
                    writeU32To(data, rb + 148, cal.get(Calendar.SECOND) * 50);
                    writeU32To(data, rb + 420, amigaDays);
                    writeU32To(
                            data,
                            rb + 424,
                            cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE));
                    writeU32To(data, rb + 428, cal.get(Calendar.SECOND) * 50);
                    writeU32To(data, rb + 500, 0L);
                    writeU32To(data, rb + 508, 1L);
                    checksumAt(data, 880, 20);

                    int bb = 881 * SECTOR_SIZE;
                    for (int i = 0; i < BITMAP_LONGS; i++)
                        writeU32To(data, bb + (i + 1) * 4, 0xFFFFFFFFL);

                    long val = 0xFFFFFFFFL & ~((1L << 14) | (1L << 15));
                    writeU32To(data, bb + (27 + 1) * 4, val);
                    checksumAt(data, 881, 0);
                }

                // ---- Root block at sector 880 ----
                int rb = 880 * SECTOR_SIZE;
                writeU32To(data, rb + 0, 2L); // primary type = T_HEADER
                writeU32To(data, rb + 4, 880L); // header key (own sector)
                writeU32To(data, rb + 8, 0L); // block sequence (high)
                writeU32To(data, rb + 12, 72L); // hash table size
                writeU32To(data, rb + 16, 0L); // first hash entry (unused for root)
                writeU32To(data, rb + 316, 881L); // 1st bitmap block pointer
                String dname = (label != null && !label.trim().isEmpty()) ? label.trim() : "Empty";
                data[rb + 432] = (byte) dname.length();
                for (int i = 0; i < dname.length(); i++)
                    data[rb + 433 + i] = (byte) dname.charAt(i);
                // Date stamps (days since 1-Jan-1978, minutes, ticks)
                Calendar cal = Calendar.getInstance();
                int amigaDays =
                        (int) ((cal.getTimeInMillis() / 86400000L) - 2922); // 2922 = days 1970-1978
                writeU32To(data, rb + 140, amigaDays);
                writeU32To(
                        data,
                        rb + 144,
                        cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE));
                writeU32To(data, rb + 148, cal.get(Calendar.SECOND) * 50);
                writeU32To(data, rb + 420, amigaDays); // modification date
                writeU32To(
                        data,
                        rb + 424,
                        cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE));
                writeU32To(data, rb + 428, cal.get(Calendar.SECOND) * 50);
                writeU32To(data, rb + 500, 0L); // parent (0 for root)
                writeU32To(data, rb + 508, 1L); // secondary type = ST_ROOT
                checksumAt(data, 880, 20);

                // ---- Bitmap block at sector 881 ----
                int bb = 881 * SECTOR_SIZE;
                for (int i = 0; i < BITMAP_LONGS; i++)
                    writeU32To(data, bb + (i + 1) * 4, 0xFFFFFFFFL);
                // Mark root (sector 880) and bitmap (sector 881) as used
                // Sector 880 -> bitmap index 878 -> long 27, bit 14
                // Sector 881 -> bitmap index 879 -> long 27, bit 15
                long val = 0xFFFFFFFFL & ~((1L << 14) | (1L << 15));
                writeU32To(data, bb + (27 + 1) * 4, val);
                checksumAt(data, 881, 0);

                return new AdfDisk(data); // normal validation
            }

            // Unformatted: all zeros
            return new AdfDisk(data, true); // skip validation
        }

        public static AdfDisk createNew(boolean formatted, boolean ffs, String label) {
            return createNew(formatted, ffs, label, false);
        }

        private static void writeU32To(byte[] data, int offset, long value) {
            data[offset] = (byte) ((value >>> 24) & 0xFF);
            data[offset + 1] = (byte) ((value >>> 16) & 0xFF);
            data[offset + 2] = (byte) ((value >>> 8) & 0xFF);
            data[offset + 3] = (byte) (value & 0xFF);
        }

        private static void checksumAt(byte[] data, int sector, int checksumOffset) {
            int base = sector * SECTOR_SIZE;
            writeU32To(data, base + checksumOffset, 0L);
            long sum = 0;
            for (int o = 0; o < SECTOR_SIZE; o += 4) {
                sum +=
                        ((long) (data[base + o] & 0xFF) << 24)
                                | ((long) (data[base + o + 1] & 0xFF) << 16)
                                | ((long) (data[base + o + 2] & 0xFF) << 8)
                                | (long) (data[base + o + 3] & 0xFF);
                sum &= 0xFFFFFFFFL;
            }
            writeU32To(data, base + checksumOffset, (-sum) & 0xFFFFFFFFL);
        }

        public byte[] readFile(int sector) {
            HeaderBlock h = readHeader(sector);
            if (!"file".equals(h.kind)) throw new IllegalStateException("Not a file");
            byte[] data = new byte[(int) h.size];
            int offset = 0;
            int bytesPerBlock = "OFS".equals(diskType) ? OFS_DATA_SIZE : SECTOR_SIZE;
            int hdr = "OFS".equals(diskType) ? 24 : 0;
            List<Integer> dataSectors = collectDataSectors(h);
            for (int dataSector : dataSectors) {
                if (offset >= h.size) break;
                int start = dataSector * SECTOR_SIZE + hdr;
                int len = (int) Math.min(bytesPerBlock, h.size - offset);
                System.arraycopy(bytes, start, data, offset, len);
                offset += len;
            }
            return data;
        }

        public AdfEntry putFile(int folderSector, String rawName, byte[] data, boolean overwrite) {
            String name = cleanName(rawName);
            HeaderBlock folder = readHeader(folderSector);
            if ("file".equals(folder.kind))
                throw new IllegalStateException("Cannot inject into a file.");
            HeaderBlock existing = findChild(folderSector, name);
            if (existing != null) {
                if (!overwrite) throw new IllegalStateException("File '" + name + "' exists.");
                if (!"file".equals(existing.kind))
                    throw new IllegalStateException("'" + name + "' is a folder.");
                deleteFile(existing.sector);
            }
            loadBitmap();
            int bytesPerBlock = "OFS".equals(diskType) ? OFS_DATA_SIZE : SECTOR_SIZE;
            int dataBlockCount = (int) Math.ceil(data.length / (double) bytesPerBlock);
            int headerBlockCount =
                    Math.max(1, (int) Math.ceil(dataBlockCount / (double) POINTER_COUNT));
            int totalNeeded = dataBlockCount + headerBlockCount;
            if (countFreeBlocks() < totalNeeded)
                throw new IllegalStateException(
                        "Not enough free blocks (need " + totalNeeded + ").");

            int[] headerSectors = allocateBlocks(headerBlockCount);
            int[] dataSectors = allocateBlocks(dataBlockCount);
            int[][] groups = chunk(dataSectors, POINTER_COUNT);
            for (int i = 0; i < headerSectors.length; i++) {
                int current = headerSectors[i];
                int next = i + 1 < headerSectors.length ? headerSectors[i + 1] : 0;
                if (i == 0)
                    writeFileHeader(current, name, data.length, folderSector, groups[i], next);
                else writeExtensionBlock(current, headerSectors[0], groups[i], next);
            }
            writeDataBlocks(headerSectors[0], dataSectors, data);
            linkIntoFolder(folderSector, headerSectors[0], name);
            flushBitmap();

            AdfEntry tree = rootEntry();
            return findEntry(tree, headerSectors[0]);
        }

        public AdfEntry createFolder(int parentSector, String rawName) {
            String name = cleanName(rawName);
            HeaderBlock parent = readHeader(parentSector);
            if ("file".equals(parent.kind))
                throw new IllegalStateException("Cannot create folder inside a file.");
            HeaderBlock existing = findChild(parentSector, name);
            if (existing != null) throw new IllegalStateException("'" + name + "' already exists.");

            loadBitmap();
            if (countFreeBlocks() < 1)
                throw new IllegalStateException("Not enough free blocks (need 1).");

            int[] dirSectors = allocateBlocks(1);
            int sector = dirSectors[0];

            // Write directory header block
            clearSector(sector);
            int base = sector * SECTOR_SIZE;
            writeU32(base + 0, 2L); // primary type = T_HEADER
            writeU32(base + 4, sector); // header key (own sector)
            writeU32(base + 12, 72L); // hash table size
            // Hash table entries (72 pointers) are already zero from clearSector
            writeBString(base + 432, name, 30); // directory name
            writeU32(base + 500, parentSector); // parent
            writeU32(base + 508, 2L); // secondary type = ST_DIR
            updateChecksum(sector, 20);

            linkIntoFolder(parentSector, sector, name);
            flushBitmap();

            AdfEntry tree = rootEntry();
            return findEntry(tree, sector);
        }

        public void deleteFile(int sector) {
            HeaderBlock h = readHeader(sector);
            HeaderBlock parent = readHeader(h.parent);
            int hashIndex = hashName(h.name);
            int pointer = parent.pointers[hashIndex];
            if (pointer == sector) {
                parent.pointers[hashIndex] = h.linkedSector;
                writeHeaderPointers(parent.sector, parent.pointers);
            } else {
                while (pointer != 0) {
                    HeaderBlock chain = readHeader(pointer);
                    if (chain.linkedSector == sector) {
                        writeLinkedSector(chain.sector, h.linkedSector);
                        break;
                    }
                    pointer = chain.linkedSector;
                }
            }
            List<Integer> all = new ArrayList<>();
            all.add(sector);
            all.addAll(collectExtensionSectors(h));
            all.addAll(collectDataSectors(h));
            for (int s : all) {
                clearSector(s);
                markFree(s);
            }
            flushBitmap();
        }

        public void renameFile(int sector, String newName) {
            String clean = cleanName(newName);
            HeaderBlock h = readHeader(sector);
            HeaderBlock parent = readHeader(h.parent);
            int oldHash = hashName(h.name);
            int pointer = parent.pointers[oldHash];
            if (pointer == sector) {
                parent.pointers[oldHash] = h.linkedSector;
                writeHeaderPointers(parent.sector, parent.pointers);
            } else {
                while (pointer != 0) {
                    HeaderBlock chain = readHeader(pointer);
                    if (chain.linkedSector == sector) {
                        writeLinkedSector(chain.sector, h.linkedSector);
                        break;
                    }
                    pointer = chain.linkedSector;
                }
            }
            h.name = clean;
            h.linkedSector = 0;
            int base = sector * SECTOR_SIZE;
            writeBString(base + 432, h.name, 30);
            writeU32(base + 496, 0); // clear link
            updateChecksum(sector, 20);
            linkIntoFolder(parent.sector, sector, h.name);
        }

        // ----------------- private helpers -----------------
        private static class HeaderBlock {
            int sector, parent, linkedSector, dataBlockExtension, bitmapExtension;
            String name = "", comment = "";
            String kind;
            long size;
            int[] pointers = new int[POINTER_COUNT];
            int[] bitmapBlocks = new int[0];
        }

        private AdfEntry headerToEntry(HeaderBlock h, String path, Set<Integer> seen) {
            AdfEntry e =
                    new AdfEntry(
                            h.name.isEmpty() ? ("root".equals(h.kind) ? "DF0" : "unnamed") : h.name,
                            h.kind,
                            h.sector,
                            h.parent,
                            h.size,
                            path);
            if (!"file".equals(h.kind) && !seen.contains(h.sector)) {
                seen.add(h.sector);
                List<HeaderBlock> children = listChildren(h.sector);
                for (HeaderBlock c : children) {
                    String childPath = path.endsWith(":") ? path + c.name : path + "/" + c.name;
                    e.children.add(headerToEntry(c, childPath, seen));
                }
            }
            return e;
        }

        private List<HeaderBlock> listChildren(int folderSector) {
            HeaderBlock folder = readHeader(folderSector);
            List<HeaderBlock> out = new ArrayList<>();
            for (int start : folder.pointers) {
                int sector = start;
                Set<Integer> chain = new HashSet<>();
                while (sector > 0 && sector < sectors && !chain.contains(sector)) {
                    chain.add(sector);
                    HeaderBlock c = readHeader(sector);
                    out.add(c);
                    sector = c.linkedSector;
                }
            }
            out.sort(
                    (a, b) -> {
                        int af = "file".equals(a.kind) ? 1 : 0;
                        int bf = "file".equals(b.kind) ? 1 : 0;
                        if (af != bf) return Integer.compare(af, bf);
                        return a.name.compareToIgnoreCase(b.name);
                    });
            return out;
        }

        private HeaderBlock findChild(int folderSector, String name) {
            for (HeaderBlock h : listChildren(folderSector))
                if (h.name.equalsIgnoreCase(name)) return h;
            return null;
        }

        private AdfEntry findEntry(AdfEntry root, int sector) {
            if (root.sector == sector) return root;
            for (AdfEntry c : root.children) {
                AdfEntry f = findEntry(c, sector);
                if (f != null) return f;
            }
            return null;
        }

        private HeaderBlock readHeader(int sector) {
            if (sector < 0 || sector >= sectors)
                throw new IllegalArgumentException("Bad sector " + sector);
            int base = sector * SECTOR_SIZE;
            HeaderBlock h = new HeaderBlock();
            h.sector = sector;
            for (int i = 0; i < POINTER_COUNT; i++)
                h.pointers[i] = (int) readU32(base + 24 + i * 4);
            if (sector == rootSector) {
                int nameLen = readU8(base + 432);
                h.name = readString(base + 433, nameLen);
                h.kind = "root";
                List<Integer> bb = new ArrayList<>();
                for (int i = 0; i < ROOT_BITMAP_COUNT; i++) {
                    int p = (int) readU32(base + 316 + i * 4);
                    if (p != 0) bb.add(p);
                }
                h.bitmapBlocks = new int[bb.size()];
                for (int i = 0; i < bb.size(); i++) h.bitmapBlocks[i] = bb.get(i);
                h.bitmapExtension = (int) readU32(base + 416);
                return h;
            }
            long secondary = readU32(base + 508);
            h.kind = secondary == FILE_TYPE ? "file" : "dir";
            int nameLen = readU8(base + 432);
            h.name = readString(base + 433, nameLen);
            h.parent = (int) readU32(base + 500);
            h.size = "file".equals(h.kind) ? readU32(base + 324) : 0;
            h.linkedSector = (int) readU32(base + 496);
            h.dataBlockExtension = (int) readU32(base + 504);
            return h;
        }

        private List<Integer> collectDataSectors(HeaderBlock h) {
            List<Integer> out = new ArrayList<>();
            for (int p : h.pointers) if (p != 0) out.add(p);
            Collections.reverse(out);
            int ext = h.dataBlockExtension;
            Set<Integer> seen = new HashSet<>();
            while (ext != 0 && ext < sectors && !seen.contains(ext)) {
                seen.add(ext);
                int base = ext * SECTOR_SIZE;
                List<Integer> ps = new ArrayList<>();
                for (int i = 0; i < POINTER_COUNT; i++) {
                    int p = (int) readU32(base + 24 + i * 4);
                    if (p != 0) ps.add(p);
                }
                Collections.reverse(ps);
                out.addAll(ps);
                ext = (int) readU32(base + 504);
            }
            return out;
        }

        private List<Integer> collectExtensionSectors(HeaderBlock h) {
            List<Integer> out = new ArrayList<>();
            int ext = h.dataBlockExtension;
            Set<Integer> seen = new HashSet<>();
            while (ext != 0 && ext < sectors && !seen.contains(ext)) {
                seen.add(ext);
                out.add(ext);
                ext = (int) readU32(ext * SECTOR_SIZE + 504);
            }
            return out;
        }

        private void writeFileHeader(
                int sector, String name, long size, int parent, int[] dataSectors, int next) {
            clearSector(sector);
            int base = sector * SECTOR_SIZE;
            writeU32(base, 2L);
            writeU32(base + 4, sector);
            writeU32(base + 8, dataSectors.length);
            writeU32(base + 16, dataSectors.length > 0 ? dataSectors[0] : 0);
            writePointerList(base, dataSectors);
            writeU32(base + 324, size);
            writeBString(base + 432, name, 30);
            writeU32(base + 500, parent);
            writeU32(base + 504, next);
            writeU32(base + 508, FILE_TYPE);
            updateChecksum(sector, 20);
        }

        private void writeExtensionBlock(int sector, int header, int[] dataSectors, int next) {
            clearSector(sector);
            int base = sector * SECTOR_SIZE;
            writeU32(base, 16L);
            writeU32(base + 4, header);
            writeU32(base + 8, dataSectors.length);
            writePointerList(base, dataSectors);
            writeU32(base + 500, header);
            writeU32(base + 504, next);
            writeU32(base + 508, FILE_TYPE);
            updateChecksum(sector, 20);
        }

        private void writeDataBlocks(int header, int[] dataSectors, byte[] data) {
            int bytesPerBlock = "OFS".equals(diskType) ? OFS_DATA_SIZE : SECTOR_SIZE;
            for (int i = 0; i < dataSectors.length; i++) {
                int sector = dataSectors[i];
                int base = sector * SECTOR_SIZE;
                int from = i * bytesPerBlock;
                int to = Math.min(data.length, from + bytesPerBlock);
                int len = to - from;
                clearSector(sector);
                if ("OFS".equals(diskType)) {
                    writeU32(base, 8);
                    writeU32(base + 4, header);
                    writeU32(base + 8, i + 1);
                    writeU32(base + 12, len);
                    writeU32(base + 16, i + 1 < dataSectors.length ? dataSectors[i + 1] : 0);
                    System.arraycopy(data, from, bytes, base + 24, len);
                    updateChecksum(sector, 20);
                } else {
                    System.arraycopy(data, from, bytes, base, len);
                }
            }
        }

        private void writePointerList(int base, int[] dataSectors) {
            int[] reversed = new int[dataSectors.length];
            for (int i = 0; i < dataSectors.length; i++)
                reversed[i] = dataSectors[dataSectors.length - 1 - i];
            for (int i = 0; i < POINTER_COUNT; i++)
                writeU32(base + 24 + i * 4, i < reversed.length ? reversed[i] : 0);
        }

        private void linkIntoFolder(int folderSector, int childSector, String name) {
            HeaderBlock folder = readHeader(folderSector);
            int idx = hashName(name);
            int previous = folder.pointers[idx];
            folder.pointers[idx] = childSector;
            writeHeaderPointers(folder.sector, folder.pointers);
            writeLinkedSector(childSector, previous);
        }

        private void writeHeaderPointers(int sector, int[] pointers) {
            int base = sector * SECTOR_SIZE;
            for (int i = 0; i < POINTER_COUNT; i++)
                writeU32(base + 24 + i * 4, i < pointers.length ? pointers[i] : 0);
            updateChecksum(sector, 20);
        }

        private void writeLinkedSector(int sector, int linked) {
            writeU32(sector * SECTOR_SIZE + 496, linked);
            updateChecksum(sector, 20);
        }

        private void loadBitmap() {
            HeaderBlock root = readHeader(rootSector);
            bitmapBlocks.clear();
            for (int b : root.bitmapBlocks) bitmapBlocks.add(b);
            int ext = root.bitmapExtension;
            Set<Integer> seen = new HashSet<>();
            while (ext != 0 && ext < sectors && !seen.contains(ext)) {
                seen.add(ext);
                int base = ext * SECTOR_SIZE;
                for (int i = 0; i < 127; i++) {
                    int p = (int) readU32(base + i * 4);
                    if (p != 0) bitmapBlocks.add(p);
                }
                ext = (int) readU32(base + 508);
            }
            bitmap.clear();
            int max = sectors - 2;
            for (int sector : bitmapBlocks) {
                int base = sector * SECTOR_SIZE;
                for (int i = 1; i <= BITMAP_LONGS; i++) {
                    long value = readU32(base + i * 4);
                    for (int bit = 0; bit < 32; bit++) {
                        if (bitmap.size() < max) bitmap.add((int) ((value >>> bit) & 1L));
                    }
                }
            }
        }

        private void flushBitmap() {
            for (int blockIndex = 0; blockIndex < bitmapBlocks.size(); blockIndex++) {
                int sector = bitmapBlocks.get(blockIndex);
                int base = sector * SECTOR_SIZE;
                writeU32(base, 0);
                for (int i = 0; i < BITMAP_LONGS; i++) {
                    long value = 0;
                    for (int bit = 0; bit < 32; bit++) {
                        int idx = blockIndex * BITMAP_LONGS * 32 + i * 32 + bit;
                        int v = idx < bitmap.size() ? bitmap.get(idx) : 0;
                        value |= (long) v << bit;
                    }
                    writeU32(base + (i + 1) * 4, value & 0xFFFFFFFFL);
                }
                updateChecksum(sector, 0);
            }
        }

        public boolean isSectorFree(int sector) {
            if (rawDisk) return sector >= 2;
            int idx = sector - 2;
            if (idx < 0 || idx >= bitmap.size()) return false;
            return bitmap.get(idx) == 1;
        }

        public boolean isSectorEmpty(int sector) {
            int start = sector * SECTOR_SIZE;
            int end = start + SECTOR_SIZE;
            if (end > bytes.length) return true;
            for (int i = start; i < end; i++) if (bytes[i] != 0) return false;
            return true;
        }

        /** Returns all sectors occupied by a file or directory entry. */
        public Set<Integer> getFileSectors(int sector) {
            if (rawDisk) return Collections.emptySet();
            Set<Integer> result = new LinkedHashSet<>();
            try {
                HeaderBlock h = readHeader(sector);
                result.add(sector);
                if ("file".equals(h.kind)) {
                    result.addAll(collectExtensionSectors(h));
                    result.addAll(collectDataSectors(h));
                } else if ("dir".equals(h.kind)) {
                    // Directory only occupies its header sector (already added)
                } else if ("root".equals(h.kind)) {
                    // Root block + bitmap blocks
                    for (int b : h.bitmapBlocks) result.add(b);
                }
            } catch (Exception ignored) {
            }
            return result;
        }

        private int[] allocateBlocks(int count) {
            int[] out = new int[count];
            int n = 0;
            for (int idx = 0; idx < bitmap.size() && n < count; idx++) {
                int sector = idx + 2;
                if (bitmap.get(idx) == 1 && sector < sectors) {
                    bitmap.set(idx, 0);
                    out[n++] = sector;
                }
            }
            if (n != count) throw new IllegalStateException("Allocate failed.");
            return out;
        }

        private int countFreeBlocks() {
            int s = 0;
            for (int b : bitmap) s += b;
            return s;
        }

        private void markFree(int sector) {
            int idx = sector - 2;
            if (idx >= 0 && idx < bitmap.size()) bitmap.set(idx, 1);
        }

        private void clearSector(int sector) {
            Arrays.fill(bytes, sector * SECTOR_SIZE, (sector + 1) * SECTOR_SIZE, (byte) 0);
        }

        private void updateChecksum(int sector, int checksumOffset) {
            int base = sector * SECTOR_SIZE;
            writeU32(base + checksumOffset, 0);
            long sum = 0;
            for (int o = 0; o < SECTOR_SIZE; o += 4) sum = (sum + readU32(base + o)) & 0xFFFFFFFFL;
            writeU32(base + checksumOffset, ((-sum) & 0xFFFFFFFFL));
        }

        private String cleanName(String name) {
            String cleaned = name;
            int slash = Math.max(cleaned.lastIndexOf('/'), cleaned.lastIndexOf('\\'));
            if (slash >= 0) cleaned = cleaned.substring(slash + 1);
            cleaned = cleaned.replace(":", "_").trim();
            if (cleaned.length() > 30) cleaned = cleaned.substring(0, 30);
            if (cleaned.isEmpty()) cleaned = "untitled";
            return cleaned;
        }

        private int hashName(String name) {
            int hash = name.length();
            String upper = name.toUpperCase();
            for (int i = 0; i < upper.length(); i++) hash = (hash * 13 + upper.charAt(i)) & 0x7FF;
            return hash % POINTER_COUNT;
        }

        private int[][] chunk(int[] items, int size) {
            int groups = (int) Math.ceil(items.length / (double) size);
            if (groups == 0) groups = 1;
            int[][] out = new int[groups][];
            for (int g = 0; g < groups; g++) {
                int from = g * size;
                int to = Math.min(items.length, from + size);
                out[g] = Arrays.copyOfRange(items, from, to);
            }
            return out;
        }

        private int readU8(int o) {
            return bytes[o] & 0xFF;
        }

        private long readU32(int o) {
            return ((long) (bytes[o] & 0xFF) << 24)
                    | ((long) (bytes[o + 1] & 0xFF) << 16)
                    | ((long) (bytes[o + 2] & 0xFF) << 8)
                    | (long) (bytes[o + 3] & 0xFF);
        }

        private void writeU32(int o, long v) {
            bytes[o] = (byte) ((v >>> 24) & 0xFF);
            bytes[o + 1] = (byte) ((v >>> 16) & 0xFF);
            bytes[o + 2] = (byte) ((v >>> 8) & 0xFF);
            bytes[o + 3] = (byte) (v & 0xFF);
        }

        private String readString(int o, int len) {
            return new String(bytes, o, len, StandardCharsets.ISO_8859_1);
        }

        private void writeBString(int o, String value, int max) {
            String text = value.length() > max ? value.substring(0, max) : value;
            bytes[o] = (byte) (text.length() & 0xFF);
            for (int i = 0; i < max; i++)
                bytes[o + 1 + i] = (byte) (i < text.length() ? text.charAt(i) & 0xFF : 0);
        }
    }

    // ====================================================================
    //  ILBM DECODER (Preview)
    // ====================================================================
    private static BufferedImage decodeIlbm(byte[] ilbm) {
        try {
            ByteBuffer bb = ByteBuffer.wrap(ilbm);
            if (bb.remaining() < 12) return null;
            if (bb.getInt() != 0x464F524D) return null; // 'FORM'
            bb.getInt(); // outer length (ignored)
            int type = bb.getInt();
            if (type != 0x494C424D && type != 0x414E494D) return null; // 'ILBM' or 'ANIM'

            int w = 0, h = 0, bpp = 0, comp = 0, mask = 0;
            boolean ham = false, ehb = false;
            byte[] cmap = null, body = null;

            while (bb.remaining() >= 8) {
                int id = bb.getInt();
                int sz = bb.getInt();

                // Nested FORM (used by ANIM): just skip its type and keep parsing inner chunks
                if (id == 0x464F524D) {
                    if (bb.remaining() >= 4) bb.getInt();
                    continue;
                }

                int padded = (sz + 1) & ~1;
                if (bb.remaining() < padded) break;
                int chunkStart = bb.position();

                if (id == 0x424D4844 && sz >= 20) { // 'BMHD'
                    w = bb.getShort() & 0xFFFF;
                    h = bb.getShort() & 0xFFFF;
                    bb.position(chunkStart + 8); // skip x, y
                    bpp = bb.get() & 0xFF;
                    mask = bb.get() & 0xFF;
                    comp = bb.get() & 0xFF;
                } else if (id == 0x434D4150) { // 'CMAP'
                    cmap = new byte[sz];
                    bb.get(cmap);
                } else if (id == 0x43414D47 && sz >= 4) { // 'CAMG'
                    int flags = bb.getInt();
                    if ((flags & 0x0800) != 0) ham = true;
                    if ((flags & 0x0080) != 0) ehb = true;
                } else if (id == 0x424F4459 && body == null) { // 'BODY' (first only for ANIM)
                    body = new byte[sz];
                    bb.get(body);
                }

                bb.position(chunkStart + padded);
            }

            if (w == 0 || h == 0 || bpp == 0 || body == null) return null;
            byte[] planar = decompressIlbmBody(body, comp, mask, bpp, w, h);
            return planarToImage(planar, w, h, bpp, cmap, ham, ehb);
        } catch (Exception e) {
            return null;
        }
    }

    // ----- ILBM body decompression (ByteRun1 / PackBits) -----
    private static byte[] decompressIlbmBody(
            byte[] body, int comp, int mask, int bpp, int w, int h) {
        int planePitch = ((w + 15) / 16) * 2;
        int rowBytes = planePitch * bpp;
        byte[] planar = new byte[rowBytes * h];

        if (comp == 1) {
            int si = 0, di = 0;
            for (int row = 0; row < h && si < body.length; row++) {
                int written = 0;
                while (written < rowBytes && si < body.length) {
                    int n = body[si++];
                    if (n >= 0) {
                        int count = n + 1;
                        for (int k = 0; k < count && written < rowBytes && si < body.length; k++) {
                            planar[di++] = body[si++];
                            written++;
                        }
                    } else if (n != -128) {
                        int count = -n + 1;
                        if (si < body.length) {
                            byte val = body[si++];
                            for (int k = 0; k < count && written < rowBytes; k++) {
                                planar[di++] = val;
                                written++;
                            }
                        }
                    }
                }
                if (mask == 1) {
                    int mp = 0;
                    while (mp < planePitch && si < body.length) {
                        int n = body[si++];
                        if (n >= 0) {
                            si += n + 1;
                            mp += n + 1;
                        } else if (n != -128) {
                            si++;
                            mp += -n + 1;
                        }
                    }
                }
            }
        } else {
            System.arraycopy(body, 0, planar, 0, Math.min(body.length, planar.length));
        }
        return planar;
    }

    // ----- Planar bitplanes -> BufferedImage (chunky RGB) -----
    private static BufferedImage planarToImage(
            byte[] planar, int w, int h, int bpp, byte[] cmap, boolean ham, boolean ehb) {
        if (planar.length == 0) return null;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int[] ham6 = {0, 17, 34, 51, 68, 85, 102, 119, 136, 153, 170, 187, 204, 221, 238, 255};
        int[] ham8 = {
            0, 4, 8, 12, 16, 20, 24, 28, 32, 36, 40, 44, 48, 52, 56, 60, 64, 68, 72, 76, 80, 85, 89,
            93, 97, 101, 105, 109, 113, 117, 121, 125, 129, 133, 137, 141, 145, 149, 153, 157, 161,
            165, 170, 174, 178, 182, 186, 190, 194, 198, 202, 206, 210, 214, 218, 222, 226, 230,
            234, 238, 242, 246, 250, 255
        };
        int[] clut = (bpp == 6) ? ham6 : ham8;
        int shift = Math.max(1, bpp - 2);
        int datamask = (1 << shift) - 1;
        int planePitch = ((w + 15) / 16) * 2;
        int rowBytes = planePitch * bpp;
        int[] rowPixels = new int[w];

        for (int y = 0; y < h; y++) {
            int cr = (cmap != null && cmap.length >= 3) ? cmap[0] & 0xFF : 0;
            int cg = (cmap != null && cmap.length >= 3) ? cmap[1] & 0xFF : 0;
            int cb = (cmap != null && cmap.length >= 3) ? cmap[2] & 0xFF : 0;
            int rowBase = y * rowBytes;

            for (int x = 0; x < w; x++) {
                int xByte = x >> 3;
                int xBit = 7 - (x & 7);
                int idx = 0;
                for (int p = 0; p < bpp; p++) {
                    int byteOff = rowBase + p * planePitch + xByte;
                    if (byteOff < planar.length) {
                        int bit = (planar[byteOff] >> xBit) & 1;
                        idx |= bit << p;
                    }
                }

                int rgb;
                if (ham) {
                    int mode = idx >> shift;
                    int payload = idx & datamask;
                    switch (mode) {
                        case 0:
                            if (cmap != null && payload * 3 + 2 < cmap.length) {
                                cr = cmap[payload * 3] & 0xFF;
                                cg = cmap[payload * 3 + 1] & 0xFF;
                                cb = cmap[payload * 3 + 2] & 0xFF;
                            }
                            break;
                        case 1:
                            cb = clut[payload & 0x3F];
                            break;
                        case 2:
                            cr = clut[payload & 0x3F];
                            break;
                        case 3:
                            cg = clut[payload & 0x3F];
                            break;
                    }
                    rgb = (cr << 16) | (cg << 8) | cb;
                } else {
                    int r = 0, g = 0, b = 0;
                    if (ehb && idx >= (1 << (bpp - 1))) {
                        int base = idx - (1 << (bpp - 1));
                        if (cmap != null && base * 3 + 2 < cmap.length) {
                            r = (cmap[base * 3] & 0xFF) >> 1;
                            g = (cmap[base * 3 + 1] & 0xFF) >> 1;
                            b = (cmap[base * 3 + 2] & 0xFF) >> 1;
                        }
                    } else if (cmap != null && idx * 3 + 2 < cmap.length) {
                        r = cmap[idx * 3] & 0xFF;
                        g = cmap[idx * 3 + 1] & 0xFF;
                        b = cmap[idx * 3 + 2] & 0xFF;
                    } else {
                        int v = (idx * 255) / Math.max(1, (1 << bpp) - 1);
                        r = g = b = v;
                    }
                    rgb = (r << 16) | (g << 8) | b;
                }
                rowPixels[x] = rgb;
            }
            img.setRGB(0, y, w, 1, rowPixels, 0, w);
        }
        return img;
    }

    // ====================================================================
    //  ANIM ANIMATION DECODER
    // ====================================================================

    private static class AnimData {
        final List<BufferedImage> frames = new ArrayList<>();
        int delayMs = 100;
    }

    // ====================================================================
    //  ANIM ANIMATION DECODER (ported from working JS implementation)
    // ====================================================================

    private static int readFourCC(byte[] d, int off) {
        return ((d[off] & 0xFF) << 24)
                | ((d[off + 1] & 0xFF) << 16)
                | ((d[off + 2] & 0xFF) << 8)
                | (d[off + 3] & 0xFF);
    }

    private static long readU32BE(byte[] d, int off) {
        return ((long) (d[off] & 0xFF) << 24)
                | ((long) (d[off + 1] & 0xFF) << 16)
                | ((long) (d[off + 2] & 0xFF) << 8)
                | (d[off + 3] & 0xFF);
    }

    private static int readU16BE(byte[] d, int off) {
        return ((d[off] & 0xFF) << 8) | (d[off + 1] & 0xFF);
    }

    private static AnimData decodeAnim(byte[] data) {
        try {
            if (data.length < 12) return null;
            if (readFourCC(data, 0) != 0x464F524D) return null; // FORM
            if (readFourCC(data, 8) != 0x414E494D) return null; // ANIM

            AnimData result = new AnimData();
            int w = 0, h = 0, bpp = 0, comp = 0, mask = 0;
            boolean ham = false, ehb = false;
            byte[] globalCmap = null;
            byte[] prevPlanar = null;
            boolean firstFrame = true;
            int animEnd = Math.min(data.length, (int) (8 + readU32BE(data, 4)));
            int pos = 12;

            while (pos + 12 <= animEnd) {
                if (readFourCC(data, pos) != 0x464F524D) { // not FORM
                    pos += 8 + (int) ((readU32BE(data, pos + 4) + 1) & ~1);
                    continue;
                }
                if (readFourCC(data, pos + 8) != 0x494C424D) { // not ILBM
                    pos += 8 + (int) ((readU32BE(data, pos + 4) + 1) & ~1);
                    continue;
                }

                int formEnd = Math.min(data.length, pos + 8 + (int) readU32BE(data, pos + 4));
                int cp = pos + 12;
                int method = -1, reltime = 0, bits = 0;
                byte[] bodyData = null, dltaData = null, frameCmap = null;

                while (cp + 8 <= formEnd) {
                    int cid = readFourCC(data, cp);
                    int csz = (int) readU32BE(data, cp + 4);
                    int cdata = cp + 8;
                    int padded = (csz + 1) & ~1;

                    if (cid == 0x424D4844 && csz >= 20 && firstFrame) { // BMHD
                        w = readU16BE(data, cdata);
                        h = readU16BE(data, cdata + 2);
                        bpp = data[cdata + 8] & 0xFF;
                        mask = data[cdata + 9] & 0xFF;
                        comp = data[cdata + 10] & 0xFF;
                    } else if (cid == 0x434D4150) { // CMAP
                        frameCmap = new byte[csz];
                        System.arraycopy(data, cdata, frameCmap, 0, csz);
                        if (firstFrame) globalCmap = frameCmap;
                    } else if (cid == 0x43414D47 && csz >= 4 && firstFrame) { // CAMG
                        int flags = (int) readU32BE(data, cdata);
                        ham = (flags & 0x0800) != 0;
                        ehb = (flags & 0x0080) != 0;
                    } else if (cid == 0x424F4459) { // BODY
                        bodyData = new byte[csz];
                        System.arraycopy(data, cdata, bodyData, 0, csz);
                    } else if (cid == 0x414E4844 && csz >= 1) { // ANHD
                        method = data[cdata] & 0xFF;
                        if (csz >= 14) reltime = (int) readU32BE(data, cdata + 10);
                        if (csz >= 18) bits = (int) readU32BE(data, cdata + 14);
                    } else if (cid == 0x444C5441) { // DLTA
                        dltaData = new byte[csz];
                        System.arraycopy(data, cdata, dltaData, 0, csz);
                    }

                    cp += 8 + padded;
                }

                if (w == 0 || h == 0 || bpp == 0) {
                    pos += 8 + (int) ((readU32BE(data, pos + 4) + 1) & ~1);
                    continue;
                }

                int planePitch = ((w + 15) >> 4) << 1;
                int framePitch = planePitch * bpp;
                int frameBytes = framePitch * h;
                byte[] curPlanar;

                if (firstFrame) {
                    if (bodyData == null) {
                        pos += 8 + (int) ((readU32BE(data, pos + 4) + 1) & ~1);
                        continue;
                    }
                    curPlanar = decompressIlbmBody(bodyData, comp, mask, bpp, w, h);
                    if (curPlanar.length < frameBytes) {
                        byte[] tmp = new byte[frameBytes];
                        System.arraycopy(
                                curPlanar, 0, tmp, 0, Math.min(curPlanar.length, frameBytes));
                        curPlanar = tmp;
                    }
                } else {
                    if (prevPlanar == null) {
                        pos += 8 + (int) ((readU32BE(data, pos + 4) + 1) & ~1);
                        continue;
                    }
                    curPlanar = new byte[frameBytes];
                    System.arraycopy(
                            prevPlanar, 0, curPlanar, 0, Math.min(prevPlanar.length, frameBytes));

                    byte[] effData = null;
                    int effMethod = method;

                    if (bodyData != null && dltaData == null) {
                        if (comp == 1) {
                            effData = decompressIlbmBody(bodyData, comp, mask, bpp, w, h);
                            effMethod = 0;
                        } else if (method == 0 || method == -1) {
                            effData = stripMaskPlanes(bodyData, planePitch, bpp, mask, h);
                            effMethod = 0;
                        } else {
                            effData = bodyData;
                        }
                    } else if (dltaData != null) {
                        effData = dltaData;
                    }

                    if (effData != null) {
                        applyDelta(
                                curPlanar,
                                effData,
                                effMethod,
                                planePitch,
                                framePitch,
                                w,
                                h,
                                bpp,
                                bits);
                    }
                }

                byte[] renderCmap = (frameCmap != null) ? frameCmap : globalCmap;
                BufferedImage img = planarToImage(curPlanar, w, h, bpp, renderCmap, ham, ehb);
                if (img != null) result.frames.add(img);

                prevPlanar = curPlanar;
                firstFrame = false;
                if (reltime > 0) result.delayMs = Math.max(16, (int) (reltime / 60.0 * 1000));
                else if (result.delayMs == 100) result.delayMs = 40;

                pos += 8 + (int) ((readU32BE(data, pos + 4) + 1) & ~1);
            }

            return result.frames.isEmpty() ? null : result;
        } catch (Exception e) {
            return null;
        }
    }

    /** Strip mask plane from uncompressed BODY data (mask=1). */
    private static byte[] stripMaskPlanes(byte[] body, int planePitch, int bpp, int mask, int h) {
        int framePitch = planePitch * bpp;
        int frameBytes = framePitch * h;
        byte[] out = new byte[frameBytes];
        if (mask != 1) {
            System.arraycopy(body, 0, out, 0, Math.min(body.length, frameBytes));
            return out;
        }
        int rowStride = planePitch * (bpp + 1);
        for (int y = 0; y < h; y++) {
            int srcOff = y * rowStride;
            int dstOff = y * framePitch;
            System.arraycopy(body, srcOff, out, dstOff, Math.min(framePitch, body.length - srcOff));
        }
        return out;
    }

    /** Dispatch delta by method number. */
    private static void applyDelta(
            byte[] bp,
            byte[] data,
            int method,
            int planePitch,
            int framePitch,
            int w,
            int h,
            int bpp,
            int bits) {
        switch (method) {
            case 0: // direct copy
                System.arraycopy(data, 0, bp, 0, Math.min(data.length, bp.length));
                break;
            case 5:
            case 6:
                applyMethod5(bp, data, planePitch, framePitch, bpp);
                break;
            case 7:
                applyMethod7(bp, data, planePitch, framePitch, w, bpp, (bits & 1) != 0);
                break;
            case 8:
                applyMethod8(bp, data, planePitch, framePitch, w, bpp, (bits & 1) != 0);
                break;
            case 74:
                applyMethod74(bp, data, planePitch, framePitch, w, bpp);
                break;
            default:
                break;
        }
    }

    /** Method 5/6 - VDR: column-based direct replace (per column, per bitplane). */
    private static void applyMethod5(byte[] bp, byte[] d, int planePitch, int framePitch, int bpp) {
        for (int p = 0; p < bpp; p++) {
            int off = p * 4;
            int ptr = (off + 3 < d.length) ? (int) readU32BE(d, off) : 0;
            if (ptr == 0) continue;
            for (int col = 0; col < planePitch; col++) {
                int dst = col + p * planePitch;
                if (ptr >= d.length) break;
                int count = d[ptr++] & 0xFF;
                for (int i = 0; i < count; i++) {
                    if (ptr >= d.length) break;
                    int op = d[ptr++] & 0xFF;
                    if (op == 0) {
                        if (ptr + 1 >= d.length) break;
                        int cnt = d[ptr++] & 0xFF;
                        int val = d[ptr++] & 0xFF;
                        for (int j = 0; j < cnt; j++) {
                            if (dst >= 0 && dst < bp.length) bp[dst] = (byte) val;
                            dst += framePitch;
                        }
                    } else if (op < 128) {
                        dst += op * framePitch;
                    } else {
                        int cnt = op & 127;
                        for (int j = 0; j < cnt; j++) {
                            if (dst >= 0 && dst < bp.length && ptr < d.length) bp[dst] = d[ptr++];
                            dst += framePitch;
                        }
                    }
                }
            }
        }
    }

    /** Method 7 - XL short: column-based with separate ops + column data (short offsets). */
    private static void applyMethod7(
            byte[] bp, byte[] d, int planePitch, int framePitch, int w, int bpp, boolean longFlag) {
        int unit = longFlag ? 4 : 2;
        int cols = (int) Math.ceil(longFlag ? w / 32.0 : w / 16.0);
        boolean padMismatch = longFlag && planePitch != cols * 4;

        for (int p = 0; p < bpp; p++) {
            int opsOff = (p * 4 + 3 < d.length) ? (int) readU32BE(d, p * 4) : 0;
            int datOff = (p * 4 + 32 + 3 < d.length) ? (int) readU32BE(d, p * 4 + 32) : 0;
            if (opsOff == 0) continue;
            for (int col = 0; col < cols; col++) {
                int dst = (col + p * cols) * unit;
                if (padMismatch) dst -= 2 * p;
                if (opsOff >= d.length) break;
                int count = d[opsOff++] & 0xFF;
                int k = (longFlag && !(padMismatch && col + 1 == cols)) ? 4 : 2;
                for (int i = 0; i < count; i++) {
                    if (opsOff >= d.length) break;
                    int op = d[opsOff++] & 0xFF;
                    if (op == 0) {
                        if (opsOff >= d.length) break;
                        int cnt = d[opsOff++] & 0xFF;
                        for (int j = 0; j < cnt; j++) {
                            copyBytes(bp, dst, d, datOff, k);
                            datOff += unit;
                            dst += framePitch;
                        }
                    } else if (op < 128) {
                        dst += framePitch * op;
                    } else {
                        int cnt = op & 127;
                        for (int j = 0; j < cnt; j++) {
                            copyBytes(bp, dst, d, datOff, k);
                            datOff += unit;
                            dst += framePitch;
                        }
                    }
                }
            }
        }
    }

    /** Method 8 - XL long: column-based with 2/4 byte operation offsets. */
    private static void applyMethod8(
            byte[] bp, byte[] d, int planePitch, int framePitch, int w, int bpp, boolean longFlag) {
        int unit = longFlag ? 4 : 2;
        int cols = (int) Math.ceil(longFlag ? w / 32.0 : w / 16.0);
        boolean padMismatch = longFlag && planePitch != cols * 4;

        for (int p = 0; p < bpp; p++) {
            int opsOff = (p * 4 + 3 < d.length) ? (int) readU32BE(d, p * 4) : 0;
            if (opsOff == 0) continue;
            for (int col = 0; col < cols; col++) {
                int dst = (col + p * cols) * unit;
                if (padMismatch) dst -= 2 * p;
                int skipSz = unit;
                int skip;
                if (skipSz == 2) {
                    if (opsOff + 1 >= d.length) break;
                    skip = readU16BE(d, opsOff);
                    opsOff += 2;
                } else {
                    if (opsOff + 3 >= d.length) break;
                    skip = (int) readU32BE(d, opsOff);
                    opsOff += 4;
                }
                int k = (longFlag && !(padMismatch && col + 1 == cols)) ? 4 : 2;
                int signBit = (k == 2) ? 0x8000 : 0x80000000;
                int valMask = (k == 2) ? 0x7FFF : 0x7FFFFFFF;
                for (int i = 0; i < skip; i++) {
                    int z;
                    if (k == 2) {
                        if (opsOff + 1 >= d.length) break;
                        z = readU16BE(d, opsOff);
                        opsOff += 2;
                    } else {
                        if (opsOff + 3 >= d.length) break;
                        z = (int) readU32BE(d, opsOff);
                        opsOff += 4;
                    }
                    if (z == 0) {
                        int cnt;
                        if (k == 2) {
                            if (opsOff + 1 >= d.length) break;
                            cnt = readU16BE(d, opsOff);
                            opsOff += 2;
                        } else {
                            if (opsOff + 3 >= d.length) break;
                            cnt = (int) readU32BE(d, opsOff);
                            opsOff += 4;
                        }
                        int dataOff = opsOff;
                        opsOff += k;
                        for (int j = 0; j < cnt; j++) {
                            copyBytes(bp, dst, d, dataOff, k);
                            dst += framePitch;
                        }
                    } else if ((z & signBit) == 0) {
                        dst += framePitch * z;
                    } else {
                        int cnt = z & valMask;
                        for (int j = 0; j < cnt; j++) {
                            copyBytes(bp, dst, d, opsOff, k);
                            opsOff += k;
                            dst += framePitch;
                        }
                    }
                }
            }
        }
    }

    /** Method 74 - DeltaJ: complex command-based delta (XOR or replace). */
    private static void applyMethod74(
            byte[] bp, byte[] d, int planePitch, int framePitch, int w, int bpp) {
        int rowBytes = w + 7 >> 3;
        int pad = (w < 320) ? (320 - w) >> 4 : 0;
        int pos = 0;
        while (pos + 2 <= d.length) {
            int cmd = readU16BE(d, pos);
            pos += 2;
            if (cmd == 0) break; // EOF
            if (cmd == 1) {
                if (pos + 6 > d.length) break;
                int val = readU16BE(d, pos);
                pos += 2;
                int cols = readU16BE(d, pos);
                pos += 2;
                int rows = readU16BE(d, pos);
                pos += 2;
                for (int r = 0; r < rows; r++) {
                    if (pos + 1 >= d.length) break;
                    int offset = readU16BE(d, pos);
                    pos += 2;
                    if (pad > 0) offset = (offset / 40) * framePitch + offset % 40 - pad;
                    else offset = (offset / rowBytes) * framePitch + offset % rowBytes;
                    for (int c = 0; c < cols; c++) {
                        for (int p = 0; p < bpp; p++) {
                            int idx = offset + p * planePitch;
                            if (idx >= 0 && idx < bp.length && pos < d.length)
                                bp[idx] = val != 0 ? (byte) (bp[idx] ^ d[pos++]) : d[pos++];
                        }
                        if ((cols * bpp & 1) != 0) pos++;
                    }
                }
            } else if (cmd == 2) {
                if (pos + 8 > d.length) break;
                int xor = readU16BE(d, pos);
                pos += 2;
                int cols = readU16BE(d, pos);
                pos += 2;
                int skp = readU16BE(d, pos);
                pos += 2;
                int rows = readU16BE(d, pos);
                pos += 2;
                for (int r = 0; r < rows; r++) {
                    if (pos + 1 >= d.length) break;
                    int offset = readU16BE(d, pos);
                    pos += 2;
                    if (pad > 0) offset = (offset / 40) * framePitch + offset % 40 - pad;
                    else offset = (offset / rowBytes) * framePitch + offset % rowBytes;
                    for (int c = 0; c < cols; c++) {
                        for (int p = 0; p < bpp; p++) {
                            for (int s = 0; s < skp; s++) {
                                int idx = offset + c * skp + p * planePitch + s;
                                if (idx >= 0 && idx < bp.length && pos < d.length)
                                    bp[idx] = xor != 0 ? (byte) (bp[idx] ^ d[pos++]) : d[pos++];
                            }
                        }
                        if ((cols * skp * bpp & 1) != 0) pos++;
                    }
                }
            } else break;
        }
    }

    /** Copy k bytes from d[srcOff] to bp[dstOff]. */
    private static void copyBytes(byte[] bp, int dstOff, byte[] d, int srcOff, int k) {
        for (int i = 0; i < k; i++) {
            int di = dstOff + i, si = srcOff + i;
            if (di >= 0 && di < bp.length && si >= 0 && si < d.length) bp[di] = d[si];
        }
    }

    // ====================================================================
    //  AMIGA MOD PLAYER
    // ====================================================================

    private static final double PAL_CIA = 7093789.36;
    private static final int[] PERIOD_TABLE = {
        1712, 1616, 1525, 1440, 1357, 1281, 1209, 1141, 1077, 1017, 961, 907,
        856, 808, 762, 720, 678, 640, 604, 570, 538, 508, 480, 453,
        428, 404, 381, 360, 339, 320, 302, 285, 269, 254, 240, 226,
        214, 202, 190, 180, 170, 160, 151, 143, 135, 127, 120, 113,
        107, 101, 95, 90, 85, 80, 75, 71, 67, 63, 60, 56
    };
    private static final int[][] FINETUNE_TABLE = buildFinetuneTable();

    private static int[][] buildFinetuneTable() {
        int[][] t = new int[16][60];
        for (int ft = 0; ft < 16; ft++) {
            int sign = (ft >= 8) ? -1 : 1;
            int val = ft & 7;
            for (int n = 0; n < 60; n++) {
                double factor = Math.pow(2.0, sign * val / (12.0 * 8.0));
                t[ft][n] = Math.max(1, (int) Math.round(PERIOD_TABLE[n] / factor));
            }
        }
        return t;
    }

    private static int periodToNote(int period, int fineTune) {
        int best = 0, bestDiff = Integer.MAX_VALUE;
        int[] table =
                (fineTune >= 0 && fineTune < 16) ? FINETUNE_TABLE[fineTune] : FINETUNE_TABLE[0];
        for (int n = 0; n < 60; n++) {
            int diff = Math.abs(table[n] - period);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = n;
            }
        }
        return best;
    }

    public static class ModPlayer {
        String songName;
        int numChannels;
        int songLength, restartPos;
        int[] patternOrder = new int[128];
        int highestPattern;

        String[] sampleNames = new String[31];
        int[] sampleLen = new int[31], sampleFineTune = new int[31];
        int[] sampleVol = new int[31], sampleLoopStart = new int[31], sampleLoopLen = new int[31];
        byte[][] sampleData = new byte[31][];

        byte[][] patterns; // [pattern][row*channels*4]

        // Playback
        private javax.sound.sampled.SourceDataLine audioLine;
        private Thread playThread;
        volatile boolean playing, paused;
        private int bpm = 125, speed = 6;
        private int curOrder, curRow, curTick;
        private int patBreakRow = -1;

        int[] chPeriod = new int[8], chSample = new int[8], chVol = new int[8];
        double[] chPos = new double[8];
        boolean[] chNoteOn = new boolean[8], chLooped = new boolean[8];
        int[] chFineTune = new int[8];
        private int[] chArpNotes = new int[8]; // arpeggio current note offset
        private int[] chArp0 = new int[8], chArp1 = new int[8]; // arpeggio params
        private int[] chPortaSpeed = new int[8], chPortaTarget = new int[8];
        private boolean[] chPortaActive = new boolean[8];
        private int[] chTonePortaNote = new int[8];
        private int[] chVibPos = new int[8], chVibSpeed = new int[8], chVibDepth = new int[8];
        private int[] chRetrigger = new int[8], chRetriggerCount = new int[8];

        public ModPlayer(byte[] data) {
            Arrays.fill(chVol, 64);
            parseMod(data);
        }

        public String getInfo() {
            return songName
                    + " | "
                    + numChannels
                    + "ch | "
                    + songLength
                    + " pos | "
                    + (highestPattern + 1)
                    + " pat";
        }

        private void parseMod(byte[] data) {
            if (data.length < 1084) throw new IllegalArgumentException("Too small for MOD");
            songName = readModString(data, 0, 20);

            for (int i = 0; i < 31; i++) {
                int off = 20 + i * 30;
                sampleNames[i] = readModString(data, off, 22);
                sampleLen[i] = readU16BE(data, off + 22) * 2;
                int ft = data[off + 24] & 0xFF;
                sampleFineTune[i] = (ft >= 8) ? ft - 16 : ft;
                sampleVol[i] = data[off + 25] & 0xFF;
                sampleLoopStart[i] = readU16BE(data, off + 26) * 2;
                sampleLoopLen[i] = readU16BE(data, off + 28) * 2;
            }

            songLength = data[950] & 0xFF;
            restartPos = data[951] & 0xFF;
            for (int i = 0; i < 128; i++) patternOrder[i] = data[952 + i] & 0xFF;
            highestPattern = 0;
            for (int i = 0; i < songLength; i++)
                highestPattern = Math.max(highestPattern, patternOrder[i]);

            String magic = new String(data, 1080, 4, StandardCharsets.ISO_8859_1);
            switch (magic) {
                case "6CHN":
                    numChannels = 6;
                    break;
                case "8CHN":
                case "FLT8":
                case "28CH":
                    numChannels = 8;
                    break;
                default:
                    numChannels = 4;
                    break;
            }

            // Parse patterns
            patterns = new byte[highestPattern + 1][];
            int dataOff = 1084;
            for (int p = 0; p <= highestPattern; p++) {
                int sz = 64 * numChannels * 4;
                patterns[p] = new byte[sz];
                System.arraycopy(data, dataOff, patterns[p], 0, sz);
                dataOff += sz;
            }

            // Read sample data
            for (int i = 0; i < 31; i++) {
                if (sampleLen[i] > 0 && dataOff + sampleLen[i] <= data.length) {
                    sampleData[i] = new byte[sampleLen[i]];
                    System.arraycopy(data, dataOff, sampleData[i], 0, sampleLen[i]);
                    dataOff += sampleLen[i];
                } else {
                    sampleData[i] = new byte[0];
                    dataOff += sampleLen[i];
                }
            }
        }

        private static String readModString(byte[] d, int off, int len) {
            int end = off;
            for (int i = off; i < off + len && i < d.length; i++) {
                if (d[i] == 0) break;
                end = i + 1;
            }
            return new String(d, off, end - off, StandardCharsets.ISO_8859_1).trim();
        }

        public void start() {
            if (playing) return;
            playing = true;
            paused = false;
            curOrder = 0;
            curRow = 0;
            curTick = 0;
            bpm = 125;
            speed = 6;
            Arrays.fill(chNoteOn, false);
            Arrays.fill(chPos, 0);
            Arrays.fill(chPortaActive, false);
            Arrays.fill(chVibPos, 0);
            Arrays.fill(chRetrigger, 0);
            patBreakRow = -1;

            try {
                javax.sound.sampled.AudioFormat fmt =
                        new javax.sound.sampled.AudioFormat(44100, 16, 2, true, false);
                audioLine = javax.sound.sampled.AudioSystem.getSourceDataLine(fmt);
                audioLine.open(fmt, 8820);
                audioLine.start();
            } catch (Exception e) {
                playing = false;
                return;
            }

            playThread = new Thread(() -> playLoop(), "MOD Player");
            playThread.setDaemon(true);
            playThread.start();
        }

        public void stop() {
            playing = false;
            paused = false;
            if (playThread != null) {
                playThread.interrupt();
                playThread = null;
            }
            if (audioLine != null) {
                audioLine.close();
                audioLine = null;
            }
        }

        public void togglePause() {
            paused = !paused;
        }

        public boolean isPlaying() {
            return playing;
        }

        public boolean isPaused() {
            return paused;
        }

        public int getOrder() {
            return curOrder;
        }

        public int getRow() {
            return curRow;
        }

        private void playLoop() {
            while (playing) {
                if (paused) {
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException e) {
                        break;
                    }
                    continue;
                }

                int spt = Math.max(1, (int) (44100.0 * 2.5 / bpm));
                short[] tickBuf = new short[spt * 2];

                for (int tick = 0; tick < speed; tick++) {
                    if (!playing) return;
                    if (tick == 0) processRow();
                    processTickEffects();

                    // Recalculate in case BPM changed
                    spt = Math.max(1, (int) (44100.0 * 2.5 / bpm));
                    if (tickBuf.length < spt * 2) tickBuf = new short[spt * 2];

                    mixBuffer(tickBuf, 0, spt);

                    // Write audio
                    byte[] out = new byte[spt * 4];
                    for (int i = 0; i < spt * 2; i++) {
                        out[i * 2] = (byte) (tickBuf[i] & 0xFF);
                        out[i * 2 + 1] = (byte) (tickBuf[i] >> 8);
                    }
                    if (audioLine != null && audioLine.isOpen())
                        audioLine.write(out, 0, out.length);
                }

                // Advance row
                curRow++;
                if (patBreakRow >= 0) {
                    curRow = patBreakRow;
                    patBreakRow = -1;
                }
                if (curRow >= 64) {
                    curRow = 0;
                    curOrder++;
                    if (curOrder >= songLength) curOrder = 0;
                }
            }
        }

        private void processRow() {
            int pat = (curOrder < songLength) ? patternOrder[curOrder] : 0;
            if (pat > highestPattern || patterns[pat] == null) return;
            byte[] p = patterns[pat];

            for (int ch = 0; ch < numChannels; ch++) {
                int off = (curRow * numChannels + ch) * 4;
                if (off + 3 >= p.length) continue;
                int smpHi = (p[off] & 0xF0) >> 4;
                int smpLo = p[off + 2] >> 4;
                int sample = (smpHi << 4) | (smpLo & 0xF);
                int period = ((p[off] & 0x0F) << 8) | (p[off + 1] & 0xFF);
                int effect = p[off + 2] & 0x0F;
                int param = p[off + 3] & 0xFF;

                // Set sample
                if (sample > 0) {
                    chSample[ch] = sample - 1;
                    chVol[ch] = Math.min(64, sampleVol[chSample[ch]]);
                    chFineTune[ch] = sampleFineTune[chSample[ch]];
                }

                // Set period (note)
                if (period > 0) {
                    chPortaActive[ch] = false;
                    int note = periodToNote(period, chFineTune[ch]);
                    if (effect == 3 || effect == 5) {
                        // Tone portamento - don't reset position, just set target
                        chPortaTarget[ch] = FINETUNE_TABLE[chFineTune[ch]][note];
                        chPortaActive[ch] = true;
                        chTonePortaNote[ch] = note;
                    } else {
                        chPeriod[ch] = FINETUNE_TABLE[chFineTune[ch]][note];
                        chNoteOn[ch] = true;
                        chPos[ch] = 0;
                        chLooped[ch] = false;
                    }
                    chArp0[ch] = 0;
                    chArp1[ch] = 0;
                    chArpNotes[ch] = 0;
                }

                // Process effects
                switch (effect) {
                    case 0x0: // Arpeggio
                        if (param != 0) {
                            chArp0[ch] = (param >> 4) & 0xF;
                            chArp1[ch] = param & 0xF;
                            chArpNotes[ch] = 0;
                        } else {
                            chArp0[ch] = 0;
                            chArp1[ch] = 0;
                        }
                        break;
                    case 0x1:
                        chPortaSpeed[ch] = param;
                        chPortaTarget[ch] = 0;
                        chPortaActive[ch] = true;
                        break; // Porta up
                    case 0x2:
                        chPortaSpeed[ch] = -param;
                        chPortaTarget[ch] = 0;
                        chPortaActive[ch] = true;
                        break; // Porta down
                    case 0x3: // Tone portamento
                        if (param > 0) chPortaSpeed[ch] = param;
                        chPortaActive[ch] = true;
                        break;
                    case 0x4: // Vibrato
                        if ((param >> 4) > 0) chVibSpeed[ch] = param >> 4;
                        if ((param & 0xF) > 0) chVibDepth[ch] = param & 0xF;
                        break;
                    case 0x9: // Sample offset
                        chPos[ch] = param * 256.0;
                        break;
                    case 0xB: // Position jump
                        curOrder = Math.min(param, songLength - 1);
                        curRow = -1; // will be incremented to 0
                        break;
                    case 0xC: // Set volume
                        chVol[ch] = Math.min(64, param);
                        break;
                    case 0xD: // Pattern break
                        patBreakRow = ((param >> 4) * 10 + (param & 0xF));
                        break;
                    case 0xE:
                        switch (param >> 4) {
                            case 0x9:
                                chRetrigger[ch] = param & 0xF;
                                chRetriggerCount[ch] = 0;
                                break;
                            case 0xA:
                                chVol[ch] = Math.max(0, chVol[ch] + (param & 0xF));
                                break;
                            case 0xB:
                                chVol[ch] = Math.max(0, chVol[ch] - (param & 0xF));
                                break;
                            case 0xC:
                                chNoteOn[ch] = false;
                                break; // note cut
                            case 0xD:
                                if (curTick == 0) chNoteOn[ch] = true;
                                break; // note delay (simplified)
                        }
                        break;
                    case 0xF: // Set speed/BPM
                        if (param > 0 && param <= 32) speed = param;
                        else if (param > 32) bpm = param;
                        break;
                }
            }
        }

        private void processTickEffects() {
            for (int ch = 0; ch < numChannels; ch++) {
                // Portamento
                if (chPortaActive[ch] && chPortaSpeed[ch] != 0) {
                    if (chPortaTarget[ch] > 0) {
                        // Tone portamento
                        if (chPeriod[ch] > chPortaTarget[ch])
                            chPeriod[ch] =
                                    Math.max(chPortaTarget[ch], chPeriod[ch] - chPortaSpeed[ch]);
                        else if (chPeriod[ch] < chPortaTarget[ch])
                            chPeriod[ch] =
                                    Math.min(chPortaTarget[ch], chPeriod[ch] + chPortaSpeed[ch]);
                    } else {
                        chPeriod[ch] = Math.max(113, chPeriod[ch] + chPortaSpeed[ch]);
                    }
                }

                // Arpeggio
                if (chArp0[ch] > 0 || chArp1[ch] > 0) {
                    int baseNote = periodToNote(chPeriod[ch], chFineTune[ch]);
                    int[] table = FINETUNE_TABLE[chFineTune[ch]];
                    chArpNotes[ch] = (chArpNotes[ch] + 1) % 3;
                    int offset =
                            (chArpNotes[ch] == 0)
                                    ? 0
                                    : (chArpNotes[ch] == 1) ? chArp0[ch] : chArp1[ch];
                    int arpedNote = Math.min(59, baseNote + offset);
                    chPeriod[ch] = table[arpedNote];
                }

                // Vibrato
                if (chVibDepth[ch] > 0) {
                    int vibVal =
                            (int) (Math.sin(chVibPos[ch] * Math.PI / 32.0) * chVibDepth[ch] * 2);
                    chPeriod[ch] = Math.max(113, chPeriod[ch] + vibVal);
                    chVibPos[ch] = (chVibPos[ch] + chVibSpeed[ch]) & 0x3F;
                }

                // Retrigger
                if (chRetrigger[ch] > 0) {
                    chRetriggerCount[ch]++;
                    if (chRetriggerCount[ch] >= chRetrigger[ch]) {
                        chPos[ch] = 0;
                        chRetriggerCount[ch] = 0;
                    }
                }
            }
        }

        private void mixBuffer(short[] buffer, int offset, int samples) {
            for (int i = 0; i < samples * 2; i++) buffer[offset + i] = 0;

            for (int ch = 0; ch < numChannels; ch++) {
                if (!chNoteOn[ch] || chPeriod[ch] <= 0 || chSample[ch] < 0 || chSample[ch] >= 31)
                    continue;
                byte[] sdata = sampleData[chSample[ch]];
                if (sdata == null || sdata.length == 0) continue;

                double step = (PAL_CIA / (2.0 * chPeriod[ch])) / 44100.0;
                int sLen = sampleLen[chSample[ch]];
                int lStart = sampleLoopStart[chSample[ch]];
                int lLen = sampleLoopLen[chSample[ch]];
                int vol = chVol[ch];
                boolean doLoop = lLen > 2;

                // Amiga hard-panning: ch 0,3 → L; ch 1,2 → R (extended for 6/8ch)
                boolean panLeft = (ch == 0 || ch == 3 || ch == 4 || ch == 7);
                boolean panRight = !panLeft;

                for (int i = 0; i < samples; i++) {
                    int idx = (int) chPos[ch];
                    if (idx < 0) idx = 0;

                    if (doLoop && idx >= lStart + lLen) {
                        idx = lStart + (idx - lStart) % lLen;
                        chPos[ch] = idx;
                    }

                    if ((!doLoop && idx >= sLen) || idx >= sdata.length) {
                        chNoteOn[ch] = false;
                        break;
                    }

                    // 8-bit signed sample: Java byte is already signed two's complement
                    // Range: -128..127, where 0 = silence
                    int sample = (int) sdata[idx];

                    // Scale to 16-bit with volume, leave headroom for mixing
                    // Max per channel: 127 * 64 = 8128; 4ch sum = 32512 < 32767
                    // For 8ch we divide by 2 to stay in range
                    int div = numChannels > 4 ? 2 : 1;
                    int val = sample * vol / div;

                    int bufL = offset + i * 2;
                    int bufR = bufL + 1;

                    if (panLeft) {
                        buffer[bufL] =
                                (short)
                                        Math.max(
                                                Short.MIN_VALUE,
                                                Math.min(Short.MAX_VALUE, buffer[bufL] + val));
                    }
                    if (panRight) {
                        buffer[bufR] =
                                (short)
                                        Math.max(
                                                Short.MIN_VALUE,
                                                Math.min(Short.MAX_VALUE, buffer[bufR] + val));
                    }

                    chPos[ch] += step;
                }
            }
        }
    }

    // ====================================================================
    //  GUI
    // ====================================================================
    private AdfDisk disk;
    private File loadedFile;
    private final JTree tree = new JTree(new DefaultMutableTreeNode("(no ADF loaded)"));
    private final JLabel status = new JLabel(" ");

    private final JPanel viewPanel = new JPanel(new CardLayout());
    private final JTextArea textViewer = new JTextArea();
    private final JLabel imageViewer = new JLabel();
    private boolean editorIsHex = false;

    private final JLabel infoLabel = new JLabel(" ");
    private final BlockMapPanel blockMap = new BlockMapPanel();
    private JButton btnSaveEdits;
    private JMenuBar menuBar;

    // Animation state
    private javax.swing.Timer animTimer;
    private final List<BufferedImage> animFrames = new ArrayList<>();
    private int animFrameIndex = 0;
    private boolean animPlaying = false;
    private int animBaseDelayMs = 100;
    // Animation controls
    private final JPanel animControlPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
    private JButton btnAnimPlayPause;
    private JLabel animFrameLabel;
    private JSlider animSpeedSlider;

    // MOD player state
    private ModPlayer currentMod;
    private final JPanel modPanel = new JPanel(new BorderLayout(4, 4));
    private JButton btnModPlay, btnModStop;
    private JLabel modInfoLabel, modPosLabel;
    private ModVisualizerPanel modVis;

    public AdfEditor() {
        setTitle(t("title"));
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setSize(1150, 750);
        setLocationRelativeTo(null);

        textViewer.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        textViewer.setEditable(true);

        imageViewer.setHorizontalAlignment(SwingConstants.CENTER);
        imageViewer.setVerticalAlignment(SwingConstants.CENTER);

        viewPanel.add(new JScrollPane(textViewer), "text");
        viewPanel.add(new JScrollPane(imageViewer), "image");
        initModPanel();
        viewPanel.add(modPanel, "mod");

        JScrollPane treeScroll = new JScrollPane(tree);
        treeScroll.setPreferredSize(new Dimension(340, 0));

        JPanel rightTop = new JPanel(new BorderLayout());
        rightTop.add(viewPanel, BorderLayout.CENTER);
        initAnimControls();
        animControlPanel.setVisible(false);
        rightTop.add(animControlPanel, BorderLayout.SOUTH);

        JPanel rightBottom = new JPanel(new BorderLayout(8, 8));
        rightBottom.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        rightBottom.add(infoLabel, BorderLayout.NORTH);
        rightBottom.add(blockMap, BorderLayout.CENTER);

        JSplitPane rightSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, rightTop, rightBottom);
        rightSplit.setResizeWeight(0.7);

        JSplitPane mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, treeScroll, rightSplit);
        mainSplit.setResizeWeight(0.3);

        getContentPane().add(mainSplit, BorderLayout.CENTER);
        getContentPane().add(buildToolbar(), BorderLayout.NORTH);
        getContentPane().add(status, BorderLayout.SOUTH);
        status.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        setStatus(t("status"));

        buildMenu();

        tree.addTreeSelectionListener(
                new TreeSelectionListener() {
                    @Override
                    public void valueChanged(TreeSelectionEvent e) {
                        onSelectionChanged();
                    }
                });
    }

    private JMenuBar buildMenu() {
        menuBar = new JMenuBar();
        JMenu fileMenu = new JMenu(t("menuFile"));
        JMenuItem newAdf = new JMenuItem(t("menuNew"));
        JMenuItem open = new JMenuItem(t("menuOpen"));
        JMenuItem close = new JMenuItem(t("menuClose"));
        JMenuItem defrag = new JMenuItem(t("menuDefrag"));
        JMenuItem format = new JMenuItem(t("menuFormat"));
        JMenuItem save = new JMenuItem(t("menuSave"));
        JMenuItem exit = new JMenuItem(t("menuExit"));
        newAdf.setAccelerator(
                KeyStroke.getKeyStroke(
                        KeyEvent.VK_N, Toolkit.getDefaultToolkit().getMenuShortcutKeyMask()));
        open.setAccelerator(
                KeyStroke.getKeyStroke(
                        KeyEvent.VK_O, Toolkit.getDefaultToolkit().getMenuShortcutKeyMask()));
        close.setAccelerator(
                KeyStroke.getKeyStroke(
                        KeyEvent.VK_W, Toolkit.getDefaultToolkit().getMenuShortcutKeyMask()));
        save.setAccelerator(
                KeyStroke.getKeyStroke(
                        KeyEvent.VK_S, Toolkit.getDefaultToolkit().getMenuShortcutKeyMask()));
        newAdf.addActionListener(e -> newAdf());
        open.addActionListener(e -> openAdf());
        close.addActionListener(e -> closeAdf());
        defrag.addActionListener(e -> defragDisk());
        format.addActionListener(e -> formatDisk());
        save.addActionListener(e -> saveAdf());
        exit.addActionListener(e -> dispose());
        fileMenu.add(newAdf);
        fileMenu.add(open);
        fileMenu.add(close);
        fileMenu.addSeparator();
        fileMenu.add(save);
        fileMenu.addSeparator();
        fileMenu.add(defrag);
        fileMenu.add(format);
        fileMenu.addSeparator();
        fileMenu.add(exit);
        menuBar.add(fileMenu);

        JMenu langMenu = new JMenu(t("menuLang"));
        ButtonGroup g = new ButtonGroup();
        for (String code : I18N.keySet()) {
            JRadioButtonMenuItem item =
                    new JRadioButtonMenuItem(code.toUpperCase(), code.equals(lang));
            item.addActionListener(
                    e -> {
                        lang = code;
                        rebuildLanguage();
                    });
            g.add(item);
            langMenu.add(item);
        }
        menuBar.add(langMenu);

        JMenu helpMenu = new JMenu(t("menuHelp"));
        JMenuItem about = new JMenuItem(t("menuAbout"));
        about.addActionListener(
                e ->
                        JOptionPane.showMessageDialog(
                                this, t("about"), t("menuAbout"), JOptionPane.INFORMATION_MESSAGE));
        helpMenu.add(about);
        menuBar.add(helpMenu);

        setJMenuBar(menuBar);
        return menuBar;
    }

    private JToolBar buildToolbar() {
        JToolBar bar = new JToolBar();
        bar.setFloatable(false);
        JButton extract = new JButton(t("btnExtract"));
        JButton extractAll = new JButton(t("btnExtractAll"));
        JButton inject = new JButton(t("btnInject"));
        JButton delete = new JButton(t("btnDelete"));
        JButton rename = new JButton(t("btnRename"));
        JButton newFolder = new JButton(t("btnNewFolder"));
        JButton viewTxt = new JButton(t("btnView"));
        JButton viewHex = new JButton(t("btnHex"));
        btnSaveEdits = new JButton(t("btnSaveEdits"));
        btnSaveEdits.setEnabled(false);

        extract.addActionListener(e -> extractSelected());
        extractAll.addActionListener(e -> extractAll());
        inject.addActionListener(e -> injectFiles());
        delete.addActionListener(e -> deleteSelected());
        rename.addActionListener(e -> renameSelected());
        newFolder.addActionListener(e -> createNewFolder());
        viewTxt.addActionListener(e -> viewSelected(false));
        viewHex.addActionListener(e -> viewSelected(true));
        btnSaveEdits.addActionListener(e -> saveEditorChanges());

        bar.add(extract);
        bar.add(extractAll);
        bar.addSeparator();
        bar.add(inject);
        bar.add(delete);
        bar.add(rename);
        bar.add(newFolder);
        bar.addSeparator();
        bar.add(viewTxt);
        bar.add(viewHex);
        bar.add(btnSaveEdits);
        return bar;
    }

    private void rebuildLanguage() {
        setTitle(t("title"));
        // Rebuild menu bar (preserves accelerators and action listeners)
        buildMenu();
        // Rebuild toolbar (preserves button states)
        Container cp = getContentPane();
        Component oldToolbar =
                ((BorderLayout) cp.getLayout()).getLayoutComponent(BorderLayout.NORTH);
        if (oldToolbar != null) cp.remove(oldToolbar);
        cp.add(buildToolbar(), BorderLayout.NORTH);
        // Refresh info label and tree
        if (disk != null) refreshTree();
        else setStatus(t("status"));
        cp.revalidate();
        cp.repaint();
    }

    // -------------------------------------------------------------------------
    // Actions
    // -------------------------------------------------------------------------

    private void newAdf() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.add(new JLabel(t("newAdfTitle") + ":"));
        panel.add(Box.createVerticalStrut(8));
        JRadioButton rbOFS = new JRadioButton(t("newAdfOFS"), true);
        JRadioButton rbFFS = new JRadioButton(t("newAdfFFS"));
        JRadioButton rbUnformatted = new JRadioButton(t("newAdfUnformatted"));
        ButtonGroup bg = new ButtonGroup();
        bg.add(rbOFS);
        bg.add(rbFFS);
        bg.add(rbUnformatted);
        panel.add(rbOFS);
        panel.add(rbFFS);
        panel.add(rbUnformatted);
        panel.add(Box.createVerticalStrut(8));

        JRadioButton rbBoot = new JRadioButton("Bootfähig (Workbench)", true);
        JRadioButton rbDos = new JRadioButton("DOS Disk (normal)", false);
        ButtonGroup bg2 = new ButtonGroup();
        bg2.add(rbBoot);
        bg2.add(rbDos);
        panel.add(rbBoot);
        panel.add(rbDos);

        panel.add(Box.createVerticalStrut(8));
        JPanel labelPanel = new JPanel(new BorderLayout(4, 0));
        labelPanel.add(new JLabel(t("newAdfLabel")), BorderLayout.WEST);
        JTextField labelField = new JTextField("Empty", 20);
        labelPanel.add(labelField, BorderLayout.CENTER);
        panel.add(labelPanel);
        int opt =
                JOptionPane.showConfirmDialog(
                        this,
                        panel,
                        t("menuNew"),
                        JOptionPane.OK_CANCEL_OPTION,
                        JOptionPane.PLAIN_MESSAGE);
        if (opt != JOptionPane.OK_OPTION) return;
        try {
            String diskLabel = labelField.getText();
            if (rbUnformatted.isSelected()) {
                disk = AdfDisk.createNew(false, false, null);
            } else {
                boolean bootable = rbBoot.isSelected();
                disk = AdfDisk.createNew(true, rbFFS.isSelected(), diskLabel, bootable);
            }
            loadedFile = null;
            refreshTree();
            setStatus(String.format(t("statusCreated"), disk.diskType()));
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, String.format(t("errorOpen"), ex.getMessage()));
        }
    }

    private void closeAdf() {
        stopAnimation();
        stopCurrentMod();
        currentMod = null;
        disk = null;
        loadedFile = null;
        tree.setModel(new DefaultTreeModel(new DefaultMutableTreeNode("(no ADF loaded)")));
        textViewer.setText("");
        imageViewer.setIcon(null);
        btnSaveEdits.setEnabled(false);
        infoLabel.setText(" ");
        blockMap.setDisk(null);
        blockMap.repaint();
        setStatus(t("statusClosed"));
    }

    private void defragDisk() {
        if (disk == null || disk.isRawDisk()) {
            JOptionPane.showMessageDialog(this, t("errorUnformatted"));
            return;
        }
        AdfEntry root = disk.rootEntry();
        int opt =
                JOptionPane.showConfirmDialog(
                        this,
                        String.format(t("askDefrag"), root.name),
                        t("menuDefrag"),
                        JOptionPane.YES_NO_OPTION,
                        JOptionPane.QUESTION_MESSAGE);
        if (opt != JOptionPane.YES_OPTION) return;

        try {
            // Snapshot old disk info
            AdfDisk oldDisk = disk;
            boolean isFFS = "FFS".equals(oldDisk.diskType());
            String label = root.name;

            // Create fresh blank disk
            AdfDisk newDisk = AdfDisk.createNew(true, isFFS, label);
            int newRootSector = newDisk.rootSector;

            // Rebuild entire tree recursively
            int count = defragRebuild(oldDisk, root, newDisk, newRootSector);

            // Replace current disk with the defragmented one
            disk = newDisk;
            loadedFile = null;
            refreshTree();
            setStatus(String.format(t("statusDefrag"), count));
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, String.format(t("errorOpen"), ex.getMessage()));
        }
    }

    /** Recursively copy directory tree from oldDisk to newDisk, depth-first. */
    private int defragRebuild(
            AdfDisk oldDisk, AdfEntry oldNode, AdfDisk newDisk, int newParentSector) {
        int filesProcessed = 0;
        for (AdfEntry child : oldNode.children) {
            if ("dir".equals(child.kind)) {
                AdfEntry newDir = newDisk.createFolder(newParentSector, child.name);
                if (newDir != null) {
                    filesProcessed += defragRebuild(oldDisk, child, newDisk, newDir.sector);
                }
            } else if ("file".equals(child.kind)) {
                try {
                    byte[] data = oldDisk.readFile(child.sector);
                    newDisk.putFile(newParentSector, child.name, data, true);
                    filesProcessed++;
                } catch (Exception ignored) {
                }
            }
        }
        return filesProcessed;
    }

    private void formatDisk() {
        if (disk == null || disk.isRawDisk()) {
            JOptionPane.showMessageDialog(this, t("errorUnformatted"));
            return;
        }
        AdfEntry root = disk.rootEntry();
        boolean wasFFS = "FFS".equals(disk.diskType());

        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.add(new JLabel(String.format(t("askFormat"), root.name)));
        panel.add(Box.createVerticalStrut(12));
        JRadioButton rbOFS = new JRadioButton(t("newAdfOFS"), !wasFFS);
        JRadioButton rbFFS = new JRadioButton(t("newAdfFFS"), wasFFS);
        ButtonGroup bg = new ButtonGroup();
        bg.add(rbOFS);
        bg.add(rbFFS);
        panel.add(rbOFS);
        panel.add(rbFFS);
        panel.add(Box.createVerticalStrut(8));

        JRadioButton rbBoot = new JRadioButton("Bootfähig (Workbench)", true);
        JRadioButton rbDos = new JRadioButton("DOS Disk (normal)", false);
        ButtonGroup bg2 = new ButtonGroup();
        bg2.add(rbBoot);
        bg2.add(rbDos);
        panel.add(rbBoot);
        panel.add(rbDos);

        panel.add(Box.createVerticalStrut(8));
        JPanel labelPanel = new JPanel(new BorderLayout(4, 0));
        labelPanel.add(new JLabel(t("newAdfLabel")), BorderLayout.WEST);
        JTextField labelField = new JTextField(root.name, 20);
        labelPanel.add(labelField, BorderLayout.CENTER);
        panel.add(labelPanel);

        int opt =
                JOptionPane.showConfirmDialog(
                        this,
                        panel,
                        t("menuFormat"),
                        JOptionPane.OK_CANCEL_OPTION,
                        JOptionPane.WARNING_MESSAGE);
        if (opt != JOptionPane.YES_OPTION) return;

        try {
            String diskLabel = labelField.getText();
            boolean bootable = rbBoot.isSelected();
            disk = AdfDisk.createNew(true, rbFFS.isSelected(), diskLabel, bootable);
            loadedFile = null;
            refreshTree();
            setStatus(String.format(t("statusFormatted"), diskLabel, disk.diskType()));
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, String.format(t("errorOpen"), ex.getMessage()));
        }
    }

    private void createNewFolder() {
        if (disk == null || disk.isRawDisk()) {
            JOptionPane.showMessageDialog(this, t("errorUnformatted"));
            return;
        }
        AdfEntry target = currentEntry();
        AdfEntry folder =
                (target != null && !"file".equals(target.kind))
                        ? target
                        : (target != null
                                ? findByPath(disk.rootEntry(), parentPath(target.path))
                                : disk.rootEntry());
        if (folder == null) return;
        String name =
                JOptionPane.showInputDialog(
                        this, t("promptNewFolder"), t("btnNewFolder"), JOptionPane.PLAIN_MESSAGE);
        if (name == null || name.trim().isEmpty()) return;
        try {
            disk.createFolder(folder.sector, name.trim());
            refreshTree();
            setStatus(String.format(t("statusFolderCreated"), name.trim()));
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, String.format(t("errorInject"), ex.getMessage()));
        }
    }

    private void openAdf() {
        FileDialog fd = new FileDialog(this, t("menuOpen"), FileDialog.LOAD);
        fd.setFile("*.adf;*.hdf");
        fd.setVisible(true);
        if (fd.getFile() == null) return;
        File f = new File(fd.getDirectory(), fd.getFile());
        try {
            byte[] data = Files.readAllBytes(f.toPath());
            disk = new AdfDisk(data);
            loadedFile = f;
            refreshTree();
            setStatus(
                    String.format(
                            t("statusLoaded"), f.getName(), disk.diskType(), disk.freeBlocks()));
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, String.format(t("errorOpen"), ex.getMessage()));
        }
    }

    private void saveAdf() {
        if (disk == null) return;
        FileDialog fd = new FileDialog(this, t("menuSave"), FileDialog.SAVE);
        if (loadedFile != null) {
            fd.setDirectory(loadedFile.getParent());
            fd.setFile(loadedFile.getName().replaceAll("(?i)\\.adf$", "") + "-edited.adf");
        }
        fd.setVisible(true);
        if (fd.getFile() == null) return;
        String fileName = fd.getFile();
        if (!fileName.toLowerCase().endsWith(".adf")) fileName += ".adf";
        try {
            Files.write(new File(fd.getDirectory(), fileName).toPath(), disk.bytes());
            setStatus(String.format(t("statusSaved"), fileName));
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, String.format(t("errorSave"), ex.getMessage()));
        }
    }

    private void extractSelected() {
        AdfEntry sel = currentEntry();
        if (sel == null || !"file".equals(sel.kind)) return;
        FileDialog fd = new FileDialog(this, t("btnExtract"), FileDialog.SAVE);
        fd.setFile(sel.name);
        fd.setVisible(true);
        if (fd.getFile() == null) return;
        try {
            byte[] data = disk.readFile(sel.sector);
            Files.write(new File(fd.getDirectory(), fd.getFile()).toPath(), data);
            setStatus(String.format(t("statusExtracted"), sel.name, fd.getFile()));
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, String.format(t("errorExtract"), ex.getMessage()));
        }
    }

    private void extractAll() {
        if (disk == null) return;
        JFileChooser ch =
                new JFileChooser(); // JFileChooser is better for directories cross-platform
        ch.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        ch.setDialogTitle(t("btnExtractAll"));
        if (ch.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File dir = ch.getSelectedFile();
        extractNode(disk.rootEntry(), dir);
        setStatus("Extracted all files to " + dir.getAbsolutePath());
    }

    private void extractNode(AdfEntry node, File outDir) {
        for (AdfEntry c : node.children) {
            File target = new File(outDir, c.name);
            if ("file".equals(c.kind)) {
                try {
                    Files.write(target.toPath(), disk.readFile(c.sector));
                } catch (Exception ignored) {
                }
            } else {
                target.mkdirs();
                extractNode(c, target);
            }
        }
    }

    private void injectFiles() {
        if (disk == null) return;
        if (disk.isRawDisk()) {
            JOptionPane.showMessageDialog(this, t("errorUnformatted"));
            return;
        }
        AdfEntry target = currentEntry();
        AdfEntry folder =
                (target != null && !"file".equals(target.kind))
                        ? target
                        : (target != null
                                ? findByPath(disk.rootEntry(), parentPath(target.path))
                                : disk.rootEntry());
        if (folder == null) return;
        FileDialog fd = new FileDialog(this, t("btnInject"), FileDialog.LOAD);
        fd.setMultipleMode(true);
        fd.setVisible(true);
        File[] files = fd.getFiles();
        if (files == null || files.length == 0) return;
        try {
            int n = 0;
            for (File f : files) {
                byte[] data = Files.readAllBytes(f.toPath());
                disk.putFile(folder.sector, f.getName(), data, true);
                n++;
            }
            refreshTree();
            setStatus(String.format(t("statusInjected"), n, folder.path));
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, String.format(t("errorInject"), ex.getMessage()));
        }
    }

    private void deleteSelected() {
        AdfEntry sel = currentEntry();
        if (sel == null || !"file".equals(sel.kind)) return;
        if (disk.isRawDisk()) {
            JOptionPane.showMessageDialog(this, t("errorUnformatted"));
            return;
        }
        int opt =
                JOptionPane.showConfirmDialog(
                        this,
                        String.format(t("askDelete"), sel.name),
                        t("btnDelete"),
                        JOptionPane.YES_NO_OPTION);
        if (opt == JOptionPane.YES_OPTION) {
            disk.deleteFile(sel.sector);
            refreshTree();
        }
    }

    private void renameSelected() {
        AdfEntry sel = currentEntry();
        if (sel == null || !"file".equals(sel.kind)) return;
        if (disk.isRawDisk()) {
            JOptionPane.showMessageDialog(this, t("errorUnformatted"));
            return;
        }
        String newName =
                JOptionPane.showInputDialog(
                        this, String.format(t("promptRename"), sel.name), sel.name);
        if (newName != null && !newName.trim().isEmpty()) {
            disk.renameFile(sel.sector, newName.trim());
            refreshTree();
        }
    }

    private void viewSelected(boolean hex) {
        AdfEntry sel = currentEntry();
        editorIsHex = hex;
        btnSaveEdits.setEnabled(false);
        stopAnimation();
        stopCurrentMod();
        currentMod = null;
        if (sel == null || !"file".equals(sel.kind)) {
            textViewer.setText(t("noSelection"));
            ((CardLayout) viewPanel.getLayout()).show(viewPanel, "text");
            return;
        }

        try {
            byte[] data = disk.readFile(sel.sector);

            // Check for MOD file first
            if (isModFile(data, sel.name)) {
                try {
                    currentMod = new ModPlayer(data);
                    modInfoLabel.setText(String.format(t("modInfo"), currentMod.getInfo()));
                    modPosLabel.setText(" ");
                    btnModPlay.setEnabled(true);
                    btnModStop.setEnabled(false);
                    ((CardLayout) viewPanel.getLayout()).show(viewPanel, "mod");
                    return;
                } catch (Exception ignored) {
                }
            }

            // Try parsing as ILBM/ANIM
            if (data.length > 12
                    && data[0] == 0x46
                    && data[1] == 0x4F
                    && data[2] == 0x52
                    && data[3] == 0x4D) { // FORM
                // Check if ANIM (type field at bytes 8-11)
                boolean isAnim =
                        data.length > 11
                                && data[8] == 0x41
                                && data[9] == 0x4E
                                && data[10] == 0x49
                                && data[11] == 0x4D; // "ANIM"

                if (isAnim) {
                    AnimData anim = decodeAnim(data);
                    if (anim != null && anim.frames.size() > 1) {
                        startAnimation(anim);
                        return;
                    }
                    // Fall through to single-frame ILBM display
                }
                BufferedImage img = decodeIlbm(data);
                if (img != null) {
                    Image scaled =
                            img.getScaledInstance(
                                    img.getWidth() * 2, img.getHeight() * 2, Image.SCALE_FAST);
                    imageViewer.setIcon(new ImageIcon(scaled));
                    ((CardLayout) viewPanel.getLayout()).show(viewPanel, "image");
                    return;
                }
            }

            // Fallback to text/hex
            ((CardLayout) viewPanel.getLayout()).show(viewPanel, "text");
            btnSaveEdits.setEnabled(true);
            if (hex) textViewer.setText(hexDump(data));
            else textViewer.setText(new String(data, StandardCharsets.ISO_8859_1));
            textViewer.setCaretPosition(0);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage());
        }
    }

    private void saveEditorChanges() {
        AdfEntry sel = currentEntry();
        if (sel == null || !"file".equals(sel.kind) || disk == null) return;
        try {
            byte[] data;
            if (editorIsHex) data = parseHexDump(textViewer.getText());
            else data = textViewer.getText().getBytes(StandardCharsets.ISO_8859_1);
            disk.putFile(sel.parent, sel.name, data, true);
            refreshTree();
            setStatus("Saved changes to " + sel.name);
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, e.getMessage());
        }
    }

    private static String hexDump(byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < data.length; i += 16) {
            sb.append(String.format("%06X  ", i));
            StringBuilder ascii = new StringBuilder();
            for (int j = 0; j < 16; j++) {
                if (i + j < data.length) {
                    int b = data[i + j] & 0xFF;
                    sb.append(String.format("%02X ", b));
                    ascii.append(b >= 32 && b < 127 ? (char) b : '.');
                } else {
                    sb.append("   ");
                }
            }
            sb.append(" |").append(ascii).append("|\n");
        }
        return sb.toString();
    }

    private static byte[] parseHexDump(String text) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        for (String line : text.split("\n")) {
            int bar = line.indexOf('|');
            if (bar > 0) line = line.substring(0, bar);
            String[] tokens = line.trim().split("\\s+");
            for (int i = 1; i < tokens.length; i++) { // skip offset token
                if (tokens[i].length() == 2) {
                    try {
                        bos.write(Integer.parseInt(tokens[i], 16));
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return bos.toByteArray();
    }

    private AdfEntry currentEntry() {
        TreePath p = tree.getSelectionPath();
        if (p == null) return null;
        Object node = ((DefaultMutableTreeNode) p.getLastPathComponent()).getUserObject();
        return node instanceof AdfEntry ? (AdfEntry) node : null;
    }

    private static String parentPath(String path) {
        int slash = path.lastIndexOf('/');
        if (slash > 0) return path.substring(0, slash);
        int colon = path.indexOf(':');
        if (colon >= 0) return path.substring(0, colon + 1);
        return path;
    }

    private static AdfEntry findByPath(AdfEntry root, String path) {
        if (root.path.equals(path)) return root;
        for (AdfEntry c : root.children) {
            AdfEntry f = findByPath(c, path);
            if (f != null) return f;
        }
        return null;
    }

    private void refreshTree() {
        if (disk == null) return;
        AdfEntry root = disk.rootEntry();
        DefaultMutableTreeNode treeRoot = buildTreeNode(root);
        tree.setModel(new DefaultTreeModel(treeRoot));
        for (int i = 0; i < tree.getRowCount(); i++) tree.expandRow(i);
        infoLabel.setText(
                String.format(
                        "<html><b>%s:</b> %s &nbsp;&nbsp; <b>%s:</b> %d &nbsp;&nbsp; <b>%s:</b> %d &nbsp;&nbsp; <b>%s:</b> %d</html>",
                        t("label"),
                        root.name,
                        t("sectors"),
                        disk.sectors(),
                        t("free"),
                        disk.freeBlocks(),
                        t("used"),
                        disk.usedBlocks()));
        blockMap.setDisk(disk);
        blockMap.repaint();
    }

    private static DefaultMutableTreeNode buildTreeNode(AdfEntry entry) {
        DefaultMutableTreeNode node = new DefaultMutableTreeNode(entry);
        for (AdfEntry c : entry.children) node.add(buildTreeNode(c));
        return node;
    }

    private void onSelectionChanged() {
        AdfEntry sel = currentEntry();

        // Update block map sector highlighting
        if (sel != null && disk != null && !disk.isRawDisk()) {
            blockMap.setHighlightedSectors(disk.getFileSectors(sel.sector));
        } else {
            blockMap.setHighlightedSectors(null);
        }
        blockMap.repaint();

        if (sel == null) return;
        if ("file".equals(sel.kind) && sel.size <= 1024 * 1024) {
            stopAnimation();
            stopCurrentMod();
            currentMod = null;
            viewSelected(false);
        }
    }

    private void setStatus(String s) {
        status.setText(s);
    }

    // ---------------- animation controls & playback ----------------

    private void initAnimControls() {
        btnAnimPlayPause = new JButton(t("btnPause"));
        btnAnimPlayPause.addActionListener(e -> toggleAnimPlayPause());
        animFrameLabel = new JLabel();
        JLabel speedLabel = new JLabel(t("animSpeed"));
        animSpeedSlider = new JSlider(1, 20, 5);
        animSpeedSlider.setPreferredSize(
                new Dimension(100, animSpeedSlider.getPreferredSize().height));
        animSpeedSlider.addChangeListener(e -> updateAnimSpeed());
        animControlPanel.add(btnAnimPlayPause);
        animControlPanel.add(animFrameLabel);
        animControlPanel.add(Box.createHorizontalStrut(12));
        animControlPanel.add(speedLabel);
        animControlPanel.add(animSpeedSlider);
    }

    private void startAnimation(AnimData anim) {
        stopAnimation();
        animFrames.clear();
        animFrames.addAll(anim.frames);
        animFrameIndex = 0;
        animBaseDelayMs = anim.delayMs;
        animPlaying = true;
        btnAnimPlayPause.setText(t("btnPause"));
        animSpeedSlider.setValue(5);
        animFrameLabel.setText(String.format(t("animFrame"), 1, animFrames.size()));
        animControlPanel.setVisible(true);
        ((CardLayout) viewPanel.getLayout()).show(viewPanel, "image");
        showAnimFrame();
        animTimer = new javax.swing.Timer(animBaseDelayMs, e -> advanceAnimFrame());
        animTimer.start();
    }

    private void stopAnimation() {
        if (animTimer != null) {
            animTimer.stop();
            animTimer = null;
        }
        animPlaying = false;
        animFrames.clear();
        animControlPanel.setVisible(false);
    }

    private void advanceAnimFrame() {
        animFrameIndex = (animFrameIndex + 1) % animFrames.size();
        showAnimFrame();
    }

    private void showAnimFrame() {
        if (animFrameIndex < animFrames.size()) {
            BufferedImage frame = animFrames.get(animFrameIndex);
            Image scaled =
                    frame.getScaledInstance(
                            frame.getWidth() * 2, frame.getHeight() * 2, Image.SCALE_FAST);
            imageViewer.setIcon(new ImageIcon(scaled));
            animFrameLabel.setText(
                    String.format(t("animFrame"), animFrameIndex + 1, animFrames.size()));
        }
    }

    private void toggleAnimPlayPause() {
        if (animPlaying) {
            if (animTimer != null) animTimer.stop();
            animPlaying = false;
            btnAnimPlayPause.setText(t("btnPlay"));
        } else {
            if (animTimer != null) animTimer.start();
            else {
                int delay = computeAnimDelay();
                animTimer = new javax.swing.Timer(delay, e -> advanceAnimFrame());
                animTimer.start();
            }
            animPlaying = true;
            btnAnimPlayPause.setText(t("btnPause"));
        }
    }

    private void updateAnimSpeed() {
        if (animTimer != null) animTimer.setDelay(computeAnimDelay());
    }

    private int computeAnimDelay() {
        int speed = animSpeedSlider.getValue();
        return Math.max(16, (int) (animBaseDelayMs * 5.0 / speed));
    }

    // ---------------- MOD player controls ----------------

    private void initModPanel() {
        modPanel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        modPanel.setBackground(new Color(0x0F, 0x12, 0x1A));

        modInfoLabel = new JLabel(" ");
        modInfoLabel.setForeground(new Color(0x5E, 0xEA, 0xD4));
        modInfoLabel.setFont(modInfoLabel.getFont().deriveFont(Font.BOLD, 13f));
        modInfoLabel.setHorizontalAlignment(SwingConstants.CENTER);

        modPosLabel = new JLabel(" ");
        modPosLabel.setForeground(new Color(0x94, 0xA3, 0xB8));
        modPosLabel.setFont(modPosLabel.getFont().deriveFont(Font.PLAIN, 11f));
        modPosLabel.setHorizontalAlignment(SwingConstants.CENTER);

        modVis = new ModVisualizerPanel();

        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 0));
        btnPanel.setOpaque(false);
        btnModPlay = new JButton(t("btnModPlay"));
        btnModStop = new JButton(t("btnModStop"));
        btnModStop.setEnabled(false);
        btnModPlay.addActionListener(e -> playCurrentMod());
        btnModStop.addActionListener(e -> stopCurrentMod());
        btnPanel.add(btnModPlay);
        btnPanel.add(btnModStop);

        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.add(modInfoLabel, BorderLayout.NORTH);
        top.add(modPosLabel, BorderLayout.SOUTH);

        modPanel.add(top, BorderLayout.NORTH);
        modPanel.add(modVis, BorderLayout.CENTER);
        modPanel.add(btnPanel, BorderLayout.SOUTH);

        // Repaint timer (~30 fps) for visualization + position label
        new javax.swing.Timer(
                        33,
                        e -> {
                            modVis.repaint();
                            if (currentMod != null && currentMod.isPlaying()) {
                                modPosLabel.setText(
                                        String.format(
                                                t("modPos"),
                                                currentMod.getOrder(),
                                                currentMod.getRow()));
                            }
                        })
                .start();
    }

    private void playCurrentMod() {
        if (currentMod == null) return;
        currentMod.start();
        btnModPlay.setEnabled(false);
        btnModStop.setEnabled(true);
    }

    private void stopCurrentMod() {
        if (currentMod != null) currentMod.stop();
        btnModPlay.setEnabled(true);
        btnModStop.setEnabled(false);
    }

    /** Detect if file data is a ProTracker MOD. */
    private static boolean isModFile(byte[] data, String name) {
        if (data.length < 1084) return false;
        // Check magic at offset 1080
        String magic = new String(data, 1080, 4, StandardCharsets.ISO_8859_1);
        if (magic.equals("M.K.")
                || magic.equals("M!K!")
                || magic.equals("4CHN")
                || magic.equals("FLT4")
                || magic.equals("6CHN")
                || magic.equals("8CHN")
                || magic.equals("FLT8")
                || magic.equals("28CH")) return true;
        // Heuristic: filename starts with "mod." or ends with ".mod"
        String low = (name != null) ? name.toLowerCase() : "";
        if (low.startsWith("mod.") || low.endsWith(".mod")) {
            // Validate: song length 1-128, reasonable sample sizes
            int slen = data[950] & 0xFF;
            if (slen < 1 || slen > 128) return false;
            return true;
        }
        return false;
    }

    // ---------------- MOD visualizer panel ----------------

    private static final String[] NOTE_NAMES = {
        "C-", "C#", "D-", "D#", "E-", "F-", "F#", "G-", "G#", "A-", "A#", "B-"
    };

    private static String noteName(int period, int fineTune) {
        if (period <= 0) return "---";
        int note = periodToNote(period, fineTune);
        return NOTE_NAMES[note % 12] + (note / 12 + 1);
    }

    private class ModVisualizerPanel extends JPanel {
        private final double[] vuLevel = new double[8];
        private final double[] vuPeak = new double[8];
        private final Color[] CH_COL = {
            new Color(0x5E, 0xEA, 0xD4), // teal    ch0 L
            new Color(0xA7, 0x8B, 0xFA), // purple  ch1 R
            new Color(0xFB, 0x92, 0x3C), // orange  ch2 R
            new Color(0xF4, 0x72, 0xB6), // pink    ch3 L
            new Color(0x34, 0xD3, 0x99), // green   ch4 L
            new Color(0x60, 0xA5, 0xFA), // blue    ch5 R
            new Color(0xFB, 0xBF, 0x24), // yellow  ch6 R
            new Color(0xC0, 0x84, 0xFC), // lavender ch7 L
        };

        ModVisualizerPanel() {
            setOpaque(false);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(640, 260);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int w = getWidth(), h = getHeight();
            ModPlayer mod = AdfEditor.this.currentMod;
            if (mod == null || w < 10 || h < 10) return;

            int nCh = mod.numChannels;
            int gap = 6;
            int chW = (w - gap * (nCh + 1)) / nCh;

            for (int ch = 0; ch < nCh; ch++) {
                int x = gap + ch * (chW + gap);
                Color col = CH_COL[ch % CH_COL.length];
                boolean active = mod.chNoteOn[ch];

                // Smooth VU meter
                double target = active ? mod.chVol[ch] / 64.0 : 0;
                vuLevel[ch] = vuLevel[ch] * 0.72 + target * 0.28;
                if (vuLevel[ch] > vuPeak[ch]) vuPeak[ch] = vuLevel[ch];
                else vuPeak[ch] *= 0.965;

                // --- Card background ---
                g2.setColor(new Color(0x14, 0x18, 0x24));
                g2.fillRoundRect(x, 0, chW, h - 2, 8, 8);

                // Active glow
                if (active) {
                    g2.setColor(new Color(col.getRed(), col.getGreen(), col.getBlue(), 18));
                    g2.fillRoundRect(x, 0, chW, h - 2, 8, 8);
                    // Top edge highlight
                    g2.setColor(new Color(col.getRed(), col.getGreen(), col.getBlue(), 60));
                    g2.fillRoundRect(x, 0, chW, 3, 8, 8);
                }

                int pad = 6;
                int innerW = chW - pad * 2;

                // --- Header: Ch + Pan ---
                g2.setFont(new Font(Font.MONOSPACED, Font.BOLD, 10));
                g2.setColor(active ? col : new Color(0x47, 0x55, 0x69));
                boolean panL = (ch == 0 || ch == 3 || ch == 4 || ch == 7);
                g2.drawString("Ch" + (ch + 1) + (panL ? " \u25C0L" : " R\u25B6"), x + pad, 14);

                // --- Oscilloscope ---
                int scopeY = 20;
                int scopeH = h * 45 / 100;

                g2.setColor(new Color(0x08, 0x0B, 0x12));
                g2.fillRoundRect(x + pad, scopeY, innerW, scopeH, 4, 4);

                // Center line
                g2.setColor(new Color(col.getRed(), col.getGreen(), col.getBlue(), 18));
                g2.drawLine(
                        x + pad + 3,
                        scopeY + scopeH / 2,
                        x + pad + innerW - 3,
                        scopeY + scopeH / 2);

                // Waveform
                if (active && mod.chSample[ch] >= 0 && mod.chSample[ch] < 31) {
                    byte[] sdata = mod.sampleData[mod.chSample[ch]];
                    int sLen = mod.sampleLen[mod.chSample[ch]];
                    if (sdata != null && sdata.length > 0 && sLen > 0) {
                        int pos = (int) mod.chPos[ch];
                        int lStart = mod.sampleLoopStart[mod.chSample[ch]];
                        int lLen = mod.sampleLoopLen[mod.chSample[ch]];
                        int windowSize = Math.min(512, sLen);
                        int halfH = scopeH / 2 - 4;

                        // Glow layer (wider, transparent)
                        g2.setColor(new Color(col.getRed(), col.getGreen(), col.getBlue(), 30));
                        g2.setStroke(
                                new BasicStroke(
                                        3.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                        int prevY = -1;
                        for (int px = 0; px < innerW - 6; px++) {
                            int sIdx = pos - windowSize / 2 + px * windowSize / (innerW - 6);
                            if (lLen > 2 && sIdx >= lStart + lLen)
                                sIdx = lStart + (sIdx - lStart) % lLen;
                            if (sIdx < 0) sIdx += windowSize;
                            if (sIdx < 0) sIdx = 0;
                            if (sIdx >= sdata.length) sIdx = sdata.length - 1;
                            int val = (int) sdata[sIdx];
                            int py = scopeY + scopeH / 2 - (val * halfH / 128);
                            if (prevY >= 0)
                                g2.drawLine(x + pad + 3 + px - 1, prevY, x + pad + 3 + px, py);
                            prevY = py;
                        }

                        // Main waveform
                        g2.setColor(col);
                        g2.setStroke(
                                new BasicStroke(
                                        1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                        prevY = -1;
                        for (int px = 0; px < innerW - 6; px++) {
                            int sIdx = pos - windowSize / 2 + px * windowSize / (innerW - 6);
                            if (lLen > 2 && sIdx >= lStart + lLen)
                                sIdx = lStart + (sIdx - lStart) % lLen;
                            if (sIdx < 0) sIdx += windowSize;
                            if (sIdx < 0) sIdx = 0;
                            if (sIdx >= sdata.length) sIdx = sdata.length - 1;
                            int val = (int) sdata[sIdx];
                            int py = scopeY + scopeH / 2 - (val * halfH / 128);
                            if (prevY >= 0)
                                g2.drawLine(x + pad + 3 + px - 1, prevY, x + pad + 3 + px, py);
                            prevY = py;
                        }
                        g2.setStroke(new BasicStroke(1f));

                        // Playhead (center of window)
                        int headX = x + pad + 3 + (innerW - 6) / 2;
                        g2.setColor(new Color(col.getRed(), col.getGreen(), col.getBlue(), 90));
                        g2.drawLine(headX, scopeY + 3, headX, scopeY + scopeH - 3);
                    }
                }

                // --- VU Meter ---
                int vuY = scopeY + scopeH + 8;
                int vuH = 10;

                g2.setColor(new Color(0x08, 0x0B, 0x12));
                g2.fillRoundRect(x + pad, vuY, innerW, vuH, 3, 3);

                int fillW = (int) (innerW * Math.min(1.0, vuLevel[ch]));
                for (int px = 0; px < fillW; px++) {
                    float ratio = (float) px / innerW;
                    Color vc;
                    if (ratio < 0.5f) vc = new Color(0x22, 0xC5, 0x5E);
                    else if (ratio < 0.78f) vc = new Color(0xFA, 0xBF, 0x24);
                    else vc = new Color(0xEF, 0x44, 0x44);
                    g2.setColor(vc);
                    g2.drawLine(x + pad + px, vuY + 2, x + pad + px, vuY + vuH - 3);
                }

                // Peak hold
                int peakX = x + pad + (int) (innerW * Math.min(1.0, vuPeak[ch]));
                if (vuPeak[ch] > 0.02) {
                    g2.setColor(Color.WHITE);
                    g2.drawLine(peakX, vuY + 1, peakX, vuY + vuH - 2);
                }

                // --- Note display ---
                int noteY = vuY + vuH + 20;
                if (active && mod.chPeriod[ch] > 0) {
                    g2.setFont(new Font(Font.MONOSPACED, Font.BOLD, 24));
                    g2.setColor(col);
                    g2.drawString(noteName(mod.chPeriod[ch], mod.chFineTune[ch]), x + pad, noteY);
                } else {
                    g2.setFont(new Font(Font.MONOSPACED, Font.BOLD, 24));
                    g2.setColor(new Color(0x1E, 0x29, 0x3B));
                    g2.drawString("---", x + pad, noteY);
                }

                // Sample name
                if (mod.chSample[ch] >= 0 && mod.chSample[ch] < 31) {
                    g2.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 9));
                    g2.setColor(active ? new Color(0x94, 0xA3, 0xB8) : new Color(0x2D, 0x37, 0x48));
                    String name = mod.sampleNames[mod.chSample[ch]];
                    if (name.length() > 14) name = name.substring(0, 14);
                    g2.drawString(name, x + pad, noteY + 14);
                }

                // Volume number
                g2.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 9));
                g2.setColor(new Color(0x64, 0x74, 0x8B));
                g2.drawString("vol:" + mod.chVol[ch], x + pad, noteY + 26);
            }
        }
    }

    // ---------------- block map panel ----------------
    private static class BlockMapPanel extends JPanel {
        private AdfDisk disk;
        private Set<Integer> highlightedSectors = Collections.emptySet();

        public void setDisk(AdfDisk d) {
            this.disk = d;
            this.highlightedSectors = Collections.emptySet();
        }

        public void setHighlightedSectors(Set<Integer> sectors) {
            this.highlightedSectors = sectors != null ? sectors : Collections.emptySet();
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(640, 240);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            g.setColor(new Color(0x10, 0x10, 0x14));
            g.fillRect(0, 0, getWidth(), getHeight());
            if (disk == null) return;
            int total = disk.sectors();
            int cols = 80;
            int rows = (int) Math.ceil(total / (double) cols);
            int cell = Math.max(3, Math.min(getWidth() / cols, getHeight() / rows));
            int offX = (getWidth() - cell * cols) / 2;
            int offY = (getHeight() - cell * rows) / 2;

            // Color constants
            Color colBoot = new Color(0xEF, 0x44, 0x44);
            Color colRaw = new Color(0x1E, 0x29, 0x3B);
            Color colFreeEmpty = new Color(0x25, 0xA2, 0x44);
            Color colFreeUsed = new Color(0x84, 0xCC, 0x16);
            Color colUsedEmpty = new Color(0xA8, 0xA2, 0x9E);
            Color colUsedData = new Color(0x3B, 0x3B, 0x3B);
            Color colHighlight = new Color(0x3B, 0x82, 0xF6);

            for (int i = 0; i < total; i++) {
                int x = offX + (i % cols) * cell;
                int y = offY + (i / cols) * cell;
                Color c;
                if (i < 2 && !disk.isRawDisk()) c = colBoot;
                else if (disk.isRawDisk()) c = colRaw;
                else if (highlightedSectors.contains(i)) c = colHighlight;
                else {
                    boolean free = disk.isSectorFree(i);
                    boolean empty = disk.isSectorEmpty(i);
                    if (free && empty) c = colFreeEmpty;
                    else if (free) c = colFreeUsed;
                    else if (empty) c = colUsedEmpty;
                    else c = colUsedData;
                }
                g.setColor(c);
                g.fillRect(x, y, cell - 1, cell - 1);
            }
        }
    }

    // ====================================================================
    public static void main(String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
        }
        SwingUtilities.invokeLater(() -> new AdfEditor().setVisible(true));
    }
}
