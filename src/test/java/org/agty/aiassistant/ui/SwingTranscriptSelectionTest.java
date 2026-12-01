package org.agty.aiassistant.ui;

import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.PlatformDataKeys;
import com.intellij.openapi.actionSystem.impl.Utils;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.TestApplicationManager;
import org.agty.aiassistant.chat.ChatEvent;
import org.agty.aiassistant.chat.ChatSessions;
import org.agty.aiassistant.settings.ChatAppearance;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.HyperlinkEvent;
import javax.swing.event.PopupMenuEvent;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.FocusEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Regressions in the default Swing renderer, without starting Chromium or calling Codex. */
class SwingTranscriptSelectionTest {
    private static Project project;

    @BeforeAll static void setup() throws Exception {
        TestApplicationManager.getInstance();
        SwingUtilities.invokeAndWait(() -> project = ProjectManager.getInstance().getDefaultProject());
        PlatformTestUtil.waitForAllBackgroundActivityToCalmDown();
    }

    @Test void statusOnlySynchronizationDoesNotRewriteDocumentOrResetCaret() throws Exception {
        withTranscript((chat, pane) -> {
            var message = message("one", "Stable answer");
            chat.synchronize(List.of(message));
            render(chat);
            pane.setCaretPosition(plainText(pane).indexOf("answer"));
            int position = pane.getCaretPosition();
            var changes = countDocumentChanges(pane);

            for (int i = 0; i < 3; i++) {
                chat.synchronize(List.of(message("one", "Stable answer")));
                render(chat);
            }

            assertEquals(0, changes.get(), "Status-only updates must not remove/reinsert the HTML document");
            assertEquals(position, pane.getCaretPosition());
        });
    }

    @Test void selectionSurvivesStreamAndReceivesLatestResultAfterItIsReleased() throws Exception {
        withTranscript((chat, pane) -> {
            chat.event("request", "Codex", response("Select this phrase", false));
            render(chat);
            select(pane, "this phrase");
            int dot = pane.getCaret().getDot(), mark = pane.getCaret().getMark();
            var changes = countDocumentChanges(pane);

            chat.event("request", "Codex", response("Select this phrase, intermediate", false));
            render(chat);
            chat.event("request", "Codex", response("Select this phrase, final streamed answer", true));
            chat.message("Вы", "Next message");
            render(chat);

            assertEquals("this phrase", pane.getSelectedText());
            assertEquals(dot, pane.getCaret().getDot());
            assertEquals(mark, pane.getCaret().getMark());
            assertEquals(0, changes.get(), "Streaming must not replace the document while a user selects text");
            assertFalse(plainText(pane).contains("final streamed answer"));
            assertEquals("Select this phrase, final streamed answer", chat.snapshot().getFirst().markdown,
                    "Deferring display must not lose incoming content");

            pane.setCaretPosition(pane.getSelectionEnd());
            PlatformTestUtil.waitWithEventsDispatching("Latest stream was not displayed after selection collapsed",
                    () -> plainText(pane).contains("final streamed answer") && plainText(pane).contains("Next message"), 5);
            assertFalse(plainText(pane).contains("intermediate"));
        });
    }

    @Test void mousePressProtectsDocumentBeforeSelectionStartsAndReleaseFlushesLatest() throws Exception {
        withTranscript((chat, pane) -> {
            chat.event("request", "Codex", response("Mouse selection begins here", false));
            render(chat);
            pane.setSize(400, 400);
            int position = plainText(pane).indexOf("begins");
            var rectangle = pane.modelToView2D(position);
            assertNotNull(rectangle);
            int x = (int) rectangle.getX(), y = (int) rectangle.getCenterY();
            var changes = countDocumentChanges(pane);

            pane.dispatchEvent(new MouseEvent(pane, MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(),
                    InputEvent.BUTTON1_DOWN_MASK, x, y, 1, false, MouseEvent.BUTTON1));
            assertNull(pane.getSelectedText(), "The guard must work before a drag creates a nonempty selection");
            chat.event("request", "Codex", response("Latest answer after mouse release", true));
            render(chat);

            assertEquals(0, changes.get(), "A held mouse button must protect the document from replacement");
            assertTrue(plainText(pane).contains("Mouse selection begins here"));
            pane.dispatchEvent(new MouseEvent(pane, MouseEvent.MOUSE_RELEASED, System.currentTimeMillis(),
                    0, x, y, 1, false, MouseEvent.BUTTON1));

            PlatformTestUtil.waitWithEventsDispatching("Mouse release did not display the latest answer",
                    () -> pane.getText().contains("Latest answer after mouse release"), 5);
            assertNull(pane.getSelectedText());
        });
    }

