/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Models MOS 6526 CIA ports, timer state machines and interrupt logic.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.io;

import jemu.core.device.*;

/** MOS 6526 CIA - Complete implementation with proper timer state machine. */
public class M6526 extends Device {

    // Port constants
    public static final int PORT_A = 0;
    public static final int PORT_B = 1;

    // Interrupt flags
    public static final int INT_TIMERA = 0x01;
    public static final int INT_TIMERB = 0x02;
    public static final int INT_ALARM = 0x04;
    public static final int INT_SERIAL = 0x08;
    public static final int INT_FLAG = 0x10;
    public static final int INT_ANY = 0x80;

    // Control Register A bits
    public static final int CR_START = 0x01;
    public static final int CR_PBON = 0x02;
    public static final int CR_OUTMODE = 0x04;
    public static final int CR_RUNMODE = 0x08;
    public static final int CR_LOAD = 0x10;
    public static final int CRA_INMODE = 0x20;
    public static final int CRA_SPMODE = 0x40;
    public static final int CRA_TODIN = 0x80;

    // Control Register B bits
    public static final int CRB_INMODE_MASK = 0x60;
    public static final int CRB_INMODE_PHI2 = 0x00;
    public static final int CRB_INMODE_CNT = 0x20;
    public static final int CRB_INMODE_TA = 0x40;
    public static final int CRB_INMODE_TACNT = 0x60;
    public static final int CRB_ALARM = 0x80;

    // Timer states
    protected static final int T_STOP = 0;
    protected static final int T_WAIT = 1;
    protected static final int T_LOAD_STOP = 2;
    protected static final int T_LOAD_COUNT = 3;
    protected static final int T_LOAD_WAIT_COUNT = 4;
    protected static final int T_COUNT = 5;
    protected static final int T_COUNT_STOP = 6;

    // I/O Ports
    protected IOPort[] ports = new IOPort[] {new IOPort(IOPort.READ), new IOPort(IOPort.READ)};

    // Timer A
    protected int timerA;
    protected int latchA;
    protected int stateA;
    protected int cra;
    protected int pendingCRA;
    protected boolean flipflopA;
    protected boolean underflowA;
    protected boolean countCyclesA;

    // Timer B
    protected int timerB;
    protected int latchB;
    protected int stateB;
    protected int crb;
    protected int pendingCRB;
    protected boolean flipflopB;
    protected boolean underflowB;
    protected boolean countCyclesB;
    protected boolean countUnderflowB;

    // Time of Day
    protected int tod;
    protected int alarm;
    protected int todLatch;
    protected boolean todLatched;
    protected boolean todStopped;
    protected int todCounter;

    // Serial Data Register
    protected int sdr;
    protected int serialBitCount;
    protected int serialBitsRemaining;

    // Interrupt Control
    protected int icrData; // Interrupt status flags
    protected int icrMask; // Interrupt enable mask
    protected boolean irqNext; // Trigger IRQ on next cycle

    // Interrupt device
    protected Device interruptDevice;
    protected int interruptMask;

    // Cycle counter for timing
    protected long cycles;

    // Debug flags
    protected static boolean debugEnabled = false;
    protected static boolean flagDebug = false;
    protected int flagInterruptCount = 0;

    public M6526() {
        super("MOS 6526 CIA");
        reset();
    }

    public IOPort getPort(int port) {
        return ports[port];
    }

    @Override
    public void reset() {
        // Reset ports
        ports[PORT_A].setPortMode(IOPort.READ);
        ports[PORT_B].setPortMode(IOPort.READ);

        // Reset Timer A
        timerA = 0xFFFF;
        latchA = 0xFFFF;
        stateA = T_STOP;
        cra = 0;
        pendingCRA = -1;
        flipflopA = false;
        underflowA = false;
        countCyclesA = true;

        // Reset Timer B
        timerB = 0xFFFF;
        latchB = 0xFFFF;
        stateB = T_STOP;
        crb = 0;
        pendingCRB = -1;
        flipflopB = false;
        underflowB = false;
        countCyclesB = true;
        countUnderflowB = false;

        // Reset TOD
        tod = 0;
        alarm = 0;
        todLatch = 0;
        todLatched = false;
        todStopped = true;
        todCounter = 0;

        // Reset Serial
        sdr = 0;
        serialBitCount = 0;
        serialBitsRemaining = 0;

        // Reset Interrupts
        icrData = 0;
        icrMask = 0;
        irqNext = false;

        cycles = 0;
        flagInterruptCount = 0;
    }

