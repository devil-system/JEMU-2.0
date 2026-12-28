/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Game Boy / Game Boy Color / Super Game Boy Emulator.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gbc;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import jemu.core.*;
import jemu.core.cpu.LR35902;
import jemu.core.cpu.Processor;
import jemu.core.device.*;
import jemu.core.device.memory.*;
import jemu.core.device.sound.*;
import jemu.ui.*;
import jemu.util.diss.*;

/** Game Boy / Game Boy Color / Super Game Boy Emulator. */
public class GBC extends Computer {

    public int getBorderColor() {
        return 0;
    }

    private static final int BORDER_MAGIC = 0x42524452; // "BRDR"
    private static final int BORDER_VERSION = 1;

    protected static final int CPU_CLOCK_NORMAL = 4194304;
    protected static final int CPU_CLOCK_DOUBLE = 8388608;
    protected static final int FRAME_EVENT = 0;
    protected static final int VBLANK_IRQ = 1;
    protected static final int AUDIO_TEST = 0x40000000;

    protected LR35902 cpu;
    protected GBCMemory memory = new GBCMemory();
    protected GBCPPU ppu;
    protected GBCAPU apu;
    protected GBCTimer timer;
    protected GBCJoypad joypad = new GBCJoypad();
    protected GBCCartridge cartridge = null;

    // SGB
    protected GBCSgb sgb = null; // NEU

    boolean cgbMode = false;
    boolean doubleSpeed = false;
    int audioAdd = 0;
    int audioCount = 0;
    long cpuCycles = 0;
    int ppuDivider = 0;
    int autoSaveFrameCounter = 0;

    protected boolean debug = false;
    boolean isGbc = false;
    boolean isSgb = false;

    protected String currentRomPath = null;

    protected static final int AUTO_SAVE_INTERVAL = 3600;

    // =========================================================================
    // Konstruktor
    // =========================================================================
    public GBC(String name) {
        super(name);
        setBasePath(name.toLowerCase().contains("gbc") ? "gbc" : "gb");
        isSgb = name.toLowerCase().contains("sgb");
        isGbc = name.toLowerCase().contains("gbc");

        cpu = new LR35902(CPU_CLOCK_NORMAL);
        ppu = new GBCPPU(this, FRAME_EVENT, VBLANK_IRQ);
        apu = new GBCAPU(CPU_CLOCK_NORMAL);
        timer = new GBCTimer();

        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        cpu.setGBCMemory(memory);
        memory.setCPU(cpu);
        memory.setPPU(ppu);
        memory.setAPU(apu);
        memory.setTimer(timer);
        memory.setJoypad(joypad);
        memory.setGBC(this);
        timer.setMemory(memory);
        ppu.setMemory(memory);

        addDevice(ppu, "PPU");
        addDevice(apu, "APU");
        addDevice(timer, "Timer");

        SoundPlayer soundPlayer = apu.getSoundPlayer();
        if (soundPlayer != null) {
            audioAdd = soundPlayer.getClockAdder(AUDIO_TEST, CPU_CLOCK_NORMAL);
            setTimer(soundPlayer);
        }
    }

    // =========================================================================
    // Haupt-Zyklus
    // =========================================================================
    @Override
    public void cycle() {
        timer.tick();
        if (doubleSpeed) {
            ppuDivider++;
            if (ppuDivider >= 2) {
                ppuDivider = 0;
                ppu.tick();
                apu.cycle();
                if ((audioCount += audioAdd) >= AUDIO_TEST) {
                    audioCount -= AUDIO_TEST;
                    apu.writeAudio();
                }
            }
        } else {
            ppu.tick();
            apu.cycle();
            if ((audioCount += audioAdd) >= AUDIO_TEST) {
                audioCount -= AUDIO_TEST;
                apu.writeAudio();
            }
        }
        cpuCycles++;
    }

