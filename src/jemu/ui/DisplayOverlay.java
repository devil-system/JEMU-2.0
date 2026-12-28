/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Provides Display Overlay behavior in the emulator user interface.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

public class DisplayOverlay extends DisplayOverlayFonts {

    public enum FontStyle {
        CLASSIC,
        MODERN,
        RETRO,
        NOSTROMO,
        NEUTRAL,
        C64,
        PET,
        VIC,
        CPC,
        SPECTRUM
    }

    private static final int[] PALETTE = {
        0x000000, 0xFFFFFF, 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0x222222, 0x444444, 0x00FFFF,
        0xFF00FF, 0xFF8800, 0x88FF00, 0x0088FF, 0xFF88FF, 0x888888, 0xCCCCCC
    };
    private int textColorIndex = 1;
    private int bgColorIndex = 6;
    private int borderColorIndex = 14;
    private String overlayMessage = null;
    private int overlayX = 0;
    private int overlayY = 0;
    private int overlayAlpha = 255;
    private int overlayFramesRemaining = 0;
    private boolean showBackground = true;
    private boolean showBorder = true;
    private int pixelScale = 1;
    private static final int MESSAGE_DISPLAY_FRAMES = 300;
    private String infoMessage = null;
    private int infoY = 0;
    private int infoFramesRemaining = 0;
    private static final int INFO_DISPLAY_FRAMES = 300;
    private String textMessage = null;
    private int textX = 0;
    private int textY = 0;
    private int textAlpha = 255;
    private int textFramesRemaining = 0;
    private static final int TEXT_DISPLAY_FRAMES = 300;
    private String errorMessage = null;
    private int errorX = 0;
    private int errorY = 0;
    private int errorAlpha = 255;
    private int errorFramesRemaining = 0;
    private static final int ERROR_DISPLAY_FRAMES = 300;
    private static int ERROR_BG_COLOR = 0xFF0000;
    private static int ERROR_TEXT_COLOR = 0xFFFFFF;
    private static int ERROR_BORDER_COLOR = 0x800000;
    private static final long IMAGE_DISPLAY_NANOS = 3_000_000_000L;

    private static final class ImageOverlay {
        final int width, height;
        final int[] argb;
        final boolean opaque;
        final long expiresAt;

        ImageOverlay(java.awt.image.BufferedImage image) {
            width = image.getWidth();
            height = image.getHeight();
            argb = image.getRGB(0, 0, width, height, null, 0, width);
            boolean solid = true;
            for (int pixel : argb)
                if ((pixel >>> 24) != 255) {
                    solid = false;
                    break;
                }
            opaque = solid;
            expiresAt = System.nanoTime() + IMAGE_DISPLAY_NANOS;
        }
    }

    private volatile ImageOverlay overlayImage = null;
    private FontStyle fontStyle = FontStyle.C64;
    private int[] pixels = null;
    private int bufferWidth = 0;
    private int bufferHeight = 0;

    public DisplayOverlay() {}

    public void setBuffer(int[] pixels, int width, int height) {
        this.pixels = pixels;
        this.bufferWidth = width;
        this.bufferHeight = height;
    }

    public void showMessage(int x, int y, String message) {
        showMessage(x, y, message, 255);
    }

    public void showMessage(int x, int y, String message, int alpha) {
        showMessage(x, y, message, alpha, MESSAGE_DISPLAY_FRAMES);
    }

    public void showMessage(int x, int y, String message, int alpha, int frames) {
        this.overlayMessage = message.toUpperCase();
        this.overlayX = x;
        this.overlayY = y;
        this.overlayAlpha = clamp(alpha, 0, 255);
        this.overlayFramesRemaining = frames;
    }

    public void showText(int x, int y, String text) {
        showText(x, y, text, 255);
    }

    public void showText(int x, int y, String text, int alpha) {
        showText(x, y, text, alpha, TEXT_DISPLAY_FRAMES);
    }

    public void showText(int x, int y, String text, int alpha, int frames) {
        this.textMessage = text.toUpperCase();
        this.textX = x;
        this.textY = y;
        this.textAlpha = clamp(alpha, 0, 255);
        this.textFramesRemaining = frames;
    }

    public void clearText() {
        textMessage = null;
        textFramesRemaining = 0;
    }

