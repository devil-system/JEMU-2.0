/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Thomson TO8/TO8D Memory with Banking and Hardware Emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.to8;

import jemu.core.device.memory.Memory;

/** Thomson TO8/TO8D Memory with Banking and Hardware Emulation */
public class TO8Memory extends Memory {

    protected static final int ROM_BASE = 0;
    protected static final int MON_BASE = 16;
    protected static final int EXT_BASE = 20;
    protected static final int RAM_BASE = 21;

    public int[][] mem;
    protected int[] mapper;

    // Video Gate Array
    int ge7da, ge7db, ge7dc, ge7dd;
    int ge7e4, ge7e5, ge7e6, ge7e7;
    int baRAM;
    int baROM;
    int page_pt;
    int page_col;

    // Palette chip
    protected PalChip palChip = new PalChip();

    // 6846 Timer
    int port0;
    int prc;
    int crc;
    int timerCtl, timerLSB, timerMSB;

    // 6821 System PIA
    int ora, orb, ddra, ddrb, cra, crb;

    // 6821 Joystick PIA
    int ora2, orb2, ddra2, ddrb2, cra2, crb2;

    // FDC emulation (original behavior)
    protected int fdcTestProt = 0;

    // Mouse
    protected int mouseX = 0;
    protected int mouseY = 0;

    // Keyboard
    public boolean TO_keypressed = false;
    protected boolean[] key = new boolean[256];

    // Video dirty flags
    protected boolean[] dirty = new boolean[200];

    // Reference to computer
    public TO8 to8;

    // Sound device reference
    protected TO8Sound sound;

    public class PalChip {

        public int[] b = new int[16];
        public int[] gr = new int[16];

        public void update(int index) {
            if (to8 != null && to8.video != null) {
                to8.video.setColor(
                        index, gr[index] & 0x0F, (gr[index] & 0xF0) >> 4, b[index] & 0x0F);
            }
            setAllDirty();
        }
    }

    public TO8Memory(TO8 to8) {
        super("TO8 Memory", 0x10000);
        this.to8 = to8;

        mem = new int[85][0x1000];
        mapper = new int[16];

        for (int i = 0; i < 256; i++) {
            key[i] = false;
        }

        for (int j = 0; j < 85; j++) {
            for (int i = 0; i < 0x1000; i++) {
                mem[j][i] = 0x00;
            }
        }

        // Initial memory map
        mapper[0] = ROM_BASE;
        mapper[1] = ROM_BASE + 1;
        mapper[2] = ROM_BASE + 2;
        mapper[3] = ROM_BASE + 3;
        mapper[4] = 21;
        mapper[5] = 22;
        mapper[6] = 25;
        mapper[7] = 26;
        mapper[8] = 27;
        mapper[9] = 28;
        mapper[10] = 29;
        mapper[11] = 30;
        mapper[12] = 31;
        mapper[13] = 32;
        mapper[14] = 16;
        mapper[15] = 17;

        page_pt = 23;
        page_col = 21;
    }

    public void setSound(TO8Sound sound) {
        this.sound = sound;
    }

    @Override
    public void reset() {
        // Fill RAM with 0xFF
        for (int i = 0; i < 0xFFFF; i++) {
            int page = (i >> 12) & 0x0F;
            if (mapper[page] >= RAM_BASE) {
                mem[mapper[page]][i & 0xFFF] = 0xFF;
            }
        }

        prc = 0xFD;
        cra2 = 0xFF;
        ora2 = 0xFF;

        patchKey();

        ge7dc = 0;
        ge7e4 = 0;
        ge7e5 = 0;
        ge7e6 = 0;
        ge7e7 = 0;
        ge7da = 0;
        ge7db = 0;
        ge7dd = 0;
        baRAM = 0;
        baROM = 0;

        crc = 0;
        timerCtl = timerLSB = timerMSB = 0;
        ora = orb = ddra = ddrb = 0;
        cra = crb = 0;

        ddra2 = 0;
        ora2 = 0xFF;
        ddrb2 = 0;
        orb2 = 0xFF;
        cra2 = 0xC4;
        crb2 = 0xC4;

        fdcTestProt = 0;

        page_pt = 23;
        page_col = 21;

        port0 = 0x80;
        mem[16][0x7C0] = mem[18][0x7C0] = port0;
        mem[16][0x7C3] = mem[18][0x7C3] = prc;
        mem[16][0x7CC] = mem[18][0x7CC] = ora2;
        mem[16][0x7CD] = mem[18][0x7CD] = orb2;
        mem[16][0x7CE] = mem[18][0x7CE] = cra2;
        mem[16][0x7CF] = mem[18][0x7CF] = crb2;
        mem[16][0x7DC] = mem[18][0x7DC] = ge7dc;
        mem[16][0x7E5] = mem[18][0x7E5] = ge7e5;
        mem[16][0x7E7] = mem[18][0x7E7] = ge7e7;

        mem[mapper[6]][0x0FF] = 0;

        setAllDirty();
    }

