/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Jaguar 16-bit bus adapter for JEMU's existing Java 68000.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.jaguar.java;

import java.io.*;
import jemu.core.cpu.MC68000;
import jemu.core.device.*;
import jemu.core.device.memory.Memory;

/** Jaguar 16-bit bus adapter for JEMU's existing Java 68000. */
final class Jaguar68000 extends MC68000 {
    private final JavaJaguarCore board;

    Jaguar68000(final JavaJaguarCore board) {
        super(13295453);
        this.board = board;
        setMemoryDevice(
                new Memory("Jaguar Java bus", 24) {
                    public int readByte(int a) {
                        return board.read(a, 1);
                    }

                    public int writeByte(int a, int v) {
                        board.write(a, v, 1);
                        return v;
                    }
                });
        setInterruptDevice(new Ack());
    }

    private final class Ack extends Device implements InterruptAcknowledgeDevice {
        Ack() {
            super("Jaguar interrupt acknowledge");
        }

        public int acknowledgeInterrupt(int level) {
            if (level == 2) {
                board.acknowledgeCpuInterrupt();
                return 64;
            }
            return -1;
        }
    }

    protected int read16(int address) {
        if ((address & 1) != 0) return super.read16(address);
        return board.read(address, 2);
    }

    protected int read32(int address) {
        return (read16(address) << 16) | read16(address + 2);
    }

    protected void write16(int address, int value) {
        if ((address & 1) != 0) {
            super.write16(address, value);
            return;
        }
        board.write(address, value, 2);
    }

    protected void write32(int address, int value) {
        write16(address, value >>> 16);
        write16(address + 2, value);
    }

    void startAt(int entry, int stack) {
        reset();
        setPC(entry);
        setA(7, stack);
        setSSP(stack);
        setSR(0x2700);
    }

    boolean stopped() {
        return cpuStopped;
    }

    void save(DataOutput out) throws IOException {
        saveExecutionState(out);
    }

    void load(DataInput in) throws IOException {
        loadExecutionState(in);
    }
}
