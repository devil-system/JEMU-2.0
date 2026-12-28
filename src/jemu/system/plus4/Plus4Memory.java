/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Commodore Plus/4.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.plus4;

import java.io.*;
import jemu.core.device.memory.*;

/**
 * Memory Management for Commodore Plus/4 and C16/C116
 *
 * <p>Plus/4: 64KB RAM, supports Function ROMs (3-Plus-1) C16/C116: 16KB RAM, no Function ROMs, RAM
 * mirrored at $0000-$3FFF
 *
 * <p>C16 RAM mirroring: The 16KB RAM ($0000-$3FFF) is mirrored throughout the 64KB address space.
 * Writes to $4000-$7FFF, $8000-$BFFF, $C000-$FFFF actually write to (address & 0x3FFF). Reads from
 * RAM areas also mirror.
 *
 * <p>ROM banking via $FDD0-$FDDF: ONLY WRITES trigger bank switch (not reads!) Bits 0-1 of (addr &
 * 0x0F): select Low ROM bank ($8000-$BFFF) Bits 2-3 of (addr & 0x0F): select High ROM bank
 * ($C000-$FFFF)
 *
 * <p>Bank 0: BASIC (low) + KERNAL (high) Bank 1: Function ROM low + Function ROM high (3-Plus-1) -
 * Plus/4 only Bank 2: Cartridge slot Bank 3: Cartridge slot 2
 *
 * <p>Joystick Integration: Joystick signals are active-low and mixed into the keyboard matrix read.
 * When reading $FF08 (keyboard/joystick data), the result is the AND of keyboard matrix data and
 * joystick data.
 */
public class Plus4Memory extends Memory {

    protected byte[] ram;
    protected int ramSize;
    protected int ramMask;

    protected byte[][] romLow = new byte[4][];
    protected byte[][] romHigh = new byte[4][];
    protected boolean[] romLowPresent = new boolean[4];
    protected boolean[] romHighPresent = new boolean[4];

    // Combined ROM mirror for TED register/char access
    protected byte[] rom = new byte[0x8000];

    protected boolean romEnabled = true;
    protected int romBankLow = 0;
    protected int romBankHigh = 0;

    protected Plus4Keyboard keyboard;
    protected Plus4Joystick joystick;
    protected TED ted;

    /**
     * Create memory with specified RAM size.
     *
     * @param ramSizeBytes 16384 for C16/C116, 65536 for Plus/4
     */
    public Plus4Memory(int ramSizeBytes) {
        super("Plus/4 Memory", 0x10000);
        this.ramSize = ramSizeBytes;
        this.ramMask = ramSizeBytes - 1;
        this.ram = new byte[65536]; // Always 64KB array for address space
        for (int i = 0; i < 4; i++) {
            romLow[i] = null;
            romHigh[i] = null;
            romLowPresent[i] = false;
            romHighPresent[i] = false;
        }
        initializeRAM();
    }

    /** Default constructor - 64KB RAM (Plus/4) */
    public Plus4Memory() {
        this(65536);
    }

    private void initializeRAM() {
        // Initialize the actual RAM area with the characteristic pattern
        for (int i = 0; i < ramSize; i += 4) {
            ram[i] = (byte) 0xFF;
            ram[i + 1] = (byte) 0xFF;
            ram[i + 2] = 0x00;
            ram[i + 3] = 0x00;
        }
        // For C16 (16KB), mirror the pattern into the rest of the address space
        if (ramSize < 65536) {
            for (int base = ramSize; base < 65536; base += ramSize) {
                System.arraycopy(ram, 0, ram, base, ramSize);
            }
        }
    }

    /** Get the actual RAM size in bytes. */
    public int getRAMSize() {
        return ramSize;
    }

    /**
     * Map an address to actual RAM address considering mirroring. For 16KB: address & 0x3FFF For
     * 64KB: address & 0xFFFF (no change)
     */
    protected int ramAddress(int address) {
        return address & ramMask;
    }

    @Override
    public void reset() {
        romEnabled = true;
        romBankLow = 0;
        romBankHigh = 0;

        for (int i = 0xFF00; i <= 0xFF3F; i++) {
            ram[i] = 0;
        }

        ram[0xFD30] = (byte) 0xFF;
        ram[0xFF08] = (byte) 0xFF;
        rom[0x7F08] = (byte) 0xFF;
    }

    // ==================== ROM Setup ====================
    public void setBasicRom(byte[] data) {
        if (data != null && data.length > 0) {
            romLow[0] = new byte[0x4000];
            System.arraycopy(data, 0, romLow[0], 0, Math.min(data.length, 0x4000));
            romLowPresent[0] = true;
            System.arraycopy(data, 0, rom, 0, Math.min(data.length, 0x4000));
        }
    }

