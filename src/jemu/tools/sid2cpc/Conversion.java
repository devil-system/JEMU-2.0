/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides Conversion functionality for the sid2cpc tool.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc;

import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.security.*;
import java.util.function.*;
import jemu.tools.sid2cpc.emulation.core.cpu.MC6502;
import jemu.tools.sid2cpc.emulation.core.device.Device;
import jemu.tools.sid2cpc.emulation.core.device.sound.SID;
import jemu.tools.sid2cpc.emulation.system.c64.SIDFile;

public final class Conversion {
    public static class Result {
        public SIDFile sid;
        public byte[] frames, packed;
        public int loop, introBytes;
        public String profile;
        public double sourceHz;

        public int count() {
            return frames.length / 11;
        }
    }

    static class Memory extends Device {
        final byte[] ram = new byte[65536];
        final SID sid;
        final int clock;
        FrameWindow capture;
        boolean sidLike, expressive, noiseGate;
        int sampleCycles;
        Object[] voices;
        java.lang.reflect.Field envelopeField;
        Memory second;
        int secondAddress;
        VoiceSelector selector;
        java.util.function.Consumer<Memory> audio;
        double audioCycles;
        boolean trackState;
        long stateA, stateB;

        Memory(int clock, boolean model8580) {
            super("SID2CPC capture");
            this.clock = clock;
            sid = new NativeSID(clock, model8580);
            if (sid.getSoundPlayer() != null) sid.getSoundPlayer().dispose();
            int timer = clock / 60 - 1;
            ram[0xdc04] = (byte) timer;
            ram[0xdc05] = (byte) (timer >> 8);
            ram[0] = 0x2f;
            ram[1] = 0x37;
            try {
                java.lang.reflect.Field f = SID.class.getDeclaredField("voice");
                f.setAccessible(true);
                voices = (Object[]) f.get(sid);
                envelopeField = voices[0].getClass().getDeclaredField("envelope");
                envelopeField.setAccessible(true);
            } catch (Exception e) {
                envelopeField = null;
            }
        }

        int envelope(int v) {
            if (envelopeField != null)
                try {
                    return envelopeField.getInt(voices[v]);
                } catch (Exception e) {
                    envelopeField = null;
                }
            String state = sid.getVoiceState(v);
            int pos = state.indexOf("env=");
            return Integer.parseInt(state.substring(pos + 4, pos + 6), 16);
        }

        byte[] sample() {
            byte[] a = sidLike ? mapSid(this) : map(this);
            return selector == null
                    ? a
                    : selector.select(
                            a, second == null ? a : sidLike ? mapSid(second) : map(second));
        }

        void advance(int cycles) {
            if (audio != null) {
                double step = clock / 44100.0;
                while (cycles > 0) {
                    int part = Math.min(cycles, Math.max(1, (int) Math.ceil(step - audioCycles)));
                    sid.clock(part);
                    if (second != null) second.sid.clock(part);
                    cycles -= part;
                    audioCycles += part;
                    if (audioCycles >= step) {
                        audioCycles -= step;
                        audio.accept(this);
                    }
                }
                return;
            }
            if (capture == null) {
                sid.clock(cycles);
                if (second != null) second.sid.clock(cycles);
                return;
            }
            int interval = Math.max(1, clock / 1000);
            while (cycles > 0) {
                int part = Math.min(cycles, interval - sampleCycles);
                sid.clock(part);
                if (second != null) second.sid.clock(part);
                cycles -= part;
                sampleCycles += part;
                if (sampleCycles >= interval) {
                    capture.add(sample());
                    sampleCycles = 0;
                }
            }
        }

        public int readByte(int a) {
            a &= 65535;
            if (second != null && a >= secondAddress && a < secondAddress + 32)
                return second.sid.readPort(a - secondAddress);
            return a >= 0xd400 && a < 0xd800 ? sid.readPort(a & 31) : ram[a] & 255;
        }

        void store(int a, int v) {
            int old = ram[a] & 255;
            if (trackState && (a < 256 || a >= 512) && old != v) {
                stateA ^= cell(a, old, 0) ^ cell(a, v, 0);
                stateB ^= cell(a, old, 0x632be59bd9b4e019L) ^ cell(a, v, 0x632be59bd9b4e019L);
            }
            ram[a] = (byte) v;
        }

