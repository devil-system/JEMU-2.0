/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Processes emulated mouse input for PC 386/486.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import java.awt.AWTException;
import java.awt.Cursor;
import java.awt.GraphicsEnvironment;
import java.awt.IllegalComponentStateException;
import java.awt.Point;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;
import java.awt.image.BufferedImage;
import jemu.core.device.Device;
import jemu.ui.Display;
import javax.swing.JMenuBar;
import javax.swing.JRootPane;
import javax.swing.MenuSelectionManager;
import javax.swing.SwingUtilities;
import javax.swing.event.ChangeListener;

final class PC486Mouse extends Device implements MouseListener, MouseMotionListener, FocusListener {

    static final int COM1_BASE = 0x3F8;
    static final boolean IS_PS2 =
            Boolean.parseBoolean(System.getProperty("jemu.pc486.mouse.ps2", "false"));

    private boolean ps2Mode = IS_PS2;

    boolean isPs2() {
        return ps2Mode;
    }

    void setPs2Mode(boolean value) {
        if (ps2Mode == value) return;
        ps2Mode = value;
        serialMouseEnabled = !value;
        reset();
        if (controller != null) {
            controller.setMouse(value ? this : null);
            controller.setAuxPortEnabledFromBios(false);
            controller.setAuxIrqEnabledFromBios(false);
        }
    }

    private static final int SERIAL_FIFO_SIZE = 256;
    private static final boolean BIOS_CALLBACK_ENABLED =
            Boolean.parseBoolean(System.getProperty("jemu.pc486.mouse.biosCallback", "true"));
    private static final int SERIAL_INT_LSR = 0x01;
    private static final int SERIAL_INT_RECEIVE = 0x02;
    private static final int SERIAL_INT_TRANSMIT = 0x04;
    private static final int SERIAL_INT_MSR = 0x08;

    private final PC486PIC pic;
    private PC486Keyboard controller;
    private PC486CPU cpu;
    private Display display;
    private Robot robot;
    private Cursor invisibleCursor;

    private boolean dataReporting;
    private boolean scaling2To1;
    private boolean remoteMode;
    private boolean wrapMode;
    private int sampleRate = 100;
    private int resolution = 2;
    private int pendingCommand = -1;
    private int biosPacketSize = 3;
    private int biosHandlerSegment;
    private int biosHandlerOffset;

    private int lastX = -1;
    private int lastY = -1;
    private int captureCenterX;
    private int captureCenterY;
    private boolean captured;
    private boolean resumeCaptureOnFocus;
    private boolean pointerInsideDisplay;
    private boolean escapeVisible;
    private boolean warping;
    private volatile boolean leftButton;
    private volatile boolean rightButton;
    private volatile boolean middleButton;
    private boolean serialMouseEnabled =
            !IS_PS2 && Boolean.parseBoolean(System.getProperty("jemu.pc486.mouse.serial", "true"));

    private final int[] serialFifo = new int[SERIAL_FIFO_SIZE];
    private int serialReadPos;
    private int serialWritePos;
    private int serialCount;
    private int serialIER;
    private int serialLCR;
    private int serialMCR;
    private int serialDLL = 1;
    private int serialDLM;
    private int serialFCR;
    private int serialMSR;
    private int serialIntStatus;
    private int serialScratch;
    private int serialDataLatch;
    private boolean serialIrqActive;
    // Only the emulation thread may change the UART/8042 queues and PIC lines.
    private final int[] hostDx = new int[64], hostDy = new int[64], hostButtons = new int[64];
    private int hostRead;
    private volatile int hostCount;
    private final ChangeListener hostMenuListener =
            e -> {
                if (display == null) return;
                if (hostMenuActive()) {
                    focusLost(null);
                } else {
                    // Actions can open a dialog or select another menu. Allow those
                    // events to run before deciding whether to recapture the pointer.
                    SwingUtilities.invokeLater(
                            () -> {
                                if (display != null && display.isFocusOwner() && !hostMenuActive())
                                    focusGained(null);
                            });
                }
            };

    private static boolean hostMenuActive() {
        return MenuSelectionManager.defaultManager().getSelectedPath().length != 0;
    }

