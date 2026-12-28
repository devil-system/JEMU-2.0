/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the GBAIO Registers hardware component for Game Boy Advance.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.gba;

public class GBAIORegisters {

    // ==================== DISPLAY REGISTERS ====================
    public int dispcnt = 0x0080; // 0x000-0x001
    public int greenswp = 0; // 0x002-0x003
    public int dispstat = 0; // 0x004-0x005
    public int vcount = 0; // 0x006-0x007

    // ==================== BG REGISTERS ====================
    public int[] bgcnt = new int[4]; // 0x008-0x00F
    public int[] bghofs = new int[4]; // 0x010-0x01F (write-only)
    public int[] bgvofs = new int[4]; // 0x010-0x01F (write-only)

    // Affine BG parameters (BG2=index 0, BG3=index 1)
    public int[] bgpa = new int[2]; // 0x020/0x030
    public int[] bgpb = new int[2]; // 0x022/0x032
    public int[] bgpc = new int[2]; // 0x024/0x034
    public int[] bgpd = new int[2]; // 0x026/0x036
    public int[] bgx = new int[2]; // 0x028/0x038 (28-bit signed)
    public int[] bgy = new int[2]; // 0x02C/0x03C (28-bit signed)

    // ==================== WINDOW REGISTERS ====================
    public int[] winh = new int[2]; // 0x040-0x043 (write-only)
    public int[] winv = new int[2]; // 0x044-0x047 (write-only)
    public int winin = 0; // 0x048-0x049
    public int winout = 0; // 0x04A-0x04B

    // ==================== EFFECTS REGISTERS ====================
    public int mosaic = 0; // 0x04C-0x04D (write-only)
    public int bldcnt = 0; // 0x050-0x051
    public int bldalpha = 0; // 0x052-0x053
    public int bldy = 0; // 0x054 (write-only)

    // ==================== SOUND REGISTERS ====================
    public int sound1cntL = 0; // 0x060
    public int sound1cntH = 0; // 0x062-0x063
    public int sound1cntX = 0; // 0x064-0x065
    public int sound2cntL = 0; // 0x068-0x069
    public int sound2cntH = 0; // 0x06C-0x06D
    public int sound3cntL = 0; // 0x070
    public int sound3cntH = 0; // 0x072-0x073
    public int sound3cntX = 0; // 0x074-0x075
    public int sound4cntL = 0; // 0x078-0x079
    public int sound4cntH = 0; // 0x07C-0x07D
    public int soundcntL = 0; // 0x080-0x081
    public int soundcntH = 0; // 0x082-0x083
    public int soundcntX = 0; // 0x084
    public int soundbias = 0x0200; // 0x088-0x089
    public byte[][] waveram = new byte[2][16]; // 0x090-0x09F

    // ==================== DMA REGISTERS ====================
    public int[] dmaSad = new int[4];
    public int[] dmaDad = new int[4];
    public int[] dmaCnt = new int[4];
    public int[] dmaCtl = new int[4];

    // ==================== TIMER REGISTERS ====================
    public int[] tmcntL = new int[4]; // Reload values (write) / Counter values (read)
    public int[] tmcntH = new int[4]; // Timer control

    // ==================== INPUT REGISTERS ====================
    public int keyinput = 0x3FF; // 0x130-0x131
    public int keycnt = 0; // 0x132-0x133

    // ==================== SERIAL REGISTERS ====================
    public int siocnt = 0; // 0x128-0x129
    public int rcnt = 0; // 0x134-0x135
    public int siodataA = 0xFFFF;
    public int siodataB = 0xFFFF;
    public int siodataC = 0xFFFF;
    public int siodataD = 0xFFFF;
    public int siodata8 = 0xFFFF;
    private int sioShiftClockExternal = 0;
    private int sioShiftClockDivider = 0x40;
    private int siocnt0Data = 0x0C;
    private boolean sioTransferStarted = false;
    private int sioMultiplayerNumber = 0;
    private boolean sioCommError = false;
    private int sioBaudRate = 0;
    private boolean sioUartCTS = false;
    private int sioUartMisc = 0;
    private int sioUartFIFO = 0;
    private int siocntIRQ = 0;
    private int siocntMode = 0;
    private boolean sioUartRecvEnable = false;
    private boolean sioUartSendEnable = false;
    private boolean sioUartParityEnable = false;
    private boolean sioUartFifoEnable = false;
    private int rcntMode = 0;
    private boolean rcntIRQ = false;
    private int rcntDataBits = 0;
    private int rcntDataBitFlow = 0;
    private int shiftClocks = 0;
    private int serialBitsShifted = 0;

    // ==================== INTERRUPT/SYSTEM REGISTERS ====================
    public int ie = 0; // 0x200-0x201
    public int ifl = 0; // 0x202-0x203 (IF - interrupt flags)
    public int ime = 0; // 0x208
    public int waitcnt = 0; // 0x204-0x205
    public int postflg = 0; // 0x300
    public int haltcnt = 0; // 0x301

    private final GBAMemory memory;

    public GBAIORegisters(GBAMemory memory) {
        this.memory = memory;
        reset();
    }

    private void flushPPUForDisplayWrite(int addr) {
        if (addr <= 0x055 && (addr < 0x004 || addr > 0x007) && memory.ppu != null) {
            memory.ppu.flushForStateChange();
        }
    }

    public void reset() {
        dispcnt = 0x0080;
        greenswp = 0;
        dispstat = 0;
        vcount = 0;

        for (int i = 0; i < 4; i++) {
            bgcnt[i] = 0;
            bghofs[i] = 0;
            bgvofs[i] = 0;
        }

        bgpa[0] = 0x0100;
        bgpd[0] = 0x0100;
        bgpa[1] = 0x0100;
        bgpd[1] = 0x0100;
        bgpb[0] = 0;
        bgpc[0] = 0;
        bgpb[1] = 0;
        bgpc[1] = 0;
        bgx[0] = 0;
        bgy[0] = 0;
        bgx[1] = 0;
        bgy[1] = 0;

        winh[0] = 0;
        winh[1] = 0;
        winv[0] = 0;
        winv[1] = 0;
        winin = 0;
        winout = 0;

        mosaic = 0;
        bldcnt = 0;
        bldalpha = 0;
        bldy = 0;

        sound1cntL = 0;
        sound1cntH = 0;
        sound1cntX = 0;
        sound2cntL = 0;
        sound2cntH = 0;
        sound3cntL = 0;
        sound3cntH = 0;
        sound3cntX = 0;
        sound4cntL = 0;
        sound4cntH = 0;
        soundcntL = 0;
        soundcntH = 0;
        soundcntX = 0;
        soundbias =
                (memory != null && memory.getGBA() != null && !memory.getGBA().isSkipBios())
                        ? 0
                        : 0x0200;

        for (int b = 0; b < 2; b++) for (int i = 0; i < 16; i++) waveram[b][i] = 0;

        ie = 0;
        ifl = 0;
        ime = 0;
        waitcnt = 0;
        postflg = 0;
        haltcnt = 0;

        for (int i = 0; i < 4; i++) {
            tmcntL[i] = 0;
            tmcntH[i] = 0;
        }
        for (int i = 0; i < 4; i++) {
            dmaSad[i] = 0;
            dmaDad[i] = 0;
            dmaCnt[i] = 0;
            dmaCtl[i] = 0;
        }

        keyinput = 0x3FF;
        keycnt = 0;
        resetSerial();
    }

