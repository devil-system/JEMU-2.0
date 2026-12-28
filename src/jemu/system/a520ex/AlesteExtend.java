/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Aleste 520EX Extend Register (write-only at port 0xFABF).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// a520ex/AlesteExtend.java
package jemu.system.a520ex;

/**
 * Aleste 520EX Extend Register (write-only at port 0xFABF).
 *
 * <p>Bit 0: HIGHTY - High-Y (vertical extension) Bit 1: HIGHTX - High-X (640 horizontal resolution)
 * Bit 2: MAPMOD - Memory Mapping Mode (flat mapper) Bit 3: BLACKS - Black Screen Bit 4: CS53 - 8253
 * Timer chip select Bit 5: CSAY - RTC Access Enable (via PPI 8255) Bit 6: SPARE1 Bit 7: SPARE2
 */
public class AlesteExtend {

    private int value = 0;

    public void reset() {
        value = 0;
    }

    public void setValue(int v) {
        value = v & 0xFF;
    }

    public int getValue() {
        return value;
    }

    public boolean isHighTY() {
        return (value & 0x01) != 0;
    }

    public boolean isHighTX() {
        return (value & 0x02) != 0;
    }

    public boolean isMapMod() {
        return (value & 0x04) != 0;
    }

    public boolean isBlacks() {
        return (value & 0x08) != 0;
    }

    public boolean isCS53() {
        return (value & 0x10) != 0;
    }

    public boolean isCSAY() {
        return (value & 0x20) != 0;
    }
}
