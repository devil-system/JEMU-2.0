/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Intel 8042 Keyboard Controller Emulation.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.awt.event.KeyEvent;
import jemu.core.cpu.I486;
import jemu.core.device.Device;

/**
 * Intel 8042 Keyboard Controller Emulation.
 *
 * <p>Port 0x60: Daten-Register (Lesen = Output Buffer, Schreiben = Input Buffer) Port 0x64:
 * Status-Register (Lesen) / Kommando-Register (Schreiben)
 *
 * <p>Status-Register (Port 0x64 Lesen): Bit 0: Output Buffer Full (OBF) - Daten zum Lesen bereit
 * Bit 1: Input Buffer Full (IBF) - Controller verarbeitet noch Bit 2: System Flag - nach Self-Test
 * gesetzt Bit 3: Command/Data - 0=Daten an Port 0x60, 1=Kommando an Port 0x64 Bit 4: Keyboard
 * Inhibit (1=Keyboard aktiv/nicht gesperrt) Bit 5: Transmit Timeout / Mouse OBF (AT) Bit 6: Receive
 * Timeout Bit 7: Parity Error
 *
 * <p>Input Port P1 (Kommando 0xC0): Bit 7: Keyboard Lock Switch (1 = entsperrt, 0 = gesperrt!) Bit
 * 6: Display Type (0 = Color, 1 = Mono) Bit 5: Manufacturing Jumper (1 = nicht installiert) Bit 4:
 * RAM Size (1 = >= 256 KB)
 */
final class PC486Keyboard extends Device {
    private static final boolean TRACE_KEYS = Boolean.getBoolean("jemu.pc486.keyboard.traceKeys");
    private static final boolean TRACE_IO = Boolean.getBoolean("jemu.pc486.keyboard.traceIo");

    /**
     * Kompatibilitaet zu einfachen Emulatoren/alten DOS-Spielen: Host-Tasten werden als echte
     * Tastaturaktivitaet behandelt, auch wenn ein Gast den 8042 oder das Keyboard-Scanning
     * versehentlich deaktiviert gelassen hat.
     */
    private static final boolean FORCE_ENABLE_ON_HOST_KEY =
            Boolean.parseBoolean(
                    System.getProperty("jemu.pc486.keyboard.forceEnableOnHostKey", "true"));

    /**
     * Viele DOS-Spiele werten fuer Bewegung nur die klassischen Keypad- Scancodes 48/4B/4D/50 aus
     * und ignorieren den E0-Prefix der separaten Cursor-Tasten. Der Vergleichsemulator entfernt
     * diesen Prefix im Set-1/Translation-Pfad ebenfalls.
     */
    private static final boolean SET1_CURSOR_KEYS_AS_KEYPAD =
            Boolean.parseBoolean(
                    System.getProperty("jemu.pc486.keyboard.set1CursorKeysAsKeypad", "false"));

    /** PCem/AT-8042 Set-2 -> Set-1 Translationstabelle. */
    private static final int[] AT_TRANSLATION = {
        0xff, 0x43, 0x41, 0x3f, 0x3d, 0x3b, 0x3c, 0x58,
        0x64, 0x44, 0x42, 0x40, 0x3e, 0x0f, 0x29, 0x59,
        0x65, 0x38, 0x2a, 0x70, 0x1d, 0x10, 0x02, 0x5a,
        0x66, 0x71, 0x2c, 0x1f, 0x1e, 0x11, 0x03, 0x5b,
        0x67, 0x2e, 0x2d, 0x20, 0x12, 0x05, 0x04, 0x5c,
        0x68, 0x39, 0x2f, 0x21, 0x14, 0x13, 0x06, 0x5d,
        0x69, 0x31, 0x30, 0x23, 0x22, 0x15, 0x07, 0x5e,
        0x6a, 0x72, 0x32, 0x24, 0x16, 0x08, 0x09, 0x5f,
        0x6b, 0x33, 0x25, 0x17, 0x18, 0x0b, 0x0a, 0x60,
        0x6c, 0x34, 0x35, 0x26, 0x27, 0x19, 0x0c, 0x61,
        0x6d, 0x73, 0x28, 0x74, 0x1a, 0x0d, 0x62, 0x6e,
        0x3a, 0x36, 0x1c, 0x1b, 0x75, 0x2b, 0x63, 0x76,
        0x55, 0x56, 0x77, 0x78, 0x79, 0x7a, 0x0e, 0x7b,
        0x7c, 0x4f, 0x7d, 0x4b, 0x47, 0x7e, 0x7f, 0x6f,
        0x52, 0x53, 0x50, 0x4c, 0x4d, 0x48, 0x01, 0x45,
        0x57, 0x4e, 0x51, 0x4a, 0x37, 0x49, 0x46, 0x54,
        0x80, 0x81, 0x82, 0x41, 0x54, 0x85, 0x86, 0x87,
        0x88, 0x89, 0x8a, 0x8b, 0x8c, 0x8d, 0x8e, 0x8f,
        0x90, 0x91, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97,
        0x98, 0x99, 0x9a, 0x9b, 0x9c, 0x9d, 0x9e, 0x9f,
        0xa0, 0xa1, 0xa2, 0xa3, 0xa4, 0xa5, 0xa6, 0xa7,
        0xa8, 0xa9, 0xaa, 0xab, 0xac, 0xad, 0xae, 0xaf,
        0xb0, 0xb1, 0xb2, 0xb3, 0xb4, 0xb5, 0xb6, 0xb7,
        0xb8, 0xb9, 0xba, 0xbb, 0xbc, 0xbd, 0xbe, 0xbf,
        0xc0, 0xc1, 0xc2, 0xc3, 0xc4, 0xc5, 0xc6, 0xc7,
        0xc8, 0xc9, 0xca, 0xcb, 0xcc, 0xcd, 0xce, 0xcf,
        0xd0, 0xd1, 0xd2, 0xd3, 0xd4, 0xd5, 0xd6, 0xd7,
        0xd8, 0xd9, 0xda, 0xdb, 0xdc, 0xdd, 0xde, 0xdf,
        0xe0, 0xe1, 0xe2, 0xe3, 0xe4, 0xe5, 0xe6, 0xe7,
        0xe8, 0xe9, 0xea, 0xeb, 0xec, 0xed, 0xee, 0xef,
        0xf0, 0xf1, 0xf2, 0xf3, 0xf4, 0xf5, 0xf6, 0xf7,
        0xf8, 0xf9, 0xfa, 0xfb, 0xfc, 0xfd, 0xfe, 0xff
    };

    /**
     * PCem/AT-kompatible Verzögerung zwischen zwei Bytes im 8042 Output Buffer.
     *
     * <p>Der alte Wert 4 war viel zu kurz: Bei E0-Sequenzen wurde das zweite Byte noch innerhalb
     * desselben IRQ1-Handlers in den Output Buffer geladen. Viele BIOS-/DOS-Extender-Handler lesen
     * dann versehentlich beide Bytes im selben Interrupt oder konsumieren das zweite Byte bei ihrer
     * 0xAD/0xAE-Sequenz; dadurch sieht das Spiel nur den E0-Prefix bzw. gar keine verwertbare
     * Taste. PCem gibt die nächsten Bytes erst per Timer nach ca. 100 us frei. 4096
     * Emulations-Ticks sind als Default nahe genug und per Property abstimmbar.
     */
    private static final int OUTPUT_DELAY_CYCLES =
            Integer.getInteger("jemu.pc486.keyboard.outputDelayCycles", 4096);

    private static final boolean EMULATE_TYPEMATIC =
            Boolean.parseBoolean(System.getProperty("jemu.pc486.keyboard.typematic", "true"));
    private static final int TYPEMATIC_DELAY_CYCLES =
            Integer.getInteger("jemu.pc486.keyboard.typematicDelayCycles", 12_000_000);
    private static final int TYPEMATIC_PERIOD_CYCLES =
            Integer.getInteger("jemu.pc486.keyboard.typematicPeriodCycles", 2_000_000);