    public void setKernalRom(byte[] data) {
        if (data != null && data.length > 0) {
            romHigh[0] = new byte[0x4000];
            System.arraycopy(data, 0, romHigh[0], 0, Math.min(data.length, 0x4000));
            romHighPresent[0] = true;
            System.arraycopy(data, 0, rom, 0x4000, Math.min(data.length, 0x4000));
        }
    }

    public void setFunctionRom(byte[] data) {
        if (data != null && data.length > 0) {
            romLow[1] = new byte[0x4000];
            romHigh[1] = new byte[0x4000];
            System.arraycopy(data, 0, romLow[1], 0, 0x4000);
            System.arraycopy(data, 0x4000, romHigh[1], 0, 0x4000);
            romLowPresent[1] = true;
            romHighPresent[1] = true;
            System.out.println(
                    "CPlus4Memory: Function ROM (32k) loaded, " + data.length + " bytes");
        }
    }

    public void setFunctionRomLow(byte[] data) {
        if (data != null && data.length > 0) {
            romLow[1] = new byte[0x4000];
            System.arraycopy(data, 0, romLow[1], 0, Math.min(data.length, 0x4000));
            romLowPresent[1] = true;
            System.out.println(
                    "CPlus4Memory: Function ROM Low (Bank 1 Low) loaded, "
                            + data.length
                            + " bytes");
        }
    }

    public void setFunctionRomHigh(byte[] data) {
        if (data != null && data.length > 0) {
            romHigh[1] = new byte[0x4000];
            System.arraycopy(data, 0, romHigh[1], 0, Math.min(data.length, 0x4000));
            romHighPresent[1] = true;
            System.out.println(
                    "CPlus4Memory: Function ROM High (Bank 1 High) loaded, "
                            + data.length
                            + " bytes");
        }
    }

    public void setCartridgeRomLow(byte[] data) {
        if (data != null && data.length > 0) {
            romLow[2] = new byte[0x4000];
            System.arraycopy(data, 0, romLow[2], 0, Math.min(data.length, 0x4000));
            romLowPresent[2] = true;
        }
    }

    public void setCartridgeRomHigh(byte[] data) {
        if (data != null && data.length > 0) {
            romHigh[2] = new byte[0x4000];
            System.arraycopy(data, 0, romHigh[2], 0, Math.min(data.length, 0x4000));
            romHighPresent[2] = true;
        }
    }

    public void setCartridgeRom2Low(byte[] data) {
        if (data != null && data.length > 0) {
            romLow[3] = new byte[0x4000];
            System.arraycopy(data, 0, romLow[3], 0, Math.min(data.length, 0x4000));
            romLowPresent[3] = true;
        }
    }

    public void setCartridgeRom2High(byte[] data) {
        if (data != null && data.length > 0) {
            romHigh[3] = new byte[0x4000];
            System.arraycopy(data, 0, romHigh[3], 0, Math.min(data.length, 0x4000));
            romHighPresent[3] = true;
        }
    }

    public void loadROM(int bankNum, int offs, int cnt, byte[] buf) {
        bankNum &= 3;
        if (buf == null) {
            if ((offs & 0x4000) == 0) {
                romLow[bankNum] = null;
                romLowPresent[bankNum] = false;
            } else {
                romHigh[bankNum] = null;
                romHighPresent[bankNum] = false;
            }
            return;
        }
        for (int j = 0; j < cnt; j++) {
            int addr = offs + j;
            boolean isHigh = (addr & 0x4000) != 0;
            int localAddr = addr & 0x3FFF;
            if (isHigh) {
                if (romHigh[bankNum] == null) {
                    romHigh[bankNum] = new byte[0x4000];
                    java.util.Arrays.fill(romHigh[bankNum], (byte) 0xFF);
                }
                romHigh[bankNum][localAddr] = buf[j];
                romHighPresent[bankNum] = true;
                if (bankNum == 0) {
                    rom[0x4000 + localAddr] = buf[j];
                }
            } else {
                if (romLow[bankNum] == null) {
                    romLow[bankNum] = new byte[0x4000];
                    java.util.Arrays.fill(romLow[bankNum], (byte) 0xFF);
                }
                romLow[bankNum][localAddr] = buf[j];
                romLowPresent[bankNum] = true;
                if (bankNum == 0) {
                    rom[localAddr] = buf[j];
                }
            }
        }
    }

    public void setKeyboard(Plus4Keyboard kb) {
        this.keyboard = kb;
    }

    public void setJoystick(Plus4Joystick joy) {
        this.joystick = joy;
    }

    public void setTED(TED ted) {
        this.ted = ted;
    }

    public void setRomEnabled(boolean enabled) {
        romEnabled = enabled;
    }

