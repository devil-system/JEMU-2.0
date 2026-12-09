package jemu.core.device.sound;

import jemu.core.device.*;

/**
 * Accurate MOS 6581/8580 SID emulation with STEREO output.
 * Based on analysis from reSID by Dag Lem.
 * 
 * Stereo panning:
 *   Voice 0 -> Left (100%)
 *   Voice 1 -> Center (50% L, 50% R)
 *   Voice 2 -> Right (100%)
 */
public class SIDStereo extends SoundDevice {
  
  public static final int PAL_CLOCK  = 985248;
  public static final int NTSC_CLOCK = 1022727;
  
  // Register offsets
  public static final int V1_FREQ_LO    = 0x00;
  public static final int V1_FREQ_HI    = 0x01;
  public static final int V1_PW_LO      = 0x02;
  public static final int V1_PW_HI      = 0x03;
  public static final int V1_CONTROL    = 0x04;
  public static final int V1_ATTACK_DECAY = 0x05;
  public static final int V1_SUSTAIN_RELEASE = 0x06;
  
  public static final int V2_FREQ_LO    = 0x07;
  public static final int V2_FREQ_HI    = 0x08;
  public static final int V2_PW_LO      = 0x09;
  public static final int V2_PW_HI      = 0x0A;
  public static final int V2_CONTROL    = 0x0B;
  public static final int V2_ATTACK_DECAY = 0x0C;
  public static final int V2_SUSTAIN_RELEASE = 0x0D;
  
  public static final int V3_FREQ_LO    = 0x0E;
  public static final int V3_FREQ_HI    = 0x0F;
  public static final int V3_PW_LO      = 0x10;
  public static final int V3_PW_HI      = 0x11;
  public static final int V3_CONTROL    = 0x12;
  public static final int V3_ATTACK_DECAY = 0x13;
  public static final int V3_SUSTAIN_RELEASE = 0x14;
  
  public static final int FC_LO         = 0x15;
  public static final int FC_HI         = 0x16;
  public static final int RES_FILT      = 0x17;
  public static final int MODE_VOL      = 0x18;
  
  public static final int POTX          = 0x19;
  public static final int POTY          = 0x1A;
  public static final int OSC3          = 0x1B;
  public static final int ENV3          = 0x1C;
  
  // Control register bits
  public static final int CTRL_GATE     = 0x01;
  public static final int CTRL_SYNC     = 0x02;
  public static final int CTRL_RING_MOD = 0x04;
  public static final int CTRL_TEST     = 0x08;
  public static final int CTRL_TRIANGLE = 0x10;
  public static final int CTRL_SAWTOOTH = 0x20;
  public static final int CTRL_PULSE    = 0x40;
  public static final int CTRL_NOISE    = 0x80;
  
  // Filter mode bits
  public static final int FILT_LP       = 0x10;
  public static final int FILT_BP       = 0x20;
  public static final int FILT_HP       = 0x40;
  public static final int FILT_3OFF     = 0x80;
  
  // Rate counter periods from reSID analysis (clock cycles)
  protected static final int[] RATE_COUNTER_PERIOD = {
    9,      //   2ms   Attack 0
    32,     //   8ms   Attack 1
    63,     //  16ms   Attack 2
    95,     //  24ms   Attack 3
    149,    //  38ms   Attack 4
    220,    //  56ms   Attack 5
    267,    //  68ms   Attack 6
    313,    //  80ms   Attack 7
    392,    // 100ms   Attack 8
    977,    // 250ms   Attack 9
    1954,   // 500ms   Attack 10
    3126,   // 800ms   Attack 11
    3907,   //   1s    Attack 12
    11720,  //   3s    Attack 13
    19532,  //   5s    Attack 14
    31251   //   8s    Attack 15
  };
  
  protected static final int[] SUSTAIN_LEVEL = {
    0x00, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77,
    0x88, 0x99, 0xAA, 0xBB, 0xCC, 0xDD, 0xEE, 0xFF
  };
  
  // Registers
  protected int[] regs = new int[0x20];
  
  // Voices
  protected Voice[] voice = new Voice[3];
  
