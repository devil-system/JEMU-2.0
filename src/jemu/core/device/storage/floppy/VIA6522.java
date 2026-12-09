package jemu.core.device.storage.floppy;

import jemu.core.device.Device;

/**
 * MOS 6522 VIA (Versatile Interface Adapter) Emulation.
 * Used in 1541 floppy drive for IEC bus and drive mechanics.
 * 
 * Directly active low Registers:
 * $0 - ORB/IRB: Port B
 * $1 - ORA/IRA: Port A
 * $2 - DDRB: Data Direction B
 * $3 - DDRA: Data Direction A
 * $4 - T1C-L: Timer 1 Counter Low
 * $5 - T1C-H: Timer 1 Counter High
 * $6 - T1L-L: Timer 1 Latch Low
 * $7 - T1L-H: Timer 1 Latch High
 * $8 - T2C-L: Timer 2 Counter Low
 * $9 - T2C-H: Timer 2 Counter High
 * $A - SR: Shift Register
 * $B - ACR: Auxiliary Control Register
 * $C - PCR: Peripheral Control Register
 * $D - IFR: Interrupt Flag Register
 * $E - IER: Interrupt Enable Register
 * $F - ORA: Port A (no handshake)
 */
public class VIA6522 extends Device {

    // Register offsets
    public static final int ORB = 0x00;
    public static final int ORA = 0x01;
    public static final int DDRB = 0x02;
    public static final int DDRA = 0x03;
    public static final int T1CL = 0x04;
    public static final int T1CH = 0x05;
    public static final int T1LL = 0x06;
    public static final int T1LH = 0x07;
    public static final int T2CL = 0x08;
    public static final int T2CH = 0x09;
    public static final int SR = 0x0A;
    public static final int ACR = 0x0B;
    public static final int PCR = 0x0C;
    public static final int IFR = 0x0D;
    public static final int IER = 0x0E;
    public static final int ORA_NH = 0x0F;
    
    // IFR/IER bit masks
    public static final int INT_CA2 = 0x01;
    public static final int INT_CA1 = 0x02;
    public static final int INT_SR = 0x04;
    public static final int INT_CB2 = 0x08;
    public static final int INT_CB1 = 0x10;
    public static final int INT_T2 = 0x20;
    public static final int INT_T1 = 0x40;
    public static final int INT_IRQ = 0x80;
    
    // Ports
    protected int oraReg;       // Port A output register
    protected int orbReg;       // Port B output register
    protected int iraReg;       // Port A input register
    protected int irbReg;       // Port B input register
    protected int ddra;         // Data Direction A
    protected int ddrb;         // Data Direction B
    
    // Timers
    protected int t1Counter;
    protected int t1Latch;
    protected int t2Counter;
    protected int t2Latch;
    protected boolean t1Running;
    protected boolean t2Running;
    protected boolean t1Reload;
    protected boolean t2Reload;
    
    // Shift register
    protected int shiftReg;
    protected int shiftCount;
    
    // Control registers
    protected int acr;
    protected int pcr;
    protected int ifr;
    protected int ier;
    
    // Handshake lines
    protected boolean ca1;
    protected boolean ca2;
    protected boolean cb1;
    protected boolean cb2;
    protected boolean ca2Output;
    protected boolean cb2Output;
    
    // Callbacks
    protected PortCallback portACallback;
    protected PortCallback portBCallback;
    
    /**
     * Callback interface for port writes.
     */
    public interface PortCallback {
        void onWrite(int value);
    }
    
    /**
     * Create new VIA.
     */
    public VIA6522(String name) {
        super(name);
        reset();
    }
    
    /**
     * Reset VIA to initial state.
     */
    @Override
    public void reset() {
        oraReg = 0;
        orbReg = 0;
        iraReg = 0xFF;
        irbReg = 0xFF;
        ddra = 0;
        ddrb = 0;
        
        t1Counter = 0xFFFF;
        t1Latch = 0xFFFF;
        t2Counter = 0xFFFF;
        t2Latch = 0xFF;
        t1Running = false;
        t2Running = false;
        t1Reload = false;
        t2Reload = false;
        
        shiftReg = 0;
        shiftCount = 0;
        
        acr = 0;
        pcr = 0;
        ifr = 0;
        ier = 0;
        
        ca1 = true;
        ca2 = true;
        cb1 = true;
        cb2 = true;
        ca2Output = false;
        cb2Output = false;
    }
    
    /**
     * Set port A callback.
     */
    public void setPortACallback(PortCallback callback) {
        this.portACallback = callback;
    }
    
