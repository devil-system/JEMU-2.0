/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Coordinates Amstrad PCW16 hardware, input and machine execution.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw16;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import jemu.core.cpu.Processor;
import jemu.core.cpu.Z80;
import jemu.core.device.storage.floppy.DiscImage;
import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.storage.floppy.UPD765A;
import jemu.core.device.Computer;
import jemu.core.device.DeviceMapping;
import jemu.core.device.memory.Memory;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.sound.SoundUtil;
import jemu.ui.Display;
import jemu.util.diss.Disassembler;
import jemu.util.diss.DissZ80;

/**
 * Amstrad PcW16 (Anne, 1995): 16 MHz Z80 inside the Anne ASIC, up to 2 MB DRAM, 1-2 MB flash-file
 * memory, 640x480 roller-RAM video, a Winbond Super-I/O chip providing PC-style peripherals (765
 * FDC, two 16550 UARTs, LPT) and a serial AT keyboard.
 *
 * <p>Modelled after MAME's pcw16 driver (Kevin Thacker, from Cliff Lawson's ASIC documentation) and
 * John Elliott's ANNE; see reference/pcw16/. Phase 1: CPU, banking, ASIC ports, RTC, beeper and
 * video.
 */
public final class PCW16 extends Computer {
    public static final int CLOCK_HZ = 16000000;
    private static final int CYCLES_PER_FRAME = CLOCK_HZ / 50;
    /* MAME fires the display timer every 5830 us; the RTC ticks at 256 Hz. */
    /* MAME drives its interrupt counter with 16 timer callbacks per frame
     * (counter 0..15, ~800 Hz).  NOTE: the old expression
     * "CLOCK_HZ * 5830 / 1000000" overflows int (93.28e9 -> -1209280512,
     * /1e6 -> -1209): the tick then fired every cycle until videoTick
     * overflowed and the display interrupt was dead for minutes. */
    private static final int CYCLES_PER_VIDEO_TICK = CYCLES_PER_FRAME / 16;
    private static final int CYCLES_PER_RTC_TICK = CLOCK_HZ / 256;
    /* MAME vblank time 2500 us ("not accurate"). */
    /* ANNE onAsicTimer: a 900 Hz base tick advances an 18-step phase wheel;
     * the first three steps of every 50 Hz frame are the vertical-retrace
     * window (F8 bit 2).  Rosanne samples that bit from the 300 Hz display
     * interrupt to drive its system jiffy, so the window must have the real
     * ~17% duty - a few microseconds of "vblank" are never observed. */
    private static final int CYCLES_PER_TICK900 = CLOCK_HZ / 900;
    private static final int RETRACE_STEPS = 18;
    private static final int RETRACE_ACTIVE = 3;
    private static final int INTERRUPT_MASK = 1;
    private static final int FDC_MASK = 2;
    private static final int AUDIO_TEST = 0x40000000;

    /* System status register bits (port F8 read). */
    private static final int STATUS_DISPLAY = 1 << 0;
    private static final int STATUS_KEYBOARD = 1 << 1;
    private static final int STATUS_VSYNC = 1 << 2;
    private static final int STATUS_SERIAL2 = 1 << 3;
    private static final int STATUS_SERIAL1 = 1 << 4;
    private static final int STATUS_FDC = 1 << 6; /* ANNE AnneAsic fdcIsr: m_inf8 |= 0x40 */

    private final PCW16Memory memory = new PCW16Memory();
    private final PCW16Video video = new PCW16Video(memory);
    final PCW16Keyboard keyboard = new PCW16Keyboard();
    private final PCW16Serial serial = new PCW16Serial();
    private final PCW16Mouse mouse = new PCW16Mouse(this);

    PCW16Serial serial() {
        return serial;
    }

    PCW16Mouse mouse() {
        return mouse;
    }

    private final UPD765A fdc = new PCW16FDC();
    private final Drive[] drives = new Drive[2];
    private final PCW16Z80 z80 = new PCW16Z80();

    /** Queues the edge-triggered FDC NMI until the instruction boundary. */
    private final class PCW16Z80 extends Z80 {
        PCW16Z80() {
            super(CLOCK_HZ);
        }

        @Override
        public void step() {
            if (fdcNmiPending) {
                fdcNmiPending = false;
                nmi();
            }
            super.step();
        }

        @Override
        protected void interruptNotify() {
            intAckCount++;
            clearInterrupt(INTERRUPT_MASK);
        }

