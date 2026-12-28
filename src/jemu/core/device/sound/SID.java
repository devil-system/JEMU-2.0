/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Accurate MOS 6581/8580 SID emulation with $D418 Digi support.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.sound;

import jemu.core.device.*;
import jemu.system.c64.Datasette;

/**
 * Accurate MOS 6581/8580 SID emulation with $D418 Digi support.
 *
 * <p>Based on analysis from reSID by Dag Lem and JaC64 by Joakim Eriksson.
 *
 * <p>Features: - Accurate ADSR timing with envelope counter periods - ADSR bugs (pipeline delay,
 * rate counter quirks) - Combined waveform lookup tables - State-variable filter with proper
 * iteration count - External RC filter (C64 audio output stage) - Proper hard sync and ring
 * modulation - 6581/8580 model differences - $D418 digital sample playback detection and mixing
 */
public class SID extends SoundDevice {

    protected Datasette datasette;

    public void setDatasette(Datasette datasette) {
        this.datasette = datasette;
    }

    public static final int PAL_CLOCK = 985248;
    public static final int NTSC_CLOCK = 1022727;

    // Sample rate
    public static final int SAMPLE_RATE = 44100;

    // Cycles per sample (approximately 22.3 for PAL)
    public static final int CYCLES_PER_SAMPLE = PAL_CLOCK / SAMPLE_RATE;

    // Register offsets
    public static final int V1_FREQ_LO = 0x00;
    public static final int V1_FREQ_HI = 0x01;
    public static final int V1_PW_LO = 0x02;
    public static final int V1_PW_HI = 0x03;
    public static final int V1_CONTROL = 0x04;
    public static final int V1_ATTACK_DECAY = 0x05;
    public static final int V1_SUSTAIN_RELEASE = 0x06;

    public static final int V2_FREQ_LO = 0x07;
    public static final int V2_FREQ_HI = 0x08;
    public static final int V2_PW_LO = 0x09;
    public static final int V2_PW_HI = 0x0A;
    public static final int V2_CONTROL = 0x0B;
    public static final int V2_ATTACK_DECAY = 0x0C;
    public static final int V2_SUSTAIN_RELEASE = 0x0D;

    public static final int V3_FREQ_LO = 0x0E;
    public static final int V3_FREQ_HI = 0x0F;
    public static final int V3_PW_LO = 0x10;
    public static final int V3_PW_HI = 0x11;
    public static final int V3_CONTROL = 0x12;
    public static final int V3_ATTACK_DECAY = 0x13;
    public static final int V3_SUSTAIN_RELEASE = 0x14;

    public static final int FC_LO = 0x15;
    public static final int FC_HI = 0x16;
    public static final int RES_FILT = 0x17;
    public static final int MODE_VOL = 0x18;

    public static final int POTX = 0x19;
    public static final int POTY = 0x1A;
    public static final int OSC3 = 0x1B;
    public static final int ENV3 = 0x1C;

    // Control register bits
    public static final int CTRL_GATE = 0x01;
    public static final int CTRL_SYNC = 0x02;
    public static final int CTRL_RING_MOD = 0x04;
    public static final int CTRL_TEST = 0x08;
    public static final int CTRL_TRIANGLE = 0x10;
    public static final int CTRL_SAWTOOTH = 0x20;
    public static final int CTRL_PULSE = 0x40;
    public static final int CTRL_NOISE = 0x80;

    // Filter mode bits
    public static final int FILT_LP = 0x10;
    public static final int FILT_BP = 0x20;
    public static final int FILT_HP = 0x40;
    public static final int FILT_3OFF = 0x80;

    // ======================================================================
    // Rate counter periods from reSID analysis
    // These determine ADSR timing - values are clock cycles between updates
    // ======================================================================
    protected static final int[] RATE_COUNTER_PERIOD = {
        9, //   2ms   Attack/Decay/Release 0
        32, //   8ms   Attack/Decay/Release 1
        63, //  16ms   Attack/Decay/Release 2
        95, //  24ms   Attack/Decay/Release 3
        149, //  38ms   Attack/Decay/Release 4
        220, //  56ms   Attack/Decay/Release 5
        267, //  68ms   Attack/Decay/Release 6
        313, //  80ms   Attack/Decay/Release 7
        392, // 100ms   Attack/Decay/Release 8
        977, // 250ms   Attack/Decay/Release 9
        1954, // 500ms   Attack/Decay/Release 10
        3126, // 800ms   Attack/Decay/Release 11
        3907, //   1s    Attack/Decay/Release 12
        11720, //   3s    Attack/Decay/Release 13
        19532, //   5s    Attack/Decay/Release 14
        31251 //   8s    Attack/Decay/Release 15
    };