    @Test void permanentFocusLossToComposerReleasesSelectionAndFlushesLatest() throws Exception {
        withTranscript((chat, pane) -> {
            chat.event("request", "Codex", response("Copy this selected answer", false));
            render(chat);
            select(pane, "selected answer");
            int position = pane.getCaretPosition();
            chat.event("request", "Codex", response("Latest answer after returning to composer", true));
            render(chat);

            focusLost(pane, false, new JTextArea());

            assertNull(pane.getSelectedText());
            assertEquals(position, pane.getCaretPosition(), "A focus transfer should collapse selection in place");
            PlatformTestUtil.waitWithEventsDispatching("Returning to the composer left the transcript paused",
                    () -> pane.getText().contains("Latest answer after returning to composer"), 5);
        });
    }

    @Test void focusLossWithoutMouseReleaseDoesNotLeaveTranscriptPaused() throws Exception {
        withTranscript((chat, pane) -> {
            chat.event("request", "Codex", response("Pointer is held before selecting", false));
            render(chat);
            pane.setSize(400, 400);
            var rectangle = pane.modelToView2D(plainText(pane).indexOf("before"));
            assertNotNull(rectangle);
            pane.dispatchEvent(new MouseEvent(pane, MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(),
                    InputEvent.BUTTON1_DOWN_MASK, (int) rectangle.getX(), (int) rectangle.getCenterY(),
                    1, false, MouseEvent.BUTTON1));
            assertNull(pane.getSelectedText());
            chat.event("request", "Codex", response("Latest answer after switching applications", true));
            render(chat);
            assertTrue(plainText(pane).contains("Pointer is held before selecting"));

            // There is deliberately no MOUSE_RELEASED: it can be delivered to a different native window.
            focusLost(pane, true, null);

            PlatformTestUtil.waitWithEventsDispatching("A lost mouse release left the transcript paused",
                    () -> plainText(pane).contains("Latest answer after switching applications"), 5);
            assertNull(pane.getSelectedText());
        });
    }

    @Test void temporaryOrExternalFocusLossAndOwnCopyMenuRetainSelection() throws Exception {
        withTranscript((chat, pane) -> {
            chat.event("request", "Codex", response("Keep selected text for copying", false));
            render(chat);
            select(pane, "selected text");
            chat.event("request", "Codex", response("Deferred answer while copying", true));
            render(chat);
            var changes = countDocumentChanges(pane);

            focusLost(pane, true, new JTextArea());
            focusLost(pane, false, null);
            focusLost(pane, false, menuItem(pane.getComponentPopupMenu(), "Копировать"));
            render(chat);

            assertEquals("selected text", pane.getSelectedText());
            assertEquals(0, changes.get(), "Opening Copy or switching applications must preserve the selected document");
            assertFalse(plainText(pane).contains("Deferred answer"));
            var context = copyContext(pane);
            PlatformDataKeys.COPY_PROVIDER.getData(context).performCopy(context);
            assertEquals("selected text", clipboard());
        });
    }