    protected void patchKey() {
        mem[19][0x0A5] = 0x7E;
        mem[19][0x0A6] = 0xF0;
        mem[19][0x0A7] = 0xE5;
        mem[19][0x0F7] = 0x86;
        mem[19][0x124] = 0x86;
        mem[19][0x277] = 0x26;
        mem[19][0x2DA] = 0x2A;
        mem[19][0x24F] = 0x2D;
        mem[19][0x292] = 0x21;
        mem[19][0x287] = 0x5F;

        port0 = 0x80;
        mem[16][0x7C0] = mem[18][0x7C0] = port0;

        ora = ((ora & 0xFE) & (ddra ^ 0xFF)) | (ora & ddra);

        if ((cra & 4) == 4) {
            mem[16][0x7C8] = mem[18][0x7C8] = ora;
        }

        mem[19][0x125] = 0;
    }

    int e7c0ReadCount = 0;
    // ========================================================================
    // Memory read/write
    // ========================================================================

    @Override
    public int readByte(int address) {
        address &= 0xFFFF;
        int page = (address >> 12) & 0x0F;

        switch (address) {
            case 0xE7C0:
                return port0;
            case 0xE7C1:
                return crc;
            case 0xE7C3:
                return prc;
            case 0xE7C4:
                return 0;
            case 0xE7C5:
                return timerCtl;
            case 0xE7C6:
                return timerMSB;
            case 0xE7C7:
                return timerLSB;

            case 0xE7C8:
                return (cra & 0x04) != 0 ? ora : ddra;
            case 0xE7C9:
                return (crb & 0x04) != 0 ? orb : ddrb;
            case 0xE7CA:
                return cra;
            case 0xE7CB:
                return crb;

            case 0xE7CC:
                return (cra2 & 0x04) != 0 ? ora2 : ddra2;
            case 0xE7CD:
                return (crb2 & 0x04) != 0 ? orb2 : ddrb2;
            case 0xE7CE:
                return cra2;
            case 0xE7CF:
                return crb2;

            case 0xE7D0:
                if (mem[16][0x7D0] == 0x1B) {
                    fdcTestProt = 1;
                    mem[16][0x7D0] = mem[18][0x7D0] = 2;
                    return mem[16][0x7D0];
                } else if (fdcTestProt == 1) {
                    fdcTestProt = 2;
                    mem[16][0x7D3] = mem[18][0x7D3] = 0xFB;
                    mem[16][0x7D0] = mem[18][0x7D0] = 128;
                    return mem[16][0x7D0];
                } else if (fdcTestProt == 2) {
                    mem[16][0x7D3] = mem[18][0x7D3] = 0xF7;
                    mem[16][0x7D0] = mem[18][0x7D0] = 128;
                    return mem[16][0x7D0];
                }
                return mem[mapper[page]][address & 0xFFF] & 0xFF;

            case 0xE7D1:
                return mem[mapper[page]][address & 0xFFF] & 0xFF;
            case 0xE7D2:
                return 0;
            case 0xE7D3:
                return mem[mapper[page]][address & 0xFFF] & 0xFF;

            case 0xE7D4:
            case 0xE7D5:
            case 0xE7D6:
            case 0xE7D7:
            case 0xE7D8:
                return 0;

            case 0xE7DA:
                {
                    int index = ge7db >> 1;
                    int val;
                    if ((ge7db & 1) == 1) {
                        val = palChip.b[index];
                    } else {
                        val = palChip.gr[index];
                    }
                    ge7db = (ge7db + 1) & 0x1F;
                    return val;
                }

            case 0xE7DB:
                return ge7db;

            case 0xE7DC:
            case 0xE7DD:
            case 0xE7DE:
            case 0xE7DF:
            case 0xE7E0:
            case 0xE7E1:
            case 0xE7E2:
            case 0xE7E3:
                return 0xCC;

            case 0xE7E4:
                return ge7e4;
            case 0xE7E5:
                return ge7e5;
            case 0xE7E6:
                return ge7e6;
            case 0xE7E7:
                return (getRealValueGE7E7() & 0xFE) | (ge7e4 & 0x01);
        }

        return mem[mapper[page]][address & 0xFFF] & 0xFF;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;
        int page = (address >> 12) & 0x0F;

        if (mapper[page] >= RAM_BASE) {
            mem[mapper[page]][address & 0xFFF] = value;
            return value;
        }

        if (page == 0x0E) {
            writeHardware(address, value);
            return value;
        }

        if (((address & 0xFFFF) < 0x08) && ((ge7e6 & 0x20) == 0)) {
            baROM = address & 0x03;
            if ((prc & 0x04) != 0) {
                mapper[0] = baROM * 4;
                mapper[1] = baROM * 4 + 1;
                mapper[2] = baROM * 4 + 2;
                mapper[3] = baROM * 4 + 3;
            }
            return value;
        }

        if ((page < 0x04) && ((ge7e6 & 0x60) == 0x60) && (mapper[page] >= RAM_BASE)) {
            mem[mapper[page]][address & 0xFFF] = value;
            return value;
        }

        return value;
    }

