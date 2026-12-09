package jemu.system.c64;

import javax.swing.*;
import javax.swing.table.*;
import java.awt.*;
import java.awt.image.BufferedImage;

/**
 * Renders C64 characters from CHARGEN.ROM as images.
 * 
 * CHARGEN.ROM Layout:
 * - 4096 bytes total
 * - First 2048 bytes: uppercase/graphics charset
 * - Second 2048 bytes: lowercase/uppercase charset
 * - Each character is 8 bytes (8x8 pixels)
 * - 256 characters per charset
 */
public class C64CharRenderer {
    
    // Character dimensions
    public static final int CHAR_WIDTH = 8;
    public static final int CHAR_HEIGHT = 8;
    
    // C64 color palette (VIC-II colors)
    public static final Color[] C64_COLORS = {
        new Color(0x00, 0x00, 0x00),  // 0: Black
        new Color(0xFF, 0xFF, 0xFF),  // 1: White
        new Color(0x68, 0x37, 0x2B),  // 2: Red
        new Color(0x70, 0xA4, 0xB2),  // 3: Cyan
        new Color(0x6F, 0x3D, 0x86),  // 4: Purple
        new Color(0x58, 0x8D, 0x43),  // 5: Green
        new Color(0x35, 0x28, 0x79),  // 6: Blue
        new Color(0xB8, 0xC7, 0x6F),  // 7: Yellow
        new Color(0x6F, 0x4F, 0x25),  // 8: Orange
        new Color(0x43, 0x39, 0x00),  // 9: Brown
        new Color(0x9A, 0x67, 0x59),  // 10: Light Red
        new Color(0x44, 0x44, 0x44),  // 11: Dark Gray
        new Color(0x6C, 0x6C, 0x6C),  // 12: Medium Gray
        new Color(0x9A, 0xD2, 0x84),  // 13: Light Green
        new Color(0x6C, 0x5E, 0xB5),  // 14: Light Blue
        new Color(0x95, 0x95, 0x95)   // 15: Light Gray
    };
    
    // Default C64 screen colors
    public static final Color DEFAULT_FG = C64_COLORS[14];  // Light Blue
    public static final Color DEFAULT_BG = C64_COLORS[6];   // Blue
    public static final Color DEFAULT_BORDER = C64_COLORS[14];
    
    // Charset data from ROM
    private byte[] charsetData;
    private boolean useUppercase = true;  // true = uppercase/graphics, false = lowercase
    
    // Pre-rendered character cache
    private BufferedImage[][] charCache;  // [charset][character]
    private Color currentFg = DEFAULT_FG;
    private Color currentBg = DEFAULT_BG;
    
    // Scale factor for rendering
    private int scale = 1;
    
    /**
     * Creates renderer from CHARGEN.ROM data.
     */
    public C64CharRenderer(byte[] chargenRom) {
        if (chargenRom == null || chargenRom.length < 4096) {
            // Create default charset if ROM not available
            this.charsetData = createDefaultCharset();
        } else {
            this.charsetData = chargenRom;
        }
        rebuildCache();
    }
    
    /**
     * Creates renderer from C64 instance.
     */
    public C64CharRenderer(C64 c64) {
        this(c64 != null ? c64.getChargenRom() : null);
    }
    
    // ==================== Configuration ====================
    
    public void setScale(int scale) {
        if (scale < 1) scale = 1;
        if (scale > 4) scale = 4;
        if (this.scale != scale) {
            this.scale = scale;
            rebuildCache();
        }
    }
    
    public int getScale() {
        return scale;
    }
    
    public void setColors(Color foreground, Color background) {
        if (!foreground.equals(currentFg) || !background.equals(currentBg)) {
            this.currentFg = foreground;
            this.currentBg = background;
            rebuildCache();
        }
    }
    
    public void setUppercaseMode(boolean uppercase) {
        this.useUppercase = uppercase;
    }
    
    public int getCharWidth() {
        return CHAR_WIDTH * scale;
    }
    
    public int getCharHeight() {
        return CHAR_HEIGHT * scale;
    }
    
    // ==================== Character Rendering ====================
    
