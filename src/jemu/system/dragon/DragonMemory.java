/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Dragon 32/64 memory wrapper.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.dragon;

import java.util.Arrays;
import jemu.system.coco.Coco;
import jemu.system.coco.CocoMemory;

/**
 * Dragon 32/64 memory wrapper.
 *
 * <p>Dragon 32 starts in the same 32 KiB RAM / 16 KiB BASIC-ROM arrangement as a CoCo 1/2. Dragon
 * 64 starts in that compatible 32 KiB mode and can switch the upper 32 KiB of RAM into the address
 * space through PIA1 PB2 and SAM. The common CoCo memory device already implements the PIA, SAM,
 * cartridge and interrupt address decoding; this class supplies the Dragon ROM-bank and 64 KiB mode
 * differences.
 */
public class DragonMemory extends CocoMemory {

    private final boolean dragon64;
    private boolean ram64Mode;
    private boolean rom32kSelected = true;

    // Dragon 64 SY6551 ACIA at $FF04-$FF07.  BASIC only needs a stable
    // idle transmitter/status interface during startup; serial I/O can be
    // extended later without aliasing these registers onto PIA0.
    private int aciaData;
    private int aciaCommand;
    private int aciaControl;

    public DragonMemory(Coco machine, boolean dragon64) {
        super(machine, MODEL_1);
        this.dragon64 = dragon64;
        if (dragon64) {
            // Dragon 64 has two 32 KiB RAM banks and a selectable pair of
            // 16 KiB BASIC ROM banks.  The normal boot configuration still
            // exposes only the lower 32 KiB RAM bank.
            ram = new byte[0x10000];
            rom = new byte[0x8000];
        }
    }

    public boolean isDragon64() {
        return dragon64;
    }

    public boolean is64KMode() {
        return ram64Mode;
    }

    /** Install a Dragon ROM image without requiring a ROM resource in JEMU. */
    public void setDragonRom(byte[] data) {
        if (data == null || data.length == 0) return;
        Arrays.fill(rom, (byte) 0xFF);
        System.arraycopy(data, 0, rom, 0, Math.min(data.length, rom.length));
    }

    /** PIA1 PB2: high in normal 32K mode, low in Dragon 64K mode. */
    public void setRomSelect(int data, int ddr) {
        if (!dragon64) return;
        boolean normal32k = (ddr & 0x04) == 0 || (data & 0x04) != 0;
        rom32kSelected = normal32k;
        ram64Mode = !normal32k;
    }

    @Override
    public void reset() {
        super.reset();
        ram64Mode = false;
        rom32kSelected = true;
        aciaData = 0;
        aciaCommand = 0;
        aciaControl = 0;
    }

    private int aciaRead(int offset) {
        switch (offset & 3) {
            case 0:
                return aciaData & 0xFF;
            case 1:
                // 6551 status: TDRE set, no received byte, no modem event.
                return 0x10;
            case 2:
                return aciaCommand & 0xFF;
            default:
                return aciaControl & 0xFF;
        }
    }

    private void aciaWrite(int offset, int value) {
        switch (offset & 3) {
            case 0:
                aciaData = value & 0xFF;
                break;
            case 2:
                aciaCommand = value & 0xFF;
                break;
            case 3:
                aciaControl = value & 0xFF;
                break;
            default:
                // Status is read-only on the 6551.
                break;
        }
    }

    @Override
    protected void samBitWrite(int offset) {
        super.samBitWrite(offset);
        // SAM bit 15 is the Dragon 64 map-type bit.  Keeping the state in
        // SAM is enough for software that changes the mapping after entering
        // 64K mode; the RAM accesses below use the current value directly.
    }

    private int lowerRamBank() {
        // Dragon 64 SAM page #1 is represented by bit 10 in the common SAM
        // state (FF D4/FF D5).  It selects which 32K half is visible at 0000.
        return (sam & (1 << 10)) != 0 ? 0x8000 : 0;
    }

    private boolean upperRamMapped() {
        // Dragon 64 SAM map type is bit 15 (FF DE/FF DF).  In 64K mode the
        // upper RAM bank is normally mapped across 8000-FEFF.
        return ram64Mode && (sam & (1 << 15)) != 0;
    }

    @Override
    public int readByte(int address) {
        address &= 0xFFFF;
        if (dragon64 && address >= 0xFF04 && address < 0xFF08) {
            return aciaRead(address - 0xFF04);
        }
        if (!dragon64 || !ram64Mode) {
            if (dragon64 && address >= 0x8000 && address < 0xC000) {
                int bank = rom32kSelected ? 0 : 0x4000;
                return rom[(bank + address - 0x8000) & (rom.length - 1)] & 0xFF;
            }
            if (dragon64 && address >= 0xFFE0) {
                int bank = rom32kSelected ? 0 : 0x4000;
                return rom[(bank + 0x3FE0 + address - 0xFFE0) & (rom.length - 1)] & 0xFF;
            }
            return super.readByte(address);
        }

        // In 64K mode the selected Dragon-64 ROM supplies the vector block
        // above the I/O page.  The 64K bootstrap checks the magic word "64"
        // at $FFF0 immediately after selecting ROM bank 1.  The vector block
        // remains ROM-backed even after SAM maps RAM at $8000-$FEFF.
        if (address >= 0xFFE0) {
            int bank = rom32kSelected ? 0 : 0x4000;
            return rom[(bank + 0x3FE0 + address - 0xFFE0) & (rom.length - 1)] & 0xFF;
        }

        // I/O and SAM remain memory-mapped devices in 64K mode.
        if (address >= 0xFF00) return super.readByte(address);
        if (address < 0x8000) {
            return ram[(lowerRamBank() + address) & 0xFFFF] & 0xFF;
        }
        if (upperRamMapped()) {
            return ram[address] & 0xFF;
        }
        if (address < 0xC000) {
            int bank = rom32kSelected ? 0 : 0x4000;
            return rom[(bank + address - 0x8000) & (rom.length - 1)] & 0xFF;
        }
        return super.readByte(address);
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;
        if (dragon64 && address >= 0xFF04 && address < 0xFF08) {
            aciaWrite(address - 0xFF04, value);
            return value;
        }
        if (!dragon64 || !ram64Mode) return super.writeByte(address, value);
        if (address >= 0xFF00) return super.writeByte(address, value);
        if (address < 0x8000) {
            ram[(lowerRamBank() + address) & 0xFFFF] = (byte) value;
        } else if (upperRamMapped()) {
            ram[address] = (byte) value;
        }
        return value;
    }

    @Override
    public int readVideoByte(int address) {
        if (dragon64 && ram64Mode && address < 0xFF00) {
            return readByte(address);
        }
        return super.readVideoByte(address);
    }
}
