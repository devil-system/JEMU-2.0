package jemu.system.trs80;

import java.awt.*;
import jemu.core.renderer.*;

/**
 * TRS-80 Model I/III Video Display.
 * 
 * Model I/III Display modes:
 * - Normal mode: 64x16 characters = 384x192 pixels (6x12 char cells)
 * - Wide mode (Model III): 32x16 characters = 384x192 pixels (12x12 char cells)
 * 
 * With top/bottom border for better aspect ratio: 384x272
 *
 * @author Richard Wilson
 */
public class Video extends Renderer {

    // ???????????????????????????????????????????????????????????
    // Display Constants
    // ???????????????????????????????????????????????????????????
    
    // Normal mode: 64 characters wide
    protected static final int CHARS_X_NORMAL = 64;
    protected static final int CHAR_WIDTH_NORMAL = 6;
    
    // Wide mode: 32 characters wide (double width)
    protected static final int CHARS_X_WIDE = 32;
    protected static final int CHAR_WIDTH_WIDE = 12;
    
    // Common dimensions
    protected static final int CHARS_Y = 16;
    protected static final int CHAR_HEIGHT = 12;

    protected static final int CONTENT_WIDTH = CHARS_X_NORMAL * CHAR_WIDTH_NORMAL;   // 384
    protected static final int CONTENT_HEIGHT = CHARS_Y * CHAR_HEIGHT;               // 192

    protected static final int BORDER_LEFT = 0;
    protected static final int BORDER_RIGHT = 0;
    protected static final int BORDER_TOP = 40;
    protected static final int BORDER_BOTTOM = 40;

    protected static final int DISPLAY_WIDTH = CONTENT_WIDTH + BORDER_LEFT + BORDER_RIGHT;   // 384
    protected static final int DISPLAY_HEIGHT = CONTENT_HEIGHT + BORDER_TOP + BORDER_BOTTOM; // 272

    protected static Dimension IMAGE_SIZE = new Dimension(DISPLAY_WIDTH, DISPLAY_HEIGHT);

    // ???????????????????????????????????????????????????????????
    // Colors
    // ???????????????????????????????????????????????????????????
    
    protected static final int COLOR_BLACK = 0xFF181818;
    protected static final int COLOR_BORDER = 0xFF101010;
    
    // Alternative color schemes
    protected static final int COLOR_GREEN_PHOSPHOR = 0xFF33FF33;
    protected static final int COLOR_AMBER_PHOSPHOR = 0xFFFFBB00;
    protected static final int COLOR_WHITE_PHOSPHOR = 0xFFCCCCCC;

    // ???????????????????????????????????????????????????????????
    // State
    // ???????????????????????????????????????????????????????????
    
    protected TRS80 trs80;
    protected Memory memory;
    protected boolean rendering = true;
    protected boolean wideMode = false;
    protected int foregroundColor = COLOR_WHITE_PHOSPHOR;
    protected int backgroundColor = COLOR_BLACK;
//    protected int borderColor = COLOR_BORDER;

    // ???????????????????????????????????????????????????????????
    // Pre-rendered Character Bitmaps
    // ???????????????????????????????????????????????????????????
    
    // Normal mode: 6x12 pixels per character
    protected int[][][] charBitmapsNormal = new int[256][CHAR_HEIGHT][CHAR_WIDTH_NORMAL];
    
    // Wide mode: 12x12 pixels per character (double width)
    protected int[][][] charBitmapsWide = new int[256][CHAR_HEIGHT][CHAR_WIDTH_WIDE];

    // ???????????????????????????????????????????????????????????
    // Font Data - Standard 5x7 ASCII font (characters 0x20-0x7F)
    // ???????????????????????????????????????????????????????????
    