    PC486Mouse(PC486PIC pic) {
        super(IS_PS2 ? "PC PS/2 Mouse" : "PC Serial Mouse");
        this.pic = pic;
        if (!GraphicsEnvironment.isHeadless()) {
            try {
                robot = new Robot();
            } catch (AWTException ex) {
                robot = null;
            }
        }
    }

    void setController(PC486Keyboard controller) {
        this.controller = controller;
    }

    void setCpu(PC486CPU cpu) {
        this.cpu = cpu;
    }

    void setDisplay(Display display) {
        if (this.display != null) {
            focusLost(null);
            resumeCaptureOnFocus = false;
            this.display.removeMouseListener(this);
            this.display.removeMouseMotionListener(this);
            this.display.removeFocusListener(this);
            MenuSelectionManager.defaultManager().removeChangeListener(hostMenuListener);
        }
        this.display = display;
        if (display != null) {
            display.setFocusable(true);
            display.addMouseListener(this);
            display.addMouseMotionListener(this);
            display.addFocusListener(this);
            MenuSelectionManager.defaultManager().addChangeListener(hostMenuListener);
        }
    }

    void setSerialMouseEnabled(boolean enabled) {
        boolean newEnabled = !ps2Mode && enabled;
        if (serialMouseEnabled == newEnabled) {
            return;
        }
        serialMouseEnabled = newEnabled;
        if (!serialMouseEnabled) {
            clearSerialFifo();
            serialIntStatus = 0;
            clearSerialIrq();
        }
    }

    @Override
    public void reset() {
        dataReporting = false;
        scaling2To1 = false;
        remoteMode = false;
        wrapMode = false;
        sampleRate = 100;
        resolution = 2;
        pendingCommand = -1;
        biosPacketSize = 3;
        biosHandlerSegment = 0;
        biosHandlerOffset = 0;
        lastX = -1;
        lastY = -1;
        captureCenterX = 0;
        captureCenterY = 0;
        captured = false;
        resumeCaptureOnFocus = false;
        synchronized (this) {
            hostRead = hostCount = 0;
        }
        pointerInsideDisplay = false;
        escapeVisible = false;
        warping = false;
        leftButton = false;
        rightButton = false;
        middleButton = false;
        resetSerial();
        updateCursor();
    }

    void biosResetPs2() {
        if (!ps2Mode) {
            return;
        }
        dataReporting = false;
        scaling2To1 = false;
        remoteMode = false;
        wrapMode = false;
        sampleRate = 100;
        resolution = 2;
        pendingCommand = -1;

        if (controller != null) {
            controller.setAuxPortEnabledFromBios(true);
            controller.setAuxIrqEnabledFromBios(false);
        }
    }

    void biosInitialize(int packetSize) {
        if (!ps2Mode) {
            return;
        }
        biosPacketSize = packetSize <= 0 ? 3 : Math.min(8, packetSize);
        biosResetPs2();
    }

    void biosSetDataReporting(boolean enabled) {
        if (!ps2Mode) {
            return;
        }
        dataReporting = enabled;
        if (enabled) {
            remoteMode = false;
            wrapMode = false;
        }

        if (controller != null) {
            controller.setAuxPortEnabledFromBios(true);
            controller.setAuxIrqEnabledFromBios(enabled);
        }
    }

    void biosSetSampleRate(int value) {
        if (!ps2Mode) {
            return;
        }
        sampleRate = value & 0xFF;
    }

    void biosSetResolution(int value) {
        if (!ps2Mode) {
            return;
        }
        resolution = value & 0x03;
    }

    void biosSetScaling(boolean enabled) {
        if (!ps2Mode) {
            return;
        }
        scaling2To1 = enabled;
    }

    void biosSetStreamMode() {
        if (!ps2Mode) {
            return;
        }
        remoteMode = false;
    }

    void biosSetRemoteMode() {
        if (!ps2Mode) {
            return;
        }
        remoteMode = true;
        dataReporting = false;
        if (controller != null) {
            controller.setAuxIrqEnabledFromBios(false);
        }
    }

