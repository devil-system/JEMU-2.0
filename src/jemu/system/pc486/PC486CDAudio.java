/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Produces and buffers emulated audio for PC 386/486.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.io.IOException;
import java.io.RandomAccessFile;
import javax.sound.sampled.*;

/**
 * CD Audio Playback Engine fuer die PC486 CD-ROM Emulation.
 *
 * <p>Liest Raw-Audio-Sektoren (2352 Bytes, 16-Bit Stereo, 44100 Hz, Little-Endian) aus dem CD-Image
 * und gibt sie ueber javax.sound.sampled aus.
 *
 * <p>Features: - Hintergrund-Thread fuer unterbrechungsfreie Wiedergabe - PLAY AUDIO (LBA-Bereich),
 * PAUSE, RESUME, STOP - Aktuelle Spielposition (LBA) jederzeit abfragbar - Automatischer Stop am
 * Ende des angegebenen Bereichs - Thread-safe fuer Zugriff aus CPU- und Audio-Thread
 *
 * <p>Audio-Format einer CD-DA Spur: - 44100 Hz Sample-Rate - 16 Bit pro Sample - 2 Kanaele (Stereo)
 * - Little-Endian (Intel Byte Order) - 2352 Bytes pro Sektor = 588 Stereo-Samples - 75 Sektoren pro
 * Sekunde
 */
final class PC486CDAudio {

    // ── Konstanten ──────────────────────────────────────────────────────

    /** CD-DA Sample-Rate */
    private static final int SAMPLE_RATE = 44100;

    /** Bytes pro CD-Audio-Sektor */
    private static final int SECTOR_SIZE = 2352;

    /** Sektoren pro Sekunde (CD-DA Standard) */
    static final int SECTORS_PER_SECOND = 75;

    /** Anzahl Sektoren die pro Puffer-Fuell-Zyklus gelesen werden */
    private static final int SECTORS_PER_CHUNK = 8;

    /** Audio-Puffer-Groesse fuer SourceDataLine */
    private static final int AUDIO_BUFFER_SIZE = SECTOR_SIZE * SECTORS_PER_CHUNK;

    // ── Audio-Status ────────────────────────────────────────────────────

    /** Audio-Status Codes (SCSI/MMC kompatibel) */
    static final int STATUS_NO_STATUS = 0x00;

    static final int STATUS_PLAYING = 0x11;
    static final int STATUS_PAUSED = 0x12;
    static final int STATUS_COMPLETED = 0x13;
    static final int STATUS_ERROR = 0x14;
    static final int STATUS_NO_STATUS_2 = 0x15;

    // ── Instanzfelder ───────────────────────────────────────────────────

    private volatile int audioStatus = STATUS_NO_STATUS;

    /** Image-Datei aus der gelesen wird (vom CDRom-Geraet gesetzt) */
    private RandomAccessFile imageFile;

    /** Track-Info fuer den aktuell spielenden Audio-Track */
    private PC486CDRom.TrackInfo currentTrack;

    /** Aktueller LBA waehrend der Wiedergabe */
    private volatile int currentLba;

    /** Start-LBA des aktuellen Play-Befehls */
    private volatile int playStartLba;

    /** End-LBA des aktuellen Play-Befehls (exklusiv) */
    private volatile int playEndLba;

    /** True wenn die Wiedergabe pausiert ist */
    private volatile boolean paused;

    /** True wenn die Wiedergabe aktiv ist (Thread laeuft) */
    private volatile boolean playing;

    /** True wenn der Thread gestoppt werden soll */
    private volatile boolean stopRequested;

    /** Referenz auf den CDRom-Controller (fuer Track-Lookup) */
    private PC486CDRom cdrom;

    /** Der Wiedergabe-Thread */
    private Thread playbackThread;

    /** Java Sound Audio-Line */
    private SourceDataLine audioLine;

    /** Lese-Puffer fuer Sektor-Daten */
    private final byte[] sectorBuffer = new byte[SECTOR_SIZE];

