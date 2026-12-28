/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Small PCW9512 daisywheel controller model.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pcw;

import java.awt.GraphicsEnvironment;
import java.util.ArrayDeque;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;

/**
 * Small PCW9512 daisywheel controller model.
 *
 * <p>The 9512 decodes nine address bits. 01FCh is the command/status register, 00FCh is the command
 * data register and 00FDh is the controller status. The 01FDh location is kept as an explicit
 * interrupt-acknowledge register; it is useful for software which probes the complete 9512 register
 * quartet and prevents the address from being accidentally folded onto 00FDh.
 *
 * <p>This is deliberately a controller model rather than a mechanical printer simulation. Commands
 * complete immediately, without adding a global delay to the PCW clock. The text window is only a
 * host-side view of accepted print commands.
 */
public final class PCWDaisyController {
    public static final int PORT_DATA = 0x0fc;
    public static final int PORT_COMMAND = 0x1fc;
    public static final int PORT_STATUS = 0x0fd;
    public static final int PORT_INTERRUPT_ACK = 0x1fd;

    /** Receives the controller's interrupt request. */
    public interface InterruptSink {
        void setDaisyInterrupt(boolean asserted);
    }

    /* Printer-status byte returned by IN 01FCh. Paper, cover and bail are OK. */
    private static final int PRINTER_STATUS_READY = 0x3d;

    private final InterruptSink interruptSink;
    private final ArrayDeque<Integer> dataFifo = new ArrayDeque<Integer>();
    private final ArrayDeque<Integer> statusFifo = new ArrayDeque<Integer>();
    private final StringBuilder printedText = new StringBuilder();

    private int pendingCommand = -1;
    private int directCommandByte = -1;
    private int statusSample;
    private boolean statusSampleSecondRead;
    private boolean interruptEnabled;
    private boolean interruptPending;
    private boolean idle;
    private boolean legacyDotMatrixMode;

    private JFrame frame;
    private JTextArea textArea;

    public PCWDaisyController(InterruptSink interruptSink) {
        this.interruptSink = interruptSink;
        reset();
    }

    public synchronized void reset() {
        pendingCommand = -1;
        directCommandByte = -1;
        statusSample = PRINTER_STATUS_READY;
        statusSampleSecondRead = false;
        interruptEnabled = false;
        interruptPending = false;
        idle = true;
        dataFifo.clear();
        statusFifo.clear();
        printedText.setLength(0);
        if (textArea != null) {
            SwingUtilities.invokeLater(
                    new Runnable() {
                        @Override
                        public void run() {
                            if (textArea != null) {
                                textArea.setText("");
                            }
                        }
                    });
        }
    }

    /**
     * Selects the 8256 dot-matrix compatibility view used when an old single-sided CP/M disk is
     * booted in the 9512. The disk's boot checksum determines this mode; the actual 9512 Daisy
     * protocol remains unchanged for 9512 media.
     */
    public synchronized void setLegacyDotMatrixMode(boolean value) {
        legacyDotMatrixMode = value;
        pendingCommand = -1;
        directCommandByte = -1;
        dataFifo.clear();
        acknowledgeInterrupt();
    }

    /**
     * Handles one of the four fully-decoded PCW9512 printer ports. Unknown addresses are
     * intentionally not consumed by this device.
     */
    public synchronized int readPort(int port) {
        switch (port & 0x1ff) {
            case PORT_DATA:
                if (legacyDotMatrixMode && dataFifo.isEmpty()) return 0xf8;
                return dataFifo.isEmpty() ? 0x00 : dataFifo.removeFirst().intValue();
            case PORT_COMMAND:
                return legacyDotMatrixMode ? 0xff : readStatusFifo();
            case PORT_STATUS:
                return legacyDotMatrixMode ? 0xcc : controllerStatus();
            case PORT_INTERRUPT_ACK:
                acknowledgeInterrupt();
                return controllerStatus();
            default:
                return -1;
        }
    }

    /** Handles one of the four fully-decoded PCW9512 printer ports. */
    public synchronized boolean writePort(int port, int value) {
        value &= 0xff;
        switch (port & 0x1ff) {
            case PORT_COMMAND:
                if (legacyDotMatrixMode) return true;
                /* The first byte is the high byte of a big-endian command. */
                pendingCommand = value;
                return true;
            case PORT_DATA:
                if (legacyDotMatrixMode) return true;
                if (pendingCommand >= 0) {
                    int command = pendingCommand;
                    pendingCommand = -1;
                    executeCommand(command, value);
                } else {
                    /* Reset sequences also send 00,00 directly to 00FCh. */
                    acceptDirectByte(value);
                }
                return true;
            case PORT_INTERRUPT_ACK:
                acknowledgeInterrupt();
                return true;
            case PORT_STATUS:
                /* Keep 00FD writes harmless, but do not alias them to 01FD. */
                return true;
            default:
                return false;
        }
    }

    private void acceptDirectByte(int value) {
        if (directCommandByte < 0) {
            directCommandByte = value;
        } else {
            int command = directCommandByte;
            directCommandByte = -1;
            executeCommand(command, value);
        }
    }

