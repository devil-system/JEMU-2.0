/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Apple IIGS Memory Management.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iigs;

import jemu.core.cpu.W65C816;
import jemu.core.device.memory.*;

/** Apple IIGS Memory Management. */
public class AppleIIGSMemory extends DynamicMemory {

    protected static final int KB = 1024;

    protected static final int FAST_RAM_SIZE = 1024 * KB;
    protected static final int SLOW_RAM_SIZE = 128 * KB;
    protected static final int ROM_MAX_SIZE = 256 * KB;
    protected static final int DOC_RAM_SIZE = 64 * KB;

    protected byte[] fastRAM;
    protected byte[] slowRAM;
    protected byte[] rom;
    protected byte[] docRAM;

    // Slot ROMs: 8 slots × 256 bytes each (plus expansion space)
    protected byte[][] slotROM; // $Cn00-$CnFF für Slots 1-7
    protected byte[] expansionROM; // $C800-$CFFF
    protected int slotROMMask = 0;
    protected int activeSlot = 0; // Welcher Slot hat $C800 Zugriff

    protected int romSize = 0;
    protected int romVersion = 0;
    protected int romStartBank = 0xFC;

    protected W65C816 cpu;

    // Soft switches
    protected boolean lcRAMRead = false;
    protected boolean lcRAMWrite = true;
    protected boolean lcBank2 = true;
    protected boolean lcPreWrite = false;

    protected boolean altZP = false;
    protected boolean auxRead = false;
    protected boolean auxWrite = false;
    protected boolean store80 = false;

    protected boolean page2 = false;
    protected boolean hires = false;
    protected boolean col80 = false;
    protected boolean altCharSet = false;

    protected boolean slotCXROM = true; // true = internal ROM, false = slot ROM
    protected boolean slotC3ROM = false; // true = internal ROM for slot 3
    protected boolean slotC8ROM = false; // Expansion ROM aktiv

    protected int shadowReg = 0;
    protected int stateReg = 0x0d;

    public AppleIIGSMemory() {
        super("Apple IIGS Memory", 0x1000000, 1);

        fastRAM = new byte[FAST_RAM_SIZE];
        slowRAM = new byte[SLOW_RAM_SIZE];
        rom = new byte[ROM_MAX_SIZE];
        docRAM = new byte[DOC_RAM_SIZE];

        // 8 Slots, je 256 Bytes
        slotROM = new byte[8][256];
        expansionROM = new byte[2048]; // $C800-$CFFF

        // Standard-Werte für Slot-ROMs setzen (keine Karte = $FF)
        for (int slot = 0; slot < 8; slot++) {
            for (int i = 0; i < 256; i++) {
                slotROM[slot][i] = (byte) 0xFF;
            }
        }
    }

    public void setCPU(W65C816 cpu) {
        this.cpu = cpu;
    }

    @Override
    public void reset() {
        lcRAMRead = false;
        lcRAMWrite = true;
        lcBank2 = true;
        lcPreWrite = false;

        altZP = false;
        auxRead = false;
        auxWrite = false;
        store80 = false;

        page2 = false;
        hires = false;
        col80 = false;
        altCharSet = false;

        slotCXROM = true;
        slotC3ROM = false;
        slotC8ROM = false;
        activeSlot = 0;
        slotROMMask = 0;

        shadowReg = 0;
        stateReg = 0x0d;
    }

    /** Power-on reset: remove the firmware's warm-start vectors and signatures. */
    public void clearRAM() {
        java.util.Arrays.fill(fastRAM, (byte) 0);
        java.util.Arrays.fill(slowRAM, (byte) 0);
        java.util.Arrays.fill(docRAM, (byte) 0);
    }

    /** Lädt ein Slot-ROM (256 Bytes für $Cn00-$CnFF) */
    public void loadSlotROM(int slot, byte[] data) {
        if (slot < 1 || slot > 7 || data == null) {
            System.err.println("Invalid slot ROM load: slot=" + slot);
            return;
        }

        int len = Math.min(data.length, 256);
        System.arraycopy(data, 0, slotROM[slot], 0, len);

        System.out.println("Loaded ROM for slot " + slot + " (" + len + " bytes)");

        // Debug: Zeige Signatur-Bytes
        if (slot == 6) {
            System.out.println("  Disk II ROM signature bytes:");
            System.out.println("    $Cn01: $" + Integer.toHexString(slotROM[slot][0x01] & 0xFF));
            System.out.println("    $Cn03: $" + Integer.toHexString(slotROM[slot][0x03] & 0xFF));
            System.out.println("    $Cn05: $" + Integer.toHexString(slotROM[slot][0x05] & 0xFF));
            System.out.println("    $CnFB: $" + Integer.toHexString(slotROM[slot][0xFB] & 0xFF));
            System.out.println("    $CnFF: $" + Integer.toHexString(slotROM[slot][0xFF] & 0xFF));
        }
    }

