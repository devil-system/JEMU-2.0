/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Intel 8259A PIC (Programmable Interrupt Controller) Emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import jemu.core.cpu.I486;
import jemu.core.device.Device;

/**
 * Intel 8259A PIC (Programmable Interrupt Controller) Emulation.
 *
 * <p>FIXES2: 1. pulseIRQ(): Erzeugt eine kurze Flanke, deren Request gelatcht bleibt 2. readByte():
 * Gibt -1 zurück wenn kein IRQ pending → CPU kann spurious IRQs erkennen und ignorieren 3.
 * updateCpuLine(): Nur aufrufen wenn sich der tatsächliche Zustand ändert, um unnötige
 * IRQ-Line-Toggles zu vermeiden 4. EOI löst sofort updateCpuLine() aus
 */
final class PC486PIC extends Device {

    private static final boolean TRACE_IRQ = Boolean.getBoolean("jemu.pc486.pic.traceIrq");
    private static final boolean TRACE_IRQ_ALL = Boolean.getBoolean("jemu.pc486.pic.traceIrqAll");

    private final I486 cpu;

    private final int[] vectorBase = {0x08, 0x70};
    private final int[] mask = {0xFF, 0xFF};
    private final int[] request = new int[2];
    private final int[] inService = new int[2];
    private final int[] initStep = new int[2];
    private final boolean[] expectICW4 = new boolean[2];
    private final boolean[] singleMode = new boolean[2];
    private final boolean[] autoEoi = new boolean[2];
    private final int[] readRegSelect = new int[2];
    /**
     * Edge/Level Control Register (ELCR) an Ports 0x4D0/0x4D1. AT-kompatible Systeme liefern hier 0
     * fuer edge-triggered ISA-IRQs. Windows 9x/VPICD liest diese Ports; 0xFF von einem nicht
     * implementierten Port wuerde faelschlich "alle IRQs level-triggered" bedeuten.
     */
    private final int[] elcr = new int[2];

    private final int[] lineState = new int[2];
    private final boolean[] pollMode = new boolean[2];
    private final boolean[] specialMask = new boolean[2];

    /** Cached CPU IRQ line state to avoid redundant updates */
    private boolean lastIrqLineState;

    PC486PIC(I486 cpu) {
        super("PC AT 8259 PIC");
        this.cpu = cpu;
    }

    /**
     * Auf AT-Systemen ist ISA IRQ2 die Kaskade zum Slave-PIC; Karten, die "IRQ2" anbieten (u.a.
     * Sound Blaster), liegen elektrisch auf IRQ9. PCem-X mappt picint(1<<2) ebenfalls auf IRQ9.
     * Ohne diese Aliasierung verschwindet ein auf IRQ2 konfigurierter SB-Interrupt in der
     * Cascade-Line und Diagnoseprogramme melden stoerende/falsche IRQs.
     */
    private int normalizeExternalIrq(int irq) {
        return irq == 2 ? 9 : irq;
    }

    @Override
    public void reset() {
        vectorBase[0] = 0x08;
        vectorBase[1] = 0x70;
        mask[0] = 0xFF;
        mask[1] = 0xFF;
        request[0] = 0;
        request[1] = 0;
        inService[0] = 0;
        inService[1] = 0;
        initStep[0] = 0;
        initStep[1] = 0;
        expectICW4[0] = false;
        expectICW4[1] = false;
        singleMode[0] = false;
        singleMode[1] = false;
        autoEoi[0] = false;
        autoEoi[1] = false;
        // Nach Reset/Initialisierung liest der 8259A am Command-Port per
        // Default das IRR (Interrupt Request Register). Vorher stand hier ISR.
        // Windows 9x/VPICD prueft den realen PIC-Zustand sehr frueh; ein
        // falsches Default-Readback kann dazu fuehren, dass VPICD nur teilweise
        // initialisiert und spaeter VxD-Dynalink-Aufrufe (Device 3/VPICD,
        // Service B = Get_IRQ_Complete_Status) als ungueltig gemeldet werden.
        readRegSelect[0] = 0;
        readRegSelect[1] = 0;
        elcr[0] = 0;
        elcr[1] = 0;
        lineState[0] = 0;
        lineState[1] = 0;
        pollMode[0] = false;
        pollMode[1] = false;
        specialMask[0] = false;
        specialMask[1] = false;
        lastIrqLineState = false;
        updateCpuLine();
    }

