/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulate the BBC Model B Computer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.bbc;

import jemu.core.device.WarpTiming;

import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.event.*;
import java.io.File;
import java.io.IOException;
import javax.swing.JFrame;
import jemu.core.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.crtc.*;
import jemu.core.device.io.*;
import jemu.core.device.memory.*;
import jemu.core.device.sound.*;
import jemu.core.device.storage.floppy.*;
import jemu.ui.*;
import jemu.util.diss.*;

/**
 * Emulate the BBC Model B Computer.
 *
 * @author Richard Wilson
 */
public class BBC extends Computer {

    protected static Dimension HALF_DISPLAY_SIZE = new Dimension(384, 270);
    protected static Dimension FULL_DISPLAY_SIZE = new Dimension(768, 540);

    protected static final int CYCLES_PER_SECOND = 2000000;
    protected static final int CYCLES_PER_SECOND_WARP = 2000000 * 20;
    protected boolean isWarp = false;
    private boolean warpRenderFrame;
    private final WarpTiming warpTiming = new WarpTiming();

    public double getWarpSpeedMultiplier() {
        return isWarp ? warpTiming.getSpeed() : 1.0;
    }

    protected static final int AUDIO_TEST = 0x40000000;

    protected static final int SYS_VIA_PORT_A = 0;
    protected static final int SYS_VIA_PORT_B = 1;

    protected static final int SYS_VIA_INT_MASK = 0x00001;
    protected static final int USER_VIA_INT_MASK = 0x00002;
    protected static final int FDC_INT_MASK = 0x10000; // NMI

    protected static final int KEYBOARD_WRITE_ENABLE = 0x08;
    protected static final int SOUND_WRITE_ENABLE = 0x01;

