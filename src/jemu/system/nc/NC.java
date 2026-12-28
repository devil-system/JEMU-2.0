/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Amstrad NC100/NC200 portable Z80 computer.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.nc;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import jemu.core.cpu.*;
import jemu.core.device.*;
import jemu.core.device.sound.*;
import jemu.core.device.storage.floppy.*;
import jemu.ui.Display;
import jemu.util.diss.*;

/**
 * Amstrad NC100/NC200 portable Z80 computer. Register semantics follow the NC IO specification.
 * References: MAME nc.cpp (Wilbert Pol, Kevin Thacker, Dirk Best), GPL-2.0-or-later, and Russell
 * Marks' nc100em. See licenses/NC-NOTICE.txt.
 */
public class NC extends Computer {
    public static final int CLOCK_HZ = 4606000, WIDTH = 480;
    public final boolean enhanced;
    final int height;
    final NCMemory memory;
    final Z80 cpu = new Z80(CLOCK_HZ);
    final NCKeyboard keyboard;
    final NCRTC rtc;
    final NCSound sound = new NCSound();
    final UPD765A fdc = new UPD765A(1);
    final Drive drive =
            new Drive(2) {
                public boolean isReady() {
                    return (waitControl & 4) == 0 && super.isReady();
                }
            };
    final Disassembler disassembler = new DissZ80();
    long ticks, fdcIRQDue;
    int displayStart,
            irqStatus,
            irqMask,
            uartControl = 255,
            powerControl = 1,
            waitControl,
            framePhase,
            keyPhase,
            samplePhase,
            fdcPhase,
            frames;
    byte[] card;
    Path cardPath;
    boolean cardProtected, cardDirty, warp;
    String persistenceError = "";
    final boolean persistEnabled = !"false".equals(System.getProperty("jemu.nc.persistence"));
    final StringBuilder printer = new StringBuilder(), serialOut = new StringBuilder();
    final java.util.Queue<Integer> serialIn =
            new java.util.concurrent.ConcurrentLinkedQueue<Integer>();
    int printerByte, serialMode;
    volatile int serialCommand;
    boolean serialExpectMode = true, serialRx;
    int serialData = -1;
    long serialNext;
    final ArrayDeque<int[]> strokes = new ArrayDeque<int[]>();
    int[] currentStroke;
    int strokeTicks;
    boolean strokeHeld, strokeLeading, strokeTrailing;
    volatile boolean serialMouseEnabled = true;
    final NCSerialMouse mouseInput = new NCSerialMouse();
    Display mouseDisplay;
    int mouseButtons;
    double mouseFractionX, mouseFractionY;
    boolean mouseCaptured, mouseInControls, mouseWarpPending;
    int mouseWarpX, mouseWarpY;
    long mouseWarpWhen, mouseWarpDeadline;
    int footerKeyDown = -1;
    double captureX, captureY;
    final NCColorKeys colorKeys = new NCColorKeys(this);
    Robot mouseRobot;
    Cursor mouseHiddenCursor, mouseSavedCursor;
    final java.awt.event.MouseAdapter serialMouse =
            new java.awt.event.MouseAdapter() {
                public void mouseEntered(MouseEvent e) {
                    if (mouseWarpPending
                            && Math.abs(e.getX() - mouseWarpX) <= 1
                            && Math.abs(e.getY() - mouseWarpY) <= 1) {
                        mouseWarpPending = false;
                        mouseWarpWhen = Math.max(mouseWarpWhen, e.getWhen());
                    }
                }

                public void mouseExited(MouseEvent e) {
                    handleMouseExit();
                }

                public void mouseMoved(MouseEvent e) {
                    move(e);
                }

                public void mouseDragged(MouseEvent e) {
                    move(e);
                }

                void move(MouseEvent e) {
                    if (!mouseCaptured) return;
                    if (mouseWarpPending) {
                        if (Math.abs(e.getX() - mouseWarpX) <= 1
                                && Math.abs(e.getY() - mouseWarpY) <= 1) {
                            mouseWarpPending = false;
                            mouseWarpWhen = Math.max(mouseWarpWhen, e.getWhen());
                            return;
                        }
                        if (System.nanoTime() < mouseWarpDeadline) return;
                        mouseWarpPending = false;
                    }
                    if (e.getWhen() <= mouseWarpWhen) return;
                    Rectangle lcd = lcdBounds();
                    if (mouseInControls) {
                        if (e.getY() < footerBounds().y) {
                            releaseFooterKey();
                            mouseInControls = false;
                            colorKeys.hidePointer();
                            captureX = Math.max(lcd.x, Math.min(lcd.x + lcd.width - 1, e.getX()));
                            captureY = lcd.y + lcd.height - Math.min(16, lcd.height / 4);
                            centerMouse();
                            return;
                        }
                        Rectangle area = footerBounds();
                        int x = Math.max(area.x, Math.min(area.x + area.width - 2, e.getX()));
                        int y = Math.max(area.y, Math.min(area.y + area.height - 2, e.getY()));
                        colorKeys.showPointer(
                                (x - area.x) * WIDTH / Math.max(1, area.width),
                                (y - area.y) * NCColorKeys.HEIGHT / Math.max(1, area.height));
                        if (x != e.getX() || y != e.getY()) positionHostMouse(x, y);
                        return;
                    }
                    int cx = lcd.x + lcd.width / 2, cy = lcd.y + lcd.height / 2;
                    int hostDx = e.getX() - cx, hostDy = e.getY() - cy;
                    if (hostDx == 0 && hostDy == 0) return;
                    captureX =
                            Math.max(lcd.x + 1, Math.min(lcd.x + lcd.width - 2, captureX + hostDx));
                    captureY = Math.max(lcd.y + 1, captureY + hostDy);
                    if (captureY >= lcd.y + lcd.height) {
                        int x = (int) captureX,
                                y =
                                        Math.min(
                                                mouseDisplay.getHeight() - 1,
                                                Math.max(footerBounds().y + 4, (int) captureY));
                        mouseButtons = 0;
                        sendMouse(0, 0, 0);
                        mouseInControls = true;
                        Rectangle footer = footerBounds();
                        colorKeys.showPointer(
                                (x - footer.x) * WIDTH / Math.max(1, footer.width),
                                (y - footer.y) * NCColorKeys.HEIGHT / Math.max(1, footer.height));
                        positionHostMouse(x, y);
                        return;
                    }
                    mouseFractionX += hostDx * WIDTH / (double) Math.max(1, lcd.width);
                    mouseFractionY += hostDy * height / (double) Math.max(1, lcd.height);
                    int dx = (int) mouseFractionX, dy = (int) mouseFractionY;
                    mouseFractionX -= dx;
                    mouseFractionY -= dy;
                    sendMouse(dx, dy, mouseButtons);
                    centerMouse();
                }

                public void mousePressed(MouseEvent e) {
                    if (e.getButton() == MouseEvent.BUTTON2) {
                        releaseMouse();
                        e.consume();
                        return;
                    }
                    if (!lcdBounds().contains(e.getPoint())) {
                        if (footerBounds().contains(e.getPoint())
                                && e.getButton() == MouseEvent.BUTTON1) {
                            releaseFooterKey();
                            Rectangle footer = footerBounds();
                            footerKeyDown =
                                    colorKeys.keyAt(
                                            (e.getX() - footer.x)
                                                    * WIDTH
                                                    / Math.max(1, footer.width));
                            keyboard.bit(keyboard.position(footerKeyDown), true);
                            colorKeys.repaint();
                            e.consume();
                        }
                        return;
                    }
                    if (!serialMouseEnabled) return;
                    if (!mouseCaptured) {
                        captureMouse();
                        e.consume();
                        return;
                    }
                    if (mouseInControls) return;
                    if (e.getButton() == MouseEvent.BUTTON1) mouseButtons |= 1;
                    if (e.getButton() == MouseEvent.BUTTON3) mouseButtons |= 2;
                    sendMouse(0, 0, mouseButtons);
                }

                public void mouseReleased(MouseEvent e) {
                    if (e.getButton() == MouseEvent.BUTTON1 && footerKeyDown >= 0) {
                        releaseFooterKey();
                        return;
                    }
                    if (!mouseCaptured || mouseInControls || e.getButton() == MouseEvent.BUTTON2)
                        return;
                    if (e.getButton() == MouseEvent.BUTTON1) mouseButtons &= ~1;
                    if (e.getButton() == MouseEvent.BUTTON3) mouseButtons &= ~2;
                    sendMouse(0, 0, mouseButtons);
                }
            };

