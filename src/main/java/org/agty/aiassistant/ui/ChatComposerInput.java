package org.agty.aiassistant.ui;

import com.intellij.ide.PasteProvider;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.util.ui.StatusText;
import com.intellij.util.ui.ComponentWithEmptyText;
import javax.swing.text.*;
import java.awt.*;
import java.util.Map;
import javax.swing.*;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import java.awt.datatransfer.Transferable;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.function.Supplier;

/** IDEA's Paste action must use the same image-aware handler as Swing paste. */
final class ChatComposerInput extends JTextPane implements UiDataProvider, ComponentWithEmptyText, AutoCloseable {
    private static final String INLINE_IMAGE = "agty.inline.image";
    private final Supplier<Transferable> clipboard;
    private ImagePasteHandler imagePasteHandler;
    private Supplier<Map<String, String>> imageReferences = Map::of;
    private ImagePreviews imagePreviews;
    private int rows = 2;
    private boolean refreshQueued, closed, hasInlineImages;
    private final StatusText emptyText = new StatusText(this) {
        @Override protected boolean isStatusVisible() { return getDocument().getLength() == 0; }
    };
    final PasteProvider pasteProvider = new PasteProvider() {
        @Override public ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.EDT; }
        @Override public boolean isPastePossible(DataContext context) { return isEditable() && isEnabled(); }
        @Override public boolean isPasteEnabled(DataContext context) {
            if (!isPastePossible(context) || getTransferHandler() == null) return false;
            var contents = clipboard.get();
            return contents != null && getTransferHandler().canImport(ChatComposerInput.this, contents.getTransferDataFlavors());
        }
        @Override public void performPaste(DataContext context) { paste(); }
    };

    ChatComposerInput() { this(ChatComposerInput::clipboardContents); }
    static Transferable clipboardContents() {
        try { return Toolkit.getDefaultToolkit().getSystemClipboard().getContents(null); }
        catch (IllegalStateException | HeadlessException | SecurityException unavailable) { return null; }
    }

    @Override public void setTransferHandler(TransferHandler handler) {
        if (handler instanceof ImagePasteHandler imageHandler) imagePasteHandler = imageHandler;
        // Look-and-feel/editor UI setup must not replace the image-aware handler with a text-only one.
        super.setTransferHandler(imagePasteHandler == null ? handler : imagePasteHandler);
    }
    ChatComposerInput(Supplier<Transferable> clipboard) {
        super();
        putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true);
        ((AbstractDocument) getDocument()).setDocumentFilter(new ImageFilter());
        setNavigationFilter(new NavigationFilter() {
            private int edge(int dot) {
                int length = getDocument().getLength();
                if (dot <= 0 || dot >= length) return dot;
                var element = getStyledDocument().getCharacterElement(dot);
                if (element.getAttributes().getAttribute(INLINE_IMAGE) != null && dot > element.getStartOffset())
                    return dot > getCaretPosition() ? Math.min(length, element.getEndOffset()) : element.getStartOffset();
                return dot;
            }
            @Override public void setDot(FilterBypass bypass, int dot, Position.Bias bias) { bypass.setDot(edge(dot), bias); }
            @Override public void moveDot(FilterBypass bypass, int dot, Position.Bias bias) { bypass.moveDot(edge(dot), bias); }
        });
        getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent event) { scheduleImages(); }
            public void removeUpdate(javax.swing.event.DocumentEvent event) { scheduleImages(); }
            public void changedUpdate(javax.swing.event.DocumentEvent event) { }
        });
        addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent event) { scheduleImages(); }
        });
        this.clipboard = clipboard;
        setComponentPopupMenu(editMenu());
        addMouseListener(new MouseAdapter() {
            private void showMenu(MouseEvent event) {
                if (!event.isPopupTrigger() && !(event.getID() == MouseEvent.MOUSE_RELEASED
                        && SwingUtilities.isRightMouseButton(event))) return;
                var menu = getComponentPopupMenu();
                if (isShowing() && !menu.isVisible()) menu.show(ChatComposerInput.this, event.getX(), event.getY());
                event.consume();
            }
            @Override public void mousePressed(MouseEvent event) { showMenu(event); }
            @Override public void mouseReleased(MouseEvent event) { showMenu(event); }
        });
        // Register with IDEA's action dispatcher, which may consume Ctrl+V before Swing sees it.
        DumbAwareAction.create(event -> paste()).registerCustomShortcutSet(new CustomShortcutSet(
                new KeyboardShortcut(KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK), null),
                new KeyboardShortcut(KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.META_DOWN_MASK), null),
                new KeyboardShortcut(KeyStroke.getKeyStroke(KeyEvent.VK_INSERT, InputEvent.SHIFT_DOWN_MASK), null)), this);
        getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_CONTEXT_MENU, 0), "composer-context-menu");
        getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_F10, InputEvent.SHIFT_DOWN_MASK), "composer-context-menu");
        getActionMap().put("composer-context-menu", new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent event) {
                if (isShowing()) getComponentPopupMenu().show(ChatComposerInput.this, 0, getHeight());
            }
        });
    }

    void setImageReferences(Supplier<Map<String, String>> references) {
        imageReferences = references; scheduleImages();
    }

    void refreshImages() {
        if (closed) return;
        var references = imageReferences.get();
        var document = getStyledDocument();
        hasInlineImages = false;
        String text = getText();
        for (int offset = 0; offset < document.getLength();) {
            var element = document.getCharacterElement(offset);
            int start = element.getStartOffset(), end = Math.min(document.getLength(), element.getEndOffset());
            Object marker = element.getAttributes().getAttribute(INLINE_IMAGE);
            if (marker != null && !references.containsKey(marker))
                document.setCharacterAttributes(start, end - start, SimpleAttributeSet.EMPTY, true);
            offset = end;
        }
        for (var entry : references.entrySet()) {
            String marker = entry.getKey(), reference = entry.getValue();
            String prefix = org.agty.aiassistant.history.ClipboardImages.PREFIX;
            if (marker.isEmpty() || !reference.startsWith(prefix) || !text.contains(marker)) continue;
            if (imagePreviews == null) imagePreviews = new ImagePreviews();
            var preview = imagePreviews.get(reference.substring(prefix.length()), this::scheduleImages);
            if (preview == null || preview.icon() == null) continue;
            hasInlineImages = true;
            int available = getWidth() > 24 ? getWidth() - 24 : 240;
            int width = Math.min(preview.icon().getIconWidth(), Math.min(240, available));
            int height = Math.max(1, preview.icon().getIconHeight() * width / preview.icon().getIconWidth());
            for (int start = text.indexOf(marker); start >= 0; start = text.indexOf(marker, start + marker.length())) {
                var existing = document.getCharacterElement(start).getAttributes();
                var previousIcon = StyleConstants.getIcon(existing);
                if (marker.equals(existing.getAttribute(INLINE_IMAGE)) && reference.equals(existing.getAttribute("agty.inline.image.reference")) && previousIcon != null
                        && previousIcon.getIconWidth() == width && previousIcon.getIconHeight() == height) continue;
                var attributes = new SimpleAttributeSet();
                attributes.addAttribute(AbstractDocument.ElementNameAttribute, StyleConstants.IconElementName);
                attributes.addAttribute(INLINE_IMAGE, marker);
                attributes.addAttribute("agty.inline.image.reference", reference);
                var thumbnail = new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                var graphics = thumbnail.createGraphics();
                try { graphics.drawImage(preview.icon().getImage(), 0, 0, width, height, null); }
                finally { graphics.dispose(); }
                StyleConstants.setIcon(attributes, new ImageIcon(thumbnail, marker));
                document.setCharacterAttributes(start, marker.length(), attributes, true);
            }
        }
        revalidate(); repaint();
    }

    private void scheduleImages() {
        if (closed || refreshQueued) return;
        refreshQueued = true;
        SwingUtilities.invokeLater(() -> { refreshQueued = false; if (!closed) refreshImages(); });
    }

    @Override public String getText() {
        try { return getDocument() == null ? "" : getDocument().getText(0, getDocument().getLength()); }
        catch (BadLocationException e) { throw new IllegalStateException(e); }
    }
    public int getRows() { return rows; }
    public void setRows(int value) { rows = Math.clamp(value, 2, 12); revalidate(); }
    @Override public StatusText getEmptyText() { return emptyText; }
    @Override protected void paintComponent(Graphics graphics) { super.paintComponent(graphics); if (emptyText != null) emptyText.paint(this, graphics); }
    @Override public Dimension getPreferredSize() {
        var preferred = super.getPreferredSize();
        var metrics = getFontMetrics(getFont());
        var insets = getInsets();
        int height = rows * metrics.getHeight() + insets.top + insets.bottom;
        // The document keeps its full height so the scrollbar can reach text below a picture.
        return new Dimension(20 * metrics.charWidth('m') + insets.left + insets.right, Math.max(height, preferred.height));
    }
    @Override public Dimension getPreferredScrollableViewportSize() {
        var preferred = getPreferredSize();
        var metrics = getFontMetrics(getFont());
        var insets = getInsets();
        int height = rows * metrics.getHeight() + insets.top + insets.bottom;
        if (hasInlineImages) height = Math.max(height, Math.min(preferred.height, 12 * metrics.getHeight() + insets.top + insets.bottom));
        return new Dimension(preferred.width, height);
    }
    @Override public boolean getScrollableTracksViewportWidth() { return true; }
    @Override public Dimension getMinimumSize() { return new Dimension(0, 2 * getFontMetrics(getFont()).getHeight()); }
    @Override public void close() { closed = true; if (imagePreviews != null) imagePreviews.close(); }

    /** Editing any part of an inline picture removes the complete attachment marker. */
    private final class ImageFilter extends DocumentFilter {
        private int[] range(int offset, int length) {
            int start = offset, end = offset + length;
            var document = getStyledDocument();
            if (length == 0) {
                var element = document.getCharacterElement(offset);
                if (element.getAttributes().getAttribute(INLINE_IMAGE) != null && offset > element.getStartOffset())
                    start = end = Math.min(document.getLength(), element.getEndOffset());
            } else {
                var first = document.getCharacterElement(start);
                var last = document.getCharacterElement(end - 1);
                if (first.getAttributes().getAttribute(INLINE_IMAGE) != null) start = first.getStartOffset();
                if (last.getAttributes().getAttribute(INLINE_IMAGE) != null) end = Math.min(document.getLength(), last.getEndOffset());
            }
            return new int[]{start, end};
        }
        @Override public void insertString(FilterBypass bypass, int offset, String text, AttributeSet attributes) throws BadLocationException {
            var range = range(offset, 0); bypass.insertString(range[0], text, null);
        }
        @Override public void remove(FilterBypass bypass, int offset, int length) throws BadLocationException {
            var range = range(offset, length); bypass.remove(range[0], range[1] - range[0]);
        }
        @Override public void replace(FilterBypass bypass, int offset, int length, String text, AttributeSet attributes) throws BadLocationException {
            var range = range(offset, length); bypass.replace(range[0], range[1] - range[0], text, null);
        }
    }

    private JPopupMenu editMenu() {
        var menu = new JPopupMenu();
        var cut = new JMenuItem("Вырезать");
        cut.addActionListener(event -> cut());
        var copy = new JMenuItem("Копировать");
        copy.addActionListener(event -> copy());
        var paste = new JMenuItem("Вставить");
        paste.addActionListener(event -> paste());
        var delete = new JMenuItem("Удалить");
        delete.addActionListener(event -> replaceSelection(""));
        var selectAll = new JMenuItem("Выделить всё");
        selectAll.addActionListener(event -> selectAll());
        menu.add(cut); menu.add(copy); menu.add(paste); menu.add(delete);
        menu.addSeparator(); menu.add(selectAll);
        menu.addPopupMenuListener(new PopupMenuListener() {
            @Override public void popupMenuWillBecomeVisible(PopupMenuEvent event) {
                boolean selected = getSelectionStart() != getSelectionEnd();
                boolean editable = isEnabled() && isEditable();
                cut.setEnabled(editable && selected);
                copy.setEnabled(isEnabled() && selected);
                paste.setEnabled(pasteProvider.isPasteEnabled(DataContext.EMPTY_CONTEXT));
                delete.setEnabled(editable && selected);
                selectAll.setEnabled(isEnabled() && getDocument().getLength() > 0);
            }
            @Override public void popupMenuWillBecomeInvisible(PopupMenuEvent event) { }
            @Override public void popupMenuCanceled(PopupMenuEvent event) { }
        });
        return menu;
    }

    @Override public void uiDataSnapshot(DataSink sink) {
        sink.set(PlatformDataKeys.PASTE_PROVIDER, pasteProvider);
    }

    @Override public void paste() {
        if (!isEditable() || !isEnabled() || getTransferHandler() == null) return;
        var contents = clipboard.get();
        if (contents != null) getTransferHandler().importData(this, contents);
    }
}
