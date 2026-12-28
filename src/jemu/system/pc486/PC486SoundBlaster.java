/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Sound Blaster 16 emulation for the PC/486 system.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.util.Arrays;
import javax.sound.midi.*;
import jemu.core.device.sound.SoundDevice;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.sound.SoundUtil;

/**
 * Sound Blaster 16 emulation for the PC/486 system.
 *
 * <p>Implemented areas: - DSP command handling (version 4.05) - 8-bit and 16-bit DMA playback
 * (single-cycle and auto-init) - Creative ADPCM decoding (2-bit, 2.6-bit, 4-bit) - Direct DAC
 * output (command 0x10) - Mixer register emulation with volume scaling - DSP IRQ handling (8-bit
 * and 16-bit latches) - MPU-401 UART MIDI forwarding through Java Sound - OPL2 FM synthesis with
 * OPL timer/status emulation - Audio recording stub (input DMA commands accepted) - Final audio mix
 * with the PIT speaker output - Bass/Treble tone control approximation - Stereo mixer with
 * independent left/right volume
 */
final class PC486SoundBlaster extends SoundDevice {

    /**
     * Host audio/MIDI is optional for headless boot diagnostics. The virtual SB16 continues to
     * answer I/O even when this is false; only Java Sound is skipped, which also avoids opening a
     * native audio device during probes.
     */
    private static final boolean HOST_AUDIO_ENABLED =
            Boolean.parseBoolean(System.getProperty("jemu.pc486.hostAudio", "true"));

    private static final boolean HOST_MIDI_ENABLED =
            Boolean.parseBoolean(System.getProperty("jemu.pc486.hostMidi", "true"));

    // ========================================================================
    // Trace flags (activated via system properties)
    // ========================================================================

    /** Enables general Sound Blaster trace logging. */
    private static final boolean TRACE = Boolean.getBoolean("jemu.pc486.sb.trace");

    /** Enables I/O port read/write tracing. */
    private static final boolean PORT_TRACE = Boolean.getBoolean("jemu.pc486.sb.portTrace");

    /** Enables DMA activity tracing. */
    private static final boolean DMA_TRACE = Boolean.getBoolean("jemu.pc486.sb.dmaTrace");

    // ========================================================================
    // I/O port addresses
    // ========================================================================

    /** Default Sound Blaster base I/O port. */
    static final int BASE_PORT = 0x220;

    /** MPU-401 base port. */
    private static final int MPU_BASE = 0x330;

    /** MPU-401 data port. */
    private static final int MPU_DATA = MPU_BASE;

    /** MPU-401 status / command port. */
    private static final int MPU_STATUS = MPU_BASE + 1;

    /** MPU-401 command port (same address as status). */
    private static final int MPU_CMD = MPU_BASE + 1;

    // ========================================================================
    // Hardware defaults
    // ========================================================================

    /** Default DSP IRQ line. */
    private static final int DEFAULT_IRQ = 5;

    /** Default 8-bit DMA channel. */
    private static final int DEFAULT_DMA8 = 1;

    /** Default 16-bit DMA channel. */
    private static final int DEFAULT_DMA16 = 5;

    // ========================================================================
    // Audio timing
    // ========================================================================

    /**
     * Fixed-point carry bit used by the audio output scheduler. audioCount accumulates player clock
     * steps until this bit is set.
     */
    private static final int AUDIO_TEST = 0x40000000;

    // ========================================================================
    // MPU-401 constants
    // ========================================================================

    /** MPU status bit: data set ready (inverted logic). */
    private static final int MPU_STATUS_DSR = 0x80;

    /** MPU status bit: data read ready / output busy. */
    private static final int MPU_STATUS_DRR = 0x40;

    /** MPU reset command byte. */
    private static final int MPU_CMD_RESET = 0xFF;

    /** MPU UART mode command byte. */
    private static final int MPU_CMD_UART = 0x3F;

    /** MPU acknowledge response byte. */
    private static final int MPU_ACK = 0xFE;

    // ========================================================================
    // ADPCM constants
    // ========================================================================

    /** ADPCM mode: 4-bit Creative ADPCM. */
    private static final int ADPCM_4BIT = 1;

    /** ADPCM mode: 2.6-bit (3-bit) Creative ADPCM. */
    private static final int ADPCM_26BIT = 2;

    /** ADPCM mode: 2-bit Creative ADPCM. */
    private static final int ADPCM_2BIT = 3;

    /** Step adjustment table for 4-bit ADPCM decoding. */
    private static final int[] ADPCM4_ADJUST = {
        -1, -1, -1, -1, -1, -1, -1, -1, 0, 0, 0, 0, 1, 1, 1, 1
    };

    /** Step size table for 4-bit ADPCM decoding. */
    private static final int[] ADPCM4_SCALE = {
        230, 230, 230, 230, 307, 409, 512, 614,
        230, 230, 230, 230, 307, 409, 512, 614
    };

    // ========================================================================
    // System references
    // ========================================================================

    /** Programmable Interrupt Controller used to raise DSP IRQs. */
    private final PC486PIC pic;

    /** DMA controller used to fetch/store PCM data from/to guest memory. */
    private final PC486DMA dma;

    /** PIT used to fetch PC speaker audio for mixed output. */
    private final PC486PIT pit;

    // ========================================================================
    // Mixer
    // ========================================================================

    /** 256-byte mixer register space. */
    private final int[] mixer = new int[256];

    // Derived renderer controls, never read from guest memory on the worker.
    private final int[] audioMixer = new int[256];
    private final int[][] audioOplRegisters = new int[2][256];
    private transient PC486AudioWorker audioWorker;

    void synchronizeAudio() {
        if (audioWorker != null) audioWorker.drain();
    }

    void setAsyncSynthesisEnabled(boolean enabled) {
        if (audioWorker != null) {
            audioWorker.close();
            audioWorker = null;
        }
        if (enabled && player != null) audioWorker = new PC486AudioWorker(this);
    }

    private void syncAudioRegisters() {
        System.arraycopy(mixer, 0, audioMixer, 0, 256);
        for (int bank = 0; bank < 2; bank++)
            System.arraycopy(oplRegisters[bank], 0, audioOplRegisters[bank], 0, 256);
    }

    private void queueAudioEvent(int type, int a, int b, int c) {
        if (audioWorker != null) audioWorker.append(type, a, b, c);
        else renderAudioEvent(type, a, b, c);
    }

    void renderAudioEvent(int type, int a, int b, int c) {
        if (type == PC486AudioWorker.OPL) {
            audioOplRegisters[a][b] = c;
            if (a == 0) handleOplSynthRegisterWrite(b, c);
        } else if (type == PC486AudioWorker.MIXER) audioMixer[a] = b;
        else renderOutputSample(a, b, c);
    }

    /** Currently selected mixer register index. */
    private int mixerIndex;

    // ========================================================================
    // DSP read-back FIFO
    // ========================================================================

    /** DSP read-back FIFO buffer (power-of-two size). */
    private final int[] readQueue = new int[128];

    /** Read position inside the DSP response FIFO. */
    private int readPos;

    /** Number of pending bytes in the DSP response FIFO. */
    private int readCount;

    // ========================================================================
    // DSP command state machine
    // ========================================================================

    /** Temporary parameter buffer for DSP commands. */
    private final int[] params = new int[4];

    /** DSP command waiting for parameters, or -1 if idle. */
    private int pendingCommand = -1;

    /** DSP reset line state. */
    private boolean resetLine;

    /** Number of parameters still required by the pending DSP command. */
    private int neededParams;

    /** Number of parameters already received for the pending DSP command. */
    private int paramCount;

    /** DSP busy count for write-data-ready status. */
    private int busyCount;

    /** DSP test register (read back via command 0xE8). */
    private int testRegister;

    /** ASP/CSP register file used by a few probing commands. */
    private final int[] aspRegisters = new int[256];

    /** SB16 ASP/CSP internal RAM and mode state. */
    private final int[] aspRam = new int[2048];

    private final int[] dsp8051Ram = new int[256];
    private int aspMode;
    private int aspRamIndex;
    private int aspDataLength;

    // ========================================================================
    // Audio clock / timing
    // ========================================================================

    /** Current CPU clock frequency used for timing conversions. */
    private int cpuClock = 0;

    /** Per-cycle audio accumulator increment for the host sound player. */
    private int audioAdd;

    /** Fixed-point audio accumulator. */
    private int audioCount;

    /** DSP phase accumulator to convert CPU cycles into sample steps. */
    private int dspPhase;

    // ========================================================================
    // Playback state
    // ========================================================================

    /** Current playback sample rate in Hz. */
    private int sampleRate = 22050;

    /** Legacy Sound Blaster time constant register value. */
    private int timeConstant = 0xD3;

    /** Active block length for DMA or auto-init playback (in samples). */
    private int blockSize = 0x10000;

    /** Samples remaining in the current DMA block. */
    private int samplesRemaining;

    /** Remaining silent samples for DSP silence command (0x80). */
    private int silenceRemaining;

    /** DSP speaker enable flag. */
    private boolean speakerEnabled;

    /** True while DSP DMA playback is active. */
    private boolean dmaActive;

    /** Auto-init DMA playback mode flag. */
    private boolean autoInit;

    /** Playback pause state. */
    private boolean paused;

    /** True when stereo playback is enabled. */
    private boolean stereoMode;
    /** SB16 Bx/Cx commands clock stereo frames; legacy SB Pro clocks channels. */
    private boolean sb16Dma;

    /** True when the current sample format is signed PCM. */
    private boolean signedMode;

    /** True when the current sample format is 16-bit PCM. */
    private boolean sixteenBitMode;

    /** True when DMA is used for recording rather than playback. */
    private boolean recordMode;

    // ========================================================================
    // ADPCM state
    // ========================================================================

    /** Current ADPCM mode (0 = none/PCM). */
    private int adpcmMode;

    /** ADPCM reference (predictor) value. */
    private int adpcmReference;

    /** ADPCM step size index. */
    private int adpcmStep;

    /** True if the first byte of an ADPCM block (reference byte) is expected. */
    private boolean adpcmUseReference;

    /** Partial ADPCM byte for sub-byte nibble extraction. */
    private int adpcmHeld;

    /** Number of nibbles remaining in the held ADPCM byte. */
    private int adpcmNibblesLeft;

    // ========================================================================
    // Stereo output
    // ========================================================================

    /**
     * Stereo samples are consumed one channel at a time. This flag tracks whether the next sample
     * belongs to the left channel.
     */
    private boolean nextStereoLeft = true;

    /** Current left output sample in unsigned 8-bit form (0..255). */
    private int currentLeft = 128;

    /** Current right output sample in unsigned 8-bit form (0..255). */
    private int currentRight = 128;

    // ========================================================================
    // IRQ management
    // ========================================================================

    /** Currently configured IRQ line number. */
    private int irqNumber = DEFAULT_IRQ;

    /** True if an IRQ is currently asserted towards the PIC. */
    private boolean irqRequested;

    /** Pending 8-bit DSP IRQ latch. */
    private boolean irq8Pending;

    /** Pending 16-bit DSP IRQ latch. */
    private boolean irq16Pending;

    // ========================================================================
    // DMA management
    // ========================================================================

    /** Configured 8-bit DMA channel. */
    private int dma8Channel = DEFAULT_DMA8;

    /** Configured 16-bit DMA channel. */
    private int dma16Channel = DEFAULT_DMA16;

    /** DMA channel currently used by playback. */
    private int dmaChannel = DEFAULT_DMA8;

    /** Single-byte DMA scratch buffer. */
    private final byte[] dmaByte = new byte[2];

    /** Debug counter: number of DMA starts. */
    private int dmaStartCount;

    /** Debug counter: number of DMA completion IRQs. */
    private int dmaIrqCount;

    /** Debug counter: number of failed DMA fetches. */
    private int dmaFailCount;

    // ========================================================================
    // E2 DMA identification
    // ========================================================================

    /** E2 identification table. */
    private static final int[][] SBE2DAT = {
        {0x01, -0x02, -0x04, 0x08, -0x10, 0x20, 0x40, -0x80, -106},
        {-0x01, 0x02, -0x04, 0x08, 0x10, -0x20, 0x40, -0x80, 165},
        {-0x01, 0x02, 0x04, -0x08, 0x10, -0x20, -0x40, 0x80, -151},
        {0x01, -0x02, 0x04, -0x08, -0x10, 0x20, -0x40, 0x80, 90}
    };

    /** E2 identification value. */
    private int e2Value;

    /** Count of E2 iterations received. */
    private int e2Count;

    // ========================================================================
    // OPL2 / OPL3 (FM synthesis) state
    // ========================================================================

    /** Number of melodic OPL channels. */
    private static final int OPL_CHANNELS = 9;

    /** Number of OPL2 operators (2 operators x 9 channels). */
    private static final int OPL_OPERATORS = 18;

    /** Reference YM3812 sample clock used for pitch calculations. */
    private static final double OPL_REFERENCE_SAMPLE_RATE = 49716.0;

    /** Internal OPL render rate used to reduce CPU load. */
    private static final int OPL_MAX_RENDER_RATE = 24858;

    /** Sine table size used by the fast waveform generator. */
    private static final int OPL_SINE_BITS = 10;

    /** Number of entries in the sine table. */
    private static final int OPL_SINE_SIZE = 1 << OPL_SINE_BITS;

    /** Mask for sine table indexing. */
    private static final int OPL_SINE_MASK = OPL_SINE_SIZE - 1;

    /** Envelope level full scale. */
    private static final int OPL_LEVEL_MAX = 256;

    /** Peak amplitude of the internal waveform table. */
    private static final int OPL_WAVE_SCALE = 1024;

    /** Envelope state: silent / inactive. */
    private static final int OPL_ENV_OFF = 0;

    /** Envelope state: attack phase. */
    private static final int OPL_ENV_ATTACK = 1;

    /** Envelope state: decay phase. */
    private static final int OPL_ENV_DECAY = 2;

    /** Envelope state: sustain hold. */
    private static final int OPL_ENV_SUSTAIN = 3;

    /** Envelope state: release phase. */
    private static final int OPL_ENV_RELEASE = 4;

    /** Maps channel number to the corresponding modulator slot index. */
    private static final int[] OPL_CHANNEL_MODULATOR = {0, 1, 2, 6, 7, 8, 12, 13, 14};

    /** Maps channel number to the corresponding carrier slot index. */
    private static final int[] OPL_CHANNEL_CARRIER = {3, 4, 5, 9, 10, 11, 15, 16, 17};

    /** Reverse mapping from operator slot index to channel number. */
    private static final int[] OPL_SLOT_TO_CHANNEL = {
        0, 1, 2, 0, 1, 2,
        3, 4, 5, 3, 4, 5,
        6, 7, 8, 6, 7, 8
    };

    /** Register-space offset for each operator slot. */
    private static final int[] OPL_SLOT_REGISTER_OFFSET = {
        0x00, 0x01, 0x02, 0x03, 0x04, 0x05,
        0x08, 0x09, 0x0A, 0x0B, 0x0C, 0x0D,
        0x10, 0x11, 0x12, 0x13, 0x14, 0x15
    };

    /** Decodes a low 5-bit register offset into a valid slot index. */
    private static final int[] OPL_OFFSET_TO_SLOT = {
        0, 1, 2, 3, 4, 5, -1, -1,
        6, 7, 8, 9, 10, 11, -1, -1,
        12, 13, 14, 15, 16, 17, -1, -1,
        -1, -1, -1, -1, -1, -1, -1, -1
    };

    /** YM3812 frequency multiplier table, scaled by 2. */
    private static final int[] OPL_MULTIPLIER_X2 = {
        1, 2, 4, 6,
        8, 10, 12, 14,
        16, 18, 20, 20,
        24, 24, 30, 30
    };

    /** Feedback strength table: larger values mean weaker feedback. */
    private static final int[] OPL_FEEDBACK_SHIFT = {31, 8, 7, 6, 5, 4, 3, 2};

    /** Fast sine lookup table. */
    private static final int[] OPL_SINE_TABLE = createOplSineTable();

    /** Fast tremolo LFO lookup table. */
    private static final int[] OPL_TREMOLO_TABLE = createOplTremoloTable();

    /** Fast vibrato LFO lookup table. */
    private static final int[] OPL_VIBRATO_TABLE = createOplVibratoTable();