    void biosSetHandler(int segment, int offset) {
        if (!ps2Mode) {
            return;
        }
        biosHandlerSegment = segment & 0xFFFF;
        biosHandlerOffset = offset & 0xFFFF;
        if (controller != null) {
            controller.setAuxIrqEnabledFromBios(dataReporting);
        }
    }

    int biosGetDeviceId() {
        if (!ps2Mode) {
            return 0xFF;
        }
        return 0x00;
    }

    int biosGetStatus() {
        if (!ps2Mode) {
            return 0;
        }
        return statusByte();
    }

    void writeCommand(int value) {
        if (!ps2Mode) {
            return;
        }
        value &= 0xFF;

        if (wrapMode && value != 0xEC && value != 0xFF) {
            enqueue(value);
            return;
        }

        if (pendingCommand >= 0) {
            int cmd = pendingCommand;
            pendingCommand = -1;
            enqueue(0xFA);
            if (cmd == 0xE8) {
                resolution = value & 0x03;
            } else if (cmd == 0xF3) {
                sampleRate = value;
            }
            return;
        }

        switch (value) {
            case 0xE6:
                scaling2To1 = false;
                enqueue(0xFA);
                break;

            case 0xE7:
                scaling2To1 = true;
                enqueue(0xFA);
                break;

            case 0xE8:
            case 0xF3:
                enqueue(0xFA);
                pendingCommand = value;
                break;

            case 0xE9:
                enqueue(0xFA);
                enqueue(statusByte());
                enqueue(resolution);
                enqueue(sampleRate);
                break;

            case 0xEA:
                remoteMode = false;
                enqueue(0xFA);
                break;

            case 0xEB:
                enqueue(0xFA);
                queuePacket(0, 0, true);
                break;

            case 0xEC:
                wrapMode = false;
                enqueue(0xFA);
                break;

            case 0xEE:
                wrapMode = true;
                enqueue(0xFA);
                break;

            case 0xF0:
                remoteMode = true;
                dataReporting = false;
                enqueue(0xFA);
                break;

            case 0xF2:
                enqueue(0xFA);
                enqueue(0x00);
                break;

            case 0xF4:
                // Enable Data Reporting. Wichtig fuer Windows 3.x/95 PS/2-
                // Treiber: nach diesem Kommando muessen Bewegungs-Pakete ueber
                // den 8042-AUX-Port inklusive IRQ12 ausgeliefert werden.
                dataReporting = true;
                remoteMode = false;
                wrapMode = false;
                if (controller != null) {
                    controller.setAuxPortEnabledFromBios(true);
                    controller.setAuxIrqEnabledFromBios(true);
                }
                enqueue(0xFA);
                break;

            case 0xF5:
                dataReporting = false;
                if (controller != null) {
                    controller.setAuxIrqEnabledFromBios(false);
                }
                enqueue(0xFA);
                break;

            case 0xF6:
                dataReporting = false;
                scaling2To1 = false;
                sampleRate = 100;
                resolution = 2;
                remoteMode = false;
                wrapMode = false;
                if (controller != null) {
                    controller.setAuxPortEnabledFromBios(true);
                    controller.setAuxIrqEnabledFromBios(false);
                }
                enqueue(0xFA);
                break;

            case 0xFF:
                reset();
                if (controller != null) {
                    controller.setAuxPortEnabledFromBios(true);
                    controller.setAuxIrqEnabledFromBios(false);
                }
                enqueue(0xFA);
                enqueue(0xAA);
                enqueue(0x00);
                break;

            default:
                enqueue(0xFA);
                break;
        }
    }

    @Override
    public int readPort(int port) {
        return readSerialPort(port);
    }

    @Override
    public void writePort(int port, int value) {
        writeSerialPort(port, value);
    }

    private int statusByte() {
        int status = 0;
        if (leftButton) {
            status |= 0x01;
        }
        if (rightButton) {
            status |= 0x02;
        }
        if (middleButton) {
            status |= 0x04;
        }
        if (scaling2To1) {
            status |= 0x10;
        }
        if (dataReporting) {
            status |= 0x20;
        }
        if (remoteMode) {
            status |= 0x40;
        }
        return status & 0xFF;
    }