    public void setInterruptDevice(Device device, int mask) {
        interruptDevice = device;
        interruptMask = mask;
    }

    // ========================================================================
    // Register Read
    // ========================================================================
    public int readPort(int port) {
        switch (port & 0x0F) {
            case 0x00: // PRA - Port A Data
                return ports[PORT_A].read();

            case 0x01: // PRB - Port B Data (with timer output overlay)
                return readPRB();

            case 0x02: // DDRA - Data Direction Register A
                return ports[PORT_A].getPortMode();

            case 0x03: // DDRB - Data Direction Register B
                return ports[PORT_B].getPortMode();

            case 0x04: // TIMALO - Timer A Low
                return timerA & 0xFF;

            case 0x05: // TIMAHI - Timer A High
                return (timerA >> 8) & 0xFF;

            case 0x06: // TIMBLO - Timer B Low
                return timerB & 0xFF;

            case 0x07: // TIMBHI - Timer B High
                return (timerB >> 8) & 0xFF;

            case 0x08: // TOD 10ths
                int result = getTODValue() & 0x0F;
                todLatched = false; // Release latch
                return result;

            case 0x09: // TOD Seconds
                return (getTODValue() >> 8) & 0x7F;

            case 0x0A: // TOD Minutes
                return (getTODValue() >> 16) & 0x7F;

            case 0x0B: // TOD Hours (latches TOD)
                if (!todLatched) {
                    todLatch = tod;
                    todLatched = true;
                }
                return (todLatch >> 24) & 0x9F;

            case 0x0C: // SDR - Serial Data Register
                return sdr;

            case 0x0D: // ICR - Interrupt Control Register (read clears)
                return readICR();

            case 0x0E: // CRA - Control Register A
                return cra;

            case 0x0F: // CRB - Control Register B
                return crb;

            default:
                return 0xFF;
        }
    }

    /** Read Port B with timer output overlay on PB6/PB7. */
    protected int readPRB() {
        int data = ports[PORT_B].read();

        // Timer A output on PB6
        if ((cra & CR_PBON) != 0) {
            data &= 0xBF; // Clear bit 6
            if ((cra & CR_OUTMODE) != 0) {
                // Toggle mode
                if (flipflopA) {
                    data |= 0x40;
                }
            } else {
                // Pulse mode
                if (underflowA) {
                    data |= 0x40;
                }
            }
        }

        // Timer B output on PB7
        if ((crb & CR_PBON) != 0) {
            data &= 0x7F; // Clear bit 7
            if ((crb & CR_OUTMODE) != 0) {
                // Toggle mode
                if (flipflopB) {
                    data |= 0x80;
                }
            } else {
                // Pulse mode
                if (underflowB) {
                    data |= 0x80;
                }
            }
        }

        return data;
    }

    /** Get TOD value (latched or current). */
    protected int getTODValue() {
        return todLatched ? todLatch : tod;
    }

    /** Read ICR and clear interrupt flags. */
    protected int readICR() {
        int result = icrData;
        icrData = 0;
        irqNext = false;

        // Clear interrupt line
        if (interruptDevice != null) {
            interruptDevice.clearInterrupt(interruptMask);
        }

        if (debugEnabled) {
            System.out.println("CIA: ICR read, returning $" + String.format("%02X", result));
        }

        return result;
    }

