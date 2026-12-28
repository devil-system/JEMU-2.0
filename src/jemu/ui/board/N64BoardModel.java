/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides N64 Board Model behavior in the emulator user interface.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui.board;

import java.awt.Color;
import java.util.*;
import jemu.system.n64.N64;
import jemu.system.n64.N64Memory;

/** Logical RCP layout. DMA counters count transfers, not bytes or CPU accesses. */
final class N64BoardModel implements BoardModel {
    private final N64 computer;
    private final N64Memory memory;
    private final List<Chip> chips = new ArrayList<Chip>();
    private final Link piCart = new Link("pi", "cart"),
            piRam = new Link("pi", "ram"),
            siPif = new Link("si", "pif"),
            siRam = new Link("si", "ram"),
            aiRam = new Link("ai", "ram");
    private final List<Link> links =
            new ArrayList<Link>(Arrays.asList(piCart, piRam, siPif, siRam, aiRam));
    private final Map<String, Link> cpuLinks = new HashMap<String, Link>();
    private final List<Runnable> busStart = new ArrayList<Runnable>(),
            busStop = new ArrayList<Runnable>();
    private final Link spRam = new Link("rsp", "ram");
    private final Link viRam = new Link("vi", "ram");
    private jemu.core.device.VideoBusActivity viBus;
    private final java.util.function.IntConsumer viObserver = this::viAccess;
    private final java.util.function.IntConsumer spObserver = this::spAccess;
    private final Thread executionThread;
    private final java.util.function.ObjLongConsumer<jemu.core.device.Device> cpuObserver =
            (device, event) -> cpuAccess(event);
    private long[] previous;
    private volatile boolean active;