    private void enqueue(int value) {
        if (!ps2Mode) {
            return;
        }
        if (controller != null) {
            controller.enqueueMouseByte(value);
        }
    }

    private void enqueuePacketByte(int value, boolean force) {
        if (!ps2Mode) {
            return;
        }
        if (controller == null) {
            return;
        }
        if (force) {
            controller.enqueueMouseByte(value);
        } else {
            controller.enqueueMousePacketByte(value);
        }
    }

    private void queuePacket(int dx, int dy, boolean force) {
        queuePacket(dx, dy, force, currentButtons());
    }

    private int currentButtons() {
        return (leftButton ? 1 : 0) | (rightButton ? 2 : 0) | (middleButton ? 4 : 0);
    }

    private void queuePacket(int dx, int dy, boolean force, int buttons) {
        if (!ps2Mode) {
            return;
        }
        if (!force && (!dataReporting || remoteMode)) {
            return;
        }
        int ps2Y = -dy;

        // Protected‑mode guard: BIOS callbacks can't run in PM.
        // Without this, DOS mouse drivers steal ALL packets and
        // Windows gets nothing through the 8042‑AUX‑IRQ12 path.
        if (!force
                && BIOS_CALLBACK_ENABLED
                && usesBiosCallback()
                && cpu != null
                && !cpu.isInProtectedMode()) {
            if (queueBiosCallback(dx, ps2Y, buttons)) {
                return;
            }
        }

        int x = clampDelta(dx);
        int y = clampDelta(ps2Y);
        if (!force && controller != null && controller.queuedAuxByteCount() > 12) {
            return;
        }

        int status = 0x08;
        status |= buttons;
        if (x < 0) {
            status |= 0x10;
        }
        if (y < 0) {
            status |= 0x20;
        }
        if (dx < -255 || dx > 255) {
            status |= 0x40;
        }
        if (ps2Y < -255 || ps2Y > 255) {
            status |= 0x80;
        }
        enqueuePacketByte(status, force);
        enqueuePacketByte(x & 0xFF, force);
        enqueuePacketByte(y & 0xFF, force);
    }

    private boolean queueBiosCallback(int dx, int ps2Y, int buttons) {
        int clippedX = clampCallbackDelta(dx);
        int clippedY = clampCallbackDelta(ps2Y);
        int status = 0x08 | (buttons & 0x07);
        if (dx < -255 || dx > 255) {
            status |= 0x40;
        }
        if (ps2Y < -255 || ps2Y > 255) {
            status |= 0x80;
        }
        if (clippedX < 0) {
            status |= 0x10;
        }
        if (clippedY < 0) {
            status |= 0x20;
        }
        return cpu.queuePs2MouseCallback(
                biosHandlerSegment, biosHandlerOffset, status, clippedX & 0xFF, clippedY & 0xFF);
    }

    private boolean usesBiosCallback() {
        return biosHandlerSegment != 0 || biosHandlerOffset != 0;
    }

    private void resetSerial() {
        serialReadPos = 0;
        serialWritePos = 0;
        serialCount = 0;
        serialIER = 0;
        serialLCR = 0;
        serialMCR = 0;
        serialDLL = 1;
        serialDLM = 0;
        serialFCR = 0;
        serialMSR = 0xB0;
        serialIntStatus = 0;
        serialScratch = 0;
        serialDataLatch = 0;
        clearSerialIrq();
    }

    private int readSerialPort(int port) {
        int offset = (port - COM1_BASE) & 0x07;
        boolean dlab = (serialLCR & 0x80) != 0;
        switch (offset) {
            case 0:
                if (dlab) {
                    return serialDLL & 0xFF;
                }
                return readSerialData();
            case 1:
                return dlab ? (serialDLM & 0xFF) : (serialIER & 0x0F);
            case 2:
                return serialIIR();
            case 3:
                return serialLCR & 0xFF;
            case 4:
                return serialMCR & 0x1F;
            case 5:
                return serialLSR();
            case 6:
                return serialMSR();
            case 7:
                return serialScratch & 0xFF;
            default:
                return 0xFF;
        }
    }