    // =========================================================================
    // Event-Handler
    // =========================================================================
    @Override
    public int event(int id) {
        switch (id) {
            case FRAME_EVENT:
                // SGB Timeout ticken
                if (sgb != null) {
                    sgb.tickTimeout(17556); // ~1 Frame bei 4MHz
                }

                if (frameSkip == 0) {
                    if (ppu != null) {
                        ppu.presentFrame();
                    }
                    display.updateImage(true);
                }
                if (cartridge != null && cartridge.hasBattery() && cartridge.isRamDirty()) {
                    autoSaveFrameCounter++;
                    if (autoSaveFrameCounter >= AUTO_SAVE_INTERVAL) {
                        autoSaveFrameCounter = 0;
                        cartridge.saveSaveRAM();
                    }
                }
                syncProcessor();
                break;

            case VBLANK_IRQ:
                memory.requestInterrupt(GBCMemory.INT_VBLANK);
                break;
        }
        return 0;
    }

    // =========================================================================
    // Initialisierung
    // =========================================================================
    @Override
    public void initialise() {
        System.out.println("=== Game Boy / Game Boy Color / Super Game Boy Emulator ===");
        super.initialise();

        SoundPlayer sp = apu.getSoundPlayer();
        if (sp != null) {
            sp.play();
        }

        cartridge = new GBCCartridge();
        memory.setCartridge(cartridge);
        cgbMode = isGbc;

        String bootFile = romPath + (isGbc ? "cgb_boot.bin" : "dmg_boot.bin");
        byte[] bootRom = this.getRom(bootFile);
        if (bootRom != null && bootRom.length > 0) {
            System.out.println(
                    "[GBC] Boot-ROM loaded: " + bootFile + " (" + bootRom.length + " bytes)");
            memory.setRom(bootRom);
        } else {
            System.out.println("[GBC] WARNING: No boot ROM found at " + bootFile);
            memory.setRom(null);
        }

        reset();
    }

    // =========================================================================
    // Reset
    // =========================================================================
    @Override
    public void reset() {
        saveCartridgeRAM();

        cpuCycles = 0;
        audioCount = 0;
        ppuDivider = 0;
        autoSaveFrameCounter = 0;
        doubleSpeed = false;

        // SGB initialisieren/resetten
        if (isSgb && !cgbMode) {
            if (sgb == null) {
                sgb = new GBCSgb(this, memory, ppu);
            } else {
                sgb.reset();
            }
            joypad.setSGB(sgb);
            ppu.setSGBMode(true, sgb);
            memory.setSGB(sgb); // NEU: Memory kennt SGB
            System.out.println("[GBC] SGB Mode aktiviert");
        } else {
            // Kein SGB
            if (sgb != null) {
                sgb = null;
            }
            joypad.setSGB(null);
            ppu.setSGBMode(false, null);
            memory.setSGB(null);
        }

        memory.reset();
        ppu.reset();
        apu.reset();
        timer.reset();
        joypad.reset();
        if (isGbc) {
            ppu.setCGBMode(cgbMode);
        } else if (isSgb) {
            ppu.setCGBMode(false);
        }

        // SGB-Modus nach reset() erneut setzen (da reset() ihn ggf. löscht)
        if (isSgb && !cgbMode && sgb != null) {
            ppu.setSGBMode(true, sgb);
        }

        if (memory.isBootRomEnabled()) {
            cpu.reset();
            cpu.setClock(CPU_CLOCK_NORMAL);
            cpu.setDoubleSpeed(false);
            recalcAudioAdd(CPU_CLOCK_NORMAL);
            if (ppu != null) {
                ppu.setLCDC(0x00);
            }
            memory.setBootRomIODefaults();
        } else {
            if (cgbMode) {
                cpu.initCGB();
            } else {
                cpu.initDMG();
            }
            cpu.setClock(CPU_CLOCK_NORMAL);
            cpu.setDoubleSpeed(false);
            recalcAudioAdd(CPU_CLOCK_NORMAL);
        }

        super.reset();

        SoundPlayer sp = apu.getSoundPlayer();
        if (sp != null) {
            sp.resync();
        }

        loadCartridgeRAM();
        String stateInfo = "F5: Save state / F9: Load state";
        display.setErrorColor(0x00ff80, 0, 0x009060);
        display.showError(
                (display.getImageWidth() / 2) - ((stateInfo.length() * 8) / 2),
                display.getImageHeight() - 30,
                stateInfo);
    }