    /** Sustain level table derived from the OPL 3 dB sustain steps. */
    private static final int[] OPL_SUSTAIN_TABLE = createOplSustainTable();

    /** Currently selected OPL register index. */
    private int oplIndex;

    /** Currently selected OPL register bank (0 or 1 for OPL3). */
    private int oplBank;

    /** OPL timer 1 reload value. */
    private int oplTimer1Reload;

    /** OPL timer 2 reload value. */
    private int oplTimer2Reload;

    /** OPL timer 1 down-counter. */
    private int oplTimer1Counter;

    /** OPL timer 2 down-counter. */
    private int oplTimer2Counter;

    /** True while OPL timer 1 is running. */
    private boolean oplTimer1Running;

    /** True while OPL timer 2 is running. */
    private boolean oplTimer2Running;

    /** OPL status register bits. */
    private int oplStatus;

    /** OPL3 register space (two banks of 256 registers each). */
    private final int[][] oplRegisters = new int[2][256];

    /** True when OPL3 mode is enabled (register 0x105 bit 0). */
    private boolean opl3Enabled;

    /** True when OPL2 waveform select (register 0x01 bit 5) is enabled. */
    private boolean oplWaveformSelectEnabled;

    /** Current oscillator phase for every OPL operator. */
    private final int[] oplOperatorPhase = new int[OPL_OPERATORS];

    /** Per-sample phase increment for every OPL operator. */
    private final int[] oplOperatorPhaseStep = new int[OPL_OPERATORS];

    /** Current envelope level for every OPL operator (0..256). */
    private final int[] oplEnvelopeLevel = new int[OPL_OPERATORS];

    /** Current envelope generator state for every OPL operator. */
    private final int[] oplEnvelopeState = new int[OPL_OPERATORS];

    /** Effective operator key-on state after melodic/rhythm routing. */
    private final boolean[] oplOperatorKeyOn = new boolean[OPL_OPERATORS];

    /** Latched melodic channel key-on bits from registers 0xB0..0xB8. */
    private final boolean[] oplChannelKeyOn = new boolean[OPL_CHANNELS];

    /** Latched rhythm instrument bits from register 0xBD. */
    private final boolean[] oplRhythmKeyOn = new boolean[5];

    /** Cached attack increment for every operator. */
    private final int[] oplAttackStep = new int[OPL_OPERATORS];

    /** Cached decay increment for every operator. */
    private final int[] oplDecayStep = new int[OPL_OPERATORS];

    /** Cached release increment for every operator. */
    private final int[] oplReleaseStep = new int[OPL_OPERATORS];

    /** Cached sustain target for every operator. */
    private final int[] oplSustainLevel = new int[OPL_OPERATORS];

    /** Cached operator output level after total-level and KSL scaling. */
    private final int[] oplOutputLevel = new int[OPL_OPERATORS];

    /** Cached waveform number for every operator. */
    private final int[] oplWaveform = new int[OPL_OPERATORS];

    /** Cached sustain-enable flag for every operator. */
    private final boolean[] oplSustainEnabled = new boolean[OPL_OPERATORS];

    /** Cached vibrato-enable flag for every operator. */
    private final boolean[] oplVibratoEnabled = new boolean[OPL_OPERATORS];

    /** Cached tremolo-enable flag for every operator. */
    private final boolean[] oplTremoloEnabled = new boolean[OPL_OPERATORS];

    /** Cached additive/serial algorithm flag for every channel. */
    private final boolean[] oplChannelAdditive = new boolean[OPL_CHANNELS];

    /** Cached feedback shift for every channel. */
    private final int[] oplChannelFeedbackShift = new int[OPL_CHANNELS];

    /** Previous modulator feedback sample for every channel. */
    private final int[] oplFeedback0 = new int[OPL_CHANNELS];

    /** Older modulator feedback sample for every channel. */
    private final int[] oplFeedback1 = new int[OPL_CHANNELS];

    /** Number of operators whose envelope is currently active. */
    private int oplActiveOperators;

    /** Fixed-point tremolo phase accumulator. */
    private int oplTremoloPhase;

    /** Fixed-point vibrato phase accumulator. */
    private int oplVibratoPhase;

    /** Tremolo phase increment per rendered OPL sample. */
    private int oplTremoloStep;

    /** Vibrato phase increment per rendered OPL sample. */
    private int oplVibratoStep;

    /** Pseudo-random noise generator state used for rhythm mode. */
    private int oplNoise = 0x13579BDF;

    /** Host output sample rate used for OPL resampling. */
    private int hostSampleRate = 44100;

    /** Internal OPL render rate after performance scaling. */
    private int oplRenderRate = OPL_MAX_RENDER_RATE;

    /** Fixed-point accumulator used to resample OPL output to the host rate. */
    private int oplRenderPhase;

    /** Last rendered OPL sample held for cheap sample-rate conversion. */
    private int oplHeldSample;

    // ========================================================================
    // MIDI / MPU-401
    // ========================================================================

    /** Java Sound synthesizer used as General MIDI backend. */
    private Synthesizer midiSynth;

    /** Direct MIDI channel access when the synth exposes channel objects. */
    private MidiChannel[] midiChannels;

    /** Generic MIDI receiver fallback. */
    private volatile DeferredMidi midiReceiver;

    /** True when MPU-401 UART mode is enabled. */
    private boolean mpuUartMode;

    /** Placeholder flag for intelligent mode support. */
    private boolean mpuIntelligentMode;

    /** Running-status byte for MIDI stream parsing. */
    private int midiRunningStatus;

    /** Number of expected MIDI data bytes for the current message. */
    private int midiExpectedBytes;

    /** Number of data bytes already received for the current message. */
    private int midiBytesReceived;

    /** Small MIDI message buffer for channel voice messages (status + 2 data). */
    private final int[] midiMessageBuffer = new int[3];

    /** MPU read-back FIFO. */
    private final int[] mpuReadQueue = new int[64];

    /** MPU FIFO read position. */
    private int mpuReadPos;

    /** Number of bytes currently queued for MPU reads. */
    private int mpuReadCount;

    /** Maximum temporary SysEx buffer size. */
    private static final int SYSEX_MAX = 1024;

    /** Temporary SysEx receive buffer. */
    private final byte[] sysexBuffer = new byte[SYSEX_MAX];

    /** Number of collected SysEx bytes. */
    private int sysexLen;

    /** True while a SysEx transfer is in progress. */
    private boolean sysexActive;

    /** Cached MIDI program for each of the 16 channels. */
    private final int[] channelProgram = new int[16];

    /** Cached MIDI volume (CC7) for each channel. */
    private final int[] channelVolume = new int[16];

    /** Cached MIDI pan (CC10) for each channel. */
    private final int[] channelPan = new int[16];

    /** Cached MIDI pitch bend for each channel. */
    private final int[] channelPitchBend = new int[16];

    /** Cached sustain pedal (CC64) state for each channel. */
    private final boolean[] channelSustain = new boolean[16];

    // ========================================================================
    // Tone control state (bass / treble approximation)
    // ========================================================================

    /** Previous left sample for simple low-pass/high-pass tone filtering. */
    private int prevLeftSample = 128;

    /** Previous right sample for simple low-pass/high-pass tone filtering. */
    private int prevRightSample = 128;

    // ========================================================================
    // Constructor
    // ========================================================================

    /**
     * Creates the Sound Blaster 16 emulation.
     *
     * @param pic the Programmable Interrupt Controller
     * @param dma the DMA controller
     * @param pit the Programmable Interval Timer (for PC speaker mixing)
     */
    PC486SoundBlaster(PC486PIC pic, PC486DMA dma, PC486PIT pit) {
        this(pic, dma, pit, true);
    }

    /**
     * Creates the virtual device and optionally opens the host audio/MIDI backends. PC486 still
     * keeps a dormant SB object for the memory/I/O dispatcher when the card is disabled; that
     * object must not open native JavaSound resources.
     */
    PC486SoundBlaster(PC486PIC pic, PC486DMA dma, PC486PIT pit, boolean hostAudioRequested) {
        this(pic, dma, pit, hostAudioRequested, false);
    }

    PC486SoundBlaster(
            PC486PIC pic,
            PC486DMA dma,
            PC486PIT pit,
            boolean hostAudioRequested,
            boolean threadedAudio) {
        super("Sound Blaster 16");
        this.pic = pic;
        this.dma = dma;
        this.pit = pit;

        if (hostAudioRequested) {
            if (HOST_AUDIO_ENABLED) {
                // Request a stereo host player in unsigned 8-bit PCM format.
                // 256 stereo frames (~5.8 ms at 44.1 kHz) greatly reduce native
                // SourceDataLine calls versus the legacy 44-frame/1-ms buffer,
                // while remaining well below perceptible interactive latency.
                player =
                        threadedAudio
                                ? new jemu.core.device.sound.ThreadedJavaSound(256)
                                : SoundUtil.getSoundPlayer(256, true);
                player.setFormat(SoundUtil.UPCM8);
            }
            // General MIDI is part of the normal interactive PC configuration.
            // Headless/performance probes can still suppress JavaSound MIDI
            // explicitly with -Djemu.pc486.hostMidi=false.
            if (HOST_MIDI_ENABLED) {
                initMidi();
            }
        }
        reset();
        setAsyncSynthesisEnabled(
                Boolean.parseBoolean(System.getProperty("jemu.pc486.asyncSynthesis", "true")));
    }

    // ========================================================================
    // MIDI initialization and reset
    // ========================================================================

    private void initMidi() {
        // Windows may spend seconds opening the first MIDI device. Keep this
        // off the UI thread, including when switching between PC models.
        DeferredMidi output = new DeferredMidi();
        midiReceiver = output;
        Thread opener = new Thread(output::open, "JEMU PC MIDI open");
        opener.setDaemon(true);
        opener.start();
    }

    private static final class DeferredMidi implements Receiver {
        private final java.util.ArrayDeque<MidiMessage> pending = new java.util.ArrayDeque<>();
        private Receiver target;
        private boolean closed;

        DeferredMidi() {}

        void open() {
            // Finish releasing an abandoned open before requesting another port.
            synchronized (DeferredMidi.class) {
                synchronized (this) {
                    if (closed) return;
                }
                try {
                    Receiver receiver = MidiSystem.getReceiver();
                    synchronized (this) {
                        if (closed) {
                            receiver.close();
                            return;
                        }
                        target = receiver;
                        while (!pending.isEmpty()) target.send(pending.removeFirst(), -1);
                    }
                } catch (MidiUnavailableException | RuntimeException e) {
                    close();
                    System.err.println("[SB16-MIDI] MIDI unavailable: " + e.getMessage());
                }
            }
        }

        @Override
        public synchronized void send(MidiMessage msg, long timestamp) {
            if (closed) return;
            if (target != null) {
                target.send(msg, timestamp);
            } else if (pending.size() < 1024) {
                // All MPU messages are newly allocated and sent immediately (-1).
                // Preserve startup resets and early events even on a slow driver.
                pending.addLast(msg);
            } else {
                // A stuck driver must not consume unbounded memory or play
                // a partial stream with potentially missing note-off events.
                close();
                System.err.println("[SB16-MIDI] MIDI startup queue full");
            }
        }

        synchronized boolean ready() {
            return target != null;
        }

        @Override
        public synchronized void close() {
            closed = true;
            pending.clear();
            Receiver receiver = target;
            target = null;
            if (receiver != null) receiver.close();
        }
    }

    /**
     * Resets all MPU/MIDI state and sends a GM System On message to bring the host synthesizer into
     * a well-defined state.
     */
    private void resetMidi() {
        mpuUartMode = false;
        mpuIntelligentMode = false;
        midiRunningStatus = 0;
        midiExpectedBytes = 0;
        midiBytesReceived = 0;
        mpuReadPos = 0;
        mpuReadCount = 0;
        sysexLen = 0;
        sysexActive = false;

        // Reset cached per-channel state to GM defaults.
        for (int ch = 0; ch < 16; ch++) {
            channelProgram[ch] = 0;
            channelVolume[ch] = 100;
            channelPan[ch] = 64;
            channelPitchBend[ch] = 0x2000;
            channelSustain[ch] = false;
        }

        // Reset the host synth channels to a known state.
        if (midiChannels != null) {
            for (int ch = 0; ch < midiChannels.length && ch < 16; ch++) {
                if (midiChannels[ch] != null) {
                    midiChannels[ch].allNotesOff();
                    midiChannels[ch].allSoundOff();
                    midiChannels[ch].resetAllControllers();
                    midiChannels[ch].programChange(0);
                    midiChannels[ch].controlChange(7, 100);
                    midiChannels[ch].controlChange(10, 64);
                    midiChannels[ch].setPitchBend(0x2000);
                }
            }
        }

        sendGmSystemOn();
    }

    /** Sends the General MIDI System On SysEx to the host synth. */
    private void sendGmSystemOn() {
        DeferredMidi output = midiReceiver;
        if (output == null) {
            return;
        }
        try {
            byte[] gmOn = {(byte) 0xF0, 0x7E, 0x7F, 0x09, 0x01, (byte) 0xF7};
            SysexMessage sysex = new SysexMessage();
            sysex.setMessage(gmOn, gmOn.length);
            output.send(sysex, -1);
        } catch (InvalidMidiDataException e) {
            // Ignore invalid backend behavior.
        }
    }

    // ========================================================================
    // Configuration
    // ========================================================================

    /** Updates internal timing helpers when the CPU clock changes. */
    void setCpuClock(int cpuClock) {
        synchronizeAudio();
        this.cpuClock = Math.max(1, cpuClock);
        audioAdd = player != null ? player.getClockAdder(AUDIO_TEST, this.cpuClock) : 0;
        refreshHostSampleRate();
    }

    /**
     * Reconstructs the host output sample rate from the player's fixed-point clock adder so the OPL
     * synthesizer can render at the same rate.
     */
    private void refreshHostSampleRate() {
        if (player == null || cpuClock <= 0 || audioAdd <= 0) {
            hostSampleRate = 44100;
            updateOplTiming();
            return;
        }
        long rate = ((long) audioAdd * (long) cpuClock + (AUDIO_TEST / 2L)) / AUDIO_TEST;
        if (rate < 8000L) {
            rate = 44100L;
        } else if (rate > 192000L) {
            rate = 192000L;
        }
        hostSampleRate = (int) rate;
        updateOplTiming();
    }

    /**
     * Applies externally configured hardware options (IRQ, DMA channels). Only valid Sound Blaster
     * 16 combinations are accepted.
     */
    void configureHardwareOptions(int irq, int dma8, int dma16) {
        if (irq == 2 || irq == 5 || irq == 7 || irq == 10) {
            if (pic != null && irqRequested) {
                pic.cancelIRQ(irqNumber);
                irqRequested = false;
            }
            irqNumber = irq;
        }
        if (dma8 == 0 || dma8 == 1 || dma8 == 3) {
            dma8Channel = dma8;
        }
        if (dma16 == 5 || dma16 == 6 || dma16 == 7) {
            dma16Channel = dma16;
        }

        dmaChannel = dma8Channel;
        mixer[0x80] = irqRegisterValue();
        mixer[0x81] = dmaRegisterValue();
        updateDspIrqLine();
    }

    /** Re-synchronizes derived register values after emulator state restore. */
    void afterStateRestore() {
        synchronizeAudio();
        syncAudioRegisters();
        boolean emptyAspRam = true;
        for (int value : aspRam) {
            if (value != 0) {
                emptyAspRam = false;
                break;
            }
        }
        if (emptyAspRam) {
            Arrays.fill(aspRam, 0xFF);
        }
        if (dsp8051Ram[0x0E] == 0 && dsp8051Ram[0x0F] == 0 && dsp8051Ram[0x37] == 0) {
            dsp8051Ram[0x0E] = 0xFF;
            dsp8051Ram[0x0F] = 0x07;
            dsp8051Ram[0x37] = 0x38;
        }
        if (pendingCommand >= 0) {
            neededParams = commandParamCount(pendingCommand);
            if (paramCount >= neededParams) {
                int command = pendingCommand;
                pendingCommand = -1;
                executeCommand(command);
            }
        }
        if (!dmaActive
                && !irq8Pending
                && !irq16Pending
                && !irqRequested
                && pendingCommand < 0
                && readCount == 0) {
            irqNumber = DEFAULT_IRQ;
            dma8Channel = DEFAULT_DMA8;
            dma16Channel = DEFAULT_DMA16;
            dmaChannel = dma8Channel;
        }
        mixer[0x80] = irqRegisterValue();
        mixer[0x81] = dmaRegisterValue();
        updateDspIrqLine();
    }

