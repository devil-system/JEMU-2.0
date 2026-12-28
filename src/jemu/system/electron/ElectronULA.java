/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Java model of the Acorn Electron Ferranti ULA.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.electron;

import jemu.core.device.Device;

/**
 * Java model of the Acorn Electron Ferranti ULA.
 *
 * <p>Register mirrors and ROM/keyboard selection follow ElectronFpga/src/common/ElectronULA.vhd.
 * The ULA owns the 1024 by 312 16 MHz raster and exposes eight pixel clocks for each nominal 2 MHz
 * CPU cycle, which keeps video, interrupts and the 6502 on the same event model.
 */
public final class ElectronULA extends Device
        implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    public static final int FRAME_EVENT = 1;
    private static final int IRQ_MASK = 1;

    private ElectronMemory memory;
    private ElectronKeyboard keyboard;
    private ElectronVideo video;
    private ElectronSound sound;
    private Runnable irqListener;

    private int isr;
    private int ier;
    private int screenBase;
    private int screenBaseLatch;
    private int dataShift;
    private int counter;
    private int pageEnable;
    private int page;
    private int displayMode;
    private int commsMode;
    private boolean caps;
    private boolean motor;
    private boolean powerOnReset;
    private int soundCounter;
    private int soundDivider;

    // Cassette input is an analogue level at the ULA connector.  The tape
    // device changes this level from the same 16 MHz event stream as video;
    // the ULA then performs the real Electron 1200/2400 Hz pulse decoder.
    private boolean tapeInput;
    private boolean previousTapeInput;
    private int tapeHighCycles;
    private boolean cassetteTone;
    private boolean cassetteData;
    private int cassetteBits;
    private boolean ignoreNextTapePulse;

    private int hCount;
    private int vCount;
    private boolean frameReady;

    public ElectronULA() {
        super("Acorn Electron Ferranti ULA");
        reset();
    }

    public void connect(
            ElectronMemory memory,
            ElectronKeyboard keyboard,
            ElectronVideo video,
            ElectronSound sound,
            Runnable irqListener) {
        this.memory = memory;
        this.keyboard = keyboard;
        this.video = video;
        this.sound = sound;
        this.irqListener = irqListener;
        video.connect(this);
        memory.selectROM(0);
        updateIRQ();
    }

    @Override
    public void reset() {
        isr = 0;
        ier = 0;
        screenBase = 0;
        screenBaseLatch = 0;
        dataShift = 0;
        counter = 0;
        pageEnable = 0;
        page = 0;
        displayMode = 0;
        commsMode = 1; // sound mode after power-on
        caps = false;
        motor = false;
        powerOnReset = true;
        soundCounter = 0;
        soundDivider = 0;
        tapeInput = false;
        previousTapeInput = false;
        tapeHighCycles = 0;
        cassetteTone = false;
        cassetteData = false;
        cassetteBits = 0;
        ignoreNextTapePulse = false;
        hCount = 0;
        vCount = 0;
        frameReady = false;
        if (memory != null) memory.selectROM(0);
        updateIRQ();
    }

    public int read(int address) {
        boardRegisters.transfer(1);
        if ((address & 0xff00) != 0xfe00) {
            return 0xff;
        }
        switch (address & 0x0f) {
            case 0x00:
                int status = 0x80 | isr | (powerOnReset ? 0x02 : 0) | (masterIRQ() ? 0x01 : 0);
                powerOnReset = false;
                updateIRQ();
                return status;
            case 0x04:
                clearISR(0x10); // RDFull is cleared by reading data_shift
                return dataShift;
            default:
                return 0xff;
        }
    }

    public void write(int address, int value) {
        boardRegisters.transfer(-1);
        if ((address & 0xff00) != 0xfe00) {
            return;
        }
        value &= 0xff;
        switch (address & 0x0f) {
            case 0x00:
                ier = value & 0x7c;
                updateIRQ();
                break;
            case 0x02:
                screenBase = (screenBase & ~0x01c0) | ((value & 0xe0) << 1);
                break;
            case 0x03:
                screenBase = (screenBase & 0x01c0) | ((value & 0x3f) << 9);
                break;
            case 0x04:
                dataShift = value;
                clearISR(0x20); // TDEmpty
                break;
            case 0x05:
                if ((value & 0x40) != 0) clearISR(0x40); // high tone
                if ((value & 0x20) != 0) clearISR(0x08); // RTC
                if ((value & 0x10) != 0) clearISR(0x04); // display end
                // VHDL preserves slots 8-11 while one of those is active;
                // this prevents BASIC from accidentally paging itself out.
                if (pageEnable != 0 && page < 4 && (value & 0x08) == 0) {
                    break;
                }
                pageEnable = (value >> 3) & 1;
                page = value & 7;
                if (memory != null) memory.selectROM((pageEnable << 3) | page);
                break;
            case 0x06:
                counter = value;
                break;
            case 0x07:
                caps = (value & 0x80) != 0;
                motor = (value & 0x40) != 0;
                displayMode = (value >> 3) & 7;
                if (displayMode == 7) displayMode = 4;
                commsMode = (value >> 1) & 3;
                soundCounter = counter;
                if (commsMode != 1) {
                    // FE07 selects cassette input/output as well as sound.
                    // Those modes must not continue replaying the last tone.
                    soundDivider = 0;
                    if (sound != null) sound.setSignal(0);
                }
                if (commsMode == 2) setISR(0x10); // Electron tape-mode quirk
                break;
            default:
                if ((address & 0x0f) >= 8) {
                    video.setPalette(address & 7, value, vCount);
                }
                break;
        }
    }

    public boolean isKeyboardWindow(int address) {
        return (address & 0xffff) >= 0x8000
                && (address & 0xffff) < 0xc000
                && pageEnable != 0
                && page < 2;
    }

    public int readKeyboard(int address) {
        return keyboard.readColumns(address & 0x3fff) ^ 0x0f;
    }

    public int getDisplayMode() {
        return displayMode;
    }

    public int getScreenBase() {
        return screenBaseLatch & 0x7fc0;
    }

    int getRasterV() {
        return vCount;
    }

    public int getRomLatch() {
        return (pageEnable << 3) | page;
    }

    public boolean isCapsLock() {
        return caps;
    }

    public boolean isMotorOn() {
        return motor;
    }

    public boolean isTapeInputEnabled() {
        return commsMode == 0;
    }

    /** Set the cassette input level for the next ULA event ticks. */
    public void setTapeInput(boolean level) {
        tapeInput = level;
    }

    /**
     * The standard Electron runs RAM and FCxx-FExx I/O at 1 MHz while its 6502 bus is clocked at 2
     * MHz. Sideways ROM remains on the 2 MHz path; slots 8/9 are the exception because they expose
     * the keyboard matrix.
     */
    public boolean needsBusWait(int address) {
        address &= 0xffff;
        if (address < 0x8000) return true;
        if (address >= 0xfc00 && address < 0xff00) return true;
        return pageEnable != 0
                && address >= 0x8000
                && address < 0xc000
                && (getRomLatch() == 8 || getRomLatch() == 9);
    }

    public int getISR() {
        return isr;
    }

    public int getIER() {
        return ier;
    }

    public boolean isIRQ() {
        return masterIRQ();
    }

    /** Advance the ULA by 16 MHz pixel clocks. */
    public void tick(int pixelClocks) {
        if (video == null) return;
        for (int i = 0; i < pixelClocks; i++) {
            video.tick(hCount, vCount);
            tickTapeInput();
            tickSound();
            hCount++;
            // The display-end and RTC lines are generated at the leading
            // edge of HSYNC, not at the following line boundary.
            if (hCount == 768 && vCount == (displayMode == 3 || displayMode == 6 ? 249 : 255)) {
                setISR(0x04); // display end
            }
            if (hCount >= ElectronVideo.H_TOTAL) {
                hCount = 0;
                vCount++;
                if (vCount == 99) setISR(0x08); // real-time clock
                if (vCount >= ElectronVideo.V_TOTAL) {
                    // FE02/FE03 are sampled by the video counter only at the
                    // start of the next field.
                    screenBaseLatch = screenBase;
                    vCount = 0;
                    frameReady = true;
                }
            }
        }
    }

    private void tickTapeInput() {
        if (commsMode != 0 || !motor) {
            previousTapeInput = tapeInput;
            tapeHighCycles = 0;
            cassetteTone = false;
            cassetteData = false;
            cassetteBits = 0;
            ignoreNextTapePulse = false;
            return;
        }

        if (tapeInput) {
            if (tapeHighCycles < 20000000) tapeHighCycles++;
        } else if (previousTapeInput && tapeHighCycles > 500) {
            receiveTapePulse(tapeHighCycles);
            tapeHighCycles = 0;
        } else {
            tapeHighCycles = 0;
        }
        previousTapeInput = tapeInput;
    }

    /** Decode one falling-edge pulse using the thresholds of ElectronULA.vhd. */
    private void receiveTapePulse(int highCycles) {
        if (!cassetteData && !cassetteTone && highCycles <= 5000) {
            cassetteTone = true;
            cassetteBits = 0;
            setISR(0x40); // high-tone interrupt
        } else if (!cassetteData && cassetteTone && highCycles > 5000) {
            cassetteData = true; // long start bit
            cassetteTone = false;
            cassetteBits = 0;
        } else if (cassetteData && ignoreNextTapePulse) {
            ignoreNextTapePulse = false;
        } else if (cassetteData && cassetteBits < 9) {
            if (cassetteBits < 8) {
                int bit = highCycles > 5000 ? 0 : 1;
                dataShift = (dataShift >>> 1) | (bit << 7);
                if (cassetteBits == 7) setISR(0x10); // receive data full
            }
            ignoreNextTapePulse = highCycles <= 5000;
            cassetteBits++;
        } else if (cassetteData && cassetteBits == 9) {
            if (highCycles > 5000) {
                cassetteBits = 0; // next long pulse is another start bit
            } else {
                cassetteData = false;
                cassetteTone = true;
                cassetteBits = 0;
                setISR(0x40);
            }
        }
    }

    private void tickSound() {
        // Only communications mode 01 is the ULA speaker.  In cassette input
        // and output modes the previous tone must be silenced rather than
        // allowed to run forever in the background.
        if (commsMode != 1) return;

        // The FPGA reference clocks the ULA sound divider from 16 MHz.  Its
        // counter is an 8-bit value followed by eight zero bits.
        int period = 256 * Math.max(1, soundCounter + 1);
        if (++soundDivider >= period) {
            soundDivider -= period;
            if (sound != null) sound.setSignal(sound.getSignal() ^ 1);
        }
    }

    public boolean consumeFrameReady() {
        boolean result = frameReady;
        frameReady = false;
        return result;
    }

    private void setISR(int mask) {
        int old = isr;
        isr |= mask;
        if (old != isr) updateIRQ();
    }

    private void clearISR(int mask) {
        int old = isr;
        isr &= ~mask;
        if (old != isr) updateIRQ();
    }

    private boolean masterIRQ() {
        return (isr & ier & 0x7c) != 0;
    }

    private void updateIRQ() {
        if (irqListener != null) {
            if (masterIRQ()) irqListener.run();
            else irqListener.run();
        }
    }

    public int getIRQMask() {
        return IRQ_MASK;
    }
}