        /* Note: the shared Z80 core decodes DD/FD 2E dd through swapDDFD
         * (L <- dd, IX low byte <- dd) instead of the documented
         * LD L,(IX/IY+d).  The PCW16 boot ROM provably RELIES on that
         * behaviour: its directory walk at 0x20C9/0x20D9 ("LD L,(IX+60)",
         * "LD L,(IX+40)") uses the side effect to step IX from entry to
         * entry of the rescue disc's PCW folder ([., ., CATALOG, SYSTEM]).
         * Anne's gate-array Z80 evidently matches the core here, so PCW16
         * must keep the shared semantics - do NOT "fix" 0x2E locally. */
    }

    private final SoundPlayer beeper = SoundUtil.getSoundPlayer(false);
    private final Disassembler disassembler = new DissZ80();

    private int clock;
    int intAckCount;
    int f7ReadCount;
    long cycleCalls;

    int rtcFrac() {
        return rtc256ths;
    }

    int rtcCtl() {
        return rtcControl;
    }

    int fdcCycleFails;
    long postFdcCalls;
    long postTick900Calls;
    long postKbCalls;
    long postRtcCalls;
    private int rtcTick;
    private int tick900;
    private int asicTimerCount;
    private int kbTick;

    private int retracePhase;
    private int audioCount;
    private int audioAdd;
    private boolean beeperOn;

    private int systemStatus;
    private int interruptCounter;
    private int fdcInterruptMode = 2; // 0=NMI 1=INT 2=disconnected
    private boolean fdcNmiPending;
    private boolean fdcNmiHeld;
    private boolean fdcIrqHeld;
    private int dor;
    private boolean fdcInReset = true;

    /* RTC registers (MAME machine_reset defaults). */
    private int rtcControl = 1;
    private int rtc256ths;
    private int rtcSeconds;
    private int rtcMinutes;
    private int rtcHours;
    private int rtcDays = 1;
    private int rtcMonths = 1;
    private int rtcYears;
    private int rtcDaysMax;

