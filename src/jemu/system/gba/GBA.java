/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Game Boy Advance hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gba;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.util.zip.CRC32;
import jemu.core.*;
import jemu.core.cpu.ARM7TDMI;
import jemu.core.cpu.Processor;
import jemu.core.device.*;
import jemu.core.device.memory.*;
import jemu.core.device.sound.*;
import jemu.ui.*;
import jemu.util.diss.*;

public class GBA extends Computer {

    public static final int CPU_CLOCK = 16777216;

    protected static final int FRAME_EVENT = 0;
    protected static final int VBLANK_EVENT = 1;
    protected static final int AUDIO_TEST = 0x40000000;
    protected static final int AUTO_SAVE_INTERVAL = 600;

    protected ARM7TDMI cpu;
    protected GBAMemory memory;
    protected GBAPPU ppu;
    protected GBAAPU apu;
    protected GBATimer gbaTimer;
    protected GBAJoypad joypad;
    protected GBADMA dma;
    protected byte[] romData;
    protected byte[] biosData;
    protected int audioAdd = 0;
    protected int audioCount = 0;
    protected long cpuCycles = 0;
    protected boolean skipBios = false;
    protected long frameCounter = 0;
    protected boolean romLoaded = false;
    protected boolean biosValid = false;
    protected boolean warnedMissingBios = false;
    protected int autoSaveFrameCounter = 0;
    protected String currentRomPath = null;
    protected PrintWriter debugLog = null;
    protected File debugLogFile = new File(System.getProperty("user.home"), "gba-debug.log");
    protected int lastLoggedPC = 0;
    protected int lastLoggedRegion = -1;
    protected boolean loggedInvalidPC = false;
    protected boolean debugEnabled = Boolean.getBoolean("jemu.gba.debug");
    protected boolean lcdDisplayEffect = false;

    public GBA(String name) {
        super(name);
        setBasePath("gba");
        memory = new GBAMemory();
        joypad = new GBAJoypad();
        gbaTimer = new GBATimer(memory);
        dma = new GBADMA(memory);
        apu = new GBAAPU(CPU_CLOCK);
        ppu = new GBAPPU(this, FRAME_EVENT, VBLANK_EVENT);
        ppu.isDoubleSize = !name.toLowerCase().contains("sm");
        cpu = new ARM7TDMI(CPU_CLOCK);
        cpu.setMemoryDevice(memory);
        memory.setCPU(cpu);
        memory.setPPU(ppu);
        memory.setAPU(apu);
        memory.setTimer(gbaTimer);
        memory.setJoypad(joypad);
        memory.setDMA(dma);
        memory.setGBA(this);
        joypad.setMemory(memory);
        gbaTimer.setMemory(memory);
        dma.setMemory(memory);
        dma.setCPU(cpu);
        ppu.setMemory(memory);
        cpu.setCycleDevice(this);
        addDevice(ppu, "PPU");
        addDevice(apu, "APU");
        addDevice(gbaTimer, "Timer");
        addDevice(dma, "DMA");
        SoundPlayer soundPlayer = apu.getSoundPlayer();
        if (soundPlayer != null) {
            audioAdd = soundPlayer.getClockAdder(AUDIO_TEST, CPU_CLOCK);
            setTimer(soundPlayer);
        }
    }

    @Override
    public void setPalette(int p) {}

    @Override
    public int getBorderColor() {
        return 0;
    }

