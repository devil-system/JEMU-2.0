/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      PCem-X style emulation of the two cascaded Intel 8237A DMA controllers.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import jemu.core.device.Device;

/**
 * PCem-X style emulation of the two cascaded Intel 8237A DMA controllers.
 *
 * <p>This version intentionally follows PCem's dma.c much more closely than the previous Java
 * implementation: reset mask state, flip-flop handling, mode bits, status clearing, page registers
 * and terminal-count behaviour are modelled with the same state layout. This is especially
 * important for Sound Blaster setup tools which test DMA channel 1 very directly.
 */
final class PC486DMA extends Device {

    private static final boolean DEBUG = Boolean.getBoolean("jemu.pc486.dma.debug");

    private static final int NUM_CHANNELS = 8;
    private static final int DMA_NODATA = -1;

    // PCem dma/dma16 state, flattened to global channel indices 0..7.
    private final int[] baseAddress = new int[NUM_CHANNELS]; // ab
    private final int[] currentAddr = new int[NUM_CHANNELS]; // ac
    private final int[] baseCount = new int[NUM_CHANNELS]; // cb
    private final int[] currentCount = new int[NUM_CHANNELS]; // cc, may become -1 for TC
    private final int[] page = new int[NUM_CHANNELS];
    private final int[] mode = new int[NUM_CHANNELS];
    private final boolean[] terminal = new boolean[NUM_CHANNELS];

    private final int[] dmaRegs = new int[16];
    private final int[] dma16Regs = new int[16];
    private final int[] dmaPages = new int[16];

    private boolean flipFlop1;
    private boolean flipFlop2;
    private int mask1; // PCem dma.m, bit set = masked
    private int mask2; // PCem dma16.m, low four bits for channels 4..7
    private int status1; // PCem dma.stat
    private int status2; // PCem dma16.stat
    private int command1; // PCem dma.command
    private int command2; // PCem dma16 command (kept for symmetry)

    private int dma16LatchedWord;
    private boolean[] dma16HighBytePending = new boolean[NUM_CHANNELS];
    private final int[] dma16WriteLowByte = new int[NUM_CHANNELS];
    private final boolean[] dma16LowBytePending = new boolean[NUM_CHANNELS];

    private PC486Memory memory;

    PC486DMA() {
        super("PC AT 8237 DMA");
    }

    void setMemory(PC486Memory memory) {
        this.memory = memory;
    }

    @Override
    public void reset() {
        flipFlop1 = false;
        flipFlop2 = false;
        mask1 = 0; // PCem dma_reset(): dma.m = 0
        mask2 = 0; // PCem dma_reset(): dma16.m = 0
        status1 = 0;
        status2 = 0;
        command1 = 0;
        command2 = 0;

        for (int i = 0; i < 16; i++) {
            dmaRegs[i] = 0;
            dma16Regs[i] = 0;
            dmaPages[i] = 0;
        }
        for (int i = 0; i < NUM_CHANNELS; i++) {
            baseAddress[i] = 0;
            currentAddr[i] = 0;
            baseCount[i] = 0;
            currentCount[i] = 0;
            page[i] = 0;
            mode[i] = 0;
            terminal[i] = false;
            dma16HighBytePending[i] = false;
            dma16WriteLowByte[i] = 0;
            dma16LowBytePending[i] = false;
        }
    }

    @Override
    public int readPort(int port) {
        port &= 0xFFFF;
        if (port >= 0x00 && port <= 0x0F) {
            return readDma1(port);
        }
        if (port >= 0xC0 && port <= 0xDF) {
            return readDma2(port);
        }
        if (isPagePort(port)) {
            return dmaPages[port & 0x0F] & 0xFF;
        }
        return 0xFF;
    }

    private int readDma1(int port) {
        int reg = port & 0x0F;
        switch (reg) {
            case 0:
            case 2:
            case 4:
            case 6:
                {
                    int ch = (reg >>> 1) & 3;
                    flipFlop1 = !flipFlop1;
                    return flipFlop1 ? (currentAddr[ch] & 0xFF) : ((currentAddr[ch] >>> 8) & 0xFF);
                }
            case 1:
            case 3:
            case 5:
            case 7:
                {
                    int ch = (reg >>> 1) & 3;
                    flipFlop1 = !flipFlop1;
                    int count = currentCount[ch] & 0xFFFF;
                    return flipFlop1 ? (count & 0xFF) : ((count >>> 8) & 0xFF);
                }
            case 8:
                {
                    int s = status1 & 0xFF;
                    status1 = 0; // PCem clears full stat on read
                    return s;
                }
            case 0x0D:
                return 0;
            default:
                return dmaRegs[reg] & 0xFF;
        }
    }