    private void executeCommand(int command, int value) {
        idle = false;
        boolean generatesCompletionInterrupt = true;
        int high = command & 0xf0;
        int low = command & 0x0f;

        if (command == 0xb8) {
            /* Controller reset / return the carriage to the left margin. */
            appendPrinterText("\n");
        } else if (high >= 0x40 && high <= 0x70) {
            /* 4xxx-7xxx: fire the selected daisywheel character. */
            printWheelCharacter(value);
        } else if (high == 0xc0) {
            /* Cxxx is the normal forward paper-feed family. */
            appendPrinterText("\n");
        } else if (command == 0x01) {
            /* Prepare-character command; the following wheel code is handled
             * by the output command. It is not itself printable text. */
        } else if (command == 0x12) {
            /* Controller initialisation: zero reports success. */
            queueData(0x00);
        } else {
            switch (low) {
                case 0x02: // read parallel-port status
                    queueData(0x81); // ACK, selected and ready
                    break;
                case 0x04: // write one byte to the parallel port
                    appendParallelByte(value);
                    break;
                case 0x06: // paper-sensor query
                    queueData(0x01);
                    break;
                case 0x07: // enable daisywheel interrupts
                    interruptEnabled = true;
                    generatesCompletionInterrupt = false;
                    break;
                case 0x08: // disable daisywheel interrupts
                    interruptEnabled = false;
                    generatesCompletionInterrupt = false;
                    break;
                case 0x09: // reset the controller interrupt flag
                    acknowledgeInterrupt();
                    generatesCompletionInterrupt = false;
                    break;
                case 0x0a: // controller-specific status query
                case 0x0b:
                    queueData(0x00);
                    break;
                default:
                    /* A movement or an unimplemented maintenance command. */
                    break;
            }
        }

        idle = true;
        if (generatesCompletionInterrupt && interruptEnabled) {
            interruptPending = true;
            if (interruptSink != null) {
                interruptSink.setDaisyInterrupt(true);
            }
        }
    }

    private void queueData(int value) {
        if (dataFifo.size() < 64) {
            dataFifo.addLast(Integer.valueOf(value & 0xff));
        }
    }

    private int readStatusFifo() {
        /* The BIOS reads 01FCh twice and retries until both samples match. */
        if (!statusSampleSecondRead) {
            statusSample =
                    statusFifo.isEmpty() ? PRINTER_STATUS_READY : statusFifo.peekFirst().intValue();
            statusSampleSecondRead = true;
            return statusSample;
        }
        statusSampleSecondRead = false;
        if (!statusFifo.isEmpty()) {
            statusFifo.removeFirst();
        }
        return statusSample;
    }

    private int controllerStatus() {
        int status = 0x90; // bit 7 ready, bit 4 always high
        if (idle) {
            status |= 0x20; // command engine idle
        }
        if (!dataFifo.isEmpty()) {
            status |= 0x01; // result byte available at 00FCh
        }
        if (interruptPending) {
            status |= 0x04; // controller caused an interrupt
        }
        /* Bit 1 remains zero: a command may be sent immediately. */
        return status;
    }

    public synchronized void acknowledgeInterrupt() {
        interruptPending = false;
        if (interruptSink != null) {
            interruptSink.setDaisyInterrupt(false);
        }
    }

    public synchronized void enqueueStatus(int value) {
        if (statusFifo.size() < 64) {
            statusFifo.addLast(Integer.valueOf(value & 0xff));
        }
    }

    private void appendParallelByte(int value) {
        if (value == 0x0d || value == 0x0a) {
            appendPrinterText("\n");
        } else if (value >= 0x20 && value <= 0x7e) {
            appendPrinterText(Character.toString((char) value));
        }
    }

    private void printWheelCharacter(int value) {
        if (value == 0x0d || value == 0x0a) {
            appendPrinterText("\n");
        } else if (value >= 0x20 && value <= 0x7e) {
            appendPrinterText(Character.toString((char) value));
        }
        /*
         * The controller also receives wheel-pin and calibration values which
         * are not host characters. In particular, the boot-time self-test
         * uses values such as 80h, 90h and 95h. Unknown values must be
         * ignored, not displayed as literal question marks.
         */
    }

    private void appendPrinterText(final String text) {
        printedText.append(text);
        if (GraphicsEnvironment.isHeadless()) {
            return;
        }
        SwingUtilities.invokeLater(
                new Runnable() {
                    @Override
                    public void run() {
                        ensureWindow();
                        textArea.append(text);
                        textArea.setCaretPosition(textArea.getDocument().getLength());
                    }
                });
    }

    private void ensureWindow() {
        if (frame != null) {
            return;
        }
        frame = new JFrame("PCW9512 Daisywheel Printer");
        textArea = new JTextArea(24, 72);
        textArea.setEditable(false);
        textArea.setLineWrap(false);
        frame.add(new JScrollPane(textArea));
        frame.pack();
        frame.setLocationByPlatform(true);
        frame.setDefaultCloseOperation(JFrame.HIDE_ON_CLOSE);
        frame.setVisible(true);
    }

    public synchronized boolean isInterruptPending() {
        return interruptPending;
    }

    public synchronized int getDataFifoSize() {
        return dataFifo.size();
    }

    public synchronized int getStatusFifoSize() {
        return statusFifo.size();
    }

    public synchronized String getPrintedText() {
        return printedText.toString();
    }

    public synchronized JTextArea getTextArea() {
        return textArea;
    }
}