    @Test void displayedCopyActionKeepsItsOriginalContentDuringDeferredRender() throws Exception {
        withTranscript((chat, pane) -> {
            chat.event("request", "Codex", response("Original visible answer", false));
            render(chat);
            select(pane, "visible");
            String href = new MarkdownRenderer((language, code) -> code).action("copy", "Original visible answer");
            chat.event("request", "Codex", response("Changed hidden answer", true));
            render(chat);

            CopyPasteManager.getInstance().setContents(new StringSelection("sentinel"));
            var event = new HyperlinkEvent(pane, HyperlinkEvent.EventType.ACTIVATED, null, href);
            for (var listener : pane.getHyperlinkListeners()) listener.hyperlinkUpdate(event);

            assertEquals("Original visible answer", clipboard(),
                    "Visible copy links must retain their action map until the corresponding document changes");
        });
    }

    @Test void switchingChatsDropsOldSelectionAndPendingText() throws Exception {
        withTranscript((chat, pane) -> {
            chat.event("request", "Codex", response("First chat selected text", false));
            render(chat);
            select(pane, "selected text");
            chat.event("request", "Codex", response("First chat deferred text", true));
            render(chat);

            chat.restore(List.of(message("other", "Second chat answer")));
            render(chat);

            assertNull(pane.getSelectedText());
            assertTrue(plainText(pane).contains("Second chat answer"));
            assertFalse(plainText(pane).contains("First chat"));
            pane.setCaretPosition(0);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            assertFalse(plainText(pane).contains("deferred text"), "A queued flush must not revive a previous chat");
        });
    }

    @Test void clearingChatDiscardsSelectionAndDeferredContent() throws Exception {
        withTranscript((chat, pane) -> {
            chat.event("request", "Codex", response("Selected old message", false));
            render(chat);
            select(pane, "old message");
            chat.event("request", "Codex", response("Deferred old message", true));
            render(chat);

            chat.clear();
            render(chat);
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();

            assertNull(pane.getSelectedText());
            assertFalse(plainText(pane).contains("old message"));
            assertTrue(chat.snapshot().isEmpty());
        });
    }

    @Test void ideCopyActionCopiesOnlySelectionAndPreservesIt() throws Exception {
        withTranscript((chat, pane) -> {
            chat.message("Codex", "Prefix selected fragment suffix");
            render(chat);
            select(pane, "selected fragment");

            var context = copyContext(pane);
            var provider = PlatformDataKeys.COPY_PROVIDER.getData(context);
            assertNotNull(provider, "The transcript must participate in IDEA's Edit/Copy action");
            assertTrue(provider.isCopyEnabled(context));
            assertTrue(provider.isCopyVisible(context));
            provider.performCopy(context);

            assertEquals("selected fragment", clipboard());
            assertEquals("selected fragment", pane.getSelectedText());
            pane.setCaretPosition(pane.getSelectionEnd());
            assertFalse(provider.isCopyEnabled(context));
        });
    }

