/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      DAVE chip: memory paging (0xB0-0xB3), interrupt control (0xB4), keyboard
 *               (0xB5/0xB6), tape and the four sound channels (0xA0-0xAF).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.enterprise;

/**
 * DAVE chip: memory paging (0xB0-0xB3), interrupt control (0xB4), keyboard (0xB5/0xB6), tape and
 * the four sound channels (0xA0-0xAF). Port semantics follow the reference implementation
 * istvan-v/ep128emu (dave.cpp): Dave ports live at 0xA0-0xBF, register = addr & 0x1F.
 */
public class EnterpriseDave implements jemu.core.device.RegisterBusActivity.Source {
    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    private final Enterprise machine;

    /* sound registers (dave.cpp 0x00-0x0F) */
    private final int[] chnFrq = new int[3];
    private final int[] chnLeft = new int[4];
    private final int[] chnRight = new int[4];

    /*
     * DAVE is clocked at 250 kHz, not at the 4 MHz Z80 frequency.  The
     * original implementation advanced this state machine for every Z80
     * cycle, which made all tones and noise sixteen times too high.
     */
    private static final int DAVE_DIVIDER = Enterprise.CLOCK_HZ / 500000;
    private int daveClockDivider;

    /* Sound engine.  The signal ordering and polynomial counters mirror
    ep128emu's Dave::runOneCycle_(). */
    private final int[] chnPhase = new int[3];
    private final int[] chnState = new int[4];
    private final int[] chnPrv = new int[4];
    private final int[] chnState1 = new int[4];
    private int clk62500Phase, clk62500State;
    private int chn3ClkSource; // 0=62.5kHz, 1..3 = chn0..2 edge
    private int chn3ClkSourcePrv;
    private final boolean[] chnRun = {true, true, true};
    private final int[] chnPoly = new int[3]; // 0=square, 1=4, 2=5, 3=7/VL
    private final boolean[] highPass = new boolean[3];
    private final boolean[] ringMod = new boolean[3];
    private boolean noisePoly7;
    private boolean chn3LowPass2, chn3HighPass0, chn3RingMod1;
    private boolean dacModeLeft, dacModeRight;
    private int poly4Phase, poly5Phase, poly7Phase, polyVLPhase;
    private int poly4State, poly5State, poly7State, polyVLState;
    private int polyVLLength = 131071;
    private int outLeft, outRight;

    private static final int[] POLY4 = polynomial(4, 3);
    private static final int[] POLY5 = polynomial(5, 2);
    private static final int[] POLY7 = polynomial(7, 6);
    private static final int[] POLY9 = polynomial(9, 5);
    private static final int[] POLY11 = polynomial(11, 9);
    private static final int[] POLY15 = polynomial(15, 14);
    private static final int[] POLY17 = polynomial(17, 14);

    /* interrupt control, semantics from dave.cpp case 0x14 */
    private boolean enableIntSnd;
    private boolean enableInt1Hz;
    private boolean enableInt1; // video interrupt (NICK)
    private boolean enableInt2;
    private boolean intSndActive;
    private boolean intSndState;
    private boolean int1HzState;
    private boolean int1HzActive;
    private boolean int1Active;
    private boolean int1State; // VINT line state (EXOS polls bit 4 of 0xB4)
    private boolean int2Active;

    /* keyboard: 10 rows of 8 keys, active low (dave.cpp keyboardState) */
    final int[] keyboardState = new int[16];
    private int keyboardRow;

    /* timers derived from the 4 MHz CPU clock */
    private long tick1000;
    private long tick1;

    EnterpriseDave(Enterprise machine) {
        this.machine = machine;
        reset();
    }

    public void reset() {
        daveClockDivider = 0;
        poly4Phase = poly5Phase = poly7Phase = polyVLPhase = 0;
        poly4State = poly5State = poly7State = polyVLState = 0;
        clk62500Phase = clk62500State = 0;
        chn3ClkSourcePrv = 0;
        for (int i = 0; i < 4; i++) {
            chnState[i] = chnPrv[i] = chnState1[i] = 0;
        }
        for (int i = 0; i < 3; i++) {
            chnPhase[i] = 0;
            chnRun[i] = true;
        }
        for (int i = 0; i < 0x20; i++) {
            writePort(i, 0); // dave.cpp Dave::reset
        }
        writePort(0x14, 0xAA); // clear all interrupts
        for (int i = 0; i < 16; i++) {
            keyboardState[i] = 0xff;
        }
        tick1000 = 0;
        tick1 = 0;
    }