    public boolean hasActiveText() {
        return textMessage != null && textFramesRemaining > 0;
    }

    public void showError(int x, int y, String message) {
        showError(x, y, message, 255);
    }

    public void showError(int x, int y, String message, int alpha) {
        showError(x, y, message, alpha, ERROR_DISPLAY_FRAMES);
    }

    public void showError(int x, int y, String message, int alpha, int frames) {
        this.errorMessage = message.toUpperCase();
        this.errorX = x;
        this.errorY = y;
        this.errorAlpha = clamp(alpha, 0, 255);
        this.errorFramesRemaining = frames;
    }

    public void clearError() {
        errorMessage = null;
        errorFramesRemaining = 0;
    }

    public boolean hasActiveError() {
        return errorMessage != null && errorFramesRemaining > 0;
    }

    public void clearMessage() {
        overlayMessage = null;
        overlayFramesRemaining = 0;
    }

    public boolean hasActiveMessage() {
        return overlayMessage != null && overlayFramesRemaining > 0;
    }

    public void showInfo(int y, String message) {
        showInfo(y, message, INFO_DISPLAY_FRAMES);
    }

    public void showInfo(int y, String message, int frames) {
        this.infoMessage = message.toUpperCase();
        this.infoY = y;
        this.infoFramesRemaining = frames;
    }

    public void clearInfo() {
        infoMessage = null;
        infoFramesRemaining = 0;
        overlayImage = null;
    }

    public boolean hasActiveInfo() {
        return infoMessage != null && infoFramesRemaining > 0;
    }

    public void showImage(String name) {
        System.out.println(name);
        name = name.toLowerCase();
        name = name.replace("crtc0", "");
        name = name.replace("464a", "464");
        name = name.replace("plus128", "plus");
        name = name.replace("4000128", "4000");
        name = name.toUpperCase();
        //        System.exit(0);
        if (name.toLowerCase().startsWith("pet")) {
            name = "PET";
        } else if (name.toLowerCase().contains("msx2")) {
            name = "MSX2";
        } else if (name.toLowerCase().contains("genesis")) {
            name = "GENESIS";
        } else if (name.toLowerCase().contains("pc486")) {
            name = "PC486";
        } else if (name.toLowerCase().contains("oric1")) {
            name = "ORIC";
        } else if (name.toLowerCase().contains("oric")) {
            name = "ATMOS";
        } else if (name.toLowerCase().startsWith("vic20")) {
            name = "VIC20";
        } else if (name.toLowerCase().startsWith("snes") && name.toLowerCase().contains("low")) {
            name = "SNESLOW";
        } else if (name.toLowerCase().startsWith("snes")) {
            name = "SNES";
        } else if (name.toLowerCase().startsWith("nes")) {
            name = "NES";
        } else if (name.toLowerCase().startsWith("segamaster")) {
            name = "SEGAMASTER";
        } else if (name.toLowerCase().startsWith("vz200")) {
            name = "VZ200";
        } else if (name.toLowerCase().startsWith("vz300")) {
            name = "VZ300";
        } else if (name.toLowerCase().startsWith("vz300")) {
            name = "VZ300";
        } else if (name.toLowerCase().startsWith("amiga12")) {
            name = "A1200";
        } else if (name.toLowerCase().startsWith("amiga")) {
            name = "A500";
        } else if (name.toLowerCase().startsWith("c128")) {
            name = "C128";
        }
        String filename = name.endsWith(".png") ? name : name + ".png";
        boolean found = false;
        for (String img : COMPUTER_IMAGES) {
            if (img.equalsIgnoreCase(filename)) {
                found = true;
                filename = img;
                break;
            }
        }
        if (!found) {
            System.out.println("showImage: '" + filename + "' not in COMPUTER_IMAGES list");
            overlayImage = null;
            return;
        }
        try {
            String path = "/jemu/ui/images/" + filename;
            java.io.InputStream is = DisplayOverlay.class.getResourceAsStream(path);
            if (is == null) {
                System.out.println("showImage: Resource not found: " + path);
                overlayImage = null;
                return;
            }
            java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(is);
            overlayImage = image == null ? null : new ImageOverlay(image);
            is.close();
            System.out.println(
                    "showImage: Loaded "
                            + path
                            + " ("
                            + image.getWidth()
                            + "x"
                            + image.getHeight()
                            + ")");
        } catch (Exception e) {
            System.out.println("showImage: Error loading " + filename + ": " + e.getMessage());
            overlayImage = null;
        }
    }

