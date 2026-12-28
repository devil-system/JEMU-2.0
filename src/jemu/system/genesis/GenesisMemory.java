/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Sega Mega Drive/Genesis.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.genesis;

import jemu.core.device.memory.Memory;
import jemu.core.device.sound.SN76489;
import jemu.core.device.sound.YM2612;

public final class GenesisMemory extends Memory {

    private final byte[] wram = new byte[0x10000]; // 64KB 68K Work RAM
    private final byte[] zram = new byte[0x2000]; // 8KB Z80 RAM

    private GenesisCartridge cartridge;

    private GenesisVDP vdp;
    private GenesisController controller;
    private SN76489 psg;
    private YM2612 ym;

    // BIOS ROM (TMSS boot ROM, typically 16KB mapped at 000000-003FFF)
    private byte[] bios;
    private boolean biosEnabled; // true while BIOS is mapped over cartridge ROM

    // Z80 state
    private int z80BankRegister; // 9-bit bank register (bits 15-23 of 68k address)
    private int z80BankShiftCount; // how many bits have been shifted in (0-8)
    private boolean z80BusRequested;
    private boolean z80BusAcknowledged;
    private boolean z80Reset;
    private boolean z80ResetPending;

    // I/O version register
    private int versionRegister = 0xA0;

    // TMSS (Trademark Security System)
    private boolean tmssEnabled;
    private boolean tmssUnlocked;
    private int tmssWriteCount;
    private final byte[] tmssBuffer = new byte[4];

    // VDP byte-access pairing. The JEMU 68K core can reach VDP word writes as
    // two byte writes, so keep the pair-latch here instead of duplicating each
    // byte immediately.

    // Read latches for byte reads of 16-bit VDP ports
    private int dataReadLatch;
    private int controlReadLatch;
    private int hvReadLatch;

    // Open bus / last value on data bus
    private int lastBusValue;

    // SRAM mapper register at A130F1
    private int sramMapperRegister;

    public GenesisMemory(GenesisCartridge cartridge) {
        super("Genesis Memory", 0x1000000);
        this.cartridge = cartridge;
    }

    /* ── Dependency injection ── */

    public void setVDP(GenesisVDP vdp) {
        this.vdp = vdp;
    }

    public void setController(GenesisController controller) {
        this.controller = controller;
    }

    public void setPSG(SN76489 psg) {
        this.psg = psg;
    }

    public void setYM2612(YM2612 ym) {
        this.ym = ym;
    }

    public void setCartridge(GenesisCartridge cartridge) {
        this.cartridge = cartridge;
    }

    public void setVersionRegister(int value) {
        versionRegister = value & 0xFF;
    }

    public void setTMSSEnabled(boolean enabled) {
        tmssEnabled = enabled;
    }

    /* ── BIOS ── */

    /**
     * Load a BIOS ROM (typically the TMSS boot ROM, 16KB).
     *
     * <p>On Model 2+ consoles with TMSS, the BIOS ROM is mapped at 000000-003FFF on power-up
     * instead of the cartridge. The BIOS performs the "Produced by or under license from Sega
     * Enterprises Ltd." check by reading the cartridge header at 000100 and comparing it against
     * "SEGA".
     *
     * <p>The BIOS maps itself out by writing to A14101, which switches the 000000-3FFFFF region
     * back to the cartridge ROM.
     *
     * <p>Memory map with BIOS active: 000000-003FFF : BIOS ROM (16KB, mirrored if smaller)
     * 004000-3FFFFF : Cartridge ROM (pass-through)
     *
     * <p>After BIOS disables itself (write to A14101): 000000-3FFFFF : Cartridge ROM (normal
     * operation)
     */
    public void loadBios(byte[] data) {
        if (data == null || data.length == 0) {
            bios = null;
            biosEnabled = false;
            return;
        }
        // Copy the BIOS data
        bios = new byte[data.length];
        System.arraycopy(data, 0, bios, 0, data.length);
        // BIOS is active on power-up when TMSS is enabled
        biosEnabled = tmssEnabled;
    }

    public boolean hasBios() {
        return bios != null && bios.length > 0;
    }

