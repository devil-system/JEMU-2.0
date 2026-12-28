/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the Apple I Ie Auto Type hardware component for Apple IIe.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.iie;

import java.io.*;
import java.util.*;

/**
 * AutoType - Simuliert Tastatureingaben für den Apple IIe Emulator. Kann .bas Textdateien
 * "eintippen".
 *
 * <p>Wartet darauf, dass der Apple II jedes Zeichen verarbeitet hat, bevor das nächste gesendet
 * wird.
 *
 * @author Markus
 */
public class AppleIIeAutoType {

    // States
    private static final int STATE_IDLE = 0;
    private static final int STATE_WAIT_BEFORE_SEND = 1;
    private static final int STATE_KEY_DOWN = 2;
    private static final int STATE_WAIT_STROBE_CLEAR = 3;
    private static final int STATE_WAIT_AFTER_KEY = 4;
    private static final int STATE_WAIT_AFTER_CR = 5;

    private final AppleIIeKeyboard keyboard;
    private final Queue<Character> charQueue = new LinkedList<>();

    private boolean active = false;
    private int state = STATE_IDLE;
    private int delayCounter = 0;

    // Timing-Konstanten (in CPU-Zyklen, 1 MHz ? 1000 Zyklen/ms)
    private int initialDelay = 100000; // 100ms vor dem Start
    private int preKeyDelay = 500; // 0.5ms vor jedem Tastendruck
    private int keyHoldTime = 2000; // 2ms Taste gedrückt halten
    private int postKeyDelay = 3000; // 3ms nach jedem Tastendruck
    private int postCRDelay = 50000; // 50ms nach RETURN (BASIC braucht Zeit)
    private int strobeTimeout = 100000; // Timeout für Strobe-Clear

    private char currentChar = 0;
    private int strobeWaitCounter = 0;

    public AppleIIeAutoType(AppleIIeKeyboard keyboard) {
        this.keyboard = keyboard;
        setSpeed(1);
    }

