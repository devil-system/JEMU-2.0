/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Datasette hardware component for Commodore 64.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c64;

import jemu.core.device.*;
import jemu.core.device.io.*;

/** Commodore Datasette emulation - mit Tape Audio */
public class Datasette extends Device {

    public static final int STATE_STOPPED = 0;
    public static final int STATE_PLAYING = 1;

    protected TAPFile tapFile;
    protected int state = STATE_STOPPED;
    public boolean motorOn = false;
    public boolean playPressed = false;

    // Playback state - persists even when motor is turned off/on
    protected boolean playbackStarted = false;

    // Timing
    protected long cycleCounter = 0;
    protected long nextPulseCycle = 0;
    protected int currentPulseLength = 0;
    protected int pendingPulseLength = 0;

    // Statistics
    protected int pulseCount = 0;
    protected int lastProgress = -1;
    protected int shortPulses = 0;
    protected int mediumPulses = 0;
    protected int longPulses = 0;

    protected M6526 cia1;
    protected Device eventDevice;
    protected int tapeEvent;

    protected boolean autoPlay = false;

    // Debug
    protected static boolean debug = false;
    protected static boolean pulseDebug = false;
    protected static int debugPulseLimit = 20;

    // ===== TAPE AUDIO =====
    protected boolean tapeAudioEnabled = false;
    protected float tapeAudioVolume = 0.15f;
    protected boolean halfWaveState = false;
    protected int currentAudioLevel = 0;

    public Datasette() {
        super("Datasette");
        tapFile = new TAPFile();
    }

    public void setCIA1(M6526 cia) {
        this.cia1 = cia;
    }

    public void setEventDevice(Device device, int event) {
        this.eventDevice = device;
        this.tapeEvent = event;
    }

    @Override
    public void reset() {
        state = STATE_STOPPED;
        motorOn = false;
        playPressed = false;
        playbackStarted = false;
        cycleCounter = 0;
        nextPulseCycle = 0;
        currentPulseLength = 0;
        pendingPulseLength = 0;
        pulseCount = 0;
        lastProgress = -1;
        shortPulses = 0;
        mediumPulses = 0;
        longPulses = 0;
        // Audio reset
        halfWaveState = false;
        currentAudioLevel = 0;
        if (tapFile != null) {
            tapFile.rewind();
        }
    }

    /** Wirft das Band aus - entfernt TAP komplett aus der Datasette */
    public void ejectTape() {
        // Erst stoppen falls noch aktiv
        stop();

        // TAP-Daten leeren
        if (tapFile != null) {
            tapFile.clear();
        }

        // Alle Zustände zurücksetzen
        state = STATE_STOPPED;
        motorOn = false;
        playPressed = false;
        playbackStarted = false;
        cycleCounter = 0;
        nextPulseCycle = 0;
        currentPulseLength = 0;
        pendingPulseLength = 0;
        pulseCount = 0;
        lastProgress = -1;
        shortPulses = 0;
        mediumPulses = 0;
        longPulses = 0;

        // Audio reset
        halfWaveState = false;
        currentAudioLevel = 0;

        System.out.println("Datasette: Tape ejected");
    }

    public void loadTAP(String filename) throws Exception {
        tapFile.load(filename);
        rewind();
        System.out.println("Datasette: TAP loaded - " + tapFile.getTotalPulses() + " pulses");
    }

    public void loadTAP(java.io.InputStream in) throws Exception {
        tapFile.load(in);
        rewind();
        System.out.println("Datasette: TAP loaded - " + tapFile.getTotalPulses() + " pulses");
    }

    public void rewind() {
        if (tapFile != null) {
            tapFile.rewind();
        }
        cycleCounter = 0;
        nextPulseCycle = 0;
        currentPulseLength = 0;
        pendingPulseLength = 0;
        pulseCount = 0;
        lastProgress = -1;
        shortPulses = 0;
        mediumPulses = 0;
        longPulses = 0;
        playPressed = false;
        playbackStarted = false;
        state = STATE_STOPPED;
        // Audio reset
        halfWaveState = false;
        currentAudioLevel = 0;
    }

    public void play() {
        if (tapFile != null && tapFile.isLoaded() && playbackStarted) {
            playPressed = true;
            state = STATE_PLAYING;
            return;
        }

        if (tapFile != null && tapFile.isLoaded() && !playbackStarted) {
            playPressed = true;
            state = STATE_PLAYING;
            playbackStarted = true;

            System.out.println("Datasette: PLAY pressed - starting playback");

            cycleCounter = 0;
            loadNextPulse();
        }
    }

