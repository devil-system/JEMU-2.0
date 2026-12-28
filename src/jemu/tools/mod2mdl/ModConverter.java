/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Java 8 port of Prodatron's three-channel MOD-CONV conversion rules.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.mod2mdl;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Java 8 port of Prodatron's three-channel MOD-CONV conversion rules. */
public final class ModConverter {
    private static final int[] PERIODS = {
        856, 808, 762, 720, 678, 640, 604, 570, 538, 508, 480, 453, 428, 404, 381, 360, 339, 320,
        302, 285, 269, 254, 240, 226, 214, 202, 190, 180, 170, 160, 151, 143, 135, 127, 120, 113
    };

    public static final class Module {
        public final String title;
        public final int instruments, positions, patterns, referencedPatterns, sampleBytes, header;
        public final byte[] bytes;
        public final int[] lengths, volumes, loops, loopLengths, orders;
        public final String[] names;

        private Module(byte[] source) throws IOException {
            bytes = source.clone();
            if (bytes.length < 600)
                throw new IOException("MOD is shorter than a SoundTracker header.");
            String marker = bytes.length >= 1084 ? text(bytes, 1080, 4) : "";
            if (marker.equals("M.K.")
                    || marker.equals("M!K!")
                    || marker.equals("FLT4")
                    || marker.equals("4CHN")) {
                instruments = 31;
                header = 1084;
            } else if (marker.matches("[0-9]+CH[N]?") || marker.equals("FLT8"))
                throw new IOException("Only 4-channel MOD files are supported.");
            else {
                instruments = 15;
                header = 600;
            }
            title = text(bytes, 0, 20);
            lengths = new int[instruments];
            volumes = new int[instruments];
            loops = new int[instruments];
            loopLengths = new int[instruments];
            names = new String[instruments];
            int total = 0;
            for (int i = 0; i < instruments; i++) {
                int at = 20 + 30 * i;
                names[i] = text(bytes, at, 22);
                lengths[i] = be16(bytes, at + 22) * 2;
                volumes[i] = Math.min(64, bytes[at + 25] & 255);
                loops[i] = be16(bytes, at + 26) * 2;
                loopLengths[i] = be16(bytes, at + 28) * 2;
                total += lengths[i];
            }
            int orderAt = 20 + 30 * instruments;
            positions = bytes[orderAt] & 255;
            if (positions < 1 || positions > 128)
                throw new IOException("Invalid MOD order count: " + positions);
            orders = new int[128];
            int max = 0;
            for (int i = 0; i < 128; i++) {
                orders[i] = bytes[orderAt + 2 + i] & 255;
                if (i < positions) {
                    if (orders[i] > 127) throw new IOException("Invalid MOD pattern index");
                    max = Math.max(max, orders[i]);
                }
            }
            referencedPatterns = max + 1;
            int patternArea = bytes.length - header - total;
            patterns =
                    patternArea >= referencedPatterns * 1024 && patternArea % 1024 == 0
                            ? patternArea / 1024
                            : referencedPatterns;
            sampleBytes = total;
            long required = header + patterns * 1024L + total;
            if (required > bytes.length)
                throw new IOException(
                        "Truncated MOD: expected "
                                + required
                                + " bytes, found "
                                + bytes.length
                                + ".");
        }
    }

    public static final class Options {
        public int omittedChannel = 2; // Channel 3, as requested for fizz.mod.
        public int mixInto = -1; // Original CLRKAN: copy omitted notes into empty target cells.
        public boolean halfRate, integrateVolumes, extended = true;
        public boolean[] excludedInstruments;
    }

    public static final class Result {
        public final byte[] bytes;
        public final int samples, sampleBytes, patterns;
        public final List<String> warnings;

        Result(byte[] bytes, int samples, int sampleBytes, int patterns, Set<String> warnings) {
            this.bytes = bytes;
            this.samples = samples;
            this.sampleBytes = sampleBytes;
            this.patterns = patterns;
            this.warnings = Collections.unmodifiableList(new ArrayList<String>(warnings));
        }
    }

    public static Module read(byte[] source) throws IOException {
        return new Module(source);
    }