    void requestIRQ(int irq) {
        irq = normalizeExternalIrq(irq);
        if (irq < 0 || irq > 15) {
            return;
        }
        int chip = irq >>> 3;
        int bit = 1 << (irq & 7);
        if ((lineState[chip] & bit) == 0) {
            request[chip] |= bit;
        }
        lineState[chip] |= bit;
        if (TRACE_IRQ && (irq == 14 || TRACE_IRQ_ALL)) {
            System.out.printf(
                    "[PIC] assert IRQ%d req=%02X/%02X mask=%02X/%02X isr=%02X/%02X line=%02X/%02X%n",
                    irq,
                    request[0] & 0xFF,
                    request[1] & 0xFF,
                    mask[0] & 0xFF,
                    mask[1] & 0xFF,
                    inService[0] & 0xFF,
                    inService[1] & 0xFF,
                    lineState[0] & 0xFF,
                    lineState[1] & 0xFF);
        }
        if (chip == 1) {
            updateCascadeRequest();
        }
        updateCpuLine();
    }

    void pulseIRQ(int irq) {
        irq = normalizeExternalIrq(irq);
        if (irq < 0 || irq > 15) {
            return;
        }
        int chip = irq >>> 3;
        int bit = 1 << (irq & 7);
        request[chip] |= bit;
        lineState[chip] &= ~bit;
        if (TRACE_IRQ && (irq == 1 || irq == 12)) {
            System.out.printf(
                    "[PIC] pulse IRQ%d req=%02X/%02X mask=%02X/%02X isr=%02X/%02X%n",
                    irq,
                    request[0] & 0xFF,
                    request[1] & 0xFF,
                    mask[0] & 0xFF,
                    mask[1] & 0xFF,
                    inService[0] & 0xFF,
                    inService[1] & 0xFF);
        }
        if (chip == 1) {
            updateCascadeRequest();
        }
        updateCpuLine();
    }

    void clearIRQ(int irq) {
        irq = normalizeExternalIrq(irq);
        if (irq < 0 || irq > 15) {
            return;
        }
        int chip = irq >>> 3;
        int bit = 1 << (irq & 7);
        lineState[chip] &= ~bit;
        if (chip == 1) {
            updateCascadeRequest();
        }
        updateCpuLine();
    }

    void cancelIRQ(int irq) {
        irq = normalizeExternalIrq(irq);
        if (irq < 0 || irq > 15) {
            return;
        }
        int chip = irq >>> 3;
        int bit = 1 << (irq & 7);
        request[chip] &= ~bit;
        lineState[chip] &= ~bit;
        if (TRACE_IRQ && (irq == 14 || TRACE_IRQ_ALL)) {
            System.out.printf(
                    "[PIC] cancel IRQ%d req=%02X/%02X mask=%02X/%02X isr=%02X/%02X line=%02X/%02X%n",
                    irq,
                    request[0] & 0xFF,
                    request[1] & 0xFF,
                    mask[0] & 0xFF,
                    mask[1] & 0xFF,
                    inService[0] & 0xFF,
                    inService[1] & 0xFF,
                    lineState[0] & 0xFF,
                    lineState[1] & 0xFF);
        }
        if (chip == 1) {
            updateCascadeRequest();
        }
        updateCpuLine();
    }

