package org.agty.aiassistant.core;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import org.agty.aiassistant.speech.SpeechConfiguration;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/** Keeps one warmed model for the IDE lifetime. A lease owns use, never the microphone. */
@Service(Service.Level.APP)
public final class WhisperModelService implements Disposable {
    private record Key(String python, String model, String device, String compute, boolean download) {
        static Key of(SpeechConfiguration config) {
            return new Key(config.pythonExecutable(), config.whisperModel(), config.device(), config.computeType(), config.allowDownload());
        }
    }
    private final Function<SpeechConfiguration, LocalWhisperRecognizer> factory;
    private Entry current;
    private boolean disposed;
    private static final class Entry {
        final Key key;
        final LocalWhisperRecognizer client;
        final CompletableFuture<LocalWhisperRecognizer> ready = new CompletableFuture<>();
        int users;
        Entry(Key key, LocalWhisperRecognizer client) { this.key = key; this.client = client; }
    }
    public final class Lease implements AutoCloseable {
        private final Entry entry;
        private boolean released;
        private Lease(Entry entry) { this.entry = entry; }
        public CompletableFuture<LocalWhisperRecognizer> ready() { return entry.ready; }
        public void close() {
            synchronized (WhisperModelService.this) {
                if (!released) { released = true; entry.users--; }
            }
        }
    }
    public WhisperModelService() { this(LocalWhisperRecognizer::new); }
    WhisperModelService(Function<SpeechConfiguration, LocalWhisperRecognizer> factory) { this.factory = factory; }
    public static WhisperModelService getInstance() { return ApplicationManager.getApplication().getService(WhisperModelService.class); }
    public synchronized boolean isWarm(SpeechConfiguration config) {
        return !disposed && current != null && current.key.equals(Key.of(config)) && current.client.isReady();
    }
    public synchronized Lease acquire(SpeechConfiguration config) {
        if (disposed) throw new IllegalStateException("Whisper завершает работу.");
        var key = Key.of(config);
        boolean healthy = current != null && !current.ready.isCompletedExceptionally()
                && (!current.ready.isDone() || current.client.isReady());
        if (current == null || !current.key.equals(key) || !healthy) {
            if (current != null && current.users > 0) throw new IllegalStateException("Другая модель Whisper ещё используется. Выключите голосовой ввод перед сменой модели.");
            var previous = current;
            var entry = new Entry(key, factory.apply(config)); current = entry;
            if (previous != null) previous.client.cancel();
            Thread.startVirtualThread(() -> {
                try {
                    if (previous != null) previous.client.close();
                    entry.client.load(); entry.ready.complete(entry.client);
                } catch (Exception e) { entry.client.cancel(); entry.ready.completeExceptionally(e); }
            });
        }
        current.users++; return new Lease(current);
    }
    @Override public void dispose() {
        Entry entry;
        synchronized (this) { disposed = true; entry = current; }
        if (entry != null) entry.client.close();
    }
}
