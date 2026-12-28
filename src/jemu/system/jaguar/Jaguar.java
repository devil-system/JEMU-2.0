/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Connects the Atari Jaguar hardware core to JEMU input, video, audio and media
 *               handling.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.jaguar;

import java.awt.*;
import java.awt.event.KeyEvent;
import java.io.*;
import java.nio.file.*;
import jemu.core.cpu.Processor;
import jemu.core.device.Computer;
import jemu.core.device.memory.Memory;

/** Atari Jaguar frontend, backed by an in-process Java hardware implementation. */
public class Jaguar extends Computer {
    final JaguarMachine machine;
    final JaguarCPU cpu = new JaguarCPU(this);
    private JaguarAudio audio;
    private volatile int buttons, keypad;
    private volatile String error;
    private int frames;
    private int imageWidth = 320;
    private boolean saveKeyDown, loadKeyDown;
    private long deadline;
    long lastCoreNanos, lastAudioNanos, lastDisplayNanos, lastSyncNanos;
    int lastAudioSamples;

    long audioUnderruns() {
        return audio == null ? 0 : audio.underruns();
    }

    long audioDropped() {
        return audio == null ? 0 : audio.droppedFields();
    }

    private final Memory memory =
            new Memory("Jaguar main RAM (read-only debugger view)", 24) {
                public int readByte(int address) {
                    try {
                        return machine.read(address, 1)[0] & 255;
                    } catch (IOException e) {
                        return 255;
                    }
                }

                public int writeByte(int address, int value) {
                    return value;
                }
            };

    public Jaguar(String name) {
        this(name, Paths.get("system/jaguar"));
    }

    Jaguar(String name, Path root) {
        super(name);
        machine = new JaguarMachine(root);
        String gd = jemu.ui.Settings.get("EXTRAS_JAGUAR_GAMEDRIVE", "auto");
        try {
            machine.setGameDriveMode("enabled".equals(gd) ? 2 : "disabled".equals(gd) ? 0 : 1);
        } catch (Exception impossible) {
            throw new IllegalStateException(impossible);
        }
        setBasePath("jaguar");
        cpu.setMemoryDevice(memory);
    }
    /** 0 Disabled, 1 Automatic, 2 Enabled. Changing cartridge hardware restarts it. */
    public int getGameDriveMode() {
        return machine.gameDriveMode();
    }

    public synchronized void setGameDriveMode(int mode) throws Exception {
        if (mode == getGameDriveMode()) return;
        boolean resume = isRunning();
        stop();
        try {
            machine.setGameDriveMode(mode);
            cpu.reset();
            buttons = keypad = frames = 0;
            deadline = 0;
            error = null;
            if (audio != null) audio.flush();
        } finally {
            if (resume) start();
        }
    }

    public boolean isCartridgeLoaded() {
        return machine.loaded();
    }

    public Path getDefaultStatePath() {
        return machine.defaultStatePath();
    }

    public synchronized void saveState(Path path) throws Exception {
        boolean resume = isRunning();
        stop();
        try {
            machine.saveState(path);
        } finally {
            if (resume) start();
        }
    }

    public synchronized void loadState(Path path) throws Exception {
        boolean resume = isRunning();
        stop();
        try {
            JaguarProcess.Frame f = machine.loadState(path);
            cpu.reset();
            buttons = keypad = frames = 0;
            deadline = 0;
            error = null;
            if (audio != null) audio.flush();
            present(f);
        } finally {
            if (resume) start();
        }
    }

    public void quickSaveState() {
        quickState(true);
    }

    public void quickLoadState() {
        quickState(false);
    }

    private void quickState(boolean save) {
        Path path = getDefaultStatePath();
        try {
            buttons = keypad = 0;
            if (save) saveState(path);
            else loadState(path);
            String message = save ? "State saved" : "State loaded";
            System.out.println("[Jaguar] " + message + ": " + path);
            if (display != null) {
                display.showInfo(12, message, 180);
                display.repaint();
            }
        } catch (Exception e) {
            String message = (save ? "Save failed: " : "Load failed: ") + e.getMessage();
            System.err.println("[Jaguar] " + message);
            if (display != null) {
                display.showInfo(12, message, 300);
                display.repaint();
            }
        }
    }

