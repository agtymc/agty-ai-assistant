package org.agty.aiassistant.core;

import org.agty.aiassistant.settings.SpeechSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit opt-in; loads only an already cached/local model, without microphone or network. */
class LocalWhisperSmokeTest {
    @Test @Timeout(150)
    @EnabledIfSystemProperty(named = "real.whisper.python", matches = ".+")
    void realPythonWorkerLoadsCachedModelAndTranscribesSilentWav() throws Exception {
        var settings = new SpeechSettings.Data(); settings.pythonExecutable = System.getProperty("real.whisper.python");
        settings.whisperModel = System.getProperty("real.whisper.model", "small"); settings.allowDownload = false;
        settings.loadSeconds = 120; settings.requestSeconds = 30;
        try (var recognizer = new LocalWhisperRecognizer(settings.configuration())) {
            recognizer.load(); assertTrue(recognizer.transcribe(new byte[32000]).isBlank());
        }
    }
}
