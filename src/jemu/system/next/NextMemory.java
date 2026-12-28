/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Next 2 MB RAM, eight independent 8K MMU windows and +3 legacy paging.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.next;

import java.util.Arrays;
import jemu.system.spectrum128k.Memory128k;

/** Next 2 MB RAM, eight independent 8K MMU windows and +3 legacy paging. */
public final class NextMemory extends Memory128k {
    private final int[] mmu = new int[8];
    private byte[] bootROM;
    private boolean boot;
    private boolean configuration;
    private int configPage, divControl, ramHigh;
    private boolean divAuto, divPending;
    private byte[] divROM = new byte[8192];
    private final byte[] divRAM = new byte[131072];
    private final byte[][] altROM = new byte[2][16384];
    private int layerAccess, layerBank = 9, altControl;

    public NextMemory() {
        ramBanks = new byte[112][16384]; // 1792K application SRAM; remaining 256K is ROM/divMMC.
        plus3Mode = true;
        resetMMU();
    }

    public void resetMMU() {
        int[] defaults = {255, 255, 10, 11, 4, 5, 0, 1};
        System.arraycopy(defaults, 0, mmu, 0, 8);
        port7FFD = port1FFD = currentRomBank = ramHigh = 0;
        layerAccess = 0;
        boot = bootROM != null;
        configuration = boot;
        configPage = divControl = altControl = 0;
        divAuto = divPending = false;
    }

    void softReset() {
        boolean config = configuration;
        int alt = altControl;
        resetMMU();
        configuration = config;
        boot = config && bootROM != null;
        altControl = (alt & 15) | ((alt & 15) << 4);
    }

    public void setBootROM(byte[] bytes) {
        bootROM = bytes;
        boot = bytes != null;
    }

    public void endBoot() {
        boot = false;
        configuration = false;
    }

    public void machineType(int value) {
        boot = false;
        if ((value & 7) == 7) configuration = true;
        else if ((value & 7) != 0) configuration = false;
    }

    boolean configActive() {
        return configuration;
    }

    int romMapping() {
        return 8
                | ((ramHigh & 1) << 7)
                | ((port7FFD & 7) << 4)
                | ((port1FFD & 1) << 2)
                | ((port1FFD & 4) >>> 1)
                | ((port1FFD & 1) != 0 ? ((port1FFD >>> 1) & 1) : ((port7FFD >>> 4) & 1));
    }

    void clearMapRAM() {
        divControl &= ~64;
    }

    void clearAutomap() {
        divAuto = divPending = false;
    }

    private boolean divMapped() {
        return divAuto || (divControl & 128) != 0;
    }

    private boolean rom3Gate(int pc) {
        if (boot || configuration || mmu[pc >>> 13] != 255) return false;
        return (altControl & 0xc0) == 0x80
                ? ((altControl & 0x30) != 0 ? (altControl & 0x20) != 0 : (currentRomBank & 1) != 0)
                : currentRomBank == 3;
    }

    void altControl(int value) {
        altControl = value;
    }

    private int altBank() {
        return (altControl & 0x20) != 0 ? 1 : (altControl & 0x10) != 0 ? 0 : currentRomBank & 1;
    }

    // FPGA automap traps are driven by instruction fetches, never data reads.
    // Delayed traps and the off-area switch maps after the opcode read.
    void beforeM1(int pc, int[] r) {
        if (boot || configuration || (r[0x0a] & 16) == 0) {
            clearAutomap();
            return;
        }
        if (divPending) {
            divAuto = true;
            divPending = false;
        }
        if (divAuto) return;
        int bit = (pc < 0x40 && (pc & 7) == 0) ? 1 << (pc >>> 3) : 0;
        if ((r[0xb8] & bit) != 0) {
            if ((r[0xb9] & bit) == 0 && !rom3Gate(pc)) return;
            if ((r[0xba] & bit) != 0) divAuto = true;
            else divPending = true;
        } else if (rom3Gate(pc)) {
            int ep =
                    pc == 0x04c6 ? 4 : pc == 0x0562 ? 8 : pc == 0x04d7 ? 16 : pc == 0x056a ? 32 : 0;
            if ((r[0xbb] & ep) != 0) divPending = true;
            else if (pc >= 0x3d00 && pc <= 0x3dff && (r[0xbb] & 128) != 0) divAuto = true;
        }
    }

    void afterM1(int pc, int[] r) {
        if (pc >= 0x1ff8 && pc <= 0x1fff && (r[0xbb] & 64) != 0) clearAutomap();
        else if (divPending) {
            divPending = false;
            divAuto = true;
        }
    }

    public void configPage(int value) {
        configPage = value & 127;
    }

    public void divROM(byte[] bytes) {
        divROM = bytes;
    }

    public void divControl(int value) {
        divControl = (value & 0x8f) | ((divControl | value) & 64);
    }

    public int divControl() {
        return divControl;
    }

    void highPaging(int value) {
        ramHigh = value & 15;
        int bank = (ramHigh << 3) | (port7FFD & 7);
        map(6, bank * 2);
        map(7, bank * 2 + 1);
    }

