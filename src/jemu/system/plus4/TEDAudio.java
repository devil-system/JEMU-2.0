/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      TED Audio Emulation Accurate emulation based on plus4emu reference
 *               implementation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.plus4;

/**
 * TED Audio Emulation
 *
 * <p>Accurate emulation based on plus4emu reference implementation.
 *
 * <p>TED has two sound channels: - Channel 1: Square wave only - Channel 2: Square wave or noise
 * (8-bit polynomial counter, polynomial 0xB2)
 *
 * <p>Sound is clocked at 221 kHz (main clock / 8). Each channel has a 10-bit frequency divider that
 * counts down from reload to 0. On underflow, the channel output toggles (square) or shifts the
 * noise LFSR.
 *
 * <p>FF0E: Channel 1 frequency low 8 bits FF0F: Channel 2 frequency low 8 bits FF10: Channel 2
 * frequency high 2 bits (bits 0-1) FF11: Sound control: Bits 0-3: Volume (0-8, values 9-15 same as
 * 8) Bit 4: Channel 2 enable (square wave) Bit 5: Channel 2 enable (noise) - can combine with bit 4
 * Bit 6: Channel 1 enable Bit 7: DAC mode (when set, counters don't run, for digitized audio) FF12:
 * bits 0-1: Channel 1 frequency high 2 bits
 */
public class TEDAudio {

    // ==================== Constants ====================
    /**
     * After this many 221 kHz clocks at freq=0x03FE (reload=1), the channel output decays to 1
     * (silent for square wave). Per reference: 0x02E000 = 188416 clocks ? 0.85 seconds
     */
    private static final int SOUND_DECAY_CYCLES = 0x02E000;

    // ==================== Volume Table ====================
    // Per reference: volumes 0-8, values 9-15 clamp to 75
    private static final int[] VOLUME_TABLE = {
        0, 6, 16, 26, 36, 46, 56, 66, 75, 75, 75, 75, 75, 75, 75, 75
    };

    // ==================== Sound Mix Table ====================
    /**
     * Indexed by: soundFlags | (ch1State << 2) | (ch2State << 1) | (noiseState & 1) soundFlags =
     * (FF11 & 0xF0) >> 1 = bits: 0,ch1en,ch2sq,ch2noise,0,0,0 Result is 0, 1, or 2 (number of
     * active channels contributing)
     */
    private static final int[] SOUND_MIX_TABLE = {
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1,
        0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 1, 1, 2, 2,
        1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 2, 1, 2, 1,
        0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 1, 1, 2, 2,
        0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2,
        0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2
    };

    // ==================== Distortion Table ====================
    // Maps sum of previous + current output (0..300) to 16-bit sample
    // This provides the characteristic TED sound with slight distortion
    private static final short[] SOUND_DISTORTION_TABLE = {
        0, 66, 135, 205, 276, 347, 419, 491, 563, 635, 708, 781, 854, 927, 1000, 1073, 1146, 1219,
        1293, 1366, 1440, 1513, 1587, 1660, 1734, 1808, 1882, 1955, 2029, 2103, 2177, 2251, 2325,
        2399, 2473, 2547, 2621, 2695, 2770, 2844, 2918, 2992, 3067, 3141, 3215, 3290, 3364, 3438,
        3513, 3587, 3662, 3737, 3811, 3886, 3961, 4035, 4110, 4185, 4260, 4334, 4409, 4484, 4559,
        4634, 4709, 4784, 4860, 4935, 5010, 5085, 5160, 5236, 5311, 5387, 5462, 5537, 5613, 5689,
        5764, 5840, 5916, 5991, 6067, 6143, 6219, 6295, 6371, 6447, 6523, 6599, 6675, 6752, 6828,
        6904, 6981, 7057, 7134, 7210, 7287, 7364, 7440, 7517, 7594, 7671, 7748, 7825, 7902, 7979,
        8056, 8134, 8211, 8288, 8366, 8443, 8521, 8599, 8676, 8754, 8832, 8910, 8988, 9066, 9144,
        9222, 9300, 9379, 9457, 9536, 9614, 9693, 9771, 9850, 9929, 10008, 10087, 10166, 10245,
        10324, 10403, 10482, 10562, 10641, 10721, 10801, 10880, 10960, 11040, 11120, 11200, 11280,
        11360, 11440, 11521, 11601, 11682, 11762, 11843, 11924, 12005, 12085, 12166, 12248, 12329,
        12410, 12491, 12573, 12654, 12736, 12818, 12900, 12981, 13063, 13146, 13228, 13310, 13392,
        13475, 13557, 13640, 13723, 13805, 13888, 13971, 14055, 14138, 14221, 14304, 14388, 14472,
        14555, 14639, 14723, 14807, 14891, 14975, 15060, 15144, 15228, 15313, 15398, 15483, 15568,
        15653, 15738, 15823, 15908, 15994, 16079, 16165, 16251, 16337, 16423, 16509, 16595, 16681,
        16768, 16854, 16941, 17028, 17115, 17202, 17289, 17376, 17464, 17551, 17639, 17726, 17814,
        17902, 17990, 18078, 18167, 18255, 18344, 18432, 18521, 18610, 18699, 18788, 18877, 18967,
        19056, 19146, 19236, 19326, 19416, 19506, 19596, 19687, 19777, 19868, 19959, 20049, 20141,
        20232, 20323, 20414, 20506, 20598, 20690, 20782, 20874, 20966, 21058, 21151, 21244, 21336,
        21429, 21522, 21615, 21709, 21802, 21896, 21990, 22084, 22178, 22272, 22366, 22461, 22555,
        22650, 22745, 22840, 22935, 23030, 23126, 23222, 23317, 23413, 23509, 23606, 23702, 23798,
        23895, 23992, 24089, 24186, 24283, 24381, 24478, 24576
    };

