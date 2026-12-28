/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Amiga Keyboard Emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.awt.event.KeyEvent;
import java.util.ArrayDeque;
import jemu.core.device.Device;

/**
 * Amiga Keyboard Emulation.
 *
 * <p>Vollstaendige Tastenbelegung fuer englische (US) Tastatur. Amiga-Keycodes gemaess Amiga
 * Hardware Reference Manual 3rd Edition.
 *
 * <p>Amiga Keycode Map (Hex): +---------+------+------+------+------+------+------+------+------+ |
 * Row | 0 | 1 | 2 | 3 | 4 | 5 | 6 | 7 |
 * +---------+------+------+------+------+------+------+------+------+ | 0x00-07 | `~ | 1! | 2@ | 3#
 * | 4$ | 5% | 6^ | 7& | | 0x08-0F | 8* | 9( | 0) | -_ | =+ | \| | (nd) | NP0 | | 0x10-17 | Q | W |
 * E | R | T | Y | U | I | | 0x18-1F | O | P | [{ | ]} | (nd) | NP1 | NP2 | NP3 | | 0x20-27 | A | S
 * | D | F | G | H | J | K | | 0x28-2F | L | ;: | '" | (nd) | (nd) | NP4 | NP5 | NP6 | | 0x30-37 | <
 * | Z | X | C | V | B | N | M | | 0x38-3F | ,< | .> | /? | (nd) | NP. | NP7 | NP8 | NP9 | | 0x40-47
 * | SPC | BS | TAB | NP-E | RET | ESC | DEL | (nd)| | 0x48-4F | (nd) | (nd) | NP- | (nd) | UP | DN
 * | RT | LF | | 0x50-57 | F1 | F2 | F3 | F4 | F5 | F6 | F7 | F8 | | 0x58-5F | F9 | F10 | NP( | NP)
 * | NP/ | NP* | NP+ | HLP | | 0x60-67 | LSFT | RSFT | CAPS | CTRL | LALT | RALT | LAMG | RAMG|
 * +---------+------+------+------+------+------+------+------+------+
 *
 * <p>NP = Numpad, (nd) = not defined, HLP = Help
 */
final class AmigaKeyboard extends Device {

    private final CIA8520 ciaA;
    private final ArrayDeque<Integer> serialQueue = new ArrayDeque<Integer>();
    private int serialData = 0xFF;
    private int lineDelay;

    AmigaKeyboard(CIA8520 ciaA) {
        super("Amiga Keyboard");
        this.ciaA = ciaA;
    }

    @Override
    public void reset() {
        serialQueue.clear();
        serialData = 0xFF;
        lineDelay = 10;
        // Keyboard Reset Sequence: 0xFD (Initiate Power-Up Key Stream)
        // dann 0xFE (Terminate Power-Up Key Stream)
        queueRawCode(0xFD);
        queueRawCode(0xFE);
    }

    int[] savePendingSerialCodes() {
        int[] codes = new int[serialQueue.size()];
        int i = 0;
        for (Integer code : serialQueue) codes[i++] = code;
        return codes;
    }

    void restorePendingSerialCodes(int[] codes) {
        serialQueue.clear();
        if (codes != null) for (int code : codes) serialQueue.addLast(code & 0xFF);
    }

    void tickScanline() {
        if (serialQueue.isEmpty()) return;
        if (--lineDelay > 0) return;
        lineDelay = 10;
        sendNext();
    }

    void handshake() {
        if (!serialQueue.isEmpty()) {
            lineDelay = 1;
        }
    }

    void keyPressed(KeyEvent e) {
        // Joystick-Tasten (Numpad) werden NICHT an die Tastatur gesendet,
        // da sie als Joystick in AmigaJoystick verarbeitet werden.
        // Wir senden sie trotzdem, damit Programme die den Numpad
        // direkt lesen auch funktionieren.
        int code = amigaKeyCode(e);
        if (code >= 0) queueRawCode(code);
    }

