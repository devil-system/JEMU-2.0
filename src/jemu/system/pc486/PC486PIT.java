/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulation des Intel 8254 Programmable Interval Timer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import jemu.core.device.Device;

/**
 * Emulation des Intel 8254 Programmable Interval Timer.
 *
 * <p>Drei unabhaengige Kanaele: Kanal 0 -> IRQ 0 (System-Timer, ~18.2 Hz bei Divisor 0) Kanal 1 ->
 * DRAM-Refresh (ignoriert) Kanal 2 -> PC-Speaker
 *
 * <p>cycle() wird einmal pro CPU-Zyklus aufgerufen. Intern arbeitet der PIT mit 1.193182 MHz
 * (PIT_CLOCK).
 *
 * <p>Korrekturen: - Akkumulator-basiertes Timing mit 64-Bit-Praezision - IRQ 0 wird korrekt nur
 * einmal pro Ablauf ausgeloest (nicht dauerhaft) - Mode 2 (Rate Generator) und Mode 3 (Square Wave)
 * korrekt unterschieden - Speaker-Port Bit 5 (Refresh-Toggle) wird periodisch umgeschaltet -
 * Counter-Latch funktioniert korrekt fuer Zeitmessung (CPU-Speed-Erkennung)
 */
final class PC486PIT extends Device {

    static final int PIT_CLOCK = 1193182;
    private static final int NUM_CHANNELS = 3;
    private static final int PORT61_IO_WAIT_CYCLES =
            Integer.getInteger("jemu.pc486.port61IoWaitCycles", 20000);

    // --- Kanalzustand ---
    private final int[] mode = new int[NUM_CHANNELS];
    private final int[] accessMode = new int[NUM_CHANNELS];
    private final int[] divisor = new int[NUM_CHANNELS];
    private final int[] count = new int[NUM_CHANNELS];
    private final int[] latchVal = new int[NUM_CHANNELS];
    private final boolean[] latched = new boolean[NUM_CHANNELS];
    private final boolean[] writeHigh = new boolean[NUM_CHANNELS];
    private final boolean[] readHigh = new boolean[NUM_CHANNELS];
    private final boolean[] output = new boolean[NUM_CHANNELS];
    private final boolean[] counting = new boolean[NUM_CHANNELS]; // Zaehler aktiv?
    private final boolean[] gateEnabled = new boolean[NUM_CHANNELS]; // Gate-Eingang

    // --- IRQ / Speaker ---
    private final PC486PIC pic;
    private int speakerPort;
    private boolean port61IoWaitEnabled = true;

    // --- Takt-Akkumulator ---
    // 64-Bit-Akkumulator fuer praezises Timing
    private int cpuClock = 33_000_000;
    private long pitAccum; // Gemeinsamer Akkumulator
    private long pitStep; // PIT-Ticks pro CPU-Zyklus (Fixpunkt 32.32)
    private static final long FRAC_SCALE = 0x100000000L; // 2^32

    // Refresh-Toggle fuer Port 0x61 Bit 4
    private int refreshCounter;
    private boolean refreshToggle;

    PC486PIT(PC486PIC pic) {
        super("PC AT 8254 PIT");
        this.pic = pic;
        reset();
    }

    void setCpuClock(int value) {
        cpuClock = Math.max(1, value);
        updatePitStep();
    }

    private void updatePitStep() {
        // pitStep = (PIT_CLOCK * FRAC_SCALE) / cpuClock
        pitStep = ((long) PIT_CLOCK * FRAC_SCALE) / cpuClock;
        if (pitStep < 1) {
            pitStep = 1;
        }
    }

    @Override
    public void reset() {
        for (int i = 0; i < NUM_CHANNELS; i++) {
            mode[i] = 3;
            accessMode[i] = 3;
            divisor[i] = 0;
            count[i] = 65536;
            latchVal[i] = 0;
            latched[i] = false;
            writeHigh[i] = false;
            readHigh[i] = false;
            output[i] = true;
            counting[i] = false;
            gateEnabled[i] = true;
        }
        speakerPort = 0;
        port61IoWaitEnabled = true;
        pitAccum = 0;
        refreshCounter = 0;
        refreshToggle = false;
        updatePitStep();
    }

    /** Wird einmal pro CPU-Zyklus aufgerufen. */
    @Override
    public void cycle() {
        advanceCycles(1);
    }

    void advanceCycles(int cpuTicks) {
        if (cpuTicks <= 0) {
            return;
        }

        pitAccum += pitStep * (long) cpuTicks;

        // PIT-Ticks abarbeiten
        while (pitAccum >= FRAC_SCALE) {
            pitAccum -= FRAC_SCALE;
            tickAllChannels();

            // Refresh-Toggle (Port 0x61, Bit 4) an die ECHTE PIT-Zeit koppeln,
            // NICHT an die Anzahl der CPU-cycle()-Aufrufe. Auf echter Hardware
            // wechselt das Refresh-Bit etwa alle 15 us (~66 kHz). Bei 1.193182
            // MHz PIT-Takt entspricht das ~18 PIT-Ticks pro Flanke.
            //
            // Frueher haing das Toggle an den CPU-Zyklen; durch die
            // CPI-Skalierung der CPU lief es dann unregelmaessig, was das
            // BIOS/POST beim Warten auf das Refresh-Bit haengen liess
            // ("sticky"/Einfrieren).
            refreshCounter++;
            if (refreshCounter >= 18) {
                refreshCounter = 0;
                refreshToggle = !refreshToggle;
            }
        }
    }

