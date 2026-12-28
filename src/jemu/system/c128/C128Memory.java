/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      C128/C128D memory map — standalone (does not extend C64Memory).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c128;

import java.util.Arrays;
import jemu.core.Util;
import jemu.core.device.memory.Memory;

/**
 * C128/C128D memory map — standalone (does not extend C64Memory).
 *
 * <p>Contains: - 128 KiB RAM (2 banks × 64 KiB) - C128 ROMs: BASIC 128 (32K), Editor (4K), Z80 BIOS
 * (4K), Kernal 128 (8K), Chargen (8K) - C64 ROMs: BASIC 64 (8K), Kernal 64 (8K), Chargen 64 (4K) -
 * MMU registers ($D500–$D50B, mirrored at $FF00–$FF04) - Page 0/1 relocation - Shared RAM
 * (bottom/top, configurable size) - C64 compatibility mode
 *
 * <p>MMU Configuration Register (CR, $D500 / $FF00): Bit 0: I/O / ROM select (0 = I/O visible at
 * $D000, 1 = ROM/RAM) Bit 1: BASIC ROM low (0 = ROM at $4000, 1 = RAM) Bits 2-3: BASIC ROM high (00
 * = ROM at $8000, 11 = RAM) Bits 4-5: Screen/Kernal (00 = ROM, 11 = RAM) Bits 6-7: RAM bank select
 * (00 = bank 0, 01 = bank 1)
 *
 * <p>Pre-configuration registers ($FF01–$FF04 / $D501–$D504): Writing to $FF01 loads CR from PCR-A
 * ($D501) Writing to $FF02 loads CR from PCR-B ($D502) Writing to $FF03 loads CR from PCR-C ($D503)
 * Writing to $FF04 loads CR from PCR-D ($D504) The VALUE written is ignored — the stored PCR gets
 * loaded into CR.
 *
 * <p>$D505 (Mode Config Register): Bit 0: CPU select (0 = Z80, 1 = 8502) Bit 6: C64 mode (1 = C64
 * compatibility mode) Bit 7: 40/80 column key sense (active low: 0 = 80 col pressed)
 *
 * <p>$D506 (RAM Config): Bits 0-1: shared RAM size (00=1K, 01=4K, 10=8K, 11=16K) Bit 2: share
 * bottom (1 = bottom of RAM is shared between banks) Bit 3: share top (1 = top of RAM is shared
 * between banks)
 *
 * <p>$D507/$D508: Zero-page relocation $D509/$D50A: Stack-page relocation $D50B: MMU version
 * (read-only, $20 for C128)
 */
public class C128Memory extends Memory {

    // ================================================================
    //  Constants
    // ================================================================
    public static final int RAM_BANK_SIZE = 0x10000;
    public static final int RAM_BANKS = 2;
    public static final int RAM_SIZE = RAM_BANK_SIZE * RAM_BANKS;

    // ================================================================
    //  RAM
    // ================================================================
    private final byte[] ram = new byte[RAM_SIZE];

    // ================================================================
    //  C128 ROM images
    // ================================================================
    /** BASIC 128: 32 KiB, mapped at $4000-$BFFF. */
    private final byte[] basic128 = new byte[0x8000];
    /** Editor ROM: 4 KiB, mapped at $C000-$CFFF. */
    private final byte[] editor128 = new byte[0x1000];
    /** Z80 BIOS: 4 KiB, overlaid at $0000-$0FFF when Z80 runs. */
    private final byte[] z80Bios = new byte[0x1000];
    /** Kernal 128: 8 KiB, mapped at $E000-$FFFF. */
    private final byte[] kernal128 = new byte[0x2000];
    /** Character generator: 8 KiB. */
    private final byte[] chargen128 = new byte[0x2000];

    // ================================================================
    //  C64 compatibility ROM images
    // ================================================================
    private final byte[] basic64 = new byte[0x2000];
    private final byte[] kernal64 = new byte[0x2000];
    private final byte[] chargen64 = new byte[0x1000];

    // ================================================================
    //  MMU registers  ($D500-$D50B)
    // ================================================================
    private final int[] mmu = new int[12];
    private int p0hLatch; // latch for $D508
    private int p1hLatch; // latch for $D50A
    private int bottomSharedLimit;
    private int topSharedBase;
    private boolean column80 = false;

    // ================================================================
    //  C64-mode ROM enable  (mimics $01 port banking)
    // ================================================================
    protected int currentROMEnable = 0x37;

