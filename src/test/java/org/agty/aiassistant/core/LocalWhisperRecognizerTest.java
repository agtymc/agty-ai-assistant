package org.agty.aiassistant.core;

import org.agty.aiassistant.settings.SpeechSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(20)
class LocalWhisperRecognizerTest {
    private LocalWhisperRecognizer recognizer(String mode) {
        var settings = new SpeechSettings.Data(); settings.requestSeconds = 5;
        return new LocalWhisperRecognizer(settings.configuration(), List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("fixture.classes"), WhisperRpcFixture.class.getName(), mode));
    }
    @Test void loadsOnceAndTranscribesMultipleWavFragments() throws Exception {
        try (var recognizer = recognizer("ok")) {
            recognizer.load();
            for (int i = 0; i < 3; i++) assertEquals("Ассистент, исправь текст.", recognizer.transcribe(new byte[640]));
        }
    }
    @Test void requestsFastModeForInterimAudioWithoutChangingFinalMode() throws Exception {
        try (var recognizer = recognizer("preview")) {
            recognizer.load();
            assertEquals("Ассистент, исправь текст.", recognizer.transcribe(new byte[640], "ru", 5, true));
        }
    }
    @Test void wrongReplyAndUnboundedOutputCannotBecomeDictation() throws Exception {
        for (String mode : List.of("wrong-id", "oversized")) {
            try (var recognizer = recognizer(mode)) {
                recognizer.load(); assertThrows(java.io.IOException.class, () -> recognizer.transcribe(new byte[640]));
            }
        }
    }
    @Test void dependencyFailureIsActionableAndReleasesModelOwnership() throws Exception {
        try (var recognizer = recognizer("missing")) {
            var failure = assertThrows(java.io.IOException.class, recognizer::load); assertTrue(failure.getMessage().contains("faster-whisper"));
        }
        try (var recognizer = recognizer("ok")) { recognizer.load(); }
    }
    @Test void settingsCheckCannotStartASecondModelOrStopTheFirst() throws Exception {
        try (var first = recognizer("ok")) {
            first.load();
            try (var second = recognizer("ok")) { assertThrows(java.io.IOException.class, second::load); }
            assertEquals("Ассистент, исправь текст.", first.transcribe(new byte[640]));
        }
    }
    @Test void timeoutStopsOwnedWorkerAndAllowsRestart() throws Exception {
        try (var recognizer = recognizer("hang")) {
            recognizer.load(); assertThrows(java.io.IOException.class, () -> recognizer.transcribe(new byte[640]));
        }
        try (var recognizer = recognizer("ok")) { recognizer.load(); }
    }
    @Test void explicitCancellationInterruptsPendingInference() throws Exception {
        try (var recognizer = recognizer("hang")) {
            recognizer.load();
            var task = new CompletableFuture<String>();
            Thread.startVirtualThread(() -> { try { task.complete(recognizer.transcribe(new byte[640])); } catch (Exception e) { task.completeExceptionally(e); } });
            recognizer.cancel();
            assertThrows(CancellationException.class, () -> task.get(2, TimeUnit.SECONDS));
        }
    }
}
