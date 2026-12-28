/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Genesis Audio Processor - mixes YM2612 FM and SN76489 PSG output.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.genesis;

import jemu.core.device.sound.SoundDevice;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.sound.SoundUtil;

/**
 * Genesis Audio Processor - mixes YM2612 FM and SN76489 PSG output.
 *
 * <p>The YM2612 is clocked at the 68K CPU rate (7.67 MHz NTSC). The PSG is clocked at the Z80 rate
 * (3.58 MHz NTSC) and internally divides by 16.
 *
 * <p>Audio output sample rate is determined by the SoundPlayer, typically 44100 Hz or 48000 Hz.
 *
 * <p>Mixing levels based on real hardware measurements: YM2612 : PSG ≈ 3:1 to 4:1
 */
public final class GenesisAudioProcessor extends SoundDevice {

    private static final int AUDIO_TEST = 0x40000000;

    private final GenesisPSG psg;
    private final GenesisYM2612 ym;
    private int audioAdd;
    private int audioCount;
    private int cpuClock;
    private int psgClock;
    private int psgClockCount;

    GenesisAudioProcessor(GenesisPSG psg, GenesisYM2612 ym) {
        super("Genesis Audio Mixer");
        this.psg = psg;
        this.ym = ym;
        player = ym.getSoundPlayer();
        if (player == null) {
            player = SoundUtil.getSoundPlayer(true);
        }
        player.setFormat(SoundUtil.UPCM8);
    }

    void setClockSpeed(int cpuClock, int psgClock) {
        this.cpuClock = Math.max(1, cpuClock);
        this.psgClock = Math.max(1, psgClock);
        SoundPlayer soundPlayer = getSoundPlayer();
        audioAdd = soundPlayer != null ? soundPlayer.getClockAdder(AUDIO_TEST, cpuClock) : 0;
    }

    void resetAudioTiming() {
        audioCount = 0;
        psgClockCount = 0;
        if (player != null) {
            player.resync();
        }
    }

    @Override
    public void cycle() {
        ym.cycle();

        psgClockCount += psgClock;
        while (psgClockCount >= cpuClock) {
            psgClockCount -= cpuClock;
            psg.tickInputClock();
        }

        audioCount += audioAdd;
        if ((audioCount & AUDIO_TEST) != 0) {
            audioCount -= AUDIO_TEST;
            writeMixedSample();
        }
    }

    /**
     * Mix YM2612 and PSG outputs into a stereo 8-bit unsigned sample.
     *
     * <p>YM2612 output range: approximately -32768..32767 (sum of 6 channels, each up to ~8191
     * magnitude).
     *
     * <p>PSG output (signedSample): range approximately -256..256.
     *
     * <p>We need to scale both down to fit in unsigned 8-bit (0..255).
     *
     * <p>YM2612 typical max with all 6 channels at full volume: ~6 * 8191 ≈ 49146. But in practice,
     * rarely exceeds ~24000.
     *
     * <p>Scaling strategy: YM2612: divide by 256 to get roughly -128..127 range PSG: divide by 4 to
     * get roughly -64..64 range, then further by 4 for the 4:1 mix ratio → divide by 16 total
     */
    private void writeMixedSample() {
        // YM2612: 16-bit signed -> 8-bit signed range
        int ymLeft = ym.getSignedLeftOutput() >> 8;
        int ymRight = ym.getSignedRightOutput() >> 8;

        // PSG: attenuate to match ~1/4 of YM level
        int psgSample = psg.signedSample() >> 4;

        // Mix and convert to unsigned 8-bit (centered at 128)
        int left = 128 + ymLeft + psgSample;
        int right = 128 + ymRight + psgSample;

        // Clamp to valid unsigned 8-bit range
        left = clamp8u(left);
        right = clamp8u(right);

        player.writeStereo(left, right);
    }

    private static int clamp8u(int value) {
        if (value < 0) return 0;
        if (value > 255) return 255;
        return value;
    }

    void play() {
        if (player != null) {
            player.play();
        }
    }

    void stop() {
        if (player != null) {
            player.stop();
        }
    }

    void disposePlayer() {
        if (player != null) {
            player.dispose();
        }
    }
}
