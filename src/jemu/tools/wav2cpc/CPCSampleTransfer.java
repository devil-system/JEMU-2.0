/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Assemble the original sample player and inject its data into CPC4MB RAM.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.wav2cpc;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.Arrays;
import jemu.core.device.Computer;
import jemu.system.cpc.*;
import jemu.util.assembler.Z80Assembler;

/** Assemble the original sample player and inject its data into CPC4MB RAM. */
public final class CPCSampleTransfer {
    public static final int ENTRY = 0x8000, MAX_SAMPLE = 4 * 1024 * 1024;
    public static final String COMMAND = "MEMORY &7FFF\nCALL &8000\n";

    public static boolean supports(Computer c) {
        return c instanceof CPC || c instanceof CPCPlus && !((CPCPlus) c).isGX4000();
    }

    public static Z80Assembler.Result assemblePlayer() throws IOException {
        try (InputStream in =
                CPCSampleTransfer.class.getResourceAsStream("player/CPCSamplePlayer.asm")) {
            if (in == null) throw new IOException("Bundled CPC sample player source is missing");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) != -1) bytes.write(buffer, 0, n);
            String source = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            // The exclusive upper bound for bank 1 + 256 blocks is 257.
            source =
                    source.replace(
                            "push\t\thl\r\n\t\tld\t\thl,256 ; Get the Maximum Bank Count",
                            "push\t\thl\r\n\t\tld\t\thl,257 ; Exclusive end bank");
            source =
                    source.replace(
                            "push\t\thl\n\t\tld\t\thl,256 ; Get the Maximum Bank Count",
                            "push\t\thl\n\t\tld\t\thl,257 ; Exclusive end bank");
            return Z80Assembler.assembleText(Paths.get("CPCSamplePlayer.asm"), source);
        }
    }

    public static Z80Assembler.Result assemble(int length, boolean mono, int rate)
            throws IOException {
        if (length <= 0 || length > MAX_SAMPLE)
            throw new IllegalArgumentException("Sample must fit in 4 MB (1..4194304 bytes).");
        if (rate < 0 || rate > 7 || rate == 7 && !mono)
            throw new IllegalArgumentException("Invalid sample frequency");
        String original;
        try (InputStream in =
                CPCSampleTransfer.class.getResourceAsStream("player/CPCSamplePlayer.asm")) {
            if (in == null) throw new IOException("Bundled CPC sample player source is missing");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) bytes.write(buf, 0, n);
            original = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        }
        int banks = (length + 16383) / 16384;
        String[] frequencies = {"14", "12", "11", "8", "6", "5_5", "4"};
        int[] monoRates = {14, 12, 11, 8, 6, 5, 4, 16};
        String wrapper =
                "\norg #8000\nrun #8000\n"
                        + "sample_entry:\npush af\npush bc\npush de\npush hl\npush ix\npush iy\n"
                        + "call init_table\nld a,#1f\nld (borderay+2),a\nld (borderstereo+2),a\nld (borderstereo2+2),a\n";
        if (!mono) {
            wrapper +=
                    "call player_"
                            + frequencies[rate]
                            + "khz\ncall psgini\nld hl,#7fc4\nld ix,"
                            + banks
                            + "\ncall psg2ch\n";
        } else {
            wrapper +=
                    "ld a,"
                            + monoRates[rate]
                            + "\ncall set_speed2\ncall setcenter\n"
                            + "ld hl,player_4mb_banks+2\nld (sample_bank_ptr),hl\nld hl,"
                            + banks
                            + "\nld (sample_remaining),hl\n"
                            + "sample_mono_loop:\nld hl,(sample_bank_ptr)\nld c,(hl)\ninc hl\nld b,(hl)\ninc hl\nld (sample_bank_ptr),hl\nout (c),c\n"
                            + "ld ix,sample_mono_args\nld a,2\ncall playmono\n"
                            + "ld a,(mono_abort)\nor a\njr nz,sample_done\nld a,66\ncall #bb1e\njr nz,sample_done\n"
                            + "ld hl,(sample_remaining)\ndec hl\nld (sample_remaining),hl\nld a,h\nor l\njr nz,sample_mono_loop\n";
        }
        wrapper +=
                "sample_done:\ndi\nld bc,#7fc0\nout (c),c\ncall psgini\n"
                        + "pop iy\npop ix\npop hl\npop de\npop bc\npop af\nei\nret\n"
                        + "sample_bank_ptr: dw 0\nsample_remaining: dw 0\nsample_mono_args: dw #4000,#4000\n";
        return Z80Assembler.assembleText(Paths.get("CPCSamplePlayer.asm"), original + wrapper);
    }
    /** The target is stopped by the UI before this operation. No CPU-PC shortcut is used. */
    public static void load(Computer target, byte[] sample, Z80Assembler.Result compiled) {
        if (!supports(target))
            throw new IllegalArgumentException("Select a CPC or CPC Plus running BASIC.");
        if (sample == null || sample.length == 0 || sample.length > MAX_SAMPLE)
            throw new IllegalArgumentException("Sample does not fit in 4 MB.");
        CPCMemory classic = target instanceof CPC ? (CPCMemory) target.getMemory() : null;
        CPCPlusMemory plus = target instanceof CPCPlus ? ((CPCPlus) target).getMemory() : null;
        if (classic != null) {
            if (classic.getRAMSizeKB() != 4160) ((CPC) target).setRAMType(CPCMemory.TYPE_4M);
            classic.setRAMBank(0xc0);
        } else {
            if (plus.getRAMSizeKB() != 4160) plus.setRAMType(CPCPlusMemory.TYPE_4M);
            plus.setRAMBank(0xc0);
        }
        // Expansion banks 1..256 in the player's table, leaving all base RAM for BASIC/code.
        int count = (sample.length + 16383) / 16384;
        for (int bank = 0; bank < count; bank++) {
            byte[] payload = new byte[16384];
            Arrays.fill(payload, (byte) 0xff);
            System.arraycopy(
                    sample,
                    bank * 16384,
                    payload,
                    0,
                    Math.min(16384, sample.length - bank * 16384));
            // FF is the legacy player's end marker, including reimported data.
            int used = Math.min(16384, sample.length - bank * 16384);
            for (int i = 0; i < used; i++) if (payload[i] == (byte) 0xff) payload[i] = (byte) 0xfe;
            if (classic != null)
                classic.writePhysicalRAM(1 + bank / 4, (bank % 4) * 16384, payload);
            else plus.writePhysicalRAM(1 + bank / 4, (bank % 4) * 16384, payload);
        }
        for (Z80Assembler.Segment segment : compiled.segments) {
            if (segment.origin < ENTRY || segment.origin + segment.bytes.length > 0xa600)
                throw new IllegalArgumentException(
                        "Sample player overlaps BASIC firmware workspace");
            if (classic != null) classic.writePhysicalRAM(0, segment.origin, segment.bytes);
            else plus.writePhysicalRAM(0, segment.origin, segment.bytes);
        }
    }

    public static void autotype(Computer target) {
        if (target instanceof CPC) ((CPC) target).autoType(COMMAND);
        else if (target instanceof CPCPlus) ((CPCPlus) target).autoType(COMMAND);
        else throw new IllegalArgumentException("Select a CPC running BASIC");
    }
}
