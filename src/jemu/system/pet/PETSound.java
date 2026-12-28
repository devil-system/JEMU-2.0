/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Generates emulated sound for Commodore PET.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pet;

import jemu.core.device.*;
import jemu.core.device.sound.*;

/** PET 2001 Audio via VIA CB2 pin Verwendet SoundPlayer für Timing wie CPC/Spectrum */
public class PETSound extends SoundDevice {

    private static final int CYCLES_PER_SECOND = 1000000;

    // Signal state
    private int currentSignal = 0;
    private int lastOutput = 0;

    // Volume control
    private float volume = 0.5f;
    private boolean enabled = true;

    // ==================== Constructor ====================

    public PETSound() {
        super("PET CB2 Audio");
        player = SoundUtil.getSoundPlayer(false); // Mono
        player.setFormat(SoundUtil.UPCM8);
        setClockSpeed(CYCLES_PER_SECOND);
    }

    public void setClockSpeed(int value) {
        // Für Kompatibilität
    }

    @Override
    public void reset() {
        currentSignal = 0;
        lastOutput = 0;
    }

    // ==================== Signal Writing ====================

    /** Schreibt ein Signal (0 oder 1) vom VIA CB2 Pin */
    public void writeSignal(int signal) {
        currentSignal = signal & 1;
    }

    /**
     * Schreibt Audio-Sample zum SoundPlayer Wird von PET.cycle() aufgerufen (analog zu
     * CPC/Spectrum)
     */
    public void writeAudio() {
        if (!enabled) {
            player.writeMono(128); // Stille (Mitte bei UPCM8)
            return;
        }

        // Einfache Konvertierung: 0 -> leise, 1 -> laut
        // Mit Volume-Skalierung
        int output;
        if (currentSignal != 0) {
            output = 128 + (int) (100 * volume); // Hoher Pegel
        } else {
            output = 128 - (int) (100 * volume); // Niedriger Pegel
        }

        // Begrenzung
        if (output > 255) output = 255;
        if (output < 0) output = 0;

        player.writeMono(output);
        lastOutput = output;
    }

    // ==================== Control ====================

    public void setVolume(float v) {
        volume = Math.max(0f, Math.min(1f, v));
    }

    public float getVolume() {
        return volume;
    }

    public void setEnabled(boolean flag) {
        enabled = flag;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public SoundPlayer getSoundPlayer() {
        return player;
    }

    @Override
    public void cycle() {
        // Nicht verwendet - Audio wird über writeAudio() geschrieben
    }
}
