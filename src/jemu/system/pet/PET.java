/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Commodore PET 2001 Computer Emulator.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pet;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import jemu.core.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.memory.*;
import jemu.system.c64.D64DiscImage;
import jemu.ui.*;
import jemu.util.diss.*;

/** Commodore PET 2001 Computer Emulator */
public class PET extends Computer {

    protected static final int CYCLES_PER_SECOND = 1000000;
    protected static final int CYCLES_PER_FRAME = 16667;
    protected static final int AUDIO_TEST = 0x40000000;

    protected static final int FRAME_EVENT = 0;

    // let loaders load directly into PET RAM
    protected boolean directLoad = true;
    // Core components
    protected MC6502 cpu = new MC6502(CYCLES_PER_SECOND);
    protected PETMemory memory;
    protected PETVideo video;
    protected PETIO io;
    protected jemu.system.cbm2.IEEE488DriveService ieee;
    protected PETKeyboard keyboard;
    protected PETSound sound;

    // Disassembler
    protected Disassembler disassembler = new Diss6502();

    // Configuration
    protected int ramSize;
    protected int romVersion;

    // State
    public int irq_signal = 0;
    public int nmi_signal = 0;
    public boolean cpuJammed = false;

    // Cycle counter
    protected long cycles = 0;

    // Audio synchronization (wie bei CPC/Spectrum)
    protected int audioAdd;
    protected int audioCount = 0;

    // ==================== Constructor ====================
    public PET(String name) {
        super(name);

        if (name.toLowerCase().contains("32k")) {
            this.ramSize = 32768;
        } else if (name.toLowerCase().contains("16k")) {
            this.ramSize = 16384;
        } else {
            this.ramSize = 8192;
        }

        if (name.toLowerCase().contains("v2")) {
            this.romVersion = 2;
        } else {
            this.romVersion = 4;
        }

        // Create memory
        memory = new PETMemory(ramSize);

        // Create video
        video = (PETVideo) addDevice(new PETVideo(this, FRAME_EVENT), "Video");
        video.setMemory(memory.getVideoRAM());

        // Create IEEE-488 bus
        ieee = new jemu.system.cbm2.IEEE488DriveService(this, CYCLES_PER_SECOND);

        // Create keyboard
        keyboard = new PETKeyboard();

        // Create I/O controller
        io = new PETIO(this, video, ieee, keyboard);
        memory.setIO(io);

        // Connect keyboard to I/O
        keyboard.setIO(io);

        // Create sound with SoundPlayer
        sound = new PETSound();
        io.setAudio(sound);

        // Setup CPU
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);

