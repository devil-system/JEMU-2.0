/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Nintendo 64 integration for JEMU: ROM loader, VR4300 interpreter and VI
 *               scan-out.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.n64;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.io.*;
import java.nio.charset.StandardCharsets;
import jemu.core.cpu.Processor;
import jemu.core.device.Computer;
import jemu.core.device.memory.Memory;
import jemu.ui.Display;
import jemu.util.diss.DissR4300i;
import jemu.util.diss.Disassembler;

/** Nintendo 64 integration for JEMU: ROM loader, VR4300 interpreter and VI scan-out. */
public final class N64 extends Computer {
    private final N64Memory memory;
    private final R4300i cpu;
    private final N64Video video;
    private final N64Controller controller;
    private final N64RDP rdp;
    private final N64RSP rsp;
    private final N64Audio audio;
    private byte[] rom;
    private int cicSeed = 0x3f;
    private boolean pal;
    private boolean pifLle;
    private String currentRomPath;
    private long frameCycles,
            frameCounter,
            scanlineAccumulator,
            renderedFrameCounter,
            skippedFrameCounter;
    private int viLine, rspClockRemainder;
    private boolean previousPresentationSkipped;
    private final N64FramePacer framePacer = new N64FramePacer();
    private final java.util.concurrent.atomic.AtomicBoolean pacingResetRequested =
            new java.util.concurrent.atomic.AtomicBoolean(true);
    private final boolean debug = Boolean.getBoolean("jemu.n64.debug");
    private final boolean throttle = !Boolean.getBoolean("jemu.n64.noThrottle");
    private long cyclesPerFrame = R4300i.CLOCK / 60;
    private int linesPerFrame = 525;

    public N64(String name) {
        super(name);
        setBasePath("n64");
        memory = new N64Memory();
        controller = new N64Controller();
        rdp = new N64RDP(memory);
        rsp = new N64RSP(memory);
        audio = new N64Audio(memory);
        memory.setController(controller);
        memory.setRDP(rdp);
        memory.setRSP(rsp);
        cpu = new R4300i();
        cpu.setMemory(memory);
        cpu.setCycleDevice(this);
        cpu.setMachine(this);
        video = new N64Video(memory);
        addDevice(video, "VI");
        addDevice(rsp, "RSP");
        addDevice(audio, "AI Audio");
        addDevice(controller, "Controller 1");
    }

    @Override
    public void initialise() {
        reset();
        audio.play();
        if (display != null)
            display.showMessage(10, 10, "N64: Drag & Drop .z64 / .v64 / .n64", 180, 80);
    }

    @Override
    public void reset() {
        boolean resume = running;
        stop();
        try {
            memory.setPAL(pal);
            memory.reset();
            if (rom != null) {
                memory.setROM(rom);
                if (!pifLle) {
                    byte[] canonical = memory.getROM();
                    int n = Math.min(0xfc0, canonical.length - 0x40);
                    for (int i = 0; i < n; i++)
                        memory.writeByte(0x04000040 + i, canonical[0x40 + i]);
                }
            }
            memory.setCicSeed(cicSeed);
            cpu.setCicSeed(cicSeed);
            cpu.setPAL(pal);
            cpu.setPifLle(pifLle);
            controller.reset();
            rdp.reset();
            rsp.reset();
            cpu.reset();
            frameCycles = scanlineAccumulator = 0;
            frameCounter = renderedFrameCounter = skippedFrameCounter = 0;
            viLine = rspClockRemainder = 0;
            previousPresentationSkipped = false;
            memory.setVICurrent(0);
            video.clear();
            super.reset();
            audio.resetTiming();
            framePacer.reset(0, System.nanoTime());
            pacingResetRequested.set(true);
        } finally {
            if (resume) start();
        }
    }

    @Override
    public void cycle() {
        cycleCPU();
    }

    void cycleCPU() {
        memory.tick();
        rspClockRemainder += 2;
        if (rspClockRemainder >= 3) {
            rspClockRemainder -= 3;
            if (!rsp.isHalted()) rsp.runCycles(1);
        }
        audio.cycle();
        advanceVideo(1);
    }

