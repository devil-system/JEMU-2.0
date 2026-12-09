package jemu.core.device.sound.resid;

/**
 * Envelope Generator (ADSR) emulation.
 * 
 * The envelope generator controls the amplitude of each voice over time,
 * creating the Attack-Decay-Sustain-Release (ADSR) envelope.
 */
public class EnvelopeGenerator {
    
    // Envelope states
    private static final int ATTACK  = 0;
    private static final int DECAY_SUSTAIN = 1;
    private static final int RELEASE = 2;
    
    // Rate counter periods for ADSR timing
    // These values determine how fast the envelope changes
    private static final int[] RATE_COUNTER_PERIOD = {
        9,      //   2ms
        32,     //   8ms
        63,     //  16ms
        95,     //  24ms
        149,    //  38ms
        220,    //  56ms
        267,    //  68ms
        313,    //  80ms
        392,    // 100ms
        977,    // 250ms
        1954,   // 500ms
        3126,   // 800ms
        3907,   //   1s
        11720,  //   3s
        19532,  //   5s
        31251   //   8s
    };
    
    // Sustain levels (4-bit value expanded to 8-bit)
    private static final int[] SUSTAIN_LEVEL = {
        0x00, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77,
        0x88, 0x99, 0xAA, 0xBB, 0xCC, 0xDD, 0xEE, 0xFF
    };
    
    // Current envelope state
    private int state;
    
    // ADSR register values (4-bit each)
    private int attack;
    private int decay;
    private int sustain;
    private int release;
    
    // Gate bit
    private boolean gate;
    
    // Rate counter for ADSR timing
    private int rateCounter;
    private int ratePeriod;
    
    // Exponential counter for decay/release curve
    private int exponentialCounter;
    private int exponentialCounterPeriod;
    
    // 8-bit envelope output (0-255)
    private int envelopeCounter;
    
    // Hold zero flag (envelope stuck at zero bug)
    private boolean holdZero;
    
    // Pipeline for ADSR delay bug
    private int envelopePipeline;
    
    /**
     * Create a new envelope generator.
     */
    public EnvelopeGenerator() {
        reset();
    }
    
    /**
     * Reset the envelope generator to initial state.
     */
    public void reset() {
        state = RELEASE;
        attack = 0;
        decay = 0;
        sustain = 0;
        release = 0;
        gate = false;
        rateCounter = 0;
        ratePeriod = RATE_COUNTER_PERIOD[release];
        exponentialCounter = 0;
        exponentialCounterPeriod = 1;
        envelopeCounter = 0;
        holdZero = true;
        envelopePipeline = 0;
    }
    
    /**
     * Write to the control register (gate bit).
     */
    public void writeControlReg(int control) {
        boolean gateNext = (control & ISIDDefs.GATE) != 0;
        
        // Gate bit 0 -> 1: Start attack phase
        if (!gate && gateNext) {
            state = ATTACK;
            ratePeriod = RATE_COUNTER_PERIOD[attack];
            holdZero = false;
        }
        // Gate bit 1 -> 0: Start release phase
        else if (gate && !gateNext) {
            state = RELEASE;
            ratePeriod = RATE_COUNTER_PERIOD[release];
        }
        
        gate = gateNext;
    }
    
    /**
     * Write to Attack/Decay register.
     */
    public void writeAttackDecay(int value) {
        attack = (value >> 4) & 0x0F;
        decay = value & 0x0F;
        
        if (state == ATTACK) {
            ratePeriod = RATE_COUNTER_PERIOD[attack];
        } else if (state == DECAY_SUSTAIN) {
            ratePeriod = RATE_COUNTER_PERIOD[decay];
        }
    }
    
    /**
     * Write to Sustain/Release register.
     */
    public void writeSustainRelease(int value) {
        sustain = (value >> 4) & 0x0F;
        release = value & 0x0F;
        
        if (state == RELEASE) {
            ratePeriod = RATE_COUNTER_PERIOD[release];
        }
    }
    
    /**
     * Clock the envelope generator by one cycle.
     */
    public void clock() {
        // Check for ADSR pipeline delay bug
        if (envelopePipeline != 0) {
            --envelopePipeline;
            return;
        }
        
        // Increment rate counter
        if (++rateCounter >= ratePeriod) {
            rateCounter = 0;
            
            // Update envelope based on state
            switch (state) {
                case ATTACK:
                    // Attack: linear increase
                    if (++envelopeCounter == 0xFF) {
                        state = DECAY_SUSTAIN;
                        ratePeriod = RATE_COUNTER_PERIOD[decay];
                    }
                    break;
                    
                case DECAY_SUSTAIN:
                    // Decay: exponential decrease to sustain level
                    if (!holdZero) {
                        if (++exponentialCounter == exponentialCounterPeriod) {
                            exponentialCounter = 0;
                            
                            if (envelopeCounter > SUSTAIN_LEVEL[sustain]) {
                                --envelopeCounter;
                            }
                            
                            updateExponentialCounterPeriod();
                        }
                    }
                    break;
                    
                case RELEASE:
                    // Release: exponential decrease to zero
                    if (!holdZero) {
                        if (++exponentialCounter == exponentialCounterPeriod) {
                            exponentialCounter = 0;
                            
                            if (envelopeCounter > 0) {
                                --envelopeCounter;
                            }
                            
                            updateExponentialCounterPeriod();
                            
                            if (envelopeCounter == 0) {
                                holdZero = true;
                            }
                        }
                    }
                    break;
            }
        }
    }
    
    /**
     * Update the exponential counter period based on envelope level.
     * This creates the characteristic SID exponential decay/release curve.
     */
    private void updateExponentialCounterPeriod() {
        if (envelopeCounter >= 93) {
            exponentialCounterPeriod = 1;
        } else if (envelopeCounter >= 54) {
            exponentialCounterPeriod = 2;
        } else if (envelopeCounter >= 26) {
            exponentialCounterPeriod = 4;
        } else if (envelopeCounter >= 14) {
            exponentialCounterPeriod = 8;
        } else if (envelopeCounter >= 6) {
            exponentialCounterPeriod = 16;
        } else {
            exponentialCounterPeriod = 30;
        }
    }
    
    /**
     * Get the current 8-bit envelope output.
     */
    public int output() {
        return envelopeCounter;
    }
    
    /**
     * Read ENV3 register (for voice 3).
     */
    public int readENV() {
        return envelopeCounter;
    }
}