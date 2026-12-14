package org.agty.aiassistant.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.TestApplicationManager;
import org.agty.aiassistant.chat.ChatEvent;
import org.agty.aiassistant.chat.ChatProvider;
import org.agty.aiassistant.chat.ChatProviderRegistry;
import org.agty.aiassistant.chat.ChatSessions;
import org.agty.aiassistant.chat.ProjectIdentity;
import org.agty.aiassistant.core.CodexModels;
import org.agty.aiassistant.execution.ChatExecutionService;
import org.agty.aiassistant.execution.TaskRunner;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** Composer behavior against the real Swing panel, without calling a model or native Codex. */
class ComposerBehaviorTest {
    @Test void disablingSnapshotsAlwaysWarnsEvenWhenTheGitIndicatorWasDismissed(@org.junit.jupiter.api.io.TempDir Path root) throws Exception {
        withPanel((panel, sessions) -> {
            var button = (JToggleButton) named(panel, "project-snapshots");
            var configure = AiAssistantChatPanel.class.getDeclaredMethod("configureSnapshots", JToggleButton.class, Path.class); configure.setAccessible(true);
            configure.invoke(panel, button, root);
            var settings = new org.agty.aiassistant.settings.ProjectTaskSettings(root);
            boolean hidden = settings.versionControlWarningDismissed(); settings.saveVersionControlWarningDismissed(true);
            assertFalse(button.getToolTipText().contains("следующим")); assertFalse(button.getToolTipText().contains(".agty"));
            var confirmations = new AtomicInteger();
            var previous = TestDialogManager.setTestDialog(message -> {
                assertTrue(message.contains("исходные версии")); confirmations.incrementAndGet(); return Messages.NO;
            });
            try {
                button.doClick(); assertTrue(button.isSelected()); assertEquals(1, confirmations.get());
                assertTrue(settings.snapshotsEnabled());
                TestDialogManager.setTestDialog(message -> { confirmations.incrementAndGet(); return Messages.YES; });
                button.doClick(); assertFalse(button.isSelected()); assertFalse(settings.snapshotsEnabled());
                assertEquals(2, confirmations.get());
                button.doClick(); assertTrue(button.isSelected()); assertEquals(2, confirmations.get());
            } finally { TestDialogManager.setTestDialog(previous); settings.saveVersionControlWarningDismissed(hidden); }
        });
    }
    @Test void endShortcutsOnRealComposerUseLineBoundaryThroughIdeDispatcher() throws Exception {
        withPanel((panel, sessions) -> {
            var editor = input(panel);
            editor.setText("Первая строка\nВторая строка\nТретья строка");
            for (String key : List.of("END", "shift END", "ctrl END", "ctrl shift END")) {
                editor.setCaretPosition(0);
                var stroke = KeyStroke.getKeyStroke(key);
                var action = com.intellij.openapi.actionSystem.ex.ActionUtil.getActions(editor).stream()
                        .filter(a -> java.util.Arrays.stream(a.getShortcutSet().getShortcuts()).anyMatch(shortcut ->
                                shortcut instanceof com.intellij.openapi.actionSystem.KeyboardShortcut keyboard
                                        && stroke.equals(keyboard.getFirstKeyStroke())))
                        .findFirst().orElseThrow();
                action.actionPerformed(com.intellij.openapi.actionSystem.AnActionEvent.createFromAnAction(
                        action, null, "test", com.intellij.openapi.actionSystem.DataContext.EMPTY_CONTEXT));
                int expected = key.contains("ctrl") ? editor.getDocument().getLength() : "Первая строка".length();
                assertEquals(expected, editor.getCaretPosition(), key);
                assertEquals(key.contains("shift") ? 0 : expected, editor.getCaret().getMark(), key);
            }
        });
    }
    @Test void homeAndDeleteLineWorkThroughLocalIdeActionsOnRealComposer() throws Exception {
        withPanel((panel, sessions) -> {
            var editor = input(panel);
            String draft = "Первая строка\nВторая строка\nТретья строка";
            for (String key : List.of("HOME", "shift HOME", "ctrl HOME", "ctrl shift HOME")) {
                editor.setText(draft); editor.setCaretPosition(18);
                invokeIdeKey(editor, key);
                int expected = key.contains("ctrl") ? 0 : 14;
                assertEquals(expected, editor.getCaretPosition(), key);
                assertEquals(key.contains("shift") ? 18 : expected, editor.getCaret().getMark(), key);
            }
            for (int position : new int[]{0, 18, draft.length()}) {
                editor.setText(draft); editor.setCaretPosition(position);
                invokeIdeKey(editor, "ctrl Y");
                String expected = position == 0 ? "Вторая строка\nТретья строка"
                        : position == 18 ? "Первая строка\nТретья строка" : "Первая строка\nВторая строка";
                assertEquals(expected, editor.getText());
            }
            editor.setText("Единственная строка"); invokeIdeKey(editor, "ctrl Y"); assertEquals("", editor.getText());
            invokeIdeKey(editor, "ctrl Y"); assertEquals("", editor.getText());
            editor.setText("строка\n"); editor.setCaretPosition(7); invokeIdeKey(editor, "ctrl Y"); assertEquals("строка", editor.getText());
            editor.setEditable(false); invokeIdeKey(editor, "ctrl Y"); assertEquals("строка", editor.getText());
        });
    }
    private static void invokeIdeKey(ChatComposerInput editor, String key) {
        var stroke = KeyStroke.getKeyStroke(key);
        var action = com.intellij.openapi.actionSystem.ex.ActionUtil.getActions(editor).stream()
                .filter(a -> java.util.Arrays.stream(a.getShortcutSet().getShortcuts()).anyMatch(shortcut ->
                        shortcut instanceof com.intellij.openapi.actionSystem.KeyboardShortcut keyboard
                                && stroke.equals(keyboard.getFirstKeyStroke())))
                .findFirst().orElseThrow();
        action.actionPerformed(com.intellij.openapi.actionSystem.AnActionEvent.createFromAnAction(
                action, null, "test", com.intellij.openapi.actionSystem.DataContext.EMPTY_CONTEXT));
    }
    @Test void voiceStartsOffAndFailedSubmissionCannotOverwriteAnExistingDraft() throws Exception {
        withPanel((panel, sessions) -> {
            var button = (JToggleButton) named(panel, "voice-input");
            assertNotNull(button.getIcon()); assertFalse(button.isSelected());
            input(panel).setText("Ручной черновик");
            // No model is selected: sending is refused before a provider can be called.
            var method = AiAssistantChatPanel.class.getDeclaredMethod("deliverVoice", String.class); method.setAccessible(true);
            var error = assertThrows(java.lang.reflect.InvocationTargetException.class, () -> method.invoke(panel, "Голосовой запрос"));
            assertInstanceOf(IllegalStateException.class, error.getCause());
            assertEquals("Ручной черновик", input(panel).getText());
            assertEquals("Ручной черновик", sessions.current().draft);
        });
    }
    @Test void unsentVoiceDraftIsSavedToItsOriginalChat() throws Exception {
        withPanel((panel, sessions) -> {
            var original = sessions.current(); var other = sessions.create(); panel.selectSessionById(other.id);
            input(panel).setText("Второй чат");
            var method = AiAssistantChatPanel.class.getDeclaredMethod("preserveVoiceDraft", String.class, String.class); method.setAccessible(true);
            method.invoke(panel, original.id, "Незавершённая диктовка");
            assertEquals("Незавершённая диктовка", original.draft);
            assertEquals("Второй чат", input(panel).getText()); assertSame(other, sessions.current());
        });
    }