        void startState() {
            stateA = stateB = 0;
            for (int a = 0; a < 65536; a++)
                if (a < 256 || a >= 512) {
                    stateA ^= cell(a, ram[a] & 255, 0);
                    stateB ^= cell(a, ram[a] & 255, 0x632be59bd9b4e019L);
                }
            trackState = true;
        }

        static long cell(int a, int v, long salt) {
            long x = (((long) a << 8) | v) + 0x9e3779b97f4a7c15L + salt;
            x = (x ^ (x >>> 30)) * 0xbf58476d1ce4e5b9L;
            x = (x ^ (x >>> 27)) * 0x94d049bb133111ebL;
            return x ^ (x >>> 31);
        }

        public int writeByte(int a, int v) {
            a &= 65535;
            v &= 255;
            store(a, v);
            if (second != null && a >= secondAddress && a < secondAddress + 32)
                return second.writeByte(0xd400 + a - secondAddress, v);
            if (a >= 0xd400 && a < 0xd800) {
                store(0xd400 + (a & 31), v);
                sid.writePort(a & 31, v);
            }
            return v;
        }
    }

    static long call(MC6502 cpu, Memory m, int address) throws Exception {
        return invoke(cpu, m, address, false);
    }

    static long invoke(MC6502 cpu, Memory m, int address, boolean irq) throws Exception {
        cpu.setSP(irq ? 0xfc : 0xfd);
        m.ram[0x1ff] = (byte) 0xff;
        m.ram[0x1fe] = (byte) (irq ? 0xf0 : 0xef);
        if (irq) {
            m.ram[0x1fd] = (byte) ((cpu.getFlags() | 0x20) & ~0x10);
            cpu.setFlags(cpu.getFlags() | 4);
        }
        cpu.setPC(address);
        long cycles = 0;
        for (int n = 0; cpu.getPC() != 0xfff0; n++) {
            if (n > 200000)
                throw new IOException(
                        "SID routine does not return (IRQ/ROM-dependent tune unsupported).");
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            long before = cpu.getCycles();
            cpu.step();
            int used = (int) (cpu.getCycles() - before);
            m.advance(used);
            cycles += used;
        }
        return cycles;
    }

    public static SIDFile inspect(Path path) throws Exception {
        SIDFile s = new SIDFile();
        s.load(path.toString());
        return s;
    }

    public static int chipCount(Path path) throws IOException {
        return secondAddress(path) != 0 ? 2 : 1;
    }

    static int secondAddress(Path path) throws IOException {
        byte[] b = Files.readAllBytes(path);
        int version = b.length > 5 ? ((b[4] & 255) << 8) | (b[5] & 255) : 0;
        if (version >= 4 && b.length >= 124 && b[123] != 0)
            throw new IOException("Triple-SID is not supported yet.");
        int id = version >= 3 && b.length >= 124 ? b[122] & 255 : 0;
        if (id == 0) return 0;
        if ((id & 1) != 0 || !((id >= 0x42 && id <= 0x7e) || (id >= 0xe0 && id <= 0xfe)))
            throw new IOException("Invalid second SID address in PSID header.");
        return 0xd000 + (id << 4);
    }

    public static Result convert(
            Path path,
            int song,
            int maxSeconds,
            String profile,
            Consumer<String> log,
            IntConsumer progress)
            throws Exception {
        return convert(path, song, maxSeconds, profile, new int[] {0, 1, 2}, false, log, progress);
    }