    private int readDma2(int port) {
        int reg = ((port - 0xC0) >>> 1) & 0x0F;
        switch (reg) {
            case 0:
            case 2:
            case 4:
            case 6:
                {
                    int ch = 4 + ((reg >>> 1) & 3);
                    flipFlop2 = !flipFlop2;
                    return flipFlop2 ? (currentAddr[ch] & 0xFF) : ((currentAddr[ch] >>> 8) & 0xFF);
                }
            case 1:
            case 3:
            case 5:
            case 7:
                {
                    int ch = 4 + ((reg >>> 1) & 3);
                    flipFlop2 = !flipFlop2;
                    int count = currentCount[ch] & 0xFFFF;
                    return flipFlop2 ? (count & 0xFF) : ((count >>> 8) & 0xFF);
                }
            case 8:
                {
                    int s = status2 & 0xFF;
                    status2 = 0;
                    return s;
                }
            default:
                return dma16Regs[reg] & 0xFF;
        }
    }

    @Override
    public void writePort(int port, int value) {
        port &= 0xFFFF;
        value &= 0xFF;
        if (port >= 0x00 && port <= 0x0F) {
            writeDma1(port, value);
            return;
        }
        if (port >= 0xC0 && port <= 0xDF) {
            writeDma2(port, value);
            return;
        }
        if (isPagePort(port)) {
            writePage(port, value);
        }
    }

    private void writeDma1(int port, int value) {
        int reg = port & 0x0F;
        dmaRegs[reg] = value;
        switch (reg) {
            case 0:
            case 2:
            case 4:
            case 6:
                {
                    int ch = (reg >>> 1) & 3;
                    flipFlop1 = !flipFlop1;
                    if (flipFlop1) baseAddress[ch] = (baseAddress[ch] & 0xFF00) | value;
                    else baseAddress[ch] = (baseAddress[ch] & 0x00FF) | (value << 8);
                    currentAddr[ch] = baseAddress[ch] & 0xFFFF;
                    dbg("DMA1 ch%d addr=%04X", ch, currentAddr[ch]);
                    return;
                }
            case 1:
            case 3:
            case 5:
            case 7:
                {
                    int ch = (reg >>> 1) & 3;
                    flipFlop1 = !flipFlop1;
                    if (flipFlop1) baseCount[ch] = (baseCount[ch] & 0xFF00) | value;
                    else baseCount[ch] = (baseCount[ch] & 0x00FF) | (value << 8);
                    currentCount[ch] = baseCount[ch] & 0xFFFF;
                    dbg("DMA1 ch%d count=%04X", ch, currentCount[ch]);
                    return;
                }
            case 8:
                command1 = value;
                return;
            case 0x0A:
                if ((value & 4) != 0) mask1 |= (1 << (value & 3));
                else mask1 &= ~(1 << (value & 3));
                return;
            case 0x0B:
                mode[value & 3] = value;
                return;
            case 0x0C:
                flipFlop1 = false;
                return;
            case 0x0D:
                flipFlop1 = false;
                mask1 = 0x0F; // PCem master clear masks all DMA1 channels
                return;
            case 0x0E:
                mask1 = 0;
                return;
            case 0x0F:
                mask1 = value & 0x0F;
                return;
            default:
                return;
        }
    }

    private void writeDma2(int port, int value) {
        int reg = ((port - 0xC0) >>> 1) & 0x0F;
        dma16Regs[reg] = value;
        switch (reg) {
            case 0:
            case 2:
            case 4:
            case 6:
                {
                    int ch = 4 + ((reg >>> 1) & 3);
                    flipFlop2 = !flipFlop2;
                    if (flipFlop2) baseAddress[ch] = (baseAddress[ch] & 0xFF00) | value;
                    else baseAddress[ch] = (baseAddress[ch] & 0x00FF) | (value << 8);
                    currentAddr[ch] = baseAddress[ch] & 0xFFFF;
                    clearDma16ByteLatch(ch);
                    dbg("DMA2 ch%d addr=%04X", ch, currentAddr[ch]);
                    return;
                }
            case 1:
            case 3:
            case 5:
            case 7:
                {
                    int ch = 4 + ((reg >>> 1) & 3);
                    flipFlop2 = !flipFlop2;
                    if (flipFlop2) baseCount[ch] = (baseCount[ch] & 0xFF00) | value;
                    else baseCount[ch] = (baseCount[ch] & 0x00FF) | (value << 8);
                    currentCount[ch] = baseCount[ch] & 0xFFFF;
                    clearDma16ByteLatch(ch);
                    dbg("DMA2 ch%d count=%04X", ch, currentCount[ch]);
                    return;
                }
            case 8:
                command2 = value;
                return;
            case 0x0A:
                if ((value & 4) != 0) mask2 |= (1 << (value & 3));
                else mask2 &= ~(1 << (value & 3));
                return;
            case 0x0B:
                int ch = 4 + (value & 3);
                mode[ch] = value;
                clearDma16ByteLatch(ch);
                return;
            case 0x0C:
                flipFlop2 = false;
                return;
            case 0x0D:
                flipFlop2 = false;
                mask2 = 0x0F;
                for (int latchChannel = 4; latchChannel < NUM_CHANNELS; latchChannel++) {
                    clearDma16ByteLatch(latchChannel);
                }
                return;
            case 0x0E:
                mask2 = 0;
                return;
            case 0x0F:
                mask2 = value & 0x0F;
                return;
            default:
                return;
        }
    }