    @Override
    public void initialise() {
        System.out.println("=== Game Boy Advance Emulator ===");
        biosData = loadBios();
        if (biosData != null && biosData.length == 0x4000) {
            biosValid = true;
            System.out.println(
                    "[GBA] BIOS loaded: "
                            + biosData.length
                            + " bytes, crc32="
                            + hex(crc32(biosData), 8));
            memory.setBios(biosData);
        } else {
            biosValid = false;
            int size = biosData == null ? 0 : biosData.length;
            System.err.println("[GBA] ERROR: No valid 16KB BIOS found. Got " + size + " bytes.");
            System.err.println(
                    "[GBA]        Expected resource/file: jemu/" + romPath + "gba_bios.bin");
            System.err.println(
                    "[GBA]        Commercial games often black-screen when BIOS SWI calls hit empty BIOS memory.");
            memory.setBios(new byte[0x4000]);
        }
        SoundPlayer sp = apu.getSoundPlayer();
        if (sp != null) {
            sp.play();
        }
        if (ppu.isDoubleSize) {
            display.showMessage(
                    10,
                    10,
                    "[GBA]: F5 - Save State, F9 - Load state,\n       F10 - Toggle BIOS Skip, F11 - Toggle LCD Mode");
        } else {
            display.showMessage(
                    4,
                    10,
                    "[GBA]: F5 - Save State\n       F9 - Load state,\n       F10 - Toggle BIOS Skip");
        }
        reset();
    }

    protected byte[] loadBios() {
        String[] fileCandidates = {
            "src/jemu/system/gba/rom/gba_bios.bin",
            "jemu/src/jemu/system/gba/rom/gba_bios.bin",
            "system/gba/rom/gba_bios.bin",
            "jemu/system/gba/rom/gba_bios.bin"
        };
        for (String candidate : fileCandidates) {
            File file = new File(candidate);
            if (file.exists()) {
                try {
                    byte[] data = readFile(file);
                    if (data != null && data.length > 0) {
                        System.out.println("[GBA] BIOS candidate loaded: " + file.getPath());
                        return data;
                    }
                } catch (IOException ignored) {
                }
            }
        }

        String[] resourceCandidates = {
            romPath + "gba_bios.bin", romPath + "GBA_bios.rom", romPath + "open_gba_bios.bin"
        };
        for (String candidate : resourceCandidates) {
            try {
                byte[] data = getRom(candidate);
                if (data != null && data.length > 0) {
                    System.out.println("[GBA] BIOS candidate loaded: jemu/" + candidate);
                    return data;
                }
            } catch (RuntimeException ex) {
                if (debugEnabled) {
                    System.err.println(
                            "[GBA] BIOS candidate missing: jemu/"
                                    + candidate
                                    + " ("
                                    + ex.getMessage()
                                    + ")");
                }
            }
        }
        return null;
    }

