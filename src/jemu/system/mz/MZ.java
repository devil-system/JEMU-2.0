/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Sharp MZ-700 and MZ-800; original monitor code runs on the shared Z80.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.mz;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.util.*;
import jemu.core.device.storage.floppy.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.io.PPI8255;
import jemu.system.a5105.Z80PIO;
import jemu.ui.Display;
import jemu.ui.Settings;
import jemu.util.diss.*;
/** Sharp MZ-700 and MZ-800; original monitor code runs on the shared Z80. */
public class MZ extends Computer {
    public static final int CLOCK_HZ = 3546894, WIDTH = 704, HEIGHT = 448;
    public final boolean enhanced;
    final MZKeyboard keyboard = new MZKeyboard();
    final MZPIT pit = new MZPIT();
    final PPI8255 ppi = new PPI8255();
    final Z80PIO pio = new Z80PIO("MZ-800 printer PIO");
    final MZMemory memory;
    final MZVideo video;
    final MZSound sound = new MZSound();
    final Z80 cpu =
            new Z80(CLOCK_HZ) {
                protected void interruptNotify() {
                    if (pio.isInterruptRequested()) pio.interruptAccept();
                    updateIRQ();
                }

                protected void reti() {
                    super.reti();
                    pio.interruptFinish(getPC());
                    updateIRQ();
                }
            };
    final Disassembler disassembler = new DissZ80();
    private MZTape tape;
    int row, portC, line, linePhase, pitPhase, cursorClock, tempoClock, printerData, printerControl;
    boolean cursorEnabled, cursor, tempo;
    long time;
    private final StringBuilder printer = new StringBuilder();
    private final byte[] ramDisk = new byte[65536];
    int ramDiskAddress;
    private boolean warp, floppyEnabled;
    private int floppyCount = 2, fdcPhase;
    final MZFDC fdc = new MZFDC();
    final Drive[] drives = {new Drive(2), new Drive(2), new Drive(2), new Drive(2)};

    public MZ(String name) {
        super(name);
        enhanced = name.equalsIgnoreCase("MZ800");
        setBasePath(enhanced ? "mz800" : "mz700");
        memory = new MZMemory(this, enhanced);
        video = new MZVideo(this);
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        cpu.addInputDeviceMapping(new DeviceMapping(this, 0, 0));
        cpu.addOutputDeviceMapping(new DeviceMapping(this, 0, 0));
        Device pins =
                new Device("MZ PPI pins") {
                    public int readPort(int port) {
                        return port == 1
                                ? keyboard.read(row)
                                : (line >= 200 ? 128 : 0)
                                        | (cursor ? 64 : 0)
                                        | (tape != null && tape.high ? 32 : 0)
                                        | (isTapePlaying() ? 16 : 0);
                    }

                    public void writePort(int port, int value) {
                        if (port == 0) {
                            row = value & 15;
                            cursorEnabled = (value & 128) != 0;
                            if (!cursorEnabled) {
                                cursor = false;
                                cursorClock = 0;
                            }
                        } else {
                            if ((portC & 8) == 0 && (value & 8) != 0 && tape != null)
                                tape.motorPulse();
                            portC = value;
                            updateIRQ();
                        }
                    }
                };
        ppi.setReadDevice(1, pins, 1);
        ppi.setReadDevice(2, pins, 2);
        ppi.setWriteDevice(0, pins, 0);
        ppi.setWriteDevice(2, pins, 2);
        for (int i = 0; i < 4; i++) fdc.setDrive(i, drives[i]);
        pio.addPIOPortListener(
                (device, port, status) -> {
                    if (status == Z80PIO.Status.OUTPUT_CHANGED
                            || status == Z80PIO.Status.OUTPUT_AVAILABLE) {
                        if (port == Z80PIO.PortInfo.B) printerData = pio.fetchOutValuePortB(255);
                        else {
                            int v = pio.fetchOutValuePortA(255);
                            if ((printerControl & 128) != 0 && (v & 128) == 0)
                                printer.append((char) printerData);
                            printerControl = v;
                        }
                    }
                },
                Z80PIO.PortInfo.A);
        pio.addPIOPortListener(
                (device, port, status) -> {
                    if (status == Z80PIO.Status.OUTPUT_CHANGED
                            || status == Z80PIO.Status.OUTPUT_AVAILABLE)
                        printerData = pio.fetchOutValuePortB(255);
                },
                Z80PIO.PortInfo.B);
    }