    protected static final int[][] FONT_DATA = {
        // 0x20 Space
        { 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00 },
        // 0x21 !
        { 0x04, 0x04, 0x04, 0x04, 0x04, 0x00, 0x04 },
        // 0x22 "
        { 0x0A, 0x0A, 0x0A, 0x00, 0x00, 0x00, 0x00 },
        // 0x23 #
        { 0x0A, 0x0A, 0x1F, 0x0A, 0x1F, 0x0A, 0x0A },
        // 0x24 $
        { 0x04, 0x0F, 0x14, 0x0E, 0x05, 0x1E, 0x04 },
        // 0x25 %
        { 0x18, 0x19, 0x02, 0x04, 0x08, 0x13, 0x03 },
        // 0x26 &
        { 0x08, 0x14, 0x14, 0x08, 0x15, 0x12, 0x0D },
        // 0x27 '
        { 0x04, 0x04, 0x08, 0x00, 0x00, 0x00, 0x00 },
        // 0x28 (
        { 0x02, 0x04, 0x08, 0x08, 0x08, 0x04, 0x02 },
        // 0x29 )
        { 0x08, 0x04, 0x02, 0x02, 0x02, 0x04, 0x08 },
        // 0x2A *
        { 0x04, 0x15, 0x0E, 0x1F, 0x0E, 0x15, 0x04 },
        // 0x2B +
        { 0x00, 0x04, 0x04, 0x1F, 0x04, 0x04, 0x00 },
        // 0x2C ,
        { 0x00, 0x00, 0x00, 0x00, 0x04, 0x04, 0x08 },
        // 0x2D -
        { 0x00, 0x00, 0x00, 0x1F, 0x00, 0x00, 0x00 },
        // 0x2E .
        { 0x00, 0x00, 0x00, 0x00, 0x00, 0x0C, 0x0C },
        // 0x2F /
        { 0x00, 0x01, 0x02, 0x04, 0x08, 0x10, 0x00 },
        // 0x30 0
        { 0x0E, 0x11, 0x13, 0x15, 0x19, 0x11, 0x0E },
        // 0x31 1
        { 0x04, 0x0C, 0x04, 0x04, 0x04, 0x04, 0x0E },
        // 0x32 2
        { 0x0E, 0x11, 0x01, 0x06, 0x08, 0x10, 0x1F },
        // 0x33 3
        { 0x0E, 0x11, 0x01, 0x06, 0x01, 0x11, 0x0E },
        // 0x34 4
        { 0x02, 0x06, 0x0A, 0x12, 0x1F, 0x02, 0x02 },
        // 0x35 5
        { 0x1F, 0x10, 0x1E, 0x01, 0x01, 0x11, 0x0E },
        // 0x36 6
        { 0x06, 0x08, 0x10, 0x1E, 0x11, 0x11, 0x0E },
        // 0x37 7
        { 0x1F, 0x01, 0x02, 0x04, 0x08, 0x08, 0x08 },
        // 0x38 8
        { 0x0E, 0x11, 0x11, 0x0E, 0x11, 0x11, 0x0E },
        // 0x39 9
        { 0x0E, 0x11, 0x11, 0x0F, 0x01, 0x02, 0x0C },
        // 0x3A :
        { 0x00, 0x0C, 0x0C, 0x00, 0x0C, 0x0C, 0x00 },
        // 0x3B ;
        { 0x00, 0x0C, 0x0C, 0x00, 0x0C, 0x04, 0x08 },
        // 0x3C <
        { 0x02, 0x04, 0x08, 0x10, 0x08, 0x04, 0x02 },
        // 0x3D =
        { 0x00, 0x00, 0x1F, 0x00, 0x1F, 0x00, 0x00 },
        // 0x3E >
        { 0x08, 0x04, 0x02, 0x01, 0x02, 0x04, 0x08 },
        // 0x3F ?
        { 0x0E, 0x11, 0x01, 0x02, 0x04, 0x00, 0x04 },
        // 0x40 @
        { 0x0E, 0x11, 0x17, 0x15, 0x17, 0x10, 0x0E },
        // 0x41 A
        { 0x04, 0x0A, 0x11, 0x11, 0x1F, 0x11, 0x11 },
        // 0x42 B
        { 0x1E, 0x11, 0x11, 0x1E, 0x11, 0x11, 0x1E },
        // 0x43 C
        { 0x0E, 0x11, 0x10, 0x10, 0x10, 0x11, 0x0E },
        // 0x44 D
        { 0x1E, 0x11, 0x11, 0x11, 0x11, 0x11, 0x1E },
        // 0x45 E
        { 0x1F, 0x10, 0x10, 0x1E, 0x10, 0x10, 0x1F },
        // 0x46 F
        { 0x1F, 0x10, 0x10, 0x1E, 0x10, 0x10, 0x10 },
        // 0x47 G
        { 0x0E, 0x11, 0x10, 0x17, 0x11, 0x11, 0x0F },
        // 0x48 H
        { 0x11, 0x11, 0x11, 0x1F, 0x11, 0x11, 0x11 },
        // 0x49 I
        { 0x0E, 0x04, 0x04, 0x04, 0x04, 0x04, 0x0E },
        // 0x4A J
        { 0x07, 0x02, 0x02, 0x02, 0x02, 0x12, 0x0C },
        // 0x4B K
        { 0x11, 0x12, 0x14, 0x18, 0x14, 0x12, 0x11 },
        // 0x4C L
        { 0x10, 0x10, 0x10, 0x10, 0x10, 0x10, 0x1F },
        // 0x4D M
        { 0x11, 0x1B, 0x15, 0x15, 0x11, 0x11, 0x11 },
        // 0x4E N
        { 0x11, 0x11, 0x19, 0x15, 0x13, 0x11, 0x11 },
        // 0x4F O
        { 0x0E, 0x11, 0x11, 0x11, 0x11, 0x11, 0x0E },
        // 0x50 P
        { 0x1E, 0x11, 0x11, 0x1E, 0x10, 0x10, 0x10 },
        // 0x51 Q
        { 0x0E, 0x11, 0x11, 0x11, 0x15, 0x12, 0x0D },
        // 0x52 R
        { 0x1E, 0x11, 0x11, 0x1E, 0x14, 0x12, 0x11 },
        // 0x53 S
        { 0x0E, 0x11, 0x10, 0x0E, 0x01, 0x11, 0x0E },
        // 0x54 T
        { 0x1F, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04 },
        // 0x55 U
        { 0x11, 0x11, 0x11, 0x11, 0x11, 0x11, 0x0E },
        // 0x56 V
        { 0x11, 0x11, 0x11, 0x11, 0x11, 0x0A, 0x04 },
        // 0x57 W
        { 0x11, 0x11, 0x11, 0x15, 0x15, 0x1B, 0x11 },
        // 0x58 X
        { 0x11, 0x11, 0x0A, 0x04, 0x0A, 0x11, 0x11 },
        // 0x59 Y
        { 0x11, 0x11, 0x0A, 0x04, 0x04, 0x04, 0x04 },
        // 0x5A Z
        { 0x1F, 0x01, 0x02, 0x04, 0x08, 0x10, 0x1F },
        // 0x5B [
        { 0x0E, 0x08, 0x08, 0x08, 0x08, 0x08, 0x0E },
        // 0x5C backslash
        { 0x00, 0x10, 0x08, 0x04, 0x02, 0x01, 0x00 },
        // 0x5D ]
        { 0x0E, 0x02, 0x02, 0x02, 0x02, 0x02, 0x0E },
        // 0x5E ^
        { 0x04, 0x0A, 0x11, 0x00, 0x00, 0x00, 0x00 },
        // 0x5F _
        { 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x1F },
        // 0x60 `
        { 0x08, 0x04, 0x02, 0x00, 0x00, 0x00, 0x00 },
        // 0x61 a
        { 0x00, 0x00, 0x0E, 0x01, 0x0F, 0x11, 0x0F },
        // 0x62 b
        { 0x10, 0x10, 0x1E, 0x11, 0x11, 0x11, 0x1E },
        // 0x63 c
        { 0x00, 0x00, 0x0E, 0x11, 0x10, 0x11, 0x0E },
        // 0x64 d
        { 0x01, 0x01, 0x0F, 0x11, 0x11, 0x11, 0x0F },
        // 0x65 e
        { 0x00, 0x00, 0x0E, 0x11, 0x1F, 0x10, 0x0E },
        // 0x66 f
        { 0x06, 0x08, 0x08, 0x1E, 0x08, 0x08, 0x08 },
        // 0x67 g
        { 0x00, 0x00, 0x0F, 0x11, 0x0F, 0x01, 0x0E },
        // 0x68 h
        { 0x10, 0x10, 0x1E, 0x11, 0x11, 0x11, 0x11 },
        // 0x69 i
        { 0x04, 0x00, 0x0C, 0x04, 0x04, 0x04, 0x0E },
        // 0x6A j
        { 0x02, 0x00, 0x06, 0x02, 0x02, 0x12, 0x0C },
        // 0x6B k
        { 0x10, 0x10, 0x12, 0x14, 0x18, 0x14, 0x12 },
        // 0x6C l
        { 0x0C, 0x04, 0x04, 0x04, 0x04, 0x04, 0x0E },
        // 0x6D m
        { 0x00, 0x00, 0x1A, 0x15, 0x15, 0x15, 0x15 },
        // 0x6E n
        { 0x00, 0x00, 0x1E, 0x11, 0x11, 0x11, 0x11 },
        // 0x6F o
        { 0x00, 0x00, 0x0E, 0x11, 0x11, 0x11, 0x0E },
        // 0x70 p
        { 0x00, 0x00, 0x1E, 0x11, 0x1E, 0x10, 0x10 },
        // 0x71 q
        { 0x00, 0x00, 0x0F, 0x11, 0x0F, 0x01, 0x01 },
        // 0x72 r
        { 0x00, 0x00, 0x16, 0x19, 0x10, 0x10, 0x10 },
        // 0x73 s
        { 0x00, 0x00, 0x0E, 0x10, 0x0E, 0x01, 0x1E },
        // 0x74 t
        { 0x08, 0x08, 0x1E, 0x08, 0x08, 0x09, 0x06 },
        // 0x75 u
        { 0x00, 0x00, 0x11, 0x11, 0x11, 0x11, 0x0F },
        // 0x76 v
        { 0x00, 0x00, 0x11, 0x11, 0x11, 0x0A, 0x04 },
        // 0x77 w
        { 0x00, 0x00, 0x11, 0x11, 0x15, 0x15, 0x0A },
        // 0x78 x
        { 0x00, 0x00, 0x11, 0x0A, 0x04, 0x0A, 0x11 },
        // 0x79 y
        { 0x00, 0x00, 0x11, 0x11, 0x0F, 0x01, 0x0E },
        // 0x7A z
        { 0x00, 0x00, 0x1F, 0x02, 0x04, 0x08, 0x1F },
        // 0x7B {
        { 0x02, 0x04, 0x04, 0x08, 0x04, 0x04, 0x02 },
        // 0x7C |
        { 0x04, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04 },
        // 0x7D }
        { 0x08, 0x04, 0x04, 0x02, 0x04, 0x04, 0x08 },
        // 0x7E ~
        { 0x00, 0x00, 0x08, 0x15, 0x02, 0x00, 0x00 },
        // 0x7F DEL (solid block)
        { 0x1F, 0x1F, 0x1F, 0x1F, 0x1F, 0x1F, 0x1F }
    };

