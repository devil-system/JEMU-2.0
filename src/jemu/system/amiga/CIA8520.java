/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      MOS 8520 CIA emulation for the A500 chipset.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.util.Arrays;

/** MOS 8520 CIA emulation for the A500 chipset. */
final class CIA8520 {

    private static final boolean DEBUG_FLOPPY = false;

    private final boolean isA;
    private final AmigaMachine amiga;
    private final int[] regs = new int[16];

    private int timerA, timerB;
    private int latchA = 0xFFFF, latchB = 0xFFFF;
    private int icr, icrMask;
    private int tod, todAlarm, todLatch;
    private boolean todLatched;
    private boolean todStopped;

    private long timerAUnderflows, timerBUnderflows;
    private long flagInterrupts, serialInterrupts;

    private AmigaMouse mouse;
    private AmigaJoystick joystick;
    private AmigaKeyboard keyboard;
    private AmigaFloppyDrive[] floppyDrives;

    CIA8520(AmigaMachine amiga, boolean isA) {
        this.amiga = amiga;
        this.isA = isA;
    }

    void reset() {
        Arrays.fill(regs, 0);
        if (!isA) {
            // WinUAE/real A500 reset value. DDRs remain inputs.
            regs[0] = 0x8C;
        }
        timerA = latchA = 0xFFFF;
        timerB = latchB = 0xFFFF;
        icr = icrMask = 0;
        tod = todAlarm = todLatch = 0;
        todLatched = false;
        todStopped = false;
        timerAUnderflows = 0;
        timerBUnderflows = 0;
        flagInterrupts = 0;
        serialInterrupts = 0;
    }

    void setMouse(AmigaMouse m) {
        this.mouse = m;
    }

    void setJoystick(AmigaJoystick j) {
        this.joystick = j;
    }

    void setKeyboard(AmigaKeyboard kb) {
        this.keyboard = kb;
    }

    void setFloppyDrives(AmigaFloppyDrive[] drives) {
        this.floppyDrives = drives;
    }

    // ----------------------------------------------------------------
    //  Timer Tick (einmal pro CIA-Takt, ca. 709 kHz)
    // ----------------------------------------------------------------
    void tick() {
        // Timer A only sees the E-clock when CRA.INMODE is clear.  CNT mode
        // must not silently fall back to E-clock counting when no CNT edge
        // was supplied by the surrounding hardware.
        boolean timerAUnderflow = false;
        if ((regs[14] & 0x21) == 0x01) {
            timerA = (timerA - 1) & 0xFFFF;
            if (timerA == 0xFFFF) {
                underflowA();
                timerAUnderflow = true;
            }
        }

        // CRB bits 6..5 select E-clock, CNT, Timer-A underflows, or
        // Timer-A-underflows gated by CNT.  There is no asserted external
        // CNT input in the A500 wiring model, hence modes 01 and 11 do not
        // count here.  Mode 10 consumes exactly one Timer-A underflow.
        int timerBMode = (regs[15] >>> 5) & 3;
        boolean timerBTick =
                (regs[15] & 1) != 0 && (timerBMode == 0 || (timerBMode == 2 && timerAUnderflow));
        if (timerBTick) {
            timerB = (timerB - 1) & 0xFFFF;
            if (timerB == 0xFFFF) underflowB();
        }
    }

    // ----------------------------------------------------------------
    //  TOD (Time Of Day)
    // ----------------------------------------------------------------
    void tickTOD() {
        if (todStopped) {
            return;
        }
        tod = (tod + 1) & 0xFFFFFF;
        if (tod == todAlarm) trigger(0x04);
    }

    // ----------------------------------------------------------------
    //  Register lesen
    // ----------------------------------------------------------------
    int read(int reg) {
        reg &= 0xF;
        switch (reg) {
            case 0:
                return isA ? readCiaAPRA() : readPort(0, 2);
            case 1:
                return readPort(1, 3);
            case 2:
                return regs[2] & 0xFF;
            case 3:
                return regs[3] & 0xFF;
            case 4:
                return timerA & 0xFF;
            case 5:
                return (timerA >>> 8) & 0xFF;
            case 6:
                return timerB & 0xFF;
            case 7:
                return (timerB >>> 8) & 0xFF;
            case 8:
                {
                    int tl = todLatched ? todLatch : tod;
                    todLatched = false;
                    return tl & 0xFF;
                }
            case 9:
                return ((todLatched ? todLatch : tod) >>> 8) & 0xFF;
            case 10:
                {
                    todLatch = tod;
                    todLatched = true;
                    return (tod >>> 16) & 0xFF;
                }
            case 11:
                return 0;
            case 12:
                return keyboard != null ? keyboard.readSerialData() : regs[12] & 0xFF;
            case 13:
                {
                    int v = icr;
                    icr = 0;
                    amiga.updateHardwareInterrupts();
                    return v & 0xFF;
                }
            case 14:
                return regs[14] & 0xFF;
            case 15:
                return regs[15] & 0xFF;
            default:
                return regs[reg] & 0xFF;
        }
    }

