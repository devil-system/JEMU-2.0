/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Maps keyboard events to emulated key states for Amstrad PCW16.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw16;

import java.awt.event.KeyEvent;
import java.util.ArrayDeque;

/**
 * PcW16 keyboard path, modelled faithfully on ANNE's AnneKeyboard/PcKeyboard (joyce-2.5.5
 * bin/AnneKeyboard.cxx, bin/PcKeyboard.cxx): a PC/AT keyboard behind the Anne ASIC, one byte at a
 * time through port F4, handshake bits in port F5, F8 bit 1 as interrupt.
 *
 * <p>ANNE semantics implemented here: - F4 read pops the queue and drops the interrupt; a further
 * queued byte raises it again. - F5 read reports the handshake bits; while a byte is queued the
 * parity (of the queued byte) and stop bit are presented as well. - F4 write only latches a command
 * byte while the host is in output mode. - F5 write protocol: 0x02 enters output mode, 0x07/0x87
 * strobes, 0x01 delivers the latched command to the keyboard (onCommand), 0x04 resets the interface
 * shift (queue untouched), 0x01/0x00 are the clock/tx bits. - The keyboard powers up silent;
 * 0xFA/0xAA arrive only as the answer to the 0xFF reset command, exactly like ANNE's
 * PcKeyboard::onCommand.
 */
final class PCW16Keyboard {
    private static final int PARITY_MASK = 1 << 7;
    private static final int STOP_MASK = 1 << 6;
    private static final int START_MASK = 1 << 5;
    private static final int BUSY_MASK = 1 << 4;
    private static final int FORCE_CLOCK = 1 << 1;
    private static final int TRANSMIT = 1 << 0;
    private static final int RESET_INTERFACE = 1 << 2;

    private static final int ST_NORMAL = 0;
    private static final int ST_OUTPUT = 1;
    private static final int ST_WRDATA = 2;

    private final ArrayDeque<Integer> queue = new ArrayDeque<>();
    private int shiftBits; // KB_* handshake bits (busy/clock/tx/...)
    private int proto = ST_NORMAL;
    private int command; // latched host->keyboard command byte
    private int cmdActive; // awaiting a command parameter byte
    private int scanSet = 2; // Rosanne expects set 2
    private boolean interrupt;
    /* A real AT keyboard announces itself after power-on with the BAT pass
     * (0xAA) followed by its ID (0xAB 0x83); the Anne ASIC holds those bytes
     * until the OS drain reads them. Delayed like the real thing. */
    private int batDelay = 0;
    private int keysWaiting = 0;
    int pushCount = 0;
    private static final int BAT_TICKS = 150; // ~300 ms at 2 ms per tick

    /* odd-parity data -> parity flag set (keyboard data has odd parity) */
    private static boolean evenParity(int data) {
        return (Integer.bitCount(data & 0xff) & 1) == 0;
    }

    synchronized void reset() {
        queue.clear();
        shiftBits = 0;
        proto = ST_NORMAL;
        command = 0;
        cmdActive = 0;
        scanSet = 2;
        interrupt = false;
        batDelay = BAT_TICKS;
    }

    /** Called at ~500 Hz from the machine cycle loop. */
    synchronized void tick() {
        if (keysWaiting > 0 && (shiftBits & (FORCE_CLOCK | BUSY_MASK)) == 0) {
            keysWaiting = 0;
            shiftBits |= BUSY_MASK;
            interrupt = true;
        }
        if (batDelay > 0 && --batDelay == 0) {
            /* power-on / reset announcement: BAT pass plus the two ID
             * bytes, like a real AT keyboard */
            pushKey(0xAA);
            pushKey(0xAB);
            pushKey(scanSet == 2 ? 0x83 : 0x83);
        }
    }

    synchronized boolean isInterrupt() {
        return interrupt;
    }

    synchronized int queueSize() {
        return queue.size();
    }

    synchronized int batState() {
        return batDelay;
    }

