/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      DSK manager for the Enterprise: keeps a working set of files that can be written
 *               to a 720 KiB FAT12/EXDOS .dsk (via EnterpriseVirtualDisk).
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.enterprise;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.AbstractTableModel;

/**
 * DSK manager for the Enterprise: keeps a working set of files that can be written to a 720 KiB
 * FAT12/EXDOS .dsk (via {@link EnterpriseVirtualDisk}). Files can be imported from cassette
 * recordings (WAV, {@link TapeToDisc}), ZIP/RAR archives (nested .dsk/.img entries are unpacked),
 * single host files and existing disk images, and exported as .dsk, loose files or ZIP. Opened with
 * Ctrl+F11 from a running Enterprise; also runnable standalone.
 */
public final class TapeToDiscGui {

    private static TapeToDiscGui instance;

    /** Opens the manager window, or brings it to the front if already open. */
    public static void show(final Enterprise machine) {
        if (SwingUtilities.isEventDispatchThread()) {
            showNow(machine);
        } else {
            SwingUtilities.invokeLater(() -> showNow(machine));
        }
    }

    private static synchronized void showNow(Enterprise machine) {
        if (instance == null) {
            instance = new TapeToDiscGui(machine);
        }
        instance.frame.toFront();
        instance.frame.requestFocus();
    }

    public static void main(String[] args) {
        show(null);
    }

    /* ------------------------------------------------------------------ */

    private static final class Row {
        final String name;
        final byte[] data;
        final String source;

        Row(String name, byte[] data, String source) {
            this.name = name;
            this.data = data;
            this.source = source;
        }
    }

    private final Enterprise machine; /* null if standalone */
    private final JFrame frame;
    private final JButton addFilesBtn = new JButton("Add files ...");
    private final JButton addArchiveBtn = new JButton("Add archive ...");
    private final JButton openDskBtn = new JButton("Open .dsk ...");
    private final JButton fromTapeBtn = new JButton("From tape ...");
    private final JButton removeBtn = new JButton("Remove");
    private final JButton dskBtn = new JButton("Write .dsk ...");
    private final JButton extractBtn = new JButton("Extract files ...");
    private final JButton zipBtn = new JButton("Export ZIP ...");
    private final JButton mountBtn = new JButton("Insert into drive A");
    private final JProgressBar busy = new JProgressBar();
    private final JLabel status = new JLabel(" ");
    private final TableModel model = new TableModel();
    private final List<Row> rows = new ArrayList<>();
    private JTable table;
    private String lastAction = "";

