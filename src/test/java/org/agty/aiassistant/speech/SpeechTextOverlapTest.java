package org.agty.aiassistant.speech;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SpeechTextOverlapTest {
    @Test void removesRepeatedBoundaryWordsIgnoringCaseAndPunctuation() {
        assertEquals("и запусти тесты.", SpeechTextOverlap.trim("Добавь проверку входных данных.", "входных данных, и запусти тесты."));
        assertEquals("", SpeechTextOverlap.trim("Всё готово.", "все готово!"));
        assertEquals("Другой текст", SpeechTextOverlap.trim("Первая фраза.", "Другой текст"));
    }
}
