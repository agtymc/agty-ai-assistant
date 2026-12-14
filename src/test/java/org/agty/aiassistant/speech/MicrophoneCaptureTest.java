package org.agty.aiassistant.speech;

import org.agty.aiassistant.settings.SpeechSettings;
import org.junit.jupiter.api.Test;
import javax.sound.sampled.TargetDataLine;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class MicrophoneCaptureTest {
    @Test void flushIncludesLastFrameBeforePauseAndSignalsBarrierAfterFinalAudio() throws Exception {
        var capture = new AtomicReference<MicrophoneCapture>(); var paused = new AtomicBoolean();
        var count = new AtomicInteger(); var events = new ArrayList<String>();
        var line = line(() -> {
            if (count.incrementAndGet() == 65) {
                capture.get().flush(() -> { events.add("barrier"); capture.get().close(); }); paused.set(true);
            }
            return (short) 8000;
        });
        var mic = new MicrophoneCapture(format -> line); capture.set(mic);
        mic.run(new SpeechSettings.Data().configuration(), paused::get, (chunk, epoch) -> {
            if (chunk.complete()) { assertEquals(65 * 640, chunk.pcm().length); events.add("final"); }
        }, level -> {}, () -> false, () -> 0L, () -> {});
        assertEquals(java.util.List.of("final", "barrier"), events);
    }
    @Test void clearingCaptureCannotTagOldAudioWithTheNewEpoch() throws Exception {
        var capture = new AtomicReference<MicrophoneCapture>(); var epoch = new AtomicLong(); var count = new AtomicInteger();
        var completed = new ArrayList<UtteranceSegmenter.Chunk>();
        var line = line(() -> {
            int frame = count.incrementAndGet();
            if (frame == 60) { epoch.incrementAndGet(); capture.get().reset(); }
            if (frame == 130) capture.get().flush(() -> capture.get().close());
            return (short) (frame < 60 ? 8000 : 16000);
        });
        var mic = new MicrophoneCapture(format -> line); capture.set(mic);
        mic.run(new SpeechSettings.Data().configuration(), () -> false, (chunk, version) -> {
            if (chunk.complete() && version == 1) completed.add(chunk);
        }, level -> {}, () -> false, epoch::get, () -> {});
        assertEquals(1, completed.size());
        var pcm = java.nio.ByteBuffer.wrap(completed.getFirst().pcm()).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        while (pcm.hasRemaining()) assertEquals((short) 16000, pcm.getShort());
    }
    private static TargetDataLine line(java.util.function.Supplier<Short> sample) {
        var reads = new AtomicInteger();
        return (TargetDataLine) Proxy.newProxyInstance(MicrophoneCaptureTest.class.getClassLoader(), new Class[]{TargetDataLine.class}, (proxy, method, args) -> {
            if (method.getName().equals("read")) {
                if (reads.incrementAndGet() > 200) throw new AssertionError("Capture failed to flush or stop");
                short value = sample.get(); var buffer = (byte[]) args[0];
                for (int i = 0; i < buffer.length; i += 2) { buffer[i] = (byte) value; buffer[i + 1] = (byte) (value >> 8); }
                return buffer.length;
            }
            return null;
        });
    }
}