    /**
     * Rebuilds the character image cache.
     */
    private void rebuildCache() {
        charCache = new BufferedImage[2][256];
        
        for (int charset = 0; charset < 2; charset++) {
            int baseOffset = charset * 2048;
            
            for (int ch = 0; ch < 256; ch++) {
                charCache[charset][ch] = renderChar(baseOffset + ch * 8);
            }
        }
    }
    
    /**
     * Renders a single character from ROM data.
     */
    private BufferedImage renderChar(int offset) {
        int w = CHAR_WIDTH * scale;
        int h = CHAR_HEIGHT * scale;
        
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        
        int fgRgb = currentFg.getRGB();
        int bgRgb = currentBg.getRGB();
        
        for (int row = 0; row < 8; row++) {
            int rowData = charsetData[offset + row] & 0xFF;
            
            for (int col = 0; col < 8; col++) {
                boolean pixel = (rowData & (0x80 >> col)) != 0;
                int rgb = pixel ? fgRgb : bgRgb;
                
                // Fill scaled pixel
                for (int sy = 0; sy < scale; sy++) {
                    for (int sx = 0; sx < scale; sx++) {
                        img.setRGB(col * scale + sx, row * scale + sy, rgb);
                    }
                }
            }
        }
        
        return img;
    }
    
    /**
     * Gets the pre-rendered image for a character.
     */
    public BufferedImage getCharImage(int screenCode) {
        int charset = useUppercase ? 0 : 1;
        return charCache[charset][screenCode & 0xFF];
    }
    
    /**
     * Gets character image with reverse video.
     */
    public BufferedImage getCharImageReversed(int screenCode) {
        // For reversed, we'd need to swap fg/bg - for now, XOR the screencode
        int charset = useUppercase ? 0 : 1;
        return charCache[charset][(screenCode ^ 0x80) & 0xFF];
    }
    
    // ==================== String Rendering ====================
    
    /**
     * Renders a PETSCII string to an image.
     * 
     * @param petsciiBytes Raw PETSCII bytes
     * @return Rendered image
     */
    public BufferedImage renderString(byte[] petsciiBytes) {
        if (petsciiBytes == null || petsciiBytes.length == 0) {
            return new BufferedImage(1, getCharHeight(), BufferedImage.TYPE_INT_RGB);
        }
        
        int w = petsciiBytes.length * getCharWidth();
        int h = getCharHeight();
        
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(currentBg);
        g.fillRect(0, 0, w, h);
        
        for (int i = 0; i < petsciiBytes.length; i++) {
            int screenCode = petsciiToScreenCode(petsciiBytes[i] & 0xFF);
            BufferedImage charImg = getCharImage(screenCode);
            g.drawImage(charImg, i * getCharWidth(), 0, null);
        }
        
        g.dispose();
        return img;
    }
    
    /**
     * Renders a screen code string to an image.
     * 
     * @param screenCodes Screen codes (not PETSCII!)
     * @param reversed Array indicating which chars are reversed (optional)
     * @return Rendered image
     */
    public BufferedImage renderScreenCodes(byte[] screenCodes, boolean[] reversed) {
        if (screenCodes == null || screenCodes.length == 0) {
            return new BufferedImage(1, getCharHeight(), BufferedImage.TYPE_INT_RGB);
        }
        
        int w = screenCodes.length * getCharWidth();
        int h = getCharHeight();
        
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(currentBg);
        g.fillRect(0, 0, w, h);
        
        for (int i = 0; i < screenCodes.length; i++) {
            int code = screenCodes[i] & 0xFF;
            boolean rev = (reversed != null && i < reversed.length) ? reversed[i] : false;
            
            BufferedImage charImg = rev ? getCharImageReversed(code) : getCharImage(code);
            g.drawImage(charImg, i * getCharWidth(), 0, null);
        }
        
        g.dispose();
        return img;
    }
    
    // ==================== Directory Rendering ====================
    