    // ==================== Channel State ====================
    // Channel 1 (square wave only)
    private int ch1Counter; // counts down from ch1Reload to 0
    private int ch1Reload; // 1 to 1024 (derived from frequency register)
    private int ch1State; // 0 or 1 (output level)
    private boolean ch1PrvOverflow;
    private int ch1Decay; // decay counter

    // Channel 2 (square wave or noise)
    private int ch2Counter;
    private int ch2Reload;
    private int ch2State; // 0 or 1 (square wave output)
    private int ch2NoiseState; // 8-bit noise shift register
    private boolean ch2PrvOverflow;
    private int ch2Decay;

    // ==================== Control ====================
    private int soundFlags; // (FF11 & 0xF0) >> 1 -- enable bits shifted
    private int soundVolume; // 0 to 75
    private int soundOutput; // 0 to 150 (mix * volume)
    private int prvSoundOutput; // previous output for distortion filtering

    // DAC mode tracking
    private boolean dacMode;
    private int prvCycleCount;

    // ==================== Output ====================
    // Accumulated output for downsampling to audio output rate
    private long sampleAccumulator;
    private int sampleCount;
    private volatile int currentSample;

    // ==================== Constructor ====================
    public TEDAudio() {
        reset();
    }

    // ==================== Reset ====================
    public void reset() {
        ch1Counter = 0x03FF;
        ch1Reload = 0x03FF;
        ch1State = 1;
        ch1PrvOverflow = false;
        ch1Decay = SOUND_DECAY_CYCLES;

        ch2Counter = 0x03FF;
        ch2Reload = 0x03FF;
        ch2State = 1;
        ch2NoiseState = 0xFF;
        ch2PrvOverflow = false;
        ch2Decay = SOUND_DECAY_CYCLES;

        soundFlags = 0;
        soundVolume = 0;
        soundOutput = 0;
        prvSoundOutput = 0;
        dacMode = false;
        prvCycleCount = 0;

        sampleAccumulator = 0;
        sampleCount = 0;
        currentSample = 128;
    }

    // ==================== Register Writes ====================
    /** Called when a TED sound register is written. We compute reload values immediately. */
    public void writeRegister(int reg, int value, byte[] ram) {
        switch (reg) {
            case 0x0E:
                {
                    // Channel 1 frequency low byte
                    int freqReg = value | ((ram[0xFF12] & 0x03) << 8);
                    ch1Reload = (((freqReg + 1) ^ 0x03FF) & 0x03FF) + 1;
                    break;
                }
            case 0x0F:
                {
                    // Channel 2 frequency low byte
                    int freqReg = value | ((ram[0xFF10] & 0x03) << 8);
                    ch2Reload = (((freqReg + 1) ^ 0x03FF) & 0x03FF) + 1;
                    break;
                }
            case 0x10:
                {
                    // Channel 2 frequency high bits
                    int freqReg = (ram[0xFF0F] & 0xFF) | ((value & 0x03) << 8);
                    ch2Reload = (((freqReg + 1) ^ 0x03FF) & 0x03FF) + 1;
                    break;
                }
            case 0x11:
                {
                    // Sound control register
                    int oldFF11 = ram[0xFF11] & 0xFF;
                    soundFlags = (value >> 1) & 0x78;
                    soundVolume = VOLUME_TABLE[value & 0x0F];

                    boolean newDacMode = (value & 0x80) != 0;
                    if (newDacMode != dacMode) {
                        if (newDacMode) {
                            // Entering DAC mode
                            ch1State = 1;
                            ch2State = 1;
                            prvCycleCount = 0; // simplified
                        } else {
                            // Leaving DAC mode - shift in 1-bits to noise register
                            ch2NoiseState = (ch2NoiseState << 1) | 1;
                        }
                        dacMode = newDacMode;
                    }
                    updateSoundOutput();
                    break;
                }
            case 0x12:
                {
                    // Also affects channel 1 frequency (bits 0-1)
                    int freqReg = (ram[0xFF0E] & 0xFF) | ((value & 0x03) << 8);
                    ch1Reload = (((freqReg + 1) ^ 0x03FF) & 0x03FF) + 1;
                    break;
                }
        }
    }