    private byte[] readFile(File file) throws IOException {
        ByteArrayOutputStream out =
                new ByteArrayOutputStream((int) Math.min(file.length(), 0x4000));
        InputStream in = new FileInputStream(file);
        try {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) >= 0) {
                out.write(buffer, 0, count);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    @Override
    public void reset() {
        saveBackup();
        cpuCycles = 0;
        audioCount = 0;
        frameCounter = 0;
        autoSaveFrameCounter = 0;
        memory.reset();
        if (biosData != null && biosData.length == 0x4000) {
            memory.setBios(biosData);
        }
        apu.setSkipBoot(skipBios || !biosValid);
        ppu.reset();
        apu.reset();
        gbaTimer.reset();
        joypad.reset();
        dma.reset();
        cpu.reset();
        super.reset();
        checkSkipBios();
        SoundPlayer sp = apu.getSoundPlayer();
        if (sp != null) {
            sp.resync();
        }
    }

    @Override
    public void dispose() {
        saveBackup();
        closeDebugLog();
        if (apu != null) {
            SoundPlayer sp = apu.getSoundPlayer();
            if (sp != null) {
                sp.stop();
                sp.dispose();
            }
        }
        super.dispose();
    }

    protected void checkSkipBios() {
        if (skipBios || !biosValid) {
            if (!biosValid) {
                warnedMissingBios = true;
                System.err.println(
                        "[GBA] Booting without a valid BIOS; SWI calls will probably fail.");
            } else {
                System.out.println(
                        "[GBA] Skipping BIOS boot animation and starting cartridge at 0x08000000.");
            }
            cpu.setCPSR((cpu.getCPSR() & ~0x1F) | ARM7TDMI.MODE_SYSTEM);
            cpu.setRegister(ARM7TDMI.ARM_SP, 0x03007F00);
            cpu.setRegisterBanked(ARM7TDMI.MODE_IRQ, ARM7TDMI.ARM_SP, 0x03007FA0);
            cpu.setRegisterBanked(ARM7TDMI.MODE_SUPERVISOR, ARM7TDMI.ARM_SP, 0x03007FE0);
            cpu.setPC(0x08000000);
            memory.setPostFlag(1);
            ppu.applySkipBootState();
        } else {
            System.out.println("[GBA] Executing BIOS from 0x00000000.");
        }
    }

    @Override
    public void cycle() {
        cycle(1);
    }

    public void cycle(int cycles) {
        if (cycles <= 0) {
            return;
        }
        gbaTimer.tick(cycles);
        ppu.tick(cycles);
        apu.tick(cycles);
        memory.getIO().addSerialClocks(cycles);
        audioCount += audioAdd * cycles;
        while (audioCount >= AUDIO_TEST) {
            audioCount -= AUDIO_TEST;
            apu.writeAudio();
        }
        cpuCycles += cycles;
    }

    @Override
    public int event(int id) {
        switch (id) {
            case FRAME_EVENT:
                frameCounter++;
                if (display != null && frameSkip == 0) {
                    //                    display.setScaledDisplay(true);
                    display.updateImage(false);
                }
                autoSaveBackup();
                logFrameStatus();
                syncProcessor();
                break;
            case VBLANK_EVENT:
                break;
        }
        return 0;
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase();
        if (lower.endsWith(".gba") || lower.endsWith(".rom") || lower.endsWith(".bin")) {
            loadROM(name);
        } else {
            throw new IOException("[GBA] Unsupported file type: " + name);
        }
    }

    public void loadROM(String filename) throws Exception {
        saveBackup();
        currentRomPath = filename;
        InputStream in = openFile(filename);
        try {
            loadROM(in);
            System.out.println("[GBA] ROM loaded: " + filename);
        } finally {
            in.close();
        }
    }

    public void loadROM(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] tmp = new byte[8192];
        int r;
        while ((r = in.read(tmp)) != -1) {
            buf.write(tmp, 0, r);
        }
        romData = buf.toByteArray();
        if (romData.length < 0xC0) {
            throw new EOFException(
                    "[GBA] ROM is too small to contain a valid GBA header: "
                            + romData.length
                            + " bytes");
        }
        loadROMData(romData);
    }

    protected void loadROMData(byte[] data) {
        if (debugEnabled) {
            openDebugLog();
        } else {
            closeDebugLog();
        }
        memory.setROM(data);
        byte[] gameCode = new byte[3];
        if (data.length > 0xAC + 3) {
            System.arraycopy(data, 0xAC, gameCode, 0, 3);
        }
        db.GameEntry entry = db.lookupGame(gameCode);
        if (entry == null) {
            entry = db.autodetectGameFeatures(data);
        }
        memory.setBackupType(entry.storage);
        loadBackup();
        romLoaded = true;
        String title = readROMTitle(data);
        System.out.println("[GBA] Title:  " + title);
        System.out.println("[GBA] Code:   " + new String(gameCode));
        System.out.println("[GBA] Backup: " + entry.storage);
        System.out.println("[GBA] GPIO:   " + entry.gpio);
        System.out.println(
                "[GBA] Size:   " + data.length + " bytes (" + (data.length / 1024) + " KB)");
        System.out.println("[GBA] CRC32:  " + hex(crc32(data), 8));
        System.out.println("[GBA] Entry:  PC will start at 0x08000000 after reset");
        debug(
                "ROM title="
                        + title
                        + " code="
                        + new String(gameCode)
                        + " backup="
                        + entry.storage
                        + " size="
                        + data.length
                        + " crc32="
                        + hex(crc32(data), 8));
        if (display != null) {
            String info =
                    "=== GBA ROM ===\n"
                            + "Title:  "
                            + title
                            + "\n"
                            + "Code:   "
                            + new String(gameCode)
                            + "\n"
                            + "Backup: "
                            + entry.storage
                            + "\n"
                            + "Size:   "
                            + (data.length / 1024)
                            + " KB";
            display.showMessage(10, 10, info, 128, 64);
        }
        reset();
        dumpRuntimeState("after ROM reset");
    }