    protected void writeHardware(int address, int value) {
        value &= 0xFF;

        switch (address) {
            case 0xE7C1:
                crc = value;
                if (((crc & 2) == 0) && ((prc & 0x20) == 0)) {
                    port0 |= 2;
                    mem[16][0x7C0] = mem[18][0x7C0] = port0;
                }
                mem[16][0x7C1] = mem[18][0x7C1] = crc;
                break;

            case 0xE7C3:
                if ((value & 0x01) == 0x00) {
                    mapper[4] = 21;
                    mapper[5] = 22;
                } else {
                    mapper[4] = 23;
                    mapper[5] = 24;
                }

                if ((value & 0x10) == 0x10) {
                    mapper[0xE] = 18;
                    mapper[0xF] = 19;
                } else {
                    mapper[0xE] = 16;
                    mapper[0xF] = 17;
                }

                if ((value & 0x04) == 0x04) {
                    int memoPrc = prc;
                    prc &= 0x04;
                    writeHardware(0xE7E6, ge7e6);
                    prc = memoPrc;
                } else {
                    mapper[0x0] = EXT_BASE;
                    mapper[0x1] = EXT_BASE;
                    mapper[0x2] = EXT_BASE;
                    mapper[0x3] = EXT_BASE;
                }

                if ((value & 0x20) == 0x20) {
                    value &= 0xF7;
                    value |= 8;

                    if ((prc & 0x20) == 0) {
                        port0 &= 0xFD;
                        mem[16][0x7C0] = mem[18][0x7C0] = port0;
                    }
                }

                prc = (prc & 0x82) | (value & 0x7D);
                mem[16][0x7C3] = mem[18][0x7C3] = prc;
                break;

            case 0xE7C5:
                timerCtl = value;
                mem[16][0x7C5] = mem[18][0x7C5] = timerCtl;
                break;

            case 0xE7C6:
                timerMSB = value;
                mem[16][0x7C6] = mem[18][0x7C6] = timerMSB;
                break;

            case 0xE7C7:
                timerLSB = value;
                mem[16][0x7C7] = mem[18][0x7C7] = timerLSB;
                break;

            case 0xE7C8:
                if ((cra & 4) == 4) {
                    ora = ((ora & (ddra ^ 0xFF)) | (value & ddra)) & 0xFF;
                    mem[16][0x7C8] = mem[18][0x7C8] = ora;
                } else {
                    ddra = value;
                    mem[16][0x7C8] = mem[18][0x7C8] = ddra;
                }
                break;

            case 0xE7C9:
                if ((crb & 4) == 4) {
                    orb = ((orb & (ddrb ^ 0xFF)) | (value & ddrb)) & 0xFF;
                    mem[16][0x7C9] = mem[18][0x7C9] = orb;
                } else {
                    ddrb = value;
                    mem[16][0x7C9] = mem[18][0x7C9] = ddrb;

                    if ((ge7e7 & 0x10) == 0x00) {
                        int tmp = ddrb & 0xF8;
                        baRAM = 2;
                        if (tmp == 0x08) {
                            baRAM = 2;
                        }
                        if (tmp == 0x10) {
                            baRAM = 3;
                        }
                        if (tmp == 0xE0) {
                            baRAM = 4;
                        }
                        if (tmp == 0xA0) {
                            baRAM = 5;
                        }
                        if (tmp == 0x60) {
                            baRAM = 6;
                        }
                        if (tmp == 0x20) {
                            baRAM = 7;
                        }

                        mapper[0xA] = 21 + baRAM * 4;
                        mapper[0xB] = 22 + baRAM * 4;
                        mapper[0xC] = 23 + baRAM * 4;
                        mapper[0xD] = 24 + baRAM * 4;
                        ge7e5 = baRAM;
                        mem[16][0x7E5] = ge7e5;
                        mem[18][0x7E5] = ge7e5;
                    }
                }
                break;

            case 0xE7CA:
                cra = (cra & 0xC0) | (value & 0x3F);
                mem[16][0x7CA] = mem[18][0x7CA] = cra;
                break;

            case 0xE7CB:
                crb = (crb & 0xC0) | (value & 0x3F);
                mem[16][0x7CB] = mem[18][0x7CB] = crb;
                break;

            case 0xE7CC:
                if ((cra2 & 4) == 4) {
                    ora2 = ((ora2 & (ddra2 ^ 0xFF)) | (value & ddra2)) & 0xFF;
                    mem[16][0x7CC] = mem[18][0x7CC] = ora2;
                } else {
                    ddra2 = value;
                    mem[16][0x7CC] = mem[18][0x7CC] = ddra2;
                }
                break;

            case 0xE7CD:
                if ((crb2 & 4) == 4) {
                    orb2 = ((orb2 & (ddrb2 ^ 0xFF)) | (value & ddrb2)) & 0xFF;
                    if (sound != null) {
                        sound.addEvent(to8.getCycleCount(), (orb2 & 0x3F) << 2);
                    }
                    mem[16][0x7CD] = mem[18][0x7CD] = orb2;
                } else {
                    ddrb2 = value;
                    mem[16][0x7CD] = mem[18][0x7CD] = ddrb2;
                }
                break;

            case 0xE7CE:
                cra2 = ((cra2 & 0xC0) | (value & 0x3F)) & 0xFF;
                mem[16][0x7CE] = mem[18][0x7CE] = cra2;
                mem[16][0x7CC] = mem[18][0x7CC] = ((cra2 & 4) == 4) ? ora2 : ddra2;
                break;

            case 0xE7CF:
                crb2 = ((crb2 & 0xC0) | (value & 0x3F)) & 0xFF;
                mem[16][0x7CF] = mem[18][0x7CF] = crb2;
                mem[16][0x7CD] = mem[18][0x7CD] = ((crb2 & 4) == 4) ? orb2 : ddrb2;
                break;

            case 0xE7D0:
                mem[16][0x7D0] = mem[18][0x7D0] = value;
                break;

            case 0xE7D8:
                break;

            case 0xE7DA:
                {
                    int index = ge7db >> 1;
                    if ((ge7db & 1) == 1) {
                        value = 0xE0 | (value & 0x0F);
                        palChip.b[index] = value;
                        palChip.update(index);
                    } else {
                        palChip.gr[index] = value;
                        palChip.update(index);
                    }
                    ge7db = (ge7db + 1) & 0x1F;
                    mem[16][0x7DB] = mem[18][0x7DB] = ge7db;
                    break;
                }

            case 0xE7DB:
                ge7db = value & 0x1F;
                mem[16][0x7DB] = mem[18][0x7DB] = ge7db;
                break;

            case 0xE7DC:
                ge7dc = value;
                if (to8.video != null) {
                    to8.video.setGraphicMode(value);
                }
                setAllDirty();
                break;

            case 0xE7DD:
                ge7dd = value;
                if (to8.video != null) {
                    to8.video.setBorder(ge7dd & 0x0F);
                }
                page_pt = 23 + (ge7dd >> 6) * 4;
                page_col = 21 + (ge7dd >> 6) * 4;
                mem[16][0x7DD] = mem[18][0x7DD] = ge7dd;
                setAllDirty();
                break;

            case 0xE7E4:
                ge7e4 = value;
                break;

            case 0xE7E5:
                baRAM = value & 0x1F;
                if (baRAM < 16) {
                    mapper[0xA] = 21 + baRAM * 4;
                    mapper[0xB] = 22 + baRAM * 4;
                    mapper[0xC] = 23 + baRAM * 4;
                    mapper[0xD] = 24 + baRAM * 4;
                } else {
                    mapper[0xA] = EXT_BASE;
                    mapper[0xB] = EXT_BASE;
                    mapper[0xC] = EXT_BASE;
                    mapper[0xD] = EXT_BASE;
                }
                ge7e5 = baRAM;
                mem[16][0x7E5] = ge7e5;
                mem[18][0x7E5] = ge7e5;
                break;

            case 0xE7E6:
                if ((value & 0x20) == 0x20) {
                    int bank = value & 0x1F;
                    if (bank < 16) {
                        mapper[0x0] = 2 + 21 + bank * 4;
                        mapper[0x1] = 3 + 21 + bank * 4;
                        mapper[0x2] = 0 + 21 + bank * 4;
                        mapper[0x3] = 1 + 21 + bank * 4;
                    } else {
                        mapper[0x0] = EXT_BASE;
                        mapper[0x1] = EXT_BASE;
                        mapper[0x2] = EXT_BASE;
                        mapper[0x3] = EXT_BASE;
                    }
                } else if ((prc & 0x04) == 0x04) {
                    mapper[0x0] = baROM * 4;
                    mapper[0x1] = baROM * 4 + 1;
                    mapper[0x2] = baROM * 4 + 2;
                    mapper[0x3] = baROM * 4 + 3;
                } else {
                    mapper[0x0] = EXT_BASE;
                    mapper[0x1] = EXT_BASE;
                    mapper[0x2] = EXT_BASE;
                    mapper[0x3] = EXT_BASE;
                }
                ge7e6 = value;
                mem[16][0x7E6] = ge7e6;
                mem[18][0x7E6] = ge7e6;
                break;

            case 0xE7E7:
                ge7e7 = (value & 0x5F) | (ge7e7 & 0xA0);
                mem[16][0x7E7] = mem[18][0x7E7] = ge7e7;
                break;

            default:
                if (address >= 0xE7C2 && address < 0xE800) {
                    mem[16][address & 0xFFF] = mem[18][address & 0xFFF] = value;
                }
                break;
        }
    }