    // =========================================================================
    // Dispose
    // =========================================================================
    @Override
    public void dispose() {
        saveCartridgeRAM();
        if (apu != null) {
            SoundPlayer sp = apu.getSoundPlayer();
            if (sp != null) {
                sp.stop();
                sp.dispose();
            }
        }
        super.dispose();
    }

    // =========================================================================
    // Audio
    // =========================================================================
    void recalcAudioAdd(int effectiveClock) {
        SoundPlayer sp = apu.getSoundPlayer();
        if (sp != null) {
            audioAdd = sp.getClockAdder(AUDIO_TEST, effectiveClock);
        }
    }

    // =========================================================================
    // Speed Switch
    // =========================================================================
    public void performSpeedSwitch() {
        doubleSpeed = !doubleSpeed;
        ppuDivider = 0;
        cpu.setClock(doubleSpeed ? CPU_CLOCK_DOUBLE : CPU_CLOCK_NORMAL);
        recalcAudioAdd(CPU_CLOCK_NORMAL);
    }

    // =========================================================================
    // Save State
    // =========================================================================
    protected String deriveSaveStatePath(String romFilePath) {
        if (romFilePath == null) {
            return null;
        }
        int lastDot = romFilePath.lastIndexOf('.');
        return (lastDot >= 0) ? romFilePath.substring(0, lastDot) + ".ss0" : romFilePath + ".ss0";
    }

    protected String deriveBorderPath(String romFilePath) {
        if (romFilePath == null) {
            return null;
        }
        int lastDot = romFilePath.lastIndexOf('.');
        return (lastDot >= 0) ? romFilePath.substring(0, lastDot) + ".bor" : romFilePath + ".bor";
    }