    public PCW16(String name) {
        super(name);
        setBasePath("pcw16");
        audioAdd = beeper.getClockAdder(AUDIO_TEST, CLOCK_HZ);
        drives[0] = new PCW16Drive();
        drives[1] = new PCW16Drive();
        fdc.setDrive(0, drives[0]);
        fdc.setDrive(1, drives[1]);
        fdc.setInterruptDevice(this, FDC_MASK);
        z80.setMemoryDevice(memory);
        z80.addInputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));
        z80.setCycleDevice(this);
    }

    @Override
    public void initialise() {
        byte[] dump = getRom(romPath + System.getProperty("pcw16.romFile", "pcw045.sys"));
        if (dump != null) {
            if (Boolean.getBoolean("pcw16.factory")) {
                /* "flash lost" scenario: bootstrap survived, OS area erased;
                 * the ROM's rescue-disc reinstall path takes over. */
                memory.setBootstrapDump(dump);
            } else {
                memory.setRomDump(dump);
                String f0 = System.getProperty("pcw16.flash0");
                if (f0 != null) {
                    try {
                        memory.loadFlash0(
                                java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(f0)));
                    } catch (java.io.IOException e) {
                        System.out.println("flash0 load failed: " + e);
                    }
                }
            }
        }
        /* Like real flash chips, the machine state survives power-off:
         * a saved state (installed OS, user settings, system data) is
         * restored at power-on and written back at shutdown whenever the
         * OS programmed the flash during the session. */
        /* Persistent machine state lives in the system's file folder,
         * the same place JEMU keeps floppy images (PC486 keeps its
         * BIOS.MEM there as well). */
        flashFile =
                java.nio.file.Paths.get(
                        System.getProperty("pcw16.flashFile", filePath + "pcw16.flash"));
        if (!Boolean.getBoolean("pcw16.factory") && java.nio.file.Files.exists(flashFile)) {
            if (memory.loadFlash(flashFile)) {
                System.out.println("PCW16 flash state restored from " + flashFile);
            }
        }
        String f0b = System.getProperty("pcw16.flash0");
        if (f0b != null) {
            try {
                memory.loadFlash0(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(f0b)));
            } catch (java.io.IOException e) {
                System.out.println("flash0 load failed: " + e);
            }
        }
        Runtime.getRuntime().addShutdownHook(new Thread(this::saveFlashState, "pcw16-flash-save"));
        setTimer(beeper);
        super.initialise();
        beeper.play();
    }

    private java.nio.file.Path flashFile;

    private synchronized void saveFlashState() {
        if (flashFile != null && memory.flashDirty()) {
            try {
                java.nio.file.Path parent = flashFile.toAbsolutePath().getParent();
                if (parent != null) {
                    java.nio.file.Files.createDirectories(parent);
                }
                memory.saveFlash(flashFile);
                System.out.println("PCW16 flash state saved to " + flashFile);
            } catch (java.io.IOException e) {
                System.out.println("PCW16 flash save failed: " + e);
            }
        }
    }

    @Override
    public void dispose() {
        saveFlashState();
        super.dispose();
    }

    @Override
    public void reset() {
        clock = 0;
        asicTimerCount = 0;
        rtcTick = 0;
        audioCount = 0;
        beeperOn = false;
        beeper.resync();
        systemStatus = 0;
        interruptCounter = 0;
        fdcInterruptMode = 2;
        rtcControl = 1;
        rtc256ths = 0;
        /* A real PCW16 keeps battery-backed time; Rosanne pops its
         * "type the time or date" setup dialog when the clock reads as
         * never-set, so power on with a plausible date like a machine
         * that has been running in an office. */
        rtcSeconds = 0;
        rtcMinutes = 0;
        rtcHours = 12;
        rtcDays = 16;
        rtcMonths = 9;
        rtcYears = 26;
        rtcDaysMax = daysInMonth();
        memory.reset();
        video.reset();
        keyboard.reset();
        serial.reset();
        mouse.reset();
        dor = 0;
        fdcInReset = true;
        fdcNmiPending = false;
        fdcNmiHeld = false;
        fdcIrqHeld = false;
        fdc.reset();
        z80.reset();
        z80.clearInterrupt(INTERRUPT_MASK);
        z80.clearInterrupt(FDC_MASK);
        if (timer != null) {
            startCycles = z80.getCycles();
        }
    }

    @Override
    public void cycle() {
        cycleCalls++;
        clock++;
        /* 1200 baud 8N1 = 120 bytes/s (MAME hlemouse set_rate(1'200)). */
        if (++mouseByteAcc >= CLOCK_HZ / 120) {
            mouseByteAcc = 0;
            mouse.serialTick();
        }
        long nowC = z80.getCycles();
        if (autoPulseStart >= 0 && nowC >= autoPulseStart) {
            autoPulseStart = -1;
            autoPulseUntil = nowC + 2L * CLOCK_HZ;
            applyRI();
            System.out.println("PCW16: automatic power pulse");
        }
        if (autoPulseUntil >= 0 && nowC >= autoPulseUntil) {
            autoPulseUntil = -1;
            applyRI();
        }
        try {
            fdc.cycle();
        } catch (Throwable fdcEx) {
            fdcCycleFails++;
        }
        postFdcCalls++;
        audioCount += audioAdd;
        if (audioCount >= AUDIO_TEST) {
            audioCount -= AUDIO_TEST;
            beeper.writeMono(beeperOn ? 0xff : 0x00);
        }
        if (++tick900 >= CYCLES_PER_TICK900) {
            tick900 -= CYCLES_PER_TICK900;
            if (++retracePhase >= RETRACE_STEPS) {
                retracePhase = 0;
            }
            /* ANNE AnneAsic::onAsicTimer (900 Hz base): every third call is
             * the "300 Hz signal" that advances the F7 saturating counter
             * and raises the display-interrupt bit.  Firing it at the old
             * 800 Hz MAME rate swamped Rosanne with 2.7x too many
             * interrupts and its scheduler never reached its tasks. */
            if (++asicTimerCount >= 3) {
                asicTimerCount = 0;
                if (interruptCounter != 15) {
                    interruptCounter++;
                }
                /* ANNE gates this on iff1 (one-shot); Rosanne's early code
                 * runs with DI and polls the bit, so keep it level-style:
                 * the bit is set unconditionally and dropped by the F7
                 * read. */
                systemStatus |= STATUS_DISPLAY;
                refreshInterrupts();
            }
        }
        postTick900Calls++;
        if (++kbTick >= CLOCK_HZ / 500) {
            kbTick -= CLOCK_HZ / 500;
            keyboard.tick();
        }
        postKbCalls++;
        rtcTick++;
        if (rtcTick >= CYCLES_PER_RTC_TICK) {
            rtcTick -= CYCLES_PER_RTC_TICK;
            rtcTick256();
        }
        postRtcCalls++;
        if (clock >= CYCLES_PER_FRAME) {
            clock -= CYCLES_PER_FRAME;
            video.frame();
            if (display != null && frameSkip == 0) {
                display.updateImage(false);
            }
            syncProcessor();
        }
    }

    /** 256 Hz RTC advance (MAME rtc_timer_callback). */
    private void rtcTick256() {
        /* The 256 Hz fraction counter free-runs; Rosanne's init waits
         * against port F9 and stalls forever if it is gated off. */
        {
            int fraction = rtc256ths + 1;
            rtcSeconds += fraction >> 8;
            rtc256ths = fraction & 0xff;
        }
        if (rtcSeconds > 59) {
            rtcSeconds = 0;
            rtcMinutes++;
            if (rtcMinutes > 59) {
                rtcMinutes = 0;
                rtcHours++;
                if (rtcHours > 23) {
                    rtcHours = 0;
                    rtcDays++;
                    if (rtcDays > rtcDaysMax) {
                        rtcDays = 1;
                        rtcMonths++;
                        if (rtcMonths > 12) {
                            rtcMonths = 1;
                            rtcYears = (rtcYears + 1) & 0x7f;
                        }
                        rtcDaysMax = daysInMonth();
                    }
                }
            }
        }
    }

    private int daysInMonth() {
        switch (rtcMonths) {
            case 1:
            case 3:
            case 5:
            case 7:
            case 8:
            case 10:
            case 12:
                return 31;
            case 4:
            case 6:
            case 9:
            case 11:
                return 30;
            case 2:
                return (rtcYears & 3) == 0 ? 29 : 28;
            default:
                return 0;
        }
    }

    /** F8 status: display/serial/fdc flags, keyboard int and vsync. */
    private int statusBits() {
        int status = systemStatus;
        if (keyboard.isInterrupt()) {
            status |= STATUS_KEYBOARD;
        }
        if (fdcIrqHeld) {
            /* ANNE AnneAsic::fdcIsr raises exactly this bit (0x40) while the
             * FDC has a byte/result pending; reading the data register drops
             * it again (per-byte handshake the boot ROM drain relies on). */
            status |= STATUS_FDC;
        }
        if (retracePhase < RETRACE_ACTIVE) {
            status |= STATUS_VSYNC;
        }
        if (serial.interruptPending(0)) {
            status |= 0x10; // UART1 (mouse) interrupt, MAME com_interrupt_1
        }
        if (serial.interruptPending(1)) {
            status |= 0x08; // UART2 interrupt, MAME com_interrupt_2
        }
        return status;
    }

    @Override
    public void setInterrupt(int mask) {
        fdcIrqHeld = true;
        if (fdcInterruptMode == 0 && !fdcNmiHeld) {
            fdcNmiPending = true;
            fdcNmiHeld = true;
        } else if (fdcInterruptMode == 1) {
            z80.setInterrupt(FDC_MASK);
        }
    }

    @Override
    public void clearInterrupt(int mask) {
        fdcIrqHeld = false;
        fdcNmiHeld = false;
        z80.clearInterrupt(FDC_MASK);
    }

    void refreshInterrupts() {
        /* ANNE AnneAsic::refreshInts: the CPU interrupt line follows only
         * the keyboard and serial-1 bits (0x12); the 300 Hz/display bit is
         * status-only and polled by Rosanne. The FDC reaches the CPU through
         * its own F8-selected mode, never via this line. */
        if ((statusBits() & ~(STATUS_VSYNC | STATUS_FDC)) != 0) {
            z80.setInterrupt(INTERRUPT_MASK);
        } else {
            z80.clearInterrupt(INTERRUPT_MASK);
        }
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        video.setDisplay(value);
        mouse.setDisplay(value);
    }

    @Override
    public int readPort(int port) {
        int low = port & 0xff;
        boolean ioTr =
                Boolean.getBoolean("pcw16.ioTrace") && (low < 0xe0 || low == 0xf4 || low == 0xf5);

        if (Boolean.getBoolean("pcw16.rtcTrace") && low >= 0xf9) {
            System.out.printf("RTC R %02X%n", low);
        }
        if ((low >= 0x20 && low <= 0x2f) || (low >= 0x38 && low <= 0x3a)) {
            if (low == 0x2e) {
                /* The boot ROM's rescue loop hammers the power-switch
                 * line millions of times per second; a running Rosanne
                 * only polls it a few times per second.  The rate tells
                 * the two states apart. */
                port2eReads++;
                long now = z80.getCycles();
                if (now - port2eWindowStart >= CLOCK_HZ) {
                    rescueWaitSeen = port2eReads > 100000;
                    port2eReads = 0;
                    port2eWindowStart = now;
                }
            }
            int v = serial.read(low);
            if (ioTr && (low == 0x2e || low == 0x26)) {
                System.out.printf("IO R %02X %02X%n", low, v);
            }
            return v;
        }
        switch (low) {
            case 0x1c:
                { // MSR
                    int v = fdcInReset ? 0x00 : fdc.readPort(0);
                    if (ioTr) System.out.printf("IO R %02X %02X%n", low, v);
                    return v;
                }
            case 0x1d:
                { // data
                    int v = fdcInReset ? 0xff : fdc.readPort(1);
                    if (ioTr) System.out.printf("IO R %02X %02X%n", low, v);
                    return v;
                }
            case 0x1f:
                { // DIR: bit 7 = disk change
                    int dir = 0x00;
                    Drive d = drives[dor & 1];
                    if (d.hasDiskChanged()) {
                        dir |= 0x80;
                    }
                    return dir;
                }
            case 0xf0:
            case 0xf1:
            case 0xf2:
            case 0xf3:
                return memory.readBankRegister(low & 3);
            case 0xf4:
                {
                    int v = keyboard.readData();
                    if (ioTr) System.out.printf("IO R F4 %02X%n", v);
                    return v;
                }
            case 0xf5:
                {
                    int v = keyboard.readStatus();
                    if (ioTr) System.out.printf("IO R F5 %02X%n", v);
                    return v;
                }
            case 0xf7:
                {
                    f7ReadCount++;
                    int data = interruptCounter;
                    interruptCounter = 0;
                    systemStatus &= ~STATUS_DISPLAY;
                    refreshInterrupts();
                    return data;
                }
            case 0xf8:
                return statusBits();
            case 0xf9:
                return rtc256ths;
            case 0xfa:
                return rtcSeconds;
            case 0xfb:
                return rtcMinutes;
            case 0xfc:
                return rtcHours;
            case 0xfd:
                return rtcDays;
            case 0xfe:
                return rtcMonths;
            case 0xff:
                /* Bit 7 mirrors the "RTC invalid" state: halt bit inverted. */
                return (rtcYears & 0x7f) | (((rtcControl & 1) << 7) ^ 0x80);
            default:
                return 0xff;
        }
    }

    @Override
    public void writePort(int port, int value) {
        int low = port & 0xff;
        value &= 0xff;
        if (Boolean.getBoolean("pcw16.ioTrace")
                && (low < 0xe0 || low >= 0xf8 || low == 0xf4 || low == 0xf5)) {
            System.out.printf("IO W %02X %02X%n", low, value);
        }
        if (Boolean.getBoolean("pcw16.bankTrace") && low >= 0xf0 && low <= 0xf3) {
            System.out.printf("BANK %X %02X%n", low & 3, value);
        }
        if ((low >= 0x20 && low <= 0x2f) || (low >= 0x38 && low <= 0x3a)) {
            serial.write(low, value);
            return;
        }
        switch (low) {
            case 0x1a:
                { // DOR
                    boolean wasReset = fdcInReset;
                    dor = value;
                    fdcInReset = (value & 0x04) == 0;
                    if (wasReset && !fdcInReset) {
                        fdc.softReset();
                    }
                    drives[0].setActive((value & 0x10) != 0);
                    drives[1].setActive((value & 0x20) != 0);
                    break;
                }
            case 0x1d: // data
                if (!fdcInReset) {
                    fdc.writePort(1, value);
                }
                break;
            case 0x1f: // CCR: motor rate, ignored
                break;
            case 0xe0:
            case 0xe1:
            case 0xe2:
            case 0xe3:
            case 0xe4:
            case 0xe5:
            case 0xe6:
            case 0xe7:
            case 0xe8:
            case 0xe9:
            case 0xea:
            case 0xeb:
            case 0xec:
            case 0xed:
            case 0xee:
            case 0xef:
                video.setPaletteEntry(low & 0x0f, value);
                break;
            case 0xf0:
            case 0xf1:
            case 0xf2:
            case 0xf3:
                memory.writeBankRegister(low & 3, value);
                break;
            case 0xf4:
                keyboard.writeData(value);
                break;
            case 0xf5:
                keyboard.writeControl(value);
                break;
            case 0xf7:
                video.setVideoControl(value);
                break;
            case 0xf8:
                systemControl(value);
                break;
            case 0xf9:
                rtcControl = value;
                rtcDaysMax = daysInMonth();
                break;
            case 0xfa:
                rtcSeconds = value;
                break;
            case 0xfb:
                rtcMinutes = value;
                break;
            case 0xfc:
                rtcHours = value;
                break;
            case 0xfd:
                rtcDays = value;
                break;
            case 0xfe:
                rtcMonths = value;
                rtcDaysMax = daysInMonth();
                break;
            case 0xff:
                rtcYears = value & 0x7f;
                rtcDaysMax = daysInMonth();
                break;
            default:
                break;
        }
    }

    /** Port F8 write: ASIC function codes (MAME pcw16_system_control_w). */
    private void systemControl(int value) {
        switch (value & 0x0f) {
            case 0x02:
                fdcInterruptMode = 0;
                break; // FDC int -> NMI
            case 0x03:
                fdcInterruptMode = 1;
                break; // FDC int -> INT
            case 0x04:
                fdcInterruptMode = 2;
                break; // disconnected
            case 0x05:
                fdc.terminalCount();
                break;
            case 0x06:
                fdc.terminalCount();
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

    /**
     * The soft power switch; on real hardware wired to UART2 ring indicator (ANNE
     * AnneSerial::setPower). The rescue path waits for it.
     */
    private boolean manualPower;

    private long autoPulseStart = -1;
    private long autoPulseUntil = -1;
    private int mouseByteAcc;
    private long port2eReads;
    private long port2eWindowStart;
    private boolean rescueWaitSeen;

    public void setPowerSwitch(boolean pressed) {
        /* active low: ANNE powerPress() -> setPower(true) -> RI cleared */
        manualPower = pressed;
        applyRI();
    }

    private void applyRI() {
        boolean pressed = manualPower || (autoPulseUntil >= 0 && z80.getCycles() < autoPulseUntil);
        serial.setRingIndicator(!pressed);
    }

    @Override
    public void keyPressed(KeyEvent e) {
        /* The soft power switch is a physical switch on the real machine,
         * not a keyboard key.  F12 is JEMU's global reset shortcut
         * (Computer.processKeyEvent), so the switch hangs off Pause,
         * which no JEMU function uses. */
        if (e.getKeyCode() == KeyEvent.VK_PAUSE) {
            setPowerSwitch(true);
            refreshInterrupts();
            return;
        }
        keyboard.hostKeyPressed(e);
        refreshInterrupts();
    }

    @Override
    public void keyReleased(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.VK_PAUSE) {
            setPowerSwitch(false);
            refreshInterrupts();
            return;
        }
        keyboard.hostKeyReleased(e);
        refreshInterrupts();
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
    public void setPalette(int index) {}

    @Override
    public int getBorderColor() {
        return 0;
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return new Dimension(PCW16Video.WIDTH, PCW16Video.HEIGHT);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        /* 640x480 needs no scaling on modern screens. */
        return Display.SCALE_1;
    }

    /**
     * Drive that notices media changes: inserting the rescue disc while the boot ROM waits for it
     * must act like the real machine's "insert disc, press power switch" sequence, so a disc change
     * during the rescue wait issues the power pulse automatically.
     */
    private final class PCW16Drive extends Drive {
        PCW16Drive() {
            super(2);
        }

        @Override
        public void setDisc(int heads, DiscImage value) {
            super.setDisc(heads, value);
            discInserted();
        }
    }

    private void discInserted() {
        if (rescueWaitSeen && autoPulseStart < 0 && autoPulseUntil < 0) {
            /* like the real-machine routine: insert disc, then press the
             * power switch - the pulse follows the insertion delayed */
            autoPulseStart = z80.getCycles() + 3L * CLOCK_HZ;
            System.out.println(
                    "PCW16: disc change during rescue wait -> automatic power pulse scheduled");
        }
    }

    @Override
    public Drive[] getFloppyDrives() {
        return drives;
    }

    /**
     * GUI file insertion: mounts a raw 1.44 MB PC-style image (the rescue/install discs, MS-DOS
     * geometry) into drive A, exactly as the boot ROM's rescue path expects it.
     */
    public void mountFloppy(int slot, String path) throws Exception {
        if (slot < 0 || slot >= drives.length || drives[slot] == null)
            throw new java.io.IOException("Floppy not enabled: " + slot);
        drives[slot].setDisc(Drive.BOTH_HEADS, new PCW16DiscImage(path, getFile(path)));
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        byte[] data = getFile(name);
        if (data == null || data.length == 0) {
            throw new Exception("Unable to load PCW16 disk image: " + name);
        }
        drives[0].setDisc(2, new PCW16DiscImage(name, data));
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }
}
