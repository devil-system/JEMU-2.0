/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides WA Vto CPC functionality for the wav2cpc tool.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.tools.wav2cpc;

import javax.swing.JOptionPane;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.FileDialog;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Image;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.URL;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.GroupLayout;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.LayoutStyle;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.border.SoftBevelBorder;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;
import javazoom.jl.converter.Converter;

import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDropEvent;
import java.util.ArrayList;
import java.util.List;

public class WAVtoCPC extends JFrame implements KeyListener {
    private class DropListener extends DropTargetAdapter {
        private DropListener() {}

        public void drop(DropTargetDropEvent dtde) {
            try {
                Transferable t = dtde.getTransferable();
                if (t.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                    dtde.acceptDrop(3);
                    Object userObject = t.getTransferData(DataFlavor.javaFileListFlavor);
                    if (userObject instanceof List) {
                        String filename1 = ((List) userObject).get(0).toString();
                        File a = new File(filename1);
                        String path = a.getPath();
                        String file = a.getName();
                        path = path.replace(file, "");

                        newname = file;
                        filename = file;
                        linepos = newlinepos = 0;
                        wasplaying = false;
                        line.stop();
                        line.flush();
                        line.drain();
                        line.close();
                        isPlaying = false;
                        if (mono.isSelected()) {
                            ImportMono(path, file);
                        } else if (file.toLowerCase().endsWith(".sample")) {
                            ImportSample(path, file);
                        } else if (file.toLowerCase().endsWith(".bin")) {
                            ImportRawSample(path, file);
                        } else if (file.toLowerCase().endsWith(".mp3")) {
                            ImportMP3(path, file);
                        } else {
                            Import(path, file);
                        }
                        displayinit = true;
                    }
                    dtde.dropComplete(true);
                }
            } catch (Exception ex) {
                ex.printStackTrace();
            }
        }
    }

    private static void registerDropListener(
            ArrayList<DropTarget> list, Container basePanel, DropListener myListener) {
        list.add(new DropTarget(basePanel, myListener));
        Component[] components = basePanel.getComponents();
        for (int i = 0; i < components.length; i++) {
            Component component = components[i];
            if (component instanceof Container) {
                registerDropListener(list, (Container) component, myListener);
            } else {
                list.add(new DropTarget(component, myListener));
            }
        }
    }

    private ArrayList<DropTarget> dropTargetList;
    int bytechange = 13;

    protected SourceDataLine line;

    public final int[] CPCRate = new int[] {14, 12, 11, 8, 6, 5, 4};

    public final float[] SAMPLE_RATE =
            new float[] {13600.0F, 12000.0F, 11025.0F, 8000.0F, 6000.0F, 5513.0F, 4000.0F};

    protected final int[] seperation = new int[] {500, 400, 350, 250, 200, 150, 100};

    protected static AudioFormat STEREO_FORMAT;

    protected static AudioFormat MONO_FORMAT;

    int channels;

    int wposx, wposy;
    int fposx, fposy;

    void setWindowPos() {
        int x = this.getX();
        int y = this.getY();
        Settings.set(Settings.WINDOW_POS_X, "" + x);
        Settings.set(Settings.WINDOW_POS_Y, "" + y);
    }

    void setStyle() {}

    void initPlay() {
        try {
            checkLine(false);
            STEREO_FORMAT =
                    new AudioFormat(
                            this.SAMPLE_RATE[this.sfreq.getSelectedIndex()], 8, 2, true, false);
            MONO_FORMAT =
                    new AudioFormat(
                            this.SAMPLE_RATE[this.sfreq.getSelectedIndex()], 8, 1, true, false);
            this.channels = 2;
            this.line = AudioSystem.getSourceDataLine(STEREO_FORMAT);
        } catch (Exception exception) {
        }
    }

    int linepos = 0;

    boolean oldmono = false;

    String newname = "";

    byte[] play;

    void checkLine(boolean mightbeplaying) {
        if (this.line == null || !this.isPlaying) {
            return;
        }
        if (this.oldmono != this.mono.isSelected()) {
            this.oldmono = this.mono.isSelected();
            if (this.oldmono) {
                this.linepos /= 2;
            } else {
                this.linepos *= 2;
            }
        }
        this.linepos =
                Math.toIntExact(
                        (long) this.line.getFramePosition() * (long) this.channels
                                + (long) this.linepos);
        if (!this.mono.isSelected()) {
            this.linepos = this.linepos / 2 * 2;
        }
        if (!this.newname.equals(this.filename)) {
            this.linepos = this.newlinepos = 0;
            this.newname = this.filename;
        }
        if (this.line.isActive()) {
            if (this.line != null) {
                this.line.stop();
                this.line.flush();
                this.line.close();
            }
            this.jButton3.setText("Play");
            this.jPanel2.setBackground(new Color(0, 0, 0));
            this.jPanel3.setBackground(new Color(0, 0, 0));
            if (mightbeplaying && this.isPlaying) {
                Play();
            } else {
                this.isPlaying = false;
            }
        }
    }

    void skipLine() {
        if (this.line == null) {
            return;
        }
        this.line.stop();
        this.line.flush();
        this.line.drain();
        this.line.close();
        this.jPanel2.setBackground(new Color(0, 0, 0));
        this.jPanel3.setBackground(new Color(0, 0, 0));
        this.isPlaying = false;
        Play();
    }

    boolean isPlaying = false;

    void Play() {
        if (this.line == null || this.line.isActive() || this.export == null) {
            checkLine(false);
            return;
        }
        Thread player =
                new Thread() {
                    public void run() {
                        try {
                            if (mono.isSelected()) {
                                play = new byte[export.length];
                                for (int i = 0; i < play.length; i++) {
                                    play[i] =
                                            (byte)
                                                    (int)
                                                            (export[i]
                                                                    * volumeSet.getValue()
                                                                    / 100.0F);
                                }
                            } else {
                                play = new byte[export.length * 2];
                                int off = 0;
                                for (int i = 0; i < export.length; i++) {
                                    int leftc =
                                            (int)
                                                            (volume[15 - left[i]]
                                                                    * volumeSet.getValue()
                                                                    / 100.0F)
                                                    ^ 0x80;
                                    int rightc =
                                            (int)
                                                            (volume[15 - right[i]]
                                                                    * volumeSet.getValue()
                                                                    / 100.0F)
                                                    ^ 0x80;
                                    play[off++] = (byte) leftc;
                                    play[off++] = (byte) rightc;
                                }
                            }
                            jButton3.setText("Stop");
                            isPlaying = true;
                            try {
                                WAVtoCPC.MONO_FORMAT =
                                        new AudioFormat(
                                                SAMPLE_RATE[sfreq.getSelectedIndex()],
                                                8,
                                                1,
                                                true,
                                                false);
                                channels = mono.isSelected() ? 1 : 2;
                                line.open(
                                        mono.isSelected()
                                                ? WAVtoCPC.MONO_FORMAT
                                                : WAVtoCPC.STEREO_FORMAT,
                                        (int) SAMPLE_RATE[sfreq.getSelectedIndex()]
                                                / 12
                                                * (mono.isSelected() ? 1 : 2));
                                line.start();
                                if (newlinepos != 0) {
                                    linepos =
                                            Math.toIntExact(
                                                    (long) newlinepos
                                                            * (long) left.length
                                                            / 696L
                                                            * (long) channels);
                                    newlinepos = 0;
                                }
                                if (linepos % 2 == 1) {
                                    linepos++;
                                }
                                line.write(play, linepos, play.length - linepos);
                                line.stop();
                                line.flush();
                                line.drain();
                                line.close();
                                jButton3.setText("Play");
                            } catch (Exception e) {
                                e.printStackTrace();
                            }
                        } catch (Exception exception) {
                        }
                    }
                };
        player.start();
    }

