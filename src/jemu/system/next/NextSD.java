/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Next SD hardware component for ZX Spectrum Next.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.next;

import java.io.*;
import java.util.ArrayDeque;

/** SDHC SPI card. Image writes affect only the explicitly mounted image. */
final class NextSD implements Closeable {
    private RandomAccessFile image;
    private final int[] command = new int[6];
    private final byte[] writeBlock = new byte[514];
    private final ArrayDeque<Integer> reply = new ArrayDeque<Integer>();
    private boolean selected, idle = true, multiRead, multiWrite;
    private int length, writePos = -1;
    private long sector, writeSector;

    void mount(File file) throws IOException {
        close();
        image = new RandomAccessFile(file, "rw");
        reset();
    }

    void reset() {
        reply.clear();
        length = 0;
        writePos = -1;
        idle = true;
        multiRead = multiWrite = selected = false;
    }

    void select(int value) {
        boolean next = (value & 1) == 0;
        if (next != selected) {
            length = 0;
            reply.clear();
            writePos = -1;
            multiWrite = false;
        }
        selected = next;
    }

    int read() {
        if (!selected || image == null) return 255;
        if (reply.isEmpty() && multiRead) readBlock(sector++);
        return reply.isEmpty() ? 255 : reply.remove();
    }

    void write(int value) {
        if (!selected || image == null) return;
        value &= 255;
        if (writePos >= 0) {
            if (writePos == 0) {
                if (value == 0xfd && multiWrite) {
                    multiWrite = false;
                    writePos = -1;
                    return;
                }
                if (value != 0xfe && value != 0xfc) return;
                writePos = 1;
                return;
            }
            writeBlock[writePos++ - 1] = (byte) value;
            if (writePos == 515) {
                try {
                    if (writeSector < 0 || writeSector * 512 + 512 > image.length())
                        throw new IOException("Invalid SD sector");
                    image.seek(writeSector * 512);
                    image.write(writeBlock, 0, 512);
                    reply.add(5);
                    reply.add(255);
                    writeSector++;
                } catch (IOException e) {
                    reply.add(13);
                }
                writePos = multiWrite ? 0 : -1;
            }
            return;
        }
        if (length == 0 && (value & 192) != 64) return;
        command[length++] = value;
        if (length != 6) return;
        length = 0;
        reply.clear();
        multiRead = false;
        int cmd = command[0] & 63;
        long arg =
                ((long) command[1] << 24)
                        | ((long) command[2] << 16)
                        | (command[3] << 8)
                        | command[4];
        add(255, 255);
        if (Boolean.getBoolean("jemu.next.traceSD")) System.out.printf("SD CMD%d %08x%n", cmd, arg);
        switch (cmd) {
            case 0:
                idle = true;
                reply.add(1);
                break;
            case 8:
                add(idle ? 1 : 0, 0, 0, 1, 0xaa);
                break;
            case 55:
                reply.add(idle ? 1 : 0);
                break;
            case 1:
            case 41:
                idle = false;
                reply.add(0);
                break;
            case 58:
                add(idle ? 1 : 0, 0xc0, 0xff, 0x80, 0);
                break;
            case 16:
                reply.add(arg == 512 ? 0 : 64);
                break;
            case 17:
                reply.add(0);
                readBlock(arg);
                break;
            case 18:
                reply.add(0);
                multiRead = true;
                sector = arg;
                break;
            case 12:
                multiRead = false;
                add(255, 0);
                break;
            case 24:
            case 25:
                writeSector = arg;
                writePos = 0;
                multiWrite = cmd == 25;
                reply.add(0);
                break;
            case 9:
            case 10:
                {
                    reply.add(0);
                    reply.add(254);
                    byte[] data = new byte[16];
                    if (cmd == 9) {
                        data[0] = 0x40;
                        data[5] = 9;
                        long capacity = 0;
                        try {
                            capacity = image.length() / 524288 - 1;
                        } catch (IOException ignored) {
                        }
                        data[7] = (byte) (capacity >>> 16);
                        data[8] = (byte) (capacity >>> 8);
                        data[9] = (byte) capacity;
                        data[10] = 0x7f;
                        data[11] = (byte) 0x80;
                        data[12] = 10;
                        data[13] = 0x40;
                        data[14] = 0;
                        data[15] = 1;
                    } else {
                        data[0] = 3;
                        data[1] = 'J';
                        data[2] = 'E';
                        data[3] = 'M';
                        data[4] = 'U';
                        data[5] = 'S';
                        data[6] = 'D';
                        data[15] = 1;
                    }
                    for (byte b : data) reply.add(b & 255);
                    add(255, 255);
                    break;
                }
            case 13:
                add(0, 0);
                break;
            default:
                reply.add(4 | (idle ? 1 : 0));
                break;
        }
    }

    private void add(int... bytes) {
        for (int b : bytes) reply.add(b);
    }

    private void readBlock(long lba) {
        try {
            if (lba < 0 || lba * 512 + 512 > image.length()) throw new EOFException();
            byte[] bytes = new byte[512];
            image.seek(lba * 512);
            image.readFully(bytes);
            reply.add(255);
            reply.add(254);
            for (byte b : bytes) reply.add(b & 255);
            int crc = 0;
            for (byte b : bytes) {
                crc ^= (b & 255) << 8;
                for (int bit = 0; bit < 8; bit++)
                    crc = ((crc << 1) ^ ((crc & 0x8000) != 0 ? 0x1021 : 0)) & 65535;
            }
            add(crc >>> 8, crc & 255);
            if (multiRead) add(255, 255);
        } catch (IOException e) {
            reply.add(8);
            multiRead = false;
        }
    }

    @Override
    public void close() {
        if (image != null)
            try {
                image.close();
            } catch (IOException ignored) {
            }
        image = null;
        reset();
    }
}