    // ========================================================================
    // Register Write
    // ========================================================================
    public void writePort(int port, int value) {
        value &= 0xFF;

        switch (port & 0x0F) {
            case 0x00: // PRA - Port A Data
                ports[PORT_A].write(value);
                break;

            case 0x01: // PRB - Port B Data
                ports[PORT_B].write(value);
                break;

            case 0x02: // DDRA - Data Direction Register A
                ports[PORT_A].setPortMode(value);
                break;

            case 0x03: // DDRB - Data Direction Register B
                ports[PORT_B].setPortMode(value);
                break;

            case 0x04: // TIMALO - Timer A Latch Low
                latchA = (latchA & 0xFF00) | value;
                break;

            case 0x05: // TIMAHI - Timer A Latch High
                latchA = (latchA & 0x00FF) | (value << 8);
                // If timer stopped, load immediately
                if (stateA == T_STOP) {
                    timerA = latchA;
                }
                break;

            case 0x06: // TIMBLO - Timer B Latch Low
                latchB = (latchB & 0xFF00) | value;
                break;

            case 0x07: // TIMBHI - Timer B Latch High
                latchB = (latchB & 0x00FF) | (value << 8);
                // If timer stopped, load immediately
                if (stateB == T_STOP) {
                    timerB = latchB;
                }
                break;

            case 0x08: // TOD 10ths / Alarm 10ths
                writeTOD10ths(value);
                break;

            case 0x09: // TOD Seconds / Alarm Seconds
                writeTODSeconds(value);
                break;

            case 0x0A: // TOD Minutes / Alarm Minutes
                writeTODMinutes(value);
                break;

            case 0x0B: // TOD Hours / Alarm Hours
                writeTODHours(value);
                break;

            case 0x0C: // SDR - Serial Data Register
                sdr = value;
                serialBitsRemaining = 8;
                onSerialDataWrite(value);
                break;

            case 0x0D: // ICR - Interrupt Control Register
                writeICR(value);
                break;

            case 0x0E: // CRA - Control Register A
                pendingCRA = value;
                break;

            case 0x0F: // CRB - Control Register B
                pendingCRB = value;
                break;
        }
    }

    // ========================================================================
    // TOD Write Methods
    // ========================================================================
    protected void writeTOD10ths(int value) {
        if ((crb & CRB_ALARM) != 0) {
            // Write to alarm
            alarm = (alarm & 0xFFFFFF00) | (value & 0x0F);
        } else {
            // Write to TOD, start counting
            tod = (tod & 0xFFFFFF00) | (value & 0x0F);
            todStopped = false;
        }
        checkAlarm();
    }

    protected void writeTODSeconds(int value) {
        if ((crb & CRB_ALARM) != 0) {
            alarm = (alarm & 0xFFFF00FF) | ((value & 0x7F) << 8);
        } else {
            tod = (tod & 0xFFFF00FF) | ((value & 0x7F) << 8);
        }
        checkAlarm();
    }

    protected void writeTODMinutes(int value) {
        if ((crb & CRB_ALARM) != 0) {
            alarm = (alarm & 0xFF00FFFF) | ((value & 0x7F) << 16);
        } else {
            tod = (tod & 0xFF00FFFF) | ((value & 0x7F) << 16);
        }
        checkAlarm();
    }

    protected void writeTODHours(int value) {
        // Handle AM/PM toggle at 12:xx
        int hours = value & 0x1F;
        int pm = value & 0x80;

        // Fix 12 hour handling
        if (hours == 0x12) {
            pm ^= 0x80;
        }

        if ((crb & CRB_ALARM) != 0) {
            alarm = (alarm & 0x00FFFFFF) | ((hours | pm) << 24);
        } else {
            tod = (tod & 0x00FFFFFF) | ((hours | pm) << 24);
            todStopped = true; // Stop counting until 10ths written
        }
        checkAlarm();
    }

    // ========================================================================
    // ICR Write
    // ========================================================================
    protected void writeICR(int value) {
        if ((value & 0x80) != 0) {
            // Set bits
            icrMask |= (value & 0x1F);

            if (flagDebug && (value & INT_FLAG) != 0) {
                System.out.println(
                        "CIA: FLAG interrupt ENABLED (mask=$"
                                + String.format("%02X", icrMask)
                                + ")");
            }

            // Check for pending interrupts
            if ((icrData & icrMask & 0x1F) != 0 && (icrData & INT_ANY) == 0) {
                triggerInterrupt();
            }
        } else {
            // Clear bits
            icrMask &= ~value;

            if (flagDebug && (value & INT_FLAG) != 0) {
                System.out.println(
                        "CIA: FLAG interrupt DISABLED (mask=$"
                                + String.format("%02X", icrMask)
                                + ")");
            }
        }
    }

    // ========================================================================
    // Interrupt Handling
    // ========================================================================
    /** Set interrupt flag and trigger IRQ if enabled. */
    public void setInterrupt(int flag) {
        icrData |= flag;

        if (flagDebug && (flag & INT_FLAG) != 0) {
            flagInterruptCount++;
            if (flagInterruptCount <= 50 || flagInterruptCount % 1000 == 0) {
                System.out.println(
                        "CIA FLAG #"
                                + flagInterruptCount
                                + ": icr=$"
                                + String.format("%02X", icrData)
                                + " mask=$"
                                + String.format("%02X", icrMask));
            }
        }

        if ((icrMask & flag) != 0 && (icrData & INT_ANY) == 0) {
            triggerInterrupt();
        }
    }

