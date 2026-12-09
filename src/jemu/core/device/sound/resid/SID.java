package jemu.core.device.sound.resid;

/**
 * ReSID - MOS 6581/8580 SID emulator.
 * 
 * Based on reSID by Dag Lem.
 * This is a cycle-accurate SID emulator that provides high-quality
 * audio output suitable for music playback and demo effects.
 */
public class SID {
    
    // Three voices
    private Voice[] voice = new Voice[3];
    
    // Filter
    private Filter filter;
    
    // External filter (C64 audio output stage)
    private double extFilterVlp;
    private double extFilterVhp;
    private double extFilterW0lp;
    private double extFilterW0hp;
    
    // Chip model
    private ISIDDefs.chip_model model;
    
    // Clock frequency
    private int clockFreq;
    
    // Sample rate
    private int sampleRate;
    
    // Sampling method
    private ISIDDefs.sampling_method samplingMethod;
    
    // Potentiometer values
    private int potX;
    private int potY;
    
    // Bus value (for reading write-only registers)
    private int busValue;
    private int busValueTtl;
    
    // Register values for state save/restore
    private int[] regs = new int[32];
    
    /**
     * Create a new SID emulator.
     */
    public SID() {
        // Create voices
        for (int i = 0; i < 3; i++) {
            voice[i] = new Voice(i);
        }
        
        // Link voices for sync and ring modulation
        voice[0].getWaveformGenerator().setSyncSource(voice[2].getWaveformGenerator());
        voice[0].getWaveformGenerator().setRingModSource(voice[2].getWaveformGenerator());
        voice[1].getWaveformGenerator().setSyncSource(voice[0].getWaveformGenerator());
        voice[1].getWaveformGenerator().setRingModSource(voice[0].getWaveformGenerator());
        voice[2].getWaveformGenerator().setSyncSource(voice[1].getWaveformGenerator());
        voice[2].getWaveformGenerator().setRingModSource(voice[1].getWaveformGenerator());
        
        // Create filter
        filter = new Filter();
        
        // Default settings
        model = ISIDDefs.chip_model.MOS6581;
        clockFreq = ISIDDefs.CLOCK_FREQ_PAL;
        sampleRate = 44100;
        samplingMethod = ISIDDefs.sampling_method.SAMPLE_FAST;
        
        // Initialize external filter
        initExternalFilter();
        
        reset();
    }
    
    /**
     * Initialize external filter coefficients.
     */
    private void initExternalFilter() {
        // High-pass: ~20Hz
        double hpCutoff = 20.0;
        extFilterW0hp = 2.0 * Math.PI * hpCutoff / sampleRate;
        
        // Low-pass: ~16kHz
        double lpCutoff = 16000.0;
        extFilterW0lp = 2.0 * Math.PI * lpCutoff / sampleRate;
        
        // Clamp for stability
        extFilterW0hp = Math.max(0.001, Math.min(0.05, extFilterW0hp));
        extFilterW0lp = Math.max(0.1, Math.min(0.9, extFilterW0lp));
    }
    
    /**
     * Set the chip model.
     */
    public void set_chip_model(ISIDDefs.chip_model model) {
        this.model = model;
        
        for (Voice v : voice) {
            v.setChipModel(model);
        }
        
        filter.setChipModel(model);
    }
    
    /**
     * Set sampling parameters.
     */
    public void set_sampling_parameters(int clockFreq, ISIDDefs.sampling_method method,
                                         int sampleRate, int passFreq, double passLimit) {
        this.clockFreq = clockFreq;
        this.samplingMethod = method;
        this.sampleRate = sampleRate;
        
        filter.setClockFreq(clockFreq);
        initExternalFilter();
    }
    
    /**
     * Reset the SID.
     */
    public void reset() {
        for (Voice v : voice) {
            v.reset();
        }
        
        filter.reset();
        
        extFilterVlp = 0;
        extFilterVhp = 0;
        
        potX = 0xFF;
        potY = 0xFF;
        busValue = 0;
        busValueTtl = 0;
        
        for (int i = 0; i < regs.length; i++) {
            regs[i] = 0;
        }
    }
    
    /**
     * Clock the SID by one cycle.
     */
    public void clock() {
        // Clock all voices
        for (Voice v : voice) {
            v.clock();
        }
        
        // Decay bus value
        if (busValueTtl > 0) {
            busValueTtl--;
        }
    }
    
    /**
     * Clock the SID by multiple cycles.
     */
    public void clock(int cycles) {
        for (int i = 0; i < cycles; i++) {
            clock();
        }
    }
    
