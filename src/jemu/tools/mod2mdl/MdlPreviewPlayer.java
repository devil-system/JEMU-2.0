/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Standalone Java Digitracker renderer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.mod2mdl;

import java.io.IOException;
import java.util.Arrays;
import javax.sound.sampled.*;

/** Standalone Java Digitracker renderer. No Computer, Z80 or emulator state. */
public final class MdlPreviewPlayer {
    private static final int[] STEP = {
        33, 35, 37, 39, 41, 44, 46, 49, 52, 55, 58, 62, 65, 69, 73, 78, 82, 87, 92, 98, 104, 110,
        117, 123, 131, 139, 147, 156, 165, 175, 185, 196, 208, 220, 233, 247, 262, 277, 294, 311,
        330, 349, 370, 392, 415, 440, 466, 494, 523, 554, 587
    };
    private final byte[] metadata, patterns;
    private final byte[][] samples = new byte[16][];
    private final int[] loopStart = new int[16], loopLength = new int[16];
    private final Voice[] voices = {new Voice(), new Voice(), new Voice()};
    private final int positions, rows, patternCount, transpose, restart, volumeStop;
    private final boolean sevenBit;
    private int speed, tick, ticksThisRow, nextOrder = -1, loopOrder, loopRow, loopRepeats;
    private volatile int order, row;
    private volatile int displayOrder, displayRow;
    private volatile boolean playing, paused;
    private volatile String error;
    private volatile SourceDataLine line;
    private Thread worker;

    private static class Voice {
        int sample, note, effect, param, delay = -1, delayedNote, delayedSample;
        double position, step, target;
        boolean active, looped;
    }

    public MdlPreviewPlayer(byte[] input) throws IOException {
        byte[] data = input;
        if (data.length >= 128) {
            int sum = 0;
            for (int i = 0; i < 67; i++) sum += data[i] & 255;
            if (sum != 0 && sum == word(data, 67))
                data = Arrays.copyOfRange(data, 128, data.length);
        }
        boolean d512 =
                data.length >= 6
                        && data[0] == 'D'
                        && data[1] == '5'
                        && data[2] == '1'
                        && data[3] == '2';
        int header = d512 ? 6 : 4;
        if (data.length < header + 512) throw new IOException("MDL header is truncated.");
        int length = word(data, d512 ? 4 : 0);
        if (length < 512 || header + length > data.length)
            throw new IOException("Invalid MDL metadata length.");
        metadata = Arrays.copyOfRange(data, header, header + 512);
        rows = metadata[425] & 255;
        positions = metadata[424] & 255;
        if (rows < 1
                || rows > 96
                || positions < 1
                || positions > 96
                || (length - 512) % (rows * 9) != 0)
            throw new IOException("Invalid MDL pattern layout.");
        patternCount = (length - 512) / (rows * 9);
        if (patternCount < 1 || patternCount > 64)
            throw new IOException("Invalid MDL pattern count.");
        for (int i = 0; i < positions; i++)
            if ((metadata[136 + 2 * i] & 255) >= patternCount)
                throw new IOException("MDL order references a missing pattern.");
        patterns = Arrays.copyOfRange(data, header + 512, header + length);
        int offset = header + length;
        for (int i = 0; i < 16; i++) {
            int n = word(metadata, 328 + 6 * i);
            if (offset + n > data.length)
                throw new IOException("MDL sample " + (i + 1) + " is truncated.");
            samples[i] = Arrays.copyOfRange(data, offset, offset + n);
            offset += n;
            loopStart[i] = Math.min(n, word(metadata, 330 + 6 * i));
            loopLength[i] = Math.min(n - loopStart[i], word(metadata, 332 + 6 * i));
        }
        transpose = metadata[428] & 255;
        restart = Math.min(positions - 1, metadata[426] & 255);
        speed = Math.max(1, metadata[427] & 255);
        volumeStop = metadata[430] & 255;
        sevenBit = metadata[429] != 0;
        ticksThisRow = speed;
    }

    private static int word(byte[] b, int p) {
        return (b[p] & 255) | ((b[p + 1] & 255) << 8);
    }

    private double noteStep(int note) {
        int trans = metadata[137 + 2 * order];
        int index = Math.max(0, Math.min(STEP.length - 1, note - 1 + transpose + trans));
        return STEP[index];
    }

    private void trigger(Voice v, int note, int sample) {
        v.sample = sample;
        v.note = note;
        v.position = 0;
        v.looped = false;
        v.step = noteStep(note);
        v.active = note > 0 && note < 37 && samples[sample].length > 0;
        if (!v.active) v.step = 0;
    }