    /** Trigger the actual interrupt. */
    protected void triggerInterrupt() {
        icrData |= INT_ANY;
        if (interruptDevice != null) {
            interruptDevice.setInterrupt(interruptMask);
        }
    }

    /** Check and trigger alarm interrupt. */
    protected void checkAlarm() {
        if (!todStopped && tod == alarm) {
            setInterrupt(INT_ALARM);
        }
    }

    // ========================================================================
    // Main Cycle - Timer State Machine
    // ========================================================================
    /** Execute one CIA cycle. Call this every PHI2 clock. */
    public void cycle() {
        cycles++;

        // Clear underflow flags (they're pulse, not level)
        underflowA = false;
        underflowB = false;

        // Process pending interrupt
        if (irqNext) {
            irqNext = false;
            if (interruptDevice != null) {
                interruptDevice.setInterrupt(interruptMask);
            }
        }

        // Timer A state machine
        updateTimerA();

        // Timer B state machine
        updateTimerB();

        // Process delayed CR writes
        processDelayedCRA();
        processDelayedCRB();
    }

    // ========================================================================
    // Timer A State Machine
    // ========================================================================
    protected void updateTimerA() {
        switch (stateA) {
            case T_STOP:
                // Do nothing
                break;

            case T_WAIT:
                // Wait one cycle, then count
                stateA = T_COUNT;
                break;

            case T_LOAD_STOP:
                timerA = latchA;
                stateA = T_STOP;
                break;

            case T_LOAD_COUNT:
                timerA = latchA;
                stateA = T_COUNT;
                if (timerA == 0 && countCyclesA) timerAUnderflow();
                break;

            case T_LOAD_WAIT_COUNT:
                timerA = latchA;
                stateA = T_WAIT;
                break;

            case T_COUNT:
                if (countCyclesA) {
                    countTimerA();
                }
                break;

            case T_COUNT_STOP:
                stateA = T_STOP;
                break;
        }
    }

    protected void countTimerA() {
        // The zero detector sees the decrement on this edge, like Timer B.
        // Delaying it to the next edge loses short one-shot NMIs to ICR reads.
        if (timerA != 0) timerA--;
        if (timerA == 0) {
            timerAUnderflow();
        }
    }

    protected void timerAUnderflow() {
        underflowA = true;
        flipflopA = !flipflopA;

        // Set interrupt flag
        icrData |= INT_TIMERA;
        if ((icrMask & INT_TIMERA) != 0 && (icrData & INT_ANY) == 0) {
            icrData |= INT_ANY;
            irqNext = true;
        }

        clockSerialShift();

        // Reload now; hold the following decrement edge in continuous mode.
        // Together with decrement-edge zero detection this gives latch+1.
        timerA = latchA;

        // One-shot mode?
        if ((cra & CR_RUNMODE) != 0) {
            cra &= ~CR_START;
            stateA = T_STOP;
        } else {
            stateA = T_LOAD_COUNT;
        }
    }

    protected void clockSerialShift() {
        if (serialBitsRemaining > 0 && --serialBitsRemaining == 0) {
            setInterrupt(INT_SERIAL);
        }
    }

    // ========================================================================
    // Timer B State Machine
    // ========================================================================
    protected void updateTimerB() {
        switch (stateB) {
            case T_STOP:
                // Do nothing
                break;

            case T_WAIT:
                stateB = T_COUNT;
                break;

            case T_LOAD_STOP:
                timerB = latchB;
                stateB = T_STOP;
                break;

            case T_LOAD_COUNT:
                timerB = latchB;
                stateB = T_COUNT;
                if (timerB == 0 && countCyclesB) timerBUnderflow();
                break;

            case T_LOAD_WAIT_COUNT:
                timerB = latchB;
                stateB = T_WAIT;
                break;

            case T_COUNT:
                if (countUnderflowB) {
                    // Count Timer A underflows
                    if (underflowA) {
                        countTimerB();
                    }
                } else if (countCyclesB) {
                    // Count PHI2 cycles
                    countTimerB();
                }
                break;

            case T_COUNT_STOP:
                stateB = T_STOP;
                break;
        }
    }

