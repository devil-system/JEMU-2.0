/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Emulates the Soundstrad sound expansion for the Amstrad CPC.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.cpc;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.datatransfer.DataFlavor;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetDropEvent;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.filechooser.FileNameExtensionFilter;

/**
 * Soundstrad v1.1 - by Dr. Val G. Rousseau https://bluemoonshine.fun
 *
 * <p>Java 8 port of the original C++ program, with an optional Swing GUI.
 *
 * <p>Usage: - Run WITHOUT arguments -> launches the graphical user interface. - Run WITH arguments
 * -> behaves exactly like the original CLI tool: java Soundstrad DiskName Sound1 [Sound2] [Sound3]
 * ...
 *
 * <p>The disk-image generation logic is byte-for-byte identical to the original C++ program
 * (verified against the reference implementation).
 */
public class Soundstrad {

    static final boolean ASCII = false;
    static final boolean Binary = true;

    // Individual / total size limits from the original program.
    static final int MAX_FILE_BYTES = 53248; // 52 kB per sound file
    static final int MAX_TOTAL_KB = 352; // total budget in kB

    // ====================================================================
    //  CORE LOGIC (identical behaviour to the C++ original)
    // ====================================================================

    /** Emulates strcpy(Buffer + offset, str): copies bytes + trailing NUL. */
    static void strcpy(byte[] buffer, int offset, String str) {
        int i = 0;
        for (; i < str.length(); ++i) {
            buffer[offset + i] = (byte) str.charAt(i);
        }
        buffer[offset + i] = 0; // NUL terminator
    }

    static void CreateBlankDisk(byte[] Buffer) {
        int Ptr;

        for (int i = 0; i < 194816; ++i) {
            Buffer[i] = (byte) 0xE5;
        }

        // Disk information block (256 bytes)
        strcpy(Buffer, 0, "EXTENDED CPC DSK File\r\nDisk-Info\r\n");
        strcpy(Buffer, 0x22, "Val Rousseau  ");
        Buffer[0x30] = 40;
        Buffer[0x31] = 1;
        Buffer[0x32] = 0x00;
        Buffer[0x33] = 0x13;

        for (int i = 0; i < 40; ++i) {
            Buffer[0x34 + i] = 0x13;
        }
        for (int i = 40; i < 204; ++i) {
            Buffer[0x34 + i] = 0;
        }

        // Track blocks
        for (int Track = 0; Track < 40; ++Track) {
            Ptr = 0x0100 + Track * 0x1300;
            strcpy(Buffer, Ptr, "Track-Info\r\n");
            Buffer[Ptr + 0x0C] = 0;
            Buffer[Ptr + 0x0D] = 0;
            Buffer[Ptr + 0x0E] = 0;
            Buffer[Ptr + 0x0F] = 0;
            Buffer[Ptr + 0x10] = (byte) Track;
            Buffer[Ptr + 0x11] = 0;
            Buffer[Ptr + 0x12] = 0;
            Buffer[Ptr + 0x13] = 0;
            Buffer[Ptr + 0x14] = 2;
            Buffer[Ptr + 0x15] = 9;
            Buffer[Ptr + 0x16] = 0x4E;
            Buffer[Ptr + 0x17] = (byte) 0xE5;

            Ptr += 0x18;

            for (int Sector = 0; Sector < 9; ++Sector) {
                Buffer[Ptr + 0x00] = (byte) Track;
                Buffer[Ptr + 0x01] = 0;
                Buffer[Ptr + 0x02] = (byte) (0xC1 + Sector);
                Buffer[Ptr + 0x03] = 2;
                Buffer[Ptr + 0x04] = 0;
                Buffer[Ptr + 0x05] = 0;
                Buffer[Ptr + 0x06] = 0;
                Buffer[Ptr + 0x07] = 2;
                Ptr += 8;
            }

            for (int i = 0; i < 160; ++i) {
                Buffer[Ptr + i] = 0;
            }
        }
    }

