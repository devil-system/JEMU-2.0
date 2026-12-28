/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      PC audio output with bounded buffering and a dedicated JavaSound writer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.sound;

import java.util.ArrayDeque;
import java.util.Arrays;

/** PC audio output with bounded buffering and a dedicated JavaSound writer. */
public final class ThreadedJavaSound extends JavaSound {
    private static final int BLOCK_COUNT = 8;
    private final Object monitor = new Object();
    private final ArrayDeque<byte[]> free = new ArrayDeque<>(BLOCK_COUNT);
    private final ArrayDeque<byte[]> pending = new ArrayDeque<>(BLOCK_COUNT);
    private final Thread writer;
    private boolean playing;
    private boolean closed;
    private int generation;
    private volatile long clockStart = System.nanoTime();

    public ThreadedJavaSound(int samples) {
        super(samples, true);
        if (line == null) {
            writer = null;
            return;
        }
        for (int i = 0; i < BLOCK_COUNT; i++) {
            free.add(new byte[data.length]);
        }
        writer = new Thread(this::writeAudio, "JEMU PC audio");
        writer.setDaemon(true);
        writer.start();
    }

    @Override
    protected void submitStereoBlock() {
        synchronized (monitor) {
            if (!playing || closed) {
                return;
            }
            byte[] block = free.pollFirst();
            if (block == null) {
                block = pending.pollFirst();
                if (block == null) {
                    return;
                }
            }
            System.arraycopy(data, 0, block, 0, data.length);
            pending.addLast(block);
            monitor.notifyAll();
        }
    }

    @Override
    public void play() {
        resetOutput(true);
    }

    @Override
    public void stop() {
        resetOutput(false);
    }

    @Override
    public void resync() {
        synchronized (monitor) {
            resetOutput(playing);
        }
    }

    private void resetOutput(boolean run) {
        synchronized (monitor) {
            if (closed) {
                return;
            }
            playing = run;
            generation++;
            offset = 0;
            clockStart = System.nanoTime();
            free.addAll(pending);
            pending.clear();
            monitor.notifyAll();
        }
    }

    @Override
    public long getCount() {
        return ((System.nanoTime() - clockStart) / 1_000_000L) * SAMPLE_RATE / 1000L
                - getDeviation() / 2;
    }

    @Override
    public void dispose() {
        synchronized (monitor) {
            closed = true;
            pending.clear();
            monitor.notifyAll();
        }
    }

    private void writeAudio() {
        int appliedGeneration = -1;
        byte[] silence = new byte[data.length];
        Arrays.fill(silence, (byte) 0x80);
        try {
            while (true) {
                byte[] block;
                int targetGeneration;
                boolean run;
                synchronized (monitor) {
                    while (!closed && appliedGeneration == generation && pending.isEmpty()) {
                        monitor.wait();
                    }
                    if (closed) {
                        return;
                    }
                    targetGeneration = generation;
                    run = playing;
                    block = pending.pollFirst();
                }
                if (appliedGeneration != targetGeneration) {
                    line.stop();
                    line.flush();
                    if (run) {
                        line.start();
                        line.write(silence, 0, silence.length);
                    }
                    appliedGeneration = targetGeneration;
                }
                if (block != null) {
                    synchronized (monitor) {
                        run = !closed && playing && generation == targetGeneration;
                    }
                    if (run) {
                        line.write(block, 0, block.length);
                    }
                    synchronized (monitor) {
                        free.addLast(block);
                    }
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            line.close();
        }
    }
}