    // ========================================================================
    // Full device reset
    // ========================================================================

    /** Performs a full device reset including mixer, DSP, OPL and MIDI. */
    @Override
    public void reset() {
        synchronizeAudio();
        if (pic != null && irqRequested) {
            pic.cancelIRQ(irqNumber);
        }

        irqNumber = DEFAULT_IRQ;
        dma8Channel = DEFAULT_DMA8;
        dma16Channel = DEFAULT_DMA16;
        dmaChannel = dma8Channel;

        // Initialize mixer to SB16 power-on defaults.
        Arrays.fill(mixer, 0);
        mixer[0x04] = 0xCC; // Voice volume L/R
        mixer[0x0A] = 0x00; // Mic volume
        mixer[0x0E] = 0x00; // Output control (mono, no filter)
        mixer[0x22] = 0xCC; // Master volume L/R
        mixer[0x26] = 0xCC; // FM volume L/R
        mixer[0x28] = 0xCC; // CD volume L/R
        mixer[0x2E] = 0xCC; // Line volume L/R
        mixer[0x30] = 0xC0; // Master left  (SB16 style)
        mixer[0x31] = 0xC0; // Master right (SB16 style)
        mixer[0x32] = 0xC0; // Voice left
        mixer[0x33] = 0xC0; // Voice right
        mixer[0x34] = 0xC0; // FM left
        mixer[0x35] = 0xC0; // FM right
        mixer[0x36] = 0xC0; // CD left
        mixer[0x37] = 0xC0; // CD right
        mixer[0x38] = 0xC0; // Line left
        mixer[0x39] = 0xC0; // Line right
        mixer[0x3A] = 0x00; // Mic volume (SB16)
        mixer[0x3B] = 0x80; // PC speaker volume
        mixer[0x3C] = 0xDF; // Output switches
        mixer[0x3D] = 0xDF; // Input switches left
        mixer[0x3E] = 0xDF; // Input switches right
        mixer[0x3F] = 0x00; // Input gain left
        mixer[0x40] = 0x00; // Input gain right
        mixer[0x41] = 0x00; // Output gain left
        mixer[0x42] = 0x00; // Output gain right
        mixer[0x43] = 0x00; // AGC
        mixer[0x44] = 0x80; // Treble left
        mixer[0x45] = 0x80; // Treble right
        mixer[0x46] = 0x80; // Bass left
        mixer[0x47] = 0x80; // Bass right
        mixer[0x80] = irqRegisterValue();
        mixer[0x81] = dmaRegisterValue();

        // DSP state
        readPos = 0;
        readCount = 0;
        mixerIndex = 0;
        resetLine = false;
        pendingCommand = -1;
        neededParams = 0;
        paramCount = 0;

        sampleRate = 22050;
        timeConstant = 0xD3;
        testRegister = 0;
        blockSize = 0x10000;
        samplesRemaining = 0;
        silenceRemaining = 0;
        speakerEnabled = true;
        dmaActive = false;
        autoInit = false;
        paused = false;
        stereoMode = false;
        sb16Dma = false;
        signedMode = false;
        sixteenBitMode = false;
        recordMode = false;
        nextStereoLeft = true;
        currentLeft = 128;
        currentRight = 128;
        prevLeftSample = 128;
        prevRightSample = 128;
        dspPhase = 0;
        audioCount = 0;
        irqRequested = false;
        irq8Pending = false;
        irq16Pending = false;
        dmaStartCount = 0;
        dmaIrqCount = 0;
        dmaFailCount = 0;

        // ADPCM state
        adpcmMode = 0;
        adpcmReference = 128;
        adpcmStep = 0;
        adpcmUseReference = false;
        adpcmHeld = 0;
        adpcmNibblesLeft = 0;

        // E2 identification
        e2Value = 0xAA;
        e2Count = 0;

        // ASP registers
        Arrays.fill(aspRegisters, 0);
        Arrays.fill(aspRam, 0xFF);
        Arrays.fill(dsp8051Ram, 0);
        dsp8051Ram[0x0E] = 0xFF;
        dsp8051Ram[0x0F] = 0x07;
        dsp8051Ram[0x37] = 0x38;
        aspMode = 0;
        aspRamIndex = 0;
        aspDataLength = 0;
        aspRegisters[0x05] = 0x01;
        aspRegisters[0x09] = 0xF8;

        resetOpl();
        syncAudioRegisters();
        resetMidi();
    }

    // ========================================================================
    // Main cycle update
    // ========================================================================

    /**
     * Main per-cycle update entry point called at CPU clock rate.
     *
     * <p>Responsibilities: - Advance OPL timers - Advance DSP sample consumption according to CPU
     * time - Periodically emit a stereo sample to the host audio player
     */
    @Override
    public void cycle() {
        advanceCycles(1);
    }

    void advanceCycles(int cycles) {
        if (cycles <= 0) {
            return;
        }

        clockOplTimers(cycles);
        clockDspToCpuTime(cycles);

        if (audioAdd == 0 || player == null) {
            return;
        }

        long nextAudioCount = (audioCount & (AUDIO_TEST - 1)) + (long) audioAdd * cycles;
        while (nextAudioCount >= AUDIO_TEST) {
            nextAudioCount -= AUDIO_TEST;

            queueAudioEvent(
                    PC486AudioWorker.SAMPLE,
                    currentLeft,
                    currentRight,
                    pit != null ? pit.getSpeakerSample() : 128);
        }
        audioCount = (int) nextAudioCount;
    }

    private void renderOutputSample(int left, int right, int speaker) {
        // Render one OPL sample at the host output rate.
        int fmCentered = synthesizeOplSampleCentered();

        // Apply per-source mixer volume controls.
        int outLeft = applyMixerVolume(left, true);
        int outRight = applyMixerVolume(right, false);
        if (fmCentered != 0) {
            outLeft = mixUnsigned8(outLeft, applyFmMixerVolume(fmCentered, true));
            outRight = mixUnsigned8(outRight, applyFmMixerVolume(fmCentered, false));
        }

        // Apply bass/treble tone control approximation to the mixed signal.
        outLeft = applyToneControl(outLeft, true);
        outRight = applyToneControl(outRight, false);

        // Mix DSP/OPL output with PC speaker and write to host player.
        player.writeStereo(mixUnsigned8(outLeft, speaker), mixUnsigned8(outRight, speaker));
    }

    // ========================================================================
    // Mixer volume and tone processing
    // ========================================================================

    /**
     * Applies master and voice volume scaling from mixer registers.
     *
     * <p>The SB16 mixer uses 5-bit volume fields (bits 7..3) for most registers.
     *
     * @param sample unsigned 8-bit input sample (0..255)
     * @param isLeft true for left channel, false for right
     * @return scaled unsigned 8-bit sample
     */
    private int applyMixerVolume(int sample, boolean isLeft) {
        int voiceReg = isLeft ? 0x32 : 0x33;
        int centered = sample - 128;
        return clamp8u(applySourceAndMasterVolume(centered, voiceReg, isLeft) + 128);
    }

    /**
     * Applies the dedicated FM mixer path (registers 0x34 / 0x35) and the master/output gain
     * controls to a centered signed OPL sample.
     */
    private int applyFmMixerVolume(int centeredSample, boolean isLeft) {
        int fmReg = isLeft ? 0x34 : 0x35;
        return clamp8u(applySourceAndMasterVolume(centeredSample, fmReg, isLeft) + 128);
    }

    /** Shared mixer helper used by the DSP voice and FM paths. */
    private int applySourceAndMasterVolume(int centered, int sourceReg, boolean isLeft) {
        int masterReg = isLeft ? 0x30 : 0x31;
        int outputGainReg = isLeft ? 0x41 : 0x42;

        int masterVol = (audioMixer[masterReg] >> 3) & 0x1F;
        int sourceVol = (audioMixer[sourceReg] >> 3) & 0x1F;
        int outputGain = (audioMixer[outputGainReg] >> 6) & 0x03;

        centered = centered * sourceVol / 31;
        centered = centered * masterVol / 31;
        if (outputGain > 0) {
            centered <<= outputGain;
        }
        return centered;
    }

    /**
     * Applies a simple bass/treble tone control approximation.
     *
     * <p>The SB16 mixer registers 0x44-0x47 define treble/bass for each channel. This uses a
     * first-order IIR filter to approximate the effect: - Bass boost/cut = low-pass filter emphasis
     * - Treble boost/cut = high-pass filter emphasis
     *
     * @param sample unsigned 8-bit input sample
     * @param isLeft true for left channel
     * @return tone-adjusted unsigned 8-bit sample
     */
    private int applyToneControl(int sample, boolean isLeft) {
        int trebleReg = isLeft ? 0x44 : 0x45;
        int bassReg = isLeft ? 0x46 : 0x47;

        // SB16 treble/bass: 4 bits (7..4), center = 8, range 0..15.
        int treble = (audioMixer[trebleReg] >> 4) & 0x0F;
        int bass = (audioMixer[bassReg] >> 4) & 0x0F;

        // Only apply filtering when controls differ from center (8).
        if (treble == 8 && bass == 8) {
            if (isLeft) prevLeftSample = sample;
            else prevRightSample = sample;
            return sample;
        }

        int prev = isLeft ? prevLeftSample : prevRightSample;
        int centered = sample - 128;
        int prevCentered = prev - 128;

        // Simple low-pass component (bass emphasis).
        // alpha = 0 means no low-pass (bass cut), 1.0 means full low-pass (bass boost).
        // Map bass 0..15 to alpha fraction: 0 => 0/16, 15 => 15/16.
        int lowPass = (prevCentered * bass + centered * (16 - bass)) / 16;

        // Simple high-pass component (treble emphasis).
        // Treble boosts the difference between current and previous sample.
        int highPass = centered + (centered - prevCentered) * (treble - 8) / 16;

        // Blend: bass controls the low-frequency shape, treble the high-frequency.
        int result = (lowPass + highPass) / 2;

        if (isLeft) prevLeftSample = sample;
        else prevRightSample = sample;

        return clamp8u(result + 128);
    }

    /** Mixes two unsigned 8-bit mono samples with saturation (additive around center). */
    private int mixUnsigned8(int pcm, int speaker) {
        int mixed = 128 + (pcm - 128) + (speaker - 128);
        if (mixed < 0) return 0;
        if (mixed > 255) return 255;
        return mixed;
    }

    // ========================================================================
    // DSP timing
    // ========================================================================

    /**
     * Advances the DSP playback engine proportionally to the CPU clock. Converts CPU cycles into
     * consumed DSP samples at the configured rate.
     */
    private void clockDspToCpuTime(int cpuCycles) {
        // Im Leerlauf nicht pro CPU-Tick sampleRate/cpuClock verrechnen.
        // Direct-DAC-Ausgabe bleibt erhalten, weil currentLeft/currentRight
        // direkt im Audio-Mixer ausgegeben werden; hier muss nur DMA/Silence/
        // Recording zeitlich fortschreiten.
        if (!dmaActive && silenceRemaining <= 0 && !recordMode) {
            return;
        }
        int clock = cpuClock > 0 ? cpuClock : 1;
        int rate = sampleRate > 0 ? sampleRate : 1;
        dspPhase += rate * (cpuCycles > 0 ? cpuCycles : 1);
        while (dspPhase >= clock) {
            dspPhase -= clock;
            boolean stereoFrame = sb16Dma && stereoMode && dmaActive && silenceRemaining <= 0;
            consumeDspSample();
            if (stereoFrame && dmaActive) {
                consumeDspSample();
            }
        }
    }

    // ========================================================================
    // DSP sample consumption
    // ========================================================================

    /**
     * Consumes one logical DSP sample step.
     *
     * <p>Handles: - pause state - silence blocks - 8-bit / 16-bit DMA fetch - ADPCM decoding - mono
     * / stereo sample routing - block completion with IRQ generation
     */
    private void consumeDspSample() {
        if (paused) {
            return;
        }

        // Handle DSP silence command (0x80).
        if (silenceRemaining > 0) {
            silenceRemaining--;
            if (speakerEnabled) {
                currentLeft = 128;
                currentRight = 128;
            }
            if (silenceRemaining == 0) {
                raiseDspIrq();
            }
            return;
        }

        if (!dmaActive) {
            return;
        }

        // Recording mode: we write silence to guest memory.
        if (recordMode) {
            consumeRecordSample();
            return;
        }

        int sample;

        // ADPCM playback mode.
        if (adpcmMode != 0) {
            sample = consumeAdpcmSample();
        } else if (sixteenBitMode) {
            // 16-bit PCM: read two bytes in little-endian order.
            int lo = readDmaByte();
            int hi = readDmaByte();
            if (lo < 0 || hi < 0) {
                dmaFailCount++;
                if (DMA_TRACE) {
                    System.out.printf(
                            "[SB16-DMA] 16-bit DMA read FAILED on ch%d "
                                    + "(samplesRemaining=%d)%n",
                            dmaChannel, samplesRemaining);
                    if (dma != null) {
                        System.out.println("[SB16-DMA]   " + dma.getChannelState(dmaChannel));
                    }
                }
                sample = 128;
                samplesRemaining--;
                if (samplesRemaining <= 0) finishDmaBlock();
                return;
            }

            int word = lo | (hi << 8);
            // Convert to signed, then down-scale to unsigned 8-bit for output.
            int signed = signedMode ? (short) word : (word - 0x8000);
            sample = clamp8u(128 + (signed >> 8));
        } else {
            // 8-bit PCM: read one byte.
            int value = readDmaByte();
            if (value < 0) {
                dmaFailCount++;
                if (DMA_TRACE) {
                    System.out.printf("[SB16-DMA] 8-bit DMA read FAILED on ch%d%n", dmaChannel);
                }
                sample = 128;
                samplesRemaining--;
                if (samplesRemaining <= 0) finishDmaBlock();
                return;
            }
            // Unsigned 8-bit is used directly; signed 8-bit is re-centered.
            sample = signedMode ? clamp8u(128 + (byte) value) : value;
        }

        // Route sample to output channels.
        outputSample(sample);

        samplesRemaining--;
        if (samplesRemaining <= 0) {
            finishDmaBlock();
        }
    }

    /**
     * Routes a decoded sample to the left/right output channels.
     *
     * @param sample unsigned 8-bit sample value
     */
    private void outputSample(int sample) {
        if (!speakerEnabled) {
            currentLeft = 128;
            currentRight = 128;
        } else if (stereoMode) {
            if (nextStereoLeft) {
                currentLeft = sample;
            } else {
                currentRight = sample;
            }
            nextStereoLeft = !nextStereoLeft;
        } else {
            currentLeft = sample;
            currentRight = sample;
        }
    }

    // ========================================================================
    // ADPCM decoding
    // ========================================================================

    /**
     * Consumes one ADPCM-encoded sample from DMA and decodes it to unsigned 8-bit.
     *
     * <p>Supports Creative ADPCM 4-bit, 2.6-bit (3-bit) and 2-bit modes.
     *
     * @return unsigned 8-bit decoded sample
     */
    private int consumeAdpcmSample() {
        // If we need a reference byte at block start.
        if (adpcmUseReference) {
            int ref = readDmaByte();
            if (ref < 0) {
                return 128;
            }
            adpcmReference = ref & 0xFF;
            adpcmStep = 0;
            adpcmUseReference = false;
            adpcmNibblesLeft = 0;
        }

        switch (adpcmMode) {
            case ADPCM_4BIT:
                return decodeAdpcm4bit();
            case ADPCM_26BIT:
                return decodeAdpcm26bit();
            case ADPCM_2BIT:
                return decodeAdpcm2bit();
            default:
                return 128;
        }
    }

