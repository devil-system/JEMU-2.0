package jemu.system.gbc;

/**
 * Super Game Boy (SGB) Emulation
 *
 * Implementiert das SGB-Protokoll:
 * - Packet-Übertragung via Joypad-Port (P14/P15 Leitungen)
 * - Palette-Kommandos (PAL01, PAL23, PAL03, PAL12, PALETTE_SET, PALETTE_TRN)
 * - Attribut-Kommandos (ATTR_BLK, ATTR_LIN, ATTR_DIV, ATTR_CHR)
 * - ATF-Liste (ATRC_EN, FORCE_BLK)
 * - Masken-Kommandos (MASK_EN)
 * - Screen-Transfer Kommandos (CHR_TRN, PCT_TRN, ATRSET_TRN)
 *
 * Referenz: gbSGB.cpp aus VBA-M
 */
public class GBCSgb {

    // -------------------------------------------------------------------------
    // Packet-State-Machine Zustände
    // -------------------------------------------------------------------------
    private static final int GBSGB_NONE            = 0;
    private static final int GBSGB_RESET           = 1;
    private static final int GBSGB_PACKET_TRANSMIT = 2;

    private static final int GBSGB_PACKET_TIMEOUT  = 66666;

    // -------------------------------------------------------------------------
    // SGB Kommando-Codes
    // -------------------------------------------------------------------------
    private static final int CMD_PAL01       = 0x00;
    private static final int CMD_PAL23       = 0x01;
    private static final int CMD_PAL03       = 0x02;
    private static final int CMD_PAL12       = 0x03;
    private static final int CMD_ATTR_BLK    = 0x04;
    private static final int CMD_ATTR_LIN    = 0x05;
    private static final int CMD_ATTR_DIV    = 0x06;
    private static final int CMD_ATTR_CHR    = 0x07;
    private static final int CMD_PALETTE_SET = 0x0A;
    private static final int CMD_PALETTE_TRN = 0x0B;
    private static final int CMD_MLT_REQ     = 0x11;
    private static final int CMD_CHR_TRN     = 0x13;
    private static final int CMD_PCT_TRN     = 0x14;
    private static final int CMD_ATRC_EN     = 0x15;
    private static final int CMD_FORCE_BLK   = 0x16;
    private static final int CMD_MASK_EN     = 0x17;

    // -------------------------------------------------------------------------
    // SGB Paletten: 32 × 4 Farben, BGR555
    // -------------------------------------------------------------------------
    /** 128 Einträge: 32 Paletten × 4 Farben, BGR555-Format */
    protected int[] sgbPalette = new int[128];

    /** SCP-Palette: 512 Paletten à 4 Farben, BGR555 */
    protected int[] scpPalette = new int[512 * 4];

    /** ATF: Attribute-File für 20×18 = 360 Tiles, je Palette-Nummer 0-3 */
    protected byte[] atf     = new byte[20 * 18];

    /** ATF-Liste: 45 ATF-Einträge à 20×18 Bytes */
    protected byte[] atfList = new byte[45 * 20 * 18];

    /** Border-Tile-Daten (CHR_TRN): 256 Tiles à 32 Bytes */
    protected byte[] borderChar = new byte[32 * 256];

    /** Border-Map (PCT_TRN): 32×28 Tiles, 2 Bytes pro Tile */
    protected byte[] borderMap  = new byte[2048];

    // -------------------------------------------------------------------------
    // Packet-State
    // -------------------------------------------------------------------------
    protected int    packetState   = GBSGB_NONE;
    protected int    packetBit     = 0;
    protected int    packetNBits   = 0;
    protected int    packetByte    = 0;
    protected int    packetNumber  = 0;
    protected int    packetTimeout = 0;
    protected byte[] packet        = new byte[16 * 7];

    // -------------------------------------------------------------------------
    // Multiplayer
    // -------------------------------------------------------------------------
    protected int multiplayer       = 0;
    protected int fourPlayers       = 0;
    protected int nextController    = 0x0F;
    protected int readingController = 0;

    // -------------------------------------------------------------------------
    // Mask / CGB-Support
    // -------------------------------------------------------------------------
    protected int sgbMask    = 0;
    protected int cgbSupport = 0;

