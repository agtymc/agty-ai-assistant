package org.agty.aiassistant.speech;

import java.nio.file.*;
import java.util.Set;

public record SpeechConfiguration(String pythonExecutable, String whisperModel, String device, String computeType,
                                  boolean allowDownload, String language, String wakePhrase, String sendPhrase,
                                  int thresholdDb, int silenceMs,
                                  int loadSeconds, int requestSeconds) {
    public SpeechConfiguration {
        pythonExecutable = pythonExecutable.strip(); whisperModel = whisperModel.strip();
        if (pythonExecutable.startsWith("~/") || pythonExecutable.startsWith("~\\"))
            pythonExecutable = Path.of(System.getProperty("user.home"), pythonExecutable.substring(2)).toString();
        if (pythonExecutable.isEmpty() || pythonExecutable.startsWith("\"") || pythonExecutable.endsWith(".cmd") || pythonExecutable.endsWith(".bat"))
            throw new IllegalArgumentException("Выберите исполняемый файл Python (не shell-команду).");
        if (pythonExecutable.contains("/") || pythonExecutable.contains("\\")) {
            var path = Path.of(pythonExecutable);
            if (!path.isAbsolute() || !Files.isRegularFile(path) || !Files.isExecutable(path))
                throw new IllegalArgumentException("Укажите абсолютный путь к Python из окружения с faster-whisper.");
        } else if (pythonExecutable.chars().anyMatch(Character::isWhitespace))
            throw new IllegalArgumentException("Укажите Python без аргументов командной строки.");
        if (whisperModel.isBlank() || whisperModel.length() > 4096 || whisperModel.contains("://") || whisperModel.indexOf('\n') >= 0)
            throw new IllegalArgumentException("Укажите модель Whisper (например small) или абсолютный путь к модели CTranslate2.");
        if (whisperModel.startsWith("~/") || whisperModel.startsWith("~\\"))
            whisperModel = Path.of(System.getProperty("user.home"), whisperModel.substring(2)).toString();
        if (!Set.of("cpu", "cuda", "auto").contains(device) || !Set.of("int8", "float16", "float32", "int8_float16", "auto").contains(computeType))
            throw new IllegalArgumentException("Проверьте устройство Whisper и тип вычислений.");
        if (!Set.of("ru", "en", "auto").contains(language)) throw new IllegalArgumentException("Неизвестный язык распознавания.");
        wakePhrase = wakePhrase.strip(); sendPhrase = sendPhrase.strip();
        if (wakePhrase.isEmpty() || sendPhrase.isEmpty() || wakePhrase.length() > 80 || sendPhrase.length() > 80
                || VoiceCommands.normalized(wakePhrase).isEmpty() || VoiceCommands.normalized(sendPhrase).isEmpty()
                || VoiceCommands.normalized(wakePhrase).equals(VoiceCommands.normalized(sendPhrase)))
            throw new IllegalArgumentException("Задайте разные непустые фразы активации и отправки (до 80 символов).");
        if (VoiceCommands.normalized(wakePhrase).equals("стоп") || VoiceCommands.normalized(sendPhrase).equals("стоп"))
            throw new IllegalArgumentException("Слово «Стоп» зарезервировано для остановки диктовки. Выберите другие фразы активации и отправки.");
        if (thresholdDb < -60 || thresholdDb > -15 || silenceMs < 400 || silenceMs > 2500 || loadSeconds < 5 || loadSeconds > 900
                || requestSeconds < 5 || requestSeconds > 180)
            throw new IllegalArgumentException("Проверьте порог микрофона, паузу и время ожидания.");
    }
}
