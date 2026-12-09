package jemu.core.device.sound.resid;

/**
 * SID Filter emulation.
 * 
 * The SID has a programmable state-variable filter that can operate
 * in low-pass, band-pass, high-pass modes or combinations thereof.
 */
public class Filter {
    
    // Filter cutoff frequency (11-bit)
    private int fc;
    
    // Filter resonance (4-bit)
    private int res;
    
    // Filter mode
    private boolean filterLP;
    private boolean filterBP;
    private boolean filterHP;
    private boolean voice3Off;
    
    // Voices routed through filter
    private boolean[] filteredVoice = new boolean[3];
    private boolean filterExternal;
    
    // Master volume (4-bit)
    private int vol;
    
    // State-variable filter state
    private double vhp;
    private double vbp;
    private double vlp;
    
    // Filter coefficients
    private double w0;
    private double q;
    
    // Chip model affects filter curve
    private ISIDDefs.chip_model model;
    
    // Clock frequency for filter calculations
    private int clockFreq;
    
    /**
     * Create a new filter.
     */
    public Filter() {
        model = ISIDDefs.chip_model.MOS6581;
        clockFreq = ISIDDefs.CLOCK_FREQ_PAL;
        reset();
    }
    
    /**
     * Set the chip model.
     */
    public void setChipModel(ISIDDefs.chip_model model) {
        this.model = model;
        updateCoefficients();
    }
    
    /**
     * Set clock frequency.
     */
    public void setClockFreq(int freq) {
        this.clockFreq = freq;
        updateCoefficients();
    }
    
    /**
     * Reset the filter.
     */
    public void reset() {
        fc = 0;
        res = 0;
        filterLP = false;
        filterBP = false;
        filterHP = false;
        voice3Off = false;
        filteredVoice[0] = false;
        filteredVoice[1] = false;
        filteredVoice[2] = false;
        filterExternal = false;
        vol = 0;
        vhp = 0;
        vbp = 0;
        vlp = 0;
        updateCoefficients();
    }
    
    /**
     * Write FC_LO register.
     */
    public void writeFcLo(int value) {
        fc = (fc & 0x7F8) | (value & 0x007);
        updateCoefficients();
    }
    
    /**
     * Write FC_HI register.
     */
    public void writeFcHi(int value) {
        fc = (fc & 0x007) | ((value & 0xFF) << 3);
        updateCoefficients();
    }
    
    /**
     * Write RES_FILT register.
     */
    public void writeResFilt(int value) {
        res = (value >> 4) & 0x0F;
        filteredVoice[0] = (value & 0x01) != 0;
        filteredVoice[1] = (value & 0x02) != 0;
        filteredVoice[2] = (value & 0x04) != 0;
        filterExternal = (value & 0x08) != 0;
        updateCoefficients();
    }
    
    /**
     * Write MODE_VOL register.
     */
    public void writeModeVol(int value) {
        filterLP = (value & ISIDDefs.FILTER_LP) != 0;
        filterBP = (value & ISIDDefs.FILTER_BP) != 0;
        filterHP = (value & ISIDDefs.FILTER_HP) != 0;
        voice3Off = (value & ISIDDefs.VOICE3_OFF) != 0;
        vol = value & 0x0F;
    }
    
    /**
     * Update filter coefficients based on cutoff and resonance.
     */
    private void updateCoefficients() {
        double fCutoff;
        
        if (model == ISIDDefs.chip_model.MOS8580) {
            // 8580: More linear response
            fCutoff = 30.0 + fc * 5.8;
        } else {
            // 6581: Non-linear response
            if (fc < 1024) {
                fCutoff = 200.0 + fc * 0.5;
            } else {
                fCutoff = 200.0 + 512.0 + (fc - 1024) * 5.5;
            }
        }
        
        // Limit to reasonable range
        double maxFc = clockFreq * 0.45;
        if (fCutoff < 20) fCutoff = 20;
        if (fCutoff > maxFc) fCutoff = maxFc;
        
        // Calculate w0 = 2*pi*fc/fs
        w0 = 2.0 * Math.PI * fCutoff / clockFreq;
        if (w0 > 0.45) w0 = 0.45;
        
        // Calculate Q from resonance
        double resonance;
        if (model == ISIDDefs.chip_model.MOS8580) {
            resonance = 0.707 + res * 0.055;
        } else {
            resonance = 0.707 + res * 0.09;
        }
        q = 1.0 / resonance;
    }
    
    /**
     * Clock the filter and process audio.
     * 
     * @param v1 Voice 1 output
     * @param v2 Voice 2 output
     * @param v3 Voice 3 output
     * @param ext External audio input
     * @return Filtered and mixed output
     */
    public int clock(int v1, int v2, int v3, int ext) {
        // Separate filtered and unfiltered signals
        double filteredInput = 0;
        int unfilteredOutput = 0;
        
        // Voice 1
        if (filteredVoice[0]) {
            filteredInput += v1;
        } else {
            unfilteredOutput += v1;
        }
        
        // Voice 2
        if (filteredVoice[1]) {
            filteredInput += v2;
        } else {
            unfilteredOutput += v2;
        }
        
        // Voice 3
        if (voice3Off) {
            // Voice 3 muted from output (but still readable via OSC3/ENV3)
        } else if (filteredVoice[2]) {
            filteredInput += v3;
        } else {
            unfilteredOutput += v3;
        }
        
        // External input
        if (filterExternal) {
            filteredInput += ext;
        } else {
            unfilteredOutput += ext;
        }
        
        // Apply state-variable filter
        double filteredOutput = 0;
        
        if (filterLP || filterBP || filterHP) {
            // Run filter
            vhp = filteredInput - vlp - q * vbp;
            vbp += w0 * vhp;
            vlp += w0 * vbp;
            
            // Mix filter outputs
            if (filterLP) filteredOutput += vlp;
            if (filterBP) filteredOutput += vbp;
            if (filterHP) filteredOutput += vhp;
        } else {
            filteredOutput = filteredInput;
        }
        
        // Mix and apply volume
        int output = (int)(filteredOutput + unfilteredOutput);
        output = (output * vol) >> 4;
        
        return output;
    }
    
    /**
     * Get the master volume.
     */
    public int getVolume() {
        return vol;
    }
    
    /**
     * Check if voice 3 is muted.
     */
    public boolean isVoice3Off() {
        return voice3Off;
    }
}