    // Static state of AddFileToDisk in the C++ source.
    static int DirectoryOffset = 0x0200;
    static int Block = 2;

    /** Resets the per-disk static state so several disks can be built in one run. */
    static void resetDiskState() {
        DirectoryOffset = 0x0200;
        Block = 2;
    }

    static void AddFileToDisk(
            byte[] DiskBuffer, byte[] FileBuffer, String FileName, int FileSize, boolean Type) {
        int Ptr, PtrEnd;
        int Extent = 0;
        int RemainingRecordCount = (int) Math.ceil(FileSize / 128.0);
        int Track = (2 * Block) / 9;
        int Sector = (2 * Block) % 9 + 1;

        while (RemainingRecordCount > 0) {
            Ptr = DirectoryOffset;
            int EntryRecordCount = (RemainingRecordCount > 128 ? 128 : RemainingRecordCount);
            RemainingRecordCount -= 128;
            DiskBuffer[Ptr + 0x00] = 0;
            strcpy(DiskBuffer, Ptr + 1, FileName);
            DiskBuffer[Ptr + 0x0C] = (byte) Extent;
            DiskBuffer[Ptr + 0x0D] = 0;
            DiskBuffer[Ptr + 0x0E] = 0;
            DiskBuffer[Ptr + 0x0F] = (byte) EntryRecordCount;

            for (int i = 0; i < 16; ++i) {
                DiskBuffer[Ptr + 0x10 + i] = 0;
            }
            for (int i = 0; i < (int) Math.ceil(EntryRecordCount / 8.0); ++i) {
                DiskBuffer[Ptr + 0x10 + i] = (byte) Block++;
            }

            DirectoryOffset += 0x20;
            Extent += 1;
        }

        Ptr = 512 + 4864 * Track + 512 * (Sector - 1);

        if (Type == Binary) {
            DiskBuffer[Ptr + 0x00] = 0;
            strcpy(DiskBuffer, Ptr + 0x01, FileName);
            DiskBuffer[Ptr + 0x0C] = 0;
            DiskBuffer[Ptr + 0x0D] = 0;
            DiskBuffer[Ptr + 0x0E] = 0;
            DiskBuffer[Ptr + 0x0F] = 0;
            DiskBuffer[Ptr + 0x10] = 0;
            DiskBuffer[Ptr + 0x11] = 0;
            DiskBuffer[Ptr + 0x12] = 2;
            DiskBuffer[Ptr + 0x13] = 0;
            DiskBuffer[Ptr + 0x14] = 0;
            DiskBuffer[Ptr + 0x15] = 0x4D;
            DiskBuffer[Ptr + 0x16] = 0x40;
            DiskBuffer[Ptr + 0x17] = 0;
            DiskBuffer[Ptr + 0x18] = (byte) (((int) (Math.ceil(FileSize / 128.0) * 128)) % 256);
            DiskBuffer[Ptr + 0x19] = (byte) (((int) (Math.ceil(FileSize / 128.0) * 128)) / 256);
            DiskBuffer[Ptr + 0x1A] = 0x4D;
            DiskBuffer[Ptr + 0x1B] = 0x40;

            for (int i = 0x1C; i <= 0x3F; ++i) {
                DiskBuffer[Ptr + i] = 0;
            }

            DiskBuffer[Ptr + 0x40] = (byte) (FileSize % 256);
            DiskBuffer[Ptr + 0x41] = (byte) (FileSize / 256);
            DiskBuffer[Ptr + 0x42] = 0;

            int Checksum = 0; // uint16_t
            for (int i = 0x00; i <= 0x42; ++i) {
                Checksum += (DiskBuffer[Ptr + i] & 0xFF);
            }
            Checksum &= 0xFFFF;

            DiskBuffer[Ptr + 0x43] = (byte) (Checksum % 256);
            DiskBuffer[Ptr + 0x44] = (byte) (Checksum / 256);

            for (int i = 0x45; i <= 0x7F; ++i) {
                DiskBuffer[Ptr + i] = 0;
            }

            Ptr += 128;
            PtrEnd = Ptr + 384;
        } else {
            PtrEnd = Ptr + 512;
        }

        int ByteNumber = 0;
        while (ByteNumber < FileSize) {
            while (ByteNumber < FileSize && Ptr < PtrEnd) {
                DiskBuffer[Ptr] = FileBuffer[ByteNumber];
                ++Ptr;
                ++ByteNumber;
            }

            ++Sector;
            if (Sector == 10) {
                Sector = 1;
                ++Track;
            }

            Ptr = 512 + Track * 4864 + 512 * (Sector - 1);
            PtrEnd = Ptr + 512;
        }
    }