    public void clearImage() {
        overlayImage = null;
    }

    public boolean hasActiveImage() {
        ImageOverlay image = overlayImage;
        return image != null && System.nanoTime() < image.expiresAt;
    }

    public void setFontStyle(FontStyle style) {
        this.fontStyle = style;
    }

    public FontStyle getFontStyle() {
        return fontStyle;
    }

    public void setShowBackground(boolean show) {
        this.showBackground = show;
    }

    public void setShowBorder(boolean show) {
        this.showBorder = show;
    }

    public void setPixelScale(int scale) {
        this.pixelScale = Math.max(1, scale);
    }

    public int getPixelScale() {
        return pixelScale;
    }

    private int customTextColor = -1;
    private int customBgColor = -1;
    private int customBorderColor = -1;

    public void setTextColor(int rgb) {
        customTextColor = rgb & 0xFFFFFF;
    }

    public void setBackgroundColor(int rgb) {
        customBgColor = rgb & 0xFFFFFF;
    }

    public void setBorderColor(int rgb) {
        customBorderColor = rgb & 0xFFFFFF;
    }

    public void resetColors() {
        customTextColor = -1;
        customBgColor = -1;
        customBorderColor = -1;
    }

    public void render() {
        if (pixels == null) {
            return;
        }
        if (overlayMessage != null && overlayFramesRemaining > 0) {
            renderOverlayMessage();
            overlayFramesRemaining--;
            if (overlayFramesRemaining <= 0) {
                overlayMessage = null;
            }
        } else {
            overlayMessage = null;
        }
        if (textMessage != null && textFramesRemaining > 0) {
            renderTextMessage();
            textFramesRemaining--;
            if (textFramesRemaining <= 0) {
                textMessage = null;
            }
        } else {
            textMessage = null;
        }
        if (errorMessage != null && errorFramesRemaining > 0) {
            renderErrorMessage();
            errorFramesRemaining--;
            if (errorFramesRemaining <= 0) {
                errorMessage = null;
                this.resetErrorColors();
            }
        } else {
            errorMessage = null;
        }
        ImageOverlay image = overlayImage;
        if (image != null) {
            if (System.nanoTime() < image.expiresAt) renderCenteredImage(image);
            else if (overlayImage == image) overlayImage = null;
        }
        if (infoMessage != null && infoFramesRemaining > 0) {
            renderInfoMessage();
            infoFramesRemaining--;
            if (infoFramesRemaining <= 0) {
                infoMessage = null;
            }
        } else {
            infoMessage = null;
        }
    }

