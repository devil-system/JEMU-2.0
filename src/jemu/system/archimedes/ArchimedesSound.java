/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      VIDC logarithmic eight-channel sound and MEMC double-buffer handshakes.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.archimedes;

import java.util.Arrays;
import jemu.core.device.sound.SoundPlayer;

/** VIDC logarithmic eight-channel sound and MEMC double-buffer handshakes. */
final class ArchimedesSound implements jemu.core.device.VideoBusActivity.Source {
    private final transient jemu.core.device.VideoBusActivity boardMemory =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return boardMemory;
    }

    private byte boardReadArray(byte[] source, int address) {
        boardMemory.transfer(1);
        return source[address];
    }

    private final ArchimedesMemory memory;
    private final int[] pan = new int[8];
    private SoundPlayer player;
    private int period = 2,
            slotClock,
            channel,
            position,
            start,
            end,
            nextStart,
            nextEnd,
            hostClock,
            left,
            right;
    private boolean pending;
    private long sumLeft, sumRight, sampleClocks;
    long dmaBytes, bufferSwaps, samples;

    ArchimedesSound(ArchimedesMemory memory) {
        this.memory = memory;
        reset();
    }

    void setPlayer(SoundPlayer value) {
        player = value;
    }

    void reset() {
        Arrays.fill(pan, 0);
        period = 2;
        slotClock =
                channel =
                        position = start = end = nextStart = nextEnd = hostClock = left = right = 0;
        pending = false;
        sumLeft = sumRight = sampleClocks = dmaBytes = bufferSwaps = samples = 0;
    }

    void vidc(int value) {
        int reg = value >>> 24;
        if ((reg & 0xe0) == 0x60) pan[(((value >>> 26) - 1) & 7)] = value & 7;
        else if (reg == 0xc0) period = (value & 255) + 2;
    }

    void dma(int reg, int value) {
        switch (reg) {
            case 4:
                nextStart = value;
                pending = true;
                memory.ioc.soundBuffer(false);
                break;
            case 5:
                nextEnd = value + 16;
                break;
            case 6:
                swap();
                break;
            default:
                break;
        }
    }

    private void swap() {
        start = position = nextStart;
        end = Math.max(start + 16, nextEnd);
        pending = false;
        bufferSwaps++;
        memory.ioc.soundBuffer(true);
    }

    static int decode(int value) {
        int chord = (value >>> 5) & 7, point = (value >>> 1) & 15;
        int magnitude = (((1 << chord) - 1) * 16 + (point << chord)) * 32767 / 3952;
        return (value & 1) != 0 ? -magnitude : magnitude;
    }

    void tick() {
        if ((memory.control & 2048) != 0) {
            if (++slotClock >= period * 8) {
                slotClock = 0;
                if (position >= end) {
                    if (pending) swap();
                    else {
                        position = start;
                    }
                }
                int
                        sample =
                                decode(
                                        boardReadArray(
                                                        memory.ram,
                                                        position++ & (memory.ram.length - 1))
                                                & 255),
                        image = pan[channel];
                dmaBytes++;
                channel = (channel + 1) & 7;
                // One VIDC DAC time slot, rather than eight held DACs. In one-channel
                // mode RISC OS interleaves consecutive samples over all eight slots.
                left = image >= 1 && image <= 7 ? limit(sample * (7 - image) / 6) : 0;
                right = image >= 1 && image <= 7 ? limit(sample * (image - 1) / 6) : 0;
            }
        } else {
            slotClock = 0;
            left = right = 0;
        }
        sumLeft += left;
        sumRight += right;
        sampleClocks++;
        hostClock += 44100;
        if (hostClock >= 8000000) {
            hostClock -= 8000000;
            int l = (int) (sumLeft / sampleClocks), r = (int) (sumRight / sampleClocks);
            if (player != null) player.writeStereo16(l, r);
            samples++;
            sumLeft = sumRight = sampleClocks = 0;
        }
    }

    private static int limit(int value) {
        int magnitude = Math.abs(value);
        if (magnitude > 24576) {
            int excess = magnitude - 24576;
            magnitude = 24576 + (int) (8191L * excess / (8191 + excess));
        }
        return value < 0 ? -magnitude : magnitude;
    }
}
