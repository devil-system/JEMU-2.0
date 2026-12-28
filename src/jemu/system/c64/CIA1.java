/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      CIA 1 for C64 - handles keyboard and joystick.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c64;

import jemu.core.device.io.M6526;

/**
 * CIA 1 for C64 - handles keyboard and joystick.
 *
 * <p>Port mapping on real C64 hardware: - Port A ($DC00): Keyboard column select (output) +
 * Joystick 2 (input bits 0-4) - Port B ($DC01): Keyboard row read (input) + Joystick 1 (input bits
 * 0-4)
 *
 * <p>IMPORTANT: Joystick Port 2 is on CIA Port A, Joystick Port 1 is on CIA Port B! This is correct
 * C64 hardware behavior - the joystick port numbers are "backwards" compared to the CIA port
 * letters.
 *
 * <p>When reading Port B for keyboard scanning: - The keyboard matrix result is ANDed with the
 * Joystick 1 state - This means joystick 1 movements can "ghost" as key presses - This is real
 * hardware behavior and is why most games use Joystick 2
 *
 * <p>When reading Port A: - Joystick 2 pulls down bits 0-4 regardless of DDR settings - The
 * keyboard column output is also on Port A
 */
public class CIA1 extends M6526 {

    private static final boolean DEBUG_IRQ = true;
    private int irqCount = 0;
    private int ackCount = 0;
    private long lastReport = 0;
    protected Keyboard keyboard;

    public CIA1() {
        super();
    }

    public void setKeyboard(Keyboard kb) {
        this.keyboard = kb;

        // Port A: Keyboard columns (output) + Joystick 2 (input on same lines)
        ports[PORT_A].setPortMode(0xff); // All outputs initially

        // Port B: Keyboard rows (input) + Joystick 1 (input)
        ports[PORT_B].setPortMode(0x00); // All inputs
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

        // Clear interrupt line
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

        // Interrupt-Flag setzen
        icrData |= INT_TIMERA;

        // Wenn Maskiert ? IRQ anfordern
        if ((icrMask & INT_TIMERA) != 0) {
            icrData |= INT_ANY;
            irqNext = true;
        }

        clockSerialShift();
        timerA = latchA;

        // One-shot?
        if ((cra & CR_RUNMODE) != 0) {
            cra &= ~CR_START;
            // A one-shot stops at underflow; do not add a deferred reload cycle.
            stateA = T_STOP;
        } else {
            // Reload hold after decrement-edge zero detection: period latch+1.
            stateA = T_LOAD_COUNT;
        }
    }

    @Override
    public int readPort(int port) {
        switch (port & 0x0F) {
            case 0x00: // PRA - Port A ($DC00): Keyboard columns + Joystick 2
                return readPortA();

            case 0x01: // PRB - Port B ($DC01): Keyboard rows + Joystick 1
                return readPortB();

            default:
                return super.readPort(port);
        }
    }

    @Override
    public void writePort(int port, int value) {
        switch (port & 0x0F) {
            case 0x00: // PRA - Keyboard column selection
                ports[PORT_A].write(value);
                if (keyboard != null) {
                    // Pass the written value combined with Joystick 2 state
                    // Joystick 2 on Port A can pull lines low even when DDR is output
                    int effective = value;
                    if (keyboard.getJoystick() != null
                            && keyboard.getJoystick().isEnabled(Joystick.PORT_2)) {
                        int joy2 = keyboard.getJoystick().getState(Joystick.PORT_2);
                        effective &= joy2 | 0xe0;
                    }
                    keyboard.writePort(port, effective);
                }
                break;

            case 0x01: // PRB - Reverse keyboard row selection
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

    /**
     * Read Port A ($DC00): Keyboard columns + Joystick 2.
     *
     * <p>Port A is normally OUTPUT for keyboard scanning (column select), but Joystick 2 directly
     * pulls down bits 0-4 regardless of DDR.
     *
     * <p>Some programs read Port A back to detect Joystick 2. The value read is: (output latch &
     * DDR) | (external input & ~DDR) But joystick lines can always pull bits low.
     */
    protected int readPortA() {
        int data = 0x0ff;
        data |= ports[PORT_A].read();

        // Prüfen ob Port B im Output-Modus ist (Reverse-Scan)
        int portBDDR = ports[PORT_B].getPortMode();
        boolean reverseScan = (portBDDR == 0xff);

        if (reverseScan && keyboard != null) {
            data &= keyboard.readPortAKeyboard();
        } else {
            if (keyboard != null
                    && keyboard.getJoystick() != null
                    && keyboard.getJoystick().isEnabled(Joystick.PORT_2)) {
                int joy2 = keyboard.getJoystick().getState(Joystick.PORT_2);
                data &= joy2 | 0xe0;
            }
        }

        return data & 0xff;
    }

    /**
     * Read Port B ($DC01): Keyboard rows + Joystick 1.
     *
     * <p>This is the main keyboard reading port. The value written to Port A selects which columns
     * to scan, and Port B returns which rows have keys pressed in those columns.
     *
     * <p>Joystick 1 (directly connected to Port B bits 0-4) ALWAYS pulls its bits low, which means
     * joystick 1 movements can appear as key presses. This is real C64 hardware behavior and is the
     * reason most C64 games default to Joystick Port 2.
     *
     * <p>To prevent unwanted key ghosting in our emulation, when a joystick port is enabled, we
     * ensure the key events for mapped keys don't reach the keyboard matrix (handled in Keyboard
     * class).
     */
    protected int readPortB() {
        int data = 0xff;

        // 1. Port A Wert holen (Spalten-Selektion)
        int portAValue = ports[PORT_A].read();
        boolean keyboardScanActive = (portAValue != 0xff);

        // 2. Keyboard-Matrix lesen (wenn Scan aktiv)
        if (keyboard != null) {
            data &= keyboard.readPort(0);
        }

        // 3. Joystick 1 NUR wenn KEIN Keyboard-Scan aktiv
        if (!keyboardScanActive) {
            if (keyboard != null
                    && keyboard.getJoystick() != null
                    && keyboard.getJoystick().isEnabled(Joystick.PORT_1)) {
                int joy1 = keyboard.getJoystick().getState(Joystick.PORT_1);
                data &= joy1 | 0xe0; // Nur Bits 0-4
            }
        }

        // 4. Timer-Outputs auf PB6/PB7 (unverändert)
        if ((cra & CR_PBON) != 0) {
            data &= 0xBF;
            if ((cra & CR_OUTMODE) != 0) {
                if (flipflopA) {
                    data |= 0x40;
                }
            } else {
                if (underflowA) {
                    data |= 0x40;
                }
            }
        }

        if ((crb & CR_PBON) != 0) {
            data &= 0x7F;
            if ((crb & CR_OUTMODE) != 0) {
                if (flipflopB) {
                    data |= 0x80;
                }
            } else {
                if (underflowB) {
                    data |= 0x80;
                }
            }
        }

        return data;
    }
}