    /** Liest aus dem Slot-ROM Bereich ($C100-$CFFF) */
    public int readSlotROM(int address) {
        address &= 0x0FFF;

        // $C100-$C7FF: Slot-spezifische ROMs
        if (address < 0x800) {
            int slot = (address >> 8) & 0x07;
            int offset = address & 0xFF;

            // Slot 0 existiert nicht wirklich
            if (slot == 0) {
                return 0x00;
            }

            // SLOTCXROM: Wenn true, internes ROM statt Slot-ROM
            if (slotCXROM || (slotROMMask & (1 << slot)) == 0) {
                // Internes ROM aus dem IIGS ROM
                return readInternalSlotROM(address);
            }

            // Slot 3 hat spezielle Behandlung
            if (slot == 3 && !slotC3ROM) {
                return readInternalSlotROM(address);
            }

            // Zugriff auf Slot-ROM aktiviert $C800 Expansion ROM für diesen Slot
            if (slot != 0) {
                activeSlot = slot;
            }

            return slotROM[slot][offset] & 0xFF;
        }

        // $C800-$CFFF: Expansion ROM
        if (address >= 0x800) {
            // $CFFF deaktiviert Expansion ROM
            if (address == 0xFFF) {
                slotC8ROM = false;
                activeSlot = 0;
                return 0x00;
            }

            // Internes ROM oder Expansion ROM?
            if (slotCXROM || activeSlot == 0) {
                return readInternalSlotROM(address);
            }

            // Für Disk II: Das ROM ist nur 256 Bytes, $C800 ist gespiegelt
            if (activeSlot == 6) {
                // Disk II hat kein $C800 ROM
                return readInternalSlotROM(address);
            }

            return expansionROM[address - 0x800] & 0xFF;
        }

        return 0x00;
    }

    /** Liest internes Slot-ROM aus dem IIGS ROM */
    protected int readInternalSlotROM(int address) {
        // Das interne Slot-ROM ist im IIGS ROM bei $FFC100-$FFCFFF
        // oder anders gemappt je nach ROM-Version
        int romAddr = 0xC000 + (address & 0x0FFF);

        // ROM Bank bestimmen
        int romBank = 0xFF;
        int fullAddr = ((romBank - romStartBank) * 0x10000) + romAddr;

        if (fullAddr >= 0 && fullAddr < romSize) {
            return rom[fullAddr] & 0xFF;
        }

        return 0x00;
    }

    // ... Rest der Klasse bleibt gleich ...

    public boolean decodesIO(int bank) {
        return bank == 0xe0
                || bank == 0xe1
                || ((bank == 0 || bank == 1) && (shadowReg & 0x40) == 0);
    }

    private int ramBank(int bank, int offset, boolean write) {
        if ((bank & 1) != 0) return 1;
        if (offset < 0x200 || offset >= 0xd000) return altZP ? 1 : 0;
        if (offset < 0xc000) {
            if (store80
                    && ((offset >= 0x400 && offset < 0x800)
                            || (hires && offset >= 0x2000 && offset < 0x4000)))
                return page2 ? 1 : 0;
            return (write ? auxWrite : auxRead) ? 1 : 0;
        }
        return 0;
    }

    @Override
    public int readByte(int address) {
        address &= 0xffffff;
        int bank = address >>> 16, offset = address & 65535;
        if (bank >= romStartBank) return readROMAt(bank, offset);
        if (bank == 0 || bank == 1 || bank == 0xe0 || bank == 0xe1) {
            boolean slow = bank >= 0xe0, banked = slow || (shadowReg & 0x40) == 0;
            int physicalBank = banked ? ramBank(bank, offset, false) : (bank & 1);
            if (offset >= 0xd000 && banked) {
                if (!slow && !lcRAMRead) return readROMAt(0xff, offset);
                if (offset < 0xe000 && !lcBank2) offset -= 0x1000;
            }
            return (slow ? slowRAM : fastRAM)[(physicalBank << 16) | offset] & 255;
        }
        if (bank >= 2 && bank < 0x80 && address < FAST_RAM_SIZE) return fastRAM[address] & 255;
        return 0xff;
    }

