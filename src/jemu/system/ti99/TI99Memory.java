/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TI-99/4A 16-bit CPU memory map.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.ti99;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import jemu.core.device.memory.Memory;

/**
 * TI-99/4A 16-bit CPU memory map. The TMS9900 presents a byte-addressed 64K bus, although normal
 * instructions access aligned big-endian words.
 */
public class TI99Memory extends Memory {

    private final byte[] memory = new byte[0x10000];
    private final byte[] consoleRom = new byte[0x2000];
    private final byte[] grom = new byte[0x10000];
    private final byte[] scratchpad = new byte[0x100];
    private byte[] cartridge = new byte[0];
    private int cartridgeBank;
    private boolean cartridgeInverted;
    private final byte[] dsr = new byte[0x2000];
    private boolean consoleRomLoaded;
    private boolean cartridgeLoaded;
    private int gromAddress;
    private int gromPrefetch;
    private boolean gromAddressHigh;
    private boolean gromWriteEnabled;

    private TI99VDP vdp;
    private TI99Keyboard keyboard;
    private TI99Sound sound;
    private TI99Speech speech;
    private Runnable waitClock;
    private TI99Floppy floppy;

    public void connectFloppy(TI99Floppy value) {
        floppy = value;
    }

    public void connectSpeech(TI99Speech device, Runnable clock) {
        speech = device;
        waitClock = clock;
    }

    public TI99Memory() {
        super("TI-99/4A Memory", 0x10000);
    }

    public void connect(TI99VDP value, TI99Keyboard keys, TI99Sound audio) {
        vdp = value;
        keyboard = keys;
        sound = audio;
    }

    @Override
    public void reset() {
        for (int i = 0x2000; i < memory.length; i++) memory[i] = 0;
        for (int i = 0; i < scratchpad.length; i++) scratchpad[i] = 0;
        gromAddress = 0;
        gromPrefetch = 0;
        gromAddressHigh = false;
        gromWriteEnabled = false;
        cartridgeBank = 0;
    }

    public void loadConsoleROM(byte[] data) {
        if (data == null) return;
        int length = Math.min(data.length, consoleRom.length);
        System.arraycopy(data, 0, consoleRom, 0, length);
        consoleRomLoaded = length != 0;
    }

    public void loadGROM(byte[] data) {
        if (data == null) return;
        int length = Math.min(data.length, 0x6000);
        System.arraycopy(data, 0, grom, 0, length);
        gromAddress = 0;
        gromPrefetch = 0;
        gromAddressHigh = false;
    }

    public void loadCartridge(byte[] data) {
        loadCartridge(data, false);
    }

    public void loadCartridge(byte[] data, boolean inverted) {
        cartridgeInverted = inverted;
        if (data != null && data.length > 0x200000)
            throw new IllegalArgumentException("Cartridge exceeds 2 MiB");
        cartridge = data == null ? new byte[0] : data.clone();
        cartridgeLoaded = cartridge.length != 0;
        cartridgeBank = 0;
    }

    public void loadCartridgeGROM(byte[] data) {
        if (data != null && data.length > 0xa000)
            throw new IllegalArgumentException("Cartridge GROM exceeds 40 KiB");
        java.util.Arrays.fill(grom, 0x6000, grom.length, (byte) 0);
        if (data != null) System.arraycopy(data, 0, grom, 0x6000, data.length);
    }

    public void loadDsr(byte[] data) {
        if (data == null) return;
        System.arraycopy(data, 0, dsr, 0, Math.min(data.length, dsr.length));
    }

    public boolean isConsoleRomLoaded() {
        return consoleRomLoaded;
    }

    public int getGromAddress() {
        return gromAddress;
    }

    public byte[] getGrom() {
        return grom;
    }

    public byte[] getConsoleRom() {
        return consoleRom;
    }

    public void loadConsoleROM(Path path) throws IOException {
        loadConsoleROM(Files.readAllBytes(path));
    }

    public void loadGROM(Path path) throws IOException {
        loadGROM(Files.readAllBytes(path));
    }

    public void loadROM(InputStream stream) throws IOException {
        byte[] data = readAll(stream);
        loadConsoleROM(data);
    }

    private static byte[] readAll(InputStream stream) throws IOException {
        byte[] result = new byte[8192];
        int size = 0;
        while (true) {
            if (size == result.length) {
                byte[] larger = new byte[result.length * 2];
                System.arraycopy(result, 0, larger, 0, result.length);
                result = larger;
            }
            int count = stream.read(result, size, result.length - size);
            if (count < 0) break;
            if (count == 0) continue;
            size += count;
        }
        byte[] exact = new byte[size];
        System.arraycopy(result, 0, exact, 0, size);
        return exact;
    }

    private int incrementGromAddress(int address) {
        int bank = address & 0xe000;
        return bank | ((address + 1) & 0x1fff);
    }