    Rectangle lcdBounds() {
        Rectangle bounds = mouseDisplay.getPointerViewportBounds();
        bounds.height = bounds.height * height / (height + NCColorKeys.HEIGHT);
        return bounds;
    }

    Rectangle footerBounds() {
        Rectangle bounds = mouseDisplay.getPointerViewportBounds();
        int lcdHeight = bounds.height * height / (height + NCColorKeys.HEIGHT);
        bounds.y += lcdHeight;
        bounds.height -= lcdHeight;
        return bounds;
    }

    void repaintControls() {
        if (display == null || keyboard == null) return;
        int[] pixels = display.getPixels();
        if (pixels != null && pixels.length >= WIDTH * (height + NCColorKeys.HEIGHT)) {
            colorKeys.render(pixels, WIDTH * height);
            display.updateImage(false);
        }
    }

    boolean captureMouse() {
        if (!serialMouseEnabled || mouseDisplay == null || !mouseDisplay.isShowing()) return false;
        try {
            if (mouseRobot == null) mouseRobot = new Robot();
            if (mouseHiddenCursor == null)
                mouseHiddenCursor =
                        Toolkit.getDefaultToolkit()
                                .createCustomCursor(
                                        new java.awt.image.BufferedImage(
                                                16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB),
                                        new Point(0, 0),
                                        "NC serial mouse");
            mouseSavedCursor = mouseDisplay.getCursor();
            mouseDisplay.requestFocusInWindow();
            mouseButtons = 0;
            mouseFractionX = mouseFractionY = 0;
            mouseCaptured = true;
            mouseInControls = false;
            colorKeys.hidePointer();
            Rectangle lcd = lcdBounds();
            captureX = lcd.x + lcd.width / 2;
            captureY = lcd.y + lcd.height / 2;
            mouseDisplay.setCursor(mouseHiddenCursor);
            centerMouse();
            return mouseCaptured;
        } catch (AWTException | SecurityException ex) {
            releaseMouse();
            return false;
        }
    }