    private final PC486PIC pic;
    private final I486 cpu;
    private PC486Memory memory;
    private PC486Mouse mouse;

    // ─── Output Buffer (Daten die der Host per Port 0x60 liest) ──────────
    private final int[] ctrlQueue = new int[32];
    private int ctrlReadPos;
    private int ctrlWritePos;
    private int ctrlCount;

    private final int[] keyQueue = new int[64];
    private final int[] keyQueueScan = new int[64];
    private final boolean[] keyQueueReleased = new boolean[64];
    private final boolean[] keyQueueRepeat = new boolean[64];
    private int keyReadPos;
    private int keyWritePos;
    private int keyCount;

    private final int[] mouseQueue = new int[64];
    private int mouseReadPos;
    private int mouseWritePos;
    private int mouseCount;

    private final int[] mouseResponseQueue = new int[32];
    private int mouseResponseReadPos;
    private int mouseResponseWritePos;
    private int mouseResponseCount;

    private boolean outputFull;
    private boolean outputAux;
    private boolean outputAuxPacket;
    private boolean outputKeyScanCode;
    private int outputKeyScan = -1;
    private boolean outputKeyReleased;
    private boolean outputKeyRepeat;
    private int outputValue;
    private int lastOutputValue;
    private int outputDelay;
    private int enqueueScan = -1;
    private boolean enqueueReleased;
    private boolean enqueueRepeat;

    // ─── Controller Command Byte (Kommando 0x20/0x60) ────────────────────
    private int commandByte;

    /** 8042 output port. PCem initialisiert ihn mit 0xCF; Bit 1 ist A20. */
    private int controllerOutputPort;

    // ─── Status-Register-Bits ────────────────────────────────────────────
    private boolean systemFlag;
    private boolean inputBufferFull;
    private boolean lastWasCommand;

    // ─── Ausstehende Kommandos ───────────────────────────────────────────
    private int pendingControllerCommand;
    private int pendingKeyboardCommand;

    // ─── Keyboard-Zustand ────────────────────────────────────────────────
    /**
     * Controllerseitige Tastatur-Schnittstelle (8042-Command-Byte Bit 4 bzw. Kommandos 0xAD/0xAE).
     * Das ist nicht dasselbe wie das Keyboard-eigene Scanning, das per 0xF4/0xF5 geschaltet wird.
     */
    private boolean keyboardInterfaceEnabled;

    /** Keyboard-eigenes Make/Break-Scanning (Kommandos 0xF4/0xF5/0xF6). */
    private boolean keyboardScanningEnabled;

    /** Aktueller nativer Tastatur-Scancode-Satz (AT-Default: Set 2). */
    private int keyboardScanSet;

    /** PCem-kompatibel: F0 im Set-2-Strom wird bei Translation verschluckt. */
    private boolean translationReleasePending;

    private boolean auxPortEnabled;
    private boolean keyboardReset;
    private final boolean[] hostKeyDown = new boolean[1024];
    private int typematicKeyCode = -1;
    private int typematicScan = -1;
    private int typematicDelay;
    private int typematicPeriod;

    private int selfTestDelay;
    private int keyboardResetDelay;

    PC486Keyboard(PC486PIC pic, I486 cpu) {
        super("PC AT Keyboard Controller (8042)");
        this.pic = pic;
        this.cpu = cpu;
    }

    void setMemory(PC486Memory memory) {
        this.memory = memory;
    }

    void setMouse(PC486Mouse mouse) {
        this.mouse = mouse;
        if (mouse != null) {
            mouse.setController(this);
        }
    }

    void afterStateRestore() {
        if (memory != null) {
            memory.setKeyboardA20((controllerOutputPort & 0x02) != 0);
        }
        // A saved host key in OBF is not hardware state generated by the
        // guest. Replaying it after loading a state causes keys pressed long
        // before the snapshot to appear minutes later.
        if (outputFull && !outputAux && outputKeyScanCode) {
            outputFull = false;
            outputAux = false;
            outputAuxPacket = false;
            outputKeyScanCode = false;
            outputKeyScan = -1;
            outputKeyReleased = false;
            outputKeyRepeat = false;
            outputValue = 0;
            outputDelay = 0;
            pic.cancelIRQ(1);
        }
        clearHostKeyDownState();
        clearQueuedHostKeys();
        removeHostShortcutModifierMakesFromKeyQueue();
        clearBiosKeyboardBuffer();
        clearBiosModifierFlags();
        scheduleOutput();
    }

    private void clearHostKeyDownState() {
        for (int i = 0; i < hostKeyDown.length; i++) {
            hostKeyDown[i] = false;
        }
        stopTypematic();
    }

    private void clearQueuedHostKeys() {
        keyReadPos = 0;
        keyWritePos = 0;
        keyCount = 0;
        if (!outputFull || !outputAux) {
            pic.cancelIRQ(1);
        }
    }

    private void clearBiosKeyboardBuffer() {
        if (memory == null) {
            return;
        }
        int tail = readPhysicalWord(0x41C);
        if (tail < 0x1E || tail > 0x3E || (tail & 1) != 0) {
            tail = 0x1E;
        }
        writePhysicalWord(0x41A, tail);
        writePhysicalWord(0x41C, tail);
    }

    private void clearBiosModifierFlags() {
        if (memory == null) {
            return;
        }
        memory.writeByte(0x417, memory.readByte(0x417) & 0xF0);
        memory.writeByte(0x418, memory.readByte(0x418) & 0xF0);
    }

    private int readPhysicalWord(int address) {
        return (memory.readByte(address) & 0xFF) | ((memory.readByte(address + 1) & 0xFF) << 8);
    }

    private void writePhysicalWord(int address, int value) {
        memory.writeByte(address, value & 0xFF);
        memory.writeByte(address + 1, (value >>> 8) & 0xFF);
    }

    private boolean isHostShortcutModifierMake(int value) {
        switch (value & 0xFF) {
            case 0x1D: // Ctrl
            case 0x2A: // Left Shift
            case 0x36: // Right Shift
            case 0x38: // Alt
                return true;
            default:
                return false;
        }
    }

    private void removeHostShortcutModifierMakesFromKeyQueue() {
        if (keyCount <= 0) {
            return;
        }

        int kept = 0;
        for (int i = 0; i < keyCount; i++) {
            int pos = (keyReadPos + i) & (keyQueue.length - 1);
            int value = keyQueue[pos] & 0xFF;
            if (!isHostShortcutModifierMake(value)) {
                keyQueue[kept] = value;
                keyQueueScan[kept] = keyQueueScan[pos];
                keyQueueReleased[kept] = keyQueueReleased[pos];
                keyQueueRepeat[kept] = keyQueueRepeat[pos];
                kept++;
            }
        }
        keyReadPos = 0;
        keyWritePos = kept & (keyQueue.length - 1);
        keyCount = kept;
    }

    void setAuxPortEnabledFromBios(boolean enabled) {
        auxPortEnabled = enabled;
        if (enabled) {
            commandByte &= ~0x20;
            scheduleOutput();
        } else {
            commandByte |= 0x20;
            discardLoadedMousePacket();
            pic.cancelIRQ(12);
        }
    }

    void setAuxIrqEnabledFromBios(boolean enabled) {
        if (enabled) {
            commandByte |= 0x02;
            if (outputFull && outputAux) {
                fireIRQForCurrentByte();
            }
        } else {
            commandByte &= ~0x02;
            pic.cancelIRQ(12);
        }
    }

