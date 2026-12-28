/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      CPCTapeDrive - CDT tape deck emulator for the Amstrad CPC.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import java.awt.BorderLayout;
import java.awt.Window;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import jemu.ui.Display;

/**
 * CPCTapeDrive - CDT tape deck emulator for the Amstrad CPC.
 *
 * <p>Decodes CDT block types and feeds a pulse queue that is consumed one CPC machine cycle (1 µs @
 * 4 MHz) at a time via cycle().
 *
 * <p>Timing reference: CDT2WAV by Tomaz Kac.
 */
public class CPCTapeDrive {

    // ================================================================
    // CONSTANTS
    // ================================================================

    /** Magic bytes at the start of every valid CDT file. */
    private static final byte[] CDT_HEADER = {'Z', 'X', 'T', 'a', 'p', 'e', '!', 0x1A};

    /** ZX Spectrum clock used as the CDT timing reference (T-states/s). */
    private static final double ZX_FREQ = 3_500_000.0;

    /**
     * CPC machine cycles per second. cycle() is called once per µs (= once per 4 Z80 clocks @ 4
     * MHz).
     */
    private static final long CYCLES_PER_SECOND = 1_000_000L;

    /** Conversion ratio: CPC cycles per ZX T-state. */
    private final double tStateToCycleRatio = CYCLES_PER_SECOND / ZX_FREQ;

    /** Minimum number of pulses kept in the queue before re-filling. */
    private static final int PULSE_BUFFER_MIN = 4096;

    /** Initial capacity of the pulse ring buffer. */
    private static final int PULSE_BUFFER_SIZE = 131072;

    // ================================================================
    // CDT DATA
    // ================================================================

    private byte[] data; // raw CDT bytes
    private int[] blockStart; // byte offset of each block
    private int numBlocks; // total number of blocks

    // ================================================================
    // TAPE STATE
    // ================================================================

    private boolean motorOn = false;
    private boolean tapeLoaded = false;
    private boolean tapeEnded = false;

    /** Bit 7 of CPC port 0xF4BB / PPI port B – the tape input bit. */
    private int portBBit = 0x00;

    /** Current amplitude for edge generation (true = high). */
    private boolean ampHigh = false;

    // ================================================================
    // PULSE RING BUFFER
    // ================================================================

    private long[] pulseCycles; // duration of each pulse in CPC cycles
    private int[] pulseLevel; // signal level of each pulse (0 or 1)
    private int pulseHead;
    private int pulseTail;
    private int pulseCapacity;

    private long pulseCyclesLeft = 0; // cycles remaining for current pulse
    private int currentPulseLevel = 0;
    private int currentBlock = 0;

    // ================================================================
    // CONTROL-FLOW BLOCK STATE
    // ================================================================

    private int loopStartBlock = 0; // first block inside the current loop
    private int loopCount = 0; // remaining loop iterations
    private int callPosBlock = 0; // block index of the 0x26 (Call Sequence) block
    private int callNum = 0; // total number of calls in sequence
    private int callCur = 0; // calls executed so far

    // ================================================================
    // REFERENCES
    // ================================================================

    CPCTapeDriveControls control;
    CPC cpc;
    JFrame frame;

    // ================================================================
    // CONSTRUCTOR
    // ================================================================

    public CPCTapeDrive(CPC cpc) {
        this.cpc = cpc;

        // Initialise pulse ring buffer
        pulseCapacity = PULSE_BUFFER_SIZE;
        pulseCycles = new long[pulseCapacity];
        pulseLevel = new int[pulseCapacity];
        pulseHead = pulseTail = 0;

        // Create and show the tape control panel
        // The common cassette dialog is opened lazily after insertion.
    }

    public void remove() {
        if (frame != null) {
            // Alle ComponentListener entfernen (verhindert Memory Leaks)
            Window mainWindow = cpc.getDisplay().getFrame();
            if (mainWindow != null) {
                for (java.awt.event.ComponentListener cl : mainWindow.getComponentListeners()) {
                    mainWindow.removeComponentListener(cl);
                }
            }

            // Inhalt leeren
            frame.getContentPane().removeAll();

            // Frame zerstören und Ressourcen freigeben
            frame.dispose();

            // Referenz auf null setzen (ermöglicht GC + Reset für openWindow())
            frame = null;
        }
    }