    private void writeSerialPort(int port, int value) {
        value &= 0xFF;
        int offset = (port - COM1_BASE) & 0x07;
        boolean dlab = (serialLCR & 0x80) != 0;
        switch (offset) {
            case 0:
                if (dlab) {
                    serialDLL = value;
                } else {
                    if ((serialMCR & 0x10) != 0) {
                        enqueueSerial(value);
                    }
                    serialIntStatus |= SERIAL_INT_TRANSMIT;
                    updateSerialInterrupts();
                }
                break;

            case 1:
                if (dlab) {
                    serialDLM = value;
                } else {
                    serialIER = value & 0x0F;
                    if ((serialIER & 0x02) != 0) {
                        serialIntStatus |= SERIAL_INT_TRANSMIT;
                    }
                    updateSerialInterrupts();
                }
                break;

            case 2:
                serialFCR = value & 0xF9;
                if ((value & 0x02) != 0) {
                    clearSerialFifo();
                    serialIntStatus &= ~SERIAL_INT_RECEIVE;
                    updateSerialInterrupts();
                }
                if ((value & 0x04) != 0) {
                    serialIntStatus |= SERIAL_INT_TRANSMIT;
                    updateSerialInterrupts();
                }
                break;

            case 3:
                serialLCR = value;
                break;

            case 4:
                writeSerialMcr(value);
                break;

            case 7:
                serialScratch = value;
                break;

            default:
                break;
        }
    }

    private int readSerialData() {
        if (serialCount == 0) {
            updateSerialInterrupts();
            return serialDataLatch & 0xFF;
        }
        int value = serialFifo[serialReadPos] & 0xFF;
        serialDataLatch = value;
        serialReadPos = (serialReadPos + 1) & (SERIAL_FIFO_SIZE - 1);
        serialCount--;
        if (serialCount == 0) {
            serialIntStatus &= ~SERIAL_INT_RECEIVE;
            updateSerialInterrupts();
        } else if ((serialIER & 0x01) != 0) {
            /*
             * In der realen UART-Kette sieht der Treiber nicht einfach eine
             * dauerhaft aktive IRQ-Leitung fuer ein komplettes Mauspaket. Nach
             * dem Lesen eines Bytes wird der Receiver-Interrupt quittiert, das
             * naechste Byte loest dann wieder eine neue Flanke aus. Viele DOS-
             * Maustreiber lesen genau ein Byte pro IRQ; ohne diese Flanke
             * bleibt ein Microsoft-Serial-Mouse-Paket nach dem ersten Byte
             * haengen.
             */
            serialIntStatus &= ~SERIAL_INT_RECEIVE;
            updateSerialInterrupts();
            serialIntStatus |= SERIAL_INT_RECEIVE;
        }
        updateSerialInterrupts();
        return value;
    }

    private int serialIIR() {
        int value = pendingSerialIir();
        if ((value & 0x0E) == 0x02) {
            serialIntStatus &= ~SERIAL_INT_TRANSMIT;
            updateSerialInterrupts();
        }
        if ((serialFCR & 0x01) != 0) {
            value |= 0xC0;
        }
        return value & 0xFF;
    }

    private int pendingSerialIir() {
        if ((serialIER & 0x04) != 0 && (serialIntStatus & SERIAL_INT_LSR) != 0) {
            return 0x06;
        }
        if ((serialIER & 0x01) != 0 && (serialIntStatus & SERIAL_INT_RECEIVE) != 0) {
            return 0x04;
        }
        if ((serialIER & 0x02) != 0 && (serialIntStatus & SERIAL_INT_TRANSMIT) != 0) {
            return 0x02;
        }
        if ((serialIER & 0x08) != 0 && (serialIntStatus & SERIAL_INT_MSR) != 0) {
            return 0x00;
        }
        return 0x01;
    }

    private int serialLSR() {
        int value = 0x60;
        if (serialCount > 0) {
            value |= 0x01;
        }
        serialIntStatus &= ~SERIAL_INT_LSR;
        updateSerialInterrupts();
        return value;
    }

