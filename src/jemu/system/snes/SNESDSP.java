/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the SNESDSP hardware component for Super Nintendo.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// ============================================================================
//  SNESDSP.java
//
//  Super Nintendo Entertainment System (SNES) - Sony S-DSP Sound Processor
//
//  This class emulates the Sony S-DSP, the digital signal processor used in
//  the SNES Audio Processing Unit (APU). The S-DSP provides 8 voices of
//  BRR-encoded (Bit Rate Reduction) sample playback with per-voice ADSR/GAIN
//  envelope control, hardware Gaussian interpolation, stereo output with
//  independent volume per voice, pitch modulation, white noise generation,
//  and an echo effect with an 8-tap FIR filter.
//
//  Key features emulated:
//    - 8 independent voices with 16-bit BRR sample decoding
//    - ADSR and GAIN envelope modes per voice
//    - Gaussian interpolation for sample output
//    - Pitch modulation between adjacent voices
//    - Pseudo-random noise generator (LFSR)
//    - Stereo echo buffer with configurable delay and FIR filtering
//    - Register interface matching hardware at addresses $00-$7F
//
//  @Author: Devil-system
// ============================================================================

package jemu.system.snes;

public class SNESDSP
        implements jemu.core.device.RegisterBusActivity.Source,
                jemu.core.device.VideoBusActivity.Source {
    private final transient jemu.core.device.VideoBusActivity audioMemoryActivity =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return audioMemoryActivity;
    }

    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    // Parent APU — provides access to the 64 KB Audio RAM (ARAM)
    protected SNESAPU apu;

    // 128 hardware-mapped DSP registers ($00-$7F)
    protected int[] regs = new int[128];

    // The 8 synthesis voices
    protected Voice[] voices = new Voice[8];

    // Global volume and echo parameters
    protected int masterVolL, masterVolR;
    protected int echoVolL, echoVolR;
    protected int echoFeedback;
    protected int echoDelay;
    protected int echoBufferAddr;
    protected int echoEnabled;
    protected int noiseEnabled;
    protected int pitchModEnabled;
    protected int endxFlags;
    protected int flags;
    protected int sourceDir;

    // Noise generator state (LFSR-based pseudo-random noise)
    protected int noiseRate;
    protected int noiseLevel = -0x4000;
    protected int noiseTimer = 0;

    // Echo ring buffer and FIR filter state
    protected int echoPos = 0;
    protected int echoLength = 0;
    protected int[] firCoeff = new int[8]; // 8-tap FIR filter coefficients
    protected int[] firBufL = new int[8]; // FIR delay line, left channel
    protected int[] firBufR = new int[8]; // FIR delay line, right channel
    protected int firPos = 0;

    // Final stereo output sample (left, right)
    protected int[] outputSample = new int[2];
    protected boolean echoWriteEnabled = true;

    // Key-on is latched and applied once per sample to match hardware timing
    protected int pendingKeyOn = 0;
    protected boolean konPending = false;

    // Envelope rate look-up table — maps a 5-bit rate index to a countdown
    // value in samples. Index 0 means "no change"; higher indices are faster.
    protected static final int[] RATE_TABLE = {
        0, 2048, 1536, 1280, 1024, 768, 640, 512, 384, 320, 256, 192, 160, 128, 96, 80, 64, 48, 40,
        32, 24, 20, 16, 12, 10, 8, 6, 5, 4, 3, 2, 1
    };

    // Gaussian interpolation coefficient table (512 entries).
    // The hardware uses a symmetric 4-point Gaussian kernel; these 512 values
    // are indexed from four different offsets to produce the four tap weights.
    protected static final int[] GAUSS = {
        0x000, 0x000, 0x000, 0x000, 0x000, 0x000, 0x000, 0x000,
        0x000, 0x000, 0x000, 0x000, 0x000, 0x000, 0x000, 0x000,
        0x001, 0x001, 0x001, 0x001, 0x001, 0x001, 0x001, 0x001,
        0x001, 0x001, 0x001, 0x002, 0x002, 0x002, 0x002, 0x002,
        0x002, 0x002, 0x003, 0x003, 0x003, 0x003, 0x003, 0x004,
        0x004, 0x004, 0x004, 0x004, 0x005, 0x005, 0x005, 0x005,
        0x006, 0x006, 0x006, 0x006, 0x007, 0x007, 0x007, 0x008,
        0x008, 0x008, 0x009, 0x009, 0x009, 0x00A, 0x00A, 0x00A,
        0x00B, 0x00B, 0x00B, 0x00C, 0x00C, 0x00D, 0x00D, 0x00E,
        0x00E, 0x00F, 0x00F, 0x00F, 0x010, 0x010, 0x011, 0x011,
        0x012, 0x013, 0x013, 0x014, 0x014, 0x015, 0x015, 0x016,
        0x017, 0x017, 0x018, 0x018, 0x019, 0x01A, 0x01B, 0x01B,
        0x01C, 0x01D, 0x01D, 0x01E, 0x01F, 0x020, 0x020, 0x021,
        0x022, 0x023, 0x024, 0x024, 0x025, 0x026, 0x027, 0x028,
        0x029, 0x02A, 0x02B, 0x02C, 0x02D, 0x02E, 0x02F, 0x030,
        0x031, 0x032, 0x033, 0x034, 0x035, 0x036, 0x037, 0x038,
        0x03A, 0x03B, 0x03C, 0x03D, 0x03E, 0x040, 0x041, 0x042,
        0x043, 0x045, 0x046, 0x047, 0x049, 0x04A, 0x04C, 0x04D,
        0x04E, 0x050, 0x051, 0x053, 0x054, 0x056, 0x057, 0x059,
        0x05A, 0x05C, 0x05E, 0x05F, 0x061, 0x063, 0x064, 0x066,
        0x068, 0x06A, 0x06B, 0x06D, 0x06F, 0x071, 0x073, 0x075,
        0x076, 0x078, 0x07A, 0x07C, 0x07E, 0x080, 0x082, 0x084,
        0x086, 0x089, 0x08B, 0x08D, 0x08F, 0x091, 0x093, 0x096,
        0x098, 0x09A, 0x09C, 0x09F, 0x0A1, 0x0A3, 0x0A6, 0x0A8,
        0x0AB, 0x0AD, 0x0AF, 0x0B2, 0x0B4, 0x0B7, 0x0BA, 0x0BC,
        0x0BF, 0x0C1, 0x0C4, 0x0C7, 0x0C9, 0x0CC, 0x0CF, 0x0D2,
        0x0D4, 0x0D7, 0x0DA, 0x0DD, 0x0E0, 0x0E3, 0x0E6, 0x0E9,
        0x0EC, 0x0EF, 0x0F2, 0x0F5, 0x0F8, 0x0FB, 0x0FE, 0x101,
        0x104, 0x107, 0x10B, 0x10E, 0x111, 0x114, 0x118, 0x11B,
        0x11E, 0x122, 0x125, 0x129, 0x12C, 0x130, 0x133, 0x137,
        0x13A, 0x13E, 0x141, 0x145, 0x148, 0x14C, 0x150, 0x153,
        0x157, 0x15B, 0x15F, 0x162, 0x166, 0x16A, 0x16E, 0x172,
        0x176, 0x17A, 0x17D, 0x181, 0x185, 0x189, 0x18D, 0x191,
        0x195, 0x19A, 0x19E, 0x1A2, 0x1A6, 0x1AA, 0x1AE, 0x1B2,
        0x1B7, 0x1BB, 0x1BF, 0x1C3, 0x1C8, 0x1CC, 0x1D0, 0x1D5,
        0x1D9, 0x1DD, 0x1E2, 0x1E6, 0x1EB, 0x1EF, 0x1F3, 0x1F8,
        0x1FC, 0x201, 0x205, 0x20A, 0x20F, 0x213, 0x218, 0x21C,
        0x221, 0x226, 0x22A, 0x22F, 0x233, 0x238, 0x23D, 0x241,
        0x246, 0x24B, 0x250, 0x254, 0x259, 0x25E, 0x263, 0x267,
        0x26C, 0x271, 0x276, 0x27B, 0x280, 0x284, 0x289, 0x28E,
        0x293, 0x298, 0x29D, 0x2A2, 0x2A6, 0x2AB, 0x2B0, 0x2B5,
        0x2BA, 0x2BF, 0x2C4, 0x2C9, 0x2CE, 0x2D3, 0x2D8, 0x2DC,
        0x2E1, 0x2E6, 0x2EB, 0x2F0, 0x2F5, 0x2FA, 0x2FF, 0x304,
        0x309, 0x30E, 0x313, 0x318, 0x31D, 0x322, 0x326, 0x32B,
        0x330, 0x335, 0x33A, 0x33F, 0x344, 0x349, 0x34E, 0x353,
        0x357, 0x35C, 0x361, 0x366, 0x36B, 0x370, 0x374, 0x379,
        0x37E, 0x383, 0x388, 0x38C, 0x391, 0x396, 0x39B, 0x39F,
        0x3A4, 0x3A9, 0x3AD, 0x3B2, 0x3B7, 0x3BB, 0x3C0, 0x3C5,
        0x3C9, 0x3CE, 0x3D2, 0x3D7, 0x3DC, 0x3E0, 0x3E5, 0x3E9,
        0x3ED, 0x3F2, 0x3F6, 0x3FB, 0x3FF, 0x403, 0x408, 0x40C,
        0x410, 0x415, 0x419, 0x41D, 0x421, 0x425, 0x42A, 0x42E,
        0x432, 0x436, 0x43A, 0x43E, 0x442, 0x446, 0x44A, 0x44E,
        0x452, 0x455, 0x459, 0x45D, 0x461, 0x465, 0x468, 0x46C,
        0x470, 0x473, 0x477, 0x47A, 0x47E, 0x481, 0x485, 0x488,
        0x48C, 0x48F, 0x492, 0x496, 0x499, 0x49C, 0x49F, 0x4A2,
        0x4A6, 0x4A9, 0x4AC, 0x4AF, 0x4B2, 0x4B5, 0x4B7, 0x4BA,
        0x4BD, 0x4C0, 0x4C3, 0x4C5, 0x4C8, 0x4CB, 0x4CD, 0x4D0,
        0x4D2, 0x4D5, 0x4D7, 0x4D9, 0x4DC, 0x4DE, 0x4E0, 0x4E3,
        0x4E5, 0x4E7, 0x4E9, 0x4EB, 0x4ED, 0x4EF, 0x4F1, 0x4F3,
        0x4F5, 0x4F6, 0x4F8, 0x4FA, 0x4FB, 0x4FD, 0x4FF, 0x500,
        0x502, 0x503, 0x504, 0x506, 0x507, 0x508, 0x50A, 0x50B,
        0x50C, 0x50D, 0x50E, 0x50F, 0x510, 0x511, 0x511, 0x512,
        0x513, 0x514, 0x514, 0x515, 0x516, 0x516, 0x517, 0x517,
        0x517, 0x518, 0x518, 0x518, 0x518, 0x518, 0x519, 0x519
    };

    protected boolean debug = false;
    protected int sampleCount = 0;

    // ========================================================================
    //  Constructor — links this DSP to its parent APU and initialises voices
    // ========================================================================
    public SNESDSP(SNESAPU apu) {
        this.apu = apu;
        for (int i = 0; i < 8; i++) voices[i] = new Voice(i);
        reset();
    }

    // ========================================================================
    //  Reset — returns the DSP to its power-on state
    // ========================================================================
    public void reset() {
        for (int i = 0; i < regs.length; i++) regs[i] = 0;
        for (Voice v : voices) v.reset();
        masterVolL = masterVolR = 0;
        echoVolL = echoVolR = 0;
        echoFeedback = echoDelay = echoBufferAddr = 0;
        echoEnabled = noiseEnabled = pitchModEnabled = 0;
        endxFlags = 0;
        flags = 0xE0;
        sourceDir = 0;
        noiseLevel = -0x4000;
        noiseTimer = noiseRate = 0;
        echoPos = echoLength = 0;
        echoWriteEnabled = true;
        pendingKeyOn = 0;
        konPending = false;
        for (int i = 0; i < 8; i++) firCoeff[i] = firBufL[i] = firBufR[i] = 0;
        firPos = 0;
        outputSample[0] = outputSample[1] = 0;
        sampleCount = 0;
    }

    // ========================================================================
    //  Register read — returns the value of a DSP register.
    //  Register $7C (ENDX) is special: it reports which voices have reached
    //  the end of their BRR sample data.
    // ========================================================================
    private int readSampleByte(int address) {
        audioMemoryActivity.transfer(1);
        return apu.readARAM(address);
    }

    public int read(int address) {
        boardRegisters.transfer(1);
        address &= 0x7F;
        if (address == 0x7C) return endxFlags;
        return regs[address];
    }

    // ========================================================================
    //  Register write — updates a DSP register and applies side effects.
    //  The upper nibble of the address selects the voice (0-7) for per-voice
    //  registers; global registers are decoded by full address.
    // ========================================================================
    public void write(int address, int value) {
        boardRegisters.transfer(-1);
        address &= 0x7F;
        value &= 0xFF;
        regs[address] = value;

        int vn = address >> 4; // voice number (0-7 for per-voice regs)
        int reg = address & 0x0F; // register within voice

        // Per-voice registers ($x0-$x7 for voice x)
        if (vn < 8) {
            Voice v = voices[vn];
            switch (reg) {
                case 0x00:
                    v.volL = (byte) value;
                    break;
                case 0x01:
                    v.volR = (byte) value;
                    break;
                case 0x02:
                    v.pitch = (v.pitch & 0x3F00) | value;
                    break;
                case 0x03:
                    v.pitch = (v.pitch & 0x00FF) | ((value & 0x3F) << 8);
                    break;
                case 0x04:
                    v.sourceNum = value;
                    break;
                case 0x05:
                    v.adsr1 = value;
                    v.updateEnvelopeParams();
                    break;
                case 0x06:
                    v.adsr2 = value;
                    v.updateEnvelopeParams();
                    break;
                case 0x07:
                    v.gain = value;
                    v.updateEnvelopeParams();
                    break;
            }
        }

        // Global registers
        switch (address) {
            case 0x0C:
                masterVolL = (byte) value;
                break;
            case 0x1C:
                masterVolR = (byte) value;
                break;
            case 0x2C:
                echoVolL = (byte) value;
                break;
            case 0x3C:
                echoVolR = (byte) value;
                break;

                // Key-on — latched and applied at the start of the next sample
            case 0x4C:
                pendingKeyOn = value;
                konPending = true;
                break;

                // Key-off — applied immediately to each flagged voice
            case 0x5C:
                for (int v = 0; v < 8; v++) if ((value & (1 << v)) != 0) voices[v].keyOff();
                break;

                // FLG — global flags: noise rate, echo write disable, soft reset
            case 0x6C:
                flags = value;
                noiseRate = value & 0x1F;
                echoWriteEnabled = (value & 0x20) == 0;
                if ((value & 0x80) != 0) for (int v = 0; v < 8; v++) voices[v].softReset();
                break;

                // Writing to ENDX clears all end flags
            case 0x7C:
                endxFlags = 0;
                break;

            case 0x0D:
                echoFeedback = (byte) value;
                break;
            case 0x2D:
                pitchModEnabled = value & 0xFE;
                break; // bit 0 ignored (voice 0 has no predecessor)
            case 0x3D:
                noiseEnabled = value;
                break;
            case 0x4D:
                echoEnabled = value;
                break;
            case 0x5D:
                sourceDir = value;
                break; // base address of the sample directory in ARAM
            case 0x6D:
                echoBufferAddr = value << 8;
                break; // echo buffer start (high byte only)

                // Echo delay — sets ring buffer length in 16 ms increments
            case 0x7D:
                echoDelay = value & 0x0F;
                echoLength = echoDelay == 0 ? 1 : echoDelay * 512;
                break;

                // FIR filter coefficients for the 8-tap echo filter
            case 0x0F:
                firCoeff[0] = (byte) value;
                break;
            case 0x1F:
                firCoeff[1] = (byte) value;
                break;
            case 0x2F:
                firCoeff[2] = (byte) value;
                break;
            case 0x3F:
                firCoeff[3] = (byte) value;
                break;
            case 0x4F:
                firCoeff[4] = (byte) value;
                break;
            case 0x5F:
                firCoeff[5] = (byte) value;
                break;
            case 0x6F:
                firCoeff[6] = (byte) value;
                break;
            case 0x7F:
                firCoeff[7] = (byte) value;
                break;
        }
    }

    // ========================================================================
    //  generateSample — produces one stereo output sample (32 kHz).
    //
    //  This is the main synthesis routine called once per sample period.
    //  It processes all 8 voices (BRR decoding, interpolation, envelopes),
    //  applies pitch modulation and noise substitution, mixes into the main
    //  bus, runs the echo/FIR effect, and writes the final output.
    // ========================================================================
    public void generateSample() {
        sampleCount++;

        // Apply any latched key-on events (hardware delays KON by one sample)
        if (konPending) {
            konPending = false;
            for (int v = 0; v < 8; v++) if ((pendingKeyOn & (1 << v)) != 0) voices[v].keyOn();
            pendingKeyOn = 0;
        }

        // Advance the noise generator LFSR
        updateNoise();

        int mainL = 0, mainR = 0;
        int echoInL = 0, echoInR = 0;
        int prevOut = 0; // output of previous voice — used for pitch modulation

        // ---------- Voice processing loop ----------
        for (int vn = 0; vn < 8; vn++) {
            Voice v = voices[vn];

            // Tick the envelope generator for this voice
            v.updateEnvelope();

            // Inactive voices contribute silence
            if (!v.active) {
                v.outSample = 0;
                prevOut = 0;
                regs[(vn << 4) | 0x08] = 0; // ENVX read-back
                regs[(vn << 4) | 0x09] = 0; // OUTX read-back
                continue;
            }

            // Compute effective pitch, optionally modulated by the previous voice
            int p = v.pitch & 0x3FFF;
            if (vn > 0 && (pitchModEnabled & (1 << vn)) != 0) {
                p = p + ((p * prevOut) >> 11);
                if (p > 0x3FFF) p = 0x3FFF;
                if (p < 0) p = 0;
            }

            // Advance the sample position by the pitch amount and decode
            // new BRR samples as needed
            v.pitchFrac += p;
            while (v.pitchFrac >= 0x1000) {
                v.pitchFrac -= 0x1000;
                v.decodeSample();
                if (!v.active) break;
            }

            // Fetch the raw waveform value — either from noise or Gaussian interpolation
            int raw;
            if ((noiseEnabled & (1 << vn)) != 0) {
                raw = noiseLevel;
            } else {
                raw = v.gaussInterp();
            }

            // Apply envelope to the raw sample
            int enved = (raw * v.envLevel) >> 11;
            enved = clamp16(enved);

            prevOut = enved;
            v.outSample = enved;

            // Apply per-voice stereo volume
            int vL = v.volL;
            int vR = v.volR;
            int outL = clamp16((enved * vL) >> 7);
            int outR = clamp16((enved * vR) >> 7);

            // Update the read-back registers for ENVX and OUTX
            regs[(vn << 4) | 0x08] = (v.envLevel >> 4) & 0x7F;
            regs[(vn << 4) | 0x09] = (enved >> 8) & 0xFF;

            // Accumulate into the main stereo mix
            mainL += outL;
            mainR += outR;

            // Accumulate into the echo input if this voice has echo enabled
            if ((echoEnabled & (1 << vn)) != 0) {
                echoInL += outL;
                echoInR += outR;
            }
        }

        mainL = clamp16(mainL);
        mainR = clamp16(mainR);

        // ---------- Echo / FIR processing ----------
        int echoOutL = 0, echoOutR = 0;

        if (echoLength > 0) {
            // Read the current echo samples from the ARAM ring buffer
            int echoAddr = (echoBufferAddr + echoPos * 4) & 0xFFFF;

            int eL =
                    (short)
                            (readSampleByte(echoAddr)
                                    | (readSampleByte((echoAddr + 1) & 0xFFFF) << 8));
            int eR =
                    (short)
                            (readSampleByte((echoAddr + 2) & 0xFFFF)
                                    | (readSampleByte((echoAddr + 3) & 0xFFFF) << 8));

            // Feed the echo samples into the FIR delay line (halved to prevent overflow)
            firBufL[firPos] = eL >> 1;
            firBufR[firPos] = eR >> 1;

            // Apply the 8-tap FIR filter using forward-indexed ring access
            for (int i = 0; i < 8; i++) {
                int idx = (firPos + i + 1) & 7;
                echoOutL += (firBufL[idx] * firCoeff[i]) >> 6;
                echoOutR += (firBufR[idx] * firCoeff[i]) >> 6;
            }
            firPos = (firPos + 1) & 7;

            // Clamp and clear LSB (hardware outputs 15-bit echo)
            echoOutL = clamp16(echoOutL) & ~1;
            echoOutR = clamp16(echoOutR) & ~1;

            // Write back into the echo ring buffer (feedback loop)
            if (echoWriteEnabled) {
                int eInL = clamp16(echoInL);
                int eInR = clamp16(echoInR);
                int writeL = clamp16(eInL + ((echoOutL * echoFeedback) >> 7)) & ~1;
                int writeR = clamp16(eInR + ((echoOutR * echoFeedback) >> 7)) & ~1;

                audioMemoryActivity.transfer(-4);
                byte[] aram = apu.getARAM();
                aram[echoAddr] = (byte) (writeL & 0xFF);
                aram[(echoAddr + 1) & 0xFFFF] = (byte) ((writeL >> 8) & 0xFF);
                aram[(echoAddr + 2) & 0xFFFF] = (byte) (writeR & 0xFF);
                aram[(echoAddr + 3) & 0xFFFF] = (byte) ((writeR >> 8) & 0xFF);
            }

            // Advance ring buffer position, wrapping at the configured delay length
            echoPos++;
            if (echoPos >= echoLength) echoPos = 0;
        }

        // ---------- Final mix: main bus + echo, scaled by master/echo volumes ----------
        int finalL, finalR;
        if ((flags & 0x40) != 0) {
            // Mute flag is set — silence output
            finalL = finalR = 0;
        } else {
            finalL = clamp16((mainL * masterVolL) >> 7) + clamp16((echoOutL * echoVolL) >> 7);
            finalR = clamp16((mainR * masterVolR) >> 7) + clamp16((echoOutR * echoVolR) >> 7);
            finalL = clamp16(finalL);
            finalR = clamp16(finalR);
        }

        outputSample[0] = finalL;
        outputSample[1] = finalR;
    }

    // ========================================================================
    //  updateNoise — advances the 15-bit LFSR noise generator by one step
    //  when the rate counter expires. The feedback polynomial is
    //  bit = (level >> 1) XOR level, fed back into bit 14.
    // ========================================================================
    protected void updateNoise() {
        if (noiseRate == 0) return;
        int rate = RATE_TABLE[noiseRate];
        if (rate == 0) return;
        noiseTimer++;
        if (noiseTimer >= rate) {
            noiseTimer = 0;
            int bit = (noiseLevel >> 1) ^ noiseLevel;
            noiseLevel = ((noiseLevel >> 1) & 0x3FFF) | ((bit & 1) << 14);
            noiseLevel = (short) (noiseLevel << 1) >> 1; // sign-extend to 16-bit
        }
    }

    // Returns the most recently generated stereo sample pair
    public int[] getOutputSample() {
        return outputSample;
    }

    // Enables or disables debug output
    public void setDebug(boolean d) {
        this.debug = d;
    }

    // Clamps an integer to the signed 16-bit range [-32768, +32767]
    protected static int clamp16(int v) {
        return v > 32767 ? 32767 : v < -32768 ? -32768 : v;
    }

    // ========================================================================
    //  Voice — represents one of the 8 DSP synthesis voices.
    //
    //  Each voice independently decodes BRR sample data from ARAM, performs
    //  Gaussian interpolation, and runs its own ADSR or GAIN envelope
    //  generator. The voice's output is mixed into the main and echo buses
    //  by the parent DSP.
    // ========================================================================
    protected class Voice {
        final int index;

        // Envelope state machine phases
        static final int ENV_RELEASE = 0, ENV_ATTACK = 1, ENV_DECAY = 2, ENV_SUSTAIN = 3;

        // Per-voice stereo volume (-128..+127 each)
        byte volL, volR;

        // 14-bit pitch value and BRR source number (index into sample directory)
        int pitch, sourceNum;

        // Envelope configuration registers
        int adsr1, adsr2, gain;

        // Voice activity flag — false when the voice is silent/released
        boolean active;

        // BRR decoder state
        int brrStartAddr, brrCurAddr, brrHeader, samplesInBlock;
        int p1, p2; // previous two decoded samples (used by BRR prediction filters)

        // 4-sample ring buffer for Gaussian interpolation
        int[] buf = new int[4];
        int bufHead = 0;

        // Fractional pitch accumulator (12-bit fractional, upper bits overflow into sample steps)
        int pitchFrac = 0;
        int outSample = 0;

        // Envelope generator state
        int envMode = ENV_RELEASE, envLevel = 0, envCounter = 0;
        boolean useADSR;
        int attackRate, decayRate, sustainLevel, sustainRate;
        boolean firstBlock;

        Voice(int index) {
            this.index = index;
            reset();
        }

        // Resets all voice state to power-on defaults
        void reset() {
            volL = volR = 0;
            pitch = sourceNum = 0;
            adsr1 = adsr2 = gain = 0;
            active = false;
            brrStartAddr = brrCurAddr = brrHeader = samplesInBlock = 0;
            p1 = p2 = 0;
            for (int i = 0; i < 4; i++) buf[i] = 0;
            bufHead = pitchFrac = outSample = 0;
            envMode = ENV_RELEASE;
            envLevel = envCounter = 0;
            useADSR = false;
            firstBlock = true;
            updateEnvelopeParams();
        }

        // ====================================================================
        //  keyOn — triggers the voice: looks up the BRR sample start address
        //  from the source directory in ARAM, resets the decoder and envelope.
        // ====================================================================
        void keyOn() {
            int dirAddr = ((sourceDir << 8) + (sourceNum << 2)) & 0xFFFF;
            brrStartAddr = readSampleByte(dirAddr) | (readSampleByte((dirAddr + 1) & 0xFFFF) << 8);
            brrCurAddr = brrStartAddr;
            brrHeader = samplesInBlock = 0;
            p1 = p2 = 0;
            for (int i = 0; i < 4; i++) buf[i] = 0;
            bufHead = pitchFrac = outSample = 0;
            firstBlock = true;
            active = true;
            envMode = ENV_ATTACK;
            envLevel = envCounter = 0;
            endxFlags &= ~(1 << index);
        }

        // Transitions the envelope to release mode (exponential decay to silence)
        void keyOff() {
            envMode = ENV_RELEASE;
        }

        // Immediately silences the voice (used by the global soft-reset flag)
        void softReset() {
            envMode = ENV_RELEASE;
            envLevel = 0;
            active = false;
            outSample = 0;
            for (int i = 0; i < 4; i++) buf[i] = 0;
            p1 = p2 = 0;
        }

        // Parses ADSR1/ADSR2/GAIN registers into cached envelope parameters
        void updateEnvelopeParams() {
            useADSR = (adsr1 & 0x80) != 0;
            if (useADSR) {
                attackRate = (adsr1 & 0x0F) * 2 + 1;
                decayRate = ((adsr1 >> 4) & 0x07) * 2 + 16;
                sustainLevel = (adsr2 >> 5) & 0x07;
                sustainRate = adsr2 & 0x1F;
            }
        }

        // ====================================================================
        //  decodeSample — decodes the next sample from the BRR bitstream.
        //
        //  BRR encodes 16 PCM samples per 9-byte block (1 header + 8 data
        //  bytes, 4 bits per sample). The header specifies a shift range,
        //  a prediction filter (0-3), an end flag, and a loop flag.
        //  Filters 1-3 use the two previously decoded samples (p1, p2)
        //  as predictors; the 4-bit nibble encodes the residual.
        // ====================================================================
        void decodeSample() {
            if (!active) return;

            // Start of a new BRR block — read header, handle end/loop flags
            if (samplesInBlock == 0) {
                if (!firstBlock && (brrHeader & 0x01) != 0) {
                    endxFlags |= (1 << index);
                    if ((brrHeader & 0x02) != 0) {
                        // Loop: jump to the loop address from the source directory
                        int dirAddr = ((sourceDir << 8) + (sourceNum << 2)) & 0xFFFF;
                        brrStartAddr =
                                readSampleByte((dirAddr + 2) & 0xFFFF)
                                        | (readSampleByte((dirAddr + 3) & 0xFFFF) << 8);
                        brrCurAddr = brrStartAddr;
                    } else {
                        // No loop — voice ends
                        active = false;
                        envMode = ENV_RELEASE;
                        outSample = 0;
                        for (int i = 0; i < 4; i++) buf[i] = 0;
                        p1 = p2 = 0;
                        return;
                    }
                }
                firstBlock = false;
                brrHeader = readSampleByte(brrCurAddr & 0xFFFF);
                brrCurAddr = (brrCurAddr + 1) & 0xFFFF;
                samplesInBlock = 16;
            }

            // Extract one 4-bit nibble (high nibble first, then low nibble)
            int byteVal;
            int nibble;
            if ((samplesInBlock & 1) == 0) {
                byteVal = readSampleByte(brrCurAddr & 0xFFFF);
                nibble = (byteVal >> 4) & 0x0F;
            } else {
                byteVal = readSampleByte(brrCurAddr & 0xFFFF);
                nibble = byteVal & 0x0F;
                brrCurAddr = (brrCurAddr + 1) & 0xFFFF;
            }
            samplesInBlock--;

            // Decode: apply shift range and prediction filter
            int range = (brrHeader >> 4) & 0x0F;
            int filter = (brrHeader >> 2) & 0x03;
            int s = (nibble >= 8) ? nibble - 16 : nibble; // sign-extend 4-bit

            if (range <= 12) s = (s << range) >> 1;
            else s = (s < 0) ? -0x800 : 0; // invalid range clamps

            // Apply BRR prediction filters using previously decoded samples
            switch (filter) {
                case 0:
                    break;
                case 1:
                    s += p1 + ((-p1) >> 4);
                    break;
                case 2:
                    s += (p1 << 1) + ((-(((p1 << 1) + p1))) >> 5) - p2 + (p2 >> 4);
                    break;
                case 3:
                    s +=
                            (p1 << 1)
                                    + ((-(p1 + (p1 << 2) + (p1 << 3))) >> 6)
                                    - p2
                                    + (((p2 << 1) + p2) >> 4);
                    break;
            }

            // Clamp and wrap to 15-bit signed
            if (s > 32767) s = 32767;
            if (s < -32768) s = -32768;
            s = ((short) (s << 1)) >> 1;

            // Shift history and push into the interpolation ring buffer
            p2 = p1;
            p1 = s;
            bufHead = (bufHead + 1) & 3;
            buf[bufHead] = s;
        }

        // ====================================================================
        //  gaussInterp — performs 4-point Gaussian interpolation on the
        //  decoded sample ring buffer, using the fractional pitch position
        //  to select interpolation weights from the GAUSS table.
        // ====================================================================
        int gaussInterp() {
            int idx = (pitchFrac >> 4) & 0xFF;
            int s0 = buf[(bufHead - 3) & 3];
            int s1 = buf[(bufHead - 2) & 3];
            int s2 = buf[(bufHead - 1) & 3];
            int s3 = buf[bufHead & 3];
            int out;
            out = (GAUSS[255 - idx] * s0) >> 11;
            out += (GAUSS[511 - idx] * s1) >> 11;
            out += (GAUSS[256 + idx] * s2) >> 11;
            out = (short) out; // wrap to 16-bit between taps
            out += (GAUSS[idx] * s3) >> 11;
            return clamp16(out);
        }

        // ====================================================================
        //  updateEnvelope — advances the envelope generator by one sample step.
        //  In release mode the level decreases linearly; otherwise the
        //  envelope follows either ADSR or GAIN mode.
        // ====================================================================
        void updateEnvelope() {
            if (!active && envMode != ENV_RELEASE) return;

            if (envMode == ENV_RELEASE) {
                envLevel -= 8;
                if (envLevel <= 0) {
                    envLevel = 0;
                    active = false;
                    outSample = 0;
                }
                return;
            }

            if (useADSR) updateADSR();
            else updateGAIN();

            if (envLevel < 0) envLevel = 0;
            if (envLevel > 0x7FF) envLevel = 0x7FF;
        }

        // ====================================================================
        //  updateADSR — ADSR envelope mode with attack, decay, and sustain
        //  phases. Attack increases linearly, decay and sustain decrease
        //  exponentially (level-dependent step size).
        // ====================================================================
        void updateADSR() {
            switch (envMode) {
                case ENV_ATTACK:
                    if (attackRate == 31) {
                        envLevel += 1024;
                    } else {
                        int rate = RATE_TABLE[attackRate];
                        if (rate > 0 && ++envCounter >= rate) {
                            envCounter = 0;
                            envLevel += 32;
                        }
                    }
                    if (envLevel >= 0x7E0) {
                        envLevel = 0x7FF;
                        envMode = ENV_DECAY;
                        envCounter = 0;
                    }
                    break;
                case ENV_DECAY:
                    {
                        int rate = RATE_TABLE[decayRate];
                        if (rate > 0 && ++envCounter >= rate) {
                            envCounter = 0;
                            envLevel -= ((envLevel - 1) >> 8) + 1; // exponential decrease
                        }
                        int sl = (sustainLevel == 7) ? 0x7FF : ((sustainLevel + 1) << 8);
                        if (envLevel <= sl) {
                            envMode = ENV_SUSTAIN;
                            envCounter = 0;
                        }
                        break;
                    }
                case ENV_SUSTAIN:
                    if (sustainRate == 0) break;
                    int rate = RATE_TABLE[sustainRate];
                    if (rate > 0 && ++envCounter >= rate) {
                        envCounter = 0;
                        envLevel -= ((envLevel - 1) >> 8) + 1; // exponential decrease
                    }
                    break;
            }
        }

        // ====================================================================
        //  updateGAIN — direct/custom envelope mode. Supports five sub-modes:
        //    - Direct set (bit 7 = 0): level is set immediately
        //    - Linear decrease, exponential decrease, linear increase,
        //      and bent-line increase (bit 7 = 1, mode in bits 6-5)
        // ====================================================================
        void updateGAIN() {
            if ((gain & 0x80) == 0) {
                envLevel = (gain & 0x7F) << 4;
                return;
            }
            int mode = (gain >> 5) & 0x03;
            int rate = gain & 0x1F;
            if (rate == 0) return;
            int rateVal = RATE_TABLE[rate];
            if (rateVal == 0) return;
            if (++envCounter >= rateVal) {
                envCounter = 0;
                switch (mode) {
                    case 0:
                        envLevel -= 32;
                        break; // linear decrease
                    case 1:
                        envLevel -= ((envLevel - 1) >> 8) + 1;
                        break; // exponential decrease
                    case 2:
                        envLevel += 32;
                        break; // linear increase
                    case 3:
                        envLevel += (envLevel < 0x600) ? 32 : 8;
                        break; // bent-line increase
                }
            }
        }
    }
}