  // Filter state
  protected int filterCutoff;      // 11-bit cutoff register value
  protected int filterResonance;   // 4-bit resonance
  protected int filterVoiceMask;   // Which voices are filtered
  protected int filterMode;        // LP/BP/HP/3OFF
  
  // Filter coefficients
  protected double filterW0;       // Cutoff frequency coefficient
  protected double filterQ;        // Resonance Q factor
  
  // STEREO: Separate filter states for Left and Right channels
  protected double filterLpL, filterBpL, filterHpL;  // Left channel filter
  protected double filterLpR, filterBpR, filterHpR;  // Right channel filter
  
  // 6581 vs 8580 model selection
  protected boolean is8580 = false;
  
  // Master volume
  protected int volume;
  
  // Potentiometers
  protected int potX = 0xff;
  protected int potY = 0xff;
  
  // Clock and sampling
  protected int clockSpeed;
  protected int sampleRate;
  
  // Fixed-point for accurate sample timing
  protected long cycleAccumulator;
  protected long cyclesPerSampleFixed;
  protected static final int FIXED_POINT_BITS = 16;
  protected static final long FIXED_POINT_ONE = 1L << FIXED_POINT_BITS;
  
  // STEREO: Separate accumulators for Left and Right channels
  protected long outputAccumL;
  protected long outputAccumR;
  protected int outputCount;
  protected int lastOutputL;
  protected int lastOutputR;
  protected int dcOffsetL;
  protected int dcOffsetR;
  
  /**
   * Creates a new SID instance (PAL clock).
   */
  public SIDStereo() {
    this(PAL_CLOCK, false);
  }
  
  public SIDStereo(int clockSpeed) {
    this(clockSpeed, false);
  }
  
  /**
   * Creates a new SID instance.
   * @param clockSpeed PAL_CLOCK or NTSC_CLOCK
   * @param is8580 true for 8580 model (different filter curve)
   */
  public SIDStereo(int clockSpeed, boolean is8580) {
    super("SID");
    this.clockSpeed = clockSpeed;
    this.is8580 = is8580;
    
    // STEREO: Request stereo sound player
    player = SoundUtil.getSoundPlayer(true);
    
    // Initialize voices
    for (int i = 0; i < 3; i++) {
      voice[i] = new Voice(i);
    }
    
    // Link voices for sync and ring modulation
    voice[0].syncSource = voice[2];
    voice[1].syncSource = voice[0];
    voice[2].syncSource = voice[1];
    
    voice[0].ringModSource = voice[2];
    voice[1].ringModSource = voice[0];
    voice[2].ringModSource = voice[1];
    
    if (player != null) {
      sampleRate = player.getSampleRate();
      cyclesPerSampleFixed = ((long)clockSpeed << FIXED_POINT_BITS) / sampleRate;
    }
    
    reset();
  }
  
  @Override
  public SoundPlayer getSoundPlayer() {
    return player;
  }
  
  public void setClockSpeed(int speed) {
    this.clockSpeed = speed;
    if (sampleRate > 0) {
      cyclesPerSampleFixed = ((long)clockSpeed << FIXED_POINT_BITS) / sampleRate;
    }
    updateFilter();
  }
  
  public void setModel8580(boolean is8580) {
    this.is8580 = is8580;
    updateFilter();
  }
  
  @Override
  public void reset() {
    for (int i = 0; i < regs.length; i++) {
      regs[i] = 0;
    }
    
    for (Voice v : voice) {
      v.reset();
    }
    
    filterCutoff = 0;
    filterResonance = 0;
    filterVoiceMask = 0;
    filterMode = 0;
    filterW0 = 0;
    filterQ = 0.707;
    
    // STEREO: Reset both channel filter states
    filterLpL = filterBpL = filterHpL = 0;
    filterLpR = filterBpR = filterHpR = 0;
    
    volume = 0;
    cycleAccumulator = 0;
    
    // STEREO: Reset both channel accumulators
    outputAccumL = 0;
    outputAccumR = 0;
    outputCount = 0;
    lastOutputL = 0;
    lastOutputR = 0;
    dcOffsetL = 0;
    dcOffsetR = 0;
  }
  
