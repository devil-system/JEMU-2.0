/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Defines the Amiga Memory Bank contract used by emulator components for Amiga
 *               500.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.a500;

interface AmigaMemoryBank {
    int readByte(int address);

    void writeByte(int address, int value);
}