    public static Result convert(Module m, String fileName, Options o) throws IOException {
        if (o.omittedChannel < 0 || o.omittedChannel > 3 || o.mixInto < -1 || o.mixInto > 2)
            throw new IOException("Invalid channel selection");
        if (m.positions > 96)
            throw new IOException("Digitracker supports at most 96 song positions.");
        int patterns = 0;
        for (int i = 0; i < m.positions; i++) patterns = Math.max(patterns, m.orders[i] + 1);
        if (patterns > (o.extended ? 64 : 34))
            throw new IOException(
                    o.extended
                            ? "Digitracker512k supports at most 64 patterns."
                            : "Legacy Digitracker supports at most 34 patterns.");
        int[] map = new int[m.instruments];
        Arrays.fill(map, -1);
        int count = 0, total = 0;
        Set<String> warnings = new LinkedHashSet<String>();
        boolean[] used = new boolean[m.instruments];
        for (int p = 0; p < patterns; p++)
            for (int row = 0; row < 64; row++)
                for (int channel = 0; channel < 4; channel++)
                    if (channel != o.omittedChannel || o.mixInto >= 0) {
                        int at = headerCell(m, p, row, channel),
                                id = (m.bytes[at] & 240) | ((m.bytes[at + 2] & 240) >>> 4);
                        if (id > 0 && id <= used.length) used[id - 1] = true;
                    }
        List<byte[]> pcm = new ArrayList<byte[]>();
        List<Integer> originals = new ArrayList<Integer>();
        List<Integer> repeatStarts = new ArrayList<Integer>(),
                repeatLengths = new ArrayList<Integer>();
        int skipped = 0, removed = 0, merged = 0;
        for (int i = 0; i < m.instruments; i++)
            if (m.lengths[i] > 0) {
                if (o.excludedInstruments != null
                        && i < o.excludedInstruments.length
                        && o.excludedInstruments[i]) {
                    removed++;
                    continue;
                }
                if (!used[i]) {
                    skipped++;
                    continue;
                }
                byte[] wave = samplePCM(m, i, o);
                int length = wave.length, factor = o.halfRate ? 2 : 1;
                int repeat = Math.min(length, m.loops[i] / factor),
                        loop = Math.min(length - repeat, m.loopLengths[i] / factor);
                if (m.loopLengths[i] <= 2) {
                    loop = 0;
                    repeat = 0;
                }
                int duplicate = -1;
                for (int n = 0; n < pcm.size(); n++)
                    if (repeatStarts.get(n) == repeat
                            && repeatLengths.get(n) == loop
                            && Arrays.equals(pcm.get(n), wave)) {
                        duplicate = n;
                        break;
                    }
                if (duplicate >= 0) {
                    map[i] = duplicate;
                    merged++;
                    continue;
                }
                map[i] = pcm.size();
                pcm.add(wave);
                originals.add(i);
                repeatStarts.add(repeat);
                repeatLengths.add(loop);
            }
        count = pcm.size();
        if (count > 16)
            throw new IOException(
                    "The selected channels still need "
                            + count
                            + " distinct instruments (maximum 16). Uncheck instruments in the Include column or remove a channel.");
        if (skipped > 0) warnings.add(skipped + " unused instruments omitted.");
        if (removed > 0) warnings.add(removed + " instruments excluded; their notes are silenced.");
        if (merged > 0)
            warnings.add(merged + " identical converted samples with matching loops merged.");
        int[] convertedLengths = new int[16], bankUse = new int[8];
        if (o.extended) bankUse[0] = 64 * 96 * 9; // Same first-fit reservation as the player.
        for (int n = 0; n < count; n++) {
            int length = pcm.get(n).length;
            if (length > 0xfc00)
                throw new IOException(
                        "Instrument "
                                + (originals.get(n) + 1)
                                + " exceeds 63 KB; try 1:2 resampling.");
            if (o.extended) {
                boolean fit = false;
                for (int b = 0; b < 8; b++)
                    if (bankUse[b] + length <= 0xfc00) {
                        bankUse[b] += length;
                        fit = true;
                        break;
                    }
                if (!fit)
                    throw new IOException(
                            "Samples do not fit the 512-KB expansion after reserving 54 KB for patterns; try 1:2 resampling.");
            }
            convertedLengths[n] = length;
            total += length;
        }
        if (!o.extended && total >= 0xfc00)
            throw new IOException(
                    "Legacy MDL sample data must be below 63 KB. Select Digitracker512k.");
        byte[] data = new byte[512 + patterns * 576];
        name(data, 0, fileName);
        Arrays.fill(data, 8, 136, (byte) 32);
        for (int i = 0; i < m.positions; i++) data[136 + 2 * i] = (byte) m.orders[i];
        for (int n = 0; n < count; n++) {
            name(data, 8 + 8 * n, m.names[originals.get(n)]);
            le16(data, 328 + 6 * n, convertedLengths[n]);
            le16(data, 330 + 6 * n, repeatStarts.get(n));
            le16(data, 332 + 6 * n, repeatLengths.get(n));
        }
        data[424] = (byte) m.positions;
        data[425] = 64;
        data[426] = 0;
        data[427] = 6;
        data[428] = (byte) (o.halfRate ? 0 : 12);
        data[429] = 1;
        int[] lastSamples = new int[3], sourceSamples = new int[4];
        if (m.patterns > m.referencedPatterns)
            warnings.add(
                    "Unreferenced stored patterns were skipped; their bytes were preserved when locating the samples.");
        for (int p = 0; p < patterns; p++)
            for (int row = 0; row < 64; row++) {
                int output = 512 + p * 576 + row * 9, voice = 0;
                for (int channel = 0; channel < 4; channel++) {
                    int at = headerCell(m, p, row, channel),
                            sample = (m.bytes[at] & 240) | ((m.bytes[at + 2] & 240) >>> 4);
                    if (sample > 0 && sample <= m.instruments) sourceSamples[channel] = sample;
                }
                for (int channel = 0; channel < 4; channel++)
                    if (channel != o.omittedChannel) {
                        cell(
                                m,
                                headerCell(m, p, row, channel),
                                sourceSamples[channel],
                                data,
                                output + 3 * voice,
                                voice,
                                lastSamples,
                                map,
                                o,
                                warnings);
                        voice++;
                    }
                int dropped = headerCell(m, p, row, o.omittedChannel);
                boolean copiedDropped = false;
                if (o.mixInto >= 0) {
                    int dest = output + 3 * o.mixInto,
                            targetChannel =
                                    o.mixInto >= o.omittedChannel ? o.mixInto + 1 : o.mixInto,
                            target = headerCell(m, p, row, targetChannel);
                    boolean emptySource =
                            m.bytes[target] == 0
                                    && m.bytes[target + 1] == 0
                                    && m.bytes[target + 2] == 0
                                    && m.bytes[target + 3] == 0;
                    if ((data[dest] == 0 || data[dest] == 37 && emptySource)
                            && data[dest + 1] == 0
                            && data[dest + 2] == 0) {
                        cell(
                                m,
                                dropped,
                                sourceSamples[o.omittedChannel],
                                data,
                                dest,
                                o.mixInto,
                                lastSamples,
                                map,
                                o,
                                warnings);
                        copiedDropped = true;
                    }
                }
                if (!copiedDropped) {
                    int effect = m.bytes[dropped + 2] & 15, param = m.bytes[dropped + 3] & 255;
                    boolean global =
                            effect == 15
                                    || effect == 11
                                    || effect == 13
                                    || effect == 14
                                            && (param >> 4 == 4
                                                    || param >> 4 == 5
                                                    || param >> 4 == 6
                                                    || param >> 4 == 14);
                    if (global)
                        for (int v = 0; v < 3; v++) {
                            int at = output + 3 * v;
                            if ((data[at + 1] & 15) == 0 && data[at + 2] == 0) {
                                data[at + 1] |= (byte) effect;
                                data[at + 2] = (byte) param;
                                break;
                            }
                        }
                }
            }
        ByteArrayOutputStream samples = new ByteArrayOutputStream(total);
        for (byte[] wave : pcm) samples.write(wave);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (o.extended) output.write("D512".getBytes(StandardCharsets.US_ASCII));
        output.write(data.length);
        output.write(data.length >>> 8);
        if (!o.extended) {
            output.write(total);
            output.write(total >>> 8);
        }
        output.write(data);
        output.write(samples.toByteArray());
        return new Result(output.toByteArray(), count, total, patterns, warnings);
    }