    public boolean isBiosEnabled() {
        return biosEnabled;
    }

    /* ── Reset ── */

    @Override
    public void reset() {
        java.util.Arrays.fill(wram, (byte) 0);
        java.util.Arrays.fill(zram, (byte) 0);

        z80BankRegister = 0;
        z80BankShiftCount = 0;
        z80BusRequested = false;
        z80BusAcknowledged = false;
        z80Reset = true;
        z80ResetPending = true;

        dataReadLatch = 0;
        controlReadLatch = 0;
        hvReadLatch = 0;
        lastBusValue = 0;

        tmssUnlocked = !tmssEnabled;
        tmssWriteCount = 0;
        java.util.Arrays.fill(tmssBuffer, (byte) 0);

        sramMapperRegister = 0;

        // BIOS is re-enabled on reset if present and TMSS is active
        biosEnabled = tmssEnabled && bios != null && bios.length > 0;
    }

    /* ══════════════════════════════════════════════════════════════
    68K MEMORY MAP  –  BYTE ACCESS
    ══════════════════════════════════════════════════════════════ */

    @Override
    public int readByte(int address) {
        address &= 0x00FFFFFF;

        /* 000000-3FFFFF : BIOS / Cartridge ROM / SRAM */
        if (address < 0x400000) {
            // BIOS overlay: when active, BIOS ROM covers 000000-003FFF
            if (biosEnabled && bios != null && address < 0x4000) {
                int biosAddr = address % bios.length;
                return bios[biosAddr] & 0xFF;
            }
            if (tmssEnabled && !tmssUnlocked && !biosEnabled) {
                return 0xFF;
            }
            return cartridge.readByte(address);
        }

        /* 400000-7FFFFF : Unused / expansion */
        if (address < 0xA00000) {
            return lastBusValue & 0xFF;
        }

        /* A00000-A0FFFF : Z80 address space */
        if (address <= 0xA0FFFF) {
            if (isZ80BusGranted()) {
                return readZ80Area(address);
            }
            return lastBusValue & 0xFF;
        }

        /* A10000-A1001F : I/O registers */
        if (address >= 0xA10000 && address <= 0xA1001F) {
            return readIO(address);
        }

        /* A11100 : Z80 bus request */
        if ((address & 0xFFFFFE) == 0xA11100) {
            return (readBusAckRegister() >>> 8) & 0xFF;
        }

        /* A11200 : Z80 reset */
        if ((address & 0xFFFFFE) == 0xA11200) {
            return 0x00;
        }

        /* A130F0-A130FF : Cartridge mapper / SRAM control */
        if (address >= 0xA130F0 && address <= 0xA130FF) {
            if ((address & 1) != 0) {
                return sramMapperRegister & 0xFF;
            }
            return 0xFF;
        }

        /* A14000-A14003 : TMSS register (write-only) */
        if (tmssEnabled && address >= 0xA14000 && address <= 0xA14003) {
            return 0xFF;
        }

        /* A14100-A14101 : TMSS cartridge/BIOS mapping control (write-only) */
        if (tmssEnabled && (address & 0xFFFFFE) == 0xA14100) {
            return 0xFF;
        }

        /* C00000-DFFFFF : VDP */
        if (address >= 0xC00000 && address <= 0xDFFFFF) {
            return readVDPByte(address);
        }

        /* E00000-FFFFFF : 68K Work RAM (mirrored) */
        if (address >= 0xE00000) {
            return wram[address & 0xFFFF] & 0xFF;
        }

        return lastBusValue & 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0x00FFFFFF;
        value &= 0xFF;
        lastBusValue = value;

        /* E00000-FFFFFF : 68K Work RAM */
        if (address >= 0xE00000) {
            wram[address & 0xFFFF] = (byte) value;
            return value;
        }

        /* C00000-DFFFFF : VDP */
        if (address >= 0xC00000 && address <= 0xDFFFFF) {
            writeVDPByte(address, value);
            return value;
        }

        /* 000000-3FFFFF : Cartridge (SRAM writes possible, BIOS is read-only) */
        if (address < 0x400000) {
            // BIOS region is read-only; writes go to cartridge
            cartridge.writeByte(address, value);
            return value;
        }

        /* A00000-A0FFFF : Z80 memory space */
        if (address >= 0xA00000 && address <= 0xA0FFFF) {
            if (isZ80BusGranted()) {
                writeZ80Area(address, value);
            }
            return value;
        }

        /* A10000-A1001F : I/O registers */
        if (address >= 0xA10000 && address <= 0xA1001F) {
            writeIO(address, value);
            return value;
        }

        /* A11100 : Z80 bus request */
        if ((address & 0xFFFFFE) == 0xA11100) {
            if ((address & 1) == 0) {
                boolean wasRequested = z80BusRequested;
                z80BusRequested = (value & 0x01) != 0;
                if (z80BusRequested && !wasRequested) {
                    z80BusAcknowledged = true;
                } else if (!z80BusRequested) {
                    z80BusAcknowledged = false;
                }
            }
            return value;
        }

        /* A11200 : Z80 reset */
        if ((address & 0xFFFFFE) == 0xA11200) {
            if ((address & 1) == 0) {
                boolean wasReset = z80Reset;
                z80Reset = (value & 0x01) == 0;
                if (z80Reset && !wasReset) {
                    z80ResetPending = true;
                    z80BankRegister = 0;
                    z80BankShiftCount = 0;
                    if (ym != null) {
                        ym.reset();
                    }
                }
            }
            return value;
        }

        /* A130F0-A130FF : Cartridge mapper / SRAM enable */
        if (address >= 0xA130F0 && address <= 0xA130FF) {
            if (address == 0xA130F1) {
                sramMapperRegister = value;
                if (cartridge != null) {
                    cartridge.setSRAMEnabled((value & 0x01) != 0);
                    cartridge.setSRAMWriteProtect((value & 0x02) != 0);
                }
            }
            return value;
        }

        /* A14000-A14003 : TMSS "SEGA" register */
        if (tmssEnabled && address >= 0xA14000 && address <= 0xA14003) {
            writeTMSS(address, value);
            return value;
        }

        /* A14100-A14101 : TMSS cartridge/BIOS mapping control
         *
         * Writing to A14101 (odd byte):
         *   Bit 0 = 1 : Map cartridge ROM at 000000-3FFFFF (disable BIOS overlay)
         *   Bit 0 = 0 : Map BIOS ROM at 000000-003FFF (enable BIOS overlay)
         *
         * This is the mechanism the BIOS uses to hand off to the cartridge
         * after the TMSS check passes.
         */
        if (tmssEnabled && (address & 0xFFFFFE) == 0xA14100) {
            if ((address & 1) != 0) {
                // Odd address (A14101): bit 0 controls mapping
                if ((value & 0x01) != 0) {
                    // Cartridge mapped — disable BIOS overlay
                    biosEnabled = false;
                } else {
                    // BIOS mapped (if present)
                    biosEnabled = (bios != null && bios.length > 0);
                }
            }
            return value;
        }

        return value;
    }