    private void tickAllChannels() {
        // Kanal 0 (System Timer -> IRQ 0)
        if (counting[0] && gateEnabled[0]) {
            tickChannel(0);
        }

        // Kanal 2 (Speaker)
        if (counting[2] && gateEnabled[2]) {
            tickChannel(2);
        }
    }

    private void tickChannel(int ch) {
        int d = effectiveDivisor(ch);

        switch (mode[ch]) {
            case 0: // Interrupt on Terminal Count
                count[ch]--;
                if (count[ch] <= 0) {
                    output[ch] = true;
                    if (ch == 0) {
                        fireIRQ0();
                    }
                    counting[ch] = false;
                }
                break;

            case 2: // Rate Generator
                count[ch]--;
                if (count[ch] <= 0) {
                    count[ch] = d;
                    output[ch] = true;
                    if (ch == 0) {
                        fireIRQ0();
                    }
                } else {
                    output[ch] = (count[ch] != 1);
                }
                break;

            case 3: // Square Wave Generator
                count[ch] -= 2; // Dekrementiert um 2 in Mode 3
                if (count[ch] <= 0) {
                    count[ch] = d;
                    output[ch] = !output[ch];
                    if (ch == 0 && output[ch]) {
                        fireIRQ0();
                    }
                }
                break;

            default: // Mode 1, 4, 5 (vereinfacht)
                count[ch]--;
                if (count[ch] <= 0) {
                    count[ch] = d;
                    output[ch] = !output[ch];
                    if (ch == 0) {
                        fireIRQ0();
                    }
                }
                break;
        }
    }

    private void fireIRQ0() {
        // Der PIT erzeugt eine Flanke unabhaengig davon, ob ein vorheriger
        // Timer-IRQ bereits per EOI quittiert wurde. Das Latching ist Aufgabe
        // des PIC; eine EOI-Kopplung kann den System-Timer dauerhaft stoppen.
        pic.pulseIRQ(0);
    }

    private int effectiveDivisor(int ch) {
        return (divisor[ch] == 0) ? 65536 : (divisor[ch] & 0xFFFF);
    }

    // --- Port-Zugriff ---

    @Override
    public int readPort(int port) {
        switch (port & 0xFFFF) {
            case 0x40:
                return readChannel(0);
            case 0x41:
                return readChannel(1);
            case 0x42:
                return readChannel(2);
            case 0x43:
                return 0xFF;
            case 0x61:
                return readSpeakerPort();
            default:
                return 0xFF;
        }
    }

    private int readChannel(int ch) {
        int value;
        if (latched[ch]) {
            value = latchVal[ch];
        } else {
            value = count[ch] & 0xFFFF;
        }

        switch (accessMode[ch]) {
            case 1: // LSB only
                latched[ch] = false;
                return value & 0xFF;
            case 2: // MSB only
                latched[ch] = false;
                return (value >>> 8) & 0xFF;
            default: // 3 = LSB+MSB
                if (!readHigh[ch]) {
                    readHigh[ch] = true;
                    return value & 0xFF;
                } else {
                    readHigh[ch] = false;
                    latched[ch] = false;
                    return (value >>> 8) & 0xFF;
                }
        }
    }

    void setPort61IoWaitEnabled(boolean enabled) {
        port61IoWaitEnabled = enabled;
    }

    boolean isPort61IoWaitEnabled() {
        return port61IoWaitEnabled;
    }

    private int readSpeakerPort() {
        applyPort61IoWait();
        // Bit 0: Timer 2 Gate (Speaker enable - Bit 0 von letztem Write)
        // Bit 1: Speaker Data (Bit 1 von letztem Write)
        // Bit 2/3: System-board control bits are readable on AT-class PPI.
        // Bit 4: Refresh Toggle (wichtig! BIOS wartet darauf)
        // Bit 5: Timer 2 Output
        int val = speakerPort & 0x0f;
        if (refreshToggle) {
            val |= 0x10;
        }
        if (output[2]) {
            val |= 0x20;
        }
        return val;
    }

