/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements memory mapping and bus accesses for Sega Master System.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.sega;

import java.util.Arrays;
import jemu.core.device.memory.Memory;

public class SMSMemory extends Memory {

    protected byte[][] pages;
    protected int numberOfPages = 2;
    protected byte[][] frames = new byte[4][];
    protected byte[][] cartRamPages = new byte[2][0x4000];
    protected boolean frameTwoRom = true;
    protected int cartRamPage = 0;
    // The SMS has 8 KiB of work RAM at C000-DFFF.  E000-FFFF is a mirror
    // of that same RAM, not a second independent 8 KiB block.
    protected static final int RAM_SIZE = 0x2000;
    protected byte[] ram = new byte[RAM_SIZE];

    /** BIOS-ROM (16KB Page) */
    protected byte[] biosPage = null;

    /** Cartridge-ROM Pages */
    protected byte[][] cartPages = null;

    protected int cartNumberOfPages = 0;

    /** true = BIOS in Slot 0 aktiv false = Cartridge in Slot 0 aktiv */
    protected boolean biosEnabled = false;

    /** true = Cartridge-Slot aktiv false = Cartridge-Slot deaktiviert */
    protected boolean cartEnabled = false;

    protected byte[] rawRom;

    public SMSMemory() {
        super("SMS Memory", 0x10000);
        pages = new byte[2][0x4000];
        reset();
    }

    @Override
    public void reset() {
        cartRamPage = 0;
        frameTwoRom = true;

        applyMapping();

        frames[3] = ram;
    }

    /**
     * Vollständiges Mapping neu setzen basierend auf biosEnabled/cartEnabled.
     *
     * <p>Slot 0 (0x0000-0x3FFF): - BIOS wenn biosEnabled && biosPage != null - Cartridge Page 0
     * sonst
     *
     * <p>Slot 1 (0x4000-0x7FFF): - immer Cartridge Page 1 (BIOS liest hier den TMR SEGA Header)
     *
     * <p>Slot 2 (0x8000-0xBFFF): - Cartridge Page 2 oder Cart RAM
     */
    protected void applyMapping() {
        // Slot 0
        if (biosEnabled && biosPage != null) {
            frames[0] = biosPage;
        } else {
            if (cartPages != null && cartPages.length > 0) {
                frames[0] = cartPages[0];
            } else {
                frames[0] = pages[0];
            }
        }

        // Slot 1 - immer Cartridge (für BIOS-Validierung des Headers)
        if (cartPages != null && cartPages.length > 1) {
            frames[1] = cartPages[1];
        } else if (cartPages != null && cartPages.length > 0) {
            frames[1] = cartPages[0];
        } else {
            frames[1] = pages.length > 1 ? pages[1] : pages[0];
        }

        // Slot 2 - Cartridge (wenn ROM, nicht Cart RAM)
        if (frameTwoRom) {
            if (cartPages != null && cartPages.length > 2) {
                frames[2] = cartPages[2];
            } else if (cartPages != null && cartPages.length > 0) {
                frames[2] = cartPages[0];
            } else {
                frames[2] = pages.length > 2 ? pages[2] : pages[0];
            }
        }
        // Cart RAM bleibt wenn frameTwoRom=false
    }

    /**
     * Memory Control via Port 0x3E (SMS) oder Port 0x00 (GG).
     *
     * @param biosEnabled true = BIOS in Slot 0 einblenden
     * @param cartEnabled true = Cartridge aktiv
     */
    public void setMemoryControl(boolean biosEnabled, boolean cartEnabled) {
        this.biosEnabled = biosEnabled;
        this.cartEnabled = cartEnabled;
        applyMapping();
    }

    /** Kompatibilitätsmethode - nur Slot 0 umschalten. */
    public void setBiosEnabled(boolean enabled) {
        this.biosEnabled = enabled;
        applyMapping();
    }