    protected void logFrameStatus() {
        if (!romLoaded || !debugEnabled) {
            return;
        }
        if (frameCounter <= 10 || frameCounter % 60 == 0) {
            debugState("frame " + frameCounter);
        }
        if (frameCounter <= 5 || frameCounter % 300 == 0) {
            GBAIORegisters io = memory.getIO();
            System.out.println(
                    "[GBA] frame="
                            + frameCounter
                            + " pc="
                            + hex(cpu.getProgramCounter(), 8)
                            + " cpsr="
                            + hex(cpu.getCPSR(), 8)
                            + " dispcnt="
                            + hex(io.dispcnt, 4)
                            + " vcount="
                            + io.getVCount()
                            + " ime="
                            + io.ime
                            + " ie="
                            + hex(io.ie, 4)
                            + " if="
                            + hex(io.ifl, 4)
                            + " cycles="
                            + cpu.getCycles());
            if (warnedMissingBios) {
                System.err.println(
                        "[GBA] Still running without valid BIOS; a black screen is expected for many games.");
            }
        }
    }

    protected String deriveSavePath(String romFilePath) {
        if (romFilePath == null) {
            return null;
        }
        int lastDot = romFilePath.lastIndexOf('.');
        return (lastDot >= 0) ? romFilePath.substring(0, lastDot) + ".sav" : romFilePath + ".sav";
    }

    protected String deriveSaveStatePath(String romFilePath) {
        if (romFilePath == null) {
            return null;
        }
        int lastDot = romFilePath.lastIndexOf('.');
        return (lastDot >= 0) ? romFilePath.substring(0, lastDot) + ".ss0" : romFilePath + ".ss0";
    }

    protected boolean hasBatteryBackup() {
        return memory != null && memory.getBackup() != null && memory.getBackup().hasStorage();
    }

    protected void loadBackup() {
        if (!hasBatteryBackup() || currentRomPath == null) {
            return;
        }
        File file = new File(deriveSavePath(currentRomPath));
        if (!file.exists()) {
            return;
        }
        try {
            memory.getBackup().setData(readFile(file));
            memory.getBackup().clearDirty();
            System.out.println("[GBA] Save loaded: " + file.getPath());
        } catch (IOException ex) {
            System.err.println("[GBA] Could not load save: " + ex.getMessage());
        }
    }

    protected void saveBackup() {
        if (!hasBatteryBackup() || currentRomPath == null || !memory.getBackup().isDirty()) {
            return;
        }
        File file = new File(deriveSavePath(currentRomPath));
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try {
            FileOutputStream out = new FileOutputStream(file);
            try {
                out.write(memory.getBackup().getData());
            } finally {
                out.close();
            }
            memory.getBackup().clearDirty();
            System.out.println("[GBA] Save written: " + file.getPath());
        } catch (IOException ex) {
            System.err.println("[GBA] Could not save backup: " + ex.getMessage());
        }
    }

    protected void autoSaveBackup() {
        if (!hasBatteryBackup() || !memory.getBackup().isDirty()) {
            autoSaveFrameCounter = 0;
            return;
        }
        autoSaveFrameCounter++;
        if (autoSaveFrameCounter >= AUTO_SAVE_INTERVAL) {
            autoSaveFrameCounter = 0;
            saveBackup();
        }
    }

