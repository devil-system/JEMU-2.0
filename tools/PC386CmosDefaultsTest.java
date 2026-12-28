/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks 386 CMOS defaults, migration and BIOS disk enumeration.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import jemu.ui.Settings;

public class PC386CmosDefaultsTest {
    static void check(boolean b, String m) {
        if (!b) throw new AssertionError(m);
    }

    static class PC extends PC486 {
        PC(String n) {
            super(n);
        }

        public void run() {}

        protected void syncProcessor(long a, long b) {}
    }

    static Object field(Object o, String n) throws Exception {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass())
            try {
                java.lang.reflect.Field f = c.getDeclaredField(n);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException e) {
            }
        throw new Exception(n);
    }

    public static void main(String[] args) throws Exception {
        PC486CMOS c = new PC486CMOS(33000000);
        c.configureAmi386();
        c.loadNvram(PC486CMOS.ami386Defaults());
        check(c.isChecksumValid(), "fresh AMI checksum");
        byte[] saved = c.getNvramSnapshot();
        saved[0x35] = 0x27;
        c.loadNvram(saved);
        check(c.getNvramSnapshot()[0x35] == 0x27, "keep existing setup");
        byte[] old = new byte[256];
        old[0x1b] = 0x55;
        old[0x1d] = 16;
        c.loadNvram(old);
        saved = c.getNvramSnapshot();
        check((saved[0x11] & 255) == 0xbb && saved[0x13] == 0x30, "repair old empty setup");
        check(saved[0x1b] == 0x55 && saved[0x1d] == 16, "retain disk geometry");
        check(c.isChecksumValid(), "repaired checksum");
        Settings.temporaryWrites(true);
        System.setProperty("jemu.pc486.configureHardware", "false");
        for (String name : new String[] {"PC38633", "PC48633"}) {
            PC p = new PC(name);
            try {
                p.initialise();
                p.setTimer(null);
                PC486Memory m = (PC486Memory) p.getMemory();
                PC486IDEChannel a = (PC486IDEChannel) field(p, "primaryIde"),
                        b = (PC486IDEChannel) field(p, "secondaryIde");
                byte[] first = new byte[1048576],
                        second = new byte[1048576],
                        slave = new byte[1048576];
                first[0] = 17;
                second[0] = 34;
                slave[0] = 51;
                a.loadImage(0, first, "primary");
                b.loadImage(0, second, "secondary");
                check(
                        m.getInt13HardDiskCount() == 2
                                && m.hasInt13HardDisk(0x81)
                                && !m.hasInt13HardDisk(0x82),
                        "both masters no BIOS hole");
                byte[] sector = new byte[512];
                check(
                        m.readInt13HardDiskSectors(0x81, 0, 1, sector, 0) && sector[0] == 34,
                        "81 reads secondary");
                sector[0] = 68;
                check(m.writeInt13HardDiskSectors(0x81, 1, 1, sector, 0), "81 writes secondary");
                check(
                        b.readHardDiskSectors(0, 1, 1, sector, 0) && sector[0] == 68,
                        "correct controller write");
                a.loadImage(1, slave, "slave");
                check(m.getInt13HardDiskCount() == 3, "three disks");
                check(
                        m.readInt13HardDiskSectors(0x81, 0, 1, sector, 0) && sector[0] == 51,
                        "slave before secondary");
                check(
                        m.readInt13HardDiskSectors(0x82, 0, 1, sector, 0) && sector[0] == 34,
                        "secondary BIOS82");
                a.loadImage(1, (byte[]) null, null);
                a.loadImage(0, (byte[]) null, null);
                check(m.getInt13HardDiskCount() == 1, "eject count");
                check(
                        m.readInt13HardDiskSectors(0x80, 0, 1, sector, 0) && sector[0] == 34,
                        "only secondary BIOS80");
            } finally {
                p.dispose();
            }
        }
        System.out.println(
                "PASS AMI CMOS defaults/migration and 386/486 contiguous disk read/write/eject enumeration");
        System.exit(0);
    }
}