    /**
     * Renders a complete C64 directory listing.
     * 
     * @param disk The D64 disk image
     * @return Image of the complete directory
     */
    public BufferedImage renderDirectory(D64DiscImage disk) {
        if (disk == null || !disk.isLoaded()) {
            return renderEmptyScreen("NO DISK");
        }
        
        java.util.List<byte[]> lines = new java.util.ArrayList<>();
        
        // Header line: 0 "DISK NAME" ID
        byte[] header = new byte[28];
        java.util.Arrays.fill(header, (byte) 0x20);  // Fill with spaces
        
        header[0] = 0x30;  // '0'
        header[1] = 0x20;  // Space
        header[2] = 0x12;  // Reverse on (quote mark in directory)
        header[3] = 0x22;  // Quote
        
        // Disk name (PETSCII from disk)
        byte[] diskName = disk.getDiskNameRaw();
        for (int i = 0; i < 16 && i < diskName.length; i++) {
            header[4 + i] = diskName[i];
        }
        
        header[20] = 0x22;  // Quote
        header[21] = 0x20;  // Space
        
        // Disk ID
        byte[] diskId = disk.getDiskIDRaw();
        for (int i = 0; i < diskId.length && i < 5; i++) {
            header[22 + i] = diskId[i];
        }
        
        lines.add(header);
        
        // File entries
        D64DiscImage.DirEntry[] entries = disk.getDirectory();
        for (D64DiscImage.DirEntry entry : entries) {
            if (entry.fileType == D64DiscImage.FILE_DEL) continue;
            
            byte[] line = new byte[28];
            java.util.Arrays.fill(line, (byte) 0x20);
            
            // Block count (right-aligned in 5 chars)
            String blocks = String.valueOf(entry.sizeInBlocks);
            int pos = 0;
            for (int i = 0; i < 5 - blocks.length(); i++) {
                line[pos++] = 0x20;
            }
            for (char c : blocks.toCharArray()) {
                line[pos++] = (byte) c;
            }
            
            // Quote and filename
            line[5] = 0x22;  // Quote
            byte[] filename = entry.filenameRaw;
            for (int i = 0; i < 16; i++) {
                if (i < filename.length && filename[i] != (byte) 0xA0) {
                    line[6 + i] = filename[i];
                } else {
                    // Padding with shifted space after name
                    line[6 + i] = (i < filename.length) ? filename[i] : 0x20;
                }
            }
            line[22] = 0x22;  // Closing quote
            
            // File type
            String type = entry.getTypeString();
            if (!entry.closed) type = "*" + type.substring(1);
            if (entry.locked) type = type + "<";
            
            for (int i = 0; i < type.length() && i < 4; i++) {
                line[23 + i] = (byte) type.charAt(i);
            }
            
            lines.add(line);
        }
        
        // Blocks free line
        byte[] freeLine = new byte[28];
        java.util.Arrays.fill(freeLine, (byte) 0x20);
        
        String freeStr = disk.getBlocksFree() + " BLOCKS FREE.";
        for (int i = 0; i < freeStr.length(); i++) {
            freeLine[i] = (byte) freeStr.charAt(i);
        }
        lines.add(freeLine);
        
        // Render all lines
        int width = 28 * getCharWidth() + 16;  // Add border
        int height = lines.size() * getCharHeight() + 16;
        
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        
        // Fill with border color
        g.setColor(DEFAULT_BORDER);
        g.fillRect(0, 0, width, height);
        
        // Fill screen area with background
        g.setColor(currentBg);
        g.fillRect(8, 8, width - 16, height - 16);
        
        // Draw each line
        int y = 8;
        for (byte[] line : lines) {
            BufferedImage lineImg = renderPetsciiLine(line);
            g.drawImage(lineImg, 8, y, null);
            y += getCharHeight();
        }
        
        g.dispose();
        return img;
    }
    
