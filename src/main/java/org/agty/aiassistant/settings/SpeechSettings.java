package org.agty.aiassistant.settings;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.*;
import org.agty.aiassistant.speech.SpeechConfiguration;
import org.jetbrains.annotations.NotNull;


@Service(Service.Level.APP)
@State(name = "AgtySpeechSettings", storages = @Storage("agty-ai-assistant-speech.xml"))
public final class SpeechSettings implements PersistentStateComponent<SpeechSettings.Data> {
    public static final class Data {
        public String pythonExecutable = System.getProperty("os.name", "").startsWith("Windows") ? "python" : "python3";
        public String whisperModel = "small", device = "cpu", computeType = "int8";
        public boolean allowDownload;
        public int loadSeconds = 180;
        public String language = "ru", wakePhrase = "Ассистент", sendPhrase = "Отправить";
        public int thresholdDb = -38, silenceMs = 700, requestSeconds = 60;
        public SpeechConfiguration configuration() {
            return new SpeechConfiguration(pythonExecutable, whisperModel, device, computeType, allowDownload, language, wakePhrase, sendPhrase,
                    thresholdDb, silenceMs, loadSeconds, requestSeconds);
        }
    }
    private Data data = new Data();
    public static SpeechSettings getInstance() { return ApplicationManager.getApplication().getService(SpeechSettings.class); }
    @Override public @NotNull Data getState() { return data; }
    @Override public void loadState(@NotNull Data state) {
        if (state.sendPhrase != null && state.sendPhrase.matches("(?iu)\\s*отравить[\\s.!?]*")) state.sendPhrase = "Отправить";
        data = state;
    }
}
