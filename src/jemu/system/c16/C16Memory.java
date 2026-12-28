/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      C16/Plus4 Memory System.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// =============================================================================
// FILE: jemu/system/c16/C16Memory.java
// =============================================================================
package jemu.system.c16;

import jemu.core.device.memory.Memory;

/**
 * C16/Plus4 Memory System.
 *
 * <p>Complete address space from the CPU's perspective:
 *
 * <p>$0000-$0001 CPU I/O port (data direction + data) $0002-$3FFF RAM (mirrored to fill 16K/64K)
 * $4000-$7FFF RAM $8000-$BFFF RAM or ROM (BASIC / Function LO / Cartridge LO) $C000-$FBFF RAM or
 * ROM (KERNAL / Function HI / Cartridge HI) $FC00-$FCFF Always KERNAL ROM (when any ROM is enabled)
 * $FD00-$FD0F ACIA 6551 (Plus/4 only, accent keys on C16) $FD10-$FD1F PIO1 6529B $FD20-$FD2F
 * (unused, accent keys on Plus/4) $FD30-$FD3F PIO2 6529B (active keyboard column select)
 * $FD40-$FDCF (unused) $FDD0-$FDDF ROM bank select $FDE0-$FDFF (unused) $FE00-$FEFF (expansion port
 * accent keys etc) $FF00-$FF1F TED registers (always active) $FF20-$FF3D ROM or RAM (TED regs stop
 * at $FF1F) $FF3E Write: switch to ROM $FF3F Write: switch to RAM $FF40-$FFFF RAM or ROM
 *
 * <p>The TED has its own memory view for video fetches, controlled by bit 2 of $FF12 (video ROM
 * select) independently of the CPU's ROM/RAM state.
 *
 * <p>ROM bank select ($FDD0-$FDDF): Address bits 0-1 select LOW bank: 0=BASIC, 1=Function,
 * 2=Cartridge, 3=reserved Address bits 2-3 select HIGH bank: 0=KERNAL, 1=Function, 2=Cartridge,
 * 3=reserved
 */
public class C16Memory extends Memory {

    // RAM
    protected byte[] ram;
    protected int ramSize;
    protected int ramMask;

    // ROMs - each 16K
    protected byte[] basicRom; // LOW slot 0: $8000-$BFFF
    protected byte[] kernalRom; // HIGH slot 0: $C000-$FFFF
    protected byte[] funRomLo; // LOW slot 1
    protected byte[] funRomHi; // HIGH slot 1
    protected byte[] cartRomLo; // LOW slot 2
    protected byte[] cartRomHi; // HIGH slot 2

    // CPU port at $0000/$0001
    protected int portDir = 0; // $0000 data direction (bit=1 means output)
    protected int portData = 0; // $0001 data latch
    protected int portOut = 0; // effective output value

    // Banking state
    protected boolean romEnabled = true; // $FF3E enables, $FF3F disables
    protected int romBankLo = 0; // low ROM selection (0-3)
    protected int romBankHi = 0; // high ROM selection (0-3)

    // I/O chips
    protected int pio1 = 0xff; // $FD10: PIO1 6529B
    protected int pio2 = 0xff; // $FD30: PIO2 6529B (active keyboard scan columns)

    // TED reference for register dispatching
    protected TED ted;

    public C16Memory(int ramSize) {
        super("C16/Plus4 Memory", 0x10000);
        this.ramSize = ramSize;
        this.ramMask = ramSize - 1;
        // Always allocate full 64K backing array even for 16K C16
        // Access is masked for smaller RAM sizes
        ram = new byte[65536];
    }

    public void setTED(TED ted) {
        this.ted = ted;
    }

    public void setBasicRom(byte[] data) {
        basicRom = copyRom(data, 16384);
    }

    public void setKernalRom(byte[] data) {
        kernalRom = copyRom(data, 16384);
    }

    /** Set function ROM. For Plus/4, 3PLUS1.ROM is 32K: first 16K = low, second 16K = high. */
    public void setFunctionRom(byte[] data) {
        if (data == null || data.length == 0) return;

        funRomLo = new byte[16384];
        funRomHi = new byte[16384];

        System.arraycopy(data, 0, funRomLo, 0, Math.min(data.length, 16384));
        if (data.length > 16384) {
            System.arraycopy(data, 16384, funRomHi, 0, Math.min(data.length - 16384, 16384));
        }
    }

    public void setCartridgeRom(byte[] lo, byte[] hi) {
        cartRomLo = (lo != null && lo.length > 0) ? copyRom(lo, 16384) : null;
        cartRomHi = (hi != null && hi.length > 0) ? copyRom(hi, 16384) : null;
    }

    protected byte[] copyRom(byte[] src, int size) {
        byte[] dst = new byte[size];
        if (src != null) {
            System.arraycopy(src, 0, dst, 0, Math.min(src.length, size));
        }
        return dst;
    }

    @Override
    public void reset() {
        portDir = 0;
        portData = 0;
        portOut = 0;
        romEnabled = true;
        romBankLo = 0; // BASIC
        romBankHi = 0; // KERNAL
        pio1 = 0xff;
        pio2 = 0xff;
    }

