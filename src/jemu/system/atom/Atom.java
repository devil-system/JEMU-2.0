/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Acorn Atom: 1 MHz NMOS 6502, MC6847, INS8255, 6522 and optional 8271 disc pack.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atom;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.io.VIA6522;
import jemu.core.device.memory.Memory;
import jemu.core.device.sound.*;
import jemu.core.device.storage.floppy.*;
import jemu.system.bbc.BBCDiscImage;
import jemu.ui.Display;
import jemu.ui.Settings;
import jemu.util.diss.*;

/** Acorn Atom: 1 MHz NMOS 6502, MC6847, INS8255, 6522 and optional 8271 disc pack. */
public class Atom extends Computer {
    public static final int CLOCK = 1000000;
    protected final MC6502 cpu =
            (MC6502)
                    addDevice(
                            new MC6502(CLOCK) {
                                @Override
                                public void step() {
                                    // Direct ATM loading transfers control only between
                                    // instructions.
                                    if (pendingExec >= 0 && execDelay <= 0) {
                                        int address = pendingExec;
                                        pendingExec = -1;
                                        setPC(address);
                                    }
                                    super.step();
                                }
                            });
    final VIA6522 via = (VIA6522) addDevice(new VIA6522("Atom user/printer VIA"));
    private final AtomFDC fdc = (AtomFDC) addDevice(new AtomFDC());
    private final Drive[] drives = {new Drive(1), new Drive(1)};
    private final AtomMemory memory;
    private final AtomKeyboard keyboard = new AtomKeyboard();
    private final AtomVideo video = new AtomVideo();
    private final SoundPlayer audio = SoundUtil.getSoundPlayer(false);
    private final Disassembler disassembler = new Diss6502();
    private final StringBuilder printer = new StringBuilder();
    private AtomTape tape;
    private int printerData, fdcClock;
    private int portA, portB, portC, control = 0x9b, line, videoClock, audioClock, toneClock;
    private boolean diskEnabled = true;
    private double dcInput, dcOutput;
    private String autoText = "";
    private int autoIndex, autoClock, autoPhase, pendingExec = -1, execDelay;

    public Atom(String name) {
        super(name);
        setBasePath("atom");
        memory = (AtomMemory) addDevice(new AtomMemory(this));
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        via.setInterruptDevice(cpu, 1);
        fdc.setInterruptDevice(cpu, 0x10000);
        for (int i = 0; i < drives.length; i++) fdc.setDrive(i, drives[i]);
        via.setPortAHandler(
                new jemu.core.device.io.VIAPortHandler() {
                    public int readPort() {
                        return 255;
                    }

                    public void writePort(int value, int ddr) {
                        printerData = value;
                    }
                });
        via.setCA2Handler(
                high -> {
                    if (!high) {
                        int value = printerData;
                        if (printer.length() < 1048576) printer.append((char) (value & 127));
                        via.setCA1(false);
                        via.setCA1(true);
                    }
                });
        try {
            memory.setRamKB(Integer.parseInt(Settings.get("EXTRAS_ATOM_RAM size", "28")));
        } catch (Exception ignored) {
        }
        video.setColour(Settings.getBoolean("EXTRAS_ATOM_COLOUR", true));
        diskEnabled = Settings.getBoolean("EXTRAS_ATOM_DISK", true);
    }

    public void initialise() {
        memory.setROM(0xc000, getRom(romPath + "abasic.rom", 4096));
        memory.setROM(0xd000, getRom(romPath + "afloat.rom", 4096));
        memory.setROM(0xf000, getRom(romPath + "akernel.rom", 4096));
        if (hasRom(romPath + "dosrom.rom"))
            memory.setROM(0xe000, getRom(romPath + "dosrom.rom", 4096));
        if (hasRom(romPath + "utility.rom"))
            memory.setROM(0xa000, getRom(romPath + "utility.rom", 4096));
        audio.setFormat(SoundUtil.UPCM8);
        super.initialise();
        setTimer(audio);
        audio.play();
    }

    public void reset() {
        boolean resume = isRunning();
        stop();
        keyboard.clear();
        autoText = "";
        autoIndex = autoPhase = autoClock = 0;
        pendingExec = -1;
        portA = portB = portC = 0;
        control = 0x9b;
        line = videoClock = audioClock = toneClock = fdcClock = 0;
        dcInput = dcOutput = 0;
        video.beginFrame();
        via.reset();
        fdc.hardReset();
        super.reset();
        if (resume) start();
    }

