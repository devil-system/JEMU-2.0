/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      CAS decoded-byte stream through the MC6850-compatible status/data ports.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nkc;

import java.io.ByteArrayOutputStream;
/** CAS decoded-byte stream through the MC6850-compatible status/data ports. */
final class NKCCassette {
    byte[] data;
    String name = "";
    int position, control;
    long receiveAt, transmitAt;
    boolean paused;
    final ByteArrayOutputStream recording = new ByteArrayOutputStream();
    final NKC machine;

    NKCCassette(NKC machine) {
        this.machine = machine;
    }

    int frameCycles() {
        int division = (control & 3) == 0 ? 1 : (control & 3) == 1 ? 16 : 64;
        return Math.max(1, (int) ((long) NKC.CLOCK_HZ * 11 * division / 76800));
    }

    boolean loaded() {
        return data != null;
    }

    int percent() {
        return data == null || data.length == 0 ? 0 : (int) ((long) position * 100 / data.length);
    }

    void insert(byte[] b, String name) {
        data = b;
        this.name = name;
        position = 0;
        paused = false;
        receiveAt = machine.ticks;
    }

    void reset() {
        control = 0;
        receiveAt = transmitAt = machine.ticks;
    }

    void rewind() {
        position = 0;
        receiveAt = machine.ticks;
    }

    void eject() {
        data = null;
        name = "";
        position = 0;
        paused = true;
    }

    int status() {
        int status = machine.ticks >= transmitAt ? 2 : 0;
        if (loaded() && !paused && position < data.length && machine.ticks >= receiveAt)
            status |= 1;
        return status;
    }

    int read() {
        if ((status() & 1) == 0) return 255;
        int b = data[position++] & 255;
        receiveAt = machine.ticks + frameCycles();
        return b;
    }

    void control(int value) {
        control = value;
        if ((value & 3) == 3) reset();
    }

    void write(int value) {
        recording.write(value & 255);
        transmitAt = machine.ticks + frameCycles();
    }
}
