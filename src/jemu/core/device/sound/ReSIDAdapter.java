package jemu.core.device.sound;

import jemu.core.device.sound.resid.ISIDDefs;
import jemu.core.device.sound.resid.SID;
import jemu.core.device.sound.resid.ISIDDefs.sampling_method;

/**
 * ReSID-based SID emulation adapter.
 * 
 * ReSID is a cycle-accurate SID emulator originally written in C++
 * and ported to Java. It provides the most accurate SID emulation
 * available, based on detailed analysis of real SID chips.
 * 
 * This adapter wraps ReSID to work with the jemu sound system.
 */
public class ReSIDAdapter extends SoundDevice {
    
    public static final int PAL_CLOCK  = 985248;
    public static final int NTSC_CLOCK = 1022727;
    
    /** The underlying ReSID emulator */
    private SID resid;
    
    /** Clock frequency */
    private int clockSpeed;
    
    /** Sample rate for audio output */
    private int sampleRate;
    
    /** Cycles per sample (fixed-point for accuracy) */
    private long cyclesPerSampleFixed;
    private long cycleAccumulator;
    private static final int FIXED_POINT_BITS = 16;
    private static final long FIXED_POINT_ONE = 1L << FIXED_POINT_BITS;
    
    /** Audio output buffer */
    private short[] sampleBuffer;
    private int sampleBufferPos;
    private static final int SAMPLE_BUFFER_SIZE = 8192;
    
    /** Cycle counter for ReSID clocking */
    private long lastCycles;
    private long currentCycles;
    
    /** Output accumulator for averaging */
    private long outputAccumulator;
    private int outputCount;
    
    /** Is this an 8580 chip? */
    private boolean is8580;
    
    /**
     * Create a new ReSID adapter with PAL clock.
     */
    public ReSIDAdapter() {
        this(PAL_CLOCK, false);
    }
    
    /**
     * Create a new ReSID adapter.
     * 
     * @param clockSpeed Clock frequency (PAL_CLOCK or NTSC_CLOCK)
     */
    public ReSIDAdapter(int clockSpeed) {
        this(clockSpeed, false);
    }
    
    /**
     * Create a new ReSID adapter.
     * 
     * @param clockSpeed Clock frequency (PAL_CLOCK or NTSC_CLOCK)
     * @param is8580 true for 8580 chip model
     */
    public ReSIDAdapter(int clockSpeed, boolean is8580) {
        super("ReSID");
        this.clockSpeed = clockSpeed;
        this.is8580 = is8580;
        
        // Initialize ReSID
        resid = new SID();
        
        // Set chip model
        if (is8580) {
            resid.set_chip_model(ISIDDefs.chip_model.MOS8580);
        } else {
            resid.set_chip_model(ISIDDefs.chip_model.MOS6581);
        }
        
        // Get sound player
        player = SoundUtil.getSoundPlayer(false);
        
        if (player != null) {
            sampleRate = player.getSampleRate();
        } else {
            sampleRate = 44100;
        }
        
        // Configure ReSID sampling
        // SAMPLE_FAST is fastest, SAMPLE_RESAMPLE_INTERPOLATE is highest quality
        resid.set_sampling_parameters(
            clockSpeed,
            sampling_method.SAMPLE_FAST,  // or SAMPLE_INTERPOLATE for better quality
            sampleRate,
            -1,     // Pass band limit (-1 = default)
            0.97    // Pass band limit ratio
        );
        
        // Calculate cycles per sample
        cyclesPerSampleFixed = ((long) clockSpeed << FIXED_POINT_BITS) / sampleRate;
        
        // Initialize buffers
        sampleBuffer = new short[SAMPLE_BUFFER_SIZE];
        sampleBufferPos = 0;
        
        reset();
    }
    
    @Override
    public SoundPlayer getSoundPlayer() {
        return player;
    }
    
    /**
     * Set the clock speed.
     */
    public void setClockSpeed(int speed) {
        this.clockSpeed = speed;
        cyclesPerSampleFixed = ((long) clockSpeed << FIXED_POINT_BITS) / sampleRate;
        
        resid.set_sampling_parameters(
            clockSpeed,
            sampling_method.SAMPLE_FAST,
            sampleRate,
            -1,
            0.97
        );
    }
    
