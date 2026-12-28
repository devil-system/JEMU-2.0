/**
 * Title:        JEMU 2.0
 * Description:  The Enhanced Java Emulation Platform
 * Purpose:      Java 8 styled 6502 editor.
 * Copyright:    Copyright (c) 2026
 * Company:      Devil-System
 * @author       Markus Hohmann / Richard Wilson
 * @version      2.0
 */

package jemu.ui;

import javax.swing.*;
import javax.swing.event.*;
import javax.swing.text.*;
import javax.swing.undo.*;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.regex.*;

/** Java 8 styled 6502 editor. Attribute changes never enter the undo history. */
final class MOS6502SyntaxEditor extends JTextPane {
    private final UndoManager undo = new UndoManager();
    private final javax.swing.Timer highlightTimer;
    private final Map<String, AttributeSet> styles = new HashMap<String, AttributeSet>();
    private final Set<String> instructions = new HashSet<String>();
    private final Set<String> directives =
            words(
                    "org entry run cpu byte db text word dw petscii screen pet scr null fill ds res skip align assert incbin binary include source macro endmacro repeat endrepeat if ifdef ifndef else endif for while end equ opcode pseudopc realpc zone zn");
    private final Set<String> registers = words("a x y");
    private static final Pattern TOKENS =
            Pattern.compile(
                    ";[^\\n]*|'[^'\\n]*'|\"[^\"\\n]*\"|(?:\\$[0-9a-fA-F]+|#[0-9a-fA-F]+|&[0-9a-fA-F]+|%[01]+|0[xX][0-9a-fA-F]+|0[bB][01]+|\\b[0-9]+\\b)|!?[a-zA-Z_.@][a-zA-Z0-9_.@]*'?|\\$|[+*/%=<>!&|^~:-]+|\\{[^}\\n]*\\}");

    MOS6502SyntaxEditor() {
        for (String mnemonic : jemu.util.assembler.MOS6502Assembler.mnemonics())
            instructions.add(mnemonic.toLowerCase(Locale.ROOT));
        setBackground(new Color(20, 25, 34));
        setForeground(new Color(221, 229, 240));
        setCaretColor(new Color(110, 226, 199));
        setSelectionColor(new Color(48, 70, 93));
        setSelectedTextColor(Color.WHITE);
        setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        setFont(new Font("Monospaced", Font.PLAIN, 14));
        style("plain", 0xdde5f0, false);
        style("instruction", 0x75d9f7, true);
        style("directive", 0xc5a3ff, true);
        style("register", 0xf1c878, false);
        style("number", 0x8de0b1, false);
        style("string", 0xefab81, false);
        style("comment", 0x82939d, false);
        style("label", 0xf299c1, true);
        style("operator", 0xb0c4de, false);
        highlightTimer = new javax.swing.Timer(120, e -> highlight());
        highlightTimer.setRepeats(false);
        getDocument()
                .addDocumentListener(
                        new DocumentListener() {
                            public void insertUpdate(DocumentEvent e) {
                                highlightTimer.restart();
                            }

                            public void removeUpdate(DocumentEvent e) {
                                highlightTimer.restart();
                            }

                            public void changedUpdate(DocumentEvent e) {}
                        });
        getDocument()
                .addUndoableEditListener(
                        e -> {
                            if (e.getEdit() instanceof AbstractDocument.DefaultDocumentEvent
                                    && ((AbstractDocument.DefaultDocumentEvent) e.getEdit())
                                                    .getType()
                                            == DocumentEvent.EventType.CHANGE) return;
                            undo.addEdit(e.getEdit());
                        });
        action(
                "control Z",
                "undo",
                () -> {
                    if (undo.canUndo()) undo.undo();
                });
        action(
                "control Y",
                "redo",
                () -> {
                    if (undo.canRedo()) undo.redo();
                });
        action(
                "control shift Z",
                "redo2",
                () -> {
                    if (undo.canRedo()) undo.redo();
                });
        action("TAB", "indent", () -> replaceSelection("    "));
        action(
                "ENTER",
                "newline",
                () -> {
                    try {
                        int caret = getCaretPosition();
                        String before = getDocument().getText(0, caret);
                        int line = before.lastIndexOf('\n') + 1;
                        int end = line;
                        while (end < before.length()
                                && (before.charAt(end) == ' ' || before.charAt(end) == '\t')) end++;
                        replaceSelection("\n" + before.substring(line, end));
                    } catch (BadLocationException ignored) {
                    }
                });
    }