    private void advanceVideo(int count) {
        frameCycles += count;
        scanlineAccumulator += (long) linesPerFrame * count;
        while (scanlineAccumulator >= cyclesPerFrame) {
            scanlineAccumulator -= cyclesPerFrame;
            memory.setVICurrent(++viLine);
            if (viLine == (memory.getVI(3) & 0x3ff)) memory.raiseInterrupt(N64Memory.MI_VI);
            int visibleStart = (memory.getVI(10) >>> 16) & 0x3ff;
            if (visibleStart != 0 && viLine == visibleStart) presentFrame();
        }
        while (frameCycles >= cyclesPerFrame) {
            frameCycles -= cyclesPerFrame;
            finishFrame();
        }
    }

    private void finishFrame() {
        frameCounter++;
        viLine = 0;
        memory.setVICurrent(0);
        if ((memory.getVI(3) & 0x3ff) == 0) memory.raiseInterrupt(N64Memory.MI_VI);
        if (((memory.getVI(10) >>> 16) & 0x3ff) == 0) presentFrame();
        if (frameCounter % 300 == 0) saveMedia();
        if (debug && frameCounter % (pal ? 50 : 60) == 0) logStatus();
    }

    private void presentFrame() {
        boolean skipped = frameSkip != 0 && !previousPresentationSkipped;
        previousPresentationSkipped = skipped;
        if (skipped) skippedFrameCounter++;
        else {
            video.render();
            renderedFrameCounter++;
        }
        if (display != null) {
            if (!skipped) display.updateImage(false);
            if (throttle) syncProcessor();
        }
    }

    @Override
    public void stop() {
        super.stop();
        if (audio != null) audio.stop();
    }

    @Override
    public void start() {
        pacingResetRequested.set(true);
        audio.play();
        super.start();
    }

    @Override
    public void resync() {
        pacingResetRequested.set(true);
        audio.resyncOutput();
    }
    /** Pace by emulated hardware time, never by progress of a host audio write. */
    @Override
    protected void syncProcessor() {
        long hardwareCycles = frameCounter * cyclesPerFrame + frameCycles;
        long now = System.nanoTime();
        if (pacingResetRequested.getAndSet(false)) framePacer.reset(hardwareCycles, now);
        long wait = framePacer.remaining(hardwareCycles, now);
        long frameNanos = cyclesPerFrame * 1000000000L / R4300i.CLOCK;
        setFrameSkip(useFrameskip && wait < -frameNanos / 2 ? 1 : 0);
        while (wait > 0) {
            if (Thread.currentThread().isInterrupted()) return;
            java.util.concurrent.locks.LockSupport.parkNanos(Math.min(wait, 2000000L));
            wait = framePacer.remaining(hardwareCycles, System.nanoTime());
        }
    }

    private int cyclesUntilVI() {
        int target = memory.getVI(3) & 0x3ff,
                linesAhead = target > viLine ? target - viLine : linesPerFrame - viLine + target;
        long numerator = (long) linesAhead * cyclesPerFrame - scanlineAccumulator;
        return (int)
                Math.max(
                        1,
                        Math.min(
                                Integer.MAX_VALUE,
                                (numerator + linesPerFrame - 1) / linesPerFrame));
    }

    int cpuBatchLimit(int maximum) {
        if (maximum <= 0 || !rsp.isHalted() || memory.isInterruptPending()) return 0;
        return Math.min(
                maximum,
                Math.min(
                        cyclesUntilVI(),
                        Math.min(memory.getCyclesUntilAIEvent(), memory.getCyclesUntilDPEvent())));
    }

    void advanceCpuBatch(int count) {
        rspClockRemainder = (int) ((rspClockRemainder + 2L * count) % 3L);
        int remaining = count;
        while (remaining > 0) {
            int chunk = Math.min(remaining, audio.cyclesUntilSample());
            memory.tick(chunk);
            audio.advanceCycles(chunk);
            advanceVideo(chunk);
            remaining -= chunk;
        }
    }