    public void initialise() {
        memory.rom = getRom(romPath + (enhanced ? "mz800.rom" : "1z-013a.rom"));
        if (memory.rom.length != (enhanced ? 16384 : 4096))
            throw new IllegalStateException("Wrong MZ monitor ROM size");
        if (!enhanced) {
            memory.font = getRom(romPath + "mz700fon.int");
            if (memory.font.length != 4096)
                throw new IllegalStateException("MZ character ROM must be 4096 bytes");
        }
        super.initialise();
        setTimer(sound.player);
        sound.player.play();
    }

    public synchronized void reset() {
        boolean resume = isRunning();
        stop();
        row = portC = line = linePhase = pitPhase = cursorClock = tempoClock = 0;
        time = 0;
        fdcPhase = 0;
        fdc.reset();
        cursor = tempo = cursorEnabled = false;
        memory.reset();
        video.reset();
        keyboard.clear();
        pit.reset();
        ppi.reset();
        pio.reset(true);
        sound.reset();
        if (tape != null) tape.resetMotor();
        cpu.clearInterrupt(1);
        super.reset();
        if (resume) start();
    }

    public void cycle() {
        time++;
        linePhase += 5;
        if (linePhase >= 1136) {
            linePhase -= 1136;
            if (pit.tick(1)) pit.tick(2);
            if (++line == 312) {
                line = 0;
                frame();
            }
        }
        pitPhase += enhanced ? 5 : 4;
        if (pitPhase >= 16) {
            pitPhase -= 16;
            if (pit.tick(0)) sound.speaker = !sound.speaker;
        }
        if (cursorEnabled && ++cursorClock >= CLOCK_HZ * 2 / 3) {
            cursorClock = 0;
            cursor = !cursor;
        }
        if (++tempoClock >= CLOCK_HZ / 69) {
            tempoClock = 0;
            tempo = !tempo;
        }
        if (floppyEnabled) {
            fdcPhase += 1000000;
            if (fdcPhase >= CLOCK_HZ) {
                fdcPhase -= CLOCK_HZ;
                fdc.cycle();
            }
        }
        if (tape != null) tape.cycle();
        sound.cycle();
        if (enhanced)
            pio.putInValuePortA(
                    (linePhase >= 640 ? 32 : 0) | (pit.channels[2].high ? 16 : 0), 0x33);
        updateIRQ();
    }

    void updateIRQ() {
        if (cpu == null) return;
        if (enhanced && pio.isInterruptRequested()) {
            cpu.setInterruptVector(pio.peekInterruptVector());
            cpu.setInterrupt(1);
        } else if (!enhanced && pit.channels[2].high && (portC & 4) == 0) cpu.setInterrupt(1);
        else cpu.clearInterrupt(1);
    }

    void frame() {
        if (display != null && frameSkip == 0) {
            int[] dest = display.getPixels();
            if (dest.length >= WIDTH * HEIGHT) {
                Arrays.fill(dest, video.border());
                boolean hi = enhanced && !video.legacy() && video.hires();
                for (int y = 0; y < 200; y++) {
                    int off = (y * 2 + 24) * WIDTH + 32;
                    for (int x = 0; x < 640; x++) {
                        int rgb = video.pixel(hi ? x : x >> 1, y);
                        dest[off + x] = rgb;
                        dest[off + WIDTH + x] = rgb;
                    }
                }
                display.updateImage(false);
            }
        }
        if (!GraphicsEnvironment.isHeadless() && !warp) syncProcessor();
    }
    /**
     * Native audio advances in blocks. A bounded late tick after a file dialog must not keep
     * suppressing otherwise timely video frames. Keep the guest clocks and the normal recovery for
     * substantial overruns unchanged.
     */
    @Override
    protected void syncProcessor(long count, long deviation) {
        if (timer != null) {
            long target = startTime + count, now = timer.getCount();
            if (now > target && now - target <= Math.max(0L, deviation)) {
                startTime = target;
                startCycles = cpu.getCycles();
                setFrameSkip(0);
                return;
            }
        }
        super.syncProcessor(count, deviation);
    }

