/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulates the TRS-80 Model I/III computer from Tandy/Radio Shack.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.trs80;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.sound.*;
import jemu.ui.*;
import jemu.util.diss.*;

/**
 * Emulates the TRS-80 Model I/III computer from Tandy/Radio Shack.
 *
 * <p>Timing: - CPU: Z80A at 1.774 MHz (Model I) / 2.03 MHz (Model III) - Display: 64x16 characters,
 * 60 Hz (NTSC) - T-states per frame: 1774000 / 60 = 29567
 *
 * @author Richard Wilson
 */
public class TRS80 extends Computer {

    protected static final int CYCLES_PER_SECOND = 1774000;
    protected static final int FRAMES_PER_SECOND = 60;
    protected static final int CYCLES_PER_FRAME = CYCLES_PER_SECOND / FRAMES_PER_SECOND;
    protected static final int AUDIO_TEST = 0x40000000;

    // FDC timing - called every 32 microseconds (approximately)
    protected static final int FDC_MICROSECONDS = 32;
    protected static final int FDC_CYCLES = FDC_MICROSECONDS * CYCLES_PER_SECOND / 1000000;

    // Debug flag
    protected static final boolean FDC_DEBUG = true;

    protected Z80 z80 = new Z80(CYCLES_PER_SECOND);
    protected Memory memory = new Memory();
    protected Video video = (Video) addDevice(new Video(this));
    protected Keyboard keyboard = new Keyboard();
    protected Disassembler disassembler = new DissZ80();

    // FDC control latches
    protected int fdcNMILatch = 0; // Port $E4 latch
    protected int fdcDriveSel = 0; // Port $F4 latch
    protected int fdcStatus = 0xE0; // Port $E4 status (active low signals)
    protected boolean fdcWaitEnabled = false;

    protected int frameCycles = 0;
    protected SoundPlayer player = SoundUtil.getSoundPlayer(false);
    protected int audioAdd;
    protected int audioCount = 0;
    protected byte soundByte = 0;

    protected boolean cassetteMotor = false;
    protected int cassetteOutput = 0;

    // Model selection
    protected int model = 3; // 1 = Model I, 3 = Model III

    public int getBorderColor() {
        display.setBorderColor(video.backgroundColor);
        return video.backgroundColor;
    }

