/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Ordered, lossless synthesis events.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.util.ArrayDeque;

/**
 * Ordered, lossless synthesis events. Only the producer accesses guest devices. SAMPLE events
 * advance the renderer by exactly one existing host-sample tick; controls occupy their exact
 * position between those ticks. Up to four reusable blocks bound latency and memory. Backpressure
 * never drops or merges samples.
 */
final class PC486AudioWorker implements AutoCloseable {
    static final int SAMPLE = 0, OPL = 1, MIXER = 2;
    // Match the existing 256-frame JavaSound blocks (~5.8 ms at 44.1 kHz).
    private static final int EVENTS = 512, SAMPLES = 256;

    private static final class Block {
        final int[] data = new int[EVENTS * 4];
        int events, samples;
    }

    private final Object lock = new Object();
    private final ArrayDeque<Block> free = new ArrayDeque<>(), ready = new ArrayDeque<>();
    private final PC486SoundBlaster owner;
    private final Thread thread;
    private Block filling;
    private boolean processing, closed;
    private Throwable failure;

    PC486AudioWorker(PC486SoundBlaster owner) {
        this.owner = owner;
        for (int i = 0; i < 4; i++) free.add(new Block());
        filling = free.removeFirst();
        thread = new Thread(this::run, "JEMU PC sound synthesis");
        thread.setDaemon(true);
        thread.start();
    }
    // Single emulation-thread producer. Lifecycle/state operations use drain.
    void append(int type, int a, int b, int c) {
        if (closed) throw new IllegalStateException("Audio synthesis worker closed");
        int at = filling.events++ * 4;
        filling.data[at] = type;
        filling.data[at + 1] = a;
        filling.data[at + 2] = b;
        filling.data[at + 3] = c;
        if (type == SAMPLE) filling.samples++;
        if (filling.events == EVENTS || filling.samples == SAMPLES) publish();
    }

    private void checkFailure() {
        if (failure != null) throw new IllegalStateException("Audio synthesis failed", failure);
    }

    private boolean await() {
        try {
            lock.wait();
            return false;
        } catch (InterruptedException ex) {
            return true;
        }
    }

    private void publish() {
        boolean interrupted = false;
        synchronized (lock) {
            checkFailure();
            if (filling.events == 0) return;
            ready.addLast(filling);
            lock.notifyAll();
            while (free.isEmpty()) {
                checkFailure();
                interrupted |= await();
            }
            filling = free.removeFirst();
            filling.events = filling.samples = 0;
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    void drain() {
        publish();
        boolean interrupted = false;
        synchronized (lock) {
            while (!ready.isEmpty() || processing) {
                checkFailure();
                interrupted |= await();
            }
            checkFailure();
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    @Override
    public void close() {
        drain();
        synchronized (lock) {
            closed = true;
            lock.notifyAll();
        }
        boolean interrupted = false;
        while (thread.isAlive())
            try {
                thread.join();
            } catch (InterruptedException ex) {
                interrupted = true;
            }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private void run() {
        boolean interrupted = false;
        while (true) {
            Block block;
            synchronized (lock) {
                while (ready.isEmpty() && !closed) interrupted |= await();
                if (closed) {
                    if (interrupted) Thread.currentThread().interrupt();
                    return;
                }
                block = ready.removeFirst();
                processing = true;
            }
            try {
                for (int at = 0; at < block.events * 4; at += 4)
                    owner.renderAudioEvent(
                            block.data[at],
                            block.data[at + 1],
                            block.data[at + 2],
                            block.data[at + 3]);
            } catch (Throwable ex) {
                synchronized (lock) {
                    failure = ex;
                    processing = false;
                    lock.notifyAll();
                }
                return;
            }
            synchronized (lock) {
                processing = false;
                free.addLast(block);
                lock.notifyAll();
            }
        }
    }
}