    private void setA20(boolean enabled) {
        if (enabled) {
            controllerOutputPort |= 0x02;
        } else {
            controllerOutputPort &= ~0x02;
        }
        if (memory != null) {
            memory.setKeyboardA20(enabled);
        } else if (cpu != null) {
            cpu.setA20(enabled);
        }
    }

    @Override
    public void reset() {
        ctrlReadPos = 0;
        ctrlWritePos = 0;
        ctrlCount = 0;
        keyReadPos = 0;
        keyWritePos = 0;
        keyCount = 0;
        mouseReadPos = 0;
        mouseWritePos = 0;
        mouseCount = 0;
        mouseResponseReadPos = 0;
        mouseResponseWritePos = 0;
        mouseResponseCount = 0;
        outputFull = false;
        outputAux = false;
        outputAuxPacket = false;
        outputKeyScanCode = false;
        outputKeyScan = -1;
        outputKeyReleased = false;
        outputKeyRepeat = false;
        lastOutputValue = 0;
        outputValue = 0;
        outputDelay = 0;
        enqueueScan = -1;
        enqueueReleased = false;
        enqueueRepeat = false;

        // IRQ1 + IRQ12 enabled, System Flag gesetzt, Translation an
        commandByte = 0x47;
        controllerOutputPort = 0xCF;
        systemFlag = true;
        inputBufferFull = false;
        lastWasCommand = false;

        pendingControllerCommand = -1;
        pendingKeyboardCommand = -1;

        keyboardInterfaceEnabled = true;
        keyboardScanningEnabled = true;
        keyboardScanSet = 2;
        translationReleasePending = false;
        auxPortEnabled = true;
        keyboardReset = false;
        for (int i = 0; i < hostKeyDown.length; i++) {
            hostKeyDown[i] = false;
        }
        stopTypematic();
        selfTestDelay = 0;
        keyboardResetDelay = 0;
        setA20(true);
    }

    // ════════════════════════════════════════════════════════════════════
    //  Port-Zugriff
    // ════════════════════════════════════════════════════════════════════
    @Override
    public int readPort(int port) {
        switch (port & 0xFFFF) {
            case 0x60:
                return readOutputBuffer();
            case 0x64:
                return readStatus();
            default:
                return 0xFF;
        }
    }

    @Override
    public void writePort(int port, int value) {
        value &= 0xFF;
        switch (port & 0xFFFF) {
            case 0x60:
                writeInputBuffer(value);
                break;
            case 0x64:
                writeCommandRegister(value);
                break;
        }
    }

    private int readStatus() {
        processDelayed();

        int status = 0;

        if (outputFull) {
            status |= 0x01;
            if (outputAux) {
                status |= 0x20;
            }
        }

        if (inputBufferFull) {
            status |= 0x02;
        }

        if (systemFlag) {
            status |= 0x04;
        }

        if (lastWasCommand) {
            status |= 0x08;
        }

        // Bit 4 ist der physische Keyboard-Lock-Schalter. Der bleibt bei uns
        // immer "unlocked", auch wenn Kommando 0xAD Scancodes sperrt.
        status |= 0x10;

        return status;
    }

    private int readOutputBuffer() {
        processDelayed();

        if (!outputFull) {
            if (TRACE_IO) {
                System.out.printf(
                        "[KBD/IO] read60 empty cb=%02X scanSet=%d q(ctrl=%d key=%d mr=%d mp=%d)%n",
                        commandByte & 0xFF,
                        keyboardScanSet,
                        ctrlCount,
                        keyCount,
                        mouseResponseCount,
                        mouseCount);
            }
            // OBF indicates new data, but reading does not erase the data latch.
            return lastOutputValue;
        }

        int value = outputValue & 0xFF;
        lastOutputValue = value;
        boolean aux = outputAux;
        boolean keyScan = outputKeyScanCode;
        if (TRACE_IO) {
            System.out.printf(
                    "[KBD/IO] read60 value=%02X aux=%s key=%s cb=%02X scanSet=%d q(ctrl=%d key=%d mr=%d mp=%d)%n",
                    value,
                    Boolean.toString(aux),
                    Boolean.toString(keyScan),
                    commandByte & 0xFF,
                    keyboardScanSet,
                    ctrlCount,
                    keyCount,
                    mouseResponseCount,
                    mouseCount);
        }
        outputFull = false;
        outputAux = false;
        outputAuxPacket = false;
        outputKeyScanCode = false;
        outputKeyScan = -1;
        outputKeyReleased = false;
        outputKeyRepeat = false;
        outputValue = 0;
        // PS/2 AUX interrupts are edge-triggered in 86Box/the real AT KBC
        // model: reading port 0x60 clears OBF, but it must not erase an IRQ12
        // request that the PIC has already latched. IRQ1 stays level-like here
        // to preserve the existing keyboard polling behaviour.
        if (!aux) {
            pic.cancelIRQ(1);
        }

        scheduleOutput();

        return value;
    }

    private void writeCommandRegister(int value) {
        if (TRACE_IO) {
            System.out.printf(
                    "[KBD/IO] write64 cmd=%02X cb=%02X outFull=%s q(ctrl=%d key=%d)%n",
                    value & 0xFF,
                    commandByte & 0xFF,
                    Boolean.toString(outputFull),
                    ctrlCount,
                    keyCount);
        }
        lastWasCommand = true;
        pendingControllerCommand = -1;

        switch (value) {
            case 0x20:
                enqueueOutput(commandByte);
                break;

            case 0x60:
                pendingControllerCommand = 0x60;
                break;

            case 0xAA:
                // Controller-Selftest: typische AT/PS2-Defaults wiederherstellen
                commandByte = 0x47;
                controllerOutputPort = 0xCF;
                systemFlag = true;
                keyboardInterfaceEnabled = true;
                keyboardScanningEnabled = true;
                keyboardScanSet = 2;
                translationReleasePending = false;
                auxPortEnabled = true;
                pendingControllerCommand = -1;
                pendingKeyboardCommand = -1;
                enqueueOutput(0x55);
                break;

            case 0xAB:
                enqueueOutput(0x00);
                break;

            case 0xA7:
                auxPortEnabled = false;
                commandByte |= 0x20;
                pic.cancelIRQ(12);
                break;

            case 0xA8:
                auxPortEnabled = true;
                commandByte &= ~0x20;
                scheduleOutput();
                break;

            case 0xA9:
                enqueueOutput(0x00);
                break;

            case 0xAC:
                enqueueOutput(0x00);
                break;

            case 0xAD:
                keyboardInterfaceEnabled = false;
                commandByte |= 0x10;
                break;

            case 0xAE:
                keyboardInterfaceEnabled = true;
                commandByte &= ~0x10;
                scheduleOutput();
                break;

                // ─── Read Controller Input Port (P1) ─────────────────────
                // Bit 7: Keyboard Lock (1 = entsperrt)
                // Bit 6: Display Type (0 = Color)
                // Bit 5: Manufacturing Jumper (1 = nicht installiert)
                // Bit 4: RAM Size (1 = >= 256 KB)
            case 0xC0:
                enqueueOutput(0xB0); // 1011_0000
                break;

                // ─── Read Controller Output Port ─────────────────────────
            case 0xD0:
                // PCem/AT-kompatibel: D0 liest den echten 8042-Output-Port,
                // nicht einen synthetischen OBF-Status. Viele A20-Routinen
                // lesen D0, setzen/loeschen Bit 1 und schreiben per D1 zurueck.
                if (cpu != null && cpu.isA20Enabled()) {
                    controllerOutputPort |= 0x02;
                } else {
                    controllerOutputPort &= ~0x02;
                }
                enqueueOutput(controllerOutputPort & 0xFF);
                break;

            case 0xD1:
                pendingControllerCommand = 0xD1;
                break;

            case 0xD2:
                pendingControllerCommand = 0xD2;
                break;

            case 0xD3:
                pendingControllerCommand = 0xD3;
                break;

            case 0xD4:
                pendingControllerCommand = 0xD4;
                break;

            case 0xDD:
                setA20(false);
                break;

            case 0xDF:
                setA20(true);
                break;

            case 0xE0:
                enqueueOutput(0x00);
                break;

            case 0xFE:
                // Externer Reset via Keyboard-Controller. Statt nur die CPU
                // selbst neu zu starten (cpu.reset()), delegieren wir an den
                // PC486-Listener, damit CMOS gesichert, HDD-Images geflusht
                // und Cold-Boot-CMOS-Flags gesetzt werden - sonst kann das
                // BIOS nach Win95-Setup-Reboot die MBR nicht lesen.
                if (cpu != null) {
                    if (cpu instanceof PC486CPU) {
                        ((PC486CPU) cpu).requestSystemReset();
                    } else {
                        cpu.reset();
                    }
                }
                break;

            case 0xFF:
                break;

            default:
                if (value >= 0x21 && value <= 0x3F) {
                    enqueueOutput(0x00);
                } else if (value >= 0x61 && value <= 0x7F) {
                    pendingControllerCommand = value;
                }
                break;
        }
    }

