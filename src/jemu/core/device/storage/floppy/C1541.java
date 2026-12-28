/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Commodore 1541 Disk Drive Emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.storage.floppy;

import jemu.core.device.storage.floppy.Drive;
import jemu.core.device.Device;
import jemu.core.cpu.MC6502;
import jemu.core.device.memory.Memory;
import jemu.core.device.io.VIA6522;
import jemu.core.device.io.IECHost;
import java.util.Arrays;
import jemu.core.device.storage.floppy.Samples;
import jemu.system.c64.D64DiscImage;

/**
 * Commodore 1541 Disk Drive Emulation.
 *
 * <p>Write path explanation: ----------------------- The 1541 DOS writes a sector by: 1. Switching
 * VIA2 PCR to write mode (CB2 low = write gate open) 2. Writing $FF bytes to VIA2 ORA to generate
 * SYNC marks 3. Writing the GCR-encoded header or data bytes 4. Switching back to read mode
 *
 * <p>The drive hardware clocks bytes out at the speed-zone rate. After each byte is clocked out,
 * byte-ready (SO line + CA1) fires to tell the CPU it can load the next byte into the shift
 * register.
 *
 * <p>On the read side, SYNC is detected by hardware (10+ consecutive 1-bits). During SYNC, no
 * byte-ready fires. After SYNC ends, the first data byte triggers byte-ready.
 *
 * <p>For write, the CPU controls everything - it writes SYNC bytes ($FF) and data bytes. The
 * hardware just clocks them out. Every byte written triggers byte-ready so the CPU knows to write
 * the next one.
 */
public class C1541 extends Drive {

    /** Read-only access to the existing drive processor for debugger observers. */
    public MC6502 getBoardProcessor() {
        return cpu;
    }

    private final DriveBoardActivity boardActivity = new DriveBoardActivity();

    public DriveBoardActivity getBoardActivity() {
        return boardActivity;
    }

    // ---------------------------------------------------------------
    //  GCR encoding tables
    // ---------------------------------------------------------------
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

    // ---------------------------------------------------------------
    //  Constants
    // ---------------------------------------------------------------
    private static final int SYNC_COUNT = 5;
    private static final int SYNC_MARK = 0x1FF;
    private static final int GAP_BYTE = 0x55;
    private static final int HEADER_GAP_COUNT = 9;
    private static final int DATA_GAP_COUNT = 8;
    private static final int GCR_SECTOR_SIZE = 512;
    protected static final int DEFAULT_MAX_TRACKS = 42;
    protected static final int MAX_SECTORS = 21;

    public static final int CPU_CYCLES = 1000000;
    public static final int CPU_CYCLES_TURBO = 20000000;

    // ---------------------------------------------------------------
    //  Hardware components
    // ---------------------------------------------------------------
    protected final IECHost host;
    protected final MC6502 cpu;
    protected final DriveMemory memory;
    protected VIA6522 via1;
    protected VIA6522 via2;

    protected final byte[] ram = new byte[0x0800];
    protected byte[] rom = new byte[0x4000];
    protected int romBase = 0xC000;
    protected int maxTracks = DEFAULT_MAX_TRACKS;

    // ---------------------------------------------------------------
    //  Configuration
    // ---------------------------------------------------------------
    private boolean enabled = true;
    private boolean debug = false;

    @SuppressWarnings("unused")
    private boolean iecTrace = false;

    private final int deviceNumber;
    protected boolean isWarp = false;

    // ---------------------------------------------------------------
    //  IEC bus state
    // ---------------------------------------------------------------
    private boolean lastBusAtn = false;
    private boolean lastBusClock = false;
    private boolean lastBusData = false;
    private boolean driveClkLow = false;
    private boolean driveDataLow = false;

    // ---------------------------------------------------------------
    //  Fast serial state (directly exposed for 1571 subclass)
    // ---------------------------------------------------------------
    protected boolean fastSerialEnabled = false;
    protected int fastSerialDataOut = 0;
    protected int fastSerialDataIn = 0;
    protected boolean fastSerialPending = false;

    // ---------------------------------------------------------------
    //  Disk state
    // ---------------------------------------------------------------
    protected D64DiscImage disk;
    // Sensor phases during removal / empty slot / insertion (drive cycles).
    private int mediaChangeCycles;
    private boolean replacingMedia;
    private boolean writeProtected = false;