    int mmioRead(int port) {
        if (port < 4) return ppi.readPort(port);
        if (port < 7) return pit.read(port - 4);
        if (port == 7) return 255;
        if (port >= 8 && port < 12) return (linePhase >= 640 ? 128 : 0) | (tempo ? 1 : 0);
        return 255;
    }

    void mmioWrite(int port, int value) {
        if (port < 4) ppi.writePort(port, value);
        else if (port < 8) pit.write(port - 4, value);
        else if (port < 12) pit.gate(0, (value & 1) != 0);
    }

    public int readPort(int port) {
        int p = port & 255;
        if (floppyEnabled && p >= 0xd8 && p <= 0xdb) return fdc.readPort(p & 3);
        if (enhanced) {
            if (p == 0xe0 || p == 0xe1) {
                memory.bankRead(p);
                return 255;
            }
            if (p >= 0xd0 && p <= 0xd7) return mmioRead(p - 0xd0);
            if (p == 0xce) return (line < 200 ? 64 : 0) | 1;
            if (p == 0xf0 || p == 0xf1) return joystick();
            if (p == 0xea) return ramDisk[ramDiskAddress++ & 65535] & 255;
            if (p == 0xfe) {
                pio.putInValuePortA((linePhase >= 640 ? 32 : 0), 0x23);
                return pio.readDataA();
            }
            if (p == 0xff) return pio.readDataB();
        }
        return 255;
    }

    private int joystick() {
        int result = 63;
        if ((keyboard.rows[7] & 32) == 0) result &= ~1;
        if ((keyboard.rows[7] & 16) == 0) result &= ~2;
        if ((keyboard.rows[7] & 4) == 0) result &= ~4;
        if ((keyboard.rows[7] & 8) == 0) result &= ~8;
        if ((keyboard.rows[6] & 16) == 0) result &= ~16;
        return result;
    }

    public void writePort(int port, int value) {
        int p = port & 255;
        value &= 255;
        if (floppyEnabled && p >= 0xd8 && p <= 0xde) {
            if (p <= 0xdb) fdc.writePort(p & 3, value);
            else fdc.control(p, value);
            return;
        }
        if (p >= 0xe0 && p <= 0xe6) {
            memory.bank(p);
            return;
        }
        if (!enhanced) return;
        switch (p) {
            case 0xcc:
                video.wf = value;
                break;
            case 0xcd:
                video.rf = value;
                break;
            case 0xce:
                video.mode(value);
                break;
            case 0xcf:
                video.scroll(port >>> 8 & 255, value);
                break;
            case 0xf0:
                video.palette(value);
                break;
            case 0xf2:
                sound.write(value);
                break;
            case 0xea:
                ramDisk[ramDiskAddress++ & 65535] = (byte) value;
                break;
            case 0xeb:
                ramDiskAddress = (port & 0xff00) | value;
                break;
            case 0xfc:
                pio.writeControlA(value);
                break;
            case 0xfd:
                pio.writeControlB(value);
                break;
            case 0xfe:
                pio.writeDataA(value);
                break;
            case 0xff:
                pio.writeDataB(value);
                break;
            default:
                if (p >= 0xd0 && p <= 0xd7) mmioWrite(p - 0xd0, value);
        }
    }

    public void keyPressed(KeyEvent event) {
        keyboard.key(event.getKeyCode(), true);
    }

    public void keyReleased(KeyEvent event) {
        keyboard.key(event.getKeyCode(), false);
    }

    public void displayLostFocus() {
        keyboard.clear();
    }

    public Processor getProcessor() {
        return cpu;
    }

    public MZMemory getMemory() {
        return memory;
    }

    public Disassembler getDisassembler() {
        return disassembler;
    }

    public Dimension getDisplaySize(boolean large) {
        return new Dimension(WIDTH, HEIGHT);
    }

    public Dimension getDisplayScale(boolean large) {
        return Display.SCALE_1;
    }

    public int getBorderColor() {
        return video.border();
    }

    public void setPalette(int n) {}

    public int getVideoRamKB() {
        return video.expanded ? 32 : 16;
    }

    public void setVideoRamKB(int n) {
        if (n != 16 && n != 32) throw new IllegalArgumentException("Choose 16 or 32 KB VRAM");
        video.expanded = n == 32;
    }

