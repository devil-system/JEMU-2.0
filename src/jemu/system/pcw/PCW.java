/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Amstrad PCW 8256/8512/9512 (Joyce) system.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import jemu.core.cpu.Processor;
import jemu.core.cpu.Z80;
import jemu.core.device.Computer;
import jemu.core.device.DeviceMapping;
import jemu.core.device.memory.Memory;
import jemu.system.cpc.CPCDiscImage;
import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.storage.floppy.UPD765A;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.sound.SoundUtil;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.DissZ80;

/**
 * Amstrad PCW 8256/8512/9512 (Joyce) system.
 *
 * <p>The PCW has no ordinary Z80 boot ROM: its printer controller supplies a short bootstrap
 * program which reads the first disk sector to F000 and enters it at F010. The supplied
 * 40027/40026/40103 dumps are therefore kept as peripheral ROMs, while PCWBoot models the
 * controller's power-on transfer. This is also how the original MAME driver represents the
 * machine's boot path.
 */
public final class PCW extends Computer {
    public static final int CLOCK_HZ = 3400000;
    private static final int CYCLES_PER_FRAME = CLOCK_HZ / 50;
    private static final int CYCLES_PER_300HZ = CLOCK_HZ / 300;
    /* On real hardware bit 6 of the F4/F8 status ports is the live level of
     * the vertical-blank interval, not a latch (see MAME's pcw driver and
     * Jacob Nevins' PCW hardware notes).  A PAL PCW frame is 312 raster lines
     * of which 256 are active display; the remaining ~56 lines form vblank. */
    private static final int VBLANK_CYCLES = CYCLES_PER_FRAME * 56 / 312;
    private static final int INTERRUPT_MASK = 1;
    private static final int AUDIO_TEST = 0x40000000;

    /** Clears a held device request at the Z80 acknowledge edge. */
    private final class PCWZ80 extends Z80 {
        PCWZ80() {
            super(CLOCK_HZ);
        }

        @Override
        public void step() {
            // An FDC NMI is edge-triggered. Queue it until the current Z80
            // instruction has completed; otherwise a byte request raised from
            // inside PCW.cycle() could nest another NMI in the handler.
            if (fdcNmiPending) {
                fdcNmiPending = false;
                nmi();
            }
            super.step();
        }

        @Override
        protected void interruptNotify() {
            clearInterrupt(INTERRUPT_MASK);
        }
    }

    private final boolean model9512;
    private final boolean model8512;
    private final PCWMemory memory;
    private final PCWVideo video;
    private final PCWKeyboard keyboard = new PCWKeyboard();
    /* The real PCW has no AY/PSG; F8 commands 0Bh/0Ch control its beeper. */
    private final SoundPlayer beeper = SoundUtil.getSoundPlayer(false);
    private volatile PCWDkSound dkSound;
    private final boolean[] joystickKeyDown = new boolean[10];
    private final boolean[] keypadKeyDown = new boolean[10];
    private final Z80 z80 = new PCWZ80();
    private final UPD765A fdc = new UPD765A(4);
    private final PCWDaisyController daisy;
    private final PCWPrinterController printer = new PCWPrinterController();
    private final PCWMouse mouse = new PCWMouse();
    private final Disassembler disassembler = new DissZ80();
    private final Drive[] drives;

    private boolean daisyInterruptPending;

    private int clock;
    private int audioCount;
    private int audioAdd;
    private boolean beeperOn;
    private int timer300;
    private int interruptCounter;
    private int fdcInterruptMode;
    private boolean fdcNmiPending;
    private boolean fdcNmiHeld;
    private int lastFdcStatus;
    private boolean fdcInterruptLatched;
    private boolean fdcMotor;
    private boolean readOnlyMedia;
    private boolean driveDoubleStep;
    private int traceBytes;
    private byte[] keyboardRom;
    private byte[] printerRom;
    private byte[] daisywheelRom;

