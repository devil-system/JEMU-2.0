/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      SSA-1 and DK'Tronics SP0256-AL2 expansion interfaces.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import java.io.*;
import jemu.core.device.sound.SP0256;
import jemu.util.RomFiles;

/** SSA-1 and DK'Tronics SP0256-AL2 expansion interfaces. */
public final class CPCSpeech {
    public enum Mode {
        NONE,
        SSA1,
        DKTRONICS
    }

    private static final int SAMPLE_RATE = 44100;
    private Mode mode = Mode.NONE;
    private SP0256 chip;
    private int sampleClock, sample;
    private int volume = 100;
    // Listening calibration, separate from the documented oscillator settings.
    private int ratePercent = 100;

    public Mode getMode() {
        return mode;
    }

    public boolean isEnabled() {
        return mode != Mode.NONE;
    }

    public boolean isStandby() {
        return chip == null || chip.isStandby();
    }

    public int getVolume() {
        return volume;
    }

    public int getRatePercent() {
        return ratePercent;
    }

    public void setRatePercent(int value) {
        if (value < 50 || value > 125)
            throw new IllegalArgumentException("Speech rate must be 50..125 percent");
        ratePercent = value;
    }

    public void setVolume(int value) {
        if (value < 0 || value > 200)
            throw new IllegalArgumentException("Speech volume must be 0..200 percent");
        volume = value;
    }

    static byte[] readRom(String filename, int size) throws IOException {
        String[] paths =
                filename.equals("sp0256-al2.bin")
                        ? new String[] {"cpc", "samcoupe", "intellivision"}
                        : new String[] {"cpc"};
        for (String system : paths) {
            try (InputStream in = RomFiles.open("/jemu/system/" + system + "/rom/" + filename)) {
                if (in == null) continue;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
                byte[] data = out.toByteArray();
                if (data.length != size)
                    throw new IOException(filename + " must contain " + size + " bytes");
                return data;
            }
        }
        throw new FileNotFoundException(
                "Copy " + filename + " into system/cpc/rom next to JEMU.jar");
    }

    public void setMode(Mode value) throws IOException {
        if (value == null) throw new IllegalArgumentException("Speech mode");
        if (value == mode) return;
        SP0256 next = null;
        if (value != Mode.NONE) {
            next = new SP0256(SAMPLE_RATE, value == Mode.SSA1 ? 3120000 : 4000000);
            next.loadRom(0x1000, readRom("sp0256-al2.bin", 2048));
        }
        chip = next;
        mode = value;
        reset();
    }

    public boolean handles(int port) {
        if (mode == Mode.SSA1) return (port & 0x0411) == 0;
        return mode == Mode.DKTRONICS && (port & 0xffff) == 0xfbfe;
    }

    public int readPort(int port) {
        if (!handles(port)) return 0xff;
        boolean busy = chip.lrq() == 0;
        if (mode == Mode.DKTRONICS) return 0x7f | (busy ? 0x80 : 0);
        return 0x3f | (busy ? 0x40 : 0) | (chip.isStandby() ? 0x80 : 0);
    }

    public void writePort(int port, int value) {
        if (handles(port)) chip.aldWrite(mode == Mode.DKTRONICS ? value & 63 : value & 255);
    }

    /** One CPC microsecond, independent of host audio throttling and warp. */
    public void cycle() {
        if (chip != null && (sampleClock += SAMPLE_RATE * ratePercent) >= 100000000) {
            sampleClock -= 100000000;
            sample = chip.nextSample();
        }
    }

    public int readSample() {
        // The SP0256 LPC level precedes the expansion's analogue amplifier.
        // Bring quiet LPC phonemes up to the AY listening level. Smooth peak
        // limiting avoids hard clipping on the occasional much louder phoneme.
        // Volume is applied afterwards so the control remains linear.
        long boosted = (long) sample * 24;
        int normalized = (int) (boosted * 32767 / (32767 + Math.abs(boosted)));
        int amplified = normalized * volume / 100;
        return Math.max(-32768, Math.min(32767, amplified));
    }

    public void reset() {
        sampleClock = sample = 0;
        if (chip != null) chip.reset();
    }
}