    private void writeInputBuffer(int value) {
        if (TRACE_IO) {
            System.out.printf(
                    "[KBD/IO] write60 value=%02X pendingCtrl=%02X pendingKey=%02X cb=%02X scanSet=%d%n",
                    value & 0xFF,
                    pendingControllerCommand & 0xFF,
                    pendingKeyboardCommand & 0xFF,
                    commandByte & 0xFF,
                    keyboardScanSet);
        }
        lastWasCommand = false;

        if (pendingControllerCommand >= 0) {
            int cmd = pendingControllerCommand;
            pendingControllerCommand = -1;

            switch (cmd) {
                case 0x60:
                    commandByte = value;
                    if ((commandByte & 0x40) == 0) {
                        translationReleasePending = false;
                    }
                    systemFlag = (value & 0x04) != 0;
                    keyboardInterfaceEnabled = (value & 0x10) == 0;
                    auxPortEnabled = (value & 0x20) == 0;
                    if ((commandByte & 0x01) == 0) {
                        pic.cancelIRQ(1);
                    } else if (outputFull && !outputAux) {
                        fireIRQForCurrentByte();
                    }
                    if (!auxPortEnabled) {
                        discardLoadedMousePacket();
                        pic.cancelIRQ(12);
                    } else if ((commandByte & 0x02) != 0 && outputFull && outputAux) {
                        fireIRQForCurrentByte();
                    }
                    scheduleOutput();
                    break;

                case 0xD1:
                    // Kommando 0xD1 an Port 0x60: schreibt ins Output-Port
                    // des KBC. Bit 0 = Pulse-Reset, Bit 1 = A20-Gate.
                    controllerOutputPort = value & 0xFF;
                    if (cpu != null) {
                        setA20((value & 0x02) != 0);
                        if ((value & 0x01) == 0) {
                            // Pulse-Reset ausgeloest durch den Host. Wie bei
                            // Port 0xFE fuehren wir den vollen System-Reset
                            // durch (CMOS sichern, HDD flushen).
                            if (cpu instanceof PC486CPU) {
                                ((PC486CPU) cpu).requestSystemReset();
                            } else {
                                cpu.reset();
                            }
                        }
                    }
                    break;

                case 0xD2:
                    enqueueOutput(value);
                    break;

                case 0xD3:
                    enqueueMouseByte(value);
                    break;

                case 0xD4:
                    if (mouse != null) {
                        auxPortEnabled = true;
                        commandByte &= ~0x20;
                        mouse.writeCommand(value);
                    }
                    break;

                default:
                    break;
            }
            return;
        }

        // PCem/realistic behaviour: any write to the keyboard device (not an
        // 8042-controller data phase) re-enables the keyboard interface bit.
        keyboardInterfaceEnabled = true;
        commandByte &= ~0x10;

        if (pendingKeyboardCommand >= 0) {
            int kcmd = pendingKeyboardCommand;
            pendingKeyboardCommand = -1;

            switch (kcmd) {
                case 0xED:
                    // LED-Bits werden derzeit nicht visualisiert; korrekt ist
                    // aber ein ACK, damit Treiber nicht auf RESEND/Timeout gehen.
                    enqueueOutput(0xFA);
                    break;
                case 0xF0:
                    handleKeyboardScanSetCommand(value);
                    break;
                case 0xF3:
                    // Typematic-Rate/Delay wird von der Emulation festgelegt.
                    enqueueOutput(0xFA);
                    break;
                default:
                    enqueueOutput(0xFA);
                    break;
            }
            return;
        }

        switch (value) {
            case 0xED:
                enqueueOutput(0xFA);
                pendingKeyboardCommand = 0xED;
                break;

            case 0xEE:
                enqueueOutput(0xEE);
                break;

            case 0xF0:
                enqueueOutput(0xFA);
                pendingKeyboardCommand = 0xF0;
                break;

            case 0xF2:
                enqueueOutput(0xFA);
                enqueueOutput(0xAB);
                enqueueOutput(0x83);
                break;

            case 0xF3:
                enqueueOutput(0xFA);
                pendingKeyboardCommand = 0xF3;
                break;

            case 0xF4:
                keyboardScanningEnabled = true;
                enqueueOutput(0xFA);
                scheduleOutput();
                break;

            case 0xF5:
                setKeyboardDefaults();
                keyboardScanningEnabled = false;
                enqueueOutput(0xFA);
                break;

            case 0xF6:
                setKeyboardDefaults();
                keyboardScanningEnabled = true;
                enqueueOutput(0xFA);
                scheduleOutput();
                break;

            case 0xFF:
                enqueueOutput(0xFA);
                enqueueOutput(0xAA);
                setKeyboardDefaults();
                keyboardScanningEnabled = true;
                scheduleOutput();
                break;

            default:
                enqueueOutput(0xFA);
                break;
        }
    }

    private void setKeyboardDefaults() {
        keyboardScanSet = 2;
        translationReleasePending = false;
        stopTypematic();
    }

    private void handleKeyboardScanSetCommand(int value) {
        value &= 0xFF;
        enqueueOutput(0xFA);
        if (value == 0x00) {
            enqueueOutput(keyboardScanSet & 0xFF);
        } else if (value >= 0x01 && value <= 0x03) {
            keyboardScanSet = value;
            translationReleasePending = false;
        }
    }

    private boolean canDeliverKeyboardScanCode() {
        // Der 8042 kennt den In-Service-Zustand des 8259 nicht. Sobald der
        // Host OBF gelesen hat, darf das naechste Tastaturbyte nachruecken,
        // auch wenn der vorherige IRQ1-Handler sein EOI noch nicht gesendet
        // hat. Der edge-triggered PIC haelt die neue Flanke im IRR fest.
        // Eine Kopplung an ISR1 staut sonst bei einem verspaeteten/verlorenen
        // EOI beliebig viele alte Host-Tasten und spielt sie spaeter nach.
        return keyboardInterfaceEnabled && keyboardScanningEnabled;
    }

    private boolean useSet1Output() {
        // 8042-Translation (Command-Byte Bit 6) ist der klassische BIOS/DOS-
        // Pfad: die AT-Tastatur sendet nativ Set 2, der Controller liefert dem
        // Host Set 1. Protected-Mode-Treiber schalten diese Translation oft ab
        // und erwarten dann echte Set-2-Bytes (Break = F0 + Makecode).
        return keyboardScanSet == 1 || (commandByte & 0x40) != 0;
    }

    private void enqueueOutput(int value) {
        enqueueCtrlByte(value);
    }

    void enqueueMouseByte(int value) {
        enqueueMouseResponseQueue(value);
    }

