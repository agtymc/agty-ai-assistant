package org.agty.aiassistant.context;

import org.agty.aiassistant.chat.*;
import org.agty.aiassistant.security.ProjectAccessPolicy;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

/** Recheck exclusions when a queued request actually starts, before passing its frozen prompt to a provider. */
public final class ContextGuard {
    public static ChatProvider.Request protect(ChatProvider.Request request, List<ContextItem> context) {
        return protect(request, context, null, () -> "");
    }
    public static ChatProvider.Request protect(ChatProvider.Request request, List<ContextItem> context,
                                               ContextDelivery delivery, java.util.function.Supplier<String> scope) {
        List<ContextItem> sources = List.copyOf(context);
        return new ChatProvider.Request() {
            public void run(Path directory, String prompt, Consumer<ChatEvent> events) throws Exception {
                var checked = ProjectContextCollector.validated(directory, new ProjectAccessPolicy(directory), sources);
                if (checked.items().size() != sources.size())
                    throw new IllegalStateException("Контекст изменил доступность во время ожидания. Проверьте список и отправьте запрос заново. " + String.join(" ", checked.notes()));
                var prepared = delivery == null ? null : delivery.prepare(scope.get(), sources, prompt);
                var failed = new java.util.concurrent.atomic.AtomicBoolean();
                try {
                    request.run(directory, prepared == null ? prompt : prepared.prompt(), event -> {
                        if (event.kind() == ChatEvent.Kind.ERROR) failed.set(true);
                        if (delivery != null && isCompaction(event)) delivery.clear();
                        events.accept(event);
                    });
                    if (failed.get()) { if (delivery != null) delivery.clear(); }
                    else if (prepared != null) prepared.delivered();
                } catch (Exception e) { if (delivery != null) delivery.clear(); throw e; }
            }
            public void cancel() { request.cancel(); }
            public void respond(String id, com.google.gson.JsonObject response) throws Exception { request.respond(id, response); }
            public RequestOptions options() { return request.options(); }
            public void steer(String prompt) throws Exception { request.steer(prompt); }
        };
    }
    public static ChatProvider.Request clarification(ChatProvider.Request request, List<ContextItem> context,
                                                      ContextDelivery delivery, java.util.function.Supplier<String> scope) {
        List<ContextItem> sources = List.copyOf(context);
        return new ChatProvider.Request() {
            public void run(Path directory, String prompt, Consumer<ChatEvent> events) { throw new UnsupportedOperationException(); }
            public void cancel() { }
            public void steer(String prompt) throws Exception {
                var options = request.options();
                if (options == null) throw new IllegalStateException("Неизвестна область уточнения.");
                var checked = ProjectContextCollector.validated(options.directory(), new ProjectAccessPolicy(options.directory()), sources);
                if (checked.items().size() != sources.size()) throw new IllegalStateException("Контекст уточнения больше недоступен.");
                var prepared = delivery == null ? null : delivery.prepare(scope.get(), sources, prompt);
                try { request.steer(prepared == null ? prompt : prepared.prompt()); if (prepared != null) prepared.delivered(); }
                catch (Exception e) { if (delivery != null) delivery.clear(); throw e; }
            }
        };
    }
    public static boolean isCompaction(ChatEvent event) {
        return event.kind() == ChatEvent.Kind.ACTIVITY && (event.id().equals("compaction")
                || event.details() != null && event.details().has("type")
                && event.details().get("type").getAsString().equals("contextCompaction"));
    }
    private ContextGuard() { }
}