    private int gromValue(int address) {
        return address >= 0 && address < grom.length ? grom[address] & 0xff : 0;
    }

    private int readGrom(int port) {
        if ((port & 2) != 0) {
            // Reading the address port exposes the high byte and also
            // performs the latch's destructive low-byte duplication.
            int result = (gromAddress >>> 8) & 0xff;
            gromAddress = ((gromAddress & 0xff) << 8) | (gromAddress & 0xff);
            gromAddressHigh = false;
            return result;
        }
        // TI GROMs return a prefetched byte, then prepare the next one.
        int result = gromPrefetch & 0xff;
        gromPrefetch = gromValue(gromAddress);
        gromAddress = incrementGromAddress(gromAddress);
        gromAddressHigh = false;
        return result;
    }

    private void writeGrom(int port, int value) {
        if ((port & 2) != 0) {
            // The first write supplies the high byte; the second completes
            // the address and starts the GROM data prefetch.
            gromAddress = ((gromAddress << 8) | (value & 0xff)) & 0xffff;
            if (!gromAddressHigh) {
                gromAddressHigh = true;
            } else {
                gromAddressHigh = false;
                gromPrefetch = gromValue(gromAddress);
                gromAddress = incrementGromAddress(gromAddress);
            }
        } else if (gromWriteEnabled) {
            int actual = (gromAddress & 0xe000) | ((gromAddress - 1) & 0x1fff);
            if (actual >= 0 && actual < grom.length) grom[actual] = (byte) value;
            gromPrefetch = gromValue(gromAddress);
            gromAddress = incrementGromAddress(gromAddress);
            gromAddressHigh = false;
        }
    }

    @Override
    public int readByte(int address) {
        int a = address & 0xffff;
        if (a < 0x2000) return consoleRom[a] & 0xff;
        if (a >= 0x4000 && a < 0x6000) return floppy == null ? 0 : floppy.read(a);
        if (a >= 0x6000 && a < 0x8000) {
            int offset = cartridgeBank * 0x2000 + a - 0x6000;
            return cartridgeLoaded && offset < cartridge.length ? cartridge[offset] & 255 : 0;
        }
        if (a >= 0x8000 && a < 0x8400) return scratchpad[a & 0xff] & 0xff;
        if (a >= 0x8400 && a < 0x8800) return 0;
        if (a >= 0x9000 && a < 0x9400) return (a & 1) == 0 && speech != null ? speech.read() : 0;
        if (a >= 0x9400 && a < 0x9800) return 0;
        if (a >= 0x8800 && a < 0x8c00) {
            if ((a & 1) != 0 || vdp == null) return 0;
            return (a & 2) == 0 ? vdp.readData() : vdp.readStatus();
        }
        if (a >= 0x8c00 && a < 0x9000) return 0;
        if (a >= 0x9800 && a < 0x9c00) {
            // GROM ports are word-bus devices and do not drive the odd
            // byte lane. A1 selects data or address; the remaining bits are
            // mirrors of the two port registers.
            if ((a & 1) != 0) return 0;
            return readGrom(a);
        }
        return memory[a] & 0xff;
    }

    @Override
    public int writeByte(int address, int value) {
        int a = address & 0xffff;
        int v = value & 0xff;
        if (a < 0x2000) return v;
        if (a >= 0x4000 && a < 0x6000) {
            if (floppy != null) floppy.write(a, v);
            return v;
        }
        if (a >= 0x6000 && a < 0x8000) {
            if (cartridge.length > 0x2000) {
                int count = (cartridge.length + 0x1fff) / 0x2000;
                cartridgeBank = ((a >>> 1) & 255) % count;
                if (cartridgeInverted) cartridgeBank = count - 1 - cartridgeBank;
            }
            return v;
        }
        if (a >= 0x8000 && a < 0x8400) {
            scratchpad[a & 0xff] = (byte) v;
            return v;
        }
        if (a >= 0x8400 && a < 0x8800) {
            if (a < 0x8600 && (a & 1) == 0 && sound != null) sound.write(v);
            return v;
        }
        if (a >= 0x9000 && a < 0x9800) {
            if (a >= 0x9400 && (a & 1) == 0 && speech != null) {
                while (!speech.isReady() && waitClock != null) waitClock.run();
                speech.write(v);
            }
            return v;
        }
        if (a >= 0x8800 && a < 0x8c00) return v;
        if (a >= 0x9800 && a < 0x9c00) return v;
        if (a >= 0x8c00 && a < 0x9000) {
            if ((a & 1) == 0 && vdp != null) {
                if ((a & 2) == 0) vdp.writeData(v);
                else vdp.writeAddress(v);
            }
            return v;
        }
        if (a >= 0x9c00 && a < 0xa000) {
            if ((a & 1) == 0) writeGrom(a, v);
            return v;
        }
        memory[a] = (byte) v;
        return v;
    }
}
