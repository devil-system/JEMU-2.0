/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      AY-3-8912 interface at ports A9h-AAh-ABh.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw;

import java.awt.event.KeyEvent;
import jemu.core.device.sound.AY_3_8910;
import jemu.core.device.sound.SoundPlayer;

/** AY-3-8912 interface at ports A9h-AAh-ABh. */
final class PCWDkSound extends AY_3_8910 {
    private static final int AY_CLOCK = 1_000_000;
    private int phase;
    private volatile int joystick = 255;
    private int fireKeys;

    PCWDkSound(SoundPlayer output) {
        super(output);
    }

    @Override
    public void reset() {
        super.reset();
        phase = 0;
        releaseJoystick();
    }

    void tick() {
        phase += AY_CLOCK;
        if (phase >= PCW.CLOCK_HZ) {
            phase -= PCW.CLOCK_HZ;
            cycle();
        }
    }

    int readData() {
        return getSelectedRegister() == 15 ? 255 : readRegister();
    }

    void write(int port, int value) {
        if (port == 0xaa) {
            setSelectedRegister(value == 0xe0 ? 14 : value);
        } else if (getSelectedRegister() != 15) {
            writeRegister(value);
        }
    }

    @Override
    protected int readPortA() {
        if ((getRegister(7) & 0x40) == 0) {
            return joystick;
        }
        return super.readPortA();
    }

    void writeMixedAudio(boolean beeperOn) {
        int level = (outA + outB + outC) / 3;
        player.writeMono(level + (beeperOn ? 128 : 0));
    }

    void releaseJoystick() {
        fireKeys = 0;
        joystick = 255;
    }

    boolean setJoystickKey(int key, boolean pressed) {
        int bit;
        switch (key) {
            case KeyEvent.VK_NUMPAD4:
                bit = 2;
                break;
            case KeyEvent.VK_NUMPAD6:
                bit = 3;
                break;
            case KeyEvent.VK_NUMPAD2:
                bit = 4;
                break;
            case KeyEvent.VK_NUMPAD8:
                bit = 5;
                break;
            case KeyEvent.VK_NUMPAD0:
            case KeyEvent.VK_NUMPAD5:
                int fireKey = key == KeyEvent.VK_NUMPAD0 ? 1 : 2;
                fireKeys = pressed ? fireKeys | fireKey : fireKeys & ~fireKey;
                pressed = fireKeys != 0;
                bit = 6;
                break;
            default:
                return false;
        }
        if (pressed) {
            joystick &= ~(1 << bit);
        } else {
            joystick |= 1 << bit;
        }
        return true;
    }
}