    /** Called once per Z80 cycle from Enterprise.cycle(). */
    public void cycle() {
        if (mouseTransfer && machine.getProcessor().getCycles() >= mouseDeadline) {
            mouseTransfer = false;
            clearMouseInput();
        }
        if (++daveClockDivider < DAVE_DIVIDER) {
            tickTimers();
            return;
        }
        daveClockDivider = 0;
        runSoundCycle();
        tickTimers();
    }

    private void runSoundCycle() {
        /* Polynomial counters. The tables are stored in DAVE's reverse
        phase order, exactly as in ep128emu. */
        poly4State = POLY4[poly4Phase = decrement(poly4Phase, POLY4.length)];
        poly5State = POLY5[poly5Phase = decrement(poly5Phase, POLY5.length)];
        if (!noisePoly7) {
            poly7State = POLY7[poly7Phase = decrement(poly7Phase, POLY7.length)];
        }

        int source = chn3ClockSource();
        if (source < chn3ClkSourcePrv) {
            if (noisePoly7) {
                poly7State = POLY7[poly7Phase = decrement(poly7Phase, POLY7.length)];
                chnState1[3] = poly7State;
            } else {
                int[] table = variablePolynomial();
                polyVLState = table[polyVLPhase = decrement(polyVLPhase, polyVLLength)];
                chnState1[3] = polyVLState;
            }
            if (!chn3LowPass2) {
                chnState[3] = chnState1[3];
            }
        }
        chn3ClkSourcePrv = source;
        if (noisePoly7) {
            int[] table = variablePolynomial();
            polyVLState = table[polyVLPhase = decrement(polyVLPhase, polyVLLength)];
        }

        /* Fixed 31.25 kHz oscillator (250 kHz / (3 + 1) / 2). */
        if (--clk62500Phase < 0) {
            clk62500Phase = 3;
            clk62500State ^= 1;
        }

        /* DAVE's feedback paths require channel 3 -> 2 -> 1 -> 0 order. */
        chnPrv[3] = chnState[3];
        if (chn3LowPass2 && chnState[2] < chnPrv[2]) chnState[3] = chnState1[3];
        if (chn3HighPass0 && chnState[0] < chnPrv[0]) chnState[3] = 0;
        if (chn3RingMod1) chnState[3] ^= chnState[1] ^ 1;
        updateTone(2);
        if (highPass[2] && chnState[3] < chnPrv[3]) chnState1[2] = 0;
        chnState[2] = chnState1[2];
        if (ringMod[2]) chnState[2] ^= chnState[0] ^ 1;
        updateTone(1);
        if (highPass[1] && chnState[2] < chnPrv[2]) chnState1[1] = 0;
        chnState[1] = chnState1[1];
        if (ringMod[1]) chnState[1] ^= chnState[3] ^ 1;
        updateTone(0);
        if (highPass[0] && chnState[1] < chnPrv[1]) chnState1[0] = 0;
        chnState[0] = chnState1[0];
        if (ringMod[0]) chnState[0] ^= chnState[2] ^ 1;

        mix();
    }

    private void updateTone(int channel) {
        chnPrv[channel] = chnState[channel];
        if (chnRun[channel] && --chnPhase[channel] < 0) {
            chnPhase[channel] = chnFrq[channel];
            if (channel == 0) {
                /* dave.cpp: int_snd tracks channel 0's phase counter. */
                intSndState = !intSndState;
                if (enableIntSnd && !intSndActive) {
                    intSndActive = true;
                    machine.raiseInterrupt();
                }
            }
            switch (chnPoly[channel]) {
                case 1:
                    chnState1[channel] = poly4State;
                    break;
                case 2:
                    chnState1[channel] = poly5State;
                    break;
                case 3:
                    chnState1[channel] = noisePoly7 ? polyVLState : poly7State;
                    break;
                default:
                    chnState1[channel] ^= 1;
                    break;
            }
        }
    }

