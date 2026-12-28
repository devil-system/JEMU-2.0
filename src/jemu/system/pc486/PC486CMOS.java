/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulation des Motorola MC146818 CMOS/RTC.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.io.*;
import java.util.Calendar;
import jemu.core.device.Device;

/**
 * Emulation des Motorola MC146818 CMOS/RTC.
 *
 * <p>Adressraum: 128 Byte (Index 0x00-0x7F). Port 0x70: Index-Register (Bit 7 = NMI-Disable). Port
 * 0x71: Daten-Register (Lesen/Schreiben).
 *
 * <p>Wichtige Register: 0x00 Sekunden, 0x02 Minuten, 0x04 Stunden (BCD) 0x06 Wochentag, 0x07 Tag,
 * 0x08 Monat, 0x09 Jahr (BCD) 0x0A Status A (Oszillator / Update-Flag) 0x0B Status B (Format-Flags)
 * 0x0C Status C (IRQ-Flags, Read-Clear) 0x0D Status D (Valid RAM / Battery) 0x10 Floppy-Typen 0x12
 * Festplatten-Typen 0x14 Equipment-Byte 0x15/0x16 Base Memory (KB, little-endian) 0x17/0x18
 * Extended Memory (KB, little-endian) 0x30/0x31 Extended Memory (Kopie) 0x32 Jahrhundert (BCD)
 *
 * <p>Die NVRAM-Daten werden in BIOS.MEM gespeichert/geladen, um BIOS-Einstellungen persistent zu
 * halten.
 */
final class PC486CMOS extends Device {

    protected static final boolean DEBUG = false;
    private boolean ami386Profile;

    void configureAmi386() {
        ami386Profile = true;
    }
    /**
     * AMI OPTi-495SX setup defaults, separate from Award's CMOS layout. Only setup bytes: date,
     * memory, checksums and disk geometry are filled by the RTC and attached hardware. No firmware
     * code is embedded here.
     */
    static byte[] ami386Defaults() {
        byte[] data = new byte[256];
        data[0x11] = (byte) 0xbb;
        data[0x13] = 0x30;
        data[0x2d] = 0x6f;
        data[0x33] = (byte) 0xb0;
        data[0x35] = 0x0f;
        data[0x37] = (byte) 0x80;
        data[0x60] = 0x02;
        data[0x61] = 0x40;
        data[0x62] = (byte) 0xe4;
        data[0x64] = (byte) 0xd5;
        data[0x65] = (byte) 0xf1;
        data[0x66] = 0x10;
        data[0x67] = data[0x68] = data[0x6a] = (byte) 0x80;
        data[0x10] = 0x40;
        data[0x14] = 0x0f;
        return data;
    }

    private int TOTAL_MEMORY_KB = 32768;
    private static final String NVRAM_FILENAME = "BIOS.MEM";

    /** CMOS RAM - 128 Byte */
    private final byte[] ram = new byte[128];

    /**
     * Retained only for compatibility with existing 256-byte NVRAM files. MC146818 registers 3Dh
     * and 3Fh are ordinary independent CMOS bytes; Award stores CPU identity/flags here, not an
     * indexed memory window.
     */
    private final byte[] extRam = new byte[128];

    /** Zuletzt geschriebener Index (ohne NMI-Bit) */
    private int index;

    /** NMI-Disable-Flag (Bit 7 des Index-Ports) */
    private boolean nmiDisabled;

    /** CPU-Taktfrequenz fuer Speed-Erkennung im BIOS */
    private final int cpuClock;

    /** UIP-Simulation: Zaehler fuer periodisches Setzen */
    private int uipCounter;

    private boolean uipActive;

    /** Basis-Pfad fuer NVRAM-Datei (wird von PC486 gesetzt) */
    private String basePath;

    /** Dirty-Flag: wurde seit letztem Speichern geschrieben? */
    private boolean dirty;

