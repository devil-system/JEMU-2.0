/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MSX2 Real-Time Clock (RP5C01) Matching fMSX RTCIn/RTCOut implementation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

import java.util.Calendar;

/**
 * MSX2 Real-Time Clock (RP5C01)
 *
 * <p>Matching fMSX RTCIn/RTCOut implementation.
 *
 * <p>Ports: 0xB4: Register select (write) 0xB5: Data read/write
 *
 * <p>Registers 0-12: Time data (mode 0) or CMOS RAM (modes 1-3) Register 13: Mode register
 *
 * @author JEMU Team
 */
public class MSX2RTC {

    // RTC data: 4 banks x 13 registers
    protected int[][] rtcData = new int[4][13];

    // Current register and mode
    protected int rtcReg = 0;
    protected int rtcMode = 0;

    // CMOS default values (from fMSX)
    protected static final int[][] RTC_INIT = {
        {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0},
        {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0},
        {0, 0, 0, 0, 40, 80, 15, 4, 4, 0, 0, 0, 0},
        {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}
    };

    public MSX2RTC() {
        reset();
    }

    public void reset() {
        rtcReg = 0;
        rtcMode = 0;
        for (int i = 0; i < 4; i++) {
            System.arraycopy(RTC_INIT[i], 0, rtcData[i], 0, 13);
        }
    }

    /** Select RTC register (port B4h write) */
    public void selectRegister(int reg) {
        rtcReg = reg & 0x0F;
    }

    /** Read RTC register (port B5h read) Matching fMSX RTCIn() */
    public int readRegister() {
        int r = rtcReg & 0x0F;

        // Register 13 returns mode
        if (r >= 13) {
            return (r == 13) ? (rtcMode | 0xF0) : 0xFF;
        }

        int bank = rtcMode & 0x03;

        if (bank != 0) {
            // CMOS RAM banks 1-3
            return rtcData[bank][r] | 0xF0;
        }

        // Bank 0: Real-time clock
        Calendar cal = Calendar.getInstance();
        int result;

        switch (r) {
            case 0:
                result = cal.get(Calendar.SECOND) % 10;
                break;
            case 1:
                result = cal.get(Calendar.SECOND) / 10;
                break;
            case 2:
                result = cal.get(Calendar.MINUTE) % 10;
                break;
            case 3:
                result = cal.get(Calendar.MINUTE) / 10;
                break;
            case 4:
                result = cal.get(Calendar.HOUR_OF_DAY) % 10;
                break;
            case 5:
                result = cal.get(Calendar.HOUR_OF_DAY) / 10;
                break;
            case 6:
                result = cal.get(Calendar.DAY_OF_WEEK) - 1;
                break; // 0=Sun
            case 7:
                result = cal.get(Calendar.DAY_OF_MONTH) % 10;
                break;
            case 8:
                result = cal.get(Calendar.DAY_OF_MONTH) / 10;
                break;
            case 9:
                result = (cal.get(Calendar.MONTH) + 1) % 10;
                break;
            case 10:
                result = (cal.get(Calendar.MONTH) + 1) / 10;
                break;
            case 11:
                result = (cal.get(Calendar.YEAR) - 1980) % 10;
                break;
            case 12:
                result = ((cal.get(Calendar.YEAR) - 1980) / 10) % 10;
                break;
            default:
                result = 0x0F;
        }

        // Upper 4 bits always high
        return result | 0xF0;
    }

    /** Write RTC register (port B5h write) */
    public void writeRegister(int value) {
        if (rtcReg < 13) {
            int bank = rtcMode & 0x03;
            rtcData[bank][rtcReg] = value & 0x0F;
        } else if (rtcReg == 13) {
            rtcMode = value & 0x0F;
        }
    }
}
