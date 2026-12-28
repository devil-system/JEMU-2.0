/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      CRT (Cartridge) File Parser for C64.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c64;

import java.io.*;
import java.util.*;
import jemu.core.Util;

/** CRT (Cartridge) File Parser for C64. */
public class CRTFile {

    public static final String CRT_SIGNATURE = "C64 CARTRIDGE   ";
    public static final String CHIP_SIGNATURE = "CHIP";

    // Hardware Type IDs
    public static final int TYPE_GENERIC = 0;
    public static final int TYPE_ACTION_REPLAY = 1;
    public static final int TYPE_KCS_POWER = 2;
    public static final int TYPE_FINAL_III = 3;
    public static final int TYPE_SIMONS_BASIC = 4;
    public static final int TYPE_OCEAN = 5;
    public static final int TYPE_EXPERT = 6;
    public static final int TYPE_FUNPLAY = 7;
    public static final int TYPE_SUPER_GAMES = 8;
    public static final int TYPE_ATOMIC_POWER = 9;
    public static final int TYPE_EPYX_FASTLOAD = 10;
    public static final int TYPE_WESTERMANN = 11;
    public static final int TYPE_REX = 12;
    public static final int TYPE_FINAL_I = 13;
    public static final int TYPE_MAGIC_FORMEL = 14;
    public static final int TYPE_GS = 15;
    public static final int TYPE_WARPSPEED = 16;
    public static final int TYPE_DINAMIC = 17;
    public static final int TYPE_ZAXXON = 18;
    public static final int TYPE_MAGIC_DESK = 19;
    public static final int TYPE_SUPER_SNAPSHOT_V5 = 20;
    public static final int TYPE_COMAL80 = 21;
    public static final int TYPE_STRUCTURED_BASIC = 22;
    public static final int TYPE_ROSS = 23;
    public static final int TYPE_DELA_EP64 = 24;
    public static final int TYPE_DELA_EP7x8 = 25;
    public static final int TYPE_DELA_EP256 = 26;
    public static final int TYPE_REX_EP256 = 27;
    public static final int TYPE_MIKRO_ASSEMBLER = 28;
    public static final int TYPE_FINAL_PLUS = 29;
    public static final int TYPE_ACTION_REPLAY4 = 30;
    public static final int TYPE_STARDOS = 31;
    public static final int TYPE_EASYFLASH = 32;
    public static final int TYPE_EASYFLASH_XBANK = 33;
    public static final int TYPE_CAPTURE = 34;
    public static final int TYPE_ACTION_REPLAY3 = 35;
    public static final int TYPE_RETRO_REPLAY = 36;
    public static final int TYPE_MMC64 = 37;
    public static final int TYPE_MMC_REPLAY = 38;
    public static final int TYPE_IDE64 = 39;
    public static final int TYPE_SUPER_SNAPSHOT = 40;
    public static final int TYPE_IEEE488 = 41;
    public static final int TYPE_GAME_KILLER = 42;
    public static final int TYPE_P64 = 43;
    public static final int TYPE_EXOS = 44;
    public static final int TYPE_FREEZE_FRAME = 45;
    public static final int TYPE_FREEZE_MACHINE = 46;
    public static final int TYPE_SNAPSHOT64 = 47;
    public static final int TYPE_SUPER_EXPLODE_V5 = 48;
    public static final int TYPE_MAGIC_VOICE = 49;
    public static final int TYPE_ACTION_REPLAY2 = 50;
    public static final int TYPE_MACH5 = 51;
    public static final int TYPE_DIASHOW_MAKER = 52;
    public static final int TYPE_PAGEFOX = 53;
    public static final int TYPE_KINGSOFT = 54;

