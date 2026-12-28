/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Memotech MTX500 (32K) / MTX512 (64K), original ROMs and native tape loader.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.mtx;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.io.IOException;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.system.a5105.Z80CTC;
import jemu.ui.Display;
import jemu.util.diss.*;

/** Memotech MTX500 (32K) / MTX512 (64K), original ROMs and native tape loader. */
public class MTX extends Computer {
    public static final int CLOCK_HZ = 4000000;
    protected final MTXMemory memory = new MTXMemory();
    protected final MTXKeyboard keyboard = new MTXKeyboard();
    protected final Z80CTC ctc = new Z80CTC("MTX CTC");
    protected final MTXSound sound = new MTXSound();
    protected final MTXVideo video = (MTXVideo) addDevice(new MTXVideo(this));
    protected final Z80 cpu =
            new Z80(CLOCK_HZ) {
                protected void interruptNotify() {
                    ctc.interruptAccept();
                    updateInterrupts();
                }

                protected void reti() {
                    super.reti();
                    ctc.interruptFinish(getPC());
                    updateInterrupts();
                }
            };
    private final Disassembler disassembler = new DissZ80();
    private MTXTape tape;
    private long videoClock;
    private int ctcClock, sense = 255, soundLatch, printerData;
    private boolean videoIRQ, printerStrobe;
    private final StringBuilder printer = new StringBuilder();

    public MTX(String name) {
        super(name);
        setBasePath("mtx");
        memory.setRamKB(name.equalsIgnoreCase("MTX500") ? 32 : 64);
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        cpu.addInputDeviceMapping(new DeviceMapping(this, 0, 0));
        cpu.addOutputDeviceMapping(new DeviceMapping(this, 0, 0));
    }

    public void initialise() {
        memory.setROM(
                getRom(romPath + "os.rom", 8192),
                getRom(romPath + "basic.rom", 8192),
                getRom(romPath + "assem.rom", 8192));
        super.initialise();
        setTimer(sound.player);
        sound.player.play();
    }

    public synchronized void reset() {
        boolean resume = isRunning();
        stop();
        sense = 255;
        soundLatch = printerData = 0;
        printerStrobe = false;
        ctcClock = 0;
        videoClock = 0;
        keyboard.clear();
        memory.reset();
        ctc.reset(true);
        sound.reset();
        videoIRQ = false;
        if (tape != null) tape.motor(false);
        super.reset();
        ctc.externalUpdate(0, true);
        if (resume) start();
    }

    public void cycle() {
        videoClock += 10687500L;
        while (videoClock >= 8000000) {
            videoClock -= 8000000;
            video.cycle();
        }
        ctc.tick(1);
        if (++ctcClock == 13) {
            ctcClock = 0;
            ctc.externalUpdate(1, 1);
            ctc.externalUpdate(2, 1);
        }
        if (tape != null && tape.cycle()) ctc.externalUpdate(3, 1);
        sound.cycle();
        updateInterrupts();
    }

    void videoInterrupt(boolean active) {
        if (active != videoIRQ) {
            videoIRQ = active;
            ctc.externalUpdate(0, !active);
            updateInterrupts();
        }
    }

    private void updateInterrupts() {
        if (ctc.isInterruptRequested()) {
            cpu.setInterruptVector(ctc.peekInterruptVector());
            cpu.setInterrupt(1);
        } else cpu.clearInterrupt(1);
    }

    protected void vSync() {
        if (display != null && frameSkip == 0) display.updateImage(false);
        syncProcessor();
    }

    public int readPort(int port) {
        int p = port & 255;
        switch (p) {
            case 0:
                if (!printerStrobe) printer.append((char) printerData);
                printerStrobe = true;
                return 255;
            case 1:
                return video.readVRAM();
            case 2:
                return video.readStatus();
            case 3:
                sound.write(soundLatch);
                return 255;
            case 4:
                printerStrobe = false;
                return 0x0a;
            case 5:
                return keyboard.read(sense) & 255;
            case 6:
                return keyboard.read(sense) >>> 8;
            default:
                if (p >= 8 && p < 12) return ctc.read(p & 3, 0);
                return 255;
        }
    }

    public void writePort(int port, int value) {
        int p = port & 255;
        value &= 255;
        switch (p) {
            case 0:
                memory.select(value);
                break;
            case 1:
                video.writeVRAM(value);
                break;
            case 2:
                video.writeControl(value);
                break;
            case 3:
                break;
            case 4:
                printerData = value;
                break;
            case 5:
                sense = value;
                break;
            case 6:
                soundLatch = value;
                break;
            case 31:
                if (tape != null) {
                    if (value == 0xaa) tape.motor(true);
                    else if (value == 0x55) tape.motor(false);
                }
                break;
            default:
                if (p >= 8 && p < 12) {
                    ctc.write(p & 3, value, 0);
                    updateInterrupts();
                }
        }
    }

    public void keyPressed(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.VK_ENTER
                && e.getKeyLocation() == KeyEvent.KEY_LOCATION_NUMPAD)
            keyboard.key(KeyEvent.VK_F24, true);
        else keyboard.key(e.getKeyCode(), true);
    }

    public void keyReleased(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.VK_ENTER
                && e.getKeyLocation() == KeyEvent.KEY_LOCATION_NUMPAD)
            keyboard.key(KeyEvent.VK_F24, false);
        else keyboard.key(e.getKeyCode(), false);
    }

    public void displayLostFocus() {
        keyboard.clear();
    }

    public void setDisplay(Display d) {
        super.setDisplay(d);
        video.setDisplay(d);
    }

    public void setFrameSkip(int n) {
        super.setFrameSkip(n);
        video.setRendering(n == 0);
    }

    public Processor getProcessor() {
        return cpu;
    }

    public MTXMemory getMemory() {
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

    public void setPalette(int n) {}

    public String getScreenText() {
        return video.text();
    }

    public String getPrinterText() {
        return printer.toString();
    }

    public void rewindTape() {
        if (tape != null) tape.rewind();
    }

    public void ejectTape() {
        tape = null;
    }

    public int getTapePosition() {
        return tape == null ? 0 : tape.position();
    }

    public boolean isTapeRunning() {
        return tape != null && tape.running();
    }

    public void loadFileImpl(int type, String name) throws Exception {
        if (!name.toLowerCase(java.util.Locale.ROOT).endsWith(".mtx"))
            throw new IOException("Select an MTX cassette file");
        tape = new MTXTape(getFile(name));
    }

    public void dispose() {
        super.dispose();
        sound.player.dispose();
    }

    @Override
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return new jemu.core.device.tape.TapeDeck(this, () -> tape != null, "mtx")
                .transport(
                        () -> {
                            if (tape != null) tape.paused = false;
                        },
                        () -> {
                            if (tape != null) tape.paused = true;
                        },
                        this::rewindTape,
                        this::ejectTape)
                .progress(() -> tape == null ? 0 : tape.percent())
                .status(
                        () ->
                                tape == null
                                        ? "No cassette"
                                        : tape.paused
                                                ? "Paused"
                                                : isTapeRunning()
                                                        ? "Playing"
                                                        : "Ready / ROM-controlled motor stopped");
    }
}
