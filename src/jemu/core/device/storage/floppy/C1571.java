/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Commodore 1571 Disk Drive — standalone emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.storage.floppy;

import jemu.core.cpu.MC6502;
import jemu.core.device.Device;
import jemu.core.device.io.IECHost;
import jemu.core.device.io.M6526;
import jemu.core.device.io.VIA6522;
import jemu.core.device.memory.Memory;
import jemu.system.c64.D64DiscImage;
import jemu.system.c128.D71DiscImage;

import java.util.Arrays;

/**
 * Commodore 1571 Disk Drive — standalone emulation.
 *
 * <p>Memory map (drive-side): $0000-$07FF RAM (2 KiB, mirrored at $0800-$0FFF) $1800-$180F VIA1
 * (IEC bus interface) [mirrored to $1BFF] $1C00-$1C0F VIA2 (drive mechanics, GCR) [mirrored to
 * $1FFF] $2000-$23FF WD1770 (MFM controller stub) [mirrored to $3FFF] $4000-$400F CIA 6526 (fast
 * serial) [mirrored to $7FFF] $8000-$FFFF ROM (32 KiB)
 */
public class C1571 extends Drive {

    /** Read-only access to the existing drive processor for debugger observers. */
    public MC6502 getBoardProcessor() {
        return cpu;
    }

    private final DriveBoardActivity boardActivity = new DriveBoardActivity();

    public DriveBoardActivity getBoardActivity() {
        return boardActivity;
    }

    // ================================================================
    //  GCR encoding tables
    // ================================================================
    public static final int[] GCR = {
        0x0A, 0x0B, 0x12, 0x13, 0x0E, 0x0F, 0x16, 0x17,
        0x09, 0x19, 0x1A, 0x1B, 0x0D, 0x1D, 0x1E, 0x15
    };

    public static final int[] GCR_REV = {
        0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF,
        0xFF, 0x08, 0x00, 0x01, 0xFF, 0x0C, 0x04, 0x05,
        0xFF, 0xFF, 0x02, 0x03, 0xFF, 0x0F, 0x06, 0x07,
        0xFF, 0x09, 0x0A, 0x0B, 0xFF, 0x0D, 0x0E, 0xFF
    };

    // ================================================================
    //  Constants
    // ================================================================
    private static final int SYNC_COUNT = 5;
    private static final int SYNC_MARK = 0x1FF;
    private static final int GAP_BYTE = 0x55;
    private static final int HEADER_GAP_COUNT = 9;
    private static final int DATA_GAP_COUNT = 8;
    private static final int GCR_SECTOR_SIZE = 512;

    protected static final int DEFAULT_MAX_TRACKS = 42;
    protected static final int MAX_SECTORS = 21;

    /** Drive-CPU clock rate (1 MHz). */
    public static final int CPU_CYCLES = 1_000_000;

    public static final int CPU_CYCLES_TURBO = 20_000_000;

    // ================================================================
    //  Hardware components
    // ================================================================
    protected final IECHost host;
    protected final MC6502 cpu;
    protected final DriveMemory memory;
    protected VIA6522 via1;
    protected VIA6522 via2;

    /**
     * CIA 6526 mapped at $4000-$400F. Handles fast serial (SP/CNT lines) and parallel cable. VICE:
     * cia1571d.c
     */
    private M6526 cia1571;

    // ================================================================
    //  ROM / RAM
    // ================================================================
    /**
     * 2 KiB RAM, mirrored from $0000-$07FF to $0800-$0FFF. VICE uses DRIVE_RAM_SIZE=0x10000 but
     * only 2K is real RAM for 1571.
     */
    protected final byte[] ram = new byte[0x0800];

    /** 32 KiB ROM, mapped at $8000-$FFFF. */
    protected byte[] rom = new byte[0x8000];

    protected int romBase = 0x8000;
    protected int maxTracks = 70; // 35 tracks × 2 sides

    // ================================================================
    //  Configuration
    // ================================================================
    private final int deviceNumber;
    private boolean enabled = true;
    private boolean debug = false;
    private boolean iecTrace = false;
    protected boolean isWarp = false;

    // ================================================================
    //  IEC bus state
    // ================================================================
    private boolean lastBusAtn = false;
    private boolean lastBusClock = false;
    private boolean lastBusData = false;
    private boolean driveClkLow = false;
    private boolean driveDataLow = false;

    // ================================================================
    //  Disk state
    // ================================================================
    protected D64DiscImage disk = null;
    private boolean diskChanged = false;
    private int mediaChangeCycles;
    private boolean replacingMedia;
    private boolean writeProtected = false;

    // ================================================================
    //  Head / stepper
    // ================================================================
    /** Current side: 0 = side 1 (tracks 1-35), 1 = side 2 (tracks 36-70). */
    protected int side = 0;

    protected int stepperPhase = 0;
    protected int stepperHalfTrack = 2;
    protected int currentTrack = 1;

    // ================================================================
    //  Sector read/write state
    // ================================================================
    protected int currentSector = 0;
    protected int[] gcrSector = new int[GCR_SECTOR_SIZE];
    protected int sectorLength = 0;
    protected int sectorPos = 0;
    protected int diskDataIn = 0;

    // ================================================================
    //  Drive mechanics
    // ================================================================
    protected boolean motorOn = false;
    protected boolean ledOn = false;
    protected boolean syncActive = false;
    protected boolean writeMode = false;
    protected boolean byteReadyLevel = false;
    protected boolean byteReadyEnabled = false;

    protected int currentWriteByte = -1;
    protected boolean writeLatchReady = false;
    protected int bytesWritten = 0;
    protected boolean sectorDirty = false;
    protected int writeStartPos = -1;

    // ================================================================
    //  GCR sector cache
    // ================================================================
    protected int[][][] gcrCache = new int[maxTracks + 1][MAX_SECTORS][];

    // ================================================================
    //  Timing
    // ================================================================
    private double cycleAccumulator = 0.0;
    private long targetCycles = 0;
    private int iecOutputLatch;
    private int iecPending1, iecPending2;
    private long iecPendingCycle1, iecPendingCycle2;
    private long currentMillis = System.currentTimeMillis();
    private long nextDiskByteCycle = 0;
    private double clockRatio = 1.0;

    // ================================================================
    //  1571-specific state
    // ================================================================
    /** 2 MHz mode flag. VIA1 Port A, Bit 5 — set by 1571 ROM for double-speed operation. */
    private boolean doubleSpeed = false;

    /**
     * WD1770 register file (4 registers). VICE: wd1770.c — minimal stub sufficient for 1571 ROM
     * init. Reg 0: Status/Command Reg 1: Track register Reg 2: Sector register Reg 3: Data register
     */
    private final int[] wd1770 = new int[4];

    /**
     * WD1770 status bits. Bit 7: Motor On (MO) Bit 6: Write Protect (WP) / Record Type (RT) Bit 5:
     * Head Loaded (HLD) / Record Not Found Bit 4: Seek Error / RNF Bit 3: CRC Error Bit 2: Track 0
     * / Lost Data Bit 1: Index / DRQ Bit 0: Busy
     */
    private int wd1770Status = 0x00; // Not busy, ready