    /**
     * Wird von der CPU aufgerufen um den nächsten IRQ-Vektor zu holen.
     *
     * <p>FIX: Gibt -1 zurück wenn kein IRQ pending ist, statt einen spurious Vektor. Die CPU muss
     * darauf prüfen.
     */
    @Override
    public int readByte(int address) {
        int irq = nextPendingIRQ();
        if (irq < 0) {
            // Kein IRQ pending - spurious. Gib -1 zurück.
            // Die CPU soll in diesem Fall keinen Interrupt-Frame pushen.
            updateCpuLine();
            return -1;
        }

        int chip = irq >>> 3;
        int level = irq & 7;
        int bit = 1 << level;

        request[chip] &= ~bit;
        if (!autoEoi[chip]) {
            inService[chip] |= bit;
        }

        if (chip == 1) {
            if (!autoEoi[0]) {
                inService[0] |= (1 << 2);
            }
            updateCascadeRequest();
        }

        updateCpuLine();
        int vector = vectorBase[chip] + level;
        if (TRACE_IRQ && (irq == 1 || irq == 12 || irq == 14 || TRACE_IRQ_ALL)) {
            System.out.printf(
                    "[PIC] ack IRQ%d vector=%02X req=%02X/%02X mask=%02X/%02X isr=%02X/%02X autoEOI=%s/%s%n",
                    irq,
                    vector & 0xFF,
                    request[0] & 0xFF,
                    request[1] & 0xFF,
                    mask[0] & 0xFF,
                    mask[1] & 0xFF,
                    inService[0] & 0xFF,
                    inService[1] & 0xFF,
                    Boolean.toString(autoEoi[0]),
                    Boolean.toString(autoEoi[1]));
        }
        return vector;
    }

    @Override
    public int readPort(int port) {
        switch (port & 0xFFFF) {
            case 0x20:
                if (pollMode[0]) {
                    return poll(0);
                }
                return (readRegSelect[0] == 0) ? (request[0] & 0xFF) : (inService[0] & 0xFF);
            case 0x21:
                return mask[0] & 0xFF;
            case 0xA0:
                if (pollMode[1]) {
                    return poll(1);
                }
                return (readRegSelect[1] == 0) ? (request[1] & 0xFF) : (inService[1] & 0xFF);
            case 0xA1:
                return mask[1] & 0xFF;
            default:
                return 0xFF;
        }
    }

    @Override
    public void writePort(int port, int value) {
        value &= 0xFF;
        switch (port & 0xFFFF) {
            case 0x20:
                writeCommand(0, value);
                break;
            case 0x21:
                writeData(0, value);
                break;
            case 0xA0:
                writeCommand(1, value);
                break;
            case 0xA1:
                writeData(1, value);
                break;
        }
        updateCpuLine();
    }

    private boolean shouldTraceCommand(int chip, int value) {
        if (TRACE_IRQ_ALL) {
            return true;
        }
        value &= 0xFF;
        if ((value & 0x10) != 0) {
            return true; // ICW1 / PIC reinitialisation
        }
        if (chip == 0 && (value == 0x20 || (value & 0xE0) == 0x60)) {
            // Nur EOI loggen, wenn IRQ1 beteiligt ist. Das unterdrueckt die
            // massenhaften Timer-/IRQ7-EOIs.
            return (request[0] & 0x02) != 0 || (inService[0] & 0x02) != 0;
        }
        return false;
    }

