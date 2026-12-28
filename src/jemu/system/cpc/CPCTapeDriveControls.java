/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the CPC Tape Drive Controls hardware component for Amstrad CPC/Plus.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import javax.swing.*;
import javax.swing.border.*;
import javax.swing.event.*;
import java.awt.*;
import java.awt.event.*;
import java.io.File;
import java.nio.file.Files;

public class CPCTapeDriveControls {

    // ?? Farben ???????????????????????????????????????????????????????
    private static final Color BG_DARK = new Color(40, 40, 40);
    private static final Color BG_BUTTON = new Color(60, 60, 60);
    private static final Color BG_HOVER = new Color(85, 85, 85);
    private static final Color BG_PRESSED = new Color(30, 30, 30);
    private static final Color BG_POPUP = new Color(50, 50, 50);
    private static final Color BG_SEL = new Color(55, 85, 130);
    private static final Color FG_TEXT = new Color(220, 220, 220);
    private static final Color FG_DIM = new Color(130, 130, 130);
    private static final Color FG_GREEN = new Color(80, 200, 80);
    private static final Color FG_YELLOW = new Color(220, 200, 80);
    private static final Color FG_ORANGE = new Color(220, 130, 50);
    private static final Color BORDER_COL = new Color(75, 75, 75);

    private static final Color COL_PLAY = new Color(35, 110, 35);
    private static final Color COL_STOP = new Color(130, 35, 35);
    private static final Color COL_REWIND = new Color(35, 70, 140);
    private static final Color COL_EJECT = new Color(85, 60, 18);

    // ?? Labels (ASCII-only) ??????????????????????????????????????????
    private static final String LBL_PLAY = " > ";
    private static final String LBL_PAUSE = "||";
    private static final String LBL_STOP = "[]";
    private static final String LBL_REWIND = "|<";
    private static final String LBL_EJECT = " ^ ";
    private static final String LBL_LOAD = "...";
    private static final String LBL_GO = "Go";
    private static final String LBL_CLOSE = "[X]";

    private final CPCTapeDrive drive;

    private JPanel mainPanel;
    private DarkButton btnPlay, btnStop, btnRewind, btnEject, btnGo, btnClose;
    private DarkCombo blockCombo;
    private JLabel lblStatus;
    private JProgressBar progressBar;
    private Timer updateTimer;
    private String loadedFileName = "";

    // ================================================================
    //  DarkButton
    // ================================================================
    private static class DarkButton extends JButton {

        private final Color bgHover, bgPressed, borderNormal, borderHover;
        private boolean hovered, pressed;

        DarkButton(String text, Color accent) {
            super(text);
            this.bgHover = accent.darker();
            this.bgPressed = BG_PRESSED;
            this.borderNormal = accent.darker().darker();
            this.borderHover = accent;
            init();
        }

        DarkButton(String text) {
            super(text);
            this.bgHover = BG_HOVER;
            this.bgPressed = BG_PRESSED;
            this.borderNormal = BORDER_COL;
            this.borderHover = BORDER_COL.brighter();
            init();
        }

        private void init() {
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setForeground(FG_TEXT);
            setFont(new Font("Monospaced", Font.BOLD, 11));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(
                    new MouseAdapter() {
                        public void mouseEntered(MouseEvent e) {
                            hovered = true;
                            repaint();
                        }

                        public void mouseExited(MouseEvent e) {
                            hovered = false;
                            pressed = false;
                            repaint();
                        }

                        public void mousePressed(MouseEvent e) {
                            pressed = true;
                            repaint();
                        }

                        public void mouseReleased(MouseEvent e) {
                            pressed = false;
                            repaint();
                        }
                    });
        }

        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();

            Color bg =
                    !isEnabled() ? BG_PRESSED : pressed ? bgPressed : hovered ? bgHover : BG_BUTTON;
            g2.setColor(bg);
            g2.fillRoundRect(0, 0, w - 1, h - 1, 4, 4);

