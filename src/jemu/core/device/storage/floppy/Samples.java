/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides the shared Samples emulation component.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

/*
 * To change this template, choose Tools | Templates
 * and open the template in the editor.
 */
package jemu.core.device.storage.floppy;

/**
 * Title: JavaCPC Description: The Java Amstrad CPC Emulator Copyright: Copyright (c) 2006-2010
 * Company:
 *
 * @author
 * @version 6.8
 */
import jemu.core.Util;
import java.io.*;
import java.net.URL;
import javax.sound.sampled.*;

/** This enum encapsulates all the sound effects */
public enum Samples {
    MOTOR1(
            "jemu/core/device/storage/floppy/fddsounds/3.5_Alps_Electric_Co_Ltd_DF354H148F_1.44M_80tracks_motor_loop.wav"),
    MOTOR2(
            "jemu/core/device/storage/floppy/fddsounds/3.5_Epson_SD-800_1.44M_80tracks_motor_loop.wav"),
    MOTOR3(
            "jemu/core/device/storage/floppy/fddsounds/5.25_Epson_SD-700_1.2M_80tracks_motor_loop.wav"),
    MOTOR4(
            "jemu/core/device/storage/floppy/fddsounds/Panasonic_JU-475-5_5.25_1.2MB_motor_loop_48000_16_1_PCM.wav"),
    TRACK1UP(
            "jemu/core/device/storage/floppy/fddsounds/3.5_Alps_Electric_Co_Ltd_DF354H148F_1.44M_80tracks_1up.wav"),
    TRACK2UP("jemu/core/device/storage/floppy/fddsounds/3.5_Epson_SD-800_1.44M_80tracks_1up.wav"),
    TRACK3UP("jemu/core/device/storage/floppy/fddsounds/5.25_Epson_SD-700_1.2M_80tracks_1up.wav"),
    TRACK4UP(
            "jemu/core/device/storage/floppy/fddsounds/Panasonic_JU-475-5_5.25_360k_40tracks_1up.wav"),
    TRACK1DOWN(
            "jemu/core/device/storage/floppy/fddsounds/3.5_Alps_Electric_Co_Ltd_DF354H148F_1.44M_80tracks_1down.wav"),
    TRACK2DOWN(
            "jemu/core/device/storage/floppy/fddsounds/3.5_Epson_SD-800_1.44M_80tracks_1down.wav"),
    TRACK3DOWN(
            "jemu/core/device/storage/floppy/fddsounds/5.25_Epson_SD-700_1.2M_80tracks_1down.wav"),
    TRACK4DOWN(
            "jemu/core/device/storage/floppy/fddsounds/Panasonic_JU-475-5_5.25_360k_40tracks_1down.wav"),
    MOTOR("jemu/core/device/storage/floppy/motor.wav"),
    MOTORC("jemu/core/device/storage/floppy/motorc.wav"),
    SEEK("jemu/core/device/storage/floppy/seek.wav"),
    SEEKBACK("jemu/core/device/storage/floppy/seekback.wav"),
    TRACK("jemu/core/device/storage/floppy/track.wav"),
    TRACKC("jemu/core/device/storage/floppy/trackc.wav"),
    TRACKBACK("jemu/core/device/storage/floppy/trackback.wav"),
    SEEKW("jemu/core/device/storage/floppy/seek_forward_short_wincpc.wav"),
    SEEKBACKW("jemu/core/device/storage/floppy/seek_back_short_wincpc.wav"),
    TRACKW("jemu/core/device/storage/floppy/next_wincpc.wav"),
    TRACKBACKW("jemu/core/device/storage/floppy/previous_wincpc.wav"),
    RELAIS("jemu/core/device/storage/floppy/relon.wav"),
    RELAISOFF("jemu/core/device/storage/floppy/reloff.wav"),
    TAPEMOTOR("jemu/core/device/storage/floppy/tapmotor.wav"),
    INSERT("jemu/core/device/storage/floppy/insert.wav");
    // Nested class for specifying volume
    public static enum Volume {
        MUTE,
        LOW,
        MEDIUM,
        HIGH
    }

