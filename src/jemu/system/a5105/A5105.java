/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Robotron BIC A5105: JEMU CPU/FDC/AY, reference-derived U82720/VIS/CTC/PIO.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a5105;

import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.memory.Memory;
import jemu.core.device.sound.*;
import jemu.core.device.storage.floppy.*;
import jemu.system.cpc.CPCDiscImage;
import jemu.ui.Display;
import jemu.util.diss.*;
/** Robotron BIC A5105: JEMU CPU/FDC/AY, reference-derived U82720/VIS/CTC/PIO. */
public class A5105 extends Computer {
    public static final int CLOCK_HZ = 3750000;
    private final A5105Memory mem = new A5105Memory();
    private final A5105Keyboard keyboard = new A5105Keyboard();
    private final Z80CTC ctc = new Z80CTC("A5105 CTC 80"), diskCtc = new Z80CTC("A5105 CTC 50");
    private final Z80PIO pio = new Z80PIO("A5105 PIO");
    private final Z80PIO mousePio = new Z80PIO("A5105 X7 mouse PIO 60");
    private final MSXMouseProtocol mouseProtocol = new MSXMouseProtocol();
    private final A5105Mouse mouse = new A5105Mouse(mouseProtocol);
    private final Z80InterruptSource[] sources = {ctc, pio, diskCtc, mousePio};
    private Z80InterruptSource pending;
    private GDC82720 gdc;
    private VIS vis;
    private final AY_3_8910 psg = new AY_3_8910();
    private final UPD765A fdc = new UPD765A(4);
    private final Drive[] drives = {new Drive(2), new Drive(2)};
    private final Z80 z80 =
            new Z80(CLOCK_HZ) {
                @Override
                protected int fetchOpCode() {
                    int op = super.fetchOpCode();
                    cycle();
                    return op;
                }

                @Override
                protected void interruptNotify() {
                    if (pending != null) pending.interruptAccept();
                    updateInterrupts();
                }

                @Override
                protected void reti() {
                    super.reti();
                    for (Z80InterruptSource s : sources) if (s.interruptFinish(getPC())) break;
                    updateInterrupts();
                }
            };
    private int frameClock, clocks, audioClock, audioAdd, outAA = 255;
    private boolean fdcReset, joyEnabled, joy1;
    private int joy0, joyOther;
    private final Disassembler diss = new DissZ80();
    private BufferedImage frame = new BufferedImage(640, 500, BufferedImage.TYPE_INT_RGB);