    private static final String[] TYPE_NAMES = {
        "Generic",
        "Action Replay V5",
        "KCS Power",
        "Final Cart III",
        "Simons' BASIC",
        "Ocean",
        "Expert",
        "Fun Play",
        "Super Games",
        "Atomic Power",
        "Epyx FastLoad",
        "Westermann",
        "REX Utility",
        "Final Cart I",
        "Magic Formel",
        "C64GS",
        "Warp Speed",
        "Dinamic",
        "Zaxxon",
        "Magic Desk",
        "Super Snapshot V5",
        "Comal 80",
        "Structured BASIC",
        "ROSS",
        "Dela EP64",
        "Dela EP7x8",
        "Dela EP256",
        "REX EP256",
        "Mikro Assembler",
        "Final Cart Plus",
        "Action Replay 4",
        "Stardos",
        "EasyFlash",
        "EasyFlash Xbank",
        "Capture",
        "Action Replay 3",
        "Retro Replay",
        "MMC64",
        "MMC Replay",
        "IDE64",
        "Super Snapshot V4",
        "IEEE-488",
        "Game Killer",
        "Prophet64",
        "EXOS",
        "Freeze Frame",
        "Freeze Machine",
        "Snapshot 64",
        "Super Explode V5",
        "Magic Voice",
        "Action Replay 2",
        "MACH 5",
        "Diashow-Maker",
        "Pagefox",
        "Kingsoft"
    };

    public static class ChipPacket {
        public int chipType;
        public int bankNumber;
        public int startAddress;
        public int dataSize;
        public byte[] data;

        public String toString() {
            String t =
                    chipType == 0
                            ? "ROM"
                            : chipType == 1 ? "RAM" : chipType == 2 ? "Flash" : "T" + chipType;
            return String.format(
                    "Bank %2d %s $%04X %dK", bankNumber, t, startAddress, dataSize / 1024);
        }
    }

    private boolean loaded = false;
    private String cartName = "";
    private int hardwareType = 0;
    private int crtVersion = 0;
    private int exromLine = 1;
    private int gameLine = 1;
    private List<ChipPacket> chips = new ArrayList<ChipPacket>();

    private byte[][] romlBanks;
    private byte[][] romhBanks;
    private int maxBanks = 0;
    private int currentBank = 0;
    private int currentROMHBank = -1;

    // EasyFlash
    private byte[] easyFlashRAM = null;
    private int easyFlashControl = 0;
    private int easyFlashBankRegister = 0;
    private int easyFlashModeRegister = 0;
    private boolean hasRomhBank0 = false;
    private static final int[] EASYFLASH_MEMCONFIG = {
        3, 3, 1, 1,
        2, 3, 0, 1,
        2, 3, 0, 1,
        2, 3, 0, 1
    };

    // Dynamic state
    private int currentExrom;
    private int currentGame;
    private int customResetVector = -1;

    private int totalROMSize = 0;
    private String filename = "";

    private static boolean debug = false;

    public static void setDebug(boolean enabled) {
        debug = enabled;
    }

