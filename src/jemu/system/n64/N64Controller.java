/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Keyboard-backed N64 controller and Joybus command endpoint.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.n64;

import java.awt.event.KeyEvent;
import java.util.Arrays;
import jemu.core.device.Device;

/** Keyboard-backed N64 controller and Joybus command endpoint. */
public final class N64Controller extends Device {
    public N64Controller() {
        super("N64 Controller");
        formatMempak();
    }

    public static final int A = 0x8000, B = 0x4000, Z = 0x2000, START = 0x1000;
    public static final int DU = 0x0800, DD = 0x0400, DL = 0x0200, DR = 0x0100;
    public static final int L = 0x0020,
            R = 0x0010,
            CU = 0x0008,
            CD = 0x0004,
            CL = 0x0002,
            CR = 0x0001;
    private int buttons, stickX, stickY;
    private final byte[] mempak = new byte[0x8000];
    private boolean mempakDirty;

    public void reset() {
        buttons = stickX = stickY = 0;
    }

    public byte[] getMempak() {
        return mempak;
    }

    public boolean isMempakDirty() {
        return mempakDirty;
    }

    public void clearMempakDirty() {
        mempakDirty = false;
    }

    public void loadMempak(byte[] data) {
        formatMempak();
        System.arraycopy(data, 0, mempak, 0, Math.min(data.length, mempak.length));
        mempakDirty = false;
    }

    public void formatMempak() {
        Arrays.fill(mempak, (byte) 0);
        mempak[0] = (byte) 0x81;
        for (int i = 1; i < 32; i++) mempak[i] = (byte) i;
        byte[] id = {
            (byte) 0xff,
            (byte) 0xff,
            (byte) 0xff,
            (byte) 0xff,
            0x05,
            0x1a,
            0x5f,
            0x13,
            0,
            0,
            0,
            0,
            0,
            0,
            0,
            0,
            (byte) 0xff,
            (byte) 0xff,
            (byte) 0xff,
            (byte) 0xff,
            (byte) 0xff,
            (byte) 0xff,
            (byte) 0xff,
            (byte) 0xff,
            (byte) 0xff,
            (byte) 0xff,
            0x01,
            (byte) 0xff,
            0x66,
            0x25,
            (byte) 0x99,
            (byte) 0xcd
        };
        for (int offset : new int[] {32, 96, 128, 192})
            System.arraycopy(id, 0, mempak, offset, id.length);
        mempak[0x101] = 0x71;
        for (int page = 5; page < 128; page++) mempak[0x100 + page * 2 + 1] = 0x03;
        System.arraycopy(mempak, 0x100, mempak, 0x200, 0x100);
        mempakDirty = false;
    }

    public int getButtons() {
        return buttons;
    }

    public int getStickX() {
        return stickX;
    }

    public int getStickY() {
        return stickY;
    }

    public void keyPressed(int k) {
        set(k, true);
    }

    public void keyReleased(int k) {
        set(k, false);
    }

    private void set(int k, boolean down) {
        int mask = 0;
        switch (k) {
            case KeyEvent.VK_X:
                mask = A;
                break;
            case KeyEvent.VK_C:
                mask = B;
                break;
            case KeyEvent.VK_Z:
                mask = Z;
                break;
            case KeyEvent.VK_ENTER:
                mask = START;
                break;
            case KeyEvent.VK_UP:
                mask = DU;
                break;
            case KeyEvent.VK_DOWN:
                mask = DD;
                break;
            case KeyEvent.VK_LEFT:
                mask = DL;
                break;
            case KeyEvent.VK_RIGHT:
                mask = DR;
                break;
            case KeyEvent.VK_A:
                mask = L;
                break;
            case KeyEvent.VK_S:
                mask = R;
                break;
            case KeyEvent.VK_I:
                mask = CU;
                break;
            case KeyEvent.VK_K:
                mask = CD;
                break;
            case KeyEvent.VK_J:
                mask = CL;
                break;
            case KeyEvent.VK_L:
                mask = CR;
                break;
            case KeyEvent.VK_T:
                stickY = down ? 80 : (stickY > 0 ? 0 : stickY);
                return;
            case KeyEvent.VK_G:
                stickY = down ? -80 : (stickY < 0 ? 0 : stickY);
                return;
            case KeyEvent.VK_F:
                stickX = down ? -80 : (stickX < 0 ? 0 : stickX);
                return;
            case KeyEvent.VK_H:
                stickX = down ? 80 : (stickX > 0 ? 0 : stickX);
                return;
            default:
                return;
        }
        if (down) buttons |= mask;
        else buttons &= ~mask;
        if (k == KeyEvent.VK_LEFT || k == KeyEvent.VK_RIGHT)
            stickX = ((buttons & DL) != 0 ? -80 : 0) + ((buttons & DR) != 0 ? 80 : 0);
        if (k == KeyEvent.VK_UP || k == KeyEvent.VK_DOWN)
            stickY = ((buttons & DU) != 0 ? 80 : 0) + ((buttons & DD) != 0 ? -80 : 0);
    }

    public void command(byte[] pif, int command, int txStart, int rxStart, int rxLength) {
        switch (command & 255) {
            case 0x00:
            case 0xff: // status: controller + mempak
                put(pif, rxStart, 0x05);
                put(pif, rxStart + 1, 0x00);
                put(pif, rxStart + 2, 0x01);
                break;
            case 0x01:
                put(pif, rxStart, buttons >>> 8);
                put(pif, rxStart + 1, buttons);
                put(pif, rxStart + 2, stickX);
                put(pif, rxStart + 3, stickY);
                break;
            case 0x02:
                {
                    int address = ((pif[txStart + 1] & 255) << 8) | (pif[txStart + 2] & 0xe0);
                    for (int i = 0; i < 32 && i < rxLength - 1; i++)
                        put(
                                pif,
                                rxStart + i,
                                address + i < mempak.length ? mempak[address + i] : 0);
                    put(pif, rxStart + 32, dataCrc(pif, rxStart));
                    break;
                }
            case 0x03:
                {
                    int address = ((pif[txStart + 1] & 255) << 8) | (pif[txStart + 2] & 0xe0);
                    if (address <= mempak.length - 32) {
                        for (int i = 0; i < 32; i++) mempak[address + i] = pif[txStart + 3 + i];
                        mempakDirty = true;
                    }
                    put(pif, rxStart, dataCrc(pif, txStart + 3));
                    break;
                }
            default:
                break;
        }
    }

    private static void put(byte[] b, int i, int v) {
        if (i >= 0 && i < b.length) b[i] = (byte) v;
    }
    /** N64 accessory bus CRC-8, polynomial 0x85. */
    private static int dataCrc(byte[] data, int offset) {
        int crc = 0;
        for (int i = 0; i < 32; i++) {
            int v = (offset + i < data.length ? data[offset + i] : 0) & 255;
            for (int bit = 0; bit < 8; bit++) {
                int xor = (crc & 0x80) != 0 ? 0x85 : 0;
                crc = ((crc << 1) & 255) | ((v >>> 7) & 1);
                crc ^= xor;
                v <<= 1;
            }
        }
        for (int bit = 0; bit < 8; bit++) crc = ((crc << 1) & 255) ^ ((crc & 0x80) != 0 ? 0x85 : 0);
        return crc;
    }
}