    int fastForwardIdle(int maximum) {
        if (maximum <= 0 || memory.isInterruptPending()) return 0;
        if (!rsp.isHalted()) {
            int limit =
                    Math.min(
                            maximum,
                            Math.min(
                                    cyclesUntilVI(),
                                    Math.min(
                                            memory.getCyclesUntilAIEvent(),
                                            memory.getCyclesUntilDPEvent())));
            limit = Math.min(limit, 1024);
            int count = 0;
            while (count < limit && !rsp.isHalted() && !memory.isInterruptPending()) {
                cycleCPU();
                count++;
            }
            return count;
        }
        int count = cpuBatchLimit(maximum);
        if (count <= 0) return 0;
        advanceCpuBatch(count);
        return count;
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        boolean resume = running;
        stop();
        try {
            saveMedia();
            String l = name.toLowerCase();
            if (!(l.endsWith(".z64")
                    || l.endsWith(".v64")
                    || l.endsWith(".n64")
                    || l.endsWith(".rom"))) throw new IOException("Unsupported N64 image: " + name);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            InputStream in = openFile(name);
            try {
                byte[] b = new byte[65536];
                for (int n; (n = in.read(b)) >= 0; ) out.write(b, 0, n);
            } finally {
                in.close();
            }
            rom = N64Memory.normalizeROM(out.toByteArray());
            currentRomPath = name;
            memory.setROM(rom);
            memory.setEEPROMSize(detectEEPROMSize(rom));
            cicSeed = detectCicSeed(rom);
            pal = isPalROM(rom);
            pifLle = loadPifROM(pal) && !Boolean.getBoolean("jemu.n64.pifHle");
            cyclesPerFrame = R4300i.CLOCK / (pal ? 50 : 60);
            linesPerFrame = pal ? 625 : 525;
            loadMedia();
            String title =
                    rom.length >= 0x34
                            ? new String(rom, 0x20, 20, StandardCharsets.US_ASCII).trim()
                            : "UNKNOWN";
            System.out.println(
                    "[N64] ROM: "
                            + title
                            + " ("
                            + rom.length
                            + " bytes, "
                            + (pal ? "PAL" : "NTSC")
                            + ", CIC seed 0x"
                            + Integer.toHexString(cicSeed)
                            + ", PIF "
                            + (pifLle ? "LLE" : "mapped/HLE")
                            + ")");
            reset();
            if (display != null) display.showMessage(10, 10, "N64 ROM\n" + title, 150, 80);
        } finally {
            if (resume) start();
        }
    }

    private static int detectCicSeed(byte[] image) {
        if (image.length < 0x1000) return 0x3f;
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(image, 0x40, 0xfc0);
        long value = crc.getValue();
        if (value == 0x0b050ee0L) return 0x78;
        if (value == 0x98bc2c86L) return 0x91;
        if (value == 0xacc8580aL) return 0x85;
        return 0x3f;
    }

    private static boolean isPalROM(byte[] image) {
        if (image.length <= 0x3e) return false;
        switch (image[0x3e] & 255) {
            case 'D':
            case 'F':
            case 'I':
            case 'P':
            case 'S':
            case 'U':
            case 'X':
            case 'Y':
                return true;
            default:
                return false;
        }
    }

    static int detectEEPROMSize(byte[] image) {
        if (image.length < 0x3e) return 0x200;
        String id = new String(image, 0x3b, 3, StandardCharsets.US_ASCII);
        String eeprom16 =
                "N3D NB7 NCW NCZ ND2 ND3 ND4 ND6 NDO NEP NEV NFU NGC NGT NIM NK4 NM8 NMV NMX NNB NPD NPP NR7 NRZ NUB NYS";
        return eeprom16.indexOf(id) >= 0 ? 0x800 : 0x200;
    }

    private boolean loadPifROM(boolean usePal) {
        String fileName = usePal ? "pif_pal.bin" : "pif_ntsc.bin";
        try (InputStream in = jemu.util.RomFiles.open("system/n64/rom/" + fileName)) {
            if (in != null) {
                ByteArrayOutputStream data = new ByteArrayOutputStream(0x7c0);
                byte[] block = new byte[2048];
                for (int n; (n = in.read(block)) >= 0; ) data.write(block, 0, n);
                if (data.size() == 0x7c0) {
                    memory.setPifROM(data.toByteArray());
                    return true;
                }
            }
        } catch (IOException ignored) {
        }
        memory.setPifROM(null);
        return false;
    }

    private void logStatus() {
        System.out.println(
                String.format(
                        "[N64] frame=%d draw=%d skip=%d fs=%d pc=%08X VI=%08X/%08X w=%d RSP=%03X/%s MI=%02X/%02X unsupported=%d last=%08X:%08X",
                        frameCounter,
                        renderedFrameCounter,
                        skippedFrameCounter,
                        frameSkip,
                        cpu.getProgramCounter(),
                        memory.getVI(0),
                        memory.getVI(1),
                        memory.getVI(2) & 0xfff,
                        rsp.getPC(),
                        rsp.isHalted() ? "halt" : "run",
                        memory.getMIInterrupt(),
                        memory.getMIMask(),
                        cpu.getUnsupportedCount(),
                        cpu.getLastUnsupportedPC(),
                        cpu.getLastUnsupportedOpcode()));
    }

