/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Tatung Einstein TC-01: 4MHz Z80, 64K RAM, TMS9129, AY and WD1770.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.einstein;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.util.Locale;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.sound.*;
import jemu.core.device.storage.floppy.*;
import jemu.system.a5105.*;
import jemu.ui.Display;
import jemu.util.diss.*;

/** Tatung Einstein TC-01: 4MHz Z80, 64K RAM, TMS9129, AY and WD1770. */
public class Einstein extends Computer {
    public static final int CLOCK_HZ = 4000000;
    protected final EinsteinMemory memory = new EinsteinMemory();
    protected final EinsteinKeyboard keyboard = new EinsteinKeyboard();
    protected final EinsteinVideo video = (EinsteinVideo) addDevice(new EinsteinVideo(this));
    protected final EinsteinFDC fdc = (EinsteinFDC) addDevice(new EinsteinFDC());
    protected final Drive[] drives = {new Drive(1), new Drive(1), new Drive(2), new Drive(2)};
    protected final Z80CTC ctc = new Z80CTC("Einstein CTC");
    protected final Z80PIO pio = new Z80PIO("Einstein PIO");
    protected final EinsteinSerial serial = new EinsteinSerial();
    private final IRQ keyboardIRQ = new IRQ(0xf7), adcIRQ = new IRQ(0xfb), fireIRQ = new IRQ(0xfd);
    private final Z80InterruptSource[] chain = {keyboardIRQ, ctc, adcIRQ, pio, fireIRQ};
    private Z80InterruptSource pending;
    protected final Z80 cpu =
            new Z80(CLOCK_HZ) {
                protected void interruptNotify() {
                    if (pending != null) pending.interruptAccept();
                    updateInterrupts();
                }

                protected void reti() {
                    super.reti();
                    for (Z80InterruptSource source : chain)
                        if (source.interruptFinish(getPC())) break;
                    updateInterrupts();
                }
            };
    protected final AY_3_8910 psg =
            new AY_3_8910() {
                protected int readPortA() {
                    return 255;
                }

                protected int readPortB() {
                    return keyboard.read(keyboardSelect);
                }
            };
    private final Disassembler disassembler = new DissZ80();
    private long vdpClock;
    private int bootKeys;
    private int keyboardSelect = 255,
            clocks,
            audioAccumulator,
            audioAdd,
            adcValue = 128,
            adcPending = 128,
            adcDelay;
    private final StringBuilder printerText = new StringBuilder();

    public Einstein(String name) {
        super(name);
        setBasePath("einstein");
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        cpu.addInputDeviceMapping(new DeviceMapping(this, 0, 0));
        cpu.addOutputDeviceMapping(new DeviceMapping(this, 0, 0));
        for (int i = 0; i < 4; i++) fdc.setDrive(i, drives[i]);
        ctc.setTimerConnection(2, 3);
        psg.setClockSpeed(2000000);
        pio.addPIOPortListener(
                (device, port, status) -> {
                    if (status == Z80PIO.Status.OUTPUT_AVAILABLE) {
                        printerText.append((char) pio.fetchOutValuePortA(255));
                        pio.strobePortA();
                    }
                },
                Z80PIO.PortInfo.A);
        audioAdd = psg.getSoundPlayer().getClockAdder(0x40000000, CLOCK_HZ);
    }

    public void initialise() {
        memory.setROM(getRom(romPath + "mos121.i023", 8192));
        super.initialise();
        setTimer(psg.getSoundPlayer());
        psg.getSoundPlayer().play();
    }

    public synchronized void reset() {
        boolean resume = isRunning();
        stop();
        clocks = audioAccumulator = adcDelay = bootKeys = 0;
        vdpClock = 0;
        keyboardSelect = 255;
        keyboard.clear();
        memory.reset();
        ctc.reset(true);
        pio.reset(true);
        serial.reset();
        for (Z80InterruptSource s : chain) if (s instanceof IRQ) ((IRQ) s).reset();
        super.reset();
        fdc.driveSelect(0);
        psg.reset();
        updateInterrupts();
        if (resume) start();
    }