    private void mix() {
        /* dave.cpp: the tape input is audible while tape feedback is enabled,
         * so the motor and data stream can be heard on the speaker. */
        int tape = (machine.tape().isFeedbackEnabled() && machine.tape().inputSignal()) ? 0x3f : 0;
        int lval = tape, rval = tape;
        if (dacModeLeft) {
            lval += chnLeft[0] << 2;
            if (dacModeRight) {
                rval += chnRight[0] << 2;
            } else {
                for (int i = 0; i < 4; i++) if (chnState[i] != 0) rval += chnRight[i];
            }
        } else if (dacModeRight) {
            rval += chnRight[0] << 2;
            for (int i = 0; i < 4; i++) if (chnState[i] != 0) lval += chnLeft[i];
        } else {
            for (int i = 0; i < 4; i++)
                if (chnState[i] != 0) {
                    lval += chnLeft[i];
                    rval += chnRight[i];
                }
        }
        outLeft = lval;
        outRight = rval;
    }

    private void tickTimers() {
        /* The 1000 Hz clock only feeds the 50 Hz / 1 Hz divider chain; the
         * sound interrupt follows channel 0 (see updateTone), exactly like
         * ep128emu's int_snd_phase.  EXOS calibrates its tape routines on
         * that interrupt, so a fixed rate breaks tape loading. */
        tick1000++;
        if (tick1000 >= Enterprise.CLOCK_HZ / 1000) {
            tick1000 = 0;
            tick1++;
            if (tick1 >= 1000) {
                tick1 = 0;
                int1HzState = !int1HzState;
                if (enableInt1Hz && !int1HzActive) {
                    int1HzActive = true;
                    machine.raiseInterrupt();
                }
            }
        }
    }

    private int chn3ClockSource() {
        return chn3ClkSource == 0 ? clk62500State : chnState[chn3ClkSource - 1];
    }

    private int[] variablePolynomial() {
        switch (polyVLLength) {
            case 511:
                return POLY9;
            case 2047:
                return POLY11;
            case 32767:
                return POLY15;
            default:
                return POLY17;
        }
    }

    private static int decrement(int phase, int length) {
        return phase <= 0 ? length - 1 : phase - 1;
    }

    /** Generate the same maximal-length sequences as ep128emu's DaveTables. */
    private static int[] polynomial(int bits, int xorBit) {
        int[] result = new int[(1 << bits) - 1];
        int shift = (1 << bits) - 1;
        for (int i = result.length - 1; i >= 0; i--) {
            int b0 = (shift >>> (bits - 1)) & 1;
            int b1 = (shift >>> (xorBit - 1)) & 1;
            result[i] = b0;
            shift = ((shift << 1) | (b0 ^ b1)) & result.length;
        }
        return result;
    }

    /** NICK video interrupt edge (dave.cpp setInt1State). */
    public void setVideoInterrupt(boolean state) {
        boolean prv = int1State;
        int1State = state;
        if (!enableInt1) {
            return;
        }
        if (int1State || !prv) {
            return; // negative edge only
        }
        if (int1Active) {
            return; // already active
        }
        int1Active = true;
        machine.raiseInterrupt();
    }

    /** Current 8-bit stereo sample (0..252), written to the SoundPlayer. */
    public void stereo(int[] out) {
        out[0] = outLeft;
        out[1] = outRight;
    }

    public boolean interruptActive() {
        return intSndActive | int1HzActive | int1Active | int2Active;
    }

