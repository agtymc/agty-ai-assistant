package org.agty.aiassistant.core;

import org.agty.aiassistant.settings.SpeechSettings;
import org.agty.aiassistant.speech.SpeechConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class WhisperModelServiceTest {
    private static LocalWhisperRecognizer recognizer(SpeechConfiguration config, String mode) {
        return new LocalWhisperRecognizer(config, List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("fixture.classes"), WhisperRpcFixture.class.getName(), mode));
    }
    @Test void toggleAndClosingDuringWarmupReuseTheSameModelAndLanguageIsPerRequest() throws Exception {
        var creations = new AtomicInteger(); var data = new SpeechSettings.Data(); data.language = "en";
        var service = new WhisperModelService(config -> { creations.incrementAndGet(); return recognizer(config, "slow-load"); });
        LocalWhisperRecognizer model;
        try {
            var initial = service.acquire(data.configuration()); var pending = initial.ready(); assertFalse(pending.isDone()); initial.close();
            data.language = "ru"; data.requestSeconds = 5;
            try (var next = service.acquire(data.configuration())) {
                assertSame(pending, next.ready()); model = next.ready().get(10, TimeUnit.SECONDS);
                assertEquals("Ассистент, исправь текст.", model.transcribe(new byte[640], "ru", 5));
            }
            assertTrue(model.isReady(), "Switching microphone off keeps the model warm");
            assertTrue(service.isWarm(data.configuration()));
            try (var third = service.acquire(data.configuration())) { assertSame(model, third.ready().get()); }
            assertEquals(1, creations.get());
        } finally { service.dispose(); }
    }
    @Test void changingModelSettingsRequiresClosingLeaseAndReleasesPreviousWorker() throws Exception {
        var creations = new AtomicInteger();
        var service = new WhisperModelService(config -> { creations.incrementAndGet(); return recognizer(config, "ok"); });
        try {
            var data = new SpeechSettings.Data();
            var first = service.acquire(data.configuration()); var old = first.ready().get(10, TimeUnit.SECONDS);
            data.computeType = "float32";
            assertThrows(IllegalStateException.class, () -> service.acquire(data.configuration())); first.close();
            try (var next = service.acquire(data.configuration())) {
                assertNotSame(old, next.ready().get(10, TimeUnit.SECONDS)); assertFalse(old.isReady());
            }
            assertEquals(2, creations.get());
        } finally { service.dispose(); }
        assertThrows(IllegalStateException.class, () -> service.acquire(new SpeechSettings.Data().configuration()));
    }
    @Test void failedWarmupCanBeRetriedAfterTheLeaseIsReleased() throws Exception {
        var creations = new AtomicInteger();
        var service = new WhisperModelService(config -> recognizer(config, creations.getAndIncrement() == 0 ? "missing" : "ok"));
        try {
            try (var first = service.acquire(new SpeechSettings.Data().configuration())) {
                assertThrows(java.util.concurrent.ExecutionException.class, () -> first.ready().get(10, TimeUnit.SECONDS));
            }
            try (var retry = service.acquire(new SpeechSettings.Data().configuration())) { assertTrue(retry.ready().get(10, TimeUnit.SECONDS).isReady()); }
            assertEquals(2, creations.get());
        } finally { service.dispose(); }
    }
}