    /** Zaehler fuer Schreibvorgaenge seit dem letzten Persistieren. */
    private int writesSinceLastSave;

    /** Checksummen-Bereich: Register 0x10 bis 0x2D */
    private static final int CHECKSUM_START = 0x10;

    private static final int CHECKSUM_END = 0x2D;
    private static final int CHECKSUM_HIGH = 0x2E;
    private static final int CHECKSUM_LOW = 0x2F;

    PC486CMOS(int cpuClock) {
        super("PC AT CMOS/RTC");
        this.cpuClock = cpuClock;
        reset();
    }

    /** Setzt den Basis-Pfad fuer das Speichern/Laden der NVRAM-Datei. */
    void setBasePath(String path) {
        this.basePath = path;
    }

    @Override
    public void reset() {
        for (int i = 0; i < ram.length; i++) {
            ram[i] = 0;
        }
        for (int i = 0; i < extRam.length; i++) {
            extRam[i] = 0;
        }

        // Status A: Divisor 010 (32768Hz), Rate 0110 (976.56us) -> Standard
        ram[0x0A] = 0x26;

        // Status B: 24h-Format, BCD-Modus, kein DST
        // Bit 1 = 24h mode, Bit 2 = BCD (0=BCD, 1=Binary)
        ram[0x0B] = 0x02;

        // Status C: keine IRQ-Flags
        ram[0x0C] = 0x00;

        // Status D: Valid RAM / Battery OK
        ram[0x0D] = (byte) 0x80;

        // Floppy: Drive A = 1.44MB (4), Drive B = keine (0) -> 0x40
        ram[0x10] = 0x40;

        // Festplattentypen: keine
        ram[0x12] = 0x00;

        // Equipment-Byte:
        //   Bit 0:    Floppy vorhanden
        //   Bit 1:    Math-Coprozessor (486DX hat integrierten FPU)
        //   Bit 2-3:  RAM-Groesse fuer POST (11 = 256KB+)
        //   Bit 4-5:  Video (00 = EGA/VGA)
        //   Bit 6-7:  Anzahl Disketten - 1 (00 = 1 Disk)
        // 0x0F = 0000 1111 = VGA + FPU + 256KB+ + 1 Floppy
        ram[0x14] = (byte) (Boolean.getBoolean("jemu.pc486.video.cga") ? 0x2f : 0x0f);

        // Basis-RAM: 640KB
        setBaseMemory(640);

        setInstalledMemory(TOTAL_MEMORY_KB);

        // Jahrhundert
        ram[0x32] = (byte) bcd(Calendar.getInstance().get(Calendar.YEAR) / 100);

        // Diagnose-Status: OK (kein Fehler)
        ram[0x0E] = 0x00;

        // Shutdown Status: Normal POST
        ram[0x0F] = 0x00;

        // Checksumme berechnen
        updateChecksum();

        // UIP-Simulation
        uipCounter = 0;
        uipActive = false;

        // Dirty-Tracking zuruecksetzen
        dirty = false;
        writesSinceLastSave = 0;
    }

    // --- NVRAM laden (aus BIOS.MEM oder externem Byte-Array) -------------

