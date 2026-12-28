/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Event-driven cassette player for the Electron ULA input.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.electron;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * Event-driven cassette player for the Electron ULA input.
 *
 * <p>The player deliberately produces a cassette level, rather than placing bytes directly in the
 * CPU or MOS. ElectronULA then performs the same 1200/2400 Hz pulse decoding that the hardware
 * does. This keeps cassette loading on the normal CPU/IRQ path and avoids sleeps or frame-rate
 * hacks.
 *
 * <p>The common UEF chunks (0100, 0102, 0104, 0110, 0111, 0112, 0113 and 0116) and CSW 1.x/2.x
 * RLE/Z-RLE images are supported. WAV files are intentionally not accepted: an analogue WAV front
 * end needs a separate level detector and is not equivalent to a digital UEF/CSW pulse image.
 */
public final class ElectronTape {

    private static final int ULA_CLOCK = 16_000_000;
    private static final int DEFAULT_FREQUENCY = 1200;
    private static final int MAX_SEGMENTS = 4_000_000;

    private static final class Segment {

        final boolean level;
        final int cycles;

        Segment(boolean level, int cycles) {
            this.level = level;
            this.cycles = Math.max(1, cycles);
        }
    }

    private final List<Segment> segments = new ArrayList<Segment>();
    private ElectronULA ula;
    private int segmentIndex;
    private int segmentOffset;
    private boolean inserted;
    private boolean paused;
    private String imageName;

    public void connect(ElectronULA ula) {
        this.ula = ula;
    }

    public void load(byte[] image, String name) throws IOException {
        if (image == null || image.length == 0) {
            throw new IOException("Empty Electron tape image: " + name);
        }
        segments.clear();
        segmentIndex = 0;
        segmentOffset = 0;
        imageName = name;
        if (isCsw(image)) {
            parseCSW(image);
        } else {
            parseUEF(image);
        }
        if (segments.isEmpty()) {
            throw new IOException("Electron tape contains no playable pulses: " + name);
        }
        inserted = true;
        paused = false;
        if (ula != null) {
            ula.setTapeInput(false);
        }
    }

    public void eject() {
        segments.clear();
        segmentIndex = 0;
        segmentOffset = 0;
        inserted = false;
        imageName = null;
        if (ula != null) {
            ula.setTapeInput(false);
        }
    }

    public void rewind() {
        segmentIndex = 0;
        segmentOffset = 0;
        if (ula != null) {
            ula.setTapeInput(false);
        }
    }

    int noise;
    boolean playtape = false;

    public int getNoise() {
        if (!playtape) {
            return 0;
        }
        return noise;
    }

    /** Advance the tape by ULA pixel clocks; called from Electron.cycle(). */
    public void tick(int pixelClocks) {
        if (paused || ula == null || !inserted || !ula.isMotorOn() || !ula.isTapeInputEnabled()) {
            playtape = false;
            if (ula != null) {
                ula.setTapeInput(false);
            }
            return;
        }
        int clocks = pixelClocks;
        while (clocks > 0 && segmentIndex < segments.size()) {
            playtape = true;
            Segment segment = segments.get(segmentIndex);
            ula.setTapeInput(segment.level);
            noise = segment.level ? 0x30 : 0;
            int available = segment.cycles - segmentOffset;
            int used = Math.min(available, clocks);
            segmentOffset += used;
            clocks -= used;
            if (segmentOffset >= segment.cycles) {
                segmentIndex++;
                segmentOffset = 0;
            }
        }
        if (segmentIndex >= segments.size()) {
            ula.setTapeInput(false);
            playtape = false;
        }
    }

    public boolean isInserted() {
        return inserted;
    }

    public String getImageName() {
        return imageName;
    }

