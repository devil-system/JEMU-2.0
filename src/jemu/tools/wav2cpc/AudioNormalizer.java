/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Loudness preparation before CPC quantisation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.wav2cpc;

/** Loudness preparation before CPC quantisation. Stereo uses one shared gain. */
public final class AudioNormalizer {
    private AudioNormalizer() {}

    private static double[] process(double[] input, int channels, double boost) {
        if (channels < 1 || channels > 2 || !Double.isFinite(boost) || boost <= 0)
            throw new IllegalArgumentException("Invalid audio normalization settings");
        if (input.length == 0) return input;
        double[] mean = new double[channels];
        int[] totals = new int[channels];
        for (int i = 0; i < input.length; i++) {
            mean[i % channels] += input[i];
            totals[i % channels]++;
        }
        for (int c = 0; c < channels; c++) if (totals[c] > 0) mean[c] /= totals[c];
        for (int i = 0; i < input.length; i++) input[i] -= mean[i % channels];
        int[] histogram = new int[16384];
        int active = 0;
        double energy = 0, peak = 0;
        for (int frame = 0; frame < input.length; frame += channels) {
            double amplitude = 0;
            for (int c = 0; c < channels && frame + c < input.length; c++)
                amplitude = Math.max(amplitude, Math.abs(input[frame + c]));
            peak = Math.max(peak, amplitude);
            if (amplitude > 0.00001) {
                histogram[Math.min(histogram.length - 1, (int) (amplitude * histogram.length))]++;
                active++;
                energy += amplitude * amplitude;
            }
        }
        if (active == 0) return input;
        int rank = Math.max(1, (int) Math.ceil(active * 0.995)), count = 0, index = 0;
        for (; index < histogram.length - 1; index++) {
            count += histogram[index];
            if (count >= rank) break;
        }
        double reference = Math.min(peak, (index + 0.5) / histogram.length),
                rms = Math.sqrt(energy / active);
        reference = Math.min(reference, rms * 4);
        double gain = Math.min(256, 0.95 / Math.max(reference, 0.000001) * boost);
        double[] output = new double[input.length];
        for (int frame = 0; frame < input.length; frame += channels) {
            double maximum = 0;
            for (int c = 0; c < channels && frame + c < input.length; c++)
                maximum = Math.max(maximum, Math.abs(input[frame + c] * gain));
            double limit = 1;
            if (maximum > 0.8) {
                double softened = 0.8 + 0.18 * Math.tanh((maximum - 0.8) / 0.18);
                limit = softened / maximum;
            }
            for (int c = 0; c < channels && frame + c < input.length; c++)
                output[frame + c] = input[frame + c] * gain * limit;
        }
        return output;
    }

    public static byte[] normalizeUnsigned8(byte[] input, int channels, double boost) {
        double[] pcm = new double[input.length];
        for (int i = 0; i < pcm.length; i++) pcm[i] = ((input[i] & 255) - 128) / 128.0;
        return encode8(process(pcm, channels, boost), true);
    }

    public static byte[] signed16To8(
            byte[] input, int channels, boolean unsigned, boolean normalize, double boost) {
        double[] pcm = new double[input.length / 2];
        for (int i = 0; i < pcm.length; i++)
            pcm[i] = (short) ((input[2 * i] & 255) | (input[2 * i + 1] << 8)) / 32768.0;
        if (normalize) pcm = process(pcm, channels, boost);
        return encode8(pcm, unsigned);
    }

    private static byte[] encode8(double[] pcm, boolean unsigned) {
        byte[] output = new byte[pcm.length];
        for (int i = 0; i < output.length; i++) {
            int value = (int) Math.round(pcm[i] * 128);
            value = Math.max(-128, Math.min(127, value));
            output[i] = (byte) (unsigned ? value + 128 : value);
        }
        return output;
    }
}
