/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Enterprise 64 / Enterprise 128 (Project Z80, "Elan"): Z80 at 4 MHz, NICK video +
 *               DAVE paging/sound/keyboard.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.enterprise;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.util.Locale;
import jemu.core.cpu.Processor;
import jemu.core.cpu.Z80;
import jemu.core.device.Device;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.sound.SoundUtil;
import jemu.core.device.Computer;
import jemu.core.device.DeviceMapping;
import jemu.core.device.memory.Memory;
import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.storage.floppy.WD1770;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.DissZ80;

/**
 * Enterprise 64 / Enterprise 128 (Project Z80, "Elan"): Z80 at 4 MHz, NICK video + DAVE
 * paging/sound/keyboard. Architecture reference is IstvanV's ep128emu
 * (nick.cpp/dave.cpp/ep128vm.cpp): 16K segments, DAVE ports 0xB0-0xB3 page them, NICK ports
 * 0x80-0x83, DAVE 0xA0-0xBF.
 */
public class Enterprise extends Computer {

    public static final int CLOCK_HZ = 4000000;

    /* NICK slot rate: 57 slots * 312 lines * 50 Hz = 886080 slots/s */
    private static final int SLOT_RATE = 886080;

    private final Z80 z80 = new Z80(CLOCK_HZ);
    // DAVE emits one stereo frame per sample. A mono line would interpret
    // the two channel bytes as two frames and throttle the CPU to half speed.
    private final SoundPlayer beeper = SoundUtil.getSoundPlayer(true);
    DissZ80 disassembler = new DissZ80();

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    private final EnterpriseMemory memory;
    private final EnterpriseDave dave;
    private final EnterpriseNick nick;
    private final EnterpriseTape tape = new EnterpriseTape();
    /** EXDOS/WD1770 only on the FDC models (EP64FDC / EP128FDC). */
    private boolean hasFDC;

    private int driveCount;
    private final WD1770 fdc;
    private final Drive[] floppies;
    private boolean fdcIrq;
    private boolean diskChanged = true;
    private boolean driveSelected;
    private int lastExdosStatusTrace = -1;

    private boolean irq;
    private long slotAcc;
    private int slotCount;

    /* audio pacing (PCW pattern): feeds SoundPlayer so the timer can sync */
    private static final int AUDIO_TEST = 0x40000000;
    private int audioAdd;
    private int audioCount;
    private final int[] stereo = new int[2];

