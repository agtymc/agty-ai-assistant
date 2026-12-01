package org.agty.aiassistant.core;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.regex.Pattern;

/** Models a process-owned thread writer, which survives completed turns until its owner exits. */
public final class WriterFixture {
    static final String THREAD = "019e309f-5fe7-7a93-90d0-ce794686cdfd";
    private static int starts, resumes, turns, interrupts, forks;
    private static boolean externalWriter, owned;

    public static void main(String[] args) throws Exception {
        System.setOut(new PrintStream(System.out, true, StandardCharsets.UTF_8));
        externalWriter = args.length > 0 && args[0].equals("external");
        try (var reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                var idMatch = Pattern.compile("\"id\":(\\d+)").matcher(line);
                var methodMatch = Pattern.compile("\"method\":\"([^\"]+)\"").matcher(line);
                if (!idMatch.find() || !methodMatch.find()) continue;
                String id = idMatch.group(1), method = methodMatch.group(1);
                switch (method) {
                    case "initialize" -> result(id, "{}");
                    case "thread/read" -> result(id, "{\"thread\":" + thread() + "}");
                    case "thread/start" -> { starts++; owned = true; result(id, resumed()); }
                    case "thread/resume" -> {
                        resumes++;
                        if (externalWriter && !owned) busy(id);
                        else { owned = true; result(id, resumed()); }
                    }
                    case "turn/start" -> {
                        turns++;
                        if (!owned) { error(id, "Thread has not been resumed"); break; }
                        String turn = "turn-" + turns;
                        result(id, "{\"turn\":{\"id\":\"" + turn + "\"}}");
                        event("item/completed", "\"turnId\":\"" + turn + "\",\"item\":{\"id\":\"answer\",\"type\":\"agentMessage\",\"text\":\"answer " + turns + "\"}");
                        event("turn/completed", "\"turn\":{\"id\":\"" + turn + "\",\"status\":\"completed\"}");
                    }
                    case "turn/interrupt" -> { interrupts++; result(id, "{}"); }
                    case "thread/fork" -> { forks++; error(id, "Unexpected fork: test requires the original thread"); }
                    case "fixture/release" -> { externalWriter = false; result(id, "{}"); }
                    case "fixture/unrelated-error" -> busy(id);
                    case "fixture/metrics" -> result(id, "{\"starts\":" + starts + ",\"resumes\":" + resumes
                            + ",\"turns\":" + turns + ",\"interrupts\":" + interrupts + ",\"forks\":" + forks + "}");
                    default -> error(id, "Unexpected method " + method);
                }
            }
        }
    }
    private static String thread() {
        return "{\"id\":\"" + THREAD + "\",\"cwd\":\"" + escape(Path.of(".").toAbsolutePath().normalize().toString()) + "\",\"turns\":[]}";
    }
    private static String resumed() { return "{\"model\":\"fixture\",\"thread\":" + thread() + "}"; }
    private static String escape(String value) { return value.replace("\\", "\\\\").replace("\"", "\\\""); }
    private static void busy(String id) { error(id, "thread " + THREAD + " already has an active writer"); }
    private static void error(String id, String message) { emit("{\"id\":" + id + ",\"error\":{\"code\":-32600,\"message\":\"" + escape(message) + "\"}}"); }
    private static void result(String id, String value) { emit("{\"id\":" + id + ",\"result\":" + value + "}"); }
    private static void event(String method, String value) { emit("{\"method\":\"" + method + "\",\"params\":{\"threadId\":\"" + THREAD + "\"," + value + "}}"); }
    private static void emit(String value) { System.out.println(value); System.out.flush(); }
}
