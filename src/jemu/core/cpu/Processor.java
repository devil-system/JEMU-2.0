/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Defines common processor execution, cycle accounting and debugger integration.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.core.cpu;

import jemu.core.*;
import jemu.core.breakpoint.*;
import jemu.core.device.*;

public abstract class Processor extends Device {

    // Breakpoint map
    public static final int BREAK_MAP_MASK = 0x1fff;

    // Memory for processor
    protected Device memory;

    // Optional board observers. No board/UI class dependency or memory wrapping.
    private transient volatile java.util.function.ObjLongConsumer[] boardObservers =
            new java.util.function.ObjLongConsumer[0];

    public synchronized void addBoardObserver(java.util.function.ObjLongConsumer<Device> observer) {
        java.util.function.ObjLongConsumer[] next =
                java.util.Arrays.copyOf(boardObservers, boardObservers.length + 1);
        next[next.length - 1] = observer;
        boardObservers = next;
    }

    public synchronized void removeBoardObserver(
            java.util.function.ObjLongConsumer<Device> observer) {
        java.util.List<java.util.function.ObjLongConsumer> next =
                new java.util.ArrayList<java.util.function.ObjLongConsumer>(
                        java.util.Arrays.asList(boardObservers));
        next.remove(observer);
        boardObservers = next.toArray(new java.util.function.ObjLongConsumer[next.size()]);
    }

    @SuppressWarnings("unchecked")
    /** For CPU-specific memory fast paths which bypass the default byte methods. */
    protected final void boardMemoryAccess(int address, boolean write) {
        boardAccess(memory, address, write, false);
    }

    private void boardAccess(Device target, int address, boolean write, boolean port) {
        if (!BoardTelemetry.ENABLED) return;
        java.util.function.ObjLongConsumer[] observers = boardObservers;
        if (observers.length == 0) return;
        long event = (address & 0xffffffffL) | (write ? 1L << 32 : 0) | (port ? 1L << 33 : 0);
        for (java.util.function.ObjLongConsumer observer : observers)
            observer.accept(target, event);
    }

    private void boardPort(DeviceMapping mapping, int port, boolean write) {
        if (BoardTelemetry.ENABLED && boardObservers.length != 0 && mapping.matchesPort(port))
            boardAccess(mapping.getMappedDevice(), port, write, true);
    }

    // Input Devices
    protected DeviceMapping[] inputDevice = new DeviceMapping[0];

    // Output Devices
    protected DeviceMapping[] outputDevice = new DeviceMapping[0];

    // Cycle devices
    protected Device cycleDevice = null;

    public Device getCycleDevice() {
        return cycleDevice;
    }
    // Interrupt device
    protected Device interruptDevice = null;

    // Interrupt mask
    public int interruptPending = 0;

    // Total number of cycles executed
    protected long cycles = 0;

    // Cycles per second of CPU
    protected long cyclesPerSecond;

    // Processor stopped
    protected boolean stopped = false;

    // Breakpoint map
    protected byte[] breakMap = new byte[BREAK_MAP_MASK + 1];

    // Breakpoints list
    protected Breakpoint[] breakPoints = new Breakpoint[0];

    // NEU: Adresse des letzten Breakpoint-Stops (-1 = keiner)
    protected int lastBreakpointAddress = -1;

    // NEU: Flag ob wir gerade vom Breakpoint weitermachen
    protected boolean continuingFromBreakpoint = false;

    public Processor(String type, long cyclesPerSecond) {
        super(type);
        this.cyclesPerSecond = cyclesPerSecond;
    }

    public final void cycle(int count) {
        for (; count > 0; count--) {
            cycle();
        }
    }

    @Override
    public void cycle() {
        cycles++;
        if (cycleDevice != null) {
            cycleDevice.cycle();
        }
    }

    @Override
    public void reset() {
        cycles = 0;
        lastBreakpointAddress = -1;
        continuingFromBreakpoint = false;
    }

    public long getCycles() {
        return cycles;
    }

    public abstract void step();

    public abstract void stepOver();

    public void run() {
        stopped = false;

        // Wenn wir auf einem Breakpoint stehen, erst weitermachen
        prepareRunFromBreakpoint();

        do {
            step();
        } while (!stopped);
    }