    private void writeCommand(int chip, int value) {
        if (TRACE_IRQ && chip == 1 && ((value & 0x20) != 0)) {
            System.out.printf(
                    "[PIC] slave EOI cmd=%02X req=%02X/%02X mask=%02X/%02X isr=%02X/%02X%n",
                    value & 0xFF,
                    request[0] & 0xFF,
                    request[1] & 0xFF,
                    mask[0] & 0xFF,
                    mask[1] & 0xFF,
                    inService[0] & 0xFF,
                    inService[1] & 0xFF);
        }
        if (TRACE_IRQ
                && chip == 0
                && ((value & 0x20) != 0)
                && (((value & 0xE0) == 0x60 && (value & 7) == 2) || (inService[0] & 0x04) != 0)) {
            System.out.printf(
                    "[PIC] master cascade EOI cmd=%02X req=%02X/%02X mask=%02X/%02X isr=%02X/%02X%n",
                    value & 0xFF,
                    request[0] & 0xFF,
                    request[1] & 0xFF,
                    mask[0] & 0xFF,
                    mask[1] & 0xFF,
                    inService[0] & 0xFF,
                    inService[1] & 0xFF);
        }
        if (TRACE_IRQ && shouldTraceCommand(chip, value)) {
            System.out.printf(
                    "[PIC] cmd chip=%d val=%02X before req=%02X/%02X mask=%02X/%02X isr=%02X/%02X%n",
                    chip,
                    value & 0xFF,
                    request[0] & 0xFF,
                    request[1] & 0xFF,
                    mask[0] & 0xFF,
                    mask[1] & 0xFF,
                    inService[0] & 0xFF,
                    inService[1] & 0xFF);
        }
        if ((value & 0x10) != 0) {
            initStep[chip] = 1;
            request[chip] = 0;
            inService[chip] = 0;
            lineState[chip] = 0;
            mask[chip] = 0x00;
            expectICW4[chip] = (value & 0x01) != 0;
            singleMode[chip] = (value & 0x02) != 0;
            autoEoi[chip] = false;
            // ICW1 setzt den Readback-Modus praktisch auf IRR zurueck.
            // OCW3 0x0A/0x0B kann danach explizit IRR/ISR waehlen.
            readRegSelect[chip] = 0;
            pollMode[chip] = false;
            specialMask[chip] = false;
            if (chip == 1) {
                updateCascadeRequest();
            }
            return;
        }

        if ((value & 0x08) != 0) {
            if ((value & 0x04) != 0) {
                pollMode[chip] = true;
            }
            if ((value & 0x02) != 0) {
                readRegSelect[chip] = value & 0x01;
            }
            if ((value & 0x40) != 0) {
                specialMask[chip] = (value & 0x20) != 0;
            }
            return;
        }

        int eoi = (value >>> 5) & 0x07;
        int level = value & 0x07;

        switch (eoi) {
            case 0x01: // Non-specific EOI
                clearHighestInService(chip);
                break;
            case 0x03: // Specific EOI
                inService[chip] &= ~(1 << level);
                notifyEOI(chip, level);
                break;
            case 0x05:
                clearHighestInService(chip);
                break;
            case 0x07:
                inService[chip] &= ~(1 << level);
                notifyEOI(chip, level);
                break;
        }
    }

    private void notifyEOI(int chip, int level) {
        if (chip == 1 || level == 2) {
            updateCascadeRequest();
        }
        // Nach EOI sofort prüfen ob ein weiterer IRQ bedient werden kann
        updateCpuLine();
    }

    private void writeData(int chip, int value) {
        if (TRACE_IRQ
                && (TRACE_IRQ_ALL
                        || initStep[chip] != 0
                        || (chip == 0 && ((value ^ mask[0]) & 0x02) != 0))) {
            System.out.printf(
                    "[PIC] data chip=%d val=%02X init=%d before mask=%02X/%02X base=%02X/%02X%n",
                    chip,
                    value & 0xFF,
                    initStep[chip],
                    mask[0] & 0xFF,
                    mask[1] & 0xFF,
                    vectorBase[0] & 0xFF,
                    vectorBase[1] & 0xFF);
        }
        switch (initStep[chip]) {
            case 1:
                vectorBase[chip] = value & 0xF8;
                initStep[chip] = singleMode[chip] ? (expectICW4[chip] ? 3 : 0) : 2;
                break;
            case 2:
                initStep[chip] = expectICW4[chip] ? 3 : 0;
                break;
            case 3:
                autoEoi[chip] = (value & 0x02) != 0;
                initStep[chip] = 0;
                break;
            default:
                mask[chip] = value & 0xFF;
                if (chip == 1) {
                    updateCascadeRequest();
                }
                break;
        }
    }