    public Enterprise(String name) {
        super(name);
        setBasePath("enterprise");
        hasFDC = name.toUpperCase(Locale.ROOT).contains("FDC");
        int baseKb = name.contains("64") ? 64 : 128;
        int ramKb = baseKb;
        if (name.toLowerCase().contains("512")) {
            ramKb = 512;
        } else if (name.toLowerCase().contains("1024")) {
            ramKb = 1024;
        } else if (name.toLowerCase().contains("2048")) {
            ramKb = 2048;
        } else if (name.toLowerCase().contains("4096")) {
            ramKb = 4096;
        }
        if (ramKb < baseKb) {
            ramKb = baseKb;
        }
        memory = new EnterpriseMemory(ramKb);
        dave = new EnterpriseDave(this);
        nick = new EnterpriseNick(this);
        driveCount = hasFDC ? 2 : 0;
        {
            fdc = (WD1770) addDevice(new WD1770(4));
            floppies = new Drive[] {new Drive(2), new Drive(2), new Drive(2), new Drive(2)};
            for (int i = 0; i < floppies.length; i++) {
                fdc.setDrive(i, floppies[i]);
            }
            /* ep128emu completes EXDOS mechanical operations with negligible
             * latency.  Keep DRQ byte timing accurate, but avoid seconds of
             * artificial probing delay from the shared generic WD1770 core. */
            fdc.setMechanicalDelayDivisor(16);
            Device fdcSignals =
                    new Device("Enterprise EXDOS signals") {
                        @Override
                        public void setInterrupt(int mask) {
                            fdcIrq = true;
                        }

                        @Override
                        public void clearInterrupt(int mask) {
                            fdcIrq = false;
                        }
                    };
            fdc.setInterruptDevice(fdcSignals, 1);
        }
        z80.setMemoryDevice(memory);
        z80.addInputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));
        z80.setCycleDevice(this);
    }

    public int getRAMSizeKB() {
        return memory.getRAMSizeKB();
    }

    public void setRAMSizeKB(int kb) {
        memory.configureRAM(kb);
        reset();
    }

    public int getDriveCount() {
        return driveCount;
    }

    public void setDriveCount(int n) {
        if (n < 0 || n > 4) throw new IllegalArgumentException("Drive count");
        driveCount = n;
        hasFDC = n > 0;
        for (int i = 0; i < 4; i++) fdc.setDrive(i, i < n ? floppies[i] : null);
        memory.clearROM(0x20);
        memory.clearROM(0x21);
        if (hasFDC) {
            byte[] rom =
                    getRom(
                            romPath
                                    + System.getProperty(
                                            "enterprise.exdos", "exdos14isdos10uk.rom"));
            if (rom == null) throw new IllegalStateException("EXDOS ROM missing");
            memory.loadROM(0x20, rom);
            if (rom.length > 0x4000)
                memory.loadROM(0x21, java.util.Arrays.copyOfRange(rom, 0x4000, rom.length));
        }
        reset();
    }

    @Override
    public void initialise() {
        byte[] exos = getRom(romPath + System.getProperty("enterprise.exos", "exos24uk.rom"));
        System.out.println(
                "EXOS ROM: " + (exos == null ? "NOT FOUND" : exos.length + " bytes loaded"));
        if (exos != null && exos.length >= 0x4000) {
            byte[] lo = new byte[0x4000];
            byte[] hi = new byte[0x4000];
            System.arraycopy(exos, 0, lo, 0, 0x4000);
            if (exos.length >= 0x8000) {
                System.arraycopy(exos, 0x4000, hi, 0, 0x4000);
                if (exos.length >= 0x8000 * 2) {
                    byte[] ep1 = new byte[0x4000];
                    byte[] ep2 = new byte[0x4000];
                    System.out.println("32k ROM loading...");
                    System.arraycopy(exos, 0x8000, ep1, 0, 0x4000);
                    System.arraycopy(exos, 0xC000, ep2, 0, 0x4000);
                    memory.loadROM(2, ep1);
                    memory.loadROM(3, ep2);
                }
            } else {
                java.util.Arrays.fill(hi, (byte) 0xff);
            }
            memory.loadROM(0, lo);
            memory.loadROM(1, hi);
        }
        byte[] basic = getRom(romPath + System.getProperty("enterprise.basic", "basic21.rom"));
        System.out.println(
                "BASIC ROM: " + (basic == null ? "NOT FOUND" : basic.length + " bytes loaded"));
        if (basic != null) {
            memory.loadROM(4, basic);
        }
        String exdosName =
                hasFDC
                        ? System.getProperty(
                                "enterprise.exdos",
                                name.contains("64") ? "exdos10.rom" : "exdos14isdos10uk.rom")
                        : "";
        if (!exdosName.isEmpty()) {
            byte[] exdos = getRom(romPath + exdosName);
            System.out.println(
                    "EXDOS ROM: " + (exdos == null ? "NOT FOUND" : exdos.length + " bytes loaded"));
            if (exdos != null) {
                memory.loadROM(0x20, exdos);
                if (exdos.length > 0x4000) {
                    byte[] upper = new byte[Math.min(0x4000, exdos.length - 0x4000)];
                    System.arraycopy(exdos, 0x4000, upper, 0, upper.length);
                    memory.loadROM(0x21, upper);
                }
            }
        }
        for (int i = 0; i < 4; i++) fdc.setDrive(i, i < driveCount ? floppies[i] : null);
        audioAdd = beeper.getClockAdder(AUDIO_TEST, CLOCK_HZ);
        setTimer(beeper);
        super.initialise();
        beeper.play();
    }

    @Override
    public void reset() {
        z80.reset();
        memory.reset();
        dave.reset();
        nick.reset();
        irq = false;
        slotAcc = 0;
        slotCount = 0;
        audioCount = 0;
        if (hasFDC) {
            fdc.reset();
        }
        fdcIrq = false;
        /* Reset the controller, but keep an inserted disk electrically
         * selected.  The file chooser mounts media independently of EXOS,
         * and a machine reset must not turn that into "no drive". */
        if (hasFDC && floppies[0].isReady()) {
            floppies[0].setHead(0);
            fdc.selectDrive(0, 0);
            driveSelected = true;
        } else {
            driveSelected = false;
        }
        lastExdosStatusTrace = -1;
        tape.resetTransport();
        z80.clearInterrupt(1);
        beeper.resync();
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        nick.setDisplay(value);
        mouse.setDisplay(value);
    }

    /* -------------------- host mouse (EnterMice) -------------------- */

    private final EnterpriseMouse mouse = new EnterpriseMouse(this);
    private int mouseAccX, mouseAccY, mouseButtons;

    synchronized void hostMouseDelta(int dx, int dy) {
        mouseAccX += dx;
        mouseAccY += dy;
    }

    synchronized void hostMouseButtons(int mask, boolean down) {
        if (down) {
            mouseButtons |= mask;
        } else {
            mouseButtons &= ~mask;
        }
    }

    synchronized int getMouseButtons() {
        return mouseButtons;
    }

    /** Snapshot for the EnterMice packet; deltas reset after reading. */
    synchronized int[] consumeMouseState() {
        int dx = mouseAccX < -128 ? -128 : (mouseAccX > 127 ? 127 : mouseAccX);
        int dy = mouseAccY < -128 ? -128 : (mouseAccY > 127 ? 127 : mouseAccY);
        mouseAccX = 0;
        mouseAccY = 0;
        return new int[] {dx, dy, mouseButtons, 0};
    }

    /** For probes: feed host mouse movement without a UI. */
    public void hostMouseMoved(int dx, int dy) {
        hostMouseDelta(dx, dy);
    }

    public void hostMouseButton(int mask, boolean down) {
        hostMouseButtons(mask, down);
    }

    /** NICK frame complete: refresh UI and pace the CPU (a520ex pattern). */
    public void vSync() {
        if (frameSkip == 0 && display != null) {
            display.updateImage(true);
        }
        if (!Boolean.getBoolean("enterprise.freeRun")) {
            syncProcessor();
        }
    }

    EnterpriseMemory memory() {
        return memory;
    }

    EnterpriseDave dave() {
        return dave;
    }

    int tapePos() {
        return tape.getPosition();
    }

    boolean tapeMotor() {
        return tape.isMotorOn();
    }

    public EnterpriseNick nick() {
        return nick;
    }

    void raiseInterrupt() {
        if (!irq) {
            irq = true;
            z80.setInterrupt(1);
            if (Boolean.getBoolean("enterprise.irqTrace")) {
                System.out.printf("IRQ RAISE (PC=%04X)%n", z80.getProgramCounter());
            }
        }
    }

    void clearInterrupt() {
        if (irq) {
            irq = false;
            z80.clearInterrupt(1);
        }
    }

    @Override
    public void cycle() {
        dave.cycle();
        if (hasFDC) {
            fdc.cycle();
        }
        tape.cycle();
        audioCount += audioAdd;
        if (audioCount >= AUDIO_TEST) {
            audioCount -= AUDIO_TEST;
            dave.stereo(stereo);
            beeper.writeStereo(stereo[0], stereo[1]);
        }
        slotAcc += SLOT_RATE;
        while (slotAcc >= CLOCK_HZ) {
            slotAcc -= CLOCK_HZ;
            nick.runOneSlot();
            if (nick.frameWrapped()) {
                vSync();
            }
        }
    }

    /* ------------------------------ ports ----------------------------- */

    @Override
    public int readPort(int port) {
        int low = port & 0xff;
        if (low >= 0x10 && low <= 0x17) {
            if (!hasFDC) {
                return 0xff;
            }
            int value = fdc.readPort(low & 3);
            if (Boolean.getBoolean("enterprise.fdcTrace")) {
                System.out.printf("FDC R %02X=%02X PC=%04X%n", low, value, z80.getProgramCounter());
            }
            return value;
        }
        if (low >= 0x18 && low <= 0x1f) {
            /* WD1770 keeps its drive/head latch when EXDOS writes 00 to the
             * external select register.  Treating that write as if the
             * controller had forgotten the drive made the first operation
             * after EXDOS' boot probe report a spurious "Not ready". */
            if (!hasFDC) {
                return 0xff;
            }
            Drive drive = fdc.getSelectedDrive();
            int value = fdcIrq ? 0x3e : 0x3c;
            if (!diskChanged) value |= 0x40;
            if (fdc.isDataRequest()) value |= 0x80;
            if (drive == null || !drive.isReady()) value |= 0x01;
            if (Boolean.getBoolean("enterprise.fdcTrace") && value != lastExdosStatusTrace) {
                System.out.printf(
                        "EXDOS status=%02X selected=%s readyA=%s PC=%04X%n",
                        value, driveSelected, floppies[0].isReady(), z80.getProgramCounter());
                lastExdosStatusTrace = value;
            }
            return value;
        }
        if (low >= 0x80 && low <= 0x8f) {
            return nick.readPort(low);
        }
        if (low >= 0xa0 && low <= 0xbf) {
            return dave.readPort(low);
        }
        return 0xff;
    }

    @Override
    public void writePort(int port, int value) {
        int low = port & 0xff;
        if (Boolean.getBoolean("enterprise.portTrace")
                && ((low >= 0x80 && low <= 0x8f)
                        || (low >= 0xb0 && low <= 0xb7)
                        || low == 0xb4
                        || low == 0xb5)) {
            System.out.printf(
                    "PORT W %02X %02X (PC=%04X pages=%d,%d,%d,%d)%n",
                    low,
                    value & 0xff,
                    z80.getProgramCounter(),
                    memory.getPage(0),
                    memory.getPage(1),
                    memory.getPage(2),
                    memory.getPage(3));
        }
        if (low >= 0x10 && low <= 0x17) {
            if (Boolean.getBoolean("enterprise.fdcTrace")) {
                System.out.printf(
                        "FDC W %02X=%02X PC=%04X pages=%d,%d,%d,%d%n",
                        low,
                        value & 0xff,
                        z80.getProgramCounter(),
                        memory.getPage(0),
                        memory.getPage(1),
                        memory.getPage(2),
                        memory.getPage(3));
            }
            if (hasFDC) {
                fdc.writePort(low & 3, value);
            }
        } else if (low >= 0x18 && low <= 0x1f) {
            if (hasFDC) {
                writeExdosControl(value);
            }
        } else if (low >= 0x80 && low <= 0x8f) {
            nick.writePort(low, value);
        } else if (low >= 0xa0 && low <= 0xbf) {
            dave.writePort(low, value);
        }
    }

    private void writeExdosControl(int value) {
        if (Boolean.getBoolean("enterprise.fdcTrace")) {
            System.out.printf(
                    "EXDOS control=%02X readyA=%s PC=%04X%n",
                    value & 0xff, floppies[0].isReady(), z80.getProgramCounter());
        }
        int mask = value & 0x0f;
        driveSelected = mask != 0;
        if (driveSelected) {
            int drive = (mask & 1) != 0 ? 0 : (mask & 2) != 0 ? 1 : (mask & 4) != 0 ? 2 : 3;
            int head = (value >> 4) & 1;
            fdc.selectDrive(drive, head);
            floppies[drive].setHead(head);
        }
        if ((value & 0x40) != 0) {
            diskChanged = false;
        }
    }

    public void mountFloppy(int slot, String path) throws Exception {
        if (slot < 0 || slot >= driveCount)
            throw new java.io.IOException("Floppy not enabled: " + slot);
        if (slot == 0) {
            loadFileImpl(TYPE_DISC_IMAGE, path);
            return;
        }
        EnterpriseDiscImage image = new EnterpriseDiscImage(path, getFile(path));
        floppies[slot].setSides(image.getSides());
        floppies[slot].setDisc(Drive.BOTH_HEADS, image);
        floppies[slot].setHead(0);
        diskChanged = true;
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".zip")) {
            byte[] virtualDisk = EnterpriseVirtualDisk.fromZip(java.nio.file.Paths.get(name));
            mountRawDisk(name, virtualDisk);
            System.out.println("Enterprise ZIP mounted as virtual drive A: " + name);
            return;
        }
        if (lower.endsWith(".rar")) {
            byte[] virtualDisk = EnterpriseVirtualDisk.fromRar(java.nio.file.Paths.get(name));
            mountRawDisk(name, virtualDisk);
            System.out.println("Enterprise RAR mounted as virtual drive A: " + name);
            return;
        }
        byte[] data = getFile(name);
        if (data == null || data.length == 0) {
            throw new java.io.IOException("Cannot load Enterprise image: " + name);
        }
        if (lower.endsWith(".wav")) {
            tape.load(data, name);
            System.out.println("Enterprise tape loaded: " + name);
            return;
        }
        if (lower.endsWith(".dsk") || lower.endsWith(".img") || lower.endsWith(".raw")) {
            mountRawDisk(name, data);
            return;
        }
        mountRawDisk(name, EnterpriseVirtualDisk.fromSingleFile(name, data));
        System.out.println("Enterprise file mounted on virtual drive A: " + name);
    }

    private void mountRawDisk(String name, byte[] data) {
        if (!hasFDC) {
            System.out.println("Enterprise: no FDC fitted, ignoring disk " + name);
            return;
        }
        EnterpriseDiscImage image = new EnterpriseDiscImage(name, data);
        floppies[0].setSides(image.getSides());
        floppies[0].setDisc(Drive.BOTH_HEADS, image);
        /*
         * The file chooser can replace a disk while EXDOS is already at the
         * BASIC prompt.  Do not leave the controller latched to "no drive"
         * (or to a drive probed during boot): make the newly inserted drive A
         * visible immediately.  EXDOS will still write its normal select
         * latch before transferring data.
         */
        floppies[0].setHead(0);
        fdc.selectDrive(0, 0);
        driveSelected = true;
        diskChanged = true;
        System.out.printf(
                "Enterprise raw disk loaded in drive A: %s "
                        + "(%d tracks, %d sides, %d sectors)%n",
                name, image.getTracks(), image.getSides(), image.getSectorsPerTrack());
    }

    EnterpriseTape tape() {
        return tape;
    }

    @Override
    public Drive[] getFloppyDrives() {
        return java.util.Arrays.copyOf(floppies, driveCount);
    }

    /* ---------------------------- keyboard ---------------------------- */

    /** Host key to EP matrix index (row*8+col, from ep_keys.cfg). */
    private static int matrixIndex(KeyEvent e) {
        switch (e.getKeyCode()) {
            case KeyEvent.VK_A:
                return 0x0e;
            case KeyEvent.VK_B:
                return 0x02;
            case KeyEvent.VK_C:
                return 0x03;
            case KeyEvent.VK_D:
                return 0x0b;
            case KeyEvent.VK_E:
                return 0x15;
            case KeyEvent.VK_F:
                return 0x0c;
            case KeyEvent.VK_G:
                return 0x0a;
            case KeyEvent.VK_H:
                return 0x08;
            case KeyEvent.VK_I:
                return 0x48;
            case KeyEvent.VK_J:
                return 0x30;
            case KeyEvent.VK_K:
                return 0x32;
            case KeyEvent.VK_L:
                return 0x34;
            case KeyEvent.VK_M:
                return 0x40;
            case KeyEvent.VK_N:
                return 0x00;
            case KeyEvent.VK_O:
                return 0x4a;
            case KeyEvent.VK_P:
                return 0x4c;
            case KeyEvent.VK_Q:
                return 0x11;
            case KeyEvent.VK_R:
                return 0x13;
            case KeyEvent.VK_S:
                return 0x0d;
            case KeyEvent.VK_T:
                return 0x14;
            case KeyEvent.VK_U:
                return 0x10;
            case KeyEvent.VK_V:
                return 0x04;
            case KeyEvent.VK_W:
                return 0x16;
            case KeyEvent.VK_X:
                return 0x05;
            case KeyEvent.VK_Y:
                return 0x12;
            case KeyEvent.VK_Z:
                return 0x06;
            case KeyEvent.VK_0:
                return 0x2c;
            case KeyEvent.VK_1:
                return 0x19;
            case KeyEvent.VK_2:
                return 0x1e;
            case KeyEvent.VK_3:
                return 0x1d;
            case KeyEvent.VK_4:
                return 0x1b;
            case KeyEvent.VK_5:
                return 0x1c;
            case KeyEvent.VK_6:
                return 0x1a;
            case KeyEvent.VK_7:
                return 0x18;
            case KeyEvent.VK_8:
                return 0x28;
            case KeyEvent.VK_9:
                return 0x2a;
            case KeyEvent.VK_ENTER:
                return 0x3e;
            case KeyEvent.VK_ESCAPE:
                return 0x1f;
            case KeyEvent.VK_SPACE:
                return 0x46;
            case KeyEvent.VK_TAB:
                return 0x17;
            case KeyEvent.VK_BACK_SPACE:
                return 0x2e;
            case KeyEvent.VK_SHIFT:
                return e.getKeyLocation() == KeyEvent.KEY_LOCATION_RIGHT ? 0x45 : 0x07;
            case KeyEvent.VK_CONTROL:
                return 0x0f;
            case KeyEvent.VK_ALT:
                return 0x3f;
            case KeyEvent.VK_UP:
                return 0x3b;
            case KeyEvent.VK_DOWN:
                return 0x39;
            case KeyEvent.VK_LEFT:
                return 0x3d;
            case KeyEvent.VK_RIGHT:
                return 0x3a;
            case KeyEvent.VK_MINUS:
                return 0x2b;
            case KeyEvent.VK_BACK_SLASH:
                return 0x01;
            case KeyEvent.VK_CAPS_LOCK:
                return 0x09;
            case KeyEvent.VK_EQUALS:
                return 0x2d;
            case KeyEvent.VK_SEMICOLON:
                return 0x33;
            case KeyEvent.VK_QUOTE:
            case KeyEvent.VK_COLON:
                return 0x35;
            case KeyEvent.VK_CLOSE_BRACKET:
                return 0x36;
            case KeyEvent.VK_DELETE:
                return 0x41;
            case KeyEvent.VK_INSERT:
                return 0x47;
            case KeyEvent.VK_BACK_QUOTE:
            case KeyEvent.VK_AT:
                return 0x4b;
            case KeyEvent.VK_OPEN_BRACKET:
                return 0x4d;
            case KeyEvent.VK_HOME:
            case KeyEvent.VK_PAUSE:
                return 0x3c;
            case KeyEvent.VK_END:
            case KeyEvent.VK_CANCEL:
                return 0x38;
            case KeyEvent.VK_COMMA:
                return 0x42;
            case KeyEvent.VK_PERIOD:
                return 0x44;
            case KeyEvent.VK_SLASH:
                return 0x43;
            case KeyEvent.VK_F1:
                return 0x27;
            case KeyEvent.VK_F2:
                return 0x26;
            case KeyEvent.VK_F3:
                return 0x22;
            case KeyEvent.VK_F4:
                return 0x20;
            case KeyEvent.VK_F5:
                return 0x24;
            case KeyEvent.VK_F6:
                return 0x23;
            case KeyEvent.VK_F7:
                return 0x25;
            case KeyEvent.VK_F8:
                return 0x21;
            default:
                return -1;
        }
    }

    @Override
    public void keyPressed(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.VK_F11 && e.isControlDown()) {
            dave.setKey(0x0f, false); /* keep Ctrl out of the guest */
            TapeToDiscGui.show(this);
            return;
        }
        int idx = matrixIndex(e);
        if (idx >= 0) {
            dave.setKey(idx, true);
        }
    }

    @Override
    public void keyReleased(KeyEvent e) {
        int idx = matrixIndex(e);
        if (idx >= 0) {
            dave.setKey(idx, false);
        }
    }

    /* ----------------------------- display ---------------------------- */

    @Override
    public void setPalette(int index) {}

    @Override
    public int getBorderColor() {
        return 0;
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
    public Dimension getDisplaySize(boolean large) {
        return new Dimension(EnterpriseNick.FB_WIDTH, EnterpriseNick.FB_HEIGHT);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_1X2 : Display.SCALE_1;
    }

    @Override
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return new jemu.core.device.tape.TapeDeck(this, tape::isInserted, "wav")
                .transport(
                        () -> tape.paused = false,
                        () -> tape.paused = true,
                        tape::rewind,
                        tape::eject)
                .name(tape::getName)
                .progress(tape::percent)
                .status(
                        () ->
                                tape.paused
                                        ? "Paused"
                                        : tape.isMotorOn()
                                                ? "Playing"
                                                : "Ready / software-controlled motor");
    }
}