    // -------------------------------------------------------------------------
    // Referenzen
    // -------------------------------------------------------------------------
    protected GBC       gbc;
    protected GBCMemory memory;
    protected GBCPPU    ppu;

    protected byte[] screenBuffer = new byte[4160];
    
    protected boolean debug = false;

    // =========================================================================
    // Konstruktor
    // =========================================================================

    public GBCSgb(GBC gbc, GBCMemory memory, GBCPPU ppu) {
        this.gbc    = gbc;
        this.memory = memory;
        this.ppu    = ppu;
        reset();
    }
    // -------------------------------------------------------------------------
    // Border-State
    // -------------------------------------------------------------------------
    protected boolean borderDirty    = false;
    protected boolean borderRendered = false;

    // Border-Pixel-Buffer: 256×224 ARGB (wird in GBCPPU integriert)
    // Nur die Rand-Bereiche um den GB-Screen (nicht der GB-Screen selbst)
    protected int[] borderPixels = new int[256 * 224];

    // GB-Screen Position im Border
    public static final int GB_BORDER_X = 48;  // (256-160)/2
    public static final int GB_BORDER_Y = 40;  // (224-144)/2

    /**
     * Rendert den kompletten SGB-Border in borderPixels.
     * Wird aufgerufen wenn borderDirty=true ist.
     *
     * Border-Format:
     *   borderMap: 32×28 Einträge à 2 Bytes
     *     Byte 0: Tile-Nummer (0-255)
     *     Byte 1: Attribute
     *       Bits 2-4: Palette (4-7, d.h. +4 auf Index)
     *       Bit  6:   Flip X
     *       Bit  7:   Flip Y
     *
     *   borderChar: 256 Tiles à 32 Bytes (4bpp, 2 Planes à 16 Bytes)
     *     Plane 0 (Bits 0+1): Bytes 0-15
     *     Plane 1 (Bits 2+3): Bytes 16-31
     */
    public void renderBorder() {
        if (!borderDirty) return;
        borderDirty = false;

        // Hintergrund mit Palette 4, Farbe 0 füllen
        int bgColor = bgr555ToArgb(getBorderPaletteColor(4, 0));
        for (int i = 0; i < borderPixels.length; i++) {
            borderPixels[i] = bgColor;
        }

        // 32×28 Tiles rendern
        for (int ty = 0; ty < 28; ty++) {
            for (int tx = 0; tx < 32; tx++) {
                int mapOffset = (ty * 32 + tx) * 2;
                int tileNum   = borderMap[mapOffset]     & 0xFF;
                int attr      = borderMap[mapOffset + 1] & 0xFF;

                // Palette 4-7 (Bits 2-4 des Attributs)
                int palette = ((attr >> 2) & 0x07);
                if (palette < 4) palette += 4; // minimum Palette 4

                boolean flipX = (attr & 0x40) != 0;
                boolean flipY = (attr & 0x80) != 0;

                renderBorderTile(tx * 8, ty * 8, tileNum, palette, flipX, flipY);
            }
        }

        borderRendered = true;
    }