    /**
     * Port F4 read: pop one byte from the keyboard queue. Like MAME's data_shift_r this only drops
     * BUSY and the interrupt; the parity/ stop/start bits of the last byte stay visible in the
     * status port.
     */
    synchronized int readData() {
        interrupt = false;
        shiftBits &= ~BUSY_MASK;
        int data = 0;
        if (!queue.isEmpty()) {
            data = queue.poll();
        }
        if (!queue.isEmpty()) {
            shiftBits |= BUSY_MASK;
            interrupt = true;
        }
        return data;
    }

    /** Port F5 read: handshake/status bits. */
    synchronized int readStatus() {
        int b =
                shiftBits
                        & (PARITY_MASK
                                | STOP_MASK
                                | START_MASK
                                | BUSY_MASK
                                | FORCE_CLOCK
                                | TRANSMIT);
        if (!queue.isEmpty()) {
            int k = queue.peek();
            return (evenParity(k) ? PARITY_MASK : 0) | STOP_MASK | (b & 0x1f);
        }
        return b;
    }

    /** Port F5 write: control bits / transmit protocol. */
    synchronized void writeControl(int value) {
        boolean wasResetOnly = (value & RESET_INTERFACE) != 0;
        shiftBits = (shiftBits & ~3) | (value & 3);
        int v = value & 0x87;
        if (proto == ST_OUTPUT && (v == 7 || v == 0x87)) {
            proto = ST_WRDATA;
            return;
        }
        if (proto == ST_WRDATA && (value & 0xff) == 1) {
            onCommand();
            proto = ST_NORMAL;
            return;
        }
        if ((value & RESET_INTERFACE) != 0) {
            /* ANNE AnneKeyboard::out: "0x04: Reset interface to read mode"
             * clears m_shift completely.  Keeping the old handshake bits
             * here made port F5 read 0x40 forever; Rosanne's keyboard scan
             * then never saw a clean status and the desktop froze. */
            shiftBits = 0;
            proto = ST_NORMAL;
            return;
        }
        if ((value & FORCE_CLOCK) != 0) {
            proto = ST_OUTPUT;
        }
    }

    /** Port F4 write: latches a command byte while in output mode. */
    synchronized void writeData(int value) {
        if (proto == ST_OUTPUT) {
            command = value & 0xff;
        }
    }

    /* AT keyboard command engine, per PcKeyboard::onCommand. */
    private void onCommand() {
        switch (cmdActive) {
            case 0xED:
                cmdActive = 0;
                if ((command & 0x80) == 0) {
                    pushKey(0xFA);
                    return;
                }
                break;
            case 0xF0:
                cmdActive = 0;
                if (command < 4) {
                    pushKey(0xFA);
                    if (command == 0) {
                        pushKey(scanSet);
                    } else {
                        scanSet = command;
                    }
                    return;
                }
                pushKey(0xFE);
                return;
            case 0xF3:
                cmdActive = 0;
                if ((command & 0x80) == 0) {
                    pushKey(0xFA);
                    return;
                }
                break;
            default:
                break;
        }
        switch (command) {
            case 0xED:
                pushKey(0xFA);
                cmdActive = 0xED;
                break;
            case 0xEE:
                pushKey(0xEE);
                break;
            case 0xF0:
                pushKey(0xFA);
                cmdActive = 0xF0;
                break;
            case 0xF2:
                pushKey(0xFA);
                pushKey(0xAB);
                pushKey(0x83);
                break;
            case 0xF3:
                pushKey(0xFA);
                cmdActive = 0xF3;
                break;
            case 0xF4:
                queue.clear();
                interrupt = false;
                shiftBits &= ~BUSY_MASK;
                pushKey(0xFA);
                break;
            case 0xF5:
            case 0xF6:
                reset();
                pushKey(0xFA);
                break;
            case 0xFF:
                /* A real AT keyboard drops everything pending on reset,
                 * then answers with ACK, BAT pass and its two ID bytes.
                 * (Stale power-on BAT bytes in the queue would make the
                 * boot ROM's FA expect fail and take the error path.) */
                queue.clear();
                interrupt = false;
                shiftBits &= ~BUSY_MASK;
                cmdActive = 0;
                scanSet = 2;
                pushKey(0xFA);
                pushKey(0xAA);
                pushKey(0xAB);
                pushKey(0x83);
                break;
            default:
                pushKey(0xFE);
                break;
        }
    }

