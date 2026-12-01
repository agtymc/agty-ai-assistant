package org.agty.aiassistant.core;

import org.agty.aiassistant.chat.RequestOptions.Attachment;
import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ImageInputTest {
    @Test void imagesFollowTheirTextEvenWhenAttachmentListHasDifferentOrder() {
        var first = new Attachment("clipboardImage", "first", "[Изображение 1]");
        var second = new Attachment("clipboardImage", "second", "[Изображение 2]");
        String prompt = "Вот ошибка\n[Изображение 1]\nА здесь ожидаемый вид\n[Изображение 2]\nСравни их";
        var input = ImageInput.compose(prompt, List.of(second, first), Map.of(first, Path.of("first.png"), second, Path.of("second.png")));
        assertEquals(5, input.size());
        assertEquals("Вот ошибка\n[Изображение 1]", input.get(0).getAsJsonObject().get("text").getAsString());
        assertEquals("first.png", input.get(1).getAsJsonObject().get("path").getAsString());
        assertEquals("\nА здесь ожидаемый вид\n[Изображение 2]", input.get(2).getAsJsonObject().get("text").getAsString());
        assertEquals("second.png", input.get(3).getAsJsonObject().get("path").getAsString());
        assertEquals("\nСравни их", input.get(4).getAsJsonObject().get("text").getAsString());
    }

    @Test void previousHistoryMarkerDoesNotReceiveCurrentImage() {
        var image = new Attachment("clipboardImage", "first", "[Изображение 1]");
        var input = ImageInput.compose("History [Изображение 1]\nUSER:\nNow [Изображение 1] after", List.of(image), Map.of(image, Path.of("first.png")));
        assertTrue(input.get(0).getAsJsonObject().get("text").getAsString().endsWith("Now [Изображение 1]"));
        assertEquals(" after", input.get(2).getAsJsonObject().get("text").getAsString());
    }

    @Test void unmarkedImagesStillWorkAndMissingMarkersFailExplicitly() {
        var legacy = new Attachment("localImage", "file.png");
        var input = ImageInput.compose("text", List.of(legacy), Map.of(legacy, Path.of("file.png")));
        assertEquals(2, input.size());
        assertEquals("localImage", input.get(1).getAsJsonObject().get("type").getAsString());
        var missing = new Attachment("clipboardImage", "id", "[Изображение 9]");
        assertThrows(IllegalArgumentException.class, () -> ImageInput.compose("text", List.of(missing), Map.of(missing, Path.of("file.png"))));
    }
}
