/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the C64 SID Player hardware component for Commodore 64.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.c64;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import jemu.core.cpu.MC6502;
import jemu.core.device.sound.*;

/**
 * SID-Player fuer den C64-Emulator.
 *
 * <p>Korrekte Zyklus-Synchronisation: - Die Player-CPU laeuft zyklengenau mit dem C64 mit -
 * executeOne() liefert die verbrauchten Zyklen zurueck - CIA-Timer werden simuliert fuer
 * CIA-Speed-Tunes - VU-Meter zeigen SID-Registeraktivitaet
 */
public class C64SIDPlayer extends JFrame {

    private C64 c64;
    private MC6502 playerCpu;
    private byte[] playerRam;
    private PlayerMemory playerMemory;
    private SIDFile sidFile;

    private int currentSong;
    private boolean playing;
    private boolean paused;
    private boolean initialized;

    // Zyklen-Zaehler
    private long cycleCounter;
    private long cyclesPerFrame;

    // CIA-Timer Simulation
    private int ciaTimerALatch = 16421;
    private int ciaTimerACounter;
    private boolean ciaTimerARunning = false;
    private boolean ciaTimerAIRQ = false;
    private boolean useCIATimer = false;

    // CPU-Zyklen-Budget
    private int cpuCycleDebt = 0;

    // Init/Play Zustand
    private boolean initRunning;
    private int initMaxCycles;
    private boolean playRunning;
    private int playMaxCycles;
    private long playStartCycle;

    private static final int TRAP_ADDRESS = 0xFFF0;
    private static final int STACK_INIT = 0xFF;

    private long nextPlayCycle;

    // GUI
    private JLabel titleLabel;
    private JLabel authorLabel;
    private JLabel releasedLabel;
    private JLabel songLabel;
    private JLabel statusLabel;
    private JLabel timerLabel;
    private JButton prevButton, nextButton, playButton, pauseButton, stopButton;
    private JSlider songSlider;

    // Menue-Optionen
    private JCheckBoxMenuItem loopMenuItem;
    private JCheckBoxMenuItem autoPlayMenuItem;
    private FileDialog fileChooser;

    // VU-Meter Daten
    private VUPanel vuPanel;
    private int[] vuLevels = new int[3];
    private int[] vuPeaks = new int[3];
    private int[] vuDecay = new int[3];
    private int[] lastGateState = new int[3];
    private int[] lastFreqHi = new int[3];
    private long lastVUUpdate = 0;
    private static final long VU_UPDATE_INTERVAL = 2000;

    // SID-Register Tracking fuer VU
    private int[] sidRegs = new int[32];
    private int sidWriteActivity = 0;

    private long totalCycles;
    private long lastGuiUpdate;
    private static final long GUI_UPDATE_INTERVAL = 50000;

    public C64SIDPlayer(C64 c64) {
        super("C64 SID Player");
        this.c64 = c64;
        this.playing = false;
        this.paused = false;
        this.initialized = false;

        cyclesPerFrame = C64.CYCLES_PER_SECOND / 50; // PAL: 19704

        initPlayerCPU();
        initFileChooser();
        buildMenuBar();
        buildGUI();

        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        addWindowListener(
                new WindowAdapter() {
                    @Override
                    public void windowClosing(WindowEvent e) {
                        closeSIDPlayer();
                    }
                });

        setSize(440, 440);
        setResizable(false);
        setLocationRelativeTo(null);
        setAlwaysOnTop(true);
    }

    // =========================================================
    // Player-CPU initialisieren
    // =========================================================
    private void initPlayerCPU() {
        playerRam = new byte[0x10000];
        playerMemory = new PlayerMemory(playerRam, c64.getSID(), this);
        playerCpu = new MC6502(C64.CYCLES_PER_SECOND);
        playerCpu.setMemoryDevice(playerMemory);
    }

    private void initFileChooser() {
        fileChooser = new FileDialog(new JFrame(), "Open SID File", FileDialog.LOAD);
    }

    private void installTrap() {
        playerRam[TRAP_ADDRESS] = 0x60; // RTS
        playerRam[TRAP_ADDRESS + 1] = 0x60; // RTS
        for (int i = 2; i < 16; i++) {
            playerRam[TRAP_ADDRESS + i] = (byte) 0xEA; // NOP
        }
        playerRam[0xFFFC] = (byte) (TRAP_ADDRESS & 0xFF);
        playerRam[0xFFFD] = (byte) ((TRAP_ADDRESS >> 8) & 0xFF);
        playerRam[0xFFFE] = (byte) (TRAP_ADDRESS & 0xFF);
        playerRam[0xFFFF] = (byte) ((TRAP_ADDRESS >> 8) & 0xFF);
        playerRam[0xFFFA] = (byte) ((TRAP_ADDRESS + 0x08) & 0xFF);
        playerRam[0xFFFB] = (byte) (((TRAP_ADDRESS + 0x08) >> 8) & 0xFF);
        playerRam[TRAP_ADDRESS + 8] = 0x40; // RTI
    }

    private void installCIAStubs() {
        playerRam[0xDC04] = (byte) (ciaTimerALatch & 0xFF);
        playerRam[0xDC05] = (byte) ((ciaTimerALatch >> 8) & 0xFF);
        playerRam[0xDC0E] = 0x01;
        playerRam[0xDC0D] = 0x00;
    }

