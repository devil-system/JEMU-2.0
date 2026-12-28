/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      VZ Floppy Disk Controller emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.storage.floppy;

import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.storage.floppy.Samples;
import jemu.system.vz.VZDiskImage;

/**
 * VZ Floppy Disk Controller emulation.
 *
 * <p>The raw DSK bytes are FM-encoded into a bitstream buffer. When VZDOS writes, it changes the
 * bitstream directly via the latch logic.
 *
 * <p>Important: Decoding written data back to raw DSK bytes must not assume that the second
 * transition of a '1' bit is always exactly at CLK_BIT. Real writes may differ slightly in timing.
 * Therefore decoding is done by scanning for actual transitions.
 */
public class DD20 extends Drive {

    private static final int PORT_CT = 0x10;
    private static final int PORT_DATA = 0x11;
    private static final int PORT_POLL = 0x12;
    private static final int PORT_WP = 0x13;

    private static final int CLK_BIT = 28;
    private static final int DAT_BIT = 87;
    private static final int BIT_CELL = CLK_BIT + DAT_BIT; // 115

    public static final int FD_TRACK_LEN = 2500000;

    private static final int DRIVES = 2;
    private int driveCount = 2;

    public void setDriveCount(int n) {
        if (n < 0 || n > 2) throw new IllegalArgumentException("Drive count");
        driveCount = n;
        fdCtLatch &= n == 0 ? 0x6f : n == 1 ? 0x7f : 0xff;
        updateDriveActiveState();
    }

    /** Erst speichern, wenn wirklich Ruhe ist und das Laufwerk nicht mehr aktiv ist. */
    private static final long WRITE_SETTLE_CYCLES = 1000000L;

    Drive[] drives = new Drive[DRIVES];

    private byte[] fdBufD1 = new byte[FD_TRACK_LEN * 40];
    private byte[] fdBufD2 = new byte[FD_TRACK_LEN * 40];

    private long fdPos = 0;
    private long totalCycles = 0;

    private int fdTrackD1 = 0;
    private int fdTrackD2 = 0;

    private boolean fdcPollQ = false;
    private int fdcPollDat = 0;
    private long fdPollPos = 0;

    private int fdcDatLatch = 0;
    private int fdCtLatch = 0;
    private long fdLastPos = 0;

    private VZDiskImage diskD1 = null;
    private VZDiskImage diskD2 = null;

    private boolean drive1Active = false;
    private boolean drive2Active = false;

    private boolean diskD1Modified = false;
    private boolean diskD2Modified = false;

    private boolean d1PendingSave = false;
    private boolean d2PendingSave = false;

    private long lastWriteCycleD1 = 0;
    private long lastWriteCycleD2 = 0;

    private long writeCountD1 = 0;
    private long writeCountD2 = 0;

    private int dskTrackSizeD1 = 2464;
    private int dskTrackSizeD2 = 2464;
    private int dskTrackSize39D1 = 2464;
    private int dskTrackSize39D2 = 2464;

    private int originalDataLenD1 = 0;
    private int originalDataLenD2 = 0;

    private int traceCount = 0;
    private static final int MAX_TRACE = 200;

    public DD20() {
        super(1);
        for (int i = 0; i < DRIVES; i++) {
            drives[i] = new Drive(1);
            drives[i].setWriteProtected(false);
        }
    }

