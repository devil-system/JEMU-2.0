/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package jemu.ui;

/**
 *
 * @author Markus
 */
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;
import javax.swing.*;
import jemu.core.device.Computer;

public class LauncherDialog extends Dialog implements ActionListener {

    private Button classicButton;
    private Button retroButton;
    private Button retroBrightButton;
    private Button terminalButton;
    private Button classicRetroButton;
    private Button exitButton;
    private JLabel titleLabel;

    public LauncherDialog(Frame parent) {
        super(parent, "Select Version", true);

        setLayout(new BorderLayout());

        // Titel-Bild laden und anzeigen
        titleLabel = new JLabel();
        try {
            ImageIcon titleIcon = new ImageIcon(getClass().getResource("/jemu/ui/title.png"));
            titleLabel.setIcon(titleIcon);
            titleLabel.setHorizontalAlignment(JLabel.CENTER);
        } catch (Exception e) {
            titleLabel.setText("JEMU Launcher");
            titleLabel.setHorizontalAlignment(JLabel.CENTER);
            System.err.println("Could not load title.png: " + e.getMessage());
        }

        // Panel für das Bild oben
        Panel titlePanel = new Panel(new FlowLayout(FlowLayout.CENTER));
        titlePanel.add(titleLabel);
        add(titlePanel, BorderLayout.NORTH);

        // Panel für die Buttons
        Panel buttonPanel = new Panel(new GridLayout(5, 1));

        classicButton = new Button("Launch Classic System");
        retroButton = new Button("Launch Retro-Dark");
        retroBrightButton = new Button("Launch Retro Bright");
        terminalButton = new Button("Launch JEMU Terminal");
        classicRetroButton = new Button("Launch 80s Tech");
        exitButton = new Button("Quit");

        classicButton.addActionListener(this);
        retroButton.addActionListener(this);
        retroBrightButton.addActionListener(this);
        terminalButton.addActionListener(this);
        classicRetroButton.addActionListener(this);
        exitButton.addActionListener(this);

        buttonPanel.add(retroButton); 
        buttonPanel.add(retroBrightButton);
        buttonPanel.add(terminalButton);
//        buttonPanel.add(classicRetroButton); 
        buttonPanel.add(classicButton);
        buttonPanel.add(exitButton);

        add(buttonPanel, BorderLayout.CENTER);
        setResizable(false);
        setAlwaysOnTop(true);

        pack();
        setLocationRelativeTo(parent);

        addWindowListener(new WindowAdapter() {
            public void windowClosing(WindowEvent e) {
                dispose();
                System.exit(0);
            }
        });
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        if (e.getSource() == classicButton) {
            dispose();
            jemu.ui.JEMU.main(null);
        } else if (e.getSource() == retroButton) {
            System.setProperty("jemu.retro.bright","false");
            dispose();
            jemu.ui_retro.RetroJEMU.main(null);
        } else if (e.getSource() == retroBrightButton) {
            System.setProperty("jemu.retro.bright","true");
            dispose();
            jemu.ui_retro.RetroJEMU.main(null);
        } else if (e.getSource() == terminalButton) {
            System.setProperty("jemu.retro.bright","false");
            dispose();
            jemu.ui_terminal.TerminalJEMU.main(null);
        } else if (e.getSource() == classicRetroButton) {
            dispose();
//            jemu.ui_classic.ClassicJEMU.main(null);
        } else if (e.getSource() == exitButton) {
            System.exit(0);
//            jemu.ui_classic.ClassicJEMU.main(null);
        }
    }

    public static void main(String[] args) {
        int count = 1;
        System.out.println("Available computers and consoles:");
        System.out.println("---------------------------------");
        for (int i = 0; i < Computer.COMPUTERS.length; i++) {
            if (Computer.COMPUTERS[i].shown) {
                String b = "" + count++;
                if (b.length() < 2) {
                    b = "0" + b;
                }
                System.out.println(b + ": " + Computer.COMPUTERS[i].brand
                        + " - " + Computer.COMPUTERS[i].name);
            }
        }
        System.out.println("---------------------------------");
        SwingUtilities.invokeLater(() -> {
            LauncherDialog dialog = new LauncherDialog(null);
            dialog.setLocationRelativeTo(null);
            dialog.setVisible(true);
        });
    }
}
