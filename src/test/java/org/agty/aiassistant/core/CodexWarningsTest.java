package org.agty.aiassistant.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.agty.aiassistant.chat.ChatEvent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CodexWarningsTest {
    @Test void ignoredProfileSettingsAreReadableAndDoNotEndTheTurn() {
        var stream = new CodexStream();
        String message = "Codex is ignoring 2 unrecognized configuration settings.\n"
                + " user (config.toml): profiles.ollama-launch.forced_login_method is ignored.\n"
                + " user (config.toml): profiles.ollama-launch.openai_base_url is ignored.";
        var params = new JsonObject(); params.addProperty("threadId", "thread"); params.addProperty("message", message);
        var warning = stream.parse(event("warning", params));
        assertEquals(ChatEvent.Kind.ACTIVITY, warning.kind());
        assertEquals("Предупреждение Codex", warning.title());
        assertTrue(warning.text().startsWith(message));
        assertTrue(warning.text().contains("не ошибка выполнения"));
        assertFalse(warning.text().contains("\"threadId\""));
        assertFalse(warning.text().contains("\\n"));

        var answer = stream.parse(event("item/agentMessage/delta", object("{\"itemId\":\"answer\",\"delta\":\"Ответ\"}")));
        assertEquals(ChatEvent.Kind.MESSAGE, answer.kind());
        assertEquals("Ответ", answer.text());
        assertEquals(ChatEvent.Kind.DONE, stream.parse(event("turn/completed", object("{\"turn\":{\"status\":\"completed\"}}"))).kind());
    }

    @Test void configurationDetailsArePreservedButUnknownPayloadFieldsAreNotDisplayed() {
        var params = object("""
                {"summary":"Неизвестный параметр","details":"Удалите устаревшую настройку.",
                 "path":"/example/config.toml","range":null,"futureInternalValue":"not-for-display"}
                """);
        var event = new CodexStream().parse(event("configWarning", params));
        assertEquals(ChatEvent.Kind.ACTIVITY, event.kind());
        assertTrue(event.text().contains("Неизвестный параметр\n\nУдалите устаревшую настройку."));
        assertTrue(event.text().contains("Файл: /example/config.toml"));
        assertFalse(event.text().contains("not-for-display"));
    }

    @Test void repeatedWarningsShareAnIdAndDifferentWarningsRemainDistinct() {
        var first = object("{\"message\":\"first\",\"threadId\":null}");
        var second = object("{\"message\":\"second\"}");
        assertEquals(CodexWarnings.parse("warning", first).id(), CodexWarnings.parse("warning", first.deepCopy()).id());
        assertNotEquals(CodexWarnings.parse("warning", first).id(), CodexWarnings.parse("warning", second).id());
    }

    @Test void optionalNullsAndOtherWarningTypesAreNonfatal() {
        for (String method : new String[]{"warning", "guardianWarning", "configWarning", "deprecationNotice"}) {
            var event = new CodexStream().parse(event(method, object("{\"summary\":null,\"details\":null,\"path\":null,\"message\":null}")));
            assertEquals(ChatEvent.Kind.ACTIVITY, event.kind());
            assertFalse(event.text().isBlank());
            assertFalse(event.text().contains("{\""));
        }
        assertNull(CodexWarnings.parse("turn/started", new JsonObject()));
    }

    private static JsonObject object(String json) { return JsonParser.parseString(json).getAsJsonObject(); }
    private static JsonObject event(String method, JsonObject params) {
        var event = new JsonObject(); event.addProperty("method", method); event.add("params", params); return event;
    }
}