    void enqueueMousePacketByte(int value) {
        enqueueMouseQueue(value);
    }

    private void enqueueCtrlByte(int value) {
        if (ctrlCount >= ctrlQueue.length) {
            ctrlReadPos = (ctrlReadPos + 1) & (ctrlQueue.length - 1);
            ctrlCount--;
        }
        ctrlQueue[ctrlWritePos] = value & 0xFF;
        ctrlWritePos = (ctrlWritePos + 1) & (ctrlQueue.length - 1);
        ctrlCount++;
        // PCem‑X‑style: queue and deliver via normal cycle() path.
        // Immediate loadOutputBuffer() steals the IRQ and can race
        // with BIOS polling loops (the IRQ handler reads the byte
        // before the polling code does → OBF stays 0 → hang).
        scheduleOutput();
    }

    private void enqueueKeyByte(int value) {
        if (keyCount >= keyQueue.length) {
            keyReadPos = (keyReadPos + 1) & (keyQueue.length - 1);
            keyCount--;
        }
        keyQueue[keyWritePos] = value & 0xFF;
        keyQueueScan[keyWritePos] = enqueueScan;
        keyQueueReleased[keyWritePos] = enqueueReleased;
        keyQueueRepeat[keyWritePos] = enqueueRepeat;
        keyWritePos = (keyWritePos + 1) & (keyQueue.length - 1);
        keyCount++;
        scheduleOutput();
    }

    private void enqueueMouseQueue(int value) {
        if (mouseCount >= mouseQueue.length) {
            mouseReadPos = (mouseReadPos + 1) & (mouseQueue.length - 1);
            mouseCount--;
        }
        mouseQueue[mouseWritePos] = value & 0xFF;
        mouseWritePos = (mouseWritePos + 1) & (mouseQueue.length - 1);
        mouseCount++;
        scheduleOutput();
    }

    private void enqueueMouseResponseQueue(int value) {
        if (mouseResponseCount >= mouseResponseQueue.length) {
            mouseResponseReadPos = (mouseResponseReadPos + 1) & (mouseResponseQueue.length - 1);
            mouseResponseCount--;
        }
        mouseResponseQueue[mouseResponseWritePos] = value & 0xFF;
        mouseResponseWritePos = (mouseResponseWritePos + 1) & (mouseResponseQueue.length - 1);
        mouseResponseCount++;
        scheduleOutput();
    }

    private void clearMousePacketQueue() {
        mouseReadPos = 0;
        mouseWritePos = 0;
        mouseCount = 0;
    }

    int queuedAuxByteCount() {
        return mouseResponseCount + mouseCount + (outputFull && outputAux ? 1 : 0);
    }

    private void discardLoadedMousePacket() {
        if (!outputFull || !outputAux || !outputAuxPacket) {
            return;
        }
        outputFull = false;
        outputAux = false;
        outputAuxPacket = false;
        outputKeyScanCode = false;
        outputKeyScan = -1;
        outputKeyReleased = false;
        outputKeyRepeat = false;
        outputValue = 0;
        scheduleOutput();
    }

    private void loadOutputBuffer() {
        if (outputFull) {
            return;
        }

        if (ctrlCount > 0) {
            outputValue = ctrlQueue[ctrlReadPos] & 0xFF;
            ctrlReadPos = (ctrlReadPos + 1) & (ctrlQueue.length - 1);
            ctrlCount--;
            outputAux = false;
            outputAuxPacket = false;
            outputKeyScanCode = false;
            outputKeyScan = -1;
            outputKeyReleased = false;
            outputKeyRepeat = false;
            outputFull = true;
            fireIRQForCurrentByte();
            return;
        }

        if (keyCount > 0 && canDeliverKeyboardScanCode()) {
            outputValue = keyQueue[keyReadPos] & 0xFF;
            outputKeyScan = keyQueueScan[keyReadPos];
            outputKeyReleased = keyQueueReleased[keyReadPos];
            outputKeyRepeat = keyQueueRepeat[keyReadPos];
            keyReadPos = (keyReadPos + 1) & (keyQueue.length - 1);
            keyCount--;
            outputAux = false;
            outputAuxPacket = false;
            outputKeyScanCode = true;
            outputFull = true;
            if (TRACE_IO) {
                System.out.printf(
                        "[KBD/IO] load key byte=%02X cb=%02X scanSet=%d remaining=%d%n",
                        outputValue & 0xFF, commandByte & 0xFF, keyboardScanSet, keyCount);
            }
            fireIRQForCurrentByte();
            return;
        }

        if (mouseResponseCount > 0) {
            outputValue = mouseResponseQueue[mouseResponseReadPos] & 0xFF;
            mouseResponseReadPos = (mouseResponseReadPos + 1) & (mouseResponseQueue.length - 1);
            mouseResponseCount--;
            outputAux = true;
            outputAuxPacket = false;
            outputKeyScanCode = false;
            outputKeyScan = -1;
            outputKeyReleased = false;
            outputKeyRepeat = false;
            outputFull = true;
            fireIRQForCurrentByte();
            return;
        }

        if ((commandByte & 0x02) == 0) {
            return;
        }

        while (mouseCount > 0) {
            outputValue = mouseQueue[mouseReadPos] & 0xFF;
            mouseReadPos = (mouseReadPos + 1) & (mouseQueue.length - 1);
            mouseCount--;
            if (!auxPortEnabled) {
                continue;
            }
            outputAux = true;
            outputAuxPacket = true;
            outputKeyScanCode = false;
            outputKeyScan = -1;
            outputKeyReleased = false;
            outputKeyRepeat = false;
            outputFull = true;
            fireIRQForCurrentByte();
            return;
        }
    }

    /**
     * FIX: IRQ-Signalisierung über clear+request Paar. Dadurch sieht der PIC eine saubere 0→1
     * Flanke, auch wenn der vorherige IRQ vom gleichen Typ noch nicht vollständig abgehandelt
     * wurde. Das verhindert verlorene IRQs bei schneller Scancode-Folge.
     */
    private void fireIRQForCurrentByte() {
        if (!outputFull) {
            return;
        }
        if (outputAux) {
            if (auxPortEnabled && (commandByte & 0x02) != 0) {
                pic.pulseIRQ(12);
            }
        } else if (outputKeyScanCode || (commandByte & 0x01) != 0) {
            // Der Vergleichsemulator loest IRQ1 fuer echte Host-Key-Events
            // unabhaengig vom 8042-Command-Byte aus. Das hilft bei DOS-
            // Extendern/Spielen, die das Command-Byte nicht sauber pflegen.
            pic.pulseIRQ(1);
        }
    }

    private void scheduleOutput() {
        if (outputFull || outputDelay > 0 || !hasDeliverableByte()) {
            return;
        }
        outputDelay = OUTPUT_DELAY_CYCLES;
    }

    private boolean hasDeliverableByte() {
        return ctrlCount > 0
                || (canDeliverKeyboardScanCode() && keyCount > 0)
                || mouseResponseCount > 0
                || (auxPortEnabled && (commandByte & 0x02) != 0 && mouseCount > 0);
    }

    @Override
    public void cycle() {
        advanceCycles(1);
    }

    void advanceCycles(int cycles) {
        if (cycles <= 0) {
            return;
        }
        if (outputFull) {
            return;
        }
        if (outputDelay > 0) {
            outputDelay -= cycles;
            if (outputDelay > 0) {
                return;
            }
            outputDelay = 0;
        }
        updateTypematic(cycles);
        if (hasDeliverableByte()) {
            loadOutputBuffer();
        }
    }

    private void processDelayed() {
        if (outputFull) {
            return;
        }
        if (outputDelay > 0) {
            outputDelay--;
        }
        if (outputDelay <= 0 && hasDeliverableByte()) {
            outputDelay = 0;
            loadOutputBuffer();
        } else {
            scheduleOutput();
        }
    }

