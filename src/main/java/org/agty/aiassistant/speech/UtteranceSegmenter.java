package org.agty.aiassistant.speech;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.Arrays;

/** Bounded PCM16/16kHz mono VAD, including 240ms before speech and the final silence. */
public final class UtteranceSegmenter {
    public static final int RATE = 16000, FRAME_BYTES = 640, MAX_SECONDS = 30;
    private final double threshold;
    private final int silenceBytes;
    private final ArrayDeque<byte[]> pre = new ArrayDeque<>();
    private ByteArrayOutputStream speech;
    private int silence, voiced, nextPreview = RATE * 2;
    private long utteranceId;
    private byte[] context;
    private int overlapBytes, contextSilence;
    public record Chunk(long id, byte[] pcm, boolean complete, boolean overlap, boolean continuation) {
        public Chunk(long id, byte[] pcm, boolean complete) { this(id, pcm, complete, false, false); }
        public Chunk(long id, byte[] pcm, boolean complete, boolean overlap) { this(id, pcm, complete, overlap, false); }
    }
    public UtteranceSegmenter(int thresholdDb, int silenceMs) {
        threshold = 32768 * Math.pow(10, thresholdDb / 20.0); silenceBytes = RATE * 2 * silenceMs / 1000;
    }
    public byte[] feed(byte[] buffer, int length) { return feed(buffer, length, false); }
    public byte[] feed(byte[] buffer, int length, boolean waitingForWake) {
        var chunk = feed(buffer, length, waitingForWake, false);
        return chunk == null ? null : chunk.pcm();
    }
    public Chunk feedStreaming(byte[] buffer, int length, boolean waitingForWake) {
        return feed(buffer, length, waitingForWake, true);
    }
    private Chunk feed(byte[] buffer, int length, boolean waitingForWake, boolean previews) {
        if (length <= 0 || length % 2 != 0) throw new IllegalArgumentException("Нужны целые PCM16-сэмплы.");
        byte[] frame = Arrays.copyOf(buffer, length);
        long power = 0;
        for (int i = 0; i < length; i += 2) { int value = (short) ((frame[i] & 255) | frame[i + 1] << 8); power += (long) value * value; }
        boolean voice = Math.sqrt(power / (length / 2.0)) >= threshold;
        if (speech == null) {
            pre.addLast(frame); while (pre.size() > 12) pre.removeFirst();
            if (!voice) {
                contextSilence += length; if (contextSilence >= silenceBytes) context = null;
                return null;
            }
            speech = new ByteArrayOutputStream();
            overlapBytes = context == null ? 0 : context.length;
            if (context != null) speech.writeBytes(context);
            context = null; contextSilence = 0;
            pre.forEach(speech::writeBytes); pre.clear();
            voiced = length; silence = 0;
        } else {
            speech.writeBytes(frame);
            if (voice) { voiced += length; silence = 0; } else silence += length;
        }
        int pause = waitingForWake ? Math.min(silenceBytes, RATE * 2 * 450 / 1000) : silenceBytes;
        if (silence >= pause) return finish();
        if (speech.size() >= RATE * 2 * MAX_SECONDS) {
            // Carry the last second into the next window so a boundary cannot cut a word in half.
            byte[] audio = speech.toByteArray();
            var result = new Chunk(utteranceId, audio, true, overlapBytes > 0, true);
            reset(); context = Arrays.copyOfRange(audio, audio.length - RATE * 2, audio.length);
            return result;
        }
        if (previews && speech.size() >= nextPreview && voiced >= RATE * 2 * 150 / 1000) {
            nextPreview = speech.size() + RATE * 2;
            return new Chunk(utteranceId, speech.toByteArray(), false, overlapBytes > 0);
        }
        return null;
    }
    public Chunk finish() {
        var result = speech != null && voiced >= RATE * 2 * 150 / 1000 ? new Chunk(utteranceId, speech.toByteArray(), true, overlapBytes > 0) : null;
        reset(); return result;
    }
    public void reset() {
        speech = null; silence = voiced = overlapBytes = contextSilence = 0; context = null; nextPreview = RATE * 2; pre.clear(); utteranceId++;
    }
}
