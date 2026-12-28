/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      One modeless cassette window, backed by the active machine's native device.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.awt.*;
import java.awt.event.*;
import java.io.File;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import jemu.core.device.Computer;
import jemu.core.device.tape.TapeDeck;

/** One modeless cassette window, backed by the active machine's native device. */
public final class TapeControlsDialog extends JDialog {
    private static final WeakHashMap<Window, WeakReference<TapeControlsDialog>> WINDOWS =
            new WeakHashMap<Window, WeakReference<TapeControlsDialog>>();
    final Computer computer;
    final TapeDeck deck;
    final JLabel filename = new JLabel(), status = new JLabel();
    final JButton insert = new JButton("Insert..."),
            play = new JButton("Play"),
            pause = new JButton("Pause"),
            rewind = new JButton("Rewind"),
            eject = new JButton("Eject"),
            go = new JButton("Go"),
            close = new JButton("Close");
    final JProgressBar progress = new JProgressBar(0, 100);
    final JComboBox<String> blocks = new JComboBox<String>();
    private final JPanel blockPanel = new JPanel(new BorderLayout(8, 0));
    private final javax.swing.Timer timer;
    private String blockKey = "";

    public static void show(Computer c) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> show(c));
            return;
        }
        if (c == null || c.getTapeDeck() == null || c.getDisplay() == null) return;
        Window owner = SwingUtilities.getWindowAncestor(c.getDisplay());
        WeakReference<TapeControlsDialog> ref = WINDOWS.get(owner);
        TapeControlsDialog old = ref == null ? null : ref.get();
        if (old != null && old.isDisplayable()) {
            if (old.computer == c) {
                old.setVisible(true);
                old.toFront();
                return;
            }
            old.dispose();
        }
        TapeControlsDialog dialog = new TapeControlsDialog(owner, c);
        WINDOWS.put(owner, new WeakReference<TapeControlsDialog>(dialog));
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
    }

    TapeControlsDialog(Window owner, Computer computer) {
        super(owner, "Cassette - " + computer.getName(), ModalityType.MODELESS);
        this.computer = computer;
        deck = computer.getTapeDeck();
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setResizable(false);
        JPanel content = new JPanel(new BorderLayout(8, 10));
        content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        setContentPane(content);
        filename.setPreferredSize(new Dimension(560, 20));
        status.setPreferredSize(new Dimension(560, 20));
        JPanel names = new JPanel(new GridLayout(0, 1, 0, 5));
        names.add(filename);
        names.add(status);
        content.add(names, BorderLayout.NORTH);
        JPanel center = new JPanel(new BorderLayout(0, 8));
        progress.setStringPainted(true);
        center.add(progress, BorderLayout.NORTH);
        blockPanel.add(new JLabel("Block"), BorderLayout.WEST);
        blockPanel.add(blocks, BorderLayout.CENTER);
        blockPanel.add(go, BorderLayout.EAST);
        center.add(blockPanel, BorderLayout.SOUTH);
        content.add(center, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        for (JButton b : new JButton[] {insert, play, pause, rewind, eject, close}) buttons.add(b);
        content.add(buttons, BorderLayout.SOUTH);
        insert.addActionListener(e -> choose());
        play.addActionListener(e -> change(deck::play));
        pause.addActionListener(e -> change(deck::pause));
        rewind.addActionListener(e -> change(deck::rewind));
        eject.addActionListener(e -> change(deck::eject));
        close.addActionListener(e -> dispose());
        go.addActionListener(
                e -> {
                    int i = blocks.getSelectedIndex();
                    if (i >= 0) change(() -> deck.seek(i));
                });
        getRootPane()
                .registerKeyboardAction(
                        e -> dispose(),
                        KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                        JComponent.WHEN_IN_FOCUSED_WINDOW);
        timer =
                new javax.swing.Timer(
                        250,
                        e -> {
                            if (computer.getDisplay() == null) dispose();
                            else refresh();
                        });
        addWindowListener(
                new WindowAdapter() {
                    public void windowOpened(WindowEvent e) {
                        timer.start();
                    }

                    public void windowClosed(WindowEvent e) {
                        timer.stop();
                        if (computer.getDisplay() != null)
                            computer.getDisplay().requestFocusInWindow();
                    }
                });
        ToolTheme.apply(this);
        refresh();
        pack();
        setMinimumSize(new Dimension(Math.max(540, getWidth()), getHeight()));
        setSize(getMinimumSize());
    }

    private interface Action {
        void run() throws Exception;
    }

    private void choose() {
        JFileChooser chooser = new JFileChooser(computer.getFilePath());
        chooser.setDialogTitle("Insert cassette - " + computer.getName());
        String[] extensions = deck.getExtensions();
        String[] suffixes = new String[extensions.length];
        for (int i = 0; i < extensions.length; i++) {
            int dot = extensions[i].lastIndexOf('.');
            suffixes[i] = extensions[i].substring(dot + 1);
        }
        chooser.setFileFilter(
                new FileNameExtensionFilter(
                        "Cassette images (" + String.join(", ", extensions) + ")", suffixes));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File file = chooser.getSelectedFile();
        if (!deck.accepts(file.getName())) {
            error(
                    new IllegalArgumentException(
                            "Choose a supported cassette image: " + String.join(", ", extensions)));
            return;
        }
        change(() -> computer.loadFile(Computer.TYPE_TAPE_IMAGE, file.getAbsolutePath()));
    }

    private void change(Action action) {
        if (computer.getDisplay() == null) {
            dispose();
            return;
        }
        boolean resume = computer.isRunning();
        if (resume) computer.stop();
        try {
            action.run();
            blockKey = "";
        } catch (Exception error) {
            error(error);
        } finally {
            if (resume) computer.start();
            refresh();
        }
    }

    private void error(Exception e) {
        JOptionPane.showMessageDialog(this, e.getMessage(), "Cassette", JOptionPane.ERROR_MESSAGE);
    }

    void refresh() {
        boolean loaded = deck.isLoaded();
        setText(filename, deck.getImageName());
        filename.setToolTipText(deck.getImageName());
        String detail = deck.getStatus().replace('\n', ' ').replace('\r', ' ');
        setText(status, detail.length() > 110 ? detail.substring(0, 107) + "..." : detail);
        status.setToolTipText(detail);
        int p = deck.getProgress();
        progress.setValue(Math.max(0, p));
        progress.setString(
                p < 0
                        ? (deck.isDirectLoader()
                                ? "Direct image loader"
                                : loaded ? "Position not available" : "No cassette")
                        : p + "%");
        play.setEnabled(loaded && deck.canPlay());
        pause.setEnabled(loaded && deck.canPause());
        rewind.setEnabled(loaded && deck.canRewind());
        eject.setEnabled(loaded && deck.canEject());
        String tip =
                "This cassette reader is controlled by software; no manual Play/Pause transport is implemented.";
        play.setToolTipText(
                deck.canPlay() ? "Engage playback; the machine retains control of its motor" : tip);
        pause.setToolTipText(deck.canPause() ? "Pause without rewinding" : tip);
        int count = deck.getBlockCount();
        String key = deck.getImageName() + "|" + count;
        if (!key.equals(blockKey)) {
            blockKey = key;
            blocks.removeAllItems();
            for (int i = 0; i < count; i++) blocks.addItem(deck.getBlockName(i));
            if (count > 0)
                blocks.setSelectedIndex(Math.max(0, Math.min(count - 1, deck.getCurrentBlock())));
        }
        boolean visible = count > 0 && deck.canSeek();
        if (blockPanel.isVisible() != visible) {
            blockPanel.setVisible(visible);
            pack();
        }
        go.setEnabled(loaded && visible);
    }

    private static void setText(JLabel label, String text) {
        if (!text.equals(label.getText())) label.setText(text);
    }

    @Override
    public void dispose() {
        if (timer != null) timer.stop();
        super.dispose();
    }
}