    private int serialMSR() {
        if ((serialMCR & 0x10) != 0) {
            int value = 0;
            if ((serialMCR & 0x02) != 0) {
                value |= 0x10;
            }
            if ((serialMCR & 0x01) != 0) {
                value |= 0x20;
            }
            if ((serialMCR & 0x04) != 0) {
                value |= 0x40;
            }
            if ((serialMCR & 0x08) != 0) {
                value |= 0x80;
            }
            return value;
        }
        int value = serialMSR & 0xFF;
        serialMSR &= 0xF0;
        serialIntStatus &= ~SERIAL_INT_MSR;
        updateSerialInterrupts();
        return value;
    }

    private void writeSerialMcr(int value) {
        int old = serialMCR;
        serialMCR = value & 0x1F;
        if (serialMouseEnabled && (serialMCR & 0x02) != 0 && (old & 0x02) == 0) {
            enqueueSerial('M');
        }
        if ((serialMCR & 0x10) != 0) {
            updateLoopbackMsr(old, serialMCR);
        } else if ((old ^ serialMCR) != 0) {
            serialMSR = 0xB0;
        }
        updateSerialInterrupts();
    }

    private void updateLoopbackMsr(int oldMcr, int newMcr) {
        int newMsr = 0;
        if ((newMcr & 0x02) != 0) {
            newMsr |= 0x10;
        }
        if ((newMcr & 0x01) != 0) {
            newMsr |= 0x20;
        }
        if ((newMcr & 0x04) != 0) {
            newMsr |= 0x40;
        }
        if ((newMcr & 0x08) != 0) {
            newMsr |= 0x80;
        }
        int oldMsr = 0;
        if ((oldMcr & 0x02) != 0) {
            oldMsr |= 0x10;
        }
        if ((oldMcr & 0x01) != 0) {
            oldMsr |= 0x20;
        }
        if ((oldMcr & 0x04) != 0) {
            oldMsr |= 0x40;
        }
        if ((oldMcr & 0x08) != 0) {
            oldMsr |= 0x80;
        }
        int deltas = 0;
        if (((oldMsr ^ newMsr) & 0x10) != 0) {
            deltas |= 0x01;
        }
        if (((oldMsr ^ newMsr) & 0x20) != 0) {
            deltas |= 0x02;
        }
        if ((oldMsr & 0x40) != 0 && (newMsr & 0x40) == 0) {
            deltas |= 0x04;
        }
        if (((oldMsr ^ newMsr) & 0x80) != 0) {
            deltas |= 0x08;
        }
        serialMSR = newMsr | deltas;
        if (deltas != 0) {
            serialIntStatus |= SERIAL_INT_MSR;
        }
    }

    private void enqueueSerial(int value) {
        if (serialCount >= SERIAL_FIFO_SIZE) {
            serialReadPos = (serialReadPos + 1) & (SERIAL_FIFO_SIZE - 1);
            serialCount--;
        }
        serialFifo[serialWritePos] = value & 0xFF;
        serialWritePos = (serialWritePos + 1) & (SERIAL_FIFO_SIZE - 1);
        serialCount++;
        serialIntStatus |= SERIAL_INT_RECEIVE;
        updateSerialInterrupts();
    }

    private void clearSerialFifo() {
        serialReadPos = 0;
        serialWritePos = 0;
        serialCount = 0;
    }

    private void queueSerialPacket(int dx, int dy) {
        queueSerialPacket(dx, dy, currentButtons());
    }

    private void queueSerialPacket(int dx, int dy, int buttons) {
        if (!serialMouseEnabled) {
            return;
        }
        if ((serialIER & 0x01) == 0 || (serialMCR & 0x10) != 0) {
            return;
        }
        int x = clampSerialDelta(dx) & 0xFF;
        int y = clampSerialDelta(dy) & 0xFF;
        int status = 0x40 | (x >>> 6) | ((y >>> 4) & 0x0C);
        if ((buttons & 1) != 0) {
            status |= 0x20;
        }
        if ((buttons & 2) != 0) {
            status |= 0x10;
        }
        enqueueSerial(status);
        enqueueSerial(x & 0x3F);
        enqueueSerial(y & 0x3F);
    }