    /**
     * Decodes one 4-bit Creative ADPCM sample.
     *
     * <p>Each DMA byte contains two 4-bit nibbles (high nibble first).
     */
    private int decodeAdpcm4bit() {
        int nibble;
        if (adpcmNibblesLeft == 0) {
            int raw = readDmaByte();
            if (raw < 0) return clamp8u(adpcmReference);
            adpcmHeld = raw & 0xFF;
            nibble = (adpcmHeld >> 4) & 0x0F;
            adpcmNibblesLeft = 1;
        } else {
            nibble = adpcmHeld & 0x0F;
            adpcmNibblesLeft = 0;
        }

        // Decode using Creative's ADPCM 4-bit algorithm.
        int delta;
        int sign = (nibble & 0x08) != 0 ? -1 : 1;
        int magnitude = nibble & 0x07;

        delta = (magnitude * adpcmScaleFor4bit() / 4) + (adpcmScaleFor4bit() / 8);
        adpcmReference = clamp8u(adpcmReference + sign * delta);

        // Adjust step size.
        adpcmStep += ADPCM4_ADJUST[nibble & 0x0F];
        if (adpcmStep < 0) adpcmStep = 0;
        if (adpcmStep > 7) adpcmStep = 7;

        return adpcmReference;
    }

    /** Returns the scale factor for the current 4-bit ADPCM step index. */
    private int adpcmScaleFor4bit() {
        // Simple exponential step sizes matching Creative's 4-bit ADPCM.
        int[] scales = {1, 1, 2, 4, 8, 16, 32, 64};
        return scales[adpcmStep & 0x07];
    }

    /**
     * Decodes one 2.6-bit (3-bit) Creative ADPCM sample.
     *
     * <p>Each DMA byte contains three 2.6-bit samples packed in various bit positions. The encoding
     * packs 3 samples per byte in groups of 3+3+2 bits.
     */
    private int decodeAdpcm26bit() {
        int nibble;
        if (adpcmNibblesLeft == 0) {
            int raw = readDmaByte();
            if (raw < 0) return clamp8u(adpcmReference);
            adpcmHeld = raw & 0xFF;
            nibble = (adpcmHeld >> 5) & 0x07;
            adpcmNibblesLeft = 2;
        } else if (adpcmNibblesLeft == 2) {
            nibble = (adpcmHeld >> 2) & 0x07;
            adpcmNibblesLeft = 1;
        } else {
            nibble = adpcmHeld & 0x03;
            adpcmNibblesLeft = 0;
            // Only 2 bits for the last sample; extend to 3-bit range.
            nibble <<= 1;
        }

        int sign = (nibble & 0x04) != 0 ? -1 : 1;
        int magnitude = nibble & 0x03;
        int scale = adpcmScaleFor26bit();
        int delta = magnitude * scale + (scale / 2);
        adpcmReference = clamp8u(adpcmReference + sign * delta);

        // Simple step adaptation for 2.6-bit mode.
        if (magnitude >= 2) {
            adpcmStep = Math.min(adpcmStep + 1, 5);
        } else {
            adpcmStep = Math.max(adpcmStep - 1, 0);
        }

        return adpcmReference;
    }

    /** Returns the scale factor for 2.6-bit ADPCM. */
    private int adpcmScaleFor26bit() {
        int[] scales = {1, 1, 2, 4, 8, 16};
        return scales[Math.min(adpcmStep, scales.length - 1)];
    }

    /**
     * Decodes one 2-bit Creative ADPCM sample.
     *
     * <p>Each DMA byte contains four 2-bit samples (MSB first).
     */
    private int decodeAdpcm2bit() {
        int nibble;
        if (adpcmNibblesLeft == 0) {
            int raw = readDmaByte();
            if (raw < 0) return clamp8u(adpcmReference);
            adpcmHeld = raw & 0xFF;
            nibble = (adpcmHeld >> 6) & 0x03;
            adpcmNibblesLeft = 3;
        } else if (adpcmNibblesLeft == 3) {
            nibble = (adpcmHeld >> 4) & 0x03;
            adpcmNibblesLeft = 2;
        } else if (adpcmNibblesLeft == 2) {
            nibble = (adpcmHeld >> 2) & 0x03;
            adpcmNibblesLeft = 1;
        } else {
            nibble = adpcmHeld & 0x03;
            adpcmNibblesLeft = 0;
        }

        int sign = (nibble & 0x02) != 0 ? -1 : 1;
        int magnitude = nibble & 0x01;
        int scale = adpcmScaleFor2bit();
        int delta = magnitude * scale + (scale / 2);
        adpcmReference = clamp8u(adpcmReference + sign * delta);

        // Simple step adaptation.
        if (magnitude >= 1) {
            adpcmStep = Math.min(adpcmStep + 1, 5);
        } else {
            adpcmStep = Math.max(adpcmStep - 1, 0);
        }

        return adpcmReference;
    }

    /** Returns the scale factor for 2-bit ADPCM. */
    private int adpcmScaleFor2bit() {
        int[] scales = {1, 2, 4, 8, 16, 32};
        return scales[Math.min(adpcmStep, scales.length - 1)];
    }

    /** Resets ADPCM decoder state to initial values. */
    private void resetAdpcm() {
        adpcmMode = 0;
        adpcmReference = 128;
        adpcmStep = 0;
        adpcmUseReference = false;
        adpcmHeld = 0;
        adpcmNibblesLeft = 0;
    }

    // ========================================================================
    // Recording stub
    // ========================================================================

    /**
     * Consumes one recording sample by writing silence to guest memory via DMA.
     *
     * <p>Real SB16 hardware would feed ADC input here; this stub writes the unsigned 8-bit center
     * value (128 / 0x80) or signed zero.
     */
    private void consumeRecordSample() {
        if (dma == null || dmaChannel < 0) {
            samplesRemaining--;
            if (samplesRemaining <= 0) finishDmaBlock();
            return;
        }

        if (sixteenBitMode) {
            // Write 16-bit silence (0x0000 signed or 0x8000 unsigned center).
            byte lo, hi;
            if (signedMode) {
                lo = 0x00;
                hi = 0x00;
            } else {
                lo = 0x00;
                hi = (byte) 0x80;
            }
            byte[] buf = {lo, hi};
            dma.transferToMemory(dmaChannel, buf, 0, 2);
        } else {
            // Write 8-bit silence.
            byte[] buf = {signedMode ? 0x00 : (byte) 0x80};
            dma.transferToMemory(dmaChannel, buf, 0, 1);
        }

        samplesRemaining--;
        if (samplesRemaining <= 0) {
            finishDmaBlock();
        }
    }

    // ========================================================================
    // DMA I/O
    // ========================================================================

    /**
     * Reads one byte from guest memory through the active DMA channel.
     *
     * @return unsigned byte value (0..255), or -1 if the DMA transfer failed
     */
    private int readDmaByte() {
        if (dma == null || dmaChannel < 0) {
            return -1;
        }
        int moved = dma.transferFromMemory(dmaChannel, dmaByte, 0, 1);
        return moved == 1 ? (dmaByte[0] & 0xFF) : -1;
    }

    /**
     * Finalizes a DMA block, raises the appropriate DSP IRQ, and either restarts auto-init playback
     * or stops the DMA engine.
     */
    private void finishDmaBlock() {
        dmaIrqCount++;
        if (DMA_TRACE) {
            System.out.printf(
                    "[SB16-DMA] Block finished: ch=%d %s, raising %s IRQ%d "
                            + "(starts=%d irqs=%d fails=%d)%n",
                    dmaChannel,
                    sixteenBitMode ? "16-bit" : "8-bit",
                    sixteenBitMode ? "16-bit" : "8-bit",
                    irqNumber,
                    dmaStartCount,
                    dmaIrqCount,
                    dmaFailCount);
        }

        raiseDspIrq();

        if (autoInit) {
            samplesRemaining = blockSize;
            if (dma != null && dmaChannel >= 0) {
                dma.clearTerminalCount(dmaChannel);
            }
        } else {
            dmaActive = false;
            samplesRemaining = 0;
            resetAdpcm();
        }
    }

    // ========================================================================
    // OPL2 / OPL3 (FM synthesis)
    // ========================================================================

    /** Resets all OPL timer, register and synthesis state. */
    private void resetOpl() {
        oplIndex = 0;
        oplBank = 0;
        oplTimer1Reload = 0;
        oplTimer2Reload = 0;
        oplTimer1Counter = 0;
        oplTimer2Counter = 0;
        oplTimer1Running = false;
        oplTimer2Running = false;
        oplStatus = 0;
        opl3Enabled = false;
        oplWaveformSelectEnabled = false;
        oplActiveOperators = 0;
        oplTremoloPhase = 0;
        oplVibratoPhase = 0;
        oplNoise = 0x13579BDF;
        oplRenderPhase = 0;
        oplHeldSample = 0;
        for (int b = 0; b < 2; b++) {
            Arrays.fill(oplRegisters[b], 0);
            Arrays.fill(audioOplRegisters[b], 0);
        }
        Arrays.fill(oplOperatorPhase, 0);
        Arrays.fill(oplOperatorPhaseStep, 0);
        Arrays.fill(oplEnvelopeLevel, 0);
        Arrays.fill(oplEnvelopeState, OPL_ENV_OFF);
        Arrays.fill(oplOperatorKeyOn, false);
        Arrays.fill(oplChannelKeyOn, false);
        Arrays.fill(oplRhythmKeyOn, false);
        Arrays.fill(oplAttackStep, 1);
        Arrays.fill(oplDecayStep, 1);
        Arrays.fill(oplReleaseStep, 1);
        Arrays.fill(oplSustainLevel, 0);
        Arrays.fill(oplOutputLevel, OPL_LEVEL_MAX);
        Arrays.fill(oplWaveform, 0);
        Arrays.fill(oplSustainEnabled, false);
        Arrays.fill(oplVibratoEnabled, false);
        Arrays.fill(oplTremoloEnabled, false);
        Arrays.fill(oplChannelAdditive, false);
        Arrays.fill(oplChannelFeedbackShift, OPL_FEEDBACK_SHIFT[0]);
        Arrays.fill(oplFeedback0, 0);
        Arrays.fill(oplFeedback1, 0);
        updateOplTiming();
    }

    /** Advances OPL timers and sets overflow status bits when they expire. */
    private void clockOplTimers() {
        clockOplTimers(1);
    }

    /** Advances OPL timers by a batch of CPU cycles. */
    private void clockOplTimers(int cycles) {
        if (cycles <= 0) {
            return;
        }
        if (oplTimer1Running && (oplStatus & 0x40) == 0) {
            oplTimer1Counter -= cycles;
            if (oplTimer1Counter <= 0) {
                oplStatus |= 0xC0;
                oplTimer1Running = false;
            }
        }
        if (oplTimer2Running && (oplStatus & 0x20) == 0) {
            oplTimer2Counter -= cycles;
            if (oplTimer2Counter <= 0) {
                oplStatus |= 0xA0;
                oplTimer2Running = false;
            }
        }
    }

    /** Reads the OPL status register. */
    private int readOplStatus() {
        clockOplTimers();
        return oplStatus & 0xE0;
    }

    /** Selects the OPL register index for bank 0. */
    private void writeOplAddress(int value) {
        oplIndex = value & 0xFF;
        oplBank = 0;
    }

    /** Selects the OPL register index for bank 1 (OPL3 secondary register set). */
    private void writeOplAddressHigh(int value) {
        oplIndex = value & 0xFF;
        oplBank = 1;
    }

    /**
     * Writes OPL register data.
     *
     * <p>Timer-related registers (0x02, 0x03, 0x04) are fully handled. Bank 0 additionally drives
     * an optimized OPL2 synthesizer.
     */
    private void writeOplData(int value) {
        value &= 0xFF;
        int reg = oplIndex & 0xFF;
        oplRegisters[oplBank][reg] = value;

        if (oplBank == 1 && reg == 0x05) {
            opl3Enabled = (value & 0x01) != 0;
            queueAudioEvent(PC486AudioWorker.OPL, oplBank, reg, value);
            return;
        }
        if (oplBank != 0) {
            queueAudioEvent(PC486AudioWorker.OPL, oplBank, reg, value);
            return;
        }

        queueAudioEvent(PC486AudioWorker.OPL, oplBank, reg, value);

        switch (reg) {
            case 0x02:
                oplTimer1Reload = value;
                break;
            case 0x03:
                oplTimer2Reload = value;
                break;
            case 0x04:
                if ((value & 0x80) != 0) {
                    oplStatus &= ~0xE0;
                    oplTimer1Running = false;
                    oplTimer2Running = false;
                    break;
                }
                if ((value & 0x01) != 0 && (value & 0x40) == 0) {
                    oplTimer1Running = true;
                    oplTimer1Counter = Math.max(1, (256 - oplTimer1Reload) * 8);
                }
                if ((value & 0x02) != 0 && (value & 0x20) == 0) {
                    oplTimer2Running = true;
                    oplTimer2Counter = Math.max(1, (256 - oplTimer2Reload) * 32);
                }
                break;
            default:
                break;
        }
    }

    /** Applies bank-0 OPL2 register writes to the cached synthesis state. */
    private void handleOplSynthRegisterWrite(int reg, int value) {
        switch (reg) {
            case 0x01:
                oplWaveformSelectEnabled = (value & 0x20) != 0;
                for (int slot = 0; slot < OPL_OPERATORS; slot++) {
                    oplWaveform[slot] =
                            oplWaveformSelectEnabled ? (getOplSlotRegister(0xE0, slot) & 0x03) : 0;
                }
                break;

            case 0xBD:
                oplRhythmKeyOn[0] = (value & 0x10) != 0;
                oplRhythmKeyOn[1] = (value & 0x01) != 0;
                oplRhythmKeyOn[2] = (value & 0x08) != 0;
                oplRhythmKeyOn[3] = (value & 0x04) != 0;
                oplRhythmKeyOn[4] = (value & 0x02) != 0;
                updateOplKeyStateRouting();
                break;

            default:
                break;
        }

        if (reg >= 0x20 && reg <= 0x35
                || reg >= 0x40 && reg <= 0x55
                || reg >= 0x60 && reg <= 0x75
                || reg >= 0x80 && reg <= 0x95
                || reg >= 0xE0 && reg <= 0xF5) {
            int slot = decodeOplSlot(reg);
            if (slot >= 0) {
                updateOplSlotParams(slot);
            }
        }

        if (reg >= 0xA0 && reg <= 0xA8) {
            updateOplChannelParams(reg - 0xA0);
        } else if (reg >= 0xB0 && reg <= 0xB8) {
            int channel = reg - 0xB0;
            oplChannelKeyOn[channel] = (value & 0x20) != 0;
            oplFeedback0[channel] = 0;
            oplFeedback1[channel] = 0;
            updateOplChannelParams(channel);
            updateOplKeyStateRouting();
        } else if (reg >= 0xC0 && reg <= 0xC8) {
            updateOplChannelMixing(reg - 0xC0);
        }
    }

    /** Recomputes the effective key-on routing for melodic and rhythm mode. */
    private void updateOplKeyStateRouting() {
        boolean rhythmMode = (audioOplRegisters[0][0xBD] & 0x20) != 0;
        for (int channel = 0; channel < OPL_CHANNELS; channel++) {
            int mod = OPL_CHANNEL_MODULATOR[channel];
            int car = OPL_CHANNEL_CARRIER[channel];
            if (!rhythmMode || channel < 6) {
                boolean keyOn = oplChannelKeyOn[channel];
                setOplOperatorKeyOn(mod, keyOn);
                setOplOperatorKeyOn(car, keyOn);
            } else if (channel == 6) {
                boolean keyOn = oplRhythmKeyOn[0];
                setOplOperatorKeyOn(mod, keyOn);
                setOplOperatorKeyOn(car, keyOn);
            } else if (channel == 7) {
                setOplOperatorKeyOn(mod, oplRhythmKeyOn[1]);
                setOplOperatorKeyOn(car, oplRhythmKeyOn[2]);
            } else {
                setOplOperatorKeyOn(mod, oplRhythmKeyOn[3]);
                setOplOperatorKeyOn(car, oplRhythmKeyOn[4]);
            }
        }
    }