    private void present(JaguarProcess.Frame f) {
        if (display == null || f.width == 0 || f.height == 0) return;
        if (imageWidth != f.width || display.getPixels().length != f.pixels.length) {
            imageWidth = f.width;
            display.setImageSize(getDisplaySize(true), getDisplayScale(true));
            final jemu.ui.Display target = display;
            javax.swing.SwingUtilities.invokeLater(
                    () -> {
                        target.revalidate();
                        Window window = javax.swing.SwingUtilities.getWindowAncestor(target);
                        if (window != null && window.isDisplayable() && !target.isFullscreen())
                            window.pack();
                    });
        }
        int[] dst = display.getPixels();
        System.arraycopy(f.pixels, 0, dst, 0, f.pixels.length);
        display.updateImage(false);
    }

    public void initialise() {
        if (!GraphicsEnvironment.isHeadless()) audio = new JaguarAudio();
        super.initialise();
    }

    public synchronized void reset() {
        boolean resume = isRunning();
        stop();
        try {
            machine.reset();
            cpu.reset();
            buttons = keypad = frames = 0;
            deadline = 0;
            error = null;
            if (audio != null) audio.flush();
        } catch (IOException e) {
            fail(e);
        } finally {
            if (resume && error == null) start();
        }
    }

    public void loadFileImpl(int type, String filename) throws Exception {
        String lower = filename.toLowerCase();
        if (lower.endsWith(".cue") || lower.endsWith(".chd"))
            throw new IOException("Jaguar CD is not connected in this initial integration");
        boolean resume = isRunning();
        stop();
        try {
            machine.load(Paths.get(filename));
            cpu.reset();
            buttons = keypad = frames = 0;
            deadline = 0;
            error = null;
            if (audio != null) audio.flush();
        } finally {
            if (resume) start();
        }
    }

    void advance() {
        try {
            long stage = System.nanoTime();
            JaguarProcess.Frame f = machine.frame(buttons, keypad);
            cpu.elapsed();
            lastCoreNanos = System.nanoTime() - stage;
            lastAudioNanos = lastDisplayNanos = 0;
            if (f != null) {
                lastAudioSamples = f.audio.length;
                stage = System.nanoTime();
                if (audio != null) audio.write(f.audio);
                lastAudioNanos = System.nanoTime() - stage;
                stage = System.nanoTime();
                if (display != null && frameSkip == 0 && f.width > 0) {
                    present(f);
                }
                lastDisplayNanos = System.nanoTime() - stage;
                if (++frames % 120 == 0) machine.flushSave();
            }
            stage = System.nanoTime();
            syncProcessor();
            lastSyncNanos = System.nanoTime() - stage;
        } catch (Exception e) {
            fail(e);
        }
    }

    private void fail(Exception e) {
        error = e.getMessage();
        System.err.println("[Jaguar] " + error);
        cpu.stop();
    }

    void resumeTiming() {
        deadline = System.nanoTime();
    }

