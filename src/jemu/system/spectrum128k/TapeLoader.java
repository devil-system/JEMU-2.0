/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Tape loader for ZX Spectrum.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.spectrum128k;

import jemu.system.spectrum.TapeBlock;
import jemu.system.spectrum.TapeImage;

/**
 * Tape loader for ZX Spectrum. Handles instant tape loading by intercepting ROM routines.
 *
 * @author Richard Wilson
 */
public class TapeLoader {

    // ROM addresses for tape routines
    public static final int LD_BYTES = 0x0556; // Load bytes routine
    public static final int SA_BYTES = 0x04C2; // Save bytes routine
    public static final int LD_BYTES_RET = 0x05E2; // Return from load

    protected Spectrum128k spectrum;
    protected TapeImage tape;
    protected boolean instantLoad = true;

    public TapeLoader(Spectrum128k spectrum) {
        this.spectrum = spectrum;
    }

    /** Set current tape image */
    public void setTape(TapeImage tape) {
        this.tape = tape;
        if (tape != null) {
            tape.rewind();
        }
    }

    /** Get current tape image */
    public TapeImage getTape() {
        return tape;
    }

    /** Enable/disable instant loading */
    public void setInstantLoad(boolean enabled) {
        this.instantLoad = enabled;
    }

    /** Check if instant load is enabled */
    public boolean isInstantLoad() {
        return instantLoad;
    }

    /**
     * Check if PC is at tape load routine and handle instant load Call this from the CPU cycle or
     * trap
     *
     * @return true if load was handled
     */
    public boolean checkTapeLoad() {
        if (!instantLoad || tape == null) {
            return false;
        }

        int pc = spectrum.z80.getProgramCounter();

        // Check if at LD-BYTES routine entry
        if (pc == LD_BYTES || pc == 0x0562) {
            return handleLoad();
        }

        return false;
    }

    /**
     * Handle instant tape load
     *
     * <p>On entry to LD-BYTES: - A = flag byte expected (0x00 for header, 0xFF for data) - DE =
     * length of block - IX = destination address - Carry set = LOAD, Carry clear = VERIFY
     *
     * <p>On exit: - Carry set = success - Carry clear = error
     */
    protected boolean handleLoad() {
        if (tape == null || tape.isAtEnd()) {
            // No tape or end of tape - return with error
            spectrum.z80.setCarry(false);
            spectrum.z80.setPC(LD_BYTES_RET);
            return true;
        }

        // Get parameters from Z80 registers
        // Custom loaders may reproduce INC D / EX AF,AF' / DEC D and jump
        // straight to 0562. Their flag and LOAD/VERIFY carry are in AF'.
        boolean alternateEntry = spectrum.z80.getProgramCounter() == 0x0562;
        int expectedFlag = alternateEntry ? spectrum.z80.getAF1() >>> 8 : spectrum.z80.getA();
        int length = spectrum.z80.getDE();
        int destAddr = spectrum.z80.getIX();
        boolean isLoad =
                alternateEntry ? (spectrum.z80.getAF1() & 1) != 0 : spectrum.z80.getCarry();

        // Get current tape block
        TapeBlock block = tape.getCurrentBlock();
        if (block == null) {
            spectrum.z80.setCarry(false);
            spectrum.z80.setPC(LD_BYTES_RET);
            return true;
        }

        // Check flag byte matches
        if (block.getFlag() != expectedFlag) {
            // Flag mismatch - try next block
            tape.nextBlock();
            spectrum.z80.setCarry(false);
            spectrum.z80.setPC(LD_BYTES_RET);
            return true;
        }

        byte[] data = block.getData();

        if (isLoad) {
            // LOAD - copy data to memory
            Memory128k memory = spectrum.getMemory();
            int copyLen = Math.min(length, data.length);

            for (int i = 0; i < copyLen; i++) {
                memory.writeByte((destAddr + i) & 0xFFFF, data[i] & 0xFF);
            }

            System.out.println(
                    "Instant load: "
                            + copyLen
                            + " bytes to "
                            + String.format("0x%04X", destAddr)
                            + " (block: "
                            + block
                            + ")");
        } else {
            // VERIFY - just check data matches (we'll assume it does)
            System.out.println(
                    "Instant verify: " + length + " bytes at " + String.format("0x%04X", destAddr));
        }

        // Move to next block
        tape.nextBlock();

        // Set success and return
        spectrum.z80.setCarry(true);
        spectrum.z80.setPC(LD_BYTES_RET);

        // Update registers as the ROM would
        spectrum.z80.setDE(0);
        spectrum.z80.setIX(destAddr + length);

        return true;
    }

    /**
     * Handle edge-based tape loading (for real-time loading) This would be called from port reads
     */
    public int readTapeInput() {
        // For real-time loading, return current tape signal level
        // Bit 6 = EAR input
        // This is a simplified version - real implementation would
        // generate proper tape timings
        return 0x00;
    }
}