    /**
     * Laedt NVRAM-Daten aus einem Byte-Array (z.B. aus einer .nvr-Datei). Kritische Status-Register
     * werden danach erzwungen.
     */
    void loadNvram(byte[] data) {
        if (data == null) {
            return;
        }
        int len = Math.min(data.length, ram.length);
        System.arraycopy(data, 0, ram, 0, len);
        if (data.length > ram.length) {
            int extLen = Math.min(data.length - ram.length, extRam.length);
            System.arraycopy(data, ram.length, extRam, 0, extLen);
        }

        // Repair the former all-zero 386 setup template without replacing
        // real user setup or attached-disk geometry (1Bh..2Ch).
        boolean recoveredAmiDefaults =
                ami386Profile && ram[0x11] == 0 && ram[0x13] == 0 && ram[0x2d] == 0;
        if (recoveredAmiDefaults) {
            byte[] defaults = ami386Defaults();
            ram[0x11] = defaults[0x11];
            ram[0x13] = defaults[0x13];
            ram[0x2d] = defaults[0x2d];
            System.arraycopy(defaults, 0x33, ram, 0x33, 0x6c - 0x33);
            ram[0x0e] = 0;
        }

        // Kritische Status-Register erzwingen
        ram[0x0A] = 0x26;
        ram[0x0B] = (byte) ((ram[0x0B] & 0x87) | 0x02);
        ram[0x0C] = 0x00;
        ram[0x0D] = (byte) 0x80;

        // Sicherstellen dass Equipment und Memory korrekt sind
        ram[0x14] = (byte) (Boolean.getBoolean("jemu.pc486.video.cga") ? 0x2f : 0x0f);
        setInstalledMemory(TOTAL_MEMORY_KB);

        // Checksumme aktualisieren
        updateChecksum();

        dirty = recoveredAmiDefaults;
        writesSinceLastSave = recoveredAmiDefaults ? 1 : 0;

        System.out.println("[CMOS] NVRAM loaded from byte array (" + len + " bytes)");
    }

    /**
     * Laedt NVRAM-Daten aus der Datei BIOS.MEM im basePath-Verzeichnis. Gibt true zurueck wenn
     * erfolgreich geladen.
     */
    boolean loadNvramFromFile() {
        if (basePath == null) {
            return false;
        }

        File file = getNvramFile();
        if (file == null || !file.exists() || !file.canRead()) {
            System.out.println(
                    "[CMOS] No NVRAM file found at: "
                            + (file != null ? file.getAbsolutePath() : "null"));
            return false;
        }

        try {
            byte[] data = readFileBytes(file);
            if (data == null || data.length == 0) {
                System.out.println("[CMOS] NVRAM file is empty: " + file.getAbsolutePath());
                return false;
            }

            // Validierung: Datei muss mindestens die kritischen Register enthalten
            if (data.length < 0x40) {
                System.out.println(
                        "[CMOS] NVRAM file too small ("
                                + data.length
                                + " bytes), ignoring: "
                                + file.getAbsolutePath());
                return false;
            }

            // Signature-Check: Status D muss Battery-OK anzeigen (0x80)
            // Wenn nicht, ist die Datei wahrscheinlich korrupt
            if ((data[0x0D] & 0x80) == 0) {
                System.out.println(
                        "[CMOS] NVRAM file has invalid Status D, "
                                + "battery flag not set. Ignoring.");
                return false;
            }

            loadNvram(data);

            System.out.println(
                    "[CMOS] NVRAM loaded from file: "
                            + file.getAbsolutePath()
                            + " ("
                            + data.length
                            + " bytes)");
            return true;

        } catch (Exception e) {
            System.out.println("[CMOS] Error loading NVRAM: " + e.getMessage());
            return false;
        }
    }

    // --- NVRAM speichern --------------------------------------------------

    /**
     * Speichert die aktuellen CMOS-RAM-Daten in die Datei BIOS.MEM im basePath-Verzeichnis. Gibt
     * true zurueck wenn erfolgreich gespeichert.
     */
    protected boolean locked = false;