    public void insertDisk(int driveIndex, VZDiskImage image) {
        if (driveIndex < 0 || driveIndex > 1) {
            return;
        }

        if (image != null) {
            drives[driveIndex].setDisc(Drive.BOTH_HEADS, image);
            drives[driveIndex].setWriteProtected(image.isWriteProtected());

            byte[] buf = (driveIndex == 0) ? fdBufD1 : fdBufD2;
            int[] trackSizeInfo = new int[2];
            dskLoad(buf, image.getRawData(), image.getRawData().length, trackSizeInfo);

            if (driveIndex == 0) {
                diskD1 = image;
                diskD1Modified = false;
                d1PendingSave = false;
                writeCountD1 = 0;
                dskTrackSizeD1 = trackSizeInfo[0];
                dskTrackSize39D1 = trackSizeInfo[1];
                originalDataLenD1 = image.getRawData().length;
            } else {
                diskD2 = image;
                diskD2Modified = false;
                d2PendingSave = false;
                writeCountD2 = 0;
                dskTrackSizeD2 = trackSizeInfo[0];
                dskTrackSize39D2 = trackSizeInfo[1];
                originalDataLenD2 = image.getRawData().length;
            }

            verifyEncoding(driveIndex, image.getRawData(), buf, trackSizeInfo[0], trackSizeInfo[1]);

            System.out.println(
                    "VZFloppyController: Disk inserted in drive "
                            + driveIndex
                            + ": "
                            + image.getName()
                            + " (raw="
                            + image.getRawData().length
                            + " bytes)"
                            + " trackSize="
                            + trackSizeInfo[0]
                            + ", lastTrackSize="
                            + trackSizeInfo[1]);
        } else {
            drives[driveIndex].removeDisc();
            byte[] buf = (driveIndex == 0) ? fdBufD1 : fdBufD2;
            java.util.Arrays.fill(buf, (byte) 0);

            if (driveIndex == 0) {
                diskD1 = null;
                diskD1Modified = false;
                d1PendingSave = false;
            } else {
                diskD2 = null;
                diskD2Modified = false;
                d2PendingSave = false;
            }

            drives[driveIndex].setActive(false);
            if (driveIndex == 0) {
                drive1Active = false;
            } else {
                drive2Active = false;
            }

            System.out.println("VZFloppyController: Disk removed from drive " + driveIndex);
        }
    }

    public void ejectDisk(int driveIndex) {
        insertDisk(driveIndex, null);
    }

    public Drive getDrive(int driveIndex) {
        if (driveIndex < 0 || driveIndex > 1) {
            return null;
        }
        return drives[driveIndex];
    }

    public boolean isDiskModified(int driveIndex) {
        if (driveIndex == 0) {
            return diskD1Modified;
        }
        if (driveIndex == 1) {
            return diskD2Modified;
        }
        return false;
    }

    /**
     * Nur speichern wenn: - überhaupt Änderungen vorliegen - write gate gerade nicht aktiv ist -
     * das Laufwerk nicht mehr aktiv ist - seit dem letzten Schreibzugriff genug Zeit vergangen ist
     */
    public boolean shouldSaveNow(int driveIndex) {
        if (driveIndex == 0) {
            if (!d1PendingSave || !diskD1Modified) {
                return false;
            }
            boolean writeActive = ((fdCtLatch & 0x40) == 0) && ((fdCtLatch & 0x10) != 0);
            if (writeActive || drive1Active) {
                return false;
            }
            return (totalCycles - lastWriteCycleD1) >= WRITE_SETTLE_CYCLES;
        } else if (driveIndex == 1) {
            if (!d2PendingSave || !diskD2Modified) {
                return false;
            }
            boolean writeActive = ((fdCtLatch & 0x40) == 0) && ((fdCtLatch & 0x80) != 0);
            if (writeActive || drive2Active) {
                return false;
            }
            return (totalCycles - lastWriteCycleD2) >= WRITE_SETTLE_CYCLES;
        }
        return false;
    }

    public void clearModifiedFlag(int driveIndex) {
        if (driveIndex == 0) {
            diskD1Modified = false;
            d1PendingSave = false;
        } else if (driveIndex == 1) {
            diskD2Modified = false;
            d2PendingSave = false;
        }
    }

    public void updateDiskImageData(int driveIndex, byte[] rawData) {
        if (rawData == null) {
            return;
        }
        if (driveIndex == 0 && diskD1 != null) {
            diskD1.setRawData(rawData);
            originalDataLenD1 = rawData.length;
        } else if (driveIndex == 1 && diskD2 != null) {
            diskD2.setRawData(rawData);
            originalDataLenD2 = rawData.length;
        }
    }