    public boolean isRomEnabled() {
        return romEnabled;
    }

    public int getRomBankLow() {
        return romBankLow;
    }

    public int getRomBankHigh() {
        return romBankHigh;
    }

    public void setRomBank(int bank) {
        romBankLow = bank & 3;
        romBankHigh = bank & 3;
    }

    public int getRomBank() {
        return romBankLow;
    }

    // ==================== Memory Read ====================
    @Override
    public int readByte(int address) {
        address &= 0xFFFF;

        // $0000-$7FFF: Always RAM (with mirroring for C16)
        if (address < 0x8000) {
            return ram[ramAddress(address)] & 0xFF;
        }

        // $FD00-$FEFF: I/O area - always active
        if (address >= 0xFD00 && address <= 0xFEFF) {
            return readIO(address);
        }

        // $FF00-$FF3F: TED registers - always active
        if (address >= 0xFF00 && address <= 0xFF3F) {
            return readTEDArea(address);
        }

        // ROM disabled -> RAM (with mirroring for C16)
        if (!romEnabled) {
            return ram[ramAddress(address)] & 0xFF;
        }

        // $8000-$BFFF: Low ROM
        if (address < 0xC000) {
            return readLowROM(address);
        }

        // $C000-$FCFF, $FF40-$FFFF: High ROM
        return readHighROM(address);
    }

    /** I/O area read ($FD00-$FEFF). */
    protected int readIO(int address) {
        if (address >= 0xFDD0 && address <= 0xFDDF) {
            selectRomBank(address);
            return 0xff;
        }
        // Keyboard latch $FD30
        if (address == 0xFD30) {
            return ram[0xFD30] & 0xFF;
        }

        // All other I/O: return RAM/register value
        return ram[address] & 0xFF;
    }

    /** TED register area read ($FF00-$FF3F) */
    protected int readTEDArea(int address) {
        // $FF3E/$FF3F: return ROM data if enabled
        if (address == 0xFF3E || address == 0xFF3F) {
            if (romEnabled) {
                return readHighROM(address);
            }
            return 0xFF;
        }

        // $FF00-$FF1F: TED registers
        if (address <= 0xFF1F) {
            if (ted != null) {
                return ted.readRegister(address);
            }
            return ram[address] & 0xFF;
        }

        // $FF20-$FF3D: ROM or RAM
        if (romEnabled) {
            return readHighROM(address);
        }
        return ram[ramAddress(address)] & 0xFF;
    }

    protected int readLowROM(int address) {
        int localAddr = address & 0x3FFF;
        if (romLowPresent[romBankLow] && romLow[romBankLow] != null) {
            return romLow[romBankLow][localAddr] & 0xFF;
        }
        // No ROM present in this bank - return RAM (with mirroring)
        return ram[ramAddress(address)] & 0xFF;
    }

    protected int readHighROM(int address) {
        int localAddr = address & 0x3FFF;
        if (romHighPresent[romBankHigh] && romHigh[romBankHigh] != null) {
            return romHigh[romBankHigh][localAddr] & 0xFF;
        }
        // Fall back to bank 0 (KERNAL) if selected bank not present
        if (romHighPresent[0] && romHigh[0] != null) {
            return romHigh[0][localAddr] & 0xFF;
        }
        return ram[ramAddress(address)] & 0xFF;
    }