    @Test void promptHistoryCannotOverwriteTypedDraftEvenWhenActionIsInvokedDirectly() throws Exception {
        withPanel((panel, sessions) -> {
            sessions.current().promptHistory.addAll(List.of("older prompt", "latest prompt"));
            var editor = input(panel);
            for (String draft : List.of("Текущий текст", "первая строка\nвторая строка", " ", "[Изображение 1]")) {
                editor.setText(draft);
                for (int position : new int[]{0, editor.getDocument().getLength()}) {
                    editor.setCaretPosition(position);
                    assertNotEquals("previous-prompt", editor.getInputMap().get(KeyStroke.getKeyStroke("UP")));
                    editor.getActionMap().get("previous-prompt").actionPerformed(new java.awt.event.ActionEvent(editor, 0, ""));
                    assertEquals(draft, editor.getText());
                }
            }
            editor.setText("");
            editor.getActionMap().get("previous-prompt").actionPerformed(new java.awt.event.ActionEvent(editor, 0, ""));
            assertEquals("latest prompt", editor.getText());
            editor.setCaretPosition(editor.getDocument().getLength()); editor.replaceSelection(" edited");
            editor.getActionMap().get("previous-prompt").actionPerformed(new java.awt.event.ActionEvent(editor, 0, ""));
            assertEquals("latest prompt edited", editor.getText());
        });
    }

