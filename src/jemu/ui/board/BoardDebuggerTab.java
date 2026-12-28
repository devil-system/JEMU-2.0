/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Optional UI-only extension, loaded reflectively by either debugger.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui.board;

import java.awt.*;
import java.awt.event.*;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import javax.swing.*;
import jemu.core.device.Computer;
import jemu.system.c64.C64;

/** Optional UI-only extension, loaded reflectively by either debugger. */
public final class BoardDebuggerTab extends JPanel {
    private final Supplier<Computer> source;
    private final BoardView view;
    private final JTextArea details = new JTextArea(5, 45);
    private final Timer timer;
    private final Map<String, String> previous = new HashMap<String, String>();
    private Computer computer;
    private jemu.core.cpu.Processor processor;
    private BoardModel model;
    private String selected = "cpu";
    private Window owner;
    private final WindowAdapter windowState =
            new WindowAdapter() {
                public void windowStateChanged(WindowEvent e) {
                    updateActivity();
                }

                public void windowIconified(WindowEvent e) {
                    updateActivity();
                }

                public void windowDeiconified(WindowEvent e) {
                    updateActivity();
                }

                public void windowClosed(WindowEvent e) {
                    timerStop();
                }
            };

    private BoardDebuggerTab(Supplier<Computer> source) {
        super(new BorderLayout());
        this.source = source;
        view =
                new BoardView(
                        id -> {
                            selected = id;
                            refreshDetails();
                        });
        details.setEditable(false);
        details.setLineWrap(true);
        details.setWrapStyleWord(true);
        details.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        details.setBackground(new Color(24, 30, 39));
        details.setForeground(new Color(210, 224, 231));
        details.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton reset = new JButton("Reset view");
        reset.addActionListener(e -> view.resetView());
        controls.add(reset);
        controls.add(new JLabel("Drag: rotate | Wheel: zoom | Click: details"));
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(new JScrollPane(details), BorderLayout.CENTER);
        bottom.add(
                new JLabel(
                        "  Blue: read | Red: write | Purple: both | Transfers per refresh interval | Logical connections"),
                BorderLayout.SOUTH);
        add(controls, BorderLayout.NORTH);
        add(view, BorderLayout.CENTER);
        add(bottom, BorderLayout.SOUTH);
        timer = new Timer(50, e -> sample());
        timer.setCoalesce(true);
        addHierarchyListener(
                e -> {
                    if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) {
                        bindWindow();
                        updateActivity();
                    }
                });
    }

    private boolean boardVisible() {
        return isShowing()
                && !(owner instanceof Frame
                        && (((Frame) owner).getExtendedState() & Frame.ICONIFIED) != 0);
    }

    private void bindWindow() {
        Window next = SwingUtilities.getWindowAncestor(this);
        if (next == owner) return;
        unbindWindow();
        owner = next;
        if (owner != null) {
            owner.addWindowListener(windowState);
            owner.addWindowStateListener(windowState);
        }
    }

    private void unbindWindow() {
        if (owner != null) {
            owner.removeWindowListener(windowState);
            owner.removeWindowStateListener(windowState);
            owner = null;
        }
    }

    private void updateActivity() {
        if (boardVisible()) {
            sample();
            timer.start();
        } else timerStop();
    }

    private void timerStop() {
        timer.stop();
        if (model != null) model.stop();
    }

    public void removeNotify() {
        timerStop();
        unbindWindow();
        super.removeNotify();
    }

    private void sample() {
        if (!boardVisible()) {
            timerStop();
            return;
        }
        Computer next = source.get();
        if (next != computer || (next != null && next.getProcessor() != processor)) {
            if (model != null) model.stop();
            computer = next;
            model =
                    next == null
                            ? null
                            : next instanceof C64
                                    ? new C64BoardModel((C64) next)
                                    : next instanceof jemu.system.n64.N64
                                            ? new N64BoardModel((jemu.system.n64.N64) next)
                                            : new SystemBoardModel(next);
            processor = next == null ? null : next.getProcessor();
            previous.clear();
            selected = "cpu";
            view.setModel(model);
        }
        if (model != null && isShowing()) model.start();
        if (model != null) model.update();
        if (model != null) for (BoardModel.Link link : model.links()) link.sample();
        if (model != null)
            for (BoardModel.Chip chip : model.chips()) {
                String state = model.state(chip.id), old = previous.put(chip.id, state);
            }
        refreshDetails();
        view.repaint();
    }

    private void refreshDetails() {
        if (model == null) {
            details.setText("No machine selected.");
            return;
        }
        StringBuilder text =
                new StringBuilder(previous.containsKey(selected) ? previous.get(selected) : "");
        for (BoardModel.Link link : model.links())
            if (link.from.equals(selected) || link.to.equals(selected))
                text.append("\n")
                        .append(link.from)
                        .append(" <-> ")
                        .append(link.to)
                        .append(": R ")
                        .append(link.sampledReads)
                        .append(" / W ")
                        .append(link.sampledWrites);
        details.setText(text.toString());
    }

    public static void install(final Container host, Supplier<Computer> source) {
        if (!jemu.core.device.BoardTelemetry.ENABLED) return;
        if (!(host.getLayout() instanceof BorderLayout)) return;
        final JPanel original = new JPanel(new BorderLayout());
        final JTabbedPane tabs = new JTabbedPane();
        final BoardDebuggerTab board = new BoardDebuggerTab(source);
        move(host, original);
        tabs.addTab("Debugger", original);
        tabs.addTab("Board 3D", board);
        host.add(tabs, BorderLayout.CENTER);
        host.revalidate();
    }

    private static void move(Container from, Container to) {
        BorderLayout layout = (BorderLayout) from.getLayout();
        for (Component child : from.getComponents()) {
            Object constraint = layout.getConstraints(child);
            from.remove(child);
            to.add(child, constraint);
        }
    }
}
