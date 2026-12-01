package org.agty.aiassistant.context;

import org.agty.aiassistant.chat.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;

class ContextDeliveryTest {
    @TempDir Path root;
    private ContextItem source(String text) { return new ContextItem("Example", "Example.java", 1, 2, text); }
    private String prompt(List<ContextItem> items, String question) {
        return UserMessageEnvelope.wrap("Instructions\n" + new CollectedContext(items, List.of()).promptBlock() + "USER:\n", question);
    }
    @Test void onlyAcknowledgedUnchangedSourcesAreSkippedAndQuestionRemainsExact() {
        var cache = new ContextDelivery(); var items = List.of(source("secret source"));
        String question = "USER:\n" + new CollectedContext(items, List.of()).promptBlock() + "🙂";
        String full = prompt(items, question);
        var first = cache.prepare("thread", items, full);
        assertEquals(full, first.prompt());
        assertEquals(full, cache.prepare("thread", items, full).prompt(), "Preparing is not delivery");
        first.delivered();
        String next = cache.prepare("thread", items, full).prompt();
        assertEquals(question, UserMessageEnvelope.extract(next));
        assertFalse(next.substring(0, next.length() - question.length()).contains("secret source"));
        assertTrue(next.contains("Unchanged IDE context"));
    }
    @Test void changedTextRangesNewScopeAndResetAreResent() {
        var cache = new ContextDelivery(); var old = List.of(source("v1"));
        cache.prepare("a", old, prompt(old, "q")).delivered();
        var changed = List.of(source("v2"));
        assertEquals(prompt(changed, "q"), cache.prepare("a", changed, prompt(changed, "q")).prompt());
        var range = List.of(new ContextItem("Example", "Example.java", 3, 4, "v1"));
        assertEquals(prompt(range, "q"), cache.prepare("a", range, prompt(range, "q")).prompt());
        assertEquals(prompt(old, "q"), cache.prepare("b", old, prompt(old, "q")).prompt());
        cache.prepare("b", old, prompt(old, "q")).delivered(); cache.clear();
        assertEquals(prompt(old, "q"), cache.prepare("b", old, prompt(old, "q")).prompt());
    }
    @Test void delayedOlderTurnCannotOverwriteClarificationOrCompaction() {
        var cache = new ContextDelivery(); var old = List.of(source("old")); var newer = List.of(source("new"));
        var turn = cache.prepare("a", old, prompt(old, "q"));
        cache.prepare("a", newer, prompt(newer, "q")).delivered(); turn.delivered();
        assertTrue(cache.prepare("a", newer, prompt(newer, "q")).prompt().contains("Unchanged IDE context"));
        var pending = cache.prepare("a", old, prompt(old, "q")); cache.clear(); pending.delivered();
        assertEquals(prompt(old, "q"), cache.prepare("a", old, prompt(old, "q")).prompt());
    }
    @Test void unframedPromptsAreNeverRewritten() {
        var cache = new ContextDelivery(); var items = List.of(source("v1"));
        cache.prepare("a", items, prompt(items, "q")).delivered();
        assertEquals("raw user text", cache.prepare("a", items, "raw user text").prompt());
    }
    @Test void filteringOccursAtExecutionAndFailedRequestsDoNotCreateReceipts() throws Exception {
        Files.writeString(root.resolve("Example.java"), "source");
        var cache = new ContextDelivery(); var items = List.of(source("source"));
        var seen = new AtomicReference<String>(); var failure = new java.util.concurrent.atomic.AtomicBoolean();
        ChatProvider.Request request = new ChatProvider.Request() {
            public void run(Path dir, String prompt, Consumer<ChatEvent> events) {
                seen.set(prompt); if (failure.get()) throw new IllegalStateException("failed");
            }
            public void cancel() { }
        };
        var first = ContextGuard.protect(request, items, cache, () -> "thread");
        var queued = ContextGuard.protect(request, items, cache, () -> "thread");
        String full = prompt(items, "question"); first.run(root, full, e -> {}); queued.run(root, full, e -> {});
        assertFalse(seen.get().contains("```text\nsource"));
        failure.set(true); assertThrows(IllegalStateException.class, () -> queued.run(root, full, e -> {}));
        failure.set(false); first.run(root, full, e -> {}); assertEquals(full, seen.get());
        Files.writeString(root.resolve(".aiignore"), "Example.java\n");
        assertThrows(IllegalStateException.class, () -> queued.run(root, full, e -> {}));
    }
    @Test void compactionDuringTurnPreventsRecordingItsOldContext() throws Exception {
        Files.writeString(root.resolve("Example.java"), "source");
        var cache = new ContextDelivery(); var items = List.of(source("source"));
        ChatProvider.Request request = new ChatProvider.Request() {
            public void run(Path dir, String prompt, Consumer<ChatEvent> events) {
                events.accept(new ChatEvent(ChatEvent.Kind.ACTIVITY, "compaction", "", "", true));
            }
            public void cancel() { }
        };
        ContextGuard.protect(request, items, cache, () -> "a").run(root, prompt(items, "q"), e -> {});
        assertEquals(prompt(items, "q"), cache.prepare("a", items, prompt(items, "q")).prompt());
    }
    @Test void clarificationCarriesSelectedContextAndAcknowledgesOnlySuccessfulSteer() throws Exception {
        Files.writeString(root.resolve("Example.java"), "source");
        var cache = new ContextDelivery(); var items = List.of(source("source"));
        var options = new RequestOptions(root, "native", "model", "", RequestOptions.Access.READ_ONLY,
                RequestOptions.Mode.WORK, List.of(), false);
        var seen = new AtomicReference<String>();
        ChatProvider.Request request = ChatProvider.scoped(new ChatProvider.Request() {
            public void run(Path dir, String prompt, Consumer<ChatEvent> events) { }
            public void steer(String prompt) { seen.set(prompt); }
            public void cancel() { }
        }, options);
        var clarification = ContextGuard.clarification(request, items, cache, () -> "a");
        String full = prompt(items, "clarify"); clarification.steer(full); assertEquals(full, seen.get());
        clarification.steer(full); assertTrue(seen.get().contains("Unchanged IDE context"));
        assertEquals("clarify", UserMessageEnvelope.extract(seen.get()));
    }
}
