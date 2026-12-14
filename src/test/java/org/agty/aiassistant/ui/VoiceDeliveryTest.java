package org.agty.aiassistant.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.TestApplicationManager;
import org.agty.aiassistant.chat.*;
import org.agty.aiassistant.execution.ChatExecutionService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;

class VoiceDeliveryTest {
    @TempDir Path root;
    @BeforeAll static void setup() { TestApplicationManager.getInstance(); }
    @Test void sendsCorrectedTextAndQueuesAnotherMessageWithoutSendingOrLosingTypedDraft() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var project = ProjectManager.getInstance().getDefaultProject();
            String key = ProjectIdentity.getInstance(project).stableId(project);
            var store = ApplicationManager.getApplication().getService(ChatSessions.class); var previous = store.getState().projects.remove(key);
            var sessions = store.project(key); sessions.writeAccess = false;
            var session = sessions.current(); session.providerId = "voice-fixture"; session.workingDirectory = root.toString();
            var prompt = new AtomicReference<String>(); var released = new CountDownLatch(1);
            ChatProvider provider = new ChatProvider() {
                public String name() { return "Voice fixture"; }
                public Request newRequest() { return new Request() {
                    public void run(Path directory, String text, Consumer<ChatEvent> events) throws Exception { prompt.set(text); released.await(); }
                    public void cancel() { released.countDown(); }
                }; }
            };
            var panel = new AiAssistantChatPanel(project, List.of(new ChatProviderRegistry.Choice("voice-fixture", "Fixture", () -> provider)), false);
            var runner = project.getService(ChatExecutionService.class).runner();
            try {
                var input = editor(panel); input.setText("Ручной черновик не отправлять");
                var insert = AiAssistantChatPanel.class.getDeclaredMethod("insertVoiceDraft", String.class); insert.setAccessible(true);
                insert.invoke(panel, "Только вставить");
                assertEquals("Ручной черновик не отправлять\n\nТолько вставить", input.getText()); assertNull(prompt.get());
                input.setText("Ручной черновик не отправлять");
                input.setCaretPosition(12); input.moveCaretPosition(2);
                var method = AiAssistantChatPanel.class.getDeclaredMethod("deliverVoice", String.class); method.setAccessible(true);
                method.invoke(panel, "Исправленный голосовой запрос");
                PlatformTestUtil.waitWithEventsDispatching("No voice request", () -> prompt.get() != null, 5);
                assertTrue(prompt.get().contains("Исправленный голосовой запрос")); assertFalse(prompt.get().contains("Ручной черновик"));
                assertEquals("Ручной черновик не отправлять", input.getText());
                assertEquals(2, input.getCaret().getDot()); assertEquals(12, input.getCaret().getMark());
                var enqueue = AiAssistantChatPanel.class.getDeclaredMethod("deliverVoice", String.class, boolean.class); enqueue.setAccessible(true);
                enqueue.invoke(panel, "/clear", true);
                assertEquals(2, input.getCaret().getDot()); assertEquals(12, input.getCaret().getMark());
                assertEquals(List.of("/clear"), runner.queuedMessages(session));
                assertSame(session, sessions.current(), "Voice text must not execute a slash command");
                assertEquals("Ручной черновик не отправлять", input.getText()); assertEquals(input.getText(), session.draft);
            } catch (Exception e) { throw new AssertionError(e); }
            finally {
                try (var paused = runner.pauseQueue(session)) {
                    while (!runner.queuedMessages(session).isEmpty()) runner.removeQueued(session, 0);
                    runner.cancel(session.id); released.countDown();
                    if (runner.task(session.id) != null) PlatformTestUtil.waitWithEventsDispatching("Voice fixture did not stop", () -> !runner.task(session.id).active(), 5);
                } catch (Exception e) { throw new AssertionError(e); }
                finally {
                    panel.dispose(); runner.forgetSessions(java.util.Set.of(session.id));
                    store.getState().projects.remove(key); if (previous != null) store.getState().projects.put(key, previous);
                }
            }
        });
    }
    private static ChatComposerInput editor(Container root) {
        for (var child : root.getComponents()) {
            if (child instanceof ChatComposerInput editor) return editor;
            if (child instanceof Container container) { var editor = editor(container); if (editor != null) return editor; }
        }
        return null;
    }
}