    private static int headerCell(Module m, int pattern, int row, int channel) {
        return m.header + pattern * 1024 + row * 16 + channel * 4;
    }

    public static byte[] samplePCM(Module m, int instrument, Options o) {
        int source = m.header + m.patterns * 1024;
        for (int i = 0; i < instrument; i++) source += m.lengths[i];
        byte[] wave = new byte[o.halfRate ? m.lengths[instrument] / 2 : m.lengths[instrument]];
        for (int n = 0, j = 0; n < wave.length; n++, j += o.halfRate ? 2 : 1) {
            int value = (m.bytes[source + j] ^ 128) & 255;
            if (o.halfRate) value = (value + ((m.bytes[source + j + 1] ^ 128) & 255)) / 2;
            value >>= 1;
            if (o.integrateVolumes) {
                int volume = m.volumes[instrument];
                value =
                        value < 64
                                ? Math.min(64, value + 64 - volume)
                                : Math.max(64, value - 64 + volume);
            }
            wave[n] = (byte) value;
        }
        return wave;
    }

    private static void cell(
            Module m,
            int source,
            int inheritedSample,
            byte[] out,
            int dest,
            int voice,
            int[] last,
            int[] map,
            Options o,
            Set<String> warnings) {
        int period = (m.bytes[source] & 15) * 256 + (m.bytes[source + 1] & 255), note = 0;
        if (period != 0) {
            for (int i = 0; i < PERIODS.length; i++)
                if (PERIODS[i] == period) {
                    note = i + 1;
                    break;
                }
            if (note == 0)
                warnings.add("Some periods are outside the original 36-note conversion table.");
        }
        out[dest] = (byte) note;
        int sample = (m.bytes[source] & 240) | ((m.bytes[source + 2] & 240) >>> 4);
        if (sample > 0 || note > 0)
            last[voice] =
                    inheritedSample > 0 && inheritedSample <= map.length
                            ? map[inheritedSample - 1]
                            : -1;
        if (last[voice] < 0) {
            out[dest] = 37;
        } // Native MDL note-off: zero frequency / silence prefix.
        else if (sample > 0 || note > 0) out[dest + 1] = (byte) (last[voice] << 4);
        int fx = m.bytes[source + 2] & 15, value = m.bytes[source + 3] & 255;
        if (last[voice] < 0 && fx != 11 && fx != 13 && fx != 15 && fx != 14) return;
        if (fx >= 1 && fx <= 3) value = (value + 1) / 2;
        else if (fx == 4) {
            warnings.add("Effect 4 (vibrato) is omitted, matching the original converter.");
            return;
        } else if (fx >= 5 && fx <= 10 && fx != 9) {
            if (value != 0)
                warnings.add("Effects 5–8 and A are omitted, matching the original converter.");
            return;
        }
        if (fx == 9 && o.halfRate) value >>= 1;
        if (fx == 15 && value >= 32)
            warnings.add(
                    "BPM changes above 31 are not supported by the original Digitracker player.");
        out[dest + 1] |= (byte) fx;
        out[dest + 2] = (byte) value;
    }

    private static int be16(byte[] b, int at) {
        return (b[at] & 255) * 256 + (b[at + 1] & 255);
    }

    private static void le16(byte[] b, int at, int n) {
        b[at] = (byte) n;
        b[at + 1] = (byte) (n >>> 8);
    }

    private static String text(byte[] b, int at, int n) {
        return new String(b, at, n, StandardCharsets.ISO_8859_1).replace('\0', ' ').trim();
    }

    private static void name(byte[] b, int at, String raw) {
        String s = raw.toUpperCase(Locale.ROOT);
        if (s.startsWith("ST-") && s.length() >= 6) s = s.substring(6);
        s = s.replaceAll("[^A-Z0-9#$&'\\-^@+`\"]", "");
        Arrays.fill(b, at, at + 8, (byte) 32);
        byte[] text = s.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(text, 0, b, at, Math.min(8, text.length));
    }
}
