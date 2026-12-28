/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Save State Manager for the Amiga 1200 Emulator.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import javax.swing.*;
import javax.swing.Timer;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.*;
import java.io.*;
import java.util.List;
import java.text.*;
import java.util.*;

/**
 * Save State Manager for the Amiga 1200 Emulator. Manages up to 20 save states with thumbnails and
 * floppy disk info.
 */
public class SaveStateManager {

    public static final int MAX_SLOTS = 100;
    // Keep experimental AMIGA machine states separate from the stable Amiga
    // profile. Their reflection keys include package names and therefore are
    // not safely interchangeable without explicit migration.
    /** Historical default retained for callers of the old SlotInfo constructor. */
    @Deprecated
    public static final String STATE_DIR = jemu.util.RomFiles.systemDirectory("a1200") + "/state/";

    static String stateDirectory(AmigaMachine amiga) {
        switch (amiga.getAmigaModel()) {
            case A1200_030:
                return jemu.util.RomFiles.systemDirectory("a1200_030") + "/state/";
            case A1200_040:
                return jemu.util.RomFiles.systemDirectory("a1200_040") + "/state/";
            case A1200:
                return jemu.util.RomFiles.systemDirectory("a1200") + "/state/";
            case A600:
                return jemu.util.RomFiles.systemDirectory("a600") + "/state/";
            default:
                return jemu.util.RomFiles.systemDirectory("a500") + "/state/";
        }
    }

    static String statePath(AmigaMachine amiga, int slot) {
        checkSlot(slot);
        return stateDirectory(amiga) + "slot_" + slot + STATE_EXT;
    }

    private static void checkSlot(int slot) {
        if (slot < 0 || slot >= MAX_SLOTS)
            throw new IllegalArgumentException("Invalid Amiga state slot: " + slot);
    }

    private static boolean compatible(AmigaMachine amiga, File file) {
        try {
            AmigaModel model = AmigaSaveState.peekSavedModel(file.getPath());
            return model == null
                    || (model.hasAga() == amiga.getAmigaModel().hasAga()
                            && model.getCpuModel() == amiga.getAmigaModel().getCpuModel());
        } catch (IOException e) {
            return false;
        }
    }

    public static final String STATE_EXT = ".a5s";
    public static final String THUMB_EXT = ".png";
    public static final String META_EXT = ".meta";

    // Thumbnail size = 1/4 of display size
    private static final int THUMB_W = Denise.OUT_WIDTH / 4;
    private static final int THUMB_H = Denise.OUT_HEIGHT / 4;

    // ---------------------------------------------------------------
    //  Slot metadata
    // ---------------------------------------------------------------
    public static class SlotInfo {
        public final int slot;
        private final String directory;
        public boolean occupied;
        public String dateTime;
        public BufferedImage thumbnail;
        /** ADF path per drive; empty string = no disk. Length = number of drives. */
        public String[] floppyPaths = new String[0];

        SlotInfo(int slot) {
            this(STATE_DIR, slot);
        }

        SlotInfo(AmigaMachine amiga, int slot) {
            this(stateDirectory(amiga), slot);
        }

        private SlotInfo(String directory, int slot) {
            checkSlot(slot);
            this.directory = directory;
            this.slot = slot;
            this.occupied = false;
            this.dateTime = "";
        }

        public String getStatePath() {
            return directory + "slot_" + slot + STATE_EXT;
        }

        public String getThumbPath() {
            return directory + "slot_" + slot + THUMB_EXT;
        }

        public String getMetaPath() {
            return directory + "slot_" + slot + META_EXT;
        }

        /** Returns a short display name for drive i, or "" if no disk. */
        public String getDiskDisplayName(int driveIndex) {
            if (driveIndex >= floppyPaths.length) return "";
            String p = floppyPaths[driveIndex];
            if (p == null || p.isEmpty()) return "";
            // Strip path, keep filename without extension
            String name = new File(p).getName();
            if (name.toLowerCase().endsWith(".adf")) name = name.substring(0, name.length() - 4);
            if (name.length() > 22) name = name.substring(0, 19) + "...";
            return name;
        }
    }

    // ---------------------------------------------------------------
    //  Static helpers
    // ---------------------------------------------------------------