    private void parseUEF(byte[] source) throws IOException {
        byte[] data = source;
        if (source.length >= 2 && (source[0] & 0xff) == 0x1f && (source[1] & 0xff) == 0x8b) {
            data = gunzip(source);
        }
        byte[] magic = new byte[] {'U', 'E', 'F', ' ', 'F', 'i', 'l', 'e', '!', 0};
        if (data.length < 12 || !startsWith(data, magic)) {
            throw new IOException("Not an Electron UEF or CSW image");
        }

        double frequency = DEFAULT_FREQUENCY;
        int position = 12;
        while (position + 6 <= data.length) {
            int id = le16(data, position);
            long lengthLong = le32(data, position + 2);
            position += 6;
            if (lengthLong > data.length - position || lengthLong > Integer.MAX_VALUE) {
                throw new IOException("Invalid UEF chunk length");
            }
            int length = (int) lengthLong;
            int end = position + length;
            switch (id) {
                case 0x0100:
                    for (int i = position; i < end; i++) {
                        appendByte(data[i] & 0xff, 8, 0, 1, frequency);
                    }
                    break;
                case 0x0102:
                    if (length > 0) {
                        int unused = data[position] & 0xff;
                        int bits = Math.max(0, length * 8 - 8 - unused);
                        appendRawBits(data, position + 1, bits, frequency);
                    }
                    break;
                case 0x0104:
                    if (length >= 3) {
                        int dataBits = data[position] & 0xff;
                        int parity = data[position + 1] & 0xff;
                        int stop = (byte) data[position + 2];
                        for (int i = position + 3; i < end; i++) {
                            appendByte(data[i] & 0xff, dataBits, parity, stop, frequency);
                        }
                    }
                    break;
                case 0x0110:
                    if (length >= 2) {
                        appendCarrier(le16(data, position), frequency);
                    }
                    break;
                case 0x0111:
                    if (length >= 4) {
                        appendCarrier(le16(data, position), frequency);
                        appendByte(0xaa, 8, 0, 1, frequency);
                        appendCarrier(le16(data, position + 2), frequency);
                    }
                    break;
                case 0x0112:
                    if (length >= 2) {
                        appendLow(secondsToCycles(le16(data, position) / (frequency * 2.0)));
                    }
                    break;
                case 0x0113:
                    if (length >= 4) {
                        int bits =
                                (data[position] & 0xff)
                                        | ((data[position + 1] & 0xff) << 8)
                                        | ((data[position + 2] & 0xff) << 16)
                                        | ((data[position + 3] & 0xff) << 24);
                        float changed = Float.intBitsToFloat(bits);
                        if (changed > 1.0f && changed < 100000.0f) {
                            frequency = changed;
                        }
                    }
                    break;
                case 0x0116:
                    if (length >= 4) {
                        int bits =
                                (data[position] & 0xff)
                                        | ((data[position + 1] & 0xff) << 8)
                                        | ((data[position + 2] & 0xff) << 16)
                                        | ((data[position + 3] & 0xff) << 24);
                        float seconds = Float.intBitsToFloat(bits);
                        if (seconds > 0.0f && seconds < 3600.0f) {
                            appendLow(secondsToCycles(seconds));
                        }
                    }
                    break;
                default:
                    // Metadata, security waves and unknown extension chunks
                    // are skipped without disturbing the event clock.
                    break;
            }
            position = end;
        }
    }

    private void appendByte(int value, int dataBits, int parity, int stopBits, double frequency) {
        appendBit(0, frequency); // Electron UART start bit
        int parityValue = 0;
        for (int bit = 0; bit < dataBits && bit < 8; bit++) {
            int valueBit = (value >> bit) & 1;
            appendBit(valueBit, frequency);
            parityValue ^= valueBit;
        }
        if (parity == 'E' || parity == 'e') {
            appendBit(parityValue, frequency);
        }
        if (parity == 'O' || parity == 'o') {
            appendBit(parityValue ^ 1, frequency);
        }
        int count = stopBits < 0 ? -stopBits : stopBits;
        if (count == 0) {
            count = 1;
        }
        for (int bit = 0; bit < count; bit++) {
            appendBit(1, frequency);
        }
    }

    private void appendRawBits(byte[] data, int offset, int bitCount, double frequency) {
        for (int bit = 0; bit < bitCount; bit++) {
            int value = (data[offset + (bit >> 3)] >> (bit & 7)) & 1;
            appendBit(value, frequency);
        }
    }

    private void appendBit(int bit, double frequency) {
        // Electron tape stores a zero as one base-frequency cycle and a one
        // as two half-cycles at twice that frequency.  The ULA ignores the
        // second short pulse of a one bit.
        if (bit == 0) {
            appendWave(frequency);
        } else {
            appendWave(frequency * 2.0);
            appendWave(frequency * 2.0);
        }
    }

    private void appendCarrier(int waves, double frequency) {
        int count = Math.max(0, waves);
        for (int i = 0; i < count; i++) {
            appendWave(frequency * 2.0);
        }
    }

