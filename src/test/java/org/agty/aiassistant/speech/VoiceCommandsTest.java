package org.agty.aiassistant.speech;

import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class VoiceCommandsTest {
    private final VoiceCommands commands = new VoiceCommands("Ассистент", "Отправить");
    @Test void wakeRequiresTheWholeFinalUtteranceAndIsTextDuringDictation() {
        assertTrue(commands.parse("АССИСТЕНТ!", false).wake());
        for (String text : new String[]{"мой ассистент помогает", "Ассистент, исправь ошибку", "Объясни ассистента"})
            assertEquals(new VoiceCommands.Parsed(false, false, ""), commands.parse(text, false));
        assertEquals(new VoiceCommands.Parsed(false, false, "Ассистент!"), commands.parse("Ассистент!", true));
    }
    @Test void actionsRequireAnExplicitPrefixAndNeverMatchSentenceSuffixes() {
        assertTrue(commands.parse("Команда отправить!", true).submit());
        for (String text : new String[]{"Отправить", "Стоп!", "Очистить", "Отмена", "Добавь кнопку отправить", "Фраза. Команда отправить.", "Команда отправить должна быть кнопкой", "команда_отправить", "команда-отправить", "Команда / отправить"})
            assertEquals(new VoiceCommands.Parsed(false, false, text), commands.parse(text, true));
    }
    @Test void supportsAllProposedCommands() {
        var expected = Map.ofEntries(
            Map.entry("стоп", VoiceCommands.Control.STOP), Map.entry("пауза", VoiceCommands.Control.STOP), Map.entry("продолжить", VoiceCommands.Control.RESUME),
            Map.entry("очистить", VoiceCommands.Control.CLEAR), Map.entry("отмена", VoiceCommands.Control.CANCEL),
            Map.entry("убери последнюю фразу", VoiceCommands.Control.REMOVE_LAST), Map.entry("отмени удаление", VoiceCommands.Control.UNDO_REMOVE),
            Map.entry("новая строка", VoiceCommands.Control.NEW_LINE), Map.entry("новый абзац", VoiceCommands.Control.NEW_PARAGRAPH),
            Map.entry("запятая", VoiceCommands.Control.COMMA), Map.entry("точка", VoiceCommands.Control.PERIOD), Map.entry("двоеточие", VoiceCommands.Control.COLON),
            Map.entry("вставить в редактор", VoiceCommands.Control.INSERT), Map.entry("в очередь", VoiceCommands.Control.QUEUE), Map.entry("прикрепить текущий файл", VoiceCommands.Control.ATTACH));
        expected.forEach((text, control) -> {
            for (boolean active : new boolean[]{true, false}) assertEquals(control, commands.parse("Команда " + text, active).control());
        });
    }
    @Test void literalEscapeAndCustomSendPreserveIntent() {
        assertEquals("Команда отправить!", commands.parse("Буквально Команда отправить!", true).text());
        var custom = new VoiceCommands("Слушай меня", "Готово");
        assertTrue(custom.parse("Слушай меня", false).wake()); assertTrue(custom.parse("Команда готово", true).submit());
        assertFalse(custom.parse("Команда отправить", true).submit());
        assertEquals("Команда отправить", custom.parse("Команда отправить", true).text());
    }
    @Test void formattingValuesAreExact() {
        assertEquals("\n", VoiceCommands.insertion(VoiceCommands.Control.NEW_LINE));
        assertEquals("\n\n", VoiceCommands.insertion(VoiceCommands.Control.NEW_PARAGRAPH));
        assertEquals(",", VoiceCommands.insertion(VoiceCommands.Control.COMMA));
    }
}