    /**
     * Rendert ein einzelnes 4bpp Border-Tile.
     *
     * 4bpp SNES-Format (wie im SGB):
     *   32 Bytes pro Tile
     *   Bytes 0-1:   Zeile 0, Plane 0+1 (Bits 0+1)
     *   Bytes 2-3:   Zeile 1, Plane 0+1
     *   ...
     *   Bytes 14-15: Zeile 7, Plane 0+1
     *   Bytes 16-17: Zeile 0, Plane 2+3 (Bits 2+3)
     *   Bytes 18-19: Zeile 1, Plane 2+3
     *   ...
     *   Bytes 30-31: Zeile 7, Plane 2+3
     */
    protected void renderBorderTile(int px, int py,
                                     int tile, int palette,
                                     boolean flipX, boolean flipY) {
        int tileBase  = tile * 32;
        int tileBase2 = tileBase + 16; // Plane 2+3

        for (int row = 0; row < 8; row++) {
            int srcRow = flipY ? (7 - row) : row;

            // Plane 0+1: Bytes srcRow*2 und srcRow*2+1
            int lo01 = (tileBase  + srcRow * 2 < borderChar.length)
                       ? (borderChar[tileBase  + srcRow * 2]     & 0xFF) : 0;
            int hi01 = (tileBase  + srcRow * 2 + 1 < borderChar.length)
                       ? (borderChar[tileBase  + srcRow * 2 + 1] & 0xFF) : 0;

            // Plane 2+3: Bytes 16 + srcRow*2 und 16 + srcRow*2+1
            int lo23 = (tileBase2 + srcRow * 2 < borderChar.length)
                       ? (borderChar[tileBase2 + srcRow * 2]     & 0xFF) : 0;
            int hi23 = (tileBase2 + srcRow * 2 + 1 < borderChar.length)
                       ? (borderChar[tileBase2 + srcRow * 2 + 1] & 0xFF) : 0;

            for (int col = 0; col < 8; col++) {
                int srcCol = flipX ? col : (7 - col);
                int mask   = 1 << srcCol;

                // 4-Bit Farbindex aus 4 Planes zusammensetzen
                int colorIdx = 0;
                if ((lo01 & mask) != 0) colorIdx |= 1;
                if ((hi01 & mask) != 0) colorIdx |= 2;
                if ((lo23 & mask) != 0) colorIdx |= 4;
                if ((hi23 & mask) != 0) colorIdx |= 8;

                int destX = px + col;
                int destY = py + row;

                if (destX < 0 || destX >= 256 || destY < 0 || destY >= 224) continue;

                // Farbe 0 = transparent (Hintergrundfarbe Palette 4, Index 0)
                // ABER: Im GB-Screen-Bereich wird Farbe 0 NICHT gezeichnet
                // (der GB-Screen überschreibt den Border)
                int color;
                if (colorIdx == 0) {
                    // Transparenz: Hintergrundfarbe
                    color = bgr555ToArgb(getBorderPaletteColor(4, 0));
                } else {
                    color = bgr555ToArgb(getBorderPaletteColor(palette, colorIdx));
                }

                borderPixels[destY * 256 + destX] = color;
            }
        }
    }

    /**
     * Liest eine Border-Palette-Farbe.
     * Border-Paletten liegen ab Index 64 in sgbPalette.
     * Palette 4-7 ? sgbPalette[64..127]
     * Jede Palette hat 16 Farben.
     *
     * @param palette   Palette-Nummer (4-7)
     * @param colorIdx  Farb-Index (0-15)
     */
    protected int getBorderPaletteColor(int palette, int colorIdx) {
        // Paletten 4-7, je 16 Farben
        // Ab sgbPalette[64]: Palette 4 = [64..79], Palette 5 = [80..95], ...
        int base = 64 + (palette - 4) * 16 + colorIdx;
        if (base < 0 || base >= sgbPalette.length) return 0x7FFF; // Weiß
        return sgbPalette[base];
    }

    /**
     * Gibt true zurück wenn ein Border verfügbar ist
     */
    public boolean hasBorder() {
        return borderRendered || borderDirty;
    }

    /**
     * Gibt den Border-Pixel-Buffer zurück (256×224 ARGB)
     */
    public int[] getBorderPixels() {
        return borderPixels;
    }
    // =========================================================================
    // Reset
    // =========================================================================

    public void reset() {
        packetTimeout      = 0;
        cgbSupport         = 0;
        sgbMask            = 0;
        packetState        = GBSGB_NONE;
        packetBit          = 0;
        packetNBits        = 0;
        packetByte         = 0;
        packetNumber       = 0;
        multiplayer        = 0;
        fourPlayers        = 0;
        nextController     = 0x0F;
        readingController  = 0;

        for (int i = 0; i < scpPalette.length; i++) scpPalette[i] = 0;
        for (int i = 0; i < atf.length;        i++) atf[i]        = 0;
        for (int i = 0; i < atfList.length;    i++) atfList[i]    = 0;
        for (int i = 0; i < packet.length;     i++) packet[i]     = 0;
        for (int i = 0; i < borderChar.length; i++) borderChar[i] = 0;
        for (int i = 0; i < borderMap.length;  i++) borderMap[i]  = 0;

        for (int i = 1; i < 2048; i += 2) {
            borderMap[i] = (byte)(1 << 2);
        }

        // Standard Graustufen-Palette
        for (int i = 0; i < 32; i++) {
            sgbPalette[i * 4 + 0] = (0x1F) | (0x1F << 5) | (0x1F << 10);
            sgbPalette[i * 4 + 1] = (0x15) | (0x15 << 5) | (0x15 << 10);
            sgbPalette[i * 4 + 2] = (0x0C) | (0x0C << 5) | (0x0C << 10);
            sgbPalette[i * 4 + 3] = 0x0000;
        }
        int bgColor = bgr555ToArgb(getBorderPaletteColor(4, 0));
        for (int i = 0; i < borderPixels.length; i++) {
            borderPixels[i] = bgColor;
        }
    }

