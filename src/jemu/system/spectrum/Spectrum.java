/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulates the ZX Spectrum 48K computer from Sinclair.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.spectrum;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.keyboard.*;
import jemu.core.device.sound.*;
import jemu.ui.*;
import jemu.util.diss.*;

/**
 * Emulates the ZX Spectrum 48K computer from Sinclair.
 *
 * @author Richard Wilson
 */
public class Spectrum extends Computer {

    protected static final int CYCLES_PER_SECOND = 3500000;
    protected static final int AUDIO_TEST = 0x40000000;

    protected Z80 z80 = createCPU();
    protected Memory memory = createMemory();
    protected VideoULA video = (VideoULA) addDevice(createVideo());
    protected Disassembler disassembler = new DissZ80();
    protected MatrixKeyboard keyboard = new jemu.system.zx.Keyboard();
    protected int cycles = 0;
    protected SoundPlayer player = SoundUtil.getSoundPlayer(false);
    protected byte soundByte = 0;
    protected int soundUpdate = 0;
    protected int audioAdd = player.getClockAdder(AUDIO_TEST, CYCLES_PER_SECOND / 4);

    // Tape support
    protected TapeLoader48k tapeLoader;
    protected boolean instantTapeLoad = true;

    protected static final byte RLE_TAG = (byte) 0xed;

    /** Creates a new instance of Spectrum */
    public Spectrum(String name) {
        super(name);
        video.setMemory(memory);
        z80.setMemoryDevice(video);
        z80.setCycleDevice(this);
        z80.addInputDeviceMapping(new DeviceMapping(this, 0x0001, 0x0000));
        z80.addInputDeviceMapping(new DeviceMapping(getOddPortDevice(), 0x0001, 0x0001));
        z80.addOutputDeviceMapping(new DeviceMapping(this, 0x0001, 0x0000));

        // Initialize tape loader
        tapeLoader = new TapeLoader48k(this);

        setBasePath("spectrum");
        player.play();
    }

    @Override
    public void setPalette(int index) {}

    @Override
    public void initialise() {
        memory.setROM(loadSystemROM());
        super.initialise();
    }

    protected Z80 createCPU() {
        return new Z80(CYCLES_PER_SECOND);
    }

    protected Memory createMemory() {
        return new Memory();
    }

    protected VideoULA createVideo() {
        return new VideoULA(this);
    }

    protected boolean isTapeROMLoadActive() {
        return true;
    }

    /** Compatible clones may return an unconnected bus instead of video data. */
    protected Device getOddPortDevice() {
        return video;
    }

    /** ROM selection hook for compatible machines with their own firmware. */
    protected byte[] loadSystemROM() {
        return getRom(romPath + "ZX48.ROM", 16384);
    }

    @Override
    public void dispose() {
        super.dispose();
        player.dispose();
    }

    @Override
    public void reset() {
        super.reset();
        // Rewind tape on reset
        if (tapeLoader.getTape() != null) {
            tapeLoader.getTape().rewind();
        }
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
        // Check for tape load trap (before executing instruction)
        if (instantTapeLoad && isTapeROMLoadActive()) {
            tapeLoader.checkTapeLoad();
        }

        if ((cycles++ & 0x03) == 0) {
            video.cycle();
            soundUpdate += audioAdd;
            if ((soundUpdate & AUDIO_TEST) != 0) {
                soundUpdate -= AUDIO_TEST;
                player.writeMono(soundByte);
            }
        }
    }

    @Override
    public Processor getProcessor() {
        return z80;
    }

