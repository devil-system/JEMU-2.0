/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Schedules frame preparation and display-effect processing outside the emulation
 *               thread.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.awt.image.BufferedImage;
import java.util.ArrayDeque;

/**
 * One worker, three reusable frames, at most one waiting presentation frame. Guest hardware never
 * runs here. Publication and painting share a short lock; neither a displayed image nor the guest's
 * pixel array is modified by a reader.
 */
final class DisplayFramePipeline {
    final Object presentationLock = new Object();
    private final Object queueLock = new Object();
    private final ArrayDeque<DisplayFrame> free = new ArrayDeque<>();
    private final Display owner;
    private DisplayFrame pending, front;
    private Thread worker;
    private volatile long generation;
    private long effectTimestamp;
    private final DisplayEffects effects = new DisplayEffects(() -> effectTimestamp);
    private int effectWidth, effectHeight;
    private long effectGeneration = -1;
    private volatile Throwable failure;

    DisplayFramePipeline(Display owner) {
        this.owner = owner;
        for (int i = 0; i < 3; i++) free.add(new DisplayFrame());
    }

    boolean submit(BufferedImage external) {
        synchronized (queueLock) {
            if (failure != null) return false;
            DisplayFrame next = pending;
            if (next == null) next = free.pollFirst();
            if (next == null) return false;
            try {
                next.capture(owner, external, generation);
            } catch (RuntimeException ex) {
                if (pending == next) pending = null;
                free.addLast(next);
                return false; // e.g. a concurrent machine/mode resize
            }
            submittedFrames++;
            if (pending != null) coalescedFrames++;
            pending = next;
            if (worker == null) {
                worker = new Thread(this::run, "JEMU display processing");
                worker.setDaemon(true);
                worker.start();
            }
            queueLock.notifyAll();
            return true;
        }
    }

    void invalidate() {
        synchronized (queueLock) {
            generation++;
            if (pending != null) {
                free.addLast(pending);
                pending = null;
            }
            queueLock.notifyAll();
        }
        DisplayFrame old;
        synchronized (presentationLock) {
            old = front;
            front = null;
        }
        if (old != null)
            synchronized (queueLock) {
                free.addLast(old);
            }
    }

    // Caller holds presentationLock, also throughout drawing or copying it.
    BufferedImage frontImage() {
        return front == null ? null : front.displayImage;
    }

    boolean awaitIdle(long millis) throws InterruptedException {
        long end = System.nanoTime() + millis * 1000000L;
        synchronized (queueLock) {
            while (pending != null || processing) {
                long remaining = end - System.nanoTime();
                if (remaining <= 0) return false;
                queueLock.wait(Math.max(1, remaining / 1000000L));
            }
            return failure == null;
        }
    }

    private boolean processing;
    private long submittedFrames, coalescedFrames, processedFrames, processingNanos;

    String statistics() {
        synchronized (queueLock) {
            return "submitted="
                    + submittedFrames
                    + " processed="
                    + processedFrames
                    + " coalesced="
                    + coalescedFrames
                    + " workerMillis="
                    + processingNanos / 1000000L;
        }
    }

    private void run() {
        while (true) {
            DisplayFrame job;
            synchronized (queueLock) {
                if (pending == null) {
                    try {
                        queueLock.wait(1000);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                    if (pending == null || Thread.currentThread().isInterrupted()) {
                        worker = null;
                        queueLock.notifyAll();
                        return;
                    }
                }
                job = pending;
                pending = null;
                processing = true;
            }
            DisplayFrame old = null;
            boolean published = false;
            long processingStart = System.nanoTime();
            try {
                job.prepareOutput();
                effectTimestamp = job.timestamp;
                effects.copySettingsFrom(owner.effects);
                if (effects.crtFilterEnabled || effects.vhsEffectEnabled) {
                    if (effectWidth != job.displayWidth
                            || effectHeight != job.displayHeight
                            || effectGeneration != job.generation) {
                        effects.initBuffers(
                                job.displayWidth,
                                job.displayHeight,
                                job.displayPixels,
                                job.tempBuffer);
                        effectWidth = job.displayWidth;
                        effectHeight = job.displayHeight;
                        effectGeneration = job.generation;
                    } else effects.updateBufferReferences(job.displayPixels, job.tempBuffer);
                }
                job.renderToDisplayBuffer();
                if (effects.crtFilterEnabled) effects.applyCRTFilter();
                if (effects.vhsEffectEnabled) effects.applyVHSEffectOptimized();
                synchronized (presentationLock) {
                    if (job.generation == generation) {
                        old = front;
                        front = job;
                        published = true;
                    }
                }
                if (published) owner.repaint();
            } catch (Throwable ex) {
                failure = ex;
                System.err.println(
                        "[Display] Image worker failed; using synchronous rendering: " + ex);
            } finally {
                synchronized (queueLock) {
                    if (!published) free.addLast(job);
                    if (old != null) free.addLast(old);
                    processedFrames++;
                    processingNanos += System.nanoTime() - processingStart;
                    processing = false;
                    queueLock.notifyAll();
                }
            }
        }
    }
}
