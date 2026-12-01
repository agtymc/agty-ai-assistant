package org.agty.aiassistant.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.TestApplicationManager;
import com.intellij.ui.scale.JBUIScale;
import org.agty.aiassistant.chat.ChatEvent;
import org.agty.aiassistant.chat.ChatSessions;
import org.agty.aiassistant.chat.ProjectIdentity;
import org.agty.aiassistant.settings.ChatAppearance;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import javax.swing.text.GlyphView;
import javax.swing.text.View;
import java.awt.*;
import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.*;

class ChatTypographyTest {
    @Test void inputAndRenderedMessagesUseSameFontAndMetricsAtEveryUiScale() throws Exception {
        TestApplicationManager.getInstance();
        SwingUtilities.invokeAndWait(() -> {
            var project = ProjectManager.getInstance().getDefaultProject();
            var settings = ChatAppearance.getInstance(); var previousAppearance = settings.getState();
            float previousScale = JBUIScale.scale(1f);
            var sessions = ApplicationManager.getApplication().getService(ChatSessions.class);
            String projectId = ProjectIdentity.getInstance(project).stableId(project);
            var previousSessions = sessions.getState().projects.remove(projectId);
            try {
                JBUIScale.setUserScaleFactor(1f);
                var appearance = new ChatAppearance.Data();
                appearance.font = Font.SERIF;
                appearance.activitySize = 11;
                appearance.codeFont = Font.MONOSPACED;
                appearance.codeSize = 13;
                settings.update(appearance);
                var panel = new AiAssistantChatPanel(project, () -> { throw new AssertionError("No Codex request expected"); });
                try {
                    var input = component(panel, ChatComposerInput.class);
                    var transcript = component(panel, ChatTranscript.class);
                    var view = component(transcript, JEditorPane.class);
                    assertEquals(Boolean.TRUE, view.getClientProperty(JEditorPane.W3C_LENGTH_UNITS),
                            "Swing's legacy CSS px multiplier must not enlarge transcript text");
                    transcript.clear();
                    transcript.message("Вы", "UserSample");
                    transcript.message("Codex", "AnswerSample\n\n`InlineSample`\n\n```text\nBlockSample\n```");
                    transcript.event("request", "Codex", new ChatEvent(ChatEvent.Kind.ACTIVITY, "tool", "Tool", "ActivitySample", true));
                    render(transcript); layoutText(view);
                    for (float scale : new float[]{1f, 1.5f, 2f}) {
                        JBUIScale.setUserScaleFactor(scale);
                        int scaledSize = Math.round(appearance.fontSize * scale);
                        // No settings update or manual render here: both open views must react to live IDE scaling.
                        PlatformTestUtil.waitWithEventsDispatching("Transcript did not follow the IDE scale",
                                () -> view.getFont().getSize() == scaledSize, 5);
                        layoutText(view);
                        assertEquals(scaledSize, input.getFont().getSize());
                        assertEquals(scaledSize, renderedFont(view, "AnswerSample").getSize());
                        for (int configuredSize : new int[]{14, 18}) {
                            // Also verify changing appearance updates an already open composer/transcript.
                            appearance.fontSize = configuredSize; settings.update(appearance);
                            render(transcript); layoutText(view);
                            int expectedSize = Math.round(configuredSize * scale);
                            assertEquals(expectedSize, input.getFont().getSize());
                            for (String message : new String[]{"UserSample", "AnswerSample"}) {
                                Font rendered = renderedFont(view, message);
                                assertEquals(input.getFont().getFamily(), rendered.getFamily(), message);
                                assertEquals(input.getFont().getSize(), rendered.getSize(), message + " at " + scale);
                                assertEquals(input.getFont().getStyle(), rendered.getStyle(), message);
                                var inputMetrics = input.getFontMetrics(input.getFont());
                                var renderedMetrics = view.getFontMetrics(rendered);
                                assertEquals(inputMetrics.stringWidth("Agty Шрифт 123"), renderedMetrics.stringWidth("Agty Шрифт 123"));
                                assertEquals(inputMetrics.getHeight(), renderedMetrics.getHeight());
                                assertEquals(inputMetrics.getAscent(), renderedMetrics.getAscent());
                            }
                            assertEquals(Math.round(appearance.activitySize * scale), renderedFont(view, "ActivitySample").getSize());
                            for (String sample : new String[]{"InlineSample", "BlockSample"}) {
                                Font code = renderedFont(view, sample);
                                assertEquals(Math.round(appearance.codeSize * scale), code.getSize(), sample);
                                assertEquals(Font.MONOSPACED, code.getFamily(), sample);
                            }
                        }
                    }
                } finally { panel.dispose(); }
            } finally {
                settings.update(previousAppearance); JBUIScale.setUserScaleFactor(previousScale);
                sessions.getState().projects.remove(projectId);
                if (previousSessions != null) sessions.getState().projects.put(projectId, previousSessions);
            }
        });
    }

