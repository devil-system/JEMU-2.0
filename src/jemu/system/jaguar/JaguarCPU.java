/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Java multi-processor scheduler adapter.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.jaguar;

import jemu.core.cpu.Processor;
/** Java multi-processor scheduler adapter. Debug step advances one video field. */
final class JaguarCPU extends Processor {
    private final Jaguar host;
    private volatile boolean halt;

    JaguarCPU(Jaguar host) {
        super("Jaguar 68000/GPU/DSP scheduler", 13295453);
        this.host = host;
    }

    public void run() {
        halt = false;
        stopped = false;
        host.resumeTiming();
        while (!halt) step();
    }

    public synchronized void stop() {
        halt = true;
        super.stop();
    }

    public void step() {
        host.advance();
    }

    public void stepOver() {
        step();
    }

    void elapsed() {
        cycles += (cyclesPerSecond * 1000L) / Math.max(1, host.machine.fps());
    }

    public int getProgramCounter() {
        return host.machine.pc();
    }

    public String getState() {
        return String.format(
                "68000 PC=%06X\nJava Jaguar GPU/DSP/OP/blitter scheduler; step = one field",
                getProgramCounter());
    }
}