    public static Result convert(
            Path path,
            int song,
            int maxSeconds,
            String profile,
            int[] selected,
            boolean automatic,
            Consumer<String> log,
            IntConsumer progress)
            throws Exception {
        if (maxSeconds < 1) throw new IOException("Capture duration must be positive.");
        SIDFile s = inspect(path);
        if (s.isRSID())
            throw new IOException(
                    "RSID still requires full C64 ROM/VIC/CIA boot execution. PSID with an installed RAM IRQ handler is supported.");
        int address2 = secondAddress(path);
        if (selected.length != 3) throw new IOException("Select three SID voices.");
        Set<Integer> unique = new HashSet<Integer>();
        for (int id : selected)
            if (id < 0 || id >= (address2 == 0 ? 3 : 6) || !unique.add(id))
                throw new IOException("Select three different available SID voices.");
        if (song < 1 || song > s.getSongs()) throw new IOException("Invalid subtune.");
        boolean ntsc = ((s.getFlags() >> 2) & 3) == 2;
        int clock = ntsc ? 1022727 : 985248, vbi = ntsc ? (int) Math.round(clock / 60.0) : 19705;
        Memory m = new Memory(clock, ((s.getFlags() >> 4) & 3) != 1);
        if (s.getEndAddress() > 65536) throw new IOException("SID payload exceeds C64 memory.");
        System.arraycopy(s.getData(), 0, m.ram, s.getLoadAddress(), s.getDataLength());
        m.selector = new VoiceSelector(selected, automatic && address2 != 0);
        if (address2 != 0) {
            m.second = new Memory(clock, ((s.getFlags() >> 6) & 3) != 1);
            m.secondAddress = address2;
            m.selector = new VoiceSelector(selected, automatic);
            log.accept(
                    String.format(
                            "Dual SID at $D400 / $%04X: %s",
                            address2,
                            automatic ? "automatic 6-to-3 reduction" : Arrays.toString(selected)));
        }
        MC6502 cpu = new MC6502(clock);
        cpu.setMemoryDevice(m);
        cpu.setA(song - 1);
        cpu.setX(0);
        cpu.setY(0);
        cpu.setFlags(0x34);
        call(cpu, m, s.getInitAddress() == 0 ? s.getLoadAddress() : s.getInitAddress());
        int play = s.getPlayAddress();
        boolean irq = play == 0;
        if (irq) {
            play = (m.ram[0xfffe] & 255) | ((m.ram[0xffff] & 255) << 8);
            if (play == 0) play = (m.ram[0x314] & 255) | ((m.ram[0x315] & 255) << 8);
            if (play == 0)
                throw new IOException("The PSID init routine did not install an IRQ handler.");
            log.accept(String.format("Installed IRQ handler $%04X (RTI stack)", play));
        }
        boolean cia = ((s.getSpeedFlags() >>> Math.min(31, song - 1)) & 1) != 0;
        double elapsed = 0, next = 0.02;
        int loop = 0;
        boolean found = false;
        FrameWindow window = new FrameWindow();
        m.capture = window;
        m.expressive = "SID Expressive".equals(profile);
        m.noiseGate = "SID Noise Gate".equals(profile);
        m.sidLike = "SID-like".equals(profile) || m.expressive || m.noiseGate;
        if (m.second != null) {
            m.second.sidLike = m.sidLike;
            m.second.expressive = m.expressive;
            m.second.noiseGate = m.noiseGate;
        }
        m.startState();
        Map<StateKey, Integer> seen = new HashMap<StateKey, Integer>();
        ByteArrayOutputStream frames = new ByteArrayOutputStream();
        int initialInterval =
                cia ? ((m.ram[0xdc04] & 255) | ((m.ram[0xdc05] & 255) << 8)) + 1 : vbi;
        double hz = clock / (double) initialInterval;
        MusicalLoopDetector musical = new MusicalLoopDetector(hz);
        int trimFrames = -1;
        log.accept(
                String.format(
                        Locale.ROOT,
                        "JEMU 6502 + SID: %s, %.3f Hz; output 50 Hz",
                        cia ? "CIA timer" : ntsc ? "NTSC VBI" : "PAL VBI",
                        hz));
        for (int tick = 0; elapsed < maxSeconds; tick++) {
            int interval = cia ? ((m.ram[0xdc04] & 255) | ((m.ram[0xdc05] & 255) << 8)) + 1 : vbi;
            if (interval < 500)
                throw new IOException(
                        "Extreme CIA rate is outside this exporter’s supported range.");
            long used = invoke(cpu, m, play, irq);
            m.advance((int) Math.max(0, interval - used));
            StateKey key = new StateKey(m.stateA, m.stateB);
            Integer previous = seen.get(key);
            if (previous != null && frames.size() / 11 - previous > 100) {
                loop = previous;
                found = true;
                break;
            }
            if (previous == null) seen.put(key, frames.size() / 11);
            byte[] ay = m.sample();
            // Preserve audible events between output boundaries instead of discarding
            // all but the last CIA tick of each 20-ms frame.
            window.add(ay);
            elapsed += interval / (double) clock;
            while (next <= elapsed + 1e-9) {
                frames.write(window.take(ay));
                next += 0.02;
            }
            MusicalLoopDetector.Match match =
                    musical.add(MusicalLoopDetector.event(m, interval), frames.size() / 11);
            if (match != null) {
                loop = match.start;
                trimFrames = match.end;
                found = true;
                log.accept(
                        String.format(
                                Locale.ROOT,
                                "Musical loop %.2f -> %.2f s, confirmed by two further complete SID-register periods",
                                loop / 50.0,
                                trimFrames / 50.0));
                break;
            }
            if (tick % 100 == 0) progress.accept(Math.min(99, (int) (elapsed * 100 / maxSeconds)));
        }
        if (frames.size() == 0) throw new IOException("No AY frames captured.");
        if (!found) {
            MusicalLoopDetector.Match approximate = FrameLoopDetector.find(frames.toByteArray());
            if (approximate != null) {
                loop = approximate.start;
                trimFrames = approximate.end;
                found = true;
                log.accept(
                        String.format(
                                Locale.ROOT,
                                "Musical AY loop %.2f -> %.2f s (three cycles, >=95%% agreement per voice, 40-ms tolerance)",
                                loop / 50.0,
                                trimFrames / 50.0));
            }
        }
        Result r = new Result();
        r.sid = s;
        r.frames = frames.toByteArray();
        if (trimFrames > 0) r.frames = Arrays.copyOf(r.frames, trimFrames * 11);
        r.loop = loop;
        r.profile = profile;
        r.sourceHz = hz;
        if (!found)
            log.accept(
                    "No confirmed state/register loop found within the limit; playback repeats the complete capture.");
        if ("Metal".equals(profile)) metal(r.frames);
        byte[] intro = pack(delta(r.frames, 0, loop)),
                body = pack(delta(r.frames, loop, r.count()));
        r.introBytes = intro.length;
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        packed.write(intro);
        packed.write(body);
        r.packed = packed.toByteArray();
        progress.accept(100);
        log.accept(
                String.format(
                        Locale.ROOT,
                        "%.2f seconds, loop frame %d; %d -> %d bytes",
                        r.count() / 50.0,
                        loop,
                        r.frames.length,
                        r.packed.length));
        return r;
    }