    private void renderOverlayMessage() {
        int[][] font = getActiveFont();
        int charW = 8 * pixelScale;
        int charH = 8 * pixelScale;
        int lineHeight = charH + pixelScale;
        String[] lines = overlayMessage.split("\n", -1);
        int maxLineLen = 0;
        for (String line : lines) {
            if (line.length() > maxLineLen) {
                maxLineLen = line.length();
            }
        }
        int totalW = maxLineLen * charW;
        int totalH = lines.length * lineHeight - pixelScale;
        int alpha = overlayAlpha;
        int textColor = (customTextColor >= 0) ? customTextColor : PALETTE[textColorIndex];
        int bgColor = (customBgColor >= 0) ? customBgColor : PALETTE[bgColorIndex];
        int borderColRGB = (customBorderColor >= 0) ? customBorderColor : PALETTE[borderColorIndex];
        int pad = 2 * pixelScale;
        if (showBackground || showBorder) {
            int x0 = overlayX - pad;
            int y0 = overlayY - pad;
            int x1 = overlayX + totalW + pad;
            int y1 = overlayY + totalH + pad;
            for (int py = y0 - pixelScale; py <= y1; py++) {
                if (py < 0 || py >= bufferHeight) {
                    continue;
                }
                int rowStart = py * bufferWidth;
                for (int px = x0 - pixelScale; px <= x1; px++) {
                    if (px < 0 || px >= bufferWidth) {
                        continue;
                    }
                    boolean inBorder =
                            (py == y0 - pixelScale
                                    || py == y1
                                    || px == x0 - pixelScale
                                    || px == x1);
                    boolean inBg = (px >= x0 && px < x1 && py >= y0 && py < y1);
                    if (showBorder && inBorder) {
                        pixels[rowStart + px] =
                                blendPixel(pixels[rowStart + px], borderColRGB, alpha);
                    } else if (showBackground && inBg) {
                        pixels[rowStart + px] = blendPixel(pixels[rowStart + px], bgColor, alpha);
                    }
                }
            }
        }
        int currentY = overlayY;
        for (String line : lines) {
            for (int ci = 0; ci < line.length(); ci++) {
                char ch = line.charAt(ci);
                int fontIndex = ch - 32;
                if (fontIndex < 0 || fontIndex >= font.length) {
                    fontIndex = 0;
                }
                int[] glyph = font[fontIndex];
                for (int row = 0; row < 8; row++) {
                    int bits = glyph[row];
                    for (int col = 0; col < 8; col++) {
                        if ((bits & (0x80 >> col)) == 0) {
                            continue;
                        }
                        for (int sy = 0; sy < pixelScale; sy++) {
                            int screenY = currentY + row * pixelScale + sy;
                            if (screenY < 0 || screenY >= bufferHeight) {
                                continue;
                            }
                            int rowStart = screenY * bufferWidth;
                            for (int sx = 0; sx < pixelScale; sx++) {
                                int screenX = overlayX + ci * charW + col * pixelScale + sx;
                                if (screenX < 0 || screenX >= bufferWidth) {
                                    continue;
                                }
                                pixels[rowStart + screenX] =
                                        blendPixel(pixels[rowStart + screenX], textColor, alpha);
                            }
                        }
                    }
                }
            }
            currentY += lineHeight;
        }
    }

    private void renderInfoMessage() {
        if (bufferWidth <= 0) {
            return;
        }
        int[][] font = getActiveFont();
        int charW = 8 * pixelScale;
        int charH = 8 * pixelScale;
        int lineHeight = charH + pixelScale;
        int alpha = 255;
        int textColor = (customTextColor >= 0) ? customTextColor : PALETTE[textColorIndex];
        int bgColor = (customBgColor >= 0) ? customBgColor : PALETTE[bgColorIndex];
        int borderColRGB = (customBorderColor >= 0) ? customBorderColor : PALETTE[borderColorIndex];
        String[] lines = infoMessage.split("\n", -1);
        int maxLineLen = 0;
        for (String line : lines) {
            if (line.length() > maxLineLen) {
                maxLineLen = line.length();
            }
        }
        int totalW = maxLineLen * charW;
        int totalH = lines.length * lineHeight - pixelScale;
        int baseX = (bufferWidth - totalW) / 2;
        int baseY = infoY;
        int pad = 2 * pixelScale;
        if (showBackground || showBorder) {
            int x0 = baseX - pad;
            int y0 = baseY - pad;
            int x1 = baseX + totalW + pad;
            int y1 = baseY + totalH + pad;
            for (int py = y0 - pixelScale; py <= y1; py++) {
                if (py < 0 || py >= bufferHeight) {
                    continue;
                }
                int rowStart = py * bufferWidth;
                for (int px = x0 - pixelScale; px <= x1; px++) {
                    if (px < 0 || px >= bufferWidth) {
                        continue;
                    }
                    boolean inBorder =
                            (py == y0 - pixelScale
                                    || py == y1
                                    || px == x0 - pixelScale
                                    || px == x1);
                    boolean inBg = (px >= x0 && px < x1 && py >= y0 && py < y1);
                    if (showBorder && inBorder) {
                        pixels[rowStart + px] =
                                blendPixel(pixels[rowStart + px], borderColRGB, alpha);
                    } else if (showBackground && inBg) {
                        pixels[rowStart + px] = blendPixel(pixels[rowStart + px], bgColor, alpha);
                    }
                }
            }
        }
        int currentY = baseY;
        for (String line : lines) {
            int linePixelWidth = charW * line.length();
            int lineStartX = (bufferWidth - linePixelWidth) / 2;
            for (int ci = 0; ci < line.length(); ci++) {
                char ch = line.charAt(ci);
                int fontIndex = ch - 32;
                if (fontIndex < 0 || fontIndex >= font.length) {
                    fontIndex = 0;
                }
                int[] glyph = font[fontIndex];
                int charBaseX = lineStartX + ci * charW;
                for (int row = 0; row < 8; row++) {
                    int bits = glyph[row];
                    for (int col = 0; col < 8; col++) {
                        if ((bits & (0x80 >> col)) == 0) {
                            continue;
                        }
                        for (int sy = 0; sy < pixelScale; sy++) {
                            int screenY = currentY + row * pixelScale + sy;
                            if (screenY < 0 || screenY >= bufferHeight) {
                                continue;
                            }
                            int rowStart = screenY * bufferWidth;
                            for (int sx = 0; sx < pixelScale; sx++) {
                                int screenX = charBaseX + col * pixelScale + sx;
                                if (screenX < 0 || screenX >= bufferWidth) {
                                    continue;
                                }
                                pixels[rowStart + screenX] =
                                        blendPixel(pixels[rowStart + screenX], textColor, alpha);
                            }
                        }
                    }
                }
            }
            currentY += lineHeight;
        }
    }

