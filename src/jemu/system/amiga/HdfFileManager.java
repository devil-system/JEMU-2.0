/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Modal offline editor; returns a prepared copy only after explicit Apply.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.amiga;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import javax.swing.*;

/** Modal offline editor; returns a prepared copy only after explicit Apply. */
final class HdfFileManager {
    private HdfFiles fs;
    private final HardfileImage image;
    private final JDialog dialog;
    private final JComboBox<HdfFiles.Volume> volumes;
    private final DefaultListModel<HdfFiles.Entry> entries = new DefaultListModel<>();
    private final JList<HdfFiles.Entry> list = new JList<>(entries);
    private final JLabel location = new JLabel();
    private final Deque<Integer> parents = new ArrayDeque<>();
    private int folder;
    private boolean dirty;
    private Path result;
    private final byte[] originalDigest;
    private final JButton apply = new JButton("Apply + restart Amiga");
    private final JButton mkdir = new JButton("New folder...");
    private final JButton upload = new JButton("Import files/folders...");
    private final JButton delete = new JButton("Delete...");

    static Path open(HardfileImage image) throws IOException {
        HdfFileManager manager = new HdfFileManager(image);
        manager.dialog.setVisible(true);
        return manager.result;
    }

    private HdfFileManager(HardfileImage image) throws IOException {
        this.image = image;
        if (image.getSizeBytes() > 256L * 1024 * 1024)
            throw new IOException("File manager currently supports images up to 256 MiB");
        image.flush();
        fs = new HdfFiles(Files.readAllBytes(Paths.get(image.getPath())));
        originalDigest = digest(fs.image);
        dialog = new JDialog((java.awt.Frame) null, "HDD Files: " + image.getFileName(), true);
        volumes = new JComboBox<>(fs.volumes.toArray(new HdfFiles.Volume[0]));
        folder = volume().root;
        JPanel top = new JPanel(new BorderLayout());
        top.add(volumes, BorderLayout.NORTH);
        top.add(location, BorderLayout.SOUTH);
        JPanel buttons = new JPanel(new FlowLayout());
        JButton up = new JButton("Up"),
                download = new JButton("Export to PC..."),
                close = new JButton("Close / discard");
        for (JButton button : new JButton[] {up, mkdir, upload, delete, download, apply, close})
            buttons.add(button);
        JPanel content = new JPanel(new BorderLayout(6, 6));
        content.add(top, BorderLayout.NORTH);
        content.add(new JScrollPane(list), BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);
        dialog.setContentPane(content);
        dialog.setSize(850, 510);
        dialog.setLocationRelativeTo(null);
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dialog.addWindowListener(
                new java.awt.event.WindowAdapter() {
                    public void windowClosing(java.awt.event.WindowEvent e) {
                        close();
                    }
                });
        close.addActionListener(e -> close());
        volumes.addActionListener(
                e -> {
                    parents.clear();
                    folder = volume().root;
                    refresh();
                });
        up.addActionListener(
                e -> {
                    if (!parents.isEmpty()) folder = parents.pop();
                    refresh();
                });
        list.addMouseListener(
                new java.awt.event.MouseAdapter() {
                    public void mouseClicked(java.awt.event.MouseEvent e) {
                        HdfFiles.Entry entry = list.getSelectedValue();
                        if (e.getClickCount() == 2 && entry != null && entry.directory) {
                            parents.push(folder);
                            folder = entry.block;
                            refresh();
                        }
                    }
                });
        list.addListSelectionListener(
                e -> {
                    if (!e.getValueIsAdjusting()) refresh();
                });
        mkdir.addActionListener(
                e -> {
                    String n = JOptionPane.showInputDialog(dialog, "Folder name:");
                    if (n != null) edit(() -> volume().mkdir(folder, n));
                });
        upload.addActionListener(
                e -> {
                    JFileChooser chooser = new JFileChooser();
                    chooser.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
                    chooser.setMultiSelectionEnabled(true);
                    if (chooser.showOpenDialog(dialog) == JFileChooser.APPROVE_OPTION)
                        edit(
                                () -> {
                                    for (java.io.File f : chooser.getSelectedFiles())
                                        importPath(f.toPath(), folder, 0);
                                });
                });
        delete.addActionListener(
                e -> {
                    java.util.List<HdfFiles.Entry> selected = list.getSelectedValuesList();
                    if (selected.isEmpty()) return;
                    String message = "Delete " + selected.size() + " selected item(s)?";
                    for (HdfFiles.Entry entry : selected)
                        if (entry.directory) {
                            message += "\nFolders and all their contents will be deleted.";
                            break;
                        }
                    if (JOptionPane.showConfirmDialog(
                                    dialog,
                                    message,
                                    "Delete from HDF",
                                    JOptionPane.OK_CANCEL_OPTION,
                                    JOptionPane.WARNING_MESSAGE)
                            == JOptionPane.OK_OPTION)
                        edit(
                                () -> {
                                    for (HdfFiles.Entry entry : selected)
                                        volume().delete(folder, entry);
                                });
                });
        download.addActionListener(
                e -> {
                    java.util.List<HdfFiles.Entry> selected = list.getSelectedValuesList();
                    if (selected.isEmpty()) return;
                    JFileChooser chooser = new JFileChooser();
                    chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
                    if (chooser.showSaveDialog(dialog) == JFileChooser.APPROVE_OPTION)
                        try {
                            Path destination = chooser.getSelectedFile().toPath().toRealPath();
                            for (HdfFiles.Entry entry : selected)
                                export(entry, destination, new HashSet<>(), 0);
                            JOptionPane.showMessageDialog(dialog, "Export complete.");
                        } catch (Exception ex) {
                            error(ex);
                        }
                });
        apply.addActionListener(
                e -> {
                    if (!dirty) return;
                    if (JOptionPane.showConfirmDialog(
                                    dialog,
                                    "Save edits with an HDF backup and restart the Amiga?\nUnsaved Amiga RAM/session changes will be lost.",
                                    "Apply changes",
                                    JOptionPane.OK_CANCEL_OPTION)
                            != JOptionPane.OK_OPTION) return;
                    try {
                        Path target = Paths.get(image.getPath());
                        if (!Arrays.equals(originalDigest, digest(Files.readAllBytes(target))))
                            throw new IOException(
                                    "HDF changed outside this editor; refusing to overwrite it");
                        result = Files.createTempFile(target.getParent(), "hdf-edited-", ".tmp");
                        Files.write(result, fs.image);
                        dialog.dispose();
                    } catch (Exception ex) {
                        if (result != null)
                            try {
                                Files.deleteIfExists(result);
                            } catch (IOException ignored) {
                            }
                        result = null;
                        error(ex);
                    }
                });
        refresh();
    }