    private void resetSerial() {
        siodataA = 0xFFFF;
        siodataB = 0xFFFF;
        siodataC = 0xFFFF;
        siodataD = 0xFFFF;
        siodata8 = 0xFFFF;
        sioShiftClockExternal = 0;
        sioShiftClockDivider = 0x40;
        siocnt0Data = 0x0C;
        sioTransferStarted = false;
        sioMultiplayerNumber = 0;
        sioCommError = false;
        sioBaudRate = 0;
        sioUartCTS = false;
        sioUartMisc = 0;
        sioUartFIFO = 0;
        siocntIRQ = 0;
        siocntMode = 0;
        sioUartRecvEnable = false;
        sioUartSendEnable = false;
        sioUartParityEnable = false;
        sioUartFifoEnable = false;
        rcntMode = 0;
        rcntIRQ = false;
        rcntDataBits = 0;
        rcntDataBitFlow = 0;
        shiftClocks = 0;
        serialBitsShifted = 0;
        syncSerialRawRegisters();
    }

    public void addSerialClocks(int clocks) {
        if (clocks <= 0 || rcntMode >= 2) {
            return;
        }
        if (!sioTransferStarted && !(siocntMode == 3 && sioUartSendEnable && !sioUartCTS)) {
            return;
        }
        switch (siocntMode) {
            case 0:
            case 1:
                if (sioTransferStarted && sioShiftClockExternal == 0) {
                    clockSerialBy(clocks);
                }
                break;
            case 2:
                if (sioTransferStarted && sioMultiplayerNumber == 0) {
                    clockSerialBy(clocks);
                }
                break;
            case 3:
                if (sioUartSendEnable && !sioUartCTS) {
                    clockSerialBy(clocks);
                }
                break;
        }
    }

    private void clockSerialBy(int clocks) {
        shiftClocks += clocks;
        while (shiftClocks >= sioShiftClockDivider) {
            shiftClocks -= sioShiftClockDivider;
            switch (siocntMode) {
                case 0:
                case 1:
                    clockSerial();
                    break;
                case 2:
                    clockMultiplayer();
                    break;
                case 3:
                    clockUART();
                    break;
            }
        }
    }

    private void clockSerial() {
        serialBitsShifted++;
        if (siocntMode == 0) {
            siodata8 = ((siodata8 << 1) | 1) & 0xFFFF;
            if (serialBitsShifted >= 8) {
                finishSerialTransfer();
            }
        } else {
            siodataD = ((siodataD << 1) & 0xFFFF) | ((siodataC >>> 15) & 1);
            siodataC = ((siodataC << 1) & 0xFFFF) | ((siodataB >>> 15) & 1);
            siodataB = ((siodataB << 1) & 0xFFFF) | ((siodataA >>> 15) & 1);
            siodataA = ((siodataA << 1) | 1) & 0xFFFF;
            if (serialBitsShifted >= 32) {
                finishSerialTransfer();
            }
        }
        syncSerialRawRegisters();
    }

    private void clockMultiplayer() {
        siodataA = siodata8 & 0xFFFF;
        siodataB = 0xFFFF;
        siodataC = 0xFFFF;
        siodataD = 0xFFFF;
        sioCommError = true;
        finishSerialTransfer();
    }

    private void clockUART() {
        serialBitsShifted++;
        if (serialBitsShifted >= 8) {
            serialBitsShifted = 0;
            if (sioUartFifoEnable) {
                if (sioUartFIFO > 0) {
                    sioUartFIFO--;
                }
                if (sioUartFIFO == 0) {
                    requestSerialIRQ();
                }
            } else {
                requestSerialIRQ();
            }
            syncSerialRawRegisters();
        }
    }

    private void finishSerialTransfer() {
        sioTransferStarted = false;
        serialBitsShifted = 0;
        shiftClocks = 0;
        requestSerialIRQ();
        syncSerialRawRegisters();
    }

    private void requestSerialIRQ() {
        if (siocntIRQ != 0 && memory != null) {
            memory.requestInterrupt(GBAMemory.INT_SERIAL);
        }
    }

    private int readSIOCNT0() {
        if (rcntMode < 2) {
            switch (siocntMode) {
                case 0:
                case 1:
                    return (sioTransferStarted ? 0x80 : 0) | 0x74 | siocnt0Data;
                case 2:
                    return (sioTransferStarted ? 0x80 : 0)
                            | (sioCommError ? 0x40 : 0)
                            | ((sioMultiplayerNumber & 3) << 4)
                            | (sioBaudRate & 3);
                case 3:
                    return ((sioUartMisc & 0x33) << 2)
                            | (sioUartFIFO == 4 ? 0x30 : 0x20)
                            | (sioBaudRate & 3);
            }
        }
        return 0xFF;
    }

    private int readSIOCNT1() {
        return 0x80
                | siocntIRQ
                | ((siocntMode & 3) << 4)
                | (sioUartRecvEnable ? 0x08 : 0)
                | (sioUartSendEnable ? 0x04 : 0)
                | (sioUartParityEnable ? 0x02 : 0)
                | (sioUartFifoEnable ? 0x01 : 0);
    }

    private void writeSIOCNT0(int data) {
        data &= 0xFF;
        if (rcntMode < 2) {
            switch (siocntMode) {
                case 0:
                case 1:
                    sioShiftClockExternal = data & 1;
                    sioShiftClockDivider = (data & 2) != 0 ? 8 : 0x40;
                    siocnt0Data = data & 0x0B;
                    if ((data & 0x80) != 0) {
                        if (!sioTransferStarted) {
                            sioTransferStarted = true;
                            serialBitsShifted = 0;
                            shiftClocks = 0;
                        }
                    } else {
                        sioTransferStarted = false;
                    }
                    break;
                case 2:
                    sioBaudRate = data & 3;
                    sioShiftClockDivider = multiplayerBaudDivider(sioBaudRate);
                    sioMultiplayerNumber = (data >> 4) & 3;
                    sioCommError = (data & 0x40) != 0;
                    if ((data & 0x80) != 0) {
                        if (!sioTransferStarted) {
                            sioTransferStarted = true;
                            if (sioMultiplayerNumber == 0) {
                                siodataA = 0xFFFF;
                                siodataB = 0xFFFF;
                                siodataC = 0xFFFF;
                                siodataD = 0xFFFF;
                            }
                            serialBitsShifted = 0;
                            shiftClocks = 0;
                        }
                    } else {
                        sioTransferStarted = false;
                    }
                    break;
                case 3:
                    sioBaudRate = data & 3;
                    sioShiftClockDivider = multiplayerBaudDivider(sioBaudRate);
                    sioUartMisc = (data & 0xCF) >> 2;
                    sioUartCTS = (data & 4) != 0;
                    break;
            }
        }
        syncSerialRawRegisters();
    }

    private void writeSIOCNT1(int data) {
        data &= 0xFF;
        siocntIRQ = data & 0x40;
        siocntMode = (data >> 4) & 3;
        sioUartRecvEnable = (data & 0x08) != 0;
        sioUartSendEnable = (data & 0x04) != 0;
        sioUartParityEnable = (data & 0x02) != 0;
        sioUartFifoEnable = (data & 0x01) != 0;
        syncSerialRawRegisters();
    }

    private int readRCNT0() {
        return ((rcntDataBitFlow & 0x0F) << 4) | (rcntDataBits & 0x0F);
    }

    private int readRCNT1() {
        return ((rcntMode & 3) << 6) | (rcntIRQ ? 0x3F : 0x3E);
    }

    private void writeRCNT0(int data) {
        data &= 0xFF;
        if (rcntMode == 2) {
            int oldDataBits = rcntDataBits;
            rcntDataBits = data & 0x0F;
            rcntDataBitFlow = (data >> 4) & 0x0F;
            if (rcntIRQ && ((oldDataBits ^ rcntDataBits) & oldDataBits & 0x04) != 0) {
                requestSerialIRQ();
            }
        }
        syncSerialRawRegisters();
    }

    private void writeRCNT1(int data) {
        data &= 0xFF;
        rcntMode = data >> 6;
        rcntIRQ = (data & 1) != 0;
        if (rcntMode != 2) {
            rcntDataBits = 0;
            rcntDataBitFlow = 0;
        }
        syncSerialRawRegisters();
    }

