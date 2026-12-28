/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      The two 16550 UARTs behind the Winbond Super-I/O (ports 020-027 = serial 1 with
 *               the Mouse-Systems mouse, 028-02F = serial 2) plus the parallel port (038-03A).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw16;

/**
 * The two 16550 UARTs behind the Winbond Super-I/O (ports 020-027 = serial 1 with the Mouse-Systems
 * mouse, 028-02F = serial 2) plus the parallel port (038-03A).
 *
 * <p>Receive side is fully modelled: bytes pushed by the mouse (or any external source) sit in a
 * small FIFO, raise the data-ready bit in the LSR and, with IER bit 0 enabled, the UART's interrupt
 * line. As in MAME, serial 1's line is F8 bit 4 and serial 2's line is F8 bit 3. The soft power
 * switch hangs off UART2's ring indicator, exactly like ANNE's AnneSerial::setPower.
 *
 * <p>Byte pacing happens at the source (the mouse emits at 1200 baud); the UART itself latches
 * instantly like a real 16550 with the shift register fed.
 */
final class PCW16Serial {
    private static final int FIFO_SIZE = 16;

    private final int[] lcr = new int[2];
    private final int[] mcr = new int[2];
    private final int[] ier = new int[2];
    private final int[] scratch = new int[2];
    private final int[][] fifo = new int[2][FIFO_SIZE];
    private final int[] fifoHead = new int[2];
    private final int[] fifoCount = new int[2];
    private int lptControl;
    private int lptData;
    /* The soft power-switch status is wired to UART2's ring indicator. */
    /* UART2 ring indicator = soft power switch, ACTIVE LOW like ANNE
     * (AnneSerial::setPower: pressed clears bit 6, released/idle sets it).
     * Rosanne's periodic system task spins on "IN A,(2E)/JR NC" while RI
     * is low, so the idle default must be RI high or the desktop hangs. */
    private boolean ri = true;

    void setRingIndicator(boolean value) {
        ri = value;
    }

    void reset() {
        for (int i = 0; i < 2; i++) {
            lcr[i] = 0;
            mcr[i] = 0;
            ier[i] = 0;
            scratch[i] = 0;
            fifoHead[i] = 0;
            fifoCount[i] = 0;
        }
        lptControl = 0;
        lptData = 0;
    }

    /** External receive feed (mouse). Returns false on overflow. */
    synchronized boolean receive(int uart, int value) {
        uart &= 1;
        if (fifoCount[uart] >= FIFO_SIZE) {
            return false;
        }
        fifo[uart][(fifoHead[uart] + fifoCount[uart]) & (FIFO_SIZE - 1)] = value & 0xff;
        fifoCount[uart]++;
        return true;
    }

    /** True while this UART wants its F8 status bit raised. */
    synchronized boolean interruptPending(int uart) {
        uart &= 1;
        return (ier[uart] & 0x01) != 0 && fifoCount[uart] > 0;
    }

    int read(int port) {
        int low = port & 0xff;
        if (low >= 0x20 && low <= 0x2f) {
            int uart = (low >> 3) & 1;
            switch (low & 7) {
                case 0: // RBR (or divisor low with DLAB)
                    if ((lcr[uart] & 0x80) != 0) {
                        return 0x00;
                    }
                    synchronized (this) {
                        int data = 0;
                        if (fifoCount[uart] > 0) {
                            data = fifo[uart][fifoHead[uart]];
                            fifoHead[uart] = (fifoHead[uart] + 1) & (FIFO_SIZE - 1);
                            fifoCount[uart]--;
                        }
                        return data;
                    }
                case 1: // IER (or divisor high)
                    return (lcr[uart] & 0x80) != 0 ? 0x00 : ier[uart];
                case 2: // IIR
                    return interruptPending(uart) ? 0x04 : 0x01;
                case 3:
                    return lcr[uart];
                case 4:
                    return mcr[uart];
                case 5:
                    { // LSR: THR empty, transmitter empty, data ready
                        int lsr = 0x60;
                        if (fifoCount[uart] > 0) {
                            lsr |= 0x01;
                        }
                        return lsr;
                    }
                case 6:
                    { // MSR: no modem lines wired (ANNE emulates no UART
                        // at all and Rosanne runs fine); UART2 RI = power
                        // switch.  Rosanne's idle loop spins on
                        // "IN A,(2E) / JR NZ" until the MSR reads zero -
                        // any stray CTS/DSR bit froze the whole desktop.
                        int msr = 0x00;
                        if (uart == 1 && ri) {
                            msr |= 0x40;
                        }
                        return msr;
                    }
                case 7:
                    return scratch[uart];
                default:
                    return 0xff;
            }
        }
        switch (low) {
            case 0x38:
                return lptData;
            case 0x39:
                return 0xdf; // printer idle: not busy, ack high...
            case 0x3a:
                return lptControl;
            default:
                return 0xff;
        }
    }

    void write(int port, int value) {
        int low = port & 0xff;
        if (low >= 0x20 && low <= 0x2f) {
            int uart = (low >> 3) & 1;
            switch (low & 7) {
                case 0:
                    break; // THR: transmitted into the void
                case 1:
                    if ((lcr[uart] & 0x80) == 0) {
                        ier[uart] = value & 0x0f;
                    }
                    break;
                case 2:
                    break; // FCR
                case 3:
                    lcr[uart] = value;
                    break;
                case 4:
                    mcr[uart] = value;
                    break;
                case 7:
                    scratch[uart] = value;
                    break;
                default:
                    break;
            }
            return;
        }
        switch (low) {
            case 0x38:
                lptData = value;
                break;
            case 0x3a:
                lptControl = value;
                break;
            default:
                break;
        }
    }
}
