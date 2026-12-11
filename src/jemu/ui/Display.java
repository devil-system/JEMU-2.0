package jemu.ui;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.Timer;

import jemu.ui.DisplayEffects.PhosphorMode;
import jemu.ui.DisplayOverlay.FontStyle;

public class Display extends JComponent {

    private JScrollPane startupNotice;
    /** Persistent, selectable installation help, independent of emulated frames. */
    public void showStartupNotice(String text) {
        clearStartupNotice();
        JTextArea area = new JTextArea(text);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 15));
        area.setBackground(new Color(18, 22, 30));
        area.setForeground(new Color(235, 239, 245));
        area.setBorder(BorderFactory.createEmptyBorder(18, 20, 18, 20));
        area.setCaretPosition(0);
        startupNotice = new JScrollPane(area);
        startupNotice.setBorder(null);
        add(startupNotice);
        doLayout();
        revalidate();
        repaint();
    }

    public boolean hasStartupNotice() { return startupNotice != null; }

    public void clearStartupNotice() {
        if (startupNotice != null) { remove(startupNotice); startupNotice = null; }
        revalidate();
        repaint();
    }

    @Override public void doLayout() {
        super.doLayout();
        if (startupNotice != null) startupNotice.setBounds(0, 0, getWidth(), getHeight());
    }

    private volatile BufferedImage externalFrame;
    private volatile BufferedImage acceleratedFrame;
    private static final boolean OPENGL_REQUESTED = Boolean.getBoolean("sun.java2d.opengl");
    /** Native expansion display; Java2D scales the complete frame bilinearly. */
    public void setExternalFrame(BufferedImage frame){externalFrame=frame;}
    public int getPointerSourceWidth(){BufferedImage frame=externalFrame;return frame==null?imageWidth:frame.getWidth();}
    public int getPointerSourceHeight(){BufferedImage frame=externalFrame;return frame==null?imageHeight:frame.getHeight();}
    /** On-screen source viewport, for scale-correct relative pointer input. */
    public Dimension getPointerViewportSize(){return new Dimension(imageRect.width,imageRect.height);}
    public Rectangle getPointerViewportBounds(){return fullscreen
            ? new Rectangle(0,0,getWidth(),Math.max(0,getHeight()))
            : new Rectangle(imageRect);}

    JFrame parent;

    public BufferedImage getImage(){
        // This is the front buffer used by paintImage().  "image" is only
        // the unscaled source raster and can remain black when rendering
        // goes through displayPixels/displayImage.
        return displayImage != null ? displayImage : image;
    }
    public void setFrame(JFrame frame) {
        parent = frame;
    }

    public JFrame getFrame() {
        return parent;
    }
    // =====================================================================
    // ===  LOGO-ANZEIGE                                                  ===
    // =====================================================================
    private BufferedImage logoImage = null;
    private long logoDisplayStartTime = 0;
    private static final long LOGO_DISPLAY_DURATION = 30;
    private boolean showingLogo = false;
    private boolean logoShown = false;

    // =====================================================================
    // ===  EFFEKTE (ausgelagert in DisplayEffects)                       ===
    // =====================================================================
    protected final DisplayEffects effects = new DisplayEffects();

    // =====================================================================
    // ===  SONSTIGE KONFIGURATION                                        ===
    // =====================================================================
    public static final int CENTER = 0;

    protected boolean useFakeBorder = false;
    protected boolean useScaledDisplay = false;

    protected final DisplayOverlay overlay = new DisplayOverlay();

    public static final Dimension SCALE_1 = new Dimension(1, 1);
    public static final Dimension SCALE_2 = new Dimension(2, 2);
    public static final Dimension SCALE_3X2 = new Dimension(3, 2);
    public static final Dimension SCALE_1X2 = new Dimension(1, 2);
    public static final Dimension SCALE_2X1 = new Dimension(2, 1);
    public static final Dimension SCALE_2X3 = new Dimension(2, 3);
    public static final Dimension SCALE_3 = new Dimension(3, 3);
    public static final Dimension SCALE_4 = new Dimension(4, 4);
    public static final Dimension SCALE_4X3 = new Dimension(4, 3);
    public static final Dimension SCALE_5X3 = new Dimension(5, 3);
    public static final Dimension SCALE_3X4 = new Dimension(3, 4);
    public static final Dimension SCALE_4X5 = new Dimension(4, 5);

    public static final Dimension DISPLAY_LARGE = new Dimension(780, 580);
    public static final Dimension DISPLAY_NORMAL = new Dimension(390, 290);

    // =====================================================================
    // ===  DOWNSCALE                                                     ===
    // =====================================================================
    protected static final int DOWNSCALE_THRESHOLD = 1024;
    protected int downscaleFactor = 1;
    protected boolean downscaled = false;

    // =====================================================================
    // ===  INTERNE VARIABLEN                                             ===
    // =====================================================================
    protected BufferedImage image;
    protected WritableRaster raster;
    protected int[] pixels;

    protected BufferedImage displayImage;
    protected WritableRaster displayRaster;
    protected int[] displayPixels;
    protected int[] tempBuffer;

    public int imageWidth;
    public int imageHeight;
    protected int scaleWidth, scaleHeight;
    protected Dimension scale = SCALE_1;
    protected Rectangle imageRect = new Rectangle();
    protected Rectangle sourceRect = null;
    protected int imagePos = CENTER;
    protected boolean sameSize;
    protected volatile boolean painted = false;

    protected boolean large = true;
    protected int displayWidth, displayHeight;

    protected boolean stretchToScale = false;
    public int borderColor = 0;

    // === FPS TRACKING ===
    protected long lastFPSTime = 0;
    protected int frameCount = 0;
    protected volatile int currentFPS = 0;
    private volatile int changedFPS;
    private int changedFrameCount;
    private int[] previousFrame;
    private int[] externalFpsPixels;
    private int previousFrameWidth;
    private int previousFrameHeight;
    protected List<FPSListener> fpsListeners = new ArrayList<>();
    protected static final long FPS_UPDATE_INTERVAL_MS = 1000;

    // =====================================================================
    // ===  FULLSCREEN-VARIABLEN                                          ===
    // =====================================================================
    private boolean fullscreen = false;
    private JFrame fullscreenFrame = null;
    private Container originalParent = null;
    private Object originalConstraints = null;
    private int originalIndex = 0;
    private int preFullscreenDisplayWidth;
    private int preFullscreenDisplayHeight;
    private KeyListener fullscreenKeyListener;

    // =====================================================================
    // ===  KONSTRUKTOR                                                   ===
    // =====================================================================
    private CrtProfile crtProfile;

    public Display() {
        crtProfile = CrtProfile.load();
        crtProfile.apply(effects);
        setDoubleBuffered(false);
        enableEvents(AWTEvent.FOCUS_EVENT_MASK);
        setFocusTraversalKeysEnabled(false);
        setRequestFocusEnabled(true);
        updateDisplaySize();
        lastFPSTime = System.currentTimeMillis();
        loadLogo();
        overlay.setFontStyle(DisplayOverlay.FontStyle.NOSTROMO);
        overlay.setBackgroundColor(0x3E31A2);
        overlay.setBorderColor(0x7C70DA);
        overlay.setTextColor(0xffffff);
    }

    public void setErrorColor(int back, int text, int border) {
        overlay.setErrorColor(back, text, border);
    }

    public void setOverlayTextColor(int color) {
        overlay.setTextColor(color);
    }

    public void setOverlayBorderColor(int color) {
        overlay.setBorderColor(color);
    }

    public void setOverlayBackgroundColor(int color) {
        overlay.setBackgroundColor(color);
    }

    public void setOverlayFontStyle(FontStyle style) {
        overlay.setFontStyle(style);
    }

    public void resetColors() {
        overlay.setBackgroundColor(0x3E31A2);
        overlay.setBorderColor(0x7C70DA);
        overlay.setTextColor(0xffffff);
    }

    // =====================================================================
    // ===  LOGO LADEN                                                    ===
    // =====================================================================
    private void loadLogo() {
        try {
            java.io.InputStream logoStream
                    = getClass().getResourceAsStream("newlogo.png");
            if (logoStream != null) {
                logoImage = ImageIO.read(logoStream);
                logoStream.close();
                System.out.println("Logo erfolgreich geladen");
            } else {
                System.out.println("Logo nicht gefunden in: jemu/ui/newlogo.png");
            }
        } catch (IOException e) {
            System.err.println("Fehler beim Laden des Logos: " + e.getMessage());
            logoImage = null;
        }
    }

    private void startLogoDisplay() {
        if (logoImage != null && !logoShown) {
            showingLogo = true;
            logoDisplayStartTime = System.currentTimeMillis();
            logoShown = true;
            Timer logoTimer = new Timer((int) LOGO_DISPLAY_DURATION, e -> {
                showingLogo = false;
                repaint();
            });
            logoTimer.setRepeats(false);
            logoTimer.start();
            repaint();
        }
    }

    private boolean isLogoDisplayExpired() {
        if (!showingLogo) {
            return true;
        }
        long elapsed = System.currentTimeMillis() - logoDisplayStartTime;
        if (elapsed >= LOGO_DISPLAY_DURATION) {
            showingLogo = false;
            return true;
        }
        return false;
    }

    // =====================================================================
    // ===  FULLSCREEN TOGGLE                                             ===
    // =====================================================================
    public void toggleFullscreen() {
        if (fullscreen) {
            exitFullscreen();
        } else {
            enterFullscreen();
        }
    }

    public boolean isFullscreen() {
        return fullscreen;
    }

    private void enterFullscreen() {
        if (fullscreen) {
            return;
        }

        originalParent = getParent();
        if (originalParent == null) {
            return;
        }

        // Index im Parent merken
        Component[] siblings = originalParent.getComponents();
        for (int i = 0; i < siblings.length; i++) {
            if (siblings[i] == this) {
                originalIndex = i;
                break;
            }
        }

        // Layout-Constraints merken
        LayoutManager layout = originalParent.getLayout();
        if (layout instanceof BorderLayout) {
            originalConstraints
                    = findBorderLayoutConstraint((BorderLayout) layout);
        } else {
            originalConstraints = null;
        }

        preFullscreenDisplayWidth = displayWidth;
        preFullscreenDisplayHeight = displayHeight;

        originalParent.remove(this);
        originalParent.revalidate();
        originalParent.repaint();

        GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
        GraphicsDevice gd = ge.getDefaultScreenDevice();

        Window parentWindow = SwingUtilities.getWindowAncestor(originalParent);
        if (parentWindow != null) {
            GraphicsConfiguration gc = parentWindow.getGraphicsConfiguration();
            if (gc != null) {
                gd = gc.getDevice();
            }
        }

        fullscreenFrame = new JFrame(gd.getDefaultConfiguration());
        fullscreenFrame.setUndecorated(true);
        fullscreenFrame.setResizable(false);
        fullscreenFrame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);

        JPanel contentPanel = new JPanel(new GridBagLayout());
        contentPanel.setBackground(Color.BLACK);
        contentPanel.setOpaque(true);
        fullscreenFrame.setContentPane(contentPanel);

        DisplayMode dm = gd.getDisplayMode();
        resizeDisplayForFullscreen(dm.getWidth(), dm.getHeight());

        fullscreenFrame.getContentPane().add(this);

        fullscreenKeyListener = new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
                    exitFullscreen();
                }
            }
        };
        addKeyListener(fullscreenKeyListener);
        fullscreenFrame.addKeyListener(fullscreenKeyListener);

        fullscreenFrame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                exitFullscreen();
            }
        });

        if (gd.isFullScreenSupported()) {
            gd.setFullScreenWindow(fullscreenFrame);
        } else {
            fullscreenFrame.setSize(dm.getWidth(), dm.getHeight());
            fullscreenFrame.setLocationRelativeTo(null);
            fullscreenFrame.setVisible(true);
        }

        fullscreenFrame.toFront();
        requestFocusInWindow();
        fullscreen = true;

        checkSize();
        effects.invalidateCurvatureMap();
        revalidate();
        repaint();
    }

    private void exitFullscreen() {
        if (!fullscreen || fullscreenFrame == null) {
            return;
        }

        GraphicsDevice gd
                = fullscreenFrame.getGraphicsConfiguration().getDevice();
        if (gd.getFullScreenWindow() == fullscreenFrame) {
            gd.setFullScreenWindow(null);
        }

        if (fullscreenKeyListener != null) {
            removeKeyListener(fullscreenKeyListener);
            fullscreenFrame.removeKeyListener(fullscreenKeyListener);
            fullscreenKeyListener = null;
        }

        fullscreenFrame.getContentPane().remove(this);
        fullscreenFrame.dispose();
        fullscreenFrame = null;

        displayWidth = preFullscreenDisplayWidth;
        displayHeight = preFullscreenDisplayHeight;
        createDisplayImage();

        if (originalParent != null) {
            if (originalConstraints != null) {
                originalParent.add(this, originalConstraints, originalIndex);
            } else {
                originalParent.add(this, originalIndex);
            }
            originalParent.revalidate();
            originalParent.repaint();
        }

        fullscreen = false;

        checkSize();
        effects.invalidateCurvatureMap();
        revalidate();
        repaint();
        requestFocusInWindow();
    }

    private void resizeDisplayForFullscreen(int screenWidth, int screenHeight) {
        float aspectRatio
                = (float) preFullscreenDisplayWidth / preFullscreenDisplayHeight;

        int newWidth, newHeight;
        if ((float) screenWidth / screenHeight > aspectRatio) {
            newHeight = screenHeight;
            newWidth = (int) (screenHeight * aspectRatio);
        } else {
            newWidth = screenWidth;
            newHeight = (int) (screenWidth / aspectRatio);
        }

        displayWidth = newWidth;
        displayHeight = newHeight;
        createDisplayImage();

        setPreferredSize(new Dimension(newWidth, newHeight));
        setMinimumSize(new Dimension(newWidth, newHeight));
        setMaximumSize(new Dimension(newWidth, newHeight));
    }

    private Object findBorderLayoutConstraint(BorderLayout bl) {
        if (bl.getLayoutComponent(BorderLayout.CENTER) == this) {
            return BorderLayout.CENTER;
        }
        if (bl.getLayoutComponent(BorderLayout.NORTH) == this) {
            return BorderLayout.NORTH;
        }
        if (bl.getLayoutComponent(BorderLayout.SOUTH) == this) {
            return BorderLayout.SOUTH;
        }
        if (bl.getLayoutComponent(BorderLayout.EAST) == this) {
            return BorderLayout.EAST;
        }
        if (bl.getLayoutComponent(BorderLayout.WEST) == this) {
            return BorderLayout.WEST;
        }
        return BorderLayout.CENTER;
    }

    // =====================================================================
    // ===  FPS LISTENER                                                  ===
    // =====================================================================
    public void addFPSListener(FPSListener listener) {
        if (listener != null && !fpsListeners.contains(listener)) {
            fpsListeners.add(listener);
        }
    }

    public void removeFPSListener(FPSListener listener) {
        fpsListeners.remove(listener);
    }

    protected void notifyFPSListeners(int fps) {
        for (FPSListener listener : fpsListeners) {
            try {
                listener.fpsUpdated(fps);
            } catch (Exception e) {
                /* ignore */ }
        }
    }

    public int getCurrentFPS() {
        return currentFPS;
    }

    public void setShowFPS(boolean show) {
        showFPS = show;
    }

    public int getChangedFPS() {
        return changedFPS;
    }

    protected void updateFPS() {
        frameCount++;
        if (frameChanged()) {
            changedFrameCount++;
        }
        long currentTime = System.currentTimeMillis();
        long elapsed = currentTime - lastFPSTime;
        if (elapsed >= FPS_UPDATE_INTERVAL_MS) {
            currentFPS = (int) ((frameCount * 1000L) / elapsed);
            changedFPS = (int) ((changedFrameCount * 1000L) / elapsed);
            changedFrameCount = 0;
            frameCount = 0;
            lastFPSTime = currentTime;
            final int fps = currentFPS;
            SwingUtilities.invokeLater(() -> notifyFPSListeners(fps));
        }
    }

    private boolean frameChanged() {
        BufferedImage frame = externalFrame;
        int width = frame == null ? imageWidth : frame.getWidth();
        int height = frame == null ? imageHeight : frame.getHeight();
        int[] source = pixels;
        if (frame != null) {
            if (externalFpsPixels == null || externalFpsPixels.length != width * height) {
                externalFpsPixels = new int[width * height];
            }
            frame.getRGB(0, 0, width, height, externalFpsPixels, 0, width);
            source = externalFpsPixels;
        }
        if (source == null) {
            return false;
        }
        if (previousFrame == null || width != previousFrameWidth || height != previousFrameHeight) {
            previousFrame = source.clone();
            previousFrameWidth = width;
            previousFrameHeight = height;
            return true;
        }
        if (java.util.Arrays.equals(source, previousFrame)) {
            return false;
        }
        System.arraycopy(source, 0, previousFrame, 0, source.length);
        return true;
    }

    public boolean isFakeBorder() {
        return useFakeBorder;
    }

    // =====================================================================
    // ===  DOWNSCALE / BORDER                                            ===
    // =====================================================================
    public boolean isDownscaled() {
        return downscaled;
    }

    public int getDownscaleFactor() {
        return downscaleFactor;
    }

    public void setScaledDisplay(boolean use) {
        if (this.useScaledDisplay != use) {
            this.useScaledDisplay = use;
            updateDisplaySize();
            createDisplayImage();
            effects.invalidateCurvatureMap();
            revalidate();
            repaint();
        }
    }

    public void setUseFakeBorder(boolean use) {
        if (this.useFakeBorder != use) {
            this.useFakeBorder = use;
            updateDisplaySize();
            createDisplayImage();
            effects.invalidateCurvatureMap();
            revalidate();
            repaint();
        }
    }

    public boolean isUseFakeBorder() {
        return useFakeBorder;
    }

    // =====================================================================
    // ===  SIZE MANAGEMENT                                               ===
    // =====================================================================
    public void setLarge(boolean large) {
        if (this.large != large) {
            this.large = large;
            updateDisplaySize();
            createDisplayImage();
            effects.invalidateCurvatureMap();
            revalidate();
            repaint();
        }
    }

    public boolean isLarge() {
        return large;
    }

    protected void updateDisplaySize() {
        if (fullscreen) {
            return;
        }
        int requestedScale = StartupOptions.pixelScale();
        if (requestedScale > 0 && imageWidth > 0 && imageHeight > 0) {
            displayWidth = imageWidth * requestedScale;
            displayHeight = imageHeight * requestedScale;
            downscaled = false;
            downscaleFactor = 1;
            return;
        }

        int rawWidth, rawHeight;
        if (scaleWidth > 0 && scaleHeight > 0) {
            rawWidth = scaleWidth;
            rawHeight = scaleHeight;
        } else if (imageWidth > 0 && imageHeight > 0) {
            rawWidth = imageWidth * scale.width;
            rawHeight = imageHeight * scale.height;
        } else {
            rawWidth = 320;
            rawHeight = 240;
        }
        if (useFakeBorder || useScaledDisplay) {
            if (large) {
                displayWidth = DISPLAY_LARGE.width;
                displayHeight = DISPLAY_LARGE.height;
            } else {
                displayWidth = DISPLAY_NORMAL.width;
                displayHeight = DISPLAY_NORMAL.height;
            }
            downscaled = false;
            downscaleFactor = 1;

            if (scale.width == 5 && scale.height == 3) {
                downscaleFactor = 1;
                downscaled = true;
                displayWidth = (int) (rawWidth / 1.5);
                displayHeight = (int) (rawHeight / 1.5);
                System.out.println(displayWidth + "," + displayHeight);

            }
        } else {

            if (scale.width == 5 && scale.height == 3) {
                downscaleFactor = 1;
                downscaled = true;
                displayWidth = (int) (rawWidth / 1.5);
                displayHeight = (int) (rawHeight / 1.5);
                System.out.println(displayWidth + "," + displayHeight);

            } else if (automaticDownscale && rawWidth > DOWNSCALE_THRESHOLD) {
                downscaleFactor = 2;
                downscaled = true;
                displayWidth = rawWidth / 2;
                displayHeight = rawHeight / 2;
            } else {
                downscaleFactor = 1;
                downscaled = false;
                displayWidth = rawWidth;
                displayHeight = rawHeight;
            }
        }
    }

    protected void createDisplayImage() {
        if (displayWidth <= 0 || displayHeight <= 0) {
            return;
        }

        displayImage = new BufferedImage(
                displayWidth, displayHeight, BufferedImage.TYPE_INT_RGB);
        displayRaster = displayImage.getRaster();

        int totalPixels = displayWidth * displayHeight;
        displayPixels = new int[totalPixels];
        tempBuffer = new int[totalPixels];

        for (int i = 0; i < totalPixels; i++) {
            displayPixels[i] = 0xFF000000;
        }

        // Buffers in DisplayEffects initialisieren / aktualisieren
        effects.initBuffers(displayWidth, displayHeight, displayPixels, tempBuffer);
    }

    private boolean automaticDownscale=true;

    public void setImageSize(Dimension size, Dimension scale) {
        automaticDownscale=true;
        externalFrame=null;
        imageWidth = size.width;
        imageHeight = size.height;
        image = new BufferedImage(imageWidth, imageHeight, BufferedImage.TYPE_INT_RGB);
        raster = image.getRaster();
        pixels = new int[imageWidth * imageHeight];
        overlay.setBuffer(pixels, imageWidth, imageHeight);
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0xFF000000;
        }

        this.scale = (scale != null) ? scale : SCALE_1;
        scaleWidth = imageWidth * this.scale.width;
        scaleHeight = imageHeight * this.scale.height;

        updateDisplaySize();
        createDisplayImage();
        checkSize();

        lastFPSTime = System.currentTimeMillis();
        frameCount = 0;
        changedFrameCount = 0;
        previousFrame = null;
        changedFPS = 0;

        startLogoDisplay();

        Graphics g = getGraphics();
        if (g != null) {
            Dimension compSize = getSize();
            g.setColor(getBackground());
            g.fillRect(0, 0, compSize.width, compSize.height);
            paint(g);
            g.dispose();
        }
    }

    @Override
    public void setBounds(int x, int y, int width, int height) {
        super.setBounds(x, y, width, height);
        checkSize();
    }

    protected void checkSize() {
        Dimension size = getSize();
        Insets insets = getInsets();
        int clientWidth = size.width - insets.left - insets.right;
        int clientHeight = size.height - insets.top - insets.bottom;

        imageRect = new Rectangle(
                insets.left + (clientWidth - displayWidth) / 2,
                insets.top + (clientHeight - displayHeight) / 2,
                displayWidth,
                displayHeight
        );

        sameSize = (imageRect.width == displayWidth
                && imageRect.height == displayHeight);
    }

    public int[] getPixels() {
        return pixels;
    }

    public void setSourceRect(Rectangle value) {
        sourceRect = value;
    }

    public void setStretchToScale(boolean stretch) {
        this.stretchToScale = stretch;
    }

    public boolean isStretchToScale() {
        return stretchToScale;
    }

    public void setBorderColor(int color) {
        borderColor = 0; // immer 0, wie im Original
    }

    // =====================================================================
    // ===  HAUPTRENDER-METHODE                                           ===
    // =====================================================================
    private boolean canUseDirectDisplayPath() {
        return externalFrame==null && !useFakeBorder
                && !useScaledDisplay
                && !downscaled
                && sourceRect == null
                && displayWidth == imageWidth
                && displayHeight == imageHeight
                && !effects.crtFilterEnabled
                && !effects.vhsEffectEnabled;
    }

    private boolean usesOpenGLConfiguration() {
        if (!OPENGL_REQUESTED) {
            return false;
        }
        GraphicsConfiguration configuration = getGraphicsConfiguration();
        return configuration != null
                && configuration.getClass().getName().startsWith("sun.java2d.opengl.");
    }

    private void updateOpenGLImage(boolean wait) {
        updateFPS();
        BufferedImage frame = externalFrame;
        if (frame == null) {
            overlay.render();
            raster.setDataElements(0, 0, imageWidth, imageHeight, pixels);
            frame = image;
        }
        acceleratedFrame = frame;
        repaint(0, imageRect.x, imageRect.y, imageRect.width, imageRect.height);
        if (wait) {
            waitPainted();
        }
    }

    private void updateImageDirect(boolean wait) {
        updateFPS();
        overlay.render();
        displayRaster.setDataElements(0, 0, imageWidth, imageHeight, pixels);
        repaint(0, imageRect.x, imageRect.y, imageRect.width, imageRect.height);
        if (wait) {
            waitPainted();
        }
    }

    public void updateImage(boolean wait) {
        painted = false;
        try {
            if (imageRect.width != 0 && imageRect.height != 0 && isShowing()) {

                if (showingLogo) {
                    isLogoDisplayExpired();
                }

                if (!effects.crtFilterEnabled && !effects.vhsEffectEnabled
                        && usesOpenGLConfiguration()) {
                    updateOpenGLImage(wait);
                    return;
                }

                acceleratedFrame = null;
                if (canUseDirectDisplayPath()) {
                    updateImageDirect(wait);
                    return;
                }

                if (effects.crtFilterEnabled && effects.crtFrameSkipEnabled) {
                    effects.frameSkipCounter++;
                    if (effects.frameSkipCounter % 2 == 1) {
                        updateFPS();
                        painted = true;
                        return;
                    }
                }

                updateFPS();

                overlay.render();
                renderToDisplayBuffer();

                if (effects.crtFilterEnabled) {
                    effects.applyCRTFilter();
                }

                if (effects.vhsEffectEnabled) {
                    effects.applyVHSEffectOptimized();
                }

                displayRaster.setDataElements(
                        0, 0, displayWidth, displayHeight, displayPixels);

                repaint(0, imageRect.x, imageRect.y,
                        imageRect.width, imageRect.height);
                if (wait) {
                    waitPainted();
                }
            }
        } catch (Exception ex) {
            /* ignore */ }
    }

    // =====================================================================
    // ===  RENDER MIT/OHNE BORDER                                        ===
    // =====================================================================
    protected void renderToDisplayBuffer() {
        BufferedImage frame=externalFrame;
        if(frame!=null){
            Graphics2D g=displayImage.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(frame,0,0,displayWidth,displayHeight,null);g.dispose();
            displayImage.getRGB(0,0,displayWidth,displayHeight,displayPixels,0,displayWidth);
            return;
        }

        if (useFakeBorder || useScaledDisplay) {
            renderWithFakeBorder(borderColor);
        } else {
            renderWithoutFakeBorder();
        }
    }

    private int sampleBilinear(int[] srcPixels, int srcWidth, int srcHeight,
            float srcXf, float srcYf) {
        int x0 = (int) srcXf;
        int y0 = (int) srcYf;
        int x1 = x0 + 1;
        int y1 = y0 + 1;

        if (x0 < 0) {
            x0 = 0;
        }
        if (y0 < 0) {
            y0 = 0;
        }
        if (x1 >= srcWidth) {
            x1 = srcWidth - 1;
        }
        if (y1 >= srcHeight) {
            y1 = srcHeight - 1;
        }

        int ifx = (int) ((srcXf - x0) * 256);
        int ify = (int) ((srcYf - y0) * 256);
        if (ifx < 0) {
            ifx = 0;
        }
        if (ify < 0) {
            ify = 0;
        }
        int ifx_inv = 256 - ifx;
        int ify_inv = 256 - ify;

        int w00 = ifx_inv * ify_inv;
        int w10 = ifx * ify_inv;
        int w01 = ifx_inv * ify;
        int w11 = ifx * ify;

        int c00 = srcPixels[y0 * srcWidth + x0];
        int c10 = srcPixels[y0 * srcWidth + x1];
        int c01 = srcPixels[y1 * srcWidth + x0];
        int c11 = srcPixels[y1 * srcWidth + x1];

        int r = (((c00 >> 16) & 0xFF) * w00 + ((c10 >> 16) & 0xFF) * w10
                + ((c01 >> 16) & 0xFF) * w01 + ((c11 >> 16) & 0xFF) * w11) >> 16;
        int g = (((c00 >> 8) & 0xFF) * w00 + ((c10 >> 8) & 0xFF) * w10
                + ((c01 >> 8) & 0xFF) * w01 + ((c11 >> 8) & 0xFF) * w11) >> 16;
        int b = ((c00 & 0xFF) * w00 + (c10 & 0xFF) * w10
                + (c01 & 0xFF) * w01 + (c11 & 0xFF) * w11) >> 16;

        if (r > 255) {
            r = 255;
        }
        if (g > 255) {
            g = 255;
        }
        if (b > 255) {
            b = 255;
        }

        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    protected void renderWithFakeBorder(int borderColor) {
        java.util.Arrays.fill(displayPixels, borderColor);

        int srcX, srcY, srcW, srcH, destW, destH;

        if (sourceRect != null) {
            srcX = sourceRect.x;
            srcY = sourceRect.y;
            srcW = sourceRect.width;
            srcH = sourceRect.height;
        } else {
            srcX = srcY = 0;
            srcW = imageWidth;
            srcH = imageHeight;
        }

        destW = stretchToScale ? scaleWidth : srcW * scale.width;
        destH = stretchToScale ? scaleHeight : srcH * scale.height;

        if (downscaled && downscaleFactor > 1) {
            destW /= downscaleFactor;
            destH /= downscaleFactor;
        }

        destW = Math.min(destW, displayWidth);
        destH = Math.min(destH, displayHeight);

        int offsetX = (displayWidth - destW) / 2;
        int offsetY = (displayHeight - destH) / 2;

        if (downscaled) {
            float xRatio = (float) srcW / destW;
            float yRatio = (float) srcH / destH;

            for (int dy = 0; dy < destH; dy++) {
                int destY = offsetY + dy;
                if (destY < 0 || destY >= displayHeight) {
                    continue;
                }
                float srcYf = srcY + dy * yRatio;
                int destRowStart = destY * displayWidth;

                for (int dx = 0; dx < destW; dx++) {
                    int destX = offsetX + dx;
                    if (destX < 0 || destX >= displayWidth) {
                        continue;
                    }
                    displayPixels[destRowStart + destX]
                            = sampleBilinear(pixels, imageWidth, imageHeight,
                                    srcX + dx * xRatio, srcYf);
                }
            }
        } else {
            for (int dy = 0; dy < destH; dy++) {
                int destY = offsetY + dy;
                if (destY < 0 || destY >= displayHeight) {
                    continue;
                }
                int srcLine = clamp(srcY + (dy * srcH / destH), 0, imageHeight - 1);
                int destRowStart = destY * displayWidth;
                int srcRowStart = srcLine * imageWidth;

                for (int dx = 0; dx < destW; dx++) {
                    int destX = offsetX + dx;
                    if (destX < 0 || destX >= displayWidth) {
                        continue;
                    }
                    int srcCol = clamp(srcX + (dx * srcW / destW), 0, imageWidth - 1);
                    displayPixels[destRowStart + destX] = pixels[srcRowStart + srcCol];
                }
            }
        }
    }

    protected void renderWithoutFakeBorder() {
        int srcX, srcY, srcW, srcH;
        if (sourceRect != null) {
            srcX = sourceRect.x;
            srcY = sourceRect.y;
            srcW = sourceRect.width;
            srcH = sourceRect.height;
        } else {
            srcX = srcY = 0;
            srcW = imageWidth;
            srcH = imageHeight;
        }

        int destW = displayWidth;
        int destH = displayHeight;

        if (downscaled) {
            float xRatio = (float) srcW / destW;
            float yRatio = (float) srcH / destH;
            for (int dy = 0; dy < destH; dy++) {
                float srcYf = srcY + dy * yRatio;
                int destRowStart = dy * displayWidth;
                for (int dx = 0; dx < destW; dx++) {
                    displayPixels[destRowStart + dx]
                            = sampleBilinear(pixels, imageWidth, imageHeight,
                                    srcX + dx * xRatio, srcYf);
                }
            }
        } else {
            if (srcW == destW && srcH == destH && srcX >= 0 && srcY >= 0
                    && srcX + srcW <= imageWidth && srcY + srcH <= imageHeight) {
                if (srcX == 0 && srcY == 0 && srcW == imageWidth && destW == displayWidth) {
                    System.arraycopy(pixels, 0, displayPixels, 0,
                            Math.min(displayPixels.length, pixels.length));
                } else {
                    int srcOff = srcY * imageWidth + srcX;
                    int dstOff = 0;
                    for (int dy = 0; dy < destH; dy++) {
                        System.arraycopy(pixels, srcOff, displayPixels, dstOff, destW);
                        srcOff += imageWidth;
                        dstOff += displayWidth;
                    }
                }
                return;
            }

            for (int dy = 0; dy < destH; dy++) {
                int srcLine = clamp(srcY + (dy * srcH / destH), 0, imageHeight - 1);
                int destRowStart = dy * displayWidth;
                int srcRowStart = srcLine * imageWidth;
                for (int dx = 0; dx < destW; dx++) {
                    int srcCol = clamp(srcX + (dx * srcW / destW), 0, imageWidth - 1);
                    displayPixels[destRowStart + dx] = pixels[srcRowStart + srcCol];
                }
            }
        }
    }

    // =====================================================================
    // ===  CRT / VHS EINSTELLUNGEN (Durchreichen an DisplayEffects)      ===
    // =====================================================================
    public void setCRTFilter(boolean set) {
        effects.crtFilterEnabled = set;
        effects.vhsEffectEnabled = set && crtProfile.vhs;
        if (!set) {
            effects.clearPhosphor();
        }
        effects.frameSkipCounter = 0;
        repaint();
    }

    CrtProfile getCrtProfile() { return CrtProfile.capture(effects, crtProfile.vhs); }
    void setCrtProfile(CrtProfile profile) {
        crtProfile = profile.copy();crtProfile.apply(effects);
        effects.vhsEffectEnabled = effects.crtFilterEnabled && crtProfile.vhs;
        repaint();
    }

    public boolean isCRTFilterEnabled() {
        return effects.crtFilterEnabled;
    }

    public void setCRTFrameSkipEnabled(boolean enabled) {
        effects.setCRTFrameSkipEnabled(enabled);
    }

    public boolean isCRTFrameSkipEnabled() {
        return effects.isCRTFrameSkipEnabled();
    }

    public void setScanlineIntensity(float intensity) {
        effects.setScanlineIntensity(intensity);
    }

    public void setRGBMask(boolean enabled) {
        effects.setRGBMask(enabled);
    }

    public void setScanlines(boolean enabled) {
        effects.setScanlines(enabled);
    }

    public void setPALBlur(boolean enabled) {
        effects.setPALBlur(enabled);
    }

    public void setBloom(boolean enabled) {
        effects.setBloom(enabled);
    }

    public void setCurvatureEnabled(boolean enabled) {
        effects.setCurvatureEnabled(enabled);
    }

    public void setCurvature(float curve) {
        effects.setCurvature(curve);
    }

    public void setCornerRadius(float factor) {
        effects.setCornerRadius(factor);
    }

    public void setPhosphorMode(PhosphorMode mode) {
        effects.setPhosphorMode(mode);
    }

    public PhosphorMode getPhosphorMode() {
        return effects.getPhosphorMode();
    }

    public void cyclePhosphorMode() {
        effects.cyclePhosphorMode();
    }

    public void setPhosphorEnabled(boolean enabled) {
        effects.setPhosphorEnabled(enabled);
    }

    public boolean isPhosphorEnabled() {
        return effects.isPhosphorEnabled();
    }

    public void setPhosphorDecay(float decay) {
        effects.setPhosphorDecay(decay);
    }

    public float getPhosphorDecay() {
        return effects.getPhosphorDecay();
    }

    public void clearPhosphor() {
        effects.clearPhosphor();
    }

    public void setVHSEffect(boolean enabled) {
        effects.vhsEffectEnabled = enabled;
        if (enabled) {
            effects.resetVHS();
        }
        repaint();
    }

    public boolean isVHSEffectEnabled() {
        return effects.vhsEffectEnabled;
    }

    public void setVHSRGBShift(boolean enabled) {
        effects.setVHSRGBShift(enabled);
    }

    public void setVHSRGBShiftAmount(int pixels) {
        effects.setVHSRGBShiftAmount(pixels);
    }

    public void setVHSTracking(boolean enabled) {
        effects.setVHSTracking(enabled);
    }

    public void setVHSTrackingIntensity(float i) {
        effects.setVHSTrackingIntensity(i);
    }

    public void setVHSJitter(boolean enabled) {
        effects.setVHSJitter(enabled);
    }

    public void setVHSJitterAmount(int amount) {
        effects.setVHSJitterAmount(amount);
    }

    public void setVHSNoise(boolean enabled) {
        effects.setVHSNoise(enabled);
    }

    public void setVHSNoiseIntensity(float intensity) {
        effects.setVHSNoiseIntensity(intensity);
    }

    public void setVHSHeadSwitch(boolean enabled) {
        effects.setVHSHeadSwitch(enabled);
    }

    public void setVHSDesaturation(boolean enabled) {
        effects.setVHSDesaturation(enabled);
    }

    public void setVHSDesatAmount(float amount) {
        effects.setVHSDesatAmount(amount);
    }

    public void setVHSFlicker(boolean enabled) {
        effects.setVHSFlicker(enabled);
    }

    public void setVHSRollingBar(boolean enabled) {
        effects.setVHSRollingBar(enabled);
    }

    protected boolean showFPS = false;

    // =====================================================================
    // ===  PAINTING                                                      ===
    // =====================================================================
    protected void paintImage(Graphics g) {
        if (showingLogo && logoImage != null) {
            int logoX = (getWidth() - logoImage.getWidth()) / 2;
            int logoY = (getHeight() - logoImage.getHeight()) / 2;
            g.setColor(Color.BLACK);
            g.fillRect(0, 0, getWidth(), getHeight());
            g.drawImage(logoImage, logoX, logoY, null);
        } else if (displayImage != null) {
            BufferedImage frame = acceleratedFrame;
            if (frame != null) {
                paintOpenGLImage(g, frame);
            } else if (fullscreen) {
                Dimension size = getSize();
                Graphics2D scaled=(Graphics2D)g.create();
                if(externalFrame!=null)scaled.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                scaled.drawImage(displayImage,0,0,size.width,size.height,null);scaled.dispose();
            } else {
                g.drawImage(displayImage, imageRect.x, imageRect.y, null);
            }
            if (showFPS) {
                String label = getCurrentFPS() + " FPS | " + getChangedFPS() + " changed";
                int right = fullscreen ? getWidth() : imageRect.x + imageRect.width;
                int x = Math.max(4, right - g.getFontMetrics().stringWidth(label) - 6);
                int y = (fullscreen ? 0 : imageRect.y) + g.getFontMetrics().getAscent() + 4;
                g.setColor(Color.BLACK);
                g.drawString(label, x + 1, y + 1);
                g.setColor(Color.WHITE);
                g.drawString(label, x, y);
            }
        }
    }

    private void paintOpenGLImage(Graphics g, BufferedImage frame) {
        int canvasX = fullscreen ? 0 : imageRect.x;
        int canvasY = fullscreen ? 0 : imageRect.y;
        int canvasWidth = fullscreen ? getWidth() : displayWidth;
        int canvasHeight = fullscreen ? getHeight() : displayHeight;
        Rectangle source = frame == image && sourceRect != null
                ? sourceRect : new Rectangle(0, 0, frame.getWidth(), frame.getHeight());
        int left = 0;
        int top = 0;
        int width = displayWidth;
        int height = displayHeight;
        Graphics2D scaled = (Graphics2D) g.create();
        try {
            if (frame == image && (useFakeBorder || useScaledDisplay)) {
                width = stretchToScale ? scaleWidth : source.width * scale.width;
                height = stretchToScale ? scaleHeight : source.height * scale.height;
                if (downscaled && downscaleFactor > 1) {
                    width /= downscaleFactor;
                    height /= downscaleFactor;
                }
                width = Math.min(width, displayWidth);
                height = Math.min(height, displayHeight);
                left = (displayWidth - width) / 2;
                top = (displayHeight - height) / 2;
                scaled.setColor(new Color(borderColor));
                scaled.fillRect(canvasX, canvasY, canvasWidth, canvasHeight);
            }
            scaled.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    downscaled || frame != image ? RenderingHints.VALUE_INTERPOLATION_BILINEAR
                            : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            scaled.drawImage(frame, canvasX + left * canvasWidth / displayWidth,
                    canvasY + top * canvasHeight / displayHeight,
                    canvasX + (left + width) * canvasWidth / displayWidth,
                    canvasY + (top + height) * canvasHeight / displayHeight,
                    source.x, source.y, source.x + source.width, source.y + source.height, null);
        } finally {
            scaled.dispose();
        }
    }

    @Override
    public void paintComponent(Graphics g) {
        if (fullscreen && !showingLogo) {
            g.setColor(Color.BLACK);
            g.fillRect(0, 0, getWidth(), getHeight());
        }
        paintImage(g);
        painted = true;
    }

    @Override
    public Dimension getPreferredSize() {
        if (fullscreen) {
            return new Dimension(displayWidth, displayHeight);
        }
        Insets insets = getInsets();
        return new Dimension(
                displayWidth + insets.left + insets.right,
                displayHeight + insets.top + insets.bottom
        );
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    @Override
    public Dimension getMaximumSize() {
        return getPreferredSize();
    }

    // =====================================================================
    // ===  GETTER / SETTER                                               ===
    // =====================================================================
    public int getImageWidth() {
        return imageWidth;
    }

    public int getImageHeight() {
        return imageHeight;
    }

    public int getDisplayWidth() {
        return displayWidth;
    }

    public int getDisplayHeight() {
        return displayHeight;
    }

    public boolean isPainted() {
        return painted;
    }

    public void setPainted(boolean value) {
        painted = value;
    }

    public void waitPainted() {
        // Swing cannot process a queued repaint while a menu action is running.
        if (SwingUtilities.isEventDispatchThread()) {
            return;
        }
        long deadline = System.nanoTime() + 100_000_000L;
        while (!painted && isShowing() && !Thread.currentThread().isInterrupted()
                && System.nanoTime() < deadline) {
            java.util.concurrent.locks.LockSupport.parkNanos(1_000_000L);
        }
    }

    @Override
    protected void processFocusEvent(FocusEvent e) {
        super.processFocusEvent(e);
        if (e.getID() == FocusEvent.FOCUS_GAINED) {
            System.out.println("Display Focused");
        } else {
            System.out.println("Display Lost Focus");
        }
    }

    public void showInfo(int y, String message) {
        overlay.showInfo(y, message);
    }

    public void showInfo(int y, String message, int frames) {
        overlay.showInfo(y, message, frames);
    }

    public DisplayOverlay getOverlay() {
        return overlay;
    }

    public void showMessage(int x, int y, String message) {
        overlay.showMessage(x, y, message);
    }

    public void showMessage(int x, int y, String message, int alpha) {
        overlay.showMessage(x, y, message, alpha);
    }

    public void showMessage(int x, int y, String message, int alpha, int frames) {
        overlay.showMessage(x, y, message, alpha, frames);
    }

    public void showText(int x, int y, String message) {
        overlay.showText(x, y, message);
    }

    public void showText(int x, int y, String message, int alpha) {
        overlay.showText(x, y, message, alpha);
    }

    public void showText(int x, int y, String message, int alpha, int frames) {
        overlay.showText(x, y, message, alpha, frames);
    }

    public void showError(int x, int y, String message) {
        overlay.showError(x, y, message);
    }

    public void showError(int x, int y, String message, int alpha) {
        overlay.showError(x, y, message, alpha);
    }

    public void showError(int x, int y, String message, int alpha, int frames) {
        overlay.showError(x, y, message, alpha, frames);
    }

    /**
     * Reinitialisiert die interne Bild-/Pixelstruktur zur Laufzeit, ohne
     * Logo-Anzeige neu zu starten.
     *
     * Wichtig für Wechsel zwischen normalem GB/GBC-Output und SGB-Output.
     */
    public void reconfigureImageSize(Dimension size, Dimension scale) {
        reconfigureImageSize(size,scale,true);
    }

    public void reconfigureImageSize(Dimension size, Dimension scale, boolean allowAutomaticDownscale) {
        if (size == null) {
            return;
        }

        Dimension newScale = (scale != null) ? scale : SCALE_1;

        boolean changed
                = automaticDownscale != allowAutomaticDownscale
                || image == null
                || imageWidth != size.width
                || imageHeight != size.height
                || this.scale == null
                || this.scale.width != newScale.width
                || this.scale.height != newScale.height;

        if (!changed) {
            return;
        }

        automaticDownscale=allowAutomaticDownscale;
        imageWidth = size.width;
        imageHeight = size.height;

        image = new BufferedImage(imageWidth, imageHeight, BufferedImage.TYPE_INT_RGB);
        raster = image.getRaster();
        pixels = new int[imageWidth * imageHeight];
        overlay.setBuffer(pixels, imageWidth, imageHeight);

        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0xFF000000;
        }

        this.scale = newScale;
        scaleWidth = imageWidth * this.scale.width;
        scaleHeight = imageHeight * this.scale.height;

        updateDisplaySize();
        createDisplayImage();
        checkSize();

        lastFPSTime = System.currentTimeMillis();
        frameCount = 0;
        changedFrameCount = 0;
        previousFrame = null;
        changedFPS = 0;

        revalidate();

        Container p = getParent();
        if (p != null) {
            p.invalidate();
            p.validate();
        }

        // Fenstergröße an neue PreferredSize anpassen
        if (!fullscreen) {
            Window w = SwingUtilities.getWindowAncestor(this);
            if (w != null) {
                w.pack();
            }
        }

        repaint();
    }

    // =====================================================================
    // ===  HILFSMETHODEN                                                 ===
    // =====================================================================
    private static int clamp(int value, int min, int max) {
        return value < min ? min : (value > max ? max : value);
    }
}
