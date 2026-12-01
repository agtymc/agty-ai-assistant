package org.agty.aiassistant.chat;

import java.util.regex.Pattern;

/** Exact display boundaries for native history, independent of USER: lines in code or the question. */
public final class UserMessageEnvelope {
    private static final String START = "[AGTY_USER_MESSAGE_V1 ";
    private static final Pattern HEADER = Pattern.compile("\\[AGTY_USER_MESSAGE_V1 prefix=(\\d{1,10}) length=(\\d{1,10})]\\n");
    private static final String PREAMBLE_END = "The following is conversation context, followed by the current user request.";

    public static String wrap(String prefix, String question) {
        return START + "prefix=" + prefix.length() + " length=" + question.length() + "]\n" + prefix + question;
    }

    public static String prepend(String prompt, String instructions) {
        String question = prompt.startsWith(START) ? extract(prompt) : null;
        if (question == null) return instructions + prompt;
        String body = prompt.substring(prompt.indexOf('\n') + 1);
        return wrap(instructions + body.substring(0, body.length() - question.length()), question);
    }

    public static String replacePrefixBlock(String prompt, String oldBlock, String newBlock) {
        if (!prompt.startsWith(START) || oldBlock.isEmpty()) return null;
        String question = extract(prompt);
        if (question == null) return null;
        String body = prompt.substring(prompt.indexOf('\n') + 1);
        String prefix = body.substring(0, body.length() - question.length());
        int start = prefix.indexOf(oldBlock);
        if (start < 0) return null;
        return wrap(prefix.substring(0, start) + newBlock + prefix.substring(start + oldBlock.length()), question);
    }

    /** Null means unrecognized or damaged framing: callers must keep the original text. */
    public static String extract(String text) {
        if (text.startsWith(START)) {
            var header = HEADER.matcher(text);
            if (!header.lookingAt()) return null;
            long prefix = Long.parseLong(header.group(1)), length = Long.parseLong(header.group(2));
            String body = text.substring(header.end());
            if (prefix + length != body.length()) return null;
            return body.substring((int) prefix);
        }
        if (!text.startsWith("You are assisting inside ")) return null;
        int preamble = text.indexOf(PREAMBLE_END);
        if (preamble < 0 || !text.substring(0, preamble).contains("Answer in the user's language.")) return null;
        int position = preamble + PREAMBLE_END.length();
        boolean fenced = false, context = false;
        while (position < text.length()) {
            int end = text.indexOf('\n', position);
            if (end < 0) end = text.length();
            String line = text.substring(position, end).strip();
            if (line.startsWith("```")) fenced = !fenced;
            else if (!fenced) {
                if (line.equals("PROJECT CONTEXT SELECTED IN IDE:")) context = true;
                else if (line.equals("Use this context only if it is relevant to the user's request.")) context = false;
                else if (!context && line.equals("USER:")) return text.substring(Math.min(end + 1, text.length()));
            }
            position = end + 1;
        }
        return null;
    }

    public static boolean looksWrapped(String text) {
        return text.startsWith(START) || text.startsWith("You are assisting inside ")
                || text.startsWith("IDE interaction capabilities: structured question dialogs");
    }
    private UserMessageEnvelope() { }
}