    protected void syncProcessor() {
        // Carry the fractional field duration; rounding every field to 17 ms
        // would slow a 60.054 Hz machine and its audio by roughly two percent.
        long now = System.nanoTime();
        frameSkip = 0;
        if (audio != null) {
            long delay = audio.syncDelayNanos();
            if (delay >= 0) {
                // Pace from samples actually played, not a second wall clock.
                // When audio is short, immediately compute the next field.
                long limit = now + 100000000L;
                while (delay > 0 && System.nanoTime() < limit) {
                    java.util.concurrent.locks.LockSupport.parkNanos(Math.min(delay, 2000000L));
                    if (Thread.currentThread().isInterrupted()) break;
                    delay = audio.syncDelayNanos();
                }
                if (delay > 0) {
                    audio.disablePacing();
                } else {
                    deadline = System.nanoTime();
                    return;
                }
            }
        }
        now = System.nanoTime();
        if (deadline == 0) deadline = now;
        deadline += 1000000000000L / Math.max(1, machine.fps());
        frameSkip = 0;
        // When the core falls behind, do not add another sleep while resyncing.
        if (now - deadline > 250000000L) deadline = now;
        while ((now = System.nanoTime()) < deadline)
            try {
                long left = deadline - now;
                Thread.sleep(left / 1000000L, (int) (left % 1000000L));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
    }

    public String getEmulationError() {
        return error;
    }

    public Processor getProcessor() {
        return cpu;
    }

    public Memory getMemory() {
        return memory;
    }

    public Dimension getDisplaySize(boolean large) {
        return new Dimension(imageWidth, 240);
    }

    public Dimension getDisplayScale(boolean large) {
        return large ? new Dimension(2, 2) : new Dimension(1, 1);
    }

    public int getBorderColor() {
        return 0;
    }

    public void setPalette(int n) {}

    private void key(int code, boolean down) {
        int bit = -1, k = -1;
        switch (code) {
            case KeyEvent.VK_UP:
            case KeyEvent.VK_KP_UP:
                bit = 4;
                break;
            case KeyEvent.VK_DOWN:
            case KeyEvent.VK_KP_DOWN:
                bit = 5;
                break;
            case KeyEvent.VK_LEFT:
            case KeyEvent.VK_KP_LEFT:
                bit = 6;
                break;
            case KeyEvent.VK_RIGHT:
            case KeyEvent.VK_KP_RIGHT:
                bit = 7;
                break;
            case KeyEvent.VK_Z:
            case KeyEvent.VK_SPACE:
                bit = 8;
                break; // Jaguar A
            case KeyEvent.VK_X:
            case KeyEvent.VK_CONTROL:
                bit = 0;
                break; // Jaguar B
            case KeyEvent.VK_C:
                bit = 1;
                break;
            case KeyEvent.VK_ENTER:
            case KeyEvent.VK_O:
                bit = 3;
                break; // Option
            case KeyEvent.VK_P:
                bit = 2;
                break;
            case KeyEvent.VK_MULTIPLY:
            case KeyEvent.VK_MINUS:
                k = 10;
                break;
            case KeyEvent.VK_DIVIDE:
            case KeyEvent.VK_EQUALS:
                k = 11;
                break;
            default:
                if (code >= KeyEvent.VK_0 && code <= KeyEvent.VK_9) k = code - KeyEvent.VK_0;
                else if (code >= KeyEvent.VK_NUMPAD0 && code <= KeyEvent.VK_NUMPAD9)
                    k = code - KeyEvent.VK_NUMPAD0;
        }
        if (bit >= 0) {
            if (down) buttons |= 1 << bit;
            else buttons &= ~(1 << bit);
        }
        if (k >= 0) {
            if (down) keypad |= 1 << k;
            else keypad &= ~(1 << k);
        }
    }

    public void processKeyEvent(KeyEvent e) {
        // State commands remain available when the emulation is paused.
        if (e.getKeyCode() == KeyEvent.VK_F5 || e.getKeyCode() == KeyEvent.VK_F9) {
            if (e.getID() == KeyEvent.KEY_PRESSED) keyPressed(e);
            else if (e.getID() == KeyEvent.KEY_RELEASED) keyReleased(e);
            return;
        }
        super.processKeyEvent(e);
    }

    public void keyPressed(KeyEvent e) {
        // The classic host consumes key events before Swing menu accelerators
        // see them. Handle these shortcuts on the machine input path too.
        if (e.isControlDown() && e.getKeyCode() == KeyEvent.VK_F5) {
            e.consume();
            if (!saveKeyDown) {
                saveKeyDown = true;
                quickSaveState();
            }
            return;
        }
        if (e.isControlDown() && e.getKeyCode() == KeyEvent.VK_F9) {
            e.consume();
            if (!loadKeyDown) {
                loadKeyDown = true;
                quickLoadState();
            }
            return;
        }
        key(e.getKeyCode(), true);
    }

    public void keyReleased(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.VK_F5) {
            saveKeyDown = false;
            e.consume();
            return;
        }
        if (e.getKeyCode() == KeyEvent.VK_F9) {
            loadKeyDown = false;
            e.consume();
            return;
        }
        key(e.getKeyCode(), false);
    }

    public void displayLostFocus() {
        buttons = keypad = 0;
        saveKeyDown = loadKeyDown = false;
    }

    public void dispose() {
        super.dispose();
        try {
            machine.close();
        } finally {
            if (audio != null) audio.close();
        }
    }
}