    // Sustain levels (4-bit value expanded to 8-bit)
    protected static final int[] SUSTAIN_LEVEL = {
        0x00, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77,
        0x88, 0x99, 0xAA, 0xBB, 0xCC, 0xDD, 0xEE, 0xFF
    };

    // ======================================================================
    // Combined waveform lookup tables
    // These simulate the analog mixing behavior when multiple waveforms
    // are selected simultaneously on real SID hardware
    // ======================================================================
    protected static final int[] WAVE_NONE = new int[4096];
    protected static int[] WAVE_SAW_TRI; // Sawtooth + Triangle
    protected static int[] WAVE_PULSE_SAW; // Pulse + Sawtooth
    protected static int[] WAVE_PULSE_TRI; // Pulse + Triangle
    protected static int[] WAVE_PULSE_SAW_TRI; // Pulse + Sawtooth + Triangle

    // Initialize lookup tables
    static {
        initWaveformTables();
    }

    /**
     * Initialize combined waveform lookup tables. These approximate the analog behavior of the real
     * SID.
     */
    protected static void initWaveformTables() {
        WAVE_SAW_TRI = new int[4096];
        WAVE_PULSE_SAW = new int[4096];
        WAVE_PULSE_TRI = new int[4096];
        WAVE_PULSE_SAW_TRI = new int[4096];

        for (int i = 0; i < 4096; i++) {
            // Sawtooth
            int saw = i;

            // Triangle (full wave)
            int tri;
            if (i < 2048) {
                tri = i * 2;
            } else {
                tri = (4095 - i) * 2;
            }

            // Combined waveforms use AND with some analog quirks
            int sawTri = saw & tri;
            sawTri = (sawTri & 0xFFC) | ((saw | tri) & 0x003);
            WAVE_SAW_TRI[i] = sawTri;

            WAVE_PULSE_SAW[i] = (saw * 7) >> 3;
            WAVE_PULSE_TRI[i] = (tri * 7) >> 3;

            int pst = saw & tri;
            pst = (pst * 6) >> 3;
            WAVE_PULSE_SAW_TRI[i] = pst;
        }
    }

    // Registers
    protected int[] regs = new int[0x20];

    // Voices
    protected Voice[] voice = new Voice[3];

    // Filter state
    protected int filterCutoff; // 11-bit cutoff register value
    protected int filterResonance; // 4-bit resonance
    protected int filterVoiceMask; // Which voices are filtered (bits 0-2)
    protected boolean filterExternal; // External input filtered (bit 3)
    protected int filterMode; // LP/BP/HP/3OFF

    // State-variable filter (using double for accuracy)
    protected double filterW0; // Cutoff frequency coefficient
    protected double filterQ; // Resonance Q factor (1/Q actually)
    protected double filterVlp; // Low-pass state
    protected double filterVbp; // Band-pass state
    protected double filterVhp; // High-pass state

    // External filter state (C64 audio output stage simulation)
    protected double extFilterVlp;
    protected double extFilterVhp;
    protected double extFilterW0lp;
    protected double extFilterW0hp;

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

    // Cycle-accurate sample timing using fixed-point
    protected long cycleAccumulator;
    protected long cyclesPerSampleFixed;
    protected static final int FIXED_POINT_BITS = 16;
    protected static final long FIXED_POINT_ONE = 1L << FIXED_POINT_BITS;

    // Audio output with averaging and DC removal
    protected long outputAccumulator;
    protected int outputSampleCount;
    protected int lastOutput;
    protected int dcOffset;
    protected int dcFilterState;

    // Bus value decay (for read of write-only registers)
    protected int busValue;
    protected int busValueDecayCycles;
    protected static final int BUS_VALUE_DECAY_CYCLES = 0x2000;

    // ======================================================================
    // $D418 Digi playback detection and state
    // ======================================================================
    /** True when rapid volume register writes indicate digi playback */
    protected boolean digiDetected = false;

    /** Current digi sample value (scaled for mixing) */
    protected int digiSample = 0;

    protected long digiArea = 0;
    protected long digiMixerArea = 0;
    protected int digiAreaCycles = 0;

