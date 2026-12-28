/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Amstrad CPC/Plus hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import java.awt.*;
import java.awt.event.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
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
 * Title: JEMU Description: The Java Emulation Platform Copyright: Copyright (c) 2002 Company:
 *
 * @author
 * @version 1.0
 */
public class CPC extends Computer {

    // Conversion of CPC BDIR & BC1 values 0..3 to PSG values
    protected static final int[] PSG_VALUES =
            new int[] {
                AY_3_8910.BC2_MASK,
                AY_3_8910.BC2_MASK | AY_3_8910.BC1_MASK,
                AY_3_8910.BC2_MASK | AY_3_8910.BDIR_MASK,
                AY_3_8910.BC2_MASK | AY_3_8910.BDIR_MASK | AY_3_8910.BC1_MASK
            };

    // Port mappings
    protected static final int PSG_PORT_A = -1;
    protected static final int PPI_PORT_B = -2;
    protected static final int PPI_PORT_C = -3;

    protected static final int CYCLES_PER_SECOND = 4000000;
    protected static final int AUDIO_TEST = 0x40000000;

    protected Z80 z80 =
            new CPCZ80(CYCLES_PER_SECOND) {
                @Override
                public void step() {
                    super.step();
                    finishFrameSnapshot();
                }
            };
    protected CPCMemory memory = new CPCMemory(CPCMemory.TYPE_128K);
    protected Basic6845 crtc = (Basic6845) addDevice(new CPC6845(CPC6845.TYPE_1));
    protected GateArray gateArray = (GateArray) addDevice(new GateArray(this));
    protected PPI8255 ppi = (PPI8255) addDevice(new PPI8255());
    protected AY_3_8910 psg = (AY_3_8910) addDevice(new CPCPSG());
    protected UPD765A fdc = (UPD765A) addDevice(new UPD765A(4)); // 4 cycles per call to cycle()
    protected Keyboard keyboard = new Keyboard();
    protected final CPCAutotype autotype = new CPCAutotype(keyboard);

    public void autoType(String text) {
        autotype.type(text);
    }

    public boolean isAutotyping() {
        return autotype.isTyping();
    }