    // =========================================================
    // Menue aufbauen
    // =========================================================
    private void buildMenuBar() {
        JMenuBar menuBar = new JMenuBar();

        // === File ===
        JMenu fileMenu = new JMenu("File");
        fileMenu.setMnemonic('F');

        JMenuItem openItem = new JMenuItem("Open SID File...");
        openItem.setAccelerator(
                KeyStroke.getKeyStroke(
                        KeyEvent.VK_O, Toolkit.getDefaultToolkit().getMenuShortcutKeyMask()));
        openItem.addActionListener(e -> openFileDialog());
        fileMenu.add(openItem);

        fileMenu.addSeparator();

        JMenuItem closeItem = new JMenuItem("Close Player");
        closeItem.setAccelerator(
                KeyStroke.getKeyStroke(
                        KeyEvent.VK_W, Toolkit.getDefaultToolkit().getMenuShortcutKeyMask()));
        closeItem.addActionListener(e -> closeSIDPlayer());
        fileMenu.add(closeItem);

        menuBar.add(fileMenu);

        // === Playback ===
        JMenu playbackMenu = new JMenu("Playback");
        playbackMenu.setMnemonic('P');

        JMenuItem playItem = new JMenuItem("Play");
        playItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_P, 0));
        playItem.addActionListener(e -> play());
        playbackMenu.add(playItem);

        JMenuItem pauseItem = new JMenuItem("Pause");
        pauseItem.addActionListener(e -> pause());
        playbackMenu.add(pauseItem);

        JMenuItem stopItem = new JMenuItem("Stop");
        stopItem.addActionListener(e -> stop());
        playbackMenu.add(stopItem);

        playbackMenu.addSeparator();

        JMenuItem prevItem = new JMenuItem("Previous Song");
        prevItem.setAccelerator(
                KeyStroke.getKeyStroke(
                        KeyEvent.VK_LEFT, Toolkit.getDefaultToolkit().getMenuShortcutKeyMask()));
        prevItem.addActionListener(e -> prevSong());
        playbackMenu.add(prevItem);

        JMenuItem nextItem = new JMenuItem("Next Song");
        nextItem.setAccelerator(
                KeyStroke.getKeyStroke(
                        KeyEvent.VK_RIGHT, Toolkit.getDefaultToolkit().getMenuShortcutKeyMask()));
        nextItem.addActionListener(e -> nextSong());
        playbackMenu.add(nextItem);

        menuBar.add(playbackMenu);

        // === Options ===
        JMenu optionsMenu = new JMenu("Options");
        optionsMenu.setMnemonic('O');

        autoPlayMenuItem = new JCheckBoxMenuItem("Auto-Play on Load", true);
        optionsMenu.add(autoPlayMenuItem);

        loopMenuItem = new JCheckBoxMenuItem("Loop Song", false);
        optionsMenu.add(loopMenuItem);

        optionsMenu.addSeparator();

        // SID Model
        JMenu sidModelMenu = new JMenu("SID Model");
        ButtonGroup sidGroup = new ButtonGroup();

        JRadioButtonMenuItem model6581 = new JRadioButtonMenuItem("MOS 6581 (old)", true);
        JRadioButtonMenuItem model8580 = new JRadioButtonMenuItem("MOS 8580 (new)", false);
        model6581.addActionListener(e -> System.out.println("SID Model: 6581"));
        model8580.addActionListener(e -> System.out.println("SID Model: 8580"));
        sidGroup.add(model6581);
        sidGroup.add(model8580);
        sidModelMenu.add(model6581);
        sidModelMenu.add(model8580);
        optionsMenu.add(sidModelMenu);

        // Video Standard
        JMenu videoMenu = new JMenu("Video Standard");
        ButtonGroup videoGroup = new ButtonGroup();

        JRadioButtonMenuItem palItem = new JRadioButtonMenuItem("PAL (50Hz)", true);
        JRadioButtonMenuItem ntscItem = new JRadioButtonMenuItem("NTSC (60Hz)", false);
        palItem.addActionListener(
                e -> {
                    cyclesPerFrame = C64.CYCLES_PER_SECOND / 50;
                    System.out.println("Video: PAL 50Hz");
                });
        ntscItem.addActionListener(
                e -> {
                    cyclesPerFrame = C64.CYCLES_PER_SECOND / 60;
                    System.out.println("Video: NTSC 60Hz");
                });
        videoGroup.add(palItem);
        videoGroup.add(ntscItem);
        videoMenu.add(palItem);
        videoMenu.add(ntscItem);
        optionsMenu.add(videoMenu);

        menuBar.add(optionsMenu);

        // === Help ===
        JMenu helpMenu = new JMenu("Help");
        helpMenu.setMnemonic('H');

        JMenuItem aboutItem = new JMenuItem("About...");
        aboutItem.addActionListener(e -> showAbout());
        helpMenu.add(aboutItem);

        JMenuItem keysItem = new JMenuItem("Keyboard Shortcuts...");
        keysItem.addActionListener(e -> showKeyboardHelp());
        helpMenu.add(keysItem);

        menuBar.add(helpMenu);

        setJMenuBar(menuBar);
    }

    // =========================================================
    // Datei-Dialog
    // =========================================================
    private void openFileDialog() {
        fileChooser.setVisible(true);
        if (fileChooser.getFile() != null && fileChooser.getFile().toLowerCase().endsWith(".sid")) {
            File file = new File(fileChooser.getDirectory() + "/" + fileChooser.getFile());
            loadSIDFile(file);
        }
    }

    public void loadSIDFile(File file) {
        try {
            SIDFile sid = new SIDFile();
            try (FileInputStream fis = new FileInputStream(file)) {
                sid.load(fis);
            }
            if (!sid.isLoaded()) {
                throw new Exception("Invalid SID file: " + file.getName());
            }
            loadSID(sid);
            setTitle("C64 SID Player - " + file.getName());
        } catch (Exception e) {
            System.out.println("SID Player: Error loading file: " + e.getMessage());
            JOptionPane.showMessageDialog(
                    this,
                    "Error loading SID file:\n" + e.getMessage(),
                    "Error",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    private void showAbout() {
        String msg =
                "\u266B C64 SID Player \u266B\n\n"
                        + "Part of JEMU C64 Emulator\n"
                        + "Supports PSID v1/v2/v3/v4\n"
                        + "CIA & VBI timing modes\n"
                        + "VU-Meter visualization";
        JOptionPane.showMessageDialog(
                this, msg, "About C64 SID Player", JOptionPane.INFORMATION_MESSAGE);
    }

    private void showKeyboardHelp() {
        String msg =
                "Ctrl+O       Open SID file\n"
                        + "Space          Play / Pause toggle\n"
                        + "S                Stop (reset to start)\n"
                        + "Left / Right  Previous / Next song\n"
                        + "1-9              Select song directly\n"
                        + "Ctrl+W        Close player\n"
                        + "ESC             Close player";
        JOptionPane.showMessageDialog(
                this, msg, "Keyboard Shortcuts", JOptionPane.INFORMATION_MESSAGE);
    }

    // =========================================================
    // SID-Datei laden
    // =========================================================
    public void loadSID(SIDFile sid) {
        this.sidFile = sid;
        this.playing = false;
        this.paused = false;
        this.initialized = false;
        this.cycleCounter = 0;
        this.totalCycles = 0;
        this.nextPlayCycle = 0;
        lastVUUpdate = 0;

        for (int i = 0; i < 3; i++) {
            vuLevels[i] = 0;
            vuPeaks[i] = 0;
            vuDecay[i] = 0;
            lastGateState[i] = 0;
            lastFreqHi[i] = 0;
        }
        sidWriteActivity = 0;

        updateGUI();
        setVisible(true);
        toFront();

        loadSong(sid.getStartSong());
    }

    private void loadSong(int songNumber) {
        if (sidFile == null) {
            return;
        }

        if (songNumber < 1) {
            songNumber = 1;
        }
        if (songNumber > sidFile.getSongs()) {
            songNumber = sidFile.getSongs();
        }
        currentSong = songNumber;

        playing = false;
        paused = false;
        initialized = false;
        initRunning = false;
        playRunning = false;
        cpuCycleDebt = 0;
        lastVUUpdate = 0;
        for (int i = 0; i < 0x10000; i++) {
            playerRam[i] = 0;
        }

        byte[] data = sidFile.getData();
        int loadAddr = sidFile.getLoadAddress();
        for (int i = 0; i < data.length && (loadAddr + i) < 0x10000; i++) {
            playerRam[loadAddr + i] = data[i];
        }

        installTrap();

        useCIATimer = sidFile.isCIASpeed(currentSong);
        if (useCIATimer) {
            ciaTimerALatch = C64.CYCLES_PER_SECOND / 60;
            ciaTimerACounter = ciaTimerALatch;
            ciaTimerARunning = true;
            ciaTimerAIRQ = false;
            installCIAStubs();
        }

        c64.getSID().reset();
        for (int i = 0; i < 32; i++) {
            sidRegs[i] = 0;
        }

        int trapLo = (TRAP_ADDRESS - 1) & 0xFF;
        int trapHi = ((TRAP_ADDRESS - 1) >> 8) & 0xFF;
        playerRam[0x01FF] = (byte) trapHi;
        playerRam[0x01FE] = (byte) trapLo;

        playerCpu.setA(currentSong - 1);
        playerCpu.setX(0);
        playerCpu.setY(0);
        playerCpu.setS(0xFD);
        playerCpu.setFlags(0x20 | 0x04);

        int initAddr = sidFile.getInitAddress();
        if (initAddr == 0) {
            initAddr = sidFile.getLoadAddress();
        }
        playerCpu.setPC(initAddr);

        initRunning = true;
        initMaxCycles = C64.CYCLES_PER_SECOND;

        cycleCounter = 0;
        totalCycles = 0;
        lastGuiUpdate = 0;

        if (useCIATimer) {
            nextPlayCycle = ciaTimerALatch;
        } else {
            nextPlayCycle = cyclesPerFrame;
        }

        updateGUI();
        playing = true;

        System.out.println(
                "SID Player: Song "
                        + currentSong
                        + " / "
                        + sidFile.getSongs()
                        + " Init=$"
                        + String.format("%04X", initAddr)
                        + " Play=$"
                        + String.format("%04X", sidFile.getPlayAddress())
                        + " Mode="
                        + (useCIATimer ? "CIA(" + ciaTimerALatch + " cyc)" : "VBI"));
    }

    // =========================================================
    // CIA-Timer Simulation
    // =========================================================
    private void tickCIATimer() {
        if (!useCIATimer || !ciaTimerARunning) {
            return;
        }

        ciaTimerACounter--;
        if (ciaTimerACounter <= 0) {
            ciaTimerACounter = ciaTimerALatch;
            ciaTimerAIRQ = true;
        }

        playerRam[0xDC04] = (byte) (ciaTimerACounter & 0xFF);
        playerRam[0xDC05] = (byte) ((ciaTimerACounter >> 8) & 0xFF);
    }

    void writeCIARegister(int reg, int value) {
        switch (reg) {
            case 0x04:
                ciaTimerALatch = (ciaTimerALatch & 0xFF00) | (value & 0xFF);
                break;
            case 0x05:
                ciaTimerALatch = (ciaTimerALatch & 0x00FF) | ((value & 0xFF) << 8);
                if (!ciaTimerARunning) {
                    ciaTimerACounter = ciaTimerALatch;
                }
                break;
            case 0x0D:
                break;
            case 0x0E:
                ciaTimerARunning = (value & 0x01) != 0;
                if ((value & 0x10) != 0) {
                    ciaTimerACounter = ciaTimerALatch;
                }
                break;
        }
        if (ciaTimerALatch < 100) {
            ciaTimerALatch = C64.CYCLES_PER_SECOND / 60;
        }
    }

    int readCIARegister(int reg) {
        switch (reg) {
            case 0x04:
                return ciaTimerACounter & 0xFF;
            case 0x05:
                return (ciaTimerACounter >> 8) & 0xFF;
            case 0x0D:
                int icr = 0;
                if (ciaTimerAIRQ) {
                    icr = 0x81;
                    ciaTimerAIRQ = false;
                }
                return icr;
            case 0x0E:
                return ciaTimerARunning ? 0x01 : 0x00;
            default:
                return playerRam[0xDC00 + reg] & 0xFF;
        }
    }

    // =========================================================
    // Haupt-Zyklus
    // =========================================================
    public void cycle() {
        if (!playing || paused || sidFile == null) {
            return;
        }

        cycleCounter++;
        totalCycles++;

        if (useCIATimer) {
            tickCIATimer();
        }

        if (initRunning) {
            runInitCycle();
            return;
        }

        if (!initialized) {
            return;
        }

        if (playRunning) {
            runPlayCycle();
        } else {
            if (useCIATimer) {
                if (ciaTimerAIRQ) {
                    ciaTimerAIRQ = false;
                    startPlay();
                }
            } else {
                if (cycleCounter >= nextPlayCycle) {
                    nextPlayCycle += cyclesPerFrame;
                    if (nextPlayCycle < cycleCounter) {
                        nextPlayCycle = cycleCounter + cyclesPerFrame;
                    }
                    startPlay();
                }
            }
        }

        if (totalCycles - lastVUUpdate >= VU_UPDATE_INTERVAL) {
            lastVUUpdate = totalCycles;
            updateVUMeters();
        }

        if (totalCycles - lastGuiUpdate >= GUI_UPDATE_INTERVAL) {
            lastGuiUpdate = totalCycles;
            SwingUtilities.invokeLater(this::updateStatus);
        }
    }

    private void runInitCycle() {
        if (cpuCycleDebt > 0) {
            cpuCycleDebt--;
            return;
        }

        int pc = playerCpu.getPC();

        if (pc == TRAP_ADDRESS || pc == (TRAP_ADDRESS + 1)) {
            initRunning = false;
            initialized = true;
            cycleCounter = 0;

            if (useCIATimer) {
                ciaTimerACounter = ciaTimerALatch;
                ciaTimerAIRQ = false;
                System.out.println(
                        "SID Player: CIA Timer = "
                                + ciaTimerALatch
                                + " cycles ("
                                + String.format(
                                        "%.1f", (double) C64.CYCLES_PER_SECOND / ciaTimerALatch)
                                + " Hz)");
            } else {
                nextPlayCycle = cycleCounter + cyclesPerFrame;
            }
            System.out.println("SID Player: Init complete");
            return;
        }

        if (cycleCounter > initMaxCycles) {
            System.out.println("SID Player: Init timeout!");
            initRunning = false;
            initialized = true;
            if (useCIATimer) {
                ciaTimerACounter = ciaTimerALatch;
            } else {
                nextPlayCycle = cycleCounter + cyclesPerFrame;
            }
            return;
        }

        try {
            int cyclesUsed = playerCpu.executeOne();
            if (cyclesUsed > 1) {
                cpuCycleDebt = cyclesUsed - 1;
            }
        } catch (Exception e) {
            System.out.println("SID Player: Init error: " + e.getMessage());
            initRunning = false;
            initialized = true;
        }
    }

    private void runPlayCycle() {
        if (cpuCycleDebt > 0) {
            cpuCycleDebt--;
            return;
        }

        int pc = playerCpu.getPC();

        if (pc == TRAP_ADDRESS || pc == (TRAP_ADDRESS + 1)) {
            playRunning = false;
            return;
        }

        long elapsed = cycleCounter - playStartCycle;
        if (elapsed > playMaxCycles) {
            playRunning = false;
            return;
        }

        try {
            int cyclesUsed = playerCpu.executeOne();
            if (cyclesUsed > 1) {
                cpuCycleDebt = cyclesUsed - 1;
            }
        } catch (Exception e) {
            playRunning = false;
        }
    }

    private void startPlay() {
        int playAddr = sidFile.getPlayAddress();

        if (playAddr == 0) {
            playAddr = (playerRam[0xFFFE] & 0xFF) | ((playerRam[0xFFFF] & 0xFF) << 8);
            if (playAddr == TRAP_ADDRESS) {
                return;
            }
        }

        // An IRQ vector is entered with P/PC on the stack and returns with
        // RTI. Explicit PSID play routines use a JSR-style frame and RTS.
        boolean irqEntry = sidFile.getPlayAddress() == 0;
        playerCpu.setS(prepareReturnStack(playerRam, STACK_INIT, TRAP_ADDRESS, irqEntry, 0x20));

        playerCpu.setPC(playAddr);
        playerCpu.setFlags(0x20);

        playRunning = true;
        playStartCycle = cycleCounter;
        playMaxCycles = (int) (cyclesPerFrame * 4);
        cpuCycleDebt = 0;
    }

    /** Prepare a synthetic JSR or IRQ return without requiring a Swing window. */
    static int prepareReturnStack(
            byte[] ram, int sp, int returnAddress, boolean irqEntry, int status) {
        int stackedPC = irqEntry ? returnAddress : (returnAddress - 1) & 0xffff;
        ram[0x100 + sp] = (byte) (stackedPC >>> 8);
        sp = (sp - 1) & 0xff;
        ram[0x100 + sp] = (byte) stackedPC;
        sp = (sp - 1) & 0xff;
        if (irqEntry) {
            ram[0x100 + sp] = (byte) ((status | 0x20) & ~0x10);
            sp = (sp - 1) & 0xff;
        }
        return sp;
    }

    // =========================================================
    // VU-Meter
    // =========================================================
    void onSIDWrite(int reg, int value) {
        if (reg < 32) {
            sidRegs[reg] = value;
            sidWriteActivity++;
        }

        int voice = reg / 7;
        if (voice < 3) {
            int voiceReg = reg % 7;
            switch (voiceReg) {
                case 1:
                    lastFreqHi[voice] = value;
                    break;
                case 4:
                    int gate = value & 0x01;
                    if (gate == 1 && lastGateState[voice] == 0) {
                        vuLevels[voice] = 255;
                        vuPeaks[voice] = 255;
                        vuDecay[voice] = 0;
                    }
                    lastGateState[voice] = gate;
                    break;
            }
        }
    }

    private void updateVUMeters() {
        for (int v = 0; v < 3; v++) {
            int baseReg = v * 7;
            int sr = sidRegs[baseReg + 6];
            int sustain = (sr >> 4) & 0x0F;
            int gate = sidRegs[baseReg + 4] & 0x01;
            int freqHi = sidRegs[baseReg + 1];
            int volume = sidRegs[0x18] & 0x0F;

            if (gate == 1 && freqHi > 0) {
                int level = (sustain * volume * 255) / (15 * 15);
                if (level > vuLevels[v]) {
                    vuLevels[v] = level;
                } else {
                    vuLevels[v] = vuLevels[v] - Math.max(1, (vuLevels[v] - level) / 8);
                }
            } else {
                vuLevels[v] = Math.max(0, vuLevels[v] - 4);
            }

            if (vuLevels[v] > vuPeaks[v]) {
                vuPeaks[v] = vuLevels[v];
                vuDecay[v] = 30;
            } else if (vuDecay[v] > 0) {
                vuDecay[v]--;
            } else {
                vuPeaks[v] = Math.max(0, vuPeaks[v] - 2);
            }
        }

        if (vuPanel != null) {
            vuPanel.setLevels(vuLevels, vuPeaks, sidRegs);
            vuPanel.repaint();
        }
    }

    // =========================================================
    // Steuerung
    // =========================================================
    public void play() {
        if (sidFile == null) {
            return;
        }
        if (paused) {
            paused = false;
            playing = true;
        } else if (!playing) {
            loadSong(currentSong);
        }
        updateGUI();
    }

    public void pause() {
        if (sidFile == null || !playing) {
            return;
        }
        if (paused) {
            paused = false;
        } else {
            paused = true;
            SID sid = c64.getSID();
            for (int v = 0; v < 3; v++) {
                int ctrlReg = v * 7 + 4;
                int ctrl = sidRegs[ctrlReg] & 0xFE;
                sid.writePort(ctrlReg, ctrl);
            }
        }
        updateGUI();
    }

    public void stop() {
        if (sidFile == null) {
            return;
        }

        playing = false;
        paused = false;
        playRunning = false;
        initRunning = false;
        initialized = false;
        cpuCycleDebt = 0;

        SID sid = c64.getSID();
        for (int i = 0; i < 0x19; i++) {
            sid.writePort(i, 0);
        }
        for (int i = 0; i < 32; i++) {
            sidRegs[i] = 0;
        }

        for (int i = 0; i < 3; i++) {
            vuLevels[i] = 0;
            vuPeaks[i] = 0;
            vuDecay[i] = 0;
            lastGateState[i] = 0;
            lastFreqHi[i] = 0;
        }

        cycleCounter = 0;
        totalCycles = 0;
        nextPlayCycle = 0;
        sidWriteActivity = 0;

        if (vuPanel != null) {
            vuPanel.repaint();
        }
        updateGUI();
    }

    public void prevSong() {
        if (sidFile == null) {
            return;
        }
        int song = currentSong - 1;
        if (song < 1) {
            song = sidFile.getSongs();
        }
        loadSong(song);
    }

    public void nextSong() {
        if (sidFile == null) {
            return;
        }
        int song = currentSong + 1;
        if (song > sidFile.getSongs()) {
            song = 1;
        }
        loadSong(song);
    }

    public boolean isPlaying() {
        return playing && !paused;
    }

    public boolean isPaused() {
        return paused;
    }

    public int getCurrentSong() {
        return currentSong;
    }

    // =========================================================
    // GUI
    // =========================================================
    private void buildGUI() {
        JPanel mainPanel = new JPanel();
        mainPanel.setLayout(null);
        mainPanel.setBackground(new Color(0x18, 0x18, 0x50));
        mainPanel.setPreferredSize(new Dimension(440, 400));

        Font labelFont = new Font("Monospaced", Font.BOLD, 11);
        Font bigFont = new Font("Monospaced", Font.BOLD, 14);
        Font smallFont = new Font("Monospaced", Font.PLAIN, 10);
        Color fgColor = new Color(0x70, 0x90, 0xFF);
        Color fg2Color = new Color(0xD0, 0xE0, 0xFF);
        Color accentColor = new Color(0xFF, 0xCC, 0x00);

        int y = 8;

        // Header
        JLabel hdrLabel = new JLabel("\u266B  C64 SID PLAYER  \u266B", SwingConstants.CENTER);
        hdrLabel.setBounds(10, y, 420, 22);
        hdrLabel.setFont(bigFont);
        hdrLabel.setForeground(accentColor);
        mainPanel.add(hdrLabel);
        y += 26;

        // Separator
        JSeparator sep1 = new JSeparator();
        sep1.setBounds(10, y, 420, 2);
        sep1.setForeground(new Color(0x40, 0x50, 0x80));
        mainPanel.add(sep1);
        y += 8;

        // Info fields
        String[] labels = {"TITLE", "AUTHOR", "RELEASED", "SONG", "STATUS", "TIMER"};
        JLabel[] valueLabels = new JLabel[labels.length];

        for (int i = 0; i < labels.length; i++) {
            JLabel lbl = new JLabel(labels[i] + " :");
            lbl.setBounds(10, y, 82, 16);
            lbl.setFont(labelFont);
            lbl.setForeground(fgColor);
            mainPanel.add(lbl);

            valueLabels[i] = new JLabel("");
            valueLabels[i].setBounds(95, y, 330, 16);
            valueLabels[i].setFont(labelFont);
            valueLabels[i].setForeground(fg2Color);
            mainPanel.add(valueLabels[i]);
            y += 18;
        }

        titleLabel = valueLabels[0];
        authorLabel = valueLabels[1];
        releasedLabel = valueLabels[2];
        songLabel = valueLabels[3];
        statusLabel = valueLabels[4];
        timerLabel = valueLabels[5];
        y += 4;

        // Separator 2
        JSeparator sep2 = new JSeparator();
        sep2.setBounds(10, y, 420, 2);
        sep2.setForeground(new Color(0x40, 0x50, 0x80));
        mainPanel.add(sep2);
        y += 8;

        // VU-Meter Panel
        vuPanel = new VUPanel();
        vuPanel.setBounds(10, y, 420, 100);
        mainPanel.add(vuPanel);
        y += 106;

        // Buttons
        int btnY = y;
        int btnW = 76;
        int gap = 5;
        int totalW = 5 * btnW + 4 * gap;
        int startX = (440 - totalW) / 2;

        prevButton =
                makeButton(
                        "\u25C0\u25C0 PREV", startX, btnY, btnW, 30, new Color(0x30, 0x40, 0x90));
        prevButton.addActionListener(e -> prevSong());
        mainPanel.add(prevButton);

        stopButton =
                makeButton(
                        "\u25A0 STOP",
                        startX + (btnW + gap),
                        btnY,
                        btnW,
                        30,
                        new Color(0xA0, 0x20, 0x20));
        stopButton.addActionListener(e -> stop());
        mainPanel.add(stopButton);

        pauseButton =
                makeButton(
                        "\u2759\u2759 PAUSE",
                        startX + 2 * (btnW + gap),
                        btnY,
                        btnW,
                        30,
                        new Color(0x90, 0x80, 0x20));
        pauseButton.addActionListener(e -> pause());
        mainPanel.add(pauseButton);

        playButton =
                makeButton(
                        "\u25B6 PLAY",
                        startX + 3 * (btnW + gap),
                        btnY,
                        btnW,
                        30,
                        new Color(0x20, 0x80, 0x20));
        playButton.addActionListener(e -> play());
        mainPanel.add(playButton);

        nextButton =
                makeButton(
                        "NEXT \u25B6\u25B6",
                        startX + 4 * (btnW + gap),
                        btnY,
                        btnW,
                        30,
                        new Color(0x30, 0x40, 0x90));
        nextButton.addActionListener(e -> nextSong());
        mainPanel.add(nextButton);
        y += 36;

        // Song slider
        JLabel lblSel = new JLabel("SONG SELECT:");
        lblSel.setBounds(10, y, 105, 20);
        lblSel.setFont(labelFont);
        lblSel.setForeground(fgColor);
        mainPanel.add(lblSel);
        y += 22;

        songSlider = new JSlider(JSlider.HORIZONTAL, 1, 2, 1);
        songSlider.setBounds(10, y, 400, 38);
        songSlider.setBackground(new Color(0x18, 0x18, 0x50));
        songSlider.setForeground(fgColor);
        songSlider.setMajorTickSpacing(1);
        songSlider.setPaintTicks(true);
        songSlider.setSnapToTicks(true);
        songSlider.addChangeListener(
                e -> {
                    if (!songSlider.getValueIsAdjusting() && sidFile != null) {
                        int val = songSlider.getValue();
                        if (val != currentSong) {
                            loadSong(val);
                        }
                    }
                });
        mainPanel.add(songSlider);
        y += 38;

        // Info bottom
        JLabel infoLabel =
                new JLabel("Ctrl+O=Open  SPACE=Play/Pause  S=Stop", SwingConstants.CENTER);
        infoLabel.setBounds(10, y, 420, 14);
        infoLabel.setFont(smallFont);
        infoLabel.setForeground(new Color(0x50, 0x60, 0x90));
        mainPanel.add(infoLabel);

        setContentPane(mainPanel);

        // Key bindings (Swing-way, works even when buttons have focus)
        InputMap im = mainPanel.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap am = mainPanel.getActionMap();

        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "close");
        am.put(
                "close",
                new AbstractAction() {
                    public void actionPerformed(ActionEvent e) {
                        closeSIDPlayer();
                    }
                });

        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), "togglePlay");
        am.put(
                "togglePlay",
                new AbstractAction() {
                    public void actionPerformed(ActionEvent e) {
                        if (playing && !paused) {
                            pause();
                        } else {
                            play();
                        }
                    }
                });

        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_S, 0), "stop");
        am.put(
                "stop",
                new AbstractAction() {
                    public void actionPerformed(ActionEvent e) {
                        stop();
                    }
                });

        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, 0), "prev");
        am.put(
                "prev",
                new AbstractAction() {
                    public void actionPerformed(ActionEvent e) {
                        prevSong();
                    }
                });

        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0), "next");
        am.put(
                "next",
                new AbstractAction() {
                    public void actionPerformed(ActionEvent e) {
                        nextSong();
                    }
                });

        // Number keys 1-9
        for (int n = 1; n <= 9; n++) {
            final int songNum = n;
            im.put(KeyStroke.getKeyStroke(KeyEvent.VK_0 + n, 0), "song" + n);
            am.put(
                    "song" + n,
                    new AbstractAction() {
                        public void actionPerformed(ActionEvent e) {
                            if (sidFile != null && songNum <= sidFile.getSongs()) {
                                loadSong(songNum);
                            }
                        }
                    });
        }

        im.put(
                KeyStroke.getKeyStroke(
                        KeyEvent.VK_O, Toolkit.getDefaultToolkit().getMenuShortcutKeyMask()),
                "open");
        am.put(
                "open",
                new AbstractAction() {
                    public void actionPerformed(ActionEvent e) {
                        openFileDialog();
                    }
                });
    }

    private JButton makeButton(String text, int x, int y, int w, int h, Color bg) {
        JButton btn = new JButton(text);
        btn.setBounds(x, y, w, h);
        btn.setFont(new Font("Monospaced", Font.PLAIN, 8));
        //        btn.setBackground(bg);
        //        btn.setForeground(Color.WHITE);
        btn.setFocusPainted(false);
        btn.setBorderPainted(true);
        btn.setOpaque(true);
        return btn;
    }

    private void updateGUI() {
        if (sidFile == null) {
            titleLabel.setText("");
            authorLabel.setText("");
            releasedLabel.setText("");
            songLabel.setText("---");
            statusLabel.setText("NO FILE  (Ctrl+O to open)");
            statusLabel.setForeground(Color.GRAY);
            timerLabel.setText("");
            return;
        }

        titleLabel.setText(sidFile.getTitle());
        authorLabel.setText(sidFile.getAuthor());
        releasedLabel.setText(sidFile.getReleased());

        String modeStr = useCIATimer ? "CIA" : "VBI";
        if (useCIATimer && ciaTimerALatch > 0) {
            double hz = (double) C64.CYCLES_PER_SECOND / ciaTimerALatch;
            modeStr += String.format(" %.0fHz", hz);
        }
        songLabel.setText(
                currentSong
                        + " / "
                        + sidFile.getSongs()
                        + "  ["
                        + modeStr
                        + "]  "
                        + sidFile.getSIDModelString());

        int songs = sidFile.getSongs();
        songSlider.setMinimum(1);
        songSlider.setMaximum(Math.max(2, songs));
        songSlider.setValue(currentSong);
        songSlider.setEnabled(songs > 1);
        if (songs <= 20) {
            songSlider.setMajorTickSpacing(1);
            songSlider.setPaintLabels(true);
        } else {
            songSlider.setMajorTickSpacing(1);
            songSlider.setPaintLabels(true);
        }

        updateStatus();
    }

    private void updateStatus() {
        if (sidFile == null) {
            return;
        }

        long seconds = totalCycles / C64.CYCLES_PER_SECOND;
        long minutes = seconds / 60;
        seconds = seconds % 60;
        String timeStr = String.format("%02d:%02d", minutes, seconds);

        if (initRunning) {
            statusLabel.setText("INITIALIZING...");
            statusLabel.setForeground(Color.YELLOW);
        } else if (paused) {
            statusLabel.setText("PAUSED");
            statusLabel.setForeground(new Color(0xFF, 0xCC, 0x00));
        } else if (playing) {
            statusLabel.setText("PLAYING");
            statusLabel.setForeground(new Color(0x00, 0xFF, 0x80));
        } else {
            statusLabel.setText("STOPPED");
            statusLabel.setForeground(new Color(0xFF, 0x60, 0x60));
        }

        timerLabel.setText(timeStr + "  (writes: " + sidWriteActivity + ")");
    }

    private void closeSIDPlayer() {
        stop();
        setVisible(false);
        c64.closeSIDPlayer();
    }

    // =========================================================
    // VU-Meter Panel (Swing JPanel mit paintComponent)
    // =========================================================
    private static class VUPanel extends JPanel {

        private int[] levels = new int[3];
        private int[] peaks = new int[3];
        private int[] regs = new int[32];
        private static final String[] VOICE_NAMES = {"VOICE 1", "VOICE 2", "VOICE 3"};
        private static final Color BG_COLOR = new Color(0x10, 0x10, 0x30);
        private static final Color BORDER_COLOR = new Color(0x30, 0x40, 0x70);

        VUPanel() {
            setOpaque(true);
            setDoubleBuffered(true);
        }

        void setLevels(int[] levels, int[] peaks, int[] regs) {
            System.arraycopy(levels, 0, this.levels, 0, 3);
            System.arraycopy(peaks, 0, this.peaks, 0, 3);
            System.arraycopy(regs, 0, this.regs, 0, Math.min(regs.length, 32));
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);

            int w = getWidth();
            int h = getHeight();

            // Enable antialiasing for text
            if (g instanceof Graphics2D) {
                ((Graphics2D) g)
                        .setRenderingHint(
                                RenderingHints.KEY_TEXT_ANTIALIASING,
                                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            }

            g.setColor(BG_COLOR);
            g.fillRect(0, 0, w, h);
            g.setColor(BORDER_COLOR);
            g.drawRect(0, 0, w - 1, h - 1);

            Font font = new Font("Monospaced", Font.BOLD, 10);
            g.setFont(font);

            int barH = 16;
            int gap = 6;
            int labelW = 60;
            int infoW = 80;
            int barX = labelW + 4;
            int barW = w - barX - infoW - 12;
            int segments = 32;
            int segW = barW / segments;

            for (int v = 0; v < 3; v++) {
                int y = 8 + v * (barH + gap + 10);

                g.setColor(new Color(0x70, 0x90, 0xFF));
                g.drawString(VOICE_NAMES[v], 6, y + barH - 3);

                g.setColor(new Color(0x20, 0x20, 0x40));
                g.fillRect(barX, y, segW * segments, barH);

                int filledSegs = (levels[v] * segments) / 255;
                int peakSeg = (peaks[v] * segments) / 255;

                for (int s = 0; s < segments; s++) {
                    int sx = barX + s * segW;

                    if (s < filledSegs) {
                        Color c;
                        if (s < segments * 0.6) {
                            c = new Color(0x00, 0xCC, 0x40);
                        } else if (s < segments * 0.8) {
                            c = new Color(0xCC, 0xCC, 0x00);
                        } else {
                            c = new Color(0xFF, 0x30, 0x30);
                        }
                        g.setColor(c);
                        g.fillRect(sx + 1, y + 1, segW - 2, barH - 2);
                    }

                    if (s == peakSeg && peaks[v] > 5) {
                        g.setColor(Color.WHITE);
                        g.fillRect(sx + 1, y + 1, segW - 2, barH - 2);
                    }
                }

                int baseReg = v * 7;
                int waveform = (regs[baseReg + 4] >> 4) & 0x0F;
                int gate = regs[baseReg + 4] & 0x01;
                int freq = (regs[baseReg + 1] << 8) | regs[baseReg];

                String wfStr = getWaveformString(waveform);
                String info = wfStr + (gate == 1 ? " G" : "  ");

                int infoX = barX + segW * segments + 6;
                g.setColor(gate == 1 ? new Color(0x00, 0xFF, 0x80) : new Color(0x60, 0x60, 0x80));
                g.drawString(info, infoX, y + barH - 3);

                int freqBarY = y + barH + 1;
                int freqNorm = Math.min(255, freq / 256);
                int freqSegs = (freqNorm * segments) / 255;
                for (int s = 0; s < freqSegs; s++) {
                    int sx = barX + s * segW;
                    g.setColor(new Color(0x30, 0x50, 0x80));
                    g.fillRect(sx + 1, freqBarY, segW - 2, 3);
                }
            }
        }

        private String getWaveformString(int wf) {
            switch (wf) {
                case 0:
                    return "---";
                case 1:
                    return "TRI";
                case 2:
                    return "SAW";
                case 3:
                    return "T+S";
                case 4:
                    return "PUL";
                case 5:
                    return "T+P";
                case 6:
                    return "S+P";
                case 7:
                    return "TSP";
                case 8:
                    return "NOI";
                default:
                    return String.format("x%X", wf);
            }
        }
    }

    // =========================================================
    // PlayerMemory mit CIA- und SID-Interception
    // =========================================================
    private static class PlayerMemory extends jemu.core.device.Device {

        private byte[] ram;
        private SID sid;
        private C64SIDPlayer player;

        public PlayerMemory(byte[] ram, SID sid, C64SIDPlayer player) {
            super("SIDPlayerMemory");
            this.ram = ram;
            this.sid = sid;
            this.player = player;
        }

        @Override
        public int readByte(int address) {
            address &= 0xFFFF;

            if (address >= 0xD400 && address <= 0xD7FF) {
                return sid.readPort(address & 0x1F);
            }
            if (address >= 0xDC00 && address <= 0xDC0F) {
                return player.readCIARegister(address & 0x0F);
            }
            if (address >= 0xDD00 && address <= 0xDD0F) {
                return ram[address] & 0xFF;
            }
            return ram[address] & 0xFF;
        }

        @Override
        public int writeByte(int address, int value) {
            address &= 0xFFFF;
            value &= 0xFF;

            if (address >= 0xD400 && address <= 0xD7FF) {
                int reg = address & 0x1F;
                sid.writePort(reg, value);
                player.onSIDWrite(reg, value);
                ram[address] = (byte) value;
                return value;
            }
            if (address >= 0xDC00 && address <= 0xDC0F) {
                player.writeCIARegister(address & 0x0F, value);
                ram[address] = (byte) value;
                return value;
            }

            ram[address] = (byte) value;
            return value;
        }
    }
}
