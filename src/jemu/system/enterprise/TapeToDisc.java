/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Tape To Disc hardware component for Enterprise.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.enterprise;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * Copies files from an Enterprise EXOS cassette recording (WAV) to a disk: decodes the tape stream
 * exactly like the reference tape converter (ep128emu tapeutil/tapeio.cpp: LSB-first bits, period 8
 * = 1, period 12 = 0, period 16 sync, 0x00 0x6A markers, CRC-16 blocks) and writes the extracted
 * files either into a directory or into a fresh 720 KiB FAT12/EXDOS .dsk via {@link
 * EnterpriseVirtualDisk}.
 *
 * <p>Usage: TapeToDisc list &lt;file.wav&gt; TapeToDisc &lt;file.wav&gt; &lt;out.dsk&gt; TapeToDisc
 * &lt;file.wav&gt; &lt;outdir&gt;
 */
public class TapeToDisc {

    /* ------------------------------------------------------------------ */
    /* minimal RIFF/WAV reader -> 0/1 signal                               */

    private final byte[] signal;
    private int pos;
    private int prvState = -1;

    private TapeToDisc(byte[] signal) {
        this.signal = signal;
    }

    static byte[] wavToSignal(byte[] wav) throws IOException {
        if (wav.length < 12
                || wav[0] != 'R'
                || wav[1] != 'I'
                || wav[2] != 'F'
                || wav[8] != 'W'
                || wav[9] != 'A'
                || wav[10] != 'V'
                || wav[11] != 'E') {
            throw new IOException("Not a RIFF/WAV file");
        }
        int p = 12;
        int channels = 1;
        int bits = 16;
        byte[] data = null;
        while (p + 8 <= wav.length) {
            String id = new String(wav, p, 4, java.nio.charset.StandardCharsets.US_ASCII);
            int size =
                    (wav[p + 4] & 0xff)
                            | (wav[p + 5] & 0xff) << 8
                            | (wav[p + 6] & 0xff) << 16
                            | (wav[p + 7] & 0xff) << 24;
            p += 8;
            if (id.equals("fmt ")) {
                channels = (wav[p + 2] & 0xff) | (wav[p + 3] & 0xff) << 8;
                bits = (wav[p + 14] & 0xff) | (wav[p + 15] & 0xff) << 8;
            } else if (id.equals("data")) {
                data = java.util.Arrays.copyOfRange(wav, p, Math.min(wav.length, p + size));
            }
            p += size + (size & 1);
        }
        if (data == null) {
            throw new IOException("WAV has no data chunk");
        }
        int frameSize = Math.max(1, channels) * (bits >> 3);
        int frames = data.length / frameSize;
        byte[] out = new byte[frames];
        /* Schmitt trigger: tape gaps on real recordings carry low-level
        noise around zero; without hysteresis the half-period measurement
        collapses on it.  Clean square-wave signals are unaffected. */
        int state = 0;
        for (int i = 0; i < frames; i++) {
            int v;
            if (bits >= 16) {
                int o = i * frameSize;
                v = (data[o] & 0xff) | (data[o + 1] << 8);
            } else {
                v = ((data[i * frameSize] & 0xff) - 128) << 8;
            }
            if (v > 2048) {
                state = 1;
            } else if (v < -2048) {
                state = 0;
            }
            out[i] = (byte) state;
        }
        return out;
    }

    /* ------------------------------------------------------------------ */
    /* bit level decode, 1:1 after TapeInput (tapeio.cpp)                  */

    private long getHalfPeriod() {
        long cnt = 1;
        while (cnt < 0x3FFFFFFFL) {
            if (pos >= signal.length) {
                return -1;
            }
            int tmp = signal[pos++];
            if (tmp == prvState) {
                cnt++;
                continue;
            }
            prvState = tmp;
            break;
        }
        return cnt;
    }

    private long getPeriod() {
        long p1 = getHalfPeriod();
        long p2 = getHalfPeriod();
        return (p1 >= 0 && p2 >= 0) ? p1 + p2 : -1;
    }

