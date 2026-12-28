/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Amiga Memory Map hardware component for Amiga 1200.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a1200;

import java.util.Arrays;

final class AmigaMemoryMap {

    private static final int BANK_SHIFT = 16;
    private static final int BANK_SIZE = 1 << BANK_SHIFT;
    private static final int BANK_COUNT = 256;

    private final AmigaMemoryBank unmapped = new UnmappedBank();
    private final AmigaMemoryBank[] banks = new AmigaMemoryBank[BANK_COUNT];

    // OCS/ECS hardware max is 2MB chip; emulator supports up to 8MB for testing.
    private final byte[] chipRam = new byte[0x800000];
    private final byte[] slowRam = new byte[0x1C0000];
    private final byte[] kickRom = new byte[0x080000];
    // 1KB boot ROM at 0xF00000 for the hardfile device driver resident structure.
    private final byte[] bootRom = new byte[0x400];

    private int chipSize = 0x200000; // default 2MB; setChipSize() overrides per config
    private int slowSize = 0;
    private int kickMask = 0x7FFFF;
    private boolean overlay = true;

    private final ChipRamBank chipBank = new ChipRamBank();
    private final OverlayBank ovlBank = new OverlayBank();
    private final KickRomBank kickBank = new KickRomBank();
    private final BootRomBank bootBank = new BootRomBank();

    AmigaMemoryMap() {
        Arrays.fill(kickRom, (byte) 0xFF);
        rebuildBanks();
    }

    byte[] chipRam() {
        return chipRam;
    }

    byte[] bootRom() {
        return bootRom;
    }

    int chipSize() {
        return chipSize;
    }

    int slowSize() {
        return slowSize;
    }

    void setChipSize(int bytes) {
        // Round down to nearest power of 2 so the bank mask (chipSize-1) stays valid.
        int p2 = Integer.highestOneBit(Math.max(0x80000, Math.min(bytes, 0x800000)));
        chipSize = p2;
        rebuildBanks();
    }

    void setSlowSize(int bytes) {
        slowSize = clamp(bytes, 0, 0x1C0000);
        rebuildBanks();
    }

    void loadKickstart(byte[] rom) {
        Arrays.fill(kickRom, (byte) 0xFF);
        if (rom == null || rom.length == 0) return;
        if (rom.length <= 0x40000) {
            kickMask = 0x3FFFF;
            System.arraycopy(rom, 0, kickRom, 0, Math.min(rom.length, 0x40000));
            System.arraycopy(rom, 0, kickRom, 0x40000, Math.min(rom.length, 0x40000));
        } else {
            kickMask = 0x7FFFF;
            System.arraycopy(rom, 0, kickRom, 0, Math.min(rom.length, 0x80000));
        }
        rebuildBanks();
    }

    void setOverlay(boolean ov) {
        overlay = ov;
        rebuildBanks();
    }

    int readByte(int addr) {
        addr &= 0xFFFFFF;
        return banks[(addr >>> BANK_SHIFT) & 0xFF].readByte(addr) & 0xFF;
    }

    int readWord(int addr) {
        addr &= 0xFFFFFE;
        int bankIndex = (addr >>> BANK_SHIFT) & 0xFF;
        AmigaMemoryBank bank = banks[bankIndex];

        if (bank == chipBank) {
            int mask = chipSize - 1;
            int idx = addr & mask;
            return ((chipRam[idx] & 0xFF) << 8) | (chipRam[(idx + 1) & mask] & 0xFF);
        }
        if (bank == ovlBank || bank == kickBank) {
            int idx = addr & kickMask;
            return ((kickRom[idx] & 0xFF) << 8) | (kickRom[(idx + 1) & kickMask] & 0xFF);
        }
        if (bank == bootBank) {
            int idx = addr & 0x3FF;
            return ((bootRom[idx] & 0xFF) << 8) | (bootRom[(idx + 1) & 0x3FF] & 0xFF);
        }
        if (bankIndex >= 0xC0 && bankIndex < 0xDC && slowSize > 0) {
            int idx = addr - 0xC00000;
            if (idx >= 0 && idx + 1 < slowSize) {
                return ((slowRam[idx] & 0xFF) << 8) | (slowRam[idx + 1] & 0xFF);
            }
            int hi = idx >= 0 && idx < slowSize ? slowRam[idx] & 0xFF : 0xFF;
            int lo = idx + 1 >= 0 && idx + 1 < slowSize ? slowRam[idx + 1] & 0xFF : 0xFF;
            return (hi << 8) | lo;
        }
        return ((bank.readByte(addr) & 0xFF) << 8) | (bank.readByte(addr + 1) & 0xFF);
    }

    void writeByte(int addr, int val) {
        addr &= 0xFFFFFF;
        banks[(addr >>> BANK_SHIFT) & 0xFF].writeByte(addr, val & 0xFF);
    }