    protected void loadNextPulse() {
        int pulseLength = tapFile.getNextPulse();

        if (pulseLength > 0) {
            nextPulseCycle = cycleCounter + pulseLength;
            pendingPulseLength = pulseLength;

            if (pulseLength < 400) {
                shortPulses++;
            } else if (pulseLength < 600) {
                mediumPulses++;
            } else {
                longPulses++;
            }
        } else {
            nextPulseCycle = 0;
        }
    }

    public void stop() {
        playPressed = false;
        playbackStarted = false;
        state = STATE_STOPPED;
        currentAudioLevel = 0;
        if (debug) {
            System.out.println("Datasette: STOP");
        }
    }

    public void setMotor(boolean on) {
        if (motorOn != on) {
            motorOn = on;

            if (on && playbackStarted) {
                if (debug) {
                    System.out.println("Datasette: Motor ON - resuming playback");
                }
            } else if (!on) {
                if (debug) {
                    System.out.println("Datasette: Motor OFF - pausing playback");
                }
                currentAudioLevel = 0;
            }
        }
    }

    public boolean isMotorOn() {
        return motorOn;
    }

    public int getTapeSense() {
        if (autoPlay && tapFile != null && tapFile.isLoaded()) {
            return 0;
        }
        return playPressed ? 0 : 1;
    }

    public void cycle() {
        if (!playbackStarted || !playPressed || !motorOn) {
            return;
        }

        if (tapFile == null || !tapFile.isLoaded()) {
            return;
        }

        cycleCounter++;

        if (nextPulseCycle > 0 && cycleCounter >= nextPulseCycle) {
            if (cia1 != null) {
                cia1.setInterrupt(M6526.INT_FLAG);
            }

            pulseCount++;
            currentPulseLength = pendingPulseLength;

            if (tapeAudioEnabled) {
                halfWaveState = !halfWaveState;
                int amplitude = (int) (8192 * tapeAudioVolume);
                currentAudioLevel = halfWaveState ? amplitude : -amplitude;
            }

            if (pulseCount <= debugPulseLimit) {
                System.out.println("PULSE #" + pulseCount + ": " + currentPulseLength + " cycles");
            }

            int progress = tapFile.getProgress();
            if (progress != lastProgress && progress % 10 == 0) {
                System.out.println("Datasette: " + progress + "% - " + pulseCount + " pulses");
                lastProgress = progress;
            }

            loadNextPulse();

            if (nextPulseCycle == 0) {
                System.out.println("Datasette: End of tape - " + pulseCount + " pulses");
                stop();
                if (eventDevice != null) {
                    eventDevice.event(tapeEvent);
                }
            }
        }
    }

    // ===== AUDIO API =====

    public int getAudioSample() {
        if (!tapeAudioEnabled || !playbackStarted || !motorOn) {
            return 0;
        }
        return currentAudioLevel;
    }

    public void setTapeAudioEnabled(boolean enabled) {
        this.tapeAudioEnabled = enabled;
        if (!enabled) {
            currentAudioLevel = 0;
        }
    }

    public boolean isTapeAudioEnabled() {
        return tapeAudioEnabled;
    }

    public void setTapeAudioVolume(float volume) {
        this.tapeAudioVolume = Math.max(0.0f, Math.min(1.0f, volume));
    }

    public float getTapeAudioVolume() {
        return tapeAudioVolume;
    }

    // ===== STATUS METHODS =====

    public int getPosition() {
        return tapFile != null ? tapFile.getProgress() : 0;
    }

    public boolean isLoaded() {
        return tapFile != null && tapFile.isLoaded();
    }

    public boolean isPlaying() {
        return state == STATE_PLAYING && motorOn;
    }

    public boolean isPlayPressed() {
        return playPressed;
    }

    public TAPFile getTAPFile() {
        return tapFile;
    }

    public int getPulseCount() {
        return pulseCount;
    }

    public long getCycleCounter() {
        return cycleCounter;
    }

    public int getCurrentPulseLength() {
        return currentPulseLength;
    }

    public void setAutoPlay(boolean enabled) {
        autoPlay = enabled;
    }

    public boolean isAutoPlay() {
        return autoPlay;
    }

    public static void setDebug(boolean enabled) {
        debug = enabled;
    }

    public static void setPulseDebug(boolean enabled) {
        pulseDebug = enabled;
    }

    public static void setDebugPulseLimit(int limit) {
        debugPulseLimit = limit;
    }

    public static boolean isDebugEnabled() {
        return debug;
    }
    /** Release PLAY without losing the remaining duration of the current pulse. */
    public void pause() {
        playPressed = false;
        state = STATE_STOPPED;
        currentAudioLevel = 0;
    }
}