    boolean saveNvramToFile() {

        if (locked) {
            return true;
        }
        if (basePath == null) {
            return false;
        }

        File file = getNvramFile();
        if (file == null) {
            return false;
        }

        try {
            // Verzeichnis erstellen falls noetig
            File parentDir = file.getParentFile();
            if (parentDir != null && !parentDir.exists()) {
                if (!parentDir.mkdirs()) {
                    System.out.println(
                            "[CMOS] Cannot create directory: " + parentDir.getAbsolutePath());
                    return false;
                }
            }

            // Checksumme vor dem Speichern aktualisieren
            updateChecksum();

            // Snapshot des RAM + Extended-CMOS erstellen (Thread-Safety)
            byte[] snapshot = getNvramSnapshot();

            // In temporaere Datei schreiben und dann umbenennen (atomar)
            File tempFile = new File(file.getAbsolutePath() + ".tmp");
            writeFileBytes(tempFile, snapshot);

            // Alte Datei durch neue ersetzen
            if (file.exists()) {
                // Backup der alten Datei
                File backup = new File(file.getAbsolutePath() + ".bak");
                if (backup.exists()) {
                    backup.delete();
                }
                file.renameTo(backup);
            }

            if (!tempFile.renameTo(file)) {
                // Fallback: direkt schreiben wenn Rename fehlschlaegt
                writeFileBytes(file, snapshot);
                tempFile.delete();
            }

            dirty = false;
            writesSinceLastSave = 0;
            if (DEBUG)
                System.out.println(
                        "[CMOS] NVRAM saved to: "
                                + file.getAbsolutePath()
                                + " ("
                                + snapshot.length
                                + " bytes)");
            return true;

        } catch (Exception e) {
            System.out.println("[CMOS] Error saving NVRAM: " + e.getMessage());
            return false;
        }
    }

    /**
     * Speichert NVRAM nur wenn Aenderungen vorliegen (dirty-Flag). Gibt true zurueck wenn
     * gespeichert wurde.
     */
    boolean saveNvramIfDirty() {
        if (!dirty) {
            return false;
        }
        return saveNvramToFile();
    }

    /** Gibt den aktuellen CMOS-RAM-Inhalt als Byte-Array zurueck (Kopie). */
    byte[] getNvramSnapshot() {
        byte[] snapshot = new byte[ram.length + extRam.length];
        System.arraycopy(ram, 0, snapshot, 0, ram.length);
        System.arraycopy(extRam, 0, snapshot, ram.length, extRam.length);
        return snapshot;
    }

    /** Gibt true zurueck wenn seit letztem Speichern geschrieben wurde. */
    boolean isDirty() {
        return dirty;
    }

    /**
     * Setzt die CMOS-Register fuer einen externen CPU-Reset (Port 0xFE am Keyboard-Controller, Port
     * 0x92 System Control Port A, oder KBC-Kommando 0xD1) auf Cold-Boot-Defaults:
     *
     * <p>0x0E Diagnostic Status = 0x00 (kein POST-Fehler aus letzter Session) 0x0F Shutdown Status
     * = 0x00 (Cold-Boot: BIOS macht vollen POST inkl. Memory-Test + HDD-Re-Detect)
     *
     * <p>Award-BIOS liest Register 0x0F sehr frueh im POST und verzweigt danach: 0x00 .. 0x0A
     * fuehren zu unterschiedlichen Warm-Boot-Pfaden, die teilweise RAM-Inhalte weiterverwenden. Bei
     * 0x00 wird ein voll- staendiger POST gefahren - das ist genau das, was wir nach einem durch
     * Win95-Setup ausgeloesten Reboot brauchen, weil das BIOS sonst eventuell mit stale CMOS-Daten
     * weiterarbeitet.
     *
     * <p>Die Checksumme wird neu berechnet und das dirty-Flag gesetzt, damit der Aufrufer
     * (PC486.cpuResetFromExternal) das Ganze sofort per saveNvramToFile() persistieren kann.
     */
    void resetForExternalReboot() {
        ram[0x0E] = 0x00;
        ram[0x0F] = 0x00;
        updateChecksum();
        dirty = true;
        writesSinceLastSave++;
    }

    // --- Port-Zugriff -----------------------------------------------------

    @Override
    public int readPort(int port) {
        if ((port & 1) == 0) {
            return (nmiDisabled ? 0x80 : 0x00) | (index & 0x7F);
        }
        return readRegister(index);
    }