    // ==================== Memory Write ====================
    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        if (address < 0xFD00) {
            // RAM write with mirroring for C16
            ram[ramAddress(address)] = (byte) value;
            if (ramSize < 65536 && address >= ramSize) {
                ram[address] = (byte) value;
            }
            return value;
        }
        if (address <= 0xFEFF) {
            writeIO(address, value);
            return value;
        }
        if (address <= 0xFF3F) {
            writeTEDArea(address, value);
            return value;
        }
        // $FF40-$FFFF: RAM under ROM (with mirroring for C16)
        ram[ramAddress(address)] = (byte) value;
        if (ramSize < 65536) {
            ram[address] = (byte) value;
        }
        return value;
    }

    /** I/O area write ($FD00-$FEFF). */
    protected void writeIO(int address, int value) {
        // ROM bank select - ONLY on WRITE
        if (address >= 0xFDD0 && address <= 0xFDDF) {
            selectRomBank(address);
            return;
        }

        // Keyboard latch $FD30-$FD3F
        if (address >= 0xFD30 && address <= 0xFD3F) {
            ram[0xFD30] = (byte) value;
            ram[address] = (byte) value;
            return;
        }

        // All other I/O
        ram[address] = (byte) value;
    }

    protected void writeTEDArea(int address, int value) {
        if (address == 0xFF3E) {
            romEnabled = true;
            ram[address] = (byte) value;
            rom[0x7F3E] = (byte) value;
            return;
        }
        if (address == 0xFF3F) {
            romEnabled = false;
            ram[address] = (byte) value;
            rom[0x7F3F] = (byte) value;
            return;
        }
        if (address <= 0xFF1F) {
            ram[address] = (byte) value;
            if (ted != null) {
                ted.writeRegister(address, value);
            }
            switch (address) {
                case 0xFF08:
                    rom[0x7F08] = (byte) value;
                    break;
                case 0xFF09:
                    rom[0x7F09] = ram[0xFF09];
                    break;
                case 0xFF0E:
                case 0xFF0F:
                case 0xFF10:
                case 0xFF11:
                case 0xFF12:
                    rom[address & 0x7FFF] = (byte) value;
                    break;
                case 0xFF1F:
                    rom[0x7F1F] = (byte) value;
                    break;
            }
            return;
        }
        ram[address] = (byte) value;
    }

    /** ROM bank selection - called on access to $FDD0-$FDDF. */
    protected void selectRomBank(int address) {
        int bankBits = address & 0x0F;
        romBankLow = bankBits & 0x03;
        romBankHigh = (bankBits >> 2) & 0x03;
        if (!romHighPresent[romBankHigh]) {
            romBankHigh = 0;
        }
    }

    // ==================== Direct Access ====================
    public byte[] getRAM() {
        return ram;
    }

    public byte[] getROM() {
        return rom;
    }

    public byte[] getMemory() {
        return ram;
    }

    public int readRAM(int address) {
        return ram[ramAddress(address)] & 0xFF;
    }

    public void writeRAM(int address, int value) {
        int maskedAddr = ramAddress(address);
        ram[maskedAddr] = (byte) (value & 0xFF);
        if (ramSize < 65536) {
            ram[address & 0xFFFF] = (byte) (value & 0xFF);
        }
    }

    /**
     * Read keyboard matrix AND joystick data. Both keyboard and joystick are active-low - result is
     * ANDed together.
     *
     * <p>On the Plus/4, the keyboard matrix and joystick signals share the same data lines. The
     * joystick directly pulls lines low regardless of column selection:
     *
     * <p>Joy 0: Up=bit0, Down=bit1, Left=bit2, Right=bit3, Fire=bit6 Joy 1: Up=bit0, Down=bit1,
     * Left=bit2, Right=bit3, Fire=bit7
     *
     * @param columnSelect value written to $FD30 (active-low column select)
     * @return active-low combined keyboard + joystick data
     */
    public int readKeyboardMatrix(int columnSelect) {
        int result = 0xFF;

        // Keyboard contribution
        if (keyboard != null) {
            result &= keyboard.readMatrix(columnSelect);
        }

        // Joystick contribution - always active regardless of column select
        if (joystick != null) {
            result &= joystick.readJoystick(columnSelect);
        }

        return result;
    }

    /** Read character data from ROM for TED rendering. */
    public int readCharRom(int address) {
        if (address >= 0xC000) {
            if (romHighPresent[0] && romHigh[0] != null) {
                return romHigh[0][address & 0x3FFF] & 0xFF;
            }
        } else if (address >= 0x8000) {
            if (romLowPresent[0] && romLow[0] != null) {
                return romLow[0][address & 0x3FFF] & 0xFF;
            }
        }
        return ram[ramAddress(address)] & 0xFF;
    }

    /** Read byte for TED video fetches - respects RAM mirroring for C16. */
    public int readVideoRAM(int address) {
        return ram[ramAddress(address & 0xFFFF)] & 0xFF;
    }

    public int fetchByte(int address) {
        return readByte(address);
    }

    public String getRomBankInfo() {
        StringBuilder sb = new StringBuilder();
        sb.append("Memory: ").append(ramSize / 1024).append("KB RAM");
        sb.append(" | ROM Banking: enabled=").append(romEnabled);
        sb.append(" lowBank=").append(romBankLow).append(" highBank=").append(romBankHigh);
        sb.append("\n  Bank 0: low=").append(romLowPresent[0] ? "BASIC" : "empty");
        sb.append(" high=").append(romHighPresent[0] ? "KERNAL" : "empty");
        sb.append("\n  Bank 1: low=").append(romLowPresent[1] ? "FuncLo" : "empty");
        sb.append(" high=").append(romHighPresent[1] ? "FuncHi" : "empty");
        sb.append("\n  Bank 2: low=").append(romLowPresent[2] ? "CartLo" : "empty");
        sb.append(" high=").append(romHighPresent[2] ? "CartHi" : "empty");
        sb.append("\n  Bank 3: low=").append(romLowPresent[3] ? "Cart2Lo" : "empty");
        sb.append(" high=").append(romHighPresent[3] ? "Cart2Hi" : "empty");
        return sb.toString();
    }
}
