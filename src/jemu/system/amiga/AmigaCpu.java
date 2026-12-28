/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Amiga Cpu hardware component for Amiga.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

final class AmigaCpu extends Amiga500MC68000 {

    private static final boolean DEBUG_INTERRUPT_WATCH =
            Boolean.getBoolean("jemu.amiga500.interruptWatch");

    private final Amiga500 amiga;
    private final Gary bus;

    AmigaCpu(Amiga500 amiga, Gary bus, int clockSpeed) {
        super(clockSpeed);
        this.amiga = amiga;
        this.bus = bus;
    }

    @Override
    public void step() {
        /*
         * A Chip-RAM instruction fetch needs an Agnus bus slot.  With
         * DMACON.BLTPRI set, an active blitter may keep those slots until
         * its operation has finished ("nasty" mode).  Previously the 68000
         * ran freely in parallel with the progressive blitter.  Jim Power's
         * loader starts an in-place MFM preprocessing blit and immediately
         * consumes its output; the CPU consequently observed the old words
         * and retried track 7 forever.
         *
         * JEMU does not yet schedule individual 68000 memory bus phases, so
         * stall at the instruction-fetch boundary.  This is deliberately
         * limited to code executing in physical Chip RAM and to BLTPRI;
         * Fast/Slow-RAM code and ordinary background blits remain unaffected.
         */
        while (bus.isCpuChipRamAddress(pc) && amiga.getChipset().isBlitterNastyActive()) {
            cycle();
        }
        super.step();
    }

    // ------------------------------------------------------------------
    // FIX 2.13: 68000 Address Error.
    //
    // Bus/Address-Error-Erkennung: Word-/Long-Zugriffe auf ungerade Adressen
    // müssen via BusError → raiseAddressError gemeldet werden, NICHT still
    // an Gary durchgereicht (der zwangs-aligned). Sonst:
    //   - Versteckt Bugs in selbstmodifizierendem Code
    //   - Bricht Kickstart-1.3-Selbsttests (Exec testet bewusst odd-addr)
    //   - Bricht Programme, die per Address-Error eigene Stack-Frames bauen
    //
    // Read-Pfade werfen `new BusError(addr, true)` → Amiga500MC68000.raiseBusError
    // erzeugt den korrekten 14-Byte-Stack-Frame.
    //
    // ChipReg- und CIA-Zugriffe auf ungerade Word-Adressen behandeln wir
    // exakt wie WinUAE: Custom-Chip-Range (0xDFF000-0xDFFFFE) und CIA-Range
    // (0xBFD000-0xBFEFFF) sind speziell – ungerade Word-Reads dort lösen
    // ebenfalls Address Error aus.
    // ------------------------------------------------------------------

    @Override
    protected int read16(int address) {
        if ((address & 1) != 0) {
            throw new BusError(address, true, true); // addressError=true
        }
        boardMemoryAccess(address & 0x00FFFFFF, false);
        return bus.readWord(address);
    }

    @Override
    protected int read32(int address) {
        if ((address & 1) != 0) {
            throw new BusError(address, true, true);
        }
        // Beim 68000 ist Long-Read = zwei Word-Reads; beide aligned, falls
        // das untere Bit von address 0 ist.
        boardMemoryAccess(address & 0x00FFFFFF, false);
        int hi = bus.readWord(address) & 0xFFFF;
        boardMemoryAccess((address + 2) & 0x00FFFFFF, false);
        int lo = bus.readWord((address + 2) & 0x00FFFFFF) & 0xFFFF;
        return (hi << 16) | lo;
    }

    @Override
    protected void write16(int address, int value) {
        if ((address & 1) != 0) {
            throw new BusError(address, false, true);
        }
        traceCpuWrite(address & 0x00FFFFFF, 2, value);
        boardMemoryAccess(address & 0x00FFFFFF, true);
        bus.writeWord(address, value);
    }

    @Override
    protected void write32(int address, int value) {
        if ((address & 1) != 0) {
            throw new BusError(address, false, true);
        }
        traceCpuWrite(address & 0x00FFFFFF, 4, value);
        boardMemoryAccess(address & 0x00FFFFFF, true);
        bus.writeWord(address, (value >>> 16) & 0xFFFF);
        boardMemoryAccess((address + 2) & 0x00FFFFFF, true);
        bus.writeWord((address + 2) & 0x00FFFFFF, value & 0xFFFF);
    }

    @Override
    public int readByte(int address) {
        boardMemoryAccess(address & 0x00FFFFFF, false);
        return super.readByte(address);
    }

    @Override
    public int writeByte(int address, int value) {
        boardMemoryAccess(address & 0x00FFFFFF, true);
        return super.writeByte(address, value);
    }

    @Override
    protected void opRESET() {
        super.opRESET();
        amiga.externalResetFromCpu();
    }

    @Override
    protected void processInterrupt(int level) {
        if (DEBUG_INTERRUPT_WATCH) {
            System.out.printf(
                    "[IRQ-source] level=%d pc=$%06x sr=$%04x a7=$%06x "
                            + "intena=$%04x intreq=$%04x%n",
                    level,
                    getPC(),
                    getSR(),
                    getA(7),
                    bus.readWord(0xDFF01C),
                    bus.readWord(0xDFF01E));
        }
        super.processInterrupt(level);
    }

    int getDReg(int n) {
        return d[n & 7];
    }

    void setDReg(int n, int v) {
        d[n & 7] = v;
    }

    int getAReg(int n) {
        return a[n & 7];
    }

    void setAReg(int n, int v) {
        a[n & 7] = v;
    }
}