    N64BoardModel(N64 computer) {
        this.computer = computer;
        memory = (N64Memory) computer.getMemory();
        links.add(spRam);
        links.add(viRam);
        for (jemu.core.device.Device device : computer.getDevices())
            if (device instanceof jemu.system.n64.N64Video)
                viBus = ((jemu.system.n64.N64Video) device).getVideoBusActivity();
        try {
            java.lang.reflect.Field thread =
                    jemu.core.device.Computer.class.getDeclaredField("thread");
            thread.setAccessible(true);
            executionThread = (Thread) thread.get(computer);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
        connectBus("rdp", "ram", computer.getRDP().getBoardRamActivity());
        connectBus("rdp", "spmem", computer.getRDP().getBoardSPActivity());
        for (jemu.core.device.Device device : computer.getDevices())
            if (device instanceof jemu.system.n64.N64RSP)
                connectBus(
                        "rsp", "spmem", ((jemu.system.n64.N64RSP) device).getBoardLocalActivity());
        for (String target :
                new String[] {"ram", "rsp", "rdp", "pi", "si", "ai", "vi", "cart", "pif"}) {
            Link link = new Link("cpu", target);
            cpuLinks.put(target, link);
            links.add(link);
        }
        chip("cart", "CARTRIDGE", 0, -2.9, 3.1, .7);
        chip("cpu", "VR4300", -2.7, -.5, 1.7, 1.8);
        chip("rsp", "RCP / RSP", 0, -.7, 1.5, 1.4);
        chip("rdp", "RCP / RDP", 2.5, -.7, 1.5, 1.4);
        chip("pi", "PI / DMA", -2.7, 1.3, 1.3, .8);
        chip("si", "SI / DMA", -.8, 1.3, 1.3, .8);
        chip("ai", "AI / AUDIO", 1.1, 1.3, 1.3, .8);
        chip("vi", "VI / VIDEO", 3, 1.3, 1.3, .8);
        chip("ram", "RDRAM / 8 MB", -.8, 2.9, 3.2, .8);
        chip("pif", "PIF", 3, 2.9, 1.3, .8);
        chip("spmem", "SP IMEM / DMEM", 3, -2.9, 1.8, .7);
    }

    private void connectBus(String from, String to, jemu.core.device.VideoBusActivity bus) {
        Link link = new Link(from, to);
        links.add(link);
        java.util.function.IntConsumer observer =
                bytes -> {
                    if (!active || Thread.currentThread() != executionThread) return;
                    if (bytes > 0) link.reads += bytes;
                    else link.writes -= bytes;
                };
        busStart.add(() -> bus.add(observer));
        busStop.add(() -> bus.remove(observer));
    }

    private void chip(String id, String label, double x, double z, double w, double d) {
        chips.add(new Chip(id, label, x, z, w, d, new Color(30, 70, 100)));
    }

    public String title() {
        return "Nintendo 64 / RCP — CPU and DMA activity";
    }

    public List<Chip> chips() {
        return Collections.unmodifiableList(chips);
    }

    public List<Link> links() {
        return links;
    }

    private long[] counters() {
        return new long[] {
            memory.getPICartReadCount(),
            memory.getPICartWriteCount(),
            memory.getSIReadCount(),
            memory.getSIWriteCount(),
            memory.getAICompletedCount()
        };
    }

    public void start() {
        if (!active) {
            previous = counters();
            active = true;
            computer.getProcessor().addBoardObserver(cpuObserver);
            memory.getBoardSPActivity().add(spObserver);
            if (viBus != null) viBus.add(viObserver);
            for (Runnable r : busStart) r.run();
        }
    }

    public void stop() {
        if (!active) return;
        active = false;
        computer.getProcessor().removeBoardObserver(cpuObserver);
        memory.getBoardSPActivity().remove(spObserver);
        if (viBus != null) viBus.remove(viObserver);
        for (Runnable r : busStop) r.run();
    }

    private void spAccess(int bytes) {
        if (!active || Thread.currentThread() != executionThread) return;
        if (bytes > 0) spRam.reads += bytes;
        else spRam.writes -= bytes;
    }

    private void viAccess(int bytes) {
        if (active && Thread.currentThread() == executionThread) viRam.reads += bytes;
    }

    private void cpuAccess(long event) {
        if (!active || Thread.currentThread() != executionThread) return;
        long address = event & 0xffffffffL;
        String target = null;
        if (address < 0x00800000L) target = "ram";
        else if (address >= 0x04000000L && address < 0x04100000L) target = "rsp";
        else if (address >= 0x04100000L && address < 0x04300000L) target = "rdp";
        else if (address >= 0x04400000L && address < 0x04500000L) target = "vi";
        else if (address >= 0x04500000L && address < 0x04600000L) target = "ai";
        else if (address >= 0x04600000L && address < 0x04700000L) target = "pi";
        else if (address >= 0x04800000L && address < 0x04900000L) target = "si";
        else if (address >= 0x1fc00000L && address < 0x1fc00800L) target = "pif";
        else if (address >= 0x05000000L && address < 0x1fc00000L) target = "cart";
        Link link = cpuLinks.get(target);
        if (link != null) {
            if ((event & (1L << 32)) == 0) link.reads++;
            else link.writes++;
        }
    }

    public void update() {
        if (!active) return;
        long[] now = counters(), delta = new long[now.length];
        for (int i = 0; i < now.length; i++)
            delta[i] = now[i] >= previous[i] ? now[i] - previous[i] : 0;
        previous = now;
        piCart.reads += delta[0];
        piRam.writes += delta[0];
        piCart.writes += delta[1];
        piRam.reads += delta[1];
        siPif.reads += delta[2];
        siRam.writes += delta[2];
        siPif.writes += delta[3];
        siRam.reads += delta[3];
        aiRam.reads += delta[4];
    }

    public String state(String id) {
        String text = id.toUpperCase(Locale.ROOT) + " — logical component";
        if (id.equals("cpu"))
            text += "\nPC: " + Long.toHexString(computer.getProcessor().getProgramCounter());
        if (id.equals("pi"))
            text +=
                    "\nCartridge reads: "
                            + memory.getPICartReadCount()
                            + " / writes: "
                            + memory.getPICartWriteCount();
        if (id.equals("ai")) text += "\nCompleted audio buffers: " + memory.getAICompletedCount();
        return text
                + "\nMeasured: CPU accesses; RSP instruction/data bytes; RDP command, texture, framebuffer and depth RDRAM bytes; SP DMA and VI bytes; PI/SI transfers and AI buffers. Counts describe emulator accesses, not electrical cycles. RDP TMEM and hidden coverage metadata are excluded.";
    }
}
