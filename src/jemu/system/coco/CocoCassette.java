/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Loader for TRS-80 Color Computer cassette images (.cas).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.coco;

/**
 * Loader for TRS-80 Color Computer cassette images (.cas).
 *
 * <p>Colour Computer BASIC / Disk BASIC writes cassettes using a standard block format. A file
 * consists of:
 *
 * <pre>
 *   [lead-in]  [block]*  [EOF block]
 * </pre>
 *
 * where each block is:
 *
 * <pre>
 *   ... 0x55 tone bytes ...
 *   0x3C                 (block marker / sync byte)
 *   block_type           (0x00 = header, 0x01 = data, 0xFF = EOF)
 *   length               (0..255 bytes; 0 is allowed for EOF)
 *   data[length]
 *   checksum             (so that type + length + sum(data) + checksum ≡ 0xFF mod 256)
 * </pre>
 *
 * <p>A header block (type 0x00) contains 15 bytes of meta-data:
 *
 * <pre>
 *   +0..+7   filename (padded with spaces, sometimes 0x00 / 0xA0)
 *   +8       file type   : 0 = BASIC, 1 = data, 2 = machine-code
 *   +9       ASCII flag  : 0 = binary, 0xFF = ASCII
 *   +10      gap flag    : 0 = continuous, 0xFF = gaps
 *   +11..+12 execution address (big-endian)
 *   +13..+14 load address      (big-endian)
 * </pre>
 *
 * <p>Data blocks (type 0x01) follow the header, placed sequentially starting at the load address
 * from the header. After the last data block an EOF block (type 0xFF, length 0) marks the end of
 * the file.
 *
 * <p>The raw bytes between blocks (the 600/1200 baud "transition" bytes that a real tape produces
 * between the checksum and the next 0x55 lead-in) are ignored while scanning forward.
 */
public class CocoCassette {

    public static class CassetteInfo {
        public String fileName;
        public int fileType;
        public int loadAddr = -1;
        public int execAddr = -1;
        public int blocksLoaded;
        public int bytesLoaded;
    }

    /**
     * Load a .cas cassette image into the emulated CoCo memory.
     *
     * <p>Returns info about what was loaded. Throws if no valid blocks can be found. The CPU
     * registers (S, PC) are initialised so the loaded machine-code program executes directly.
     */
    public static CassetteInfo load(Coco coco, String name) throws Exception {
        byte[] data = coco.getFile(name);
        return load(coco, name, data);
    }

