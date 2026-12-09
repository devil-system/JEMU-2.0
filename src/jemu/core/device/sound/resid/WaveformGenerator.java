package jemu.core.device.sound.resid;

/**
 * Waveform Generator emulation with real SID waveform tables.
 */
public class WaveformGenerator {
    
    // 24-bit phase accumulator
    private int accumulator;
    private int prevAccumulator;
    
    // 16-bit frequency
    private int freq;
    
    // 12-bit pulse width
    private int pw;
    
    // Waveform selection (4-bit)
    private int waveform;
    
    // Control bits
    private boolean test;
    private boolean sync;
    private boolean ringMod;
    
    // 23-bit noise shift register
    private int shiftRegister;
    
    // Noise output (cached)
    private int noiseOutput;
    
    // Reference to sync source (previous voice)
    private WaveformGenerator syncSource;
    
    // Ring modulation source
    private WaveformGenerator ringModSource;
    
    // Chip model
    private ISIDDefs.chip_model model;
    
    // Cached waveform output
    private int waveformOutput;
    
    /**
     * Create a new waveform generator.
     */
    public WaveformGenerator() {
        model = ISIDDefs.chip_model.MOS6581;
        reset();
    }
    
    /**
     * Set the chip model (affects waveform tables).
     */
    public void setChipModel(ISIDDefs.chip_model model) {
        this.model = model;
    }
    
    /**
     * Reset the waveform generator.
     */
    public void reset() {
        accumulator = 0;
        prevAccumulator = 0;
        freq = 0;
        pw = 0;
        waveform = 0;
        test = false;
        sync = false;
        ringMod = false;
        shiftRegister = 0x7FFFF8;
        noiseOutput = 0;
        waveformOutput = 0;
    }
    
    /**
     * Set the sync source (for hard sync).
     */
    public void setSyncSource(WaveformGenerator source) {
        this.syncSource = source;
    }
    
    /**
     * Set the ring modulation source.
     */
    public void setRingModSource(WaveformGenerator source) {
        this.ringModSource = source;
    }
    
    /**
     * Write frequency low byte.
     */
    public void writeFreqLo(int value) {
        freq = (freq & 0xFF00) | (value & 0xFF);
    }
    
    /**
     * Write frequency high byte.
     */
    public void writeFreqHi(int value) {
        freq = (freq & 0x00FF) | ((value & 0xFF) << 8);
    }
    
    /**
     * Write pulse width low byte.
     */
    public void writePwLo(int value) {
        pw = (pw & 0xF00) | (value & 0xFF);
    }
    
    /**
     * Write pulse width high byte.
     */
    public void writePwHi(int value) {
        pw = (pw & 0x0FF) | ((value & 0x0F) << 8);
    }
    
    /**
     * Write control register.
     */
    public void writeControlReg(int value) {
        boolean prevTest = test;
        
        waveform = (value >> 4) & 0x0F;
        test = (value & ISIDDefs.TEST) != 0;
        ringMod = (value & ISIDDefs.RING_MOD) != 0;
        sync = (value & ISIDDefs.SYNC) != 0;
        
        // Test bit handling
        if (test) {
            accumulator = 0;
            shiftRegister = 0x7FFFFF;
        } else if (prevTest) {
            shiftRegister = 0x7FFFF8;
        }
    }
    
    /**
     * Clock the waveform generator by one cycle.
     */
    public void clock() {
        prevAccumulator = accumulator;
        
        if (!test) {
            accumulator = (accumulator + freq) & 0xFFFFFF;
            
            // Hard sync
            if (sync && syncSource != null) {
                boolean srcPrevMsb = (syncSource.prevAccumulator & 0x800000) != 0;
                boolean srcCurrMsb = (syncSource.accumulator & 0x800000) != 0;
                
                if (!srcPrevMsb && srcCurrMsb) {
                    accumulator = 0;
                }
            }
            
            // Clock noise on bit 19 transition
            boolean prevBit19 = (prevAccumulator & 0x080000) != 0;
            boolean currBit19 = (accumulator & 0x080000) != 0;
            
            if (!prevBit19 && currBit19) {
                clockNoise();
            }
        }
        
        waveformOutput = generateOutput();
    }
    