    @Override
    public void writePort(int port, int value) {
        value &= 0xFF;
        if ((port & 1) == 0) {
            nmiDisabled = (value & 0x80) != 0;
            index = value & 0x7F;
        } else {
            writeRegister(index, value);
        }
    }

    // --- Register-Zugriff -------------------------------------------------

    private int readRegister(int reg) {
        reg &= 0x7F;
        Calendar now = Calendar.getInstance();

        switch (reg) {
            case 0x00:
                return bcd(now.get(Calendar.SECOND));
            case 0x01:
                return ram[0x01] & 0xFF; // Alarm Seconds
            case 0x02:
                return bcd(now.get(Calendar.MINUTE));
            case 0x03:
                return ram[0x03] & 0xFF; // Alarm Minutes
            case 0x04:
                return bcd(now.get(Calendar.HOUR_OF_DAY));
            case 0x05:
                return ram[0x05] & 0xFF; // Alarm Hours
            case 0x06:
                return bcd(now.get(Calendar.DAY_OF_WEEK));
            case 0x07:
                return bcd(now.get(Calendar.DAY_OF_MONTH));
            case 0x08:
                return bcd(now.get(Calendar.MONTH) + 1);
            case 0x09:
                return bcd(now.get(Calendar.YEAR) % 100);

            case 0x0A:
                // UIP (Update In Progress) - Bit 7
                // Das BIOS wartet darauf dass UIP 0->1->0 wechselt
                // um einen praezisen Sekundenwechsel zu erkennen.
                // Wir simulieren das mit einem einfachen Toggle.
                uipCounter++;
                if (uipCounter >= 16) {
                    uipCounter = 0;
                    uipActive = !uipActive;
                }
                int regA = ram[0x0A] & 0x7F;
                if (uipActive) {
                    regA |= 0x80;
                }
                return regA;

            case 0x0B:
                return ram[0x0B] & 0xFF;

            case 0x0C:
                // Status C: Read-Clear
                int c = ram[0x0C] & 0xFF;
                ram[0x0C] = 0;
                return c;

            case 0x0D:
                // Status D: Battery OK
                return 0x80;

            case 0x32:
                return bcd(now.get(Calendar.YEAR) / 100);

            default:
                if (reg < ram.length) {
                    return ram[reg] & 0xFF;
                }
                return 0xFF;
        }
    }

    private void writeRegister(int reg, int value) {
        reg &= 0x7F;
        if (reg >= ram.length) {
            return;
        }

        byte oldValue = ram[reg];
        ram[reg] = (byte) value;

        // Nur bestimmte Register als "dirty" markieren
        // Status C und D sowie RTC-Zeitregister werden nicht getrackt
        if (reg != 0x0C
                && reg != 0x0D
                && reg != 0x00
                && reg != 0x02
                && reg != 0x04
                && reg != 0x06
                && reg != 0x07
                && reg != 0x08
                && reg != 0x09
                && reg != 0x32) {

            if (oldValue != (byte) value) {
                if (reg >= CHECKSUM_START && reg <= CHECKSUM_END) {
                    updateChecksum();
                }
                dirty = true;
                writesSinceLastSave++;
            }
        }
    }

    // --- Checksumme -------------------------------------------------------

    /**
     * Berechnet und setzt die CMOS-Checksumme (Register 0x2E/0x2F). Die Checksumme ist die Summe
     * der Register 0x10-0x2D.
     */
    private void updateChecksum() {
        int sum = 0;
        for (int i = CHECKSUM_START; i <= CHECKSUM_END; i++) {
            sum += ram[i] & 0xFF;
        }
        ram[CHECKSUM_HIGH] = (byte) ((sum >>> 8) & 0xFF);
        ram[CHECKSUM_LOW] = (byte) (sum & 0xFF);
        if (ami386Profile) {
            // AMI OPTi-495SX also checks CMOS 34h..6Bh, excluding 3Eh/3Fh.
            // These are chipset/setup bytes, not Award's above-16MB counters.
            int extended = 0;
            for (int i = 0x34; i <= 0x6b; i++) if (i != 0x3e && i != 0x3f) extended += ram[i] & 255;
            ram[0x3e] = (byte) (extended >>> 8);
            ram[0x3f] = (byte) extended;
        }
    }