    protected MC6502 cpu = (MC6502) addDevice(new MC6502(CYCLES_PER_SECOND));
    protected BBCMemory memory = (BBCMemory) addDevice(new BBCMemory());
    protected Basic6845 crtc = (Basic6845) addDevice(new Basic6845());
    protected SAA505x saa = (SAA505x) addDevice(new SAA505x());
    protected R6522 sysVIA = (R6522) addDevice(new R6522(), "System VIA");
    protected R6522 userVIA = (R6522) addDevice(new R6522(), "User VIA");
    protected Video video = new Video(this);
    protected SN76489 psg = (SN76489) addDevice(new SN76489());
    protected I8271 fdc = (I8271) addDevice(new I8271());
    protected Keyboard keyboard = (Keyboard) addDevice(new Keyboard(sysVIA));
    protected Disassembler disassembler = new Diss6502();
    protected int latchState = 0x00;
    protected int fdcControl = 0x01;
    protected boolean oddCycle = false;
    protected boolean oddFrame = false;
    protected int audioCount = 0;
    protected int audioAdd = psg.getSoundPlayer().getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND >> 1);
    protected Drive[] floppies = new Drive[1];

    // BBC cassette interface: Serial ULA at FE10 and 6850 ACIA at FE08/09.
    protected static final int ACIA_INT_MASK = 0x00004;
    protected BBCTape tape = new BBCTape();
    protected int serialControl = 0x64;
    protected int aciaControl = 0x00;
    protected int aciaData;
    protected boolean aciaReceiveFull;
    protected boolean aciaOverrun;
    protected boolean aciaFrameError;
    protected boolean aciaParityError;
    protected boolean aciaReceiving;
    protected boolean aciaCarrier;
    protected boolean aciaDcdInterrupt;
    protected int aciaReceiveBits;
    protected int aciaReceiveValue;

    // AutoType fields
    private String autoTypeText = null;
    private int autoTypeIndex = 0;
    private int autoTypeFrame = 0;
    private static final int AUTOTYPE_FRAMES_PER_KEY = 4;
    private int autoTypeCurrentKey = 0;
    private boolean autoTypeNeedsShift = false;

    protected void toggleWarp() {
        isWarp = !isWarp;
        audioAdd = psg.getSoundPlayer().getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND >> 1);
        psg.getSoundPlayer().setUnrestrictedPlayback(isWarp);
        if (isWarp) warpTiming.start(cpu.getCycles());
        else {
            video.setRendering(frameSkip == 0);
            psg.getSoundPlayer().resync();
            psg.getSoundPlayer().getUpdates();
            startTime = timer != null ? timer.getCount() : System.currentTimeMillis();
            startCycles = cpu.getCycles();
        }
    }

    @Override
    public void setPalette(int index) {}

    public int getBorderColor() {
        display.setBorderColor(video.palette[0][0]);
        return video.palette[0][0];
    }

    /** Creates a new instance of BBC */
    public BBC(String name) {
        super(name);
        tape.connect(
                new BBCTape.BitReceiver() {
                    @Override
                    public void receiveBit(int bit) {
                        receiveCassetteBit(bit);
                    }
                });
    }

    /** Convenience constructor for focused, headless tests. */
    public BBC() {
        this("BBC MODEL B");
    }

    @Override
    public void initialise() {
        cpu.setMemoryDevice(this);
        cpu.setCycleDevice(this);
        sysVIA.getPort(R6522.PORT_A).setInputDevice(this, SYS_VIA_PORT_A);
        sysVIA.getPort(R6522.PORT_A).setOutputDevice(this, SYS_VIA_PORT_A);
        sysVIA.getPort(R6522.PORT_B).setOutputDevice(this, SYS_VIA_PORT_B);
        sysVIA.setInterruptDevice(cpu, SYS_VIA_INT_MASK);
        userVIA.setInterruptDevice(cpu, USER_VIA_INT_MASK);
        fdc.setInterruptDevice(cpu, FDC_INT_MASK);
        fdc.setDrive(0, floppies[0] = new Drive(2));
        crtc.setCRTCListener(video);
        crtc.setRegisterSelectMask(0x01, 0x00);
        crtc.setRegisterWriteMask(0x01, 0x01);
        psg.setClockSpeed(CYCLES_PER_SECOND * 2);
        setBasePath("bbc");

        memory.setOSROM(getRom(romPath + "os12.rom", 0x4000));
        memory.loadROM(0x0f, getRom(romPath + "basic2.rom", 0x4000));
        memory.loadROM(0x0e, getRom(romPath + "wdfs.rom", 0x4000));
        video.setMemory(memory.getMemory());
        saa.setCharacterROM(getRom(romPath + "SAA5050.fnt", 0x360));
        fdc.getDrive(0).setDisc(3, new BBCDiscImage("Revs", getFile(filePath + "Revs.zip")));
        setTimer(psg.getSoundPlayer());
        psg.getSoundPlayer().play();
        super.initialise();
    }

    @Override
    public void dispose() {
        super.dispose();
        psg.getSoundPlayer().dispose();
    }

    @Override
    public void reset() {
        sysVIA.reset();
        userVIA.reset();
        fdc.reset();
        psg.reset();
        serialControl = 0x64;
        tape.reset();
        resetAcia();
        super.reset();
    }

    public void mountFloppy(int slot, String path) throws Exception {
        if (slot < 0 || slot >= floppies.length || floppies[slot] == null)
            throw new java.io.IOException("Floppy not enabled: " + slot);
        floppies[slot].setDisc(Drive.BOTH_HEADS, new BBCDiscImage(path, getFile(path)));
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] image = getFile(name);
        String lowerName = name.toLowerCase(java.util.Locale.ROOT);
        boolean tapeImage =
                type == Computer.TYPE_TAPE_IMAGE
                        || lowerName.endsWith(".uef")
                        || lowerName.endsWith(".uef.gz")
                        || lowerName.endsWith(".csw")
                        || lowerName.endsWith(".csw.gz");
        if (tapeImage) {
            tape.load(image, name);
            resetAcia();
            serialControl = 0x64;
            tape.setMotor(false);
            tape.setCassetteEnabled(false);
            System.out.println(
                    "BBC tape: " + name + " loaded (UEF/CSW; type *TAPE then CHAIN\"\")");
            return;
        }
        tape.eject();
        fdc.getDrive(0).setDisc(3, new BBCDiscImage(name, image));
    }

    public Memory getMemory() {
        return memory;
    }

    private void resetAcia() {
        aciaControl = 0x00;
        aciaData = 0;
        aciaReceiveFull = false;
        aciaOverrun = false;
        aciaFrameError = false;
        aciaParityError = false;
        aciaReceiving = false;
        aciaCarrier = tape.isCarrier();
        aciaDcdInterrupt = false;
        aciaReceiveBits = 0;
        aciaReceiveValue = 0;
        updateAciaIRQ();
    }

    /** Receive the LSB-first BBC 8-bit cassette stream. */
    private void receiveCassetteBit(int bit) {
        bit &= 1;
        if (!aciaReceiving) {
            if (bit == 0) {
                aciaReceiving = true;
                aciaReceiveBits = 0;
                aciaReceiveValue = 0;
            }
            return;
        }
        if (aciaReceiveBits < 8) {
            aciaReceiveValue |= bit << aciaReceiveBits;
            aciaReceiveBits++;
            return;
        }
        if (bit == 0) {
            aciaFrameError = true;
        }
        if (aciaReceiveFull) {
            aciaOverrun = true;
        }
        aciaData = aciaReceiveValue & 0xff;
        aciaReceiveFull = true;
        aciaReceiving = false;
        updateAciaIRQ();
    }

    private int readAciaStatus() {
        int status = 0x02; // TDRE: transmitter is ready immediately.
        if (aciaReceiveFull) status |= 0x01; // RDRF
        // MOS uses the ACIA DCD indication to acquire the carrier: the
        // status bit is set while a carrier is present and clears when the
        // carrier ends before the synchronisation byte.
        if (aciaCarrier) status |= 0x04;
        status |= 0x08; // CTS is inactive/high
        if (aciaFrameError) status |= 0x10;
        if (aciaOverrun) status |= 0x20;
        if (aciaParityError) status |= 0x40;
        if ((aciaReceiveFull || aciaDcdInterrupt) && (aciaControl & 0x80) != 0) status |= 0x80;
        return status;
    }

    private int readAciaData() {
        int value = aciaData & 0xff;
        aciaReceiveFull = false;
        aciaOverrun = false;
        aciaFrameError = false;
        aciaParityError = false;
        aciaDcdInterrupt = false;
        updateAciaIRQ();
        return value;
    }

    private void writeAciaControl(int value) {
        value &= 0xff;
        if ((value & 0x03) == 0x03) {
            resetAcia();
        } else {
            aciaControl = value;
            updateAciaIRQ();
        }
    }

    private void writeAciaData(int value) {
        // Tape saving is intentionally not synthesized yet.  The ACIA's
        // transmit-ready state nevertheless remains correct for software that
        // probes or switches the cassette interface.
        aciaData = value & 0xff;
    }

    private void updateAciaIRQ() {
        if (cpu != null && (aciaReceiveFull || aciaDcdInterrupt) && (aciaControl & 0x80) != 0) {
            cpu.setIRQ(ACIA_INT_MASK);
        } else if (cpu != null) {
            cpu.clearIRQ(ACIA_INT_MASK);
        }
    }

    public BBCTape getTape() {
        return tape;
    }

    public void cycle() {
        tape.tick(1);
        boolean carrier = tape.isCarrier();
        if (carrier && !aciaCarrier) {
            // The 6850 reports a DCD rising edge as an interrupt.  MOS uses
            // that interrupt as the reliable start-of-carrier indication.
            aciaDcdInterrupt = true;
            updateAciaIRQ();
        }
        aciaCarrier = carrier;
        video.cycle();
        if (oddCycle = !oddCycle) {
            if ((latchState & KEYBOARD_WRITE_ENABLE) != 0) {
                keyboard.cycle();
            }
            sysVIA.cycle();
            userVIA.cycle();
            fdc.cycle();
            audioCount += audioAdd;
            if ((audioCount & AUDIO_TEST) != 0) {
                audioCount -= AUDIO_TEST;
                psg.writeAudio();
            }
        }
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        video.setRendering(!isWarp && value == 0);
    }

    long lastCycles;
    private static int boot = 0;

    public static void boot() {
        boot = 1;
    }

    public void autoType() {
        try {
            Transferable transferable =
                    Toolkit.getDefaultToolkit().getSystemClipboard().getContents(null);
            if (transferable != null
                    && transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                String clipboardText =
                        (String) transferable.getTransferData(DataFlavor.stringFlavor);
                if (clipboardText != null) {
                    autoType(clipboardText);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * Start auto-typing text into the emulator. Line breaks (\n) are sent as ENTER key.
     *
     * @param text The text to type
     */
    public void autoType(String text) {
        text = text.replace("\r", "");
        if (!text.endsWith("\n")) {
            text += "\n";
        }
        autoTypeText = text;
        autoTypeIndex = 0;
        autoTypeFrame = 0;
        autoTypeCurrentKey = 0;
        autoTypeNeedsShift = false;
    }

    /**
     * Returns the KeyCode and whether Shift is needed for a character. Return: int[]{keyCode,
     * needsShift (1=yes, 0=no)}
     */
    private int[] charToKeyCode(char c) {
        if (c >= 'a' && c <= 'z') {
            return new int[] {KeyEvent.VK_A + (c - 'a'), 0};
        }
        if (c >= 'A' && c <= 'Z') {
            return new int[] {KeyEvent.VK_A + (c - 'A'), 1};
        }
        if (c >= '0' && c <= '9') {
            return new int[] {KeyEvent.VK_0 + (c - '0'), 0};
        }

        switch (c) {
            case '\n':
                return new int[] {KeyEvent.VK_ENTER, 0};
            case ' ':
                return new int[] {KeyEvent.VK_SPACE, 0};
            case '\t':
                return new int[] {KeyEvent.VK_TAB, 0};

            case '!':
                return new int[] {KeyEvent.VK_1, 1};
            case '"':
                return new int[] {KeyEvent.VK_2, 1};
            case '#':
                return new int[] {KeyEvent.VK_3, 1};
            case '$':
                return new int[] {KeyEvent.VK_4, 1};
            case '%':
                return new int[] {KeyEvent.VK_5, 1};
            case '&':
                return new int[] {KeyEvent.VK_6, 1};
            case '\'':
                return new int[] {KeyEvent.VK_7, 1};
            case '(':
                return new int[] {KeyEvent.VK_8, 1};
            case ')':
                return new int[] {KeyEvent.VK_9, 1};
            case '@':
                return new int[] {KeyEvent.VK_0, 1};

            case '-':
                return new int[] {KeyEvent.VK_MINUS, 0};
            case '=':
                return new int[] {KeyEvent.VK_MINUS, 1};

            case ';':
                return new int[] {KeyEvent.VK_SEMICOLON, 0};
            case '+':
                return new int[] {KeyEvent.VK_SEMICOLON, 1};

            case ':':
                return new int[] {KeyEvent.VK_QUOTE, 0};
            case '*':
                return new int[] {KeyEvent.VK_QUOTE, 1};

            case '[':
                return new int[] {KeyEvent.VK_OPEN_BRACKET, 0};
            case '{':
                return new int[] {KeyEvent.VK_OPEN_BRACKET, 1};
            case ']':
                return new int[] {KeyEvent.VK_CLOSE_BRACKET, 0};
            case '}':
                return new int[] {KeyEvent.VK_CLOSE_BRACKET, 1};

            case '\\':
                return new int[] {KeyEvent.VK_BACK_SLASH, 0};
            case '|':
                return new int[] {KeyEvent.VK_BACK_SLASH, 1};

            case ',':
                return new int[] {KeyEvent.VK_COMMA, 0};
            case '<':
                return new int[] {KeyEvent.VK_COMMA, 1};
            case '.':
                return new int[] {KeyEvent.VK_PERIOD, 0};
            case '>':
                return new int[] {KeyEvent.VK_PERIOD, 1};
            case '/':
                return new int[] {KeyEvent.VK_SLASH, 0};
            case '?':
                return new int[] {KeyEvent.VK_SLASH, 1};

            case '^':
                return new int[] {KeyEvent.VK_NUMBER_SIGN, 0};
            case '~':
                return new int[] {KeyEvent.VK_NUMBER_SIGN, 1};

            default:
                System.out.println(
                        "AutoType: Unknown character '"
                                + c
                                + "' (0x"
                                + Integer.toHexString(c)
                                + ")");
                return new int[] {0, 0};
        }
    }

    /** Process one AutoType step per vSync. */
    private void processAutoType() {
        if (autoTypeText == null) {
            return;
        }
        if (autoTypeIndex >= autoTypeText.length()) {
            autoTypeText = null;
            return;
        }

        autoTypeFrame++;

        if (autoTypeFrame == 1) {
            char c = autoTypeText.charAt(autoTypeIndex);
            int[] keyInfo = charToKeyCode(c);
            autoTypeCurrentKey = keyInfo[0];
            autoTypeNeedsShift = (keyInfo[1] == 1);

            if (autoTypeCurrentKey != 0) {
                if (autoTypeNeedsShift) {
                    keyboard.keyPressed(KeyEvent.VK_SHIFT);
                }
                keyboard.keyPressed(autoTypeCurrentKey);
            }
        } else if (autoTypeFrame == AUTOTYPE_FRAMES_PER_KEY / 2 + 1) {
            if (autoTypeCurrentKey != 0) {
                keyboard.keyReleased(autoTypeCurrentKey);
                if (autoTypeNeedsShift) {
                    keyboard.keyReleased(KeyEvent.VK_SHIFT);
                }
            }
        } else if (autoTypeFrame >= AUTOTYPE_FRAMES_PER_KEY) {
            autoTypeFrame = 0;
            autoTypeIndex++;
        }
    }

    public void vSync() {
        if (isWarp) {
            if (warpRenderFrame) updateDisplay(false);
            warpRenderFrame =
                    warpTiming.frame(cpu.getCycles(), CYCLES_PER_SECOND, psg.getSoundPlayer());
            video.setRendering(warpRenderFrame);
        } else {
            if (frameSkip == 0) updateDisplay(true);
            syncProcessor();
        }
        lastCycles = cpu.getCycles();

        processAutoType();

        if (boot > 0) {
            boot = 0;
            this.autoType("CH.\"LOAD\"\n");
        }
    }

    @Override
    public void updateDisplay(boolean wait) {
        display.setStretchToScale(true);
        display.setSourceRect(video.getImageRect());
        getBorderColor();
        display.updateImage(wait);
    }

    @Override
    public final int readByte(int addr) {
        if (addr >= 0xfc00 && addr < 0xff00) {
            if (addr >= 0xfe00) {
                if (oddCycle) {
                    cpu.cycle();
                }
                cpu.cycle();
                switch (addr & 0xe0) {
                    case 0x00:
                        {
                            if (addr < 0xfe08) {
                                return crtc.readPort(addr & 0x07);
                            } else if (addr < 0xfe0a) {
                                return (addr & 1) == 0 ? readAciaStatus() : readAciaData();
                            } else if (addr < 0xfe10) {
                                return 0x7f;
                            } else {
                                // The Serial ULA control register is write-only.
                                return 0xff;
                            }
                        }
                    case 0x20:
                        return 0xff;

                    case 0x40:
                        return sysVIA.readPort(addr & 0x0f);

                    case 0x60:
                        return userVIA.readPort(addr & 0x0f);

                    case 0x80:
                        return fdc.readPort(addr & 0x07);

                    case 0xa0:
                        System.out.println("Econet read " + Util.hex((short) addr));
                        break;

                    case 0xc0:
                        break;

                    default:
                        System.out.println("Tube read " + Util.hex((short) addr));
                        return 0;
                }
            }
            return 0xff;
        }
        return memory.readByte(addr);
    }

    @Override
    public final int writeByte(int addr, int value) {
        if (addr >= 0xfc00 && addr < 0xff00) {
            if (addr >= 0xfe00) {
                if (oddCycle) {
                    cpu.cycle();
                }
                cpu.cycle();
                switch (addr & 0xe0) {
                    case 0x00:
                        {
                            if (addr < 0xfe08) {
                                crtc.writePort(addr & 0x07, value);
                            } else if (addr < 0xfe0a) {
                                if ((addr & 1) == 0) {
                                    writeAciaControl(value);
                                } else {
                                    writeAciaData(value);
                                }
                            } else if (addr < 0xfe10) {
                                // Unused ACIA mirrors.
                            } else {
                                serialControl = value & 0xff;
                                // b7 selects the cassette motor; b6 selects the
                                // RS423 serial port when set, otherwise cassette.
                                tape.setMotor((serialControl & 0x80) != 0);
                                tape.setCassetteEnabled((serialControl & 0x40) == 0);
                            }
                            break;
                        }

                    case 0x20:
                        {
                            if (addr < 0xfe30) {
                                video.writePort(addr & 0x01, value);
                            } else {
                                memory.selectROM(value & 0x0f);
                            }
                            break;
                        }

                    case 0x40:
                        sysVIA.writePort(addr & 0x0f, value);
                        break;

                    case 0x60:
                        userVIA.writePort(addr & 0x0f, value);
                        break;

                    case 0x80:
                        fdc.writePort(addr & 0x07, value);
                        break;

                    case 0xa0:
                        System.out.println(
                                "Econet write "
                                        + Util.hex((short) addr)
                                        + "="
                                        + Util.hex((byte) value));
                        break;

                    case 0xc0:
                        break;

                    default:
                        System.out.println(
                                "Tube write "
                                        + Util.hex((short) addr)
                                        + "="
                                        + Util.hex((byte) value));
                        break;
                }
            }
            return value & 0xff;
        }
        return memory.writeByte(addr, value);
    }

    @Override
    public int readPort(int port) {
        if (port == SYS_VIA_PORT_A) {
            return keyboard.isKeyPressed() ? 0xff : 0x7f;
        }
        return 0xff;
    }

    @Override
    public void writePort(int port, int value) {
        if (port == SYS_VIA_PORT_A) {
            if ((latchState & KEYBOARD_WRITE_ENABLE) == 0) {
                keyboard.setColumnAndRow(value & 0x0f, (value >> 4) & 0x07);
            }
        } else {
            int bit = value & 0x07;
            boolean set = (value & 0x08) != 0;
            if (set) {
                latchState |= 0x01 << bit;
            } else {
                latchState &= ~(0x01 << bit);
            }
            video.setAddMA((latchState & 0x30) << 10);
            if ((latchState & SOUND_WRITE_ENABLE) == 0) {
                psg.writePort(0, sysVIA.getPort(R6522.PORT_A).getOutput());
            }
        }
    }

    public Processor getProcessor() {
        return cpu;
    }

    @Override
    public void setDisplay(Display display) {
        super.setDisplay(display);
        video.setPixels(display.getPixels());
    }

    public Dimension getDisplaySize(boolean large) {
        return large ? FULL_DISPLAY_SIZE : HALF_DISPLAY_SIZE;
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return Display.SCALE_1;
    }

    public void createDisc() {
        FileDialog dia = new FileDialog(new JFrame(), "Create New Disc Image", FileDialog.SAVE);
        dia.setFilenameFilter((dir, name) -> name.toLowerCase().endsWith(".ssd"));
        dia.setVisible(true);
        String a = dia.getFile();
        String b = dia.getDirectory();
        if (a != null && b != null) {
            if (!a.toLowerCase().endsWith(".ssd")) {
                a += ".ssd";
            }
            String fullPath = b + File.separator + a;

            // Create image
            BBCDiscImage image = BBCDiscImage.createNew(fullPath);

            // Save to host filesystem
            try {
                image.save(new File(fullPath));
                System.out.println("New disc image created: " + fullPath);
            } catch (IOException ex) {
                System.err.println("Error saving new disc image: " + ex.getMessage());
                ex.printStackTrace();
                return;
            }

            // Load into drive
            try {
                this.loadFile(0, fullPath);
            } catch (Exception ex) {
                System.err.println("Error loading disc image: " + ex.getMessage());
                ex.printStackTrace();
            }
        }
    }

    boolean altKey = false;

    public void keyPressed(KeyEvent e) {
        if (altKey && e.getKeyCode() == KeyEvent.VK_W) {
            this.toggleWarp();
            display.showMessage(10, 10, "WARP MODE " + (isWarp ? "ACTIVATED" : "DEACTIVATED"));
            altKey = false;
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_CLEAR) {
            altKey = true;
        }
        if (e.getKeyCode() == KeyEvent.VK_F11) {
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_F10) {
            e.consume();
            return;
        }
        keyboard.keyPressed(e.getKeyCode());
    }

    public void keyReleased(KeyEvent e) {
        if (altKey && e.getKeyCode() == KeyEvent.VK_W) {
            altKey = false;
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_CLEAR) {
            altKey = false;
        }
        if (e.getKeyCode() == KeyEvent.VK_F10) {
            e.consume();
            createDisc();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_F11) {
            this.autoType();
            e.consume();
            return;
        }
        keyboard.keyReleased(e.getKeyCode());
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    public void setLarge(boolean value) {
        video.setLarge(value);
    }

    @Override
    public Drive[] getFloppyDrives() {
        return floppies;
    }

    @Override
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return new jemu.core.device.tape.TapeDeck(
                        this, tape::isInserted, "uef", "uef.gz", "csw", "csw.gz")
                .transport(
                        () -> tape.setPaused(false),
                        () -> tape.setPaused(true),
                        tape::rewind,
                        tape::eject)
                .name(tape::getImageName)
                .progress(tape::getProgress)
                .status(
                        () ->
                                tape.isPaused()
                                        ? "Paused"
                                        : tape.isActive()
                                                ? "Playing"
                                                : "Ready / software-controlled motor");
    }
}