    protected void countTimerB() {
        if (countUnderflowB) {
            // In cascaded mode zero is sampled by the next Timer A pulse.
            // The intervening PHI2 clocks must not shorten latch+1 input
            // pulses to latch pulses (raster-synchronised NMIs would drift).
            if (timerB == 0) timerBUnderflow();
            else timerB--;
            return;
        }
        // Zero is detected on the decrement edge, not one PHI2 later.
        // Reload holds counting for the following cycle (latch+1 period).
        if (timerB != 0) timerB--;
        if (timerB == 0) {
            timerBUnderflow();
        }
    }

    protected void timerBUnderflow() {
        underflowB = true;
        flipflopB = !flipflopB;
        timerB = latchB;

        // Set interrupt flag
        icrData |= INT_TIMERB;
        if ((icrMask & INT_TIMERB) != 0 && (icrData & INT_ANY) == 0) {
            icrData |= INT_ANY;
            irqNext = true;
        }

        // One-shot mode?
        if ((crb & CR_RUNMODE) != 0) {
            crb &= ~CR_START;
            stateB = T_LOAD_STOP;
        } else {
            stateB = T_LOAD_COUNT;
        }
    }

    // ========================================================================
    // Delayed Control Register Processing
    // ========================================================================
    protected void processDelayedCRA() {
        if (pendingCRA < 0) {
            return;
        }

        int value = pendingCRA;
        pendingCRA = -1;

        // Update input mode
        countCyclesA = (value & CRA_INMODE) == 0;

        switch (stateA) {
            case T_STOP:
            case T_LOAD_STOP:
                if ((value & CR_START) != 0) {
                    if ((value & CR_LOAD) != 0) {
                        stateA = T_LOAD_WAIT_COUNT;
                    } else {
                        timerA = latchA;
                        stateA = T_WAIT;
                    }
                } else {
                    if ((value & CR_LOAD) != 0) {
                        stateA = T_LOAD_STOP;
                    }
                }
                break;

            case T_COUNT:
                if ((value & CR_START) != 0) {
                    if ((value & CR_LOAD) != 0) {
                        stateA = T_LOAD_WAIT_COUNT;
                    }
                    // Otherwise continue counting
                } else {
                    if ((value & CR_LOAD) != 0) {
                        stateA = T_LOAD_STOP;
                    } else {
                        stateA = T_COUNT_STOP;
                    }
                }
                break;

            case T_LOAD_COUNT:
            case T_WAIT:
                if ((value & CR_START) != 0) {
                    if ((value & CR_LOAD) != 0) {
                        stateA = T_LOAD_WAIT_COUNT;
                    }
                } else {
                    stateA = T_COUNT_STOP;
                }
                break;
        }

        // Store CR without LOAD bit
        cra = value & ~CR_LOAD;
    }

    protected void processDelayedCRB() {
        if (pendingCRB < 0) {
            return;
        }

        int value = pendingCRB;
        pendingCRB = -1;

        // Update input mode
        int inmode = value & CRB_INMODE_MASK;
        countCyclesB = (inmode == CRB_INMODE_PHI2);
        countUnderflowB = (inmode == CRB_INMODE_TA) || (inmode == CRB_INMODE_TACNT);

        switch (stateB) {
            case T_STOP:
            case T_LOAD_STOP:
                if ((value & CR_START) != 0) {
                    if ((value & CR_LOAD) != 0) {
                        stateB = T_LOAD_WAIT_COUNT;
                    } else {
                        timerB = latchB;
                        stateB = T_WAIT;
                    }
                } else {
                    if ((value & CR_LOAD) != 0) {
                        stateB = T_LOAD_STOP;
                    }
                }
                break;

            case T_COUNT:
                if ((value & CR_START) != 0) {
                    if ((value & CR_LOAD) != 0) {
                        stateB = T_LOAD_WAIT_COUNT;
                    }
                } else {
                    if ((value & CR_LOAD) != 0) {
                        stateB = T_LOAD_STOP;
                    } else {
                        stateB = T_COUNT_STOP;
                    }
                }
                break;

            case T_LOAD_COUNT:
            case T_WAIT:
                if ((value & CR_START) != 0) {
                    if ((value & CR_LOAD) != 0) {
                        stateB = T_LOAD_WAIT_COUNT;
                    }
                } else {
                    stateB = T_COUNT_STOP;
                }
                break;
        }

        // Store CR without LOAD bit
        crb = value & ~CR_LOAD;
    }