    public TRS80(String name) {
        super(name);

        z80.setMemoryDevice(memory);
        z80.setCycleDevice(this);

        // Standard I/O ports
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0x00FF, 0x00FF));
        z80.addInputDeviceMapping(new DeviceMapping(this, 0x00FF, 0x00FF));

        memory.setKeyboard(keyboard);
        video.setMemory(memory);

        audioAdd = player.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND);

        setBasePath("trs80");
        player.setFormat(SoundUtil.UPCM8);
        player.play();
    }

    @Override
    public void setPalette(int index) {}

    @Override
    public void setInterrupt(int mask) {}

    @Override
    public void clearInterrupt(int mask) {}

    @Override
    public void initialise() {
        byte[] rom = getRom(romPath + "MODEL3.ROM", 14336);

        if (rom != null) {
            memory.setROM(rom);
            memory.setModel(3);
            model = 3;
        } else {
            // Try Model I ROM
            rom = getRom(romPath + "LEVEL2.ROM", 12288);
            if (rom != null) {
                memory.setROM(rom);
                memory.setModel(1);
                model = 1;
            } else {
                System.out.println("Warning: No TRS-80 ROM found!");
            }
        }

        setTimer(player);
        super.initialise();
        video.setColorScheme(2);
    }

    protected void writeMiscControl(int value) {
        // EC-EF: Miscellaneous control
        // Bit 0: Enable video wait states
        // Bit 1: Select 32-character mode (Model III)
        // Bit 2: Select alternate character set
        // Bit 3: Enable external I/O

        if (model == 3) {
            boolean wideMode = (value & 0x02) != 0; // 0 = 64 chars, 1 = 32 chars
            System.out.println("Wide Mode set to " + !wideMode);
            video.setWideMode(wideMode);
        }
    }

    @Override
    public void dispose() {
        super.dispose();
        player.dispose();
    }

    @Override
    public void reset() {
        super.reset();
        frameCycles = 0;
        audioCount = 0;
        cassetteMotor = false;
        cassetteOutput = 0;
        soundByte = 0;
        memory.reset();
        video.reset();
        z80.setIFF1(false);
        z80.setIFF2(false);
        z80.setIM(0);
        z80.setWait(false);

        player.resync();
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        video.setRendering(value == 0);
    }

    protected void vSync() {
        if (frameSkip == 0) {
            display.setStretchToScale(false);
            getBorderColor();
            display.updateImage(true);
        }
        syncProcessor();
    }

    @Override
    public void cycle() {
        frameCycles++;

        // Audio sample generation
        audioCount += audioAdd;
        if ((audioCount & AUDIO_TEST) != 0) {
            audioCount -= AUDIO_TEST;
            player.writeMono(soundByte);
        }

        // Frame timing - check for VSync
        if (frameCycles >= CYCLES_PER_FRAME) {
            frameCycles -= CYCLES_PER_FRAME;

            if (frameSkip == 0) {
                video.renderFrame();
            }
            vSync();
        }
    }

    @Override
    public Processor getProcessor() {
        return z80;
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return video.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        video.setDisplay(value);
    }

    @Override
    public int readPort(int port) {
        port &= 0xFF;
        // Standard ports
        switch (port) {
            case 0xFF:
                return 0x7F;
            default:
                return 0xFF;
        }
    }

    @Override
    public void writePort(int port, int value) {
        port &= 0xFF;
        value &= 0xFF;

        // Standard ports
        switch (port) {
            case 0xEC:
            case 0xED:
            case 0xEE:
            case 0xEF:
                writeMiscControl(value);
                break;
            case 0xFF:
                cassetteOutput = value & 0x03;
                cassetteMotor = (value & 0x04) != 0;
                soundByte = (byte) ((cassetteOutput != 0) ? 0x40 : 0x00);
                break;
        }
    }

    /** Get command name for debug output */
    protected String getCommandName(int cmd) {
        int cmdBase = cmd & 0xF0;
        if ((cmd & 0x80) == 0) {
            // Type I
            switch (cmdBase) {
                case 0x00:
                    return "RESTORE";
                case 0x10:
                    return "SEEK";
                case 0x20:
                case 0x30:
                    return "STEP";
                case 0x40:
                case 0x50:
                    return "STEP-IN";
                case 0x60:
                case 0x70:
                    return "STEP-OUT";
            }
        } else if ((cmd & 0x40) == 0) {
            // Type II
            if ((cmdBase & 0xE0) == 0x80) {
                return "READ SECTOR";
            }
            if ((cmdBase & 0xE0) == 0xA0) {
                return "WRITE SECTOR";
            }
        } else if ((cmd & 0xF0) == 0xD0) {
            return "FORCE INTERRUPT";
        } else {
            // Type III
            if (cmdBase == 0xC0) {
                return "READ ADDRESS";
            }
            if (cmdBase == 0xE0) {
                return "READ TRACK";
            }
            if (cmdBase == 0xF0) {
                return "WRITE TRACK";
            }
        }
        return "UNKNOWN";
    }

    @Override
    public void keyPressed(KeyEvent e) {
        int keyCode = e.getKeyCode();
        keyboard.keyPressed(keyCode);
    }

    @Override
    public void keyReleased(KeyEvent e) {
        keyboard.keyReleased(e.getKeyCode());
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lowerName = name.toLowerCase();

        if (lowerName.endsWith(".cas")) {
            loadCASFile(name);
        } else if (lowerName.endsWith(".bas")) {
            loadBASFile(name);
        } else {
            loadCMDFile(name);
        }
        player.resync();
    }

    protected void loadCASFile(String name) throws Exception {
        byte[] data = getFile(name);
        if (data == null) {
            throw new Exception("File not found: " + name);
        }

        CassetteLoader.CasResult cas = CassetteLoader.load(data);

        if (!cas.success) {
            throw new Exception("Failed to load CAS: " + cas.errorMessage);
        }

        System.out.println(
                "CAS file: " + cas.filename + " (" + (cas.isBasic ? "BASIC" : "SYSTEM") + ")");

        if (cas.isBasic) {
            loadCASBasic(cas);
        } else {
            loadCASSystem(cas);
        }
    }

    protected void loadCASBasic(CassetteLoader.CasResult cas) {
        int loadAddr = 0x41E9;
        if (!cas.blocks.isEmpty()) {
            loadAddr = cas.blocks.get(0).addr;
        }

        int currentAddr = loadAddr;

        for (CassetteLoader.CasBlock block : cas.blocks) {
            if (block.type == CassetteLoader.BT_BASIC) {
                int nextLineAddr = currentAddr + 4 + block.size + 1;
                memory.writeByte(currentAddr, nextLineAddr & 0xFF);
                memory.writeByte(currentAddr + 1, (nextLineAddr >> 8) & 0xFF);
                memory.writeByte(currentAddr + 2, block.line & 0xFF);
                memory.writeByte(currentAddr + 3, (block.line >> 8) & 0xFF);
                for (int i = 0; i < block.size; i++) {
                    memory.writeByte(currentAddr + 4 + i, block.data[i] & 0xFF);
                }
                memory.writeByte(currentAddr + 4 + block.size, 0x00);
                currentAddr = nextLineAddr;
            }
        }

        memory.writeByte(currentAddr, 0x00);
        memory.writeByte(currentAddr + 1, 0x00);
        currentAddr += 2;

        memory.writeByte(0x40A4, loadAddr & 0xFF);
        memory.writeByte(0x40A5, (loadAddr >> 8) & 0xFF);
        memory.writeByte(0x40F9, currentAddr & 0xFF);
        memory.writeByte(0x40FA, (currentAddr >> 8) & 0xFF);
        memory.writeByte(0x40FB, currentAddr & 0xFF);
        memory.writeByte(0x40FC, (currentAddr >> 8) & 0xFF);
        memory.writeByte(0x40FD, currentAddr & 0xFF);
        memory.writeByte(0x40FE, (currentAddr >> 8) & 0xFF);

        System.out.println("Loaded BASIC program, type RUN to execute");
    }

    protected void loadCASSystem(CassetteLoader.CasResult cas) {
        for (CassetteLoader.CasBlock block : cas.blocks) {
            if (block.type == CassetteLoader.BT_SYSTEM) {
                for (int i = 0; i < block.size; i++) {
                    memory.writeByte(block.addr + i, block.data[i] & 0xFF);
                }
            }
        }

        if (cas.entryPoint >= 0) {
            z80.setPC(cas.entryPoint);
            System.out.println("Entry point: 0x" + Integer.toHexString(cas.entryPoint));
        }
    }

    protected void loadBASFile(String name) throws Exception {
        byte[] data = getFile(name);
        if (data == null) {
            throw new Exception("File not found: " + name);
        }

        int loadAddr = 0x41E9;
        for (int i = 0; i < data.length; i++) {
            memory.writeByte(loadAddr + i, data[i] & 0xFF);
        }

        int endAddr = loadAddr + data.length;
        memory.writeByte(0x40A4, loadAddr & 0xFF);
        memory.writeByte(0x40A5, (loadAddr >> 8) & 0xFF);
        memory.writeByte(0x40F9, endAddr & 0xFF);
        memory.writeByte(0x40FA, (endAddr >> 8) & 0xFF);

        System.out.println("Loaded BASIC: " + data.length + " bytes, type RUN");
    }

    protected void loadCMDFile(String name) throws Exception {
        byte[] data = getFile(name);
        if (data == null) {
            throw new Exception("File not found: " + name);
        }

        int offset = 0;
        int startAddr = -1;

        while (offset < data.length) {
            int blockType = data[offset++] & 0xFF;

            if (blockType == 0x01) {
                int length = data[offset++] & 0xFF;
                if (length == 0) {
                    length = 256;
                }
                int addr = (data[offset++] & 0xFF) | ((data[offset++] & 0xFF) << 8);
                for (int i = 0; i < length && offset < data.length; i++) {
                    memory.writeByte(addr + i, data[offset++] & 0xFF);
                }
            } else if (blockType == 0x02) {
                offset++;
                startAddr = (data[offset++] & 0xFF) | ((data[offset++] & 0xFF) << 8);
            } else if (blockType == 0x03) {
                break;
            } else {
                if (offset < data.length) {
                    int length = data[offset++] & 0xFF;
                    if (length == 0) {
                        length = 256;
                    }
                    offset += length;
                }
            }
        }

        if (startAddr >= 0) {
            z80.setPC(startAddr);
            System.out.println("Loaded CMD at 0x" + Integer.toHexString(startAddr));
        }
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    @Override
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return jemu.core.device.tape.TapeDeck.directLoader(this, "cas");
    }
}