    /**
     * Get the current audio output.
     * Returns a 16-bit signed sample.
     */
    public int output() {
        // Get voice outputs
        int v1 = voice[0].output();
        int v2 = voice[1].output();
        int v3 = voice[2].output();
        
        // Process through filter
        int mixedOutput = filter.clock(v1, v2, v3, 0);
        
        // Apply external filter
        mixedOutput = applyExternalFilter(mixedOutput);
        
        // Scale to 16-bit range
        // Voice output is roughly 20-bit, scale down
        mixedOutput = mixedOutput >> 4;
        
        // Clamp to 16-bit signed range
        if (mixedOutput > 32767) mixedOutput = 32767;
        if (mixedOutput < -32768) mixedOutput = -32768;
        
        return mixedOutput;
    }
    
    /**
     * Apply external filter (C64 audio output stage).
     */
    private int applyExternalFilter(int input) {
        // Low-pass
        extFilterVlp += extFilterW0lp * (input - extFilterVlp);
        
        // High-pass (DC blocker)
        double output = extFilterVlp - extFilterVhp;
        extFilterVhp += extFilterW0hp * output;
        
        return (int) output;
    }
    
    /**
     * Write to a SID register.
     */
    public void write(int address, int value) {
        address &= 0x1F;
        value &= 0xFF;
        
        regs[address] = value;
        busValue = value;
        busValueTtl = 0x2000;
        
        switch (address) {
            // Voice 1
            case 0x00:
                voice[0].getWaveformGenerator().writeFreqLo(value);
                break;
            case 0x01:
                voice[0].getWaveformGenerator().writeFreqHi(value);
                break;
            case 0x02:
                voice[0].getWaveformGenerator().writePwLo(value);
                break;
            case 0x03:
                voice[0].getWaveformGenerator().writePwHi(value);
                break;
            case 0x04:
                voice[0].getWaveformGenerator().writeControlReg(value);
                voice[0].getEnvelopeGenerator().writeControlReg(value);
                break;
            case 0x05:
                voice[0].getEnvelopeGenerator().writeAttackDecay(value);
                break;
            case 0x06:
                voice[0].getEnvelopeGenerator().writeSustainRelease(value);
                break;
                
            // Voice 2
            case 0x07:
                voice[1].getWaveformGenerator().writeFreqLo(value);
                break;
            case 0x08:
                voice[1].getWaveformGenerator().writeFreqHi(value);
                break;
            case 0x09:
                voice[1].getWaveformGenerator().writePwLo(value);
                break;
            case 0x0A:
                voice[1].getWaveformGenerator().writePwHi(value);
                break;
            case 0x0B:
                voice[1].getWaveformGenerator().writeControlReg(value);
                voice[1].getEnvelopeGenerator().writeControlReg(value);
                break;
            case 0x0C:
                voice[1].getEnvelopeGenerator().writeAttackDecay(value);
                break;
            case 0x0D:
                voice[1].getEnvelopeGenerator().writeSustainRelease(value);
                break;
                
            // Voice 3
            case 0x0E:
                voice[2].getWaveformGenerator().writeFreqLo(value);
                break;
            case 0x0F:
                voice[2].getWaveformGenerator().writeFreqHi(value);
                break;
            case 0x10:
                voice[2].getWaveformGenerator().writePwLo(value);
                break;
            case 0x11:
                voice[2].getWaveformGenerator().writePwHi(value);
                break;
            case 0x12:
                voice[2].getWaveformGenerator().writeControlReg(value);
                voice[2].getEnvelopeGenerator().writeControlReg(value);
                break;
            case 0x13:
                voice[2].getEnvelopeGenerator().writeAttackDecay(value);
                break;
            case 0x14:
                voice[2].getEnvelopeGenerator().writeSustainRelease(value);
                break;
                
            // Filter
            case 0x15:
                filter.writeFcLo(value);
                break;
            case 0x16:
                filter.writeFcHi(value);
                break;
            case 0x17:
                filter.writeResFilt(value);
                break;
            case 0x18:
                filter.writeModeVol(value);
                break;
        }
    }
    
    /**
     * Read from a SID register.
     */
    public int read(int address) {
        address &= 0x1F;
        
        switch (address) {
            case 0x19: // POTX
                return potX;
            case 0x1A: // POTY
                return potY;
            case 0x1B: // OSC3
                return voice[2].getWaveformGenerator().readOSC();
            case 0x1C: // ENV3
                return voice[2].getEnvelopeGenerator().readENV();
            default:
                // Write-only registers return bus value
                return busValueTtl > 0 ? busValue : 0;
        }
    }
    
    /**
     * Set potentiometer X value.
     */
    public void setPotX(int value) {
        potX = value & 0xFF;
    }
    
    /**
     * Set potentiometer Y value.
     */
    public void setPotY(int value) {
        potY = value & 0xFF;
    }
    
    /**
     * Get a register value (for state save).
     */
    public int getRegister(int reg) {
        return regs[reg & 0x1F];
    }
}