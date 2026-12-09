package jemu.core.device.sound.resid;

/**
 * ReSID - SID chip emulator definitions.
 * 
 * Based on reSID by Dag Lem.
 * Java port for use in Java-based C64 emulators.
 */
public interface ISIDDefs {
    
    /**
     * SID chip model selection.
     * The 6581 and 8580 have different filter characteristics
     * and some waveform differences.
     */
    public enum chip_model {
        /** Original SID chip (1982), warmer sound, non-linear filter */
        MOS6581,
        /** Revised SID chip (1985), cleaner sound, more linear filter */
        MOS8580
    }
    
    /**
     * Sampling method for audio output generation.
     * Trade-off between quality and CPU usage.
     */
    public enum sampling_method {
        /** Fast sampling, lowest CPU usage, acceptable quality */
        SAMPLE_FAST,
        /** Linear interpolation, better quality, moderate CPU usage */
        SAMPLE_INTERPOLATE,
        /** Band-limited resampling with interpolation, best quality, highest CPU usage */
        SAMPLE_RESAMPLE_INTERPOLATE
    }
    
    // ========================================================================
    // SID register addresses
    // ========================================================================
    
    // Voice 1
    public static final int FREQ_LO_1       = 0x00;
    public static final int FREQ_HI_1       = 0x01;
    public static final int PW_LO_1         = 0x02;
    public static final int PW_HI_1         = 0x03;
    public static final int CONTROL_REG_1   = 0x04;
    public static final int ATTACK_DECAY_1  = 0x05;
    public static final int SUSTAIN_RELEASE_1 = 0x06;
    
    // Voice 2
    public static final int FREQ_LO_2       = 0x07;
    public static final int FREQ_HI_2       = 0x08;
    public static final int PW_LO_2         = 0x09;
    public static final int PW_HI_2         = 0x0A;
    public static final int CONTROL_REG_2   = 0x0B;
    public static final int ATTACK_DECAY_2  = 0x0C;
    public static final int SUSTAIN_RELEASE_2 = 0x0D;
    
    // Voice 3
    public static final int FREQ_LO_3       = 0x0E;
    public static final int FREQ_HI_3       = 0x0F;
    public static final int PW_LO_3         = 0x10;
    public static final int PW_HI_3         = 0x11;
    public static final int CONTROL_REG_3   = 0x12;
    public static final int ATTACK_DECAY_3  = 0x13;
    public static final int SUSTAIN_RELEASE_3 = 0x14;
    
    // Filter and volume
    public static final int FC_LO           = 0x15;
    public static final int FC_HI           = 0x16;
    public static final int RES_FILT        = 0x17;
    public static final int MODE_VOL        = 0x18;
    
    // Read-only registers
    public static final int POTX            = 0x19;
    public static final int POTY            = 0x1A;
    public static final int OSC3            = 0x1B;
    public static final int ENV3            = 0x1C;
    
    // ========================================================================
    // Control register bits
    // ========================================================================
    
    public static final int GATE            = 0x01;
    public static final int SYNC            = 0x02;
    public static final int RING_MOD        = 0x04;
    public static final int TEST            = 0x08;
    public static final int TRIANGLE        = 0x10;
    public static final int SAWTOOTH        = 0x20;
    public static final int PULSE           = 0x40;
    public static final int NOISE           = 0x80;
    
    // ========================================================================
    // Filter mode bits
    // ========================================================================
    
    public static final int FILTER_LP       = 0x10;
    public static final int FILTER_BP       = 0x20;
    public static final int FILTER_HP       = 0x40;
    public static final int VOICE3_OFF      = 0x80;
    
    // ========================================================================
    // Clock frequencies
    // ========================================================================
    
    /** PAL C64 clock frequency in Hz */
    public static final int CLOCK_FREQ_PAL  = 985248;
    
    /** NTSC C64 clock frequency in Hz */
    public static final int CLOCK_FREQ_NTSC = 1022727;
}