    public void cycle() {
        // The reused controller's 50-tick byte interval must become 64 us
        // for the Atom's 125-kbit/s single-density interface and 1 MHz CPU.
        via.cycle();
        if (diskEnabled && (fdcClock += 50) >= 64) {
            fdcClock -= 64;
            fdc.cycle();
        }
        if (tape != null) tape.cycle();
        if (++toneClock >= 416) toneClock = 0;
        if ((audioClock += audio.getSampleRate()) >= CLOCK) {
            audioClock -= CLOCK;
            double input = (control & 1) == 0 && (portC & 4) != 0 ? 64 : -64;
            double out = input - dcInput + 0.995 * dcOutput;
            dcInput = input;
            dcOutput = out;
            audio.writeMono(Math.max(0, Math.min(255, 128 + (int) out)));
        }
        if (pendingExec >= 0 && execDelay > 0) --execDelay;
        if (!autoText.isEmpty() && --autoClock <= 0) {
            if (autoPhase == 0) {
                keyboard.character(autoText.charAt(autoIndex));
                autoPhase = 1;
                autoClock = 110000;
            } else {
                keyboard.releaseCharacter();
                autoPhase = 0;
                autoClock = 110000;
                if (++autoIndex >= autoText.length()) autoText = "";
            }
        }
        videoClock += 3579545;
        if (videoClock >= 228000000) {
            videoClock -= 228000000;
            // 38 lines of top blanking/border, 192 display lines, then field sync.
            if (display != null && frameSkip == 0 && line >= 14 && line < 254)
                video.line(
                        line - 14,
                        display.getPixels(),
                        memory,
                        portAPins() >>> 4,
                        (portC >>> 3) & 1);
            if (++line == 262) {
                line = 0;
                video.beginFrame();
                if (display != null && frameSkip == 0) display.updateImage(false);
                syncProcessor();
            }
        }
    }

    private int portAPins() {
        return (control & 16) != 0 ? 255 : portA;
    }

    int readPPI(int address) {
        if ((address & 15) >= 8) return address >>> 8;
        switch (address & 3) {
            case 0:
                return portAPins();
            case 1:
                return (control & 2) != 0 ? keyboard.read(portAPins() & 15) : portB;
            case 2:
                int inputs =
                        (toneClock < 208 ? 16 : 0)
                                | (tape != null && tape.high() ? 32 : 0)
                                | (keyboard.repeat() ? 0 : 64)
                                | (line >= 230 ? 0 : 128);
                return ((control & 1) != 0 ? 15 : portC & 15)
                        | ((control & 8) != 0 ? inputs : portC & 240);
            default:
                return address >>> 8;
        }
    }

    void writePPI(int address, int value) {
        if ((address & 15) >= 8) return;
        switch (address & 3) {
            case 0:
                portA = value;
                break;
            case 1:
                portB = value;
                break;
            case 2:
                portC = value;
                break;
            case 3:
                if ((value & 128) != 0) {
                    control = value;
                    portA = portB = portC = 0;
                } else {
                    int bit = (value >>> 1) & 7;
                    portC = (portC & ~(1 << bit)) | ((value & 1) << bit);
                }
                break;
            default:
                break;
        }
    }

    int readDisk(int address) {
        return fdc.readPort(address & 7);
    }

    void writeDisk(int address, int value) {
        if ((address & 7) == 2 && (value & 1) != 0) fdc.hardReset();
        fdc.writePort(address & 7, value);
    }

    public boolean isDiskEnabled() {
        return diskEnabled;
    }

    public void setDiskEnabled(boolean value) {
        diskEnabled = value;
    }

    public int getRamKB() {
        return memory.getRamKB();
    }

    public void setRamKB(int value) {
        memory.setRamKB(value);
    }

    public boolean isColour() {
        return video.isColour();
    }

    public void setColour(boolean value) {
        video.setColour(value);
    }

    public void playTape(boolean on) {
        if (tape != null) tape.play(on);
    }

    public boolean isTapePlaying() {
        return tape != null && tape.isPlaying();
    }

    public void rewindTape() {
        if (tape != null) tape.rewind();
    }

    public void ejectTape() {
        tape = null;
    }

    public String getTapeStatus() {
        return tape == null ? "No cassette" : tape.name() + " — " + tape.percent() + "%";
    }

    public String getPrinterText() {
        return printer.toString();
    }

    public void autoType(String text) {
        keyboard.releaseCharacter();
        autoText = text.replace("\r\n", "\n");
        autoIndex = autoPhase = 0;
        autoClock = 300000;
    }

