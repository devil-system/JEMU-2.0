/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      System-specific component inventory, without a dependency on each machine.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui.board;

import java.awt.Color;
import java.lang.reflect.*;
import java.util.*;
import java.util.List;
import java.util.function.ObjLongConsumer;
import jemu.core.cpu.Processor;
import jemu.core.device.Computer;
import jemu.core.device.Device;

/** System-specific component inventory, without a dependency on each machine. */
final class SystemBoardModel implements BoardModel {
    private final Computer computer;
    private final Processor cpu;
    private final Map<String, Object> components = new LinkedHashMap<String, Object>();
    private final IdentityHashMap<Object, String> identities =
            new IdentityHashMap<Object, String>();
    private final Map<String, List<Field>> values = new HashMap<String, List<Field>>();
    private final Map<String, Link> routes = new LinkedHashMap<String, Link>();
    private final Map<String, String> mediaTargets = new LinkedHashMap<String, String>();
    private final List<Chip> chips = new ArrayList<Chip>();
    private final List<Link> links = new ArrayList<Link>();
    private final ObjLongConsumer<Device> observer = this::access;
    private final Thread executionThread;
    private final String family;
    private volatile boolean active;
    private final DriveBoardConnections drives;
    private final List<Runnable> videoStart = new ArrayList<Runnable>(),
            videoStop = new ArrayList<Runnable>();
    private jemu.system.cpc.CPCPSG cpcPsg;
    private Link psgLink;
    private final java.util.function.IntConsumer psgObserver = this::psgAccess;

    private void psgAccess(int event) {
        if (!active || Thread.currentThread() != executionThread) return;
        if ((event & 256) != 0) psgLink.writes++;
        else psgLink.reads++;
    }