    static byte[] readAllBytes(File f, int size) throws IOException {
        byte[] data = new byte[size];
        FileInputStream fis = new FileInputStream(f);
        try {
            int off = 0;
            while (off < size) {
                int r = fis.read(data, off, size - off);
                if (r < 0) break;
                off += r;
            }
        } finally {
            fis.close();
        }
        return data;
    }

    static byte[] stringToBytes(String s) {
        byte[] out = new byte[s.length()];
        for (int i = 0; i < s.length(); ++i) {
            out[i] = (byte) s.charAt(i);
        }
        return out;
    }

    /**
     * Builds the 194816-byte DSK image in memory from the given sound files. This is shared by both
     * the CLI and the GUI so behaviour stays identical.
     *
     * @param soundFiles the input 8-bit 8-kHz raw sound files (in order)
     * @return the complete DSK image as a byte[]
     */
    static byte[] buildDiskImage(File[] soundFiles) throws IOException {
        resetDiskState();

        int numSounds = soundFiles.length;
        byte[] Buffer = new byte[194816];
        CreateBlankDisk(Buffer);

        java.util.List<Integer> FileSize = new java.util.ArrayList<Integer>();
        char[] Filename = "SOUND   SND".toCharArray();

        for (int j = 0; j < numSounds; ++j) {
            File f = soundFiles[j];
            int Size = (int) f.length();
            FileSize.add(Size / 2);

            byte[] InputBuffer = readAllBytes(f, Size);

            // 8 kHz -> 4 kHz
            for (int i = 0; i < Size / 2; ++i) {
                int S1 = InputBuffer[2 * i] & 0xFF;
                int S2 = InputBuffer[2 * i + 1] & 0xFF;
                InputBuffer[i] = (byte) ((S1 + S2) / 2);
            }
            Size /= 2;

            double Min = 255.0;
            double Max = 0.0;
            for (int i = 0; i < Size; ++i) {
                int v = InputBuffer[i] & 0xFF;
                if (Min > v) Min = v;
                if (Max < v) Max = v;
            }

            for (int i = 0; i < Size; ++i) {
                InputBuffer[i] =
                        (byte)
                                (long)
                                        Math.round(
                                                255.0
                                                        * (((InputBuffer[i] & 0xFF)) - Min)
                                                        / (Max - Min));
            }

            for (int i = 0; i < Size; ++i) {
                int Byte = InputBuffer[i] & 0xFF;
                if (Byte <= 127) {
                    InputBuffer[i] = (byte) (7.5 * Math.pow(Byte / 127.5, 3));
                } else {
                    InputBuffer[i] = (byte) (15 - 7.5 * Math.pow((255 - Byte) / 127.5, 3));
                }
            }

            // NumArg>3 in the original means "more than one sound file".
            if (numSounds > 1) {
                Filename[5] = '-';
                Filename[6] = (char) (48 + (j + 1) / 10);
                Filename[7] = (char) (48 + (j + 1) % 10);
            }

            AddFileToDisk(Buffer, InputBuffer, new String(Filename), Size, Binary);
        }

        // Build the BASIC loader (ASCII file).
        StringBuilder Loader = new StringBuilder();
        Loader.append("10 memory &3FFF: mode 2\r\n");
        Loader.append("20 gosub 500: call &4000\r\n");

        if (numSounds == 1) {
            String fn = "sound.snd";
            Loader.append("30 print \"Loading sound...\"\r\n");
            Loader.append("40 load \"" + fn + "\"\r\n");
            Loader.append(
                    "50 poke &401C," + (FileSize.get(0) % 256) + ": rem (File size) % 256\r\n");
            Loader.append(
                    "60 poke &401D," + (FileSize.get(0) / 256) + ": rem (File size) / 256\r\n");
            Loader.append("70 cls: print \"To play the sound, type: |play\"\r\n");
            Loader.append("80 end\r\n");
        } else {
            int Line = 30;
            for (int i = 1; i <= numSounds; ++i) {
                Loader.append(
                        Line
                                + " print \"To load sound "
                                + i
                                + ", type: gosub "
                                + (600 + i)
                                + "\"\r\n");
                Line += 10;
            }

            Loader.append(
                    Line
                            + " print \"\": ? \"To play the loaded sound, type:\": ? \"  |play\": ? \"\"\r\n");
            Line += 10;
            Loader.append(Line + " end\r\n");
            Line = 601;
            char[] Name = "SOUND-00.SND".toCharArray();

            for (int i = 1; i <= numSounds; ++i) {
                Name[6] = (char) (48 + i / 10);
                Name[7] = (char) (48 + i % 10);
                Loader.append(Line + "load \"" + new String(Name) + "\"");
                Loader.append(
                        ": poke &401C,"
                                + (FileSize.get(i - 1) % 256)
                                + ": poke &401D,"
                                + (FileSize.get(i - 1) / 256)
                                + ": return\r\n");
                Line++;
            }

            Loader.append(Line + " return\r\n");
        }

        Loader.append("500 Ptr%=&4000\r\n");
        Loader.append("510 while(1)\r\n");
        Loader.append("520 read a$\r\n");
        Loader.append("530 if a$=\"End\" then return\r\n");
        Loader.append("540 poke Ptr%,val(\"&\"+a$)\r\n");
        Loader.append("550 Ptr%=Ptr%+1\r\n");
        Loader.append("560 wend\r\n");
        Loader.append("1000 data 21,09,40,01,0D,40,C3,D1,BC,00,00,00,00,12,40,C3,17,40,50,4C\r\n");
        Loader.append("1010 data 41,D9,00,F3,21,34,40,01,00,00,C5,7E,01,09,F4,ED,49,01,C0,F6\r\n");
        Loader.append("1020 data ED,49,01,00,F6,ED,49,06,F4,ED,79,01,80,F6,ED,49,01,00,F6,ED\r\n");
        Loader.append("1030 data 49,1E,2F,1D,20,FD,23,C1,0B,78,B1,20,D5,FB,C9,End\r\n");
        Loader.append("\u001A");

        byte[] LoaderBytes = stringToBytes(Loader.toString());
        AddFileToDisk(Buffer, LoaderBytes, "LOADER  BAS", LoaderBytes.length, ASCII);

        return Buffer;
    }