    public A5105(String name) {
        super(name);
        setBasePath("a5105");
        mem.setROMs(getRom(romPath + "k1505_0000.bin"), getRom(romPath + "k5651_4000.bin"));
        z80.setMemoryDevice(mem);
        z80.setCycleDevice(this);
        z80.addInputDeviceMapping(new DeviceMapping(this, 0, 0));
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0, 0));
        for (int i = 0; i < drives.length; i++) fdc.setDrive(i, drives[i]);
        ctc.setTimerConnection(0, 2);
        ctc.setTimerConnection(2, 3);
        psg.setClockSpeed(CLOCK_HZ / 2);
        audioAdd = psg.getSoundPlayer().getClockAdder(0x40000000, CLOCK_HZ);
        reset();
    }

    @Override
    public void initialise() {
        setTimer(psg.getSoundPlayer());
        super.initialise();
        psg.getSoundPlayer().play();
    }

    @Override
    public synchronized void reset() {
        // The UI invokes reset while the CPU may still be inside a peripheral cycle.
        // Stop it before replacing the GDC or resetting the FDC event counters.
        boolean resume = isRunning();
        stop();
        frameClock = clocks = audioClock = 0;
        outAA = 255;
        fdcReset = joyEnabled = joy1 = false;
        joy0 = joyOther = 0;
        keyboard.clear();
        mouse.reset();
        mouseProtocol.reset();
        mousePio.reset(true);
        mem.reset();
        ctc.reset(true);
        diskCtc.reset(true);
        pio.reset(true);
        fdc.reset();
        for (Drive drive : drives) {
            drive.setActive(false);
            drive.resetSector();
        }
        psg.reset();
        pending = null;
        gdc = new GDC82720();
        vis = new VIS(gdc);
        vis.setFixedScreenSize(true);
        vis.createColors(1f);
        gdc.setVRAM(vis);
        gdc.setGDCListener(vis);
        gdc.setClockKHz(CLOCK_HZ / 1000);
        z80.reset();
        psg.getSoundPlayer().resync();
        render();
        if (display != null) display.updateImage(false);
        if (timer != null) {
            startCycles = z80.getCycles();
            startTime = timer.getCount();
        }
        if (resume) start();
    }

    @Override
    public void cycle() {
        clocks++;
        gdc.processTStates(1);
        ctc.tick(1);
        diskCtc.tick(1);
        if ((clocks & 3) == 0) fdc.cycle();
        if ((clocks & 1) == 0) psg.cycle();
        audioClock += audioAdd;
        if (audioClock >= 0x40000000) {
            audioClock -= 0x40000000;
            psg.writeAudio();
        }
        updateInterrupts();
        if (++frameClock >= CLOCK_HZ / 50) {
            frameClock = 0;
            render();
            vSync();
        }
    }

    private void updateInterrupts() {
        pending = null;
        for (Z80InterruptSource s : sources) {
            if (s.isInterruptRequested()) {
                pending = s;
                break;
            }
            if (s.isInterruptAccepted()) break;
        }
        if (pending == null) z80.clearInterrupt(1);
        else {
            z80.setInterruptVector(
                    pending instanceof Z80CTC
                            ? ((Z80CTC) pending).peekInterruptVector()
                            : ((Z80PIO) pending).peekInterruptVector());
            z80.setInterrupt(1);
        }
    }

    public void render() {
        Graphics2D g = frame.createGraphics();
        g.setColor(new Color(getBorderColor()));
        g.fillRect(0, 0, 640, 500);
        vis.paintScreen(g, 0, 0, 1);
        g.dispose();
        if (display != null) {
            int[] p = display.getPixels();
            if (p != null && p.length >= 640 * 500) frame.getRGB(0, 0, 640, 500, p, 0, 640);
        }
    }

    public BufferedImage getFrame() {
        return frame;
    }

    public String getScreenText() {
        StringBuilder b = new StringBuilder();
        for (int y = 0; y < gdc.getCharRowCount(); y++) {
            for (int x = 0; x < gdc.getCharColCount(); x++) {
                int c = gdc.getScreenChar(x, y);
                b.append(c >= 32 && c < 127 ? (char) c : ' ');
            }
            b.append('\n');
        }
        return b.toString();
    }

    public void vSync() {
        if (display != null && frameSkip == 0) display.updateImage(false);
        syncProcessor();
    }

    @Override
    public int readPort(int port) {
        int p = port & 255;
        if (p >= 0x60 && p <= 0x63) return readMousePort(p);
        if (p >= 0x40 && p <= 0x47) return fdc.readPort(p & 1);
        if (p >= 0x50 && p <= 0x53) return diskCtc.read(p & 3, 0);
        if (p >= 0x80 && p <= 0x83) return ctc.read(p & 3, 0);
        switch (p) {
            case 0x90:
                return pio.readDataA();
            case 0x91:
                pio.putInValuePortB(0, 0x10);
                return pio.readDataB();
            case 0x98:
                return gdc.readStatus();
            case 0x99:
                return gdc.readData();
            case 0x9c:
                return vis.readFontByte();
            case 0xa1:
                int r = psg.getSelectedRegister();
                return r == 7 ? (~psg.getRegister(r) & 63) : psg.readRegister();
            case 0xa8:
                return mem.getSlots();
            case 0xa9:
                if (joyEnabled)
                    return (~((joy1 ? joy0 : joyOther) & 15 | (joy0 & 48) | ((joyOther & 48) << 2)))
                            & 255;
                return keyboard.read(outAA & 15);
            case 0xaa:
                return outAA | 15;
            default:
                if (p >= 0xfc) return mem.readMapper(p & 3);
                return 255;
        }
    }

    @Override
    public void writePort(int port, int value) {
        value &= 255;
        int p = port & 255;
        if (p >= 0x60 && p <= 0x63) {
            writeMousePort(p, value);
            return;
        }
        if (p >= 0x40 && p <= 0x47) {
            fdc.writePort(1, value);
            return;
        }
        if (p >= 0x48 && p <= 0x4f) {
            if ((value & 16) != 0) fdc.terminalCount();
            boolean b = (value & 32) != 0;
            if (b && !fdcReset) fdc.reset();
            fdcReset = b;
            return;
        }
        if (p >= 0x50 && p <= 0x53) {
            diskCtc.write(p & 3, value, 0);
            return;
        }
        if (p >= 0x80 && p <= 0x83) {
            ctc.write(p & 3, value, 0);
            return;
        }
        switch (p) {
            case 0x90:
                pio.writeDataA(value);
                break;
            case 0x91:
                pio.writeDataB(value);
                updateJoy();
                break;
            case 0x92:
                pio.writeControlA(value);
                break;
            case 0x93:
                pio.writeControlB(value);
                updateJoy();
                break;
            case 0x98:
                gdc.writeArg(value);
                break;
            case 0x99:
                gdc.writeCmd(value);
                break;
            case 0x9c:
                vis.writeFontByte(value);
                break;
            case 0x9d:
                vis.writeMode(value);
                break;
            case 0x9e:
                vis.writeFontAddr(value);
                break;
            case 0xa0:
                psg.setSelectedRegister(value);
                break;
            case 0xa1:
                psg.setRegister(
                        psg.getSelectedRegister(),
                        psg.getSelectedRegister() == 7 ? (~value & 63) : value);
                break;
            case 0xa8:
                mem.setSlots(value);
                break;
            case 0xaa:
                outAA = value;
                break;
            default:
                if (p >= 0xfc) mem.writeMapper(p & 3, value);
        }
    }

    private int readMousePort(int port) {
        if (!mouseProtocol.isEnabled()) return 255;
        mousePio.putInValuePortA(mouseProtocol.read(), 0x3f);
        return (port & 3) == 0
                ? mousePio.readDataA()
                : (port & 3) == 1 ? mousePio.readDataB() : 255;
    }

    private void writeMousePort(int port, int value) {
        if (!mouseProtocol.isEnabled()) return;
        switch (port & 3) {
            case 0:
                mousePio.writeDataA(value);
                if (mousePio.getModePortA() == Z80PIO.Mode.BIT_INOUT)
                    mouseProtocol.write(mousePio.fetchOutValuePortA(255), z80.getCycles());
                mousePio.putInValuePortA(mouseProtocol.read(), 0x3f);
                break;
            case 1:
                mousePio.writeDataB(value);
                break;
            case 2:
                mousePio.writeControlA(value);
                break;
            case 3:
                mousePio.writeControlB(value);
                break;
        }
    }

    public boolean isMouseEnabled() {
        return mouseProtocol.isEnabled();
    }

    public void setMouseEnabled(boolean enabled) {
        mouse.reset();
        mouseProtocol.setEnabled(enabled);
        mousePio.reset(true);
    }

    public void hostMouseMove(int dx, int dy) {
        mouseProtocol.move(dx, dy);
    }

    public void hostMouseButton(int button, boolean down) {
        mouseProtocol.button(button == 1 ? 0 : button == 3 ? 2 : -1, !down);
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        mouse.setDisplay(value);
    }

    private void updateJoy() {
        int b = pio.fetchOutValuePortB(255);
        joyEnabled = (b & 64) == 0;
        joy1 = (b & 32) == 0;
    }

    public void setMapperSizeKB(int kb) {
        mem.setMapperSizeKB(kb);
    }

    public int getMapperSizeKB() {
        return mem.getMapperSizeKB();
    }

    private int joyKey(int k) {
        switch (k) {
            case KeyEvent.VK_NUMPAD8:
                return 1;
            case KeyEvent.VK_NUMPAD2:
                return 2;
            case KeyEvent.VK_NUMPAD6:
                return 4;
            case KeyEvent.VK_NUMPAD4:
                return 8;
            case KeyEvent.VK_NUMPAD0:
                return 32;
            case KeyEvent.VK_DECIMAL:
                return 16;
            default:
                return 0;
        }
    }

    @Override
    public void keyPressed(KeyEvent e) {
        keyboard.press(e);
        joy0 |= joyKey(e.getKeyCode());
    }

    @Override
    public void keyReleased(KeyEvent e) {
        keyboard.release(e);
        joy0 &= ~joyKey(e.getKeyCode());
    }

    @Override
    public void displayLostFocus() {
        keyboard.clear();
        joy0 = joyOther = 0;
        mouse.focusLost(null);
    }

    @Override
    public Processor getProcessor() {
        return z80;
    }

    @Override
    public Memory getMemory() {
        return mem;
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return new Dimension(640, 500);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return Display.SCALE_1;
    }

    @Override
    public void setPalette(int index) {
        vis.createColors(1f);
    }

    @Override
    public int getBorderColor() {
        return vis == null ? 0 : vis.getColor(vis.getBorderColorIndex()).getRGB();
    }

    @Override
    public Disassembler getDisassembler() {
        return diss;
    }

    @Override
    public Drive[] getFloppyDrives() {
        return drives;
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] bytes = getFile(name);
        if (bytes == null || bytes.length < 256)
            throw new java.io.IOException("Empty A5105 disk image");
        CPCDiscImage disk = new CPCDiscImage(name, A5105Disks.decode(name, bytes));
        boolean resume = isRunning();
        stop();
        try {
            drives[0].setDisc(Drive.BOTH_HEADS, disk);
            fdc.diskChanged(0);
        } finally {
            if (resume) start();
        }
    }

    @Override
    public void dispose() {
        mouse.dispose();
        super.dispose();
        fdc.reset();
        for (Drive drive : drives) drive.setActive(false);
        psg.getSoundPlayer().dispose();
    }
}
