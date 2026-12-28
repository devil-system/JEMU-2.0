/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      GBA Backup storage (SRAM, EEPROM, Flash).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gba;

/**
 * GBA Backup storage (SRAM, EEPROM, Flash). Handles SRAM (32KB), Flash64 (64KB), Flash128 (128KB),
 * EEPROM 4K/64K.
 */
public class GBABackup {

    private static final int SRAM_SIZE = 0x8000;
    private static final int FLASH64_SIZE = 0x10000;
    private static final int FLASH128_SIZE = 0x20000;
    private static final int EEPROM_4K_SIZE = 0x0200;
    private static final int EEPROM_64K_SIZE = 0x2000;

    // Flash states
    private static final int FLASH_READY = 0;
    private static final int FLASH_CMD1 = 1;
    private static final int FLASH_CMD2 = 2;
    private static final int FLASH_ERASE = 3;
    private static final int FLASH_WRITE = 4;
    private static final int FLASH_BANK = 5;

    private db.BackupType type = db.BackupType.BACKUP_NONE;
    private byte[] data = new byte[0];
    private boolean dirty = false;

    // Flash state
    private int flashState = FLASH_READY;
    private boolean flashIdentity = false;
    private int flashBank = 0;

    // EEPROM state
    private static final int EEPROM_READY = 0;
    private static final int EEPROM_CMD = 1;
    private static final int EEPROM_ADDR = 2;
    private static final int EEPROM_WRITE = 3;
    private static final int EEPROM_READ = 4;
    private static final int EEPROM_TRAILING = 5;
    private static final int EEPROM_END = 6;

    private int eepromState = EEPROM_READY;
    private int eepromCmd = 0;
    private long eepromAddress = 0;
    private long eepromData = 0;
    private int eepromTransferLen = 0;
    private int eepromAddrLen = 0;

    public void setType(db.BackupType t) {
        this.type = t;
        switch (t) {
            case BACKUP_SRAM:
                data = new byte[SRAM_SIZE];
                break;
            case BACKUP_FLASH64:
                data = new byte[FLASH64_SIZE];
                break;
            case BACKUP_FLASH128:
                data = new byte[FLASH128_SIZE];
                break;
            case BACKUP_EEPROM_4K:
                data = new byte[EEPROM_4K_SIZE];
                eepromAddrLen = 6;
                break;
            case BACKUP_EEPROM_64K:
                data = new byte[EEPROM_64K_SIZE];
                eepromAddrLen = 14;
                break;
            default:
                data = new byte[0];
                break;
        }
        for (int i = 0; i < data.length; i++) data[i] = (byte) 0xFF;
        dirty = false;
    }

    public void reset() {
        flashState = FLASH_READY;
        flashIdentity = false;
        flashBank = 0;
        eepromState = EEPROM_READY;
        eepromTransferLen = 0;
    }

    public int read(int addr) {
        switch (type) {
            case BACKUP_SRAM:
                addr &= (SRAM_SIZE - 1);
                return data.length > addr ? (data[addr] & 0xFF) : 0xFF;
            case BACKUP_FLASH64:
            case BACKUP_FLASH128:
                return readFlash(addr);
            case BACKUP_EEPROM_4K:
            case BACKUP_EEPROM_64K:
                return readEEPROM();
            default:
                return 0xFF;
        }
    }

    public int readEEPROM8() {
        return 1;
    }

    public int readEEPROM16() {
        return readEEPROM();
    }

    public int readEEPROM32() {
        return 0x00010001;
    }

    public void write(int addr, int val) {
        switch (type) {
            case BACKUP_SRAM:
                addr &= (SRAM_SIZE - 1);
                if (addr < data.length) writeDataByte(addr, val);
                break;
            case BACKUP_FLASH64:
            case BACKUP_FLASH128:
                writeFlash(addr, val);
                break;
            case BACKUP_EEPROM_4K:
            case BACKUP_EEPROM_64K:
                writeEEPROM(val & 1);
                break;
            default:
                break;
        }
    }

    // -------------------------------------------------------------------------
    // Flash
    // -------------------------------------------------------------------------

    private int readFlash(int addr) {
        addr &= 0xFFFF;
        if (flashIdentity) {
            if (addr == 0) return (type == db.BackupType.BACKUP_FLASH64) ? 0x32 : 0x62;
            if (addr == 1) return (type == db.BackupType.BACKUP_FLASH64) ? 0x1B : 0x13;
        }
        int off = addr + flashBank * FLASH64_SIZE;
        return (off < data.length) ? (data[off] & 0xFF) : 0xFF;
    }