    private void appendWave(double waveFrequency) {
        int half = (int) Math.max(1, Math.round(ULA_CLOCK / (2.0 * waveFrequency)));
        appendSegment(true, half);
        appendSegment(false, half);
    }

    private void appendLow(int cycles) {
        if (cycles > 0) {
            appendSegment(false, cycles);
        }
    }

    private void appendSegment(boolean level, int cycles) {
        if (cycles <= 0) {
            return;
        }
        if (segments.size() >= MAX_SEGMENTS) {
            throw new IllegalArgumentException("Electron tape image is too large");
        }
        if (!segments.isEmpty()) {
            Segment last = segments.get(segments.size() - 1);
            if (last.level && level || !last.level && !level) {
                long merged = (long) last.cycles + cycles;
                segments.set(
                        segments.size() - 1,
                        new Segment(level, (int) Math.min(Integer.MAX_VALUE, merged)));
                return;
            }
        }
        segments.add(new Segment(level, cycles));
    }

    private void parseCSW(byte[] data) throws IOException {
        if (data.length < 0x20) {
            throw new IOException("Short CSW header");
        }
        int major = data[0x17] & 0xff;
        int sampleRate;
        int compression;
        int flags;
        int position;
        if (major >= 2) {
            sampleRate = (int) le32(data, 0x19);
            compression = data[0x21] & 0xff;
            flags = data[0x22] & 0xff;
            position = 0x34 + (data[0x23] & 0xff);
        } else {
            sampleRate = le16(data, 0x19);
            compression = data[0x1b] & 0xff;
            flags = data[0x1c] & 0xff;
            position = 0x20;
        }
        if (sampleRate <= 0 || position > data.length) {
            throw new IOException("Invalid CSW header");
        }
        byte[] pulses;
        if (compression == 1) {
            pulses = copyOfRange(data, position, data.length);
        } else if (compression == 2) {
            pulses =
                    readAll(
                            new InflaterInputStream(
                                    new ByteArrayInputStream(
                                            data, position, data.length - position)));
        } else {
            throw new IOException("Unsupported CSW compression: " + compression);
        }
        boolean level = (flags & 1) != 0;
        int positionInPulses = 0;
        while (positionInPulses < pulses.length) {
            int count = pulses[positionInPulses++] & 0xff;
            long samples;
            if (count == 0) {
                if (positionInPulses + 4 > pulses.length) {
                    break;
                }
                samples = le32(pulses, positionInPulses);
                positionInPulses += 4;
            } else {
                samples = count;
            }
            long cycles = Math.max(1L, Math.round(samples * (double) ULA_CLOCK / sampleRate));
            appendSegment(level, (int) Math.min(Integer.MAX_VALUE, cycles));
            level = !level;
        }
    }

    private static boolean isCsw(byte[] data) {
        byte[] magic =
                new byte[] {
                    'C', 'o', 'm', 'p', 'r', 'e', 's', 's', 'e', 'd', ' ', 'S', 'q', 'u', 'a', 'r',
                    'e', ' ', 'W', 'a', 'v', 'e'
                };
        return startsWith(data, magic);
    }

    private static byte[] gunzip(byte[] data) throws IOException {
        return readAll(new GZIPInputStream(new ByteArrayInputStream(data)));
    }

    private static byte[] readAll(java.io.InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            output.write(buffer, 0, count);
        }
        input.close();
        return output.toByteArray();
    }

    private static byte[] copyOfRange(byte[] data, int from, int to) {
        byte[] result = new byte[to - from];
        System.arraycopy(data, from, result, 0, result.length);
        return result;
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static int le16(byte[] data, int offset) {
        return (data[offset] & 0xff) | ((data[offset + 1] & 0xff) << 8);
    }

    private static long le32(byte[] data, int offset) {
        return (data[offset] & 0xffL)
                | ((data[offset + 1] & 0xffL) << 8)
                | ((data[offset + 2] & 0xffL) << 16)
                | ((data[offset + 3] & 0xffL) << 24);
    }

    private static int secondsToCycles(double seconds) {
        if (seconds <= 0.0) {
            return 0;
        }
        return (int) Math.min(Integer.MAX_VALUE, Math.round(seconds * ULA_CLOCK));
    }

    public void setPaused(boolean value) {
        paused = value;
    }

    public boolean isPaused() {
        return paused;
    }

    public int getProgress() {
        return segments.isEmpty() ? 0 : (int) ((long) segmentIndex * 100 / segments.size());
    }
}
