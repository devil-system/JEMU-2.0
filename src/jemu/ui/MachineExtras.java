/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Device configuration kept out of the Computer descriptor list.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import java.nio.file.Paths;
import javax.swing.*;
import jemu.core.device.Computer;
import jemu.system.cpc.*;
import jemu.system.amiga.*;
import jemu.system.msx2.MSX2;

/** Device configuration kept out of the Computer descriptor list. */
final class MachineExtras {
    private final EmulatorMenuHost host;
    private final JEMUMenuBar bar;

    MachineExtras(EmulatorMenuHost host, JEMUMenuBar bar) {
        this.host = host;
        this.bar = bar;
    }

    private interface Change {
        void run() throws Exception;
    }

    private void change(Computer c, Change action) {
        boolean resume = c.isRunning();
        c.stop();
        try {
            action.run();
        } catch (Exception e) {
            bar.error(e);
        } finally {
            if (resume) c.start();
            host.refreshDriveIndicators();
            bar.last = null;
            bar.refresh();
            host.focusDisplay();
        }
    }

    private void sizes(
            JMenu parent,
            String title,
            int[] sizes,
            int selected,
            Computer c,
            java.util.function.IntConsumer setter) {
        JMenu menu = new JMenu(title);
        ButtonGroup group = new ButtonGroup();
        for (int size : sizes) {
            String name =
                    size == 4160
                            ? "64 KB + 4 MB expansion"
                            : size == 0
                                    ? "None"
                                    : size >= 1024
                                            ? java.math.BigDecimal.valueOf(size)
                                                            .divide(
                                                                    java.math.BigDecimal.valueOf(
                                                                            1024))
                                                            .stripTrailingZeros()
                                                            .toPlainString()
                                                    + " MB"
                                            : size + " KB";
            if (title.equals("RAM configuration")) {
                name =
                        size >= 576
                                ? (size - 64) + " KB expansion (" + size + " KB total)"
                                : size + " KB total";
            }
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(name, size == selected);
            group.add(item);
            menu.add(item);
            item.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        setter.accept(size);
                                        Settings.set(
                                                "EXTRAS_"
                                                        + Computer.canonicalModelKey(c.getName())
                                                        + "_"
                                                        + title,
                                                Integer.toString(size));
                                    }));
        }
        parent.add(menu);
    }

    private void drives(
            JMenu parent,
            int count,
            int min,
            int max,
            Computer c,
            java.util.function.IntConsumer setter) {
        JMenu menu = new JMenu("Floppy drives");
        ButtonGroup group = new ButtonGroup();
        for (int n = min; n <= max; n++) {
            final int value = n;
            JRadioButtonMenuItem item =
                    new JRadioButtonMenuItem(n == 0 ? "None" : Integer.toString(n), n == count);
            group.add(item);
            menu.add(item);
            item.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        setter.accept(value);
                                        Settings.set(
                                                "EXTRAS_"
                                                        + Computer.canonicalModelKey(c.getName())
                                                        + "_DRIVES",
                                                Integer.toString(value));
                                    }));
        }
        parent.add(menu);
    }

    void populate(JMenu menu, Computer c) {
        if (c instanceof jemu.system.n64.N64) {
            jemu.system.n64.N64 n64 = (jemu.system.n64.N64) c;
            for (boolean save : new boolean[] {true, false}) {
                bar.item(
                        menu,
                        save ? "Save N64 state" : "Load N64 state",
                        () -> {
                            try {
                                java.nio.file.Path file = n64.statePath();
                                n64.state(file, save);
                                host.menuDisplay()
                                        .showMessage(
                                                10,
                                                10,
                                                save ? "N64 state saved" : "N64 state loaded",
                                                100);
                            } catch (Exception error) {
                                bar.error(error);
                            } finally {
                                host.focusDisplay();
                            }
                        });
            }
        }
        if (c.getTapeDeck() != null)
            bar.item(menu, "Cassette controls...", () -> TapeControlsDialog.show(c));
        if (jemu.tools.basic.BasicWorkbench.supports(c))
            bar.item(
                    menu,
                    "BASIC Workbench...",
                    () -> {
                        jemu.tools.basic.BasicWorkbench w =
                                new jemu.tools.basic.BasicWorkbench(
                                        host.menuComponent(), host::getComputer);
                        w.setVisible(true);
                    });
        CPCExtensions bus = null;
        if (c instanceof jemu.system.nc.NC) {
            jemu.system.nc.NC nc = (jemu.system.nc.NC) c;
            String cardSetting = "EXTRAS_" + Computer.canonicalModelKey(c.getName()) + "_PCCARD";
            bar.item(menu, "BBC BASIC (Function+B)", () -> change(c, () -> nc.launch('B')));
            bar.item(menu, "Boot memory card (Function+X)", () -> change(c, () -> nc.launch('X')));
            if (nc.enhanced)
                bar.item(menu, "Games (Function+G)", () -> change(c, () -> nc.launch('G')));
            bar.item(menu, "Power button (End)", () -> change(c, nc::powerButton));
            JMenu card = new JMenu("PCMCIA SRAM card");
            menu.add(card);
            bar.item(
                    card,
                    "Insert card image...",
                    () -> {
                        JFileChooser chooser = new JFileChooser(nc.getFilePath());
                        if (chooser.showOpenDialog(host.menuComponent())
                                == JFileChooser.APPROVE_OPTION)
                            change(
                                    c,
                                    () -> {
                                        nc.loadFile(0, chooser.getSelectedFile().getAbsolutePath());
                                        Settings.set(cardSetting, nc.getCardPath());
                                    });
                    });
            bar.item(
                    card,
                    "Create blank 1 MB card...",
                    () -> {
                        JFileChooser chooser = new JFileChooser(nc.getFilePath());
                        chooser.setSelectedFile(new java.io.File(nc.getFilePath(), "Memory.card"));
                        if (chooser.showSaveDialog(host.menuComponent())
                                == JFileChooser.APPROVE_OPTION)
                            change(
                                    c,
                                    () -> {
                                        nc.createCard(
                                                chooser.getSelectedFile().getAbsolutePath(), 1024);
                                        Settings.set(cardSetting, nc.getCardPath());
                                    });
                    });
            bar.item(
                    card,
                    "Card information...",
                    () ->
                            JOptionPane.showMessageDialog(
                                    host.menuComponent(),
                                    nc.getCardStatus(),
                                    "NC PCMCIA SRAM",
                                    JOptionPane.INFORMATION_MESSAGE));
            JCheckBoxMenuItem protect =
                    new JCheckBoxMenuItem("Write protected", nc.isCardProtected());
            protect.addActionListener(
                    e -> change(c, () -> nc.setCardProtected(protect.isSelected())));
            card.add(protect);
            bar.item(card, "Save changes now", () -> change(c, nc::flushStorage));
            bar.item(
                    card,
                    "Eject card",
                    () ->
                            change(
                                    c,
                                    () -> {
                                        String old = nc.getCardPath();
                                        nc.ejectCard();
                                        Settings.set(cardSetting, "");
                                        if (nc.getLastMediaPath().equals(old)) nc.forgetLastMedia();
                                    }));
            JCheckBoxMenuItem mouse =
                    new JCheckBoxMenuItem("Microsoft serial mouse", nc.isSerialMouseEnabled());
            mouse.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        nc.setSerialMouseEnabled(mouse.isSelected());
                                        Settings.setBoolean(
                                                "EXTRAS_"
                                                        + Computer.canonicalModelKey(c.getName())
                                                        + "_NCMOUSE",
                                                mouse.isSelected());
                                    }));
            menu.add(mouse);
            JCheckBoxMenuItem rtcHost =
                    new JCheckBoxMenuItem("RTC follows PC clock", nc.isRtcFollowingPC());
            rtcHost.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        nc.setRtcFollowingPC(rtcHost.isSelected());
                                        Settings.setBoolean(
                                                "EXTRAS_"
                                                        + Computer.canonicalModelKey(c.getName())
                                                        + "_NCRTCHOST",
                                                rtcHost.isSelected());
                                    }));
            menu.add(rtcHost);
            bar.item(menu, "Set RTC from PC clock", () -> change(c, nc::synchronizeClock));
            bar.item(menu, "Stop text transfer", () -> change(c, nc::stopAutoType));
            JCheckBoxMenuItem warp = new JCheckBoxMenuItem("Warp mode", nc.isWarpMode());
            warp.addActionListener(e -> change(c, () -> nc.setWarpMode(warp.isSelected())));
            menu.add(warp);
        } else if (c instanceof jemu.system.nkc.NKC) {
            jemu.system.nkc.NKC nkc = (jemu.system.nkc.NKC) c;
            bar.item(
                    menu,
                    "Start BASIC ROM (4000h; then press Shift+C)",
                    () -> change(c, () -> nkc.startROM(0x4000)));
            bar.item(menu, "Start GOSI ROM (2000h)", () -> change(c, () -> nkc.startROM(0x2000)));
            bar.item(
                    menu,
                    "Start assembler / debugger ROM (6000h)",
                    () -> change(c, () -> nkc.startROM(0x6000)));
            bar.item(menu, "Run loaded RAM program", () -> change(c, nkc::runLoadedProgram));
            bar.item(
                    menu,
                    "Raw BIN load address...",
                    () -> {
                        String value =
                                JOptionPane.showInputDialog(
                                        host.menuComponent(),
                                        "RAM load address (hexadecimal, 8000-FFFF)",
                                        String.format("%04X", nkc.getBinaryLoadAddress()));
                        if (value != null)
                            change(
                                    c,
                                    () ->
                                            nkc.setBinaryLoadAddress(
                                                    Integer.parseInt(
                                                            value.trim().replace("#", ""), 16)));
                    });
            bar.item(menu, "Stop text transfer", () -> change(c, nkc::stopAutoType));
            JCheckBoxMenuItem sound =
                    new JCheckBoxMenuItem("SOUND board (AY, ports 50h/51h)", nkc.isSoundEnabled());
            sound.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        nkc.setSoundEnabled(sound.isSelected());
                                        Settings.setBoolean(
                                                "EXTRAS_NKCZ80_NKCSOUND", sound.isSelected());
                                    }));
            menu.add(sound);
            JCheckBoxMenuItem warp = new JCheckBoxMenuItem("Warp mode", nkc.isWarpMode());
            warp.addActionListener(e -> change(c, () -> nkc.setWarpMode(warp.isSelected())));
            menu.add(warp);
            bar.item(
                    menu,
                    "IOE input switches...",
                    () -> {
                        JPanel panel = new JPanel(new java.awt.GridLayout(0, 4));
                        JCheckBox[] bits = new JCheckBox[16];
                        for (int i = 0; i < 16; i++) {
                            int port = i / 8, bit = i % 8;
                            bits[i] =
                                    new JCheckBox(
                                            String.format("%02Xh bit %d", 0x30 + port, bit),
                                            (nkc.getIOInput(port) & 1 << bit) != 0);
                            panel.add(bits[i]);
                        }
                        if (JOptionPane.showConfirmDialog(
                                        host.menuComponent(),
                                        panel,
                                        "NKC IOE inputs",
                                        JOptionPane.OK_CANCEL_OPTION)
                                == JOptionPane.OK_OPTION)
                            change(
                                    c,
                                    () -> {
                                        for (int port = 0; port < 2; port++) {
                                            int value = 0;
                                            for (int bit = 0; bit < 8; bit++)
                                                if (bits[port * 8 + bit].isSelected())
                                                    value |= 1 << bit;
                                            nkc.setIOInput(port, value);
                                        }
                                    });
                    });
            bar.item(
                    menu,
                    "IOE port status...",
                    () ->
                            JOptionPane.showMessageDialog(
                                    host.menuComponent(),
                                    nkc.getIOStatus(),
                                    "NKC IOE",
                                    JOptionPane.INFORMATION_MESSAGE));
            bar.item(
                    menu,
                    "Save CAS output recording...",
                    () -> {
                        JFileChooser chooser = new JFileChooser(nkc.getFilePath());
                        chooser.setSelectedFile(new java.io.File("NKC-recording.dat"));
                        if (chooser.showSaveDialog(host.menuComponent())
                                == JFileChooser.APPROVE_OPTION) {
                            java.io.File file = chooser.getSelectedFile();
                            if (!file.exists()
                                    || JOptionPane.showConfirmDialog(
                                                    host.menuComponent(),
                                                    "Replace " + file.getName() + "?",
                                                    "CAS recording",
                                                    JOptionPane.YES_NO_OPTION)
                                            == JOptionPane.YES_OPTION)
                                change(c, () -> nkc.saveCassetteRecording(file.getAbsolutePath()));
                        }
                    });
            bar.item(
                    menu,
                    "Printer output...",
                    () -> {
                        JTextArea text = new JTextArea(nkc.getPrinterText(), 24, 80);
                        text.setEditable(false);
                        JOptionPane.showMessageDialog(
                                host.menuComponent(),
                                new JScrollPane(text),
                                "NKC CENT",
                                JOptionPane.PLAIN_MESSAGE);
                    });
        } else if (c instanceof jemu.system.atom.Atom) {
            jemu.system.atom.Atom atom = (jemu.system.atom.Atom) c;
            sizes(
                    menu,
                    "RAM size",
                    new int[] {2, 12, 28, 38},
                    atom.getRamKB(),
                    c,
                    n -> {
                        atom.setRamKB(n);
                        atom.reset();
                    });
            JCheckBoxMenuItem colour = new JCheckBoxMenuItem("Atom colour board", atom.isColour());
            colour.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        atom.setColour(colour.isSelected());
                                        Settings.setBoolean(
                                                "EXTRAS_ATOM_COLOUR", colour.isSelected());
                                    }));
            menu.add(colour);
            JCheckBoxMenuItem disc =
                    new JCheckBoxMenuItem("Atom disc pack (8271)", atom.isDiskEnabled());
            disc.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        atom.setDiskEnabled(disc.isSelected());
                                        Settings.setBoolean("EXTRAS_ATOM_DISK", disc.isSelected());
                                        atom.reset();
                                    }));
            menu.add(disc);
            for (int i = 0; i < 2; i++) {
                final int drive = i;
                JMenu diskMenu = new JMenu("Atom drive " + i);
                bar.item(
                        diskMenu,
                        "Insert SSD disk...",
                        () -> {
                            JFileChooser chooser = new JFileChooser("system/atom/file");
                            chooser.setFileFilter(
                                    new javax.swing.filechooser.FileNameExtensionFilter(
                                            "Atom SSD disk", "ssd", "dsk"));
                            if (chooser.showOpenDialog(host.menuComponent())
                                    == JFileChooser.APPROVE_OPTION)
                                change(
                                        c,
                                        () ->
                                                c.loadMountedMedia(
                                                        "mountDisk",
                                                        drive,
                                                        chooser.getSelectedFile()
                                                                .getAbsolutePath()));
                        });
                bar.item(diskMenu, "New blank SSD", () -> change(c, () -> atom.newDisk(drive)));
                bar.item(
                        diskMenu,
                        "Save SSD as...",
                        () -> {
                            JFileChooser chooser = new JFileChooser("system/atom/file");
                            chooser.setSelectedFile(new java.io.File("ATOM.ssd"));
                            if (chooser.showSaveDialog(host.menuComponent())
                                    == JFileChooser.APPROVE_OPTION) {
                                java.io.File out = chooser.getSelectedFile();
                                if (!out.exists()
                                        || JOptionPane.showConfirmDialog(
                                                        host.menuComponent(),
                                                        "Replace " + out.getName() + "?",
                                                        "Save Atom disk",
                                                        JOptionPane.YES_NO_OPTION)
                                                == JOptionPane.YES_OPTION)
                                    change(c, () -> atom.saveDisk(drive, out.getAbsolutePath()));
                            }
                        });
                bar.item(
                        diskMenu,
                        "Eject disk",
                        () ->
                                change(
                                        c,
                                        () -> {
                                            atom.ejectDisk(drive);
                                            c.forgetMountedMedia("mountDisk", drive);
                                        }));
                menu.add(diskMenu);
            }
            bar.item(
                    menu,
                    "View printer output...",
                    () -> {
                        JTextArea text = new JTextArea(atom.getPrinterText(), 24, 80);
                        text.setEditable(false);
                        JOptionPane.showMessageDialog(
                                host.menuComponent(),
                                new JScrollPane(text),
                                "Atom printer output",
                                JOptionPane.PLAIN_MESSAGE);
                    });
        } else if (c instanceof jemu.system.lynx.Lynx) {
            jemu.system.lynx.Lynx lynx = (jemu.system.lynx.Lynx) c;
            JCheckBoxMenuItem interference =
                    new JCheckBoxMenuItem(
                            "Lynx video interference (experimental)",
                            lynx.isVideoInterferenceEnabled());
            interference.putClientProperty(
                    "jemu.option.source",
                    (java.util.function.BooleanSupplier) lynx::isVideoInterferenceEnabled);
            interference.setToolTipText(
                    "Off: stable frame output. On: raster output with CPU-access blanking. Does not alter CPU or RAM behavior.");
            interference.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        lynx.setVideoInterferenceEnabled(interference.isSelected());
                                        Settings.setBoolean(
                                                "EXTRAS_"
                                                        + Computer.canonicalModelKey(c.getName())
                                                        + "_VIDEOINTERFERENCE",
                                                lynx.isVideoInterferenceEnabled());
                                    }));
            menu.add(interference);
            bar.item(menu, "Start cassette recording", () -> change(c, lynx::startTapeRecording));
            bar.item(
                    menu,
                    "Save recording as WAV...",
                    () -> {
                        JFileChooser chooser = new JFileChooser("system/lynx/file");
                        chooser.setSelectedFile(new java.io.File("lynx-recording.wav"));
                        if (chooser.showSaveDialog(host.menuComponent())
                                == JFileChooser.APPROVE_OPTION)
                            change(
                                    c,
                                    () ->
                                            lynx.saveTapeRecording(
                                                    chooser.getSelectedFile().getAbsolutePath()));
                    });
            if (lynx.getModel() != 48)
                for (int i = 0; i < 2; i++) {
                    final int drive = i;
                    JMenu dm = new JMenu("Drive " + i);
                    bar.item(
                            dm,
                            "Insert LDF disk...",
                            () -> {
                                JFileChooser chooser = new JFileChooser("system/lynx/file");
                                chooser.setFileFilter(
                                        new javax.swing.filechooser.FileNameExtensionFilter(
                                                "Lynx disk (*.ldf)", "ldf"));
                                if (chooser.showOpenDialog(host.menuComponent())
                                        == JFileChooser.APPROVE_OPTION)
                                    change(
                                            c,
                                            () ->
                                                    c.loadMountedMedia(
                                                            "mountDisk",
                                                            drive,
                                                            chooser.getSelectedFile()
                                                                    .getAbsolutePath()));
                            });
                    bar.item(
                            dm,
                            "Eject disk",
                            () -> change(c, () -> lynx.getFloppyDrives()[drive].removeDisc()));
                    JCheckBoxMenuItem protect =
                            new JCheckBoxMenuItem(
                                    "Write protected",
                                    lynx.getFloppyDrives()[drive].isWriteProtected());
                    protect.addActionListener(
                            e ->
                                    change(
                                            c,
                                            () ->
                                                    lynx.getFloppyDrives()[drive].setWriteProtected(
                                                            protect.isSelected())));
                    dm.add(protect);
                    menu.add(dm);
                }
        } else if (c instanceof jemu.system.mz.MZ) {
            jemu.system.mz.MZ mz = (jemu.system.mz.MZ) c;
            if (mz.enhanced)
                sizes(
                        menu,
                        "Video RAM",
                        new int[] {16, 32},
                        mz.getVideoRamKB(),
                        c,
                        mz::setVideoRamKB);
            JCheckBoxMenuItem floppy =
                    new JCheckBoxMenuItem("MZ-1E05 floppy interface", mz.isFloppyEnabled());
            floppy.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        mz.setFloppyEnabled(floppy.isSelected());
                                        Settings.setBoolean(
                                                "EXTRAS_"
                                                        + Computer.canonicalModelKey(c.getName())
                                                        + "_MZFDC",
                                                floppy.isSelected());
                                        mz.reset();
                                    }));
            menu.add(floppy);
            if (mz.isFloppyEnabled()) drives(menu, mz.getDriveCount(), 1, 4, c, mz::setDriveCount);
            bar.item(menu, "Quick-load MZF machine code", () -> change(c, mz::quickLoadTape));
            JCheckBoxMenuItem warp = new JCheckBoxMenuItem("Warp mode", mz.isWarpMode());
            warp.addActionListener(e -> change(c, () -> mz.setWarpMode(warp.isSelected())));
            menu.add(warp);
            bar.item(
                    menu,
                    "Printer output...",
                    () -> {
                        JTextArea text = new JTextArea(mz.getPrinterText(), 24, 80);
                        text.setEditable(false);
                        JOptionPane.showMessageDialog(
                                host.menuComponent(),
                                new JScrollPane(text),
                                "MZ printer",
                                JOptionPane.PLAIN_MESSAGE);
                    });
        } else if (c instanceof jemu.system.mtx.MTX) {
            jemu.system.mtx.MTX mtx = (jemu.system.mtx.MTX) c;
            bar.item(
                    menu,
                    "View printer output...",
                    () -> {
                        JTextArea text = new JTextArea(mtx.getPrinterText(), 24, 80);
                        text.setEditable(false);
                        JOptionPane.showMessageDialog(
                                host.menuComponent(),
                                new JScrollPane(text),
                                "MTX Centronics output",
                                JOptionPane.PLAIN_MESSAGE);
                    });
        } else if (c instanceof jemu.system.ace.Ace) {
            jemu.system.ace.Ace ace = (jemu.system.ace.Ace) c;
            sizes(
                    menu,
                    "RAM size",
                    new int[] {3, 19, 35, 51},
                    ace.getRamKB(),
                    c,
                    n -> {
                        ace.setRamKB(n);
                        ace.reset();
                    });
        } else if (c instanceof jemu.system.einstein.Einstein) {
            jemu.system.einstein.Einstein einstein = (jemu.system.einstein.Einstein) c;
            bar.item(menu, "Boot drive 0 (Ctrl-Break)", () -> change(c, einstein::bootDisk));
            for (int i = 0; i < 4; i++) {
                final int drive = i;
                JMenu diskMenu = new JMenu("Drive " + i + (i < 2 ? " (3 inch)" : " (external)"));
                bar.item(
                        diskMenu,
                        "Insert disk...",
                        () -> {
                            JFileChooser chooser = new JFileChooser("system/einstein/file");
                            chooser.setFileFilter(
                                    new javax.swing.filechooser.FileNameExtensionFilter(
                                            "Einstein disk (*.dsk, *.img)", "dsk", "img"));
                            if (chooser.showOpenDialog(host.menuComponent())
                                    == JFileChooser.APPROVE_OPTION)
                                change(
                                        c,
                                        () ->
                                                c.loadMountedMedia(
                                                        "mountDisk",
                                                        drive,
                                                        chooser.getSelectedFile()
                                                                .getAbsolutePath()));
                        });
                bar.item(
                        diskMenu,
                        "Eject disk",
                        () -> change(c, () -> einstein.getFloppyDrives()[drive].removeDisc()));
                JCheckBoxMenuItem protect =
                        new JCheckBoxMenuItem(
                                "Write protected",
                                einstein.getFloppyDrives()[drive].isWriteProtected());
                protect.addActionListener(
                        e ->
                                change(
                                        c,
                                        () ->
                                                einstein.getFloppyDrives()[drive].setWriteProtected(
                                                        protect.isSelected())));
                diskMenu.add(protect);
                menu.add(diskMenu);
            }
            bar.item(
                    menu,
                    "View printer output...",
                    () -> {
                        JTextArea text = new JTextArea(einstein.getPrinterText(), 24, 80);
                        text.setEditable(false);
                        JOptionPane.showMessageDialog(
                                host.menuComponent(),
                                new JScrollPane(text),
                                "Einstein Centronics output",
                                JOptionPane.PLAIN_MESSAGE);
                    });
        } else if (c instanceof jemu.system.pcw.PCW) {
            jemu.system.pcw.PCW pcw = (jemu.system.pcw.PCW) c;
            JCheckBoxMenuItem plus =
                    new JCheckBoxMenuItem("PCW Plus colour video", pcw.isPcwPlusEnabled());
            plus.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        pcw.setPcwPlusEnabled(plus.isSelected());
                                        Settings.setBoolean("EXTRAS_PCW_PLUS", plus.isSelected());
                                    }));
            menu.add(plus);
            JCheckBoxMenuItem dkSound =
                    new JCheckBoxMenuItem("DK'Tronics AY sound", pcw.isDkSoundEnabled());
            dkSound.setToolTipText("Num Lock on: PCW keypad. Off: joystick 8/2/4/6, 0 or 5 fire.");
            dkSound.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        pcw.setDkSoundEnabled(dkSound.isSelected());
                                        Settings.setBoolean(
                                                "EXTRAS_PCW_DKSOUND", dkSound.isSelected());
                                    }));
            menu.add(dkSound);
        } else if (c instanceof jemu.system.z9001.Z9001) {
            jemu.system.z9001.Z9001 m = (jemu.system.z9001.Z9001) c;
            String prefix = "EXTRAS_" + Computer.canonicalModelKey(c.getName()) + "_";
            sizes(
                    menu,
                    "RAM size",
                    new int[] {16, 32, 48},
                    m.getRamKB(),
                    c,
                    n -> {
                        m.setRamKB(n);
                        m.reset();
                    });
            JCheckBoxMenuItem color = new JCheckBoxMenuItem("Colour module", m.isColor());
            color.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        m.setColor(color.isSelected());
                                        Settings.setBoolean(prefix + "COLOR", color.isSelected());
                                        m.reset();
                                    }));
            menu.add(color);
            if (!m.hasInternalBasic()) {
                JCheckBoxMenuItem basic =
                        new JCheckBoxMenuItem("BASIC ROM module (1986)", m.isBasicEnabled());
                basic.addActionListener(
                        e ->
                                change(
                                        c,
                                        () -> {
                                            m.setBasicModule(basic.isSelected());
                                            Settings.setBoolean(
                                                    prefix + "BASICROM", basic.isSelected());
                                            m.reset();
                                        }));
                menu.add(basic);
            }
            JMenuItem hardware =
                    new JMenuItem("U880 2.4576 MHz / CTC / 2 x PIO / 40-column display");
            hardware.setEnabled(false);
            menu.add(hardware);
        } else if (c instanceof jemu.system.a5105.A5105) {
            jemu.system.a5105.A5105 m = (jemu.system.a5105.A5105) c;
            sizes(
                    menu,
                    "Slot 3 RAM mapper",
                    new int[] {0, 128, 256, 512, 1024, 2048, 4096},
                    m.getMapperSizeKB(),
                    c,
                    n -> {
                        m.setMapperSizeKB(n);
                        m.reset();
                    });
            JCheckBoxMenuItem msxMouse =
                    new JCheckBoxMenuItem("MSX mouse (X7 / PIO 60h)", m.isMouseEnabled());
            msxMouse.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        m.setMouseEnabled(msxMouse.isSelected());
                                        Settings.setBoolean(
                                                "EXTRAS_"
                                                        + Computer.canonicalModelKey(c.getName())
                                                        + "_MSXMOUSE",
                                                msxMouse.isSelected());
                                    }));
            menu.add(msxMouse);
            JMenuItem base = new JMenuItem("64 KB onboard RAM (slot 2) / U82720 + VIS");
            base.setEnabled(false);
            menu.add(base);
            bar.item(
                    menu,
                    "Create SCPX disk from ZIP...",
                    () -> {
                        JFileChooser source = new JFileChooser(m.getFilePath());
                        source.setFileFilter(
                                new javax.swing.filechooser.FileNameExtensionFilter(
                                        "ZIP with SCPX files", "zip"));
                        if (source.showOpenDialog(host.menuComponent())
                                != JFileChooser.APPROVE_OPTION) return;
                        JFileChooser output = new JFileChooser(m.getFilePath());
                        output.setSelectedFile(
                                new java.io.File(
                                        m.getFilePath(),
                                        source.getSelectedFile()
                                                        .getName()
                                                        .replaceFirst("(?i)\\.zip$", "")
                                                + "-SCPX.dsk"));
                        output.setFileFilter(
                                new javax.swing.filechooser.FileNameExtensionFilter(
                                        "DSK image", "dsk"));
                        if (output.showSaveDialog(host.menuComponent())
                                != JFileChooser.APPROVE_OPTION) return;
                        change(
                                c,
                                () -> {
                                    byte[] disk =
                                            jemu.system.a5105.A5105DiskBuilder.fromZip(
                                                    source.getSelectedFile());
                                    java.nio.file.Files.write(
                                            output.getSelectedFile().toPath(),
                                            disk,
                                            java.nio.file.StandardOpenOption.CREATE_NEW);
                                    c.refreshFiles();
                                    JOptionPane.showMessageDialog(
                                            host.menuComponent(),
                                            "SCPX disk created:\n"
                                                    + output.getSelectedFile()
                                                    + "\nSelect it in Program or Load to insert it.");
                                });
                    });
        } else if (c instanceof jemu.system.riscpc.RiscPC) {
            jemu.system.riscpc.RiscPC machine = (jemu.system.riscpc.RiscPC) c;
            JMenuItem hardware =
                    new JMenuItem("ARM710 40 MHz / 32 MB RAM + 2 MB VRAM / RISC OS 3.71");
            hardware.setEnabled(false);
            menu.add(hardware);
            JCheckBoxMenuItem autoboot =
                    new JCheckBoxMenuItem("Autoboot to Desktop", machine.isDesktopAutoboot());
            autoboot.addActionListener(
                    e -> change(c, () -> machine.setDesktopAutoboot(autoboot.isSelected())));
            menu.add(autoboot);
            JMenu soundHardware = new JMenu("Sound hardware");
            ButtonGroup soundGroup = new ButtonGroup();
            String[] soundNames = {"8-bit VIDC DAC (legacy games)", "16-bit stereo upgrade"};
            for (int mode = 0; mode < 2; mode++) {
                final boolean linear = mode == 1;
                JRadioButtonMenuItem item =
                        new JRadioButtonMenuItem(
                                soundNames[mode], machine.isSound16Bit() == linear);
                soundGroup.add(item);
                soundHardware.add(item);
                item.setToolTipText(
                        "Restarts the Risc PC. Direct-DMA players such as Simon require the 8-bit DAC.");
                item.addActionListener(e -> change(c, () -> machine.setSound16Bit(linear)));
            }
            menu.add(soundHardware);
            JMenu screens = new JMenu("Monitor / startup mode");
            ButtonGroup screenGroup = new ButtonGroup();
            String[] profiles = {
                "TV: 640 x 256, 16 colours (MODE 12)",
                "VGA: 640 x 480, 256 colours (MODE 28)",
                "SVGA: 800 x 600, 16 colours (MODE 31)"
            };
            for (int profile = 0; profile < profiles.length; profile++) {
                final int selected = profile;
                JRadioButtonMenuItem item =
                        new JRadioButtonMenuItem(
                                profiles[profile], machine.getScreenProfile() == profile);
                screenGroup.add(item);
                screens.add(item);
                item.addActionListener(e -> change(c, () -> machine.setScreenProfile(selected)));
            }
            menu.add(screens);
            bar.item(
                    menu,
                    "Mount HDD0 image...",
                    () -> {
                        JFileChooser chooser = new JFileChooser("system/archimedes/file");
                        if (chooser.showOpenDialog(host.menuComponent())
                                == JFileChooser.APPROVE_OPTION)
                            change(
                                    c,
                                    () ->
                                            c.loadMountedMedia(
                                                    "mountHardDisk",
                                                    0,
                                                    chooser.getSelectedFile().getAbsolutePath()));
                    });
            bar.item(
                    menu,
                    "Eject HDD0",
                    () ->
                            change(
                                    c,
                                    () -> {
                                        machine.ejectHardDisk();
                                        c.forgetMountedMedia("mountHardDisk", 0);
                                    }));
            bar.item(
                    menu,
                    "Mount CD-ROM (ISO/CUE)...",
                    () -> {
                        JFileChooser chooser = new JFileChooser("system/archimedes/file");
                        chooser.setFileFilter(
                                new javax.swing.filechooser.FileNameExtensionFilter(
                                        "CD image", "iso", "cue"));
                        if (chooser.showOpenDialog(host.menuComponent())
                                == JFileChooser.APPROVE_OPTION)
                            change(
                                    c,
                                    () ->
                                            c.loadMountedMedia(
                                                    "mountCDROM",
                                                    0,
                                                    chooser.getSelectedFile().getAbsolutePath()));
                    });
            bar.item(
                    menu,
                    "Eject CD-ROM",
                    () ->
                            change(
                                    c,
                                    () -> {
                                        machine.ejectCDROM();
                                        c.forgetMountedMedia("mountCDROM", 0);
                                    }));
            for (int drive = 0; drive < 2; drive++) {
                final int slot = drive;
                bar.item(
                        menu,
                        "Mount floppy D" + drive + "...",
                        () -> {
                            JFileChooser chooser = new JFileChooser("system/archimedes/file");
                            if (chooser.showOpenDialog(host.menuComponent())
                                    == JFileChooser.APPROVE_OPTION)
                                change(
                                        c,
                                        () ->
                                                c.loadMountedMedia(
                                                        "mountFloppy",
                                                        slot,
                                                        chooser.getSelectedFile()
                                                                .getAbsolutePath()));
                        });
                bar.item(
                        menu,
                        "Eject floppy D" + drive,
                        () ->
                                change(
                                        c,
                                        () -> {
                                            machine.ejectFloppy(slot);
                                            c.forgetMountedMedia("mountFloppy", slot);
                                        }));
            }
        }
        if (c instanceof jemu.system.archimedes.Archimedes) {
            jemu.system.archimedes.Archimedes machine = (jemu.system.archimedes.Archimedes) c;
            JMenu joystick = new JMenu("Joystick (RTFM)");
            ButtonGroup joyGroup = new ButtonGroup();
            String[] joyNames = {"Disabled", "Numpad - port 1", "Numpad - port 2"};
            for (int port = 0; port < 3; port++) {
                final int selected = port;
                JRadioButtonMenuItem item =
                        new JRadioButtonMenuItem(joyNames[port], machine.getJoystickPort() == port);
                joyGroup.add(item);
                joystick.add(item);
                item.addActionListener(e -> change(c, () -> machine.setJoystickPort(selected)));
            }
            joystick.setToolTipText("8/2/4/6: directions; 7/9/1/3: diagonals; 0 or 5: fire");
            menu.add(joystick);
            JMenu rom = new JMenu("ROM configuration (restarts machine)");
            ButtonGroup group = new ButtonGroup();
            for (int version : new int[] {200, 311}) {
                JRadioButtonMenuItem choice =
                        new JRadioButtonMenuItem(
                                version == 200 ? "RISC OS 2.00" : "RISC OS 3.11",
                                machine.getROMVersion() == version);
                group.add(choice);
                rom.add(choice);
                choice.addActionListener(
                        e ->
                                change(
                                        c,
                                        () -> {
                                            machine.setROMVersion(version);
                                            Settings.set(
                                                    "EXTRAS_ARCHIMEDES_ROM",
                                                    Integer.toString(version));
                                        }));
            }
            menu.add(rom);
            JCheckBoxMenuItem autoboot =
                    new JCheckBoxMenuItem(
                            "Autoboot to Desktop (RISC OS "
                                    + (machine.getROMVersion() == 200 ? "2.00" : "3.11")
                                    + ")",
                            machine.isDesktopAutoboot());
            autoboot.addActionListener(
                    e -> change(c, () -> machine.setDesktopAutoboot(autoboot.isSelected())));
            menu.add(autoboot);
            bar.item(
                    menu,
                    "Mount hard-disc image...",
                    () -> {
                        JFileChooser chooser = new JFileChooser("RISC_ROMS/Discs");
                        chooser.setFileFilter(
                                new javax.swing.filechooser.FileNameExtensionFilter(
                                        "ADFS hard-disc images", "adf", "hdf", "img"));
                        if (chooser.showOpenDialog(host.menuComponent())
                                == JFileChooser.APPROVE_OPTION)
                            change(
                                    c,
                                    () ->
                                            c.loadMountedMedia(
                                                    "mountHardDisk",
                                                    0,
                                                    chooser.getSelectedFile().getAbsolutePath()));
                    });
            JMenuItem eject = new JMenuItem("Eject hard disc");
            eject.setEnabled(machine.getHardDiskPath() != null);
            eject.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        machine.ejectHardDisk();
                                        c.forgetMountedMedia("mountHardDisk", 0);
                                    }));
            menu.add(eject);
            bar.item(
                    menu,
                    "Mount CD-ROM image (RISC OS 3.11)...",
                    () -> {
                        JFileChooser chooser = new JFileChooser("RISC_ROMS/Discs");
                        chooser.setFileFilter(
                                new javax.swing.filechooser.FileNameExtensionFilter(
                                        "CD images (*.cue, *.iso, *.bin)", "cue", "iso", "bin"));
                        if (chooser.showOpenDialog(host.menuComponent())
                                == JFileChooser.APPROVE_OPTION)
                            change(
                                    c,
                                    () ->
                                            c.loadMountedMedia(
                                                    "mountCDROM",
                                                    0,
                                                    chooser.getSelectedFile().getAbsolutePath()));
                    });
            JMenuItem ejectCD = new JMenuItem("Eject CD-ROM");
            ejectCD.setEnabled(machine.getCDROMPath() != null);
            ejectCD.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        machine.ejectCDROM();
                                        c.forgetMountedMedia("mountCDROM", 0);
                                    }));
            menu.add(ejectCD);
        }
        if (c instanceof jemu.system.next.SpectrumNext) {
            JMenuItem ram = new JMenuItem("2 MB RAM (1792 KB application RAM)");
            ram.setEnabled(false);
            menu.add(ram);
            bar.item(
                    menu,
                    "Next SD card image...",
                    () -> {
                        JFileChooser chooser = new JFileChooser("system/next");
                        chooser.setFileFilter(
                                new javax.swing.filechooser.FileNameExtensionFilter(
                                        "SD image (*.img)", "img"));
                        if (chooser.showOpenDialog(host.menuComponent())
                                == JFileChooser.APPROVE_OPTION)
                            change(
                                    c,
                                    () ->
                                            c.loadFile(
                                                    0,
                                                    chooser.getSelectedFile().getAbsolutePath()));
                    });
        }
        if (c instanceof CPC) {
            CPC m = (CPC) c;
            sizes(
                    menu,
                    "RAM configuration",
                    new int[] {64, 128, 256, 576, 1088, 2112, 4160},
                    m.getRAMSizeKB(),
                    c,
                    m::setRAMSize);
            drives(menu, m.getDriveCount(), 0, 4, c, m::setDriveCount);
            bus = m.getExtensions();
            crtc(menu, c, m);
        } else if (c instanceof CPCPlus) {
            CPCPlus m = (CPCPlus) c;
            sizes(
                    menu,
                    "RAM configuration",
                    new int[] {64, 128, 256, 576, 1088, 2112, 4160},
                    m.getRAMSizeKB(),
                    c,
                    m::setRAMSize);
            if (m.hasFloppyController()) drives(menu, m.getDriveCount(), 0, 4, c, m::setDriveCount);
            bus = m.getExtensions();
            JMenu crtc = new JMenu("CRTC type");
            JMenuItem fixed = new JMenuItem("Type 3 (Plus ASIC)");
            fixed.setEnabled(false);
            crtc.add(fixed);
            menu.add(crtc);
        } else if (c instanceof MSX2) {
            MSX2 m = (MSX2) c;
            sizes(
                    menu,
                    "RAM mapper",
                    new int[] {128, 256, 512, 1024, 2048, 4096},
                    m.getRAMSizeKB(),
                    c,
                    n -> {
                        m.setRAMSize(n);
                        m.reset();
                    });
            if (m.hasFloppyController()) drives(menu, m.getDriveCount(), 0, 2, c, m::setDriveCount);
        } else if (c instanceof Amiga500) {
            Amiga500 m = (Amiga500) c;
            amiga(
                    menu,
                    c,
                    m.getChipRamSize(),
                    m.getSlowRamSize(),
                    m.getFastRamSize(),
                    (chip, slow, fast) -> m.configureRam(chip, slow, fast));
            drives(menu, m.getDriveCount(), 1, 4, c, m::setDriveCount);
            bar.item(
                    menu,
                    "Host folder (HOST:)...",
                    () -> change(c, () -> AmigaHostDirectoryDialog.show(c)));
        } else if (c instanceof Amiga1200) {
            Amiga1200 m = (Amiga1200) c;
            amiga(
                    menu,
                    c,
                    m.getChipRamSize(),
                    m.getSlowRamSize(),
                    m.getFastRamSize(),
                    (chip, slow, fast) -> m.configureRam(chip, slow, fast));
            drives(menu, m.getDriveCount(), 1, 4, c, m::setDriveCount);
            amigaAccelerator(menu, c, m);
            bar.item(
                    menu,
                    "Host folder (HOST:)...",
                    () -> change(c, () -> AmigaHostDirectoryDialog.show(c)));
        } else if (c instanceof jemu.system.vic20.VIC20) {
            jemu.system.vic20.VIC20 m = (jemu.system.vic20.VIC20) c;
            sizes(
                    menu,
                    "RAM expansion",
                    new int[] {0, 3, 8, 16, 24, 32, 35},
                    m.getRAMExpansion(),
                    c,
                    n -> {
                        m.setRAMExpansion(n);
                        m.reset();
                    });
            drives(menu, m.getDriveCount(), 0, 2, c, m::setDriveCount);
        } else if (c instanceof jemu.system.c64.C64) {
            jemu.system.c64.C64 m = (jemu.system.c64.C64) c;
            drives(menu, m.getDriveCount(), 0, 2, c, m::setDriveCount);
        } else if (c instanceof jemu.system.pet.PET) {
            jemu.system.pet.PET m = (jemu.system.pet.PET) c;
            sizes(
                    menu,
                    "RAM size",
                    new int[] {8, 16, 32},
                    m.getRamSize() / 1024,
                    c,
                    n -> m.setRamSize(n * 1024));
            choices(
                    menu,
                    "BASIC version",
                    new int[] {2, 4},
                    m.getRomVersion(),
                    c,
                    m::setRomVersion,
                    "");
            drives(menu, m.getDriveCount(), 0, 1, c, m::setDriveCount);
        } else if (c instanceof jemu.system.pc486.PC486) {
            jemu.system.pc486.PC486 m = (jemu.system.pc486.PC486) c;
            sizes(
                    menu,
                    "RAM size",
                    new int[] {1024, 2048, 4096, 8192, 16384, 32768, 65536, 131072},
                    m.getRAMSizeKB(),
                    c,
                    m::setRAMSizeKB);
            blockDecoderOption(menu, c, m);
            choices(
                    menu,
                    "CPU clock",
                    new int[] {20, 25, 33, 40, 50, 66},
                    m.getCPUClockMHz(),
                    c,
                    m::setCPUClockMHz,
                    " MHz");
            drives(menu, m.getDriveCount(), 0, 1, c, m::setDriveCount);
            bar.item(menu, "PC hardware...", m::showHardwareOptions);
            bar.item(menu, "Eject floppy (A:)", () -> change(c, m::ejectFloppy));
            bar.item(menu, "Eject CD-ROM", () -> change(c, m::ejectCdrom));
        } else if (c instanceof jemu.system.iie.AppleIIe) {
            jemu.system.iie.AppleIIe m = (jemu.system.iie.AppleIIe) c;
            drives(menu, m.getDriveCount(), 0, 2, c, m::setDriveCount);
        } else if (c instanceof jemu.system.vz.VZ) {
            jemu.system.vz.VZ m = (jemu.system.vz.VZ) c;
            JCheckBoxMenuItem snow = new JCheckBoxMenuItem("Video snow (F10)", m.isSnowEnabled());
            snow.putClientProperty(
                    "jemu.option.source", (java.util.function.BooleanSupplier) m::isSnowEnabled);
            snow.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        m.setSnowEnabled(snow.isSelected());
                                        Settings.setBoolean(
                                                "EXTRAS_"
                                                        + Computer.canonicalModelKey(c.getName())
                                                        + "_VIDEOSNOW",
                                                m.isSnowEnabled());
                                    }));
            menu.add(snow);
            drives(menu, m.getDriveCount(), 0, 2, c, m::setDriveCount);
        } else if (c instanceof jemu.system.enterprise.Enterprise) {
            jemu.system.enterprise.Enterprise m = (jemu.system.enterprise.Enterprise) c;
            sizes(
                    menu,
                    "RAM size",
                    new int[] {64, 128, 256, 512, 1024, 2048, 4096},
                    m.getRAMSizeKB(),
                    c,
                    m::setRAMSizeKB);
            drives(menu, m.getDriveCount(), 0, 4, c, m::setDriveCount);
        }
        if (bus != null) {
            bar.item(menu, "SID2CPC...", bar::openSID2CPC);
            rememberDirectory(c, bus);
            final CPCExtensions b = bus;
            JMenu expansion = new JMenu("CPC expansions");
            JCheckBoxMenuItem m4 = new JCheckBoxMenuItem("M4 Board", b.m4.isEnabled());
            m4.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        b.setM4Enabled(m4.isSelected());
                                        Settings.setBoolean(
                                                "EXTRAS_" + c.getName() + "_M4", m4.isSelected());
                                        if (m4.isSelected())
                                            Settings.setBoolean(
                                                    "EXTRAS_" + c.getName() + "_CPCDOS", false);
                                        c.reset();
                                    }));
            expansion.add(m4);
            JCheckBoxMenuItem dos = new JCheckBoxMenuItem("CPCDOS", b.cpcDos.isEnabled());
            dos.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        b.setCPCDosEnabled(dos.isSelected());
                                        Settings.setBoolean(
                                                "EXTRAS_" + c.getName() + "_CPCDOS",
                                                dos.isSelected());
                                        if (dos.isSelected())
                                            Settings.setBoolean(
                                                    "EXTRAS_" + c.getName() + "_M4", false);
                                        c.reset();
                                    }));
            expansion.add(dos);
            bar.item(
                    expansion,
                    "CPCDOS storage folder...",
                    () -> {
                        JFileChooser chooser =
                                new JFileChooser(
                                        b.cpcDos.getRoot() == null
                                                ? null
                                                : b.cpcDos.getRoot().toFile());
                        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
                        if (chooser.showOpenDialog(host.menuComponent())
                                == JFileChooser.APPROVE_OPTION)
                            change(
                                    c,
                                    () -> {
                                        b.cpcDos.mount(chooser.getSelectedFile().toPath());
                                        b.setCPCDosEnabled(true);
                                        Settings.set(
                                                "EXTRAS_" + c.getName() + "_CPCDOSROOT",
                                                chooser.getSelectedFile().getAbsolutePath());
                                        Settings.setBoolean(
                                                "EXTRAS_" + c.getName() + "_CPCDOS", true);
                                        Settings.setBoolean("EXTRAS_" + c.getName() + "_M4", false);
                                        c.reset();
                                    });
                    });
            bar.item(
                    expansion,
                    "M4 storage folder...",
                    () -> {
                        JFileChooser chooser =
                                new JFileChooser(
                                        b.m4.getRoot() == null ? null : b.m4.getRoot().toFile());
                        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
                        if (chooser.showOpenDialog(host.menuComponent())
                                == JFileChooser.APPROVE_OPTION)
                            change(
                                    c,
                                    () -> {
                                        b.m4.mount(chooser.getSelectedFile().toPath());
                                        b.setM4Enabled(true);
                                        Settings.set(
                                                "EXTRAS_" + c.getName() + "_M4ROOT",
                                                chooser.getSelectedFile().getAbsolutePath());
                                        Settings.setBoolean("EXTRAS_" + c.getName() + "_M4", true);
                                        Settings.setBoolean(
                                                "EXTRAS_" + c.getName() + "_CPCDOS", false);
                                        c.reset();
                                    });
                    });
            bar.item(
                    expansion,
                    "M4 raw SD image...",
                    () -> {
                        JFileChooser chooser = new JFileChooser();
                        if (chooser.showOpenDialog(host.menuComponent())
                                == JFileChooser.APPROVE_OPTION)
                            change(c, () -> b.m4.mountCard(chooser.getSelectedFile().toPath()));
                    });
            bar.item(
                    expansion,
                    "HDD sounds...",
                    () -> {
                        String prefix = "EXTRAS_" + Computer.canonicalModelKey(c.getName()) + "_";
                        JOptionPane.showMessageDialog(
                                host.menuComponent(),
                                b.storageSound.controls(
                                        () -> {
                                            Settings.setBoolean(
                                                    prefix + "HDDSOUND",
                                                    b.storageSound.isEnabled());
                                            Settings.set(
                                                    prefix + "HDDSEEK",
                                                    Integer.toString(
                                                            b.storageSound.getSeekVolume()));
                                            Settings.set(
                                                    prefix + "HDDMOTOR",
                                                    Integer.toString(
                                                            b.storageSound.getMotorVolume()));
                                        }),
                                "M4 / CPCDOS HDD sounds",
                                JOptionPane.PLAIN_MESSAGE);
                    });
            JCheckBoxMenuItem network =
                    new JCheckBoxMenuItem("M4 TCP/UDP/DNS networking", b.m4.isNetworkEnabled());
            network.addActionListener(
                    e -> change(c, () -> b.m4.setNetworkEnabled(network.isSelected())));
            expansion.add(network);
            JCheckBoxMenuItem v = new JCheckBoxMenuItem("V9990 PowerGraph", b.v9990.isEnabled());
            v.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        b.v9990.setEnabled(v.isSelected());
                                        Settings.setBoolean(
                                                "EXTRAS_" + c.getName() + "_V9990", v.isSelected());
                                    }));
            expansion.add(v);
            JCheckBoxMenuItem stretched =
                    new JCheckBoxMenuItem("V9990 stretched (bilinear)", b.isV9990Stretched());
            stretched.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        b.setV9990Stretched(stretched.isSelected());
                                        Settings.setBoolean(
                                                "EXTRAS_" + c.getName() + "_V9990STRETCHED",
                                                stretched.isSelected());
                                    }));
            expansion.add(stretched);
            JMenu output = new JMenu("Display output");
            ButtonGroup outputs = new ButtonGroup();
            String[] labels = {"Automatic", "CPC monitor", "V9990 monitor"};
            CPCExtensions.DisplaySource[] sources = CPCExtensions.DisplaySource.values();
            for (int i = 0; i < sources.length; i++) {
                final CPCExtensions.DisplaySource source = sources[i];
                JRadioButtonMenuItem choice =
                        new JRadioButtonMenuItem(labels[i], b.getDisplaySource() == source);
                outputs.add(choice);
                output.add(choice);
                choice.addActionListener(
                        e ->
                                change(
                                        c,
                                        () -> {
                                            b.setDisplaySource(source);
                                            Settings.set(
                                                    "EXTRAS_" + c.getName() + "_DISPLAY",
                                                    source.name());
                                        }));
            }
            expansion.add(output);
            JMenu audio = new JMenu("Printer / DAC expansion");
            ButtonGroup dacModes = new ButtonGroup();
            String[] dacLabels = {
                "None", "DigiBlaster", "AmDrum", "Text printer", "Matrix printer"
            };
            CPCDac.Mode[] modes = CPCDac.Mode.values();
            for (int i = 0; i < modes.length; i++) {
                final CPCDac.Mode mode = modes[i];
                JRadioButtonMenuItem choice =
                        new JRadioButtonMenuItem(dacLabels[i], b.dac.getMode() == mode);
                dacModes.add(choice);
                audio.add(choice);
                choice.addActionListener(
                        e ->
                                change(
                                        c,
                                        () -> {
                                            b.dac.setMode(mode);
                                            Settings.set(
                                                    "EXTRAS_" + c.getName() + "_DAC", mode.name());
                                        }));
            }
            expansion.add(audio);
            JMenu speech = new JMenu("Speech synthesizer");
            ButtonGroup speechModes = new ButtonGroup();
            String[] speechLabels = {"None", "Amstrad SSA-1", "DK'Tronics (Speech ROM 5)"};
            CPCSpeech.Mode[] speechValues = CPCSpeech.Mode.values();
            for (int i = 0; i < speechValues.length; i++) {
                final CPCSpeech.Mode mode = speechValues[i];
                JRadioButtonMenuItem choice =
                        new JRadioButtonMenuItem(speechLabels[i], b.speech.getMode() == mode);
                speechModes.add(choice);
                speech.add(choice);
                choice.addActionListener(
                        e ->
                                change(
                                        c,
                                        () -> {
                                            b.setSpeechMode(mode);
                                            Settings.set(
                                                    "EXTRAS_" + c.getName() + "_SPEECH",
                                                    mode.name());
                                            c.reset();
                                        }));
            }
            speech.addSeparator();
            JMenu speechVolume = new JMenu("Volume");
            ButtonGroup speechLevels = new ButtonGroup();
            for (int level : new int[] {0, 25, 50, 75, 100, 150, 200}) {
                final int volume = level;
                JRadioButtonMenuItem choice =
                        new JRadioButtonMenuItem(level + "%", b.speech.getVolume() == level);
                speechLevels.add(choice);
                speechVolume.add(choice);
                choice.addActionListener(
                        e ->
                                change(
                                        c,
                                        () -> {
                                            b.speech.setVolume(volume);
                                            Settings.set(
                                                    "EXTRAS_"
                                                            + Computer.canonicalModelKey(
                                                                    c.getName())
                                                            + "_SPEECHVOLUME",
                                                    Integer.toString(volume));
                                        }));
            }
            speech.add(speechVolume);
            JMenu speechRate = new JMenu("Tempo / pitch");
            ButtonGroup speechRates = new ButtonGroup();
            for (int level : new int[] {50, 75, 80, 85, 90, 95, 100, 105, 110, 125}) {
                final int rate = level;
                JRadioButtonMenuItem choice =
                        new JRadioButtonMenuItem(
                                level == 100 ? "100% (unadjusted)" : level + "%",
                                b.speech.getRatePercent() == level);
                speechRates.add(choice);
                speechRate.add(choice);
                choice.addActionListener(
                        e ->
                                change(
                                        c,
                                        () -> {
                                            b.speech.setRatePercent(rate);
                                            Settings.set(
                                                    "EXTRAS_"
                                                            + Computer.canonicalModelKey(
                                                                    c.getName())
                                                            + "_SPEECHRATE",
                                                    Integer.toString(rate));
                                        }));
            }
            speech.add(speechRate);
            expansion.add(speech);
            bar.item(
                    expansion,
                    "Printer output...",
                    () -> CPCPrinterWindow.show(host.menuComponent(), b.dac));
            JCheckBoxMenuItem mouse =
                    new JCheckBoxMenuItem("SYMBiFACE II mouse", b.sf2.isMouseEnabled());
            mouse.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        b.sf2.setMouseEnabled(mouse.isSelected());
                                        Settings.setBoolean(
                                                "EXTRAS_" + c.getName() + "_SF2MOUSE",
                                                mouse.isSelected());
                                    }));
            expansion.add(mouse);
            JCheckBoxMenuItem rtc = new JCheckBoxMenuItem("SYMBiFACE II RTC", b.sf2.isRtcEnabled());
            rtc.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        b.sf2.setRtcEnabled(rtc.isSelected());
                                        Settings.setBoolean(
                                                "EXTRAS_" + c.getName() + "_SF2RTC",
                                                rtc.isSelected());
                                    }));
            expansion.add(rtc);
            menu.add(expansion);
        }
        if (menu.getItemCount() > 0) menu.addSeparator();
    }

    private void blockDecoderOption(JMenu parent, Computer c, jemu.system.pc486.PC486 pc) {
        JCheckBoxMenuItem item =
                new JCheckBoxMenuItem("Experimental block decoder", pc.isBlockDecoderEnabled());
        item.setToolTipText(
                "Prototype: currently slower in measured tests. Requires standard CPU timing.");
        item.setEnabled(!pc.isExperimentalCpuTimingEnabled());
        parent.add(item);
        item.addActionListener(
                e ->
                        change(
                                c,
                                () -> {
                                    pc.setBlockDecoderEnabled(item.isSelected());
                                    Settings.setBoolean(
                                            "EXTRAS_"
                                                    + Computer.canonicalModelKey(c.getName())
                                                    + "_BLOCKDECODER",
                                            item.isSelected());
                                }));
    }

    private void choices(
            JMenu parent,
            String title,
            int[] values,
            int selected,
            Computer c,
            java.util.function.IntConsumer setter,
            String suffix) {
        JMenu menu = new JMenu(title);
        ButtonGroup group = new ButtonGroup();
        for (int v : values) {
            JRadioButtonMenuItem item =
                    new JRadioButtonMenuItem(
                            title.equals("DD20 floppy controller")
                                    ? (v == 0 ? "None" : "DD20 (2 drives)")
                                    : v + suffix,
                            v == selected);
            group.add(item);
            menu.add(item);
            item.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        setter.accept(v);
                                        Settings.set(
                                                "EXTRAS_"
                                                        + Computer.canonicalModelKey(c.getName())
                                                        + "_"
                                                        + title,
                                                Integer.toString(v));
                                    }));
        }
        parent.add(menu);
    }

    private void crtc(JMenu parent, Computer c, CPC machine) {
        JMenu menu = new JMenu("CRTC type");
        ButtonGroup group = new ButtonGroup();
        String[] names = {"Type 0 (HD6845S)", "Type 1 (UM6845R)"};
        for (int i = 0; i < names.length; i++) {
            final int type = i;
            JRadioButtonMenuItem choice =
                    new JRadioButtonMenuItem(names[i], machine.getCRTCType() == type);
            group.add(choice);
            menu.add(choice);
            choice.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        machine.setCRTCType(type);
                                        Settings.set(
                                                "EXTRAS_" + c.getName() + "_CRTC",
                                                Integer.toString(type));
                                        c.reset();
                                    }));
        }
        parent.add(menu);
    }

    private static void rememberDirectory(Computer c, CPCExtensions bus) {
        bus.cpcDos.setDirectoryChangeListener(
                () -> {
                    if (bus.cpcDos.getRoot() == null) return;
                    String prefix = "EXTRAS_" + Computer.canonicalModelKey(c.getName()) + "_";
                    Settings.set(prefix + "CPCDOSCWDROOT", bus.cpcDos.getRoot().toString());
                    Settings.set(prefix + "CPCDOSCWD", bus.cpcDos.getCurrentDirectory());
                });
    }

    static void restore(Computer c) {
        String prefix = "EXTRAS_" + Computer.canonicalModelKey(c.getName()) + "_";
        boolean saved = false;
        for (String key :
                new String[] {
                    "NCRTCHOST",
                    "NCMOUSE",
                    "PCCARD",
                    "NKCSOUND",
                    "MZFDC",
                    "Video RAM",
                    "VIDEOINTERFERENCE",
                    "VIDEOSNOW",
                    "RAM size",
                    "RAM expansion",
                    "CPUMODEL",
                    "EXPERIMENTALCPU",
                    "CPU clock",
                    "BASIC version",
                    "DD20 floppy controller",
                    "RAM configuration",
                    "RAM mapper",
                    "Slot 3 RAM mapper",
                    "MSXMOUSE",
                    "COLOR",
                    "BASICROM",
                    "DRIVES",
                    "Chip RAM",
                    "Slow RAM",
                    "Fast RAM",
                    "HOSTFOLDER",
                    "CPU accelerator",
                    "M4",
                    "M4ROOT",
                    "V9990",
                    "DISPLAY",
                    "SF2MOUSE",
                    "SF2RTC",
                    "CPCDOS",
                    "CPCDOSROOT",
                    "CPCDOSCWD",
                    "DAC",
                    "SPEECH",
                    "SPEECHVOLUME",
                    "SPEECHRATE",
                    "V9990STRETCHED",
                    "CRTC",
                    "HDDSOUND",
                    "HDDSEEK",
                    "HDDMOTOR"
                }) if (!Settings.get(prefix + key, "").isEmpty()) saved = true;
        if (!saved) return;
        try {
            int ram = Settings.getInt(prefix + "RAM configuration", -1),
                    drives = Settings.getInt(prefix + "DRIVES", -1);
            if (ram == 512) {
                ram = 576;
                Settings.set(prefix + "RAM configuration", "576");
            }
            CPCExtensions bus = null;
            if (c instanceof jemu.system.nc.NC) {
                ((jemu.system.nc.NC) c)
                        .setRtcFollowingPC(Settings.getBoolean(prefix + "NCRTCHOST", true));
                ((jemu.system.nc.NC) c)
                        .setSerialMouseEnabled(Settings.getBoolean(prefix + "NCMOUSE", true));
                String cardPath = Settings.get(prefix + "PCCARD", "");
                if (!cardPath.isEmpty() && java.nio.file.Files.isRegularFile(Paths.get(cardPath)))
                    ((jemu.system.nc.NC) c).mountCard(cardPath);
            } else if (c instanceof jemu.system.nkc.NKC)
                ((jemu.system.nkc.NKC) c)
                        .setSoundEnabled(Settings.getBoolean(prefix + "NKCSOUND", true));
            if (c instanceof jemu.system.mz.MZ) {
                jemu.system.mz.MZ m = (jemu.system.mz.MZ) c;
                m.setVideoRamKB(Settings.getInt(prefix + "Video RAM", 16));
                m.setFloppyEnabled(Settings.getBoolean(prefix + "MZFDC", false));
                if (drives > 0) m.setDriveCount(drives);
            } else if (c instanceof jemu.system.lynx.Lynx) {
                ((jemu.system.lynx.Lynx) c)
                        .setVideoInterferenceEnabled(
                                Settings.getBoolean(prefix + "VIDEOINTERFERENCE", false));
            } else if (c instanceof jemu.system.z9001.Z9001) {
                jemu.system.z9001.Z9001 m = (jemu.system.z9001.Z9001) c;
                m.setRamKB(Settings.getInt(prefix + "RAM size", 16));
                m.setColor(Settings.getBoolean(prefix + "COLOR", true));
                m.setBasicModule(Settings.getBoolean(prefix + "BASICROM", false));
            } else if (c instanceof jemu.system.a5105.A5105) {
                jemu.system.a5105.A5105 m = (jemu.system.a5105.A5105) c;
                m.setMapperSizeKB(Settings.getInt(prefix + "Slot 3 RAM mapper", 0));
                m.setMouseEnabled(Settings.getBoolean(prefix + "MSXMOUSE", true));
            } else if (c instanceof CPC) {
                CPC m = (CPC) c;
                int type = Settings.getInt(prefix + "CRTC", -1);
                if (type >= 0) m.setCRTCType(type);
                if (ram > 0) m.setRAMSize(ram);
                if (drives >= 0) m.setDriveCount(drives);
                bus = m.getExtensions();
            } else if (c instanceof CPCPlus) {
                CPCPlus m = (CPCPlus) c;
                if (ram > 0) m.setRAMSize(ram);
                if (drives >= 0 && m.hasFloppyController()) m.setDriveCount(drives);
                bus = m.getExtensions();
            } else if (c instanceof MSX2) {
                MSX2 m = (MSX2) c;
                int r = Settings.getInt(prefix + "RAM mapper", -1);
                if (r > 0) m.setRAMSize(r);
                if (drives >= 0 && m.hasFloppyController()) m.setDriveCount(drives);
            } else if (c instanceof Amiga500) {
                Amiga500 m = (Amiga500) c;
                AmigaHostDirectory.configure(m, Settings.get(prefix + "HOSTFOLDER", ""));
                m.configureRam(
                        Settings.getInt(prefix + "Chip RAM", m.getChipRamSize() / 1024) * 1024,
                        Settings.getInt(prefix + "Slow RAM", m.getSlowRamSize() / 1024) * 1024,
                        Settings.getInt(prefix + "Fast RAM", m.getFastRamSize() / 1024) * 1024);
                if (drives >= 1) m.setDriveCount(drives);
            } else if (c instanceof Amiga1200) {
                Amiga1200 m = (Amiga1200) c;
                m.setCpuModel(Settings.getInt(prefix + "CPUMODEL", m.getCpuModel()));
                AmigaHostDirectory.configure(m, Settings.get(prefix + "HOSTFOLDER", ""));
                m.setCpuClockMultiplier(Settings.getInt(prefix + "CPU accelerator", 1));
                m.configureRam(
                        Settings.getInt(prefix + "Chip RAM", m.getChipRamSize() / 1024) * 1024,
                        Settings.getInt(prefix + "Slow RAM", m.getSlowRamSize() / 1024) * 1024,
                        Settings.getInt(prefix + "Fast RAM", m.getFastRamSize() / 1024) * 1024);
                if (drives >= 1) m.setDriveCount(drives);
            } else if (c instanceof jemu.system.vic20.VIC20) {
                jemu.system.vic20.VIC20 m = (jemu.system.vic20.VIC20) c;
                m.setRAMExpansion(Settings.getInt(prefix + "RAM expansion", m.getRAMExpansion()));
                if (drives >= 0) m.setDriveCount(drives);
            } else if (c instanceof jemu.system.c64.C64) {
                if (drives >= 0) ((jemu.system.c64.C64) c).setDriveCount(drives);
            } else if (c instanceof jemu.system.pet.PET) {
                jemu.system.pet.PET m = (jemu.system.pet.PET) c;
                m.setRamSize(Settings.getInt(prefix + "RAM size", m.getRamSize() / 1024) * 1024);
                int v = Settings.getInt(prefix + "BASIC version", m.getRomVersion());
                if (v != m.getRomVersion()) m.setRomVersion(v);
                if (drives >= 0) m.setDriveCount(drives);
            } else if (c instanceof jemu.system.pc486.PC486) {
                jemu.system.pc486.PC486 m = (jemu.system.pc486.PC486) c;
                m.setRAMSizeKB(Settings.getInt(prefix + "RAM size", m.getRAMSizeKB()));
                m.setCPUClockMHz(Settings.getInt(prefix + "CPU clock", m.getCPUClockMHz()));
                m.setBlockDecoderEnabled(
                        Settings.getBoolean(prefix + "BLOCKDECODER", m.isBlockDecoderEnabled()));
                if (drives >= 0) m.setDriveCount(drives);
            } else if (c instanceof jemu.system.iie.AppleIIe) {
                if (drives >= 0) ((jemu.system.iie.AppleIIe) c).setDriveCount(drives);
            } else if (c instanceof jemu.system.vz.VZ) {
                jemu.system.vz.VZ m = (jemu.system.vz.VZ) c;
                m.setSnowEnabled(Settings.getBoolean(prefix + "VIDEOSNOW", m.isSnowEnabled()));
                if (drives >= 0) m.setDriveCount(drives);
            } else if (c instanceof jemu.system.enterprise.Enterprise) {
                jemu.system.enterprise.Enterprise m = (jemu.system.enterprise.Enterprise) c;
                m.setRAMSizeKB(Settings.getInt(prefix + "RAM size", m.getRAMSizeKB()));
                if (drives >= 0) m.setDriveCount(drives);
            }
            if (bus != null) {
                bus.speech.setRatePercent(
                        Math.max(50, Math.min(125, Settings.getInt(prefix + "SPEECHRATE", 100))));
                bus.speech.setVolume(
                        Math.max(0, Math.min(200, Settings.getInt(prefix + "SPEECHVOLUME", 100))));
                try {
                    bus.setSpeechMode(
                            CPCSpeech.Mode.valueOf(Settings.get(prefix + "SPEECH", "NONE")));
                } catch (IllegalArgumentException ignored) {
                }
                bus.storageSound.configure(
                        Settings.getBoolean(prefix + "HDDSOUND", true),
                        Settings.getInt(prefix + "HDDSEEK", 25),
                        Settings.getInt(prefix + "HDDMOTOR", 8));
                try {
                    bus.dac.setMode(CPCDac.Mode.valueOf(Settings.get(prefix + "DAC", "NONE")));
                } catch (IllegalArgumentException ignored) {
                }
                bus.sf2.setMouseEnabled(Settings.getBoolean(prefix + "SF2MOUSE", false));
                bus.sf2.setRtcEnabled(Settings.getBoolean(prefix + "SF2RTC", false));
                String folder = Settings.get(prefix + "M4ROOT", "");
                if (!folder.isEmpty()) bus.m4.mount(Paths.get(folder));
                if (Settings.getBoolean(prefix + "M4", false)) bus.setM4Enabled(true);
                String dosFolder = Settings.get(prefix + "CPCDOSROOT", "");
                if (!dosFolder.isEmpty()) bus.cpcDos.mount(Paths.get(dosFolder));
                if (Settings.getBoolean(prefix + "CPCDOS", false)) bus.setCPCDosEnabled(true);
                bus.cpcDos.restoreDirectory(
                        Settings.get(prefix + "CPCDOSCWD", "/"),
                        Settings.get(prefix + "CPCDOSCWDROOT", ""));
                rememberDirectory(c, bus);
                bus.v9990.setEnabled(Settings.getBoolean(prefix + "V9990", false));
                bus.setV9990Stretched(Settings.getBoolean(prefix + "V9990STRETCHED", false));
                try {
                    bus.setDisplaySource(
                            CPCExtensions.DisplaySource.valueOf(
                                    Settings.get(prefix + "DISPLAY", "AUTOMATIC")));
                } catch (IllegalArgumentException ignored) {
                }
            }
            c.reset();
        } catch (Exception e) {
            System.err.println("Machine extras: " + e.getMessage());
        }
    }

    private void amigaAccelerator(JMenu parent, Computer c, Amiga1200 machine) {
        JMenu cpuMenu = new JMenu("CPU (resets Amiga)");
        ButtonGroup cpuGroup = new ButtonGroup();
        for (int model : new int[] {68020, 68030, 68040}) {
            JRadioButtonMenuItem item =
                    new JRadioButtonMenuItem(
                            model == 68020
                                    ? "68020 (standard)"
                                    : model == 68030
                                            ? "68030 (development; no external FPU)"
                                            : "68040 (development; integrated FPU)",
                            machine.getCpuModel() == model);
            cpuGroup.add(item);
            cpuMenu.add(item);
            item.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        machine.setCpuModel(model);
                                        Settings.set(
                                                "EXTRAS_"
                                                        + Computer.canonicalModelKey(c.getName())
                                                        + "_CPUMODEL",
                                                Integer.toString(model));
                                    }));
        }
        parent.add(cpuMenu);
        JMenu menu = new JMenu("CPU accelerator (" + machine.getCpuModel() + ")");
        ButtonGroup group = new ButtonGroup();
        int[] multipliers = {1, 2, 4, 8};
        String[] names = {
            "Off - 14.19 MHz (standard)", "2x - 28.38 MHz", "4x - 56.75 MHz", "8x - 113.50 MHz"
        };
        menu.setToolTipText(
                "Faster CPU; chipset and audio keep their original clock. Fast RAM recommended.");
        for (int i = 0; i < multipliers.length; i++) {
            final int multiplier = multipliers[i];
            JRadioButtonMenuItem item =
                    new JRadioButtonMenuItem(
                            names[i], machine.getCpuClockMultiplier() == multiplier);
            group.add(item);
            menu.add(item);
            item.addActionListener(
                    e ->
                            change(
                                    c,
                                    () -> {
                                        machine.setCpuClockMultiplier(multiplier);
                                        Settings.set(
                                                "EXTRAS_"
                                                        + Computer.canonicalModelKey(c.getName())
                                                        + "_CPU accelerator",
                                                Integer.toString(multiplier));
                                    }));
        }
        parent.add(menu);
    }

    private interface Ram {
        void set(int chip, int slow, int fast);
    }

    private void amiga(JMenu menu, Computer c, int chip, int slow, int fast, Ram setter) {
        int preferredFast =
                chip > 2 * 1024 * 1024
                        ? Settings.getInt(
                                        "EXTRAS_"
                                                + Computer.canonicalModelKey(c.getName())
                                                + "_Fast RAM",
                                        0)
                                * 1024
                        : fast;
        sizes(
                menu,
                "Chip RAM",
                c instanceof Amiga1200
                        ? new int[] {512, 1024, 1536, 2048, 4096, 8192}
                        : new int[] {512, 1024, 1536, 2048},
                chip / 1024,
                c,
                n -> {
                    setter.set(n * 1024, slow, preferredFast);
                    c.reset();
                });
        sizes(
                menu,
                "Slow RAM",
                new int[] {0, 256, 512, 768, 1024, 1536, 1792},
                slow / 1024,
                c,
                n -> {
                    setter.set(chip, n * 1024, fast);
                    c.reset();
                });
        sizes(
                menu,
                "Fast RAM",
                c instanceof Amiga1200
                        ? new int[] {0, 1024, 2048, 4096, 8192, 16384, 32768, 65536}
                        : new int[] {0, 1024, 2048, 4096, 8192},
                fast / 1024,
                c,
                n -> {
                    setter.set(chip, slow, n * 1024);
                    c.reset();
                });
        if (chip > 2 * 1024 * 1024) {
            JMenuItem fastMenu =
                    (JMenuItem) menu.getMenuComponent(menu.getMenuComponentCount() - 1);
            fastMenu.setEnabled(false);
            fastMenu.setToolTipText(
                    "4/8 MB Chip RAM overlaps Zorro-II Fast RAM; the saved Fast RAM choice returns with 2 MB Chip RAM.");
        }
    }
}