    void keyPressed(KeyEvent event) {
        if (event == null) {
            return;
        }
        keyPressed(event.getKeyCode(), event.getKeyLocation());
    }

    void keyPressed(int keyCode) {
        keyPressed(keyCode, KeyEvent.KEY_LOCATION_UNKNOWN);
    }

    private void keyPressed(int keyCode, int keyLocation) {
        if (keyCode == KeyEvent.VK_CLEAR) {
            keyCode = KeyEvent.VK_ALT;
        }
        if (keyCode >= 0 && keyCode < hostKeyDown.length) {
            // AWT sendet je nach Plattform Auto-Repeat als wiederholte
            // keyPressed-Events ohne dazwischenliegendes keyReleased. Wir
            // unterdruecken Host-Repeat und erzeugen bei Bedarf unten eine
            // deterministische AT-Typematic-Wiederholung.
            if (hostKeyDown[keyCode]) {
                return;
            }
            hostKeyDown[keyCode] = true;
        }
        if (TRACE_KEYS) {
            System.out.println("[KBD] keyPressed " + keyCode + " loc=" + keyLocation);
        }
        acceptHostKeyboardInput();
        int scan = translateToSet1(keyCode, keyLocation);
        if (scan < 0) {
            return;
        }
        if (TRACE_KEYS || TRACE_IO) {
            System.out.printf(
                    "[KBD] make key=%d loc=%d set1=%03X cb=%02X scanSet=%d translate=%s%n",
                    keyCode,
                    keyLocation,
                    scan,
                    commandByte & 0xFF,
                    keyboardScanSet,
                    Boolean.toString((commandByte & 0x40) != 0));
        }
        enqueueScanCodeValue(scan, false);
        startTypematic(keyCode, scan);
    }

    void keyReleased(KeyEvent event) {
        if (event == null) {
            return;
        }
        keyReleased(event.getKeyCode(), event.getKeyLocation());
    }

    void keyReleased(int keyCode) {
        keyReleased(keyCode, KeyEvent.KEY_LOCATION_UNKNOWN);
    }

    private void keyReleased(int keyCode, int keyLocation) {
        if (keyCode == KeyEvent.VK_CLEAR) {
            keyCode = KeyEvent.VK_ALT;
        }
        if (keyCode >= 0 && keyCode < hostKeyDown.length) {
            if (!hostKeyDown[keyCode]) {
                // Release ohne Make ignorieren; verhindert doppelte Breakcodes
                // nach Fokuswechseln/Host-Repeat-Eigenheiten.
                return;
            }
            hostKeyDown[keyCode] = false;
        }
        acceptHostKeyboardInput();
        int scan = translateToSet1(keyCode, keyLocation);
        if (scan < 0) {
            return;
        }
        if (TRACE_KEYS || TRACE_IO) {
            System.out.printf(
                    "[KBD] break key=%d loc=%d set1=%03X cb=%02X scanSet=%d translate=%s%n",
                    keyCode,
                    keyLocation,
                    scan,
                    commandByte & 0xFF,
                    keyboardScanSet,
                    Boolean.toString((commandByte & 0x40) != 0));
        }
        if (typematicKeyCode == keyCode) {
            stopTypematic();
        }
        // Wichtig: bereits geplante Typematic-Makecodes derselben Taste aus der
        // KBC-Warteschlange entfernen. Sonst liest DOS/Spiel erst noch alte
        // Makecodes, bevor der Breakcode ankommt -> Taste wirkt klebrig.
        discardLoadedMakeScanCode(scan);
        removeQueuedMakeScanCodes(scan);
        enqueueScanCodeValue(scan, true);
    }

    private void acceptHostKeyboardInput() {
        if (!FORCE_ENABLE_ON_HOST_KEY) {
            return;
        }
        keyboardInterfaceEnabled = true;
        keyboardScanningEnabled = true;
        commandByte &= ~0x10;
    }

    void releaseAllKeys() {
        for (int keyCode = 0; keyCode < hostKeyDown.length; keyCode++) {
            if (hostKeyDown[keyCode]) {
                hostKeyDown[keyCode] = false;
                int scan = translateToSet1(keyCode);
                if (scan >= 0) {
                    discardLoadedMakeScanCode(scan);
                    removeQueuedMakeScanCodes(scan);
                    enqueueScanCodeValue(scan, true);
                }
            }
        }
        stopTypematic();
    }

    private void removeQueuedMakeScanCodes(int scan) {
        if (keyCount <= 0) {
            return;
        }

        int kept = 0;
        for (int i = 0; i < keyCount; i++) {
            int pos = (keyReadPos + i) & (keyQueue.length - 1);
            if (keyQueueScan[pos] == scan && !keyQueueReleased[pos] && keyQueueRepeat[pos]) {
                continue;
            }
            keyQueue[kept] = keyQueue[pos];
            keyQueueScan[kept] = keyQueueScan[pos];
            keyQueueReleased[kept] = keyQueueReleased[pos];
            keyQueueRepeat[kept] = keyQueueRepeat[pos];
            kept++;
        }

        keyReadPos = 0;
        keyWritePos = kept & (keyQueue.length - 1);
        keyCount = kept;
    }

    /**
     * Drops a host make byte that has already reached the 8042 OBF but has not yet been consumed by
     * the guest. Without this, releasing a direction key only removes its queued typematic bytes;
     * the stale OBF byte can surface on the next unrelated key event and make the old direction
     * look sticky.
     */
    private void discardLoadedMakeScanCode(int scan) {
        if (!outputFull
                || outputAux
                || !outputKeyScanCode
                || outputKeyScan != scan
                || outputKeyReleased
                || !outputKeyRepeat) {
            return;
        }
        outputFull = false;
        outputAux = false;
        outputAuxPacket = false;
        outputKeyScanCode = false;
        outputKeyScan = -1;
        outputKeyReleased = false;
        outputKeyRepeat = false;
        outputValue = 0;
        outputDelay = 0;
        pic.cancelIRQ(1);
    }

    private void startTypematic(int keyCode, int scan) {
        if (!EMULATE_TYPEMATIC || !isTypematicKey(scan)) {
            return;
        }
        typematicKeyCode = keyCode;
        typematicScan = scan;
        typematicDelay = Math.max(1, TYPEMATIC_DELAY_CYCLES);
        typematicPeriod = Math.max(1, TYPEMATIC_PERIOD_CYCLES);
    }

    private void stopTypematic() {
        typematicKeyCode = -1;
        typematicScan = -1;
        typematicDelay = 0;
        typematicPeriod = 0;
    }

    private boolean isTypematicKey(int scan) {
        int s = scan & 0xFF;
        switch (s) {
            case 0x1D: // Ctrl
            case 0x2A: // Shift
            case 0x36:
            case 0x38: // Alt
            case 0x3A: // Caps
            case 0x45: // NumLock
            case 0x46: // ScrollLock
                return false;
            default:
                return true;
        }
    }

    private void updateTypematic(int cycles) {
        if (typematicScan < 0 || keyCount > 4) {
            return;
        }
        if (typematicDelay > 0) {
            typematicDelay -= cycles;
            if (typematicDelay > 0) {
                return;
            }
            typematicPeriod += typematicDelay;
        } else {
            typematicPeriod -= cycles;
        }
        while (typematicPeriod <= 0 && keyCount <= (keyQueue.length / 2)) {
            enqueueScanCodeValue(typematicScan, false, true);
            typematicPeriod += Math.max(1, TYPEMATIC_PERIOD_CYCLES);
        }
    }

    private void enqueueScanCode(int keyCode, boolean released) {
        int scan = translateToSet1(keyCode);
        if (scan < 0) {
            return;
        }
        enqueueScanCodeValue(scan, released);
    }

