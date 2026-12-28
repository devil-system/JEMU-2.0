/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Word-addressed Intellivision memory and peripheral bus.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.intellivision;

import java.util.Arrays;
import jemu.core.device.memory.Memory;

/** Word-addressed Intellivision memory and peripheral bus. */
public final class IntellivisionMemory extends Memory {
    private final int[] exec = new int[0x1000];
    private final byte[] scratch = new byte[0xf0];
    private final int[] systemRam = new int[0x160];
    private final int[] cartridge = new int[0x10000];
    private final boolean[] cartridgeMapped = new boolean[0x10000];
    private final int[] wsmlbF000 = new int[0x2000];
    private final int[] ecsRom = new int[0x3000];
    private final byte[] ecsRam = new byte[0x800];
    private final int[] ecsBank = new int[16];

    private final IntellivisionSTIC stic;
    private final IntellivisionPSG psg;
    private final IntellivisionPSG ecsPsg = new IntellivisionPSG();
    private final Intellivoice voice = new Intellivoice();
    private boolean ecsEnabled;
    private boolean wsmlbMapper;

    public IntellivisionMemory(IntellivisionSTIC stic, IntellivisionPSG psg) {
        super("Intellivision 16-bit Memory", 0x10000);
        this.stic = stic;
        this.psg = psg;
        Arrays.fill(exec, 0x03ff);
        Arrays.fill(cartridge, 0xffff);
        Arrays.fill(ecsRom, 0xffff);
    }

    public void setExec(byte[] data) {
        Arrays.fill(exec, 0x03ff);
        if (data == null) return;
        int words = Math.min(exec.length, data.length / 2);
        for (int i = 0; i < words; i++) {
            exec[i] = (((data[i * 2] & 0xff) << 8) | (data[i * 2 + 1] & 0xff)) & 0x03ff;
        }
    }

    public int[] getSystemRam() {
        return systemRam;
    }

    public IntellivisionPSG getEcsPsg() {
        return ecsPsg;
    }

    public Intellivoice getVoice() {
        return voice;
    }

    public boolean isEcsEnabled() {
        return ecsEnabled;
    }

    /** Loads the three 4K-word ECS ROM pages: $2000, $7000 and $E000. */
    public boolean setEcsRom(byte[] data) {
        Arrays.fill(ecsRom, 0xffff);
        if (data == null || data.length != 0x6000) return false;
        for (int i = 0; i < ecsRom.length; i++)
            ecsRom[i] = ((data[i * 2] & 0xff) << 8) | (data[i * 2 + 1] & 0xff);
        return true;
    }

    public void setEcsEnabled(boolean value) {
        ecsEnabled = value;
    }

    @Override
    public void reset() {
        Arrays.fill(scratch, (byte) 0);
        Arrays.fill(systemRam, 0);
        Arrays.fill(ecsRam, (byte) 0);
        Arrays.fill(ecsBank, 0);
        ecsBank[2] = 1;
        ecsBank[7] = 0;
        ecsBank[14] = 1;
        ecsPsg.reset();
        voice.reset();
    }

    public void clearCartridge() {
        Arrays.fill(cartridge, 0xffff);
        Arrays.fill(cartridgeMapped, false);
        Arrays.fill(wsmlbF000, 0xffff);
        wsmlbMapper = false;
    }

    /** Loads jzIntv/Intellicart .ROM data (A8 header). */
    public boolean loadIntellicart(byte[] data) {
        if (data == null || data.length < 3 || (data[0] & 0xff) != 0xa8) return false;
        int segments = data[1] & 0xff;
        if ((data[2] & 0xff) != (segments ^ 0xff)) return false;
        clearCartridge();
        int p = 3;
        for (int segment = 0; segment < segments; segment++) {
            if (p + 2 > data.length) return false;
            int start = (data[p++] & 0xff) << 8;
            int end = ((data[p++] & 0xff) << 8) | 0xff;
            int words = end - start + 1;
            if (p + words * 2 + 2 > data.length) return false;
            for (int address = start; address <= end; address++) {
                // Cartridge images store each 16-bit word most-significant byte first.
                int high = data[p++] & 0xff;
                int low = data[p++] & 0xff;
                cartridge[address] = (high << 8) | low;
                cartridgeMapped[address] = true;
            }
            p += 2; // segment CRC16
        }
        return true;
    }