    private int wd1770BusyReads = 0;

    // ================================================================
    //  Fast serial interface state
    // ================================================================
    /** Byte received by drive from host via CIA2 SP → CIA1571 SP. */
    private int fastSerialByteFromHost = 0;
    /** Byte sent by drive to host via CIA1571 SP → CIA2 SP. */
    private int fastSerialByteFromDrive = 0;

    private boolean fastSerialDriveHasByte = false;
    private boolean fastSerialHostHasByte = false;
    /**
     * Fast serial direction flag. VIA1 PA1: true = drive sends (output), false = drive receives
     * (input). VICE: via1d1541.c store_pra()
     */
    private boolean fastSerialDriveOutput = true;

    // ================================================================
    //  Constructor
    // ================================================================
    public C1571(IECHost host, int deviceNumber) {
        super(1);
        this.name = "C1571 Disk Drive";
        this.host = host;
        this.deviceNumber = deviceNumber;

        cpu = new MC6502(CPU_CYCLES);
        memory = new DriveMemory();
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);

        setupVIAs();
        setupCIA1571();
        reset();
    }

    // ================================================================
    //  VIA setup
    // ================================================================
    private void setupVIAs() {
        Device irqHandler =
                new Device("1571 IRQ Handler") {
                    @Override
                    public void setInterrupt(int mask) {
                        updateCPUIRQ();
                    }

                    @Override
                    public void clearInterrupt(int mask) {
                        updateCPUIRQ();
                    }
                };

        // ---- VIA1: IEC serial bus ($1800-$180F) ----
        // VICE: via1d1541.c
        via1 =
                new VIA6522("1571 VIA1") {
                    @Override
                    protected int readPortA() {
                        int ora = getORA();
                        int ddra = getDDRA();
                        // Output bits from ORA, input bits from bus
                        return (ora & ddra) | (getVIA1PortAInput() & ~ddra);
                    }

                    @Override
                    protected void writePortA() {
                        onVIA1PortAWrite(getORA() & 0xFF);
                    }

                    @Override
                    protected int readPortB() {
                        int orb = getORB();
                        int ddrb = getDDRB();
                        return (orb & ddrb) | (getVIA1PortBInput() & ~ddrb);
                    }

                    @Override
                    protected void writePortB() {
                        queueIECOutput();
                        updateIEC();
                    }
                };
        via1.setInterruptDevice(irqHandler, 1);

        // ---- VIA2: drive mechanics & disk data ($1C00-$1C0F) ----
        // VICE: via2d.c
        via2 =
                new VIA6522("1571 VIA2") {
                    @Override
                    protected int readPortA() {
                        // Port A = GCR data bus (read from disk)
                        int ora = getORA();
                        int ddra = getDDRA();
                        int value = (ora & ddra) | (diskDataIn & ~ddra);
                        byteReadyLevel = false;
                        return value;
                    }

                    @Override
                    protected int readPortB() {
                        int orb = getORB();
                        int ddrb = getDDRB();
                        int value = (orb & ddrb) | (getVIA2PortBInput() & ~ddrb);
                        byteReadyLevel = false;
                        return value;
                    }

                    @Override
                    protected void writePortB() {
                        updateDriveControl();
                        byteReadyLevel = false;
                    }

                    @Override
                    protected void writePortA() {
                        // Capture byte to write to disk
                        currentWriteByte = getORA() & 0xFF;
                        writeLatchReady = true;
                        byteReadyLevel = false;
                    }
                };
        via2.setInterruptDevice(irqHandler, 2);
        via2.setCA2Handler(state -> setByteReadyEnabled(state));
        via2.setCB2Handler(state -> setReadWriteMode(state));
    }

    // ================================================================
    //  CIA 1571 setup  (VICE: cia1571d.c)
    // ================================================================
    private void setupCIA1571() {
        cia1571 =
                new M6526() {
                    /**
                     * store_sdr callback: called when the drive CPU writes to CIA SDR. In VICE this
                     * calls iec_fast_drive_write() which signals the host C128 CIA2 SP line that a
                     * byte is ready. VICE: cia1571d.c store_sdr()
                     */
                    protected void onSerialDataWrite(int value) {
                        if (!fastSerialDriveOutput) {
                            return;
                        }
                        fastSerialByteFromDrive = value & 0xFF;
                        fastSerialDriveHasByte = true;
                        log("Fast serial TX: $" + String.format("%02X", value & 0xFF));
                        // Notify host that a byte is available
                        if (host != null) {
                            host.fastSerialByteReady(value & 0xFF);
                        }
                    }
                };
        cia1571.setInterruptDevice(
                new Device("1571 CIA IRQ") {
                    @Override
                    public void setInterrupt(int mask) {
                        updateCPUIRQ();
                    }

                    @Override
                    public void clearInterrupt(int mask) {
                        updateCPUIRQ();
                    }
                },
                4);
    }

    // ================================================================
    //  ROM loading
    // ================================================================
    /**
     * Load the 1571 DOS ROM.
     *
     * <p>32 KiB (0x8000) → direct map to $8000-$FFFF. 16 KiB (0x4000) → map to $C000-$FFFF, mirror
     * to $8000-$BFFF. Smaller → tail-aligned at $FFFF.
     */
    public void loadROM(byte[] romData) {
        if (romData == null || romData.length == 0) {
            System.err.println("[1571] ERROR: ROM data is null or empty!");
            return;
        }

        Arrays.fill(rom, (byte) 0xFF); // Default: uninitialized = $FF

        if (romData.length >= 0x8000) {
            // Full 32K ROM
            System.arraycopy(romData, 0, rom, 0, 0x8000);
            System.out.println("[1571] Loaded 32K ROM (" + romData.length + " bytes)");
        } else if (romData.length >= 0x4000) {
            // 16K ROM: place at $C000-$FFFF, mirror to $8000-$BFFF
            System.arraycopy(romData, 0, rom, 0x4000, 0x4000);
            System.arraycopy(romData, 0, rom, 0x0000, 0x4000);
            System.out.println("[1571] Loaded 16K ROM (mirrored)");
        } else {
            // Smaller ROM: tail-align
            int offset = rom.length - romData.length;
            System.arraycopy(romData, 0, rom, offset, romData.length);
            System.out.println(
                    "[1571] Loaded "
                            + romData.length
                            + " byte ROM (tail-aligned at $"
                            + String.format("%04X", romBase + offset)
                            + ")");
        }

        // Verify reset vector is sensible
        int lo = rom[0x7FFC] & 0xFF; // $FFFC relative to romBase=$8000
        int hi = rom[0x7FFD] & 0xFF;
        int vector = lo | (hi << 8);
        System.out.println("[1571] Reset vector: $" + String.format("%04X", vector));

        if (vector < 0x8000) {
            System.err.println(
                    "[1571] WARNING: Reset vector $"
                            + String.format("%04X", vector)
                            + " points outside ROM! Check ROM file.");
        }

        cpu.reset();
    }

    // ================================================================
    //  Reset
    // ================================================================
    @Override
    public void reset() {
        iecOutputLatch = iecPending1 = iecPending2 = 0;
        iecPendingCycle1 = iecPendingCycle2 = 0;
        mediaChangeCycles = 0;
        replacingMedia = false;
        Arrays.fill(ram, (byte) 0);

        if (via1 != null) via1.reset();
        if (via2 != null) via2.reset();
        if (cia1571 != null) cia1571.reset();

        motorOn = false;
        ledOn = false;
        writeMode = false;
        syncActive = false;
        byteReadyLevel = false;
        byteReadyEnabled = false;
        sectorDirty = false;
        setActive(false);

        side = 0;
        stepperPhase = 0;
        stepperHalfTrack = 2; // VICE: drive_set_half_track(36, 0, drive) → half-track 36 = track 18
        currentTrack = 1;
        stepperHalfTrack = 36; // VICE reset position: half-track 36 = track 18
        currentTrack = 18;
        currentSector = 0;
        sectorPos = 0;
        bytesWritten = 0;
        currentWriteByte = -1;
        writeLatchReady = false;
        writeStartPos = -1;
        nextDiskByteCycle = 0;
        cycleAccumulator = 0.0;
        targetCycles = (cpu != null) ? cpu.getCycles() : 0;
        currentMillis = System.currentTimeMillis();

        doubleSpeed = false;
        if (cpu != null) cpu.setCyclesPerSecond(CPU_CYCLES);
        fastSerialByteFromHost = 0;
        fastSerialByteFromDrive = 0;
        fastSerialDriveHasByte = false;
        fastSerialHostHasByte = false;
        fastSerialDriveOutput = true;

        // WD1770 reset state: not busy, motor off
        Arrays.fill(wd1770, 0);
        wd1770Status = 0x00;
        wd1770BusyReads = 0;

        loadGcrSector();
        if (cpu != null) cpu.reset();
        log("Reset complete.");
    }

    // ================================================================
    //  Per-cycle hook  (called by drive CPU after each instruction)
    // ================================================================
    @Override
    public void cycle() {
        if (mediaChangeCycles > 0) mediaChangeCycles--;
        via1.cycle();
        via2.cycle();
        if (cia1571 != null) cia1571.cycle();
        tickDisk();
    }

    // ================================================================
    //  Host-driven execution
    // ================================================================
    public void setHostClockRate(int hostHz) {
        this.clockRatio = (double) CPU_CYCLES / (double) hostHz;
    }

    public void executeCycle() {
        if (!enabled) return;

        updateIEC();
        cycleAccumulator += clockRatio;
        if (doubleSpeed) {
            cycleAccumulator += clockRatio;
        }
        while (cycleAccumulator >= 1.0) {
            cycleAccumulator -= 1.0;
            targetCycles++;
            publishIECOutput();
            updateIEC();
            while (cpu.getCycles() < targetCycles) {
                if (iecReadIsInFuture()) break;
                long before = cpu.getCycles();
                cpu.step();
                if (cpu.getCycles() == before) cpu.cycle();
            }
        }
        updateIEC();
    }

    // ================================================================
    //  Warp mode
    // ================================================================
    public void setWarp(boolean warp) {
        this.isWarp = warp;
        cpu.setCyclesPerSecond(
                warp ? CPU_CYCLES_TURBO : (doubleSpeed ? CPU_CYCLES * 2L : CPU_CYCLES));
    }

    public boolean isTurbo() {
        return isWarp;
    }

    private boolean iecReadIsInFuture() {
        int pc = cpu.getPC();
        // Decode only RAM/ROM, never speculative I/O reads.
        if (pc >= 0x1000 && pc < romBase) return false;
        if (cpu.interruptPending != 0 && (cpu.getP() & 4) == 0) return false;
        switch (memory.readByte(pc)) {
            case 0x0d:
            case 0x2c:
            case 0x2d:
            case 0x4d:
            case 0x6d:
            case 0xac:
            case 0xad:
            case 0xae:
            case 0xcc:
            case 0xcd:
            case 0xec:
            case 0xed:
                int address =
                        memory.readByte((pc + 1) & 65535)
                                | (memory.readByte((pc + 2) & 65535) << 8);
                // Absolute reads sample their input on the fourth bus cycle.
                return (address & 0xfc0f) == 0x1800 && cpu.getCycles() + 3 > targetCycles;
            default:
                return false;
        }
    }

    private void queueIECOutput() {
        int value = 0x100 | (via1.getORB() & via1.getDDRB());
        // As on the 1541, publish only at the end of the write cycle.
        long at = cpu.getCycles() + 1;
        if (at <= targetCycles) {
            iecOutputLatch = value;
            return;
        }
        if (iecPending1 == 0) {
            iecPending1 = value;
            iecPendingCycle1 = at;
        }
        // At most two writes are ahead: RMW dummy and final write.
        else {
            iecPending2 = value;
            iecPendingCycle2 = at;
        }
    }

    private void publishIECOutput() {
        while (iecPending1 != 0 && iecPendingCycle1 <= targetCycles) {
            iecOutputLatch = iecPending1;
            iecPending1 = iecPending2;
            iecPendingCycle1 = iecPendingCycle2;
            iecPending2 = 0;
            iecPendingCycle2 = 0;
        }
    }

    // ================================================================
    //  IRQ management
    // ================================================================
    private void updateCPUIRQ() {
        boolean irq = false;

        if (via1 != null && (via1.getIFR() & 0x80) != 0) irq = true;
        if (via2 != null && (via2.getIFR() & 0x80) != 0) irq = true;
        if (cia1571 != null && (cia1571.getICR() & 0x80) != 0) irq = true;

        if (irq) cpu.setIRQ(0x02);
        else cpu.clearIRQ(0x02);
    }

    // ================================================================
    //  VIA1 Port A writes  (VICE: via1d1541.c store_pra)
    // ================================================================
    /**
     * VIA1 Port A is connected to: Bit 0: Side select (0=side 0, 1=side 1) — 1571 specific Bit 1:
     * Fast serial direction (0=receive, 1=send) Bit 2: (unused / device number select on some
     * variants) Bit 3: (unused) Bit 4: (unused) Bit 5: 2 MHz mode enable — 1571 specific Bit 6:
     * (unused) Bit 7: BYTE READY output (to CPU SO pin)
     *
     * <p>IMPORTANT: In the 1571 ROM, VIA1 PA is used for side select and 2MHz mode. The exact bit
     * positions were verified against the 1571 ROM disassembly and VICE source (via1d1541.c).
     */
    private void onVIA1PortAWrite(int value) {
        // VICE via1d1541.c: glue1571_side_set((byte >> 2) & 1, ...)
        int newSide = (value >>> 2) & 0x01;
        if (newSide != side) {
            log("Side change: " + side + " → " + newSide);
            if (sectorDirty) {
                commitWrite();
                sectorDirty = false;
            }
            side = newSide;
            currentSector = 0;
            sectorPos = 0;
            loadGcrSector();
        }

        // Bit 1: fast serial direction
        fastSerialDriveOutput = (value & 0x02) != 0;

        // Bit 5: 2 MHz double-speed mode
        boolean newDoubleSpeed = (value & 0x20) != 0;
        if (newDoubleSpeed != doubleSpeed) {
            doubleSpeed = newDoubleSpeed;
            cpu.setCyclesPerSecond(
                    isWarp ? CPU_CYCLES_TURBO : (doubleSpeed ? CPU_CYCLES * 2L : CPU_CYCLES));
            log("2 MHz mode: " + (doubleSpeed ? "ON" : "OFF"));
        }
    }

    private void setByteReadyEnabled(boolean enabled) {
        if (byteReadyEnabled == enabled) {
            return;
        }
        byteReadyEnabled = enabled;
        if (!enabled) {
            byteReadyLevel = false;
        }
    }

    private void setReadWriteMode(boolean reading) {
        boolean newWriteMode = !reading;
        if (newWriteMode != writeMode) {
            if (newWriteMode) {
                writeStartPos = sectorPos;
                log("Write mode ON at pos " + sectorPos);
            } else {
                if (sectorDirty) {
                    commitWrite();
                    sectorDirty = false;
                }
                writeStartPos = -1;
                log("Write mode OFF");
            }
            writeMode = newWriteMode;
        }
    }

    /**
     * VIA1 Port A input lines. Bit 7: BYTE READY, active low (0 = byte ready to read) Bit 0:
     * Track-0 sensor — low when on track 1 (half-track 2)
     */
    private int getVIA1PortAInput() {
        int input = 0xFF; // Default all high

        // Bit 7: BYTE READY — pulled low when a byte is ready
        // (The CPU reads this to know when to fetch diskDataIn)
        if (byteReadyLevel) input &= ~0x80; // Low = ready

        // Bit 0: Track-0 sensor (active low on track 1)
        if (stepperHalfTrack == 2) input &= ~0x01;

        return input & 0xFF;
    }

    // ================================================================
    //  VIA1 Port B  (IEC bus input lines)
    // ================================================================
    /**
     * VIA1 Port B IEC bus input mapping (1541/1571 compatible): Bit 0: DATA IN (from IEC bus,
     * inverted) Bit 2: CLK IN (from IEC bus, inverted) Bit 7: ATN IN (from IEC bus, inverted) Bit
     * 5-6: device number select (jumpers)
     *
     * <p>Note: IEC lines are active LOW on the bus. Here we pass the logical state (true = line
     * pulled low).
     */
    private int getVIA1PortBInput() {
        int pb = 0;
        // Active-high representation of active-low IEC lines
        if (lastBusData) pb |= 0x01;
        if (lastBusClock) pb |= 0x04;
        if (lastBusAtn) pb |= 0x80;
        // Device number select bits (jumper selectable)
        pb |= ((deviceNumber - 8) & 0x03) << 5;
        return pb & 0xFF;
    }

    // ================================================================
    //  VIA2 Port B  (drive mechanics input)
    // ================================================================
    /**
     * VIA2 Port B input mapping: Bit 4: Write protect tab (0 = protected, 1 = writable) Bit 7: SYNC
     * detected (0 = sync, 1 = no sync)
     *
     * <p>Both are active-LOW on the real hardware.
     */
    private int getVIA2PortBInput() {
        int pb = 0xFF;
        if (isWriteProtectSensorBlocked()) pb &= ~0x10;
        if (syncActive) pb &= ~0x80; // Bit 7 low = SYNC detected
        return pb & 0xFF;
    }

    // ================================================================
    //  IEC serial bus  (VICE: iecdrive.c, via1d1541.c)
    // ================================================================
    private void updateIEC() {
        int ddrb = via1.getDDRB();
        if (iecOutputLatch == 0) iecOutputLatch = 0x100 | (via1.getORB() & ddrb);
        int pbOut = iecOutputLatch & 0xff;

        int hostOutput = host.readIECOutput();
        boolean c64AtnLow = (hostOutput & 0x08) != 0;
        boolean c64ClkLow = (hostOutput & 0x10) != 0;
        boolean c64DataLow = (hostOutput & 0x20) != 0;

        // ATN acknowledge: drive pulls DATA low when ATN is asserted by host
        // and drive is not actively driving ATN
        boolean atnAck = (pbOut & 0x10) != 0;
        driveDataLow = (pbOut & 0x02) != 0 || (c64AtnLow && !atnAck);
        driveClkLow = (pbOut & 0x08) != 0;

        // Combined bus state (open-collector: any device can pull low)
        lastBusAtn = c64AtnLow;
        lastBusClock = c64ClkLow || driveClkLow;
        lastBusData = c64DataLow || driveDataLow;

        // ATN triggers CA1 on VIA1 (generates IRQ if enabled)
        via1.setCA1(lastBusAtn);
        boardActivity.iec(hostOutput, (driveClkLow ? 0x40 : 0) | (driveDataLow ? 0x80 : 0));
    }

    /** Returns drive-side IEC line states for the host to read. */
    public int getIECLines() {
        int lines = 0;
        if (driveClkLow) lines |= 0x40;
        if (driveDataLow) lines |= 0x80;
        return lines;
    }

    // ================================================================
    //  Drive control  (VIA2 Port B write)
    // ================================================================
    /**
     * VIA2 Port B output controls: Bit 0-1: Stepper motor phase (A/B coils) Bit 2: Motor on/off Bit
     * 3: LED on/off Bit 4: (unused on 1571, write enable on some variants) Bit 5: Density select
     * (speed zone) — used by rotation code
     */
    private void updateDriveControl() {
        int pb = via2.getORB();

        // Motor control (Bit 2)
        boolean newMotor = (pb & 0x04) != 0;
        if (newMotor != motorOn) {
            log("Motor " + (newMotor ? "ON" : "OFF"));
            motorOn = newMotor;
            if (newMotor) {
                Samples.MOTOR4.loop2();
            } else {
                Samples.MOTOR4.stop();
            }
        }

        // LED control (Bit 3)
        boolean newLed = (pb & 0x08) != 0;
        if (newLed != ledOn) {
            ledOn = newLed;
            setActive(ledOn);
        }

        // Stepper motor (Bits 0-1)
        processStepper(pb);
    }

    // ================================================================
    //  Stepper motor
    // ================================================================
    private void processStepper(int data) {
        int newPhase = data & 0x03;
        int diff = newPhase - stepperPhase;
        if (diff == 0) return;

        // Phase difference → head movement
        if (diff == 1 || diff == -3) {
            stepperHalfTrack++;
            Samples.TRACK4DOWN.stop();
            Samples.TRACK4UP.play();
        } else if (diff == -1 || diff == 3) {
            stepperHalfTrack--;
            Samples.TRACK4DOWN.play();
            Samples.TRACK4UP.stop();
        }

        stepperPhase = newPhase;
        stepperHalfTrack = Math.max(2, Math.min(stepperHalfTrack, DEFAULT_MAX_TRACKS * 2));

        int newTrack = Math.max(1, Math.min((stepperHalfTrack + 1) / 2, maxTracks));
        if (newTrack != currentTrack) {
            if (sectorDirty) {
                commitWrite();
                sectorDirty = false;
            }
            currentTrack = newTrack;
            currentSector = 0;
            sectorPos = 0;
            loadGcrSector();
        }

        long elapsed = System.currentTimeMillis() - currentMillis;
        currentMillis = System.currentTimeMillis();
        if (stepperHalfTrack % 2 == 0) {
            log("Track " + (stepperHalfTrack / 2) + " (" + elapsed + " ms)");
        } else {
            log("Half-Track " + (stepperHalfTrack / 2.0) + " (" + elapsed + " ms)");
        }
    }

    // ================================================================
    //  Disk byte timing  (VICE: rotation.c)
    // ================================================================
    private void tickDisk() {
        if (!motorOn) {
            nextDiskByteCycle = cpu.getCycles() + 10_000;
            return;
        }

        setByteReadyEnabled(via2.getCA2());
        setReadWriteMode(via2.getCB2());

        // Determine write mode from VIA2 PCR CA2 control
        // PCR bits 3-1: CA2 control. 000/001 = input, 110/111 = output low/high
        // Write mode = VIA2 CA2 low (PCR bits = 110 → output low)
        long now = cpu.getCycles();
        if (now >= nextDiskByteCycle) {
            if (nextDiskByteCycle == 0) {
                nextDiskByteCycle = now + getCyclesPerByte();
            } else {
                nextDiskByteCycle += getCyclesPerByte();
                processNextDiskByte();
            }
        }
    }

    /**
     * Returns cycles per GCR byte for the current track. VICE: rotation.c — speed zones match
     * 1541/1571 hardware. Track zones (for side 0; mirror for side 1): 1-17: Zone 3 (fastest,
     * outermost tracks) 18-24: Zone 2 25-30: Zone 1 31-35: Zone 0 (slowest, innermost tracks)
     */
    private int getCyclesPerByte() {
        int t = (currentTrack > 35) ? currentTrack - 35 : currentTrack;
        int cycles;
        if (t <= 17) cycles = 26;
        else if (t <= 24) cycles = 28;
        else if (t <= 30) cycles = 30;
        else cycles = 32;
        return doubleSpeed ? cycles * 2 : cycles;
    }

    protected int getSectorsPerTrack(int track) {
        if (track > 35) track -= 35;
        if (track <= 17) return 21;
        else if (track <= 24) return 19;
        else if (track <= 30) return 18;
        else return 17;
    }

    // ================================================================
    //  Disk byte processing
    // ================================================================
    private void processNextDiskByte() {
        // No readable track while media passes through the slot (as on 1541).
        if (mediaChangeCycles > 0) {
            syncActive = false;
            diskDataIn = GAP_BYTE;
            if (!writeMode) fireByteReady();
            return;
        }
        if (sectorLength <= 0) return;
        if (writeMode) processWriteByte();
        else processReadByte();
    }

    private void processReadByte() {
        if (sectorPos < 0 || sectorPos >= sectorLength) {
            advanceToNextSector();
            return;
        }

        int cell = gcrSector[sectorPos];
        boardActivity.gcr(false);
        if (cell == SYNC_MARK || cell > 0xFF) {
            syncActive = true;
            byteReadyLevel = false;
            diskDataIn = 0xFF;
            sectorPos++;
            if (sectorPos >= sectorLength) advanceToNextSector();
            return;
        }

        syncActive = false;
        diskDataIn = cell & 0xFF;
        fireByteReady();
        sectorPos++;
        if (sectorPos >= sectorLength) advanceToNextSector();
    }

    private void processWriteByte() {
        if (sectorPos < 0 || sectorPos >= sectorLength) {
            advanceToNextSector();
            return;
        }

        syncActive = false;

        if (writeProtected) {
            writeLatchReady = false;
            currentWriteByte = -1;
            fireByteReady();
            sectorPos++;
            if (sectorPos >= sectorLength) advanceToNextSector();
            return;
        }

        if (writeLatchReady && via2.getDDRA() == 0xFF) {
            int b = currentWriteByte & 0xFF;
            gcrSector[sectorPos] = b;
            boardActivity.gcr(true);
            bytesWritten++;
            sectorDirty = true;
            writeLatchReady = false;
            if (debug) {
                log(
                        "W[$"
                                + String.format("%02X", b)
                                + "] @pos="
                                + sectorPos
                                + " T"
                                + currentTrack
                                + " S"
                                + currentSector);
            }
        }

        fireByteReady();
        sectorPos++;

        if (sectorPos >= sectorLength) {
            if (sectorDirty) {
                commitWrite();
                sectorDirty = false;
            }
            advanceToNextSector();
        }
    }

    /**
     * Signal byte ready to the drive CPU. Sets the SO (Set Overflow) flag on the 6502 — this is the
     * mechanism the 1571 ROM uses to detect when a new GCR byte is available. VICE: drivecpu.c
     * drivecpu_set_overflow()
     */
    private void fireByteReady() {
        if (!byteReadyEnabled) {
            return;
        }
        byteReadyLevel = true;
        cpu.setOverflowFlag(true);
        // Also trigger VIA2 CA1 for interrupt-based reading
        via2.setCA1(true);
        via2.setCA1(false);
    }

    private void advanceToNextSector() {
        int imageTrack = getImageTrackForCurrentHead();
        int secPerTrack = getSectorsPerTrack(imageTrack);
        currentSector = (currentSector + 1) % secPerTrack;
        loadGcrSector();
        sectorPos = 0;
    }

    // ================================================================
    //  Head position helpers
    // ================================================================
    protected int getImageTrackForCurrentHead() {
        if (disk instanceof D71DiscImage && side != 0) {
            return currentTrack + 35;
        }
        return currentTrack;
    }

    // ================================================================
    //  Seek
    // ================================================================
    public void seekToTrack(int track) {
        if (track > 35) {
            side = 1;
            track -= 35;
        } else {
            side = 0;
        }

        track = Math.max(1, Math.min(track, 35));
        if (track == currentTrack && side == this.side) return;

        if (sectorDirty) {
            commitWrite();
            sectorDirty = false;
        }
        currentTrack = track;
        stepperHalfTrack = track * 2;
        currentSector = 0;
        sectorPos = 0;
        loadGcrSector();
        log("Seek to Track " + track + " Side " + side);
    }

    // ================================================================
    //  Extra I/O register dispatch
    // ================================================================
    /**
     * Read from address ranges not covered by VIAs or ROM.
     *
     * <p>$2000-$3FFF: WD1770 MFM controller (4 registers, mirrored) $4000-$7FFF: CIA 6526 (16
     * registers, mirrored)
     */
    private int readExtraRegister(int address) {
        if (address >= 0x2000 && address < 0x4000) {
            return readWD1770(address);
        }
        if (address >= 0x4000 && address < 0x8000) {
            return readCIA1571(address);
        }
        return -1; // Not handled
    }

    private boolean writeExtraRegister(int address, int value) {
        if (address >= 0x2000 && address < 0x4000) {
            writeWD1770(address, value);
            return true;
        }
        if (address >= 0x4000 && address < 0x8000) {
            writeCIA1571(address, value);
            return true;
        }
        return false;
    }

    // ================================================================
    //  CIA 1571 access  (VICE: cia1571d.c)
    // ================================================================
    private int readCIA1571(int address) {
        if (cia1571 == null) return 0xFF;
        // CIA has 16 registers, mirrored throughout $4000-$7FFF
        return cia1571.readPort(address & 0x0F);
    }

    private void writeCIA1571(int address, int value) {
        if (cia1571 == null) return;
        int reg = address & 0x0F;

        // Special handling for SDR (register $0C):
        // Writing to SDR when CIA is in serial output mode triggers
        // fast serial transmission. VICE: cia1571d.c store_sdr()
        // This is handled by the overridden onSerialDataWrite() in setupCIA1571()
        cia1571.writePort(reg, value);
    }

    // ================================================================
    //  WD1770 stub  (VICE: wd1770.c — minimal for 1571 ROM init)
    // ================================================================
    /**
     * WD1770 register read.
     *
     * <p>Register 0 (Status): Returns status byte. The 1571 ROM checks bit 0 (BUSY) during
     * initialization. We return 0x00 (not busy) so ROM init completes.
     *
     * <p>Registers 1-3: Track, Sector, Data registers.
     */
    private int readWD1770(int address) {
        int reg = address & 0x03;
        if (reg == 0) {
            int status = wd1770Status & 0xFF;
            if (wd1770BusyReads > 0 && --wd1770BusyReads == 0) {
                wd1770Status &= ~0x01;
            }
            return status;
        }
        return wd1770[reg] & 0xFF;
    }

    /**
     * WD1770 register write.
     *
     * <p>Register 0 (Command): Parse and stub-execute command. The 1571 ROM sends commands during
     * init; we just set status.
     */
    private void writeWD1770(int address, int value) {
        int reg = address & 0x03;
        if (reg == 0) {
            // Command register — stub implementation
            int cmd = value & 0xF0;
            switch (cmd) {
                case 0x00: // Restore (seek to track 0)
                case 0x10: // Seek
                    wd1770Status = 0x01;
                    wd1770BusyReads = 1;
                    break;
                case 0xD0: // Force interrupt
                    wd1770Status = 0x00;
                    wd1770BusyReads = 0;
                    break;
                default:
                    wd1770Status = 0x01;
                    wd1770BusyReads = 1;
                    break;
            }
            log(
                    "WD1770 CMD: $"
                            + String.format("%02X", value)
                            + " → Status=$"
                            + String.format("%02X", wd1770Status));
        } else {
            wd1770[reg] = value & 0xFF;
        }
    }

    // ================================================================
    //  Fast serial interface  (VICE: iecdrive.c iec_fast_drive_write/read)
    // ================================================================

    /**
     * Host (C128 CIA2) sends a byte to the drive via fast serial. This is the SP byte from C128
     * CIA2 → 1571 CIA SR. VICE: iec_fast_drive_receive() / cia1571 SDR receive
     */
    public void hostSendFastSerial(int value) {
        fastSerialByteFromHost = value & 0xFF;
        fastSerialHostHasByte = true;
        if (cia1571 != null) {
            cia1571.receiveSerialByte(value);
        }
        log("Fast serial RX from host: $" + String.format("%02X", value & 0xFF));
    }

    /**
     * Host reads the byte the drive sent via fast serial. Returns -1 if no byte is available. VICE:
     * iec_fast_drive_handshake()
     */
    public int hostReceiveFastSerial() {
        if (fastSerialDriveHasByte) {
            fastSerialDriveHasByte = false;
            return fastSerialByteFromDrive;
        }
        return -1;
    }

    /** True if the drive has a fast-serial byte waiting for the host. */
    public boolean hasFastSerialByte() {
        return fastSerialDriveHasByte;
    }

    // ================================================================
    //  GCR sector loading  (D64/D71 → GCR buffer)
    // ================================================================
    protected void loadGcrSector() {
        bytesWritten = 0;
        currentWriteByte = -1;
        writeLatchReady = false;

        int imageTrack = getImageTrackForCurrentHead();

        // Check GCR cache first
        if (imageTrack >= 1
                && imageTrack <= maxTracks
                && currentSector >= 0
                && currentSector < MAX_SECTORS
                && gcrCache[imageTrack][currentSector] != null) {
            gcrSector = gcrCache[imageTrack][currentSector].clone();
            sectorLength = gcrSector.length;
            return;
        }

        // No disk or out of range → fill with gap bytes
        if (disk == null || !disk.isLoaded() || imageTrack < 1 || imageTrack > maxTracks) {
            gcrSector = new int[100];
            Arrays.fill(gcrSector, GAP_BYTE);
            sectorLength = gcrSector.length;
            return;
        }

        byte[] rawSector = disk.readSector(imageTrack, currentSector);
        if (rawSector == null) {
            gcrSector = new int[100];
            Arrays.fill(gcrSector, GAP_BYTE);
            sectorLength = gcrSector.length;
            return;
        }

        // Read disk ID from BAM (Track 18, Sector 0 for D64/D71 side 0)
        byte[] bam = disk.readSector(18, 0);
        int diskID1 = (bam != null) ? (bam[162] & 0xFF) : 0x41;
        int diskID2 = (bam != null) ? (bam[163] & 0xFF) : 0x41;

        gcrSector = new int[GCR_SECTOR_SIZE];
        int pos = 0;

        // --- Header SYNC ---
        for (int i = 0; i < SYNC_COUNT; i++) gcrSector[pos++] = SYNC_MARK;

        // --- Header block (10 GCR bytes = 8 data bytes) ---
        int headerXor = currentSector ^ imageTrack ^ diskID2 ^ diskID1;
        encodeGCR(gcrSector, pos, 0x08, headerXor, currentSector, imageTrack);
        pos += 5;
        encodeGCR(gcrSector, pos, diskID2, diskID1, 0x0F, 0x0F);
        pos += 5;

        // --- Header gap ---
        for (int i = 0; i < HEADER_GAP_COUNT; i++) gcrSector[pos++] = GAP_BYTE;

        // --- Data SYNC ---
        for (int i = 0; i < SYNC_COUNT; i++) gcrSector[pos++] = SYNC_MARK;

        // --- Data block (65 GCR groups = 260 data bytes) ---
        // Data format: [0x07][256 data bytes][checksum][0x00][0x00]
        int dataXor = 0;
        for (int i = 0; i < 256; i++) dataXor ^= (rawSector[i] & 0xFF);

        // First group: marker + first 3 data bytes
        encodeGCR(
                gcrSector,
                pos,
                0x07,
                rawSector[0] & 0xFF,
                rawSector[1] & 0xFF,
                rawSector[2] & 0xFF);
        pos += 5;

        // Middle groups: 4 bytes each
        for (int i = 3; i <= 254; i += 4) {
            encodeGCR(
                    gcrSector,
                    pos,
                    rawSector[i] & 0xFF,
                    rawSector[i + 1] & 0xFF,
                    rawSector[i + 2] & 0xFF,
                    rawSector[i + 3] & 0xFF);
            pos += 5;
        }

        // Last group: final byte + checksum + padding
        encodeGCR(gcrSector, pos, rawSector[255] & 0xFF, dataXor & 0xFF, 0x00, 0x00);
        pos += 5;

        // --- Data gap ---
        for (int i = 0; i < DATA_GAP_COUNT; i++) gcrSector[pos++] = GAP_BYTE;

        sectorLength = pos;

        // Cache the encoded sector
        if (imageTrack <= maxTracks && currentSector < MAX_SECTORS) {
            gcrCache[imageTrack][currentSector] = Arrays.copyOf(gcrSector, sectorLength);
        }
    }

    // ================================================================
    //  Write commit: GCR buffer → D64/D71 sector
    // ================================================================
    protected void commitWrite() {
        if (disk == null || !disk.isLoaded() || bytesWritten == 0) {
            bytesWritten = 0;
            return;
        }

        if (writeProtected) {
            bytesWritten = 0;
            currentWriteByte = -1;
            writeLatchReady = false;
            sectorDirty = false;
            loadGcrSector();
            log("Write ignored: disk is write protected");
            return;
        }

        int imageTrack = getImageTrackForCurrentHead();
        log("Commit write: " + bytesWritten + " bytes at T" + imageTrack + " S" + currentSector);

        int dataStart = findDataBlockStart();
        if (dataStart < 0) {
            log("WARNING: Could not find data block start — aborting write");
            bytesWritten = 0;
            return;
        }

        int[] decoded = new int[260];
        int dPos = 0;
        boolean decodeOk = true;

        for (int g = 0; g < 65 && dPos < 260; g++) {
            int srcIdx = dataStart + (g * 5);
            if (srcIdx + 4 >= sectorLength) {
                log("WARNING: GCR data truncated at group " + g);
                decodeOk = false;
                break;
            }
            long result =
                    convertFromGCR(
                            gcrSector[srcIdx] & 0xFF,
                            gcrSector[srcIdx + 1] & 0xFF,
                            gcrSector[srcIdx + 2] & 0xFF,
                            gcrSector[srcIdx + 3] & 0xFF,
                            gcrSector[srcIdx + 4] & 0xFF);
            if (dPos < 260) decoded[dPos++] = (int) ((result >> 24) & 0xFF);
            if (dPos < 260) decoded[dPos++] = (int) ((result >> 16) & 0xFF);
            if (dPos < 260) decoded[dPos++] = (int) ((result >> 8) & 0xFF);
            if (dPos < 260) decoded[dPos++] = (int) (result & 0xFF);
        }

        if (!decodeOk || dPos < 258) {
            log("WARNING: Incomplete GCR decode (got " + dPos + " bytes)");
        }

        if (dPos > 0 && decoded[0] != 0x07) {
            log(
                    "WARNING: Data block marker is $"
                            + String.format("%02X", decoded[0])
                            + " (expected $07)");
        }

        byte[] newSector = new byte[256];
        for (int i = 0; i < 256 && (i + 1) < dPos; i++) {
            newSector[i] = (byte) (decoded[i + 1] & 0xFF);
        }

        // Verify checksum
        if (dPos >= 258) {
            int expectedXor = decoded[257];
            int actualXor = 0;
            for (byte b : newSector) actualXor ^= (b & 0xFF);
            if (actualXor != expectedXor) {
                log(
                        "WARNING: Checksum mismatch: computed=$"
                                + String.format("%02X", actualXor)
                                + " stored=$"
                                + String.format("%02X", expectedXor));
            }
        }

        disk.writeSector(imageTrack, currentSector, newSector);

        // Invalidate cache entry
        if (imageTrack <= maxTracks && currentSector < MAX_SECTORS) {
            gcrCache[imageTrack][currentSector] = null;
        }

        bytesWritten = 0;
        currentWriteByte = -1;
        writeLatchReady = false;
        log("Write committed T" + currentTrack + " S" + currentSector);
    }

    private int findDataBlockStart() {
        int syncRuns = 0;
        boolean inSync = false;

        for (int i = 0; i < sectorLength; i++) {
            boolean isSyncByte = (gcrSector[i] == SYNC_MARK || gcrSector[i] == 0xFF);
            if (isSyncByte) {
                if (!inSync) {
                    inSync = true;
                    syncRuns++;
                }
            } else {
                if (inSync && syncRuns >= 2) return i;
                inSync = false;
            }
        }

        if (writeStartPos >= 0) {
            int pos = writeStartPos;
            while (pos < sectorLength
                    && (gcrSector[pos] == SYNC_MARK || (gcrSector[pos] & 0xFF) == 0xFF)) {
                pos++;
            }
            if (pos < sectorLength - 325) return pos;
        }

        int fixedStart = SYNC_COUNT + 10 + HEADER_GAP_COUNT + SYNC_COUNT;
        return (fixedStart < sectorLength - 325) ? fixedStart : -1;
    }

    // ================================================================
    //  GCR encoding / decoding primitives
    // ================================================================
    public static int encodeGCR(int[] buf, int pos, int b1, int b2, int b3, int b4) {
        long gcr =
                ((long) GCR[(b1 >> 4) & 0x0F] << 35)
                        | ((long) GCR[b1 & 0x0F] << 30)
                        | ((long) GCR[(b2 >> 4) & 0x0F] << 25)
                        | ((long) GCR[b2 & 0x0F] << 20)
                        | ((long) GCR[(b3 >> 4) & 0x0F] << 15)
                        | ((long) GCR[b3 & 0x0F] << 10)
                        | ((long) GCR[(b4 >> 4) & 0x0F] << 5)
                        | ((long) GCR[b4 & 0x0F]);

        buf[pos] = (int) ((gcr >> 32) & 0xFF);
        buf[pos + 1] = (int) ((gcr >> 24) & 0xFF);
        buf[pos + 2] = (int) ((gcr >> 16) & 0xFF);
        buf[pos + 3] = (int) ((gcr >> 8) & 0xFF);
        buf[pos + 4] = (int) (gcr & 0xFF);
        return b1 ^ b2 ^ b3 ^ b4;
    }

    public static long convertFromGCR(long b1, long b2, long b3, long b4, long b5) {
        long data =
                ((b1 & 0xFF) << 32)
                        | ((b2 & 0xFF) << 24)
                        | ((b3 & 0xFF) << 16)
                        | ((b4 & 0xFF) << 8)
                        | (b5 & 0xFF);
        int n1 = GCR_REV[(int) ((data >> 35) & 0x1F)];
        int n2 = GCR_REV[(int) ((data >> 30) & 0x1F)];
        int n3 = GCR_REV[(int) ((data >> 25) & 0x1F)];
        int n4 = GCR_REV[(int) ((data >> 20) & 0x1F)];
        int n5 = GCR_REV[(int) ((data >> 15) & 0x1F)];
        int n6 = GCR_REV[(int) ((data >> 10) & 0x1F)];
        int n7 = GCR_REV[(int) ((data >> 5) & 0x1F)];
        int n8 = GCR_REV[(int) (data & 0x1F)];
        long d1 = ((n1 & 0x0F) << 4) | (n2 & 0x0F);
        long d2 = ((n3 & 0x0F) << 4) | (n4 & 0x0F);
        long d3 = ((n5 & 0x0F) << 4) | (n6 & 0x0F);
        long d4 = ((n7 & 0x0F) << 4) | (n8 & 0x0F);
        return (d1 << 24) | (d2 << 16) | (d3 << 8) | d4;
    }

    // ================================================================
    //  Disk image management
    // ================================================================
    @Override
    public boolean isReady() {
        return hasDisk();
    }

    public boolean hasDisk() {
        return disk != null && disk.isLoaded();
    }

    public void insertDisk(D64DiscImage d) {
        replacingMedia = disk != null;
        mediaChangeCycles = 1800000;
        disk = d;
        diskChanged = true;
        clearGcrCache();
        loadGcrSector();
        log("Disk inserted: " + d.getDiskName());
    }

    public void ejectDisk() {
        replacingMedia = false;
        mediaChangeCycles = 600000;
        disk = null;
        diskChanged = true;
        clearGcrCache();
        loadGcrSector();
        log("Disk ejected.");
    }

    protected boolean isWriteProtectSensorBlocked() {
        if (mediaChangeCycles > 0) {
            return !replacingMedia || mediaChangeCycles > 1200000 || mediaChangeCycles <= 600000;
        }
        return disk != null && writeProtected;
    }

    public D64DiscImage getDisk() {
        return disk;
    }

    protected void clearGcrCache() {
        for (int t = 0; t <= maxTracks; t++) {
            Arrays.fill(gcrCache[t], null);
        }
    }

    // ================================================================
    //  Configuration / accessors
    // ================================================================
    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean e) {
        this.enabled = e;
    }

    public void setDebug(boolean d) {
        this.debug = d;
    }

    public void setIECTrace(boolean d) {
        this.iecTrace = d;
    }

    public void setIECDebug(boolean d) {
        this.iecTrace = d;
    }

    public boolean isMotorOn() {
        return motorOn;
    }

    public int getCurrentTrack() {
        return getImageTrackForCurrentHead();
    }

    public void setWriteProtected(boolean wp) {
        this.writeProtected = wp;
    }

    public boolean isWriteProtected() {
        return writeProtected;
    }

    // ================================================================
    //  Info / debug
    // ================================================================
    public String getTrackInfo() {
        return (isWarp ? "[W]" : "")
                + "[1571]: Track "
                + String.format("%02d", getImageTrackForCurrentHead())
                + (side != 0 ? " (Side 2)" : "")
                + ", Sector "
                + String.format("%02d", currentSector)
                + (doubleSpeed ? " [2MHz]" : "");
    }

    public String getStateInfo() {
        return "C1571: PC=$"
                + String.format("%04X", cpu.getProgramCounter())
                + " Track="
                + getImageTrackForCurrentHead()
                + " Side="
                + side
                + " Motor="
                + (motorOn ? "ON" : "OFF")
                + " Write="
                + (writeMode ? "ON" : "OFF")
                + " Sec="
                + currentSector
                + " Pos="
                + sectorPos
                + "/"
                + sectorLength
                + " Data=$"
                + String.format("%02X", diskDataIn & 0xff)
                + " BR="
                + byteReadyLevel
                + " SYNC="
                + syncActive
                + " V1A=$"
                + String.format("%02X", via1.getORA() & 0xff)
                + "/$"
                + String.format("%02X", via1.getDDRA() & 0xff)
                + " V2A=$"
                + String.format("%02X", via2.getORA() & 0xff)
                + "/$"
                + String.format("%02X", via2.getDDRA() & 0xff)
                + " V2B=$"
                + String.format("%02X", via2.getORB() & 0xff)
                + "/$"
                + String.format("%02X", via2.getDDRB() & 0xff)
                + " PCR=$"
                + String.format("%02X", via2.getPCR() & 0xff);
    }

    public String getDebugState() {
        return getStateInfo();
    }

    private void log(String msg) {
        if (debug) System.out.println("[1571] " + msg);
    }

    // ================================================================
    //  Inner class: drive memory map
    // ================================================================
    protected class DriveMemory extends Memory {

        public DriveMemory() {
            super("C1571 Memory", 0x10000);
        }

        @Override
        public int readByte(int address) {
            address &= 0xFFFF;

            // $0000-$0FFF: RAM (2K mirrored)
            if (address < 0x1000) {
                return ram[address & 0x07FF] & 0xFF;
            }

            // $1800-$1BFF: VIA1 (IEC bus)
            if (address >= 0x1800 && address < 0x1C00) {
                return via1.readRegister(address & 0x0F);
            }

            // $1C00-$1FFF: VIA2 (drive mechanics)
            if (address >= 0x1C00 && address < 0x2000) {
                return via2.readRegister(address & 0x0F);
            }

            // $2000-$3FFF: WD1770 / $4000-$7FFF: CIA
            int extra = readExtraRegister(address);
            if (extra >= 0) return extra & 0xFF;

            // $8000-$FFFF: ROM
            if (address >= romBase) {
                int romOffset = address - romBase;
                if (romOffset < rom.length) {
                    return rom[romOffset] & 0xFF;
                }
            }

            return 0xFF; // Open bus
        }

        @Override
        public int writeByte(int address, int value) {
            address &= 0xFFFF;
            value &= 0xFF;

            // $0000-$0FFF: RAM
            if (address < 0x1000) {
                ram[address & 0x07FF] = (byte) value;
            }
            // $1800-$1BFF: VIA1
            else if (address >= 0x1800 && address < 0x1C00) {
                via1.writeRegister(address & 0x0F, value);
            }
            // $1C00-$1FFF: VIA2
            else if (address >= 0x1C00 && address < 0x2000) {
                via2.writeRegister(address & 0x0F, value);
            }
            // $2000-$7FFF: WD1770 / CIA
            else if (address >= 0x2000 && address < 0x8000) {
                writeExtraRegister(address, value);
            }
            // ROM writes are ignored
            return value;
        }
    }
}