    @Test void historyKeysRequireAnUnselectedCaretAtTheEndOfAnUneditedPrompt() throws Exception {
        withPanel((panel, sessions) -> {
            var editor = input(panel);
            var up = KeyStroke.getKeyStroke("UP");
            var down = KeyStroke.getKeyStroke("DOWN");
            var event = new java.awt.event.ActionEvent(editor, 0, "");
            String latest = "Первая строка\nВторая строка";
            sessions.current().promptHistory.addAll(List.of("Раньше", latest));
            editor.setText("");
            editor.getActionForKeyStroke(up).actionPerformed(event);
            assertEquals(latest, editor.getText());
            int end = latest.length();
            editor.setCaretPosition(end - 2);
            assertNotEquals("previous-prompt", editor.getInputMap().get(up));
            assertNotEquals("next-prompt", editor.getInputMap().get(down));
            editor.setSize(400, 100);
            editor.getActionForKeyStroke(up).actionPerformed(event);
            assertEquals(latest, editor.getText());
            assertTrue(editor.getCaretPosition() <= latest.indexOf('\n'), "Up must move to the preceding visual line");
            editor.moveCaretPosition(end);
            assertNotEquals("previous-prompt", editor.getInputMap().get(up), "Selection ends at the last character");
            editor.setCaretPosition(end);
            assertEquals("previous-prompt", editor.getInputMap().get(up));
            editor.getActionForKeyStroke(up).actionPerformed(event);
            assertEquals("Раньше", editor.getText());
            editor.getActionForKeyStroke(down).actionPerformed(event);
            assertEquals(latest, editor.getText());
            editor.replaceSelection("!");
            editor.select(end, end + 1);
            editor.replaceSelection("");
            assertEquals(latest, editor.getText());
            assertNotEquals("previous-prompt", editor.getInputMap().get(up), "Edited text is a draft even if it matches history");
        });
    }

    @Test void oldClipboardImagesAreNotDraftAttachmentsOrSentAgain() throws Exception {
        withPanel((panel, sessions) -> {
            var session = sessions.current();
            ((JToggleButton) named(panel, "include-context")).doClick();
            session.imagePaths.add("clipboard:legacy.png");
            session.imagePaths.add("clipboard:sent.png");
            session.imageMarkers.put("[Изображение 1]", "clipboard:sent.png");
            input(panel).setText("Новый вопрос без изображений");
            assertTrue(panel.draftImagePaths().isEmpty());
            assertTrue(panel.imageAttachments(input(panel).getText()).isEmpty());
            input(panel).setText("Повторно используй [Изображение 1]");
            assertEquals(List.of("clipboard:sent.png"), panel.draftImagePaths());
            assertEquals(1, panel.imageAttachments(input(panel).getText()).size());
        });
    }

    @Test void pastedImagesStayAtTheirInsertionPositionsAndAreNotResentWithoutMarkers() throws Exception {
        withPanel((panel, sessions) -> {
            ChatComposerInput input = input(panel);
            var image = new java.awt.image.BufferedImage(8, 8, java.awt.image.BufferedImage.TYPE_INT_RGB);
            var flavor = java.awt.datatransfer.DataFlavor.imageFlavor;
            var clipboard = new java.awt.datatransfer.Transferable() {
                public java.awt.datatransfer.DataFlavor[] getTransferDataFlavors() { return new java.awt.datatransfer.DataFlavor[]{flavor}; }
                public boolean isDataFlavorSupported(java.awt.datatransfer.DataFlavor candidate) { return flavor.equals(candidate); }
                public Object getTransferData(java.awt.datatransfer.DataFlavor candidate) { return image; }
            };
            input.setText("До вставки. После вставки.");
            input.setCaretPosition("До вставки.".length());
            assertTrue(input.getTransferHandler().importData(input, clipboard));
            assertEquals("До вставки.\n[Изображение 1]\n После вставки.", input.getText());
            input.setCaretPosition(input.getText().length());
            input.replaceSelection(" Второй пример:");
            assertTrue(input.getTransferHandler().importData(input, clipboard));
            input.replaceSelection("Сравни изображения.");
            await("Images were not stored", () -> sessions.current().imageMarkers.size() == 2);
            await("Both pasted pictures must appear in the editor", () -> {
                var document = input.getStyledDocument();
                String draft = input.getText();
                return javax.swing.text.StyleConstants.getIcon(document.getCharacterElement(draft.indexOf("[Изображение 1]")).getAttributes()) != null
                        && javax.swing.text.StyleConstants.getIcon(document.getCharacterElement(draft.indexOf("[Изображение 2]")).getAttributes()) != null;
            });
            assertTrue(input.getText().endsWith("[Изображение 2]\nСравни изображения."));
            var attachments = panel.imageAttachments(input.getText());
            assertEquals(2, attachments.size());
            assertEquals("[Изображение 1]", attachments.get(0).marker());
            assertEquals("[Изображение 2]", attachments.get(1).marker());
            assertTrue(panel.imageAttachments("Следующий вопрос без изображений").isEmpty());
            assertEquals(input.getText(), sessions.current().draft);
        });
    }

