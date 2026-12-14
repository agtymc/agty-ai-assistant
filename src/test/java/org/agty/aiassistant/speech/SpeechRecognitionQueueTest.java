package org.agty.aiassistant.speech;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SpeechRecognitionQueueTest {
    private static UtteranceSegmenter.Chunk chunk(long id, boolean complete) {
        return new UtteranceSegmenter.Chunk(id, new byte[640], complete);
    }
    @Test void keepsOnlyTheNewestPreviewAndPrioritizesFinalizedAudio() throws Exception {
        var queue = new SpeechRecognitionQueue();
        for (int i = 0; i < 100; i++) queue.offer(chunk(i, false), 2);
        assertEquals(99, queue.poll(0).chunk().id()); assertNull(queue.poll(0));
        queue.offer(chunk(1, false), 2); queue.offer(chunk(1, true), 2);
        assertTrue(queue.poll(0).chunk().complete()); assertNull(queue.poll(0));
        queue.offer(chunk(2, false), 2); queue.offer(chunk(1, true), 2);
        assertEquals(1, queue.poll(0).chunk().id()); assertEquals(2, queue.poll(0).chunk().id());
    }
    @Test void flushBarrierWaitsForFinalAudioAndClearDropsEveryPendingResult() throws Exception {
        var queue = new SpeechRecognitionQueue();
        queue.offer(chunk(1, true), 5); queue.offer(chunk(2, false), 5); queue.flushBarrier(5);
        assertFalse(queue.poll(0).barrier()); assertTrue(queue.poll(0).barrier()); assertNull(queue.poll(0));
        queue.offer(chunk(3, false), 5); queue.offer(chunk(3, true), 5); queue.flushBarrier(5); queue.clear();
        assertNull(queue.poll(0));
    }
    @Test void neverSilentlyDropsFinalizedAudioWhenRecognitionFallsBehind() {
        var queue = new SpeechRecognitionQueue();
        for (int i = 0; i < 4; i++) queue.offer(chunk(i, true), 0);
        assertThrows(IllegalStateException.class, () -> queue.offer(chunk(4, true), 0));
    }
}