    // ====================================================================
    //  ENTRY POINT
    // ====================================================================

    public static void main(String[] CmdArgs) throws IOException {
        if (CmdArgs.length == 0) {
            // No arguments -> launch the GUI.
            SwingUtilities.invokeLater(
                    new Runnable() {
                        public void run() {
                            try {
                                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
                            } catch (Exception ignored) {
                            }
                            new SoundstradGUI().setVisible(true);
                        }
                    });
            return;
        }
        runCli(CmdArgs);
    }

    // ====================================================================
    //  COMMAND-LINE INTERFACE (100% compatible with the C++ original)
    // ====================================================================

    static void runCli(String[] CmdArgs) throws IOException {
        String[] Arg = new String[CmdArgs.length + 1];
        Arg[0] = "Soundstrad";
        System.arraycopy(CmdArgs, 0, Arg, 1, CmdArgs.length);
        int NumArg = Arg.length;

        if (NumArg < 3) {
            System.out.println("********************************************");
            System.out.println("* Soundstrad v1.1 - by Dr. Val G. Rousseau *");
            System.out.println("* https://bluemoonshine.fun                *");
            System.out.println("********************************************\n");
            System.out.println("Usage: " + Arg[0] + " DiskName Sound1 [Sound2] [Sound3] ...");
            System.out.println("- DiskName = Name of output DSK file");
            System.out.println("- Sound1 = 8-bit 8-kHz raw sound");
            System.out.println("- Sound2 (optional)");
            System.out.println("- Sound3 (optional)");
            System.out.println("- ...");
            return;
        }

        int TotalSize = 0;
        for (int i = 2; i < NumArg; ++i) {
            File f = new File(Arg[i]);
            if (!f.exists() || !f.isFile()) {
                System.out.println("File '" + Arg[i] + "' does not exist!");
                return;
            } else {
                int Size = (int) f.length();
                if (Size > MAX_FILE_BYTES) {
                    System.out.println(
                            "Individual sound files cannot exceed 53248 bytes (52 kB). File "
                                    + Arg[i]
                                    + " is "
                                    + Size
                                    + " bytes.");
                    return;
                }
                TotalSize += (int) Math.ceil(Size / 1024.0);
            }
        }

        if (TotalSize > MAX_TOTAL_KB) {
            System.out.println(
                    "The total space needed by the sound files ("
                            + TotalSize
                            + " kB) is too large (max 352 kB).");
            return;
        }

        File[] sounds = new File[NumArg - 2];
        for (int i = 2; i < NumArg; ++i) {
            sounds[i - 2] = new File(Arg[i]);
        }

        byte[] Buffer = buildDiskImage(sounds);

        FileOutputStream fos = new FileOutputStream(Arg[1]);
        try {
            fos.write(Buffer, 0, 194816);
        } finally {
            fos.close();
        }
    }