    public void setWarpMode(boolean value) {
        warp = value;
        sound.player.setUnrestrictedPlayback(value);
    }

    public boolean isWarpMode() {
        return warp;
    }

    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".dsk") || lower.endsWith(".img")) {
            mountDisk(0, name);
            return;
        }
        if (!lower.endsWith(".mzf") && !lower.endsWith(".mzt") && !lower.endsWith(".wav"))
            throw new IOException("MZ supports MZF/MZT or WAV cassette images");
        tape = new MZTape(getFile(name), lower.endsWith(".wav"));
    }

    public Drive[] getFloppyDrives() {
        return floppyEnabled ? Arrays.copyOf(drives, floppyCount) : new Drive[0];
    }

    public boolean isFloppyEnabled() {
        return floppyEnabled;
    }

    public void setFloppyEnabled(boolean value) {
        floppyEnabled = value;
        fdc.reset();
    }

    public int getDriveCount() {
        return floppyCount;
    }

    public void setDriveCount(int n) {
        if (n < 1 || n > 4) throw new IllegalArgumentException("Choose 1 to 4 floppy drives");
        floppyCount = n;
    }

    public void mountDisk(int unit, String path) throws Exception {
        if (unit < 0 || unit >= floppyCount) throw new IOException("Invalid MZ drive");
        floppyEnabled = true;
        MZDisk disk = new MZDisk(path, getFile(path));
        drives[unit].setDisc(Drive.BOTH_HEADS, disk);
        drives[unit].setWriteProtected(!new File(path).canWrite());
    }

    public void ejectDisk(int unit) {
        if (unit >= 0 && unit < 4) drives[unit].removeDisc();
    }

    public boolean isTapePlaying() {
        return tape != null && tape.running();
    }

    public void playTape(boolean on) {
        if (tape != null) tape.play(on);
    }

    public void rewindTape() {
        if (tape != null) tape.rewind();
    }

    public void ejectTape() {
        tape = null;
    }

    public String getTapeStatus() {
        return tape == null
                ? "No cassette"
                : tape.directory
                        + "\nPosition: "
                        + tape.percent()
                        + "%\nTransport: "
                        + (tape.running()
                                ? "Playing"
                                : tape.playing ? "Ready / motor stopped" : "Paused");
    }

    public void quickLoadTape() throws IOException {
        if (tape == null || tape.source.length < 128)
            throw new IOException("Insert an MZF file first");
        byte[] b = tape.source;
        int h = b.length > 4 && b[0] == 'M' && b[1] == 'Z' && b[2] == 'F' && b[3] == '1' ? 4 : 0;
        if ((b[h] & 255) != 1)
            throw new IOException(
                    "Quick load is for machine-code MZF files; load BASIC through the ROM cassette commands");
        int len = MZTape.word(b, h + 18),
                address = MZTape.word(b, h + 20),
                entry = MZTape.word(b, h + 22);
        if (address + len > 65536 || h + 128 + len > b.length)
            throw new IOException("MZF data exceeds memory");
        System.arraycopy(b, h + 128, memory.ram, address, len);
        if (entry < 4096) memory.lowRom = false;
        cpu.setPC(entry);
        cpu.setSP(0x10f0);
    }

    public String getPrinterText() {
        return printer.toString();
    }

    public String getScreenText() {
        StringBuilder s = new StringBuilder();
        for (int n = 0; n < 1000; n++) {
            int ch = memory.text[n] & 255;
            s.append(
                    ch >= 1 && ch <= 26
                            ? (char) ('A' + ch - 1)
                            : ch == 0 ? ' ' : ch >= 32 && ch < 127 ? (char) ch : ' ');
            if (n % 40 == 39) s.append('\n');
        }
        return s.toString();
    }

    public void dispose() {
        super.dispose();
        fdc.reset();
        sound.player.dispose();
    }

    @Override
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return new jemu.core.device.tape.TapeDeck(this, () -> tape != null, "mzf", "mzt", "wav")
                .transport(
                        () -> playTape(true),
                        () -> playTape(false),
                        this::rewindTape,
                        this::ejectTape)
                .progress(() -> tape == null ? 0 : tape.percent())
                .status(this::getTapeStatus);
    }
}