    private boolean isPagePort(int port) {
        return (port >= 0x80 && port <= 0x87) || (port >= 0x88 && port <= 0x8F);
    }

    private void writePage(int port, int value) {
        int idx = port & 0x0F;
        dmaPages[idx] = value & 0xFF;
        switch (idx) {
            case 0x1:
                page[2] = value & 0xFF;
                break;
            case 0x2:
                page[3] = value & 0xFF;
                break;
            case 0x3:
                page[1] = value & 0xFF;
                break;
            case 0x7:
                page[0] = value & 0xFF;
                break;
            case 0x9:
                page[6] = value & 0xFF;
                break;
            case 0xA:
                page[7] = value & 0xFF;
                break;
            case 0xB:
                page[5] = value & 0xFF;
                break;
            case 0xF:
                page[4] = value & 0xFF;
                break;
            default:
                break;
        }
    }

    int transferToMemory(int channel, byte[] data, int offset, int length) {
        if (!validBuffer(data, offset, length)) return 0;
        int transferred = 0;
        while (transferred < length && offset + transferred < data.length) {
            int result = dmaChannelWriteByte(channel, data[offset + transferred] & 0xFF);
            if (result == DMA_NODATA) break;
            transferred++;
        }
        return transferred;
    }

    int transferFromMemory(int channel, byte[] data, int offset, int length) {
        if (!validBuffer(data, offset, length)) return 0;
        int transferred = 0;
        while (transferred < length && offset + transferred < data.length) {
            int value = dmaChannelReadByte(channel);
            if (value == DMA_NODATA) break;
            data[offset + transferred] = (byte) (value & 0xFF);
            transferred++;
        }
        return transferred;
    }

    private int dmaChannelReadByte(int channel) {
        if (memory == null || channel < 0 || channel >= NUM_CHANNELS) return DMA_NODATA;
        if (channel < 4) {
            if ((command1 & 0x04) != 0 || (mask1 & (1 << channel)) != 0) return DMA_NODATA;
            if ((mode[channel] & 0x0C) != 0x08) return DMA_NODATA; // read from memory
            int value =
                    memory.readByte((currentAddr[channel] + (page[channel] << 16)) & 0xFFFFFF)
                            & 0xFF;
            advance8(channel);
            return value;
        }

        // Byte-oriented bridge for callers which read SB16 words as two bytes.
        if (dma16HighBytePending[channel]) {
            dma16HighBytePending[channel] = false;
            return (dma16LatchedWord >>> 8) & 0xFF;
        }
        int word = dmaChannelReadWord16(channel);
        if (word == DMA_NODATA) return DMA_NODATA;
        dma16LatchedWord = word & 0xFFFF;
        dma16HighBytePending[channel] = true;
        return dma16LatchedWord & 0xFF;
    }

    private int dmaChannelReadWord16(int channel) {
        int c = channel & 3;
        if ((command2 & 0x04) != 0 || (mask2 & (1 << c)) != 0) return DMA_NODATA;
        if ((mode[channel] & 0x0C) != 0x08) return DMA_NODATA;
        int addr = ((currentAddr[channel] << 1) + ((page[channel] & ~1) << 16)) & 0xFFFFFF;
        int lo = memory.readByte(addr) & 0xFF;
        int hi = memory.readByte((addr + 1) & 0xFFFFFF) & 0xFF;
        advance16(channel);
        return lo | (hi << 8);
    }

    private void clearDma16ByteLatch(int channel) {
        if (channel < 4 || channel >= NUM_CHANNELS) return;
        dma16HighBytePending[channel] = false;
        dma16LowBytePending[channel] = false;
        dma16WriteLowByte[channel] = 0;
    }

