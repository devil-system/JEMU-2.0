/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the C128 CIA1 hardware component for Commodore 128.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c128;

import jemu.core.device.io.M6526;

/**
 * CIA 1 for the C128.
 *
 * <p>Port A ($DC00): keyboard column select plus joystick port 2. Port B ($DC01): keyboard row read
 * plus joystick port 1.
 */
public class C128CIA1 extends M6526 {

    private static final boolean DEBUG_IRQ = true;
    private int irqCount = 0;
    private int ackCount = 0;
    private long lastReport = 0;
    protected C128Keyboard keyboard;

    public C128CIA1() {
        super();
    }

    public void setKeyboard(C128Keyboard kb) {
        this.keyboard = kb;

        ports[PORT_A].setPortMode(0xff);
        ports[PORT_B].setPortMode(0x00);
    }

    @Override
    protected int readICR() {
        if (DEBUG_IRQ) {
            if ((icrData & INT_TIMERA) != 0) {
                ackCount++;
            }

            long now = System.currentTimeMillis();
            if (now - lastReport > 2000) {
                irqCount = 0;
                ackCount = 0;
                lastReport = now;
            }
        }

        int result = icrData;
        icrData = 0;
        irqNext = false;

        if (interruptDevice != null) {
            interruptDevice.clearInterrupt(interruptMask);
        }

        if (debugEnabled) {
            System.out.println("CIA: ICR read, returning $" + String.format("%02X", result));
        }

        return result;
    }

    @Override
    protected void timerAUnderflow() {
        if (DEBUG_IRQ) {
            irqCount++;
        }

        underflowA = true;
        flipflopA = !flipflopA;

        icrData |= INT_TIMERA;
        if ((icrMask & INT_TIMERA) != 0) {
            icrData |= INT_ANY;
            irqNext = true;
        }

        clockSerialShift();
        timerA = latchA;

        if ((cra & CR_RUNMODE) != 0) {
            cra &= ~CR_START;
            stateA = T_STOP;
        } else {
            // Match C64 CIA1: hold one edge after decrement-edge underflow
            // to preserve the required latch+1 period.
            stateA = T_LOAD_COUNT;
        }
    }

    @Override
    public int readPort(int port) {
        switch (port & 0x0f) {
            case 0x00:
                return readPortA();
            case 0x01:
                return readPortB();
            default:
                return super.readPort(port);
        }
    }

    @Override
    public void writePort(int port, int value) {
        value &= 0xff;

        switch (port & 0x0f) {
            case 0x00:
                ports[PORT_A].write(value);
                if (keyboard != null) {
                    keyboard.writePort(port, value);
                }
                break;

            case 0x01:
                ports[PORT_B].write(value);
                if (keyboard != null) {
                    keyboard.writePort(port, value);
                }
                break;

            default:
                super.writePort(port, value);
                break;
        }
    }

    protected int readPortA() {
        int latch = ports[PORT_A].getOutput();
        int ddr = ports[PORT_A].getPortMode();
        int data = latch | (~ddr & 0xff);

        if (keyboard != null) {
            int columnMask = ports[PORT_B].getOutput() & keyboard.getJoystick1State();
            data &= keyboard.readRowsForColumnMask(columnMask);
            data &= keyboard.getJoystick2State();
        }

        return data & 0xff;
    }

    protected int readPortB() {
        int ddrA = ports[PORT_A].getPortMode();
        int ddrB = ports[PORT_B].getPortMode();
        int outB = ports[PORT_B].getOutput();
        int data = 0xff;
        int outputHigh = (ddrA & ddrB) & outB;

        if (keyboard != null) {
            int rowMask = ports[PORT_A].getOutput() & keyboard.getJoystick2State();
            data &= keyboard.readColumnsForRowMask(rowMask);

            for (int row = 0; row < 8; row++) {
                if ((rowMask & (1 << row)) == 0 && keyboard.hasMultipleColumnsPressedInRow(row)) {
                    outputHigh &= ~(1 << row);
                }
            }

            data &= outB | (~ddrB & 0xff);
            data |= outputHigh;
            data &= keyboard.getJoystick1State();
        } else {
            data = outB | (~ddrB & 0xff);
        }

        if ((cra & CR_PBON) != 0) {
            data &= 0xbf;
            if ((cra & CR_OUTMODE) != 0) {
                if (flipflopA) {
                    data |= 0x40;
                }
            } else if (underflowA) {
                data |= 0x40;
            }
        }

        if ((crb & CR_PBON) != 0) {
            data &= 0x7f;
            if ((crb & CR_OUTMODE) != 0) {
                if (flipflopB) {
                    data |= 0x80;
                }
            } else if (underflowB) {
                data |= 0x80;
            }
        }

        return data & 0xff;
    }
}
