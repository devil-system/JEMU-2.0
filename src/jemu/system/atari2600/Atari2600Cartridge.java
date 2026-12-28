/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Atari 2600 Cartridge - ROM storage with bankswitching support.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atari2600;

/**
 * Atari 2600 Cartridge - ROM storage with bankswitching support.
 *
 * <p>Common bankswitching types: - 2K/4K: No bankswitching (direct mapping) - F8: 8KB, 2 banks
 * (hotspots at $1FF8/$1FF9) - F6: 16KB, 4 banks (hotspots at $1FF6-$1FF9) - F4: 32KB, 8 banks
 * (hotspots at $1FF4-$1FFB) - E0: 8KB Parker Brothers (8x1KB banks, 4 slots) - F8SC/F6SC/F4SC: With
 * 128 bytes SuperChip RAM - FE: 8KB Activision (bank switch via stack operations)
 *
 * @author Markus
 */
public class Atari2600Cartridge {

    // ROM data
    protected byte[] rom;
    protected int romSize = 0;

    // Bankswitching
    protected String bankSwitchType = "NONE";
    protected int currentBank = 0;
    protected int bankCount = 1;
    protected int bankSize = 4096;

    // SuperChip RAM (128 bytes, present in some cartridges)
    protected boolean hasSuperChip = false;
    protected int[] superChipRAM = new int[128];

    // E0 bankswitching: 4 slots, each mapping a 1KB bank
    protected int[] e0Slots = new int[4];

    // FE bankswitching
    protected int feCurrentBank = 0;
    protected boolean fePendingSwitch = false;
    protected int fePendingBank = 0;

    public Atari2600Cartridge() {
        rom = new byte[0];
    }

    /** Load ROM data and auto-detect bankswitching type. */
    public void loadROM(byte[] data) {
        rom = data;
        romSize = data.length;
        currentBank = 0;
        hasSuperChip = false;
        feCurrentBank = 0;
        fePendingSwitch = false;

        // Auto-detect bankswitching based on ROM size and content
        if (romSize <= 2048) {
            bankSwitchType = "2K";
            bankCount = 1;
            bankSize = 2048;
        } else if (romSize <= 4096) {
            bankSwitchType = "4K";
            bankCount = 1;
            bankSize = 4096;
        } else if (romSize <= 8192) {
            // 8KB: could be F8, E0, FE
            if (detectE0()) {
                bankSwitchType = "E0";
                bankCount = 8; // 8 x 1KB banks
                bankSize = 1024;
                // E0 default slots at power on (maps the last 4K of the ROM)
                e0Slots[0] = 4;
                e0Slots[1] = 5;
                e0Slots[2] = 6;
                e0Slots[3] = 7;
            } else if (detectFE()) {
                bankSwitchType = "FE";
                bankCount = 2;
                bankSize = 4096;
                feCurrentBank = 0;
            } else {
                bankSwitchType = "F8";
                bankCount = 2;
                bankSize = 4096;
                currentBank = 1; // Start at last bank (contains reset vector)
                hasSuperChip = detectSuperChip();
            }
        } else if (romSize <= 16384) {
            bankSwitchType = "F6";
            bankCount = 4;
            bankSize = 4096;
            currentBank = bankCount - 1;
            hasSuperChip = detectSuperChip();
        } else if (romSize <= 32768) {
            bankSwitchType = "F4";
            bankCount = 8;
            bankSize = 4096;
            currentBank = bankCount - 1;
            hasSuperChip = detectSuperChip();
        } else {
            // Unknown / large ROM - treat as 4K
            bankSwitchType = "4K";
            bankCount = 1;
            bankSize = 4096;
        }

        // Clear SuperChip RAM
        for (int i = 0; i < 128; i++) {
            superChipRAM[i] = 0;
        }

        System.out.println(
                "Cartridge: "
                        + romSize
                        + " bytes, type="
                        + bankSwitchType
                        + ", banks="
                        + bankCount
                        + (hasSuperChip ? " +SuperChip RAM" : ""));
    }