    void centerMouse() {
        if (mouseDisplay == null || mouseInControls) return;
        Rectangle lcd = lcdBounds();
        positionHostMouse(lcd.x + lcd.width / 2, lcd.y + lcd.height / 2);
    }

    void positionHostMouse(int x, int y) {
        if (!mouseCaptured || mouseRobot == null || mouseDisplay == null) return;
        try {
            Point origin = mouseDisplay.getLocationOnScreen();
            Point current = MouseInfo.getPointerInfo().getLocation();
            if (current.x == origin.x + x && current.y == origin.y + y) return;
            mouseWarpPending = true;
            mouseWarpX = x;
            mouseWarpY = y;
            mouseWarpWhen = System.currentTimeMillis();
            mouseWarpDeadline = System.nanoTime() + 50000000L;
            mouseRobot.mouseMove(origin.x + x, origin.y + y);
        } catch (IllegalComponentStateException | SecurityException ex) {
            releaseMouse();
        }
    }

    void handleMouseExit() {
        // Boundary notifications can be queued before Robot's warp. Do not feed
        // their old coordinates back into the relative-motion calculation.
        if (!mouseCaptured || mouseDisplay == null) return;
        javax.swing.SwingUtilities.invokeLater(
                () -> {
                    if (!mouseCaptured || mouseDisplay == null || mouseWarpPending) return;
                    if (!mouseInControls) {
                        centerMouse();
                        return;
                    }
                    try {
                        Point p = MouseInfo.getPointerInfo().getLocation(),
                                origin = mouseDisplay.getLocationOnScreen();
                        p.translate(-origin.x, -origin.y);
                        Rectangle area = footerBounds();
                        if (p.y < area.y) {
                            serialMouse.mouseMoved(
                                    new MouseEvent(
                                            mouseDisplay,
                                            MouseEvent.MOUSE_MOVED,
                                            System.currentTimeMillis(),
                                            0,
                                            p.x,
                                            p.y,
                                            0,
                                            false));
                        } else {
                            positionHostMouse(
                                    Math.max(area.x, Math.min(area.x + area.width - 2, p.x)),
                                    Math.min(area.y + area.height - 2, p.y));
                        }
                    } catch (IllegalComponentStateException ex) {
                        releaseMouse();
                    }
                });
    }

    void releaseFooterKey() {
        if (footerKeyDown >= 0) {
            keyboard.bit(keyboard.position(footerKeyDown), false);
            footerKeyDown = -1;
            colorKeys.repaint();
        }
    }

    void releaseMouse() {
        boolean wasCaptured = mouseCaptured;
        mouseCaptured = false;
        mouseInControls = false;
        mouseWarpPending = false;
        mouseWarpWhen = 0;
        colorKeys.hidePointer();
        releaseFooterKey();
        if (wasCaptured && mouseDisplay != null)
            mouseDisplay.setCursor(
                    mouseSavedCursor == null ? Cursor.getDefaultCursor() : mouseSavedCursor);
        mouseSavedCursor = null;
        mouseButtons = 0;
        mouseFractionX = mouseFractionY = 0;
        if (wasCaptured) sendMouse(0, 0, 0);
    }

    @Override
    protected void displaySet() {
        releaseMouse();
        if (mouseDisplay != null) {
            mouseDisplay.removeMouseListener(serialMouse);
            mouseDisplay.removeMouseMotionListener(serialMouse);
        }
        if (display != null) {
            super.displaySet();
            mouseDisplay = display;
            display.addMouseListener(serialMouse);
            display.addMouseMotionListener(serialMouse);
        } else mouseDisplay = null;
    }

    public boolean isSerialMouseEnabled() {
        return serialMouseEnabled;
    }

    public void setSerialMouseEnabled(boolean enabled) {
        boolean held = mouseButtons != 0;
        if (!enabled) releaseMouse();
        serialMouseEnabled = enabled;
        mouseFractionX = mouseFractionY = 0;
        mouseInput.clear();
        if (!enabled && held) queueSerial(new byte[] {64, 0, 0});
    }