    public void saveState() {
        if (cartridge == null || currentRomPath == null) {
            return;
        }
        try {
            String path = deriveSaveStatePath(currentRomPath);
            GBCSaveState state = new GBCSaveState();
            state.capture(this);
            state.saveToFile(path);

            // Border separat speichern wenn SGB aktiv und Border vorhanden
            if (sgb != null && sgb.hasBorder()) {
                String borderPath = deriveBorderPath(currentRomPath);
                saveBorder(borderPath);
            }

            System.out.println("[GBC] State saved: " + path);
            display.showMessage(10, 10, "STATE SAVED", 128, 60);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void loadState() {
        if (cartridge == null || currentRomPath == null) {
            return;
        }
        try {
            String path = deriveSaveStatePath(currentRomPath);
            GBCSaveState state = GBCSaveState.loadFromFile(path);
            state.restore(this);

            // Border laden wenn .bor vorhanden
            String borderPath = deriveBorderPath(currentRomPath);
            if (new java.io.File(borderPath).exists() && sgb != null) {
                loadBorder(borderPath);
            }

            SoundPlayer sp = apu.getSoundPlayer();
            if (sp != null) {
                sp.resync();
            }
            System.out.println("[GBC] State loaded: " + path);
            display.showMessage(10, 10, "STATE LOADED: " + cartridge.title, 128, 60);
        } catch (Exception e) {
            System.err.println("[GBC] Load State failed: " + e.getMessage());
        }
    }

    protected void saveBorder(String path) throws java.io.IOException {
        java.io.File file = new java.io.File(path);
        java.io.File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }

        java.io.DataOutputStream dos =
                new java.io.DataOutputStream(
                        new java.io.BufferedOutputStream(new java.io.FileOutputStream(file)));
        try {
            dos.writeInt(BORDER_MAGIC);
            dos.writeInt(BORDER_VERSION);

            // Border-Char: 256 Tiles à 32 Bytes (4bpp)
            dos.writeInt(sgb.borderChar.length);
            dos.write(sgb.borderChar);

            // Border-Map: 32×28 Tiles à 2 Bytes
            dos.writeInt(sgb.borderMap.length);
            dos.write(sgb.borderMap);

            // Border-Paletten: ab Index 64 in sgbPalette, 64 Einträge
            // (Paletten 4-7 à 16 Farben)
            for (int i = 64; i < 128; i++) {
                dos.writeInt(sgb.sgbPalette[i]);
            }

            // Flags
            dos.writeBoolean(sgb.borderDirty);
            dos.writeBoolean(sgb.borderRendered);

            dos.flush();
            System.out.println("[GBC] Border saved: " + path);
        } finally {
            dos.close();
        }
    }

    protected void loadBorder(String path) throws java.io.IOException {
        java.io.DataInputStream dis =
                new java.io.DataInputStream(
                        new java.io.BufferedInputStream(new java.io.FileInputStream(path)));
        try {
            int magic = dis.readInt();
            if (magic != BORDER_MAGIC) {
                throw new java.io.IOException("Invalid border file (bad magic)");
            }
            int version = dis.readInt();
            if (version != BORDER_VERSION) {
                throw new java.io.IOException("Unsupported border version: " + version);
            }

            // Border-Char
            int charLen = dis.readInt();
            byte[] borderChar = new byte[charLen];
            dis.readFully(borderChar);
            System.arraycopy(
                    borderChar, 0, sgb.borderChar, 0, Math.min(charLen, sgb.borderChar.length));

            // Border-Map
            int mapLen = dis.readInt();
            byte[] borderMap = new byte[mapLen];
            dis.readFully(borderMap);
            System.arraycopy(
                    borderMap, 0, sgb.borderMap, 0, Math.min(mapLen, sgb.borderMap.length));

            // Border-Paletten (Index 64-127)
            for (int i = 64; i < 128; i++) {
                sgb.sgbPalette[i] = dis.readInt();
            }

            // Flags
            sgb.borderDirty = dis.readBoolean();
            sgb.borderRendered = dis.readBoolean();

            // Border sofort neu rendern
            if (sgb.borderRendered || sgb.borderDirty) {
                sgb.borderDirty = true;
                sgb.renderBorder();
            }

            System.out.println("[GBC] Border loaded: " + path);
        } finally {
            dis.close();
        }
    }

    // =========================================================================
    // Cartridge / ROM
    // =========================================================================
    protected String deriveSavePath(String romFilePath) {
        if (romFilePath == null) {
            return null;
        }
        int lastDot = romFilePath.lastIndexOf('.');
        return (lastDot >= 0) ? romFilePath.substring(0, lastDot) + ".sav" : romFilePath + ".sav";
    }

    protected void setupSavePath() {
        if (cartridge != null && currentRomPath != null) {
            cartridge.setSavePath(deriveSavePath(currentRomPath));
        }
    }

    protected void loadCartridgeRAM() {
        if (cartridge != null && cartridge.hasBattery() && cartridge.getSavePath() != null) {
            cartridge.loadSaveRAM();
        }
    }

    protected void saveCartridgeRAM() {
        if (cartridge != null && cartridge.hasBattery() && cartridge.isRamDirty()) {
            cartridge.saveSaveRAM();
        }
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase();
        if (lower.endsWith(".gb") || lower.endsWith(".gbc") || lower.endsWith(".cgb")) {
            loadROM(name);
        }
    }

    public void loadROM(String filename) throws Exception {
        saveCartridgeRAM();
        currentRomPath = filename;
        InputStream in = openFile(filename);
        try {
            loadROM(in);
        } finally {
            in.close();
        }
    }

    public void loadROM(InputStream in) throws Exception {
        cartridge = new GBCCartridge();
        cartridge.load(in);

        cgbMode = cartridge.supportsCGB();
        //        if (!isGbc && cgbMode){
        //            return;
        //        }
        //        if (isSgb && cgbMode){
        //            return;
        //        }
        memory.setCartridge(cartridge);
        if (isGbc) {
            ppu.setCGBMode(cgbMode);
        } else if (isSgb) {
            ppu.setCGBMode(false);
        }

        boolean sgbActive = isSgb && cartridge.supportsSGB() && !cgbMode;
        if (isSgb && !sgbActive) {
            System.out.println("[GBC] SGB-Emulator, Spiel unterstützt kein SGB ? DMG-Modus");
        }

        setupSavePath();

        String info =
                "=== ROM Info ===\n"
                        + "Title:   "
                        + cartridge.getTitle()
                        + "\n"
                        + "Type:    "
                        + cartridge.getCartridgeTypeName()
                        + "\n"
                        + "ROM:     "
                        + cartridge.getROMSizeKB()
                        + " KB\n"
                        + "RAM:     "
                        + cartridge.getRAMSizeKB()
                        + " KB\n"
                        + "CGB:     "
                        + (cgbMode ? "Yes" : "No (DMG)")
                        + "\n"
                        + "SGB:     "
                        + (cartridge.supportsSGB() ? "Yes" : "No")
                        + "\n"
                        + "MBC:     "
                        + cartridge.getMBCName()
                        + "\n"
                        + "================";
        display.showMessage(10, 10, info, 128, 300);

        if (isSgb) {
            cgbMode = false;
        }
        reset();

        // Gecachten Border laden falls vorhanden
        if (sgb != null && currentRomPath != null) {
            String borderPath = deriveBorderPath(currentRomPath);
            if (new java.io.File(borderPath).exists()) {
                try {
                    loadBorder(borderPath);
                    System.out.println("[GBC] Cached border loaded from: " + borderPath);
                } catch (Exception e) {
                    System.err.println("[GBC] Could not load cached border: " + e.getMessage());
                }
            }
        }
    }

    // =========================================================================
    // Display
    // =========================================================================
    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        if (ppu != null) {
            ppu.setDisplay(display);
        }
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        if (ppu != null) {
            return new Dimension(ppu.getRenderWidth(), ppu.getRenderHeight());
        }
        return new Dimension(GBCPPU.RENDER_WIDTH_GB, GBCPPU.RENDER_HEIGHT_GB);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? isSgb ? Display.SCALE_3 : Display.SCALE_2 : Display.SCALE_1;
    }

