package org.agty.aiassistant.speech;

import java.util.ArrayDeque;

/** Final audio is never replaced by previews; only the newest pending preview is retained. */
public final class SpeechRecognitionQueue {
    public record Request(UtteranceSegmenter.Chunk chunk, long epoch, boolean barrier) { }
    private final ArrayDeque<Request> completed = new ArrayDeque<>();
    private Request preview;
    public synchronized void offer(UtteranceSegmenter.Chunk chunk, long epoch) {
        var request = new Request(chunk, epoch, false);
        if (chunk.complete()) {
            if (completed.size() >= 4) throw new IllegalStateException("Распознавание не успевает за речью. Уменьшите модель Whisper или говорите с паузами.");
            completed.addLast(request);
            if (preview != null && preview.chunk().id() <= chunk.id()) preview = null;
        } else preview = request;
        notifyAll();
    }
    public synchronized void flushBarrier(long epoch) {
        preview = null; completed.addLast(new Request(null, epoch, true)); notifyAll();
    }
    public synchronized Request poll(long timeoutMillis) throws InterruptedException {
        if (completed.isEmpty() && preview == null && timeoutMillis > 0) wait(timeoutMillis);
        if (!completed.isEmpty()) return completed.removeFirst();
        var latest = preview; preview = null; return latest;
    }
    public synchronized void clear() { completed.clear(); preview = null; }
}