    private HdfFiles.Volume volume() {
        return (HdfFiles.Volume) volumes.getSelectedItem();
    }

    private static byte[] digest(byte[] data) {
        try {
            return java.security.MessageDigest.getInstance("SHA-256").digest(data);
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void refresh() {
        try {
            entries.clear();
            for (HdfFiles.Entry e : volume().list(folder)) entries.addElement(e);
            location.setText(
                    volume().label
                            + ": "
                            + volume().entry(folder).name
                            + " — staged edits; originals unchanged until Apply");
            boolean writable = !image.isReadOnly() && volume().writable();
            mkdir.setEnabled(writable);
            upload.setEnabled(writable);
            delete.setEnabled(writable && !list.isSelectionEmpty());
            apply.setEnabled(dirty);
        } catch (Exception ex) {
            mkdir.setEnabled(false);
            upload.setEnabled(false);
            delete.setEnabled(false);
            error(ex);
        }
    }

    private interface Operation {
        void run() throws Exception;
    }

    private void edit(Operation operation) {
        byte[] before = fs.image.clone();
        int index = volumes.getSelectedIndex();
        boolean wasDirty = dirty;
        try {
            operation.run();
            dirty = true;
        } catch (Exception ex) {
            try {
                fs = new HdfFiles(before);
                int currentFolder = folder;
                Deque<Integer> stack = new ArrayDeque<>(parents);
                volumes.setModel(
                        new DefaultComboBoxModel<>(fs.volumes.toArray(new HdfFiles.Volume[0])));
                volumes.setSelectedIndex(index);
                folder = currentFolder;
                parents.clear();
                parents.addAll(stack);
                dirty = wasDirty;
            } catch (IOException fatal) {
                dialog.dispose();
            }
            error(ex);
        }
        refresh();
    }

    private void importPath(Path path, int parent, int depth) throws IOException {
        if (depth > 64 || Files.isSymbolicLink(path))
            throw new IOException("Links/deep directory trees are not supported");
        String name = path.getFileName().toString();
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            int dir = volume().mkdir(parent, name).block;
            try (DirectoryStream<Path> children = Files.newDirectoryStream(path)) {
                for (Path child : children) importPath(child, dir, depth + 1);
            }
        } else if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.size(path) > fs.image.length)
                throw new IOException("File exceeds image capacity");
            volume().write(parent, name, Files.readAllBytes(path));
        } else throw new IOException("Not a regular file or directory: " + path);
    }

    private void export(HdfFiles.Entry entry, Path parent, Set<Integer> seen, int depth)
            throws IOException {
        if (depth > 64 || !seen.add(entry.block))
            throw new IOException("Directory cycle/depth exceeded");
        String n = entry.name;
        if (n.isEmpty()
                || n.equals(".")
                || n.equals("..")
                || n.endsWith(".")
                || n.endsWith(" ")
                || n.matches(".*[\\\\/:*?\"<>|\\x00-\\x1f].*")
                || n.toUpperCase(Locale.ROOT)
                        .matches("(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\\..*)?"))
            throw new IOException("Name cannot be exported safely: " + n);
        Path target = parent.resolve(n).normalize();
        if (!target.getParent().equals(parent)) throw new IOException("Unsafe export path");
        if (entry.directory) {
            Files.createDirectory(target);
            for (HdfFiles.Entry child : volume().list(entry.block))
                export(child, target, seen, depth + 1);
        } else
            Files.write(
                    target,
                    volume().read(entry),
                    StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE);
    }

    private void close() {
        if (!dirty
                || JOptionPane.showConfirmDialog(
                                dialog,
                                "Discard staged changes?",
                                "Close",
                                JOptionPane.YES_NO_OPTION)
                        == JOptionPane.YES_OPTION) dialog.dispose();
    }

    private void error(Exception ex) {
        JOptionPane.showMessageDialog(
                dialog, ex.getMessage(), "HDD Files", JOptionPane.ERROR_MESSAGE);
    }
}
