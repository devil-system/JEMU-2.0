package jemu.ui;

import java.awt.*;
import java.awt.event.*;
import jemu.core.breakpoint.*;
import jemu.core.device.*;
import jemu.core.cpu.*;
import jemu.util.diss.*;
import javax.swing.*;
import javax.swing.border.*;

/**
 * Disassembler-Komponente mit Breakpoint-Unterstützung
 * Unterstützt 8-Bit, 16-Bit und größere Adressräume (24-Bit, 32-Bit)
 */
public class EDisassembler extends JComponent implements AdjustmentListener, TimerListener, MouseWheelListener {

    protected static final Color selBackground = new Color(0xe0e0e0);
    protected static final Color selForeground = null;
    protected static final Color pcBackground = new Color(0x00007f);
    protected static final Color pcForeground = Color.white;
    protected static final Color breakpointColor = new Color(0xcc0000);
    protected static final Color breakpointPCBackground = new Color(0x7f0000);

    protected JScrollBar scrollBar = new JScrollBar(JScrollBar.VERTICAL);
    protected int address = 0;
    protected int maxAddress = 0xffff;
    protected int addressMask = 0xffff;
    protected int scrollScale = 1;
    protected int pc = 0;
    protected Computer computer;
    protected int lineHeight = 0;
    protected int[] addresses = new int[0];
    protected int selAnchor = 0;
    public int selStart = 0;
    public int selEnd = 0;
    protected int timerY = 0;
    protected Counter counter = null;
    protected boolean inSet = false;
    
    protected boolean userScrolled = false;
    protected int lastPC = -1;
    
    // Maximale Instruktionslänge für verschiedene CPU-Typen
    protected int maxInstructionLength = 6;

    // Breakpoint-Marker Größe
    protected static final int BP_MARKER_SIZE = 10;
    protected static final int BP_MARGIN = 14;
    
    // Scrollbar-Maximum
    protected static final int SCROLL_MAX = 0x10000;
    
    // Mausrad-Scroll-Geschwindigkeit (Anzahl Zeilen pro Scroll-Einheit)
    protected int wheelScrollLines = 3;

    public EDisassembler() {
        enableEvents(MouseEvent.MOUSE_EVENT_MASK | MouseEvent.MOUSE_MOTION_EVENT_MASK);
        setBackground(Color.white);
        setForeground(Color.black);
        setBorder(new BevelBorder(BevelBorder.LOWERED));
        setFont(new Font("Monospaced", 0, 12));
        setLayout(new BorderLayout());
        scrollBar.addAdjustmentListener(this);
        add(scrollBar, BorderLayout.EAST);
        setFocusable(true);
        
        // Mausrad-Listener hinzufügen
        addMouseWheelListener(this);
    }

    public void setComputer(Computer value) {
        // Changing the scroll range fires synchronous adjustment events. Never
        // disassemble the new machine using addresses cached from the old one.
        boolean wasInSet = inSet;
        inSet = true;
        try {
            computer = value;
            
            if (computer != null && computer.getMemory() != null) {
                maxAddress = computer.getMemory().getAddressSize() - 1;
                addressMask = calculateAddressMask(maxAddress);
            } else {
                maxAddress = 0xffff;
                addressMask = 0xffff;
            }
            
            maxInstructionLength = 6;
            if (computer != null && computer.getProcessor() != null) {
                Processor proc = computer.getProcessor();
                String procName = proc.getClass().getSimpleName().toLowerCase();
                if (procName.contains("68") || procName.contains("m68")) {
                    maxInstructionLength = 10;
                } else if (procName.contains("86") || procName.contains("x86")) {
                    maxInstructionLength = 15;
                } else {
                    maxInstructionLength = 6;
                }
            }
            

            pc = computer != null && computer.getProcessor() != null
                    ? computer.getProcessor().getProgramCounter() & addressMask : 0;
            address = Math.min(maxAddress, Math.max(0, pc));
            selAnchor = selStart = selEnd = address;
            addresses = new int[0];
            lastPC = -1;
            userScrolled = false;
            configureScrollBar();
            scrollBar.setValue(addressToScroll(address));
        } finally {
            inSet = wasInSet;
        }
        repaint();
    }

    protected int calculateAddressMask(int maxAddr) {
        if (maxAddr <= 0) return 0xffff;
        int mask = maxAddr;
        mask |= mask >> 1;
        mask |= mask >> 2;
        mask |= mask >> 4;
        mask |= mask >> 8;
        mask |= mask >> 16;
        return mask;
    }
    