    // =========================================================================
    // Joypad-Bit-Transfer
    //
    // Schlüssel-Details:
    // 1. multiplayer=0 nach Controller-Rotation ? normales Joypad-Polling
    //    funktioniert wieder, State-Machine bleibt für neue Pakete offen.
    // 2. nextController=0x0E in cmdMultiRequest() ? Spiel erkennt SGB
    //    korrekt und sendet danach Palette-Kommandos.
    // =========================================================================

    public void doBitTransfer(int value) {
        int v = value & 0x30;

        switch (packetState) {

            // -----------------------------------------------------------------
            case GBSGB_NONE:
            // -----------------------------------------------------------------
                if (v == 0x00) {
                    // Beide low ? Packet-Reset einleiten
                    packetState   = GBSGB_RESET;
                    packetTimeout = GBSGB_PACKET_TIMEOUT;

                } else if (v == 0x30) {
                    // Beide high ? Multiplayer Controller-Rotation
                    if (multiplayer != 0) {
                        if ((readingController & 7) == 7) {
                            readingController = 0;
                            nextController--;
                            if (fourPlayers != 0) {
                                if (nextController == 0x0B) nextController = 0x0F;
                            } else {
                                if (nextController == 0x0D) nextController = 0x0F;
                            }
                        } else {
                            readingController &= 3;
                        }
                        // KRITISCH: Nach Rotation zurücksetzen damit normales
                        // Joypad-Polling funktioniert und neue SGB-Pakete
                        // empfangen werden können
                        multiplayer = 0;
                    }
                    packetTimeout = 0;

                } else {
                    // 0x10 oder 0x20 ? Multiplayer-Lesesteuerung
                    if (v == 0x10) readingController |= 0x02;
                    else           readingController |= 0x01;
                    packetTimeout = 0;
                }
                break;

            // -----------------------------------------------------------------
            case GBSGB_RESET:
            // -----------------------------------------------------------------
                if (v == 0x30) {
                    // High ? Übertragung starten
                    packetState   = GBSGB_PACKET_TRANSMIT;
                    packetByte    = 0;
                    packetNBits   = 0;
                    packetTimeout = GBSGB_PACKET_TIMEOUT;

                } else if (v == 0x00) {
                    // Nochmal low ? Reset bleibt
                    packetTimeout = GBSGB_PACKET_TIMEOUT;
                    packetState   = GBSGB_RESET;

                } else {
                    // Ungültig ? abbrechen
                    packetState   = GBSGB_NONE;
                    packetTimeout = 0;
                }
                break;

            // -----------------------------------------------------------------
            case GBSGB_PACKET_TRANSMIT:
            // -----------------------------------------------------------------
                if (v == 0x00) {
                    // Stop-Bit
                    packetState   = GBSGB_RESET;
                    packetTimeout = 0;

                } else if (v == 0x30) {
                    // Takt
                    if (packetNBits == 128) {
                        packetNBits   = 0;
                        packetByte    = 0;
                        packetNumber++;
                        packetTimeout = 0;

                        int expectedPackets = packet[0] & 0x07;
                        if (packetNumber == expectedPackets) {
                            executeCommand();
                            packetNumber  = 0;
                            packetState   = GBSGB_NONE;
                            packetTimeout = 0;
                        }
                    } else {
                        if (packetNBits < 128) {
                            int idx = packetNumber * 16 + packetByte;
                            if (idx < packet.length) {
                                packet[idx] = (byte)(
                                    ((packet[idx] & 0xFF) >> 1) | packetBit);
                            }
                            packetNBits++;
                            if ((packetNBits & 7) == 0) packetByte++;
                            packetTimeout = GBSGB_PACKET_TIMEOUT;
                        }
                    }

                } else {
                    // Bit-Wert: 0x20 ? Bit=0, 0x10 ? Bit=1
                    packetBit     = (v == 0x20) ? 0x00 : 0x80;
                    packetTimeout = GBSGB_PACKET_TIMEOUT;
                }
                readingController = 0;
                break;

            default:
                packetState   = GBSGB_NONE;
                packetTimeout = 0;
                break;
        }
    }