    /** Last volume value written */
    protected int lastVolWrite = 0;

    /** Count of volume changes within detection window */
    protected int volWriteCount = 0;

    /** Cycles remaining in current detection window */
    protected int volWriteCycleWindow = 0;

    /** Number of volume changes needed to detect digi playback */
    protected static final int DIGI_DETECT_THRESHOLD = 6;

    /** Cycle window for digi detection (about 200 cycles = ~4 samples at 8kHz) */
    protected static final int DIGI_DETECT_WINDOW = 200;

    /** Cycles since last volume write (for timeout detection) */
    protected int cyclesSinceVolWrite = 0;

    /** Timeout in cycles before digi mode is disabled */
    protected static final int DIGI_TIMEOUT_CYCLES = 2000;

    // ======================================================================
    // Constructors
    // ======================================================================
    /** Creates a new SID instance with PAL clock. */
    public SID() {
        this(PAL_CLOCK, false);
    }

    /**
     * Creates a new SID instance.
     *
     * @param clockSpeed Clock frequency (PAL_CLOCK or NTSC_CLOCK)
     */
    public SID(int clockSpeed) {
        this(clockSpeed, true);
    }

    /**
     * Creates a new SID instance.
     *
     * @param clockSpeed Clock frequency (PAL_CLOCK or NTSC_CLOCK)
     * @param is8580 true for 8580 model (different filter characteristics)
     */
    public SID(int clockSpeed, boolean is8580) {
        super("SID");
        this.clockSpeed = clockSpeed;
        this.is8580 = is8580;

        player = SoundUtil.getSoundPlayer(false);

        // Initialize voices
        for (int i = 0; i < 3; i++) {
            voice[i] = new Voice(i);
        }

        // Link voices for sync and ring modulation
        voice[0].syncSource = voice[2];
        voice[0].ringModSource = voice[2];
        voice[1].syncSource = voice[0];
        voice[1].ringModSource = voice[0];
        voice[2].syncSource = voice[1];
        voice[2].ringModSource = voice[1];

        if (player != null) {
            sampleRate = player.getSampleRate();
        } else {
            sampleRate = SAMPLE_RATE;
        }

        // Fixed-point cycles per sample for accurate timing
        cyclesPerSampleFixed = ((long) clockSpeed << FIXED_POINT_BITS) / sampleRate;

        // Initialize external filter coefficients
        initExternalFilter();

        reset();
    }

    @Override
    public SoundPlayer getSoundPlayer() {
        return player;
    }

    /** Set the clock speed and recalculate timing. */
    public void setClockSpeed(int speed) {
        this.clockSpeed = speed;
        if (sampleRate > 0) {
            cyclesPerSampleFixed = ((long) clockSpeed << FIXED_POINT_BITS) / sampleRate;
        }
        initExternalFilter();
        updateFilter();
    }

    /** Set the SID model (6581 or 8580). */
    public void setModel8580(boolean is8580) {
        this.is8580 = is8580;
        updateFilter();
    }

    /** Check if using 8580 model. */
    public boolean isModel8580() {
        return is8580;
    }

    /** Check if digi playback is currently detected. */
    public boolean isDigiDetected() {
        return digiDetected;
    }

    @Override
    public void reset() {
        // Clear all registers
        for (int i = 0; i < regs.length; i++) {
            regs[i] = 0;
        }

        // Reset all voices
        for (Voice v : voice) {
            v.reset();
        }

        // Reset filter state
        filterCutoff = 0;
        filterResonance = 0;
        filterVoiceMask = 0;
        filterExternal = false;
        filterMode = 0;
        filterVlp = 0;
        filterVbp = 0;
        filterVhp = 0;
        filterW0 = 0;
        filterQ = 1.0;

        // Reset external filter
        extFilterVlp = 0;
        extFilterVhp = 0;

        // Reset volume and output
        volume = 0;
        cycleAccumulator = 0;
        lastOutput = 0;
        outputAccumulator = 0;
        outputSampleCount = 0;
        dcOffset = 0;
        dcFilterState = 0;

        // Reset bus value
        busValue = 0;
        busValueDecayCycles = 0;

        // Reset digi detection
        digiDetected = false;
        digiSample = 0;
        digiArea = 0;
        digiMixerArea = 0;
        digiAreaCycles = 0;
        lastVolWrite = 0;
        volWriteCount = 0;
        volWriteCycleWindow = 0;
        cyclesSinceVolWrite = 0;

        updateFilter();
    }