    private void clearHighestInService(int chip) {
        for (int i = 0; i < 8; i++) {
            if ((inService[chip] & (1 << i)) != 0) {
                inService[chip] &= ~(1 << i);
                notifyEOI(chip, i);
                return;
            }
        }
    }

    private int poll(int chip) {
        pollMode[chip] = false;

        int level = nextPendingIRQOnChip(chip);
        if (level < 0) {
            updateCpuLine();
            return 0x00;
        }

        int bit = 1 << level;
        request[chip] &= ~bit;
        if (!autoEoi[chip]) {
            inService[chip] |= bit;
        }
        if (chip == 1) {
            if (!autoEoi[0]) {
                inService[0] |= (1 << 2);
            }
            updateCascadeRequest();
        }
        updateCpuLine();
        return 0x80 | level;
    }

    private int nextPendingIRQ() {
        int masterPending = request[0] & ~mask[0] & 0xFF;
        int masterInService = inService[0] & 0xFF;

        for (int i = 0; i < 8; i++) {
            if ((masterPending & (1 << i)) == 0) {
                continue;
            }
            if (!canServicePriority(0, i, masterInService)) {
                continue;
            }
            if (i == 2) {
                int slaveLevel = nextPendingSlaveIRQ();
                if (slaveLevel >= 0) {
                    return slaveLevel + 8;
                }
                continue;
            }
            return i;
        }
        return -1;
    }

    private int nextPendingSlaveIRQ() {
        int slavePending = request[1] & ~mask[1] & 0xFF;
        int slaveInService = inService[1] & 0xFF;

        for (int i = 0; i < 8; i++) {
            if ((slavePending & (1 << i)) == 0) {
                continue;
            }
            if (canServicePriority(1, i, slaveInService)) {
                return i;
            }
        }
        return -1;
    }

    private int nextPendingIRQOnChip(int chip) {
        if (chip == 0) {
            int irq = nextPendingIRQ();
            return irq >= 0 && irq < 8 ? irq : (irq >= 8 ? 2 : -1);
        }
        return nextPendingSlaveIRQ();
    }

    private boolean canServicePriority(int chip, int level, int inServiceMask) {
        if (specialMask[chip]) {
            return (inServiceMask & (1 << level)) == 0;
        }
        for (int i = 0; i <= level; i++) {
            if ((inServiceMask & (1 << i)) != 0) {
                return false;
            }
        }
        return true;
    }

    private void updateCascadeRequest() {
        if (nextPendingSlaveIRQ() >= 0) {
            request[0] |= (1 << 2);
        } else {
            request[0] &= ~(1 << 2);
        }
    }

    /**
     * FIX: Nur die CPU-IRQ-Line aktualisieren wenn sich der Zustand tatsächlich ändert. Das
     * verhindert unnötige Toggles die zu Race-Conditions führen können.
     */
    private void updateCpuLine() {
        boolean pending = nextPendingIRQ() >= 0;
        if (pending != lastIrqLineState) {
            lastIrqLineState = pending;
            cpu.setIRQLine(pending);
        }
    }

    boolean isIrqInService(int irq) {
        irq = normalizeExternalIrq(irq);
        if (irq < 0 || irq > 15) {
            return false;
        }
        int chip = irq >>> 3;
        int bit = 1 << (irq & 7);
        return (inService[chip] & bit) != 0;
    }

    void afterStateRestore() {
        updateCascadeRequest();
        boolean pending = nextPendingIRQ() >= 0;
        lastIrqLineState = pending;
        cpu.setIRQLine(pending);
    }

    int readElcrPort(int port) {
        return elcr[port & 1] & 0xFF;
    }

    void writeElcrPort(int port, int value) {
        value &= 0xFF;
        if ((port & 1) == 0) {
            // IRQ0, IRQ1 und IRQ2 sind auf PC/AT immer edge-triggered.
            elcr[0] = value & 0xF8;
        } else {
            // IRQ8 (RTC) und IRQ13 (FPU) ebenfalls nicht level-triggered.
            elcr[1] = value & 0xDE;
        }
    }
}
