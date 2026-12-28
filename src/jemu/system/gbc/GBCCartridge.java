/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Game Boy / GBC cartridge with MBC0-5 and SGB flag detection.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gbc;

import java.io.*;

/**
 * Game Boy / GBC cartridge with MBC0-5 and SGB flag detection. Supports battery-backed save RAM
 * (.sav files).
 */
public class GBCCartridge {

    public static final int TYPE_ROM_ONLY = 0x00;
    public static final int TYPE_MBC1 = 0x01;
    public static final int TYPE_MBC1_RAM = 0x02;
    public static final int TYPE_MBC1_RAM_BAT = 0x03;
    public static final int TYPE_MBC2 = 0x05;
    public static final int TYPE_MBC2_BAT = 0x06;
    public static final int TYPE_MBC3_TIMER_BAT = 0x0F;
    public static final int TYPE_MBC3_TIMER_RAM_BAT = 0x10;
    public static final int TYPE_MBC3 = 0x11;
    public static final int TYPE_MBC3_RAM = 0x12;
    public static final int TYPE_MBC3_RAM_BAT = 0x13;
    public static final int TYPE_MBC5 = 0x19;
    public static final int TYPE_MBC5_RAM = 0x1A;
    public static final int TYPE_MBC5_RAM_BAT = 0x1B;
    public static final int TYPE_MBC5_RUMBLE = 0x1C;
    public static final int TYPE_MBC5_RUMBLE_RAM = 0x1D;
    public static final int TYPE_MBC5_RUMBLE_RAM_BAT = 0x1E;

    private static final int HEADER_TITLE = 0x134;
    private static final int HEADER_CGB_FLAG = 0x143;
    private static final int HEADER_SGB_FLAG = 0x146;
    private static final int HEADER_CART_TYPE = 0x147;
    private static final int HEADER_ROM_SIZE = 0x148;
    private static final int HEADER_RAM_SIZE = 0x149;
    private static final int HEADER_OLD_LIC = 0x14B;

    protected byte[] rom;
    protected byte[] ram;
    protected int romBankCount;

    protected String title;
    protected int cartType;
    protected int romSizeCode;
    protected int ramSizeCode;
    protected int cgbFlag;
    protected int sgbFlag;
    protected int oldLicensee;

    protected int mbcType;
    protected int romBank = 1;
    protected int ramBank = 0;
    protected boolean ramEnabled = false;
    protected boolean mbc1Mode = false;
    protected int mbc3LatchClock = 0xFF;
    protected int mbc5RomBankHi = 0;

    /** Whether this cartridge has a battery for saving RAM. */
    protected boolean hasBattery = false;

    /** Whether the RAM has been modified since last save. */
    protected boolean ramDirty = false;

    /** The path to the .sav file (set externally by GBC). */
    protected String savePath = null;

    public void load(byte[] rom) {
        cgbFlag = rom[HEADER_CGB_FLAG] & 0xFF;
        sgbFlag = rom[HEADER_SGB_FLAG] & 0xFF;
        cartType = rom[HEADER_CART_TYPE] & 0xFF;
        romSizeCode = rom[HEADER_ROM_SIZE] & 0xFF;
        ramSizeCode = rom[HEADER_RAM_SIZE] & 0xFF;
        oldLicensee = rom[HEADER_OLD_LIC] & 0xFF;

        romBankCount = (32 << romSizeCode) / 16;
        if (romBankCount < 2) {
            romBankCount = 2;
        }

        int titleLen = (cgbFlag == 0x80 || cgbFlag == 0xC0) ? 11 : 16;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < titleLen; i++) {
            int ch = rom[HEADER_TITLE + i] & 0xFF;
            if (ch == 0) {
                break;
            }
            sb.append((char) ch);
        }
        title = sb.toString().trim();

        int ramBytes = getRAMSizeBytes();
        // MBC2 has built-in 512x4 bits RAM
        if (mbcType == 2 && ramBytes < 512) {
            ramBytes = 512;
        }
        if (ramBytes < 8192) {
            ramBytes = 8192;
        }
        ram = new byte[ramBytes];