    // ========================================================================
    // GE7E7 calculation
    // ========================================================================
    protected int getRealValueGE7E7() {
        int lp4 = ge7e7 | 0xA0;

        long spotPos = to8.getCPU().getCycles() - to8.getScreenClock() - 3;

        if (((spotPos / 64) & 1) == 1) {
            spotPos += 2;
        }

        long spotLine = spotPos / 64;
        if (spotLine < 56 || spotLine >= 256) {
            lp4 &= 0x7F;
        }

        long spotCol = spotPos % 64;
        if (spotCol < 12 || spotCol >= 52) {
            lp4 &= 0xDF;
        }

        return lp4;
    }

    // ========================================================================
    // Timer/VBL
    // ========================================================================
    public boolean doVBL(int vbl) {
        int timerDiv = ((timerLSB & 0xFF) / 10) + 1;
        boolean timerFired = (vbl % timerDiv) == 0;

        // Lösche Timer-Flag vom letzten Frame
        port0 &= 0xFE;

        if (timerFired) {
            port0 |= 1;
        }

        mem[16][0x7C0] = mem[18][0x7C0] = port0;

        return true;
    }

    public void doVBLEnd() {
        // Timer-Flag wird jetzt in doVBL() gelöscht
        //    port0 &= 0xFE;
        //    mem[16][0x7C0] = mem[18][0x7C0] = port0;
    }

