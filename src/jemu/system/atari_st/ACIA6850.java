/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the ACIA6850 hardware component for Atari ST.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atari_st;

import jemu.core.device.*;

public class ACIA6850 extends Device {
    public static final int SR_RDRF = 0x01;
    public static final int SR_TDRE = 0x02;
    public static final int SR_DCD = 0x04;
    public static final int SR_CTS = 0x08;
    public static final int SR_FE = 0x10;
    public static final int SR_OVRN = 0x20;
    public static final int SR_PE = 0x40;
    public static final int SR_IRQ = 0x80;

    protected String name;
    protected int controlReg;
    protected int statusReg;
    protected int rxData;
    protected int txData;
    protected boolean rxFull;
    protected boolean txEmpty;

    // Callback zum Aktualisieren der MFP-Linie
    protected IRQListener irqListener;

    public interface IRQListener {
        void onIRQChange(boolean active);
    }

    public ACIA6850(String name) {
        super("ACIA " + name);
        this.name = name;
        reset();
    }

    public void setIRQListener(IRQListener l) {
        this.irqListener = l;
    }

    @Override
    public void reset() {
        // Workaround: Manche TOS-Versionen initialisieren die ACIA nicht korrekt.
        // Ein echter ACIA hat controlReg=0 nach Reset, aber wir setzen
        // einen sinnvollen Default damit Interrupts funktionieren.
        // 0x95 = 7812.5 Baud, 8N1, Receive Interrupt enabled
        controlReg = 0x95;

        statusReg = SR_TDRE;
        rxData = 0;
        txData = 0;
        rxFull = false;
        txEmpty = true;
        notifyIRQ();
    }

    public int readStatus() {
        int status = SR_TDRE;
        if (rxFull) status |= SR_RDRF;
        if (isIrqActive()) status |= SR_IRQ;
        return status;
    }

    public int readData() {
        rxFull = false;
        statusReg &= ~(SR_RDRF | SR_IRQ | SR_OVRN);
        notifyIRQ();
        return rxData & 0xFF;
    }

    public void writeControl(int value) {
        value &= 0xFF;
        if ((value & 0x03) == 0x03) {
            reset();
            return;
        }
        controlReg = value;
        notifyIRQ();
    }

    public void writeData(int value) {
        txData = value & 0xFF;
    }

    public void receiveData(int value) {
        if (rxFull) {
            statusReg |= SR_OVRN;
        }
        rxData = value & 0xFF;
        rxFull = true;
        statusReg |= SR_RDRF;
        notifyIRQ();
    }

    /**
     * IRQ ist aktiv wenn RDRF gesetzt ist UND Receive-Interrupts in Control-Reg aktiviert sind (Bit
     * 7).
     */
    protected boolean isIrqActive() {
        return rxFull && (controlReg & 0x80) != 0;
    }

    protected void notifyIRQ() {
        if (irqListener != null) {
            irqListener.onIRQChange(isIrqActive());
        }
    }

    public void clearReceive() {
        rxFull = false;
        statusReg &= ~(SR_RDRF | SR_IRQ | SR_OVRN);
        notifyIRQ();
    }

    public boolean isRxFull() {
        return rxFull;
    }

    public boolean isTxEmpty() {
        return true;
    }

    public int getTxData() {
        return txData;
    }
}
