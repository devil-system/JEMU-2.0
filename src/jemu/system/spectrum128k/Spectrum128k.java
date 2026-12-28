/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulates the ZX Spectrum 128K/+2/+3 computer from Sinclair/Amstrad.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.spectrum128k;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.keyboard.*;
import jemu.core.device.sound.*;
import jemu.core.device.storage.floppy.*;
import jemu.system.spectrum.TapeImage;
import jemu.ui.*;
import jemu.util.diss.*;

/**
 * Emulates the ZX Spectrum 128K/+2/+3 computer from Sinclair/Amstrad.
 *
 * <p>Timing: - CPU: 3.5469 MHz (Z80A) - AY-3-8912: 1.7734 MHz (directly clocked, CPU / 2) - Frame:
 * 70908 T-states (50.01 Hz)
 *
 * <p>The AY has an internal 8:1 divider, so effective tone generation is at ~221 kHz. We call
 * psg.cycle() every 4 T-states (1 video cycle). Since AY runs at CPU/2, we need to call it every
 * OTHER video cycle, OR adjust the internal divider.
 *
 * @author Richard Wilson
 */
public class Spectrum128k extends Computer {

    // Machine types
    public static final int TYPE_128K = 0;
    public static final int TYPE_PLUS3 = 1;

    public static int TYPE = TYPE_128K;

    protected static final int CYCLES_PER_SECOND = 3546900;
    protected static final int AUDIO_TEST = 0x40000000;

    protected int machineType = TYPE_128K;

    protected Z80 z80 = new Z80(CYCLES_PER_SECOND);
    protected Memory128k memory = new Memory128k();
    protected VideoULA128k video = (VideoULA128k) addDevice(new VideoULA128k(this));
    protected Disassembler disassembler = new DissZ80();
    protected MatrixKeyboard keyboard = new jemu.system.zx.Keyboard();
    protected AY_3_8910 psg = (AY_3_8910) addDevice(new AY_3_8910());

    // +3 Floppy disk controller
    protected UPD765A fdc = null;
    protected Drive[] floppies = new Drive[2];
    protected boolean motorOn = false;

    // Tape support
    protected TapeLoader tapeLoader;
    protected boolean instantTapeLoad = true;

    protected int cycles = 0;
    protected SoundPlayer player;
    protected byte soundByte = 0;
    protected int soundUpdate = 0;
    protected int audioAdd;

    // Port 0x7FFD - Memory paging control
    protected int pagingRegister = 0;
    protected boolean pagingLocked = false;

    // Port 0x1FFD - +3 extended paging control
    protected int plus3PagingRegister = 0;

    // AY chip - last written data value for BDIR/BC control
    protected int ayDataLatch = 0;

    protected static final byte RLE_TAG = (byte) 0xed;

    // PSG control values for Spectrum
    protected static final int PSG_INACTIVE = 0;
    protected static final int PSG_READ = AY_3_8910.BC2_MASK | AY_3_8910.BC1_MASK;
    protected static final int PSG_WRITE = AY_3_8910.BC2_MASK | AY_3_8910.BDIR_MASK;
    protected static final int PSG_LATCH =
            AY_3_8910.BC2_MASK | AY_3_8910.BDIR_MASK | AY_3_8910.BC1_MASK;

