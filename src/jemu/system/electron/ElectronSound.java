/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Electron one-bit ULA sound output, paced through the existing JavaSound timer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.electron;

import jemu.core.device.sound.SoundDevice;
import jemu.core.device.sound.SoundPlayer;
import jemu.core.device.sound.SoundUtil;

/** Electron one-bit ULA sound output, paced through the existing JavaSound timer. */
public final class ElectronSound extends SoundDevice {

    private static final int CPU_CLOCK = 2_000_000;
    private static final int SAMPLE_TEST = 0x40000000;

    private final int audioAdd;
    private int audioCount;
    private int signal;

    public ElectronSound() {
        super("Acorn Electron ULA Sound");
        player = SoundUtil.getSoundPlayer(false);
        player.setFormat(SoundUtil.UPCM8);
        audioAdd = player.getClockAdder(SAMPLE_TEST, CPU_CLOCK);
        reset();
    }

    @Override
    public void reset() {
        audioCount = 0;
        signal = 0;
    }

    public void setSignal(int value) {
        signal = value & 1;
    }

    public int getSignal() {
        return signal;
    }

    int tape = 0;

    public void setTape(int tape) {
        this.tape = tape;
    }
    /** Produce one host-rate sample for each accumulated CPU clock interval. */
    @Override
    public void cycle() {
        audioCount += audioAdd;
        if ((audioCount & SAMPLE_TEST) != 0) {
            audioCount -= SAMPLE_TEST;
            player.writeMono((signal == 0 ? 32 : 224) | tape);
        }
    }

    public SoundPlayer getSoundPlayer() {
        return player;
    }

    public void dispose() {
        if (player != null) {
            player.dispose();
        }
    }
}