    // ???????????????????????????????????????????????????????????
    // Constructor
    // ???????????????????????????????????????????????????????????
    
    public Video(TRS80 trs80) {
        super("TRS-80 Video");
        this.trs80 = trs80;
        initCharacterBitmaps();
    }

    // ???????????????????????????????????????????????????????????
    // Character Bitmap Initialization
    // ???????????????????????????????????????????????????????????
    
    protected void initCharacterBitmaps() {
        // Build all character bitmaps
        for (int c = 0; c < 256; c++) {
            buildCharacterBitmaps(c);
        }
    }
    
    protected void buildCharacterBitmaps(int charCode) {
        int[] fontData;
        boolean inverse = false;
        boolean isBlockGraphic = false;
        
        if (charCode >= 0x00 && charCode < 0x20) {
            // Control characters - use space
            fontData = FONT_DATA[0];
        } else if (charCode >= 0x20 && charCode < 0x80) {
            // Standard ASCII
            fontData = FONT_DATA[charCode - 0x20];
        } else if (charCode >= 0x80 && charCode < 0xC0) {
            // Block graphics (0x80-0xBF)
            isBlockGraphic = true;
            fontData = null;
        } else {
            // 0xC0-0xFF: Inverse video of 0x00-0x3F
            inverse = true;
            int srcChar = charCode - 0xC0;
            if (srcChar >= 0x20 && srcChar < 0x60) {
                fontData = FONT_DATA[srcChar - 0x20];
            } else {
                fontData = FONT_DATA[0];
            }
        }
        
        if (isBlockGraphic) {
            int pattern = charCode - 0x80;
            buildBlockGraphicBitmaps(charCode, pattern);
        } else {
            buildTextCharacterBitmaps(charCode, fontData, inverse);
        }
    }
    
