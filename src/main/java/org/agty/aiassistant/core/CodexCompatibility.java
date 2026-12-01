package org.agty.aiassistant.core;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** Records the version advertised by initialize for the feedback report. */
public final class CodexCompatibility {
    private static final Pattern SERVER_VERSION = Pattern.compile("^\\S+?/(\\d+\\.\\d+\\.\\d+[a-zA-Z0-9.+-]*)(?:\\s|$)");
    private static final Map<String, String> observed = new ConcurrentHashMap<>();

    static void recordServerVersion(String executable, String userAgent) {
        var match = SERVER_VERSION.matcher(userAgent);
        if (match.find()) observed.put(executable, match.group(1));
        else observed.remove(executable);
    }

    public static String observed(String binary) {
        return observed.getOrDefault(CodexCommand.executable(binary), "неизвестна");
    }

    private CodexCompatibility() { }
}