    private void enqueueScanCodeValue(int scan, boolean released) {
        enqueueScanCodeValue(scan, released, false);
    }

    private void enqueueScanCodeValue(int scan, boolean released, boolean repeat) {
        int previousScan = enqueueScan;
        boolean previousReleased = enqueueReleased;
        boolean previousRepeat = enqueueRepeat;
        enqueueScan = scan;
        enqueueReleased = released;
        enqueueRepeat = repeat;
        try {
            if (keyboardScanSet == 1) {
                enqueueSet1ScanCode(scan, released);
            } else {
                // PCem/real AT: die Tastatur sendet nativ Set 2; die 8042-
                // Translation (Command-Byte Bit 6) wandelt erst danach im
                // Controller in Set 1 um. Das ist nicht exakt dasselbe wie direkt
                // Set-1-Bytes zu erzeugen, vor allem bei E0/F0-Sequenzen.
                enqueueSet2ScanCode(scan, released);
            }
        } finally {
            enqueueScan = previousScan;
            enqueueReleased = previousReleased;
            enqueueRepeat = previousRepeat;
        }
    }

    private void enqueueSet1ScanCode(int scan, boolean released) {
        if (SET1_CURSOR_KEYS_AS_KEYPAD && isCursorNavigationScan(scan)) {
            scan &= 0xFF;
        }
        if ((scan & 0x100) != 0) {
            enqueueTranslatedKeyboardByte(0xE0);
            scan &= 0xFF;
        }

        if (released) {
            enqueueTranslatedKeyboardByte(scan | 0x80);
        } else {
            enqueueTranslatedKeyboardByte(scan);
        }
    }

    private void enqueueSet2ScanCode(int set1Scan, boolean released) {
        int scan = translateSet1ToSet2(set1Scan);
        if (scan < 0) {
            return;
        }
        if ((scan & 0x100) != 0) {
            enqueueTranslatedKeyboardByte(0xE0);
            scan &= 0xFF;
        }
        if (released) {
            enqueueTranslatedKeyboardByte(0xF0);
        }
        enqueueTranslatedKeyboardByte(scan);
    }

    private void enqueueTranslatedKeyboardByte(int value) {
        value &= 0xFF;
        if ((commandByte & 0x40) != 0) {
            if (value == 0xF0) {
                translationReleasePending = true;
                return;
            }
            value = AT_TRANSLATION[value & 0xFF] & 0xFF;
            if (translationReleasePending) {
                value |= 0x80;
                translationReleasePending = false;
            }
        }
        if (TRACE_IO) {
            System.out.printf(
                    "[KBD/IO] enqueue key byte=%02X cb=%02X scanSet=%d transPending=%s%n",
                    value & 0xFF,
                    commandByte & 0xFF,
                    keyboardScanSet,
                    Boolean.toString(translationReleasePending));
        }
        enqueueKeyByte(value);
    }

    private boolean isCursorNavigationScan(int scan) {
        if ((scan & 0x100) == 0) {
            return false;
        }
        switch (scan & 0xFF) {
            case 0x47: // Home
            case 0x48: // Up
            case 0x49: // Page Up
            case 0x4B: // Left
            case 0x4D: // Right
            case 0x4F: // End
            case 0x50: // Down
            case 0x51: // Page Down
            case 0x52: // Insert
            case 0x53: // Delete
                return true;
            default:
                return false;
        }
    }

    private int translateSet1ToSet2(int set1Scan) {
        boolean extended = (set1Scan & 0x100) != 0;
        int low = set1Scan & 0xFF;
        int set2;
        switch (low) {
            case 0x01:
                set2 = 0x76;
                break; // Esc
            case 0x02:
                set2 = 0x16;
                break;
            case 0x03:
                set2 = 0x1E;
                break;
            case 0x04:
                set2 = 0x26;
                break;
            case 0x05:
                set2 = 0x25;
                break;
            case 0x06:
                set2 = 0x2E;
                break;
            case 0x07:
                set2 = 0x36;
                break;
            case 0x08:
                set2 = 0x3D;
                break;
            case 0x09:
                set2 = 0x3E;
                break;
            case 0x0A:
                set2 = 0x46;
                break;
            case 0x0B:
                set2 = 0x45;
                break;
            case 0x0C:
                set2 = 0x4E;
                break;
            case 0x0D:
                set2 = 0x55;
                break;
            case 0x0E:
                set2 = 0x66;
                break; // Backspace
            case 0x0F:
                set2 = 0x0D;
                break; // Tab
            case 0x10:
                set2 = 0x15;
                break;
            case 0x11:
                set2 = 0x1D;
                break;
            case 0x12:
                set2 = 0x24;
                break;
            case 0x13:
                set2 = 0x2D;
                break;
            case 0x14:
                set2 = 0x2C;
                break;
            case 0x15:
                set2 = 0x35;
                break;
            case 0x16:
                set2 = 0x3C;
                break;
            case 0x17:
                set2 = 0x43;
                break;
            case 0x18:
                set2 = 0x44;
                break;
            case 0x19:
                set2 = 0x4D;
                break;
            case 0x1A:
                set2 = 0x54;
                break;
            case 0x1B:
                set2 = 0x5B;
                break;
            case 0x1C:
                set2 = 0x5A;
                break; // Enter
            case 0x1D:
                set2 = 0x14;
                break; // Ctrl
            case 0x1E:
                set2 = 0x1C;
                break;
            case 0x1F:
                set2 = 0x1B;
                break;
            case 0x20:
                set2 = 0x23;
                break;
            case 0x21:
                set2 = 0x2B;
                break;
            case 0x22:
                set2 = 0x34;
                break;
            case 0x23:
                set2 = 0x33;
                break;
            case 0x24:
                set2 = 0x3B;
                break;
            case 0x25:
                set2 = 0x42;
                break;
            case 0x26:
                set2 = 0x4B;
                break;
            case 0x27:
                set2 = 0x4C;
                break;
            case 0x28:
                set2 = 0x52;
                break;
            case 0x29:
                set2 = 0x0E;
                break;
            case 0x2A:
                set2 = 0x12;
                break; // Left Shift
            case 0x2B:
                set2 = 0x5D;
                break;
            case 0x2C:
                set2 = 0x1A;
                break;
            case 0x2D:
                set2 = 0x22;
                break;
            case 0x2E:
                set2 = 0x21;
                break;
            case 0x2F:
                set2 = 0x2A;
                break;
            case 0x30:
                set2 = 0x32;
                break;
            case 0x31:
                set2 = 0x31;
                break;
            case 0x32:
                set2 = 0x3A;
                break;
            case 0x33:
                set2 = 0x41;
                break;
            case 0x34:
                set2 = 0x49;
                break;
            case 0x35:
                set2 = 0x4A;
                break;
            case 0x36:
                set2 = 0x59;
                break; // Right Shift
            case 0x37:
                set2 = 0x7C;
                break; // Print Screen (vereinfacht)
            case 0x38:
                set2 = 0x11;
                break; // Alt
            case 0x39:
                set2 = 0x29;
                break; // Space
            case 0x3A:
                set2 = 0x58;
                break; // Caps Lock
            case 0x3B:
                set2 = 0x05;
                break;
            case 0x3C:
                set2 = 0x06;
                break;
            case 0x3D:
                set2 = 0x04;
                break;
            case 0x3E:
                set2 = 0x0C;
                break;
            case 0x3F:
                set2 = 0x03;
                break;
            case 0x40:
                set2 = 0x0B;
                break;
            case 0x41:
                set2 = 0x83;
                break;
            case 0x42:
                set2 = 0x0A;
                break;
            case 0x43:
                set2 = 0x01;
                break;
            case 0x44:
                set2 = 0x09;
                break;
            case 0x45:
                set2 = 0x77;
                break; // Num Lock
            case 0x46:
                set2 = 0x7E;
                break; // Scroll Lock / Pause vereinfacht
            case 0x47:
                set2 = 0x6C;
                break; // Home (E0)
            case 0x48:
                set2 = 0x75;
                break; // Up (E0)
            case 0x49:
                set2 = 0x7D;
                break; // PgUp (E0)
            case 0x4B:
                set2 = 0x6B;
                break; // Left (E0)
            case 0x4D:
                set2 = 0x74;
                break; // Right (E0)
            case 0x4F:
                set2 = 0x69;
                break; // End (E0)
            case 0x50:
                set2 = 0x72;
                break; // Down (E0)
            case 0x51:
                set2 = 0x7A;
                break; // PgDn (E0)
            case 0x52:
                set2 = 0x70;
                break; // Insert (E0)
            case 0x53:
                set2 = 0x71;
                break; // Delete (E0)
            case 0x57:
                set2 = 0x78;
                break; // F11
            case 0x58:
                set2 = 0x07;
                break; // F12
            default:
                return -1;
        }
        return extended ? (set2 | 0x100) : set2;
    }