    static final class StateKey {
        final long a, b;

        StateKey(long a, long b) {
            this.a = a;
            this.b = b;
        }

        public int hashCode() {
            return (int) (a ^ (a >>> 32) ^ b ^ (b >>> 32));
        }

        public boolean equals(Object o) {
            return o instanceof StateKey && ((StateKey) o).a == a && ((StateKey) o).b == b;
        }
    }

    static final class FrameWindow {
        byte[] selected;
        int[] peaks = {-1, -1, -1};
        int noisePeak = -1, noisePeriod = 31;

        void add(byte[] f) {
            if (selected == null) selected = f.clone();
            for (int v = 0; v < 3; v++) {
                int volume = f[8 + v] & 15;
                if (volume >= peaks[v]) {
                    peaks[v] = volume;
                    selected[v * 2] = f[v * 2];
                    selected[v * 2 + 1] = f[v * 2 + 1];
                    selected[8 + v] = f[8 + v];
                    int mask = (1 << v) | (8 << v);
                    selected[7] = (byte) ((selected[7] & ~mask) | (f[7] & mask));
                }
                if ((f[7] & (8 << v)) == 0 && volume >= noisePeak) {
                    noisePeak = volume;
                    noisePeriod = f[6] & 31;
                }
            }
        }

        byte[] take(byte[] fallback) {
            if (selected == null) return fallback.clone();
            byte[] output = selected;
            output[6] = (byte) noisePeriod;
            selected = null;
            Arrays.fill(peaks, -1);
            noisePeak = -1;
            noisePeriod = 31;
            return output;
        }
    }