    // ========== FM Encoding ==========
    private int dskPutQ(byte[] pt, int trackOffset, int pos, int q, int cnt) {
        while (pos >= FD_TRACK_LEN) {
            pos -= FD_TRACK_LEN;
        }
        while (cnt > 0) {
            pt[trackOffset + pos] = (byte) q;
            pos++;
            if (pos >= FD_TRACK_LEN) {
                pos -= FD_TRACK_LEN;
            }
            cnt--;
        }
        return pos;
    }

    private int dskPutByte(byte[] pt, int trackOffset, int pos, int ch, int[] qRef) {
        int q = qRef[0];
        for (int bit = 0; bit < 8; bit++) {
            if (((ch << bit) & 0x80) != 0) {
                q = (q != 0) ? 0 : 1;
                pos = dskPutQ(pt, trackOffset, pos, q, CLK_BIT);
                q = (q != 0) ? 0 : 1;
                pos = dskPutQ(pt, trackOffset, pos, q, DAT_BIT);
            } else {
                q = (q != 0) ? 0 : 1;
                pos = dskPutQ(pt, trackOffset, pos, q, CLK_BIT + DAT_BIT);
            }
        }
        qRef[0] = q;
        return pos;
    }

    private int dskLoad(byte[] buf, byte[] dskDat, int dskLen, int[] trackSizeInfo) {
        final int DSK_FMT_T_LEN = 2464;
        final int DSK_FMT_T_LEN_MAX = 2485;

        int szDskTrack = DSK_FMT_T_LEN;
        int szDskTrack39 = 0;

        while (szDskTrack <= DSK_FMT_T_LEN_MAX) {
            if (szDskTrack * 40 >= dskLen) {
                szDskTrack39 = dskLen - szDskTrack * 39;
                break;
            }
            szDskTrack++;
        }

        if (szDskTrack > DSK_FMT_T_LEN_MAX) {
            System.out.println("VZFloppyController: DSK format not supported");
            if (trackSizeInfo != null) {
                trackSizeInfo[0] = DSK_FMT_T_LEN;
                trackSizeInfo[1] = DSK_FMT_T_LEN;
            }
            return 0;
        }

        if (szDskTrack39 < DSK_FMT_T_LEN - 154) {
            System.out.println("VZFloppyController: Last track too short: " + szDskTrack39);
            if (trackSizeInfo != null) {
                trackSizeInfo[0] = szDskTrack;
                trackSizeInfo[1] = szDskTrack39;
            }
            return 0;
        }

        if (trackSizeInfo != null) {
            trackSizeInfo[0] = szDskTrack;
            trackSizeInfo[1] = szDskTrack39;
        }

        java.util.Arrays.fill(buf, (byte) 0);

        for (int t = 0; t < 40; t++) {
            int pos = 200;
            int[] qRef = {0};
            int srcOffset = t * szDskTrack;
            int trackOffset = t * FD_TRACK_LEN;
            int szDskT = (t == 39) ? szDskTrack39 : szDskTrack;

            for (int i = 0; i < szDskT; i++) {
                int byteVal = 0;
                if (srcOffset + i < dskDat.length) {
                    byteVal = dskDat[srcOffset + i] & 0xFF;
                }
                pos = dskPutByte(buf, trackOffset, pos, byteVal, qRef);
            }
        }

        return dskLen;
    }

    // ========== Robustes FM Decoding ==========
    /**
     * Sucht den nächsten echten Flux-Wechsel ab pos. Rückgabe ist die Distanz in Positionen, oder
     * -1 wenn keiner gefunden wurde.
     */
    private int findNextTransition(byte[] buf, int trackOffset, int pos, int maxDistance) {
        int start = pos % FD_TRACK_LEN;
        int prev = buf[trackOffset + start] & 0xFF;

        for (int d = 1; d <= maxDistance; d++) {
            int idx = (start + d) % FD_TRACK_LEN;
            int val = buf[trackOffset + idx] & 0xFF;
            if (val != prev) {
                return d;
            }
        }
        return -1;
    }