    public static CassetteInfo load(Coco coco, String name, byte[] data) throws Exception {
        if (data == null || data.length < 16) {
            throw new Exception("Invalid cassette file: " + name);
        }

        CassetteInfo info = new CassetteInfo();

        // Boot BASIC to its OK prompt first so all zero-page variables
        // (stack top $0074, device vectors, DP, CC) are initialized the way
        // loaded programs expect them.  On a real CoCo the user types
        // CLOADM/CLOAD at the OK prompt — this replicates that state.
        coco.getMemory().prepareBasicLoad();
        coco.reset();
        coco.bootBASIC();

        // CoCo 3 needs the all-RAM bit so writes >= $8000 land in RAM.
        // CoCo 1/2: set SAM to 32K map (TY1=1) so writes above $0FFF are not
        // dropped.  The M-bit stays 0 so ROM stays mapped and programs can
        // still call BASIC routines.
        if (coco.model == CocoMemory.MODEL_3) {
            coco.getMemory().sam = 0x8000;
        } else {
            // Preserve the VDG mode/display base selected by BASIC.  A plain
            // $4000 assignment would move video RAM from $0400 to $0000.
            coco.getMemory().sam = (coco.getMemory().sam & 0x1FFF) | 0x4000;
        }

        int pos = 0;
        int loadAddr = -1;
        int execAddr = -1;
        int writeAddr = -1;
        int blocks = 0;
        int bytes = 0;
        String fileName = null;
        int fileType = -1;
        boolean gotHeader = false;
        boolean gotEof = false;

        while (pos < data.length) {
            // skip any lead-in 0x55 bytes as well as garbage between blocks
            // (transition bytes, parity bits, residual tone, etc.)
            int start = findBlockStart(data, pos);
            if (start < 0) break;
            pos = start;

            // marker byte 0x3C already identified by findBlockStart
            pos++; // eat 0x3C
            if (pos + 2 >= data.length) break;
            int btype = data[pos] & 0xFF;
            int blen = data[pos + 1] & 0xFF;
            pos += 2;
            if (pos + blen + 1 > data.length) break;
            byte[] bdata = new byte[blen];
            System.arraycopy(data, pos, bdata, 0, blen);
            int cksum = data[pos + blen] & 0xFF;
            pos += blen + 1;

            // Checksum = low byte of (btype + blen + sum(data))
            int s = btype + blen;
            for (int i = 0; i < blen; i++) s += bdata[i] & 0xFF;
            boolean cksumOk = (s & 0xFF) == cksum;
            if (!cksumOk) {
                pos = start + 1;
                continue;
            }

            if (btype == 0x00 && blen >= 15) {
                // ---- header block ----
                fileName = "";
                for (int i = 0; i < 8; i++) {
                    int ch = bdata[i] & 0xFF;
                    if (ch == 0x00 || ch == 0xA0 || ch == 0xFF) break;
                    fileName += (char) ch;
                }
                fileName = fileName.trim();
                fileType = bdata[8] & 0xFF;
                int asciiF = bdata[9] & 0xFF;
                int gapF = bdata[10] & 0xFF;
                execAddr = ((bdata[11] & 0xFF) << 8) | (bdata[12] & 0xFF);
                int hdrLoad = ((bdata[13] & 0xFF) << 8) | (bdata[14] & 0xFF);

                // Where to actually load: CLOAD for BASIC programs (type 0/1)
                // ignores the header load address and always puts the program
                // at TXTTAB (BASIC's start-of-program pointer at $0019/1A).
                // CLOADM for machine-language (type 2) uses the header's load
                // address, as does an explicit raw load.
                if (fileType == 0 || fileType == 1) {
                    loadAddr =
                            ((coco.getMemory().readByte(0x19) & 0xFF) << 8)
                                    | (coco.getMemory().readByte(0x1A) & 0xFF);
                } else {
                    loadAddr = (hdrLoad != 0) ? hdrLoad : 0x0E00;
                }
                writeAddr = loadAddr;
                gotHeader = true;
                blocks++;
                System.out.println(
                        "CoCo CAS header: '"
                                + fileName
                                + "' type="
                                + fileType
                                + " asc="
                                + (asciiF == 0xFF ? "yes" : "no")
                                + " hdrLoad=$"
                                + Integer.toHexString(hdrLoad)
                                + " effective=$"
                                + Integer.toHexString(loadAddr)
                                + " exec=$"
                                + Integer.toHexString(execAddr)
                                + " cksum="
                                + (cksumOk ? "ok" : "bad"));
            } else if (btype == 0x01) {
                // ---- data block ----
                if (writeAddr < 0) {
                    // no header seen yet, skip orphan data
                    continue;
                }
                for (int i = 0; i < blen; i++) {
                    if (writeAddr + i < 0x10000) {
                        coco.getMemory().writeByte(writeAddr + i, bdata[i] & 0xFF);
                    }
                }
                writeAddr += blen;
                bytes += blen;
                blocks++;
            } else if (btype == 0xFF) {
                // ---- EOF block ----
                gotEof = true;
                blocks++;
                break;
            } else {
                // unknown block type - skip
                System.out.println(
                        "CoCo CAS: unknown block type $"
                                + Integer.toHexString(btype)
                                + " len="
                                + blen);
            }
        }

        if (!gotHeader || blocks == 0)
            throw new Exception("No checksum-valid CoCo cassette header found");

        info.fileName = fileName;
        info.fileType = fileType;
        info.loadAddr = loadAddr;
        info.execAddr = execAddr != -1 ? execAddr : loadAddr;
        info.blocksLoaded = blocks;
        info.bytesLoaded = bytes;

        // Prepare CPU state for direct execution.
        if (fileType == 2 && execAddr > 0) {
            // ---- Machine-language program (CLOADM / EXEC) ----
            coco.getCpu().setS(0x7FFF);
            coco.getCpu().setPC(execAddr);
        } else if (fileType == 0 || fileType == 1) {
            // ---- BASIC program (CLOAD) ----
            // Patch TXTTAB/VARTAB so BASIC knows where the program is.  Keep
            // the complete CPU state produced by bootBASIC(): it is already
            // waiting at the real ROM command loop with valid S/X/U/DP/CC.
            // Jumping to a guessed "warm start" entry loses that context.  In
            // Extended Color BASIC 1.1, $8B19 is actually in the middle of the
            // token interpreter and causes random SAM/VDG writes and a screen
            // full of semi-graphics characters.
            int end = (loadAddr >= 0 ? loadAddr : 0x0E00) + bytes;
            coco.getMemory().writeByte(0x19, loadAddr >> 8);
            coco.getMemory().writeByte(0x1A, loadAddr & 0xFF);
            coco.getMemory().writeByte(0x1B, end >> 8);
            coco.getMemory().writeByte(0x1C, end & 0xFF);
            coco.getMemory().writeByte(0x1E, end >> 8);
            coco.getMemory().writeByte(0x1F, end & 0xFF);
            coco.getMemory().writeByte(end - 1, 0x00); // final zero terminator
        }

        System.out.println(
                "CoCo cassette loaded: '"
                        + fileName
                        + "' "
                        + blocks
                        + " block(s), "
                        + bytes
                        + " bytes, load=$"
                        + Integer.toHexString(loadAddr)
                        + " exec=$"
                        + Integer.toHexString(info.execAddr));
        return info;
    }

    /**
     * Locate the start of the next tape block (a 0x3C sync marker that is preceded by a run of 0x55
     * tone bytes). To be tolerant of dumps made with different tools we accept any 0x3C that is
     * followed by a plausible type/length pair.
     */
    protected static int findBlockStart(byte[] data, int from) {
        for (int i = from; i < data.length - 3; i++) {
            int marker = data[i] & 0xFF;
            if (marker != 0x3C) continue;
            int btype = data[i + 1] & 0xFF;
            int blen = data[i + 2] & 0xFF;
            if (btype > 2 && btype != 0xFF) continue;
            if (i + 3 + blen + 1 > data.length) continue;
            return i;
        }
        return -1;
    }
}
