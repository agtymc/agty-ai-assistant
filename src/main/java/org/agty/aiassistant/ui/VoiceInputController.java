package org.agty.aiassistant.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.Project;
import org.agty.aiassistant.core.LocalWhisperRecognizer;
import org.agty.aiassistant.core.WhisperModelService;
import org.agty.aiassistant.settings.SpeechSettings;
import org.agty.aiassistant.speech.*;
import java.util.function.*;

/** UI state belongs to EDT; only immutable WAV fragments cross the capture/model boundary. */
final class VoiceInputController implements AutoCloseable {
    private static final java.util.concurrent.atomic.AtomicReference<VoiceInputController> ACTIVE = new java.util.concurrent.atomic.AtomicReference<>();
    private final Project project;
    private final Supplier<String> session;
    private final Runnable requireAccess;
    private final Consumer<String> deliver;
    private final BiConsumer<String, String> preserve;
    private final BiConsumer<Boolean, String> state;
    private VoiceDictationDialog dialog;
    private volatile long generation;
    private volatile boolean enabled, finishing;
    private volatile double microphoneDb = -96;
    private record Inference(long token, long started, int audioBytes, boolean preview) { }
    private volatile Inference inference;
    private final javax.swing.Timer meterTimer = new javax.swing.Timer(100, event -> updateMeter());
    private volatile boolean dictating;
    private boolean closed, ready, stopAfterFlush, literalMode;
    private VoiceCommands.Control afterFlush = VoiceCommands.Control.NONE;
    interface Actions {
        void insert(String text);
        void enqueue(String text);
        String attachCurrentFile();
    }
    private Actions actions;
    void actions(Actions value) { actions = value; }
    private String target = "";
    private SpeechConfiguration config;
    private VoiceCommands commands;
    private MicrophoneCapture microphone;
    private WhisperModelService.Lease modelLease;
    private volatile long utteranceEpoch;
    private SpeechRecognitionQueue queue;
    VoiceInputController(Project project, Supplier<String> session, Runnable requireAccess, Consumer<String> deliver,
                         BiConsumer<String, String> preserve, BiConsumer<Boolean, String> state) {
        this.project = project; this.session = session; this.requireAccess = requireAccess;
        this.deliver = deliver; this.preserve = preserve; this.state = state;
    }
    synchronized void start() {
        if (enabled || closed) return;
        try { config = SpeechSettings.getInstance().getState().configuration(); requireAccess.run(); }
        catch (RuntimeException e) { state.accept(false, e.getMessage()); return; }
        if (!ACTIVE.compareAndSet(null, this)) { state.accept(false, "Голосовой ввод уже включён в другом окне проекта."); return; }
        microphoneDb = -96; inference = null; meterTimer.start();
        commands = new VoiceCommands(config.wakePhrase(), config.sendPhrase()); enabled = true; long token = ++generation;
        var capture = new MicrophoneCapture(); microphone = capture;
        var frames = new SpeechRecognitionQueue(); queue = frames;
        var settings = config;
        target = session.get(); ready = false;
        boolean warm = WhisperModelService.getInstance().isWarm(settings);
        literalMode = false;
        dialog = new VoiceDictationDialog(project, this::finishDictation, this::clear, this::submit, this::stop);
        dialog.literalAction(this::startLiteralDictation);
        if (warm) { dialog.loading(false); dialog.busy(true); dialog.status("Включаю микрофон…"); }
        dialog.show(); dialog.getWindow().setLocationRelativeTo(com.intellij.openapi.wm.WindowManager.getInstance().getFrame(project));
        state.accept(true, warm ? "Включаю микрофон…" : "Загружаю и прогреваю локальную модель Whisper… Дождитесь готовности в окне диктовки.");
        Thread.startVirtualThread(() -> {
            LocalWhisperRecognizer client = null;
            try {
                var lease = acquireModel(token, settings);
                if (lease == null) return;
                client = lease.ready().get();
                if (!enabled || generation != token) return;
                Thread.startVirtualThread(() -> {
                    try { capture.run(settings, () -> finishing, (pcm, epoch) -> {
                        if (!enabled || generation != token) return;
                        frames.offer(pcm, epoch);
                    }, level -> { if (generation == token) microphoneDb = level; }, () -> !dictating, () -> utteranceEpoch, () -> ui(token, this::microphoneReady)); } catch (Exception e) { fail(token, "Микрофон: " + e.getMessage()); }
                });
                while (enabled && generation == token) {
                    var request = frames.poll(100); if (request == null) continue;
                    if (request.epoch() != utteranceEpoch) continue;
                    if (request.barrier()) {
                        ui(token, () -> recognized(request, ""));
                        continue;
                    }
                    var running = beginInference(token, request.chunk()); if (running == null) continue;
                    try {
                        String text = client.transcribe(request.chunk().pcm(), settings.language(), settings.requestSeconds(), running.preview());
                        ui(token, () -> recognized(request, text));
                    } finally { endInference(running); }
                }
            } catch (Exception e) { fail(token, "Распознавание: " + e.getMessage() + ". Проверьте Python и модель Whisper в настройках голосового ввода."); }
            finally { capture.close(); }
        });
    }
    private synchronized Inference beginInference(long token, UtteranceSegmenter.Chunk chunk) {
        if (!enabled || generation != token) return null;
        inference = new Inference(token, System.nanoTime(), chunk.pcm().length, !chunk.complete()); return inference;
    }
    private synchronized void endInference(Inference running) { if (inference == running) inference = null; }
    private void updateMeter() {
        if (dialog == null) return;
        dialog.microphoneLevel(microphoneDb, config.thresholdDb(), finishing);
        var running = inference;
        if (running != null && running.token() == generation) {
            double audio = running.audioBytes() / (UtteranceSegmenter.RATE * 2.0);
            double elapsed = (System.nanoTime() - running.started()) / 1_000_000_000.0;
            dialog.recognition(String.format(java.util.Locale.forLanguageTag("ru"),
                    "%s: %.1f с речи · обработка %.1f с. %s",
                    running.preview() ? "Предварительно" : "Уточняю фразу", audio, elapsed, finishing ? "Запись на паузе." : "Запись продолжается."));
        } else dialog.recognition(!ready ? "" : finishing ? "Завершаю распознавание последней фразы."
                : dictating ? "Слушаю. Новые слова появятся после распознавания." : "Ожидаю команду активации.");
    }
    private synchronized WhisperModelService.Lease acquireModel(long token, SpeechConfiguration settings) {
        if (!enabled || closed || generation != token) return null;
        modelLease = WhisperModelService.getInstance().acquire(settings); return modelLease;
    }
    private void recognized(SpeechRecognitionQueue.Request request, String text) {
        if (request.epoch() != utteranceEpoch || dialog == null) return;
        if (request.barrier()) {
            if (finishing) {
                finishing = false; dialog.busy(false);
                if (stopAfterFlush) pauseDictation(); else transferRecognizedText(afterFlush);
            }
            return;
        }
        var chunk = request.chunk();
        if (chunk.complete()) {
            if (text.isBlank()) {
                if (dialog.commitPreview()) dialog.status("Не удалось уточнить фразу; предварительный текст сохранён. Продолжайте диктовку.");
                return;
            }
            dialog.discardPreview();
            // Time-window boundaries and pure dictation never execute voice commands.
            var parsed = literalMode && dictating || chunk.continuation()
                    ? new VoiceCommands.Parsed(false, false, dictating ? text : "") : commands.parse(text, dictating);
            String finalized = parsed.text();
            if (chunk.overlap()) finalized = SpeechTextOverlap.trim(dialog.text(), finalized);
            accept(new VoiceCommands.Parsed(parsed.wake(), parsed.submit(), finalized, parsed.control()));
        } else if (dictating && !finishing && !text.isBlank()) {
            var parsed = literalMode ? new VoiceCommands.Parsed(false, false, text) : commands.parse(text, true);
            String preview = parsed.text();
            if (preview.isBlank() && parsed.control() == VoiceCommands.Control.NONE && !parsed.submit()) return;
            dialog.discardPreview();
            if (chunk.overlap()) preview = SpeechTextOverlap.trim(dialog.text(), preview);
            dialog.preview(preview);
        }
    }
    private void accept(String text) {
        if (text.isBlank()) return;
        accept(literalMode && dictating ? new VoiceCommands.Parsed(false, false, text) : commands.parse(text, dictating));
    }
    private void accept(VoiceCommands.Parsed parsed) {
        if (finishing && parsed.control() != VoiceCommands.Control.NONE) return;
        if (parsed.control() == VoiceCommands.Control.CANCEL) { stop(); return; }
        if (parsed.wake() || parsed.control() == VoiceCommands.Control.RESUME) { startDictation(); return; }
        if (parsed.control() == VoiceCommands.Control.CLEAR) { clear(); return; }
        if (parsed.control() == VoiceCommands.Control.STOP) { pauseDictation(); return; }
        if (parsed.control() == VoiceCommands.Control.INSERT || parsed.control() == VoiceCommands.Control.QUEUE) { finishAudio(parsed.control()); return; }
        if (parsed.control() != VoiceCommands.Control.NONE) { editCommand(parsed.control()); return; }
        if (dictating && dialog != null && !parsed.text().isBlank()) {
            if (dialog.text().length() + parsed.text().length() > 20000) { dialog.status("Лимит диктовки — 20 000 символов. Отправьте или сократите текст."); return; }
            dialog.append(parsed.text());
        }
        if (parsed.submit()) submit();
    }
    private void editCommand(VoiceCommands.Control control) {
        if (!ready || finishing || dialog == null) return;
        try {
            requireAccess.run();
            if (!target.equals(session.get())) throw new IllegalStateException("Выбран другой чат.");
            if (control == VoiceCommands.Control.ATTACH) {
                if (actions == null) throw new IllegalStateException("Прикрепление файла недоступно.");
                dialog.status(actions.attachCurrentFile()); return;
            }
            utteranceEpoch++; queue.clear(); if (microphone != null) microphone.reset();
            if (control == VoiceCommands.Control.REMOVE_LAST) dialog.status(dialog.removeLastPhrase() ? "Последний фрагмент удалён." : "Нет продиктованного фрагмента для удаления.");
            else if (control == VoiceCommands.Control.UNDO_REMOVE) dialog.status(dialog.undoRemoval() ? "Удаление отменено." : "Нет удаления для отмены или текст уже изменён.");
            else {
                String value = VoiceCommands.insertion(control);
                if (!value.isEmpty()) { dialog.insertFormatting(value); dialog.status("Форматирование добавлено."); }
            }
        } catch (RuntimeException e) { dialog.status(e.getMessage()); }
    }
    private void microphoneReady() {
        ready = true;
        if (dialog != null) { dialog.loading(false); dialog.busy(false); dialog.recognitionModel(config.whisperModel(), config.device()); dialog.status(waitingMessage()); }
        state.accept(true, "Микрофон включён. Скажите «" + config.wakePhrase() + "!» для диктовки.");
    }
    private String waitingMessage() {
        return "Готово. Скажите «" + config.wakePhrase() + "!» для диктовки.";
    }
    private void startDictation() {
        if (!ready || finishing || dialog == null) return;
        if (!target.equals(session.get())) { dialog.status("Выбран другой чат. Текст сохранён в этом окне."); return; }
        literalMode = false; dialog.literalMode(false);
        dictating = true; dialog.dictating(true);
        dialog.status("Говорите. Действия — отдельной фразой «Команда …». Подсказки — кнопкой «Помощь».");
    }
    private void startLiteralDictation() {
        if (!ready || finishing || dialog == null) return;
        startDictation();
        if (!dictating) return;
        literalMode = true; dialog.literalMode(true);
        dialog.status("Чистая диктовка: голосовые команды отключены. Выход — кнопкой «Стоп».");
    }
    private void clear() {
        if (!ready || finishing || dialog == null) return;
        utteranceEpoch++; if (queue != null) queue.clear();
        if (microphone != null) microphone.reset();
        dialog.begin(); dialog.status(dictating ? "Очищено. Продолжайте диктовку." : waitingMessage());
    }
    private void pauseDictation() {
        if (dialog == null || !ready || finishing) return;
        utteranceEpoch++; queue.clear();
        if (microphone != null) microphone.reset();
        dialog.commitPreview(); literalMode = false; dialog.literalMode(false); dictating = false; dialog.dictating(false);
        dialog.status("Диктовка остановлена. Текст сохранён. Для продолжения скажите «" + config.wakePhrase() + "!»");
    }
    private void finishDictation() { if (dictating) finishAudio(true); }
    private void submit() { finishAudio(false); }
    private void finishAudio(boolean stopOnly) { finishAudio(stopOnly ? VoiceCommands.Control.STOP : VoiceCommands.Control.NONE); }
    private void finishAudio(VoiceCommands.Control destination) {
        boolean stopOnly = destination == VoiceCommands.Control.STOP;
        if (dialog == null || finishing || !ready) return;
        if (!target.equals(session.get())) { dialog.status("Выбран другой чат. Текст сохранён в этом окне."); return; }
        // Request the flush before setting the pause flag so capture cannot discard the pending phrase.
        long epoch = utteranceEpoch;
        stopAfterFlush = stopOnly; afterFlush = destination;
        if (microphone == null) { if (stopOnly) pauseDictation(); else transferRecognizedText(destination); return; }
        var pending = queue; long token = generation;
        microphone.flush(() -> { if (generation == token) pending.flushBarrier(epoch); });
        finishing = true; dialog.busy(true);
        dialog.status(stopOnly ? "Завершаю последнюю фразу и останавливаю диктовку…" : "Завершаю распознавание последней фразы перед отправкой…");
    }
    private void sendRecognizedText() { transferRecognizedText(VoiceCommands.Control.NONE); }
    private void transferRecognizedText(VoiceCommands.Control destination) {
        if (dialog == null || !ready) return;
        if (!target.equals(session.get())) { dialog.status("Выбран другой чат. Текст сохранён в этом окне."); return; }
        String text = dialog.text().strip();
        if (text.isEmpty()) { dialog.status("Сначала продиктуйте текст."); return; }
        try {
            requireAccess.run();
            utteranceEpoch++; queue.clear();
            if (destination == VoiceCommands.Control.INSERT || destination == VoiceCommands.Control.QUEUE) {
                if (actions == null) throw new IllegalStateException("Действие недоступно.");
                if (destination == VoiceCommands.Control.INSERT) actions.insert(text); else actions.enqueue(text);
            } else deliver.accept(text);
            literalMode = false; dictating = false; dialog.sent();
            dialog.status(destination == VoiceCommands.Control.INSERT ? "Вставлено в поле запроса без отправки." : "Передано в чат или очередь. Для новой диктовки скажите «" + config.wakePhrase() + "!»");
        } catch (RuntimeException e) { dialog.status("Не отправлено: " + e.getMessage() + ". Текст сохранён; можно повторить."); }
    }
    private void fail(long token, String error) { ui(token, () -> { stop(); state.accept(false, error); }); }
    private void ui(long token, Runnable action) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (!closed && !project.isDisposed() && generation == token) action.run();
        }, ModalityState.any());
    }
    synchronized void stop() {
        enabled = false; generation++; meterTimer.stop(); microphoneDb = -96; inference = null; ACTIVE.compareAndSet(this, null); dictating = false; finishing = false; ready = false;
        if (modelLease != null) { modelLease.close(); modelLease = null; }
        if (microphone != null) { var old = microphone; microphone = null; Thread.startVirtualThread(old::close); }
        if (queue != null) queue.clear();
        if (dialog != null) {
            var view = dialog; dialog = null;
            if (!view.draft().isBlank()) preserve.accept(target, view.draft());
            view.close(com.intellij.openapi.ui.DialogWrapper.CANCEL_EXIT_CODE);
        }
        state.accept(false, "Голосовой ввод выключен.");
    }
    @Override public void close() { stop(); closed = true; }
}