    /**
     * Dekodiert genau 1 Bit ab der aktuellen Bitzellen-Startposition.
     *
     * <p>Rückgabe: [0] = Bitwert (0/1) [1] = nächste Bitzellen-Startposition
     *
     * <p>Logik: - Bei Bit 0 kommt der nächste Wechsel erst ungefähr nach 115 Positionen - Bei Bit 1
     * kommt ein zusätzlicher Wechsel schon ungefähr nach 28 Positionen
     *
     * <p>Da VZDOS beim Schreiben leicht andere Abstände produzieren kann, wird hier nicht starr auf
     * exakt 28/87 geprüft, sondern auf echte Übergänge und deren grobe Lage.
     */
    private int[] decodeBitAtPos(byte[] buf, int trackOffset, int pos) {
        int d1 = findNextTransition(buf, trackOffset, pos, BIT_CELL + 64);
        if (d1 < 0) {
            return new int[] {0, (pos + BIT_CELL) % FD_TRACK_LEN};
        }

        // Liegt der erste Wechsel "früh", ist das ein Bit 1.
        // Liegt er erst ungefähr am Ende der Zelle, ist es Bit 0.
        int threshold = (CLK_BIT + BIT_CELL) / 2; // 71
        if (d1 < threshold) {
            // Bit 1: nach dem Datenwechsel kommt der nächste Clock-Wechsel
            int posAfterData = (pos + d1) % FD_TRACK_LEN;
            int d2 = findNextTransition(buf, trackOffset, posAfterData, BIT_CELL + 64);

            int nextPos;
            if (d2 < 0) {
                nextPos = (pos + BIT_CELL) % FD_TRACK_LEN;
            } else {
                int total = d1 + d2;
                if (Math.abs(total - BIT_CELL) <= 48) {
                    nextPos = (pos + total) % FD_TRACK_LEN;
                } else {
                    nextPos = (pos + BIT_CELL) % FD_TRACK_LEN;
                }
            }
            return new int[] {1, nextPos};
        } else {
            // Bit 0: nächster Wechsel ist schon der nächste Clock-Wechsel
            int nextPos;
            if (Math.abs(d1 - BIT_CELL) <= 48) {
                nextPos = (pos + d1) % FD_TRACK_LEN;
            } else {
                nextPos = (pos + BIT_CELL) % FD_TRACK_LEN;
            }
            return new int[] {0, nextPos};
        }
    }

    private int decodeByteAtPos(byte[] buf, int trackOffset, int[] posRef) {
        int value = 0;
        int pos = posRef[0];

        for (int bit = 0; bit < 8; bit++) {
            int[] decoded = decodeBitAtPos(buf, trackOffset, pos);
            value = ((value << 1) | decoded[0]) & 0xFF;
            pos = decoded[1];
        }

        posRef[0] = pos;
        return value;
    }

    public byte[] decodeTrackData(int driveIndex) {
        byte[] fdBuf;
        int szDskTrack;
        int szDskTrack39;
        int originalLen;
        VZDiskImage disk;

        if (driveIndex == 0) {
            fdBuf = fdBufD1;
            szDskTrack = dskTrackSizeD1;
            szDskTrack39 = dskTrackSize39D1;
            originalLen = originalDataLenD1;
            disk = diskD1;
        } else if (driveIndex == 1) {
            fdBuf = fdBufD2;
            szDskTrack = dskTrackSizeD2;
            szDskTrack39 = dskTrackSize39D2;
            originalLen = originalDataLenD2;
            disk = diskD2;
        } else {
            return null;
        }

        if (disk == null) {
            return null;
        }

        byte[] output = new byte[originalLen];

        for (int t = 0; t < 40; t++) {
            int trackOffset = t * FD_TRACK_LEN;
            int szDskT = (t == 39) ? szDskTrack39 : szDskTrack;
            int dstOffset = t * szDskTrack;

            int[] posRef = {200};

            for (int byteIdx = 0; byteIdx < szDskT; byteIdx++) {
                int decoded = decodeByteAtPos(fdBuf, trackOffset, posRef);
                int outIdx = dstOffset + byteIdx;
                if (outIdx < output.length) {
                    output[outIdx] = (byte) decoded;
                }
            }
        }

        return output;
    }

