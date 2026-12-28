/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MOS 6522 VIA (Versatile Interface Adapter) Emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.io;

import jemu.core.device.Device;

/**
 * MOS 6522 VIA (Versatile Interface Adapter) Emulation.
 *
 * <p>Corrected timer behavior to match real hardware: - Timer 1 fires on underflow (0 -> FFFF),
 * reloads in free-run - Timer 2 continues counting after firing (only IRQ is one-shot) - Proper
 * cycle-accurate interrupt timing
 */
public class VIA6522 extends Device implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    // Register offsets
    public static final int REG_ORB = 0x00;
    public static final int REG_ORA = 0x01;
    public static final int REG_DDRB = 0x02;
    public static final int REG_DDRA = 0x03;
    public static final int REG_T1CL = 0x04;
    public static final int REG_T1CH = 0x05;
    public static final int REG_T1LL = 0x06;
    public static final int REG_T1LH = 0x07;
    public static final int REG_T2CL = 0x08;
    public static final int REG_T2CH = 0x09;
    public static final int REG_SR = 0x0A;
    public static final int REG_ACR = 0x0B;
    public static final int REG_PCR = 0x0C;
    public static final int REG_IFR = 0x0D;
    public static final int REG_IER = 0x0E;
    public static final int REG_ORA_NH = 0x0F;

    // Interrupt flags
    public static final int INT_CA2 = 0x01;
    public static final int INT_CA1 = 0x02;
    public static final int INT_SR = 0x04;
    public static final int INT_CB2 = 0x08;
    public static final int INT_CB1 = 0x10;
    public static final int INT_T2 = 0x20;
    public static final int INT_T1 = 0x40;
    public static final int INT_IRQ = 0x80;

    // Registers
    protected int ira = 255, irb = 255;
    protected int ora;
    protected int orb;
    protected int ddra;
    protected int ddrb;
    protected int t1c;
    protected int t1l;
    protected int t2c;
    protected int t2l;
    protected int sr;
    protected int acr;
    protected int pcr;
    protected int ifr;
    protected int ier;

    // Control line states
    protected boolean ca1;
    protected boolean ca2;
    protected boolean cb1;
    protected boolean cb2;

    // Previous CA2/CB2 output states (for change detection)
    protected boolean lastCa2Output;
    protected boolean lastCb2Output;
    // True while the control line is configured as an output (mode 4-7).
    // Used so the handler also fires on the first input->output transition
    // (e.g. the cassette motor's first "manual LOW" write), not only on level
    // changes.
    protected boolean lastCa2WasOutput;
    protected boolean lastCb2WasOutput;

    // Timer states
    protected boolean t1Running;
    protected boolean t1Reload; // flag: reload pending after underflow
    protected boolean t1Fired; // flag: has fired (one-shot mode)
    protected boolean t2Running;
    protected boolean t2Fired; // flag: T2 has fired its one-shot IRQ

    // Pulse output restore flags
    protected boolean ca2PulsePending;
    protected boolean cb2PulsePending;

    // Port handlers
    protected VIAPortHandler portAHandler;
    protected VIAPortHandler portBHandler;

    // Control line output handlers
    protected ControlLineHandler ca2Handler;
    protected ControlLineHandler cb2Handler;

    // Interrupt device
    protected Device interruptDevice;
    protected int interruptMask;

    /** Handler interface for CA2/CB2 output changes. */
    public interface ControlLineHandler {
        void onStateChanged(boolean state);
    }

    public VIA6522(String name) {
        super(name);
        reset();
    }

    @Override
    public void reset() {
        ira = irb = 255;
        ora = 0;
        orb = 0;
        ddra = 0;
        ddrb = 0;
        t1c = 0xFFFF;
        t1l = 0xFFFF;
        t2c = 0xFFFF;
        t2l = 0xFF;
        sr = 0;
        acr = 0;
        pcr = 0;
        ifr = 0;
        ier = 0;
        ca1 = false;
        ca2 = false;
        cb1 = false;
        cb2 = false;
        lastCa2Output = false;
        lastCb2Output = false;
        lastCa2WasOutput = false;
        lastCb2WasOutput = false;
        t1Running = false;
        t1Reload = false;
        t1Fired = false;
        t2Running = false;
        t2Fired = false;
        ca2PulsePending = false;
        cb2PulsePending = false;
    }

    public void setInterruptDevice(Device device, int mask) {
        this.interruptDevice = device;
        this.interruptMask = mask;
    }

    public void setPortAHandler(VIAPortHandler handler) {
        this.portAHandler = handler;
    }

    public void setPortBHandler(VIAPortHandler handler) {
        this.portBHandler = handler;
    }

    public void setCA2Handler(ControlLineHandler handler) {
        this.ca2Handler = handler;
    }

    public void setCB2Handler(ControlLineHandler handler) {
        this.cb2Handler = handler;
    }

    // ==================== Register Access ====================
    public int readRegister(int reg) {
        boardRegisters.transfer(1);
        reg &= 0x0F;
        switch (reg) {
            case REG_ORB:
                clearInterrupt(INT_CB1 | INT_CB2);
                return (acr & 2) != 0 ? (orb & ddrb) | (irb & ~ddrb & 255) : readPortB();
            case REG_ORA:
                clearInterrupt(INT_CA1 | INT_CA2);
                handleCA2Handshake(true);
                return (acr & 1) != 0 ? (ora & ddra) | (ira & ~ddra & 255) : readPortA();
            case REG_DDRB:
                return ddrb;
            case REG_DDRA:
                return ddra;
            case REG_T1CL:
                clearInterrupt(INT_T1);
                return t1c & 0xFF;
            case REG_T1CH:
                return (t1c >> 8) & 0xFF;
            case REG_T1LL:
                return t1l & 0xFF;
            case REG_T1LH:
                return (t1l >> 8) & 0xFF;
            case REG_T2CL:
                clearInterrupt(INT_T2);
                return t2c & 0xFF;
            case REG_T2CH:
                return (t2c >> 8) & 0xFF;
            case REG_SR:
                clearInterrupt(INT_SR);
                return sr;
            case REG_ACR:
                return acr;
            case REG_PCR:
                return pcr;
            case REG_IFR:
                return ifr;
            case REG_IER:
                return ier | 0x80;
            case REG_ORA_NH:
                return (acr & 1) != 0 ? (ora & ddra) | (ira & ~ddra & 255) : readPortA();
            default:
                return 0xFF;
        }
    }

    public void writeRegister(int reg, int value) {
        boardRegisters.transfer(-1);
        reg &= 0x0F;
        value &= 0xFF;

        switch (reg) {
            case REG_ORB:
                clearInterrupt(INT_CB1 | INT_CB2);
                orb = value;
                writePortB();
                handleCB2Handshake(true);
                break;
            case REG_ORA:
                clearInterrupt(INT_CA1 | INT_CA2);
                ora = value;
                writePortA();
                handleCA2Handshake(false);
                break;
            case REG_DDRB:
                ddrb = value;
                writePortB();
                break;
            case REG_DDRA:
                ddra = value;
                writePortA();
                break;
            case REG_T1CL:
            case REG_T1LL:
                t1l = (t1l & 0xFF00) | value;
                break;
            case REG_T1CH:
                t1l = (t1l & 0x00FF) | (value << 8);
                t1c = t1l;
                clearInterrupt(INT_T1);
                t1Running = true;
                t1Fired = false;
                t1Reload = false;
                // PB7 output mode - set PB7 low on T1 load
                if ((acr & 0x80) != 0) {
                    orb &= 0x7F;
                    writePortB();
                }
                break;
            case REG_T1LH:
                t1l = (t1l & 0x00FF) | (value << 8);
                clearInterrupt(INT_T1);
                break;
            case REG_T2CL:
                t2l = value;
                break;
            case REG_T2CH:
                t2c = t2l | (value << 8);
                clearInterrupt(INT_T2);
                t2Running = true;
                t2Fired = false;
                break;
            case REG_SR:
                sr = value;
                clearInterrupt(INT_SR);
                break;
            case REG_ACR:
                acr = value;
                // If switching to free-run mode and timer was stopped,
                // re-enable it
                if ((value & 0x40) != 0 && !t1Running) {
                    t1Running = true;
                    t1Fired = false;
                }
                break;
            case REG_PCR:
                pcr = value;
                updateCA2Output();
                updateCB2Output();
                break;
            case REG_IFR:
                clearInterrupt(value & 0x7F);
                break;
            case REG_IER:
                if ((value & 0x80) != 0) {
                    ier |= (value & 0x7F);
                } else {
                    ier &= ~(value & 0x7F);
                }
                updateInterrupt();
                break;
            case REG_ORA_NH:
                ora = value;
                writePortA();
                break;
        }
    }

    // ==================== Port Access ====================
    protected int readPortA() {
        int input = (portAHandler != null) ? portAHandler.readPort() : 0xFF;
        return (ora & ddra) | (input & ~ddra);
    }

    protected int readPortB() {
        int input = (portBHandler != null) ? portBHandler.readPort() : 0xFF;
        // Timer PB7 output overrides bit 7 when enabled
        if ((acr & 0x80) != 0) {
            input = (input & 0x7F) | (orb & 0x80);
        }
        return (orb & ddrb) | (input & ~ddrb);
    }

    protected void writePortA() {
        if (portAHandler != null) {
            portAHandler.writePort(ora, ddra);
        }
    }

    protected void writePortB() {
        if (portBHandler != null) {
            portBHandler.writePort(orb, ddrb);
        }
    }

    // ==================== CA2/CB2 Output Control ====================
    protected int getCA2Mode() {
        return (pcr >> 1) & 0x07;
    }

    protected int getCB2Mode() {
        return (pcr >> 5) & 0x07;
    }

    public boolean isCA2Output() {
        return getCA2Mode() >= 4;
    }

    public boolean isCB2Output() {
        return getCB2Mode() >= 4;
    }

    protected void updateCA2Output() {
        int mode = getCA2Mode();
        switch (mode) {
            case 6: // Manual output LOW
                setCA2OutputState(false);
                break;
            case 7: // Manual output HIGH
                setCA2OutputState(true);
                break;
            case 4: // Handshake
            case 5: // Pulse
                // Controlled by handshake logic
                break;
            default:
                // Input modes
                break;
        }
    }

    protected void updateCB2Output() {
        int mode = getCB2Mode();
        switch (mode) {
            case 6: // Manual output LOW
                setCB2OutputState(false);
                break;
            case 7: // Manual output HIGH
                setCB2OutputState(true);
                break;
            case 4: // Handshake
            case 5: // Pulse
                break;
            default:
                break;
        }
    }

    protected void setCA2OutputState(boolean state) {
        if (isCA2Output()) {
            ca2 = state;
            // Fire on the input->output transition as well as on level
            // changes, so the first "manual LOW" write (cassette motor ON)
            // reaches the handler.
            if (!lastCa2WasOutput || state != lastCa2Output) {
                lastCa2Output = state;
                lastCa2WasOutput = true;
                if (ca2Handler != null) {
                    ca2Handler.onStateChanged(state);
                }
            }
            lastCa2WasOutput = true;
        } else {
            lastCa2WasOutput = false;
        }
    }

    protected void setCB2OutputState(boolean state) {
        if (isCB2Output()) {
            cb2 = state;
            if (!lastCb2WasOutput || state != lastCb2Output) {
                lastCb2Output = state;
                lastCb2WasOutput = true;
                if (cb2Handler != null) {
                    cb2Handler.onStateChanged(state);
                }
            }
            lastCb2WasOutput = true;
        } else {
            lastCb2WasOutput = false;
        }
    }

    protected void handleCA2Handshake(boolean isRead) {
        int mode = getCA2Mode();
        if (mode == 4) {
            // Handshake: CA2 goes LOW on ORA access
            setCA2OutputState(false);
        } else if (mode == 5) {
            // Pulse: CA2 goes LOW, will be restored HIGH next cycle
            setCA2OutputState(false);
            ca2PulsePending = true;
        }
    }

    protected void handleCB2Handshake(boolean isWrite) {
        int mode = getCB2Mode();
        if (mode == 4) {
            // Handshake: CB2 goes LOW on ORB write
            setCB2OutputState(false);
        } else if (mode == 5) {
            // Pulse: CB2 goes LOW, will be restored HIGH next cycle
            setCB2OutputState(false);
            cb2PulsePending = true;
        }
    }

    // ==================== Control Lines ====================
    public void setCA1(boolean state) {
        boolean oldState = ca1;
        ca1 = state;

        boolean positiveEdge = (pcr & 0x01) != 0;
        boolean triggered;

        if (positiveEdge) {
            triggered = !oldState && state;
        } else {
            triggered = oldState && !state;
        }

        if (triggered) {
            if ((acr & 1) != 0) ira = readPortA();
            setInterrupt(INT_CA1);

            // In handshake mode, CA1 active edge sets CA2 HIGH
            if (getCA2Mode() == 4) {
                setCA2OutputState(true);
            }
        }
    }

    public void setCA2(boolean state) {
        int ca2Mode = getCA2Mode();
        if (ca2Mode < 4) {
            boolean oldState = ca2;
            ca2 = state;

            boolean positiveEdge = (pcr & 0x04) != 0;
            if (positiveEdge) {
                if (!oldState && state) {
                    setInterrupt(INT_CA2);
                }
            } else {
                if (oldState && !state) {
                    setInterrupt(INT_CA2);
                }
            }
        }
    }

    public void setCB1(boolean state) {
        boolean oldState = cb1;
        cb1 = state;

        boolean positiveEdge = (pcr & 0x10) != 0;
        boolean triggered;

        if (positiveEdge) {
            triggered = !oldState && state;
        } else {
            triggered = oldState && !state;
        }

        if (triggered) {
            if ((acr & 2) != 0) irb = readPortB();
            setInterrupt(INT_CB1);

            // In handshake mode, CB1 active edge sets CB2 HIGH
            if (getCB2Mode() == 4) {
                setCB2OutputState(true);
            }
        }
    }

    public void setCB2(boolean state) {
        int cb2Mode = getCB2Mode();
        if (cb2Mode < 4) {
            boolean oldState = cb2;
            cb2 = state;

            boolean positiveEdge = (pcr & 0x40) != 0;
            if (positiveEdge) {
                if (!oldState && state) {
                    setInterrupt(INT_CB2);
                }
            } else {
                if (oldState && !state) {
                    setInterrupt(INT_CB2);
                }
            }
        }
    }

    public boolean getCA2() {
        return ca2;
    }

    public boolean getCB2() {
        return cb2;
    }

    public boolean getCA1() {
        return ca1;
    }

    public boolean getCB1() {
        return cb1;
    }

    // ==================== Interrupts ====================
    @Override
    public void setInterrupt(int flag) {
        ifr |= flag;
        updateInterrupt();
    }

    @Override
    public void clearInterrupt(int flag) {
        ifr &= ~flag;
        updateInterrupt();
    }

    /** Snapshot export: fixed-order register/control values (see setSnapshotState). */
    public int[] getSnapshotState() {
        return new int[] {
            ora,
            orb,
            ddra,
            ddrb,
            t1c,
            t1l,
            t2c,
            t2l,
            sr,
            acr,
            pcr,
            ifr,
            ier,
            ca1 ? 1 : 0,
            ca2 ? 1 : 0,
            cb1 ? 1 : 0,
            cb2 ? 1 : 0,
            t1Running ? 1 : 0,
            t1Reload ? 1 : 0,
            t1Fired ? 1 : 0,
            t2Running ? 1 : 0,
            t2Fired ? 1 : 0
        };
    }

    /**
     * Restores all registers + control lines from a snapshot (VIC-20 snapshot format shared with
     * JAMSI). Handlers / interrupt wiring are untouched.
     */
    public void setSnapshotState(
            int ora,
            int orb,
            int ddra,
            int ddrb,
            int t1c,
            int t1l,
            int t2c,
            int t2l,
            int sr,
            int acr,
            int pcr,
            int ifr,
            int ier,
            boolean ca1,
            boolean ca2,
            boolean cb1,
            boolean cb2,
            boolean t1Running,
            boolean t1Reload,
            boolean t1Fired,
            boolean t2Running,
            boolean t2Fired) {
        this.ora = ora;
        this.orb = orb;
        this.ddra = ddra;
        this.ddrb = ddrb;
        this.t1c = t1c;
        this.t1l = t1l;
        this.t2c = t2c;
        this.t2l = t2l;
        this.sr = sr;
        this.acr = acr;
        this.pcr = pcr;
        this.ifr = ifr;
        this.ier = ier;
        this.ca1 = ca1;
        this.ca2 = ca2;
        this.cb1 = cb1;
        this.cb2 = cb2;
        this.t1Running = t1Running;
        this.t1Reload = t1Reload;
        this.t1Fired = t1Fired;
        this.t2Running = t2Running;
        this.t2Fired = t2Fired;
        this.ca2PulsePending = false;
        this.cb2PulsePending = false;
        updateInterrupt();
    }

    protected void updateInterrupt() {
        if ((ifr & ier & 0x7F) != 0) {
            ifr |= INT_IRQ;
            if (interruptDevice != null) {
                interruptDevice.setInterrupt(interruptMask);
            }
        } else {
            ifr &= ~INT_IRQ;
            if (interruptDevice != null) {
                interruptDevice.clearInterrupt(interruptMask);
            }
        }
    }

    public int getIFR() {
        return ifr;
    }

    // ==================== Timing ====================
    public void cycle() {
        // ---- Timer 1 ----
        // Timer 1 always counts when running.
        // On real 6522: T1 counts every PHI2 cycle.
        // It fires IRQ on the transition from 0000 to FFFF (underflow).
        if (t1Running) {
            // Handle reload from previous underflow cycle
            if (t1Reload) {
                t1c = t1l;
                t1Reload = false;
            }

            t1c = (t1c - 1) & 0xFFFF;

            if (t1c == 0xFFFF) {
                // Underflow occurred
                if ((acr & 0x40) != 0) {
                    // Free-run mode: fire IRQ every time, reload next cycle
                    setInterrupt(INT_T1);
                    t1Reload = true;
                    // PB7 toggle
                    if ((acr & 0x80) != 0) {
                        orb ^= 0x80;
                        writePortB();
                    }
                } else {
                    // One-shot mode: fire only once
                    if (!t1Fired) {
                        setInterrupt(INT_T1);
                        t1Fired = true;
                        // PB7 set high on one-shot completion
                        if ((acr & 0x80) != 0) {
                            orb |= 0x80;
                            writePortB();
                        }
                    }
                    // In one-shot mode, timer keeps counting (wraps around)
                    // but does NOT reload from latch and does NOT fire again
                }
            }
        }

        // ---- Timer 2 ----
        // Timer 2 in timed mode (ACR bit 5 = 0):
        // Always counts down. IRQ fires once on underflow.
        // Timer continues to count after firing (does NOT stop).
        if ((acr & 0x20) == 0) {
            // Timed mode - always count
            t2c = (t2c - 1) & 0xFFFF;

            if (t2c == 0xFFFF && !t2Fired) {
                // Underflow - fire IRQ once
                setInterrupt(INT_T2);
                t2Fired = true;
                // Timer keeps counting, wrapping around
            }
        }
        // Pulse counting mode (ACR bit 5 = 1):
        // Count PB6 transitions - not fully implemented here
        // but timer still needs to be accessible

        // ---- Handle pulse output restore ----
        if (ca2PulsePending) {
            setCA2OutputState(true);
            ca2PulsePending = false;
        }
        if (cb2PulsePending) {
            setCB2OutputState(true);
            cb2PulsePending = false;
        }
    }

    // ==================== Accessors ====================
    public int getORA() {
        return ora;
    }

    public int getORB() {
        return orb;
    }

    public int getDDRA() {
        return ddra;
    }

    public int getDDRB() {
        return ddrb;
    }

    public int getPCR() {
        return pcr;
    }

    public int getACR() {
        return acr;
    }

    public int getT1Counter() {
        return t1c;
    }

    public int getT2Counter() {
        return t2c;
    }

    public int getShiftRegister() {
        return sr;
    }
}