    /* ══════════════════════════════════════════════════════════════
    68K MEMORY MAP  –  WORD ACCESS (16-bit)
    ══════════════════════════════════════════════════════════════ */

    public int readWord(int address) {
        address &= 0x00FFFFFE;

        /* VDP data/control/HV are natively 16-bit */
        if (address >= 0xC00000 && address <= 0xDFFFFF) {
            return readVDPWord(address);
        }

        /* Z80 bus request status */
        if ((address & 0xFFFFFE) == 0xA11100) {
            return readBusAckRegister();
        }

        /* A00000-A0FFFF : Z80 address space */
        if (address >= 0xA00000 && address <= 0xA0FFFF) {
            if (isZ80BusGranted()) {
                int value = readZ80Area(address);
                return (value << 8) | value;
            }
            return lastBusValue & 0xFF00;
        }

        /* Default: compose from two byte reads */
        int hi = readByte(address);
        int lo = readByte(address + 1);
        return (hi << 8) | lo;
    }

    public int writeWord(int address, int value) {
        address &= 0x00FFFFFE;
        value &= 0xFFFF;
        lastBusValue = value;

        /* VDP data/control are natively 16-bit */
        if (address >= 0xC00000 && address <= 0xDFFFFF) {
            writeVDPWord(address, value);
            return value;
        }

        /* A00000-A0FFFF : Z80 address space.
        68K word writes to the Z80 bus only place the high byte. */
        if (address >= 0xA00000 && address <= 0xA0FFFF) {
            if (isZ80BusGranted()) {
                writeZ80Area(address, (value >>> 8) & 0xFF);
            }
            return value;
        }

        /* Z80 bus request */
        if ((address & 0xFFFFFE) == 0xA11100) {
            boolean wasRequested = z80BusRequested;
            z80BusRequested = (value & 0x0100) != 0;
            if (z80BusRequested && !wasRequested) {
                z80BusAcknowledged = true;
            } else if (!z80BusRequested) {
                z80BusAcknowledged = false;
            }
            return value;
        }

        /* Z80 reset */
        if ((address & 0xFFFFFE) == 0xA11200) {
            boolean wasReset = z80Reset;
            z80Reset = (value & 0x0100) == 0;
            if (z80Reset && !wasReset) {
                z80ResetPending = true;
                z80BankRegister = 0;
                z80BankShiftCount = 0;
                if (ym != null) {
                    ym.reset();
                }
            }
            return value;
        }

        /* Default: split into two byte writes */
        writeByte(address, (value >>> 8) & 0xFF);
        writeByte(address + 1, value & 0xFF);
        return value;
    }

