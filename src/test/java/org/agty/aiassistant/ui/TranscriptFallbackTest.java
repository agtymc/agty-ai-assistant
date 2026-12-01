package org.agty.aiassistant.ui;

import com.intellij.openapi.project.ProjectManager;
import com.intellij.testFramework.TestApplicationManager;
import org.agty.aiassistant.settings.ChatAppearance;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class TranscriptFallbackTest {
    private static final class Browser implements TranscriptBrowser {
        final JPanel panel = new JPanel();
        boolean disposed;
        boolean failUpdate;
        public JComponent component() { return panel; }
        public void resetScroll() { }
        public void update(String html, boolean follow) { if (failUpdate) throw new IllegalStateException("Renderer stopped"); }
        public void dispose() { disposed = true; }
    }
    @Test void defaultAndMigratedAppearanceNeverStartNativeBrowser() throws Exception {
        TestApplicationManager.getInstance();
        SwingUtilities.invokeAndWait(() -> {
            var settings = ChatAppearance.getInstance(); var previous = settings.getState();
            var xml = new org.jdom.Element("state").addContent(new org.jdom.Element("option").setAttribute("name", "fontSize").setAttribute("value", "16"));
            var migrated = com.intellij.util.xmlb.XmlSerializer.deserialize(xml, ChatAppearance.Data.class);
            assertEquals(16, migrated.fontSize);
            assertFalse(migrated.useJcef); settings.update(migrated);
            var view = new ChatTranscript(ProjectManager.getInstance().getDefaultProject(), value -> {}, () -> Path.of("."),
                    (activate, failed) -> { throw new AssertionError("Must not initialize JCEF without opt-in"); });
            try { view.message("Вы", "kept"); assertEquals("kept", view.snapshot().getFirst().markdown); }
            finally { view.dispose(); settings.update(previous); }
        });
    }
    @Test void browserFailureKeepsTranscriptAndDoesNotRestartBrokenRuntime() throws Exception {
        TestApplicationManager.getInstance();
        SwingUtilities.invokeAndWait(() -> {
            var settings = ChatAppearance.getInstance(); var previous = settings.getState();
            var enabled = new ChatAppearance.Data(); enabled.useJcef = true; settings.update(enabled);
            var browser = new Browser(); var failure = new AtomicReference<Runnable>(); var calls = new AtomicInteger();
            var status = new AtomicReference<String>();
            var view = new ChatTranscript(ProjectManager.getInstance().getDefaultProject(), status::set, () -> Path.of("."),
                    (activate, failed) -> { calls.incrementAndGet(); failure.set(failed); return browser; });
            try {
                view.message("Вы", "draft-safe"); failure.get().run();
                view.message("Codex", "answer after GPU failure");
                assertTrue(browser.disposed); assertNull(browser.panel.getParent());
                assertEquals(2, view.snapshot().size()); assertTrue(status.get().contains("Swing"));
                render(view);
                assertTrue(swingText(view).contains("answer after GPU failure"), "Fallback must render the preserved messages");
                assertEquals(1, calls.get(), "Must not repeatedly create clients in a shutting-down JCEF runtime");
                assertEquals("answer after GPU failure", view.snapshot().getLast().markdown);
            } finally { view.dispose(); settings.update(previous); }
        });
    }
    @Test void browserInitializationErrorFallsBackWithoutLosingNewMessages() throws Exception {
        TestApplicationManager.getInstance();
        SwingUtilities.invokeAndWait(() -> {
            var settings = ChatAppearance.getInstance(); var previous = settings.getState();
            var enabled = new ChatAppearance.Data(); enabled.useJcef = true; settings.update(enabled);
            var view = new ChatTranscript(ProjectManager.getInstance().getDefaultProject(), value -> {}, () -> Path.of("."),
                    (activate, failed) -> { throw new IllegalStateException("SHUTTING_DOWN"); });
            try {
                view.message("Codex", "still usable"); render(view);
                assertTrue(swingText(view).contains("still usable"));
            }
            finally { view.dispose(); settings.update(previous); }
        });
    }
    @Test void updateFailureRendersTheAnswerInSwing() throws Exception {
        TestApplicationManager.getInstance();
        SwingUtilities.invokeAndWait(() -> {
            var settings = ChatAppearance.getInstance(); var previous = settings.getState();
            var enabled = new ChatAppearance.Data(); enabled.useJcef = true; settings.update(enabled);
            var browser = new Browser(); browser.failUpdate = true;
            var view = new ChatTranscript(ProjectManager.getInstance().getDefaultProject(), value -> {}, () -> Path.of("."),
                    (activate, failed) -> browser);
            try {
                view.message("Codex", "preserved after failed update"); render(view); render(view);
                assertTrue(browser.disposed);
                assertTrue(swingText(view).contains("preserved after failed update"));
            } finally { view.dispose(); settings.update(previous); }
        });
    }
    private static void render(ChatTranscript view) {
        try { var method = ChatTranscript.class.getDeclaredMethod("render"); method.setAccessible(true); method.invoke(view); }
        catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
    private static String swingText(ChatTranscript view) {
        var scroll = java.util.Arrays.stream(view.getComponents()).filter(JScrollPane.class::isInstance)
                .map(JScrollPane.class::cast).findFirst().orElseThrow();
        return ((JEditorPane) scroll.getViewport().getView()).getText();
    }
}
