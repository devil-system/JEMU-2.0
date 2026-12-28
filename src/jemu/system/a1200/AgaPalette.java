/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      AGA 24-bit colour palette model (pure, headless-testable).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a1200;

import java.util.Arrays;

/**
 * AGA 24-bit colour palette model (pure, headless-testable).
 *
 * <p>The AGA chipset (A1200/A4000) exposes 256 colour registers, each holding a 24-bit RGB value (8
 * bits per gun). They are all reached through the same 32 word registers the OCS used ({@code
 * COLOR00..COLOR31} at {@code $DFF180}), plus two selectors held in {@code BPLCON3}:
 *
 * <ul>
 *   <li><b>BANK0..BANK2</b> ({@code BPLCON3} bits 15..13): chooses which of the 8 pages of 32
 *       colours a colour-register write lands in, giving the full 0..255 index.
 *   <li><b>LOCT</b> ({@code BPLCON3} bit 9): each 16-bit colour-register value still carries one
 *       4-bit nibble per gun. With LOCT clear the high nibble of each gun is written and the low
 *       nibble is auto-filled as a copy of it (so a plain OCS-style write reproduces the old 12-bit
 *       colour exactly); with LOCT set only the low nibbles are written.
 * </ul>
 *
 * Instances are immutable state machines: call {@link #setBplcon3(int)} when {@code BPLCON3}
 * changes and {@link #writeColor(int,int)} for each {@code COLORxx} write. {@link #rgb(int)} yields
 * the current 24-bit colour for a palette index.
 */
public final class AgaPalette {

    public static final int SIZE = 256;

    private final int[] rgb = new int[SIZE];
    private int bank; // BPLCON3 bits 15..13
    private boolean loct; // BPLCON3 bit 9

    public AgaPalette() {}

    public void reset() {
        Arrays.fill(rgb, 0xFF000000);
        bank = 0;
        loct = false;
    }

    /** Feed a BPLCON3 write; extracts BANK (bits 15..13) and LOCT (bit 9). */
    public void setBplcon3(int value) {
        value &= 0xFFFF;
        bank = (value >>> 13) & 7;
        loct = (value & 0x0200) != 0;
    }

    /**
     * Apply a 16-bit value written to a colour register.
     *
     * @param reg the OCS register index 0..31 (from {@code (addr-0x180)/2})
     * @param val the 16-bit value ({@code 0x0RGB}, one 4-bit nibble per gun)
     */
    public void writeColor(int reg, int val) {
        int index = (bank << 5) | (reg & 31);
        int rh = (val >>> 8) & 0x0F;
        int gh = (val >>> 4) & 0x0F;
        int bh = (val) & 0x0F;
        if (loct) {
            // Only the low nibble of each 8-bit gun is replaced.
            int cur = rgb[index];
            rgb[index] =
                    (cur & 0xFFF0F0F0) // keep high nibbles (incl. alpha)
                            | (rh << 16)
                            | (gh << 8)
                            | bh;
        } else {
            // High nibble is written; the low nibble auto-fills as a copy so a
            // single OCS-style write still yields the old 12-bit colour.
            rgb[index] =
                    0xFF000000
                            | (rh << 20)
                            | (rh << 16)
                            | (gh << 12)
                            | (gh << 8)
                            | (bh << 4)
                            | (bh);
        }
    }

    /** Full 32-bit ARGB (alpha ff) value currently held for {@code index}. */
    public int rgb(int index) {
        return rgb[index & (SIZE - 1)];
    }

    /** Red, green, blue bytes for {@code index}. */
    public int red(int index) {
        return (rgb[index & (SIZE - 1)] >>> 16) & 0xFF;
    }

    public int green(int index) {
        return (rgb[index & (SIZE - 1)] >>> 8) & 0xFF;
    }

    public int blue(int index) {
        return rgb[index & (SIZE - 1)] & 0xFF;
    }

    public int getBank() {
        return bank;
    }

    public boolean isLoct() {
        return loct;
    }
}