    /**
     * Set the chip model (6581 or 8580).
     */
    public void setModel8580(boolean is8580) {
        this.is8580 = is8580;
        if (is8580) {
            resid.set_chip_model(ISIDDefs.chip_model.MOS8580);
        } else {
            resid.set_chip_model(ISIDDefs.chip_model.MOS6581);
        }
    }
    
    /**
     * Check if using 8580 model.
     */
    public boolean isModel8580() {
        return is8580;
    }
    
    /**
     * Set the sampling method for quality/performance tradeoff.
     * 
     * @param method SAMPLE_FAST, SAMPLE_INTERPOLATE, or SAMPLE_RESAMPLE_INTERPOLATE
     */
    public void setSamplingMethod(sampling_method method) {
        resid.set_sampling_parameters(
            clockSpeed,
            method,
            sampleRate,
            -1,
            0.97
        );
    }
    
    @Override
    public void reset() {
        resid.reset();
        cycleAccumulator = 0;
        lastCycles = 0;
        currentCycles = 0;
        outputAccumulator = 0;
        outputCount = 0;
        sampleBufferPos = 0;
    }
    
    /**
     * Write to a SID register.
     * 
     * @param address Register address (0x00-0x1F)
     * @param value Value to write (0x00-0xFF)
     */
    public void writePort(int address, int value) {
        resid.write(address & 0x1f, value & 0xff);
    }
    
    /**
     * Read from a SID register.
     * 
     * @param address Register address (0x00-0x1F)
     * @return Register value
     */
    public int readPort(int address) {
        return resid.read(address & 0x1f);
    }
    
    /**
     * Execute one clock cycle.
     */
    public void cycle() {
        // Clock ReSID
        resid.clock();
        currentCycles++;
        
        // Check if it's time to generate a sample
        cycleAccumulator += FIXED_POINT_ONE;
        
        if (cycleAccumulator >= cyclesPerSampleFixed) {
            cycleAccumulator -= cyclesPerSampleFixed;
            generateSample();
        }
    }
    
    /**
     * Execute multiple clock cycles.
     * 
     * @param cycles Number of cycles to execute
     */
    public void clock(int cycles) {
        for (int i = 0; i < cycles; i++) {
            cycle();
        }
    }
    
    /**
     * Alternative: Clock a batch of cycles and generate samples.
     * This is more efficient for large cycle counts.
     * 
     * @param cycles Number of cycles to execute
     */
    public void clockBatch(int cycles) {
        // Clock ReSID for all cycles at once
        for (int i = 0; i < cycles; i++) {
            resid.clock();
        }
        currentCycles += cycles;
        
        // Generate samples
        cycleAccumulator += (long) cycles << FIXED_POINT_BITS;
        
        while (cycleAccumulator >= cyclesPerSampleFixed) {
            cycleAccumulator -= cyclesPerSampleFixed;
            generateSample();
        }
    }
    
    /**
     * Generate one audio sample from ReSID.
     */
    protected void generateSample() {
        // Get output from ReSID (16-bit signed)
        int sample = resid.output();
        
        // Accumulate for averaging
        outputAccumulator += sample;
        outputCount++;
    }
    
    /**
     * Write accumulated audio to the sound player.
     */
    public void writeAudio() {
        if (player == null) return;
        
        int sample;
        
        if (outputCount > 0) {
            sample = (int)(outputAccumulator / outputCount);
            outputAccumulator = 0;
            outputCount = 0;
        } else {
            // Get a fresh sample if none accumulated
            sample = resid.output();
        }
        
        // ReSID outputs 16-bit signed (-32768 to 32767)
        // Convert to unsigned 8-bit for sound player (0-255)
        int out = (sample >> 8) + 128;
        out = Math.max(0, Math.min(255, out));
        
        player.writeMono(out);
    }
    
    /**
     * Get debug state for a voice.
     */
    public String getVoiceState(int voiceNum) {
        // ReSID doesn't expose voice state directly,
        // so we just return basic info
        return String.format("ReSID V%d (use ReSID debug for details)", voiceNum);
    }
    
    /**
     * Get the underlying ReSID instance for advanced access.
     */
    public SID getReSID() {
        return resid;
    }
}