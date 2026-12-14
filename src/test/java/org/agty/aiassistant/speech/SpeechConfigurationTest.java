package org.agty.aiassistant.speech;

import org.agty.aiassistant.settings.SpeechSettings;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SpeechConfigurationTest {
    @Test void defaultsToLocalCachedModelWithoutDownloading() {
        var configuration = new SpeechSettings.Data().configuration();
        assertEquals("small", configuration.whisperModel()); assertEquals("cpu", configuration.device());
        assertEquals("int8", configuration.computeType()); assertFalse(configuration.allowDownload());
    }
    @Test void rejectsShellCommandsRelativeExecutablesAndModelUrls() {
        for (String python : new String[]{"", "python3 -m whisper", "./venv/bin/python", "python.bat"}) {
            var settings = new SpeechSettings.Data(); settings.pythonExecutable = python;
            assertThrows(IllegalArgumentException.class, settings::configuration);
        }
        var settings = new SpeechSettings.Data(); settings.whisperModel = "https://example.com/model";
        assertThrows(IllegalArgumentException.class, settings::configuration);
    }
    @Test void stopCannotBeUsedAsActivationOrSendPhrase() {
        var settings = new SpeechSettings.Data(); settings.wakePhrase = "Стоп!";
        assertThrows(IllegalArgumentException.class, settings::configuration);
        settings.wakePhrase = "Ассистент"; settings.sendPhrase = "Стоп";
        assertThrows(IllegalArgumentException.class, settings::configuration);
    }
    @Test void supportsGpuRecognitionWithoutASecondaryModel() {
        var settings = new SpeechSettings.Data(); settings.whisperModel = "large-v3-turbo";
        settings.device = "cuda"; settings.computeType = "float16";
        var configuration = settings.configuration();
        assertEquals("large-v3-turbo", configuration.whisperModel()); assertEquals("cuda", configuration.device());
        assertFalse(configuration.allowDownload());
    }
}