    ActionListener update =
            new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    updateDisplay();
                }
            };

    Timer fireUpdate = new Timer(33, this.update);

    Color leftCol = new Color(0, 0, 0);

    Color rightCol = new Color(0, 0, 0);

    double lcd = 0.0D;

    double rcd = 0.0D;

    double lcdm;

    double rcdm;

    int ldelay;

    int rdelay;

    int lc;

    int rc;

    int step;

    int pos;

    int grapos;

    int posp = 0;

    int poshx;

    float samplemillis;

    float posmillis;

    int haquant;

    float haposy;

    boolean displayinit = false;

    void skipTo(final long isX) {
        if (left == null) {
            return;
        }
        EventQueue.invokeLater(
                new Runnable() {
                    public void run() {
                        linepos =
                                Math.toIntExact(
                                        ((isX * (long) left.length) / 696L) * (long) channels);
                        newlinepos = 0;
                        skipLine();
                    }
                });
    }

    private final class LevelPanel extends JPanel {
        private final boolean leftChannel;
        private double level, peak;

        LevelPanel(boolean leftChannel) {
            this.leftChannel = leftChannel;
        }

        void setLevel(double level, double peak) {
            this.level = level;
            this.peak = peak;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics g = graphics.create();
            try {
                g.setColor(getBackground());
                g.fillRect(0, 0, getWidth(), getHeight());
                g.setFont(new Font("Verdana", Font.BOLD, 9));
                g.setColor(getForeground());
                g.drawString(leftChannel ? "L" : "R", 8, 10);
                g.setColor(Color.black);
                g.fillRect(23, 2, 150, 8);
                boolean monoMode = mono.isSelected();
                for (int i = 0; i < 15; i++) {
                    boolean active = i < level;
                    g.setColor(
                            i > 13
                                    ? (active ? Color.red : new Color(64, 0, 0))
                                    : monoMode
                                            ? (active ? Color.CYAN : new Color(0, 64, 64))
                                            : leftChannel
                                                    ? (active ? Color.yellow : new Color(64, 64, 0))
                                                    : (active ? Color.GREEN : new Color(0, 64, 0)));
                    g.fillRect(23 + i * 10, 2, 8, 8);
                }
                g.setColor(Color.white);
                g.fillRect(19 + (int) (peak * 10), 2, 2, 8);
            } finally {
                g.dispose();
            }
        }
    }

    private Image loadEffect(String name) {
        java.net.URL resource = WAVtoCPC.class.getResource("images/" + name);
        if (resource == null) throw new IllegalStateException("Missing WAV2CPC effect: " + name);
        return new ImageIcon(resource).getImage();
    }

    void updateDisplay() {
        if (!isShowing()) return;

        fposx = this.getX();
        fposy = this.getY();
        if (fposx != wposx || fposy != wposy) {
            wposx = fposx;
            wposy = fposy;
            setWindowPos();
        }
        try {
            if (this.left != null) {
                this.samplemillis =
                        this.left.length / this.SAMPLE_RATE[this.sfreq.getSelectedIndex()];
                this.posmillis =
                        (this.line == null
                                        ? 0
                                        : (this.line.getFramePosition()
                                                + this.linepos / this.channels))
                                / this.SAMPLE_RATE[this.sfreq.getSelectedIndex()];
            }
            if (this.isPlaying) {
                try {
                    this.pos =
                            (int)
                                    Math.min(
                                            695,
                                            ((long) this.line.getFramePosition()
                                                            + this.linepos / this.channels)
                                                    * 696
                                                    / Math.max(1, this.left.length));
                    this.grapos = this.line.getFramePosition() + this.linepos / this.channels;
                } catch (Exception e) {
                    this.step = 100;
                    this.pos = 0;
                    this.grapos = 0;
                }
            }
            Graphics g = this.ondisplay.createGraphics();
            g.setColor(Color.black);
            g.fillRect(0, 0, 700, 300);
            if (!this.displayinit || (this.isMp3 && this.newlinepos == 0)) {
                g.drawImage(this.homebase, 0, 6, null);
                g.drawImage(this.homebase, 640, 6, null);
                g.drawImage(this.homesmoke, 376, 132, null);
            }
            if ((!this.isMp3 || this.newlinepos != 0) && this.displayinit) {
                g.drawImage(this.display, 0, 2, null);
                g.setColor(Color.gray);
                g.drawLine(0, 2, 700, 2);
                g.drawLine(0, 259, 700, 259);
            }
            if (this.left != null
                    && this.line != null
                    && this.line.getFramePosition() >= this.left.length) {
                checkLine(false);
            }
            try {
                if (this.isPlaying) {
                    this.lc = this.left[this.grapos] - (this.mono.isSelected() ? 0 : 9);
                    this.rc = this.right[this.grapos] - (this.mono.isSelected() ? 0 : 9);
                } else {
                    this.lc = this.rc = 0;
                }
            } catch (Exception e) {
                this.lc = 0;
                this.rc = 0;
            }
            this.lc &= 0xF;
            this.rc &= 0xF;
            if (this.lcd < this.lc) {
                this.lcd = this.lc;
            }
            if (this.rcd < this.rc) {
                this.rcd = this.rc;
            }
            if (this.lcdm < this.lc) {
                this.lcdm = this.lcd;
                this.ldelay = 0;
            }
            if (this.rcdm < this.rc) {
                this.rcdm = this.rcd;
                this.rdelay = 0;
            }
            this.haquant = (int) (this.lcd + this.rcd) / 2;
            if (this.haquant > this.haposy) {
                this.haposy = (float) (this.haposy + 0.125D);
            } else {
                this.haposy = (float) (this.haposy - 0.125D);
            }
            this.oldhagy = 60 + (int) this.haposy * 4;
            ((LevelPanel) jPanel2).setLevel(lcd, lcdm);
            ((LevelPanel) jPanel3).setLevel(rcd, rcdm);
            if (this.lcd > 0.0D) {
                this.lcd -= 0.5D;
            }
            if (this.rcd > 0.0D) {
                this.rcd -= 0.5D;
            }
            this.ldelay++;
            if (this.ldelay > 100 && this.lcdm > 0.0D) {
                this.lcdm -= 0.025D;
            }
            this.rdelay++;
            if (this.rdelay > 100 && this.rcdm > 0.0D) {
                this.rcdm -= 0.025D;
            }
            int mins = (int) (this.samplemillis / 60.0F);
            int scs = (int) this.samplemillis % 60;
            int millis = (int) (this.samplemillis * 100.0F) % 100;
            String mn = ((mins < 10) ? "0" : "") + mins;
            String sc = ((scs < 10) ? "0" : "") + scs;
            String ms = ((millis < 10) ? "0" : "") + millis;
            g.setColor(Color.white);
            g.drawString("Sample length: " + mn + ":" + sc + "." + ms, 550, 274);
            if (this.isPlaying) {
                this.secs = this.posmillis;
            }
            mins = (int) (this.secs / 60.0F);
            scs = (int) this.secs % 60;
            millis = (int) (this.secs * 100.0F) % 100;
            mn = ((mins < 10) ? "0" : "") + mins;
            sc = ((scs < 10) ? "0" : "") + scs;
            ms = ((millis < 10) ? "0" : "") + millis;
            g.setColor(Color.white);
            g.drawString("Elapsed Time: " + mn + ":" + sc + "." + ms, 4, 274);
            g.drawImage(hag, poshx, oldhagy, hag.getWidth(this) * 2, hag.getHeight(this) * 2, this);
            if (!isMp3 && !displayinit && !isPlaying) {
                g.setColor(Color.white);
                g.drawString("WAVtoCPC", poshx + 50, oldhagy + 36);
            } else if (isMp3) {
                g.setColor(Color.red);
                g.drawString("Loading audio", poshx + 50, oldhagy + 36);
            }
            if (--poshx < -120) poshx = 700;
            if (isMp3) {
                g.drawImage(
                        trantor,
                        trantorpos,
                        160,
                        trantor.getWidth(this) * 2,
                        trantor.getHeight(this) * 2,
                        this);
                trantorpos += 2;
                if (trantorpos > 690) trantorpos = -90;
            } else trantorpos = -90;
            if (this.isPlaying) {
                g.setColor(new Color(255, 255, 255, 100));
                g.fillRect(this.pos - 5, 0, 11, 258);
                g.setColor(Color.red);
                g.drawLine(this.pos, 0, this.pos, 258);

                this.posp++;
                if (this.posp > 720) {
                    this.posp = 0;
                }
            } else {
                this.posp = 0;
            }
            this.jLabel1.setIcon(new ImageIcon(this.ondisplay));
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    int oldhagx = 900;

    int oldhagy = 60;

    Image pumpkin;

    Image hag;

    Image trantor;

    Image homebase;

    Image homesmoke;

    int trantorpos = -90;

    float secs;

    FileDialog dia;

    String filepath;

    String filename;

    boolean wasplaying;

    CheckDOS chkdos;

    boolean skip;

    boolean disabled;

    Converter converter;

    boolean isReading;

    boolean isMp3;

    private static final float ALPHA = 0.75F;

    byte[] buffer;

    BufferedImage display;

    BufferedImage ondisplay;

    int[] volumes1;

    int[] volumeTable;

    int[][] volumes;

    int[] volume;

    boolean inverted;

    boolean raw_sample;

    protected int[] compare;

    byte[] left;

    byte[] right;

    byte[] export;

    int nibbleLeft;

    int nibbleRight;

    FileDialog saveAs;

    protected byte[] SOURCEFILE;

    protected byte[] RESULT;

    protected byte[] HEADER;

    protected String internalname;

    protected int namepos;

    protected int filetypepos;

    protected int datalengthpos;

    protected int datalocationpos;

    protected int firstblockpos;

    protected int filelengthpos;

    protected int execaddresspos;

    protected int lengthpos;

    protected int checksumpos;

    int newlinepos;

    private JSlider booster;

    private JCheckBox filter;

    private JCheckBox halfRate;

    private JButton jButton1;

    private JButton jButton2;

    private JButton jButton3;

    private JCheckBox jCheckBox1;

    private JCheckBox jCheckBox2;

    private JLabel jLabel1;

    private JLabel jLabel10;

    private JLabel jLabel11;

    private JLabel jLabel12;

    private JLabel jLabel13;

    private JLabel jLabel14;

    private JLabel jLabel15;

    private JLabel jLabel16;

    private JLabel jLabel17;

    private JLabel jLabel18;

    private JLabel jLabel19;

    private JLabel jLabel2;

    private JLabel jLabel20;

    private JLabel jLabel21;

    private JLabel jLabel3;

    private JLabel jLabel4;

    private JLabel jLabel5;

    private JLabel jLabel6;

    private JLabel jLabel7;

    private JLabel jLabel8;

    private JLabel jLabel9;

    private JPanel jPanel1;

    private JPanel jPanel2;

    private JPanel jPanel3;

    private JCheckBox mono;

    private JCheckBox normalize;

    private JCheckBox seperate;

    private JComboBox<String> sfreq;

    private JCheckBox to14;

    private JComboBox<String> vol;

    private JSlider vol1;

    private JSlider vol10;

    private JSlider vol11;

    private JSlider vol12;

    private JSlider vol13;

    private JSlider vol14;

    private JSlider vol15;

    private JSlider vol16;

    private JSlider vol2;

    private JSlider vol3;

    private JSlider vol4;

    private JSlider vol5;

    private JSlider vol6;

    private JSlider vol7;

    private JSlider vol8;

    private JSlider vol9;

    private JSlider volumeSet;
    private final JLabel boostLabel = new JLabel("Boost 250%");

    private java.util.function.Supplier<jemu.core.device.Computer> target;
    private boolean transferring;

    public WAVtoCPC(java.util.function.Supplier<jemu.core.device.Computer> target) {
        this();
        this.target = target;
    }

    public WAVtoCPC() {
        this.dia = new FileDialog(this, "Import", 0);
        this.wasplaying = false;
        this.chkdos = new CheckDOS();
        this.skip = true;
        this.disabled = false;
        this.converter = new Converter();
        this.isReading = false;
        this.isMp3 = false;
        this.buffer = new byte[16384];
        this.display = new BufferedImage(696, 280, 2);
        this.ondisplay = new BufferedImage(696, 280, 1);
        this.volumes1 = new int[] {236, 197, 161, 131, 103, 80, 56, 40, 29, 19, 14, 10, 7, 5, 2, 0};
        this.volumeTable = new int[16];
        this.volumes =
                new int[][] {
                    {236, 197, 161, 131, 103, 80, 56, 40, 29, 19, 14, 10, 7, 5, 2, 0},
                    {197, 161, 131, 103, 80, 56, 40, 29, 19, 14, 10, 7, 5, 2, 1, 0},
                    {255, 214, 180, 143, 113, 90, 65, 40, 34, 21, 15, 10, 6, 4, 3, 0},
                    {214, 180, 143, 113, 90, 65, 40, 34, 21, 15, 10, 6, 4, 3, 2, 0},
                    {180, 143, 113, 90, 65, 40, 34, 21, 15, 10, 6, 4, 3, 2, 1, 0},
                    {255, 180, 128, 90, 64, 45, 32, 23, 16, 11, 8, 6, 4, 3, 2, 0},
                    {180, 128, 90, 64, 45, 32, 23, 16, 11, 8, 6, 4, 3, 2, 1, 0}
                };
        this.volume = new int[16];
        this.inverted = true;
        this.raw_sample = true;
        this.compare =
                new int[] {
                    11, 11, 11, 12, 12, 12, 12, 12, 12, 12,
                    12, 12, 12, 12, 12, 12, 12, 12, 12, 12,
                    12, 12, 12, 12, 12, 12, 12, 12, 12, 12,
                    12, 12, 12, 13, 13, 13, 13, 13, 13, 13,
                    13, 13, 13, 13, 13, 13, 13, 13, 13, 13,
                    13, 13, 13, 13, 13, 13, 13, 13, 13, 13,
                    13, 13, 13, 13, 13, 13, 13, 13, 13, 14,
                    14, 14, 14, 14, 14, 14, 14, 14, 14, 14,
                    14, 14, 14, 14, 14, 14, 14, 14, 14, 14,
                    14, 14, 14, 14, 14, 14, 14, 14, 14, 14,
                    14, 14, 14, 14, 14, 14, 14, 14, 15, 15,
                    15, 15, 15, 15, 15, 15, 15, 15, 15, 15,
                    15, 15, 15, 15, 15, 15, 15, 15, 0, 0,
                    1, 1, 1, 2, 2, 3, 3, 3, 4, 4,
                    4, 4, 5, 5, 5, 5, 5, 6, 6, 6,
                    6, 6, 6, 6, 6, 6, 6, 7, 7, 7,
                    7, 7, 7, 7, 7, 7, 7, 7, 8, 8,
                    8, 8, 8, 8, 8, 8, 8, 8, 8, 8,
                    8, 8, 8, 8, 9, 9, 9, 9, 9, 9,
                    9, 9, 9, 9, 9, 9, 9, 9, 9, 9,
                    9, 9, 9, 9, 9, 9, 9, 9, 10, 10,
                    10, 10, 10, 10, 10, 10, 10, 10, 10, 10,
                    10, 10, 10, 10, 10, 10, 10, 10, 10, 10,
                    10, 11, 11, 11, 11, 11, 11, 11, 11, 11,
                    11, 11, 11, 11, 11, 11, 11, 11, 11, 11,
                    11, 11, 11, 11, 11, 11
                };
        this.HEADER = new byte[128];
        this.internalname = "           ";
        this.namepos = 1;
        this.filetypepos = 18;
        this.datalengthpos = 19;
        this.datalocationpos = 21;
        this.firstblockpos = 23;
        this.filelengthpos = 24;
        this.execaddresspos = 26;
        this.lengthpos = 64;
        this.checksumpos = 67;
        this.newlinepos = 0;
        hag = loadEffect("hagleft.gif");
        pumpkin = loadEffect("pumpkin.gif");
        trantor = loadEffect("trantor.gif");
        homebase = loadEffect("homebase.png");
        homesmoke = loadEffect("smoke.gif");
        initComponents();
        initPlay();
        fillTable();
        addWindowListener(
                new java.awt.event.WindowAdapter() {
                    public void windowClosed(java.awt.event.WindowEvent e) {
                        fireUpdate.stop();
                        isPlaying = false;
                        if (line != null) {
                            line.stop();
                            line.flush();
                            line.close();
                        }
                    }
                });
        addComponentListener(
                new java.awt.event.ComponentAdapter() {
                    public void componentShown(java.awt.event.ComponentEvent e) {
                        fireUpdate.start();
                    }

                    public void componentHidden(java.awt.event.ComponentEvent e) {
                        fireUpdate.stop();
                    }
                });
        this.fireUpdate.start();
    }

    public void Import() {
        this.dia.setFile("*.wav; *.raw; *.sample; *.bin; *.mp3");
        this.dia.setVisible(true);
        if (this.dia.getFile() != null) {
            this.newname = this.dia.getFile();
            this.filename = this.dia.getFile();
            this.linepos = this.newlinepos = 0;
            this.wasplaying = false;
            if (this.line != null) {
                this.line.stop();
                this.line.flush();
                this.line.close();
            }
            this.isPlaying = false;
            if (this.mono.isSelected()) {
                ImportMono(this.dia.getDirectory(), this.dia.getFile());
            } else if (this.dia.getFile().toLowerCase().endsWith(".sample")) {
                ImportSample(this.dia.getDirectory(), this.dia.getFile());
            } else if (this.dia.getFile().toLowerCase().endsWith(".bin")) {
                ImportRawSample(this.dia.getDirectory(), this.dia.getFile());
            } else if (this.dia.getFile().toLowerCase().endsWith(".mp3")) {
                ImportMP3(this.dia.getDirectory(), this.dia.getFile());
            } else {
                Import(this.dia.getDirectory(), this.dia.getFile());
            }
            this.displayinit = true;
        }
    }

    public int getDWord(byte[] buffer, int offs) {
        return buffer[offs] & 0xFF
                | (buffer[offs + 1] & 0xFF) << 8
                | (buffer[offs + 2] & 0xFF) << 16
                | (buffer[offs + 3] & 0xFF) << 24;
    }

    public byte[] ImportRawSample(String path, String file) {
        this.filepath = path;
        this.filename = file;
        File a = new File(path + file);
        byte[] check = new byte[256];
        try {
            BufferedInputStream bin = new BufferedInputStream(new FileInputStream(a));
            bin.read(check);
            bin.close();
        } catch (Exception exception) {
        }
        boolean hasAmsdos = this.chkdos.CheckAMSDOS(check);
        System.out.println("Has AMSDOS header: " + hasAmsdos);
        int size = (int) a.length() - (hasAmsdos ? 128 : 0);
        if (!file.toLowerCase().contains("samp1.bin")) {
            try {
                BufferedInputStream bin = new BufferedInputStream(new FileInputStream(a));
                byte[] sample = new byte[size + (hasAmsdos ? 128 : 0)];
                bin.read(sample);
                bin.close();
                if (hasAmsdos) {
                    byte[] ams = new byte[size];
                    System.arraycopy(sample, 128, ams, 0, ams.length);
                    sample = new byte[ams.length];
                    System.arraycopy(ams, 0, sample, 0, sample.length);
                }
                this.skip = false;
                if (!this.mono.isSelected()) {
                    ImportSample(sample, path + file);
                }
                checkLine(true);
                return sample;
            } catch (Exception exception) {
            }
        }
        String first = "SAMP";
        int f = 1;
        a = new File(path + first + f + ".BIN");
        if (!a.exists()) {
            return null;
        }
        while (a.exists()) {
            f++;
            a = new File(path + first + f + ".BIN");
        }
        f--;
        byte[] buffer = new byte[16512];
        byte[] samples = new byte[16384 * f];
        int off = 0;
        for (int i = 1; i <= f; i++) {
            try {
                BufferedInputStream bin =
                        new BufferedInputStream(new FileInputStream(path + first + i + ".BIN"));
                bin.read(buffer);
                bin.close();
                System.arraycopy(buffer, 128, samples, off, 16384);
                off += 16384;
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        this.skip = false;
        if (!this.mono.isSelected()) {
            ImportSample(samples, path + file);
        }
        checkLine(true);
        return samples;
    }

    protected void enablePanel(boolean dis) {
        this.jButton1.setEnabled(dis);
        this.normalize.setEnabled(dis);
        this.booster.setEnabled(dis);
        this.seperate.setEnabled(dis);
        this.vol.setEnabled(dis);
        this.jCheckBox1.setEnabled(dis);
        this.jButton2.setEnabled(dis);
        this.jCheckBox2.setEnabled(dis);
        this.sfreq.setEnabled(dis);
        this.filter.setEnabled(dis);
        this.halfRate.setEnabled(dis);
        this.jButton3.setEnabled(dis);
        if (dis) {
            this.to14.setEnabled(this.mono.isSelected());
            this.normalize.setEnabled(true);
            this.booster.setEnabled(true);
            this.seperate.setEnabled(!this.mono.isSelected());
            this.vol.setEnabled(!this.mono.isSelected());
            this.jCheckBox1.setEnabled(!this.mono.isSelected());
            this.filter.setEnabled(!this.mono.isSelected());
            this.halfRate.setEnabled(!this.mono.isSelected());
        }
    }

    public void ImportSample(String path, String file) {
        this.filepath = path;
        this.filename = file;
        this.raw_sample = this.filename.toLowerCase().endsWith(".raw");
        path = path + "/";
        try {
            File a = new File(path + file);
            byte[] data = new byte[(int) a.length()];
            BufferedInputStream bos = new BufferedInputStream(new FileInputStream(a));
            bos.read(data);
            bos.close();
            this.skip = true;
            ImportSample(data, path + file);
            checkLine(true);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void Import(String path, String file) {
        if (this.disabled) {
            return;
        }
        if (this.mono.isSelected()) {
            ImportMono(path, file);
            return;
        }
        if (file.toLowerCase().endsWith(".mp3")) {
            System.out.println(this.wasplaying);
            ImportMP3(path, file);
        }
        if (file.toLowerCase().endsWith(".sample")) {
            ImportSample(path, file);
            return;
        }
        if (file.toLowerCase().endsWith(".bin")) {
            ImportRawSample(path, file);
            return;
        }
        path = path + "/";
        try {
            File a = new File(path + file);
            byte[] data = new byte[(int) a.length()];
            BufferedInputStream bos = new BufferedInputStream(new FileInputStream(a));
            bos.read(data);
            bos.close();
            int frequency = getDWord(data, 24) & 0xFFFF;
            int error = 0;
            if (frequency != 8000
                    && frequency != 11025
                    && frequency != 12000
                    && frequency != 16000) {
                error = 1;
            }
            frequency /= 1000;
            int bits = getWord(data, 34) & 0xFFFF;
            if (bits != 8) {
                error += 2;
            }
            if (error > 0) {
                ImportMP3(path, file);
                return;
            }
            switch (frequency) {
                case 16:
                    if (this.halfRate.isSelected()) {
                        this.sfreq.setSelectedIndex(3);
                    } else {
                        this.sfreq.setSelectedIndex(0);
                    }
                    ImportMP3(path, file);
                    return;
                case 12:
                    if (this.halfRate.isSelected()) {
                        this.sfreq.setSelectedIndex(4);
                        break;
                    }
                    this.sfreq.setSelectedIndex(1);
                    break;
                case 11:
                    if (this.halfRate.isSelected()) {
                        this.sfreq.setSelectedIndex(5);
                        break;
                    }
                    this.sfreq.setSelectedIndex(2);
                    break;
                case 8:
                    if (this.halfRate.isSelected()) {
                        this.sfreq.setSelectedIndex(6);
                        break;
                    }
                    this.sfreq.setSelectedIndex(3);
                    break;
            }
            this.filepath = path;
            this.filename = file;
            this.raw_sample = this.filename.toLowerCase().endsWith(".raw");
            System.out.println(bits);
            byte[] wav = new byte[data.length - 44];
            System.arraycopy(data, 44, wav, 0, wav.length);
            int idx = 0;
            int bytetoggle = this.bytechange;
            for (int i = 0; i < wav.length - 2; i += 2) {
                data[idx++] = wav[i];
                data[idx++] = wav[i + 1];
                if (this.sfreq.getSelectedIndex() == 0
                        && !this.halfRate.isSelected()
                        && i % this.bytechange == 0) {
                    if (this.bytechange == bytetoggle) {
                        this.bytechange = bytetoggle + 1;
                    } else {
                        this.bytechange = bytetoggle;
                    }
                    i += 2;
                }
            }
            wav = new byte[idx];
            if (this.halfRate.isSelected()) {
                int sized = data.length / 2;
                if (sized % 2 == 1) {
                    sized++;
                }
                byte[] halfed = new byte[sized];
                byte[] halfeds = new byte[sized];
                int off = 0;
                for (int j = 0; j < halfed.length; j += 2) {
                    try {
                        halfed[j] = data[off];
                        halfed[j + 1] = data[off + 1];
                        halfeds[j] = data[off + 2];
                        halfeds[j + 1] = data[off + 3];
                        off += 4;
                    } catch (Exception e) {
                        break;
                    }
                }
                wav = new byte[halfed.length];
                if (this.filter.isSelected()) {
                    Filter(halfed, halfeds);
                }
                System.arraycopy(halfed, 0, wav, 0, wav.length);
                Import(wav, path + file);
                checkLine(true);
                return;
            }
            if (this.filter.isSelected()) {
                Filter(data);
            }
            System.arraycopy(data, 0, wav, 0, wav.length);
            Import(wav, path + file);
            checkLine(true);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void ImportMP3(final String p, final String f) {
        if (this.disabled) {
            return;
        }
        if (this.isReading) {
            return;
        }
        this.isReading = true;
        enablePanel(false);
        Thread v =
                new Thread() {
                    public void run() {
                        String path = p;
                        String file = f;
                        path = path + "/";
                        try {
                            AudioInputStream inFileAIS;
                            File a = new File(path + file);
                            isMp3 = false;
                            byte[] mp3data = null;
                            if (file.toLowerCase().endsWith(".mp3")) {
                                isMp3 = true;
                                mp3data = converter.convertToArray(path + file);
                                if (newlinepos != 0) {
                                    newlinepos = pos;
                                }
                            }
                            float rate = SAMPLE_RATE[sfreq.getSelectedIndex()];
                            if (!mono.isSelected()
                                    && halfRate.isSelected()
                                    && sfreq.getSelectedIndex() == 0) {
                                rate = 16000.0F;
                            }
                            AudioFormat outDataFormat = new AudioFormat(rate, 16, 2, true, false);
                            if (mp3data != null && isMp3) {
                                ByteArrayInputStream bin = new ByteArrayInputStream(mp3data);
                                inFileAIS = AudioSystem.getAudioInputStream(bin);
                            } else {
                                inFileAIS = AudioSystem.getAudioInputStream(a);
                            }
                            AudioInputStream lowResAIS =
                                    AudioSystem.getAudioInputStream(outDataFormat, inFileAIS);
                            ByteArrayOutputStream os = new ByteArrayOutputStream();
                            copy(lowResAIS, os);
                            byte[] data =
                                    AudioNormalizer.signed16To8(
                                            os.toByteArray(),
                                            2,
                                            true,
                                            normalize.isSelected(),
                                            booster.getValue() / 100.0);
                            os.flush();
                            os.close();
                            inFileAIS.close();
                            isMp3 = false;
                            filepath = path;
                            filename = file;
                            byte[] wav = data.clone();
                            int idx = 0;
                            for (int i = 0; i < wav.length - 2; i += 2) {
                                data[idx++] = wav[i];
                                data[idx++] = wav[i + 1];
                            }
                            wav = new byte[idx];
                            if (halfRate.isSelected()) {
                                int sized = data.length / 2;
                                if (sized % 2 == 1) {
                                    sized++;
                                }
                                byte[] halfed = new byte[sized];
                                byte[] halfeds = new byte[sized];
                                int off = 0;
                                for (int j = 0; j < halfed.length; j += 2) {
                                    try {
                                        halfed[j] = data[off];
                                        halfed[j + 1] = data[off + 1];
                                        halfeds[j] = data[off + 2];
                                        halfeds[j + 1] = data[off + 3];
                                        off += 4;
                                    } catch (Exception e) {
                                        break;
                                    }
                                }
                                wav = new byte[halfed.length];
                                if (filter.isSelected()) {
                                    Filter(halfed, halfeds);
                                }
                                System.arraycopy(halfed, 0, wav, 0, wav.length);
                                Import(wav, path + file, true);
                                checkLine(true);
                                isReading = false;
                                enablePanel(true);
                                displayinit = true;
                                return;
                            }
                            if (filter.isSelected()) {
                                Filter(data);
                            }
                            System.arraycopy(data, 0, wav, 0, wav.length);
                            Import(wav, path + file, true);
                            checkLine(true);
                            if (wasplaying) {
                                Play();
                            }
                            displayinit = true;
                            wasplaying = false;
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                        isReading = false;
                        enablePanel(true);
                    }
                };
        v.start();
    }

    public void ImportMono(final String p, final String f) {
        if (this.disabled) {
            return;
        }
        if (this.isReading) {
            return;
        }
        this.isReading = true;
        enablePanel(false);
        Thread v =
                new Thread() {
                    public void run() {
                        String path = p;
                        String file = f;
                        path = path + "/";
                        try {
                            byte[] data;
                            File a = new File(path + file);
                            isMp3 = false;
                            byte[] mp3data = null;
                            if (file.toLowerCase().endsWith(".mp3")) {
                                isMp3 = true;
                                mp3data = converter.convertToArray(path + file);
                                if (newlinepos != 0) {
                                    newlinepos = pos;
                                }
                            }
                            float rate = SAMPLE_RATE[sfreq.getSelectedIndex()];
                            if (!mono.isSelected()
                                    && halfRate.isSelected()
                                    && sfreq.getSelectedIndex() == 0) {
                                rate = 16000.0F;
                            }
                            if (file.toLowerCase().endsWith(".mp3")
                                    || file.toLowerCase().endsWith(".wav")) {
                                AudioInputStream inFileAIS;
                                AudioFormat outDataFormat =
                                        new AudioFormat(rate, 16, 1, true, false);
                                if (mp3data != null && isMp3) {
                                    ByteArrayInputStream bin = new ByteArrayInputStream(mp3data);
                                    inFileAIS = AudioSystem.getAudioInputStream(bin);
                                } else {
                                    inFileAIS = AudioSystem.getAudioInputStream(a);
                                }
                                AudioInputStream lowResAIS =
                                        AudioSystem.getAudioInputStream(outDataFormat, inFileAIS);
                                ByteArrayOutputStream os = new ByteArrayOutputStream();
                                copy(lowResAIS, os);
                                data =
                                        AudioNormalizer.signed16To8(
                                                os.toByteArray(),
                                                1,
                                                false,
                                                normalize.isSelected(),
                                                booster.getValue() / 100.0);
                                os.flush();
                                os.close();
                                inFileAIS.close();
                            } else if (file.toLowerCase().endsWith(".sample")) {
                                BufferedInputStream bin =
                                        new BufferedInputStream(new FileInputStream(a));
                                data = new byte[(int) a.length()];
                                bin.read(data);
                                bin.close();
                                displayinit = true;
                            } else {
                                data = ImportRawSample(p, f);
                            }
                            isMp3 = false;
                            filepath = path;
                            filename = file;
                            byte[] wav = data.clone();
                            System.arraycopy(wav, 0, data, 0, wav.length - 2);
                            if (halfRate.isSelected()) {
                                int sized = data.length / 2;
                                if (sized % 2 == 1) {
                                    sized++;
                                }
                                byte[] halfed = new byte[sized];
                                int off = 0;
                                for (int i = 0; i < halfed.length; i++) {
                                    try {
                                        halfed[i] = data[off];
                                        off += 4;
                                    } catch (Exception e) {
                                        break;
                                    }
                                }
                                wav = new byte[halfed.length];
                                System.arraycopy(halfed, 0, wav, 0, wav.length);
                                ImportMono(wav, path + file);
                                checkLine(true);
                                isReading = false;
                                enablePanel(true);
                                displayinit = true;
                                return;
                            }
                            System.arraycopy(data, 0, wav, 0, wav.length);
                            ImportMono(wav, path + file);
                            checkLine(true);
                            isReading = false;
                            displayinit = true;
                            if (wasplaying) {
                                Play();
                            }
                            wasplaying = false;
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                        isReading = false;
                        enablePanel(true);
                    }
                };
        v.start();
    }

    void Filter(byte[] data, byte[] data2) {
        float[] input = new float[data.length];
        float[] prev = new float[data2.length];
        int off = 0;
        for (int i = 0; i < data.length - 200; i++) {
            input[i] = (data[i] & 0xFF) / 255.0F;
            prev[i] = (data2[i] & 0xFF) / 255.0F;
        }
        off = 0;
        float[] filtered = filter(input, prev);
        for (int j = 0; j < filtered.length; j++) {
            data[j] = (byte) (int) (filtered[j] * 255.0F);
        }
    }

    void Filter(byte[] data) {
        float[] input = new float[data.length];
        float[] prev = new float[data.length];
        int off = 0;
        for (int i = 0; i < data.length - 200; i++) {
            input[i] = (data[i] & 0xFF) / 255.0F;
            prev[i + 200] = (data[i] & 0xFF) / 255.0F;
        }
        off = 0;
        float[] filtered = filter(input, prev);
        for (int j = 0; j < filtered.length; j++) {
            data[j] = (byte) (int) (filtered[j] * 255.0F);
        }
    }

    public static float[] filter(float[] input, float[] prev) {
        if (input == null || prev == null) {
            throw new NullPointerException("input and prev float arrays must be non-NULL");
        }
        if (input.length != prev.length) {
            throw new IllegalArgumentException("input and prev must be the same length");
        }
        for (int i = 0; i < input.length; i++) {
            prev[i] = prev[i] + 0.75F * (input[i] - prev[i]);
        }
        return prev;
    }

    public static int hexValue(String source) {
        int result = 0;
        source = source.trim();
        for (int i = 0; i < source.length(); i++) {
            byte val = hexValue(source.charAt(i));
            result = (result << 4) + val;
        }
        return result;
    }

    public static byte hexValue(char value) {
        if (value >= 'a') {
            return (byte) (value - 97 + 10);
        }
        if (value > '9') {
            return (byte) (value - 65 + 10);
        }
        return (byte) (value - 48);
    }

    int swapNibbles(int x) {
        return (x & 0xF) << 4 | (x & 0xF0) >> 4;
    }

    protected void fillTable() {
        this.disabled = true;
        for (int i = 0; i < 16; i++) {
            if (this.vol.getSelectedIndex() != 7) {
                this.volumeTable[i] = this.volumes[this.vol.getSelectedIndex()][i];
            } else {
                this.volumeTable[i] = (i * 17 ^ 0xFFFFFFFF) & 0xFF;
            }
        }
        this.vol1.setValue(this.volumeTable[15]);
        this.vol2.setValue(this.volumeTable[14]);
        this.vol3.setValue(this.volumeTable[13]);
        this.vol4.setValue(this.volumeTable[12]);
        this.vol5.setValue(this.volumeTable[11]);
        this.vol6.setValue(this.volumeTable[10]);
        this.vol7.setValue(this.volumeTable[9]);
        this.vol8.setValue(this.volumeTable[8]);
        this.vol9.setValue(this.volumeTable[7]);
        this.vol10.setValue(this.volumeTable[6]);
        this.vol11.setValue(this.volumeTable[5]);
        this.vol12.setValue(this.volumeTable[4]);
        this.vol13.setValue(this.volumeTable[3]);
        this.vol14.setValue(this.volumeTable[2]);
        this.vol15.setValue(this.volumeTable[1]);
        this.vol16.setValue(this.volumeTable[0]);
        this.disabled = false;
    }

    protected int convertToPSG(byte in) {
        int val = in & 0xFF;
        if (this.inverted) {
            for (int i = 0; i < 16; i++) {
                if (val <= 255 - this.volume[i]) {
                    return 15 - i & 0xF;
                }
            }
        } else {
            for (int i = 0; i < 16; i++) {
                if (val >= this.volume[i]) {
                    return 15 - i & 0xF;
                }
            }
        }
        return 0;
    }

    public byte[] normalize(byte[] sampleArray) {
        return AudioNormalizer.normalizeUnsigned8(sampleArray, 2, booster.getValue() / 100.0);
    }

    public byte[] CovertTo8Bit(byte[] sixteen) {
        byte[] eight = new byte[sixteen.length >> 1];
        for (int i = 0; i < eight.length; i++) {
            short sixteenBit = getWord(sixteen, i * 2);
            byte byteData = (byte) (sixteenBit >> 8 ^ 0x80);
            eight[i] = byteData;
        }
        return eight;
    }

    public void putWord(byte[] buffer, int offs, int data) {
        buffer[offs] = (byte) (data & 0xFF);
        buffer[offs + 1] = (byte) (data >> 8 & 0xFF);
    }

    public short getWord(byte[] buffer, int offs) {
        return (short) (buffer[offs] & 0xFF | buffer[offs + 1] << 8 & 0xFF00);
    }

    void defineVolume() {
        this.volume[0] = this.vol16.getValue();
        this.volume[1] = this.vol15.getValue();
        this.volume[2] = this.vol14.getValue();
        this.volume[3] = this.vol13.getValue();
        this.volume[4] = this.vol12.getValue();
        this.volume[5] = this.vol11.getValue();
        this.volume[6] = this.vol10.getValue();
        this.volume[7] = this.vol9.getValue();
        this.volume[8] = this.vol8.getValue();
        this.volume[9] = this.vol7.getValue();
        this.volume[10] = this.vol6.getValue();
        this.volume[11] = this.vol5.getValue();
        this.volume[12] = this.vol4.getValue();
        this.volume[13] = this.vol3.getValue();
        this.volume[14] = this.vol2.getValue();
        this.volume[15] = this.vol1.getValue();
        this.jLabel3.setText("" + this.volume[15]);
        this.jLabel4.setText("" + this.volume[14]);
        this.jLabel5.setText("" + this.volume[13]);
        this.jLabel6.setText("" + this.volume[12]);
        this.jLabel7.setText("" + this.volume[11]);
        this.jLabel8.setText("" + this.volume[10]);
        this.jLabel9.setText("" + this.volume[9]);
        this.jLabel10.setText("" + this.volume[8]);
        this.jLabel11.setText("" + this.volume[7]);
        this.jLabel12.setText("" + this.volume[6]);
        this.jLabel13.setText("" + this.volume[5]);
        this.jLabel14.setText("" + this.volume[4]);
        this.jLabel15.setText("" + this.volume[3]);
        this.jLabel16.setText("" + this.volume[2]);
        this.jLabel17.setText("" + this.volume[1]);
        this.jLabel18.setText("" + this.volume[0]);
    }

    public void ImportSample(byte[] sample, String file) {
        defineVolume();
        int skipme = this.skip ? 16384 : 0;
        if (sample.length < 32768) {
            skipme = 0;
        }
        this.export = new byte[sample.length - skipme];
        System.arraycopy(sample, skipme, this.export, 0, this.export.length);
        this.left = new byte[this.export.length];
        this.right = new byte[this.export.length];
        int off = 0;
        for (int i = 0; i < this.export.length; i++) {
            String byt = Integer.toHexString(this.export[i] & 0xFF).toUpperCase();
            int len = byt.length();
            if (len > 2) {
                byt = byt.substring(len - 2);
            } else if (len < 2) {
                byt = "0" + byt;
            }
            String leftNibble = "" + byt.charAt(1);
            String rightNibble = "" + byt.charAt(0);
            this.left[off] = (byte) Integer.parseInt(leftNibble, 16);
            this.right[off++] = (byte) Integer.parseInt(rightNibble, 16);
        }
        this.display = new BufferedImage(696, 280, 2);
        Graphics d = this.display.createGraphics();
        int step = Math.max(1, this.left.length / 1392);
        d.setColor(Color.white);
        d.drawLine(0, 128, 696, 128);
        int ti = 0, lastLeft = 256, lastRight = 256;
        for (int j = 0; j < 16; j++) {
            int posy = j * 8;
            d.setColor(Color.lightGray);
            d.drawLine(0, posy, 800, posy);
            d.drawLine(0, posy + 128, 800, posy + 128);
        }
        BufferedImage ldisplay = new BufferedImage(1392, 560, 2);
        Graphics s = ldisplay.createGraphics();
        int k;
        for (k = 0; k < this.left.length; k += step) {
            s.setColor(Color.yellow);
            s.drawLine(ti, lastLeft, ti, this.left[k] * 16);
            lastLeft = this.left[k] * 16 & 0xFF;
            s.setColor(Color.green);
            s.drawLine(ti, lastRight + 256, ti++, this.right[k] * 16 + 256);
            lastRight = this.right[k] * 16 & 0xFF;
        }
        Image conv = ldisplay.getScaledInstance(696, -1, 4);
        d.drawImage(conv, 0, 0, 696, 280, null);
        d.setColor(Color.black);
        d.fillRect(0, 0, 10, 400);
        d.setFont(new Font("Verdana", 1, 8));
        for (int m = 0; m < 16; m++) {
            int posy = m * 8;
            d.setColor(Color.white);
            d.drawString(Integer.toHexString(m).toUpperCase(), 3, posy + 8);
            d.drawString(Integer.toHexString(m).toUpperCase(), 3, posy + 136);
            d.drawString(Integer.toHexString(m).toUpperCase(), 3, posy + 8);
            d.drawString(Integer.toHexString(m).toUpperCase(), 3, posy + 136);
            d.drawString(Integer.toHexString(m).toUpperCase(), 684, posy + 8);
            d.drawString(Integer.toHexString(m).toUpperCase(), 684, posy + 136);
            d.drawString(Integer.toHexString(m).toUpperCase(), 684, posy + 8);
            d.drawString(Integer.toHexString(m).toUpperCase(), 684, posy + 136);
        }
        while (file.contains("/")) {
            file = file.substring(1);
        }
        while (file.contains("\\")) {
            file = file.substring(1);
        }
        double banksused = this.export.length / 16384.0D;
        double rest = banksused - (int) banksused;
        int banks = (int) banksused;
        if (rest > 0.0D) {
            banks++;
        }
        if (banks > 255) {
            this.jButton2.setBackground(Color.red);
        } else {
            this.jButton2.setBackground(this.jButton3.getBackground());
        }
        double samplesize = this.export.length / 1024.0D;
        int size = (int) samplesize;
        rest = samplesize - (int) samplesize;
        String dot = "";
        if (rest > 0.0D) {
            rest *= 10.0D;
            dot = "." + (int) rest;
        }
        String ending = "";
        if (file.length() > 20) {
            String fil = file;
            while (fil.contains(".")) {
                fil = fil.substring(1);
            }
            ending = "(...)." + fil;
        }
        while (file.length() > 20) {
            file = file.substring(0, file.length() - 1);
        }
        file = file + ending;
        setTitle(
                "JEMU WAV2CPC - Markus Hohmann - ["
                        + file
                        + "] - "
                        + banks
                        + " Banks / "
                        + size
                        + dot
                        + "kb");
        if (this.wasplaying) {
            Play();
        }
        this.wasplaying = false;
    }

    public void Import(byte[] sample, String file) {
        Import(sample, file, false);
    }

    private void Import(byte[] sample, String file, boolean alreadyNormalized) {
        if (this.normalize.isSelected() && !alreadyNormalized) {
            sample = normalize(sample);
        }
        this.export = new byte[sample.length / 2];
        this.left = new byte[this.export.length];
        this.right = new byte[this.export.length];
        int index = 0;
        defineVolume();
        int seperator =
                this.seperate.isSelected() ? this.seperation[this.sfreq.getSelectedIndex()] : 0;
        for (int i = 0; i < sample.length; i += 2) {
            try {
                if (i > seperator) {
                    this.nibbleLeft = convertToPSG(sample[i - seperator]);
                } else {
                    this.nibbleLeft = 9;
                }
                this.nibbleRight = convertToPSG(sample[i + 1]);
                byte stereoByte = (byte) (this.nibbleLeft | this.nibbleRight << 4);
                this.left[index] = (byte) this.nibbleLeft;
                this.right[index] = (byte) this.nibbleRight;
                if (stereoByte == -1) {
                    stereoByte = -2;
                }
                this.export[index++] = stereoByte;
            } catch (Exception e) {
                e.printStackTrace();
                break;
            }
        }
        this.display = new BufferedImage(696, 280, 2);
        Graphics d = this.display.createGraphics();
        d.setColor(Color.black);
        int step = Math.max(1, this.left.length / 1392);
        d.setColor(Color.white);
        d.drawLine(0, 128, 696, 128);
        int ti = 0, lastLeft = 256, lastRight = 256;
        for (int j = 0; j < 16; j++) {
            int posy = j * 8;
            d.setColor(Color.lightGray);
            d.drawLine(0, posy, 800, posy);
            d.drawLine(0, posy + 128, 800, posy + 128);
        }
        BufferedImage ldisplay = new BufferedImage(1392, 560, 2);
        Graphics s = ldisplay.createGraphics();
        int k;
        for (k = 0; k < this.left.length; k += step) {
            s.setColor(Color.yellow);
            s.drawLine(ti, lastLeft, ti, this.left[k] * 16);
            lastLeft = this.left[k] * 16 & 0xFF;
            s.setColor(Color.green);
            s.drawLine(ti, lastRight + 256, ti++, this.right[k] * 16 + 256);
            lastRight = this.right[k] * 16 & 0xFF;
        }
        Image conv = ldisplay.getScaledInstance(696, -1, 4);
        d.drawImage(conv, 0, 0, 696, 280, null);
        d.setColor(Color.black);
        d.fillRect(0, 0, 10, 400);
        d.setFont(new Font("Verdana", 1, 8));
        for (int m = 0; m < 16; m++) {
            int posy = m * 8;
            d.setColor(Color.white);
            d.drawString(Integer.toHexString(m).toUpperCase(), 3, posy + 8);
            d.drawString(Integer.toHexString(m).toUpperCase(), 3, posy + 136);
            d.drawString(Integer.toHexString(m).toUpperCase(), 3, posy + 8);
            d.drawString(Integer.toHexString(m).toUpperCase(), 3, posy + 136);
            d.drawString(Integer.toHexString(m).toUpperCase(), 684, posy + 8);
            d.drawString(Integer.toHexString(m).toUpperCase(), 684, posy + 136);
            d.drawString(Integer.toHexString(m).toUpperCase(), 684, posy + 8);
            d.drawString(Integer.toHexString(m).toUpperCase(), 684, posy + 136);
        }
        index = 0;
        while (file.contains("/")) {
            file = file.substring(1);
        }
        while (file.contains("\\")) {
            file = file.substring(1);
        }
        String ending = "";
        if (file.length() > 20) {
            String fil = file;
            while (fil.contains(".")) {
                fil = fil.substring(1);
            }
            ending = "(...)." + fil;
        }
        while (file.length() > 20) {
            file = file.substring(0, file.length() - 1);
        }
        file = file + ending;
        this.displayinit = true;
        double banksused = this.export.length / 16384.0D;
        double rest = banksused - (int) banksused;
        int banks = (int) banksused;
        if (rest > 0.0D) {
            banks++;
        }
        if (banks > 255) {
            this.jButton2.setBackground(Color.red);
        } else {
            this.jButton2.setBackground(this.jButton3.getBackground());
        }
        double samplesize = this.export.length / 1024.0D;
        int size = (int) samplesize;
        rest = samplesize - (int) samplesize;
        String dot = "";
        if (rest > 0.0D) {
            rest *= 10.0D;
            dot = "." + (int) rest;
        }
        setTitle(
                "JEMU WAV2CPC - Markus Hohmann - ["
                        + file
                        + "] - "
                        + banks
                        + " Banks / "
                        + size
                        + dot
                        + "kb");
    }

    public void ImportMono(byte[] sample, String file) {
        this.export = new byte[sample.length];
        this.left = new byte[this.export.length];
        this.right = new byte[this.export.length];
        defineVolume();
        for (int i = 0; i < sample.length; i++) {
            try {
                int audioByte = sample[i] & 0xFF;
                if (audioByte == 255) {
                    audioByte = -2;
                }
                this.right[i] = (byte) (audioByte ^ 0x80);
                this.left[i] = (byte) (audioByte ^ 0x80);
                this.export[i] = (byte) audioByte;
            } catch (Exception e) {
                e.printStackTrace();
                break;
            }
        }
        this.display = new BufferedImage(696, 280, 2);
        Graphics d = this.display.createGraphics();
        int step = Math.max(1, this.left.length / 1392);
        d.setColor(Color.white);
        d.drawLine(0, 128, 696, 128);
        int ti = 0, lastLeft = 256, lastRight = 256;
        int banks = this.export.length / 16384 + 1;
        for (int j = 0; j < 16; j++) {
            int posy = j * 8;
            d.setColor(Color.lightGray);
            d.drawLine(0, posy, 800, posy);
            d.drawLine(0, posy + 128, 800, posy + 128);
        }
        BufferedImage ldisplay = new BufferedImage(1392, 560, 2);
        Graphics s = ldisplay.createGraphics();
        int k;
        for (k = 0; k < this.left.length; k += step) {
            s.setColor(Color.CYAN);
            s.drawLine(ti, lastLeft, ti++, (this.left[k] & 0xFF) * 2);
            lastLeft = (this.left[k] & 0xFF) * 2;
        }
        Image conv = ldisplay.getScaledInstance(696, -1, 4);
        d.drawImage(conv, 0, 0, 696, 280, null);
        d.setColor(Color.black);
        d.fillRect(0, 0, 10, 400);
        d.setFont(new Font("Verdana", 1, 8));
        for (int m = 0; m < 16; m++) {
            int posy = m * 8;
            d.setColor(Color.white);
            d.drawString(Integer.toHexString(m).toUpperCase(), 3, posy + 8);
            d.drawString(Integer.toHexString(m).toUpperCase(), 3, posy + 136);
            d.drawString(Integer.toHexString(m).toUpperCase(), 3, posy + 8);
            d.drawString(Integer.toHexString(m).toUpperCase(), 3, posy + 136);
            d.drawString(Integer.toHexString(m).toUpperCase(), 684, posy + 8);
            d.drawString(Integer.toHexString(m).toUpperCase(), 684, posy + 136);
            d.drawString(Integer.toHexString(m).toUpperCase(), 684, posy + 8);
            d.drawString(Integer.toHexString(m).toUpperCase(), 684, posy + 136);
        }
        while (file.contains("/")) {
            file = file.substring(1);
        }
        while (file.contains("\\")) {
            file = file.substring(1);
        }
        if (banks > 255) {
            this.jButton2.setBackground(Color.red);
        } else {
            this.jButton2.setBackground(this.jButton3.getBackground());
        }
        String ending = "";
        if (file.length() > 20) {
            String fil = file;
            while (fil.contains(".")) {
                fil = fil.substring(1);
            }
            ending = "(...)." + fil;
        }
        while (file.length() > 20) {
            file = file.substring(0, file.length() - 1);
        }
        file = file + ending;
        this.displayinit = true;
        setTitle(
                "JEMU WAV2CPC - Markus Hohmann - ["
                        + file
                        + "] - "
                        + banks
                        + " Banks / "
                        + (this.export.length / 1024)
                        + "kb");
    }

    public void Save() {
        writeSamples();
    }

    private void sendToCPC(JButton button) {
        final jemu.core.device.Computer machine = target == null ? null : target.get();
        if (!CPCSampleTransfer.supports(machine)) {
            JOptionPane.showMessageDialog(
                    this,
                    "Select a CPC or CPC Plus and leave it at the BASIC prompt.",
                    "WAV2CPC",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (transferring || isReading) return;
        if (export == null || export.length == 0) {
            JOptionPane.showMessageDialog(
                    this, "Import a sample first.", "WAV2CPC", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        final byte[] sample = export.clone();
        final boolean isMono = mono.isSelected();
        final int rate =
                isMono && !to14.isSelected() && sfreq.getSelectedIndex() == 0
                        ? 7
                        : sfreq.getSelectedIndex();
        transferring = true;
        button.setEnabled(false);
        button.setText("Assembling...");
        new javax.swing.SwingWorker<jemu.util.assembler.Z80Assembler.Result, Void>() {
            protected jemu.util.assembler.Z80Assembler.Result doInBackground() throws Exception {
                return CPCSampleTransfer.assemble(sample.length, isMono, rate);
            }

            protected void done() {
                try {
                    jemu.util.assembler.Z80Assembler.Result compiled = get();
                    if (!isDisplayable()) return;
                    if (target.get() != machine)
                        throw new IllegalStateException(
                                "Selected computer changed; send the sample again.");
                    isPlaying = false;
                    if (line != null) {
                        line.stop();
                        line.flush();
                    }
                    boolean running = machine.isRunning();
                    boolean loaded = false;
                    machine.stop();
                    try {
                        CPCSampleTransfer.load(machine, sample, compiled);
                        CPCSampleTransfer.autotype(machine);
                        loaded = true;
                    } finally {
                        if (running || loaded) machine.start();
                    }
                    setTitle("JEMU WAV2CPC - sent " + sample.length + " bytes to CPC4MB RAM");
                    if (machine.getDisplay() != null) machine.getDisplay().requestFocusInWindow();
                } catch (Exception ex) {
                    Throwable cause =
                            ex instanceof java.util.concurrent.ExecutionException
                                    ? ex.getCause()
                                    : ex;
                    JOptionPane.showMessageDialog(
                            WAVtoCPC.this,
                            cause.getMessage(),
                            "WAV2CPC transfer",
                            JOptionPane.ERROR_MESSAGE);
                } finally {
                    transferring = false;
                    button.setEnabled(true);
                    button.setText("Play in CPC");
                }
            }
        }.execute();
    }

    public byte[] getBinHeader(int start, int length, String intname) {
        int type = 2;
        int exec = 0;
        this.HEADER = new byte[128];
        while (intname.contains(".")) {
            intname = intname.substring(0, intname.length() - 1);
        }
        while (intname.length() > 11) {
            intname = intname.substring(0, intname.length() - 1);
        }
        intname = intname.toUpperCase();
        try {
            System.arraycopy("           ".getBytes("UTF-8"), 0, this.HEADER, this.namepos, 11);
            System.arraycopy(
                    intname.getBytes("UTF-8"), 0, this.HEADER, this.namepos, intname.length());
        } catch (Exception exception) {
        }
        this.HEADER[this.filetypepos] = (byte) type;
        Util.putWord(this.HEADER, this.datalengthpos, length);
        Util.putWord(this.HEADER, this.datalocationpos, start);
        this.HEADER[this.firstblockpos] = -1;
        Util.putWord(this.HEADER, this.filelengthpos, length);
        Util.putWord(this.HEADER, this.execaddresspos, exec);
        Util.put24Bit(this.HEADER, this.lengthpos, length);
        Util.put24Bit(this.HEADER, this.checksumpos, ChecksumAMSDOS(this.HEADER));
        return this.HEADER;
    }

    public int ChecksumAMSDOS(byte[] pHeader) {
        int Checksum = 0;
        for (int i = 0; i < 67; i++) {
            int CheckSumByte = pHeader[i] & 0xFF;
            Checksum += CheckSumByte;
        }
        return Checksum;
    }

    public void writeSamples() {
        if (export == null || export.length == 0) {
            JOptionPane.showMessageDialog(
                    this, "Import a sample first.", "WAV2CPC", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (saveAs == null)
            saveAs = new FileDialog(this, "Store player package (choose folder)", FileDialog.SAVE);
        saveAs.setFile("SAMP1.BIN");
        saveAs.setVisible(true);
        if (saveAs.getFile() == null) return;
        try {
            boolean isMono = mono.isSelected();
            int rate =
                    isMono && !to14.isSelected() && sfreq.getSelectedIndex() == 0
                            ? 7
                            : sfreq.getSelectedIndex();
            java.util.Map<String, byte[]> files =
                    CPCSampleExporter.build(
                            export, isMono, rate, SAMPLE_RATE[sfreq.getSelectedIndex()]);
            CPCSampleExporter.write(
                    java.nio.file.Paths.get(saveAs.getDirectory()), files, jCheckBox2.isSelected());
            JOptionPane.showMessageDialog(
                    this,
                    "Saved DISC.BAS, CODE.BIN and "
                            + ((export.length + 16383) / 16384)
                            + " sample banks.\nStart with RUN\"DISC\". The CPC needs enough expansion RAM for the sample.",
                    "WAV2CPC",
                    JOptionPane.INFORMATION_MESSAGE);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(
                    this, ex.getMessage(), "WAV2CPC save", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void initComponents() {
        this.dropTargetList = new ArrayList<>();
        DropListener myListener = new DropListener();
        registerDropListener(this.dropTargetList, this, myListener);
        this.jButton1 = new JButton();
        this.jLabel1 = new JLabel();
        this.normalize = new JCheckBox();
        this.booster = new JSlider();
        this.vol = new JComboBox<>();
        this.jLabel2 = new JLabel();
        this.vol1 = new JSlider();
        this.vol2 = new JSlider();
        this.vol4 = new JSlider();
        this.vol3 = new JSlider();
        this.vol8 = new JSlider();
        this.vol7 = new JSlider();
        this.vol6 = new JSlider();
        this.vol5 = new JSlider();
        this.vol9 = new JSlider();
        this.vol12 = new JSlider();
        this.vol11 = new JSlider();
        this.vol10 = new JSlider();
        this.vol15 = new JSlider();
        this.vol14 = new JSlider();
        this.vol13 = new JSlider();
        this.vol16 = new JSlider();
        this.jLabel3 = new JLabel();
        this.jLabel4 = new JLabel();
        this.jLabel5 = new JLabel();
        this.jLabel6 = new JLabel();
        this.jLabel7 = new JLabel();
        this.jLabel8 = new JLabel();
        this.jLabel9 = new JLabel();
        this.jLabel10 = new JLabel();
        this.jLabel11 = new JLabel();
        this.jLabel12 = new JLabel();
        this.jLabel13 = new JLabel();
        this.jLabel14 = new JLabel();
        this.jLabel15 = new JLabel();
        this.jLabel16 = new JLabel();
        this.jLabel17 = new JLabel();
        this.jLabel18 = new JLabel();
        this.jCheckBox1 = new JCheckBox();
        this.jButton2 = new JButton();
        this.jCheckBox2 = new JCheckBox();
        this.jButton3 = new JButton();
        this.jPanel1 = new JPanel();
        this.jPanel2 = new LevelPanel(true);
        this.jPanel3 = new LevelPanel(false);
        this.seperate = new JCheckBox();
        this.jLabel19 = new JLabel();
        this.sfreq = new JComboBox<>();
        this.filter = new JCheckBox();
        this.halfRate = new JCheckBox();
        this.jLabel20 = new JLabel();
        this.mono = new JCheckBox();
        this.to14 = new JCheckBox();
        this.jLabel21 = new JLabel();
        this.volumeSet = new JSlider();
        setDefaultCloseOperation(javax.swing.WindowConstants.DISPOSE_ON_CLOSE);
        setTitle("JEMU WAV2CPC - Markus Hohmann");
        fposx = wposx = Settings.getInt(Settings.WINDOW_POS_X, 100);
        fposy = wposy = Settings.getInt(Settings.WINDOW_POS_Y, 100);
        this.setLocation(fposx, fposy);
        setResizable(false);
        this.jButton1.setText("Import");
        this.jButton1.setFocusable(false);
        this.jButton1.addActionListener(
                new ActionListener() {
                    public void actionPerformed(ActionEvent evt) {
                        jButton1ActionPerformed(evt);
                    }
                });
        this.jLabel1.setBorder(BorderFactory.createEtchedBorder());
        this.jLabel1.addMouseListener(
                new MouseAdapter() {
                    public void mouseClicked(MouseEvent evt) {
                        jLabel1MouseClicked(evt);
                    }
                });
        this.normalize.setSelected(true);
        this.normalize.setText("Normalize");
        this.normalize.setFocusable(false);
        this.normalize.addActionListener(
                new ActionListener() {
                    public void actionPerformed(ActionEvent evt) {
                        normalizeActionPerformed(evt);
                    }
                });
        this.booster.setMajorTickSpacing(50);
        this.booster.setMaximum(400);
        this.booster.setMinimum(100);
        this.booster.setPaintTicks(true);
        this.booster.setValue(250);
        this.booster.setToolTipText(
                "Loudness boost after normalization (100–400%); stereo-linked soft limiter protects peaks.");
        this.booster.setFocusable(false);
        this.booster.addChangeListener(
                e -> {
                    boostLabel.setText("Boost " + booster.getValue() + "%");
                    if (!booster.getValueIsAdjusting()) boosterMouseReleased(null);
                });
        this.vol.setModel(
                new DefaultComboBoxModel<>(new String[] {"1", "2", "3", "4", "5", "6", "7", "L"}));
        this.vol.setFocusable(false);
        this.vol.addActionListener(
                new ActionListener() {
                    public void actionPerformed(ActionEvent evt) {
                        volActionPerformed(evt);
                    }
                });
        this.jLabel2.setText("Vol. Table:");
        this.vol1.setMaximum(255);
        this.vol1.setOrientation(1);
        this.vol1.setBorder(BorderFactory.createEtchedBorder());
        this.vol1.setMaximumSize(new Dimension(11, 150));
        this.vol1.setMinimumSize(new Dimension(11, 150));
        this.vol1.setPreferredSize(new Dimension(11, 150));
        this.vol1.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol1StateChanged(evt);
                    }
                });
        this.vol2.setMaximum(255);
        this.vol2.setOrientation(1);
        this.vol2.setBorder(BorderFactory.createEtchedBorder());
        this.vol2.setMaximumSize(new Dimension(11, 150));
        this.vol2.setMinimumSize(new Dimension(11, 150));
        this.vol2.setPreferredSize(new Dimension(11, 150));
        this.vol2.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol2StateChanged(evt);
                    }
                });
        this.vol4.setMaximum(255);
        this.vol4.setOrientation(1);
        this.vol4.setBorder(BorderFactory.createEtchedBorder());
        this.vol4.setMaximumSize(new Dimension(11, 150));
        this.vol4.setMinimumSize(new Dimension(11, 150));
        this.vol4.setPreferredSize(new Dimension(11, 150));
        this.vol4.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol4StateChanged(evt);
                    }
                });
        this.vol3.setMaximum(255);
        this.vol3.setOrientation(1);
        this.vol3.setBorder(BorderFactory.createEtchedBorder());
        this.vol3.setMaximumSize(new Dimension(11, 150));
        this.vol3.setMinimumSize(new Dimension(11, 150));
        this.vol3.setPreferredSize(new Dimension(11, 150));
        this.vol3.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol3StateChanged(evt);
                    }
                });
        this.vol8.setMaximum(255);
        this.vol8.setOrientation(1);
        this.vol8.setBorder(BorderFactory.createEtchedBorder());
        this.vol8.setMaximumSize(new Dimension(11, 150));
        this.vol8.setMinimumSize(new Dimension(11, 150));
        this.vol8.setPreferredSize(new Dimension(11, 150));
        this.vol8.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol8StateChanged(evt);
                    }
                });
        this.vol7.setMaximum(255);
        this.vol7.setOrientation(1);
        this.vol7.setBorder(BorderFactory.createEtchedBorder());
        this.vol7.setMaximumSize(new Dimension(11, 150));
        this.vol7.setMinimumSize(new Dimension(11, 150));
        this.vol7.setPreferredSize(new Dimension(11, 150));
        this.vol7.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol7StateChanged(evt);
                    }
                });
        this.vol6.setMaximum(255);
        this.vol6.setOrientation(1);
        this.vol6.setBorder(BorderFactory.createEtchedBorder());
        this.vol6.setMaximumSize(new Dimension(11, 150));
        this.vol6.setMinimumSize(new Dimension(11, 150));
        this.vol6.setPreferredSize(new Dimension(11, 150));
        this.vol6.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol6StateChanged(evt);
                    }
                });
        this.vol5.setMaximum(255);
        this.vol5.setOrientation(1);
        this.vol5.setBorder(BorderFactory.createEtchedBorder());
        this.vol5.setMaximumSize(new Dimension(11, 150));
        this.vol5.setMinimumSize(new Dimension(11, 150));
        this.vol5.setPreferredSize(new Dimension(11, 150));
        this.vol5.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol5StateChanged(evt);
                    }
                });
        this.vol9.setMaximum(255);
        this.vol9.setOrientation(1);
        this.vol9.setBorder(BorderFactory.createEtchedBorder());
        this.vol9.setMaximumSize(new Dimension(11, 150));
        this.vol9.setMinimumSize(new Dimension(11, 150));
        this.vol9.setPreferredSize(new Dimension(11, 150));
        this.vol9.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol9StateChanged(evt);
                    }
                });
        this.vol12.setMaximum(255);
        this.vol12.setOrientation(1);
        this.vol12.setBorder(BorderFactory.createEtchedBorder());
        this.vol12.setMaximumSize(new Dimension(11, 150));
        this.vol12.setMinimumSize(new Dimension(11, 150));
        this.vol12.setPreferredSize(new Dimension(11, 150));
        this.vol12.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol12StateChanged(evt);
                    }
                });
        this.vol11.setMaximum(255);
        this.vol11.setOrientation(1);
        this.vol11.setBorder(BorderFactory.createEtchedBorder());
        this.vol11.setMaximumSize(new Dimension(11, 150));
        this.vol11.setMinimumSize(new Dimension(11, 150));
        this.vol11.setPreferredSize(new Dimension(11, 150));
        this.vol11.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol11StateChanged(evt);
                    }
                });
        this.vol10.setMaximum(255);
        this.vol10.setOrientation(1);
        this.vol10.setBorder(BorderFactory.createEtchedBorder());
        this.vol10.setMaximumSize(new Dimension(11, 150));
        this.vol10.setMinimumSize(new Dimension(11, 150));
        this.vol10.setPreferredSize(new Dimension(11, 150));
        this.vol10.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol10StateChanged(evt);
                    }
                });
        this.vol15.setMaximum(255);
        this.vol15.setOrientation(1);
        this.vol15.setBorder(BorderFactory.createEtchedBorder());
        this.vol15.setMaximumSize(new Dimension(11, 150));
        this.vol15.setMinimumSize(new Dimension(11, 150));
        this.vol15.setPreferredSize(new Dimension(11, 150));
        this.vol15.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol15StateChanged(evt);
                    }
                });
        this.vol14.setMaximum(255);
        this.vol14.setOrientation(1);
        this.vol14.setBorder(BorderFactory.createEtchedBorder());
        this.vol14.setMaximumSize(new Dimension(11, 150));
        this.vol14.setMinimumSize(new Dimension(11, 150));
        this.vol14.setPreferredSize(new Dimension(11, 150));
        this.vol14.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol14StateChanged(evt);
                    }
                });
        this.vol13.setMaximum(255);
        this.vol13.setOrientation(1);
        this.vol13.setBorder(BorderFactory.createEtchedBorder());
        this.vol13.setMaximumSize(new Dimension(11, 150));
        this.vol13.setMinimumSize(new Dimension(11, 150));
        this.vol13.setPreferredSize(new Dimension(11, 150));
        this.vol13.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol13StateChanged(evt);
                    }
                });
        this.vol16.setMaximum(255);
        this.vol16.setOrientation(1);
        this.vol16.setBorder(BorderFactory.createEtchedBorder());
        this.vol16.setMaximumSize(new Dimension(11, 150));
        this.vol16.setMinimumSize(new Dimension(11, 150));
        this.vol16.setPreferredSize(new Dimension(11, 150));
        this.vol16.addChangeListener(
                new ChangeListener() {
                    public void stateChanged(ChangeEvent evt) {
                        vol16StateChanged(evt);
                    }
                });
        this.jLabel3.setText("0");
        this.jLabel3.setBorder(new SoftBevelBorder(1));
        this.jLabel3.setMaximumSize(new Dimension(11, 20));
        this.jLabel3.setMinimumSize(new Dimension(11, 20));
        this.jLabel3.setPreferredSize(new Dimension(11, 20));
        this.jLabel4.setText("0");
        this.jLabel4.setBorder(new SoftBevelBorder(1));
        this.jLabel4.setMaximumSize(new Dimension(11, 20));
        this.jLabel4.setMinimumSize(new Dimension(11, 20));
        this.jLabel4.setPreferredSize(new Dimension(11, 20));
        this.jLabel5.setText("0");
        this.jLabel5.setBorder(new SoftBevelBorder(1));
        this.jLabel5.setMaximumSize(new Dimension(11, 20));
        this.jLabel5.setMinimumSize(new Dimension(11, 20));
        this.jLabel5.setPreferredSize(new Dimension(11, 20));
        this.jLabel6.setText("0");
        this.jLabel6.setBorder(new SoftBevelBorder(1));
        this.jLabel6.setMaximumSize(new Dimension(11, 20));
        this.jLabel6.setMinimumSize(new Dimension(11, 20));
        this.jLabel6.setPreferredSize(new Dimension(11, 20));
        this.jLabel7.setText("0");
        this.jLabel7.setBorder(new SoftBevelBorder(1));
        this.jLabel7.setMaximumSize(new Dimension(11, 20));
        this.jLabel7.setMinimumSize(new Dimension(11, 20));
        this.jLabel7.setPreferredSize(new Dimension(11, 20));
        this.jLabel8.setText("0");
        this.jLabel8.setBorder(new SoftBevelBorder(1));
        this.jLabel8.setMaximumSize(new Dimension(11, 20));
        this.jLabel8.setMinimumSize(new Dimension(11, 20));
        this.jLabel8.setPreferredSize(new Dimension(11, 20));
        this.jLabel9.setText("0");
        this.jLabel9.setBorder(new SoftBevelBorder(1));
        this.jLabel9.setMaximumSize(new Dimension(11, 20));
        this.jLabel9.setMinimumSize(new Dimension(11, 20));
        this.jLabel9.setPreferredSize(new Dimension(11, 20));
        this.jLabel10.setText("0");
        this.jLabel10.setBorder(new SoftBevelBorder(1));
        this.jLabel10.setMaximumSize(new Dimension(11, 20));
        this.jLabel10.setMinimumSize(new Dimension(11, 20));
        this.jLabel10.setPreferredSize(new Dimension(11, 20));
        this.jLabel11.setText("0");
        this.jLabel11.setBorder(new SoftBevelBorder(1));
        this.jLabel11.setMaximumSize(new Dimension(11, 20));
        this.jLabel11.setMinimumSize(new Dimension(11, 20));
        this.jLabel11.setPreferredSize(new Dimension(11, 20));
        this.jLabel12.setText("0");
        this.jLabel12.setBorder(new SoftBevelBorder(1));
        this.jLabel12.setMaximumSize(new Dimension(11, 20));
        this.jLabel12.setMinimumSize(new Dimension(11, 20));
        this.jLabel12.setPreferredSize(new Dimension(11, 20));
        this.jLabel13.setText("0");
        this.jLabel13.setBorder(new SoftBevelBorder(1));
        this.jLabel13.setMaximumSize(new Dimension(11, 20));
        this.jLabel13.setMinimumSize(new Dimension(11, 20));
        this.jLabel13.setPreferredSize(new Dimension(11, 20));
        this.jLabel14.setText("0");
        this.jLabel14.setBorder(new SoftBevelBorder(1));
        this.jLabel14.setMaximumSize(new Dimension(11, 20));
        this.jLabel14.setMinimumSize(new Dimension(11, 20));
        this.jLabel14.setPreferredSize(new Dimension(11, 20));
        this.jLabel15.setText("0");
        this.jLabel15.setBorder(new SoftBevelBorder(1));
        this.jLabel15.setMaximumSize(new Dimension(11, 20));
        this.jLabel15.setMinimumSize(new Dimension(11, 20));
        this.jLabel15.setPreferredSize(new Dimension(11, 20));
        this.jLabel16.setText("0");
        this.jLabel16.setBorder(new SoftBevelBorder(1));
        this.jLabel16.setMaximumSize(new Dimension(11, 20));
        this.jLabel16.setMinimumSize(new Dimension(11, 20));
        this.jLabel16.setPreferredSize(new Dimension(11, 20));
        this.jLabel17.setText("0");
        this.jLabel17.setBorder(new SoftBevelBorder(1));
        this.jLabel17.setMaximumSize(new Dimension(11, 20));
        this.jLabel17.setMinimumSize(new Dimension(11, 20));
        this.jLabel17.setPreferredSize(new Dimension(11, 20));
        this.jLabel18.setText("0");
        this.jLabel18.setBorder(new SoftBevelBorder(1));
        this.jLabel18.setMaximumSize(new Dimension(11, 20));
        this.jLabel18.setMinimumSize(new Dimension(11, 20));
        this.jLabel18.setPreferredSize(new Dimension(11, 20));
        this.jCheckBox1.setSelected(true);
        this.jCheckBox1.setText("Invert");
        this.jCheckBox1.setFocusable(false);
        this.jCheckBox1.addActionListener(
                new ActionListener() {
                    public void actionPerformed(ActionEvent evt) {
                        jCheckBox1ActionPerformed(evt);
                    }
                });
        this.jButton2.setText("Save");
        this.jButton2.setFocusable(false);
        this.jButton2.addActionListener(
                new ActionListener() {
                    public void actionPerformed(ActionEvent evt) {
                        jButton2ActionPerformed(evt);
                    }
                });
        this.jCheckBox2.setSelected(true);
        this.jCheckBox2.setText("Overwrite");
        this.jCheckBox2.setFocusable(false);
        this.jButton3.setText("Stop");
        this.jButton3.setFocusable(false);
        this.jButton3.addActionListener(
                new ActionListener() {
                    public void actionPerformed(ActionEvent evt) {
                        jButton3ActionPerformed(evt);
                    }
                });
        this.jPanel1.setBackground(new Color(102, 102, 102));
        this.jPanel1.setBorder(BorderFactory.createEtchedBorder());
        this.jPanel1.setMaximumSize(new Dimension(180, 30));
        this.jPanel1.setMinimumSize(new Dimension(180, 30));
        this.jPanel1.setPreferredSize(new Dimension(180, 30));
        this.jPanel1.setLayout(new BorderLayout());
        this.jPanel2.setBackground(new Color(0, 0, 0));
        this.jPanel2.setBorder(BorderFactory.createEtchedBorder());
        this.jPanel2.setMaximumSize(new Dimension(14, 8));
        this.jPanel2.setMinimumSize(new Dimension(14, 8));
        GroupLayout jPanel2Layout = new GroupLayout(this.jPanel2);
        this.jPanel2.setLayout(jPanel2Layout);
        jPanel2Layout.setHorizontalGroup(
                jPanel2Layout
                        .createParallelGroup(GroupLayout.Alignment.LEADING)
                        .addGap(0, 172, 32767));
        jPanel2Layout.setVerticalGroup(
                jPanel2Layout
                        .createParallelGroup(GroupLayout.Alignment.LEADING)
                        .addGap(0, 8, 32767));
        this.jPanel1.add(this.jPanel2, "North");
        this.jPanel3.setBackground(new Color(0, 0, 0));
        this.jPanel3.setBorder(BorderFactory.createEtchedBorder());
        this.jPanel3.setMaximumSize(new Dimension(14, 8));
        this.jPanel3.setMinimumSize(new Dimension(14, 8));
        GroupLayout jPanel3Layout = new GroupLayout(this.jPanel3);
        this.jPanel3.setLayout(jPanel3Layout);
        jPanel3Layout.setHorizontalGroup(
                jPanel3Layout
                        .createParallelGroup(GroupLayout.Alignment.LEADING)
                        .addGap(0, 172, 32767));
        jPanel3Layout.setVerticalGroup(
                jPanel3Layout
                        .createParallelGroup(GroupLayout.Alignment.LEADING)
                        .addGap(0, 8, 32767));
        this.jPanel1.add(this.jPanel3, "South");
        this.seperate.setSelected(true);
        this.seperate.setText("Sep.");
        this.seperate.setFocusable(false);
        this.seperate.addActionListener(
                new ActionListener() {
                    public void actionPerformed(ActionEvent evt) {
                        seperateActionPerformed(evt);
                    }
                });
        this.jLabel19.setText("Sample Frequency");
        this.sfreq.setModel(
                new DefaultComboBoxModel<>(
                        new String[] {
                            "16khz > 14khz",
                            "12.000hz",
                            "11.025hz",
                            "8.000hz",
                            "6000hz",
                            "5513hz",
                            "4000hz"
                        }));
        this.sfreq.setFocusable(false);
        this.sfreq.addActionListener(
                new ActionListener() {
                    public void actionPerformed(ActionEvent evt) {
                        sfreqActionPerformed(evt);
                    }
                });
        this.filter.setText("Filter");
        this.filter.setFocusable(false);
        this.filter.addActionListener(
                new ActionListener() {
                    public void actionPerformed(ActionEvent evt) {
                        filterActionPerformed(evt);
                    }
                });
        this.halfRate.setText("Half Rate");
        this.halfRate.setFocusable(false);
        this.halfRate.addActionListener(
                new ActionListener() {
                    public void actionPerformed(ActionEvent evt) {
                        halfRateActionPerformed(evt);
                    }
                });
        this.jLabel20.setText("WAV2CPC");
        this.jLabel20.setBorder(new SoftBevelBorder(1));
        this.mono.setText("Monosampling");
        this.mono.setFocusable(false);
        this.mono.addActionListener(
                new ActionListener() {
                    public void actionPerformed(ActionEvent evt) {
                        monoActionPerformed(evt);
                    }
                });
        this.to14.setSelected(true);
        this.to14.setText("Reduced mono rate (13.51 kHz; unchecked: 15.15 kHz DAC)");
        this.sfreq.setToolTipText(
                "Mono uses measured player rates: 13.51 / 11.63 / 10.64 / 7.81 / 5.88 / 4.93 / 3.95 kHz. Highest DAC setting: 15.15 kHz.");
        this.to14.setEnabled(false);
        this.to14.setFocusable(false);
        this.to14.addActionListener(
                new ActionListener() {
                    public void actionPerformed(ActionEvent evt) {
                        to14ActionPerformed(evt);
                    }
                });
        this.jLabel21.setText("Playback volume");
        this.volumeSet.setFocusable(false);
        this.volumeSet.setPreferredSize(new Dimension(150, 26));
        this.volumeSet.addMouseListener(
                new MouseAdapter() {
                    public void mouseReleased(MouseEvent evt) {
                        volumeSetMouseReleased(evt);
                    }
                });
        javax.swing.JPanel root = new javax.swing.JPanel(new BorderLayout(8, 8));
        root.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        javax.swing.JPanel upper = new javax.swing.JPanel();
        upper.setLayout(new javax.swing.BoxLayout(upper, javax.swing.BoxLayout.Y_AXIS));
        JPanel files = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));
        files.add(jButton1);
        files.add(jButton3);
        files.add(jButton2);
        files.add(jCheckBox2);
        JButton send = new JButton("Play in CPC");
        send.setToolTipText(
                "At the BASIC prompt: enable 4 MB RAM, assemble the player, load the sample and autotype CALL &8000.");
        send.addActionListener(e -> sendToCPC(send));
        files.add(send);
        upper.add(files);
        JPanel options = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));
        options.add(jLabel19);
        options.add(sfreq);
        options.add(mono);
        options.add(to14);
        options.add(halfRate);
        options.add(filter);
        options.add(seperate);
        upper.add(options);
        JPanel curve = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));
        curve.add(jLabel2);
        curve.add(vol);
        curve.add(jCheckBox1);
        curve.add(normalize);
        curve.add(boostLabel);
        booster.setPreferredSize(new Dimension(110, 28));
        curve.add(booster);
        curve.add(new JLabel("Preview volume"));
        volumeSet.setPreferredSize(new Dimension(90, 28));
        curve.add(volumeSet);
        upper.add(curve);
        root.add(upper, BorderLayout.NORTH);
        jLabel1.setPreferredSize(new Dimension(696, 280));
        jLabel1.setHorizontalAlignment(JLabel.CENTER);
        jLabel1.setIcon(new ImageIcon(new BufferedImage(696, 280, BufferedImage.TYPE_INT_RGB)));
        JPanel waveform = new JPanel(new BorderLayout(5, 5));
        waveform.add(jLabel1, BorderLayout.CENTER);
        waveform.add(jPanel1, BorderLayout.SOUTH);
        root.add(waveform, BorderLayout.CENTER);
        JPanel levelsPanel = new JPanel(new java.awt.GridLayout(1, 16, 3, 0));
        JSlider[] sliders = {
            vol1, vol2, vol3, vol4, vol5, vol6, vol7, vol8, vol9, vol10, vol11, vol12, vol13, vol14,
            vol15, vol16
        };
        JLabel[] labels = {
            jLabel3, jLabel4, jLabel5, jLabel6, jLabel7, jLabel8, jLabel9, jLabel10, jLabel11,
            jLabel12, jLabel13, jLabel14, jLabel15, jLabel16, jLabel17, jLabel18
        };
        for (int i = 0; i < 16; i++) {
            JPanel cell = new JPanel(new BorderLayout());
            cell.add(
                    new JLabel(Integer.toHexString(15 - i).toUpperCase(), JLabel.CENTER),
                    BorderLayout.NORTH);
            sliders[i].setPreferredSize(new Dimension(34, 95));
            cell.add(sliders[i]);
            labels[i].setHorizontalAlignment(JLabel.CENTER);
            cell.add(labels[i], BorderLayout.SOUTH);
            levelsPanel.add(cell);
        }
        levelsPanel.setBorder(BorderFactory.createTitledBorder("AY volume mapping"));
        root.add(levelsPanel, BorderLayout.SOUTH);
        setContentPane(root);
        pack();
        this.jLabel1.addKeyListener(this);
        this.jLabel1.setFocusable(true);
        this.jLabel1.requestFocus();
        this.jButton3.setPreferredSize(this.jButton3.getSize());
        this.jButton3.setMinimumSize(this.jButton3.getSize());
        this.jButton3.setMaximumSize(this.jButton3.getSize());
        this.jButton3.setText("Play");
    }

    private void jButton1ActionPerformed(ActionEvent evt) {
        Import();
    }

    private void normalizeActionPerformed(ActionEvent evt) {
        if (this.filepath != null && this.filename != null) {
            if (mono.isSelected()) ImportMono(this.filepath, this.filename);
            else Import(this.filepath, this.filename);
        }
    }

    private void vol1StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void vol2StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void vol4StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void vol3StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void vol8StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void vol7StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void vol6StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void vol5StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void vol9StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void vol12StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void vol11StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void vol10StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void vol15StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void vol14StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void vol13StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void vol16StateChanged(ChangeEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void jCheckBox1ActionPerformed(ActionEvent evt) {
        this.inverted = this.jCheckBox1.isSelected();
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void jButton2ActionPerformed(ActionEvent evt) {
        Save();
    }

    private void jButton3ActionPerformed(ActionEvent evt) {
        this.linepos = this.newlinepos = 0;
        Play();
    }

    private void seperateActionPerformed(ActionEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void filterActionPerformed(ActionEvent evt) {
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void halfRateActionPerformed(ActionEvent evt) {
        this.wasplaying = this.isPlaying;
        this.linepos = 0;
        this.newlinepos = this.pos;
        if (this.wasplaying) {
            this.wasplaying = false;
            this.isPlaying = false;
            if (this.line != null) {
                this.line.stop();
                this.line.flush();
                this.line.close();
            }
        }
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void monoActionPerformed(ActionEvent evt) {
        SamplePlaybackRates.configure(
                this.SAMPLE_RATE, this.mono.isSelected(), this.to14.isSelected());
        this.to14.setEnabled(this.mono.isSelected());
        this.normalize.setEnabled(true);
        this.booster.setEnabled(true);
        this.seperate.setEnabled(!this.mono.isSelected());
        this.vol.setEnabled(!this.mono.isSelected());
        this.jCheckBox1.setEnabled(!this.mono.isSelected());
        this.filter.setEnabled(!this.mono.isSelected());
        this.newlinepos = this.pos;
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void to14ActionPerformed(ActionEvent evt) {
        SamplePlaybackRates.configure(
                this.SAMPLE_RATE, this.mono.isSelected(), this.to14.isSelected());
        this.newlinepos = this.pos;
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void jLabel1MouseClicked(MouseEvent evt) {
        if (this.isMp3) {
            return;
        }
        if (evt.getButton() != 1) {
            this.displayinit = !this.displayinit;
        }
        if (evt.getButton() == MouseEvent.BUTTON1
                && evt.getClickCount() == 2
                && this.left != null) {
            int imageX = WaveformCoordinates.imageX(jLabel1, evt.getX(), evt.getY(), 696);
            if (imageX >= 0) skipTo(imageX);
        }
        jLabel1.requestFocus();
    }

    private void volumeSetMouseReleased(MouseEvent evt) {
        if (this.isPlaying) {
            this.linepos =
                    Math.toIntExact(
                            (long) this.line.getFramePosition() * (long) this.channels
                                    + (long) this.linepos);
            skipLine();
        }
    }

    private void boosterMouseReleased(MouseEvent evt) {
        if (!this.normalize.isSelected()) {
            return;
        }
        if (this.filepath != null && this.filename != null) {
            if (mono.isSelected()) ImportMono(this.filepath, this.filename);
            else Import(this.filepath, this.filename);
        }
    }

    private void sfreqActionPerformed(ActionEvent evt) {
        this.wasplaying = this.isPlaying;
        if (this.wasplaying) {
            this.isPlaying = false;
            if (this.line != null) {
                this.line.stop();
                this.line.flush();
                this.line.close();
            }
        }
        this.linepos = 0;
        this.newlinepos = this.pos;
        initPlay();
        fillTable();
        if (!this.normalize.isSelected()) {
            return;
        }
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    private void volActionPerformed(ActionEvent evt) {
        fillTable();
        if (this.filepath != null && this.filename != null) {
            Import(this.filepath, this.filename);
        }
    }

    static String[] styles = {
        "AluOxide", // 0
        "BlackEye", // 1
        "BlackMoon", // 2
        "BlackStar", // 3
        "BlueIce", // 4
        "BlueLight", // 5
        "BlueMoon", // 6
        "BlueSteel", // 7
        "Classy", // 8
        "GreenDream", // 9
        "MauveMetallic", // 10
        "OrangeMetallic", // 11
        "SilverMoon", // 12
        "Simple2D", // 13
        "SkyMetallic", // 14
        "WhiteVision" // 15
    };

    static int styleindex = 0;

    private static void copy(java.io.InputStream in, java.io.OutputStream out)
            throws java.io.IOException {
        byte[] data = new byte[16384];
        int n;
        while ((n = in.read(data)) != -1) out.write(data, 0, n);
    }

    public static void main(String[] args) {
        EventQueue.invokeLater(() -> new WAVtoCPC().setVisible(true));
    }

    @Override
    public void keyTyped(KeyEvent ke) {}

    @Override
    public void keyPressed(KeyEvent ke) {
        if (ke.getKeyCode() == KeyEvent.VK_RIGHT) {
            if (pos < jLabel1.getWidth() - 10) {
                pos += 10;
                skipTo((long) pos);
            }
        }
        if (ke.getKeyCode() == KeyEvent.VK_LEFT) {
            if (pos > 10) {
                pos -= 10;
                skipTo((long) pos);
            }
        }
    }

    @Override
    public void keyReleased(KeyEvent ke) {}
}