    /** Prueft ob die aktuelle Checksumme gueltig ist. */
    boolean isChecksumValid() {
        int sum = 0;
        for (int i = CHECKSUM_START; i <= CHECKSUM_END; i++) {
            sum += ram[i] & 0xFF;
        }
        int stored = ((ram[CHECKSUM_HIGH] & 0xFF) << 8) | (ram[CHECKSUM_LOW] & 0xFF);
        return sum == stored;
    }

    // --- Hilfsmethoden ----------------------------------------------------

    private void setBaseMemory(int kb) {
        ram[0x15] = (byte) (kb & 0xFF);
        ram[0x16] = (byte) ((kb >>> 8) & 0xFF);
    }

    private void setExtendedMemory(int kb) {
        if (kb > 65535) {
            kb = 65535;
        }
        ram[0x17] = (byte) (kb & 0xFF);
        ram[0x18] = (byte) ((kb >>> 8) & 0xFF);
        ram[0x30] = ram[0x17];
        ram[0x31] = ram[0x18];
    }

    /**
     * Award caches the installed CPU type in CMOS 3Dh. The bundled NVRAM contains a DX2 value; keep
     * this hardware-derived cache in sync when the CPU model changes, rather than carrying a former
     * CPU into the next POST.
     */
    static int cpuFlags(int type, int previous) {
        // Award CMOS 3Fh: bits 7/6/5 select x3/x2/x4; bit 4 marks CPUID.
        int multiplier = (type & 0x7e) == 0x0a ? 0x40 : 0;
        return (previous & 0x0f) | multiplier | ((type & 0x80) != 0 ? 0x10 : 0);
    }

    void configureCpuIdentity(int type) {
        int flags = cpuFlags(type, ram[0x3f] & 255);
        if ((ram[0x3d] & 255) != type || (ram[0x3f] & 255) != flags) {
            ram[0x3d] = (byte) type;
            ram[0x3f] = (byte) flags;
            dirty = true;
            writesSinceLastSave++;
        }
    }

    void configureMemory(int kb) {
        TOTAL_MEMORY_KB = kb;
        setInstalledMemory(kb);
        updateChecksum();
    }

    void configureFloppy(boolean present) {
        ram[0x14] =
                (byte)
                        ((ram[0x14] & ~0x30)
                                | (Boolean.getBoolean("jemu.pc486.video.cga") ? 0x20 : 0));
        ram[0x10] = (byte) (present ? 0x40 : 0);
        ram[0x14] = (byte) ((ram[0x14] & 0x3e) | (present ? 1 : 0));
        updateChecksum();
    }

    private void setInstalledMemory(int totalKb) {
        setBaseMemory(640);
        setExtendedMemory(Math.max(0, totalKb - 1024));

        int above16MbBlocks = Math.max(0, totalKb - (16 * 1024)) / 64;
        if (!ami386Profile) {
            ram[0x34] = (byte) (above16MbBlocks & 0xFF);
            ram[0x35] = (byte) ((above16MbBlocks >>> 8) & 0xFF);
        }
    }

