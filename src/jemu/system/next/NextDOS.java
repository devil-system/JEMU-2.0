/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Directory-backed esxDOS API for directly loaded NEX executables.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.next;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Directory-backed esxDOS API for directly loaded NEX executables. */
final class NextDOS {
    private final SpectrumNext next;
    private Path root = Paths.get("system/next/file").toAbsolutePath().normalize(), cwd = root;
    private final Map<Integer, RandomAccessFile> files = new HashMap<Integer, RandomAccessFile>();

    NextDOS(SpectrumNext next) {
        this.next = next;
    }

    void mount(Path path) throws IOException {
        root = path.toRealPath();
        cwd = root;
    }

    void close() {
        for (RandomAccessFile f : files.values())
            try {
                f.close();
            } catch (IOException ignored) {
            }
        files.clear();
    }

    private String string(int p) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 1024; i++) {
            int v = next.nextMemory.readByte((p + i) & 65535);
            if (v == 0 || v == 255) break;
            s.append((char) v);
        }
        return s.toString();
    }

    private Path resolve(String name) throws IOException {
        name = name.replace('\\', '/');
        if (name.length() > 1 && name.charAt(1) == ':') name = name.substring(2);
        Path p =
                (name.startsWith("/") ? root.resolve(name.substring(1)) : cwd.resolve(name))
                        .normalize();
        if (!p.startsWith(root)) throw new IOException("Outside mounted Next directory");
        Path actual = root;
        for (Path part : root.relativize(p)) {
            Path direct = actual.resolve(part.toString());
            if (!Files.exists(direct) && Files.isDirectory(actual))
                try (DirectoryStream<Path> entries = Files.newDirectoryStream(actual)) {
                    for (Path e : entries)
                        if (e.getFileName().toString().equalsIgnoreCase(part.toString())) {
                            direct = e;
                            break;
                        }
                }
            actual = direct;
        }
        if (Files.exists(actual) && !actual.toRealPath().startsWith(root))
            throw new IOException("Outside mounted Next directory");
        return actual;
    }

    void call(Z80N cpu, int api) {
        int a = cpu.getA(), bc = cpu.getBC(), hl = cpu.getIX();
        int error = 0;
        try {
            if (Boolean.getBoolean("jemu.next.traceDOS"))
                System.out.printf("esx %02x A=%02x BC=%04x HL=%04x%n", api, a, bc, hl);
            switch (api) {
                case 0x89:
                    cpu.setA(0x40);
                    break;
                case 0x8d:
                    cpu.setA(0);
                    break;
                case 0x9a:
                    {
                        Path p = resolve(string(hl));
                        int flags = bc >>> 8;
                        if (!Files.exists(p) && (flags & 0x0c) == 0) {
                            error = 5;
                            break;
                        }
                        int handle = 1;
                        while (files.containsKey(handle) && handle < 255) handle++;
                        if (handle == 255) throw new IOException("Too many handles");
                        RandomAccessFile f =
                                new RandomAccessFile(p.toFile(), (flags & 2) != 0 ? "rw" : "r");
                        if ((flags & 12) == 12) f.setLength(0);
                        files.put(handle, f);
                        cpu.setA(handle);
                        break;
                    }
                case 0x9b:
                    {
                        RandomAccessFile f = files.remove(a);
                        if (f == null) {
                            error = 9;
                            break;
                        }
                        f.close();
                        break;
                    }
                case 0x9c:
                    {
                        RandomAccessFile f = files.get(a);
                        if (f == null) {
                            error = 9;
                            break;
                        }
                        f.getFD().sync();
                        break;
                    }
                case 0x9d:
                case 0x9e:
                    {
                        RandomAccessFile f = files.get(a);
                        if (f == null) {
                            error = 9;
                            break;
                        }
                        byte[] b = new byte[bc];
                        int length;
                        if (api == 0x9d) {
                            length = f.read(b);
                            if (length < 0) length = 0;
                            for (int i = 0; i < length; i++)
                                next.nextMemory.writeByte((hl + i) & 65535, b[i] & 255);
                        } else {
                            for (int i = 0; i < bc; i++)
                                b[i] = (byte) next.nextMemory.readByte((hl + i) & 65535);
                            f.write(b);
                            length = bc;
                        }
                        if (Boolean.getBoolean("jemu.next.traceDOS"))
                            System.out.printf("read/write IX=%04x bytes=%d%n", hl, length);
                        cpu.setBC(length);
                        break;
                    }
                case 0x9f:
                    {
                        RandomAccessFile f = files.get(a);
                        if (f == null) {
                            error = 9;
                            break;
                        }
                        long offset = ((long) bc << 16) | cpu.getDE(), pos = offset;
                        int mode = cpu.getHL() & 3;
                        if (mode == 1) pos = f.getFilePointer() + offset;
                        else if (mode == 2) pos = f.getFilePointer() - offset;
                        f.seek(pos);
                        cpu.setBC((int) (pos >>> 16));
                        cpu.setDE((int) pos);
                        break;
                    }
                case 0xa0:
                    {
                        RandomAccessFile f = files.get(a);
                        if (f == null) {
                            error = 9;
                            break;
                        }
                        long pos = f.getFilePointer();
                        cpu.setBC((int) (pos >>> 16));
                        cpu.setDE((int) pos);
                        break;
                    }
                case 0xa1:
                    {
                        RandomAccessFile f = files.get(a);
                        if (f == null) {
                            error = 9;
                            break;
                        }
                        for (int i = 0; i < 11; i++) next.nextMemory.writeByte((hl + i) & 65535, 0);
                        next.nextMemory.writeByte(hl, '*');
                        next.nextMemory.writeByte(hl + 1, 0x81);
                        next.nextMemory.writeByte(hl + 2, 32);
                        long size = f.length();
                        for (int i = 0; i < 4; i++)
                            next.nextMemory.writeByte(
                                    (hl + 7 + i) & 65535, (int) (size >>> (i * 8)));
                        break;
                    }
                case 0xa9:
                    {
                        Path p = resolve(string(hl));
                        if (!Files.isDirectory(p)) {
                            error = 5;
                            break;
                        }
                        cwd = p;
                        break;
                    }
                case 0xa8:
                    {
                        String s = "/" + root.relativize(cwd).toString().replace('\\', '/');
                        for (int i = 0; i < s.length(); i++)
                            next.nextMemory.writeByte(hl + i, s.charAt(i));
                        next.nextMemory.writeByte(hl + s.length(), 0);
                        break;
                    }
                default:
                    error = 0x16;
                    break;
            }
        } catch (FileNotFoundException e) {
            error = 5;
        } catch (IOException | IllegalArgumentException e) {
            error = 8;
        }
        if (Boolean.getBoolean("jemu.next.traceDOS")) System.out.println("result error=" + error);
        cpu.setF((cpu.getAF() & 255) & ~1);
        if (error != 0) {
            cpu.setA(error);
            cpu.setF((cpu.getAF() & 255) | 1);
        }
    }
}