    public void cycle() {
        if (bootKeys > 0) {
            if (--bootKeys == 400000) keyboard.key(KeyEvent.VK_ALT, false);
            if (bootKeys == 0) keyboard.key(KeyEvent.VK_CONTROL, false);
        }
        // TI pixel pipeline clock is half its 10.738635MHz crystal.
        vdpClock += 10738635L;
        while (vdpClock >= 8000000L) {
            vdpClock -= 8000000L;
            video.cycle();
        }
        fdc.cycle();
        ctc.tick(1);
        if ((clocks & 1) == 0) for (int i = 0; i < 3; i++) ctc.externalUpdate(i, 1);
        if ((clocks & 1) == 0) psg.cycle();
        if ((audioAccumulator += audioAdd) >= 0x40000000) {
            audioAccumulator -= 0x40000000;
            psg.writeAudio();
        }
        if (adcDelay > 0 && --adcDelay == 0) {
            adcValue = adcPending;
            adcIRQ.request = true;
        }
        if (++clocks == 80000) {
            clocks = 0;
            scanKeyboard();
        }
        fireIRQ.request = keyboard.fire() != 3;
        updateInterrupts();
    }

    private void scanKeyboard() {
        if (keyboard.read(keyboardSelect) != 255) keyboardIRQ.request = true;
    }

    private void updateInterrupts() {
        pending = null;
        for (Z80InterruptSource s : chain) {
            if (s.isInterruptRequested()) {
                pending = s;
                break;
            }
            if (s.isInterruptAccepted()) break;
        }
        if (pending == null) cpu.clearInterrupt(1);
        else {
            int vector =
                    pending instanceof IRQ
                            ? ((IRQ) pending).vector
                            : pending instanceof Z80CTC
                                    ? ctc.peekInterruptVector()
                                    : pio.peekInterruptVector();
            cpu.setInterruptVector(vector);
            cpu.setInterrupt(1);
        }
    }

    public String interruptState() {
        return "keyboard mask="
                + keyboardIRQ.masked
                + " request="
                + keyboardIRQ.request
                + " accepted="
                + keyboardIRQ.accepted
                + " CTC="
                + ctc.isInterruptRequested()
                + "/"
                + ctc.isInterruptAccepted()
                + " selected="
                + keyboardSelect;
    }

    public void vSync() {
        if (display != null && frameSkip == 0) display.updateImage(false);
        syncProcessor();
    }

    public int readPort(int port) {
        int p = port & 255, group = p & 0xf8;
        switch (group) {
            case 0:
                if ((p & 3) < 2) {
                    psg.reset();
                    fdc.reset();
                    return 255;
                }
                return (p & 3) == 2 ? psg.readRegister() : 255;
            case 8:
                return (p & 1) == 0 ? video.readVRAM() : video.readStatus();
            case 0x10:
                return serial.read(p & 1);
            case 0x18:
                return fdc.readPort(p & 3);
            case 0x20:
                switch (p) {
                    case 0x20:
                        keyboardIRQ.request = false;
                        updateInterrupts();
                        return keyboard.extra() | keyboard.fire() | 0x10;
                    case 0x24:
                        memory.toggleROM();
                        return 255;
                    default:
                        return 255;
                }
            case 0x28:
                return ctc.read(p & 3, 0);
            case 0x30:
                switch (p & 3) {
                    case 0:
                        return pio.readDataA();
                    case 2:
                        pio.putInValuePortB(255, 255);
                        return pio.readDataB();
                    default:
                        return 255;
                }
            case 0x38:
                adcIRQ.request = false;
                updateInterrupts();
                return adcValue;
            default:
                return 255;
        }
    }

    public void writePort(int port, int value) {
        value &= 255;
        int p = port & 255, group = p & 0xf8;
        switch (group) {
            case 0:
                if ((p & 3) < 2) {
                    psg.reset();
                    fdc.reset();
                } else if ((p & 3) == 2) psg.setSelectedRegister(value);
                else {
                    int r = psg.getSelectedRegister();
                    psg.setRegister(r, value);
                    if (r == 14) {
                        keyboardSelect = value;
                        scanKeyboard();
                    }
                }
                break;
            case 8:
                if ((p & 1) == 0) video.writeVRAM(value);
                else video.writeControl(value);
                break;
            case 0x10:
                serial.write(p & 1, value);
                break;
            case 0x18:
                fdc.writePort(p & 3, value);
                break;
            case 0x20:
                switch (p) {
                    case 0x20:
                        keyboardIRQ.masked = (value & 1) != 0;
                        break;
                    case 0x21:
                        adcIRQ.masked = (value & 1) != 0;
                        break;
                    case 0x23:
                        fdc.driveSelect(value);
                        break;
                    case 0x24:
                        memory.toggleROM();
                        break;
                    case 0x25:
                        fireIRQ.masked = (value & 1) != 0;
                        break;
                }
                break;
            case 0x28:
                ctc.write(p & 3, value, 0);
                break;
            case 0x30:
                switch (p & 3) {
                    case 0:
                        pio.writeDataA(value);
                        break;
                    case 1:
                        pio.writeControlA(value);
                        break;
                    case 2:
                        pio.writeDataB(value);
                        break;
                    case 3:
                        pio.writeControlB(value);
                        break;
                }
                break;
            case 0x38:
                adcPending = convertADC(value);
                adcIRQ.request = false;
                adcDelay = 160;
                break;
            default:
                break;
        }
        updateInterrupts();
    }