    protected int readLCRAM(int bank, int offset) {
        int lcAddr;
        if (offset >= 0xE000) {
            lcAddr = (bank * 0x10000) + offset;
        } else {
            if (lcBank2) {
                lcAddr = (bank * 0x10000) + offset;
            } else {
                lcAddr = (bank * 0x10000) + (offset - 0x1000);
            }
        }
        if (lcAddr >= 0 && lcAddr < FAST_RAM_SIZE) {
            return fastRAM[lcAddr] & 0xFF;
        }
        return 0x00;
    }

    protected int readROMAt(int bank, int offset) {
        int romBank = bank - romStartBank;
        if (romBank < 0) romBank = 0;
        int romAddr = (romBank * 0x10000) + offset;
        if (romAddr >= 0 && romAddr < romSize) {
            return rom[romAddr] & 0xFF;
        }
        return 0x00;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xffffff;
        value &= 255;
        int bank = address >>> 16, offset = address & 65535;
        if (bank >= romStartBank) return value;
        if (bank == 0 || bank == 1 || bank == 0xe0 || bank == 0xe1) {
            boolean slow = bank >= 0xe0, banked = slow || (shadowReg & 0x40) == 0;
            int physicalBank = banked ? ramBank(bank, offset, true) : (bank & 1);
            if (offset >= 0xd000 && banked) {
                if (!slow && !lcRAMWrite) return value;
                if (offset < 0xe000 && !lcBank2) offset -= 0x1000;
            }
            (slow ? slowRAM : fastRAM)[(physicalBank << 16) | offset] = (byte) value;
            if (!slow) shadowWrite(physicalBank, offset, value);
            return value;
        }
        if (bank >= 2 && bank < 0x80 && address < FAST_RAM_SIZE) fastRAM[address] = (byte) value;
        return value;
    }

    protected void writeLCRAM(int bank, int offset, int value) {
        int lcAddr;
        if (offset >= 0xE000) {
            lcAddr = (bank * 0x10000) + offset;
        } else {
            if (lcBank2) {
                lcAddr = (bank * 0x10000) + offset;
            } else {
                lcAddr = (bank * 0x10000) + (offset - 0x1000);
            }
        }
        if (lcAddr >= 0 && lcAddr < FAST_RAM_SIZE) {
            fastRAM[lcAddr] = (byte) value;
        }
    }

    protected void shadowWrite(int bank, int offset, int value) {
        boolean copy =
                (offset >= 0x400 && offset < 0x800 && (shadowReg & 1) == 0)
                        || (offset >= 0x800
                                && offset < 0xc00
                                && romVersion >= 3
                                && (shadowReg & 0x20) == 0);
        if (offset >= 0x2000 && offset < 0x4000)
            copy |=
                    bank == 0
                            ? (shadowReg & 2) == 0
                            : ((shadowReg & 0x12) == 0 || (shadowReg & 8) == 0);
        if (offset >= 0x4000 && offset < 0x6000)
            copy |=
                    bank == 0
                            ? (shadowReg & 4) == 0
                            : ((shadowReg & 0x14) == 0 || (shadowReg & 8) == 0);
        if (bank == 1 && offset >= 0x2000 && offset < 0xa000 && (shadowReg & 8) == 0) copy = true;
        if (copy) slowRAM[(bank << 16) | offset] = (byte) value;
    }
    /** Physical video-side RAM; unaffected by CPU bank-switch settings. */
    public int readVideoByte(int address) {
        return slowRAM[address & 0x1ffff] & 255;
    }

    public int getSlotROMMask() {
        return slotROMMask;
    }

    public void setSlotROMMask(int value) {
        slotROMMask = value & 255;
        slotC3ROM = (value & 8) != 0;
    }