    /** Returns the index of the most recently saved slot, or -1. */
    public static int getLastSavedSlot(AmigaMachine amiga) {
        long latest = Long.MIN_VALUE;
        int idx = -1;
        for (int i = 0; i < MAX_SLOTS; i++) {
            File f = new File(stateDirectory(amiga) + "slot_" + i + STATE_EXT);
            if (f.exists() && f.lastModified() > latest && compatible(amiga, f)) {
                latest = f.lastModified();
                idx = i;
            }
        }
        return idx;
    }

    /** Returns the next slot to write into. */
    public static int getNextSaveSlot(AmigaMachine amiga) {
        int last = getLastSavedSlot(amiga);
        for (int i = 1; i <= MAX_SLOTS; i++) {
            int s = (last + i) % MAX_SLOTS;
            if (!new File(stateDirectory(amiga) + "slot_" + s + STATE_EXT).exists()) return s;
        }
        for (int i = 1; i <= MAX_SLOTS; i++) {
            int s = (last + i) % MAX_SLOTS;
            if (compatible(amiga, new File(statePath(amiga, s)))) return s;
        }
        throw new IllegalStateException("No compatible Amiga save-state slot available");
    }

    /** Loads all SlotInfo objects from disk. */
    public static SlotInfo[] loadAllSlotInfos(AmigaMachine amiga) {
        SlotInfo[] infos = new SlotInfo[MAX_SLOTS];
        for (int i = 0; i < MAX_SLOTS; i++) infos[i] = loadSlotInfo(amiga, i);
        return infos;
    }

    /** Loads a single SlotInfo from disk. */
    public static SlotInfo loadSlotInfo(AmigaMachine amiga, int slot) {
        SlotInfo info = new SlotInfo(amiga, slot);
        File stateFile = new File(info.getStatePath());
        if (!stateFile.exists()) return info;

        info.occupied = true;

        // Read meta file
        File metaFile = new File(info.getMetaPath());
        if (metaFile.exists()) {
            try (BufferedReader br = new BufferedReader(new FileReader(metaFile))) {
                // Line 1: date/time
                String line = br.readLine();
                if (line != null) info.dateTime = line;

                // Lines 2+: DF0=<path>, DF1=<path>, ...
                List<String> paths = new ArrayList<String>();
                String pathLine;
                while ((pathLine = br.readLine()) != null) {
                    if (pathLine.contains("=")) {
                        paths.add(pathLine.substring(pathLine.indexOf('=') + 1).trim());
                    }
                }
                info.floppyPaths = paths.toArray(new String[0]);
            } catch (IOException ignored) {
            }
        } else {
            info.dateTime =
                    new SimpleDateFormat("dd.MM.yyyy HH:mm:ss")
                            .format(new Date(stateFile.lastModified()));
        }

        // Load thumbnail
        File thumbFile = new File(info.getThumbPath());
        if (thumbFile.exists()) {
            try {
                info.thumbnail = javax.imageio.ImageIO.read(thumbFile);
            } catch (IOException ignored) {
            }
        }

        return info;
    }

    /**
     * Saves meta file (timestamp + floppy paths) and thumbnail for a slot.
     *
     * @param slot Slot index
     * @param screenImage Current display frame (may be null)
     * @param floppyPaths ADF paths per drive (may be null)
     */
    public static void saveSlotMeta(
            AmigaMachine amiga, int slot, BufferedImage screenImage, String[] floppyPaths) {
        File dir = new File(stateDirectory(amiga));
        if (!dir.exists()) dir.mkdirs();

        // Write meta
        File metaFile = new File(stateDirectory(amiga) + "slot_" + slot + META_EXT);
        try (PrintWriter pw = new PrintWriter(new FileWriter(metaFile))) {
            pw.println(new SimpleDateFormat("dd.MM.yyyy HH:mm:ss").format(new Date()));
            if (floppyPaths != null) {
                for (int i = 0; i < floppyPaths.length; i++) {
                    String p = floppyPaths[i] == null ? "" : floppyPaths[i];
                    pw.println("DF" + i + "=" + p);
                }
            }
        } catch (IOException ignored) {
        }

        // Write thumbnail
        if (screenImage != null) {
            BufferedImage thumb = createThumbnail(screenImage);
            try {
                javax.imageio.ImageIO.write(
                        thumb, "PNG", new File(stateDirectory(amiga) + "slot_" + slot + THUMB_EXT));
            } catch (IOException ignored) {
            }
        }
    }