    // ---------------------------------------------------------------
    //  Stepper / head position
    // ---------------------------------------------------------------
    protected int stepperPhase = 0;
    protected int stepperHalfTrack = 2;
    protected int currentTrack = 1;

    // ---------------------------------------------------------------
    //  Sector reading/writing state
    // ---------------------------------------------------------------
    protected int currentSector = 0;
    protected int[] gcrSector = new int[GCR_SECTOR_SIZE];
    protected int sectorLength = 0;
    protected int sectorPos = 0;
    protected int diskDataIn = 0;

    // ---------------------------------------------------------------
    //  Drive mechanics
    // ---------------------------------------------------------------
    protected boolean motorOn = false;
    protected boolean ledOn = false;
    protected boolean syncActive = false;

    /** Tracks whether we are currently in write mode. */
    protected boolean writeMode = false;

    /**
     * The byte the CPU has placed into VIA2 ORA for writing. -1 means no byte has been written yet
     * since last byte-ready.
     */
    protected int currentWriteByte = -1;

    /** True after the CPU has written a new byte to VIA2 ORA. */
    protected boolean writeLatchReady = false;

    /** Number of bytes written since last sector load. */
    protected int bytesWritten = 0;

    /**
     * Tracks whether write mode was active during this sector pass. Used to decide whether
     * commitWrite() is needed on sector transition.
     */
    protected boolean sectorDirty = false;

    /**
     * Position in the GCR buffer where write mode was first entered. Used by commitWrite() to find
     * the written data.
     */
    protected int writeStartPos = -1;

    // ---------------------------------------------------------------
    //  GCR sector cache
    // ---------------------------------------------------------------
    protected int[][][] gcrCache = new int[maxTracks + 1][MAX_SECTORS][];

    // ---------------------------------------------------------------
    //  Timing
    // ---------------------------------------------------------------
    private double cycleAccumulator = 0;
    private long targetCycles = 0;
    // The drive CPU runs whole instructions and may be ahead of host time.
    // Publish VIA output writes only when their bus cycle reaches the host.
    private int iecOutputLatch;
    private int iecPending1, iecPending2;
    private long iecPendingCycle1, iecPendingCycle2;
    private long currentMillis = System.currentTimeMillis();
    private long nextDiskByteCycle = 0;
    private double clockRatio = 1.0;

    // ===============================================================
    //  Constructor
    // ===============================================================
    public C1541(IECHost host, int deviceNumber) {
        super(1);
        this.name = "C1541 Disk Drive";
        this.host = host;
        this.deviceNumber = deviceNumber;

        cpu = new MC6502(CPU_CYCLES);
        memory = new DriveMemory();
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);