    private void applyPort61IoWait() {
        if (!port61IoWaitEnabled || PORT61_IO_WAIT_CYCLES <= 0) {
            return;
        }

        // Port 0x61 Bit 4 ist das Refresh-Toggle. BIOS-Delay-Loops pollen
        // dieses Bit extrem oft. Die alte Implementierung rief hier
        // advanceCycles(20000) auf; das arbeitet hunderte PIT-Ticks inklusive
        // Kanal-Logik ab, obwohl der Aufrufer praktisch nur das Refresh-Bit
        // sehen will. Windows 9x/VMM ruft solche BIOS-Wait-Loops in VM86 auf;
        // dadurch fiel die Host-Leistung massiv ab.
        //
        // Deshalb hier nur das Refresh-Toggle mathematisch vorziehen. Der echte
        // PIT laeuft weiterhin ueber cycle()/advanceCycles() normal weiter.
        // A polling loop only observes transitions. Advancing by a fixed
        // number of ticks can alias with the 18-tick divider (for example
        // 20,000 CPU cycles at 33 MHz cross an even number of edges), making
        // the loop spin needlessly. Guarantee one observable edge per I/O
        // access while leaving the actual PIT channels and IRQ0 untouched.
        refreshToggle = !refreshToggle;
        refreshCounter = 0;
    }

    int getSpeakerSample() {
        if ((speakerPort & 0x02) == 0) {
            return 128;
        }

        boolean high = (speakerPort & 0x01) != 0 ? output[2] : true;
        return high ? 160 : 96;
    }

    @Override
    public void writePort(int port, int value) {
        value &= 0xFF;
        switch (port & 0xFFFF) {
            case 0x40:
                writeChannel(0, value);
                break;
            case 0x41:
                writeChannel(1, value);
                break;
            case 0x42:
                writeChannel(2, value);
                break;
            case 0x43:
                writeControl(value);
                break;
            case 0x61:
                applyPort61IoWait();
                int oldGate = speakerPort & 0x01;
                speakerPort = (speakerPort & 0x10) | (value & 0x0f);
                // Bit 0 steuert Gate von Timer 2
                gateEnabled[2] = (value & 0x01) != 0;
                // Wenn Gate von 0->1 wechselt, Counter neu laden (Mode 2/3)
                if (oldGate == 0 && (value & 0x01) != 0) {
                    if (mode[2] == 2 || mode[2] == 3) {
                        count[2] = effectiveDivisor(2);
                    }
                }
                break;
        }
    }

    private void writeControl(int value) {
        int ch = (value >>> 6) & 0x03;
        if (ch == 3) {
            // Read-Back Command (8254)
            // Counter-Select-Bits sind active low.
            for (int c = 0; c < 3; c++) {
                if ((value & (1 << (c + 1))) == 0) {
                    // Ignoriert Status-Latch, nur Count-Latch
                    if ((value & 0x20) == 0 && !latched[c]) {
                        latchVal[c] = count[c] & 0xFFFF;
                        latched[c] = true;
                    }
                }
            }
            return;
        }

        int ac = (value >>> 4) & 0x03;
        int md = (value >>> 1) & 0x07;
        if (md >= 6) {
            md -= 4;
        }

        if (ac == 0) {
            // Counter Latch Command
            if (!latched[ch]) {
                latchVal[ch] = count[ch] & 0xFFFF;
                latched[ch] = true;
            }
            return;
        }

        // Normale Initialisierung
        accessMode[ch] = ac;
        mode[ch] = md;
        divisor[ch] = 0;
        writeHigh[ch] = false;
        readHigh[ch] = false;
        latched[ch] = false;
        counting[ch] = false; // Warten auf Divisor-Write
        output[ch] = (md == 2 || md == 3); // Output startet HIGH in Mode 2/3
    }

    private void writeChannel(int ch, int value) {
        switch (accessMode[ch]) {
            case 1: // LSB only
                divisor[ch] = value;
                reloadChannel(ch);
                break;
            case 2: // MSB only
                divisor[ch] = value << 8;
                reloadChannel(ch);
                break;
            default: // 3 = LSB+MSB
                if (!writeHigh[ch]) {
                    divisor[ch] = (divisor[ch] & 0xFF00) | value;
                    writeHigh[ch] = true;
                } else {
                    divisor[ch] = (divisor[ch] & 0x00FF) | (value << 8);
                    writeHigh[ch] = false;
                    reloadChannel(ch);
                }
                break;
        }
    }

    private void reloadChannel(int ch) {
        count[ch] = effectiveDivisor(ch);
        counting[ch] = true;
        if (ch == 0) {
            // WICHTIG: pitAccum NICHT zuruecksetzen.
            //
            // Der Akkumulator haelt die bereits angesammelte Bruchteil-Zeit
            // zwischen zwei PIT-Ticks. Wurde er bei jeder Neuprogrammierung von
            // Kanal 0 auf 0 gesetzt (DOS/BIOS programmieren den Timer haeufig
            // neu), ging diese Bruchteil-Zeit verloren. Dadurch lief der
            // System-Timer (IRQ 0) minimal zu langsam und unregelmaessig - ein
            // weiterer Grund fuer das "haengende"/ruckelnde Verhalten. Der
            // Akkumulator laeuft jetzt kontinuierlich weiter.
        }
    }
}