    public boolean isAutotyping() {
        return !autoText.isEmpty();
    }

    public void keyPressed(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.VK_F12) {
            reset();
            return;
        }
        keyboard.key(event, true);
    }

    public void keyReleased(KeyEvent event) {
        keyboard.key(event, false);
    }

    public void displayLostFocus() {
        keyboard.clear();
    }

    public Processor getProcessor() {
        return cpu;
    }

    public Memory getMemory() {
        return memory;
    }

    public Disassembler getDisassembler() {
        return disassembler;
    }

    public Dimension getDisplaySize(boolean large) {
        return new Dimension(AtomVideo.WIDTH, AtomVideo.HEIGHT);
    }

    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    public int getBorderColor() {
        return 0;
    }

    public void setPalette(int index) {}

    public Drive[] getFloppyDrives() {
        return diskEnabled ? drives : null;
    }

    public void updateDisplay(boolean wait) {
        if (display != null) display.updateImage(wait);
    }

    private static int word(byte[] b, int p) {
        return (b[p] & 255) | ((b[p + 1] & 255) << 8);
    }

    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase(Locale.ROOT);
        byte[] data = getFile(name);
        if (lower.endsWith(".ssd") || lower.endsWith(".dsk")) {
            mountDisk(0, name, data);
            return;
        }
        if (lower.endsWith(".uef")
                || lower.endsWith(".uef.gz")
                || lower.endsWith(".csw")
                || lower.endsWith(".csw.gz")
                || lower.endsWith(".wav")) {
            tape = AtomTape.load(data, name);
            tape.play(false);
            return;
        }
        if (lower.endsWith(".bas") || lower.endsWith(".txt")) {
            autoType(new String(data, StandardCharsets.US_ASCII) + "\nRUN\n");
            return;
        }
        if (data.length < 22)
            throw new IOException(
                    "Atom file requires a 22-byte ATM header, or use BAS/UEF/CSW/WAV/SSD");
        int load = word(data, 16), exec = word(data, 18), size = word(data, 20);
        if (size > data.length - 22 || load + size > 65536)
            throw new IOException("Invalid Atom file header/length");
        for (int i = 0; i < size; i++)
            if (!memory.isRAM(load + i))
                throw new IOException(
                        String.format(
                                "Atom program needs RAM at %04X; choose expanded RAM in Extras",
                                load + i));
        for (int i = 0; i < size; i++) memory.writeByte(load + i, data[22 + i] & 255);
        pendingExec = exec;
        execDelay = 100000;
        autoText = "";
        keyboard.clear();
    }

    public void mountDisk(int drive, String name) throws Exception {
        mountDisk(drive, name, getFile(name));
    }

    public void ejectDisk(int drive) {
        drives[drive].removeDisc();
    }

    public void newDisk(int drive) {
        diskEnabled = true;
        drives[drive].setDisc(Drive.HEAD_0, AtomDiscImage.blank());
    }

    public void saveDisk(int drive, String path) throws IOException {
        DiscImage image = drives[drive].getDisc(Drive.HEAD_0);
        if (!(image instanceof BBCDiscImage)) throw new IOException("No SSD disk inserted");
        ((BBCDiscImage) image).save(new File(path));
        ((BBCDiscImage) image).setFilePath(null);
    }

    private void mountDisk(int drive, String name, byte[] data) throws IOException {
        if (data.length == 0 || data.length > 204800 || data.length % 256 != 0)
            throw new IOException("Atom SSD: 10 sectors/track, 256 bytes/sector, up to 80 tracks");
        diskEnabled = true;
        drives[drive].setDisc(Drive.HEAD_0, new AtomDiscImage(name, data));
    }

    public String getScreenText() {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 512; i++) {
            int ch = memory.ram[0x8000 + i] & 63;
            s.append((char) (ch < 32 ? ch + 64 : ch));
            if ((i & 31) == 31) s.append('\n');
        }
        return s.toString();
    }

    public void dispose() {
        super.dispose();
        audio.dispose();
    }

    @Override
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return new jemu.core.device.tape.TapeDeck(
                        this, () -> tape != null, "uef", "uef.gz", "csw", "csw.gz", "wav")
                .transport(
                        () -> playTape(true),
                        () -> playTape(false),
                        this::rewindTape,
                        this::ejectTape)
                .progress(() -> tape == null ? 0 : tape.percent())
                .status(this::getTapeStatus);
    }
}
