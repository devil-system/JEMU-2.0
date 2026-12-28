/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Handler interface for VIA 6522 port I/O.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.io;

/**
 * Handler interface for VIA 6522 port I/O.
 *
 * <p>Implementations provide the external hardware connection for Port A or Port B of a VIA chip.
 * The VIA calls these methods when the CPU reads from or writes to the port registers.
 *
 * <p>For input (DDR bit = 0): readPort() provides the external pin state. For output (DDR bit = 1):
 * writePort() receives the output value. The VIA handles DDR masking internally.
 */
public interface VIAPortHandler {

    /**
     * Read the external input pins of the port. Called when the CPU reads the port register
     * (ORA/ORB).
     *
     * <p>Return the state of all 8 pins as seen from the outside. The VIA will mask this with the
     * DDR to combine input and output bits. Bits where DDR=0 (input) will use the value returned
     * here. Bits where DDR=1 (output) will use the ORA/ORB value instead.
     *
     * @return 8-bit value representing external pin states (active low conventions depend on the
     *     connected hardware, e.g. keyboard matrix, joystick, IEC bus)
     */
    int readPort();

    /**
     * Write output value to the port. Called when the CPU writes to the port register (ORA/ORB) or
     * when the DDR changes (which may change which bits are driven).
     *
     * @param value the raw output register value (ORA or ORB)
     * @param ddr the data direction register (DDRA or DDRB): bit=1 means that pin is output, bit=0
     *     means input
     */
    void writePort(int value, int ddr);
}