    private synchronized void queueHostPacket(int dx, int dy) {
        if (hostCount == hostDx.length) {
            hostRead = (hostRead + 1) & 63;
            hostCount--;
        }
        int at = (hostRead + hostCount++) & 63;
        hostDx[at] = dx;
        hostDy[at] = dy;
        hostButtons[at] = currentButtons();
    }

    void advanceHostInput() {
        if (hostCount == 0) return;
        drainHostInput();
    }

    private synchronized void drainHostInput() {
        while (hostCount > 0) {
            int at = hostRead;
            hostRead = (hostRead + 1) & 63;
            hostCount--;
            queuePacket(hostDx[at], hostDy[at], false, hostButtons[at]);
            queueSerialPacket(hostDx[at], hostDy[at], hostButtons[at]);
        }
    }

    @Override
    public void focusLost(FocusEvent e) {
        resumeCaptureOnFocus |= captured;
        captured = false;
        pointerInsideDisplay = false;
        warping = false;
        lastX = lastY = -1;
        if (leftButton || rightButton || middleButton) {
            leftButton = rightButton = middleButton = false;
            queueHostPacket(0, 0);
        }
        updateCursor();
    }

    @Override
    public void focusGained(FocusEvent e) {
        if (hostMenuActive()) return;
        warping = false;
        lastX = lastY = -1;
        if (resumeCaptureOnFocus) {
            captured = true;
            resumeCaptureOnFocus = false;
            if (display != null) {
                captureCenterX = Math.max(1, display.getWidth() / 2);
                captureCenterY = Math.max(1, display.getHeight() / 2);
                recenterPointer();
            }
        }
        updateCursor();
    }

    private void updateSerialInterrupts() {
        boolean active = (pendingSerialIir() & 0x01) == 0 && (serialMCR & 0x08) != 0;
        if (active == serialIrqActive) {
            return;
        }
        serialIrqActive = active;
        if (pic != null) {
            if (active) {
                pic.requestIRQ(4);
            } else {
                pic.cancelIRQ(4);
            }
        }
    }

    private void clearSerialIrq() {
        serialIrqActive = false;
        if (pic != null) {
            pic.cancelIRQ(4);
        }
    }

    private Cursor getInvisibleCursor() {
        if (invisibleCursor == null) {
            BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
            invisibleCursor =
                    Toolkit.getDefaultToolkit()
                            .createCustomCursor(img, new Point(0, 0), "pc486-mouse");
        }
        return invisibleCursor;
    }

    private void updateCursor() {
        if (display == null) {
            return;
        }
        if ((captured || pointerInsideDisplay) && !escapeVisible) {
            display.setCursor(getInvisibleCursor());
        } else {
            display.setCursor(Cursor.getDefaultCursor());
        }
    }

    private void requestDisplayFocus() {
        if (display == null || hostMenuActive()) {
            return;
        }
        display.setFocusable(true);
        display.requestFocus();
        display.requestFocusInWindow();
    }

    @Override
    public void mousePressed(MouseEvent e) {
        if (hostMenuActive()) return;
        requestDisplayFocus();
        updateButtons(e, true);
        if (e.getButton() == MouseEvent.BUTTON2) {
            captured = false;
            resumeCaptureOnFocus = false;
            escapeVisible = true;
            lastX = -1;
            lastY = -1;
            updateCursor();
            queueHostPacket(0, 0);
            return;
        }
        captured = true;
        resumeCaptureOnFocus = false;
        escapeVisible = false;
        centerCapture(e);
        updateCursor();
        queueHostPacket(0, 0);
    }

    @Override
    public void mouseReleased(MouseEvent e) {
        updateButtons(e, false);
        if (display != null && !display.isFocusOwner()) {
            queueHostPacket(0, 0);
            return;
        }
        updatePosition(e);
        queueHostPacket(0, 0);
    }

    @Override
    public void mouseDragged(MouseEvent e) {
        if (hostMenuActive() || !captured || (display != null && !display.isFocusOwner())) {
            return;
        }
        updatePosition(e);
    }