    /** Audio-Ausgabe-Puffer */
    private final byte[] audioChunk = new byte[AUDIO_BUFFER_SIZE];

    /** Lautstaerke (0.0 - 1.0) */
    private volatile float volume = 1.0f;

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                      Konstruktor                                ║
    // ╚══════════════════════════════════════════════════════════════════╝

    PC486CDAudio() {}

    void setCdrom(PC486CDRom cdrom) {
        this.cdrom = cdrom;
    }

    void setImageFile(RandomAccessFile file) {
        this.imageFile = file;
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                      Play / Stop / Pause                        ║
    // ╚══════════════════════════════════════════════════════════════════╝

    /**
     * Startet die Audio-Wiedergabe ab startLba bis endLba (exklusiv). Der Bereich muss innerhalb
     * eines Audio-Tracks liegen.
     */
    synchronized void play(int startLba, int endLba) {
        // Laufende Wiedergabe stoppen
        stopInternal();

        if (imageFile == null || cdrom == null) {
            audioStatus = STATUS_ERROR;
            return;
        }

        if (startLba >= endLba) {
            audioStatus = STATUS_COMPLETED;
            return;
        }

        playStartLba = startLba;
        playEndLba = endLba;
        currentLba = startLba;
        paused = false;
        playing = true;
        stopRequested = false;
        audioStatus = STATUS_PLAYING;

        // Wiedergabe-Thread starten
        playbackThread =
                new Thread(
                        new Runnable() {
                            @Override
                            public void run() {
                                runPlayback();
                            }
                        },
                        "CD-Audio-Playback");
        playbackThread.setDaemon(true);
        playbackThread.start();

        System.out.println(
                "[CDAudio] Play LBA "
                        + startLba
                        + " - "
                        + endLba
                        + " ("
                        + lbaToTimeString(startLba)
                        + " - "
                        + lbaToTimeString(endLba)
                        + ")");
    }

    /** Stoppt die Audio-Wiedergabe. */
    synchronized void stop() {
        if (playing || paused) {
            stopInternal();
            audioStatus = STATUS_NO_STATUS;
            System.out.println("[CDAudio] Stop");
        }
    }

    /** Pausiert die Audio-Wiedergabe. */
    synchronized void pause() {
        if (playing && !paused) {
            paused = true;
            audioStatus = STATUS_PAUSED;
            System.out.println("[CDAudio] Pause at LBA " + currentLba);
        }
    }

    /** Setzt die Audio-Wiedergabe nach Pause fort. */
    synchronized void resume() {
        if (playing && paused) {
            paused = false;
            audioStatus = STATUS_PLAYING;
            synchronized (sectorBuffer) {
                sectorBuffer.notifyAll();
            }
            System.out.println("[CDAudio] Resume at LBA " + currentLba);
        }
    }

    /** Gibt den aktuellen Audio-Status zurueck (SCSI/MMC Audio Status Codes). */
    int getAudioStatus() {
        return audioStatus;
    }

    /** Gibt die aktuelle Spielposition als LBA zurueck. */
    int getCurrentLba() {
        return currentLba;
    }

    /** Gibt true zurueck wenn gerade Audio abgespielt wird. */
    boolean isPlaying() {
        return playing && !paused;
    }

    /** Gibt true zurueck wenn die Wiedergabe pausiert ist. */
    boolean isPaused() {
        return playing && paused;
    }

    /** Setzt die Lautstaerke (0.0 = stumm, 1.0 = volle Lautstaerke). */
    void setVolume(float vol) {
        volume = Math.max(0.0f, Math.min(1.0f, vol));
        applyVolume();
    }

    /** Raeumt alle Ressourcen auf. */
    synchronized void dispose() {
        stopInternal();
        audioStatus = STATUS_NO_STATUS;
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                     Internes Stop                                ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void stopInternal() {
        stopRequested = true;
        paused = false;
        playing = false;

        // Thread aufwecken falls er in pause wartet
        synchronized (sectorBuffer) {
            sectorBuffer.notifyAll();
        }

        // Auf Thread-Ende warten
        Thread t = playbackThread;
        if (t != null && t.isAlive()) {
            try {
                t.join(500);
            } catch (InterruptedException ignored) {
            }
            if (t.isAlive()) {
                t.interrupt();
            }
        }
        playbackThread = null;

        // Audio-Line schliessen
        closeAudioLine();
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                   Playback Thread                                ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private void runPlayback() {
        try {
            if (!openAudioLine()) {
                audioStatus = STATUS_ERROR;
                playing = false;
                return;
            }

            while (!stopRequested && currentLba < playEndLba) {
                // Pause-Handling
                while (paused && !stopRequested) {
                    synchronized (sectorBuffer) {
                        try {
                            sectorBuffer.wait(100);
                        } catch (InterruptedException e) {
                            return;
                        }
                    }
                }
                if (stopRequested) break;

                // Sektoren lesen und abspielen
                int sectorsToRead = Math.min(SECTORS_PER_CHUNK, playEndLba - currentLba);
                int bytesWritten = 0;

                for (int i = 0; i < sectorsToRead && !stopRequested; i++) {
                    int lba = currentLba + i;
                    if (!readAudioSector(lba, audioChunk, i * SECTOR_SIZE)) {
                        // Leseefehler - Stille einfuegen
                        java.util.Arrays.fill(
                                audioChunk, i * SECTOR_SIZE, (i + 1) * SECTOR_SIZE, (byte) 0);
                    }
                    bytesWritten += SECTOR_SIZE;
                }

                if (bytesWritten > 0 && !stopRequested) {
                    // Lautstaerke anwenden (Software-Mixing)
                    if (volume < 0.99f) {
                        applyVolumeToBuffer(audioChunk, bytesWritten);
                    }

                    // An Audio-Ausgang schreiben (blockiert bis Platz im Puffer ist)
                    audioLine.write(audioChunk, 0, bytesWritten);
                    currentLba += sectorsToRead;
                }
            }

            // Warten bis der Audio-Puffer leer ist
            if (!stopRequested && audioLine != null) {
                audioLine.drain();
            }

            if (!stopRequested) {
                audioStatus = STATUS_COMPLETED;
                System.out.println("[CDAudio] Playback completed at LBA " + currentLba);
            }

        } catch (Exception e) {
            System.out.println("[CDAudio] Playback error: " + e.getMessage());
            audioStatus = STATUS_ERROR;
        } finally {
            playing = false;
            closeAudioLine();
        }
    }

    /** Liest einen Raw-Audio-Sektor (2352 Bytes) vom CD-Image. */
    private boolean readAudioSector(int lba, byte[] dest, int destOffset) {
        if (imageFile == null || cdrom == null) {
            return false;
        }

        PC486CDRom.TrackInfo track = cdrom.findTrackForAudio(lba);
        if (track == null) {
            return false;
        }

        if (track.type != PC486CDRom.TRACK_TYPE_AUDIO) {
            // Kein Audio-Track → Stille
            return false;
        }

        int sectorInTrack = lba - track.startLba;
        long fileOffset = track.fileOffset + (long) sectorInTrack * track.sectorSize;

        try {
            synchronized (imageFile) {
                // Pruefe ob genug Daten vorhanden
                if (fileOffset + track.sectorSize > imageFile.length()) {
                    return false;
                }

                imageFile.seek(fileOffset);

                if (track.sectorSize == SECTOR_SIZE) {
                    // Raw 2352: Direkt lesen
                    imageFile.readFully(dest, destOffset, SECTOR_SIZE);
                } else if (track.sectorSize == 2048) {
                    // Cooked 2048: Kein Audio-Format, Stille einfuegen
                    java.util.Arrays.fill(dest, destOffset, destOffset + SECTOR_SIZE, (byte) 0);
                    return false;
                } else {
                    // Anderes Format: versuche trotzdem zu lesen
                    int toRead = Math.min(track.sectorSize, SECTOR_SIZE);
                    java.util.Arrays.fill(dest, destOffset, destOffset + SECTOR_SIZE, (byte) 0);
                    imageFile.readFully(dest, destOffset, toRead);
                }
            }
            return true;
        } catch (IOException ex) {
            System.out.println("[CDAudio] Read error at LBA " + lba + ": " + ex.getMessage());
            return false;
        }
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                   Audio Line Management                         ║
    // ╚══════════════════════════════════════════════════════════════════╝

    private boolean openAudioLine() {
        try {
            // CD-DA Format: 44100 Hz, 16-Bit, Stereo, Little-Endian, Signed
            AudioFormat format =
                    new AudioFormat(
                            AudioFormat.Encoding.PCM_SIGNED,
                            SAMPLE_RATE, // Sample Rate
                            16, // Sample Size in Bits
                            2, // Channels (Stereo)
                            4, // Frame Size (2 channels * 2 bytes)
                            SAMPLE_RATE, // Frame Rate
                            false // Little-Endian (CD-DA Standard)
                            );

            DataLine.Info info =
                    new DataLine.Info(SourceDataLine.class, format, AUDIO_BUFFER_SIZE * 4);

            audioLine = (SourceDataLine) AudioSystem.getLine(info);
            audioLine.open(format, AUDIO_BUFFER_SIZE * 4);
            applyVolume();
            audioLine.start();

            System.out.println("[CDAudio] Audio line opened: " + format);
            return true;

        } catch (LineUnavailableException e) {
            System.out.println("[CDAudio] Audio line unavailable: " + e.getMessage());
            audioLine = null;
            return false;
        } catch (IllegalArgumentException e) {
            System.out.println("[CDAudio] Unsupported audio format: " + e.getMessage());
            audioLine = null;
            return false;
        }
    }

    private void closeAudioLine() {
        SourceDataLine line = audioLine;
        audioLine = null;
        if (line != null) {
            try {
                line.stop();
                line.flush();
                line.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void applyVolume() {
        SourceDataLine line = audioLine;
        if (line != null && line.isOpen()) {
            try {
                if (line.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                    FloatControl gain =
                            (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
                    if (volume <= 0.001f) {
                        gain.setValue(gain.getMinimum());
                    } else {
                        float dB = (float) (20.0 * Math.log10(volume));
                        dB = Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), dB));
                        gain.setValue(dB);
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Wendet die aktuelle Lautstaerke auf den Audio-Puffer an (Software-Mixing). Fuer den Fall dass
     * Hardware-Gain-Control nicht verfuegbar ist.
     */
    private void applyVolumeToBuffer(byte[] buffer, int length) {
        float vol = volume;
        if (vol >= 0.99f) return;
        if (vol <= 0.001f) {
            java.util.Arrays.fill(buffer, 0, length, (byte) 0);
            return;
        }

        // 16-Bit Little-Endian Samples skalieren
        for (int i = 0; i < length - 1; i += 2) {
            int lo = buffer[i] & 0xFF;
            int hi = buffer[i + 1];
            short sample = (short) (lo | (hi << 8));
            sample = (short) (sample * vol);
            buffer[i] = (byte) (sample & 0xFF);
            buffer[i + 1] = (byte) ((sample >> 8) & 0xFF);
        }
    }

    // ╔══════════════════════════════════════════════════════════════════╗
    // ║                    Hilfsroutinen                                 ║
    // ╚══════════════════════════════════════════════════════════════════╝

    /** Konvertiert einen LBA-Wert in einen lesbaren Zeit-String (MM:SS:FF). */
    static String lbaToTimeString(int lba) {
        int adjusted = lba + 150;
        int f = adjusted % 75;
        adjusted /= 75;
        int s = adjusted % 60;
        int m = adjusted / 60;
        return String.format("%02d:%02d:%02d", m, s, f);
    }
}
