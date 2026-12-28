/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Checks preview-position preservation when video settings change.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

import jemu.tools.plusvideo.*;
import javax.swing.*;
import java.nio.file.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.*;

public class PlusVideoPreviewPositionTest {
    static PlusVideoFrame f;

    static Object get(String n) throws Exception {
        Field x = PlusVideoFrame.class.getDeclaredField(n);
        x.setAccessible(true);
        return x.get(f);
    }

    interface Check {
        boolean ok() throws Exception;
    }

    static void waitFor(Check c) throws Exception {
        long end = System.currentTimeMillis() + 25000, stable = 0;
        while (System.currentTimeMillis() < end) {
            boolean[] ok = {false};
            SwingUtilities.invokeAndWait(
                    () -> {
                        try {
                            ok[0] =
                                    get("worker") == null
                                            && !((javax.swing.Timer) get("previewRefresh"))
                                                    .isRunning()
                                            && c.ok();
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            if (ok[0]) {
                SwingUtilities.invokeAndWait(
                        () -> {
                            try {
                                ((javax.swing.Timer) get("timer")).stop();
                            } catch (Exception e) {
                                throw new RuntimeException(e);
                            }
                        });
                if (stable == 0) stable = System.currentTimeMillis();
                if (System.currentTimeMillis() - stable >= 150) return;
            } else stable = 0;
            Thread.sleep(15);
        }
        SwingUtilities.invokeAndWait(
                () -> {
                    try {
                        System.out.println(
                                "TIMEOUT frame="
                                        + get("frame")
                                        + " n="
                                        + (clip() == null ? 0 : clip().frames.size())
                                        + " contrast="
                                        + ((JSlider) get("contrast")).getValue()
                                        + " dirty="
                                        + get("previewDirty")
                                        + " worker="
                                        + get("worker")
                                        + " base="
                                        + get("previewInputStart")
                                        + " status="
                                        + ((JLabel) get("status")).getText());
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
        throw new AssertionError("Preview timeout");
    }

    static PlusVideoCodec.Clip clip() throws Exception {
        return (PlusVideoCodec.Clip) get("clip");
    }

    static void edt(Runnable r) throws Exception {
        SwingUtilities.invokeAndWait(r);
    }

    static void pauseSeek(int n) throws Exception {
        edt(
                () -> {
                    try {
                        ((javax.swing.Timer) get("timer")).stop();
                        ((JSlider) get("position")).setValue(n);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
    }

    static void checkPosition(int n) throws Exception {
        if ((Integer) get("frame") != n || ((JSlider) get("position")).getValue() != n)
            throw new AssertionError("Position reset: " + get("frame"));
    }

    public static void main(String[] args) throws Exception {
        jemu.ui.Settings.temporaryWrites(true);
        Path input = Paths.get(args[1]).toAbsolutePath();
        try {
            edt(
                    () -> {
                        try {
                            f = new PlusVideoFrame(() -> null, p -> {});
                            f.setVisible(true);
                            ((JTextField) get("ffmpeg")).setText(args[0]);
                            ((JSpinner) get("duration")).setValue(12.0);
                            ((JTextField) get("source")).setText(input.toString());
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            waitFor(() -> clip() != null && clip().frames.size() == 1);
            edt(
                    () -> {
                        try {
                            if (Math.abs(
                                            ((Number) ((JSpinner) get("duration")).getValue())
                                                            .doubleValue()
                                                    - 14)
                                    > 0.01) throw new AssertionError("MP4 duration not loaded");
                            ((JSpinner) get("duration")).setValue(12.0);
                            ((JButton) get("previewButton")).doClick();
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            waitFor(() -> clip().frames.size() == 96);
            pauseSeek(80);
            edt(
                    () -> {
                        try {
                            ((JSlider) get("contrast")).setValue(150);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            waitFor(() -> (Boolean) get("previewDirty"));
            final PlusVideoCodec.Frame expected =
                    new PlusVideoConverter()
                            .settings(false, 0, 100, 150)
                            .preview(args[0], input, 10, .125, 12, true, () -> false, n -> {})
                            .frames
                            .get(0);
            edt(
                    () -> {
                        try {
                            checkPosition(80);
                            if (clip().frames.size() != 96
                                    || !Arrays.equals(
                                            clip().frames.get(80).screen, expected.screen))
                                throw new AssertionError("Wrong time/picture at 10 sec");
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            edt(
                    () -> {
                        try {
                            ((JSlider) get("brightness")).setValue(20);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            Thread.sleep(450);
            waitFor(() -> get("worker") == null);
            edt(
                    () -> {
                        try {
                            checkPosition(80);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            pauseSeek(88);
            Thread.sleep(450);
            waitFor(() -> get("worker") == null);
            final PlusVideoCodec.Frame seek =
                    new PlusVideoConverter()
                            .settings(false, 20, 100, 150)
                            .preview(args[0], input, 11, .125, 12, true, () -> false, n -> {})
                            .frames
                            .get(0);
            edt(
                    () -> {
                        try {
                            checkPosition(88);
                            if (!Arrays.equals(clip().frames.get(88).screen, seek.screen))
                                throw new AssertionError("Dirty seek used stale settings");
                            ((JButton) get("play")).doClick();
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            waitFor(() -> !(Boolean) get("previewDirty") && clip().frames.size() == 96);
            edt(
                    () -> {
                        try {
                            ((javax.swing.Timer) get("timer")).stop();
                            int at = (Integer) get("frame");
                            if (at < 88 || at > 89)
                                throw new AssertionError("Resume jumped: " + at);
                            ((JComboBox) get("fps")).setSelectedIndex(2);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            waitFor(() -> (Boolean) get("previewDirty"));
            edt(
                    () -> {
                        try {
                            ((JButton) get("play")).doClick();
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            waitFor(() -> !(Boolean) get("previewDirty") && clip().frames.size() == 72);
            edt(
                    () -> {
                        try {
                            ((javax.swing.Timer) get("timer")).stop();
                            int at = (Integer) get("frame");
                            if (at < 66 || at > 67)
                                throw new AssertionError("FPS change lost source time: " + at);
                            ((JTextField) get("source"))
                                    .setText(Paths.get(args[2]).toAbsolutePath().toString());
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            waitFor(() -> clip().frames.size() == 1);
            edt(
                    () -> {
                        try {
                            checkPosition(0);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            edt(
                    () -> {
                        try {
                            ((JSpinner) get("start")).setValue(2.0);
                            ((JSpinner) get("duration")).setValue(12.0);
                            ((JComboBox) get("fps")).setSelectedIndex(0);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            waitFor(() -> clip().frames.size() == 1 && (Double) get("previewInputStart") == 2.0);
            edt(
                    () -> {
                        try {
                            ((JButton) get("previewButton")).doClick();
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            waitFor(() -> clip().frames.size() == 96);
            pauseSeek(80);
            final PlusVideoCodec.Clip[] beforeOffset = {null};
            edt(
                    () -> {
                        try {
                            beforeOffset[0] = clip();
                            ((JSlider) get("contrast")).setValue(120);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            waitFor(() -> (Boolean) get("previewDirty") && clip() != beforeOffset[0]);
            final PlusVideoCodec.Frame offset =
                    new PlusVideoConverter()
                            .settings(false, 20, 100, 120)
                            .preview(
                                    args[0],
                                    Paths.get(args[2]).toAbsolutePath(),
                                    12,
                                    .125,
                                    12,
                                    true,
                                    () -> false,
                                    n -> {})
                            .frames
                            .get(0);
            edt(
                    () -> {
                        try {
                            checkPosition(80);
                            if (!Arrays.equals(clip().frames.get(80).screen, offset.screen))
                                throw new AssertionError("Selection start offset lost");
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
            System.out.println(
                    "PASS contrast at 10s stays frame 80; repeated adjustments and edited scrubbing preserve time; Play resumes at 11s; FPS change maps to 11s; new source resets position; nonzero selection start uses the correct absolute source frame");
        } finally {
            edt(
                    () -> {
                        if (f != null)
                            f.dispatchEvent(
                                    new java.awt.event.WindowEvent(
                                            f, java.awt.event.WindowEvent.WINDOW_CLOSING));
                    });
        }
        System.exit(0);
    }
}