    void sendMouse(int dx, int dy, int buttons) {
        if (serialMouseEnabled && (serialCommand & 4) != 0) mouseInput.offer(dx, dy, buttons);
    }

    public NC(String name) {
        super(name);
        enhanced = name.equalsIgnoreCase("NC200");
        height = enhanced ? 128 : 64;
        setBasePath(enhanced ? "nc200" : "nc100");
        memory = new NCMemory(this);
        keyboard = new NCKeyboard(enhanced);
        rtc = new NCRTC(enhanced);
        cpu.setMemoryDevice(memory);
        cpu.setCycleDevice(this);
        cpu.addInputDeviceMapping(new DeviceMapping(this, 0, 0));
        cpu.addOutputDeviceMapping(new DeviceMapping(this, 0, 0));
        fdc.setDrive(0, drive);
        fdc.setInterruptDevice(
                new Device("NC200 FDC IRQ latch") {
                    public void setInterrupt(int mask) {
                        fdcIRQDue = ticks + CLOCK_HZ / 10000;
                    }

                    public void clearInterrupt(int mask) {}
                },
                1);
    }

    public void initialise() {
        rtc.followHost =
                jemu.ui.Settings.getBoolean(
                        "EXTRAS_" + Computer.canonicalModelKey(getName()) + "_NCRTCHOST", true);
        memory.rom = getRom(romPath + (enhanced ? "nc200.rom" : "nc100.rom"));
        if (memory.rom.length != (enhanced ? 524288 : 262144))
            throw new IllegalStateException("Wrong Amstrad NC firmware size");
        loadBattery();
        if (persistEnabled) {
            String saved =
                    jemu.ui.Settings.get(
                            "EXTRAS_" + Computer.canonicalModelKey(getName()) + "_PCCARD", "");
            if (!saved.isEmpty() && Files.isRegularFile(Paths.get(saved)))
                try {
                    mountCard(saved);
                } catch (IOException e) {
                    persistenceError = e.getMessage();
                }
        }
        super.initialise();
        setTimer(sound.player);
        sound.player.play();
    }

    public synchronized void reset() {
        releaseMouse();
        boolean resume = isRunning();
        stop();
        ticks = fdcIRQDue = 0;
        displayStart =
                irqStatus = irqMask = framePhase = keyPhase = samplePhase = fdcPhase = frames = 0;
        uartControl = 255;
        powerControl = 1;
        waitControl = 0;
        Arrays.fill(memory.banks, 0);
        keyboard.clear();
        stopAutoType();
        sound.reset();
        fdc.reset();
        serialExpectMode = true;
        serialMode = serialCommand = 0;
        serialRx = false;
        serialData = -1;
        serialNext = 0;
        serialIn.clear();
        mouseInput.clear();
        mouseFractionX = mouseFractionY = 0;
        mouseButtons = 0;
        cpu.clearInterrupt(1);
        super.reset();
        if (resume) start();
    }

    public void cycle() {
        ticks++;
        if ((serialCommand & 4) != 0
                && serialData < 0
                && ticks >= serialNext
                && (!serialIn.isEmpty() || mouseInput.pending)) updateSerial();
        if (++keyPhase >= CLOCK_HZ / 100) {
            keyPhase = 0;
            advanceTyping();
            irqStatus |= 8;
            updateSerial();
            updateIRQ();
        }
        if (enhanced) {
            fdcPhase += 4000000;
            if (fdcPhase >= CLOCK_HZ) {
                fdcPhase -= CLOCK_HZ;
                fdc.cycle();
            }
            if (fdcIRQDue != 0 && ticks >= fdcIRQDue) {
                fdcIRQDue = 0;
                irqStatus |= 32;
                updateIRQ();
            }
        }
        samplePhase += sound.player.getSampleRate();
        if (samplePhase >= CLOCK_HZ) {
            samplePhase -= CLOCK_HZ;
            sound.sample();
        }
        if (++framePhase >= CLOCK_HZ / 50) {
            framePhase = 0;
            frames++;
            rtc.refresh();
            if (frames % 250 == 0 && persistEnabled)
                try {
                    flushStorage();
                } catch (IOException e) {
                    persistenceError = e.getMessage();
                }
            frame();
        }
    }

    void updateIRQ() {
        if ((irqStatus & irqMask) != 0) cpu.setInterrupt(1);
        else cpu.clearInterrupt(1);
    }

    void frame() {
        if (display != null && frameSkip == 0) {
            int[] pixels = display.getPixels();
            if (pixels.length >= WIDTH * (height + NCColorKeys.HEIGHT)) {
                int fg = enhanced && (powerControl & 4) == 0 ? 0x0c549f : 0x384063,
                        bg = enhanced && (powerControl & 4) == 0 ? 0xbeb794 : 0xada071;
                for (int y = 0; y < height; y++)
                    for (int x = 0; x < WIDTH; x++) {
                        int b =
                                memory.ram[
                                                (displayStart + y * 64 + (x >>> 3))
                                                        & (memory.ram.length - 1)]
                                        & 255;
                        pixels[y * WIDTH + x] =
                                (powerControl & 1) != 0 && (b & (128 >> (x & 7))) != 0 ? fg : bg;
                    }
                colorKeys.render(pixels, WIDTH * height);
                display.updateImage(false);
            }
        }
        if (!GraphicsEnvironment.isHeadless() && !warp) syncProcessor();
    }