    public void load(InputStream in, String filename) throws Exception {
        this.filename = filename;
        loaded = false;
        chips.clear();
        totalROMSize = 0;
        customResetVector = -1;
        hasRomhBank0 = false;

        byte[] header = new byte[64];
        if (readFully(in, header, 0, 64) < 64) {
            throw new Exception("CRT too short");
        }

        if (!CRT_SIGNATURE.equals(new String(header, 0, 16))) {
            throw new Exception("Invalid CRT signature");
        }

        int headerLen = getInt(header, 0x10);
        crtVersion = getWord(header, 0x14);
        hardwareType = getWord(header, 0x16);
        exromLine = header[0x18] & 0xFF;
        gameLine = header[0x19] & 0xFF;

        int nameEnd = 0x20;
        while (nameEnd < 0x40 && header[nameEnd] != 0) nameEnd++;
        cartName = new String(header, 0x20, nameEnd - 0x20).trim();

        if (headerLen > 64) skipFully(in, headerLen - 64);

        // Read CHIPs
        byte[] ch = new byte[16];
        while (readFully(in, ch, 0, 16) == 16) {
            if (!CHIP_SIGNATURE.equals(new String(ch, 0, 4))) break;

            ChipPacket c = new ChipPacket();
            int pktLen = getInt(ch, 4);
            c.chipType = getWord(ch, 8);
            c.bankNumber = getWord(ch, 0x0A);
            c.startAddress = getWord(ch, 0x0C);
            c.dataSize = getWord(ch, 0x0E);

            c.data = new byte[c.dataSize];
            int rd = readFully(in, c.data, 0, c.dataSize);
            if (rd < c.dataSize) Arrays.fill(c.data, rd, c.dataSize, (byte) 0xFF);

            int extra = pktLen - 16 - c.dataSize;
            if (extra > 0) skipFully(in, extra);

            chips.add(c);
            totalROMSize += c.dataSize;
            if (c.bankNumber >= maxBanks) maxBanks = c.bankNumber + 1;
        }

        if (chips.isEmpty()) throw new Exception("No CHIP packets");

        organizeBanks();
        initCartType();

        loaded = true;
        currentBank = 0;

        // Print info
        System.out.println("=== CRT Loaded ===");
        System.out.println("Name: " + cartName);
        System.out.println("Type: " + hardwareType + " (" + getTypeName() + ")");
        System.out.println("Header: EXROM=" + exromLine + " GAME=" + gameLine);
        System.out.println("Boot mode: " + getModeString());
        System.out.println("Banks: " + maxBanks);
        System.out.println("Size: " + (totalROMSize / 1024) + " KB");
        System.out.println("CHIPs: " + chips.size());

        // Show first few chips
        for (int i = 0; i < Math.min(5, chips.size()); i++) {
            System.out.println("  " + chips.get(i));
        }
        if (chips.size() > 5) {
            System.out.println("  ... and " + (chips.size() - 5) + " more");
        }

        // Show ROML/ROMH presence
        int romlCount = 0, romhCount = 0;
        for (int i = 0; i < maxBanks; i++) {
            if (romlBanks != null && i < romlBanks.length && romlBanks[i] != null) romlCount++;
            if (romhBanks != null && i < romhBanks.length && romhBanks[i] != null) romhCount++;
        }
        System.out.println("ROML banks: " + romlCount + ", ROMH banks: " + romhCount);

        if (customResetVector >= 0) {
            System.out.println("Custom reset: $" + String.format("%04X", customResetVector));
        }

        // Check for special signatures
        if (romlBanks != null && romlBanks[0] != null && romlBanks[0].length >= 9) {
            byte[] r = romlBanks[0];
            System.out.print("$8000 start: ");
            for (int i = 0; i < 16 && i < r.length; i++) {
                System.out.print(String.format("%02X ", r[i] & 0xFF));
            }
            System.out.println();

            // Check CBM80
            if (r.length >= 9) {
                boolean cbm80 =
                        r[4] == (byte) 0xC3
                                && r[5] == (byte) 0xC2
                                && r[6] == (byte) 0xCD
                                && r[7] == (byte) 0x38
                                && r[8] == (byte) 0x30;
                System.out.println("CBM80 signature: " + (cbm80 ? "YES" : "NO"));
            }
        }
        System.out.println("==================");
    }

    public void load(InputStream in) throws Exception {
        load(in, "");
    }

    private void organizeBanks() {
        if (maxBanks == 0) maxBanks = 1;
        if (hardwareType == TYPE_EASYFLASH) maxBanks = Math.max(maxBanks, 64);

        romlBanks = new byte[maxBanks][];
        romhBanks = new byte[maxBanks][];

        for (ChipPacket c : chips) {
            int bank = c.bankNumber;
            if (bank >= maxBanks) continue;

            if (c.startAddress == 0x8000) {
                if (c.dataSize <= 0x2000) {
                    romlBanks[bank] = c.data;
                } else {
                    romlBanks[bank] = Arrays.copyOf(c.data, 0x2000);
                    if (c.dataSize > 0x2000) {
                        romhBanks[bank] =
                                Arrays.copyOfRange(c.data, 0x2000, Math.min(c.dataSize, 0x4000));
                        if (bank == 0) hasRomhBank0 = true;
                    }
                }
            } else if (c.startAddress == 0xA000 || c.startAddress == 0xE000) {
                romhBanks[bank] = c.data;
                if (bank == 0) hasRomhBank0 = true;
            }
        }

        if (hardwareType == TYPE_ZAXXON && maxBanks > 2) {
            if (romhBanks[1] == null) romhBanks[1] = romlBanks[1];
            if (romhBanks[2] == null) romhBanks[2] = romlBanks[2];
        }
    }