    void keyPressed(int javaKey, int keyLocation) {
        int code = amigaKeyCode(javaKey, keyLocation);
        if (code >= 0) queueRawCode(code);
    }

    void keyReleased(KeyEvent e) {
        int code = amigaKeyCode(e);
        if (code >= 0) queueRawCode(code | 0x80);
    }

    void keyReleased(int javaKey, int keyLocation) {
        int code = amigaKeyCode(javaKey, keyLocation);
        if (code >= 0) queueRawCode(code | 0x80);
    }

    int readSerialData() {
        return serialData & 0xFF;
    }

    // CIA SDR is a writable latch, not an immutable last-key value.
    // Retain this backing field for compatibility with existing savestates.
    void writeSerialData(int value) {
        serialData = value & 0xFF;
    }

    // ----------------------------------------------------------------
    //  Private Hilfsmethoden
    // ----------------------------------------------------------------

    private void queueRawCode(int raw) {
        serialQueue.addLast(encodeForAmigaKeyboard(raw & 0xFF));
    }

    private void sendNext() {
        serialData = serialQueue.removeFirst() & 0xFF;
        ciaA.raiseSerialInterrupt();
    }

    /**
     * Amiga Keyboard Serial Encoding: 1. Rotate left by 1 bit 2. Invert all bits (Gemaess Hardware
     * Reference Manual)
     */
    private int encodeForAmigaKeyboard(int raw) {
        int rotated = ((raw << 1) | (raw >>> 7)) & 0xFF;
        return (~rotated) & 0xFF;
    }

    /**
     * Konvertiert Java KeyEvent in Amiga Hardware-Keycode. Gibt -1 zurueck wenn die Taste nicht
     * gemappt ist.
     *
     * <p>Wichtig: KeyEvent wird statt nur keyCode uebergeben, damit wir die Key-Location
     * (links/rechts) auswerten koennen.
     */
    private int amigaKeyCode(KeyEvent e) {
        return amigaKeyCode(e.getKeyCode(), e.getKeyLocation());
    }