    private void syncSerialRawRegisters() {
        siocnt = (readSIOCNT0() & 0xFF) | ((readSIOCNT1() & 0xFF) << 8);
        rcnt = (readRCNT0() & 0xFF) | ((readRCNT1() & 0xFF) << 8);
    }

    private int multiplayerBaudDivider(int rate) {
        switch (rate & 3) {
            case 0:
                return 9600;
            case 1:
                return 38400;
            case 2:
                return 57600;
            default:
                return 115200;
        }
    }

    // ==================== INTERRUPT HANDLING ====================

    public void requestInterrupt(int bits) {
        ifl |= bits;
        updateIRQLine();
    }

    public void acknowledgeInterrupt(int bits) {
        ifl &= ~bits;
        updateIRQLine();
    }

    /**
     * Write to IF register (0x202-0x203). Writing a 1-bit ACKNOWLEDGES (clears) that interrupt
     * flag. Reference: irq.writeIF8_0 / writeIF8_1 / writeIF16
     */
    private void writeIF8_0(int val) {
        ifl &= ~(val & 0xFF);
        updateIRQLine();
    }

    private void writeIF8_1(int val) {
        ifl &= ~((val & 0xFF) << 8);
        updateIRQLine();
    }

    /** Write to IE register. Reference: irq.writeIE8_0 / writeIE8_1 */
    private void writeIE8_0(int val) {
        ie = (ie & 0x3F00) | (val & 0xFF);
        updateIRQLine();
    }

    private void writeIE8_1(int val) {
        ie = (ie & 0x00FF) | ((val & 0x3F) << 8);
        updateIRQLine();
    }

    protected void updateIRQLine() {
        if (memory.cpu != null) {
            if (memory.cpu.isHalted() && ((ie & ifl) != 0)) {
                memory.cpu.setHalted(false);
            }
            boolean irq = (ime != 0) && ((ie & ifl) != 0);
            if (irq) {
                memory.cpu.requestIRQ();
            } else {
                memory.cpu.clearIRQRequest();
            }
        }
    }

    // ==================== BYTE READ ====================

    public int readByte(int addr) {
        switch (addr) {
                // DISPCNT
            case 0x000:
                return dispcnt & 0xFF;
            case 0x001:
                return (dispcnt >> 8) & 0xFF;
                // Green Swap
            case 0x002:
                return greenswp & 0xFF;
            case 0x003:
                return 0; // upper byte unused

                // DISPSTAT (bits 0-2 are status flags, read-only)
            case 0x004:
                return dispstat & 0xFF;
            case 0x005:
                return (dispstat >> 8) & 0xFF;
                // VCOUNT
            case 0x006:
                return vcount & 0xFF;
            case 0x007:
                return 0; // VCOUNT is 8-bit (0-227)

                // BGCNT
            case 0x008:
                return bgcnt[0] & 0xFF;
            case 0x009:
                return (bgcnt[0] >> 8) & 0xFF;
            case 0x00A:
                return bgcnt[1] & 0xFF;
            case 0x00B:
                return (bgcnt[1] >> 8) & 0xFF;
            case 0x00C:
                return bgcnt[2] & 0xFF;
            case 0x00D:
                return (bgcnt[2] >> 8) & 0xFF;
            case 0x00E:
                return bgcnt[3] & 0xFF;
            case 0x00F:
                return (bgcnt[3] >> 8) & 0xFF;

                // BG scroll registers are write-only, return 0
            case 0x010:
            case 0x011:
            case 0x012:
            case 0x013:
            case 0x014:
            case 0x015:
            case 0x016:
            case 0x017:
            case 0x018:
            case 0x019:
            case 0x01A:
            case 0x01B:
            case 0x01C:
            case 0x01D:
            case 0x01E:
            case 0x01F:
                return 0;

                // BG affine parameters are write-only
            case 0x020:
            case 0x021:
            case 0x022:
            case 0x023:
            case 0x024:
            case 0x025:
            case 0x026:
            case 0x027:
            case 0x028:
            case 0x029:
            case 0x02A:
            case 0x02B:
            case 0x02C:
            case 0x02D:
            case 0x02E:
            case 0x02F:
            case 0x030:
            case 0x031:
            case 0x032:
            case 0x033:
            case 0x034:
            case 0x035:
            case 0x036:
            case 0x037:
            case 0x038:
            case 0x039:
            case 0x03A:
            case 0x03B:
            case 0x03C:
            case 0x03D:
            case 0x03E:
            case 0x03F:
                return 0;

                // Window coordinates are write-only
            case 0x040:
            case 0x041:
            case 0x042:
            case 0x043:
            case 0x044:
            case 0x045:
            case 0x046:
            case 0x047:
                return 0;

                // WININ
            case 0x048:
                return winin & 0x3F;
            case 0x049:
                return (winin >> 8) & 0x3F;
                // WINOUT
            case 0x04A:
                return winout & 0x3F;
            case 0x04B:
                return (winout >> 8) & 0x3F;

                // Mosaic is write-only
            case 0x04C:
            case 0x04D:
                return 0;

                // BLDCNT
            case 0x050:
                return bldcnt & 0xFF;
            case 0x051:
                return (bldcnt >> 8) & 0x3F;
                // BLDALPHA
            case 0x052:
                return bldalpha & 0x1F;
            case 0x053:
                return (bldalpha >> 8) & 0x1F;
                // BLDY is write-only
            case 0x054:
            case 0x055:
                return 0;

                // ---- SOUND ----
            case 0x060:
                return sound1cntL & 0x7F;
            case 0x061:
                return 0;
            case 0x062:
                return sound1cntH & 0xC0; // only bits 6-7 readable
            case 0x063:
                return (sound1cntH >> 8) & 0xFF;
            case 0x064:
                return 0; // write-only frequency
            case 0x065:
                return (sound1cntX >> 8) & 0x40; // only bit 14 readable
            case 0x066:
            case 0x067:
                return 0;

            case 0x068:
                return sound2cntL & 0xC0;
            case 0x069:
                return (sound2cntL >> 8) & 0xFF;
            case 0x06A:
            case 0x06B:
                return 0;
            case 0x06C:
                return 0;
            case 0x06D:
                return (sound2cntH >> 8) & 0x40;
            case 0x06E:
            case 0x06F:
                return 0;

            case 0x070:
                return sound3cntL & 0xE0;
            case 0x071:
                return 0;
            case 0x072:
                return 0; // write-only
            case 0x073:
                return (sound3cntH >> 8) & 0xE0;
            case 0x074:
                return 0;
            case 0x075:
                return (sound3cntX >> 8) & 0x40;
            case 0x076:
            case 0x077:
                return 0;

            case 0x078:
                return 0; // write-only
            case 0x079:
                return (sound4cntL >> 8) & 0xFF;
            case 0x07A:
            case 0x07B:
                return 0;
            case 0x07C:
                return sound4cntH & 0xFF;
            case 0x07D:
                return (sound4cntH >> 8) & 0x40;
            case 0x07E:
            case 0x07F:
                return 0;

            case 0x080:
                return 0x88 | (soundcntL & 0xFF);
            case 0x081:
                return (soundcntL >> 8) & 0xFF;
            case 0x082:
                return soundcntH & 0x0F;
            case 0x083:
                return (soundcntH >> 8) & 0xFF;
            case 0x084:
                return readSoundcntX();
            case 0x085:
            case 0x086:
            case 0x087:
                return 0;

            case 0x088:
                return soundbias & 0xFF;
            case 0x089:
                return (soundbias >> 8) & 0xFF;
            case 0x08A:
            case 0x08B:
                return 0;

                // Wave RAM
            case 0x090:
            case 0x091:
            case 0x092:
            case 0x093:
            case 0x094:
            case 0x095:
            case 0x096:
            case 0x097:
            case 0x098:
            case 0x099:
            case 0x09A:
            case 0x09B:
            case 0x09C:
            case 0x09D:
            case 0x09E:
            case 0x09F:
                return readWaveRAM(addr - 0x090);

                // FIFO registers are write-only
            case 0x0A0:
            case 0x0A1:
            case 0x0A2:
            case 0x0A3:
            case 0x0A4:
            case 0x0A5:
            case 0x0A6:
            case 0x0A7:
                return 0;

                // DMA registers - source/dest/count are write-only
                // Only DMA control is readable
            case 0x0BA:
                return readDMAControl8_0(0);
            case 0x0BB:
                return readDMAControl8_1(0);
            case 0x0C6:
                return readDMAControl8_0(1);
            case 0x0C7:
                return readDMAControl8_1(1);
            case 0x0D2:
                return readDMAControl8_0(2);
            case 0x0D3:
                return readDMAControl8_1(2);
            case 0x0DE:
                return readDMAControl8_0(3);
            case 0x0DF:
                return readDMAControl8_1(3);

                // Timer counter (read) / reload (write)
            case 0x100:
                return readTimerByte(0, 0);
            case 0x101:
                return readTimerByte(0, 1);
            case 0x102:
                return tmcntH[0] & 0xC7; // bits 0-2, 6-7 readable
            case 0x103:
                return 0;
            case 0x104:
                return readTimerByte(1, 0);
            case 0x105:
                return readTimerByte(1, 1);
            case 0x106:
                return tmcntH[1] & 0xC7;
            case 0x107:
                return 0;
            case 0x108:
                return readTimerByte(2, 0);
            case 0x109:
                return readTimerByte(2, 1);
            case 0x10A:
                return tmcntH[2] & 0xC7;
            case 0x10B:
                return 0;
            case 0x10C:
                return readTimerByte(3, 0);
            case 0x10D:
                return readTimerByte(3, 1);
            case 0x10E:
                return tmcntH[3] & 0xC7;
            case 0x10F:
                return 0;

                // Serial
            case 0x120:
                return siodataA & 0xFF;
            case 0x121:
                return (siodataA >> 8) & 0xFF;
            case 0x122:
                return siodataB & 0xFF;
            case 0x123:
                return (siodataB >> 8) & 0xFF;
            case 0x124:
                return siodataC & 0xFF;
            case 0x125:
                return (siodataC >> 8) & 0xFF;
            case 0x126:
                return siodataD & 0xFF;
            case 0x127:
                return (siodataD >> 8) & 0xFF;
            case 0x128:
                return readSIOCNT0();
            case 0x129:
                return readSIOCNT1();
            case 0x12A:
                return siodata8 & 0xFF;
            case 0x12B:
                return (siodata8 >> 8) & 0xFF;

                // Keypad
            case 0x130:
                return keyinput & 0xFF;
            case 0x131:
                return (keyinput >> 8) & 0x03;
            case 0x132:
                return keycnt & 0xFF;
            case 0x133:
                return (keycnt >> 8) & 0xFF;

                // RCNT
            case 0x134:
                return readRCNT0();
            case 0x135:
                return readRCNT1();

                // IE
            case 0x200:
                return ie & 0xFF;
            case 0x201:
                return (ie >> 8) & 0x3F;
                // IF
            case 0x202:
                return ifl & 0xFF;
            case 0x203:
                return (ifl >> 8) & 0x3F;
                // WAITCNT
            case 0x204:
                return waitcnt & 0xFF;
            case 0x205:
                return (waitcnt >> 8) & 0xFF;
                // IME
            case 0x208:
                return ime & 0x01;
            case 0x209:
            case 0x20A:
            case 0x20B:
                return 0;
                // POSTFLG
            case 0x300:
                return postflg & 0x01;
                // HALTCNT is write-only
            case 0x301:
                return 0;

            default:
                return 0;
        }
    }

