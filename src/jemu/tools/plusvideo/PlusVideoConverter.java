/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      FFmpeg supplies RGB frames only; palette, screen layout, codec and CPR are Java.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.plusvideo;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;

/** FFmpeg supplies RGB frames only; palette, screen layout, codec and CPR are Java. */
public final class PlusVideoConverter {
    private volatile Process process;
    private int v9990Width;
    private boolean v9990Pattern;

    public PlusVideoConverter v9990Pattern(boolean enabled) {
        v9990Pattern = enabled;
        if (enabled) v9990Width = 256;
        return this;
    }

    public PlusVideoConverter v9990(int width) {
        if (width != 0 && width != 256 && width != 512)
            throw new IllegalArgumentException("V9990 width must be 256 or 512");
        v9990Width = width;
        return this;
    }

    private boolean classic, halfRows, monochrome;

    public PlusVideoConverter monochrome(boolean enabled) {
        monochrome = enabled;
        return this;
    }

    public PlusVideoConverter halfRows(boolean enabled) {
        halfRows = enabled;
        return this;
    }

    private int brightness, saturation = 100, contrast = 100, frameRate = 8;

    public PlusVideoConverter frameRate(int fps) {
        if (fps < 5 || fps > 8) throw new IllegalArgumentException("Frame rate must be 5 to 8 fps");
        frameRate = fps;
        return this;
    }

    public PlusVideoConverter settings(
            boolean classic, int brightness, int saturation, int contrast) {
        if (brightness < -100
                || brightness > 100
                || saturation < 0
                || saturation > 200
                || contrast < 0
                || contrast > 200) throw new IllegalArgumentException("Invalid picture controls");
        this.classic = classic;
        this.brightness = brightness;
        this.saturation = saturation;
        this.contrast = contrast;
        return this;
    }

    public static void adjust(byte[] rgb, int brightness, int saturation, int contrast) {
        if (brightness == 0 && saturation == 100 && contrast == 100) return;
        for (int i = 0; i < rgb.length; i += 3) {
            double r = rgb[i] & 255,
                    g = rgb[i + 1] & 255,
                    b = rgb[i + 2] & 255,
                    y = .299 * r + .587 * g + .114 * b;
            double sat = saturation / 100.0, k = contrast / 100.0, offset = brightness * 2.55;
            rgb[i] = (byte) clamp(((y + (r - y) * sat) - 128) * k + 128 + offset);
            rgb[i + 1] = (byte) clamp(((y + (g - y) * sat) - 128) * k + 128 + offset);
            rgb[i + 2] = (byte) clamp(((y + (b - y) * sat) - 128) * k + 128 + offset);
        }
    }