    public void writePort(int reg, int value) {
        boardRegisters.transfer(-1);
        switch (reg & 0x1f) {
            case 0x00:
                chnFrq[0] = (chnFrq[0] & 0x0f00) | value;
                break;
            case 0x01:
                setToneMode(0, value);
                break;
            case 0x02:
                chnFrq[1] = (chnFrq[1] & 0x0f00) | value;
                break;
            case 0x03:
                setToneMode(1, value);
                break;
            case 0x04:
                chnFrq[2] = (chnFrq[2] & 0x0f00) | value;
                break;
            case 0x05:
                setToneMode(2, value);
                break;
            case 0x06:
                chn3ClkSource = value & 3;
                switch (value & 0x0c) {
                    case 0x04:
                        polyVLLength = 32767;
                        break;
                    case 0x08:
                        polyVLLength = 2047;
                        break;
                    case 0x0c:
                        polyVLLength = 511;
                        break;
                    default:
                        polyVLLength = 131071;
                        break;
                }
                polyVLPhase %= polyVLLength;
                noisePoly7 = (value & 0x10) != 0;
                chn3LowPass2 = (value & 0x20) != 0;
                chn3HighPass0 = (value & 0x40) != 0;
                chn3RingMod1 = (value & 0x80) != 0;
                break;
            case 0x07:
                setSync(0, (value & 0x01) != 0);
                setSync(1, (value & 0x02) != 0);
                setSync(2, (value & 0x04) != 0);
                dacModeLeft = (value & 0x08) != 0;
                dacModeRight = (value & 0x10) != 0;
                break;
            case 0x08:
                chnLeft[0] = value & 0x3f;
                break;
            case 0x09:
                chnLeft[1] = value & 0x3f;
                break;
            case 0x0a:
                chnLeft[2] = value & 0x3f;
                break;
            case 0x0b:
                chnLeft[3] = value & 0x3f;
                break;
            case 0x0c:
                chnRight[0] = value & 0x3f;
                break;
            case 0x0d:
                chnRight[1] = value & 0x3f;
                break;
            case 0x0e:
                chnRight[2] = value & 0x3f;
                break;
            case 0x0f:
                chnRight[3] = value & 0x3f;
                break;
            case 0x10:
                machine.memory().setPage(0, value);
                break;
            case 0x11:
                machine.memory().setPage(1, value);
                break;
            case 0x12:
                machine.memory().setPage(2, value);
                break;
            case 0x13:
                machine.memory().setPage(3, value);
                break;
            case 0x14:
                {
                    int tmp = value ^ 0x55;
                    enableIntSnd = (tmp & 0x01) == 0;
                    if ((tmp & 0x03) != 0) intSndActive = false;
                    enableInt1Hz = (tmp & 0x04) == 0;
                    if ((tmp & 0x0c) != 0) int1HzActive = false;
                    enableInt1 = (tmp & 0x10) == 0;
                    if ((tmp & 0x30) != 0) int1Active = false;
                    enableInt2 = (tmp & 0x40) == 0;
                    if ((tmp & 0xc0) != 0) int2Active = false;
                    if (!interruptActive()) {
                        machine.clearInterrupt();
                    }
                    break;
                }
            case 0x15:
                keyboardRow = value & 0x0f;
                machine.tape().setFeedback((value & 0x20) == 0);
                machine.tape().setMotor((value & 0xc0) != 0);
                break;
            case 0x17:
                /* port 0xB7: EnterMice RTS line on bit 1 (ep128emu
                mouseRTSWriteCallback).  Every edge shifts the next
                nibble of the mouse packet onto the 0xB6 inputs. */
                enterMiceRts(value);
                break;
            case 0x1f:
                /* system configuration: clock divider etc., ignored */
                break;
            default:
                break;
        }
    }

    private void setToneMode(int channel, int value) {
        chnFrq[channel] = (chnFrq[channel] & 0x00ff) | ((value & 0x0f) << 8);
        chnPoly[channel] = (value >>> 4) & 3;
        highPass[channel] = (value & 0x40) != 0;
        ringMod[channel] = (value & 0x80) != 0;
    }

    /** A set sync bit stops and clears a tone; releasing it restarts at phase 0. */
    private void setSync(int channel, boolean sync) {
        if (sync) {
            chnRun[channel] = false;
            chnState1[channel] = 0;
        } else if (!chnRun[channel]) {
            chnPhase[channel] = chnFrq[channel];
            chnRun[channel] = true;
        }
    }

