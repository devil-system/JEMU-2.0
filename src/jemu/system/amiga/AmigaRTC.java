/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Amiga Real-Time Clock – OKI MSM6242RS.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.util.Calendar;

/**
 * Amiga Real-Time Clock – OKI MSM6242RS.
 *
 * <p>Fellow-kompatible Implementierung.
 *
 * <p>Register-Layout (16 x 4 Bit): 0 Sekunden Einer 1 Sekunden Zehner 2 Minuten Einer 3 Minuten
 * Zehner 4 Stunden Einer 5 Stunden Zehner 6 Tag Einer 7 Tag Zehner 8 Monat Einer 9 Monat Zehner 10
 * Jahr Einer (tm_year % 10, also year-1900 basiert) 11 Jahr Zehner (tm_year / 10, kann > 9 sein!)
 * 12 Wochentag (0-6) 13 Control D (HOLD, BUSY, IRQ, 30s-Adj) 14 Control E (T1, T0, ITRPT, MASK) 15
 * Control F (TEST, 24/12, STOP, REST)
 *
 * <p>Adressdekodierung: reg = (address >> 2) & 0xF Datenzugriff: nur ungerade Bytes, Bits D0-D3
 *
 * <p>Jahr-Konvention (Fellow-kompatibel): Die RTC speichert tm_year (= Kalenderjahr - 1900). Fuer
 * 2025: tm_year = 125, ones = 5, tens = 12. Das AmigaOS (battclock.resource + battmem.resource)
 * kennt diese Konvention und rechnet korrekt um.
 */
public final class AmigaRTC {

    public static final int BASE_ADDRESS = 0xDC0000;

    private final boolean present;

    // --- Kontrollflags ---
    private boolean hold;
    private boolean stop;
    private boolean mode24h = true;
    private boolean testMode;

    // --- Control Register E (gespeichert als Nibble) ---
    private int regE;

    // --- Zeitbasis ---
    /** RTC-interne Zeit als Unix-Epoch-Millis. */
    private long rtcTimeMillis;

    /** Host-System-Zeit (millis) zum Zeitpunkt des letzten Setzens. */
    private long hostMillisAtSet;

    /** Eingefrorene Zeit bei HOLD=1. */
    private Calendar heldTime;

    /** Wochentag-Offset (Fellow-kompatibel). */
    private int weekdayModifier;

    // ---------------------------------------------------------------
    //  Konstruktor
    // ---------------------------------------------------------------

    public AmigaRTC(boolean present) {
        this.present = present;
        long now = System.currentTimeMillis();
        rtcTimeMillis = now;
        hostMillisAtSet = now;
        weekdayModifier = 0;
        regE = 0;
    }

    public AmigaRTC() {
        this(true);
    }

    // ---------------------------------------------------------------
    //  Adressdekodierung
    // ---------------------------------------------------------------

    public static boolean isRtcAddress(int addr) {
        return (addr & 0xFF0000) == 0xDC0000;
    }

    public boolean isPresent() {
        return present;
    }

    /** Fellow-kompatibel: reg = (address >> 2) & 0xF */
    private static int getRegisterNumber(int address) {
        return (address >>> 2) & 0x0F;
    }

    // ---------------------------------------------------------------
    //  Zeitzugriff
    // ---------------------------------------------------------------

    /**
     * Gibt die aktuelle oder eingefrorene RTC-Zeit zurueck. Exakt wie Fellow:
     * GetCurrentOrHeldTime()
     */
    private Calendar getCurrentOrHeldTime() {
        if (hold && heldTime != null) {
            return (Calendar) heldTime.clone();
        }

        long delta = stop ? 0 : (System.currentTimeMillis() - hostMillisAtSet);
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(rtcTimeMillis + delta);
        return cal;
    }

    /** Setzt die RTC-Zeit. Exakt wie Fellow: SetCurrentTime() */
    private void setCurrentTime(Calendar cal) {
        rtcTimeMillis = cal.getTimeInMillis();
        hostMillisAtSet = System.currentTimeMillis();
        if (hold) {
            heldTime = (Calendar) cal.clone();
        }
    }

    // ---------------------------------------------------------------
    //  Byte/Word Zugriffe
    // ---------------------------------------------------------------

    public int readByte(int address) {
        if (!present) return 0xFF;

        int reg = getRegisterNumber(address);
        int value = readRegister(reg) & 0x0F;

        // Fellow: gerade Adresse = oberes Byte (0), ungerade = Nibble
        return (address & 1) != 0 ? value : 0x00;
    }

    public void writeByte(int address, int value) {
        if (!present) return;
        if ((address & 1) == 0) return; // nur ungerade Adressen

        int reg = getRegisterNumber(address);
        writeRegister(reg, value & 0x0F);
    }

    public int readWord(int address) {
        int hi = readByte(address) & 0xFF;
        int lo = readByte(address + 1) & 0xFF;
        return (hi << 8) | lo;
    }

    public void writeWord(int address, int value) {
        writeByte(address, (value >>> 8) & 0xFF);
        writeByte(address + 1, value & 0xFF);
    }

