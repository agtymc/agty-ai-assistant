package org.agty.aiassistant.ui;

import com.intellij.openapi.project.ProjectManager;
import com.intellij.testFramework.TestApplicationManager;
import org.agty.aiassistant.settings.SpeechSettings;
import org.agty.aiassistant.speech.VoiceCommands;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.util.ArrayList;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises control commands without opening a microphone, loading a model or starting Codex. */
class VoiceInputControllerTest {
    @BeforeAll static void setup() { TestApplicationManager.getInstance(); }
    @Test void voiceAndMouseControlsKeepDraftAndClearDictationWithoutSending() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var project = ProjectManager.getInstance().getDefaultProject();
            var preserved = new ArrayList<String>(); var delivered = new ArrayList<String>();
            var controller = new VoiceInputController(project, () -> "chat", () -> {}, delivered::add,
                    (session, text) -> preserved.add(session + ":" + text), (enabled, status) -> {});
            var dialog = new VoiceDictationDialog(project, () -> call(controller, "finishDictation"),
                    () -> call(controller, "clear"), () -> fail("Unexpected submission"), controller::stop);
            try {
                field(controller, "dialog", dialog); field(controller, "config", new SpeechSettings.Data().configuration());
                field(controller, "commands", new VoiceCommands("Ассистент", "Отправить"));
                field(controller, "target", "chat"); field(controller, "queue", new org.agty.aiassistant.speech.SpeechRecognitionQueue());
                dialog.append("Ручной текст");
                call(controller, "startDictation"); // Warmup has not finished.
                assertEquals(false, field(controller, "dictating"));
                field(controller, "ready", true); dialog.loading(false);
                accept(controller, "Ассистент!");
                assertEquals(true, field(controller, "dictating")); assertEquals("Ручной текст", dialog.text());
                accept(controller, "Ассистент!"); assertEquals("Ручной текст Ассистент!", dialog.text());
                long epoch = (long) field(controller, "utteranceEpoch");
                accept(controller, "Команда очистить!");
                assertEquals("", dialog.text()); assertEquals("", dialog.draft());
                assertEquals(epoch + 1, field(controller, "utteranceEpoch"));
                accept(controller, "Новая диктовка"); assertEquals("Новая диктовка", dialog.text());
                call(controller, "clear"); assertEquals("", dialog.text());
                accept(controller, "Текст для черновика"); accept(controller, "Команда отмена!");
                assertEquals(java.util.List.of("chat:Текст для черновика"), preserved);
                assertTrue(delivered.isEmpty()); assertNull(field(controller, "dialog"));
            } finally { controller.close(); }
        });
    }
    @Test void interimCommandsAreInertFinalsReplacePreviewsAndSubmissionWaitsForFinalTail() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var delivered = new ArrayList<String>();
            var controller = new VoiceInputController(ProjectManager.getInstance().getDefaultProject(), () -> "chat", () -> {},
                    delivered::add, (id, text) -> {}, (enabled, status) -> {});
            var dialog = new VoiceDictationDialog(ProjectManager.getInstance().getDefaultProject(), () -> {}, () -> {}, () -> {}, () -> {});
            try {
                field(controller, "dialog", dialog); field(controller, "config", new SpeechSettings.Data().configuration());
                field(controller, "commands", new VoiceCommands("Ассистент", "Отправить"));
                field(controller, "target", "chat"); field(controller, "ready", true); field(controller, "dictating", true);
                field(controller, "queue", new org.agty.aiassistant.speech.SpeechRecognitionQueue()); dialog.loading(false);
                dialog.append("Готово.");
                recognized(controller, false, false, 0, "Новая");
                recognized(controller, false, false, 0, "Новая фраза");
                assertEquals("Готово. Новая фраза", dialog.text());
                recognized(controller, false, false, 0, "Команда очистить!"); assertEquals("Готово.", dialog.text());
                recognized(controller, false, false, 0, "Команда отправить!"); assertTrue(delivered.isEmpty());
                recognized(controller, false, false, 0, "Новая фраза");
                field(controller, "finishing", true); dialog.busy(true);
                recognized(controller, true, false, 0, "Новая фраза с последними словами.");
                assertTrue(delivered.isEmpty(), "Final result is not the submission barrier");
                recognized(controller, false, true, 0, "");
                assertEquals(java.util.List.of("Готово. Новая фраза с последними словами."), delivered);
                assertEquals("", dialog.text()); assertEquals(false, field(controller, "dictating"));
                call(controller, "startDictation"); call(controller, "clear");
                recognized(controller, false, false, 0, "Устаревший текст");
                recognized(controller, true, false, 0, "Устаревшая фраза.");
                assertEquals("", dialog.text());
                recognized(controller, false, false, 2, "Свежий текст"); assertEquals("Свежий текст", dialog.text());
                recognized(controller, true, false, 2, ""); assertEquals("Свежий текст", dialog.text(), "An empty final keeps useful interim dictation");
                dialog.sent(); field(controller, "utteranceEpoch", 3L); field(controller, "dictating", false);
                recognized(controller, true, false, 2, "Опоздавший результат"); assertEquals("", dialog.text());
            } finally { controller.close(); }
        });
    }
    @Test void wakeIsFinalOnlyAndContextualCommandWordsAreNeverActions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var controller = new VoiceInputController(ProjectManager.getInstance().getDefaultProject(), () -> "chat", () -> {}, text -> fail("Unexpected send"), (id, text) -> {}, (active, status) -> {});
            var dialog = new VoiceDictationDialog(ProjectManager.getInstance().getDefaultProject(), () -> {}, () -> {}, () -> {}, () -> {});
            try {
                field(controller, "dialog", dialog); field(controller, "config", new SpeechSettings.Data().configuration());
                field(controller, "commands", new VoiceCommands("Ассистент", "Отправить")); field(controller, "target", "chat"); field(controller, "ready", true);
                field(controller, "queue", new org.agty.aiassistant.speech.SpeechRecognitionQueue()); dialog.loading(false);
                recognized(controller, false, false, 0, "Ассистент"); assertEquals(false, field(controller, "dictating"));
                recognized(controller, true, false, 0, "Ассистент помогает писать код"); assertEquals(false, field(controller, "dictating"));
                recognized(controller, true, false, 0, "Ассистент!"); assertEquals(true, field(controller, "dictating"));
                recognized(controller, true, false, 0, "Ассистент должен обработать команду стоп. Команда отправить.");
                assertEquals("Ассистент должен обработать команду стоп. Команда отправить.", dialog.text());
                recognized(controller, true, false, 0, "Отправить"); assertTrue(dialog.text().endsWith("Отправить"));
            } finally { controller.close(); }
        });
    }
    @Test void failedDirectDeliveryKeepsOriginalTextAndDictationModeForRetry() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var accepted = new ArrayList<String>(); var attempts = new java.util.concurrent.atomic.AtomicInteger();
            var controller = new VoiceInputController(ProjectManager.getInstance().getDefaultProject(), () -> "chat", () -> {}, text -> {
                if (attempts.getAndIncrement() == 0) throw new IllegalStateException("Чат пока недоступен");
                accepted.add(text);
            }, (id, text) -> {}, (enabled, status) -> {});
            var dialog = new VoiceDictationDialog(ProjectManager.getInstance().getDefaultProject(), () -> {}, () -> {}, () -> {}, () -> {});
            try {
                field(controller, "dialog", dialog); field(controller, "config", new SpeechSettings.Data().configuration());
                field(controller, "commands", new VoiceCommands("Ассистент", "Отправить"));
                field(controller, "target", "chat"); field(controller, "ready", true);
                field(controller, "queue", new org.agty.aiassistant.speech.SpeechRecognitionQueue()); dialog.loading(false);
                call(controller, "startDictation"); dialog.append("проврка без редактирования");
                call(controller, "submit");
                assertEquals("проврка без редактирования", dialog.text()); assertEquals(true, field(controller, "dictating"));
                call(controller, "submit");
                assertEquals(java.util.List.of("проврка без редактирования"), accepted); assertEquals("", dialog.text());
                assertEquals(false, field(controller, "dictating"));
            } finally { controller.close(); }
        });
    }
    @Test void stopPreservesTextRejectsLateResultsAndWakeContinuesTheSameDraft() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var delivered = new ArrayList<String>();
            var controller = new VoiceInputController(ProjectManager.getInstance().getDefaultProject(), () -> "chat", () -> {}, delivered::add, (id, text) -> {}, (active, status) -> {});
            var dialog = new VoiceDictationDialog(ProjectManager.getInstance().getDefaultProject(), () -> call(controller, "finishDictation"), () -> {}, () -> {}, () -> {});
            try {
                field(controller, "dialog", dialog); field(controller, "config", new SpeechSettings.Data().configuration());
                field(controller, "commands", new VoiceCommands("Ассистент", "Отправить")); field(controller, "ready", true);
                field(controller, "target", "chat"); field(controller, "queue", new org.agty.aiassistant.speech.SpeechRecognitionQueue()); dialog.loading(false);
                accept(controller, "Ассистент!"); accept(controller, "первая фраза.");
                recognized(controller, false, false, 0, "Команда стоп!"); assertEquals(true, field(controller, "dictating"));
                recognized(controller, true, false, 0, "Следующая фраза.");
                recognized(controller, true, false, 0, "Команда стоп!");
                assertEquals("первая фраза. Следующая фраза.", dialog.text()); assertEquals(false, field(controller, "dictating"));
                recognized(controller, true, false, 0, "Поздний результат"); assertFalse(dialog.text().contains("Поздний"));
                accept(controller, "Разговор без активации"); assertFalse(dialog.text().contains("Разговор"));
                accept(controller, "Ассистент!"); accept(controller, "продолжаю."); assertTrue(dialog.text().endsWith("продолжаю."));
                dialog.preview("Последние слова");
                field(controller, "finishing", true); field(controller, "stopAfterFlush", true); dialog.busy(true);
                recognized(controller, true, false, 1, "Последние слова полностью.");
                assertEquals(true, field(controller, "dictating"));
                recognized(controller, false, true, 1, "");
                assertTrue(dialog.text().endsWith("Последние слова полностью.")); assertEquals(false, field(controller, "dictating"));
                accept(controller, "Ассистент!"); dialog.preview("Ещё текст"); call(controller, "finishDictation");
                assertTrue(dialog.text().endsWith("Ещё текст")); assertEquals(false, field(controller, "dictating"));
                assertTrue(delivered.isEmpty(), "Stop never sends the draft");
            } finally { controller.close(); }
        });
    }
    @Test void pureDictationSuppressesCommandsAndExplicitActionsTransferWithoutSendingTwice() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var inserts = new ArrayList<String>(); var queued = new ArrayList<String>(); var attached = new ArrayList<String>();
            var controller = new VoiceInputController(ProjectManager.getInstance().getDefaultProject(), () -> "chat", () -> {}, text -> fail("Unexpected ordinary send"), (id, text) -> {}, (active, status) -> {});
            controller.actions(new VoiceInputController.Actions() {
                public void insert(String text) { inserts.add(text); }
                public void enqueue(String text) { queued.add(text); }
                public String attachCurrentFile() { attached.add("file"); return "Прикреплён файл"; }
            });
            var dialog = new VoiceDictationDialog(ProjectManager.getInstance().getDefaultProject(), () -> {}, () -> {}, () -> {}, () -> {});
            try {
                field(controller, "dialog", dialog); field(controller, "config", new SpeechSettings.Data().configuration());
                field(controller, "commands", new VoiceCommands("Ассистент", "Отправить")); field(controller, "target", "chat"); field(controller, "ready", true);
                field(controller, "queue", new org.agty.aiassistant.speech.SpeechRecognitionQueue()); dialog.loading(false);
                call(controller, "startLiteralDictation");
                for (String text : java.util.List.of("Команда отправить", "Ассистент", "Команда стоп", "Буквально команда очистить")) recognized(controller, true, false, 0, text);
                assertEquals("Команда отправить Ассистент Команда стоп Буквально команда очистить", dialog.text());
                assertEquals(true, field(controller, "dictating")); assertEquals(true, field(controller, "literalMode"));
                call(controller, "finishDictation"); assertEquals(false, field(controller, "literalMode"));
                accept(controller, "Команда вставить в редактор"); assertEquals(1, inserts.size()); assertEquals("", dialog.text());
                accept(controller, "Команда продолжить"); accept(controller, "Второй запрос"); accept(controller, "Команда в очередь");
                assertEquals(java.util.List.of("Второй запрос"), queued); assertEquals("", dialog.text());
                accept(controller, "Команда прикрепить текущий файл"); assertEquals(java.util.List.of("file"), attached);
                accept(controller, "Команда продолжить"); accept(controller, "Первый фрагмент."); accept(controller, "Команда новая строка");
                accept(controller, "Второй фрагмент."); accept(controller, "Команда убери последнюю фразу");
                assertEquals("Первый фрагмент.\n", dialog.text()); accept(controller, "Команда отмени удаление");
                assertTrue(dialog.text().endsWith("Второй фрагмент."));
            } finally { controller.close(); }
        });
    }
    private static void recognized(VoiceInputController controller, boolean complete, boolean barrier, long epoch, String text) {
        try {
            var request = new org.agty.aiassistant.speech.SpeechRecognitionQueue.Request(
                    barrier ? null : new org.agty.aiassistant.speech.UtteranceSegmenter.Chunk(0, new byte[640], complete), epoch, barrier);
            var method = VoiceInputController.class.getDeclaredMethod("recognized", org.agty.aiassistant.speech.SpeechRecognitionQueue.Request.class, String.class);
            method.setAccessible(true); method.invoke(controller, request, text);
        } catch (Exception e) { throw new AssertionError(e); }
    }
    private static Object field(Object target, String name) {
        try { var field = target.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(target); }
        catch (Exception e) { throw new AssertionError(e); }
    }
    private static void field(Object target, String name, Object value) {
        try { var field = target.getClass().getDeclaredField(name); field.setAccessible(true); field.set(target, value); }
        catch (Exception e) { throw new AssertionError(e); }
    }
    private static void call(Object target, String name) {
        try { var method = target.getClass().getDeclaredMethod(name); method.setAccessible(true); method.invoke(target); }
        catch (Exception e) { throw new AssertionError(e); }
    }
    private static void accept(VoiceInputController controller, String text) {
        try { var method = VoiceInputController.class.getDeclaredMethod("accept", String.class); method.setAccessible(true); method.invoke(controller, text); }
        catch (Exception e) { throw new AssertionError(e); }
    }
}
