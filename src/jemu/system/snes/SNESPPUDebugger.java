/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Implements the SNESPPU Debugger hardware component for Super Nintendo.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.system.snes;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.List;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;

public class SNESPPUDebugger extends javax.swing.JFrame {

    SNESPPU ppu;
    private BufferedImage bg1Image, bg2Image, bg3Image, bg4Image, spriteImage;
    private JLabel bg1Label, bg2Label, bg3Label, bg4Label, spriteLabel;
    private Timer updateTimer;
    private JFileChooser fileChooser;

    private javax.swing.JCheckBox jCheckBox1;
    private javax.swing.JCheckBox jCheckBox2;
    private javax.swing.JCheckBox jCheckBox3;
    private javax.swing.JCheckBox jCheckBox4;
    private javax.swing.JCheckBox jCheckBox5;

    private static final int CHECKER_SIZE = 8;
    private static final int CHECKER_LIGHT = 0xFFFFFFFF;
    private static final int CHECKER_DARK = 0xFFCCCCCC;

    // Sprite sheet layout
    private static final int SPRITE_SHEET_COLUMNS = 16;
    private static final int SPRITE_SHEET_ROWS = 8;

    // Auto-Capture functionality
    private boolean autoCapture = false;
    private boolean captureCombined = false;
    private JCheckBox autoCaptureCheckbox;
    private JCheckBox combinedCaptureCheckbox;
    private JLabel captureCountLabel;
    private Map<String, SpriteSnapshot> capturedSprites = new LinkedHashMap<>();
    private Map<String, CombinedSpriteSnapshot> capturedCombinedSprites = new LinkedHashMap<>();

    // Tolerance for combining sprites (pixels)
    private static final int COMBINE_TOLERANCE = 1;
    // Maximum combined sprite size
    private static final int MAX_COMBINED_SIZE = 128;

    // Single sprite snapshot class
    private static class SpriteSnapshot {
        BufferedImage image;
        int width;
        int height;
        int charIndex;
        int palette;

        SpriteSnapshot(BufferedImage image, int width, int height, int charIndex, int palette) {
            this.image = image;
            this.width = width;
            this.height = height;
            this.charIndex = charIndex;
            this.palette = palette;
        }
    }

    // Combined sprite snapshot class
    private static class CombinedSpriteSnapshot {
        BufferedImage image;
        int width;
        int height;
        int spriteCount;
        List<Integer> spriteIndices;

        CombinedSpriteSnapshot(
                BufferedImage image,
                int width,
                int height,
                int spriteCount,
                List<Integer> indices) {
            this.image = image;
            this.width = width;
            this.height = height;
            this.spriteCount = spriteCount;
            this.spriteIndices = indices;
        }
    }

    // Sprite info for grouping
    private static class SpriteInfo {
        int index;
        int x, y;
        int width, height;
        int charIndex;
        int palette;
        boolean used;

        SpriteInfo(int index, int x, int y, int width, int height, int charIndex, int palette) {
            this.index = index;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.charIndex = charIndex;
            this.palette = palette;
            this.used = false;
        }

        Rectangle getBounds() {
            return new Rectangle(x, y, width, height);
        }

        boolean isAdjacentTo(SpriteInfo other, int tolerance) {
            // Expand bounds by tolerance
            Rectangle expanded =
                    new Rectangle(
                            x - tolerance,
                            y - tolerance,
                            width + tolerance * 2,
                            height + tolerance * 2);
            return expanded.intersects(other.getBounds());
        }
    }

    public SNESPPUDebugger(SNESPPU ppu) {
        this.setPPU(ppu);
        initComponentsCustom();
        initFileChooser();
        startUpdateTimer();
    }

    private void initFileChooser() {
        fileChooser = new JFileChooser();
        fileChooser.setFileFilter(new FileNameExtensionFilter("PNG Images", "png"));
        fileChooser.setCurrentDirectory(new File(System.getProperty("user.home")));
    }

    private int getImageWidth() {
        return SNESPPU.USE_HIRES ? SNESPPU.SCREEN_WIDTH_HIRES : SNESPPU.SCREEN_WIDTH;
    }

    private int getImageHeight() {
        return SNESPPU.USE_HIRES ? SNESPPU.SCREEN_HEIGHT_HIRES_MAX : SNESPPU.SCREEN_HEIGHT_MAX;
    }