    private void verifyEncoding(
            int driveIndex,
            byte[] originalData,
            byte[] encodedBuf,
            int szDskTrack,
            int szDskTrack39) {
        int totalErrors = 0;
        int firstErrorTrack = -1;
        int firstErrorByte = -1;
        int firstExpected = -1;
        int firstGot = -1;

        for (int t = 0; t < 40; t++) {
            int trackOffset = t * FD_TRACK_LEN;
            int szDskT = (t == 39) ? szDskTrack39 : szDskTrack;
            int srcOffset = t * szDskTrack;
            int[] posRef = {200};

            for (int byteIdx = 0; byteIdx < szDskT; byteIdx++) {
                int decoded = decodeByteAtPos(encodedBuf, trackOffset, posRef);
                int origIdx = srcOffset + byteIdx;
                if (origIdx < originalData.length) {
                    int expected = originalData[origIdx] & 0xFF;
                    if (decoded != expected) {
                        totalErrors++;
                        if (firstErrorTrack < 0) {
                            firstErrorTrack = t;
                            firstErrorByte = byteIdx;
                            firstExpected = expected;
                            firstGot = decoded;
                        }
                    }
                }
            }
        }

        if (totalErrors == 0) {
            System.out.println(
                    "VZFloppyController: Round-trip PASSED for drive "
                            + driveIndex
                            + " ("
                            + originalData.length
                            + " bytes)");
        } else {
            System.out.println(
                    "VZFloppyController: Round-trip FAILED for drive "
                            + driveIndex
                            + " - "
                            + totalErrors
                            + " errors, first track="
                            + firstErrorTrack
                            + " byte="
                            + firstErrorByte
                            + " expected=0x"
                            + Integer.toHexString(firstExpected)
                            + " got=0x"
                            + Integer.toHexString(firstGot));
        }
    }

    // ========== I/O Port Handling ==========
    @Override
    public int readPort(int port) {
        if (driveCount == 0) return 0xff;
        int p = port & 0xFF;

        switch (p) {
            case PORT_DATA:
                return fdcIoData();

            case PORT_POLL:
                return fdcIoPoll();

            case PORT_WP:
                return 0x00;

            default:
                return 0xFF;
        }
    }

    @Override
    public void writePort(int port, int value) {
        if (driveCount == 0) return;
        if (driveCount < 2) value &= 0x7f;
        int p = port & 0xFF;
        value &= 0xFF;

        switch (p) {
            case PORT_CT:
                fdcIoCt(value);
                break;

            default:
                break;
        }
    }