    private static int clamp(double v) {
        return Math.max(0, Math.min(255, (int) Math.round(v)));
    }
    /** Probe without decoding frames or playing audio; FFmpeg-only installs are supported. */
    public double sourceDuration(String ffmpeg, Path input, BooleanSupplier cancelled)
            throws IOException {
        Path binary = Paths.get(ffmpeg);
        String probe =
                binary.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".exe")
                        ? "ffprobe.exe"
                        : "ffprobe";
        if (binary.getParent() != null) probe = binary.resolveSibling(probe).toString();
        try {
            String result =
                    probe(
                            Arrays.asList(
                                    probe,
                                    "-v",
                                    "error",
                                    "-show_entries",
                                    "format=duration",
                                    "-of",
                                    "default=noprint_wrappers=1:nokey=1",
                                    input.toAbsolutePath().toString()),
                            cancelled);
            double seconds = Double.parseDouble(result.trim());
            if (Double.isFinite(seconds) && seconds > 0) return seconds;
        } catch (IOException | NumberFormatException ignored) {
        }
        String result =
                probe(
                        Arrays.asList(
                                ffmpeg,
                                "-hide_banner",
                                "-nostdin",
                                "-i",
                                input.toAbsolutePath().toString()),
                        cancelled);
        java.util.regex.Matcher m =
                java.util.regex.Pattern.compile("Duration:\\s*(\\d+):(\\d+):(\\d+(?:\\.\\d+)?)")
                        .matcher(result);
        if (m.find()) {
            double seconds =
                    Double.parseDouble(m.group(1)) * 3600
                            + Double.parseDouble(m.group(2)) * 60
                            + Double.parseDouble(m.group(3));
            if (Double.isFinite(seconds) && seconds > 0) return seconds;
        }
        throw new IOException("Video duration is unavailable; set Length manually");
    }

    private String probe(List<String> args, BooleanSupplier cancelled) throws IOException {
        if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException();
        Process child = new ProcessBuilder(args).redirectErrorStream(true).start();
        process = child;
        try (InputStream in = child.getInputStream()) {
            ByteArrayOutputStream text = new ByteArrayOutputStream();
            byte[] buffer = new byte[2048];
            int n;
            while ((n = in.read(buffer)) >= 0) {
                if (cancelled.getAsBoolean())
                    throw new java.util.concurrent.CancellationException();
                if (text.size() < 65536) text.write(buffer, 0, Math.min(n, 65536 - text.size()));
            }
            child.waitFor();
            if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException();
            return new String(text.toByteArray(), "UTF-8");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new java.util.concurrent.CancellationException();
        } finally {
            child.destroyForcibly();
            process = null;
        }
    }

    public void cancel() {
        Process p = process;
        if (p != null) p.destroyForcibly();
    }

    public byte[] convert(
            String ffmpeg,
            Path input,
            double start,
            double seconds,
            int vsyncs,
            int paletteInterval,
            boolean dither,
            int hold,
            BooleanSupplier cancelled,
            IntConsumer progress)
            throws IOException {
        if (classic || v9990Width > 0)
            throw new IOException("This output target requires M4 output");
        PlusVideoCodec.CartridgeBuilder builder =
                new PlusVideoCodec.CartridgeBuilder(frameRate - 8, hold);
        decode(
                ffmpeg,
                input,
                start,
                seconds,
                paletteInterval,
                dither,
                PlusVideoCodec.MAX_FRAMES,
                cancelled,
                progress,
                builder::append);
        return builder.finish();
    }

    private static final String[] M4_FILES = {"PLAYER.BIN", "VIDEO.JMV", "README.txt"};

    public void convertM4(
            String ffmpeg,
            Path input,
            Path folder,
            double start,
            double seconds,
            int paletteInterval,
            boolean dither,
            int hold,
            BooleanSupplier cancelled,
            IntConsumer progress)
            throws IOException {
        convertM4(
                ffmpeg,
                input,
                folder,
                start,
                seconds,
                paletteInterval,
                dither,
                hold,
                cancelled,
                progress,
                () -> {});
    }

    public void convertM4(
            String ffmpeg,
            Path input,
            Path folder,
            double start,
            double seconds,
            int paletteInterval,
            boolean dither,
            int hold,
            BooleanSupplier cancelled,
            IntConsumer progress,
            Runnable beforeInstall)
            throws IOException {
        Path absolute = folder.toAbsolutePath().normalize();
        validateM4Folder(absolute);
        Path temp = Files.createTempDirectory(absolute.getParent(), "jemu-m4-video-");
        try {
            if (v9990Pattern) {
                try (V9990PatternVideo.Writer writer =
                        new V9990PatternVideo.Writer(temp.resolve("VIDEO.JMV"), frameRate, hold)) {
                    decode(
                            ffmpeg,
                            input,
                            start,
                            seconds,
                            paletteInterval,
                            dither,
                            4800,
                            cancelled,
                            progress,
                            f -> {
                                writer.append(f);
                                return true;
                            });
                }
                V9990Video.installPlayer(temp, true);
            } else if (v9990Width > 0) {
                try (V9990Video.Writer writer =
                        new V9990Video.Writer(
                                temp.resolve("VIDEO.JMV"), v9990Width, frameRate, hold)) {
                    decode(
                            ffmpeg,
                            input,
                            start,
                            seconds,
                            paletteInterval,
                            dither,
                            4800,
                            cancelled,
                            progress,
                            f -> {
                                writer.append(f);
                                return true;
                            });
                }
                V9990Video.installPlayer(temp);
            } else {
                try (PlusVideoM4.Writer writer =
                        new PlusVideoM4.Writer(
                                temp.resolve("VIDEO.JMV"), hold, classic, frameRate)) {
                    decode(
                            ffmpeg,
                            input,
                            start,
                            seconds,
                            paletteInterval,
                            dither,
                            4800,
                            cancelled,
                            progress,
                            f -> {
                                writer.append(f);
                                return true;
                            });
                }
                PlusVideoM4.installPlayer(temp, classic);
            }
            if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException();
            beforeInstall.run();
            if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException();
            installM4(temp, absolute);
        } finally {
            cleanupM4Stage(temp);
        }
    }

    private static void validateM4Folder(Path folder) throws IOException {
        if (!Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) return;
        if (!Files.isDirectory(folder))
            throw new IOException("M4 output must be a folder: " + folder);
        for (String name : M4_FILES) {
            Path file = folder.resolve(name);
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Cannot replace non-file M4 output: " + file);
        }
    }
    /** Replace the three generated files only. Keep the prior complete set until commit. */
    static void installM4(Path stage, Path folder) throws IOException {
        validateM4Folder(folder);
        if (!Files.exists(folder)) {
            Files.move(stage, folder);
            return;
        }
        Path previous = Files.createDirectory(stage.resolve("previous"));
        List<String> saved = new ArrayList<>(), installed = new ArrayList<>();
        try {
            for (String name : M4_FILES) {
                Path old = folder.resolve(name);
                if (Files.exists(old, LinkOption.NOFOLLOW_LINKS)) {
                    Files.move(old, previous.resolve(name));
                    saved.add(name);
                }
            }
            for (String name : M4_FILES) {
                Files.move(stage.resolve(name), folder.resolve(name));
                installed.add(name);
            }
        } catch (IOException | RuntimeException failure) {
            boolean restored = true;
            for (int i = installed.size() - 1; i >= 0; i--)
                try {
                    Files.move(folder.resolve(installed.get(i)), stage.resolve(installed.get(i)));
                } catch (IOException rollback) {
                    failure.addSuppressed(rollback);
                    restored = false;
                }
            for (int i = saved.size() - 1; i >= 0; i--)
                try {
                    Files.move(previous.resolve(saved.get(i)), folder.resolve(saved.get(i)));
                } catch (IOException rollback) {
                    failure.addSuppressed(rollback);
                    restored = false;
                }
            if (!restored)
                throw new IOException(
                        "Could not fully restore the previous export; remaining backup files are in "
                                + previous,
                        failure);
            throw failure;
        }
        for (String name : saved) Files.deleteIfExists(previous.resolve(name));
        Files.delete(previous);
    }

    private static void cleanupM4Stage(Path stage) throws IOException {
        if (!Files.isDirectory(stage)) return;
        for (String name : M4_FILES) Files.deleteIfExists(stage.resolve(name));
        // Retain backups if a rollback failed; never recursively delete an export folder.
        Path previous = stage.resolve("previous");
        if (Files.isDirectory(previous))
            try (DirectoryStream<Path> files = Files.newDirectoryStream(previous)) {
                if (files.iterator().hasNext()) return;
            }
        Files.deleteIfExists(previous);
        Files.deleteIfExists(stage);
    }

    public PlusVideoCodec.Clip preview(
            String ffmpeg,
            Path input,
            double start,
            double seconds,
            int paletteInterval,
            boolean dither,
            BooleanSupplier cancelled,
            IntConsumer progress)
            throws IOException {
        List<PlusVideoCodec.Frame> frames = new ArrayList<>();
        decode(
                ffmpeg,
                input,
                start,
                seconds,
                paletteInterval,
                dither,
                4800,
                cancelled,
                progress,
                f -> {
                    frames.add(f);
                    return true;
                });
        return new PlusVideoCodec.Clip(
                frames,
                8 - frameRate,
                0,
                0,
                v9990Width > 0
                        ? "Source preview (V9990 " + v9990Width + "x212)"
                        : "Source preview (MODE 0)");
    }

    private interface Sink {
        boolean add(PlusVideoCodec.Frame frame) throws IOException;
    }

    private void decode(
            String ffmpeg,
            Path input,
            double start,
            double seconds,
            int paletteInterval,
            boolean dither,
            int maximum,
            BooleanSupplier cancelled,
            IntConsumer progress,
            Sink sink)
            throws IOException {
        if (!Files.isRegularFile(input)
                || !Double.isFinite(start)
                || !Double.isFinite(seconds)
                || start < 0
                || seconds <= 0
                || paletteInterval < 1
                || paletteInterval > 120)
            throw new IOException("Invalid source, time range or conversion settings");
        int requested = Math.min(maximum, (int) Math.ceil(seconds * frameRate));
        int width = v9990Width > 0 ? v9990Width : 160, height = v9990Width > 0 ? 212 : 200;
        String filter =
                v9990Width > 0
                        ? "fps="
                                + frameRate
                                + ",scale=iw*sar:ih,setsar=1,scale=320:240:force_original_aspect_ratio=increase:flags=lanczos,crop=320:240,scale="
                                + width
                                + ":"
                                + height
                                + ":flags=lanczos,setsar=1"
                        : "fps="
                                + frameRate
                                + ",scale=iw*sar:ih,setsar=1,scale=320:200:force_original_aspect_ratio=increase:flags=lanczos,crop=320:200,setsar=1,scale=160:200:flags=lanczos";
        List<String> args =
                Arrays.asList(
                        ffmpeg,
                        "-hide_banner",
                        "-loglevel",
                        "error",
                        "-nostdin",
                        "-ss",
                        Double.toString(start),
                        "-i",
                        input.toAbsolutePath().toString(),
                        "-t",
                        Double.toString(seconds),
                        "-vf",
                        filter,
                        "-frames:v",
                        Integer.toString(requested),
                        "-an",
                        "-sn",
                        "-dn",
                        "-f",
                        "rawvideo",
                        "-pix_fmt",
                        "rgb24",
                        "pipe:1");
        final Process child;
        try {
            child = new ProcessBuilder(args).start();
        } catch (IOException ex) {
            throw new IOException(
                    "Cannot start FFmpeg. Select its executable in the FFmpeg field.", ex);
        }
        process = child;
        ByteArrayOutputStream error = new ByteArrayOutputStream();
        Thread errors =
                new Thread(
                        () -> {
                            try (InputStream in = child.getErrorStream()) {
                                byte[] bytes = new byte[1024];
                                int n;
                                while ((n = in.read(bytes)) >= 0)
                                    if (error.size() < 16384)
                                        error.write(bytes, 0, Math.min(n, 16384 - error.size()));
                            } catch (IOException ignored) {
                            }
                        },
                        "JEMU video decoder diagnostics");
        errors.setDaemon(true);
        errors.start();
        int count = 0;
        boolean full = false;
        int[] palette = null;
        byte[] rgb = new byte[width * height * 3];
        try (InputStream in = child.getInputStream()) {
            while (true) {
                if (cancelled.getAsBoolean())
                    throw new java.util.concurrent.CancellationException();
                int at = 0, n;
                while (at < rgb.length && (n = in.read(rgb, at, rgb.length - at)) >= 0) at += n;
                if (at == 0) break;
                if (at != rgb.length) throw new IOException("FFmpeg returned a partial RGB frame");
                adjust(rgb, brightness, saturation, contrast);
                if (monochrome)
                    for (int pixel = 0; pixel < rgb.length; pixel += 3) {
                        int grey =
                                ((rgb[pixel] & 255) * 299
                                                + (rgb[pixel + 1] & 255) * 587
                                                + (rgb[pixel + 2] & 255) * 114
                                                + 500)
                                        / 1000;
                        rgb[pixel] = rgb[pixel + 1] = rgb[pixel + 2] = (byte) grey;
                    }
                if (halfRows)
                    for (int y = 1; y < height; y += 2)
                        Arrays.fill(rgb, y * width * 3, (y + 1) * width * 3, (byte) 0);
                if (v9990Width > 0) {
                    if (palette == null
                            || count % paletteInterval == 0
                            || V9990Video.error(rgb, palette) > 2400)
                        palette = V9990Video.palette(rgb, palette, monochrome);
                } else if (monochrome) {
                    if (palette == null) {
                        palette = new int[16];
                        if (classic) {
                            palette[1] = 0x666;
                            palette[2] = 0xfff;
                        } else for (int k = 0; k < 16; k++) palette[k] = k * 0x111;
                    }
                } else if (palette == null
                        || count % paletteInterval == 0
                        || error(rgb, palette) > 2400) {
                    palette = palette(rgb, palette);
                    if (classic)
                        for (int k = 0; k < 16; k++)
                            palette[k] = ClassicVideoPalette.nearest(palette[k]);
                }
                PlusVideoCodec.Frame converted =
                        v9990Width > 0
                                ? V9990Video.frame(rgb, palette, width, dither)
                                : frame(rgb, palette, dither);
                if (classic && v9990Width == 0)
                    converted = new PlusVideoCodec.Frame(converted.screen, palette, true);
                if (!sink.add(converted)) {
                    full = true;
                    child.destroyForcibly();
                    break;
                }
                progress.accept(++count);
            }
            int status = child.waitFor();
            errors.join();
            if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException();
            if (status != 0 && !full)
                throw new IOException("FFmpeg: " + new String(error.toByteArray(), "UTF-8"));
            if (count == 0) throw new IOException("No video frames in the selected time range");

        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new java.util.concurrent.CancellationException();
        } finally {
            child.destroyForcibly();
            process = null;
            try {
                errors.join(1000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static int nibble(int value) {
        int best = 0, distance = 10000;
        for (int n = 0; n < 16; n++) {
            int d = Math.abs(value - PlusVideoCodec.level(n));
            if (d < distance) {
                distance = d;
                best = n;
            }
        }
        return best;
    }

    private static int channel(int code, int axis) {
        return PlusVideoCodec.level(code >> (axis == 0 ? 4 : axis == 1 ? 8 : 0));
    }

    private static int distance(int a, int b) {
        int dr = channel(a, 0) - channel(b, 0),
                dg = channel(a, 1) - channel(b, 1),
                db = channel(a, 2) - channel(b, 2);
        return dr * dr * 2 + dg * dg * 3 + db * db;
    }

    private static int nearest(int r, int g, int b, int[] palette) {
        int best = 0, dist = Integer.MAX_VALUE;
        for (int i = 0; i < 16; i++) {
            int c = palette[i],
                    dr = r - channel(c, 0),
                    dg = g - channel(c, 1),
                    db = b - channel(c, 2);
            int d = dr * dr * 2 + dg * dg * 3 + db * db;
            if (d < dist) {
                dist = d;
                best = i;
            }
        }
        return best;
    }

    private static long error(byte[] rgb, int[] p) {
        long sum = 0;
        int samples = 0;
        for (int at = 0; at < rgb.length; at += 24) {
            int r = rgb[at] & 255,
                    g = rgb[at + 1] & 255,
                    b = rgb[at + 2] & 255,
                    c = p[nearest(r, g, b, p)];
            int dr = r - channel(c, 0), dg = g - channel(c, 1), db = b - channel(c, 2);
            sum += dr * dr + dg * dg + db * db;
            samples++;
        }
        return sum / Math.max(1, samples);
    }

    private static final class Box {
        List<Integer> colors;
        int axis, range, weight;

        Box(List<Integer> colors, int[] hist) {
            this.colors = colors;
            for (int axis = 0; axis < 3; axis++) {
                int lo = 255, hi = 0;
                for (int c : colors) {
                    int v = channel(c, axis);
                    lo = Math.min(lo, v);
                    hi = Math.max(hi, v);
                }
                if (hi - lo > range) {
                    range = hi - lo;
                    this.axis = axis;
                }
            }
            for (int c : colors) weight += hist[c];
        }
    }

    public static int[] palette(byte[] rgb, int[] previous) {
        int[] hist = new int[4096];
        for (int i = 0; i < rgb.length; i += 3) {
            int c =
                    nibble(rgb[i] & 255) << 4
                            | nibble(rgb[i + 1] & 255) << 8
                            | nibble(rgb[i + 2] & 255);
            hist[c]++;
        }
        List<Integer> colors = new ArrayList<>();
        for (int c = 1; c < 4096; c++) if (hist[c] > 0) colors.add(c);
        List<Box> boxes = new ArrayList<>();
        if (!colors.isEmpty()) boxes.add(new Box(colors, hist));
        while (boxes.size() < 15) {
            Box split = null;
            for (Box box : boxes)
                if (box.colors.size() > 1
                        && (split == null
                                || (long) box.weight * box.range
                                        > (long) split.weight * split.range)) split = box;
            if (split == null) break;
            final int axis = split.axis;
            split.colors.sort(Comparator.comparingInt(c -> channel(c, axis)));
            int half = split.weight / 2, acc = 0, cut = 1;
            for (int i = 0; i < split.colors.size() - 1; i++) {
                acc += hist[split.colors.get(i)];
                cut = i + 1;
                if (acc >= half) break;
            }
            boxes.remove(split);
            boxes.add(new Box(new ArrayList<>(split.colors.subList(0, cut)), hist));
            boxes.add(
                    new Box(new ArrayList<>(split.colors.subList(cut, split.colors.size())), hist));
        }
        int[] fresh = new int[16];
        int at = 1;
        for (Box box : boxes) {
            long r = 0, g = 0, b = 0;
            for (int c : box.colors) {
                r += (long) channel(c, 0) * hist[c];
                g += (long) channel(c, 1) * hist[c];
                b += (long) channel(c, 2) * hist[c];
            }
            fresh[at++] =
                    nibble((int) (r / box.weight)) << 4
                            | nibble((int) (g / box.weight)) << 8
                            | nibble((int) (b / box.weight));
        }
        if (previous == null) return fresh;
        int[] stable = new int[16];
        boolean[] used = new boolean[16];
        used[0] = true;
        for (int i = 1; i < 16; i++) {
            int best = -1, score = Integer.MAX_VALUE;
            for (int j = 1; j < 16; j++)
                if (!used[j]) {
                    int d = distance(previous[i], fresh[j]);
                    if (d < score) {
                        score = d;
                        best = j;
                    }
                }
            stable[i] = fresh[best];
            used[best] = true;
        }
        return stable;
    }

    private static final int[] BAYER = {0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5};

    public static PlusVideoCodec.Frame frame(byte[] rgb, int[] palette, boolean dither) {
        if (rgb.length != 96000) throw new IllegalArgumentException("Expected 160x200 RGB24");
        byte[] screen = new byte[16384];
        int[] pen = new int[32000];
        for (int y = 0; y < 200; y++)
            for (int x = 0; x < 160; x++) {
                int at = (y * 160 + x) * 3,
                        r = rgb[at] & 255,
                        g = rgb[at + 1] & 255,
                        b = rgb[at + 2] & 255,
                        offset =
                                dither && (r | g | b) != 0
                                        ? BAYER[(y & 3) * 4 + (x & 3)] * 2 - 15
                                        : 0;
                pen[y * 160 + x] =
                        nearest(
                                Math.max(0, Math.min(255, r + offset)),
                                Math.max(0, Math.min(255, g + offset)),
                                Math.max(0, Math.min(255, b + offset)),
                                palette);
            }
        for (int y = 0; y < 200; y++)
            for (int x = 0; x < 80; x++) {
                int a = pen[y * 160 + x * 2], b = pen[y * 160 + x * 2 + 1];
                int packed =
                        (a & 1) << 7
                                | (a & 2) << 2
                                | (a & 4) << 3
                                | (a & 8) >> 2
                                | (b & 1) << 6
                                | (b & 2) << 1
                                | (b & 4) << 2
                                | (b & 8) >> 3;
                screen[(y & 7) * 2048 + (y >> 3) * 80 + x] = (byte) packed;
            }
        return new PlusVideoCodec.Frame(screen, palette);
    }

    public static void writeAtomic(Path output, byte[] data) throws IOException {
        Path absolute = output.toAbsolutePath(), parent = absolute.getParent();
        if (parent == null) throw new IOException("Invalid output path");
        Path temp = Files.createTempFile(parent, "jemu-video-", ".tmp");
        try {
            Files.write(temp, data);
            try {
                Files.move(
                        temp,
                        absolute,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, absolute, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
