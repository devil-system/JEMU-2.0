/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks PC audio-worker scheduling, output and lifecycle behavior.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.io.*;
import java.lang.reflect.*;
import java.security.*;
import java.util.*;
import jemu.core.device.sound.*;
import jemu.ui.Settings;

/** No host audio device: compare exact PCM and device state across execution modes. */
public class PC486AudioWorkerTest {
    static class PC extends PC486 {
        PC() {
            super("PC48650");
        }

        public void run() {}
    }

    static class Sink extends SoundPlayer {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        public int getSampleRate() {
            return 44100;
        }

        public void writeMono(int v) {
            writeStereo(v, v);
        }

        public void writeStereo(int a, int b) {
            if (Boolean.getBoolean("audio.async")
                    && !Thread.currentThread().getName().equals("JEMU PC sound synthesis"))
                throw new AssertionError("synthesis remained on producer");
            bytes.write(a);
            bytes.write(b);
            if (Boolean.getBoolean("audio.slow") && (bytes.size() & 127) == 0)
                try {
                    Thread.sleep(2);
                } catch (InterruptedException ex) {
                    throw new AssertionError(ex);
                }
        }

        public void play() {}

        public void stop() {}

        public void resync() {}

        public void dispose() {}

        public long getCount() {
            return 0;
        }

        public long getUpdates() {
            return 0;
        }

        public long getDeviation() {
            return 0;
        }

        public long getRate() {
            return 44100;
        }
    }