    static byte[] map(Memory m) {
        byte[] f = new byte[11];
        int mix = 0xb8, noise = 31, best = -1;
        for (int v = 0; v < 3; v++) {
            int a = 0xd400 + 7 * v,
                    ctrl = m.ram[a + 4] & 255,
                    freq = (m.ram[a] & 255) | ((m.ram[a + 1] & 255) << 8);
            double hz = freq * (double) m.clock / 16777216.0;
            int period = hz == 0 ? 4095 : Math.max(1, Math.min(4095, (int) Math.round(62500 / hz)));
            int env = m.envelope(v);
            double amp = env / 255.0 * (m.ram[0xd418] & 15) / 15.0;
            int vol =
                    amp == 0
                            ? 0
                            : Math.max(
                                    0,
                                    Math.min(
                                            15,
                                            (int)
                                                    Math.round(
                                                            15 + 2 * Math.log(amp) / Math.log(2))));
            if ((ctrl & 0xf0) == 0 || (ctrl & 8) != 0) vol = 0;
            if ((ctrl & 0x70) == 0) mix |= 1 << v;
            if ((ctrl & 0x80) != 0) {
                mix &= ~(8 << v);
                if (vol > best) {
                    best = vol;
                    noise =
                            hz == 0
                                    ? 31
                                    : Math.max(
                                            1, Math.min(31, (int) Math.round(62500 / (hz * 16))));
                }
            }
            f[v * 2] = (byte) period;
            f[v * 2 + 1] = (byte) (period >> 8);
            f[8 + v] = (byte) vol;
        }
        f[6] = (byte) noise;
        f[7] = (byte) mix;
        return f;
    }
    // JEMU AY output levels. Match AC amplitude, rather than flattening ADSR
    // with an arbitrary logarithmic curve. Use the full 0-15 AY range.
    static final int[] AY_LEVELS = {0, 1, 2, 3, 4, 5, 7, 10, 13, 17, 21, 27, 37, 47, 65, 127};

    static int ayVolume(double amplitude) {
        double target = Math.max(0, Math.min(1, amplitude)) * AY_LEVELS[15];
        int best = 0;
        double error = Double.MAX_VALUE;
        for (int i = 0; i <= 15; i++) {
            double e = Math.abs(AY_LEVELS[i] - target);
            if (e < error) {
                error = e;
                best = i;
            }
        }
        return amplitude > 0 ? Math.max(1, best) : 0;
    }

    static double waveGain(int control, int pulse) {
        int wave = control & 0xf0;
        if (wave == 0 || (control & 8) != 0) return 0;
        double gain = 1;
        int count = 0;
        if ((wave & 0x30) != 0) {
            gain = 1 / Math.sqrt(3);
            count += Integer.bitCount(wave & 0x30);
        }
        if ((wave & 0x40) != 0) {
            double duty = Math.max(0, Math.min(1, pulse / 4096.0));
            gain = Math.min(gain, 2 * Math.sqrt(duty * (1 - duty)));
            count++;
        }
        if ((wave & 0x80) != 0) {
            gain = Math.min(gain, 0.58);
            count++;
        }
        // Combined SID waveforms are quieter; their analog shape remains an AY approximation.
        if (count > 1) gain *= 0.8;
        return gain;
    }
    // Fundamental amplitude relative to an AY square: preserves PWM and
    // separates triangle/saw/pulse voicing without consuming another AY channel.
    static double expressiveWaveGain(int control, int pulse) {
        if ((control & 8) != 0 || (control & 0xf0) == 0) return 0;
        double gain = 1;
        int count = 0;
        if ((control & 0x10) != 0) {
            gain = Math.min(gain, 2 / Math.PI);
            count++;
        }
        if ((control & 0x20) != 0) {
            gain = Math.min(gain, .5);
            count++;
        }
        if ((control & 0x40) != 0) {
            gain = Math.min(gain, Math.sin(Math.PI * Math.max(0, Math.min(4096, pulse)) / 4096));
            count++;
        }
        if ((control & 0x80) != 0) {
            gain = Math.min(gain, .58);
            count++;
        }
        return gain * (count > 1 ? .8 : 1);
    }