    private int readCiaAPRA() {
        int ddr = regs[2];
        int out = regs[0] & ddr;

        int v = out | (~ddr & 0xFF);

        if (joystick != null && joystick.isFireDown()) {
            v &= ~0x80;
        } else {
            v |= 0x80;
        }

        if (mouse != null && mouse.isLeftButtonDown()) {
            v &= ~0x40;
        } else {
            v |= 0x40;
        }

        v |= 0x3C;

        if (floppyDrives != null) {
            for (int i = 0; i < floppyDrives.length; i++) {
                AmigaFloppyDrive drv = floppyDrives[i];
                if (!drv.isSelected()) continue;

                if (drv.isReady()) v &= ~0x20;
                if (drv.isTrack0()) v &= ~0x10;
                if (drv.isWriteProtected()) v &= ~0x08;
                if (drv.isChanged()) v &= ~0x04;
            }
        }

        if (DEBUG_FLOPPY) {
            System.out.printf(
                    "[CIA-A] PRA read: $%02X (CHNG=%d RDY=%d TK0=%d WPRO=%d)%n",
                    v & 0xFF,
                    (v & 0x04) != 0 ? 1 : 0,
                    (v & 0x20) != 0 ? 1 : 0,
                    (v & 0x10) != 0 ? 1 : 0,
                    (v & 0x08) != 0 ? 1 : 0);
        }

        return v & 0xFF;
    }

    private int readPort(int portRegister, int ddrRegister) {
        int ddr = regs[ddrRegister] & 0xFF;
        return ((regs[portRegister] & ddr) | (~ddr & 0xFF)) & 0xFF;
    }

    // ----------------------------------------------------------------
    //  Register schreiben (FIXED overlay logic)
    // ----------------------------------------------------------------
    void write(int reg, int val) {
        reg &= 0xF;
        val &= 0xFF;
        switch (reg) {
            case 0:
                regs[0] = val;
                if (isA) {
                    updateOverlayPin();
                }
                break;

            case 1:
                {
                    int oldPRB = regs[1];
                    regs[1] = val;
                    if (!isA) {
                        updateFloppyControl(oldPRB, val);
                    }
                    break;
                }

            case 2:
                regs[2] = val;
                if (isA) {
                    updateOverlayPin();
                }
                break;

            case 3:
                regs[3] = val;
                break;

            case 4:
                latchA = (latchA & 0xFF00) | val;
                break;

            case 5:
                latchA = (latchA & 0x00FF) | (val << 8);
                if (mustReload(regs[14])) timerA = latchA;
                if ((regs[14] & 0x08) != 0) regs[14] |= 1;
                break;

            case 6:
                latchB = (latchB & 0xFF00) | val;
                break;

            case 7:
                latchB = (latchB & 0x00FF) | (val << 8);
                if (mustReload(regs[15])) timerB = latchB;
                if ((regs[15] & 0x08) != 0) regs[15] |= 1;
                break;

            case 8:
                writeTOD(0, val);
                break;

            case 9:
                writeTOD(8, val);
                break;

            case 10:
                writeTOD(16, val);
                break;

            case 11:
                break;

            case 12:
                regs[12] = val;
                if (keyboard != null) keyboard.writeSerialData(val);
                break;

            case 13:
                if ((val & 0x80) != 0) icrMask |= val & 0x1F;
                else icrMask &= ~(val & 0x1F);
                updateMaster();
                break;

            case 14:
                kbHandshake(val);
                if ((val & 0x10) != 0) timerA = latchA;
                regs[14] = val & 0xEF;
                break;

            case 15:
                if ((val & 0x10) != 0) timerB = latchB;
                regs[15] = val & 0xEF;
                break;

            default:
                regs[reg] = val;
                break;
        }
    }

