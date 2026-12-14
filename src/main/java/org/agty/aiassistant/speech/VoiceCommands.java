package org.agty.aiassistant.speech;

import java.util.Locale;
import java.util.regex.Pattern;

/** Only a complete, explicitly prefixed utterance can be an action. */
public final class VoiceCommands {
    public enum Control { NONE, STOP, RESUME, CLEAR, CANCEL, REMOVE_LAST, UNDO_REMOVE, NEW_LINE, NEW_PARAGRAPH, COMMA, PERIOD, COLON, INSERT, QUEUE, ATTACH }
    public record Parsed(boolean wake, boolean submit, String text, Control control) {
        public Parsed(boolean wake, boolean submit, String text) { this(wake, submit, text, Control.NONE); }
    }
    private static final Pattern LITERAL = Pattern.compile("(?isu)^буквально[\\s,:—-]+(.+)$");
    private static final Pattern COMMAND = Pattern.compile("(?isu)^команда(?:\\s+[,—:-]?\\s*|[:,]\\s*)(.+)$");
    private final String send, wakePhrase;
    private static String commandPhrase(String value) { return value.toLowerCase(Locale.ROOT).replace('ё', 'е').strip().replaceFirst("[.!?,;]+$", "").strip().replaceAll("\\s+", " "); }
    public VoiceCommands(String wakePhrase, String sendPhrase) { this.wakePhrase = normalized(wakePhrase); send = commandPhrase(sendPhrase); }
    static String normalized(String text) { return text.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[^\\p{L}\\p{N}]+", " ").strip(); }
    public Parsed parseActivated(String utterance) { return parse(utterance, true); }
    public Parsed parse(String utterance, boolean dictating) {
        String text = utterance.strip(), value = normalized(text);
        if (!dictating && value.equals(wakePhrase)) return new Parsed(true, false, "");
        var literal = LITERAL.matcher(text);
        if (dictating && literal.matches()) return new Parsed(false, false, literal.group(1).strip());
        var prefixed = COMMAND.matcher(text);
        if (prefixed.matches()) {
            String command = commandPhrase(prefixed.group(1));
            if (command.equals(send)) return new Parsed(false, true, "");
            Control control = switch (command) {
                case "стоп", "пауза" -> Control.STOP;
                case "продолжить" -> Control.RESUME;
                case "очистить" -> Control.CLEAR;
                case "отмена" -> Control.CANCEL;
                case "убери последнюю фразу" -> Control.REMOVE_LAST;
                case "отмени удаление" -> Control.UNDO_REMOVE;
                case "новая строка" -> Control.NEW_LINE;
                case "новый абзац" -> Control.NEW_PARAGRAPH;
                case "запятая" -> Control.COMMA;
                case "точка" -> Control.PERIOD;
                case "двоеточие" -> Control.COLON;
                case "вставить в редактор" -> Control.INSERT;
                case "в очередь" -> Control.QUEUE;
                case "прикрепить текущий файл" -> Control.ATTACH;
                default -> Control.NONE;
            };
            if (control != Control.NONE) return new Parsed(false, false, "", control);
        }
        return new Parsed(false, false, dictating ? text : "");
    }
    public static String insertion(Control control) {
        return switch (control) {
            case NEW_LINE -> "\n";
            case NEW_PARAGRAPH -> "\n\n";
            case COMMA -> ",";
            case PERIOD -> ".";
            case COLON -> ":";
            default -> "";
        };
    }
}