    // ==================== Sound Output Update ====================
    private void updateSoundOutput() {
        int mixIdx = soundFlags | (ch1State << 2) | (ch2State << 1) | (ch2NoiseState & 0x01);
        soundOutput = SOUND_MIX_TABLE[mixIdx & 0x7F] * soundVolume;
    }

    // ==================== Main Sound Calculation ====================
    /**
     * Called at 221 kHz (every 8 TED half-cycles). This is the core sound generation matching the
     * reference.
     */
    public void calculateSoundOutput(byte[] ram) {
        if (dacMode) {
            // DAC mode: counters don't run, channels stay at state 1
            ch1Counter = ch1Reload;
            ch2Counter = ch2Reload;
            ch1State = 1;
            ch2State = 1;

            // Shift in '1' bits to noise register (simplified)
            ch2NoiseState = ((ch2NoiseState << 1) | 1) & 0xFF;

            // Handle decay at freq = 0x03FE (reload = 1)
            if (ch1Reload == 1) {
                if (ch1Decay > 0 && ch1Decay <= SOUND_DECAY_CYCLES) {
                    ch1Decay--;
                    ch1State = 0;
                }
                ch1PrvOverflow = true;
            } else {
                ch1Decay = SOUND_DECAY_CYCLES;
                ch1PrvOverflow = false;
            }
            if (ch2Reload == 1) {
                if (ch2Decay > 0 && ch2Decay <= SOUND_DECAY_CYCLES) {
                    ch2Decay--;
                    ch2State = 0;
                }
                ch2PrvOverflow = true;
            } else {
                ch2Decay = SOUND_DECAY_CYCLES;
                ch2PrvOverflow = false;
            }
        } else {
            // Normal mode: run frequency dividers

            // Channel 1
            ch1Counter--;
            boolean ch1Overflow = (ch1Counter == 0);
            if (ch1Overflow) {
                ch1Counter = ch1Reload;
                if (!ch1PrvOverflow) {
                    ch1Decay = SOUND_DECAY_CYCLES;
                    ch1State = (~ch1State) & 1;
                    updateSoundOutput();
                }
            }
            ch1PrvOverflow = ch1Overflow;
            ch1Decay--;
            if (ch1Decay == 0) {
                ch1State = 1;
                updateSoundOutput();
            }

            // Channel 2
            ch2Counter--;
            boolean ch2Overflow = (ch2Counter == 0);
            if (ch2Overflow) {
                ch2Counter = ch2Reload;
                if (!ch2PrvOverflow) {
                    ch2Decay = SOUND_DECAY_CYCLES;
                    ch2State = (~ch2State) & 1;

                    // Noise polynomial counter: 8-bit, polynomial 0xB2
                    int tmp = ch2NoiseState & 0xB2;
                    tmp = tmp ^ (tmp >> 1);
                    tmp = tmp ^ (tmp >> 2);
                    tmp = tmp ^ (tmp >> 4);
                    ch2NoiseState = ((ch2NoiseState << 1) | (tmp & 1)) & 0xFF;

                    updateSoundOutput();
                }
            }
            ch2PrvOverflow = ch2Overflow;
            ch2Decay--;
            if (ch2Decay == 0) {
                ch2State = 1;
                updateSoundOutput();
            }
        }

        // Apply distortion table and accumulate
        int distIdx = prvSoundOutput + soundOutput;
        if (distIdx < 0) distIdx = 0;
        if (distIdx >= SOUND_DISTORTION_TABLE.length) distIdx = SOUND_DISTORTION_TABLE.length - 1;
        int sample16 = SOUND_DISTORTION_TABLE[distIdx];
        prvSoundOutput = soundOutput;

        // Accumulate for downsampling (221 kHz -> ~44 kHz)
        sampleAccumulator += sample16;
        sampleCount++;

        // Output averaged sample every ~5 sound clocks (221kHz / 44.1kHz ? 5)
        if (sampleCount >= 5) {
            int avg = (int) (sampleAccumulator / sampleCount);
            // Convert 16-bit signed to 8-bit unsigned for JEMU audio system
            currentSample = (avg >> 8) + 128;
            if (currentSample < 0) currentSample = 0;
            if (currentSample > 255) currentSample = 255;
            sampleAccumulator = 0;
            sampleCount = 0;
        }
    }

    // ==================== Output ====================
    public int getOutputSample() {
        return currentSample & 0xFF;
    }

    // ==================== Noise Data (Legacy - not needed) ====================
    public void setNoiseData(byte[] data) {
        // No longer needed - noise is generated by polynomial counter
    }
}