    /**
     * Renders a single line of PETSCII text.
     */
    private BufferedImage renderPetsciiLine(byte[] petscii) {
        int w = petscii.length * getCharWidth();
        int h = getCharHeight();
        
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(currentBg);
        g.fillRect(0, 0, w, h);
        
        boolean reversed = false;
        
        for (int i = 0; i < petscii.length; i++) {
            int pet = petscii[i] & 0xFF;
            
            // Check for reverse on/off
            if (pet == 0x12) {  // Reverse On
                reversed = true;
                continue;
            } else if (pet == 0x92) {  // Reverse Off
                reversed = false;
                continue;
            }
            
            int screenCode = petsciiToScreenCode(pet);
            BufferedImage charImg;
            
            if (reversed) {
                charImg = getCharImageReversed(screenCode);
            } else {
                charImg = getCharImage(screenCode);
            }
            
            g.drawImage(charImg, i * getCharWidth(), 0, null);
        }
        
        g.dispose();
        return img;
    }
    
    /**
     * Renders an empty screen with a message.
     */
    private BufferedImage renderEmptyScreen(String message) {
        int width = 320;
        int height = 200;
        
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(currentBg);
        g.fillRect(0, 0, width, height);
        
        // Center the message
        byte[] msgBytes = message.getBytes();
        BufferedImage msgImg = renderString(msgBytes);
        
        int x = (width - msgImg.getWidth()) / 2;
        int y = (height - msgImg.getHeight()) / 2;
        g.drawImage(msgImg, x, y, null);
        
        g.dispose();
        return img;
    }
    
    // ==================== PETSCII Conversion ====================
    
    /**
     * Converts PETSCII code to screen code.
     */
    public static int petsciiToScreenCode(int petscii) {
        petscii &= 0xFF;
        
        // Standard conversion table
        if (petscii < 0x20) {
            return petscii + 0x80;  // Control chars -> reversed
        } else if (petscii < 0x40) {
            return petscii;  // Punctuation, numbers
        } else if (petscii < 0x60) {
            return petscii - 0x40;  // Uppercase A-Z -> 0x01-0x1A
        } else if (petscii < 0x80) {
            return petscii - 0x20;  // Graphics -> 0x40-0x5F
        } else if (petscii < 0xA0) {
            return petscii + 0x40;  // C= graphics -> 0xC0-0xDF
        } else if (petscii < 0xC0) {
            return petscii - 0x40;  // Shifted punctuation
        } else if (petscii < 0xE0) {
            return petscii - 0x80;  // Graphics
        } else {
            return petscii - 0x80;  // Uppercase -> shifted
        }
    }
    
    /**
     * Converts screen code to PETSCII.
     */
    public static int screenCodeToPetscii(int screenCode) {
        screenCode &= 0xFF;
        
        if (screenCode < 0x20) {
            return screenCode + 0x40;  // Letters A-Z
        } else if (screenCode < 0x40) {
            return screenCode;  // Punctuation, numbers
        } else if (screenCode < 0x60) {
            return screenCode + 0x20;  // Graphics
        } else if (screenCode < 0x80) {
            return screenCode + 0x40;  // More graphics
        } else {
            return screenCode;  // Reversed characters
        }
    }
    
    // ==================== Default Charset ====================
    