    private void processRow() {
        nextOrder = -1;
        ticksThisRow = speed;
        int pattern = metadata[136 + 2 * order] & 255;
        for (int c = 0; c < 3; c++) {
            Voice v = voices[c];
            int at = (pattern * rows + row) * 9,
                    note = patterns[at + 3 * c] & 255,
                    packed = patterns[at + 3 * c + 1] & 255,
                    param = patterns[at + 3 * c + 2] & 255,
                    sample = packed >>> 4,
                    fx = packed & 15;
            v.effect = fx;
            v.param = param;
            v.delay = -1;
            if (note >= 37) {
                v.active = false;
                v.step = 0;
            } else if (note > 0) {
                if (fx == 3 && v.active) v.target = noteStep(note);
                else if (fx == 14 && (param >>> 4) == 13) {
                    v.delay = param & 15;
                    v.delayedNote = note;
                    v.delayedSample = sample;
                } else trigger(v, note, sample);
            }
            if (fx == 9 && note > 0) v.position = param * 256;
            if (fx == 12 && param <= volumeStop) {
                v.active = false;
                v.step = 0;
            }
            if (fx == 11) nextOrder = param < positions ? param : restart;
            if (fx == 13 && nextOrder < 0) nextOrder = order + 1;
            if (fx == 15 && param > 0) {
                speed = param;
                ticksThisRow = speed;
            }
            if (fx == 14) {
                int command = param >>> 4, value = param & 15;
                if (command == 1) v.step += value;
                if (command == 2) v.step = Math.max(0, v.step - value);
                if (command == 5 && value == 0) {
                    loopOrder = order;
                    loopRow = row;
                }
                if (command == 6 && value > 0) {
                    if (loopRepeats == 0) loopRepeats = value;
                    else loopRepeats--;
                    if (loopRepeats > 0) nextOrder = -2;
                }
                if (command == 14) ticksThisRow = speed * (value + 1);
            }
        }
    }
    /** One 20-ms tick of 44.1-kHz mono PCM, also used by offline tests. */
    public short[] renderTick() {
        displayOrder = order;
        displayRow = row;
        if (tick == 0) processRow();
        double[] increments = new double[3];
        for (int c = 0; c < 3; c++) {
            Voice v = voices[c];
            if (v.delay == tick) trigger(v, v.delayedNote, v.delayedSample);
            if (tick > 0) {
                if (v.effect == 1) v.step += v.param;
                if (v.effect == 2) v.step = Math.max(0, v.step - v.param);
                if (v.effect == 3 && v.param > 0)
                    v.step +=
                            Math.copySign(
                                    Math.min(Math.abs(v.target - v.step), v.param),
                                    v.target - v.step);
            }
            double step = v.step;
            if (v.effect == 0 && v.param != 0) {
                int semitone = tick % 3 == 1 ? v.param >>> 4 : tick % 3 == 2 ? v.param & 15 : 0;
                step *= Math.pow(2, semitone / 12.0);
            }
            increments[c] = step * 16300.0 / (256 * 44100);
        }
        short[] pcm = new short[882];
        for (int i = 0; i < pcm.length; i++) {
            int sum = 0;
            for (int c = 0; c < 3; c++) {
                Voice v = voices[c];
                if (!v.active) continue;
                byte[] wave = samples[v.sample];
                int p = (int) v.position;
                int end = v.looped ? loopStart[v.sample] + loopLength[v.sample] : wave.length;
                if (p >= end) {
                    int loop = loopLength[v.sample];
                    if (loop == 0) {
                        v.active = false;
                        continue;
                    }
                    v.position = loopStart[v.sample] + (v.position - end) % loop;
                    v.looped = true;
                    p = (int) v.position;
                }
                int value = wave[p] & 255;
                sum += sevenBit ? value - 64 : (byte) value;
                v.position += increments[c];
            }
            pcm[i] = (short) (Math.max(-128, Math.min(127, sum)) * 256);
        }
        tick++;
        if (tick >= ticksThisRow) {
            tick = 0;
            if (nextOrder == -2) {
                order = loopOrder;
                row = loopRow;
            } else if (nextOrder >= 0) {
                order = nextOrder >= positions ? restart : nextOrder;
                row = 0;
            } else {
                row++;
                if (row >= rows) {
                    row = 0;
                    order++;
                    if (order >= positions) order = restart;
                }
            }
        }
        return pcm;
    }

    public synchronized void start() throws LineUnavailableException {
        if (playing) return;
        AudioFormat format = new AudioFormat(44100, 16, 1, true, false);
        SourceDataLine output = AudioSystem.getSourceDataLine(format);
        output.open(format, 3528);
        output.start();
        line = output;
        playing = true;
        paused = false;
        error = null;
        worker =
                new Thread(
                        () -> {
                            try {
                                while (playing) {
                                    if (paused) {
                                        Thread.sleep(20);
                                        continue;
                                    }
                                    short[] pcm = renderTick();
                                    byte[] bytes = new byte[pcm.length * 2];
                                    for (int i = 0; i < pcm.length; i++) {
                                        bytes[2 * i] = (byte) pcm[i];
                                        bytes[2 * i + 1] = (byte) (pcm[i] >>> 8);
                                    }
                                    if (playing) output.write(bytes, 0, bytes.length);
                                }
                            } catch (Exception ex) {
                                if (playing) error = ex.getMessage();
                            } finally {
                                playing = false;
                                output.close();
                            }
                        },
                        "MDL preview");
        worker.setDaemon(true);
        worker.start();
    }

    public synchronized void stop() {
        playing = false;
        paused = false;
        SourceDataLine output = line;
        line = null;
        if (output != null) output.close();
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
    }

    public void togglePause() {
        paused = !paused;
    }

    public boolean isPlaying() {
        return playing;
    }

    public boolean isPaused() {
        return paused;
    }

    public int getOrder() {
        return order;
    }

    public int getRow() {
        return row;
    }

    public String getError() {
        return error;
    }

    public int getDisplayOrder() {
        return displayOrder;
    }

    public int getDisplayRow() {
        return displayRow;
    }

    public int getPattern(int position) {
        return metadata[136 + 2 * Math.max(0, Math.min(positions - 1, position))] & 255;
    }

    public int getRows() {
        return rows;
    }

    public int[] getCell(int pattern, int row, int channel) {
        int at = (pattern * rows + row) * 9 + channel * 3;
        int packed = patterns[at + 1] & 255;
        return new int[] {patterns[at] & 255, packed >>> 4, packed & 15, patterns[at + 2] & 255};
    }
}