    private int translateNumpadToSet1(int keyCode) {
        switch (keyCode) {
            case KeyEvent.VK_NUMPAD0:
            case KeyEvent.VK_INSERT:
                return 0x52;
            case KeyEvent.VK_NUMPAD1:
            case KeyEvent.VK_END:
                return 0x4F;
            case KeyEvent.VK_NUMPAD2:
            case KeyEvent.VK_DOWN:
                return 0x50;
            case KeyEvent.VK_NUMPAD3:
            case KeyEvent.VK_PAGE_DOWN:
                return 0x51;
            case KeyEvent.VK_NUMPAD4:
            case KeyEvent.VK_LEFT:
                return 0x4B;
            case KeyEvent.VK_NUMPAD5:
            case KeyEvent.VK_BEGIN:
                return 0x4C;
            case KeyEvent.VK_NUMPAD6:
            case KeyEvent.VK_RIGHT:
                return 0x4D;
            case KeyEvent.VK_NUMPAD7:
            case KeyEvent.VK_HOME:
                return 0x47;
            case KeyEvent.VK_NUMPAD8:
            case KeyEvent.VK_UP:
                return 0x48;
            case KeyEvent.VK_NUMPAD9:
            case KeyEvent.VK_PAGE_UP:
                return 0x49;
            case KeyEvent.VK_DECIMAL:
            case KeyEvent.VK_DELETE:
                return 0x53;
            case KeyEvent.VK_ADD:
                return 0x4E;
            case KeyEvent.VK_SUBTRACT:
                return 0x4A;
            case KeyEvent.VK_MULTIPLY:
                return 0x37;
            case KeyEvent.VK_DIVIDE:
                return 0x135;
            case KeyEvent.VK_ENTER:
                return 0x11C;
            default:
                return -1;
        }
    }

    private int translateToSet1(int keyCode) {
        return translateToSet1(keyCode, KeyEvent.KEY_LOCATION_UNKNOWN);
    }

    private int translateToSet1(int keyCode, int keyLocation) {
        if (keyLocation == KeyEvent.KEY_LOCATION_NUMPAD) {
            int keypadScan = translateNumpadToSet1(keyCode);
            if (keypadScan >= 0) {
                return keypadScan;
            }
        }

        if (keyCode >= KeyEvent.VK_A && keyCode <= KeyEvent.VK_Z) {
            int[] map = {
                0x1E, 0x30, 0x2E, 0x20, 0x12, 0x21, 0x22, 0x23, 0x17,
                0x24, 0x25, 0x26, 0x32, 0x31, 0x18, 0x19, 0x10, 0x13,
                0x1F, 0x14, 0x16, 0x2F, 0x11, 0x2D, 0x15, 0x2C
            };
            return map[keyCode - KeyEvent.VK_A];
        }

        if (keyCode >= KeyEvent.VK_1 && keyCode <= KeyEvent.VK_9) {
            return 0x02 + (keyCode - KeyEvent.VK_1);
        }

        int keypadScan = translateNumpadToSet1(keyCode);
        if (keypadScan >= 0
                && (keyCode >= KeyEvent.VK_NUMPAD0 && keyCode <= KeyEvent.VK_NUMPAD9
                        || keyCode == KeyEvent.VK_DECIMAL
                        || keyCode == KeyEvent.VK_ADD
                        || keyCode == KeyEvent.VK_SUBTRACT
                        || keyCode == KeyEvent.VK_MULTIPLY
                        || keyCode == KeyEvent.VK_DIVIDE)) {
            return keypadScan;
        }

        switch (keyCode) {
            case KeyEvent.VK_0:
                return 0x0B;
            case KeyEvent.VK_ESCAPE:
                return 0x01;
            case KeyEvent.VK_BACK_SPACE:
                return 0x0E;
            case KeyEvent.VK_TAB:
                return 0x0F;
            case KeyEvent.VK_ENTER:
                return 0x1C;
            case KeyEvent.VK_CONTROL:
                return 0x1D;
            case KeyEvent.VK_SHIFT:
                return 0x2A;
            case KeyEvent.VK_ALT:
                return 0x38;
            case KeyEvent.VK_SPACE:
                return 0x39;
            case KeyEvent.VK_CAPS_LOCK:
                return 0x3A;

            case KeyEvent.VK_F1:
                return 0x3B;
            case KeyEvent.VK_F2:
                return 0x3C;
            case KeyEvent.VK_F3:
                return 0x3D;
            case KeyEvent.VK_F4:
                return 0x3E;
            case KeyEvent.VK_F5:
                return 0x3F;
            case KeyEvent.VK_F6:
                return 0x40;
            case KeyEvent.VK_F7:
                return 0x41;
            case KeyEvent.VK_F8:
                return 0x42;
            case KeyEvent.VK_F9:
                return 0x43;
            case KeyEvent.VK_F10:
                return 0x44;
            case KeyEvent.VK_F11:
                return 0x57;
            case KeyEvent.VK_F12:
                return 0x58;

            case KeyEvent.VK_NUM_LOCK:
                return 0x45;
            case KeyEvent.VK_SCROLL_LOCK:
                return 0x46;

            case KeyEvent.VK_MINUS:
                return 0x0C;
            case KeyEvent.VK_EQUALS:
                return 0x0D;
            case KeyEvent.VK_OPEN_BRACKET:
                return 0x1A;
            case KeyEvent.VK_CLOSE_BRACKET:
                return 0x1B;
            case KeyEvent.VK_SEMICOLON:
                return 0x27;
            case KeyEvent.VK_QUOTE:
                return 0x28;
            case KeyEvent.VK_BACK_QUOTE:
                return 0x29;
            case KeyEvent.VK_BACK_SLASH:
                return 0x2B;
            case KeyEvent.VK_COMMA:
                return 0x33;
            case KeyEvent.VK_PERIOD:
                return 0x34;
            case KeyEvent.VK_SLASH:
                return 0x35;

            case KeyEvent.VK_INSERT:
                return 0x152;
            case KeyEvent.VK_DELETE:
                return 0x153;
            case KeyEvent.VK_HOME:
                return 0x147;
            case KeyEvent.VK_END:
                return 0x14F;
            case KeyEvent.VK_PAGE_UP:
                return 0x149;
            case KeyEvent.VK_PAGE_DOWN:
                return 0x151;
            case KeyEvent.VK_UP:
                return 0x148;
            case KeyEvent.VK_DOWN:
                return 0x150;
            case KeyEvent.VK_LEFT:
                return 0x14B;
            case KeyEvent.VK_RIGHT:
                return 0x14D;

            case KeyEvent.VK_PRINTSCREEN:
                return 0x137;
            case KeyEvent.VK_PAUSE:
                return 0x146;

            default:
                return -1;
        }
    }
}