    // ================================================================
    //  Constructor
    // ================================================================
    public C128Memory() {
        super("C128 Memory", RAM_SIZE);
        resetC128();
    }

    // ================================================================
    //  Reset
    // ================================================================
    public void resetC128() {
        Arrays.fill(ram, (byte) 0);
        Arrays.fill(mmu, 0);
        mmu[0] = 0x00; // CR: all ROM visible, bank 0, I/O enabled
        mmu[1] = 0x00; // PCR-A
        mmu[2] = 0x00; // PCR-B
        mmu[3] = 0x00; // PCR-C
        mmu[4] = 0x00; // PCR-D
        mmu[5] = 0x00; // Mode config: Z80 selected initially (bit 0 = 0)
        mmu[6] = 0x00; // RAM config reset value: no shared RAM
        mmu[7] = 0x00; // Zero-page pointer low
        mmu[8] = 0x00; // Zero-page pointer high (bank)
        mmu[9] = 0x01; // Stack-page pointer low
        mmu[10] = 0x00; // Stack-page pointer high (bank)
        mmu[11] = 0x20; // Version register (read-only)
        p0hLatch = 0;
        p1hLatch = 0;
        updateSharedRam();
        currentROMEnable = 0x37;
    }

    // ================================================================
    //  ROM loading
    // ================================================================

    /** Load the C128 BASIC ROM (32 KiB: low half + high half). */
    public void loadBasic128(byte[] lo, byte[] hi) {
        copy(lo, basic128, 0, 0x4000, 0x0000);
        copy(hi, basic128, 0, 0x4000, 0x4000);
    }

    /**
     * Load the C128 kernal image (up to 16 KiB).
     *
     * <p>Layout of a 16 KiB kernal image: $0000-$0FFF: Editor ROM $1000-$1FFF: Z80 BIOS
     * $2000-$3FFF: Kernal 128
     */
    public void loadKernal128(byte[] image) {
        if (image == null) return;
        if (image.length >= 0x4000) {
            copy(image, editor128, 0x0000, 0x1000, 0x0000);
            copy(image, z80Bios, 0x1000, 0x1000, 0x0000);
            copy(image, kernal128, 0x2000, 0x2000, 0x0000);
        } else if (image.length >= 0x2000) {
            copy(image, kernal128, image.length - 0x2000, 0x2000, 0x0000);
        }
    }

    /**
     * Load the character generator ROM (up to 8 KiB). Also copies the first 4 KiB into the
     * C64-compat chargen.
     */
    public void loadChargen128(byte[] data) {
        copy(data, chargen128, 0, Math.min(chargen128.length, data != null ? data.length : 0), 0);
        if (data != null) {
            copy(data, chargen64, 0, Math.min(chargen64.length, data.length), 0);
        }
    }

    /** Load the C64-compatibility ROMs. */
    public void loadC64Roms(byte[] basic, byte[] kernal, byte[] chargen) {
        copy(basic, basic64, 0, basic64.length, 0);
        copy(kernal, kernal64, 0, kernal64.length, 0);
        copy(chargen, chargen64, 0, chargen64.length, 0);
    }

    /** Safe array copy helper. */
    private void copy(byte[] src, byte[] dst, int srcOff, int length, int dstOff) {
        if (src == null || dst == null || length <= 0 || srcOff >= src.length) return;
        int count = Math.min(length, Math.min(src.length - srcOff, dst.length - dstOff));
        if (count > 0) System.arraycopy(src, srcOff, dst, dstOff, count);
    }

    // ================================================================
    //  Accessors
    // ================================================================

    /** RAM array used by VIC-II for character/bitmap fetches. */
    public byte[] getVicMemory() {
        return ram;
    }

    public byte[] getZ80Bios() {
        return z80Bios;
    }

    public int[] getMMURegisters() {
        return mmu;
    }

    public boolean isC64Mode() {
        return (mmu[5] & 0x40) != 0;
    }

    public boolean is8502Selected() {
        return (mmu[5] & 0x01) != 0;
    }

    public boolean isIOVisible() {
        return (mmu[0] & 0x01) == 0;
    }

    public int getCurrentBank() {
        return (mmu[0] >>> 6) & 1;
    }

    public void force8502Selected() {
        mmu[5] = (mmu[5] & 0xFE) | 0x01;
    }

    public void setColumn80(boolean v) {
        column80 = v;
    }

    public boolean isColumn80Selected() {
        return column80;
    }

