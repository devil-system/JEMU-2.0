/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Shared, drive-addressed disk insertion for menus and command-line startup.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.io.*;
import java.lang.reflect.*;
import jemu.core.device.Computer;
import jemu.core.device.storage.floppy.*;

/** Shared, drive-addressed disk insertion for menus and command-line startup. */
public final class FloppyMedia {
    private FloppyMedia() {}

    public static Drive[] drives(Computer c) {
        if (c == null) return new Drive[0];
        Drive[] drives = c.getFloppyDrives();
        if (drives == null) return new Drive[0];
        // PC's historical getFloppyDrives also exposes IDE/CD indicator slots.
        if (c instanceof jemu.system.pc486.PC486)
            return java.util.Arrays.copyOf(
                    drives, Math.min(drives.length, ((jemu.system.pc486.PC486) c).getDriveCount()));
        return drives;
    }

    private static String loader(Computer c) {
        for (String name : new String[] {"mountFloppy", "mountDisk"})
            try {
                c.getClass().getMethod(name, int.class, String.class);
                return name;
            } catch (NoSuchMethodException absent) {
            }
        return null;
    }

    public static boolean canMount(Computer c, int slot) {
        return c != null && (slot == 0 || loader(c) != null);
    }

    public static String label(Computer c, int slot) {
        if (c.getClass().getName().contains(".amiga.")) return "DF" + slot + ":";
        if (c instanceof jemu.system.cbm2.CBM2 || c instanceof jemu.system.pet.PET)
            return "Device 8, unit " + slot;
        if (c.getBrand().toLowerCase(java.util.Locale.ROOT).contains("commodore"))
            return "Device " + (8 + slot);
        if (c.getBrand().equalsIgnoreCase("Acorn")) return "Drive " + slot;
        return (char) ('A' + slot) + ":";
    }

    public static String filename(Drive drive) {
        if (drive instanceof C1541) {
            jemu.system.c64.D64DiscImage d = ((C1541) drive).getDisk();
            return d == null ? "" : d.getDiskName();
        }
        if (drive instanceof C1571) {
            jemu.system.c64.D64DiscImage d = ((C1571) drive).getDisk();
            return d == null ? "" : d.getDiskName();
        }
        DiscImage disk = drive.getDisc(Drive.HEAD_0);
        return disk == null ? "" : disk.getName();
    }

    public static void eject(Computer c, int slot) throws Exception {
        Drive[] drives = drives(c);
        if (slot < 0 || slot >= drives.length || drives[slot] == null)
            throw new IOException("Drive " + slot + " is not enabled");
        Drive drive = drives[slot];
        String path = filename(drive);
        c.ejectFloppyMedia(
                slot,
                path,
                () -> {
                    for (String name : new String[] {"ejectFloppy", "ejectDisk"})
                        try {
                            Method method = c.getClass().getMethod(name, int.class);
                            try {
                                method.invoke(c, slot);
                            } catch (InvocationTargetException error) {
                                Throwable cause = error.getCause();
                                if (cause instanceof Exception) throw (Exception) cause;
                                throw error;
                            }
                            return;
                        } catch (NoSuchMethodException absent) {
                        }
                    if (drive instanceof C1541) ((C1541) drive).ejectDisk();
                    else if (drive instanceof C1571) ((C1571) drive).ejectDisk();
                    else drive.removeDisc();
                });
    }

    public static void mount(Computer c, int slot, String path) throws Exception {
        Drive[] drives = drives(c);
        if (slot < 0 || slot >= drives.length || drives[slot] == null)
            throw new IOException("Drive " + slot + " is not enabled");
        String loader = loader(c);
        if (loader != null) c.loadMountedMedia(loader, slot, new File(path).getCanonicalPath());
        else if (slot == 0) c.loadFile(Computer.TYPE_DISC_IMAGE, new File(path).getCanonicalPath());
        else
            throw new IOException(
                    "Drive-addressed insertion is not yet available for " + c.getName());
    }
}