    public int readPort(int reg) {
        boardRegisters.transfer(1);
        switch (reg & 0x1f) {
            case 0x10:
                return machine.memory().getPage(0);
            case 0x11:
                return machine.memory().getPage(1);
            case 0x12:
                return machine.memory().getPage(2);
            case 0x13:
                return machine.memory().getPage(3);
            case 0x14:
                {
                    int v = (intSndState ? 1 : 0) | (intSndActive ? 2 : 0);
                    v |= ((int1HzState ? 1 : 0) | (int1HzActive ? 2 : 0)) << 2;
                    v |= ((int1State ? 1 : 0) | (int1Active ? 2 : 0)) << 4;
                    v |= ((int2Active ? 1 : 0) | (int2Active ? 2 : 0)) << 6;
                    return v;
                }
            case 0x15:
                return keyboardRow < 10 ? keyboardState[keyboardRow] : 0xff;
            case 0x16:
                {
                    // dave.cpp: ((tape_input_level-1)&0x40)|((tape_input-1)&0x80)|0x0F
                    // with no tape attached both subtracts underflow -> 0xC0|0x0F
                    int n = 0x0f;
                    if (!machine.tape().inputLevel()) n |= 0x40;
                    if (!machine.tape().inputSignal()) n |= 0x80;
                    if (keyboardRow < 5) {
                        if (keyboardRow == 0) {
                            // EnterMice buttons (left/right) on columns 1..2
                            n &= 0xf9 | (mouseInput >> 3);
                        } else {
                            // EnterMice data input on column K (rows 1..4 carry
                            // the current nibble, bit 7 == 0 while a transfer is
                            // active; dave.cpp)
                            if ((mouseInput & 0x80) == 0) {
                                n &= 0xfd | ((mouseInput << 1) >> (keyboardRow - 1));
                            }
                        }
                    }
                    return n;
                }
            default:
                return 0xff;
        }
    }

    /* ------------------------- EnterMice mouse ----------------------- */

    /** b7 == 1: mouse data bits inactive (dave.hpp mouseInput). */
    private int mouseInput = 0xff;

    private int prvB7 = 0xff;
    private long mouseData;
    private boolean mouseTransfer;
    private long mouseDeadline = -1;

    void setMouseInput(int value) {
        mouseInput = value & 0xff;
    }

    void clearMouseInput() {
        mouseInput |= 0xcf;
    }

    private void enterMiceRts(int value) {
        long now = machine.getProcessor().getCycles();
        if (((value ^ prvB7) & 0x02) != 0) {
            if (mouseTransfer && now >= mouseDeadline) {
                mouseTransfer = false;
                clearMouseInput();
            }
            if (!mouseTransfer) {
                // mouse data is requested: build the 64 bit packet
                // (ep128emu mouseRTSWriteCallback): high dword first with
                // dX, dY, button nibble, wheel, then ID 0x5D, HW 0x14,
                // FW 0x19, ExCnt 4.
                int[] m = machine.consumeMouseState();
                int dx = m[0], dy = m[1], buttons = m[2];
                long mouseData_ =
                        (m[3] & 0xffL)
                                | ((((buttons >> 2) & 0x07) | 0x10L) << 8)
                                | ((dx & 0xffL) << 24)
                                | ((dy & 0xffL) << 16);
                mouseData = (mouseData_ << 32) | 0x4414195dL;
                mouseTransfer = true;
            }
            // send next nibble to DAVE (port 0xB6)
            int daveInput = (int) ((mouseData >>> 60) & 0x0f);
            mouseData <<= 4;
            daveInput |= ((~machine.getMouseButtons()) & 0x03) << 4;
            setMouseInput(daveInput);
            // 1500 us at 4 MHz = 6000 cycles
            mouseDeadline = now + 6000;
        }
        prvB7 = value;
    }

    /* ------------------------- host keyboard ------------------------- */

    /** Pressed/released by the host UI; row*8+col as in ep_keys.cfg. */
    public void setKey(int index, boolean down) {
        int row = index >> 3;
        int col = index & 7;
        if (row < 10) {
            if (down) {
                keyboardState[row] &= ~(1 << col);
            } else {
                keyboardState[row] |= 1 << col;
            }
        }
    }
}