    /** Expose the ROM-enable value for C128D's CPU port emulation. */
    public void setROMEnable(int value) {
        currentROMEnable = value;
    }

    /** Needed by C128D for PLA interaction. */
    public void setPLA(jemu.system.c64.C64DenisePLA pla) {
        // C128 does not use the C64 PLA for banking;
        // the MMU takes over. This method exists so C128D can
        // pass the PLA through without errors.
    }

    // ================================================================
    //  MMU register read
    // ================================================================

    public int readMMU(int address) {
        int reg = address & 0x0F;
        if (reg >= mmu.length) return 0xFF;
        switch (reg) {
            case 5:
                // Bit 7: 40/80 column key sense (active low → 0 = 80 col)
                // Bits 4-5: cartridge GAME/EXROM sense, high without carts.
                // VICE only exposes the low MCR nibble here; bit 6 (C64 mode)
                // is internal state and must not be read back by C128 software.
                return (mmu[5] & 0x0F) | (column80 ? 0x00 : 0x80) | 0x30;
            case 8:
            case 10:
                return mmu[reg] | 0xF0; // upper four bits read high
            case 11:
                return 0x20; // MMU version
            default:
                return mmu[reg] & 0xFF;
        }
    }

    public int readMMUMirror(int address) {
        int reg = address & 0x0F;
        return reg >= 0 && reg <= 4 ? mmu[reg] & 0xFF : readMMU(address);
    }

    public boolean isZ80ColorRamWindow(int address) {
        address &= 0xFFFF;
        return !isC64Mode() && (mmu[0] & 0x01) == 0 && address >= 0x1000 && address <= 0x13FF;
    }

    // ================================================================
    //  MMU register write
    // ================================================================

    public void writeMMU(int address, int value) {
        int reg = address & 0x0F;
        value &= 0xFF;

        if (reg >= 0x0B) return; // version register is read-only

        switch (reg) {
            case 0: // CR
                mmu[0] = value;
                break;
            case 1:
            case 2:
            case 3:
            case 4: // PCR-A … PCR-D
                mmu[reg] = value;
                break;
            case 5: // Mode config
                mmu[5] = value & 0x7F;
                break;
            case 6: // RAM config
                mmu[6] = value;
                updateSharedRam();
                break;
            case 7: // ZP pointer low
                mmu[7] = value;
                mmu[8] = p0hLatch & 0x01;
                break;
            case 8: // ZP pointer high (latched)
                p0hLatch = value;
                break;
            case 9: // Stack pointer low
                mmu[9] = value;
                mmu[10] = p1hLatch & 0x01;
                break;
            case 10: // Stack pointer high (latched)
                p1hLatch = value;
                break;
            default:
                mmu[reg] = value;
                break;
        }
    }

    // ================================================================
    //  Memory interface  (readByte / writeByte)
    //  These are the "default" entry points used when neither C128D
    //  nor the Z80 bus code intercepts the access.
    // ================================================================

    @Override
    public int readByte(int address) {
        address &= 0xFFFF;
        if (isC64Mode()) return readC64Byte(address);
        return readC128Byte(address);
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;
        if (isC64Mode()) {
            writePhysical(getCurrentBank(), address, value);
        } else {
            writeC128Byte(address, value);
        }
        return value;
    }

    // ================================================================
    //  C128 native-mode read
    // ================================================================

    public int readC128Byte(int address) {
        address &= 0xFFFF;

        // $FF00-$FF04: MMU mirrors — always accessible, raw register readback.
        if (address >= 0xFF00 && address <= 0xFF04) return readMMUMirror(address);

        // Pages 0 and 1 are relocatable
        if (address < 0x0200) return ram[physicalPage01(address)] & 0xFF;

        int bank = getCurrentBank();

        // $0200-$3FFF: always RAM
        if (address < 0x4000) return readPhysical(bank, address);

        // $4000-$7FFF: BASIC low or RAM
        if (address < 0x8000) {
            if ((mmu[0] & 0x02) == 0) return basic128[address - 0x4000] & 0xFF;
            return readPhysical(bank, address);
        }

        // $8000-$BFFF: BASIC high or RAM
        if (address < 0xC000) {
            switch ((mmu[0] >>> 2) & 3) {
                case 0:
                    return basic128[address - 0x4000] & 0xFF;
                case 1:
                    return 0xFF; // internal function ROM (n/a)
                case 2:
                    return 0xFF; // external function ROM (n/a)
                default:
                    return readPhysical(bank, address);
            }
        }

        // $C000-$CFFF: editor ROM or RAM
        if (address < 0xD000) return readHighRegion(bank, address);

        // $D000-$DFFF: I/O or chargen or RAM
        if (address < 0xE000) {
            if (isIOVisible()) {
                // MMU registers handled here; all other I/O is intercepted
                // by C128D before we get here.
                if (address >= 0xD500 && address < 0xD600) return readMMU(address);
                return 0xFF;
            }
            return readD000NonIO(bank, address);
        }

        // $E000-$FFFF: kernal ROM or RAM
        return readHighRegion(bank, address);
    }