    /**
     * BIOS-ROM laden (SMS oder GG). Wird in einer 16KB-Page gespeichert (kleinere BIOSe werden
     * eingebettet).
     */
    public void loadBios(byte[] biosData) {
        if (biosData == null || biosData.length == 0) {
            return;
        }
        biosPage = new byte[0x4000];
        int copyLen = Math.min(biosData.length, 0x4000);
        System.arraycopy(biosData, 0, biosPage, 0, copyLen);

        biosEnabled = true;
        frames[0] = biosPage;

        System.out.println("BIOS geladen und eingeblendet (" + biosData.length + " Bytes)");
    }

    /**
     * Cartridge-ROM laden. Das BIOS bleibt aktiv bis Port 0x3E (SMS) / Port 0x00 (GG) es
     * deaktiviert.
     */
    public void loadCartridge(byte[] romData) {
        rawRom = romData;
        int size = romData.length;

        cartNumberOfPages = size / 0x4000;
        if (cartNumberOfPages < 1) cartNumberOfPages = 1;
        if ((size % 0x4000) != 0) cartNumberOfPages++;

        cartPages = new byte[cartNumberOfPages][0x4000];

        for (int i = 0; i < size; i += 0x4000) {
            int page = i / 0x4000;
            int len = Math.min(0x4000, size - i);
            System.arraycopy(romData, i, cartPages[page], 0, len);
        }

        // pages auf cartPages umleiten für Paging-Register-Kompatibilität
        pages = cartPages;
        numberOfPages = cartNumberOfPages;

        cartRamPages = new byte[2][0x4000];
        ram = new byte[RAM_SIZE];
        applyMapping();
    }

    @Override
    public int readByte(int address) {
        address &= 0xFFFF;

        if (address < 0x4000) {
            return frames[0][address] & 0xFF;
        } else if (address < 0x8000) {
            return frames[1][address - 0x4000] & 0xFF;
        } else if (address < 0xC000) {
            return frames[2][address - 0x8000] & 0xFF;
        } else {
            // E000-FFFF mirrors the 8 KiB work RAM at C000-DFFF.
            return ram[address & (RAM_SIZE - 1)] & 0xFF;
        }
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        if (address < 0x8000) {
            return value;
        } else if (address < 0xC000) {
            if (!frameTwoRom) {
                frames[2][address - 0x8000] = (byte) value;
            }
        } else {
            // E000-FFFF mirrors C000-DFFF.  The mapper registers live in
            // this mirrored area, so update the mapper after the RAM write.
            ram[address & (RAM_SIZE - 1)] = (byte) value;
            if (address >= 0xFFFC) {
                page(address, value);
            }
        }

        return value;
    }

    protected void page(int address, int value) {
        switch (address) {
            case 0xFFFC:
                if ((value & 0x08) == 0x08) {
                    frameTwoRom = false;
                    cartRamPage = (value & 0x04) != 0 ? 1 : 0;
                    frames[2] = cartRamPages[cartRamPage];
                } else {
                    frameTwoRom = true;
                    int page2val = ram[0xFFFF - 0xE000] & 0xFF;
                    frames[2] = pages[page2val % numberOfPages];
                }
                break;

            case 0xFFFD:
                // Slot 0: nur wenn BIOS nicht aktiv
                if (!biosEnabled) {
                    frames[0] = pages[value % numberOfPages];
                }
                break;

            case 0xFFFE:
                frames[1] = pages[value % numberOfPages];
                break;

            case 0xFFFF:
                if (frameTwoRom) {
                    frames[2] = pages[value % numberOfPages];
                }
                break;
        }
        ram[address - 0xE000] = (byte) value;
    }

    public byte[] getMemory() {
        return ram;
    }

    public boolean isBiosEnabled() {
        return biosEnabled;
    }

    public boolean hasBios() {
        return biosPage != null;
    }

    public int readWord(int address) {
        return readByte(address) | (readByte(address + 1) << 8);
    }
}