    private int amigaKeyCode(int javaKey, int keyLocation) {

        // ---- Buchstaben A-Z ----
        // Java VK_A..VK_Z = 65..90, alphabetisch
        // Amiga-Codes nach physischer Tastaturposition (QWERTY-Layout)
        if (javaKey >= KeyEvent.VK_A && javaKey <= KeyEvent.VK_Z) {
            switch (javaKey) {
                case KeyEvent.VK_A:
                    return 0x20;
                case KeyEvent.VK_B:
                    return 0x35;
                case KeyEvent.VK_C:
                    return 0x33;
                case KeyEvent.VK_D:
                    return 0x22;
                case KeyEvent.VK_E:
                    return 0x12;
                case KeyEvent.VK_F:
                    return 0x23;
                case KeyEvent.VK_G:
                    return 0x24;
                case KeyEvent.VK_H:
                    return 0x25;
                case KeyEvent.VK_I:
                    return 0x17;
                case KeyEvent.VK_J:
                    return 0x26;
                case KeyEvent.VK_K:
                    return 0x27;
                case KeyEvent.VK_L:
                    return 0x28;
                case KeyEvent.VK_M:
                    return 0x37;
                case KeyEvent.VK_N:
                    return 0x36;
                case KeyEvent.VK_O:
                    return 0x18;
                case KeyEvent.VK_P:
                    return 0x19;
                case KeyEvent.VK_Q:
                    return 0x10;
                case KeyEvent.VK_R:
                    return 0x13;
                case KeyEvent.VK_S:
                    return 0x21;
                case KeyEvent.VK_T:
                    return 0x14;
                case KeyEvent.VK_U:
                    return 0x16;
                case KeyEvent.VK_V:
                    return 0x34;
                case KeyEvent.VK_W:
                    return 0x11;
                case KeyEvent.VK_X:
                    return 0x32;
                case KeyEvent.VK_Y:
                    return 0x15;
                case KeyEvent.VK_Z:
                    return 0x31;
                default:
                    return -1;
            }
        }

        // ---- Hauptblock Ziffern 1-9 ----
        if (javaKey >= KeyEvent.VK_1 && javaKey <= KeyEvent.VK_9) {
            return 0x01 + (javaKey - KeyEvent.VK_1);
        }
        // ---- Hauptblock Ziffer 0 ----
        if (javaKey == KeyEvent.VK_0) return 0x0A;

        // ---- Numpad Ziffern 0-9 ----
        if (javaKey >= KeyEvent.VK_NUMPAD0 && javaKey <= KeyEvent.VK_NUMPAD9) {
            // Amiga Numpad-Codes: 0=0x0F, 1=0x1D, 2=0x1E, 3=0x1F,
            //                     4=0x2D, 5=0x2E, 6=0x2F,
            //                     7=0x3D, 8=0x3E, 9=0x3F
            final int[] numpadDigitMap = {
                0x0F, // Numpad 0
                0x1D, // Numpad 1
                0x1E, // Numpad 2
                0x1F, // Numpad 3
                0x2D, // Numpad 4
                0x2E, // Numpad 5
                0x2F, // Numpad 6
                0x3D, // Numpad 7
                0x3E, // Numpad 8
                0x3F // Numpad 9
            };
            return numpadDigitMap[javaKey - KeyEvent.VK_NUMPAD0];
        }

        // ---- Alle anderen Tasten per switch ----
        switch (javaKey) {

                // === Obere Zahlenreihe Sonderzeichen ===
            case KeyEvent.VK_BACK_QUOTE:
                return 0x00; // `  ~
            case KeyEvent.VK_MINUS:
                return 0x0B; // -  _
            case KeyEvent.VK_EQUALS:
                return 0x0C; // =  +
            case KeyEvent.VK_BACK_SLASH:
                return 0x0D; // \  |

                // === QWERTY-Reihe ===
            case KeyEvent.VK_OPEN_BRACKET:
                return 0x1A; // [  {
            case KeyEvent.VK_CLOSE_BRACKET:
                return 0x1B; // ]  }

                // === ASDF-Reihe ===
            case KeyEvent.VK_SEMICOLON:
                return 0x29; // ;  :
            case KeyEvent.VK_QUOTE:
                return 0x2A; // '  "

                // === ZXCV-Reihe ===
                // 0x30 = internationale Taste links von Z (< auf DE-Tastatur)
                // Auf US-Tastatur nicht vorhanden, trotzdem mappen
            case KeyEvent.VK_LESS:
                return 0x30; // < (intl)
            case KeyEvent.VK_COMMA:
                return 0x38; // ,  <
            case KeyEvent.VK_PERIOD:
                return 0x39; // .  >
            case KeyEvent.VK_SLASH:
                return 0x3A; // /  ?

                // === Leerzeichen & Bearbeitung ===
            case KeyEvent.VK_SPACE:
                return 0x40;
            case KeyEvent.VK_BACK_SPACE:
                return 0x41;
            case KeyEvent.VK_TAB:
                return 0x42;
            case KeyEvent.VK_ENTER:
                // Numpad-Enter vs. normaler Enter
                if (keyLocation == KeyEvent.KEY_LOCATION_NUMPAD) {
                    return 0x43; // Numpad Enter
                }
                return 0x44; // Return

            case KeyEvent.VK_ESCAPE:
                return 0x45;
            case KeyEvent.VK_DELETE:
                return 0x46; // Del (Forward Delete)

                // === Modifier-Tasten ===
                // Shift: links=0x60, rechts=0x61
            case KeyEvent.VK_SHIFT:
                return (keyLocation == KeyEvent.KEY_LOCATION_RIGHT) ? 0x61 : 0x60;

                // Caps Lock
            case KeyEvent.VK_CAPS_LOCK:
                return 0x62;

                // Control: Amiga hat nur eine CTRL-Taste (0x63)
            case KeyEvent.VK_CONTROL:
                return 0x63;

                // Alt: links=0x64 (Left Alt), rechts=0x65 (Right Alt)
            case KeyEvent.VK_ALT:
                return (keyLocation == KeyEvent.KEY_LOCATION_RIGHT) ? 0x65 : 0x64;

                // Windows/Meta-Taste = Amiga-Taste: links=0x66, rechts=0x67
            case KeyEvent.VK_META:
                return (keyLocation == KeyEvent.KEY_LOCATION_RIGHT) ? 0x67 : 0x66;
            case KeyEvent.VK_WINDOWS:
                return (keyLocation == KeyEvent.KEY_LOCATION_RIGHT) ? 0x67 : 0x66;

                // === Cursor-Tasten ===
            case KeyEvent.VK_UP:
                return 0x4C;
            case KeyEvent.VK_DOWN:
                return 0x4D;
            case KeyEvent.VK_RIGHT:
                return 0x4E;
            case KeyEvent.VK_LEFT:
                return 0x4F;

                // === F-Tasten ===
            case KeyEvent.VK_F1:
                return 0x50;
            case KeyEvent.VK_F2:
                return 0x51;
            case KeyEvent.VK_F3:
                return 0x52;
            case KeyEvent.VK_F4:
                return 0x53;
            case KeyEvent.VK_F5:
                return 0x54;
            case KeyEvent.VK_F6:
                return 0x55;
            case KeyEvent.VK_F7:
                return 0x56;
            case KeyEvent.VK_F8:
                return 0x57;
            case KeyEvent.VK_F9:
                return 0x58;
            case KeyEvent.VK_F10:
                return 0x59;

                // === Numpad Sonderzeichen ===
            case KeyEvent.VK_DECIMAL:
                return 0x3C; // Numpad .
            case KeyEvent.VK_SUBTRACT:
                return 0x4A; // Numpad -
            case KeyEvent.VK_ADD:
                return 0x5E; // Numpad +
            case KeyEvent.VK_MULTIPLY:
                return 0x5D; // Numpad *
            case KeyEvent.VK_DIVIDE:
                return 0x5C; // Numpad /

                // Numpad Enter (wird auch durch VK_ENTER + NUMPAD location gefangen,
                // hier als Sicherheit fuer Systeme die VK_ACCEPT senden)
            case KeyEvent.VK_ACCEPT:
                return 0x43;

                // Numpad ( und ) - Amiga A1000 Tastatur hat diese
            case KeyEvent.VK_LEFT_PARENTHESIS:
                return 0x5A;
            case KeyEvent.VK_RIGHT_PARENTHESIS:
                return 0x5B;

                // === Help-Taste = Insert auf PC ===
            case KeyEvent.VK_INSERT:
                return 0x5F;

                // === Nicht standardmaessig auf Amiga, trotzdem mappen ===
                // (werden von manchen Programmen/Spielen ignoriert)
            case KeyEvent.VK_HOME:
                return -1; // kein Amiga-Aequivalent
            case KeyEvent.VK_END:
                return -1;
            case KeyEvent.VK_PAGE_UP:
                return -1;
            case KeyEvent.VK_PAGE_DOWN:
                return -1;

                // Pause/Break -> kein Amiga-Aequivalent
            case KeyEvent.VK_PAUSE:
                return -1;

                // Scroll Lock -> kein Amiga-Aequivalent
            case KeyEvent.VK_SCROLL_LOCK:
                return -1;

                // Num Lock -> kein Amiga-Aequivalent
            case KeyEvent.VK_NUM_LOCK:
                return -1;

                // Print Screen -> kein Amiga-Aequivalent
            case KeyEvent.VK_PRINTSCREEN:
                return -1;

            default:
                return -1;
        }
    }
}