    /** Detect E0 (Parker Brothers) bankswitching. */
    protected boolean detectE0() {
        if (romSize != 8192) return false;

        int e0Count = 0;
        int f8Count = 0;

        for (int i = 0; i < romSize - 2; i++) {
            int opcode = rom[i] & 0xFF;

            // Only check opcodes typically used for explicit memory accesses (bankswitching)
            // 8D (STA), AD (LDA), 2C (BIT), 8E (STX), AE (LDX), 8C (STY), AC (LDY), EE (INC)
            if (opcode == 0x8D
                    || opcode == 0xAD
                    || opcode == 0x2C
                    || opcode == 0x8E
                    || opcode == 0xAE
                    || opcode == 0x8C
                    || opcode == 0xAC
                    || opcode == 0xEE) {

                int lo = rom[i + 1] & 0xFF;
                int hi = rom[i + 2] & 0xFF;
                int addr = lo | (hi << 8);
                int masked = addr & 0x1FFF;

                if (masked == 0x1FF8 || masked == 0x1FF9) {
                    f8Count++;
                } else if (masked >= 0x1FE0 && masked <= 0x1FF7) {
                    e0Count++;
                }
            }
        }

        System.out.println(
                "Heuristic Scan -> E0 hotspots: " + e0Count + " | F8 hotspots: " + f8Count);

        // If the game has ANY valid F8 hotspots, it is definitely F8 (Asteroids, Ghostbusters,
        // etc.)
        if (f8Count > 0) {
            return false;
        }

        // If it exclusively hits E0 hotspots and NO F8 hotspots, it's E0 (James Bond 007, Q*bert)
        if (e0Count > 0) {
            return true;
        }

        // Secondary fallback ONLY for Parker Brothers games (E0)
        // They very often map their reset vector to the $Dxxx range.
        int resetLo = rom[romSize - 2] & 0xFF;
        int resetHi = rom[romSize - 1] & 0xFF;
        int resetVector = resetLo | (resetHi << 8);
        if ((resetVector & 0xF000) == 0xD000) {
            System.out.println(
                    "E0 Fallback triggered -> Reset vector ($"
                            + String.format("%04X", resetVector)
                            + ") indicates Parker Brothers cart.");
            return true;
        }

        return false;
    }

    /** Detect FE (Activision) bankswitching. */
    protected boolean detectFE() {
        if (romSize != 8192) return false;

        boolean hasF8Hotspots = false;
        int stackPatterns = 0;

        for (int i = 0; i < romSize - 2; i++) {
            int opcode = rom[i] & 0xFF;
            if (opcode == 0x8D || opcode == 0xAD) {
                int addr = (rom[i + 1] & 0xFF) | ((rom[i + 2] & 0xFF) << 8);
                if ((addr & 0x1FFF) == 0x1FF8 || (addr & 0x1FFF) == 0x1FF9) {
                    hasF8Hotspots = true;
                }
            }
            if (opcode == 0x20) { // JSR
                int addr = (rom[i + 1] & 0xFF) | ((rom[i + 2] & 0xFF) << 8);
                if ((addr & 0x1FFF) >= 0x1FFE) {
                    stackPatterns++;
                }
            }
        }
        return !hasF8Hotspots && stackPatterns >= 2;
    }

