package org.agty.aiassistant.ui;

import java.util.concurrent.*;
import java.util.function.Consumer;

/** A cancelled native read may finish late: only the latest selection may update the preview. */
final class SessionPreviewLoader<T> implements AutoCloseable {
    private final ExecutorService executor;
    private final Consumer<Runnable> dispatch;
    private Future<?> loading;
    private long generation;
    private boolean closed;
    SessionPreviewLoader(ExecutorService executor, Consumer<Runnable> dispatch) { this.executor = executor; this.dispatch = dispatch; }
    synchronized void load(Callable<T> read, Consumer<T> success, Consumer<Exception> failure) {
        if (closed) return;
        invalidate();
        long request = generation;
        loading = executor.submit(() -> {
            try {
                T result = read.call();
                dispatch.accept(() -> { if (current(request)) success.accept(result); });
            } catch (Exception e) {
                dispatch.accept(() -> { if (current(request)) failure.accept(e); });
            }
        });
    }
    synchronized void invalidate() {
        generation++;
        if (loading != null) loading.cancel(true);
    }
    private synchronized boolean current(long request) { return !closed && generation == request; }
    @Override public synchronized void close() {
        closed = true; invalidate();
    }
}