    private void initComponentsCustom() {
        jCheckBox1 = new javax.swing.JCheckBox();
        jCheckBox2 = new javax.swing.JCheckBox();
        jCheckBox3 = new javax.swing.JCheckBox();
        jCheckBox4 = new javax.swing.JCheckBox();
        jCheckBox5 = new javax.swing.JCheckBox();

        setDefaultCloseOperation(javax.swing.WindowConstants.DISPOSE_ON_CLOSE);
        setTitle("SNES PPU Debugger");
        setAlwaysOnTop(true);

        jCheckBox1.setSelected(true);
        jCheckBox1.setText("BG1");
        jCheckBox1.setFocusable(false);
        jCheckBox1.addActionListener(evt -> jCheckBox1ActionPerformed(evt));

        jCheckBox2.setSelected(true);
        jCheckBox2.setText("BG2");
        jCheckBox2.setFocusable(false);
        jCheckBox2.addActionListener(evt -> jCheckBox2ActionPerformed(evt));

        jCheckBox3.setSelected(true);
        jCheckBox3.setText("BG4");
        jCheckBox3.setFocusable(false);
        jCheckBox3.addActionListener(evt -> jCheckBox3ActionPerformed(evt));

        jCheckBox4.setSelected(true);
        jCheckBox4.setText("BG3");
        jCheckBox4.setFocusable(false);
        jCheckBox4.addActionListener(evt -> jCheckBox4ActionPerformed(evt));

        jCheckBox5.setSelected(true);
        jCheckBox5.setText("OBJ");
        jCheckBox5.setFocusable(false);
        jCheckBox5.addActionListener(evt -> jCheckBox5ActionPerformed(evt));

        int imgWidth = getImageWidth();
        int imgHeight = getImageHeight();

        // Create images for each layer
        bg1Image = new BufferedImage(imgWidth, imgHeight, BufferedImage.TYPE_INT_ARGB);
        bg2Image = new BufferedImage(imgWidth, imgHeight, BufferedImage.TYPE_INT_ARGB);
        bg3Image = new BufferedImage(imgWidth, imgHeight, BufferedImage.TYPE_INT_ARGB);
        bg4Image = new BufferedImage(imgWidth, imgHeight, BufferedImage.TYPE_INT_ARGB);
        spriteImage = new BufferedImage(imgWidth, imgHeight, BufferedImage.TYPE_INT_ARGB);

        clearImageWithChecker(bg1Image);
        clearImageWithChecker(bg2Image);
        clearImageWithChecker(bg3Image);
        clearImageWithChecker(bg4Image);
        clearImageWithChecker(spriteImage);

        // Create labels
        bg1Label = new JLabel(new ImageIcon(bg1Image));
        bg2Label = new JLabel(new ImageIcon(bg2Image));
        bg3Label = new JLabel(new ImageIcon(bg3Image));
        bg4Label = new JLabel(new ImageIcon(bg4Image));
        spriteLabel = new JLabel(new ImageIcon(spriteImage));

        // Create export buttons
        JButton exportBg1Btn = new JButton("Export");
        JButton exportBg2Btn = new JButton("Export");
        JButton exportBg3Btn = new JButton("Export");
        JButton exportBg4Btn = new JButton("Export");
        JButton exportSpritesBtn = new JButton("Export View");
        JButton exportSpriteSheetBtn = new JButton("Export Sprite Sheet");
        JButton exportCapturedBtn = new JButton("Export Captured");
        JButton clearCapturedBtn = new JButton("Clear Captured");

        exportBg1Btn.addActionListener(e -> exportBackground(0, "BG1"));
        exportBg2Btn.addActionListener(e -> exportBackground(1, "BG2"));
        exportBg3Btn.addActionListener(e -> exportBackground(2, "BG3"));
        exportBg4Btn.addActionListener(e -> exportBackground(3, "BG4"));
        exportSpritesBtn.addActionListener(e -> exportSpriteView());
        exportSpriteSheetBtn.addActionListener(e -> exportSpriteSheet());
        exportCapturedBtn.addActionListener(e -> exportAllCapturedSprites());
        clearCapturedBtn.addActionListener(e -> clearCapturedSprites());

        // Auto-capture checkbox
        autoCaptureCheckbox = new JCheckBox("Auto-Capture");
        autoCaptureCheckbox.setFocusable(false);
        autoCaptureCheckbox.addActionListener(
                e -> {
                    autoCapture = autoCaptureCheckbox.isSelected();
                    if (autoCapture) {
                        String mode = captureCombined ? "Combined Sprites" : "Individual Sprites";
                        JOptionPane.showMessageDialog(
                                this,
                                "Auto-Capture enabled!\n\n"
                                        + "Mode: "
                                        + mode
                                        + "\n\n"
                                        + "Play through different areas of the game.\n"
                                        + "Unique sprites will be automatically collected.\n\n"
                                        + "Click 'Export Captured' when done.",
                                "Auto-Capture",
                                JOptionPane.INFORMATION_MESSAGE);
                    }
                });

        // Combined capture checkbox
        combinedCaptureCheckbox = new JCheckBox("Combined");
        combinedCaptureCheckbox.setFocusable(false);
        combinedCaptureCheckbox.setToolTipText("Capture multi-sprite characters as single images");
        combinedCaptureCheckbox.addActionListener(
                e -> {
                    captureCombined = combinedCaptureCheckbox.isSelected();
                });

        // Capture count label
        captureCountLabel = new JLabel("Captured: 0");
        captureCountLabel.setFont(new Font("SansSerif", Font.BOLD, 12));

        // Create tabbed pane
        JTabbedPane tabbedPane = new JTabbedPane();
        tabbedPane.addTab("BG1", createLayerPanel(bg1Label, exportBg1Btn));
        tabbedPane.addTab("BG2", createLayerPanel(bg2Label, exportBg2Btn));
        tabbedPane.addTab("BG3", createLayerPanel(bg3Label, exportBg3Btn));
        tabbedPane.addTab("BG4", createLayerPanel(bg4Label, exportBg4Btn));
        tabbedPane.addTab(
                "Sprites",
                createSpritePanel(
                        spriteLabel,
                        exportSpritesBtn,
                        exportSpriteSheetBtn,
                        exportCapturedBtn,
                        clearCapturedBtn));

        // Create checkbox panel
        JPanel checkBoxPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));
        checkBoxPanel.add(new JLabel("Enable:"));
        checkBoxPanel.add(jCheckBox1);
        checkBoxPanel.add(jCheckBox2);
        checkBoxPanel.add(jCheckBox4);
        checkBoxPanel.add(jCheckBox3);
        checkBoxPanel.add(jCheckBox5);
        checkBoxPanel.add(Box.createHorizontalStrut(20));
        checkBoxPanel.add(autoCaptureCheckbox);
        checkBoxPanel.add(combinedCaptureCheckbox);
        checkBoxPanel.add(Box.createHorizontalStrut(10));
        checkBoxPanel.add(captureCountLabel);

        // Layout
        setLayout(new BorderLayout());
        add(checkBoxPanel, BorderLayout.NORTH);
        add(tabbedPane, BorderLayout.CENTER);

        setSize(imgWidth + 50, imgHeight + 150);
        setLocationRelativeTo(null);
    }

    private JPanel createLayerPanel(JLabel label, JButton exportBtn) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(new JScrollPane(label), BorderLayout.CENTER);

        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttonPanel.add(exportBtn);
        panel.add(buttonPanel, BorderLayout.SOUTH);

        return panel;
    }

    private JPanel createSpritePanel(
            JLabel label,
            JButton exportViewBtn,
            JButton exportSheetBtn,
            JButton exportCapturedBtn,
            JButton clearCapturedBtn) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(new JScrollPane(label), BorderLayout.CENTER);

        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttonPanel.add(exportViewBtn);
        buttonPanel.add(exportSheetBtn);
        buttonPanel.add(new JSeparator(SwingConstants.VERTICAL));
        buttonPanel.add(exportCapturedBtn);
        buttonPanel.add(clearCapturedBtn);
        panel.add(buttonPanel, BorderLayout.SOUTH);

        return panel;
    }

    private void clearImageWithChecker(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int[] pixels = new int[width * height];

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                pixels[y * width + x] = getCheckerPixel(x, y);
            }
        }

        image.setRGB(0, 0, width, height, pixels, 0, width);
    }

    private int getCheckerPixel(int x, int y) {
        boolean isLight = ((x / CHECKER_SIZE) + (y / CHECKER_SIZE)) % 2 == 0;
        return isLight ? CHECKER_LIGHT : CHECKER_DARK;
    }

    public void startUpdateTimer() {
        if (updateTimer == null) {
            updateTimer = new Timer(100, e -> updateLayerViews());
        }
        updateTimer.start();
    }

    private void updateLayerViews() {
        if (ppu == null) {
            return;
        }

        try {
            updateStatusTitle();
            renderBackgroundLayer(0, bg1Image);
            renderBackgroundLayer(1, bg2Image);
            renderBackgroundLayer(2, bg3Image);
            renderBackgroundLayer(3, bg4Image);
            renderSpriteLayer(spriteImage);

            bg1Label.repaint();
            bg2Label.repaint();
            bg3Label.repaint();
            bg4Label.repaint();
            spriteLabel.repaint();

            // Auto-capture sprites if enabled
            if (autoCapture) {
                if (captureCombined) {
                    captureCombinedSprites();
                } else {
                    captureVisibleSprites();
                }
                updateCaptureCountLabel();
            }
        } catch (Exception ex) {
            // Ignore errors
        }
    }

    private void updateStatusTitle() {
        StringBuilder main = new StringBuilder(5);
        StringBuilder sub = new StringBuilder(5);
        for (int layer = 0; layer < 5; layer++) {
            main.append(ppu.isMainScreenEnabled(layer) ? "1234O".charAt(layer) : '-');
            sub.append(ppu.isSubScreenEnabled(layer) ? "1234O".charAt(layer) : '-');
        }
        setTitle(
                String.format(
                        "SNES PPU Debugger - mode %d, display %s, brightness %d, TM=%s, TS=%s",
                        ppu.getBGMode(),
                        ppu.isDisplayDisable() ? "off" : "on",
                        ppu.getDisplayBrightness(),
                        main,
                        sub));
    }

    // ==================== Auto-Capture Functions ====================

    private void captureVisibleSprites() {
        if (ppu == null) {
            return;
        }

        int[] vram = ppu.getVRAM();
        int[] cgram = ppu.getCGRAM();

        for (int sprite = 0; sprite < 128; sprite++) {
            if (!isSpriteVisible(sprite)) {
                continue;
            }

            // Calculate unique hash for this sprite
            String hash = calculateSpriteHash(sprite, vram, cgram);

            if (hash != null && !capturedSprites.containsKey(hash)) {
                // Render and store the sprite
                BufferedImage spriteImg = renderSingleSprite(sprite, vram, cgram);

                if (spriteImg != null && !isEmptyImage(spriteImg)) {
                    int width = ppu.getObjWidth(sprite);
                    int height = ppu.getObjHeight(sprite);
                    int charIndex = ppu.objChar[sprite];
                    int palette = ppu.objPalette[sprite];

                    capturedSprites.put(
                            hash, new SpriteSnapshot(spriteImg, width, height, charIndex, palette));
                }
            }
        }
    }

    private void captureCombinedSprites() {
        if (ppu == null) {
            return;
        }

        int[] vram = ppu.getVRAM();
        int[] cgram = ppu.getCGRAM();

        // Get all visible sprites info
        List<SpriteInfo> visibleSprites = new ArrayList<>();

        for (int sprite = 0; sprite < 128; sprite++) {
            if (!isSpriteVisible(sprite)) {
                continue;
            }

            int sprX = ppu.objX[sprite];
            int sprY = ppu.objY[sprite];

            if (sprX >= 256) {
                sprX -= 512;
            }

            int width = ppu.getObjWidth(sprite);
            int height = ppu.getObjHeight(sprite);
            int charIndex = ppu.objChar[sprite];
            int palette = ppu.objPalette[sprite];

            visibleSprites.add(
                    new SpriteInfo(sprite, sprX, sprY, width, height, charIndex, palette));
        }

        // Find and capture sprite groups
        List<List<SpriteInfo>> groups = findSpriteGroups(visibleSprites);

        for (List<SpriteInfo> group : groups) {
            if (group.isEmpty()) {
                continue;
            }

            // Calculate combined hash
            String hash = calculateCombinedHash(group, vram, cgram);

            if (hash != null && !capturedCombinedSprites.containsKey(hash)) {
                // Render combined sprite
                BufferedImage combinedImg = renderCombinedSprite(group, vram, cgram);

                if (combinedImg != null && !isEmptyImage(combinedImg)) {
                    List<Integer> indices = new ArrayList<>();
                    for (SpriteInfo info : group) {
                        indices.add(info.index);
                    }

                    capturedCombinedSprites.put(
                            hash,
                            new CombinedSpriteSnapshot(
                                    combinedImg,
                                    combinedImg.getWidth(),
                                    combinedImg.getHeight(),
                                    group.size(),
                                    indices));
                }
            }
        }
    }

    private List<List<SpriteInfo>> findSpriteGroups(List<SpriteInfo> sprites) {
        List<List<SpriteInfo>> groups = new ArrayList<>();

        // Reset used flags
        for (SpriteInfo sprite : sprites) {
            sprite.used = false;
        }

        for (SpriteInfo sprite : sprites) {
            if (sprite.used) {
                continue;
            }

            // Start a new group
            List<SpriteInfo> group = new ArrayList<>();
            Queue<SpriteInfo> queue = new LinkedList<>();

            sprite.used = true;
            queue.add(sprite);

            while (!queue.isEmpty()) {
                SpriteInfo current = queue.poll();
                group.add(current);

                // Find adjacent sprites
                for (SpriteInfo other : sprites) {
                    if (!other.used && current.isAdjacentTo(other, COMBINE_TOLERANCE)) {
                        // Check if adding this sprite would exceed max size
                        Rectangle combinedBounds = calculateGroupBounds(group);
                        Rectangle newBounds = combinedBounds.union(other.getBounds());

                        if (newBounds.width <= MAX_COMBINED_SIZE
                                && newBounds.height <= MAX_COMBINED_SIZE) {
                            other.used = true;
                            queue.add(other);
                        }
                    }
                }
            }

            groups.add(group);
        }

        return groups;
    }

    private Rectangle calculateGroupBounds(List<SpriteInfo> group) {
        if (group.isEmpty()) {
            return new Rectangle(0, 0, 0, 0);
        }

        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;

        for (SpriteInfo sprite : group) {
            minX = Math.min(minX, sprite.x);
            minY = Math.min(minY, sprite.y);
            maxX = Math.max(maxX, sprite.x + sprite.width);
            maxY = Math.max(maxY, sprite.y + sprite.height);
        }

        return new Rectangle(minX, minY, maxX - minX, maxY - minY);
    }

    private String calculateCombinedHash(List<SpriteInfo> group, int[] vram, int[] cgram) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");

            // Sort by position for consistent hashing
            List<SpriteInfo> sorted = new ArrayList<>(group);
            sorted.sort(
                    (a, b) -> {
                        if (a.y != b.y) return Integer.compare(a.y, b.y);
                        return Integer.compare(a.x, b.x);
                    });

            // Calculate relative positions
            Rectangle bounds = calculateGroupBounds(sorted);

            for (SpriteInfo sprite : sorted) {
                // Add relative position
                int relX = sprite.x - bounds.x;
                int relY = sprite.y - bounds.y;
                md.update((byte) relX);
                md.update((byte) relY);
                md.update((byte) sprite.width);
                md.update((byte) sprite.height);

                // Add tile data
                int tiledataAddr = ppu.objTiledataAddress;
                if (ppu.objNameSelect[sprite.index] != 0) {
                    tiledataAddr += (1 + ppu.objNameSelect2) << 12;
                }

                int chrX = sprite.charIndex & 0x0F;
                int chrY = (sprite.charIndex >> 4) & 0x0F;

                int tileWidth = sprite.width / 8;
                int tileHeight = sprite.height / 8;

                for (int ty = 0; ty < tileHeight; ty++) {
                    for (int tx = 0; tx < tileWidth; tx++) {
                        int charIndex = ((chrY + ty) & 0x0F) * 16 + ((chrX + tx) & 0x0F);

                        for (int row = 0; row < 8; row++) {
                            int addr = (tiledataAddr + (charIndex << 4) + row) & 0x7FFF;
                            int dataLo = vram[addr];
                            int dataHi = vram[(addr + 8) & 0x7FFF];

                            md.update((byte) (dataLo & 0xFF));
                            md.update((byte) ((dataLo >> 8) & 0xFF));
                            md.update((byte) (dataHi & 0xFF));
                            md.update((byte) ((dataHi >> 8) & 0xFF));
                        }
                    }
                }

                // Hash palette data
                int paletteBase = 128 + (sprite.palette << 4);
                for (int i = 0; i < 16; i++) {
                    int color = cgram[(paletteBase + i) & 0xFF];
                    md.update((byte) (color & 0xFF));
                    md.update((byte) ((color >> 8) & 0xFF));
                }
            }

            // Convert to hex string
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b & 0xFF));
            }

            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }

    private BufferedImage renderCombinedSprite(List<SpriteInfo> group, int[] vram, int[] cgram) {
        if (group.isEmpty()) {
            return null;
        }

        Rectangle bounds = calculateGroupBounds(group);

        if (bounds.width <= 0 || bounds.height <= 0) {
            return null;
        }

        BufferedImage image =
                new BufferedImage(bounds.width, bounds.height, BufferedImage.TYPE_INT_ARGB);
        int[] pixels = new int[bounds.width * bounds.height];

        // Initialize as transparent
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0x00000000;
        }

        // Render each sprite in the group (back to front based on OAM order)
        List<SpriteInfo> sorted = new ArrayList<>(group);
        sorted.sort(
                (a, b) ->
                        Integer.compare(
                                b.index, a.index)); // Higher index = lower priority = render first

        for (SpriteInfo sprite : sorted) {
            renderSpriteToBuffer(
                    pixels,
                    bounds.width,
                    bounds.height,
                    sprite.x - bounds.x,
                    sprite.y - bounds.y,
                    sprite.index,
                    vram,
                    cgram);
        }

        image.setRGB(0, 0, bounds.width, bounds.height, pixels, 0, bounds.width);
        return image;
    }

    private void renderSpriteToBuffer(
            int[] pixels,
            int bufferWidth,
            int bufferHeight,
            int offsetX,
            int offsetY,
            int sprite,
            int[] vram,
            int[] cgram) {

        int sprChar = ppu.objChar[sprite];
        int sprPalette = 128 + (ppu.objPalette[sprite] << 4);
        boolean hFlip = ppu.objHFlip[sprite];
        boolean vFlip = ppu.objVFlip[sprite];

        int sprWidth = ppu.getObjWidth(sprite);
        int sprHeight = ppu.getObjHeight(sprite);

        int tiledataAddr = ppu.objTiledataAddress;
        if (ppu.objNameSelect[sprite] != 0) {
            tiledataAddr += (1 + ppu.objNameSelect2) << 12;
        }

        int chrX = sprChar & 0x0F;
        int chrY = (sprChar >> 4) & 0x0F;

        int tileWidth = sprWidth / 8;
        int tileHeight = sprHeight / 8;

        for (int ty = 0; ty < tileHeight; ty++) {
            for (int tx = 0; tx < tileWidth; tx++) {
                int actualTx = hFlip ? (tileWidth - 1 - tx) : tx;
                int actualTy = vFlip ? (tileHeight - 1 - ty) : ty;

                int charIndex = ((chrY + actualTy) & 0x0F) * 16 + ((chrX + actualTx) & 0x0F);

                for (int py = 0; py < 8; py++) {
                    int fineY = vFlip ? (7 - py) : py;
                    int addr = (tiledataAddr + (charIndex << 4) + fineY) & 0x7FFF;
                    int dataLo = vram[addr];
                    int dataHi = vram[(addr + 8) & 0x7FFF];

                    for (int px = 0; px < 8; px++) {
                        int fineX = hFlip ? px : (7 - px);
                        int color =
                                ((dataLo >> fineX) & 1)
                                        | (((dataLo >> (fineX + 8)) & 1) << 1)
                                        | (((dataHi >> fineX) & 1) << 2)
                                        | (((dataHi >> (fineX + 8)) & 1) << 3);

                        if (color != 0) {
                            int destX = offsetX + tx * 8 + px;
                            int destY = offsetY + ty * 8 + py;

                            if (destX >= 0
                                    && destX < bufferWidth
                                    && destY >= 0
                                    && destY < bufferHeight) {
                                int snesColor = cgram[(sprPalette + color) & 0xFF] & 0x7FFF;
                                int rgb = convertSNESColorOpaque(snesColor);
                                pixels[destY * bufferWidth + destX] = rgb;
                            }
                        }
                    }
                }
            }
        }
    }

    private boolean isSpriteVisible(int sprite) {
        int sprX = ppu.objX[sprite];
        if (sprX >= 256) {
            sprX -= 512;
        }

        int width = ppu.getObjWidth(sprite);
        int height = ppu.getObjHeight(sprite);

        // Check if sprite is at least partially visible
        boolean visibleX = sprX > -width && sprX < 256;
        boolean visibleY = true; // Y wraps around

        return visibleX && visibleY;
    }

    private String calculateSpriteHash(int sprite, int[] vram, int[] cgram) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");

            int sprChar = ppu.objChar[sprite];
            int palette = ppu.objPalette[sprite];
            int width = ppu.getObjWidth(sprite);
            int height = ppu.getObjHeight(sprite);

            // Add dimensions to hash
            md.update((byte) width);
            md.update((byte) height);

            // Get tile data address
            int tiledataAddr = ppu.objTiledataAddress;
            if (ppu.objNameSelect[sprite] != 0) {
                tiledataAddr += (1 + ppu.objNameSelect2) << 12;
            }

            int chrX = sprChar & 0x0F;
            int chrY = (sprChar >> 4) & 0x0F;

            int tileWidth = width / 8;
            int tileHeight = height / 8;

            // Hash all tile data
            for (int ty = 0; ty < tileHeight; ty++) {
                for (int tx = 0; tx < tileWidth; tx++) {
                    int charIndex = ((chrY + ty) & 0x0F) * 16 + ((chrX + tx) & 0x0F);

                    for (int row = 0; row < 8; row++) {
                        int addr = (tiledataAddr + (charIndex << 4) + row) & 0x7FFF;
                        int dataLo = vram[addr];
                        int dataHi = vram[(addr + 8) & 0x7FFF];

                        md.update((byte) (dataLo & 0xFF));
                        md.update((byte) ((dataLo >> 8) & 0xFF));
                        md.update((byte) (dataHi & 0xFF));
                        md.update((byte) ((dataHi >> 8) & 0xFF));
                    }
                }
            }

            // Hash palette data
            int paletteBase = 128 + (palette << 4);
            for (int i = 0; i < 16; i++) {
                int color = cgram[(paletteBase + i) & 0xFF];
                md.update((byte) (color & 0xFF));
                md.update((byte) ((color >> 8) & 0xFF));
            }

            // Convert to hex string
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b & 0xFF));
            }

            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }

    private BufferedImage renderSingleSprite(int sprite, int[] vram, int[] cgram) {
        int width = ppu.getObjWidth(sprite);
        int height = ppu.getObjHeight(sprite);

        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        int[] pixels = new int[width * height];

        // Initialize as transparent
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0x00000000;
        }

        int sprChar = ppu.objChar[sprite];
        int sprPalette = 128 + (ppu.objPalette[sprite] << 4);
        boolean hFlip = ppu.objHFlip[sprite];
        boolean vFlip = ppu.objVFlip[sprite];

        int tiledataAddr = ppu.objTiledataAddress;
        if (ppu.objNameSelect[sprite] != 0) {
            tiledataAddr += (1 + ppu.objNameSelect2) << 12;
        }

        int chrX = sprChar & 0x0F;
        int chrY = (sprChar >> 4) & 0x0F;

        int tileWidth = width / 8;
        int tileHeight = height / 8;

        for (int ty = 0; ty < tileHeight; ty++) {
            for (int tx = 0; tx < tileWidth; tx++) {
                int actualTx = hFlip ? (tileWidth - 1 - tx) : tx;
                int actualTy = vFlip ? (tileHeight - 1 - ty) : ty;

                int charIndex = ((chrY + actualTy) & 0x0F) * 16 + ((chrX + actualTx) & 0x0F);

                for (int py = 0; py < 8; py++) {
                    int fineY = vFlip ? (7 - py) : py;
                    int addr = (tiledataAddr + (charIndex << 4) + fineY) & 0x7FFF;
                    int dataLo = vram[addr];
                    int dataHi = vram[(addr + 8) & 0x7FFF];

                    for (int px = 0; px < 8; px++) {
                        int fineX = hFlip ? px : (7 - px);
                        int color =
                                ((dataLo >> fineX) & 1)
                                        | (((dataLo >> (fineX + 8)) & 1) << 1)
                                        | (((dataHi >> fineX) & 1) << 2)
                                        | (((dataHi >> (fineX + 8)) & 1) << 3);

                        if (color != 0) {
                            int destX = tx * 8 + px;
                            int destY = ty * 8 + py;

                            int snesColor = cgram[(sprPalette + color) & 0xFF] & 0x7FFF;
                            int rgb = convertSNESColorOpaque(snesColor);

                            pixels[destY * width + destX] = rgb;
                        }
                    }
                }
            }
        }

        image.setRGB(0, 0, width, height, pixels, 0, width);
        return image;
    }

    private boolean isEmptyImage(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int pixel = image.getRGB(x, y);
                if ((pixel & 0xFF000000) != 0) {
                    return false;
                }
            }
        }

        return true;
    }

    private void updateCaptureCountLabel() {
        SwingUtilities.invokeLater(
                () -> {
                    int count =
                            captureCombined
                                    ? capturedCombinedSprites.size()
                                    : capturedSprites.size();
                    String type = captureCombined ? " (combined)" : "";
                    captureCountLabel.setText("Captured: " + count + type);
                });
    }

    private void clearCapturedSprites() {
        int count = capturedSprites.size() + capturedCombinedSprites.size();
        capturedSprites.clear();
        capturedCombinedSprites.clear();
        updateCaptureCountLabel();

        JOptionPane.showMessageDialog(
                this,
                "Cleared " + count + " captured sprites.",
                "Cleared",
                JOptionPane.INFORMATION_MESSAGE);
    }

    private void exportAllCapturedSprites() {
        if (captureCombined) {
            exportCombinedSprites();
        } else {
            exportIndividualSprites();
        }
    }

    private void exportIndividualSprites() {
        if (capturedSprites.isEmpty()) {
            JOptionPane.showMessageDialog(
                    this,
                    "No individual sprites captured yet!\n\n"
                            + "Enable 'Auto-Capture' (without 'Combined') and play through the game\n"
                            + "to collect sprites automatically.",
                    "No Sprites",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }

        // Calculate optimal sheet layout
        int spriteCount = capturedSprites.size();

        // Find maximum dimensions
        int maxWidth = 8;
        int maxHeight = 8;
        for (SpriteSnapshot snapshot : capturedSprites.values()) {
            maxWidth = Math.max(maxWidth, snapshot.width);
            maxHeight = Math.max(maxHeight, snapshot.height);
        }

        // Add padding
        int cellWidth = maxWidth + 2;
        int cellHeight = maxHeight + 2;

        // Calculate grid size
        int cols = Math.min(16, spriteCount);
        int rows = (spriteCount + cols - 1) / cols;

        int sheetWidth = cols * cellWidth;
        int sheetHeight = rows * cellHeight;

        BufferedImage sheet =
                new BufferedImage(sheetWidth, sheetHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = sheet.createGraphics();

        // Fill with transparency
        g.setComposite(AlphaComposite.Clear);
        g.fillRect(0, 0, sheetWidth, sheetHeight);
        g.setComposite(AlphaComposite.SrcOver);

        // Draw each sprite
        int index = 0;
        for (SpriteSnapshot snapshot : capturedSprites.values()) {
            int x = (index % cols) * cellWidth + 1;
            int y = (index / cols) * cellHeight + 1;

            // Center the sprite in its cell
            int offsetX = (maxWidth - snapshot.width) / 2;
            int offsetY = (maxHeight - snapshot.height) / 2;

            g.drawImage(snapshot.image, x + offsetX, y + offsetY, null);
            index++;
        }

        g.dispose();

        // Save
        fileChooser.setSelectedFile(new File("captured_sprites_" + spriteCount + ".png"));

        if (fileChooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            File file = fileChooser.getSelectedFile();
            if (!file.getName().toLowerCase().endsWith(".png")) {
                file = new File(file.getAbsolutePath() + ".png");
            }

            try {
                ImageIO.write(sheet, "PNG", file);

                // Also export a metadata file
                exportSpriteMetadata(file, capturedSprites);

                JOptionPane.showMessageDialog(
                        this,
                        "Exported "
                                + spriteCount
                                + " unique sprites to:\n"
                                + file.getName()
                                + "\n\nSheet size: "
                                + sheetWidth
                                + "x"
                                + sheetHeight
                                + "\nCell size: "
                                + cellWidth
                                + "x"
                                + cellHeight
                                + "\nGrid: "
                                + cols
                                + "x"
                                + rows,
                        "Export Complete",
                        JOptionPane.INFORMATION_MESSAGE);
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(
                        this,
                        "Error exporting: " + ex.getMessage(),
                        "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private void exportCombinedSprites() {
        if (capturedCombinedSprites.isEmpty()) {
            JOptionPane.showMessageDialog(
                    this,
                    "No combined sprites captured yet!\n\n"
                            + "Enable 'Auto-Capture' with 'Combined' checked and play through the game\n"
                            + "to collect combined sprites automatically.",
                    "No Sprites",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }

        // Calculate optimal sheet layout
        int spriteCount = capturedCombinedSprites.size();

        // Find maximum dimensions
        int maxWidth = 8;
        int maxHeight = 8;
        for (CombinedSpriteSnapshot snapshot : capturedCombinedSprites.values()) {
            maxWidth = Math.max(maxWidth, snapshot.width);
            maxHeight = Math.max(maxHeight, snapshot.height);
        }

        // Add padding
        int cellWidth = maxWidth + 4;
        int cellHeight = maxHeight + 4;

        // Calculate grid size (fewer columns for larger combined sprites)
        int cols = Math.max(4, Math.min(12, 512 / cellWidth));
        int rows = (spriteCount + cols - 1) / cols;

        int sheetWidth = cols * cellWidth;
        int sheetHeight = rows * cellHeight;

        BufferedImage sheet =
                new BufferedImage(sheetWidth, sheetHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = sheet.createGraphics();

        // Fill with transparency
        g.setComposite(AlphaComposite.Clear);
        g.fillRect(0, 0, sheetWidth, sheetHeight);
        g.setComposite(AlphaComposite.SrcOver);

        // Draw each sprite
        int index = 0;
        for (CombinedSpriteSnapshot snapshot : capturedCombinedSprites.values()) {
            int x = (index % cols) * cellWidth + 2;
            int y = (index / cols) * cellHeight + 2;

            // Center the sprite in its cell
            int offsetX = (maxWidth - snapshot.width) / 2;
            int offsetY = (maxHeight - snapshot.height) / 2;

            g.drawImage(snapshot.image, x + offsetX, y + offsetY, null);
            index++;
        }

        g.dispose();

        // Save
        fileChooser.setSelectedFile(new File("captured_combined_sprites_" + spriteCount + ".png"));

        if (fileChooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            File file = fileChooser.getSelectedFile();
            if (!file.getName().toLowerCase().endsWith(".png")) {
                file = new File(file.getAbsolutePath() + ".png");
            }

            try {
                ImageIO.write(sheet, "PNG", file);

                // Also export a metadata file
                exportCombinedSpriteMetadata(file, capturedCombinedSprites);

                JOptionPane.showMessageDialog(
                        this,
                        "Exported "
                                + spriteCount
                                + " combined sprites to:\n"
                                + file.getName()
                                + "\n\nSheet size: "
                                + sheetWidth
                                + "x"
                                + sheetHeight
                                + "\nMax sprite size: "
                                + maxWidth
                                + "x"
                                + maxHeight
                                + "\nGrid: "
                                + cols
                                + "x"
                                + rows,
                        "Export Complete",
                        JOptionPane.INFORMATION_MESSAGE);
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(
                        this,
                        "Error exporting: " + ex.getMessage(),
                        "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private void exportSpriteMetadata(File imageFile, Map<String, SpriteSnapshot> sprites) {
        File metaFile = new File(imageFile.getAbsolutePath().replace(".png", "_meta.txt"));

        try (java.io.PrintWriter writer = new java.io.PrintWriter(metaFile)) {
            writer.println("SNES Sprite Sheet Metadata");
            writer.println("==========================");
            writer.println("Total Sprites: " + sprites.size());
            writer.println("Type: Individual Sprites");
            writer.println();

            int index = 0;
            for (Map.Entry<String, SpriteSnapshot> entry : sprites.entrySet()) {
                SpriteSnapshot snapshot = entry.getValue();
                writer.println("Sprite " + index + ":");
                writer.println("  Size: " + snapshot.width + "x" + snapshot.height);
                writer.println("  Char: 0x" + Integer.toHexString(snapshot.charIndex));
                writer.println("  Palette: " + snapshot.palette);
                writer.println("  Hash: " + entry.getKey().substring(0, 16) + "...");
                writer.println();
                index++;
            }
        } catch (IOException ex) {
            // Ignore metadata errors
        }
    }

    private void exportCombinedSpriteMetadata(
            File imageFile, Map<String, CombinedSpriteSnapshot> sprites) {
        File metaFile = new File(imageFile.getAbsolutePath().replace(".png", "_meta.txt"));

        try (java.io.PrintWriter writer = new java.io.PrintWriter(metaFile)) {
            writer.println("SNES Combined Sprite Sheet Metadata");
            writer.println("====================================");
            writer.println("Total Combined Sprites: " + sprites.size());
            writer.println("Type: Combined Sprites (Multi-OAM)");
            writer.println("Combine Tolerance: " + COMBINE_TOLERANCE + " pixels");
            writer.println("Max Combined Size: " + MAX_COMBINED_SIZE + "x" + MAX_COMBINED_SIZE);
            writer.println();

            int index = 0;
            for (Map.Entry<String, CombinedSpriteSnapshot> entry : sprites.entrySet()) {
                CombinedSpriteSnapshot snapshot = entry.getValue();
                writer.println("Combined Sprite " + index + ":");
                writer.println("  Size: " + snapshot.width + "x" + snapshot.height);
                writer.println("  OAM Sprites: " + snapshot.spriteCount);
                writer.println("  OAM Indices: " + snapshot.spriteIndices);
                writer.println("  Hash: " + entry.getKey().substring(0, 16) + "...");
                writer.println();
                index++;
            }
        } catch (IOException ex) {
            // Ignore metadata errors
        }
    }

    // ==================== Export Functions ====================
    private void exportBackground(int bgIndex, String name) {
        if (ppu == null) {
            JOptionPane.showMessageDialog(
                    this, "PPU not initialized", "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }

        fileChooser.setSelectedFile(new File(name + ".png"));

        if (fileChooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            File file = fileChooser.getSelectedFile();
            if (!file.getName().toLowerCase().endsWith(".png")) {
                file = new File(file.getAbsolutePath() + ".png");
            }

            try {
                BufferedImage exportImage = createTransparentBackgroundImage(bgIndex);
                ImageIO.write(exportImage, "PNG", file);
                JOptionPane.showMessageDialog(
                        this,
                        "Exported to: " + file.getName(),
                        "Export Complete",
                        JOptionPane.INFORMATION_MESSAGE);
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(
                        this,
                        "Error exporting: " + ex.getMessage(),
                        "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private void exportSpriteView() {
        if (ppu == null) {
            JOptionPane.showMessageDialog(
                    this, "PPU not initialized", "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }

        fileChooser.setSelectedFile(new File("sprites_view.png"));

        if (fileChooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            File file = fileChooser.getSelectedFile();
            if (!file.getName().toLowerCase().endsWith(".png")) {
                file = new File(file.getAbsolutePath() + ".png");
            }

            try {
                BufferedImage exportImage = createTransparentSpriteViewImage();
                ImageIO.write(exportImage, "PNG", file);
                JOptionPane.showMessageDialog(
                        this,
                        "Exported to: " + file.getName(),
                        "Export Complete",
                        JOptionPane.INFORMATION_MESSAGE);
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(
                        this,
                        "Error exporting: " + ex.getMessage(),
                        "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private void exportSpriteSheet() {
        if (ppu == null) {
            JOptionPane.showMessageDialog(
                    this, "PPU not initialized", "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }

        fileChooser.setSelectedFile(new File("sprite_sheet.png"));

        if (fileChooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            File file = fileChooser.getSelectedFile();
            if (!file.getName().toLowerCase().endsWith(".png")) {
                file = new File(file.getAbsolutePath() + ".png");
            }

            try {
                BufferedImage spriteSheet = createSpriteSheet();
                ImageIO.write(spriteSheet, "PNG", file);
                JOptionPane.showMessageDialog(
                        this,
                        "Exported " + countActiveSprites() + " sprites to: " + file.getName(),
                        "Export Complete",
                        JOptionPane.INFORMATION_MESSAGE);
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(
                        this,
                        "Error exporting: " + ex.getMessage(),
                        "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private int countActiveSprites() {
        int count = 0;
        for (int i = 0; i < 128; i++) {
            int sprX = ppu.objX[i];
            if (sprX >= 256) {
                sprX -= 512;
            }
            // Count sprites that are at least partially visible
            int width = ppu.getObjWidth(i);
            if (sprX > -width && sprX < 256) {
                count++;
            }
        }
        return count;
    }

    private BufferedImage createTransparentBackgroundImage(int bgIndex) {
        int width = getImageWidth();
        int height = getImageHeight();
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);

        int bgMode = ppu.getBGMode();
        int bpp = getBppForBackground(bgMode, bgIndex);

        if (bpp == 0) {
            return image; // Return empty transparent image
        }

        if (bgMode == 7) {
            renderMode7BackgroundTransparent(bgIndex, image);
            return image;
        }

        int[] pixels = new int[width * height];
        // Initialize as fully transparent
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0x00000000;
        }

        int[] vram = ppu.getVRAM();
        int[] cgram = ppu.getCGRAM();

        int tiledataAddr = ppu.bgTiledataAddress[bgIndex];
        int screenAddr = ppu.bgScreenAddress[bgIndex];
        int screenSize = ppu.bgScreenSize[bgIndex];
        boolean largeTile = ppu.bgTileSize[bgIndex];

        boolean isHiRes = (bgMode == 5 || bgMode == 6);
        int outputHeight = SNESPPU.SCREEN_HEIGHT_MAX;

        int hScroll = ppu.bgHOffset[bgIndex];
        int vScroll = ppu.bgVOffset[bgIndex];

        for (int y = 0; y < outputHeight; y++) {
            int rasterLine = Math.min(y + 1, ppu.bgHOffsetPerLine[bgIndex].length - 1);
            int lineHScroll = ppu.bgHOffsetPerLine[bgIndex][rasterLine];
            int lineVScroll = ppu.bgVOffsetPerLine[bgIndex][rasterLine];
            if (isHiRes) {
                renderBGScanlineHiResTransparent(
                        pixels,
                        width,
                        y,
                        bgIndex,
                        vram,
                        cgram,
                        tiledataAddr,
                        screenAddr,
                        screenSize,
                        largeTile,
                        lineHScroll,
                        lineVScroll,
                        bpp);
            } else {
                renderBGScanlineTransparent(
                        pixels,
                        width,
                        y,
                        bgIndex,
                        vram,
                        cgram,
                        tiledataAddr,
                        screenAddr,
                        screenSize,
                        largeTile,
                        lineHScroll,
                        lineVScroll,
                        bpp);
            }
        }

        image.setRGB(0, 0, width, height, pixels, 0, width);
        return image;
    }

    private BufferedImage createTransparentSpriteViewImage() {
        int width = getImageWidth();
        int height = getImageHeight();
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);

        int[] pixels = new int[width * height];
        // Initialize as fully transparent
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0x00000000;
        }

        int[] vram = ppu.getVRAM();
        int[] cgram = ppu.getCGRAM();

        int visibleHeight = SNESPPU.SCREEN_HEIGHT_MAX;

        for (int sprite = 127; sprite >= 0; sprite--) {
            renderSpriteToPixels(pixels, width, height, sprite, vram, cgram, visibleHeight, true);
        }

        image.setRGB(0, 0, width, height, pixels, 0, width);
        return image;
    }

    private BufferedImage createSpriteSheet() {
        int[] vram = ppu.getVRAM();
        int[] cgram = ppu.getCGRAM();

        // Get max sprite size for this configuration
        int objSize = ppu.objBaseSize;
        int maxWidth = Math.max(SNESPPU.OBJ_WIDTH[objSize][0], SNESPPU.OBJ_WIDTH[objSize][1]);
        int maxHeight = Math.max(SNESPPU.OBJ_HEIGHT[objSize][0], SNESPPU.OBJ_HEIGHT[objSize][1]);

        // Add 1 pixel padding between sprites
        int cellWidth = maxWidth + 1;
        int cellHeight = maxHeight + 1;

        // Calculate sheet dimensions
        int sheetWidth = SPRITE_SHEET_COLUMNS * cellWidth;
        int sheetHeight = SPRITE_SHEET_ROWS * cellHeight;

        BufferedImage sheet =
                new BufferedImage(sheetWidth, sheetHeight, BufferedImage.TYPE_INT_ARGB);
        int[] pixels = new int[sheetWidth * sheetHeight];

        // Initialize as fully transparent
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0x00000000;
        }

        // Render each sprite to its cell
        for (int sprite = 0; sprite < 128; sprite++) {
            int cellX = (sprite % SPRITE_SHEET_COLUMNS) * cellWidth;
            int cellY = (sprite / SPRITE_SHEET_COLUMNS) * cellHeight;

            renderSpriteToCellTransparent(pixels, sheetWidth, cellX, cellY, sprite, vram, cgram);
        }

        sheet.setRGB(0, 0, sheetWidth, sheetHeight, pixels, 0, sheetWidth);
        return sheet;
    }

    private void renderSpriteToCellTransparent(
            int[] pixels, int stride, int cellX, int cellY, int sprite, int[] vram, int[] cgram) {
        int sprChar = ppu.objChar[sprite];
        int sprPalette = 128 + (ppu.objPalette[sprite] << 4);
        boolean hFlip = ppu.objHFlip[sprite];
        boolean vFlip = ppu.objVFlip[sprite];

        int sprWidth = ppu.getObjWidth(sprite);
        int sprHeight = ppu.getObjHeight(sprite);

        int tiledataAddr = ppu.objTiledataAddress;
        if (ppu.objNameSelect[sprite] != 0) {
            tiledataAddr += (1 + ppu.objNameSelect2) << 12;
        }

        int chrX = sprChar & 0x0F;
        int chrY = (sprChar >> 4) & 0x0F;

        int tileWidth = sprWidth / 8;
        int tileHeight = sprHeight / 8;

        for (int ty = 0; ty < tileHeight; ty++) {
            for (int tx = 0; tx < tileWidth; tx++) {
                int actualTx = hFlip ? (tileWidth - 1 - tx) : tx;
                int actualTy = vFlip ? (tileHeight - 1 - ty) : ty;

                int charIndex = ((chrY + actualTy) & 0x0F) * 16 + ((chrX + actualTx) & 0x0F);

                for (int py = 0; py < 8; py++) {
                    int fineY = vFlip ? (7 - py) : py;
                    int addr = (tiledataAddr + (charIndex << 4) + fineY) & 0x7FFF;
                    int dataLo = vram[addr];
                    int dataHi = vram[(addr + 8) & 0x7FFF];

                    for (int px = 0; px < 8; px++) {
                        int fineX = hFlip ? px : (7 - px);
                        int color =
                                ((dataLo >> fineX) & 1)
                                        | (((dataLo >> (fineX + 8)) & 1) << 1)
                                        | (((dataHi >> fineX) & 1) << 2)
                                        | (((dataHi >> (fineX + 8)) & 1) << 3);

                        if (color != 0) {
                            int destX = cellX + tx * 8 + px;
                            int destY = cellY + ty * 8 + py;

                            int snesColor = cgram[(sprPalette + color) & 0xFF] & 0x7FFF;
                            int rgb = convertSNESColorOpaque(snesColor);

                            pixels[destY * stride + destX] = rgb;
                        }
                    }
                }
            }
        }
    }

    private void renderSpriteToPixels(
            int[] pixels,
            int width,
            int height,
            int sprite,
            int[] vram,
            int[] cgram,
            int visibleHeight,
            boolean usePosition) {
        int sprX = usePosition ? ppu.objX[sprite] : 0;
        int sprY = usePosition ? ppu.objY[sprite] : 0;
        int sprChar = ppu.objChar[sprite];
        int sprPalette = 128 + (ppu.objPalette[sprite] << 4);
        boolean hFlip = ppu.objHFlip[sprite];
        boolean vFlip = ppu.objVFlip[sprite];

        int sprWidth = ppu.getObjWidth(sprite);
        int sprHeight = ppu.getObjHeight(sprite);

        if (usePosition && sprX >= 256) {
            sprX -= 512;
        }

        int tiledataAddr = ppu.objTiledataAddress;
        if (ppu.objNameSelect[sprite] != 0) {
            tiledataAddr += (1 + ppu.objNameSelect2) << 12;
        }

        int chrX = sprChar & 0x0F;
        int chrY = (sprChar >> 4) & 0x0F;

        int tileWidth = sprWidth / 8;
        int tileHeight = sprHeight / 8;

        for (int ty = 0; ty < tileHeight; ty++) {
            for (int tx = 0; tx < tileWidth; tx++) {
                int actualTx = hFlip ? (tileWidth - 1 - tx) : tx;
                int actualTy = vFlip ? (tileHeight - 1 - ty) : ty;

                int charIndex = ((chrY + actualTy) & 0x0F) * 16 + ((chrX + actualTx) & 0x0F);

                for (int py = 0; py < 8; py++) {
                    int fineY = vFlip ? (7 - py) : py;
                    int addr = (tiledataAddr + (charIndex << 4) + fineY) & 0x7FFF;
                    int dataLo = vram[addr];
                    int dataHi = vram[(addr + 8) & 0x7FFF];

                    for (int px = 0; px < 8; px++) {
                        int fineX = hFlip ? px : (7 - px);
                        int color =
                                ((dataLo >> fineX) & 1)
                                        | (((dataLo >> (fineX + 8)) & 1) << 1)
                                        | (((dataHi >> fineX) & 1) << 2)
                                        | (((dataHi >> (fineX + 8)) & 1) << 3);

                        if (color != 0) {
                            int finalX = sprX + tx * 8 + px;
                            int finalY = (sprY + ty * 8 + py) % 256;

                            if (finalX >= 0
                                    && finalX < SNESPPU.SCREEN_WIDTH
                                    && finalY >= 0
                                    && finalY < visibleHeight) {

                                int snesColor = cgram[(sprPalette + color) & 0xFF] & 0x7FFF;
                                int rgb = convertSNESColorOpaque(snesColor);

                                int outX = SNESPPU.USE_HIRES ? finalX * 2 : finalX;
                                int outY = SNESPPU.USE_HIRES ? finalY * 2 : finalY;

                                setPixelDoubledOpaque(pixels, width, height, outX, outY, rgb);
                            }
                        }
                    }
                }
            }
        }
    }

    // ==================== Transparent Rendering ====================
    private void renderBGScanlineTransparent(
            int[] pixels,
            int stride,
            int y,
            int bgIndex,
            int[] vram,
            int[] cgram,
            int tiledataAddr,
            int screenAddr,
            int screenSize,
            boolean largeTile,
            int hScroll,
            int vScroll,
            int bpp) {

        int hScreenBit = (screenSize & 1);
        int vScreenBit = (screenSize >> 1) & 1;
        int tileSize = largeTile ? 16 : 8;
        int hSize = 256 << hScreenBit << (largeTile ? 1 : 0);
        int vSize = 256 << vScreenBit << (largeTile ? 1 : 0);

        int py = (y + vScroll) % vSize;

        for (int x = 0; x < SNESPPU.SCREEN_WIDTH; x++) {
            int px = (x + hScroll) % hSize;

            int tileX = px / tileSize;
            int tileY = py / tileSize;
            int fineX = px % tileSize;
            int fineY = py % tileSize;

            int screenOffset = 0;
            int ntX = tileX % 32;
            int ntY = tileY % 32;

            if ((tileX / 32) % 2 == 1) {
                screenOffset += 0x400;
            }
            if ((tileY / 32) % 2 == 1) {
                screenOffset += (hScreenBit != 0) ? 0x800 : 0x400;
            }

            int ntAddr = (screenAddr + screenOffset + ntY * 32 + ntX) & 0x7FFF;
            int ntWord = vram[ntAddr];

            int tileNum = ntWord & 0x03FF;
            int palGroup = (ntWord >> 10) & 0x07;
            boolean hFlip = (ntWord & 0x4000) != 0;
            boolean vFlip = (ntWord & 0x8000) != 0;

            if (hFlip) {
                fineX = tileSize - 1 - fineX;
            }
            if (vFlip) {
                fineY = tileSize - 1 - fineY;
            }

            int actualTileNum = tileNum;
            if (tileSize == 16) {
                if (fineX >= 8) {
                    actualTileNum += 1;
                }
                if (fineY >= 8) {
                    actualTileNum += 16;
                }
                fineX %= 8;
                fineY %= 8;
            }

            int tileAddr = calcTileAddress(tiledataAddr, actualTileNum, fineY, bpp);
            int color = fetchTilePixel(vram, tileAddr, fineX, bpp);

            if (color != 0) {
                int palette = computePalette(bgIndex, bpp, palGroup, color);
                int snesColor = cgram[palette & 0xFF] & 0x7FFF;
                int rgb = convertSNESColorOpaque(snesColor);

                int outX = SNESPPU.USE_HIRES ? x * 2 : x;
                int outY = SNESPPU.USE_HIRES ? y * 2 : y;

                setPixelDoubledOpaque(pixels, stride, getImageHeight(), outX, outY, rgb);
            }
        }
    }

    private void renderBGScanlineHiResTransparent(
            int[] pixels,
            int stride,
            int y,
            int bgIndex,
            int[] vram,
            int[] cgram,
            int tiledataAddr,
            int screenAddr,
            int screenSize,
            boolean largeTile,
            int hScroll,
            int vScroll,
            int bpp) {

        int hScreenBit = (screenSize & 1);
        int vScreenBit = (screenSize >> 1) & 1;
        int tileHeight = largeTile ? 16 : 8;
        int tileWidth = 16;

        int hSize = 512 << hScreenBit;
        int vSize = 256 << vScreenBit << (largeTile ? 1 : 0);

        int py = (y + vScroll) % vSize;

        for (int hx = 0; hx < SNESPPU.SCREEN_WIDTH_HIRES; hx++) {
            int px = (hx + (hScroll * 2)) % hSize;

            int tileX = px / tileWidth;
            int tileY = py / tileHeight;
            int fineX = px % tileWidth;
            int fineY = py % tileHeight;

            int screenOffset = 0;
            int ntX = tileX % 32;
            int ntY = tileY % 32;

            if ((tileX / 32) % 2 == 1) {
                screenOffset += 0x400;
            }
            if ((tileY / 32) % 2 == 1) {
                screenOffset += (hScreenBit != 0) ? 0x800 : 0x400;
            }

            int ntAddr = (screenAddr + screenOffset + ntY * 32 + ntX) & 0x7FFF;
            int ntWord = vram[ntAddr];

            int tileNum = ntWord & 0x03FF;
            int palGroup = (ntWord >> 10) & 0x07;
            boolean hFlip = (ntWord & 0x4000) != 0;
            boolean vFlip = (ntWord & 0x8000) != 0;

            if (hFlip) {
                fineX = tileWidth - 1 - fineX;
            }
            if (vFlip) {
                fineY = tileHeight - 1 - fineY;
            }

            int actualTileNum = tileNum;

            if (fineX >= 8) {
                actualTileNum += 1;
                fineX -= 8;
            }

            if (tileHeight == 16 && fineY >= 8) {
                actualTileNum += 16;
                fineY -= 8;
            }

            int tileAddr = calcTileAddress(tiledataAddr, actualTileNum, fineY, bpp);
            int color = fetchTilePixel(vram, tileAddr, fineX, bpp);

            if (color != 0) {
                int palette = computePalette(bgIndex, bpp, palGroup, color);
                int snesColor = cgram[palette & 0xFF] & 0x7FFF;
                int rgb = convertSNESColorOpaque(snesColor);

                int outX = hx;
                int outY = SNESPPU.USE_HIRES ? y * 2 : y;

                if (outY < getImageHeight() && outX < stride) {
                    pixels[outY * stride + outX] = rgb;
                    if (SNESPPU.USE_HIRES && outY + 1 < getImageHeight()) {
                        pixels[(outY + 1) * stride + outX] = rgb;
                    }
                }
            }
        }
    }

    private void renderMode7BackgroundTransparent(int bgIndex, BufferedImage image) {
        int[] vram = ppu.getVRAM();
        int[] cgram = ppu.getCGRAM();
        int width = image.getWidth();
        int height = image.getHeight();

        int[] pixels = new int[width * height];
        // Initialize as transparent
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0x00000000;
        }

        for (int y = 0; y < Math.min(height, SNESPPU.SCREEN_HEIGHT_MAX); y++) {
            for (int x = 0; x < Math.min(width, SNESPPU.SCREEN_WIDTH); x++) {
                int m7x = x + ppu.hoffsetMode7;
                int m7y = y + ppu.voffsetMode7;

                m7x &= 1023;
                m7y &= 1023;

                int tileX = m7x / 8;
                int tileY = m7y / 8;
                int fineX = m7x % 8;
                int fineY = m7y % 8;

                int tilemapAddr = (tileY * 128 + tileX) & 0x7FFF;
                int tileNum = vram[tilemapAddr] & 0xFF;

                int tileDataAddr = ((tileNum * 64) + (fineY * 8) + fineX) & 0x7FFF;
                int colorIndex = (vram[tileDataAddr] >> 8) & 0xFF;

                if (bgIndex == 1) {
                    colorIndex &= 0x7F;
                }

                if (colorIndex != 0) {
                    int snesColor = cgram[colorIndex] & 0x7FFF;
                    int rgb = convertSNESColorOpaque(snesColor);

                    int outX = SNESPPU.USE_HIRES ? x * 2 : x;
                    int outY = SNESPPU.USE_HIRES ? y * 2 : y;

                    setPixelDoubledOpaque(pixels, width, height, outX, outY, rgb);
                }
            }
        }

        image.setRGB(0, 0, width, height, pixels, 0, width);
    }

    private void setPixelDoubledOpaque(
            int[] pixels, int stride, int height, int x, int y, int rgb) {
        if (y < height && x < stride) {
            pixels[y * stride + x] = rgb;
            if (SNESPPU.USE_HIRES) {
                if (x + 1 < stride) {
                    pixels[y * stride + x + 1] = rgb;
                }
                if (y + 1 < height) {
                    pixels[(y + 1) * stride + x] = rgb;
                    if (x + 1 < stride) {
                        pixels[(y + 1) * stride + x + 1] = rgb;
                    }
                }
            }
        }
    }

    private int convertSNESColorOpaque(int snesColor) {
        int r = (snesColor & 0x1F);
        int g = ((snesColor >> 5) & 0x1F);
        int b = ((snesColor >> 10) & 0x1F);
        int r8 = (r << 3) | (r >> 2);
        int g8 = (g << 3) | (g >> 2);
        int b8 = (b << 3) | (b >> 2);
        return 0xFF000000 | (r8 << 16) | (g8 << 8) | b8; // Full alpha
    }

    // ==================== Display Rendering (with checker) ====================
    private void renderBackgroundLayer(int bgIndex, BufferedImage image) {
        if (ppu == null) {
            return;
        }

        int bgMode = ppu.getBGMode();
        int bpp = getBppForBackground(bgMode, bgIndex);

        int width = image.getWidth();
        int height = image.getHeight();
        int[] pixels = new int[width * height];

        // Fill with checker pattern
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                pixels[y * width + x] = getCheckerPixel(x, y);
            }
        }

        if (bpp == 0) {
            image.setRGB(0, 0, width, height, pixels, 0, width);
            Graphics2D g = image.createGraphics();
            g.setColor(Color.DARK_GRAY);
            g.setFont(new Font("SansSerif", Font.BOLD, 14));
            g.drawString("BG" + (bgIndex + 1) + " not used in Mode " + bgMode, 20, 30);
            g.dispose();
            return;
        }

        if (bgMode == 7) {
            renderMode7Background(bgIndex, image, pixels);
            return;
        }

        int[] vram = ppu.getVRAM();
        int[] cgram = ppu.getCGRAM();

        int tiledataAddr = ppu.bgTiledataAddress[bgIndex];
        int screenAddr = ppu.bgScreenAddress[bgIndex];
        int screenSize = ppu.bgScreenSize[bgIndex];
        boolean largeTile = ppu.bgTileSize[bgIndex];

        boolean isHiRes = (bgMode == 5 || bgMode == 6);
        int outputHeight = SNESPPU.SCREEN_HEIGHT_MAX;

        int hScroll = ppu.bgHOffset[bgIndex];
        int vScroll = ppu.bgVOffset[bgIndex];

        for (int y = 0; y < outputHeight; y++) {
            int rasterLine = Math.min(y + 1, ppu.bgHOffsetPerLine[bgIndex].length - 1);
            int lineHScroll = ppu.bgHOffsetPerLine[bgIndex][rasterLine];
            int lineVScroll = ppu.bgVOffsetPerLine[bgIndex][rasterLine];
            if (isHiRes) {
                renderBGScanlineHiRes(
                        pixels,
                        width,
                        y,
                        bgIndex,
                        vram,
                        cgram,
                        tiledataAddr,
                        screenAddr,
                        screenSize,
                        largeTile,
                        lineHScroll,
                        lineVScroll,
                        bpp);
            } else {
                renderBGScanline(
                        pixels,
                        width,
                        y,
                        bgIndex,
                        vram,
                        cgram,
                        tiledataAddr,
                        screenAddr,
                        screenSize,
                        largeTile,
                        lineHScroll,
                        lineVScroll,
                        bpp);
            }
        }

        image.setRGB(0, 0, width, height, pixels, 0, width);

        Graphics2D g = image.createGraphics();
        drawInfoText(
                g,
                String.format(
                        "Mode %d BG%d %dbpp %s H:%d V:%d",
                        bgMode, bgIndex + 1, bpp, isHiRes ? "HiRes" : "", hScroll, vScroll),
                height);
        g.dispose();
    }

    private void drawInfoText(Graphics2D g, String text, int height) {
        g.setFont(new Font("SansSerif", Font.PLAIN, 10));
        g.setColor(Color.BLACK);
        g.drawString(text, 3, height - 4);
        g.setColor(Color.WHITE);
        g.drawString(text, 2, height - 5);
    }

    private void renderBGScanline(
            int[] pixels,
            int stride,
            int y,
            int bgIndex,
            int[] vram,
            int[] cgram,
            int tiledataAddr,
            int screenAddr,
            int screenSize,
            boolean largeTile,
            int hScroll,
            int vScroll,
            int bpp) {

        int hScreenBit = (screenSize & 1);
        int vScreenBit = (screenSize >> 1) & 1;
        int tileSize = largeTile ? 16 : 8;
        int hSize = 256 << hScreenBit << (largeTile ? 1 : 0);
        int vSize = 256 << vScreenBit << (largeTile ? 1 : 0);

        int py = (y + vScroll) % vSize;

        for (int x = 0; x < SNESPPU.SCREEN_WIDTH; x++) {
            int px = (x + hScroll) % hSize;

            int tileX = px / tileSize;
            int tileY = py / tileSize;
            int fineX = px % tileSize;
            int fineY = py % tileSize;

            int screenOffset = 0;
            int ntX = tileX % 32;
            int ntY = tileY % 32;

            if ((tileX / 32) % 2 == 1) {
                screenOffset += 0x400;
            }
            if ((tileY / 32) % 2 == 1) {
                screenOffset += (hScreenBit != 0) ? 0x800 : 0x400;
            }

            int ntAddr = (screenAddr + screenOffset + ntY * 32 + ntX) & 0x7FFF;
            int ntWord = vram[ntAddr];

            int tileNum = ntWord & 0x03FF;
            int palGroup = (ntWord >> 10) & 0x07;
            boolean hFlip = (ntWord & 0x4000) != 0;
            boolean vFlip = (ntWord & 0x8000) != 0;

            if (hFlip) {
                fineX = tileSize - 1 - fineX;
            }
            if (vFlip) {
                fineY = tileSize - 1 - fineY;
            }

            int actualTileNum = tileNum;
            if (tileSize == 16) {
                if (fineX >= 8) {
                    actualTileNum += 1;
                }
                if (fineY >= 8) {
                    actualTileNum += 16;
                }
                fineX %= 8;
                fineY %= 8;
            }

            int tileAddr = calcTileAddress(tiledataAddr, actualTileNum, fineY, bpp);
            int color = fetchTilePixel(vram, tileAddr, fineX, bpp);

            if (color != 0) {
                int palette = computePalette(bgIndex, bpp, palGroup, color);
                int snesColor = cgram[palette & 0xFF] & 0x7FFF;
                int rgb = convertSNESColor(snesColor);

                int outX = SNESPPU.USE_HIRES ? x * 2 : x;
                int outY = SNESPPU.USE_HIRES ? y * 2 : y;

                setPixelDoubled(pixels, stride, outX, outY, rgb);
            }
        }
    }

    private void renderBGScanlineHiRes(
            int[] pixels,
            int stride,
            int y,
            int bgIndex,
            int[] vram,
            int[] cgram,
            int tiledataAddr,
            int screenAddr,
            int screenSize,
            boolean largeTile,
            int hScroll,
            int vScroll,
            int bpp) {

        int hScreenBit = (screenSize & 1);
        int vScreenBit = (screenSize >> 1) & 1;
        int tileHeight = largeTile ? 16 : 8;
        int tileWidth = 16;

        int hSize = 512 << hScreenBit;
        int vSize = 256 << vScreenBit << (largeTile ? 1 : 0);

        int py = (y + vScroll) % vSize;

        for (int hx = 0; hx < SNESPPU.SCREEN_WIDTH_HIRES; hx++) {
            int px = (hx + (hScroll * 2)) % hSize;

            int tileX = px / tileWidth;
            int tileY = py / tileHeight;
            int fineX = px % tileWidth;
            int fineY = py % tileHeight;

            int screenOffset = 0;
            int ntX = tileX % 32;
            int ntY = tileY % 32;

            if ((tileX / 32) % 2 == 1) {
                screenOffset += 0x400;
            }
            if ((tileY / 32) % 2 == 1) {
                screenOffset += (hScreenBit != 0) ? 0x800 : 0x400;
            }

            int ntAddr = (screenAddr + screenOffset + ntY * 32 + ntX) & 0x7FFF;
            int ntWord = vram[ntAddr];

            int tileNum = ntWord & 0x03FF;
            int palGroup = (ntWord >> 10) & 0x07;
            boolean hFlip = (ntWord & 0x4000) != 0;
            boolean vFlip = (ntWord & 0x8000) != 0;

            if (hFlip) {
                fineX = tileWidth - 1 - fineX;
            }
            if (vFlip) {
                fineY = tileHeight - 1 - fineY;
            }

            int actualTileNum = tileNum;

            if (fineX >= 8) {
                actualTileNum += 1;
                fineX -= 8;
            }

            if (tileHeight == 16 && fineY >= 8) {
                actualTileNum += 16;
                fineY -= 8;
            }

            int tileAddr = calcTileAddress(tiledataAddr, actualTileNum, fineY, bpp);
            int color = fetchTilePixel(vram, tileAddr, fineX, bpp);

            if (color != 0) {
                int palette = computePalette(bgIndex, bpp, palGroup, color);
                int snesColor = cgram[palette & 0xFF] & 0x7FFF;
                int rgb = convertSNESColor(snesColor);

                int outX = hx;
                int outY = SNESPPU.USE_HIRES ? y * 2 : y;

                if (outY < getImageHeight() && outX < stride) {
                    pixels[outY * stride + outX] = rgb;
                    if (SNESPPU.USE_HIRES && outY + 1 < getImageHeight()) {
                        pixels[(outY + 1) * stride + outX] = rgb;
                    }
                }
            }
        }
    }

    private void renderMode7Background(int bgIndex, BufferedImage image, int[] pixels) {
        int[] vram = ppu.getVRAM();
        int[] cgram = ppu.getCGRAM();
        int width = image.getWidth();
        int height = image.getHeight();

        for (int y = 0; y < Math.min(height, SNESPPU.SCREEN_HEIGHT_MAX); y++) {
            for (int x = 0; x < Math.min(width, SNESPPU.SCREEN_WIDTH); x++) {
                int m7x = x + ppu.hoffsetMode7;
                int m7y = y + ppu.voffsetMode7;

                m7x &= 1023;
                m7y &= 1023;

                int tileX = m7x / 8;
                int tileY = m7y / 8;
                int fineX = m7x % 8;
                int fineY = m7y % 8;

                int tilemapAddr = (tileY * 128 + tileX) & 0x7FFF;
                int tileNum = vram[tilemapAddr] & 0xFF;

                int tileDataAddr = ((tileNum * 64) + (fineY * 8) + fineX) & 0x7FFF;
                int colorIndex = (vram[tileDataAddr] >> 8) & 0xFF;

                if (bgIndex == 1) {
                    colorIndex &= 0x7F;
                }

                if (colorIndex != 0) {
                    int snesColor = cgram[colorIndex] & 0x7FFF;
                    int rgb = convertSNESColor(snesColor);

                    int outX = SNESPPU.USE_HIRES ? x * 2 : x;
                    int outY = SNESPPU.USE_HIRES ? y * 2 : y;

                    setPixelDoubled(pixels, width, outX, outY, rgb);
                }
            }
        }

        image.setRGB(0, 0, width, height, pixels, 0, width);

        Graphics2D g = image.createGraphics();
        drawInfoText(
                g,
                String.format(
                        "Mode 7 BG%d H:%d V:%d", bgIndex + 1, ppu.hoffsetMode7, ppu.voffsetMode7),
                height);
        g.dispose();
    }

    private void setPixelDoubled(int[] pixels, int stride, int x, int y, int rgb) {
        int height = getImageHeight();
        if (y < height && x < stride) {
            pixels[y * stride + x] = rgb;
            if (SNESPPU.USE_HIRES) {
                if (x + 1 < stride) {
                    pixels[y * stride + x + 1] = rgb;
                }
                if (y + 1 < height) {
                    pixels[(y + 1) * stride + x] = rgb;
                    if (x + 1 < stride) {
                        pixels[(y + 1) * stride + x + 1] = rgb;
                    }
                }
            }
        }
    }

    private void renderSpriteLayer(BufferedImage image) {
        if (ppu == null) {
            return;
        }

        int width = image.getWidth();
        int height = image.getHeight();
        int[] pixels = new int[width * height];

        // Fill with checker pattern
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                pixels[y * width + x] = getCheckerPixel(x, y);
            }
        }

        int[] vram = ppu.getVRAM();
        int[] cgram = ppu.getCGRAM();

        int visibleHeight = SNESPPU.SCREEN_HEIGHT_MAX;

        for (int sprite = 127; sprite >= 0; sprite--) {
            renderSpriteToPixelsDisplay(pixels, width, height, sprite, vram, cgram, visibleHeight);
        }

        image.setRGB(0, 0, width, height, pixels, 0, width);

        Graphics2D g = image.createGraphics();
        int objSize = ppu.objBaseSize;
        String captureInfo = "";
        if (autoCapture) {
            captureInfo = captureCombined ? " | Capturing combined..." : " | Capturing...";
        }
        drawInfoText(
                g,
                String.format(
                        "OBJ Size: %dx%d / %dx%d%s",
                        SNESPPU.OBJ_WIDTH[objSize][0],
                        SNESPPU.OBJ_HEIGHT[objSize][0],
                        SNESPPU.OBJ_WIDTH[objSize][1],
                        SNESPPU.OBJ_HEIGHT[objSize][1],
                        captureInfo),
                height);
        g.dispose();
    }

    private void renderSpriteToPixelsDisplay(
            int[] pixels,
            int width,
            int height,
            int sprite,
            int[] vram,
            int[] cgram,
            int visibleHeight) {
        int sprX = ppu.objX[sprite];
        int sprY = ppu.objY[sprite];
        int sprChar = ppu.objChar[sprite];
        int sprPalette = 128 + (ppu.objPalette[sprite] << 4);
        boolean hFlip = ppu.objHFlip[sprite];
        boolean vFlip = ppu.objVFlip[sprite];

        int sprWidth = ppu.getObjWidth(sprite);
        int sprHeight = ppu.getObjHeight(sprite);

        if (sprX >= 256) {
            sprX -= 512;
        }

        int tiledataAddr = ppu.objTiledataAddress;
        if (ppu.objNameSelect[sprite] != 0) {
            tiledataAddr += (1 + ppu.objNameSelect2) << 12;
        }

        int chrX = sprChar & 0x0F;
        int chrY = (sprChar >> 4) & 0x0F;

        int tileWidth = sprWidth / 8;
        int tileHeight = sprHeight / 8;

        for (int ty = 0; ty < tileHeight; ty++) {
            for (int tx = 0; tx < tileWidth; tx++) {
                int actualTx = hFlip ? (tileWidth - 1 - tx) : tx;
                int actualTy = vFlip ? (tileHeight - 1 - ty) : ty;

                int charIndex = ((chrY + actualTy) & 0x0F) * 16 + ((chrX + actualTx) & 0x0F);

                for (int py = 0; py < 8; py++) {
                    int fineY = vFlip ? (7 - py) : py;
                    int addr = (tiledataAddr + (charIndex << 4) + fineY) & 0x7FFF;
                    int dataLo = vram[addr];
                    int dataHi = vram[(addr + 8) & 0x7FFF];

                    for (int px = 0; px < 8; px++) {
                        int fineX = hFlip ? px : (7 - px);
                        int color =
                                ((dataLo >> fineX) & 1)
                                        | (((dataLo >> (fineX + 8)) & 1) << 1)
                                        | (((dataHi >> fineX) & 1) << 2)
                                        | (((dataHi >> (fineX + 8)) & 1) << 3);

                        if (color != 0) {
                            int finalX = sprX + tx * 8 + px;
                            int finalY = (sprY + ty * 8 + py) % 256;

                            if (finalX >= 0
                                    && finalX < SNESPPU.SCREEN_WIDTH
                                    && finalY >= 0
                                    && finalY < visibleHeight) {

                                int snesColor = cgram[(sprPalette + color) & 0xFF] & 0x7FFF;
                                int rgb = convertSNESColor(snesColor);

                                int outX = SNESPPU.USE_HIRES ? finalX * 2 : finalX;
                                int outY = SNESPPU.USE_HIRES ? finalY * 2 : finalY;

                                setPixelDoubled(pixels, width, outX, outY, rgb);
                            }
                        }
                    }
                }
            }
        }
    }

    // ==================== Helper Methods ====================
    private int getBppForBackground(int bgMode, int bgIndex) {
        switch (bgMode) {
            case 0:
                return 2;
            case 1:
                return (bgIndex == 2) ? 2 : (bgIndex < 2 ? 4 : 0);
            case 2:
                return (bgIndex < 2) ? 4 : 0;
            case 3:
                return (bgIndex == 0) ? 8 : (bgIndex == 1 ? 4 : 0);
            case 4:
                return (bgIndex == 0) ? 8 : (bgIndex == 1 ? 2 : 0);
            case 5:
                return (bgIndex == 0) ? 4 : (bgIndex == 1 ? 2 : 0);
            case 6:
                return (bgIndex == 0) ? 4 : 0;
            case 7:
                return (bgIndex == 0) ? 8 : (ppu != null && ppu.extBG && bgIndex == 1 ? 8 : 0);
            default:
                return 0;
        }
    }

    private int calcTileAddress(int tiledataAddr, int tileNum, int fineY, int bpp) {
        int tileAddrShift;
        switch (bpp) {
            case 2:
                tileAddrShift = 3;
                break;
            case 4:
                tileAddrShift = 4;
                break;
            default:
                tileAddrShift = 5;
                break;
        }
        int characterMask = 0x7FFF >> tileAddrShift;
        int characterIndex = tiledataAddr >> tileAddrShift;
        int origin = (tileNum + characterIndex) & characterMask;
        return (origin << tileAddrShift) + fineY;
    }

    private int fetchTilePixel(int[] vram, int tileAddress, int fineX, int bpp) {
        int color = 0;
        int bitShift = 7 - fineX;
        int word0 = vram[tileAddress & 0x7FFF];
        color |= ((word0 >> bitShift) & 1);
        color |= ((word0 >> (bitShift + 8)) & 1) << 1;

        if (bpp >= 4) {
            int word1 = vram[(tileAddress + 8) & 0x7FFF];
            color |= ((word1 >> bitShift) & 1) << 2;
            color |= ((word1 >> (bitShift + 8)) & 1) << 3;
        }
        if (bpp >= 8) {
            int word2 = vram[(tileAddress + 16) & 0x7FFF];
            color |= ((word2 >> bitShift) & 1) << 4;
            color |= ((word2 >> (bitShift + 8)) & 1) << 5;
            int word3 = vram[(tileAddress + 24) & 0x7FFF];
            color |= ((word3 >> bitShift) & 1) << 6;
            color |= ((word3 >> (bitShift + 8)) & 1) << 7;
        }
        return color;
    }

    private int computePalette(int bg, int bpp, int palGroup, int colorIndex) {
        if (ppu == null) {
            return colorIndex;
        }
        int bgMode = ppu.getBGMode();
        switch (bpp) {
            case 2:
                int paletteBase = (bgMode == 0) ? (bg * 32) : 0;
                return paletteBase + palGroup * 4 + colorIndex;
            case 4:
                paletteBase = (bgMode == 0) ? (bg * 32) : 0;
                return paletteBase + palGroup * 16 + colorIndex;
            case 8:
                return colorIndex;
            default:
                return colorIndex;
        }
    }

    private int convertSNESColor(int snesColor) {
        int r = (snesColor & 0x1F);
        int g = ((snesColor >> 5) & 0x1F);
        int b = ((snesColor >> 10) & 0x1F);
        int r8 = (r << 3) | (r >> 2);
        int g8 = (g << 3) | (g >> 2);
        int b8 = (b << 3) | (b >> 2);
        return 0xFF000000 | (r8 << 16) | (g8 << 8) | b8;
    }

    public void setPPU(SNESPPU ppu) {
        this.ppu = ppu;
    }

    @Override
    public void dispose() {
        if (updateTimer != null) {
            updateTimer.stop();
        }
        super.dispose();
    }

    private void jCheckBox1ActionPerformed(java.awt.event.ActionEvent evt) {
        if (ppu != null) {
            ppu.enableBackground(0, jCheckBox1.isSelected());
        }
    }

    private void jCheckBox2ActionPerformed(java.awt.event.ActionEvent evt) {
        if (ppu != null) {
            ppu.enableBackground(1, jCheckBox2.isSelected());
        }
    }

    private void jCheckBox4ActionPerformed(java.awt.event.ActionEvent evt) {
        if (ppu != null) {
            ppu.enableBackground(2, jCheckBox4.isSelected());
        }
    }

    private void jCheckBox3ActionPerformed(java.awt.event.ActionEvent evt) {
        if (ppu != null) {
            ppu.enableBackground(3, jCheckBox3.isSelected());
        }
    }

    private void jCheckBox5ActionPerformed(java.awt.event.ActionEvent evt) {
        if (ppu != null) {
            ppu.enableSprites(jCheckBox5.isSelected());
        }
    }
}
