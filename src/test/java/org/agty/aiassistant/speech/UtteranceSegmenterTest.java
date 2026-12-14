package org.agty.aiassistant.speech;

import org.junit.jupiter.api.Test;
import java.nio.*;
import static org.junit.jupiter.api.Assertions.*;

class UtteranceSegmenterTest {
    static byte[] frame(short amplitude) {
        var frame = ByteBuffer.allocate(UtteranceSegmenter.FRAME_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        while (frame.hasRemaining()) frame.putShort(amplitude); return frame.array();
    }
    @Test void silenceAndClicksDoNotBecomeRequestsButRealSpeechKeepsItsStart() {
        var segmenter = new UtteranceSegmenter(-38, 600); var silence = frame((short) 0); var voice = frame((short) 8000);
        for (int i = 0; i < 50; i++) assertNull(segmenter.feed(silence, silence.length));
        assertNull(segmenter.feed(voice, voice.length));
        for (int i = 0; i < 40; i++) assertNull(segmenter.feed(silence, silence.length));
        for (int i = 0; i < 20; i++) assertNull(segmenter.feed(voice, voice.length));
        byte[] result = null;
        for (int i = 0; i < 30; i++) { var chunk = segmenter.feed(silence, silence.length); if (chunk != null) result = chunk; }
        assertNotNull(result); assertTrue(result.length > voice.length * 20);
    }
    @Test void continuousSpeechIsSplitIntoBoundedPieces() {
        var segmenter = new UtteranceSegmenter(-38, 600); var voice = frame((short) 8000); int fragments = 0;
        for (int i = 0; i < 1500; i++) {
            var value = segmenter.feed(voice, voice.length);
            if (value != null) { fragments++; assertTrue(value.length <= 960640); }
        }
        assertEquals(1, fragments);
    }
    @Test void wakeDetectionUsesShortPauseAndBoundedChunksAndKeepsDictationTail() {
        var segmenter = new UtteranceSegmenter(-38, 700);
        var voice = frame((short) 8000); var silence = frame((short) 0);
        for (int i = 0; i < 20; i++) assertNull(segmenter.feed(voice, voice.length, true));
        for (int i = 0; i < 22; i++) assertNull(segmenter.feed(silence, silence.length, true));
        assertNotNull(segmenter.feed(silence, silence.length, true));
        segmenter = new UtteranceSegmenter(-38, 700);
        UtteranceSegmenter.Chunk wakePreview = null;
        for (int i = 0; i < 90; i++) {
            var value = segmenter.feedStreaming(voice, voice.length, true);
            if (value != null) { assertFalse(value.complete()); wakePreview = value; }
        }
        assertNotNull(wakePreview);
        // Activation must not reset audio already being captured after the wake chunk.
        for (int i = 0; i < 10; i++) assertNull(segmenter.feed(voice, voice.length, true));
        for (int i = 0; i < 10; i++) assertNull(segmenter.feed(voice, voice.length, false));
        for (int i = 0; i < 34; i++) assertNull(segmenter.feed(silence, silence.length, false));
        var tail = segmenter.feed(silence, silence.length, false);
        assertNotNull(tail); assertEquals(145 * voice.length, tail.length);
    }
    @Test void previewsContainTheWholeGrowingPhraseAndFlushKeepsItsUnrecognizedTail() {
        var segmenter = new UtteranceSegmenter(-38, 700); var voice = frame((short) 8000);
        UtteranceSegmenter.Chunk preview = null;
        for (int i = 0; i < 50; i++) preview = segmenter.feedStreaming(voice, voice.length, false);
        assertNotNull(preview); assertFalse(preview.complete()); assertEquals(50 * voice.length, preview.pcm().length);
        long id = preview.id();
        for (int i = 0; i < 50; i++) preview = segmenter.feedStreaming(voice, voice.length, false);
        assertNotNull(preview); assertEquals(id, preview.id()); assertEquals(100 * voice.length, preview.pcm().length);
        for (int i = 0; i < 15; i++) assertNull(segmenter.feedStreaming(voice, voice.length, false));
        var finalAudio = segmenter.finish();
        assertTrue(finalAudio.complete()); assertEquals(id, finalAudio.id()); assertEquals(115 * voice.length, finalAudio.pcm().length);
        assertNull(segmenter.finish());
    }
    @Test void silenceFinalizesPreviewAndResetNeverReusesOldUtteranceIdentity() {
        var segmenter = new UtteranceSegmenter(-38, 700); var voice = frame((short) 8000); var silence = frame((short) 0);
        UtteranceSegmenter.Chunk preview = null;
        for (int i = 0; i < 50; i++) preview = segmenter.feedStreaming(voice, voice.length, false);
        long old = preview.id(); UtteranceSegmenter.Chunk complete = null;
        for (int i = 0; i < 35; i++) complete = segmenter.feedStreaming(silence, silence.length, false);
        assertNotNull(complete); assertTrue(complete.complete()); assertEquals(old, complete.id());
        segmenter.reset();
        for (int i = 0; i < 50; i++) preview = segmenter.feedStreaming(voice, voice.length, false);
        assertNotNull(preview); assertTrue(preview.id() > old);
    }
    @Test void longSpeechIsNotFinalizedAtTenSecondsAndNextWindowPreservesBoundaryAudio() {
        var segmenter = new UtteranceSegmenter(-38, 700); var voice = frame((short) 8000);
        UtteranceSegmenter.Chunk boundary = null;
        for (int i = 0; i < 1500; i++) {
            var chunk = segmenter.feedStreaming(voice, voice.length, false);
            if (chunk != null && chunk.complete()) { assertEquals(1499, i); boundary = chunk; }
        }
        assertNotNull(boundary); assertTrue(boundary.continuation());
        for (int i = 0; i < 100; i++) segmenter.feedStreaming(voice, voice.length, false);
        var tail = segmenter.finish();
        assertTrue(tail.overlap()); assertFalse(tail.continuation());
        assertEquals(150 * voice.length, tail.pcm().length, "Next window includes one second of context plus two seconds of new speech");
    }
    @Test void wavHeaderMatchesPcmAndDoesNotMutateTheInput() {
        byte[] pcm = frame((short) 900); byte[] wav = PcmWav.encode(pcm);
        var data = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(36 + pcm.length, data.getInt(4)); assertEquals(16000, data.getInt(24));
        assertEquals(16, data.getShort(34)); assertEquals(pcm.length, data.getInt(40));
        assertArrayEquals(pcm, java.util.Arrays.copyOfRange(wav, 44, wav.length));
    }
}
