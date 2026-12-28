/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Virtual cassette drive for the Mattel Aquarius.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.aquarius;

import java.util.ArrayList;
import java.util.List;

/**
 * Virtual cassette drive for the Mattel Aquarius.
 *
 * <p>A .CAQ image is the raw byte stream exactly as the Aquarius ROM writes it to (and reads it
 * from) tape - it is NOT a memory image. MAME treats it the same way (formats/aquarius_caq.cpp):
 * the file bytes are replayed through the cassette input and the ROM's own CLOAD / CLOAD* routines
 * do all the parsing.
 *
 * <p>Tape encoding taken from the Aquarius ROM disassembly (see RevCurtisP's "Aquarius" repository,
 * aquarius-rom.lst):
 *
 * <p>WRBYTE ($1B8A) - each byte is framed as: 1 start bit (0), 8 data bits (MSB first), 2 stop bits
 * (1)
 *
 * <p>WRBITS ($1BA5) - each bit is written as two full square waves, i.e. 4 half-waves with the
 * levels 0,1,0,1. The half-wave length is L*16+15 Z80 cycles with L=64 for a '1' (mark: 1039
 * cycles, ~1723 Hz) and L=128 for a '0' (space: 2063 cycles, ~868 Hz).
 *
 * <p>RDBIT ($1B62) - the reader measures one full wave (positive + negative half) and compares it
 * against a threshold of 2633 cycles, so any reasonably accurate reproduction of the write timing
 * will decode.
 *
 * <p>Because the ROM does the parsing itself, this class supports everything the ROM supports:
 * BASIC files (CLOAD), numeric arrays / machine code blocks (CLOAD*), FinForm and FileForm data
 * files - with no knowledge about their internal structure.
 *
 * <p>Several images can be queued (like files recorded one after another on a real cassette): load
 * the BASIC part first, then the machine code part; the program's CLOAD* A picks up the second file
 * at RUN time.
 */
public class AquariusTape {

    // Half-wave lengths in Z80 T-states (from ROM routine WRBITS)
    protected static final int HALF_ONE = 64 * 16 + 15; // 1039 cycles - bit '1'
    protected static final int HALF_ZERO = 128 * 16 + 15; // 2063 cycles - bit '0'

    // Quiet leader before the first file and between queued files (Z80 cycles)
    protected static final int LEADER_SILENCE = 3579545 / 2;
    protected static final int GAP_SILENCE = 3579545 / 2;

    // If the ROM does not poll the tape port for this long, the tape motor is
    // considered stopped (about 5 video frames)
    protected static final long MOTOR_IDLE_CYCLES = 5L * 3579545 / 60;

    // Zero bytes appended after each image. The ROM writes a similar tail
    // (WRTAIL: 15 x $00); this also terminates CLOAD's "10 consecutive $00"
    // detection for images whose own tail was trimmed.
    protected static final int TAIL_ZEROS = 64;

    /** One queued image: raw CAQ bytes plus a display name. */
    protected static class Image {
        final byte[] data;
        final String name;

        Image(byte[] data, String name) {
            this.data = data;
            this.name = name;
        }
    }

    protected final List<Image> images = new ArrayList<Image>();

    // Pre-computed half-wave stream. levels[i] is the level (0/1) valid from
    // cycle edgeStart[i] (absolute) for durations[i] cycles. Both arrays are
    // rebuilt deterministically from 'images' whenever a new image is queued;
    // since earlier entries never change, the playback position stays valid.
    protected int[] durations = new int[0];
    protected byte[] levels = new byte[0];
    protected long edgeStart0 = 0; // absolute cycle at which half-wave 0 begins

    // Playback position (only ever moves forward, like a real tape)
    protected int pos = 0;
    protected long posStart = 0; // absolute cycle at which half-wave 'pos' began
    protected long lastQuery = -1; // cycle of the last tape poll (motor detect)
    protected int curLevel = 1; // current signal level (idle line is high)

    // ---------------------------------------------------------------------
    // Queue management
    // ---------------------------------------------------------------------

    /** Queue another CAQ image at the end of the tape and rewind. */
    public synchronized void insert(byte[] data, String name) {
        if (data == null || data.length == 0) {
            return;
        }
        images.add(new Image(data, name));
        rebuild();
        rewind();
    }

    /** Remove all images and rewind (eject). */
    public synchronized void clear() {
        images.clear();
        durations = new int[0];
        levels = new byte[0];
        pos = 0;
        posStart = 0;
        lastQuery = -1;
    }

    /** Rewind to the beginning of the tape, keeping the images. */
    public synchronized void rewind() {
        pos = 0;
        posStart = 0;
        lastQuery = -1; // re-arm "motor starts on first poll"
    }

    public synchronized boolean hasTape() {
        return !images.isEmpty();
    }

    public synchronized int getImageCount() {
        return images.size();
    }

