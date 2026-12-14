package org.agty.aiassistant.ui;

import com.intellij.openapi.project.ProjectManager;
import com.intellij.testFramework.TestApplicationManager;
import org.agty.aiassistant.chat.ChatSessions;
import org.agty.aiassistant.execution.TaskRunner;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.*;
import static org.junit.jupiter.api.Assertions.*;

class QueueDialogTest {
    @BeforeAll static void setup() { TestApplicationManager.getInstance(); }
    @Test void explicitSaveAndWindowClosureProtectQueueEdits() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var session = new ChatSessions.Session(); session.queuedMessages.addAll(java.util.List.of("first", "second"));
            try (var runner = new TaskRunner(Runnable::run); var pause = runner.pauseQueue(session)) {
                var dialog = new QueueDialog(ProjectManager.getInstance().getDefaultProject(), runner, session, text -> true);
                try {
                    var root = dialog.createCenterPanel(); var detail = find(root, JTextArea.class); var save = button(root, "Сохранить");
                    assertFalse(save.isEnabled()); detail.setText("edited");
                    assertTrue(save.isEnabled()); assertEquals("first", session.queuedMessages.getFirst());
                    detail.setText("first"); assertFalse(save.isEnabled());
                    detail.setText("edited"); save.doClick();
                    assertEquals("edited", session.queuedMessages.getFirst()); assertFalse(save.isEnabled());
                    detail.setText("auto saved");
                    find(root, JList.class).setSelectedIndex(1);
                    assertEquals("auto saved", session.queuedMessages.getFirst());
                    assertEquals("second", detail.getText()); assertFalse(save.isEnabled());
                    button(root, "↑").doClick(); assertEquals(java.util.List.of("second", "auto saved"), session.queuedMessages);
                    button(root, "↓").doClick(); assertEquals(java.util.List.of("auto saved", "second"), session.queuedMessages);
                    var toggle = find(root, JToggleButton.class); toggle.doClick(); assertTrue(session.queuePaused);
                    assertEquals("Продолжить", toggle.getText());
                    assertTrue(toggle.getBackground().getGreen() > toggle.getBackground().getRed());
                    var banner = java.util.Arrays.stream(root.getComponents()).filter(c -> "queue-edit-waiting".equals(c.getName())).findFirst().orElseThrow();
                    assertTrue(banner.isVisible());
                    toggle.doClick(); assertFalse(banner.isVisible()); assertEquals("Пауза", toggle.getText()); toggle.doClick();
                    assertNotNull(button(root, "Добавить"));
                    assertEquals(JSplitPane.HORIZONTAL_SPLIT, find(root, JSplitPane.class).getOrientation());
                    root.setSize(root.getPreferredSize()); layoutTree(root);
                    for (String label : java.util.List.of("Добавить", "↑", "↓")) {
                        var control = button(root, label);
                        assertTrue(control.getX() >= 0 && control.getX() + control.getWidth() <= control.getParent().getWidth(), label + " is clipped");
                    }
                    var split = find(root, JSplitPane.class);
                    assertTrue(split.getLeftComponent().getWidth() >= com.intellij.util.ui.JBUI.scale(400));
                    assertTrue(((JComponent) split.getRightComponent()).getInsets().left >= com.intellij.util.ui.JBUI.scale(16));
                } finally { dialog.doOKAction(); runner.close(); }
                assertFalse(session.queuePaused, "Closing the inspector resumes the queue");
            } catch (Exception e) { throw new AssertionError(e); }
        });
    }
    @Test void waitingBannerDisappearsAfterSaveWithoutClearingManualPause(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var session = new ChatSessions.Session();
            try (var runner = new TaskRunner(Runnable::run)) {
                var lease = runner.pauseQueue(session);
                runner.enqueue(session, () -> new org.agty.aiassistant.chat.ChatProvider.Request() {
                    public void run(java.nio.file.Path root, String text, java.util.function.Consumer<org.agty.aiassistant.chat.ChatEvent> events) { }
                    public void cancel() { }
                }, directory, "original", "original", "Fixture", false);
                var dialog = new QueueDialog(ProjectManager.getInstance().getDefaultProject(), runner, session);
                try {
                    var root = dialog.createCenterPanel(); var detail = find(root, JTextArea.class);
                    detail.setText("changed"); lease.close();
                    assertTrue(runner.queueWaitingForEdits(session)); assertFalse(session.queuePaused);
                    var refresh = QueueDialog.class.getDeclaredMethod("refreshQueue"); refresh.setAccessible(true); refresh.invoke(dialog);
                    var banner = java.util.Arrays.stream(root.getComponents()).filter(c -> "queue-edit-waiting".equals(c.getName())).findFirst().orElseThrow();
                    assertTrue(banner.isVisible());
                    runner.setQueuePaused(session, true); refresh.invoke(dialog); assertTrue(session.queuePaused);
                    button(root, "Сохранить").doClick();
                    assertFalse(runner.queueWaitingForEdits(session)); assertTrue(banner.isVisible(), "Manual pause must retain the prominent warning");
                    assertTrue(find((Container) banner, JLabel.class).getText().contains("Продолжить"));
                    assertTrue(session.queuePaused); assertEquals(java.util.List.of("changed"), runner.queuedMessages(session));
                } finally { dialog.close(0); runner.close(); lease.close(); }
            } catch (Exception error) { throw new AssertionError(error); }
        });
    }
    @Test void closingSavesLastEditsAndStartsTheQueue(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
        try (var runner = new TaskRunner(Runnable::run)) {
            var session = new ChatSessions.Session(); var delivered = new java.util.concurrent.CountDownLatch(1);
            var received = new java.util.concurrent.atomic.AtomicReference<String>();
            runner.setQueuePaused(session, true);
            runner.enqueue(session, () -> new org.agty.aiassistant.chat.ChatProvider.Request() {
                public void run(java.nio.file.Path root, String text, java.util.function.Consumer<org.agty.aiassistant.chat.ChatEvent> events) { received.set(text); delivered.countDown(); }
                public void cancel() { }
            }, directory, "before", "before", "Fixture", false);
            SwingUtilities.invokeAndWait(() -> {
                var dialog = new QueueDialog(ProjectManager.getInstance().getDefaultProject(), runner, session);
                find(dialog.createCenterPanel(), JTextArea.class).setText("saved on closing");
                dialog.doCancelAction();
                assertTrue(dialog.isDisposed()); assertFalse(session.queuePaused);
            });
            assertTrue(delivered.await(2, java.util.concurrent.TimeUnit.SECONDS)); assertEquals("saved on closing", received.get());
        }
    }
    @Test void failedAutosaveKeepsWindowOpenAndQueuePaused() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var session = new ChatSessions.Session(); session.queuedMessages.add("original");
            try (var runner = new TaskRunner(Runnable::run)) {
                runner.setQueuePaused(session, true);
                var dialog = new QueueDialog(ProjectManager.getInstance().getDefaultProject(), runner, session);
                try {
                    var text = find(dialog.createCenterPanel(), JTextArea.class); text.setText("");
                    dialog.doOKAction(); assertFalse(dialog.isDisposed()); assertTrue(session.queuePaused);
                    assertEquals(java.util.List.of("original"), session.queuedMessages);
                    text.setText("corrected"); dialog.doOKAction();
                    assertTrue(dialog.isDisposed()); assertFalse(session.queuePaused);
                    assertEquals(java.util.List.of("corrected"), session.queuedMessages);
                } finally { if (!dialog.isDisposed()) dialog.close(0); }
            }
        });
    }
    private static void layoutTree(Container root) {
        root.doLayout(); for (var child : root.getComponents()) if (child instanceof Container container) layoutTree(container);
    }
    private static JButton button(Container root, String text) {
        for (var child : root.getComponents()) {
            if (child instanceof JButton b && b.getText().equals(text)) return b;
            if (child instanceof Container c) { var found = button(c, text); if (found != null) return found; }
        }
        return null;
    }
    private static <T> T find(Container root, Class<T> type) {
        for (var child : root.getComponents()) {
            if (type.isInstance(child)) return type.cast(child);
            if (child instanceof Container c) { var found = find(c, type); if (found != null) return found; }
        }
        return null;
    }
}