    public void openWindow() {
        if (!java.awt.GraphicsEnvironment.isHeadless())
            javax.swing.SwingUtilities.invokeLater(() -> jemu.ui.TapeControlsDialog.show(cpc));
    }

    private boolean transportPaused;

    public boolean isTransportPaused() {
        return transportPaused;
    }

    public void setTransportPaused(boolean value) {
        transportPaused = value;
        if (value) {
            portBBit = 0;
            cpc.tapeAudioLevel = 0;
        }
    }

    private String imageName = "";

    public String getImageName() {
        return imageName;
    }

    // ================================================================
    // PUBLIC API
    // ================================================================

    /**
     * Loads a CDT image into the drive.
     *
     * @param cdtData raw CDT file bytes
     * @param fileName path shown in the UI
     * @return true if the image was accepted and loaded
     */
    public boolean load(byte[] cdtData, String fileName) {
        if (cdtData == null || cdtData.length < 10) return false;

        // Verify CDT magic header
        for (int i = 0; i < CDT_HEADER.length; i++) {
            if (cdtData[i] != CDT_HEADER[i]) return false;
        }

        // Byte 8 = major version – must be non-zero
        if ((cdtData[8] & 0xFF) == 0) return false;

        data = cdtData;
        tapeLoaded = true;
        transportPaused = false;
        tapeEnded = false;
        rewind();
        imageName = fileName;
        System.out.println("[Tape] CDT loaded: " + numBlocks + " blocks");
        return true;
    }

    /** Rewinds the tape to the beginning and resets all playback state. */
    public void rewind() {
        pulseHead = pulseTail = 0;
        pulseCyclesLeft = 0;
        currentPulseLevel = 0;
        currentBlock = 0;
        ampHigh = false;
        portBBit = 0x00;
        tapeEnded = false;
        loopCount = 0;
        callNum = 0;

        if (data != null) {
            numBlocks = countBlocks(null);
            blockStart = new int[numBlocks];
            countBlocks(blockStart);
        }
    }

    /**
     * Turns the tape motor on or off. Switching the motor off immediately silences the audio
     * output.
     */
    public void setMotor(boolean on) {
        if (on == motorOn) return;
        motorOn = on;
        System.out.println("[Tape] Motor " + (on ? "ON" : "OFF"));
        if (!on) {
            portBBit = 0x00;
            cpc.tapeAudioLevel = 0;
        }
    }

    public boolean isMotorOn() {
        return motorOn;
    }

    public boolean isTapeLoaded() {
        return tapeLoaded;
    }

    public boolean isTapeEnded() {
        return tapeEnded;
    }

    public int getPortBBit() {
        return portBBit;
    }

    public int getCurrentBlock() {
        return currentBlock;
    }

    public int getNumBlocks() {
        return numBlocks;
    }

    /** Ejects the tape and resets all state. */
    public void unload() {
        tapeLoaded = false;
        transportPaused = false;
        motorOn = false;
        data = null;
        blockStart = null;
        pulseHead = pulseTail = 0;
        pulseCyclesLeft = 0;
        currentPulseLevel = 0;
        portBBit = 0x00;
        ampHigh = false;
        tapeEnded = false;
    }

    /**
     * Jumps to the given block index, flushing the pulse buffer. Can be called while the motor is
     * stopped.
     */
    public void jumpToBlock(int blockIndex) {
        if (!tapeLoaded) return;
        blockIndex = Math.max(0, Math.min(blockIndex, numBlocks - 1));

        // Flush pulse buffer
        pulseHead = pulseTail = 0;
        pulseCyclesLeft = 0;
        currentPulseLevel = 0;
        ampHigh = false;
        tapeEnded = false;
        currentBlock = blockIndex;
        System.out.println("[Tape] Jump to block " + blockIndex);
    }

    // ================================================================
    // MAIN LOOP  –  called once per CPC machine cycle (1 µs @ 4 MHz)
    // ================================================================