    // ========== Control Latch ==========
    private void fdcIoCt(int ct) {
        seekPhase(ct);

        long pos = fdPos;
        if (pos >= FD_TRACK_LEN) {
            pos -= FD_TRACK_LEN;
        }

        // Pending write aus dem vorherigen Zustand verarbeiten
        if ((fdCtLatch & 0x40) == 0) {
            int dat = ((fdCtLatch & 0x20) != 0) ? 1 : 0;

            long lastPos = fdLastPos;
            long c;
            if (pos < lastPos) {
                c = pos + FD_TRACK_LEN - lastPos;
            } else {
                c = pos - lastPos;
            }

            if ((fdCtLatch & 0x10) != 0 && c > 0) {
                int trackOffset = (fdTrackD1 / 2) * FD_TRACK_LEN;
                long idx = lastPos;
                long remaining = c;
                while (remaining > 0) {
                    int absIdx = trackOffset + (int) idx;
                    if (absIdx >= 0 && absIdx < fdBufD1.length) {
                        fdBufD1[absIdx] = (byte) dat;
                    }
                    idx++;
                    if (idx >= FD_TRACK_LEN) {
                        idx -= FD_TRACK_LEN;
                    }
                    remaining--;
                }
                diskD1Modified = true;
                d1PendingSave = true;
                lastWriteCycleD1 = totalCycles;
                writeCountD1++;
            }

            if ((fdCtLatch & 0x80) != 0 && c > 0) {
                int trackOffset = (fdTrackD2 / 2) * FD_TRACK_LEN;
                long idx = lastPos;
                long remaining = c;
                while (remaining > 0) {
                    int absIdx = trackOffset + (int) idx;
                    if (absIdx >= 0 && absIdx < fdBufD2.length) {
                        fdBufD2[absIdx] = (byte) dat;
                    }
                    idx++;
                    if (idx >= FD_TRACK_LEN) {
                        idx -= FD_TRACK_LEN;
                    }
                    remaining--;
                }
                diskD2Modified = true;
                d2PendingSave = true;
                lastWriteCycleD2 = totalCycles;
                writeCountD2++;
            }
        }

        boolean wasWriting = (fdCtLatch & 0x40) == 0;
        boolean nowWriting = (ct & 0x40) == 0;

        if (!wasWriting && nowWriting) {
            if ((ct & 0x10) != 0) {
                System.out.println(
                        "VZFloppyController: WRITE GATE OPENED drive 0, track=" + (fdTrackD1 / 2));
            }
            if ((ct & 0x80) != 0) {
                System.out.println(
                        "VZFloppyController: WRITE GATE OPENED drive 1, track=" + (fdTrackD2 / 2));
            }
        }

        if (wasWriting && !nowWriting) {
            if ((fdCtLatch & 0x10) != 0) {
                d1PendingSave = true;
                lastWriteCycleD1 = totalCycles;
                System.out.println(
                        "VZFloppyController: WRITE GATE CLOSED drive 0, track="
                                + (fdTrackD1 / 2)
                                + ", writeOps="
                                + writeCountD1);
            }
            if ((fdCtLatch & 0x80) != 0) {
                d2PendingSave = true;
                lastWriteCycleD2 = totalCycles;
                System.out.println(
                        "VZFloppyController: WRITE GATE CLOSED drive 1, track="
                                + (fdTrackD2 / 2)
                                + ", writeOps="
                                + writeCountD2);
            }
        }

        fdCtLatch = ct;
        fdLastPos = pos;

        updateDriveActiveState();
    }

    private void updateDriveActiveState() {
        boolean newDrive1Active = (fdCtLatch & 0x10) != 0;
        boolean newDrive2Active = (fdCtLatch & 0x80) != 0;

        if (newDrive1Active != drive1Active) {
            drive1Active = newDrive1Active;
            drives[0].setActive(drive1Active);
            if (traceCount < MAX_TRACE) {
                System.out.println(
                        "VZFloppyController: Drive 0 " + (drive1Active ? "ACTIVE" : "INACTIVE"));
            }
        }

        if (newDrive2Active != drive2Active) {
            drive2Active = newDrive2Active;
            drives[1].setActive(drive2Active);
            if (traceCount < MAX_TRACE) {
                System.out.println(
                        "VZFloppyController: Drive 1 " + (drive2Active ? "ACTIVE" : "INACTIVE"));
            }
        }

        if (drive1Active || drive2Active) {
            Samples.MOTOR3.loop2();
        } else {
            Samples.MOTOR3.stop();
        }
    }

    // ========== Stepper Phase Handling ==========
    private int seekPhaseMask(int ct) {
        if ((ct & 0x05) == 0x05) {
            ct &= 0xFA;
        }
        if ((ct & 0x0A) == 0x0A) {
            ct &= 0xF5;
        }
        return ct;
    }

    public String[] getTracks() {
        String[] t = new String[2];
        t[0] = "" + (fdTrackD1 >> 1);
        t[1] = "" + (fdTrackD2 >> 1);
        if (t[0].length() < 2) {
            t[0] = "0" + t[0];
        }
        if (t[1].length() < 2) {
            t[1] = "0" + t[1];
        }
        return t;
    }

