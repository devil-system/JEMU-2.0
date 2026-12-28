/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Host audio delivery only.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.jaguar;

import javax.sound.sampled.*;
import java.util.concurrent.*;

/** Host audio delivery only. Device clocks and PCM generation stay on the core thread. */
final class JaguarAudio implements AutoCloseable {
    interface Sink {
        void write(byte[] pcm);

        void flush();

        void close();

        default long underruns() {
            return 0;
        }

        default long playedFrames() {
            return -1;
        }
    }

    static final class JavaSoundSink implements Sink {
        final SourceDataLine line;
        private boolean started;
        private volatile long generation;
        private volatile long underruns;
        private static final int PREFILL = 15360; // 80 ms, stereo PCM16 at 48 kHz.

        JavaSoundSink() throws Exception {
            AudioFormat f = new AudioFormat(48000, 16, 2, true, false);
            line = AudioSystem.getSourceDataLine(f);
            try {
                line.open(f, 32768);
            } catch (Exception e) {
                line.close();
                throw e;
            }
        }

        JavaSoundSink(SourceDataLine line) {
            this.line = line;
        }

        public void write(byte[] pcm) {
            long version = generation;
            int offset = 0;
            while (offset < pcm.length
                    && version == generation
                    && line.isOpen()
                    && !Thread.currentThread().isInterrupted()) {
                int available;
                synchronized (this) {
                    available = line.available() & ~3;
                    if (started && available >= line.getBufferSize()) {
                        line.stop();
                        started = false;
                        underruns++;
                    }
                }
                if (available == 0) {
                    java.util.concurrent.locks.LockSupport.parkNanos(1000000);
                    continue;
                }
                int count = line.write(pcm, offset, Math.min(available, pcm.length - offset));
                if (count <= 0) break;
                offset += count;
                synchronized (this) {
                    if (version == generation
                            && !started
                            && line.getBufferSize() - line.available()
                                    >= Math.min(PREFILL, line.getBufferSize() / 2)) {
                        line.start();
                        started = true;
                    }
                }
            }
        }

        public long playedFrames() {
            return line.getLongFramePosition();
        }

        public long underruns() {
            return underruns;
        }

        public synchronized void flush() {
            generation++;
            started = false;
            line.stop();
            line.flush();
        }

        public void close() {
            generation++;
            line.stop();
            line.flush();
            line.close();
        }
    }

    private static final class Packet {
        final short[] samples;
        final long epoch;

        Packet(short[] samples, long epoch) {
            this.samples = samples;
            this.epoch = epoch;
        }
    }

    private final ArrayBlockingQueue<Packet> queue = new ArrayBlockingQueue<Packet>(4);
    private final Sink sink;
    private final Thread worker;
    private volatile boolean closed;
    private volatile long epoch, dropped;
    private long submittedFrames, clockBase;
    private volatile boolean failed, pacingStalled;

    JaguarAudio() {
        this(openSink());
    }

    private static Sink openSink() {
        try {
            return new JavaSoundSink();
        } catch (Exception e) {
            System.err.println("[Jaguar] Audio unavailable: " + e.getMessage());
            return null;
        }
    }

    JaguarAudio(Sink sink) {
        this.sink = sink;
        clockBase = sink == null ? 0 : Math.max(0, sink.playedFrames());
        worker = sink == null ? null : new Thread(this::deliver, "Jaguar JavaSound output");
        if (worker != null) {
            worker.setDaemon(true);
            worker.start();
        }
    }
    // Never block the emulation thread on the OS audio driver. Capacity is four
    // fields, not an unbounded queue that could build seconds of audio latency.
    synchronized void write(short[] samples) {
        if (closed || sink == null || samples.length == 0) return;
        Packet p = new Packet(samples.clone(), epoch);
        submittedFrames += samples.length / 2;
        if (!queue.offer(p)) {
            Packet old = queue.poll();
            if (old != null) {
                submittedFrames -= old.samples.length / 2;
                dropped++;
            }
            queue.offer(p);
        }
    }

    private void deliver() {
        long deliveredEpoch = -1;
        try {
            while (!closed) {
                Packet p = queue.poll(100, TimeUnit.MILLISECONDS);
                if (p == null) continue;
                if (p.epoch != epoch) continue;
                if (p.epoch != deliveredEpoch) {
                    sink.flush();
                    deliveredEpoch = p.epoch;
                }
                byte[] bytes = new byte[p.samples.length * 2];
                for (int i = 0; i < p.samples.length; i++) {
                    bytes[2 * i] = (byte) p.samples[i];
                    bytes[2 * i + 1] = (byte) (p.samples[i] >>> 8);
                }
                if (p.epoch == epoch && !closed) sink.write(bytes);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            failed = true;
            if (!closed) System.err.println("[Jaguar] Audio output failed: " + e.getMessage());
        }
    }

    synchronized void flush() {
        epoch++;
        queue.clear();
        submittedFrames = 0;
        pacingStalled = false;
        if (sink != null) {
            sink.flush();
            clockBase = Math.max(0, sink.playedFrames());
        }
    }
    /** -1 means no working device clock; otherwise wait only for excess PCM. */
    synchronized long syncDelayNanos() {
        if (closed || failed || pacingStalled || sink == null) return -1;
        long played = sink.playedFrames();
        if (played < 0) return -1;
        long pending = submittedFrames - Math.max(0, played - clockBase);
        return Math.max(0, pending - 4800) * 1000000000L / 48000; // bounded 100 ms lead.
    }

    void disablePacing() {
        pacingStalled = true;
    }

    long underruns() {
        return sink == null ? 0 : sink.underruns();
    }

    long droppedFields() {
        return dropped;
    }

    int queuedFields() {
        return queue.size();
    }

    public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
            epoch++;
            queue.clear();
        }
        if (worker != null) worker.interrupt();
        // Closing the line releases a driver write that is currently blocked.
        if (sink != null) sink.close();
        if (worker != null)
            try {
                worker.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
    }
}