    public int readShort(int addr) {
        addr &= 0x3FE;
        switch (addr) {
            case 0x080:
                return (0x88 | (soundcntL & 0xFF)) | (soundcntL & 0xFF00);
            case 0x082:
                return soundcntH & 0xFFFF;
            case 0x084:
                return readSoundcntX() & 0xFF;
            case 0x088:
                return soundbias & 0xFFFF;
            case 0x204:
                return waitcnt & 0x5FFF;
            case 0x300:
                return postflg & 0xFF;
            default:
                return (readByte(addr) & 0xFF) | ((readByte(addr + 1) & 0xFF) << 8);
        }
    }

    public int readInt(int addr) {
        addr &= 0x3FC;
        switch (addr) {
            case 0x080:
                return readShort(0x080) | (readShort(0x082) << 16);
            case 0x084:
                return readSoundcntX() & 0xFF;
            case 0x088:
                return soundbias & 0xFFFF;
            case 0x204:
                return waitcnt & 0x5FFF;
            case 0x300:
                return postflg & 0xFF;
            default:
                return (readByte(addr) & 0xFF)
                        | ((readByte(addr + 1) & 0xFF) << 8)
                        | ((readByte(addr + 2) & 0xFF) << 16)
                        | ((readByte(addr + 3) & 0xFF) << 24);
        }
    }

    // ==================== BYTE WRITE ====================