    private static final int DSK_SECTOR_SIZE = 154;
    private static final int DSK_SECTORS_PER_TRACK = 16;
    private static final int TRACK_DATA_START = 200;
    private static final int ENCODED_BYTE_LEN = 8 * BIT_CELL; // 8 * 115 = 920

    protected int lastD1Sector = -1;
    protected int lastD2Sector = -1;

    public String[] getSectors() {
        String[] s = new String[2];
        getCurrentSectorForDrive(0);
        getCurrentSectorForDrive(1);
        s[0] = formatSector(lastD1Sector);
        s[1] = formatSector(lastD2Sector);
        return s;
    }

    private int getCurrentSectorForDrive(int driveIndex) {
        VZDiskImage disk;
        int track;
        int trackSize;

        switch (driveIndex) {
            case 0:
                disk = diskD1;
                track = fdTrackD1 >> 1;
                trackSize = (track == 39) ? dskTrackSize39D1 : dskTrackSizeD1;
                break;
            case 1:
                disk = diskD2;
                track = fdTrackD2 >> 1;
                trackSize = (track == 39) ? dskTrackSize39D2 : dskTrackSizeD2;
                break;
            default:
                return -1;
        }

        if (disk == null) {
            return -1;
        }

        int pos = (int) (fdPos % FD_TRACK_LEN);
        int rel = pos - TRACK_DATA_START;

        // Vor dem eigentlichen Trackdatenbereich
        if (rel < 0) {
            return -1;
        }

        int rawByteIndex = rel / ENCODED_BYTE_LEN;

        // Nur echte 16 Sektoren zählen, Rest ist Gap/Überhang
        int usableBytes = Math.min(trackSize, DSK_SECTOR_SIZE * DSK_SECTORS_PER_TRACK);

        if (rawByteIndex < 0 || rawByteIndex >= usableBytes) {
            return -1;
        }

        int sector = rawByteIndex / DSK_SECTOR_SIZE;

        if (driveIndex == 0 && drives[0].isActive()) {
            lastD1Sector = sector;
        }
        if (driveIndex == 1 && drives[1].isActive()) {
            lastD2Sector = sector;
        }

        // Ergebnis: 0..15
        return sector;
    }

    private String formatSector(int sector) {
        if (sector < 0) {
            return "--";
        }

        if (sector < 10) {
            return "0" + sector;
        }

        return "" + sector;
    }

    public Drive[] getDrives() {
        return drives;
    }

    private void seekPhase(int ct) {
        int masked = seekPhaseMask(ct);
        int lastMasked = seekPhaseMask(fdCtLatch);

        int maskedPhases = masked & 0x0F;
        int lastPhases = lastMasked & 0x0F;

        if ((maskedPhases == 0x01 && (lastPhases & 0x02) != 0)
                || (maskedPhases == 0x02 && (lastPhases & 0x04) != 0)
                || (maskedPhases == 0x04 && (lastPhases & 0x08) != 0)
                || (maskedPhases == 0x08 && (lastPhases & 0x01) != 0)) {

            if ((ct & 0x10) != 0 && fdTrackD1 > 0) {
                fdTrackD1--;
                if (traceCount < MAX_TRACE) {
                    System.out.println(
                            "FDC: Drive1 step OUT, half-track="
                                    + fdTrackD1
                                    + " (track="
                                    + (fdTrackD1 / 2)
                                    + ")");
                    traceCount++;
                }
            }
            if ((ct & 0x80) != 0 && fdTrackD2 > 0) {
                fdTrackD2--;
            }
            Samples.TRACK4DOWN.play();
        }

        if ((maskedPhases == 0x01 && (lastPhases & 0x08) != 0)
                || (maskedPhases == 0x02 && (lastPhases & 0x01) != 0)
                || (maskedPhases == 0x04 && (lastPhases & 0x02) != 0)
                || (maskedPhases == 0x08 && (lastPhases & 0x04) != 0)) {

            if ((ct & 0x10) != 0 && fdTrackD1 < 79) {
                fdTrackD1++;
                if (traceCount < MAX_TRACE) {
                    System.out.println(
                            "FDC: Drive1 step IN, half-track="
                                    + fdTrackD1
                                    + " (track="
                                    + (fdTrackD1 / 2)
                                    + ")");
                    traceCount++;
                }
            }
            if ((ct & 0x80) != 0 && fdTrackD2 < 79) {
                fdTrackD2++;
            }
            Samples.TRACK4UP.play();
        }
    }