    static double expressiveFilterGain(Memory m, double hz, int mode) {
        int modes = (mode >>> 4) & 7;
        if (modes == 0) return 0;
        double cutoff = Math.max(1, ((NativeSID) m.sid).filterFrequency()),
                ratio = Math.max(0, hz) / cutoff;
        double q = .707 + ((m.ram[0xd417] & 255) >>> 4) * .07;
        double denominator = Math.sqrt(Math.pow(1 - ratio * ratio, 2) + Math.pow(ratio / q, 2));
        double numerator = 0;
        if ((modes & 1) != 0) numerator += 1;
        if ((modes & 2) != 0) numerator += ratio / q;
        if ((modes & 4) != 0) numerator += ratio * ratio;
        // AY cannot reproduce filtering harmonics: bounded loudness colouring only.
        return Math.max(.25, Math.min(1.15, numerator / Math.max(.001, denominator)));
    }
    // Perceptual noise-colour mapping: expand the filter sweep over the AY
    // period range rather than treating SID cutoff as a noise-clock frequency.
    static int filteredNoisePeriod(double filterHz) {
        double position = Math.log(Math.max(180, filterHz) / 180) / Math.log(4000.0 / 180);
        return Math.max(
                1,
                Math.min(
                        31,
                        (int) Math.round(31 * Math.exp(-Math.max(0, position) * Math.log(31)))));
    }

    static byte[] mapSid(Memory m) {
        byte[] f = new byte[11];
        int mix = 0xb8,
                best = -1,
                noise = 31,
                route = m.ram[0xd417] & 7,
                mode = m.ram[0xd418] & 255;
        for (int v = 0; v < 3; v++) {
            int a = 0xd400 + 7 * v,
                    ctrl = m.ram[a + 4] & 255,
                    freq = (m.ram[a] & 255) | ((m.ram[a + 1] & 255) << 8),
                    pulse = (m.ram[a + 2] & 255) | ((m.ram[a + 3] & 15) << 8);
            double hz = freq * (double) m.clock / 16777216.0;
            int period = hz == 0 ? 4095 : Math.max(1, Math.min(4095, (int) Math.round(62500 / hz)));
            int env = m.envelope(v);
            // A guessed low-pass cutoff must not mute a real SID note. AY has no
            // equivalent filter: retain waveform amplitude and only apply true mute routing.
            double gain = m.expressive ? expressiveWaveGain(ctrl, pulse) : waveGain(ctrl, pulse);
            if (m.expressive && (route & (1 << v)) != 0 && gain > 0)
                gain *=
                        expressiveFilterGain(
                                m,
                                (ctrl & 0xf0) == 0x80 ? ((NativeSID) m.sid).filterFrequency() : hz,
                                mode);
            if ((route & (1 << v)) != 0) {
                if (((mode >> 4) & 7) == 0) gain = 0;
            } else if (v == 2 && (mode & 0x80) != 0) gain = 0;
            int volume = ayVolume(env / 255.0 * (mode & 15) / 15.0 * gain);
            // Pure noise: change its period; preserve the source envelope without chopping.
            boolean filteredNoise =
                    (ctrl & 0xf0) == 0x80
                            && (route & (1 << v)) != 0
                            && (mode & 0x30) != 0
                            && ((m.ram[0xd417] & 255) >>> 4) >= (m.expressive ? 6 : 8);
            boolean gateNoise = filteredNoise && m.noiseGate;
            // Hardware tone/noise AND in this voice; no spare voice or PCM is used.
            // Gate follows cutoff; one octave below the initial Noise Gate profile.
            if (gateNoise)
                period =
                        Math.max(
                                1,
                                Math.min(
                                        4095,
                                        (int)
                                                Math.round(
                                                        62500
                                                                / ((NativeSID) m.sid)
                                                                        .filterFrequency())));
            if ((ctrl & 0x70) == 0 && !gateNoise) mix |= 1 << v;
            if ((ctrl & 0x80) != 0) {
                mix &= ~(8 << v);
                if (volume > best) {
                    best = volume;
                    noise =
                            filteredNoise
                                    ? filteredNoisePeriod(((NativeSID) m.sid).filterFrequency())
                                    : hz == 0
                                            ? 31
                                            : Math.max(
                                                    1,
                                                    Math.min(
                                                            31,
                                                            (int) Math.round(62500 / (hz * 32))));
                }
            }
            f[v * 2] = (byte) period;
            f[v * 2 + 1] = (byte) (period >> 8);
            f[v + 8] = (byte) volume;
        }
        f[6] = (byte) noise;
        f[7] = (byte) mix;
        return f;
    }