    public void writeByte(int addr, int val) {
        val &= 0xFF;
        flushPPUForDisplayWrite(addr);
        switch (addr) {
                // DISPCNT - Reference masks low byte to 0xF7 (bit 3 reserved)
            case 0x000:
                dispcnt = (dispcnt & 0xFF00) | (val & 0xF7);
                break;
            case 0x001:
                dispcnt = (dispcnt & 0x00FF) | (val << 8);
                break;

                // Green Swap
            case 0x002:
                greenswp = val & 0x01;
                break;
            case 0x003:
                break; // unused

                // DISPSTAT - bits 0-2 are read-only status flags
            case 0x004:
                dispstat = (dispstat & 0xFF07) | (val & 0xF8);
                break;
            case 0x005:
                dispstat = (dispstat & 0x00FF) | (val << 8);
                break;

                // VCOUNT is read-only
            case 0x006:
            case 0x007:
                break;

                // BGCNT - BG0/BG1 bit 13 (wrap) is not used, mask to 0xDF
            case 0x008:
                bgcnt[0] = (bgcnt[0] & 0xFF00) | (val & 0xCF);
                break;
            case 0x009:
                bgcnt[0] = (bgcnt[0] & 0x00FF) | (val << 8);
                break;
            case 0x00A:
                bgcnt[1] = (bgcnt[1] & 0xFF00) | (val & 0xCF);
                break;
            case 0x00B:
                bgcnt[1] = (bgcnt[1] & 0x00FF) | (val << 8);
                break;
                // BG2/BG3 have all bits valid including bit 13 (wrap for affine)
            case 0x00C:
                bgcnt[2] = (bgcnt[2] & 0xFF00) | (val & 0xCF);
                break;
            case 0x00D:
                bgcnt[2] = (bgcnt[2] & 0x00FF) | (val << 8);
                break;
            case 0x00E:
                bgcnt[3] = (bgcnt[3] & 0xFF00) | (val & 0xCF);
                break;
            case 0x00F:
                bgcnt[3] = (bgcnt[3] & 0x00FF) | (val << 8);
                break;

                // BG scroll (9-bit values, write-only)
            case 0x010:
                bghofs[0] = (bghofs[0] & 0x100) | val;
                break;
            case 0x011:
                bghofs[0] = (bghofs[0] & 0xFF) | ((val & 1) << 8);
                break;
            case 0x012:
                bgvofs[0] = (bgvofs[0] & 0x100) | val;
                break;
            case 0x013:
                bgvofs[0] = (bgvofs[0] & 0xFF) | ((val & 1) << 8);
                break;
            case 0x014:
                bghofs[1] = (bghofs[1] & 0x100) | val;
                break;
            case 0x015:
                bghofs[1] = (bghofs[1] & 0xFF) | ((val & 1) << 8);
                break;
            case 0x016:
                bgvofs[1] = (bgvofs[1] & 0x100) | val;
                break;
            case 0x017:
                bgvofs[1] = (bgvofs[1] & 0xFF) | ((val & 1) << 8);
                break;
            case 0x018:
                bghofs[2] = (bghofs[2] & 0x100) | val;
                break;
            case 0x019:
                bghofs[2] = (bghofs[2] & 0xFF) | ((val & 1) << 8);
                break;
            case 0x01A:
                bgvofs[2] = (bgvofs[2] & 0x100) | val;
                break;
            case 0x01B:
                bgvofs[2] = (bgvofs[2] & 0xFF) | ((val & 1) << 8);
                break;
            case 0x01C:
                bghofs[3] = (bghofs[3] & 0x100) | val;
                break;
            case 0x01D:
                bghofs[3] = (bghofs[3] & 0xFF) | ((val & 1) << 8);
                break;
            case 0x01E:
                bgvofs[3] = (bgvofs[3] & 0x100) | val;
                break;
            case 0x01F:
                bgvofs[3] = (bgvofs[3] & 0xFF) | ((val & 1) << 8);
                break;

                // BG2 affine parameters
            case 0x020:
                bgpa[0] = (bgpa[0] & 0xFF00) | val;
                break;
            case 0x021:
                bgpa[0] = (bgpa[0] & 0x00FF) | (val << 8);
                break;
            case 0x022:
                bgpb[0] = (bgpb[0] & 0xFF00) | val;
                break;
            case 0x023:
                bgpb[0] = (bgpb[0] & 0x00FF) | (val << 8);
                break;
            case 0x024:
                bgpc[0] = (bgpc[0] & 0xFF00) | val;
                break;
            case 0x025:
                bgpc[0] = (bgpc[0] & 0x00FF) | (val << 8);
                break;
            case 0x026:
                bgpd[0] = (bgpd[0] & 0xFF00) | val;
                break;
            case 0x027:
                bgpd[0] = (bgpd[0] & 0x00FF) | (val << 8);
                break;

                // BG2 reference point X (28-bit, sign-extended)
                // Reference: writeBGX8_0..3 updates BGReferenceX byte by byte
            case 0x028:
                bgx[0] = writeBGRefByte(bgx[0], 0, val);
                notifyAffineReload();
                break;
            case 0x029:
                bgx[0] = writeBGRefByte(bgx[0], 1, val);
                notifyAffineReload();
                break;
            case 0x02A:
                bgx[0] = writeBGRefByte(bgx[0], 2, val);
                notifyAffineReload();
                break;
            case 0x02B:
                bgx[0] = writeBGRefByte3(bgx[0], val);
                notifyAffineReload();
                break;
                // BG2 reference point Y
            case 0x02C:
                bgy[0] = writeBGRefByte(bgy[0], 0, val);
                notifyAffineReload();
                break;
            case 0x02D:
                bgy[0] = writeBGRefByte(bgy[0], 1, val);
                notifyAffineReload();
                break;
            case 0x02E:
                bgy[0] = writeBGRefByte(bgy[0], 2, val);
                notifyAffineReload();
                break;
            case 0x02F:
                bgy[0] = writeBGRefByte3(bgy[0], val);
                notifyAffineReload();
                break;

                // BG3 affine parameters
            case 0x030:
                bgpa[1] = (bgpa[1] & 0xFF00) | val;
                break;
            case 0x031:
                bgpa[1] = (bgpa[1] & 0x00FF) | (val << 8);
                break;
            case 0x032:
                bgpb[1] = (bgpb[1] & 0xFF00) | val;
                break;
            case 0x033:
                bgpb[1] = (bgpb[1] & 0x00FF) | (val << 8);
                break;
            case 0x034:
                bgpc[1] = (bgpc[1] & 0xFF00) | val;
                break;
            case 0x035:
                bgpc[1] = (bgpc[1] & 0x00FF) | (val << 8);
                break;
            case 0x036:
                bgpd[1] = (bgpd[1] & 0xFF00) | val;
                break;
            case 0x037:
                bgpd[1] = (bgpd[1] & 0x00FF) | (val << 8);
                break;

                // BG3 reference point X
            case 0x038:
                bgx[1] = writeBGRefByte(bgx[1], 0, val);
                notifyAffineReload();
                break;
            case 0x039:
                bgx[1] = writeBGRefByte(bgx[1], 1, val);
                notifyAffineReload();
                break;
            case 0x03A:
                bgx[1] = writeBGRefByte(bgx[1], 2, val);
                notifyAffineReload();
                break;
            case 0x03B:
                bgx[1] = writeBGRefByte3(bgx[1], val);
                notifyAffineReload();
                break;
                // BG3 reference point Y
            case 0x03C:
                bgy[1] = writeBGRefByte(bgy[1], 0, val);
                notifyAffineReload();
                break;
            case 0x03D:
                bgy[1] = writeBGRefByte(bgy[1], 1, val);
                notifyAffineReload();
                break;
            case 0x03E:
                bgy[1] = writeBGRefByte(bgy[1], 2, val);
                notifyAffineReload();
                break;
            case 0x03F:
                bgy[1] = writeBGRefByte3(bgy[1], val);
                notifyAffineReload();
                break;

                // Window horizontal
            case 0x040:
                winh[0] = (winh[0] & 0xFF00) | val;
                break; // WIN0 right
            case 0x041:
                winh[0] = (winh[0] & 0x00FF) | (val << 8);
                break; // WIN0 left
            case 0x042:
                winh[1] = (winh[1] & 0xFF00) | val;
                break; // WIN1 right
            case 0x043:
                winh[1] = (winh[1] & 0x00FF) | (val << 8);
                break; // WIN1 left
                // Window vertical
            case 0x044:
                winv[0] = (winv[0] & 0xFF00) | val;
                break; // WIN0 bottom
            case 0x045:
                winv[0] = (winv[0] & 0x00FF) | (val << 8);
                break; // WIN0 top
            case 0x046:
                winv[1] = (winv[1] & 0xFF00) | val;
                break; // WIN1 bottom
            case 0x047:
                winv[1] = (winv[1] & 0x00FF) | (val << 8);
                break; // WIN1 top

                // WININ
            case 0x048:
                winin = (winin & 0x3F00) | (val & 0x3F);
                break;
            case 0x049:
                winin = (winin & 0x003F) | ((val & 0x3F) << 8);
                break;
                // WINOUT
            case 0x04A:
                winout = (winout & 0x3F00) | (val & 0x3F);
                break;
            case 0x04B:
                winout = (winout & 0x003F) | ((val & 0x3F) << 8);
                break;

                // MOSAIC
            case 0x04C:
                mosaic = (mosaic & 0xFF00) | val;
                break;
            case 0x04D:
                mosaic = (mosaic & 0x00FF) | (val << 8);
                break;
            case 0x04E:
            case 0x04F:
                break; // unused

                // BLDCNT
            case 0x050:
                bldcnt = (bldcnt & 0x3F00) | val;
                break;
            case 0x051:
                bldcnt = (bldcnt & 0x00FF) | ((val & 0x3F) << 8);
                break;
                // BLDALPHA
            case 0x052:
                bldalpha = (bldalpha & 0x1F00) | (val & 0x1F);
                break;
            case 0x053:
                bldalpha = (bldalpha & 0x001F) | ((val & 0x1F) << 8);
                break;
                // BLDY (write-only, 5-bit)
            case 0x054:
                bldy = val & 0x1F;
                break;
            case 0x055:
            case 0x056:
            case 0x057:
                break;

                // ---- SOUND REGISTERS ----
            case 0x060:
            case 0x061:
            case 0x062:
            case 0x063:
            case 0x064:
            case 0x065:
            case 0x068:
            case 0x069:
            case 0x06C:
            case 0x06D:
            case 0x070:
            case 0x071:
            case 0x072:
            case 0x073:
            case 0x074:
            case 0x075:
            case 0x078:
            case 0x079:
            case 0x07C:
            case 0x07D:
            case 0x080:
            case 0x081:
            case 0x082:
            case 0x083:
            case 0x084:
            case 0x088:
            case 0x089:
                writeAPUReg(addr, val);
                break;

                // Wave RAM
            case 0x090:
            case 0x091:
            case 0x092:
            case 0x093:
            case 0x094:
            case 0x095:
            case 0x096:
            case 0x097:
            case 0x098:
            case 0x099:
            case 0x09A:
            case 0x09B:
            case 0x09C:
            case 0x09D:
            case 0x09E:
            case 0x09F:
                writeWaveRAM(addr - 0x090, val);
                break;

                // FIFO A
            case 0x0A0:
            case 0x0A1:
            case 0x0A2:
            case 0x0A3:
                if (memory.apu != null) memory.apu.writeFifo8(0, val);
                break;
                // FIFO B
            case 0x0A4:
            case 0x0A5:
            case 0x0A6:
            case 0x0A7:
                if (memory.apu != null) memory.apu.writeFifo8(1, val);
                break;

                // ---- DMA REGISTERS ----
                // DMA0
            case 0x0B0:
                writeDMASrcByte(0, 0, val);
                break;
            case 0x0B1:
                writeDMASrcByte(0, 1, val);
                break;
            case 0x0B2:
                writeDMASrcByte(0, 2, val);
                break;
            case 0x0B3:
                writeDMASrcByte(0, 3, val & 0x0F);
                break; // 28-bit max
            case 0x0B4:
                writeDMADstByte(0, 0, val);
                break;
            case 0x0B5:
                writeDMADstByte(0, 1, val);
                break;
            case 0x0B6:
                writeDMADstByte(0, 2, val);
                break;
            case 0x0B7:
                writeDMADstByte(0, 3, val & 0x0F);
                break;
            case 0x0B8:
                dmaCnt[0] = (dmaCnt[0] & 0x3F00) | val;
                break;
            case 0x0B9:
                dmaCnt[0] = (dmaCnt[0] & 0x00FF) | ((val & 0x3F) << 8);
                break;
            case 0x0BA:
                writeDMACtlLo(0, val);
                break;
            case 0x0BB:
                writeDMACtlHi(0, val);
                break;

                // DMA1
            case 0x0BC:
                writeDMASrcByte(1, 0, val);
                break;
            case 0x0BD:
                writeDMASrcByte(1, 1, val);
                break;
            case 0x0BE:
                writeDMASrcByte(1, 2, val);
                break;
            case 0x0BF:
                writeDMASrcByte(1, 3, val & 0x0F);
                break;
            case 0x0C0:
                writeDMADstByte(1, 0, val);
                break;
            case 0x0C1:
                writeDMADstByte(1, 1, val);
                break;
            case 0x0C2:
                writeDMADstByte(1, 2, val);
                break;
            case 0x0C3:
                writeDMADstByte(1, 3, val & 0x0F);
                break;
            case 0x0C4:
                dmaCnt[1] = (dmaCnt[1] & 0x3F00) | val;
                break;
            case 0x0C5:
                dmaCnt[1] = (dmaCnt[1] & 0x00FF) | ((val & 0x3F) << 8);
                break;
            case 0x0C6:
                writeDMACtlLo(1, val);
                break;
            case 0x0C7:
                writeDMACtlHi(1, val);
                break;

                // DMA2
            case 0x0C8:
                writeDMASrcByte(2, 0, val);
                break;
            case 0x0C9:
                writeDMASrcByte(2, 1, val);
                break;
            case 0x0CA:
                writeDMASrcByte(2, 2, val);
                break;
            case 0x0CB:
                writeDMASrcByte(2, 3, val & 0x0F);
                break;
            case 0x0CC:
                writeDMADstByte(2, 0, val);
                break;
            case 0x0CD:
                writeDMADstByte(2, 1, val);
                break;
            case 0x0CE:
                writeDMADstByte(2, 2, val);
                break;
            case 0x0CF:
                writeDMADstByte(2, 3, val & 0x0F);
                break;
            case 0x0D0:
                dmaCnt[2] = (dmaCnt[2] & 0x3F00) | val;
                break;
            case 0x0D1:
                dmaCnt[2] = (dmaCnt[2] & 0x00FF) | ((val & 0x3F) << 8);
                break;
            case 0x0D2:
                writeDMACtlLo(2, val);
                break;
            case 0x0D3:
                writeDMACtlHi(2, val);
                break;

                // DMA3 (16-bit word count, 28-bit addresses)
            case 0x0D4:
                writeDMASrcByte(3, 0, val);
                break;
            case 0x0D5:
                writeDMASrcByte(3, 1, val);
                break;
            case 0x0D6:
                writeDMASrcByte(3, 2, val);
                break;
            case 0x0D7:
                writeDMASrcByte(3, 3, val & 0x0F);
                break;
            case 0x0D8:
                writeDMADstByte(3, 0, val);
                break;
            case 0x0D9:
                writeDMADstByte(3, 1, val);
                break;
            case 0x0DA:
                writeDMADstByte(3, 2, val);
                break;
            case 0x0DB:
                writeDMADstByte(3, 3, val & 0x0F);
                break;
            case 0x0DC:
                dmaCnt[3] = (dmaCnt[3] & 0xFF00) | val;
                break;
            case 0x0DD:
                dmaCnt[3] = (dmaCnt[3] & 0x00FF) | (val << 8);
                break;
            case 0x0DE:
                writeDMACtlLo(3, val);
                break;
            case 0x0DF:
                writeDMACtlHi(3, val);
                break;

                // ---- TIMERS ----
            case 0x100:
                tmcntL[0] = (tmcntL[0] & 0xFF00) | val;
                notifyTimerReload(0);
                break;
            case 0x101:
                tmcntL[0] = (tmcntL[0] & 0x00FF) | (val << 8);
                notifyTimerReload(0);
                break;
            case 0x102:
                writeTimerCtl(0, val);
                break;
            case 0x103:
                break;
            case 0x104:
                tmcntL[1] = (tmcntL[1] & 0xFF00) | val;
                notifyTimerReload(1);
                break;
            case 0x105:
                tmcntL[1] = (tmcntL[1] & 0x00FF) | (val << 8);
                notifyTimerReload(1);
                break;
            case 0x106:
                writeTimerCtl(1, val);
                break;
            case 0x107:
                break;
            case 0x108:
                tmcntL[2] = (tmcntL[2] & 0xFF00) | val;
                notifyTimerReload(2);
                break;
            case 0x109:
                tmcntL[2] = (tmcntL[2] & 0x00FF) | (val << 8);
                notifyTimerReload(2);
                break;
            case 0x10A:
                writeTimerCtl(2, val);
                break;
            case 0x10B:
                break;
            case 0x10C:
                tmcntL[3] = (tmcntL[3] & 0xFF00) | val;
                notifyTimerReload(3);
                break;
            case 0x10D:
                tmcntL[3] = (tmcntL[3] & 0x00FF) | (val << 8);
                notifyTimerReload(3);
                break;
            case 0x10E:
                writeTimerCtl(3, val);
                break;
            case 0x10F:
                break;

                // Serial
            case 0x120:
                siodataA = (siodataA & 0xFF00) | val;
                break;
            case 0x121:
                siodataA = (siodataA & 0x00FF) | (val << 8);
                break;
            case 0x122:
                siodataB = (siodataB & 0xFF00) | val;
                break;
            case 0x123:
                siodataB = (siodataB & 0x00FF) | (val << 8);
                break;
            case 0x124:
                siodataC = (siodataC & 0xFF00) | val;
                break;
            case 0x125:
                siodataC = (siodataC & 0x00FF) | (val << 8);
                break;
            case 0x126:
                siodataD = (siodataD & 0xFF00) | val;
                break;
            case 0x127:
                siodataD = (siodataD & 0x00FF) | (val << 8);
                break;
            case 0x128:
                writeSIOCNT0(val);
                break;
            case 0x129:
                writeSIOCNT1(val);
                break;
            case 0x12A:
                siodata8 = (siodata8 & 0xFF00) | val;
                if (rcntMode < 2 && siocntMode == 3 && sioUartFifoEnable && sioUartFIFO < 4) {
                    sioUartFIFO++;
                    syncSerialRawRegisters();
                }
                break;
            case 0x12B:
                siodata8 = (siodata8 & 0x00FF) | (val << 8);
                break;

                // Keypad control
            case 0x132:
                keycnt = (keycnt & 0xFF00) | val;
                break;
            case 0x133:
                keycnt = (keycnt & 0x00FF) | (val << 8);
                break;

                // RCNT
            case 0x134:
                writeRCNT0(val);
                break;
            case 0x135:
                writeRCNT1(val);
                break;

                // IE
            case 0x200:
                writeIE8_0(val);
                break;
            case 0x201:
                writeIE8_1(val);
                break;

                // IF (write-1-to-acknowledge)
            case 0x202:
                writeIF8_0(val);
                break;
            case 0x203:
                writeIF8_1(val);
                break;

                // WAITCNT
            case 0x204:
                waitcnt = (waitcnt & 0xFF00) | val;
                break;
            case 0x205:
                waitcnt = (waitcnt & 0x00FF) | ((val & 0xDF) << 8);
                break;

                // IME
            case 0x208:
                ime = val & 1;
                updateIRQLine();
                break;
            case 0x209:
            case 0x20A:
            case 0x20B:
                break;

                // POSTFLG
            case 0x300:
                postflg = val & 1;
                break;

                // HALTCNT
            case 0x301:
                if (memory.cpu != null) {
                    if ((val & 0x80) == 0) {
                        memory.cpu.setHalted(true);
                    }
                    // bit 7 set = STOP mode (deep sleep), not commonly used
                }
                break;

            default:
                break;
        }
    }