    private TapeToDiscGui(Enterprise machine) {
        this.machine = machine;
        frame = new JFrame("Enterprise DSK Manager");

        addFilesBtn.addActionListener(e -> addFiles());
        addArchiveBtn.addActionListener(e -> addArchive());
        openDskBtn.addActionListener(e -> openDsk());
        fromTapeBtn.addActionListener(e -> fromTape());
        removeBtn.addActionListener(e -> removeSelected());
        dskBtn.addActionListener(e -> writeDsk());
        extractBtn.addActionListener(e -> extract());
        zipBtn.addActionListener(e -> exportZip());
        mountBtn.addActionListener(e -> mount());
        if (machine == null) {
            mountBtn.setVisible(false);
        }
        busy.setPreferredSize(new Dimension(110, 18));

        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        top.add(addFilesBtn);
        top.add(addArchiveBtn);
        top.add(openDskBtn);
        top.add(fromTapeBtn);

        table = new JTable(model);
        table.getColumnModel().getColumn(0).setPreferredWidth(280);
        table.getColumnModel().getColumn(1).setPreferredWidth(90);
        table.getColumnModel().getColumn(2).setPreferredWidth(120);

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.LEFT));
        btns.add(removeBtn);
        btns.add(dskBtn);
        btns.add(extractBtn);
        btns.add(zipBtn);
        btns.add(mountBtn);
        btns.add(busy);

        JPanel south = new JPanel(new BorderLayout());
        south.add(btns, BorderLayout.CENTER);
        south.add(status, BorderLayout.SOUTH);

        frame.getContentPane().setLayout(new BorderLayout());
        frame.getContentPane().add(top, BorderLayout.NORTH);
        frame.getContentPane().add(new JScrollPane(table), BorderLayout.CENTER);
        frame.getContentPane().add(south, BorderLayout.SOUTH);

        frame.setSize(720, 440);
        frame.setLocationRelativeTo(null);
        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        frame.addWindowListener(
                new WindowAdapter() {
                    @Override
                    public void windowClosed(WindowEvent e) {
                        synchronized (TapeToDiscGui.class) {
                            if (instance == TapeToDiscGui.this) {
                                instance = null;
                            }
                        }
                    }
                });
        frame.setVisible(true);
        updateStatus();
    }

    /* ----------------------------- import ----------------------------- */

    private void addFiles() {
        JFileChooser fc = new JFileChooser();
        fc.setMultiSelectionEnabled(true);
        if (fc.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            for (File f : fc.getSelectedFiles()) {
                addRow(f.getName(), Files.readAllBytes(f.toPath()), "file");
            }
        } catch (Exception ex) {
            setStatus("Read error: " + rootMessage(ex));
        }
        updateStatus();
    }

    private void addArchive() {
        JFileChooser fc = new JFileChooser();
        fc.setFileFilter(new FileNameExtensionFilter("ZIP / RAR archives", "zip", "rar"));
        if (fc.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        final File f = fc.getSelectedFile();
        busy.setIndeterminate(true);
        new SwingWorker<List<Row>, Void>() {
            @Override
            protected List<Row> doInBackground() throws Exception {
                String lower = f.getName().toLowerCase(Locale.ROOT);
                List<EnterpriseVirtualDisk.HostFile> files =
                        lower.endsWith(".rar")
                                ? EnterpriseVirtualDisk.filesFromRar(f.toPath())
                                : EnterpriseVirtualDisk.filesFromZip(f.toPath());
                String src = lower.endsWith(".rar") ? "rar" : "zip";
                List<Row> result = new ArrayList<>();
                for (EnterpriseVirtualDisk.HostFile hf : files) {
                    String lowerName = hf.name().toLowerCase(Locale.ROOT);
                    String s =
                            lowerName.endsWith(".dsk") || lowerName.endsWith(".img") ? "dsk" : src;
                    result.add(new Row(hf.name(), hf.data(), s));
                }
                return result;
            }

            @Override
            protected void done() {
                busy.setIndeterminate(false);
                try {
                    rows.addAll(get());
                    setStatus("Added " + f.getName() + ".");
                } catch (Exception ex) {
                    setStatus("Archive error: " + rootMessage(ex));
                }
                model.fireTableDataChanged();
                updateStatus();
            }
        }.execute();
    }

    private void openDsk() {
        JFileChooser fc = new JFileChooser();
        fc.setFileFilter(new FileNameExtensionFilter("Disk images", "dsk", "img"));
        if (fc.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            List<EnterpriseVirtualDisk.HostFile> files =
                    EnterpriseVirtualDisk.read(Files.readAllBytes(fc.getSelectedFile().toPath()));
            rows.clear();
            for (EnterpriseVirtualDisk.HostFile hf : files) {
                addRow(hf.name(), hf.data(), "dsk");
            }
            setStatus("Opened " + fc.getSelectedFile().getName() + ".");
        } catch (Exception ex) {
            setStatus("Open error: " + rootMessage(ex));
        }
        updateStatus();
    }

    private void fromTape() {
        JFileChooser fc = new JFileChooser();
        fc.setFileFilter(new FileNameExtensionFilter("WAV recordings", "wav"));
        if (fc.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        final File f = fc.getSelectedFile();
        busy.setIndeterminate(true);
        new SwingWorker<List<Row>, Void>() {
            @Override
            protected List<Row> doInBackground() throws Exception {
                List<Row> result = new ArrayList<>();
                for (TapeToDisc.TapeFileData tf : TapeToDisc.decodeFile(f.toPath())) {
                    String name = tf.name().isEmpty() ? "unnamed" : tf.name();
                    result.add(new Row(name, tf.data(), "tape"));
                }
                return result;
            }

            @Override
            protected void done() {
                busy.setIndeterminate(false);
                try {
                    List<Row> got = get();
                    rows.addAll(got);
                    setStatus(
                            got.isEmpty()
                                    ? "No files found on " + f.getName() + "."
                                    : "Added " + got.size() + " file(s) from " + f.getName() + ".");
                } catch (Exception ex) {
                    setStatus("Decode error: " + rootMessage(ex));
                }
                model.fireTableDataChanged();
                updateStatus();
            }
        }.execute();
    }

    private void addRow(String name, byte[] data, String source) {
        rows.add(new Row(name, data, source));
        model.fireTableRowsInserted(rows.size() - 1, rows.size() - 1);
    }

    private void removeSelected() {
        int[] sel = table.getSelectedRows();
        for (int i = sel.length - 1; i >= 0; i--) {
            rows.remove(sel[i]);
        }
        model.fireTableDataChanged();
        updateStatus();
    }

    /* ----------------------------- export ----------------------------- */

    private List<EnterpriseVirtualDisk.HostFile> hostFiles() {
        List<EnterpriseVirtualDisk.HostFile> host = new ArrayList<>();
        for (Row r : rows) {
            host.add(new EnterpriseVirtualDisk.HostFile(r.name, r.data));
        }
        return host;
    }

    private void writeDsk() {
        if (rows.isEmpty()) {
            setStatus("Nothing to write.");
            return;
        }
        JFileChooser fc = new JFileChooser();
        fc.setSelectedFile(new File("enterprise.dsk"));
        if (fc.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            byte[] disk = EnterpriseVirtualDisk.build(hostFiles());
            Files.write(fc.getSelectedFile().toPath(), disk);
            setStatus(
                    "Wrote "
                            + fc.getSelectedFile().getName()
                            + " ("
                            + disk.length
                            + " bytes, "
                            + rows.size()
                            + " file(s)).");
        } catch (Exception ex) {
            setStatus("Write error: " + rootMessage(ex));
        }
    }

    private void extract() {
        if (rows.isEmpty()) {
            setStatus("Nothing to extract.");
            return;
        }
        JFileChooser fc = new JFileChooser();
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (fc.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            Path dir = fc.getSelectedFile().toPath();
            Files.createDirectories(dir);
            Set<String> used = new HashSet<>();
            for (Row r : rows) {
                Files.write(dir.resolve(uniqueName(sanitize(r.name), used)), r.data);
            }
            setStatus("Extracted " + rows.size() + " file(s) to " + dir + ".");
        } catch (Exception ex) {
            setStatus("Extract error: " + rootMessage(ex));
        }
    }

    private void exportZip() {
        if (rows.isEmpty()) {
            setStatus("Nothing to export.");
            return;
        }
        JFileChooser fc = new JFileChooser();
        fc.setSelectedFile(new File("enterprise.zip"));
        if (fc.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try (ZipOutputStream zip =
                new ZipOutputStream(new FileOutputStream(fc.getSelectedFile()))) {
            Set<String> used = new HashSet<>();
            for (Row r : rows) {
                ZipEntry entry = new ZipEntry(uniqueName(r.name, used));
                entry.setSize(r.data.length);
                zip.putNextEntry(entry);
                zip.write(r.data);
                zip.closeEntry();
            }
            setStatus(
                    "Exported "
                            + rows.size()
                            + " file(s) to "
                            + fc.getSelectedFile().getName()
                            + ".");
        } catch (Exception ex) {
            setStatus("ZIP error: " + rootMessage(ex));
        }
    }

    private void mount() {
        if (machine == null || rows.isEmpty()) {
            return;
        }
        try {
            Path tmp = Files.createTempFile("jemu-ep-", ".dsk");
            Files.write(tmp, EnterpriseVirtualDisk.build(hostFiles()));
            machine.loadFile(0, tmp.toAbsolutePath().toString());
            setStatus(rows.size() + " file(s) inserted into drive A.");
        } catch (Exception ex) {
            setStatus("Insert error: " + rootMessage(ex));
        }
    }

    /* ---------------------------- helpers ----------------------------- */

    private static String sanitize(String name) {
        String n = name.replaceAll("[^A-Za-z0-9._-]", "_");
        return n.isEmpty() ? "unnamed" : n;
    }

    private static String uniqueName(String name, Set<String> used) {
        if (!used.contains(name)) {
            used.add(name);
            return name;
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 2; ; i++) {
            String candidate = base + "~" + i + ext;
            if (!used.contains(candidate)) {
                used.add(candidate);
                return candidate;
            }
        }
    }

    private void updateStatus() {
        long bytes = 0;
        for (Row r : rows) {
            bytes += (r.data.length + 1023) / 1024 * 1024;
        }
        String cap =
                rows.isEmpty()
                        ? ""
                        : "  ("
                                + rows.size()
                                + " file(s), "
                                + (bytes + 1023) / 1024
                                + " KiB of 720 KiB)";
        status.setText(" " + lastAction + cap);
        removeBtn.setEnabled(!rows.isEmpty());
        dskBtn.setEnabled(!rows.isEmpty());
        extractBtn.setEnabled(!rows.isEmpty());
        zipBtn.setEnabled(!rows.isEmpty());
        mountBtn.setEnabled(machine != null && !rows.isEmpty());
    }

    private void setStatus(String text) {
        lastAction = text;
        updateStatus();
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage() != null ? t.getMessage() : t.toString();
    }

    /* --------------------------- table model -------------------------- */

    private final class TableModel extends AbstractTableModel {
        private final String[] cols = {"Name", "Bytes", "Source"};

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return cols.length;
        }

        @Override
        public String getColumnName(int c) {
            return cols[c];
        }

        @Override
        public Class<?> getColumnClass(int c) {
            return c == 1 ? Integer.class : String.class;
        }

        @Override
        public Object getValueAt(int r, int c) {
            Row row = rows.get(r);
            switch (c) {
                case 0:
                    return row.name;
                case 1:
                    return row.data.length;
                default:
                    return row.source;
            }
        }
    }
}