    private void renderTextMessage() {
        int[][] font = getActiveFont();
        int charW = 8 * pixelScale;
        int charH = 8 * pixelScale;
        int lineHeight = charH + pixelScale;
        String[] lines = textMessage.split("\n", -1);
        int maxLineLen = 0;
        for (String line : lines) {
            if (line.length() > maxLineLen) {
                maxLineLen = line.length();
            }
        }
        int totalW = maxLineLen * charW;
        int totalH = lines.length * lineHeight - pixelScale;
        int alpha = textAlpha;
        int textColor = (customTextColor >= 0) ? customTextColor : PALETTE[textColorIndex];
        int bgColor = (customBgColor >= 0) ? customBgColor : PALETTE[bgColorIndex];
        int borderColRGB = (customBorderColor >= 0) ? customBorderColor : PALETTE[borderColorIndex];
        int pad = 2 * pixelScale;
        if (showBackground || showBorder) {
            int x0 = textX - pad;
            int y0 = textY - pad;
            int x1 = textX + totalW + pad;
            int y1 = textY + totalH + pad;
            for (int py = y0 - pixelScale; py <= y1; py++) {
                if (py < 0 || py >= bufferHeight) {
                    continue;
                }
                int rowStart = py * bufferWidth;
                for (int px = x0 - pixelScale; px <= x1; px++) {
                    if (px < 0 || px >= bufferWidth) {
                        continue;
                    }
                    boolean inBorder =
                            (py == y0 - pixelScale
                                    || py == y1
                                    || px == x0 - pixelScale
                                    || px == x1);
                    boolean inBg = (px >= x0 && px < x1 && py >= y0 && py < y1);
                    if (showBorder && inBorder) {
                        pixels[rowStart + px] =
                                blendPixel(pixels[rowStart + px], borderColRGB, alpha);
                    } else if (showBackground && inBg) {
                        pixels[rowStart + px] = blendPixel(pixels[rowStart + px], bgColor, alpha);
                    }
                }
            }
        }
        int currentY = textY;
        for (String line : lines) {
            for (int ci = 0; ci < line.length(); ci++) {
                char ch = line.charAt(ci);
                int fontIndex = ch - 32;
                if (fontIndex < 0 || fontIndex >= font.length) {
                    fontIndex = 0;
                }
                int[] glyph = font[fontIndex];
                for (int row = 0; row < 8; row++) {
                    int bits = glyph[row];
                    for (int col = 0; col < 8; col++) {
                        if ((bits & (0x80 >> col)) == 0) {
                            continue;
                        }
                        for (int sy = 0; sy < pixelScale; sy++) {
                            int screenY = currentY + row * pixelScale + sy;
                            if (screenY < 0 || screenY >= bufferHeight) {
                                continue;
                            }
                            int rowStart = screenY * bufferWidth;
                            for (int sx = 0; sx < pixelScale; sx++) {
                                int screenX = textX + ci * charW + col * pixelScale + sx;
                                if (screenX < 0 || screenX >= bufferWidth) {
                                    continue;
                                }
                                pixels[rowStart + screenX] =
                                        blendPixel(pixels[rowStart + screenX], textColor, alpha);
                            }
                        }
                    }
                }
            }
            currentY += lineHeight;
        }
    }