    protected void configureScrollBar() {
        scrollBar.setMinimum(0);
        
        if (maxAddress > SCROLL_MAX) {
            scrollScale = (maxAddress + 1) / SCROLL_MAX;
            if (scrollScale < 1) scrollScale = 1;
            scrollBar.setMaximum(SCROLL_MAX);
            scrollBar.setBlockIncrement(0x100);
        } else {
            scrollScale = 1;
            scrollBar.setMaximum(maxAddress + 0x10);
            scrollBar.setBlockIncrement(0x10);
        }
        scrollBar.setVisibleAmount(0x10);
    }
    
    protected int scrollToAddress(int scrollValue) {
        if (scrollScale > 1) {
            return scrollValue * scrollScale;
        }
        return scrollValue;
    }
    
    protected int addressToScroll(int addr) {
        if (scrollScale > 1) {
            return addr / scrollScale;
        }
        return addr;
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(250, 200);
    }

    protected boolean hasBreakpoint(int addr) {
        if (computer == null || computer.getProcessor() == null) {
            return false;
        }
        Breakpoint[] breakpoints = computer.getProcessor().getBreakpoints();
        if (breakpoints == null) {
            return false;
        }
        for (int i = 0; i < breakpoints.length; i++) {
            Breakpoint bp = breakpoints[i];
            if (bp.address == addr && (bp.type & Breakpoint.USER) != 0) {
                return true;
            }
        }
        return false;
    }
    
