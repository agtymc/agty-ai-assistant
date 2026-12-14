package org.agty.aiassistant.speech;

import javax.sound.sampled.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MicrophoneCapture implements AutoCloseable {
    @FunctionalInterface interface LineFactory { TargetDataLine create(AudioFormat format) throws Exception; }
    private final LineFactory factory;
    public MicrophoneCapture() { this(AudioSystem::getTargetDataLine); }
    MicrophoneCapture(LineFactory factory) { this.factory = factory; }
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean resetRequested = new AtomicBoolean();
    private volatile TargetDataLine line;
    private final java.util.concurrent.atomic.AtomicReference<Runnable> flushRequested = new java.util.concurrent.atomic.AtomicReference<>();
    public void run(SpeechConfiguration config, java.util.function.BooleanSupplier paused, java.util.function.BiConsumer<UtteranceSegmenter.Chunk, Long> utterance, java.util.function.DoubleConsumer level, java.util.function.BooleanSupplier waitingForWake, java.util.function.LongSupplier epoch, Runnable ready) throws Exception {
        var format = new AudioFormat(UtteranceSegmenter.RATE, 16, 1, true, false);
        var capture = factory.create(format);
        try {
            line = capture;
            if (closed.get()) return;
            capture.open(format, UtteranceSegmenter.FRAME_BYTES * 50);
            if (closed.get()) return;
            capture.start();
            ready.run();
            var segmenter = new UtteranceSegmenter(config.thresholdDb(), config.silenceMs());
            boolean wasPaused = false;
            long segmentEpoch = epoch.getAsLong();
            byte[] frame = new byte[UtteranceSegmenter.FRAME_BYTES];
            while (!closed.get()) {
                long audioEpoch = epoch.getAsLong();
                int size = capture.read(frame, 0, frame.length);
                if (size <= 0) break;
                if (resetRequested.getAndSet(false) || segmentEpoch != audioEpoch) {
                    segmentEpoch = audioEpoch;
                    capture.flush(); segmenter.reset(); continue;
                }
                var flush = flushRequested.getAndSet(null);
                if (flush != null) {
                    // Include the last frame read before pausing and finalize all audio before the barrier.
                    var last = segmenter.feedStreaming(frame, size, waitingForWake.getAsBoolean());
                    if (last != null && last.complete()) utterance.accept(last, audioEpoch);
                    last = segmenter.finish(); if (last != null) utterance.accept(last, audioEpoch);
                    flush.run(); wasPaused = true; continue;
                }
                if (paused.getAsBoolean()) {
                    level.accept(-96); if (!wasPaused) segmenter.reset(); wasPaused = true; continue;
                }
                level.accept(PcmLevel.decibels(frame, size));
                if (wasPaused) { capture.flush(); wasPaused = false; continue; }
                var value = segmenter.feedStreaming(frame, size, waitingForWake.getAsBoolean());
                if (value != null && !closed.get()) utterance.accept(value, audioEpoch);
            }
        } finally { level.accept(-96); capture.close(); line = null; }
    }
    public void flush(Runnable completed) {
        if (!flushRequested.compareAndSet(null, completed)) throw new IllegalStateException("Завершение диктовки уже запрошено.");
    }
    public void reset() { resetRequested.set(true); }
    @Override public void close() {
        closed.set(true); var capture = line;
        if (capture != null) capture.close();
    }
}