    @Test void scaleCallbacksRunOnEdtAndUnsubscribeCancelsQueuedUpdates() throws Exception {
        TestApplicationManager.getInstance();
        float previousScale = JBUIScale.scale(1f);
        SwingUtilities.invokeAndWait(() -> JBUIScale.setUserScaleFactor(1f));
        var callbacks = new java.util.concurrent.atomic.AtomicInteger();
        var deliveredOnEdt = new java.util.concurrent.atomic.AtomicBoolean();
        Runnable unsubscribe = ChatTypography.onScaleChange(() -> {
            deliveredOnEdt.set(SwingUtilities.isEventDispatchThread()); callbacks.incrementAndGet();
        });
        try {
            JBUIScale.setUserScaleFactor(1.5f);
            SwingUtilities.invokeAndWait(() -> { });
            assertEquals(1, callbacks.get()); assertTrue(deliveredOnEdt.get());
            unsubscribe.run(); unsubscribe.run();
            var cancelled = new java.util.concurrent.atomic.AtomicInteger();
            Runnable cancel = ChatTypography.onScaleChange(cancelled::incrementAndGet);
            try {
                SwingUtilities.invokeAndWait(() -> {
                    // Hold the EDT until the background event is queued, then dispose its owner.
                    var changer = new Thread(() -> JBUIScale.setUserScaleFactor(2f)); changer.start();
                    try { changer.join(5000); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
                    assertFalse(changer.isAlive()); cancel.run();
                });
                SwingUtilities.invokeAndWait(() -> { });
                assertEquals(0, cancelled.get()); assertEquals(1, callbacks.get());
            } finally { cancel.run(); }
        } finally {
            unsubscribe.run();
            SwingUtilities.invokeAndWait(() -> JBUIScale.setUserScaleFactor(previousScale));
        }
    }

    private static void render(ChatTranscript transcript) {
        try {
            var method = ChatTranscript.class.getDeclaredMethod("render"); method.setAccessible(true); method.invoke(transcript);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void layoutText(JEditorPane pane) {
        pane.setSize(1000, 2000);
        var image = new BufferedImage(1000, 2000, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try { pane.paint(graphics); } finally { graphics.dispose(); }
    }

    private static Font renderedFont(JEditorPane pane, String sample) {
        try {
            String text = pane.getDocument().getText(0, pane.getDocument().getLength());
            int offset = text.indexOf(sample); assertTrue(offset >= 0, "Missing rendered sample: " + sample);
            GlyphView glyph = glyphAt(pane.getUI().getRootView(pane), offset);
            assertNotNull(glyph, "No laid out glyph at " + sample);
            return glyph.getFont();
        } catch (javax.swing.text.BadLocationException e) { throw new AssertionError(e); }
    }

    private static GlyphView glyphAt(View view, int offset) {
        if (offset < view.getStartOffset() || offset >= view.getEndOffset()) return null;
        if (view instanceof GlyphView glyph) return glyph;
        for (int i = 0; i < view.getViewCount(); i++) {
            GlyphView glyph = glyphAt(view.getView(i), offset); if (glyph != null) return glyph;
        }
        return null;
    }

    private static <T extends Component> T component(Container parent, Class<T> type) {
        if (type.isInstance(parent)) return type.cast(parent);
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child)) return type.cast(child);
            if (child instanceof Container container) {
                T result = component(container, type); if (result != null) return result;
            }
        }
        return null;
    }
}
