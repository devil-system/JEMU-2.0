/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulation of the MOS 6522 VIA used by the Oric-1 and Oric Atmos.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.oric;

import jemu.core.cpu.MC6502;
import jemu.core.device.Device;
import jemu.core.device.sound.AY_3_8910;

/**
 * Emulation of the MOS 6522 VIA used by the Oric-1 and Oric Atmos.
 *
 * <p>The Oric has a single 6522 at $0300-$030F. On the Atmos it is also mirrored across
 * $031C-$03FF. Two peripherals hang off it:
 *
 * <ul>
 *   <li>the keyboard matrix is driven by port B (row select, PB0-PB2, with PB3 signalling "a key is
 *       pressed") and read through the AY-3-8912 I/O port A (the column scanner);
 *   <li>the AY-3-8912 sound chip is controlled through CA2/CB2 (bus control) with its data/register
 *       bus on port A.
 * </ul>
 *
 * <p>This is a straight port of the reference JOric 6522 model (which itself is based on JEMU),
 * adapted to JEMU's {@link Device} model.
 */
public class OricVia extends Device implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    /** MC6502 IRQ source bit reserved for the VIA. */
    static final int IRQ_SOURCE = 0x02;

    // Register numbers.
    private static final int REG_ORB = 0, REG_ORA = 1, REG_DDRB = 2, REG_DDRA = 3;
    private static final int REG_T1C_L = 4, REG_T1C_H = 5, REG_T1L_L = 6, REG_T1L_H = 7;
    private static final int REG_T2C_L = 8, REG_T2C_H = 9, REG_SR = 10, REG_ACR = 11;
    private static final int REG_PCR = 12, REG_IFR = 13, REG_IER = 14, REG_ORA_NH = 15;

    // Interrupt flag register bits.
    private static final int IFR_CA2 = 0x01,
            IFR_CA1 = 0x02,
            IFR_SR = 0x04,
            IFR_CB2 = 0x08,
            IFR_CB1 = 0x10,
            IFR_T2 = 0x20,
            IFR_T1 = 0x40,
            IFR_IRQ = 0x80;

    // PCR control modes.
    private static final int MODE_MANUAL_LOW = 6, MODE_MANUAL_HIGH = 7;
    protected int outputRegisterB, inputRegisterB, portBPins, dataDirectionRegisterB;
    protected int outputRegisterA, inputRegisterA, portAPins, dataDirectionRegisterA;
    protected int timer1Counter, timer1Latch;
    protected int timer2Counter, timer2Latch;
    protected int shiftRegister;

    protected int auxiliaryControlRegister;
    protected int peripheralControlRegister;
    protected int interruptFlagRegister;
    protected int interruptEnableRegister;

    protected int ca1, ca2, cb1, cb2;
    protected int ca1ControlMode, ca2ControlMode, cb1ControlMode, cb2ControlMode;
    private boolean timer1HasShot, timer2HasShot;
    private boolean timer1Loaded, timer2Loaded;

    protected MC6502 cpu;
    protected OricKeyboard keyboard;
    protected AY_3_8910 psg;

    private int addressLatch; // AY-3-8912 register select latch

    public OricVia(MC6502 cpu, OricKeyboard keyboard, AY_3_8910 psg) {
        super("6522 VIA");
        this.cpu = cpu;
        this.keyboard = keyboard;
        this.psg = psg;
    }

    @Override
    public void reset() {
        outputRegisterB = inputRegisterB = portBPins = dataDirectionRegisterB = 0;
        outputRegisterA = inputRegisterA = portAPins = dataDirectionRegisterA = 0;
        timer1Counter = timer1Latch = 0;
        timer2Counter = timer2Latch = 0;
        shiftRegister = 0;
        auxiliaryControlRegister = peripheralControlRegister = 0;
        interruptFlagRegister = interruptEnableRegister = 0;
        ca1 = ca2 = cb1 = cb2 = 0;
        ca1ControlMode = ca2ControlMode = cb1ControlMode = cb2ControlMode = 0;
        timer1HasShot = timer2HasShot = false;
        timer1Loaded = timer2Loaded = false;
        addressLatch = 0;
        if (cpu != null) cpu.clearIRQ(IRQ_SOURCE);
    }

    // ------------------------------------------------------------------
    // Register access (called by the Oric memory map for $0300-$030F/$031C-)
    // ------------------------------------------------------------------
    public int readRegister(int address) {
        boardRegisters.transfer(1);
        int value = 0;
        switch (address & 0x000F) {
            case REG_ORB:
                if ((auxiliaryControlRegister & 0x02) == 0)
                    value = getPortBPins() & (~dataDirectionRegisterB);
                else value = inputRegisterB & (~dataDirectionRegisterB);
                value = value | (outputRegisterB & dataDirectionRegisterB);
                interruptFlagRegister &= ~(IFR_CB1 | IFR_CB2);
                updateIFRTopBit();
                break;
            case REG_ORA:
                if ((auxiliaryControlRegister & 0x01) == 0) value = getPortAPins();
                else value = inputRegisterA;
                interruptFlagRegister &= ~(IFR_CA1 | IFR_CA2);
                updateIFRTopBit();
                break;
            case REG_DDRB:
                value = dataDirectionRegisterB;
                break;
            case REG_DDRA:
                value = dataDirectionRegisterA;
                break;
            case REG_T1C_L:
                value = timer1Counter & 0xFF;
                interruptFlagRegister &= ~IFR_T1;
                updateIFRTopBit();
                break;
            case REG_T1C_H:
                value = (timer1Counter >> 8) & 0xFF;
                break;
            case REG_T1L_L:
                value = timer1Latch & 0xFF;
                break;
            case REG_T1L_H:
                value = (timer1Latch >> 8) & 0xFF;
                break;
            case REG_T2C_L:
                value = timer2Counter & 0xFF;
                interruptFlagRegister &= ~IFR_T2;
                updateIFRTopBit();
                break;
            case REG_T2C_H:
                value = (timer2Counter >> 8) & 0xFF;
                break;
            case REG_SR:
                value = shiftRegister;
                interruptFlagRegister &= ~IFR_SR;
                updateIFRTopBit();
                break;
            case REG_ACR:
                value = auxiliaryControlRegister;
                break;
            case REG_PCR:
                value = peripheralControlRegister;
                break;
            case REG_IFR:
                value = interruptFlagRegister;
                break;
            case REG_IER:
                value = interruptEnableRegister | IFR_IRQ;
                break;
            case REG_ORA_NH:
                if ((auxiliaryControlRegister & 0x01) == 0) value = getPortAPins();
                else value = inputRegisterA;
                break;
        }
        return value & 0xFF;
    }

    public void writeRegister(int address, int value) {
        boardRegisters.transfer(-1);
        switch (address & 0x000F) {
            case REG_ORB:
                outputRegisterB = value;
                updatePortBPins();
                interruptFlagRegister &= ~(IFR_CB1 | IFR_CB2);
                updateIFRTopBit();
                driveAy();
                break;
            case REG_ORA:
                outputRegisterA = value;
                updatePortAPins();
                interruptFlagRegister &= ~(IFR_CA1 | IFR_CA2);
                updateIFRTopBit();
                driveAy();
                break;
            case REG_DDRB:
                dataDirectionRegisterB = value;
                updatePortBPins();
                break;
            case REG_DDRA:
                dataDirectionRegisterA = value;
                updatePortAPins();
                break;
            case REG_T1C_L:
                timer1Latch = (timer1Latch & 0xFF00) | (value & 0xFF);
                break;
            case REG_T1C_H:
                timer1Latch = (timer1Latch & 0x00FF) | ((value << 8) & 0xFF00);
                timer1Counter = timer1Latch;
                timer1Loaded = true;
                interruptFlagRegister &= ~IFR_T1;
                updateIFRTopBit();
                timer1HasShot = false;
                break;
            case REG_T1L_L:
                timer1Latch = (timer1Latch & 0xFF00) | (value & 0xFF);
                break;
            case REG_T1L_H:
                timer1Latch = (timer1Latch & 0x00FF) | ((value << 8) & 0xFF00);
                interruptFlagRegister &= ~IFR_T1;
                updateIFRTopBit();
                break;
            case REG_T2C_L:
                timer2Latch = value & 0xFF;
                break;
            case REG_T2C_H:
                timer2Counter = timer2Latch | ((value << 8) & 0xFF00);
                timer2Loaded = true;
                interruptFlagRegister &= ~IFR_T2;
                updateIFRTopBit();
                timer2HasShot = false;
                break;
            case REG_SR:
                shiftRegister = value;
                interruptFlagRegister &= ~IFR_SR;
                updateIFRTopBit();
                break;
            case REG_ACR:
                auxiliaryControlRegister = value;
                break;
            case REG_PCR:
                peripheralControlRegister = value;
                updateControlPins();
                break;
            case REG_IFR:
                interruptFlagRegister &= ~(value & 0x7F);
                updateIFRTopBit();
                break;
            case REG_IER:
                if ((value & 0x80) == 0) interruptEnableRegister &= ~(value & 0xFF);
                else interruptEnableRegister |= (value & 0xFF);
                interruptEnableRegister &= 0x7F;
                updateIFRTopBit();
                break;
            case REG_ORA_NH:
                outputRegisterA = value;
                updatePortAPins();
                driveAy();
                break;
        }
    }

    // ------------------------------------------------------------------
    // Cycle clocking - timers and the AY-3-8912 control bus
    // ------------------------------------------------------------------
    public void emulateCycle() {
        int t1Mode = (auxiliaryControlRegister & 0x40) >> 6;
        int t2Mode = (auxiliaryControlRegister & 0x20) >> 5;

        // The load cycle does not decrement a VIA timer. Timer 1 signals after
        // it has wrapped through $FFFF; in continuous mode it then reloads.
        if (!timer1Loaded) {
            if (timer1Counter == 0xFFFF) {
                if (t1Mode == 0) {
                    if (!timer1HasShot) {
                        interruptFlagRegister |= IFR_T1;
                        updateIFRTopBit();
                        timer1HasShot = true;
                    }
                    timer1Counter = 0xFFFE;
                } else {
                    timer1Counter = timer1Latch;
                    interruptFlagRegister |= IFR_T1;
                    updateIFRTopBit();
                    timer1HasShot = true;
                }
            } else {
                timer1Counter = (timer1Counter - 1) & 0xFFFF;
            }
        } else {
            timer1Loaded = false;
        }

        // Timer 2 asserts at zero and continues counting down. PB6 pulse-count
        // mode is intentionally left inactive, matching JOric's implementation.
        if (!timer2Loaded) {
            if (t2Mode == 0) {
                if (!timer2HasShot && timer2Counter == 0) {
                    interruptFlagRegister |= IFR_T2;
                    updateIFRTopBit();
                    timer2HasShot = true;
                }
                timer2Counter = (timer2Counter - 1) & 0xFFFF;
            }
        } else {
            timer2Loaded = false;
        }

        driveAy();
    }

    /** Re-reads the keyboard and AY column state so the CPU sees live input. */
    public void pollKeyboard() {
        // Keyboard state is read through getPortBPins(); nothing else to do here,
        // but keep the AY control bus fresh.
        driveAy();
    }

    /**
     * Updates the AY-3-8912 bus control based on the current CA2/CB2 output levels and the data
     * present on port A, exactly as the reference JOric model does.
     */
    protected void driveAy() {
        if (psg == null) return;
        boolean busControl1 = (ca2 == 1); // BDIR
        boolean busDirection = (cb2 == 1); // BC1/BC2 tied together

        int data = getPortAPins();
        if (busDirection) {
            if (busControl1) {
                addressLatch = data & 0x0F;
                psg.setSelectedRegister(addressLatch);
            } else {
                psg.setRegister(psg.getSelectedRegister(), data);
            }
        } else if (busControl1) {
            // AY -> VIA read of a register is not emulated (games never rely on it).
        }
    }

    /** Column value for the keyboard scanner, taken from AY register 14. */
    public int getPortAForKeyboard() {
        return psg != null ? (psg.getRegister(0x0E) & 0xFF) : 0xFF;
    }

    protected void updatePortAPins() {
        int inputPins = (portAPins & (~dataDirectionRegisterA));
        int outputPins = (outputRegisterA & dataDirectionRegisterA);
        portAPins = inputPins | outputPins;
    }

    protected void updatePortBPins() {
        int inputPins = (portBPins & (~dataDirectionRegisterB));
        int outputPins = (outputRegisterB & dataDirectionRegisterB);
        portBPins = inputPins | outputPins;
    }

    protected void updateControlPins() {
        ca2ControlMode = (peripheralControlRegister & 0x0E) >> 1;
        cb2ControlMode = (peripheralControlRegister & 0xE0) >> 5;
        if (ca2ControlMode == MODE_MANUAL_LOW) ca2 = 0;
        if (ca2ControlMode == MODE_MANUAL_HIGH) ca2 = 1;
        if (cb2ControlMode == MODE_MANUAL_LOW) cb2 = 0;
        if (cb2ControlMode == MODE_MANUAL_HIGH) cb2 = 1;
    }

    protected void updateIFRTopBit() {
        boolean irq = (interruptFlagRegister & interruptEnableRegister & 0x7F) != 0;
        boolean wasIrq = (interruptFlagRegister & IFR_IRQ) != 0;
        if (irq) interruptFlagRegister |= IFR_IRQ;
        else interruptFlagRegister &= ~IFR_IRQ;
        if (irq && !wasIrq) {
            if (cpu != null) cpu.setIRQ(IRQ_SOURCE);
        } else if (!irq && wasIrq) {
            if (cpu != null) cpu.clearIRQ(IRQ_SOURCE);
        }
    }

    public int getPortAPins() {
        return portAPins;
    }

    public int getPortAPinsRaw() {
        return portAPins;
    }

    /**
     * Returns the current VIA port B pins. PB0-PB2 select the keyboard row and PB3 is the "key
     * pressed" line: it is an <em>input</em> driven by the keyboard hardware, so it must reflect
     * the scan result even though the ROM writes B8 (bit 3 set) into the output register.
     */
    public int getPortBPins() {
        if (keyboard != null
                && keyboard.isKeyPressed(outputRegisterB & 0x07, getPortAForKeyboard())) {
            return 0x08 | (portBPins & 0xF7);
        } else {
            return portBPins & 0xF7;
        }
    }

    public int getPortBPinsRaw() {
        return portBPins;
    }

    public int getCa2() {
        return ca2;
    }

    public int getCb2() {
        return cb2;
    }
}