    private int convertADC(int mux) {
        mux &= 15;
        if ((mux & 4) == 0) {
            int plus = (mux & 2) != 0 ? 2 : 0, minus = plus + 1;
            if ((mux & 1) != 0) {
                int t = plus;
                plus = minus;
                minus = t;
            }
            return Math.max(0, keyboard.axis(plus) - keyboard.axis(minus));
        }
        int ch = mux & 3;
        return (mux & 8) == 0
                ? keyboard.axis(ch)
                : Math.max(0, keyboard.axis(ch) - keyboard.axis(3));
    }
    /** Schedule the real Ctrl-Break sequence on emulated time, without patching MOS. */
    public void bootDisk() {
        keyboard.key(KeyEvent.VK_CONTROL, true);
        keyboard.key(KeyEvent.VK_ALT, true);
        bootKeys = 800000;
        scanKeyboard();
    }

    public String getPrinterText() {
        return printerText.toString();
    }

    public EinsteinSerial getSerialPort() {
        return serial;
    }

    public void keyPressed(KeyEvent e) {
        keyboard.key(e.getKeyCode(), true);
        scanKeyboard();
    }

    public void keyReleased(KeyEvent e) {
        keyboard.key(e.getKeyCode(), false);
    }

    public void displayLostFocus() {
        keyboard.clear();
    }

    public void setDisplay(Display d) {
        super.setDisplay(d);
        video.setDisplay(d);
    }

    public void setFrameSkip(int v) {
        super.setFrameSkip(v);
        video.setRendering(v == 0);
    }

    public Processor getProcessor() {
        return cpu;
    }

    public EinsteinMemory getMemory() {
        return memory;
    }

    public Disassembler getDisassembler() {
        return disassembler;
    }

    public Dimension getDisplaySize(boolean large) {
        return video.getDisplaySize(large);
    }

    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    public int getBorderColor() {
        return video.borderColor();
    }

    public void setPalette(int index) {}

    public Drive[] getFloppyDrives() {
        return drives;
    }

    public String getScreenText() {
        return video.getScreenText();
    }

    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".rom") || lower.endsWith(".bin")) {
            memory.setExpansionROM(getFile(name));
            return;
        }
        mountDisk(0, name);
    }

    public void mountDisk(int drive, String name) throws Exception {
        if (drive < 0 || drive >= 4) throw new IllegalArgumentException("Drive");
        byte[] data = getFile(name);
        if (data == null || data.length < 256) throw new java.io.IOException("Empty Einstein disk");
        EinsteinDisk disk = new EinsteinDisk(name, data);
        drives[drive].setDisc(Drive.BOTH_HEADS, disk);
        drives[drive].setWriteProtected(!disk.isWritable());
    }

    public void dispose() {
        super.dispose();
        fdc.reset();
        for (Drive d : drives) d.setActive(false);
        psg.getSoundPlayer().dispose();
    }

    private static final class IRQ implements Z80InterruptSource {
        final int vector;
        boolean request, masked = true, accepted;

        IRQ(int v) {
            vector = v;
        }

        void reset() {
            request = accepted = false;
            masked = true;
        }

        public void appendInterruptStatusHTMLTo(StringBuilder b) {
            b.append("Einstein IRQ ").append(vector);
        }

        public boolean isInterruptRequested() {
            return request && !masked && !accepted;
        }

        public boolean isInterruptAccepted() {
            return accepted;
        }

        public int interruptAccept() {
            request = false;
            accepted = true;
            return vector;
        }

        public boolean interruptFinish(int a) {
            if (!accepted) return false;
            accepted = false;
            return true;
        }
    }
}
