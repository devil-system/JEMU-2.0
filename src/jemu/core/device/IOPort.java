/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Generic Input/Output Port Used by the 8255 PPI and AY-3-891x series PSG.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device;

/**
 * Generic Input/Output Port
 *
 * <p>Used by the 8255 PPI and AY-3-891x series PSG.
 *
 * <p>Supports: - Configurable read/write direction per bit - Input device for reading external data
 * - Output device for writing data - Latched mode for holding input values
 *
 * @author JEMU Team
 */
public class IOPort extends Device {

    /** Port configured for input (all bits readable) */
    public static final int READ = 0x00;

    /** Port configured for output (all bits writable) */
    public static final int WRITE = 0xFF;

    protected Device inputDevice = null;
    protected int inputPort = 0;
    protected Device outputDevice = null;
    protected int outputPort = 0;

    /** Mask for readable bits (1 = read from input, 0 = read from output) */
    protected int readMask = 0xFF;

    /** Mask for writable bits (1 = output enabled, 0 = output disabled) */
    protected int writeMask = 0x00;

    /** Current input value */
    protected int input = 0xFF;

    /** Current output value */
    protected int output = 0xFF;

    /** If true, input is not read from device on each access */
    protected boolean latched = false;

    /** Direction setting (for simple read/write mode) */
    protected int direction = READ;

    public IOPort() {
        this(READ);
    }

    public IOPort(int mode) {
        super("Input/Output Port");
        setPortMode(mode);
    }

    /** Set the input device and port for reading */
    public void setInputDevice(Device device, int port) {
        inputDevice = device;
        inputPort = port;
    }

    /** Set the output device and port for writing */
    public void setOutputDevice(Device device, int port) {
        outputDevice = device;
        outputPort = port;
    }

    /**
     * Set port mode using single mask value
     *
     * @param mask Write mask (0x00 = all input, 0xFF = all output)
     */
    public void setPortMode(int mask) {
        setPortMode(mask ^ 0xFF, mask);
    }

    /**
     * Set port mode with separate read and write masks
     *
     * @param readMask Bits that are readable from input (1 = read from input)
     * @param writeMask Bits that are writable to output (1 = output enabled)
     */
    public void setPortMode(int readMask, int writeMask) {
        this.writeMask = writeMask & 0xFF;
        this.readMask = readMask & 0xFF;
        this.direction = writeMask;
    }

    /** Get current write mask */
    public int getPortMode() {
        return writeMask;
    }

    /**
     * Set direction (simple mode: READ or WRITE)
     *
     * @param direction READ (0x00) for input, WRITE (0xFF) for output
     */
    public void setDirection(int direction) {
        this.direction = direction & 0xFF;
        setPortMode(direction);
    }

    /** Get current direction */
    public int getDirection() {
        return direction;
    }

    /** Check if port is configured for output */
    public boolean isOutput() {
        return direction == WRITE;
    }

    /** Check if port is configured for input */
    public boolean isInput() {
        return direction == READ;
    }

    @Override
    public int readPort(int port) {
        return read();
    }

    @Override
    public void writePort(int port, int value) {
        write(value);
    }

    /** Read the port value Combines input and output based on masks */
    public int read() {
        if (!latched && inputDevice != null) {
            input = inputDevice.readPort(inputPort) & 0xFF;
        }
        // Return: output bits where readMask is 0, input bits where readMask is 1
        return ((output & (readMask ^ 0xFF)) | (input & readMask)) & 0xFF;
    }

    /** Read input from device and latch it */
    public void latch() {
        if (inputDevice != null) {
            input = inputDevice.readPort(inputPort) & 0xFF;
        } else {
            input = 0xFF;
        }
    }

    /** Write a value to the port */
    public void write(int value) {
        value &= 0xFF;
        output = value;

        // If no input device, input mirrors output for readable bits
        if (inputDevice == null) {
            input = value;
        }

        // Notify output device if configured and writable
        if (outputDevice != null && writeMask != 0x00) {
            int outValue = (value & writeMask) | (input & (writeMask ^ 0xFF));
            outputDevice.writePort(outputPort, outValue & 0xFF);
        }
    }

    /** Set the output register directly (without notifying output device) */
    public void setOutput(int value) {
        output = value & 0xFF;
    }

    /** Get the raw output register value */
    public int getOutput() {
        return output;
    }

    /** Read output register masked by write mask */
    public int readOutput() {
        return output & writeMask;
    }

    /** Set the input register directly */
    public void setInput(int value) {
        input = value & 0xFF;
    }

    /** Get the raw input register value */
    public int getInput() {
        return input;
    }

    /** Enable or disable latched mode When latched, input is not read from device on each access */
    public void setLatched(boolean value) {
        latched = value;
    }

    /** Check if port is in latched mode */
    public boolean isLatched() {
        return latched;
    }

    /** Reset the port to default state */
    @Override
    public void reset() {
        input = 0xFF;
        output = 0xFF;
        latched = false;
    }
}