    private int dmaChannelWriteByte(int channel, int value) {
        if (memory == null || channel < 0 || channel >= NUM_CHANNELS) return DMA_NODATA;
        if (channel < 4) {
            if ((command1 & 0x04) != 0 || (mask1 & (1 << channel)) != 0) return DMA_NODATA;
            if ((mode[channel] & 0x0C) != 0x04) return DMA_NODATA; // write to memory
            memory.writeByte(
                    (currentAddr[channel] + (page[channel] << 16)) & 0xFFFFFF, value & 0xFF);
            advance8(channel);
            return 0;
        }
        int c = channel & 3;
        if ((command2 & 0x04) != 0 || (mask2 & (1 << c)) != 0) return DMA_NODATA;
        if ((mode[channel] & 0x0C) != 0x04) return DMA_NODATA; // write to memory

        if (!dma16LowBytePending[channel]) {
            dma16WriteLowByte[channel] = value & 0xFF;
            dma16LowBytePending[channel] = true;
            return 0;
        }

        int addr = ((currentAddr[channel] << 1) + ((page[channel] & ~1) << 16)) & 0xFFFFFF;
        memory.writeByte(addr, dma16WriteLowByte[channel] & 0xFF);
        memory.writeByte((addr + 1) & 0xFFFFFF, value & 0xFF);
        dma16LowBytePending[channel] = false;
        advance16(channel);
        return 0;
    }

    private void advance8(int channel) {
        if ((mode[channel] & 0x20) != 0) currentAddr[channel] = (currentAddr[channel] - 1) & 0xFFFF;
        else currentAddr[channel] = (currentAddr[channel] + 1) & 0xFFFF;
        currentCount[channel]--;
        if (currentCount[channel] < 0) {
            setTerminal(channel);
            if ((mode[channel] & 0x10) != 0) {
                currentCount[channel] = baseCount[channel] & 0xFFFF;
                currentAddr[channel] = baseAddress[channel] & 0xFFFF;
            } else {
                mask1 |= 1 << channel;
            }
        }
    }

    private void advance16(int channel) {
        int c = channel & 3;
        if ((mode[channel] & 0x20) != 0) currentAddr[channel] = (currentAddr[channel] - 1) & 0xFFFF;
        else currentAddr[channel] = (currentAddr[channel] + 1) & 0xFFFF;
        currentCount[channel]--;
        if (currentCount[channel] < 0) {
            setTerminal(channel);
            if ((mode[channel] & 0x10) != 0) {
                currentCount[channel] = baseCount[channel] & 0xFFFF;
                currentAddr[channel] = baseAddress[channel] & 0xFFFF;
            } else {
                mask2 |= 1 << c;
            }
        }
    }

    private void setTerminal(int channel) {
        terminal[channel] = true;
        if (channel < 4) status1 |= (1 << channel);
        else status2 |= (1 << (channel - 4));
    }

    private boolean validBuffer(byte[] data, int offset, int length) {
        return data != null && offset >= 0 && offset < data.length && length > 0;
    }

    boolean isTerminalCount(int channel) {
        if (channel < 0 || channel >= NUM_CHANNELS) return false;
        return terminal[channel];
    }

    void clearTerminalCount(int channel) {
        if (channel < 0 || channel >= NUM_CHANNELS) return;
        terminal[channel] = false;
        if (channel < 4) status1 &= ~(1 << channel);
        else status2 &= ~(1 << (channel - 4));
    }

    String getChannelState(int channel) {
        if (channel < 0 || channel >= NUM_CHANNELS) return "invalid channel";
        return String.format(
                "ch%d: addr=%04X count=%04X page=%02X mode=%02X "
                        + "masked=%b terminal=%b base_addr=%04X base_count=%04X",
                channel,
                currentAddr[channel] & 0xFFFF,
                currentCount[channel] & 0xFFFF,
                page[channel] & 0xFF,
                mode[channel] & 0xFF,
                isMasked(channel),
                terminal[channel],
                baseAddress[channel] & 0xFFFF,
                baseCount[channel] & 0xFFFF);
    }

    boolean isChannelReady(int channel) {
        if (channel < 0 || channel >= NUM_CHANNELS) return false;
        return !isMasked(channel);
    }

    private boolean isMasked(int channel) {
        if (channel < 4) return (mask1 & (1 << channel)) != 0;
        return (mask2 & (1 << (channel & 3))) != 0;
    }

    private static void dbg(String format, Object... args) {
        if (DEBUG) System.out.printf("[DMA] " + format + "%n", args);
    }
}