    /** Names of the queued images, in tape order. */
    public synchronized String[] getImageNames() {
        String[] names = new String[images.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = images.get(i).name;
        }
        return names;
    }

    // ---------------------------------------------------------------------
    // Waveform generation
    // ---------------------------------------------------------------------

    protected void rebuild() {
        // ~882 half-waves per byte plus gaps; allocate a bit extra
        int worst = 16;
        for (Image img : images) {
            worst += (img.data.length + TAIL_ZEROS) * 11 * 4 + 8;
        }
        int[] newDurations = new int[worst];
        byte[] newLevels = new byte[worst];
        int n = 0;
        long start = 0;

        boolean first = true;
        for (Image img : images) {
            // Quiet leader / gap before the file
            newDurations[n] = first ? LEADER_SILENCE : GAP_SILENCE;
            newLevels[n] = 1; // idle line is high
            n++;
            first = false;

            for (int i = 0; i < img.data.length; i++) {
                n = writeByte(newDurations, newLevels, n, img.data[i] & 0xFF);
            }
            for (int i = 0; i < TAIL_ZEROS; i++) { // trailing leader
                n = writeByte(newDurations, newLevels, n, 0x00);
            }
        }

        durations = new int[n];
        levels = new byte[n];
        System.arraycopy(newDurations, 0, durations, 0, n);
        System.arraycopy(newLevels, 0, levels, 0, n);
        edgeStart0 = start;
        // 'pos'/'posStart' remain valid: identical prefix
    }

    /** Emit the half-waves of one framed byte (start, 8 data bits, 2 stop). */
    protected int writeByte(int[] d, byte[] l, int n, int value) {
        n = writeBit(d, l, n, 0); // start bit
        for (int bit = 7; bit >= 0; bit--) { // data, MSB first
            n = writeBit(d, l, n, (value >> bit) & 1);
        }
        n = writeBit(d, l, n, 1); // stop bit
        n = writeBit(d, l, n, 1); // stop bit
        return n;
    }

    /** Emit one bit: two full square waves = 4 half-waves 0,1,0,1. */
    protected int writeBit(int[] d, byte[] l, int n, int bit) {
        int half = bit != 0 ? HALF_ONE : HALF_ZERO;
        d[n] = half;
        l[n] = 0;
        n++;
        d[n] = half;
        l[n] = 1;
        n++;
        d[n] = half;
        l[n] = 0;
        n++;
        d[n] = half;
        l[n] = 1;
        n++;
        return n;
    }

    // ---------------------------------------------------------------------
    // Playback
    // ---------------------------------------------------------------------

    /**
     * Level of the cassette input line at the given absolute Z80 cycle. Called from the port $FC
     * read handler, so it must be fast: the playback pointer only moves forward, so each query is a
     * few comparisons at most.
     *
     * <p>Motor simulation: a real recorder only moves the tape while PLAY is engaged; the ROM polls
     * the tape port continuously while it waits for data (RDBIT loops every ~30 cycles). If no poll
     * happens for a while (user is typing, boot menu, ...), the tape simply stands still: the
     * playback timeline is shifted forward by the idle time.
     */
    public synchronized int getLevel(long cycle) {
        if (lastQuery < 0) {
            // first poll ever: start the tape "now"
            pos = 0;
            posStart = cycle;
        } else if (cycle - lastQuery > MOTOR_IDLE_CYCLES) {
            // tape motor was stopped in between; continue where we stood
            posStart += cycle - lastQuery;
        }
        lastQuery = cycle;

        while (pos < durations.length) {
            long end = posStart + durations[pos];
            if (cycle < end) {
                break;
            }
            posStart = end;
            pos++;
        }
        if (pos < durations.length) {
            curLevel = levels[pos];
        } else {
            // Past the end of all images: endless blank tape of $00 bytes, so a
            // read that needs more bytes than the file provides (e.g. CLOAD*
            // filling a large array) simply completes with zeros instead of
            // hanging - on a real tape the leader/hiss would do the same.
            while (cycle >= posStart + HALF_ZERO) {
                posStart += HALF_ZERO;
                pos++;
            }
            curLevel = (pos - durations.length) & 1;
        }
        return curLevel;
    }

    /**
     * Current signal level (0 or 1) of the tape line, for audio mixing. Does not advance the tape
     * or the motor state (unlike getLevel).
     */
    public synchronized int getCurrentLevel() {
        return curLevel;
    }

    /**
     * Whether the tape is currently "playing", i.e. the ROM is actively polling the cassette port
     * (motor simulated as running). While false, no loading noise is mixed into the audio output.
     */
    public synchronized boolean isPlaying(long cycle) {
        return !images.isEmpty() && lastQuery >= 0 && cycle - lastQuery <= MOTOR_IDLE_CYCLES;
    }
}