    public void cycle() {
        if (transportPaused || !motorOn || !tapeLoaded || tapeEnded) {
            cpc.tapeAudioLevel = 0;
            return;
        }

        ensurePulses();

        // Count down the remaining duration of the current pulse
        if (pulseCyclesLeft > 0) {
            pulseCyclesLeft--;
            portBBit = (currentPulseLevel == 1) ? 0x80 : 0x00;
            cpc.tapeAudioLevel = portBBit;
            return;
        }

        // Fetch next pulse from the queue
        if (pulseHead != pulseTail) {
            pulseCyclesLeft = pulseCycles[pulseHead] - 1;
            currentPulseLevel = pulseLevel[pulseHead];
            pulseHead = (pulseHead + 1) % pulseCapacity;
            portBBit = (currentPulseLevel == 1) ? 0x80 : 0x00;
        } else {
            // Queue empty and no more blocks – tape has ended
            if (currentBlock >= numBlocks) {
                tapeEnded = true;
                portBBit = 0x00;
                System.out.println("[Tape] End of tape.");
            }
        }
        cpc.tapeAudioLevel = portBBit;
    }

    // ================================================================
    // PULSE BUFFER MANAGEMENT
    // ================================================================

    /**
     * Refills the pulse queue from the CDT block stream until the queue holds at least
     * PULSE_BUFFER_MIN entries or no more blocks remain.
     */
    private void ensurePulses() {
        while (pulseCount() < PULSE_BUFFER_MIN && currentBlock < numBlocks) {
            int savedBlock = currentBlock;
            decodeBlock(currentBlock);
            // Only advance if decodeBlock did not perform a jump
            if (currentBlock == savedBlock) currentBlock++;
        }
    }

    /** Returns the number of pulses currently in the ring buffer. */
    private int pulseCount() {
        return (pulseTail - pulseHead + pulseCapacity) % pulseCapacity;
    }

    /**
     * Appends one pulse to the ring buffer, doubling its capacity if full.
     *
     * @param cycles duration in CPC cycles
     * @param level signal level (0 = low, 1 = high)
     */
    private void addPulse(long cycles, int level) {
        if (cycles <= 0) return;

        int next = (pulseTail + 1) % pulseCapacity;
        if (next == pulseHead) {
            // Buffer full – double capacity and copy contents
            long[] nc = new long[pulseCapacity * 2];
            int[] nl = new int[pulseCapacity * 2];
            int count = pulseCount();
            for (int i = 0; i < count; i++) {
                nc[i] = pulseCycles[(pulseHead + i) % pulseCapacity];
                nl[i] = pulseLevel[(pulseHead + i) % pulseCapacity];
            }
            pulseHead = 0;
            pulseTail = count;
            pulseCapacity *= 2;
            pulseCycles = nc;
            pulseLevel = nl;
            next = (pulseTail + 1) % pulseCapacity;
        }
        pulseCycles[pulseTail] = cycles;
        pulseLevel[pulseTail] = level;
        pulseTail = next;
    }

    // ================================================================
    // TIMING CONVERSION
    // ================================================================

    /**
     * Converts ZX Spectrum T-states to CPC machine cycles. Matches CDT2WAV: samples = (int)(0.5 +
     * cycle * tstates)
     */
    private long tstatesToCycles(int tstates) {
        if (tstates <= 0) return 0;
        return (long) (0.5 + tStateToCycleRatio * tstates);
    }

    /**
     * Converts milliseconds to CPC machine cycles. Matches CDT2WAV: p = (int)(ms * frequency /
     * 1000.0)
     */
    private long msToCycles(int ms) {
        return (long) (ms * (double) CYCLES_PER_SECOND / 1000.0);
    }

    /** Toggles the current amplitude and queues one pulse. */
    private void toggleAndAdd(int tstates) {
        if (tstates <= 0) return;
        ampHigh = !ampHigh;
        addPulse(tstatesToCycles(tstates), ampHigh ? 1 : 0);
    }

    // ================================================================
    // CDT BLOCK DISPATCHER
    // ================================================================

