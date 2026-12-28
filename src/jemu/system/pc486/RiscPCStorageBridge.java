/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Reuses JEMU's ATA/ATAPI engines behind the Risc PC SuperIO bus.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.io.*;
import java.nio.file.*;
import jemu.core.device.storage.floppy.Drive;

/** Reuses JEMU's ATA/ATAPI engines behind the Risc PC SuperIO bus. */
public final class RiscPCStorageBridge implements AutoCloseable {
    private final PC486IDE disk = new PC486IDE(0);
    private final PC486CDRom cd = new PC486CDRom(1);
    private int selected, traceCount, packetWord;
    private boolean packet;
    private final byte[] cdb = new byte[12];
    private final java.util.function.Consumer<Boolean> irq;
    private String diskPath, cdPath;

    private static final class Activity extends Drive {
        private final boolean optical;

        Activity(boolean cd) {
            super(1);
            optical = cd;
            name = cd ? "CD" : "HD0";
        }

        public boolean isHardDisk() {
            return !optical;
        }

        public boolean isCDROM() {
            return optical;
        }
    }

    public final Drive hddLED = new Activity(false), cdLED = new Activity(true);

    public RiscPCStorageBridge(java.util.function.Consumer<Boolean> sink) {
        irq = sink;
        disk.setIRQSink(this::update);
        cd.setIRQSink(this::update);
        disk.setActivityDrive(hddLED);
        cd.setActivityDrive(cdLED);
    }

    private void update() {
        irq.accept(disk.isIRQAsserted() || cd.isIRQAsserted());
    }

    public void tick() {
        disk.advanceCycles(1);
        cd.cycle();
    }

    public void reset() {
        selected = 0;
        disk.reset();
        cd.reset();
        update();
    }

    public int read(int port, boolean word) {
        return selected == 0
                ? (word ? disk.readPortWord(port) : disk.readPort(port))
                : (word ? cd.readPortWord(port) : cd.readPort(port));
    }

    public void write(int port, int value, boolean word) {
        if (Boolean.getBoolean("jemu.riscpc.traceStorage") && traceCount++ < 250)
            System.out.printf("ATA W %03x=%04x selected=%d%n", port, value, selected);
        if (selected == 1 && port == 0x1f7 && (value & 255) == 0xa0) {
            packet = true;
            packetWord = 0;
        } else if (selected == 1 && port == 0x1f0 && packet) {
            cdb[packetWord * 2] = (byte) value;
            cdb[packetWord * 2 + 1] = (byte) (value >>> 8);
            if (++packetWord == 6) {
                packet = false;
                if (Boolean.getBoolean("jemu.riscpc.traceStorage"))
                    System.out.println("ATAPI CDB " + java.util.Arrays.toString(cdb));
            }
        }
        if (port == 0x1f6 || port == 0x3f6) {
            if (port == 0x1f6) selected = (value >>> 4) & 1;
            disk.writePort(port, value);
            cd.writePort(port, value);
        } else if (selected == 0) {
            if (word) disk.writePortWord(port, value);
            else disk.writePort(port, value);
        } else {
            if (word) cd.writePortWord(port, value);
            else cd.writePort(port, value);
        }
        update();
    }

    public boolean hasDisk() {
        return diskPath != null;
    }

    public String diskPath() {
        return diskPath;
    }

    public String cdPath() {
        return cdPath;
    }
    /**
     * Keep writes in a separate working copy so A3000 and Risc PC never share an open writable
     * image.
     */
    public void mountDisk(String name) throws IOException {
        Path source = Paths.get(name).toAbsolutePath().normalize();
        long length = Files.size(source);
        if (length < 2 * 1024 * 1024 || length % 512 != 0)
            throw new IOException("IDE HDD must be a raw image >=2 MB, aligned to 512 bytes");
        Path folder =
                Paths.get(
                        "system/riscpc/state/hdd",
                        Integer.toHexString(source.toString().hashCode()));
        Files.createDirectories(folder);
        Path copy = folder.resolve(source.getFileName().toString());
        if (!Files.exists(copy)) {
            Path temp = Files.createTempFile(folder, "import-", ".tmp");
            try {
                Files.copy(source, temp, StandardCopyOption.REPLACE_EXISTING);
                Path cow = Paths.get(source.toString() + ".jemu-cow");
                if (Files.exists(cow))
                    try (RandomAccessFile overlay = new RandomAccessFile(cow.toFile(), "r");
                            RandomAccessFile out = new RandomAccessFile(temp.toFile(), "rw")) {
                        if (overlay.readInt() != 0x4a484431 || overlay.readLong() != length)
                            throw new IOException("HDD overlay does not match source");
                        byte[] sector = new byte[256];
                        while (overlay.getFilePointer() < overlay.length()) {
                            long n = overlay.readLong();
                            overlay.readFully(sector);
                            if (n < 0 || n > (length - 256) / 256)
                                throw new IOException("Invalid HDD overlay sector");
                            out.seek(n * 256);
                            out.write(sector);
                        }
                    }
                Files.move(temp, copy);
            } finally {
                Files.deleteIfExists(temp);
            }
        }
        disk.loadImage(copy.toFile(), copy.toString());
        try (RandomAccessFile f = new RandomAccessFile(copy.toFile(), "r")) {
            f.seek(0xdc0);
            int shift = f.readUnsignedByte(),
                    sectors = f.readUnsignedByte(),
                    heads = f.readUnsignedByte();
            if (shift == 9 && sectors > 0 && sectors <= 63 && heads > 0 && heads <= 16)
                disk.setNativeGeometry(heads, sectors);
        }
        diskPath = copy.toAbsolutePath().toString();
        reset();
    }

    public void ejectDisk() {
        disk.closeImage();
        diskPath = null;
        update();
    }

    public void mountCD(String name) throws IOException {
        File file = new File(name);
        if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".cue")) cd.loadCue(file, name);
        else cd.loadIso(file, name);
        cdPath = file.getAbsolutePath();
    }

    public void ejectCD() {
        cd.closeImage();
        cdPath = null;
        update();
    }

    public void close() {
        ejectDisk();
        ejectCD();
    }
}
