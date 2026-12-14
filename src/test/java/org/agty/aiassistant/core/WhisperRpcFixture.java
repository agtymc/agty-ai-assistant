package org.agty.aiassistant.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

public final class WhisperRpcFixture {
    public static void main(String[] args) throws Exception {
        String mode = args[0];
        System.setOut(new PrintStream(System.out, true, StandardCharsets.UTF_8));
        try (var reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                var match = Pattern.compile("\"id\":(\\d+)").matcher(line); if (!match.find()) continue;
                String id = match.group(1);
                if (line.contains("\"method\":\"load\"")) {
                    if (mode.equals("slow-load")) Thread.sleep(200);
                    if (!line.contains("\"model\":\"small\"") || !line.contains("\"allowDownload\":false")) System.exit(41);
                    if (mode.equals("missing")) { System.out.println("{\"id\":" + id + ",\"error\":{\"code\":\"DEPENDENCY_MISSING\"}}"); System.out.flush(); return; }
                    System.out.println("{\"id\":" + id + ",\"status\":\"ready\",\"engine\":\"faster-whisper\",\"model\":\"small\"}");
                } else {
                    if (!line.contains("\"audio\":\"UklGR") || !line.contains("\"language\":\"ru\"")) System.exit(42);
                    if (mode.equals("preview") && !line.contains("\"preview\":true")) System.exit(43);
                    if (mode.equals("hang")) continue;
                    if (mode.equals("oversized")) System.out.println("x".repeat(70000));
                    else if (mode.equals("wrong-id")) System.out.println("{\"id\":99999,\"text\":\"wrong\"}");
                    else System.out.println("{\"id\":" + id + ",\"text\":\"Ассистент, исправь текст.\"}");
                }
                System.out.flush();
            }
        }
    }
}