    private void decodeBlock(int blockIdx) {
        if (blockIdx < 0 || blockIdx >= numBlocks) return;

        int pos = blockStart[blockIdx];
        int id = data[pos] & 0xFF;
        int p = pos + 1; // pointer past the ID byte

        switch (id) {
            case 0x10:
                decodeID10(p);
                break;
            case 0x11:
                decodeID11(p);
                break;
            case 0x12:
                decodeID12(p);
                break;
            case 0x13:
                decodeID13(p);
                break;
            case 0x14:
                decodeID14(p);
                break;
            case 0x15:
                decodeID15(p);
                break;
            case 0x19:
                decodeID19(p);
                break;
            case 0x20:
                decodeID20(p);
                break;
            case 0x21: /* Group Start – ignore */
                break;
            case 0x22: /* Group End   – ignore */
                break;
            case 0x23:
                decodeID23(p, blockIdx);
                break;
            case 0x24:
                decodeID24(p, blockIdx);
                break;
            case 0x25:
                decodeID25(blockIdx);
                break;
            case 0x26:
                decodeID26(p, blockIdx);
                break;
            case 0x27:
                decodeID27(blockIdx);
                break;
            case 0x2A:
                decodeID2A();
                break;
                // Informational / archive blocks – no audio output
            case 0x30:
            case 0x31:
            case 0x32:
            case 0x33:
            case 0x34:
            case 0x35:
            case 0x40:
            case 0x5A:
                break;
            default:
                System.out.println("[Tape] Unknown block: 0x" + Integer.toHexString(id));
        }
    }

    // ================================================================
    // BLOCK DECODERS
    // ================================================================

    // ----------------------------------------------------------------
    // 0x10 – Standard Speed Data Block
    // ----------------------------------------------------------------
    private void decodeID10(int p) {
        int pause = get2(p);
        int datalen = get2(p + 2);
        p += 4;

        // First byte of data: 0x00 = header (long pilot), else data block
        boolean isHeader = (data[p] & 0xFF) == 0x00;
        int pilotPulses = isHeader ? 8064 : 3220;

        emitPilot(2168, pilotPulses);
        emitSync(667, 735);
        emitData(p, datalen, 855, 1710, 8);
        emitPause(pause);
    }

    // ----------------------------------------------------------------
    // 0x11 – Turbo Speed Data Block
    // ----------------------------------------------------------------
    private void decodeID11(int p) {
        int pilotLen = get2(p);
        int sync1 = get2(p + 2);
        int sync2 = get2(p + 4);
        int bit0 = get2(p + 6);
        int bit1 = get2(p + 8);
        int pilotNum = get2(p + 10);
        int lastBits = data[p + 12] & 0xFF;
        int pause = get2(p + 13);
        int datalen = get3(p + 15);
        p += 18;

        emitPilot(pilotLen, pilotNum);
        emitSync(sync1, sync2);
        emitData(p, datalen, bit0, bit1, lastBits);
        emitPause(pause);
    }

    // ----------------------------------------------------------------
    // 0x12 – Pure Tone
    // CDT2WAV order: play(pilot) then toggleAmp()
    // ----------------------------------------------------------------
    private void decodeID12(int p) {
        int len = get2(p);
        int numPulses = get2(p + 2);
        long cycles = tstatesToCycles(len);

        for (int i = 0; i < numPulses; i++) {
            addPulse(cycles, ampHigh ? 1 : 0);
            ampHigh = !ampHigh;
        }
    }

    // ----------------------------------------------------------------
    // 0x13 – Sequence of Pulses of Various Lengths
    // CDT2WAV order: play(pulse) then toggleAmp()
    // ----------------------------------------------------------------
    private void decodeID13(int p) {
        int num = data[p] & 0xFF;
        p++;
        for (int i = 0; i < num; i++) {
            long cycles = tstatesToCycles(get2(p));
            addPulse(cycles, ampHigh ? 1 : 0);
            ampHigh = !ampHigh;
            p += 2;
        }
    }

    // ----------------------------------------------------------------
    // 0x14 – Pure Data Block
    // ----------------------------------------------------------------
    private void decodeID14(int p) {
        int bit0 = get2(p);
        int bit1 = get2(p + 2);
        int lastBits = data[p + 4] & 0xFF;
        int pause = get2(p + 5);
        int datalen = get3(p + 7);
        p += 10;

        emitData(p, datalen, bit0, bit1, lastBits);
        emitPause(pause);
    }