    protected Disassembler disassembler = new DissZ80();
    protected int clock = 0;
    protected int audioAdd = psg.getSoundPlayer().getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND >> 2);
    protected int audioCount = 0;
    protected Drive[] floppies = new Drive[2];
    protected CPCTapeDrive tapeDrive = new CPCTapeDrive(this);
    private int lastMotorBit = -1;
    protected int tapeAudioLevel = 0;

    protected CPCExtensions extensions;

    public CPCExtensions getExtensions() {
        return extensions;
    }

    public int getRAMSizeKB() {
        return memory.getRAMSizeKB();
    }

    public void setRAMSize(int kb) {
        setRAMType(CPCMemory.maskForSizeKB(kb));
        reset();
    }

    public int getDriveCount() {
        return floppies.length;
    }

    public void setDriveCount(int count) {
        if (count < 0 || count > 4) throw new IllegalArgumentException("0..4 drives");
        Drive[] next = new Drive[count];
        for (int i = 0; i < 4; i++) {
            Drive d = i < count ? (i < floppies.length ? floppies[i] : new Drive(2)) : null;
            fdc.setDrive(i, d);
            if (i < count) next[i] = d;
        }
        floppies = next;
        CPC464hasFDC = count > 0;
        if (count > 0) {
            memory.setUpperROM(7, getRom(romPath + "AMSDOS.ROM"));
            gateArray.setMemory(memory.getMemory());
        } else if (romType == 0) {
            memory.setUpperROM(7, null);
            gateArray.setMemory(memory.getMemory());
        }
        reset();
    }

    protected int romType = 0;
    protected boolean CPC464hasFDC = false;

    public CPC(String name) {
        super(name);
        romType = 2;
        if (name.toLowerCase().contains("464")) {
            romType = 0;
            CPC464hasFDC = name.toLowerCase().contains("a");
        }
        if (name.toLowerCase().contains("664")) {
            romType = 1;
        }
        if (name.toLowerCase().contains("6128")) {
            romType = 2;
        }
        ((CPC6845) crtc)
                .setType(
                        name.toLowerCase().contains("crtc0")
                                        || name.toLowerCase().contains("type 0")
                                ? CPC6845.TYPE_0
                                : CPC6845.TYPE_1);
        // Stock 464/664 machines have 64 KiB; only the 6128 has a second
        // 64-KiB bank. Expansion RAM remains available through setRAMType().
        memory.setRAMType(romType == 2 ? CPCMemory.TYPE_128K : CPCMemory.TYPE_64K);
        z80.setMemoryDevice(memory);
        z80.addOutputDeviceMapping(new DeviceMapping(memory, 0x2000, 0x0000)); // ROM Select
        z80.setInterruptDevice(gateArray);

        z80.addOutputDeviceMapping(
                new DeviceMapping(gateArray, 0xc000, 0x4000)); // All GA functions
        z80.setCycleDevice(this);
        crtc.setRegisterSelectMask(0x0300, 0x0000);
        crtc.setRegisterWriteMask(0x0300, 0x0100);
        crtc.setCRTCListener(gateArray);
        z80.addOutputDeviceMapping(new DeviceMapping(crtc, 0x4000, 0x0000));
        z80.addInputDeviceMapping(new DeviceMapping(crtc, 0x4000, 0x0000));
        ppi.setPortMasks(0x0100, 0x0100, 0x0200, 0x0200);
        ppi.setReadDevice(PPI8255.PORT_B, this, PPI_PORT_B);
        ppi.setWriteDevice(PPI8255.PORT_C, this, PPI_PORT_C);
        ppi.setReadDevice(PPI8255.PORT_A, psg, 0);
        ppi.setWriteDevice(PPI8255.PORT_A, psg, 0);
        psg.setReadDevice(AY_3_8910.PORT_A, this, PSG_PORT_A);
        psg.setClockSpeed(CYCLES_PER_SECOND >> 2);
        z80.addOutputDeviceMapping(new DeviceMapping(ppi, 0x0800, 0x0000));
        z80.addInputDeviceMapping(new DeviceMapping(ppi, 0x0800, 0x0000));
        z80.addOutputDeviceMapping(new DeviceMapping(fdc, 0x0580, 0x0100));
        z80.addInputDeviceMapping(new DeviceMapping(fdc, 0x0580, 0x0100));
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0x581, 0x0000));
        floppies = new Drive[romType == 0 && !CPC464hasFDC ? 0 : 1];
        if (floppies.length > 0) fdc.setDrive(0, floppies[0] = new Drive(2));
        extensions = new CPCExtensions(this, (CPCZ80) z80);
        setBasePath("cpc");
    }

    /** Apply explicit ROM-box choices after automatic expansion assignments. */
    public void applySelectedRoms() {
        java.util.Map<String, String> selected = jemu.util.RomOverrides.activeSelection(getName());
        if (selected.isEmpty()) return;
        try {
            String lower = selected.get(jemu.util.RomOverrides.LOWER);
            if (lower != null) memory.setLowerROM(jemu.util.RomOverrides.readSlot(lower));
            for (int slot = 0; slot < 16; slot++) {
                String path = selected.get(jemu.util.RomOverrides.upper(slot));
                if (path != null) memory.setUpperROM(slot, jemu.util.RomOverrides.readSlot(path));
            }
            gateArray.setMemory(memory.getMemory());
        } catch (java.io.IOException error) {
            throw new IllegalStateException(
                    "Selected CPC ROM could not be loaded: " + error.getMessage(), error);
        }
    }

    @Override
    public void initialise() {
        switch (romType) {
            case 0:
                memory.setLowerROM(getRom(romPath + "OS464.ROM"));
                memory.setUpperROM(0, getRom(romPath + "BASIC464.ROM"));
                if (CPC464hasFDC) {
                    memory.setUpperROM(7, getRom(romPath + "AMSDOS.ROM"));
                }
                break;
            case 1:
                memory.setLowerROM(getRom(romPath + "OS664.ROM"));
                memory.setUpperROM(0, getRom(romPath + "BASIC664.ROM"));
                memory.setUpperROM(7, getRom(romPath + "AMSDOS.ROM"));
                break;
            default:
                memory.setLowerROM(getRom(romPath + "CPCLOW.ROM"));
                memory.setUpperROM(0, getRom(romPath + "CPCBASIC.ROM"));
                memory.setUpperROM(7, getRom(romPath + "AMSDOS.ROM"));
        }
        gateArray.setMemory(memory.getMemory());
        setTimer(psg.getSoundPlayer());
        super.initialise();
        psg.getSoundPlayer().play();
        display.setOverlayBackgroundColor(gateArray.palTranslate[gateArray.inkTranslate[4]]);
        display.setOverlayBorderColor(gateArray.palTranslate[gateArray.inkTranslate[0x17]]);
        display.setOverlayTextColor(gateArray.palTranslate[gateArray.inkTranslate[10]]);
    }

    @Override
    public void setPalette(int index) {}

    public volatile boolean isWarp = false;
    private static final long WARP_DISPLAY_NANOS = 20_000_000L;
    private long warpNextDisplay;
    private long warpSpeedNanos, warpSpeedCycles;
    private boolean warpRenderFrame;
    private int warpAudioAdd;
    private volatile double warpSpeedMultiplier = 1.0;

    public double getWarpSpeedMultiplier() {
        return isWarp ? warpSpeedMultiplier : 1.0;
    }

    public void toggleWarp() {
        isWarp = !isWarp;
        if (display != null)
            display.showMessage(40, 10, "WARP MODE " + (isWarp ? "ENABLED" : "DISABLED"));
        // Warp changes host pacing and resampling, never the hardware clocks.
        z80.setCyclesPerSecond(CYCLES_PER_SECOND);
        psg.setClockSpeed(CYCLES_PER_SECOND >> 2);
        audioAdd = psg.getSoundPlayer().getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND >> 2);
        audioCount = 0;
        if (isWarp) {
            warpSpeedMultiplier = 2.0;
            warpAudioAdd = Math.max(1, audioAdd / 2);
            warpSpeedNanos = System.nanoTime();
            warpSpeedCycles = z80.getCycles();
            warpNextDisplay = warpSpeedNanos + WARP_DISPLAY_NANOS;
            warpRenderFrame = frameSkip == 0;
        } else {
            gateArray.setRendering(frameSkip == 0);
            psg.getSoundPlayer().resync();
            psg.getSoundPlayer().getUpdates();
            startTime = timer != null ? timer.getCount() : System.currentTimeMillis();
            startCycles = z80.getCycles();
        }
    }

    @Override
    public void reset() {
        autotype.cancel();
        boolean resume = running;
        stop();
        try {
            clock = 0;
            super.reset();
            // Computer.reset() resets the CPU only. Discard any unfinished
            // FDC command/result before the firmware starts issuing commands.
            fdc.reset();
            memory.reset();
            psg.getSoundPlayer().resync();
            tapeDrive.rewind();
            if (extensions != null) extensions.reset();
        } finally {
            if (resume) start();
        }
    }

    @Override
    public void dispose() {
        extensions.dispose();
        tapeDrive.remove();
        super.dispose();
        psg.getSoundPlayer().dispose();
    }

    @Override
    public void cycle() {
        switch (clock++ & 0x03) {
            case 0:
            case 2:
                z80.setWait(true);
                break;

            case 1:
                z80.setWait(false);
                break;

            default:
                { // case 3
                    z80.setWait(true);
                    gateArray.cycle();
                    extensions.cycle();
                    fdc.cycle();
                    psg.cycle();
                    tapeDrive.cycle();
                    if ((audioCount += isWarp ? warpAudioAdd : audioAdd) >= AUDIO_TEST) {
                        int tapeAudioLevelA = tapeAudioLevel;
                        int tapeAudioLevelB = tapeAudioLevel;
                        if (psg.outA != 0 || psg.outB != 0) {
                            tapeAudioLevelA = 0;
                        }
                        if (psg.outC != 0 || psg.outB != 0) {
                            tapeAudioLevelB = 0;
                        }
                        int expansion = extensions.readAudioSample();
                        long stereo =
                                ((CPCPSG) psg)
                                        .sample16(
                                                expansion,
                                                tapeAudioLevelA << 5,
                                                tapeAudioLevelB << 5,
                                                extensions.speech.readSample());
                        if (isWarp)
                            psg.getSoundPlayer()
                                    .tryWriteStereo16((int) (stereo >> 32), (int) stereo);
                        else psg.getSoundPlayer().writeStereo16((int) (stereo >> 32), (int) stereo);
                        audioCount -= (AUDIO_TEST);
                    }
                }
        }
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        gateArray.setDisplay(value);
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        gateArray.setRendering(isWarp ? warpRenderFrame : value == 0);
    }

    public void vSync() {
        autotype.tick();
        if (isWarp) {
            // Emulated frames and all device cycles still run in full. Only
            // host presentation/pixel stores are limited to useful UI updates.
            if (warpRenderFrame && display != null) {
                display.setStretchToScale(false);
                getBorderColor();
                extensions.render(display, getDisplaySize(true));
                display.updateImage(false);
            }
            long now = System.nanoTime();
            long elapsed = now - warpSpeedNanos;
            if (elapsed >= 100_000_000L) {
                double speed =
                        (z80.getCycles() - warpSpeedCycles)
                                * 1_000_000_000.0
                                / (elapsed * (double) CYCLES_PER_SECOND);
                warpSpeedMultiplier = Math.max(1.0, speed);
                warpAudioAdd = Math.max(1, (int) (audioAdd / warpSpeedMultiplier));
                warpSpeedNanos = now;
                warpSpeedCycles = z80.getCycles();
            }
            warpRenderFrame = now >= warpNextDisplay;
            if (warpRenderFrame) warpNextDisplay = now + WARP_DISPLAY_NANOS;
            gateArray.setRendering(warpRenderFrame);
            return;
        }
        if (frameSkip == 0) {
            display.setStretchToScale(false);
            getBorderColor();
            extensions.render(display, getDisplaySize(true));
            display.updateImage(true);
        }
        if (!isWarp) {
            syncProcessor();
        }
    }

    @Override
    public Memory getMemory() {
        return memory;
    }

    @Override
    public Processor getProcessor() {
        return z80;
    }

    /** Select an optional CPC RAM expansion without changing the machine ROMs. */
    public void setRAMType(long type) {
        memory.setRAMType(type);
        memory.reset();
        gateArray.setMemory(memory.getMemory());
    }

    /** Select the classic CPC CRTC silicon revision (0 = HD6845S, 1 = UM6845R). */
    public void setCRTCType(int type) {
        ((CPC6845) crtc).setType(type);
        crtc.reset();
    }

    public int getCRTCType() {
        return ((CPC6845) crtc).getCRTCType();
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return gateArray.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_1X2 : Display.SCALE_1;
    }

    @Override
    public void setLarge(boolean value) {
        gateArray.setHalfSize(!value);
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    public int readPort(int port) {
        int result;
        switch (port) {
            case PPI_PORT_B:
                // Bit 7 = Tape-Signal (EAR input)
                result = 0x5e | (crtc.isVSync() ? 0x01 : 0) | tapeDrive.getPortBBit();
                if (extensions.dac.isPrinter())
                    result = (result & ~0x40) | (extensions.dac.printer.isBusy() ? 0x40 : 0);
                break;

            case PSG_PORT_A:
                result = keyboard.readSelectedRow();
                break;

            default:
                throw new RuntimeException("Unexpected Port Read: " + Util.hex((short) port));
        }
        return result;
    }

    @Override
    public void writePort(int port, int value) {
        switch (port) {
            case PPI_PORT_C:
                psg.setBDIR_BC2_BC1(PSG_VALUES[value >> 6], ppi.readOutput(PPI8255.PORT_A));
                keyboard.setSelectedRow(value & 0x0f);

                // Tape Motor: Bit 4 – NUR bei Änderung auswerten!
                int motorBit = value & 0x10;
                if (motorBit != lastMotorBit) {
                    lastMotorBit = motorBit;
                    tapeDrive.setMotor(motorBit != 0);
                }
                break;

            default:
                if ((port & 0x0581) == 0) // FDC Motor control
                {
                    System.out.println("Motor " + ((value & 0x01) == 0 ? "off" : "on"));
                } else {
                    throw new RuntimeException(
                            "Unexpected Port Write: "
                                    + Util.hex((short) port)
                                    + " with "
                                    + Util.hex((byte) value));
                }
        }
    }

    boolean altKey = false;
    private final Object frameSnapshotLock = new Object();
    private final byte[][] frameSnapshots = new byte[20][];
    private volatile boolean recordingFrameSnapshots;
    private volatile boolean frameSnapshotPending;
    private int frameSnapshotHead, frameSnapshotCount, frameSnapshotVSyncCount;
    private boolean recordShortcutDown, recordEnterDown;

    public void startFrameSnapshotRecording() {
        synchronized (frameSnapshotLock) {
            java.util.Arrays.fill(frameSnapshots, null);
            frameSnapshotHead = frameSnapshotCount = frameSnapshotVSyncCount = 0;
            frameSnapshotPending = false;
            recordingFrameSnapshots = true;
        }
    }

    /** VSync can occur inside a Z80 instruction: capture just after its end. */
    void requestFrameSnapshot() {
        if (!recordingFrameSnapshots) return;
        synchronized (frameSnapshotLock) {
            if (recordingFrameSnapshots && ++frameSnapshotVSyncCount % 2 == 0)
                frameSnapshotPending = true;
        }
    }

    private void finishFrameSnapshot() {
        if (!frameSnapshotPending) return;
        synchronized (frameSnapshotLock) {
            frameSnapshotPending = false;
            if (!recordingFrameSnapshots) return;
            byte[] snapshot = serializeSnapshot();
            int slot = (frameSnapshotHead + frameSnapshotCount) % frameSnapshots.length;
            frameSnapshots[slot] = snapshot;
            if (frameSnapshotCount == frameSnapshots.length)
                frameSnapshotHead = (frameSnapshotHead + 1) % frameSnapshots.length;
            else frameSnapshotCount++;
        }
    }

    /** Stop and detach the most recent frames in chronological order. */
    byte[][] stopFrameSnapshotRecording() {
        synchronized (frameSnapshotLock) {
            recordingFrameSnapshots = false;
            frameSnapshotPending = false;
            byte[][] result = new byte[frameSnapshotCount][];
            for (int i = 0; i < result.length; i++)
                result[i] = frameSnapshots[(frameSnapshotHead + i) % frameSnapshots.length];
            java.util.Arrays.fill(frameSnapshots, null);
            frameSnapshotHead = frameSnapshotCount = 0;
            return result;
        }
    }

    static byte[] frameSnapshotsZip(byte[][] snapshots) throws java.io.IOException {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(bytes)) {
            for (int i = 0; i < snapshots.length; i++) {
                zip.putNextEntry(
                        new java.util.zip.ZipEntry(
                                String.format(Locale.ROOT, "frame_%02d.sna", i + 1)));
                zip.write(snapshots[i]);
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    protected void saveFrameSnapshotRecording() {
        byte[][] snapshots = stopFrameSnapshotRecording();
        FileDialog dialog = null;
        try {
            if (snapshots.length == 0) {
                JOptionPane.showMessageDialog(
                        display,
                        "No VSync frames recorded yet.",
                        "CPC Frame Snapshots",
                        JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            // Freeze the frames and build the ZIP before displaying the save dialog.
            byte[] zip = frameSnapshotsZip(snapshots);
            Window owner = display == null ? null : SwingUtilities.getWindowAncestor(display);
            dialog =
                    new FileDialog(
                            owner instanceof Frame ? (Frame) owner : null,
                            "Save CPC Frame Snapshots (" + snapshots.length + ")",
                            FileDialog.SAVE);
            dialog.setFile("cpc_frames.zip");
            dialog.setVisible(true);
            String filename = dialog.getFile();
            if (filename == null) return;
            boolean append = !filename.toLowerCase(Locale.ROOT).endsWith(".zip");
            Path target = Paths.get(dialog.getDirectory(), filename + (append ? ".zip" : ""));
            if (append
                    && Files.exists(target)
                    && JOptionPane.showConfirmDialog(
                                    display,
                                    "Replace " + target.getFileName() + "?",
                                    "CPC Frame Snapshots",
                                    JOptionPane.YES_NO_OPTION)
                            != JOptionPane.YES_OPTION) return;
            Files.write(target, zip);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(
                    display,
                    "Frame snapshots could not be saved: " + ex.getMessage(),
                    "CPC Frame Snapshots",
                    JOptionPane.ERROR_MESSAGE);
        } finally {
            if (dialog != null) dialog.dispose();
            recordEnterDown = false;
            if (display != null) display.requestFocusInWindow();
        }
    }

    private boolean snapshotShortcutDown;

    protected void saveCpcSnapshot() {
        FileDialog dialog = null;
        try {
            // The immutable capture must precede creation/display of the native dialog.
            byte[] snapshot = captureSnapshot();
            Window owner = display == null ? null : SwingUtilities.getWindowAncestor(display);
            dialog =
                    new FileDialog(
                            owner instanceof Frame ? (Frame) owner : null,
                            "Save CPC Snapshot",
                            FileDialog.SAVE);
            dialog.setFile("snapshot.sna");
            dialog.setVisible(true);
            String filename = dialog.getFile();
            if (filename == null) return;
            boolean append = !filename.toLowerCase(Locale.ROOT).endsWith(".sna");
            Path target = Paths.get(dialog.getDirectory(), filename + (append ? ".sna" : ""));
            // The native dialog only checks its exact filename, before suffix addition.
            if (append
                    && Files.exists(target)
                    && JOptionPane.showConfirmDialog(
                                    display,
                                    "Replace " + target.getFileName() + "?",
                                    "Save CPC Snapshot",
                                    JOptionPane.YES_NO_OPTION)
                            != JOptionPane.YES_OPTION) return;
            Files.write(target, snapshot);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(
                    display,
                    "Snapshot could not be saved: " + ex.getMessage(),
                    "Save CPC Snapshot",
                    JOptionPane.ERROR_MESSAGE);
        } finally {
            if (dialog != null) dialog.dispose();
            snapshotShortcutDown = false; // Key release may have occurred in the modal dialog.
            if (display != null) display.requestFocusInWindow();
        }
    }

    @Override
    public void keyPressed(KeyEvent e) {
        if (keyboard.handleKeypad(e, true)) {
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_F9 && e.isControlDown()) {
            e.consume();
            if (!recordShortcutDown) {
                recordShortcutDown = true;
                startFrameSnapshotRecording();
                if (display != null)
                    display.showMessage(40, 10, "FRAME SNAPSHOTS: RECORDING - ENTER TO SAVE ZIP");
            }
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_ENTER && (recordingFrameSnapshots || recordEnterDown)) {
            e.consume();
            if (!recordEnterDown) {
                recordEnterDown = true;
                saveFrameSnapshotRecording();
            }
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_F5 && e.isControlDown()) {
            e.consume();
            if (!snapshotShortcutDown) {
                snapshotShortcutDown = true;
                saveCpcSnapshot();
            }
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_W && altKey) {
            e.consume();
            this.toggleWarp();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_CLEAR) {
            altKey = true;
        }
        keyboard.keyPressed(e.getKeyCode());
    }

    @Override
    public void keyReleased(KeyEvent e) {
        if (keyboard.handleKeypad(e, false)) {
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_F9 && recordShortcutDown) {
            recordShortcutDown = false;
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_ENTER && recordEnterDown) {
            recordEnterDown = false;
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_F5 && snapshotShortcutDown) {
            snapshotShortcutDown = false;
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_W && altKey) {
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_CLEAR) {
            altKey = false;
        }
        keyboard.keyReleased(e.getKeyCode());
    }

    protected static final String SNA_HEADER = "MV - SNA";

    protected static final int CRTC_FLAG_VSYNC_ACTIVE = 0x01;
    protected static final int CRTC_FLAG_HSYNC_ACTIVE = 0x02;
    protected static final int CRTC_FLAG_HDISP_ACTIVE = 0x04;
    protected static final int CRTC_FLAG_VDISP_ACTIVE = 0x08;
    protected static final int CRTC_FLAG_HTOT_REACHED = 0x10;
    protected static final int CRTC_FLAG_VTOT_REACHED = 0x20;
    protected static final int CRTC_FLAG_MAXIMUM_RASTER_COUNT_REACHED = 0x40;

    protected static final int SNAPSHOT_ID = 0x0000;
    protected static final int VERSION = 0x0010;

    protected static final int AF = 0x0011;
    protected static final int BC = 0x0013;
    protected static final int DE = 0x0015;
    protected static final int HL = 0x0017;
    protected static final int R = 0x0019;
    protected static final int I = 0x001a;
    protected static final int IFF1 = 0x001b;
    protected static final int IFF2 = 0x001c;
    protected static final int IX = 0x001d;
    protected static final int IY = 0x001f;
    protected static final int SP = 0x0021;
    protected static final int PC = 0x0023;
    protected static final int IM = 0x0025;
    protected static final int AF1 = 0x0026;
    protected static final int BC1 = 0x0028;
    protected static final int DE1 = 0x002a;
    protected static final int HL1 = 0x002c;

    protected static final int GA_PEN = 0x002e;
    protected static final int GA_INKS = 0x002f;
    protected static final int GA_ROM = 0x0040;
    protected static final int GA_RAM = 0x0041;

    protected static final int CRTC_REG = 0x0042;
    protected static final int CRTC_REGS = 0x0043;

    protected static final int UPPER_ROM = 0x0055;

    protected static final int PPI_A = 0x0056;
    protected static final int PPI_B = 0x0057;
    protected static final int PPI_C = 0x0058;
    protected static final int PPI_CONTROL = 0x0059;

    protected static final int PSG_REG = 0x005a;
    protected static final int PSG_REGS = 0x005b;

    protected static final int MEM_SIZE = 0x006b;

    protected static final int CPC_TYPE = 0x006d;

    protected static final int VER_INT_BLOCK = 0x006e;
    protected static final int VER_MODES = 0x006f;

    protected static final int HEADER_SIZE = 0x0100;

    /** Freeze at an instruction boundary and capture before any save dialog opens. */
    public byte[] captureSnapshot() {
        boolean resume = isRunning() || action == RUN;
        stop();
        try {
            return serializeSnapshot();
        } finally {
            if (resume) start();
        }
    }

    /** Called only while stopped or on the emulation thread between instructions. */
    private byte[] serializeSnapshot() {
        byte[][] banks = memory.snapshotRAM();
        int count = 0, highest = 0;
        for (int i = 0; i < banks.length; i++)
            if (banks[i] != null) {
                count++;
                highest = i;
            }
        boolean chunks = highest != count - 1;
        byte[] data = new byte[HEADER_SIZE + count * (65536 + (chunks ? 8 : 0))];
        byte[] id = SNA_HEADER.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        System.arraycopy(id, 0, data, 0, id.length);
        data[VERSION] = (byte) (chunks ? 3 : 2);
        snapshotWord(data, AF, z80.getAF());
        snapshotWord(data, BC, z80.getBC());
        snapshotWord(data, DE, z80.getDE());
        snapshotWord(data, HL, z80.getHL());
        data[R] = (byte) z80.getRegisterValue(14);
        data[I] = (byte) z80.getRegisterValue(12);
        data[IFF1] = (byte) (z80.getIFF1() ? 1 : 0);
        data[IFF2] = (byte) (z80.getIFF2() ? 1 : 0);
        snapshotWord(data, IX, z80.getIX());
        snapshotWord(data, IY, z80.getIY());
        snapshotWord(data, SP, z80.getSP());
        snapshotWord(data, PC, z80.getPC());
        data[IM] = (byte) z80.getIM();
        snapshotWord(data, AF1, z80.getAF1());
        snapshotWord(data, BC1, z80.getBC1());
        snapshotWord(data, DE1, z80.getDE1());
        snapshotWord(data, HL1, z80.getHL1());
        data[GA_PEN] = (byte) gateArray.selInk;
        for (int i = 0; i < 17; i++) data[GA_INKS + i] = (byte) gateArray.hardwareInks[i];
        data[GA_ROM] =
                (byte) (0x80 | gateArray.newMode | (memory.lower ? 0 : 4) | (memory.upper ? 0 : 8));
        data[GA_RAM] = (byte) memory.getRAMBank();
        data[UPPER_ROM] = (byte) memory.upperROM;
        data[CRTC_REG] = (byte) crtc.getSelectedRegister();
        for (int i = 0; i < 18; i++) data[CRTC_REGS + i] = (byte) crtc.getReg(i);
        data[PPI_A] = (byte) ppi.readOutput(PPI8255.PORT_A);
        data[PPI_B] = (byte) ppi.readOutput(PPI8255.PORT_B);
        data[PPI_C] = (byte) ppi.readOutput(PPI8255.PORT_C);
        data[PPI_CONTROL] = (byte) ppi.readOutput(PPI8255.PORT_CONTROL);
        data[PSG_REG] = (byte) psg.getSelectedRegister();
        for (int i = 0; i < 16; i++) data[PSG_REGS + i] = (byte) psg.getRegister(i);
        snapshotWord(data, MEM_SIZE, chunks ? 0 : count * 64);
        data[CPC_TYPE] = (byte) romType;
        if ((memory.getRAMType() & ~255L) != 0) {
            data[0xf0] = (byte) memory.getRAMSegment();
            data[0xf1] = 52;
            data[0xf2] = 77;
            data[0xf3] = 66;
        }
        int offset = HEADER_SIZE;
        for (int i = 0; i < banks.length; i++)
            if (banks[i] != null) {
                if (chunks) {
                    data[offset] = 'M';
                    data[offset + 1] = 'E';
                    data[offset + 2] = 'M';
                    data[offset + 3] = (byte) ('0' + i);
                    data[offset + 6] = 1; // little-endian length: 65536
                    offset += 8;
                }
                System.arraycopy(banks[i], 0, data, offset, 65536);
                offset += 65536;
            }
        return data;
    }

    private static void snapshotWord(byte[] data, int offset, int value) {
        data[offset] = (byte) value;
        data[offset + 1] = (byte) (value >>> 8);
    }

    /** Validate all RAM payloads before modifying the running machine. */
    public void loadSnapshot(byte[] data) throws java.io.IOException {
        if (data.length < HEADER_SIZE
                || !SNA_HEADER.equals(
                        new String(data, 0, 8, java.nio.charset.StandardCharsets.US_ASCII)))
            throw new java.io.IOException("Invalid CPC snapshot header");
        int version = data[VERSION] & 255;
        if (version < 1 || version > 3) throw new java.io.IOException("Unsupported SNA version");
        byte[][] banks = new byte[65][];
        int size = getWord(data, MEM_SIZE) * 1024;
        if (size > 65 * 65536 || size % 65536 != 0 || size > data.length - HEADER_SIZE)
            throw new java.io.IOException("Invalid or truncated snapshot RAM");
        for (int i = 0; i < size / 65536; i++)
            banks[i] =
                    java.util.Arrays.copyOfRange(
                            data, HEADER_SIZE + i * 65536, HEADER_SIZE + (i + 1) * 65536);
        int offset = HEADER_SIZE + size;
        if ((data[VERSION] & 255) >= 3)
            while (offset < data.length) {
                if (data.length - offset < 8)
                    throw new java.io.IOException("Truncated snapshot chunk");
                long length =
                        (data[offset + 4] & 255L)
                                | ((data[offset + 5] & 255L) << 8)
                                | ((data[offset + 6] & 255L) << 16)
                                | ((data[offset + 7] & 255L) << 24);
                if (length > data.length - offset - 8)
                    throw new java.io.IOException("Truncated snapshot chunk data");
                int bank = data[offset + 3] - '0';
                if (data[offset] == 'M' && data[offset + 1] == 'E' && data[offset + 2] == 'M') {
                    if (bank < 0 || bank >= banks.length)
                        throw new java.io.IOException("Unsupported snapshot RAM bank");
                    byte[] ram = new byte[65536];
                    int begin = offset + 8, end = begin + (int) length, out = 0;
                    if (length == 65536) System.arraycopy(data, begin, ram, 0, 65536);
                    else {
                        while (begin < end) {
                            int value = data[begin++] & 255, run = 1;
                            if (value == 0xe5) {
                                if (begin >= end)
                                    throw new java.io.IOException("Truncated snapshot RLE");
                                run = data[begin++] & 255;
                                if (run == 0) run = 1;
                                else {
                                    if (begin >= end)
                                        throw new java.io.IOException("Truncated snapshot RLE");
                                    value = data[begin++] & 255;
                                }
                            }
                            if (out + run > ram.length)
                                throw new java.io.IOException("Invalid snapshot RLE size");
                            java.util.Arrays.fill(ram, out, out + run, (byte) value);
                            out += run;
                        }
                        if (out != ram.length)
                            throw new java.io.IOException("Incomplete snapshot RAM bank");
                    }
                    banks[bank] = ram;
                }
                offset += 8 + (int) length;
            }
        if (banks[0] == null) throw new java.io.IOException("Snapshot has no base RAM");
        memory.restoreSnapshotRAM(banks);
        gateArray.setMemory(memory.getMemory());
        z80.setAF(getWord(data, AF));
        z80.setBC(getWord(data, BC));
        z80.setDE(getWord(data, DE));
        z80.setHL(getWord(data, HL));
        z80.setR((data[R] & 0xff));
        z80.setI((data[I] & 0xff));
        z80.setIFF1(data[IFF1] != 0);
        z80.setIFF2(data[IFF2] != 0);
        z80.setIX(getWord(data, IX));
        z80.setIY(getWord(data, IY));
        z80.setSP(getWord(data, SP));
        z80.setPC(getWord(data, PC));
        z80.setIM((data[IM] & 0xff));
        z80.setAF1(getWord(data, AF1));
        z80.setBC1(getWord(data, BC1));
        z80.setDE1(getWord(data, DE1));
        z80.setHL1(getWord(data, HL1));

        gateArray.setSelectedInk((data[GA_PEN] & 0xff));
        for (int i = 0; i < 0x11; i++) {
            gateArray.setInk(i, data[GA_INKS + i]);
        }

        gateArray.setModeAndROMEnable(memory, (data[GA_ROM] & 0xff));
        memory.setRAMBank(
                (data[GA_RAM] & 0xff),
                (0x7f
                                - (data[0xf1] == 52 && data[0xf2] == 77 && data[0xf3] == 66
                                        ? data[0xf0] & 7
                                        : 0))
                        << 8);
        memory.setUpperROM((data[UPPER_ROM] & 0xff));

        crtc.setSelectedRegister((data[CRTC_REG] & 0xff));
        for (int i = 0; i < 18; i++) {
            crtc.setRegister(i, data[CRTC_REGS + i] & 255);
        }

        ppi.setControl(data[PPI_CONTROL] & 0xff | 0x80);
        ppi.setOutputValue(PPI8255.PORT_A, data[PPI_A] & 0xff);
        ppi.setOutputValue(PPI8255.PORT_B, data[PPI_B] & 0xff);
        int portC = data[PPI_C] & 0xff;
        ppi.setOutputValue(PPI8255.PORT_C, portC);

        psg.setBDIR_BC2_BC1(PSG_VALUES[portC >> 6], ppi.readOutput(PPI8255.PORT_A));

        psg.reset();
        psg.setSelectedRegister((data[PSG_REG] & 0xff));
        for (int i = 0; i < 16; i++) {
            psg.setRegister(i, data[PSG_REGS + i] & 0xff);
        }
    }

    public void ejectFloppy(int slot) throws java.io.IOException {
        if (floppies == null || slot < 0 || slot >= floppies.length || floppies[slot] == null)
            throw new java.io.IOException("Floppy not enabled: " + slot);
        floppies[slot].removeDisc();
        fdc.diskChanged(slot);
    }

    public void mountFloppy(int slot, String path) throws java.io.IOException {
        if (floppies == null || slot < 0 || slot >= floppies.length || floppies[slot] == null)
            throw new java.io.IOException("Enable floppy drive " + slot + " in Extras first");
        byte[] data = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(path));
        if (data.length < 256
                || !(new String(data, 0, 8, java.nio.charset.StandardCharsets.US_ASCII)
                                .equals("MV - CPC")
                        || new String(data, 0, 8, java.nio.charset.StandardCharsets.US_ASCII)
                                .equals("EXTENDED")))
            throw new java.io.IOException("Not a CPC DSK image: " + path);
        floppies[slot].setDisc(Drive.BOTH_HEADS, new CPCDiscImage(path, data));
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] data = getFile(name);
        // CDT tape image?
        if (tapeDrive.load(data, name)) {
            tapeDrive.openWindow();
            psg.getSoundPlayer().resync();
            return;
        }
        if (type == TYPE_TAPE_IMAGE)
            throw new java.io.IOException("Not a supported CDT/TZX cassette image: " + name);
        if (data.length >= 8
                && SNA_HEADER.equals(
                        new String(data, 0, 8, java.nio.charset.StandardCharsets.US_ASCII))) {
            loadSnapshot(data);
        } else {
            if (floppies.length == 0)
                throw new java.io.IOException("Enable a floppy drive in Extras first");
            fdc.getDrive(0).setDisc(Drive.BOTH_HEADS, new CPCDiscImage(name, data));
        }
        psg.getSoundPlayer().resync();
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    @Override
    public Drive[] getActivityDrives() {
        return extensions.activityDrives(getFloppyDrives());
    }

    public void refreshStorageIndicators() {
        notifyDriveIndicatorsChanged();
    }

    @Override
    public Drive[] getFloppyDrives() {
        return floppies;
    }

    public int getBorderColor() {
        display.setBorderColor(gateArray.inkTranslate[0]);
        return gateArray.inkTranslate[0];
    }

    @Override
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return new jemu.core.device.tape.TapeDeck(
                        this, () -> tapeDrive.isTapeLoaded(), "cdt", "tzx")
                .transport(
                        () -> tapeDrive.setTransportPaused(false),
                        () -> tapeDrive.setTransportPaused(true),
                        tapeDrive::rewind,
                        tapeDrive::unload)
                .name(tapeDrive::getImageName)
                .progress(
                        () ->
                                tapeDrive.getNumBlocks() == 0
                                        ? 0
                                        : 100
                                                * tapeDrive.getCurrentBlock()
                                                / tapeDrive.getNumBlocks())
                .status(
                        () ->
                                tapeDrive.isTapeEnded()
                                        ? "End of tape"
                                        : tapeDrive.isTransportPaused()
                                                ? "Paused"
                                                : tapeDrive.isMotorOn()
                                                        ? "Playing"
                                                        : "Ready / software-controlled motor stopped")
                .blocks(
                        tapeDrive::getNumBlocks,
                        tapeDrive::getCurrentBlock,
                        tapeDrive::getBlockDescription,
                        tapeDrive::jumpToBlock);
    }
}
