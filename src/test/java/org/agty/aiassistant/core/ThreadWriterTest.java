package org.agty.aiassistant.core;

import com.google.gson.JsonObject;
import org.agty.aiassistant.chat.ChatEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class ThreadWriterTest {
    @TempDir Path directory;
    private List<String> command(String mode) {
        return List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("fixture.classes"), WriterFixture.class.getName(), mode);
    }
    @Test void externalWriterConflictDoesNotStartInterruptForkOrDiscardTheConnection() throws Exception {
        var command = command("external");
        try (var pool = new CodexConnectionPool()) {
            var client = pool.acquire(command, directory); var provider = new CodexChatProvider(command, pool);
            var events = new ArrayList<ChatEvent>();
            var failure = assertThrows(ThreadWriterBusyException.class,
                    () -> provider.newRequest(WriterFixture.THREAD).run(directory, "not sent", events::add));
            assertEquals(WriterFixture.THREAD, failure.threadId());
            assertTrue(client.alive()); assertSame(client, pool.acquire(command, directory));
            var metrics = client.call("fixture/metrics", new JsonObject());
            assertEquals(1, metrics.get("resumes").getAsInt());
            for (String key : List.of("starts", "turns", "interrupts", "forks")) assertEquals(0, metrics.get(key).getAsInt(), key);
            assertTrue(events.stream().noneMatch(event -> event.kind() == ChatEvent.Kind.MESSAGE));

            // Only an explicit second request after the external owner releases the writer may run.
            client.call("fixture/release", new JsonObject());
            provider.newRequest(WriterFixture.THREAD).run(directory, "explicit retry", events::add);
            assertEquals(ChatEvent.Kind.DONE, events.getLast().kind());
            metrics = client.call("fixture/metrics", new JsonObject());
            assertEquals(2, metrics.get("resumes").getAsInt());
            assertEquals(1, metrics.get("turns").getAsInt());
            assertEquals(0, metrics.get("interrupts").getAsInt());
            assertEquals(0, metrics.get("forks").getAsInt());
        }
    }
    @Test void loadedThreadAcceptsConsecutiveTurnsOnTheSameConnection() throws Exception {
        var command = command("available");
        try (var pool = new CodexConnectionPool()) {
            var client = pool.acquire(command, directory); var provider = new CodexChatProvider(command, pool);
            var first = new ArrayList<ChatEvent>(); var second = new ArrayList<ChatEvent>();
            provider.newRequest().run(directory, "first", first::add);
            String id = first.stream().filter(event -> event.kind() == ChatEvent.Kind.SESSION).findFirst().orElseThrow().text();
            provider.newRequest(id).run(directory, "second", second::add);
            assertEquals(ChatEvent.Kind.DONE, first.getLast().kind());
            assertEquals(ChatEvent.Kind.DONE, second.getLast().kind());
            assertTrue(second.stream().anyMatch(event -> event.kind() == ChatEvent.Kind.MESSAGE && event.text().equals("answer 2")));
            assertSame(client, pool.acquire(command, directory));
            var metrics = client.call("fixture/metrics", new JsonObject());
            assertEquals(1, metrics.get("starts").getAsInt()); assertEquals(1, metrics.get("resumes").getAsInt());
            assertEquals(2, metrics.get("turns").getAsInt());
            assertEquals(0, metrics.get("forks").getAsInt()); assertEquals(0, metrics.get("interrupts").getAsInt());
        }
    }
    @Test void matchingTextFromAnUnrelatedRpcDoesNotBecomeARetryableWriterConflict() throws Exception {
        try (var pool = new CodexConnectionPool()) {
            var client = pool.acquire(command("external"), directory);
            var failure = assertThrows(IOException.class, () -> client.call("fixture/unrelated-error", new JsonObject()));
            assertFalse(failure instanceof ThreadWriterBusyException);
        }
    }
    @Test void classifierRequiresAnUnambiguousResumeRefusalForTheRequestedThread() {
        var params = new JsonObject(); params.addProperty("threadId", WriterFixture.THREAD);
        var error = new JsonObject(); error.addProperty("code", -32600);
        error.addProperty("message", "thread " + WriterFixture.THREAD + " already has an active writer");
        assertNotNull(ThreadWriterBusyException.fromRpc("thread/resume", params, error));
        assertNull(ThreadWriterBusyException.fromRpc("turn/start", params, error));
        assertNull(ThreadWriterBusyException.fromRpc("review/start", params, error));
        error.addProperty("code", -32603);
        assertNull(ThreadWriterBusyException.fromRpc("thread/resume", params, error));
        error.addProperty("code", -32600);
        params.addProperty("threadId", "019e309f-5fe7-7a93-90d0-ce794686cdfa");
        assertNull(ThreadWriterBusyException.fromRpc("thread/resume", params, error));
        params.addProperty("threadId", "not-a-uuid");
        assertNull(ThreadWriterBusyException.fromRpc("thread/resume", params, error));
        assertNull(ThreadWriterBusyException.fromRpc("thread/resume", null, error));
        assertNull(ThreadWriterBusyException.fromRpc("thread/resume", params, null));
    }
}