    /**
     * Clock the noise shift register.
     */
    private void clockNoise() {
        int bit0 = ((shiftRegister >> 17) ^ (shiftRegister >> 22)) & 1;
        shiftRegister = ((shiftRegister << 1) | bit0) & 0x7FFFFF;
        
        // Update noise output from shift register bits
        noiseOutput = 
            ((shiftRegister & 0x400000) >> 11) |
            ((shiftRegister & 0x100000) >> 10) |
            ((shiftRegister & 0x010000) >> 7) |
            ((shiftRegister & 0x002000) >> 5) |
            ((shiftRegister & 0x000800) >> 4) |
            ((shiftRegister & 0x000080) >> 1) |
            ((shiftRegister & 0x000010) << 1) |
            ((shiftRegister & 0x000004) << 2);
    }
    
    /**
     * Generate the waveform output using real SID lookup tables.
     */
    private int generateOutput() {
        if (test) {
            return 0xFFF;
        }
        
        if (waveform == 0) {
            return 0;
        }
        
        // Get 12-bit phase
        int phase = (accumulator >> 12) & 0xFFF;
        
        // Noise combined with other waveforms produces mostly silence
        if ((waveform & 0x08) != 0 && (waveform & 0x07) != 0) {
            return 0;
        }
        
        int output;
        
        switch (waveform) {
            case 0x1: // Triangle
                output = generateTriangle();
                break;
                
            case 0x2: // Sawtooth
                output = phase;
                break;
                
            case 0x3: // Sawtooth + Triangle (use lookup table)
                output = getWaveformFromTable(waveform, phase);
                break;
                
            case 0x4: // Pulse
                output = (phase >= pw) ? 0xFFF : 0x000;
                break;
                
            case 0x5: // Pulse + Triangle (use lookup table)
                if (phase >= pw) {
                    output = getWaveformFromTable(waveform, generateTriangle());
                } else {
                    output = 0;
                }
                break;
                
            case 0x6: // Pulse + Sawtooth (use lookup table)
                if (phase >= pw) {
                    output = getWaveformFromTable(waveform, phase);
                } else {
                    output = 0;
                }
                break;
                
            case 0x7: // Pulse + Sawtooth + Triangle (use lookup table)
                if (phase >= pw) {
                    output = getWaveformFromTable(waveform, phase);
                } else {
                    output = 0;
                }
                break;
                
            case 0x8: // Noise
                output = noiseOutput;
                break;
                
            default:
                output = 0;
                break;
        }
        
        return output & 0xFFF;
    }
    
    /**
     * Get waveform value from the appropriate lookup table.
     */
    private int getWaveformFromTable(int waveformType, int index) {
        int[] table = RS6581Waves.getWaveformTable(model, waveformType);
        
        if (table != null && index >= 0 && index < 4096) {
            return table[index];
        }
        
        // Fallback: simple AND approximation
        return index;
    }
    
    /**
     * Generate triangle waveform with ring modulation.
     */
    private int generateTriangle() {
        boolean msb = (accumulator & 0x800000) != 0;
        
        // Ring modulation
        if (ringMod && ringModSource != null) {
            boolean srcMsb = (ringModSource.accumulator & 0x800000) != 0;
            msb = msb ^ srcMsb;
        }
        
        int triPhase = (accumulator >> 11) & 0xFFF;
        
        if (msb) {
            return (~triPhase) & 0xFFF;
        } else {
            return triPhase;
        }
    }
    
    /**
     * Get the current 12-bit waveform output.
     */
    public int output() {
        return waveformOutput;
    }
    
    /**
     * Read OSC3 register.
     */
    public int readOSC() {
        return (waveformOutput >> 4) & 0xFF;
    }
    
    /**
     * Get accumulator (for sync detection).
     */
    public int getAccumulator() {
        return accumulator;
    }
}