package org.agty.aiassistant.core;

import com.google.gson.JsonObject;

/** Native request_user_input uses the app-server callback already handled by the IDE. */
final class CodexUserInput {
    static void configure(JsonObject params) {
        JsonObject config = params.has("config") ? params.getAsJsonObject("config").deepCopy() : new JsonObject();
        config.addProperty("features.default_mode_request_user_input", true);
        config.addProperty("suppress_unstable_features_warning", true);
        params.add("config", config);
    }

    private static final String INSTRUCTIONS = "IDE interaction capabilities: structured question dialogs are supported through the native "
                + "request_user_input tool (app-server item/tool/requestUserInput), including Default mode. "
                + "When the user asks for selectable questions, use request_user_input if listed among your tools. "
                + "request_user_input_async is not connected to this IDE's question dialog; do not use it to open that dialog. "
                + "An async accepted=true result is not evidence that a question window was displayed. "
                + "If the native tool is unavailable, ask in plain text and explain that no dialog was opened.\n\n";
    static String prompt(String prompt) { return org.agty.aiassistant.chat.UserMessageEnvelope.prepend(prompt, INSTRUCTIONS); }
    static String original(String prompt) { return prompt.startsWith(INSTRUCTIONS) ? prompt.substring(INSTRUCTIONS.length()) : prompt; }
    private CodexUserInput() { }
}