    public void saveState() {
        if (currentRomPath == null) {
            return;
        }
        try {
            String path = deriveSaveStatePath(currentRomPath);
            GBASaveState state = new GBASaveState();
            state.capture(this);
            state.saveToFile(path);
            saveBackup();
            System.out.println("[GBA] State saved: " + path);
            if (display != null) {
                display.showMessage(10, 10, "STATE SAVED", 128, 60);
            }
        } catch (Exception ex) {
            System.err.println("[GBA] Save State failed: " + ex.getMessage());
            ex.printStackTrace();
        }
    }

    public void loadState() {
        if (currentRomPath == null) {
            return;
        }
        try {
            boolean wasLCDEffect = lcdDisplayEffect;
            String path = deriveSaveStatePath(currentRomPath);
            GBASaveState state = GBASaveState.loadFromFile(path);
            state.restore(this);
            ppu.setLCDDisplayEffect(wasLCDEffect);
            lcdDisplayEffect = wasLCDEffect;
            SoundPlayer sp = apu.getSoundPlayer();
            if (sp != null) {
                sp.resync();
            }
            System.out.println("[GBA] State loaded: " + path);
            if (display != null) {
                display.showMessage(10, 10, "STATE LOADED", 128, 60);
            }
        } catch (Exception ex) {
            System.err.println("[GBA] Load State failed: " + ex.getMessage());
        }
    }

    protected void dumpRuntimeState(String reason) {
        GBAIORegisters io = memory.getIO();
        System.out.println(
                "[GBA] State ("
                        + reason
                        + "): pc="
                        + hex(cpu.getProgramCounter(), 8)
                        + ", sp="
                        + hex(cpu.getSP(), 8)
                        + ", cpsr="
                        + hex(cpu.getCPSR(), 8)
                        + ", dispcnt="
                        + hex(io.dispcnt, 4)
                        + ", postflg="
                        + io.postflg);
        debugState(reason);
    }

    protected void openDebugLog() {
        closeDebugLog();
        try {
            debugLog = new PrintWriter(new BufferedWriter(new FileWriter(debugLogFile, false)));
            lastLoggedPC = 0;
            lastLoggedRegion = -1;
            loggedInvalidPC = false;
            System.out.println("[GBA] Debug log: " + debugLogFile.getAbsolutePath());
            debug("opened");
        } catch (IOException ex) {
            debugLog = null;
            System.err.println(
                    "[GBA] Could not open debug log " + debugLogFile.getAbsolutePath() + ": " + ex);
        }
    }

    protected void closeDebugLog() {
        if (debugLog != null) {
            debug("closed");
            debugLog.flush();
            debugLog.close();
            debugLog = null;
        }
    }

    public void debug(String msg) {
        if (debugLog == null) {
            return;
        }
        debugLog.println(
                System.currentTimeMillis()
                        + " cycles="
                        + (cpu != null ? cpu.getCycles() : 0)
                        + " frame="
                        + frameCounter
                        + " "
                        + msg);
    }

    public void debugState(String reason) {
        if (debugLog == null || cpu == null || memory == null) {
            return;
        }
        GBAIORegisters io = memory.getIO();
        debug(
                reason
                        + " pc="
                        + hex(cpu.getProgramCounter(), 8)
                        + " rawpc="
                        + hex(cpu.getRawPC(), 8)
                        + " sp="
                        + hex(cpu.getSP(), 8)
                        + " lr="
                        + hex(cpu.getLR(), 8)
                        + " cpsr="
                        + hex(cpu.getCPSR(), 8)
                        + " mode="
                        + (cpu.getExecutionMode() == ARM7TDMI.EXEC_THUMB ? "THUMB" : "ARM")
                        + " dispcnt="
                        + hex(io.dispcnt, 4)
                        + " dispstat="
                        + hex(io.dispstat, 4)
                        + " vcount="
                        + io.getVCount()
                        + " ime="
                        + io.ime
                        + " ie="
                        + hex(io.ie, 4)
                        + " if="
                        + hex(io.ifl, 4)
                        + " waitcnt="
                        + hex(io.waitcnt, 4)
                        + " halted="
                        + cpu.isHalted());
    }