  /**
   * Writes to a SID register.
   */
  public void writePort(int address, int value) {
    address &= 0x1f;
    value &= 0xff;
    regs[address] = value;
    
    if (address < 0x15) {
      int voiceNum = address / 7;
      int voiceReg = address % 7;
      Voice v = voice[voiceNum];
      
      switch (voiceReg) {
        case 0: 
          v.frequency = (v.frequency & 0xff00) | value; 
          break;
        case 1: 
          v.frequency = (v.frequency & 0x00ff) | (value << 8); 
          break;
        case 2: 
          v.pulseWidth = (v.pulseWidth & 0xf00) | value; 
          break;
        case 3: 
          v.pulseWidth = (v.pulseWidth & 0x0ff) | ((value & 0x0f) << 8); 
          break;
        case 4: 
          v.setControl(value); 
          break;
        case 5: 
          v.attack = (value >> 4) & 0x0f; 
          v.decay = value & 0x0f; 
          break;
        case 6: 
          v.sustain = (value >> 4) & 0x0f; 
          v.release = value & 0x0f; 
          break;
      }
    } else {
      switch (address) {
        case FC_LO:
          filterCutoff = (filterCutoff & 0x7f8) | (value & 0x07);
          updateFilter();
          break;
        case FC_HI:
          filterCutoff = (filterCutoff & 0x007) | (value << 3);
          updateFilter();
          break;
        case RES_FILT:
          filterResonance = (value >> 4) & 0x0f;
          filterVoiceMask = value & 0x0f;
          updateFilter();
          break;
        case MODE_VOL:
          filterMode = value & 0xf0;
          volume = value & 0x0f;
          break;
      }
    }
  }
  
  /**
   * Reads from a SID register.
   */
  public int readPort(int address) {
    address &= 0x1f;
    
    switch (address) {
      case POTX: 
        return potX;
      case POTY: 
        return potY;
      case OSC3: 
        return (voice[2].waveformOutput >> 4) & 0xff;
      case ENV3: 
        return voice[2].envelope;
      default: 
        return 0;
    }
  }
  
  /**
   * Filter cutoff calculation for 6581/8580.
   */
  protected void updateFilter() {
    double fc;
    
    if (is8580) {
      fc = 30.0 + filterCutoff * 5.8;
    } else {
      if (filterCutoff < 1024) {
        fc = 200.0 + filterCutoff * 0.35;
      } else {
        fc = 200.0 + 1024 * 0.35 + (filterCutoff - 1024) * 5.2;
      }
    }
    
    double maxFc = clockSpeed * 0.45;
    if (fc > maxFc) fc = maxFc;
    
    filterW0 = 2.0 * Math.PI * fc / clockSpeed;
    if (filterW0 > 0.45) filterW0 = 0.45;
    
    if (is8580) {
      filterQ = 0.707 + filterResonance * 0.05;
    } else {
      filterQ = 0.707 + filterResonance * 0.1;
    }
  }
  
  /**
   * Executes one clock cycle.
   */
  public void cycle() {
    for (Voice v : voice) {
      v.clock();
    }
    
    cycleAccumulator += FIXED_POINT_ONE;
    
    if (cycleAccumulator >= cyclesPerSampleFixed) {
      cycleAccumulator -= cyclesPerSampleFixed;
      generateSample();
    }
  }
  
  /**
   * Executes multiple clock cycles.
   */
  public void clock(int cycles) {
    for (int i = 0; i < cycles; i++) {
      cycle();
    }
  }
  