    void writeWord(int addr, int val) {
        addr &= 0xFFFFFE;
        val &= 0xFFFF;
        int bankIndex = (addr >>> BANK_SHIFT) & 0xFF;
        AmigaMemoryBank bank = banks[bankIndex];

        if (bank == chipBank) {
            int mask = chipSize - 1;
            int idx = addr & mask;
            chipRam[idx] = (byte) (val >>> 8);
            chipRam[(idx + 1) & mask] = (byte) val;
            return;
        }
        if (bank == ovlBank) {
            int mask = chipSize - 1;
            int idx = addr & mask;
            chipRam[idx] = (byte) (val >>> 8);
            chipRam[(idx + 1) & mask] = (byte) val;
            return;
        }
        if (bankIndex >= 0xC0 && bankIndex < 0xDC && slowSize > 0) {
            int idx = addr - 0xC00000;
            if (idx >= 0 && idx < slowSize) {
                slowRam[idx] = (byte) (val >>> 8);
            }
            if (idx + 1 >= 0 && idx + 1 < slowSize) {
                slowRam[idx + 1] = (byte) val;
            }
            return;
        }
        bank.writeByte(addr, (val >>> 8) & 0xFF);
        bank.writeByte(addr + 1, val & 0xFF);
    }

    private void rebuildBanks() {
        Arrays.fill(banks, unmapped);

        // Only map as many 64K banks as actually present in chip RAM.
        // The old code always mapped banks 8-31 as chip regardless of chipSize,
        // causing address aliasing with 512K chip (0x080000 & 0x7FFFF = 0x000000).
        int totalChipBanks = chipSize >>> BANK_SHIFT;

        if (overlay) {
            // During overlay, the lower 8 banks read from Kickstart ROM.
            // Chip RAM banks above 0x7FFFF (if any) still map to chip.
            int ovlBanks = Math.min(8, totalChipBanks);
            for (int b = 0; b < ovlBanks; b++) banks[b] = ovlBank;
            for (int b = ovlBanks; b < totalChipBanks; b++) banks[b] = chipBank;
        } else {
            for (int b = 0; b < totalChipBanks; b++) banks[b] = chipBank;
        }

        // Kickstart ROM mirrors at 0xE00000-0xE7FFFF and 0xF80000-0xFFFFFF
        for (int b = 0xE0; b < 0xE8; b++) banks[b] = kickBank;

        // Boot ROM (hardfile driver resident) at 0xF00000 - scanned by exec ROM scanner
        banks[0xF0] = bootBank;

        // Slow ("Ranger") RAM at 0xC00000
        if (slowSize > 0) {
            SlowRamBank slowBank = new SlowRamBank();
            int slowBanks = slowSize >>> BANK_SHIFT;
            for (int b = 0; b < slowBanks && (0xC0 + b) < BANK_COUNT; b++) {
                banks[0xC0 + b] = slowBank;
            }
        }

        for (int b = 0xF8; b < BANK_COUNT; b++) banks[b] = kickBank;
    }

    private int clamp(int value, int lo, int hi) {
        return Math.max(lo, Math.min(hi, value));
    }

    private final class ChipRamBank implements AmigaMemoryBank {
        @Override
        public int readByte(int addr) {
            return chipRam[addr & (chipSize - 1)] & 0xFF;
        }

        @Override
        public void writeByte(int addr, int val) {
            chipRam[addr & (chipSize - 1)] = (byte) val;
        }
    }

    private final class OverlayBank implements AmigaMemoryBank {
        @Override
        public int readByte(int addr) {
            return kickRom[addr & kickMask] & 0xFF;
        }

        @Override
        public void writeByte(int addr, int val) {
            chipRam[addr & (chipSize - 1)] = (byte) val;
        }
    }

    private final class KickRomBank implements AmigaMemoryBank {
        @Override
        public int readByte(int addr) {
            return kickRom[addr & kickMask] & 0xFF;
        }

        @Override
        public void writeByte(int addr, int val) {}
    }

    private final class SlowRamBank implements AmigaMemoryBank {
        @Override
        public int readByte(int addr) {
            int idx = (addr & 0xFFFFFF) - 0xC00000;
            return idx >= 0 && idx < slowSize ? slowRam[idx] & 0xFF : 0xFF;
        }

        @Override
        public void writeByte(int addr, int val) {
            int idx = (addr & 0xFFFFFF) - 0xC00000;
            if (idx >= 0 && idx < slowSize) slowRam[idx] = (byte) val;
        }
    }

    private final class BootRomBank implements AmigaMemoryBank {
        @Override
        public int readByte(int addr) {
            return bootRom[addr & 0x3FF] & 0xFF;
        }

        @Override
        public void writeByte(int addr, int val) {}
    }

    private static final class UnmappedBank implements AmigaMemoryBank {
        @Override
        public int readByte(int addr) {
            return 0xFF;
        }

        @Override
        public void writeByte(int addr, int val) {}
    }
}