    protected void checkDebugPC() {
        if (debugLog == null || !romLoaded || cpu == null) {
            return;
        }
        int pc = cpu.getProgramCounter();
        int region = (pc >>> 24) & 0x0F;
        if (region != lastLoggedRegion) {
            lastLoggedRegion = region;
            debugState("pc region changed to 0x" + Integer.toHexString(region));
        }
        if (!loggedInvalidPC && isInvalidExecutionAddress(pc)) {
            loggedInvalidPC = true;
            debugState("INVALID EXECUTION ADDRESS");
        }
        lastLoggedPC = pc;
    }

    protected boolean isInvalidExecutionAddress(int pc) {
        int addr = pc & 0x0FFFFFFF;
        int region = addr >>> 24;
        switch (region) {
            case 0x00:
                return addr >= 0x4000;
            case 0x02:
            case 0x03:
            case 0x08:
            case 0x09:
            case 0x0A:
            case 0x0B:
            case 0x0C:
            case 0x0D:
                return false;
            default:
                return true;
        }
    }

    protected long crc32(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return crc.getValue();
    }

    protected String hex(long value, int digits) {
        String s = Long.toHexString(value).toUpperCase();
        while (s.length() < digits) {
            s = "0" + s;
        }
        if (s.length() > digits) {
            s = s.substring(s.length() - digits);
        }
        return "0x" + s;
    }

    protected String readROMTitle(byte[] data) {
        if (data.length < 0xA0 + 12) {
            return "UNKNOWN";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            char c = (char) (data[0xA0 + i] & 0xFF);
            if (c == 0) {
                break;
            }
            sb.append(c);
        }
        return sb.toString().trim();
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        if (ppu != null) {
            ppu.setDisplay(display);
        }
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return ppu.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        if (ppu.isDoubleSize) {
            return large ? Display.SCALE_2 : Display.SCALE_1;
        }
        return large ? Display.SCALE_3 : Display.SCALE_2;
    }

    @Override
    public void keyPressed(KeyEvent e) {
        boolean irq = joypad.keyPressed(e.getKeyCode());
        if (irq) {
            memory.requestInterrupt(GBAMemory.INT_KEYPAD);
        }
        if (cpu.isHalted()) {
            cpu.setHalted(false);
        }
    }

    @Override
    public void keyReleased(KeyEvent e) {
        int code = e.getKeyCode();
        switch (code) {
            case KeyEvent.VK_F5:
                saveState();
                break;
            case KeyEvent.VK_F9:
                loadState();
                break;
            case KeyEvent.VK_F8:
                saveBackup();
                break;
            case KeyEvent.VK_F11:
                lcdDisplayEffect = !lcdDisplayEffect;
                ppu.setLCDDisplayEffect(lcdDisplayEffect);
                if (display != null) {
                    display.showMessage(
                            10, 10, lcdDisplayEffect ? "LCD EFFECT ON" : "LCD EFFECT OFF", 128, 60);
                }
                break;
            case KeyEvent.VK_F10:
                skipBios = !skipBios;
                display.showMessage(10, 10, skipBios ? "BIOS SKIP ON" : "BIOS SKIP OFF", 128, 60);
                reset();
                break;
            default:
                break;
        }
        joypad.keyReleased(code);
    }

    @Override
    public void displayLostFocus() {
        joypad.reset();
        saveBackup();
    }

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
        return new DissARM7TDMI();
    }

    public GBAPPU getPPU() {
        return ppu;
    }

    public GBAAPU getAPU() {
        return apu;
    }

    public GBATimer getTimer() {
        return gbaTimer;
    }

    public GBAJoypad getJoypad() {
        return joypad;
    }

    public GBADMA getDMA() {
        return dma;
    }

    public void setSkipBios(boolean skip) {
        this.skipBios = skip;
    }

    public boolean isSkipBios() {
        return skipBios;
    }
}
