/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      The Oric ROM routine addresses needed by the emulator.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.oric;

/**
 * The Oric ROM routine addresses needed by the emulator. Different ROMs (BASIC 1.0 on the Oric-1,
 * BASIC 1.1 on the Atmos) place the same public entry points at different addresses, so these
 * constants let the tape quick-load traps and the BASIC auto-start work on either machine.
 *
 * <p>The values match the addresses published in the Oric technical manual and used by the
 * reference JOric emulator.
 */
public enum OricRomType {

    /** Oric Atmos - BASIC 1.1 (default). */
    ATMOS(0xC592, 0xE6C9, 0xE735, 0x027F, 0x0293, 0x02A7, 0xE65E, 0xE75E, 0x024D, 0xE6FB),
    /** Oric-1 - BASIC 1.0. */
    ORIC1(0xC5A2, 0xE630, 0xE696, 0x0035, 0x0049, 0x005D, 0xE5C6, 0xE6BE, 0x0067, 0xE65D),
    /** Unknown ROM - no tape traps are installed. */
    CUSTOM(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
    /** ROM deliberately disabled (RAM only). */
    DISABLED(0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

    private final int addressOfInputLineFromKeyboard;
    private final int addressOfReadByteFromTape;
    private final int addressOfGetInSyncWithTapeData;
    private final int addressOfFileToLoadFromTape;
    private final int addressOfFileLoadedFromTape;
    private final int addressOfTapeHeader;
    private final int addressOfOutputByteToTape;
    private final int addressOfOutputTapeLeader;
    private final int addressOfTapeSpeed;
    private final int addressOfRTS;

    OricRomType(
            int addrInputLine,
            int addrReadTape,
            int addrInSyncTape,
            int addrFileToLoad,
            int addrFileLoaded,
            int addrTapeHeader,
            int addrOutputByte,
            int addrOutputLeader,
            int addrTapeSpeed,
            int addrRTS) {
        this.addressOfInputLineFromKeyboard = addrInputLine;
        this.addressOfReadByteFromTape = addrReadTape;
        this.addressOfGetInSyncWithTapeData = addrInSyncTape;
        this.addressOfFileToLoadFromTape = addrFileToLoad;
        this.addressOfFileLoadedFromTape = addrFileLoaded;
        this.addressOfTapeHeader = addrTapeHeader;
        this.addressOfOutputByteToTape = addrOutputByte;
        this.addressOfOutputTapeLeader = addrOutputLeader;
        this.addressOfTapeSpeed = addrTapeSpeed;
        this.addressOfRTS = addrRTS;
    }

    public int getAddressOfInputLineFromKeyboard() {
        return addressOfInputLineFromKeyboard;
    }

    public int getAddressOfReadByteFromTape() {
        return addressOfReadByteFromTape;
    }

    public int getAddressOfGetInSyncWithTapeData() {
        return addressOfGetInSyncWithTapeData;
    }

    public int getAddressOfFileToLoadFromTape() {
        return addressOfFileToLoadFromTape;
    }

    public int getAddressOfFileLoadedFromTape() {
        return addressOfFileLoadedFromTape;
    }

    public int getAddressOfTapeHeader() {
        return addressOfTapeHeader;
    }

    public int getAddressOfOutputByteToTape() {
        return addressOfOutputByteToTape;
    }

    public int getAddressOfOutputTapeLeader() {
        return addressOfOutputTapeLeader;
    }

    public int getAddressOfTapeSpeed() {
        return addressOfTapeSpeed;
    }

    public int getAddressOfRTS() {
        return addressOfRTS;
    }
}