    /**
     * Traegt die Geometrie einer angeschlossenen Festplatte am Primary Master in das CMOS ein. Wird
     * vom IDE-Controller beim Laden eines Disk-Images aufgerufen, damit das AMI/Award-BIOS die
     * Platte waehrend POST erkennt.
     *
     * <p>Die Werte werden im klassischen AT/AMI-Layout gespeichert:
     *
     * <ul>
     *   <li>0x12 high nibble = HDD Type Drive 0 (0xF = User defined / Typ 47)
     *   <li>0x12 low nibble = HDD Type Drive 1 (0x0 = keine)
     *   <li>0x19 = Drive 0 Extended Type (= 47, dezimal)
     *   <li>0x1B/0x1C = Drive 0 Cylinders (little-endian)
     *   <li>0x1D = Drive 0 Heads
     *   <li>0x1E/0x1F = Write Precompensation Cylinder (0xFFFF = keine)
     *   <li>0x20 = Control byte (0x00; bei &gt;8 Koepfen: 0x08)
     *   <li>0x21/0x22 = Landing zone (= max cylinders)
     *   <li>0x23 = Drive 0 Sectors per Track
     *   <li>0x14 Bit 0 = "Disk drive(s) installed" - bleibt gesetzt
     * </ul>
     *
     * Anschliessend wird die CMOS-Checksumme aktualisiert.
     */
    void setHardDiskGeometry(int cylinders, int heads, int sectorsPerTrack) {
        setHardDiskGeometry(0, cylinders, heads, sectorsPerTrack);
    }

    void setHardDiskGeometry(int drive, int cylinders, int heads, int sectorsPerTrack) {
        drive &= 1;
        if (cylinders < 1) cylinders = 1;
        if (cylinders > 65535) cylinders = 65535;
        if (heads < 1) heads = 1;
        if (heads > 255) heads = 255;
        if (sectorsPerTrack < 1) sectorsPerTrack = 1;
        if (sectorsPerTrack > 255) sectorsPerTrack = 255;

        // 0x12: Drive-0 Type in oberen 4 Bits.
        //   0x0 = nicht installiert
        //   0xF = "Extended" → tatsaechlicher Typ steht in 0x19 (Drive 0)
        int base = drive == 0 ? 0x1B : 0x24;
        int typeReg = drive == 0 ? 0x19 : 0x1A;
        if (drive == 0) {
            ram[0x12] = (byte) ((ram[0x12] & 0x0F) | 0xF0);
        } else {
            ram[0x12] = (byte) ((ram[0x12] & 0xF0) | 0x0F);
        }

        // 0x19: Drive 0 Extended Type = 47 (User Defined)
        ram[typeReg] = (byte) 47;

        // 0x1B/0x1C: Zylinder (little-endian)
        ram[base] = (byte) (cylinders & 0xFF);
        ram[base + 1] = (byte) ((cylinders >>> 8) & 0xFF);

        // 0x1D: Koepfe
        ram[base + 2] = (byte) (heads & 0xFF);

        // 0x1E/0x1F: Write Precompensation (0xFFFF = none, IDE-Standard)
        ram[base + 3] = (byte) 0xFF;
        ram[base + 4] = (byte) 0xFF;

        // 0x20: Control byte
        //   Bit 3 = mehr als 8 Koepfe (1)
        //   Bit 6 = Disable retries (0)
        //   Bit 7 = Disable ECC retries (0)
        ram[base + 5] = (byte) (heads > 8 ? 0x08 : 0x00);

        // 0x21/0x22: Landing Zone is the highest valid cylinder number.
        int landingZone = Math.max(0, cylinders - 1);
        ram[base + 6] = (byte) (landingZone & 0xFF);
        ram[base + 7] = (byte) ((landingZone >>> 8) & 0xFF);

        // 0x23: Sektoren pro Spur
        ram[base + 8] = (byte) (sectorsPerTrack & 0xFF);

        // Equipment Byte: HDD ist NICHT Bestandteil dieses Bytes
        // (das ist nur Floppy/Video/FPU/Coproc). Nichts zu tun.

        // Diagnostic Status zuruecksetzen: keine HDD-Fehler
        ram[0x0E] = (byte) (ram[0x0E] & ~0x20);

        updateChecksum();

        dirty = true;
        writesSinceLastSave++;

        System.out.println(
                "[CMOS] HDD geometry registered: C/H/S="
                        + cylinders
                        + "/"
                        + heads
                        + "/"
                        + sectorsPerTrack
                        + " (type 47, drive "
                        + drive
                        + ")");
    }

