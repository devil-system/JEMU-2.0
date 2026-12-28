/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Sector-addressable backing store for a raw PC hard-disk image.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * Sector-addressable backing store for a raw PC hard-disk image.
 *
 * <p>File-backed images are accessed in place, so writes persist without loading or rewriting the
 * complete image. A byte-array backing remains available for images which can only be obtained
 * through a resource stream.
 */
final class PC486RawHardDisk {

    private final File file;
    private final RandomAccessFile randomAccess;
    private final byte[] memory;
    private final boolean readOnly;
    private final long length;
    private boolean dirty;

    private PC486RawHardDisk(
            File file,
            RandomAccessFile randomAccess,
            byte[] memory,
            boolean readOnly,
            long length) {
        this.file = file;
        this.randomAccess = randomAccess;
        this.memory = memory;
        this.readOnly = readOnly;
        this.length = length;
    }

    static PC486RawHardDisk open(File file) throws IOException {
        if (file == null || !file.isFile()) {
            throw new IOException("Hard-disk image does not exist: " + file);
        }

        RandomAccessFile access;
        boolean readOnly = false;
        try {
            access = new RandomAccessFile(file, "rw");
        } catch (IOException writeFailure) {
            if (Boolean.getBoolean("jemu.pc486.ide.traceOpen")) {
                System.out.println(
                        "[IDE] Opening HDD image read-only: "
                                + file.getPath()
                                + " ("
                                + writeFailure
                                + ")");
            }
            access = new RandomAccessFile(file, "r");
            readOnly = true;
        }
        return new PC486RawHardDisk(file, access, null, readOnly, access.length());
    }

    static PC486RawHardDisk memory(byte[] data) {
        return data == null ? null : new PC486RawHardDisk(null, null, data, false, data.length);
    }

    /**
     * Oeffnet ein Image dateibasiert und legt es bei Bedarf mit den gegebenen Initialdaten an. Das
     * ist wichtig fuer HDD-Images, die von der UI zwar als byte[] geliefert werden, aber eigentlich
     * einen Dateinamen besitzen: ohne dateibasiertes Backing gehen FDISK/FORMAT-Aenderungen beim
     * Beenden verloren.
     */
    static PC486RawHardDisk openOrCreate(File file, byte[] initialData) throws IOException {
        if (file == null) {
            return memory(initialData);
        }

        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }

        if (!file.exists()) {
            RandomAccessFile create = new RandomAccessFile(file, "rw");
            try {
                if (initialData != null && initialData.length > 0) {
                    create.write(initialData);
                }
            } finally {
                create.close();
            }
        }

        return open(file);
    }

    synchronized boolean read(long offset, byte[] destination, int destinationOffset, int count) {
        if (!isRangeValid(offset, count)) {
            return false;
        }
        try {
            if (randomAccess != null) {
                randomAccess.seek(offset);
                randomAccess.readFully(destination, destinationOffset, count);
            } else {
                System.arraycopy(memory, (int) offset, destination, destinationOffset, count);
            }
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    synchronized boolean write(long offset, byte[] source, int sourceOffset, int count) {
        if (readOnly || !isRangeValid(offset, count)) {
            return false;
        }
        try {
            if (randomAccess != null) {
                randomAccess.seek(offset);
                randomAccess.write(source, sourceOffset, count);
                markDirty();
            } else {
                System.arraycopy(source, sourceOffset, memory, (int) offset, count);
            }
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    synchronized void flush() {
        if (randomAccess == null || readOnly || !dirty) {
            return;
        }
        try {
            randomAccess.getFD().sync();
            dirty = false;
        } catch (IOException ignored) {
        }
    }

    synchronized void close() {
        if (randomAccess != null) {
            try {
                flush();
                randomAccess.close();
            } catch (IOException ignored) {
            }
        }
    }

    long length() {
        return length;
    }

    boolean isPersistent() {
        return randomAccess != null && !readOnly;
    }

    boolean isReadOnly() {
        return readOnly;
    }

    File getFile() {
        return file;
    }

    private boolean isRangeValid(long offset, int count) {
        return offset >= 0 && count >= 0 && offset <= length - count;
    }

    private void markDirty() {
        dirty = true;
    }
}