    protected void buildTextCharacterBitmaps(int charCode, int[] fontData, boolean inverse) {
        int fgColor = inverse ? backgroundColor : foregroundColor;
        int bgColor = inverse ? foregroundColor : backgroundColor;
        
        // Build normal mode bitmap (6x12)
        for (int y = 0; y < CHAR_HEIGHT; y++) {
            for (int x = 0; x < CHAR_WIDTH_NORMAL; x++) {
                int pixel;
                if (y >= 2 && y < 9 && x < 5) {
                    int fontRow = fontData[y - 2];
                    boolean lit = ((fontRow >> (4 - x)) & 1) != 0;
                    pixel = lit ? fgColor : bgColor;
                } else {
                    pixel = bgColor;
                }
                charBitmapsNormal[charCode][y][x] = pixel;
            }
        }
        
        // Build wide mode bitmap (12x12) - double width
        for (int y = 0; y < CHAR_HEIGHT; y++) {
            for (int x = 0; x < CHAR_WIDTH_WIDE; x++) {
                int srcX = x / 2;  // Each pixel is doubled
                int pixel;
                if (y >= 2 && y < 9 && srcX < 5) {
                    int fontRow = fontData[y - 2];
                    boolean lit = ((fontRow >> (4 - srcX)) & 1) != 0;
                    pixel = lit ? fgColor : bgColor;
                } else {
                    pixel = bgColor;
                }
                charBitmapsWide[charCode][y][x] = pixel;
            }
        }
    }
    