    // ----------------------------------------------------------------
    // 0x15 – Direct Recording
    // Matches CDT2WAV analyseID15: setAmp(bit) per sample, toggleAmp at end.
    // ----------------------------------------------------------------
    private void decodeID15(int p) {
        int samplesPerT = get2(p);
        int pause = get2(p + 2);
        int lastBits = data[p + 4] & 0xFF;
        int datalen = get3(p + 5);
        p += 8;

        long cyclesPerSample = tstatesToCycles(samplesPerT);
        if (cyclesPerSample == 0) cyclesPerSample = 1;

        for (int i = 0; i < datalen; i++) {
            int databyte = data[p + i] & 0xFF;
            int bits = (i == datalen - 1) ? lastBits : 8;

            // Process MSB first (same as CDT2WAV shift-left loop)
            for (int bit = 0; bit < bits; bit++) {
                ampHigh = (databyte & 0x80) != 0;
                addPulse(cyclesPerSample, ampHigh ? 1 : 0);
                databyte = (databyte << 1) & 0xFF;
            }
        }
        // CDT2WAV toggles amplitude after all samples
        ampHigh = !ampHigh;
        emitPause(pause);
    }

    // ----------------------------------------------------------------
    // 0x19 – Generalized Data Block
    // ----------------------------------------------------------------
    private void decodeID19(int p) {
        // p+0..3 = block length (not needed here, skip)
        int pause = get2(p + 4);
        int totp = get4(p + 6); // total pilot symbols
        int npp = data[p + 10] & 0xFF; // pulses per pilot symbol
        int asp = data[p + 11] & 0xFF; // number of pilot symbol definitions
        if (asp == 0) asp = 256;
        int totd = get4(p + 12); // total data symbols
        int npd = data[p + 16] & 0xFF; // pulses per data symbol
        int asd = data[p + 17] & 0xFF; // number of data symbol definitions
        if (asd == 0) asd = 256;
        p += 18;

        // --- Pilot symbol table ---
        if (totp > 0) {
            int[][] pilotSym = readSymbolDefs(p, asp, npp);
            p += asp * (1 + npp * 2);

            int played = 0;
            while (played < totp) {
                int sym = data[p] & 0xFF;
                p++;
                int rep = get2(p);
                p += 2;
                for (int r = 0; r < rep; r++) playGenSymbol(pilotSym[sym], npp);
                played += rep;
            }
        }

        // --- Data symbol table ---
        if (totd > 0) {
            int[][] dataSym = readSymbolDefs(p, asd, npd);
            p += asd * (1 + npd * 2);

            int nb = bitsNeeded(asd);
            int mask = (1 << nb) - 1;
            int bitBuf = 0, bitsAv = 0, played = 0;

            while (played < totd) {
                // Refill bit accumulator from stream
                while (bitsAv < nb && p < data.length) {
                    bitBuf = (bitBuf << 8) | (data[p] & 0xFF);
                    p++;
                    bitsAv += 8;
                }
                int symIdx = (bitBuf >> (bitsAv - nb)) & mask;
                bitsAv -= nb;
                if (symIdx < asd) playGenSymbol(dataSym[symIdx], npd);
                played++;
            }
        }

        // Pause: 1 ms at current level, then silence (matches CDT2WAV)
        if (pause > 0) {
            addPulse(msToCycles(1), ampHigh ? 1 : 0);
            ampHigh = false;
            long rest = msToCycles(pause - 1);
            if (rest > 0) addPulse(rest, 0);
        }
    }

    // ----------------------------------------------------------------
    // 0x20 – Pause / Stop the Tape
    // CDT2WAV: silence for pause ms; if ms==0 stop after 5 s.
    // ----------------------------------------------------------------
    private void decodeID20(int p) {
        int ms = get2(p);
        if (ms == 0) {
            // Stop-the-tape command: silence for 5 s then halt
            long cycles = msToCycles(5000);
            if (cycles > 0) addPulse(cycles, 0);
            ampHigh = false;
            tapeEnded = true;
            System.out.println("[Tape] Stop-the-tape.");
        } else {
            long cycles = msToCycles(ms);
            if (cycles > 0) addPulse(cycles, 0);
            ampHigh = false;
        }
    }

    // ----------------------------------------------------------------
    // 0x23 – Jump to Block
    // CDT2WAV: currentBlock += jump; currentBlock-- (the -- compensates
    // the automatic increment done by ensurePulses after decodeBlock).
    // Here ensurePulses skips the increment when currentBlock was changed.
    // ----------------------------------------------------------------
    private void decodeID23(int p, int blockIdx) {
        short jump = (short) get2(p);
        currentBlock = blockIdx + jump;
    }