    // ================================================================
    //  C128 native-mode write
    // ================================================================

    public void writeC128Byte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        // $FF00-$FF04: MMU mirrors
        if (address >= 0xFF00 && address <= 0xFF04) {
            handleFF00Write(address, value);
            return;
        }

        // Pages 0 and 1 are relocatable
        if (address < 0x0200) {
            ram[physicalPage01(address)] = (byte) value;
            return;
        }

        // $D000-$DFFF when I/O is visible
        if (address >= 0xD000 && address < 0xE000 && isIOVisible()) {
            if (address >= 0xD500 && address < 0xD600) {
                writeMMU(address, value);
                return;
            }
            // Other I/O writes handled by C128D; also write through to RAM
            writePhysical(getCurrentBank(), address, value);
            return;
        }

        // All other writes go to RAM in the current bank
        writePhysical(getCurrentBank(), address, value);
    }

    /**
     * Handle writes to the MMU mirror at $FF00-$FF04.
     *
     * <p>$FF00: write value directly into CR (register 0) $FF01-$FF04: load CR from PCR-A…D —
     * written value is IGNORED
     */
    private void handleFF00Write(int address, int value) {
        int reg = address & 0x0F;
        if (reg == 0) {
            writeMMU(0, value);
        } else if (reg >= 1 && reg <= 4) {
            writeMMU(0, mmu[reg]);
        }
    }

    // ================================================================
    //  Z80 memory access
    // ================================================================

    /**
     * Z80 memory read. $0000-$0FFF: Z80 BIOS ROM overlay (when Z80 is active). $D000-$DFFF: I/O
     * space (MMU at $D500). Everything else: same as 8502 C128 map.
     */
    public int readZ80Byte(int address) {
        address &= 0xFFFF;

        // Z80 BIOS ROM overlay. VICE only exposes this overlay for the
        // low-bank C128 Z80 configs; other RAM-bank configs must see RAM.
        if (address < 0x1000 && isZ80BiosOverlayVisible()) {
            return z80Bios[address] & 0xFF;
        }

        // Z80 MREQ accesses are not 8502-style I/O accesses. The Z80 reaches
        // VIC/SID/CIA/MMU through IN/OUT; memory $D000-$DFFF is the C128
        // high/shared-RAM view (VICE: z80mem_chargen_rom_area_*).
        if (address >= 0xD000 && address < 0xE000) {
            return readZ80D000NonIO(address);
        }

        return readC128Byte(address);
    }

    /** Z80 memory write. */
    public void writeZ80Byte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        // MMU mirrors at $FF00-$FF04
        if (address >= 0xFF00 && address <= 0xFF04) {
            handleFF00Write(address, value);
            return;
        }

        // When the Z80 BIOS is visible at $0000-$0FFF, writes do not modify
        // the ROM overlay. The C128 maps them to the RAM shadow at $D000-$DFFF
        // (VICE: z80_io_ram_bank0_store); CP/M's bootstrap relies on this.
        if (address < 0x1000 && isZ80BiosOverlayVisible()) {
            writeTopShared(0xD000 | address, value);
            return;
        }

        if (address >= 0xD000 && address < 0xE000) {
            writeZ80D000NonIO(address, value);
            return;
        }

        // Pages 0 and 1
        if (address < 0x0200) {
            ram[physicalPage01(address)] = (byte) value;
            return;
        }

        writePhysical(getCurrentBank(), address, value);
    }

    private boolean isZ80BiosOverlayVisible() {
        return !is8502Selected() && (mmu[0] & 0xC0) == 0;
    }

    private int readZ80D000NonIO(int address) {
        switch ((mmu[0] >>> 4) & 3) {
            case 1:
            case 2:
                return 0xFF; // internal/external function ROM not emulated
            case 0:
            case 3:
            default:
                return readTopShared(address);
        }
    }

    private void writeZ80D000NonIO(int address, int value) {
        switch ((mmu[0] >>> 2) & 3) {
            case 1:
            case 2:
                // Function ROM writes are ignored until function ROMs exist.
                return;
            case 0:
            case 3:
            default:
                writeTopShared(address, value);
        }
    }

    int readZ80IoRamBank0(int address) {
        address &= 0x0FFF;
        if ((mmu[0] & 0x40) != 0) {
            return readZ80Byte(address);
        }
        return readTopShared(0xD000 | address);
    }

    void writeZ80IoRamBank0(int address, int value) {
        address &= 0x0FFF;
        value &= 0xFF;
        if ((mmu[0] & 0x40) != 0) {
            writeZ80Byte(address, value);
            return;
        }
        writeTopShared(0xD000 | address, value);
    }

    // ================================================================
    //  ROM region helpers  ($C000-$FFFF)
    // ================================================================

    /** Read from $C000-$CFFF or $E000-$FFFF depending on MMU bits 4-5. */
    private int readHighRegion(int bank, int address) {
        switch ((mmu[0] >>> 4) & 3) {
            case 0:
                if (address < 0xD000) return editor128[address - 0xC000] & 0xFF;
                return kernal128[address & 0x1FFF] & 0xFF;
            case 1:
                return 0xFF; // internal function ROM (n/a)
            case 2:
                return 0xFF; // external function ROM (n/a)
            default:
                return readPhysical(bank, address);
        }
    }

    /** Read from $D000-$DFFF when I/O is NOT visible (chargen or RAM). */
    private int readD000NonIO(int bank, int address) {
        switch ((mmu[0] >>> 4) & 3) {
            case 0:
                return chargen128[address & 0x1FFF] & 0xFF;
            case 1:
                return 0xFF;
            case 2:
                return 0xFF;
            default:
                return readPhysical(bank, address);
        }
    }

    // ================================================================
    //  C64 compatibility mode
    // ================================================================

    private int readC64Byte(int address) {
        // BASIC ROM at $A000-$BFFF
        if (address >= 0xA000 && address < 0xC000 && (currentROMEnable & 0x03) == 0x03) {
            return basic64[address & 0x1FFF] & 0xFF;
        }
        // Character ROM at $D000-$DFFF
        if (address >= 0xD000 && address < 0xE000 && (currentROMEnable & 0x03) != 0) {
            if ((currentROMEnable & 0x04) == 0) {
                return chargen64[address & 0x0FFF] & 0xFF;
            }
            return 0xFF;
        }
        // Kernal ROM at $E000-$FFFF
        if (address >= 0xE000 && (currentROMEnable & 0x02) != 0) {
            return kernal64[address & 0x1FFF] & 0xFF;
        }
        return readPhysical(getCurrentBank(), address);
    }

    // ================================================================
    //  Page 0/1 relocation
    // ================================================================

    private int physicalPage01(int address) {
        int page = address >>> 8;
        if (page == 0) {
            int bank = mmu[8] & 0x01;
            int mapped = ((mmu[7] & 0xFF) << 8) | (address & 0xFF);
            return physicalIndexRaw(bank, mapped);
        }
        // page == 1
        int bank = mmu[10] & 0x01;
        int mapped = ((mmu[9] & 0xFF) << 8) | (address & 0xFF);
        return physicalIndexRaw(bank, mapped);
    }

    // ================================================================
    //  Physical RAM with shared-RAM logic
    // ================================================================

    private int readPhysical(int bank, int address) {
        return ram[physicalIndex(bank, address)] & 0xFF;
    }

    private void writePhysical(int bank, int address, int value) {
        ram[physicalIndex(bank, address)] = (byte) value;
    }

    private int readTopShared(int address) {
        return ram[physicalIndex(getCurrentBank(), address)] & 0xFF;
    }

    private void writeTopShared(int address, int value) {
        ram[physicalIndex(getCurrentBank(), address)] = (byte) value;
    }

    /**
     * Convert (bank, address) to an index into the flat 128 KiB RAM array, taking shared-RAM
     * regions into account.
     */
    private int physicalIndex(int bank, int address) {
        address &= 0xFFFF;
        int translated = translateRelocatedPage(bank, address);
        if (translated >= 0) {
            return translated;
        }
        return physicalIndexRaw(bank, address);
    }

    private int physicalIndexRaw(int bank, int address) {
        address &= 0xFFFF;
        if ((bottomSharedLimit > 0 && address < bottomSharedLimit)
                || (topSharedBase < 0x10000 && address >= topSharedBase)) {
            bank = 0; // shared regions always map to bank 0
        }
        return ((bank & 1) << 16) | address;
    }

    private int translateRelocatedPage(int bank, int address) {
        int page = (address >>> 8) & 0xFF;
        int pos = address & 0xFF;
        int currentBank = getCurrentBank();

        int page0 = mmu[7] & 0xFF;
        int page0Bank = mmu[8] & 0x01;
        int page1 = mmu[9] & 0xFF;
        int page1Bank = mmu[10] & 0x01;

        // VICE mirrors the page relocation in both directions when the target
        // page is visible RAM. Without this, CP/M shadows and native C128 code
        // can write to a relocated page through one alias and read stale data
        // through the other.
        if (page == page1 && isValidRamPage(page1, page1Bank, currentBank)) {
            return physicalIndexRaw(page1Bank, 0x0100 | pos);
        }
        if (page == page0 && isValidRamPage(page0, page0Bank, currentBank)) {
            return physicalIndexRaw(page0Bank, pos);
        }
        return -1;
    }

    private boolean isValidRamPage(int page, int bank, int currentBank) {
        page &= 0xFF;
        bank &= 1;
        currentBank &= 1;
        if (bank != currentBank) return false;
        if (page <= 0x3F) return true;
        if (page <= 0x7F) return (mmu[0] & 0x02) != 0;
        if (page <= 0xBF) return (mmu[0] & 0x0C) == 0x0C;
        if ((page >= 0xC0 && page <= 0xCF) || (page >= 0xE0 && page <= 0xFE)) {
            return (mmu[0] & 0x30) == 0x30;
        }
        if (page >= 0xD0 && page <= 0xDF) {
            return (mmu[0] & 0x01) != 0 && (mmu[0] & 0x30) == 0x30;
        }
        return false;
    }

    private void updateSharedRam() {
        int sizeCode = mmu[6] & 0x03;
        int size;
        switch (sizeCode) {
            case 0:
                size = 0x0400;
                break; // 1 KiB
            case 1:
                size = 0x1000;
                break; // 4 KiB
            case 2:
                size = 0x2000;
                break; // 8 KiB
            case 3:
                size = 0x4000;
                break; // 16 KiB
            default:
                size = 0x0400;
                break;
        }
        bottomSharedLimit = (mmu[6] & 0x04) != 0 ? size : 0;
        topSharedBase = (mmu[6] & 0x08) != 0 ? 0x10000 - size : 0x10000;
    }

    // ================================================================
    //  Memory base-class overrides
    // ================================================================

    public byte[] getMemory() {
        return ram;
    }

    /**
     * Direct RAM read (no banking, no ROM overlay). Used by VIC-II and other components that access
     * the flat RAM array.
     */
    public int readRAM(int address) {
        return ram[address & (RAM_SIZE - 1)] & 0xFF;
    }

    /** Direct RAM write (no banking, no ROM overlay). */
    public void writeRAM(int address, int value) {
        ram[address & (RAM_SIZE - 1)] = (byte) value;
    }

    /** Clear all RAM to zero. */
    public void clearRAM() {
        Arrays.fill(ram, (byte) 0);
    }

    // ================================================================
    //  Debug / info
    // ================================================================

    public String getMemoryConfigInfo() {
        StringBuilder sb = new StringBuilder();
        sb.append("MMU CR: $").append(String.format("%02X", mmu[0])).append("\n");
        sb.append("Mode:   $").append(String.format("%02X", mmu[5]));
        sb.append(isC64Mode() ? " [C64]" : " [C128]");
        sb.append(is8502Selected() ? " [8502]" : " [Z80]");
        sb.append("\n");
        sb.append("Bank:   ").append(getCurrentBank()).append("\n");
        sb.append("I/O:    ").append(isIOVisible() ? "visible" : "hidden").append("\n");
        sb.append("Shared: bottom=")
                .append(bottomSharedLimit)
                .append(" top=$")
                .append(String.format("%04X", topSharedBase))
                .append("\n");
        sb.append("ZP→$")
                .append(String.format("%02X", mmu[7]))
                .append(String.format("%02X", mmu[8] & 1))
                .append("xx");
        sb.append("  SP→$")
                .append(String.format("%02X", mmu[9]))
                .append(String.format("%02X", mmu[10] & 1))
                .append("xx");
        sb.append("\n");
        return sb.toString();
    }
}