    @Override
    public Memory getMemory() {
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

    /** Get tape loader */
    public TapeLoader48k getTapeLoader() {
        return tapeLoader;
    }

    /** Set instant tape loading enabled */
    public void setInstantTapeLoad(boolean enabled) {
        this.instantTapeLoad = enabled;
        tapeLoader.setInstantLoad(enabled);
    }

    /** Check if instant tape load is enabled */
    public boolean isInstantTapeLoad() {
        return instantTapeLoad;
    }

    @Override
    public int readPort(int port) {
        int result = keyboard.readPort(port);

        // Add tape input on bit 6 (EAR)
        if (tapeLoader.getTape() != null && !instantTapeLoad) {
            result = (result & 0xBF) | (tapeLoader.readTapeInput() & 0x40);
        }

        return result;
    }

    @Override
    public void writePort(int port, int value) {
        soundByte = (value & 0x10) == 0 ? (byte) 0x7f : (byte) 0;
        video.setBorder(value & 0x07);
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
    public void loadFileImpl(int type, String name) throws Exception {
        String lowerName = name.toLowerCase();

        // Check for TAP tape image
        if (lowerName.endsWith(".tap")) {
            byte[] data = getFile(name);
            TapeImage tape = new TapeImage(name, data);
            tapeLoader.setTape(tape);
            System.out.println("Loaded tape: " + name);
            return;
        }

        // Handle snapshot files (.z80, .sna)
        if (lowerName.endsWith(".sna")) {
            loadSNAFile(name);
            return;
        }

        // Default to Z80 format
        loadZ80File(name);
    }

    /** Load .Z80 snapshot format */
    protected void loadZ80File(String name) throws Exception {
        InputStream in = openFile(name);
        try {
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

            boolean compressed = (brhc & 0x20) != 0;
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

            byte[] mem = memory.getMemory();
            if (z80.getProgramCounter() == 0) {
                int extLen = in.read();
                if (in.read() != 0 || (extLen != 23 && extLen != 54 && extLen != 58)) {
                    throw new Exception("Unsupported Extended Z80 Snapshot Version");
                }
                byte[] hdr = new byte[extLen];
                readStream(in, hdr, 0, extLen);
                z80.setPC(getWord(hdr, 0));

                // Check hardware mode - reject 128K snapshots
                int hwMode = hdr[2] & 0xff;
                if (extLen == 23 && hwMode >= 3) {
                    throw new Exception("128K snapshot - use Spectrum128k emulator");
                }
                if (extLen >= 54 && (hwMode == 4 || hwMode == 5 || hwMode == 6)) {
                    throw new Exception("128K snapshot - use Spectrum128k emulator");
                }

                for (int blk = 0; blk < 3; blk++) {
                    readStream(in, hdr, 0, 3);
                    int size = getWord(hdr, 0);
                    int addr = 0xc000;
                    switch (hdr[2]) {
                        case 4:
                            addr = 0x8000;
                            break;
                        case 5:
                            addr = 0xc000;
                            break;
                        case 8:
                            addr = 0x4000;
                            break;
                        default:
                            throw new Exception("Illegal page: " + hdr[2]);
                    }
                    if (size == 0xffff) {
                        readStream(in, mem, addr, 0x4000);
                    } else {
                        decompress(buff, mem, addr, readStream(in, buff, 0, size));
                    }
                }
            } else if ((brhc & 0x20) != 0) {
                decompress(buff, mem, 0x4000, readStream(in, buff, 0, 65536, false));
            } else {
                in.read(mem, 0x4000, 0xc000);
            }
        } finally {
            in.close();
        }
    }

    /** Load .SNA snapshot format (48K only) */
    protected void loadSNAFile(String name) throws Exception {
        InputStream in = openFile(name);
        try {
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

            // Load 48K RAM
            byte[] mem = memory.getMemory();
            readStream(in, mem, 0x4000, 0xC000);

            // Check if this is a 128K SNA (has more data)
            if (in.available() >= 4) {
                throw new Exception("128K SNA snapshot - use Spectrum128k emulator");
            }

            // PC is on stack for 48K SNA
            int sp = z80.getSP();
            int pc = (mem[sp] & 0xff) | ((mem[sp + 1] & 0xff) << 8);
            z80.setPC(pc);
            z80.setSP((sp + 2) & 0xFFFF);

        } finally {
            in.close();
        }
    }

    protected void decompress(byte[] buff, byte[] mem, int addr, int size) {
        int ofs = 0;
        byte data;
        while (addr < 0x10000 && ofs < size) {
            data = buff[ofs++];
            if (data != RLE_TAG) {
                mem[addr++] = data;
            } else {
                data = buff[ofs];
                if (data != RLE_TAG) {
                    mem[addr++] = RLE_TAG;
                } else {
                    ofs++;
                    int count = buff[ofs++] & 0xff;
                    data = buff[ofs++];
                    while (count-- > 0) {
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