    // ----------------------------------------------------------------
    // 0x24 – Loop Start
    // Records the first block inside the loop and the iteration count.
    // ----------------------------------------------------------------
    private void decodeID24(int p, int blockIdx) {
        loopStartBlock = blockIdx + 1; // first block inside the loop
        loopCount = get2(p);
    }

    // ----------------------------------------------------------------
    // 0x25 – Loop End
    // Decrements the counter; jumps back to loopStartBlock if not done.
    // ----------------------------------------------------------------
    private void decodeID25(int blockIdx) {
        loopCount--;
        if (loopCount > 0) {
            currentBlock = loopStartBlock; // ensurePulses will NOT add 1
        }
        // loopCount == 0: fall through, ensurePulses advances normally
    }

    // ----------------------------------------------------------------
    // 0x26 – Call Sequence
    // Saves the call-table position then jumps to the first subroutine.
    // ----------------------------------------------------------------
    private void decodeID26(int p, int blockIdx) {
        callPosBlock = blockIdx; // remember the 0x26 block for returns
        callNum = get2(p);
        callCur = 0;
        short jump = (short) get2(p + 2);
        currentBlock = blockIdx + jump; // ensurePulses skips increment
    }

    // ----------------------------------------------------------------
    // 0x27 – Return from Sequence
    // Returns to the call table; if all calls are done, continues past 0x26.
    // ----------------------------------------------------------------
    private void decodeID27(int blockIdx) {
        callCur++;
        if (callCur == callNum) {
            // All subroutine calls complete – resume after the 0x26 block
            // ensurePulses will add 1, so we point at callPosBlock here.
            currentBlock = callPosBlock;
        } else {
            // Fetch the next jump offset from the call table
            int callDataPos = blockStart[callPosBlock] + 1; // skip ID byte
            short jump = (short) get2(callDataPos + 2 + callCur * 2);
            currentBlock = callPosBlock + jump;
        }
    }

    // ----------------------------------------------------------------
    // 0x2A – Stop the Tape if in 48K Mode
    // On CPC we always emit the 5 s silence (treated as unconditional pause).
    // ----------------------------------------------------------------
    private void decodeID2A() {
        long cycles = msToCycles(5000);
        if (cycles > 0) addPulse(cycles, 0);
        ampHigh = false;
    }

    // ================================================================
    // AUDIO EMISSION HELPERS
    // ================================================================

    /**
     * Emits a pilot tone: numPulses edges each lasting tstatesPerPulse T-states. CDT2WAV order:
     * play(pilot) then toggleAmp().
     */
    private void emitPilot(int tstatesPerPulse, int numPulses) {
        long cycles = tstatesToCycles(tstatesPerPulse);
        for (int i = 0; i < numPulses; i++) {
            addPulse(cycles, ampHigh ? 1 : 0);
            ampHigh = !ampHigh;
        }
    }

    /**
     * Emits two sync pulses (s1 and s2 T-states each) with edge toggles. CDT2WAV order: play(sync1)
     * toggle play(sync2) toggle.
     */
    private void emitSync(int s1, int s2) {
        if (s1 > 0) {
            addPulse(tstatesToCycles(s1), ampHigh ? 1 : 0);
            ampHigh = !ampHigh;
        }
        if (s2 > 0) {
            addPulse(tstatesToCycles(s2), ampHigh ? 1 : 0);
            ampHigh = !ampHigh;
        }
    }

    /**
     * Emits the data payload MSB-first. Each bit is represented by two equal-length pulses
     * (double-edge encoding).
     *
     * @param p offset into data[] where the payload starts
     * @param datalen number of bytes to encode
     * @param bit0 T-states per half-pulse for a '0' bit
     * @param bit1 T-states per half-pulse for a '1' bit
     * @param lastBits number of valid bits in the last byte (1-8)
     */
    private void emitData(int p, int datalen, int bit0, int bit1, int lastBits) {
        long c0 = tstatesToCycles(bit0);
        long c1 = tstatesToCycles(bit1);

        for (int i = 0; i < datalen; i++) {
            int databyte = data[p + i] & 0xFF;
            int bits = (i == datalen - 1) ? lastBits : 8;

            for (int bit = 0; bit < bits; bit++) {
                long c = ((databyte & 0x80) != 0) ? c1 : c0;
                // Two equal pulses per bit (CDT2WAV singlepulse == 0)
                addPulse(c, ampHigh ? 1 : 0);
                ampHigh = !ampHigh;
                addPulse(c, ampHigh ? 1 : 0);
                ampHigh = !ampHigh;
                databyte = (databyte << 1) & 0xFF;
            }
        }
    }

