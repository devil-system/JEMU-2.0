/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Reset-time bootstrap copied from the PCW printer-controller ROM.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw;

/**
 * Reset-time bootstrap copied from the PCW printer-controller ROM. It loads the first sector from
 * drive A to F000 and transfers control to the disk boot sector after OUT F8,0 disables the
 * bootstrap stream.
 */
final class PCWBoot {

    private PCWBoot() {}

    static byte[] imageForModel(boolean model9512) {
        byte[] image = IMAGE.clone();
        // 8256 sectors sum to FF (INC A -> zero); 9512 sectors sum to
        // 01 (DEC A -> zero). Never alter the mounted disk to bypass this.
        if (model9512) {
            image[0x80] = 0x3d;
        }
        return image;
    }

    static final byte[] IMAGE =
            new byte[] {
                (byte) 0xc3, (byte) 0x02, (byte) 0x01, (byte) 0xf3, (byte) 0x83, (byte) 0xed,
                        (byte) 0x41, (byte) 0x0d, (byte) 0x78, (byte) 0x05, (byte) 0x87,
                        (byte) 0x20, (byte) 0xf8, (byte) 0x31, (byte) 0xf0, (byte) 0xff,
                (byte) 0x3e, (byte) 0x09, (byte) 0xd3, (byte) 0xf8, (byte) 0x11, (byte) 0x32,
                        (byte) 0x07, (byte) 0x06, (byte) 0xc8, (byte) 0xdc, (byte) 0xb1,
                        (byte) 0x00, (byte) 0xcd, (byte) 0x84, (byte) 0x00, (byte) 0x1d,
                (byte) 0xf2, (byte) 0x17, (byte) 0x00, (byte) 0x3e, (byte) 0x80, (byte) 0xd3,
                        (byte) 0xf7, (byte) 0x0e, (byte) 0x09, (byte) 0x0c, (byte) 0x79,
                        (byte) 0xd3, (byte) 0xf8, (byte) 0x06, (byte) 0x21, (byte) 0xcd,
                (byte) 0xb1, (byte) 0x00, (byte) 0xcb, (byte) 0x51, (byte) 0x20, (byte) 0xf1,
                        (byte) 0x15, (byte) 0x20, (byte) 0xf0, (byte) 0x21, (byte) 0xf5,
                        (byte) 0xff, (byte) 0x77, (byte) 0xcb, (byte) 0x7e, (byte) 0x28,
                (byte) 0xfc, (byte) 0x3c, (byte) 0xd3, (byte) 0xf8, (byte) 0x1d, (byte) 0x1d,
                        (byte) 0x3e, (byte) 0x06, (byte) 0xd3, (byte) 0xf8, (byte) 0xcd,
                        (byte) 0xe4, (byte) 0x00, (byte) 0x09, (byte) 0x66, (byte) 0x00,
                (byte) 0x00, (byte) 0x00, (byte) 0x01, (byte) 0x02, (byte) 0x01, (byte) 0x2a,
                        (byte) 0xff, (byte) 0x21, (byte) 0x00, (byte) 0xf0, (byte) 0xdb,
                        (byte) 0x00, (byte) 0x87, (byte) 0x30, (byte) 0xfb, (byte) 0x87,
                (byte) 0xf2, (byte) 0x6b, (byte) 0x00, (byte) 0xed, (byte) 0xa2, (byte) 0x20,
                        (byte) 0xf3, (byte) 0x7c, (byte) 0x1f, (byte) 0x38, (byte) 0xef,
                        (byte) 0x3e, (byte) 0x05, (byte) 0xd3, (byte) 0xf8, (byte) 0xcd,
                (byte) 0xc7, (byte) 0x00, (byte) 0xe6, (byte) 0xcb, (byte) 0xc0, (byte) 0x47,
                        (byte) 0x21, (byte) 0x10, (byte) 0xf0, (byte) 0x24, (byte) 0x86,
                        (byte) 0x25, (byte) 0x86, (byte) 0x2c, (byte) 0x10, (byte) 0xf9,
                (byte) 0x3c, (byte) 0x20, (byte) 0xa0, (byte) 0xe9, (byte) 0x0e, (byte) 0x80,
                        (byte) 0xcd, (byte) 0xdb, (byte) 0x00, (byte) 0x05, (byte) 0x03,
                        (byte) 0x0f, (byte) 0xff, (byte) 0x07, (byte) 0x00, (byte) 0xcd,
                (byte) 0xa5, (byte) 0x00, (byte) 0x06, (byte) 0xc8, (byte) 0x38, (byte) 0x1b,
                        (byte) 0xcd, (byte) 0x44, (byte) 0x00, (byte) 0xcd, (byte) 0x44,
                        (byte) 0x00, (byte) 0x0e, (byte) 0x00, (byte) 0xcd, (byte) 0xdb,
                (byte) 0x00, (byte) 0x03, (byte) 0x0f, (byte) 0x00, (byte) 0x14, (byte) 0xcd,
                        (byte) 0xbd, (byte) 0x00, (byte) 0x30, (byte) 0xfb, (byte) 0x17,
                        (byte) 0x38, (byte) 0xf8, (byte) 0x17, (byte) 0xd8, (byte) 0x06,
                (byte) 0x14, (byte) 0x3e, (byte) 0xb3, (byte) 0xe3, (byte) 0xe3, (byte) 0xe3,
                        (byte) 0xe3, (byte) 0x3d, (byte) 0x20, (byte) 0xf9, (byte) 0x10,
                        (byte) 0xf5, (byte) 0xc9, (byte) 0xdb, (byte) 0xf8, (byte) 0xe6,
                (byte) 0x20, (byte) 0xc8, (byte) 0xcd, (byte) 0xe9, (byte) 0x00, (byte) 0x01,
                        (byte) 0x08, (byte) 0x21, (byte) 0x02, (byte) 0x01, (byte) 0xdb,
                        (byte) 0x00, (byte) 0x87, (byte) 0x30, (byte) 0xfb, (byte) 0x3a,
                (byte) 0x02, (byte) 0x01, (byte) 0xf0, (byte) 0xed, (byte) 0xa2, (byte) 0xe3,
                        (byte) 0xe3, (byte) 0xe3, (byte) 0xe3, (byte) 0x18, (byte) 0xef,
                        (byte) 0xdb, (byte) 0xf8, (byte) 0xe6, (byte) 0x40, (byte) 0x28,
                (byte) 0xfa, (byte) 0x79, (byte) 0xd3, (byte) 0xf7, (byte) 0xcd, (byte) 0xbd,
                        (byte) 0x00, (byte) 0x38, (byte) 0xfb, (byte) 0xe3, (byte) 0x46,
                        (byte) 0x23, (byte) 0xe3, (byte) 0x0e, (byte) 0x01, (byte) 0xe3,
                (byte) 0xdb, (byte) 0x00, (byte) 0x87, (byte) 0x30, (byte) 0xfb, (byte) 0xfa,
                        (byte) 0xfb, (byte) 0x00, (byte) 0x7e, (byte) 0xed, (byte) 0x79,
                        (byte) 0x23, (byte) 0xe3, (byte) 0xe3, (byte) 0xe3, (byte) 0x10,
                (byte) 0xee, (byte) 0xc9, (byte) 0xaf, (byte) 0xd3, (byte) 0xf0, (byte) 0x01,
                        (byte) 0x00, (byte) 0x00, (byte) 0x3e, (byte) 0xd3, (byte) 0x02,
                        (byte) 0x03, (byte) 0x3e, (byte) 0xf8, (byte) 0x02, (byte) 0xaf,
                (byte) 0xc3, (byte) 0x00, (byte) 0x00
            };
}