    /** Simple heuristic to detect SuperChip RAM. */
    protected boolean detectSuperChip() {
        for (int i = 0; i < romSize - 2; i++) {
            int opcode = rom[i] & 0xFF;
            if (opcode == 0x8D) { // STA absolute
                int lo = rom[i + 1] & 0xFF;
                int hi = rom[i + 2] & 0xFF;
                int addr = lo | (hi << 8);
                if (addr >= 0x1000 && addr <= 0x107F) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Read a byte from cartridge ROM. */
    public int readByte(int address) {
        int offset = address & 0x0FFF;

        switch (bankSwitchType) {
            case "E0":
                return readByteE0(address);

            case "FE":
                return readByteFE(address);

            default:
                // Check bankswitching hotspots (trigger on any access)
                checkBankSwitch(address);

                // SuperChip RAM read area
                if (hasSuperChip && offset >= 0x0080 && offset <= 0x00FF) {
                    return superChipRAM[offset - 0x0080] & 0xFF;
                }

                switch (bankSwitchType) {
                    case "2K":
                        return rom[offset & 0x07FF] & 0xFF;

                    case "4K":
                        if (offset < romSize) {
                            return rom[offset] & 0xFF;
                        }
                        return 0xFF;

                    case "F8":
                    case "F6":
                    case "F4":
                        int romOffset = currentBank * bankSize + offset;
                        if (romOffset >= 0 && romOffset < romSize) {
                            return rom[romOffset] & 0xFF;
                        }
                        return 0xFF;

                    default:
                        if (offset < romSize) {
                            return rom[offset] & 0xFF;
                        }
                        return 0xFF;
                }
        }
    }

    /** E0 (Parker Brothers) read handler. */
    protected int readByteE0(int address) {
        int offset = address & 0x0FFF;

        // Check hotspots FIRST
        checkBankSwitchE0(address);

        // Determine which slot this address falls into
        int slot = (offset >> 10) & 0x03; // 0-3
        int bank = (slot == 3) ? 7 : e0Slots[slot];
        int bankOffset = offset & 0x03FF; // offset within 1KB

        int romOffset = bank * 1024 + bankOffset;
        if (romOffset >= 0 && romOffset < romSize) {
            return rom[romOffset] & 0xFF;
        }
        return 0xFF;
    }

    /** Check E0 bankswitching hotspots. */
    protected void checkBankSwitchE0(int address) {
        int offset = address & 0x0FFF;

        if (offset >= 0x0FE0 && offset <= 0x0FF7) {
            if (offset <= 0x0FE7) {
                e0Slots[0] = offset - 0x0FE0;
            } else if (offset <= 0x0FEF) {
                e0Slots[1] = offset - 0x0FE8;
            } else {
                e0Slots[2] = offset - 0x0FF0;
            }
        }
    }

    /** FE (Activision) read handler. */
    protected int readByteFE(int address) {
        int offset = address & 0x0FFF;

        if (fePendingSwitch) {
            feCurrentBank = fePendingBank;
            fePendingSwitch = false;
        }

        if ((address & 0x0FFF) == 0x0FFE) {
            int data = 0;
            int romAddr = feCurrentBank * 4096 + 0x0FFE;
            if (romAddr >= 0 && romAddr < romSize) {
                data = rom[romAddr] & 0xFF;
            }
            fePendingBank = (data & 0x20) != 0 ? 0 : 1;
            fePendingSwitch = true;
        }

        int romOffset = feCurrentBank * 4096 + offset;
        if (romOffset >= 0 && romOffset < romSize) {
            return rom[romOffset] & 0xFF;
        }
        return 0xFF;
    }

    /** Write to cartridge area (for bankswitching hotspots and SuperChip RAM). */
    public void writeByte(int address, int value) {
        switch (bankSwitchType) {
            case "E0":
                checkBankSwitchE0(address);
                return;

            case "FE":
                return;

            default:
                checkBankSwitch(address);

                int offset = address & 0x0FFF;

                // SuperChip RAM write area
                if (hasSuperChip && offset >= 0x0000 && offset <= 0x007F) {
                    superChipRAM[offset] = value & 0xFF;
                }
                return;
        }
    }

    /** Check if address triggers a bank switch. */
    protected void checkBankSwitch(int address) {
        int addr12 = address & 0x0FFF;

        switch (bankSwitchType) {
            case "F8":
                if (addr12 == 0x0FF8) currentBank = 0;
                else if (addr12 == 0x0FF9) currentBank = 1;
                break;

            case "F6":
                if (addr12 >= 0x0FF6 && addr12 <= 0x0FF9) {
                    currentBank = addr12 - 0x0FF6;
                }
                break;

            case "F4":
                if (addr12 >= 0x0FF4 && addr12 <= 0x0FFB) {
                    currentBank = addr12 - 0x0FF4;
                }
                break;
        }
    }

    // === GETTERS ===
    public String getBankSwitchType() {
        return bankSwitchType;
    }

    public int getCurrentBank() {
        if ("E0".equals(bankSwitchType)) {
            return e0Slots[0];
        }
        if ("FE".equals(bankSwitchType)) {
            return feCurrentBank;
        }
        return currentBank;
    }

    public int getBankCount() {
        return bankCount;
    }

    public int getRomSize() {
        return romSize;
    }

    public boolean isLoaded() {
        return romSize > 0;
    }
}
