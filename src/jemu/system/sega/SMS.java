/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Sega Master System hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.sega;

import java.awt.*;
import java.awt.event.*;
import jemu.core.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.sound.*;
import jemu.ui.*;
import jemu.util.diss.*;

public class SMS extends Computer {

    public int getBorderColor() {
        return 0;
    }

    public void setPalette(int p) {}

    protected boolean isSG1000 = false;
    protected static final int CYCLES_PER_SECOND_PAL = 3546893;
    protected static final int CYCLES_PER_SECOND_NTSC = 3579545;
    protected static int CYCLES_PER_SECOND = 3579545;
    protected static final int AUDIO_TEST = 0x40000000;

    protected static final int LINES_PER_FRAME_NTSC = 262;
    protected static final int LINES_PER_FRAME_PAL = 313;
    protected static final int CYCLES_PER_LINE = 228;

    protected boolean ntsc = false;

    protected Z80 z80;

    protected SMSMemory memory = new SMSMemory();
    protected VDP vdp;
    protected SN76489 psg = new SN76489();
    protected SMSKeyboard keyboard = new SMSKeyboard();
    protected Disassembler disassembler = new DissZ80();

    protected int nat1 = 0;
    protected int nat2 = 0;
    protected boolean europe = true;

    protected int audioAdd;
    protected int audioCount = 0;

    protected int lineCycles = 0;
    protected int currentLine = 0;

    protected boolean pausePressed = false;
    protected boolean nmiPending = false;

    protected boolean cartridgeLoaded = false;

    /**
     * SG-1000/SC-3000 compatible cartridges do not execute through the SMS BIOS. Keep this flag so
     * a reset does not re-enable the BIOS after such a cartridge has been selected.
     */
    protected boolean sg1000Cartridge = false;

    protected boolean isGameGear = false;

    // Memory Control Register (Port 0x3E) - SMS only
    // Bit 7: Expansion slot enable (active low)
    // Bit 6: Cartridge slot enable (active low)
    // Bit 3: BIOS ROM enable (active low, 0=BIOS aktiv)
    protected int memoryControl = 0xAB;