    private void pushKey(int kc) {
        pushCount++;
        queue.add(kc & 0xff);
        /* MAME signal_byte_received: stop set, start clear, parity of data */
        shiftBits &= ~(PARITY_MASK | START_MASK);
        shiftBits |= STOP_MASK;
        if (evenParity(kc)) {
            shiftBits |= PARITY_MASK;
        }
        if ((shiftBits & (FORCE_CLOCK | BUSY_MASK)) == 0) {
            shiftBits |= BUSY_MASK;
            interrupt = true;
        } else {
            keysWaiting = 1;
        }
    }

    /* ------------------------------------------------------------------ *
     *  Host side: JEMU key events -> AT byte sequences                   *
     * ------------------------------------------------------------------ */

    synchronized void hostKeyPressed(KeyEvent e) {
        int[] seq = scanCode(e, true);
        if (seq != null) {
            for (int b : seq) {
                pushKey(b);
            }
        }
    }

    synchronized void hostKeyReleased(KeyEvent e) {
        int[] seq = scanCode(e, false);
        if (seq != null) {
            for (int b : seq) {
                pushKey(b);
            }
        }
    }

    private int[] make(int code) {
        if ((code & 0xE000) == 0xE000) { // extended: 0xE0 prefix
            return new int[] {0xE0, code & 0xff};
        }
        return new int[] {code};
    }

    private int[] brk(int code) {
        if (scanSet == 2) {
            if ((code & 0xE000) == 0xE000) {
                return new int[] {0xE0, 0xF0, code & 0xff};
            }
            return new int[] {0xF0, code};
        }
        if ((code & 0xE000) == 0xE000) {
            return new int[] {0xE0, (code & 0xff) | 0x80};
        }
        return new int[] {code | 0x80};
    }

    private int[] scanCode(KeyEvent e, boolean press) {
        int code = scanSet == 2 ? set2(e) : set1(e);
        if (code == 0) {
            return null;
        }
        if (code == 0xE114) { // Pause: special fixed sequence
            return press
                    ? (scanSet == 2
                            ? new int[] {0xE1, 0x14, 0x77, 0xE1, 0xF0, 0x14, 0xF0, 0x77}
                            : new int[] {0xE1, 0x1D, 0x45, 0xE1, 0x9D, 0xC5})
                    : null;
        }
        return press ? make(code) : brk(code);
    }