        setupVIAs();
        reset();
    }

    // ===============================================================
    //  Warp / turbo mode
    // ===============================================================
    public void setWarp(boolean warp) {
        this.isWarp = warp;
        cpu.setCyclesPerSecond(CPU_CYCLES);
    }

    public boolean isTurbo() {
        return isWarp;
    }

    protected void configureDrive(String driveName, int romSize, int romBase, int maxTracks) {
        this.name = driveName;
        this.rom = new byte[romSize];
        this.romBase = romBase & 0xFFFF;
        this.maxTracks = maxTracks;
        this.gcrCache = new int[maxTracks + 1][MAX_SECTORS][];
        clearGcrCache();
    }

    // ===============================================================
    //  VIA setup
    // ===============================================================
    private void setupVIAs() {
        Device irqHandler =
                new Device("1541 IRQ Handler") {
                    @Override
                    public void setInterrupt(int mask) {
                        updateCPUIRQ();
                    }

                    @Override
                    public void clearInterrupt(int mask) {
                        updateCPUIRQ();
                    }
                };

        // ---- VIA 1: IEC serial bus ----
        via1 =
                new VIA6522("1541 VIA1") {
                    @Override
                    protected int readPortA() {
                        int ora = getORA();
                        int ddra = getDDRA();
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

        // ---- VIA 2: Drive mechanics & disk data ----
        via2 =
                new VIA6522("1541 VIA2") {
                    @Override
                    protected int readPortA() {
                        int ora = getORA();
                        int ddra = getDDRA();
                        return (ora & ddra) | (diskDataIn & ~ddra);
                    }

                    @Override
                    protected int readPortB() {
                        int orb = getORB();
                        int ddrb = getDDRB();
                        return (orb & ddrb) | (getVIA2PortBInput() & ~ddrb);
                    }

                    @Override
                    protected void writePortB() {
                        updateDriveControl();
                    }

                    @Override
                    protected void writePortA() {
                        currentWriteByte = getORA() & 0xFF;
                        writeLatchReady = true;
                    }
                };
        via2.setInterruptDevice(irqHandler, 2);
    }

    // ===============================================================
    //  IRQ management
    // ===============================================================
    protected void updateCPUIRQ() {
        boolean irq =
                (via1.getIFR() & 0x80) != 0 || (via2.getIFR() & 0x80) != 0 || isExtraIRQActive();
        if (irq) {
            cpu.setIRQ(0x02);
        } else {
            cpu.clearIRQ(0x02);
        }
    }

    protected boolean isExtraIRQActive() {
        return false;
    }

    protected void onVIA1PortAWrite(int value) {}

    protected int getVIA1PortAInput() {
        return diskDataIn & 0xFF;
    }

    // ===============================================================
    //  Logging
    // ===============================================================
    private void log(String msg) {
        if (debug) {
            System.out.println("[1541] " + msg);
        }
    }

    // ===============================================================
    //  ROM loading
    // ===============================================================
    public void loadROM(byte[] romData) {
        if (romData != null && romData.length > 0) {
            System.arraycopy(romData, 0, rom, 0, Math.min(romData.length, rom.length));
            log("ROM loaded (" + romData.length + " bytes).");
            cpu.reset();
            int vector = memory.readByte(0xFFFC) | (memory.readByte(0xFFFD) << 8);
            log("Reset vector: $" + String.format("%04X", vector));
        }
    }

    // ===============================================================
    //  Reset
    // ===============================================================
    @Override
    public void reset() {
        Arrays.fill(ram, (byte) 0);
        via1.reset();
        via2.reset();

        motorOn = false;
        ledOn = false;
        writeMode = false;
        syncActive = false;
        sectorDirty = false;
        setActive(false);

        stepperHalfTrack = 2;
        currentTrack = 1;
        currentSector = 0;
        sectorPos = 0;
        bytesWritten = 0;
        currentWriteByte = -1;
        writeLatchReady = false;
        writeStartPos = -1;
        nextDiskByteCycle = 0;
        cycleAccumulator = 0;
        targetCycles = cpu.getCycles();
        iecOutputLatch = iecPending1 = iecPending2 = 0;
        iecPendingCycle1 = iecPendingCycle2 = 0;
        currentMillis = System.currentTimeMillis();

        fastSerialEnabled = false;
        fastSerialDataOut = 0;
        fastSerialDataIn = 0;
        fastSerialPending = false;

        loadGcrSector();
        cpu.reset();
        log("Reset complete. Head at Track 1.");
    }

    // ===============================================================
    //  Per-cycle hook (called by CPU after each cycle)
    // ===============================================================
    @Override
    public void cycle() {
        if (mediaChangeCycles > 0) mediaChangeCycles--;
        via1.cycle();
        via2.cycle();
        tickDisk();
    }

    // ===============================================================
    //  Host-driven execution
    // ===============================================================
    public void setHostClockRate(int hostHz) {
        this.clockRatio = (double) CPU_CYCLES / (double) hostHz;
    }

    public void executeCycle() {
        if (!enabled) {
            return;
        }

        updateIEC();
        cycleAccumulator += clockRatio;
        while (cycleAccumulator >= 1.0) {
            cycleAccumulator -= 1.0;
            targetCycles++;
            publishIECOutput();
            updateIEC();
            while (cpu.getCycles() < targetCycles) {
                if (iecReadIsInFuture()) break;
                long before = cpu.getCycles();
                cpu.step();
                if (cpu.getCycles() == before) {
                    cpu.cycle();
                }
            }
        }
        updateIEC();
    }

    private boolean iecReadIsInFuture() {
        int pc = cpu.getPC();
        // Never perform speculative reads from I/O while decoding an opcode.
        if (pc >= 0x1000 && pc < romBase) return false;
        if (cpu.interruptPending != 0 && (cpu.getP() & 4) == 0) return false;
        // Absolute reads sample the port on their fourth bus cycle. Unlike
        // RAM, a future host-driven input cannot be predicted by running ahead.
        int op = memory.readByte(pc);
        switch (op) {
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
                return isHostInputRegister(address) && cpu.getCycles() + 3 > targetCycles;
            default:
                return false;
        }
    }

    protected boolean isHostInputRegister(int address) {
        return (address & 0xfc0f) == 0x1800;
    }

    protected long getHostTargetCycles() {
        return targetCycles;
    }

    protected void queueIECOutput() {
        // VIA inputs float high at the IEC inverter/ATN acknowledge logic.
        int value = 0x100 | ((via1.getORB() | ~via1.getDDRB()) & 0xff);
        // MC6502 calls writeByte before advancing its clock. The VIA output
        // becomes visible at the end of that write cycle, not one tick early.
        long at = cpu.getCycles() + 1;
        if (at <= targetCycles) {
            iecOutputLatch = value;
            return;
        }
        if (iecPending1 == 0) {
            iecPending1 = value;
            iecPendingCycle1 = at;
        }
        // At most two writes can be pending: an RMW's dummy and final write.
        // Both are due before the next instruction may start.
        else {
            iecPending2 = value;
            iecPendingCycle2 = at;
        }
    }

    protected void publishIECOutput() {
        while (iecPending1 != 0 && iecPendingCycle1 <= targetCycles) {
            iecOutputLatch = iecPending1;
            iecPending1 = iecPending2;
            iecPendingCycle1 = iecPendingCycle2;
            iecPending2 = 0;
            iecPendingCycle2 = 0;
        }
    }

    // ===============================================================
    //  IEC serial bus
    // ===============================================================
    protected void updateIEC() {
        int pb = via1.getORB();
        int ddrb = via1.getDDRB();
        if (iecOutputLatch == 0) iecOutputLatch = 0x100 | ((pb | ~ddrb) & 0xff);
        int pbOut = iecOutputLatch & 0xff;

        int hostOutput = host.readIECOutput();
        boolean c64AtnLow = (hostOutput & 0x08) != 0;
        boolean c64ClkLow = (hostOutput & 0x10) != 0;
        boolean c64DataLow = (hostOutput & 0x20) != 0;

        boolean atnAck = (pbOut & 0x10) != 0;
        driveDataLow = (pbOut & 0x02) != 0 || (c64AtnLow != atnAck);
        driveClkLow = (pbOut & 0x08) != 0;

        lastBusAtn = c64AtnLow;
        lastBusClock = c64ClkLow || driveClkLow;
        lastBusData = c64DataLow || driveDataLow;

        via1.setCA1(lastBusAtn);
        boardActivity.iec(hostOutput, (driveClkLow ? 0x40 : 0) | (driveDataLow ? 0x80 : 0));
    }

    public int getIECLines() {
        int lines = 0;
        if (driveClkLow) {
            lines |= 0x40;
        }
        if (driveDataLow) {
            lines |= 0x80;
        }
        return lines;
    }

    /**
     * VIA1 Port B input lines. The IEC bus inputs are active-high here (matching the 1541/1571
     * hardware where the VIA sees the active state): bit 0 = DATA IN (1 when bus data is low) bit 2
     * = CLK IN (1 when bus clock is low) bit 7 = ATN IN (1 when bus ATN is low)
     */
    protected int getVIA1PortBInput() {
        int pb = 0x1a; // Output-capable pins read high when configured as inputs.
        if (lastBusData) {
            pb |= 0x01;
        }
        if (lastBusClock) {
            pb |= 0x04;
        }
        if (lastBusAtn) {
            pb |= 0x80;
        }
        pb |= ((deviceNumber - 8) & 0x03) << 5;
        return pb;
    }

    /**
     * VIA2 Port B input lines: Bit 4: Write protect (1 = NOT protected) Bit 7: SYNC (0 = sync
     * detected)
     */
    private int getVIA2PortBInput() {
        int pb = 0;
        if (!isWriteProtectSensorBlocked()) {
            pb |= 0x10;
        }
        if (!syncActive) {
            pb |= 0x80;
        }
        return pb;
    }

    protected boolean isWriteProtectSensorBlocked() {
        if (mediaChangeCycles > 0) {
            // An immediate image replacement still passes through an empty
            // slot. The loader polls this sensor, not a CPU reset or NMI.
            return !replacingMedia || mediaChangeCycles > 1200000 || mediaChangeCycles <= 600000;
        }
        return disk != null && writeProtected;
    }

    // ===============================================================
    //  Drive control (VIA2 Port B)
    // ===============================================================
    private void updateDriveControl() {
        int pb = via2.getORB();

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

        boolean newLed = (pb & 0x08) != 0;
        if (newLed != ledOn) {
            ledOn = newLed;
            setActive(ledOn);
        }

        processStepper(pb);
    }

    // ===============================================================
    //  Disk byte timing
    // ===============================================================
    private void tickDisk() {
        if (!motorOn) {
            nextDiskByteCycle = cpu.getCycles() + 10000;
            return;
        }

        boolean newWriteMode = (via2.getPCR() & 0x20) == 0;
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

        long currentCycles = cpu.getCycles();
        if (currentCycles >= nextDiskByteCycle) {
            if (nextDiskByteCycle == 0) {
                nextDiskByteCycle = currentCycles + getCyclesPerByte();
            } else {
                nextDiskByteCycle += getCyclesPerByte();
                processNextDiskByte();
            }
        }
    }

    private int getCyclesPerByte() {
        if (currentTrack <= 17) {
            return 26;
        }
        if (currentTrack <= 24) {
            return 28;
        }
        if (currentTrack <= 30) {
            return 30;
        }
        return 32;
    }

    protected int getSectorsPerTrack(int track) {
        if (track > 35) {
            track -= 35;
        }
        if (track <= 17) {
            return 21;
        }
        if (track <= 24) {
            return 19;
        }
        if (track <= 30) {
            return 18;
        }
        return 17;
    }

    // ===============================================================
    //  Disk byte processing
    // ===============================================================
    private void processNextDiskByte() {
        // While a disk passes through the slot there is no readable magnetic
        // track. A sensor pulse alone is insufficient: some resident loaders
        // wait for a failed DOS seek followed by a successful one.
        if (mediaChangeCycles > 0) {
            syncActive = false;
            diskDataIn = GAP_BYTE;
            if (!writeMode) fireByteReady();
            return;
        }
        if (sectorLength <= 0) {
            return;
        }

        if (writeMode) {
            processWriteByte();
        } else {
            processReadByte();
        }
    }

    private void processReadByte() {
        if (sectorPos < 0 || sectorPos >= sectorLength) {
            advanceToNextSector();
            return;
        }

        int cell = gcrSector[sectorPos];
        boardActivity.gcr(false);

        if (cell >= 0x100) {
            syncActive = true;
            diskDataIn = 0xFF;
            sectorPos++;
            if (sectorPos >= sectorLength) {
                advanceToNextSector();
            }
            return;
        }

        syncActive = false;
        diskDataIn = cell & 0xFF;
        fireByteReady();

        sectorPos++;
        if (sectorPos >= sectorLength) {
            advanceToNextSector();
        }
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
            if (sectorPos >= sectorLength) {
                advanceToNextSector();
            }
            return;
        }

        // The write shift register repeats the VIA output until the CPU changes it.
        // SYNC runs deliberately hold $FF across several byte clocks.
        if (via2.getDDRA() == 0xFF) {
            int byteToWrite = via2.getORA() & 0xFF;
            gcrSector[sectorPos] = byteToWrite;
            boardActivity.gcr(true);
            bytesWritten++;
            sectorDirty = true;
            writeLatchReady = false;

            if (debug) {
                log(
                        "W[$"
                                + String.format("%02X", byteToWrite)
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

    private void fireByteReady() {
        // VIA2 CA2 gates byte-ready/SO. With it LOW, disk rotation must not
        // overwrite V while the DOS CPU uses BIT/BVC for bus handshakes.
        if (!via2.getCA2()) return;
        cpu.setOverflowFlag(true);
        via2.setCA1(true);
        via2.setCA1(false);
    }

    private void advanceToNextSector() {
        currentSector = (currentSector + 1) % getSectorsPerTrack(getImageTrackForCurrentHead());
        loadGcrSector();
        sectorPos = 0;
    }

    protected int getImageTrackForCurrentHead() {
        return currentTrack;
    }

    protected int getMaxHalfTrack() {
        return DEFAULT_MAX_TRACKS * 2;
    }

    // ===============================================================
    //  Stepper motor
    // ===============================================================
    private void processStepper(int data) {
        int newPhase = data & 0x03;
        int diff = newPhase - stepperPhase;
        if (diff == 0) {
            return;
        }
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
        stepperHalfTrack = Math.max(1, Math.min(stepperHalfTrack, getMaxHalfTrack()));

        int newTrack = Math.max(1, Math.min((stepperHalfTrack + 1) / 2, maxTracks));

        if (newTrack != currentTrack) {
            if (sectorDirty) {
                commitWrite();
                sectorDirty = false;
            }
            // The spindle keeps rotating while the head moves. Restarting
            // each track at sector zero makes DOS miss the same header after
            // every settle delay, adding a whole revolution to each seek.
            double rotation =
                    (currentSector + (double) sectorPos / Math.max(1, sectorLength))
                            / getSectorsPerTrack(currentTrack);
            currentTrack = newTrack;
            double position = rotation * getSectorsPerTrack(currentTrack);
            currentSector = Math.min(getSectorsPerTrack(currentTrack) - 1, (int) position);
            loadGcrSector();
            sectorPos =
                    Math.min(sectorLength - 1, (int) ((position - currentSector) * sectorLength));
        }

        long elapsed = System.currentTimeMillis() - currentMillis;
        currentMillis = System.currentTimeMillis();

        if (stepperHalfTrack % 2 == 0) {
            log("Track " + (stepperHalfTrack / 2) + " (" + elapsed + " ms)");
        } else {
            log("Half-Track " + (stepperHalfTrack / 2.0) + " (" + elapsed + " ms)");
        }
    }

    // ===============================================================
    //  Track/sector info
    // ===============================================================
    public String getTrackInfo() {
        return (isWarp ? "[W]" : "")
                + "[1541]: Track "
                + String.format("%02d", currentTrack)
                + ", Sector "
                + String.format("%02d", currentSector);
    }

    // ===============================================================
    //  GCR sector encoding (D64 binary -> GCR buffer)
    // ===============================================================
    protected void loadGcrSector() {
        bytesWritten = 0;
        currentWriteByte = -1;
        writeLatchReady = false;
        int imageTrack = getImageTrackForCurrentHead();

        if (imageTrack >= 1
                && imageTrack <= maxTracks
                && currentSector >= 0
                && currentSector < MAX_SECTORS
                && gcrCache[imageTrack][currentSector] != null) {
            gcrSector = gcrCache[imageTrack][currentSector].clone();
            sectorLength = gcrSector.length;
            return;
        }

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

        byte[] bam = disk.readSector(18, 0);
        int diskID1 = (bam != null) ? (bam[162] & 0xFF) : 0x41;
        int diskID2 = (bam != null) ? (bam[163] & 0xFF) : 0x41;

        gcrSector = new int[GCR_SECTOR_SIZE];
        int pos = 0;

        for (int i = 0; i < SYNC_COUNT; i++) {
            gcrSector[pos++] = SYNC_MARK;
        }

        int headerXor = currentSector ^ imageTrack ^ diskID2 ^ diskID1;
        encodeGCR(gcrSector, pos, 0x08, headerXor, currentSector, imageTrack);
        pos += 5;
        encodeGCR(gcrSector, pos, diskID2, diskID1, 0x0F, 0x0F);
        pos += 5;

        for (int i = 0; i < HEADER_GAP_COUNT; i++) {
            gcrSector[pos++] = GAP_BYTE;
        }

        for (int i = 0; i < SYNC_COUNT; i++) {
            gcrSector[pos++] = SYNC_MARK;
        }

        int dataXor = 0;
        for (int i = 0; i < 256; i++) {
            dataXor ^= (rawSector[i] & 0xFF);
        }

        encodeGCR(
                gcrSector,
                pos,
                0x07,
                rawSector[0] & 0xFF,
                rawSector[1] & 0xFF,
                rawSector[2] & 0xFF);
        pos += 5;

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

        encodeGCR(gcrSector, pos, rawSector[255] & 0xFF, dataXor & 0xFF, 0x00, 0x00);
        pos += 5;

        for (int i = 0; i < DATA_GAP_COUNT; i++) {
            gcrSector[pos++] = GAP_BYTE;
        }

        sectorLength = pos;

        if (imageTrack <= maxTracks && currentSector < MAX_SECTORS) {
            gcrCache[imageTrack][currentSector] = Arrays.copyOf(gcrSector, sectorLength);
        }
    }

    // ===============================================================
    //  Write commit: decode GCR buffer -> D64 sector
    // ===============================================================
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
            log("WARNING: Could not find data block start, aborting write");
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

            if (dPos < 260) {
                decoded[dPos++] = (int) ((result >> 24) & 0xFF);
            }
            if (dPos < 260) {
                decoded[dPos++] = (int) ((result >> 16) & 0xFF);
            }
            if (dPos < 260) {
                decoded[dPos++] = (int) ((result >> 8) & 0xFF);
            }
            if (dPos < 260) {
                decoded[dPos++] = (int) (result & 0xFF);
            }
        }

        if (!decodeOk || dPos < 258) {
            log("WARNING: Incomplete GCR decode (got " + dPos + " bytes)");
        }

        if (decoded[0] != 0x07) {
            log(
                    "WARNING: Data block marker is $"
                            + String.format("%02X", decoded[0])
                            + " (expected $07)");
        }

        byte[] newSector = new byte[256];
        for (int i = 0; i < 256 && (i + 1) < dPos; i++) {
            newSector[i] = (byte) (decoded[i + 1] & 0xFF);
        }

        if (dPos >= 258) {
            int expectedXor = decoded[257];
            int actualXor = 0;
            for (int i = 0; i < 256; i++) {
                actualXor ^= (newSector[i] & 0xFF);
            }
            if (actualXor != expectedXor) {
                log(
                        "WARNING: Data checksum mismatch: computed=$"
                                + String.format("%02X", actualXor)
                                + " stored=$"
                                + String.format("%02X", expectedXor));
            }
        }

        disk.writeSector(imageTrack, currentSector, newSector);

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
            boolean isSyncByte = (gcrSector[i] == SYNC_MARK) || (gcrSector[i] == 0xFF);
            if (isSyncByte) {
                if (!inSync) {
                    inSync = true;
                    syncRuns++;
                }
            } else {
                if (inSync && syncRuns >= 2) {
                    return i;
                }
                inSync = false;
            }
        }

        if (writeStartPos >= 0) {
            int pos = writeStartPos;
            while (pos < sectorLength
                    && ((gcrSector[pos] & 0xFF) == 0xFF || gcrSector[pos] == SYNC_MARK)) {
                pos++;
            }
            if (pos < sectorLength - 325) {
                return pos;
            }
        }

        int fixedStart = SYNC_COUNT + 10 + HEADER_GAP_COUNT + SYNC_COUNT;
        if (fixedStart < sectorLength - 325) {
            return fixedStart;
        }

        return -1;
    }

    // ===============================================================
    //  GCR encoding/decoding primitives
    // ===============================================================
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

    // ===============================================================
    //  Disk image management
    // ===============================================================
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
        clearGcrCache();
        loadGcrSector();
        // Media changes do not assert RESET. Keep the CPU/VIA state and
        // resident fastloader running while it checks the newly inserted disk.
        log("Disk inserted: " + d.getDiskName());
    }

    public void ejectDisk() {
        disk = null;
        replacingMedia = false;
        mediaChangeCycles = 600000;
        clearGcrCache();
        loadGcrSector();
        log("Disk ejected.");
    }

    protected void clearGcrCache() {
        for (int t = 0; t <= maxTracks; t++) {
            Arrays.fill(gcrCache[t], null);
        }
    }

    public D64DiscImage getDisk() {
        return disk;
    }

    private int legacyTrackBytes() {
        return currentTrack <= 17
                ? 7692
                : currentTrack <= 24 ? 7142 : currentTrack <= 30 ? 6666 : 6250;
    }

    public int getLegacyHeadOffset() {
        int sectors =
                currentTrack <= 17 ? 21 : currentTrack <= 24 ? 19 : currentTrack <= 30 ? 18 : 17;
        return (int)
                ((currentSector + (double) sectorPos / Math.max(1, sectorLength))
                        * legacyTrackBytes()
                        * 8
                        / sectors);
    }

    /** Restores old VICE 1541 mechanics without resetting its loaded CPU/RAM. */
    public void restoreLegacyMechanics(
            int halfTrack, int trackOffset, int readData, boolean protectedDisk) {
        stepperHalfTrack = Math.max(2, Math.min(maxTracks * 2, halfTrack));
        currentTrack = stepperHalfTrack / 2;
        stepperPhase = via2.getORB() & 3;
        writeProtected = protectedDisk;
        mediaChangeCycles = 0;
        replacingMedia = false;
        motorOn = (via2.getORB() & 4) != 0;
        ledOn = (via2.getORB() & 8) != 0;
        setActive(ledOn);
        writeMode = (via2.getPCR() & 0x20) == 0;
        sectorDirty = false;
        // VICE stores a BIT position in the full GCR track, while JEMU uses
        // synthesized sector buffers. Translate rotational phase between them.
        // Exact JEMU exports additionally
        // restore the original sector buffer and byte deadline.
        int sectors =
                currentTrack <= 17 ? 21 : currentTrack <= 24 ? 19 : currentTrack <= 30 ? 18 : 17;
        double position =
                (double) Math.floorMod(trackOffset, legacyTrackBytes() * 8)
                        * sectors
                        / (legacyTrackBytes() * 8);
        currentSector = (int) position;
        clearGcrCache();
        loadGcrSector();
        sectorPos = (int) ((position - currentSector) * sectorLength);
        diskDataIn = readData;
        syncActive = false;
        targetCycles = cpu.getCycles();
        cycleAccumulator = 0;
        nextDiskByteCycle = cpu.getCycles() + getCyclesPerByte();
        iecOutputLatch = iecPending1 = iecPending2 = 0;
        iecPendingCycle1 = iecPendingCycle2 = 0;
        updateIEC();
    }

    // ===============================================================
    //  Configuration
    // ===============================================================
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
        return currentTrack;
    }

    public void setWriteProtected(boolean wp) {
        this.writeProtected = wp;
    }

    public boolean isWriteProtected() {
        return writeProtected;
    }

    public String getStateInfo() {
        return "C1541: PC=$"
                + String.format("%04X", cpu.getProgramCounter())
                + " Track="
                + currentTrack
                + " Motor="
                + (motorOn ? "ON" : "OFF")
                + " Write="
                + (writeMode ? "ON" : "OFF");
    }

    public String getDebugState() {
        int pc = cpu.getProgramCounter();
        return String.format(
                "pc=$%04X op=%02X %02X %02X a=$%02X x=$%02X y=$%02X p=$%02X via1-orb=$%02X ddrb=$%02X pcr=$%02X ifr=$%02X via2-orb=$%02X ddrb=$%02X pcr=$%02X ifr=$%02X",
                pc,
                memory.readByte(pc),
                memory.readByte((pc + 1) & 0xFFFF),
                memory.readByte((pc + 2) & 0xFFFF),
                cpu.getA(),
                cpu.getX(),
                cpu.getY(),
                cpu.getP(),
                via1.getORB(),
                via1.getDDRB(),
                via1.getPCR(),
                via1.getIFR(),
                via2.getORB(),
                via2.getDDRB(),
                via2.getPCR(),
                via2.getIFR());
    }

    // ===============================================================
    //  Memory mapping
    // ===============================================================
    protected int readExtraRegister(int address) {
        return -1;
    }

    protected boolean writeExtraRegister(int address, int value) {
        return false;
    }

    protected class DriveMemory extends Memory {

        public DriveMemory() {
            super("C1541 Memory", 0x10000);
        }

        @Override
        public int readByte(int address) {
            address &= 0xFFFF;

            if (address < 0x1000) {
                return ram[address & 0x07FF] & 0xFF;
            }
            if (address >= 0x1800 && address < 0x1C00) {
                return via1.readRegister(address & 0x0F);
            }
            if (address >= 0x1C00 && address < 0x2000) {
                return via2.readRegister(address & 0x0F);
            }
            int extra = readExtraRegister(address);
            if (extra >= 0) {
                return extra & 0xff;
            }
            if (address >= romBase && address - romBase < rom.length) {
                return rom[address - romBase] & 0xFF;
            }
            return 0;
        }

        @Override
        public int writeByte(int address, int value) {
            address &= 0xFFFF;
            value &= 0xFF;

            if (address < 0x1000) {
                ram[address & 0x07FF] = (byte) value;
            } else if (address >= 0x1800 && address < 0x1C00) {
                via1.writeRegister(address & 0x0F, value);
            } else if (address >= 0x1C00 && address < 0x2000) {
                via2.writeRegister(address & 0x0F, value);
            } else if (writeExtraRegister(address, value)) {
                // handled by derived drive hardware
            }
            return value;
        }
    }

    public void seekToTrack(int track) {
        if (track < 1) {
            track = 1;
        }
        if (track > maxTracks) {
            track = maxTracks;
        }

        if (track == currentTrack) {
            return;
        }

        if (sectorDirty) {
            commitWrite();
            sectorDirty = false;
        }

        currentTrack = track;
        stepperHalfTrack = track * 2;
        currentSector = 0;
        sectorPos = 0;

        loadGcrSector();

        log("Seek to Track " + track + " (by loadSelectedToC64)");
    }
}
