/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Contract between shared custom chips and a concrete Amiga model.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import jemu.core.cpu.Processor;

/**
 * Contract between shared custom chips and a concrete Amiga model.
 *
 * <p>It deliberately contains only wiring that Agnus, Denise, Paula, CIA, Gary and state handling
 * need. CPU generation, memory sizes and model UI remain with the respective machine classes.
 */
interface AmigaMachine {
    int CHIPSET_CLOCK = 7_093_790;
    int AUDIO_TEST = 0x40000000;

    Processor getProcessor();

    Gary getGary();

    AmigaChipset getChipset();

    Paula getPaula();

    AmigaFloppyDrive[] getFloppies();

    AmigaModel getAmigaModel();

    void setOverlay(boolean enabled);

    int readCIA(int address);

    int readCIAWord(int address);

    void writeCIA(int address, int value);

    void writeCIAWord(int address, int value);

    void requestCiaInterrupt(boolean ciaAInterrupt);

    void requestDiskIndexInterrupt();

    void updateInterrupts();

    void updateHardwareInterrupts();

    void dispatchReplayKey(int key, int keyLocation, boolean pressed);

    void restoreFloppyPaths(String[] paths);

    void rebaseHostTimingAfterStateRestore();

    void saveSlotState(int slot) throws java.io.IOException;

    void driveIndicatorsChanged();

    void handleHdfNative(int command);
}