    public void writeShort(int addr, int val) {
        addr &= 0x3FE;
        val &= 0xFFFF;
        switch (addr) {
            case 0x080:
                writeSoundcntL16(val);
                break;
            case 0x082:
                writeSoundcntH16(val);
                break;
            case 0x084:
                writeAPUReg(0x084, val & 0xFF);
                break;
            case 0x088:
                writeSoundbias16(val);
                break;
            case 0x0A0:
            case 0x0A2:
                if (memory.apu != null) memory.apu.writeFifo16(0, val);
                break;
            case 0x0A4:
            case 0x0A6:
                if (memory.apu != null) memory.apu.writeFifo16(1, val);
                break;
            case 0x204:
                waitcnt = val & 0x5FFF;
                break;
            case 0x300:
                postflg = val & 0xFF;
                if (memory.cpu != null) {
                    memory.cpu.setHalted((val & 0x8000) == 0);
                }
                break;
            default:
                writeByte(addr, val & 0xFF);
                writeByte(addr + 1, (val >> 8) & 0xFF);
                break;
        }
    }

    public void writeInt(int addr, int val) {
        addr &= 0x3FC;
        switch (addr) {
            case 0x080:
                writeSoundcntL16(val);
                writeSoundcntH16(val >> 16);
                break;
            case 0x084:
                writeAPUReg(0x084, val & 0xFF);
                break;
            case 0x088:
                writeSoundbias16(val);
                break;
            case 0x0A0:
                if (memory.apu != null) memory.apu.writeFifo32(0, val);
                break;
            case 0x0A4:
                if (memory.apu != null) memory.apu.writeFifo32(1, val);
                break;
            case 0x204:
                waitcnt = val & 0x5FFF;
                break;
            case 0x300:
                postflg = val & 0xFF;
                break;
            default:
                writeByte(addr, val & 0xFF);
                writeByte(addr + 1, (val >> 8) & 0xFF);
                writeByte(addr + 2, (val >> 16) & 0xFF);
                writeByte(addr + 3, (val >> 24) & 0xFF);
                break;
        }
    }