    /**
     * Emits a pause as specified by CDT2WAV: 1 ms at the current amplitude level, then (ms-1) ms of
     * silence.
     */
    private void emitPause(int ms) {
        if (ms <= 0) return;
        addPulse(msToCycles(1), ampHigh ? 1 : 0); // 1 ms at current level
        ampHigh = false;
        long rest = msToCycles(ms - 1);
        if (rest > 0) addPulse(rest, 0); // remainder at silence
    }

    // ================================================================
    // GENERALIZED DATA BLOCK HELPERS
    // ================================================================

    /**
     * Reads 'numSymbols' symbol definitions from the CDT stream. Each definition consists of 1 flag
     * byte followed by maxPulses×2 bytes (little-endian T-state values).
     *
     * @return 2-D array [symbol][0=flags, 1..maxPulses = pulse lengths]
     */
    private int[][] readSymbolDefs(int p, int numSymbols, int maxPulses) {
        int[][] syms = new int[numSymbols][maxPulses + 1];
        for (int s = 0; s < numSymbols; s++) {
            syms[s][0] = data[p] & 0xFF; // polarity flags
            p++;
            for (int pulse = 0; pulse < maxPulses; pulse++) {
                syms[s][pulse + 1] = get2(p);
                p += 2;
            }
        }
        return syms;
    }

    /**
     * Plays one generalized symbol exactly as CDT2WAV's playGeneralizedSymbol():
     *
     * <p>polarity 0 – keep current amplitude (opposite) polarity 1 – toggle amplitude (same)
     * polarity 2 – force amplitude LOW polarity 3 – force amplitude HIGH
     *
     * <p>Then for each non-zero pulse: play at current level, then toggle.
     */
    private void playGenSymbol(int[] sym, int maxPulses) {
        int polarity = sym[0] & 0x03;
        switch (polarity) {
            case 0:
                break; // opposite – no change needed
            case 1:
                ampHigh = !ampHigh;
                break; // same    – undo previous toggle
            case 2:
                ampHigh = false;
                break; // force low
            case 3:
                ampHigh = true;
                break; // force high
        }
        for (int pulse = 1; pulse <= maxPulses; pulse++) {
            int len = sym[pulse];
            if (len == 0) break; // zero-length terminates the symbol
            addPulse(tstatesToCycles(len), ampHigh ? 1 : 0);
            ampHigh = !ampHigh;
        }
    }

    /** Returns the minimum number of bits required to represent values 0..n-1. */
    private static int bitsNeeded(int n) {
        if (n <= 1) return 1;
        int bits = 0, temp = n - 1;
        while (temp > 0) {
            bits++;
            temp >>= 1;
        }
        return bits;
    }

    // ================================================================
    // CDT BLOCK SCANNING
    // ================================================================

    /**
     * Scans the CDT byte array and counts blocks. If 'starts' is non-null, fills it with the byte
     * offset of each block.
     *
     * @return total number of blocks found
     */
    private int countBlocks(int[] starts) {
        int pos = 10, num = 0; // CDT header is 10 bytes
        while (pos < data.length) {
            if (starts != null) starts[num] = pos;
            int id = data[pos] & 0xFF;
            pos++;
            pos += blockSize(id, pos);
            num++;
        }
        return num;
    }

