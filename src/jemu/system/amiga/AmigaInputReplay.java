/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Records host-key events relative to a loaded Amiga save state and replays them
 *               deterministically on the next load of that state.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Records host-key events relative to a loaded Amiga save state and replays them deterministically
 * on the next load of that state.
 *
 * <p>The sidecar uses the save-state name with the extension {@code .a5r}. The desktop UI asks
 * whether to record or play after loading a state. The system property {@code
 * jemu.a500.inputReplayMode} accepts {@code auto}, {@code record}, {@code replay}, or {@code off}.
 */
final class AmigaInputReplay {

    private static final int MAGIC = 0x41355250; // "A5RP"
    private static final int VERSION = 1;
    private static final byte KEY_UP = 0;
    private static final byte KEY_DOWN = 1;
    private static final byte TIMELINE_MARKER = 2;
    private static final long MARKER_INTERVAL = AmigaMachine.CHIPSET_CLOCK / 2L;

    private enum State {
        IDLE,
        RECORDING,
        REPLAYING
    }

    private static final class Event {
        final long cycle;
        final byte action;
        final int keyCode;
        final int keyLocation;

        Event(long cycle, byte action, int keyCode, int keyLocation) {
            this.cycle = cycle;
            this.action = action;
            this.keyCode = keyCode;
            this.keyLocation = keyLocation;
        }
    }

    private final AmigaMachine amiga;
    private volatile State state = State.IDLE;
    private DataOutputStream recording;
    private final List<Event> events = new ArrayList<Event>();
    private int replayIndex;
    private long baseCycle;
    private long lastMarkerCycle;
    private File sidecar;

    AmigaInputReplay(AmigaMachine amiga) {
        this.amiga = amiga;
    }

    synchronized void startForState(String statePath) {
        startForState(statePath, System.getProperty("jemu.a500.inputReplayMode", "auto"));
    }

    synchronized void startForState(String statePath, String requestedMode) {
        stop();
        sidecar = sidecarFor(statePath);

        String requested = requestedMode == null ? "off" : requestedMode.trim().toLowerCase();
        if ("off".equals(requested)) {
            return;
        }

        boolean replay =
                "replay".equals(requested) || ("auto".equals(requested) && sidecar.isFile());
        if (replay) {
            try {
                loadReplay(sidecar);
                baseCycle = amiga.getProcessor().getCycles();
                replayIndex = 0;
                state = State.REPLAYING;
                System.out.println(
                        "[A500 Replay] Playing "
                                + sidecar.getPath()
                                + " ("
                                + events.size()
                                + " events)");
                return;
            } catch (IOException ex) {
                System.err.println(
                        "[A500 Replay] Cannot read " + sidecar.getPath() + ": " + ex.getMessage());
                if ("replay".equals(requested)) {
                    return;
                }
            }
        }

        try {
            File parent = sidecar.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            recording =
                    new DataOutputStream(
                            new BufferedOutputStream(new FileOutputStream(sidecar, false)));
            recording.writeInt(MAGIC);
            recording.writeInt(VERSION);
            baseCycle = amiga.getProcessor().getCycles();
            lastMarkerCycle = 0;
            state = State.RECORDING;
            writeEvent(0, TIMELINE_MARKER, 0, 0);
            System.out.println("[A500 Replay] Recording " + sidecar.getPath());
        } catch (IOException ex) {
            state = State.IDLE;
            closeRecording();
            System.err.println(
                    "[A500 Replay] Cannot create " + sidecar.getPath() + ": " + ex.getMessage());
        }
    }

    synchronized void recordKey(boolean pressed, int keyCode, int keyLocation) {
        if (state != State.RECORDING) {
            return;
        }
        long offset = currentOffset();
        try {
            writeEvent(offset, pressed ? KEY_DOWN : KEY_UP, keyCode, keyLocation);
        } catch (IOException ex) {
            recordingFailed(ex);
        }
    }

    void tick() {
        // Ordinary emulation has no recording/replay side effects. Avoid a
        // monitor round-trip on every shared-bus tick in that common case.
        if (state == State.IDLE) return;
        tickActive();
    }

    private synchronized void tickActive() {
        if (state == State.RECORDING) {
            long offset = currentOffset();
            if (offset - lastMarkerCycle >= MARKER_INTERVAL) {
                try {
                    writeEvent(offset, TIMELINE_MARKER, 0, 0);
                    lastMarkerCycle = offset;
                } catch (IOException ex) {
                    recordingFailed(ex);
                }
            }
            return;
        }
        if (state != State.REPLAYING) {
            return;
        }

        long offset = currentOffset();
        while (replayIndex < events.size() && events.get(replayIndex).cycle <= offset) {
            Event event = events.get(replayIndex++);
            if (event.action == KEY_DOWN || event.action == KEY_UP) {
                amiga.dispatchReplayKey(event.keyCode, event.keyLocation, event.action == KEY_DOWN);
            }
        }
        if (replayIndex >= events.size()) {
            state = State.IDLE;
            System.out.println(
                    "[A500 Replay] Finished " + sidecar.getPath() + " at cycle +" + offset);
        }
    }

    synchronized boolean isReplaying() {
        return state == State.REPLAYING;
    }

    synchronized void stop() {
        if (state == State.RECORDING && recording != null) {
            try {
                writeEvent(currentOffset(), TIMELINE_MARKER, 0, 0);
            } catch (IOException ex) {
                System.err.println("[A500 Replay] Final marker failed: " + ex.getMessage());
            }
        }
        closeRecording();
        state = State.IDLE;
        events.clear();
        replayIndex = 0;
    }

    private long currentOffset() {
        return Math.max(0L, amiga.getProcessor().getCycles() - baseCycle);
    }

    private void writeEvent(long cycle, byte action, int keyCode, int keyLocation)
            throws IOException {
        recording.writeLong(cycle);
        recording.writeByte(action);
        recording.writeInt(keyCode);
        recording.writeByte(keyLocation);
        recording.flush();
    }

    private void loadReplay(File file) throws IOException {
        events.clear();
        try (DataInputStream in =
                new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            if (in.readInt() != MAGIC) {
                throw new IOException("invalid replay signature");
            }
            int version = in.readInt();
            if (version != VERSION) {
                throw new IOException("unsupported replay version " + version);
            }
            long previous = -1;
            while (true) {
                try {
                    long cycle = in.readLong();
                    byte action = in.readByte();
                    int keyCode = in.readInt();
                    int location = in.readUnsignedByte();
                    if (cycle < previous) {
                        throw new IOException("events are not ordered by cycle");
                    }
                    if (action < KEY_UP || action > TIMELINE_MARKER) {
                        throw new IOException("invalid event type " + action);
                    }
                    events.add(new Event(cycle, action, keyCode, location));
                    previous = cycle;
                } catch (EOFException end) {
                    break;
                }
            }
        }
        if (events.isEmpty()) {
            throw new IOException("empty replay");
        }
    }

    private void recordingFailed(IOException ex) {
        System.err.println("[A500 Replay] Recording stopped: " + ex.getMessage());
        closeRecording();
        state = State.IDLE;
    }

    private void closeRecording() {
        if (recording == null) {
            return;
        }
        try {
            recording.close();
        } catch (IOException ignored) {
        }
        recording = null;
    }

    static File sidecarFor(String statePath) {
        int dot = statePath.lastIndexOf('.');
        String base = dot >= 0 ? statePath.substring(0, dot) : statePath;
        return new File(base + ".a5r");
    }
}