    // =========================================================================
    // Timeout
    // =========================================================================

    public void tickTimeout(int cycles) {
        if (packetTimeout > 0) {
            packetTimeout -= cycles;
            if (packetTimeout <= 0) {
                packetTimeout = 0;
                packetState   = GBSGB_NONE;
            }
        }
    }

    // =========================================================================
    // Kommando ausführen
    // =========================================================================

    protected void executeCommand() {
        int command = (packet[0] & 0xFF) >> 3;
        if (debug)
        System.out.println("[SGB] Command: 0x" + Integer.toHexString(command));

        switch (command) {
            case CMD_PAL01:       cmdSetPalette(0, 1);          break;
            case CMD_PAL23:       cmdSetPalette(2, 3);          break;
            case CMD_PAL03:       cmdSetPalette(0, 3);          break;
            case CMD_PAL12:       cmdSetPalette(1, 2);          break;
            case CMD_ATTR_BLK:    cmdAttributeBlock();          break;
            case CMD_ATTR_LIN:    cmdAttributeLine();           break;
            case CMD_ATTR_DIV:    cmdAttributeDivide();         break;
            case CMD_ATTR_CHR:    cmdAttributeCharacter();      break;
            case CMD_PALETTE_SET: cmdPaletteSet();              break;
            case CMD_PALETTE_TRN: cmdPaletteTrn();              break;
            case CMD_MLT_REQ:     cmdMultiRequest();            break;
            case CMD_CHR_TRN:     cmdChrTransfer();             break;
            case CMD_PCT_TRN:     cmdPicture();                 break;
            case CMD_ATRC_EN:     cmdSetATFList();              break;
            case CMD_FORCE_BLK:   cmdSetATF(packet[1] & 0x3F); break;
            case CMD_MASK_EN:     cmdMaskEnable();              break;
            default:
                if (debug)
                System.out.println("[SGB] Unknown command: 0x"
                                 + Integer.toHexString(command));
                return;
        }
    }

    // =========================================================================
    // PAL01 / PAL23 / PAL03 / PAL12
    // =========================================================================

    protected void cmdSetPalette(int palA, int palB) {
        int color0 = readPacketWord(1);

        sgbPalette[palA * 4 + 0] = color0;
        for (int i = 1; i < 4; i++) {
            sgbPalette[palA * 4 + i] = readPacketWord(1 + i * 2);
        }

        sgbPalette[palB * 4 + 0] = color0;
        for (int i = 1; i < 4; i++) {
            sgbPalette[palB * 4 + i] = readPacketWord(7 + i * 2);
        }

        // Farbe 0 global für alle 4 BG-Paletten
        sgbPalette[0]  = color0;
        sgbPalette[4]  = color0;
        sgbPalette[8]  = color0;
        sgbPalette[12] = color0;
    }

    // =========================================================================
    // PALETTE_SET (0x0A)
    // =========================================================================

    protected void cmdPaletteSet() {
        for (int p = 0; p < 4; p++) {
            int idx = readPacketWord(1 + p * 2) & 0x1FF;
            System.arraycopy(scpPalette, idx * 4, sgbPalette, p * 4, 4);
        }

        int color0 = sgbPalette[0];
        sgbPalette[4]  = color0;
        sgbPalette[8]  = color0;
        sgbPalette[12] = color0;

        int atfByte = packet[9] & 0xFF;
        if ((atfByte & 0x80) != 0) cmdSetATF(atfByte & 0x3F);
        if ((atfByte & 0x40) != 0) sgbMask = 0;
    }

    // =========================================================================
    // PALETTE_TRN (0x0B)
    // =========================================================================

    protected void cmdPaletteTrn() {
        renderScreenToBuffer();
        for (int i = 0; i < 512 * 4; i++) {
            int lo        = screenBuffer[i * 2]     & 0xFF;
            int hi        = screenBuffer[i * 2 + 1] & 0xFF;
            scpPalette[i] = lo | (hi << 8);
        }
    }

    // =========================================================================
    // ATTR_BLK (0x04)
    // =========================================================================

