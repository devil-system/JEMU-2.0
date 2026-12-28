/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates machine lifecycle, media loading, device timing and frontend
 *               integration.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.util.zip.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.List;
import jemu.core.*;
import jemu.core.cpu.*;
import jemu.core.device.memory.*;
import jemu.core.device.storage.floppy.*;
import jemu.ui.*;
import jemu.util.diss.*;

/**
 * Title: JEMU Description: The Java Emulation Platform Copyright: Copyright (c) 2002 Company:
 *
 * @author
 * @version 1.0
 */
public abstract class Computer extends Device implements Runnable {

    // Entries are Name, Key, Class, Shown in list
    /** Visible model identity; legacy keys remain loadable for old configurations. */
    public static String canonicalModelKey(String key) {
        String k = key.toUpperCase(java.util.Locale.ROOT);
        if (k.startsWith("VIC20")) return "VIC20";
        if (k.startsWith("PETV")) return "PETV232K";
        if (k.startsWith("PC386")) return "PC38633";
        if (k.startsWith("PC486")) return "PC48633";
        if (k.startsWith("AMIGA1200")) return "AMIGA1200";
        if (k.equals("IIEDRIVE")) return "IIE";
        if (k.equals("C128D80")) return "C128D";
        if (k.equals("VZ200FDC")) return "VZ200";
        if (k.equals("VZ300FDC")) return "VZ300";
        if (k.startsWith("EP64") || k.startsWith("EP128")) return "EP128";
        return key;
    }

    private static boolean systemListPrinted;

