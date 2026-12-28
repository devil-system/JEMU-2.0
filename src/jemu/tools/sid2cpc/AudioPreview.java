/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Preview the actual JEMU AY chip output at 1 MHz, not a separate oscillator.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc;

import javax.sound.sampled.*;
import jemu.tools.sid2cpc.emulation.core.device.sound.AY_3_8910;
/** Preview the actual JEMU AY chip output at 1 MHz, not a separate oscillator. */
public final class AudioPreview {
    ChannelDisplay display;

    public void setDisplay(ChannelDisplay d) {
        display = d;
    }

    private volatile boolean playing;
    private volatile int frame, generation;
    private volatile SourceDataLine line;
    private Thread thread;

    public boolean isPlaying() {
        return playing;
    }

    public int frame() {
        return frame;
    }

    public synchronized void stop() {
        generation++;
        playing = false;
        if (display != null) display.clear();
        if (line != null) {
            line.stop();
            line.close();
            line = null;
        }
        if (thread != null) thread.interrupt();
    }

    public synchronized void play(
            final Conversion.Result result, final java.util.function.Consumer<String> error) {
        stop();
        final int token = generation;
        playing = true;
        frame = 0;
        if (display != null) {
            display.labels(new String[] {"AY A", "AY B", "AY C"});
            display.active = true;
        }
        thread =
                new Thread(
                        () -> {
                            SourceDataLine output = null;
                            try {
                                AY_3_8910 ay = new AY_3_8910();
                                if (ay.getSoundPlayer() != null) ay.getSoundPlayer().dispose();
                                AudioFormat format = new AudioFormat(44100, 16, 1, true, false);
                                output = AudioSystem.getSourceDataLine(format);
                                output.open(format, 3528);
                                if (token != generation) return;
                                line = output;
                                output.start();
                                double clocks = 0, lastInput = 0, lastOutput = 0;
                                byte[] pcm = new byte[1764];
                                int current = 0;
                                while (playing
                                        && token == generation
                                        && !Thread.currentThread().isInterrupted()) {
                                    for (int r = 0; r < 11; r++)
                                        ay.setRegister(r, result.frames[current * 11 + r] & 255);
                                    for (int sample = 0; sample < 882; sample++) {
                                        clocks += 1000000.0 / 44100;
                                        int cycles = (int) clocks;
                                        clocks -= cycles;
                                        for (int c = 0; c < cycles; c++) ay.cycle();
                                        if (display != null)
                                            display.sample(
                                                    ay.outA * 70.0 / 32768,
                                                    ay.outB * 70.0 / 32768,
                                                    ay.outC * 70.0 / 32768);
                                        double input = (ay.outA + ay.outB + ay.outC) * 70.0;
                                        double highpass = input - lastInput + 0.995 * lastOutput;
                                        lastInput = input;
                                        lastOutput = highpass;
                                        int v = (int) Math.max(-32767, Math.min(32767, highpass));
                                        pcm[sample * 2] = (byte) v;
                                        pcm[sample * 2 + 1] = (byte) (v >> 8);
                                    }
                                    output.write(pcm, 0, pcm.length);
                                    current++;
                                    if (current >= result.count()) current = result.loop;
                                    frame = current;
                                }
                            } catch (Exception e) {
                                if (playing && token == generation)
                                    error.accept("Preview: " + e.getMessage());
                            } finally {
                                if (output != null) {
                                    output.stop();
                                    output.close();
                                }
                                if (token == generation) {
                                    playing = false;
                                    if (display != null) display.clear();
                                }
                            }
                        },
                        "JEMU AY preview");
        thread.setDaemon(true);
        thread.start();
    }
}