    /** Writes to a SID register. */
    public void writePort(int address, int value) {
        address &= 0x1f;
        value &= 0xff;
        regs[address] = value;

        // Update bus value
        busValue = value;
        busValueDecayCycles = BUS_VALUE_DECAY_CYCLES;

        // Voice registers (0x00-0x14)
        if (address < 0x15) {
            int voiceNum = address / 7;
            int voiceReg = address % 7;
            Voice v = voice[voiceNum];

            switch (voiceReg) {
                case 0: // Frequency low
                    v.frequency = (v.frequency & 0xff00) | value;
                    break;
                case 1: // Frequency high
                    v.frequency = (v.frequency & 0x00ff) | (value << 8);
                    break;
                case 2: // Pulse width low
                    v.pulseWidth = (v.pulseWidth & 0xf00) | value;
                    break;
                case 3: // Pulse width high
                    v.pulseWidth = (v.pulseWidth & 0x0ff) | ((value & 0x0f) << 8);
                    break;
                case 4: // Control register
                    v.setControl(value);
                    break;
                case 5: // Attack/Decay
                    v.setAttackDecay(value);
                    break;
                case 6: // Sustain/Release
                    v.setSustainRelease(value);
                    break;
            }
        } else {
            // Filter and volume registers (0x15-0x18)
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
                    filterVoiceMask = value & 0x07;
                    filterExternal = (value & 0x08) != 0;
                    updateFilter();
                    break;
                case MODE_VOL:
                    filterMode = value & 0xf0;
                    int newVol = value & 0x0f;

                    // Detect $D418 digi playback
                    detectDigi(newVol);

                    volume = newVol;
                    break;
            }
        }
    }

    /**
     * Detect and handle $D418 digital sample playback.
     *
     * <p>Games like Ghostbusters, Impossible Mission, and many others rapidly write changing values
     * to the volume register to produce digitized speech and sound effects. This technique works
     * because the volume register directly controls the output DAC level.
     *
     * <p>Detection algorithm: - Track volume register writes within a short cycle window - If we
     * see frequent writes with changing values, enable digi mode - If writes stop coming, disable
     * digi mode after a timeout
     *
     * @param newVol The new volume value (0-15)
     */
    protected void detectDigi(int newVol) {
        // Reset the timeout counter on every write
        cyclesSinceVolWrite = 0;

        if (volWriteCycleWindow > 0) {
            // We're within an active detection window
            if (newVol != lastVolWrite) {
                volWriteCount++;
                if (volWriteCount >= DIGI_DETECT_THRESHOLD) {
                    if (!digiDetected) {
                        digiDetected = true;
                        // Debug output (can be removed in production)
                        // System.out.println("SID: $D418 digi playback detected");
                    }
                }
            }
        } else {
            // Start a new detection window
            volWriteCount = (newVol != lastVolWrite) ? 1 : 0;
        }

        // Reset/extend the detection window
        volWriteCycleWindow = DIGI_DETECT_WINDOW;

        // Update the digi sample value
        if (digiDetected) {
            // Convert 4-bit unsigned (0-15) to signed and scale
            // Center around zero: 0->-8, 7->-1, 8->0, 15->7
            // Then scale to match the voice output range
            digiSample = (newVol - 8) * 4096;
        }

        lastVolWrite = newVol;
    }

    /** Reads from a SID register. */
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
                if (busValueDecayCycles > 0) {
                    return busValue;
                }
                return 0;
        }
    }

    /** Calculate filter coefficients based on cutoff and resonance. */
    protected void updateFilter() {
        double fc;

        if (is8580) {
            fc = 30.0 + filterCutoff * 5.8;
        } else {
            int cutoffValue = filterCutoff;
            if (cutoffValue < 1024) {
                fc = 215.0 + cutoffValue * 0.5;
            } else {
                fc = 215.0 + 512.0 + (cutoffValue - 1024) * 6.0;
            }
        }

        double maxFc = clockSpeed * 0.48;
        if (fc < 1.0) {
            fc = 1.0;
        }
        if (fc > maxFc) {
            fc = maxFc;
        }

        filterW0 = 2.0 * Math.PI * fc / clockSpeed;

        if (filterW0 > 0.45) {
            filterW0 = 0.45;
        }

        if (is8580) {
            filterQ = 0.707 + filterResonance * 0.055;
        } else {
            filterQ = 0.707 + filterResonance * 0.09;
        }

        filterQ = 1.0 / filterQ;
    }

    /** Execute one clock cycle. */
    public void cycle() {
        // Clock all voices
        for (Voice v : voice) {
            v.clock();
        }

        // Decay bus value
        if (busValueDecayCycles > 0) {
            busValueDecayCycles--;
        }

        // Update digi detection state
        if (volWriteCycleWindow > 0) {
            volWriteCycleWindow--;
        }

        // Check for digi timeout
        if (digiDetected) {
            cyclesSinceVolWrite++;
            if (cyclesSinceVolWrite > DIGI_TIMEOUT_CYCLES) {
                digiDetected = false;
                digiSample = 0;
                volWriteCount = 0;
                // Debug output (can be removed)
                // System.out.println("SID: $D418 digi playback ended");
            }
        }

        // Accumulate cycles for sample generation
        // Integrate the volume DAC at PHI2 rate. Multiplexed digi players
        // can change D418 several times within one host audio sample.
        digiArea += (volume - 8);
        if (digiDetected || uses6581ConstantInputDac()) {
            // D418's filter and voice-3 switches are part of the sample DAC.
            // Apply them before resampling, not once per host audio sample.
            double voices = mixVoices(true); // maintain filter history on exit
            if (uses6581ConstantInputDac()) {
                // The reference transfer already includes the volume DAC and
                // all mixer offsets. Cancel the legacy 4-bit contribution;
                // adding it again destroys the ordering of the sample levels.
                digiMixerArea +=
                        SID6581DigiDac.output(
                                        regs[MODE_VOL],
                                        voice[0].envelope,
                                        voice[1].envelope,
                                        voice[2].envelope)
                                - (volume - 8) * 2048;
            } else {
                digiMixerArea += (long) (voices * volume / 15.0 * 0.3);
            }
        }
        digiAreaCycles++;
        cycleAccumulator += FIXED_POINT_ONE;

        if (cycleAccumulator >= cyclesPerSampleFixed) {
            cycleAccumulator -= cyclesPerSampleFixed;
            generateSample();
        }
    }

    /** Execute multiple clock cycles efficiently. */
    public void clock(int cycles) {
        for (int i = 0; i < cycles; i++) {
            cycle();
        }
    }

    protected boolean uses6581ConstantInputDac() {
        if (is8580
                || filterCutoff != 0x7ff
                || filterResonance != 0
                || filterVoiceMask != 3
                || filterExternal) return false;
        for (Voice v : voice) {
            if (!v.test || v.waveform != 4 || v.waveformOutput != 4095) return false;
        }
        return true;
    }

    /** Generate one audio sample. */
    protected double mixVoices(boolean singleCycle) {
        // Get voice outputs
        int v1Out = voice[0].getOutput();
        int v2Out = voice[1].getOutput();
        int v3Out = voice[2].getOutput();

        // Separate into filtered and unfiltered signals
        double filteredInput = 0;
        int unfilteredOutput = 0;

        // Voice 1
        if ((filterVoiceMask & 0x01) != 0) {
            filteredInput += v1Out;
        } else {
            unfilteredOutput += v1Out;
        }

        // Voice 2
        if ((filterVoiceMask & 0x02) != 0) {
            filteredInput += v2Out;
        } else {
            unfilteredOutput += v2Out;
        }

        // Voice 3 (can be muted by FILT_3OFF)
        boolean voice3Muted = (filterMode & FILT_3OFF) != 0 && (filterVoiceMask & 0x04) == 0;
        if (!voice3Muted) {
            if ((filterVoiceMask & 0x04) != 0) {
                filteredInput += v3Out;
            } else {
                unfilteredOutput += v3Out;
            }
        }

        // Apply the internal SID filter
        double filteredOutput =
                singleCycle ? applyFilter(filteredInput, 1) : applyFilter(filteredInput);

        // Mix filtered and unfiltered
        return filteredOutput + unfilteredOutput;
    }

    protected void generateSample() {
        double mixedOutput;

        int output;

        if (digiDetected || uses6581ConstantInputDac()) {
            // $D418 digi mode: The volume register acts as a direct DAC
            // The digi sample dominates the output, but we still mix in
            // some of the SID voices (attenuated) for games that use both

            // Apply normal volume scaling to SID voices
            double sidOutput = digiAreaCycles == 0 ? 0 : (double) digiMixerArea / digiAreaCycles;

            // Add the digi sample - this is the primary audio in digi mode
            // Scale it to be prominent but not clipping
            double heldVolume =
                    digiAreaCycles == 0 ? volume - 8 : (double) digiArea / digiAreaCycles;
            double digiOutput = heldVolume * 2048.0;

            // Mix: digi is primary, SID voices are background
            mixedOutput = digiOutput + sidOutput;

            // Apply external filter
            mixedOutput = applyExternalFilter(mixedOutput);

            output = (int) mixedOutput;
        } else {
            mixedOutput = mixVoices(false);
            // Normal SID output: apply external filter, then master volume
            mixedOutput = applyExternalFilter(mixedOutput);
            output = (int) (mixedOutput * volume / 15.0);
        }

        // Accumulate for averaging
        outputAccumulator += output;
        outputSampleCount++;
        lastOutput = output;
        digiArea = 0;
        digiMixerArea = 0;
        digiAreaCycles = 0;
    }

    /** Apply the internal SID state-variable filter. */
    protected double applyFilter(double input) {
        return applyFilter(input, 23);
    }

    protected double applyFilter(double input, int cycles) {
        // The filter keeps running even with all output switches disconnected.
        for (int i = 0; i < cycles; i++) {
            filterVhp = input - filterVlp - filterQ * filterVbp;
            filterVbp += filterW0 * filterVhp;
            filterVlp += filterW0 * filterVbp;
        }

        // Mix filter outputs based on selected mode
        double output = 0;
        if ((filterMode & FILT_LP) != 0) {
            output += filterVlp;
        }
        if ((filterMode & FILT_BP) != 0) {
            output += filterVbp;
        }
        if ((filterMode & FILT_HP) != 0) {
            output += filterVhp;
        }

        return output;
    }

    /** Initialize external filter coefficients. */
    protected void initExternalFilter() {
        if (sampleRate <= 0) {
            sampleRate = 44100;
        }

        // High-pass filter cutoff (~16Hz for DC blocking)
        double hpCutoff = 16.0;
        extFilterW0hp = 2.0 * Math.PI * hpCutoff / sampleRate;

        // Low-pass filter cutoff (~18kHz)
        double lpCutoff = 18000.0;
        extFilterW0lp = 2.0 * Math.PI * lpCutoff / sampleRate;

        extFilterW0hp = Math.max(0.0005, Math.min(0.05, extFilterW0hp));
        extFilterW0lp = Math.max(0.1, Math.min(0.95, extFilterW0lp));
    }

    /** Apply the external C64 audio output filter. */
    protected double applyExternalFilter(double input) {
        // Low-pass filter
        extFilterVlp += extFilterW0lp * (input - extFilterVlp);

        // High-pass filter (DC blocker)
        double output = extFilterVlp - extFilterVhp;
        extFilterVhp += extFilterW0hp * output;

        return output;
    }

    /** Write accumulated audio to the sound player. */
    public void writeAudio() {
        if (player == null) {
            return;
        }

        int sample;

        if (outputSampleCount > 0) {
            sample = (int) (outputAccumulator / outputSampleCount);
            outputAccumulator = 0;
            outputSampleCount = 0;
        } else {
            sample = lastOutput;
        }
        if (datasette != null) {
            sample += datasette.getAudioSample();
        }
        // DC offset removal
        dcFilterState = dcFilterState + ((sample - dcFilterState) >> 8);
        sample -= dcFilterState;

        player.writeMono(toAudioByte(sample));
    }

    protected int toAudioByte(int sample) {
        // The reference DAC uses native reSID levels and needs output gain.
        // Rapid D418 writes alone also occur in the legacy mixed music path:
        // boosting that whole mix changes its distortion and instrument timbre.
        // Preserve its previous gain/limiter instead of boosting all digi modes.
        long output = uses6581ConstantInputDac() ? (long) sample * 3 : softClip(sample);
        return (int) Math.max(0L, Math.min(255L, (output >> 10) + 128));
    }

    /** Soft clipping to avoid harsh distortion. */
    protected int softClip(int sample) {
        final int threshold = 28000;
        final int max = 32767;

        if (sample > threshold) {
            sample = threshold + ((sample - threshold) >> 2);
            if (sample > max) {
                sample = max;
            }
        } else if (sample < -threshold) {
            sample = -threshold + ((sample + threshold) >> 2);
            if (sample < -max) {
                sample = -max;
            }
        }

        return sample;
    }

    /** Set potentiometer X value. */
    public void setPotX(int value) {
        potX = value & 0xff;
    }

    /** Set potentiometer Y value. */
    public void setPotY(int value) {
        potY = value & 0xff;
    }

    /** Get register value. */
    public int getRegister(int reg) {
        return regs[reg & 0x1f];
    }

    /** Get voice state for debugging. */
    public String getVoiceState(int voiceNum) {
        Voice v = voice[voiceNum];
        return String.format(
                "V%d: freq=%04X pw=%03X acc=%06X wave=%X env=%02X(%s) gate=%b",
                voiceNum,
                v.frequency,
                v.pulseWidth,
                v.accumulator,
                v.waveform,
                v.envelope,
                v.getEnvelopeStateName(),
                v.gate);
    }

    /** Get filter state for debugging. */
    public String getFilterState() {
        return String.format(
                "Filter: cutoff=%04X res=%X mode=%02X voices=%X vlp=%.1f vbp=%.1f vhp=%.1f",
                filterCutoff,
                filterResonance,
                filterMode,
                filterVoiceMask,
                filterVlp,
                filterVbp,
                filterVhp);
    }

    /** Get digi state for debugging. */
    public String getDigiState() {
        return String.format(
                "Digi: detected=%b sample=%d lastVol=%d writeCount=%d window=%d",
                digiDetected, digiSample, lastVolWrite, volWriteCount, volWriteCycleWindow);
    }

    // ======================================================================
    // Voice class - handles oscillator, waveform generation, and envelope
    // ======================================================================
    protected class Voice {

        int num;
        int frequency;
        int pulseWidth;
        int accumulator;
        int prevAccumulator;
        int shiftRegister;
        int waveformOutput;
        int floatingOutputCycles;

        boolean gate;
        boolean sync;
        boolean ringMod;
        boolean test;
        int waveform;

        int attack;
        int decay;
        int sustain;
        int release;

        int envelope;
        int envelopeState;
        int rateCounter;
        int ratePeriod;
        int exponentialCounter;
        int exponentialPeriod;
        boolean holdZero;
        int adsrBugCycles;

        Voice syncSource;
        Voice ringModSource;

        static final int ENV_ATTACK = 0;
        static final int ENV_DECAY_SUSTAIN = 1;
        static final int ENV_RELEASE = 2;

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
            floatingOutputCycles = 0;

            gate = false;
            sync = false;
            ringMod = false;
            test = false;
            waveform = 0;

            attack = 0;
            decay = 0;
            sustain = 0;
            release = 0;

            envelope = 0;
            envelopeState = ENV_RELEASE;
            rateCounter = 0;
            ratePeriod = RATE_COUNTER_PERIOD[release];
            exponentialCounter = 0;
            exponentialPeriod = 1;
            holdZero = true;
            adsrBugCycles = 0;
        }

        public void setControl(int value) {
            boolean prevGate = gate;
            boolean prevTest = test;
            int prevWaveform = waveform;

            gate = (value & CTRL_GATE) != 0;
            sync = (value & CTRL_SYNC) != 0;
            ringMod = (value & CTRL_RING_MOD) != 0;
            test = (value & CTRL_TEST) != 0;
            waveform = (value >> 4) & 0x0f;
            if (waveform == 0 && prevWaveform != 0) {
                // Disconnecting the waveform leaves the DAC charged. Sample
                // players use this as a sample-and-hold, not as a mute switch.
                // Approximate measured reSID decay times for each SID model.
                floatingOutputCycles = is8580 ? 4400000 : 182000;
            }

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

        public void setAttackDecay(int value) {
            attack = (value >> 4) & 0x0f;
            decay = value & 0x0f;

            if (envelopeState == ENV_ATTACK) {
                ratePeriod = RATE_COUNTER_PERIOD[attack];
            } else if (envelopeState == ENV_DECAY_SUSTAIN) {
                ratePeriod = RATE_COUNTER_PERIOD[decay];
            }
        }

        public void setSustainRelease(int value) {
            sustain = (value >> 4) & 0x0f;
            release = value & 0x0f;

            if (envelopeState == ENV_RELEASE) {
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
            if (adsrBugCycles > 0) {
                adsrBugCycles--;
                return;
            }

            if (++rateCounter < ratePeriod) {
                return;
            }
            rateCounter = 0;

            if (envelopeState != ENV_ATTACK) {
                if (++exponentialCounter < exponentialPeriod) {
                    return;
                }
                exponentialCounter = 0;
                updateExponentialPeriod();
            }

            switch (envelopeState) {
                case ENV_ATTACK:
                    if (envelope < 0xff) {
                        envelope++;
                        if (envelope == 0xff) {
                            envelopeState = ENV_DECAY_SUSTAIN;
                            ratePeriod = RATE_COUNTER_PERIOD[decay];
                        }
                    }
                    break;

                case ENV_DECAY_SUSTAIN:
                    if (!holdZero) {
                        int sustainLevel = SUSTAIN_LEVEL[sustain];
                        if (envelope > sustainLevel) {
                            envelope--;
                        }
                    }
                    break;

                case ENV_RELEASE:
                    if (!holdZero) {
                        if (envelope > 0) {
                            envelope--;
                        } else {
                            holdZero = true;
                        }
                    }
                    break;
            }
        }

        protected void updateExponentialPeriod() {
            if (envelope >= 93) {
                exponentialPeriod = 1;
            } else if (envelope >= 54) {
                exponentialPeriod = 2;
            } else if (envelope >= 26) {
                exponentialPeriod = 4;
            } else if (envelope >= 14) {
                exponentialPeriod = 8;
            } else if (envelope >= 6) {
                exponentialPeriod = 16;
            } else {
                exponentialPeriod = 30;
            }
        }

        protected int generateWaveform() {
            if (waveform == 0) {
                if (floatingOutputCycles > 0 && --floatingOutputCycles == 0) {
                    waveformOutput &= waveformOutput >> 1;
                    if (waveformOutput != 0) floatingOutputCycles = is8580 ? 50000 : 1500;
                }
                return waveformOutput;
            }

            int phase = (accumulator >> 12) & 0xfff;
            int waveSelect = waveform;

            if ((waveSelect & 0x08) != 0 && (waveSelect & 0x07) != 0) {
                return 0;
            }

            if (waveSelect == 0x01) {
                return generateTriangle(phase);
            }

            if (waveSelect == 0x02) {
                return phase;
            }

            if (waveSelect == 0x04) {
                return (test || phase >= pulseWidth) ? 0xfff : 0x000;
            }

            if (waveSelect == 0x08) {
                return generateNoise();
            }

            if (waveSelect == 0x03) {
                return WAVE_SAW_TRI[phase];
            }

            if (waveSelect == 0x05) {
                int triOut = generateTriangle(phase);
                if (test || phase >= pulseWidth) {
                    return WAVE_PULSE_TRI[triOut >> 1];
                }
                return 0;
            }

            if (waveSelect == 0x06) {
                if (test || phase >= pulseWidth) {
                    return WAVE_PULSE_SAW[phase];
                }
                return 0;
            }

            if (waveSelect == 0x07) {
                if (test || phase >= pulseWidth) {
                    return WAVE_PULSE_SAW_TRI[phase];
                }
                return 0;
            }

            return 0;
        }

        protected int generateTriangle(int phase) {
            boolean msb = (accumulator & 0x800000) != 0;

            if (ringMod && ringModSource != null) {
                boolean srcMsb = (ringModSource.accumulator & 0x800000) != 0;
                msb = msb ^ srcMsb;
            }

            int triPhase = (accumulator >> 11) & 0x1fff;

            if (msb) {
                return (~triPhase) & 0xfff;
            } else {
                return triPhase & 0xfff;
            }
        }

        protected int generateNoise() {
            int output =
                    ((shiftRegister & 0x400000) >> 11)
                            | ((shiftRegister & 0x100000) >> 10)
                            | ((shiftRegister & 0x010000) >> 7)
                            | ((shiftRegister & 0x002000) >> 5)
                            | ((shiftRegister & 0x000800) >> 4)
                            | ((shiftRegister & 0x000080) >> 1)
                            | ((shiftRegister & 0x000010) << 1)
                            | ((shiftRegister & 0x000004) << 2);

            output = (output & 0xff0) | ((output >> 8) & 0x00f);

            return output & 0xfff;
        }

        public int getOutput() {
            int wave = waveformOutput - 2048;
            int output = wave * envelope;
            return output >> 4;
        }

        public String getEnvelopeStateName() {
            switch (envelopeState) {
                case ENV_ATTACK:
                    return "ATK";
                case ENV_DECAY_SUSTAIN:
                    return "D/S";
                case ENV_RELEASE:
                    return "REL";
                default:
                    return "???";
            }
        }
    }
}