    // ==================== BG REFERENCE POINT HELPERS ====================

    /**
     * Write byte 0, 1, or 2 of a 28-bit BG reference register. Reference: writeBGX8_0/1/2 simply
     * updates the byte in place.
     */
    private int writeBGRefByte(int reg, int bytePos, int val) {
        int shift = bytePos * 8;
        int mask = 0xFF << shift;
        return (reg & ~mask) | ((val & 0xFF) << shift);
    }

    /**
     * Write byte 3 of a 28-bit BG reference register. Reference: writeBGX8_3 sign-extends: (data <<
     * 28) >> 4 This means only the low 4 bits are used, and bit 3 is the sign.
     */
    private int writeBGRefByte3(int reg, int val) {
        int data = (val & 0x0F) << 24;
        // Sign extend from bit 27
        reg = (reg & 0x00FFFFFF) | data;
        // Apply sign extension: shift left 4 then arithmetic right 4
        reg = (reg << 4) >> 4;
        return reg;
    }

    // ==================== DMA REGISTER HELPERS ====================

    private void writeDMASrcByte(int ch, int bytePos, int val) {
        int shift = bytePos * 8;
        int mask = 0xFF << shift;
        dmaSad[ch] = (dmaSad[ch] & ~mask) | ((val & 0xFF) << shift);
        if (memory.dma != null) {
            memory.dma.writeDMASource(ch, dmaSad[ch]);
        }
    }

    private void writeDMADstByte(int ch, int bytePos, int val) {
        int shift = bytePos * 8;
        int mask = 0xFF << shift;
        dmaDad[ch] = (dmaDad[ch] & ~mask) | ((val & 0xFF) << shift);
        if (memory.dma != null) {
            memory.dma.writeDMADestination(ch, dmaDad[ch]);
        }
    }

    /**
     * Write DMA control low byte (bits 5-7: dst control bit 0, src control bit 0). Reference:
     * writeDMAControl8_0
     */
    private void writeDMACtlLo(int ch, int val) {
        // Store raw value in low byte of dmaCtl
        dmaCtl[ch] = (dmaCtl[ch] & 0xFF00) | (val & 0xFF);
        // Don't trigger DMA yet - that happens on high byte write
    }

    /**
     * Write DMA control high byte (bits 8-15: src control bit 1, repeat, size, timing, IRQ,
     * enable). Reference: writeDMAControl8_1
     */
    private void writeDMACtlHi(int ch, int val) {
        int oldCtl = dmaCtl[ch];
        dmaCtl[ch] = (dmaCtl[ch] & 0x00FF) | ((val & 0xFF) << 8);

        if (memory.dma != null) {
            // Pass the full 16-bit control value to DMA
            memory.dma.writeDMAWordCount(ch, dmaCnt[ch]);
            memory.dma.writeDMAControl(ch, dmaCtl[ch]);
        }
    }

    /** Read DMA control register low byte. Reference: readDMAControl8_0 */
    private int readDMAControl8_0(int ch) {
        if (memory.dma != null) {
            return memory.dma.readDMAControl(ch) & 0xFF;
        }
        return dmaCtl[ch] & 0xFF;
    }

    /** Read DMA control register high byte. Reference: readDMAControl8_1 */
    private int readDMAControl8_1(int ch) {
        if (memory.dma != null) {
            return (memory.dma.readDMAControl(ch) >> 8) & 0xFF;
        }
        return (dmaCtl[ch] >> 8) & 0xFF;
    }