    protected void cmdAttributeBlock() {
        int fromOffset = 1;
        int nDataSet   = packet[fromOffset++] & 0xFF;
        if (nDataSet > 12) nDataSet = 12;
        if (nDataSet == 0) nDataSet = 1;

        while (nDataSet > 0) {
            int controlCode        = (packet[fromOffset++] & 0xFF) & 0x07;
            int paletteDesignation = (packet[fromOffset++] & 0xFF) & 0x3F;
            int startH = (packet[fromOffset++] & 0xFF) & 0x1F;
            int startV = (packet[fromOffset++] & 0xFF) & 0x1F;
            int endH   = (packet[fromOffset++] & 0xFF) & 0x1F;
            int endV   = (packet[fromOffset++] & 0xFF) & 0x1F;

            for (int y = 0; y < 18; y++) {
                for (int x = 0; x < 20; x++) {
                    int idx = y * 20 + x;
                    if (x < startH || y < startV || x > endH || y > endV) {
                        if ((controlCode & 0x04) != 0)
                            atf[idx] = (byte)((paletteDesignation >> 4) & 0x03);
                    } else if (x > startH && x < endH && y > startV && y < endV) {
                        if ((controlCode & 0x01) != 0)
                            atf[idx] = (byte)(paletteDesignation & 0x03);
                    } else {
                        if ((controlCode & 0x02) != 0)
                            atf[idx] = (byte)((paletteDesignation >> 2) & 0x03);
                        else if (controlCode == 0x01)
                            atf[idx] = (byte)(paletteDesignation & 0x03);
                    }
                }
            }
            nDataSet--;
        }
    }

    // =========================================================================
    // ATTR_LIN (0x05)
    // =========================================================================

    protected void cmdAttributeLine() {
        int fromOffset = 1;
        int nDataSet   = packet[fromOffset++] & 0xFF;
        if (nDataSet > 0x6E) nDataSet = 0x6E;

        while (nDataSet > 0) {
            int line = packet[fromOffset++] & 0xFF;
            int num  = line & 0x1F;
            int pal  = (line >> 5) & 0x03;
            if ((line & 0x80) != 0) {
                if (num > 17) num = 17;
                setRowPalette(num, pal);
            } else {
                if (num > 19) num = 19;
                setColumnPalette(num, pal);
            }
            nDataSet--;
        }
    }

    // =========================================================================
    // ATTR_DIV (0x06)
    // =========================================================================

    protected void cmdAttributeDivide() {
        int control = packet[1] & 0xFF;
        int coord   = packet[2] & 0xFF;
        int colorBR = control & 0x03;
        int colorAL = (control >> 2) & 0x03;
        int colorOL = (control >> 4) & 0x03;

        if ((control & 0x40) != 0) {
            if (coord > 17) coord = 17;
            for (int i = 0; i < 18; i++) {
                if      (i < coord) setRowPalette(i, colorAL);
                else if (i > coord) setRowPalette(i, colorBR);
                else                setRowPalette(i, colorOL);
            }
        } else {
            if (coord > 19) coord = 19;
            for (int i = 0; i < 20; i++) {
                if      (i < coord) setColumnPalette(i, colorAL);
                else if (i > coord) setColumnPalette(i, colorBR);
                else                setColumnPalette(i, colorOL);
            }
        }
    }

    // =========================================================================
    // ATTR_CHR (0x07)
    // =========================================================================

    protected void cmdAttributeCharacter() {
        int startH   = packet[1] & 0x1F;
        int startV   = packet[2] & 0x1F;
        int nDataSet = readPacketWord(3) & 0xFFFF;
        int style    = packet[5] & 0x01;

        if (startH > 19) startH = 19;
        if (startV > 17) startV = 17;

        int fromOffset = 6;
        int s = 6;
        int v = (fromOffset < packet.length) ? (packet[fromOffset++] & 0xFF) : 0;

        if (style != 0) {
            while (nDataSet > 0) {
                if (startH < 20 && startV < 18)
                    atf[startV * 20 + startH] = (byte)((v >> s) & 0x03);
                startV++;
                if (startV == 18) {
                    startV = 0;
                    startH++;
                    if (startH == 20) break;
                }
                if (s > 0) {
                    s -= 2;
                } else {
                    s = 6;
                    if (fromOffset < packet.length)
                        v = packet[fromOffset++] & 0xFF;
                    nDataSet--;
                }
            }
        } else {
            while (nDataSet > 0) {
                if (startH < 20 && startV < 18)
                    atf[startV * 20 + startH] = (byte)((v >> s) & 0x03);
                startH++;
                if (startH == 20) {
                    startH = 0;
                    startV++;
                    if (startV == 18) break;
                }
                if (s > 0) {
                    s -= 2;
                } else {
                    s = 6;
                    if (fromOffset < packet.length)
                        v = packet[fromOffset++] & 0xFF;
                    nDataSet--;
                }
            }
        }
    }