    // ====================================================================
    //  GRAPHICAL USER INTERFACE (Swing)
    // ====================================================================

    static class SoundstradGUI extends JFrame {

        private final DefaultListModel<File> model = new DefaultListModel<File>();
        private final JList<File> list = new JList<File>(model);
        private final JTextField outputField = new JTextField();
        private final JLabel statusLabel = new JLabel(" ");
        private final JLabel budgetLabel = new JLabel();
        private final JTextArea logArea = new JTextArea(8, 50);
        private final JButton createButton = new JButton("DSK erzeugen");
        private final JButton upButton = new JButton("\u25B2 Hoch");
        private final JButton downButton = new JButton("\u25BC Runter");
        private final JButton removeButton = new JButton("Entfernen");

        SoundstradGUI() {
            super("Soundstrad v1.1 \u2013 Amstrad CPC Sound-DSK Generator");
            setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            setLayout(new BorderLayout(8, 8));
            ((JPanel) getContentPane()).setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

            add(buildHeader(), BorderLayout.NORTH);
            add(buildCenter(), BorderLayout.CENTER);
            add(buildSouth(), BorderLayout.SOUTH);

            wireListRenderer();
            wireDragAndDrop();
            refreshState();

            setMinimumSize(new Dimension(640, 560));
            pack();
            setLocationRelativeTo(null);
        }

        private Component buildHeader() {
            JPanel p = new JPanel();
            p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
            JLabel title = new JLabel("Soundstrad \u2013 Amstrad CPC Sound-Disk Generator");
            title.setFont(title.getFont().deriveFont(Font.BOLD, 16f));
            JLabel sub =
                    new JLabel(
                            "8-bit 8-kHz RAW Sounddateien \u2192 .DSK Diskimage (mit BASIC-Loader)");
            sub.setForeground(new Color(90, 90, 90));
            p.add(title);
            p.add(Box.createVerticalStrut(2));
            p.add(sub);
            p.add(Box.createVerticalStrut(8));
            return p;
        }