    private static Set<String> words(String words) {
        return new HashSet<String>(Arrays.asList(words.split(" ")));
    }

    private void style(String name, int rgb, boolean bold) {
        SimpleAttributeSet attributes = new SimpleAttributeSet();
        StyleConstants.setForeground(attributes, new Color(rgb));
        StyleConstants.setBold(attributes, bold);
        styles.put(name, attributes);
    }

    private void action(String stroke, String name, Runnable runnable) {
        getInputMap().put(KeyStroke.getKeyStroke(stroke), name);
        getActionMap()
                .put(
                        name,
                        new AbstractAction() {
                            public void actionPerformed(ActionEvent e) {
                                runnable.run();
                            }
                        });
    }

    void setTabSize(int count) {
        TabStop[] stops = new TabStop[128];
        int width = getFontMetrics(getFont()).charWidth(' ') * count;
        for (int n = 0; n < stops.length; n++) stops[n] = new TabStop((n + 1) * width);
        SimpleAttributeSet attributes = new SimpleAttributeSet();
        StyleConstants.setTabSet(attributes, new TabSet(stops));
        getStyledDocument().setParagraphAttributes(0, getDocument().getLength(), attributes, false);
    }

    void resetUndo() {
        undo.discardAllEdits();
    }

    void highlight() {
        String text = getText();
        StyledDocument document = getStyledDocument();
        document.setCharacterAttributes(0, text.length(), styles.get("plain"), true);
        Matcher matcher = TOKENS.matcher(text);
        while (matcher.find()) {
            String token = matcher.group(),
                    lower = token.toLowerCase(Locale.ROOT),
                    kind = "operator";
            if (token.charAt(0) == ';') kind = "comment";
            else if (token.charAt(0) == '\'' || token.charAt(0) == '"') kind = "string";
            else if (Character.isDigit(token.charAt(0))
                    || "#&%$".indexOf(token.charAt(0)) >= 0 && token.length() > 1) kind = "number";
            else if (instructions.contains(lower)) kind = "instruction";
            else if (directives.contains(
                    lower.startsWith(".") || lower.startsWith("!") ? lower.substring(1) : lower))
                kind = "directive";
            else if (registers.contains(lower)) kind = "register";
            else if (Character.isLetter(token.charAt(0)) || "._@{".indexOf(token.charAt(0)) >= 0)
                kind = "label";
            document.setCharacterAttributes(
                    matcher.start(), matcher.end() - matcher.start(), styles.get(kind), true);
        }
    }

    JComponent lineNumbers() {
        JComponent gutter =
                new JComponent() {
                    protected void paintComponent(Graphics graphics) {
                        graphics.setColor(new Color(27, 33, 44));
                        graphics.fillRect(0, 0, getWidth(), getHeight());
                        graphics.setFont(getFont());
                        graphics.setColor(new Color(111, 127, 147));
                        Element root = getDocument().getDefaultRootElement();
                        Rectangle clip = graphics.getClipBounds();
                        for (int n = 0; n < root.getElementCount(); n++)
                            try {
                                Rectangle r = modelToView(root.getElement(n).getStartOffset());
                                if (r == null) continue;
                                if (r.y > clip.y + clip.height) break;
                                if (r.y + r.height < clip.y) continue;
                                String number = Integer.toString(n + 1);
                                graphics.drawString(
                                        number,
                                        getWidth()
                                                - 9
                                                - graphics.getFontMetrics().stringWidth(number),
                                        r.y + graphics.getFontMetrics().getAscent());
                            } catch (BadLocationException ignored) {
                            }
                    }

                    public Dimension getPreferredSize() {
                        return new Dimension(
                                Math.max(
                                        45,
                                        Integer.toString(
                                                                        getDocument()
                                                                                .getDefaultRootElement()
                                                                                .getElementCount())
                                                                .length()
                                                        * 9
                                                + 18),
                                MOS6502SyntaxEditor.this.getPreferredSize().height);
                    }
                };
        gutter.setFont(getFont());
        getDocument()
                .addDocumentListener(
                        new DocumentListener() {
                            public void insertUpdate(DocumentEvent e) {
                                gutter.revalidate();
                                gutter.repaint();
                            }

                            public void removeUpdate(DocumentEvent e) {
                                gutter.revalidate();
                                gutter.repaint();
                            }

                            public void changedUpdate(DocumentEvent e) {
                                gutter.repaint();
                            }
                        });
        return gutter;
    }
}