    protected void buildBlockGraphicBitmaps(int charCode, int pattern) {
        // Block graphics: 2x3 grid of blocks
        // Bit 0: top-left, Bit 1: top-right
        // Bit 2: middle-left, Bit 3: middle-right
        // Bit 4: bottom-left, Bit 5: bottom-right
        
        boolean[] blocks = new boolean[6];
        blocks[0] = (pattern & 0x01) != 0;  // top-left
        blocks[1] = (pattern & 0x02) != 0;  // top-right
        blocks[2] = (pattern & 0x04) != 0;  // middle-left
        blocks[3] = (pattern & 0x08) != 0;  // middle-right
        blocks[4] = (pattern & 0x10) != 0;  // bottom-left
        blocks[5] = (pattern & 0x20) != 0;  // bottom-right
        
        // Build normal mode (6x12)
        for (int y = 0; y < CHAR_HEIGHT; y++) {
            for (int x = 0; x < CHAR_WIDTH_NORMAL; x++) {
                int blockX = (x < 3) ? 0 : 1;
                int blockY;
                if (y < 4) blockY = 0;
                else if (y < 8) blockY = 1;
                else blockY = 2;
                
                int blockIndex = blockY * 2 + blockX;
                charBitmapsNormal[charCode][y][x] = blocks[blockIndex] ? foregroundColor : backgroundColor;
            }
        }
        
        // Build wide mode (12x12)
        for (int y = 0; y < CHAR_HEIGHT; y++) {
            for (int x = 0; x < CHAR_WIDTH_WIDE; x++) {
                int blockX = (x < 6) ? 0 : 1;
                int blockY;
                if (y < 4) blockY = 0;
                else if (y < 8) blockY = 1;
                else blockY = 2;
                
                int blockIndex = blockY * 2 + blockX;
                charBitmapsWide[charCode][y][x] = blocks[blockIndex] ? foregroundColor : backgroundColor;
            }
        }
    }

    // ???????????????????????????????????????????????????????????
    // Configuration
    // ???????????????????????????????????????????????????????????
    
    public void setMemory(Memory memory) {
        this.memory = memory;
    }

    public void setRendering(boolean value) {
        this.rendering = value;
    }
    
    /**
     * Set wide mode (32 characters instead of 64)
     * This is a Model III feature.
     */
    public void setWideMode(boolean wide) {
        this.wideMode = wide;
    }
    
    public boolean isWideMode() {
        return wideMode;
    }
    
    /**
     * Set display color scheme
     * @param scheme 0=white phosphor, 1=green phosphor, 2=amber phosphor
     */
    public void setColorScheme(int scheme) {
        scheme &= 0x02;
        switch (scheme) {
            case 0:
                foregroundColor = COLOR_WHITE_PHOSPHOR;
                break;
            case 1:
                foregroundColor = COLOR_GREEN_PHOSPHOR;
                break;
            case 2:
                foregroundColor = COLOR_AMBER_PHOSPHOR;
                break;
            default:
                foregroundColor = COLOR_WHITE_PHOSPHOR;
                break;
        }
        backgroundColor = COLOR_BLACK;
        
        // Rebuild all character bitmaps with new colors
        initCharacterBitmaps();
    }

    public Dimension getDisplaySize(boolean large) {
        return IMAGE_SIZE;
    }

    // ???????????????????????????????????????????????????????????
    // Rendering
    // ???????????????????????????????????????????????????????????
    