    private static Project project;

    @BeforeAll static void setup() throws Exception {
        TestApplicationManager.getInstance();
        SwingUtilities.invokeAndWait(() -> project = ProjectManager.getInstance().getDefaultProject());
        PlatformTestUtil.waitForAllBackgroundActivityToCalmDown();
    }

    @Test void providerAndModelPickersAreIndependentAndModelChangeKeepsThreadAndDraft() throws Exception {
        withPanel((panel, sessions) -> {
            var current = sessions.current();
            current.nativeSessionId = "019e309f-5fe7-7a93-90d0-ce794686cdfd";
            var input = input(panel);
            input.setText("Keep this unsent draft");
            panel.updateModels(catalog());
            var providers = picker(panel, "llm-picker");
            var models = picker(panel, "model-picker");

            assertEquals(2, providers.getItemCount(), "Model discovery must not multiply provider choices");
            for (int i = 0; i < providers.getItemCount(); i++) {
                var choice = assertInstanceOf(ChatProviderRegistry.Choice.class, providers.getItemAt(i));
                assertTrue(choice.model().isEmpty());
            }
            assertNotSame(providers, models);
            selectModel(models, "engine-a");
            assertEquals("engine-a", current.selectedModel);
            assertEquals("medium", current.reasoningEffort);
            selectModel(models, "engine-b");

            assertSame(current, sessions.current(), "Selecting a model must not create or select another chat");
            assertEquals(1, sessions.sessions.size());
            assertEquals("019e309f-5fe7-7a93-90d0-ce794686cdfd", current.remoteId());
            assertEquals("engine-b", current.selectedModel);
            assertEquals("Keep this unsent draft", input.getText());
            assertEquals(input.getText(), current.draft);
            assertEquals("codex", ((ChatProviderRegistry.Choice) providers.getSelectedItem()).id());
        });
    }

    @Test void modelLabelsCannotCreateHtmlViewsOrRemoteImageTooltips() throws Exception {
        withPanel((panel, sessions) -> {
            String label = "<html><img src='https://untrusted.invalid/model-icon'>";
            var model = new CodexModels.Model("untrusted-model", "untrusted-model", label);
            panel.updateModels(List.of(model));
            var picker = picker(panel, "model-picker");
            selectModel(picker, "untrusted-model");
            @SuppressWarnings("unchecked")
            var renderer = (ListCellRenderer<Object>) picker.getRenderer();
            var component = assertInstanceOf(JLabel.class,
                    renderer.getListCellRendererComponent(new JList<>(), model, 0, false, false));
            assertEquals(label, component.getText());
            assertEquals(Boolean.TRUE, component.getClientProperty("html.disable"));
            assertNull(component.getClientProperty(javax.swing.plaf.basic.BasicHTML.propertyKey));
            assertTrue(picker.getToolTipText().startsWith("Модель: "));
            assertFalse(javax.swing.plaf.basic.BasicHTML.isHTMLString(picker.getToolTipText()));
        });
    }