    static void metal(byte[] f) {
        int[] prev = new int[3], pv = new int[3], age = {100, 100, 100};
        for (int i = 0; i < f.length; i += 11) {
            int mix = f[i + 7] & 255, pick = 0;
            for (int v = 0; v < 3; v++) {
                int p = (f[i + v * 2] & 255) | ((f[i + v * 2 + 1] & 255) << 8),
                        vol = f[i + 8 + v] & 255;
                if ((mix & (1 << v)) == 0 && vol > 0 && p >= 80 && p <= 1600) {
                    if (vol >= 4
                            && (pv[v] == 0
                                    || (age[v] >= 6
                                            && (Math.abs(p - prev[v]) > Math.max(4, prev[v] / 12)
                                                    || vol - pv[v] >= 3)))) age[v] = 0;
                    int gain = age[v] < 2 ? 3 : age[v] < 6 ? 1 : p >= 180 ? -2 : -1;
                    f[i + 8 + v] = (byte) Math.max(1, Math.min(15, vol + gain));
                    if (age[v] == 0 && (mix & 0x38) == 0x38) pick |= 8 << v;
                }
                prev[v] = p;
                pv[v] = vol;
                age[v]++;
            }
            if (pick != 0) {
                f[i + 6] = 3;
                f[i + 7] = (byte) (mix & ~pick);
            }
        }
    }

    static byte[] delta(byte[] f, int start, int end) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int n = start; n < end; n++) {
            int mask = 0;
            for (int r = 0; r < 11; r++)
                if (n == start || f[n * 11 + r] != f[(n - 1) * 11 + r]) mask |= 1 << r;
            out.write(mask);
            out.write(mask >> 8);
            for (int r = 0; r < 11; r++) if ((mask & (1 << r)) != 0) out.write(f[n * 11 + r]);
        }
        return out.toByteArray();
    }

    public static byte[] pack(byte[] d) {
        Map<Integer, ArrayDeque<Integer>> chains = new HashMap<Integer, ArrayDeque<Integer>>();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int p = 0;
        while (p < d.length) {
            if (Thread.currentThread().isInterrupted())
                throw new java.util.concurrent.CancellationException();
            ByteArrayOutputStream block = new ByteArrayOutputStream();
            int flags = 0;
            for (int bit = 0; bit < 8 && p < d.length; bit++) {
                int len = 0, dist = 0, key = key(d, p);
                ArrayDeque<Integer> q = chains.get(key);
                if (q != null) {
                    Iterator<Integer> it = q.descendingIterator();
                    while (it.hasNext()) {
                        int prev = it.next();
                        if (p - prev > 4096) break;
                        int n = 0;
                        while (n < 18 && p + n < d.length && d[prev + n] == d[p + n]) n++;
                        if (n > len) {
                            len = n;
                            dist = p - prev;
                        }
                        if (len == 18) break;
                    }
                }
                int take = len >= 3 ? len : 1;
                if (take == 1) {
                    flags |= 1 << bit;
                    block.write(d[p]);
                } else {
                    int v = ((dist - 1) << 4) | (take - 3);
                    block.write(v);
                    block.write(v >> 8);
                }
                for (int j = p; j < p + take; j++) {
                    int k = key(d, j);
                    ArrayDeque<Integer> a = chains.get(k);
                    if (a == null) {
                        a = new ArrayDeque<Integer>();
                        chains.put(k, a);
                    }
                    a.add(j);
                    while (!a.isEmpty() && (j - a.peek() > 4096 || a.size() > 96)) a.remove();
                }
                p += take;
            }
            out.write(flags);
            byte[] b = block.toByteArray();
            out.write(b, 0, b.length);
        }
        return out.toByteArray();
    }

    static int key(byte[] d, int p) {
        return p + 2 < d.length
                ? ((d[p] & 255) << 16) | ((d[p + 1] & 255) << 8) | (d[p + 2] & 255)
                : -p - 1;
    }
}
