/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Apple II Disk II Controller Emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iie;

import jemu.core.*;
import jemu.core.device.*;
import jemu.core.device.storage.floppy.*;
import java.io.*;

/**
 * Apple II Disk II Controller Emulation.
 *
 * @author Markus
 */
public class DiskII extends Device implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    protected static final int NUM_DRIVES = 2;
    protected static final int MAX_HALF_TRACKS = 70;

    protected Drive[] drives = new Drive[NUM_DRIVES];
    protected int[] halfTrack;
    protected int[] trackIndex;
    protected boolean[] readMode;
    protected byte[][] currentTrackData;
    private int driveCount = 2;

    public void setDriveCount(int n) {
        driveCount = n;
        reset();
    }

    protected int currentDrive;
    protected boolean motorOn;

    // Track last half-track for sound direction detection
    protected int[] lastHalfTrack;

    public DiskII() {
        super("Apple II Disk II Controller");

        halfTrack = new int[NUM_DRIVES];
        trackIndex = new int[NUM_DRIVES];
        readMode = new boolean[NUM_DRIVES];
        currentTrackData = new byte[NUM_DRIVES][];
        lastHalfTrack = new int[NUM_DRIVES];

        for (int i = 0; i < NUM_DRIVES; i++) {
            drives[i] = new Drive(1);
        }

        reset();
    }

    public void setDrive(int index, Drive drive) {
        if (index >= 0 && index < NUM_DRIVES) {
            drives[index] = drive;
        }
    }

    public Drive getDrive(int index) {
        return (index >= 0 && index < NUM_DRIVES) ? drives[index] : null;
    }

    public void loadDisk(int driveIndex, String filename) throws Exception {
        if (driveIndex < 0 || driveIndex >= NUM_DRIVES) {
            throw new IllegalArgumentException("Invalid drive: " + driveIndex);
        }

        File file = new File(filename);
        if (!file.exists()) {
            throw new FileNotFoundException("Disk not found: " + filename);
        }

        byte[] data = new byte[(int) file.length()];
        FileInputStream fis = new FileInputStream(file);
        try {
            int total = 0;
            while (total < data.length) {
                int read = fis.read(data, total, data.length - total);
                if (read < 0) break;
                total += read;
            }
        } finally {
            fis.close();
        }

        System.out.println("Loading Apple disk: " + filename);
        AppleDiscImage image = new AppleDiscImage(filename, data);
        drives[driveIndex].setDisc(Drive.HEAD_0, image);

        halfTrack[driveIndex] = 0;
        trackIndex[driveIndex] = 0;
        lastHalfTrack[driveIndex] = 0;
        updateTrackPointer(driveIndex);

        System.out.println("  Loaded in drive " + (driveIndex + 1));
    }

    public void ejectDisk(int driveIndex) {
        if (driveIndex < 0 || driveIndex >= NUM_DRIVES) return;

        drives[driveIndex].setDisc(Drive.BOTH_HEADS, null);
        currentTrackData[driveIndex] = null;
        System.out.println("Disk ejected from drive " + (driveIndex + 1));
    }

    @Override
    public void reset() {
        // Stop all sounds
        stopAllSounds();

        currentDrive = 0;
        motorOn = false;

        for (int d = 0; d < NUM_DRIVES; d++) {
            halfTrack[d] = 0;
            trackIndex[d] = 0;
            readMode[d] = true;
            lastHalfTrack[d] = 0;
            drives[d].setActive(false);
        }
    }

    /** Stop all disk-related sounds. */
    protected void stopAllSounds() {
        Samples.MOTOR.stop();
        Samples.SEEK.stop();
        Samples.SEEKBACK.stop();
        Samples.TRACK.stop();
    }

    public int readRegister(int address) {
        boardRegisters.transfer(1);
        return doIO(address, -1);
    }

    public void writeRegister(int address, int value) {
        boardRegisters.transfer(-1);
        doIO(address, value);
    }

    protected int doIO(int address, int value) {
        if (driveCount == 0) return 0xff;
        int reg = address & 15;
        if (reg == 11 && driveCount < 2) {
            drives[currentDrive].setActive(false);
            currentDrive = 1;
            return 0xff;
        }
        if (currentDrive >= driveCount && reg != 10) return 0xff;
        switch (address & 0x0F) {
            case 0x0:
            case 0x2:
            case 0x4:
            case 0x6:
                // Phase off - stop seek sounds if head stopped moving
                stopSeekSounds();
                break;

            case 0x1:
            case 0x3:
            case 0x5:
            case 0x7:
                handlePhaseOn(address);
                break;

            case 0x8:
                // Motor off
                if (motorOn) {
                    motorOn = false;
                    drives[currentDrive].setActive(false);
                    Samples.MOTOR.stop();
                }
                break;

            case 0x9:
                // Motor on
                if (!motorOn) {
                    motorOn = true;
                    drives[currentDrive].setActive(true);
                    Samples.MOTOR.loop2();
                }
                break;

            case 0xA:
                // Select drive 1
                if (currentDrive != 0) {
                    drives[currentDrive].setActive(false);
                    currentDrive = 0;
                    if (motorOn) {
                        drives[0].setActive(true);
                    }
                    updateTrackPointer(0);
                }
                break;

            case 0xB:
                // Select drive 2
                if (currentDrive != 1) {
                    drives[currentDrive].setActive(false);
                    currentDrive = 1;
                    if (motorOn) {
                        drives[1].setActive(true);
                    }
                    updateTrackPointer(1);
                }
                break;

            case 0xC:
                if (readMode[currentDrive]) {
                    return readLatch();
                }
                break;

            case 0xD:
                if (value >= 0
                        && !readMode[currentDrive]
                        && !drives[currentDrive].isWriteProtected()) {
                    writeLatch(value);
                }
                return drives[currentDrive].isWriteProtected() ? 0x80 : 0x00;

            case 0xE:
                readMode[currentDrive] = true;
                return drives[currentDrive].isWriteProtected() ? 0x80 : 0x00;

            case 0xF:
                readMode[currentDrive] = false;
                break;
        }

        return noise();
    }

    /** Stop seek sounds (called when phase is turned off). */
    protected void stopSeekSounds() {
        Samples.SEEK.stop();
        Samples.SEEKBACK.stop();
    }

    protected void handlePhaseOn(int address) {
        int phase = (address >> 1) & 3;
        int current = halfTrack[currentDrive];
        int newHT = current;

        if (phase == ((current - 1) & 3)) {
            if (newHT > 0) newHT--;
        } else if (phase == ((current + 1) & 3)) {
            if (newHT < MAX_HALF_TRACKS - 1) newHT++;
        }

        // Check if head actually moved
        if (newHT != current) {
            halfTrack[currentDrive] = newHT;
            drives[currentDrive].setCylinder(newHT >> 1);
            updateTrackPointer(currentDrive);

            // Play appropriate seek sound based on direction
            if (newHT > lastHalfTrack[currentDrive]) {
                // Moving towards higher tracks (inward)
                Samples.SEEKBACK.stop();
                Samples.SEEK.loop2();
            } else {
                // Moving towards track 0 (outward)
                Samples.SEEK.stop();
                Samples.SEEKBACK.loop2();
            }

            // Play track arrival sound when landing on whole track
            if ((newHT & 1) == 0) {
                Samples.TRACK.play();
            }

            lastHalfTrack[currentDrive] = newHT;
        }
    }

    protected void updateTrackPointer(int driveIndex) {
        int ht = halfTrack[driveIndex];

        if ((ht & 1) == 0) {
            int wholeTrack = ht >> 1;
            DiscImage disc = drives[driveIndex].getDisc(Drive.HEAD_0);
            if (disc instanceof AppleDiscImage) {
                currentTrackData[driveIndex] = ((AppleDiscImage) disc).getTrackData(wholeTrack);
            } else {
                currentTrackData[driveIndex] = null;
            }
        } else {
            currentTrackData[driveIndex] = null;
        }
    }

    protected int readLatch() {
        byte[] td = currentTrackData[currentDrive];
        if (td != null) {
            trackIndex[currentDrive] = (trackIndex[currentDrive] + 1) % td.length;
            return td[trackIndex[currentDrive]] & 0xFF;
        }
        return noise() | 0x80;
    }

    protected void writeLatch(int value) {
        byte[] td = currentTrackData[currentDrive];
        if (td != null) {
            trackIndex[currentDrive] = (trackIndex[currentDrive] + 1) % td.length;
            td[trackIndex[currentDrive]] = (byte) value;
        }
    }

    protected int noise() {
        return (int) (Math.random() * 256) | 0x80;
    }

    // ==================== Status Methods ====================

    public boolean isDiskLoaded(int drive) {
        return drive >= 0 && drive < NUM_DRIVES && drives[drive].getDisc(Drive.HEAD_0) != null;
    }

    public String getDiskFilename(int drive) {
        if (drive < 0 || drive >= NUM_DRIVES) return null;
        DiscImage disc = drives[drive].getDisc(Drive.HEAD_0);
        return disc != null ? disc.getName() : null;
    }

    public boolean isMotorOn() {
        return motorOn;
    }

    public int getCurrentDrive() {
        return currentDrive;
    }

    public boolean isDriveActive(int driveIndex) {
        if (driveIndex < 0 || driveIndex >= NUM_DRIVES) return false;
        return drives[driveIndex].isActive();
    }

    public int getCurrentTrack(int drive) {
        if (drive < 0 || drive >= NUM_DRIVES) return 0;
        int ht = halfTrack[drive];
        return (ht & 1) == 0 ? ht >> 1 : -1;
    }

    public float getCurrentTrackFloat(int drive) {
        if (drive < 0 || drive >= NUM_DRIVES) return 0;
        return halfTrack[drive] / 2.0f;
    }

    public boolean isReadMode(int drive) {
        return drive >= 0 && drive < NUM_DRIVES && readMode[drive];
    }

    public boolean isWriteProtected(int drive) {
        return drive >= 0 && drive < NUM_DRIVES && drives[drive].isWriteProtected();
    }

    public void setWriteProtected(int drive, boolean protect) {
        if (drive >= 0 && drive < NUM_DRIVES) {
            drives[drive].setWriteProtected(protect);
        }
    }

    public String getStatusString() {
        StringBuilder sb = new StringBuilder();
        sb.append("Disk II: Drive ").append(currentDrive + 1);
        sb.append(motorOn ? " [ON]" : " [OFF]");
        sb.append(" T").append(String.format("%.1f", getCurrentTrackFloat(currentDrive)));
        sb.append(readMode[currentDrive] ? " R" : " W");

        for (int d = 0; d < NUM_DRIVES; d++) {
            sb.append(" | D").append(d + 1).append(":");
            if (isDiskLoaded(d)) {
                String name = getDiskFilename(d);
                if (name != null) {
                    int sep = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
                    if (sep >= 0) name = name.substring(sep + 1);
                }
                sb.append(name);
                if (isWriteProtected(d)) sb.append(" [WP]");
            } else {
                sb.append("empty");
            }
        }

        return sb.toString();
    }
}
