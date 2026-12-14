package org.agty.aiassistant.ui;

import com.intellij.openapi.project.ProjectManager;
import com.intellij.testFramework.TestApplicationManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.*;
import static org.junit.jupiter.api.Assertions.*;

class VoiceDictationDialogTest {
    @BeforeAll static void setup() { TestApplicationManager.getInstance(); }
    @Test void showsOnlyDictationAndClearsItAfterDeliveryKeepingUnsentDraft() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var dialog = new VoiceDictationDialog(ProjectManager.getInstance().getDefaultProject(), () -> {}, () -> {}, () -> {}, () -> {});
            try {
                dialog.append("Исходный текст");
                dialog.status("Не отправлено");
                assertEquals("Исходный текст", dialog.draft());
                assertNull(find(dialog.createCenterPanel(), "voice-corrected", JTextArea.class));
                dialog.sent();
                assertEquals("", dialog.text()); assertEquals("", dialog.draft());
                dialog.append("Новая диктовка"); assertEquals("Новая диктовка", dialog.draft());
            } finally { dialog.close(0); }
        });
    }
    @Test void showsLiveSoundAndResetsMeterWhilePaused() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var dialog = new VoiceDictationDialog(ProjectManager.getInstance().getDefaultProject(), () -> {}, () -> {}, () -> {}, () -> {});
            try {
                dialog.loading(false);
                var meter = find(dialog.createCenterPanel(), "voice-microphone-level", JProgressBar.class);
                dialog.microphoneLevel(-20, -38, false); assertEquals(40, meter.getValue()); assertTrue(meter.isEnabled());
                dialog.microphoneLevel(-96, -38, false); assertEquals(0, meter.getValue());
                dialog.microphoneLevel(-20, -38, true); assertEquals(0, meter.getValue()); assertFalse(meter.isEnabled());
            } finally { dialog.close(0); }
        });
    }
    @Test void loadingIsVisibleAndActionsOnlyBecomeAvailableAfterWarmup() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var actions = new java.util.ArrayList<String>();
            var dialog = new VoiceDictationDialog(ProjectManager.getInstance().getDefaultProject(),
                    () -> actions.add("stop"), () -> actions.add("clear"), () -> actions.add("send"), () -> actions.add("cancel"));
            try {
                var root = dialog.createCenterPanel();
                var recognize = find(root, "voice-stop", JButton.class);
                var clear = find(root, "voice-clear", JButton.class);
                var send = find(root, "voice-send", JButton.class);
                var warmup = find(root, "voice-warmup", JLabel.class);
                assertTrue(warmup.getText().contains("Прогрев"));
                assertTrue(find(root, "voice-loading-panel", JPanel.class).isVisible());
                assertFalse(find(root, "voice-ready-panel", JPanel.class).isVisible());
                for (var button : new JButton[]{recognize, clear, send}) { assertFalse(button.isEnabled()); button.doClick(); }
                assertTrue(actions.isEmpty());
                dialog.busy(false); assertFalse(send.isEnabled(), "Correction state cannot bypass warmup");
                assertTrue(dialog.createActions()[0].isEnabled());
                dialog.createActions()[0].actionPerformed(new java.awt.event.ActionEvent(this, 0, "cancel"));
                assertEquals(java.util.List.of("cancel"), actions); actions.clear();
                dialog.loading(false);
                assertFalse(find(root, "voice-loading-panel", JPanel.class).isVisible());
                assertTrue(find(root, "voice-ready-panel", JPanel.class).isVisible());
                assertFalse(recognize.isEnabled(), "Stop is enabled only during dictation");
                dialog.dictating(true);
                for (var button : new JButton[]{recognize, clear, send}) { assertTrue(button.isEnabled()); button.doClick(); }
                assertEquals(java.util.List.of("stop", "clear", "send"), actions);
                dialog.busy(true);
                assertFalse(clear.isEnabled()); assertFalse(send.isEnabled());
                assertTrue(dialog.createActions()[0].isEnabled());
            } finally { dialog.close(0); }
        });
    }
    @Test void previewsReplaceOnlyTheCurrentPhraseAndClearOrSendRemovesThem() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var dialog = new VoiceDictationDialog(ProjectManager.getInstance().getDefaultProject(), () -> {}, () -> {}, () -> {}, () -> {});
            try {
                dialog.loading(false); dialog.append("Уже готовая фраза.");
                dialog.preview("Добавь"); assertEquals("Уже готовая фраза. Добавь", dialog.text());
                dialog.preview("Добавь проверку"); assertEquals("Уже готовая фраза. Добавь проверку", dialog.text());
                var editor = find(dialog.createCenterPanel(), "voice-transcription", JTextArea.class);
                assertFalse(editor.isEditable(), "Provisional phrase must not overwrite manual edits");
                dialog.discardPreview(); dialog.append("Добавь проверку данных.");
                assertEquals("Уже готовая фраза. Добавь проверку данных.", dialog.text()); assertTrue(editor.isEditable());
                dialog.preview("Следующий текст"); dialog.begin(); assertEquals("", dialog.text()); assertTrue(editor.isEditable());
                dialog.preview("Новая фраза"); dialog.sent(); assertEquals("", dialog.text()); assertEquals("", dialog.draft());
            } finally { dialog.close(0); }
        });
    }
    @Test void inferenceProgressIsVisibleWithoutReplacingTranscriptOrCommandStatus() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var dialog = new VoiceDictationDialog(ProjectManager.getInstance().getDefaultProject(), () -> {}, () -> {}, () -> {}, () -> {});
            try {
                dialog.loading(false); dialog.append("Уже распознано.");
                dialog.preview("Продолжаю говорить"); dialog.recognition("Предварительно: 4,0 с речи · обработка 1,5 с. Запись продолжается.");
                dialog.recognitionModel("small", "cpu");
                var progress = find(dialog.createCenterPanel(), "voice-recognition-status", JLabel.class);
                assertTrue(progress.getText().contains("Запись продолжается")); assertTrue(progress.getToolTipText().contains("cpu"));
                assertEquals("Уже распознано. Продолжаю говорить", dialog.text());
                assertTrue(dialog.commitPreview()); assertFalse(dialog.commitPreview());
                assertTrue(find(dialog.createCenterPanel(), "voice-transcription", JTextArea.class).isEditable());
            } finally { dialog.close(0); }
        });
    }
    @Test void backgroundFollowsDictationModeNotInterimInferenceAndResetsAfterSend() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var dialog = new VoiceDictationDialog(ProjectManager.getInstance().getDefaultProject(), () -> {}, () -> {}, () -> {}, () -> {});
            try {
                dialog.loading(false);
                var editor = find(dialog.createCenterPanel(), "voice-transcription", JTextArea.class);
                int ordinary = editor.getBackground().getRGB();
                dialog.recognition("Обработка команды активации"); assertEquals(ordinary, editor.getBackground().getRGB());
                dialog.dictating(true); int active = editor.getBackground().getRGB(); assertNotEquals(ordinary, active);
                dialog.preview("Текущая фраза"); dialog.discardPreview(); assertEquals(active, editor.getBackground().getRGB());
                dialog.recognition("Слушаю. Пауза между словами."); assertEquals(active, editor.getBackground().getRGB());
                dialog.begin(); assertEquals(active, editor.getBackground().getRGB(), "Clear does not stop dictation");
                dialog.append("Запрос"); dialog.sent(); assertEquals(ordinary, editor.getBackground().getRGB());
                assertEquals("Отправить", find(dialog.createCenterPanel(), "voice-send", JButton.class).getText());
            } finally { dialog.close(0); }
        });
    }
    private static <T> T find(Container root, String name, Class<T> type) {
        for (var child : root.getComponents()) {
            if (name.equals(child.getName()) && type.isInstance(child)) return type.cast(child);
            if (child instanceof Container container) { var result = find(container, name, type); if (result != null) return result; }
        }
        return null;
    }
}