    /**
     * No longer used for timing - rendering is triggered directly from TRS80.cycle()
     */
    public void cycle() {
        // Intentionally empty - timing is handled by TRS80.cycle()
    }

    /**
     * Render one complete frame
     */
    public void renderFrame() {
        if (memory == null || pixels == null) return;

        byte[] vram = memory.getVideoRAM();

        // Clear top border
        int borderEnd = BORDER_TOP * DISPLAY_WIDTH;
        for (int i = 0; i < borderEnd; i++) {
            pixels[i] = backgroundColor;
        }

        // Render content area
        if (wideMode) {
            renderContentWide(vram);
        } else {
            renderContentNormal(vram);
        }

        // Clear bottom border
        int bottomStart = (BORDER_TOP + CONTENT_HEIGHT) * DISPLAY_WIDTH;
        int bottomEnd = DISPLAY_HEIGHT * DISPLAY_WIDTH;
        for (int i = bottomStart; i < bottomEnd; i++) {
            pixels[i] = backgroundColor;
        }
    }
    
    /**
     * Render content in normal mode (64x16 characters)
     */
    protected void renderContentNormal(byte[] vram) {
        for (int charRow = 0; charRow < CHARS_Y; charRow++) {
            int vramOffset = charRow * CHARS_X_NORMAL;
            int baseY = BORDER_TOP + charRow * CHAR_HEIGHT;

            for (int charCol = 0; charCol < CHARS_X_NORMAL; charCol++) {
                int charCode = vram[vramOffset + charCol] & 0xFF;
                int[][] bitmap = charBitmapsNormal[charCode];
                int baseX = BORDER_LEFT + charCol * CHAR_WIDTH_NORMAL;

                for (int y = 0; y < CHAR_HEIGHT; y++) {
                    int rowOffset = (baseY + y) * DISPLAY_WIDTH + baseX;
                    int[] row = bitmap[y];

                    // Unrolled loop for 6 pixels
                    pixels[rowOffset]     = row[0];
                    pixels[rowOffset + 1] = row[1];
                    pixels[rowOffset + 2] = row[2];
                    pixels[rowOffset + 3] = row[3];
                    pixels[rowOffset + 4] = row[4];
                    pixels[rowOffset + 5] = row[5];
                }
            }
        }
    }
    
    /**
     * Render content in wide mode (32x16 characters, double width)
     */
    protected void renderContentWide(byte[] vram) {
        for (int charRow = 0; charRow < CHARS_Y; charRow++) {
            // In wide mode, only use every other character from VRAM
            // (or the first 32 characters of each row)
            int vramOffset = charRow * CHARS_X_NORMAL;  // Still 64 bytes per row in VRAM
            int baseY = BORDER_TOP + charRow * CHAR_HEIGHT;

            for (int charCol = 0; charCol < CHARS_X_WIDE; charCol++) {
                // Read every other character, or first 32
                int charCode = vram[vramOffset + charCol * 2] & 0xFF;
                int[][] bitmap = charBitmapsWide[charCode];
                int baseX = BORDER_LEFT + charCol * CHAR_WIDTH_WIDE;

                for (int y = 0; y < CHAR_HEIGHT; y++) {
                    int rowOffset = (baseY + y) * DISPLAY_WIDTH + baseX;
                    int[] row = bitmap[y];

                    // Unrolled loop for 12 pixels
                    pixels[rowOffset]      = row[0];
                    pixels[rowOffset + 1]  = row[1];
                    pixels[rowOffset + 2]  = row[2];
                    pixels[rowOffset + 3]  = row[3];
                    pixels[rowOffset + 4]  = row[4];
                    pixels[rowOffset + 5]  = row[5];
                    pixels[rowOffset + 6]  = row[6];
                    pixels[rowOffset + 7]  = row[7];
                    pixels[rowOffset + 8]  = row[8];
                    pixels[rowOffset + 9]  = row[9];
                    pixels[rowOffset + 10] = row[10];
                    pixels[rowOffset + 11] = row[11];
                }
            }
        }
    }

    // ???????????????????????????????????????????????????????????
    // Reset
    // ???????????????????????????????????????????????????????????
    
    @Override
    public void reset() {
        wideMode = false;
        
        if (pixels != null) {
            for (int i = 0; i < pixels.length; i++) {
                pixels[i] = backgroundColor;
            }
        }
    }
}