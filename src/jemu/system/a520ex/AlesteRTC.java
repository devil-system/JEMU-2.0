/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MC146818 compatible RTC for Aleste 520EX.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// a520ex/AlesteRTC.java
package jemu.system.a520ex;

import java.util.Calendar;

/**
 * MC146818 compatible RTC for Aleste 520EX. Provides real-time clock and 50 bytes of battery-backed
 * RAM.
 */
public class AlesteRTC {

    private int selectedRegister = 0;
    private int[] nvram = new int[64];

    public void reset() {
        for (int i = 0; i < 64; i++) {
            nvram[i] = 0xFF;
        }
        nvram[13] = 0;
    }

    /** Address Strobe - select register */
    public void setAddress(int value) {
        selectedRegister = value & 0x3F;
    }

    /** Read selected register */
    public int read() {
        Calendar cal = Calendar.getInstance();
        int data;

        switch (selectedRegister) {
            case 0: // Seconds
                data = cal.get(Calendar.SECOND);
                break;
            case 1: // Seconds alarm
                data = 0;
                break;
            case 2: // Minutes
                data = cal.get(Calendar.MINUTE);
                break;
            case 3: // Minutes alarm
                data = 0;
                break;
            case 4: // Hours
                data = cal.get(Calendar.HOUR_OF_DAY);
                break;
            case 5: // Hours alarm
                data = 0;
                break;
            case 6: // Day of week
                data = cal.get(Calendar.DAY_OF_WEEK) - 1; // 0-based
                break;
            case 7: // Day of month
                data = cal.get(Calendar.DAY_OF_MONTH);
                break;
            case 8: // Month
                data = cal.get(Calendar.MONTH) + 1;
                break;
            case 9: // Year (since 1980 for Aleste)
                data = cal.get(Calendar.YEAR) - 1980;
                break;
            case 10: // Register A
                data = 1;
                break;
            case 11: // Register B
                data = 7;
                break;
            case 12: // Register C
                data = 0x10;
                break;
            case 13: // Register D (valid RAM flag)
                data = nvram[13];
                nvram[13] = 0x80; // Set valid RAM bit after first read
                break;
            default: // NVRAM (14-63)
                data = nvram[selectedRegister];
                break;
        }
        return data & 0xFF;
    }

    /** Write to selected register */
    public void write(int value) {
        value &= 0xFF;
        switch (selectedRegister) {
            case 0:
            case 1:
            case 2:
            case 3:
            case 4:
            case 5:
            case 6:
            case 7:
            case 8:
            case 9:
            case 10:
            case 11:
            case 12:
            case 13:
                // Time/date registers and control - read-only in this emulation
                break;
            default: // NVRAM (14-63)
                nvram[selectedRegister] = value;
                break;
        }
    }
}