    // =========================================================================
    // MLT_REQ (0x11)
    //
    // KRITISCH: nextController=0x0E wenn Multiplayer aktiviert.
    // Das Spiel liest nach MLT_REQ den Controller-ID. Mit 0x0E (nicht 0x0F)
    // erkennt es den SGB korrekt und sendet danach Palette-Kommandos.
    // =========================================================================

    protected void cmdMultiRequest() {
        if ((packet[1] & 0x01) != 0) {
            multiplayer    = 1;
            fourPlayers    = ((packet[1] & 0x02) != 0) ? 1 : 0;
            // 0x0E = Controller 1 von 2 (SGB erkannt!)
            // 0x0F würde bedeuten: kein Multiplayer / kein SGB
            nextController = 0x0E;
        } else {
            multiplayer    = 0;
            fourPlayers    = 0;
            nextController = 0x0F;
        }
        System.out.println("[SGB] MLT_REQ: multiplayer=" + multiplayer
                         + " 4players=" + fourPlayers
                         + " nextCtrl=0x" + Integer.toHexString(nextController));
    }

        // =========================================================================
    // PCT_TRN (0x14): Border-Grafik und Paletten laden + Border rendern
    // =========================================================================

    protected void cmdPicture() {
        renderScreenToBuffer();
        System.arraycopy(screenBuffer, 0, borderMap, 0, 2048);

        // Border-Paletten: ab Index 64 in sgbPalette (Paletten 4-7 für Border)
        // Format: 16 Paletten à 16 Farben à 2 Bytes (BGR555)
        // Im Screen-Buffer liegen sie nach den 2048 Border-Map-Bytes
        for (int i = 0; i < 64; i++) {
            int lo = screenBuffer[2048 + i * 2]     & 0xFF;
            int hi = screenBuffer[2048 + i * 2 + 1] & 0xFF;
            if (64 + i < sgbPalette.length) {
                sgbPalette[64 + i] = lo | (hi << 8);
            }
        }
        cgbSupport |= 4;

        // Border sofort in framePixels rendern
        borderDirty = true;
    }

    // =========================================================================
    // CHR_TRN (0x13): Tile-Grafik laden + Border neu rendern falls komplett
    // =========================================================================

    protected void cmdChrTransfer() {
        renderScreenToBuffer();
        int address = (packet[1] & 0x01) * (128 * 32);
        if ((packet[1] & 0x01) != 0) cgbSupport |= 2;
        else                          cgbSupport |= 1;
        System.arraycopy(screenBuffer, 0, borderChar, address, 128 * 32);
        borderDirty = true;
    }

    // =========================================================================
    // ATRC_EN (0x15)
    // =========================================================================

    protected void cmdSetATFList() {
        renderScreenToBuffer();
        int fromOffset = 0;
        int toOffset   = 0;
        for (int i = 0; i < 45; i++) {
            for (int j = 0; j < 90; j++) {
                int vByte = screenBuffer[fromOffset++] & 0xFF;
                int s = 6;
                for (int k = 0; k < 4; k++) {
                    if (toOffset < atfList.length)
                        atfList[toOffset++] = (byte)((vByte >> s) & 0x03);
                    s -= 2;
                }
            }
        }
    }

    // =========================================================================
    // FORCE_BLK (0x16) / ATF aus Liste setzen
    // =========================================================================

    protected void cmdSetATF(int n) {
        if (n < 0)  n = 0;
        if (n > 44) n = 44;
        System.arraycopy(atfList, n * 20 * 18, atf, 0, 20 * 18);
        if ((packet[1] & 0x40) != 0) sgbMask = 0;
    }

    // =========================================================================
    // MASK_EN (0x17)
    // =========================================================================