    public int readLong(int address) {
        int hi = readWord(address);
        int lo = readWord(address + 2);
        return (hi << 16) | lo;
    }

    public int writeLong(int address, int value) {
        writeWord(address, (value >>> 16) & 0xFFFF);
        writeWord(address + 2, value & 0xFFFF);
        return value;
    }

    /* ══════════════════════════════════════════════════════════════
    VDP ACCESS (from 68K side)
    ══════════════════════════════════════════════════════════════ */

    private int readVDPWord(int address) {
        int port = address & 0x1E;
        if (port < 0x04) {
            int val = vdp.readData();
            dataReadLatch = val;
            return val;
        }
        if (port < 0x08) {
            int val = vdp.readControl();
            controlReadLatch = val;
            return val;
        }
        if (port < 0x10) {
            int val = vdp.readHVCounter();
            hvReadLatch = val;
            return val;
        }
        return lastBusValue & 0xFFFF;
    }

    private void writeVDPWord(int address, int value) {
        int port = address & 0x1E;
        if (port < 0x04) {
            vdp.writeData(value);
            return;
        }
        if (port < 0x08) {
            vdp.writeControl(value);
            return;
        }
        if (port >= 0x10 && port < 0x18) {
            if (psg != null) {
                psg.writePort(0, value & 0xFF);
            }
            return;
        }
    }

    private int readVDPByte(int address) {
        int port = address & 0x1F;
        if (port < 0x04) {
            dataReadLatch = vdp.readData();
            return ((address & 1) == 0) ? ((dataReadLatch >>> 8) & 0xFF) : (dataReadLatch & 0xFF);
        }
        if (port < 0x08) {
            int value = vdp.readControl();
            return ((address & 1) == 0) ? ((value >>> 8) & 0xFF) : (value & 0xFF);
        }
        if (port < 0x10) {
            int value = vdp.readHVCounter();
            return ((address & 1) == 0) ? ((value >>> 8) & 0xFF) : (value & 0xFF);
        }
        return lastBusValue & 0xFF;
    }

    private void writeVDPByte(int address, int value) {
        int port = address & 0x1F;

        /* PSG: byte-wide device */
        if (port >= 0x11 && port < 0x18) {
            if (psg != null) {
                psg.writePort(0, value & 0xFF);
            }
            return;
        }

        /* HV counter: read-only */
        if (port >= 0x08 && port < 0x10) {
            return;
        }

        /* Data port (0x00-0x03) or Control port (0x04-0x07) */
        int target;
        if (port < 0x04) {
            target = 0;
        } else if (port < 0x08) {
            target = 1;
        } else {
            return;
        }

        // A byte write asserts one bus strobe, but the VDP duplicates its value
        // on both halves of the word. Even-address writes are not deferred.
        int word = (value & 0xFF) * 0x0101;
        if (target == 0) vdp.writeData(word);
        else vdp.writeControl(word);
    }

