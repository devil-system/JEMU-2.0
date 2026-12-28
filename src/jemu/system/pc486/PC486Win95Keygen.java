/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the PC486 Win95 Keygen hardware component for PC 386/486.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.pc486;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.util.Random;

public class PC486Win95Keygen {

    private static final String VERSION = "1.1.0";
    private static final int SINGLE_DIGIT_RANGE = 10;
    private static final int OEM_DAY_RANGE = 367;

    private final Random random = new Random();

    private JFrame frame;
    private JComboBox<String> versionSelector;
    private JSpinner channelSelector;
    private JCheckBox upgradeSelector;
    private JPanel win98Options;
    private JTextField retailKeyField;
    private JTextField oemKeyField;

    public void main() {
        SwingUtilities.invokeLater(this::createAndShowGUI);
    }

    public void showKeygen() {
        SwingUtilities.invokeLater(
                new Runnable() {
                    public void run() {
                        if (frame == null || !frame.isDisplayable()) {
                            createAndShowGUI();
                            return;
                        }
                        frame.setVisible(true);
                        frame.toFront();
                        frame.requestFocus();
                    }
                });
    }

    private void createAndShowGUI() {
        frame = new JFrame("Windows 95 / 98 Keygen " + VERSION);
        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        frame.setResizable(false);

        JPanel mainPanel = new JPanel();
        mainPanel.setLayout(new GridBagLayout());
        mainPanel.setBorder(BorderFactory.createEmptyBorder(15, 15, 15, 15));
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.insets = new Insets(5, 5, 5, 5);
        gbc.fill = GridBagConstraints.HORIZONTAL;

        // Title label
        JLabel titleLabel = new JLabel("Windows 95 / 98 Keygen " + VERSION, SwingConstants.CENTER);
        titleLabel.setFont(new Font("SansSerif", Font.BOLD, 16));
        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.gridwidth = 2;
        mainPanel.add(titleLabel, gbc);

        versionSelector = new JComboBox<>(new String[] {"Windows 95", "Windows 98 / 98 SE"});
        JPanel selection = new JPanel(new BorderLayout(8, 0));
        selection.add(new JLabel("Windows version:"), BorderLayout.WEST);
        selection.add(versionSelector, BorderLayout.CENTER);
        win98Options = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        win98Options.add(new JLabel("Channel:"));
        channelSelector = new JSpinner(new SpinnerNumberModel(101, 0, 999, 1));
        channelSelector.setToolTipText(
                "Product channel (0-999); installation media may require a specific channel.");
        win98Options.add(channelSelector);
        upgradeSelector = new JCheckBox("Upgrade");
        win98Options.add(upgradeSelector);
        win98Options.setVisible(false);
        JPanel options = new JPanel(new BorderLayout(0, 5));
        options.add(selection, BorderLayout.NORTH);
        options.add(win98Options, BorderLayout.SOUTH);
        gbc.gridy = 1;
        mainPanel.add(options, gbc);
        versionSelector.addActionListener(
                e -> {
                    win98Options.setVisible(versionSelector.getSelectedIndex() == 1);
                    generateKeys();
                    frame.pack();
                });
        channelSelector.addChangeListener(e -> generateKeys());
        upgradeSelector.addActionListener(e -> generateKeys());

        // Retail key label
        JLabel retailLabel = new JLabel("Retail Product Key:");
        retailLabel.setFont(new Font("SansSerif", Font.PLAIN, 13));
        gbc.gridx = 0;
        gbc.gridy = 2;
        gbc.gridwidth = 1;
        gbc.anchor = GridBagConstraints.WEST;
        mainPanel.add(retailLabel, gbc);

        // Retail key field
        retailKeyField = new JTextField(29);
        retailKeyField.setEditable(false);
        retailKeyField.setFont(new Font("Monospaced", Font.BOLD, 14));
        gbc.gridx = 1;
        gbc.gridy = 2;
        mainPanel.add(retailKeyField, gbc);

        // OEM key label
        JLabel oemLabel = new JLabel("OEM Product Key:");
        oemLabel.setFont(new Font("SansSerif", Font.PLAIN, 13));
        gbc.gridx = 0;
        gbc.gridy = 3;
        mainPanel.add(oemLabel, gbc);

        // OEM key field
        oemKeyField = new JTextField(29);
        oemKeyField.setEditable(false);
        oemKeyField.setFont(new Font("Monospaced", Font.BOLD, 14));
        gbc.gridx = 1;
        gbc.gridy = 3;
        mainPanel.add(oemKeyField, gbc);

        // Button panel
        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 0));

        JButton generateButton = new JButton("Generate Keys");
        generateButton.setFont(new Font("SansSerif", Font.PLAIN, 13));
        generateButton.addActionListener((ActionEvent e) -> generateKeys());
        buttonPanel.add(generateButton);

        JButton copyRetailButton = new JButton("Copy Retail");
        copyRetailButton.setFont(new Font("SansSerif", Font.PLAIN, 12));
        copyRetailButton.addActionListener(
                (ActionEvent e) -> copyToClipboard(retailKeyField.getText()));
        buttonPanel.add(copyRetailButton);

        JButton copyOemButton = new JButton("Copy OEM");
        copyOemButton.setFont(new Font("SansSerif", Font.PLAIN, 12));
        copyOemButton.addActionListener((ActionEvent e) -> copyToClipboard(oemKeyField.getText()));
        buttonPanel.add(copyOemButton);

        gbc.gridx = 0;
        gbc.gridy = 4;
        gbc.gridwidth = 2;
        mainPanel.add(buttonPanel, gbc);

        frame.getContentPane().add(mainPanel);
        frame.pack();
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);

        // Generate initial keys
        generateKeys();
    }

    private void generateKeys() {
        boolean win98 = versionSelector != null && versionSelector.getSelectedIndex() == 1;
        int channel = channelSelector == null ? 101 : (Integer) channelSelector.getValue();
        boolean upgrade = upgradeSelector != null && upgradeSelector.isSelected();
        String retailKey =
                win98 ? PC486Win98Keys.generate(false, channel, upgrade) : generateRetailKey();
        String oemKey = win98 ? PC486Win98Keys.generate(true, channel, upgrade) : generateOemKey();
        retailKeyField.setText(retailKey);
        oemKeyField.setText(oemKey);
    }

    /**
     * Generate a Windows 95/NT 4.0 retail product key.
     *
     * <p>Part 1: 3 random digits, not in the blacklist (333, 444, 555, 666, 777, 888, 999). Part 2:
     * 7 random digits whose sum is divisible by 7.
     */
    private String generateRetailKey() {
        int[] retailPart1 = new int[3];
        int[] retailPart2 = new int[7];

        // Retail key part 1: 3 digits, not blacklisted
        while (true) {
            for (int i = 0; i < 3; i++) {
                retailPart1[i] = random.nextInt(SINGLE_DIGIT_RANGE);
            }

            boolean blacklisted = false;
            for (int d = 3; d <= 9; d++) {
                if (retailPart1[0] == d && retailPart1[1] == d && retailPart1[2] == d) {
                    blacklisted = true;
                    break;
                }
            }

            if (!blacklisted) {
                break;
            }
        }

        // Retail key part 2: 7 digits whose sum is divisible by 7
        while (true) {
            int sum = 0;
            for (int i = 0; i < 7; i++) {
                retailPart2[i] = random.nextInt(SINGLE_DIGIT_RANGE);
                sum += retailPart2[i];
            }

            if (sum % 7 == 0) {
                break;
            }
        }

        StringBuilder sb = new StringBuilder();
        for (int d : retailPart1) sb.append(d);
        sb.append('-');
        for (int d : retailPart2) sb.append(d);
        return sb.toString();
    }

    /**
     * Generate a Windows 95/NT 4.0 OEM product key.
     *
     * <p>Format: DDDYY-OEM-00XXXXX-ZZZZZ
     *
     * <p>DDD = day of year (001-366) YY = year (95-99, 00-02) XXXXX = 5 digits whose sum is
     * divisible by 7; last digit not 0, 8, or 9 ZZZZZ = 5 purely random digits
     */
    private String generateOemKey() {
        int[] oemYear = new int[2];
        int oemDay;
        int[] oemPart1 = new int[5];
        int[] oemPart2 = new int[5];

        // OEM part 1/4: year (95-99 or 00-02)
        while (true) {
            for (int i = 0; i < 2; i++) {
                oemYear[i] = random.nextInt(SINGLE_DIGIT_RANGE);
            }

            if ((oemYear[0] == 9 && oemYear[1] >= 5) || (oemYear[0] == 0 && oemYear[1] < 3)) {
                break;
            }
        }

        // OEM part 2/4: day 001-366
        while (true) {
            oemDay = random.nextInt(OEM_DAY_RANGE);
            if (oemDay != 0) {
                break;
            }
        }

        // OEM part 3/4: 5 digits, sum divisible by 7, last digit not 0/8/9
        while (true) {
            int sum = 0;
            for (int i = 0; i < 5; i++) {
                oemPart1[i] = random.nextInt(SINGLE_DIGIT_RANGE);
                sum += oemPart1[i];
            }

            if (sum % 7 == 0) {
                int last = oemPart1[4];
                if (last != 0 && last != 8 && last != 9) {
                    break;
                }
            }
        }

        // OEM part 4/4: 5 purely random digits
        for (int i = 0; i < 5; i++) {
            oemPart2[i] = random.nextInt(SINGLE_DIGIT_RANGE);
        }

        // Format: DDDYY-OEM-00XXXXX-ZZZZZ
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%03d", oemDay));
        sb.append(oemYear[0]);
        sb.append(oemYear[1]);
        sb.append("-OEM-00");
        for (int d : oemPart1) sb.append(d);
        sb.append('-');
        for (int d : oemPart2) sb.append(d);
        return sb.toString();
    }

    private void copyToClipboard(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        java.awt.datatransfer.StringSelection selection =
                new java.awt.datatransfer.StringSelection(text);
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, null);
    }

    // Standalone entry point for testing
    public static void main(String[] args) {
        new PC486Win95Keygen().main();
    }
}