    public byte[] getRam() {
        return ram;
    }

    public int getRamSize() {
        return ramSize;
    }

    public byte[] getMemory() {
        return ram;
    }

    public boolean isRomEnabled() {
        return romEnabled;
    }

    public int getPio2() {
        return pio2;
    }

    // ========================================================================
    // CPU port at $0000/$0001
    // ========================================================================

    protected int readCpuPort(int addr) {
        if (addr == 0) {
            return portDir;
        }
        // External input lines when configured as input:
        //   bit 0: IEC data in
        //   bit 1: cassette write
        //   bit 2: (active-high serial ATN out, directly driven)
        //   bit 3: cassette motor (active low)
        //   bit 4: cassette sense (active low = no button pressed)
        //   bit 6: IEC clock in
        //   bit 7: IEC data in
        int input = 0xff; // All lines high (no peripherals connected)
        return ((input & ~portDir) | (portOut & portDir)) & 0xdf;
    }

    protected void writeCpuPort(int addr, int value) {
        if (addr == 0) {
            portDir = value & 0xdf; // bit 5 always 0
        } else {
            portData = value;
        }
        portOut = (portData & portDir) | (~portDir & 0xff);
    }

    // ========================================================================
    // CPU memory read
    // ========================================================================

    @Override
    public int readByte(int address) {
        address &= 0xffff;

        // ---- $0000-$0001: CPU port ----
        if (address <= 1) {
            return readCpuPort(address);
        }

        // ---- $0002-$7FFF: Always RAM ----
        if (address < 0x8000) {
            return ram[address & ramMask] & 0xff;
        }

        // ---- $8000-$BFFF: RAM or low ROM ----
        if (address < 0xc000) {
            if (romEnabled) {
                return readLowRom(address);
            }
            return ram[address & ramMask] & 0xff;
        }

        // ---- $C000-$FCFF: RAM or high ROM ----
        if (address < 0xfd00) {
            if (romEnabled) {
                return readHighRom(address);
            }
            return ram[address & ramMask] & 0xff;
        }

        // ---- $FD00-$FDFF: I/O space (always active) ----
        if (address < 0xfe00) {
            return readIO(address);
        }

        // ---- $FE00-$FEFF: Expansion I/O ----
        if (address < 0xff00) {
            return 0xff;
        }

        // ---- $FF00-$FF1F: TED registers (always active) ----
        if (address <= 0xff1f) {
            return (ted != null) ? ted.readRegister(address & 0x3f) : 0xff;
        }

        // ---- $FF20-$FF3D: ROM data or RAM ----
        if (address <= 0xff3d) {
            if (romEnabled) {
                return readHighRom(address);
            }
            return ram[address & ramMask] & 0xff;
        }

        // ---- $FF3E/$FF3F: TED pseudo-registers ----
        // Reading: if ROM is enabled, returns ROM data; otherwise 0xFF
        // (the TED pseudo-regs at FF3E/3F can't really be "read")
        if (address == 0xff3e || address == 0xff3f) {
            if (romEnabled) {
                return readHighRom(address);
            }
            return 0xff;
        }

        // ---- $FF40-$FFFF: RAM or high ROM ----
        if (romEnabled) {
            return readHighRom(address);
        }
        return ram[address & ramMask] & 0xff;
    }

    /** Read from currently selected low ROM bank ($8000-$BFFF). */
    protected int readLowRom(int address) {
        int offset = address & 0x3fff;
        switch (romBankLo) {
            case 0:
                if (basicRom != null) return basicRom[offset] & 0xff;
                break;
            case 1:
                if (funRomLo != null) return funRomLo[offset] & 0xff;
                break;
            case 2:
                if (cartRomLo != null) return cartRomLo[offset] & 0xff;
                break;
        }
        // Fallback to RAM if ROM slot is empty
        return ram[address & ramMask] & 0xff;
    }

    /** Read from currently selected high ROM bank ($C000-$FFFF). */
    protected int readHighRom(int address) {
        int offset = address & 0x3fff;

        // $FC00-$FCFF always reads from KERNAL regardless of bank selection
        // (this page contains the bank switching routines themselves)
        if (address >= 0xfc00 && address < 0xfd00) {
            if (kernalRom != null) return kernalRom[offset] & 0xff;
            return ram[address & ramMask] & 0xff;
        }

        switch (romBankHi) {
            case 0:
                if (kernalRom != null) return kernalRom[offset] & 0xff;
                break;
            case 1:
                if (funRomHi != null) return funRomHi[offset] & 0xff;
                break;
            case 2:
                if (cartRomHi != null) return cartRomHi[offset] & 0xff;
                break;
        }
        return ram[address & ramMask] & 0xff;
    }

    // ========================================================================
    // CPU memory write
    // ========================================================================