    @Override
    protected void syncProcessor(long count, long deviation) {
        if (timer != null) {
            long target = startTime + count, now = timer.getCount();
            if (now > target && now - target <= Math.max(0L, deviation)) {
                startTime = target;
                startCycles = cpu.getCycles();
                setFrameSkip(0);
                return;
            }
        }
        super.syncProcessor(count, deviation);
    }

    public int readPort(int port) {
        int p = port & 255;
        if (p >= 0x10 && p <= 0x13) return memory.banks[p & 3];
        if (p == 0x90) return irqStatus ^ 255;
        if (p == 0xa0)
            return (card == null ? 128 : 0)
                    | (card == null || cardProtected ? 64 : 0)
                    | (card != null ? 16 : 0);
        if (p >= 0xb0 && p <= 0xb9) {
            if (!enhanced && p == 0xb9) {
                irqStatus &= ~8;
                updateIRQ();
            }
            return keyboard.rows[p - 0xb0];
        }
        if (p == 0x80 && enhanced) return 0;
        if (p == 0xc0) {
            int b = serialData < 0 ? 0 : serialData;
            serialData = -1;
            serialRx = false;
            serialNext = ticks + Math.max(1, CLOCK_HZ * 10 / (150 << (uartControl & 7)));
            updateSerial();
            return b;
        }
        if (p == 0xc1) return 0x85 | (serialData >= 0 && (serialCommand & 4) != 0 ? 2 : 0);
        if ((!enhanced && p >= 0xd0 && p <= 0xdf) || (enhanced && (p == 0xd0 || p == 0xd1)))
            return rtc.read(p);
        if (enhanced && (p == 0xe0 || p == 0xe1)) return fdc.readPort(p & 1);
        return 255;
    }

    public void writePort(int port, int value) {
        int p = port & 255;
        value &= 255;
        if (p <= 15) {
            displayStart = (value & (enhanced ? 0xe0 : 0xf0)) << 8;
            return;
        }
        if (p >= 0x10 && p <= 0x13) {
            memory.banks[p & 3] = value;
            return;
        }
        if (p >= 0x50 && p <= 0x53) {
            sound.write(p, value);
            return;
        }
        switch (p) {
            case 0x20:
                if (enhanced && (value & 1) != 0 && (waitControl & 1) == 0) fdc.terminalCount();
                waitControl = value;
                return;
            case 0x30:
                if ((uartControl & 64) != 0 && (value & 64) == 0) {
                    printer.append((char) printerByte);
                    irqStatus |= enhanced ? 1 : 4;
                }
                if ((uartControl & 8) != 0 && (value & 8) == 0) {
                    serialExpectMode = true;
                    serialCommand = 0;
                    serialRx = false;
                    serialData = -1;
                    serialIn.clear();
                    mouseInput.clear();
                }
                uartControl = value;
                updateIRQ();
                return;
            case 0x40:
                printerByte = value;
                return;
            case 0x60:
                irqMask = value;
                updateIRQ();
                return;
            case 0x70:
                powerControl = value;
                return;
            case 0x90:
                irqStatus &= value;
                updateIRQ();
                return;
            case 0xc0:
                serialOut.append((char) value);
                if (!enhanced && (serialCommand & 1) != 0) {
                    irqStatus |= 2;
                    updateIRQ();
                }
                return;
            case 0xc1:
                if (serialExpectMode) {
                    serialMode = value;
                    serialExpectMode = false;
                } else if ((value & 64) != 0) {
                    serialExpectMode = true;
                    serialCommand = 0;
                } else {
                    int previous = serialCommand;
                    serialCommand = value;
                    if (serialMouseEnabled && (value & 2) != 0 && (previous & 2) == 0)
                        serialIn.add((int) 'M');
                    updateSerial();
                }
                return;
            default:
                break;
        }
        if ((!enhanced && p >= 0xd0 && p <= 0xdf) || (enhanced && (p == 0xd0 || p == 0xd1)))
            rtc.write(p, value);
        else if (enhanced && (p == 0xe0 || p == 0xe1)) fdc.writePort(p & 1, value);
    }

    void updateSerial() {
        if (serialData < 0 && ticks >= serialNext && (serialCommand & 4) != 0) {
            Integer next = serialIn.poll();
            if (next == null && serialMouseEnabled) next = mouseInput.poll();
            if (next != null) serialData = next;
        }
        boolean rx = serialData >= 0 && (serialCommand & 4) != 0;
        if (rx && !serialRx) irqStatus |= enhanced ? 4 : 1;
        serialRx = rx;
        updateIRQ();
    }