    @Override
    public void mouseMoved(MouseEvent e) {
        if (hostMenuActive() || !captured || (display != null && !display.isFocusOwner())) {
            return;
        }
        updatePosition(e);
    }

    @Override
    public void mouseEntered(MouseEvent e) {
        if (resumeCaptureOnFocus
                && display != null
                && display.isFocusOwner()
                && !hostMenuActive()) {
            focusGained(null);
            return;
        }
        if (hostMenuActive() || !captured || (display != null && !display.isFocusOwner())) {
            return;
        }
        pointerInsideDisplay = true;
        updatePosition(e);
        updateCursor();
    }

    @Override
    public void mouseExited(MouseEvent e) {
        if (captured && pointerOverMenuBar(e)) {
            focusLost(null);
            return;
        }
        if (!captured) {
            pointerInsideDisplay = false;
            escapeVisible = false;
            updateCursor();
        }
        if (captured) {
            recenterPointer();
        }
    }

    private boolean pointerOverMenuBar(MouseEvent e) {
        if (display == null) return false;
        JRootPane root = SwingUtilities.getRootPane(display);
        JMenuBar bar = root == null ? null : root.getJMenuBar();
        return bar != null
                && bar.isVisible()
                && bar.contains(SwingUtilities.convertPoint(display, e.getPoint(), bar));
    }

    @Override
    public void mouseClicked(MouseEvent e) {}

    private void updatePosition(MouseEvent e) {
        if (warping) {
            return;
        }
        if (!captured) {
            return;
        }

        if (captured && display != null) {
            if (captureCenterX <= 0 || captureCenterY <= 0) {
                centerCapture(e);
            }
            int dx = e.getX() - captureCenterX;
            int dy = e.getY() - captureCenterY;
            if (dx != 0 || dy != 0) {
                queueHostPacket(dx, dy);
                recenterPointer();
            }
            lastX = captureCenterX;
            lastY = captureCenterY;
            return;
        }

        int x = e.getX();
        int y = e.getY();
        if (lastX >= 0 || lastY >= 0) {
            int dx = lastX >= 0 ? x - lastX : 0;
            int dy = lastY >= 0 ? y - lastY : 0;
            if (dx != 0 || dy != 0) {
                queueHostPacket(dx, dy);
            }
        }
        lastX = x;
        lastY = y;
    }

    private void updateButtons(MouseEvent e, boolean down) {
        int button = e.getButton();
        if (button == MouseEvent.BUTTON1) {
            leftButton = down;
        } else if (button == MouseEvent.BUTTON2) {
            middleButton = down;
        } else if (button == MouseEvent.BUTTON3) {
            rightButton = down;
        }
    }

    private void centerCapture(MouseEvent e) {
        if (display == null) {
            captureCenterX = e.getX();
            captureCenterY = e.getY();
            return;
        }
        captureCenterX = Math.max(1, display.getWidth() / 2);
        captureCenterY = Math.max(1, display.getHeight() / 2);
        lastX = captureCenterX;
        lastY = captureCenterY;
        recenterPointer();
    }

    private void recenterPointer() {
        if (hostMenuActive()
                || !captured
                || display == null
                || robot == null
                || !display.isShowing()
                || !display.isFocusOwner()) {
            return;
        }
        try {
            Point screen = display.getLocationOnScreen();
            warping = true;
            robot.mouseMove(screen.x + captureCenterX, screen.y + captureCenterY);
        } catch (IllegalComponentStateException ex) {
            // Display is not visible yet.
        } finally {
            warping = false;
        }
    }

    private static int clampDelta(int value) {
        if (value < -255) {
            return -255;
        }
        if (value > 255) {
            return 255;
        }
        return value;
    }

    private static int clampCallbackDelta(int value) {
        if (value < -255) {
            return -255;
        }
        if (value > 255) {
            return 255;
        }
        return value;
    }

    private static int clampSerialDelta(int value) {
        if (value < -128) {
            return -128;
        }
        if (value > 127) {
            return 127;
        }
        return value;
    }
}