    // =========================================================================
    // Input
    // =========================================================================
    @Override
    public void keyPressed(KeyEvent e) {
        joypad.keyPressed(e.getKeyCode());
        memory.requestInterrupt(GBCMemory.INT_JOYPAD);
    }

    @Override
    public void keyReleased(KeyEvent e) {
        int code = e.getKeyCode();
        if (code == KeyEvent.VK_F11 && !doubleSpeed) {
            ppu.setNextPalette();
        } else if (code == KeyEvent.VK_F5) {
            saveState();
        } else if (code == KeyEvent.VK_F9) {
            loadState();
        } else if (code == KeyEvent.VK_F8) {
            if (cartridge != null && cartridge.hasBattery()) {
                cartridge.saveSaveRAM();
                System.out.println("[GBC] Manual save triggered (F8)");
            }
        }
        joypad.keyReleased(code);
    }

    @Override
    public void displayLostFocus() {
        joypad.reset();
        saveCartridgeRAM();
    }

    // =========================================================================
    // Geräte-Getter
    // =========================================================================
    @Override
    public Memory getMemory() {
        return memory;
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public Disassembler getDisassembler() {
        return new DissLR35902();
    }

    public GBCPPU getPPU() {
        return ppu;
    }

    public GBCAPU getAPU() {
        return apu;
    }

    public GBCTimer getTimer() {
        return timer;
    }

    public GBCJoypad getJoypad() {
        return joypad;
    }

    public GBCCartridge getCartridge() {
        return cartridge;
    }

    public GBCSgb getSGB() {
        return sgb;
    } // NEU

    public boolean isCGBMode() {
        return cgbMode;
    }

    public boolean isDoubleSpeed() {
        return doubleSpeed;
    }

    public void setDoubleSpeed(boolean ds) {
        this.doubleSpeed = ds;
    }

    public boolean isSGBMode() {
        return isSgb && sgb != null;
    } // NEU

    public void setDebug(boolean debug) {
        this.debug = debug;
        if (ppu != null) {
            ppu.setDebug(debug);
        }
        if (apu != null) {
            apu.setDebug(debug);
        }
    }

    public void setPalette(int index) {
        if (ppu != null) {
            ppu.setPaletteSet(index);
        }
    }
}