        private Component buildCenter() {
            JPanel center = new JPanel(new BorderLayout(8, 8));

            // --- File list with drag & drop ---
            list.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
            list.setVisibleRowCount(8);
            JScrollPane listScroll = new JScrollPane(list);
            listScroll.setBorder(
                    BorderFactory.createTitledBorder(
                            "Sounddateien (Reihenfolge = Sound 1, 2, 3 \u2026) \u2013 Dateien hierher ziehen"));

            // --- Side buttons ---
            JPanel side = new JPanel();
            side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));
            JButton addButton = new JButton("Hinzuf\u00fcgen \u2026");
            for (JButton b : new JButton[] {addButton, removeButton, upButton, downButton}) {
                b.setAlignmentX(Component.CENTER_ALIGNMENT);
                b.setMaximumSize(new Dimension(140, 28));
            }
            side.add(addButton);
            side.add(Box.createVerticalStrut(6));
            side.add(removeButton);
            side.add(Box.createVerticalStrut(16));
            side.add(upButton);
            side.add(Box.createVerticalStrut(6));
            side.add(downButton);
            side.add(Box.createVerticalGlue());

            addButton.addActionListener(e -> chooseSounds());
            removeButton.addActionListener(e -> removeSelected());
            upButton.addActionListener(e -> move(-1));
            downButton.addActionListener(e -> move(1));
            list.addListSelectionListener(e -> refreshState());

            JPanel top = new JPanel(new BorderLayout(8, 8));
            top.add(listScroll, BorderLayout.CENTER);
            top.add(side, BorderLayout.EAST);

            // --- Budget label ---
            budgetLabel.setBorder(BorderFactory.createEmptyBorder(4, 2, 4, 2));

            // --- Output path row ---
            JPanel outRow = new JPanel(new BorderLayout(6, 0));
            outRow.setBorder(BorderFactory.createTitledBorder("Ausgabedatei (.dsk)"));
            JButton browse = new JButton("Durchsuchen \u2026");
            browse.addActionListener(e -> chooseOutput());
            outRow.add(outputField, BorderLayout.CENTER);
            outRow.add(browse, BorderLayout.EAST);
            outputField
                    .getDocument()
                    .addDocumentListener(new SimpleDocListener(this::refreshState));

            // --- Log area ---
            logArea.setEditable(false);
            logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            JScrollPane logScroll = new JScrollPane(logArea);
            logScroll.setBorder(BorderFactory.createTitledBorder("Protokoll"));

            JPanel stack = new JPanel();
            stack.setLayout(new BoxLayout(stack, BoxLayout.Y_AXIS));
            top.setAlignmentX(Component.LEFT_ALIGNMENT);
            budgetLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            outRow.setAlignmentX(Component.LEFT_ALIGNMENT);
            logScroll.setAlignmentX(Component.LEFT_ALIGNMENT);
            stack.add(top);
            stack.add(budgetLabel);
            stack.add(outRow);
            stack.add(Box.createVerticalStrut(6));
            stack.add(logScroll);