    // ========================================================================
    // TOD Clock
    // ========================================================================
    /**
     * Call this at 60Hz (NTSC) or 50Hz (PAL) rate. Or use todCycle() for cycle-accurate counting.
     */
    public void todTick() {
        if (todStopped) {
            return;
        }

        int divisor = (cra & CRA_TODIN) != 0 ? 5 : 6;
        if (++todCounter >= divisor) {
            todCounter = 0;
            incrementTOD();
            checkAlarm();
        }
    }

    /**
     * Cycle-accurate TOD update. Call every PHI2 cycle. Divides by 6 (50Hz mode) or 5 (60Hz mode)
     * to get 10ths of seconds.
     */
    public void todCycle() {
        if (todStopped) {
            return;
        }

        int divisor = (cra & CRA_TODIN) != 0 ? 5 : 6;

        if (todCounter == 0) {
            todCounter = (1000000 / 10) / divisor; // Approx cycles per 0.1s
            incrementTOD();
            checkAlarm();
        } else {
            todCounter--;
        }
    }

    /** Increment TOD by one tenth of a second. */
    protected void incrementTOD() {
        // 10ths (0-9)
        int tenths = (tod & 0x0F) + 1;
        if (tenths < 10) {
            tod = (tod & 0xFFFFFFF0) | tenths;
            return;
        }
        tod &= 0xFFFFFFF0;

        // Seconds (00-59 BCD)
        int secs = ((tod >> 8) & 0x7F);
        secs = incrementBCD(secs);
        if (secs < 0x60) {
            tod = (tod & 0xFFFF00FF) | (secs << 8);
            return;
        }
        tod &= 0xFFFF00FF;

        // Minutes (00-59 BCD)
        int mins = ((tod >> 16) & 0x7F);
        mins = incrementBCD(mins);
        if (mins < 0x60) {
            tod = (tod & 0xFF00FFFF) | (mins << 16);
            return;
        }
        tod &= 0xFF00FFFF;

        // Hours (01-12 BCD with AM/PM)
        int hours = ((tod >> 24) & 0x9F);
        int pm = hours & 0x80;
        hours &= 0x1F;

        hours = incrementBCD(hours);
        if (hours == 0x12) {
            pm ^= 0x80; // Toggle AM/PM at 12
        } else if (hours == 0x13) {
            hours = 0x01; // Wrap from 12 to 1
        }

        tod = (tod & 0x00FFFFFF) | ((hours | pm) << 24);
    }

    /** Increment a BCD value. */
    protected int incrementBCD(int value) {
        value++;
        if ((value & 0x0F) > 0x09) {
            value += 0x06;
        }
        return value;
    }

    // ========================================================================
    // FLAG Pin (directly triggers INT_FLAG)
    // ========================================================================
    /** Trigger FLAG interrupt (active low edge on FLAG pin). */
    public void triggerFlag() {
        setInterrupt(INT_FLAG);
    }

    // ========================================================================
    // CNT Pin for external counting
    // ========================================================================
    /** External CNT pin pulse (for Timer A in CNT mode). */
    public void pulseCountA() {
        if (!countCyclesA && stateA == T_COUNT) {
            countTimerA();
        }
    }

    /** External CNT pin pulse (for Timer B in CNT mode). */
    public void pulseCountB() {
        int inmode = crb & CRB_INMODE_MASK;
        if ((inmode == CRB_INMODE_CNT || inmode == CRB_INMODE_TACNT) && stateB == T_COUNT) {
            countTimerB();
        }
    }

    // ========================================================================
    // State Access Methods (for snapshots, debugging)
    // ========================================================================
    // Timer A
    public int getTimerA() {
        return timerA;
    }

    public void setTimerA(int value) {
        timerA = value & 0xFFFF;
    }

    public int getLatchA() {
        return latchA;
    }

    public void setLatchA(int value) {
        latchA = value & 0xFFFF;
    }

    public int getCRA() {
        return cra;
    }

    public void setCRA(int value) {
        cra = value & 0xFF;
    }

    // Timer B
    public int getTimerB() {
        return timerB;
    }

    public void setTimerB(int value) {
        timerB = value & 0xFFFF;
    }

    public int getLatchB() {
        return latchB;
    }

    public void setLatchB(int value) {
        latchB = value & 0xFFFF;
    }