    @Test void unsupportedEffortStaysVisibleAndSelectionsReturnWithTheirProvider() throws Exception {
        withPanel((panel, sessions) -> {
            panel.updateModels(catalog());
            var models = picker(panel, "model-picker");
            var effort = picker(panel, "reasoning-effort");
            selectModel(models, "engine-plain");
            assertTrue(effort.isVisible());
            assertFalse(effort.isEnabled());
            assertEquals(1, effort.getItemCount());
            assertEquals("", ((CodexModels.Effort) effort.getSelectedItem()).value());
            assertEquals("", sessions.current().reasoningEffort);

            selectModel(models, "engine-a");
            assertTrue(effort.isVisible());
            assertTrue(effort.isEnabled());
            effort.setSelectedIndex(1);
            var codex = sessions.current();
            assertEquals("high", codex.reasoningEffort);
            input(panel).setText("Codex draft");
            var providers = picker(panel, "llm-picker");
            selectProvider(providers, "fixture-local");
            assertEquals("fixture-local", sessions.current().providerId);
            assertTrue(effort.isVisible());
            assertFalse(effort.isEnabled());
            input(panel).setText("Local provider draft");

            selectProvider(providers, "codex");
            assertSame(codex, sessions.current());
            assertEquals("engine-a", ((CodexModels.Model) models.getSelectedItem()).model());
            assertEquals("high", ((CodexModels.Effort) effort.getSelectedItem()).value());
            assertEquals("Codex draft", input(panel).getText());
            selectProvider(providers, "fixture-local");
            assertEquals("Local provider draft", input(panel).getText());
        });
    }

    @Test void oneSubmitButtonStopsOnlySelectedTaskAndProviderSwitchKeepsBackgroundTask() throws Exception {
        Path root = Files.createTempDirectory("agty-composer-test");
        try {
            withPanel((panel, sessions) -> {
                var runner = project.getService(ChatExecutionService.class).runner();
                var first = sessions.current();
                first.totalTaskMillis = 65_000;
                var firstRequest = new WaitingRequest();
                var secondRequest = new WaitingRequest();
                ChatSessions.Session second = null;
                var submit = assertInstanceOf(JButton.class, named(panel, "submit-or-stop"));
                var total = assertInstanceOf(JLabel.class, named(panel, "total-task-time"));
                var status = assertInstanceOf(JLabel.class, named(panel, "chat-status"));
                assertFalse(submit.isBorderPainted());
                assertEquals("↑", submit.getText());
                assertEquals(1, countNamed(panel, "submit-or-stop"));
                try {
                    runner.start(first, firstRequest, root, "first task", "first task", "Fixture", false);
                    await("First task did not start", () -> firstRequest.started.getCount() == 0);
                    assertSame(submit, named(panel, "submit-or-stop"));
                    assertEquals("■", submit.getText());
                    var edit = assertInstanceOf(JToggleButton.class, named(panel, "access-mode"));
                    assertTrue(edit.isSelected()); assertTrue(edit.isEnabled());
                    assertTrue(total.getText().startsWith("Всего 1 мин"));
                    input(panel).setText("First unsent draft");
                    var providers = picker(panel, "llm-picker");
                    assertTrue(providers.isEnabled(), "Changing provider must remain possible while a chat runs in the background");
                    selectProvider(providers, "fixture-local");
                    second = sessions.current();
                    assertNotSame(first, second);
                    assertEquals("Всего 0 с", total.getText());
                    assertEquals(0, firstRequest.cancelled.get());
                    assertTrue(runner.task(first.id).active());
                    assertSame(submit, named(panel, "submit-or-stop"));
                    assertEquals("↑", submit.getText());

                    runner.start(second, secondRequest, root, "second task", "second task", "Fixture", false);
                    await("Second task did not start", () -> secondRequest.started.getCount() == 0);
                    input(panel).setText("Second unsent draft");
                    assertEquals("■", submit.getText());
                    var selected = second;
                    submit.doClick();
                    await("Selected task did not stop", () -> !runner.task(selected.id).active());
                    assertEquals(1, secondRequest.cancelled.get());
                    assertEquals(runner.task(selected.id).elapsedMillis(), selected.totalTaskMillis);
                    assertEquals("Всего " + AiAssistantChatPanel.elapsed(selected.totalTaskMillis / 1000), total.getText());
                    assertEquals(0, firstRequest.cancelled.get());
                    assertTrue(runner.task(first.id).active());
                    assertSame(submit, named(panel, "submit-or-stop"));
                    assertEquals("↑", submit.getText());
                    assertEquals("Second unsent draft", input(panel).getText());
                    assertEquals("Second unsent draft", selected.draft);

                    selectProvider(providers, "codex");
                    assertSame(first, sessions.current());
                    assertEquals("First unsent draft", input(panel).getText());
                    assertSame(submit, named(panel, "submit-or-stop"));
                    assertEquals("■", submit.getText());
                    firstRequest.release.countDown();
                    await("Background task did not finish", () -> !runner.task(first.id).active());
                    long duration = runner.task(first.id).elapsedMillis();
                    assertEquals(65_000 + duration, first.totalTaskMillis);
                    assertEquals(duration, first.lastSuccessfulTaskMillis);
                    assertEquals("Готово · " + AiAssistantChatPanel.elapsed(duration / 1000), status.getText());
                    assertEquals("Всего " + AiAssistantChatPanel.elapsed(first.totalTaskMillis / 1000), total.getText());
                    assertEquals("↑", submit.getText());
                    assertEquals("First unsent draft", input(panel).getText());
                } finally {
                    firstRequest.release.countDown(); secondRequest.release.countDown();
                    awaitFinished(runner, first);
                    if (second != null) awaitFinished(runner, second);
                }
            });
        } finally { Files.deleteIfExists(root); }
    }