    public synchronized void mouseMove() {
        port0 &= 0x7F;
        mem[16][0x7C0] = mem[18][0x7C0] = port0;
    }

    public synchronized void mouseUpdate() {
        port0 |= 0x80;
        mem[16][0x7C0] = mem[18][0x7C0] = port0;
    }

    public synchronized int getPort0() {
        return port0;
    }

    public int getTimerLSB() {
        return timerLSB;
    }

    // ========================================================================
    // Keyboard
    // ========================================================================
    public void setKey(int code) {
        key[code] = true;
        mem[19][0x00F8] = code;

        ora = ((ora | 1) & (ddra ^ 0xFF)) | (ora & ddra);

        if ((cra & 4) == 4) {
            mem[16][0x7C8] = mem[18][0x7C8] = ora;
        }

        port0 |= 2;
        mem[16][0x7C0] = mem[18][0x7C0] = port0;

        TO_keypressed = true;
    }

    public void remKey(int code) {
        key[code] = false;
        if (code == mem[19][0x00F8]) {
            ora = ((ora & 0xFE) & (ddra ^ 0xFF)) | (ora & ddra);

            if ((cra & 4) == 4) {
                mem[16][0x7C8] = mem[18][0x7C8] = ora;
            }
        }
        TO_keypressed = true;
    }