    /** Changes the effective key-on state of one operator. */
    private void setOplOperatorKeyOn(int slot, boolean keyOn) {
        if (slot < 0 || slot >= OPL_OPERATORS || oplOperatorKeyOn[slot] == keyOn) {
            return;
        }
        oplOperatorKeyOn[slot] = keyOn;
        if (keyOn) {
            if (oplEnvelopeState[slot] == OPL_ENV_OFF) {
                oplActiveOperators++;
            }
            oplEnvelopeState[slot] = OPL_ENV_ATTACK;
            if (oplEnvelopeLevel[slot] <= 0) {
                oplEnvelopeLevel[slot] = 1;
            }
            oplOperatorPhase[slot] = 0;
        } else if (oplEnvelopeState[slot] != OPL_ENV_OFF) {
            oplEnvelopeState[slot] = OPL_ENV_RELEASE;
        }
    }

    /** Renders one centered signed OPL sample in host sample-rate domain. */
    private int synthesizeOplSampleCentered() {
        if (oplActiveOperators <= 0) {
            oplHeldSample = 0;
            return 0;
        }
        if (((audioMixer[0x34] | audioMixer[0x35]) & 0xF8) == 0) {
            return 0;
        }

        int renderRate = oplRenderRate > 0 ? oplRenderRate : OPL_MAX_RENDER_RATE;
        int outputRate = hostSampleRate > 0 ? hostSampleRate : 44100;
        oplRenderPhase += renderRate;
        while (oplRenderPhase >= outputRate) {
            oplRenderPhase -= outputRate;
            oplHeldSample = renderOplSample();
        }
        return oplHeldSample;
    }

    /** Renders one internal OPL sample. */
    private int renderOplSample() {
        advanceOplLfo();
        stepOplNoise();

        int tremolo = currentOplTremolo();
        int vibrato = currentOplVibrato();
        boolean rhythmMode = (audioOplRegisters[0][0xBD] & 0x20) != 0;

        int mix = 0;
        int melodicChannels = rhythmMode ? 6 : OPL_CHANNELS;
        for (int channel = 0; channel < melodicChannels; channel++) {
            mix += renderOplChannel(channel, tremolo, vibrato);
        }
        if (rhythmMode) {
            mix += renderOplRhythm(tremolo, vibrato);
        }

        mix = (mix * 3) >> 2;
        if (mix < -4096) {
            mix = -4096;
        } else if (mix > 4096) {
            mix = 4096;
        }
        return mix >> 5;
    }

    /** Renders one standard 2-operator melodic OPL channel. */
    private int renderOplChannel(int channel, int tremolo, int vibrato) {
        int modSlot = OPL_CHANNEL_MODULATOR[channel];
        int carSlot = OPL_CHANNEL_CARRIER[channel];

        if (!oplOperatorKeyOn[modSlot]
                && !oplOperatorKeyOn[carSlot]
                && oplEnvelopeState[modSlot] == OPL_ENV_OFF
                && oplEnvelopeState[carSlot] == OPL_ENV_OFF) {
            return 0;
        }

        int feedbackMod = 0;
        int feedbackShift = oplChannelFeedbackShift[channel];
        if (feedbackShift < 31) {
            feedbackMod = (oplFeedback0[channel] + oplFeedback1[channel]) >> feedbackShift;
        }

        int mod = renderOplOperator(modSlot, feedbackMod, tremolo, vibrato);
        oplFeedback1[channel] = oplFeedback0[channel];
        oplFeedback0[channel] = mod;

        if (oplChannelAdditive[channel]) {
            int car = renderOplOperator(carSlot, 0, tremolo, vibrato);
            return (mod + car) >> 1;
        }
        return renderOplOperator(carSlot, mod >> 3, tremolo, vibrato);
    }

    /** Renders the OPL2 rhythm-mode voices (channels 6..8). */
    private int renderOplRhythm(int tremolo, int vibrato) {
        int noisePhase = ((oplNoise >>> 3) & 1) != 0 ? 48 : -48;
        int mix = (renderOplChannel(6, tremolo, vibrato) * 5) >> 2;
        mix += renderOplOperator(13, noisePhase, tremolo, vibrato) >> 1;
        mix += (renderOplOperator(16, noisePhase << 1, tremolo, vibrato) * 5) >> 3;
        mix += (renderOplOperator(14, 0, tremolo, vibrato) * 5) >> 3;
        mix += renderOplOperator(17, noisePhase, tremolo, vibrato) >> 1;
        return mix;
    }

    /** Renders one OPL operator with cached parameters. */
    private int renderOplOperator(int slot, int phaseModIndex, int tremolo, int vibrato) {
        int env = advanceOplEnvelope(slot);
        if (env <= 0) {
            return 0;
        }

        int step = oplOperatorPhaseStep[slot];
        if (step <= 0) {
            return 0;
        }
        if (oplVibratoEnabled[slot]) {
            step += (int) (((long) step * vibrato) >> 10);
            if (step < 0) {
                step = 0;
            }
        }
        oplOperatorPhase[slot] += step;

        int gain = (env * oplOutputLevel[slot]) >> 8;
        if (gain <= 0) {
            return 0;
        }
        if (oplTremoloEnabled[slot]) {
            gain = (gain * (OPL_LEVEL_MAX - tremolo)) >> 8;
            if (gain <= 0) {
                return 0;
            }
        }

        int wave = lookupOplWave(slot, oplOperatorPhase[slot], phaseModIndex);
        return (wave * gain) >> 8;
    }

    /** Advances one operator envelope and returns the current amplitude. */
    private int advanceOplEnvelope(int slot) {
        int oldState = oplEnvelopeState[slot];
        int state = oldState;
        int level = oplEnvelopeLevel[slot];

        switch (state) {
            case OPL_ENV_OFF:
                return 0;

            case OPL_ENV_ATTACK:
                level += oplAttackStep[slot];
                if (level >= OPL_LEVEL_MAX) {
                    level = OPL_LEVEL_MAX;
                    state = OPL_ENV_DECAY;
                }
                if (!oplOperatorKeyOn[slot]) {
                    state = OPL_ENV_RELEASE;
                }
                break;

            case OPL_ENV_DECAY:
                int target = oplSustainEnabled[slot] ? oplSustainLevel[slot] : 0;
                if (level > target) {
                    level -= oplDecayStep[slot];
                    if (level <= target) {
                        level = target;
                        if (oplSustainEnabled[slot] && oplOperatorKeyOn[slot]) {
                            state = OPL_ENV_SUSTAIN;
                        } else if (level == 0) {
                            state = OPL_ENV_OFF;
                        } else {
                            state = OPL_ENV_RELEASE;
                        }
                    }
                } else {
                    state =
                            oplSustainEnabled[slot] && oplOperatorKeyOn[slot]
                                    ? OPL_ENV_SUSTAIN
                                    : (level > 0 ? OPL_ENV_RELEASE : OPL_ENV_OFF);
                }
                if (!oplOperatorKeyOn[slot]) {
                    state = OPL_ENV_RELEASE;
                }
                break;

            case OPL_ENV_SUSTAIN:
                level = oplSustainLevel[slot];
                if (!oplOperatorKeyOn[slot]) {
                    state = OPL_ENV_RELEASE;
                }
                break;

            case OPL_ENV_RELEASE:
                level -= oplReleaseStep[slot];
                if (level <= 0) {
                    level = 0;
                    state = OPL_ENV_OFF;
                }
                break;

            default:
                level = 0;
                state = OPL_ENV_OFF;
                break;
        }

        oplEnvelopeLevel[slot] = level;
        oplEnvelopeState[slot] = state;
        if (oldState != OPL_ENV_OFF && state == OPL_ENV_OFF && oplActiveOperators > 0) {
            oplActiveOperators--;
        }
        return level;
    }

    /** Updates all cached parameters for one operator slot. */
    private void updateOplSlotParams(int slot) {
        int channel = OPL_SLOT_TO_CHANNEL[slot];
        int reg20 = getOplSlotRegister(0x20, slot);
        int reg60 = getOplSlotRegister(0x60, slot);
        int reg80 = getOplSlotRegister(0x80, slot);

        oplSustainEnabled[slot] = (reg20 & 0x20) != 0;
        oplVibratoEnabled[slot] = (reg20 & 0x40) != 0;
        oplTremoloEnabled[slot] = (reg20 & 0x80) != 0;
        oplWaveform[slot] = oplWaveformSelectEnabled ? (getOplSlotRegister(0xE0, slot) & 0x03) : 0;
        oplSustainLevel[slot] = OPL_SUSTAIN_TABLE[(reg80 >> 4) & 0x0F];

        boolean ksr = (reg20 & 0x10) != 0;
        oplAttackStep[slot] = computeOplEnvelopeStep((reg60 >> 4) & 0x0F, channel, true, ksr);
        oplDecayStep[slot] = computeOplEnvelopeStep(reg60 & 0x0F, channel, false, ksr);
        oplReleaseStep[slot] = computeOplEnvelopeStep(reg80 & 0x0F, channel, false, ksr);

        updateOplSlotPhaseStep(slot);
        updateOplSlotLevel(slot);
    }

    /** Updates cached phase and level information for both operators of a channel. */
    private void updateOplChannelParams(int channel) {
        updateOplChannelMixing(channel);
        updateOplSlotPhaseStep(OPL_CHANNEL_MODULATOR[channel]);
        updateOplSlotPhaseStep(OPL_CHANNEL_CARRIER[channel]);
        updateOplSlotLevel(OPL_CHANNEL_MODULATOR[channel]);
        updateOplSlotLevel(OPL_CHANNEL_CARRIER[channel]);
    }

    /** Updates feedback / additive routing for one channel. */
    private void updateOplChannelMixing(int channel) {
        int reg = audioOplRegisters[0][0xC0 + channel] & 0xFF;
        int feedback = (reg >> 1) & 0x07;
        oplChannelAdditive[channel] = (reg & 0x01) != 0;
        oplChannelFeedbackShift[channel] = OPL_FEEDBACK_SHIFT[feedback];
    }

    /** Updates the cached phase increment for one operator slot. */
    private void updateOplSlotPhaseStep(int slot) {
        int channel = OPL_SLOT_TO_CHANNEL[slot];
        int a0 = audioOplRegisters[0][0xA0 + channel] & 0xFF;
        int b0 = audioOplRegisters[0][0xB0 + channel] & 0xFF;
        int fnum = a0 | ((b0 & 0x03) << 8);
        int block = (b0 >> 2) & 0x07;
        int multiplierX2 = OPL_MULTIPLIER_X2[getOplSlotRegister(0x20, slot) & 0x0F];

        if (fnum == 0 || oplRenderRate <= 0) {
            oplOperatorPhaseStep[slot] = 0;
            return;
        }

        double baseFreq = fnum * OPL_REFERENCE_SAMPLE_RATE * Math.scalb(1.0, block - 20);
        double freq = baseFreq * (multiplierX2 * 0.5);
        long step = Math.round(freq * 4294967296.0 / oplRenderRate);
        if (step < 0L) {
            step = 0L;
        } else if (step > 0x7FFFFFFFL) {
            step = 0x7FFFFFFFL;
        }
        oplOperatorPhaseStep[slot] = (int) step;
    }

    /** Updates the cached output level for one operator slot. */
    private void updateOplSlotLevel(int slot) {
        int channel = OPL_SLOT_TO_CHANNEL[slot];
        int reg40 = getOplSlotRegister(0x40, slot);
        int totalLevel = reg40 & 0x3F;
        int keyScaleLevel = (reg40 >> 6) & 0x03;
        int block = (audioOplRegisters[0][0xB0 + channel] >> 2) & 0x07;
        int fnum =
                (audioOplRegisters[0][0xA0 + channel] & 0xFF)
                        | ((audioOplRegisters[0][0xB0 + channel] & 0x03) << 8);

        double attenuationDb = totalLevel * 0.75;
        if (keyScaleLevel != 0) {
            attenuationDb += keyScaleLevel * Math.max(0.0, (block - 1) * 1.5);
            attenuationDb += keyScaleLevel * ((double) fnum / 1023.0) * 3.0;
        }
        int level = (int) Math.round(OPL_LEVEL_MAX * Math.pow(10.0, -attenuationDb / 20.0));
        if (level < 0) {
            level = 0;
        } else if (level > OPL_LEVEL_MAX) {
            level = OPL_LEVEL_MAX;
        }
        oplOutputLevel[slot] = level;
    }

    /** Approximates the OPL envelope-generator speed with linear increments. */
    private int computeOplEnvelopeStep(int rate, int channel, boolean attack, boolean ksr) {
        int block = (audioOplRegisters[0][0xB0 + channel] >> 2) & 0x07;
        int effective = Math.max(0, Math.min(31, rate + (ksr ? block : (block >> 1))));
        if (effective <= 0) {
            return attack ? 1 : 1;
        }

        double seconds;
        if (attack) {
            seconds = 3.0 / Math.pow(2.0, effective * 0.34);
            seconds = Math.max(0.0035, seconds);
        } else {
            seconds = 5.5 / Math.pow(2.0, effective * 0.27);
            seconds = Math.max(0.0100, seconds);
        }

        int samples = Math.max(1, (int) Math.round(seconds * Math.max(1, oplRenderRate)));
        int step = (OPL_LEVEL_MAX + samples - 1) / samples;
        return Math.max(1, step);
    }

    /** Advances the shared OPL tremolo / vibrato LFOs. */
    private void advanceOplLfo() {
        oplTremoloPhase += oplTremoloStep;
        oplVibratoPhase += oplVibratoStep;
    }

    /** Updates the pseudo-random rhythm noise generator. */
    private void stepOplNoise() {
        oplNoise ^= (oplNoise << 13);
        oplNoise ^= (oplNoise >>> 17);
        oplNoise ^= (oplNoise << 5);
        if (oplNoise == 0) {
            oplNoise = 0x13579BDF;
        }
    }

    /** Returns the current tremolo amount (0..roughly 64). */
    private int currentOplTremolo() {
        int depth = ((audioOplRegisters[0][0xBD] & 0x80) != 0) ? 64 : 24;
        int value = OPL_TREMOLO_TABLE[(oplTremoloPhase >>> 16) & 0xFF];
        return (value * depth) >> 6;
    }

    /** Returns the current vibrato amount as a signed 10-bit fraction. */
    private int currentOplVibrato() {
        int depth = ((audioOplRegisters[0][0xBD] & 0x40) != 0) ? 16 : 8;
        int value = OPL_VIBRATO_TABLE[(oplVibratoPhase >>> 16) & 0xFF];
        return (value * depth) >> 4;
    }

    /** Rebuilds timing-dependent OPL cached state after host-rate changes. */
    private void updateOplTiming() {
        oplRenderRate = Math.min(Math.max(8000, hostSampleRate), OPL_MAX_RENDER_RATE);
        oplTremoloStep = computeLfoStep(3.7, oplRenderRate, OPL_TREMOLO_TABLE.length);
        oplVibratoStep = computeLfoStep(6.1, oplRenderRate, OPL_VIBRATO_TABLE.length);
        for (int channel = 0; channel < OPL_CHANNELS; channel++) {
            updateOplChannelParams(channel);
        }
        for (int slot = 0; slot < OPL_OPERATORS; slot++) {
            updateOplSlotParams(slot);
        }
    }

    /** Computes a 16.16 fixed-point LFO phase increment. */
    private static int computeLfoStep(double hz, int sampleRate, int tableSize) {
        if (sampleRate <= 0) {
            return 0;
        }
        return (int) Math.round(hz * tableSize * 65536.0 / sampleRate);
    }

    /** Reads one bank-0 OPL operator register by slot index. */
    private int getOplSlotRegister(int base, int slot) {
        if (slot < 0 || slot >= OPL_OPERATORS) {
            return 0;
        }
        return oplRegisters[0][base + OPL_SLOT_REGISTER_OFFSET[slot]] & 0xFF;
    }

    /** Decodes an OPL register number into an operator slot index. */
    private static int decodeOplSlot(int reg) {
        int offset = reg & 0x1F;
        return offset < OPL_OFFSET_TO_SLOT.length ? OPL_OFFSET_TO_SLOT[offset] : -1;
    }

    /** Looks up a waveform sample for one operator. */
    private int lookupOplWave(int slot, int phase, int phaseModIndex) {
        int index = ((phase >>> (32 - OPL_SINE_BITS)) + phaseModIndex) & OPL_SINE_MASK;
        int sine = OPL_SINE_TABLE[index];
        switch (oplWaveform[slot]) {
            case 1:
                return sine > 0 ? sine : 0;
            case 2:
                return sine >= 0 ? (sine << 1) - OPL_WAVE_SCALE : ((-sine) << 1) - OPL_WAVE_SCALE;
            case 3:
                return sine >= 0 ? OPL_WAVE_SCALE : -OPL_WAVE_SCALE;
            default:
                return sine;
        }
    }

