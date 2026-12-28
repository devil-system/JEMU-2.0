/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      SNES-side contract for a SuperFX/GSU implementation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.snes;

/**
 * SNES-side contract for a SuperFX/GSU implementation.
 *
 * <p>Keeping this boundary narrow lets the legacy implementation remain a selectable fallback while
 * the jgenesis-derived core is developed and verified independently.
 */
interface SuperFXBackend {
    void setROM(byte[] rom, int size);

    void setRAMSize(int size);

    void reset();

    int readRegister(int offset);

    void writeRegister(int offset, int value);

    int readCodeCache(int address);

    void writeCodeCache(int address, int value);

    int cpuReadROM(int address);

    int cpuReadRAM(int address);

    void cpuWriteRAM(int address, int value);

    void run(int cycles);
    /** Advance the GSU by elapsed SNES master-clock cycles. */
    void tick(int masterCycles);

    boolean isRunning();

    boolean getIRQ();

    int getClsr();

    String getStateString();

    void setDebug(boolean debug);
}