  /**
   * STEREO: Generates one audio sample with stereo panning.
   * 
   * Voice 0 -> Left channel (100%)
   * Voice 1 -> Center (50% Left, 50% Right)
   * Voice 2 -> Right channel (100%)
   */
  protected void generateSample() {
    // Get individual voice outputs
    int v0Out = voice[0].getOutput();
    int v1Out = voice[1].getOutput();
    int v2Out = voice[2].getOutput();
    
    // Calculate half of voice 1 for center panning
    int v1Half = v1Out >> 1;
    
    // Separate filtered and unfiltered for LEFT channel
    int filteredL = 0;
    int unfilteredL = 0;
    
    // Voice 0 -> 100% Left
    if ((filterVoiceMask & 0x01) != 0) {
      filteredL += v0Out;
    } else {
      unfilteredL += v0Out;
    }
    
    // Voice 1 -> 50% Left
    if ((filterVoiceMask & 0x02) != 0) {
      filteredL += v1Half;
    } else {
      unfilteredL += v1Half;
    }
    
    // Separate filtered and unfiltered for RIGHT channel
    int filteredR = 0;
    int unfilteredR = 0;
    
    // Voice 1 -> 50% Right
    if ((filterVoiceMask & 0x02) != 0) {
      filteredR += v1Half;
    } else {
      unfilteredR += v1Half;
    }
    
    // Voice 2 -> 100% Right (check 3OFF mute)
    if ((filterMode & FILT_3OFF) == 0) {
      if ((filterVoiceMask & 0x04) != 0) {
        filteredR += v2Out;
      } else {
        unfilteredR += v2Out;
      }
    }
    
    // Apply separate filters for each channel
    int filterOutL = applyFilterLeft(filteredL);
    int filterOutR = applyFilterRight(filteredR);
    
    // Mix and apply master volume
    int outputL = (filterOutL + unfilteredL) * volume >> 4;
    int outputR = (filterOutR + unfilteredR) * volume >> 4;
    
    // Accumulate for averaging
    outputAccumL += outputL;
    outputAccumR += outputR;
    outputCount++;
    lastOutputL = outputL;
    lastOutputR = outputR;
  }
  
  /**
   * Applies filter to LEFT channel.
   */
  protected int applyFilterLeft(int input) {
    if ((filterMode & (FILT_LP | FILT_BP | FILT_HP)) == 0) {
      return input;
    }
    
    double inp = input;
    
    // Run filter twice for stability
    for (int i = 0; i < 2; i++) {
      filterHpL = inp - filterLpL - filterQ * filterBpL;
      filterBpL += filterW0 * filterHpL * 0.5;
      filterLpL += filterW0 * filterBpL * 0.5;
    }
    
    double output = 0;
    if ((filterMode & FILT_LP) != 0) output += filterLpL;
    if ((filterMode & FILT_BP) != 0) output += filterBpL;
    if ((filterMode & FILT_HP) != 0) output += filterHpL;
    
    return (int) output;
  }
  
  /**
   * Applies filter to RIGHT channel.
   */
  protected int applyFilterRight(int input) {
    if ((filterMode & (FILT_LP | FILT_BP | FILT_HP)) == 0) {
      return input;
    }
    
    double inp = input;
    
    // Run filter twice for stability
    for (int i = 0; i < 2; i++) {
      filterHpR = inp - filterLpR - filterQ * filterBpR;
      filterBpR += filterW0 * filterHpR * 0.5;
      filterLpR += filterW0 * filterBpR * 0.5;
    }
    
    double output = 0;
    if ((filterMode & FILT_LP) != 0) output += filterLpR;
    if ((filterMode & FILT_BP) != 0) output += filterBpR;
    if ((filterMode & FILT_HP) != 0) output += filterHpR;
    
    return (int) output;
  }
  
  /**
   * STEREO: Writes accumulated audio to the stereo sound player.
   */
  public void writeAudio() {
    if (player == null) return;
    
    int sampleL, sampleR;
    
    if (outputCount > 0) {
      sampleL = (int)(outputAccumL / outputCount);
      sampleR = (int)(outputAccumR / outputCount);
      outputAccumL = 0;
      outputAccumR = 0;
      outputCount = 0;
    } else {
      sampleL = lastOutputL;
      sampleR = lastOutputR;
    }
    
    // DC offset removal for each channel
    dcOffsetL = (dcOffsetL * 255 + sampleL) >> 8;
    dcOffsetR = (dcOffsetR * 255 + sampleR) >> 8;
    sampleL -= dcOffsetL;
    sampleR -= dcOffsetR;
    
    // Clamp to 16-bit range
    sampleL = Math.max(-32768, Math.min(32767, sampleL));
    sampleR = Math.max(-32768, Math.min(32767, sampleR));
    
    // Convert to unsigned 8-bit for sound player
    int outL = (sampleL >> 8) + 128;
    int outR = (sampleR >> 8) + 128;
    outL = Math.max(0, Math.min(255, outL));
    outR = Math.max(0, Math.min(255, outR));
    
    // STEREO: Use writeStereo instead of writeMono
    player.writeStereo(outL, outR);
  }
  