    // ==================== TIMER HELPERS ====================

    private void writeTimerCtl(int idx, int val) {
        boolean wasEnabled = (tmcntH[idx] & 0x80) != 0;
        tmcntH[idx] = val & 0xC7; // bits 0-2 (prescaler), 6 (IRQ), 7 (enable)
        boolean nowEnabled = (val & 0x80) != 0;
        if (memory.timer != null) {
            if (!wasEnabled && nowEnabled) {
                memory.timer.onStart(idx, tmcntL[idx]);
            } else if (wasEnabled && !nowEnabled) {
                memory.timer.onStop(idx);
            } else {
                memory.timer.onControlChange(idx);
            }
        }
    }

    private void notifyTimerReload(int idx) {
        if (memory.timer != null) {
            memory.timer.onReloadWrite(idx, tmcntL[idx]);
        }
    }

    private int readTimerByte(int idx, int byteOffset) {
        int val = (memory.timer != null) ? memory.timer.readCounter(idx) : tmcntL[idx];
        return (byteOffset == 0) ? (val & 0xFF) : ((val >> 8) & 0xFF);
    }

    // ==================== SOUND HELPERS ====================

    private void writeSoundcntL16(int val) {
        if (memory.apu == null || memory.apu.masterEnable) {
            soundcntL = val & 0xFFFF;
            if (memory.apu != null) memory.apu.soundcntL = soundcntL;
        }
    }

    private void writeSoundcntH16(int val) {
        soundcntH = val & 0xFFFF;
        if (memory.apu != null) {
            memory.apu.soundcntH = soundcntH;
            if ((val & 0x0800) != 0) memory.apu.resetFifo(0);
            if ((val & 0x8000) != 0) memory.apu.resetFifo(1);
        }
    }

    private void writeSoundbias16(int val) {
        soundbias = val & 0xFFFF;
        if (memory.apu != null) memory.apu.soundbias = soundbias & 0x03FF;
    }

    private void writeAPUReg(int addr, int val) {
        switch (addr) {
                // ==================== PSG ====================
            case 0x060:
                sound1cntL = (sound1cntL & 0xFF00) | (val & 0x7F);
                if (memory.apu != null) memory.apu.writePSG(addr, val & 0x7F);
                break;

            case 0x061:
                // unused/read-only
                break;

            case 0x062:
                sound1cntH = (sound1cntH & 0xFF00) | val;
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x063:
                sound1cntH = (sound1cntH & 0x00FF) | (val << 8);
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x064:
                sound1cntX = (sound1cntX & 0xFF00) | val;
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x065:
                sound1cntX = (sound1cntX & 0x00FF) | (val << 8);
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x068:
                sound2cntL = (sound2cntL & 0xFF00) | val;
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x069:
                sound2cntL = (sound2cntL & 0x00FF) | (val << 8);
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x06C:
                sound2cntH = (sound2cntH & 0xFF00) | val;
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x06D:
                sound2cntH = (sound2cntH & 0x00FF) | (val << 8);
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x070:
                sound3cntL = (sound3cntL & 0xFF00) | val;
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x071:
                break;

            case 0x072:
                sound3cntH = (sound3cntH & 0xFF00) | val;
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x073:
                sound3cntH = (sound3cntH & 0x00FF) | (val << 8);
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x074:
                sound3cntX = (sound3cntX & 0xFF00) | val;
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x075:
                sound3cntX = (sound3cntX & 0x00FF) | (val << 8);
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x078:
                sound4cntL = (sound4cntL & 0xFF00) | val;
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x079:
                sound4cntL = (sound4cntL & 0x00FF) | (val << 8);
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x07C:
                sound4cntH = (sound4cntH & 0xFF00) | val;
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

            case 0x07D:
                sound4cntH = (sound4cntH & 0x00FF) | (val << 8);
                if (memory.apu != null) memory.apu.writePSG(addr, val);
                break;

                // ==================== MIXER / DIRECT SOUND ====================
            case 0x080:
                // Low byte: mask like before
                if (memory.apu == null || memory.apu.masterEnable) {
                    soundcntL = (soundcntL & 0xFF00) | (val & 0xFF);
                    if (memory.apu != null) memory.apu.soundcntL = soundcntL;
                }
                break;

            case 0x081:
                if (memory.apu == null || memory.apu.masterEnable) {
                    soundcntL = (soundcntL & 0x00FF) | (val << 8);
                    if (memory.apu != null) memory.apu.soundcntL = soundcntL;
                }
                break;

            case 0x082:
                soundcntH = (soundcntH & 0xFF00) | (val & 0x0F);
                if (memory.apu != null) memory.apu.soundcntH = soundcntH;
                break;

            case 0x083:
                {
                    soundcntH = (soundcntH & 0x00FF) | (val << 8);
                    if (memory.apu != null) {
                        memory.apu.soundcntH = soundcntH;
                        if ((val & 0x08) != 0) memory.apu.resetFifo(0);
                        if ((val & 0x80) != 0) memory.apu.resetFifo(1);
                    }
                    break;
                }

            case 0x084:
                {
                    boolean masterEnabled = (val & 0x80) != 0;
                    boolean wasMasterEnabled = (soundcntX & 0x80) != 0;

                    soundcntX = masterEnabled ? (soundcntX | 0x80) : (soundcntX & ~0x80);

                    if (memory.apu != null) {
                        memory.apu.setMasterEnable(masterEnabled);
                        if (wasMasterEnabled && !masterEnabled) {
                            memory.apu.resetFifo(0);
                            memory.apu.resetFifo(1);
                        }
                    }
                    break;
                }

            case 0x085:
            case 0x086:
            case 0x087:
                break;

            case 0x088:
                soundbias = (soundbias & 0xFF00) | val;
                if (memory.apu != null) memory.apu.soundbias = soundbias & 0x03FF;
                break;

            case 0x089:
                soundbias = (soundbias & 0x00FF) | (val << 8);
                if (memory.apu != null) memory.apu.soundbias = soundbias & 0x03FF;
                break;

            case 0x08A:
            case 0x08B:
                break;

            default:
                break;
        }
    }

    private int readSoundcntX() {
        int val = soundcntX & 0x80; // master enable
        if (memory.apu != null) {
            val |= (memory.apu.getChannelStatus() & 0x0F);
        }
        return val;
    }

    private int readWaveRAM(int offset) {
        // Read from inactive bank
        int bank = (sound3cntL & 0x40) != 0 ? 0 : 1;
        return waveram[bank][offset & 15] & 0xFF;
    }

    private void writeWaveRAM(int offset, int val) {
        // Write to inactive bank
        int bank = (sound3cntL & 0x40) != 0 ? 0 : 1;
        waveram[bank][offset & 15] = (byte) val;
        if (memory.apu != null) {
            memory.apu.updateWaveRAM(bank, offset & 15, val);
        }
    }

    // ==================== AFFINE RELOAD ====================

    private void notifyAffineReload() {
        if (memory.ppu != null) {
            memory.ppu.setAffineReload(true);
        }
    }

    // ==================== ACCESSORS ====================

    public int getDispcnt() {
        return dispcnt;
    }

    public int getDispstat() {
        return dispstat;
    }

    public int getVCount() {
        return vcount;
    }

    public void setVCount(int v) {
        vcount = v & 0xFF;
    }

    public void setDispstat(int v) {
        dispstat = v;
    }

    public int getKeyinput() {
        return keyinput;
    }

    public void setKeyinput(int v) {
        keyinput = v & 0x3FF;
    }

    public int getSoundcntX() {
        return soundcntX;
    }

    public void setSoundcntXStatus(int bits, boolean set) {
        if (set) soundcntX |= bits;
        else soundcntX &= ~bits;
    }
}