    /** AT set 1 make codes (ANNE PcKeyboard default table). */
    private static int set1(KeyEvent e) {
        switch (e.getKeyCode()) {
            case KeyEvent.VK_ESCAPE:
                return 0x01;
            case KeyEvent.VK_F1:
                return 0x3B;
            case KeyEvent.VK_F2:
                return 0x3C;
            case KeyEvent.VK_F3:
                return 0x3D;
            case KeyEvent.VK_F4:
                return 0x3E;
            case KeyEvent.VK_F5:
                return 0x3F;
            case KeyEvent.VK_F6:
                return 0x40;
            case KeyEvent.VK_F7:
                return 0x41;
            case KeyEvent.VK_F8:
                return 0x42;
            case KeyEvent.VK_F9:
                return 0x43;
            case KeyEvent.VK_F10:
                return 0x44;
            case KeyEvent.VK_F11:
                return 0x57;
            case KeyEvent.VK_F12:
                return 0x58;
            case KeyEvent.VK_PRINTSCREEN:
                return 0xE037;
            case KeyEvent.VK_SCROLL_LOCK:
                return 0x46;
            case KeyEvent.VK_PAUSE:
                return 0xE114;
            case KeyEvent.VK_BACK_QUOTE:
                return 0x29;
            case KeyEvent.VK_1:
                return 0x02;
            case KeyEvent.VK_2:
                return 0x03;
            case KeyEvent.VK_3:
                return 0x04;
            case KeyEvent.VK_4:
                return 0x05;
            case KeyEvent.VK_5:
                return 0x06;
            case KeyEvent.VK_6:
                return 0x07;
            case KeyEvent.VK_7:
                return 0x08;
            case KeyEvent.VK_8:
                return 0x09;
            case KeyEvent.VK_9:
                return 0x0A;
            case KeyEvent.VK_0:
                return 0x0B;
            case KeyEvent.VK_MINUS:
                return 0x0C;
            case KeyEvent.VK_EQUALS:
                return 0x0D;
            case KeyEvent.VK_BACK_SPACE:
                return 0x0E;
            case KeyEvent.VK_TAB:
                return 0x0F;
            case KeyEvent.VK_Q:
                return 0x10;
            case KeyEvent.VK_W:
                return 0x11;
            case KeyEvent.VK_E:
                return 0x12;
            case KeyEvent.VK_R:
                return 0x13;
            case KeyEvent.VK_T:
                return 0x14;
            case KeyEvent.VK_Y:
                return 0x15;
            case KeyEvent.VK_U:
                return 0x16;
            case KeyEvent.VK_I:
                return 0x17;
            case KeyEvent.VK_O:
                return 0x18;
            case KeyEvent.VK_P:
                return 0x19;
            case KeyEvent.VK_OPEN_BRACKET:
                return 0x1A;
            case KeyEvent.VK_CLOSE_BRACKET:
                return 0x1B;
            case KeyEvent.VK_CAPS_LOCK:
                return 0x3A;
            case KeyEvent.VK_A:
                return 0x1E;
            case KeyEvent.VK_S:
                return 0x1F;
            case KeyEvent.VK_D:
                return 0x20;
            case KeyEvent.VK_F:
                return 0x21;
            case KeyEvent.VK_G:
                return 0x22;
            case KeyEvent.VK_H:
                return 0x23;
            case KeyEvent.VK_J:
                return 0x24;
            case KeyEvent.VK_K:
                return 0x25;
            case KeyEvent.VK_L:
                return 0x26;
            case KeyEvent.VK_SEMICOLON:
                return 0x27;
            case KeyEvent.VK_QUOTE:
                return 0x28;
            case KeyEvent.VK_ENTER:
                return 0x1C;
            case KeyEvent.VK_SHIFT:
                return e.getKeyLocation() == KeyEvent.KEY_LOCATION_RIGHT ? 0x36 : 0x2A;
            case KeyEvent.VK_BACK_SLASH:
                return 0x2B;
            case KeyEvent.VK_Z:
                return 0x2C;
            case KeyEvent.VK_X:
                return 0x2D;
            case KeyEvent.VK_C:
                return 0x2E;
            case KeyEvent.VK_V:
                return 0x2F;
            case KeyEvent.VK_B:
                return 0x30;
            case KeyEvent.VK_N:
                return 0x31;
            case KeyEvent.VK_M:
                return 0x32;
            case KeyEvent.VK_COMMA:
                return 0x33;
            case KeyEvent.VK_PERIOD:
                return 0x34;
            case KeyEvent.VK_SLASH:
                return 0x35;
            case KeyEvent.VK_CONTROL:
                return e.getKeyLocation() == KeyEvent.KEY_LOCATION_RIGHT ? 0xE01D : 0x1D;
            case KeyEvent.VK_ALT:
                return e.getKeyLocation() == KeyEvent.KEY_LOCATION_RIGHT ? 0xE038 : 0x38;
            case KeyEvent.VK_SPACE:
                return 0x39;
            case 0x020D:
                return 0xE05D; // VK_CONTEXT Menu key
            case KeyEvent.VK_UP:
                return 0xE048;
            case KeyEvent.VK_DOWN:
                return 0xE050;
            case KeyEvent.VK_LEFT:
                return 0xE04B;
            case KeyEvent.VK_RIGHT:
                return 0xE04D;
            case KeyEvent.VK_INSERT:
                return 0xE052;
            case KeyEvent.VK_HOME:
                return 0xE047;
            case KeyEvent.VK_PAGE_UP:
                return 0xE049;
            case KeyEvent.VK_DELETE:
                return 0xE053;
            case KeyEvent.VK_END:
                return 0xE04F;
            case KeyEvent.VK_PAGE_DOWN:
                return 0xE051;
            case KeyEvent.VK_NUM_LOCK:
                return 0x45;
            case KeyEvent.VK_DIVIDE:
                return 0xE035;
            case KeyEvent.VK_MULTIPLY:
                return 0x37;
            case KeyEvent.VK_SUBTRACT:
                return 0x4A;
            case KeyEvent.VK_ADD:
                return 0x4E;
            case KeyEvent.VK_DECIMAL:
                return 0x53;
            case KeyEvent.VK_NUMPAD7:
                return 0x47;
            case KeyEvent.VK_NUMPAD8:
                return 0x48;
            case KeyEvent.VK_NUMPAD9:
                return 0x49;
            case KeyEvent.VK_NUMPAD4:
                return 0x4B;
            case KeyEvent.VK_NUMPAD5:
                return 0x4C;
            case KeyEvent.VK_NUMPAD6:
                return 0x4D;
            case KeyEvent.VK_NUMPAD1:
                return 0x4F;
            case KeyEvent.VK_NUMPAD2:
                return 0x50;
            case KeyEvent.VK_NUMPAD3:
                return 0x51;
            case KeyEvent.VK_NUMPAD0:
                return 0x52;
            default:
                return 0;
        }
    }

