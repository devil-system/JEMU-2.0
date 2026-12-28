/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      VIC-20 Datasette emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.vic20;

import jemu.core.device.Device;
import jemu.core.device.io.VIA6522;
import jemu.system.c64.TAPFile;

/**
 * VIC-20 Datasette emulation.
 *
 * <p>JEMU had no VIC-20 cassette support — this adds TAP playback wired exactly like the real
 * machine (verified against the VIC-20 KERNAL disassembly, "The almost completely commented VIC 20
 * ROM disassembly" by Lee Davison):
 *
 * <p>- sense (PLAY switch): VIA1 PA6, ACTIVE LOW (1 = open, 0 = PLAY pressed; the KERNAL BITs $911F
 * with #$40 and treats Z=1 as "switch closed") - motor: VIA1 CA2 in manual-output mode mode 6 (LOW)
 * = motor ON (KERNAL $F915: AND #$FD / ORA #$0C) mode 7 (HIGH) = motor OFF (KERNAL $FD08: ORA #$0E)
 * - read line: VIA2 CA1 (negative edge) — the KERNAL's tape-read IRQ handler at $F98E is triggered
 * by VIA2 CA1 (IER $82) and measures the pulse width with VIA2 Timer 2.
 *
 * <p>TAP pulse semantics: one TAP pulse is ONE FULL WAVE (the time between two negative
 * zero-crossings — "the length of a pulse, when the hardware will trigger again"), so exactly ONE
 * falling CA1 edge must be produced per pulse (the same model as the C64 datasette, which fires one
 * CIA1 FLAG interrupt per pulse).
 *
 * <p>Tape writing (SAVE) is not implemented yet — only LOAD playback.
 */
public class VIC20Datasette extends Device {

    protected TAPFile tapFile;
    protected boolean motorOn = false;
    protected boolean playPressed = false;
    protected boolean playbackStarted = false;

    // Pulse timing
    protected long cycleCounter = 0;
    protected long nextPulseCycle = 0;
    protected int pulseCount = 0;

    // The cassette read line is driven onto VIA2 CA1.
    protected VIA6522 via2;

    public VIC20Datasette() {
        super("VIC-20 Datasette");
        tapFile = new TAPFile();
    }

    public void setVIA2(VIA6522 via) {
        this.via2 = via;
    }

    @Override
    public void reset() {
        motorOn = false;
        playPressed = false;
        playbackStarted = false;
        cycleCounter = 0;
        nextPulseCycle = 0;
        pulseCount = 0;
        if (tapFile != null) {
            tapFile.rewind();
        }
        if (via2 != null) {
            via2.setCA1(false);
        }
    }

    public void loadTAP(String filename) throws Exception {
        tapFile.load(filename);
        rewind();
        System.out.println(
                "VIC-20 Datasette: TAP loaded - " + tapFile.getTotalPulses() + " pulses");
    }

    public void loadTAP(java.io.InputStream in) throws Exception {
        tapFile.load(in);
        rewind();
        System.out.println(
                "VIC-20 Datasette: TAP loaded - " + tapFile.getTotalPulses() + " pulses");
    }

    public void rewind() {
        if (tapFile != null) {
            tapFile.rewind();
        }
        cycleCounter = 0;
        nextPulseCycle = 0;
        pulseCount = 0;
        playPressed = false;
        playbackStarted = false;
        if (via2 != null) {
            via2.setCA1(false);
        }
    }

    /** "Press PLAY" — arms playback; the tape runs once the motor turns on. */
    public void play() {
        if (tapFile != null && tapFile.isLoaded() && playbackStarted) {
            playPressed = true;
            return;
        }

        if (tapFile != null && tapFile.isLoaded() && !playbackStarted) {
            playPressed = true;
            playbackStarted = true;
            cycleCounter = 0;
            loadNextPulse();
            System.out.println("VIC-20 Datasette: PLAY pressed");
        }
    }

    public void stop() {
        playPressed = false;
        playbackStarted = false;
        if (via2 != null) {
            via2.setCA1(false);
        }
    }

    public void ejectTape() {
        stop();
        if (tapFile != null) {
            tapFile.clear();
        }
        reset();
        System.out.println("VIC-20 Datasette: Tape ejected");
    }

    protected void loadNextPulse() {
        int len = tapFile.getNextPulse();
        if (len > 0) {
            nextPulseCycle = cycleCounter + len;
        } else {
            nextPulseCycle = 0;
        }
    }

    /** Motor driven by VIA1 CA2 manual output (HIGH = off, LOW = on). */
    public void setMotor(boolean on) {
        motorOn = on;
        if (!on && via2 != null) {
            via2.setCA1(false);
        }
    }

    public boolean isMotorOn() {
        return motorOn;
    }

    /** Cassette sense (VIA1 PA6): 0 = PLAY pressed, 1 = switch open. */
    public int getTapeSense() {
        return playPressed ? 0 : 1;
    }

    /** Advance one VIC-20 CPU cycle. Fires one VIA2 CA1 falling edge per TAP pulse. */
    public void cycle() {
        if (!playbackStarted || !playPressed || !motorOn) {
            return;
        }
        if (tapFile == null || !tapFile.isLoaded()) {
            return;
        }

        cycleCounter++;

        if (nextPulseCycle > 0 && cycleCounter >= nextPulseCycle) {
            // One full wave per TAP pulse: rising edge then falling edge.
            // With the KERNAL's negative-edge CA1 configuration only the
            // falling edge latches — exactly one CA1 interrupt per pulse.
            if (via2 != null) {
                via2.setCA1(true);
                via2.setCA1(false);
            }
            pulseCount++;
            loadNextPulse();

            if (nextPulseCycle == 0) {
                System.out.println("VIC-20 Datasette: End of tape - " + pulseCount + " pulses");
                stop();
            }
        }
    }

    // ===== STATUS METHODS =====

    public boolean isLoaded() {
        return tapFile != null && tapFile.isLoaded();
    }

    public boolean isPlaying() {
        return playbackStarted && playPressed && motorOn;
    }

    public boolean isPlayPressed() {
        return playPressed;
    }

    public int getPosition() {
        return tapFile != null ? tapFile.getProgress() : 0;
    }

    public TAPFile getTAPFile() {
        return tapFile;
    }
    /** Release PLAY without losing the remaining duration of the current pulse. */
    public void pause() {
        playPressed = false;
    }
}
