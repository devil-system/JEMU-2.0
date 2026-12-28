/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Single-producer PCM16 queue.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.n64;

import javax.sound.sampled.*;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.sound.SoundUtil;

/** Single-producer PCM16 queue. Only the worker writes to the host sound line. */
final class N64SoundPlayer extends SoundPlayer {
    static final int SAMPLE_RATE = 44100, BLOCK_FRAMES = 256;
    private final Object queueLock = new Object();
    private final SourceDataLine line;
    private final Thread worker;
    private final byte[] ring, staging = new byte[BLOCK_FRAMES * 4];
    private final int prefillBytes;
    private int head, size, offset;
    private long updates;
    private volatile long clockEpoch = System.nanoTime();
    private volatile boolean closed, failed;
    private boolean playing;
    private long generation, droppedFrames, underruns;

    N64SoundPlayer() {
        this(openLine(), 8192, 1024);
    }

    N64SoundPlayer(SourceDataLine target) {
        this(target, 8192, 1024);
    }

    N64SoundPlayer(SourceDataLine target, int capacityFrames, int prefillFrames) {
        if (capacityFrames < BLOCK_FRAMES
                || prefillFrames < BLOCK_FRAMES
                || prefillFrames > capacityFrames)
            throw new IllegalArgumentException("N64 audio queue dimensions");
        format = SoundUtil.PCM16;
        line = target;
        ring = new byte[capacityFrames * 4];
        prefillBytes = prefillFrames * 4;
        if (line != null) {
            worker = new Thread(this::outputLoop, "N64 PCM output");
            worker.setDaemon(true);
            worker.start();
        } else worker = null;
    }

    private static SourceDataLine openLine() {
        SourceDataLine output = null;
        AudioFormat pcm = new AudioFormat(SAMPLE_RATE, 16, 2, true, false);
        try {
            output = AudioSystem.getSourceDataLine(pcm);
            output.open(pcm, SAMPLE_RATE / 10 * 4);
            return output;
        } catch (Exception e) {
            if (output != null) output.close();
            System.err.println("N64 PCM16 unavailable: " + e.getMessage());
            return null;
        }
    }

    @Override
    public int getSampleRate() {
        return SAMPLE_RATE;
    }

    @Override
    public long getRate() {
        return SAMPLE_RATE;
    }

    @Override
    public long getDeviation() {
        return SAMPLE_RATE / 25;
    }
    // Diagnostic host clock only; N64 pacing no longer uses the playback cursor.
    @Override
    public long getCount() {
        long n = System.nanoTime() - clockEpoch;
        return n / 1000000000L * SAMPLE_RATE + n % 1000000000L * SAMPLE_RATE / 1000000000L;
    }

    @Override
    public synchronized long getUpdates() {
        long n = updates;
        updates = 0;
        return n;
    }

    @Override
    public void writeMono(int value) {
        writeStereo(value, value);
    }

    @Override
    public void writeStereo(int left, int right) {
        writeStereo16((left - 128) << 8, (right - 128) << 8);
    }

    @Override
    public synchronized void writeStereo16(int left, int right) {
        if (closed) return;
        updates++;
        if (line == null || failed) return;
        left = Math.max(-32768, Math.min(32767, left));
        right = Math.max(-32768, Math.min(32767, right));
        staging[offset++] = (byte) left;
        staging[offset++] = (byte) (left >>> 8);
        staging[offset++] = (byte) right;
        staging[offset++] = (byte) (right >>> 8);
        if (offset == staging.length) {
            enqueue(staging, offset);
            offset = 0;
        }
    }

    private void enqueue(byte[] bytes, int length) {
        synchronized (queueLock) {
            int discard = Math.max(0, size + length - ring.length);
            if (discard != 0) {
                head = (head + discard) % ring.length;
                size -= discard;
                droppedFrames += discard / 4;
            }
            int tail = (head + size) % ring.length, first = Math.min(length, ring.length - tail);
            System.arraycopy(bytes, 0, ring, tail, first);
            System.arraycopy(bytes, first, ring, 0, length - first);
            size += length;
            queueLock.notifyAll();
        }
    }

