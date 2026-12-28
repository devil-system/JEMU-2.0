/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the shared Voice emulation component.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.device.sound.resid;

/**
 * SID Voice emulation.
 *
 * <p>Combines a waveform generator and envelope generator to produce the audio output for one
 * voice.
 */
public class Voice {

    /** Waveform generator for this voice */
    private WaveformGenerator waveformGenerator;

    /** Envelope generator for this voice */
    private EnvelopeGenerator envelopeGenerator;

    /** Voice number (0-2) */
    private int voiceNum;

    /** Create a new voice. */
    public Voice(int num) {
        this.voiceNum = num;
        waveformGenerator = new WaveformGenerator();
        envelopeGenerator = new EnvelopeGenerator();
    }

    /** Get the waveform generator. */
    public WaveformGenerator getWaveformGenerator() {
        return waveformGenerator;
    }

    /** Get the envelope generator. */
    public EnvelopeGenerator getEnvelopeGenerator() {
        return envelopeGenerator;
    }

    /** Set the chip model. */
    public void setChipModel(ISIDDefs.chip_model model) {
        waveformGenerator.setChipModel(model);
    }

    /** Reset the voice. */
    public void reset() {
        waveformGenerator.reset();
        envelopeGenerator.reset();
    }

    /** Clock the voice by one cycle. */
    public void clock() {
        waveformGenerator.clock();
        envelopeGenerator.clock();
    }

    /** Get the voice output. Returns a 20-bit signed value (12-bit waveform * 8-bit envelope). */
    public int output() {
        // Waveform: 12-bit unsigned (0-4095), centered around 2048
        int wave = waveformGenerator.output() - 2048;

        // Envelope: 8-bit unsigned (0-255)
        int env = envelopeGenerator.output();

        // Multiply and return
        return wave * env;
    }
}
