package org.agty.aiassistant.core;

import com.google.gson.JsonObject;
import org.agty.aiassistant.chat.ChatEvent;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Informational notifications stay visible without failing the active turn. */
final class CodexWarnings {
    private CodexWarnings() { }

    static ChatEvent parse(String method, JsonObject params) {
        String title;
        String summary;
        switch (method) {
            case "warning" -> { title = "Предупреждение Codex"; summary = value(params, "message"); }
            case "guardianWarning" -> { title = "Предупреждение проверки Codex"; summary = value(params, "message"); }
            case "configWarning" -> { title = "Предупреждение конфигурации Codex"; summary = value(params, "summary"); }
            case "deprecationNotice" -> { title = "Устаревшая настройка Codex"; summary = value(params, "summary"); }
            default -> { return null; }
        }
        String details = value(params, "details");
        String path = method.equals("configWarning") ? value(params, "path") : "";
        StringBuilder text = new StringBuilder(summary.isBlank() ? title : summary);
        if (!details.isBlank()) text.append("\n\n").append(details);
        if (!path.isBlank()) text.append("\n\nФайл: ").append(path);
        if (method.equals("configWarning") || summary.contains("unrecognized configuration settings")) {
            text.append("\n\nЭто предупреждение конфигурации, а не ошибка выполнения задачи. Плагин не изменяет config.toml.");
        }
        // Repeated notifications update one card; separate warnings cannot overwrite each other.
        String id = "warning-" + UUID.nameUUIDFromBytes((method + '\0' + summary + '\0' + details + '\0' + path)
                .getBytes(StandardCharsets.UTF_8));
        return new ChatEvent(ChatEvent.Kind.ACTIVITY, id, title, text.toString(), true);
    }

    private static String value(JsonObject params, String name) {
        return params != null ? CodexStream.string(params, name) : "";
    }
}