    public void resetErrorColors() {
        if (storedErrorBack >= 0) {
            ERROR_BG_COLOR = storedErrorBack;
            ERROR_TEXT_COLOR = storedErrorText;
            ERROR_BORDER_COLOR = storedErrorBorder;
        }
    }

    int storedErrorBack = -1, storedErrorText = -1, storedErrorBorder = -1;

    public void setErrorColor(int back, int text, int border) {
        if (storedErrorBack == -1) {
            storedErrorBack = ERROR_BG_COLOR;
            storedErrorText = ERROR_TEXT_COLOR;
            storedErrorBorder = ERROR_BORDER_COLOR;
        }
        ERROR_BG_COLOR = back;
        ERROR_TEXT_COLOR = text;
        ERROR_BORDER_COLOR = border;
    }

    private void renderErrorMessage() {
        int[][] font = getActiveFont();
        int charW = 8 * pixelScale;
        int charH = 8 * pixelScale;
        int lineHeight = charH + pixelScale;
        String[] lines = errorMessage.split("\n", -1);
        int maxLineLen = 0;
        for (String line : lines) {
            if (line.length() > maxLineLen) {
                maxLineLen = line.length();
            }
        }
        int totalW = maxLineLen * charW;
        int totalH = lines.length * lineHeight - pixelScale;
        int alpha = errorAlpha;
        int textColor = ERROR_TEXT_COLOR;
        int bgColor = ERROR_BG_COLOR;
        int borderColRGB = ERROR_BORDER_COLOR;
        int pad = 2 * pixelScale;
        if (showBackground || showBorder) {
            int x0 = errorX - pad;
            int y0 = errorY - pad;
            int x1 = errorX + totalW + pad;
            int y1 = errorY + totalH + pad;
            for (int py = y0 - pixelScale; py <= y1; py++) {
                if (py < 0 || py >= bufferHeight) {
                    continue;
                }
                int rowStart = py * bufferWidth;
                for (int px = x0 - pixelScale; px <= x1; px++) {
                    if (px < 0 || px >= bufferWidth) {
                        continue;
                    }
                    boolean inBorder =
                            (py == y0 - pixelScale
                                    || py == y1
                                    || px == x0 - pixelScale
                                    || px == x1);
                    boolean inBg = (px >= x0 && px < x1 && py >= y0 && py < y1);
                    if (showBorder && inBorder) {
                        pixels[rowStart + px] =
                                blendPixel(pixels[rowStart + px], borderColRGB, alpha);
                    } else if (showBackground && inBg) {
                        pixels[rowStart + px] = blendPixel(pixels[rowStart + px], bgColor, alpha);
                    }
                }
            }
        }
        int currentY = errorY;
        for (String line : lines) {
            for (int ci = 0; ci < line.length(); ci++) {
                char ch = line.charAt(ci);
                int fontIndex = ch - 32;
                if (fontIndex < 0 || fontIndex >= font.length) {
                    fontIndex = 0;
                }
                int[] glyph = font[fontIndex];
                for (int row = 0; row < 8; row++) {
                    int bits = glyph[row];
                    for (int col = 0; col < 8; col++) {
                        if ((bits & (0x80 >> col)) == 0) {
                            continue;
                        }
                        for (int sy = 0; sy < pixelScale; sy++) {
                            int screenY = currentY + row * pixelScale + sy;
                            if (screenY < 0 || screenY >= bufferHeight) {
                                continue;
                            }
                            int rowStart = screenY * bufferWidth;
                            for (int sx = 0; sx < pixelScale; sx++) {
                                int screenX = errorX + ci * charW + col * pixelScale + sx;
                                if (screenX < 0 || screenX >= bufferWidth) {
                                    continue;
                                }
                                pixels[rowStart + screenX] =
                                        blendPixel(pixels[rowStart + screenX], textColor, alpha);
                            }
                        }
                    }
                }
            }
            currentY += lineHeight;
        }
    }