    public void selectROM(int value) {
        if ((value & 4) == 0) port7FFD = (port7FFD & ~16) | ((value & 1) << 4);
        port1FFD = (port1FFD & ~7) | ((value & 2) << 1) | (value & 1) << 1 | ((value >>> 2) & 1);
        updateRomBank();
        if ((value & 8) != 0) {
            ramHigh = value >>> 7;
            port7FFD = (port7FFD & ~7) | ((value >>> 4) & 7);
            int bank = (port7FFD & 7) | (ramHigh << 3);
            map(6, bank * 2);
            map(7, bank * 2 + 1);
        }
    }

    private byte[] configBacking() {
        if (configPage < 4) return romBanks[configPage];
        if (configPage == 4) return divROM;
        if (configPage == 6 || configPage == 7) return altROM[configPage - 6];
        if (configPage >= 16) return ramBanks[configPage - 16];
        return null;
    }

    public void map(int slot, int page) {
        mmu[slot & 7] = page & 255;
    }

    public int page(int slot) {
        return mmu[slot & 7];
    }

    public int physical(int address) {
        int b = address >>> 14;
        return b < ramBanks.length ? ramBanks[b][address & 16383] & 255 : 255;
    }

    public void physicalWrite(int address, int value) {
        int b = address >>> 14;
        if (b < ramBanks.length) ramBanks[b][address & 16383] = (byte) value;
    }

    @Override
    public byte[] getRamBank(int bank) {
        return ramBanks[bank];
    }

    @Override
    public byte[] getScreenBank(int bank) {
        return getRamBank(bank);
    }

    public void setLayerAccess(int value, int bank) {
        layerAccess = value;
        layerBank = bank & 127;
    }

    @Override
    public void setPaging(int value) {
        super.setPaging(value);
        if ((port1FFD & 1) == 0) {
            map(0, 255);
            map(1, 255);
            map(6, ((value & 7) | (ramHigh << 3)) * 2);
            map(7, ((value & 7) | (ramHigh << 3)) * 2 + 1);
        }
    }

    @Override
    public void setPlus3Paging(int value) {
        int previous = port1FFD;
        super.setPlus3Paging(value);
        if ((value & 1) != 0)
            for (int i = 0; i < 4; i++) {
                int bank = SPECIAL_PAGING[(value >>> 1) & 3][i];
                map(i * 2, bank * 2);
                map(i * 2 + 1, bank * 2 + 1);
            }
        else {
            if ((previous & 1) != 0) {
                map(2, 10);
                map(3, 11);
                map(4, 4);
                map(5, 5);
            }
            setPaging(port7FFD);
        }
    }

    @Override
    public int readByte(int address) {
        int a = address & 65535;
        if (a < 16384 && (layerAccess & 4) != 0) return physical(layerAddress(a));
        if (a < 16384 && boot) return bootROM[a & 8191] & 255;
        if (a < 16384 && configuration) {
            if (configPage >= 8 && configPage < 16)
                return divRAM[(configPage - 8) * 16384 + a] & 255;
            byte[] b = configBacking();
            return b != null && a < b.length ? b[a] & 255 : 255;
        }
        if (a < 16384 && divMapped()) {
            if (a >= 8192) return divRAM[(divControl & 15) * 8192 + (a & 8191)] & 255;
            return (divControl & 64) != 0 ? divRAM[3 * 8192 + a] & 255 : divROM[a] & 255;
        }
        int p = mmu[a >>> 13];
        if (a < 16384 && p == 255)
            return ((altControl & 0xc0) == 0x80 ? altROM[altBank()] : romBanks[currentRomBank])
                            [a & 16383]
                    & 255;
        return physical((p << 13) | (a & 8191));
    }

    @Override
    public int writeByte(int address, int value) {
        int a = address & 65535;
        if (a < 16384 && configuration) {
            if (configPage >= 8 && configPage < 16)
                divRAM[(configPage - 8) * 16384 + a] = (byte) value;
            else {
                byte[] b = configBacking();
                if (b != null && a < b.length) b[a] = (byte) value;
            }
        } else if (a < 16384 && divMapped()) {
            if (a >= 8192 && !((divControl & 64) != 0 && (divControl & 15) == 3))
                divRAM[(divControl & 15) * 8192 + (a & 8191)] = (byte) value;
        } else if (a < 16384 && (layerAccess & 1) != 0) physicalWrite(layerAddress(a), value);
        else if (a < 16384 && mmu[a >>> 13] == 255 && (altControl & 0xc0) == 0xc0)
            altROM[altBank()][a] = (byte) value;
        else {
            int p = mmu[a >>> 13];
            if (!(a < 16384 && p == 255)) physicalWrite((p << 13) | (a & 8191), value);
        }
        return value & 255;
    }

    private int layerAddress(int a) {
        return ((layerBank + ((layerAccess >>> 6) & 3)) << 14) + (a & 16383);
    }
}