        mbcType = detectMBC();
        hasBattery = detectBattery();
        romBank = 1;
        ramBank = 0;
        ramEnabled = false;
        mbc1Mode = false;
        mbc5RomBankHi = 0;
        ramDirty = false;
    }

    public void load(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] tmp = new byte[8192];
        int r;
        while ((r = in.read(tmp)) != -1) {
            buf.write(tmp, 0, r);
        }
        rom = buf.toByteArray();
        load(rom);
    }

    protected int detectMBC() {
        switch (cartType) {
            case TYPE_ROM_ONLY:
                return 0;
            case TYPE_MBC1:
            case TYPE_MBC1_RAM:
            case TYPE_MBC1_RAM_BAT:
                return 1;
            case TYPE_MBC2:
            case TYPE_MBC2_BAT:
                return 2;
            case TYPE_MBC3_TIMER_BAT:
            case TYPE_MBC3_TIMER_RAM_BAT:
            case TYPE_MBC3:
            case TYPE_MBC3_RAM:
            case TYPE_MBC3_RAM_BAT:
                return 3;
            case TYPE_MBC5:
            case TYPE_MBC5_RAM:
            case TYPE_MBC5_RAM_BAT:
            case TYPE_MBC5_RUMBLE:
            case TYPE_MBC5_RUMBLE_RAM:
            case TYPE_MBC5_RUMBLE_RAM_BAT:
                return 5;
            default:
                return 0;
        }
    }

    /**
     * Detects whether this cartridge type includes a battery. Battery-backed cartridges persist
     * external RAM to storage.
     */
    protected boolean detectBattery() {
        switch (cartType) {
            case TYPE_MBC1_RAM_BAT:
            case TYPE_MBC2_BAT:
            case TYPE_MBC3_TIMER_BAT:
            case TYPE_MBC3_TIMER_RAM_BAT:
            case TYPE_MBC3_RAM_BAT:
            case TYPE_MBC5_RAM_BAT:
            case TYPE_MBC5_RUMBLE_RAM_BAT:
                return true;
            default:
                return false;
        }
    }

    // ================================================================
    // Battery Save/Load
    // ================================================================

    /** Returns true if this cartridge has a battery for persistent saves. */
    public boolean hasBattery() {
        return hasBattery;
    }

    /** Returns true if RAM has been written to since last save. */
    public boolean isRamDirty() {
        return ramDirty;
    }

    /** Sets the file path for the .sav file. */
    public void setSavePath(String path) {
        this.savePath = path;
    }

    /** Gets the file path for the .sav file. */
    public String getSavePath() {
        return savePath;
    }

    /**
     * Loads battery-backed RAM from a .sav file. Returns true if the save file was found and loaded
     * successfully.
     */
    public boolean loadSaveRAM() {
        if (!hasBattery || savePath == null) {
            return false;
        }

        File saveFile = new File(savePath);
        if (!saveFile.exists()) {
            System.out.println("[Cartridge] No save file found: " + savePath);
            return false;
        }

        try {
            FileInputStream fis = new FileInputStream(saveFile);
            try {
                byte[] saveData = new byte[(int) saveFile.length()];
                int totalRead = 0;
                while (totalRead < saveData.length) {
                    int r = fis.read(saveData, totalRead, saveData.length - totalRead);
                    if (r == -1) break;
                    totalRead += r;
                }

                // Copy save data into RAM, up to the smaller of the two sizes
                int copyLen = Math.min(saveData.length, ram.length);
                System.arraycopy(saveData, 0, ram, 0, copyLen);

                ramDirty = false;
                System.out.println(
                        "[Cartridge] Save RAM loaded: " + savePath + " (" + copyLen + " bytes)");
                return true;
            } finally {
                fis.close();
            }
        } catch (IOException e) {
            System.err.println("[Cartridge] Failed to load save RAM: " + e.getMessage());
            return false;
        }
    }

    /** Saves battery-backed RAM to a .sav file. Returns true if saved successfully. */
    public boolean saveSaveRAM() {
        if (!hasBattery || savePath == null || ram == null) {
            return false;
        }

        try {
            // Ensure parent directory exists
            File saveFile = new File(savePath);
            File parentDir = saveFile.getParentFile();
            if (parentDir != null && !parentDir.exists()) {
                parentDir.mkdirs();
            }

            // Determine actual save size based on cartridge RAM size
            int saveSize = getRAMSizeBytes();
            if (mbcType == 2) {
                // MBC2 has 512 x 4-bit RAM
                saveSize = 512;
            }
            if (saveSize <= 0) {
                // Some battery cartridges (like MBC3+TIMER+BAT without RAM)
                // might not have RAM to save
                return false;
            }
            // Don't exceed actual RAM array size
            saveSize = Math.min(saveSize, ram.length);

            FileOutputStream fos = new FileOutputStream(saveFile);
            try {
                fos.write(ram, 0, saveSize);
                fos.flush();
            } finally {
                fos.close();
            }

            ramDirty = false;
            System.out.println(
                    "[Cartridge] Save RAM written: " + savePath + " (" + saveSize + " bytes)");
            return true;
        } catch (IOException e) {
            System.err.println("[Cartridge] Failed to save RAM: " + e.getMessage());
            return false;
        }
    }

    // ================================================================
    // ROM read
    // ================================================================
    public int readROM(int address) {
        address &= 0x7FFF;

        if (address < 0x4000) {
            int physBank = 0;
            if (mbcType == 1 && mbc1Mode) {
                physBank = (ramBank & 0x03) << 5;
                physBank %= romBankCount;
            }
            int offset = physBank * 0x4000 + address;
            if (rom != null && offset < rom.length) {
                return rom[offset] & 0xFF;
            }
            return 0xFF;
        }

        int bank;
        switch (mbcType) {
            case 1:
                {
                    int lo = romBank & 0x1F;
                    if (lo == 0) {
                        lo = 1;
                    }
                    bank = ((ramBank & 0x03) << 5) | lo;
                    break;
                }
            case 2:
                {
                    bank = romBank & 0x0F;
                    if (bank == 0) {
                        bank = 1;
                    }
                    break;
                }
            case 3:
                {
                    bank = romBank & 0x7F;
                    if (bank == 0) {
                        bank = 1;
                    }
                    break;
                }
            case 5:
                {
                    bank = ((mbc5RomBankHi & 1) << 8) | (romBank & 0xFF);
                    break;
                }
            default:
                bank = 1;
                break;
        }

        bank %= romBankCount;

        int offset = bank * 0x4000 + (address - 0x4000);
        if (offset >= 0 && offset < rom.length) {
            return rom[offset] & 0xFF;
        }
        return 0xFF;
    }

    // ================================================================
    // External RAM
    // ================================================================
    public int readRAM(int address) {
        if (!ramEnabled) {
            return 0xFF;
        }
        if (mbcType == 2) {
            return ram[address & 0x1FF] & 0x0F;
        }
        if (mbcType == 3 && ramBank >= 0x08) {
            return 0;
        }

        int bank = ramBank & 0x03;
        int offset = bank * 0x2000 + (address & 0x1FFF);
        if (offset < ram.length) {
            return ram[offset] & 0xFF;
        }
        return 0xFF;
    }

    public void writeROM(int address, int value) {
        value &= 0xFF;
        switch (mbcType) {
            case 0:
                break;
            case 1:
                writeMBC1(address, value);
                break;
            case 2:
                writeMBC2(address, value);
                break;
            case 3:
                writeMBC3(address, value);
                break;
            case 5:
                writeMBC5(address, value);
                break;
        }
    }

    public void writeRAM(int address, int value) {
        if (!ramEnabled) {
            return;
        }
        if (mbcType == 2) {
            ram[address & 0x1FF] = (byte) (value & 0x0F);
            ramDirty = true;
            return;
        }
        if (mbcType == 3 && ramBank >= 0x08) {
            return;
        }

        int bank = ramBank & 0x03;
        int offset = bank * 0x2000 + (address & 0x1FFF);
        if (offset < ram.length) {
            ram[offset] = (byte) (value & 0xFF);
            ramDirty = true;
        }
    }

    protected void writeMBC1(int address, int value) {
        if (address < 0x2000) {
            boolean wasEnabled = ramEnabled;
            ramEnabled = (value & 0x0F) == 0x0A;
            // Auto-save when RAM is disabled (game finished writing)
            if (wasEnabled && !ramEnabled && hasBattery && ramDirty) {
                saveSaveRAM();
            }
        } else if (address < 0x4000) {
            int bank = value & 0x1F;
            if (bank == 0) {
                bank = 1;
            }
            romBank = bank;
        } else if (address < 0x6000) {
            ramBank = value & 0x03;
        } else {
            mbc1Mode = (value & 0x01) != 0;
        }
    }

    protected void writeMBC2(int address, int value) {
        if (address < 0x4000) {
            if ((address & 0x0100) != 0) {
                int bank = value & 0x0F;
                if (bank == 0) {
                    bank = 1;
                }
                romBank = bank;
            } else {
                boolean wasEnabled = ramEnabled;
                ramEnabled = (value & 0x0F) == 0x0A;
                if (wasEnabled && !ramEnabled && hasBattery && ramDirty) {
                    saveSaveRAM();
                }
            }
        }
    }

    protected void writeMBC3(int address, int value) {
        if (address < 0x2000) {
            boolean wasEnabled = ramEnabled;
            ramEnabled = (value & 0x0F) == 0x0A;
            if (wasEnabled && !ramEnabled && hasBattery && ramDirty) {
                saveSaveRAM();
            }
        } else if (address < 0x4000) {
            int bank = value & 0x7F;
            if (bank == 0) {
                bank = 1;
            }
            romBank = bank;
        } else if (address < 0x6000) {
            ramBank = value;
        } else {
            if (mbc3LatchClock == 0x00 && value == 0x01) {
                /* latch RTC */
            }
            mbc3LatchClock = value;
        }
    }

    protected void writeMBC5(int address, int value) {
        if (address < 0x2000) {
            boolean wasEnabled = ramEnabled;
            ramEnabled = (value & 0x0F) == 0x0A;
            if (wasEnabled && !ramEnabled && hasBattery && ramDirty) {
                saveSaveRAM();
            }
        } else if (address < 0x3000) {
            romBank = value;
        } else if (address < 0x4000) {
            mbc5RomBankHi = value & 0x01;
        } else if (address < 0x6000) {
            ramBank = value & 0x0F;
        }
    }

    // ================================================================
    // Header info
    // ================================================================
    public String getTitle() {
        return title;
    }

    public int getCartType() {
        return cartType;
    }

    public int getCGBFlag() {
        return cgbFlag;
    }

    public int getSGBFlag() {
        return sgbFlag;
    }

    public boolean isCGBOnly() {
        return cgbFlag == 0xC0;
    }

    public boolean supportsCGB() {
        return cgbFlag == 0x80 || cgbFlag == 0xC0;
    }

    /**
     * Returns true if the cartridge has SGB features. SGB flag 0x03 at 0x146 AND old licensee code
     * 0x33 at 0x14B.
     */
    public boolean supportsSGB() {
        return sgbFlag == 0x03 && oldLicensee == 0x33;
    }

    public int getMBCType() {
        return mbcType;
    }

    public int getROMSizeKB() {
        return 32 << romSizeCode;
    }

    public int getRAMSizeKB() {
        switch (ramSizeCode) {
            case 0:
                return 0;
            case 1:
                return 2;
            case 2:
                return 8;
            case 3:
                return 32;
            case 4:
                return 128;
            case 5:
                return 64;
            default:
                return 0;
        }
    }

    protected int getRAMSizeBytes() {
        return getRAMSizeKB() * 1024;
    }

    public String getCartridgeTypeName() {
        switch (cartType) {
            case 0x00:
                return "ROM Only";
            case 0x01:
                return "MBC1";
            case 0x02:
                return "MBC1+RAM";
            case 0x03:
                return "MBC1+RAM+BATTERY";
            case 0x05:
                return "MBC2";
            case 0x06:
                return "MBC2+BATTERY";
            case 0x0F:
                return "MBC3+TIMER+BATTERY";
            case 0x10:
                return "MBC3+TIMER+RAM+BATTERY";
            case 0x11:
                return "MBC3";
            case 0x12:
                return "MBC3+RAM";
            case 0x13:
                return "MBC3+RAM+BATTERY";
            case 0x19:
                return "MBC5";
            case 0x1A:
                return "MBC5+RAM";
            case 0x1B:
                return "MBC5+RAM+BATTERY";
            case 0x1C:
                return "MBC5+RUMBLE";
            case 0x1D:
                return "MBC5+RUMBLE+RAM";
            case 0x1E:
                return "MBC5+RUMBLE+RAM+BATTERY";
            default:
                return String.format("Unknown(0x%02X)", cartType);
        }
    }

    public String getMBCName() {
        switch (mbcType) {
            case 0:
                return "None";
            case 1:
                return "MBC1";
            case 2:
                return "MBC2";
            case 3:
                return "MBC3";
            case 5:
                return "MBC5";
            default:
                return "Unknown";
        }
    }

    public byte[] getROM() {
        return rom;
    }

    public byte[] getRAM() {
        return ram;
    }
}
