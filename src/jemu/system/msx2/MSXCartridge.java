/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Loads cartridge media and handles cartridge mapping for MSX2.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.msx2;

/** Interface für alle MSX Cartridge-Typen */
public interface MSXCartridge {

    int read(int address);

    void write(int address, int value);

    void reset();

    String getTypeName();
}