    /** Creates a new instance of Spectrum128k with specified type */
    public Spectrum128k(String name) {
        super(name);
        boolean is3Plus = "SPECTRUM128+3".equalsIgnoreCase(name);
        if (is3Plus) {
            TYPE = TYPE_PLUS3;
            setBasePath("spectrum+3");
        } else {
            TYPE = TYPE_128K;
            setBasePath("spectrum128k");
        }
        this.machineType = TYPE;

        video.setMemory(memory);
        z80.setMemoryDevice(video);
        z80.setCycleDevice(this);

        // I/O port mappings - handle all in readPort/writePort
        z80.addInputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0x0000, 0x0000));

        // Initialize +3 specific hardware
        if (machineType == TYPE_PLUS3) {
            initPlus3Hardware();
        }

        // Initialize PSG
        // The AY is clocked at 1.7734 MHz on Spectrum 128K
        // We call cycle() every 4 T-states = 886725 times/second
        // AY internal divider is 8, so it updates 110841 times/second
        // For correct pitch, we set clock speed to match our call rate * internal divider
        // Since we call every 4 T-states: 3546900/4 = 886725 calls/second
        // AY divides by 8 internally, so effective rate = 110841 Hz
        // Real AY at 1.7734 MHz / 8 = 221681 Hz
        // So we're running at half speed! Need to call twice as often or halve the divider.
        //
        // Solution: Set clockSpeed to actual AY clock (1.7734 MHz) but since CPC also
        // uses this code, we can't change the AY class. Instead, call it every 2 T-states.
        psg.setClockSpeed(CYCLES_PER_SECOND); // This is used for reference, not timing

        // Initialize tape loader
        tapeLoader = new TapeLoader(this);

        // Use PSG's sound player
        player = psg.getSoundPlayer();
        audioAdd = player.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND / 4);
    }

    /** Initialize +3 specific hardware (FDC, extended paging) */
    protected void initPlus3Hardware() {
        fdc = (UPD765A) addDevice(new UPD765A(4));
        fdc.setDrive(0, floppies[0] = new Drive(1));
        fdc.setDrive(1, floppies[1] = new Drive(1));

        memory.setPlus3Mode(true);
    }

    @Override
    public void setPalette(int index) {}

    @Override
    public void initialise() {
        if (machineType == TYPE_PLUS3) {
            byte[] rom0 = getRom(romPath + "PLUS3_0.ROM", 16384);
            byte[] rom1 = getRom(romPath + "PLUS3_1.ROM", 16384);
            byte[] rom2 = getRom(romPath + "PLUS3_2.ROM", 16384);
            byte[] rom3 = getRom(romPath + "PLUS3_3.ROM", 16384);

            if (rom0 == null || rom1 == null || rom2 == null || rom3 == null) {
                byte[] combinedRom = getRom(romPath + "PLUS3.ROM", 65536);
                if (combinedRom != null) {
                    rom0 = new byte[16384];
                    rom1 = new byte[16384];
                    rom2 = new byte[16384];
                    rom3 = new byte[16384];
                    System.arraycopy(combinedRom, 0, rom0, 0, 16384);
                    System.arraycopy(combinedRom, 16384, rom1, 0, 16384);
                    System.arraycopy(combinedRom, 32768, rom2, 0, 16384);
                    System.arraycopy(combinedRom, 49152, rom3, 0, 16384);
                }
            }
            memory.setPlus3ROMs(rom0, rom1, rom2, rom3);
        } else {
            byte[] rom128 = getRom(romPath + "ZX128_0.ROM", 16384);
            byte[] rom48 = getRom(romPath + "ZX128_1.ROM", 16384);

            if (rom128 == null || rom48 == null) {
                byte[] combinedRom = getRom(romPath + "ZX128.ROM", 32768);
                if (combinedRom != null) {
                    rom128 = new byte[16384];
                    rom48 = new byte[16384];
                    System.arraycopy(combinedRom, 0, rom128, 0, 16384);
                    System.arraycopy(combinedRom, 16384, rom48, 0, 16384);
                } else {
                    rom48 = getRom(romPath + "ZX48.ROM", 16384);
                    rom128 = rom48;
                }
            }
            memory.setROMs(rom128, rom48);
        }

        setTimer(psg.getSoundPlayer());
        super.initialise();
        psg.getSoundPlayer().play();
    }

    @Override
    public void dispose() {
        super.dispose();
        player.dispose();
    }

    @Override
    public void reset() {
        super.reset();
        pagingRegister = 0;
        pagingLocked = false;
        plus3PagingRegister = 0;
        memory.setPaging(0);
        memory.setPlus3Paging(0);
        ayDataLatch = 0;
        psg.reset();
        if (fdc != null) {
            fdc.reset();
            motorOn = false;
        }
        if (tapeLoader.getTape() != null) {
            tapeLoader.getTape().rewind();
        }
        player.resync();
    }

    @Override
    public void setFrameSkip(int value) {
        super.setFrameSkip(value);
        video.setRendering(value == 0);
    }

    protected void vSync() {
        if (frameSkip == 0) {
            display.setStretchToScale(false);
            getBorderColor();
            display.updateImage(true);
        }
        syncProcessor();
    }

    @Override
    public void cycle() {
        // Check for tape load trap
        if (instantTapeLoad) {
            tapeLoader.checkTapeLoad();
        }

        // PSG needs to be called every 2 T-states for correct Spectrum 128K timing
        // AY clock = 1.7734 MHz = CPU / 2
        // AY internal divider = 8
        // So we need 2x the call rate compared to video cycles
        if ((cycles & 0x01) == 0) {
            psg.cycle();
        }

        if ((cycles++ & 0x03) == 0) {
            video.cycle();

            // Run FDC if present
            if (fdc != null) {
                fdc.cycle();
            }

            // Audio output
            soundUpdate += audioAdd;
            if ((soundUpdate & AUDIO_TEST) != 0) {
                soundUpdate -= AUDIO_TEST;
                writeMixedAudio();
            }
        }
    }

    /** Mix beeper sound with AY chip output */
    protected void writeMixedAudio() {
        int beeper = (soundByte & 0x7f);

        int ayLeft = psg.outA + psg.outB;
        int ayRight = psg.outB + psg.outC;

        int left = Math.min(255, beeper + ayLeft);
        int right = Math.min(255, beeper + ayRight);

        player.writeStereo(left, right);
    }

    @Override
    public Processor getProcessor() {
        return z80;
    }

    public Memory128k getMemory() {
        return memory;
    }

    @Override
    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    public Dimension getDisplaySize(boolean large) {
        return video.getDisplaySize(large);
    }

    @Override
    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    @Override
    public void setDisplay(Display value) {
        super.setDisplay(value);
        video.setDisplay(value);
    }

    public TapeLoader getTapeLoader() {
        return tapeLoader;
    }

    public void setInstantTapeLoad(boolean enabled) {
        this.instantTapeLoad = enabled;
        tapeLoader.setInstantLoad(enabled);
    }

    public boolean isInstantTapeLoad() {
        return instantTapeLoad;
    }

    @Override
    public int readPort(int port) {
        port &= 0xFFFF;
        int result = 0xFF;

        if ((port & 0x0001) == 0) {
            result = keyboard.readPort(port);

            if (tapeLoader.getTape() != null && !instantTapeLoad) {
                result = (result & 0xBF) | (tapeLoader.readTapeInput() & 0x40);
            }
        } else if ((port & 0xC002) == 0xC000) {
            psg.setBDIR_BC2_BC1(PSG_READ, ayDataLatch);
            result = psg.readPort(0);
            psg.setBDIR_BC2_BC1(PSG_INACTIVE, ayDataLatch);
        } else if (machineType == TYPE_PLUS3 && fdc != null) {
            if ((port & 0xE002) == 0x2000) {
                if ((port & 0x1000) == 0) {
                    result = fdc.readPort(0);
                } else {
                    result = fdc.readPort(1);
                }
            }
        }

        return result;
    }

    @Override
    public void writePort(int port, int value) {
        port &= 0xFFFF;

        if ((port & 0x0001) == 0) {
            soundByte = (value & 0x10) == 0 ? (byte) 0x00 : (byte) 0x40;
            video.setBorder(value & 0x07);

        } else if ((port & 0xC002) == 0x4000) {
            if (!pagingLocked) {
                pagingRegister = value;
                memory.setPaging(value);
                video.setScreenBank((value & 0x08) != 0 ? 7 : 5);

                if ((value & 0x20) != 0) {
                    pagingLocked = true;
                }
            }

        } else if ((port & 0xC002) == 0xC000) {
            ayDataLatch = value;
            psg.setBDIR_BC2_BC1(PSG_LATCH, value);
            psg.setBDIR_BC2_BC1(PSG_INACTIVE, value);

        } else if ((port & 0xC002) == 0x8000) {
            ayDataLatch = value;
            psg.setBDIR_BC2_BC1(PSG_WRITE, value);
            psg.setBDIR_BC2_BC1(PSG_INACTIVE, value);

        } else if (machineType == TYPE_PLUS3 && fdc != null) {
            if ((port & 0xF002) == 0x1000) {
                writePlus3Control(value);
            } else if ((port & 0xE002) == 0x2000 && (port & 0x1000) != 0) {
                fdc.writePort(1, value);
            }
        }
    }

    protected void writePlus3Control(int value) {
        plus3PagingRegister = value;

        boolean newMotorOn = (value & 0x08) != 0;
        if (newMotorOn != motorOn) {
            motorOn = newMotorOn;
        }

        memory.setPlus3Paging(value);
    }

    @Override
    public void keyPressed(KeyEvent e) {
        keyboard.keyPressed(e.getKeyCode());
    }

    @Override
    public void keyReleased(KeyEvent e) {
        keyboard.keyReleased(e.getKeyCode());
    }

    @Override
    public Drive[] getFloppyDrives() {
        return floppies;
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lowerName = name.toLowerCase();

        if (lowerName.endsWith(".dsk") || lowerName.endsWith(".edsk")) {
            if (fdc != null && floppies[0] != null) {
                byte[] data = getFile(name);
                if (data == null) {
                    throw new Exception("Cannot read disk file: " + name);
                }
                floppies[0].setDisc(Drive.BOTH_HEADS, new SpectrumDiscImage(name, data));
                System.out.println("Loaded disk: " + name);
            } else {
                throw new Exception("Disk loading requires +3 mode");
            }
            return;
        }

        if (lowerName.endsWith(".tap")) {
            byte[] data = getFile(name);
            if (data == null) {
                throw new Exception("Cannot read tape file: " + name);
            }
            TapeImage tape = new TapeImage(name, data);
            tapeLoader.setTape(tape);
            System.out.println("Loaded tape: " + name);
            return;
        }

        InputStream in = openFile(name);
        try {
            if (lowerName.endsWith(".z80")) {
                loadZ80File(in);
            } else if (lowerName.endsWith(".sna")) {
                loadSNAFile(in);
            } else {
                loadZ80File(in);
            }
        } finally {
            in.close();
            player.resync();
        }
    }

    protected void loadZ80File(InputStream in) throws Exception {
        byte[] header = new byte[30];
        byte[] buff = new byte[65536];

        readStream(in, header, 0, 30);

        z80.setAF(getWordBE(header, 0));
        z80.setBC(getWord(header, 2));
        z80.setHL(getWord(header, 4));
        z80.setPC(getWord(header, 6));
        z80.setSP(getWord(header, 8));
        z80.setI(header[10] & 0xff);
        int brhc = header[12] & 0xff;
        z80.setR((header[11] | ((brhc & 0x01) << 7)) & 0xff);

        video.setBorder(brhc == 0xff ? 0 : (brhc >> 1) & 0x07);

        z80.setDE(getWord(header, 13));
        z80.setBC1(getWord(header, 15));
        z80.setDE1(getWord(header, 17));
        z80.setHL1(getWord(header, 19));
        z80.setAF1(getWordBE(header, 21));

        z80.setIY(getWord(header, 23));
        z80.setIX(getWord(header, 25));
        z80.setIFF1(header[27] != 0);
        z80.setIFF2(header[28] != 0);
        int im = header[29] & 0x03;
        z80.setIM(im == 3 ? 2 : im);

        if (z80.getProgramCounter() == 0) {
            int extLen = in.read();
            if (in.read() != 0) {
                throw new Exception("Unsupported Extended Z80 Snapshot Version");
            }

            byte[] hdr = new byte[Math.max(extLen, 58)];
            readStream(in, hdr, 0, extLen);
            z80.setPC(getWord(hdr, 0));

            int hwMode = hdr[2] & 0xff;
            boolean is128K =
                    (extLen == 23 && hwMode >= 3)
                            || (extLen >= 54
                                    && (hwMode == 4
                                            || hwMode == 5
                                            || hwMode == 6
                                            || hwMode == 7
                                            || hwMode == 8
                                            || hwMode == 12));

            if (is128K) {
                int pagingValue = hdr[3] & 0xff;
                pagingRegister = pagingValue;
                pagingLocked = (pagingValue & 0x20) != 0;
                memory.setPaging(pagingValue);
                video.setScreenBank((pagingValue & 0x08) != 0 ? 7 : 5);

                if (extLen >= 55 && (hwMode == 7 || hwMode == 8 || hwMode == 12)) {
                    plus3PagingRegister = hdr[54] & 0xff;
                    memory.setPlus3Paging(plus3PagingRegister);
                }
            }

            if (extLen >= 54 && is128K) {
                psg.reset();
                for (int i = 0; i < 16; i++) {
                    psg.setSelectedRegister(i);
                    psg.setRegister(i, hdr[9 + i] & 0xff);
                }
            }

            while (in.available() > 0) {
                byte[] blockHdr = new byte[3];
                if (readStream(in, blockHdr, 0, 3) < 3) {
                    break;
                }

                int size = getWord(blockHdr, 0);
                int page = blockHdr[2] & 0xff;

                int ramBank = mapPageToBank(page, is128K);
                if (ramBank < 0) {
                    continue;
                }

                byte[] mem = memory.getRamBank(ramBank);
                if (mem == null) {
                    continue;
                }

                if (size == 0xffff) {
                    readStream(in, mem, 0, 0x4000);
                } else {
                    readStream(in, buff, 0, size);
                    decompress(buff, mem, 0, size);
                }
            }
        } else {
            byte[] mem = memory.getRamBank(5);
            if ((brhc & 0x20) != 0) {
                int size = readStream(in, buff, 0, 65536, false);
                decompress(buff, mem, 0, size);
            } else {
                in.read(mem, 0, 0x4000);
                mem = memory.getRamBank(2);
                in.read(mem, 0, 0x4000);
                mem = memory.getRamBank(0);
                in.read(mem, 0, 0x4000);
            }
        }
    }

    protected int mapPageToBank(int page, boolean is128K) {
        if (is128K) {
            if (page >= 3 && page <= 10) {
                return page - 3;
            }
        } else {
            switch (page) {
                case 4:
                    return 2;
                case 5:
                    return 0;
                case 8:
                    return 5;
            }
        }
        return -1;
    }

    protected void loadSNAFile(InputStream in) throws Exception {
        byte[] header = new byte[27];
        readStream(in, header, 0, 27);

        z80.setI(header[0] & 0xff);
        z80.setHL1(getWord(header, 1));
        z80.setDE1(getWord(header, 3));
        z80.setBC1(getWord(header, 5));
        z80.setAF1(getWord(header, 7));
        z80.setHL(getWord(header, 9));
        z80.setDE(getWord(header, 11));
        z80.setBC(getWord(header, 13));
        z80.setIY(getWord(header, 15));
        z80.setIX(getWord(header, 17));
        z80.setIFF1((header[19] & 0x04) != 0);
        z80.setIFF2((header[19] & 0x04) != 0);
        z80.setR(header[20] & 0xff);
        z80.setAF(getWord(header, 21));
        z80.setSP(getWord(header, 23));
        z80.setIM(header[25] & 0x03);
        video.setBorder(header[26] & 0x07);

        byte[] ram5 = memory.getRamBank(5);
        byte[] ram2 = memory.getRamBank(2);
        readStream(in, ram5, 0, 0x4000);
        readStream(in, ram2, 0, 0x4000);

        byte[] tempBank = new byte[0x4000];
        readStream(in, tempBank, 0, 0x4000);

        if (in.available() >= 4) {
            int pc = in.read() | (in.read() << 8);
            int port7ffd = in.read();
            in.read();

            z80.setPC(pc);

            int currentBank = port7ffd & 0x07;
            pagingRegister = port7ffd;
            pagingLocked = (port7ffd & 0x20) != 0;
            memory.setPaging(port7ffd);
            video.setScreenBank((port7ffd & 0x08) != 0 ? 7 : 5);

            byte[] bankDest = memory.getRamBank(currentBank);
            System.arraycopy(tempBank, 0, bankDest, 0, 0x4000);

            for (int bank = 0; bank < 8; bank++) {
                if (bank != 5 && bank != 2 && bank != currentBank) {
                    byte[] ramBank = memory.getRamBank(bank);
                    if (in.available() >= 0x4000) {
                        readStream(in, ramBank, 0, 0x4000);
                    }
                }
            }
        } else {
            System.arraycopy(tempBank, 0, memory.getRamBank(0), 0, 0x4000);

            int sp = z80.getSP();
            byte[] ramAtSP;
            int offset;
            if (sp >= 0x4000 && sp < 0x8000) {
                ramAtSP = memory.getRamBank(5);
                offset = sp - 0x4000;
            } else if (sp >= 0x8000 && sp < 0xC000) {
                ramAtSP = memory.getRamBank(2);
                offset = sp - 0x8000;
            } else {
                ramAtSP = memory.getRamBank(0);
                offset = sp - 0xC000;
            }
            if (offset >= 0 && offset + 1 < ramAtSP.length) {
                int pc = (ramAtSP[offset] & 0xff) | ((ramAtSP[offset + 1] & 0xff) << 8);
                z80.setPC(pc);
            }
            z80.setSP(sp + 2);
        }
    }

    protected void decompress(byte[] buff, byte[] mem, int addr, int size) {
        int ofs = 0;
        byte data;
        int memSize = mem.length;
        while (addr < memSize && ofs < size) {
            data = buff[ofs++];
            if (data != RLE_TAG) {
                mem[addr++] = data;
            } else {
                if (ofs >= size) {
                    break;
                }
                data = buff[ofs];
                if (data != RLE_TAG) {
                    mem[addr++] = RLE_TAG;
                } else {
                    ofs++;
                    if (ofs + 1 >= size) {
                        break;
                    }
                    int count = buff[ofs++] & 0xff;
                    data = buff[ofs++];
                    while (count-- > 0 && addr < memSize) {
                        mem[addr++] = data;
                    }
                }
            }
        }
    }

    @Override
    public void displayLostFocus() {
        keyboard.reset();
    }

    public int getBorderColor() {
        display.setBorderColor(video.border);
        return video.border;
    }

    @Override
    protected jemu.core.device.tape.TapeDeck createTapeDeck() {
        return new jemu.core.device.tape.TapeDeck(this, () -> tapeLoader.getTape() != null, "tap")
                .transport(
                        null,
                        null,
                        () -> tapeLoader.getTape().rewind(),
                        () -> tapeLoader.setTape(null))
                .name(() -> tapeLoader.getTape().getFilename())
                .progress(
                        () ->
                                tapeLoader.getTape().getBlockCount() == 0
                                        ? 0
                                        : 100
                                                * tapeLoader.getTape().getCurrentBlockIndex()
                                                / tapeLoader.getTape().getBlockCount())
                .status(
                        () ->
                                "ROM-controlled instant loader; use LOAD. Block selection is available.")
                .blocks(
                        () -> tapeLoader.getTape().getBlockCount(),
                        () -> tapeLoader.getTape().getCurrentBlockIndex(),
                        i ->
                                "Block "
                                        + (i + 1)
                                        + ": "
                                        + tapeLoader.getTape().getBlock(i).toString(),
                        i -> tapeLoader.getTape().setCurrentBlock(i));
    }
}