    public java.nio.file.Path statePath() throws IOException {
        if (currentRomPath == null) throw new IOException("Load an N64 cartridge first");
        String name = new File(currentRomPath).getName();
        int dot = name.lastIndexOf('.');
        return java.nio.file.Paths.get(
                "system", "n64", "state", (dot > 0 ? name.substring(0, dot) : name) + ".n64s");
    }

    public void state(java.nio.file.Path path, boolean save) throws IOException {
        boolean resume = running;
        if (resume) stop();
        try {
            boolean bootWithPif = pifLle;
            N64State.file(this, path, save);
            if (!save) {
                // Reset must still boot with the firmware available on this host.
                pifLle = bootWithPif;
                cpu.setPifLle(bootWithPif);
                audio.resyncOutput();
                pacingResetRequested.set(true);
                if (display != null) {
                    video.render();
                    display.updateImage(false);
                }
            }
        } finally {
            if (resume) start();
        }
    }

    private String mediaPath(String extension) {
        if (currentRomPath == null) return null;
        int dot = currentRomPath.lastIndexOf('.');
        return (dot < 0 ? currentRomPath : currentRomPath.substring(0, dot)) + extension;
    }

    private static byte[] readAll(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        InputStream in = new FileInputStream(file);
        try {
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) >= 0; ) out.write(b, 0, n);
        } finally {
            in.close();
        }
        return out.toByteArray();
    }

    private void loadMedia() {
        controller.formatMempak();
        try {
            File s = new File(mediaPath(".sra"));
            if (s.exists()) memory.loadSRAM(readAll(s));
            File e = new File(mediaPath(".eep"));
            if (e.exists()) memory.loadEEPROM(readAll(e));
            File p = new File(mediaPath(".mpk"));
            if (p.exists()) controller.loadMempak(readAll(p));
            memory.clearSaveDirty();
            controller.clearMempakDirty();
        } catch (IOException ex) {
            System.err.println("[N64] Save load failed: " + ex.getMessage());
        }
    }

    private void saveMedia() {
        if (currentRomPath == null || (!memory.isSaveDirty() && !controller.isMempakDirty()))
            return;
        try {
            if (memory.isSaveDirty()) {
                writeMedia(mediaPath(".sra"), memory.getSRAM());
                writeMedia(mediaPath(".eep"), memory.getEEPROM());
                memory.clearSaveDirty();
            }
            if (controller.isMempakDirty()) {
                writeMedia(mediaPath(".mpk"), controller.getMempak());
                controller.clearMempakDirty();
            }
        } catch (IOException ex) {
            System.err.println("[N64] Save write failed: " + ex.getMessage());
        }
    }

    private static void writeMedia(String path, byte[] data) throws IOException {
        FileOutputStream out = new FileOutputStream(path);
        try {
            out.write(data);
        } finally {
            out.close();
        }
    }

    @Override
    public void dispose() {
        stop();
        saveMedia();
        audio.stop();
        audio.disposePlayer();
        super.dispose();
    }

    @Override
    public void setAutoFrameskip(boolean enabled) {
        super.setAutoFrameskip(enabled);
        if (!enabled) setFrameSkip(0);
    }

    @Override
    public void setDisplay(Display d) {
        super.setDisplay(d);
        video.setDisplay(d);
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return video.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return Display.SCALE_1;
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    @Override
    public Disassembler getDisassembler() {
        return new DissR4300i();
    }

    public N64RSP getRSP() {
        return rsp;
    }

    public N64RDP getRDP() {
        return rdp;
    }

    N64Video getVideoForProbe() {
        return video;
    }

    public N64Audio getAudio() {
        return audio;
    }

    public N64Controller getController() {
        return controller;
    }

    public long getFrameCounter() {
        return frameCounter;
    }

    public long getRenderedFrameCounter() {
        return renderedFrameCounter;
    }

    public long getSkippedFrameCounter() {
        return skippedFrameCounter;
    }

    @Override
    public void setPalette(int index) {}

    @Override
    public int getBorderColor() {
        return 0;
    }

    @Override
    public void keyPressed(KeyEvent e) {
        controller.keyPressed(e.getKeyCode());
    }

    @Override
    public void keyReleased(KeyEvent e) {
        controller.keyReleased(e.getKeyCode());
    }
}
