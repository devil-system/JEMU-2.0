/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides Exporter functionality for the sid2cpc tool.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc;

import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.function.*;

public final class Exporter {
    public static byte[] resource(String name) throws IOException {
        try (InputStream in =
                Exporter.class.getResourceAsStream("/jemu/tools/sid2cpc/player/" + name)) {
            if (in == null) throw new IOException("Missing resource: " + name);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] v = new byte[8192];
            int n;
            while ((n = in.read(v)) != -1) b.write(v, 0, n);
            return b.toByteArray();
        }
    }

    static String text(byte[] b) {
        return new String(b, java.nio.charset.StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    static String clean(String s) {
        return s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9 .,/!?()_-]", " ");
    }

    static String cut(String s, int n) {
        s = clean(s);
        return s.substring(0, Math.min(n, s.length()));
    }

    public static Path export(
            Conversion.Result r, Path output, boolean cpr, Path assembler, Consumer<String> log)
            throws Exception {
        if (r.loop > 65535 || r.count() - r.loop > 65535)
            throw new IOException(
                    "A playback section exceeds 65,535 frames; reduce the capture duration.");
        int limit = cpr ? 30 * 16384 : 65536;
        if (r.packed.length > limit)
            throw new IOException(
                    "Music needs "
                            + r.packed.length
                            + " bytes; "
                            + (cpr ? "CPR" : "DSK")
                            + " supports "
                            + limit
                            + ". Reduce capture duration or choose CPR.");
        Path work = output.toAbsolutePath().resolveSibling(output.getFileName() + "_source");
        Files.createDirectories(work.resolve("assets"));
        for (String s : new String[] {"assets/font.bin", "assets/palette.bin", "decoder.asm"})
            Files.write(work.resolve(s), resource(s));
        String asm = text(resource("demo.asm"));
        asm =
                asm.replace(
                                "title: db 'MASTER OF PUPPETS / METAL MIX',0",
                                "title: db '" + cut(r.sid.getTitle(), 34) + "',0")
                        .replace(
                                "credit: db 'DJ SPACE - DEVIL-SYSTEM',0",
                                "credit: db '" + cut(r.sid.getAuthor(), 34) + "',0");
        String message =
                "    SID2CPC / DEVIL-SYSTEM    ...    "
                        + cut(r.sid.getTitle(), 64)
                        + "    ...    MUSIC BY "
                        + cut(r.sid.getAuthor(), 64)
                        + "    ...    AY PROFILE: "
                        + clean(r.profile)
                        + "    ...    SID MUSIC ON YOUR AMSTRAD CPC    ...    SPACE OR FIRE: PAUSE    ESC: RESET    ...    ";
        asm = asm.replaceAll("message: db '[^']*',0", "message: db '" + message + "',0");
        int base = cpr ? 0x82 : 0xc4, offset = r.introBytes;
        String config =
                "INTRO_FRAMES equ "
                        + r.loop
                        + "\nLOOP_FRAMES equ "
                        + (r.count() - r.loop)
                        + "\nLOOP_BANK equ #"
                        + Integer.toHexString(base + offset / 16384)
                        + "\nLOOP_POINTER equ #"
                        + Integer.toHexString((cpr ? 0xc000 : 0x4000) + offset % 16384)
                        + "\n";
        if (cpr) {
            asm =
                    asm.replace("ld hl,#4000\n ld (em_source)", "ld hl,#c000\n ld (em_source)")
                            .replace("ld a,#c4\n ld (em_bank)", "ld a,#82\n ld (em_bank)");
            asm =
                    asm.replace(
                            "ld b,#7f\n ld c,a\n out (c),c\n call em_get",
                            "ld b,#df\n ld c,a\n out (c),c\n ld bc,#7f85\n out (c),c\n call em_get");
            asm =
                    asm.replace(
                            "ld bc,#7fc0\n out (c),c\n ld hl,registers",
                            "ld bc,#7f8d\n out (c),c\n ld hl,registers");
            String decoder =
                    text(resource("decoder.asm"))
                            .replace("#4000", "#c000")
                            .replace("ld a,h\n cp #80", "ld a,h\n or l")
                            .replace("ld b,#7f", "ld b,#df");
            Files.write(work.resolve("decoder.asm"), decoder.getBytes("UTF-8"));
        }
        asm =
                asm.replace("METALLICA - MASTER OF PUPPETS", "SID2CPC")
                        .replace("SID COVER BY THANOS B. / DJ SPACE", "JEMU SID / AY CONVERSION")
                        .replace(
                                "AMSTRAD PLUS DEMO BY DEVIL-SYSTEM",
                                "CPC MUSIC EXPORT BY DEVIL-SYSTEM");
        Files.write(work.resolve("demo.asm"), asm.getBytes("UTF-8"));
        Files.write(work.resolve("music_generated.asm"), config.getBytes("UTF-8"));
        Files.write(work.resolve("music.pak"), r.packed);
        Files.write(work.resolve("music_ay.raw"), r.frames);
        assemble(assembler, work, "demo.asm", "program.raw", log);
        byte[] program = Files.readAllBytes(work.resolve("program.raw"));
        byte[] screen = screen();
        Files.write(work.resolve("screen.raw"), screen);
        byte[] result;
        if (!cpr) {
            List<FileData> fs = new ArrayList<FileData>();
            fs.add(new FileData("MUSIC.BAS", resource("MUSIC.BAS"), false));
            fs.add(new FileData("DEMO.BIN", amsdos("DEMO.BIN", program, 0x2000), true));
            fs.add(new FileData("SCREEN.BIN", amsdos("SCREEN.BIN", screen, 0xc000), true));
            for (int i = 0; i < 4; i++) {
                byte[] part = new byte[16384];
                int n = Math.max(0, Math.min(16384, r.packed.length - i * 16384));
                if (n > 0) System.arraycopy(r.packed, i * 16384, part, 0, n);
                fs.add(
                        new FileData(
                                "MUS" + i + ".BIN",
                                amsdos("MUS" + i + ".BIN", part, 0x4000),
                                true));
            }
            result = disk(fs);
        } else {
            String boot =
                    "org 0\ndi\nld sp,#3ff0\nld hl,0\nld de,0\nld bc,loader_end\nldir\nld hl,loader\nld de,#b000\nld bc,loader_end-loader\nldir\nld bc,#df80\nout (c),c\nld bc,#7f85\nout (c),c\njp #b000\nloader:\nld bc,#7fc0\nout (c),c\nld hl,#d000\nld de,#2000\nld bc,"
                            + program.length
                            + "\nldir\nld bc,#df81\nout (c),c\nld hl,#c000\nld de,#c000\nld bc,#4000\nldir\nld bc,#7f8d\nout (c),c\njp #2000\nloader_end:\nassert $<#1000\n";
            Files.write(work.resolve("boot.asm"), boot.getBytes("UTF-8"));
            assemble(assembler, work, "boot.asm", "boot.raw", log);
            byte[] page0 = new byte[16384], bootRaw = Files.readAllBytes(work.resolve("boot.raw"));
            System.arraycopy(bootRaw, 0, page0, 0, bootRaw.length);
            System.arraycopy(program, 0, page0, 4096, program.length);
            ByteArrayOutputStream chunks = new ByteArrayOutputStream();
            chunks.write("AMS!".getBytes("US-ASCII"));
            int pages = 2 + (r.packed.length + 16383) / 16384;
            for (int p = 0; p < pages; p++) {
                chunks.write(String.format(Locale.ROOT, "cb%02d", p).getBytes("US-ASCII"));
                le32(chunks, 16384);
                byte[] page =
                        p == 0
                                ? page0
                                : p == 1
                                        ? screen
                                        : Arrays.copyOfRange(
                                                Arrays.copyOf(r.packed, (pages - 2) * 16384),
                                                (p - 2) * 16384,
                                                (p - 1) * 16384);
                chunks.write(page);
            }
            ByteArrayOutputStream file = new ByteArrayOutputStream();
            file.write("RIFF".getBytes("US-ASCII"));
            le32(file, chunks.size());
            chunks.writeTo(file);
            result = file.toByteArray();
        }
        Files.write(output, result);
        Files.write(
                work.resolve("README.txt"),
                ("SID2CPC export\nTitle: "
                                + r.sid.getTitle()
                                + "\nAuthor: "
                                + r.sid.getAuthor()
                                + "\nProfile: "
                                + r.profile
                                + "\nFrames: "
                                + r.count()
                                + "\nLoop: "
                                + r.loop
                                + "\nDSK: RUN\"MUSIC\", CPC 128K\nCPR: Plus, 64K\nSpace/Fire: pause, ESC: reset\n")
                        .getBytes("UTF-8"));
        log.accept("Exported " + output + "; generated sources: " + work);
        return output;
    }

    static void assemble(Path unused, Path dir, String source, String out, Consumer<String> log)
            throws IOException {
        JavaAssembler.assemble(dir, source, out, log);
    }

    static byte[] screen() throws IOException {
        byte[] font = resource("assets/font.bin"), s = new byte[16384];
        for (int x = 7; x <= 312; x++) {
            pixel(s, x, 7, 1);
            pixel(s, x, 192, 1);
            pixel(s, x, 10, 2);
            pixel(s, x, 189, 2);
        }
        for (int y = 7; y <= 192; y++) {
            pixel(s, 7, y, 1);
            pixel(s, 312, y, 1);
        }
        for (int y = 10; y <= 189; y++) {
            pixel(s, 10, y, 2);
            pixel(s, 309, y, 2);
        }
        draw(s, font, "SID2CPC", 48, 32, 4);
        draw(s, font, "C64 > AY", 96, 88, 2);
        return s;
    }

    static void draw(byte[] s, byte[] f, String text, int x, int y, int scale) {
        for (int c = 0; c < text.length(); c++)
            for (int row = 0; row < 8; row++)
                for (int col = 0; col < 8; col++)
                    if (((f[(text.charAt(c) - 32) * 8 + row] >> (7 - col)) & 1) != 0)
                        for (int dy = 0; dy < scale; dy++)
                            for (int dx = 0; dx < scale; dx++)
                                pixel(
                                        s,
                                        x + c * 8 * scale + col * scale + dx,
                                        y + row * scale + dy,
                                        3);
    }

    static void pixel(byte[] s, int x, int y, int pen) {
        int a = (y & 7) * 2048 + (y / 8) * 80 + x / 4, j = x % 4;
        int v = s[a] & 255;
        v &= ~((1 << (7 - j)) | (1 << (3 - j)));
        v |= ((pen & 1) << (7 - j)) | (((pen >> 1) & 1) << (3 - j));
        s[a] = (byte) v;
    }

    static void le32(OutputStream s, int n) throws IOException {
        for (int i = 0; i < 4; i++) s.write(n >> (8 * i));
    }

    static void word(byte[] s, int p, int v) {
        s[p] = (byte) v;
        s[p + 1] = (byte) (v >> 8);
    }

    static byte[] amsdos(String name, byte[] data, int load) throws IOException {
        byte[] h = new byte[128];
        String[] v = name.split("\\.");
        put(h, 1, String.format("%-8s", v[0]));
        put(h, 9, String.format("%-3s", v[1]));
        h[18] = 2;
        word(h, 21, load);
        word(h, 24, data.length);
        h[64] = (byte) data.length;
        h[65] = (byte) (data.length >> 8);
        h[66] = (byte) (data.length >> 16);
        int sum = 0;
        for (int i = 0; i < 67; i++) sum += h[i] & 255;
        word(h, 67, sum);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(h);
        o.write(data);
        return o.toByteArray();
    }

    static void put(byte[] b, int offset, String s) {
        byte[] v = s.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        System.arraycopy(v, 0, b, offset, v.length);
    }

    static class FileData {
        String name;
        byte[] data;
        boolean hidden;

        FileData(String n, byte[] d, boolean h) {
            name = n;
            data = d;
            hidden = h;
        }
    }

    static byte[] disk(List<FileData> files) throws IOException {
        byte[] data = new byte[40 * 9 * 512];
        Arrays.fill(data, (byte) 0xe5);
        byte[] directory = new byte[2048];
        Arrays.fill(directory, (byte) 0xe5);
        int next = 2, entry = 0;
        for (FileData f : files) {
            int blocks = (f.data.length + 1023) / 1024;
            if (next + blocks > 180) throw new IOException("Disk full.");
            for (int i = 0; i < blocks; i++) {
                int n = Math.min(1024, f.data.length - i * 1024);
                Arrays.fill(data, (next + i) * 1024, (next + i + 1) * 1024, (byte) 0);
                System.arraycopy(f.data, i * 1024, data, (next + i) * 1024, n);
            }
            String[] name = f.name.split("\\.");
            for (int extent = 0; extent < (blocks + 15) / 16; extent++) {
                int e = entry++ * 32;
                Arrays.fill(directory, e, e + 32, (byte) 0);
                put(directory, e + 1, String.format("%-8s", name[0]));
                put(directory, e + 9, String.format("%-3s", name[1]));
                if (f.hidden) directory[e + 10] |= 0x80;
                directory[e + 12] = (byte) extent;
                directory[e + 15] =
                        (byte) Math.min(128, (f.data.length + 127) / 128 - extent * 128);
                for (int k = 0; k < Math.min(16, blocks - extent * 16); k++)
                    directory[e + 16 + k] = (byte) (next + extent * 16 + k);
            }
            next += blocks;
        }
        System.arraycopy(directory, 0, data, 0, 2048);
        byte[] h = new byte[256];
        put(h, 0, "MV - CPCEMU Disk-File\r\nDisk-Info\r\n");
        put(h, 34, "SID2CPC Java8");
        h[48] = 40;
        h[49] = 1;
        word(h, 50, 4864);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(h);
        int[] order = {0, 5, 1, 6, 2, 7, 3, 8, 4};
        for (int t = 0; t < 40; t++) {
            byte[] tr = new byte[256];
            put(tr, 0, "Track-Info\r\n");
            tr[16] = (byte) t;
            tr[20] = 2;
            tr[21] = 9;
            tr[22] = 0x4e;
            tr[23] = (byte) 0xe5;
            for (int k = 0; k < 9; k++) {
                tr[24 + k * 8] = (byte) t;
                tr[26 + k * 8] = (byte) (0xc1 + order[k]);
                tr[27 + k * 8] = 2;
            }
            out.write(tr);
            for (int k : order) out.write(data, (t * 9 + k) * 512, 512);
        }
        return out.toByteArray();
    }
}