    public int getCRB() {
        return crb;
    }

    public void setCRB(int value) {
        crb = value & 0xFF;
    }

    // Interrupts
    public int getICR() {
        return icrData;
    }

    public void setICR(int value) {
        icrData = value & 0xFF;
    }

    public int getICRMask() {
        return icrMask;
    }

    public void setICRMask(int value) {
        icrMask = value & 0x1F;
    }

    // TOD
    public int getTOD() {
        return tod;
    }

    public void setTOD(int value) {
        tod = value;
    }

    public int getAlarm() {
        return alarm;
    }

    public void setAlarm(int value) {
        alarm = value;
    }

    public boolean isTODStopped() {
        return todStopped;
    }

    public void setTODStopped(boolean stopped) {
        todStopped = stopped;
    }

    // SDR
    public int getSDR() {
        return sdr;
    }

    public void setSDR(int value) {
        sdr = value & 0xFF;
    }

    // Legacy compatibility methods
    public void setCountA(int value) {
        setTimerA(value);
    }

    public void setCountB(int value) {
        setTimerB(value);
    }

    public int getCountA() {
        return getTimerA();
    }

    public int getCountB() {
        return getTimerB();
    }

    public void setTimeOfDay(byte hours, byte minutes, byte seconds, byte tenths) {
        tod =
                ((hours & 0x9F) << 24)
                        | ((minutes & 0x7F) << 16)
                        | ((seconds & 0x7F) << 8)
                        | (tenths & 0x0F);
    }

    public void setAlarm(byte hours, byte minutes, byte seconds, byte tenths) {
        alarm =
                ((hours & 0x9F) << 24)
                        | ((minutes & 0x7F) << 16)
                        | ((seconds & 0x7F) << 8)
                        | (tenths & 0x0F);
    }

    public void setEnabledInterrupts(int value) {
        icrMask = value & 0x1F;
    }

    public void setActiveInterrupts(int value) {
        icrData = value & 0xFF;
    }

    public void setTimeOfDayStopped(boolean value) {
        todStopped = value;
    }

    public void setTimeOfDayTicks(int value) {
        todCounter = value;
    }

    public void clearTimeLatch() {
        todLatched = false;
    }

    // Debug
    public static void setDebugEnabled(boolean enabled) {
        debugEnabled = enabled;
    }

    public static void setFlagDebug(boolean enabled) {
        flagDebug = enabled;
    }

    public int getFlagInterruptCount() {
        return flagInterruptCount;
    }

    // Timer state for debugging
    public int getTimerAState() {
        return stateA;
    }

    public int getTimerBState() {
        return stateB;
    }

    public String getTimerAStateString() {
        return getStateString(stateA);
    }

    public String getTimerBStateString() {
        return getStateString(stateB);
    }

    /** Get flipflop A state (for PB6 output) */
    public boolean getFlipflopA() {
        return flipflopA;
    }

    /** Get flipflop B state (for PB7 output) */
    public boolean getFlipflopB() {
        return flipflopB;
    }

    /** Get underflow A state (for PB6 pulse output) */
    public boolean getUnderflowA() {
        return underflowA;
    }

    /** Get underflow B state (for PB7 pulse output) */
    public boolean getUnderflowB() {
        return underflowB;
    }

    /** Get Port A output register value */
    public int getPortAOutput() {
        return ports[PORT_A].getOutput();
    }

    public void triggerSPInterrupt() {
        setInterrupt(INT_SERIAL);
    }

    public void receiveSerialByte(int value) {
        sdr = value & 0xFF;
        serialBitsRemaining = 0;
        setInterrupt(INT_SERIAL);
    }

    protected void onSerialDataWrite(int value) {}

    /** Get Port A DDR */
    public int getPortADDR() {
        return ports[PORT_A].getPortMode();
    }

    protected String getStateString(int state) {
        switch (state) {
            case T_STOP:
                return "STOP";
            case T_WAIT:
                return "WAIT";
            case T_LOAD_STOP:
                return "LOAD_STOP";
            case T_LOAD_COUNT:
                return "LOAD_COUNT";
            case T_LOAD_WAIT_COUNT:
                return "LOAD_WAIT_COUNT";
            case T_COUNT:
                return "COUNT";
            case T_COUNT_STOP:
                return "COUNT_STOP";
            default:
                return "UNKNOWN";
        }
    }
}