    private void renderCenteredImage(ImageOverlay image) {
        if (bufferWidth <= 0 || bufferHeight <= 0) return;
        int startX = (bufferWidth - image.width) / 2;
        int startY = (bufferHeight - image.height) / 2;
        int left = Math.max(0, startX), right = Math.min(bufferWidth, startX + image.width);
        int top = Math.max(0, startY), bottom = Math.min(bufferHeight, startY + image.height);
        if (right <= left || bottom <= top) return;
        int count = right - left;
        for (int y = top; y < bottom; y++) {
            int source = (y - startY) * image.width + left - startX;
            int dest = y * bufferWidth + left;
            if (image.opaque) {
                System.arraycopy(image.argb, source, pixels, dest, count);
            } else {
                for (int x = 0; x < count; x++) {
                    int argb = image.argb[source + x], alpha = argb >>> 24;
                    if (alpha == 255) pixels[dest + x] = argb;
                    else if (alpha != 0)
                        pixels[dest + x] = blendPixel(pixels[dest + x], argb & 0xFFFFFF, alpha);
                }
            }
        }
    }

    private int[][] getActiveFont() {
        switch (fontStyle) {
            case MODERN:
                return FONT_MODERN;
            case RETRO:
                return FONT_RETRO;
            case NOSTROMO:
                return FONT_NOSTROMO;
            case NEUTRAL:
                return FONT_NEUTRAL;
            case C64:
                return FONT_C64;
            case PET:
                return FONT_PET;
            case VIC:
                return FONT_VIC;
            case CPC:
                return FONT_CPC;
            case SPECTRUM:
                return FONT_SPECTRUM;
            case CLASSIC:
            default:
                return FONT_CLASSIC;
        }
    }

    private static int blendPixel(int background, int foreground, int alpha) {
        if (alpha >= 255) {
            return foreground | 0xFF000000;
        }
        if (alpha <= 0) {
            return background;
        }
        int bR = (background >> 16) & 0xFF;
        int bG = (background >> 8) & 0xFF;
        int bB = background & 0xFF;
        int fR = (foreground >> 16) & 0xFF;
        int fG = (foreground >> 8) & 0xFF;
        int fB = foreground & 0xFF;
        int inv = 255 - alpha;
        int rR = (fR * alpha + bR * inv) >> 8;
        int rG = (fG * alpha + bG * inv) >> 8;
        int rB = (fB * alpha + bB * inv) >> 8;
        return 0xFF000000 | (rR << 16) | (rG << 8) | rB;
    }

    private static int clamp(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }

    private static final int[][] FONT_CLASSIC = buildFontClassic();
    private static final int[][] FONT_MODERN = buildFontModern();
    private static final int[][] FONT_RETRO = buildFontRetro();
    private static final int[][] FONT_NOSTROMO = buildFontNostromo();
    private static final int[][] FONT_NEUTRAL = buildFontNeutral();
    private static final int[][] FONT_C64 = buildFontC64();
    private static final int[][] FONT_PET = buildFontPET();
    private static final int[][] FONT_VIC = buildFontPET();
    private static final int[][] FONT_CPC = buildFontCPC();
    private static final int[][] FONT_SPECTRUM = buildFontSpectrum();

    private static final String[] COMPUTER_IMAGES = {
        "TI99.png",
        "ELECTRON.png",
        "A520EX.png",
        "SG1000.png",
        "COCO1.png",
        "COCO2.png",
        "COCO3.png",
        "PC486.png",
        "GENESIS.png",
        "AST.png",
        "AQUARIUS.png",
        "ATMOS.png",
        "INTELLIVISION.png",
        "ORIC.png",
        "ATARI2600.png",
        "N64.png",
        "BBC-B.png",
        "GX4000.png",
        "464PLUS.png",
        "CPC464.png",
        "CPC464A.png",
        "CPC664.png",
        "CPC6128.png",
        "6128PLUS.png",
        "IIE.png",
        "IIEDRIVE.png",
        "AXL.png",
        "A500.png",
        "A1200.png",
        "C128.png",
        "PET.png",
        "VIC20.png",
        "C64.png",
        "SX64.png",
        "C16.png",
        "PLUS4.png",
        "VZ200.png",
        "VZ300.png",
        "MSX.png",
        "MSX2.png",
        "GB.png",
        "GBA.png",
        "GBC.png",
        "SGB.png",
        "FAMICOM.png",
        "SHARPFAMICOM.png",
        "NES.png",
        "SNES.png",
        "SNESLOW.png",
        "TRS80.png",
        "SEGAGEAR.png",
        "SEGAMASTER.png",
        "ZX80.png",
        "ZX81.png",
        "SPECTRUM48.png",
        "SPECTRUM128.png",
        "SPECTRUM128+3.png",
        "TO8.png"
    };
}
