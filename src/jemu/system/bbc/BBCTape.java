/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Digital cassette transport for the BBC Micro serial ULA and 6850 ACIA.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.bbc;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * Digital cassette transport for the BBC Micro serial ULA and 6850 ACIA.
 *
 * <p>The BBC cassette connector carries a 1200/2400 Hz FSK signal. UEF data chunks are converted to
 * the corresponding serial bit stream and are then clocked into the ACIA only while the cassette
 * motor and cassette input are enabled. CSW files are reduced from their recorded pulse lengths to
 * the same bit stream. No host sleeps or direct memory loading is used.
 */
public final class BBCTape {

    private static final int CPU_CLOCK = 2_000_000;
    private static final double DEFAULT_BAUD = 1200.0;
    private static final int MAX_EVENTS = 4_000_000;

    private static final class Event {
        final int bit; // 0/1: serial bit, -1: no serial bit
        final int cycles;
        final boolean carrier; // physical 2400 Hz carrier is present

        Event(int bit, int cycles) {
            this(bit, cycles, false);
        }

        Event(int bit, int cycles, boolean carrier) {
            this.bit = bit;
            this.cycles = Math.max(1, cycles);
            this.carrier = carrier;
        }
    }

    /** Receives one demodulated cassette bit at a time. */
    public interface BitReceiver {
        void receiveBit(int bit);
    }

    private final List<Event> events = new ArrayList<Event>();
    private BitReceiver receiver;
    private int eventIndex;
    private int eventOffset;
    private boolean inserted;
    private boolean paused;
    private boolean motorOn;
    private boolean cassetteEnabled;
    private String imageName;

    public void connect(BitReceiver receiver) {
        this.receiver = receiver;
    }

    public void load(byte[] image, String name) throws IOException {
        if (image == null || image.length == 0) {
            throw new IOException("Empty BBC tape image: " + name);
        }
        events.clear();
        eventIndex = 0;
        eventOffset = 0;
        imageName = name;
        if (isCSW(image)) {
            parseCSW(image);
        } else {
            parseUEF(image);
        }
        if (events.isEmpty()) {
            throw new IOException("BBC tape contains no playable data: " + name);
        }
        inserted = true;
        paused = false;
        motorOn = false;
        cassetteEnabled = false;
    }

    /** Stop and rewind playback without ejecting the image. */
    public void reset() {
        eventIndex = 0;
        eventOffset = 0;
        motorOn = false;
        cassetteEnabled = false;
    }

    public void eject() {
        events.clear();
        eventIndex = 0;
        eventOffset = 0;
        inserted = false;
        motorOn = false;
        cassetteEnabled = false;
        imageName = null;
    }

    public void setMotor(boolean on) {
        motorOn = on;
    }

    public void setCassetteEnabled(boolean enabled) {
        cassetteEnabled = enabled;
    }

    /** Advance the serial tape clock by BBC CPU cycles. */
    public void tick(int cycles) {
        if (paused || !inserted || !motorOn || !cassetteEnabled || receiver == null) {
            return;
        }
        int remaining = Math.max(0, cycles);
        while (remaining > 0 && eventIndex < events.size()) {
            Event event = events.get(eventIndex);
            int available = event.cycles - eventOffset;
            int used = Math.min(available, remaining);
            eventOffset += used;
            remaining -= used;
            if (eventOffset >= event.cycles) {
                eventOffset = 0;
                eventIndex++;
                if (event.bit >= 0) {
                    receiver.receiveBit(event.bit);
                }
            }
        }
    }

    public boolean isInserted() {
        return inserted;
    }

    public boolean isMotorOn() {
        return motorOn;
    }

    public boolean isCassetteEnabled() {
        return cassetteEnabled;
    }

    /** True while the transport still has a signal/data stream to play. */
    public boolean isActive() {
        return !paused && inserted && motorOn && cassetteEnabled && eventIndex < events.size();
    }

