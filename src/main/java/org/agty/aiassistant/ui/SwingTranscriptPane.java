package org.agty.aiassistant.ui;

import com.intellij.ide.CopyProvider;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.util.SystemInfo;
import org.agty.aiassistant.settings.ChatAppearance;
import javax.swing.*;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.text.DefaultEditorKit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.*;

/** Read-only text with native selection and IDEA clipboard actions. */
final class SwingTranscriptPane extends JEditorPane implements UiDataProvider {
    private boolean dragging;
    private Runnable selectionReleased = () -> {};
    private final CopyProvider copyProvider = new CopyProvider() {
        @Override public ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.EDT; }
        @Override public boolean isCopyEnabled(DataContext context) { return getSelectionStart() != getSelectionEnd(); }
        @Override public boolean isCopyVisible(DataContext context) { return true; }
        @Override public void performCopy(DataContext context) { copySelection(); }
    };

    SwingTranscriptPane() {
        setFocusable(true);
        addCaretListener(event -> { if (!hasSelectionOrDrag()) selectionReleased.run(); });
        addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) {
                if (SwingUtilities.isLeftMouseButton(event)) { dragging = true; requestFocusInWindow(); }
            }
            @Override public void mouseReleased(MouseEvent event) {
                if (SwingUtilities.isLeftMouseButton(event)) {
                    dragging = false;
                    if (!hasSelectionOrDrag()) selectionReleased.run();
                }
            }
        });
        var copy = new AbstractAction("Копировать") {
            @Override public void actionPerformed(ActionEvent event) { copySelection(); }
        };
        getActionMap().put(DefaultEditorKit.copyAction, copy);
        for (int mask : new int[]{InputEvent.CTRL_DOWN_MASK, InputEvent.META_DOWN_MASK}) {
            getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_C, mask), DefaultEditorKit.copyAction);
            getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_A, mask), DefaultEditorKit.selectAllAction);
        }
        var popup = new JPopupMenu();
        var copyItem = new JMenuItem(copy);
        copyItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_C, SystemInfo.isMac ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK));
        popup.add(copyItem);
        var all = new JMenuItem("Выделить всё");
        all.addActionListener(event -> { requestFocusInWindow(); selectAll(); });
        popup.add(all);
        popup.addPopupMenuListener(new PopupMenuListener() {
            @Override public void popupMenuWillBecomeVisible(PopupMenuEvent event) {
                copyItem.setEnabled(getSelectionStart() != getSelectionEnd());
                all.setEnabled(getDocument().getLength() > 0);
            }
            @Override public void popupMenuWillBecomeInvisible(PopupMenuEvent event) { }
            @Override public void popupMenuCanceled(PopupMenuEvent event) { }
        });
        setComponentPopupMenu(popup);
        addFocusListener(new FocusAdapter() {
            @Override public void focusLost(FocusEvent event) {
                // The operating system may deliver the matching mouse release to another window.
                dragging = false;
                var next = event.getOppositeComponent();
                // A popup or an application switch must not destroy text awaiting Copy.
                if (event.isTemporary() || next == null || next == popup || SwingUtilities.isDescendingFrom(next, popup)) {
                    if (!hasSelectionOrDrag()) selectionReleased.run();
                    return;
                }
                setCaretPosition(getCaretPosition());
                selectionReleased.run();
            }
        });
    }

    @Override public void uiDataSnapshot(DataSink sink) { sink.set(PlatformDataKeys.COPY_PROVIDER, copyProvider); }
    @Override public boolean getScrollableTracksViewportWidth() { return ChatAppearance.getInstance().getState().wrapCode; }
    boolean hasSelectionOrDrag() { return dragging || getSelectionStart() != getSelectionEnd(); }
    void onSelectionReleased(Runnable callback) { selectionReleased = callback; }
    void resetSelection() { dragging = false; setCaretPosition(0); }
    @Override public String getSelectedText() {
        return TranscriptClipboard.selectedText(this);
    }

    private void copySelection() {
        String selected = getSelectedText();
        if (selected != null && !selected.isEmpty())
            CopyPasteManager.getInstance().setContents(new StringSelection(selected));
    }
}