    public void queueSerial(byte[] data) {
        for (byte b : data) serialIn.add(b & 255);
    }

    public String getSerialText() {
        return serialOut.toString();
    }

    public String getPrinterText() {
        return printer.toString();
    }

    int cardRead(int address) {
        if (card == null) return 255;
        if ((uartControl & 128) == 0) return 255;
        return address < card.length ? card[address] & 255 : 255;
    }

    void cardWrite(int address, int value) {
        if (card != null && !cardProtected && (uartControl & 128) != 0 && address < card.length) {
            if (card[address] != (byte) value) {
                card[address] = (byte) value;
                cardDirty = true;
            }
        }
    }

    public void mountCard(String name) throws IOException {
        byte[] data = Files.readAllBytes(Paths.get(name));
        if (data.length == 0 || data.length > 1048576 || data.length % 16384 != 0)
            throw new IOException("PCMCIA SRAM image must contain 16 KB banks, up to 1 MB");
        flushCard();
        card = data;
        cardPath = Paths.get(name).toAbsolutePath();
        cardProtected = !Files.isWritable(cardPath);
        cardDirty = false;
        if (persistEnabled)
            jemu.ui.Settings.set(
                    "EXTRAS_" + Computer.canonicalModelKey(getName()) + "_PCCARD",
                    cardPath.toString());
    }

    public void createCard(String name, int kb) throws IOException {
        if (kb != 64 && kb != 128 && kb != 256 && kb != 512 && kb != 1024)
            throw new IOException("Use a 64, 128, 256, 512 or 1024 KB SRAM card");
        Files.write(Paths.get(name), new byte[kb * 1024], StandardOpenOption.CREATE_NEW);
        mountCard(name);
    }

    public void ejectCard() throws IOException {
        flushCard();
        card = null;
        cardPath = null;
        cardDirty = false;
        if (persistEnabled)
            jemu.ui.Settings.set("EXTRAS_" + Computer.canonicalModelKey(getName()) + "_PCCARD", "");
    }

    @Override
    protected boolean ejectCustomMedium(String path) throws Exception {
        if (cardPath != null
                && cardPath.toFile().getCanonicalPath().equals(new File(path).getCanonicalPath())) {
            ejectCard();
            return true;
        }
        return false;
    }

    public void flushCard() throws IOException {
        if (cardDirty && card != null && cardPath != null && !cardProtected) {
            Files.write(cardPath, card);
            cardDirty = false;
        }
    }

    public String getCardPath() {
        return cardPath == null ? "" : cardPath.toString();
    }

    public boolean isRtcFollowingPC() {
        return rtc.followHost;
    }

    public void setRtcFollowingPC(boolean enabled) {
        rtc.setFollowHost(enabled);
    }

    public void synchronizeClock() {
        rtc.now = java.time.LocalDateTime.now().withNano(0);
        rtc.sync();
    }

    public String getCardStatus() {
        return card == null
                ? "No PCMCIA SRAM card"
                : cardPath
                        + "\n"
                        + (card.length / 1024)
                        + " KB, "
                        + (cardProtected ? "read-only" : "read/write")
                        + (cardDirty ? ", modified" : "")
                        + (persistenceError.isEmpty() ? "" : "\nSave error: " + persistenceError);
    }

    public boolean isCardProtected() {
        return cardProtected;
    }

    public void setCardProtected(boolean protect) throws IOException {
        if (protect) flushCard();
        if (!protect && cardPath != null && !Files.isWritable(cardPath))
            throw new IOException("Card image file is read-only");
        cardProtected = protect;
    }

    Path batteryPath() {
        return Paths.get(filePath).getParent().resolve("save/nvram.bin");
    }

    void loadBattery() {
        if (!persistEnabled) return;
        Path path = batteryPath();
        if (Files.isRegularFile(path))
            try {
                byte[] b = Files.readAllBytes(path);
                if (b.length == memory.ram.length + 128 + 64) {
                    System.arraycopy(b, 0, memory.ram, 0, memory.ram.length);
                    System.arraycopy(b, memory.ram.length, rtc.regs, 0, 128);
                    for (int i = 0; i < 4; i++)
                        System.arraycopy(b, memory.ram.length + 128 + i * 16, rtc.pages[i], 0, 16);
                    Path clock = path.resolveSibling("rtc-offset.txt");
                    if (Files.isRegularFile(clock))
                        try {
                            rtc.now =
                                    java.time.LocalDateTime.now()
                                            .plusSeconds(
                                                    Long.parseLong(
                                                            new String(
                                                                            Files.readAllBytes(
                                                                                    clock),
                                                                            StandardCharsets
                                                                                    .US_ASCII)
                                                                    .trim()))
                                            .withNano(0);
                        } catch (NumberFormatException ignored) {
                        }
                    rtc.sync();
                }
            } catch (IOException e) {
                persistenceError = e.getMessage();
            }
    }