    private void writeFlash(int addr, int val) {
        addr &= 0xFFFF;
        switch (flashState) {
            case FLASH_READY:
                if (addr == 0x5555 && val == 0xAA) flashState = FLASH_CMD1;
                break;
            case FLASH_CMD1:
                if (addr == 0x2AAA && val == 0x55) flashState = FLASH_CMD2;
                else flashState = FLASH_READY;
                break;
            case FLASH_CMD2:
                flashState = FLASH_READY;
                switch (val) {
                    case 0x90:
                        flashIdentity = true;
                        break;
                    case 0xF0:
                        flashIdentity = false;
                        break;
                    case 0x80:
                        flashState = FLASH_ERASE;
                        break;
                    case 0xA0:
                        flashState = FLASH_WRITE;
                        break;
                    case 0xB0:
                        if (type == db.BackupType.BACKUP_FLASH128) flashState = FLASH_BANK;
                        break;
                }
                break;
            case FLASH_ERASE:
                flashState = FLASH_READY;
                if (addr == 0x5555 && val == 0x10) {
                    // Chip erase
                    for (int i = 0; i < data.length; i++) writeDataByte(i, 0xFF);
                } else if ((addr & 0xF000) == addr && val == 0x30) {
                    // Sector erase
                    int off = (addr & 0xF000) + flashBank * FLASH64_SIZE;
                    for (int i = 0; i < 0x1000 && off + i < data.length; i++)
                        writeDataByte(off + i, 0xFF);
                }
                break;
            case FLASH_WRITE:
                {
                    int off = addr + flashBank * FLASH64_SIZE;
                    if (off < data.length) writeDataByte(off, val);
                    flashState = FLASH_READY;
                    break;
                }
            case FLASH_BANK:
                if (addr == 0) flashBank = val & 1;
                flashState = FLASH_READY;
                break;
        }
    }

    // -------------------------------------------------------------------------
    // EEPROM (serial bit-bang interface)
    // -------------------------------------------------------------------------

    private int readEEPROM() {
        if (eepromCmd == 3 && eepromState == EEPROM_READ) {
            if (eepromTransferLen < 4) {
                eepromTransferLen++;
                return 0; // junk bits
            }
            boolean bit = (eepromData >> 63) != 0;
            eepromData <<= 1;
            eepromTransferLen++;
            if (eepromTransferLen >= 4 + 64) {
                eepromTransferLen = 0;
                eepromState = EEPROM_READY;
            }
            return bit ? 1 : 0;
        }
        return 1;
    }

    private void writeEEPROM(int bit) {
        switch (eepromState) {
            case EEPROM_READY:
                eepromState = EEPROM_CMD;
                eepromCmd = bit & 1;
                eepromTransferLen = 1;
                break;
            case EEPROM_CMD:
                eepromCmd = (eepromCmd << 1) | bit;
                eepromTransferLen++;
                if (eepromTransferLen >= 2) {
                    eepromTransferLen = 0;
                    eepromAddress = 0;
                    eepromState = EEPROM_ADDR;
                }
                break;
            case EEPROM_ADDR:
                eepromAddress = (eepromAddress << 1) | bit;
                eepromTransferLen++;
                if (eepromTransferLen >= eepromAddrLen) {
                    eepromAddress = (eepromAddress * 8) & (data.length - 1);
                    eepromTransferLen = 0;
                    if (eepromCmd == 3) { // read command: 11 + address + trailing bit
                        eepromData = 0;
                        int base = (int) eepromAddress;
                        for (int i = 0; i < 8 && base + i < data.length; i++) {
                            eepromData = (eepromData << 8) | (data[base + i] & 0xFF);
                        }
                        eepromState = EEPROM_TRAILING;
                    } else if (eepromCmd
                            == 2) { // write command: 10 + address + 64 data bits + trailing bit
                        eepromData = 0;
                        eepromState = EEPROM_TRAILING;
                    } else {
                        eepromState = EEPROM_READY;
                    }
                }
                break;
            case EEPROM_TRAILING:
                eepromTransferLen = 0;
                eepromState = (eepromCmd == 3) ? EEPROM_READ : EEPROM_WRITE;
                break;
            case EEPROM_WRITE:
                eepromData = (eepromData << 1) | bit;
                eepromTransferLen++;
                if (eepromTransferLen >= 64) {
                    int base = (int) eepromAddress;
                    for (int i = 0; i < 8 && base + i < data.length; i++) {
                        writeDataByte(base + i, (int) (eepromData >> (56 - 8 * i)));
                    }
                    eepromTransferLen = 0;
                    eepromState = EEPROM_END;
                }
                break;
            case EEPROM_END:
                eepromState = EEPROM_READY;
                break;
        }
    }

    private void writeDataByte(int offset, int value) {
        byte v = (byte) value;
        if (data[offset] != v) {
            data[offset] = v;
            dirty = true;
        }
    }

    public void writeEEPROM8(int val) {
        // EEPROM is clocked through 16-bit DMA transfers only.
    }

    public void writeEEPROM16(int val) {
        writeEEPROM(val & 1);
    }

    public void writeEEPROM32(int val) {
        // EEPROM is not clocked by 32-bit writes on the cartridge bus.
    }

    public db.BackupType getType() {
        return type;
    }

    public boolean hasStorage() {
        return data.length > 0;
    }

    public boolean isDirty() {
        return dirty;
    }

    public void clearDirty() {
        dirty = false;
    }

    public byte[] getData() {
        return data;
    }

    public void setData(byte[] d) {
        if (d != null && data.length > 0) {
            System.arraycopy(d, 0, data, 0, Math.min(d.length, data.length));
            dirty = false;
        }
    }
}