    /* ══════════════════════════════════════════════════════════════
    VDP DMA SOURCE READ
    ══════════════════════════════════════════════════════════════ */

    /**
     * Read a word from the 68K bus for VDP DMA transfers. DMA can read from BIOS, ROM, Work RAM,
     * and cartridge SRAM. DMA cannot access Z80 area, I/O, or VDP itself.
     */
    public int readWordForVDPDMA(int address) {
        address &= 0x00FFFFFE;
        if (address < 0x400000) {
            // BIOS overlay applies to DMA reads as well
            if (biosEnabled && bios != null && address < 0x4000) {
                int a = address % bios.length;
                int hi = bios[a] & 0xFF;
                int lo = (a + 1 < bios.length) ? (bios[a + 1] & 0xFF) : 0x00;
                return (hi << 8) | lo;
            }
            return cartridge.readWord(address);
        }
        if (address >= 0xE00000) {
            int a = address & 0xFFFF;
            int hi = wram[a] & 0xFF;
            int lo = wram[(a + 1) & 0xFFFF] & 0xFF;
            return (hi << 8) | lo;
        }
        return 0x0000;
    }

    /* ══════════════════════════════════════════════════════════════
    Z80 STATE
    ══════════════════════════════════════════════════════════════ */

    public boolean isZ80Running() {
        return !z80Reset && !z80BusAcknowledged;
    }

    public boolean isZ80InReset() {
        return z80Reset;
    }

    public boolean consumeZ80ResetPending() {
        boolean result = z80ResetPending;
        z80ResetPending = false;
        return result;
    }

    private boolean isZ80BusGranted() {
        return z80BusRequested && z80BusAcknowledged;
    }

    private int readBusAckRegister() {
        int busAckByte = isZ80BusGranted() ? 0x00 : 0x01;
        return ((busAckByte << 8) | busAckByte) | (lastBusValue & ~0x0101);
    }

    /* ══════════════════════════════════════════════════════════════
    Z80 MEMORY MAP (accessed from both 68K and Z80 sides)
    ══════════════════════════════════════════════════════════════ */

    private int readZ80Area(int address) {
        return readZ80Memory(address & 0xFFFF);
    }

    private void writeZ80Area(int address, int value) {
        writeZ80Memory(address & 0xFFFF, value);
    }

    /** Read from Z80 address space (0x0000-0xFFFF). */
    public int readZ80Memory(int address) {
        address &= 0xFFFF;

        if (address < 0x2000) {
            return zram[address] & 0xFF;
        }
        if (address < 0x4000) {
            return zram[address & 0x1FFF] & 0xFF;
        }
        if (address < 0x6000) {
            return ym != null ? ym.readPort(address & 0x03) : 0xFF;
        }
        if (address < 0x6100) {
            return 0xFF;
        }
        if (address < 0x7F00) {
            return 0xFF;
        }
        if (address < 0x8000) {
            return readVDPByte(0xC00000 | (address & 0x1F));
        }

        /* 8000-FFFF : 68K bank window */
        int m68kAddress = (z80BankRegister << 15) | (address & 0x7FFF);
        m68kAddress &= 0x00FFFFFF;

        if (m68kAddress >= 0xA00000 && m68kAddress <= 0xA0FFFF) {
            return 0xFF;
        }
        return readByte(m68kAddress);
    }

    /** Write to Z80 address space (0x0000-0xFFFF). */
    public void writeZ80Memory(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        if (address < 0x2000) {
            zram[address] = (byte) value;
            return;
        }
        if (address < 0x4000) {
            zram[address & 0x1FFF] = (byte) value;
            return;
        }
        if (address < 0x6000) {
            if (ym != null) {
                ym.writePort(address & 0x03, value);
            }
            return;
        }
        if (address < 0x6100) {
            z80BankRegister = (z80BankRegister >>> 1) | ((value & 0x01) << 8);
            z80BankShiftCount++;
            if (z80BankShiftCount >= 9) {
                z80BankShiftCount = 0;
            }
            return;
        }
        if (address < 0x7F00) {
            return;
        }
        if (address < 0x8000) {
            writeVDPByte(0xC00000 | (address & 0x1F), value);
            return;
        }

        /* 8000-FFFF : 68K bank window */
        int m68kAddress = (z80BankRegister << 15) | (address & 0x7FFF);
        m68kAddress &= 0x00FFFFFF;

        if (m68kAddress >= 0xA00000 && m68kAddress <= 0xA0FFFF) {
            return;
        }
        writeByte(m68kAddress, value);
    }