    // ... (rest of the file unchanged: updateFloppyControl, underflow, TOD, trigger, etc. —
    // identical to original)
    private void updateFloppyControl(int oldVal, int newVal) {
        if (floppyDrives == null) return;

        boolean motorWasHigh = (oldVal & 0x80) != 0;
        boolean motorIsHigh = (newVal & 0x80) != 0;
        boolean motorOnAtSelectEdge = !motorWasHigh || !motorIsHigh;

        for (int i = 0; i < floppyDrives.length; i++) {
            int selBit = 0x08 << i;
            boolean wasHigh = (oldVal & selBit) != 0;
            boolean nowLow = (newVal & selBit) == 0;

            if (wasHigh && nowLow) {
                floppyDrives[i].latchMotor(motorOnAtSelectEdge);
                if (!motorOnAtSelectEdge) {
                    floppyDrives[i].clockIdBit();
                }
            }
        }

        for (int i = 0; i < floppyDrives.length; i++) {
            int selBit = 0x08 << i;
            boolean nowSelected = (newVal & selBit) == 0;
            floppyDrives[i].setSelected(nowSelected);
        }

        boolean dir = (newVal & 0x02) != 0;
        int sideVal = (newVal & 0x04) != 0 ? 0 : 1;
        int step = newVal & 0x01;

        for (int i = 0; i < floppyDrives.length; i++) {
            floppyDrives[i].processSignals(dir, sideVal, step);
        }
    }

    private void updateOverlayPin() {
        // Input PA0 is pulled high. Only an output-low removes the reset
        // overlay; output-high enables it again.
        int effectivePortA = (regs[0] & regs[2]) | (~regs[2] & 0xFF);
        amiga.setOverlay((effectivePortA & 1) != 0);
    }

    boolean hasInterrupt() {
        return (icr & 0x80) != 0;
    }

    void raiseSerialInterrupt() {
        serialInterrupts++;
        trigger(0x08);
    }

    /** Active-low FLAG edge; CIA-B receives the floppy INDEX signal here. */
    void raiseFlagInterrupt() {
        flagInterrupts++;
        trigger(0x10);
    }

    String debugState() {
        return String.format(
                "pra=$%02x prb=$%02x ddra=$%02x ddrb=$%02x "
                        + "ta=$%04x la=$%04x tb=$%04x lb=$%04x "
                        + "cra=$%02x crb=$%02x icr=$%02x mask=$%02x "
                        + "tod=$%06x alarm=$%06x ua=%d ub=%d flag=%d serial=%d",
                regs[0],
                regs[1],
                regs[2],
                regs[3],
                timerA,
                latchA,
                timerB,
                latchB,
                regs[14],
                regs[15],
                icr,
                icrMask,
                tod,
                todAlarm,
                timerAUnderflows,
                timerBUnderflows,
                flagInterrupts,
                serialInterrupts);
    }

    private void underflowA() {
        timerAUnderflows++;
        trigger(0x01);
        timerA = latchA;
        if ((regs[14] & 0x08) != 0) regs[14] &= ~1;
    }

    private void underflowB() {
        timerBUnderflows++;
        trigger(0x02);
        timerB = latchB;
        if ((regs[15] & 0x08) != 0) regs[15] &= ~1;
    }

    private boolean mustReload(int ctrl) {
        return (ctrl & 1) == 0 || (ctrl & 0x08) != 0;
    }

    private void writeTOD(int shift, int val) {
        int mask = 0xFF << shift;
        if ((regs[15] & 0x80) != 0) {
            todAlarm = (todAlarm & ~mask) | ((val & 0xFF) << shift);
            if (tod == todAlarm) trigger(0x04);
        } else {
            // MOS 8520 TOD writes are atomic from software's point of view:
            // writing the high byte stops the counter and writing the low
            // byte starts it again.  Workbench and timer.device rely on this
            // when establishing a stable time base.
            if (shift == 16) {
                todStopped = true;
            }
            tod = (tod & ~mask) | ((val & 0xFF) << shift);
            todLatched = false;
            if (shift == 0) {
                todStopped = false;
            }
        }
    }

    private void trigger(int mask) {
        icr |= mask & 0x1F;
        updateMaster();
        if ((icr & 0x80) != 0) amiga.requestCiaInterrupt(isA);
        amiga.updateHardwareInterrupts();
    }

    private void updateMaster() {
        if ((icr & icrMask & 0x1F) != 0) icr |= 0x80;
        else icr &= ~0x80;
    }

    private void kbHandshake(int val) {
        if (!isA || keyboard == null) return;
        boolean wasOut = (regs[14] & 0x40) != 0;
        boolean nowOut = (val & 0x40) != 0;
        if (!wasOut && nowOut) keyboard.handshake();
    }
}
