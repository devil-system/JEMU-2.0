/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks Nintendo 64 rendering-pipeline results and audio scheduling.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.n64;

import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sound.sampled.SourceDataLine;

public final class N64PipelineTest {
    private static void waitFor(java.util.function.BooleanSupplier ready) throws Exception {
        long end = System.nanoTime() + 2000000000L;
        while (!ready.getAsBoolean()) {
            if (System.nanoTime() > end) throw new AssertionError("Audio queue timeout");
            Thread.sleep(2);
        }
    }

    private static void audio() throws Exception {
        AtomicInteger starts = new AtomicInteger();
        SourceDataLine line =
                (SourceDataLine)
                        Proxy.newProxyInstance(
                                N64PipelineTest.class.getClassLoader(),
                                new Class<?>[] {SourceDataLine.class},
                                (obj, m, args) -> {
                                    switch (m.getName()) {
                                        case "write":
                                            return args[2];
                                        case "available":
                                        case "getBufferSize":
                                            return 4096;
                                        case "start":
                                            starts.incrementAndGet();
                                    }
                                    return null;
                                });
        N64SoundPlayer output = new N64SoundPlayer(line);
        try {
            output.play();
            for (int i = 0; i < 1024; i++) output.writeStereo16(0, 0);
            waitFor(() -> output.underruns() == 1);
            for (int i = 0; i < 1024; i++) output.writeStereo16(0, 0);
            Thread.sleep(30);
            if (starts.get() != 1 || output.queuedFrames() != 1024)
                throw new AssertionError("Restart reserve");
            for (int i = 0; i < 256; i++) output.writeStereo16(0, 0);
            waitFor(() -> output.underruns() == 2);
            output.resync();
            for (int i = 0; i < 1024; i++) output.writeStereo16(0, 0);
            waitFor(() -> starts.get() == 3);
        } finally {
            output.dispose();
        }
    }

    public static void main(String[] args) throws Exception {
        audio();
        N64RDP r = new N64RDP(new N64Memory());
        Class<?> c = r.getClass();
        Method set = c.getDeclaredMethod("setCombineMode", long.class);
        Method combine = c.getDeclaredMethod("combine", int.class, int.class, int.class);
        Method raw =
                c.getDeclaredMethod(
                        "combineCycleRaw", int.class, long.class, int.class, int.class, int.class);
        Method clamp = c.getDeclaredMethod("packClampedCombined", long.class);
        Field cycle = c.getDeclaredField("cycleType"),
                prim = c.getDeclaredField("primColor"),
                env = c.getDeclaredField("envColor");
        AccessibleObject.setAccessible(
                new AccessibleObject[] {set, combine, raw, clamp, cycle, prim, env}, true);
        Random random = new Random(007);
        for (long key : new long[] {0x119623ff2fffffL, 0x30b2615566ff7fL, 0x140fe03fffff378L}) {
            int mode = (int) (key >>> 56);
            cycle.setInt(r, mode);
            set.invoke(r, key);
            for (int i = 0; i < 20000; i++) {
                prim.setInt(r, random.nextInt());
                env.setInt(r, random.nextInt());
                int shade = random.nextInt(), tex = random.nextInt(), other = random.nextInt();
                long first = mode == 1 ? (long) raw.invoke(r, 0, 0L, shade, tex, other) : 0;
                long last =
                        (long)
                                raw.invoke(
                                        r,
                                        1,
                                        first,
                                        shade,
                                        mode == 1 ? other : tex,
                                        mode == 1 ? tex : other);
                if (!clamp.invoke(null, last).equals(combine.invoke(r, shade, tex, other)))
                    throw new AssertionError("Color mismatch " + Long.toHexString(key));
            }
        }
        System.out.println("PASS combiner parity and audio restart reserve");
    }
}
