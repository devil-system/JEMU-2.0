/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Digital keyboard-backed model of the Acorn Plus 1 analogue joystick port.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.electron;

import java.awt.event.KeyEvent;

/**
 * Digital keyboard-backed model of the Acorn Plus 1 analogue joystick port.
 *
 * <p>The Electron itself has no joystick input. The Plus 1 exposes two analogue axes and two
 * active-low fire inputs through FC70/FC72. This class presents one centred digital joystick to
 * that interface while keeping the normal key matrix independent from the joystick keys.
 */
public final class ElectronJoystick {

    private static final int CENTRE = 0x80;
    private static final int MINIMUM = 0x00;
    private static final int MAXIMUM = 0xff;

    private boolean up;
    private boolean down;
    private boolean left;
    private boolean right;
    private boolean fireFive;
    private boolean fireZero;

    private int selectedChannel;
    private int analogueValue = CENTRE;
    private int conversionClocks;

    public void reset() {
        up = false;
        down = false;
        left = false;
        right = false;
        fireFive = false;
        fireZero = false;
        selectedChannel = 0;
        analogueValue = CENTRE;
        conversionClocks = 0;
    }

    /** Return true when the key belongs to the joystick and was consumed. */
    public boolean keyPressed(int keyCode) {
        switch (keyCode) {
            case KeyEvent.VK_NUMPAD8:
                up = true;
                return true;
            case KeyEvent.VK_NUMPAD2:
                down = true;
                return true;
            case KeyEvent.VK_NUMPAD4:
                left = true;
                return true;
            case KeyEvent.VK_NUMPAD6:
                right = true;
                return true;
            case KeyEvent.VK_NUMPAD5:
                fireFive = true;
                return true;
            case KeyEvent.VK_NUMPAD0:
                fireZero = true;
                return true;
            default:
                return false;
        }
    }

    /** Return true when the key belongs to the joystick and was consumed. */
    public boolean keyReleased(int keyCode) {
        switch (keyCode) {
            case KeyEvent.VK_NUMPAD8:
                up = false;
                return true;
            case KeyEvent.VK_NUMPAD2:
                down = false;
                return true;
            case KeyEvent.VK_NUMPAD4:
                left = false;
                return true;
            case KeyEvent.VK_NUMPAD6:
                right = false;
                return true;
            case KeyEvent.VK_NUMPAD5:
                fireFive = false;
                return true;
            case KeyEvent.VK_NUMPAD0:
                fireZero = false;
                return true;
            default:
                return false;
        }
    }

    /**
     * Handle an analogue-channel selection written to Plus 1 register FC70. Channels 0 and 1 are
     * the X and Y axes of the emulated joystick. The second joystick's channels are centred because
     * only one joystick is exposed by the default keyboard mapping.
     */
    public void write(int value) {
        selectedChannel = value & 3;
        switch (selectedChannel) {
            case 0:
                analogueValue = axisX();
                break;
            case 1:
                analogueValue = axisY();
                break;
            default:
                analogueValue = CENTRE;
                break;
        }
        // The real ADC asserts conversion-complete asynchronously.  Keep a
        // short event-driven conversion interval rather than blocking or
        // sleeping the CPU.
        conversionClocks = 80;
    }

    /** Read the Plus 1 ADC data or status register. */
    public int read(int address) {
        if ((address & 0xffff) == 0xfc70) {
            return analogueValue & 0xff;
        }
        if ((address & 0xffff) == 0xfc72) {
            int result = conversionClocks > 0 ? 0x7f : 0x3f;
            if (isFirePressed()) {
                // Both keyboard fire keys represent the available primary
                // button, and are mirrored on both Plus 1 fire inputs.
                result &= ~0x30;
            }
            return result;
        }
        return 0xff;
    }

    /** Advance the Plus 1 conversion timer in the existing event model. */
    public void tick(int pixelClocks) {
        if (conversionClocks > 0) {
            conversionClocks -= Math.max(0, pixelClocks);
            if (conversionClocks <= 0) conversionClocks = 0;
        }
    }

    public boolean isFirePressed() {
        return fireFive || fireZero;
    }

    public int getSelectedChannel() {
        return selectedChannel;
    }

    public int getAnalogueValue() {
        return analogueValue;
    }

    public boolean isConversionBusy() {
        return conversionClocks > 0;
    }

    private int axisX() {
        if (left && !right) return MAXIMUM;
        if (right && !left) return MINIMUM;
        return CENTRE;
    }

    private int axisY() {
        if (up && !down) return MAXIMUM;
        if (down && !up) return MINIMUM;
        return CENTRE;
    }
}