            Color border =
                    (!isEnabled())
                            ? BORDER_COL.darker()
                            : (hovered && isEnabled()) ? borderHover : borderNormal;
            g2.setColor(border);
            g2.drawRoundRect(0, 0, w - 1, h - 1, 4, 4);

            g2.setFont(getFont());
            FontMetrics fm = g2.getFontMetrics();
            String txt = getText();
            g2.setColor(isEnabled() ? getForeground() : FG_DIM);
            g2.drawString(
                    txt, (w - fm.stringWidth(txt)) / 2, (h - fm.getHeight()) / 2 + fm.getAscent());
            g2.dispose();
        }

        public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            d.width = Math.max(d.width, 28);
            d.height = Math.max(d.height, 22);
            return d;
        }
    }

    // ================================================================
    //  DarkCombo  –  vollstaendig selbst gerendert, kein LAF-Artefakt
    // ================================================================
    private static class DarkCombo extends JComponent {

        private final DefaultListModel model = new DefaultListModel();
        private int selectedIndex = -1;
        private boolean hovered, pressed, enabled = true;
        private JPopupMenu popup;
        private JList popupList;

        // Listeners
        private final java.util.List<ActionListener> actionListeners =
                new java.util.ArrayList<ActionListener>();

        DarkCombo() {
            setFont(new Font("Monospaced", Font.PLAIN, 10));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setFocusable(true);
            buildPopup();

            addMouseListener(
                    new MouseAdapter() {
                        public void mouseEntered(MouseEvent e) {
                            hovered = true;
                            repaint();
                        }

                        public void mouseExited(MouseEvent e) {
                            hovered = false;
                            repaint();
                        }

                        public void mousePressed(MouseEvent e) {
                            if (!enabled) {
                                return;
                            }
                            pressed = true;
                            repaint();
                            showPopup();
                        }

                        public void mouseReleased(MouseEvent e) {
                            pressed = false;
                            repaint();
                        }
                    });
        }

        // ?? Popup ????????????????????????????????????????????????????
        private void buildPopup() {
            popupList = new JList(model);
            popupList.setBackground(BG_POPUP);
            popupList.setForeground(FG_TEXT);
            popupList.setFont(new Font("Monospaced", Font.PLAIN, 10));
            popupList.setSelectionBackground(BG_SEL);
            popupList.setSelectionForeground(Color.WHITE);
            popupList.setFixedCellHeight(18);
            popupList.setBorder(new EmptyBorder(2, 4, 2, 4));

            popupList.addMouseListener(
                    new MouseAdapter() {
                        public void mouseReleased(MouseEvent e) {
                            int i = popupList.locationToIndex(e.getPoint());
                            if (i >= 0) {
                                setSelectedIndex(i);
                                popup.setVisible(false);
                            }
                        }
                    });

            JScrollPane scroll = new JScrollPane(popupList);
            scroll.setBorder(new LineBorder(BORDER_COL, 1));
            scroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
            scroll.getVerticalScrollBar().setPreferredSize(new Dimension(8, 0));

            popup = new JPopupMenu();
            popup.setLayout(new BorderLayout());
            popup.add(scroll, BorderLayout.CENTER);
            popup.setBorder(new LineBorder(BORDER_COL, 1));
            popup.setBackground(BG_POPUP);
        }

        private void showPopup() {
            if (model.isEmpty()) {
                return;
            }
            int visRows = Math.min(model.getSize(), 10);
            int popH = visRows * 18 + 6;
            int popW = Math.max(getWidth(), 160);
            popup.setPreferredSize(new Dimension(popW, popH));

            if (selectedIndex >= 0) {
                popupList.setSelectedIndex(selectedIndex);
                popupList.ensureIndexIsVisible(selectedIndex);
            }
            popup.show(this, 0, getHeight());
        }

        // ?? Modell-Methoden ??????????????????????????????????????????
        public void removeAllItems() {
            model.clear();
            selectedIndex = -1;
            repaint();
        }

        public void addItem(Object item) {
            model.addElement(item);
            if (selectedIndex < 0) {
                selectedIndex = 0;
            }
            repaint();
        }

        public void setSelectedIndex(int i) {
            if (i < 0 || i >= model.getSize()) {
                return;
            }
            selectedIndex = i;
            repaint();
            fireAction();
        }

        public int getSelectedIndex() {
            return selectedIndex;
        }

        public int getItemCount() {
            return model.getSize();
        }

        public Object getSelectedItem() {
            return (selectedIndex >= 0 && selectedIndex < model.getSize())
                    ? model.getElementAt(selectedIndex)
                    : null;
        }

        public void setEnabled(boolean b) {
            enabled = b;
            super.setEnabled(b);
            repaint();
        }

        public void addActionListener(ActionListener l) {
            actionListeners.add(l);
        }

        public void removeActionListener(ActionListener l) {
            actionListeners.remove(l);
        }

        public ActionListener[] getActionListeners() {
            return actionListeners.toArray(new ActionListener[0]);
        }

        private void fireAction() {
            ActionEvent ev = new ActionEvent(this, ActionEvent.ACTION_PERFORMED, "");
            for (ActionListener l : actionListeners) {
                l.actionPerformed(ev);
            }
        }

        // ?? Painting ?????????????????????????????????????????????????
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();

            // Hintergrund
            Color bg =
                    !enabled ? BG_PRESSED : pressed ? BG_PRESSED : hovered ? BG_HOVER : BG_BUTTON;
            g2.setColor(bg);
            g2.fillRoundRect(0, 0, w - 1, h - 1, 4, 4);

            // Rahmen
            g2.setColor(hovered && enabled ? BORDER_COL.brighter() : BORDER_COL);
            g2.drawRoundRect(0, 0, w - 1, h - 1, 4, 4);

            // Pfeil-Bereich rechts
            int arrowW = 14;
            g2.setColor(BORDER_COL);
            g2.drawLine(w - arrowW - 1, 1, w - arrowW - 1, h - 2);

            // Dreieck
            int ax = w - arrowW / 2 - 1;
            int ay = h / 2;
            int[] xs = {ax - 3, ax + 3, ax};
            int[] ys = {ay - 2, ay - 2, ay + 2};
            g2.setColor(enabled ? FG_DIM : BG_HOVER);
            g2.fillPolygon(xs, ys, 3);

            // Text
            g2.setFont(getFont());
            g2.setColor(enabled ? FG_TEXT : FG_DIM);
            g2.setClip(4, 0, w - arrowW - 8, h);
            FontMetrics fm = g2.getFontMetrics();
            String txt = selectedIndex >= 0 ? model.getElementAt(selectedIndex).toString() : "";
            g2.drawString(txt, 5, (h - fm.getHeight()) / 2 + fm.getAscent());
            g2.dispose();
        }

        public Dimension getPreferredSize() {
            return new Dimension(160, 22);
        }
    }

    // ================================================================
    //  Konstruktor
    // ================================================================
    public CPCTapeDriveControls(CPCTapeDrive drive) {
        this.drive = drive;
        buildUI();
        startUpdateTimer();
    }

    public JComponent getControls() {
        return mainPanel;
    }

    public void notifyTapeLoaded(final String fileName) {
        this.loadedFileName = fileName;
        SwingUtilities.invokeLater(
                new Runnable() {
                    public void run() {
                        lblStatus.setToolTipText(fileName);
                        refreshBlockCombo();
                        updateUI();
                    }
                });
    }

    public void stopTimer() {
        if (updateTimer != null) {
            updateTimer.stop();
        }
    }

    // ================================================================
    //  UI-Aufbau  –  alles in EINER kompakten Zeile
    // ================================================================
    private void buildUI() {
        mainPanel =
                new JPanel(new BorderLayout(0, 2)) {
                    protected void paintComponent(Graphics g) {
                        g.setColor(BG_DARK);
                        g.fillRect(0, 0, getWidth(), getHeight());
                    }
                };
        mainPanel.setOpaque(true);
        mainPanel.setBackground(BG_DARK);
        mainPanel.setBorder(
                new CompoundBorder(new LineBorder(BORDER_COL, 1), new EmptyBorder(3, 5, 3, 5)));

        mainPanel.add(buildTopRow(), BorderLayout.NORTH);
        mainPanel.add(buildStatusRow(), BorderLayout.SOUTH);
        mainPanel.setPreferredSize(new Dimension(300, 50));
    }

    private JPanel buildTopRow() {
        JPanel row = new JPanel(new BorderLayout(2, 0));
        row.setOpaque(false);

        // ?? Linke Gruppe: Transport-Buttons ?????????????????????????
        JPanel leftGroup = new JPanel(new FlowLayout(FlowLayout.LEFT, 1, 0));
        leftGroup.setOpaque(false);

        btnRewind = new DarkButton(LBL_REWIND, COL_REWIND);
        btnPlay = new DarkButton(LBL_PLAY, COL_PLAY);
        btnStop = new DarkButton(LBL_STOP, COL_STOP);
        btnEject = new DarkButton(LBL_EJECT, COL_EJECT);

        Dimension btnDim = new Dimension(28, 22);
        for (DarkButton b : new DarkButton[] {btnRewind, btnPlay, btnStop, btnEject}) {
            b.setPreferredSize(btnDim);
        }

        btnRewind.setToolTipText("Rewind");
        btnPlay.setToolTipText("Play");
        btnStop.setToolTipText("Stop");
        btnEject.setToolTipText("Eject");

        btnRewind.addActionListener(e -> onRewind());
        btnPlay.addActionListener(e -> onPlay());
        btnStop.addActionListener(e -> onStop());
        btnEject.addActionListener(e -> onEject());

        leftGroup.add(btnRewind);
        leftGroup.add(btnPlay);
        leftGroup.add(btnStop);
        leftGroup.add(btnEject);

        // ?? Separator ????????????????????????????????????????????????
        JPanel sep =
                new JPanel() {
                    protected void paintComponent(Graphics g) {
                        g.setColor(BORDER_COL);
                        g.drawLine(0, 0, 0, getHeight());
                    }
                };
        sep.setOpaque(false);
        sep.setPreferredSize(new Dimension(1, 18));
        leftGroup.add(sep);

        // ?? Rechte Gruppe: Combo + Go + Close ???????????????????????
        JPanel rightGroup = new JPanel(new BorderLayout(2, 0));
        rightGroup.setOpaque(false);

        blockCombo = new DarkCombo();

        btnGo = new DarkButton(LBL_GO);
        btnGo.setFont(new Font("SansSerif", Font.PLAIN, 10));
        btnGo.setPreferredSize(new Dimension(28, 22));
        btnGo.setToolTipText("Jump to block");
        btnGo.addActionListener(
                e -> {
                    Object sel = blockCombo.getSelectedItem();
                    if (sel instanceof BlockEntry) {
                        onJumpToBlock(((BlockEntry) sel).index);
                    }
                });

        btnClose = new DarkButton(LBL_CLOSE);
        btnClose.setFont(new Font("SansSerif", Font.PLAIN, 10));
        btnClose.setPreferredSize(new Dimension(32, 22));
        btnClose.setToolTipText("Close");
        btnClose.addActionListener(e -> drive.frame.setVisible(false));

        // Go + Close nebeneinander
        JPanel goClosePanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 1, 0));
        goClosePanel.setOpaque(false);
        goClosePanel.add(btnGo);
        goClosePanel.add(btnClose);

        rightGroup.add(blockCombo, BorderLayout.CENTER);
        rightGroup.add(goClosePanel, BorderLayout.EAST);

        row.add(leftGroup, BorderLayout.WEST);
        row.add(rightGroup, BorderLayout.CENTER);

        return row;
    }

    private JPanel buildStatusRow() {
        JPanel p = new JPanel(new BorderLayout(0, 1));
        p.setOpaque(false);
        p.setBorder(new EmptyBorder(2, 0, 0, 0));

        progressBar =
                new JProgressBar(0, 100) {
                    protected void paintComponent(Graphics g) {
                        g.setColor(getBackground());
                        g.fillRect(0, 0, getWidth(), getHeight());
                        int filled = (int) ((getWidth() - 2) * (double) getValue() / getMaximum());
                        if (filled > 0) {
                            g.setColor(getForeground());
                            g.fillRect(1, 1, filled, getHeight() - 2);
                        }
                    }
                };
        progressBar.setPreferredSize(new Dimension(0, 4));
        progressBar.setBorderPainted(false);
        progressBar.setForeground(FG_GREEN);
        progressBar.setBackground(new Color(28, 28, 28));
        progressBar.setOpaque(true);

        lblStatus = new JLabel("No tape");
        lblStatus.setFont(new Font("Monospaced", Font.PLAIN, 10));
        lblStatus.setForeground(FG_DIM);

        p.add(progressBar, BorderLayout.NORTH);
        p.add(lblStatus, BorderLayout.SOUTH);
        return p;
    }

    // ================================================================
    //  Aktionen
    // ================================================================
    private void onPlay() {
        if (!drive.isTapeLoaded()) {
            loadTapeViaDialog();
            return;
        }
        if (drive.isTapeEnded()) {
            drive.rewind();
        }
        drive.setMotor(!drive.isMotorOn());
        updateUI();
    }

    private void onStop() {
        drive.setMotor(false);
        updateUI();
    }

    private void onRewind() {
        boolean was = drive.isMotorOn();
        drive.setMotor(false);
        drive.rewind();
        refreshBlockCombo();
        if (was) {
            drive.setMotor(true);
        }
        updateUI();
    }

    private void onEject() {
        drive.setMotor(false);
        drive.unload();
        loadedFileName = "";
        blockCombo.removeAllItems();
        refreshBlockCombo();

        updateUI();
    }

    private void onJumpToBlock(int blockIndex) {
        if (!drive.isTapeLoaded()) {
            return;
        }
        boolean was = drive.isMotorOn();
        drive.setMotor(false);
        drive.jumpToBlock(blockIndex);
        // Combo explizit auf den gewählten Block setzen
        ActionListener[] ls = blockCombo.getActionListeners();
        for (ActionListener l : ls) {
            blockCombo.removeActionListener(l);
        }
        blockCombo.setSelectedIndex(blockIndex);
        for (ActionListener l : ls) {
            blockCombo.addActionListener(l);
        }
        if (was) {
            drive.setMotor(true);
        }
        updateUI();
    }

    // ================================================================
    //  Datei-Dialog
    // ================================================================
    private void loadTapeViaDialog() {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Load CDT");
        fc.setFileFilter(
                new javax.swing.filechooser.FileNameExtensionFilter(
                        "CDT Tape (*.cdt)", "cdt", "CDT"));
        if (fc.showOpenDialog(mainPanel) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = fc.getSelectedFile();
        try {
            byte[] bytes = Files.readAllBytes(f.toPath());
            if (drive.load(bytes, f.getAbsolutePath())) {
                notifyTapeLoaded(f.getAbsolutePath());
            } else {
                JOptionPane.showMessageDialog(
                        mainPanel,
                        "Not a valid CDT file:\n" + f.getName(),
                        "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(
                    mainPanel,
                    "Load error:\n" + ex.getMessage(),
                    "Error",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    // ================================================================
    //  Update-Timer
    // ================================================================
    private void startUpdateTimer() {
        updateTimer =
                new Timer(
                        150,
                        new ActionListener() {
                            public void actionPerformed(ActionEvent e) {
                                updateUI();
                            }
                        });
        updateTimer.setCoalesce(true);
        updateTimer.start();
    }

    private void updateUI() {
        boolean loaded = drive.isTapeLoaded();
        boolean playing = drive.isMotorOn();
        boolean ended = drive.isTapeEnded();

        btnRewind.setEnabled(loaded);
        btnStop.setEnabled(loaded && playing);
        btnEject.setEnabled(loaded);
        btnGo.setEnabled(loaded && !playing);
        blockCombo.setEnabled(loaded && !playing);

        if (!loaded) {
            btnPlay.setText(LBL_LOAD);
            btnPlay.setToolTipText("Load CDT");
        } else if (playing) {
            btnPlay.setText(LBL_PAUSE);
            btnPlay.setToolTipText("Pause");
        } else {
            btnPlay.setText(LBL_PLAY);
            btnPlay.setToolTipText("Play");
        }

        if (!loaded) {
            setStatus("No tape", FG_DIM);
            progressBar.setValue(0);
            progressBar.setForeground(FG_DIM);
        } else if (ended) {
            setStatus("END  " + drive.getNumBlocks() + "/" + drive.getNumBlocks(), FG_ORANGE);
            progressBar.setValue(100);
            progressBar.setForeground(FG_ORANGE);
        } else if (playing) {
            setStatus(
                    "PLAY  Blk " + (drive.getCurrentBlock() + 1) + "/" + drive.getNumBlocks(),
                    FG_GREEN);
            progressBar.setForeground(FG_GREEN);
            updateProgress();
        } else {
            setStatus(
                    "STOP  Blk " + (drive.getCurrentBlock() + 1) + "/" + drive.getNumBlocks(),
                    FG_YELLOW);
            progressBar.setForeground(FG_YELLOW);
            updateProgress();
        }

        syncBlockCombo();
    }

    private void setStatus(String text, Color color) {
        lblStatus.setText(text);
        lblStatus.setForeground(color);
    }

    private void updateProgress() {
        int total = drive.getNumBlocks();
        if (total > 0) {
            progressBar.setValue(Math.min((int) (100.0 * drive.getCurrentBlock() / total), 100));
        }
    }

    // ================================================================
    //  Block-Combo Helfer
    // ================================================================
    private void refreshBlockCombo() {
        ActionListener[] ls = blockCombo.getActionListeners();
        for (ActionListener l : ls) {
            blockCombo.removeActionListener(l);
        }
        blockCombo.removeAllItems();
        if (drive.isTapeLoaded()) {
            for (int i = 0; i < drive.getNumBlocks(); i++) {
                blockCombo.addItem(new BlockEntry(i, drive.getBlockDescription(i)));
            }
        }
        for (ActionListener l : ls) {
            blockCombo.addActionListener(l);
        }
    }

    private void syncBlockCombo() {
        if (!drive.isTapeLoaded()) {
            return;
        }
        if (!drive.isMotorOn()) {
            return; // ? nur während Wiedergabe synchronisieren
        }
        int cur = drive.getCurrentBlock();
        if (cur < 0 || cur >= blockCombo.getItemCount()) {
            return;
        }
        ActionListener[] ls = blockCombo.getActionListeners();
        for (ActionListener l : ls) {
            blockCombo.removeActionListener(l);
        }
        blockCombo.setSelectedIndex(cur);
        for (ActionListener l : ls) {
            blockCombo.addActionListener(l);
        }
    }

    // ================================================================
    //  Hilfsmethoden
    // ================================================================
    private static String shortName(String path) {
        if (path == null || path.isEmpty()) {
            return "(empty)";
        }
        int i = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return i >= 0 ? path.substring(i + 1) : path;
    }

    private static class BlockEntry {

        final int index;
        final String description;

        BlockEntry(int index, String description) {
            this.index = index;
            this.description = description;
        }

        public String toString() {
            return String.format("%3d: %s", index + 1, description);
        }
    }
}