  /**
   * Set potentiometer X value.
   */
  public void setPotX(int value) {
    potX = value & 0xff;
  }
  
  /**
   * Set potentiometer Y value.
   */
  public void setPotY(int value) {
    potY = value & 0xff;
  }
  
  // ???????????????????????????????????????????????????????????????????????
  // Voice class - handles oscillator, waveform generation, and envelope
  // ???????????????????????????????????????????????????????????????????????
  
  protected class Voice {
    int num;
    int frequency;
    int pulseWidth;
    int accumulator;
    int shiftRegister;
    int waveformOutput;
    
    boolean gate;
    boolean sync;
    boolean ringMod;
    boolean test;
    int waveform;
    
    int attack, decay, sustain, release;
    int envelope;
    int envelopeState;
    
    int rateCounter;
    int ratePeriod;
    int exponentialCounter;
    int exponentialPeriod;
    boolean holdZero;
    
    Voice syncSource;
    Voice ringModSource;
    
    int prevAccumulator;
    
    static final int ENV_ATTACK  = 0;
    static final int ENV_DECAY   = 1;
    static final int ENV_SUSTAIN = 2;
    static final int ENV_RELEASE = 3;
    
    public Voice(int num) {
      this.num = num;
      reset();
    }
    
    public void reset() {
      frequency = 0;
      pulseWidth = 0;
      accumulator = 0;
      prevAccumulator = 0;
      shiftRegister = 0x7ffff8;
      waveformOutput = 0;
      
      gate = false;
      sync = false;
      ringMod = false;
      test = false;
      waveform = 0;
      
      attack = decay = sustain = release = 0;
      envelope = 0;
      envelopeState = ENV_RELEASE;
      
      rateCounter = 0;
      ratePeriod = RATE_COUNTER_PERIOD[0];
      exponentialCounter = 0;
      exponentialPeriod = 1;
      holdZero = true;
    }
    
    public void setControl(int value) {
      boolean prevGate = gate;
      gate = (value & CTRL_GATE) != 0;
      sync = (value & CTRL_SYNC) != 0;
      ringMod = (value & CTRL_RING_MOD) != 0;
      test = (value & CTRL_TEST) != 0;
      waveform = (value >> 4) & 0x0f;
      
      if (test) {
        accumulator = 0;
        shiftRegister = 0x7fffff;
      }
      
      if (!prevGate && gate) {
        envelopeState = ENV_ATTACK;
        rateCounter = 0;
        ratePeriod = RATE_COUNTER_PERIOD[attack];
        holdZero = false;
      } else if (prevGate && !gate) {
        envelopeState = ENV_RELEASE;
        rateCounter = 0;
        ratePeriod = RATE_COUNTER_PERIOD[release];
      }
    }
    
    public void clock() {
      prevAccumulator = accumulator;
      
      if (!test) {
        accumulator = (accumulator + frequency) & 0xffffff;
        
        if (sync && syncSource != null) {
          boolean srcPrevMsb = (syncSource.prevAccumulator & 0x800000) != 0;
          boolean srcCurrMsb = (syncSource.accumulator & 0x800000) != 0;
          if (!srcPrevMsb && srcCurrMsb) {
            accumulator = 0;
          }
        }
        
        boolean prevBit19 = (prevAccumulator & 0x080000) != 0;
        boolean currBit19 = (accumulator & 0x080000) != 0;
        if (!prevBit19 && currBit19) {
          clockNoise();
        }
      }
      
      clockEnvelope();
      waveformOutput = generateWaveform();
    }
    
    protected void clockNoise() {
      int bit0 = ((shiftRegister >> 17) ^ (shiftRegister >> 22)) & 1;
      shiftRegister = ((shiftRegister << 1) | bit0) & 0x7fffff;
    }
    
