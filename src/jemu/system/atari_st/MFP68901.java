/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the MFP68901 hardware component for Atari ST.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atari_st;

import jemu.core.device.*;

public class MFP68901 extends Device implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    protected static final int[] PRESCALER_AB = {0, 4, 10, 16, 50, 64, 100, 200};
    protected static final int[] PRESCALER_C = {0, 4, 16, 64, 100, 200, 0, 0};
    protected static final int[] PRESCALER_D = {0, 4, 8, 16, 32, 64, 128, 256};

    public static final int INT_GPIP7 = 15;
    public static final int INT_GPIP6 = 14;
    public static final int INT_TIMER_A = 13;
    public static final int INT_RCV_BUF_FULL = 12;
    public static final int INT_RCV_ERROR = 11;
    public static final int INT_XMT_BUF_EMPTY = 10;
    public static final int INT_XMT_ERROR = 9;
    public static final int INT_TIMER_B = 8;
    public static final int INT_GPIP5 = 7;
    public static final int INT_GPIP4 = 6;
    public static final int INT_TIMER_C = 5;
    public static final int INT_TIMER_D = 4;
    public static final int INT_GPIP3 = 3;
    public static final int INT_GPIP2 = 2;
    public static final int INT_GPIP1 = 1;
    public static final int INT_GPIP0 = 0;

    private static final int TBCR_EVENT_COUNT = 8;
    private static final int[] GPIP_INTERRUPT = {
        INT_GPIP0, INT_GPIP1, INT_GPIP2, INT_GPIP3,
        INT_GPIP4, INT_GPIP5, INT_GPIP6, INT_GPIP7
    };

    protected AtariST computer;

    protected int gpip, aer, ddr;
    protected int iera, ierb;
    protected int ipra, iprb;
    protected int isra, isrb;
    protected int imra, imrb;

    // VR: Vektor-Basis-Register
    // Bits 7-4: Vektorbasis (0x4 = Vektoren 0x40-0x4F)
    // Bit 3: S-Bit (Software End-of-Interrupt)
    protected int vr;

    protected int tacr, tbcr, tcdcr;
    protected int tadr, tbdr, tcdr, tddr;
    protected int taCounter, tbCounter, tcCounter, tdCounter;
    protected int taReload, tbReload, tcReload, tdReload;
    protected int taPrescaleCount, tbPrescaleCount;
    protected int tcPrescaleCount, tdPrescaleCount;
    protected int scr, ucr, rsr, tsr, udr;

    public MFP68901(AtariST computer) {
        super("MFP 68901");
        this.computer = computer;
        reset();
    }

    @Override
    public void reset() {
        gpip = 0xFF;
        aer = 0;
        ddr = 0;
        iera = ierb = 0;
        ipra = iprb = 0;
        isra = isrb = 0;
        imra = imrb = 0;

        // Korrekter Startwert: Vektorbasis 0x40, S-Bit gesetzt (Software-EOI)
        vr = 0x48;

        tacr = tbcr = tcdcr = 0;
        tadr = tbdr = tcdr = tddr = 0;
        taCounter = tbCounter = tcCounter = tdCounter = 0;
        taReload = tbReload = tcReload = tdReload = 0;
        taPrescaleCount = tbPrescaleCount = 0;
        tcPrescaleCount = tdPrescaleCount = 0;

        scr = 0;
        ucr = 0;
        rsr = 0;
        tsr = 0x80; // TX Buffer Empty
        udr = 0;
    }

    public int readRegister(int address) {
        boardRegisters.transfer(1);
        if ((address & 1) == 0) return 0xFF;
        switch (address) {
            case 0xFFFA01:
                return gpip & 0xFF;
            case 0xFFFA03:
                return aer & 0xFF;
            case 0xFFFA05:
                return ddr & 0xFF;
            case 0xFFFA07:
                return iera & 0xFF;
            case 0xFFFA09:
                return ierb & 0xFF;
            case 0xFFFA0B:
                return ipra & 0xFF;
            case 0xFFFA0D:
                return iprb & 0xFF;
            case 0xFFFA0F:
                return isra & 0xFF;
            case 0xFFFA11:
                return isrb & 0xFF;
            case 0xFFFA13:
                return imra & 0xFF;
            case 0xFFFA15:
                return imrb & 0xFF;
            case 0xFFFA17:
                return vr & 0xFF;
            case 0xFFFA19:
                return tacr & 0x0F;
            case 0xFFFA1B:
                return tbcr & 0x0F;
            case 0xFFFA1D:
                return tcdcr & 0x77;
            case 0xFFFA1F:
                return taCounter & 0xFF;
            case 0xFFFA21:
                return tbCounter & 0xFF;
            case 0xFFFA23:
                return tcCounter & 0xFF;
            case 0xFFFA25:
                return tdCounter & 0xFF;
            case 0xFFFA27:
                return scr & 0xFF;
            case 0xFFFA29:
                return ucr & 0xFF;
            case 0xFFFA2B:
                return rsr & 0xFF;
            case 0xFFFA2D:
                return tsr | 0x80;
            case 0xFFFA2F:
                return udr & 0xFF;
            default:
                return 0xFF;
        }
    }

    public void writeRegister(int address, int value) {
        boardRegisters.transfer(-1);
        if ((address & 1) == 0) return;
        value &= 0xFF;
        switch (address) {
            case 0xFFFA01:
                gpip = (gpip & ~ddr) | (value & ddr);
                break;
            case 0xFFFA03:
                aer = value;
                break;
            case 0xFFFA05:
                ddr = value;
                break;
            case 0xFFFA07:
                iera = value;
                ipra &= iera;
                break;
            case 0xFFFA09:
                ierb = value;
                iprb &= ierb;
                break;
            case 0xFFFA0B:
                ipra &= value;
                break;
            case 0xFFFA0D:
                iprb &= value;
                break;
            case 0xFFFA0F:
                isra &= value;
                break;
            case 0xFFFA11:
                isrb &= value;
                break;
            case 0xFFFA13:
                imra = value;
                break;
            case 0xFFFA15:
                imrb = value;
                break;
            case 0xFFFA17:
                // Nur Bits 7-4 (Vektorbasis) und Bit 3 (S-Bit) sind beschreibbar
                vr = value & 0xF8;
                break;
            case 0xFFFA19:
                tacr = value & 0x0F;
                if (tacr == 0) taPrescaleCount = 0;
                break;
            case 0xFFFA1B:
                tbcr = value & 0x0F;
                if (tbcr == 0) tbPrescaleCount = 0;
                break;
            case 0xFFFA1D:
                tcdcr = value & 0x77;
                break;
            case 0xFFFA1F:
                tadr = taReload = value;
                if (tacr == 0) taCounter = value;
                break;
            case 0xFFFA21:
                tbdr = tbReload = value;
                if (tbcr == 0) tbCounter = value;
                break;
            case 0xFFFA23:
                tcdr = tcReload = value;
                if ((tcdcr & 0x70) == 0) tcCounter = value;
                break;
            case 0xFFFA25:
                tddr = tdReload = value;
                if ((tcdcr & 0x07) == 0) tdCounter = value;
                break;
            case 0xFFFA27:
                scr = value;
                break;
            case 0xFFFA29:
                ucr = value;
                break;
            case 0xFFFA2B:
                rsr = value;
                break;
            case 0xFFFA2D:
                tsr = value;
                break;
            case 0xFFFA2F:
                udr = value;
                break;
        }
        checkInterrupts();
    }

    public void clockTimers() {
        clockTimerA();
        clockTimerC();
        clockTimerD();
        if (tbcr > 0 && tbcr <= 7) {
            clockTimerBDelay();
        }
    }

    private void clockTimerA() {
        if (tacr >= 1 && tacr <= 7) {
            if (++taPrescaleCount >= PRESCALER_AB[tacr]) {
                taPrescaleCount = 0;
                if (--taCounter <= 0) {
                    taCounter = (taReload == 0) ? 256 : taReload;
                    triggerInterrupt(INT_TIMER_A);
                }
            }
        }
    }

    private void clockTimerBDelay() {
        if (++tbPrescaleCount >= PRESCALER_AB[tbcr]) {
            tbPrescaleCount = 0;
            if (--tbCounter <= 0) {
                tbCounter = (tbReload == 0) ? 256 : tbReload;
                triggerInterrupt(INT_TIMER_B);
            }
        }
    }

    private void clockTimerC() {
        int ctrl = (tcdcr >> 4) & 0x07;
        if (ctrl >= 1 && ctrl <= 5) {
            if (++tcPrescaleCount >= PRESCALER_C[ctrl]) {
                tcPrescaleCount = 0;
                if (--tcCounter <= 0) {
                    tcCounter = (tcReload == 0) ? 256 : tcReload;
                    triggerInterrupt(INT_TIMER_C);
                }
            }
        }
    }

    private void clockTimerD() {
        int ctrl = tcdcr & 0x07;
        if (ctrl >= 1 && ctrl <= 7) {
            if (++tdPrescaleCount >= PRESCALER_D[ctrl]) {
                tdPrescaleCount = 0;
                if (--tdCounter <= 0) {
                    tdCounter = (tdReload == 0) ? 256 : tdReload;
                    triggerInterrupt(INT_TIMER_D);
                }
            }
        }
    }

    public void onHBL() {
        onHBL(true);
    }

    public void onHBL(boolean timerBEvent) {
        // Timer B im Event-Count-Modus zählt beim ST die Video-DE/HBL-Impulse.
        // Während Border/VBlank bleibt der Zähler stabil; TOS 1.02/1.04 wartet
        // beim Booten genau auf diese stabile Phase.
        if (tbcr == TBCR_EVENT_COUNT && timerBEvent) {
            if (--tbCounter <= 0) {
                tbCounter = (tbReload == 0) ? 256 : tbReload;
                triggerInterrupt(INT_TIMER_B);
            }
        }
        // HBL-Interrupt (Level 2) wird vom AtariST-Computer gesteuert,
        // NICHT direkt hier - das vermeidet unkontrollierte IPL-Flut
    }

    public void triggerInterrupt(int bit) {
        if (bit >= 8) {
            int mask = 1 << (bit - 8);
            if ((iera & mask) != 0) {
                ipra |= mask;
            }
        } else {
            int mask = 1 << bit;
            if ((ierb & mask) != 0) {
                iprb |= mask;
            }
        }
        checkInterrupts();
    }

    public void setGPIPLine(int bit, boolean state) {
        int mask = 1 << bit;
        int oldGpip = gpip;
        if (state) gpip |= mask;
        else gpip &= ~mask;

        if ((ddr & mask) == 0) {
            boolean risingEdge = ((oldGpip & mask) == 0) && ((gpip & mask) != 0);
            boolean fallingEdge = ((oldGpip & mask) != 0) && ((gpip & mask) == 0);
            boolean activeEdge = ((aer & mask) != 0) ? risingEdge : fallingEdge;
            if (activeEdge) {
                triggerInterrupt(GPIP_INTERRUPT[bit]);
            }
        }
    }

    protected void checkInterrupts() {
        int activeA = ipra & imra;
        int activeB = iprb & imrb;
        if (activeA != 0 || activeB != 0) {
            computer.requestInterrupt(6);
        } else {
            computer.clearInterruptRequest(6);
        }
    }

    public int acknowledgeInterrupt() {
        int baseVector = vr & 0xF0;

        // IERa = höhere Priorität (Bits 15-8)
        for (int i = 7; i >= 0; i--) {
            int mask = 1 << i;
            if ((ipra & imra & mask) != 0) {
                ipra &= ~mask;
                // S-Bit: bei Software-EOI ISR setzen
                if ((vr & 0x08) != 0) {
                    isra |= mask;
                }
                checkInterrupts();
                return baseVector | (8 + i);
            }
        }
        // IERb = niedrigere Priorität (Bits 7-0)
        for (int i = 7; i >= 0; i--) {
            int mask = 1 << i;
            if ((iprb & imrb & mask) != 0) {
                iprb &= ~mask;
                if ((vr & 0x08) != 0) {
                    isrb |= mask;
                }
                checkInterrupts();
                return baseVector | i;
            }
        }
        return baseVector;
    }

    public void setFDCInterrupt(boolean active) {
        setGPIPLine(5, !active);
    }

    public void setACIAInterrupt(boolean active) {
        setGPIPLine(4, !active);
    }
}