    protected boolean isAddressVisible(int addr) {
        if (addresses == null || addresses.length == 0) {
            return false;
        }
        for (int i = 0; i < addresses.length; i++) {
            if (addresses[i] == addr) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void paintComponent(Graphics g) {
        Insets insets = getInsets();
        Rectangle rect = new Rectangle(
            insets.left + 1, 
            insets.top + 1,
            getWidth() - scrollBar.getWidth() - insets.left - insets.right - 2,
            getHeight() - insets.top - insets.bottom - 2
        );
        
        if (g instanceof Graphics2D) {
            ((Graphics2D) g).setRenderingHint(
                RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON
            );
        }
        
        g.setColor(Color.black);
        g.drawRect(rect.x - 1, rect.y - 1, rect.width + 1, rect.height + 1);
        
        g.setColor(getBackground());
        g.fillRect(rect.x, rect.y, rect.width, rect.height);
        
        g.setFont(getFont());
        FontMetrics fm = g.getFontMetrics();
        
        if (computer != null) {
            Disassembler diss = computer.getDisassembler();
            if (diss != null) {
                int ascent = fm.getAscent();
                int h = lineHeight = fm.getHeight();
                int numLines = (rect.height + h - 1) / h;
                
                if (addresses.length != numLines) {
                    addresses = new int[numLines];
                }
                
                int textX = rect.x + BP_MARGIN;
                int lineLength = maxAddress > 0xffff ? 40 : 30;
                
                int[] tempAddr = new int[1];
                tempAddr[0] = address;
                
                for (int n = 0; n < numLines; n++) {
                    int y = rect.y + n * h;
                    
                    addresses[n] = tempAddr[0];
                    int currentAddr = tempAddr[0];
                    
                    boolean isPC = (currentAddr == pc);
                    boolean isSelected = (currentAddr >= selStart && currentAddr <= selEnd);
                    boolean hasBP = hasBreakpoint(currentAddr);
                    
                    if (isPC) {
                        g.setColor(hasBP ? breakpointPCBackground : pcBackground);
                        g.fillRect(rect.x, y, rect.width, h);
                        g.setColor(pcForeground);
                    } else if (isSelected) {
                        g.setColor(selBackground);
                        g.fillRect(rect.x, y, rect.width, h);
                        g.setColor(selForeground == null ? getForeground() : selForeground);
                    } else {
                        g.setColor(getForeground());
                    }
                    
                    if (hasBP) {
                        g.setColor(breakpointColor);
                        int markerY = y + (h - BP_MARKER_SIZE) / 2;
                        g.fillOval(rect.x + 2, markerY, BP_MARKER_SIZE, BP_MARKER_SIZE);
                        
                        if (isPC) {
                            g.setColor(pcForeground);
                        } else if (isSelected) {
                            g.setColor(selForeground == null ? getForeground() : selForeground);
                        } else {
                            g.setColor(getForeground());
                        }
                    }
                    
                    String line = diss.disassemble(computer.getMemory(), tempAddr, true, lineLength);
                    g.drawString(line, textX, y + ascent);
                    
                    tempAddr[0] = tempAddr[0] & addressMask;
                }
                
                scrollBar.setVisibleAmount(numLines);
            }
        }
    }

    public void setPC(int value) {
        int oldPC = pc;
        pc = value & addressMask;
        
        if (oldPC != pc) {
            if (!userScrolled || !isAddressVisible(pc)) {
                setAddress(pc, true);
                userScrolled = false;
            } else {
                repaint();
            }
        } else {
            repaint();
        }
    }
    
    public void setAddress(int value) {
        userScrolled = false;
        setAddress(value, true);
    }

    protected void setAddress(int value, boolean scroll) {
        address = Math.min(maxAddress, Math.max(0, value));
        repaint();
        if (scroll) {
            inSet = true;
            scrollBar.setValue(addressToScroll(address));
            inSet = false;
        }
    }

    public int getAddress(int y) {
        Insets insets = getInsets();
        int index = (y - insets.top - 1) / lineHeight;
        return index < 0 || index >= addresses.length ? -1 : addresses[index];
    }

    public int getSelectionStart() {
        return selStart;
    }

    public int getSelectionEnd() {
        return selEnd;
    }

    public void adjustmentValueChanged(AdjustmentEvent e) {
        if (!inSet) {
            userScrolled = true;
            
            int newScrollValue = e.getValue();
            int oldScrollValue = addressToScroll(address);
            int scrollDelta = newScrollValue - oldScrollValue;
            
            if (scrollDelta == 1) {
                nextAddress();
            } else if (scrollDelta == -1) {
                prevAddress();
            } else if (scrollDelta >= scrollBar.getBlockIncrement()) {
                int steps = Math.max(1, addresses.length - 1);
                for (int i = 0; i < steps; i++) {
                    nextAddress();
                }
            } else if (scrollDelta <= -scrollBar.getBlockIncrement()) {
                int steps = Math.max(1, addresses.length - 1);
                for (int i = 0; i < steps; i++) {
                    prevAddress();
                }
            } else {
                setAddressInternal(scrollToAddress(newScrollValue));
            }
            
            inSet = true;
            scrollBar.setValue(addressToScroll(address));
            inSet = false;
        }
    }
    
    /**
     * Mausrad-Event Handler
     */
    @Override
    public void mouseWheelMoved(MouseWheelEvent e) {
        userScrolled = true;
        
        // Anzahl der Scroll-Einheiten (positiv = runter, negativ = hoch)
        int units = e.getWheelRotation();
        
        // Mit Shift: seitenweise scrollen
        if (e.isShiftDown()) {
            int steps = Math.max(1, addresses.length - 1);
            if (units > 0) {
                for (int i = 0; i < steps; i++) {
                    nextAddress();
                }
            } else {
                for (int i = 0; i < steps; i++) {
                    prevAddress();
                }
            }
        } else {
            // Normal: zeilenweise scrollen
            int lines = units * wheelScrollLines;
            
            if (lines > 0) {
                // Nach unten scrollen
                for (int i = 0; i < lines; i++) {
                    nextAddress();
                }
            } else {
                // Nach oben scrollen
                for (int i = 0; i < -lines; i++) {
                    prevAddress();
                }
            }
        }
        
        // Scrollbar synchronisieren
        inSet = true;
        scrollBar.setValue(addressToScroll(address));
        inSet = false;
        
        repaint();
        e.consume();
    }
    
    /**
     * Setzt die Anzahl der Zeilen pro Mausrad-Scroll-Einheit
     */
    public void setWheelScrollLines(int lines) {
        wheelScrollLines = Math.max(1, lines);
    }
    
    /**
     * Gibt die Anzahl der Zeilen pro Mausrad-Scroll-Einheit zurück
     */
    public int getWheelScrollLines() {
        return wheelScrollLines;
    }
    
    protected void setAddressInternal(int value) {
        address = Math.min(maxAddress, Math.max(0, value));
        repaint();
    }

    protected void nextAddress() {
        if (computer == null) return;
        Disassembler diss = computer.getDisassembler();
        if (diss == null) return;
        
        int[] tempAddr = new int[] { address };
        
        diss.disassemble(computer.getMemory(), tempAddr, false, 0);
        
        int newAddr = tempAddr[0] & addressMask;
        
        if (newAddr > address || newAddr == 0) {
            setAddressInternal(newAddr);
        }
    }

    protected void prevAddress() {
        if (computer == null || address == 0) return;
        Disassembler diss = computer.getDisassembler();
        if (diss == null) return;
        
        int targetAddr = address;
        int bestMatch = address - 1;
        
        int searchStart = Math.max(0, targetAddr - maxInstructionLength);
        
        for (int testAddr = searchStart; testAddr < targetAddr; testAddr++) {
            int[] tempAddr = new int[] { testAddr };
            
            diss.disassemble(computer.getMemory(), tempAddr, false, 0);
            int nextAddr = tempAddr[0] & addressMask;
            
            if (nextAddr == targetAddr) {
                bestMatch = testAddr;
            }
        }
        
        setAddressInternal(bestMatch);
    }

    protected void setSelection(int addr, boolean range) {
        if (addr < 0) return;
        addr = addr & addressMask;
        
        if (!range) {
            selAnchor = selStart = selEnd = addr;
        } else if (addr < selAnchor) {
            selStart = addr;
            selEnd = selAnchor;
        } else {
            selStart = selAnchor;
            selEnd = addr;
        }
    }

    protected void startTimer(int y) {
        if (counter == null)
            counter = new Counter(this, 50, null);
        timerY = y;
    }

    protected void stopTimer() {
        if (counter != null) {
            counter.stop();
            counter = null;
        }
    }

    public void timerTick(Counter counter) {
        if (this.counter == counter) {
            userScrolled = true;
            if (timerY < 0) {
                prevAddress();
                setSelection(address, true);
            } else {
                nextAddress();
                setSelection(addresses[addresses.length - 1], true);
            }
            inSet = true;
            scrollBar.setValue(addressToScroll(address));
            inSet = false;
            repaint();
        }
    }

    @Override
    protected void processMouseEvent(MouseEvent e) {
        if (e.getButton() == MouseEvent.BUTTON1) {
            if (e.getID() == MouseEvent.MOUSE_PRESSED) {
                requestFocusInWindow();
                int addr = getAddress(e.getY());
                setSelection(addr, (e.getModifiers() & MouseEvent.SHIFT_MASK) != 0);
                repaint();
            } else if (e.getID() == MouseEvent.MOUSE_RELEASED) {
                stopTimer();
            }
        }
        super.processMouseEvent(e);
    }

    @Override
    protected void processMouseMotionEvent(MouseEvent e) {
        if (e.getID() == MouseEvent.MOUSE_DRAGGED && 
            (e.getModifiers() & MouseEvent.BUTTON1_MASK) != 0) {
            
            Dimension size = getSize();
            int y = e.getY();
            
            if (y >= size.height) {
                if (addresses.length > 0) {
                    setSelection(addresses[addresses.length - 1], true);
                }
                startTimer(y);
            } else if (y < 0) {
                if (addresses.length > 0) {
                    setSelection(addresses[0], true);
                }
                startTimer(y);
            } else {
                setSelection(getAddress(e.getY()), true);
                stopTimer();
            }
            repaint();
        }
        super.processMouseMotionEvent(e);
    }

    @Override
    protected void processKeyEvent(KeyEvent e) {
        if (e.getID() == KeyEvent.KEY_PRESSED) {
            boolean shift = (e.getModifiers() & KeyEvent.SHIFT_MASK) != 0;
            boolean handled = true;
            
            switch (e.getKeyCode()) {
                case KeyEvent.VK_HOME:
                    userScrolled = true;
                    setSelection(0, shift);
                    setAddressInternal(0);
                    inSet = true;
                    scrollBar.setValue(0);
                    inSet = false;
                    break;
                    
                case KeyEvent.VK_END:
                    userScrolled = true;
                    int endAddr = Math.max(0, maxAddress - 0x100);
                    setSelection(maxAddress, shift);
                    setAddressInternal(endAddr);
                    inSet = true;
                    scrollBar.setValue(addressToScroll(address));
                    inSet = false;
                    break;
                    
                case KeyEvent.VK_UP:
                    userScrolled = true;
                    prevAddress();
                    setSelection(address, shift);
                    inSet = true;
                    scrollBar.setValue(addressToScroll(address));
                    inSet = false;
                    break;
                    
                case KeyEvent.VK_DOWN:
                    userScrolled = true;
                    nextAddress();
                    setSelection(address, shift);
                    inSet = true;
                    scrollBar.setValue(addressToScroll(address));
                    inSet = false;
                    break;
                    
                case KeyEvent.VK_PAGE_DOWN:
                    userScrolled = true;
                    for (int i = Math.max(1, addresses.length - 1); i > 0; i--) {
                        nextAddress();
                    }
                    setSelection(address, shift);
                    inSet = true;
                    scrollBar.setValue(addressToScroll(address));
                    inSet = false;
                    break;
                    
                case KeyEvent.VK_PAGE_UP:
                    userScrolled = true;
                    for (int i = Math.max(1, addresses.length - 1); i > 0; i--) {
                        prevAddress();
                    }
                    setSelection(address, shift);
                    inSet = true;
                    scrollBar.setValue(addressToScroll(address));
                    inSet = false;
                    break;
                    
                default:
                    handled = false;
                    break;
            }
            
            if (handled) {
                repaint();
                e.consume();
            }
        }
        super.processKeyEvent(e);
    }
    
    public void scrollToPC() {
        userScrolled = false;
        setAddress(pc, true);
    }
    
    public void resetUserScroll() {
        userScrolled = false;
    }
    
    public int getAddressBits() {
        if (maxAddress <= 0xff) return 8;
        if (maxAddress <= 0xffff) return 16;
        if (maxAddress <= 0xffffff) return 24;
        return 32;
    }
    
    public int getMaxAddress() {
        return maxAddress;
    }
}