    @Test void composerSettingsRemainEditableWhileTaskRunsAndContextStartsDisabled() throws Exception {
        withPanel((panel, sessions) -> {
            var context = (JToggleButton) named(panel, "include-context");
            assertFalse(context.isSelected());
            panel.updateModels(catalog());
            var active = AiAssistantChatPanel.class.getDeclaredField("active"); active.setAccessible(true);
            active.set(panel, new ChatProvider.Request() {
                public void run(Path path, String prompt, Consumer<ChatEvent> events) { }
                public void cancel() { }
            });
            var busy = AiAssistantChatPanel.class.getDeclaredMethod("busy", boolean.class);
            busy.setAccessible(true); busy.invoke(panel, true);
            for (String name : List.of("include-context", "context-preview", "access-mode", "unrestricted-mode", "model-picker", "voice-input"))
                assertTrue(((JComponent) named(panel, name)).isEnabled(), name);
            var microphone = (JToggleButton) named(panel, "voice-input");
            microphone.setSelected(true); microphone.doClick();
            assertFalse(microphone.isSelected(), "Microphone can be switched off while the main model is thinking");
            context.doClick(); assertTrue(sessions.current().includeContext);
            ((JToggleButton) named(panel, "access-mode")).doClick();
            assertFalse(sessions.writeAccess);
            selectModel(picker(panel, "model-picker"), "engine-b");
            assertEquals("engine-b", sessions.current().selectedModel);
            var effort = picker(panel, "reasoning-effort");
            assertTrue(effort.isEnabled());
            effort.setSelectedIndex(1);
            assertEquals("high", sessions.current().reasoningEffort);
        });
    }

    @Test void accessButtonsReflectPermissionsAndFullAccessRequiresExplicitConfirmation() throws Exception {
        withPanel((panel, sessions) -> {
            var edit = assertInstanceOf(JToggleButton.class, named(panel, "access-mode"));
            var full = assertInstanceOf(JToggleButton.class, named(panel, "unrestricted-mode"));
            var context = assertInstanceOf(JToggleButton.class, named(panel, "include-context"));
            boolean approvals = sessions.interactiveApprovals;
            assertTrue(edit.isSelected());
            assertFalse(full.isSelected());
            assertFalse(context.isSelected());
            edit.doClick();
            assertFalse(edit.isSelected());
            assertFalse(sessions.writeAccess);
            context.doClick();
            assertTrue(context.isSelected());
            assertTrue(sessions.current().includeContext);
            context.doClick();
            assertFalse(context.isSelected());
            assertFalse(sessions.current().includeContext);

            var confirmations = new AtomicInteger();
            var previousDialog = TestDialogManager.setTestDialog(message -> {
                confirmations.incrementAndGet(); return Messages.NO;
            });
            try {
                full.doClick();
                assertEquals(1, confirmations.get());
                assertFalse(full.isSelected());
                assertFalse(sessions.unrestrictedAccess);
                assertFalse(edit.isSelected());
                assertFalse(sessions.writeAccess);
                TestDialogManager.setTestDialog(message -> {
                    confirmations.incrementAndGet(); return Messages.YES;
                });
                full.doClick();
                assertEquals(2, confirmations.get());
                assertTrue(full.isSelected());
                assertTrue(sessions.unrestrictedAccess);
                assertTrue(sessions.writeAccess);
                assertTrue(edit.isSelected());
                assertFalse(edit.isEnabled(), "Full access cannot visually become read-only without leaving full access");
                full.doClick();
                assertEquals(2, confirmations.get(), "Leaving full access must not request another escalation confirmation");
                assertFalse(full.isSelected());
                assertFalse(sessions.unrestrictedAccess);
                assertTrue(edit.isEnabled());
                assertEquals(approvals, sessions.interactiveApprovals, "The visual rewrite must preserve the user's approval policy");
            } finally { TestDialogManager.setTestDialog(previousDialog); }
        });
    }

