/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TI-99/4A console skeleton assembled from the real bus devices: TMS9900,
 *               9901-style CRU, TMS9918A VDP, TMS9919 sound and keyboard matrix.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ti99;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.nio.file.Path;
import jemu.core.cpu.Processor;
import jemu.core.cpu.TMS9900;
import jemu.core.device.Computer;
import jemu.core.device.Device;
import jemu.core.device.memory.Memory;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.DissTMS9900;

/**
 * TI-99/4A console skeleton assembled from the real bus devices: TMS9900, 9901-style CRU, TMS9918A
 * VDP, TMS9919 sound and keyboard matrix.
 *
 * <p>The class is deliberately not added to Computer.COMPUTERS. Applications that maintain a
 * private machine registry can construct it directly.
 */
public class TI99 extends Computer implements TMS9900.CRU {
    public static final int CPU_CLOCK = 3000000;
    private static final int VDP_INTERRUPT = 1;
    private static final int FRAME_EVENT = 0;
    private final String configuredModule;

    private final TI99Memory memory = new TI99Memory();
    private final TI99VDP vdp;
    private final TI99Keyboard keyboard = new TI99Keyboard();
    private final TI99Sound sound = new TI99Sound();
    private final TI99Speech speech = new TI99Speech();
    private final TI99Floppy floppy =
            new TI99Floppy(
                    new Runnable() {
                        public void run() {
                            TI99.this.cycle();
                        }
                    });
    private final TMS9900 cpu = new TMS9900(CPU_CLOCK);
    private final Disassembler disassembler = new DissTMS9900();
    private final boolean[] cruBits = new boolean[32];

    // TMS9901 timer. The console ROM uses the timer as the periodic source
    // for its keyboard/GPL housekeeping; it is independent of the VDP IRQ.
    private boolean timerMode;
    private int timerClock;
    private int timerDecrementer;
    private int timerReadRegister;
    private boolean timerInterrupt;
    private int timerCycleRemainder;

    public TI99(String name) {
        super(name);
        vdp =
                name.toUpperCase(java.util.Locale.ROOT).contains("F18A")
                        ? new TI99F18A()
                        : new TI99VDP();
        if (vdp instanceof TI99F18A) ((TI99F18A) vdp).setSound(sound);
        configuredModule =
                "TI99XB".equalsIgnoreCase(name)
                        ? "XB"
                        : "TI99EA".equalsIgnoreCase(name) ? "EA" : null;
        memory.connect(vdp, keyboard, sound);
        memory.connectFloppy(floppy);
        memory.connectSpeech(
                speech,
                new Runnable() {
                    @Override
                    public void run() {
                        TI99.this.cycle();
                    }
                });
        sound.setSpeech(speech);
        cpu.setMemoryDevice(memory);
        cpu.setCRU(this);
        cpu.setCycleDevice(this);
        vdp.setInterruptCallbacks(
                new Runnable() {
                    @Override
                    public void run() {
                        updateVDPInterrupt();
                    }
                },
                new Runnable() {
                    @Override
                    public void run() {
                        clearVDPInterrupt();
                    }
                });
        addDevice(vdp, "VDP");
        addDevice(sound, "TMS9919");
        addDevice(speech, "TMS5220");
        setBasePath("ti99");
    }

    /** Convenience constructor for headless tests. */
    public TI99() {
        this("TI99");
    }

    @Override
    public void initialise() {
        // The freely redistributable console ROM pair lives next to the TI-99
        // system resources. External ROM loading remains available for other
        // console/GROM revisions.
        loadROM(
                getRom(romPath + TI99RomLoader.CONSOLE_ROM),
                getRom(romPath + TI99RomLoader.CONSOLE_GROM));
        try (java.io.InputStream speechResource =
                jemu.util.RomFiles.open(romPath + "SPCHROM.BIN")) {
            if (speechResource != null) speech.loadROM(readAll(speechResource));
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot load speech ROM", ex);
        }
        floppy.loadROM(readModuleResource("DISK.BIN", true));
        if (configuredModule != null) {
            memory.loadCartridge(readModuleResource(configuredModule + "C.BIN", false));
            memory.loadCartridgeGROM(readModuleResource(configuredModule + "G.BIN", true));
        }
        setTimer(sound.getSoundPlayer());
        if (display != null) display.setShowFPS(false);
        super.initialise();
        if (sound.getSoundPlayer() != null) sound.getSoundPlayer().play();
    }

