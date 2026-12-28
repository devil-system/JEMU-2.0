/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Optional synthetic mechanics, independent of guest audio and disk contents.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.util.Random;
import javax.sound.sampled.*;
import javax.swing.*;

/**
 * Optional synthetic mechanics, independent of guest audio and disk contents. One bounded mixer per
 * machine: guest I/O never waits for an audio device. CHS here is only a sound heuristic, not an
 * emulated physical geometry.
 */
public final class HardDriveSound implements AutoCloseable {
    private volatile boolean enabled = true;
    private volatile int seekVolume = 25;
    private volatile int motorVolume = 8;
    private volatile boolean closed;
    private volatile long heartbeat;
    private final long[] previousEnd = {-1, -1};
    private final long[] lastClick = new long[2];
    private final double[] pending = new double[2];
    private final boolean[] mounted = new boolean[2];
    private volatile boolean scsi;
    private Thread worker;
    private volatile SourceDataLine line;

    synchronized void frame(boolean first, boolean second, boolean oldScsi) {
        mounted[0] = first;
        mounted[1] = second;
        scsi = oldScsi;
        heartbeat = System.nanoTime();
        for (int i = 0; i < 2; i++)
            if (!mounted[i]) {
                previousEnd[i] = -1;
                pending[i] = 0;
            }
        if (enabled && !closed && worker == null && (first || second)) {
            worker = new Thread(this::mix, "Amiga HDD mechanics");
            worker.setDaemon(true);
            worker.start();
        }
    }

    static double seekStrength(long previous, long lba, int sectorsPerCylinder) {
        if (previous < 0) return 0.35;
        long distance = Math.abs(lba - previous);
        if (distance <= 1) return 0; // contiguous streaming does not seek per sector
        return Math.min(
                1, 0.15 + Math.log1p(distance / (double) Math.max(1, sectorsPerCylinder)) / 8);
    }

    synchronized void access(int unit, long lba, int sectors, int sectorsPerCylinder) {
        double strength = seekStrength(previousEnd[unit], lba, sectorsPerCylinder);
        previousEnd[unit] = lba + Math.max(1, sectors);
        if (enabled && !closed) pending[unit] = Math.max(pending[unit], strength);
    }

    synchronized void reset(int unit) {
        previousEnd[unit] = -1;
        pending[unit] = 0;
        mounted[unit] = false;
    }

    public JPanel controls() {
        return controls(() -> {});
    }

    public JPanel controls(Runnable changed) {
        JPanel panel = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));
        JCheckBox toggle = new JCheckBox("HDD sounds (synthetic)", enabled);
        toggle.addActionListener(
                e -> {
                    enabled = toggle.isSelected();
                    changed.run();
                });
        panel.add(toggle);
        panel.add(new JLabel("Seek"));
        JSlider seek = new JSlider(0, 100, Math.max(0, Math.min(100, seekVolume)));
        seek.setPreferredSize(new java.awt.Dimension(100, 24));
        seek.addChangeListener(
                e -> {
                    seekVolume = seek.getValue();
                    changed.run();
                });
        panel.add(seek);
        panel.add(new JLabel("Motor"));
        JSlider motor = new JSlider(0, 100, Math.max(0, Math.min(100, motorVolume)));
        motor.setPreferredSize(new java.awt.Dimension(100, 24));
        motor.addChangeListener(
                e -> {
                    motorVolume = motor.getValue();
                    changed.run();
                });
        panel.add(motor);
        return panel;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int getSeekVolume() {
        return seekVolume;
    }

    public int getMotorVolume() {
        return motorVolume;
    }

    public void configure(boolean enabled, int seek, int motor) {
        this.enabled = enabled;
        seekVolume = Math.max(0, Math.min(100, seek));
        motorVolume = Math.max(0, Math.min(100, motor));
    }

    /** File-backed devices have no physical CHS: coalesce their access pulses. */
    public synchronized void activity() {
        frame(true, false, false);
        if (enabled && !closed) pending[0] = Math.max(pending[0], 0.35);
    }

    public void stopActivity() {
        reset(0);
    }

    private void mix() {
        SourceDataLine output = null;
        try {
            AudioFormat format = new AudioFormat(22050, 16, 1, true, false);
            output = AudioSystem.getSourceDataLine(format);
            output.open(format, 4410);
            line = output;
            if (closed) return;
            output.start();
            Random random = new Random(0x484444);
            byte[] pcm = new byte[882]; // 20 ms, never queue a sample per disk request
            double[] envelope = new double[2];
            double[] phase = new double[2];
            double[] speed = new double[2];
            while (!closed) {
                long now = System.nanoTime();
                boolean live = enabled && now - heartbeat < 200_000_000L;
                boolean[] spinning = new boolean[2];
                synchronized (this) {
                    for (int unit = 0; unit < 2; unit++) {
                        spinning[unit] = live && mounted[unit];
                        if (!spinning[unit]) {
                            pending[unit] = 0;
                            envelope[unit] = 0;
                        } else if (now - lastClick[unit] >= 50_000_000L && pending[unit] > 0) {
                            envelope[unit] = pending[unit] * (0.85 + random.nextDouble() * 0.3);
                            pending[unit] = 0;
                            lastClick[unit] = now;
                        }
                    }
                }
                for (int sample = 0; sample < pcm.length / 2; sample++) {
                    double value = 0;
                    for (int unit = 0; unit < 2; unit++) {
                        speed[unit] += ((spinning[unit] ? 1 : 0) - speed[unit]) * 0.00004;
                        phase[unit] +=
                                2 * Math.PI * (scsi ? 90 : 70) * (0.3 + 0.7 * speed[unit]) / 22050;
                        if (phase[unit] > 2 * Math.PI) phase[unit] -= 2 * Math.PI;
                        double motor =
                                Math.sin(phase[unit]) * 0.7 + Math.sin(phase[unit] * 8) * 0.3;
                        double click =
                                (random.nextDouble() * 2 - 1) * 0.7
                                        + Math.sin(sample * (scsi ? 0.45 : 0.7)) * 0.3;
                        envelope[unit] *= scsi ? 0.996 : 0.993;
                        if (live)
                            value +=
                                    motor * speed[unit] * motorVolume / 100.0 * 0.12
                                            + click * envelope[unit] * seekVolume / 100.0 * 0.5;
                    }
                    int v = (int) (Math.max(-1, Math.min(1, value)) * 32767);
                    pcm[sample * 2] = (byte) v;
                    pcm[sample * 2 + 1] = (byte) (v >> 8);
                }
                output.write(pcm, 0, pcm.length);
            }
        } catch (Exception ex) {
            if (!closed) System.err.println("HDD sound unavailable: " + ex.getMessage());
        } finally {
            if (output != null) output.close();
            line = null;
        }
    }

    @Override
    public void close() {
        closed = true;
        SourceDataLine output = line;
        if (output != null) output.close(); // also releases a blocked write
    }
}