    /**
     * Set port B callback.
     */
    public void setPortBCallback(PortCallback callback) {
        this.portBCallback = callback;
    }
    
    /**
     * Set port A input value (directly active low directly).
     */
    public void setPortAInput(int value) {
        iraReg = value & 0xFF;
    }
    
    /**
     * Set port B input value (directly active low directly).
     */
    public void setPortBInput(int value) {
        irbReg = value & 0xFF;
    }
    
    /**
     * Set CA1 input.
     */
    public void setCA1(boolean value) {
        boolean edge = (pcr & 0x01) != 0;  // 0=negative, 1=positive
        
        if (edge) {
            // Positive edge
            if (!ca1 && value) {
                setInterrupt(INT_CA1);
            }
        } else {
            // Negative edge
            if (ca1 && !value) {
                setInterrupt(INT_CA1);
            }
        }
        
        ca1 = value;
    }
    
    /**
     * Set CA2 input (when configured as input).
     */
    public void setCA2(boolean value) {
        if ((pcr & 0x08) == 0) {
            // CA2 is input
            boolean edge = (pcr & 0x04) != 0;
            
            if (edge) {
                if (!ca2 && value) {
                    setInterrupt(INT_CA2);
                }
            } else {
                if (ca2 && !value) {
                    setInterrupt(INT_CA2);
                }
            }
        }
        
        ca2 = value;
    }
    
    /**
     * Set CB1 input.
     */
    public void setCB1(boolean value) {
        boolean edge = (pcr & 0x10) != 0;
        
        if (edge) {
            if (!cb1 && value) {
                setInterrupt(INT_CB1);
            }
        } else {
            if (cb1 && !value) {
                setInterrupt(INT_CB1);
            }
        }
        
        cb1 = value;
    }
    
    /**
     * Set CB2 input (when configured as input).
     */
    public void setCB2(boolean value) {
        if ((pcr & 0x80) == 0) {
            // CB2 is input
            boolean edge = (pcr & 0x40) != 0;
            
            if (edge) {
                if (!cb2 && value) {
                    setInterrupt(INT_CB2);
                }
            } else {
                if (cb2 && !value) {
                    setInterrupt(INT_CB2);
                }
            }
        }
        
        cb2 = value;
    }
    
    /**
     * Read VIA register.
     */
    public int read(int reg) {
        reg &= 0x0F;
        
        switch (reg) {
            case ORB:
                clearInterrupt(INT_CB1 | INT_CB2);
                return readPortB();
                
            case ORA:
                clearInterrupt(INT_CA1 | INT_CA2);
                return readPortA();
                
            case DDRB:
                return ddrb;
                
            case DDRA:
                return ddra;
                
            case T1CL:
                clearInterrupt(INT_T1);
                return t1Counter & 0xFF;
                
            case T1CH:
                return (t1Counter >> 8) & 0xFF;
                
            case T1LL:
                return t1Latch & 0xFF;
                
            case T1LH:
                return (t1Latch >> 8) & 0xFF;
                
            case T2CL:
                clearInterrupt(INT_T2);
                return t2Counter & 0xFF;
                
            case T2CH:
                return (t2Counter >> 8) & 0xFF;
                
            case SR:
                clearInterrupt(INT_SR);
                return shiftReg;
                
            case ACR:
                return acr;
                
            case PCR:
                return pcr;
                
            case IFR:
                return ifr | (isIRQ() ? INT_IRQ : 0);
                
            case IER:
                return ier | 0x80;
                
            case ORA_NH:
                return readPortA();
                
            default:
                return 0xFF;
        }
    }
    
    /**
     * Write VIA register.
     */
    public void write(int reg, int value) {
        reg &= 0x0F;
        value &= 0xFF;
        
        switch (reg) {
            case ORB:
                clearInterrupt(INT_CB1 | INT_CB2);
                orbReg = value;
                if (portBCallback != null) {
                    portBCallback.onWrite(readPortB());
                }
                break;
                
            case ORA:
                clearInterrupt(INT_CA1 | INT_CA2);
                oraReg = value;
                if (portACallback != null) {
                    portACallback.onWrite(readPortA());
                }
                break;
                
            case DDRB:
                ddrb = value;
                break;
                
            case DDRA:
                ddra = value;
                break;
                
            case T1CL:
            case T1LL:
                t1Latch = (t1Latch & 0xFF00) | value;
                break;
                
            case T1CH:
                t1Latch = (t1Latch & 0x00FF) | (value << 8);
                t1Counter = t1Latch;
                clearInterrupt(INT_T1);
                t1Running = true;
                t1Reload = true;
                break;
                
            case T1LH:
                t1Latch = (t1Latch & 0x00FF) | (value << 8);
                clearInterrupt(INT_T1);
                break;
                
            case T2CL:
                t2Latch = value;
                break;
                
            case T2CH:
                t2Counter = t2Latch | (value << 8);
                clearInterrupt(INT_T2);
                t2Running = true;
                t2Reload = true;
                break;
                
            case SR:
                shiftReg = value;
                shiftCount = 0;
                clearInterrupt(INT_SR);
                break;
                
            case ACR:
                acr = value;
                break;
                
            case PCR:
                pcr = value;
                updateCA2();
                updateCB2();
                break;
                
            case IFR:
                clearInterrupt(value & 0x7F);
                break;
                
            case IER:
                if ((value & 0x80) != 0) {
                    ier |= (value & 0x7F);
                } else {
                    ier &= ~(value & 0x7F);
                }
                break;
                
            case ORA_NH:
                oraReg = value;
                if (portACallback != null) {
                    portACallback.onWrite(readPortA());
                }
                break;
        }
    }
    