    /**
     * Creates a basic default charset if ROM is not available.
     * Only includes basic alphanumerics.
     */
    private byte[] createDefaultCharset() {
        byte[] charset = new byte[4096];
        
        // Simple 5x7 font data for basic characters
        // Format: each character is 8 bytes (rows), MSB first
        
        // Space (0x20 -> screen code 0x20)
        // Already zeros
        
        // Numbers 0-9 (PETSCII 0x30-0x39 -> screen code 0x30-0x39)
        byte[][] digits = {
            {0x3C, 0x66, 0x6E, 0x76, 0x66, 0x66, 0x3C, 0x00},  // 0
            {0x18, 0x38, 0x18, 0x18, 0x18, 0x18, 0x7E, 0x00},  // 1
            {0x3C, 0x66, 0x06, 0x1C, 0x30, 0x66, 0x7E, 0x00},  // 2
            {0x3C, 0x66, 0x06, 0x1C, 0x06, 0x66, 0x3C, 0x00},  // 3
            {0x0E, 0x1E, 0x36, 0x66, 0x7F, 0x06, 0x06, 0x00},  // 4
            {0x7E, 0x60, 0x7C, 0x06, 0x06, 0x66, 0x3C, 0x00},  // 5
            {0x1C, 0x30, 0x60, 0x7C, 0x66, 0x66, 0x3C, 0x00},  // 6
            {0x7E, 0x66, 0x06, 0x0C, 0x18, 0x18, 0x18, 0x00},  // 7
            {0x3C, 0x66, 0x66, 0x3C, 0x66, 0x66, 0x3C, 0x00},  // 8
            {0x3C, 0x66, 0x66, 0x3E, 0x06, 0x0C, 0x38, 0x00},  // 9
        };
        
        for (int i = 0; i < 10; i++) {
            System.arraycopy(digits[i], 0, charset, 0x30 * 8 + i * 8, 8);
        }
        
        // Uppercase letters A-Z (PETSCII 0x41-0x5A -> screen code 0x01-0x1A)
        byte[][] letters = {
            {0x18, 0x3C, 0x66, 0x66, 0x7E, 0x66, 0x66, 0x00},  // A
            {0x7C, 0x66, 0x66, 0x7C, 0x66, 0x66, 0x7C, 0x00},  // B
            {0x3C, 0x66, 0x60, 0x60, 0x60, 0x66, 0x3C, 0x00},  // C
            {0x78, 0x6C, 0x66, 0x66, 0x66, 0x6C, 0x78, 0x00},  // D
            {0x7E, 0x60, 0x60, 0x7C, 0x60, 0x60, 0x7E, 0x00},  // E
            {0x7E, 0x60, 0x60, 0x7C, 0x60, 0x60, 0x60, 0x00},  // F
            {0x3C, 0x66, 0x60, 0x6E, 0x66, 0x66, 0x3E, 0x00},  // G
            {0x66, 0x66, 0x66, 0x7E, 0x66, 0x66, 0x66, 0x00},  // H
            {0x3C, 0x18, 0x18, 0x18, 0x18, 0x18, 0x3C, 0x00},  // I
            {0x1E, 0x0C, 0x0C, 0x0C, 0x6C, 0x6C, 0x38, 0x00},  // J
            {0x66, 0x6C, 0x78, 0x70, 0x78, 0x6C, 0x66, 0x00},  // K
            {0x60, 0x60, 0x60, 0x60, 0x60, 0x60, 0x7E, 0x00},  // L
            {0x63, 0x77, 0x7F, 0x6B, 0x63, 0x63, 0x63, 0x00},  // M
            {0x66, 0x76, 0x7E, 0x7E, 0x6E, 0x66, 0x66, 0x00},  // N
            {0x3C, 0x66, 0x66, 0x66, 0x66, 0x66, 0x3C, 0x00},  // O
            {0x7C, 0x66, 0x66, 0x7C, 0x60, 0x60, 0x60, 0x00},  // P
            {0x3C, 0x66, 0x66, 0x66, 0x6A, 0x6C, 0x36, 0x00},  // Q
            {0x7C, 0x66, 0x66, 0x7C, 0x6C, 0x66, 0x66, 0x00},  // R
            {0x3C, 0x66, 0x60, 0x3C, 0x06, 0x66, 0x3C, 0x00},  // S
            {0x7E, 0x18, 0x18, 0x18, 0x18, 0x18, 0x18, 0x00},  // T
            {0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x3C, 0x00},  // U
            {0x66, 0x66, 0x66, 0x66, 0x66, 0x3C, 0x18, 0x00},  // V
            {0x63, 0x63, 0x63, 0x6B, 0x7F, 0x77, 0x63, 0x00},  // W
            {0x66, 0x66, 0x3C, 0x18, 0x3C, 0x66, 0x66, 0x00},  // X
            {0x66, 0x66, 0x66, 0x3C, 0x18, 0x18, 0x18, 0x00},  // Y
            {0x7E, 0x06, 0x0C, 0x18, 0x30, 0x60, 0x7E, 0x00},  // Z
        };
        
        for (int i = 0; i < 26; i++) {
            // Screen code 0x01-0x1A for A-Z
            System.arraycopy(letters[i], 0, charset, (i + 1) * 8, 8);
        }
        
        // Copy to second charset (lowercase position)
        System.arraycopy(charset, 0, charset, 2048, 2048);
        
        return charset;
    }
}