    private static List<CodexModels.Model> catalog() {
        var efforts = List.of(new CodexModels.Effort("medium", "Balanced"), new CodexModels.Effort("high", "More reasoning"));
        return List.of(new CodexModels.Model("a", "engine-a", "Engine A", efforts, "medium"),
                new CodexModels.Model("b", "engine-b", "Engine B", efforts, "medium"),
                new CodexModels.Model("plain", "engine-plain", "Engine Plain"));
    }

    private static void selectModel(JComboBox<?> picker, String model) {
        for (int i = 0; i < picker.getItemCount(); i++) {
            if (((CodexModels.Model) picker.getItemAt(i)).model().equals(model)) { picker.setSelectedIndex(i); return; }
        }
        fail("Missing model " + model);
    }

    private static void selectProvider(JComboBox<?> picker, String id) {
        for (int i = 0; i < picker.getItemCount(); i++) {
            if (((ChatProviderRegistry.Choice) picker.getItemAt(i)).id().equals(id)) { picker.setSelectedIndex(i); return; }
        }
        fail("Missing provider " + id);
    }

    private static JComboBox<?> picker(Container parent, String name) { return assertInstanceOf(JComboBox.class, named(parent, name)); }
    private static ChatComposerInput input(Container parent) {
        for (Component child : parent.getComponents()) {
            if (child instanceof ChatComposerInput area) return area;
            if (child instanceof Container nested) {
                ChatComposerInput area = input(nested); if (area != null) return area;
            }
        }
        return null;
    }
    private static Component named(Component component, String name) {
        if (name.equals(component.getName())) return component;
        if (component instanceof Container parent) for (Component child : parent.getComponents()) {
            Component found = named(child, name); if (found != null) return found;
        }
        return null;
    }
    private static int countNamed(Component component, String name) {
        int count = name.equals(component.getName()) ? 1 : 0;
        if (component instanceof Container parent) for (Component child : parent.getComponents()) count += countNamed(child, name);
        return count;
    }
    private static void await(String message, java.util.function.BooleanSupplier condition) {
        PlatformTestUtil.waitWithEventsDispatching(message, condition, 5);
    }
    private static void awaitFinished(TaskRunner runner, ChatSessions.Session session) {
        if (runner.task(session.id) != null) await("Fixture task did not finish", () -> !runner.task(session.id).active());
    }
    private static final class WaitingRequest implements ChatProvider.Request {
        final CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        final AtomicInteger cancelled = new AtomicInteger();
        public void run(Path directory, String prompt, Consumer<ChatEvent> events) throws Exception {
            started.countDown(); release.await();
        }
        public void cancel() { cancelled.incrementAndGet(); release.countDown(); }
    }

    @FunctionalInterface private interface PanelCheck { void run(AiAssistantChatPanel panel, ChatSessions.ProjectSessions sessions) throws Exception; }
    private static void withPanel(PanelCheck check) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            String key = ProjectIdentity.getInstance(project).stableId(project);
            var store = ApplicationManager.getApplication().getService(ChatSessions.class);
            var previous = store.getState().projects.remove(key);
            var providers = List.of(new ChatProviderRegistry.Choice("codex", "Codex", () -> { throw new AssertionError("No model call expected"); }),
                    new ChatProviderRegistry.Choice("fixture-local", "Local fixture", () -> { throw new AssertionError("No model call expected"); }));
            var panel = new AiAssistantChatPanel(project, providers, false);
            try { check.run(panel, store.project(key)); }
            catch (Exception e) { throw new AssertionError(e); }
            finally {
                panel.dispose(); store.getState().projects.remove(key);
                if (previous != null) store.getState().projects.put(key, previous);
            }
        });
    }
}