    /** Entfernt die Festplatten-Konfiguration aus dem CMOS (Drive 0 = "not installed"). */
    void clearHardDiskGeometry() {
        clearHardDiskGeometry(0);
    }

    void clearHardDiskGeometry(int drive) {
        drive &= 1;
        int base = drive == 0 ? 0x1B : 0x24;
        int typeReg = drive == 0 ? 0x19 : 0x1A;
        if (drive == 0) {
            ram[0x12] = (byte) (ram[0x12] & 0x0F);
        } else {
            ram[0x12] = (byte) (ram[0x12] & 0xF0);
        }
        ram[typeReg] = 0;
        for (int i = 0; i < 9; i++) {
            ram[base + i] = 0;
        }
        updateChecksum();
        dirty = true;
    }

    /** Konvertiert einen Dezimalwert in BCD. */
    private static int bcd(int value) {
        return ((value / 10) << 4) | (value % 10);
    }

    // --- Datei-I/O --------------------------------------------------------

    /**
     * Ermittelt die NVRAM-Datei basierend auf dem basePath. Die Datei liegt im User-Home unter
     * .jemu/{basePath}/BIOS.MEM
     */
    private File getNvramFile() {
        if (basePath == null) {
            return null;
        }
        File systemDir = new File(basePath);
        return new File(systemDir, NVRAM_FILENAME);
    }

    /** Liest eine Datei komplett ein. */
    private static byte[] readFileBytes(File file) throws IOException {
        long length = file.length();
        if (length <= 0 || length > 1024 * 1024) {
            return null;
        }

        byte[] data = new byte[(int) length];
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(file);
            int offset = 0;
            int remaining = data.length;
            while (remaining > 0) {
                int read = fis.read(data, offset, remaining);
                if (read < 0) {
                    break;
                }
                offset += read;
                remaining -= read;
            }
            if (offset != data.length) {
                // Datei kuerzer als erwartet
                byte[] trimmed = new byte[offset];
                System.arraycopy(data, 0, trimmed, 0, offset);
                return trimmed;
            }
            return data;
        } finally {
            if (fis != null) {
                try {
                    fis.close();
                } catch (IOException ignore) {
                }
            }
        }
    }

    /** Schreibt Daten in eine Datei. */
    private static void writeFileBytes(File file, byte[] data) throws IOException {
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(file);
            fos.write(data);
            fos.flush();
            // fsync fuer Sicherheit
            fos.getFD().sync();
        } finally {
            if (fos != null) {
                try {
                    fos.close();
                } catch (IOException ignore) {
                }
            }
        }
    }

    // --- Debug ------------------------------------------------------------

    /** Gibt eine Debug-Darstellung der wichtigsten CMOS-Register zurueck. */
    String getDebugState() {
        StringBuilder sb = new StringBuilder();
        sb.append("CMOS[");
        sb.append("floppy=").append(String.format("%02X", ram[0x10] & 0xFF));
        sb.append(" hd=").append(String.format("%02X", ram[0x12] & 0xFF));
        sb.append(" equip=").append(String.format("%02X", ram[0x14] & 0xFF));
        sb.append(" base=").append((ram[0x15] & 0xFF) | ((ram[0x16] & 0xFF) << 8)).append("KB");
        sb.append(" ext=").append((ram[0x17] & 0xFF) | ((ram[0x18] & 0xFF) << 8)).append("KB");
        sb.append(" diag=").append(String.format("%02X", ram[0x0E] & 0xFF));
        sb.append(" shut=").append(String.format("%02X", ram[0x0F] & 0xFF));
        sb.append(" cksum=").append(isChecksumValid() ? "OK" : "BAD");
        sb.append(" dirty=").append(dirty);
        sb.append("]");
        return sb.toString();
    }
}
