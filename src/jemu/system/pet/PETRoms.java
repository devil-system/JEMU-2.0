/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the PET Roms hardware component for Commodore PET.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** PET ROM Management */
public class PETRoms {

    public static class RomEntry {
        public String filename;
        public int address;

        public RomEntry(String filename, int address) {
            this.filename = filename;
            this.address = address;
        }
    }

    public static class RomSet {
        public String name;
        public List<RomEntry> roms;

        public RomSet(String name) {
            this.name = name;
            this.roms = new ArrayList<>();
        }

        public void addRom(String filename, int address) {
            roms.add(new RomEntry(filename, address));
        }
    }

    private static Map<Integer, RomSet> romSets = new HashMap<>();

    static {
        // ROM Version 1 (BASIC 1)
        RomSet v1 = new RomSet("BASIC 1");
        v1.addRom("901439-09", 0xC000);
        v1.addRom("901439-05", 0xC800);
        v1.addRom("901439-02", 0xD000);
        v1.addRom("901439-06", 0xD800);
        v1.addRom("901439-03", 0xE000);
        v1.addRom("901439-04", 0xF000);
        v1.addRom("901439-07", 0xF800);
        romSets.put(1, v1);

        // ROM Version 2 (BASIC 2)
        RomSet v2 = new RomSet("BASIC 2");
        v2.addRom("901465-01", 0xC000);
        v2.addRom("901465-02", 0xD000);
        v2.addRom("901447-24", 0xE000);
        v2.addRom("901465-03", 0xF000);
        romSets.put(2, v2);

        // ROM Version 4 (BASIC 4)
        RomSet v4 = new RomSet("BASIC 4");
        v4.addRom("901465-23", 0xB000);
        v4.addRom("901465-20", 0xC000);
        v4.addRom("901465-21", 0xD000);
        v4.addRom("901447-29", 0xE000);
        v4.addRom("901465-22", 0xF000);
        romSets.put(4, v4);
    }

    public static RomSet getRomSet(int version) {
        return romSets.get(version);
    }

    public static String[] getAvailableVersions() {
        return new String[] {"BASIC 1", "BASIC 2", "BASIC 4"};
    }

    public static int[] getVersionNumbers() {
        return new int[] {1, 2, 4};
    }
}
