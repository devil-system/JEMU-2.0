/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Bank files and the JavaCPC BASIC loader, with the bundled RSX player.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.wav2cpc;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import jemu.util.assembler.Z80Assembler;

/** Bank files and the JavaCPC BASIC loader, with the bundled RSX player. */
public final class CPCSampleExporter {
    private static void word(byte[] b, int at, int value) {
        b[at] = (byte) value;
        b[at + 1] = (byte) (value >>> 8);
    }

    private static byte[] binary(String name, int origin, byte[] data) {
        byte[] output = new byte[128 + data.length];
        Arrays.fill(output, 1, 12, (byte) 32);
        String[] parts = name.split("\\.", 2);
        byte[] base = parts[0].getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(base, 0, output, 1, Math.min(8, base.length));
        if (parts.length > 1) {
            byte[] extension = parts[1].getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(extension, 0, output, 9, Math.min(3, extension.length));
        }
        output[18] = 2;
        word(output, 21, origin);
        output[23] = (byte) 255;
        word(output, 24, data.length);
        word(output, 26, origin);
        word(output, 64, data.length);
        output[66] = (byte) (data.length >>> 16);
        int checksum = 0;
        for (int i = 0; i < 67; i++) checksum += output[i] & 255;
        word(output, 67, checksum);
        System.arraycopy(data, 0, output, 128, data.length);
        return output;
    }

    public static Map<String, byte[]> build(byte[] sample, boolean mono, int rate, double frequency)
            throws IOException {
        if (sample == null || sample.length == 0 || sample.length > CPCSampleTransfer.MAX_SAMPLE)
            throw new IOException("Sample must fit in 4 MB.");
        if (rate < 0 || rate > 7 || rate == 7 && !mono)
            throw new IOException("Invalid sample rate.");
        int banks = (sample.length + 16383) / 16384;
        Map<String, byte[]> files = new LinkedHashMap<String, byte[]>();
        Z80Assembler.Result code = CPCSampleTransfer.assemblePlayer();
        files.put("CODE.BIN", binary("CODE.BIN", code.origin, code.bytes));
        for (int bank = 0; bank < banks; bank++) {
            byte[] payload = new byte[16384];
            Arrays.fill(payload, (byte) 255);
            int used = Math.min(16384, sample.length - bank * 16384);
            System.arraycopy(sample, bank * 16384, payload, 0, used);
            for (int i = 0; i < used; i++) if (payload[i] == (byte) 255) payload[i] = (byte) 254;
            String name = "SAMP" + (bank + 1) + ".BIN";
            files.put(name, binary(name, 0x4000, payload));
        }
        int[] rates = {14, 12, 11, 8, 6, 5, 4, 16};
        String[] commands = {"14", "12", "11", "8", "6", "5.5", "4"};
        int left = (640 - (banks * 2 + 2)) / 2, right = left + banks * 2 + 2;
        double duration = sample.length / frequency;
        String time =
                String.format(
                        Locale.ROOT,
                        "%02d:%02d.%02d",
                        (int) duration / 60,
                        (int) duration % 60,
                        (int) (duration * 100) % 100);
        int minimumDriver = rate == 7 ? 1 : 0;
        String bas =
                (mono
                                ? "5 MODE 1:INPUT\"Driver ("
                                        + (minimumDriver == 0 ? "0=AY, " : "")
                                        + "1=Digiblaster, 2=Amdrum):\",a:IF a<"
                                        + minimumDriver
                                        + " OR a>2 THEN RUN\r\n"
                                : "")
                        + "10 OPENOUT\"D\":MEMORY &3FFF:MODE 1:INK 0,0:BORDER 0:INK 1,26:INK 2,26:INK 3,26\r\n"
                        + "20 LOAD\"CODE.BIN\",&8D00\r\n"
                        + "30 CALL &8D00:"
                        + (mono ? "|SPEED," + rates[rate] : "|FREQ." + commands[rate])
                        + "\r\n"
                        + "40 MOVE "
                        + left
                        + ",198:DRAW "
                        + left
                        + ",202,1:DRAW "
                        + right
                        + ",202:DRAW "
                        + right
                        + ",198:DRAW "
                        + left
                        + ",198\r\n"
                        + "50 LOCATE 9,14:PEN 3:PRINT\"Sample length: "
                        + time
                        + "\"\r\n"
                        + "60 FOR k=1 TO "
                        + banks
                        + "\r\n70 a$=\"SAMP\"+MID$(STR$(k),2)+\".BIN\"\r\n80 |PLAYBANK,k\r\n90 LOAD a$,&4000:PLOT (k*2)+"
                        + left
                        + ",200,2\r\n100 NEXT\r\n"
                        + "105 |PLAYBANK,0\r\n110 "
                        + (mono ? "|DRIVER,a:|PLAYMONO,1," : "|PLAYSAMPLE,1,")
                        + banks
                        + "\r\n";
        files.put("DISC.BAS", bas.getBytes(StandardCharsets.US_ASCII));
        return files;
    }

    public static void write(Path directory, Map<String, byte[]> files, boolean overwrite)
            throws IOException {
        if (!overwrite)
            for (String name : files.keySet())
                if (Files.exists(directory.resolve(name)))
                    throw new IOException(
                            name + " already exists. Choose another folder or enable Overwrite.");
        Files.createDirectories(directory);
        for (Map.Entry<String, byte[]> file : files.entrySet())
            Files.write(directory.resolve(file.getKey()), file.getValue());
    }
}
