package org.agty.aiassistant.ui;

import com.google.gson.*;
import java.util.*;

/** Preserve the server's ordered decision set, including exact proposed persistent rules. */
final class ApprovalDecisions {
    record Choice(String label, String description, JsonElement decision) {
        JsonObject response() { var result = new JsonObject(); result.add("decision", decision.deepCopy()); return result; }
    }
    static List<Choice> choices(JsonObject params, boolean command) {
        List<JsonElement> decisions = new ArrayList<>();
        if (command && params.has("availableDecisions") && !params.get("availableDecisions").isJsonNull()) {
            if (!params.get("availableDecisions").isJsonArray()) return List.of();
            params.getAsJsonArray("availableDecisions").forEach(decisions::add);
        }
        else {
            for (String value : List.of("accept", "acceptForSession", "decline", "cancel")) decisions.add(new JsonPrimitive(value));
            if (command && params.has("proposedExecpolicyAmendment") && params.get("proposedExecpolicyAmendment").isJsonArray())
                decisions.add(wrapped("acceptWithExecpolicyAmendment", "execpolicy_amendment", params.get("proposedExecpolicyAmendment")));
            if (command && params.has("proposedNetworkPolicyAmendments") && params.get("proposedNetworkPolicyAmendments").isJsonArray())
                for (var rule : params.getAsJsonArray("proposedNetworkPolicyAmendments"))
                    decisions.add(wrapped("applyNetworkPolicyAmendment", "network_policy_amendment", rule));
        }
        List<Choice> result = new ArrayList<>();
        for (var decision : decisions) {
            String label = label(decision);
            if (label != null) result.add(new Choice(label, description(decision), decision.deepCopy()));
        }
        return List.copyOf(result);
    }
    private static JsonObject wrapped(String type, String key, JsonElement value) {
        var body = new JsonObject(); body.add(key, value.deepCopy()); var result = new JsonObject(); result.add(type, body); return result;
    }
    private static String label(JsonElement value) {
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) return switch (value.getAsString()) {
            case "accept" -> "Разрешить один раз";
            case "acceptForSession" -> "Разрешить для сессии";
            case "decline" -> "Отказать";
            case "cancel" -> "Отменить запрос";
            default -> null;
        };
        if (!value.isJsonObject() || value.getAsJsonObject().size() != 1) return null;
        var object = value.getAsJsonObject();
        if (object.has("acceptWithExecpolicyAmendment"))
            return "Разрешить и сохранить правило выполнения";
        if (object.has("applyNetworkPolicyAmendment"))
            return "Сохранить сетевое правило";
        return null;
    }
    private static String description(JsonElement decision) {
        if (decision.isJsonPrimitive()) return switch (decision.getAsString()) {
            case "accept" -> "Разрешить эту операцию один раз.";
            case "acceptForSession" -> "Разрешение действует в рамках текущей сессии Codex.";
            case "decline" -> "Не разрешать предложенную операцию.";
            case "cancel" -> "Отменить текущий запрос Codex.";
            default -> "";
        };
        var object = decision.getAsJsonObject();
        if (object.has("acceptWithExecpolicyAmendment")) {
            var body = object.get("acceptWithExecpolicyAmendment");
            if (body.isJsonObject() && body.getAsJsonObject().has("execpolicy_amendment")
                    && body.getAsJsonObject().get("execpolicy_amendment").isJsonArray()) {
                var arguments = new ArrayList<String>();
                for (var argument : body.getAsJsonObject().getAsJsonArray("execpolicy_amendment"))
                    arguments.add(argument.isJsonPrimitive() ? argument.getAsString() : argument.toString());
                return "Разрешить операцию и сохранить правило для будущих запусков с указанным префиксом. "
                        + "Правило относится только к этому префиксу, а не ко всем командам в запросе.\n"
                        + "Аргументы префикса (каждый на отдельной строке):\n" + String.join("\n", arguments);
            }
        }
        if (object.has("applyNetworkPolicyAmendment")) {
            var body = object.get("applyNetworkPolicyAmendment");
            if (body.isJsonObject() && body.getAsJsonObject().has("network_policy_amendment")) {
                var rule = body.getAsJsonObject().get("network_policy_amendment");
                if (rule.isJsonObject()) {
                    String host = text(rule.getAsJsonObject(), "host");
                    String action = text(rule.getAsJsonObject(), "action");
                    return "Сохранить правило доступа к " + host + ": "
                            + (action.equals("allow") ? "разрешить" : action.equals("deny") ? "запретить" : action) + ".";
                }
            }
        }
        return "Подробности правила: " + decision;
    }
    private static String text(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }
    private ApprovalDecisions() { }
}