    public void runTo(int address) {
        stopped = false;

        // Wenn wir auf einem Breakpoint stehen, erst weitermachen
        prepareRunFromBreakpoint();

        do {
            step();
        } while (!stopped && getProgramCounter() != address);
    }

    /** Bereitet das Weiterlaufen von einem Breakpoint vor */
    protected void prepareRunFromBreakpoint() {
        int pc = getProgramCounter();
        if (lastBreakpointAddress == pc && hasBreakpointAt(pc)) {
            continuingFromBreakpoint = true;
        }
    }

    /** Einzelschritt - berücksichtigt Breakpoint-Situation */
    public void singleStep() {
        // Wenn wir auf dem letzten Breakpoint stehen, einmal überspringen
        int pcBefore = getProgramCounter();
        if (lastBreakpointAddress == pcBefore) {
            continuingFromBreakpoint = true;
        }

        // Stopped-Flag zurücksetzen für einen Schritt
        stopped = false;
        step();

        // FIX 2.14: Nur dann den Continuing-State zurücksetzen, wenn der
        // PC sich tatsächlich verschoben hat. Sonst riskieren wir bei einer
        // 1-Instruction-Schleife (z. B. BRA $) + IRQ-Re-Entry eine doppelte
        // Breakpoint-Auslösung am selben PC.
        int pcAfter = getProgramCounter();
        if (pcAfter != pcBefore) {
            lastBreakpointAddress = -1;
            continuingFromBreakpoint = false;
        }
    }

    public synchronized void stop() {
        stopped = true;
    }

    public boolean isStopped() {
        return stopped;
    }

    public int getPC() {
        return this.getProgramCounter();
    }

    protected int readWord(int address) {
        int lo = readByte(address);
        int hi = readByte((address + 1) & 0xFFFFFF);
        return lo | (hi << 8);
    }

    protected void writeWord(int address, int value) {
        writeByte(address, value & 0xFF);
        writeByte((address + 1) & 0xFFFFFF, (value >> 8) & 0xFF);
    }

    @Override
    public int readByte(int address) {
        boardAccess(memory, address, false, false);
        return memory.readByte(address);
    }

    @Override
    public int writeByte(int address, int value) {
        boardAccess(memory, address, true, false);
        return memory.writeByte(address, value);
    }

    public final int in(int port) {
        int result = 0xff;
        for (int i = 0; i < inputDevice.length; i++) {
            result &= inputDevice[i].readPort(port);
            boardPort(inputDevice[i], port, false);
        }
        return result;
    }

    public final int in16(int port) {
        int result = 0xffff;
        for (int i = 0; i < inputDevice.length; i++) {
            result &= inputDevice[i].readPortWord(port);
            boardPort(inputDevice[i], port, false);
        }
        return result & 0xffff;
    }

    public final int in32(int port) {
        int result = 0xffffffff;
        for (int i = 0; i < inputDevice.length; i++) {
            result &= inputDevice[i].readPortDword(port);
            boardPort(inputDevice[i], port, false);
        }
        return result;
    }

    public final void out(int port, int value) {
        for (int i = 0; i < outputDevice.length; i++) {
            outputDevice[i].writePort(port, value);
            boardPort(outputDevice[i], port, true);
        }
    }

    public final void out16(int port, int value) {
        for (int i = 0; i < outputDevice.length; i++) {
            outputDevice[i].writePortWord(port, value);
            boardPort(outputDevice[i], port, true);
        }
    }

    public final void out32(int port, int value) {
        for (int i = 0; i < outputDevice.length; i++) {
            outputDevice[i].writePortDword(port, value);
            boardPort(outputDevice[i], port, true);
        }
    }

    public final void setMemoryDevice(Device value) {
        memory = value;
    }

    public final Device getMemoryDevice() {
        return memory;
    }

    public final void addInputDeviceMapping(DeviceMapping value) {
        inputDevice = (DeviceMapping[]) Util.arrayInsert(inputDevice, inputDevice.length, 1, value);
    }

    public final void removeInputDeviceMapping(DeviceMapping value) {
        inputDevice = (DeviceMapping[]) Util.arrayDeleteElement(inputDevice, value);
    }

    public final void addOutputDeviceMapping(DeviceMapping value) {
        outputDevice =
                (DeviceMapping[]) Util.arrayInsert(outputDevice, outputDevice.length, 1, value);
    }