    public SMS(String name) {
        super(name);
        isSG1000 = false;
        if (name.toUpperCase().contains("SG1000")) {
            this.ntsc = true;
        }
        this.setNTSC(name.toUpperCase().contains("NTSC") || name.toUpperCase().contains("GEAR"));
        CYCLES_PER_SECOND = this.ntsc ? CYCLES_PER_SECOND_NTSC : CYCLES_PER_SECOND_PAL;
        z80 = new Z80(CYCLES_PER_SECOND);
        vdp = new VDP(this);
        vdp.setNTSC(this.ntsc);
        addDevice(vdp);
        addDevice(psg);
        z80.setMemoryDevice(memory);
        z80.setCycleDevice(this);

        if (name.toUpperCase().contains("SG1000")) {
            setBasePath("sg1000");
            isSG1000 = true;
        } else if (name.toUpperCase().contains("GEAR")) {
            setBasePath("gamegear");
            setGameGear(true);
        } else {
            setBasePath("sms");
            setGameGear(false);
        }
        z80.addInputDeviceMapping(new DeviceMapping(this, 0x00, 0x00));
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0x00, 0x00));

        psg.setClockSpeed(this.ntsc ? CYCLES_PER_SECOND_NTSC : CYCLES_PER_SECOND_PAL);

        audioAdd =
                psg.getSoundPlayer() != null
                        ? psg.getSoundPlayer()
                                .getClockAdder(
                                        AUDIO_TEST,
                                        this.ntsc ? CYCLES_PER_SECOND_NTSC : CYCLES_PER_SECOND_PAL)
                        : 0;
    }

    @Override
    public void initialise() {
        super.initialise();
        setTimer(psg.getSoundPlayer());

        if (!isSG1000) {
            if (!isGameGear) {
                loadSMSBiosRom();
            } else {
                loadGameGearBiosRom();
            }
        }
    }

    protected void loadSMSBiosRom() {
        try {
            byte[] biosRom = getRom(romPath + "SMS.ROM");
            if (biosRom != null && biosRom.length > 0) {
                memory.loadBios(biosRom);
                System.out.println("SMS BIOS geladen: " + biosRom.length + " Bytes");
            } else {
                System.out.println("SMS BIOS nicht gefunden: " + romPath + "SMS.ROM");
            }
        } catch (Exception e) {
            System.out.println("SMS BIOS konnte nicht geladen werden: " + e.getMessage());
        }
    }

    protected void loadGameGearBiosRom() {
        try {
            byte[] biosRom = getRom(romPath + "GG.ROM");
            if (biosRom != null && biosRom.length > 0) {
                memory.loadBios(biosRom);
                System.out.println("GG BIOS geladen: " + biosRom.length + " Bytes");
            } else {
                System.out.println("GG BIOS nicht gefunden: " + romPath + "GG.ROM");
            }
        } catch (Exception e) {
            System.out.println("GG BIOS konnte nicht geladen werden: " + e.getMessage());
        }
    }

    @Override
    public void reset() {
        super.reset();
        if (isGameGear) {
            // GG: BIOS aktiv beim Start
            memoryControl = 0xAB;
            memory.setMemoryControl(true, false);
        } else if (sg1000Cartridge) {
            // SG-1000/SC-3000 software has no SMS BIOS entry point.  Hide
            // the BIOS before the first instruction is fetched.
            memoryControl = 0xAB;
            memory.setMemoryControl(false, true);
        } else {
            // SMS: BIOS aktiv beim Start, Cartridge deaktiviert
            memoryControl = 0xAB;
            memory.setMemoryControl(true, false);
        }
        memory.reset();
        vdp.reset();
        psg.reset();
        psg.resetVolume();
        lineCycles = 0;
        currentLine = 0;
        audioCount = 0;
        nat1 = 0;
        nat2 = 0;
        pausePressed = false;
        nmiPending = false;
        if (psg.getSoundPlayer() != null) {
            psg.getSoundPlayer().resync();
        }
    }

    @Override
    public void dispose() {
        super.dispose();
        if (psg.getSoundPlayer() != null) {
            psg.getSoundPlayer().dispose();
        }
    }

    int emptyCycles = 0;

    @Override
    public void cycle() {
        lineCycles++;

        if (cartridgeLoaded) {
            audioCount += audioAdd;
            if ((audioCount & AUDIO_TEST) != 0) {
                audioCount -= AUDIO_TEST;
                psg.writeAudio();
            }
        }

        if (lineCycles >= CYCLES_PER_LINE) {
            lineCycles -= CYCLES_PER_LINE;
            vdp.drawLine(currentLine);
            vdp.interrupts(currentLine);
            currentLine++;

            int linesPerFrame = ntsc ? LINES_PER_FRAME_NTSC : LINES_PER_FRAME_PAL;
            if ((currentLine >= linesPerFrame && cartridgeLoaded)) {
                currentLine = 0;
                vSync();
            }
            if (currentLine >= linesPerFrame && !cartridgeLoaded) {
                currentLine = 0;
                emptyCycles++;
                if (emptyCycles >= 80) {
                    emptyCycles -= 80;
                    vSync();
                }
            }
        }
    }

    protected void vSync() {
        // Headless users of the machine (debugger, tests and file probes) do
        // not necessarily install a Display.  A frame boundary must not
        // crash the CPU in that case.
        if (frameSkip == 0 && display != null) {
            display.updateImage(true);
        }

        if (nmiPending) {
            nmiPending = false;
            z80.nmi();
        }

        syncProcessor();
    }

    // ======================================================================
    // Port I/O
    // ======================================================================
    @Override
    public int readPort(int port) {
        port &= 0xFF;

        if (isGameGear && port < 0x07) {
            switch (port) {
                case 0x00:
                    int value = keyboard.getGameGearStart();
                    value = europe ? (value | 0x40) : (value & ~0x40);
                    return value;
                case 0x01:
                case 0x02:
                case 0x03:
                case 0x04:
                case 0x05:
                    return 0;
                case 0x06:
                    return 0xFF;
            }
        }

        if (port < 0x40) {
            return 0xFF;
        } else if (port < 0x80) {
            if ((port & 0x01) == 0) {
                return vdp.getVCount();
            } else {
                return 0;
            }
        } else if (port < 0xC0) {
            if ((port & 0x01) == 0) {
                return vdp.dataRead();
            } else {
                return vdp.controlRead();
            }
        } else {
            if ((port & 0x01) == 0) {
                return keyboard.getController1();
            } else {
                int value = keyboard.getController2();
                value = (nat1 == 1) ? (value | 0x40) : (value & ~0x40);
                value = (nat2 == 1) ? (value | 0x80) : (value & ~0x80);
                return value;
            }
        }
    }

    @Override
    public void writePort(int port, int value) {
        port &= 0xFF;

        if (isGameGear && port < 0x07) {
            switch (port) {
                case 0x06:
                    return;
            }
        }

        if (port < 0x40) {
            if (port == 0x3E) {
                // SMS Memory Control Register
                memoryControl = value;
                // Bit 3: BIOS ROM enable (active low)
                boolean biosEnabled = (value & 0x08) == 0;
                // Bit 6: Cartridge enable (active low)
                boolean cartEnabled = (value & 0x40) == 0;
                memory.setMemoryControl(biosEnabled, cartEnabled);
                return;
            }
            if ((port & 0x01) != 0) {
                nat1 = ((value & 0x20) == 0x20) ? 1 : 0;
                nat2 = ((value & 0x80) == 0x80) ? 1 : 0;
                if (!europe) {
                    nat1 = ~nat1 & 1;
                    nat2 = ~nat2 & 1;
                }
            }
        } else if (port < 0x80) {
            psg.writePort(0, value);
        } else if (port < 0xC0) {
            if ((port & 0x01) == 0) {
                vdp.dataWrite(value);
            } else {
                vdp.controlWrite(value);
            }
        }
    }

    // ======================================================================
    // File Loading
    // ======================================================================
    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] data = getFile(name);
        if (data == null) {
            throw new Exception("Could not load file: " + name);
        }

        int size = data.length;
        int offset = 0;
        if ((size % 1024) != 0) {
            offset = 512;
            size -= 512;
        }

        byte[] rom = new byte[size];
        System.arraycopy(data, offset, rom, 0, size);

        String nameLower = name.toLowerCase();
        if (!isSG1000) {
            if (nameLower.endsWith(".gg") && !isGameGear) {
                return;
            }
            if (nameLower.endsWith(".sms") && isGameGear) {
                return;
            }
            if (nameLower.endsWith(".gg")) {
                setGameGear(true);
            } else {
                setGameGear(false);
            }
        }
        // .sg/.sg1000/.sc images are SG-1000-family cartridges.  They
        // start directly at cartridge address 0000 and must not enter the
        // optional SMS BIOS first.
        sg1000Cartridge =
                !isGameGear
                        && (nameLower.endsWith(".sg")
                                || nameLower.endsWith(".sg1000")
                                || nameLower.endsWith(".sc"));

        memory.loadCartridge(rom);

        reset();

        // Loading a cartridge is independent of JavaSound.  In headless
        // environments no SourceDataLine may be available, but the machine
        // must still run the cartridge and use the normal loaded-cartridge
        // frame timing.
        cartridgeLoaded = true;
        if (psg.getSoundPlayer() != null) {
            psg.getSoundPlayer().play();
            psg.getSoundPlayer().resync();
        }
    }

    // ======================================================================
    // Display
    // ======================================================================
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
        return large ? this.isGameGear ? Display.SCALE_3 : Display.SCALE_3 : Display.SCALE_1;
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        vdp.setRendering(value == 0);
    }

    // ======================================================================
    // Keyboard / Controller
    // ======================================================================
    @Override
    public void keyPressed(KeyEvent e) {
        int code = e.getKeyCode();
        if (code == KeyEvent.VK_ENTER) {
            if (isGameGear) {
                keyboard.setGameGearStart(true);
            } else {
                if (!pausePressed) {
                    pausePressed = true;
                    nmiPending = true;
                }
            }
        }
        keyboard.keyPressed(code);
    }

    @Override
    public void keyReleased(KeyEvent e) {
        int code = e.getKeyCode();
        if (code == KeyEvent.VK_ENTER) {
            if (isGameGear) {
                keyboard.setGameGearStart(false);
            } else {
                pausePressed = false;
            }
        }
        keyboard.keyReleased(code);
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
        pausePressed = false;
        nmiPending = false;
    }

    // ======================================================================
    // Game Gear specific
    // ======================================================================
    public void setGameGear(boolean value) {
        this.isGameGear = value;
        vdp.setGameGear(value);
    }

    public boolean isGameGear() {
        return isGameGear;
    }

    // ======================================================================
    // Misc
    // ======================================================================
    @Override
    public jemu.core.device.memory.Memory getMemory() {
        return memory;
    }

    @Override
    public Processor getProcessor() {
        return z80;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    public VDP getVDP() {
        return vdp;
    }

    public void setNTSC(boolean value) {
        this.ntsc = value;
    }

    public void setEurope(boolean value) {
        this.europe = value;
    }
}