            center.add(stack, BorderLayout.CENTER);
            return center;
        }

        private Component buildSouth() {
            JPanel south = new JPanel(new BorderLayout(8, 8));
            statusLabel.setBorder(BorderFactory.createEmptyBorder(4, 2, 4, 2));

            createButton.setFont(createButton.getFont().deriveFont(Font.BOLD));
            createButton.addActionListener(e -> createDisk());

            JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
            right.add(createButton);

            south.add(statusLabel, BorderLayout.CENTER);
            south.add(right, BorderLayout.EAST);
            return south;
        }

        private void wireListRenderer() {
            list.setCellRenderer(
                    new javax.swing.DefaultListCellRenderer() {
                        public Component getListCellRendererComponent(
                                JList<?> l, Object value, int index, boolean sel, boolean focus) {
                            super.getListCellRendererComponent(l, value, index, sel, focus);
                            File f = (File) value;
                            long sz = f.length();
                            String label =
                                    "Sound "
                                            + (index + 1)
                                            + ":  "
                                            + f.getName()
                                            + "   ("
                                            + sz
                                            + " Bytes"
                                            + (sz > MAX_FILE_BYTES ? " \u26A0 zu gro\u00df!" : "")
                                            + ")";
                            setText(label);
                            if (sz > MAX_FILE_BYTES && !sel) {
                                setForeground(new Color(180, 0, 0));
                            }
                            return this;
                        }
                    });
        }

        private void wireDragAndDrop() {
            new DropTarget(
                    list,
                    new java.awt.dnd.DropTargetAdapter() {
                        @SuppressWarnings("unchecked")
                        public void drop(DropTargetDropEvent dtde) {
                            try {
                                dtde.acceptDrop(DnDConstants.ACTION_COPY);
                                List<File> files =
                                        (List<File>)
                                                dtde.getTransferable()
                                                        .getTransferData(
                                                                DataFlavor.javaFileListFlavor);
                                for (File f : files) {
                                    if (f.isFile()) model.addElement(f);
                                }
                                dtde.dropComplete(true);
                                refreshState();
                            } catch (Exception ex) {
                                dtde.dropComplete(false);
                            }
                        }
                    });
        }

        // ---- Actions --------------------------------------------------

        private void chooseSounds() {
            JFileChooser fc = new JFileChooser();
            fc.setMultiSelectionEnabled(true);
            fc.setDialogTitle("Sounddateien w\u00e4hlen (8-bit 8-kHz RAW)");
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                for (File f : fc.getSelectedFiles()) {
                    model.addElement(f);
                }
                refreshState();
            }
        }

        private void chooseOutput() {
            JFileChooser fc = new JFileChooser();
            fc.setDialogTitle("Ausgabe-DSK speichern");
            fc.setFileFilter(new FileNameExtensionFilter("Amstrad Diskimage (*.dsk)", "dsk"));
            if (model.size() > 0) {
                fc.setSelectedFile(new File("disk.dsk"));
            }
            if (fc.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
                File f = fc.getSelectedFile();
                String path = f.getAbsolutePath();
                if (!path.toLowerCase().endsWith(".dsk")) {
                    path += ".dsk";
                }
                outputField.setText(path);
                refreshState();
            }
        }

        private void removeSelected() {
            int[] idx = list.getSelectedIndices();
            for (int i = idx.length - 1; i >= 0; --i) {
                model.remove(idx[i]);
            }
            refreshState();
        }

        private void move(int delta) {
            int[] idx = list.getSelectedIndices();
            if (idx.length != 1) return;
            int i = idx[0];
            int j = i + delta;
            if (j < 0 || j >= model.size()) return;
            File tmp = model.get(i);
            model.set(i, model.get(j));
            model.set(j, tmp);
            list.setSelectedIndex(j);
            refreshState();
        }

        // ---- Live validation -----------------------------------------

        private void refreshState() {
            int totalKb = 0;
            boolean anyTooBig = false;
            for (int i = 0; i < model.size(); ++i) {
                long sz = model.get(i).length();
                if (sz > MAX_FILE_BYTES) anyTooBig = true;
                totalKb += (int) Math.ceil(sz / 1024.0);
            }

            budgetLabel.setText(
                    "Belegung: "
                            + totalKb
                            + " / "
                            + MAX_TOTAL_KB
                            + " kB"
                            + "   \u2013   "
                            + model.size()
                            + " Sounddatei(en)");
            budgetLabel.setForeground(
                    (totalKb > MAX_TOTAL_KB || anyTooBig)
                            ? new Color(180, 0, 0)
                            : new Color(0, 120, 0));

            boolean haveFiles = model.size() > 0;
            boolean haveOut = !outputField.getText().trim().isEmpty();
            boolean ok = haveFiles && haveOut && totalKb <= MAX_TOTAL_KB && !anyTooBig;

            createButton.setEnabled(ok);

            if (!haveFiles) {
                setStatus("Bitte mindestens eine Sounddatei hinzuf\u00fcgen.", Color.GRAY);
            } else if (anyTooBig) {
                setStatus(
                        "Mindestens eine Datei \u00fcberschreitet 52 kB (53248 Bytes).",
                        new Color(180, 0, 0));
            } else if (totalKb > MAX_TOTAL_KB) {
                setStatus(
                        "Gesamtgr\u00f6\u00dfe \u00fcberschreitet das Limit von 352 kB.",
                        new Color(180, 0, 0));
            } else if (!haveOut) {
                setStatus("Bitte eine Ausgabedatei w\u00e4hlen.", Color.GRAY);
            } else {
                setStatus("Bereit. DSK kann erzeugt werden.", new Color(0, 120, 0));
            }

            boolean single = list.getSelectedIndices().length == 1;
            upButton.setEnabled(single);
            downButton.setEnabled(single);
            removeButton.setEnabled(list.getSelectedIndices().length > 0);
        }

        private void setStatus(String text, Color c) {
            statusLabel.setText(text);
            statusLabel.setForeground(c);
        }

        private void log(String s) {
            logArea.append(s + "\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
        }

        // ---- Build ----------------------------------------------------

        private void createDisk() {
            final File[] sounds = new File[model.size()];
            for (int i = 0; i < model.size(); ++i) sounds[i] = model.get(i);
            final File out = new File(outputField.getText().trim());

            createButton.setEnabled(false);
            log("---");
            log("Erzeuge DSK aus " + sounds.length + " Sounddatei(en) \u2026");

            try {
                byte[] image = buildDiskImage(sounds);
                FileOutputStream fos = new FileOutputStream(out);
                try {
                    fos.write(image, 0, 194816);
                } finally {
                    fos.close();
                }
                for (int i = 0; i < sounds.length; ++i) {
                    log(
                            "  \u2022 Sound "
                                    + (i + 1)
                                    + ": "
                                    + sounds[i].getName()
                                    + " ("
                                    + sounds[i].length()
                                    + " Bytes)");
                }
                log("Fertig: " + out.getAbsolutePath() + " (194816 Bytes)");
                setStatus("DSK erfolgreich erzeugt: " + out.getName(), new Color(0, 120, 0));
                JOptionPane.showMessageDialog(
                        this,
                        "DSK erfolgreich erzeugt:\n" + out.getAbsolutePath(),
                        "Fertig",
                        JOptionPane.INFORMATION_MESSAGE);
            } catch (Exception ex) {
                log("FEHLER: " + ex.getMessage());
                setStatus("Fehler beim Erzeugen der DSK.", new Color(180, 0, 0));
                JOptionPane.showMessageDialog(
                        this,
                        "Fehler beim Erzeugen der DSK:\n" + ex.getMessage(),
                        "Fehler",
                        JOptionPane.ERROR_MESSAGE);
            } finally {
                refreshState();
            }
        }
    }

    /** Tiny DocumentListener that runs a Runnable on any change. */
    static class SimpleDocListener implements javax.swing.event.DocumentListener {
        private final Runnable r;

        SimpleDocListener(Runnable r) {
            this.r = r;
        }

        public void insertUpdate(javax.swing.event.DocumentEvent e) {
            r.run();
        }

        public void removeUpdate(javax.swing.event.DocumentEvent e) {
            r.run();
        }

        public void changedUpdate(javax.swing.event.DocumentEvent e) {
            r.run();
        }
    }
}
