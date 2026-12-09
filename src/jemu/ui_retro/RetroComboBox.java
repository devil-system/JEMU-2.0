package jemu.ui_retro;

import javax.swing.*;
import javax.swing.plaf.basic.*;
import java.awt.*;
import java.util.function.Function;

/**
 * Retro-styled ComboBox passend zum Theme
 * Mit Support für Custom Label Extraktion
 */
public class RetroComboBox<E> extends JComboBox<E> {
    
    private static final Color BG_COLOR = RetroPalette.color(0x3A3A3A);
    private static final Color FG_COLOR = RetroPalette.color(0xDDDDDD);
    private static final Color BORDER_COLOR = RetroPalette.color(0x555555);
    private static final Color SELECTION_BG = RetroPalette.color(0x4A6A8A);
    private static final Color HOVER_BG = RetroPalette.color(0x454545);
    
    private Function<E, String> labelExtractor;
    
    public RetroComboBox() {
        super();
        setupStyle();
    }
    
    /**
     * Setzt eine Funktion, die aus dem Item einen Display-String extrahiert.
     * Beispiel: setLabelExtractor(desc -> desc.name)
     */
    public void setLabelExtractor(Function<E, String> extractor) {
        this.labelExtractor = extractor;
        repaint();
    }
    
    private void setupStyle() {
        setBackground(BG_COLOR);
        setForeground(FG_COLOR);
        setFont(new Font("Segoe UI", Font.PLAIN, 12));
        setFocusable(false);
        
        setUI(new BasicComboBoxUI() {
            @Override
            protected JButton createArrowButton() {
                JButton button = new JButton() {
                    @Override
                    public void paintComponent(Graphics g) {
                        Graphics2D g2 = (Graphics2D) g.create();
                        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, 
                                          RenderingHints.VALUE_ANTIALIAS_ON);
                        
                        g2.setColor(BG_COLOR);
                        g2.fillRect(0, 0, getWidth(), getHeight());
                        
                        // Vertikale Trennlinie
                        g2.setColor(BORDER_COLOR);
                        g2.drawLine(0, 4, 0, getHeight() - 4);
                        
                        // Arrow
                        g2.setColor(FG_COLOR);
                        int cx = getWidth() / 2;
                        int cy = getHeight() / 2;
                        int[] xPoints = {cx - 4, cx + 4, cx};
                        int[] yPoints = {cy - 2, cy - 2, cy + 3};
                        g2.fillPolygon(xPoints, yPoints, 3);
                        
                        g2.dispose();
                    }
                };
                button.setBorder(BorderFactory.createEmptyBorder());
                button.setContentAreaFilled(false);
                return button;
            }
            
            @Override
            protected ComboPopup createPopup() {
                BasicComboPopup popup = (BasicComboPopup) super.createPopup();
                popup.getList().setBackground(BG_COLOR);
                popup.getList().setForeground(FG_COLOR);
                popup.getList().setSelectionBackground(SELECTION_BG);
                popup.getList().setSelectionForeground(FG_COLOR);
                popup.setBorder(BorderFactory.createLineBorder(BORDER_COLOR));
                return popup;
            }
        });
        
        setRenderer(new DefaultListCellRenderer() {
            @Override
            @SuppressWarnings("unchecked")
            public Component getListCellRendererComponent(JList<?> list, Object value,
                    int index, boolean isSelected, boolean cellHasFocus) {
                
                String displayText;
                if (value == null) {
                    displayText = "";
                } else if (labelExtractor != null) {
                    try {
                        displayText = labelExtractor.apply((E) value);
                    } catch (Exception e) {
                        displayText = value.toString();
                    }
                } else {
                    displayText = value.toString();
                }
                
                super.getListCellRendererComponent(list, displayText, index, isSelected, cellHasFocus);
                setBackground(isSelected ? SELECTION_BG : BG_COLOR);
                setForeground(FG_COLOR);
                setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
                setFont(new Font("Segoe UI", Font.PLAIN, 12));
                return this;
            }
        });
        
        setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(BORDER_COLOR, 1),
            BorderFactory.createEmptyBorder(2, 6, 2, 2)
        ));
    }
    
    @Override
    public void updateUI() {
        // Prevent L&F changes
        setupStyle();
    }
}