    /**
     * Conventional raw .BIN/.INT mapping: big-endian words starting at $5000 (or $4800 for Imagic
     * direct-boot).
     */
    public void loadRawCartridge(byte[] data) {
        clearCartridge();
        if (data == null || data.length < 2) return;

        // Imagic / direct-entry games start with word $0001 and map at $4800 (e.g. Beauty and the
        // Beast, Demon Attack)
        int firstWord = ((data[0] & 0xff) << 8) | (data[1] & 0xff);
        if (firstWord == 0x0001) {
            mapRawChunk(data, 0, data.length, 0x4800);
            return;
        }

        // World Series Major League Baseball (48KB / 24K words): two 4K-word pages at
        // $F000 after its $5000 and $D000 chunks, switched via $FA50/$FA51 written to $FFFF.
        if (data.length == 0xc000) {
            mapRawChunk(data, 0, 0x4000, 0x5000);
            mapRawChunk(data, 0x4000, 0x4000, 0xd000);
            wsmlbMapper = true;
            for (int i = 0; i < wsmlbF000.length; i++) {
                int p = 0x8000 + i * 2;
                wsmlbF000[i] = ((data[p] & 0xff) << 8) | (data[p + 1] & 0xff);
            }
            return;
        }

        int firstBytes = Math.min(data.length, 0x4000);
        mapRawChunk(data, 0, firstBytes, 0x5000);
        if (data.length > firstBytes) {
            // Check if cartridge header references $9000 range (e.g. Commando, Diner, Super Pro
            // Football)
            boolean uses9000 = false;
            if (data.length >= 20) {
                int bgHigh = data[15] & 0xff;
                int gramHigh = data[19] & 0xff;
                if ((bgHigh & 0xf0) == 0x90 || (gramHigh & 0xf0) == 0x90) {
                    uses9000 = true;
                }
            }

            int chunk2Addr = uses9000 ? 0x9000 : 0xd000;
            int chunk3Addr = uses9000 ? 0xd000 : 0xf000;

            int secondBytes = Math.min(data.length - firstBytes, uses9000 ? 0x4000 : 0x2000);
            mapRawChunk(data, firstBytes, secondBytes, chunk2Addr);
            if (data.length > firstBytes + secondBytes) {
                int thirdBytes = Math.min(data.length - firstBytes - secondBytes, 0x2000);
                mapRawChunk(data, firstBytes + secondBytes, thirdBytes, chunk3Addr);
            }
        }
    }

    /** Loads a raw BIN cartridge using an explicit .CFG mapping description if provided. */
    public boolean loadCartridgeWithConfig(byte[] data, String cfgText) {
        if (cfgText == null || cfgText.trim().isEmpty()) {
            loadRawCartridge(data);
            return false;
        }
        try {
            clearCartridge();
            String currentSection = "";
            for (String rawLine : cfgText.split("\\r?\\n")) {
                String line = rawLine.trim();
                if (line.isEmpty() || line.startsWith(";") || line.startsWith("#")) continue;
                if (line.startsWith("[") && line.endsWith("]")) {
                    currentSection =
                            line.substring(1, line.length() - 1)
                                    .trim()
                                    .toLowerCase(java.util.Locale.ROOT);
                    continue;
                }
                if ("mapping".equals(currentSection)) {
                    // Format: $0000 - $1FFF = $5000 (values in 16-bit words)
                    String[] parts = line.split("=");
                    if (parts.length == 2) {
                        String range = parts[0].trim();
                        String destStr = parts[1].trim().replace("$", "");
                        int dest = Integer.parseInt(destStr, 16);
                        String[] rangeParts = range.split("-");
                        if (rangeParts.length == 2) {
                            int startWord =
                                    Integer.parseInt(rangeParts[0].trim().replace("$", ""), 16);
                            int endWord =
                                    Integer.parseInt(rangeParts[1].trim().replace("$", ""), 16);
                            int wordCount = endWord - startWord + 1;
                            int byteOffset = startWord * 2;
                            int byteLength = wordCount * 2;
                            if (byteOffset < data.length) {
                                int actualBytes = Math.min(byteLength, data.length - byteOffset);
                                mapRawChunk(data, byteOffset, actualBytes, dest);
                            }
                        }
                    }
                } else if ("vars".equals(currentSection)) {
                    String[] parts = line.split("=");
                    if (parts.length == 2) {
                        String key = parts[0].trim().toLowerCase(java.util.Locale.ROOT);
                        String val = parts[1].trim();
                        if ("voice".equals(key)) {
                            voice.setEnabled("1".equals(val) || "true".equalsIgnoreCase(val));
                        } else if ("ecs".equals(key)) {
                            ecsEnabled = "1".equals(val) || "true".equalsIgnoreCase(val);
                        }
                    }
                }
            }
            return true;
        } catch (Exception e) {
            loadRawCartridge(data);
            return false;
        }
    }

