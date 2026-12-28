/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the RIOT hardware component for Atari 2600.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.atari2600;

/**
 * RIOT - RAM, I/O, Timer (MOS 6532)
 *
 * <p>Timer behavior (matching Stella/MAME): - Writing TIMxxT sets the timer value and interval -
 * Timer counts down: the interval counter counts from interval to 0, then decrements INTIM and
 * reloads - The FIRST interval after a write is (interval + 1) clocks long, because the counter
 * starts at the interval value and must count down to 0 inclusive - On underflow (INTIM goes from
 * $00 to $FF), timer enters "rundown" mode: counts at 1-clock rate, wraps at $FF → $00 → ...
 * continuously - Reading INTIM: returns current timer value. If in rundown mode, leaves rundown,
 * restarts interval counting from current value. Clears bit 6 of INSTAT. - Reading INSTAT: returns
 * status bits, clears bit 6
 *
 * <p>INSTAT bits: Bit 7: Timer underflow occurred (cleared only by timer write) Bit 6: Timer
 * underflow since last INTIM/INSTAT read (cleared on read)
 *
 * @author Markus
 */
public class RIOT implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    // === 128 bytes RAM ===
    protected int[] ram = new int[128];

    // === I/O PORTS ===
    protected int swcha = 0xFF;
    protected int swacnt = 0x00;
    protected int swchb = 0x0B;
    protected int swbcnt = 0x00;

    // === TIMER ===
    protected int timerValue = 0; // The INTIM value (0-255)
    protected int timerInterval = 1024; // Current interval (1, 8, 64, or 1024)
    protected int timerCounter = 0; // Counts down within current interval
    protected int instat = 0; // Timer interrupt status
    protected boolean timerRunningDown = false;
    protected boolean timerJustWritten = false; // First tick after write flag

    // === PA7 edge detect ===
    protected boolean pa7EdgePositive = false; // true = positive edge, false = negative
    protected boolean pa7LastBit = true; // Previous state of PA7
    protected boolean pa7EdgeDetected = false;

    // === KEYBOARD REFERENCE ===
    protected Atari2600Keyboard keyboard;

    public RIOT() {
        reset();
    }

    public void reset() {
        for (int i = 0; i < 128; i++) {
            ram[i] = 0;
        }
        swcha = 0xFF;
        swacnt = 0x00;
        swchb = 0x0B;
        swbcnt = 0x00;
        timerValue = 0;
        timerInterval = 1024;
        timerCounter = 1024;
        instat = 0;
        timerRunningDown = false;
        timerJustWritten = false;
        pa7EdgePositive = false;
        pa7LastBit = true;
        pa7EdgeDetected = false;
    }

    public void setKeyboard(Atari2600Keyboard keyboard) {
        this.keyboard = keyboard;
    }

    // === RAM ACCESS ===
    public int readRAM(int address) {
        return ram[address & 0x7F] & 0xFF;
    }

    public void writeRAM(int address, int value) {
        ram[address & 0x7F] = value & 0xFF;
    }

    // === REGISTER ACCESS ===
    /**
     * Read RIOT register.
     *
     * <p>Address decoding (active bits within $0280-$029F range): A2 = 0: I/O registers (SWCHA,
     * SWACNT, SWCHB, SWBCNT) A2 = 1: Timer registers A0 = 0: INTIM ($0284) A0 = 1: INSTAT ($0285)
     *
     * <p>Mirrors: A3 is ignored for reads, A4 is ignored for reads.
     */
    public int readRegister(int address) {
        boardRegisters.transfer(1);
        // Timer area: bit 2 set
        if ((address & 0x04) != 0) {
            if ((address & 0x01) == 0) {
                // INTIM ($0284): read timer value
                int result = timerValue & 0xFF;

                // Clear bit 6 (timer underflow since last read)
                instat &= ~0x40;

                // If in rundown mode, exit rundown and restart interval counting
                if (timerRunningDown) {
                    timerRunningDown = false;
                    timerCounter = timerInterval;
                }

                return result;
            } else {
                // INSTAT ($0285): read timer status
                int result = instat & 0xC0;

                // Also include PA7 edge detect in bit 6 if applicable
                // (bit 7 = timer underflow, bit 6 = timer underflow since last read)
                // Clear bit 6 on read
                instat &= ~0x40;

                return result;
            }
        }

        // I/O registers: bit 2 clear
        switch (address & 0x03) {
            case 0x00:
                return readSWCHA();
            case 0x01:
                return swacnt;
            case 0x02:
                return readSWCHB();
            case 0x03:
                return swbcnt;
        }

        return 0;
    }

    /**
     * Write RIOT register.
     *
     * <p>Address decoding: A4 = 1, A2 = 1: Timer write ($0294-$0297, $029C-$029F) A4 = 1, A2 = 0:
     * Edge detect control ($0290-$0293, $0298-$029B) A4 = 0: I/O register writes ($0280-$0283)
     */
    public void writeRegister(int address, int value) {
        boardRegisters.transfer(-1);
        // Timer writes: A4 set AND A2 set
        if ((address & 0x14) == 0x14) {
            writeTimer(address, value);
            return;
        }

        // Edge detect control: A4 set, A2 clear
        if ((address & 0x14) == 0x10) {
            // A0 selects edge direction: 0 = negative, 1 = positive
            pa7EdgePositive = (address & 0x01) != 0;
            return;
        }

        // I/O register writes (A4=0)
        switch (address & 0x03) {
            case 0x00:
                swcha = value & 0xFF;
                break;
            case 0x01:
                swacnt = value & 0xFF;
                break;
            case 0x02:
                swchb = value & 0xFF;
                break;
            case 0x03:
                swbcnt = value & 0xFF;
                break;
        }
    }

    /**
     * Write to timer registers. A1:A0 selects the interval: 00 = TIM1T (÷1) 01 = TIM8T (÷8) 10 =
     * TIM64T (÷64) 11 = T1024T (÷1024)
     */
    protected void writeTimer(int address, int value) {
        timerValue = value & 0xFF;
        timerRunningDown = false;
        timerJustWritten = true;

        // Clear underflow flags
        instat &= ~0xC0;

        switch (address & 0x03) {
            case 0:
                timerInterval = 1;
                break;
            case 1:
                timerInterval = 8;
                break;
            case 2:
                timerInterval = 64;
                break;
            case 3:
                timerInterval = 1024;
                break;
        }

        // Load counter: first interval is (interval) clocks
        // The first decrement happens after (interval) cycles
        timerCounter = timerInterval;
    }

    // === JOYSTICK PORT (SWCHA) ===
    protected int readSWCHA() {
        int value = 0xFF;

        if (keyboard != null) {
            if (keyboard.isJoystickRight(0)) value &= ~0x80;
            if (keyboard.isJoystickLeft(0)) value &= ~0x40;
            if (keyboard.isJoystickDown(0)) value &= ~0x20;
            if (keyboard.isJoystickUp(0)) value &= ~0x10;

            if (keyboard.isJoystickRight(1)) value &= ~0x08;
            if (keyboard.isJoystickLeft(1)) value &= ~0x04;
            if (keyboard.isJoystickDown(1)) value &= ~0x02;
            if (keyboard.isJoystickUp(1)) value &= ~0x01;
        }

        return (value & ~swacnt) | (swcha & swacnt);
    }

    // === CONSOLE SWITCHES (SWCHB) ===
    protected int readSWCHB() {
        int value = 0x34; // bits 5,4,2 always high

        if (keyboard != null) {
            if (!keyboard.isDifficultyA(0)) value |= 0x40;
            if (!keyboard.isDifficultyA(1)) value |= 0x80;
            if (keyboard.isColorMode()) value |= 0x08;
            if (!keyboard.isSelect()) value |= 0x02;
            if (!keyboard.isConsoleReset()) value |= 0x01;
        } else {
            value |= 0xCB;
        }

        return (value & ~swbcnt) | (swchb & swbcnt);
    }

    // === TIMER CYCLE ===
    /**
     * Called once per CPU cycle (once per 3 TIA clocks).
     *
     * <p>Stella-accurate timer behavior:
     *
     * <p>Normal mode: timerCounter counts down from timerInterval to 0. When timerCounter reaches
     * 0: - Decrement timerValue - If timerValue wraps below 0 (underflow from $00 to $FF): - Set
     * INSTAT bits 7 and 6 - Enter rundown mode - Reload timerCounter = timerInterval
     *
     * <p>Rundown mode (after underflow): timerValue decrements every CPU cycle (interval = 1) Wraps
     * from $00 → $FF continuously Continues until game reads INTIM or writes new timer
     *
     * <p>Special case: first tick after timer write The first interval period starts immediately.
     * Some references say the first period is (interval+1), but Stella treats the first tick the
     * same as any other. The key is that the write loads timerCounter = timerInterval, so the first
     * decrement happens on the next cycle, making the first period exactly timerInterval cycles.
     */
    public void cycle() {
        // PA7 edge detection
        updatePA7Edge();

        if (timerRunningDown) {
            // Rundown mode: decrement every cycle, wrap at 8 bits
            timerValue = (timerValue - 1) & 0xFF;
            return;
        }

        timerCounter--;
        if (timerCounter <= 0) {
            // End of interval: decrement timer value
            timerValue = (timerValue - 1) & 0xFF;

            if (timerValue == 0xFF) {
                // Underflow: value went from $00 to $FF
                instat |= 0xC0; // Set bits 7 and 6
                timerRunningDown = true;
                // In rundown mode, timerValue is already $FF
                // and will decrement by 1 each cycle from here
            } else {
                // Normal: reload interval counter
                timerCounter = timerInterval;
            }
        }
    }

    /**
     * Update PA7 edge detection. On the real 6532, PA7 (SWCHA bit 7) is monitored for edges. This
     * is rarely used in games but included for completeness.
     */
    protected void updatePA7Edge() {
        boolean currentBit = (readSWCHA() & 0x80) != 0;
        if (pa7EdgePositive) {
            if (!pa7LastBit && currentBit) {
                pa7EdgeDetected = true;
            }
        } else {
            if (pa7LastBit && !currentBit) {
                pa7EdgeDetected = true;
            }
        }
        pa7LastBit = currentBit;
    }

    public void debugStatus() {
        System.out.println("=== RIOT Status ===");
        System.out.println(
                "Timer: $"
                        + String.format("%02X", timerValue)
                        + " interval="
                        + timerInterval
                        + " counter="
                        + timerCounter
                        + " instat=$"
                        + String.format("%02X", instat)
                        + " rundown="
                        + timerRunningDown);
        System.out.println(
                "SWCHA: $"
                        + String.format("%02X", readSWCHA())
                        + " SWCHB: $"
                        + String.format("%02X", readSWCHB()));
        System.out.println(
                "SWACNT: $"
                        + String.format("%02X", swacnt)
                        + " SWBCNT: $"
                        + String.format("%02X", swbcnt));
    }
}