    protected void clockEnvelope() {
      if (++rateCounter >= ratePeriod) {
        rateCounter = 0;
        
        if (envelopeState != ENV_ATTACK) {
          if (++exponentialCounter >= exponentialPeriod) {
            exponentialCounter = 0;
          } else {
            return;
          }
        }
        
        switch (envelopeState) {
          case ENV_ATTACK:
            if (envelope < 0xff) {
              envelope++;
              if (envelope == 0xff) {
                envelopeState = ENV_DECAY;
                ratePeriod = RATE_COUNTER_PERIOD[decay];
              }
            }
            break;
            
          case ENV_DECAY:
            if (!holdZero) {
              int sustainLevel = SUSTAIN_LEVEL[sustain];
              if (envelope > sustainLevel) {
                envelope--;
                updateExponentialPeriod();
              }
              if (envelope <= sustainLevel) {
                envelopeState = ENV_SUSTAIN;
              }
            }
            break;
            
          case ENV_SUSTAIN:
            envelope = SUSTAIN_LEVEL[sustain];
            break;
            
          case ENV_RELEASE:
            if (!holdZero) {
              if (envelope > 0) {
                envelope--;
                updateExponentialPeriod();
              }
              if (envelope == 0) {
                holdZero = true;
              }
            }
            break;
        }
      }
    }
    
    protected void updateExponentialPeriod() {
      if (envelope > 93) {
        exponentialPeriod = 1;
      } else if (envelope > 54) {
        exponentialPeriod = 2;
      } else if (envelope > 26) {
        exponentialPeriod = 4;
      } else if (envelope > 14) {
        exponentialPeriod = 8;
      } else if (envelope > 6) {
        exponentialPeriod = 16;
      } else {
        exponentialPeriod = 30;
      }
    }
    
    protected int generateWaveform() {
      if (test) {
        return 0xfff;
      }
      
      if (waveform == 0) {
        return 0;
      }
      
      int phase = (accumulator >> 12) & 0xfff;
      int output = 0xfff;
      int numWaveforms = 0;
      
      // Triangle
      if ((waveform & 0x01) != 0) {
        int triPhase = accumulator >> 11;
        int triOut;
        
        boolean msb = (accumulator & 0x800000) != 0;
        if (ringMod && ringModSource != null) {
          boolean srcMsb = (ringModSource.accumulator & 0x800000) != 0;
          msb = msb ^ srcMsb;
        }
        
        if (msb) {
          triOut = ~triPhase & 0xfff;
        } else {
          triOut = triPhase & 0xfff;
        }
        
        output &= triOut;
        numWaveforms++;
      }
      
      // Sawtooth
      if ((waveform & 0x02) != 0) {
        output &= phase;
        numWaveforms++;
      }
      
      // Pulse
      if ((waveform & 0x04) != 0) {
        int pulseOut = (phase >= pulseWidth) ? 0xfff : 0x000;
        output &= pulseOut;
        numWaveforms++;
      }
      
      // Noise
      if ((waveform & 0x08) != 0) {
        int noiseOut = 
          ((shiftRegister & 0x400000) >> 11) |
          ((shiftRegister & 0x100000) >>  9) |
          ((shiftRegister & 0x010000) >>  6) |
          ((shiftRegister & 0x002000) >>  4) |
          ((shiftRegister & 0x000800) >>  3) |
          ((shiftRegister & 0x000080) <<  1) |
          ((shiftRegister & 0x000010) <<  2) |
          ((shiftRegister & 0x000004) <<  2);
        noiseOut = (noiseOut & 0xff0) | ((noiseOut >> 8) & 0x00f);
        
        if (numWaveforms > 0) {
          output = 0;
        } else {
          output = noiseOut;
        }
        numWaveforms++;
      }
      
      return output & 0xfff;
    }
    
    public int getWaveformOutput() {
      return waveformOutput;
    }
    
    public int getOutput() {
      int wave = waveformOutput - 2048;
      return (wave * envelope) >> 4;
    }
  }
  
  /**
   * Returns voice state for debugging.
   */
  public String getVoiceState(int voiceNum) {
    Voice v = voice[voiceNum];
    return String.format(
      "V%d: freq=%04X pw=%03X acc=%06X wave=%X env=%02X state=%d gate=%b",
      voiceNum, v.frequency, v.pulseWidth, v.accumulator, 
      v.waveform, v.envelope, v.envelopeState, v.gate
    );
  }
}