    private void initCartType() {
        currentGame = gameLine;
        currentExrom = exromLine;

        switch (hardwareType) {
            case TYPE_EASYFLASH:
                easyFlashRAM = new byte[256];
                Arrays.fill(easyFlashRAM, (byte) 0xFF);
                easyFlashControl = 0;
                easyFlashBankRegister = 0;
                easyFlashModeRegister = 0;

                if (hasRomhBank0) {
                    // Denise-compatible EasyFlash power-up: GAME low, EXROM high (Ultimax).
                    currentGame = 0;
                    currentExrom = 1;
                    System.out.println("EasyFlash: Has ROMH bank 0 - Ultimax boot possible");
                } else {
                    // No ROMH - need alternative boot
                    boolean cbm80 = checkCbm80();
                    if (cbm80) {
                        // KERNAL will detect CBM80 and jump to $8000
                        currentGame = 0;
                        currentExrom = 0;
                        System.out.println("EasyFlash: No ROMH, has CBM80 - 16KB mode");
                    } else {
                        // Force jump to $8000
                        currentGame = 0;
                        currentExrom = 0;
                        customResetVector = 0x8000;
                        System.out.println("EasyFlash: No ROMH, no CBM80 - custom reset to $8000");
                    }
                }
                break;
        }
    }

    private boolean checkCbm80() {
        if (romlBanks == null || romlBanks[0] == null || romlBanks[0].length < 9) return false;
        byte[] r = romlBanks[0];
        return r[4] == (byte) 0xC3
                && r[5] == (byte) 0xC2
                && r[6] == (byte) 0xCD
                && r[7] == (byte) 0x38
                && r[8] == (byte) 0x30;
    }

    // ROM Access
    public int readROML(int addr) {
        if (hardwareType == TYPE_ZAXXON) {
            currentROMHBank = ((addr & 0x1000) != 0) ? normalizeBank(2) : normalizeBank(1);
        }
        if (romlBanks == null || currentBank >= romlBanks.length || romlBanks[currentBank] == null)
            return 0xFF;
        int off = addr & 0x1FFF;
        return off < romlBanks[currentBank].length ? romlBanks[currentBank][off] & 0xFF : 0xFF;
    }

    public int readROMH(int addr) {
        int bank = currentROMHBank >= 0 ? currentROMHBank : currentBank;
        if (romhBanks == null || bank >= romhBanks.length || romhBanks[bank] == null) return 0xFF;
        int off = addr & 0x1FFF;
        return off < romhBanks[bank].length ? romhBanks[bank][off] & 0xFF : 0xFF;
    }

    // Bank control
    public void setBank(int bank) {
        if (bank >= 0 && bank < maxBanks) {
            if (debug && bank != currentBank) System.out.println("CRT bank -> " + bank);
            currentBank = bank;
            if (hardwareType != TYPE_ZAXXON) currentROMHBank = -1;
        }
    }

    private int normalizeBank(int bank) {
        if (maxBanks <= 0) return 0;
        bank %= maxBanks;
        return bank < 0 ? bank + maxBanks : bank;
    }

    private void setBankModulo(int bank) {
        setBank(normalizeBank(bank));
    }

    private void setMode(int game, int exrom) {
        currentGame = game & 1;
        currentExrom = exrom & 1;
    }

    private void setEasyFlashConfigMode(int mode) {
        switch (mode & 3) {
            case 0:
                setMode(1, 0); // 8K GAME
                break;
            case 1:
                setMode(0, 0); // 16K GAME
                break;
            case 2:
                setMode(1, 1); // RAM / disabled
                break;
            default:
                setMode(0, 1); // Ultimax
                break;
        }
    }

    private void applyEasyFlashMode() {
        setEasyFlashConfigMode(EASYFLASH_MEMCONFIG[easyFlashModeRegister & 0x07]);
    }

    public int getBank() {
        return currentBank;
    }