        // Setup audio synchronization
        audioAdd = sound.getSoundPlayer().getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND);

        // Use SoundPlayer for timing
        setTimer(sound.getSoundPlayer());

        setBasePath("pet");
    }

    // ==================== Initialization ====================
    @Override
    public void initialise() {
        // Load system ROMs
        ieee.initialise();
        loadRoms();

        // Load character ROMs
        loadCharRoms();

        // Start sound playback
        sound.getSoundPlayer().play();

        System.out.println("PET 2001 initialized");
        System.out.println("  RAM: " + (ramSize / 1024) + "KB");
        System.out.println("  ROM: BASIC " + romVersion);
        System.out.println("  Display: 40x25 characters");
        System.out.println("  IEEE-488 bus enabled");

        super.initialise();
    }

    /** Load system ROMs (BASIC, KERNAL, etc.) */
    protected void loadRoms() {
        PETRoms.RomSet romSet = PETRoms.getRomSet(romVersion);
        if (romSet != null) {
            for (PETRoms.RomEntry entry : romSet.roms) {
                byte[] data = getRom(romPath + entry.filename + ".rom");
                if (data != null) {
                    memory.writeRom(data, entry.address);
                    System.out.println(
                            "Loaded ROM: "
                                    + entry.filename
                                    + " at $"
                                    + Integer.toHexString(entry.address).toUpperCase());
                } else {
                    System.err.println("ROM not found: " + entry.filename);
                }
            }
        }
    }

    public int getBorderColor() {
        display.setBorderColor(video.baseColorOff);
        return video.baseColorOff;
    }

    /** Load character ROMs */
    protected void loadCharRoms() {
        if (romVersion < 2) {
            byte[] charRom1 = getRom(romPath + "charRom1.rom");
            byte[] charRom2 = getRom(romPath + "charRom1.rom");
            video.loadCharRoms(charRom1, charRom2);
        } else if (romVersion < 4) {
            byte[] charRom1 = getRom(romPath + "charRom1.rom");
            byte[] charRom2 = getRom(romPath + "charRom2.rom");
            video.loadCharRoms(charRom1, charRom2);
        } else {
            byte[] charRom = getRom(romPath + "charRom.rom");
            video.loadCharRom(charRom);
        }
    }

    @Override
    public void setPalette(int index) {
        String[] colors = {"Green", "White", "Amber"};
        if (index >= 0 && index < colors.length) {
            video.setColor(colors[index]);
        }
    }

    // ==================== Main Cycle ====================
    @Override
    public void cycle() {
        cycles++;

        io.cycle();

        // Audio synchronization (wie bei CPC/Spectrum)
        if ((audioCount += audioAdd) >= AUDIO_TEST) {
            audioCount -= AUDIO_TEST;
            if (!GraphicsEnvironment.isHeadless()) sound.writeAudio();
        }

        if (irq_signal != 0) {
            cpu.setInterrupt(0x01);
        } else {
            cpu.clearInterrupt(0x01);
        }

        if (nmi_signal != 0) {
            cpu.setInterrupt(0x02);
        } else {
            cpu.clearInterrupt(0x02);
        }
    }

    // ==================== Reset ====================
    @Override
    public void reset() {
        memory.clearRAM();

        cpuJammed = false;
        irq_signal = 0;
        nmi_signal = 0;
        audioCount = 0;

        super.reset();

        keyboard.reset();
        io.reset();
        ieee.reset();

        if (sound != null) {
            sound.getSoundPlayer().resync();
        }
    }

    @Override
    public void dispose() {
        if (sound != null) {
            sound.getSoundPlayer().dispose();
        }
        super.dispose();
    }

    // ==================== Display ====================
    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        video.setDisplay(value);
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return video.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    // ==================== Events ====================
    @Override
    public int event(int id) {
        switch (id) {
            case FRAME_EVENT:
                if (frameSkip == 0) {
                    display.setStretchToScale(false);
                    getBorderColor();
                    display.updateImage(true);
                }
                syncProcessor();
                break;
        }
        return 0;
    }

    // ==================== Getters ====================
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
        return disassembler;
    }

    public PETVideo getVideo() {
        return video;
    }

    public PETKeyboard getKeyboard() {
        return keyboard;
    }

    public PETIO getIO() {
        return io;
    }

    public int getDriveCount() {
        return ieee.isEnabled() ? 1 : 0;
    }

    public void setDriveCount(int count) {
        if (count < 0 || count > 1) throw new IllegalArgumentException("Drive count");
        ieee.setEnabled(count > 0);
    }

    public boolean isLowLevelDrive() {
        return ieee.isLowLevel();
    }

    public void setLowLevelDrive(boolean value) {
        ieee.setLowLevel(value);
        reset();
    }

    public PETIEEE getIEEE() {
        return ieee;
    }

    public PETSound getSound() {
        return sound;
    }

    // ==================== Memory Access ====================
    @Override
    public int readByte(int address) {
        return memory.readByte(address);
    }

    @Override
    public int writeByte(int address, int value) {
        return memory.writeByte(address, value);
    }

    // ==================== Keyboard Input ====================
    @Override
    public void keyPressed(KeyEvent e) {
        keyboard.keyPressed(e.getKeyCode(), e.getKeyLocation());
    }

    @Override
    public void keyReleased(KeyEvent e) {
        keyboard.keyReleased(e.getKeyCode(), e.getKeyLocation());
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    // ==================== File Loading ====================
    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String nameLower = name.toLowerCase();

        if (nameLower.endsWith(".prg")) {
            loadPRG(name);
            return;
        }

        if (nameLower.endsWith(".d64")
                || nameLower.endsWith(".d80")
                || nameLower.endsWith(".d82")) {
            loadD64(name);
            return;
        }

        if (nameLower.endsWith(".txt") || nameLower.endsWith(".bas")) {
            loadASCIIBasic(name);
            return;
        }

        throw new Exception("Unsupported file type: " + name);
    }

    /**
     * Set direct load mode If true, PRG and TXT/BAS files are loaded directly into RAM If false,
     * files are loaded via IEEE and require LOAD"*",8
     */
    public void setDirectLoad(boolean direct) {
        this.directLoad = direct;
    }

    public boolean isDirectLoad() {
        return directLoad;
    }

    /** Inject "RUN" command into keyboard buffer */
    protected void injectRun() {
        // PET keyboard buffer location depends on ROM version
        int keyBufAddr;
        int keyCountAddr;

        if (romVersion >= 4) {
            // BASIC 4.0
            keyBufAddr = 0x026F; // Keyboard buffer
            keyCountAddr = 0x9E; // Number of chars in buffer
        } else {
            // BASIC 2.0
            keyBufAddr = 0x026F; // Same location
            keyCountAddr = 0x9E; // Same location
        }

        // Write "RUN" + RETURN to keyboard buffer
        memory.writeByte(keyBufAddr, 0x52); // R
        memory.writeByte(keyBufAddr + 1, 0x55); // U
        memory.writeByte(keyBufAddr + 2, 0x4E); // N
        memory.writeByte(keyBufAddr + 3, 0x0D); // RETURN

        // Set buffer count
        memory.writeByte(keyCountAddr, 4);

        System.out.println("Auto-RUN injected.");
    }

    public void loadPRG(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            loadPRG(in);
        } finally {
            in.close();
        }
    }

    /** Load PRG file */
    public void loadPRG(InputStream in) throws Exception {
        int lo = in.read();
        int hi = in.read();
        if (lo < 0 || hi < 0) {
            throw new Exception("Invalid PRG file: too short");
        }
        int loadAddr = lo | (hi << 8);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) != -1) {
            baos.write(buffer, 0, read);
        }
        byte[] data = baos.toByteArray();

        if (data.length == 0) {
            throw new Exception("Invalid PRG file: no data");
        }

        System.out.println(
                "Loading PRG at $"
                        + String.format("%04X", loadAddr)
                        + " ("
                        + data.length
                        + " bytes)");

        if (directLoad) {
            // Write directly to RAM
            for (int i = 0; i < data.length; i++) {
                memory.writeByte(loadAddr + i, data[i] & 0xFF);
            }

            // Update BASIC pointers if loading to BASIC area
            if (loadAddr == 0x0401) {
                int endOfProgram = loadAddr + data.length;
                updateBasicPointers(loadAddr, endOfProgram);
            }
            this.injectRun();

            System.out.println("Direct load complete. Type RUN to execute.");
        } else {
            // Load via IEEE
            ieee.ieeeLoadData(loadAddr, data);
            System.out.println("Type LOAD\"*\",8 then RUN to execute.");
        }
    }

    /**
     * Load ASCII BASIC file (.txt or .bas) Converts ASCII text to tokenized BASIC and loads it into
     * memory
     */
    public void loadASCIIBasic(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            loadASCIIBasic(in);
        } finally {
            in.close();
        }
    }

    /** Load ASCII BASIC from InputStream */
    public void loadASCIIBasic(InputStream in) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, "ISO-8859-1"));
        java.util.List<String> lines = new java.util.ArrayList<>();
        String line;

        while ((line = reader.readLine()) != null) {
            line = line.replaceAll("\\s+$", "");
            if (line.isEmpty()) {
                continue;
            }

            if (line.matches("^\\d+.*")) {
                lines.add(line);
            }
        }

        if (lines.isEmpty()) {
            throw new Exception("No valid BASIC lines found in file");
        }

        System.out.println("Loading ASCII BASIC: " + lines.size() + " lines");

        int basicStart = 0x0401;

        if (directLoad) {
            // Direct load into RAM
            int addr = basicStart;

            for (int i = 0; i < lines.size(); i++) {
                String lineStr = lines.get(i);

                int spacePos = findFirstNonDigit(lineStr);
                if (spacePos < 0) {
                    spacePos = lineStr.length();
                }

                int lineNum;
                try {
                    lineNum = Integer.parseInt(lineStr.substring(0, spacePos).trim());
                } catch (NumberFormatException e) {
                    continue;
                }

                String lineContent =
                        (spacePos < lineStr.length()) ? lineStr.substring(spacePos) : "";
                if (lineContent.startsWith(" ")) {
                    lineContent = lineContent.substring(1);
                }

                byte[] tokens = tokenizeLineContent(lineContent);

                int linkAddr = addr;

                memory.writeByte(addr++, 0);
                memory.writeByte(addr++, 0);
                memory.writeByte(addr++, lineNum & 0xFF);
                memory.writeByte(addr++, (lineNum >> 8) & 0xFF);

                for (byte b : tokens) {
                    memory.writeByte(addr++, b & 0xFF);
                }

                memory.writeByte(addr++, 0x00);

                memory.writeByte(linkAddr, addr & 0xFF);
                memory.writeByte(linkAddr + 1, (addr >> 8) & 0xFF);
            }

            memory.writeByte(addr++, 0x00);
            memory.writeByte(addr++, 0x00);

            int endOfProgram = addr;
            updateBasicPointers(basicStart, endOfProgram);

            System.out.println("Program loaded at $" + String.format("%04X", basicStart));
            System.out.println("End of program: $" + String.format("%04X", endOfProgram));
            System.out.println("Direct load complete. Type RUN to execute.");

            this.injectRun();
        } else {
            // Load via IEEE
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            int addr = basicStart;

            for (int i = 0; i < lines.size(); i++) {
                String lineStr = lines.get(i);

                int spacePos = findFirstNonDigit(lineStr);
                if (spacePos < 0) {
                    spacePos = lineStr.length();
                }

                int lineNum;
                try {
                    lineNum = Integer.parseInt(lineStr.substring(0, spacePos).trim());
                } catch (NumberFormatException e) {
                    continue;
                }

                String lineContent =
                        (spacePos < lineStr.length()) ? lineStr.substring(spacePos) : "";
                if (lineContent.startsWith(" ")) {
                    lineContent = lineContent.substring(1);
                }

                byte[] tokens = tokenizeLineContent(lineContent);

                int nextAddr = addr + 2 + 2 + tokens.length + 1;

                baos.write(nextAddr & 0xFF);
                baos.write((nextAddr >> 8) & 0xFF);
                baos.write(lineNum & 0xFF);
                baos.write((lineNum >> 8) & 0xFF);

                for (byte b : tokens) {
                    baos.write(b & 0xFF);
                }

                baos.write(0x00);

                addr = nextAddr;
            }

            baos.write(0x00);
            baos.write(0x00);

            byte[] programData = baos.toByteArray();

            System.out.println("Tokenized to " + programData.length + " bytes");
            ieee.ieeeLoadData(basicStart, programData);
            System.out.println("Type LOAD\"*\",8 then RUN to execute.");
        }
    }

    /** Update BASIC pointers after direct load */
    protected void updateBasicPointers(int basicStart, int endOfProgram) {
        memory.writeByte(0x28, basicStart & 0xFF);
        memory.writeByte(0x29, (basicStart >> 8) & 0xFF);
        memory.writeByte(0x2A, endOfProgram & 0xFF);
        memory.writeByte(0x2B, (endOfProgram >> 8) & 0xFF);
        memory.writeByte(0x2C, endOfProgram & 0xFF);
        memory.writeByte(0x2D, (endOfProgram >> 8) & 0xFF);
        memory.writeByte(0x2E, endOfProgram & 0xFF);
        memory.writeByte(0x2F, (endOfProgram >> 8) & 0xFF);
    }

    /** Tokenize line content */
    protected byte[] tokenizeLineContent(String text) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();

        boolean inQuotes = false;
        boolean inRem = false;
        int i = 0;

        while (i < text.length()) {
            char c = text.charAt(i);

            // Inside REM - rest is literal
            if (inRem) {
                baos.write(asciiToPetscii(c));
                i++;
                continue;
            }

            // Handle quotes
            if (c == '"') {
                inQuotes = !inQuotes;
                baos.write(0x22);
                i++;
                continue;
            }

            // Inside string - no tokenization
            if (inQuotes) {
                baos.write(asciiToPetscii(c));
                i++;
                continue;
            }

            // ? = PRINT shortcut
            if (c == '?') {
                baos.write(0x99);
                i++;
                continue;
            }

            // Try keyword match
            String remaining = text.substring(i).toUpperCase();
            int[] result = matchKeyword(remaining);

            if (result != null) {
                baos.write(result[0]);
                i += result[1];
                if (result[0] == 0x8F) { // REM
                    inRem = true;
                }
                continue;
            }

            // Regular character
            baos.write(asciiToPetscii(c));
            i++;
        }

        return baos.toByteArray();
    }

    /** Match BASIC keyword (including operators!) */
    protected int[] matchKeyword(String text) {
        // Sorted by length descending, operators included
        String[][] keywords = {
            // Multi-char keywords
            {"RESTORE", "8C"},
            {"RETURN", "8E"},
            {"VERIFY", "95"},
            {"PRINT#", "98"},
            {"INPUT#", "84"},
            {"RIGHT$", "C9"},
            {"LEFT$", "C8"},
            {"GOSUB", "8D"},
            {"CLOSE", "A0"},
            {"PRINT", "99"},
            {"INPUT", "85"},
            {"GET#", "CB"},
            {"DATA", "83"},
            {"READ", "87"},
            {"GOTO", "89"},
            {"NEXT", "82"},
            {"STEP", "A9"},
            {"THEN", "A7"},
            {"STOP", "90"},
            {"WAIT", "92"},
            {"LOAD", "93"},
            {"SAVE", "94"},
            {"POKE", "97"},
            {"CONT", "9A"},
            {"LIST", "9B"},
            {"OPEN", "9F"},
            {"TAB(", "A3"},
            {"SPC(", "A6"},
            {"CHR$", "C7"},
            {"STR$", "C4"},
            {"MID$", "CA"},
            {"PEEK", "C2"},
            {"FOR", "81"},
            {"END", "80"},
            {"DIM", "86"},
            {"LET", "88"},
            {"RUN", "8A"},
            {"REM", "8F"},
            {"DEF", "96"},
            {"CMD", "9D"},
            {"SYS", "9E"},
            {"GET", "A1"},
            {"NEW", "A2"},
            {"NOT", "A8"},
            {"AND", "AF"},
            {"SGN", "B4"},
            {"INT", "B5"},
            {"ABS", "B6"},
            {"USR", "B7"},
            {"FRE", "B8"},
            {"POS", "B9"},
            {"SQR", "BA"},
            {"RND", "BB"},
            {"LOG", "BC"},
            {"EXP", "BD"},
            {"COS", "BE"},
            {"SIN", "BF"},
            {"TAN", "C0"},
            {"ATN", "C1"},
            {"LEN", "C3"},
            {"VAL", "C5"},
            {"ASC", "C6"},
            {"CLR", "9C"},
            {"IF", "8B"},
            {"ON", "91"},
            {"TO", "A4"},
            {"FN", "A5"},
            {"OR", "B0"},
            // Multi-char operators (must be before single-char!)
            {">=", "B1"},
            {"=>", "B1"},
            {"<=", "B3"},
            {"=<", "B3"},
            {"<>", "B1"},
            {"><", "B1"},
            // Single-char operators
            {">", "B1"},
            {"=", "B2"},
            {"<", "B3"},
            {"+", "AA"},
            {"-", "AB"},
            {"*", "AC"},
            {"/", "AD"},
            {"^", "AE"}
        };

        for (String[] kw : keywords) {
            String keyword = kw[0];
            if (text.startsWith(keyword)) {
                // Word boundary check only for alphabetic keywords
                if (keyword.length() > 1 && Character.isLetter(keyword.charAt(0))) {
                    if (!keyword.endsWith("$") && !keyword.endsWith("(")) {
                        if (text.length() > keyword.length()) {
                            char next = text.charAt(keyword.length());
                            if (Character.isLetterOrDigit(next)) {
                                continue;
                            }
                        }
                    }
                }
                int token = Integer.parseInt(kw[1], 16);
                return new int[] {token, keyword.length()};
            }
        }
        return null;
    }

    /** ASCII to PETSCII conversion */
    protected byte asciiToPetscii(char c) {
        if (c >= 'A' && c <= 'Z') {
            return (byte) c;
        }
        if (c >= 'a' && c <= 'z') {
            return (byte) (c - 32);
        }
        if (c >= 0x20 && c <= 0x5F) {
            return (byte) c;
        }
        return 0x20;
    }

    /** Find first non-digit position */
    protected int findFirstNonDigit(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    // ==================== Configuration ====================
    public void setRamSize(int size) {
        this.ramSize = size;
        memory.setRamSize(size);
        reset();
    }

    public void setRomVersion(int version) {
        this.romVersion = version;
        memory.reset();
        loadRoms();
        loadCharRoms();
        reset();
    }

    public int getRamSize() {
        return ramSize;
    }

    public int getRomVersion() {
        return romVersion;
    }

    // ==================== State Info ====================
    public String getStateInfo() {
        StringBuilder sb = new StringBuilder();

        sb.append("PET 2001 State:\n");
        sb.append("RAM: ").append(ramSize / 1024).append("KB  ");
        sb.append("ROM: BASIC ").append(romVersion).append("\n");
        sb.append("CPU: PC=$").append(String.format("%04X", cpu.getProgramCounter()));
        sb.append(" A=$").append(String.format("%02X", cpu.getA()));
        sb.append(" X=$").append(String.format("%02X", cpu.getX()));
        sb.append(" Y=$").append(String.format("%02X", cpu.getY()));
        sb.append("\n");

        sb.append("Video: Cycle ").append(io.getVideoCycle());
        sb.append(" FPS: ").append(String.format("%.1f", video.getCurrentFps()));
        sb.append("\n");

        return sb.toString();
    }
    // ==================== D64 Disk Operations ====================

    public jemu.core.device.storage.floppy.Drive[] getFloppyDrives() {
        return ieee.getDrives();
    }

    public void ejectDisk(int unit) {
        ieee.eject(unit);
    }

    public void mountDisk(int unit, String filename) throws Exception {
        ieee.mount(unit, new jemu.system.cbm2.CBM2Disk(filename, getFile(filename)));
    }

    public void loadD64(String filename) throws Exception {
        InputStream in = openFile(filename);
        try {
            D64DiscImage disk = new jemu.system.cbm2.CBM2Disk(filename, getFile(filename));
            ieee.insertDisk(disk);
            System.out.println("D64 loaded into IEEE drive 8: " + filename);
            System.out.println("Use LOAD\"$\",8 to see directory");
        } finally {
            in.close();
        }
    }

    public void ejectD64() {
        ieee.ejectDisk();
        System.out.println("Disk ejected from drive 8");
    }

    public boolean hasDisk() {
        return ieee.hasDisk();
    }

    public D64DiscImage getCurrentDisk() {
        return ieee.getDisk();
    }

    public void printState() {
        System.out.println(getStateInfo());
    }
}