    /** AT set 2 make codes (kept for guests that switch scan sets). */
    private static int set2(KeyEvent e) {
        switch (e.getKeyCode()) {
            case KeyEvent.VK_ESCAPE:
                return 0x76;
            case KeyEvent.VK_F1:
                return 0x05;
            case KeyEvent.VK_F2:
                return 0x06;
            case KeyEvent.VK_F3:
                return 0x04;
            case KeyEvent.VK_F4:
                return 0x0C;
            case KeyEvent.VK_F5:
                return 0x03;
            case KeyEvent.VK_F6:
                return 0x0B;
            case KeyEvent.VK_F7:
                return 0x83;
            case KeyEvent.VK_F8:
                return 0x0A;
            case KeyEvent.VK_F9:
                return 0x01;
            case KeyEvent.VK_F10:
                return 0x09;
            case KeyEvent.VK_F11:
                return 0x78;
            case KeyEvent.VK_F12:
                return 0x07;
            case KeyEvent.VK_PRINTSCREEN:
                return 0xE07C;
            case KeyEvent.VK_SCROLL_LOCK:
                return 0x7E;
            case KeyEvent.VK_PAUSE:
                return 0xE114;
            case KeyEvent.VK_BACK_QUOTE:
                return 0x0E;
            case KeyEvent.VK_1:
                return 0x16;
            case KeyEvent.VK_2:
                return 0x1E;
            case KeyEvent.VK_3:
                return 0x26;
            case KeyEvent.VK_4:
                return 0x25;
            case KeyEvent.VK_5:
                return 0x2E;
            case KeyEvent.VK_6:
                return 0x36;
            case KeyEvent.VK_7:
                return 0x3D;
            case KeyEvent.VK_8:
                return 0x3E;
            case KeyEvent.VK_9:
                return 0x46;
            case KeyEvent.VK_0:
                return 0x45;
            case KeyEvent.VK_MINUS:
                return 0x4E;
            case KeyEvent.VK_EQUALS:
                return 0x55;
            case KeyEvent.VK_BACK_SPACE:
                return 0x66;
            case KeyEvent.VK_TAB:
                return 0x0D;
            case KeyEvent.VK_Q:
                return 0x15;
            case KeyEvent.VK_W:
                return 0x1D;
            case KeyEvent.VK_E:
                return 0x24;
            case KeyEvent.VK_R:
                return 0x2D;
            case KeyEvent.VK_T:
                return 0x2C;
            case KeyEvent.VK_Y:
                return 0x35;
            case KeyEvent.VK_U:
                return 0x3C;
            case KeyEvent.VK_I:
                return 0x43;
            case KeyEvent.VK_O:
                return 0x44;
            case KeyEvent.VK_P:
                return 0x4D;
            case KeyEvent.VK_OPEN_BRACKET:
                return 0x54;
            case KeyEvent.VK_CLOSE_BRACKET:
                return 0x5B;
            case KeyEvent.VK_CAPS_LOCK:
                return 0x58;
            case KeyEvent.VK_A:
                return 0x1C;
            case KeyEvent.VK_S:
                return 0x1B;
            case KeyEvent.VK_D:
                return 0x23;
            case KeyEvent.VK_F:
                return 0x2B;
            case KeyEvent.VK_G:
                return 0x34;
            case KeyEvent.VK_H:
                return 0x33;
            case KeyEvent.VK_J:
                return 0x3B;
            case KeyEvent.VK_K:
                return 0x42;
            case KeyEvent.VK_L:
                return 0x4B;
            case KeyEvent.VK_SEMICOLON:
                return 0x4C;
            case KeyEvent.VK_QUOTE:
                return 0x52;
            case KeyEvent.VK_ENTER:
                return 0x5A;
            case KeyEvent.VK_SHIFT:
                return e.getKeyLocation() == KeyEvent.KEY_LOCATION_RIGHT ? 0x59 : 0x12;
            case KeyEvent.VK_BACK_SLASH:
                return 0x5D;
            case KeyEvent.VK_Z:
                return 0x1A;
            case KeyEvent.VK_X:
                return 0x22;
            case KeyEvent.VK_C:
                return 0x21;
            case KeyEvent.VK_V:
                return 0x2A;
            case KeyEvent.VK_B:
                return 0x32;
            case KeyEvent.VK_N:
                return 0x31;
            case KeyEvent.VK_M:
                return 0x3A;
            case KeyEvent.VK_COMMA:
                return 0x41;
            case KeyEvent.VK_PERIOD:
                return 0x49;
            case KeyEvent.VK_SLASH:
                return 0x4A;
            case KeyEvent.VK_CONTROL:
                return e.getKeyLocation() == KeyEvent.KEY_LOCATION_RIGHT ? 0xE014 : 0x14;
            case KeyEvent.VK_ALT:
                return e.getKeyLocation() == KeyEvent.KEY_LOCATION_RIGHT ? 0xE011 : 0x11;
            case KeyEvent.VK_SPACE:
                return 0x29;
            case 0x020D:
                return 0xE02F; // VK_CONTEXT Menu key
            case KeyEvent.VK_UP:
                return 0xE075;
            case KeyEvent.VK_DOWN:
                return 0xE072;
            case KeyEvent.VK_LEFT:
                return 0xE06B;
            case KeyEvent.VK_RIGHT:
                return 0xE074;
            case KeyEvent.VK_INSERT:
                return 0xE070;
            case KeyEvent.VK_HOME:
                return 0xE06C;
            case KeyEvent.VK_PAGE_UP:
                return 0xE07D;
            case KeyEvent.VK_DELETE:
                return 0xE071;
            case KeyEvent.VK_END:
                return 0xE069;
            case KeyEvent.VK_PAGE_DOWN:
                return 0xE07A;
            case KeyEvent.VK_NUM_LOCK:
                return 0x77;
            case KeyEvent.VK_DIVIDE:
                return 0xE04A;
            case KeyEvent.VK_MULTIPLY:
                return 0x7C;
            case KeyEvent.VK_SUBTRACT:
                return 0x7B;
            case KeyEvent.VK_ADD:
                return 0x79;
            case KeyEvent.VK_DECIMAL:
                return 0x71;
            case KeyEvent.VK_NUMPAD7:
                return 0x6C;
            case KeyEvent.VK_NUMPAD8:
                return 0x75;
            case KeyEvent.VK_NUMPAD9:
                return 0x7D;
            case KeyEvent.VK_NUMPAD4:
                return 0x6B;
            case KeyEvent.VK_NUMPAD5:
                return 0x73;
            case KeyEvent.VK_NUMPAD6:
                return 0x74;
            case KeyEvent.VK_NUMPAD1:
                return 0x69;
            case KeyEvent.VK_NUMPAD2:
                return 0x72;
            case KeyEvent.VK_NUMPAD3:
                return 0x7A;
            case KeyEvent.VK_NUMPAD0:
                return 0x70;
            default:
                return 0;
        }
    }
}
