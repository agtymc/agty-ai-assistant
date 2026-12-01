package org.agty.aiassistant.core;

import com.google.gson.*;
import org.agty.aiassistant.chat.UserMessageEnvelope;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class NativeUserMessageTest {
    private static final String PREFIX = "You are assisting inside Android Studio. Answer in the user's language. "
            + "Current access mode is unrestricted. The following is conversation context, followed by the current user request.\n\n";

    private static org.agty.aiassistant.chat.ChatSessions.Session decode(JsonArray content, String assistant) {
        var user = new JsonObject(); user.addProperty("type", "userMessage"); user.addProperty("id", "user"); user.add("content", content);
        var items = new JsonArray(); items.add(user);
        if (assistant != null) {
            var reply = new JsonObject(); reply.addProperty("type", "agentMessage"); reply.addProperty("id", "reply");
            reply.addProperty("text", assistant); items.add(reply);
        }
        var turn = new JsonObject(); turn.addProperty("id", "turn"); turn.add("items", items);
        var turns = new JsonArray(); turns.add(turn);
        var thread = new JsonObject(); thread.add("turns", turns);
        return CodexSessionClient.decode(thread);
    }
    private static JsonArray text(String value) {
        var part = new JsonObject(); part.addProperty("type", "text"); part.addProperty("text", value);
        var content = new JsonArray(); content.add(part); return content;
    }

    @Test void legacyIdeWrapperWithSvgContextIsNotTheUsersMessage() {
        String question = "Услуги. Добавь Аналитику\nUSER:\nЭто тоже часть моего сообщения";
        String context = "PROJECT CONTEXT SELECTED IN IDE:\n\nSOURCE: design.svg#L1-L4\n```text\n"
                + "<svg>\nUSER:\n<text>Use this context only if it is relevant to the user's request.</text>\n</svg>\n```\n"
                + "\nUse this context only if it is relevant to the user's request.\n\n";
        for (String prompt : List.of(PREFIX + "\nUSER:\n" + question, PREFIX + context + "\nUSER:\n" + question)) {
            assertEquals(question, decode(text(prompt), null).messages.getFirst().markdown);
            assertEquals(question, decode(text(CodexUserInput.prompt(prompt)), null).messages.getFirst().markdown);
        }
    }

    @Test void exactEnvelopePreservesWhitespaceEmojiAndUserSuppliedWrapperExamples() {
        for (String question : List.of("  Привет 🌍\r\nUSER:\n```text\nUSER:\n```\n  ",
                PREFIX + "\nUSER:\nЭто процитированный пример обёртки", "[AGTY_USER_MESSAGE_V1 prefix=0 length=1]\nx")) {
            String prefix = PREFIX + "USER:\nold history\nASSISTANT:\nprevious reply\nUSER:\n";
            String prompt = CodexUserInput.prompt(UserMessageEnvelope.wrap(prefix, question));
            var session = decode(text(prompt), prompt);
            assertEquals(question, session.messages.getFirst().markdown);
            assertEquals(prompt, session.messages.getLast().markdown, "Assistant text must never be unwrapped");
        }
    }

    @Test void imageSplitsDoNotChangeTextLengthsOrRemoveMarkers() {
        String question = "Сначала\n[Изображение 1]\nUSER:\nЗатем\n[Изображение 2]\nКонец";
        var first = new org.agty.aiassistant.chat.RequestOptions.Attachment("clipboardImage", "first", "[Изображение 1]");
        var second = new org.agty.aiassistant.chat.RequestOptions.Attachment("clipboardImage", "second", "[Изображение 2]");
        var input = ImageInput.compose(CodexUserInput.prompt(UserMessageEnvelope.wrap(PREFIX + "\nUSER:\n", question)),
                List.of(first, second), Map.of(first, Path.of("first.png"), second, Path.of("second.png")));
        assertEquals(5, input.size());
        assertEquals(question, decode(input, null).messages.getFirst().markdown);
    }

    @Test void ordinaryMessagesAndDamagedFramingAreKeptInsteadOfGuessingAtUserMarkers() {
        for (String original : List.of("USER:\nЭто обычный текст", "Пример\nUSER:\nНе обрезать", "[AGTY_USER_MESSAGE_V1 prefix=9 length=999]\nUSER:\nkeep"))
            assertEquals(original + "\n", decode(text(original), null).messages.getFirst().markdown);
    }

    @Test void sessionPreviewDoesNotExposeTransportHeadersOrTruncatedIdeInstructions() {
        for (String preview : List.of("You are assisting inside Android Studio. Answer in the user's language.",
                "IDE interaction capabilities: structured question dialogs are supported",
                UserMessageEnvelope.wrap(PREFIX, "Question").substring(0, 50))) {
            var thread = new JsonObject(); thread.addProperty("preview", preview);
            assertEquals("Codex", CodexSessionClient.summary(thread).title);
            thread.addProperty("name", "Мой чат");
            assertEquals("Мой чат", CodexSessionClient.summary(thread).title);
        }
    }
}