    // ---------------------------------------------------------------
    //  Register lesen
    //
    //  Fellow-kompatibel:
    //    - Jahr: tm_year basiert (year - 1900)
    //    - Wochentag: tm_wday + modifier
    // ---------------------------------------------------------------

    private int readRegister(int reg) {
        Calendar cal = getCurrentOrHeldTime();

        int sec = cal.get(Calendar.SECOND);
        int min = cal.get(Calendar.MINUTE);
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        int day = cal.get(Calendar.DAY_OF_MONTH);
        int month = cal.get(Calendar.MONTH) + 1; // Calendar.MONTH ist 0-basiert

        // Fellow-kompatibel: tm_year = year - 1900
        int tmYear = cal.get(Calendar.YEAR) - 1900;

        // Fellow-kompatibel: tm_wday (0=Sonntag)
        int tmWday = cal.get(Calendar.DAY_OF_WEEK) - 1; // Java: 1=Sonntag -> 0=Sonntag

        switch (reg & 0x0F) {
            case 0:
                return sec % 10; // S1
            case 1:
                return (sec / 10) % 10; // S10
            case 2:
                return min % 10; // MI1
            case 3:
                return (min / 10) % 10; // MI10
            case 4:
                return hour % 10; // H1
            case 5:
                return (hour / 10) % 10; // H10
            case 6:
                return day % 10; // D1
            case 7:
                return (day / 10) % 10; // D10
            case 8:
                return month % 10; // MO1
            case 9:
                return (month / 10) % 10; // MO10
            case 10:
                return tmYear % 10; // Y1 (Fellow: tm_year % 10)
            case 11:
                return tmYear / 10; // Y10 (Fellow: tm_year / 10, kann >9 sein!)
            case 12:
                return ((tmWday + weekdayModifier) % 7) & 0x0F; // Wochentag
            case 13:
                return getControlD();
            case 14:
                return regE & 0x0F;
            case 15:
                return getControlF();
            default:
                return 0;
        }
    }

    // ---------------------------------------------------------------
    //  Register schreiben
    // ---------------------------------------------------------------

    private void writeRegister(int reg, int data) {
        data &= 0x0F;

        switch (reg & 0x0F) {
            case 0:
                replaceDigit1(Calendar.SECOND, data);
                break;
            case 1:
                replaceDigit10(Calendar.SECOND, data);
                break;
            case 2:
                replaceDigit1(Calendar.MINUTE, data);
                break;
            case 3:
                replaceDigit10(Calendar.MINUTE, data);
                break;
            case 4:
                replaceDigit1(Calendar.HOUR_OF_DAY, data);
                break;
            case 5:
                replaceDigit10(Calendar.HOUR_OF_DAY, data);
                break;
            case 6:
                replaceDigit1(Calendar.DAY_OF_MONTH, data);
                break;
            case 7:
                replaceDigit10(Calendar.DAY_OF_MONTH, data);
                break;
            case 8:
                setMonthDigit1(data);
                break;
            case 9:
                setMonthDigit10(data);
                break;
            case 10:
                setYearDigit1(data);
                break;
            case 11:
                setYearDigit10(data);
                break;
            case 12:
                setWeekday(data);
                break;
            case 13:
                setControlD(data);
                break;
            case 14:
                regE = data & 0x0F;
                break;
            case 15:
                setControlF(data);
                break;
        }
    }

    // ---------------------------------------------------------------
    //  Digit-Ersetzung (Fellow-kompatibel)
    // ---------------------------------------------------------------

    /** Ersetzt die Einerstelle eines Calendar-Feldes. Fellow: ReplaceFirstDigit */
    private void replaceDigit1(int field, int newDigit) {
        Calendar cal = getCurrentOrHeldTime();
        int v = cal.get(field);
        v = v - (v % 10) + (newDigit % 10);
        cal.set(field, v);
        setCurrentTime(cal);
    }

    /** Ersetzt die Zehnerstelle eines Calendar-Feldes. Fellow: ReplaceSecondDigit */
    private void replaceDigit10(int field, int newDigit) {
        Calendar cal = getCurrentOrHeldTime();
        int v = cal.get(field);
        v = (v % 10) + ((newDigit % 10) * 10);
        cal.set(field, v);
        setCurrentTime(cal);
    }

    /** Monat Einerstelle. Fellow: SetMonthRegister — beachtet +1/-1 Offset */
    private void setMonthDigit1(int digit) {
        Calendar cal = getCurrentOrHeldTime();
        int m = cal.get(Calendar.MONTH) + 1; // 1-basiert
        m = m - (m % 10) + (digit % 10);
        if (m < 1) m = 1;
        if (m > 12) m = 12;
        cal.set(Calendar.MONTH, m - 1);
        setCurrentTime(cal);
    }