    public int getBankCount() {
        return maxBanks;
    }

    // I/O
    public boolean writeIO1(int addr, int val) {
        if (!loaded) return false;
        int reg = addr & 0xFF;

        switch (hardwareType) {
            case TYPE_EASYFLASH:
                if ((reg & 0x02) == 0) {
                    easyFlashBankRegister = val & 0x3F;
                    setBank(easyFlashBankRegister);
                    return true;
                } else {
                    easyFlashControl = val & 0xFF;
                    easyFlashModeRegister = val & 0x87;
                    applyEasyFlashMode();
                    if (debug) {
                        System.out.println(
                                "EF $DE02=$"
                                        + String.format("%02X", val)
                                        + " G="
                                        + currentGame
                                        + " E="
                                        + currentExrom);
                    }
                    return true;
                }

            case TYPE_OCEAN:
                setBankModulo(val & 0x3F);
                return true;

            case TYPE_MAGIC_DESK:
                setBankModulo(val & 0x7F);
                setMode(1, (val >> 7) & 1);
                return true;

            case TYPE_DINAMIC:
                setBankModulo(addr & 0x0F);
                return true;

            case TYPE_FUNPLAY:
                setBank(((val >> 3) & 0x07) | ((val & 1) << 3));
                return true;

            case TYPE_SUPER_GAMES:
                setBank(val & 0x03);
                if ((val & 0x04) != 0) {
                    currentGame = 1;
                    currentExrom = 1;
                }
                return true;

            case TYPE_COMAL80:
                setBank(val & 0x03);
                return true;

            case TYPE_GS:
                setBankModulo(addr & 0x3F);
                return true;

            case TYPE_SIMONS_BASIC:
                setMode(0, 0);
                return true;

            case TYPE_WARPSPEED:
                setMode(0, 0);
                return true;

            case TYPE_MACH5:
                setMode(1, 0);
                return true;

            default:
                return false;
        }
    }

    public int readIO1(int addr) {
        if (!loaded) return -1;
        switch (hardwareType) {
            case TYPE_EASYFLASH:
                return 0xFF;
            case TYPE_GS:
            case TYPE_DINAMIC:
                setBankModulo(addr & 0x3F);
                return 0;
            case TYPE_SIMONS_BASIC:
                setMode(1, 0);
                return -1;
            case TYPE_WARPSPEED:
            case TYPE_MACH5:
                return readROML(0x9E00 | (addr & 0xFF));
            default:
                return -1;
        }
    }