    /** Lädt eine Textdatei zum Eintippen. */
    public void loadFile(InputStream in) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, "US-ASCII"));
        StringBuilder sb = new StringBuilder();
        String line;

        while ((line = reader.readLine()) != null) {
            // Leerzeilen nicht überspringen
            sb.append(line);
            sb.append('\r'); // Apple II verwendet CR als Zeilenende
        }
        reader.close();

        loadText(sb.toString());
    }

    /** Lädt einen String zum Eintippen. */
    public void loadText(String text) {
        charQueue.clear();

        char lastChar = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);

            // Druckbare ASCII-Zeichen
            if (c >= 32 && c <= 126) {
                charQueue.add(c);
                lastChar = c;
            }
            // Carriage Return
            else if (c == '\r') {
                charQueue.add('\r');
                lastChar = '\r';
            }
            // Line Feed -> CR (aber nicht nach CR)
            else if (c == '\n') {
                if (lastChar != '\r') {
                    charQueue.add('\r');
                    lastChar = '\r';
                }
            }
            // Tab -> 2 Leerzeichen
            else if (c == '\t') {
                charQueue.add(' ');
                charQueue.add(' ');
                lastChar = ' ';
            }
        }

        if (!charQueue.isEmpty()) {
            active = true;
            state = STATE_WAIT_BEFORE_SEND;
            delayCounter = initialDelay;
            strobeWaitCounter = 0;

            System.out.println("AutoType: " + charQueue.size() + " characters queued");
            System.out.println("AutoType: Press F12 to stop, F11 to pause");
        }
    }

    /** Wird jeden CPU-Zyklus aufgerufen. */
    public void cycle() {
        if (!active) {
            return;
        }

        switch (state) {
            case STATE_WAIT_BEFORE_SEND:
                // Warten vor dem Senden (initial delay oder pre-key delay)
                if (delayCounter > 0) {
                    delayCounter--;
                    return;
                }
                // Prüfen ob Queue leer ist
                if (charQueue.isEmpty()) {
                    finish();
                    return;
                }
                // Nächstes Zeichen holen und senden
                currentChar = charQueue.poll();
                sendKey(currentChar);
                state = STATE_KEY_DOWN;
                delayCounter = keyHoldTime;
                break;

            case STATE_KEY_DOWN:
                // Taste wird "gedrückt" gehalten
                if (delayCounter > 0) {
                    delayCounter--;
                    return;
                }
                // Jetzt warten bis Apple II die Taste gelesen hat (Strobe cleared)
                state = STATE_WAIT_STROBE_CLEAR;
                strobeWaitCounter = 0;
                break;

            case STATE_WAIT_STROBE_CLEAR:
                // Warten bis die Strobe gelöscht wurde (Bit 7 = 0)
                int keyData = keyboard.read();
                if ((keyData & 0x80) == 0) {
                    // Strobe wurde gelöscht - Apple II hat die Taste verarbeitet
                    state = STATE_WAIT_AFTER_KEY;
                    // Nach CR länger warten (BASIC muss die Zeile verarbeiten)
                    if (currentChar == '\r') {
                        delayCounter = postCRDelay;
                    } else {
                        delayCounter = postKeyDelay;
                    }
                    return;
                }

                // Timeout-Schutz
                strobeWaitCounter++;
                if (strobeWaitCounter > strobeTimeout) {
                    System.out.println(
                            "AutoType: Strobe timeout at char '"
                                    + (currentChar >= 32 ? currentChar : '?')
                                    + "' (0x"
                                    + Integer.toHexString(currentChar)
                                    + ")");
                    // Trotzdem weitermachen
                    state = STATE_WAIT_AFTER_KEY;
                    delayCounter = postKeyDelay;
                }
                break;

            case STATE_WAIT_AFTER_KEY:
                // Pause nach dem Zeichen
                if (delayCounter > 0) {
                    delayCounter--;
                    return;
                }
                // Bereit für nächstes Zeichen
                state = STATE_WAIT_BEFORE_SEND;
                delayCounter = preKeyDelay;
                break;
        }
    }

    /** Sendet ein Zeichen an die Tastatur. */
    private void sendKey(char c) {
        int appleChar;

        if (c == '\r') {
            // Carriage Return
            appleChar = 0x0D | 0x80;
        } else {
            // Normale Zeichen - zu Großbuchstaben für BASIC
            char upper = c;
            if (c >= 'a' && c <= 'z') {
                upper = (char) (c - 32);
            }
            appleChar = (upper & 0x7F) | 0x80;
        }

        keyboard.injectKey(appleChar);

        // Debug-Ausgabe (optional)
        // System.out.print(c >= 32 ? c : "\\r");
    }

    /** AutoType beendet. */
    private void finish() {
        active = false;
        state = STATE_IDLE;
        System.out.println("\nAutoType: Finished");
    }

    /** Stoppt das AutoType sofort. */
    public void stop() {
        active = false;
        charQueue.clear();
        state = STATE_IDLE;
        System.out.println("AutoType: Stopped (" + charQueue.size() + " chars remaining)");
    }

    /** Pausiert oder setzt das AutoType fort. */
    public void togglePause() {
        if (active) {
            active = false;
            System.out.println("AutoType: Paused (" + charQueue.size() + " chars remaining)");
        } else if (!charQueue.isEmpty()) {
            active = true;
            System.out.println("AutoType: Resumed");
        }
    }

    /** Prüft ob AutoType aktiv ist. */
    public boolean isActive() {
        return active;
    }

    /** Prüft ob AutoType pausiert ist (aber noch Zeichen hat). */
    public boolean isPaused() {
        return !active && !charQueue.isEmpty();
    }

    /** Anzahl der verbleibenden Zeichen. */
    public int getRemainingChars() {
        return charQueue.size();
    }

    /** Aktuelles Zeichen (für Debug/Anzeige). */
    public char getCurrentChar() {
        return currentChar;
    }

    /**
     * Setzt die Geschwindigkeit.
     *
     * @param speed 1=langsam, 2=normal, 3=schnell
     */
    public void setSpeed(int speed) {
        switch (speed) {
            case 1: // Langsam
                preKeyDelay = 4000;
                keyHoldTime = 4000;
                postKeyDelay = 6000;
                postCRDelay = 800000;
                break;
            case 2: // Normal
                preKeyDelay = 500;
                keyHoldTime = 2000;
                postKeyDelay = 3000;
                postCRDelay = 50000;
                break;
            case 3: // Schnell
                preKeyDelay = 200;
                keyHoldTime = 1000;
                postKeyDelay = 1000;
                postCRDelay = 30000;
                break;
        }
    }

    /** Setzt individuelle Timing-Parameter. */
    public void setTiming(int preKey, int keyHold, int postKey, int postCR) {
        this.preKeyDelay = preKey;
        this.keyHoldTime = keyHold;
        this.postKeyDelay = postKey;
        this.postCRDelay = postCR;
    }
}