    public void mapRawChunk(byte[] data, int byteOffset, int byteLength, int address) {
        int words = Math.min(byteLength / 2, 0x10000 - address);
        for (int i = 0; i < words; i++) {
            int p = byteOffset + i * 2;
            cartridge[address + i] = ((data[p] & 0xff) << 8) | (data[p + 1] & 0xff);
            cartridgeMapped[address + i] = true;
        }
    }

    @Override
    public int readByte(int address) {
        address &= 0xffff;
        if (address <= 0x003f) return stic.readRegister(address);
        if (address >= 0x0080 && address <= 0x0081 && voice.isEnabled())
            return voice.read(address - 0x0080);
        if (address >= 0x00e0 && address <= 0x00e3 && ecsEnabled)
            return (address == 0x00e0) ? 0xff02 : 0xffff;
        if (address >= 0x00f0 && address <= 0x00ff && ecsEnabled)
            return 0xff00 | ecsPsg.read(address - 0x00f0);
        if (address >= 0x0100 && address <= 0x01ef) return scratch[address - 0x0100] & 0xff;
        if (address >= 0x01f0 && address <= 0x01ff) return psg.read(address - 0x01f0);
        if (address >= 0x0200 && address <= 0x035f) return systemRam[address - 0x0200];
        if (address >= 0x1000 && address <= 0x1fff) return exec[address - 0x1000];
        if (address >= 0x3000 && address <= 0x37ff) return 0xff00 | stic.readGrom(address - 0x3000);
        if (address >= 0x3800 && address <= 0x3bff) return stic.readGram(address & 0x01ff);
        if (ecsEnabled) {
            if (address >= 0x2000 && address <= 0x2fff)
                return (ecsBank[2] == 1)
                        ? ecsRom[address - 0x2000]
                        : (cartridgeMapped[address] ? cartridge[address] : 0xffff);
            if (address >= 0x4000 && address <= 0x47ff) return ecsRam[address - 0x4000] & 0xff;
            if (address >= 0x7000 && address <= 0x7fff)
                return (ecsBank[7] == 0)
                        ? ecsRom[0x1000 + address - 0x7000]
                        : (cartridgeMapped[address] ? cartridge[address] : 0xffff);
            if (address >= 0xe000 && address <= 0xefff)
                return (ecsBank[14] == 1)
                        ? ecsRom[0x2000 + address - 0xe000]
                        : (cartridgeMapped[address] ? cartridge[address] : 0xffff);
        }
        if (wsmlbMapper && address >= 0xf000)
            return wsmlbF000[((ecsBank[15] & 1) << 12) | (address - 0xf000)];
        if (cartridgeMapped[address]) return cartridge[address];
        return 0xffff;
    }

    @Override
    public int writeByte(int address, int value) {
        address &= 0xffff;
        value &= 0xffff;
        if (address <= 0x003f) stic.writeRegister(address, value);
        else if (address >= 0x0080 && address <= 0x0081 && voice.isEnabled())
            voice.write(address - 0x0080, value);
        else if (address >= 0x00f0 && address <= 0x00ff && ecsEnabled)
            ecsPsg.write(address - 0x00f0, value);
        else if (address >= 0x0100 && address <= 0x01ef) scratch[address - 0x0100] = (byte) value;
        else if (address >= 0x01f0 && address <= 0x01ff) psg.write(address - 0x01f0, value);
        else if (address >= 0x0200 && address <= 0x035f) systemRam[address - 0x0200] = value;
        else if (address >= 0x3800 && address <= 0x3bff) stic.writeGram(address & 0x01ff, value);
        else if (ecsEnabled && address >= 0x4000 && address <= 0x47ff)
            ecsRam[address - 0x4000] = (byte) value;
        else if (ecsEnabled && (address & 0x0fff) == 0x0fff) {
            int page = address >>> 12;
            if ((value & 0xfff0) == ((page << 12) | 0x0a50)) {
                ecsBank[page] = value & 0x0f;
            }
        }
        return value;
    }
}
