/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Real-time JEMU 6502/SID playback, including IRQ players and both SID chips.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc;

import java.nio.file.*;
import javax.sound.sampled.*;
import jemu.tools.sid2cpc.emulation.system.c64.SIDFile;
import jemu.tools.sid2cpc.emulation.core.cpu.MC6502;
/** Real-time JEMU 6502/SID playback, including IRQ players and both SID chips. */
public final class OriginalPreview {
    ChannelDisplay display;
    private volatile int[] selected = {0, 1, 2};

    public void setDisplay(ChannelDisplay d) {
        display = d;
    }

    public void setVoices(int[] voices) {
        selected = voices.clone();
    }

    private volatile boolean playing;
    private volatile SourceDataLine line;
    private Thread thread;
    private volatile int generation;
    private volatile double gain = 0.80;

    private static double voice(Conversion.Memory state, int index) {
        Conversion.Memory chip = index < 3 ? state : state.second;
        return chip == null ? 0 : ((NativeSID) chip.sid).voiceSample(index % 3);
    }

    public void setGain(double value) {
        gain = Math.max(0, Math.min(1, value));
    }

    public boolean isPlaying() {
        return playing;
    }

    public synchronized void stop() {
        generation++;
        playing = false;
        if (display != null) display.clear();
        if (thread != null) thread.interrupt();
        if (line != null) {
            line.stop();
            line.close();
            line = null;
        }
    }

    public synchronized void play(
            final Path input, final int song, final java.util.function.Consumer<String> error) {
        stop();
        final int token = generation;
        final int[] shown = selected.clone();
        playing = true;
        if (display != null) {
            String[] names = new String[3];
            for (int i = 0; i < 3; i++)
                names[i] =
                        "SID "
                                + (shown[i] / 3 + 1)
                                + " / "
                                + (char) ('A' + shown[i] % 3)
                                + " (pre-filter)";
            display.labels(names);
            display.active = true;
        }
        thread =
                new Thread(
                        () -> {
                            SourceDataLine output = null;
                            try {
                                SIDFile sid = Conversion.inspect(input);
                                if (sid.isRSID())
                                    throw new Exception(
                                            "RSID full-machine boot is not implemented yet.");
                                boolean ntsc = ((sid.getFlags() >> 2) & 3) == 2;
                                int clock = ntsc ? 1022727 : 985248;
                                Conversion.Memory m =
                                        new Conversion.Memory(
                                                clock, ((sid.getFlags() >> 4) & 3) != 1);
                                System.arraycopy(
                                        sid.getData(),
                                        0,
                                        m.ram,
                                        sid.getLoadAddress(),
                                        sid.getDataLength());
                                int second = Conversion.secondAddress(input);
                                if (second != 0) {
                                    m.second =
                                            new Conversion.Memory(
                                                    clock, ((sid.getFlags() >> 6) & 3) != 1);
                                    m.secondAddress = second;
                                }
                                MC6502 cpu = new MC6502(clock);
                                cpu.setMemoryDevice(m);
                                cpu.setA(song - 1);
                                cpu.setX(0);
                                cpu.setY(0);
                                cpu.setFlags(0x34);
                                Conversion.call(
                                        cpu,
                                        m,
                                        sid.getInitAddress() == 0
                                                ? sid.getLoadAddress()
                                                : sid.getInitAddress());
                                boolean irq = sid.getPlayAddress() == 0;
                                int play = sid.getPlayAddress();
                                if (irq) {
                                    play = (m.ram[0xfffe] & 255) | ((m.ram[0xffff] & 255) << 8);
                                    if (play == 0)
                                        play = (m.ram[0x314] & 255) | ((m.ram[0x315] & 255) << 8);
                                    if (play == 0) throw new Exception("No IRQ handler installed.");
                                }
                                AudioFormat f = new AudioFormat(44100, 16, 2, true, false);
                                output = AudioSystem.getSourceDataLine(f);
                                output.open(f, 7056);
                                if (token != generation) return;
                                line = output;
                                output.start();
                                final SourceDataLine sink = output;
                                final byte[] pcm = new byte[3528];
                                final int[] offset = {0};
                                m.audio =
                                        state -> {
                                            if (Thread.currentThread().isInterrupted()
                                                    || token != generation)
                                                throw new java.util.concurrent
                                                        .CancellationException();
                                            if (display != null) {
                                                double a = voice(state, shown[0]),
                                                        b = voice(state, shown[1]),
                                                        c = voice(state, shown[2]);
                                                display.sample(a, b, c);
                                            }
                                            int l = ((NativeSID) state.sid).sample(),
                                                    r =
                                                            state.second == null
                                                                    ? l
                                                                    : ((NativeSID) state.second.sid)
                                                                            .sample();
                                            l = (int) Math.round(l * gain);
                                            r = (int) Math.round(r * gain);
                                            int p = offset[0];
                                            pcm[p] = (byte) l;
                                            pcm[p + 1] = (byte) (l >> 8);
                                            pcm[p + 2] = (byte) r;
                                            pcm[p + 3] = (byte) (r >> 8);
                                            offset[0] += 4;
                                            if (offset[0] == pcm.length) {
                                                sink.write(pcm, 0, pcm.length);
                                                offset[0] = 0;
                                            }
                                        };
                                boolean cia =
                                        ((sid.getSpeedFlags() >>> Math.min(31, song - 1)) & 1) != 0;
                                while (playing
                                        && token == generation
                                        && !Thread.currentThread().isInterrupted()) {
                                    int interval =
                                            cia
                                                    ? ((m.ram[0xdc04] & 255)
                                                                    | ((m.ram[0xdc05] & 255) << 8))
                                                            + 1
                                                    : (int)
                                                            Math.round(
                                                                    clock / (ntsc ? 60.0 : 50.0));
                                    long used = Conversion.invoke(cpu, m, play, irq);
                                    m.advance((int) Math.max(0, interval - used));
                                }
                            } catch (Exception e) {
                                if (playing && token == generation)
                                    error.accept("Original SID: " + e.getMessage());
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
                        "JEMU original SID preview");
        thread.setDaemon(true);
        thread.start();
    }
}
