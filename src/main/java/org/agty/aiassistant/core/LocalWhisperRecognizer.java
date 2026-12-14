package org.agty.aiassistant.core;

import com.google.gson.*;
import org.agty.aiassistant.speech.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Owns a Python worker with a loaded model. No HTTP, ports, daemon or external speech service. */
public final class LocalWhisperRecognizer implements AutoCloseable {
    private static final AtomicReference<LocalWhisperRecognizer> ACTIVE = new AtomicReference<>();
    private final SpeechConfiguration config;
    private final List<String> testCommand;
    private final Object resources = new Object();
    private final AtomicBoolean cleanupStarted = new AtomicBoolean();
    private final CompletableFuture<Void> stopped = new CompletableFuture<>();
    private final ConcurrentMap<Integer, CompletableFuture<JsonObject>> pending = new ConcurrentHashMap<>();
    private final AtomicInteger sequence = new AtomicInteger();
    private volatile boolean cancelled, ready;
    private Process process;
    private OwnedProcessTermination termination;
    private BufferedWriter writer;
    private Path directory;
    public LocalWhisperRecognizer(SpeechConfiguration config) { this(config, null); }
    LocalWhisperRecognizer(SpeechConfiguration config, List<String> testCommand) {
        this.config = config; this.testCommand = testCommand == null ? null : List.copyOf(testCommand);
    }
    public void load() throws Exception {
        try {
            synchronized (resources) {
                if (cancelled) throw new CancellationException();
                if (process != null) throw new IllegalStateException("Whisper уже запущен.");
                if (!ACTIVE.compareAndSet(null, this)) throw new IOException("Whisper уже используется. Выключите голосовой ввод перед проверкой другой модели.");
                directory = Files.createTempDirectory("agty-whisper-");
                Path script = directory.resolve("whisper_worker.py");
                try (var source = LocalWhisperRecognizer.class.getResourceAsStream("/speech/whisper_worker.py")) {
                    if (source == null) throw new IOException("В плагине отсутствует модуль Whisper.");
                    Files.copy(source, script);
                }
                var command = testCommand == null ? List.of(config.pythonExecutable(), "-u", "-B", script.toString()) : testCommand;
                var builder = new ProcessBuilder(command).directory(directory.toFile());
                builder.environment().put("PYTHONIOENCODING", "utf-8"); builder.environment().put("PYTHONUTF8", "1");
                builder.environment().put("PYTHONDONTWRITEBYTECODE", "1");
                if (!config.allowDownload()) builder.environment().put("HF_HUB_OFFLINE", "1");
                process = builder.start(); termination = new OwnedProcessTermination(process, "Whisper");
                writer = process.outputWriter(StandardCharsets.UTF_8);
                var owned = process;
                Thread.startVirtualThread(() -> read(owned));
                Thread.startVirtualThread(() -> {
                    try (var error = owned.errorReader(StandardCharsets.UTF_8)) { char[] bytes = new char[4096]; while (error.read(bytes) >= 0) { } }
                    catch (IOException ignored) { }
                });
            }
            var settings = new JsonObject(); settings.addProperty("model", config.whisperModel());
            settings.addProperty("device", config.device()); settings.addProperty("computeType", config.computeType());
            settings.addProperty("allowDownload", config.allowDownload());
            var request = new JsonObject(); request.addProperty("method", "load"); request.add("settings", settings);
            var result = call(request, config.loadSeconds());
            if (!"ready".equals(string(result, "status")) || !"faster-whisper".equals(string(result, "engine"))
                    || !config.whisperModel().equals(string(result, "model"))) throw new IOException("Whisper не подтвердил загрузку выбранной модели.");
            ready = true;
        } catch (Exception e) { cancel(); throw e; }
    }
    public boolean isReady() { return ready && !cancelled && process != null && process.isAlive(); }
    public String transcribe(byte[] pcm) throws Exception { return transcribe(pcm, config.language(), config.requestSeconds()); }
    public String transcribe(byte[] pcm, String language, int timeoutSeconds) throws Exception { return transcribe(pcm, language, timeoutSeconds, false); }
    public String transcribe(byte[] pcm, String language, int timeoutSeconds, boolean preview) throws Exception {
        if (cancelled) throw new CancellationException();
        if (!ready) throw new IllegalStateException("Сначала загрузите модель Whisper.");
        if (pcm.length == 0 || pcm.length % 2 != 0 || pcm.length > UtteranceSegmenter.RATE * 2 * 31)
            throw new IllegalArgumentException("Некорректная длина записи PCM16.");
        var request = new JsonObject(); request.addProperty("method", "transcribe"); request.addProperty("language", language);
        request.addProperty("preview", preview);
        request.addProperty("audio", Base64.getEncoder().encodeToString(PcmWav.encode(pcm)));
        var response = call(request, timeoutSeconds);
        if (!response.has("text") || !response.get("text").isJsonPrimitive() || !response.getAsJsonPrimitive("text").isString())
            throw new IOException("Whisper не вернул распознанный текст.");
        String text = response.get("text").getAsString().strip();
        if (text.length() > 20000) throw new IOException("Слишком большой ответ Whisper.");
        return text;
    }
    private synchronized JsonObject call(JsonObject request, int seconds) throws Exception {
        if (cancelled) throw new CancellationException();
        int id = sequence.incrementAndGet(); request.addProperty("id", id);
        var future = new CompletableFuture<JsonObject>(); pending.put(id, future);
        try {
            if (cancelled) throw new CancellationException();
            writer.write(request.toString()); writer.newLine(); writer.flush();
            var result = future.get(seconds, TimeUnit.SECONDS);
            if (result.has("error")) throw new IOException(errorMessage(string(result.getAsJsonObject("error"), "code")));
            return result;
        } catch (ExecutionException e) { throw new IOException("Whisper остановлен. Проверьте выбранный Python, faster-whisper и модель.", e.getCause()); }
        catch (TimeoutException e) { cancel(); throw new IOException("Истекло время ожидания локальной модели Whisper.", e); }
        finally { pending.remove(id); }
    }
    private static String string(JsonObject value, String name) { return value.has(name) && value.get(name).isJsonPrimitive() ? value.get(name).getAsString() : ""; }
    private static String errorMessage(String code) {
        return switch (code) {
            case "DEPENDENCY_MISSING" -> "Не удалось импортировать faster-whisper в выбранном Python. Проверьте виртуальное окружение и его зависимости.";
            case "WARMUP_FAILED" -> "Не удалось прогреть распознавание Whisper. Проверьте устройство, тип вычислений и библиотеки CUDA в выбранном Python.";
            case "MODEL_LOAD_FAILED" -> "Не удалось загрузить Whisper. Проверьте имя/путь модели, её наличие в кэше и поддержку выбранного CPU/CUDA. Для загрузки новой модели разрешите скачивание в настройках.";
            default -> "Ошибка локального распознавания Whisper. Проверьте модель, язык и устройство CPU/CUDA.";
        };
    }
    private void read(Process owned) {
        try (var reader = owned.inputReader(StandardCharsets.UTF_8)) {
            while (true) {
                var line = new StringBuilder(); int character;
                while ((character = reader.read()) >= 0 && character != '\n') {
                    if (line.length() >= 65536) throw new IOException("Слишком большой ответ процесса Whisper.");
                    line.append((char) character);
                }
                if (character < 0) throw new EOFException("Процесс Python завершён.");
                var response = JsonParser.parseString(line.toString()).getAsJsonObject();
                int id = response.get("id").getAsInt();
                var waiting = pending.get(id);
                if (waiting == null || !waiting.complete(response)) throw new IOException("Неверный ID ответа Whisper.");
            }
        } catch (Exception e) { failPending(e); cancel(); }
    }
    private void failPending(Throwable failure) { pending.values().forEach(future -> future.completeExceptionally(failure)); }
    public void cancel() {
        cancelled = true; ready = false; failPending(new CancellationException());
        if (cleanupStarted.compareAndSet(false, true)) Thread.startVirtualThread(() -> {
            try {
                synchronized (resources) {
                    if (termination != null) termination.stop();
                    if (directory != null) { Files.deleteIfExists(directory.resolve("whisper_worker.py")); Files.deleteIfExists(directory); }
                    ACTIVE.compareAndSet(this, null);
                }
                stopped.complete(null);
            } catch (Exception e) { stopped.completeExceptionally(e); }
        });
    }
    @Override public void close() {
        cancel();
        try { stopped.get(8, TimeUnit.SECONDS); }
        catch (Exception e) { throw new IllegalStateException("Не удалось завершить принадлежащий плагину процесс Whisper.", e); }
    }
}