    @Override
    public void reset() {
        memory.reset();
        vdp.reset();
        keyboard.reset();
        sound.reset();
        speech.reset();
        floppy.reset();
        // The 9901 inputs float high after reset; the four interrupt/mode
        // control bits used by the console start low.
        for (int i = 0; i < cruBits.length; i++) cruBits[i] = true;
        for (int i = 0; i <= 3; i++) cruBits[i] = false;
        cruBits[25] = false;
        cruBits[27] = false;
        timerMode = false;
        timerClock = 0;
        timerDecrementer = 0;
        timerReadRegister = 0;
        timerInterrupt = false;
        timerCycleRemainder = 0;
        super.reset();
    }

    @Override
    public void dispose() {
        stop();
        try {
            floppy.close();
        } catch (IOException ex) {
            System.err.println("TI disk close: " + ex);
        }
        sound.dispose();
        super.dispose();
    }

    @Override
    public void cycle() {
        super.cycle();
        decrementTimer(1);
        speech.tick(1);
        floppy.tick();
        sound.cycle(1);
        if (vdp.tick(1)) event(FRAME_EVENT);
    }

    private void decrementTimer(int cpuCycles) {
        if (timerClock == 0) return;
        timerCycleRemainder += cpuCycles;
        while (timerCycleRemainder >= 64) {
            timerCycleRemainder -= 64;
            timerDecrementer--;
            if (timerDecrementer <= 0) {
                timerDecrementer = timerClock;
                timerInterrupt = true;
                if (cruBits[3]) cpu.setInterrupt(VDP_INTERRUPT);
            }
        }
    }

    private void setTimerMode(boolean enabled) {
        if (enabled) {
            timerMode = true;
            timerReadRegister = timerClock == 0 ? 0 : timerDecrementer;
        } else {
            timerMode = false;
        }
    }

    @Override
    public int event(int id) {
        if (id == FRAME_EVENT) {
            updateVDPInterrupt();
            if (display != null && frameSkip == 0) {
                getBorderColor();
                display.updateImage(true);
            }
            syncProcessor();
        }
        return 0;
    }

    /** Present one completed 60 Hz frame and keep the emulator paced. */
    protected void vSync() {
        event(FRAME_EVENT);
    }

    public void loadROM(byte[] consoleRom, byte[] consoleGrom) {
        memory.loadConsoleROM(consoleRom);
        memory.loadGROM(consoleGrom);
    }

    /** Load the two standard files, 994AROM.BIN and 994AGROM.BIN. */
    public void loadROM(Path consoleRom, Path consoleGrom) throws IOException {
        memory.loadConsoleROM(consoleRom);
        memory.loadGROM(consoleGrom);
    }

    /** Load a console ROM from a JEMU resource path. */
    public void loadConsoleROM(String resourceName) throws IOException {
        java.io.InputStream stream =
                jemu.util.RomFiles.open(
                        resourceName.startsWith("rom/")
                                ? "system/ti99/" + resourceName
                                : resourceName);
        if (stream == null) throw new IOException("TI-99 ROM resource not found: " + resourceName);
        try {
            memory.loadROM(stream);
        } finally {
            stream.close();
        }
    }

    /** Load both ROM resources without bundling Texas Instruments ROMs in JEMU. */
    public void loadROMResources(String consoleResource, String gromResource) throws IOException {
        java.io.InputStream console =
                jemu.util.RomFiles.open(
                        consoleResource.startsWith("rom/")
                                ? "system/ti99/" + consoleResource
                                : consoleResource);
        java.io.InputStream grom =
                jemu.util.RomFiles.open(
                        gromResource.startsWith("rom/")
                                ? "system/ti99/" + gromResource
                                : gromResource);
        if (console == null || grom == null) {
            if (console != null) console.close();
            if (grom != null) grom.close();
            throw new IOException("TI-99 ROM resource pair not found");
        }
        try {
            memory.loadROM(console);
            memory.loadGROM(readAll(grom));
        } finally {
            console.close();
            grom.close();
        }
    }