    static Field f(Object o, String n) throws Exception {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass())
            try {
                Field f = c.getDeclaredField(n);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
            }
        throw new NoSuchFieldException(n);
    }

    static void optional(PC486SoundBlaster s, String name, Class<?>[] types, Object... args)
            throws Exception {
        try {
            Method m = s.getClass().getDeclaredMethod(name, types);
            m.setAccessible(true);
            m.invoke(s, args);
        } catch (NoSuchMethodException old) {
        }
    }

    static void drain(PC486SoundBlaster s) throws Exception {
        optional(s, "synchronizeAudio", new Class[0]);
    }

    static void opl(PC486SoundBlaster s, int r, int v) {
        s.writePort(0x388, r);
        s.writePort(0x389, v);
    }

    static void mix(PC486SoundBlaster s, int r, int v) {
        s.writePort(0x224, r);
        s.writePort(0x225, v);
    }

    static void dsp(PC486SoundBlaster s, int... v) {
        for (int b : v) s.writePort(0x22c, b);
    }

    static void ticks(PC486SoundBlaster s, PC486PIT pit, int count) {
        while (count > 0) {
            int n = Math.min(count, 31);
            pit.advanceCycles(n);
            s.advanceCycles(n);
            count -= n;
        }
    }

    static String sha(byte[] b) throws Exception {
        StringBuilder out = new StringBuilder();
        for (byte v : MessageDigest.getInstance("SHA-256").digest(b))
            out.append(String.format("%02x", v & 255));
        return out.toString();
    }

    static String state(PC486SoundBlaster s) throws Exception {
        List<String> values = new ArrayList<>();
        for (Field f : s.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())
                    || f.getName().startsWith("audioMixer")
                    || f.getName().startsWith("audioOpl")
                    || f.getName().equals("audioWorker")) continue;
            Class<?> t = f.getType();
            if (!(t.isPrimitive() || t.isArray())) continue;
            f.setAccessible(true);
            Object v = f.get(s);
            values.add(
                    f.getName() + "=" + (t.isArray() ? Arrays.deepToString(new Object[] {v}) : v));
        }
        Collections.sort(values);
        return sha(values.toString().getBytes("UTF-8"));
    }

    public static void main(String[] args) throws Exception {
        Settings.temporaryWrites(true);
        System.setProperty("jemu.pc486.configureHardware", "false");
        PC pc = new PC();
        PC486SoundBlaster sb = (PC486SoundBlaster) f(pc, "soundBlaster").get(pc);
        PC486PIT pit = (PC486PIT) f(pc, "pit").get(pc);
        PC486DMA dma = (PC486DMA) f(pc, "dma").get(pc);
        try {
            Sink sink = new Sink();
            f(sb, "player").set(sb, sink);
            sb.setCpuClock(50000000);
            optional(
                    sb,
                    "setAsyncSynthesisEnabled",
                    new Class[] {boolean.class},
                    Boolean.getBoolean("audio.async"));
            opl(sb, 1, 32);
            opl(sb, 0x20, 0x21);
            opl(sb, 0x23, 0x21);
            opl(sb, 0x40, 0x18);
            opl(sb, 0x43, 0);
            opl(sb, 0x60, 0xf2);
            opl(sb, 0x63, 0xf3);
            opl(sb, 0x80, 0x35);
            opl(sb, 0x83, 0x35);
            opl(sb, 0xa0, 0x80);
            opl(sb, 0xb0, 0x31);
            dsp(sb, 0xd1);
            Random r = new Random(91234);
            for (int i = 0; i < 1200; i++) {
                ticks(sb, pit, 1000 + r.nextInt(4000));
                if (i % 11 == 0) opl(sb, 0xa0, r.nextInt(256));
                if (i % 17 == 0) mix(sb, 0x34, r.nextInt(256));
                if (i % 19 == 0) dsp(sb, 0x10, r.nextInt(256));
                if (i % 23 == 0) mix(sb, 0x44, r.nextInt(256));
                if (i % 31 == 0) opl(sb, 0xbd, r.nextInt(256));
                if (i % 41 == 0) {
                    opl(sb, 2, 250);
                    opl(sb, 4, 1);
                }
                if (i % 47 == 0) sb.readPort(0x388);
            }
            // Real memory-backed DMA, with IRQ completion at its original guest clock.
            for (int i = 0; i < 4096; i++) pc.getMemory().writeByte(0x4000 + i, (i * 37) ^ 127);
            dma.writePort(0x0c, 0);
            dma.writePort(2, 0);
            dma.writePort(2, 0x40);
            dma.writePort(3, 255);
            dma.writePort(3, 15);
            dma.writePort(0x83, 0);
            dma.writePort(0x0b, 0x49);
            dma.writePort(0x0a, 1);
            dsp(sb, 0x41, 0x56, 0x22, 0x14, 0xff, 0x0f);
            ticks(sb, pit, 12000000);
            String irq = sb.getDebugState();
            sb.readPort(0x22e);
            // Signed 16-bit stereo through the second DMA controller.
            for (int i = 0; i < 1024; i++) pc.getMemory().writeByte(0x8000 + i, (i * 73) ^ 0xa5);
            dma.writePort(0xd8, 0);
            dma.writePort(0xc4, 0);
            dma.writePort(0xc4, 0x40);
            dma.writePort(0xc6, 255);
            dma.writePort(0xc6, 0);
            dma.writePort(0x8b, 0);
            dma.writePort(0xd6, 0x49);
            dma.writePort(0xd4, 1);
            dsp(sb, 0xb0, 0x30, 255, 0);
            ticks(sb, pit, 1000000);
            sb.readPort(0x22f);
            // All three Creative ADPCM formats, with their reference samples.
            for (int command : new int[] {0x17, 0x75, 0x77}) {
                dma.writePort(0x0c, 0);
                dma.writePort(2, 0);
                dma.writePort(2, 0x40);
                dma.writePort(3, 255);
                dma.writePort(3, 3);
                dma.writePort(0x0b, 0x49);
                dma.writePort(0x0a, 1);
                dsp(sb, command, 255, 0);
                ticks(sb, pit, 1000000);
                sb.readPort(0x22e);
            }
            // Pending partial blocks, mixer reset, clock changes and full reset barriers.
            mix(sb, 0, 0);
            ticks(sb, pit, 12345);
            sb.setCpuClock(33000000);
            pit.setCpuClock(33000000);
            ticks(sb, pit, 1000000);
            drain(sb);
            String preReset = state(sb);
            sb.reset();
            sb.setCpuClock(50000000);
            ticks(sb, pit, 200000);
            drain(sb);
            System.out.println(
                    "PCM bytes=" + sink.bytes.size() + " SHA256=" + sha(sink.bytes.toByteArray()));
            System.out.println("STATE beforeReset=" + preReset + " afterReset=" + state(sb));
            System.out.println("IRQ " + irq);
            // Snapshot drains partial work; restore resumes identical FM/filter history.
            opl(sb, 0x20, 0x21);
            opl(sb, 0x23, 0x21);
            opl(sb, 0x60, 0xf2);
            opl(sb, 0x63, 0xf3);
            opl(sb, 0xa0, 0x80);
            opl(sb, 0xb0, 0x31);
            ticks(sb, pit, 777777);
            PC486SaveState saved = new PC486SaveState();
            saved.capture(pc);
            java.nio.file.Path file = java.nio.file.Paths.get("audio-roundtrip.p4s");
            saved.saveToFile(file.toString());
            sink.bytes.reset();
            ticks(sb, pit, 3456789);
            opl(sb, 0xa0, 64);
            mix(sb, 0x44, 0xf0);
            ticks(sb, pit, 1234567);
            drain(sb);
            String continuation = sha(sink.bytes.toByteArray()), continuationState = state(sb);
            PC486SaveState.loadFromFile(file.toString()).restore(pc);
            sink.bytes.reset();
            ticks(sb, pit, 3456789);
            opl(sb, 0xa0, 64);
            mix(sb, 0x44, 0xf0);
            ticks(sb, pit, 1234567);
            drain(sb);
            if (!continuation.equals(sha(sink.bytes.toByteArray()))
                    || !continuationState.equals(state(sb)))
                throw new AssertionError("audio state continuation mismatch");
            System.out.println("PASS serialized state continuation PCM=" + continuation);
            // The barrier must complete even if the caller was already interrupted.
            ticks(sb, pit, 100000);
            Thread.currentThread().interrupt();
            drain(sb);
            if (!Thread.interrupted()) throw new AssertionError("barrier lost interrupt flag");
            System.out.println(
                    "PASS exact event stream, DMA/IRQ, mixer, clock/reset and interrupted barrier");
        } finally {
            pc.dispose();
        }
        for (Thread t : Thread.getAllStackTraces().keySet())
            if (t.isAlive() && t.getName().equals("JEMU PC sound synthesis"))
                throw new AssertionError("worker leaked after disposal");
        System.out.println("PASS worker shutdown");
        System.exit(0);
    }
}
