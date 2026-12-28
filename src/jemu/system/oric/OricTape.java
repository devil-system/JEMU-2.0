/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulated cassette tape plus the BASIC quick-load traps.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.oric;

import jemu.core.cpu.MC6502;

/**
 * Emulated cassette tape plus the BASIC quick-load traps.
 *
 * <p>The Oric has no dedicated tape hardware register; the ROM loads a tape entirely in software by
 * polling a VIA/PSG pin and reading byte-by-byte from carefully timed routines. Rather than
 * modelling the whole signal, this class uses the same trick as the reference JOric emulator: it
 * installs CPU traps at the ROM routine entry points. When BASIC runs <code>CLOAD"</code> the trap
 * answers each ROM "read a tape byte" / "get in sync with tape data" call with data taken from the
 * .TAP stream, and it auto-types "CLOAD&quot;" into the input line so a dropped .TAP just loads.
 *
 * <p>The JEMU 6502 supports a single kernel-trap object whose <code>checkTrap(pc, regs)</code> is
 * consulted before every instruction; this class dispatches on the program counter to the three ROM
 * entry points.
 *
 * <p>The ROM type is read from {@link OricMemory} dynamically, never cached here, because it is
 * only known after {@link Oric#initialise()} has loaded the BASIC ROM (which happens after this
 * object is constructed).
 */
public class OricTape {

    private final MC6502 cpu;
    private final OricMemory memory;

    private byte[] tapeData;
    private int tapePos;

    // The input-line auto-typing trap ("CLOAD\"") should only fire after a real
    // .TAP has been loaded via loadTape(); on a plain boot we must not type into
    // the keyboard line.
    private boolean inputLineTrapArmed;
    private boolean inputLineTrapFired;

    public OricTape(MC6502 cpu, OricMemory memory) {
        this.cpu = cpu;
        this.memory = memory;
        cpu.setKernalTrap(this);
    }

    /** Loads a .TAP image so it is immediately CLOAD'ed at BASIC start. */
    public void loadTape(byte[] data) {
        if (data == null || data.length == 0) return;
        this.tapeData = data;
        this.tapePos = 0;
        this.inputLineTrapArmed = true;
        this.inputLineTrapFired = false;
    }

    /** Loads a .TAP image for a future manual CLOAD" &amp; RUN. */
    public void loadTapeData(byte[] data) {
        this.tapeData = data;
        this.tapePos = 0;
        this.inputLineTrapArmed = false;
        this.inputLineTrapFired = false;
    }

    private OricRomType romType() {
        OricRomType rt = memory.getRomType();
        return rt == null ? OricRomType.CUSTOM : rt;
    }

    /**
     * JEMU kernel-trap callback. Called before each instruction fetch; when PC matches one of the
     * tape entry points we service it and return true.
     */
    public Boolean checkTrap(int pc, int[] regs) {
        OricRomType rt = romType();
        if (rt == OricRomType.CUSTOM || rt == OricRomType.DISABLED) {
            return Boolean.FALSE;
        }
        if (rt.getAddressOfReadByteFromTape() == pc) {
            return trapReadByte(regs, rt);
        }
        if (rt.getAddressOfGetInSyncWithTapeData() == pc) {
            return trapInSync(regs, rt);
        }
        if (rt.getAddressOfInputLineFromKeyboard() == pc
                && inputLineTrapArmed
                && !inputLineTrapFired) {
            return trapInputLine(regs, rt);
        }
        return Boolean.FALSE;
    }

    private Boolean trapReadByte(int[] regs, OricRomType rt) {
        int value = 0xFF;
        if (tapeData != null && tapePos < tapeData.length) {
            value = tapeData[tapePos++] & 0xFF;
        }
        int flags = regs[4];
        flags &= ~(0x02 | 0x01); // clear zero and carry
        if (value == 0) flags |= 0x02; // set zero if byte == 0
        regs[0] = value & 0xFF; // A
        regs[4] = flags;
        pushReturn(regs, rt.getAddressOfRTS());
        return Boolean.TRUE;
    }

    private Boolean trapInSync(int[] regs, OricRomType rt) {
        boolean found = false;
        if (tapeData != null) {
            while (tapePos < tapeData.length) {
                int b = tapeData[tapePos++] & 0xFF;
                if (b == 0x16) {
                    found = true;
                    break;
                }
            }
        }
        regs[1] = 0x00; // X = 0 (as if the real routine ended)
        regs[4] = (regs[4] & ~0x02) | 0x02; // set zero flag
        pushReturn(regs, rt.getAddressOfRTS());
        return Boolean.TRUE;
    }

    private Boolean trapInputLine(int[] regs, OricRomType rt) {
        inputLineTrapFired = true;

        // Inject "CLOAD\"" into the BASIC input buffer ($35) and the text screen.
        put(0x35, 'C');
        put(0xBC9A, 'C');
        put(0x36, 'L');
        put(0xBC9B, 'L');
        put(0x37, 'O');
        put(0xBC9C, 'O');
        put(0x38, 'A');
        put(0xBC9D, 'A');
        put(0x39, 'D');
        put(0xBC9E, 'D');
        put(0x3A, '"');
        put(0xBC9F, '"');
        put(0x3B, 0);

        regs[1] = 0x34; // X = 0x34 (as if the input-line routine ran)
        regs[2] = 0x00; // Y = 0x00
        pushReturn(regs, rt.getAddressOfRTS());
        return Boolean.TRUE;
    }

    private void put(int address, int value) {
        memory.forceWrite(address, value & 0xFF);
    }

    /**
     * Writes a return address so that the CPU happily "returns" to {@code rtsAddr}. The JEMU 6502
     * pops two bytes and adds one, so we store {@code rtsAddr - 1} in the standard decrement-first
     * stack order (high byte first, then low byte) - identical to a JSR's pushWord.
     */
    private void pushReturn(int[] regs, int rtsAddr) {
        int ret = (rtsAddr - 1) & 0xFFFF;
        int sp = regs[3];
        memory.forceWrite(0x100 + sp, (ret >> 8) & 0xFF);
        sp = (sp - 1) & 0xFF;
        memory.forceWrite(0x100 + sp, ret & 0xFF);
        sp = (sp - 1) & 0xFF;
        regs[3] = sp;
    }

    public boolean isLoaded() {
        return tapeData != null && tapeData.length > 0;
    }

    public int getProgress() {
        return !isLoaded() ? 0 : (int) ((long) tapePos * 100 / tapeData.length);
    }

    public void rewind() {
        tapePos = 0;
        inputLineTrapArmed = inputLineTrapFired = false;
    }

    public void eject() {
        tapeData = null;
        rewind();
    }
}