    public void flushStorage() throws IOException {
        rtc.refresh();
        flushCard();
        if (!persistEnabled) return;
        Path path = batteryPath();
        Files.createDirectories(path.getParent());
        byte[] b = new byte[memory.ram.length + 192];
        System.arraycopy(memory.ram, 0, b, 0, memory.ram.length);
        System.arraycopy(rtc.regs, 0, b, memory.ram.length, 128);
        for (int i = 0; i < 4; i++)
            System.arraycopy(rtc.pages[i], 0, b, memory.ram.length + 128 + i * 16, 16);
        Files.write(path, b);
        long offset =
                java.time.temporal.ChronoUnit.SECONDS.between(
                        java.time.LocalDateTime.now().withNano(0), rtc.now);
        Files.write(
                path.resolveSibling("rtc-offset.txt"),
                Long.toString(offset).getBytes(StandardCharsets.US_ASCII));
    }

    public Drive[] getFloppyDrives() {
        return enhanced ? new Drive[] {drive} : new Drive[0];
    }

    public void mountDisk(int unit, String name) throws IOException {
        if (!enhanced || unit != 0) throw new IOException("Only NC200 drive A is available");
        NCDisk disk = new NCDisk(name, Files.readAllBytes(Paths.get(name)));
        drive.setDisc(Drive.BOTH_HEADS, disk);
        drive.setWriteProtected(!disk.writable);
        fdc.diskChanged(0);
    }

    public void ejectDisk(int unit) {
        if (enhanced && unit == 0) {
            drive.removeDisc();
            fdc.diskChanged(0);
        }
    }

    public Processor getProcessor() {
        return cpu;
    }

    public NCMemory getMemory() {
        return memory;
    }

    public Disassembler getDisassembler() {
        return disassembler;
    }

    public Dimension getDisplaySize(boolean large) {
        return new Dimension(WIDTH, height + NCColorKeys.HEIGHT);
    }

    public Dimension getDisplayScale(boolean large) {
        return large ? Display.SCALE_2 : Display.SCALE_1;
    }

    public int getBorderColor() {
        return 0xada071;
    }

    public void setPalette(int n) {}

    public void setWarpMode(boolean value) {
        warp = value;
        sound.player.setUnrestrictedPlayback(value);
    }

    public boolean isWarpMode() {
        return warp;
    }

    public void powerButton() {
        if ((powerControl & 1) == 0) powerControl |= 1;
        if (enhanced) {
            irqStatus |= 16;
            updateIRQ();
        } else cpu.nmi();
    }

    public void keyPressed(KeyEvent event) {
        int k = event.getKeyCode();
        if (k == KeyEvent.VK_F12) {
            reset();
            return;
        }
        if (k == KeyEvent.VK_END) {
            powerButton();
            return;
        }
        keyboard.key(
                k == KeyEvent.VK_F1
                        ? KeyEvent.VK_ALT
                        : k == KeyEvent.VK_F2
                                ? KeyEvent.VK_LEFT
                                : k == KeyEvent.VK_F3
                                        ? KeyEvent.VK_RIGHT
                                        : k == KeyEvent.VK_F4
                                                ? KeyEvent.VK_DOWN
                                                : k == KeyEvent.VK_F7
                                                        ? KeyEvent.VK_ALT_GRAPH
                                                        : k == KeyEvent.VK_F8
                                                                ? KeyEvent.VK_CONTEXT_MENU
                                                                : k,
                event.getKeyLocation(),
                true);
        colorKeys.repaint();
    }

    public void keyReleased(KeyEvent event) {
        int k = event.getKeyCode();
        keyboard.key(
                k == KeyEvent.VK_F1
                        ? KeyEvent.VK_ALT
                        : k == KeyEvent.VK_F2
                                ? KeyEvent.VK_LEFT
                                : k == KeyEvent.VK_F3
                                        ? KeyEvent.VK_RIGHT
                                        : k == KeyEvent.VK_F4
                                                ? KeyEvent.VK_DOWN
                                                : k == KeyEvent.VK_F7
                                                        ? KeyEvent.VK_ALT_GRAPH
                                                        : k == KeyEvent.VK_F8
                                                                ? KeyEvent.VK_CONTEXT_MENU
                                                                : k,
                event.getKeyLocation(),
                false);
        colorKeys.repaint();
    }

    public void displayLostFocus() {
        keyboard.clear();
        releaseMouse();
    }

    public void launch(char command) {
        if (Character.toUpperCase(command) == 'B') keyboard.capsOn = true;
        stopAutoType();
        strokes.add(
                new int[] {
                    keyboard.position(KeyEvent.VK_ALT),
                    keyboard.position(Character.toUpperCase(command))
                });
    }

