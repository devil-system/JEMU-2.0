/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides Device functionality for the sid2cpc emulation core device tool.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.sid2cpc.emulation.core.device;

/**
 * Title: JEMU Description: The Java Emulation Platform Copyright: Copyright (c) 2002 Company:
 *
 * @author
 * @version 1.0
 */
public abstract class Device {

    public static final Register[] NO_REGISTERS = new Register[0];

    protected String type;
    protected String name;

    public Device(String type) {
        this.type = type;
    }

    public int readByte(int address) {
        return -1;
    }

    public int writeByte(int address, int value) {
        return value & 0xff;
    }

    public int readMemoryWord(int address) {
        return (readByte(address) & 0xff) | ((readByte(address + 1) & 0xff) << 8);
    }

    public int writeMemoryWord(int address, int value) {
        writeByte(address, value & 0xff);
        writeByte(address + 1, (value >>> 8) & 0xff);
        return value & 0xffff;
    }

    public int readMemoryDword(int address) {
        return (readByte(address) & 0xff)
                | ((readByte(address + 1) & 0xff) << 8)
                | ((readByte(address + 2) & 0xff) << 16)
                | ((readByte(address + 3) & 0xff) << 24);
    }

    public int writeMemoryDword(int address, int value) {
        writeByte(address, value & 0xff);
        writeByte(address + 1, (value >>> 8) & 0xff);
        writeByte(address + 2, (value >>> 16) & 0xff);
        writeByte(address + 3, (value >>> 24) & 0xff);
        return value;
    }

    /**
     * Optional fast path for CPU cores that can operate directly on plain RAM.
     *
     * <p>Devices must return a backing array only when the whole requested physical range is
     * ordinary, side-effect-free memory. Memory-mapped I/O, ROM, shadow windows, banked video RAM,
     * and wrapping ranges must return null.
     */
    public byte[] getDirectMemoryArray(int address, int length) {
        return null;
    }

    public int getDirectMemoryOffset(int address, int length) {
        return -1;
    }

    public int readPort(int port) {
        return -1;
    }

    public void writePort(int port, int value) {}

    public int readPortWord(int port) {
        return (readPort(port) & 0xff) | ((readPort((port + 1) & 0xffff) & 0xff) << 8);
    }

    public int readPortDword(int port) {
        return (readPortWord(port) & 0xffff) | ((readPortWord((port + 2) & 0xffff) & 0xffff) << 16);
    }

    public void writePortWord(int port, int value) {
        writePort(port, value & 0xff);
        writePort((port + 1) & 0xffff, (value >>> 8) & 0xff);
    }

    public void writePortDword(int port, int value) {
        writePortWord(port, value & 0xffff);
        writePortWord((port + 2) & 0xffff, (value >>> 16) & 0xffff);
    }

    public void cycle() {}

    public void cycle(int count) {
        for (; count > 0; count--) {
            cycle();
        }
    }

    public void reset() {}

    public void setInterrupt(int mask) {}

    public void clearInterrupt(int mask) {}

    public int event(int id) {
        return 0;
    }

    public void setName(String value) {
        name = value;
    }

    public String getName() {
        return name;
    }

    public String getType() {
        return type;
    }

    public String toString() {
        return type + (name == null ? "" : " - " + name);
    }

    public static int getWord(byte[] buffer, int offs) {
        return (buffer[offs] & 0xff) | ((buffer[offs + 1] << 8) & 0xff00);
    }

    public static int getWordBE(byte[] buffer, int offs) {
        return (buffer[offs + 1] & 0xff) | ((buffer[offs] << 8) & 0xff00);
    }

    public static int getDWord(byte[] buffer, int offs) {
        return (buffer[offs] & 0xff)
                | ((buffer[offs + 1] & 0xff) << 8)
                | ((buffer[offs + 2] & 0xff) << 16)
                | ((buffer[offs + 3] & 0xff) << 24);
    }

    public Register[] getRegisters() {
        return NO_REGISTERS;
    }

    public int getRegisterValue(int index) {
        throw new RuntimeException(toString() + ": No such register: " + index);
    }

    public void setRegisterValue(int index, int value) {
        throw new RuntimeException(toString() + ": No such register: " + index);
    }
}
