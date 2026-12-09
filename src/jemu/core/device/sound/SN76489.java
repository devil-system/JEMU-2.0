package jemu.core.device.sound;

/**
 * Texas Instruments SN76489 Sound Generator Emulation.
 * 
 * Improved version based on B-em emulator reference implementation.
 * 
 * Channel mapping (B-em style):
 * - Channel 0: Noise
 * - Channels 1-3: Tone generators
 */
public class SN76489 extends SoundDevice implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters = new jemu.core.device.RegisterBusActivity();
    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() { return boardRegisters; }


    // ======================================================================
    // Constants
    // ======================================================================

    /** Number of tone channels */
    protected static final int TONE_CHANNELS = 3;

    /** Total channels (1 noise + 3 tone) */
    protected static final int TOTAL_CHANNELS = 4;

    /** Noise channel index (B-em uses 0 for noise) */
    protected static final int NOISE_CH = 0;

    /** 
     * Latch shift for internal precision.
     * B-em uses << 6 for finer granularity in counters.
     */
    protected static final int LATCH_SHIFT = 6;

    /** Initial state of the noise shift register (15-bit LFSR) */
    protected static final int NOISE_SHIFT_REGISTER_INIT = 0x4000;

    /** Width of the noise shift register in bits */
    protected static final int NOISE_SR_WIDTH = 15;

    /** Number of steps in the waveform table */
    protected static final int WAVE_STEPS = 32;

    // ======================================================================
    // Volume table (logarithmic, B-em style)
    // ======================================================================

    /**
     * Volume lookup table using logarithmic scaling.
     * Index 0 = silence, index 15 = maximum volume (inverted from register).
     * Values match B-em's volslog table.
     */
    protected static final float[] VOLUME_TABLE = {
        0.00000f, 0.59715f, 0.75180f, 0.94650f,
        1.19145f, 1.50000f, 1.88835f, 2.37735f,
        2.99295f, 3.76785f, 4.74345f, 5.97165f,
        7.51785f, 9.46440f, 11.9194f, 15.0000f
    };

    // ======================================================================
    // Waveform tables
    // ======================================================================

    /** Current waveform index (0-4) */
    protected int currentWaveform = 0;

    /** Waveform tables - 5 different waveforms with 32 samples each */
    protected static final short[][] WAVEFORMS = {
        // Waveform 0: Square wave
        {
            127,  127,  127,  127,  127,  127,  127,  127,
            127,  127,  127,  127,  127,  127,  127,  127,
           -127, -127, -127, -127, -127, -127, -127, -127,
           -127, -127, -127, -127, -127, -127, -127, -127
        },
        // Waveform 1: Sawtooth
        {
           -120, -112, -104, -96, -88, -80, -72, -64,
            -56,  -48,  -40, -32, -24, -16,  -8,   0,
              8,   16,   24,  32,  40,  48,  56,  64,
             72,   80,   88,  96, 104, 112, 120, 127
        },
        // Waveform 2: Triangle
        {
             16,  32,  48,  64,  80,  96,  112,  127,
            112,  96,  80,  64,  48,  32,   16,    0,
            -16, -32, -48, -64, -80, -96, -112, -127,
           -112, -96, -80, -64, -48, -32,  -16,    0
        },
        // Waveform 3: Sine approximation
        {
              0,  24,  48,  70,  89,  105,  117,  124,
            126, 124, 117, 105,  89,   70,   48,   24,
              0, -24, -48, -70, -89, -105, -117, -124,
           -126,-124,-117,-105, -90,  -70,  -48,  -25
        },
        // Waveform 4: Variable duty cycle (updated dynamically)
        {
            127,  127,  127,  127,  127,  127,  127,  127,
            127,  127,  127,  127,  127,  127,  127,  127,
           -127, -127, -127, -127, -127, -127, -127, -127,
           -127, -127, -127, -127, -127, -127, -127, -127
        }
    };

    /** Current mutable waveform for variable duty cycle */
    protected short[] variableWaveform = new short[WAVE_STEPS];

    // ======================================================================
    // Registers and state (B-em naming convention)
    // ======================================================================

    /** Frequency register low nibble (channels 0-3, but 0 is noise mode) */
    protected int[] freqLo = new int[TOTAL_CHANNELS];

    /** Frequency register high 6 bits */
    protected int[] freqHi = new int[TOTAL_CHANNELS];

    /** 
     * Latch values (period << LATCH_SHIFT for precision).
     * Channel 0 = noise, Channels 1-3 = tone
     */
    protected int[] latch = new int[TOTAL_CHANNELS];

    /** Volume registers (0=off, 15=max - inverted from chip register) */
    protected int[] volume = new int[TOTAL_CHANNELS];

    /** Phase counters (count down) */
    protected int[] counter = new int[TOTAL_CHANNELS];

    /** Waveform position (0-31 for tone channels) */
    protected int[] wavePos = new int[TOTAL_CHANNELS];

    /** Last tone channel written to (for DATA byte without LATCH) */
    protected int lastTone = 1;

    /** First data byte (LATCH byte) for subsequent DATA bytes */
    protected int firstData = 0;

    /** Noise control register (bits 0-1: rate, bit 2: white noise) */
    protected int noiseControl = 0;

    /** Noise shift register (15-bit LFSR) */
    protected int noiseShift = NOISE_SHIFT_REGISTER_INIT;

    /** Clock speed in Hz (e.g., 4000000 for 4MHz) */
    protected int clockSpeed = 4000000;

    /** Clock cycles per audio sample */
    protected int cyclesPerSample = 128;

    /** Accumulated cycles for sample generation */
    protected int cycleAccumulator = 0;

    // Variable duty cycle animation
    protected int rectPos = 0;
    protected int rectDir = 0;
    protected int rectCounter = 0;
    protected static final int RECT_UPDATE_INTERVAL = 2496;

    // ======================================================================
    // Constructor
    // ======================================================================

    public SN76489() {
        super("Texas Instruments SN76489 Sound Generator");
        player = SoundUtil.getSoundPlayer(false);
        player.setFormat(SoundUtil.UPCM8);
        
        // Initialize variable waveform
        System.arraycopy(WAVEFORMS[4], 0, variableWaveform, 0, WAVE_STEPS);
        
        reset();
    }

    // ======================================================================
    // Configuration
    // ======================================================================

    /**
     * Set the input clock speed (the BBC feeds 4MHz to the SN76489).
     * This is used to calculate the cycles per sample ratio.
     *
     * @param speed Clock speed in Hz
     */
    public void setClockSpeed(int speed) {
        this.clockSpeed = speed;
        // Recalculate cycles per sample based on clock speed
        // Assuming ~31250 Hz sample rate: 4000000 / 31250 ? 128
        this.cyclesPerSample = speed / 31250;
        if (this.cyclesPerSample < 1) {
            this.cyclesPerSample = 1;
        }
    }

    /**
     * Set the cycles per audio sample directly.
     * Alternative to setClockSpeed for direct control.
     */
    public void setCyclesPerSample(int cycles) {
        this.cyclesPerSample = cycles;
    }

    /**
     * Set the current waveform (0-4).
     * 0 = Square, 1 = Sawtooth, 2 = Triangle, 3 = Sine, 4 = Variable
     */
    public void setWaveform(int waveform) {
        this.currentWaveform = Math.max(0, Math.min(4, waveform));
    }

    // ======================================================================
    // Reset
    // ======================================================================

    @Override
    public void reset() {
        // Initialize latches to maximum period
        for (int i = 0; i < TOTAL_CHANNELS; i++) {
            latch[i] = 0x3FF << LATCH_SHIFT;
            freqLo[i] = 0;
            freqHi[i] = 0;
            wavePos[i] = 0;
        }

        // Noise channel silent, tone channels at mid volume
        volume[0] = 0;
        volume[1] = 8;
        volume[2] = 8;
        volume[3] = 8;

        // Randomize initial counter positions for tone channels
        // This prevents phase alignment artifacts
        counter[0] = 0;
        counter[1] = (int)(Math.random() * 0x3FF) << LATCH_SHIFT;
        counter[2] = (int)(Math.random() * 0x3FF) << LATCH_SHIFT;
        counter[3] = (int)(Math.random() * 0x3FF) << LATCH_SHIFT;

        lastTone = 1;
        firstData = 0;
        noiseControl = 3;
        noiseShift = NOISE_SHIFT_REGISTER_INIT;

        rectPos = 0;
        rectDir = 0;
        rectCounter = 0;
        cycleAccumulator = 0;
    }
    
    public void resetVolume(){        
        volume[0] = 0;
        volume[1] = 0;
        volume[2] = 0;
        volume[3] = 0;
    }

    // ======================================================================
    // Register access
    // ======================================================================

    @Override
    public int readPort(int port) {
        return 0xff; // Write-only chip
    }

    /**
     * Write a data byte to the SN76489.
     * 
     * Matches B-em's sn_write() function behavior.
     */
    @Override
    public void writePort(int port, int value) {
        boardRegisters.transfer(-1);
        value &= 0xff;

        if ((value & 0x80) != 0) {
            // LATCH/DATA byte
            firstData = value;
            
            switch (value & 0x70) {
                case 0x00: // Tone 3 frequency low
                    freqLo[3] = value & 0x0F;
                    latch[3] = (freqLo[3] | (freqHi[3] << 4)) << LATCH_SHIFT;
                    lastTone = 3;
                    break;
                    
                case 0x10: // Tone 3 volume
                    volume[3] = 0x0F - (value & 0x0F);
                    break;
                    
                case 0x20: // Tone 2 frequency low
                    freqLo[2] = value & 0x0F;
                    latch[2] = (freqLo[2] | (freqHi[2] << 4)) << LATCH_SHIFT;
                    lastTone = 2;
                    break;
                    
                case 0x30: // Tone 2 volume
                    volume[2] = 0x0F - (value & 0x0F);
                    break;
                    
                case 0x40: // Tone 1 frequency low
                    freqLo[1] = value & 0x0F;
                    latch[1] = (freqLo[1] | (freqHi[1] << 4)) << LATCH_SHIFT;
                    lastTone = 1;
                    break;
                    
                case 0x50: // Tone 1 volume
                    volume[1] = 0x0F - (value & 0x0F);
                    break;
                    
                case 0x60: // Noise control
                    writeNoiseRegister(value & 0x0F);
                    break;
                    
                case 0x70: // Noise volume
                    volume[0] = 0x0F - (value & 0x0F);
                    break;
            }
        } else {
            // DATA byte - continuation of previous LATCH
            if ((firstData & 0x70) == 0x60) {
                // Noise register continuation
                writeNoiseRegister(value & 0x0F);
                return;
            }
            
            // Tone frequency high bits
            freqHi[lastTone] = value & 0x3F;
            int freq = freqLo[lastTone] | (freqHi[lastTone] << 4);
            
            // If noise is tracking tone 1 and we just updated tone 1
            if ((noiseControl & 3) == 3 && lastTone == 1) {
                latch[0] = freq << LATCH_SHIFT;
            }
            
            latch[lastTone] = freq << LATCH_SHIFT;
            counter[lastTone] = 0; // Reset counter on frequency change
        }
    }

    /**
     * Write to the noise control register.
     */
    protected void writeNoiseRegister(int value) {
        // Reset shift register
        noiseShift = NOISE_SHIFT_REGISTER_INIT;
        
        // Reset counter if rate changed
        if ((value & 3) != (noiseControl & 3)) {
            counter[0] = 0;
        }
        
        noiseControl = value;
        
        // Set noise period based on rate bits
        int rate = value & 3;
        if (rate == 3) {
            // Track tone channel 1 period
            latch[0] = latch[1];
        } else {
            // Fixed periods: 0x400, 0x800, 0x1000 (before << LATCH_SHIFT)
            latch[0] = (0x400 << rate) << LATCH_SHIFT;
        }
    }

    // ======================================================================
    // Audio Generation
    // ======================================================================

    /**
     * Generate one audio sample. Called at sample rate (e.g., 31250 Hz).
     * 
     * This method matches B-em's sn_fillbuf() inner loop.
     */
    public int generateSample() {
        int sample = 0;

        // Process tone channels 1-3
        for (int ch = 1; ch <= 3; ch++) {
            if (latch[ch] > 256) {
                // Normal frequency - use waveform
                short[] wave = (currentWaveform == 4) ? variableWaveform : WAVEFORMS[currentWaveform];
                sample += (int)(wave[wavePos[ch]] * VOLUME_TABLE[volume[ch]]);
            } else {
                // Very high frequency - output constant
                sample += (int)(VOLUME_TABLE[volume[ch]] * 127);
            }

            // Update counter and waveform position
            counter[ch] -= 2048;
            while (counter[ch] < 0 && latch[ch] > 0) {
                counter[ch] += latch[ch];
                wavePos[ch] = (wavePos[ch] + 1) & (WAVE_STEPS - 1);
            }
        }

        // Process noise channel (channel 0)
        boolean whiteNoise = (noiseControl & 4) != 0;
        
        if (!whiteNoise && currentWaveform == 4) {
            // Periodic noise with variable waveform
            sample += (int)(variableWaveform[wavePos[0] & (WAVE_STEPS - 1)] * VOLUME_TABLE[volume[0]]);
        } else {
            // Standard noise output based on shift register
            int noiseOut = ((noiseShift & 1) ^ 1) * 127 * 2;
            sample += (int)(noiseOut * VOLUME_TABLE[volume[0]]);
        }

        // Update noise counter and shift register
        counter[0] -= 128;
        while (counter[0] < 0 && latch[0] > 0) {
            counter[0] += latch[0] * 2;
            
            if (!whiteNoise) {
                // Periodic noise
                if ((noiseShift & 1) != 0) {
                    noiseShift |= 0x8000;
                }
                noiseShift >>= 1;
            } else {
                // White noise - XOR bits 0 and 1
                int feedback = ((noiseShift & 1) ^ ((noiseShift >> 1) & 1));
                if (feedback != 0) {
                    noiseShift |= 0x8000;
                }
                noiseShift >>= 1;
            }
            
            wavePos[0]++;
        }

        // Wrap noise waveform position
        if (!whiteNoise) {
            while (wavePos[0] >= 30) {
                wavePos[0] -= 30;
            }
        } else {
            wavePos[0] &= 0x7FFF;
        }

        // Update variable duty cycle waveform
        rectCounter++;
        if (rectCounter >= RECT_UPDATE_INTERVAL) {
            rectCounter = 0;
            updateVariableWaveform();
        }

        return sample;
    }

    /**
     * Update the variable duty cycle waveform.
     */
    protected void updateVariableWaveform() {
        if (rectDir == 0) {
            rectPos++;
            if (rectPos >= 30) {
                rectDir = 1;
            }
        } else {
            rectPos--;
            if (rectPos <= 1) {
                rectDir = 0;
            }
        }

        // Update waveform
        for (int c = 0; c < rectPos; c++) {
            variableWaveform[c] = 127;
        }
        for (int c = rectPos; c < WAVE_STEPS; c++) {
            variableWaveform[c] = -127;
        }
    }

    // ======================================================================
    // Cycle-based interface
    // ======================================================================

    /**
     * Process clock cycles and generate audio samples.
     * 
     * @param cycles Number of input clock cycles
     */
    public void cycle(int cycles) {
        cycleAccumulator += cycles;
        
        while (cycleAccumulator >= cyclesPerSample) {
            cycleAccumulator -= cyclesPerSample;
            writeAudio();
        }
    }

    @Override
    public void cycle() {
        cycle(1);
    }

    /**
     * Write the current audio sample to the sound player.
     */
    public void writeAudio() {
        if (player != null) {
            int sample = generateSample();
            
            // Scale and convert to unsigned 8-bit
            // Sample range is approximately -8000 to +8000
            // Scale to 0-255 centered at 128
            sample = (sample / 64) + 128;
            
            // Clamp
            if (sample < 0) sample = 0;
            if (sample > 255) sample = 255;
            
            player.writeMono(sample);
        }
    }

    // ======================================================================
    // Debugging
    // ======================================================================

    /**
     * Get channel state for debugging.
     */
    public String getChannelState(int channel) {
        if (channel == 0) {
            return String.format(
                "Noise:  rate=%d white=%b vol=%d SR=%04X latch=%d",
                noiseControl & 3, (noiseControl & 4) != 0, 
                volume[0], noiseShift, latch[0] >> LATCH_SHIFT
            );
        } else {
            int freq = freqLo[channel] | (freqHi[channel] << 4);
            return String.format(
                "Tone %d: freq=%03X vol=%d pos=%d counter=%d",
                channel, freq, volume[channel], 
                wavePos[channel], counter[channel]
            );
        }
    }

    /**
     * Get all channel states for debugging.
     */
    public String getAllChannelStates() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < TOTAL_CHANNELS; i++) {
            sb.append(getChannelState(i)).append("\n");
        }
        return sb.toString();
    }
}