    /**
     * True while a UEF carrier tone is currently crossing the cassette input. The BBC MOS uses the
     * ACIA DCD indication to find this carrier before it accepts the following synchronisation
     * byte.
     */
    public boolean isCarrier() {
        return isActive() && events.get(eventIndex).carrier;
    }

    public String getImageName() {
        return imageName;
    }

    private void parseUEF(byte[] source) throws IOException {
        byte[] data = source;
        if (source.length >= 2 && (source[0] & 0xff) == 0x1f && (source[1] & 0xff) == 0x8b) {
            data = readAll(new GZIPInputStream(new ByteArrayInputStream(source)));
        }
        byte[] magic = new byte[] {'U', 'E', 'F', ' ', 'F', 'i', 'l', 'e', '!', 0};
        if (data.length < 12 || !startsWith(data, magic)) {
            throw new IOException("Not a BBC UEF or CSW image");
        }

        double frequency = DEFAULT_BAUD;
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
                        appendByte(data[i] & 0xff, 8, 'N', 1, frequency);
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
                    // A carrier is not a serial byte, but it is visible on
                    // ACIA DCD and is how MOS finds the start of a block.
                    if (length >= 2) {
                        appendCarrier(
                                Math.round(
                                        (double) le16(data, position)
                                                * CPU_CLOCK
                                                / (2.0 * frequency)));
                    }
                    break;
                case 0x0111:
                    if (length >= 4) {
                        appendCarrier(
                                Math.round(
                                        (double) le16(data, position)
                                                * CPU_CLOCK
                                                / (2.0 * frequency)));
                        appendByte(0xaa, 8, 'N', 1, frequency);
                        appendCarrier(
                                Math.round(
                                        (double) le16(data, position + 2)
                                                * CPU_CLOCK
                                                / (2.0 * frequency)));
                    }
                    break;
                case 0x0112:
                    if (length >= 2) {
                        // Integer gaps use the same 1/(2*base-frequency)
                        // time unit as carrier cycles, but carry no DCD.
                        appendGap(
                                Math.round(
                                        (double) le16(data, position)
                                                * CPU_CLOCK
                                                / (2.0 * frequency)));
                    }
                    break;
                case 0x0113:
                    if (length >= 4) {
                        int bits = (int) le32(data, position);
                        float changed = Float.intBitsToFloat(bits);
                        if (changed > 1.0f && changed < 100000.0f) {
                            frequency = changed;
                        }
                    }
                    break;
                case 0x0116:
                    if (length >= 4) {
                        int bits = (int) le32(data, position);
                        float seconds = Float.intBitsToFloat(bits);
                        if (seconds > 0.0f && seconds < 3600.0f) {
                            appendGap(Math.round(seconds * CPU_CLOCK));
                        }
                    }
                    break;
                default:
                    // Metadata and unsupported extension chunks do not carry
                    // serial data and are intentionally ignored.
                    break;
            }
            position = end;
        }
    }

    private void appendByte(int value, int dataBits, int parity, int stopBits, double frequency) {
        appendBit(0, frequency);
        int parityValue = 0;
        for (int bit = 0; bit < dataBits && bit < 8; bit++) {
            int valueBit = (value >> bit) & 1;
            appendBit(valueBit, frequency);
            parityValue ^= valueBit;
        }
        if (parity == 'E' || parity == 'e') {
            appendBit(parityValue, frequency);
        } else if (parity == 'O' || parity == 'o') {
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
        int cycles = (int) Math.max(1, Math.round(CPU_CLOCK / frequency));
        appendEvent(bit, cycles);
    }

    private void appendGap(long cycles) {
        if (cycles <= 0) {
            return;
        }
        appendEvent(-1, (int) Math.min(Integer.MAX_VALUE, cycles));
    }

    private void appendCarrier(long cycles) {
        if (cycles <= 0) {
            return;
        }
        appendEvent(-1, (int) Math.min(Integer.MAX_VALUE, cycles), true);
    }

    private void appendEvent(int bit, int cycles) {
        appendEvent(bit, cycles, false);
    }

    private void appendEvent(int bit, int cycles, boolean carrier) {
        if (cycles <= 0) {
            return;
        }
        if (events.size() >= MAX_EVENTS) {
            throw new IllegalArgumentException("BBC tape image is too large");
        }
        // Serial bits are clocked events even when two adjacent bits have
        // the same logical value; do not merge them. Only silent gaps may be
        // coalesced without losing a receiver clock edge.
        if (bit < 0 && !events.isEmpty()) {
            Event last = events.get(events.size() - 1);
            if (last.bit < 0 && last.carrier == carrier) {
                long merged = (long) last.cycles + cycles;
                events.set(
                        events.size() - 1,
                        new Event(-1, (int) Math.min(Integer.MAX_VALUE, merged), carrier));
                return;
            }
        }
        events.add(new Event(bit, cycles, carrier));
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
            if (data.length < 0x24) {
                throw new IOException("Short CSW 2.x header");
            }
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

        // A BBC 1200 baud bit is one 1200 Hz period.  A 2400 Hz mark has
        // four half-waves per bit and a 1200 Hz space has two.  Count the
        // transitions in each bit cell and reproduce the serial bit stream.
        double bitSamples = sampleRate / DEFAULT_BAUD;
        double cellEnd = bitSamples;
        double positionInCell = 0.0;
        int transitions = 0;
        int bitCycles = (int) Math.max(1, Math.round(CPU_CLOCK / DEFAULT_BAUD));
        boolean initialCarrier = true;
        long initialCarrierCycles = 0;
        int pulsePosition = 0;
        while (pulsePosition < pulses.length) {
            int count = pulses[pulsePosition++] & 0xff;
            long samples;
            if (count == 0) {
                if (pulsePosition + 4 > pulses.length) {
                    break;
                }
                samples = le32(pulses, pulsePosition);
                pulsePosition += 4;
            } else {
                samples = count;
            }
            double remaining = samples;
            while (remaining > 0.0) {
                double available = cellEnd - positionInCell;
                double used = Math.min(available, remaining);
                positionInCell += used;
                remaining -= used;
                if (positionInCell + 0.0001 >= cellEnd) {
                    int bit = transitions >= 3 ? 1 : 0;
                    if (initialCarrier && bit == 1) {
                        // CSW normally starts with a long 2400 Hz carrier.
                        // Do not feed that tone to the ACIA as data bits;
                        // expose it through DCD instead.
                        initialCarrierCycles += bitCycles;
                    } else {
                        if (initialCarrier) {
                            appendCarrier(initialCarrierCycles);
                            initialCarrier = false;
                        }
                        appendEvent(bit, bitCycles);
                    }
                    transitions = 0;
                    positionInCell = 0.0;
                    cellEnd = bitSamples;
                }
            }
            transitions++;
        }
        if (initialCarrier) {
            appendCarrier(initialCarrierCycles);
        }
    }

    private static boolean isCSW(byte[] data) {
        byte[] magic =
                new byte[] {
                    'C', 'o', 'm', 'p', 'r', 'e', 's', 's', 'e', 'd', ' ', 'S', 'q', 'u', 'a', 'r',
                    'e', ' ', 'W', 'a', 'v', 'e'
                };
        return startsWith(data, magic);
    }

    private static byte[] copyOfRange(byte[] data, int from, int to) {
        byte[] result = new byte[to - from];
        System.arraycopy(data, from, result, 0, result.length);
        return result;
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

    public void setPaused(boolean value) {
        paused = value;
    }

    public boolean isPaused() {
        return paused;
    }

    public void rewind() {
        eventIndex = eventOffset = 0;
    }

    public int getProgress() {
        return events.isEmpty() ? 0 : (int) ((long) eventIndex * 100 / events.size());
    }
}