    private double periodLength = 1.0;

    private boolean search() {
        long cnt = 0;
        long cur = 1;
        long prv = 1;
        periodLength = 1.0;
        while (true) {
            prv = cur;
            cur = getHalfPeriod();
            if (cur < 0) {
                return false;
            }
            periodLength = periodLength * 0.975 + cur * 0.05;
            if (cnt < 100) {
                cnt++;
                continue;
            }
            if ((double) (prv + cur) / periodLength > 1.45) {
                int b = readByte();
                if ((b & 0x100) != 0 || lastByteError || b != 0x00) {
                    continue;
                }
                int b2 = readByte();
                if (!lastByteError && b2 == 0x6A) {
                    return true;
                }
            }
        }
    }

    private boolean lastByteError;

    private int readByte() {
        boolean err = false;
        int retval = 0;
        for (int i = 0; i < 8; i++) {
            long n = getPeriod();
            if (n < 0) {
                return -1;
            }
            double t = (double) n / periodLength;
            if (t > 1.0) {
                retval >>= 1;
                if (t < 1.05 || t > 1.6) {
                    err = true;
                    if (Boolean.getBoolean("t2d.debug"))
                        System.out.printf("bit0 t=%.3f n=%d pl=%.2f%n", t, n, periodLength);
                }
            } else {
                retval = (retval >> 1) | 0x80;
                if (t < 0.6 || t > 0.95) {
                    err = true;
                    if (Boolean.getBoolean("t2d.debug"))
                        System.out.printf("bit1 t=%.3f n=%d pl=%.2f%n", t, n, periodLength);
                }
            }
            crcValue ^= (retval & 0x80) << 8;
            if ((crcValue & 0x8000) != 0) {
                crcValue ^= 0x0810;
            }
            crcValue = ((crcValue & 0x7FFF) << 1) | ((crcValue & 0x8000) >> 15);
        }
        lastByteError = err;
        return err ? 256 | retval : retval;
    }

    private int crcValue;

    private void resetCRC() {
        crcValue = 0;
    }

    private int readBlock(ByteArrayOutputStream buf) {
        int n = readByte();
        if (n < 0) {
            return -1;
        }
        if (n > 255) {
            return 1;
        }
        if (n == 0) {
            n = 256;
        }
        resetCRC();
        for (int i = 0; i < n; i++) {
            int c = readByte();
            if (c < 0) {
                return -1;
            }
            if (c > 255) {
                return 1;
            }
            buf.write(c);
        }
        int calc = crcValue;
        int c = readByte();
        if (c < 0) {
            return -1;
        }
        if (c > 255) {
            return 2; /* CRC not present / not readable */
        }
        int stored = c;
        c = readByte();
        if (c < 0) {
            return -1;
        }
        if (c > 255) {
            return 2;
        }
        stored |= c << 8;
        return calc == stored ? 0 : 1;
    }

    /** One file decoded from the tape. */
    public static final class TapeFileData {
        String name = "";
        final ByteArrayOutputStream data = new ByteArrayOutputStream();
        boolean headerOk;
        boolean crcErrors;

        public String name() {
            return name;
        }

        public int size() {
            return data.size();
        }

        public byte[] data() {
            return data.toByteArray();
        }

        public boolean headerOk() {
            return headerOk;
        }

        public boolean crcErrors() {
            return crcErrors;
        }
    }

    /** Decodes every file contained in an EXOS tape recording (WAV bytes). */
    public static List<TapeFileData> decode(byte[] wav) throws IOException {
        return new TapeToDisc(wavToSignal(wav)).decodeAll();
    }

    public static List<TapeFileData> decodeFile(Path wav) throws IOException {
        return decode(Files.readAllBytes(wav));
    }

