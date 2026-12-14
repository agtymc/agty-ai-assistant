package org.agty.aiassistant.ui;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.TestApplicationManager;
import org.agty.aiassistant.chat.ChatEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class ChatRenderingTest {
    @Test void delayedContextFromAnotherChatCannotOverwriteSameNamedFileContext() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var store = com.intellij.openapi.application.ApplicationManager.getApplication().getService(org.agty.aiassistant.chat.ChatSessions.class);
            var previous = store.getState().projects.remove(projectKey());
            var panel = new AiAssistantChatPanel(project, () -> { throw new AssertionError("No model call"); });
            try {
                var sessions = store.project(projectKey()); var first = sessions.current(); var second = sessions.create();
                panel.selectSessionById(second.id);
                var own = new org.agty.aiassistant.context.ContextItem("Git diff", "same.txt", 0, 0, "second chat data");
                panel.addCollectedContext(second, new org.agty.aiassistant.context.CollectedContext(java.util.List.of(own), java.util.List.of()));
                var stale = new org.agty.aiassistant.context.ContextItem("Git diff", "same.txt", 0, 0, "private first chat data");
                panel.addCollectedContext(first, new org.agty.aiassistant.context.CollectedContext(java.util.List.of(stale), java.util.List.of()));
                assertEquals(1, second.contextSources.size());
                assertEquals("second chat data", second.contextSources.getFirst().text);
                var staged = new org.agty.aiassistant.context.ContextItem("Git diff staged", "same.txt", 0, 0, "staged second chat data");
                panel.addCollectedContext(second, new org.agty.aiassistant.context.CollectedContext(java.util.List.of(staged), java.util.List.of()));
                assertEquals(2, second.contextSources.size(), "Distinct staged/unstaged sources for the same path must coexist");
            } finally {
                panel.dispose(); store.getState().projects.remove(projectKey());
                if (previous != null) store.getState().projects.put(projectKey(), previous);
            }
        });
    }
    private static String projectKey() {
        return org.agty.aiassistant.chat.ProjectIdentity.getInstance(project).stableId(project);
    }
    @Test void writerRejectionRestoresComposerWithoutReplacingNewDraftOrRestoringClearedText() throws Exception {
        checkWriterDraftRecovery(false, "");
        checkWriterDraftRecovery(false, "new unsent text");
    }
    @Test void backgroundWriterRejectionDoesNotOverwriteSelectedChatsComposer() throws Exception {
        checkWriterDraftRecovery(true, "other chat draft");
    }
    private void checkWriterDraftRecovery(boolean background, String newerDraft) throws Exception {
        var directory = java.nio.file.Files.createTempDirectory("agty-writer-draft-test");
        var release = new java.util.concurrent.CountDownLatch(1);
        var finished = new java.util.concurrent.CountDownLatch(1);
        var panelRef = new AtomicReference<AiAssistantChatPanel>();
        var firstRef = new AtomicReference<org.agty.aiassistant.chat.ChatSessions.Session>();
        var secondRef = new AtomicReference<org.agty.aiassistant.chat.ChatSessions.Session>();
        var previous = new AtomicReference<org.agty.aiassistant.chat.ChatSessions.ProjectSessions>();
        var runner = project.getService(org.agty.aiassistant.execution.ChatExecutionService.class).runner();
        var subscription = runner.subscribe(task -> { if (task.session == firstRef.get() && !task.active()) finished.countDown(); });
        try {
            SwingUtilities.invokeAndWait(() -> {
                var store = com.intellij.openapi.application.ApplicationManager.getApplication().getService(org.agty.aiassistant.chat.ChatSessions.class);
                previous.set(store.getState().projects.remove(projectKey()));
                var panel = new AiAssistantChatPanel(project, () -> { throw new AssertionError("No real Codex call"); }); panelRef.set(panel);
                var sessions = store.project(projectKey()); var first = sessions.current(); firstRef.set(first);
                var input = component(panel, ChatComposerInput.class); input.setText("original question");
                var request = new org.agty.aiassistant.chat.ChatProvider.Request() {
                    public void run(java.nio.file.Path path, String prompt, java.util.function.Consumer<ChatEvent> events) throws Exception {
                        release.await(); throw new org.agty.aiassistant.core.ThreadWriterBusyException("019e309f-5fe7-7a93-90d0-ce794686cdfd");
                    }
                    public void cancel() { release.countDown(); }
                };
                try { runner.start(first, request, directory, "automatic private context\noriginal question", "original question", "Fixture", false); }
                catch (Exception e) { throw new AssertionError(e); }
                input.setText("");
                var second = sessions.create(); secondRef.set(second);
                if (background) panel.selectSessionById(second.id);
                input.setText(newerDraft);
            });
            release.countDown(); assertTrue(finished.await(5, java.util.concurrent.TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                var panel = panelRef.get(); var input = component(panel, ChatComposerInput.class);
                assertEquals(newerDraft.isEmpty() ? "original question" : newerDraft, input.getText());
                var first = firstRef.get();
                assertEquals(background || newerDraft.isEmpty() ? "original question" : newerDraft, first.draft);
                assertTrue(first.messages.stream().anyMatch(m -> m.markdown.equals("original question")));
                if (background) panel.selectSessionById(first.id);
                assertEquals(first.draft, input.getText());
                input.setText("");
                panel.selectSessionById(secondRef.get().id); panel.selectSessionById(first.id);
                assertEquals("", input.getText(), "A deliberately cleared recovered draft must stay empty after another view update");
                assertEquals("", first.draft);
                if (background) assertEquals(newerDraft, secondRef.get().draft);
            });
        } finally {
            release.countDown(); finished.await(5, java.util.concurrent.TimeUnit.SECONDS); subscription.close();
            SwingUtilities.invokeAndWait(() -> {
                if (panelRef.get() != null) panelRef.get().dispose();
                var store = com.intellij.openapi.application.ApplicationManager.getApplication().getService(org.agty.aiassistant.chat.ChatSessions.class);
                store.getState().projects.remove(projectKey());
                if (previous.get() != null) store.getState().projects.put(projectKey(), previous.get());
            });
            java.nio.file.Files.deleteIfExists(directory);
        }
    }
    @Test void backgroundTaskSurvivesChatSwitchAndPanelReopen() throws Exception {
        var directory = java.nio.file.Files.createTempDirectory("agty-background-test");
        var release = new java.util.concurrent.CountDownLatch(1);
        var finished = new java.util.concurrent.CountDownLatch(1);
        var cancellations = new java.util.concurrent.atomic.AtomicInteger();
        var panelRef = new AtomicReference<AiAssistantChatPanel>();
        var sessionRef = new AtomicReference<org.agty.aiassistant.chat.ChatSessions.Session>();
        var previous = new AtomicReference<org.agty.aiassistant.chat.ChatSessions.ProjectSessions>();
        var runner = project.getService(org.agty.aiassistant.execution.ChatExecutionService.class).runner();
        var subscription = runner.subscribe(task -> { if (task.session == sessionRef.get() && !task.active()) finished.countDown(); });
        try {
            SwingUtilities.invokeAndWait(() -> {
                var store = com.intellij.openapi.application.ApplicationManager.getApplication().getService(org.agty.aiassistant.chat.ChatSessions.class);
                previous.set(store.getState().projects.remove(projectKey()));
                var panel = new AiAssistantChatPanel(project, () -> { throw new AssertionError(); }); panelRef.set(panel);
                var sessions = store.project(projectKey()); var first = sessions.current(); sessionRef.set(first);
                var request = new org.agty.aiassistant.chat.ChatProvider.Request() {
                    public void run(java.nio.file.Path path, String prompt, java.util.function.Consumer<ChatEvent> events) throws Exception {
                        release.await(); events.accept(new ChatEvent(ChatEvent.Kind.MESSAGE, "answer", "", "isolated answer", true));
                    }
                    public void cancel() { cancellations.incrementAndGet(); release.countDown(); }
                };
                try { runner.start(first, request, directory, "question", "question", "Fixture", false); }
                catch (Exception e) { throw new AssertionError(e); }
                var second = sessions.create(); panel.selectSessionById(second.id); panel.dispose();
                panelRef.set(new AiAssistantChatPanel(project, () -> { throw new AssertionError(); }));
            });
            assertEquals(0, cancellations.get()); release.countDown();
            assertTrue(finished.await(5, java.util.concurrent.TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(sessionRef.get().messages.stream().anyMatch(m -> m.markdown.equals("isolated answer")));
                panelRef.get().selectSessionById(sessionRef.get().id);
                assertTrue(component(panelRef.get(), ChatComposerInput.class).getText().isEmpty());
            });
        } finally {
            release.countDown(); subscription.close();
            SwingUtilities.invokeAndWait(() -> {
                if (panelRef.get() != null) panelRef.get().dispose();
                var store = com.intellij.openapi.application.ApplicationManager.getApplication().getService(org.agty.aiassistant.chat.ChatSessions.class);
                store.getState().projects.remove(projectKey());
                if (previous.get() != null) store.getState().projects.put(projectKey(), previous.get());
            });
            java.nio.file.Files.deleteIfExists(directory);
        }
    }
    @Test void externalVfsReloadDoesNotBecomeUserEditButTypingStillDisablesRollback() throws Exception {
        var root = java.nio.file.Files.createTempDirectory("agty-editor-tracking"); var path = root.resolve("file.txt");
        java.nio.file.Files.writeString(path, "disk old\n");
        var runner = project.getService(org.agty.aiassistant.execution.ChatExecutionService.class).runner();
        var session = new org.agty.aiassistant.chat.ChatSessions.Session();
        var entered = new java.util.concurrent.CountDownLatch(1); var release = new java.util.concurrent.CountDownLatch(1);
        var done = new java.util.concurrent.CountDownLatch(1);
        var document = new AtomicReference<com.intellij.openapi.editor.Document>();
        var taskRef = new AtomicReference<org.agty.aiassistant.execution.TaskRunner.Task>();
        var subscription = runner.subscribe(task -> { if (task.session == session && !task.active()) done.countDown(); });
        try {
            com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(() -> {
                var file = com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path);
                assertNotNull(file);
                com.intellij.openapi.application.ReadAction.run(() -> document.set(com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(file)));
                assertNotNull(document.get(), "Expected a text document: " + file.getFileType().getName());
                com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(project, () -> document.get().setText("original\n"));
                try { taskRef.set(runner.start(session, new org.agty.aiassistant.chat.ChatProvider.Request() {
                    public void run(java.nio.file.Path directory, String prompt, java.util.function.Consumer<ChatEvent> events) throws Exception { entered.countDown(); release.await(); }
                    public void cancel() { release.countDown(); }
                }, root, "", "test", "Fixture", true)); } catch (Exception e) { throw new AssertionError(e); }
            });
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS), taskRef.get().status);
            assertEquals("original\n", java.nio.file.Files.readString(path), "Preflight must save the actual cwd document before capturing its base");
            var planned = com.google.gson.JsonParser.parseString("{\"changes\":[{\"path\":\"file.txt\",\"kind\":{\"type\":\"update\"}}]}").getAsJsonObject();
            taskRef.get().workspace.plan("change", planned);
            taskRef.get().workspace.captureBeforeApproval("change");
            java.nio.file.Files.writeString(path, "agent\n");
            com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(() -> com.intellij.openapi.application.WriteAction.run(() -> {
                var file = com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path);
                assertNotNull(file); file.refresh(false, false);
                com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().reloadFromDisk(document.get());
            }));
            assertEquals("agent\n", document.get().getText());
            var item = com.google.gson.JsonParser.parseString("""
                {"changes":[{"path":"file.txt","kind":{"type":"update"},"diff":"@@ -1 +1 @@\\n-original\\n+agent\\n"}]}
                """).getAsJsonObject();
            var snapshot = taskRef.get().workspace; snapshot.report("change", item); snapshot.finish();
            assertTrue(snapshot.changes().getFirst().proven(), "VFS reload must preserve proven native changes");
            com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(() -> com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(project, () -> document.get().insertString(0, "user ")));
            snapshot.finish(); assertFalse(snapshot.changes().getFirst().proven());
        } finally {
            release.countDown(); done.await(5, java.util.concurrent.TimeUnit.SECONDS); subscription.close();
            if (document.get() != null) com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(() -> com.intellij.openapi.application.WriteAction.run(() -> com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().reloadFromDisk(document.get())));
            java.nio.file.Files.deleteIfExists(path); java.nio.file.Files.deleteIfExists(root);
        }
    }
    @Test void composerFits320PixelsAndPreservesUnknownCommandDraft() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new AiAssistantChatPanel(project, () -> { throw new AssertionError("No model call"); });
            try {
                panel.setSize(320, 720); layoutTree(panel);
                var input = component(panel, ChatComposerInput.class);
                input.setText("/not-a-command keep this draft");
                input.getActionMap().get("send-message").actionPerformed(new java.awt.event.ActionEvent(input, 0, ""));
                assertEquals("/not-a-command keep this draft", input.getText());
                assertTrue(named(panel, "composer-footer").getWidth() <= 320);
                assertTrue(named(panel, "chat-composer").getWidth() <= 320);
                var image = new java.awt.image.BufferedImage(320, 720, java.awt.image.BufferedImage.TYPE_INT_RGB);
                var graphics = image.createGraphics(); panel.paint(graphics); graphics.dispose();
                try {
                    var target = java.nio.file.Path.of("build/reports/screenshots/chat-320.png");
                    java.nio.file.Files.createDirectories(target.getParent());
                    javax.imageio.ImageIO.write(image, "png", target.toFile());
                } catch (java.io.IOException e) { throw new AssertionError(e); }
            } finally { panel.dispose(); }
        });
    }
    @Test void compactControlsStayInsideLogicalWidthsAtAllSupportedScales() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            float previous = com.intellij.ui.scale.JBUIScale.scale(1f);
            var previousLaf = UIManager.getLookAndFeel();
            var store = com.intellij.openapi.application.ApplicationManager.getApplication().getService(org.agty.aiassistant.chat.ChatSessions.class);
            var previousSessions = store.getState().projects.remove(projectKey());
            try {
                var session = store.project(projectKey()).current();
                session.historyCursor = "older";
                session.lastSuccessfulTaskMillis = 73_000;
                session.totalTaskMillis = 1_027_000;
                for (String theme : new String[]{"light", "dark"}) {
                    try { UIManager.setLookAndFeel(theme.equals("dark") ? new com.intellij.ide.ui.laf.darcula.DarculaLaf() : new javax.swing.plaf.metal.MetalLookAndFeel()); }
                    catch (UnsupportedLookAndFeelException e) { throw new AssertionError(e); }
                    for (float scale : new float[]{1f, 1.5f, 2f}) {
                        com.intellij.ui.scale.JBUIScale.setUserScaleFactor(scale);
                        for (int width : new int[]{320, 360, 480}) {
                            var panel = new AiAssistantChatPanel(project, () -> { throw new AssertionError("No request expected"); });
                            try {
                                var fixtureModel = new org.agty.aiassistant.core.CodexModels.Model("fixture-sol", "fixture-sol", "GPT-6.1 Sol",
                                        java.util.List.of(new org.agty.aiassistant.core.CodexModels.Effort("medium", "Fixture reasoning level")), "medium");
                                panel.updateModels(java.util.List.of(fixtureModel));
                                ((JComboBox<?>) named(panel, "model-picker")).setSelectedItem(fixtureModel);
                                panel.selectSessionById(session.id);
                                component(panel, ChatComposerInput.class).setText("Объясни, как устроен этот проект");
                                ((JButton) named(panel, "session-menu")).setText("Очень длинное название задачи с путём src/main/java/example/LongName.java");
                                scaleFonts(panel, scale);
                                int pixels = Math.round(width * scale), height = Math.round(720 * scale);
                                panel.setSize(pixels, height); layoutTree(panel);
                                if (theme.equals("dark")) {
                                    assertEquals("Codex", paintedComboText((JComboBox<?>) named(panel, "llm-picker")), "Provider at " + width + "/" + scale);
                                    assertEquals("medium", paintedComboText((JComboBox<?>) named(panel, "reasoning-effort")), "Effort at " + width + "/" + scale);
                                    String modelText = paintedComboText((JComboBox<?>) named(panel, "model-picker"));
                                    assertTrue(modelText.startsWith("GPT") && modelText.contains("Sol"), "Model at " + width + "/" + scale + ": " + modelText);
                                }
                                for (String name : java.util.List.of("session-menu", "older-history", "chat-status", "total-task-time", "composer-footer", "llm-picker", "model-picker", "reasoning-effort", "submit-or-stop", "add-context", "context-preview")) {
                                    var control = named(panel, name); assertNotNull(control, name);
                                    var bounds = SwingUtilities.convertRectangle(control.getParent(), control.getBounds(), panel);
                                    assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= pixels, name + " at " + width + "/" + scale);
                                    assertTrue(bounds.width > 0 && bounds.height > 0, name);
                                }
                                var header = named(panel, "session-menu").getParent();
                                var older = (JButton) named(panel, "older-history");
                                assertTrue(older.isVisible() && SwingUtilities.isDescendingFrom(older, header));
                                assertEquals("Загрузить предыдущие сообщения", older.getAccessibleContext().getAccessibleName());
                                assertEquals("Готово · 1 мин 13 с", ((JLabel) named(panel, "chat-status")).getText());
                                assertEquals("Всего 17 мин 7 с", ((JLabel) named(panel, "total-task-time")).getText());
                                var composerToolbar = (Container) named(panel, "composer-toolbar");
                                assertEquals(11, composerToolbar.getComponentCount());
                                assertSame(named(panel, "image-attachments"), composerToolbar.getComponent(8));
                                assertSame(named(panel, "voice-input"), composerToolbar.getComponent(9));
                                assertSame(named(panel, "status-command"), composerToolbar.getComponent(10));
                                for (var control : composerToolbar.getComponents()) {
                                    assertTrue(control.getY() >= 0 && control.getY() + control.getHeight() <= composerToolbar.getHeight(),
                                            control.getName() + " is clipped vertically at " + width + "/" + scale);
                                    var button = (AbstractButton) control;
                                    if ("status-command".equals(button.getName())) {
                                        assertEquals("/s", button.getText());
                                    } else {
                                        assertEquals("", button.getText());
                                        assertNotNull(button.getIcon());
                                    }
                                    assertNotNull(button.getToolTipText());
                                }
                                var image = new java.awt.image.BufferedImage(pixels, height, java.awt.image.BufferedImage.TYPE_INT_RGB);
                                var graphics = image.createGraphics(); panel.paint(graphics); graphics.dispose();
                                try {
                                    var path = java.nio.file.Path.of("build/reports/screenshots/" + theme + "-" + width + "-" + Math.round(scale * 100) + ".png");
                                    java.nio.file.Files.createDirectories(path.getParent()); javax.imageio.ImageIO.write(image, "png", path.toFile());
                                    var composer = named(panel, "chat-composer");
                                    var composerImage = new java.awt.image.BufferedImage(composer.getWidth(), composer.getHeight(), java.awt.image.BufferedImage.TYPE_INT_RGB);
                                    var composerGraphics = composerImage.createGraphics();
                                    try { composer.paint(composerGraphics); } finally { composerGraphics.dispose(); }
                                    javax.imageio.ImageIO.write(composerImage, "png", path.resolveSibling("composer-" + path.getFileName()).toFile());
                                } catch (java.io.IOException e) { throw new AssertionError(e); }
                            } finally { panel.dispose(); }
                        }
                    }
                }
            } finally {
                store.getState().projects.remove(projectKey());
                if (previousSessions != null) store.getState().projects.put(projectKey(), previousSessions);
                com.intellij.ui.scale.JBUIScale.setUserScaleFactor(previous);
                try { UIManager.setLookAndFeel(previousLaf); } catch (UnsupportedLookAndFeelException e) { throw new AssertionError(e); }
            }
        });
    }
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static String paintedComboText(JComboBox<?> combo) {
        var label = (JLabel) ((ListCellRenderer) combo.getRenderer()).getListCellRendererComponent(
                new JList<>(), combo.getSelectedItem(), -1, false, false);
        var original = label.getUI();
        String[] painted = {null};
        label.setUI(new javax.swing.plaf.basic.BasicLabelUI() {
            @Override public void paint(java.awt.Graphics graphics, JComponent component) {
                var insets = label.getInsets();
                var bounds = new java.awt.Rectangle(insets.left, insets.top,
                        label.getWidth() - insets.left - insets.right, label.getHeight() - insets.top - insets.bottom);
                painted[0] = SwingUtilities.layoutCompoundLabel(label, graphics.getFontMetrics(label.getFont()),
                        label.getText(), label.getIcon(), label.getVerticalAlignment(), label.getHorizontalAlignment(),
                        label.getVerticalTextPosition(), label.getHorizontalTextPosition(), bounds,
                        new java.awt.Rectangle(), new java.awt.Rectangle(), label.getIconTextGap());
                original.paint(graphics, component);
            }
        });
        var image = new java.awt.image.BufferedImage(combo.getWidth(), combo.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        try { combo.paint(graphics); }
        finally { graphics.dispose(); label.setUI(original); }
        return painted[0];
    }

    private static void scaleFonts(Component component, float scale) {
        // Chat text has its own production scale handling; only simulate scaling
        // the remaining look-and-feel fonts in this headless width test.
        if (component instanceof ChatTranscript || component instanceof ChatComposerInput || "chat-composer".equals(component.getName())) return;
        if (component.getFont() != null) component.setFont(component.getFont().deriveFont(component.getFont().getSize2D() * scale));
        if (component instanceof Container container) for (Component child : container.getComponents()) scaleFonts(child, scale);
    }
    @Test void statusButtonRunsCommandAndStatusIsBelowChat() throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            var store = com.intellij.openapi.application.ApplicationManager.getApplication().getService(org.agty.aiassistant.chat.ChatSessions.class);
            var previous = store.getState().projects.remove(projectKey());
            AiAssistantChatPanel panel = null;
            try {
                panel = new AiAssistantChatPanel(project, () -> { throw new AssertionError("No request expected"); });
                ((JButton) named(panel, "status-command")).doClick();
                assertTrue(store.project(projectKey()).current().messages.stream().anyMatch(m -> m.title.startsWith("/status")));
                assertNotNull(named(panel, "chat-status-bar"));
                assertSame(named(panel, "chat-status-bar"), named(panel, "chat-status").getParent());
            } catch (Throwable e) { failure.set(e); }
            finally {
                if (panel != null) panel.dispose();
                store.getState().projects.remove(projectKey());
                if (previous != null) store.getState().projects.put(projectKey(), previous);
            }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }
    @Test void historyKeysLeaveNonemptyDraftToCaretNavigation() throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            var store = com.intellij.openapi.application.ApplicationManager.getApplication().getService(org.agty.aiassistant.chat.ChatSessions.class);
            var previous = store.getState().projects.remove(projectKey());
            AiAssistantChatPanel panel = null;
            try {
                var session = store.project(projectKey()).current();
                session.promptHistory.add("предыдущий запрос");
                panel = new AiAssistantChatPanel(project, () -> { throw new AssertionError("No request expected"); });
                ChatComposerInput input = component(panel, ChatComposerInput.class);
                KeyStroke up = KeyStroke.getKeyStroke("UP");
                input.setText("текущий\nтекст");
                assertNotEquals("previous-prompt", input.getInputMap().get(up));
                input.setText("");
                assertEquals("previous-prompt", input.getInputMap().get(up));
                input.getActionMap().get("previous-prompt").actionPerformed(new java.awt.event.ActionEvent(input, 0, ""));
                assertEquals("предыдущий запрос", input.getText());
                input.setText("изменённый запрос");
                assertNotEquals("previous-prompt", input.getInputMap().get(up));
            } catch (Throwable e) { failure.set(e); }
            finally {
                if (panel != null) panel.dispose();
                store.getState().projects.remove(projectKey());
                if (previous != null) store.getState().projects.put(projectKey(), previous);
            }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }
    @Test void elapsedTimeUsesMinutesAndHours() {
        assertEquals("59 с", AiAssistantChatPanel.elapsed(59));
        assertEquals("1 мин 1 с", AiAssistantChatPanel.elapsed(61));
        assertEquals("1 ч 1 мин 1 с", AiAssistantChatPanel.elapsed(3661));
    }
    private static Project project;
    @BeforeAll static void setup() throws Exception {
        // Headless tests otherwise cache EmptyIcon placeholders in AllIcons.
        com.intellij.ui.IconManager.Companion.activate(new com.intellij.ui.icons.CoreIconManager());
        com.intellij.openapi.util.IconLoader.activate();
        TestApplicationManager.getInstance();
        SwingUtilities.invokeAndWait(() -> project = ProjectManager.getInstance().getDefaultProject());
        PlatformTestUtil.waitForAllBackgroundActivityToCalmDown();
    }
    @Test void emptyReasoningDoesNotCreateOrRestoreCard() throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            ChatTranscript chat = new ChatTranscript(project, s -> {});
            try {
                chat.event("request", "Codex", new ChatEvent(ChatEvent.Kind.ACTIVITY, "reason-1", "Пояснение модели", "", false));
                assertTrue(chat.snapshot().isEmpty());
                var old = new org.agty.aiassistant.chat.ChatSessions.Message();
                old.id = "old"; old.title = "Пояснение модели"; old.activity = true;
                chat.restore(java.util.List.of(old));
                assertTrue(chat.snapshot().isEmpty());
            } catch (Throwable e) { failure.set(e); }
            finally { chat.dispose(); }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }
    @Test void rendersUpdatedMarkdownInRealSwingPane() throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            ChatTranscript chat = new ChatTranscript(project, s -> {});
            try {
                chat.event("request", "Model", new ChatEvent(ChatEvent.Kind.MESSAGE, "same", "", "old text", false));
                chat.event("request", "Model", new ChatEvent(ChatEvent.Kind.MESSAGE, "same", "", "## Final heading\n\n```json\n{\"name\": \"Demo\"}\n```", true));
                chat.event("cancelled", "Model", new ChatEvent(ChatEvent.Kind.ACTIVITY, "tool", "Search", "Looking for files", false));
                chat.message("/status", "Состояние\n\n- **Модель:** `test`\n\n- Лимиты\n  1. Вложенный пункт");
                chat.finishRequest("cancelled", false);
                JEditorPane view = find(chat);
                PlatformTestUtil.waitWithEventsDispatching("Markdown not rendered", () -> view.getText().contains("Final heading"), 5);
                var document = (javax.swing.text.html.HTMLDocument) view.getDocument();
                var styles = document.getStyleSheet();
                for (String tag : java.util.List.of("ul", "ol")) {
                    assertEquals("8px", styles.getRule(tag).getAttribute(javax.swing.text.html.CSS.Attribute.MARGIN_TOP).toString());
                }
                for (String tag : java.util.List.of("td", "th")) {
                    assertEquals("6px", styles.getRule(tag).getAttribute(javax.swing.text.html.CSS.Attribute.PADDING_LEFT).toString());
                }
                String visible = document.getText(0, document.getLength());
                assertTrue(visible.contains("Ответ · Model"));
                assertFalse(visible.contains("Ответ · /status"));
                view.setSize(300, 2000);
                var heading = view.modelToView2D(visible.indexOf("Состояние"));
                var first = view.modelToView2D(visible.indexOf("Модель:"));
                var second = view.modelToView2D(visible.indexOf("Лимиты"));
                var nested = view.modelToView2D(visible.indexOf("Вложенный"));
                assertTrue(first.getY() >= heading.getMaxY());
                assertTrue(second.getY() >= first.getMaxY());
                assertTrue(nested.getY() >= second.getMaxY());
                assertTrue(nested.getX() > second.getX());
                assertFalse(view.getText().contains("old text"));
                assertTrue(view.getText().contains("<h2>"));
                assertTrue(view.getText().contains("<font color="));
                assertTrue(view.getDocument().getText(0, view.getDocument().getLength()).contains("Копировать код"));
                assertTrue(view.getDocument().getText(0, view.getDocument().getLength()).contains("прервано"));
                assertFalse(view.getDocument().getText(0, view.getDocument().getLength()).contains("выполняется"));
            } catch (Throwable e) { failure.set(e); }
            finally { chat.dispose(); }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }
    @Test void shortReplyPaintsALeftAlignedRectangularBubbleInSwing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var chat = new ChatTranscript(project, status -> {});
            try {
                chat.event("turn", "Codex", new ChatEvent(ChatEvent.Kind.ACTIVITY, "command", "Команда", "Поиск", true));
                chat.event("turn", "Codex", new ChatEvent(ChatEvent.Kind.MESSAGE, "answer", "", "Готово", true));
                var pane = find(chat);
                PlatformTestUtil.waitWithEventsDispatching("Reply was not rendered", () -> pane.getText().contains("Codex"), 5);
                var doc = (javax.swing.text.html.HTMLDocument) pane.getDocument();
                var sheet = doc.getStyleSheet();
                int fill = sheet.getBackground(sheet.getRule("div.replybubble")).getRGB();
                int background = sheet.getBackground(sheet.getRule("body")).getRGB();
                assertNotEquals(background, fill);
                var image = new java.awt.image.BufferedImage(640, 480, java.awt.image.BufferedImage.TYPE_INT_RGB);
                pane.setSize(image.getWidth(), image.getHeight());
                var g = image.createGraphics();
                try { pane.paint(g); } finally { g.dispose(); }
                Rectangle bubble = null;
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        if (image.getRGB(x, y) != fill) continue;
                        if (bubble == null) bubble = new Rectangle(x, y, 1, 1);
                        else bubble.add(x, y);
                    }
                }
                assertNotNull(bubble);
                assertTrue(bubble.x < 60 && bubble.width < 400, bubble.toString());
                assertEquals(fill, image.getRGB(bubble.x, bubble.y), "The fill must extend to the top-left corner");
                String text = doc.getText(0, doc.getLength());
                var reply = pane.modelToView2D(text.indexOf("Готово"));
                var command = pane.modelToView2D(text.indexOf("Команда"));
                assertTrue(bubble.contains(reply.getCenterX(), reply.getCenterY()));
                assertFalse(bubble.contains(command.getCenterX(), command.getCenterY()));
            } catch (javax.swing.text.BadLocationException e) { throw new AssertionError(e); }
            finally { chat.dispose(); }
        });
    }

    @Test void codePreservesLinesIndentationAndWrapsLongTokens() throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            ChatTranscript chat = new ChatTranscript(project, s -> {});
            try {
                String longToken = "z".repeat(220);
                chat.message("Model", "```java\nclass Demo {\n\tvoid method() {}\n\n    " + longToken + "\n}\n```");
                JEditorPane view = find(chat);
                PlatformTestUtil.waitWithEventsDispatching("Code not rendered", () -> view.getText().contains("method"), 5);
                view.setSize(300, 10000);
                var image = new java.awt.image.BufferedImage(300, 1000, java.awt.image.BufferedImage.TYPE_INT_RGB);
                var graphics = image.createGraphics();
                try { view.paint(graphics); } finally { graphics.dispose(); }
                String text = view.getDocument().getText(0, view.getDocument().getLength());
                int first = text.indexOf("class"), method = text.indexOf("void"), token = text.indexOf(longToken);
                assertTrue(first >= 0 && method >= 0 && token >= 0, text);
                assertEquals("\u00a0".repeat(4), text.substring(method - 4, method));
                var firstBox = view.modelToView2D(first);
                var methodBox = view.modelToView2D(method);
                assertTrue(methodBox.getY() > firstBox.getY(), "Explicit newline collapsed");
                assertTrue(methodBox.getX() > firstBox.getX(), "Indentation collapsed");
                assertTrue(view.modelToView2D(token).getY() > methodBox.getY() + methodBox.getHeight(), "Blank line collapsed");
                assertTrue(view.modelToView2D(token + 219).getY() > view.modelToView2D(token).getY(), "Long token did not wrap");
                for (int offset = token; offset < token + 220; offset++)
                    assertTrue(view.modelToView2D(offset).getMaxX() <= 300, "Code exceeds viewport");
            } catch (Throwable e) { failure.set(e); }
            finally { chat.dispose(); }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }
    @Test void switchesSessionsAndRestoresLastSelectionAndDraftOnReopen() throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            var store = com.intellij.openapi.application.ApplicationManager.getApplication()
                    .getService(org.agty.aiassistant.chat.ChatSessions.class);
            var previous = store.getState().projects.remove(projectKey());
            AiAssistantChatPanel panel = null;
            try {
                panel = new AiAssistantChatPanel(project, () -> { throw new AssertionError("No model needed"); });
                ChatComposerInput input = component(panel, ChatComposerInput.class);

                input.setText("first draft");
                assertTrue(store.project(projectKey()).current().title.startsWith("first draft"));
                input.setCaretPosition(input.getDocument().getLength()); input.replaceSelection(" updated");
                assertTrue(store.project(projectKey()).current().title.startsWith("first draft updated"));
                panel.executeCommand(new org.agty.aiassistant.chat.SlashCommands.Invocation("/new", ""));
                assertEquals(2, store.project(projectKey()).sessions.size());
                assertEquals("", input.getText());
                input.setText("second draft");
                selectMenuSession(panel, store.project(projectKey()).sessions.get(0).id);
                assertEquals("first draft updated", input.getText());
                selectMenuSession(panel, store.project(projectKey()).sessions.get(1).id);
                assertEquals("second draft", input.getText());
                panel.dispose();
                panel = new AiAssistantChatPanel(project, () -> { throw new AssertionError("No model needed"); });
                assertEquals(store.project(projectKey()).sessions.get(1).id, store.project(projectKey()).selected);
                assertEquals("second draft", component(panel, ChatComposerInput.class).getText());
            } catch (Throwable e) { failure.set(e); }
            finally {
                if (panel != null) panel.dispose();
                store.getState().projects.remove(projectKey());
                if (previous != null) store.getState().projects.put(projectKey(), previous);
            }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }
    private static void layoutTree(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) if (child instanceof Container nested) layoutTree(nested);
    }
    @Test void slashCommandsBypassModelAndPersistProjectPermissions() throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            var store = com.intellij.openapi.application.ApplicationManager.getApplication().getService(org.agty.aiassistant.chat.ChatSessions.class);
            var previous = store.getState().projects.remove(projectKey());
            AiAssistantChatPanel panel = null;
            try {
                panel = new AiAssistantChatPanel(project, () -> { throw new AssertionError("A slash command must not instantiate a model"); });
                var input = component(panel, ChatComposerInput.class);
                for (String command : java.util.List.of("/status", "/help", "/unknown", "/permissions workspace-write")) {
                    input.setText(command);
                    input.getActionMap().get("send-message").actionPerformed(new java.awt.event.ActionEvent(input, 0, ""));
                }
                var state = store.project(projectKey());
                assertTrue(state.writeAccess);
                assertEquals("Новая сессия", state.current().title);
                assertTrue(state.current().history.isEmpty());
                assertTrue(state.current().messages.stream().anyMatch(m -> m.markdown.contains("не поддерживается")));
                assertTrue(state.current().messages.stream().anyMatch(m -> m.title.startsWith("/status")));
                panel.dispose(); panel = new AiAssistantChatPanel(project, () -> { throw new AssertionError(); });
                assertTrue(((JToggleButton) named(panel, "access-mode")).isSelected());
                assertNotNull(((JToggleButton) named(panel, "access-mode")).getIcon());
                panel.executeCommand(new org.agty.aiassistant.chat.SlashCommands.Invocation("/permissions", "read-only"));
                assertFalse(state.writeAccess);
                var access = (JToggleButton) named(panel, "access-mode");
                assertEquals("", access.getText());
                assertFalse(access.isSelected());
                assertTrue(access.getToolTipText().contains("Только чтение"));
                access.doClick(); assertTrue(state.writeAccess);
                access.doClick(); assertFalse(state.writeAccess);
            } catch (Throwable e) { failure.set(e); }
            finally {
                if (panel != null) panel.dispose();
                store.getState().projects.remove(projectKey());
                if (previous != null) store.getState().projects.put(projectKey(), previous);
            }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }
    private static JMenuItem menuItem(JPopupMenu menu, String title) {
        for (var component : menu.getComponents()) if (component instanceof JMenuItem item && item.getText().equals(title)) return item;
        throw new AssertionError("Missing menu item: " + title);
    }
    @Test void promptHistorySessionCompletionAndInputHeight() throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            var store = com.intellij.openapi.application.ApplicationManager.getApplication().getService(org.agty.aiassistant.chat.ChatSessions.class);
            var previous = store.getState().projects.remove(projectKey());
            var appearance = org.agty.aiassistant.settings.ChatAppearance.getInstance();
            int oldRows = appearance.getState().inputRows;
            AiAssistantChatPanel panel = null;
            try {
                panel = new AiAssistantChatPanel(project, () -> { throw new AssertionError("No request expected"); });
                var input = component(panel, ChatComposerInput.class);
                var initial = store.project(projectKey()).current();
                input.setText("/help");
                input.getActionMap().get("send-message").actionPerformed(new java.awt.event.ActionEvent(input, 0, ""));
                input.setText("/permissions workspace-write");
                input.getActionMap().get("send-message").actionPerformed(new java.awt.event.ActionEvent(input, 0, ""));
                input.setText("unfinished draft");
                assertNotEquals("previous-prompt", input.getInputMap().get(KeyStroke.getKeyStroke("UP")));
                input.setText("");
                input.getActionMap().get("previous-prompt").actionPerformed(new java.awt.event.ActionEvent(input, 0, ""));
                assertEquals("/permissions workspace-write", input.getText());
                input.getActionMap().get("previous-prompt").actionPerformed(new java.awt.event.ActionEvent(input, 0, ""));
                assertEquals("/help", input.getText());
                input.getActionMap().get("next-prompt").actionPerformed(new java.awt.event.ActionEvent(input, 0, ""));
                assertEquals("/permissions workspace-write", input.getText());
                input.getActionMap().get("next-prompt").actionPerformed(new java.awt.event.ActionEvent(input, 0, ""));
                assertEquals("", input.getText());
                input.setText("unfinished draft");
                panel.resizeInputRows(5); assertEquals(5, input.getRows());
                assertEquals(5, appearance.getState().inputRows);
                assertNotNull(named(panel, "editor-resize-handle"));
                panel.finishSession();
                assertTrue(initial.closed);
                assertNotEquals(initial.id, store.project(projectKey()).selected);
                assertEquals(2, store.project(projectKey()).sessions.size());
                selectMenuSession(panel, initial.id);
                assertFalse(initial.closed);
                assertEquals("unfinished draft", input.getText());
                assertEquals(2, initial.promptHistory.size());
            } catch (Throwable e) { failure.set(e); }
            finally {
                if (panel != null) panel.dispose();
                appearance.getState().inputRows = oldRows; appearance.update(appearance.getState());
                store.getState().projects.remove(projectKey());
                if (previous != null) store.getState().projects.put(projectKey(), previous);
            }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }
    private static void selectMenuSession(AiAssistantChatPanel panel, String id) {
        panel.selectSessionById(id);
    }
    @Test void changingLlmKeepsSeparateSessionsAndRestoresProviderOnReopen() throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            var store = com.intellij.openapi.application.ApplicationManager.getApplication().getService(org.agty.aiassistant.chat.ChatSessions.class);
            var previous = store.getState().projects.remove(projectKey());
            AiAssistantChatPanel panel = null;
            var choices = java.util.List.of(
                    new org.agty.aiassistant.chat.ChatProviderRegistry.Choice("codex", "Codex", () -> { throw new AssertionError("No request expected"); }),
                    new org.agty.aiassistant.chat.ChatProviderRegistry.Choice("test-llm", "Test LLM", () -> { throw new AssertionError("No request expected"); }));
            try {
                panel = new AiAssistantChatPanel(project, choices, false);
                ChatComposerInput input = component(panel, ChatComposerInput.class);
                JComboBox<?> picker = (JComboBox<?>) named(panel, "llm-picker");
                input.setText("Codex draft");
                var codex = store.project(projectKey()).current();
                codex.codexId = "019e309f-5fe7-7a93-90d0-ce794686cdfd";
                picker.setSelectedIndex(1);
                var other = store.project(projectKey()).current();
                assertEquals("test-llm", other.providerId);
                assertEquals("", other.remoteId());
                assertEquals("", input.getText());
                input.setText("Other draft");
                picker.setSelectedIndex(0);
                assertEquals(codex.id, store.project(projectKey()).selected);
                assertEquals("Codex draft", input.getText());
                picker.setSelectedIndex(1);
                assertEquals("Other draft", input.getText());
                panel.dispose(); panel = new AiAssistantChatPanel(project, choices, false);
                assertEquals("test-llm", ((org.agty.aiassistant.chat.ChatProviderRegistry.Choice) ((JComboBox<?>) named(panel, "llm-picker")).getSelectedItem()).id());
                assertEquals("Other draft", component(panel, ChatComposerInput.class).getText());
                assertEquals(2, component(panel, ChatComposerInput.class).getRows());
                panel.setSize(380, 640);
                layoutTree(panel);
                var image = new java.awt.image.BufferedImage(380, 640, java.awt.image.BufferedImage.TYPE_INT_RGB);
                var graphics = image.createGraphics();
                try { panel.paint(graphics); } finally { graphics.dispose(); }
                var output = java.nio.file.Path.of("build/reports/composer-0.5.png");
                java.nio.file.Files.createDirectories(output.getParent());
                javax.imageio.ImageIO.write(image, "png", output.toFile());
            } catch (Throwable e) { failure.set(e); }
            finally {
                if (panel != null) panel.dispose();
                store.getState().projects.remove(projectKey());
                if (previous != null) store.getState().projects.put(projectKey(), previous);
            }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }
    @Test void modelPickerPreservesSessionAndRestoresSelection() throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            var store = com.intellij.openapi.application.ApplicationManager.getApplication().getService(org.agty.aiassistant.chat.ChatSessions.class);
            var previous = store.getState().projects.remove(projectKey());
            AiAssistantChatPanel panel = null;
            var choices = java.util.List.of(new org.agty.aiassistant.chat.ChatProviderRegistry.Choice("codex", "Codex", () -> { throw new AssertionError("No request expected"); }));
            var catalog = java.util.List.of(new org.agty.aiassistant.core.CodexModels.Model("a", "engine-a", "Model 10 extended context"), new org.agty.aiassistant.core.CodexModels.Model("b", "engine-b", "Model 2 extended context",
                    java.util.List.of(new org.agty.aiassistant.core.CodexModels.Effort("low", "Fast"), new org.agty.aiassistant.core.CodexModels.Effort("high", "Thorough")), "low"));
            try {
                var session = store.project(projectKey()).current();
                session.history = "Existing conversation";
                session.codexId = "019e309f-5fe7-7a93-90d0-ce794686cdfd";
                panel = new AiAssistantChatPanel(project, choices, false);
                panel.updateModels(catalog);
                component(panel, ChatComposerInput.class).setText("Unsent draft");
                var picker = (com.intellij.openapi.ui.ComboBox<?>) named(panel, "model-picker");
                assertEquals("engine-b", ((org.agty.aiassistant.core.CodexModels.Model) picker.getItemAt(1)).model());
                assertEquals("engine-a", ((org.agty.aiassistant.core.CodexModels.Model) picker.getItemAt(2)).model());
                assertTrue(picker.getMinimumPopupWidth() > picker.getFontMetrics(picker.getFont()).stringWidth("Model 10 extended context"));
                picker.setSelectedIndex(1);
                assertSame(session, store.project(projectKey()).current());
                assertEquals("engine-b", session.selectedModel);
                assertEquals("low", session.reasoningEffort);
                var effort = (JComboBox<?>) named(panel, "reasoning-effort");
                assertTrue(effort.isVisible());
                effort.setSelectedIndex(1);
                assertEquals("high", session.reasoningEffort);
                assertEquals("Existing conversation", session.history);
                assertEquals("019e309f-5fe7-7a93-90d0-ce794686cdfd", session.remoteId());
                assertEquals("Unsent draft", session.draft);
                panel.dispose(); panel = new AiAssistantChatPanel(project, choices, false);
                panel.updateModels(catalog);
                assertEquals("engine-b", ((org.agty.aiassistant.core.CodexModels.Model) ((JComboBox<?>) named(panel, "model-picker")).getSelectedItem()).model());
                assertEquals("Unsent draft", component(panel, ChatComposerInput.class).getText());
                assertEquals("high", ((org.agty.aiassistant.core.CodexModels.Effort) ((JComboBox<?>) named(panel, "reasoning-effort")).getSelectedItem()).value());
                ((JComboBox<?>) named(panel, "model-picker")).setSelectedIndex(1);
                assertEquals("engine-a", session.selectedModel);
                assertEquals("", session.reasoningEffort);
                assertTrue(named(panel, "reasoning-effort").isVisible());
                assertFalse(named(panel, "reasoning-effort").isEnabled());
            } catch (Throwable e) { failure.set(e); }
            finally {
                if (panel != null) panel.dispose();
                store.getState().projects.remove(projectKey());
                if (previous != null) store.getState().projects.put(projectKey(), previous);
            }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }
    private static JButton button(Container container, String text) {
        for (Component child : container.getComponents()) {
            if (child instanceof JButton b && text.equals(b.getText())) return b;
            if (child instanceof Container nested) { var found = button(nested, text); if (found != null) return found; }
        }
        return null;
    }
    private static <T> T component(Component root, Class<T> type) {
        if (type.isInstance(root)) return type.cast(root);
        if (root instanceof Container container) for (Component child : container.getComponents()) {
            T found = component(child, type); if (found != null) return found;
        }
        return null;
    }
    private static Component named(Component root, String name) {
        if (name.equals(root.getName())) return root;
        if (root instanceof Container container) for (Component child : container.getComponents()) {
            Component found = named(child, name); if (found != null) return found;
        }
        return null;
    }
    @Test void browserMarkdownPreservesWhitespaceAndAppearance() throws Exception {
        var d = new org.agty.aiassistant.settings.ChatAppearance.Data();
        d.ideColors = false;
        var renderer = new MarkdownRenderer((lang, code) -> CodeHighlighting.html(project, lang, code));
        renderer.browser(true);
        String code = "public class Greeting {\n    public String hello(String name) {\n        return \"Привет, \" + name;\n    }\n}\n";
        String content = renderer.render("### Пример для проекта\n\nМетод возвращает приветствие. Откройте [Greeting.java](src/Greeting.java#L2).\n\n```java\n" + code + "```\n\n- Код сохраняет отступы.\n- Сессия продолжается по UID.");
        assertTrue(content.contains("\n"));
        assertFalse(content.contains("&#160;"));
        assertTrue(renderer.actions().values().contains(new MarkdownRenderer.Action("copy", code)));
        String css = ChatStyles.css(d, true);
        assertTrue(css.contains("pre-wrap"));
        d.wrapCode = false; assertTrue(ChatStyles.css(d, true).contains("white-space:pre;"));
        String page = "<!doctype html><html><head><meta charset='UTF-8'><style>" + css + "</style></head><body><main id='chat'>"
                + "<div class='card user'><div class='title'>Вы</div>Покажи пример метода приветствия на Java.</div>"
                + "<div class='card activity'><div class='title'>▸ Просмотр исходников · завершено</div></div>"
                + "<div class='card assistant'><div class='replybubble'><div class='title'>Ответ · Codex <a class='copy'>Копировать</a></div>" + content + "</div></div></main></body></html>";
        var output = java.nio.file.Path.of("build/reports/chat-preview.html");
        java.nio.file.Files.createDirectories(output.getParent()); java.nio.file.Files.writeString(output, page);
    }
    @Test void jsonCodeUsesMoreThanOneSyntaxColor() {
        String html = CodeHighlighting.html(project, "json", "{\"name\": \"Demo\", \"count\": 42}");
        var matcher = java.util.regex.Pattern.compile("color=\"(#[a-f0-9]+)\"").matcher(html);
        var colors = new java.util.HashSet<String>();
        while (matcher.find()) colors.add(matcher.group(1));
        assertTrue(colors.size() > 1, "Expected real syntax highlighting: " + html);
    }
    private JEditorPane find(Component component) {
        if (component instanceof JEditorPane pane) return pane;
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                JEditorPane result = find(child);
                if (result != null) return result;
            }
        }
        return null;
    }
}