    /** Monat Zehnerstelle. Fellow: SetTenMonthRegister */
    private void setMonthDigit10(int digit) {
        Calendar cal = getCurrentOrHeldTime();
        int m = cal.get(Calendar.MONTH) + 1;
        m = (m % 10) + ((digit % 10) * 10);
        if (m < 1) m = 1;
        if (m > 12) m = 12;
        cal.set(Calendar.MONTH, m - 1);
        setCurrentTime(cal);
    }

    /**
     * Jahr Einerstelle. Fellow-kompatibel: arbeitet auf tm_year (year - 1900). Fellow:
     * SetYearRegister ? SetFirstDigit auf tm_year
     */
    private void setYearDigit1(int digit) {
        Calendar cal = getCurrentOrHeldTime();
        int tmYear = cal.get(Calendar.YEAR) - 1900;
        tmYear = tmYear - (tmYear % 10) + (digit % 10);
        if (tmYear < 70) tmYear += 100; // Fellow: mktime braucht >= 70
        cal.set(Calendar.YEAR, tmYear + 1900);
        setCurrentTime(cal);
    }

    /**
     * Jahr Zehnerstelle. Fellow-kompatibel: ReplaceSecondDigitAllowBCDOverflow Fellow: tm_year =
     * (tm_year % 10) + (data & 0xF) * 10 if (tm_year < 70) tm_year += 100
     */
    private void setYearDigit10(int digit) {
        Calendar cal = getCurrentOrHeldTime();
        int tmYear = cal.get(Calendar.YEAR) - 1900;
        // Fellow: ReplaceSecondDigitAllowBCDOverflow
        // value = (value % 10) + (new_digit & 0xf) * 10
        tmYear = (tmYear % 10) + ((digit & 0x0F) * 10);
        if (tmYear < 70) tmYear += 100;
        cal.set(Calendar.YEAR, tmYear + 1900);
        setCurrentTime(cal);
    }

    /** Wochentag setzen. Fellow: weekdayModifier = (data % 10) - tm_wday */
    private void setWeekday(int data) {
        Calendar cal = getCurrentOrHeldTime();
        int tmWday = cal.get(Calendar.DAY_OF_WEEK) - 1;
        weekdayModifier = (data % 10) - tmWday;
        if (weekdayModifier < 0) weekdayModifier += 7;
    }

    // ---------------------------------------------------------------
    //  Control Register D
    //  Fellow: Bit3=30secAdj, Bit2=IRQ, Bit1=BUSY, Bit0=HOLD
    // ---------------------------------------------------------------

    private int getControlD() {
        return (hold ? 1 : 0);
        // IRQ=0, BUSY=0, 30secAdj=0 (read)
    }

    private void setControlD(int data) {
        boolean newHold = (data & 0x01) != 0;

        if (newHold && !hold) {
            // HOLD aktiviert: Zeit einfrieren
            heldTime = getCurrentOrHeldTime();
        } else if (!newHold && hold) {
            // HOLD deaktiviert: gehaltene Zeit uebernehmen
            if (heldTime != null) {
                setCurrentTime(heldTime);
                heldTime = null;
            }
        }
        hold = newHold;
    }

    // ---------------------------------------------------------------
    //  Control Register F
    //  Fellow: Bit3=TEST, Bit2=24/12, Bit1=STOP, Bit0=REST
    // ---------------------------------------------------------------

    private int getControlF() {
        return (testMode ? 0x08 : 0) | (mode24h ? 0x04 : 0) | (stop ? 0x02 : 0);
    }

    private void setControlF(int data) {
        testMode = (data & 0x08) != 0;
        mode24h = (data & 0x04) != 0;
        stop = (data & 0x02) != 0;
        // REST (Bit 0): self-clearing, reset sub-second counter
        if ((data & 0x01) != 0) {
            hostMillisAtSet = System.currentTimeMillis();
        }
    }

    // ---------------------------------------------------------------
    //  Reset / Tick
    // ---------------------------------------------------------------

    public void reset() {
        hold = false;
        stop = false;
        mode24h = true;
        testMode = false;
        regE = 0;
        heldTime = null;
        // Battery-backed: rtcTimeMillis NICHT zuruecksetzen!
        hostMillisAtSet = System.currentTimeMillis();
    }

    public void tick(long cycles) {
        // nicht noetig, benutzt Host-System-Zeit
    }

    // ---------------------------------------------------------------
    //  Debug
    // ---------------------------------------------------------------

    public String debugState() {
        if (!present) return "RTC: not present";
        Calendar cal = getCurrentOrHeldTime();
        int tmYear = cal.get(Calendar.YEAR) - 1900;
        return String.format(
                "RTC: %04d-%02d-%02d %02d:%02d:%02d "
                        + "(tmYear=%d y1=%d y10=%d) "
                        + "hold=%b stop=%b 24h=%b wdayMod=%d",
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.DAY_OF_MONTH),
                cal.get(Calendar.HOUR_OF_DAY),
                cal.get(Calendar.MINUTE),
                cal.get(Calendar.SECOND),
                tmYear,
                tmYear % 10,
                tmYear / 10,
                hold,
                stop,
                mode24h,
                weekdayModifier);
    }
}