    public final void removeOutputDeviceMapping(DeviceMapping value) {
        outputDevice = (DeviceMapping[]) Util.arrayDeleteElement(outputDevice, value);
    }

    public final void setCycleDevice(Device value) {
        cycleDevice = value;
    }

    public final void setInterruptDevice(Device value) {
        interruptDevice = value;
    }

    @Override
    public void setInterrupt(int mask) {
        interruptPending |= mask;
    }

    @Override
    public void clearInterrupt(int mask) {
        interruptPending &= ~mask;
    }

    public abstract String getState();

    public abstract int getProgramCounter();

    public long getCyclesPerSecond() {
        return cyclesPerSecond;
    }

    public void setCyclesPerSecond(long value) {
        cyclesPerSecond = value;
    }

    // =====================================================
    // Breakpoint-Management
    // =====================================================
    /** Fügt einen Breakpoint hinzu */
    public void addBreakpoint(Breakpoint bp) {
        Breakpoint[] newArray = new Breakpoint[breakPoints.length + 1];
        System.arraycopy(breakPoints, 0, newArray, 0, breakPoints.length);
        newArray[breakPoints.length] = bp;
        breakPoints = newArray;

        int index = bp.address & BREAK_MAP_MASK;
        breakMap[index] = (byte) (breakMap[index] + 1);
    }

    /** Entfernt einen Breakpoint */
    public void removeBreakpoint(Breakpoint bp) {
        int index = -1;
        for (int i = 0; i < breakPoints.length; i++) {
            if (breakPoints[i] == bp) {
                index = i;
                break;
            }
        }

        if (index >= 0) {
            Breakpoint[] newArray = new Breakpoint[breakPoints.length - 1];

            if (index > 0) {
                System.arraycopy(breakPoints, 0, newArray, 0, index);
            }

            if (index < breakPoints.length - 1) {
                System.arraycopy(
                        breakPoints, index + 1, newArray, index, breakPoints.length - index - 1);
            }

            breakPoints = newArray;

            int mapIndex = bp.address & BREAK_MAP_MASK;
            if (breakMap[mapIndex] > 0) {
                breakMap[mapIndex] = (byte) (breakMap[mapIndex] - 1);
            }

            // Wenn der entfernte Breakpoint der letzte war, zurücksetzen
            if (bp.address == lastBreakpointAddress) {
                lastBreakpointAddress = -1;
            }
        }
    }

    /** Entfernt alle Breakpoints */
    public void removeAllBreakpoints() {
        breakPoints = new Breakpoint[0];
        for (int i = 0; i < breakMap.length; i++) {
            breakMap[i] = 0;
        }
        lastBreakpointAddress = -1;
    }

    /** Gibt alle Breakpoints zurück */
    public Breakpoint[] getBreakpoints() {
        return breakPoints;
    }

    /** Prüft ob an einer Adresse ein User-Breakpoint existiert */
    public boolean hasBreakpointAt(int address) {
        if (breakMap[address & BREAK_MAP_MASK] == 0) {
            return false;
        }

        for (int i = 0; i < breakPoints.length; i++) {
            if (breakPoints[i].address == address && (breakPoints[i].type & Breakpoint.USER) != 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * Prüft ob an der Adresse ein Breakpoint ist und stoppt ggf. Gibt true zurück wenn gestoppt
     * wurde.
     */
    protected boolean checkBreakpoint(int address) {
        // Schneller Check über breakMap
        if (breakMap[address & BREAK_MAP_MASK] == 0) {
            return false;
        }

        // Wenn wir gerade vom Breakpoint weitermachen, einmal überspringen
        if (continuingFromBreakpoint && address == lastBreakpointAddress) {
            continuingFromBreakpoint = false;
            lastBreakpointAddress = -1;
            return false;
        }

        // Detaillierter Check
        for (int i = 0; i < breakPoints.length; i++) {
            Breakpoint bp = breakPoints[i];
            if (bp.address == address && (bp.type & Breakpoint.USER) != 0) {
                if (bp.testCondition()) {
                    stopped = true;
                    lastBreakpointAddress = address;
                    return true;
                }
            }
        }
        return false;
    }
}