    /**
     * Read port A (mixed input/output).
     */
    protected int readPortA() {
        return (oraReg & ddra) | (iraReg & ~ddra);
    }
    
    /**
     * Read port B (mixed input/output).
     */
    protected int readPortB() {
        int result = (orbReg & ddrb) | (irbReg & ~ddrb);
        
        // Timer output on PB7 if enabled
        if ((acr & 0x80) != 0) {
            // T1 controls PB7
            // Simplified: just use current PB7 state
        }
        
        return result;
    }
    
    /**
     * Update CA2 output mode.
     */
    protected void updateCA2() {
        int mode = (pcr >> 1) & 0x07;
        
        if (mode >= 4) {
            // Output mode
            ca2Output = true;
            switch (mode) {
                case 4:  // Handshake
                case 5:  // Pulse
                    ca2 = false;
                    break;
                case 6:  // Low
                    ca2 = false;
                    break;
                case 7:  // High
                    ca2 = true;
                    break;
            }
        } else {
            ca2Output = false;
        }
    }

public int getDDRA() {
    return ddra;
}

public int getDDRB() {
    return ddrb;
}

public void clearCA1Interrupt() {
    clearInterrupt(INT_CA1);
}
    /**
     * Update CB2 output mode.
     */
    protected void updateCB2() {
        int mode = (pcr >> 5) & 0x07;
        
        if (mode >= 4) {
            // Output mode
            cb2Output = true;
            switch (mode) {
                case 4:  // Handshake
                case 5:  // Pulse
                    cb2 = false;
                    break;
                case 6:  // Low
                    cb2 = false;
                    break;
                case 7:  // High
                    cb2 = true;
                    break;
            }
        } else {
            cb2Output = false;
        }
    }
    
    /**
     * Set interrupt flag.
     */
    public void setInterrupt(int mask) {
        ifr |= mask;
    }
    
    /**
     * Clear interrupt flag.
     */
    public void clearInterrupt(int mask) {
        ifr &= ~mask;
    }
    
    /**
     * Check if IRQ is active.
     */
    public boolean isIRQ() {
        return (ifr & ier & 0x7F) != 0;
    }
    
    /**
     * Execute one cycle (timer countdown).
     */
    public void cycle() {
        // Timer 1
        if (t1Running) {
            t1Counter--;
            if (t1Counter < 0) {
                setInterrupt(INT_T1);
                
                // Check for free-running mode
                if ((acr & 0x40) != 0) {
                    // Free-running - reload from latch
                    t1Counter = t1Latch;
                    
                    // Toggle PB7 if enabled
                    if ((acr & 0x80) != 0) {
                        orbReg ^= 0x80;
                    }
                } else {
                    // One-shot mode
                    t1Running = false;
                    t1Counter = 0xFFFF;
                }
            }
        }
        
        // Timer 2 (only in one-shot mode for now)
        if (t2Running && (acr & 0x20) == 0) {
            t2Counter--;
            if (t2Counter < 0) {
                setInterrupt(INT_T2);
                t2Running = false;
                t2Counter = 0xFFFF;
            }
        }
    }
    
    /**
     * Get timer 1 counter value.
     */
    public int getT1Counter() {
        return t1Counter & 0xFFFF;
    }
    
    /**
     * Get timer 2 counter value.
     */
    public int getT2Counter() {
        return t2Counter & 0xFFFF;
    }
    
    /**
     * Check CA2 output state.
     */
    public boolean getCA2() {
        return ca2;
    }
    
    /**
     * Check CB2 output state.
     */
    public boolean getCB2() {
        return cb2;
    }
}