    /** Builds the fast sine lookup table. */
    private static int[] createOplSineTable() {
        int[] table = new int[OPL_SINE_SIZE];
        for (int i = 0; i < table.length; i++) {
            table[i] =
                    (int) Math.round(Math.sin(i * Math.PI * 2.0 / table.length) * OPL_WAVE_SCALE);
        }
        return table;
    }

    /** Builds the tremolo LFO lookup table. */
    private static int[] createOplTremoloTable() {
        int[] table = new int[256];
        for (int i = 0; i < table.length; i++) {
            table[i] =
                    (int)
                            Math.round(
                                    (0.5 - 0.5 * Math.cos(i * Math.PI * 2.0 / table.length))
                                            * 64.0);
        }
        return table;
    }

    /** Builds the vibrato LFO lookup table. */
    private static int[] createOplVibratoTable() {
        int[] table = new int[256];
        for (int i = 0; i < table.length; i++) {
            table[i] = (int) Math.round(Math.sin(i * Math.PI * 2.0 / table.length) * 16.0);
        }
        return table;
    }

    /** Builds the sustain level table. */
    private static int[] createOplSustainTable() {
        int[] table = new int[16];
        for (int i = 0; i < table.length; i++) {
            if (i >= 15) {
                table[i] = 0;
            } else {
                table[i] = (int) Math.round(OPL_LEVEL_MAX * Math.pow(10.0, -(i * 3.0) / 20.0));
            }
        }
        return table;
    }

    // ========================================================================
    // I/O port dispatch
    // ========================================================================

    /** Reads from Sound Blaster, MPU-401 or OPL ports. */
    @Override
    public int readPort(int port) {
        port &= 0xFFFF;

        // MPU-401 ports.
        if (port == MPU_DATA) {
            return tracePortValue(port, readMpuData());
        }
        if (port == MPU_STATUS) {
            return tracePortValue(port, readMpuStatus());
        }

        // OPL3 ports (0x388-0x38B).
        if (port >= 0x388 && port <= 0x38B) {
            return tracePortValue(port, readOplStatus());
        }

        // Sound Blaster ports relative to base.
        switch (port - BASE_PORT) {
            case 0x00: // Left FM status (same as 0x388)
            case 0x08: // Left FM status (alternate)
                return tracePortValue(port, readOplStatus());
            case 0x02: // Right FM status (OPL3)
            case 0x03:
                return tracePortValue(port, readOplStatus());
            case 0x04: // Mixer address port
                return tracePortValue(port, mixerIndex & 0xFF);
            case 0x05: // Mixer data port
                return tracePortValue(port, readMixer());
            case 0x06: // ESS-specific status
                if (false) { // Simplified ESS check
                    return tracePortValue(port, (0 & 0x03) | 0x08 | (0 & 0xe0));
                }
                return tracePortValue(port, 0xFF);
            case 0x0A: // DSP read data
                return tracePortValue(port, dequeueReadData());
            case 0x0C: // DSP write status
                // Keep bit 7 clear while the command FIFO is ready. The
                // former synthetic busy toggling made IRQ/DMA probes miss
                // command bytes even though no timed write FIFO exists here.
                return tracePortValue(port, 0x00);
            case 0x0E: // DSP read status / 8-bit IRQ acknowledge
                // Creative SB16 hardware clears both DSP IRQ latches here.
                // PCem and 86Box do the same; leaving the 16-bit latch set
                // keeps the ISA IRQ asserted after driver auto-detection.
                ackAllDspIrqs();
                return tracePortValue(port, readCount > 0 ? 0xFF : 0x7F);
            case 0x0F: // 16-bit IRQ acknowledge
                ackDspIrq16();
                return tracePortValue(port, 0xFF);
            default:
                return tracePortValue(port, 0xFF);
        }
    }

    /** Writes to Sound Blaster, MPU-401 or OPL ports. */
    @Override
    public void writePort(int port, int value) {
        port &= 0xFFFF;
        value &= 0xFF;

        // MPU-401 ports.
        if (port == MPU_DATA) {
            writeMpuData(value);
            return;
        }
        if (port == MPU_CMD) {
            writeMpuCommand(value);
            return;
        }

        // OPL3 ports (0x388-0x38B).
        if (port >= 0x388 && port <= 0x38B) {
            if ((port & 1) == 0) {
                writeOplAddress(value);
            } else {
                writeOplData(value);
            }
            return;
        }

        // Sound Blaster ports relative to base.
        switch (port - BASE_PORT) {
            case 0x00: // Left FM address (bank 0)
                tracePortWrite(port, value);
                writeOplAddress(value);
                break;
            case 0x01: // Left FM data (bank 0)
                tracePortWrite(port, value);
                writeOplData(value);
                break;
            case 0x02: // Right FM address (bank 1, OPL3)
                tracePortWrite(port, value);
                writeOplAddressHigh(value);
                break;
            case 0x03: // Right FM data (bank 1, OPL3)
                tracePortWrite(port, value);
                writeOplData(value);
                break;
            case 0x04: // Mixer address
                tracePortWrite(port, value);
                mixerIndex = value;
                break;
            case 0x05: // Mixer data
                tracePortWrite(port, value);
                writeMixer(value);
                break;
            case 0x06: // DSP reset
                tracePortWrite(port, value);
                writeDspReset(value);
                break;
            case 0x08: // Left FM address (alternate, bank 0)
                tracePortWrite(port, value);
                writeOplAddress(value);
                break;
            case 0x09: // Left FM data (alternate, bank 0)
                tracePortWrite(port, value);
                writeOplData(value);
                break;
            case 0x0C: // DSP write data / command
                tracePort(
                        "OUT %03X <- %02X cmd=%02X pc=%d", port, value, pendingCommand, paramCount);
                writeDsp(value);
                break;
            default:
                break;
        }
    }

    // ========================================================================
    // MPU-401 implementation
    // ========================================================================

    /**
     * Returns the current MPU-401 status value. This implementation always reports write-ready (DRR
     * cleared).
     */
    private int readMpuStatus() {
        int status = 0;
        if (mpuReadCount > 0) {
            status &= ~MPU_STATUS_DSR; // Data available
        } else {
            status |= MPU_STATUS_DSR; // No data
        }
        status &= ~MPU_STATUS_DRR; // Always ready to receive
        return status & 0xFF;
    }

    /** Reads one byte from the MPU response FIFO. */
    private int readMpuData() {
        if (mpuReadCount > 0) {
            int value = mpuReadQueue[mpuReadPos] & 0xFF;
            mpuReadPos = (mpuReadPos + 1) % mpuReadQueue.length;
            mpuReadCount--;
            return value;
        }
        return 0xFF;
    }

    /** Queues one byte for subsequent MPU data reads. */
    private void enqueueMpuRead(int value) {
        if (mpuReadCount >= mpuReadQueue.length) {
            // Drop oldest byte on overflow.
            mpuReadPos = (mpuReadPos + 1) % mpuReadQueue.length;
            mpuReadCount--;
        }
        int writePos = (mpuReadPos + mpuReadCount) % mpuReadQueue.length;
        mpuReadQueue[writePos] = value & 0xFF;
        mpuReadCount++;
    }

    /**
     * Handles MPU-401 command writes. Only reset and UART mode are explicitly implemented. All
     * other commands receive an ACK for compatibility.
     */
    private void writeMpuCommand(int value) {
        switch (value & 0xFF) {
            case MPU_CMD_RESET:
                resetMidi();
                enqueueMpuRead(MPU_ACK);
                break;
            case MPU_CMD_UART:
                mpuUartMode = true;
                mpuIntelligentMode = false;
                midiRunningStatus = 0;
                midiExpectedBytes = 0;
                midiBytesReceived = 0;
                sysexActive = false;
                sysexLen = 0;
                enqueueMpuRead(MPU_ACK);
                break;
            default:
                // Many programs only care that the device responds.
                enqueueMpuRead(MPU_ACK);
                break;
        }
    }

    /** Handles MPU-401 data writes in UART mode. */
    private void writeMpuData(int value) {
        if (!mpuUartMode) {
            return;
        }
        processMidiByte(value & 0xFF);
    }

    // ========================================================================
    // MIDI byte stream parser
    // ========================================================================

    /**
     * MIDI byte stream parser with support for: - running status - channel voice/mode messages -
     * realtime messages - SysEx buffering and forwarding
     */
    private void processMidiByte(int b) {
        // Handle active SysEx reception.
        if (sysexActive) {
            if (b == 0xF7) {
                // End of SysEx.
                if (sysexLen < SYSEX_MAX) {
                    sysexBuffer[sysexLen++] = (byte) 0xF7;
                }
                sendSysEx();
                sysexActive = false;
                sysexLen = 0;
            } else if ((b & 0x80) != 0) {
                // Abort malformed SysEx on unexpected status byte.
                sysexActive = false;
                sysexLen = 0;
                processMidiByte(b);
            } else {
                // Accumulate SysEx data bytes.
                if (sysexLen < SYSEX_MAX) {
                    sysexBuffer[sysexLen++] = (byte) b;
                }
            }
            return;
        }

        // Status byte handling.
        if ((b & 0x80) != 0) {
            if (b == 0xF0) {
                sysexActive = true;
                sysexLen = 0;
                sysexBuffer[sysexLen++] = (byte) 0xF0;
                return;
            }
            if (b == 0xF7) {
                // Stray end-of-SysEx without start; ignore.
                return;
            }
            if (b >= 0xF8) {
                // Realtime messages can appear anywhere and do not affect running status.
                sendRealtime(b);
                return;
            }
            if (b >= 0xF0) {
                // System common messages clear running status.
                midiRunningStatus = 0;
                return;
            }

            // Channel voice/mode status byte.
            midiRunningStatus = b;
            midiExpectedBytes = midiDataLength(b);
            midiBytesReceived = 0;
            midiMessageBuffer[0] = b;
            return;
        }

        // Data byte: apply running status.
        if (midiRunningStatus == 0) {
            return;
        }

        if (midiBytesReceived == 0 && midiExpectedBytes == 0) {
            // Running status continuation.
            midiExpectedBytes = midiDataLength(midiRunningStatus);
            midiMessageBuffer[0] = midiRunningStatus;
        }

        midiBytesReceived++;
        midiMessageBuffer[midiBytesReceived] = b;

        if (midiBytesReceived >= midiExpectedBytes) {
            dispatchMidiMessage();
            midiBytesReceived = 0;
        }
    }

    /** Returns the number of data bytes required for a MIDI channel status byte. */
    private int midiDataLength(int status) {
        switch (status & 0xF0) {
            case 0x80: // Note Off
            case 0x90: // Note On
            case 0xA0: // Polyphonic Aftertouch
            case 0xB0: // Control Change
            case 0xE0: // Pitch Bend
                return 2;
            case 0xC0: // Program Change
            case 0xD0: // Channel Aftertouch
                return 1;
            default:
                return 0;
        }
    }

    /**
     * Dispatches a completed MIDI channel message to the host synthesizer. Uses direct MidiChannel
     * access when available, otherwise falls back to the generic Receiver interface.
     */
    private void dispatchMidiMessage() {
        int status = midiMessageBuffer[0] & 0xFF;
        int cmd = status & 0xF0;
        int ch = status & 0x0F;

        if (midiChannels == null || ch >= midiChannels.length || midiChannels[ch] == null) {
            sendShortMessage(
                    status,
                    midiExpectedBytes >= 1 ? midiMessageBuffer[1] : 0,
                    midiExpectedBytes >= 2 ? midiMessageBuffer[2] : 0);
            return;
        }

        MidiChannel mc = midiChannels[ch];
        int d1 = midiExpectedBytes >= 1 ? (midiMessageBuffer[1] & 0x7F) : 0;
        int d2 = midiExpectedBytes >= 2 ? (midiMessageBuffer[2] & 0x7F) : 0;

        switch (cmd) {
            case 0x80: // Note Off
                mc.noteOff(d1, d2);
                break;
            case 0x90: // Note On (velocity 0 = Note Off)
                if (d2 == 0) {
                    mc.noteOff(d1);
                } else {
                    mc.noteOn(d1, d2);
                }
                break;
            case 0xA0: // Polyphonic Aftertouch
                mc.setPolyPressure(d1, d2);
                break;
            case 0xB0: // Control Change
                handleControlChange(mc, ch, d1, d2);
                break;
            case 0xC0: // Program Change
                channelProgram[ch] = d1;
                mc.programChange(d1);
                break;
            case 0xD0: // Channel Aftertouch
                mc.setChannelPressure(d1);
                break;
            case 0xE0: // Pitch Bend
                int bend = d1 | (d2 << 7);
                channelPitchBend[ch] = bend;
                mc.setPitchBend(bend);
                break;
            default:
                sendShortMessage(status, d1, d2);
                break;
        }
    }

    /** Handles MIDI Control Change messages and mirrors selected state locally. */
    private void handleControlChange(MidiChannel mc, int ch, int cc, int value) {
        mc.controlChange(cc, value);
        switch (cc) {
            case 7: // Volume
                channelVolume[ch] = value;
                break;
            case 10: // Pan
                channelPan[ch] = value;
                break;
            case 64: // Sustain Pedal
                channelSustain[ch] = value >= 64;
                break;
            case 120: // All Sound Off
                mc.allSoundOff();
                break;
            case 121: // Reset All Controllers
                mc.resetAllControllers();
                channelVolume[ch] = 100;
                channelPan[ch] = 64;
                channelPitchBend[ch] = 0x2000;
                channelSustain[ch] = false;
                break;
            case 123: // All Notes Off
                mc.allNotesOff();
                break;
        }
    }

    /** Sends a short MIDI message through the generic receiver. */
    private void sendShortMessage(int status, int data1, int data2) {
        DeferredMidi output = midiReceiver;
        if (output == null) {
            return;
        }
        try {
            ShortMessage msg = new ShortMessage();
            int len = midiDataLength(status);
            if (len == 2) {
                msg.setMessage(status, data1, data2);
            } else if (len == 1) {
                msg.setMessage(status, data1, 0);
            } else {
                msg.setMessage(status);
            }
            output.send(msg, -1);
        } catch (InvalidMidiDataException e) {
            // Ignore malformed data from guest software.
        }
    }

    /** Sends the buffered SysEx message to the backend. */
    private void sendSysEx() {
        DeferredMidi output = midiReceiver;
        if (output == null || sysexLen <= 0) {
            return;
        }
        try {
            SysexMessage sysex = new SysexMessage();
            byte[] data = new byte[sysexLen];
            System.arraycopy(sysexBuffer, 0, data, 0, sysexLen);
            sysex.setMessage(data, sysexLen);
            output.send(sysex, -1);
        } catch (InvalidMidiDataException e) {
            // Ignore malformed SysEx sequences.
        }
    }

    /** Sends a MIDI realtime message (0xF8..0xFF). */
    private void sendRealtime(int status) {
        DeferredMidi output = midiReceiver;
        if (output == null) {
            return;
        }
        try {
            ShortMessage msg = new ShortMessage();
            msg.setMessage(status);
            output.send(msg, -1);
        } catch (InvalidMidiDataException e) {
            // Ignore backend limitations.
        }
    }

    // ========================================================================
    // Mixer register access
    // ========================================================================

