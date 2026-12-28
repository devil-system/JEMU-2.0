/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Generates audio and sound-channel state for Super Nintendo.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

// ============================================================================
//  SNESAPU.java
//
//  Super Nintendo Entertainment System (SNES) - Audio Processing Unit (APU)
//
//  Emulates the complete SNES APU subsystem, consisting of:
//    - Sony SPC700 8-bit CPU running at ~1.024 MHz
//    - Sony S-DSP digital signal processor (8-voice BRR synthesis, 32 kHz)
//    - 64 KB Audio RAM (ARAM) shared between SPC700 and S-DSP
//    - 64-byte IPL Boot ROM mapped at $FFC0-$FFFF
//    - 3 hardware timers (T0/T1 at 8 kHz, T2 at 64 kHz)
//    - 4-byte bidirectional communication port with the main 65C816 CPU
//
//  Timing reference (all frequencies exact):
//    Master clock:  21.477272 MHz (NTSC) / 21.281370 MHz (PAL)
//    SPC700 clock:   1.024000 MHz  = master / ~20.97
//    Timer 0/1:          8 kHz     = SPC / 128
//    Timer 2:           64 kHz     = SPC / 16
//    DSP sample rate:   32 kHz     = SPC / 32
//
//  @author Devil-System
// ============================================================================
package jemu.system.snes;

import jemu.core.device.*;
import jemu.core.device.sound.*;