    /** Print the visible registry once, independently of menu rebuilds. */
    public static synchronized void printAvailableSystems() {
        if (systemListPrinted) return;
        systemListPrinted = true;
        java.util.Map<String, java.util.List<ComputerDescriptor>> brands =
                new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ComputerDescriptor descriptor : COMPUTERS) {
            if (!descriptor.shown) continue;
            java.util.List<ComputerDescriptor> models = brands.get(descriptor.brand);
            if (models == null) {
                models = new java.util.ArrayList<>();
                brands.put(descriptor.brand, models);
            }
            models.add(descriptor);
        }
        System.out.println("\nAvailable computers / consoles:");
        System.out.println("=======================================");
        for (java.util.Map.Entry<String, java.util.List<ComputerDescriptor>> entry :
                brands.entrySet()) {
            System.out.println(entry.getKey() + ":");
            for (ComputerDescriptor model : entry.getValue()) {
                System.out.println("  " + model.name + " [" + model.key + "]");
            }
        }
        System.out.println("=======================================\n");
    }

    public static final ComputerDescriptor[] COMPUTERS = {
        // active systems
        new ComputerDescriptor(
                "CBM610", "Commodore", "CBM 610 (128K)", "jemu.system.cbm2.CBM2", true),
        new ComputerDescriptor(
                "CBM620", "Commodore", "CBM 620 (256K)", "jemu.system.cbm2.CBM2", true),
        new ComputerDescriptor(
                "CBM710", "Commodore", "CBM 710 (128K)", "jemu.system.cbm2.CBM2", true),
        new ComputerDescriptor(
                "CBM720", "Commodore", "CBM 720 (256K)", "jemu.system.cbm2.CBM2", true),
        new ComputerDescriptor(
                "P500", "Commodore", "CBM 510 / P500", "jemu.system.cbm2.CBM2", true),
        new ComputerDescriptor(
                "OSBORNE1", "Osborne", "Osborne 1", "jemu.system.osborne.Osborne", true),
        new ComputerDescriptor("NC100", "Amstrad", "NC 100 Notepad", "jemu.system.nc.NC", true),
        new ComputerDescriptor("NC200", "Amstrad", "NC 200 Notebook", "jemu.system.nc.NC", true),
        new ComputerDescriptor(
                "NKCZ80", "NDR", "NDR-Klein-Computer (Z80 / GDP64K)", "jemu.system.nkc.NKC", true),
        new ComputerDescriptor(
                "ARCHIMEDES", "Acorn", "A3000", "jemu.system.archimedes.Archimedes", true),
        new ComputerDescriptor(
                "RISCPC", "Acorn", "Risc PC 700 (RISC OS 3.71)", "jemu.system.riscpc.RiscPC", true),
        new ComputerDescriptor("BBC-B", "Acorn", "BBC Model B", "jemu.system.bbc.BBC", true),
        new ComputerDescriptor("ATOM", "Acorn", "Atom", "jemu.system.atom.Atom", true),
        new ComputerDescriptor(
                "ELECTRON", "Acorn", "Electron", "jemu.system.electron.Electron", true),
        new ComputerDescriptor("464PLUS", "Amstrad", "464 Plus", "jemu.system.cpc.CPCPlus", true),
        new ComputerDescriptor(
                "464PLUS128",
                "Amstrad",
                "464 Plus (128K expansion)",
                "jemu.system.cpc.CPCPlus",
                false),
        new ComputerDescriptor("6128PLUS", "Amstrad", "6128 Plus", "jemu.system.cpc.CPCPlus", true),
        new ComputerDescriptor("CPC464", "Amstrad", "CPC 464", "jemu.system.cpc.CPC", true),
        new ComputerDescriptor(
                "CPC464CRTC0", "Amstrad", "CPC 464 (CRTC 0)", "jemu.system.cpc.CPC", false),
        new ComputerDescriptor(
                "CPC464A", "Amstrad", "CPC 464 (DDI-1)", "jemu.system.cpc.CPC", false),
        new ComputerDescriptor(
                "CPC464ACRTC0", "Amstrad", "CPC 464 (DDI-1, CRTC 0)", "jemu.system.cpc.CPC", false),
        new ComputerDescriptor("CPC6128", "Amstrad", "CPC 6128", "jemu.system.cpc.CPC", true),
        new ComputerDescriptor(
                "CPC6128CRTC0", "Amstrad", "CPC 6128 (CRTC 0)", "jemu.system.cpc.CPC", false),
        new ComputerDescriptor("CPC664", "Amstrad", "CPC 664", "jemu.system.cpc.CPC", true),
        new ComputerDescriptor(
                "CPC664CRTC0", "Amstrad", "CPC 664 (CRTC 0)", "jemu.system.cpc.CPC", false),
        new ComputerDescriptor("GX4000", "Amstrad", "GX4000", "jemu.system.cpc.CPCPlus", true),
        new ComputerDescriptor(
                "GX4000128",
                "Amstrad",
                "GX4000 (128K expansion)",
                "jemu.system.cpc.CPCPlus",
                false),
        new ComputerDescriptor("PCW8256", "Amstrad", "PCW 8256", "jemu.system.pcw.PCW", true),
        new ComputerDescriptor("PCW8512", "Amstrad", "PCW 8512", "jemu.system.pcw.PCW", true),
        new ComputerDescriptor("PCW9512", "Amstrad", "PCW 9512", "jemu.system.pcw.PCW", true),
        new ComputerDescriptor("PCW16", "Amstrad", "PCW 16", "jemu.system.pcw16.PCW16", true),
        new ComputerDescriptor("IIE", "Apple", "IIe", "jemu.system.iie.AppleIIe", true),
        new ComputerDescriptor(
                "IIEDRIVE", "Apple", "IIe + Drive II", "jemu.system.iie.AppleIIe", false),
        new ComputerDescriptor(
                "ATARILYNX",
                "Atari",
                "Lynx I (development)",
                "jemu.system.atarilynx.AtariLynx",
                true),
        new ComputerDescriptor(
                "JAGUAR", "Atari", "Jaguar (development)", "jemu.system.jaguar.Jaguar", true),
        new ComputerDescriptor(
                "NGP", "SNK", "Neo Geo Pocket", "jemu.system.ngp.NeoGeoPocket", true),
        new ComputerDescriptor(
                "NGPC", "SNK", "Neo Geo Pocket Color", "jemu.system.ngp.NeoGeoPocket", true),
        new ComputerDescriptor(
                "ATARI2600", "Atari", "2600", "jemu.system.atari2600.Atari2600", true),
        new ComputerDescriptor("AXL", "Atari", "800XL", "jemu.system.axl.Atari800XL", true),
        new ComputerDescriptor("AST", "Atari", "ST", "jemu.system.atari_st.AtariST", true),
        new ComputerDescriptor("LYNX48", "Camputers", "Lynx 48K", "jemu.system.lynx.Lynx", true),
        new ComputerDescriptor("LYNX96", "Camputers", "Lynx 96K", "jemu.system.lynx.Lynx", true),
        new ComputerDescriptor("LYNX128", "Camputers", "Lynx 128K", "jemu.system.lynx.Lynx", true),
        new ComputerDescriptor("C128D", "Commodore", "128D", "jemu.system.c128.C128D", true),
        new ComputerDescriptor(
                "C128D80", "Commodore", "128D (80)", "jemu.system.c128.C128D", false),
        new ComputerDescriptor("C64", "Commodore", "64", "jemu.system.c64.C64", true),
        new ComputerDescriptor(
                "AMIGA", "Commodore", "Amiga 500", "jemu.system.amiga.Amiga500", true),
        new ComputerDescriptor(
                "AMIGA2", "Commodore", "Amiga 500 (2 FDD)", "jemu.system.amiga.Amiga500", false),
        new ComputerDescriptor(
                "AMIGA4", "Commodore", "Amiga 500 (4 FDD)", "jemu.system.amiga.Amiga500", false),
        new ComputerDescriptor(
                "AMIGA600", "Commodore", "Amiga 600", "jemu.system.amiga.Amiga600", true),
        new ComputerDescriptor(
                "AMIGA600TWO",
                "Commodore",
                "Amiga 600 (2 FDD)",
                "jemu.system.amiga.Amiga600",
                false),
        new ComputerDescriptor(
                "AMIGA600FOUR",
                "Commodore",
                "Amiga 600 (4 FDD)",
                "jemu.system.amiga.Amiga600",
                false),
        new ComputerDescriptor(
                "AMIGA1200", "Commodore", "Amiga 1200", "jemu.system.amiga.Amiga1200", true),
        new ComputerDescriptor(
                "AMIGA1200040",
                "Commodore",
                "Amiga 1200 - 68040 (legacy profile)",
                "jemu.system.amiga.Amiga1200_040",
                false),
        new ComputerDescriptor(
                "AMIGA1200TWO",
                "Commodore",
                "Amiga 1200 (2 FDD)",
                "jemu.system.amiga.Amiga1200",
                false),
        new ComputerDescriptor(
                "AMIGA1200FOUR",
                "Commodore",
                "Amiga 1200 (4 FDD)",
                "jemu.system.amiga.Amiga1200",
                false),
        new ComputerDescriptor("C16", "Commodore", "C16", "jemu.system.plus4.Plus4", true),
        new ComputerDescriptor("PETV216K", "Commodore", "PET V2 16k", "jemu.system.pet.PET", false),
        new ComputerDescriptor("PETV232K", "Commodore", "PET", "jemu.system.pet.PET", true),
        new ComputerDescriptor("PETV28K", "Commodore", "PET V2 8k", "jemu.system.pet.PET", false),
        new ComputerDescriptor("PETV432K", "Commodore", "PET V4 32k", "jemu.system.pet.PET", false),
        new ComputerDescriptor("PLUS4", "Commodore", "Plus 4", "jemu.system.plus4.Plus4", true),
        new ComputerDescriptor("SX64", "Commodore", "SX64", "jemu.system.c64.C64", true),
        new ComputerDescriptor("VIC20", "Commodore", "VIC-20", "jemu.system.vic20.VIC20", true),
        new ComputerDescriptor(
                "VIC20E16K", "Commodore", "VIC-20 16k", "jemu.system.vic20.VIC20", false),
        new ComputerDescriptor(
                "VIC20E24K", "Commodore", "VIC-20 24k", "jemu.system.vic20.VIC20", false),
        new ComputerDescriptor(
                "VIC20E32K", "Commodore", "VIC-20 32k", "jemu.system.vic20.VIC20", false),
        new ComputerDescriptor(
                "VIC20E35K", "Commodore", "VIC-20 35k", "jemu.system.vic20.VIC20", false),
        new ComputerDescriptor(
                "VIC20E3K", "Commodore", "VIC-20 3k", "jemu.system.vic20.VIC20", false),
        new ComputerDescriptor(
                "VIC20E8K", "Commodore", "VIC-20 8k", "jemu.system.vic20.VIC20", false),
        new ComputerDescriptor("VZ200", "Dick Smith", "VZ-200", "jemu.system.vz.VZ", true),
        new ComputerDescriptor(
                "VZ200FDC", "Dick Smith", "VZ-200 + FDC", "jemu.system.vz.VZ", false),
        new ComputerDescriptor("VZ300", "Dick Smith", "VZ-300", "jemu.system.vz.VZ", true),
        new ComputerDescriptor(
                "VZ300FDC", "Dick Smith", "VZ-300 + FDC", "jemu.system.vz.VZ", false),
        new ComputerDescriptor(
                "DRAGON32", "Dragon Data Ltd.", "Dragon 32", "jemu.system.dragon.Dragon", true),
        new ComputerDescriptor(
                "DRAGON64", "Dragon Data Ltd.", "Dragon 64", "jemu.system.dragon.Dragon", true),
        new ComputerDescriptor(
                "EP64", "Enterprise", "Enterprise 64", "jemu.system.enterprise.Enterprise", false),
        new ComputerDescriptor(
                "EP128", "Enterprise", "Enterprise", "jemu.system.enterprise.Enterprise", true),
        new ComputerDescriptor(
                "EP64FDC",
                "Enterprise",
                "Enterprise 64 (FDC)",
                "jemu.system.enterprise.Enterprise",
                false),
        new ComputerDescriptor(
                "EP128FDC",
                "Enterprise",
                "Enterprise 128 (FDC)",
                "jemu.system.enterprise.Enterprise",
                false),
        new ComputerDescriptor(
                "SAMCOUPE", "MGT", "SAM Coupé", "jemu.system.samcoupe.SamCoupe", true),
        new ComputerDescriptor(
                "AQUARIUS", "Mattel", "Aquarius", "jemu.system.aquarius.Aquarius", true),
        new ComputerDescriptor(
                "INTELLIVISION",
                "Mattel",
                "Intellivision",
                "jemu.system.intellivision.Intellivision",
                true),
        new ComputerDescriptor("MSX", "MSX", "MSX 1", "jemu.system.msx.MSX", true),
        new ComputerDescriptor(
                "MSX2128", "MSX", "MSX 2 (128K mapper)", "jemu.system.msx2.MSX2", false),
        new ComputerDescriptor(
                "MSX2256", "MSX", "MSX 2 (256K mapper)", "jemu.system.msx2.MSX2", false),
        new ComputerDescriptor("MSX2", "MSX", "MSX 2 (512K mapper)", "jemu.system.msx2.MSX2", true),
        new ComputerDescriptor(
                "MSX2P", "MSX", "MSX 2+ (512K mapper)", "jemu.system.msx2.MSX2", true),
        new ComputerDescriptor(
                "MSX21M", "MSX", "MSX 2 (1MB mapper)", "jemu.system.msx2.MSX2", false),
        new ComputerDescriptor(
                "MSX22M", "MSX", "MSX 2 (2MB mapper)", "jemu.system.msx2.MSX2", false),
        new ComputerDescriptor(
                "MSX24M", "MSX", "MSX 2 (4MB mapper)", "jemu.system.msx2.MSX2", false),
        new ComputerDescriptor(
                "PC38633",
                "PC",
                "386DX/33 + 387 (OPTi 495, preview)",
                "jemu.system.pc486.PC486",
                true),
        new ComputerDescriptor(
                "PC48620", "PC", "486SX/20 (SiS 496)", "jemu.system.pc486.PC486", false),
        new ComputerDescriptor(
                "PC48625", "PC", "486DX/25 (SiS 496)", "jemu.system.pc486.PC486", false),
        new ComputerDescriptor("PC48633", "PC", "486 (SiS 496)", "jemu.system.pc486.PC486", true),
        new ComputerDescriptor(
                "PC48640", "PC", "486DX/40 (SiS 496)", "jemu.system.pc486.PC486", false),
        new ComputerDescriptor(
                "PC48650", "PC", "486DX2/50 (SiS 496)", "jemu.system.pc486.PC486", false),
        new ComputerDescriptor(
                "PC48666", "PC", "486DX2/66 (SiS 496)", "jemu.system.pc486.PC486", false),
        new ComputerDescriptor(
                "FAMICOM", "Nintendo", "Famicom Disk-System", "jemu.system.nes.NES", true),
        new ComputerDescriptor("GBASM", "Nintendo", "Gameboy Advance", "jemu.system.gba.GBA", true),
        new ComputerDescriptor(
                "GBA", "Nintendo", "Gameboy Advance (HD)", "jemu.system.gba.GBA", true),
        new ComputerDescriptor("GB", "Nintendo", "Gameboy Classic", "jemu.system.gbc.GBC", true),
        new ComputerDescriptor("GBC", "Nintendo", "Gameboy Color", "jemu.system.gbc.GBC", true),
        new ComputerDescriptor("SGB", "Nintendo", "Gameboy Super", "jemu.system.gbc.GBC", true),
        new ComputerDescriptor("NESPAL", "Nintendo", "NES (PAL)", "jemu.system.nes.NES", true),
        new ComputerDescriptor("NESNTSC", "Nintendo", "NES (USA)", "jemu.system.nes.NES", true),
        new ComputerDescriptor(
                "SNESNTSC", "Nintendo", "Super Nintendo", "jemu.system.snes.SNES", true),
        new ComputerDescriptor(
                "SNESNTSCLOW",
                "Nintendo",
                "Super Nintendo (Lo-Res)",
                "jemu.system.snes.SNES",
                true),
        new ComputerDescriptor("N64", "Nintendo", "N64", "jemu.system.n64.N64", true),
        new ComputerDescriptor("ORIC", "Oric", "Oric Atmos", "jemu.system.oric.Oric", true),
        new ComputerDescriptor(
                "ORIC1", "Oric", "Oric-1 (BASIC 1.0)", "jemu.system.oric.Oric", true),
        new ComputerDescriptor(
                "A520EX", "Patisonic", "Aleste 520 EX", "jemu.system.a520ex.Aleste520EX", true),
        new ComputerDescriptor("Z9001", "Robotron", "Z9001", "jemu.system.z9001.Z9001", true),
        new ComputerDescriptor("KC85_1", "Robotron", "KC 85/1", "jemu.system.z9001.Z9001", true),
        new ComputerDescriptor("KC87", "Robotron", "KC 87", "jemu.system.z9001.Z9001", true),
        new ComputerDescriptor(
                "A5105", "Robotron", "KC A5105 (BIC)", "jemu.system.a5105.A5105", true),
        new ComputerDescriptor("TRS80", "Radio-Shack", "TRS-80", "jemu.system.trs80.TRS80", true),
        new ComputerDescriptor(
                "COCO1", "Radio-Shack", "Color Computer 1", "jemu.system.coco.Coco", true),
        new ComputerDescriptor(
                "COCO2", "Radio-Shack", "Color Computer 2", "jemu.system.coco.Coco", true),
        new ComputerDescriptor(
                "COCO3", "Radio-Shack", "Color Computer 3", "jemu.system.coco.Coco", true),
        new ComputerDescriptor("SEGAGEAR", "Sega", "Game Gear", "jemu.system.sega.SMS", true),
        new ComputerDescriptor(
                "GENESIS", "Sega", "Genesis / Mega-Drive", "jemu.system.genesis.Genesis", true),
        new ComputerDescriptor(
                "GENESISNTSC",
                "Sega",
                "Genesis / Mega-Drive (NTSC)",
                "jemu.system.genesis.Genesis",
                true),
        new ComputerDescriptor(
                "GENESISPAL",
                "Sega",
                "Genesis / Mega-Drive (PAL)",
                "jemu.system.genesis.Genesis",
                true),
        new ComputerDescriptor(
                "SEGAMASTER", "Sega", "Master System (PAL)", "jemu.system.sega.SMS", true),
        new ComputerDescriptor(
                "SEGAMASTERNTSC", "Sega", "Master System (USA)", "jemu.system.sega.SMS", true),
        new ComputerDescriptor("SG1000", "Sega", "SG-1000", "jemu.system.sg1000.SG1000", true),
        new ComputerDescriptor(
                "SHARPFAMICOM", "Sharp", "Twin-Famicom", "jemu.system.nes.NES", true),
        new ComputerDescriptor(
                "SPECTRUM128",
                "Sinclair",
                "ZX Spectrum 128K",
                "jemu.system.spectrum128k.Spectrum128k",
                true),
        new ComputerDescriptor(
                "SPECTRUMNEXT",
                "Sinclair",
                "ZX Spectrum Next",
                "jemu.system.next.SpectrumNext",
                true),
        new ComputerDescriptor(
                "TURBOSPECTRUM",
                "Sorin Cismas",
                "Turbo Spectrum",
                "jemu.system.cobra2.Cobra2",
                true),
        new ComputerDescriptor("HC85", "ICE Felix", "HC-85", "jemu.system.hc85.HC85", true),
        new ComputerDescriptor(
                "SPECTRUM48", "Sinclair", "ZX Spectrum 48K", "jemu.system.spectrum.Spectrum", true),
        new ComputerDescriptor(
                "SPECTRUM128+3",
                "Sinclair",
                "ZX Spectrum +3",
                "jemu.system.spectrum128k.Spectrum128k",
                true),
        new ComputerDescriptor("ZX80", "Sinclair", "ZX80", "jemu.system.zx.ZX", true),
        new ComputerDescriptor("ZX81", "Sinclair", "ZX81", "jemu.system.zx.ZX", true),
        new ComputerDescriptor("MZ700", "Sharp", "MZ-700", "jemu.system.mz.MZ", true),
        new ComputerDescriptor("MZ800", "Sharp", "MZ-800", "jemu.system.mz.MZ", true),
        new ComputerDescriptor("MTX500", "Memotech", "MTX500 (32 KB)", "jemu.system.mtx.MTX", true),
        new ComputerDescriptor("MTX512", "Memotech", "MTX512 (64 KB)", "jemu.system.mtx.MTX", true),
        new ComputerDescriptor("ACE", "Jupiter Cantab", "Jupiter Ace", "jemu.system.ace.Ace", true),
        new ComputerDescriptor(
                "EINSTEIN", "Tatung", "Einstein TC-01", "jemu.system.einstein.Einstein", true),
        new ComputerDescriptor(
                "TI99", "Texas Instruments", "TI-99/4A", "jemu.system.ti99.TI99", true),
        new ComputerDescriptor(
                "TI99F18A", "Texas Instruments", "TI-99/4A (F18A)", "jemu.system.ti99.TI99", true),
        new ComputerDescriptor(
                "TI99XB",
                "Texas Instruments",
                "TI-99/4A (Extended BASIC)",
                "jemu.system.ti99.TI99",
                true),
        new ComputerDescriptor(
                "TI99EA",
                "Texas Instruments",
                "TI-99/4A (Editor/Assembler)",
                "jemu.system.ti99.TI99",
                true),
        new ComputerDescriptor("TO8", "Thomson", "TO-8", "jemu.system.to8.TO8", true),
        // inactive systems
        new ComputerDescriptor("IIGS", "Apple", "II GS", "jemu.system.iigs.AppleIIGS", true),
        new ComputerDescriptor("SNESPAL", "Nintendo", "SNES (PAL)", "jemu.system.snes.SNES", false),
        new ComputerDescriptor(
                "SNESPALLOW", "Nintendo", "SNES (PAL)(Lo-Res)", "jemu.system.snes.SNES", false),
    };

    public static final String DEFAULT_COMPUTER = "6128PLUS";

    public static final int TYPE_UNKNOWN = 0;
    public static final int TYPE_SNAPSHOT = 1;
    public static final int TYPE_DISC_IMAGE = 2;
    public static final int TYPE_TAPE_IMAGE = 3;

    public static final int STOP = 0;
    public static final int STEP = 1;
    public static final int STEP_OVER = 2;
    public static final int RUN = 3;

    public static final int MAX_FRAME_SKIP = 20;

    // MAX_FILE_SIZE entfernt – keine Größenbeschränkung mehr.
    // Für Abwärtskompatibilität als Konstante erhalten, aber nicht mehr als Limit verwendet.
    /** @deprecated Keine Größenbeschränkung mehr. Konstante nur für Kompatibilität. */
    @Deprecated public static final int MAX_FILE_SIZE = Integer.MAX_VALUE;

    public static boolean debugTiming = false;

    protected Thread thread = new Thread(this);
    protected volatile boolean stopped = false;
    protected volatile int action = STOP;
    protected volatile boolean running = false;
    protected long startTime;
    protected long startCycles;
    protected String romPath;
    protected String filePath;
    protected List<FileDescriptor> files = null;
    protected Display display;
    protected int frameSkip = 0;
    protected boolean useFrameskip = true;
    protected int runTo = -1;
    protected int mode = STOP;
    protected ComputerTimer timer;
    protected long maxResync = 200;

    // Devices used in this computer
    protected List<Device> devices = new ArrayList();

    // Listeners for stopped emulation
    protected List<ActionListener> listeners = new ArrayList(1);

    public static Computer createComputerOld(String name) throws Exception {
        for (int index = 0; index < COMPUTERS.length; index++) {
            if (COMPUTERS[index].key.equalsIgnoreCase(name)) {
                Class cl = Util.findClass(null, COMPUTERS[index].className);
                Constructor con = cl.getConstructor(new Class[] {String.class});
                try (jemu.util.RomFiles.ModelScope scope = jemu.util.RomFiles.forModel(name)) {
                    return (Computer) con.newInstance(new Object[] {name});
                }
            }
        }
        throw new Exception("Computer " + name + " not found");
    }

    static String faultName;

    public static Computer createComputer(String name) {
        try {
            for (int index = 0; index < COMPUTERS.length; index++) {
                if (COMPUTERS[index].key.equalsIgnoreCase(name)) {
                    Class cl = Util.findClass(null, COMPUTERS[index].className);
                    Constructor con = cl.getConstructor(new Class[] {String.class});
                    try (jemu.util.RomFiles.ModelScope scope = jemu.util.RomFiles.forModel(name)) {
                        return (Computer) con.newInstance(new Object[] {name});
                    }
                }
            }
        } catch (Exception ex) {
            if (jemu.util.RomFiles.isStarting()) {
                throw new IllegalStateException("Cannot initialize " + name, ex);
            }
            ex.printStackTrace();
        }
        faultName = name;
        for (ComputerDescriptor COMPUTERS1 : COMPUTERS) {
            if (COMPUTERS1.key.equalsIgnoreCase(name)) {
                faultName = COMPUTERS1.brand + " - " + COMPUTERS1.name;
                break;
            }
        }
        Computer computer = createComputer("C64");
        showError(computer);
        return computer;
    }

    protected static void showError(Computer computer) {
        Thread g =
                new Thread() {
                    public void run() {
                        try {
                            while (computer == null || computer.getDisplay() == null) {
                                Thread.sleep(100);
                            }
                            Display display = computer.getDisplay();
                            int length = faultName.length();
                            if (length < "ERROR: Computer not found:".length()) {
                                length = "ERROR: Computer not found:".length();
                            }
                            length *= 8;
                            length += 2;
                            int posx = (display.getImageWidth() / 2) - (length / 2);
                            display.showError(
                                    posx,
                                    display.getImageHeight() - 26,
                                    "ERROR: Computer not found:\n" + faultName,
                                    255,
                                    350);
                        } catch (Exception ex) {
                        }
                    }
                };
        g.start();
    }

    public Computer(String name) {
        super("Computer: " + name);
        this.name = name;
        jemu.util.RomFiles.selectModel(name);
        jemu.util.RomOverrides.captureForMachine(name);
        thread.start();
    }

    public void setAutoFrameskip(boolean useFrameskip) {
        this.useFrameskip = useFrameskip;
    }

    protected void setBasePath(String path) {
        romPath = jemu.util.RomFiles.systemDirectory(path) + "/rom/";
        filePath = jemu.util.RomFiles.systemDirectory(path) + "/file/";
        Samples.stopAll();
    }

    /** Lets related machine profiles share ROMs without sharing their media folder. */
    protected void setRomBasePath(String path) {
        romPath = jemu.util.RomFiles.systemDirectory(path) + "/rom/";
    }

    public void initialise() {
        reset();
    }

    public Device addDevice(Device device) {
        return addDevice(device, null);
    }

    public Device addDevice(Device device, String name) {
        if (name != null) {
            device.setName(name);
        }
        devices.add(device);
        return device;
    }

    public List<Device> getDevices() {
        return devices;
    }

    protected final String[] allowedFileExtensions = {
        // general
        ".zip",
        ".rar",
        ".bin",
        ".rom",
        ".rpk",
        ".ccc",
        ".bas",
        ".card",
        ".sram",
        // NKC machine code and decoded cassette images
        ".hex",
        ".ihx",
        ".dat",
        ".gosi",
        ".imd",
        ".d80",
        ".d82",
        // Acorn Atom native program and cassette formats
        ".atm",
        ".uef",
        ".uef.gz",
        ".csw",
        ".csw.gz",
        ".wav",
        ".prg",
        // Robotron KC native program images
        ".kcc",
        // Amiga
        ".adf",
        // Aquarius
        ".caq",
        // Intellivision
        ".int",
        // Atari 2600
        ".a26",
        // Atari 800XL
        ".atr",
        // Atari ST
        ".st",
        ".psi",
        ".qed",
        // BBC Model B.
        ".ssd",
        // C64
        ".d64",
        ".d71",
        ".tap",
        ".ace",
        ".mtx",
        ".mzf",
        ".mzt",
        ".crt",
        ".vsf",
        ".t64",
        // CPC
        ".cdt",
        ".dsk",
        ".sna",
        ".cpr",
        ".nex",
        // PCW
        ".td0",
        ".cfi",
        // PC
        ".img",
        ".ima",
        ".iso",
        ".cue",
        ".p4s",
        // Game Gear
        ".gg",
        // Game Boy
        ".gb",
        ".gba",
        ".gbc",
        // Apple II / IIe / IIgs
        ".po",
        ".do",
        ".nib",
        ".2mg",
        ".2img",
        // MSX
        ".mx2",
        // Nintendo NES / SNES
        ".fds",
        ".nes",
        ".sfc",
        ".smc",
        ".snes",
        ".z64",
        // Master System
        ".sms",
        // Genesis
        ".gen",
        // Sinclair
        ".o",
        ".p",
        ".z80",
        ".tzx",
        // TO8
        ".sap",
        ".fd",
        // TRS80
        ".cas",
        // Atari Lynx cartridges and RAM executables
        ".lnx",
        ".lyx",
        ".bll",
        // Atari Jaguar cartridges and RAM executables
        ".j64",
        ".jag",
        ".abs",
        ".cof",
        // Neo Geo Pocket cartridges
        ".ngp",
        ".ngc",
        ".npc",
        ".ngpc",
        // VZ
        ".vz",
    };

    /** Local media first; packaged resources are a fallback, never an applet URL. */
    private InputStream openLocalResource(String name) throws IOException {
        try {
            return new FileInputStream(name);
        } catch (FileNotFoundException missing) {
            String resource = name.replace('\\', '/');
            if (!resource.startsWith("/")) resource = "/" + resource;
            InputStream stream = Computer.class.getResourceAsStream(resource);
            if (stream == null) throw missing;
            return stream;
        }
    }

    public InputStream openFile(String name) throws Exception {
        if (name.toLowerCase().contains("system") && name.endsWith("Files.txt")) {
            generateFilesTxt(name);
        }

        System.out.println("File: " + name);
        InputStream result = openLocalResource(name);

        if (name.toLowerCase().endsWith(".zip")) {
            ZipInputStream str = new ZipInputStream(result);
            str.getNextEntry();
            result = str;
        }
        return result;
    }

    /**
     * Erzeugt die Files.txt im angegebenen Pfad, falls sie nicht existiert. Nur Dateien mit
     * erlaubten Erweiterungen werden aufgenommen.
     */
    private void generateFilesTxt(String filesTxtPath) {
        try {
            File a = new File(filesTxtPath);
            String path = a.getParent();
            Path dirPath = Paths.get(path);

            if (!Files.exists(dirPath)) {
                Files.createDirectories(dirPath);
            }

            if (!a.exists()) {
                File directory = new File(path);

                final Set<String> allowedExtSet =
                        new HashSet<>(Arrays.asList(allowedFileExtensions));

                File[] foundFiles =
                        directory.listFiles(
                                (dir, fileName) -> {
                                    if (fileName.equalsIgnoreCase("Files.txt")) {
                                        return false;
                                    }
                                    String lower = fileName.toLowerCase();
                                    int dotIndex = lower.lastIndexOf('.');
                                    if (dotIndex == -1) {
                                        return false;
                                    }
                                    String ext = lower.substring(dotIndex);
                                    return allowedExtSet.contains(ext);
                                });

                if (foundFiles != null && foundFiles.length > 0) {
                    Arrays.sort(
                            foundFiles, (f1, f2) -> f1.getName().compareToIgnoreCase(f2.getName()));

                    StringBuilder content = new StringBuilder();
                    Map<String, Integer> nameCounter = new HashMap<>();
                    int maxLength = 20;

                    for (File file : foundFiles) {
                        if (file.isFile()) {
                            String fileName = file.getName();

                            int dotIndex = fileName.lastIndexOf('.');
                            String baseName =
                                    (dotIndex != -1) ? fileName.substring(0, dotIndex) : fileName;
                            String extension =
                                    (dotIndex != -1) ? fileName.substring(dotIndex + 1) : "";

                            String safeFileName = fileName.replace(",", ";");
                            String displayName = baseName.replace(",", " ");
                            displayName = displayName.replaceAll("\\s*\\(.*?\\)", "").trim();

                            if (displayName.isEmpty()) {
                                displayName = baseName.replace(",", " ").trim();
                            }

                            String shortName = displayName;
                            if (shortName.length() > maxLength) {
                                shortName = shortName.substring(0, maxLength).trim();
                            }

                            int count = nameCounter.getOrDefault(shortName, 0) + 1;
                            nameCounter.put(shortName, count);

                            if (count > 1) {
                                String suffix = "." + count + ".";
                                int allowedLength = maxLength - suffix.length();
                                if (shortName.length() > allowedLength) {
                                    shortName = shortName.substring(0, allowedLength).trim();
                                }
                                shortName = shortName + suffix;
                            }

                            displayName = shortName;

                            if (!extension.isEmpty()) {
                                displayName = displayName + " [" + extension.toLowerCase() + "]";
                            }

                            content.append(displayName)
                                    .append("=")
                                    .append(safeFileName)
                                    .append("\n");
                        }
                    }

                    if (content.length() > 0) {
                        Files.write(a.toPath(), content.toString().getBytes());
                        System.out.println("Files.txt created: " + filesTxtPath);
                    }
                }
            }
        } catch (Exception e) {
            System.out.println("Error generating Files.txt: " + e.getMessage());
        }
    }

    /**
     * Löscht die Files.txt und erzeugt sie neu. Die interne Dateiliste wird ebenfalls
     * zurückgesetzt.
     */
    public void refreshFiles() {
        if (filePath == null) {
            System.out.println("refreshFiles: filePath not set");
            return;
        }

        String filesTxtPath = filePath + "Files.txt";
        File filesTxt = new File(filesTxtPath);

        if (filesTxt.exists()) {
            if (filesTxt.delete()) {
                System.out.println("Files.txt deleted: " + filesTxtPath);
            } else {
                System.out.println("Failed to delete Files.txt: " + filesTxtPath);
            }
        }

        files = null;
        generateFilesTxt(filesTxtPath);
        System.out.println("Files refreshed for: " + filePath);
    }

    public InputStream openFileOld(String name) throws Exception {
        if (name.toLowerCase().contains("system") && name.endsWith("Files.txt")) {
            File a = new File(name);
            String path = a.getParent();
            Path dirPath = Paths.get(path);

            if (!Files.exists(dirPath)) {
                Files.createDirectories(dirPath);
            }

            if (!a.exists()) {
                File directory = new File(path);
                File[] files =
                        directory.listFiles(
                                (dir, fileName) -> !fileName.equalsIgnoreCase("Files.txt"));

                if (files != null && files.length > 0) {
                    StringBuilder content = new StringBuilder();
                    for (File file : files) {
                        if (file.isFile()) {
                            String fileName = file.getName();
                            String lower = fileName.toLowerCase();
                            if (!lower.endsWith(".sav")
                                    && !lower.endsWith(".ss0")
                                    && !lower.endsWith(".bor")
                                    && !lower.endsWith(".srm")) {
                                String baseName =
                                        fileName.contains(".")
                                                ? fileName.substring(0, fileName.lastIndexOf('.'))
                                                : fileName;
                                content.append(baseName).append("=").append(fileName).append("\n");
                            }
                        }
                    }
                    if (content.length() > 0) {
                        Files.write(a.toPath(), content.toString().getBytes());
                    }
                }
            }
        }

        System.out.println("File: " + name);
        InputStream result = openLocalResource(name);

        if (name.toLowerCase().endsWith(".zip")) {
            ZipInputStream str = new ZipInputStream(result);
            str.getNextEntry();
            result = str;
        }
        return result;
    }

    protected int readStream(InputStream stream, byte[] buffer, int offs, int size)
            throws Exception {
        return readStream(stream, buffer, offs, size, true);
    }

    protected int readStream(InputStream stream, byte[] buffer, int offs, int size, boolean error)
            throws Exception {
        while (size > 0) {
            int read = stream.read(buffer, offs, size);
            if (read == -1) {
                if (error) {
                    throw new Exception("Unexpected end of stream");
                } else {
                    break;
                }
            } else {
                offs += read;
                size -= read;
            }
        }
        return offs;
    }

    protected static byte[] SKIP_BUFFER = new byte[1024];

    protected void skipStream(InputStream stream, int size) throws Exception {
        while (size > 0) {
            int bytes = size > 1024 ? 1024 : size;
            stream.read(SKIP_BUFFER, 0, bytes);
            size -= bytes;
        }
    }

    private void downloadFile(String url, String fileName) throws Exception {
        URL fileUrl = new URL(url);
        URLConnection connection = fileUrl.openConnection();

        try (InputStream inputStream = connection.getInputStream();
                FileOutputStream outputStream = new FileOutputStream(fileName)) {

            byte[] buffer = new byte[1024];
            int bytesRead;
            while ((bytesRead = inputStream.read(buffer)) != -1) {
                outputStream.write(buffer, 0, bytesRead);
            }
            System.out.println("Downloaded " + url + " to " + fileName);
        }
    }

    /**
     * Liest eine Datei vollständig ohne Größenbeschränkung. Erstellt ggf. fehlende Verzeichnisse.
     *
     * @param name Dateipfad
     * @return Dateiinhalt als byte[], oder null bei Fehler
     */
    public byte[] getFile(String name) {
        try {
            File a = new File(name);
            String path = a.getParent();
            if (path != null) {
                Path dirPath = Paths.get(path);
                if (!Files.exists(dirPath)) {
                    Files.createDirectories(dirPath);
                }
            }
        } catch (Exception ex) {
            return null;
        }
        // Keine Größenbeschränkung – liest die Datei vollständig
        return getFile(name, true);
    }

    /**
     * Liest eine Datei mit exakt der angegebenen Größe. Erstellt ggf. fehlende Verzeichnisse. Für
     * Abwärtskompatibilität erhalten.
     *
     * @param name Dateipfad
     * @param size Anzahl zu lesender Bytes
     * @return byte[] der Länge size (ggf. mit Nullbytes aufgefüllt)
     */
    public byte[] getFile(String name, int size) {
        try {
            File a = new File(name);
            String path = a.getParent();
            if (path != null) {
                Path dirPath = Paths.get(path);
                if (!Files.exists(dirPath)) {
                    Files.createDirectories(dirPath);
                }
            }
        } catch (Exception ex) {
        }
        return getFile(name, size, false);
    }

    public byte[] getRom(String name, int size) {
        try (jemu.util.RomFiles.ModelScope scope = jemu.util.RomFiles.forModel(this.name)) {
            return jemu.util.RomFiles.read(name, size);
        } catch (IOException e) {
            throw new RuntimeException("Failed to load ROM: " + name + ": " + e.getMessage(), e);
        }
    }

    public byte[] getRom(String name) {
        try (jemu.util.RomFiles.ModelScope scope = jemu.util.RomFiles.forModel(this.name)) {
            return jemu.util.RomFiles.read(name);
        } catch (IOException e) {
            throw new RuntimeException("Failed to load ROM: " + name + ": " + e.getMessage(), e);
        }
    }

    protected boolean hasRom(String name) {
        try (jemu.util.RomFiles.ModelScope scope = jemu.util.RomFiles.forModel(this.name)) {
            return jemu.util.RomFiles.exists(name);
        }
    }

    /**
     * Liest eine Datei vollständig ohne jede Größenbeschränkung. Verwendet ByteArrayOutputStream,
     * der dynamisch wächst.
     *
     * @param name Dateipfad
     * @param crop true = gibt genau die gelesenen Bytes zurück; false = für interne Verwendung
     *     (immer true sinnvoll bei unbekannter Größe)
     * @return Dateiinhalt als byte[]
     */
    private byte[] getFile(String name, boolean crop) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(8192);
        try {
            InputStream stream = null;
            try {
                stream = openFile(name);
                byte[] chunk = new byte[65536]; // 64 KB Puffer pro Lesevorgang
                int read;
                while ((read = stream.read(chunk)) != -1) {
                    baos.write(chunk, 0, read);
                }
            } finally {
                if (stream != null) {
                    stream.close();
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return baos.toByteArray();
    }

    /**
     * Liest eine Datei mit fixer Puffergröße (Abwärtskompatibilität). Für neue Aufrufe bevorzuge
     * {@link #getFile(String)} oder {@link #getFile(String, boolean)}.
     *
     * @param name Dateipfad
     * @param size Maximale Anzahl zu lesender Bytes
     * @param crop true = Array auf tatsächlich gelesene Bytes kürzen
     * @return Dateiinhalt als byte[]
     */
    public byte[] getFile(String name, int size, boolean crop) {
        // Wenn size == Integer.MAX_VALUE oder sehr groß, nutze die unlimitierte Variante
        if (size == Integer.MAX_VALUE || size <= 0) {
            return getFile(name, crop);
        }

        byte[] buffer = new byte[size];
        int offs = 0;
        try {
            InputStream stream = null;
            try {
                stream = openFile(name);
                while (size > 0) {
                    int read = stream.read(buffer, offs, size);
                    if (read == -1) {
                        break;
                    } else {
                        offs += read;
                        size -= read;
                    }
                }
            } finally {
                if (stream != null) {
                    stream.close();
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        if (crop && offs < buffer.length) {
            byte[] result = new byte[offs];
            System.arraycopy(buffer, 0, result, 0, offs);
            buffer = result;
        }
        return buffer;
    }

    public void setDisplay(Display value) {
        display = value;
        displaySet();
    }

    public Display getDisplay() {
        return display;
    }

    protected void displaySet() {
        display.setScaledDisplay(false);
    }

    public Disassembler getDisassembler() {
        return null;
    }

    public abstract Processor getProcessor();

    public abstract Memory getMemory();

    public void processKeyEvent(KeyEvent e) {
        if (mode == RUN) {
            if (e.getID() == KeyEvent.KEY_PRESSED) {
                keyPressed(e);
                if (e.getKeyCode() == KeyEvent.VK_F12) {
                    reset();
                }
            } else if (e.getID() == KeyEvent.KEY_RELEASED) {
                keyReleased(e);
            }
        }
    }

    public abstract void setPalette(int index);

    public void setBorderColor() {
        display.setBorderColor(getBorderColor());
    }

    public abstract int getBorderColor();

    public abstract void keyPressed(KeyEvent e);

    public abstract void keyReleased(KeyEvent e);

    private boolean mediaSession;
    private boolean restoringMedia;
    private int mediaLoadDepth;

    private String mediaSetting(String suffix) {
        return "MEDIA_" + canonicalModelKey(getName()) + "_" + suffix;
    }

    public final String getLastMediaPath() {
        String path = Settings.get(mediaSetting("PATH"), "");
        if (!path.isEmpty() && !restartMedium(path, Settings.get(mediaSetting("LOADER"), "load"))) {
            forgetLastMedia(); // Migrate entries saved before snapshots were excluded.
            return "";
        }
        return path;
    }

    private static boolean restartMedium(String name, String loader) {
        String lower = name.toLowerCase(Locale.ROOT);
        // A state/program is not an inserted medium, even if it was loaded
        // through the same file dialog as a disk or cartridge.
        if (lower.matches(
                ".*\\.(sna|z80|state|a5s|igs|vsf|vs20|ace|srm|bas|prg|p|o|80|81|xex|nex)$"))
            return false;
        if (!loader.equals("load")) return true; // Explicit disk/HDD/CD mount.
        if (lower.endsWith(".gz"))
            return restartMedium(name.substring(0, name.length() - 3), loader);
        if (lower.endsWith(".zip")) {
            try (ZipFile zip = new ZipFile(name)) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                boolean medium = false;
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if (!entry.isDirectory()
                            && !entry.getName().toLowerCase(Locale.ROOT).endsWith(".zip"))
                        medium |= restartMedium(entry.getName(), "load");
                }
                return medium;
            } catch (IOException ignored) {
                return false;
            }
        }
        return lower.matches(
                ".*\\.(d80|d82|imd|card|sram|dsk|edsk|adf|adl|atr|d64|d71|d81|dsd|ssd|do|po|2mg|2img|nib|g64|dms|mgt|trd|scl|sbt|fd|sdf|ldf|os9|vfd|flp|ima|img|st|msa|dim|psi|raw|hdf|hdd|vhd|vdi|qed|chd|dif|iso|cue|tap|tzx|cdt|csw|uef|wav|mtx|mzf|mzt|t64|cas|k7|caq|taq|rom|bin|cpr|crt|ccc|rpk|grm|mx2|nes|fds|sfc|smc|fig|gb|gbc|cgb|gba|sms|gg|sg|sg1000|md|gen|smd|32x|n64|v64|z64|a26|a78|lnx|j64|jag|ngp|ngc|col|int|vec)$");
    }

    /** Clear the restart entry as well as preventing restoration on eject. */
    public final void forgetLastMedia() {
        Settings.set(mediaSetting("PATH"), "");
        Settings.set(mediaSetting("TYPE"), "0");
        Settings.set(mediaSetting("LOADER"), "load");
    }

    /** Clear native persistent mounts before the front end creates a clean machine. */
    protected boolean ejectCustomMedium(String path) throws Exception {
        return false;
    }

    public final void ejectLastMedia() throws Exception {
        String path = getLastMediaPath();
        if (!path.isEmpty() && ejectCustomMedium(path)) {
            forgetLastMedia();
            return;
        }
        String loader = Settings.get(mediaSetting("LOADER"), "load");
        String method = null;
        if (loader.equals("mountHardDisk")) method = "ejectHardDisk";
        else if (loader.equals("mountCDROM")) method = "ejectCDROM";
        else if (loader.equals("load") && !path.isEmpty()) {
            // Acorn models also expose HDD/CD mounts through their file loader.
            // Their native ejectors clear the existing EXTRAS_* mount settings.
            String lower = path.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".iso") || lower.endsWith(".cue") || lower.endsWith(".bin"))
                method = "ejectCDROM";
            else if (new File(path).length() >= 2097152) method = "ejectHardDisk";
        }
        if (method != null)
            try {
                getClass().getMethod(method).invoke(this);
            } catch (NoSuchMethodException absent) {
                // Other models discard their removable media with the cold restart.
            } catch (InvocationTargetException error) {
                if (error.getCause() instanceof Exception) throw (Exception) error.getCause();
                throw error;
            }
        forgetLastMedia();
    }

    private void rememberMedia(int type, String name, String loader) throws IOException {
        if (!mediaSession || restoringMedia || name == null) return;
        File file = new File(name);
        if (!file.isFile()) file = new File(jemu.util.RomFiles.applicationDirectory(), name);
        if (!file.isFile()) return;
        if (!restartMedium(file.getPath(), loader)) return;
        Settings.set(mediaSetting("TYPE"), Integer.toString(type));
        Settings.set(mediaSetting("LOADER"), loader);
        Settings.set(mediaSetting("PATH"), file.getCanonicalPath());
    }

    /** Preserve specialised mount operations, including their drive number. */
    public final void loadMountedMedia(String loader, int slot, String path) throws Exception {
        if (!Arrays.asList("mountDisk", "mountFloppy", "mountHardDisk", "mountCDROM")
                .contains(loader))
            throw new IllegalArgumentException("Unsupported media operation: " + loader);
        mediaLoadDepth++;
        try {
            if (loader.equals("mountDisk") || loader.equals("mountFloppy"))
                getClass().getMethod(loader, int.class, String.class).invoke(this, slot, path);
            else getClass().getMethod(loader, String.class).invoke(this, path);
            rememberMedia(slot, path, loader);
        } catch (InvocationTargetException error) {
            if (error.getCause() instanceof Exception) throw (Exception) error.getCause();
            throw error;
        } finally {
            mediaLoadDepth--;
            bindMediaDrives();
        }
    }

    @FunctionalInterface
    public interface MediaEjector {
        void eject() throws Exception;
    }

    /** Keep per-drive eject callbacks from clearing another slot's restart entry. */
    public final void ejectFloppyMedia(int slot, String path, MediaEjector operation)
            throws Exception {
        mediaLoadDepth++;
        try {
            operation.eject();
            String loader = Settings.get(mediaSetting("LOADER"), "load");
            if ((loader.equals("mountDisk") || loader.equals("mountFloppy"))
                    && slot == Settings.getInt(mediaSetting("TYPE"), 0)) forgetLastMedia();
            else if (loader.equals("load") && slot == 0 && path != null && !path.isEmpty()) {
                String saved = getLastMediaPath();
                if (!saved.isEmpty()
                        && new File(path)
                                .getCanonicalPath()
                                .equals(new File(saved).getCanonicalPath())) forgetLastMedia();
            }
        } finally {
            mediaLoadDepth--;
            bindMediaDrives();
        }
    }

    public final void forgetMountedMedia(String loader, int slot) {
        if (loader.equals(Settings.get(mediaSetting("LOADER"), "load"))
                && slot == Settings.getInt(mediaSetting("TYPE"), 0)) forgetLastMedia();
    }

    public final void forgetLastTapeMedia() {
        String path = getLastMediaPath().toLowerCase(Locale.ROOT);
        if (path.matches(".*\\.(tap|tzx|cdt|csw|uef|wav|mtx|mzf|mzt|t64|cas|k7|caq|taq|gz)$"))
            forgetLastMedia();
    }

    private void bindMediaDrives() {
        if (!mediaSession) return;
        Drive[] drives = getFloppyDrives();
        if (drives == null) return;
        for (Drive drive : drives)
            if (drive != null)
                drive.setEjectListener(
                        () -> {
                            if (restoringMedia || mediaLoadDepth != 0) return;
                            String saved = getLastMediaPath();
                            if (saved.isEmpty()) return;
                            for (int head = 0; head < 2; head++) {
                                DiscImage disk = drive.getDisc(1 << head);
                                if (disk != null)
                                    try {
                                        if (new File(disk.getName())
                                                .getCanonicalPath()
                                                .equals(new File(saved).getCanonicalPath())) {
                                            forgetLastMedia();
                                            break;
                                        }
                                    } catch (IOException ignored) {
                                    }
                            }
                        });
    }

    /** Called by either front end after hardware and user options are ready. */
    public final void beginMediaSession(boolean restore) {
        mediaSession = true;
        bindMediaDrives();
        String path = getLastMediaPath();
        if (!restore || path.isEmpty()) return;
        if (!new File(path).isFile()) {
            if (display != null)
                display.showMessage(
                        10, 10, "Last medium not found: " + new File(path).getName(), 150);
            return;
        }
        restoringMedia = true;
        try {
            String loader = Settings.get(mediaSetting("LOADER"), "load");
            int type = Settings.getInt(mediaSetting("TYPE"), TYPE_UNKNOWN);
            if (loader.equals("load")) loadFile(type, path);
            else loadMountedMedia(loader, type, path);
        } catch (Exception error) {
            System.err.println("Could not restore medium for " + getName() + ": " + path);
            error.printStackTrace();
            if (display != null)
                display.showMessage(10, 10, "Could not reload: " + new File(path).getName(), 150);
        } finally {
            restoringMedia = false;
        }
    }

    /** All machine loaders enter here; only successful outer loads are saved. */
    private jemu.core.device.tape.TapeDeck cassetteDeck;
    /** Null for models without an implemented cassette-image reader. */
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return null;
    }

    public final jemu.core.device.tape.TapeDeck getTapeDeck() {
        if (cassetteDeck == null) cassetteDeck = createTapeDeck();
        return cassetteDeck;
    }

    public final void loadFile(int type, String name) throws Exception {
        boolean outer = mediaLoadDepth++ == 0;
        try {
            loadFileImpl(type, name);
            if (outer && name != null) {
                jemu.core.device.tape.TapeDeck deck = getTapeDeck();
                if (deck != null && deck.accepts(name)) deck.inserted(name);
            }
            if (outer && mediaSession && !restoringMedia && name != null) {
                rememberMedia(type, name, "load");
            }
        } finally {
            mediaLoadDepth--;
            bindMediaDrives();
        }
    }

    protected void loadFileImpl(int type, String name) throws Exception {
        throw new UnsupportedOperationException("No file loader for " + getName());
    }

    public abstract Dimension getDisplaySize(boolean large);

    public void setLarge(boolean value) {}

    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    public void start() {
        setAction(RUN);
    }

    public void stop() {
        setAction(STOP);
    }

    public void step() {
        setAction(STEP);
    }

    public void stepOver() {
        setAction(STEP_OVER);
    }

    public synchronized void setAction(int value) {
        boolean waitForStop;
        synchronized (thread) {
            waitForStop = running && value != RUN;
            if (value != RUN) action = STOP;
            if (waitForStop) getProcessor().stop();
        }
        if (waitForStop) {
            display.setPainted(true);
            while (running) {
                // RUN can have been published just before Processor.run() clears its
                // stop flag. Reassert the request until that run has actually ended.
                getProcessor().stop();
                try {
                    Thread.sleep(200);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
        synchronized (thread) {
            action = value;
            thread.notify();
        }
    }

    public void dispose() {
        stopped = true;
        stop();
        try {
            if (thread != Thread.currentThread()) {
                thread.join();
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        thread = null;
        display = null;
    }

    protected void emulate(int mode) {
        switch (mode) {
            case STEP:
                getProcessor().step();
                break;
            case STEP_OVER:
                getProcessor().stepOver();
                break;
            case RUN:
                if (runTo == -1) {
                    getProcessor().run();
                } else {
                    getProcessor().runTo(runTo);
                }
                break;
        }
    }

    public void addActionListener(ActionListener listener) {
        listeners.add(listener);
    }

    public void removeActionListener(ActionListener listener) {
        listeners.remove(listener);
    }

    protected void fireActionEvent() {
        ActionEvent e = new ActionEvent(this, 0, null);
        for (int i = 0; i < listeners.size(); i++) {
            ((ActionListener) listeners.get(i)).actionPerformed(e);
        }
    }

    public String getROMPath() {
        return romPath;
    }

    public String getFilePath() {
        return filePath;
    }

    @Override
    public void reset() {
        boolean run = running;
        stop();
        getProcessor().reset();
        if (run) {
            start();
        }
        Samples.stopAll();
    }

    public void resync() {
        timer.resync();
    }

    public void run() {
        while (!stopped) {
            try {
                synchronized (thread) {
                    while (action == STOP && !stopped) thread.wait();
                    if (stopped) break;
                    mode = action;
                    action = STOP;
                    running = true;
                }
                if (mode != STOP) {
                    try {
                        startCycles = getProcessor().getCycles();
                        startTime = timer != null ? timer.getCount() : System.currentTimeMillis();
                        emulate(mode);
                    } finally {
                        running = false;
                        fireActionEvent();
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    public List<FileDescriptor> getFiles() {
        if (files == null) {
            files = new ArrayList();
            LineNumberReader reader = null;
            try {
                reader =
                        new LineNumberReader(
                                new InputStreamReader(openFile(filePath + "Files.txt")));
                String line;
                while ((line = reader.readLine()) != null) {
                    int iDesc = line.indexOf('=');
                    if (iDesc != -1) {
                        String desc = line.substring(0, iDesc).trim();
                        int iName = line.indexOf(',', iDesc + 1);
                        if (iName == -1) {
                            iName = line.length();
                        }
                        String name = line.substring(iDesc + 1, iName).trim();

                        // Semikolons im Dateinamen zurück zu Kommas wandeln
                        name = name.replace(";", ",");

                        String instructions =
                                iName < line.length()
                                        ? line.substring(iName + 1).trim().replace('|', '\n')
                                        : "";
                        files.add(new FileDescriptor(desc, name, instructions));
                    }
                }
            } catch (Exception e) {
                System.out.println("Cannot get file list for " + this);
            } finally {
                if (reader != null) {
                    try {
                        reader.close();
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            }
        }
        return files;
    }

    public List<FileDescriptor> getFilesOld() {
        if (files == null) {
            files = new ArrayList();
            LineNumberReader reader = null;
            try {
                reader =
                        new LineNumberReader(
                                new InputStreamReader(openFile(filePath + "Files.txt")));
                String line;
                while ((line = reader.readLine()) != null) {
                    int iDesc = line.indexOf('=');
                    if (iDesc != -1) {
                        String desc = line.substring(0, iDesc).trim();
                        int iName = line.indexOf(',', iDesc + 1);
                        if (iName == -1) {
                            iName = line.length();
                        }
                        String name = line.substring(iDesc + 1, iName).trim();
                        String instructions =
                                iName < line.length()
                                        ? line.substring(iName + 1).trim().replace('|', '\n')
                                        : "";
                        files.add(new FileDescriptor(desc, name, instructions));
                    }
                }
            } catch (Exception e) {
                System.out.println("Cannot get file list for " + this);
            } finally {
                if (reader != null) {
                    try {
                        reader.close();
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            }
        }
        return files;
    }

    public String getFileInfo(String fileName) {
        String result = null;
        getFiles();
        for (FileDescriptor file : files) {
            if (file.filename.equalsIgnoreCase(fileName)) {
                result = file.instructions;
                break;
            }
        }
        return result;
    }

    public boolean isRunning() {
        return running;
    }

    public void setTimer(ComputerTimer value) {
        timer = value;
    }

    protected void syncProcessor() {
        if (timer != null) {
            syncProcessor(timer.getUpdates(), timer.getDeviation());
        } else {
            syncProcessor(
                    (((getProcessor().getCycles() - startCycles)
                                            * 2000
                                            / getProcessor().getCyclesPerSecond())
                                    + 1)
                            / 2,
                    200);
        }
    }

    @SuppressWarnings({"SleepWhileHoldingLock", "CallToThreadDumpStack"})
    protected void syncProcessor(long count, long deviation) {
        startTime += count;
        startCycles = getProcessor().getCycles();
        long time = timer != null ? timer.getCount() : System.currentTimeMillis();
        if (debugTiming) {
            System.out.println(
                    " E: "
                            + startTime
                            + ", "
                            + time
                            + ", "
                            + deviation
                            + ", cycles="
                            + startCycles
                            + " @ "
                            + System.currentTimeMillis());
        }
        // Native audio clocks advance in blocks. A small positive offset is
        // bounded presentation jitter, not a reason to skip up to twenty frames.
        // Use the timer's own units and advertised tolerance; large overruns
        // still follow the existing catch-up and resynchronisation paths.
        if (timer != null && time > startTime && time - startTime <= Math.max(0L, deviation)) {
            setFrameSkip(0);
            return;
        }
        if (time < startTime - (deviation * 2)) {
            if (debugTiming) System.out.println(" P: " + (startTime - time));
            setFrameSkip(0);
            startTime = time;
        } else if (time > startTime) {
            if (frameSkip == MAX_FRAME_SKIP) {
                setFrameSkip(0);
                if (timer != null) {
                    timer.resync();
                }
                startTime = (timer != null ? timer.getCount() : System.currentTimeMillis());
            } else {
                if (debugTiming) {
                    System.out.println(" S" + frameSkip);
                }
                if (useFrameskip) {
                    setFrameSkip(frameSkip + 1);
                }
            }
        } else {
            try {
                setFrameSkip(0);
                long start = System.currentTimeMillis();
                long last = time;
                int cnt = 0;
                while ((time = timer != null ? timer.getCount() : System.currentTimeMillis())
                        < startTime) {
                    if (timer != null && System.currentTimeMillis() - start > maxResync) {
                        timer.resync();
                        startTime = timer.getCount();
                        break;
                    } else {
                        Thread.sleep(1);
                    }
                    if (debugTiming && last != time) {
                        System.out.print("/" + (time - last));
                    }
                    last = time;
                    cnt++;
                }
                if (debugTiming) {
                    System.out.println(
                            " C:" + cnt + "/" + (time - last) + " @ " + System.currentTimeMillis());
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    public void setMaxResync(long value) {
        maxResync = value;
    }

    public void setFrameSkip(int value) {
        frameSkip = value;
    }

    public void displayLostFocus() {}

    public void updateDisplay(boolean wait) {}

    @Override
    public String getName() {
        return name;
    }

    public void setRunToAddress(int value) {
        runTo = value;
    }

    public void clearRunToAddress() {
        runTo = -1;
    }

    public int getMode() {
        return mode;
    }

    public Drive[] getFloppyDrives() {
        return null;
    }

    /** Drives with activity LEDs; separate from floppy image/control APIs. */
    public Drive[] getActivityDrives() {
        return getFloppyDrives();
    }

    private Runnable driveIndicatorsChangedListener;

    public void setDriveIndicatorsChangedListener(Runnable listener) {
        driveIndicatorsChangedListener = listener;
    }

    protected void notifyDriveIndicatorsChanged() {
        if (driveIndicatorsChangedListener != null) {
            driveIndicatorsChangedListener.run();
        }
    }

    public String getBrand() {
        for (ComputerDescriptor desc : COMPUTERS) {
            if (desc.key.equalsIgnoreCase(name)) {
                return desc.brand;
            }
        }
        return "Unknown";
    }

    public String getSystem() {
        for (ComputerDescriptor desc : COMPUTERS) {
            if (desc.key.equalsIgnoreCase(name)) {
                return desc.name;
            }
        }
        return "Unknown";
    }
}