    /** Writes the currently selected mixer register. */
    private void writeMixer(int value) {
        int reg = mixerIndex & 0xFF;

        if (reg == 0x00) {
            synchronizeAudio();
            // Mixer reset: restore all registers to power-on defaults.
            Arrays.fill(mixer, 0);
            mixer[0x04] = 0xCC;
            mixer[0x0A] = 0x00;
            mixer[0x22] = 0xCC;
            mixer[0x26] = 0xCC;
            mixer[0x28] = 0xCC;
            mixer[0x2E] = 0xCC;
            mixer[0x30] = 0xC0;
            mixer[0x31] = 0xC0;
            mixer[0x32] = 0xC0;
            mixer[0x33] = 0xC0;
            mixer[0x34] = 0xC0;
            mixer[0x35] = 0xC0;
            mixer[0x36] = 0xC0;
            mixer[0x37] = 0xC0;
            mixer[0x38] = 0xC0;
            mixer[0x39] = 0xC0;
            mixer[0x44] = 0x80;
            mixer[0x45] = 0x80;
            mixer[0x46] = 0x80;
            mixer[0x47] = 0x80;
            mixer[0x80] = irqRegisterValue();
            mixer[0x81] = dmaRegisterValue();
            syncAudioRegisters();
            return;
        }

        mixer[reg] = value & 0xFF;
        queueAudioEvent(PC486AudioWorker.MIXER, reg, value & 255, 0);

        // Keep runtime flags in sync with mixer register writes.
        if (reg == 0x0E) {
            stereoMode = (value & 0x02) != 0;
        } else if (reg == 0x80) {
            configureIrq(value);
        } else if (reg == 0x81) {
            configureDma(value);
        }
    }

    /**
     * Reads the currently selected mixer register. Some registers are dynamically synthesized from
     * runtime state.
     */
    private int readMixer() {
        switch (mixerIndex & 0xFF) {
            case 0x80: // IRQ select
                return irqRegisterValue();
            case 0x81: // DMA select
                return dmaRegisterValue();
            case 0x82: // IRQ status
                return (irq8Pending ? 0x01 : 0x00) | (irq16Pending ? 0x02 : 0x00);
            default:
                return mixer[mixerIndex & 0xFF] & 0xFF;
        }
    }

    /** Decodes and applies an IRQ configuration written through mixer register 0x80. */
    private void configureIrq(int value) {
        int newIrq = decodeIrq(value);
        if (newIrq < 0) {
            trace("mixer irq %02X -> no valid bit, keeping IRQ%d", value, irqNumber);
            return;
        }
        if (newIrq == irqNumber) {
            return;
        }

        trace("mixer irq %02X -> IRQ%d (was IRQ%d)", value, newIrq, irqNumber);

        if (pic != null && irqRequested) {
            pic.cancelIRQ(irqNumber);
            irqRequested = false;
        }

        irqNumber = newIrq;
        updateDspIrqLine();
    }

    /** Decodes and applies DMA channel settings from mixer register 0x81. */
    private void configureDma(int value) {
        int newDma8 = decodeDma8(value);
        int newDma16 = decodeDma16(value);
        trace(
                "mixer dma %02X -> DMA8=%d DMA16=%d (was DMA8=%d DMA16=%d)",
                value, newDma8, newDma16, dma8Channel, dma16Channel);
        dma8Channel = newDma8;
        dma16Channel = newDma16;
    }

    /** Decodes mixer IRQ bitmask into the corresponding IRQ number. */
    private static int decodeIrq(int value) {
        if ((value & 0x01) != 0) return 2;
        if ((value & 0x02) != 0) return 5;
        if ((value & 0x04) != 0) return 7;
        if ((value & 0x08) != 0) return 10;
        return -1;
    }

    /** Decodes mixer bitmask into the 8-bit DMA channel number. */
    private static int decodeDma8(int value) {
        if ((value & 0x01) != 0) return 0;
        if ((value & 0x02) != 0) return 1;
        if ((value & 0x08) != 0) return 3;
        return -1;
    }

    /** Decodes mixer bitmask into the 16-bit DMA channel number. */
    private static int decodeDma16(int value) {
        if ((value & 0x20) != 0) return 5;
        if ((value & 0x40) != 0) return 6;
        if ((value & 0x80) != 0) return 7;
        return -1;
    }

    /** Encodes the current IRQ configuration into mixer register 0x80 form. */
    private int irqRegisterValue() {
        switch (irqNumber) {
            case 2:
                return 0x01;
            case 5:
                return 0x02;
            case 7:
                return 0x04;
            case 10:
                return 0x08;
            default:
                return 0x00;
        }
    }

    /** Encodes the current DMA configuration into mixer register 0x81 form. */
    private int dmaRegisterValue() {
        int value = 0;
        switch (dma8Channel) {
            case 0:
                value |= 0x01;
                break;
            case 1:
                value |= 0x02;
                break;
            case 3:
                value |= 0x08;
                break;
        }
        switch (dma16Channel) {
            case 5:
                value |= 0x20;
                break;
            case 6:
                value |= 0x40;
                break;
            case 7:
                value |= 0x80;
                break;
        }
        return value;
    }

    // ========================================================================
    // DSP reset
    // ========================================================================

    /**
     * Handles writes to the DSP reset port (base+6). A falling edge (1->0 transition) reinitializes
     * the DSP core and queues the standard 0xAA ready byte.
     */
    private void writeDspReset(int value) {
        boolean asserted = (value & 0x01) != 0;
        if (resetLine && !asserted) {
            resetDspCore();
            enqueueReadData(0xAA);
        }
        resetLine = asserted;
    }

    /** Resets the DSP core without affecting device-level mixer or MIDI state. */
    private void resetDspCore() {
        readPos = 0;
        readCount = 0;
        pendingCommand = -1;
        neededParams = 0;
        paramCount = 0;
        dmaActive = false;
        autoInit = false;
        paused = false;
        silenceRemaining = 0;
        samplesRemaining = 0;
        sixteenBitMode = false;
        signedMode = false;
        recordMode = false;
        stereoMode = (mixer[0x0E] & 0x02) != 0;
        sb16Dma = false;
        dmaChannel = dma8Channel;
        nextStereoLeft = true;
        currentLeft = 128;
        currentRight = 128;
        resetAdpcm();
        ackAllDspIrqs();

        // Reset E2 identification state.
        e2Value = 0xAA;
        e2Count = 0;
    }

    // ========================================================================
    // DSP command processing
    // ========================================================================

    /** Accepts one DSP command or parameter byte. */
    private void writeDsp(int value) {
        if (pendingCommand >= 0) {
            params[paramCount++] = value & 0xFF;
            if (paramCount >= neededParams) {
                int cmd = pendingCommand;
                pendingCommand = -1;
                executeCommand(cmd);
            }
            return;
        }

        int count = commandParamCount(value);
        if (count > 0) {
            pendingCommand = value & 0xFF;
            neededParams = count;
            paramCount = 0;
            // SB16 ASP command 01 acknowledges the command immediately;
            // its two payload bytes follow afterwards.
            if ((value & 0xFF) == 0x01) {
                enqueueReadData(0x00);
            }
        } else {
            executeCommand(value & 0xFF);
        }
    }

    /** Returns the number of parameter bytes expected for a given DSP command. */
    private int commandParamCount(int command) {
        switch (command & 0xFF) {
                // 1-parameter commands
            case 0x04: // DSP status (SBPro)
            case 0x08: // CSP version check
            case 0x0F: // ASP get register
            case 0x10: // Direct DAC 8-bit
            case 0x40: // Set time constant
            case 0xE0: // DSP identification
            case 0xE4: // Write test register
            case 0xF9: // SB16 misc sub-commands
                return 1;

                // 2-parameter commands
            case 0x01: // ASP data length
            case 0x05: // Reserved
            case 0x0E: // ASP set register
            case 0xFA: // SB16 8051 RAM write
            case 0x14: // DMA 8-bit single-cycle
            case 0x16: // DMA 2-bit ADPCM single-cycle
            case 0x17: // DMA 2-bit ADPCM single-cycle (ref)
            case 0x24: // DMA 8-bit input single-cycle
            case 0x25: // Reserved
            case 0x41: // Set sample rate (output)
            case 0x42: // Set sample rate (input)
            case 0x48: // Set block size
            case 0x74: // DMA 4-bit ADPCM single-cycle
            case 0x75: // DMA 4-bit ADPCM single-cycle (ref)
            case 0x76: // DMA 2.6-bit ADPCM single-cycle
            case 0x77: // DMA 2.6-bit ADPCM single-cycle (ref)
            case 0x80: // Silence block
                return 2;

                // 3-parameter commands (SB16 DMA modes)
            case 0xB0:
            case 0xB1:
            case 0xB2:
            case 0xB3:
            case 0xB4:
            case 0xB5:
            case 0xB6:
            case 0xB7:
            case 0xB8:
            case 0xB9:
            case 0xBA:
            case 0xBB:
            case 0xBC:
            case 0xBD:
            case 0xBE:
            case 0xBF:
            case 0xC0:
            case 0xC1:
            case 0xC2:
            case 0xC3:
            case 0xC4:
            case 0xC5:
            case 0xC6:
            case 0xC7:
            case 0xC8:
            case 0xC9:
            case 0xCA:
            case 0xCB:
            case 0xCC:
            case 0xCD:
            case 0xCE:
            case 0xCF:
                return 3;

                // 0-parameter commands
            default:
                return 0;
        }
    }

    /**
     * Executes a fully received DSP command.
     *
     * <p>This implements the full documented SB/SBPro/SB16 DSP command set including ADPCM modes,
     * recording commands and identification.
     */
    private void executeCommand(int command) {
        trace(
                "cmd %02X params=%02X,%02X,%02X irq=%d dma8=%d dma16=%d",
                command & 0xFF,
                params[0] & 0xFF,
                params[1] & 0xFF,
                params[2] & 0xFF,
                irqNumber,
                dma8Channel,
                dma16Channel);

        switch (command & 0xFF) {

                // ---- Direct DAC / Direct ADC ----

            case 0x10: // Direct DAC 8-bit output
                setCurrentSample(params[0]);
                break;

            case 0x20: // Direct ADC 8-bit input (returns silence)
                enqueueReadData(0x80);
                break;

                // ---- Legacy 8-bit DMA output ----

            case 0x14: // DMA DAC 8-bit, single-cycle
                startDma8(false, lengthFromParams(0), 0, false);
                break;

            case 0x1C: // DMA DAC 8-bit, auto-init
                startDma8(true, blockSize, 0, false);
                break;

            case 0x90: // High-speed DMA DAC 8-bit, auto-init
            case 0x91: // High-speed DMA DAC 8-bit, single-cycle
                startDma8(command == 0x90, blockSize, 0, false);
                break;

                // ---- ADPCM DMA output ----

            case 0x16: // DMA 2-bit ADPCM, single-cycle
                startDma8(false, lengthFromParams(0), ADPCM_2BIT, false);
                break;

            case 0x17: // DMA 2-bit ADPCM, single-cycle, with reference byte
                startDma8(false, lengthFromParams(0), ADPCM_2BIT, true);
                break;

            case 0x1F: // DMA 2-bit ADPCM, auto-init, with reference byte
                startDma8(true, blockSize, ADPCM_2BIT, true);
                break;

            case 0x74: // DMA 4-bit ADPCM, single-cycle
                startDma8(false, lengthFromParams(0), ADPCM_4BIT, false);
                break;

            case 0x75: // DMA 4-bit ADPCM, single-cycle, with reference byte
                startDma8(false, lengthFromParams(0), ADPCM_4BIT, true);
                break;

            case 0x7D: // DMA 4-bit ADPCM, auto-init, with reference byte
                startDma8(true, blockSize, ADPCM_4BIT, true);
                break;

            case 0x76: // DMA 2.6-bit ADPCM, single-cycle
                startDma8(false, lengthFromParams(0), ADPCM_26BIT, false);
                break;

            case 0x77: // DMA 2.6-bit ADPCM, single-cycle, with reference byte
                startDma8(false, lengthFromParams(0), ADPCM_26BIT, true);
                break;

            case 0x7F: // DMA 2.6-bit ADPCM, auto-init, with reference byte
                startDma8(true, blockSize, ADPCM_26BIT, true);
                break;

                // ---- Legacy 8-bit DMA input (recording) ----

            case 0x24: // DMA ADC 8-bit, single-cycle
                startDmaRecord8(false, lengthFromParams(0));
                break;

            case 0x2C: // DMA ADC 8-bit, auto-init
                startDmaRecord8(true, blockSize);
                break;

            case 0x98: // High-speed DMA ADC 8-bit, auto-init
            case 0x99: // High-speed DMA ADC 8-bit, single-cycle
                startDmaRecord8(command == 0x98, blockSize);
                break;

                // ---- SB16 extended DMA commands ----

                // 16-bit DMA playback, single-cycle
            case 0xB0:
            case 0xB2:
            case 0xB4:
                startSb16Dma(false, true, false);
                break;

                // 16-bit DMA playback, auto-init
            case 0xB6:
            case 0xB8:
            case 0xBA:
            case 0xBC:
            case 0xBE:
                startSb16Dma(true, true, false);
                break;

                // 16-bit DMA recording, single-cycle
            case 0xB1:
            case 0xB3:
            case 0xB5:
                startSb16Dma(false, true, true);
                break;

                // 16-bit DMA recording, auto-init
            case 0xB7:
            case 0xB9:
            case 0xBB:
            case 0xBD:
            case 0xBF:
                startSb16Dma(true, true, true);
                break;

                // 8-bit DMA playback, single-cycle (SB16 style)
            case 0xC0:
            case 0xC2:
            case 0xC4:
                startSb16Dma(false, false, false);
                break;

                // 8-bit DMA playback, auto-init (SB16 style)
            case 0xC6:
            case 0xC8:
            case 0xCA:
            case 0xCC:
            case 0xCE:
                startSb16Dma(true, false, false);
                break;

                // 8-bit DMA recording, single-cycle (SB16 style)
            case 0xC1:
            case 0xC3:
            case 0xC5:
                startSb16Dma(false, false, true);
                break;

                // 8-bit DMA recording, auto-init (SB16 style)
            case 0xC7:
            case 0xC9:
            case 0xCB:
            case 0xCD:
            case 0xCF:
                startSb16Dma(true, false, true);
                break;

                // ---- Sample rate and timing ----

            case 0x40: // Set time constant
                timeConstant = params[0] & 0xFF;
                sampleRate = Math.max(4000, 1000000 / Math.max(1, 256 - timeConstant));
                break;

            case 0x41: // Set output sample rate (SB16)
            case 0x42: // Set input sample rate (SB16)
                sampleRate = ((params[0] & 0xFF) << 8) | (params[1] & 0xFF);
                if (sampleRate <= 0) sampleRate = 22050;
                break;

                // ---- Block size ----

            case 0x48: // Set DMA block transfer size
                blockSize = lengthFromParams(0);
                break;

                // ---- Silence ----

            case 0x80: // Silence DAC for a specified number of samples
                startSilence(lengthFromParams(0));
                break;

                // ---- ASP / CSP ----

            case 0x01: // ASP data length
                aspDataLength = (params[0] & 0xFF) | ((params[1] & 0xFF) << 8);
                aspDataLength++;
                break;

            case 0x03: // ASP status
                enqueueReadData(0x00);
                break;

            case 0x04: // ASP mode register
                aspMode = params[0] & 0xFF;
                if ((aspMode & 0x04) != 0) {
                    aspRamIndex = 0;
                }
                break;

            case 0x05: // ASP codec parameters
                break;

            case 0x08: // ASP version â€” return 0x18 for "no ASP"
                enqueueReadData(0x18);
                break;

            case 0x0E: // ASP set register
                int writeRegister = params[0] & 0xFF;
                int writeValue = params[1] & 0xFF;
                aspRegisters[writeRegister] = writeValue;
                if (writeRegister == 0x83 && (aspMode & 0x88) == 0x88) {
                    if ((aspMode & 0x08) != 0) {
                        aspRamIndex = 0;
                    }
                    aspRam[aspRamIndex] = writeValue;
                    if ((aspMode & 0x02) != 0) {
                        aspRamIndex = (aspRamIndex + 1) & 0x7FF;
                    }
                }
                break;

            case 0x0F: // ASP get register
                int readRegister = params[0] & 0xFF;
                if (readRegister == 0x83 && (aspMode & 0x88) == 0x88) {
                    if ((aspMode & 0x08) != 0) {
                        aspRamIndex = 0;
                    }
                    aspRegisters[0x83] = aspRam[aspRamIndex] & 0xFF;
                    if ((aspMode & 0x01) != 0) {
                        aspRamIndex = (aspRamIndex + 1) & 0x7FF;
                    }
                } else if (readRegister == 0x83) {
                    aspRegisters[0x83] = 0x18;
                }
                enqueueReadData(aspRegisters[readRegister]);
                break;

                // ---- Pause / Resume ----

            case 0xD0: // Pause 8-bit DMA
                paused = true;
                break;

            case 0xD4: // Resume 8-bit DMA
                paused = false;
                break;

            case 0xD5: // Pause 16-bit DMA
                paused = true;
                break;

            case 0xD6: // Resume 16-bit DMA
                paused = false;
                break;

                // ---- Speaker control ----

            case 0xD1: // Turn on speaker
                speakerEnabled = true;
                break;

            case 0xD3: // Turn off speaker
                speakerEnabled = false;
                break;

            case 0xD8: // Get speaker status
                enqueueReadData(speakerEnabled ? 0xFF : 0x00);
                break;

                // ---- Exit auto-init ----

            case 0xD9: // Exit 16-bit auto-init DMA
            case 0xDA: // Exit 8-bit auto-init DMA
                autoInit = false;
                dmaActive = false;
                raiseDspIrq();
                break;

                // ---- Identification ----

            case 0xE0: // DSP identification (returns bitwise NOT of parameter)
                enqueueReadData((~params[0]) & 0xFF);
                break;

            case 0xE1: // Get DSP version (4.05 = SB16)
                enqueueReadData(0x04); // Major
                enqueueReadData(0x05); // Minor
                break;

            case 0xE2: // DMA identification write
                handleE2Identification(params[0] & 0xFF);
                break;

            case 0xE3: // Get copyright string
                enqueueString("COPYRIGHT (C) CREATIVE TECHNOLOGY LTD, 1992.");
                break;

            case 0xE4: // Write test register
                testRegister = params[0] & 0xFF;
                break;

            case 0xE8: // Read test register
                enqueueReadData(testRegister);
                break;

                // ---- IRQ requests ----

            case 0xF2: // Force 8-bit IRQ
                raiseDspIrq(true);
                break;

            case 0xF3: // Force 16-bit IRQ
                raiseDspIrq(false);
                break;

                // ---- Miscellaneous ----

            case 0xF8: // Undocumented (returns 0x00)
                enqueueReadData(0x00);
                break;

            case 0xF9: // SB16 sub-commands
                handleF9SubCommand(params[0] & 0xFF);
                break;

            case 0xFA: // SB16 8051 RAM write
                dsp8051Ram[params[0] & 0xFF] = params[1] & 0xFF;
                break;

            default:
                // Unknown commands are silently ignored for compatibility.
                trace("UNKNOWN DSP cmd %02X (ignored)", command & 0xFF);
                break;
        }
    }