    /* ══════════════════════════════════════════════════════════════
    I/O REGISTERS  (A10000-A1001F)
    ══════════════════════════════════════════════════════════════ */

    private int readIO(int address) {
        int reg = address & 0x1F;

        switch (reg) {
            case 0x00:
            case 0x01:
                return versionRegister & 0xFF;

            case 0x02:
            case 0x03:
                return controller != null ? controller.readData(0) : 0x7F;
            case 0x04:
            case 0x05:
                return controller != null ? controller.readData(1) : 0x7F;
            case 0x06:
                return 0x00;
            case 0x07:
                return 0x7F;

            case 0x08:
            case 0x09:
                return controller != null ? controller.readControl(0) : 0x00;
            case 0x0A:
            case 0x0B:
                return controller != null ? controller.readControl(1) : 0x00;
            case 0x0C:
                return 0x00;
            case 0x0D:
                return controller != null ? controller.readControl(2) : 0x00;

            case 0x0E:
                return 0x00;
            case 0x0F:
                return 0xFF;
            case 0x10:
                return 0x00;
            case 0x11:
                return 0x00;
            case 0x12:
                return 0x00;
            case 0x13:
                return 0x00;
            case 0x14:
                return 0x00;
            case 0x15:
                return 0xFF;
            case 0x16:
                return 0x00;
            case 0x17:
                return 0x00;
            case 0x18:
                return 0x00;
            case 0x19:
                return 0x00;
            case 0x1A:
                return 0x00;
            case 0x1B:
                return 0xFF;
            case 0x1C:
                return 0x00;
            case 0x1D:
                return 0x00;
            case 0x1E:
                return 0x00;
            case 0x1F:
                return 0x00;

            default:
                return 0xFF;
        }
    }

    private void writeIO(int address, int value) {
        int reg = address & 0x1F;

        switch (reg) {
            case 0x02:
            case 0x03:
                if (controller != null) controller.writeData(0, value);
                break;
            case 0x04:
            case 0x05:
                if (controller != null) controller.writeData(1, value);
                break;
            case 0x07:
                if (controller != null) controller.writeData(2, value);
                break;
            case 0x08:
            case 0x09:
                if (controller != null) controller.writeControl(0, value);
                break;
            case 0x0A:
            case 0x0B:
                if (controller != null) controller.writeControl(1, value);
                break;
            case 0x0D:
                if (controller != null) controller.writeControl(2, value);
                break;
            default:
                break;
        }
    }

    /* ══════════════════════════════════════════════════════════════
    TMSS (Trademark Security System)
    ══════════════════════════════════════════════════════════════ */

    private void writeTMSS(int address, int value) {
        int offset = address - 0xA14000;
        if (offset >= 0 && offset < 4) {
            tmssBuffer[offset] = (byte) (value & 0xFF);
            tmssWriteCount++;

            if (tmssWriteCount >= 4) {
                if (tmssBuffer[0] == 'S'
                        && tmssBuffer[1] == 'E'
                        && tmssBuffer[2] == 'G'
                        && tmssBuffer[3] == 'A') {
                    tmssUnlocked = true;
                }
            }
        }
    }

    /* ══════════════════════════════════════════════════════════════
    DIRECT RAM ACCESS (for debugging / state save)
    ══════════════════════════════════════════════════════════════ */

    public byte[] getWorkRam() {
        return wram;
    }

    public byte[] getZ80Ram() {
        return zram;
    }

    public int getZ80BankRegister() {
        return z80BankRegister;
    }

    public byte[] getBios() {
        return bios;
    }
}