    // ========================================================================
    // Joystick
    // ========================================================================
    public void setJoy(int code) {
        switch (code) {
            case 1:
                ora2 &= 0xFE;
                break;
            case 3:
                ora2 &= 0xF7;
                break;
            case 2:
                ora2 &= 0xFB;
                break;
            case 4:
                ora2 &= 0xFD;
                break;
            case 5:
                orb2 &= 0xBF;
                cra2 &= 0x7F;
                break;
        }
        if ((cra2 & 4) == 4) {
            mem[16][0x7CC] = mem[18][0x7CC] = ora2;
        }
        if ((crb2 & 4) == 4) {
            mem[16][0x7CD] = mem[18][0x7CD] = orb2;
        }
        mem[16][0x7CE] = mem[18][0x7CE] = cra2;
    }

    public void remJoy(int code) {
        switch (code) {
            case 1:
                ora2 |= 0x01;
                break;
            case 3:
                ora2 |= 0x08;
                break;
            case 2:
                ora2 |= 0x04;
                break;
            case 4:
                ora2 |= 0x02;
                break;
            case 5:
                orb2 |= 0x40;
                cra2 |= 0x80;
                break;
        }
        if ((cra2 & 4) == 4) {
            mem[16][0x7CC] = mem[18][0x7CC] = ora2;
        }
        if ((crb2 & 4) == 4) {
            mem[16][0x7CD] = mem[18][0x7CD] = orb2;
        }

        mem[16][0x7CE] = mem[18][0x7CE] = cra2;
    }

    // ========================================================================
    // ROM Loading
    // ========================================================================
    public void loadROM(int startBank, int endBank, byte[] data) {
        if (data == null || data.length == 0) {
            System.err.println(
                    "Warning: ROM data is null/empty for banks " + startBank + "-" + endBank);
            return;
        }
        int offset = 0;
        for (int bank = startBank; bank <= endBank && offset < data.length; bank++) {
            for (int i = 0; i < 0x1000 && offset < data.length; i++) {
                mem[bank][i] = data[offset++] & 0xFF;
            }
        }
    }

    // ========================================================================
    // Video Memory Access
    // ========================================================================
    public int readPoint(int address) {
        int page = (address & 0x1000) >> 12;
        return mem[page + page_pt][address & 0xFFF];
    }

    public int readColor(int address) {
        int page = (address & 0x1000) >> 12;
        return mem[page + page_col][address & 0xFFF];
    }

    public int getPaletteColor(int index) {
        return palChip.gr[index & 0x0F] | ((palChip.b[index & 0x0F] & 0x0F) << 8);
    }

    // ========================================================================
    // Dirty Flags
    // ========================================================================
    public void setAllDirty() {
        for (int i = 0; i < 200; i++) {
            dirty[i] = true;
        }
    }

    public boolean isDirty(int line) {
        boolean result = dirty[line];
        dirty[line] = false;
        return result;
    }

    // ========================================================================
    // Mouse
    // ========================================================================
    public int getMouseX() {
        return mouseX;
    }

    public int getMouseY() {
        return mouseY;
    }

    public void setMouseXY(int x, int y) {
        mouseX = x;
        mouseY = y;
    }

    public void mouseButtons(int buttons) {
        ora2 = (((ora2 & 0xFC) | (~buttons & 3)) & (ddrb2 ^ 0xFF)) | (ora2 & ddrb2);
        prc = (prc & 0xFD) | ((buttons & 1) << 1);
        mem[16][0x7C3] = mem[18][0x7C3] = prc;
    }

    public void orGE7E7(int val) {
        ge7e7 = val | ge7e7;
        mem[16][0x7E7] = mem[18][0x7E7] = ge7e7;
    }

    public void andGE7E7(int val) {
        ge7e7 = val & ge7e7;
        mem[16][0x7E7] = mem[18][0x7E7] = ge7e7;
    }
}