    private static byte[] readAll(java.io.InputStream stream) throws IOException {
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = stream.read(buffer)) >= 0) if (count > 0) output.write(buffer, 0, count);
        return output.toByteArray();
    }

    private byte[] readModuleResource(String name, boolean required) {
        try (java.io.InputStream stream = jemu.util.RomFiles.open("system/ti99/rom/" + name)) {
            if (stream == null) {
                if (required) throw new IOException("Missing module ROM: " + name);
                return null;
            }
            return readAll(stream);
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot load " + name, ex);
        }
    }

    public TI99Memory getTI99Memory() {
        return memory;
    }

    public TI99VDP getVDP() {
        return vdp;
    }

    public TI99Keyboard getKeyboard() {
        return keyboard;
    }

    public TI99Sound getSound() {
        return sound;
    }

    public TI99Speech getSpeech() {
        return speech;
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        java.nio.file.Path path = java.nio.file.Paths.get(name);
        if (!java.nio.file.Files.exists(path)) path = java.nio.file.Paths.get(filePath, name);
        if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".dsk")) {
            boolean resume = isRunning();
            stop();
            try {
                floppy.mount(0, path, true);
            } finally {
                if (resume) start();
            }
            return;
        }
        TI99Cartridge image = TI99Cartridge.read(path);
        boolean resume = isRunning();
        stop();
        memory.loadCartridge(image.rom, image.inverted);
        memory.loadCartridgeGROM(image.grom);
        reset();
        if (resume) start();
    }

    public TMS9900 getTMS9900() {
        return cpu;
    }

    public void updateVDPInterrupt() {
        if ((cruBits[2] && (vdp.getRegister(1) & 0x20) != 0 && (vdp.getStatus() & 0x80) != 0)
                || (cruBits[3] && timerInterrupt)) cpu.setInterrupt(VDP_INTERRUPT);
        else cpu.clearInterrupt(VDP_INTERRUPT);
    }

    public void clearVDPInterrupt() {
        updateVDPInterrupt();
    }

    @Override
    public void write(int address, int value) {
        if ((address & 0xf80) == 0x880) {
            floppy.writeCRU(address & 7, value);
            return;
        }
        int bit = address & 0x0fff;
        boolean state = (value & 1) != 0;

        // CRU bit zero selects the 9901 timer register. While timer mode is
        // active, bits 1 through 14 are the clock/decrementer register rather
        // than ordinary CRU latches; bit 15 acknowledges the timer request.
        if (bit == 0) {
            if (bit < cruBits.length) cruBits[bit] = state;
            setTimerMode(state);
            return;
        }
        if (timerMode && bit > 0 && bit < 15) {
            int mask = 1 << (bit - 1);
            if (state) timerClock |= mask;
            else timerClock &= ~mask;
            timerClock &= 0x3fff;
            if (timerClock != 0) timerDecrementer = timerClock;
            return;
        }
        if (timerMode && bit == 15 && !state) {
            timerInterrupt = false;
            cpu.clearInterrupt(VDP_INTERRUPT);
            return;
        }
        if (timerMode && bit >= 16) setTimerMode(false);

        if (bit < cruBits.length) cruBits[bit] = state;
        keyboard.writeCRU(bit, value);
        if (bit == 2) updateVDPInterrupt();
        if (bit == 3) {
            timerInterrupt = false; // Writing either value acknowledges the timer.
            updateVDPInterrupt();
        }
    }

    @Override
    public int read(int address) {
        if ((address & 0xf80) == 0x880) return floppy.readCRU(address & 0x7f);
        int bit = address & 0x0fff;
        if (timerMode) {
            if (bit == 0) return 1;
            if (bit > 0 && bit < 15) return (timerReadRegister & (1 << (bit - 1))) != 0 ? 1 : 0;
            if (bit == 15) return timerInterrupt ? 1 : 0;
        }
        if (bit == 7 && !cruBits[21]) return keyboard.isAlphaLockDown() ? 0 : 1;
        if (bit >= 3 && bit <= 10) return keyboard.readCRU(bit);
        if (bit == 2) return (vdp.getStatus() & 0x80) != 0 ? 0 : 1;
        if (bit >= 0 && bit < cruBits.length) return cruBits[bit] ? 1 : 0;
        return 1;
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        vdp.setDisplay(value);
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return vdp.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        vdp.setRendering(value == 0);
    }

    @Override
    public void setPalette(int index) {
        // The TI VDP has a fixed palette. Register 7 selects the border colour.
    }

    @Override
    public int getBorderColor() {
        int colour = TI99VDP.PALETTE[vdp.getRegister(7) & 15];
        if (display != null) display.setBorderColor(colour);
        return colour;
    }

    @Override
    public void keyPressed(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.VK_F11 && event.isControlDown()) {
            TI99DiskManager.show(this);
            return;
        }
        keyboard.keyPressed(event);
    }

    @Override
    public void keyReleased(KeyEvent event) {
        keyboard.keyReleased(event);
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    public TI99Floppy getFloppy() {
        return floppy;
    }

    @Override
    public jemu.core.device.storage.floppy.Drive[] getFloppyDrives() {
        return floppy.getDrives();
    }

    @Override
    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }
}
