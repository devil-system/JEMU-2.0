/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      DRAM reads share alternate clock slots with video; writes do not wait.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cobra2;

import jemu.core.cpu.Z80;
/** DRAM reads share alternate clock slots with video; writes do not wait. */
public final class Cobra2CPU extends Z80 {
    private Cobra2Memory memoryMap;
    private boolean dramRead;
    private long waitStates;

    public Cobra2CPU() {
        super(3500000);
    }

    public void setMemoryMap(Cobra2Memory value) {
        memoryMap = value;
    }

    public long getWaitStates() {
        return waitStates;
    }

    @Override
    public void reset() {
        super.reset();
        dramRead = false;
        waitStates = 0;
    }

    @Override
    protected boolean waitAsserted() {
        boolean slot = dramRead && (getCycles() & 1) != 0;
        if (slot) waitStates++;
        return super.waitAsserted() || slot;
    }

    @Override
    protected int fetchOpCode() {
        dramRead = memoryMap != null && memoryMap.isDRAMRead(getPC());
        try {
            return super.fetchOpCode();
        } finally {
            dramRead = false;
        }
    }

    @Override
    protected int fetchByte() {
        dramRead = memoryMap != null && memoryMap.isDRAMRead(getPC());
        try {
            return super.fetchByte();
        } finally {
            dramRead = false;
        }
    }

    @Override
    protected int readMemory(int address) {
        dramRead = memoryMap != null && memoryMap.isDRAMRead(address);
        try {
            return super.readMemory(address);
        } finally {
            dramRead = false;
        }
    }
}