    @Test void copyShortcutsAndContextMenuWorkInReadOnlyTranscript() throws Exception {
        withTranscript((chat, pane) -> {
            chat.message("Codex", "Selectable transcript text");
            render(chat);
            assertFalse(pane.isEditable());
            assertTrue(pane.isFocusable());
            select(pane, "transcript");

            for (int modifier : new int[] { InputEvent.CTRL_DOWN_MASK, InputEvent.META_DOWN_MASK }) {
                select(pane, "transcript");
                Object key = pane.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke(KeyEvent.VK_C, modifier));
                assertNotNull(key, "Missing copy shortcut for modifier " + modifier);
                Action action = pane.getActionMap().get(key);
                assertNotNull(action);
                CopyPasteManager.getInstance().setContents(new StringSelection("sentinel"));
                action.actionPerformed(new ActionEvent(pane, ActionEvent.ACTION_PERFORMED, "copy"));
                assertEquals("transcript", clipboard());
                Object selectAllKey = pane.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke(KeyEvent.VK_A, modifier));
                assertNotNull(selectAllKey);
                Action selectAll = pane.getActionMap().get(selectAllKey);
                assertNotNull(selectAll);
                selectAll.actionPerformed(new ActionEvent(pane, ActionEvent.ACTION_PERFORMED, "select-all"));
                assertEquals(plainText(pane), pane.getSelectedText());
            }

            JPopupMenu menu = pane.getComponentPopupMenu();
            assertNotNull(menu, "Mouse users need a selection-copy menu");
            refreshPopup(menu);
            menuItem(menu, "Выделить всё").doClick();
            assertEquals(plainText(pane), pane.getSelectedText());
            refreshPopup(menu);
            menuItem(menu, "Копировать").doClick();
            assertEquals(plainText(pane), clipboard());
        });
    }

    private static ChatEvent response(String text, boolean complete) {
        return new ChatEvent(ChatEvent.Kind.MESSAGE, "answer", "", text, complete);
    }

    private static ChatSessions.Message message(String id, String text) {
        var result = new ChatSessions.Message();
        result.id = id; result.title = "Codex"; result.markdown = text; result.complete = true;
        return result;
    }

    private static AtomicInteger countDocumentChanges(JEditorPane pane) {
        var count = new AtomicInteger();
        pane.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { count.incrementAndGet(); }
            @Override public void removeUpdate(DocumentEvent e) { count.incrementAndGet(); }
            @Override public void changedUpdate(DocumentEvent e) { count.incrementAndGet(); }
        });
        return count;
    }

    private static void select(JEditorPane pane, String text) throws Exception {
        int index = plainText(pane).indexOf(text);
        assertTrue(index >= 0, "Missing selectable text: " + text);
        pane.setCaretPosition(index);
        pane.moveCaretPosition(index + text.length());
        assertEquals(text, pane.getSelectedText());
    }

    private static String plainText(JEditorPane pane) {
        try { return pane.getDocument().getText(0, pane.getDocument().getLength()); }
        catch (javax.swing.text.BadLocationException e) { throw new AssertionError(e); }
    }

    private static DataContext copyContext(JEditorPane pane) {
        // IDEA's real IdeUiServiceImpl delegates here. The headless service used by tests returns EMPTY_CONTEXT.
        return Utils.createAsyncDataContext(pane);
    }

    private static String clipboard() { return CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor); }

    private static JMenuItem menuItem(JPopupMenu menu, String text) {
        for (Component component : menu.getComponents())
            if (component instanceof JMenuItem item && text.equals(item.getText())) return item;
        throw new AssertionError("Missing context-menu action: " + text);
    }

    private static void refreshPopup(JPopupMenu menu) {
        var event = new PopupMenuEvent(menu);
        for (var listener : menu.getPopupMenuListeners()) listener.popupMenuWillBecomeVisible(event);
    }

    private static void focusLost(JEditorPane pane, boolean temporary, Component opposite) {
        var event = new FocusEvent(pane, FocusEvent.FOCUS_LOST, temporary, opposite);
        // Exercise real component listeners without starting a native IDE window in the test process.
        for (var listener : pane.getFocusListeners()) listener.focusLost(event);
    }

    private static JEditorPane findPane(Container container) {
        for (Component child : container.getComponents()) {
            if (child instanceof JEditorPane pane) return pane;
            if (child instanceof Container nested) {
                JEditorPane pane = findPane(nested);
                if (pane != null) return pane;
            }
        }
        return null;
    }

    private static void render(ChatTranscript chat) throws Exception {
        var method = ChatTranscript.class.getDeclaredMethod("render");
        method.setAccessible(true);
        try { method.invoke(chat); }
        catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception exception) throw exception;
            if (e.getCause() instanceof Error error) throw error;
            throw e;
        }
    }

    @FunctionalInterface private interface TranscriptCheck {
        void run(ChatTranscript chat, JEditorPane pane) throws Exception;
    }

    private static void withTranscript(TranscriptCheck check) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var appearance = ChatAppearance.getInstance();
            var previous = appearance.getState();
            appearance.loadState(new ChatAppearance.Data());
            var chat = new ChatTranscript(project, status -> {});
            try {
                JEditorPane pane = findPane(chat);
                assertNotNull(pane);
                check.run(chat, pane);
            } catch (Exception e) { throw new AssertionError(e); }
            finally { chat.dispose(); appearance.loadState(previous); }
        });
    }
}