public class SNESAPU extends Device
        implements jemu.core.device.RegisterBusActivity.Source,
                jemu.core.device.VideoBusActivity.Source {
    private final transient jemu.core.device.VideoBusActivity audioMemoryActivity =
            new jemu.core.device.VideoBusActivity();

    public jemu.core.device.VideoBusActivity getVideoBusActivity() {
        return audioMemoryActivity;
    }

    private final transient jemu.core.device.RegisterBusActivity boardRegisters =
            new jemu.core.device.RegisterBusActivity();

    public jemu.core.device.RegisterBusActivity getRegisterBusActivity() {
        return boardRegisters;
    }

    // Reference to the parent SNES system
    protected SNES snes;

    // 64 KB Audio RAM — shared between SPC700 and S-DSP
    protected byte[] aram = new byte[0x10000];

    // SPC700 CPU and S-DSP sub-components
    protected SPC700 spc;
    protected SNESDSP dsp;

    // Audio output interface
    protected SoundPlayer player;

    // ====================================================================
    //  Bidirectional communication ports between main CPU and SPC700.
    //  cpuToPorts[]: main CPU writes here ($2140-$2143), SPC reads at $F4-$F7
    //  spcToPorts[]: SPC writes here ($F4-$F7), main CPU reads at $2140-$2143
    // ====================================================================
    protected int[] cpuToPorts = new int[4];
    protected int[] spcToPorts = new int[4];

    // ====================================================================
    //  Hardware timers.
    //  Timer 0 and 1: 8 kHz base rate (SPC clock / 128)
    //  Timer 2:      64 kHz base rate (SPC clock / 16)
    //  Each timer has an 8-bit target, an internal counter, and a 4-bit
    //  output counter that saturates at 15 and is cleared on read.
    // ====================================================================
    protected int[] timerTarget = new int[3];
    protected int[] timerCounter = new int[3];
    protected int[] timerOutput = new int[3];
    protected boolean[] timerEnabled = new boolean[3];

    // Prescale counters — counted in SPC700 clock cycles
    protected int timer01Prescale = 0; // fires every 128 SPC clocks (8 kHz)
    protected int timer2Prescale = 0; // fires every 16 SPC clocks  (64 kHz)

    // DSP sample generation timing
    protected int dspCycleCount = 0;
    protected static final int DSP_CYCLES_PER_SAMPLE = 32; // 32 kHz = SPC / 32

    // DSP register address latch (written via $F2, data accessed at $F3)
    protected int dspAddress = 0;

    // Boot ROM control — when enabled, IPL ROM overlays ARAM at $FFC0-$FFFF
    protected boolean bootROMEnabled = true;
    protected int controlReg = 0x80;

    // SPC700 sleep state — set by SLEEP opcode, cleared when a timer fires
    protected boolean spcSleeping = false;

    // A write to SPC CONTROL ($F1) with bits 4/5 clears the CPU-to-SPC
    // latches.  Writes from the 65C816 during that same APU clock must be
    // discarded, not accepted after the clear.  Sound upload drivers rely on
    // this edge behaviour.
    protected boolean port01Reset = false;
    protected boolean port23Reset = false;

    // JEMU's SPC core executes an opcode atomically, whereas the real SPC700
    // performs every $F0-$FF I/O write on that opcode's final bus clock.
    // Preserve that edge explicitly for ports, control, timers and DSP I/O.
    protected final int[] pendingSPCAddresses = new int[4];
    protected final int[] pendingSPCValues = new int[4];
    protected int pendingSPCWriteCount;

    protected boolean debug = false;

    // ====================================================================
    //  IPL Boot ROM — 64 bytes of read-only firmware mapped at $FFC0-$FFFF.
    //  This tiny program handles the initial SPC700<->CPU handshake and
    //  transfers the first audio program from the main CPU into ARAM.
    // ====================================================================
    protected static final int[] IPL_ROM = {
        0xCD, 0xEF, 0xBD, 0xE8, 0x00, 0xC6, 0x1D, 0xD0,
        0xFC, 0x8F, 0xAA, 0xF4, 0x8F, 0xBB, 0xF5, 0x78,
        0xCC, 0xF4, 0xD0, 0xFB, 0x2F, 0x19, 0xEB, 0xF4,
        0xD0, 0xFC, 0x7E, 0xF4, 0xD0, 0x0B, 0xE4, 0xF5,
        0xCB, 0xF4, 0xD7, 0x00, 0xFC, 0xD0, 0xF3, 0xAB,
        0x01, 0x10, 0xEF, 0x7E, 0xF4, 0x10, 0xEB, 0xBA,
        0xF6, 0xDA, 0x00, 0xBA, 0xF4, 0xC4, 0xF4, 0xDD,
        0x5D, 0xD0, 0xDB, 0x1F, 0x00, 0x00, 0xC0, 0xFF
    };

    // ====================================================================
    //  Constructor — creates the SPC700 CPU, S-DSP, and audio output
    // ====================================================================
    public SNESAPU(SNES snes) {
        super("SNES APU");
        this.snes = snes;

        spc = new SPC700(this);
        dsp = new SNESDSP(this);

        player = SoundUtil.getSoundPlayer(true);
        if (player != null) {
            player.setFormat(SoundUtil.UPCM8);
        }
    }

    // Returns the audio output player (may be null if sound is unavailable)
    public SoundPlayer getSoundPlayer() {
        return player;
    }

    // ====================================================================
    //  Reset — returns the entire APU subsystem to its power-on state.
    //  Clears ARAM, resets all timers, ports,
    //  and re-initialises the SPC700 and S-DSP.
    // ====================================================================
    @Override
    public void reset() {
        // Clear all 64 KB of Audio RAM
        for (int i = 0; i < aram.length; i++) {
            aram[i] = 0;
        }

        // The IPL is a ROM overlay selected by spcReadByte() while $F1.7 is
        // set, not an ARAM initialization image.  Leaving a copy here makes
        // stale boot code reappear after a game unmaps the overlay.

        // Reset communication ports
        for (int i = 0; i < 4; i++) {
            cpuToPorts[i] = 0;
            spcToPorts[i] = 0;
        }

        // Reset all three timers
        for (int i = 0; i < 3; i++) {
            timerTarget[i] = 0;
            timerCounter[i] = 0;
            timerOutput[i] = 0;
            timerEnabled[i] = false;
        }

        timer01Prescale = 0;
        timer2Prescale = 0;
        dspCycleCount = 0;
        bootROMEnabled = true;
        controlReg = 0x80;
        dspAddress = 0;
        spcSleeping = false;
        port01Reset = false;
        port23Reset = false;
        pendingSPCWriteCount = 0;
        spc.reset();
        dsp.reset();

        System.out.printf("APU Reset - SPC700 PC=$%04X%n", spc.getPC());
    }

    // ====================================================================
    //  Main CPU <-> APU port access ($2140-$2143)
    //
    //  These four ports are the only communication channel between the
    //  main 65C816 CPU and the SPC700. Each side has its own set of
    //  latches, so reads and writes do not collide.
    // ====================================================================
    /**
     * Main CPU reads $2140-$2143 — returns the value last written by the SPC700 to its output port
     * registers ($F4-$F7).
     */
    public int readPort(int port) {
        boardRegisters.transfer(1);
        return spcToPorts[port & 3];
    }

    /**
     * Main CPU writes $2140-$2143 — the value becomes readable by the SPC700 at its input port
     * registers ($F4-$F7).
     */
    public void writePort(int port, int value) {
        boardRegisters.transfer(-1);
        int index = port & 3;
        if ((index < 2 && port01Reset) || (index >= 2 && port23Reset)) {
            return;
        }
        cpuToPorts[index] = value & 0xFF;
    }

    // ====================================================================
    //  SPC700 memory bus — byte-level read/write access to the 64 KB
    //  address space, including ARAM, I/O registers ($F0-$FF), and the
    //  IPL Boot ROM overlay at $FFC0-$FFFF.
    // ====================================================================
    /**
     * SPC700 reads a byte from its address space. I/O registers at $F0-$FF are handled specially;
     * the IPL ROM overlays ARAM at $FFC0-$FFFF when the boot ROM enable flag is set.
     */
    public int spcReadByte(int address) {
        address &= 0xFFFF;

        if (address >= 0xF0 && address <= 0xFF) {
            return readSPCRegister(address);
        }

        if (address >= 0xFFC0 && bootROMEnabled) {
            return IPL_ROM[address - 0xFFC0] & 0xFF;
        }

        audioMemoryActivity.transfer(1);
        return aram[address] & 0xFF;
    }

    /**
     * SPC700 writes a byte to its address space. I/O registers at $F0-$FF are intercepted; all
     * other writes (including $FFC0-$FFFF) go directly to ARAM.
     */
    public void spcWriteByte(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;

        if (address >= 0xF0 && address <= 0xFF) {
            queueSPCRegisterWrite(address, value);
            return;
        }

        audioMemoryActivity.transfer(-1);
        aram[address] = (byte) value;
    }

    // ====================================================================
    //  SPC700 I/O register read ($F0-$FF)
    //
    //  Handles the memory-mapped I/O region visible to the SPC700:
    //    $F0       TEST register (returns fixed value)
    //    $F1       CONTROL (write-only)
    //    $F2/$F3   DSP address/data port
    //    $F4-$F7   CPU-to-SPC input ports
    //    $F8/$F9   General-purpose RAM latches
    //    $FA-$FC   Timer targets (write-only)
    //    $FD-$FF   Timer output counters (4-bit, read-and-clear)
    // ====================================================================
    protected int readSPCRegister(int address) {
        switch (address) {
            case 0xF0:
                return 0x0A;

            case 0xF1:
                return 0;

            case 0xF2:
                return dspAddress & 0xFF;

            case 0xF3:
                return dsp.read(dspAddress & 0x7F);

                // Input ports — SPC reads what the main CPU wrote
            case 0xF4:
                return cpuToPorts[0];
            case 0xF5:
                return cpuToPorts[1];
            case 0xF6:
                return cpuToPorts[2];
            case 0xF7:
                return cpuToPorts[3];

                // General-purpose RAM-backed I/O latches
            case 0xF8:
                return aram[0xF8] & 0xFF;
            case 0xF9:
                return aram[0xF9] & 0xFF;

                // Timer target registers are write-only
            case 0xFA:
            case 0xFB:
            case 0xFC:
                return 0;

                // Timer output counters — reading clears the counter
            case 0xFD:
                {
                    int v = timerOutput[0] & 0x0F;
                    timerOutput[0] = 0;
                    return v;
                }
            case 0xFE:
                {
                    int v = timerOutput[1] & 0x0F;
                    timerOutput[1] = 0;
                    return v;
                }
            case 0xFF:
                {
                    int v = timerOutput[2] & 0x0F;
                    timerOutput[2] = 0;
                    return v;
                }
        }
        return 0;
    }

    // ====================================================================
    //  SPC700 I/O register write ($F0-$FF)
    //
    //  Notable side effects:
    //    $F1 (CONTROL) — enables/disables timers, can reset input ports,
    //                     and controls the IPL ROM overlay.
    //    $F3 (DSP data) — forwards the write to the S-DSP.
    //    $F4-$F7        — writes to the SPC-to-CPU output ports.
    //    $FA-$FC        — sets the 8-bit target for each timer.
    // ====================================================================
    protected void writeSPCRegister(int address, int value) {
        switch (address) {
            case 0xF0: // TEST — hardware test register, ignored in emulation
                break;

            case 0xF1:
                { // CONTROL
                    controlReg = value;

                    // Bits 0-2: Timer enable — re-enabling a timer resets its counters
                    for (int t = 0; t < 3; t++) {
                        boolean wasEnabled = timerEnabled[t];
                        timerEnabled[t] = (value & (1 << t)) != 0;
                        if (!wasEnabled && timerEnabled[t]) {
                            timerCounter[t] = 0;
                            timerOutput[t] = 0;
                        }
                    }

                    // Bit 4: Clear CPU-to-SPC input ports 0 and 1
                    if ((value & 0x10) != 0) {
                        cpuToPorts[0] = 0;
                        cpuToPorts[1] = 0;
                        port01Reset = true;
                    }
                    // Bit 5: Clear CPU-to-SPC input ports 2 and 3
                    if ((value & 0x20) != 0) {
                        cpuToPorts[2] = 0;
                        cpuToPorts[3] = 0;
                        port23Reset = true;
                    }

                    // Bit 7: IPL Boot ROM enable/disable
                    bootROMEnabled = (value & 0x80) != 0;
                    break;
                }

            case 0xF2: // DSP address latch
                dspAddress = value & 0xFF;
                break;

            case 0xF3: // DSP data port — writes to upper half ($80+) are ignored
                if ((dspAddress & 0x80) == 0) {
                    dsp.write(dspAddress & 0x7F, value);
                }
                break;

                // Output ports — SPC writes here, main CPU reads at $2140-$2143
            case 0xF4:
                spcToPorts[0] = value;
                break;
            case 0xF5:
                spcToPorts[1] = value;
                break;
            case 0xF6:
                spcToPorts[2] = value;
                break;
            case 0xF7:
                spcToPorts[3] = value;
                break;

                // General-purpose RAM-backed I/O latches
            case 0xF8:
                aram[0xF8] = (byte) value;
                break;
            case 0xF9:
                aram[0xF9] = (byte) value;
                break;

                // Timer target values (a value of 0 is interpreted as 256)
            case 0xFA:
                timerTarget[0] = value;
                break;
            case 0xFB:
                timerTarget[1] = value;
                break;
            case 0xFC:
                timerTarget[2] = value;
                break;

            default:
                audioMemoryActivity.transfer(-1);
                aram[address] = (byte) value;
                break;
        }
    }

    // ====================================================================
    //  Timing — spcCycle() is called once per SPC700 clock cycle.
    //
    //  The caller (SNES.syncSPC700) accumulates the correct number of
    //  SPC cycles proportional to master-clock cycles elapsed. Each call
    //  executes one SPC700 instruction cycle, advances the three timer
    //  prescalers, and triggers DSP sample generation at 32 kHz.
    // ====================================================================
    /** Execute one SPC700 clock cycle and advance all APU timing. */
    public void spcCycle() {
        // Reset latches last for the remainder of exactly one APU clock.
        // Clear the previous clock's markers immediately before executing the
        // next SPC instruction, as on hardware.
        port01Reset = false;
        port23Reset = false;

        // Run the SPC700 unless it is halted by a SLEEP instruction
        if (!spcSleeping) {
            spc.executeCycles(1);
            // MOVW and the 16-bit memory operations can issue two I/O writes.
            // The first bus write occurs one SPC clock before the final one.
            if (spc.cyclesRemaining == 1 && pendingSPCWriteCount > 1) {
                applyNextPendingSPCRegisterWrite();
            }
            if (spc.cyclesRemaining == 0) {
                applyPendingSPCRegisterWrites();
            }
        }

        // --- Timer 2: 64 kHz (prescale = 16 SPC clocks) ---
        timer2Prescale++;
        if (timer2Prescale >= 16) {
            timer2Prescale = 0;
            boolean ticked = tickTimer(2);
            if (ticked && spcSleeping) {
                spcSleeping = false;
            }
        }

        // --- Timers 0 and 1: 8 kHz (prescale = 128 SPC clocks) ---
        timer01Prescale++;
        if (timer01Prescale >= 128) {
            timer01Prescale = 0;
            boolean t0 = tickTimer(0);
            boolean t1 = tickTimer(1);
            if ((t0 || t1) && spcSleeping) {
                spcSleeping = false;
            }
        }

        // --- S-DSP: 32 kHz (one sample every 32 SPC clocks) ---
        dspCycleCount++;
        if (dspCycleCount >= DSP_CYCLES_PER_SAMPLE) {
            dspCycleCount = 0;
            dsp.generateSample();
        }
    }

    private void applyPendingSPCRegisterWrites() {
        for (int i = 0; i < pendingSPCWriteCount; i++) {
            writeSPCRegister(pendingSPCAddresses[i], pendingSPCValues[i]);
        }
        pendingSPCWriteCount = 0;
    }

    private void applyNextPendingSPCRegisterWrite() {
        writeSPCRegister(pendingSPCAddresses[0], pendingSPCValues[0]);
        for (int i = 1; i < pendingSPCWriteCount; i++) {
            pendingSPCAddresses[i - 1] = pendingSPCAddresses[i];
            pendingSPCValues[i - 1] = pendingSPCValues[i];
        }
        pendingSPCWriteCount--;
    }

    private void queueSPCRegisterWrite(int address, int value) {
        // The SPC700 has at most two bus writes in one opcode (e.g. MOVW),
        // but keep headroom for compound operations and preserve their order.
        if (pendingSPCWriteCount == pendingSPCAddresses.length) {
            applyPendingSPCRegisterWrites();
        }
        pendingSPCAddresses[pendingSPCWriteCount] = address;
        pendingSPCValues[pendingSPCWriteCount] = value;
        pendingSPCWriteCount++;
    }

    /**
     * Advances one timer by one tick. If the internal counter reaches the target value, the 4-bit
     * output counter is incremented (wrapping at 15) and the method returns true — useful for
     * waking a sleeping SPC700 from a SLEEP instruction.
     */
    protected boolean tickTimer(int timer) {
        if (!timerEnabled[timer]) {
            return false;
        }

        timerCounter[timer]++;
        int target = timerTarget[timer];
        if (target == 0) {
            target = 256; // target of 0 means 256
        }
        if (timerCounter[timer] >= target) {
            timerCounter[timer] = 0;
            timerOutput[timer] = (timerOutput[timer] + 1) & 0x0F;
            return true;
        }
        return false;
    }

    /**
     * Called by the SPC700 when it executes the SLEEP opcode ($EF). The CPU halts until a timer
     * fires and wakes it.
     */
    public void spcSleep() {
        spcSleeping = true;
    }

    // ====================================================================
    //  Audio output — converts the S-DSP's 16-bit stereo sample to
    //  unsigned 8-bit PCM and sends it to the host sound system.
    // ====================================================================
    public void writeAudio() {
        if (player == null) {
            return;
        }

        int[] sample = dsp.getOutputSample();

        // Apply a small gain boost (1-bit left shift) before conversion
        int left = clamp16(sample[0] << 1);
        int right = clamp16(sample[1] << 1);

        // Convert signed 16-bit to unsigned 8-bit (UPCM8 format)
        int l = ((left >> 8) ^ 0x80) & 0xFF;
        int r = ((right >> 8) ^ 0x80) & 0xFF;

        player.writeStereo(l, r);
    }

    // Clamps a value to the signed 16-bit range [-32768, +32767]
    private static int clamp16(int v) {
        return v > 32767 ? 32767 : v < -32768 ? -32768 : v;
    }

    // ====================================================================
    //  Public accessors for ARAM (used by the S-DSP to read sample data
    //  and echo buffer contents)
    // ====================================================================
    /** Reads a single byte from Audio RAM */
    public int readARAM(int address) {
        return aram[address & 0xFFFF] & 0xFF;
    }

    /** Returns a direct reference to the 64 KB ARAM array */
    public byte[] getARAM() {
        return aram;
    }

    /** Enables or disables debug output on all APU sub-components */
    public void setDebug(boolean d) {
        this.debug = d;
        spc.setDebug(d);
        dsp.setDebug(d);
    }
}