    static BufferedImage createThumbnail(BufferedImage displayImage) {
        if (displayImage == null) {
            return null;
        }
        BufferedImage thumb = new BufferedImage(THUMB_W, THUMB_H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2 = thumb.createGraphics();
        try {
            g2.setComposite(AlphaComposite.Src);
            g2.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g2.drawImage(displayImage, 0, 0, THUMB_W, THUMB_H, null);
        } finally {
            g2.dispose();
        }
        return thumb;
    }

    /** Deletes all files belonging to a slot. */
    public static void deleteSlot(AmigaMachine amiga, int slot) {
        SlotInfo info = new SlotInfo(amiga, slot);
        new File(info.getStatePath()).delete();
        new File(info.getThumbPath()).delete();
        new File(info.getMetaPath()).delete();
    }

    // ---------------------------------------------------------------
    //  Open dialog
    // ---------------------------------------------------------------
    private static SaveStateManagerFrame openFrame;

    public static void showDialog(Window parent, AmigaMachine amiga, SlotCallback onLoad) {
        if (openFrame != null && openFrame.isDisplayable() && openFrame.amiga == amiga) {
            openFrame.toFront();
            openFrame.requestFocus();
            return;
        }
        if (openFrame != null) openFrame.dispose();
        openFrame = new SaveStateManagerFrame(parent, amiga, onLoad);
        openFrame.setVisible(true);
    }

    public interface SlotCallback {
        void onSlot(int slot);
    }

    // ===================================================================
    //  Window
    // ===================================================================
    private static class SaveStateManagerFrame extends JFrame {

        private final AmigaMachine amiga;
        private final SlotCallback onLoad;
        private SlotInfo[] slotInfos;
        private SlotPanel[] slotPanels;

        // Colours & fonts
        private static final Color BG_DARK = new Color(28, 28, 36);
        private static final Color BG_CARD = new Color(40, 42, 54);
        private static final Color BG_CARD_HL = new Color(55, 58, 75);
        private static final Color BG_EMPTY = new Color(33, 35, 45);
        private static final Color ACCENT = new Color(100, 160, 255);
        private static final Color ACCENT2 = new Color(80, 200, 140);
        private static final Color TEXT_MAIN = new Color(230, 230, 240);
        private static final Color TEXT_DIM = new Color(140, 145, 165);
        private static final Color BORDER_COL = new Color(60, 65, 85);
        private static final Color DELETE_COL = new Color(200, 80, 80);
        private static final Color DISK_COL = new Color(200, 190, 120);
        private static final Font FONT_TITLE = new Font("SansSerif", Font.BOLD, 13);
        private static final Font FONT_BODY = new Font("SansSerif", Font.PLAIN, 11);
        private static final Font FONT_SMALL = new Font("SansSerif", Font.PLAIN, 10);
        private static final Font FONT_TINY = new Font("SansSerif", Font.PLAIN, 9);
        private static final Font FONT_BIG = new Font("SansSerif", Font.BOLD, 18);

        SaveStateManagerFrame(Window parent, AmigaMachine amiga, SlotCallback onLoad) {
            super("Save State Manager - " + amiga.getAmigaModel());
            this.amiga = amiga;
            this.onLoad = onLoad;
            setBackground(BG_DARK);
            buildUI();
            setSize(940, 680);
            setMinimumSize(new Dimension(700, 500));
            setLocationRelativeTo(parent);
            setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        }

        private void buildUI() {
            slotInfos = SaveStateManager.loadAllSlotInfos(amiga);

            JPanel root = new JPanel(new BorderLayout());
            root.setBackground(BG_DARK);
            setContentPane(root);

            root.add(buildHeader(), BorderLayout.NORTH);
            root.add(buildSlotGrid(), BorderLayout.CENTER);
            root.add(buildFooter(), BorderLayout.SOUTH);
        }

        // ── Header ────────────────────────────────────────────────────
        private JPanel buildHeader() {
            JPanel h = new JPanel(new BorderLayout());
            h.setBackground(new Color(20, 22, 30));
            h.setBorder(
                    BorderFactory.createCompoundBorder(
                            BorderFactory.createMatteBorder(0, 0, 2, 0, ACCENT),
                            BorderFactory.createEmptyBorder(12, 18, 12, 18)));

            JLabel title =
                    new JLabel("\uD83D\uDCBE  Save State Manager - " + amiga.getAmigaModel());
            title.setFont(new Font("SansSerif", Font.BOLD, 17));
            title.setForeground(TEXT_MAIN);
            h.add(title, BorderLayout.WEST);

            JLabel hint = new JLabel("Left-click to load  \u00B7  Right-click for options");
            hint.setFont(FONT_SMALL);
            hint.setForeground(TEXT_DIM);
            h.add(hint, BorderLayout.EAST);
            return h;
        }

        // ── Slot grid ─────────────────────────────────────────────────
        private JScrollPane buildSlotGrid() {
            final int COLS = 4;
            int rows = (MAX_SLOTS + COLS - 1) / COLS;

            JPanel grid = new JPanel(new GridLayout(rows, COLS, 10, 10));
            grid.setBackground(BG_DARK);
            grid.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));

            slotPanels = new SlotPanel[MAX_SLOTS];
            for (int i = 0; i < MAX_SLOTS; i++) {
                slotPanels[i] = new SlotPanel(i, slotInfos[i]);
                grid.add(slotPanels[i]);
            }

            JScrollPane scroll =
                    new JScrollPane(
                            grid,
                            JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                            JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
            scroll.setBorder(BorderFactory.createEmptyBorder());
            scroll.getViewport().setBackground(BG_DARK);
            scroll.getVerticalScrollBar().setUnitIncrement(20);
            styleScrollBar(scroll.getVerticalScrollBar());
            return scroll;
        }

        // ── Footer ────────────────────────────────────────────────────
        private JPanel buildFooter() {
            JPanel f = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 10));
            f.setBackground(new Color(20, 22, 30));
            f.setBorder(BorderFactory.createMatteBorder(2, 0, 0, 0, BORDER_COL));
            JButton btnRipModules = styledButton("Scan for Modules", ACCENT);
            btnRipModules.setPreferredSize(new Dimension(150, 30));
            btnRipModules.addActionListener(e -> scanForModules(btnRipModules));
            JButton btnClose = styledButton("Close", TEXT_DIM);
            btnClose.addActionListener(e -> dispose());
            f.add(btnRipModules);
            f.add(btnClose);
            return f;
        }

        private void scanForModules(JButton button) {
            button.setEnabled(false);
            button.setText("Scanning...");
            new SwingWorker<ModuleRipper.Result, Void>() {
                @Override
                protected ModuleRipper.Result doInBackground() throws Exception {
                    return ModuleRipper.scan(amiga);
                }

                @Override
                protected void done() {
                    button.setEnabled(true);
                    button.setText("Scan for Modules");
                    try {
                        ModuleRipper.Result result = get();
                        if (result.files.isEmpty()) {
                            JOptionPane.showMessageDialog(
                                    SaveStateManagerFrame.this,
                                    "No conventional ProTracker modules found in the current "
                                            + "Chip, Slow or Fast RAM.\n\n"
                                            + "Scanned "
                                            + formatMemorySize(result.scannedBytes)
                                            + ".",
                                    "Module Ripper",
                                    JOptionPane.INFORMATION_MESSAGE);
                        } else {
                            StringBuilder names = new StringBuilder();
                            for (File file : result.files) {
                                names.append("• ").append(file.getName()).append('\n');
                            }
                            JOptionPane.showMessageDialog(
                                    SaveStateManagerFrame.this,
                                    result.files.size()
                                            + " module(s) saved to:\n"
                                            + new File(ModuleRipper.OUTPUT_DIR).getAbsolutePath()
                                            + "\n\n"
                                            + names,
                                    "Module Ripper",
                                    JOptionPane.INFORMATION_MESSAGE);
                        }
                    } catch (Exception ex) {
                        Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                        JOptionPane.showMessageDialog(
                                SaveStateManagerFrame.this,
                                "Module scan failed:\n" + cause.getMessage(),
                                "Module Ripper",
                                JOptionPane.ERROR_MESSAGE);
                    }
                }
            }.execute();
        }

        private static String formatMemorySize(int bytes) {
            if (bytes >= 1024 * 1024) {
                return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
            }
            return (bytes / 1024) + " KB";
        }

        // ── Refresh ───────────────────────────────────────────────────
        void refreshSlot(int slot) {
            slotInfos[slot] = SaveStateManager.loadSlotInfo(amiga, slot);
            slotPanels[slot].update(slotInfos[slot]);
        }

        // ── Toast ─────────────────────────────────────────────────────
        private void showToast(String message) {
            JWindow toast = new JWindow(this);
            JLabel lbl = new JLabel("  " + message + "  ");
            lbl.setFont(FONT_TITLE);
            lbl.setForeground(Color.WHITE);
            lbl.setOpaque(true);
            lbl.setBackground(new Color(40, 160, 100, 230));
            lbl.setBorder(BorderFactory.createEmptyBorder(8, 14, 8, 14));
            toast.add(lbl);
            toast.pack();
            Point loc = getLocationOnScreen();
            toast.setLocation(
                    loc.x + (getWidth() - toast.getWidth()) / 2,
                    loc.y + getHeight() - toast.getHeight() - 40);
            toast.setVisible(true);
            Timer t = new Timer(2000, e -> toast.dispose());
            t.setRepeats(false);
            t.start();
        }

        // ── Save into slot ────────────────────────────────────────────
        private void doSave(int targetSlot) {
            try {
                amiga.saveSlotState(targetSlot);

                refreshSlot(targetSlot);
                showToast("Slot " + targetSlot + " saved \u2713");
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(
                        this,
                        "Error saving state:\n" + ex.getMessage(),
                        "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
        }

        // ── Style helpers ─────────────────────────────────────────────
        private JButton styledButton(String text, Color fg) {
            JButton btn =
                    new JButton(text) {
                        @Override
                        protected void paintComponent(Graphics g) {
                            Graphics2D g2 = (Graphics2D) g.create();
                            g2.setRenderingHint(
                                    RenderingHints.KEY_ANTIALIASING,
                                    RenderingHints.VALUE_ANTIALIAS_ON);
                            Color base =
                                    getModel().isPressed()
                                            ? BG_DARK
                                            : getModel().isRollover() ? BG_CARD_HL : BG_CARD;
                            g2.setColor(base);
                            g2.fillRoundRect(0, 0, getWidth(), getHeight(), 8, 8);
                            g2.setColor(BORDER_COL);
                            g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 8, 8);
                            g2.dispose();
                            super.paintComponent(g);
                        }
                    };
            btn.setForeground(fg);
            btn.setFont(FONT_BODY);
            btn.setFocusPainted(false);
            btn.setContentAreaFilled(false);
            btn.setBorderPainted(false);
            btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            btn.setPreferredSize(new Dimension(120, 30));
            return btn;
        }

        private JMenuItem menuItem(String text, Color fg) {
            JMenuItem mi = new JMenuItem(text);
            mi.setFont(FONT_BODY);
            mi.setForeground(fg);
            mi.setBackground(BG_CARD);
            mi.setBorderPainted(false);
            return mi;
        }

        private void styleScrollBar(JScrollBar bar) {
            bar.setBackground(BG_DARK);
            bar.setUI(
                    new javax.swing.plaf.basic.BasicScrollBarUI() {
                        @Override
                        protected void configureScrollBarColors() {
                            thumbColor = BORDER_COL;
                            trackColor = BG_DARK;
                        }

                        @Override
                        protected JButton createDecreaseButton(int o) {
                            return zeroButton();
                        }

                        @Override
                        protected JButton createIncreaseButton(int o) {
                            return zeroButton();
                        }

                        private JButton zeroButton() {
                            JButton b = new JButton();
                            b.setPreferredSize(new Dimension(0, 0));
                            return b;
                        }
                    });
        }

        // ==============================================================
        //  Slot card
        // ==============================================================
        private class SlotPanel extends JPanel {

            private SlotInfo info;
            private boolean hovered = false;

            private final JLabel lblSlot;
            private final JLabel lblDate;
            private final JLabel thumbLabel;
            private final JLabel emptyLabel;
            private final JPanel infoPanel;
            private final JPanel diskPanel;
            private final JLabel[] diskLabels;

            SlotPanel(int slot, SlotInfo info) {
                this.info = info;
                setLayout(new BorderLayout(0, 0));
                setBackground(BG_CARD);
                setBorder(BorderFactory.createLineBorder(BORDER_COL, 1));
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                setPreferredSize(new Dimension(210, 200));

                // Thumbnail
                thumbLabel = new JLabel();
                thumbLabel.setHorizontalAlignment(SwingConstants.CENTER);
                thumbLabel.setVerticalAlignment(SwingConstants.CENTER);
                thumbLabel.setPreferredSize(new Dimension(THUMB_W, THUMB_H));
                thumbLabel.setBackground(new Color(15, 15, 22));
                thumbLabel.setOpaque(true);

                emptyLabel = new JLabel("Empty", SwingConstants.CENTER);
                emptyLabel.setFont(FONT_BIG);
                emptyLabel.setForeground(new Color(60, 65, 85));
                emptyLabel.setBackground(BG_EMPTY);
                emptyLabel.setOpaque(true);
                emptyLabel.setPreferredSize(new Dimension(THUMB_W, THUMB_H));

                // Info strip (slot label + date)
                JPanel topInfo = new JPanel(new BorderLayout(2, 0));
                topInfo.setBackground(BG_CARD);
                topInfo.setBorder(BorderFactory.createEmptyBorder(4, 7, 2, 7));

                lblSlot = new JLabel("Slot " + slot);
                lblSlot.setFont(FONT_TITLE);
                lblSlot.setForeground(ACCENT);

                lblDate = new JLabel("\u2014");
                lblDate.setFont(FONT_SMALL);
                lblDate.setForeground(TEXT_DIM);
                lblDate.setHorizontalAlignment(SwingConstants.RIGHT);

                topInfo.add(lblSlot, BorderLayout.WEST);
                topInfo.add(lblDate, BorderLayout.EAST);

                // Disk labels (DF0–DF3)
                diskPanel = new JPanel(new GridLayout(0, 1, 0, 0));
                diskPanel.setBackground(BG_CARD);
                diskPanel.setBorder(BorderFactory.createEmptyBorder(0, 7, 4, 7));

                diskLabels = new JLabel[4];
                for (int i = 0; i < 4; i++) {
                    diskLabels[i] = new JLabel("");
                    diskLabels[i].setFont(FONT_TINY);
                    diskLabels[i].setForeground(DISK_COL);
                    diskPanel.add(diskLabels[i]);
                }

                infoPanel = new JPanel(new BorderLayout(0, 0));
                infoPanel.setBackground(BG_CARD);
                infoPanel.add(topInfo, BorderLayout.NORTH);
                infoPanel.add(diskPanel, BorderLayout.CENTER);

                add(infoPanel, BorderLayout.SOUTH);

                update(info);
                wireEvents();
            }

            void update(SlotInfo newInfo) {
                this.info = newInfo;

                // Thumbnail
                remove(thumbLabel);
                remove(emptyLabel);
                if (newInfo.occupied && newInfo.thumbnail != null) {
                    thumbLabel.setIcon(
                            new ImageIcon(
                                    newInfo.thumbnail.getScaledInstance(
                                            THUMB_W, THUMB_H, Image.SCALE_SMOOTH)));
                    thumbLabel.setText("");
                    add(thumbLabel, BorderLayout.CENTER);
                } else if (newInfo.occupied) {
                    thumbLabel.setIcon(null);
                    thumbLabel.setText("No image");
                    thumbLabel.setForeground(TEXT_DIM);
                    add(thumbLabel, BorderLayout.CENTER);
                } else {
                    add(emptyLabel, BorderLayout.CENTER);
                }

                // Date
                lblDate.setText(newInfo.occupied ? newInfo.dateTime : "");
                lblDate.setForeground(TEXT_DIM);

                // Disk labels
                for (int i = 0; i < diskLabels.length; i++) {
                    String name = newInfo.getDiskDisplayName(i);
                    if (!name.isEmpty()) {
                        diskLabels[i].setText("\uD83D\uDCBF DF" + i + ": " + name);
                        diskLabels[i].setVisible(true);
                    } else {
                        diskLabels[i].setText("");
                        diskLabels[i].setVisible(newInfo.occupied);
                        if (newInfo.occupied) {
                            diskLabels[i].setText("  DF" + i + ": —");
                            diskLabels[i].setForeground(new Color(80, 85, 100));
                        }
                    }
                }
                // Hide all disk labels if slot is empty
                if (!newInfo.occupied) {
                    for (JLabel lbl : diskLabels) lbl.setVisible(false);
                }

                repaint();
                revalidate();
            }

            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(
                        RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(hovered ? BG_CARD_HL : (info.occupied ? BG_CARD : BG_EMPTY));
                g2.fillRect(0, 0, getWidth(), getHeight());
                g2.dispose();
                super.paintComponent(g);
            }

            private void wireEvents() {
                addMouseListener(
                        new MouseAdapter() {
                            @Override
                            public void mouseEntered(MouseEvent e) {
                                hovered = true;
                                setBorder(BorderFactory.createLineBorder(ACCENT, 2));
                                repaint();
                            }

                            @Override
                            public void mouseExited(MouseEvent e) {
                                hovered = false;
                                setBorder(BorderFactory.createLineBorder(BORDER_COL, 1));
                                repaint();
                            }

                            @Override
                            public void mouseClicked(MouseEvent e) {
                                if (SwingUtilities.isRightMouseButton(e)) showContextMenu(e);
                                else if (SwingUtilities.isLeftMouseButton(e)) handleLeftClick();
                            }
                        });
            }

            private void handleLeftClick() {
                if (info.occupied) {
                    // Build disk summary for confirm dialog
                    StringBuilder sb = new StringBuilder();
                    sb.append("Load slot ")
                            .append(info.slot)
                            .append("?\n(")
                            .append(info.dateTime)
                            .append(")");
                    for (int i = 0; i < info.floppyPaths.length; i++) {
                        String name = info.getDiskDisplayName(i);
                        if (!name.isEmpty()) sb.append("\nDF").append(i).append(": ").append(name);
                    }
                    int choice =
                            JOptionPane.showConfirmDialog(
                                    SaveStateManagerFrame.this,
                                    sb.toString(),
                                    "Load State",
                                    JOptionPane.OK_CANCEL_OPTION,
                                    JOptionPane.QUESTION_MESSAGE);
                    if (choice == JOptionPane.OK_OPTION) {
                        dispose();
                        if (onLoad != null) onLoad.onSlot(info.slot);
                    }
                } else {
                    int choice =
                            JOptionPane.showConfirmDialog(
                                    SaveStateManagerFrame.this,
                                    "Slot " + info.slot + " is empty.\nSave here?",
                                    "Save State",
                                    JOptionPane.OK_CANCEL_OPTION,
                                    JOptionPane.QUESTION_MESSAGE);
                    if (choice == JOptionPane.OK_OPTION) doSave(info.slot);
                }
            }

            private void showContextMenu(MouseEvent e) {
                JPopupMenu menu = new JPopupMenu();
                menu.setBackground(BG_CARD);
                menu.setBorder(BorderFactory.createLineBorder(BORDER_COL, 1));

                if (info.occupied) {
                    JMenuItem miLoad = menuItem("\u25BA  Load", ACCENT2);
                    miLoad.addActionListener(
                            ev -> {
                                dispose();
                                if (onLoad != null) onLoad.onSlot(info.slot);
                            });
                    menu.add(miLoad);

                    JMenuItem miSave = menuItem("\uD83D\uDCBE  Overwrite", ACCENT);
                    miSave.addActionListener(
                            ev -> {
                                int c =
                                        JOptionPane.showConfirmDialog(
                                                SaveStateManagerFrame.this,
                                                "Overwrite slot " + info.slot + "?",
                                                "Confirm",
                                                JOptionPane.OK_CANCEL_OPTION);
                                if (c == JOptionPane.OK_OPTION) doSave(info.slot);
                            });
                    menu.add(miSave);

                    menu.addSeparator();

                    JMenuItem miDel = menuItem("\uD83D\uDDD1  Delete", DELETE_COL);
                    miDel.addActionListener(
                            ev -> {
                                int c =
                                        JOptionPane.showConfirmDialog(
                                                SaveStateManagerFrame.this,
                                                "Delete slot " + info.slot + "?",
                                                "Confirm",
                                                JOptionPane.OK_CANCEL_OPTION);
                                if (c == JOptionPane.OK_OPTION) {
                                    SaveStateManager.deleteSlot(amiga, info.slot);
                                    refreshSlot(info.slot);
                                }
                            });
                    menu.add(miDel);
                } else {
                    JMenuItem miSave = menuItem("\uD83D\uDCBE  Save here", ACCENT);
                    miSave.addActionListener(ev -> doSave(info.slot));
                    menu.add(miSave);
                }
                menu.show(this, e.getX(), e.getY());
            }
        }
    }
}