    /**
     * Returns the payload size (in bytes) of the block with the given ID, where 'p' points to the
     * first byte after the ID byte.
     */
    private int blockSize(int id, int p) {
        switch (id) {
            case 0x10:
                return get2(data, p + 2) + 4;
            case 0x11:
                return get3(data, p + 15) + 18;
            case 0x12:
                return 4;
            case 0x13:
                return (data[p] & 0xFF) * 2 + 1;
            case 0x14:
                return get3(data, p + 7) + 10;
            case 0x15:
                return get3(data, p + 5) + 8;
            case 0x16:
                return get4(data, p) + 4; // CSW Recording
            case 0x17:
                return get4(data, p) + 4; // Generalized Data (old)
            case 0x19:
                return get4(data, p) + 4;
            case 0x20:
                return 2;
            case 0x21:
                return (data[p] & 0xFF) + 1;
            case 0x22:
                return 0;
            case 0x23:
                return 2;
            case 0x24:
                return 2;
            case 0x25:
                return 0;
            case 0x26:
                return get2(data, p) * 2 + 2;
            case 0x27:
                return 0;
            case 0x28:
                return get2(data, p) + 2; // Select Block
            case 0x2A:
                return 4;
            case 0x2B:
                return 1; // Set Signal Level
            case 0x30:
                return (data[p] & 0xFF) + 1;
            case 0x31:
                return (data[p + 1] & 0xFF) + 2;
            case 0x32:
                return get2(data, p) + 2;
            case 0x33:
                return (data[p] & 0xFF) * 3 + 1;
            case 0x34:
                return 8;
            case 0x35:
                return get4(data, p + 16) + 20;
            case 0x40:
                return get3(data, p + 1) + 4;
            case 0x5A:
                return 9;
            default:
                System.out.println(
                        "[Tape] Unknown block 0x" + Integer.toHexString(id) + " at pos " + (p - 1));
                // Best-effort: try to read a length DWORD
                return (p + 4 <= data.length) ? get4(data, p) + 4 : data.length - p;
        }
    }

    // ================================================================
    // LITTLE-ENDIAN READ HELPERS
    // ================================================================

    private int get2(int pos) {
        return get2(data, pos);
    }

    private int get3(int pos) {
        return get3(data, pos);
    }

    private int get4(int pos) {
        return get4(data, pos);
    }

    private static int get2(byte[] d, int p) {
        return (d[p] & 0xFF) | ((d[p + 1] & 0xFF) << 8);
    }

    private static int get3(byte[] d, int p) {
        return (d[p] & 0xFF) | ((d[p + 1] & 0xFF) << 8) | ((d[p + 2] & 0xFF) << 16);
    }

    private static int get4(byte[] d, int p) {
        return (d[p] & 0xFF)
                | ((d[p + 1] & 0xFF) << 8)
                | ((d[p + 2] & 0xFF) << 16)
                | ((d[p + 3] & 0xFF) << 24);
    }

    // ================================================================
    // UI SUPPORT  –  block descriptions for the combo box
    // ================================================================

    /**
     * Returns a human-readable description of block 'blockIdx' for display in the tape control UI.
     */
    public String getBlockDescription(int blockIdx) {
        if (blockIdx < 0 || blockIdx >= numBlocks || blockStart == null) return "Block " + blockIdx;

        int pos = blockStart[blockIdx];
        int id = data[pos] & 0xFF;

        switch (id) {
            case 0x10:
                {
                    int dataStart = pos + 5;
                    boolean isHeader = (data[dataStart] & 0xFF) == 0x00;
                    if (isHeader) {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 1; i <= 10; i++) {
                            char c = (char) (data[dataStart + i] & 0x7F);
                            if (c >= 32) sb.append(c);
                        }
                        return "Header: " + sb.toString().trim();
                    }
                    return "Data";
                }
            case 0x11:
                return "Turbo Data";
            case 0x12:
                return "Pure Tone";
            case 0x13:
                return "Pulse Sequence";
            case 0x14:
                return "Pure Data";
            case 0x15:
                return "Direct Rec.";
            case 0x19:
                return "Gen. Data";
            case 0x20:
                {
                    int ms = get2(pos + 1);
                    return ms == 0 ? "Stop" : "Pause " + ms + " ms";
                }
            case 0x21:
                {
                    int len = data[pos + 1] & 0xFF;
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < len; i++) sb.append((char) (data[pos + 2 + i] & 0x7F));
                    return "Group: " + sb.toString();
                }
            case 0x22:
                return "Group End";
            case 0x23:
                return "Jump";
            case 0x24:
                return "Loop Start x" + get2(pos + 1);
            case 0x25:
                return "Loop End";
            case 0x26:
                return "Call Seq.";
            case 0x27:
                return "Return";
            case 0x2A:
                return "Stop (48K)";
            default:
                return String.format("ID 0x%02X", id);
        }
    }
}