    @Override
    public void play() {
        synchronized (queueLock) {
            if (closed) return;
            playing = true;
            queueLock.notifyAll();
        }
    }

    @Override
    public synchronized void stop() {
        resetQueue(false);
    }

    @Override
    public synchronized void resync() {
        resetQueue(null);
    }

    private void resetQueue(Boolean resume) {
        offset = 0;
        updates = 0;
        clockEpoch = System.nanoTime();
        synchronized (queueLock) {
            head = size = 0;
            generation++;
            if (resume != null) playing = resume;
            queueLock.notifyAll();
        }
        // No native stop/flush/write here: reset must not block the emulator.
    }

    private boolean current(long expected) {
        synchronized (queueLock) {
            return !closed && playing && generation == expected;
        }
    }

    private void awaitData() throws InterruptedException {
        synchronized (queueLock) {
            if (!closed) queueLock.wait(2);
        }
    }

    private void outputLoop() {
        byte[] block = new byte[BLOCK_FRAMES * 4];
        long applied = -1;
        boolean nativeStarted = false, needsPrefill = true;
        int restartBytes = prefillBytes;
        try {
            while (!closed) {
                long requested;
                boolean enabled;
                synchronized (queueLock) {
                    requested = generation;
                    enabled = playing;
                }
                if (requested != applied) {
                    line.stop();
                    line.flush();
                    nativeStarted = false;
                    needsPrefill = true;
                    restartBytes = prefillBytes;
                    applied = requested;
                    continue;
                }
                if (!enabled) {
                    awaitData();
                    continue;
                }
                int count = 0;
                synchronized (queueLock) {
                    if (generation == applied
                            && playing
                            && (!needsPrefill || size >= restartBytes)) {
                        count = Math.min(size, block.length);
                        int first = Math.min(count, ring.length - head);
                        System.arraycopy(ring, head, block, 0, first);
                        System.arraycopy(ring, 0, block, first, count - first);
                        head = (head + count) % ring.length;
                        size -= count;
                    }
                }
                if (count == 0) {
                    if (nativeStarted && line.available() >= line.getBufferSize()) {
                        line.stop();
                        nativeStarted = false;
                        needsPrefill = true;
                        // A bursty renderer can starve the device. Increase only the
                        // restart reserve, in 256-frame steps, up to twice the
                        // initial prefill. Reset and resync restore low latency.
                        restartBytes =
                                Math.min(
                                        Math.min(ring.length, 2 * prefillBytes),
                                        restartBytes + BLOCK_FRAMES * 4);
                        synchronized (queueLock) {
                            underruns++;
                        }
                    }
                    awaitData();
                    continue;
                }
                if (!current(applied)) continue;
                if (!nativeStarted) {
                    line.start();
                    nativeStarted = true;
                    needsPrefill = false;
                }
                int written = 0;
                while (written < count && current(applied)) {
                    int n = line.write(block, written, count - written);
                    if (n < 0 || n > (count - written) || (n & 3) != 0)
                        throw new IllegalStateException("Invalid PCM16 write length: " + n);
                    if (n == 0) {
                        awaitData();
                        continue;
                    }
                    written += n;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            if (!closed) {
                failed = true;
                System.err.println("N64 audio worker: " + e.getMessage());
            }
        } finally {
            line.close();
        }
    }

    @Override
    public void dispose() {
        synchronized (this) {
            if (closed) return;
            closed = true;
            resetQueue(false);
        }
        // Closing releases a worker blocked inside SourceDataLine.write().
        if (line != null) line.close();
        if (worker != null && worker != Thread.currentThread()) {
            worker.interrupt();
            try {
                worker.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    int queuedFrames() {
        synchronized (queueLock) {
            return size / 4;
        }
    }

    int capacityFrames() {
        return ring.length / 4;
    }

    long droppedFrames() {
        synchronized (queueLock) {
            return droppedFrames;
        }
    }

    long underruns() {
        synchronized (queueLock) {
            return underruns;
        }
    }

    boolean workerAlive() {
        return worker != null && worker.isAlive();
    }
}