    public void autoType(String text) {
        for (char ch : text.replace("\r\n", "\n").toCharArray()) {
            int code = 0;
            boolean shift = false;
            if (ch >= 'a' && ch <= 'z') {
                code = Character.toUpperCase(ch);
                shift = keyboard.capsOn;
            } else if (ch >= 'A' && ch <= 'Z') {
                code = ch;
                shift = !keyboard.capsOn;
            } else if (ch >= '0' && ch <= '9') code = ch;
            else if (ch == '\n' || ch == '\r') code = KeyEvent.VK_ENTER;
            else if (ch == ' ') code = KeyEvent.VK_SPACE;
            else {
                String plain = "-=[];'#,./\\", upper = "_+{}:@~<>?|";
                int[] keys = {
                    KeyEvent.VK_MINUS,
                    KeyEvent.VK_EQUALS,
                    KeyEvent.VK_OPEN_BRACKET,
                    KeyEvent.VK_CLOSE_BRACKET,
                    KeyEvent.VK_SEMICOLON,
                    KeyEvent.VK_QUOTE,
                    KeyEvent.VK_BACK_SLASH,
                    KeyEvent.VK_COMMA,
                    KeyEvent.VK_PERIOD,
                    KeyEvent.VK_SLASH,
                    KeyEvent.VK_BACK_SLASH
                };
                int i = plain.indexOf(ch);
                if (i >= 0) code = keys[i];
                else if ((i = upper.indexOf(ch)) >= 0) {
                    code = keys[i];
                    shift = true;
                } else if (ch == '"') {
                    code = KeyEvent.VK_2;
                    shift = true;
                } else if (ch == '(') {
                    code = KeyEvent.VK_9;
                    shift = true;
                } else if (ch == ')') {
                    code = KeyEvent.VK_0;
                    shift = true;
                } else if (ch == '*') {
                    code = KeyEvent.VK_8;
                    shift = true;
                } else if (ch == '!') {
                    code = KeyEvent.VK_1;
                    shift = true;
                }
            }
            int pos = keyboard.position(code);
            if (pos >= 0) strokes.add(shift ? new int[] {0, pos} : new int[] {pos});
        }
    }

    public void stopAutoType() {
        strokes.clear();
        if (currentStroke != null) for (int p : currentStroke) if (p >= 0) keyboard.bit(p, false);
        currentStroke = null;
        strokeTicks = 0;
        strokeHeld = strokeLeading = strokeTrailing = false;
    }

    void advanceTyping() {
        if (strokeTicks > 0) {
            strokeTicks--;
            return;
        }
        if (strokeTrailing) {
            if (currentStroke[0] >= 0) keyboard.bit(currentStroke[0], false);
            currentStroke = null;
            strokeTrailing = false;
            strokeTicks = 3;
            return;
        }
        if (strokeLeading) {
            for (int p : currentStroke) if (p >= 0) keyboard.bit(p, true);
            strokeLeading = false;
            strokeHeld = true;
            strokeTicks = 12;
            return;
        }
        if (strokeHeld) {
            strokeHeld = false;
            if (currentStroke.length > 1) {
                for (int i = 1; i < currentStroke.length; i++)
                    if (currentStroke[i] >= 0) keyboard.bit(currentStroke[i], false);
                strokeTrailing = true;
                strokeTicks = 5;
            } else {
                if (currentStroke[0] >= 0) keyboard.bit(currentStroke[0], false);
                currentStroke = null;
                strokeTicks = 3;
            }
            return;
        }
        currentStroke = strokes.pollFirst();
        if (currentStroke != null) {
            if (currentStroke.length > 1) {
                if (currentStroke[0] >= 0) keyboard.bit(currentStroke[0], true);
                strokeLeading = true;
                strokeTicks = 5;
            } else {
                if (currentStroke[0] >= 0) keyboard.bit(currentStroke[0], true);
                strokeHeld = true;
                strokeTicks = 8;
            }
        }
    }

    @Override
    public void loadFileImpl(int type, String name) throws Exception {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".card") || lower.endsWith(".sram") || lower.endsWith(".bin")) {
            mountCard(name);
            return;
        }
        if (lower.endsWith(".img") || lower.endsWith(".dsk")) {
            mountDisk(0, name);
            return;
        }
        if (lower.endsWith(".bas") || lower.endsWith(".txt")) {
            autoType(new String(getFile(name), StandardCharsets.UTF_8));
            return;
        }
        throw new IOException(
                "NC supports PCMCIA CARD/SRAM/BIN images, NC200 720K IMG/DSK, or BASIC text listings");
    }

    public void dispose() {
        releaseMouse();
        stop();
        if (mouseDisplay != null) {
            mouseDisplay.removeMouseListener(serialMouse);
            mouseDisplay.removeMouseMotionListener(serialMouse);
            mouseDisplay = null;
        }
        try {
            flushStorage();
        } catch (IOException e) {
            System.err.println("NC storage save failed: " + e.getMessage());
        }
        super.dispose();
        fdc.reset();
        sound.player.dispose();
    }
}