    public static Volume volume = Volume.HIGH;

    public boolean nosamples = false;
    public static boolean quiet = false;
    // Each sound effect has its own clip, loaded with its own sound file.
    private Clip clip;

    // Constructor to construct each element of the enum with its own sound file.
    Samples(String soundFileName) {
        if (nosamples) return;
        try {
            // Use URL (instead of File) to read from disk and JAR.
            URL url = this.getClass().getClassLoader().getResource(soundFileName);
            // Set up an audio input stream piped from the sound file.
            AudioInputStream audioInputStream = AudioSystem.getAudioInputStream(url);
            // Get a clip resource.
            //            clip = AudioSystem.getClip();
            AudioFormat format = audioInputStream.getFormat();
            DataLine.Info info = new DataLine.Info(Clip.class, format);

            clip = (Clip) AudioSystem.getLine(info);
            // Open audio clip and load samples from the audio input stream.
            clip.open(audioInputStream);
        } catch (Exception e) {
            nosamples = true;
        }
    }

    public static void stopAll() {
        Samples.MOTOR.stop();
        Samples.INSERT.stop();
        Samples.RELAIS.stop();
        Samples.RELAISOFF.stop();
        Samples.SEEK.stop();
        Samples.SEEKBACK.stop();
        Samples.TAPEMOTOR.stop();
        Samples.TRACK.stop();
        Samples.TRACKBACK.stop();
    }
    // Play or Re-play the sound effect from the beginning, by rewinding.
    public void play() {
        if (quiet) return;
        if (nosamples) return;
        if (volume != Volume.MUTE) {
            if (clip.isRunning()) {
                clip.stop(); // Stop the player if it is still running
            }
            clip.setFramePosition(0); // rewind to the beginning
            clip.start(); // Start playing
        }
    }

    public void click() {
        if (nosamples) return;
        if (volume != Volume.MUTE) {
            if (clip.isRunning()) {
                clip.stop(); // Stop the player if it is still running
            }
            clip.setFramePosition(0); // rewind to the beginning
            clip.start(); // Start playing
        }
    }

    public void loop2() {
        if (nosamples) return;
        if (quiet) {
            this.SEEK.stop();
            this.TRACK.stop();
            this.SEEKBACK.stop();
            this.TRACKBACK.stop();
            return;
        }
        if (nosamples) return;
        if (volume != Volume.MUTE) {
            if (clip.isRunning()) {
                clip.stop(); // Stop the player if it is still running
            }
            clip.setFramePosition(0); // rewind to the beginning
            clip.loop(clip.LOOP_CONTINUOUSLY); // Start playing
        }
    }

    public void turn() {
        if (nosamples) return;
        if (volume != Volume.MUTE) {
            if (clip.isRunning()) {
                clip.stop(); // Stop the player if it is still running
            }
            clip.setFramePosition(0); // rewind to the beginning
            clip.loop(clip.LOOP_CONTINUOUSLY); // Start playing
        }
    }

    public void loop() {
        if (nosamples) return;
        if (quiet) {
            this.SEEK.stop();
            this.TRACK.stop();
            this.SEEKBACK.stop();
            this.TRACKBACK.stop();
            return;
        }
        if (nosamples) return;
        if (volume != Volume.MUTE) {
            if (!clip.isRunning()) {
                clip.setFramePosition(0); // rewind to the beginning
                clip.loop(clip.LOOP_CONTINUOUSLY); // Start playing
            }
        }
    }

    public void turn2() {
        if (nosamples) return;
        if (volume != Volume.MUTE) {
            if (!clip.isRunning()) {
                clip.setFramePosition(0); // rewind to the beginning
                clip.loop(clip.LOOP_CONTINUOUSLY); // Start playing
            }
        }
    }

    public void stop() {
        if (nosamples) return;
        if (clip.isRunning()) {
            clip.stop(); // Stop the player if it is still running
        }
        clip.setFramePosition(0); // rewind to the beginning
        clip.stop(); // Start playing
    }

    // Optional static method to pre-load all the sound files.
    static void init() {
        values(); // calls the constructor for all the elements
    }
}