    public boolean writeIO2(int addr, int val) {
        if (!loaded) return false;
        switch (hardwareType) {
            case TYPE_EASYFLASH:
                if (easyFlashRAM != null) easyFlashRAM[addr & 0xFF] = (byte) val;
                return true;
            case TYPE_WARPSPEED:
            case TYPE_MACH5:
                setMode(1, 1);
                return true;
            case TYPE_FINAL_III:
                if ((addr & 0xFF) == 0xFF) {
                    setBank(val & 0x03);
                    currentGame = (val & 0x20) != 0 ? 0 : 1;
                    currentExrom = (val & 0x10) != 0 ? 1 : 0;
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    public int readIO2(int addr) {
        if (!loaded) return -1;
        switch (hardwareType) {
            case TYPE_EASYFLASH:
                return easyFlashRAM != null ? easyFlashRAM[addr & 0xFF] & 0xFF : 0xFF;
            case TYPE_WARPSPEED:
            case TYPE_MACH5:
                return readROML(0x9F00 | (addr & 0xFF));
            default:
                return -1;
        }
    }

    // Mode queries
    public boolean is8KBMode() {
        return currentGame == 1 && currentExrom == 0;
    }

    public boolean is16KBMode() {
        return currentGame == 0 && currentExrom == 0;
    }

    public boolean isUltimax() {
        return currentGame == 0 && currentExrom == 1;
    }

    public boolean isDisabled() {
        return currentGame == 1 && currentExrom == 1;
    }

    public String getModeString() {
        if (isUltimax()) return "Ultimax";
        if (is16KBMode()) return "16KB";
        if (is8KBMode()) return "8KB";
        if (isDisabled()) return "Disabled";
        return "?";
    }

    // Getters
    public boolean isLoaded() {
        return loaded;
    }

    public String getCartName() {
        return cartName;
    }

    public int getHardwareType() {
        return hardwareType;
    }

    public String getTypeName() {
        return hardwareType >= 0 && hardwareType < TYPE_NAMES.length
                ? TYPE_NAMES[hardwareType]
                : "Unknown";
    }

    public int getExromLine() {
        return currentExrom;
    }

    public int getGameLine() {
        return currentGame;
    }

    public int getTotalROMSize() {
        return totalROMSize;
    }

    public boolean hasROML() {
        return romlBanks != null
                && currentBank < romlBanks.length
                && romlBanks[currentBank] != null;
    }

    public boolean hasROMH() {
        return romhBanks != null
                && currentBank < romhBanks.length
                && romhBanks[currentBank] != null;
    }

    public boolean hasAnyROML() {
        if (romlBanks == null) return false;
        for (byte[] b : romlBanks) if (b != null) return true;
        return false;
    }

    public boolean hasAnyROMH() {
        if (romhBanks == null) return false;
        for (byte[] b : romhBanks) if (b != null) return true;
        return false;
    }

    public int getCustomResetVector() {
        return customResetVector;
    }

    public boolean needsCustomReset() {
        return customResetVector >= 0;
    }

    public void reset() {
        currentBank = 0;
        currentROMHBank = -1;
        easyFlashControl = 0;
        easyFlashBankRegister = 0;
        easyFlashModeRegister = 0;
        switch (hardwareType) {
            case TYPE_EASYFLASH:
                applyEasyFlashMode();
                if (easyFlashRAM != null) Arrays.fill(easyFlashRAM, (byte) 0xFF);
                break;
            case TYPE_MAGIC_DESK:
            case TYPE_SIMONS_BASIC:
            case TYPE_MACH5:
                setMode(1, 0);
                break;
            case TYPE_WARPSPEED:
            case TYPE_OCEAN:
            case TYPE_ZAXXON:
                setMode(0, 0);
                if (hardwareType == TYPE_ZAXXON) currentROMHBank = normalizeBank(1);
                break;
            default:
                currentGame = gameLine;
                currentExrom = exromLine;
                break;
        }
    }

    public void detach() {
        loaded = false;
        chips.clear();
        romlBanks = romhBanks = null;
        easyFlashRAM = null;
        maxBanks = currentBank = 0;
        currentROMHBank = -1;
        cartName = filename = "";
        hardwareType = 0;
        exromLine = gameLine = currentExrom = currentGame = 1;
        customResetVector = -1;
    }

    public String getSummary() {
        return loaded
                ? "\"" + cartName + "\" [" + getTypeName() + "] " + (totalROMSize / 1024) + "KB"
                : "None";
    }

    public void printInfo() {
        System.out.println("Cart: " + getSummary());
        System.out.println(
                "Mode: " + getModeString() + " (G=" + currentGame + " E=" + currentExrom + ")");
        System.out.println("Bank: " + currentBank + "/" + maxBanks);
    }

    // Utility
    private int getWord(byte[] d, int o) {
        return ((d[o] & 0xFF) << 8) | (d[o + 1] & 0xFF);
    }

    private int getInt(byte[] d, int o) {
        return ((d[o] & 0xFF) << 24)
                | ((d[o + 1] & 0xFF) << 16)
                | ((d[o + 2] & 0xFF) << 8)
                | (d[o + 3] & 0xFF);
    }

    private int readFully(InputStream in, byte[] buf, int off, int len) throws IOException {
        int total = 0;
        while (total < len) {
            int n = in.read(buf, off + total, len - total);
            if (n < 0) break;
            total += n;
        }
        return total;
    }

    private void skipFully(InputStream in, long n) throws IOException {
        while (n > 0) {
            long s = in.skip(n);
            if (s <= 0) {
                if (in.read() < 0) break;
                n--;
            } else n -= s;
        }
    }
}