    SystemBoardModel(Computer computer) {
        this.computer = computer;
        cpu =
                computer instanceof jemu.system.c128.C128D
                        ? ((jemu.system.c128.C128D) computer).getCPU()
                        : computer.getProcessor();
        family = computer.getClass().getName();
        executionThread = (Thread) field(computer, "thread");
        add("cpu", cpu);
        add("memory", computer.getMemory());
        // The real machine's own fields determine the board, including hardware
        // not registered in Computer.getDevices() (Enterprise/SAM/N64 etc.).
        for (Class<?> type = computer.getClass();
                type != null && type != Computer.class;
                type = type.getSuperclass())
            for (Field f : type.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())
                        || f.getType().isPrimitive()
                        || f.getType().isArray()) continue;
                String name = f.getName(), kind = f.getType().getName();
                if (!kind.startsWith("jemu.")
                        || kind.matches(
                                ".*(Display|Disassembler|SoundPlayer|File|Image|Gui|KeyboardMap).*"))
                    continue;
                if (!(Device.class.isAssignableFrom(f.getType())
                        || boardSource(f.getType())
                        || name.toLowerCase(Locale.ROOT)
                                .matches(
                                        ".*(asic|nick|dave|saa|video|audio|keyboard|mouse|speech|fdc|mmu|vdp|rdp|rsp|pia|via|cia|paula|agnus|denise).*")))
                    continue;
                try {
                    f.setAccessible(true);
                    add(name, f.get(computer));
                } catch (ReflectiveOperationException | SecurityException ignored) {
                }
            }
        for (Device device : computer.getDevices()) add(device.getClass().getSimpleName(), device);
        // Several machines keep their chipset inside the memory/bus object.
        // Inspect one level of named hardware only; do not traverse object graphs.
        addHardwareFields(computer);
        if (computer.getMemory() != null) addHardwareFields(computer.getMemory());
        if (family.contains(".snes.") && components.get("apu") != null)
            add("dsp", field(components.get("apu"), "dsp"));
        if (family.contains(".snes.")) components.put("aram", null);
        if (family.contains(".snes."))
            for (String id :
                    new String[] {
                        "vram", "cgram", "oam", "dma", "hdma", "superfx", "sa1", "dsp1", "sdd1"
                    }) components.put(id, null);
        if (family.contains(".c128.") && components.get("vdc") != null)
            components.put("vdcRam", null);
        if (family.contains(".gba.") && components.get("apu") instanceof jemu.system.gba.GBAAPU)
            components.put("soundFifo", null);
        for (Map.Entry<String, Object> entry :
                new ArrayList<Map.Entry<String, Object>>(components.entrySet()))
            if (entry.getValue() instanceof jemu.core.device.MediaBusActivity.Source) {
                String id = entry.getKey() + "Media";
                mediaTargets.put(entry.getKey(), id);
                components.put(id, null);
            }
        if (computer.getMemory() instanceof jemu.system.amiga.Gary) components.put("chipDma", null);
        // Logical I/O node collects routed attempts not exposed as separate devices.
        components.put("io", null);
        // Put each family's core chipset first, independently of field order.
        String order =
                family.contains(".cpc.")
                        ? "cpu memory gateArray crtc ppi psg fdc keyboard"
                        : family.contains(".enterprise.")
                                ? "cpu memory nick dave fdc mouse"
                                : family.contains(".samcoupe.")
                                        ? "cpu memory asic saaL fdcA fdcB keyboard mouse speech"
                                        : family.contains(".msx")
                                                ? "cpu memory vdp psg keyboard"
                                                : family.contains(".c128.")
                                                        ? "cpu memory mmu vic vdc sid cia1 cia2"
                                                        : "cpu memory";
        Map<String, Object> ordered = new LinkedHashMap<String, Object>();
        for (String id : order.split(" "))
            if (components.containsKey(id)) ordered.put(id, components.get(id));
        ordered.putAll(components);
        components.clear();
        components.putAll(ordered);
        int count = components.size(),
                columns = count > 12 ? 4 : 3,
                rows = (count + columns - 1) / columns,
                index = 0;
        for (Map.Entry<String, Object> entry : components.entrySet()) {
            String id = entry.getKey();
            int col = index % columns, row = index / columns;
            index++;
            double x = (col - (columns - 1) / 2.0) * (columns == 4 ? 2.15 : 2.8),
                    z = (row - (rows - 1) / 2.0) * (6.2 / Math.max(1, rows));
            double depth = Math.min(1.25, 5.2 / Math.max(1, rows));
            chips.add(
                    new Chip(
                            id,
                            label(id, entry.getValue()),
                            x,
                            z,
                            columns == 4 ? 1.5 : 1.8,
                            depth,
                            new Color(43, 51, 64)));
            if (!id.equals("cpu")
                    && (!family.contains(".snes.") || entry.getValue() != null || id.equals("io"))
                    && !id.equals("chipDma")
                    && !id.equals("vdcRam")
                    && !id.equals("soundFifo")
                    && !mediaTargets.containsValue(id)) {
                Link link = new Link("cpu", id);
                routes.put(id, link);
                links.add(link);
            }
            values.put(id, statusFields(entry.getValue()));
        }
        if (components.get("psg") instanceof jemu.system.cpc.CPCPSG) {
            cpcPsg = (jemu.system.cpc.CPCPSG) components.get("psg");
            links.remove(routes.remove("psg"));
            psgLink = new Link("ppi", "psg");
            links.add(psgLink);
        }
        for (Map.Entry<String, Object> entry : components.entrySet()) {
            Object device = entry.getValue();
            if (device instanceof jemu.core.device.MediaBusActivity.Source) {
                jemu.core.device.MediaBusActivity bus =
                        ((jemu.core.device.MediaBusActivity.Source) device).getMediaBusActivity();
                Link link = new Link(entry.getKey(), mediaTargets.get(entry.getKey()));
                links.add(link);
                java.util.function.IntConsumer listener =
                        bytes -> {
                            if (!active || Thread.currentThread() != executionThread) return;
                            if (bytes > 0) link.reads += bytes;
                            else link.writes -= bytes;
                        };
                videoStart.add(() -> bus.add(listener));
                videoStop.add(() -> bus.remove(listener));
            }
            if (device instanceof jemu.core.device.RegisterBusActivity.Source && device != cpcPsg) {
                jemu.core.device.RegisterBusActivity bus =
                        ((jemu.core.device.RegisterBusActivity.Source) device)
                                .getRegisterBusActivity();
                // Origin may be CPU, DMA or Copper: do not attribute it to CPU.
                Link old = routes.remove(entry.getKey());
                links.remove(old);
                Link link =
                        new Link(
                                entry.getKey().equals("dsp") && family.contains(".snes.")
                                        ? "apu"
                                        : "io",
                                entry.getKey());
                links.add(link);
                java.util.function.IntConsumer observer =
                        transfers -> {
                            if (!active || Thread.currentThread() != executionThread) return;
                            if (transfers > 0) link.reads += transfers;
                            else link.writes -= transfers;
                        };
                videoStart.add(() -> bus.add(observer));
                videoStop.add(() -> bus.remove(observer));
            }
            if (device instanceof jemu.core.device.VideoBusActivity.Source) {
                jemu.core.device.VideoBusActivity bus =
                        ((jemu.core.device.VideoBusActivity.Source) device).getVideoBusActivity();
                boolean audio =
                        family.contains(".snes.")
                                && (entry.getKey().equals("apu") || entry.getKey().equals("dsp"));
                Link link =
                        new Link(
                                entry.getKey().equals("memory") ? "chipDma" : entry.getKey(),
                                audio
                                        ? "aram"
                                        : device instanceof jemu.system.c128.VDC8563
                                                ? "vdcRam"
                                                : "memory");
                links.add(link);
                java.util.function.IntConsumer observer =
                        transfers -> {
                            if (!active || Thread.currentThread() != executionThread) return;
                            if (transfers > 0) link.reads += transfers;
                            else link.writes -= transfers;
                        };
                videoStart.add(() -> bus.add(observer));
                videoStop.add(() -> bus.remove(observer));
            } else if (device instanceof jemu.system.c64.VICII) {
                jemu.system.c64.VICII vic = (jemu.system.c64.VICII) device;
                Link link =
                        new Link(
                                entry.getKey().equals("memory") ? "chipDma" : entry.getKey(),
                                "memory");
                links.add(link);
                java.util.function.IntConsumer observer =
                        address -> {
                            if (active && Thread.currentThread() == executionThread) link.reads++;
                        };
                videoStart.add(() -> vic.addBoardAccessObserver(observer));
                videoStop.add(() -> vic.removeBoardAccessObserver(observer));
            }
        }
        if (computer instanceof jemu.system.snes.SNES)
            installSnesPaths((jemu.system.snes.SNES) computer);
        drives = new DriveBoardConnections(computer, chips, links);
        installSecondaryProcessors();
        if (components.containsKey("soundFifo")) {
            jemu.core.device.VideoBusActivity bus =
                    ((jemu.system.gba.GBAAPU) components.get("apu")).getBoardFifoActivity();
            Link link = new Link("apu", "soundFifo");
            links.add(link);
            java.util.function.IntConsumer listener =
                    bytes -> {
                        if (!active || Thread.currentThread() != executionThread) return;
                        if (bytes > 0) link.reads += bytes;
                        else link.writes -= bytes;
                    };
            videoStart.add(() -> bus.add(listener));
            videoStop.add(() -> bus.remove(listener));
        }
    }

    private void installSecondaryProcessors() {
        for (Map.Entry<String, Object> entry : components.entrySet()) {
            if (!(entry.getValue() instanceof Processor) || entry.getValue() == cpu) continue;
            Processor secondary = (Processor) entry.getValue();
            // A second CPU is a bus master, not a peripheral accessed by the first.
            links.remove(routes.remove(entry.getKey()));
            Link memoryLink = new Link(entry.getKey(), "memory"),
                    ioLink = new Link(entry.getKey(), "io");
            links.add(memoryLink);
            links.add(ioLink);
            ObjLongConsumer<Device> listener =
                    (target, event) -> {
                        if (!active || Thread.currentThread() != executionThread) return;
                        Link link = (event & (1L << 33)) == 0 ? memoryLink : ioLink;
                        if ((event & (1L << 32)) == 0) link.reads++;
                        else link.writes++;
                    };
            videoStart.add(() -> secondary.addBoardObserver(listener));
            videoStop.add(() -> secondary.removeBoardObserver(listener));
        }
    }

    private void installSnesPaths(jemu.system.snes.SNES machine) {
        final Link[] paths = new Link[11];
        String[][] endpoints = {
            {"ppu", "vram"},
            {"ppu", "cgram"},
            {"ppu", "oam"},
            {"dma", "memory"},
            null,
            {"hdma", "memory"},
            null,
            {"memory", "superfx"},
            {"memory", "sa1"},
            {"memory", "dsp1"},
            {"memory", "sdd1"}
        };
        for (int i = 0; i < paths.length; i++)
            if (endpoints[i] != null) {
                paths[i] = new Link(endpoints[i][0], endpoints[i][1]);
                links.add(paths[i]);
            }
        final Link[][] bbus = new Link[2][4];
        String[] targets = {"ppu", "apu", "memory", "io"};
        for (int i = 0; i < 2; i++)
            for (int j = 0; j < 4; j++) {
                bbus[i][j] = new Link(i == 0 ? "dma" : "hdma", targets[j]);
                // A- and B-bus accesses to WRAM share the same logical memory link.
                if (j == 2) bbus[i][j] = paths[i == 0 ? 3 : 5];
                else links.add(bbus[i][j]);
            }
        java.util.function.IntConsumer observer =
                event -> {
                    if (!active || Thread.currentThread() != executionThread) return;
                    int path = event & 255;
                    Link link;
                    if (path == 4 || path == 6) {
                        int address = (event >>> 9) & 65535;
                        int target =
                                address >= 0x2100 && address <= 0x213f
                                        ? 0
                                        : address >= 0x2140 && address <= 0x217f
                                                ? 1
                                                : address >= 0x2180 && address <= 0x2183 ? 2 : 3;
                        link = bbus[path == 4 ? 0 : 1][target];
                    } else link = paths[path];
                    if ((event & 256) != 0) link.writes++;
                    else link.reads++;
                };
        jemu.system.snes.SNESBoardBus ppu = machine.getPPU().getBoardBus();
        jemu.system.snes.SNESBoardBus memory =
                ((jemu.system.snes.SNESMemory) machine.getMemory()).getBoardBus();
        videoStart.add(
                () -> {
                    ppu.add(observer);
                    memory.add(observer);
                });
        videoStop.add(
                () -> {
                    ppu.remove(observer);
                    memory.remove(observer);
                });
    }

    private void add(String name, Object value) {
        if (value == null || value == computer || identities.containsKey(value)) return;
        // These drives have their own processor and component subboard below.
        if (value instanceof jemu.core.device.storage.floppy.C1541
                || value instanceof jemu.core.device.storage.floppy.C1571) return;
        if (cpu != computer.getProcessor() && value == computer.getProcessor())
            return; // Dispatcher is not hardware.
        if (components.size() >= 23) return;
        String id = name;
        for (int i = 2; components.containsKey(id); i++) id = name + i;
        components.put(id, value);
        identities.put(value, id);
    }

    private static boolean boardSource(Class<?> type) {
        return jemu.core.device.RegisterBusActivity.Source.class.isAssignableFrom(type)
                || jemu.core.device.MediaBusActivity.Source.class.isAssignableFrom(type)
                || jemu.core.device.VideoBusActivity.Source.class.isAssignableFrom(type);
    }

    private void addHardwareFields(Object owner) {
        for (Class<?> type = owner.getClass();
                type != null && type != Computer.class && type != Device.class;
                type = type.getSuperclass())
            for (Field f : type.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())
                        || f.getType().isPrimitive()
                        || f.getType().isArray()) continue;
                if (!f.getType().getName().startsWith("jemu.")) continue;
                if (!boardSource(f.getType())
                        && !f.getName()
                                .toLowerCase(Locale.ROOT)
                                .matches(
                                        "(ioc|iomd|memc|video|sound|floppy|storage|harddisk|cdrom|riot|doc|ensoniq|adb|dma|blitter|acia|ikbd|pic|pit|rtc|fdc|vdp|ppu|apu)"))
                    continue;
                try {
                    f.setAccessible(true);
                    add(f.getName(), f.get(owner));
                } catch (ReflectiveOperationException | SecurityException ignored) {
                }
            }
    }

    private static Object field(Object object, String name) {
        for (Class<?> t = object.getClass(); t != null; t = t.getSuperclass())
            try {
                Field f = t.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(object);
            } catch (NoSuchFieldException ignored) {
            } catch (IllegalAccessException | SecurityException ignored) {
                return null;
            }
        return null;
    }

    private String label(String id, Object object) {
        if (mediaTargets.containsValue(id))
            return "MEDIA / " + id.substring(0, id.length() - 5).toUpperCase(Locale.ROOT);
        if (id.equals("cpu"))
            return computer instanceof jemu.system.c128.C128D ? "MOS 8502" : cpu.getType();
        if (object instanceof Processor) {
            if (computer instanceof jemu.system.c128.C128D
                    && object == ((jemu.system.c128.C128D) computer).getCPU()) return "MOS 8502";
            return ((Processor) object).getType();
        }
        if (id.equals("memory")) return "MEMORY / BANKS";
        if (id.equals("io")) return "I/O BUS";
        if (id.equals("chipDma")) return "CHIP RAM DMA";
        if (id.equals("aram")) return "AUDIO RAM / 64K";
        if (id.equals("vdcRam")) return "VDC VIDEO RAM";
        if (id.equals("soundFifo")) return "SOUND FIFO A / B";
        if (family.contains(".snes.")) {
            if (id.equals("vram")) return "VRAM / 64K";
            if (id.equals("cgram")) return "CGRAM / PALETTE";
            if (id.equals("oam")) return "OAM / SPRITES";
            if (id.equals("superfx")) return "SUPER FX (CART)";
            if (id.equals("sa1")) return "SA-1 (CART)";
            if (id.equals("dsp1")) return "DSP-1 (CART)";
            if (id.equals("sdd1")) return "S-DD1 (CART)";
        }
        String kind = object == null ? "" : object.getClass().getName();
        if (kind.equals("jemu.system.snes.SNESDSP")) return "S-DSP";
        if (kind.equals("jemu.system.cpc.CPCPlusASIC")) return "AMSTRAD PLUS ASIC";
        if (kind.equals("jemu.system.samcoupe.SamAsic")) return "SAM ASIC";
        if (id.equals("gateArray")) return "GATE ARRAY";
        if (kind.equals("jemu.system.samcoupe.SamSaa")) return "SAA1099";
        if (kind.equals("jemu.system.enterprise.EnterpriseNick")) return "NICK / VIDEO";
        if (kind.equals("jemu.system.enterprise.EnterpriseDave")) return "DAVE / SOUND";
        if (id.equals("fdcA")) return "FDC / DRIVE 1";
        if (id.equals("fdcB")) return "FDC / DRIVE 2";
        if (object instanceof jemu.core.device.crtc.Basic6845) return "6845 CRTC";
        if (object instanceof jemu.core.device.io.PPI8255) return "8255 PPI";
        if (object instanceof jemu.core.device.sound.AY_3_8910)
            return family.contains(".atari_st.") ? "YM2149 PSG" : "AY PSG";
        if (object instanceof jemu.core.device.sound.SN76489) return "SN76489 PSG";
        if (object instanceof jemu.core.device.sound.YM2612) return "YM2612 FM / DAC";
        if (id.equals("keyboard")) return "KEYBOARD";
        if (kind.equals("jemu.system.archimedes.ArchimedesVideo")) return "VIDC / VIDEO";
        if (kind.equals("jemu.system.riscpc.RiscPCVideo")) return "VIDC20 / VIDEO";
        if (kind.equals("jemu.system.archimedes.ArchimedesSound")) return "VIDC / AUDIO";
        if (kind.equals("jemu.system.riscpc.RiscPCSound")) return "VIDC20 / AUDIO";
        String text = id.toUpperCase(Locale.ROOT);
        return text.length() > 17 ? object.getClass().getSimpleName() : text;
    }

    private static List<Field> statusFields(Object object) {
        List<Field> result = new ArrayList<Field>();
        if (object == null) return result;
        for (Class<?> type = object.getClass();
                type != null && type != Device.class;
                type = type.getSuperclass())
            for (Field f : type.getDeclaredFields()) {
                if (result.size() >= 10) return result;
                if (Modifier.isStatic(f.getModifiers()) || !f.getType().isPrimitive()) continue;
                if (!boardSource(f.getType())
                        && !f.getName()
                                .toLowerCase(Locale.ROOT)
                                .matches(
                                        ".*(cycle|frame|raster|line|irq|bank|status|control|volume|frequency|pc|mode|track|sector|busy).*"))
                    continue;
                try {
                    f.setAccessible(true);
                    result.add(f);
                } catch (SecurityException ignored) {
                }
            }
        return result;
    }

    public String title() {
        return computer.getName() + " - component board (logical layout)";
    }

    public List<Chip> chips() {
        return chips;
    }

    public List<Link> links() {
        return links;
    }

    public void start() {
        if (!active) {
            active = true;
            drives.start();
            cpu.addBoardObserver(observer);
            if (cpcPsg != null) cpcPsg.addBoardObserver(psgObserver);
            for (Runnable attach : videoStart) attach.run();
        }
    }

    public void stop() {
        if (!active) return;
        active = false;
        drives.stop();
        cpu.removeBoardObserver(observer);
        if (cpcPsg != null) cpcPsg.removeBoardObserver(psgObserver);
        for (Runnable detach : videoStop) detach.run();
    }

    private void access(Device target, long event) {
        if (!active || Thread.currentThread() != executionThread) return;
        boolean port = (event & (1L << 33)) != 0, write = (event & (1L << 32)) != 0;
        String id = port ? identities.get(target) : "memory";
        if (port && (id == null || target == computer)) id = decodedPort((int) event, write);
        Link link = routes.get(id);
        if (link == null) link = routes.get("io");
        if (write) link.writes++;
        else link.reads++;
    }

    private String decodedPort(int port, boolean write) {
        int low = port & 255;
        if (family.contains(".msx.")) {
            if (low == 0x98 || low == 0x99) return "vdp";
            if ((write && (low == 0xa0 || low == 0xa1)) || (!write && low == 0xa2)) return "psg";
            if (low == 0xa8) return "memory";
            if (!write && low == 0xa9) return "keyboard";
        }
        if (family.contains(".enterprise.")) {
            if (low >= 0x10 && low <= 0x1f) return routes.containsKey("fdc") ? "fdc" : "io";
            if (low >= 0x80 && low <= 0x8f) return "nick";
            if (low >= 0xa0 && low <= 0xbf) return "dave";
        }
        if (family.contains(".samcoupe.")) {
            if ((port & 0xffff) == 0xff7f) return "speech";
            if ((low & 0xf8) == 0xe0) return "fdcA";
            if ((low & 0xf8) == 0xf0) return "fdcB";
            if (low == 0xff && write) return "saaL";
            if (low >= 0xf8) return "asic";
        }
        return "io";
    }

    public String state(String id) {
        String driveState = drives.state(id);
        if (driveState != null) return driveState;
        if (mediaTargets.containsValue(id))
            return "Logical disk-image interface, aggregated across this controller's drives. Reads count returned sector bytes; writes count bytes submitted to the image API, not verified host-file persistence. Missing sectors do not count as reads.";
        if (id.equals("cpu"))
            return String.format(
                    "%s\nPC: $%08X\nCycles: %d\n%s\nCounters cover instrumented CPU memory/port paths, including supported direct paths. DMA is counted separately where connected.",
                    label(id, cpu),
                    cpu.getProgramCounter(),
                    cpu.getCycles(),
                    computer.isRunning() ? "Running" : "Paused");
        if (id.equals("vdcRam"))
            return "VDC private video RAM. Counts byte reads/writes, including display-snapshot reads; not electrical bus cycles.";
        if (id.equals("soundFifo"))
            return "Two 32-byte direct-sound FIFOs. Writes count accepted bytes; reads count bytes consumed on timer overflow. Full-FIFO drops and resets are excluded.";
        if (id.equals("chipDma"))
            return "Chip RAM DMA transfers through Gary (16-bit words). DMA engines are aggregated.";
        if (id.equals("aram"))
            return "64 KiB SNES audio RAM. APU/SPC700 RAM accesses and DSP sample/echo transfers are counted separately. IPL ROM reads are excluded.";
        if (family.contains(".snes.")
                && components.containsKey(id)
                && components.get(id) == null
                && !id.equals("io")) {
            boolean cart =
                    id.equals("superfx")
                            || id.equals("sa1")
                            || id.equals("dsp1")
                            || id.equals("sdd1");
            jemu.system.snes.SNESMemory memory = (jemu.system.snes.SNESMemory) computer.getMemory();
            boolean present =
                    id.equals("superfx")
                            ? memory.hasSuperFX()
                            : id.equals("sa1")
                                    ? memory.hasSA1()
                                    : id.equals("dsp1")
                                            ? memory.hasDSP1()
                                            : id.equals("sdd1") && memory.hasSDD1();
            return label(id, null)
                    + (cart
                            ? "\nOptional cartridge component: "
                                    + (present ? "present" : "not installed")
                                    + ". Counts host-interface accesses; internal coprocessor execution is not a bus transfer."
                            : "\nCounts actual emulator memory accesses/transfers, not cycle-exact hardware fetches. DMA table reads are included in HDMA memory reads.");
        }
        if (id.equals("io"))
            return "Logical I/O bus\nPort attempts without a separate exposed target. Not a physical chip.";
        Object object = components.get(id);
        if (object == null) return "Component unavailable";
        if (object instanceof Processor) {
            Processor processor = (Processor) object;
            return String.format(
                    "%s\nPC: $%08X\nCycles: %d\nCounts this processor's instrumented memory and I/O accesses; mapped RAM/ROM/MMIO share the memory bus.",
                    label(id, object), processor.getProgramCounter(), processor.getCycles());
        }
        StringBuilder text = new StringBuilder(object.getClass().getSimpleName());
        if (object instanceof jemu.system.gba.GBADMA)
            text.append(
                    "\nDMA memory-bus counters count bytes, including mapped I/O/FIFO destinations. CPU transfers are separate.");
        if (object instanceof jemu.system.atari_st.STBlitter)
            text.append(
                    "\nBlitter memory counters count bytes, including destination reads for masked writes.");
        if (object.getClass().getName().equals("jemu.system.next.NextDMA"))
            text.append(
                    "\nDMA memory counters count RAM bytes. I/O transfers are excluded from the RAM link.");
        if (id.equals("memory"))
            text.append(
                    "\nLogical CPU memory target. Banked RAM/ROM/MMIO are not separated in this model.");
        for (Field f : values.get(id))
            try {
                text.append("\n").append(f.getName()).append(": ").append(f.get(object));
            } catch (IllegalAccessException ignored) {
            }
        text.append(
                "\nLive state is sampled, not an atomic snapshot. Uninstrumented paths stay idle.");
        return text.toString();
    }
}