    /**
     * Handles the E2 DMA identification handshake.
     *
     * <p>This is used by some initialization routines to verify that the DSP is connected to a
     * working DMA channel.
     */
    private void handleE2Identification(int param) {
        // XOR-based identification algorithm used by Creative's CTCM driver.
        for (int i = 0; i < 8; i++) {
            if ((param & (1 << i)) != 0) {
                e2Value += SBE2DAT[e2Count & 3][i];
            }
        }
        e2Value += SBE2DAT[e2Count & 3][8];
        e2Count++;

        // Write the computed value to the DMA channel.
        if (dma != null && dma8Channel >= 0) {
            byte[] buf = {(byte) (e2Value & 0xFF)};
            if (dma.transferToMemory(dma8Channel, buf, 0, 1) == 0) {
                // If write to DMA fails, the byte is written to the CPU instead.
                enqueueReadData(e2Value & 0xFF);
            }
        }
    }

    /** Handles DSP sub-command F9 (SB16-specific queries). */
    private void handleF9SubCommand(int subCmd) {
        enqueueReadData(dsp8051Ram[subCmd & 0xFF]);
    }

    /**
     * Decodes a little-endian 16-bit length parameter pair and converts it from SB block-length
     * encoding (N-1) to a real sample count.
     */
    private int lengthFromParams(int offset) {
        return (((params[offset + 1] & 0xFF) << 8) | (params[offset] & 0xFF)) + 1;
    }

    // ========================================================================
    // DMA playback starters
    // ========================================================================

    /**
     * Starts legacy 8-bit DMA playback with optional ADPCM mode.
     *
     * @param auto true for auto-init mode
     * @param length block length in samples
     * @param adpcm ADPCM mode constant (0 = PCM)
     * @param useRef true if the first byte is an ADPCM reference byte
     */
    private void startDma8(boolean auto, int length, int adpcm, boolean useRef) {
        sb16Dma = false;
        if (dma8Channel < 0) {
            trace("startDma8 ABORT: no 8-bit DMA channel configured");
            raiseDspIrq(true);
            return;
        }

        autoInit = auto;
        sixteenBitMode = false;
        signedMode = false;
        recordMode = false;
        stereoMode = (mixer[0x0E] & 0x02) != 0;
        dmaChannel = dma8Channel;
        blockSize = Math.max(1, length);
        samplesRemaining = blockSize;
        nextStereoLeft = true;
        dmaActive = true;
        paused = false;

        // Set up ADPCM decoder.
        adpcmMode = adpcm;
        adpcmUseReference = useRef;
        if (adpcm == 0) {
            resetAdpcm();
        } else {
            adpcmNibblesLeft = 0;
            if (!useRef) {
                adpcmReference = 128;
                adpcmStep = 0;
            }
        }

        ackDspIrq();
        dmaStartCount++;

        if (DMA_TRACE) {
            System.out.printf(
                    "[SB16-DMA] startDma8: ch=%d auto=%b len=%d rate=%d adpcm=%d ref=%b%n",
                    dmaChannel, auto, blockSize, sampleRate, adpcm, useRef);
        }
    }

    /**
     * Starts legacy 8-bit DMA recording (input).
     *
     * @param auto true for auto-init mode
     * @param length block length in samples
     */
    private void startDmaRecord8(boolean auto, int length) {
        sb16Dma = false;
        if (dma8Channel < 0) {
            trace("startDmaRecord8 ABORT: no 8-bit DMA channel configured");
            raiseDspIrq(true);
            return;
        }

        autoInit = auto;
        sixteenBitMode = false;
        signedMode = false;
        recordMode = true;
        stereoMode = false;
        dmaChannel = dma8Channel;
        blockSize = Math.max(1, length);
        samplesRemaining = blockSize;
        dmaActive = true;
        paused = false;
        resetAdpcm();

        ackDspIrq();
        dmaStartCount++;

        if (DMA_TRACE) {
            System.out.printf(
                    "[SB16-DMA] startDmaRecord8: ch=%d auto=%b len=%d rate=%d%n",
                    dmaChannel, auto, blockSize, sampleRate);
        }
    }

    /**
     * Starts SB16-style DMA playback or recording.
     *
     * @param auto true for auto-init mode
     * @param sixteenBit true for 16-bit, false for 8-bit
     * @param record true for recording (input), false for playback (output)
     */
    private void startSb16Dma(boolean auto, boolean sixteenBit, boolean record) {
        sb16Dma = true;
        int modeVal = params[0] & 0xFF;
        int length = (((params[2] & 0xFF) << 8) | (params[1] & 0xFF)) + 1;
        int channel = sixteenBit ? dma16Channel : dma8Channel;

        if (channel < 0) {
            trace(
                    "startSb16Dma ABORT: no %s DMA channel configured",
                    sixteenBit ? "16-bit" : "8-bit");
            raiseDspIrq(!sixteenBit);
            return;
        }

        autoInit = auto;
        sixteenBitMode = sixteenBit;
        signedMode = (modeVal & 0x10) != 0;
        stereoMode = (modeVal & 0x20) != 0;
        recordMode = record;
        dmaChannel = channel;
        blockSize = Math.max(1, length);
        samplesRemaining = blockSize;
        nextStereoLeft = true;
        dmaActive = true;
        paused = false;
        resetAdpcm();

        ackDspIrq();
        dmaStartCount++;

        if (DMA_TRACE) {
            System.out.printf(
                    "[SB16-DMA] startSb16Dma: ch=%d %s auto=%b len=%d "
                            + "rate=%d signed=%b stereo=%b record=%b%n",
                    dmaChannel,
                    sixteenBit ? "16-bit" : "8-bit",
                    auto,
                    blockSize,
                    sampleRate,
                    signedMode,
                    stereoMode,
                    recordMode);
            if (dma != null) {
                System.out.println("[SB16-DMA]   DMA state: " + dma.getChannelState(channel));
            }
        }
    }

    /** Starts a block of silence output for DSP command 0x80. */
    private void startSilence(int length) {
        silenceRemaining = Math.max(1, length);
        currentLeft = 128;
        currentRight = 128;
    }

    /** Immediately updates the current DAC output sample (Direct DAC, command 0x10). */
    private void setCurrentSample(int value) {
        value &= 0xFF;
        currentLeft = value;
        currentRight = value;
    }

    // ========================================================================
    // DSP read FIFO
    // ========================================================================

    /** Enqueues a zero-terminated ASCII string into the DSP read FIFO. */
    private void enqueueString(String text) {
        for (int i = 0; i < text.length(); i++) {
            enqueueReadData(text.charAt(i));
        }
        enqueueReadData(0);
    }

    /**
     * Pushes one byte into the DSP response FIFO. The queue uses power-of-two size for efficient
     * wrapping.
     */
    private void enqueueReadData(int value) {
        if (readCount >= readQueue.length) {
            // Drop oldest byte on overflow.
            readPos = (readPos + 1) & (readQueue.length - 1);
            readCount--;
        }
        int write = (readPos + readCount) & (readQueue.length - 1);
        readQueue[write] = value & 0xFF;
        readCount++;
    }

    /**
     * Pops one byte from the DSP response FIFO.
     *
     * @return the next byte, or 0xFF if the FIFO is empty
     */
    private int dequeueReadData() {
        if (readCount == 0) {
            return 0xFF;
        }
        int value = readQueue[readPos] & 0xFF;
        readPos = (readPos + 1) & (readQueue.length - 1);
        readCount--;
        return value;
    }

    // ========================================================================
    // IRQ management
    // ========================================================================

    /** Raises a DSP IRQ matching the current playback bit-width. */
    private void raiseDspIrq() {
        raiseDspIrq(!sixteenBitMode);
    }

    /**
     * Raises either the 8-bit or 16-bit DSP IRQ latch and requests the configured IRQ line from the
     * PIC.
     *
     * @param eightBit true for the 8-bit latch, false for the 16-bit latch
     */
    private void raiseDspIrq(boolean eightBit) {
        if (eightBit) {
            irq8Pending = true;
        } else {
            irq16Pending = true;
        }
        trace("raise %s IRQ%d", eightBit ? "8-bit" : "16-bit", irqNumber);
        if (pic != null) {
            pic.requestIRQ(irqNumber);
        }
        irqRequested = true;
    }

    /** Acknowledges the pending 8-bit DSP IRQ. */
    private void ackDspIrq() {
        if (irq8Pending) {
            trace("ack 8-bit IRQ%d", irqNumber);
        }
        irq8Pending = false;
        updateDspIrqLine();
    }

    /** Acknowledges the pending 16-bit DSP IRQ. */
    private void ackDspIrq16() {
        if (irq16Pending) {
            trace("ack 16-bit IRQ%d", irqNumber);
        }
        irq16Pending = false;
        updateDspIrqLine();
    }

    /** Clears both DSP IRQ latches. */
    private void ackAllDspIrqs() {
        irq8Pending = false;
        irq16Pending = false;
        updateDspIrqLine();
    }

    /** Synchronizes the PIC interrupt line with the internal pending IRQ latches. */
    private void updateDspIrqLine() {
        boolean requested = irq8Pending || irq16Pending;
        if (!requested && pic != null && irqRequested) {
            pic.cancelIRQ(irqNumber);
        }
        irqRequested = requested;
    }

    // ========================================================================
    // Playback control (external API)
    // ========================================================================

    /** Starts host-side audio playback. */
    void play() {
        synchronizeAudio();
        if (player != null) {
            player.play();
        }
    }

    /** Stops host-side audio playback and clears active DSP playback state. */
    void stop() {
        synchronizeAudio();
        if (player != null) {
            player.stop();
        }
        dmaActive = false;
        samplesRemaining = 0;
        silenceRemaining = 0;
        ackDspIrq();
        stopAllMidiNotes();
    }

    /** Releases the sound player and MIDI backend resources. */
    void disposePlayer() {
        if (audioWorker != null) {
            audioWorker.close();
            audioWorker = null;
        }
        if (player != null) {
            player.dispose();
        }
        disposeMidi();
    }

    /** Sends All Notes Off / All Sound Off to every available MIDI channel. */
    private void stopAllMidiNotes() {
        if (midiChannels != null) {
            for (int ch = 0; ch < midiChannels.length && ch < 16; ch++) {
                if (midiChannels[ch] != null) {
                    midiChannels[ch].allNotesOff();
                    midiChannels[ch].allSoundOff();
                }
            }
        }
    }

    /** Closes all MIDI-related resources (receiver, synthesizer). */
    private void disposeMidi() {
        stopAllMidiNotes();
        if (midiReceiver != null) {
            midiReceiver.close();
            midiReceiver = null;
        }
        if (midiSynth != null && midiSynth.isOpen()) {
            midiSynth.close();
        }
        midiSynth = null;
        midiChannels = null;
    }

    // ========================================================================
    // Public query methods
    // ========================================================================

    /** @return true if a Java Sound MIDI output is available */
    boolean isMidiAvailable() {
        DeferredMidi output = midiReceiver;
        return (output != null && output.ready()) || (midiSynth != null && midiSynth.isOpen());
    }

    /** @return true if MPU-401 UART mode is currently active */
    boolean isMpuUartMode() {
        return mpuUartMode;
    }

    /** Returns the cached MIDI program number for the given channel (0..15). */
    int getChannelProgram(int channel) {
        return (channel >= 0 && channel <= 15) ? channelProgram[channel] : -1;
    }

    /** Returns the cached MIDI volume (CC7) for the given channel (0..15). */
    int getChannelVolume(int channel) {
        return (channel >= 0 && channel <= 15) ? channelVolume[channel] : -1;
    }

    /** @return true if OPL3 mode has been enabled by guest software */
    boolean isOpl3Enabled() {
        return opl3Enabled;
    }

    /** @return true if DMA playback is currently active */
    boolean isDmaActive() {
        return dmaActive;
    }

    /** @return current playback sample rate in Hz */
    int getSampleRate() {
        return sampleRate;
    }

    /** @return true if the DSP speaker output is enabled */
    boolean isSpeakerEnabled() {
        return speakerEnabled;
    }

    String getDebugState() {
        String dmaState =
                dma != null && dmaChannel >= 0
                        ? dma.getChannelState(dmaChannel)
                        : "no active DMA channel";
        return String.format(
                "irq=%d pending8=%b pending16=%b dmaActive=%b "
                        + "dmaChannel=%d remaining=%d block=%d starts=%d irqs=%d fails=%d %s",
                irqNumber,
                irq8Pending,
                irq16Pending,
                dmaActive,
                dmaChannel,
                samplesRemaining,
                blockSize,
                dmaStartCount,
                dmaIrqCount,
                dmaFailCount,
                dmaState);
    }

    // ========================================================================
    // Trace / debug helpers
    // ========================================================================

    /** Helper for general trace logging. */
    private static void trace(String format, Object... args) {
        if (TRACE) {
            System.out.printf("[PC486/SB] " + format + "%n", args);
        }
    }

    /** Helper for traced port reads. */
    private int tracePortValue(int port, int value) {
        if (PORT_TRACE) {
            System.out.printf(
                    "[PC486/SB/PORT] IN  %03X -> %02X rc=%d cmd=%02X pc=%d%n",
                    port & 0xFFFF, value & 0xFF, readCount, pendingCommand, paramCount);
        }
        return value & 0xFF;
    }

    /** Helper for traced port writes. */
    private void tracePortWrite(int port, int value) {
        tracePort("OUT %03X <- %02X", port & 0xFFFF, value & 0xFF);
    }

    /** Helper for port trace logging. */
    private static void tracePort(String format, Object... args) {
        if (PORT_TRACE) {
            System.out.printf("[PC486/SB/PORT] " + format + "%n", args);
        }
    }

    // ========================================================================
    // Utility
    // ========================================================================

    /** Clamps an integer to unsigned 8-bit range (0..255). */
    private static int clamp8u(int value) {
        if (value < 0) return 0;
        if (value > 255) return 255;
        return value;
    }
}