    public PCW(String name) {
        super(name);
        String modelName = name == null ? "" : name.toUpperCase();
        model9512 = modelName.indexOf("9512") >= 0;
        model8512 = modelName.indexOf("8512") >= 0;
        int ram = 256;
        if (model8512 || model9512) {
            ram = 512;
        }
        memory = new PCWMemory(ram);
        video = new PCWVideo(memory);
        video.setPlusEnabled(jemu.ui.Settings.getBoolean("EXTRAS_PCW_PLUS", false));
        setDkSoundEnabled(jemu.ui.Settings.getBoolean("EXTRAS_PCW_DKSOUND", false));
        // The 8256 and 8512 have the original single-sided 3-inch drive
        // (180K).  The 9512 drive is double-sided (720K total).  Optional
        // additional drives are not part of this machine profile.
        drives = new Drive[1];
        drives[0] =
                new Drive(model9512 ? 2 : 1) {
                    @Override
                    public boolean isReady() {
                        return fdcMotor && super.isReady();
                    }

                    @Override
                    public boolean isWriteProtected() {
                        return readOnlyMedia || super.isWriteProtected();
                    }

                    @Override
                    public boolean step(int direction) {
                        /* The 9512 mechanism is an 80-track drive. A 40-track
                         * 8256/CF2 disk is double-stepped: one FDC cylinder
                         * advances the physical head by two tracks. */
                        boolean atTrackZero = super.step(direction);
                        if (driveDoubleStep) {
                            atTrackZero = super.step(direction);
                        }
                        return atTrackZero;
                    }
                };
        fdc.setDrive(0, drives[0]);
        audioAdd = beeper.getClockAdder(AUDIO_TEST, CLOCK_HZ);
        daisy =
                model9512
                        ? new PCWDaisyController(
                                new PCWDaisyController.InterruptSink() {
                                    @Override
                                    public void setDaisyInterrupt(boolean asserted) {
                                        daisyInterruptPending = asserted;
                                        if (asserted) {
                                            z80.setInterrupt(INTERRUPT_MASK);
                                        } else if (!fdcInterruptLatched) {
                                            z80.clearInterrupt(INTERRUPT_MASK);
                                        }
                                    }
                                })
                        : null;

        // Keep the two models' ROM and bundled-file namespaces separate.
        if (model9512) {
            setBasePath("pcw9512");
        } else {
            setBasePath("pcw");
        }
        z80.setMemoryDevice(memory);
        z80.addInputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));
        z80.setCycleDevice(this);
        fdc.setInterruptDevice(this, INTERRUPT_MASK);
    }

    @Override
    public void initialise() {
        keyboardRom = getRom(romPath + "40027.ic801");
        if (model9512) {
            // The 9512 has the daisywheel controller ROM instead of the
            // dot-matrix printer controller ROM used by the 8256.
            printerRom = null;
            daisywheelRom = getRom(romPath + "40103.ic109");
        } else {
            printerRom = getRom(romPath + "40026.ic701");
            daisywheelRom = null;
        }
        video.set9512(model8512, model9512);
        setTimer(beeper);
        super.initialise();
        beeper.play();
    }

    @Override
    public void reset() {
        clock = 0;
        audioCount = 0;
        beeperOn = false;
        if (dkSound != null) {
            dkSound.reset();
        }
        beeper.resync();
        timer300 = 0;
        interruptCounter = 0;
        // The printer-controller bootstrap enables the ordinary maskable
        // FDC interrupt before handing control to the disk boot sector.
        fdcInterruptMode = 2;
        fdcNmiPending = false;
        fdcNmiHeld = false;
        lastFdcStatus = 0x80;
        fdcInterruptLatched = false;
        daisyInterruptPending = false;
        fdcMotor = false;
        printer.reset();
        if (daisy != null) {
            daisy.reset();
            daisy.setLegacyDotMatrixMode(!isDaisyBootDisk());
        }
        memory.reset();
        video.reset();
        fdc.reset();
        keyboard.reset();
        mouse.reset();
        scanKeyboard();
        // Controller bootstrap is copied into bank 0 RAM, not exposed as a
        // permanent ROM. OUT F8,0 later ends the bootstrap phase naturally.
        byte[] ram = memory.getRAM();
        byte[] boot = PCWBoot.imageForModel(isDaisyBootDisk());
        System.arraycopy(boot, 0, ram, 0, boot.length);
        z80.reset();
        z80.setPC(0);
        z80.setSP(0xfff0);
        /* A reset also resets the audio clock used by Computer.syncProcessor.
         * Without this, the next frame can run against the pre-reset audio
         * position and temporarily execute far too quickly. */
        if (timer != null) {
            startCycles = z80.getCycles();
            startTime = timer.getCount();
        }
    }

    @Override
    public void cycle() {
        clock++;
        PCWDkSound sound = dkSound;
        if (sound != null) {
            sound.tick();
        }
        audioCount += audioAdd;
        if (audioCount >= AUDIO_TEST) {
            audioCount -= AUDIO_TEST;
            if (sound != null) {
                sound.writeMixedAudio(beeperOn);
            } else {
                beeper.writeMono(beeperOn ? 0xff : 0x00);
            }
        }
        // UPD765A(4) is clocked once for each group of four Z80 T states,
        // matching the timing contract used by JEMU's CPC FDC.
        if ((clock & 3) == 0) {
            fdc.cycle();
            updateFdcInterrupt();
        }
        timer300++;
        if (timer300 >= CYCLES_PER_300HZ) {
            timer300 -= CYCLES_PER_300HZ;
            keyboard.tick();
            scanKeyboard();
            if (interruptCounter < 0x0f) {
                interruptCounter++;
            }
            // The 300 Hz source is independent of the FDC routing mode.
            z80.setInterrupt(INTERRUPT_MASK);
        }
        // FDC INTRQ is level-held until the first result byte is consumed.
        // Reassert the maskable line after a timer acknowledge if both shared
        // sources happened to be pending at once.
        if (fdcInterruptMode == 2 && fdcInterruptLatched) {
            z80.setInterrupt(INTERRUPT_MASK);
        }
        if (daisyInterruptPending) {
            z80.setInterrupt(INTERRUPT_MASK);
        }
        if (clock >= CYCLES_PER_FRAME) {
            clock -= CYCLES_PER_FRAME;
            scanKeyboard();
            video.frame();
            // clock now counts through the vblank interval that opens each
            // frame; the F4/F8 status ports sample it as bit 6.
            vSync();
        }
    }

    /** Keyboard matrix plus optional Keymouse overlay into bank 3. */
    private void scanKeyboard() {
        keyboard.scanInto(memory);
        mouse.overlayKeyboard(memory);
    }

    public void vSync() {
        if (display != null && frameSkip == 0) {
            display.updateImage(false);
        }
        syncProcessor();
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        video.setDisplay(value);
        mouse.setDisplay(value);
    }

    @Override
    public void setInterrupt(int mask) {
        boolean wasLatched = fdcInterruptLatched;
        fdcInterruptLatched = true;
        if (!wasLatched && fdcInterruptMode == 1 && !fdcNmiHeld) {
            fdcNmiPending = true;
            fdcNmiHeld = true;
        } else if (fdcInterruptMode == 2) {
            z80.setInterrupt(mask);
        }
    }

    @Override
    public void clearInterrupt(int mask) {
        fdcInterruptLatched = false;
        z80.clearInterrupt(mask);
    }

    /**
     * Status byte shared by the F4 and F8 input ports. Bit 6 is the live vertical-blank level, so
     * polling code may read F4 (counter acknowledge) and then still observe flyback on F8 within
     * the same blanking interval.
     */
    private int systemStatus() {
        int status = interruptCounter & 0x0f;
        if (clock < VBLANK_CYCLES) {
            status |= 0x40;
        }
        status |= 0x10; // PAL 50 Hz / 256-line PCW
        if (fdcInterruptLatched) {
            status |= 0x20;
        }
        return status;
    }

    /** Keep a diagnostic copy of the MSR; INTRQ is raised by the FDC itself. */
    private void updateFdcInterrupt() {
        // Do not turn the execution-phase MSR (0xF0) into an interrupt.
        // The real uPD765 asserts INTRQ on seek completion and when the
        // result phase is ready; UPD765A raises those edges explicitly.
        lastFdcStatus = fdc.readPort(0) & 0xff;
    }

    @Override
    public int readPort(int port) {
        int full = port & 0x1ff;
        if (Boolean.getBoolean("pcw.portTrace") && (full & 0xff) >= 0x80) {
            int r = readPortInner(full);
            System.out.printf("PR %03X=%02X pc=%04X%n", full, r, z80.getPC());
            return r;
        }
        return readPortInner(full);
    }

    public boolean isDkSoundEnabled() {
        return dkSound != null;
    }

    public void setDkSoundEnabled(boolean enabled) {
        if (enabled != isDkSoundEnabled()) {
            dkSound = enabled ? new PCWDkSound(beeper) : null;
        }
    }

    public boolean isPcwPlusEnabled() {
        return video.isPlusEnabled();
    }

    public void setPcwPlusEnabled(boolean enabled) {
        video.setPlusEnabled(enabled);
    }

    private int readPortInner(int full) {
        PCWDkSound sound = dkSound;
        if (sound != null && (full & 255) == 0xa9) {
            return sound.readData();
        }
        if (video.handlesPlusPort(full & 255)) {
            return video.readPlusPort(full & 255);
        }
        if (model9512
                && (full == PCWDaisyController.PORT_DATA
                        || full == PCWDaisyController.PORT_COMMAND
                        || full == PCWDaisyController.PORT_STATUS
                        || full == PCWDaisyController.PORT_INTERRUPT_ACK)) {
            return daisy.readPort(full);
        }
        int low = full & 0xff;
        if (mouse.handlesPort(low)) {
            return mouse.read(low);
        }
        if (low < 2) {
            int msr = fdc.readPort(0);
            int result = fdc.readPort(low);
            if (Boolean.getBoolean("pcw.trace") && low == 1 && (msr & 0xa0) == 0xa0) {
                if (traceBytes++ < 16)
                    System.out.printf("DATA %02X pc=%04X%n", result, z80.getPC());
            }
            if (Boolean.getBoolean("pcw.trace") && low == 1 && (msr & 0x20) == 0)
                System.out.printf("FDC result %02X pc=%04X%n", result, z80.getPC());
            return result;
        }
        switch (low) {
            case 0xf4:
                // Reading F4 acknowledges the 300 Hz counter but leaves the
                // flyback and FDC bits as live levels, exactly as on silicon.
                int status = systemStatus();
                interruptCounter = 0;
                return status;
            case 0xf8:
                // Pure status read; clears nothing.
                return systemStatus();
            case 0xfc:
                if (model9512) return 0x00; // 9512 parallel data register
                return printer.readPort(low); // dot-matrix controller error
            case 0xfd:
                if (model9512) return 0xdf; // 9512 parallel ready/status
                return printer.readPort(low); // dot-matrix printer status
            default:
                return 0xff;
        }
    }

    @Override
    public void writePort(int port, int value) {
        int full = port & 0x1ff;
        if (Boolean.getBoolean("pcw.portTrace") && (full & 0xff) >= 0x80) {
            System.out.printf("PW %03X=%02X pc=%04X%n", full, value & 0xff, z80.getPC());
        }
        writePortInner(full, value);
    }

    private void writePortInner(int full, int value) {
        PCWDkSound sound = dkSound;
        int port = full & 255;
        if (sound != null && (port == 0xaa || port == 0xab)) {
            sound.write(port, value);
            return;
        }
        if (video.handlesPlusPort(full & 255)) {
            video.writePlusPort(full & 255, value);
            return;
        }
        if (model9512
                && (full == PCWDaisyController.PORT_DATA
                        || full == PCWDaisyController.PORT_COMMAND
                        || full == PCWDaisyController.PORT_STATUS
                        || full == PCWDaisyController.PORT_INTERRUPT_ACK)) {
            daisy.writePort(full, value);
            return;
        }
        int low = full & 0xff;
        value &= 0xff;
        if (mouse.handlesPort(low)) {
            mouse.write(low, value);
            return;
        }
        if (low < 2) {
            if ((fdc.readPort(0) & 0x10) == 0) traceBytes = 0;
            if (Boolean.getBoolean("pcw.trace") && (fdc.readPort(0) & 0x20) == 0)
                System.out.printf("FDC write %02X pc=%04X%n", value, z80.getPC());
            fdc.writePort(low, value);
            return;
        }
        if (low >= 0xf0 && low <= 0xf3) {
            memory.writeBankRegister(low - 0xf0, value);
            return;
        }
        switch (low) {
            case 0xf4:
                memory.writeBankForce(value);
                return;
            case 0xf5:
                video.setRollerBase(value);
                return;
            case 0xf6:
                video.setScroll(value);
                return;
            case 0xf7:
                video.setDisplayControl(value);
                return;
            case 0xf8:
                writeSystemControl(value);
                return;
            case 0xfc:
            case 0xfd:
                if (!model9512) {
                    printer.writePort(low, value);
                }
                return;
            default:
                return;
        }
    }

    private void writeSystemControl(int value) {
        switch (value) {
            case 0x00:
                // Finish the printer-MCU bootstrap transfer.
                break;
            case 0x01:
                reset();
                break;
            case 0x02:
                fdcInterruptMode = 1; // FDC INTRQ to NMI on real hardware
                if (fdcInterruptLatched) {
                    fdcNmiPending = true;
                }
                break;
            case 0x03:
                fdcNmiPending = false;
                fdcNmiHeld = false;
                fdcInterruptMode = 2; // FDC INTRQ to maskable INT
                if (fdcInterruptLatched) {
                    z80.setInterrupt(INTERRUPT_MASK);
                }
                break;
            case 0x04:
                fdcNmiPending = false;
                fdcNmiHeld = false;
                fdcInterruptMode = 0;
                break;
            case 0x05:
                fdc.terminalCount();
                break;
            case 0x06:
                // Clear the terminal-count strobe; no FDC state change is
                // needed after the one-shot assertion above.
                break;
            case 0x07:
                video.setDisplayEnabled(true);
                break;
            case 0x08:
                video.setDisplayEnabled(false);
                break;
            case 0x09:
                fdcMotor = true;
                break;
            case 0x0a:
                fdcMotor = false;
                break;
            case 0x0b:
                beeperOn = true;
                break;
            case 0x0c:
                beeperOn = false;
                break;
            default:
                break;
        }
    }

    @Override
    public void dispose() {
        printer.dispose();
        super.dispose();
        beeper.dispose();
    }

    @Override
    public void keyPressed(KeyEvent event) {
        int digit = jemu.core.device.keyboard.HostKeypad.digit(event);
        if (digit < 0) {
            keyboard.keyPressed(event);
            return;
        }
        if (joystickKeyDown[digit] || keypadKeyDown[digit]) {
            return;
        }
        int key = KeyEvent.VK_NUMPAD0 + digit;
        PCWDkSound sound = dkSound;
        if (sound != null
                && !jemu.core.device.keyboard.HostKeypad.numLockEnabled(event)
                && sound.setJoystickKey(key, true)) {
            joystickKeyDown[digit] = true;
        } else {
            keyboard.keyPressed(key);
            keypadKeyDown[digit] = true;
        }
    }

    @Override
    public void keyReleased(KeyEvent event) {
        int digit = jemu.core.device.keyboard.HostKeypad.digit(event);
        if (digit < 0) {
            keyboard.keyReleased(event);
            return;
        }
        int key = KeyEvent.VK_NUMPAD0 + digit;
        PCWDkSound sound = dkSound;
        if (joystickKeyDown[digit] && sound != null) {
            sound.setJoystickKey(key, false);
        }
        if (keypadKeyDown[digit]) {
            keyboard.keyReleased(key);
        }
        joystickKeyDown[digit] = keypadKeyDown[digit] = false;
    }

    @Override
    public void displayLostFocus() {
        PCWDkSound sound = dkSound;
        if (sound != null) {
            sound.releaseJoystick();
        }
        java.util.Arrays.fill(joystickKeyDown, false);
        java.util.Arrays.fill(keypadKeyDown, false);
        keyboard.reset();
    }

    /**
     * Select the bootstrap checksum variant from the mounted disk when it is already available.
     * This lets a 9512 boot a dot-matrix 8256 disk.
     */
    private boolean isDaisyBootDisk() {
        // 8256 and 8512 always have the dot-matrix controller. Only the
        // 9512 can select the daisywheel bootstrap from disk metadata.
        if (!model9512) {
            return false;
        }
        if (drives[0].getDisc(Drive.BOTH_HEADS) == null) {
            return true;
        }
        drives[0].setHead(0);
        byte[] bootSector = drives[0].getSector(0, 0, 1, 2);
        if (bootSector == null) {
            return model9512;
        }
        int sum = 0;
        for (byte value : bootSector) {
            sum = (sum + (value & 0xff)) & 0xff;
        }
        if (sum == 0xff) return false;
        if (sum == 0x01) return true;
        return model9512;
    }

    public void mountFloppy(int slot, String path) throws Exception {
        if (slot < 0 || slot >= drives.length || drives[slot] == null)
            throw new java.io.IOException("Floppy not enabled: " + slot);
        if (slot == 0) {
            loadFileImpl(TYPE_DISC_IMAGE, path);
            return;
        }
        byte[] data = getFile(path);
        boolean td = TeleDisk.matches(data);
        if (td) data = TeleDisk.decode(data);
        if (data.length < 256
                || !(new String(data, 0, 8, "US-ASCII").equals("EXTENDED")
                        || new String(data, 0, 8, "US-ASCII").equals("MV - CPC")))
            throw new java.io.IOException("Not a PCW DSK image");
        drives[slot].setDisc(Drive.BOTH_HEADS, new CPCDiscImage(path, data, true, false));
        drives[slot].setWriteProtected(td);
        fdc.diskChanged(slot);
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] data = getFile(name);
        if (data == null || data.length == 0) {
            throw new Exception("Unable to load PCW disk image: " + name);
        }
        boolean teleDisk = TeleDisk.matches(data);
        if (teleDisk) data = TeleDisk.decode(data);
        if (data.length < 256
                || !(new String(data, 0, 8, "US-ASCII").equals("EXTENDED")
                        || new String(data, 0, 8, "US-ASCII").equals("MV - CPC")))
            throw new java.io.IOException("Unsupported PCW disk image (expected DSK or TD0)");
        /* Image tracks are media tracks; the reference PCW emulators present
         * them 1:1 even on the 9512.  Both CP/M and SymbOS address the media
         * cylinders directly (SymbOS e.g. reads cylinder 40 of a 42-track
         * image), so the 80-track mechanism must NOT double-step here: with
         * double-stepping the seek to 2*40 clamps at track 79 and the
         * R/N-only sector match silently serves track 39's data. */
        boolean doubleStepMedia = false;
        driveDoubleStep = doubleStepMedia;
        CPCDiscImage image = new CPCDiscImage(name, data, true, doubleStepMedia);
        readOnlyMedia = teleDisk;
        drives[0].setDisc(Drive.BOTH_HEADS, image);
        if (daisy != null) {
            daisy.setLegacyDotMatrixMode(!isDaisyBootDisk());
        }
        /* If the machine is still in its reset bootstrap, select the
         * checksum variant belonging to this disk. A 40-track CF2 disk from
         * an 8256 uses the dot-matrix checksum even when mounted in a 9512. */
        if (z80.getPC() == 0) {
            memory.writePhysical(0x80, isDaisyBootDisk() ? 0x3d : 0x3c);
        }
        // Media replacement is not a machine reset. Keep RAM, CPU, roller
        // and keyboard state intact while invalidating the FDC's old medium.
        fdc.diskChanged(0);
    }

    @Override
    public Drive[] getFloppyDrives() {
        return drives;
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    @Override
    public Processor getProcessor() {
        return z80;
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return new Dimension(PCWVideo.WIDTH, PCWVideo.HEIGHT);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_1X2 : Display.SCALE_1;
    }

    @Override
    public void setLarge(boolean value) {
        if (display != null) {
            display.setLarge(value);
        }
    }

    @Override
    public void setPalette(int index) {
        // PCW is a fixed monochrome display; phosphor colour is provided by
        // the roller renderer rather than a programmable palette.
    }

    @Override
    public int getBorderColor() {
        return 0x000000;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    /** Accessors are useful to diagnostics and do not expose mutable ROMs. */
    public boolean is9512() {
        return model9512;
    }

    public boolean is8512() {
        return model8512;
    }

    public int getRAMSizeKB() {
        return memory.getAddressSize() / 1024;
    }

    public byte[] getKeyboardRom() {
        return keyboardRom == null ? null : keyboardRom.clone();
    }

    public byte[] getPrinterRom() {
        return printerRom == null ? null : printerRom.clone();
    }

    public byte[] getDaisywheelRom() {
        return daisywheelRom == null ? null : daisywheelRom.clone();
    }

    public PCWDaisyController getDaisyController() {
        return daisy;
    }

    public PCWPrinterController getPrinterController() {
        return printer;
    }
}