    @Override
    public int writeByte(int address, int value) {
        address &= 0xffff;
        value &= 0xff;

        // ---- $0000-$0001: CPU port ----
        if (address <= 1) {
            writeCpuPort(address, value);
            ram[address] = (byte) value;
            return value;
        }

        // ---- $0002-$7FFF: Always RAM ----
        if (address < 0x8000) {
            ram[address & ramMask] = (byte) value;
            return value;
        }

        // ---- $8000-$FCFF: Write always goes to RAM (even when ROM is readable) ----
        if (address < 0xfd00) {
            ram[address & ramMask] = (byte) value;
            return value;
        }

        // ---- $FD00-$FDFF: I/O ----
        if (address < 0xfe00) {
            writeIO(address, value);
            return value;
        }

        // ---- $FE00-$FEFF: Expansion ----
        if (address < 0xff00) {
            // Nothing to write to
            return value;
        }

        // ---- $FF00-$FF1F: TED registers ----
        if (address <= 0xff1f) {
            if (ted != null) {
                ted.writeRegister(address & 0x3f, value);
            }
            return value;
        }

        // ---- $FF20-$FF3D: Always writes to RAM ----
        if (address <= 0xff3d) {
            ram[address & ramMask] = (byte) value;
            return value;
        }

        // ---- $FF3E: ROM select (any write switches ROM on) ----
        if (address == 0xff3e) {
            romEnabled = true;
            if (ted != null) {
                ted.writeRegister(0x3e, value);
            }
            return value;
        }

        // ---- $FF3F: RAM select (any write switches ROM off) ----
        if (address == 0xff3f) {
            romEnabled = false;
            if (ted != null) {
                ted.writeRegister(0x3f, value);
            }
            return value;
        }

        // ---- $FF40-$FFFF: Write to RAM ----
        ram[address & ramMask] = (byte) value;
        return value;
    }

    // ========================================================================
    // I/O read ($FD00-$FDFF)
    // ========================================================================

    protected int readIO(int address) {
        // $FD00-$FD0F: ACIA 6551 (accent keys on C16)
        if (address <= 0xfd0f) {
            return 0xff;
        }

        // $FD10-$FD1F: PIO1 6529B
        if (address <= 0xfd1f) {
            return pio1;
        }

        // $FD20-$FD2F: unused
        if (address <= 0xfd2f) {
            return 0xff;
        }

        // $FD30-$FD3F: PIO2 6529B (keyboard column select readback)
        if (address <= 0xfd3f) {
            return pio2;
        }

        // $FDD0-$FDDF: ROM bank select (read returns $FF)
        if (address >= 0xfdd0 && address <= 0xfddf) {
            return 0xff;
        }

        return 0xff;
    }

    // ========================================================================
    // I/O write ($FD00-$FDFF)
    // ========================================================================

    protected void writeIO(int address, int value) {
        // $FD10-$FD1F: PIO1 6529B
        if (address >= 0xfd10 && address <= 0xfd1f) {
            pio1 = value & 0xff;
            return;
        }

        // $FD30-$FD3F: PIO2 6529B (keyboard column select)
        if (address >= 0xfd30 && address <= 0xfd3f) {
            pio2 = value & 0xff;
            return;
        }

        // $FDD0-$FDDF: ROM bank select
        // Writing to any address in this range selects ROM banks based on
        // the low nibble of the address.
        // Bits 0-1: low ROM bank
        // Bits 2-3: high ROM bank
        if (address >= 0xfdd0 && address <= 0xfddf) {
            int bankBits = address & 0x0f;
            romBankLo = bankBits & 0x03;
            romBankHi = (bankBits >> 2) & 0x03;
            romEnabled = true; // Bank select implicitly enables ROM
            return;
        }
    }

    // ========================================================================
    // TED video memory access
    // ========================================================================

    /**
     * Read byte from the TED's memory view.
     *
     * <p>The TED has its own ROM/RAM select bit ($FF12 bit 2) which is independent of the CPU's
     * $FF3E/$FF3F state.
     *
     * @param address 16-bit address
     * @param useRom TED's video ROM select state ($FF12 bit 2)
     */
    public int tedReadByte(int address, boolean useRom) {
        address &= 0xffff;

        if (useRom && address >= 0x8000) {
            // TED sees ROM for addresses >= $8000 when its ROM select is on
            if (address < 0xc000) {
                // Low bank: always BASIC ROM for TED video fetches
                if (basicRom != null) return basicRom[address & 0x3fff] & 0xff;
            } else {
                // High bank: always KERNAL ROM for TED video fetches
                if (kernalRom != null) return kernalRom[address & 0x3fff] & 0xff;
            }
        }

        return ram[address & ramMask] & 0xff;
    }

    /**
     * Read byte from the CPU-bank-selected memory view. Used by TED for screen/color matrix fetches
     * which use the CPU's ROM banking.
     */
    public int cpuBankReadByte(int address) {
        address &= 0xffff;

        if (romEnabled && address >= 0x8000) {
            if (address < 0xc000) {
                return readLowRom(address);
            } else {
                return readHighRom(address);
            }
        }

        return ram[address & ramMask] & 0xff;
    }
}