    protected void cmdMaskEnable() {
        sgbMask = packet[1] & 0x03;
    }

    // =========================================================================
    // Hilfsfunktionen
    // =========================================================================

    protected void setColumnPalette(int col, int p) {
        if (col > 19) col = 19;
        p &= 3;
        for (int y = 0; y < 18; y++) atf[y * 20 + col] = (byte)p;
    }

    protected void setRowPalette(int row, int p) {
        if (row > 17) row = 17;
        p &= 3;
        for (int x = 0; x < 20; x++) atf[row * 20 + x] = (byte)p;
    }

    protected int readPacketWord(int byteOffset) {
        if (byteOffset + 1 >= packet.length) return 0;
        return (packet[byteOffset] & 0xFF) | ((packet[byteOffset + 1] & 0xFF) << 8);
    }

    // =========================================================================
    // Screen-Buffer aus VRAM lesen
    // =========================================================================

    protected void renderScreenToBuffer() {
        if (ppu == null) return;

        int mapAddress;
        if ((ppu.getLCDC() & 0x08) != 0) mapAddress = 0x1C00;
        else                              mapAddress = 0x1800;

        int     patternAddress;
        boolean signedMode;
        if ((ppu.getLCDC() & 0x10) != 0) {
            patternAddress = 0x0000;
            signedMode     = false;
        } else {
            patternAddress = 0x0800;
            signedMode     = true;
        }

        int toOffset = 0;
        for (int i = 0; i < 13; i++) {
            for (int j = 0; j < 20; j++) {
                int tileNum = ppu.readVRAM(mapAddress) & 0xFF;
                mapAddress++;
                if (signedMode) {
                    if (tileNum < 128) tileNum += 128;
                    else               tileNum -= 128;
                }
                for (int k = 0; k < 16; k++) {
                    if (toOffset < screenBuffer.length)
                        screenBuffer[toOffset++] =
                            (byte) ppu.readVRAM(patternAddress + tileNum * 16 + k);
                }
            }
            mapAddress += 12;
        }
    }

    // =========================================================================
    // Farb-Abfrage für PPU-Rendering
    // =========================================================================

    public int getSGBColor(int x, int y, int colorIndex) {
        int tx = Math.min(x >> 3, 19);
        int ty = Math.min(y >> 3, 17);
        int paletteNum = atf[ty * 20 + tx] & 0x03;

        int c = (colorIndex == 0) ? sgbPalette[0]
                                  : sgbPalette[paletteNum * 4 + colorIndex];
        return bgr555ToArgb(c);
    }

    public int getSGBSpriteColor(int x, int y, int colorIndex) {
        int tx = Math.min(x >> 3, 19);
        int ty = Math.min(y >> 3, 17);
        int paletteNum = atf[ty * 20 + tx] & 0x03;

        int c = (colorIndex == 0) ? sgbPalette[0]
                                  : sgbPalette[paletteNum * 4 + colorIndex];
        return bgr555ToArgb(c);
    }

    // =========================================================================
    // BGR555 ? ARGB
    // =========================================================================

    public static int bgr555ToArgb(int bgr555) {
        int r = (bgr555)       & 0x1F;
        int g = (bgr555 >>  5) & 0x1F;
        int b = (bgr555 >> 10) & 0x1F;
        r = (r << 3) | (r >> 2);
        g = (g << 3) | (g >> 2);
        b = (b << 3) | (b >> 2);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    // =========================================================================
    // Getter / Setter
    // =========================================================================

    public int  getSgbMask()                { return sgbMask; }
    public void setSgbMask(int m)           { sgbMask = m; }
    public int  getMultiplayer()            { return multiplayer; }
    public int  getNextController()         { return nextController; }
    public int  getReadingController()      { return readingController; }
    public void setReadingController(int v) { readingController = v; }
    public int  getFourPlayers()            { return fourPlayers; }

    public int getATF(int tx, int ty) {
        if (tx < 0 || tx >= 20 || ty < 0 || ty >= 18) return 0;
        return atf[ty * 20 + tx] & 0x03;
    }

    public int[] getSGBPaletteARGB() {
        int[] result = new int[16];
        for (int i = 0; i < 16; i++) result[i] = bgr555ToArgb(sgbPalette[i]);
        return result;
    }
}