    public void handleBankSwitch(int address) {
        int sw = address & 0x0F;
        lcBank2 = (sw & 0x08) == 0;

        switch (sw & 0x03) {
            case 0:
                lcRAMRead = true;
                lcRAMWrite = false;
                lcPreWrite = false;
                break;
            case 1:
                lcRAMRead = false;
                if (lcPreWrite) {
                    lcRAMWrite = true;
                }
                lcPreWrite = true;
                break;
            case 2:
                lcRAMRead = false;
                lcRAMWrite = false;
                lcPreWrite = false;
                break;
            case 3:
                lcRAMRead = true;
                if (lcPreWrite) {
                    lcRAMWrite = true;
                }
                lcPreWrite = true;
                break;
        }
    }

    public void loadROM(byte[] data) {
        if (data == null) {
            System.err.println("ERROR: Cannot load null ROM");
            return;
        }

        romSize = Math.min(data.length, ROM_MAX_SIZE);
        System.arraycopy(data, 0, rom, 0, romSize);

        if (romSize >= 256 * KB) {
            romVersion = 3;
            romStartBank = 0xFC;
        } else if (romSize >= 128 * KB) {
            romVersion = 1;
            romStartBank = 0xFE;
        } else {
            romVersion = 0;
            romStartBank = 0xFF;
        }

        System.out.println(
                "ROM loaded: "
                        + romSize
                        + " bytes, version "
                        + romVersion
                        + ", start bank $"
                        + Integer.toHexString(romStartBank));
    }

    public int readResetVector() {
        int romBank = 0xFF - romStartBank;
        int addr = (romBank * 0x10000) + 0xFFFC;
        if (addr + 1 < romSize) {
            int lo = rom[addr] & 0xFF;
            int hi = rom[addr + 1] & 0xFF;
            return lo | (hi << 8);
        }
        return 0xFFFC;
    }

    // Getter und Setter
    public boolean isLCBank2() {
        return lcBank2;
    }

    public boolean isLCRead() {
        return lcRAMRead;
    }

    public boolean isLCWrite() {
        return lcRAMWrite;
    }

    public boolean isAuxRead() {
        return auxRead;
    }

    public boolean isAuxWrite() {
        return auxWrite;
    }

    public boolean isSlotCXROM() {
        return slotCXROM;
    }

    public boolean isAltZP() {
        return altZP;
    }

    public boolean isSlotC3ROM() {
        return slotC3ROM;
    }

    public boolean is80Store() {
        return store80;
    }

    public boolean isAltCharSet() {
        return altCharSet;
    }

    public boolean is80Col() {
        return col80;
    }

    public boolean isPage2() {
        return page2;
    }

    public boolean isHires() {
        return hires;
    }

    public int getShadowReg() {
        return shadowReg;
    }

    public int getStateReg() {
        return (stateReg & 2)
                | (altZP ? 128 : 0)
                | (page2 ? 64 : 0)
                | (auxRead ? 32 : 0)
                | (auxWrite ? 16 : 0)
                | (!lcRAMRead ? 8 : 0)
                | (lcBank2 ? 4 : 0)
                | (slotCXROM ? 1 : 0);
    }

    public void setAltCharSet(boolean v) {
        altCharSet = v;
    }

    public void set80Col(boolean v) {
        col80 = v;
    }

    public void setAltZP(boolean v) {
        altZP = v;
    }

    public void setAuxRead(boolean v) {
        auxRead = v;
    }

    public void setAuxWrite(boolean v) {
        auxWrite = v;
    }

    public void set80Store(boolean v) {
        store80 = v;
    }

    public void setSlotCXROM(boolean v) {
        slotCXROM = v;
    }

    public void setSlotC3ROM(boolean v) {
        slotC3ROM = v;
        slotROMMask = v ? slotROMMask | 8 : slotROMMask & ~8;
    }

    public void setPage2(boolean v) {
        page2 = v;
    }

    public void setHires(boolean v) {
        hires = v;
    }

    public void setShadowReg(int v) {
        shadowReg = v & 0xFF;
    }

    public void setStateReg(int v) {
        stateReg = v & 0xFF;
        lcRAMRead = (v & 8) == 0;
        lcBank2 = (v & 4) != 0;
    }

    public byte[] getFastRAM() {
        return fastRAM;
    }

    public byte[] getSlowRAM() {
        return slowRAM;
    }

    public byte[] getROM() {
        return rom;
    }
}
