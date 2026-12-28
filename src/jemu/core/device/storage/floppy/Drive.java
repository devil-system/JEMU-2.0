/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulated single Disc Drive.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.storage.floppy;

import jemu.core.device.*;

/** Emulated single Disc Drive */
public class Drive extends Device {

    public static final int HEAD_0 = 1;
    public static final int HEAD_1 = 2;
    public static final int BOTH_HEADS = 3;

    protected boolean ready = true;
    protected boolean active = false;
    protected boolean writeProtected = false;
    protected int cylinder = 0;
    protected int head = 0; // 0 oder 1 (aktuell ausgewählte Seite)
    protected int sector = -1;
    protected int sides = 1;
    protected DiscImage[] discs = new DiscImage[2];

    protected DriveListener activeListener = null;

    protected boolean diskChanged = false;

    public Drive(int sides) {
        super(null);
        setSides(sides);
    }

    public void setSides(int sides) {
        this.sides = sides;
        name = (sides == 1 ? "Single" : "Double") + "-Sided Floppy Drive";
    }

    public boolean hasDiskChanged() {
        boolean changed = diskChanged;
        diskChanged = false;
        return changed;
    }

    private Runnable ejectListener;

    public void setEjectListener(Runnable listener) {
        ejectListener = listener;
    }

    public void removeDisc() {
        if (ejectListener != null) ejectListener.run();
        for (int i = 0; i < discs.length; i++) {
            discs[i] = null;
        }
        diskChanged = true;
    }

    /**
     * Set disc image for specified heads.
     *
     * @param heads HEAD_0=1, HEAD_1=2, or BOTH_HEADS=3
     * @param value DiscImage
     */
    public void setDisc(int heads, DiscImage value) {
        if ((heads & HEAD_0) != 0) {
            discs[0] = value;
        }
        if ((heads & HEAD_1) != 0) {
            discs[1] = value;
        }

        if (value != null) {
            System.out.println("Drive.setDisc(heads=" + heads + "): " + value.getName());
            System.out.println("  discs[0]=" + (discs[0] != null ? discs[0].getName() : "null"));
            System.out.println("  discs[1]=" + (discs[1] != null ? discs[1].getName() : "null"));
        }
        diskChanged = true;
    }

    /**
     * Get disc image by head flag (HEAD_0, HEAD_1, BOTH_HEADS). This is for legacy compatibility.
     */
    public DiscImage getDisc(int headFlag) {
        if (headFlag == BOTH_HEADS) {
            return discs[0] != null ? discs[0] : discs[1];
        }
        if (headFlag == HEAD_0) {
            return discs[0];
        }
        if (headFlag == HEAD_1) {
            return discs[1];
        }
        // If headFlag is 0 or 1 (direct index), handle that too
        if (headFlag == 0) {
            return discs[0];
        }
        if (headFlag == 1) {
            return discs[1];
        }
        return null;
    }

    /** Get disc for current head position (head ist 0 oder 1) */
    protected DiscImage getCurrentDisc() {
        // Wenn beide Seiten auf dieselbe Disc zeigen (BOTH_HEADS),
        // gib discs[0] zurück
        if (discs[0] != null) {
            return discs[0];
        }
        if (discs[1] != null) {
            return discs[1];
        }
        return null;
    }

    /** Check if drive is ready (has a disc inserted) */
    public boolean isReady() {
        DiscImage disc = getCurrentDisc();
        boolean hasDisc = disc != null;
        return ready && hasDisc;
    }

    public boolean isActive() {
        return active;
    }

    public boolean isHardDisk() {
        return false;
    }

    public boolean isWriteProtected() {
        DiscImage disc = getCurrentDisc();
        if (disc == null) {
            return true;
        }
        return writeProtected; // || disc.isWriteProtected();
    }

    public void setActiveListener(DriveListener value) {
        activeListener = value;
    }

    public void setActive(boolean value) {
        if (active != value) {
            active = value;
            if (activeListener != null) {
                activeListener.driveActiveChanged(this, active);
            }
        }
    }

    public void setCylinder(int value) {
        cylinder = Math.max(0, Math.min(value, 79));
    }

    public int getCylinder() {
        return cylinder;
    }

    /** Set current head/side (0 or 1) */
    public void setHead(int value) {
        head = value & 1; // Ensure 0 or 1
        if (sides == 1) {
            head = 0;
        }
    }

    public int getHead() {
        return head;
    }

    public int getSides() {
        return sides;
    }

    // ========== SECTOR ACCESS ==========
    public void resetSector() {
        sector = -1;
    }

    public int getSectorCount() {
        DiscImage disc = getCurrentDisc();
        if (disc == null) {
            return 0;
        }
        return disc.getSectorCount(cylinder, head);
    }

    public int[] getNextSectorID() {
        DiscImage disc = getCurrentDisc();
        if (disc == null) {
            return null;
        }
        int count = disc.getSectorCount(cylinder, head);
        if (count == 0) {
            return null;
        }
        sector = (sector + 1) % count;
        return disc.getSectorID(cylinder, head, sector);
    }

    /**
     * Read a sector from the disc.
     *
     * @param c Cylinder from sector ID
     * @param h Head from sector ID
     * @param r Sector number (1-based)
     * @param n Size code (2 = 512 bytes)
     * @return Sector data or null if not found
     */
    public byte[] getSector(int c, int h, int r, int n) {
        DiscImage disc = getCurrentDisc();
        if (disc == null) {
            System.out.println("Drive.getSector: no disc!");
            return null;
        }
        byte[] data = disc.readSector(cylinder, head, c, h, r, n);
        if (data == null) {
            System.out.println(
                    "Drive.getSector(C="
                            + c
                            + " H="
                            + h
                            + " R="
                            + r
                            + "): not found (cyl="
                            + cylinder
                            + " head="
                            + head
                            + ")");
        }
        return data;
    }

    /** Write a sector to the disc. */
    public void writeSector(int c, int h, int r, int n, byte[] data) {
        DiscImage disc = getCurrentDisc();
        if (disc != null) {
            disc.writeSector(cylinder, head, c, h, r, n, data);
        }
    }

    public void setWriteProtected(boolean value) {
        writeProtected = value;
    }

    /**
     * Step head by direction.
     *
     * @param dir +1 for step in (toward center), -1 for step out
     * @return true if at track 0
     */
    public boolean step(int dir) {
        cylinder += dir;
        if (cylinder < 0) {
            cylinder = 0;
        }
        if (cylinder > 79) {
            cylinder = 79;
        }
        return cylinder == 0;
    }

    /** Debug info */
    public String getInfo() {
        DiscImage disc = getCurrentDisc();
        return "Drive: cyl="
                + cylinder
                + " head="
                + head
                + " disc="
                + (disc != null ? disc.getName() : "none")
                + " ready="
                + isReady();
    }
}