    // ========== Poll Status / Data ==========
    private int fdcIoPoll() {
        fdPolling();
        return fdcPollQ ? 0x80 : 0x00;
    }

    private int fdcIoData() {
        fdPolling();

        fdcDatLatch = (fdcDatLatch << 1) & 0xFF;
        if (!fdcPollQ) {
            fdcDatLatch |= 1;
        }

        fdcPollQ = false;

        return fdcDatLatch & 0xFF;
    }

    private void fdPolling() {
        byte[] fdBuf;

        if ((fdCtLatch & 0x10) != 0) {
            fdBuf = fdBufD1;
        } else if ((fdCtLatch & 0x80) != 0) {
            fdBuf = fdBufD2;
        } else {
            fdBuf = null;
        }

        long pos = fdPos;
        if (pos >= FD_TRACK_LEN) {
            pos -= FD_TRACK_LEN;
        }

        long c;
        if (pos >= fdPollPos) {
            c = pos - fdPollPos;
        } else {
            c = pos + FD_TRACK_LEN - fdPollPos;
        }

        byte[] p = null;
        int trackOffset = 0;
        if (fdBuf != null) {
            if (fdBuf == fdBufD1) {
                trackOffset = (fdTrackD1 / 2) * FD_TRACK_LEN;
            } else {
                trackOffset = (fdTrackD2 / 2) * FD_TRACK_LEN;
            }
            p = fdBuf;
        }

        long idx = fdPollPos;
        int dat = 0;

        while (c > 0) {
            if (p != null) {
                int absIdx = trackOffset + (int) idx;
                if (absIdx >= 0 && absIdx < p.length) {
                    dat = p[absIdx] & 0xFF;
                } else {
                    dat = 0;
                }
            }

            if (fdcPollDat != dat) {
                fdcPollDat = dat;
                fdcPollQ = !fdcPollQ;
            }

            idx++;
            if (idx >= FD_TRACK_LEN) {
                idx -= FD_TRACK_LEN;
            }
            c--;
        }

        fdPollPos = pos;
    }

    // ========== Cycle Emulation ==========
    public void emulateCycle() {
        fdPos++;
        if (fdPos >= FD_TRACK_LEN) {
            fdPos -= FD_TRACK_LEN;
        }
        totalCycles++;
    }

    // ========== Status / Debug Methods ==========
    public int getCurrentTrack() {
        if ((fdCtLatch & 0x10) != 0) {
            return fdTrackD1 / 2;
        }
        if ((fdCtLatch & 0x80) != 0) {
            return fdTrackD2 / 2;
        }
        return -1;
    }

    public int getSelectedDriveIndex() {
        if ((fdCtLatch & 0x10) != 0) {
            return 0;
        }
        if ((fdCtLatch & 0x80) != 0) {
            return 1;
        }
        return -1;
    }

    public boolean isMotorOn() {
        return drive1Active || drive2Active;
    }

    public int getStreamPosition() {
        return (int) (fdPos % FD_TRACK_LEN);
    }

    public boolean isDrqReady() {
        return fdcPollQ;
    }

    public int getTotalBytesRead() {
        return 0;
    }

    public int getHalfTrackD1() {
        return fdTrackD1;
    }

    public int getHalfTrackD2() {
        return fdTrackD2;
    }
}