    private List<TapeFileData> decodeAll() {
        List<TapeFileData> files = new ArrayList<>();
        TapeFileData current = null;
        boolean dbg = Boolean.getBoolean("t2d.debug");
        while (search()) {
            int n = readByte();
            if (dbg) System.out.printf("chunk @%d n=%d pl=%.2f%n", pos, n, periodLength);
            if (n < 0) {
                break;
            }
            if (n == 255) {
                /* header chunk */
                ByteArrayOutputStream hb = new ByteArrayOutputStream();
                int rv = readBlock(hb);
                byte[] h = hb.toByteArray();
                current = new TapeFileData();
                current.headerOk = rv <= 2 && h.length >= 2 && h.length >= h[1] + 2;
                if (h.length >= 2) {
                    int len = Math.min(h[1] & 0xff, h.length - 2);
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < len; i++) {
                        sb.append((char) (h[2 + i] & 0xff));
                    }
                    current.name = sb.toString().trim();
                }
                current.crcErrors = rv == 1;
                files.add(current);
                if (dbg) System.out.printf("  header rv=%d len=%d%n", rv, h.length);
            } else if (n <= 16 && current != null) {
                /* data chunk */
                for (int b = 0; b < n; b++) {
                    ByteArrayOutputStream bb = new ByteArrayOutputStream();
                    int rv = readBlock(bb);
                    if (rv < 0) {
                        return files;
                    }
                    if (rv == 1) {
                        current.crcErrors = true;
                    }
                    byte[] d = bb.toByteArray();
                    current.data.write(d, 0, d.length);
                    if (dbg) System.out.printf("  block %d rv=%d %d bytes%n", b, rv, d.length);
                }
            } else {
                break;
            }
        }
        return files;
    }

    /* ------------------------------------------------------------------ */

    public static void main(String[] args) throws IOException {
        if (args.length == 2 && args[0].equalsIgnoreCase("list")) {
            TapeToDisc t = new TapeToDisc(wavToSignal(Files.readAllBytes(Paths.get(args[1]))));
            for (TapeFileData f : t.decodeAll()) {
                System.out.printf(
                        "%-28s %7d bytes%s%s%n",
                        f.name,
                        f.data.size(),
                        f.headerOk ? "" : " [header bad]",
                        f.crcErrors ? " [CRC errors]" : "");
            }
            return;
        }
        if (args.length != 2) {
            System.out.println("usage: TapeToDisc [list] <file.wav> <out.dsk|outdir>");
            return;
        }
        TapeToDisc t = new TapeToDisc(wavToSignal(Files.readAllBytes(Paths.get(args[0]))));
        List<TapeFileData> files = t.decodeAll();
        if (files.isEmpty()) {
            System.out.println("no files found on tape");
            return;
        }
        List<EnterpriseVirtualDisk.HostFile> host = new ArrayList<>();
        for (TapeFileData f : files) {
            System.out.printf(
                    "tape file: %-28s %7d bytes%s%n",
                    f.name, f.data.size(), f.crcErrors ? " [CRC errors]" : "");
            host.add(new EnterpriseVirtualDisk.HostFile(f.name, f.data.toByteArray()));
        }
        Path out = Paths.get(args[1]);
        String name = out.getFileName() == null ? "" : out.getFileName().toString();
        if (name.toLowerCase().endsWith(".dsk") || name.toLowerCase().endsWith(".img")) {
            byte[] disk = EnterpriseVirtualDisk.build(host);
            Files.write(out, disk);
            System.out.println(
                    "wrote "
                            + out
                            + " ("
                            + disk.length
                            + " bytes, "
                            + host.size()
                            + " file"
                            + (host.size() == 1 ? "" : "s")
                            + ")");
        } else {
            Files.createDirectories(out);
            for (TapeFileData f : files) {
                String n = f.name.isEmpty() ? "unnamed" : f.name;
                n = n.replaceAll("[^A-Za-z0-9._-]", "_");
                Files.write(out.resolve(n), f.data.toByteArray());
            }
            System.out.println("wrote " + host.size() + " file(s) to " + out);
        }
    }
}
